package com.focuslock.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.focuslock.app.FocusSession
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DateLabel: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日", Locale.CHINA)

private val HeatLow = Color(0xFF1E2A45)
private val HeatColors = listOf(
    AccentBlue.copy(alpha = 0.22f),
    AccentBlue.copy(alpha = 0.42f),
    AccentBlue.copy(alpha = 0.62f),
    AccentBlue.copy(alpha = 0.85f),
)

private fun heatColor(minutes: Long): Color = when {
    minutes <= 0L -> Color.Transparent
    minutes < 30L -> HeatColors[0]
    minutes < 60L -> HeatColors[1]
    minutes < 120L -> HeatColors[2]
    else -> HeatColors[3]
}

private fun fmtMinutes(minutes: Long): String {
    if (minutes <= 0L) return "0 分钟"
    val h = minutes / 60L
    val m = minutes % 60L
    return when {
        h <= 0L -> "$m 分钟"
        m == 0L -> "$h 小时"
        else -> "$h 小时 $m 分钟"
    }
}

/** 统计页：概览 + 月历热力图 + 最近 14 天柱状图。 */
@Composable
fun StatsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val today = LocalDate.now()
    var month by remember { mutableStateOf(YearMonth.from(today)) }
    var selected by remember { mutableStateOf<LocalDate?>(today) }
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

    // 概览数字
    val totalAll = FocusSession.totalMinutes(context)
    val monthTotal = FocusSession.monthTotalMinutes(context, month.year, month.monthValue)
    val todayMin = FocusSession.todayMinutes(context)
    val count = FocusSession.completedCount(context)

    // 连续专注天数（从今天往前数）
    var streak = 0
    var cursor = today
    while (FocusSession.minutesOn(context, cursor.toString()) > 0L) {
        streak++
        cursor = cursor.minusDays(1)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // 顶栏
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 6.dp),
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = MaterialTheme.colorScheme.onSurface)
            }
            Text("统计", fontSize = 19.sp, fontWeight = FontWeight.Bold)
        }

        Column(Modifier.padding(horizontal = 20.dp)) {
            // 概览
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatCard("累计专注", fmtMinutes(totalAll), Modifier.weight(1f))
                StatCard("本月", fmtMinutes(monthTotal), Modifier.weight(1f))
                StatCard("今日", fmtMinutes(todayMin), Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatCard("完成次数", "$count 次", Modifier.weight(1f))
                StatCard("连续专注", "$streak 天", Modifier.weight(1f))
            }

            Spacer(Modifier.height(22.dp))

            // ---- 月历 ----
            Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(14.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "${month.year} 年 ${month.monthValue} 月",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { month = month.minusMonths(1) }, enabled = true) {
                            Text("‹", fontSize = 22.sp, color = MaterialTheme.colorScheme.onSurface)
                        }
                        IconButton(
                            onClick = { month = month.plusMonths(1) },
                            enabled = month < YearMonth.from(today),
                        ) {
                            Text("›", fontSize = 22.sp,
                                color = if (month < YearMonth.from(today)) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
                        }
                    }

                    // 星期表头（周一开头）
                    Row(Modifier.fillMaxWidth()) {
                        listOf("一", "二", "三", "四", "五", "六", "日").forEach { w ->
                            Text(
                                w,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))

                    CalendarGrid(month = month, today = today, selected = selected,
                        minutesOf = { day -> FocusSession.minutesOn(context, day.toString()) },
                        onSelect = { selected = it })

                    Spacer(Modifier.height(10.dp))
                    // 颜色图例
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("少", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(4.dp))
                        HeatColors.forEach { c ->
                            Box(Modifier.padding(horizontal = 2.dp).size(10.dp).clip(RoundedCornerShape(3.dp)).background(c))
                        }
                        Spacer(Modifier.width(4.dp))
                        Text("多", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // 选中日详情
            val sel = selected
            if (sel != null && sel.year == month.year && sel.month == month.month) {
                val selMin = FocusSession.minutesOn(context, sel.toString())
                val prefix = if (sel == today) "今天" else sel.format(DateLabel)
                Text(
                    "$prefix · 专注 ${fmtMinutes(selMin)}",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                )
            }

            Spacer(Modifier.height(22.dp))

            // ---- 最近 14 天柱状图 ----
            SectionLabel("最近 14 天")
            Spacer(Modifier.height(8.dp))
            Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(16.dp)) {
                    val days = (13L downTo 0L).map { today.minusDays(it) }
                    val values = days.map { FocusSession.minutesOn(context, it.toString()) }
                    val maxV = values.maxOrNull()?.coerceAtLeast(1L) ?: 1L
                    BarChart(days = days, values = values, maxValue = maxV)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "每天最长 ~${fmtMinutes(maxV)}",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.End,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun StatCard(title: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier,
    ) {
        Column(Modifier.padding(vertical = 14.dp, horizontal = 10.dp)) {
            Text(title, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            Text(value, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
}

@Composable
private fun CalendarGrid(
    month: YearMonth,
    today: LocalDate,
    selected: LocalDate?,
    minutesOf: (LocalDate) -> Long,
    onSelect: (LocalDate) -> Unit,
) {
    val first = month.atDay(1)
    val offset = (first.dayOfWeek.value - 1) % 7          // 周一起始：周一=0
    val daysInMonth = month.lengthOfMonth()
    val cellCount = offset + daysInMonth
    val rows = (cellCount + 6) / 7
    val isCurrentMonth = month == YearMonth.from(today)

    Column {
        repeat(rows) { r ->
            Row(Modifier.fillMaxWidth()) {
                for (c in 0 until 7) {
                    val index = r * 7 + c
                    val dayNum = index - offset + 1
                    val enabled = dayNum in 1..daysInMonth
                    Box(
                        Modifier
                            .weight(1f)
                            .aspectRatio(1f)
                            .padding(2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (enabled) {
                            val date = month.atDay(dayNum)
                            val min = minutesOf(date)
                            val isToday = isCurrentMonth && date == today
                            val isSelected = date == selected
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(heatColor(min))
                                    .then(
                                        if (isSelected) Modifier.background(Color.White.copy(alpha = 0.25f))
                                        else Modifier
                                    )
                                    .clickable { onSelect(date) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        "$dayNum",
                                        fontSize = 13.sp,
                                        color = when {
                                            isToday -> AccentBlue
                                            min > 0 -> Color.White
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                                    )
                                    if (min > 0) {
                                        Text(
                                            "${(min / 60.0).let { if (it >= 1) String.format(Locale.US, "%.1fh", it) else "${min}m" }}",
                                            fontSize = 8.sp,
                                            color = Color.White.copy(alpha = 0.8f),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BarChart(
    days: List<LocalDate>,
    values: List<Long>,
    maxValue: Long,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(150.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        days.forEachIndexed { i, day ->
            val v = values[i]
            val barH = if (maxValue > 0) (v.toFloat() / maxValue.toFloat()) else 0f
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Bottom,
            ) {
                if (v > 0) {
                    Box(
                        Modifier
                            .width(13.dp)
                            .height((barH * 112f).dp.coerceAtLeast(3.dp))
                            .clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp))
                            .background(heatColor(v)),
                    )
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    "${day.dayOfMonth}",
                    fontSize = 9.sp,
                    color = if (day == LocalDate.now()) AccentBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (day == LocalDate.now()) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
    }
}
