package com.focuslock.app.util

import android.content.Context
import android.provider.Settings
import java.util.Locale
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import java.security.MessageDigest

/**
 * 专业版（本地一次性买断）激活。
 *
 * 机制：App 生成设备码（12 位大写十六进制，绑定 ANDROID_ID）；
 * 激活码 = HMAC-SHA256(设备码, 密钥) 前 16 位大写十六进制。
 * 卖家把设备码发给买家后，用 tools/license-gen 脚本生成对应激活码。
 *
 * 注意：本地校验只能防君子，无法防逆向（把 SECRET 抠出来就能自制激活码）。
 * 若要长期正经售卖，请改为服务器端签名验证（见 README「商业化进阶」）。
 */
object LicenseManager {

    private const val PREFS = "focus_license"
    private const val KEY_PRO = "pro_activated"
    private const val KEY_DEVICE = "device_code"

    // 与 tools/license-gen.js 中的密钥必须一致！
    private const val SECRET = "FocusLock#Pro@2026#9f3a2c7b"

    private const val DEVICE_CODE_LEN = 12
    private const val ACTIVATION_CODE_LEN = 16

    /** 免费版白名单数量上限 */
    const val FREE_WHITELIST_LIMIT = 3

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 展示/上送设备码（12 位大写 hex；显示时按 4-4-4 分组）。 */
    fun deviceCode(context: Context): String {
        val p = prefs(context)
        p.getString(KEY_DEVICE, null)?.let { return it }
        val androidId = try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        } catch (_: Throwable) { null }
        val code = sha256Hex(androidId ?: UUID.randomUUID().toString())
            .uppercase(Locale.US)
            .take(DEVICE_CODE_LEN)
        p.edit().putString(KEY_DEVICE, code).apply()
        return code
    }

    fun formattedDeviceCode(context: Context): String {
        val c = deviceCode(context)
        return c.chunked(4).joinToString("-")
    }

    /** 该设备应匹配的激活码。 */
    fun expectedCode(context: Context): String =
        hmacSha256Hex(deviceCode(context), SECRET)
            .uppercase(Locale.US)
            .take(ACTIVATION_CODE_LEN)

    fun isPro(context: Context): Boolean = prefs(context).getBoolean(KEY_PRO, false)

    /** 从恢复码导入时恢复专业版授权（跨设备迁移，见 BackupManager）。 */
    fun setProForRestore(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_PRO, enabled).apply()
    }

    /** 校验并激活。输入允许带分隔符与大小写。 */
    fun activate(context: Context, input: String): Boolean {
        val cleaned = input.trim().uppercase(Locale.US).replace("-", "").replace(" ", "")
        if (cleaned != expectedCode(context)) return false
        prefs(context).edit().putBoolean(KEY_PRO, true).apply()
        return true
    }

    private fun sha256Hex(s: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(s.toByteArray(Charsets.UTF_8))
            .toHex()

    private fun hmacSha256Hex(data: String, key: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(data.toByteArray(Charsets.UTF_8)).toHex()
    }

    private fun ByteArray.toHex(): String =
        joinToString("") { "%02x".format(it.toInt() and 0xFF) }
}
