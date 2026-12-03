package com.beitmiy.rtcharging.a2345

/**
 * A2345 message types and port telemetry decoding (6 ports: C1-C4, A1, A2).
 *
 * Ported from charker/internal/a2345 (messages.go).
 */

object A2345Messages {
    const val MSG_REALTIME = 0x0303
    const val MSG_VERSION_INFO = 0x0830
    const val MSG_STATUS_SNAPSHOT = 0x0A00
    const val MSG_REALTIME_ACK = 0x0A0B

    const val FIELD_A1 = 0xA1.toByte()
    const val FIELD_A2 = 0xA2.toByte()
    const val FIELD_A3 = 0xA3.toByte()
    const val FIELD_A4 = 0xA4.toByte()
    const val FIELD_A5 = 0xA5.toByte()
    const val FIELD_A6 = 0xA6.toByte()
    const val FIELD_A7 = 0xA7.toByte()
    const val FIELD_A8 = 0xA8.toByte()
    const val FIELD_A9 = 0xA9.toByte()
    const val FIELD_TIMESTAMP = 0xFE.toByte()

    const val VALUE_STRING = 0x00
    const val VALUE_VARIABLE = 0x03
    const val VALUE_BINARY = 0x04

    const val PORT_COUNT = 6

    fun portLabel(index: Int): String = when (index) {
        0 -> "C1"; 1 -> "C2"; 2 -> "C3"; 3 -> "C4"; 4 -> "A1"; 5 -> "A2"
        else -> "port$index"
    }

    fun isUsbC(index: Int): Boolean = index in 0..3

    /** Telemetry field for port index (A2..A7 for realtime, A4..A9 for snapshot). */
    fun telemetryField(index: Int, snapshot: Boolean = false): Byte =
        (if (snapshot) 0xA4 else 0xA2 + index).toByte()
}

/** One port's electrical reading from a realtime or snapshot frame. */
data class PortReading(
    val status: Int,
    val millivolts: Int,
    val milliamps: Int,
    val centiwatts: Int,
    val cable: Int? = null,
    val fastCharge: Int? = null,
    val deviceBrand: Int? = null,
) {
    val isActive: Boolean get() = status == 1
    val voltage: Double get() = millivolts / 1000.0
    val current: Double get() = milliamps / 1000.0
    val power: Double get() = centiwatts / 100.0
}

/** One decoded realtime (0x0303) message. */
data class RealtimeTelemetry(
    val ports: Map<Int, PortReading>,
    val timestamp: Long? = null,
)

/** One decoded status snapshot (0x0A00) message. */
data class StatusSnapshot(
    val ports: Map<Int, PortReading>,
    val settings: DeviceSettings? = null,
)

/** Device settings from a status snapshot frame. */
data class DeviceSettings(
    val screenTimeout: Int? = null,
    val screenBrightness: Int? = null,
    val chargingMode: Int? = null,
    val screenOrientation: Int? = null,
    val gyroscopeEnabled: Boolean? = null,
)

object A2345Decoder {
    private fun decodePortReading(raw: ByteArray): PortReading? {
        if (raw.size < 7) return null
        val status = raw[0].toInt() and 0xFF
        val millivolts = (raw[1].toInt() and 0xFF) or ((raw[2].toInt() and 0xFF) shl 8)
        val milliamps = (raw[3].toInt() and 0xFF) or ((raw[4].toInt() and 0xFF) shl 8)
        val centiwatts = (raw[5].toInt() and 0xFF) or ((raw[6].toInt() and 0xFF) shl 8)
        var cable: Int? = null
        var fastCharge: Int? = null
        var deviceBrand: Int? = null
        if (raw.size > 8) {
            cable = raw[7].toInt() and 0xFF
            fastCharge = raw[8].toInt() and 0xFF
        }
        if (raw.size > 9) {
            deviceBrand = raw[9].toInt() and 0xFF
        }
        return PortReading(status, millivolts, milliamps, centiwatts, cable, fastCharge, deviceBrand)
    }

    private fun unwrapTypedValue(raw: ByteArray): ByteArray? {
        if (raw.isEmpty()) return null
        val typ = raw[0].toInt() and 0xFF
        return if (typ == A2345Messages.VALUE_BINARY) raw.copyOfRange(1, raw.size) else raw
    }

    private fun findField(fields: List<A2345FrameCodec.Tlv>, id: Byte): ByteArray? =
        fields.firstOrNull { it.id == id }?.raw

    private fun findTypedField(fields: List<A2345FrameCodec.Tlv>, id: Byte, minLen: Int): ByteArray? {
        val raw = findField(fields, id) ?: return null
        val unwrapped = unwrapTypedValue(raw) ?: return null
        return if (unwrapped.size >= minLen) unwrapped else null
    }

    fun decodeRealtime(frame: A2345FrameCodec.Frame): RealtimeTelemetry? {
        if (frame.messageType != A2345Messages.MSG_REALTIME) return null
        val ports = mutableMapOf<Int, PortReading>()
        for (i in 0 until A2345Messages.PORT_COUNT) {
            val fieldId = A2345Messages.telemetryField(i)
            val raw = findTypedField(frame.fields, fieldId, 7) ?: continue
            decodePortReading(raw)?.let { ports[i] = it }
        }
        var timestamp: Long? = null
        findField(frame.fields, A2345Messages.FIELD_TIMESTAMP)?.let { raw ->
            if (raw.size == 5 && (raw[0].toInt() and 0xFF) == A2345Messages.VALUE_VARIABLE) {
                timestamp = ((raw[1].toLong() and 0xFF) or ((raw[2].toLong() and 0xFF) shl 8) or
                    ((raw[3].toLong() and 0xFF) shl 16) or ((raw[4].toLong() and 0xFF) shl 24))
            }
        }
        return RealtimeTelemetry(ports, timestamp)
    }

    fun decodeSnapshot(frame: A2345FrameCodec.Frame): StatusSnapshot? {
        if (frame.messageType != A2345Messages.MSG_STATUS_SNAPSHOT) return null
        val ports = mutableMapOf<Int, PortReading>()
        for (i in 0 until A2345Messages.PORT_COUNT) {
            val fieldId = A2345Messages.telemetryField(i, snapshot = true)
            val raw = findTypedField(frame.fields, fieldId, 7) ?: continue
            decodePortReading(raw)?.let { ports[i] = it }
        }
        return StatusSnapshot(ports, decodeSettings(frame.fields))
    }

    private fun decodeSettings(fields: List<A2345FrameCodec.Tlv>): DeviceSettings? {
        val hasSettingsField = fields.any { it.id.toInt() and 0xFF in 0xA8..0xB2 }
        if (!hasSettingsField) return null
        return DeviceSettings(
            screenTimeout = findTypedField(fields, 0xA8.toByte(), 1)?.getOrNull(0)?.toInt(),
            screenBrightness = findTypedField(fields, 0xA9.toByte(), 1)?.getOrNull(0)?.toInt(),
            chargingMode = findTypedField(fields, 0xAA.toByte(), 1)?.getOrNull(0)?.toInt(),
            screenOrientation = findTypedField(fields, 0xAF.toByte(), 1)?.getOrNull(0)?.toInt(),
            gyroscopeEnabled = findTypedField(fields, 0xB2.toByte(), 1)?.getOrNull(0)?.toInt()?.let { it == 1 },
        )
    }
}
