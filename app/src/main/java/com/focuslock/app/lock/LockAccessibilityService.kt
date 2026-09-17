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
 *    手势导航"上滑悬停"进最近任务时往往只发后者，只监听前者会漏判；
 * 3) **700ms 看门狗**：即使窗口事件被漏发/被系统吞掉，也会把非允许窗口拉回；
 * 4) 非允许应用 / 最近任务立即关闭并拉回专注页。
 *
 * 两种档位：
 * - 温和锁（默认）：允许返回桌面、保留通知栏，打开其它应用才拉回；
 * - 禅定模式（strict）：**连桌面和通知栏一起锁死**，Home 键形同虚设，只留电话/短信/输入法。
 *
 * 极限：强制停止、重启、卸载仍是系统级出口（任何普通 App 都拦不住）。
 */
class LockAccessibilityService : AccessibilityService() {

    private companion object {
        /** 工作段看门狗轮询间隔。 */
        const val WATCHDOG_MS = 700L
        /** 空闲时轮询间隔（只为尽快发现工作段开始）。 */
        const val IDLE_MS = 2000L
        /** 同一来源短时间内的拉回去重窗口。 */
        const val BOUNCE_DEBOUNCE_MS = 900L
        /** 拉回延迟：留给窗口切换一点时间，到点后还会复核顶层窗口。 */
        const val BOUNCE_DELAY_MS = 120L
    }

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

    /** 电话相关：禅定模式下也必须放行，否则来电界面会被弹掉。 */
    private val callPackages = setOf(
        "com.android.incallui",
        "com.android.server.telecom",
        "com.android.phone",
        "com.android.dialer",
        "com.google.android.dialer",
    )

    /** 看门狗：兜住漏发的窗口事件，并让禅定模式下的 Home 键形同虚设。 */
    private val watchdog = object : Runnable {
        override fun run() {
            if (guardActive()) {
                val top = activePackage()
                if (top != null && !isAllowed(top, activeClass())) {
                    bounceSoon(top)
                }
                handler.postDelayed(this, WATCHDOG_MS)
            } else {
                handler.postDelayed(this, IDLE_MS)
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        handler.removeCallbacks(watchdog)
        handler.postDelayed(watchdog, WATCHDOG_MS)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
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

    private fun activeClass(): String? = try {
        activeWindow()?.root?.className?.toString()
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
        bounceSoon(pkg)
    }

    /** 去重 + 异步拉回，避免窗口事件风暴导致连环 startActivity。 */
    private fun bounceSoon(pkg: String) {
        val now = System.currentTimeMillis()
        if (pkg == lastBouncePkg && now - lastBounceAt < BOUNCE_DEBOUNCE_MS) return
        lastBouncePkg = pkg
        lastBounceAt = now
        handler.postDelayed({ bounceBack(pkg) }, BOUNCE_DELAY_MS)
    }

    /** 判断某个前台窗口是否放行。 */
    private fun isAllowed(pkg: String, cls: String?): Boolean {
        if (pkg == packageName) return true

        if (pkg in systemUiPackages) return true
        if (pkg in callPackages) return true
        if (pkg == defaultDialerPackage(this)) return true
        if (pkg == defaultSmsPackage(this)) return true
        if (pkg in enabledImePackages(this)) return true

        // 严格拦截的两种情形：
        //  - 用户开了「禅定模式」；
        //  - 用户开了「屏幕固定」—— 因为固定本身能被系统取消，只有连桌面和通知栏一起
        //    拦掉，取消固定的入口（上滑悬停露出的概览）才会被立刻弹回。
        val hardGuard = FocusSession.strictEnabled(this) || FocusSession.pinEnabled(this)
        if (!hardGuard) {
            // 温和锁：允许返回桌面；通知栏 / 快捷设置 / 最近任务 / 锁屏放行
            if (pkg == homeLauncherPackage(this)) return true
            if (pkg == "com.android.systemui") return true
        }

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
