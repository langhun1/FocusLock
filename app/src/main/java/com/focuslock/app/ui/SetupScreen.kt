package com.focuslock.app.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.focuslock.app.FocusSession
import com.focuslock.app.admin.KioskManager
import com.focuslock.app.focus.FocusActivity
import com.focuslock.app.focus.FocusService
import com.focuslock.app.lock.LockAccessibilityService
import com.focuslock.app.util.isAccessibilityServiceEnabled
import com.focuslock.app.util.isIgnoringBatteryOptimizations
import com.focuslock.app.util.isScreenPinningEnabled
import com.focuslock.app.util.LicenseManager
import com.focuslock.app.util.openAccessibilitySettings
import com.focuslock.app.util.openSecuritySettings
import com.focuslock.app.util.requestIgnoreBatteryOptimizations

private val DURATION_PRESETS = listOf(5, 10, 15, 25, 45, 60, 90, 120)

/** 自定义时长上限（分钟）。 */
private const val CUSTOM_MINUTES_MAX = 720

/** 主界面：选模式及时长 → 开始；守护服务 / 白名单 / 屏幕固定设置入口。 */
@Composable
fun SetupScreen(onOpenWhitelist: () -> Unit, onOpenStats: () -> Unit, onOpenBackup: () -> Unit) {
    val context = LocalContext.current
    var selectedMinutes by rememberSaveable { mutableIntStateOf(25) }
    var mode by rememberSaveable { mutableStateOf("focus") }   // focus | pomodoro
    var customDialogOpen by remember { mutableStateOf(false) }

    // 从系统设置返回时刷新（无障碍/电池优化等状态）
    var refreshKey by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshKey++
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    @Suppress("UNUSED_EXPRESSION") refreshKey

    val isPro = LicenseManager.isPro(context)
    var proTick by remember { mutableIntStateOf(0) }
    @Suppress("UNUSED_EXPRESSION") proTick
    var upgradeOpen by remember { mutableStateOf(false) }
    val deviceCode = LicenseManager.formattedDeviceCode(context)

    val active = FocusSession.isActive(context)
    val adminActive = KioskManager.isDeviceAdminActive(context)
    var strictOn by rememberSaveable { mutableStateOf(FocusSession.strictEnabled(context)) }
    val guardOn = isAccessibilityServiceEnabled(context, LockAccessibilityService::class.java)
    val batteryOk = isIgnoringBatteryOptimizations(context)
    val sysPinning = isScreenPinningEnabled(context)
    var pinOn by rememberSaveable { mutableStateOf(FocusSession.pinEnabled(context)) }
    val whitelistCount = FocusSession.whitelist(context).size
    val totalMinutes = FocusSession.totalMinutes(context)
    val completedCount = FocusSession.completedCount(context)
    val sessionRemaining = FocusSession.remainingMillis(context)

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    val startFocus: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (mode == "pomodoro") {
            FocusSession.startPomodoro(context, selectedMinutes)
            FocusService.startPomodoro(context, selectedMinutes)
        } else {
            FocusSession.start(context, selectedMinutes)
            FocusService.startFocus(context, selectedMinutes)
        }
        try {
            context.startActivity(Intent(context, FocusActivity::class.java))
        } catch (_: Throwable) { }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(top = 28.dp, bottom = 24.dp),
    ) {
        // ---- 标题 ----
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text("专注锁", fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "设个倒计时，把手机锁进专注里。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 14.sp,
                )
            }
            Surface(
                onClick = {
                    if (isPro) onOpenStats() else upgradeOpen = true
                },
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(14.dp),
            ) {
                Text(
                    if (isPro) "📊 统计" else "🔒 统计",
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        Spacer(Modifier.height(20.dp))

        // ---- 专注进行中横幅 ----
        if (active) {
            Surface(
                onClick = {
                    try { context.startActivity(Intent(context, FocusActivity::class.java)) } catch (_: Throwable) { }
                },
                color = AccentBlue.copy(alpha = 0.14f),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("⏳ 专注进行中", color = AccentBlue, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(
                            "剩余 ${FocusSession.formatTime(sessionRemaining)} · 点击回到专注页",
                            color = AccentBlue.copy(alpha = 0.85f),
                            fontSize = 12.sp,
                        )
                    }
                    Text("▶", color = AccentBlue, fontSize = 18.sp)
                }
            }
            Spacer(Modifier.height(20.dp))
        }

        // ---- 模式选择 ----
        SectionTitle("模式")
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = mode == "focus",
                onClick = { mode = "focus" },
                label = { Text("普通专注") },
            )
            FilterChip(
                selected = mode == "pomodoro",
                onClick = {
                    if (isPro) mode = "pomodoro" else upgradeOpen = true
                },
                label = { Text(if (isPro) "🍅 番茄钟" else "🍅 番茄钟 · Pro") },
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            if (mode == "pomodoro") {
                "工作 ${selectedMinutes} 分钟 → 短休 5 分钟，每 4 轮长休 15 分钟；自动循环，休息时段自动解锁"
            } else {
                "一次专注，结束后提醒"
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )

        Spacer(Modifier.height(16.dp))

        // ---- 时长选择 ----
        SectionTitle(if (mode == "pomodoro") "工作时长" else "专注时长")
        Spacer(Modifier.height(10.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(DURATION_PRESETS) { m ->
                FilterChip(
                    selected = m == selectedMinutes,
                    onClick = { selectedMinutes = m },
                    label = { Text("$m 分钟") },
                )
            }
            item {
                val isCustom = selectedMinutes !in DURATION_PRESETS
                FilterChip(
                    selected = isCustom,
                    onClick = { customDialogOpen = true },
                    label = { Text(if (isCustom) "$selectedMinutes 分钟 ✎" else "自定义…") },
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        Button(
            onClick = startFocus,
            colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp),
        ) {
            Text(
                if (mode == "pomodoro") "开始番茄钟 · $selectedMinutes 分钟工作" else "开始专注 · $selectedMinutes 分钟",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        Spacer(Modifier.height(8.dp))
        Text(
            if (mode == "pomodoro") {
                "专注时段黑屏上锁；休息时段不锁定，可自由使用手机"
            } else {
                "开始后屏幕将变为黑屏倒计时，期间无法退出或打开其他应用"
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(24.dp))

        // ---- 设置卡片 ----
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column {
                // 专业版
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !isPro) { upgradeOpen = true }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("专业版", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            if (isPro) "已激活 · 全部功能解锁，感谢支持！"
                            else "解锁番茄钟循环 / 完整统计 / 白名单不限量",
                            color = if (isPro) AccentGreen else WarnAmber,
                            fontSize = 12.sp,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    if (isPro) {
                        Surface(color = AccentGreen.copy(alpha = 0.18f), shape = RoundedCornerShape(20.dp)) {
                            Text("已激活", color = AccentGreen, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Button(
                            onClick = { upgradeOpen = true },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Text("升级", fontSize = 13.sp)
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

                // 守护服务
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !guardOn) { openAccessibilitySettings(context) }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("守护服务（强锁）", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            if (guardOn) "已开启 · 返回键/切应用会被拦截"
                            else "需开启无障碍服务后才能锁定，否则只能靠自觉",
                            color = if (guardOn) AccentGreen else WarnAmber,
                            fontSize = 12.sp,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    if (guardOn) {
                        Surface(color = AccentGreen.copy(alpha = 0.18f), shape = RoundedCornerShape(20.dp)) {
                            Text("已开启", color = AccentGreen, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Button(
                            onClick = { openAccessibilitySettings(context) },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Text("去开启", fontSize = 13.sp)
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

                // 禅定模式：连桌面和通知栏一起锁死
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("禅定模式", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            if (strictOn) "已开启 · 专注期间 Home 键和通知栏也锁死（来电/短信仍可用）"
                            else "关闭 · 专注期间可回桌面、可下拉通知栏",
                            color = if (strictOn) AccentGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                        )
                    }
                    Switch(
                        checked = strictOn,
                        onCheckedChange = {
                            strictOn = it
                            FocusSession.setStrictEnabled(context, it)
                        },
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

                // 防卸载：普通设备管理员，卸载前必须先取消激活
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !adminActive) { KioskManager.requestDeviceAdmin(context) }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("防卸载", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            if (adminActive) "已激活 · 卸载前必须先取消激活（多一道防手滑）"
                            else "未激活 · 开启后卸载 App 前必须先取消激活，点此开启",
                            color = if (adminActive) AccentGreen else WarnAmber,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    if (adminActive) {
                        Surface(color = AccentGreen.copy(alpha = 0.18f), shape = RoundedCornerShape(20.dp)) {
                            Text("已开启", color = AccentGreen, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 18.sp)
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

                // 白名单
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenWhitelist() }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("允许使用的应用", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(2.dp))
                        Text("专注期间也能正常打开（如微信）", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    }
                    Text("$whitelistCount 个  ›", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

                // 数据备份
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenBackup() }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("数据备份与恢复", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(2.dp))
                        Text("重装/换机后找回白名单、历史与专业版", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    }
                    Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 18.sp)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

                // 屏幕固定
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = pinOn && !sysPinning) { openSecuritySettings(context) }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("屏幕固定（可选强锁）", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            when {
                                pinOn && sysPinning ->
                                    "强锁模式：无法返回桌面（Home / 上滑失效）"
                                pinOn && !sysPinning ->
                                    "⚠️ 已选强锁，但系统「固定屏幕」未开启，点此去开启"
                                else ->
                                    "关闭＝允许返回桌面；打开其它应用会自动切回专注锁"
                            },
                            color = when {
                                pinOn && !sysPinning -> WarnAmber
                                pinOn && sysPinning -> AccentGreen
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                        )
                    }
                    Switch(
                        checked = pinOn,
                        onCheckedChange = {
                            pinOn = it
                            FocusSession.setPinEnabled(context, it)
                        },
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

                // 结束震动
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    var vibrateOn by rememberSaveable { mutableStateOf(FocusSession.vibrateEnabled(context)) }
                    Column(Modifier.weight(1f)) {
                        Text("结束震动", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            if (vibrateOn) "专注结束 / 阶段切换时会震动提醒"
                            else "已关闭 · 只保留提示音和通知",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                        )
                    }
                    Switch(
                        checked = vibrateOn,
                        onCheckedChange = {
                            vibrateOn = it
                            FocusSession.setVibrateEnabled(context, it)
                        },
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

                // 电池优化
                if (!batteryOk) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("忽略电池优化", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(2.dp))
                            Text("防止长时间专注时系统休眠打断计时", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                        }
                        TextButton(onClick = { requestIgnoreBatteryOptimizations(context) }) {
                            Text("去设置", color = WarnAmber)
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        // ---- 统计 ----
        if (totalMinutes > 0 || completedCount > 0) {
            Text(
                "累计专注 $totalMinutes 分钟 · 完成 $completedCount 次",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
        }
        Text(
            when {
                strictOn ->
                    "禅定模式已开启：专注期间 Home 键、最近任务、通知栏全部锁死，" +
                        "只能等到点自动解锁\n来电和短信始终可用"
                mode == "pomodoro" ->
                    "专注段进入锁定；休息段不锁定，可直接退出 · 来电和消息始终可用"
                else ->
                    "专注期间仍可接打电话、下拉通知栏回复消息\n退出请等倒计时结束"
            },
            color = Color(0xFF55555F),
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            lineHeight = 18.sp,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    if (customDialogOpen) {
        CustomDurationDialog(
            initialMinutes = selectedMinutes,
            onConfirm = { m ->
                selectedMinutes = m
                customDialogOpen = false
            },
            onDismiss = { customDialogOpen = false },
        )
    }

    if (upgradeOpen) {
        ProUpgradeDialog(
            deviceCode = deviceCode,
            onActivated = {
                proTick++
                upgradeOpen = false
            },
            onDismiss = { upgradeOpen = false },
        )
    }
}

/** 复制文本到剪贴板，并弹一个短提示。 */
private fun copyToClipboard(context: Context, label: String, text: String) {
    try {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, "$label 已复制", Toast.LENGTH_SHORT).show()
    } catch (_: Throwable) { }
}

/** 自定义专注时长（分钟）。 */
@Composable
private fun CustomDurationDialog(
    initialMinutes: Int,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(initialMinutes.toString()) }
    val minutes = text.trim().toIntOrNull()
    val valid = minutes != null && minutes in 1..CUSTOM_MINUTES_MAX

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("自定义时长", fontWeight = FontWeight.ExtraBold) },
        text = {
            Column {
                Text(
                    "输入专注分钟数（1 ~ $CUSTOM_MINUTES_MAX）",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { v -> text = v.filter { it.isDigit() }.take(4) },
                    singleLine = true,
                    placeholder = { Text("例如 137", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { if (valid) onConfirm(minutes!!) }),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (text.isNotEmpty() && !valid) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "请输入 1 ~ $CUSTOM_MINUTES_MAX 之间的整数",
                        color = DangerRed,
                        fontSize = 12.sp,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "也可以直接输入任意值，例如 7 分钟热身、137 分钟深度工作",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 17.sp,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (valid) onConfirm(minutes!!) },
                enabled = valid,
            ) {
                Text(
                    "确定",
                    color = if (valid) AccentBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
        containerColor = MaterialTheme.colorScheme.surface,
    )
}

/** 专业版激活弹窗。 */
@Composable
private fun ProUpgradeDialog(
    deviceCode: String,
    onActivated: () -> Unit,
    onDismiss: () -> Unit,
) {
    var code by rememberSaveable { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("升级专业版", fontWeight = FontWeight.ExtraBold) },
        text = {
            Column {
                Text(
                    "解锁全部功能：\n🍅 番茄钟循环\n📊 完整统计（月历+图表）\n📝 白名单不限量",
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                )
                Spacer(Modifier.height(12.dp))
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(10.dp)) {
                    Row(
                        modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("你的设备码", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(2.dp))
                            Text(deviceCode, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        }
                        TextButton(onClick = { copyToClipboard(context, "设备码", deviceCode) }) {
                            Text("复制", color = AccentBlue, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "把这串设备码发给作者，领取激活码后粘贴到下方（一次性买断，绑定本机）",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 17.sp,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it },
                    placeholder = { Text("粘贴激活码", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                message?.let { msg ->
                    Spacer(Modifier.height(6.dp))
                    Text(
                        msg,
                        color = if (msg.startsWith("✅")) AccentGreen else DangerRed,
                        fontSize = 12.sp,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (code.isBlank()) {
                    message = "请输入激活码"
                } else if (LicenseManager.activate(context, code)) {
                    message = "✅ 激活成功！"
                    onActivated()
                } else {
                    message = "激活码不正确，请核对后重试"
                }
            }) {
                Text("激活", color = AccentBlue, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
        containerColor = MaterialTheme.colorScheme.surface,
    )
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
}

/** 专注完成弹窗。 */
@Composable
fun DoneDialog(minutes: Long, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Box(modifier = Modifier.size(44.dp)) { Text("🎉", fontSize = 40.sp) } },
        title = { Text("专注完成！", fontWeight = FontWeight.ExtraBold) },
        text = {
            Text(
                if (minutes > 0) "本次专注了 $minutes 分钟，干得漂亮。\n给自己一点掌声吧 👏"
                else "本次专注已完成，干得漂亮 👏"
            )
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("好的", color = AccentBlue, fontWeight = FontWeight.Bold) }
        },
        containerColor = MaterialTheme.colorScheme.surface,
    )
}
