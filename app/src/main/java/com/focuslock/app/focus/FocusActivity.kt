package com.focuslock.app.focus

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.focuslock.app.FocusSession
import com.focuslock.app.MainActivity
import com.focuslock.app.Phase
import com.focuslock.app.ui.AccentBlue
import com.focuslock.app.ui.AccentGreen
import com.focuslock.app.ui.DangerRed
import com.focuslock.app.ui.FocusLockTheme
import com.focuslock.app.util.AppEntry
import com.focuslock.app.util.loadLauncherApps
import com.focuslock.app.util.playNotificationSound
import com.focuslock.app.util.vibrateFinish
import kotlinx.coroutines.delay

/** 专注页：工作段 = 黑底锁机倒计时；休息段 = 柔和倒计时（不锁，可自由活动）。 */
class FocusActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (FocusSession.endAtMillis(this) <= 0L) {
            finish()
            return
        }

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge()
        hideSystemNavigation()

        setContent {
            FocusLockTheme {
                StageScreen(
                    onStopCycle = { stopCycleAndFinish() },
                    onNormalEnd = { settledFirst -> onNormalEnd(settledFirst) },
                    onPhaseChanged = { phase -> syncLockTask(phase) },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemNavigation()
        syncLockTask(FocusSession.currentPhase(this))
        // 用户可能刚从「最近任务」划掉过应用（服务被杀）：确保计时前台服务在跑
        if (FocusSession.isActive(this)) {
            FocusService.resume(this)
        }
    }

    private fun syncLockTask(phase: Phase) {
        val shouldLock = phase == Phase.WORK && FocusSession.isWorkStage(this) &&
            FocusSession.pinEnabled(this)
        try {
            // 幂等调用：重复 start/stop 无副作用；异常（未锁定等）忽略
            if (shouldLock) startLockTask() else stopLockTask()
        } catch (_: Throwable) { }
    }

    private fun hideSystemNavigation() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.navigationBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    /** 结束整个番茄钟（已完成轮次已记录，仅停止后续循环）。 */
    private fun stopCycleAndFinish() {
        try { stopLockTask() } catch (_: Throwable) { }
        stopService(Intent(this, FocusService::class.java))
        FocusSession.abort(this)
        finish()
    }

    /** 普通专注自然结束：结算兜底 + 完成页。 */
    private fun onNormalEnd(settledFirst: Boolean) {
        try { stopLockTask() } catch (_: Throwable) { }
        stopService(Intent(this, FocusService::class.java))
        if (settledFirst) openDoneScreen()
        finish()
    }

    private fun openDoneScreen() {
        try {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    .putExtra(MainActivity.EXTRA_SHOW_DONE, true)
            )
        } catch (_: Throwable) { }
    }
}

@Composable
private fun StageScreen(
    onStopCycle: () -> Unit,
    onNormalEnd: (settledFirst: Boolean) -> Unit,
    onPhaseChanged: (Phase) -> Unit,
) {
    val context = LocalContext.current
    var phase by remember { mutableStateOf(FocusSession.currentPhase(context)) }
    var remaining by remember { mutableLongStateOf(FocusSession.remainingMillis(context)) }
    var roundDone by remember { mutableIntStateOf(0) }
    var cycleOn by remember { mutableStateOf(false) }
    var showWhitelistDialog by remember { mutableStateOf(false) }
    var showStopDialog by remember { mutableStateOf(false) }

    // 每秒刷新 + 阶段推进兜底（主线程，与前台服务串行）
    LaunchedEffect(Unit) {
        var lastPhase = FocusSession.currentPhase(context)
        while (true) {
            val endAt = FocusSession.endAtMillis(context)
            val nowPhase = FocusSession.currentPhase(context)
            if (nowPhase != lastPhase) {
                lastPhase = nowPhase
                phase = nowPhase
                onPhaseChanged(nowPhase)
            }
            if (endAt > 0L && FocusSession.remainingMillis(context) <= 0L) {
                val settled = FocusSession.settleStage(context)
                if (settled) {
                    vibrateFinish(context)
                    playNotificationSound(context)
                    val after = FocusSession.currentPhase(context)
                    if (after != lastPhase) {
                        lastPhase = after
                        phase = after
                        onPhaseChanged(after)
                    }
                    if (after == Phase.NONE) {
                        onNormalEnd(true)
                        break
                    } else {
                        // 番茄钟进入下一阶段：确保前台服务在跑并接管后续计时
                        FocusService.resume(context)
                    }
                }
            }
            val p = FocusSession.currentPhase(context)
            if (p == Phase.NONE) {
                // 会话已被服务/用户结束
                onNormalEnd(false)
                break
            }
            phase = p
            remaining = FocusSession.remainingMillis(context)
            val info = FocusSession.cycleInfo(context)
            cycleOn = info.enabled
            roundDone = info.roundCompleted
            delay(1000L)
        }
    }

    val isWork = phase == Phase.WORK
    BackHandler(enabled = isWork) { }

    val bg = if (isWork) Color.Black else Color(0xFF171310)
    val ringColor = if (isWork) AccentBlue else AccentGreen
    val planned = remember(phase) { FocusSession.plannedMillis(context) }
    val whitelistEmpty = FocusSession.whitelist(context).isEmpty()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bg),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // 标题行：番茄钟时显示轮次
            val nextRound = if (cycleOn) roundDone + 1 else 0
            Text(
                text = when {
                    isWork && cycleOn -> "第 $nextRound 轮专注"
                    isWork -> "专注中"
                    else -> "休息一下 ☕"
                },
                color = if (isWork) Color(0xFF9A9AA6) else AccentGreen.copy(alpha = 0.85f),
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = if (isWork) 6.sp else 2.sp,
            )
            Spacer(Modifier.height(18.dp))
            RingTimer(remaining = remaining, color = ringColor, planned = planned)
            Spacer(Modifier.height(22.dp))
            if (cycleOn && roundDone > 0) {
                Text(
                    "已完成 $roundDone 轮",
                    color = Color(0xFF5A5A66),
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(4.dp))
            }
            Text(
                text = when {
                    isWork && cycleOn -> "已锁定 · 专注结束后自动解锁"
                    isWork -> "已锁定 · 倒计时结束后自动解锁"
                    else -> "休息时间不锁定，可以自由活动"
                },
                color = Color(0xFF4A4A55),
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                lineHeight = 18.sp,
            )
        }

        // 底部操作区
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(bottom = 34.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (isWork) {
                Text(
                    "专注期间已上锁，结束后自动解锁",
                    color = Color(0xFF3E3E48),
                    fontSize = 12.sp,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                if (!whitelistEmpty) {
                    TextButton(onClick = { showWhitelistDialog = true }) {
                        Text("📱 允许使用的应用", color = Color(0xFF6A6A78), fontSize = 13.sp)
                    }
                }
            } else {
                TextButton(onClick = { showStopDialog = true }) {
                    Text("结束番茄钟", color = Color(0xFF8A6A6A), fontSize = 13.sp)
                }
            }
        }
    }

    if (showWhitelistDialog) {
        WhitelistShortcutDialog(onDismiss = { showWhitelistDialog = false })
    }
    if (!isWork && showStopDialog) {
        AlertDialog(
            onDismissRequest = { showStopDialog = false },
            title = { Text("结束番茄钟？", fontWeight = FontWeight.Bold) },
            text = { Text("已完成的 $roundDone 轮已计入统计，确定要结束吗？") },
            confirmButton = {
                TextButton(onClick = {
                    showStopDialog = false
                    onStopCycle()
                }) {
                    Text("结束", color = DangerRed, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showStopDialog = false }) { Text("再休息会儿") }
            },
            containerColor = MaterialTheme.colorScheme.surface,
        )
    }
}

@Composable
private fun WhitelistShortcutDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val apps = remember {
        loadLauncherApps(context).filter { FocusSession.isWhitelisted(context, it.packageName) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("允许使用的应用", fontWeight = FontWeight.Bold) },
        text = {
            if (apps.isEmpty()) {
                Text("还没有白名单应用，先到主界面「允许使用的应用」里添加。")
            } else {
                LazyColumn(Modifier.height(360.dp)) {
                    items(apps, key = { it.packageName }) { app ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    try {
                                        val i = context.packageManager.getLaunchIntentForPackage(app.packageName)
                                        if (i != null) context.startActivity(i)
                                    } catch (_: Throwable) { }
                                    onDismiss()
                                }
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(app.label, Modifier.weight(1f), fontSize = 15.sp)
                            Text("打开 ›", color = AccentBlue, fontSize = 13.sp)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
        containerColor = MaterialTheme.colorScheme.surface,
    )
}

@Composable
private fun RingTimer(remaining: Long, color: Color, planned: Long) {
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(280.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 12.dp.toPx()
            val inset = stroke / 2f
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(
                color = Color(0xFF1D1D26),
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = stroke),
            )
            val progress = if (planned > 0) {
                (remaining.toFloat() / planned.toFloat()).coerceIn(0f, 1f)
            } else 0f
            drawArc(
                color = color,
                startAngle = -90f,
                sweepAngle = 360f * progress,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
        }
        Text(
            text = FocusSession.formatTime(remaining),
            color = Color.White,
            fontSize = 54.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Light,
        )
    }
}
