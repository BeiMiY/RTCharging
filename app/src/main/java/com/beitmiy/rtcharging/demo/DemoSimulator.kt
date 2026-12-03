package com.beitmiy.rtcharging.demo

import com.beitmiy.rtcharging.ble.ChargerTelemetry
import com.beitmiy.rtcharging.ble.DeviceSettings
import com.beitmiy.rtcharging.ble.PortControl
import com.beitmiy.rtcharging.ble.PortTelemetry
import java.time.Instant
import kotlin.math.PI
import kotlin.math.sin

/**
 * The simulated charger of demo mode: generates plausible per-port
 * voltage/current samples on the poll schedule, with a slow wave so the
 * live power trace moves like a real session. Never touches BLE.
 */
class DemoSimulator(private val pollSeconds: Int = 6) {

    private var startedAt = Instant.now()
    private var tick = 0L

    /** One simulated realtime report, shaped like an A2687 0x0300 decode. */
    fun telemetry(now: Instant = Instant.now()): ChargerTelemetry {
        val elapsedSeconds = now.epochSecond - startedAt.epochSecond
        tick++
        val ports = (0..2).map { index ->
            val wave = sin((elapsedSeconds.toDouble() / 37 + index * 2.1)) * 0.5 + 0.5
            val baseV = 19.0 + index * 0.35
            val baseA = 1.6 + index * 0.45
            val on = (tick % 40L) != 0L || index == 0 // C2/C3 occasionally idle
            PortTelemetry(
                port = index,
                statusCode = if (on) 1 else 0,
                voltage = if (on) (baseV + wave * 1.2) else 0.0,
                current = if (on) (baseA + wave * 1.8) else 0.0,
                power = if (on) (baseV + wave * 1.2) * (baseA + wave * 1.8) else 0.0,
                cableCode = if (on) 2 else null,
                profileCode = if (on) 1 else null,
                control = if (on) PortControl(1, 0, 300, 300, 2, 1) else null,
            )
        }
        return ChargerTelemetry(
            ports = ports,
            receivedAtMs = now.toEpochMilli(),
            sourceOpcode = 0x0300,
            settings = DeviceSettings(screenTimeout = 2, screenBrightness = 80, chargingMode = 0),
        )
    }
}
