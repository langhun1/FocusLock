package com.focuslock.app

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import org.json.JSONObject
import java.time.LocalDate
import java.util.Locale

enum class Phase { NONE, WORK, BREAK }

/** 番茄钟循环信息（UI 展示用）。 */
data class CycleInfo(
    val enabled: Boolean,
    val roundCompleted: Int,      // 本轮番茄钟内已完成的工作轮数
    val roundsPerLongBreak: Int,
    val shortBreakMin: Int,
    val longBreakMin: Int,
)

/**
 * 专注会话 / 番茄钟 / 每日历史 / 用户偏好（SharedPreferences 持久化）。
 * Activity / 前台服务 / 无障碍服务跨组件共享同一份状态；
 * 所有阶段结算都在主线程执行，天然串行。
 */
object FocusSession {
    private const val PREFS = "focus_session"
    private const val KEY_START_AT = "start_at_millis"
    private const val KEY_END_AT = "end_at_millis"
    private const val KEY_START_ELAPSED = "start_at_elapsed"   // 单调时钟，防改系统时间
    private const val KEY_END_ELAPSED = "end_at_elapsed"
    private const val KEY_PHASE = "phase"              // "", "work", "break"
    private const val KEY_ROUND = "round"              // 已完成工作轮数
    private const val KEY_CYCLE = "cycle_enabled"
    private const val KEY_WORK_MIN = "cycle_work_min"
    private const val KEY_BREAK_SHORT = "break_short_min"
    private const val KEY_BREAK_LONG = "break_long_min"
    private const val KEY_LONG_AFTER = "long_break_after"
    private const val KEY_HISTORY = "history_days"     // JSON {"yyyy-MM-dd": 分钟数}
    private const val KEY_TOTAL_MIN = "total_focused_minutes"
    private const val KEY_COUNT = "completed_count"
    private const val KEY_PIN = "pin_screen"
    private const val KEY_STRICT = "strict_lock"       // 禅定模式：连桌面和通知栏一起锁
    private const val KEY_VIBRATE = "vibrate_enabled"
    private const val KEY_WHITELIST = "whitelist_pkgs"

    // 番茄钟默认参数
    const val DEFAULT_WORK_MIN = 25
    const val DEFAULT_BREAK_SHORT = 5
    const val DEFAULT_BREAK_LONG = 15
    const val DEFAULT_LONG_AFTER = 4

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ================= 会话（普通专注 / 番茄钟共用） =================

    /**
     * 写入阶段计时：墙钟（重启后兜底）+ 单调时钟（改系统时间无效）。
     * 必须在同一个 Editor 上链式调用，保证两个时钟取自同一时刻。
     */
    private fun SharedPreferences.Editor.putStageTiming(durationMillis: Long): SharedPreferences.Editor {
        val wall = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        return this
            .putLong(KEY_START_AT, wall)
            .putLong(KEY_END_AT, wall + durationMillis)
            .putLong(KEY_START_ELAPSED, elapsed)
            .putLong(KEY_END_ELAPSED, elapsed + durationMillis)
    }

    /** 普通专注：单一工作段。 */
    fun start(context: Context, minutes: Int) {
        prefs(context).edit()
            .putString(KEY_PHASE, "work")
            .putInt(KEY_ROUND, 0)
            .putBoolean(KEY_CYCLE, false)
            .putStageTiming(minutes * 60_000L)
            .apply()
    }

    /** 番茄钟：开始第一个工作段（cycle 配置持久化供后续轮次使用）。 */
    fun startPomodoro(
        context: Context,
        workMinutes: Int,
        shortBreakMin: Int = DEFAULT_BREAK_SHORT,
        longBreakMin: Int = DEFAULT_BREAK_LONG,
        longBreakAfter: Int = DEFAULT_LONG_AFTER,
    ) {
        val p = prefs(context)
        p.edit()
            .putBoolean(KEY_CYCLE, true)
            .putInt(KEY_WORK_MIN, workMinutes)
            .putInt(KEY_BREAK_SHORT, shortBreakMin)
            .putInt(KEY_BREAK_LONG, longBreakMin)
            .putInt(KEY_LONG_AFTER, longBreakAfter)
            .putInt(KEY_ROUND, 0)
            .apply()
        startStage(context, Phase.WORK, workMinutes * 60_000L)
    }

    fun cycleEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_CYCLE, false)

    fun cycleInfo(context: Context): CycleInfo = CycleInfo(
        enabled = cycleEnabled(context),
        roundCompleted = prefs(context).getInt(KEY_ROUND, 0),
        roundsPerLongBreak = prefs(context).getInt(KEY_LONG_AFTER, DEFAULT_LONG_AFTER),
        shortBreakMin = prefs(context).getInt(KEY_BREAK_SHORT, DEFAULT_BREAK_SHORT),
        longBreakMin = prefs(context).getInt(KEY_BREAK_LONG, DEFAULT_BREAK_LONG),
    )

    fun currentPhase(context: Context): Phase = when (prefs(context).getString(KEY_PHASE, "")) {
        "work" -> Phase.WORK
        "break" -> Phase.BREAK
        else -> Phase.NONE
    }

    fun startAtMillis(context: Context): Long = prefs(context).getLong(KEY_START_AT, 0L)
    fun endAtMillis(context: Context): Long = prefs(context).getLong(KEY_END_AT, 0L)

    fun isActive(context: Context): Boolean {
        if (endAtMillis(context) <= 0L) return false
        return remainingMillis(context) > 0L
    }

    /** 当前是否处于"需要上锁"的工作段。 */
    fun isWorkStage(context: Context): Boolean =
        currentPhase(context) == Phase.WORK && isActive(context)

    /** 当前是否处于休息段。 */
    fun isBreakStage(context: Context): Boolean =
        currentPhase(context) == Phase.BREAK && isActive(context)

    /**
     * 剩余毫秒。
     *
     * 以**单调时钟** SystemClock.elapsedRealtime 为准 —— 用户把系统时间往前拨
     * 也不能提前解锁。设备重启后单调时钟归零，自动回退到墙钟（配合 BootReceiver 恢复）。
     */
    fun remainingMillis(context: Context): Long {
        val p = prefs(context)
        val nowElapsed = SystemClock.elapsedRealtime()
        val startElapsed = p.getLong(KEY_START_ELAPSED, 0L)
        val endElapsed = p.getLong(KEY_END_ELAPSED, 0L)
        if (endElapsed > 0L && nowElapsed >= startElapsed) {
            return (endElapsed - nowElapsed).coerceAtLeast(0L)
        }
        // 重启过（或旧数据）：回退到墙钟
        return (p.getLong(KEY_END_AT, 0L) - System.currentTimeMillis()).coerceAtLeast(0L)
    }

    fun plannedMillis(context: Context): Long {
        val p = prefs(context)
        return (p.getLong(KEY_END_AT, 0L) - p.getLong(KEY_START_AT, 0L)).coerceAtLeast(0L)
    }

    /** 开启一个阶段。durationMillis 为**毫秒**（调用方已换算好）。 */
    private fun startStage(context: Context, phase: Phase, durationMillis: Long) {
        prefs(context).edit()
            .putString(KEY_PHASE, if (phase == Phase.WORK) "work" else "break")
            .putStageTiming(durationMillis)
            .apply()
    }

    private fun clearSessionState(context: Context) {
        prefs(context).edit()
            .remove(KEY_START_AT)
            .remove(KEY_END_AT)
            .remove(KEY_START_ELAPSED)
            .remove(KEY_END_ELAPSED)
            .remove(KEY_PHASE)
            .apply()
    }

    /**
     * 结算当前已到期的阶段并推进状态机（仅主线程调用）。
     * @return 本次是否由"这个调用方"完成结算。false = 无到期阶段或已被他人结算，调用方应静默返回。
     */
    fun settleStage(context: Context): Boolean {
        val p = prefs(context)
        val endAt = p.getLong(KEY_END_AT, 0L)
        if (endAt <= 0L) return false
        // 用单调计时判断，改系统时间不会让阶段提前结算
        if (remainingMillis(context) > 0L) return false

        val phase = currentPhase(context)
        val cycle = p.getBoolean(KEY_CYCLE, false)
        when (phase) {
            Phase.WORK -> {
                val startAt = p.getLong(KEY_START_AT, 0L)
                val elapsed = (endAt - startAt).coerceAtLeast(0L)
                val minutes = (elapsed / 60_000L).coerceAtLeast(1L)
                addToHistory(context, minutes)
                val total = p.getLong(KEY_TOTAL_MIN, 0L) + minutes
                val count = p.getInt(KEY_COUNT, 0) + 1
                if (cycle) {
                    val round = p.getInt(KEY_ROUND, 0) + 1
                    val after = p.getInt(KEY_LONG_AFTER, DEFAULT_LONG_AFTER)
                    val breakLen = if (round % after == 0) {
                        p.getInt(KEY_BREAK_LONG, DEFAULT_BREAK_LONG)
                    } else {
                        p.getInt(KEY_BREAK_SHORT, DEFAULT_BREAK_SHORT)
                    }
                    p.edit()
                        .putLong(KEY_TOTAL_MIN, total)
                        .putInt(KEY_COUNT, count)
                        .putInt(KEY_ROUND, round)
                        .apply()
                    startStage(context, Phase.BREAK, breakLen * 60_000L)
                } else {
                    p.edit()
                        .putLong(KEY_TOTAL_MIN, total)
                        .putInt(KEY_COUNT, count)
                        .apply()
                    clearSessionState(context)
                }
            }
            Phase.BREAK -> {
                if (cycle) {
                    val workMin = p.getInt(KEY_WORK_MIN, DEFAULT_WORK_MIN)
                    startStage(context, Phase.WORK, workMin * 60_000L)
                } else {
                    clearSessionState(context)
                }
            }
            Phase.NONE -> return false
        }
        return true
    }

    /** 手动结束（提前退出 / 停止番茄钟），不计入完成统计。 */
    fun abort(context: Context) {
        clearSessionState(context)
        // 保留 cycle 配置，但本次会话的轮数清零
        prefs(context).edit().putInt(KEY_ROUND, 0).apply()
    }

    // ================= 每日历史统计 =================

    private fun historyJson(context: Context): JSONObject = try {
        JSONObject(prefs(context).getString(KEY_HISTORY, "{}") ?: "{}")
    } catch (_: Throwable) { JSONObject() }

    private fun addToHistory(context: Context, minutes: Long) {
        val obj = historyJson(context)
        val day = LocalDate.now().toString()
        obj.put(day, obj.optLong(day, 0L) + minutes)
        prefs(context).edit().putString(KEY_HISTORY, obj.toString()).apply()
    }

    /** 全部历史：date("yyyy-MM-dd") -> 专注分钟数（按日期升序）。 */
    fun history(context: Context): LinkedHashMap<String, Long> {
        val obj = historyJson(context)
        val map = LinkedHashMap<String, Long>()
        val keys = obj.keys().asSequence().toList().sorted()
        for (k in keys) map[k] = obj.optLong(k, 0L)
        return map
    }

    /** 用导入数据整体覆盖历史（备份恢复用）。 */
    fun replaceHistory(context: Context, map: Map<String, Long>) {
        val obj = JSONObject()
        for ((k, v) in map) obj.put(k, v)
        prefs(context).edit().putString(KEY_HISTORY, obj.toString()).apply()
    }

    fun minutesOn(context: Context, dateKey: String): Long =
        historyJson(context).optLong(dateKey, 0L)

    fun todayMinutes(context: Context): Long =
        minutesOn(context, LocalDate.now().toString())

    fun monthTotalMinutes(context: Context, year: Int, month: Int): Long {
        val prefix = "%04d-%02d".format(Locale.US, year, month)
        return history(context).filterKeys { it.startsWith(prefix) }.values.sum()
    }

    fun totalMinutes(context: Context): Long = prefs(context).getLong(KEY_TOTAL_MIN, 0L)
    fun completedCount(context: Context): Int = prefs(context).getInt(KEY_COUNT, 0)

    // ================= 偏好：屏幕固定 / 震动 =================

    /**
     * 屏幕固定（强锁模式）：开启后无法返回桌面。
     * 默认为 false —— 即"允许回桌面，打开其它应用才拉回"的温和锁模式。
     */
    fun pinEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_PIN, false)
    fun setPinEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_PIN, enabled).apply()
    }

    /**
     * 禅定严格模式：专注期间连桌面（Launcher）和通知栏一起锁死，Home 键形同虚设。
     * 默认 false —— 保留原「允许回桌面 / 下拉通知栏」的温和锁。
     */
    fun strictEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_STRICT, false)
    fun setStrictEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_STRICT, enabled).apply()
    }

    /** 结束/阶段切换时是否震动。 */
    fun vibrateEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_VIBRATE, true)
    fun setVibrateEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_VIBRATE, enabled).apply()
    }

    // ================= 偏好：白名单应用 =================

    fun whitelist(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_WHITELIST, emptySet()) ?: emptySet()

    fun setWhitelist(context: Context, packages: Set<String>) {
        prefs(context).edit().putStringSet(KEY_WHITELIST, packages).apply()
    }

    fun isWhitelisted(context: Context, packageName: String): Boolean =
        packageName in whitelist(context)

    // ================= 工具 =================

    fun formatTime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%02d:%02d", m, s)
        }
    }
}
