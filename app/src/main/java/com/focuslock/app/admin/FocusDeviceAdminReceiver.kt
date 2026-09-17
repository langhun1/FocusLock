package com.focuslock.app.admin

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent

/**
 * 设备管理员 / Device Owner 接收器。
 *
 * 只有在「设置 → 安全 → 设备管理应用」里激活、或用 ADB 把它配成
 * Device Owner 之后，KioskManager 里的强锁策略才会生效。
 *
 * 配置成 Device Owner（设备需恢复出厂 / 全新且未登录任何账号）：
 *   adb shell dpm set-device-owner com.focuslock.app/com.focuslock.app.admin.FocusDeviceAdminReceiver
 */
class FocusDeviceAdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        // 一旦被激活/预配，立刻落实长期策略
        KioskManager.applyDeviceOwnerPolicies(context)
    }

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
    }
}
