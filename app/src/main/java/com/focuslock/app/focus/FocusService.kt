package com.focuslock.app.focus

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import com.focuslock.app.FocusSession
import com.focuslock.app.MainActivity
import com.focuslock.app.Phase
import com.focuslock.app.R
import com.focuslock.app.admin.KioskManager
import com.focuslock.app.util.vibrateFinish

/**
 * 前台服务：无论屏幕是否点亮 / 界面是否存活，都保证：
 * 1) 当前阶段（工作/休息）准时结束；
 * 2) 结束时震动 + 提示音 + 通知；
 * 3) 番茄钟模式下自动推进 工作→休息→工作…，直到用户手动停止。
 */
class FocusService : Service() {

    companion object {
        const val ACTION_START = "com.focuslock.app.action.START"
        const val ACTION_RESUME = "com.focuslock.app.action.RESUME"
        const val EXTRA_MINUTES = "minutes"
        const val EXTRA_MODE = "mode"          // "focus" 或 "pomodoro"
        const val MODE_FOCUS = "focus"
        const val MODE_POMODORO = "pomodoro"
        const val NOTIF_ID_RUNNING = 1001
        const val NOTIF_ID_DONE = 1002
        const val NOTIF_ID_STAGE = 1003
        const val CHANNEL_RUNNING = "focus_running"
        const val CHANNEL_DONE = "focus_done"

        fun startFocus(context: Context, minutes: Int) {
            start(context, MODE_FOCUS, minutes)
        }

        fun startPomodoro(context: Context, workMinutes: Int) {
            start(context, MODE_POMODORO, workMinutes)
        }

        private fun start(context: Context, mode: String, minutes: Int) {
            val intent = Intent(context, FocusService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_MODE, mode)
                .putExtra(EXTRA_MINUTES, minutes)
            context.startForegroundService(intent)
        }

        /** 会话已在番茄钟推进时由界面兜底调用：确保服务存活并接管后续阶段计时。 */
        fun resume(context: Context) {
            try {
                context.startForegroundService(
                    Intent(context, FocusService::class.java).setAction(ACTION_RESUME)
                )
            } catch (_: Throwable) { }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var ticker: Runnable? = null
    private var doneRunnable: Runnable? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 会话期间持续落实 Device Owner 强锁策略（未配成 Owner 时无副作用）
        KioskManager.applyDeviceOwnerPolicies(this)

        when (intent?.action) {
            ACTION_START -> {
                val minutes = intent.getIntExtra(EXTRA_MINUTES, 25)
                val mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_FOCUS
                // 幂等：会话已在进行则保持，避免重复启动覆盖
                if (!FocusSession.isActive(this)) {
                    if (mode == MODE_POMODORO) {
                        FocusSession.startPomodoro(this, minutes)
                    } else {
                        FocusSession.start(this, minutes)
                    }
                }
                resumeIfActive()
            }
            // ACTION_RESUME，或 null（START_STICKY 被系统重启）：恢复已有会话
            else -> resumeIfActive()
        }
        return START_STICKY
    }

    private fun resumeIfActive() {
        if (FocusSession.isActive(this)) {
            ensureChannels(this)
            startAsForeground(buildRunningNotification())
            acquireWakeLock()
            scheduleTicker()
            scheduleStageEnd()
        } else {
            stopSelf()
        }
    }

    /**
     * 用户从「最近任务」把应用划掉时触发：
     * 工作段立刻把专注页拉回来，避免"划掉即解锁"。
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (FocusSession.isActive(this)) {
            launchFocusScreen()
            // 服务自身继续存活（START_STICKY + 重新调度计时）
            scheduleStageEnd()
            scheduleTicker()
        }
    }

    private fun startAsForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID_RUNNING, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID_RUNNING, notification)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        releaseWakeLock()
        super.onDestroy()
    }

    // ---- 阶段计时 ----
    private fun scheduleTicker() {
        ticker?.let { handler.removeCallbacks(it) }
        val task = object : Runnable {
            override fun run() {
                if (FocusSession.isActive(this@FocusService)) {
                    updateRunningNotification()
                    handler.postDelayed(this, 15_000L)
                }
            }
        }
        ticker = task
        handler.postDelayed(task, 15_000L)
    }

    private fun scheduleStageEnd() {
        doneRunnable?.let { handler.removeCallbacks(it) }
        val delay = FocusSession.remainingMillis(this).coerceAtLeast(0L)
        val task = Runnable { onStageEnd() }
        doneRunnable = task
        handler.postDelayed(task, delay)
    }

    /** 阶段到期（主线程；与界面兜底逻辑天然串行，只有 settle 成功的一方做提醒）。 */
    private fun onStageEnd() {
        val planned = FocusSession.plannedMillis(this)
        val settled = FocusSession.settleStage(this)

        if (!settled) {
            // 界面兜底已结算：若会话还在（新阶段），续上计时与通知
            if (FocusSession.isActive(this)) {
                scheduleStageEnd()
                scheduleTicker()
                updateRunningNotification()
            } else {
                stopSilently()
            }
            return
        }

        val phase = FocusSession.currentPhase(this)
        val info = FocusSession.cycleInfo(this)
        when (phase) {
            Phase.BREAK -> {
                // 工作 → 休息（通知自带响铃）
                vibrateFinish(this)
                val longBreak = info.roundCompleted > 0 && info.roundCompleted % info.roundsPerLongBreak == 0
                val title = "第 ${info.roundCompleted} 轮完成 🍅"
                val text = if (longBreak) {
                    "连续完成 ${info.roundsPerLongBreak} 轮，长休息 ${info.longBreakMin} 分钟！"
                } else {
                    "休息 ${info.shortBreakMin} 分钟，喝口水吧"
                }
                postStageNotification(title, text)
                keepRunningAndShow()
            }
            Phase.WORK -> {
                // 休息 → 工作
                vibrateFinish(this)
                postStageNotification(
                    "休息结束 ⏰",
                    "开始第 ${info.roundCompleted + 1} 轮专注，加油！"
                )
                keepRunningAndShow()
            }
            else -> {
                // 普通专注完成（阶段已清理）
                vibrateFinish(this)
                if (planned > 0L) postDoneNotification(planned)
                stopSilently()
                launchDoneScreen()
            }
        }
    }

    private fun keepRunningAndShow() {
        scheduleStageEnd()
        scheduleTicker()
        updateRunningNotification()
        launchFocusScreen()
    }

    private fun stopSilently() {
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ---- 通知 ----
    private fun ensureChannels(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_RUNNING,
                context.getString(R.string.channel_focus),
                NotificationManager.IMPORTANCE_LOW
            ).apply { setShowBadge(false) }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_DONE,
                context.getString(R.string.channel_focus_done),
                NotificationManager.IMPORTANCE_HIGH
            ).apply { enableVibration(true) }
        )
    }

    private fun buildRunningNotification(): Notification {
        val phase = FocusSession.currentPhase(this)
        val remaining = FocusSession.remainingMillis(this)
        val prefix = if (phase == Phase.BREAK) "休息中" else if (FocusSession.cycleEnabled(this)) "专注中" else "专注进行中"
        val info = FocusSession.cycleInfo(this)
        val detail = when {
            phase == Phase.BREAK -> "已完成 ${info.roundCompleted} 轮 · 剩余 ${FocusSession.formatTime(remaining)}"
            FocusSession.cycleEnabled(this) -> "第 ${info.roundCompleted + 1} 轮 · 剩余 ${FocusSession.formatTime(remaining)}"
            else -> "剩余 ${FocusSession.formatTime(remaining)}"
        }
        return Notification.Builder(this, CHANNEL_RUNNING)
            .setSmallIcon(R.drawable.ic_stat_focus)
            .setContentTitle(prefix)
            .setContentText(detail)
            .setOngoing(true)
            .setShowWhen(false)
            .build()
    }

    private fun updateRunningNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID_RUNNING, buildRunningNotification())
    }

    /** 阶段切换的高优先级提醒（点按回到专注页）。 */
    private fun postStageNotification(title: String, text: String) {
        val pi = PendingIntent.getActivity(
            this,
            1,
            Intent(this, FocusActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = Notification.Builder(this, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_stat_focus)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID_STAGE, notif)
    }

    private fun postDoneNotification(settledMillis: Long) {
        val minutes = (settledMillis / 60_000L).coerceAtLeast(1L)
        val pi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(MainActivity.EXTRA_SHOW_DONE, true)
                .putExtra(MainActivity.EXTRA_DONE_MINUTES, minutes),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = Notification.Builder(this, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_stat_focus)
            .setContentTitle(getString(R.string.done_notif_title))
            .setContentText(getString(R.string.done_notif_text, minutes.toString()))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID_DONE, notif)
    }

    private fun launchDoneScreen() {
        try {
            val intent = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(MainActivity.EXTRA_SHOW_DONE, true)
            startActivity(intent)
        } catch (_: Throwable) { }
    }

    private fun launchFocusScreen() {
        try {
            startActivity(
                Intent(this, FocusActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        } catch (_: Throwable) { }
    }

    // ---- 唤醒锁 ----
    private fun acquireWakeLock() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FocusLock:Countdown")
            wl.setReferenceCounted(false)
            wl.acquire(12 * 60 * 60 * 1000L)
            wakeLock = wl
        } catch (_: Throwable) { }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Throwable) { }
        wakeLock = null
    }
}
