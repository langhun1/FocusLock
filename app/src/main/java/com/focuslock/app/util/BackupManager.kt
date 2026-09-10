package com.focuslock.app.util

import android.content.Context
import android.util.Base64
import com.focuslock.app.FocusSession
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * 本地「恢复码」：把用户数据打包成一个可复制/保存的字符串。
 *
 * 导出内容：白名单、专注历史、屏幕固定偏好、专业版授权。
 * 卸载重装（或换机）后，在「数据备份」页粘贴恢复码即可全部找回。
 *
 * 编码格式：JSON → GZIP → Base64（无换行）。
 * 注意：恢复码含专业版授权，本质是"账号凭据"，请提醒用户勿分享。
 */
object BackupManager {

    private const val FORMAT_VERSION = 1

    /** 导出：返回恢复码字符串（可能较长，用复制而非手输）。 */
    fun export(context: Context): String {
        val json = JSONObject()
        json.put("v", FORMAT_VERSION)
        json.put("app", "focuslock")

        // 白名单
        val wl = JSONArray()
        FocusSession.whitelist(context).sorted().forEach { wl.put(it) }
        json.put("whitelist", wl)

        // 专注历史
        val hist = JSONObject()
        FocusSession.history(context).forEach { (k, v) -> hist.put(k, v) }
        json.put("history", hist)

        // 偏好
        json.put("pin", FocusSession.pinEnabled(context))

        // 专业版授权
        json.put("pro", LicenseManager.isPro(context))

        return Base64.encodeToString(gzip(json.toString().toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }

    /** 导入：返回结果（成功/失败 + 说明）。 */
    fun import(context: Context, code: String): ImportResult {
        return try {
            val cleaned = code.trim().replace(Regex("\\s+"), "")
            val bytes = Base64.decode(cleaned, Base64.NO_WRAP)
            val json = JSONObject(String(gunzip(bytes), Charsets.UTF_8))
            if (json.optString("app") != "focuslock") {
                return ImportResult(false, "这不是专注锁的恢复码")
            }

            // 白名单
            val wl = HashSet<String>()
            val arr = json.optJSONArray("whitelist")
            if (arr != null) {
                for (i in 0 until arr.length()) arr.optString(i)?.let { wl.add(it) }
            }
            FocusSession.setWhitelist(context, wl)

            // 历史
            val hist = LinkedHashMap<String, Long>()
            val histObj = json.optJSONObject("history")
            if (histObj != null) {
                val keys = histObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    hist[k] = histObj.optLong(k, 0L)
                }
            }
            FocusSession.replaceHistory(context, hist)

            // 偏好
            FocusSession.setPinEnabled(context, json.optBoolean("pin", true))

            // 专业版
            LicenseManager.setProForRestore(context, json.optBoolean("pro", false))

            ImportResult(true, "恢复成功：白名单 ${wl.size} 个，专注记录 ${hist.size} 天，专业版${if (json.optBoolean("pro", false)) "已" else "未"}恢复")
        } catch (_: Throwable) {
            ImportResult(false, "恢复码无效或已损坏，请核对后重新粘贴")
        }
    }

    data class ImportResult(val ok: Boolean, val message: String)

    private fun gzip(bytes: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(bytes) }
        return bos.toByteArray()
    }

    private fun gunzip(bytes: ByteArray): ByteArray =
        GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }
}
