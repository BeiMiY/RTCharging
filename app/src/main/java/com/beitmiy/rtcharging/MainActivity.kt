package com.beitmiy.rtcharging

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ElectricalServices
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.beitmiy.rtcharging.ui.screen.DashboardScreen
import com.beitmiy.rtcharging.ui.screen.DevicesScreen
import com.beitmiy.rtcharging.ui.screen.EnergyScreen
import com.beitmiy.rtcharging.ui.screen.SettingsScreen
import com.beitmiy.rtcharging.ui.screen.AboutScreen
import com.beitmiy.rtcharging.ui.viewmodel.RTChargingViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: RTChargingViewModel = viewModel()
            com.beitmiy.rtcharging.ui.theme.RTChargingTheme {
            RTChargingApp(vm)
        }
        }
    }
}

@Composable
fun RTChargingApp(vm: RTChargingViewModel) {
    val navController = rememberNavController()
    val currentRoute = navController.currentBackStackEntry?.destination?.route
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            // Miuix 风格浮层导航栏
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 3.dp,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MiuixNavItem(Icons.Filled.Bolt, "仪表盘", currentRoute == "dashboard") {
                        navController.navigate("dashboard") { popUpTo("dashboard") { inclusive = false } }
                    }
                    MiuixNavItem(Icons.Filled.ElectricalServices, "能耗", currentRoute == "energy") {
                        navController.navigate("energy") { popUpTo("dashboard") { inclusive = false } }
                    }
                    MiuixNavItem(Icons.Filled.Bluetooth, "设备", currentRoute == "devices") {
                        navController.navigate("devices") { popUpTo("dashboard") { inclusive = false } }
                    }
                    MiuixNavItem(Icons.Filled.Settings, "设置", currentRoute == "settings") {
                        navController.navigate("settings") { popUpTo("dashboard") { inclusive = false } }
                    }
                    MiuixNavItem(Icons.Filled.Info, "关于", currentRoute == "about") {
                        navController.navigate("about") { popUpTo("dashboard") { inclusive = false } }
                    }
                }
            }
        },
    ) { padding ->
        Surface(
            modifier = Modifier.padding(padding),
            color = MaterialTheme.colorScheme.background,
        ) {
            NavHost(navController, startDestination = "dashboard") {
                composable("dashboard") { DashboardScreen(vm) }
                composable("energy") { EnergyScreen(vm) }
                composable("devices") { DevicesScreen(vm) }
                composable("settings") { SettingsScreen(vm) }
                composable("about") { AboutScreen(vm) }
            }
        }
    }
}

@Composable
private fun MiuixNavItem(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val color = if (selected) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = color,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.height(2.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
        )
    }
}
