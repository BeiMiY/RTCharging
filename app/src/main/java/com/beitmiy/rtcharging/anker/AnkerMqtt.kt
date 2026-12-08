package com.beitmiy.rtcharging.anker

import com.beitmiy.rtcharging.cloudsession.CloudLog
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * MQTT 3.1.1 binary codec: CONNECT, SUBSCRIBE, PUBLISH, PUBACK, PINGREQ,
 * DISCONNECT frame encode/decode.
 *
 * Ported from charker/internal/anker (mqtt_codec.go).
 */
object MqttCodec {
    const val MQTT_MAX_PACKET = 256 * 1024 + 4096

    enum class PacketType(val type: Int) {
        CONNECT(1), CONNACK(2), PUBLISH(3), PUBACK(4),
        SUBSCRIBE(8), SUBACK(9), PINGREQ(12), PINGRESP(13), DISCONNECT(14);

        fun encode(flags: Int): Int = (type shl 4) or flags
    }

    data class MqttPacket(
        val type: PacketType,
        val flags: Int,
        val body: ByteArray,
    )

    fun encodeConnect(clientId: String, keepAlive: Int, cleanSession: Boolean = true): ByteArray {
        val out = ByteArrayOutputStream()
        val body = ByteArrayOutputStream()
        // Protocol name "MQTT" length 4 (2-byte big-endian: 0x00, 0x04)
        body.write(0)
        body.write(4)
        body.write("MQTT".toByteArray())
        // Protocol level 4, connect flags
        val flags = if (cleanSession) 0x02 else 0x00
        body.write(4) // protocol level
        body.write(flags)
        body.write((keepAlive shr 8) and 0xFF)
        body.write(keepAlive and 0xFF)
        val idBytes = clientId.toByteArray()
        body.write((idBytes.size shr 8) and 0xFF)
        body.write(idBytes.size and 0xFF)
        body.write(idBytes)
        return encodeFrame(PacketType.CONNECT.encode(0x02), body.toByteArray())
    }

    fun encodeSubscribe(packetId: Int, topic: String, qos: Int = 0): ByteArray {
        val body = ByteArrayOutputStream()
        body.write((packetId shr 8) and 0xFF)
        body.write(packetId and 0xFF)
        val topicBytes = topic.toByteArray()
        body.write((topicBytes.size shr 8) and 0xFF)
        body.write(topicBytes.size and 0xFF)
        body.write(topicBytes)
        body.write(qos)
        return encodeFrame(PacketType.SUBSCRIBE.encode(0x02), body.toByteArray())
    }

    fun encodePublish(topic: String, payload: ByteArray, qos: Int = 0, retain: Boolean = false, dup: Boolean = false, packetId: Int = 0): ByteArray {
        val body = ByteArrayOutputStream()
        val topicBytes = topic.toByteArray()
        body.write((topicBytes.size shr 8) and 0xFF)
        body.write(topicBytes.size and 0xFF)
        body.write(topicBytes)
        if (qos > 0) {
            body.write((packetId shr 8) and 0xFF)
            body.write(packetId and 0xFF)
        }
        body.write(payload)
        val flags = (if (qos == 1) 0x02 else 0x00) or (if (qos == 2) 0x04 else 0x00) or
            (if (retain) 0x01 else 0x00) or (if (dup) 0x08 else 0x00)
        return encodeFrame(PacketType.PUBLISH.encode(flags), body.toByteArray())
    }

    fun encodePuback(packetId: Int): ByteArray {
        val body = ByteArrayOutputStream()
        body.write(packetId shr 8 and 0xFF)
        body.write(packetId and 0xFF)
        return encodeFrame(PacketType.PUBACK.encode(0x00), body.toByteArray())
    }

    fun encodePingreq(): ByteArray = encodeFrame(PacketType.PINGREQ.encode(0x00), ByteArray(0))

    fun encodeDisconnect(): ByteArray = encodeFrame(PacketType.DISCONNECT.encode(0x00), ByteArray(0))

    private fun encodeFrame(typeAndFlags: Int, body: ByteArray): ByteArray {
        val remaining = body.size
        val out = ByteArrayOutputStream()
        out.write(typeAndFlags)
        var length = remaining
        while (length >= 0x80) {
            out.write((length and 0x7F) or 0x80)
            length = length shr 7
        }
        out.write(length)
        out.write(body)
        return out.toByteArray()
    }

    /** Decodes one complete packet from the buffer; returns null if incomplete. */
    fun decodePacket(buf: ByteArray): Pair<MqttPacket, ByteArray>? {
        if (buf.size < 2) return null
        val typeAndFlags = buf[0].toInt() and 0xFF
        val type = PacketType.values().find { it.type == (typeAndFlags shr 4) } ?: return null
        val flags = typeAndFlags and 0x0F
        // Decode remaining length (variable byte encoding)
        var offset = 1
        var multiplier = 1
        var remainingLength = 0
        while (true) {
            if (offset >= buf.size) return null
            val b = buf[offset].toInt() and 0xFF
            remainingLength += (b and 0x7F) * multiplier
            offset++
            if ((b and 0x80) == 0) break
            multiplier *= 128
            if (multiplier > 128 * 128 * 128) return null
        }
        val totalLen = offset + remainingLength
        if (buf.size < totalLen) return null
        val body = buf.copyOfRange(offset, totalLen)
        val rest = buf.copyOfRange(totalLen, buf.size)
        return Pair(MqttPacket(type, flags, body), rest)
    }

    /** Parses a PUBLISH packet body: returns topic, payload, and packetId (if QoS>0). */
    fun parsePublish(body: ByteArray): Triple<String, ByteArray, Int?> {
        val dis = DataInputStream(ByteArrayInputStream(body))
        val topicLen = (dis.readUnsignedByte() shl 8) or dis.readUnsignedByte()
        val topicBytes = ByteArray(topicLen)
        dis.readFully(topicBytes)
        val topic = String(topicBytes)
        var packetId: Int? = null
        // flags bit1-2 = QoS; we passed flags in the packet header
        // This function is called after the caller checks QoS from the header
        // For simplicity, we assume QoS from the packet and the caller passes it
        val payload = body.copyOfRange(body.size - (body.size - dis.read()), body.size)
        return Triple(topic, payload, packetId)
    }

    fun parsePublishFull(body: ByteArray, qos: Int): Triple<String, ByteArray, Int?> {
        val dis = DataInputStream(ByteArrayInputStream(body))
        val topicLen = (dis.readUnsignedByte() shl 8) or dis.readUnsignedByte()
        val topicBytes = ByteArray(topicLen)
        dis.readFully(topicBytes)
        val topic = String(topicBytes)
        var packetId: Int? = null
        if (qos > 0) {
            packetId = (dis.readUnsignedByte() shl 8) or dis.readUnsignedByte()
        }
        val payloadOffset = 2 + topicLen + (if (qos > 0) 2 else 0)
        val payload = body.copyOfRange(payloadOffset, body.size)
        return Triple(topic, payload, packetId)
    }

    fun parseConnectAck(body: ByteArray): Int {
        if (body.size < 2) return -1
        return body[1].toInt() and 0xFF // connect return code
    }

    fun parseSubAck(body: ByteArray): Int {
        if (body.size < 3) return -1
        return body[2].toInt() and 0xFF // granted QoS
    }
}

/**
 * MQTT subscriber: connects to Anker IoT broker over TLS, subscribes to the
 * device telemetry topic, and publishes commands.
 *
 * Ported from charker/internal/anker (mqtt.go).
 */
class AnkerMqttSubscriber(
    private val credentials: MqttCredentials,
    private val deviceSerial: String,
    private val productCode: String,
    var realtimeRefreshAction: () -> Unit = {},
) {
    private var sslSocketField: javax.net.ssl.SSLSocket? = null
    private var inputStream: java.io.DataInputStream? = null
    private var outputStream: java.io.DataOutputStream? = null
    private var keepAliveTimer: kotlinx.coroutines.Job? = null
    private var realtimeRefreshTimer: kotlinx.coroutines.Job? = null
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO + kotlinx.coroutines.SupervisorJob())

    @Volatile private var connected = false
    @Volatile private var subscribed = false

    val isConnected: Boolean get() = connected
    val isSubscribed: Boolean get() = subscribed

    private val subscriptionTopic = "dt/${credentials.appName}/$productCode/$deviceSerial/#"
    private val commandTopic = "cmd/${credentials.appName}/$productCode/$deviceSerial/req"
    private val clientId = credentials.clientId

    suspend fun connect(): Result<Unit> {
        return withContext(Dispatchers.IO) {
        try {
            CloudLog.log("MQTT: 开始连接 endpoint=${credentials.endpoint} clientId=$clientId")
            // Step 1: Build KeyStore with cert + key
            val sslContext = SSLContext.getInstance("TLS")
            val keyStore = KeyStore.getInstance("PKCS12")
            keyStore.load(null, null)
            val certFactory = CertificateFactory.getInstance("X.509")
            val cert = certFactory.generateCertificate(java.io.ByteArrayInputStream(credentials.certificateDer))!!
            keyStore.setKeyEntry(
                "mqtt",
                createPrivateKey(credentials.privateKeyDer, credentials.privateKeyPemType),
                CharArray(0),
                arrayOf(cert),
            )
            val keyManagerFactory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            keyManagerFactory.init(keyStore, CharArray(0))
            val trustManagerFactory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            trustManagerFactory.init(null as KeyStore?)
            sslContext.init(keyManagerFactory.keyManagers, trustManagerFactory.trustManagers, null)
            CloudLog.log("MQTT: KeyStore 构建成功 cert=${credentials.certificateDer.size}B key=${credentials.privateKeyDer.size}B type=${credentials.privateKeyPemType}")

            // Step 2: Connect TLS socket
            val sslSocket = sslContext.socketFactory.createSocket(
                credentials.endpoint, 8883,
            ) as javax.net.ssl.SSLSocket
            sslSocket.soTimeout = 30000
            sslSocketField = sslSocket
            inputStream = java.io.DataInputStream(sslSocket.getInputStream())
            outputStream = java.io.DataOutputStream(sslSocket.getOutputStream())
            CloudLog.log("MQTT: TLS socket 已连接")

            // Step 3: Send CONNECT
            val connectFrame = MqttCodec.encodeConnect(clientId, 60)
            CloudLog.log("MQTT: CONNECT 帧 ${connectFrame.size}B hex=${connectFrame.take(20).joinToString(""){"%02x".format(it.toInt() and 0xFF)}}")
            outputStream!!.write(connectFrame)
            outputStream!!.flush()

            // Step 4: Wait for CONNACK
            val connack = readPacket()
            if (connack == null || connack.type != MqttCodec.PacketType.CONNACK) {
                CloudLog.log("MQTT: CONNACK 未收到 (socket closed)")
                return@withContext Result.failure(IllegalStateException("CONNACK not received (socket closed)"))
            }
            val connackCode = MqttCodec.parseConnectAck(connack.body)
            CloudLog.log("MQTT: CONNACK code=$connackCode")
            if (connackCode != 0) {
                return@withContext Result.failure(IllegalStateException("Connection rejected: $connackCode"))
            }
            connected = true

            // Step 5: Send SUBSCRIBE
            CloudLog.log("MQTT: SUBSCRIBE topic=$subscriptionTopic")
            val subscribeFrame = MqttCodec.encodeSubscribe(1, subscriptionTopic, 0)
            outputStream!!.write(subscribeFrame)
            outputStream!!.flush()

            // Step 6: Wait for SUBACK
            val suback = readPacket()
            if (suback == null || suback.type != MqttCodec.PacketType.SUBACK) {
                CloudLog.log("MQTT: SUBACK 未收到 (socket closed)")
                return@withContext Result.failure(IllegalStateException("SUBACK not received (socket closed)"))
            }
            subscribed = true
            CloudLog.log("MQTT: 连接成功 subscribed=$subscribed")

            // Start keepalive and realtime refresh timers
            startTimers()
            Result.success(Unit)
        } catch (e: Exception) {
            CloudLog.log("MQTT: 异常 ${e.javaClass.name}: ${e.message}")
            disconnect()
            Result.failure(e)
        }
        }
    }

    private fun readPacket(): MqttCodec.MqttPacket? {
        val dis = inputStream ?: return null
        // Read fixed header
        val typeAndFlags = dis.readUnsignedByte().toByte()
        var multiplier = 1
        var remainingLength = 0
        while (true) {
            val b = dis.readUnsignedByte()
            remainingLength += (b and 0x7F) * multiplier
            if ((b and 0x80) == 0) break
            multiplier *= 128
        }
        val body = ByteArray(remainingLength)
        dis.readFully(body)
        val type = MqttCodec.PacketType.values().find {
            it.type == ((typeAndFlags.toInt() and 0xFF) shr 4)
        } ?: return null
        val flags = typeAndFlags.toInt() and 0x0F
        return MqttCodec.MqttPacket(type, flags, body)
    }

    private fun startTimers() {
        keepAliveTimer = scope.launch {
            while (isActive) {
                delay(30_000)
                try {
                    outputStream?.write(MqttCodec.encodePingreq())
                    outputStream?.flush()
                } catch (e: Exception) {
                    // 心跳写失败说明连接已死：主动关闭 socket，让阻塞中的 receiveLoop 立即退出并触发重连
                    CloudLog.log("MQTT: 心跳失败 ${e.message}，关闭 socket")
                    connected = false
                    try { sslSocketField?.close() } catch (_: Exception) {}
                    break
                }
            }
        }
        // Realtime refresh: re-send realtime trigger every 8 seconds (matching Go version)
        realtimeRefreshTimer = scope.launch {
            while (isActive) {
                delay(8_000)
                if (subscribed) {
                    try {
                        realtimeRefreshAction()
                        CloudLog.log("MQTT: 重发realtime trigger")
                    } catch (e: Exception) {
                        CloudLog.log("MQTT: 重发trigger失败 ${e.message}")
                    }
                }
            }
        }
    }

    suspend fun sendCommand(frame: ByteArray): Result<Unit> = withContext(kotlinx.coroutines.Dispatchers.IO) {
        try {
            val publish = MqttCodec.encodePublish(commandTopic, frame)
            outputStream?.write(publish)
            outputStream?.flush()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun receiveLoop(onMessage: (ByteArray) -> Unit): Unit = withContext(kotlinx.coroutines.Dispatchers.IO) {
        while (isActive) {
            try {
                val packet = readPacket() ?: break
                when (packet.type) {
                    MqttCodec.PacketType.PUBLISH -> {
                        val qos = (packet.flags shr 1) and 0x03
                        CloudLog.log("MQTT: PUBLISH body ${packet.body.size}B hex=${packet.body.take(20).joinToString(""){"%02x".format(it.toInt() and 0xFF)}}")
                        val (topic, payload, packetId) = MqttCodec.parsePublishFull(packet.body, qos)
                        CloudLog.log("MQTT: PUBLISH topic=$topic qos=$qos payload=${payload.size}B payloadHex=${payload.take(20).joinToString(""){"%02x".format(it.toInt() and 0xFF)}}")
                        onMessage(payload)
                        if (packetId != null && qos == 1) {
                            outputStream?.write(MqttCodec.encodePuback(packetId))
                            outputStream?.flush()
                        }
                    }
                    MqttCodec.PacketType.DISCONNECT -> break
                    else -> {}
                }
            } catch (e: Exception) {
                break
            }
        }
    }

    fun disconnect() {
        keepAliveTimer?.cancel()
        realtimeRefreshTimer?.cancel()
        try {
            outputStream?.write(MqttCodec.encodeDisconnect())
            outputStream?.flush()
        } catch (e: Exception) {}
        try { sslSocketField?.close() } catch (e: Exception) {}
        sslSocketField = null
        inputStream = null
        outputStream = null
        connected = false
        subscribed = false
    }

    private fun createPrivateKey(keyDer: ByteArray, pemType: String): java.security.PrivateKey {
        return try {
            val keySpec = java.security.spec.PKCS8EncodedKeySpec(keyDer)
            java.security.KeyFactory.getInstance(
                if (pemType.contains("EC")) "EC" else "RSA",
            ).generatePrivate(keySpec)
        } catch (e: Exception) {
            if (pemType.contains("RSA")) {
                val pkcs8Der = wrapPkcs1InPkcs8(keyDer)
                val keySpec = java.security.spec.PKCS8EncodedKeySpec(pkcs8Der)
                java.security.KeyFactory.getInstance("RSA").generatePrivate(keySpec)
            } else {
                throw e
            }
        }
    }

    private fun wrapPkcs1InPkcs8(pkcs1Der: ByteArray): ByteArray {
        val rsaOid = byteArrayOf(
            0x30.toByte(), 0x0D.toByte(),
            0x06.toByte(), 0x09.toByte(),
            0x2A.toByte(), 0x86.toByte(), 0x48.toByte(), 0x86.toByte(), 0xF7.toByte(), 0x0D.toByte(),
            0x01.toByte(), 0x01.toByte(), 0x01.toByte(),
            0x05.toByte(), 0x00.toByte(),
        )
        val version = byteArrayOf(0x02.toByte(), 0x01.toByte(), 0x00.toByte())
        // OCTET STRING wrapper with proper DER length encoding
        val octetString = derEncode(0x04, pkcs1Der)
        val inner = version + rsaOid + octetString + pkcs1Der
        // SEQUENCE wrapper with proper DER length encoding
        return derEncode(0x30, inner)
    }

    /** DER-encodes a TLV: tag + length + value, with long-form length for >127 bytes. */
    private fun derEncode(tag: Byte, value: ByteArray): ByteArray {
        val lenBytes = if (value.size < 128) {
            byteArrayOf(value.size.toByte())
        } else {
            // Long form: 0x80 | numLenBytes, then length bytes (big-endian)
            var temp = value.size
            val lenBuf = ByteArray(4)
            var i = 3
            while (temp > 0 && i >= 0) {
                lenBuf[i] = (temp and 0xFF).toByte()
                temp = temp shr 8
                i--
            }
            val numLenBytes = (3 - i)
            byteArrayOf((0x80 or numLenBytes).toByte()) + lenBuf.copyOfRange(i + 1, 4)
        }
        return byteArrayOf(tag) + lenBytes + value
    }
}
