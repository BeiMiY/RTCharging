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

/** 云端功率历史点：时间戳 + 总功率（V×I）+ 六口电压/电流，用于图表 X 轴真实时间定位与分口曲线。 */
data class CloudHistoryPoint(
    val t: Long,
    val total: Double,
    val perPortV: DoubleArray = DoubleArray(6),
    val perPortI: DoubleArray = DoubleArray(6),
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
    val history: List<CloudHistoryPoint> = emptyList(),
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
    private val history = ArrayDeque<CloudHistoryPoint>()
    private val HISTORY_LIMIT = 600

    companion object {
        /** 图表历史窗口：与 Windows 版一致，保留最近十分钟数据。 */
        private const val HISTORY_WINDOW_MS = 10L * 60 * 1000
    }

    private var reassemblerForDevice = A2345Reassembler()

    /** 最近一次收到 MQTT 消息的时间戳，用于前台恢复时判断连接是否已死。 */
    @Volatile private var lastMessageAtMs: Long = 0L

    /** 前台恢复重连冷却，防止反复 onResume 触发重连风暴。 */
    @Volatile private var lastForegroundAtMs: Long = 0L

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
            try {
                CloudLog.log("MQTT: 获取凭据 device=${device.deviceSerial}")
                val result = accountClient.getMqttCredentials(auth)
                if (result.isSuccess) {
                    val creds = result.getOrNull()!!
                    CloudLog.log("MQTT: 凭据成功 endpoint=${creds.endpoint} appName=${creds.appName} thingName=${creds.thingName} certID=${creds.certificateID}")
                    // 断开旧连接，避免重连时 socket 泄漏、多路 receiveLoop 并发
                    try { mqtt?.disconnect() } catch (_: Exception) {}
                    mqtt = null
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
                    lastMessageAtMs = System.currentTimeMillis()
                    // 注意：不在此处清零 attempt——若连上后立即被服务端踢掉，
                    // 清零会导致“连上-断开-重连”无限循环；改在收到遥测时清零。
                    _snapshot.value = _snapshot.value.copy(phase = CloudPhase.WAITING_FOR_TELEMETRY, failure = null)
                    sendInitialCommands(subscriber, auth, device, creds)
                    receiveTelemetry(subscriber, auth, device, generation)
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
                // 网络抖动/后台恢复时凭据接口可能瞬时失败，走重试而不是直接置失败
                _snapshot.value = _snapshot.value.copy(
                    phase = CloudPhase.RECONNECTING,
                    failure = "获取MQTT凭据失败: ${result.exceptionOrNull()?.message}",
                )
                scheduleReconnect(device, auth)
            }
            } catch (e: Exception) {
                CloudLog.log("MQTT: 连接流程异常 ${e.javaClass.name}: ${e.message}")
                try { mqtt?.disconnect() } catch (_: Exception) {}
                mqtt = null
                _snapshot.value = _snapshot.value.copy(
                    phase = CloudPhase.RECONNECTING,
                    failure = "MQTT异常: ${e.message}",
                )
                scheduleReconnect(device, auth)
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

    private fun receiveTelemetry(subscriber: AnkerMqttSubscriber, auth: AnkerAuthentication, device: BoundDevice, generationAtStart: Long) {
        scope.launch {
            subscriber.receiveLoop { payload ->
                lastMessageAtMs = System.currentTimeMillis()
                CloudLog.log("MQTT: 收到消息 ${payload.size}B hex=${payload.take(100).joinToString(""){"%02x".format(it.toInt() and 0xFF)}}")
                val frames = AnkerPayloadDecoder.decode(payload)
                CloudLog.log("MQTT: 解码到 ${frames.size} 个帧")
                for (frame in frames) {
                    handleCompleteFrame(frame, auth, device)
                }
            }
            // receiveLoop 结束：用户手动断开/被新连接取代时 generation 已变化，不再自动重连
            if (generation != generationAtStart) return@launch
            CloudLog.log("MQTT: 连接断开，进入自动重连")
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
        lastMessageAtMs = now.toEpochMilli()
        if (_snapshot.value.attempt != 0) {
            // 真正拿到遥测说明连接稳定可用，重试计数此时才清零
            _snapshot.value = _snapshot.value.copy(attempt = 0)
        }
        energyService.record(now.toEpochMilli(), totalPower, perPortWatts, mock = false)
        // Update history：仅保留最近十分钟（与 Windows 版口径一致）
        val nowMs = now.toEpochMilli()
        history.addLast(CloudHistoryPoint(nowMs, totalPower, perPortV.copyOf(), perPortI.copyOf()))
        val cutoff = nowMs - HISTORY_WINDOW_MS
        while (history.isNotEmpty() && history.first().t < cutoff) history.removeFirst()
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
        val generationAtSchedule = generation
        scope.launch {
            val delayMs = (1L shl minOf(attempt - 1, 4)) * 1000L
            kotlinx.coroutines.delay(delayMs)
            // 仅当期间没有手动操作/新连接（generation 变化）时才重连
            if (generation != generationAtSchedule) return@launch
            CloudLog.log("MQTT: 自动重连（第 $attempt 次）")
            connectMqtt(device, auth)
        }
    }

    /**
     * 应用回到前台时调用：后台期间系统冻结进程，MQTT 心跳断掉但本进程感知不到
     * （socket 半开）。此处检测连接是否已死，主动发起一次立即重连。
     */
    fun onAppForeground() {
        val device = currentDevice ?: return
        val auth = currentAuth ?: return
        if (!_snapshot.value.signedIn) return
        val phase = _snapshot.value.phase
        val now = System.currentTimeMillis()
        // 冷却：5 秒内只处理一次前台恢复，避免反复 onResume 连环重连
        if (now - lastForegroundAtMs < 5_000) return
        val socketDead = mqtt?.isConnected != true ||
            (lastMessageAtMs > 0 && now - lastMessageAtMs > 30_000)
        val needReconnect = phase == CloudPhase.RECONNECTING ||
            ((phase == CloudPhase.MONITORING || phase == CloudPhase.WAITING_FOR_TELEMETRY) && socketDead)
        if (needReconnect) {
            lastForegroundAtMs = now
            CloudLog.log("前台恢复: 云端连接疑似失效 phase=$phase，主动重连")
            generation++
            try { mqtt?.disconnect() } catch (_: Exception) {}
            mqtt = null
            _snapshot.value = _snapshot.value.copy(phase = CloudPhase.CONNECTING, attempt = 0, failure = null)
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
