package com.beitmiy.rtcharging.ble

/**
 * Per-port live telemetry decoding: the seven-byte live struct (status, mV,
 * mA, cW), the cable/profile control struct, the B4 USB-identity block and the
 * handshake-time settings snapshot.
 *
 * Ported from charker/internal/a2687 (telemetry.go).
 */

/** One port's decoded live state. */
data class PortTelemetry(
    val port: Int,
    val statusCode: Int,
    val voltage: Double,
    val current: Double,
    val power: Double,
    val cableCode: Int? = null,
    val profileCode: Int? = null,
    val control: PortControl? = null,
    val vendorId: Int? = null,
    val productId: Int? = null,
) {
    val isOn: Boolean get() = statusCode != 0
    val isDelivering: Boolean get() = isOn && current > 0.02 && voltage > 3.0
    val hasReadings: Boolean get() = isOn && (voltage > 0 || current > 0)
    val cableLabel: String? get() = cableCode?.let { A2687Protocol.cableLabel(it) }
    val profileLabel: String? get() = profileCode?.let { A2687Protocol.profileLabel(it) }
}

/** The per-port control struct (bytes 0..9 inferred, 10 cable, 11 profile). */
data class PortControl(
    val switchStatus: Int,
    val countdownTaskStatus: Int,
    val countdownTotal: Long,
    val countdownRemaining: Long,
    val cableCode: Int,
    val profileCode: Int,
) {
    /** A countdown the official app would show; only trusted while running. */
    fun runningCountdown(): Triple<Long, Long, Boolean>? {
        if (countdownTaskStatus != 1 || countdownRemaining == 0L) return null
        if (countdownRemaining > countdownTotal || countdownTotal > 86400L) return null
        return Triple(countdownTotal, countdownRemaining, true)
    }
}

/** The charger's own settings as they stood at handshake time. */
data class DeviceSettings(
    val screenTimeout: Int? = null,
    val screenBrightness: Int? = null,
    val chargingMode: Int? = null,
    val screenOrientation: Int? = null,
    val gyroscopeEnabled: Boolean? = null,
)

/** One immutable telemetry snapshot. */
data class ChargerTelemetry(
    val ports: List<PortTelemetry>,
    val receivedAtMs: Long,
    val sourceOpcode: Int,
    val settings: DeviceSettings? = null,
) {
    val hasPortData: Boolean get() = ports.isNotEmpty()

    /** Sum of the power of on ports (the device exposes no trustworthy total). */
    val totalPower: Double get() = ports.filter { it.isOn }.sumOf { it.power }

    val activePortCount: Int get() = ports.count { it.isDelivering }

    fun port(index: Int): PortTelemetry? = ports.getOrNull(index)

    companion object {
        private val PORT_FIELDS = listOf(A2687Protocol.FIELD_A5, A2687Protocol.FIELD_A6, A2687Protocol.FIELD_A7)
        private val CABLE_FIELDS = listOf(A2687Protocol.FIELD_AC, A2687Protocol.FIELD_AD, A2687Protocol.FIELD_AE)

        fun decode(payload: Payload, opcode: Int, nowMs: Long): ChargerTelemetry {
            val devices = decodeConnectedDevices(payload)
            val ports = mutableListOf<PortTelemetry>()
            for (index in 0..2) {
                val value = payload.typed(PORT_FIELDS[index])
                val telemetry = decodePort(index, value) ?: continue
                var final = telemetry
                payload.typed(CABLE_FIELDS[index])?.let { controlValue ->
                    if (controlValue is TypedValue.Bytes) {
                        parsePortControl(controlValue.data)?.let { control ->
                            final = telemetry.copy(
                                cableCode = control.cableCode,
                                profileCode = control.profileCode.takeIf { telemetry.isDelivering },
                                control = control,
                            )
                        }
                    }
                }
                devices?.get(index)?.let { d ->
                    final = final.copy(vendorId = d.first, productId = d.second)
                }
                ports.add(final)
            }
            return ChargerTelemetry(
                ports = ports,
                receivedAtMs = nowMs,
                sourceOpcode = opcode,
                settings = decodeSettings(payload),
            )
        }

        private fun decodePort(index: Int, value: TypedValue?): PortTelemetry? {
            if (value !is TypedValue.Bytes || value.data.size < 7) return null
            val data = value.data
            return PortTelemetry(
                port = index,
                statusCode = data[0].toInt() and 0xFF,
                voltage = ((data[1].toInt() and 0xFF) or ((data[2].toInt() and 0xFF) shl 8)) / 1000.0,
                current = ((data[3].toInt() and 0xFF) or ((data[4].toInt() and 0xFF) shl 8)) / 1000.0,
                power = ((data[5].toInt() and 0xFF) or ((data[6].toInt() and 0xFF) shl 8)) / 100.0,
            )
        }

        private fun parsePortControl(data: ByteArray): PortControl? {
            if (data.size < 12) return null
            return PortControl(
                switchStatus = data[0].toInt() and 0xFF,
                countdownTaskStatus = data[1].toInt() and 0xFF,
                countdownTotal = readLeU32(data, 2),
                countdownRemaining = readLeU32(data, 6),
                cableCode = data[10].toInt() and 0xFF,
                profileCode = data[11].toInt() and 0xFF,
            )
        }

        private fun readLeU32(data: ByteArray, offset: Int): Long {
            var v = 0L
            for (i in 0..3) v = v or ((data[offset + i].toLong() and 0xFF) shl (8 * i))
            return v
        }

        /** B4: three VID(2 LE)+PID(2 LE) records, C1/C2/C3 in wire order. */
        private fun decodeConnectedDevices(payload: Payload): Map<Int, Pair<Int, Int>>? {
            val raw = payload.field(A2687Protocol.FIELD_B4) ?: return null
            val block = unwrapTypedBytes(raw) ?: return null
            if (block.isEmpty()) return null
            val out = mutableMapOf<Int, Pair<Int, Int>>()
            for (index in 0..2) {
                val base = index * 4
                if (base + 4 > block.size) break
                val vid = (block[base].toInt() and 0xFF) or ((block[base + 1].toInt() and 0xFF) shl 8)
                val pid = (block[base + 2].toInt() and 0xFF) or ((block[base + 3].toInt() and 0xFF) shl 8)
                out[index] = vid to pid
            }
            return out
        }

        /** Unwraps a TypedValue byte array, falling back to the bare TLV value. */
        private fun unwrapTypedBytes(raw: ByteArray?): ByteArray? {
            if (raw == null) return null
            val value = TypedValue.decode(raw)
            return if (value is TypedValue.Bytes) value.data else raw
        }

        private val SETTINGS_FIELD_IDS = setOf(
            A2687Protocol.FIELD_A8.toInt(),
            A2687Protocol.FIELD_A9.toInt(),
            A2687Protocol.FIELD_AA.toInt(),
            A2687Protocol.FIELD_AF.toInt(),
            A2687Protocol.FIELD_B2.toInt(),
        )

        private fun decodeSettings(payload: Payload): DeviceSettings? {
            if (payload.fields.none { it.id.toInt() in SETTINGS_FIELD_IDS }) return null
            return DeviceSettings(
                screenTimeout = settingByte(payload, A2687Protocol.FIELD_A8)?.takeIf { it <= 4 },
                screenBrightness = settingByte(payload, A2687Protocol.FIELD_A9)?.takeIf { it <= 100 },
                chargingMode = settingByte(payload, A2687Protocol.FIELD_AA),
                screenOrientation = settingByte(payload, A2687Protocol.FIELD_AF)?.takeIf { it <= 3 },
                gyroscopeEnabled = settingByte(payload, A2687Protocol.FIELD_B2)?.takeIf { it <= 1 }?.let { it == 1 },
            )
        }

        private fun settingByte(payload: Payload, id: Byte): Int? {
            val raw = payload.field(id) ?: return null
            if (raw.size == 1) return raw[0].toInt() and 0xFF
            val value = TypedValue.decode(raw)
            return when (value) {
                is TypedValue.U8 -> value.number
                is TypedValue.Bytes -> if (value.data.size == 1) value.data[0].toInt() and 0xFF else null
                else -> null
            }
        }
    }
}
