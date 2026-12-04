package com.beitmiy.rtcharging.ui.screen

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.beitmiy.rtcharging.cloudsession.CloudPhase
import com.beitmiy.rtcharging.cloudsession.CloudSnapshot
import com.beitmiy.rtcharging.session.DeviceInfo
import com.beitmiy.rtcharging.session.Phase
import com.beitmiy.rtcharging.ui.viewmodel.RTChargingViewModel

@Composable
fun DashboardScreen(vm: RTChargingViewModel) {
    val snapshot by vm.session.collectAsState()
    val cloud by vm.cloudSession.collectAsState()
    val energy by vm.energySummary.collectAsState()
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
        item {
            Text("RTCharging", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("Anker Prime 充电伴侣", style = MaterialTheme.typography.bodySmall)
        }

        item {
            val phase = snapshot.phase
            val statusText = when (phase) {
                Phase.IDLE -> "空闲"
                Phase.SCANNING -> "扫描中…"
                Phase.CONNECTING -> "连接中…"
                Phase.HANDSHAKE -> "握手中…"
                Phase.POLLING -> "监控中"
                Phase.RECONNECTING -> "重连中…"
                Phase.FAILED -> "失败"
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                shape = RoundedCornerShape(16.dp),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("会话状态", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(8.dp))
                    val dotColor = if (phase == Phase.POLLING) MaterialTheme.colorScheme.primary
                        else if (phase == Phase.FAILED) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    Text(statusText, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = dotColor)
                    snapshot.lastError?.let { err ->
                        Spacer(Modifier.height(4.dp))
                        Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (phase == Phase.IDLE || phase == Phase.SCANNING) {
                            OutlinedButton(onClick = { requestBlePermissionsAndScan() }) {
                                Icon(Icons.Filled.Search, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text("扫描充电器")
                            }
                        }
                        if (phase == Phase.POLLING) {
                            OutlinedButton(onClick = { vm.disconnect() }) {
                                Text("断开连接")
                            }
                        }
                        if (phase == Phase.FAILED) {
                            OutlinedButton(onClick = { vm.reconnect() }) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text("重试")
                            }
                        }
                    }
                }
            }
        }

        if (snapshot.telemetry != null) {
            item { TelemetryCard(snapshot.telemetry!!, snapshot.history) }
        }

        // Cloud telemetry card (A2345)
        if (cloud.phase == CloudPhase.MONITORING || cloud.phase == CloudPhase.WAITING_FOR_TELEMETRY) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text("A2345 云端遥测", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text("云端状态: ${when (cloud.phase) {
                            CloudPhase.MONITORING -> "监控中"
                            CloudPhase.WAITING_FOR_TELEMETRY -> "等待遥测…"
                            else -> "未知"
                        }}", style = MaterialTheme.typography.bodySmall)
                        if (cloud.totalPower > 0) {
                            Spacer(Modifier.height(8.dp))
                            Text("总功率: %.1f W".format(cloud.totalPower), fontSize = 28.sp, fontWeight = FontWeight.Bold)
                        }
                        if (cloud.telemetry.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            cloud.telemetry.forEach { port ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(port.port, fontWeight = FontWeight.Bold)
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text("%.1f V · %.2f A".format(port.voltage, port.current), style = MaterialTheme.typography.bodySmall)
                                        Text("%.1f W".format(port.power), fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        } else if (cloud.phase == CloudPhase.WAITING_FOR_TELEMETRY) {
                            Spacer(Modifier.height(8.dp))
                            Text("等待设备上报遥测数据…", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("能耗总览", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(12.dp))
                    val sessionScope = energy.scopes["session"]
                    if (sessionScope != null) {
                        EnergyMetricRow("本次累计", sessionScope.wh, sessionScope.cost, sessionScope.currency)
                    }
                    val dayScope = energy.scopes["day"]
                    if (dayScope != null) {
                        EnergyMetricRow("今日累计", dayScope.wh, dayScope.cost, dayScope.currency)
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("端口实时功率", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    snapshot.telemetry?.ports?.forEach { port ->
                        PortRow(port)
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun PortRow(port: com.beitmiy.rtcharging.session.PortState) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column {
            Text(port.port, fontWeight = FontWeight.Bold)
            if (port.cableLabel != null) Text(port.cableLabel!!, style = MaterialTheme.typography.bodySmall)
            if (port.profileLabel != null) Text(port.profileLabel!!, style = MaterialTheme.typography.bodySmall)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text("%.1f W".format(port.power), fontWeight = FontWeight.Bold)
            Text("%.1f V · %.2f A".format(port.voltage, port.current), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun EnergyMetricRow(label: String, wh: Double, cost: Double?, currency: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Column(horizontalAlignment = Alignment.End) {
            val display = if (wh >= 1000) "%.2f kWh".format(wh / 1000) else "%.1f Wh".format(wh)
            Text(display, fontWeight = FontWeight.Bold)
            if (cost != null) {
                Text("%.2f %s".format(cost, currency), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun TelemetryCard(telemetry: com.beitmiy.rtcharging.session.TelemetryState, history: List<com.beitmiy.rtcharging.session.HistorySample>) {
    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text("实时功率轨迹", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            if (history.size > 1) {
                val maxPower = history.maxOf { it.total }.coerceAtLeast(1.0)
                val w = 280.dp
                val h = 120.dp
                val primaryColor = MaterialTheme.colorScheme.primary
                androidx.compose.foundation.Canvas(modifier = Modifier.size(w, h)) {
                    val path = androidx.compose.ui.graphics.Path()
                    history.forEachIndexed { i, s ->
                        val x = (i.toFloat() / (history.size - 1)) * size.width
                        val y = size.height - (s.total / maxPower).toFloat() * size.height
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, primaryColor, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 4.dp.toPx()))
                }
            } else {
                Text("正在积累功率轨迹…", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
