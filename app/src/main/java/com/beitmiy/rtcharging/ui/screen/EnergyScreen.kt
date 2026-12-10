package com.beitmiy.rtcharging.ui.screen

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ListAlt
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Power
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.beitmiy.rtcharging.energy.EnergyRange
import com.beitmiy.rtcharging.energy.EnergyRangeSummary
import com.beitmiy.rtcharging.energy.EnergyRecord
import com.beitmiy.rtcharging.energy.EnergyReport
import com.beitmiy.rtcharging.session.HistorySample
import com.beitmiy.rtcharging.session.Phase
import com.beitmiy.rtcharging.ui.viewmodel.RTChargingViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * 能耗里程页：整体对齐 Windows 版 EnergyHistoryView 的功能——
 * 里程总览（里程数 + 端口占比条 + 指标 + 洞察行）、能耗趋势/实时功率轨迹
 * （多指标、多端口、量程、触摸选择、均值参考线）、端口构成（甜甜圈）、
 * 负载分布（功率档位时长）、连接旅程（按天分组 + 显示更多）、
 * 导出 CSV/JSON、结束本次、分范围清理、电价估算设置。
 */
@Composable
fun EnergyScreen(vm: RTChargingViewModel) {
    val report by vm.report.collectAsState()
    val prefs by vm.prefs.collectAsState()
    val snapshot by vm.session.collectAsState()
    val cloud by vm.cloudSession.collectAsState()
    val context = LocalContext.current

    var range by remember { mutableStateOf(scopeFromPrefs(prefs.dashboardEnergyScope)) }
    var showClearScope by remember { mutableStateOf<String?>(null) }
    var showRateSheet by remember { mutableStateOf(false) }
    var visibleLimit by remember { mutableStateOf(16) }
    var toast by remember { mutableStateOf<String?>(null) }

    // 数据变化或范围切换时重新拉取；每分钟刷新一次以处理日历翻页
    LaunchedEffect(range, prefs.energyPricePerKWh) { vm.fetchReport(range) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(60_000)
            vm.fetchReport(range)
        }
    }
    LaunchedEffect(toast) {
        toast?.let {
            android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show()
            toast = null
        }
    }

    val r = report
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // ---- 标题 + 范围选择 ----
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("能耗里程", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                    Text("本机记录", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                }
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                EnergyRange.entries.forEach { rg ->
                    FilterChip(
                        selected = range == rg,
                        onClick = {
                            range = rg
                            visibleLimit = 16
                            vm.setPrefs(prefs.copy(dashboardEnergyScope = rg.wireName()))
                            vm.fetchReport(rg)
                        },
                        label = { Text(rg.label()) },
                    )
                }
            }
        }
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // 导出
                var exportMenu by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { exportMenu = true }, enabled = r != null && r.exportable) {
                        Icon(Icons.Filled.IosShare, contentDescription = "导出")
                    }
                    DropdownMenu(expanded = exportMenu, onDismissRequest = { exportMenu = false }) {
                        listOf("csv" to "导出 CSV…", "json" to "导出 JSON…").forEach { (fmt, title) ->
                            DropdownMenuItem(text = { Text(title) }, onClick = {
                                exportMenu = false
                                val path = vm.exportEnergy(fmt)
                                toast = if (path != null) "已导出 ${path.substringAfterLast('/')}" else "导出失败"
                            })
                        }
                    }
                }
                // 结束本次
                IconButton(
                    onClick = { vm.endEnergySession() },
                    enabled = r != null && r.summary.sessionCount > 0 && range == EnergyRange.SESSION && (snapshot.phase == Phase.POLLING || cloud.phase == com.beitmiy.rtcharging.cloudsession.CloudPhase.MONITORING),
                ) {
                    Icon(Icons.Filled.Power, contentDescription = "结束本次")
                }
                // 清理记录
                var clearMenu by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { clearMenu = true }, enabled = r != null && r.canClear) {
                        Icon(Icons.Filled.Refresh, contentDescription = "清理记录")
                    }
                    DropdownMenu(expanded = clearMenu, onDismissRequest = { clearMenu = false }) {
                        listOf("day" to "清空今天的记录…", "week" to "清空本周的记录…", "month" to "清空本月的记录…").forEach { (scope, title) ->
                            DropdownMenuItem(
                                text = { Text(title) },
                                enabled = r?.clearable?.get(scope) == true,
                                onClick = { clearMenu = false; showClearScope = scope },
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(text = { Text("清空全部记录…") }, onClick = { clearMenu = false; showClearScope = "all" })
                    }
                }
            }
        }

        // 排版固定化：所有卡片常驻显示，无数据时展示占位内容（与仪表盘一致）
        val shown = r ?: placeholderReport(range, cloud)
        item { EnergySummaryCard(shown, range, snapshot, cloud, prefs) { showRateSheet = true } }
        item { EnergyTrendCard(shown, range, vm, snapshot, cloud) }
        item { PortMixCard(shown) }
        item { LoadProfileCard(shown, range, snapshot) }
        item { SessionLedgerCard(shown, visibleLimit) { visibleLimit += 16 } }
        if (!shown.ephemeral && shown.archivedSessionCount > 0) {
            item {
                Text(
                    "更早的 ${shown.archivedSessionCount} 段旅程已折叠，只保留计数。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    // ---- 清理确认对话框 ----
    showClearScope?.let { scope ->
        val (title, button) = when (scope) {
            "day" -> "清空今天的能耗记录？" to "清空今天"
            "week" -> "清空本周的能耗记录？" to "清空本周"
            "month" -> "清空本月的能耗记录？" to "清空本月"
            else -> "清空全部能耗记录？" to "清空全部记录"
        }
        val message = if (scope == "all") {
            "这会永久删除本机保存的全部能耗记录，无法撤销。不会断开充电器或停止供电；如果仍在连接，下一次采样会从零开始一段新记录。"
        } else {
            "这会永久删除所选日历范围内的能耗记录，无法撤销。跨越范围边界的连接旅程也会从列表移除，但范围外的能耗汇总会保留。不会断开充电器或停止供电。"
        }
        AlertDialog(
            onDismissRequest = { showClearScope = null },
            title = { Text(title) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = {
                    if (scope == "all") vm.clearAllEnergy() else vm.clearEnergy(scope)
                    showClearScope = null
                    toast = "能耗记录已清空"
                }) { Text(button, color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { showClearScope = null }) { Text("取消") } },
        )
    }

    // ---- 电价设置 ----
    if (showRateSheet) {
        ElectricityRateDialog(
            initialPrice = prefs.energyPricePerKWh,
            initialCurrency = prefs.energyCurrencyCode,
            onClose = { showRateSheet = false },
            onSave = { price, code ->
                vm.setEnergyPrefs(price, code)
                showRateSheet = false
            },
        )
    }
}

private fun miuixShapeRemoved() = Unit

// Miuix 卡片公共样式
@Composable
private fun EnergyCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(20.dp),
    ) {
        content()
    }
}

// ---- 空报告占位（排版固定化：无数据时也用零值展示完整布局） --------------------

private fun placeholderReport(range: EnergyRange, cloud: com.beitmiy.rtcharging.cloudsession.CloudSnapshot): EnergyReport {
    val isCloud = cloud.selectedDevice != null && cloud.phase != com.beitmiy.rtcharging.cloudsession.CloudPhase.IDLE
    val now = System.currentTimeMillis()
    val today = startOfDay(now)
    val dow = Instant.ofEpochMilli(now).atZone(ZONE).dayOfWeek.value - 1
    val weekStart = today - dow * 86_400_000L
    return EnergyReport(
        range = range,
        product = if (isCloud) "A2345" else "A2687",
        ports = if (isCloud) listOf("C1", "C2", "C3", "C4", "A1", "A2") else listOf("C1", "C2", "C3"),
        ratedWatts = if (isCloud) 250.0 else 160.0,
        nowMs = now,
        rangeStartMs = null,
        weekStartMs = weekStart,
        weekEndMs = weekStart + 7 * 86_400_000L,
        summary = EnergyRangeSummary(
            energyWh = 0.0,
            activeSeconds = 0.0,
            peakWatts = 0.0,
            averageWatts = 0.0,
            perPortWh = DoubleArray(6),
            sessionCount = 0,
        ),
        periods = emptyList(),
        sessions = emptyList(),
        exportable = false,
        canClear = false,
    )
}

// ---- 里程总览 -------------------------------------------------------------------

private val PORT_OPACITY = listOf(1f, 0.82f, 0.68f, 0.56f, 0.44f, 0.34f)

/** 端口颜色：主题主色 + 按槽位递减透明度（非 Composable，可在 Canvas 内使用）。 */
private fun portColor(base: Color, slot: Int): Color =
    base.copy(alpha = PORT_OPACITY.getOrElse(slot) { 0.3f })

@Composable
private fun EnergySummaryCard(r: EnergyReport, range: EnergyRange, snapshot: com.beitmiy.rtcharging.session.SessionSnapshot, cloud: com.beitmiy.rtcharging.cloudsession.CloudSnapshot, prefs: com.beitmiy.rtcharging.prefs.Preferences, onRate: () -> Unit) {
    val slots = remember(r) { r.ports.map { portSlot(it) } }
    val baseColor = MaterialTheme.colorScheme.primary
    val recording = r.summary.sessionCount > 0 && range == EnergyRange.SESSION &&
        (snapshot.phase == Phase.POLLING || cloud.phase == com.beitmiy.rtcharging.cloudsession.CloudPhase.MONITORING)
    EnergyCard {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("里程总览", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(coverageLabel(range, r), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (recording) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Canvas(Modifier.size(7.dp)) { drawCircle(Color(0xFF34C759)) }
                        Spacer(Modifier.width(4.dp))
                        Text("正在记录", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            // 里程数
            val energy = energyText(r.summary.energyWh)
            Text(SUMMARY_LABEL[range.wireName()] ?: "累计能量", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(energy.first, fontSize = 36.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(6.dp))
                Text(energy.second, fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 4.dp))
            }
            Spacer(Modifier.height(10.dp))
            // 端口能量占比条
            PortEnergyRail(baseColor, r.summary.perPortWh, slots, height = 5.dp)
            Spacer(Modifier.height(8.dp))
            // 端口图例
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                r.ports.forEachIndexed { idx, label ->
                    val slot = slots[idx]
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Canvas(Modifier.size(8.dp)) { drawCircle(portColor(baseColor, slot)) }
                        Spacer(Modifier.width(4.dp))
                        Text("$label ${shortEnergy(perPortWh(r.summary.perPortWh, slot))}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
            Spacer(Modifier.height(12.dp))
            // 指标格：四等分列、内容居中，列间留白均匀
            Row(modifier = Modifier.fillMaxWidth()) {
                MetricItem("监测时长", durationText(r.summary.activeSeconds), Modifier.weight(1f))
                MetricItem("连接旅程", "${r.summary.sessionCount} 段", Modifier.weight(1f))
                MetricItem("平均功率", "%.1f".format(r.summary.averageWatts) + " W", Modifier.weight(1f))
                MetricItem("峰值功率", "%.1f".format(r.summary.peakWatts) + " W", Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
            Spacer(Modifier.height(12.dp))
            // 洞察行：2×2 网格，避免窄屏拥挤
            InsightGrid(baseColor, r, slots, prefs, onRate)
        }
    }
}

@Composable
private fun MetricItem(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(2.dp))
        Text(value, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
    }
}

@Composable
private fun InsightGrid(baseColor: Color, r: EnergyReport, slots: List<Int>, prefs: com.beitmiy.rtcharging.prefs.Preferences, onRate: () -> Unit) {
    // 主力端口
    var dominant = "暂无"
    if (r.summary.energyWh > 0 && slots.isNotEmpty()) {
        var bestIdx = 0
        var bestWh = -1.0
        slots.forEachIndexed { i, slot ->
            val wh = perPortWh(r.summary.perPortWh, slot)
            if (wh > bestWh) { bestWh = wh; bestIdx = i }
        }
        dominant = "${r.ports[bestIdx]} · ${Math.round(perPortWh(r.summary.perPortWh, slots[bestIdx]) / r.summary.energyWh * 100)}%"
    }
    val perSession = if (r.summary.sessionCount > 0) shortEnergy(r.summary.energyWh / r.summary.sessionCount) else "暂无"
    val amount = estimatedCost(prefs.energyPricePerKWh, r.summary.energyWh)
    val cost = if (amount == null) "设置电价" else formattedCurrency(amount, prefs.energyCurrencyCode)
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(modifier = Modifier.fillMaxWidth()) {
            InsightCell(Modifier.weight(1f), Icons.Filled.Bolt, "主力端口", dominant)
            InsightCell(Modifier.weight(1f).padding(start = 16.dp), Icons.Filled.Bolt, "最高负载", "%.1f W".format(r.summary.peakWatts))
        }
        Row(modifier = Modifier.fillMaxWidth()) {
            InsightCell(Modifier.weight(1f), Icons.Filled.AccessTime, "每段平均", perSession)
            InsightCell(Modifier.weight(1f).padding(start = 16.dp).clickable(onClick = onRate), Icons.Filled.Payments, "估算电费", cost)
        }
    }
}

/** 2×2 网格单元：等宽列、左对齐、图标与文字间距统一，保证两列图标落在同一条竖线上。 */
@Composable
private fun InsightCell(modifier: Modifier, icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, value: String) {
    Row(modifier = modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(2.dp))
            Text(value, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
        }
    }
}

/** 端口能量占比条：一条胶囊按各口占比分段，只显示能量 > 0 的端口。 */
@Composable
private fun PortEnergyRail(baseColor: Color, values: DoubleArray, slots: List<Int>, height: androidx.compose.ui.unit.Dp) {
    val active = slots.filter { perPortWh(values, it) > 1e-6 }
    val total = active.sumOf { perPortWh(values, it) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
    ) {
        if (total > 0) {
            active.forEach { slot ->
                val share = (perPortWh(values, slot) / total).toFloat()
                Box(
                    Modifier
                        .weight(share.coerceAtLeast(0.01f))
                        .fillMaxHeight()
                        .background(portColor(baseColor, slot)),
                )
            }
        }
    }
}

// ---- 趋势卡 ---------------------------------------------------------------------

private val METRICS = listOf("energy" to "能量", "averagePower" to "平均", "peakPower" to "峰值")
private val SESSION_METRICS = listOf("power" to "功率", "voltage" to "电压", "current" to "电流")
private val SESSION_METRIC_UNIT = mapOf("power" to "W", "voltage" to "V", "current" to "A")
private val POWER_OPTIONS = listOf(10, 20, 50, 100, 150, 200, 250)
private val VOLTAGE_OPTIONS = listOf(10, 15, 20, 25, 30)
private val CURRENT_OPTIONS = listOf(1, 3, 5, 10, 20, 50)

private fun metricOptions(metric: String) = when (metric) {
    "voltage" -> VOLTAGE_OPTIONS
    "current" -> CURRENT_OPTIONS
    else -> POWER_OPTIONS
}

private fun chartPrefKey(product: String, metric: String): String {
    val prefix = if (product == "A2345") "a2345" else "a2687"
    val suffix = when (metric) {
        "voltage" -> "VoltageChartMaximum"
        "current" -> "CurrentChartMaximum"
        else -> "PowerChartMaximum"
    }
    return prefix + suffix
}

private fun effectiveChartMax(preference: Int, metric: String, observedPeak: Double): Double {
    val choices = metricOptions(metric)
    if (preference != 0 && choices.contains(preference)) return preference.toDouble()
    val required = max(0.0, observedPeak) * 1.15
    val choice = choices.firstOrNull { it >= required }
    if (choice != null) return choice.toDouble()
    val mag = 10.0.pow(floor(log10(max(required, 1.0))))
    return max(ceil(required / mag) * mag, choices.last().toDouble())
}

/** 读取指定量程偏好键的值（a2687/a2345 × 功率/电压/电流）。 */
private fun chartPrefValue(prefs: com.beitmiy.rtcharging.prefs.Preferences, product: String, metric: String): Int = when (metric) {
    "voltage" -> if (product == "A2345") prefs.a2345VoltageChartMaximum else prefs.a2687VoltageChartMaximum
    "current" -> if (product == "A2345") prefs.a2345CurrentChartMaximum else prefs.a2687CurrentChartMaximum
    else -> if (product == "A2345") prefs.a2345PowerChartMaximum else prefs.a2687PowerChartMaximum
}

/** 返回写入了指定量程偏好键后的 Preferences 副本。 */
private fun prefsWithChartPref(prefs: com.beitmiy.rtcharging.prefs.Preferences, product: String, metric: String, value: Int): com.beitmiy.rtcharging.prefs.Preferences = when (metric) {
    "voltage" -> if (product == "A2345") prefs.copy(a2345VoltageChartMaximum = value) else prefs.copy(a2687VoltageChartMaximum = value)
    "current" -> if (product == "A2345") prefs.copy(a2345CurrentChartMaximum = value) else prefs.copy(a2687CurrentChartMaximum = value)
    else -> if (product == "A2345") prefs.copy(a2345PowerChartMaximum = value) else prefs.copy(a2687PowerChartMaximum = value)
}

@Composable
private fun EnergyTrendCard(
    r: EnergyReport,
    range: EnergyRange,
    vm: RTChargingViewModel,
    snapshot: com.beitmiy.rtcharging.session.SessionSnapshot,
    cloud: com.beitmiy.rtcharging.cloudsession.CloudSnapshot,
) {
    val prefs by vm.prefs.collectAsState()
    var metric by remember { mutableStateOf("energy") }
    var sessionMetric by remember { mutableStateOf("power") }
    var selectedPort by remember { mutableStateOf<Int?>(null) }
    var selectedAt by remember { mutableStateOf<Long?>(null) }

    val isSession = range == EnergyRange.SESSION
    // 统一图表采样：BLE 与云端历史均含分口 V/I，按时间排序
    val liveHistory: List<LiveSample> = buildList {
        if (snapshot.phase == Phase.POLLING) {
            snapshot.history.forEach { add(LiveSample(it.t, it.total, it.perPortVoltage, it.perPortCurrent)) }
        }
        if (cloud.phase == com.beitmiy.rtcharging.cloudsession.CloudPhase.MONITORING) {
            cloud.history.forEach { add(LiveSample(it.t, it.total, it.perPortV, it.perPortI)) }
        }
    }.sortedBy { it.t }
    val history: List<Pair<Long, Double>> = liveHistory.map { it.t to it.total }

    EnergyCard {
        Column(Modifier.padding(16.dp)) {
            // 标题行
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (isSession) "实时功率轨迹" else "能耗趋势",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        if (isSession) "点按图表查看任意时刻" else CHART_SUBTITLE[range.wireName()] ?: "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (isSession) {
                    // 量程菜单
                    var scaleMenu by remember { mutableStateOf(false) }
                    val observedPeak = observedPeakFor(history, liveHistory, sessionMetric)
                    val preference = chartPrefValue(prefs, r.product, sessionMetric)
                    val effective = effectiveChartMax(preference, sessionMetric, observedPeak)
                    val unit = SESSION_METRIC_UNIT[sessionMetric] ?: "W"
                    Box {
                        androidx.compose.material3.OutlinedButton(
                            onClick = { scaleMenu = true },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text(
                                if (preference == 0) "自动 · ${"%.0f".format(effective)} $unit" else "${"%.0f".format(effective)} $unit",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        DropdownMenu(expanded = scaleMenu, onDismissRequest = { scaleMenu = false }) {
                            DropdownMenuItem(text = { Text("自动量程") }, onClick = {
                                scaleMenu = false
                                vm.setPrefs(prefsWithChartPref(prefs, r.product, sessionMetric, 0))
                            })
                            HorizontalDivider()
                            metricOptions(sessionMetric).forEach { m ->
                                DropdownMenuItem(text = { Text("$m $unit") }, onClick = {
                                    scaleMenu = false
                                    vm.setPrefs(prefsWithChartPref(prefs, r.product, sessionMetric, m))
                                })
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            // 指标切换
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                if (isSession) {
                    SESSION_METRICS.forEachIndexed { i, (key, title) ->
                        SegmentedButton(
                            selected = sessionMetric == key,
                            onClick = { sessionMetric = key; selectedAt = null },
                            shape = SegmentedButtonDefaults.itemShape(i, SESSION_METRICS.size),
                        ) { Text(title, style = MaterialTheme.typography.labelSmall) }
                    }
                } else {
                    METRICS.forEachIndexed { i, (key, title) ->
                        SegmentedButton(
                            selected = metric == key,
                            onClick = { metric = key; selectedAt = null },
                            shape = SegmentedButtonDefaults.itemShape(i, METRICS.size),
                        ) { Text(title, style = MaterialTheme.typography.labelSmall) }
                    }
                }
            }
            if (isSession) {
                Spacer(Modifier.height(8.dp))
                // 端口选择：两行网格（参照原型稿）——第一行 总输出+C 口，第二行 A 口对齐到 C 口正下方
                val cPorts = r.ports.filter { it.startsWith("C") }
                val aPorts = r.ports.filter { !it.startsWith("C") }
                val onSelectPort: (Int?) -> Unit = { slot -> selectedPort = slot; selectedAt = null }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PortChipCell(Modifier.weight(1f), null, "总输出", selectedPort, onSelectPort)
                    cPorts.forEach { label ->
                        PortChipCell(Modifier.weight(1f), portSlot(label), label, selectedPort, onSelectPort)
                    }
                }
                if (aPorts.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        // 前导仅跳过“总输出”一列，使 A1 对齐到 C1 正下方、A2 对齐到 C2 正下方
                        Spacer(Modifier.weight(1f))
                        aPorts.forEach { label ->
                            PortChipCell(Modifier.weight(1f), portSlot(label), label, selectedPort, onSelectPort)
                        }
                        // 尾部空位补齐到第一行的列数
                        repeat((cPorts.size - aPorts.size).coerceAtLeast(0)) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            // 图表
            if (isSession) {
                // 所选端口当前是否在输出
                val selectedLabel = selectedPort?.let { s -> r.ports.firstOrNull { portSlot(it) == s } }
                val selectedInactive = if (selectedLabel != null) {
                    val blePort = snapshot.telemetry?.ports?.firstOrNull { it.port == selectedLabel }
                    val cloudPort = cloud.telemetry.firstOrNull { it.port == selectedLabel }
                    val active = when {
                        blePort != null -> blePort.statusCode != 0 && (blePort.voltage > 0 || blePort.current > 0)
                        cloudPort != null -> cloudPort.statusCode != 0 && (cloudPort.voltage > 0 || cloudPort.current > 0)
                        else -> false
                    }
                    !active
                } else false
                if (history.size > 1) {
                    LivePowerChart(
                        history = history,
                        samples = liveHistory,
                        ports = r.ports,
                        metric = sessionMetric,
                        selectedPort = selectedPort,
                        inactiveLabel = if (selectedInactive) selectedLabel else null,
                        axisMaximum = effectiveChartMax(chartPrefValue(prefs, r.product, sessionMetric), sessionMetric, observedPeakFor(history, liveHistory, sessionMetric)),
                        selectedAt = selectedAt,
                        onSelect = { selectedAt = it },
                    )
                } else {
                    ChartEmpty("正在积累本次功率轨迹…")
                }
                Spacer(Modifier.height(8.dp))
                // 选中详情
                selectedAt?.let { at ->
                    val histSample = liveHistory.minByOrNull { kotlin.math.abs(it.t - at) }
                    if (histSample != null) {
                        val value = sampleMetricValue(histSample, liveHistory, sessionMetric, selectedPort ?: 0)
                        Text(
                            "${clockHMS(histSample.t)} · ${"%.5f".format(value)} ${SESSION_METRIC_UNIT[sessionMetric]}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                // 各端口实时读数
                if (snapshot.telemetry != null) {
                    Spacer(Modifier.height(12.dp))
                    PortRealtimeReadout(snapshot, r.ports)
                }
            } else {
                if (r.periods.isEmpty()) {
                    ChartEmpty("该范围内暂无记录")
                } else {
                    PeriodChart(
                        r = r,
                        metric = metric,
                        selectedAt = selectedAt,
                        onSelect = { selectedAt = it },
                    )
                    Spacer(Modifier.height(8.dp))
                    val record = selectedAt?.let { nearestPeriod(r.periods, it) } ?: r.periods.last()
                    if (record != null) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            MetricItem("时段", periodLabel(range, record.startedAtMs))
                            MetricItem("能量", shortEnergy(record.energyWh))
                            MetricItem("平均", "%.1f W".format(record.averageWatts))
                            MetricItem("峰值", "%.1f W".format(record.peakWatts))
                        }
                    }
                }
            }
        }
    }
}

/**
 * 端口选择小芯片：撑满所在网格列（所有芯片与"总输出"同宽同高），文字居中。
 */
@Composable
private fun PortChipCell(
    modifier: Modifier,
    slot: Int?,
    title: String,
    selectedPort: Int?,
    onSelect: (Int?) -> Unit,
) {
    val selected = selectedPort == slot
    Box(modifier, contentAlignment = Alignment.Center) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(50),
            color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
            border = BorderStroke(
                1.dp,
                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
            ),
            onClick = { onSelect(slot) },
        ) {
            Text(
                title,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            )
        }
    }
}

@Composable
private fun ChartEmpty(text: String) {
    Box(
        modifier = Modifier.fillMaxWidth().height(220.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---- 实时功率轨迹（session） --------------------------------------------------------

private data class LiveSample(
    val t: Long,
    val total: Double,
    val perPortV: DoubleArray,
    val perPortI: DoubleArray,
) {
    val perPortPower: DoubleArray get() = DoubleArray(perPortV.size) { perPortV[it] * perPortI[it] }
}

@Composable
private fun LivePowerChart(
    history: List<Pair<Long, Double>>,
    samples: List<LiveSample>,
    ports: List<String>,
    metric: String,
    selectedPort: Int?,
    inactiveLabel: String? = null,
    axisMaximum: Double,
    selectedAt: Long?,
    onSelect: (Long?) -> Unit,
) {
    val baseColor = MaterialTheme.colorScheme.primary
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
    val axisLabelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val plotBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
    val textMeasurer = rememberTextMeasurer()
    val yLabelStyle = TextStyle(fontSize = 8.sp, color = axisLabelColor)
    val xLabelStyle = TextStyle(fontSize = 8.sp, color = axisLabelColor)
    val unit = SESSION_METRIC_UNIT[metric] ?: "W"

    // 纵轴：量程五等分（0..ceiling 共 6 条）
    val ceiling = quantizedCeiling(axisMaximum)
    val yTicks = (0..5).map { i -> ceiling * i / 5.0 }
    val lo = history.first().first
    val hi = max(history.last().first, lo + 1)
    val xTicks = remember(lo, hi) { timeTicks(lo, hi, 5) }

    fun xOf(t: Long, plotX: Float, plotW: Float) = plotX + ((t - lo).toFloat() / (hi - lo)) * plotW

    Box(modifier = Modifier.fillMaxWidth().height(220.dp).pointerInput(history, metric, selectedPort) {
        detectTapGestures { offset ->
            // 找最近采样：需要知道绘图区几何，用与 Canvas 相同比例换算
            val labelW = 34.dp.toPx()
            val plotX = labelW
            val plotW = size.width - labelW
            val x = offset.x
            if (x < plotX || x > plotX + plotW) { onSelect(null); return@detectTapGestures }
            val at = lo + ((x - plotX) / plotW * (hi - lo)).toLong()
            onSelect(nearestSample(history, at)?.first)
        }
    }) {
        Canvas(Modifier.fillMaxSize()) {
            val labelAreaW = 34.dp.toPx()
            val labelAreaH = 16.dp.toPx()
            val plotX = labelAreaW
            val plotW = size.width - labelAreaW
            val plotY = 4.dp.toPx()
            val plotH = size.height - labelAreaH - plotY
            val base = plotY + plotH
            fun xOf(t: Long) = xOf(t, plotX, plotW)
            fun yOf(v: Double) = (base - (max(0.0, v) / ceiling).toFloat() * plotH).coerceIn(plotY, base)

            // 绘图区背景
            drawRoundRect(plotBg, Offset(plotX, plotY), Size(plotW, plotH), CornerRadius(6.dp.toPx(), 6.dp.toPx()))
            // 纵向网格（时间刻度）
            xTicks.forEach { tick ->
                val x = xOf(tick)
                if (x in plotX..plotX + plotW) {
                    drawLine(gridColor, Offset(x, plotY), Offset(x, base), strokeWidth = 1.dp.toPx())
                }
            }
            // 横向网格 + Y 轴标签
            yTicks.forEach { v ->
                val y = yOf(v)
                drawLine(gridColor, Offset(plotX, y), Offset(plotX + plotW, y), strokeWidth = 1.dp.toPx())
                val label = "${"%.0f".format(v)} $unit"
                val measured = textMeasurer.measure(label, yLabelStyle)
                drawText(textMeasurer, label, topLeft = Offset((plotX - measured.size.width - 4.dp.toPx()).coerceAtLeast(0f), y - measured.size.height / 2f), style = yLabelStyle)
            }
            // 曲线
            if (metric == "power" && selectedPort == null) {
                // 总输出渐变面积（仅看总输出时绘制；选中单口时不显示，避免混淆）
                val fill = Path()
                history.forEachIndexed { i, (t, v) ->
                    val x = xOf(t); val y = yOf(v)
                    if (i == 0) fill.moveTo(x, y) else fill.lineTo(x, y)
                }
                fill.lineTo(xOf(hi), base); fill.lineTo(xOf(lo), base); fill.close()
                drawPath(fill, baseColor.copy(alpha = 0.22f))
            }
            // 各端口细线（未选总输出且样本有分口数据时）
            if (selectedPort == null && samples.isNotEmpty()) {
                ports.forEachIndexed { idx, _ ->
                    val slot = portSlot(ports[idx])
                    val hasData = samples.any { it.perPortV.size > slot && it.perPortI.size > slot }
                    if (!hasData) return@forEachIndexed
                    val p = Path()
                    var started = false
                    samples.forEach { s ->
                        if (s.perPortV.size > slot && s.perPortI.size > slot) {
                            val x = xOf(s.t)
                            val v = if (metric == "power") s.perPortV[slot] * s.perPortI[slot]
                            else if (metric == "voltage") s.perPortV[slot] else s.perPortI[slot]
                            val y = yOf(v)
                            if (!started) { p.moveTo(x, y); started = true } else p.lineTo(x, y)
                        }
                    }
                    val dash = PathEffect.dashPathEffect(floatArrayOf((3 + slot).dp.toPx(), (2 + slot).dp.toPx()))
                    drawPath(p, portColor(baseColor, slot), style = Stroke(width = 1.2.dp.toPx(), pathEffect = dash))
                }
            } else if (selectedPort != null && samples.isNotEmpty()) {
                val slot = selectedPort
                val p = Path()
                var started = false
                samples.forEach { s ->
                    if (s.perPortV.size > slot && s.perPortI.size > slot) {
                        val v = if (metric == "power") s.perPortV[slot] * s.perPortI[slot]
                        else if (metric == "voltage") s.perPortV[slot] else s.perPortI[slot]
                        val x = xOf(s.t); val y = yOf(v)
                        if (!started) { p.moveTo(x, y); started = true } else p.lineTo(x, y)
                    }
                }
                // 所选端口当前未输出时，曲线改为灰色
                val lineColor = if (inactiveLabel != null) axisLabelColor.copy(alpha = 0.45f) else portColor(baseColor, slot)
                drawPath(p, lineColor, style = Stroke(width = 1.8.dp.toPx()))
            }
            if (metric == "power" && selectedPort == null) {
                val p = Path()
                history.forEachIndexed { i, (t, v) ->
                    val x = xOf(t); val y = yOf(v)
                    if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
                }
                drawPath(p, baseColor, style = Stroke(width = 1.8.dp.toPx()))
            }
            // 选中十字线
            selectedAt?.let { at ->
                val hs = samples.minByOrNull { kotlin.math.abs(it.t - at) }
                if (hs != null) {
                    val x = xOf(hs.t)
                    drawLine(axisLabelColor.copy(alpha = 0.72f), Offset(x, plotY), Offset(x, base), strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 3f)))
                    val hoverValue = if (selectedPort != null) sampleMetricValue(hs, samples, metric, selectedPort)
                        else if (metric == "power") history.minByOrNull { kotlin.math.abs(it.first - at) }?.second ?: 0.0 else sampleMetricValue(hs, samples, metric, 0)
                    drawCircle(baseColor, radius = 3.5.dp.toPx(), center = Offset(x, yOf(hoverValue)))
                }
            }
            // X 轴标签
            xTicks.forEach { tick ->
                val x = xOf(tick)
                if (x < plotX - 0.5f || x > plotX + plotW + 0.5f) return@forEach
                val label = clockHMS(tick)
                val measured = textMeasurer.measure(label, xLabelStyle)
                val textX = (x - measured.size.width / 2f).coerceIn(plotX, plotX + plotW - measured.size.width)
                drawText(textMeasurer, label, topLeft = Offset(textX, base + 4.dp.toPx()), style = xLabelStyle)
            }
        }
        if (inactiveLabel != null) {
            // 所选端口未输出提示：放在坐标轴绘图区正中
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.align(Alignment.Center).offset(x = 17.dp, y = (-8).dp),
            ) {
                Text(
                    "$inactiveLabel 当前未输出",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
        }
    }
}

// ---- 时段图表（day/week/month/all） -----------------------------------------------

@Composable
private fun PeriodChart(r: EnergyReport, metric: String, selectedAt: Long?, onSelect: (Long?) -> Unit) {
    val baseColor = MaterialTheme.colorScheme.primary
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
    val axisLabelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val plotBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontSize = 8.sp, color = axisLabelColor)
    val periods = r.periods

    val values = periods.map { metricValueOf(it, metric) }
    val peak = values.maxOrNull() ?: 0.0
    val ceiling = if (metric == "energy") quantizedCeiling(peak) else quantizedCeiling(
        effectiveChartMax(0, "power", peak),
    )
    val yTicks = niceTicks(ceiling, 6)
    val loHi = chartDomain(r)
    val lo = loHi.first
    val hi = loHi.second

    Box(modifier = Modifier.fillMaxWidth().height(220.dp).pointerInput(periods, metric) {
        detectTapGestures { offset ->
            val labelW = 40.dp.toPx()
            val plotX = labelW
            val plotW = size.width - labelW
            val pad = 18.dp.toPx()
            if (offset.x < plotX || offset.x > plotX + plotW) { onSelect(null); return@detectTapGestures }
            val at = lo + ((offset.x - plotX - pad) / (plotW - 2 * pad) * (hi - lo)).toLong().coerceIn(0L, hi - lo)
            onSelect(at)
        }
    }) {
        Canvas(Modifier.fillMaxSize()) {
            val labelAreaW = 40.dp.toPx()
            val labelAreaH = 16.dp.toPx()
            val plotX = labelAreaW
            val plotW = size.width - labelAreaW
            val plotY = 4.dp.toPx()
            val plotH = size.height - labelAreaH - plotY
            val base = plotY + plotH
            val pad = 18.dp.toPx()
            fun xOf(ms: Long) = plotX + pad + ((ms - lo).toFloat() / (hi - lo)) * (plotW - 2 * pad)
            fun yOf(v: Double) = (base - (max(0.0, v) / ceiling).toFloat() * plotH).coerceAtMost(base).coerceAtLeast(plotY)

            drawRoundRect(plotBg, Offset(plotX, plotY), Size(plotW, plotH), CornerRadius(6.dp.toPx(), 6.dp.toPx()))
            // X 刻度
            val tickValues: List<Long> = if (r.range == EnergyRange.ALL) periods.map { it.startedAtMs }
            else timeTicks(lo, hi, X_TICKS[r.range.wireName()] ?: 5)
            tickValues.forEach { tick ->
                val x = xOf(tick)
                if (x in plotX..plotX + plotW) {
                    drawLine(gridColor, Offset(x, plotY), Offset(x, base), strokeWidth = 1.dp.toPx())
                }
            }
            // Y 网格 + 标签
            yTicks.forEach { v ->
                val y = yOf(v)
                drawLine(gridColor, Offset(plotX, y), Offset(plotX + plotW, y), strokeWidth = 1.dp.toPx())
                val label = metricAxisLabel(metric, v)
                val measured = textMeasurer.measure(label, labelStyle)
                drawText(textMeasurer, label, topLeft = Offset((plotX - measured.size.width - 4.dp.toPx()).coerceAtLeast(0f), y - measured.size.height / 2f), style = labelStyle)
            }
            val record = selectedAt?.let { at -> nearestPeriod(periods, at) }
            if (metric == "energy") {
                // 柱状：圆角顶柱
                periods.forEach { p ->
                    val x0 = xOf(p.startedAtMs)
                    val bw = max(2.dp.toPx(), min(28.dp.toPx(), ((xOf(bucketWidthMs(r.range, p.startedAtMs)) - x0) * 0.62f)))
                    val y = yOf(p.energyWh)
                    val h = base - y
                    if (h > 0) {
                        val dim = record != null && record.startedAtMs != p.startedAtMs
                        drawPath(roundedTopBar(x0 - bw / 2, y, bw, h, 4.dp.toPx()), baseColor.copy(alpha = if (dim) 0.38f else 1f))
                    }
                }
            } else {
                // 折线 + 数据点
                val area = Path()
                val line = Path()
                periods.forEachIndexed { i, p ->
                    val x = xOf(p.startedAtMs)
                    val y = yOf(metricValueOf(p, metric))
                    if (i == 0) { line.moveTo(x, y); area.moveTo(x, y) } else { line.lineTo(x, y); area.lineTo(x, y) }
                }
                if (periods.isNotEmpty()) {
                    area.lineTo(xOf(periods.last().startedAtMs), base)
                    area.lineTo(xOf(periods.first().startedAtMs), base)
                    area.close()
                    drawPath(area, baseColor.copy(alpha = 0.18f))
                    drawPath(line, baseColor, style = Stroke(width = 1.8.dp.toPx()))
                    periods.forEach { p ->
                        val isSel = record != null && record.startedAtMs == p.startedAtMs
                        drawCircle(baseColor, radius = if (isSel) 3.5.dp.toPx() else 2.4.dp.toPx(), center = Offset(xOf(p.startedAtMs), yOf(metricValueOf(p, metric))))
                    }
                }
            }
            // 均值参考线（虚线）
            val reference = if (values.isEmpty()) 0.0 else values.sum() / values.size
            if (reference > 0) {
                val y = yOf(reference)
                drawLine(axisLabelColor.copy(alpha = 0.6f), Offset(plotX, y), Offset(plotX + plotW, y), strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f)))
            }
            // 选中十字线
            record?.let { rec ->
                val x = xOf(rec.startedAtMs)
                drawLine(axisLabelColor.copy(alpha = 0.72f), Offset(x, plotY), Offset(x, base), strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 3f)))
                drawCircle(baseColor, radius = 3.7.dp.toPx(), center = Offset(x, yOf(metricValueOf(rec, metric))))
            }
            // X 轴标签
            tickValues.forEach { tick ->
                val x = xOf(tick)
                if (x < plotX - 0.5f || x > plotX + plotW + 0.5f) return@forEach
                val label = axisLabel(r.range, tick)
                val measured = textMeasurer.measure(label, labelStyle)
                val textX = (x - measured.size.width / 2f).coerceIn(plotX, plotX + plotW - measured.size.width)
                drawText(textMeasurer, label, topLeft = Offset(textX, base + 4.dp.toPx()), style = labelStyle)
            }
        }
    }
}

// ---- 端口构成（甜甜圈） -----------------------------------------------------------

@Composable
private fun PortMixCard(r: EnergyReport) {
    val slots = r.ports.map { portSlot(it) }
    val slices = makePortSlices(r.summary.perPortWh, r.ports)
    val baseColor = MaterialTheme.colorScheme.primary
    EnergyCard {
        Column(Modifier.padding(16.dp)) {
            Text("端口构成", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("累计能量占比", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            if (r.summary.energyWh <= 0) {
                // 占位：空环 + 提示，保持卡片高度稳定
                Box(Modifier.fillMaxWidth().height(104.dp), contentAlignment = Alignment.Center) {
                    Text("暂无端口能量", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Donut(baseColor, r, Modifier.size(104.dp))
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        slices.filter { it.second > 0 && it.third > 0 }.forEach { (port, wh, pct) ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Canvas(Modifier.size(9.dp)) { drawCircle(portColor(baseColor, portSlot(port))) }
                                Spacer(Modifier.width(6.dp))
                                Text(port, style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(28.dp))
                                Text(shortEnergy(wh), style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                                Text("$pct%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Donut(baseColor: Color, r: EnergyReport, modifier: Modifier) {
    val slices = makePortSlices(r.summary.perPortWh, r.ports).filter { it.second > 0 && it.third > 0 }
    val total = energyText(r.summary.energyWh)
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            val outer = size.minDimension / 2
            val inner = outer * 0.66f
            val strokeW = outer - inner
            val center = Offset(size.width / 2, size.height / 2)
            val rect = Rect(center.x - outer + strokeW / 2, center.y - outer + strokeW / 2, center.x + outer - strokeW / 2, center.y + outer - strokeW / 2)
            var angle = -90f
            val sum = slices.sumOf { it.second }.coerceAtLeast(1e-9)
            val insetDeg = if (slices.size > 1) 1.5f else 0f
            slices.forEach { (port, wh, _) ->
                val sweep = ((wh / sum) * 360f).toFloat()
                val start = angle + insetDeg
                val sweepIn = (sweep - 2 * insetDeg).coerceAtLeast(0.5f)
                drawArc(
                    color = portColor(baseColor, portSlot(port)),
                    startAngle = start,
                    sweepAngle = sweepIn,
                    useCenter = false,
                    topLeft = Offset(rect.left, rect.top),
                    size = Size(rect.width, rect.height),
                    style = Stroke(width = strokeW, cap = StrokeCap.Butt),
                )
                angle += sweep
            }
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxSize(),
        ) {
            Text("总计", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(total.first, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Spacer(Modifier.width(2.dp))
                Text(total.second, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 2.dp))
            }
        }
    }
}

// ---- 负载分布 ---------------------------------------------------------------------

@Composable
private fun LoadProfileCard(r: EnergyReport, range: EnergyRange, snapshot: com.beitmiy.rtcharging.session.SessionSnapshot) {
    val rated = r.ratedWatts.coerceAtLeast(160.0)
    val bands = makeLoadBands(r, range, snapshot, rated)
    val ceiling = max(1.0, bands.maxOf { it.second })
    EnergyCard {
        Column(Modifier.padding(16.dp)) {
            Text("负载分布", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("各功率档位的累计时长", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            // 固定排版：四档始终列出，无数据时显示 —
            bands.forEach { (label, seconds, opacity) ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Text(label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(72.dp))
                    Box(Modifier.weight(1f).height(10.dp).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(5.dp))) {
                        if (seconds > 0) {
                            Box(
                                Modifier
                                    .fillMaxWidth((seconds / ceiling).toFloat().coerceIn(0.03f, 1f))
                                    .height(10.dp)
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = opacity), RoundedCornerShape(5.dp)),
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(compactDuration(seconds), style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(64.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End)
                }
            }
        }
    }
}

private fun roundedTopBar(x: Float, y: Float, w: Float, h: Float, r: Float): Path {
    if (h <= 0) return Path()
    val rr = min(r, min(w / 2, h))
    val p = Path()
    p.moveTo(x, y + h)
    p.lineTo(x, y + rr)
    p.quadraticBezierTo(x, y, x + rr, y)
    p.lineTo(x + w - rr, y)
    p.quadraticBezierTo(x + w, y, x + w, y + rr)
    p.lineTo(x + w, y + h)
    p.close()
    return p
}

// ---- 格式化与算法（移植自 Windows 版 energy.js） ----------------------------------

private val SUMMARY_LABEL = mapOf(
    "session" to "本次累计能量",
    "day" to "今日累计能量",
    "week" to "本周累计能量",
    "month" to "本月累计能量",
    "all" to "全部累计能量",
)

private val CHART_SUBTITLE = mapOf(
    "session" to "本次实时采样",
    "day" to "今天按小时分段",
    "week" to "本周按天分段",
    "month" to "本月按天分段",
    "all" to "按月分段",
)

private val X_TICKS = mapOf("session" to 4, "day" to 5, "week" to 7, "month" to 5, "all" to 6)

/** 能量智能格式：<10Wh 两位小数，≥10Wh 一位小数，≥1kWh 两位小数，≥10kWh 一位小数。 */
private fun energyText(wh: Double): Pair<String, String> = if (wh >= 1000) {
    (if (wh >= 10000) "%.1f".format(wh / 1000) else "%.2f".format(wh / 1000)) to "kWh"
} else {
    (if (wh < 10) "%.2f".format(wh) else "%.1f".format(wh)) to "Wh"
}

private fun shortEnergy(wh: Double): String {
    val v = energyText(wh)
    return "${v.first} ${v.second}"
}

private fun perPortWh(values: DoubleArray, slot: Int): Double =
    if (slot < values.size && values[slot].isFinite()) max(0.0, values[slot]) else 0.0

private fun portSlot(label: String): Int =
    listOf("C1", "C2", "C3", "C4", "A1", "A2").indexOf(label).coerceAtLeast(0)

private fun durationText(seconds: Double): String {
    val total = max(0.0, seconds).toLong()
    return when {
        total < 60 -> "${total}秒"
        else -> {
            val minutes = total / 60
            val days = minutes / 1440
            val hours = (minutes % 1440) / 60
            when {
                days > 0 -> "${days}天 ${hours}小时"
                hours > 0 -> "${hours}小时 ${minutes % 60}分"
                else -> "${minutes % 60}分钟"
            }
        }
    }
}

private fun compactDuration(seconds: Double): String {
    if (seconds <= 0) return "—"
    if (seconds < 60) return "${Math.max(1, Math.round(seconds))}s"
    val minutes = (seconds / 60).toLong()
    return if (minutes >= 60) "${minutes / 60}h${minutes % 60}m" else "${minutes}m"
}

private fun rowDurationText(seconds: Double): String {
    val total = max(0.0, seconds).toLong()
    return when {
        total < 60 -> "${total}秒"
        total / 60 >= 60 -> "${total / 3600}小时 ${(total % 3600) / 60}分"
        else -> "${total / 60}分钟"
    }
}

private val ZONE: ZoneId = ZoneId.systemDefault()

private fun clockHMS(ms: Long): String =
    DateTimeFormatter.ofPattern("HH:mm:ss").format(Instant.ofEpochMilli(ms).atZone(ZONE))

private fun clockHM(ms: Long): String =
    DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(ms).atZone(ZONE))

private fun periodLabel(range: EnergyRange, ms: Long): String = when (range) {
    EnergyRange.SESSION, EnergyRange.DAY -> clockHM(ms)
    EnergyRange.ALL -> DateTimeFormatter.ofPattern("yyyy年M月").format(Instant.ofEpochMilli(ms).atZone(ZONE))
    else -> DateTimeFormatter.ofPattern("M月d日").format(Instant.ofEpochMilli(ms).atZone(ZONE))
}

private fun axisLabel(range: EnergyRange, ms: Long): String {
    val zdt = Instant.ofEpochMilli(ms).atZone(ZONE)
    return when (range) {
        EnergyRange.SESSION -> DateTimeFormatter.ofPattern("HH:mm:ss").format(zdt)
        EnergyRange.DAY -> "%02d时".format(zdt.hour)
        EnergyRange.WEEK -> listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")[zdt.dayOfWeek.value - 1]
        EnergyRange.MONTH -> "${zdt.monthValue}月${zdt.dayOfMonth}日"
        else -> DateTimeFormatter.ofPattern("yyyy年M月").format(zdt)
    }
}

private fun coverageLabel(range: EnergyRange, r: EnergyReport): String = when (range) {
    EnergyRange.SESSION -> "本次记录"
    EnergyRange.DAY -> DateTimeFormatter.ofPattern("yyyy年M月d日").format(Instant.ofEpochMilli(r.nowMs).atZone(ZONE))
    EnergyRange.WEEK -> "${DateTimeFormatter.ofPattern("M月d日").format(Instant.ofEpochMilli(r.weekStartMs).atZone(ZONE))} – ${DateTimeFormatter.ofPattern("M月d日").format(Instant.ofEpochMilli(r.weekEndMs - 1000).atZone(ZONE))}"
    EnergyRange.MONTH -> DateTimeFormatter.ofPattern("yyyy年M月").format(Instant.ofEpochMilli(r.nowMs).atZone(ZONE))
    else -> "全部历史"
}

private fun startOfDay(ms: Long): Long {
    val zdt = Instant.ofEpochMilli(ms).atZone(ZONE)
    return java.time.LocalDate.of(zdt.year, zdt.month, zdt.dayOfMonth).atStartOfDay(ZONE).toInstant().toEpochMilli()
}

private fun addDays(ms: Long, n: Int): Long = ms + n * 86_400_000L

private fun monthStart(ms: Long): Long {
    val zdt = Instant.ofEpochMilli(ms).atZone(ZONE)
    return java.time.LocalDate.of(zdt.year, zdt.month, 1).atStartOfDay(ZONE).toInstant().toEpochMilli()
}

private fun addMonths(ms: Long, n: Int): Long {
    val zdt = Instant.ofEpochMilli(ms).atZone(ZONE)
    return zdt.toLocalDate().plusMonths(n.toLong()).atStartOfDay(ZONE).toInstant().toEpochMilli()
}

private fun dayLabel(ms: Long, nowMs: Long): String {
    val today = startOfDay(nowMs)
    if (ms == today) return "今天"
    if (ms == addDays(today, -1)) return "昨天"
    val zdt = Instant.ofEpochMilli(ms).atZone(ZONE)
    val wd = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")[zdt.dayOfWeek.value - 1]
    return "${zdt.year}年${zdt.monthValue}月${zdt.dayOfMonth}日 $wd"
}

private fun formattedCurrency(amount: Double, code: String): String {
    val safe = if (amount.isFinite()) max(0.0, amount) else 0.0
    val currency = if (code.matches(Regex("[A-Z]{3}"))) code else "CNY"
    val digits = if (safe < 1) 4 else 2
    return "$currency ${"%.${digits}f".format(safe)}"
}

private fun estimatedCost(pricePerKWh: Double, wh: Double): Double? {
    if (!(pricePerKWh > 0) || !pricePerKWh.isFinite() || !wh.isFinite() || wh < 0) return null
    val amount = wh / 1000 * pricePerKWh
    return if (amount.isFinite()) amount else null
}

private fun metricValueOf(p: EnergyRecord, metric: String): Double {
    val v = when (metric) {
        "energy" -> p.energyWh
        "averagePower" -> p.averageWatts
        else -> p.peakWatts
    }
    return if (v.isFinite()) max(0.0, v) else 0.0
}

/** Y 轴刻度标签：能量用 Wh/kWh，功率用 W。 */
private fun metricAxisLabel(metric: String, value: Double): String = if (metric == "energy") {
    if (value >= 1000) "%.1f kWh".format(value / 1000)
    else (if (value < 10) "%.1f Wh".format(value) else "%.0f Wh".format(value))
} else {
    "%.0f W".format(value)
}

/** 采样指标值：功率 = V×I，电压/电流取分口数据。 */
private fun sampleMetricValue(s: LiveSample, samples: List<LiveSample>, metric: String, slot: Int): Double = when (metric) {
    "power" -> if (slot < s.perPortV.size && slot < s.perPortI.size) s.perPortV[slot] * s.perPortI[slot] else s.perPortPower.getOrNull(slot) ?: 0.0
    "voltage" -> s.perPortV.getOrNull(slot) ?: 0.0
    "current" -> s.perPortI.getOrNull(slot) ?: 0.0
    else -> 0.0
}

private fun observedPeakFor(history: List<Pair<Long, Double>>, samples: List<LiveSample>, metric: String): Double = when (metric) {
    "power" -> history.maxOfOrNull { it.second } ?: 0.0
    else -> {
        val arr = if (metric == "voltage") samples.map { it.perPortV } else samples.map { it.perPortI }
        arr.maxOfOrNull { a -> a.maxOrNull() ?: 0.0 } ?: 0.0
    }
}

private fun quantizedCeiling(value: Double): Double {
    if (!(value > 0) || !value.isFinite()) return 1.0
    val magnitude = 10.0.pow(floor(log10(value)))
    val steps = listOf(1.0, 1.5, 2.0, 3.0, 4.0, 5.0, 6.0, 8.0, 10.0)
    return (steps.firstOrNull { value <= it * magnitude } ?: 10.0) * magnitude
}

/** Swift Charts 风格 1/2/5 步长刻度。 */
private fun niceTicks(maxValue: Double, count: Int): List<Double> {
    if (!(maxValue > 0)) return listOf(0.0)
    val raw = maxValue / max(1, count - 1)
    val mag = 10.0.pow(floor(log10(raw)))
    val step = listOf(1.0, 2.0, 2.5, 5.0, 10.0).map { it * mag }.firstOrNull { it >= raw } ?: 10 * mag
    val out = mutableListOf<Double>()
    var v = 0.0
    while (v <= maxValue + step * 1e-9) {
        out.add(Math.round(v / step) * step)
        v += step
    }
    return out
}

/** 日历感知时间刻度（移植自 Windows 版 energy.js 的 timeTicks）。 */
private fun timeTicks(lo: Long, hi: Long, count: Int, minStepMs: Long = 0): List<Long> {
    val span = hi - lo
    val sec = 1000L
    val steps = listOf(1L, 2L, 5L, 10L, 15L, 30L, 60L, 120L, 300L, 600L, 900L, 1800L, 3600L, 7200L, 10800L, 21600L, 43200L).map { it * sec }
    val step = if (minStepMs >= 86_400_000L) null else steps.firstOrNull { it >= minStepMs && span / it <= count + 1 }
    val out = mutableListOf<Long>()
    if (step != null) {
        val offset = -ZONE.rules.getOffset(Instant.ofEpochMilli(lo)).totalSeconds * 1000L
        var v = ((lo - offset + step - 1) / step) * step + offset
        while (v <= hi) {
            out.add(v)
            v += step
        }
        return out
    }
    val days = span / 86_400_000.0
    val dayStep = listOf(1L, 2L, 7L, 14L).firstOrNull { days / it <= count + 1 }
    if (dayStep != null) {
        var v = startOfDay(lo)
        if (v < lo) v = addDays(v, 1)
        if (dayStep == 7L || dayStep == 14L) {
            while (Instant.ofEpochMilli(v).atZone(ZONE).dayOfWeek.value != 1) v = addDays(v, 1)
        }
        while (v <= hi) {
            out.add(v)
            v = addDays(v, dayStep.toInt())
        }
        return out
    }
    val months = days / 30
    val monthStep = listOf(1, 2, 3, 6, 12).firstOrNull { months / it <= count + 1 } ?: 12
    var v = monthStart(lo)
    if (v < lo) v = addMonths(v, 1)
    while (v <= hi) {
        out.add(v)
        v = addMonths(v, monthStep)
    }
    return out
}

/** 图表 X 轴时间域（移植自 chartDomain）。 */
private fun chartDomain(r: EnergyReport): Pair<Long, Long> {
    val now = System.currentTimeMillis()
    val periods = r.periods
    val today = startOfDay(now)
    if (r.range == EnergyRange.ALL && periods.isNotEmpty()) {
        return Pair(monthStart(periods.first().startedAtMs) - 1000, addMonths(monthStart(periods.last().startedAtMs), 1))
    }
    if (r.range == EnergyRange.SESSION) {
        val start = r.activeSessionStartMs ?: now
        return Pair(start - 1000, max(now + 1000, start + 60_000))
    }
    val start = r.rangeStartMs ?: today
    val end = if (r.range == EnergyRange.DAY) max(now + 60_000, start + 3_600_000) else addDays(today, 1)
    return Pair(start - 1000, end)
}

private fun bucketWidthMs(range: EnergyRange, ms: Long): Long = when (range) {
    EnergyRange.SESSION, EnergyRange.DAY -> 3_600_000L
    EnergyRange.ALL -> addMonths(monthStart(ms), 1) - monthStart(ms)
    else -> 86_400_000L
}

private fun nearestSample(history: List<Pair<Long, Double>>, at: Long): Pair<Long, Double>? =
    history.minByOrNull { kotlin.math.abs(it.first - at) }

private fun nearestPeriod(periods: List<EnergyRecord>, at: Long): EnergyRecord? =
    periods.minByOrNull { kotlin.math.abs(it.startedAtMs - at) }

/** 端口构成切片：能量 > 0 的端口 + 最大余额法整数百分比。 */
private fun makePortSlices(perPortWh: DoubleArray, ports: List<String>): List<Triple<String, Double, Int>> {
    val values = ports.map { perPortWh(perPortWh, portSlot(it)) }
    val total = values.sum()
    if (!(total > 0)) return ports.map { Triple(it, 0.0, 0) }
    val raw = values.map { it / total * 100 }
    val pct = raw.map { floor(it).toInt() }.toMutableList()
    val remainder = max(0, 100 - pct.sum())
    val order = raw.withIndex().sortedByDescending { (_, v) -> v - floor(v) }.map { it.index }
    for (k in 0 until remainder) pct[order[k % order.size]] += 1
    return ports.mapIndexed { i, port -> Triple(port, values[i], pct[i]) }
}

/** 负载分布：按额定功率 1/8 分四档，session 用实时轨迹积分，其余用时段平均。 */
private fun makeLoadBands(r: EnergyReport, range: EnergyRange, snapshot: com.beitmiy.rtcharging.session.SessionSnapshot, rated: Double): List<Triple<String, Double, Float>> {
    val b = listOf(0.0, rated / 8, rated * 3 / 8, rated * 5 / 8, rated)
    val l = b.map { Math.round(it) }
    val defs = listOf(
        Triple("${l[0]}–${l[1]} W", b[0], b[1]) to 0.34f,
        Triple("${l[1]}–${l[2]} W", b[1], b[2]) to 0.52f,
        Triple("${l[2]}–${l[3]} W", b[2], b[3]) to 0.72f,
        Triple("${l[3]}–${l[4]} W", b[3], Double.MAX_VALUE) to 1f,
    )
    val source: List<Pair<Double, Double>> = if (range == EnergyRange.SESSION && snapshot.phase == Phase.POLLING && snapshot.history.size > 1) {
        val hist = snapshot.history
        (1 until hist.size).mapNotNull { i ->
            val elapsed = (hist[i].t - hist[i - 1].t) / 1000.0
            if (elapsed > 0 && elapsed < 120) Pair((hist[i - 1].total + hist[i].total) / 2, elapsed) else null
        }
    } else {
        r.periods.map { Pair(it.averageWatts, it.activeSeconds) }
    }
    return defs.map { (def, opacity) ->
        val (label, lo, hi) = def
        Triple(label, source.sumOf { (w, s) -> if (w >= lo && w < hi) s else 0.0 }, opacity)
    }
}

// ---- 各端口实时读数（session） -----------------------------------------------------

@Composable
private fun PortRealtimeReadout(snapshot: com.beitmiy.rtcharging.session.SessionSnapshot, ports: List<String>) {
    val telemetry = snapshot.telemetry ?: return
    val baseColor = MaterialTheme.colorScheme.primary
    val hist = snapshot.history
    val total = hist.lastOrNull()?.total ?: 0.0
    val totalCurrent = telemetry.ports.filter { it.statusCode != 0 }.sumOf { it.current }
    EnergyCard {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("各端口实时读数", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("功率 = 电压 × 电流", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(8.dp))
            ports.forEach { label ->
                val port = telemetry.ports.firstOrNull { it.port == label }
                val readings = port != null && port.statusCode != 0 && (port.voltage > 0 || port.current > 0)
                ReadoutRow(baseColor, label, port?.voltage, port?.current, readings)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f), modifier = Modifier.padding(vertical = 6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("总输出", fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                ReadoutMetric("电流", "%.5f".format(totalCurrent), "A", emphasis = false)
                ReadoutMetric("功率", "%.5f".format(total), "W", emphasis = true)
            }
        }
    }
}

@Composable
private fun ReadoutRow(baseColor: Color, label: String, v: Double?, i: Double?, readings: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            Canvas(Modifier.size(7.dp)) { drawCircle(portColor(baseColor, portSlot(label))) }
            Spacer(Modifier.width(5.dp))
            Text(label, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        ReadoutMetric("电压", if (readings && v != null) "%.5f".format(v) else "—", "V", emphasis = false)
        ReadoutMetric("电流", if (readings && i != null) "%.5f".format(i) else "—", "A", emphasis = false)
        ReadoutMetric("功率", if (readings && v != null && i != null) "%.5f".format(v * i) else "—", "W", emphasis = true)
    }
}

@Composable
private fun ReadoutMetric(label: String, value: String, unit: String, emphasis: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.width(96.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(4.dp))
        Text(value, fontSize = 13.sp, fontWeight = if (emphasis) FontWeight.Bold else FontWeight.Normal)
        Spacer(Modifier.width(2.dp))
        Text(unit, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---- 连接旅程 ---------------------------------------------------------------------

@Composable
private fun SessionLedgerCard(r: EnergyReport, limit: Int, onMore: () -> Unit) {
    val sessions = r.sessions
    val shown = sessions.take(limit)
    val groups = linkedMapOf<Long, MutableList<EnergyRecord>>()
    shown.forEach { record ->
        val day = startOfDay(record.startedAtMs)
        groups.getOrPut(day) { mutableListOf() }.add(record)
    }
    EnergyCard {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("连接旅程", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                    Text("${sessions.size} 段", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                }
            }
            Spacer(Modifier.height(8.dp))
            if (sessions.isEmpty()) {
                Text("暂无记录", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                groups.entries.forEachIndexed { gi, entry ->
                    val (day, records) = entry
                    if (gi > 0) Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(dayLabel(day, r.nowMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        Text("${records.size} 段", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(6.dp))
                    records.forEachIndexed { i, record ->
                        SessionRow(record, r.activeSessionId)
                        if (i < records.size - 1) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f), modifier = Modifier.padding(vertical = 6.dp))
                        }
                    }
                }
                if (sessions.size > limit) {
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = onMore, modifier = Modifier.fillMaxWidth()) {
                        Text("显示更多（已显示 ${min(limit, sessions.size)} / ${sessions.size} 段）", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionRow(record: EnergyRecord, activeSessionId: String) {
    val slots = listOf(0, 1, 2, 3, 4, 5)
    val baseColor = MaterialTheme.colorScheme.primary
    val active = record.id.isNotEmpty() && record.id == activeSessionId
    val energy = if (record.energyWh >= 1000) "%.2f kWh".format(record.energyWh / 1000)
        else (if (record.energyWh < 10) "%.2f Wh".format(record.energyWh) else "%.1f Wh".format(record.energyWh))
    val timeRange = "${clockHM(record.startedAtMs)} – ${if (active) "更新中" else clockHM(record.endedAtMs)}"
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Icon(
                if (active) Icons.Filled.Bolt else Icons.Filled.AccessTime,
                contentDescription = null,
                tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(timeRange, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            if (active) {
                Spacer(Modifier.width(6.dp))
                Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)) {
                    Text("进行中", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        PortEnergyRail(baseColor, record.perPortWh, slots, height = 4.dp)
        Spacer(Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            MetricItem("能量", energy)
            MetricItem("监测", rowDurationText(record.activeSeconds))
            MetricItem("平均 / 峰值", "%.1f / %.1f W".format(record.averageWatts, record.peakWatts))
        }
    }
}

// ---- 电价设置 ---------------------------------------------------------------------

@Composable
private fun ElectricityRateDialog(
    initialPrice: Double,
    initialCurrency: String,
    onClose: () -> Unit,
    onSave: (Double, String) -> Unit,
) {
    var code by remember { mutableStateOf(initialCurrency) }
    var priceText by remember { mutableStateOf(if (initialPrice > 0) initialPrice.toString() else "") }
    val normalized = code.trim().uppercase().takeIf { it.matches(Regex("[A-Z]{3}")) }
    val trimmed = priceText.trim()
    val parsed = if (trimmed.isEmpty()) Double.NaN else trimmed.replace(',', '.').toDoubleOrNull() ?: Double.NaN
    val price = if (parsed.isFinite() && parsed >= 0) parsed else null
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("电费估算") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("货币代码", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    OutlinedTextField(
                        value = code,
                        onValueChange = { code = it.uppercase().take(3) },
                        placeholder = { Text("CNY") },
                        modifier = Modifier.width(120.dp),
                        singleLine = true,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("每度电价格", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    OutlinedTextField(
                        value = priceText,
                        onValueChange = { priceText = it },
                        placeholder = { Text("0.60") },
                        modifier = Modifier.width(120.dp),
                        singleLine = true,
                        trailingIcon = { Text("/ kWh", style = MaterialTheme.typography.labelSmall) },
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text("输入 0 可关闭电费估算", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (normalized != null && price != null && price > 0) {
                    Text(
                        "当前电价 ${formattedCurrency(price, normalized)}/kWh",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = normalized != null && price != null, onClick = { onSave(price!!, normalized!!) }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } },
    )
}

private fun scopeFromPrefs(scope: String): EnergyRange = when (scope) {
    "day" -> EnergyRange.DAY
    "week" -> EnergyRange.WEEK
    "month" -> EnergyRange.MONTH
    "all" -> EnergyRange.ALL
    else -> EnergyRange.SESSION
}

private fun EnergyRange.wireName(): String = when (this) {
    EnergyRange.SESSION -> "session"
    EnergyRange.DAY -> "day"
    EnergyRange.WEEK -> "week"
    EnergyRange.MONTH -> "month"
    EnergyRange.ALL -> "all"
}

@Composable
private fun EnergyRange.label(): String = when (this) {
    EnergyRange.SESSION -> "本次"
    EnergyRange.DAY -> "今天"
    EnergyRange.WEEK -> "本周"
    EnergyRange.MONTH -> "本月"
    EnergyRange.ALL -> "全部"
}
