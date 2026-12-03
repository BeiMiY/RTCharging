package com.beitmiy.rtcharging.ble

/**
 * A2687 protocol constants: GATT identifiers, frame groups, flag bits,
 * logical opcodes and TLV field identifiers.
 *
 * Ported from charker/internal/a2687 (opcodes.go) on Windows.
 */
object A2687Protocol {
    // GATT identifiers (Anker Solix/Prime family).
    const val ADVERTISED_SERVICE = "FF09"
    const val PRIMARY_SERVICE = "8c850001-0302-41c5-b46e-cf057c562025"
    const val WRITE_CHARACTERISTIC = "8c850002-0302-41c5-b46e-cf057c562025"
    const val NOTIFY_CHARACTERISTIC = "8c850003-0302-41c5-b46e-cf057c562025"
    const val NAME_PREFIX = "ASHDJW"

    // Frame group bytes.
    const val GROUP_NEGOTIATION = 0x01
    const val GROUP_SESSION = 0x0F
    const val GROUP_SESSION_RESPONSE = 0x11

    // Flag bits in the raw command word.
    const val FLAG_ENCRYPTED = 0x4000
    const val FLAG_RESPONSE = 0x0800
    /** Strips the encrypted/response flag bits (0x4000 | 0x0800). */
    const val OPCODE_MASK = 0xB7FF

    // Speaker ("slave") values carried in the pattern.
    const val SPEAKER_APP = 0x00
    const val SPEAKER_DEVICE = 0x01

    // Logical opcodes.
    const val OPCODE_INITIAL_CONNECT = 0x0001
    const val OPCODE_CAPABILITY = 0x0003
    const val OPCODE_SET_CAPABILITY = 0x0005
    const val OPCODE_PUBLIC_KEY = 0x0021
    const val OPCODE_AES_METADATA = 0x0022
    const val OPCODE_USER_AUTH = 0x0027
    const val OPCODE_BASE_INFO = 0x0029
    const val OPCODE_READ_ALL = 0x0200
    const val OPCODE_DEVICE_LANGUAGE = 0x0202
    const val OPCODE_SCREEN_TIMEOUT = 0x0203
    const val OPCODE_SCREEN_BRIGHTNESS = 0x0204
    const val OPCODE_FIXED_ALLOCATION = 0x0205
    const val OPCODE_CHARGING_MODE = 0x0206
    const val OPCODE_PORT_OUTPUT = 0x0207
    const val OPCODE_PORT_TIMER = 0x0209
    const val OPCODE_BIND_SUCCESS = 0x020A
    const val OPCODE_REALTIME_TRIGGER = 0x020B
    const val OPCODE_PORT_HISTORY = 0x020C
    const val OPCODE_GYROSCOPE = 0x020D
    const val OPCODE_REALTIME_REPORT = 0x0300

    // TLV field identifiers.
    const val FIELD_A1 = 0xA1.toByte()
    const val FIELD_A2 = 0xA2.toByte()
    const val FIELD_A3 = 0xA3.toByte()
    const val FIELD_A4 = 0xA4.toByte()
    const val FIELD_A5 = 0xA5.toByte()
    const val FIELD_A6 = 0xA6.toByte()
    const val FIELD_A7 = 0xA7.toByte()
    const val FIELD_A8 = 0xA8.toByte()
    const val FIELD_A9 = 0xA9.toByte()
    const val FIELD_AA = 0xAA.toByte()
    const val FIELD_AC = 0xAC.toByte()
    const val FIELD_AD = 0xAD.toByte()
    const val FIELD_AE = 0xAE.toByte()
    const val FIELD_AF = 0xAF.toByte()
    const val FIELD_B2 = 0xB2.toByte()
    const val FIELD_B4 = 0xB4.toByte()
    const val FIELD_FE = 0xFE.toByte()

    const val SESSION_ACTION = 0x21

    const val OVERHEAD = 10
    const val MAX_FRAME_LENGTH = 2048

    /** Cable capability code labels. */
    fun cableLabel(code: Int): String? = when (code) {
        0 -> "3A · 60 W"
        1 -> "5A · 100 W"
        2 -> "EPR · 240 W"
        else -> null
    }

    /** Charging profile labels. */
    fun profileLabel(code: Int): String? = when (code) {
        1 -> "Apple PD"
        2 -> "Samsung Fast"
        3 -> "Samsung Super Fast"
        5 -> "SCP"
        6 -> "Xiaomi HyperCharge"
        else -> null
    }

    fun opcodeName(op: Int): String = when (op) {
        OPCODE_INITIAL_CONNECT -> "initialConnect"
        OPCODE_CAPABILITY -> "capability"
        OPCODE_SET_CAPABILITY -> "setCapability"
        OPCODE_PUBLIC_KEY -> "publicKey"
        OPCODE_AES_METADATA -> "aesMetadata"
        OPCODE_USER_AUTH -> "userAuth"
        OPCODE_BASE_INFO -> "baseInfo"
        OPCODE_READ_ALL -> "readAll"
        OPCODE_DEVICE_LANGUAGE -> "deviceLanguage"
        OPCODE_SCREEN_TIMEOUT -> "screenTimeout"
        OPCODE_SCREEN_BRIGHTNESS -> "screenBrightness"
        OPCODE_FIXED_ALLOCATION -> "fixedAllocation"
        OPCODE_CHARGING_MODE -> "chargingMode"
        OPCODE_PORT_OUTPUT -> "portOutput"
        OPCODE_PORT_TIMER -> "portTimer"
        OPCODE_BIND_SUCCESS -> "bindSuccess"
        OPCODE_REALTIME_TRIGGER -> "realtimeTrigger/screenOrientation"
        OPCODE_PORT_HISTORY -> "portHistory"
        OPCODE_GYROSCOPE -> "gyroscope"
        OPCODE_REALTIME_REPORT -> "realtimeReport"
        else -> "0x%04X".format(op)
    }
}
