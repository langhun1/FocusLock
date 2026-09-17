package com.focuslock.app.lock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.focuslock.app.FocusSession
import com.focuslock.app.admin.KioskManager
import com.focuslock.app.focus.FocusActivity
import com.focuslock.app.focus.FocusService

/**
 * 开机 / 应用升级后自恢复：
 * 1) 重新落实 Device Owner 的长期策略（重启后限制仍然生效，这里做幂等兜底）；
 * 2) 若上次专注还没结束，重新拉起前台服务与专注页 —— 堵住「重启即解锁」。
 *
 * 另外：Device Owner 模式下本 App 被设为常驻桌面，系统开机本身就会拉起 MainActivity，
 * 这里再兜一层，保证会话被恢复。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return

        KioskManager.applyDeviceOwnerPolicies(context)

        if (!FocusSession.isActive(context)) return

        try { FocusService.resume(context) } catch (_: Throwable) { }
        try {
            context.startActivity(
                Intent(context, FocusActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        } catch (_: Throwable) { }
    }
}
