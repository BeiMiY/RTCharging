package com.beitmiy.rtcharging.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.ElectricalServices
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.beitmiy.rtcharging.cloudsession.CloudLog
import com.beitmiy.rtcharging.cloudsession.CloudPhase
import com.beitmiy.rtcharging.prefs.Preferences
import com.beitmiy.rtcharging.ui.viewmodel.RTChargingViewModel

@Composable
fun SettingsScreen(vm: RTChargingViewModel) {
    val prefs by vm.prefs.collectAsState()
    val cloud by vm.cloudSession.collectAsState()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var usePhone by remember { mutableStateOf(true) }
    var countdown by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text("设置", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }

        item {
            Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Cloud, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("Anker 云端连接 (A2345 250W)", style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(Modifier.height(8.dp))
                    if (cloud.signedIn) {
                        val selected = cloud.selectedDevice
                        if (cloud.devices.isNotEmpty()) {
                            Text("已登录 (${cloud.devices.size} 台设备)", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                            cloud.devices.forEach { d ->
                                Text("  · ${d.displayName} (${d.productCode})", style = MaterialTheme.typography.bodySmall)
                            }
                        } else if (selected != null) {
                            Text("已登录: ${selected.displayName}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                        } else {
                            Text("已登录，正在加载设备…", style = MaterialTheme.typography.bodyMedium)
                        }
                        cloud.failure?.let {
                            Spacer(Modifier.height(4.dp))
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                        Text("云端状态: ${cloudPhaseText(cloud.phase)}", style = MaterialTheme.typography.bodySmall)
                        if (cloud.phase == CloudPhase.MONITORING) {
                            Text("总功率: %.1f W".format(cloud.totalPower), fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { vm.disconnectCloud() }, modifier = Modifier.weight(1f)) { Text("断开连接") }
                            OutlinedButton(onClick = { vm.logout() }, modifier = Modifier.weight(1f)) { Text("退出账号") }
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("手机验证码登录", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            Switch(checked = usePhone, onCheckedChange = { usePhone = it })
                        }
                        if (usePhone) {
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = phone, onValueChange = { phone = it },
                                label = { Text("手机号") }, singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = code, onValueChange = { code = it },
                                    label = { Text("验证码") }, singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(8.dp))
                                OutlinedButton(
                                    onClick = {
                                        vm.sendVerificationCode(phone)
                                        scope.launch {
                                            for (i in 60 downTo 1) {
                                                countdown = i
                                                delay(1000)
                                            }
                                            countdown = 0
                                        }
                                    },
                                    enabled = phone.length == 11 && countdown == 0,
                                ) {
                                    Text(if (countdown > 0) "重新发送(${countdown}s)" else "发送验证码")
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = { vm.signInPhone(phone, code) },
                                enabled = phone.length == 11 && code.length == 6,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("验证码登录") }
                        } else {
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = email, onValueChange = { email = it },
                                label = { Text("邮箱") }, singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = password, onValueChange = { password = it },
                                label = { Text("密码") }, singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = { vm.signInEmail(email, password) },
                                enabled = email.isNotEmpty() && password.isNotEmpty(),
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("邮箱登录") }
                        }
                        cloud.failure?.let {
                            Spacer(Modifier.height(8.dp))
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("演示模式", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("启用模拟器", modifier = Modifier.weight(1f))
                        Switch(
                            checked = prefs.demoMode,
                            onCheckedChange = { vm.setDemoMode(it) },
                        )
                    }
                    Text("演示模式使用模拟充电器数据，不连接真实设备", style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("电费估算", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("货币代码", style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.width(8.dp))
                        OutlinedTextField(
                            value = prefs.energyCurrencyCode,
                            onValueChange = { code ->
                                vm.setPrefs(prefs.copy(energyCurrencyCode = code.uppercase().take(3)))
                            },
                            singleLine = true,
                            modifier = Modifier.width(100.dp),
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("每度电价格", style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.width(8.dp))
                        OutlinedTextField(
                            value = prefs.energyPricePerKWh.takeIf { it > 0 }?.toString() ?: "",
                            onValueChange = { text ->
                                val parsed = text.toDoubleOrNull()
                                if (parsed != null) {
                                    vm.setPrefs(prefs.copy(energyPricePerKWh = parsed))
                                }
                            },
                            singleLine = true,
                            modifier = Modifier.width(120.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("/ kWh", style = MaterialTheme.typography.bodySmall)
                    }
                    Text("输入 0 可关闭电费估算", style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("显示", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("隐藏空闲端口", modifier = Modifier.weight(1f))
                        Switch(
                            checked = prefs.hideIdlePorts,
                            onCheckedChange = { vm.setPrefs(prefs.copy(hideIdlePorts = it)) },
                        )
                    }
                    HorizontalDivider()
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("只显示图标", modifier = Modifier.weight(1f))
                        Switch(
                            checked = prefs.showIconOnly,
                            onCheckedChange = { vm.setPrefs(prefs.copy(showIconOnly = it)) },
                        )
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("连接日志", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { CloudLog.clear() }) { Text("清空") }
                    }
                    Spacer(Modifier.height(8.dp))
                    val logText = CloudLog.getLog()
                    if (logText.isBlank()) {
                        Text("暂无日志", style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text(logText.trim(), style = MaterialTheme.typography.bodySmall, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }

    }
}

private fun cloudPhaseText(phase: CloudPhase): String = when (phase) {
    CloudPhase.IDLE -> "空闲"
    CloudPhase.SIGNING_IN -> "登录中…"
    CloudPhase.LOADING_DEVICES -> "加载设备…"
    CloudPhase.CONNECTING -> "连接中…"
    CloudPhase.WAITING_FOR_TELEMETRY -> "等待遥测…"
    CloudPhase.MONITORING -> "监控中"
    CloudPhase.RECONNECTING -> "重连中…"
    CloudPhase.FAILED -> "失败"
}
