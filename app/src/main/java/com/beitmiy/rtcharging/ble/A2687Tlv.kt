package com.beitmiy.rtcharging.ble

/**
 * TLV records and typed values of the A2687 payload layer.
 *
 * Ported from charker/internal/a2687 (tlv.go).
 */
data class Tlv(val id: Byte, val value: ByteArray) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Tlv) return false
        return id == other.id && value.contentEquals(other.value)
    }

    override fun hashCode(): Int = 31 * id.hashCode() + value.contentHashCode()
}

/** One decoded typed value (type prefix + body). */
sealed class TypedValue {
    data object Unknown : TypedValue()
    data class Text(val text: String) : TypedValue()
    data class U8(val number: Int) : TypedValue()
    data class U16(val number: Int) : TypedValue()
    data class U32(val number: Long) : TypedValue()
    data class Bytes(val data: ByteArray) : TypedValue()

    companion object {
        private const val TYPED_TEXT = 0x00
        private const val TYPED_U8 = 0x01
        private const val TYPED_U16 = 0x02
        private const val TYPED_U32 = 0x03
        private const val TYPED_BYTES = 0x04

        fun decode(raw: ByteArray): TypedValue {
            if (raw.isEmpty()) return Unknown
            val typ = raw[0].toInt() and 0xFF
            val body = raw.copyOfRange(1, raw.size)
            return when (typ) {
                TYPED_TEXT -> Text(String(body).replace('\u0000'.code.toChar(), ' ').trim('.'))
                TYPED_U8 -> if (body.isNotEmpty()) U8(body[0].toInt() and 0xFF) else Unknown
                TYPED_U16 -> if (body.size >= 2) U16((body[0].toInt() and 0xFF) or ((body[1].toInt() and 0xFF) shl 8)) else Unknown
                TYPED_U32 -> if (body.size >= 4) U32(((body[0].toLong() and 0xFF) or ((body[1].toLong() and 0xFF) shl 8) or ((body[2].toLong() and 0xFF) shl 16) or ((body[3].toLong() and 0xFF) shl 24))) else Unknown
                TYPED_BYTES -> Bytes(body)
                else -> Unknown
            }
        }

        fun encode(value: TypedValue): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            when (value) {
                is Text -> {
                    out.write(TYPED_TEXT)
                    out.write(value.text.toByteArray(Charsets.UTF_8))
                }
                is Bytes -> {
                    out.write(TYPED_BYTES)
                    out.write(value.data)
                }
                is U8 -> {
                    out.write(TYPED_U8)
                    out.write(value.number and 0xFF)
                }
                is U16 -> {
                    out.write(TYPED_U16)
                    out.write(value.number and 0xFF)
                    out.write((value.number shr 8) and 0xFF)
                }
                is U32 -> {
                    out.write(TYPED_U32)
                    var v = value.number
                    repeat(4) { out.write((v and 0xFF).toInt()); v = v shr 8 }
                }
                Unknown -> {}
            }
            return out.toByteArray()
        }
    }
}

object TlvCodec {
    /** Serialises records in order; lengths truncated to one byte. */
    fun encode(vararg records: Tlv): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        for (r in records) {
            out.write(r.id.toInt() and 0xFF)
            out.write(r.value.size and 0xFF)
            out.write(r.value)
        }
        return out.toByteArray()
    }

    /** Strictly parses TLVs from [offset]; any truncated record fails (null). */
    fun decode(data: ByteArray, offset: Int = 0): List<Tlv>? {
        val records = mutableListOf<Tlv>()
        var i = offset
        while (i < data.size) {
            if (i + 2 > data.size) return null
            val id = data[i]
            val length = data[i + 1].toInt() and 0xFF
            if (i + 2 + length > data.size) return null
            records.add(Tlv(id, data.copyOfRange(i + 2, i + 2 + length)))
            i += 2 + length
        }
        return records
    }
}

/**
 * A decrypted payload: optional leading status byte plus TLV fields.
 * Device responses prefix the TLV list with 0x00 (OK); requests do not.
 */
data class Payload(
    val status: Byte?,
    val fields: List<Tlv>,
) {
    val isOk: Boolean get() = status == null || (status.toInt() and 0xFF) == 0

    fun field(id: Byte): ByteArray? = fields.firstOrNull { it.id == id }?.value

    fun typed(id: Byte): TypedValue? = field(id)?.let { TypedValue.decode(it) }

    companion object {
        /**
         * Status-byte heuristic: (1) leading 0x00 whose remainder parses as TLVs;
         * (2) whole buffer parses (request shape); (3) buffer after the first
         * byte parses (status = first byte); (4) failure.
         */
        fun parse(data: ByteArray): Payload? {
            if (data.isEmpty()) return Payload(null, emptyList())
            if ((data[0].toInt() and 0xFF) == 0x00) {
                val fields = TlvCodec.decode(data, 1) ?: return null
                return Payload(0x00.toByte(), fields)
            }
            val whole = TlvCodec.decode(data) ?: return null
            if (whole.isNotEmpty()) return Payload(null, whole)
            val after = TlvCodec.decode(data, 1) ?: return null
            return Payload(data[0], after)
        }
    }
}
