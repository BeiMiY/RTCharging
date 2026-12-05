package com.beitmiy.rtcharging.ui.screen

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ListAlt
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.Power
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.beitmiy.rtcharging.energy.EnergyRange
import com.beitmiy.rtcharging.energy.EnergyReport
import com.beitmiy.rtcharging.ui.viewmodel.RTChargingViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EnergyScreen(vm: RTChargingViewModel) {
    val report by vm.report.collectAsState()
    var range by remember { mutableStateOf(EnergyRange.SESSION) }
    var showClearDialog by remember { mutableStateOf<String?>(null) }
    var showRateSheet by remember { mutableStateOf(false) }
    val context = LocalContext.current

    LaunchedEffect(range) { vm.fetchReport(range) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("能耗里程", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                EnergyRange.entries.forEach { r ->
                    androidx.compose.material3.FilterChip(
                        selected = range == r,
                        onClick = { range = r },
                        label = { Text(r.label()) },
                    )
                }
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(onClick = {
                    // Export menu
                }) {
                    Icon(Icons.Filled.IosShare, contentDescription = "导出")
                }
                IconButton(onClick = { vm.endEnergySession() }) {
                    Icon(Icons.Filled.Power, contentDescription = "结束本次")
                }
                IconButton(onClick = { showClearDialog = "all" }) {
                    Icon(Icons.Filled.Clear, contentDescription = "清理记录")
                }
            }
        }

        val r = report
        if (r == null) {
            item { Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(20.dp)) { Column(Modifier.padding(24.dp)) { Text("加载中…", style = MaterialTheme.typography.bodyMedium) } } }
        } else {
            item { EnergySummaryCard(r) }
            item { EnergyChartCard(r) }
            item { SessionLedgerCard(r.sessions) }
        }
    }

    if (showClearDialog != null) {
        AlertDialog(
            onDismissRequest = { showClearDialog = null },
            title = { Text("清空能耗记录？") },
            text = { Text("这会永久删除所选范围内的能耗记录，无法撤销。") },
            confirmButton = {
                TextButton(onClick = {
                    when (showClearDialog) {
                        "all" -> vm.clearAllEnergy()
                        else -> vm.clearEnergy(showClearDialog!!)
                    }
                    showClearDialog = null
                }) { Text("清空") }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = null }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun EnergyRange.label(): String = when (this) {
    EnergyRange.SESSION -> "本次"
    EnergyRange.DAY -> "今天"
    EnergyRange.WEEK -> "本周"
    EnergyRange.MONTH -> "本月"
    EnergyRange.ALL -> "全部"
}

@Composable
private fun EnergySummaryCard(r: EnergyReport) {
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text("里程总览", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(12.dp))
            val energy = r.summary.energyWh
            val display = if (energy >= 1000) "%.2f kWh".format(energy / 1000) else "%.1f Wh".format(energy)
            Text(display, fontSize = 32.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                MetricItem("监测时长", formatDuration(r.summary.activeSeconds))
                MetricItem("连接旅程", "${r.summary.sessionCount} 段")
                MetricItem("平均功率", "%.1f W".format(r.summary.averageWatts))
                MetricItem("峰值功率", "%.1f W".format(r.summary.peakWatts))
            }
        }
    }
}

@Composable
private fun MetricItem(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.bodySmall)
        Text(value, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun EnergyChartCard(r: EnergyReport) {
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text("能耗趋势", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            if (r.periods.isEmpty()) {
                Text("该范围内暂无记录", style = MaterialTheme.typography.bodySmall)
            } else {
                val maxEnergy = r.periods.maxOf { it.energyWh }.coerceAtLeast(0.01)
                val primaryColor = MaterialTheme.colorScheme.primary
                androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxWidth().height(160.dp)) {
                    val barWidth = size.width / r.periods.size
                    r.periods.forEachIndexed { i, p ->
                        val barH = (p.energyWh / maxEnergy).toFloat() * size.height
                        val x = i * barWidth + barWidth * 0.15f
                        val w = barWidth * 0.7f
                        drawRect(
                            color = primaryColor,
                            topLeft = androidx.compose.ui.geometry.Offset(x, size.height - barH),
                            size = androidx.compose.ui.geometry.Size(w, barH),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionLedgerCard(sessions: List<com.beitmiy.rtcharging.energy.EnergyRecord>) {
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text("连接旅程记录", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            if (sessions.isEmpty()) {
                Text("暂无记录", style = MaterialTheme.typography.bodySmall)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    sessions.take(20).forEach { s ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column {
                                Text(formatTime(s.startedAtMs), style = MaterialTheme.typography.bodyMedium)
                                Text("%.1f Wh · %.0f 秒".format(s.energyWh, s.activeSeconds), style = MaterialTheme.typography.bodySmall)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("%.1f W".format(s.peakWatts), fontWeight = FontWeight.Bold)
                                Text("平均 %.1f W".format(s.averageWatts), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatDuration(seconds: Double): String {
    val total = seconds.toLong()
    return when {
        total < 60 -> "${total}秒"
        total < 3600 -> "${total / 60}分钟"
        else -> "${total / 3600}小时${(total % 3600) / 60}分"
    }
}

private fun formatTime(ms: Long): String {
    val s = java.time.Instant.ofEpochMilli(ms)
    val local = s.atZone(java.time.ZoneId.systemDefault())
    return "%d-%02d-%02d %02d:%02d".format(local.year, local.monthValue, local.dayOfMonth, local.hour, local.minute)
}
