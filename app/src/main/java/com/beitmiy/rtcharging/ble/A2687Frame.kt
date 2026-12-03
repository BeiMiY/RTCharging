package com.beitmiy.rtcharging.ble

import java.io.ByteArrayOutputStream

/**
 * One A2687 frame: FF 09 header, little-endian length, pattern (version,
 * slave, group), raw command word, payload, trailing XOR checksum.
 *
 * Ported from charker/internal/a2687 (frame.go).
 */
data class A2687Frame(
    val version: Byte,
    val slave: Byte,
    val group: Byte,
    val rawCommand: Int,
    val payload: ByteArray,
) {
    val opcode: Int get() = rawCommand and A2687Protocol.OPCODE_MASK

    val isEncrypted: Boolean get() = rawCommand and A2687Protocol.FLAG_ENCRYPTED != 0
    val isResponse: Boolean get() = rawCommand and A2687Protocol.FLAG_RESPONSE != 0
    val isFromDevice: Boolean get() = slave.toInt() != A2687Protocol.SPEAKER_APP || isResponse

    companion object {
        private val HEADER0 = 0xFF.toByte()
        private val HEADER1 = 0x09.toByte()
        private val PROTOCOL_VERSION = 0x03.toByte()

        fun encode(group: Byte, opcode: Int, encrypted: Boolean, response: Boolean, payload: ByteArray): ByteArray {
            val raw = opcode or
                (if (encrypted) A2687Protocol.FLAG_ENCRYPTED else 0) or
                (if (response) A2687Protocol.FLAG_RESPONSE else 0)
            val length = A2687Protocol.OVERHEAD + payload.size
            val out = ByteArrayOutputStream(length + 1)
            out.write(HEADER0.toInt())
            out.write(HEADER1.toInt())
            out.write(length and 0xFF)
            out.write(length shr 8)
            out.write(PROTOCOL_VERSION.toInt())
            out.write(A2687Protocol.SPEAKER_APP)
            out.write(group.toInt())
            out.write(raw shr 8)
            out.write(raw and 0xFF)
            out.write(payload)
            // XOR checksum over every preceding byte.
            var checksum = 0
            for (b in out.toByteArray()) checksum = checksum xor (b.toInt() and 0xFF)
            out.write(checksum and 0xFF)
            return out.toByteArray()
        }

        /** Strictly validates and decodes one complete frame. */
        fun decode(bytes: ByteArray): A2687Frame? {
            if (bytes.size < A2687Protocol.OVERHEAD) return null
            if (bytes.size > A2687Protocol.MAX_FRAME_LENGTH) return null
            if (bytes[0] != HEADER0 || bytes[1] != HEADER1) return null
            val encodedLength = (bytes[2].toInt() and 0xFF) or ((bytes[3].toInt() and 0xFF) shl 8)
            if (encodedLength != bytes.size) return null
            if (bytes[4] != PROTOCOL_VERSION) return null
            var computed = 0
            for (i in 0 until bytes.size - 1) computed = computed xor (bytes[i].toInt() and 0xFF)
            if (computed != (bytes[bytes.size - 1].toInt() and 0xFF)) return null
            val rawCommand = ((bytes[7].toInt() and 0xFF) shl 8) or (bytes[8].toInt() and 0xFF)
            return A2687Frame(
                version = bytes[4],
                slave = bytes[5],
                group = bytes[6],
                rawCommand = rawCommand,
                payload = bytes.copyOfRange(9, bytes.size - 1),
            )
        }
    }
}

/**
 * Turns the raw GATT notification stream into whole frames. Splits, packs and
 * resynchronises on FF 09 like the Go FrameReassembler.
 */
class A2687Reassembler {
    private val buf = ByteArrayOutputStream()
    var droppedBytes = 0
        private set
    var rejectedFrames = 0
        private set

    fun append(chunk: ByteArray): List<A2687Frame> {
        buf.write(chunk)
        val data = buf.toByteArray()
        val frames = mutableListOf<A2687Frame>()
        var offset = 0
        while (true) {
            val start = resyncIndex(data, offset)
            if (start < 0) {
                droppedBytes += data.size - offset
                buf.reset()
                return frames
            }
            if (start > offset) {
                droppedBytes += start - offset
                offset = start
            }
            if (data.size - offset < 4) break
            val length = (data[offset + 2].toInt() and 0xFF) or ((data[offset + 3].toInt() and 0xFF) shl 8)
            if (length < A2687Protocol.OVERHEAD || length > A2687Protocol.MAX_FRAME_LENGTH) {
                droppedBytes += 2
                offset += 2
                rejectedFrames++
                continue
            }
            if (data.size - offset < length) break
            val candidate = data.copyOfRange(offset, offset + length)
            offset += length
            val frame = A2687Frame.decode(candidate)
            if (frame != null) {
                frames.add(frame)
            } else {
                rejectedFrames++
            }
        }
        // Keep the remainder for the next chunk.
        buf.reset()
        if (offset < data.size) buf.write(data, offset, data.size - offset)
        return frames
    }

    private fun resyncIndex(data: ByteArray, from: Int): Int {
        var i = from
        while (i + 1 < data.size) {
            if (data[i] == 0xFF.toByte() && data[i + 1] == 0x09.toByte()) return i
            i++
        }
        if (data.size > 0 && data[data.size - 1] == 0xFF.toByte()) return data.size - 1
        return -1
    }

    fun reset() = buf.reset()
}
