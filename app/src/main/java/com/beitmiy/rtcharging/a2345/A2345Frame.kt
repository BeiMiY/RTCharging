package com.beitmiy.rtcharging.a2345

import java.io.ByteArrayOutputStream

/**
 * A2345 FF09 frame codec: FF 09 header, uint16LE length, version/speaker/group,
 * uint16BE message type, optional increment, TLV fields, XOR checksum.
 *
 * Ported from charker/internal/a2345 (frame.go).
 */
object A2345FrameCodec {
    const val PROTOCOL_VERSION = 0x03
    const val MIN_FRAME_LENGTH = 10
    const val MAX_FRAME_LENGTH = 2048
    val HEADER = byteArrayOf(0xFF.toByte(), 0x09)

    data class Frame(
        val version: Byte,
        val speaker: Byte,
        val group: Byte,
        val messageType: Int,
        val increment: Byte?,
        val fields: List<Tlv>,
        val encodedLength: Int,
    )

    data class Tlv(val id: Byte, val raw: ByteArray) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Tlv) return false
            return id == other.id && raw.contentEquals(other.raw)
        }
        override fun hashCode(): Int = 31 * id.hashCode() + raw.contentHashCode()
    }

    fun checksum(bytes: ByteArray): Byte {
        var c = 0
        for (b in bytes) c = c xor (b.toInt() and 0xFF)
        return c.toByte()
    }

    fun decode(bytes: ByteArray): Frame? {
        if (bytes.size < MIN_FRAME_LENGTH) return null
        if (bytes.size > MAX_FRAME_LENGTH) return null
        if (bytes[0] != HEADER[0] || bytes[1] != HEADER[1]) return null
        val encodedLength = (bytes[2].toInt() and 0xFF) or ((bytes[3].toInt() and 0xFF) shl 8)
        if (encodedLength < MIN_FRAME_LENGTH || encodedLength > MAX_FRAME_LENGTH) return null
        if (encodedLength != bytes.size) return null
        if (bytes[4] != PROTOCOL_VERSION.toByte()) return null
        val computed = checksum(bytes.copyOfRange(0, bytes.size - 1))
        if (computed != bytes[bytes.size - 1]) return null

        var offset = 9
        var increment: Byte? = null
        if (offset < bytes.size - 1 && (bytes[offset].toInt() and 0xFF) < 0xA0) {
            increment = bytes[offset]
            offset++
        }
        val fields = mutableListOf<Tlv>()
        val fieldsEnd = bytes.size - 1
        while (offset < fieldsEnd) {
            if (offset + 2 > fieldsEnd) return null
            val id = bytes[offset]
            val valueStart = offset + 2
            val valueEnd = valueStart + (bytes[offset + 1].toInt() and 0xFF)
            if (valueEnd > fieldsEnd) return null
            fields.add(Tlv(id, bytes.copyOfRange(valueStart, valueEnd)))
            offset = valueEnd
        }
        return Frame(
            version = bytes[4],
            speaker = bytes[5],
            group = bytes[6],
            messageType = ((bytes[7].toInt() and 0xFF) shl 8) or (bytes[8].toInt() and 0xFF),
            increment = increment,
            fields = fields,
            encodedLength = encodedLength,
        )
    }

    fun encode(messageType: Int, fields: List<Tlv>, increment: Byte? = null): ByteArray {
        val body = java.io.ByteArrayOutputStream()
        // Write each byte individually to avoid write(byte[]) overload resolution issues
        body.write(0xFF.toInt() and 0xFF)
        body.write(0x09)
        // placeholder length (will be fixed)
        body.write(0)
        body.write(0)
        body.write(PROTOCOL_VERSION)
        body.write(0x00) // speaker = app
        body.write(0x0F) // group = session
        body.write((messageType shr 8) and 0xFF)
        body.write(messageType and 0xFF)
        increment?.let { body.write(it.toInt() and 0xFF) }
        for (f in fields) {
            body.write(f.id.toInt() and 0xFF)
            body.write(f.raw.size and 0xFF)
            body.write(f.raw)
        }
        val bodyBytes = body.toByteArray()
        val length = bodyBytes.size + 1 // + checksum
        bodyBytes[2] = (length and 0xFF).toByte()
        bodyBytes[3] = ((length shr 8) and 0xFF).toByte()
        val checksum = checksum(bodyBytes)
        return bodyBytes + byteArrayOf(checksum)
    }
}

class A2345Reassembler {
    private val buffer = ByteArrayOutputStream()
    var droppedBytes = 0
        private set
    var rejectedFrames = 0
        private set

    fun append(chunk: ByteArray): List<A2345FrameCodec.Frame> {
        buffer.write(chunk)
        val data = buffer.toByteArray()
        val frames = mutableListOf<A2345FrameCodec.Frame>()
        var offset = 0
        while (true) {
            val start = resyncIndex(data, offset)
            if (start < 0) {
                droppedBytes += data.size - offset
                buffer.reset()
                return frames
            }
            if (start > offset) {
                droppedBytes += start - offset
                offset = start
            }
            if (data.size - offset < 4) break
            val length = (data[offset + 2].toInt() and 0xFF) or ((data[offset + 3].toInt() and 0xFF) shl 8)
            if (length < A2345FrameCodec.MIN_FRAME_LENGTH || length > A2345FrameCodec.MAX_FRAME_LENGTH) {
                droppedBytes += 2
                offset += 2
                rejectedFrames++
                continue
            }
            if (data.size - offset < length) break
            val candidate = data.copyOfRange(offset, offset + length)
            offset += length
            val frame = A2345FrameCodec.decode(candidate)
            if (frame != null) {
                frames.add(frame)
            } else {
                rejectedFrames++
            }
        }
        buffer.reset()
        if (offset < data.size) buffer.write(data, offset, data.size - offset)
        return frames
    }

    private fun resyncIndex(data: ByteArray, from: Int): Int {
        var i = from
        while (i + 1 < data.size) {
            if (data[i] == 0xFF.toByte() && data[i + 1] == 0x09.toByte()) return i
            i++
        }
        if (data.isNotEmpty() && data[data.size - 1] == 0xFF.toByte()) return data.size - 1
        return -1
    }

    fun reset() = buffer.reset()
}
