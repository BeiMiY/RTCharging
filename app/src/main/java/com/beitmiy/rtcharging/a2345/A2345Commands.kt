package com.beitmiy.rtcharging.a2345

import java.io.ByteArrayOutputStream
import java.time.Instant
import android.util.Base64

/**
 * A2345 command builders and MQTT command envelope.
 *
 * Ported from charker/internal/a2345 (commands.go) and
 * charker/internal/anker (mqtt_commands.go).
 */
object A2345Commands {
    const val CMD_READ_ALL = 0x0200
    const val CMD_THEME_STATUS = 0x0202
    const val CMD_REALTIME_TRIGGER = 0x020B
    const val CMD_PORT_OUTPUT = 0x0207
    const val CMD_PORT_TIMER = 0x0209
    const val CMD_BIND_SUCCESS = 0x020A
    const val CMD_SCREEN_TIMEOUT = 0x0203
    const val CMD_SCREEN_BRIGHTNESS = 0x0204
    const val CMD_CHARGING_MODE = 0x0206
    const val CMD_GYROSCOPE = 0x020D

    fun buildReadAll(): ByteArray = buildFrame(CMD_READ_ALL, emptyList())

    /** ThemeStatus: 0x0202 with no fields (matching Go's ThemeStatus()). */
    fun buildThemeStatus(): ByteArray = buildFrame(CMD_THEME_STATUS, emptyList())

    /** RealtimeTrigger: 0x020B with no fields (matching Go's RealtimeTrigger()). */
    fun buildRealtimeTrigger(): ByteArray = buildFrame(CMD_REALTIME_TRIGGER, emptyList())

    fun buildPortOutput(port: Int, on: Boolean): ByteArray {
        val state = if (on) 1 else 0
        return buildFrame(CMD_PORT_OUTPUT, listOf(
            A2345FrameCodec.Tlv(0xA2.toByte(), byteArrayOf(state.toByte())),
            A2345FrameCodec.Tlv(0xA3.toByte(), byteArrayOf(port.toByte())),
        ))
    }

    fun buildPortTimer(port: Int, seconds: Int): ByteArray {
        val value = ByteArray(4)
        var v = seconds
        repeat(4) { value[it] = v.toByte(); v = v shr 8 }
        return buildFrame(CMD_PORT_TIMER, listOf(
            A2345FrameCodec.Tlv(0xA2.toByte(), byteArrayOf(port.toByte())),
            A2345FrameCodec.Tlv(0xA3.toByte(), value),
        ))
    }

    fun buildSetting(opcode: Int, value: Int): ByteArray =
        buildFrame(opcode, listOf(A2345FrameCodec.Tlv(0xA2.toByte(), byteArrayOf(value.toByte()))))

    private fun buildFrame(messageType: Int, fields: List<A2345FrameCodec.Tlv>): ByteArray =
        A2345FrameCodec.encode(messageType, fields)

    /** Builds the MQTT command envelope: outer JSON with head + payload, inner JSON with account_id + data. */
    fun buildCommandEnvelope(
        frame: ByteArray,
        accountId: String,
        deviceSerial: String,
        certificateId: String = "",
        productCode: String = "A2345",
    ): ByteArray {
        val dataB64 = Base64.encodeToString(frame, Base64.NO_WRAP)
        val innerJson = buildString {
            append("{\"account_id\":\"$accountId\"")
            append(",\"data\":\"$dataB64\"")
            append(",\"device_sn\":\"$deviceSerial\"")
            append("}")
        }
        val clientId = if (certificateId.isNotEmpty()) "android-anker_power-$accountId-$certificateId" else "android-anker_power-$accountId"
        val outerJson = buildString {
            append("{\"head\":{\"client_id\":\"$clientId\",")
            append("\"cmd\":17,\"cmd_status\":2,\"device_pn\":\"$productCode\",")
            append("\"device_sn\":\"$deviceSerial\",\"msg_seq\":1,\"seed\":1,")
            append("\"sess_id\":\"1234-5678\",\"sign_code\":1,")
            append("\"timestamp\":${Instant.now().epochSecond},\"version\":\"1.0.0.1\"},")
            append("\"payload\":\"$innerJson\"}")
        }
        return outerJson.toByteArray(Charsets.UTF_8)
    }
}

/**
 * Decodes MQTT payload into A2345 FF09 frames.
 * Supports raw FF09, JSON envelope with base64 data, and JSON envelope with nested payload.
 *
 * Ported from charker/internal/anker (payload.go).
 */
object AnkerPayloadDecoder {
    fun decode(payload: ByteArray): List<A2345FrameCodec.Frame> {
        if (payload.isEmpty()) return emptyList()
        // Try raw FF09 first
        if (payload.size >= 2 && payload[0] == 0xFF.toByte() && payload[1] == 0x09.toByte()) {
            val frame = A2345FrameCodec.decode(payload)
            return if (frame != null) listOf(frame) else emptyList()
        }
        // Try JSON envelope
        return try {
            val json = org.json.JSONObject(String(payload, Charsets.UTF_8))
            val frames = decodeJsonEnvelope(json)
            if (frames.isEmpty()) {
                com.beitmiy.rtcharging.cloudsession.CloudLog.log("Payload: JSON解析成功但无帧 payload=${payload.take(60).joinToString(""){"%02x".format(it.toInt() and 0xFF)}} text=${String(payload, Charsets.UTF_8).take(100)}")
            }
            frames
        } catch (e: Exception) {
            com.beitmiy.rtcharging.cloudsession.CloudLog.log("Payload: JSON解析失败 ${e.javaClass.name}: ${e.message} payload=${payload.take(60).joinToString(""){"%02x".format(it.toInt() and 0xFF)}}")
            emptyList()
        }
    }

    private fun decodeJsonEnvelope(json: org.json.JSONObject): List<A2345FrameCodec.Frame> {
        val frames = mutableListOf<A2345FrameCodec.Frame>()
        // Walk the JSON tree looking for "data" or "payload" keys with base64 values
        walkJson(json, frames, depth = 0)
        return frames
    }

    private fun walkJson(node: org.json.JSONObject, frames: MutableList<A2345FrameCodec.Frame>, depth: Int) {
        if (depth > 8) return
        val keys = node.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = node.opt(key)
            when {
                key.equals("data", ignoreCase = true) || key.equals("payload", ignoreCase = true) -> {
                    if (value is String) {
                        // Try as base64 FF09 frame first
                        val frame = tryDecodeBase64(value)
                        if (frame != null) {
                            frames.add(frame)
                        } else {
                            // Try as nested JSON string (e.g. "payload":"{\"data\":\"base64...\"}")
                            try {
                                val nested = org.json.JSONObject(value)
                                walkJson(nested, frames, depth + 1)
                            } catch (e: Exception) {
                            }
                        }
                    } else if (value is org.json.JSONObject) {
                        walkJson(value, frames, depth + 1)
                    }
                }
                value is org.json.JSONObject -> walkJson(value, frames, depth + 1)
                value is org.json.JSONArray -> walkArray(value, frames, depth + 1)
            }
        }
    }

    private fun walkArray(array: org.json.JSONArray, frames: MutableList<A2345FrameCodec.Frame>, depth: Int) {
        if (depth > 8) return
        for (i in 0 until array.length()) {
            val value = array.opt(i)
            when {
                value is org.json.JSONObject -> walkJson(value, frames, depth + 1)
                value is org.json.JSONArray -> walkArray(value, frames, depth + 1)
            }
        }
    }

    private fun tryDecodeBase64(b64: String): A2345FrameCodec.Frame? {
        return try {
            val decoded = Base64.decode(b64.trim(), Base64.NO_WRAP)
            if (decoded.size >= 2 && decoded[0] == 0xFF.toByte() && decoded[1] == 0x09.toByte()) {
                A2345FrameCodec.decode(decoded)
            } else null
        } catch (e: Exception) {
            null
        }
    }
}
