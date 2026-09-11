package com.focuslock.app.lock

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import com.focuslock.app.FocusSession
import com.focuslock.app.focus.FocusActivity
import com.focuslock.app.util.defaultDialerPackage
import com.focuslock.app.util.defaultSmsPackage
import com.focuslock.app.util.enabledImePackages

/**
 * 强锁守护（仅在"工作段"生效，休息段完全放行）。
 *
 * 拦截层次：
 * 1) 按键：返回 / 最近任务（三键导航）；
 * 2) 窗口事件：同时监听 WINDOW_STATE_CHANGED 与 WINDOWS_CHANGED ——
 *    手势导航"上滑悬停"进入最近任务时往往只发后者，只监听前者会漏判；
 * 3) 最近任务 / 桌面：识别到立即关闭并拉回专注页；
 * 4) 通知栏（下拉回消息 / 快捷开关）保留放行。
 *
 * 极限：常规操作退不出去，唯一硬解是重启手机 / 卸载 / adb（系统级，任何 App 都拦不住）。
 */
class LockAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var lastBouncePkg: String? = null
    private var lastBounceAt: Long = 0L

    /** 系统关键组件（权限弹窗/安装器/文件选择器等），保证白名单应用内部功能可用。 */
    private val systemUiPackages = setOf(
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.providers.media.module",
        "com.google.android.providers.media.module",
        "com.android.documentsui",
    )

    /**
     * 最近任务界面的特征词。Android 10+ 手势导航的 Overview 通常由桌面
     * （Launcher / QuickStep）提供，各家 ROM 类名不同，用一组关键词兜住主流实现。
     */
    private val recentsMarkers = listOf(
        "recents", "overview", "taskview", "taskpreview", "taskswitcher",
        "task_switcher", "recentapps", "recent_apps", "switcher", "snapshot",
    )

    override fun onServiceConnected() {
        super.onServiceConnected()
    }

    override fun onInterrupt() { }

    private fun guardActive(): Boolean = FocusSession.isWorkStage(this)

    /** 当前活跃窗口（需要 flagRetrieveInteractiveWindows 才能取到）。 */
    private fun activeWindow(): AccessibilityWindowInfo? = try {
        windows.firstOrNull { it.isActive } ?: windows.firstOrNull()
    } catch (_: Throwable) { null }

    private fun activePackage(): String? = try {
        activeWindow()?.root?.packageName?.toString()
    } catch (_: Throwable) { null }

    private fun isRecentsWindow(cls: String?): Boolean {
        val c = (cls ?: "").lowercase()
        return c.isNotEmpty() && recentsMarkers.any { c.contains(it) }
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        event ?: return false
        if (!guardActive()) return false
        if (event.keyCode != KeyEvent.KEYCODE_BACK && event.keyCode != KeyEvent.KEYCODE_APP_SWITCH) return false

        // 焦点在允许应用上时放行，让白名单应用可正常导航
        val top = activePackage()
        if (top != null && isAllowed(top, null)) return false

        // 其余情况（专注页自身、桌面、设置、最近任务、未知窗口）一律拦截
        return true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val type = event.eventType
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) return
        if (!guardActive()) return

        // WINDOWS_CHANGED 常常不带包名，此时主动查询当前活跃窗口
        val pkg = event.packageName?.toString()?.takeIf { it.isNotEmpty() } ?: activePackage() ?: return
        val cls = event.className?.toString()

        if (isAllowed(pkg, cls)) return

        // 去重：同一来源短时间内只弹一次
        val now = System.currentTimeMillis()
        if (pkg == lastBouncePkg && now - lastBounceAt < 2500L) return
        lastBouncePkg = pkg
        lastBounceAt = now

        // 更快拉回（手势"上滑悬停"留给用户的操作窗口很短）
        handler.postDelayed({ bounceBack(pkg) }, 250L)
    }

    /** 判断某个前台窗口是否放行。 */
    private fun isAllowed(pkg: String, cls: String?): Boolean {
        if (pkg == packageName) return true

        // 最近任务界面：一律拦截（这是"上滑按住回桌面"的入口）
        if (isRecentsWindow(cls)) return false

        // 通知栏 / 快捷设置 / 锁屏：放行（保留看通知、回消息能力）
        if (pkg == "com.android.systemui") return true
        if (pkg in systemUiPackages) return true
        if (pkg == defaultDialerPackage(this)) return true
        if (pkg == defaultSmsPackage(this)) return true
        if (pkg in enabledImePackages(this)) return true

        // 桌面（Launcher）不在豁免内 → 会被拉回；用户白名单应用放行
        return FocusSession.isWhitelisted(this, pkg)
    }

    private fun bounceBack(bouncedPkg: String) {
        if (!guardActive()) return
        if (bouncedPkg != lastBouncePkg) return

        // 复核：此刻顶层仍是该非允许窗口才处理
        val w = activeWindow()
        val top = try { w?.root?.packageName?.toString() } catch (_: Throwable) { null }
        val topCls = try { w?.root?.className?.toString() } catch (_: Throwable) { null }
        if (top != null && isAllowed(top, topCls)) return
        if (top != null && top != bouncedPkg) return

        // 若当前停在最近任务界面：先按返回关掉它，再拉起专注页（双保险）
        if (isRecentsWindow(topCls)) {
            try { performGlobalAction(GLOBAL_ACTION_BACK) } catch (_: Throwable) { }
        }

        try {
            startActivity(
                Intent(this, FocusActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        } catch (_: Throwable) { }
    }
}
