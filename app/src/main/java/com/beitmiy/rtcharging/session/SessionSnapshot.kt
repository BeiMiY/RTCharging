package com.beitmiy.rtcharging.session

import com.beitmiy.rtcharging.ble.ChargerTelemetry
import java.time.Instant

/** Session lifecycle phase (mirrors the Windows phases). */
enum class Phase { IDLE, SCANNING, CONNECTING, HANDSHAKE, POLLING, RECONNECTING, FAILED }

/** One telemetry sample kept in the rolling live-trace buffer. */
data class HistorySample(
    val t: Long,
    val total: Double,
    val perPort: DoubleArray,
    val perPortVoltage: DoubleArray,
    val perPortCurrent: DoubleArray,
)

/** The page-facing copy of one decoded report. */
data class TelemetryState(
    val receivedAtMs: Long,
    val ports: List<PortState>,
    val settings: com.beitmiy.rtcharging.ble.DeviceSettings? = null,
)

data class PortState(
    val port: String,
    val statusCode: Int,
    val voltage: Double,
    val current: Double,
    val power: Double,
    val cableLabel: String? = null,
    val profileLabel: String? = null,
    val control: com.beitmiy.rtcharging.ble.PortControl? = null,
)

data class DeviceInfo(
    val id: String,
    val name: String,
    val address: String = "",
    val rssi: Int = 0,
    val connected: Boolean = false,
    val mock: Boolean = false,
    val productName: String? = null,
    val firmware: String? = null,
    val serial: String? = null,
    val mac: String? = null,
)

/** One immutable view of the session engine. */
data class SessionSnapshot(
    val phase: Phase = Phase.IDLE,
    val stage: String? = null,
    val attempt: Int = 0,
    val scanning: Boolean = false,
    val isStale: Boolean = false,
    val writesEnabled: Boolean = false,
    val lastError: String? = null,
    val warning: String? = null,
    val device: DeviceInfo? = null,
    val nearby: List<DeviceInfo> = emptyList(),
    val telemetry: TelemetryState? = null,
    val history: List<HistorySample> = emptyList(),
    val connectedAtMs: Long? = null,
)
