package com.beitmiy.rtcharging.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.beitmiy.rtcharging.anker.AnkerAccountClient
import com.beitmiy.rtcharging.anker.BoundDevice
import com.beitmiy.rtcharging.cloudsession.CloudPhase
import com.beitmiy.rtcharging.cloudsession.CloudSessionEngine
import com.beitmiy.rtcharging.cloudsession.CloudSnapshot
import com.beitmiy.rtcharging.energy.EnergyRange
import com.beitmiy.rtcharging.energy.EnergyReport
import com.beitmiy.rtcharging.energy.EnergyService
import com.beitmiy.rtcharging.energy.EnergyStore
import com.beitmiy.rtcharging.energy.EnergySummary
import com.beitmiy.rtcharging.prefs.Preferences
import com.beitmiy.rtcharging.session.DeviceInfo
import com.beitmiy.rtcharging.session.SessionManager
import com.beitmiy.rtcharging.session.SessionSnapshot
import com.beitmiy.rtcharging.widget.PowerNotifier
import com.beitmiy.rtcharging.widget.WidgetPort
import com.beitmiy.rtcharging.widget.WidgetPublisher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class RTChargingViewModel(app: Application) : AndroidViewModel(app) {

    private val initialPrefs = Preferences.load(app)
    private val energyService = EnergyService(
        store = EnergyStore.forBaseDir(app),
        initialPricePerKWh = initialPrefs.energyPricePerKWh,
        initialCurrency = initialPrefs.energyCurrencyCode,
    )
    private val sessionManager = SessionManager(
        context = app,
        energyServiceParam = energyService,
        demo = false,
        pollSeconds = 6,
    )
    private val cloudEngine = CloudSessionEngine(
        context = app,
        energyService = energyService,
        accountClient = AnkerAccountClient(app),
    )
    private val _prefs = MutableStateFlow(Preferences.load(app))
    val prefs: StateFlow<Preferences> = _prefs.asStateFlow()

    val session: StateFlow<SessionSnapshot> = sessionManager.snapshot
    val cloudSession: StateFlow<CloudSnapshot> = cloudEngine.snapshot

    private val _energySummary = MutableStateFlow(EnergySummary(false, false, 0, "A2687", listOf("C1", "C2", "C3"), emptyMap()))
    val energySummary: StateFlow<EnergySummary> = _energySummary.asStateFlow()

    private val _report = MutableStateFlow<EnergyReport?>(null)
    val report: StateFlow<EnergyReport?> = _report.asStateFlow()

    init {
        viewModelScope.launch {
            sessionManager.snapshot.collect {
                // 能耗台账跟随当前活跃设备：BLE 优先，其次云端
                if (it.phase == com.beitmiy.rtcharging.session.Phase.POLLING) {
                    energyService.setDeviceContext("A2687", listOf("C1", "C2", "C3"), 160.0)
                } else if (cloudEngine.snapshot.value.phase == CloudPhase.MONITORING) {
                    energyService.setDeviceContext("A2345", listOf("C1", "C2", "C3", "C4", "A1", "A2"), 250.0)
                }
                _energySummary.value = energyService.summary()
                _report.value?.let { energyService.report(it.range).let { _report.value = it } }
                publishWidgetState()
            }
        }
        viewModelScope.launch {
            cloudEngine.snapshot.collect {
                if (sessionManager.snapshot.value.phase != com.beitmiy.rtcharging.session.Phase.POLLING) {
                    if (it.phase == CloudPhase.MONITORING) {
                        energyService.setDeviceContext("A2345", listOf("C1", "C2", "C3", "C4", "A1", "A2"), 250.0)
                    } else {
                        energyService.setDeviceContext("A2687", listOf("C1", "C2", "C3"), 160.0)
                    }
                }
                _energySummary.value = energyService.summary()
                _report.value?.let { energyService.report(it.range).let { _report.value = it } }
                publishWidgetState()
            }
        }
        // Try restore stored credentials
        cloudEngine.tryRestore()
        // 启动时先用已有快照刷新一次小组件 / 通知，避免显示昨日数据时间戳
        publishWidgetState(force = true)
    }

    /** 把当前端口功率快照发布到桌面小组件 / 通知栏（限频）。 */
    private fun publishWidgetState(force: Boolean = false) {
        val session = sessionManager.snapshot.value
        val cloud = cloudEngine.snapshot.value
        val blePorts = session.telemetry?.ports
        val cloudPorts = cloud.telemetry
        val connected = session.phase == com.beitmiy.rtcharging.session.Phase.POLLING ||
            cloud.phase == CloudPhase.MONITORING
        val model = when {
            session.phase == com.beitmiy.rtcharging.session.Phase.POLLING -> "A2687"
            cloud.phase == CloudPhase.MONITORING ||
                cloud.phase == CloudPhase.WAITING_FOR_TELEMETRY ||
                cloud.phase == CloudPhase.CONNECTING ||
                cloud.phase == CloudPhase.RECONNECTING -> "A2345"
            else -> "A2687"
        }
        val ports: List<WidgetPort> = when {
            !blePorts.isNullOrEmpty() -> blePorts.map {
                WidgetPort(it.port, it.power, it.statusCode != 0 && (it.voltage > 0 || it.current > 0))
            }
            cloudPorts.isNotEmpty() -> cloudPorts.map {
                WidgetPort(it.port, it.power, it.statusCode != 0 && (it.voltage > 0 || it.current > 0))
            }
            else -> emptyList()
        }
        val total = when {
            !blePorts.isNullOrEmpty() -> blePorts.filter { it.statusCode != 0 }.sumOf { it.power }
            cloudPorts.isNotEmpty() -> cloud.totalPower
            else -> 0.0
        }
        WidgetPublisher.publish(
            getApplication(),
            model,
            total,
            ports,
            connected,
            _prefs.value.notificationEnabled,
            force = force,
        )
    }

    /** 开关通知栏实时功率。 */
    fun setNotificationEnabled(enabled: Boolean) {
        setPrefs(_prefs.value.copy(notificationEnabled = enabled))
        if (enabled) {
            publishWidgetState(force = true)
        } else {
            PowerNotifier.cancel(getApplication())
        }
    }

    // BLE session
    fun scan() = try { sessionManager.scan() } catch (e: Exception) { android.util.Log.e("RTCharging", "scan failed", e) }
    fun connect(device: DeviceInfo) = sessionManager.connect(device)
    fun disconnect() = sessionManager.disconnect()
    fun reconnect() = sessionManager.reconnect()

    /** 回到前台时调用：唤醒后台期间被冻结/静默断开的 BLE 与云端会话。 */
    fun onAppForeground() {
        try { sessionManager.onAppForeground() } catch (e: Exception) { android.util.Log.e("RTCharging", "ble foreground resume failed", e) }
        try { cloudEngine.onAppForeground() } catch (e: Exception) { android.util.Log.e("RTCharging", "cloud foreground resume failed", e) }
    }

    // Cloud session
    fun signInEmail(email: String, password: String, country: String = "CN") =
        cloudEngine.signInEmail(email, password, country)
    fun signInPhone(phone: String, code: String) = cloudEngine.signInPhone(phone, code)
    fun sendVerificationCode(phone: String) = cloudEngine.sendVerificationCode(phone)
    fun connectCloudDevice(device: BoundDevice) = cloudEngine.connectToDevice(device)
    fun disconnectCloud() = cloudEngine.disconnect()
    fun cloudEndSession() = cloudEngine.endSession()
    fun logout() = cloudEngine.logout()

    // Energy
    fun endEnergySession() {
        energyService.endSession()
        refreshReport()
    }
    fun clearEnergy(scope: String) {
        energyService.clearRange(scope)
        refreshReport()
    }
    fun clearAllEnergy() {
        energyService.clearAll()
        refreshReport()
    }
    fun exportEnergy(format: String): String? {
        val bytes = energyService.export(format) ?: return null
        return try {
            val dir = java.io.File(getApplication<Application>().getExternalFilesDir(null), "exports").also { it.mkdirs() }
            val stamp = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").format(java.time.LocalDateTime.now())
            val file = java.io.File(dir, "energy-$stamp.${format.lowercase()}")
            file.writeBytes(bytes)
            file.absolutePath
        } catch (e: Exception) {
            android.util.Log.e("RTCharging", "export failed", e)
            null
        }
    }

    fun setEnergyPrefs(pricePerKWh: Double, currencyCode: String) {
        energyService.pricePerKWh = pricePerKWh
        energyService.currencyCode = currencyCode
        setPrefs(_prefs.value.copy(energyPricePerKWh = pricePerKWh, energyCurrencyCode = currencyCode))
        refreshReport()
    }

    fun fetchReport(range: EnergyRange) {
        viewModelScope.launch {
            try {
                _report.value = energyService.report(range)
            } catch (e: Exception) {
                android.util.Log.e("RTCharging", "fetchReport failed", e)
            }
        }
    }

    fun setPrefs(patch: Preferences) {
        _prefs.value = patch
        Preferences.save(getApplication(), patch)
    }

    fun setDemoMode(on: Boolean) {
        _prefs.value = _prefs.value.copy(demoMode = on)
        Preferences.save(getApplication(), _prefs.value)
    }

    fun setConnectionMode(mode: String) {
        _prefs.value = _prefs.value.copy(connectionMode = mode)
        Preferences.save(getApplication(), _prefs.value)
    }

    private fun refreshReport() {
        _report.value?.let { energyService.report(it.range).let { _report.value = it } }
    }
}
