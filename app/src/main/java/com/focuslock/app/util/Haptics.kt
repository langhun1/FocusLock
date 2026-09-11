package com.focuslock.app.util

import android.content.Context
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import com.focuslock.app.FocusSession

/** 结束提醒：多段强震动（用户可在设置里关闭）。 */
fun vibrateFinish(context: Context) {
    if (!FocusSession.vibrateEnabled(context)) return
    try {
        val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator?
            ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(
                VibrationEffect.createWaveform(
                    longArrayOf(0, 700, 250, 700, 250, 900),
                    -1
                )
            )
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(longArrayOf(0, 700, 250, 700, 250, 900), -1)
        }
    } catch (_: Throwable) { }
}

/** 短促一次震动（交互反馈）。 */
fun vibrateTap(context: Context) {
    try {
        val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator? ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(60)
        }
    } catch (_: Throwable) { }
}

/** 播放默认通知提示音（若被系统静音则安静返回）。 */
fun playNotificationSound(context: Context) {
    try {
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) ?: return
        val tone = RingtoneManager.getRingtone(context, uri) ?: return
        if (!tone.isPlaying) tone.play()
    } catch (_: Throwable) { }
}
