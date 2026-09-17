package com.focuslock.app.admin

import android.app.Activity
import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.UserManager
import android.util.Log
import com.focuslock.app.FocusSession
import com.focuslock.app.MainActivity

/**
 * Device Owner / kiosk（专用设备）强锁。
 *
 * 普通 APK 永远锁不死：系统始终保留「强制停止 / 重启 / 卸载 / 安全模式」几条硬通道。
 * 只有把本 App 配成 **Device Owner**，Android 才允许它：
 *   - 屏蔽「强行停止」与「卸载」（setUninstallBlocked）；
 *   - 进入真正的 Lock Task（用户无法用「返回+最近任务」取消固定）；
 *   - 专注期间关掉状态栏 / 最近任务 / Home / 电源菜单（LOCK_TASK_FEATURE_NONE）；
 *   - 禁用安全模式、恢复出厂设置、改系统时间、新增用户。
 *
 * 配置方式（一次性，Device Owner 无法由 App 自行申请）：
 *   1) 设备恢复出厂 → 开机后**先不要登录任何账号** → 安装本 App 并打开一次；
 *   2) 电脑执行：adb shell dpm set-device-owner com.focuslock.app/com.focuslock.app.admin.FocusDeviceAdminReceiver
 *
 * 未配成 Device Owner 时，本类所有方法安全退化为 no-op，
 * App 仍按原来的「无障碍 + 屏幕固定」温和锁运行。
 *
 * 解除：本 App 的 Device Owner 身份是 Android 强绑定的，只能
 *   - 用管理员码（本机专业版激活码）调 [releaseDeviceOwnerPolicies] 解除全部限制，再恢复出厂；或
 *   - 直接恢复出厂设置。
 */
object KioskManager {

    private const val TAG = "KioskManager"

    /** 长期限制（安全模式 / 恢复出厂 / 调试 / 新用户 / 改时间）。 */
    private fun persistentRestrictions(): List<String> {
        val list = mutableListOf(
            UserManager.DISALLOW_FACTORY_RESET,
            UserManager.DISALLOW_DEBUGGING_FEATURES,
            UserManager.DISALLOW_ADD_USER,
            UserManager.DISALLOW_CONFIG_DATE_TIME,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            list += UserManager.DISALLOW_SAFE_BOOT
        }
        return list
    }

    fun admin(context: Context): ComponentName =
        ComponentName(context.applicationContext, FocusDeviceAdminReceiver::class.java)

    private fun dpm(context: Context): DevicePolicyManager? = try {
        context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
    } catch (_: Throwable) { null }

    /** 本 App 是否已是 Device Owner —— 「真·关不掉」的唯一前提。 */
    fun isDeviceOwner(context: Context): Boolean = try {
        dpm(context)?.isDeviceOwnerApp(context.packageName) == true
    } catch (_: Throwable) { false }

    /** 是否已激活为普通设备管理员（可让卸载前先取消激活，但拦不住强制停止）。 */
    fun isDeviceAdminActive(context: Context): Boolean = try {
        dpm(context)?.isAdminActive(admin(context)) == true
    } catch (_: Throwable) { false }

    /** 展示/复制给卖家的预配命令。 */
    fun provisioningCommand(context: Context): String =
        "adb shell dpm set-device-owner ${admin(context).flattenToString()}"

    /**
     * 引导用户把本 App 激活成**普通设备管理员**（无需恢复出厂、无需 ADB）。
     *
     * 效果：卸载本 App 前必须先「取消激活」，专注中途手滑卸载会多一道拦截。
     * 注意：它拦不住「强制停止」——那只有 Device Owner 才能屏蔽。
     */
    fun requestDeviceAdmin(context: Context) {
        try {
            val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin(context))
                .putExtra(
                    DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    "开启后，卸载或停用专注锁前必须先取消激活，防止专注中途手滑把 App 卸掉。"
                )
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (_: Throwable) { }
    }

    /**
     * 落实所有「长期有效」的 Device Owner 策略（幂等，可反复调用）。
     * 未配成 Device Owner 时直接返回。
     */
    fun applyDeviceOwnerPolicies(context: Context) {
        val dpm = dpm(context) ?: return
        if (!isDeviceOwner(context)) return
        val admin = admin(context)
        val pkg = context.packageName

        // 1) 允许本 App 进入 Lock Task（kiosk）
        try { dpm.setLockTaskPackages(admin, arrayOf(pkg)) } catch (t: Throwable) { log(t) }

        // 2) 禁止卸载
        try { dpm.setUninstallBlocked(admin, pkg, true) } catch (t: Throwable) { log(t) }

        // 3) 用户限制
        persistentRestrictions().forEach { addRestriction(context, it) }

        // 4) 常驻桌面：按 Home 永远回到本 App
        setAsPersistentHome(context)
    }

    /**
     * 当前是否真的处于系统「固定 / Lock Task」状态。
     * 用户手动取消固定后会立刻变回 false —— 用来触发自动重新固定。
     */
    fun isLockTaskActive(context: Context): Boolean = try {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        am != null && am.getLockTaskModeState() != ActivityManager.LOCK_TASK_MODE_NONE
    } catch (_: Throwable) { false }

    /** 当前是否**应该**处于强锁：工作段 + （Device Owner 或 用户开了屏幕固定）。 */
    fun shouldEngageWorkLock(context: Context): Boolean =
        FocusSession.isWorkStage(context) &&
            (isDeviceOwner(context) || FocusSession.pinEnabled(context))

    /** 专注工作段开始：进入 Lock Task 并关掉所有逃生口。 */
    fun enterWorkLock(activity: Activity) {
        val context = activity.applicationContext
        applyDeviceOwnerPolicies(context)

        if (isDeviceOwner(context)) {
            val dpm = dpm(context)
            val admin = admin(context)
            // 关闭 Home / 最近任务 / 通知栏 / 电源菜单 / 锁屏 / 转屏等全部 Lock Task 特性
            if (dpm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                try {
                    dpm.setLockTaskFeatures(admin, DevicePolicyManager.LOCK_TASK_FEATURE_NONE)
                } catch (t: Throwable) { log(t) }
            }
            if (dpm != null) {
                try { dpm.setStatusBarDisabled(admin, true) } catch (t: Throwable) { log(t) }
            }
        }

        try { activity.startLockTask() } catch (t: Throwable) { log(t) }
    }

    /** 工作段结束 / 休息段：退出 Lock Task 并恢复状态栏。 */
    fun exitWorkLock(activity: Activity) {
        try { activity.stopLockTask() } catch (t: Throwable) { log(t) }
        restoreStatusBar(activity.applicationContext)
    }

    /** 只恢复状态栏（不碰 lock task）。 */
    fun restoreStatusBar(context: Context) {
        if (!isDeviceOwner(context)) return
        val dpm = dpm(context) ?: return
        try { dpm.setStatusBarDisabled(admin(context), false) } catch (t: Throwable) { log(t) }
    }

    /**
     * 管理员解除：撤销全部 Device Owner 限制，让设备恢复可正常使用。
     * 调用方必须先校验管理员码。
     *
     * 注意：Android 不允许 App 自行摘掉 Device Owner 身份，
     * 解除限制后仍需「恢复出厂设置」才能彻底移除本 App 的设备所有者身份。
     */
    fun releaseDeviceOwnerPolicies(context: Context) {
        val dpm = dpm(context) ?: return
        if (!isDeviceOwner(context)) return
        val admin = admin(context)
        val pkg = context.packageName

        try { dpm.setStatusBarDisabled(admin, false) } catch (t: Throwable) { log(t) }
        try { dpm.setUninstallBlocked(admin, pkg, false) } catch (t: Throwable) { log(t) }
        try { dpm.setLockTaskPackages(admin, emptyArray()) } catch (t: Throwable) { log(t) }
        try { dpm.clearPackagePersistentPreferredActivities(admin, pkg) } catch (t: Throwable) { log(t) }
        persistentRestrictions().forEach { clearRestriction(context, it) }
    }

    /**
     * 校验管理员码：使用本机专业版激活码（由卖家凭 tools/license-gen.js 生成，
     * 买家拿不到私钥就生成不出）。
     */
    fun isAdminCode(context: Context, input: String): Boolean {
        val cleaned = input.trim().uppercase().replace("-", "").replace(" ", "")
        if (cleaned.isEmpty()) return false
        return cleaned == com.focuslock.app.util.LicenseManager.expectedCode(context)
    }

    // ---- 内部 ----

    private fun setAsPersistentHome(context: Context) {
        val dpm = dpm(context) ?: return
        try {
            val filter = IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addCategory(Intent.CATEGORY_DEFAULT)
            }
            dpm.addPersistentPreferredActivity(
                admin(context),
                filter,
                ComponentName(context, MainActivity::class.java)
            )
        } catch (t: Throwable) { log(t) }
    }

    private fun addRestriction(context: Context, key: String) {
        val dpm = dpm(context) ?: return
        try { dpm.addUserRestriction(admin(context), key) } catch (t: Throwable) { log(t) }
    }

    private fun clearRestriction(context: Context, key: String) {
        val dpm = dpm(context) ?: return
        try { dpm.clearUserRestriction(admin(context), key) } catch (t: Throwable) { log(t) }
    }

    private fun log(t: Throwable) {
        Log.w(TAG, "kiosk op failed: ${t.message}")
    }
}
