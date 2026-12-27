package app.pwhs.universalantisplit.engine.aab

import java.nio.charset.StandardCharsets

/**
 * Minimal, zero-dependency Protocol Buffers wire-format reader for decoding
 * Android App Bundle (.aab) protobuf files (`resources.pb`, proto XMLs).
 */
internal class ProtoWireReader(
    private val data: ByteArray,
    private var pos: Int = 0,
    private val limit: Int = data.size,
) {
    val hasRemaining: Boolean
        get() = pos < limit

    fun readTag(): Int {
        if (pos >= limit) return 0
        return readVarint32()
    }

    fun readVarint32(): Int = readVarint64().toInt()

    fun readVarint64(): Long {
        var result = 0L
        var shift = 0
        while (pos < limit) {
            val b = data[pos++].toInt() and 0xFF
            result = result or ((b and 0x7F).toLong() shl shift)
            if ((b and 0x80) == 0) return result
            shift += 7
            if (shift >= 64) error("Malformed varint in protobuf stream")
        }
        error("Unexpected EOF while reading varint")
    }

    fun readBool(): Boolean = readVarint64() != 0L

    fun readFixed32(): Int {
        if (pos + 4 > limit) error("Unexpected EOF while reading fixed32")
        val b0 = data[pos++].toInt() and 0xFF
        val b1 = data[pos++].toInt() and 0xFF
        val b2 = data[pos++].toInt() and 0xFF
        val b3 = data[pos++].toInt() and 0xFF
        return b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
    }

    fun readFloat(): Float = java.lang.Float.intBitsToFloat(readFixed32())

    fun readFixed64(): Long {
        if (pos + 8 > limit) error("Unexpected EOF while reading fixed64")
        var result = 0L
        for (i in 0 until 8) {
            result = result or ((data[pos++].toLong() and 0xFFL) shl (i * 8))
        }
        return result
    }

    fun readBytes(): ByteArray {
        val len = readVarint32()
        if (len < 0 || pos + len > limit) error("Invalid length-delimited field size: $len")
        val out = data.copyOfRange(pos, pos + len)
        pos += len
        return out
    }

    fun readString(): String {
        val len = readVarint32()
        if (len < 0 || pos + len > limit) error("Invalid string length: $len")
        val str = String(data, pos, len, StandardCharsets.UTF_8)
        pos += len
        return str
    }

    fun readMessage(): ProtoWireReader {
        val len = readVarint32()
        if (len < 0 || pos + len > limit) error("Invalid submessage length: $len")
        val child = ProtoWireReader(data, pos, pos + len)
        pos += len
        return child
    }

    fun skipField(wireType: Int) {
        when (wireType) {
            WIRE_VARINT -> readVarint64()
            WIRE_FIXED64 -> {
                if (pos + 8 > limit) error("EOF skipping fixed64")
                pos += 8
            }
            WIRE_LENGTH_DELIMITED -> {
                val len = readVarint32()
                if (len < 0 || pos + len > limit) error("EOF skipping length-delimited")
                pos += len
            }
            WIRE_FIXED32 -> {
                if (pos + 4 > limit) error("EOF skipping fixed32")
                pos += 4
            }
            else -> error("Unsupported protobuf wire type: $wireType")
        }
    }

    companion object {
        const val WIRE_VARINT = 0
        const val WIRE_FIXED64 = 1
        const val WIRE_LENGTH_DELIMITED = 2
        const val WIRE_FIXED32 = 5

        fun fieldNumber(tag: Int): Int = tag ushr 3
        fun wireType(tag: Int): Int = tag and 0x07
    }
}
