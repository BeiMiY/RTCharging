package com.beitmiy.rtcharging.ble

import java.io.ByteArrayOutputStream
import java.time.Instant

/**
 * The A2687 negotiation ladder: initialConnect → capability → baseInfo →
 * setCapability → publicKey → aesMetadata → userAuth → sessionReady, then the
 * opening burst (readAll, realtime probe, realtime trigger).
 *
 * Ported from charker/internal/a2687 (handshake.go, commands.go).
 */

/** One outgoing message, still in plaintext; the link layer seals it. */
data class OutgoingMessage(
    val group: Byte,
    val opcode: Int,
    val plaintext: ByteArray,
    val encrypted: Boolean,
)

/** One rung of the negotiation ladder. */
enum class HandshakeStage {
    IDLE, INITIAL_CONNECT, CAPABILITY, BASE_INFO, SET_CAPABILITY, PUBLIC_KEY_EXCHANGE,
    SHARED_SECRET_DERIVED, AES_METADATA, USER_AUTH, SESSION_READY;

    fun awaitedOpcode(): Int? = when (this) {
        INITIAL_CONNECT -> A2687Protocol.OPCODE_INITIAL_CONNECT
        CAPABILITY -> A2687Protocol.OPCODE_CAPABILITY
        BASE_INFO -> A2687Protocol.OPCODE_BASE_INFO
        SET_CAPABILITY -> A2687Protocol.OPCODE_SET_CAPABILITY
        PUBLIC_KEY_EXCHANGE -> A2687Protocol.OPCODE_PUBLIC_KEY
        AES_METADATA -> A2687Protocol.OPCODE_AES_METADATA
        USER_AUTH -> A2687Protocol.OPCODE_USER_AUTH
        else -> null
    }

    fun isTerminal(): Boolean = this == SESSION_READY
}

data class HandshakeConfig(
    val clientId: String,
    val timeZoneRule: String = "CST-8",
    val countryCode: String = "US",
    val ownerUserId: String = "",
)

/** Device identity recovered from the 0x0029 base-info response. */
data class DeviceInfo(
    val productName: String = "",
    val firmwareVersion: String = "",
    val serialNumber: String = "",
    val macAddress: String = "",
) {
    val isEmpty: Boolean get() = productName.isEmpty() && firmwareVersion.isEmpty() &&
        serialNumber.isEmpty() && macAddress.isEmpty()
}

class A2687Handshake(private val config: HandshakeConfig) {
    private var stage = HandshakeStage.IDLE
    private var deviceInfo = DeviceInfo()
    private var sessionKeys: A2687Crypto.Keys? = null
    private var negotiatedMtu = 0x0129
    private var authMethod = 0x44
    private var encryptionMethod = 0x02
    private var ephemeralKeyPair: java.security.KeyPair? = null
    private val queue = ArrayDeque<OutgoingMessage>()

    init {
        queue.addLast(negotiation(A2687Protocol.OPCODE_INITIAL_CONNECT, tlv(A2687Protocol.FIELD_A1, timestamp())))
    }

    val currentStage: HandshakeStage get() = stage
    val info: DeviceInfo get() = deviceInfo
    val keys: A2687Crypto.Keys? get() = sessionKeys

    /** Encodes the next frame to write; null while waiting for a response. */
    fun nextFrame(): ByteArray? {
        if (queue.isEmpty()) return null
        val message = queue.removeFirst()
        val keys = if (message.encrypted) sessionKeys ?: A2687Crypto.negotiationKeys()
            else A2687Crypto.negotiationKeys()
        val sealed = A2687Crypto.seal(message.plaintext, keys)
        return A2687Frame.encode(
            group = message.group,
            opcode = message.opcode,
            encrypted = message.encrypted,
            response = false,
            payload = sealed,
        )
    }

    val isDone: Boolean get() = queue.isEmpty() && stage.isTerminal()

    /** Feeds one complete notification frame to the ladder. */
    fun handleResponse(frameBytes: ByteArray) {
        val frame = A2687Frame.decode(frameBytes) ?: return
        handleResponseFrame(frame)
    }

    /** Feeds one decoded frame to the ladder. */
    fun handleResponseFrame(frame: A2687Frame) {
        if (!frame.isResponse) return
        var plaintext = frame.payload
        if (frame.isEncrypted) {
            val (primary, fallback) = decryptKeys()
            plaintext = A2687Crypto.open(frame.payload, primary)
                ?: fallback?.let { A2687Crypto.open(frame.payload, it) }
                ?: return
        }
        val payload = Payload.parse(plaintext) ?: return
        if (!payload.isOk) return // device rejected this rung
        if (stage == HandshakeStage.SESSION_READY) return
        val messages = when (stage) {
            HandshakeStage.INITIAL_CONNECT -> {
                stage = HandshakeStage.CAPABILITY
                listOf(negotiation(A2687Protocol.OPCODE_CAPABILITY, tlv(A2687Protocol.FIELD_A1, timestamp()), tlv(A2687Protocol.FIELD_A3, byteArrayOf(0x20.toByte())), tlv(A2687Protocol.FIELD_A4, byteArrayOf(0x00.toByte(), 0xF0.toByte()))))
            }
            HandshakeStage.CAPABILITY -> {
                field(payload, A2687Protocol.FIELD_A2)?.let { negotiatedMtu = (it[0].toInt() and 0xFF) or ((it[1].toInt() and 0xFF) shl 8) }
                field(payload, A2687Protocol.FIELD_A3)?.getOrNull(0)?.let { authMethod = it.toInt() and 0xFF }
                field(payload, A2687Protocol.FIELD_A5)?.getOrNull(0)?.let { encryptionMethod = it.toInt() and 0xFF }
                stage = HandshakeStage.BASE_INFO
                listOf(negotiation(A2687Protocol.OPCODE_BASE_INFO, tlv(A2687Protocol.FIELD_A1, timestamp())))
            }
            HandshakeStage.BASE_INFO -> {
                deviceInfo = decodeDeviceInfo(payload)
                stage = HandshakeStage.SET_CAPABILITY
                listOf(negotiation(
                    A2687Protocol.OPCODE_SET_CAPABILITY,
                    tlv(A2687Protocol.FIELD_A1, timestamp()),
                    tlv(A2687Protocol.FIELD_A3, byteArrayOf(0x20.toByte())),
                    tlv(A2687Protocol.FIELD_A4, littleEndian(negotiatedMtu)),
                    tlv(A2687Protocol.FIELD_A5, byteArrayOf(authMethod.toByte())),
                    tlv(A2687Protocol.FIELD_A6, byteArrayOf(encryptionMethod.toByte())),
                ))
            }
            HandshakeStage.SET_CAPABILITY -> {
                stage = HandshakeStage.PUBLIC_KEY_EXCHANGE
                val pair = ephemeralKeyPair ?: A2687Crypto.generateEphemeralKeyPair().also { ephemeralKeyPair = it }
                listOf(negotiation(A2687Protocol.OPCODE_PUBLIC_KEY, tlv(A2687Protocol.FIELD_A1, A2687Crypto.rawPublicKey(pair.public))))
            }
            HandshakeStage.PUBLIC_KEY_EXCHANGE -> {
                val point = field(payload, A2687Protocol.FIELD_A1)
                val secret = if (point != null && point.size == 64) {
                    ephemeralKeyPair?.let { A2687Crypto.sharedSecret(it.private, point) }
                } else null
                if (secret == null) return
                sessionKeys = A2687Crypto.keysFromSecret(secret)
                ephemeralKeyPair = null
                stage = HandshakeStage.AES_METADATA
                listOf(negotiation(
                    A2687Protocol.OPCODE_AES_METADATA,
                    tlv(A2687Protocol.FIELD_A1, timestamp()),
                    tlv(A2687Protocol.FIELD_A3, byteArrayOf(0x80.toByte(), 0x8F.toByte(), 0xFF.toByte(), 0xFF.toByte())),
                    tlv(A2687Protocol.FIELD_A5, config.timeZoneRule.toByteArray()),
                ))
            }
            HandshakeStage.AES_METADATA -> {
                stage = HandshakeStage.USER_AUTH
                listOf(userAuthMessage())
            }
            HandshakeStage.USER_AUTH -> {
                stage = HandshakeStage.SESSION_READY
                sessionOpeningMessages()
            }
            else -> return
        }
        queue.addAll(messages)
    }

    /** 0x0022 and 0x0027 may never ACK on some firmware; skip is allowed there. */
    fun skipCurrentStage() {
        when (stage) {
            HandshakeStage.AES_METADATA -> {
                stage = HandshakeStage.USER_AUTH
                queue.addLast(userAuthMessage())
            }
            HandshakeStage.USER_AUTH -> {
                stage = HandshakeStage.SESSION_READY
                queue.addAll(sessionOpeningMessages())
            }
            else -> {}
        }
    }

    fun canSkipCurrentStage(): Boolean = stage == HandshakeStage.AES_METADATA || stage == HandshakeStage.USER_AUTH

    private fun sessionOpeningMessages(): List<OutgoingMessage> {
        val now = Instant.now()
        return listOf(
            sessionMessage(A2687Protocol.OPCODE_READ_ALL, emptyList(), now),
            realtimeProbe(now),
            realtimeTrigger(now),
        )
    }

    private fun userAuthMessage(): OutgoingMessage {
        val identity = config.ownerUserId.ifEmpty { config.clientId }
        return negotiation(A2687Protocol.OPCODE_USER_AUTH, tlv(A2687Protocol.FIELD_A1, timestamp()), tlv(A2687Protocol.FIELD_A2, identity.toByteArray()))
    }

    private fun negotiation(opcode: Int, vararg fields: Tlv): OutgoingMessage {
        val encrypted = stage.ordinal >= HandshakeStage.SHARED_SECRET_DERIVED.ordinal
        return OutgoingMessage(
            group = A2687Protocol.GROUP_NEGOTIATION.toByte(),
            opcode = opcode,
            plaintext = TlvCodec.encode(*fields),
            encrypted = encrypted,
        )
    }

    private fun sessionMessage(opcode: Int, fields: List<Tlv>, at: Instant): OutgoingMessage {
        val all = ArrayList<Tlv>(fields.size + 2)
        all.add(Tlv(A2687Protocol.FIELD_A1, byteArrayOf(A2687Protocol.SESSION_ACTION.toByte())))
        all.addAll(fields)
        all.add(Tlv(A2687Protocol.FIELD_FE, timestampBytes(at)))
        return OutgoingMessage(
            group = A2687Protocol.GROUP_SESSION.toByte(),
            opcode = opcode,
            plaintext = TlvCodec.encode(*all.toTypedArray()),
            encrypted = true,
        )
    }

    private fun realtimeProbe(at: Instant): OutgoingMessage {
        val fields = mutableListOf<Tlv>()
        fields.add(Tlv(A2687Protocol.FIELD_A2, TypedValue.Bytes(config.countryCode.toByteArray()).let { TypedValue.encode(it) }))
        if (config.ownerUserId.isNotEmpty()) {
            fields.add(Tlv(A2687Protocol.FIELD_A3, TypedValue.Bytes(config.ownerUserId.toByteArray()).let { TypedValue.encode(it) }))
        }
        fields.add(Tlv(A2687Protocol.FIELD_A5, TypedValue.encode(TypedValue.U8(1))))
        return sessionMessage(A2687Protocol.OPCODE_BIND_SUCCESS, fields, at)
    }

    private fun realtimeTrigger(at: Instant): OutgoingMessage {
        val triggerBytes = byteArrayOf(0x01.toByte(), 0x00.toByte(), 0x03.toByte(), 0x15.toByte(), 0x01.toByte(), 0x01.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte())
        val fields: List<Tlv> = listOf(Tlv(A2687Protocol.FIELD_A2, TypedValue.encode(TypedValue.Bytes(triggerBytes))))
        return sessionMessage(A2687Protocol.OPCODE_REALTIME_TRIGGER, fields, at)
    }

    private fun timestamp(): ByteArray = timestampBytes(Instant.now())

    private fun timestampBytes(at: Instant): ByteArray {
        val seconds = at.epochSecond.toInt()
        return byteArrayOf(seconds.toByte(), (seconds shr 8).toByte(), (seconds shr 16).toByte(), (seconds shr 24).toByte())
    }

    private fun littleEndian(value: Int): ByteArray = byteArrayOf(value.toByte(), (value shr 8).toByte())

    private fun tlv(id: Byte, value: ByteArray): Tlv = Tlv(id, value)

    private fun field(payload: Payload, id: Byte): ByteArray? = payload.field(id)

    private fun decryptKeys(): Pair<A2687Crypto.Keys, A2687Crypto.Keys?> {
        val negotiation = A2687Crypto.negotiationKeys()
        val session = sessionKeys
        return if (stage.ordinal > HandshakeStage.PUBLIC_KEY_EXCHANGE.ordinal && session != null) {
            session to negotiation
        } else {
            negotiation to session
        }
    }

    private fun decodeDeviceInfo(payload: Payload): DeviceInfo {
        fun ascii(raw: ByteArray?): String {
            if (raw == null || raw.isEmpty()) return ""
            for (b in raw) if (b.toInt() and 0xFF < 0x20 || b.toInt() and 0xFF >= 0x7F) return ""
            return String(raw)
        }
        var info = DeviceInfo()
        field(payload, A2687Protocol.FIELD_A2)?.let { info = info.copy(productName = ascii(it)) }
        field(payload, A2687Protocol.FIELD_A3)?.let { info = info.copy(firmwareVersion = ascii(it)) }
        val serial = ascii(field(payload, A2687Protocol.FIELD_A4))
        if (serial.length >= 8) info = info.copy(serialNumber = serial)
        field(payload, A2687Protocol.FIELD_A5)?.let { raw ->
            if (raw.size >= 6) {
                val mac = raw.copyOfRange(0, 6)
                val printable = mac.all { (it.toInt() and 0xFF) in 0x20..0x7E }
                if (!printable) {
                    info = info.copy(macAddress = mac.joinToString(":") { "%02X".format(it.toInt() and 0xFF) })
                }
            }
        }
        return info
    }
}

// ---- Session commands (port-output, timer, settings) ----

object A2687Commands {
    /** One group-0x0F session command sealed with the session keys. */
    fun sessionCommand(
        keys: A2687Crypto.Keys,
        opcode: Int,
        fields: List<Tlv>,
        at: Instant = Instant.now(),
    ): ByteArray {
        val all = ArrayList<Tlv>(fields.size + 2)
        all.add(Tlv(A2687Protocol.FIELD_A1, byteArrayOf(A2687Protocol.SESSION_ACTION.toByte())))
        all.addAll(fields)
        all.add(Tlv(A2687Protocol.FIELD_FE, timestampBytes(at)))
        val sealed = A2687Crypto.seal(TlvCodec.encode(*all.toTypedArray()), keys)
        return A2687Frame.encode(
            group = A2687Protocol.GROUP_SESSION.toByte(),
            opcode = opcode,
            encrypted = true,
            response = false,
            payload = sealed,
        )
    }

    fun setPortOutput(keys: A2687Crypto.Keys, port: Int, on: Boolean, at: Instant = Instant.now()): ByteArray =
        sessionCommand(
            keys, A2687Protocol.OPCODE_PORT_OUTPUT,
            listOf(
                Tlv(A2687Protocol.FIELD_A2, TypedValue.encode(TypedValue.U8(port))),
                Tlv(A2687Protocol.FIELD_A3, TypedValue.encode(TypedValue.U8(if (on) 1 else 0))),
            ), at,
        )

    fun setPortTimer(keys: A2687Crypto.Keys, port: Int, seconds: Int, at: Instant = Instant.now()): ByteArray {
        val value = ByteArray(4)
        var v = seconds
        repeat(4) { value[it] = v.toByte(); v = v shr 8 }
        return sessionCommand(
            keys, A2687Protocol.OPCODE_PORT_TIMER,
            listOf(
                Tlv(A2687Protocol.FIELD_A2, TypedValue.encode(TypedValue.U8(port))),
                Tlv(A2687Protocol.FIELD_A3, TypedValue.encode(TypedValue.Bytes(value))),
            ), at,
        )
    }

    /** One display setting: language/timeout/brightness/orientation/gyro/allocation. */
    fun setSetting(keys: A2687Crypto.Keys, opcode: Int, value: Int, at: Instant = Instant.now()): ByteArray =
        sessionCommand(keys, opcode, listOf(Tlv(A2687Protocol.FIELD_A2, TypedValue.encode(TypedValue.U8(value)))), at)

    private fun timestampBytes(at: Instant): ByteArray {
        val seconds = at.epochSecond.toInt()
        return byteArrayOf(seconds.toByte(), (seconds shr 8).toByte(), (seconds shr 16).toByte(), (seconds shr 24).toByte())
    }
}
