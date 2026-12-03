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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.ElectricalServices
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.beitmiy.rtcharging.prefs.Preferences
import com.beitmiy.rtcharging.ui.viewmodel.RTChargingViewModel

@Composable
fun SettingsScreen(vm: RTChargingViewModel) {
    val prefs by vm.prefs.collectAsState()

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text("设置", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }

        item {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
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
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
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
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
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
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("关于", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Text("RTCharging 0.1.0", style = MaterialTheme.typography.bodyMedium)
                    Text("Anker Prime 160W 充电伴侣 — Android 版", style = MaterialTheme.typography.bodySmall)
                    Text("基于 Charker (fix/energy-realtime-power-v2) Windows 版移植", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
