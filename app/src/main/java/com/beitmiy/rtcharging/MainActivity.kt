package com.beitmiy.rtcharging

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ElectricalServices
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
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
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    icon = { Icon(Icons.Filled.Bolt, contentDescription = null) },
                    label = { Text("仪表盘") },
                    selected = currentRoute == "dashboard",
                    onClick = { navController.navigate("dashboard") { popUpTo("dashboard") { inclusive = false } } },
                )
                NavigationBarItem(
                    icon = { Icon(Icons.Filled.ElectricalServices, contentDescription = null) },
                    label = { Text("能耗") },
                    selected = currentRoute == "energy",
                    onClick = { navController.navigate("energy") { popUpTo("dashboard") { inclusive = false } } },
                )
                NavigationBarItem(
                    icon = { Icon(Icons.Filled.Bluetooth, contentDescription = null) },
                    label = { Text("设备") },
                    selected = currentRoute == "devices",
                    onClick = { navController.navigate("devices") { popUpTo("dashboard") { inclusive = false } } },
                )
                NavigationBarItem(
                    icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
                    label = { Text("设置") },
                    selected = currentRoute == "settings",
                    onClick = { navController.navigate("settings") { popUpTo("dashboard") { inclusive = false } } },
                )
                NavigationBarItem(
                    icon = { Icon(Icons.Filled.Info, contentDescription = null) },
                    label = { Text("关于") },
                    selected = currentRoute == "about",
                    onClick = { navController.navigate("about") { popUpTo("dashboard") { inclusive = false } } },
                )
            }
        },
    ) { padding ->
        NavHost(navController, startDestination = "dashboard", modifier = Modifier.padding(padding)) {
            composable("dashboard") { DashboardScreen(vm) }
            composable("energy") { EnergyScreen(vm) }
            composable("devices") { DevicesScreen(vm) }
            composable("settings") { SettingsScreen(vm) }
            composable("about") { AboutScreen(vm) }
        }
    }
}
