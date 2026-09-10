package com.focuslock.app.lock

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import com.focuslock.app.FocusSession
import com.focuslock.app.focus.FocusActivity
import com.focuslock.app.util.defaultDialerPackage
import com.focuslock.app.util.defaultSmsPackage
import com.focuslock.app.util.enabledImePackages

/**
 * 强锁守护（仅在"工作段"生效，休息段完全放行）：
 * 1) 返回键 / 最近任务键：非允许应用或专注页自身时一律拦截；
 * 2) 前台窗口监控：任何"非允许"窗口（桌面、系统设置、最近任务界面、其它应用）出现即弹回专注页。
 * 3) 通知栏（下拉回消息 / 快捷开关）保留放行；但从中点进设置/其它应用会被弹回。
 *
 * 极限：常规操作退不出去，唯一硬解是重启手机 / 卸载 / adb（系统级，任何 App 都拦不住）。
 */
class LockAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var lastBouncePkg: String? = null
    private var lastBounceAt: Long = 0L
    private var topPackageCache: String? = null
    private var topClassCache: String? = null

    /** 系统关键组件（权限弹窗/安装器/文件选择器等），前台出现时不视为"违规"——保证白名单应用内部能正常用。 */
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

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        event ?: return false
        if (!guardActive()) return false
        if (event.keyCode != KeyEvent.KEYCODE_BACK && event.keyCode != KeyEvent.KEYCODE_APP_SWITCH) return false

        // 焦点在允许应用上时放行，让白名单应用可正常导航
        val top = currentTopPackage()
        if (top != null && isAllowed(top, null)) return false

        // 其余情况（专注页自身、桌面、设置、最近任务、未知窗口）一律拦截
        return true
    }

    private fun currentTopPackage(): String? {
        try {
            if (topPackageCache != null) return topPackageCache
            val w = windows.firstOrNull { it.isActive } ?: return null
            return w.root?.packageName?.toString()
        } catch (_: Throwable) { return null }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        if (!guardActive()) return

        val pkg = event.packageName?.toString() ?: return
        val cls = event.className?.toString()
        topPackageCache = pkg
        topClassCache = cls

        if (isAllowed(pkg, cls)) return

        // 去重：同一来源短时间内只弹一次
        val now = System.currentTimeMillis()
        if (pkg == lastBouncePkg && now - lastBounceAt < 4000L) return
        lastBouncePkg = pkg
        lastBounceAt = now

        // 稍等窗口稳定后复核再弹回（消除过渡期误判）
        handler.postDelayed({ bounceBack(pkg) }, 400L)
    }

    /** 判断某个前台窗口是否放行。 */
    private fun isAllowed(pkg: String, cls: String?): Boolean {
        if (pkg == packageName) return true
        if (pkg == "com.android.systemui") {
            // 通知栏/快捷设置/锁屏 放行；"最近任务"界面拦截
            val c = cls ?: ""
            return !c.lowercase().contains("recents")
        }
        if (pkg in systemUiPackages) return true
        if (pkg == defaultDialerPackage(this)) return true
        if (pkg == defaultSmsPackage(this)) return true
        if (pkg in enabledImePackages(this)) return true
        return FocusSession.isWhitelisted(this, pkg)
    }

    private fun bounceBack(bouncedPkg: String) {
        if (!guardActive()) return
        if (bouncedPkg != lastBouncePkg) return

        // 复核：此刻顶层仍是该非允许窗口才弹回
        val w = try { windows.firstOrNull { it.isActive } } catch (_: Throwable) { null }
        val top = w?.root?.packageName?.toString()
        val topCls = w?.root?.className?.toString()
        if (top != null && isAllowed(top, topCls)) return
        if (top != null && top != bouncedPkg) return

        try {
            val intent = Intent(this, FocusActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            startActivity(intent)
        } catch (_: Throwable) { }
    }
}
