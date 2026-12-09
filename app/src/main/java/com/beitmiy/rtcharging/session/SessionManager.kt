package com.beitmiy.rtcharging.session

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import com.beitmiy.rtcharging.ble.A2687Crypto
import com.beitmiy.rtcharging.ble.A2687Frame
import com.beitmiy.rtcharging.ble.A2687Handshake
import com.beitmiy.rtcharging.ble.A2687Protocol
import com.beitmiy.rtcharging.ble.A2687Reassembler
import com.beitmiy.rtcharging.ble.ChargerTelemetry
import com.beitmiy.rtcharging.ble.HandshakeConfig
import com.beitmiy.rtcharging.ble.Payload
import com.beitmiy.rtcharging.ble.Tlv
import com.beitmiy.rtcharging.demo.DemoSimulator
import com.beitmiy.rtcharging.energy.EnergyService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.UUID

/**
 * The session engine: BLE scan, handshake ladder, polling and the snapshot
 * the pages render. Demo mode swaps the transport for the simulator.
 *
 * Ported from charker/internal/app (session.go, service_session.go) and
 * charker/internal/session (manager.go) — the Windows engine's shape, on
 * Android's GATT callbacks.
 */
@SuppressLint("MissingPermission")
class SessionManager(
    private val context: Context,
    private val energyServiceParam: EnergyService,
    private val demo: Boolean = false,
    private val demoSimulator: DemoSimulator = DemoSimulator(),
    private val pollSeconds: Int = 6,
    private val writesEnabled: Boolean = false,
) {
    private val adapter: BluetoothAdapter? = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    private val _snapshot = MutableStateFlow(SessionSnapshot())
    val snapshot: StateFlow<SessionSnapshot> = _snapshot.asStateFlow()

    private var handshake: A2687Handshake? = null
    private var gatt: BluetoothGatt? = null
    private var writeCharacteristic: BluetoothGattCharacteristic? = null
    private var reassembler = A2687Reassembler()
    private var pollJob: Job? = null
    private var scope = CoroutineScope(Dispatchers.Main)

    /** 连接计时与自愈控制（防御后台恢复后的重连死循环）。 */
    private var connectStartedAtMs = 0L
    private var autoRetryCount = 0
    private var lastAutoReconnectAtMs = 0L

    private val history = ArrayDeque<HistorySample>()
    private val HISTORY_LIMIT = 600

    companion object {
        /** 图表历史窗口：与 Windows 版一致，保留最近十分钟数据。 */
        private const val HISTORY_WINDOW_MS = 10L * 60 * 1000
    }

    /** 最近一次收到遥测的时间戳，用于检测连接静默失效（后台冻结后 socket 半开）。 */
    private var lastTelemetryAtMs: Long = 0L

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            mainHandler.post {
                // 只处理当前 gatt 的回调；旧连接的迟到回调直接丢弃
                if (g !== gatt) {
                    try { g.close() } catch (_: Exception) {}
                    return@post
                }
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        _snapshot.value = _snapshot.value.copy(phase = Phase.HANDSHAKE, stage = "discoveringServices")
                        g.discoverServices()
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        stopPolling()
                        handshakeTimeout.removeCallbacksAndMessages(null)
                        handshake = null
                        try { g.close() } catch (_: Exception) {}
                        gatt = null
                        val wasActive = _snapshot.value.phase == Phase.POLLING ||
                            _snapshot.value.phase == Phase.CONNECTING ||
                            _snapshot.value.phase == Phase.HANDSHAKE
                        _snapshot.value = _snapshot.value.copy(
                            phase = Phase.IDLE,
                            device = _snapshot.value.device?.copy(connected = false),
                            stage = null,
                            lastError = if (_snapshot.value.phase == Phase.POLLING) "连接已断开" else "连接中断（status=$status）",
                        )
                        // 自愈：仍选中了设备且失败次数未超限时，延时重试一次；超限则保持 IDLE 供手动重连
                        if (wasActive && _snapshot.value.device != null && autoRetryCount < 2) {
                            autoRetryCount++
                            lastAutoReconnectAtMs = System.currentTimeMillis()
                            mainHandler.postDelayed({ autoReconnect() }, 1500)
                        }
                    }
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            mainHandler.post {
                if (g !== gatt) return@post
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    _snapshot.value = _snapshot.value.copy(phase = Phase.FAILED, lastError = "服务发现失败")
                    g.close()
                    return@post
                }
                val service = g.services.find { it.uuid == UUID.fromString(A2687Protocol.PRIMARY_SERVICE) }
                val write = service?.getCharacteristic(UUID.fromString(A2687Protocol.WRITE_CHARACTERISTIC))
                val notify = service?.getCharacteristic(UUID.fromString(A2687Protocol.NOTIFY_CHARACTERISTIC))
                if (write == null || notify == null) {
                    _snapshot.value = _snapshot.value.copy(phase = Phase.FAILED, lastError = "未找到 A2687 服务")
                    g.close()
                    return@post
                }
                writeCharacteristic = write
                g.setCharacteristicNotification(notify, true)
                val descriptor = notify.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"))
                if (descriptor != null) {
                    descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    g.writeDescriptor(descriptor)
                }
                _snapshot.value = _snapshot.value.copy(stage = "startingHandshake")
                startHandshake(g)
            }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (g !== gatt) return
            val data = characteristic.value ?: return
            mainHandler.post { handleNotification(data) }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            mainHandler.post {
                if (g !== gatt) return@post
                // 服务发现路径已启动过握手时不再重复启动（重复启动会重置握手状态导致卡死）
                if (_snapshot.value.stage == "startingHandshake" && status == BluetoothGatt.GATT_SUCCESS && handshake == null) {
                    startHandshake(g)
                }
            }
        }
    }

    // ---- Scanning ----

    @SuppressLint("MissingPermission")
    fun scan() {
        if (demo) {
            _snapshot.value = _snapshot.value.copy(
                phase = Phase.SCANNING,
                scanning = true,
                nearby = listOf(
                    DeviceInfo("demo-1", "Charker 演示充电器 A2687", mock = true),
                    DeviceInfo("demo-2", "Charker 演示充电器 A2345", mock = true),
                ),
            )
            mainHandler.postDelayed({
                _snapshot.value = _snapshot.value.copy(phase = Phase.IDLE, scanning = false)
            }, 6000)
            return
        }
        val a = adapter ?: run {
            _snapshot.value = _snapshot.value.copy(phase = Phase.FAILED, lastError = "蓝牙不可用")
            return
        }
        if (!a.isEnabled) {
            _snapshot.value = _snapshot.value.copy(phase = Phase.FAILED, lastError = "蓝牙未开启")
            return
        }
        _snapshot.value = _snapshot.value.copy(phase = Phase.SCANNING, scanning = true, nearby = emptyList())
        val filter = android.bluetooth.le.ScanFilter.Builder()
            .setServiceUuid(android.os.ParcelUuid(UUID.fromString(A2687Protocol.ADVERTISED_SERVICE)))
            .build()
        val settings = android.bluetooth.le.ScanSettings.Builder()
            .setScanMode(android.bluetooth.le.ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        a.bluetoothLeScanner.apply {
            scanCallback?.let { stopScan(it) }
            val callback = object : android.bluetooth.le.ScanCallback() {
                override fun onScanResult(callbackType: Int, result: android.bluetooth.le.ScanResult) {
                    mainHandler.post {
                        val device = DeviceInfo(
                            id = result.device.address,
                            name = result.device.name ?: "未知充电器",
                            address = result.device.address,
                            rssi = result.rssi,
                            mock = false,
                        )
                        val nearby = _snapshot.value.nearby.toMutableList()
                        if (nearby.none { it.id == device.id }) {
                            nearby.add(device)
                            _snapshot.value = _snapshot.value.copy(nearby = nearby)
                        }
                    }
                }
            }
            scanCallback = callback
            startScan(listOf(filter), settings, callback)
            mainHandler.postDelayed({
                stopScan(callback)
                _snapshot.value = _snapshot.value.copy(phase = Phase.IDLE, scanning = false)
            }, 8000)
        }
    }

    private var scanCallback: android.bluetooth.le.ScanCallback? = null

    // ---- Connecting ----

    @SuppressLint("MissingPermission")
    fun connect(device: DeviceInfo, automatic: Boolean = false) {
        stopPolling()
        if (!automatic) autoRetryCount = 0
        if (demo || device.mock) {
            startDemoSession(device)
            return
        }
        val a = adapter ?: run {
            _snapshot.value = _snapshot.value.copy(phase = Phase.FAILED, lastError = "蓝牙不可用")
            return
        }
        val bleDevice = a.getRemoteDevice(device.address)
        _snapshot.value = _snapshot.value.copy(
            phase = Phase.CONNECTING,
            device = device.copy(connected = false),
            lastError = null,
        )
        connectStartedAtMs = System.currentTimeMillis()
        val g = bleDevice.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        gatt = g
        if (g != null) {
            // 连接超时兑底：GATT 133 等静默失败时不会再有回调，避免永远停在 CONNECTING
            mainHandler.postDelayed({
                if (gatt === g && (_snapshot.value.phase == Phase.CONNECTING || _snapshot.value.phase == Phase.HANDSHAKE)) {
                    if (System.currentTimeMillis() - connectStartedAtMs >= 15_000) {
                        try { g.disconnect(); g.close() } catch (_: Exception) {}
                        if (gatt === g) gatt = null
                        stopPolling()
                        handshakeTimeout.removeCallbacksAndMessages(null)
                        handshake = null
                        _snapshot.value = _snapshot.value.copy(phase = Phase.IDLE, stage = null, lastError = "连接超时（设备无响应）")
                        if (_snapshot.value.device != null && autoRetryCount < 2) {
                            autoRetryCount++
                            lastAutoReconnectAtMs = System.currentTimeMillis()
                            mainHandler.postDelayed({ autoReconnect() }, 1500)
                        }
                    }
                }
            }, 15_000)
        }
    }

    /** 仅用于自动重连（携带冷却，防止连环触发）。 */
    private fun autoReconnect() {
        if (System.currentTimeMillis() - lastAutoReconnectAtMs < 1200) return
        val device = _snapshot.value.device ?: return
        if (_snapshot.value.phase != Phase.IDLE) return
        lastAutoReconnectAtMs = System.currentTimeMillis()
        connect(device, automatic = true)
    }

    private fun startDemoSession(device: DeviceInfo) {
        _snapshot.value = _snapshot.value.copy(
            phase = Phase.POLLING,
            device = device.copy(connected = true, mock = true),
            connectedAtMs = Instant.now().toEpochMilli(),
            stage = null,
        )
        startDemoPolling()
    }

    private var demoTick = 0L

    private fun startDemoPolling() {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive) {
                if (_snapshot.value.phase != Phase.POLLING) return@launch
                val tel = demoSimulator.telemetry()
                applyTelemetry(tel, mock = true)
                delay(pollSeconds * 1000L)
            }
        }
    }

    private fun startHandshake(g: BluetoothGatt) {
        handshakeTimeout.removeCallbacksAndMessages(null)
        val clientId = java.util.UUID.randomUUID().toString().replace("-", "")
        handshake = A2687Handshake(HandshakeConfig(clientId = clientId))
        drainHandshakeQueue(g)
    }

    private val handshakeTimeout = android.os.Handler(android.os.Looper.getMainLooper())

    private fun drainHandshakeQueue(g: BluetoothGatt) {
        if (g !== gatt) return
        val h = handshake ?: return
        var frame = h.nextFrame()
        var guard = 0
        while (frame != null && guard++ < 16) {
            writeFrame(g, frame)
            frame = h.nextFrame()
        }
        if (frame == null && !h.isDone) {
            _snapshot.value = _snapshot.value.copy(stage = h.currentStage.name.lowercase())
            // Retry nudge after a short wait for the device's response.
            handshakeTimeout.postDelayed({ drainHandshakeQueue(g) }, 1500)
        } else if (h.isDone) {
            _snapshot.value = _snapshot.value.copy(stage = null)
            startPolling(g)
        }
    }

    private fun writeFrame(g: BluetoothGatt, frame: ByteArray) {
        val characteristic = writeCharacteristic ?: return
        characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        characteristic.value = frame
        g.writeCharacteristic(characteristic)
    }

    private fun handleNotification(data: ByteArray) {
        val frames = reassembler.append(data)
        if (frames.isEmpty()) return
        val h = handshake
        val phase = _snapshot.value.phase
        if (phase == Phase.HANDSHAKE && h != null) {
            for (f in frames) {
                h.handleResponseFrame(f)
            }
            drainHandshakeQueue(gatt ?: return)
            return
        }
        if (phase == Phase.POLLING) {
            for (f in frames) {
                if (f.opcode == A2687Protocol.OPCODE_REALTIME_REPORT) {
                    var payload = f.payload
                    if (f.isEncrypted) {
                        val keys = h?.keys
                        payload = keys?.let { A2687Crypto.open(f.payload, it) } ?: payload
                    }
                    val parsed = Payload.parse(payload) ?: continue
                    val tel = ChargerTelemetry.decode(parsed, f.opcode, Instant.now().toEpochMilli())
                    applyTelemetry(tel, mock = false)
                }
            }
        }
    }

    private fun applyTelemetry(tel: ChargerTelemetry, mock: Boolean) {
        lastTelemetryAtMs = System.currentTimeMillis()
        autoRetryCount = 0
        if (!tel.hasPortData) return
        val ports = tel.ports.map { p ->
            PortState(
                port = "C${p.port + 1}",
                statusCode = p.statusCode,
                voltage = p.voltage,
                current = p.current,
                power = p.power,
                cableLabel = p.cableLabel,
                profileLabel = p.profileLabel,
                control = p.control,
            )
        }
        val perPortWatts = DoubleArray(6)
        val perPortV = DoubleArray(6)
        val perPortI = DoubleArray(6)
        for (p in tel.ports) {
            perPortWatts[p.port] = p.power
            perPortV[p.port] = p.voltage
            perPortI[p.port] = p.current
        }
        val total = tel.totalPower
        val atMs = tel.receivedAtMs

        energyServiceParam.record(atMs, total, perPortWatts, mock)

        val sample = HistorySample(
            t = atMs,
            total = total,
            perPort = perPortWatts,
            perPortVoltage = perPortV,
            perPortCurrent = perPortI,
        )
        history.addLast(sample)
        // 仅保留最近十分钟（与 Windows 版口径一致）
        val cutoff = atMs - HISTORY_WINDOW_MS
        while (history.isNotEmpty() && history.first().t < cutoff) history.removeFirst()
        while (history.size > HISTORY_LIMIT) history.removeFirst()

        val telemetryState = TelemetryState(
            receivedAtMs = atMs,
            ports = ports,
            settings = tel.settings,
        )
        _snapshot.value = _snapshot.value.copy(
            telemetry = telemetryState,
            history = history.toList(),
            isStale = false,
        )
    }

    private fun startPolling(g: BluetoothGatt) {
        _snapshot.value = _snapshot.value.copy(phase = Phase.POLLING, stage = null)
        lastTelemetryAtMs = System.currentTimeMillis()
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive) {
                if (_snapshot.value.phase != Phase.POLLING) return@launch
                // Re-arm the realtime stream; the device only streams on trigger.
                val keys = handshake?.keys
                if (keys != null) {
                    val trigger = com.beitmiy.rtcharging.ble.A2687Commands.sessionCommand(
                        keys, A2687Protocol.OPCODE_REALTIME_TRIGGER, emptyList(),
                    )
                    writeFrame(g, trigger)
                }
                delay(pollSeconds * 1000L)
                // 看门狗：长时间收不到遥测说明连接已静默失效（如后台冻结后 socket 半开）
                if (System.currentTimeMillis() - lastTelemetryAtMs > 45_000) {
                    mainHandler.post {
                        if (autoRetryCount < 2) {
                            autoRetryCount++
                            reconnect()
                        } else {
                            // 超限：停下自动重连，回到 IDLE 供用户手动重连，避免无限循环
                            disconnect()
                            _snapshot.value = _snapshot.value.copy(lastError = "连接已失效，请重新连接")
                        }
                    }
                    return@launch
                }
            }
        }
    }

    private fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    fun disconnect() {
        stopPolling()
        handshakeTimeout.removeCallbacksAndMessages(null)
        handshake = null
        reassembler.reset()
        history.clear()
        try {
            gatt?.disconnect()
            gatt?.close()
        } catch (e: Exception) {
            // ignore
        }
        gatt = null
        energyServiceParam.breakObservation()
        _snapshot.value = _snapshot.value.copy(
            phase = Phase.IDLE,
            device = _snapshot.value.device?.copy(connected = false),
            telemetry = null,
            history = emptyList(),
            lastError = null,
        )
    }

    fun reconnect() {
        val device = _snapshot.value.device ?: return
        val now = System.currentTimeMillis()
        // 冷却：连接/握手进行中且在 6 秒内刚发起过重连时忽略，避免反复 onResume 连环杀死进行中的连接
        if (now - lastAutoReconnectAtMs < 6_000 &&
            (_snapshot.value.phase == Phase.CONNECTING || _snapshot.value.phase == Phase.HANDSHAKE)) return
        lastAutoReconnectAtMs = now
        disconnect()
        connect(device)
    }

    fun isActive(): Boolean = _snapshot.value.phase == Phase.POLLING

    /**
     * 应用回到前台时调用：后台期间系统可能冻结进程导致 GATT 回调丢失或连接静默断开。
     * 连接/握手卡住，或轮询态长时间无遥测时，主动重连一次。
     */
    fun onAppForeground() {
        if (demo) return
        val device = _snapshot.value.device ?: return
        when (_snapshot.value.phase) {
            Phase.CONNECTING, Phase.HANDSHAKE, Phase.RECONNECTING -> {
                // 仅在连接明显卡死（超过 12 秒无任何进展）时才打断，否则让它自然完成
                if (System.currentTimeMillis() - connectStartedAtMs > 12_000) {
                    mainHandler.post { reconnect() }
                }
            }
            Phase.POLLING -> {
                if (System.currentTimeMillis() - lastTelemetryAtMs > 45_000) {
                    mainHandler.post { reconnect() }
                }
            }
            else -> Unit
        }
    }

    val energyService: EnergyService get() = energyServiceParam
}
