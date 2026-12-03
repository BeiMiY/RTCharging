package com.beitmiy.rtcharging.ui.screen

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.beitmiy.rtcharging.ui.viewmodel.RTChargingViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL
import org.json.JSONObject

@Composable
fun AboutScreen(vm: RTChargingViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var updateInfo by remember { mutableStateOf<UpdateInfo?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        checking = true
        checkForUpdates { info ->
            updateInfo = info
        }
        checking = false
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("关于", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)

        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text("RTCharging", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Anker Prime 充电伴侣 — Android 版", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                HorizontalDivider()
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("当前版本: ", style = MaterialTheme.typography.bodyMedium)
                    Text("0.2.1 (versionCode 3)", fontWeight = FontWeight.Bold)
                }
                Text("支持 A2687 (160W BLE) + A2345 (250W 云端)", style = MaterialTheme.typography.bodySmall)
            }
        }

        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text("更新检查", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                if (checking) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("正在检查更新…", style = MaterialTheme.typography.bodyMedium)
                    }
                } else if (updateInfo != null) {
                    val info = updateInfo!!
                    if (info.isUpdateAvailable) {
                        Text("发现新版本: ${info.latestTag}", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(4.dp))
                        Text(info.latestNotes, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.releaseUrl)))
                        }) {
                            Icon(Icons.Filled.CloudDownload, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("前往下载")
                        }
                    } else {
                        Text("当前已是最新版本", style = MaterialTheme.typography.bodyMedium)
                    }
                } else if (errorMsg != null) {
                    Text(errorMsg!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                } else {
                    Text("点击下方按钮检查更新", style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        checking = true
                        errorMsg = null
                        updateInfo = null
                        scope.launch {
                            checkForUpdates { info ->
                                updateInfo = info
                            }
                            checking = false
                        }
                    },
                    enabled = !checking,
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("检查更新")
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text("开源与链接", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                LinkRow("GitHub 仓库", "https://github.com/BeiMiY/RTCharging") {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/BeiMiY/RTCharging")))
                }
                HorizontalDivider()
                LinkRow("Release 下载页", "https://github.com/BeiMiY/RTCharging/releases") {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/BeiMiY/RTCharging/releases")))
                }
                HorizontalDivider()
                LinkRow("参考项目 Charker", "https://github.com/BeiMiY/Charker") {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/BeiMiY/Charker")))
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text("技术栈", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text("Kotlin + Jetpack Compose (Material3)", style = MaterialTheme.typography.bodySmall)
                Text("Gradle 8.10.2 / AGP 8.7.3 / Kotlin 2.0.21", style = MaterialTheme.typography.bodySmall)
                Text("minSdk 26 / targetSdk 35 / compileSdk 35", style = MaterialTheme.typography.bodySmall)
                Text("BLE (A2687) + MQTT 3.1.1 (A2345)", style = MaterialTheme.typography.bodySmall)
                Text("能耗账本: 观测式 Wh 积分 + 五档报告 + CSV/JSON 导出", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

data class UpdateInfo(
    val isUpdateAvailable: Boolean,
    val latestTag: String,
    val latestNotes: String,
    val releaseUrl: String,
)

private suspend fun checkForUpdates(callback: (UpdateInfo) -> Unit) {
    withContext(Dispatchers.IO) {
        try {
            val url = URL("https://api.github.com/repos/BeiMiY/RTCharging/releases/latest")
            val connection = url.openConnection() as java.net.HttpURLConnection
            connection.requestMethod = "GET"
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.connectTimeout = 15000
            connection.readTimeout = 15000
            val responseCode = connection.responseCode
            if (responseCode != 200) {
                callback(UpdateInfo(false, "", "", ""))
                return@withContext
            }
            val body = connection.inputStream.bufferedReader().readText()
            connection.disconnect()
            val json = JSONObject(body)
            val tag = json.optString("tag_name", "")
            val notes = json.optString("body", "")
            val htmlUrl = json.optString("html_url", "")
            val versionCode = 3 // current versionCode
            val latestVersionCode = parseVersionCode(tag)
            val isUpdateAvailable = latestVersionCode > versionCode
            callback(UpdateInfo(isUpdateAvailable, tag, notes, htmlUrl))
        } catch (e: Exception) {
            callback(UpdateInfo(false, "", "", ""))
        }
    }
}

private fun parseVersionCode(tag: String): Int {
    // Extract version number from tag like "v0.2.0"
    val cleaned = tag.removePrefix("v")
    val parts = cleaned.split(".")
    return if (parts.size >= 2) {
        (parts[0].toIntOrNull()?.times(10000) ?: 0) + (parts[1].toIntOrNull()?.times(100) ?: 0)
    } else 0
}

@Composable
private fun LinkRow(label: String, url: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    IconButton(onClick = onClick) {
                        Icon(Icons.Filled.Link, contentDescription = "打开链接")
                    }
        }
}
