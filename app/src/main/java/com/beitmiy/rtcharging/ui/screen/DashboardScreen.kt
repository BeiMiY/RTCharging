package com.beitmiy.rtcharging.ui.screen

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.roundToInt
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.PaddingValues
import com.beitmiy.rtcharging.BuildConfig
import com.beitmiy.rtcharging.cloudsession.CloudPhase
import com.beitmiy.rtcharging.prefs.Preferences
import com.beitmiy.rtcharging.session.DeviceInfo
import com.beitmiy.rtcharging.session.Phase
import com.beitmiy.rtcharging.ui.viewmodel.RTChargingViewModel

@Composable
fun DashboardScreen(vm: RTChargingViewModel) {
    val snapshot by vm.session.collectAsState()
    val cloud by vm.cloudSession.collectAsState()
    val prefs by vm.prefs.collectAsState()
    val context = LocalContext.current
    val blePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants -> if (grants.values.all { it }) vm.scan() }
    fun requestBlePermissionsAndScan() {
        val scanOk = ContextCompat.checkSelfPermission(context, android.Manifest.permission.BLUETOOTH_SCAN) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val connectOk = ContextCompat.checkSelfPermission(context, android.Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (scanOk && connectOk) vm.scan() else {
            blePermissionLauncher.launch(arrayOf(
                android.Manifest.permission.BLUETOOTH_SCAN,
                android.Manifest.permission.BLUETOOTH_CONNECT,
            ))
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // ---- 软件标题 ----
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                Text("RTCharging", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(BuildConfig.VERSION_NAME, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // ---- 1. 顶部：型号 + 端口数（左）总功率（右）+ 端口状态条（合并为一个卡片）----
        // 仅在实时连接态（BLE POLLING / 云端 MONITORING）下显示实时值；
        // 断线/重连期间清空为"刚进 APK"的固定空排版，避免旧数据残留误导。
        item {
            val bleLive = snapshot.phase == Phase.POLLING
            val cloudLive = cloud.phase == CloudPhase.MONITORING
            val totalPower = if (bleLive && snapshot.telemetry != null && snapshot.telemetry!!.ports.isNotEmpty()) {
                snapshot.telemetry!!.ports.sumOf { it.power }
            } else if (cloudLive) {
                cloud.totalPower
            } else 0.0
            val activePorts = if (bleLive && snapshot.telemetry != null) {
                snapshot.telemetry!!.ports.count { it.statusCode != 0 }
            } else if (cloudLive) {
                cloud.telemetry.count { it.statusCode != 0 }
            } else 0
            val portCount = if (bleLive && snapshot.telemetry != null) snapshot.telemetry!!.ports.size
                else if (cloudLive) cloud.telemetry.size else 0
            val isCloud = cloud.selectedDevice != null && cloud.phase != CloudPhase.IDLE
            val model = if (isCloud) "A2345 (250W)" else "A2687 (160W)"

            val blePorts = if (bleLive) snapshot.telemetry?.ports ?: emptyList() else emptyList()
            val cloudPorts = if (cloudLive) cloud.telemetry else emptyList()
            val allPortNames = listOf("C1", "C2", "C3", "C4", "A1", "A2")
            val activeNames = mutableSetOf<String>()
            blePorts.forEach { if (it.statusCode != 0) activeNames.add(it.port) }
            cloudPorts.forEach { if (it.statusCode != 0) activeNames.add(it.port) }

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(28.dp),
            ) {
                Column(Modifier.padding(16.dp)) {
                    // 上半：型号 + 端口数（左）总功率（右）
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text(model, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "$activePorts / $portCount 端口在充电",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                "%.2f W".format(totalPower),
                                fontSize = 32.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    // 下半：端口状态条 C1 C2 C3 C4 A1 A2 小圆点（SpaceBetween 让六个端口间距更宽）
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        allPortNames.forEach { name ->
                            val isActive = name in activeNames
                            val dotColor = if (isActive) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outlineVariant
                            val textColor = if (isActive) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                androidx.compose.foundation.Canvas(Modifier.size(10.dp)) {
                                    drawCircle(color = dotColor, radius = 5.dp.toPx())
                                }
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    name,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = textColor,
                                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                                )
                            }
                        }
                    }
                }
            }
        }

        // ---- 2. 端口实时功率卡片（常驻；未连接时显示占位，连接后显示实时数据）----
        item {
            Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("端口实时功率", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    val blePorts = snapshot.telemetry?.ports
                    // 仅实时连接态显示数据；断线/重连时回落到占位排版
                    val bleLive = snapshot.phase == Phase.POLLING && !blePorts.isNullOrEmpty()
                    val cloudLive = cloud.phase == CloudPhase.MONITORING && cloud.telemetry.isNotEmpty()
                    when {
                        bleLive -> {
                            blePorts!!.forEachIndexed { index, port ->
                                if (index > 0) HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                                PortPowerRow(port)
                            }
                        }
                        cloudLive -> {
                            cloud.telemetry.forEachIndexed { index, port ->
                                if (index > 0) HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                                CloudPortPowerRow(port)
                            }
                        }
                        else -> {
                            listOf("C1", "C2", "C3", "C4", "A1", "A2").forEachIndexed { index, name ->
                                if (index > 0) HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                                PortPlaceholderRow(name)
                            }
                        }
                    }
                }
            }
        }

        // ---- 3. 功率曲线图 ----
        item {
            val bleHistory = if (snapshot.telemetry != null) snapshot.history else emptyList()
            val cloudHistory = if (cloud.phase == CloudPhase.MONITORING) cloud.history else emptyList()
            // 合并为按真实时间排序的 (时间戳, 总功率) 序列，X 轴按时间定位（与 Windows 版一致）
            val points = buildList {
                bleHistory.forEach { add(it.t to it.total) }
                cloudHistory.forEach { add(it.t to it.total) }
            }.sortedBy { it.first }
            val hasData = points.isNotEmpty()
            val observedPeak = if (hasData) points.maxOf { it.second }.coerceAtLeast(1.0) else 1.0
            val scalePreference = prefs.a2687PowerChartMaximum
            val effectiveMax: Double = if (scalePreference == 0) {
                // 自动量程：选最小覆盖值
                listOf(50.0, 100.0, 150.0, 200.0, 250.0).first { it >= observedPeak }?.coerceAtLeast(50.0) ?: 50.0
            } else {
                // 手动量程：超过自动提升
                val pref = scalePreference.toDouble()
                if (observedPeak > pref) {
                    listOf(50.0, 100.0, 150.0, 200.0, 250.0).first { it >= observedPeak }?.coerceAtLeast(pref) ?: pref
                } else pref
            }
            Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(16.dp)) {
                    // 标题行：标题（左）+ 量程按钮（右）同一行
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("功率时间线", style = MaterialTheme.typography.titleMedium)
                        var scaleExpanded by remember { mutableStateOf(false) }
                        Box {
                            OutlinedButton(
                                onClick = { scaleExpanded = true },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    if (scalePreference == 0) "自动 · ${"%.0f".format(effectiveMax)} W"
                                        else "${"%.0f".format(effectiveMax)} W",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                            DropdownMenu(
                                expanded = scaleExpanded,
                                onDismissRequest = { scaleExpanded = false },
                            ) {
                                DropdownMenuItem(text = { Text("自动量程") }, onClick = {
                                    scaleExpanded = false
                                    vm.setPrefs(prefs.copy(a2687PowerChartMaximum = 0))
                                })
                                DropdownMenuItem(text = { Text("───") }, onClick = { scaleExpanded = false })
                                listOf(50, 100, 150, 200, 250).forEach { v ->
                                    DropdownMenuItem(text = { Text("${v} W") }, onClick = {
                                        scaleExpanded = false
                                        vm.setPrefs(prefs.copy(a2687PowerChartMaximum = v))
                                    })
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    // 图表区（常驻骨架）：左 Y 轴刻度列 + 右坐标系统 + 底部时间刻度
                    // X 轴为真实时间轴（保留最近十分钟数据，参考 Windows 版）
                    val primaryColor = MaterialTheme.colorScheme.primary
                    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                    val axisColor = MaterialTheme.colorScheme.onSurfaceVariant
                    val tickColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                    val hasCurve = hasData && points.size > 1
                    val textMeasurer = rememberTextMeasurer()
                    val tickStyle = TextStyle(fontSize = 9.sp, color = tickColor)
                    Row(modifier = Modifier.fillMaxWidth().height(180.dp)) {
                        // Y 轴刻度标签列（最左）：量程五等分（6 条刻度线），标签中心与网格线精确对齐
                        YAxisScaleLabels(
                            labels = (0..5).map { i ->
                                "%.0f".format(effectiveMax * (5 - i) / 5.0)
                            },
                        )
                        Spacer(Modifier.width(4.dp))
                        // 坐标系：占满剩余宽度
                        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val labelAreaH = 18.dp.toPx()
                                val plotW = size.width
                                val plotH = size.height - labelAreaH
                                // 横向网格线：量程五等分共 6 条
                                val gridSteps = 5
                                (0..gridSteps).forEach { i ->
                                    val t = i.toDouble() / gridSteps
                                    val y = (plotH - (t * plotH)).toFloat()
                                    drawLine(gridColor, Offset(0f, y), Offset(plotW, y), strokeWidth = 1.dp.toPx())
                                }
                                // Y 轴竖线（左）
                                drawLine(axisColor, Offset(0f, 0f), Offset(0f, plotH), strokeWidth = 2.dp.toPx())
                                // X 轴横线（下）
                                drawLine(axisColor, Offset(0f, plotH), Offset(plotW, plotH), strokeWidth = 2.dp.toPx())
                                if (hasCurve) {
                                    val t0 = points.first().first
                                    val t1 = points.last().first
                                    val span = (t1 - t0).coerceAtLeast(1L)
                                    fun xOf(t: Long) = ((t - t0).toFloat() / span) * plotW
                                    fun yOf(v: Double) = (plotH - (v / effectiveMax).toFloat() * plotH).toFloat()
                                    // 曲线下方渐变面积填充
                                    val fillPath = Path()
                                    points.forEachIndexed { i, (t, v) ->
                                        val x = xOf(t)
                                        val y = yOf(v)
                                        if (i == 0) fillPath.moveTo(x, y) else fillPath.lineTo(x, y)
                                    }
                                    fillPath.lineTo(xOf(t1), plotH)
                                    fillPath.lineTo(xOf(t0), plotH)
                                    fillPath.close()
                                    drawPath(fillPath, primaryColor.copy(alpha = 0.15f))
                                    // 数据曲线
                                    val path = Path()
                                    points.forEachIndexed { i, (t, v) ->
                                        val x = xOf(t)
                                        val y = yOf(v)
                                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                                    }
                                    drawPath(path, primaryColor, style = Stroke(width = 4.dp.toPx()))
                                    // 最新点圆点
                                    val lastPoint = points.last()
                                    drawCircle(primaryColor, radius = 3.dp.toPx(), center = Offset(xOf(lastPoint.first), yOf(lastPoint.second)))
                                    // 时间刻度：按真实钟表时间对齐（参考 Windows 版 timeTicks）
                                    val shortSpan = (t1 - t0) < 150_000
                                    val desired = if (shortSpan) 3 else 4
                                    val ticks = timeTicks(t0, t1, desired)
                                    ticks.forEach { tick ->
                                        val x = xOf(tick)
                                        // 刻度短线
                                        drawLine(gridColor, Offset(x, plotH), Offset(x, plotH + 3.dp.toPx()), strokeWidth = 1.dp.toPx())
                                        val label = clockLabel(tick, shortSpan)
                                        val measured = textMeasurer.measure(label, tickStyle)
                                        val textX = (x - measured.size.width / 2f).coerceIn(0f, plotW - measured.size.width)
                                        drawText(
                                            textMeasurer,
                                            label,
                                            topLeft = Offset(textX, plotH + 4.dp.toPx()),
                                            style = tickStyle,
                                        )
                                    }
                                }
                            }
                            if (!hasCurve) {
                                Text(
                                    "等待数据…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                    modifier = Modifier.align(Alignment.Center),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 时间刻度计算，移植自 Windows 版 overview.js 的 timeTicks：
 * 步长从 TIME_STEPS 中选最小能让刻度数不超过 desired 的值，并对齐到本地钟表时间。
 */
private val TIME_STEPS_SEC = listOf(1, 2, 5, 10, 15, 30, 60, 120, 300, 600, 900, 1800, 3600, 7200, 10800, 21600)

private fun timeTicks(startMs: Long, endMs: Long, desired: Int): List<Long> {
    val spanSec = (endMs - startMs) / 1000.0
    val stepSec = TIME_STEPS_SEC.firstOrNull { spanSec / it <= desired } ?: TIME_STEPS_SEC.last()
    val stepMs = stepSec * 1000L
    // 等价于 JS 的 new Date(start).getTimezoneOffset() * 60000（西半球为正）
    val offset = -TimeZone.getDefault().getOffset(startMs).toLong()
    val ticks = mutableListOf<Long>()
    var v = ((startMs - offset + stepMs - 1) / stepMs) * stepMs + offset
    while (v <= endMs) {
        ticks.add(v)
        v += stepMs
    }
    return ticks
}

/**
 * 刻度标签：短跨度（<2.5 分钟）显示 HH:MM:SS，否则 HH:MM，与 Windows 版 clock() 一致。
 */
private fun clockLabel(ms: Long, withSeconds: Boolean): String {
    val cal = Calendar.getInstance()
    cal.timeInMillis = ms
    val hh = "%02d".format(cal.get(Calendar.HOUR_OF_DAY))
    val mm = "%02d".format(cal.get(Calendar.MINUTE))
    return if (withSeconds) "$hh:$mm:${"%02d".format(cal.get(Calendar.SECOND))}" else "$hh:$mm"
}

/**
 * Y 轴刻度标签列：标签数量随量程分段数变化，每个标签的垂直中心
 * 精确对齐到等分线位置（自上而下第 i 个标签在 i/(n-1) 处），与右侧 Canvas 网格线一一对照。
 */
@Composable
private fun YAxisScaleLabels(labels: List<String>) {
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    Layout(
        content = {
            labels.forEach { label ->
                Text(label, style = MaterialTheme.typography.labelSmall, color = labelColor)
            }
        },
        modifier = Modifier.width(32.dp).fillMaxHeight(),
    ) { measurables, constraints ->
        val childConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val placeables = measurables.map { it.measure(childConstraints) }
        val totalHeight = constraints.maxHeight
        val layoutWidth = placeables.maxOfOrNull { it.width }?.coerceAtMost(constraints.maxWidth) ?: 0
        layout(layoutWidth, totalHeight) {
            // 自上而下按标签数量等分位置，首标签在 0、末尾标签在 1
            val divisions = (placeables.size - 1).coerceAtLeast(1)
            placeables.forEachIndexed { index, placeable ->
                val fraction = index.toFloat() / divisions
                val centerY = (totalHeight * fraction).roundToInt()
                val y = centerY - placeable.height / 2
                placeable.placeRelative(x = layoutWidth - placeable.width, y = y)
            }
        }
    }
}

/**
 * 端口类型小图标，矢量定义直接移植自 Windows 版：
 * - C 口：cable-connector（竖直 USB-C 插头，viewBox 0 0 16 16，实心：机身圆角矩形 + 下方尾针）
 * - A 口：powerplug-side（横躺插头，viewBox 0 0 24 24，描边：左侧两插脚 + 圆头机身 + 右侧线尾）
 */
@Composable
private fun PortTypeIcon(portName: String) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    androidx.compose.foundation.Canvas(modifier = Modifier.size(16.dp)) {
        if (portName.startsWith("C", ignoreCase = true)) {
            val s = size.width / 16f
            // <rect x="5.4" y="0.8" width="5.2" height="8.6" rx="1.7"/>
            drawRoundRect(
                color = color,
                topLeft = Offset(5.4f * s, 0.8f * s),
                size = Size(5.2f * s, 8.6f * s),
                cornerRadius = CornerRadius(1.7f * s, 1.7f * s),
            )
            // <rect x="7.2" y="9" width="1.6" height="6.4" rx="0.8"/>
            drawRoundRect(
                color = color,
                topLeft = Offset(7.2f * s, 9.0f * s),
                size = Size(1.6f * s, 6.4f * s),
                cornerRadius = CornerRadius(0.8f * s, 0.8f * s),
            )
        } else {
            val s = size.width / 24f
            val strokeW = 2f * s
            // <path d="M2 9h5M2 15h5"/> 左侧两根插脚
            drawLine(color, Offset(2f * s, 9f * s), Offset(7f * s, 9f * s), strokeWidth = strokeW, cap = StrokeCap.Round)
            drawLine(color, Offset(2f * s, 15f * s), Offset(7f * s, 15f * s), strokeWidth = strokeW, cap = StrokeCap.Round)
            // <path d="M7 6h5a6 6 0 0 1 0 12H7z"/> 圆头机身
            val body = Path()
            body.moveTo(7f * s, 6f * s)
            body.lineTo(12f * s, 6f * s)
            body.arcTo(
                rect = Rect(left = 6f * s, top = 6f * s, right = 18f * s, bottom = 18f * s),
                startAngleDegrees = -90f,
                sweepAngleDegrees = 180f,
                forceMoveTo = false,
            )
            body.lineTo(7f * s, 18f * s)
            body.close()
            drawPath(body, color, style = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round))
            // <path d="M18 12h4"/> 右侧线尾
            drawLine(color, Offset(18f * s, 12f * s), Offset(22f * s, 12f * s), strokeWidth = strokeW, cap = StrokeCap.Round)
        }
    }
}

@Composable
private fun PortPlaceholderRow(name: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PortTypeIcon(name)
                Spacer(Modifier.width(6.dp))
                Text(name, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
            }
            Text(
                "未连接",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outlineVariant,
            )
        }
        Text("— W", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun PortPowerRow(port: com.beitmiy.rtcharging.session.PortState) {
    val isActive = port.statusCode != 0
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PortTypeIcon(port.port)
                Spacer(Modifier.width(6.dp))
                Text(port.port, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
            val params = buildString {
                if (isActive) {
                    append("%.2f V · %.2f A · %.2f W".format(port.voltage, port.current, port.power))
                } else {
                    append("未输出")
                }
                if (port.cableLabel != null) {
                    append(" · ${port.cableLabel}")
                }
                if (port.profileLabel != null) {
                    append(" · ${port.profileLabel}")
                }
            }
            Text(
                params,
                style = MaterialTheme.typography.bodySmall,
                color = if (isActive) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.outlineVariant,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            if (isActive) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("%.2f".format(port.power), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(2.dp))
                    Text("W", fontSize = 14.sp, color = MaterialTheme.colorScheme.outlineVariant)
                }
            } else {
                Text("— W", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

@Composable
private fun CloudPortPowerRow(port: com.beitmiy.rtcharging.cloudsession.CloudPortState) {
    val isActive = port.statusCode != 0
    val cableLabel = port.cableCode?.let { code ->
        when (code) {
            0 -> "3A 线"; 1 -> "5A 线"; 2 -> "EPR 线"; 3 -> "华为线"; 4 -> "小米线"; else -> null
        }
    }
    val fastChargeName = port.fastChargeCode?.let { code ->
        when (code) {
            1 -> "SCP"; 2 -> "澎湃秒充"; else -> null
        }
    }
    val brandName = port.deviceBrand?.let { code ->
        when (code) {
            1 -> "华为/荣耀"; 2 -> "小米"; else -> null
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            // 端口名 + 品牌标签 + 协议标签（带功率）同一行
            Row(verticalAlignment = Alignment.CenterVertically) {
                PortTypeIcon(port.port)
                Spacer(Modifier.width(6.dp))
                Text(port.port, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                if (isActive && brandName != null) {
                    Spacer(Modifier.width(4.dp))
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.height(18.dp),
                    ) {
                        Text(
                            brandName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                        )
                    }
                }
                if (isActive && fastChargeName != null) {
                    Spacer(Modifier.width(4.dp))
                    val chipText = "${fastChargeName} ${"%.0f".format(port.reportedPower)}W"
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.height(20.dp),
                    ) {
                        Text(
                            chipText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            val params = buildString {
                if (isActive) {
                    append("%.2f V · %.2f A · %.2f W".format(port.voltage, port.current, port.power))
                } else {
                    append("未输出")
                }
                if (cableLabel != null) {
                    append(" · $cableLabel")
                }
            }
            Text(
                params,
                style = MaterialTheme.typography.bodySmall,
                color = if (isActive) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.outlineVariant,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            if (isActive) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("%.2f".format(port.power), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(2.dp))
                    Text("W", fontSize = 14.sp, color = MaterialTheme.colorScheme.outlineVariant)
                }
            } else {
                Text("— W", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}
