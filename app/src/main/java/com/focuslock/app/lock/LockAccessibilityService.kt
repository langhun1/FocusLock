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
import com.focuslock.app.util.homeLauncherPackage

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

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        event ?: return false
        if (!guardActive()) return false
        if (event.keyCode != KeyEvent.KEYCODE_BACK && event.keyCode != KeyEvent.KEYCODE_APP_SWITCH) return false

        // 焦点在允许窗口（专注页/桌面/白名单应用）上时放行
        val top = activePackage()
        if (top != null && isAllowed(top, null)) return false

        // 非允许窗口（其它应用）时拦截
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

        // 桌面（Launcher）：允许返回桌面 —— 温和锁模式
        if (pkg == homeLauncherPackage(this)) return true

        // 通知栏 / 快捷设置 / 最近任务 / 锁屏：放行（保留看通知、回消息）
        if (pkg == "com.android.systemui") return true
        if (pkg in systemUiPackages) return true
        if (pkg == defaultDialerPackage(this)) return true
        if (pkg == defaultSmsPackage(this)) return true
        if (pkg in enabledImePackages(this)) return true

        // 其余任何非白名单应用 → 立刻切回专注锁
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

        // 打开了非允许应用：直接切回专注锁
        try {
            startActivity(
                Intent(this, FocusActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        } catch (_: Throwable) { }
    }
}
