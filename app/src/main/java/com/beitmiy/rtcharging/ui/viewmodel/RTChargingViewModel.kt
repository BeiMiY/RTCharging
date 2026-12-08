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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class RTChargingViewModel(app: Application) : AndroidViewModel(app) {

    private val energyService = EnergyService(
        store = EnergyStore.forBaseDir(app),
        initialPricePerKWh = 0.0,
        initialCurrency = "CNY",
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
                _energySummary.value = energyService.summary()
                _report.value?.let { energyService.report(it.range).let { _report.value = it } }
            }
        }
        viewModelScope.launch {
            cloudEngine.snapshot.collect {
                _energySummary.value = energyService.summary()
                _report.value?.let { energyService.report(it.range).let { _report.value = it } }
            }
        }
        // Try restore stored credentials
        cloudEngine.tryRestore()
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
    fun exportEnergy(format: String): ByteArray? = energyService.export(format)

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
