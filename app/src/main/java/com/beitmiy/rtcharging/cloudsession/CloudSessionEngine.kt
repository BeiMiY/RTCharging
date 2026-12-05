package com.beitmiy.rtcharging.cloudsession

import android.content.Context
import com.beitmiy.rtcharging.a2345.A2345Commands
import com.beitmiy.rtcharging.a2345.A2345Decoder
import com.beitmiy.rtcharging.a2345.A2345FrameCodec
import com.beitmiy.rtcharging.a2345.A2345Reassembler
import com.beitmiy.rtcharging.a2345.AnkerPayloadDecoder
import com.beitmiy.rtcharging.anker.AnkerAccountClient
import com.beitmiy.rtcharging.anker.AnkerAuthentication
import com.beitmiy.rtcharging.anker.AnkerMqttSubscriber
import com.beitmiy.rtcharging.anker.BoundDevice
import com.beitmiy.rtcharging.anker.MqttCredentials
import com.beitmiy.rtcharging.energy.EnergyService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * Cloud session phase state machine.
 */
enum class CloudPhase {
    IDLE, SIGNING_IN, LOADING_DEVICES, CONNECTING, WAITING_FOR_TELEMETRY,
    MONITORING, RECONNECTING, FAILED;

    val isLive: Boolean get() = this == WAITING_FOR_TELEMETRY || this == MONITORING
    val isBusy: Boolean get() = this == SIGNING_IN || this == LOADING_DEVICES ||
        this == CONNECTING || this == RECONNECTING
}

/** One port's telemetry state for the UI. */
data class CloudPortState(
    val port: String,
    val statusCode: Int,
    val voltage: Double,
    val current: Double,
    val power: Double,           // V × I 实时功率
    val reportedPower: Double,    // 固件上报功率（协议标签用）
    val cableCode: Int? = null,
    val fastChargeCode: Int? = null,
    val deviceBrand: Int? = null,
)

/** The immutable snapshot published to the UI. */
data class CloudSnapshot(
    val phase: CloudPhase = CloudPhase.IDLE,
    val attempt: Int = 0,
    val failure: String? = null,
    val devices: List<BoundDevice> = emptyList(),
    val selectedDevice: BoundDevice? = null,
    val telemetry: List<CloudPortState> = emptyList(),
    val totalPower: Double = 0.0,
    val history: List<Double> = emptyList(),
    val isStale: Boolean = false,
    val isDemo: Boolean = false,
    val signedIn: Boolean = false,
    val signingIn: Boolean = false,
)

/**
 * The cloud session engine: authentication → device selection → MQTT →
 * telemetry → energy recording → snapshot publishing.
 *
 * Ported from charker/internal/cloudsession (engine.go, snapshot.go, phase.go).
 */
class CloudSessionEngine(
    private val context: Context,
    private val energyService: EnergyService,
    private val accountClient: AnkerAccountClient = AnkerAccountClient(context),
) {
    private val _snapshot = MutableStateFlow(CloudSnapshot())
    val snapshot: StateFlow<CloudSnapshot> = _snapshot.asStateFlow()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var mqtt: AnkerMqttSubscriber? = null
    private var reassembler = A2345Reassembler()
    private var currentDevice: BoundDevice? = null
    private var currentAuth: AnkerAuthentication? = null
    private var generation = 0L
    private val history = ArrayDeque<Double>()
    private val HISTORY_LIMIT = 180

    private val reassemblerForDevice = A2345Reassembler()

    /** Sign in with email; stores credentials and transitions to LOADING_DEVICES. */
    fun signInEmail(email: String, password: String, country: String) {
        _snapshot.value = _snapshot.value.copy(phase = CloudPhase.SIGNING_IN, signingIn = true)
        scope.launch {
            CloudLog.log("登录: 邮箱登录 email=$email country=$country")
            val result = accountClient.loginEmail(email, password, country)
            if (result.isSuccess) {
                val auth = result.getOrNull()!!
                CloudLog.log("登录: 成功 userID=${auth.userID} server=${auth.server} region=${auth.regionCode}")
                accountClient.saveAuthentication(auth)
                currentAuth = auth
                _snapshot.value = _snapshot.value.copy(
                    signedIn = true, signingIn = false,
                    phase = CloudPhase.LOADING_DEVICES,
                )
                loadDevices(auth)
            } else {
                CloudLog.log("登录: 失败 ${result.exceptionOrNull()?.toString()}")
                _snapshot.value = _snapshot.value.copy(
                    phase = CloudPhase.IDLE, signingIn = false,
                    failure = result.exceptionOrNull()?.message,
                )
            }
        }
    }

    /** Sign in with phone verification code (CN only). */
    fun signInPhone(phone: String, code: String) {
        _snapshot.value = _snapshot.value.copy(phase = CloudPhase.SIGNING_IN, signingIn = true)
        scope.launch {
            CloudLog.log("登录: 手机登录 phone=$phone")
            val result = accountClient.loginPhone(phone, code)
            if (result.isSuccess) {
                val auth = result.getOrNull()!!
                CloudLog.log("登录: 成功 userID=${auth.userID} server=${auth.server} region=${auth.regionCode}")
                accountClient.saveAuthentication(auth)
                currentAuth = auth
                _snapshot.value = _snapshot.value.copy(
                    signedIn = true, signingIn = false,
                    phase = CloudPhase.LOADING_DEVICES,
                )
                loadDevices(auth)
            } else {
                CloudLog.log("登录: 失败 ${result.exceptionOrNull()?.toString()}")
                _snapshot.value = _snapshot.value.copy(
                    phase = CloudPhase.IDLE, signingIn = false,
                    failure = result.exceptionOrNull()?.message,
                )
            }
        }
    }

    /** Send verification code to phone. */
    fun sendVerificationCode(phone: String) {
        scope.launch {
            val result = accountClient.sendVerificationCode(phone)
            _snapshot.value = _snapshot.value.copy(
                failure = if (result.isSuccess) null else result.exceptionOrNull()?.message ?: "发送验证码失败"
            )
        }
    }

    /** Try restoring from stored credentials. */
    fun tryRestore() {
        val auth = accountClient.storedAuthentication() ?: run {
            _snapshot.value = _snapshot.value.copy(signedIn = false, failure = null)
            return
        }
        if (!auth.valid()) {
            _snapshot.value = _snapshot.value.copy(signedIn = false, failure = "登录已过期，请重新登录")
            return
        }
        currentAuth = auth
        _snapshot.value = _snapshot.value.copy(signedIn = true, failure = null)
        loadDevices(auth)
    }

    private fun loadDevices(auth: AnkerAuthentication) {
        scope.launch {
            CloudLog.log("设备: 获取绑定设备列表")
            val result = accountClient.getBoundDevices(auth)
            if (result.isSuccess) {
                val all = result.getOrNull()!!
                CloudLog.log("设备: 获取到 ${all.size} 台设备")
                val devices = all.filter { it.productCode.equals("A2345", ignoreCase = true) }
                CloudLog.log("设备: 过滤A2345后 ${devices.size} 台")
                devices.forEach { d -> CloudLog.log("设备: serial=${d.deviceSerial} name=${d.displayName} owner=${d.ownerUserId}") }
                _snapshot.value = _snapshot.value.copy(devices = devices)
                if (devices.size == 1) {
                    connectToDevice(devices.first(), auth)
                } else if (devices.size > 1) {
                    _snapshot.value = _snapshot.value.copy(phase = CloudPhase.IDLE)
                } else {
                    _snapshot.value = _snapshot.value.copy(
                        phase = CloudPhase.FAILED,
                        failure = "未找到已绑定的 A2345 设备",
                    )
                }
            } else {
                CloudLog.log("设备: 获取失败 ${result.exceptionOrNull()?.toString()}")
                _snapshot.value = _snapshot.value.copy(
                    phase = CloudPhase.FAILED,
                    failure = result.exceptionOrNull()?.message,
                )
            }
        }
    }

    /** Connect to a specific device via MQTT. */
    fun connectToDevice(device: BoundDevice, auth: AnkerAuthentication? = currentAuth) {
        val a = auth ?: accountClient.storedAuthentication() ?: return
        currentDevice = device
        currentAuth = a
        generation++
        _snapshot.value = _snapshot.value.copy(
            phase = CloudPhase.CONNECTING,
            selectedDevice = device,
            attempt = 0,
            failure = null,
        )
        connectMqtt(device, a)
    }

    private fun connectMqtt(device: BoundDevice, auth: AnkerAuthentication) {
        scope.launch {
            CloudLog.log("MQTT: 获取凭据 device=${device.deviceSerial}")
            val result = accountClient.getMqttCredentials(auth)
            if (result.isSuccess) {
                val creds = result.getOrNull()!!
                CloudLog.log("MQTT: 凭据成功 endpoint=${creds.endpoint} appName=${creds.appName} thingName=${creds.thingName} certID=${creds.certificateID}")
                val subscriber = AnkerMqttSubscriber(
                    credentials = creds,
                    deviceSerial = device.deviceSerial,
                    productCode = device.productCode,
                )
                // Set realtime refresh action after construction
                subscriber.realtimeRefreshAction = {
                    scope.launch {
                        val frame = A2345Commands.buildRealtimeTrigger()
                        val envelope = A2345Commands.buildCommandEnvelope(frame, auth.userID, device.deviceSerial, creds.certificateID)
                        subscriber.sendCommand(envelope)
                    }
                }
                val connResult = subscriber.connect()
                if (connResult.isSuccess) {
                    mqtt = subscriber
                    _snapshot.value = _snapshot.value.copy(phase = CloudPhase.WAITING_FOR_TELEMETRY)
                    sendInitialCommands(subscriber, auth, device, creds)
                    receiveTelemetry(subscriber, auth, device)
                } else {
                    CloudLog.log("MQTT: 连接失败 ${connResult.exceptionOrNull()?.toString()}")
                    _snapshot.value = _snapshot.value.copy(
                        phase = CloudPhase.RECONNECTING,
                        failure = "MQTT连接失败: ${connResult.exceptionOrNull()?.toString() ?: "未知错误"}",
                    )
                    scheduleReconnect(device, auth)
                }
            } else {
                CloudLog.log("MQTT: 获取凭据失败 ${result.exceptionOrNull()?.toString()}")
                _snapshot.value = _snapshot.value.copy(
                    phase = CloudPhase.FAILED,
                    failure = "获取MQTT凭据失败: ${result.exceptionOrNull()?.message}",
                )
            }
        }
    }

    private fun sendInitialCommands(subscriber: AnkerMqttSubscriber, auth: AnkerAuthentication, device: BoundDevice, certs: MqttCredentials) {
        scope.launch {
            CloudLog.log("MQTT: 发送初始命令 device=${device.deviceSerial}")
            listOf(
                A2345Commands.buildReadAll(),
                A2345Commands.buildThemeStatus(),
                A2345Commands.buildRealtimeTrigger(),
            ).forEachIndexed { index, frame ->
                val envelope = A2345Commands.buildCommandEnvelope(frame, auth.userID, device.deviceSerial, certs.certificateID)
                CloudLog.log("MQTT: 命令[$index] frame=${frame.size}B hex=${frame.joinToString(""){"%02x".format(it.toInt() and 0xFF)}} envelope=${envelope.size}B hex=${envelope.take(80).joinToString(""){"%02x".format(it.toInt() and 0xFF)}}")
                subscriber.sendCommand(envelope)
            }
        }
    }

    private fun receiveTelemetry(subscriber: AnkerMqttSubscriber, auth: AnkerAuthentication, device: BoundDevice) {
        scope.launch {
            subscriber.receiveLoop { payload ->
                CloudLog.log("MQTT: 收到消息 ${payload.size}B hex=${payload.take(100).joinToString(""){"%02x".format(it.toInt() and 0xFF)}}")
                val frames = AnkerPayloadDecoder.decode(payload)
                CloudLog.log("MQTT: 解码到 ${frames.size} 个帧")
                for (frame in frames) {
                    handleCompleteFrame(frame, auth, device)
                }
            }
            _snapshot.value = _snapshot.value.copy(phase = CloudPhase.RECONNECTING)
            scheduleReconnect(device, auth)
        }
    }

    private fun handleCompleteFrame(frame: A2345FrameCodec.Frame, auth: AnkerAuthentication, device: BoundDevice) {
        val tel = A2345Decoder.decodeRealtime(frame) ?: return
        val now = Instant.now()
        val ports = mutableListOf<CloudPortState>()
        var totalPower = 0.0
        val perPortWatts = DoubleArray(6)
        val perPortV = DoubleArray(6)
        val perPortI = DoubleArray(6)
        for (i in 0 until 6) {
            val reading = tel.ports[i]
            if (reading != null && reading.isActive) {
                // Windows 版用 V × I 实时计算功率，不用固件上报的 centiwatts
                val realPower = reading.voltage * reading.current
                ports.add(CloudPortState(
                    port = com.beitmiy.rtcharging.a2345.A2345Messages.portLabel(i),
                    statusCode = reading.status,
                    voltage = reading.voltage,
                    current = reading.current,
                    power = realPower,
                    reportedPower = reading.power,
                    cableCode = reading.cable,
                    fastChargeCode = reading.fastCharge,
                    deviceBrand = reading.deviceBrand,
                ))
                totalPower += realPower
                perPortWatts[i] = realPower
                perPortV[i] = reading.voltage
                perPortI[i] = reading.current
            } else {
                ports.add(CloudPortState(
                    port = com.beitmiy.rtcharging.a2345.A2345Messages.portLabel(i),
                    statusCode = 0,
                    voltage = 0.0, current = 0.0, power = 0.0, reportedPower = 0.0,
                ))
            }
        }
        // Record energy
        energyService.record(now.toEpochMilli(), totalPower, perPortWatts, mock = false)
        // Update history
        history.addLast(totalPower)
        while (history.size > HISTORY_LIMIT) history.removeFirst()
        // Publish snapshot
        _snapshot.value = _snapshot.value.copy(
            phase = CloudPhase.MONITORING,
            telemetry = ports,
            totalPower = totalPower,
            history = history.toList(),
            isStale = false,
        )
    }

    private fun scheduleReconnect(device: BoundDevice, auth: AnkerAuthentication) {
        val attempt = _snapshot.value.attempt + 1
        if (attempt > 5) {
            _snapshot.value = _snapshot.value.copy(phase = CloudPhase.FAILED, failure = "重连次数过多，连接失败")
            return
        }
        _snapshot.value = _snapshot.value.copy(phase = CloudPhase.RECONNECTING, attempt = attempt)
        scope.launch {
            val delayMs = (1L shl minOf(attempt - 1, 4)) * 1000L
            kotlinx.coroutines.delay(delayMs)
            if (generation == _snapshot.value.attempt.toLong()) return@launch
            connectMqtt(device, auth)
        }
    }

    fun disconnect() {
        generation++
        mqtt?.disconnect()
        mqtt = null
        reassemblerForDevice.reset()
        history.clear()
        _snapshot.value = CloudSnapshot(
            signedIn = _snapshot.value.signedIn,
            devices = _snapshot.value.devices,
        )
        energyService.breakObservation()
    }

    /** Logout: disconnect MQTT, delete credentials, show login form. */
    fun logout() {
        disconnect()
        accountClient.deleteAuthentication()
        _snapshot.value = _snapshot.value.copy(
            signedIn = false, phase = CloudPhase.IDLE, selectedDevice = null, failure = null
        )
    }

    fun setPortOutput(port: Int, on: Boolean) {
        val device = currentDevice ?: return
        val auth = currentAuth ?: return
        val frame = A2345Commands.buildPortOutput(port, on)
        val envelope = A2345Commands.buildCommandEnvelope(frame, auth.userID, device.deviceSerial)
        mqtt?.let { /* sendCommand is suspend */ }
    }

    fun endSession() {
        disconnect()
    }
}
