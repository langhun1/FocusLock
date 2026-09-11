package com.focuslock.app.util

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.telecom.TelecomManager
import android.view.accessibility.AccessibilityManager
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

data class AppEntry(
    val label: String,
    val packageName: String,
    val icon: Drawable?,
)

/** 查询所有带桌面入口的应用（按 label 排序）。 */
fun loadLauncherApps(context: Context): List<AppEntry> {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val resolveList: List<ResolveInfo> = pm.queryIntentActivities(intent, 0)
    val seen = HashSet<String>()
    return resolveList
        .filter { seen.add(it.activityInfo.packageName) }
        .map { ri ->
            val ai = ri.activityInfo
            AppEntry(
                label = ri.loadLabel(pm)?.toString() ?: ai.packageName,
                packageName = ai.packageName,
                icon = try { ai.loadIcon(pm) } catch (_: Throwable) { null },
            )
        }
        .sortedBy { it.label.lowercase() }
}

/** Drawable → Compose ImageBitmap（自适应图标等会被栅格化）。 */
fun Drawable.toImageBitmapOrNull(): ImageBitmap? = try {
    val bmp: Bitmap = when {
        this is BitmapDrawable && bitmap != null -> bitmap
        else -> {
            val w = if (intrinsicWidth > 0) intrinsicWidth else 108
            val h = if (intrinsicHeight > 0) intrinsicHeight else 108
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            setBounds(0, 0, w, h)
            draw(c)
            b
        }
    }
    bmp.asImageBitmap()
} catch (_: Throwable) { null }

fun isAccessibilityServiceEnabled(context: Context, serviceClass: Class<*>): Boolean {
    val expected = ComponentName(context, serviceClass).flattenToString()
    val enabled = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    ) ?: return false
    return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
}

fun openAccessibilitySettings(context: Context) {
    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** 系统「固定屏幕」是否已启用（Settings.Secure: lock_to_app_enabled）。 */
fun isScreenPinningEnabled(context: Context): Boolean = try {
    Settings.Secure.getInt(context.contentResolver, "lock_to_app_enabled", 0) == 1
} catch (_: Throwable) { false }

/** 打开系统「安全」设置页（「固定屏幕」开关在里面）。 */
fun openSecuritySettings(context: Context) {
    try {
        context.startActivity(
            Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (_: Throwable) {
        try {
            context.startActivity(
                Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Throwable) { }
    }
}

fun isIgnoringBatteryOptimizations(context: Context): Boolean {
    return try {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager?
        pm != null && pm.isIgnoringBatteryOptimizations(context.packageName)
    } catch (_: Throwable) { false }
}

fun requestIgnoreBatteryOptimizations(context: Context) {
    try {
        val intent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            android.net.Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    } catch (_: Throwable) { }
}

/** 默认拨号应用包名 */
fun defaultDialerPackage(context: Context): String? = try {
    (context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager?)?.defaultDialerPackage
} catch (_: Throwable) { null }

/** 默认短信应用包名（系统设置中存储的 sms_default_application） */
fun defaultSmsPackage(context: Context): String? = try {
    Settings.Secure.getString(context.contentResolver, "sms_default_application")
} catch (_: Throwable) { null }

/** 系统桌面（launcher）包名 */
fun homeLauncherPackage(context: Context): String? = try {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    val resolveInfo = pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
    resolveInfo?.activityInfo?.packageName
} catch (_: Throwable) { null }

/** 已启用的输入法包名集合（防止打字时被误弹回） */
fun enabledImePackages(context: Context): Set<String> = try {
    Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_INPUT_METHODS
    )?.split(':')
        ?.mapNotNull { it.substringBefore('/').takeIf { s -> s.isNotEmpty() } }
        ?.toSet() ?: emptySet()
} catch (_: Throwable) { emptySet() }

/** 无障碍服务是否处于"工作中"状态（连接上且已启用） */
fun isAccessibilityConnected(context: Context, serviceClass: Class<*>): Boolean {
    if (!isAccessibilityServiceEnabled(context, serviceClass)) return false
    return try {
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val expected = ComponentName(context, serviceClass)
        am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { ComponentName.unflattenFromString(it.id) == expected }
    } catch (_: Throwable) { false }
}
