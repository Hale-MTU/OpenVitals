package tech.mmarca.openvitals.data.mirror.codec

/** A stored record body that cannot be read: cut short, or written by a newer format. */
internal class MirrorPayloadException(message: String) : IllegalStateException(message)

/**
 * Writes a record body. Whole numbers are variable-length, so a small value or a small step from
 * the value before it costs one byte; a `Double` keeps all 64 bits, because the copy must hand
 * back the number Health Connect gave.
 */
internal class BinaryWriter(capacity: Int = 32) {
    private var buffer = ByteArray(capacity)
    private var size = 0

    private fun ensure(extra: Int) {
        if (size + extra > buffer.size) buffer = buffer.copyOf(maxOf(buffer.size * 2, size + extra))
    }

    fun byte(value: Int) {
        ensure(1)
        buffer[size++] = value.toByte()
    }

    /** A non-negative number, seven bits to a byte. */
    fun unsigned(value: Long) {
        ensure(MaxVarLongBytes)
        var rest = value
        while (rest and 0x7FL.inv() != 0L) {
            buffer[size++] = ((rest and 0x7F) or 0x80).toByte()
            rest = rest ushr 7
        }
        buffer[size++] = rest.toByte()
    }

    /** Any number; one near zero, either side, stays short. */
    fun long(value: Long) = unsigned((value shl 1) xor (value shr 63))

    fun int(value: Int) = long(value.toLong())

    fun count(value: Int) = unsigned(value.toLong())

    fun bool(value: Boolean) = byte(if (value) 1 else 0)

    fun double(value: Double) {
        ensure(8)
        val bits = value.toRawBits()
        for (shift in 56 downTo 0 step 8) buffer[size++] = (bits ushr shift).toByte()
    }

    fun float(value: Float) {
        ensure(4)
        val bits = value.toRawBits()
        for (shift in 24 downTo 0 step 8) buffer[size++] = (bits ushr shift).toByte()
    }

    fun string(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        count(bytes.size)
        ensure(bytes.size)
        bytes.copyInto(buffer, size)
        size += bytes.size
    }

    fun nullableString(value: String?) {
        bool(value != null)
        if (value != null) string(value)
    }

    fun nullableDouble(value: Double?) {
        bool(value != null)
        if (value != null) double(value)
    }

    fun nullableFloat(value: Float?) {
        bool(value != null)
        if (value != null) float(value)
    }

    fun nullableInt(value: Int?) {
        bool(value != null)
        if (value != null) int(value)
    }

    fun toByteArray(): ByteArray = buffer.copyOf(size)

    private companion object {
        const val MaxVarLongBytes = 10
    }
}

/** Reads what [BinaryWriter] wrote, in the same order. */
internal class BinaryReader(private val bytes: ByteArray) {
    private var position = 0

    private fun need(count: Int) {
        if (count < 0 || position + count > bytes.size) {
            throw MirrorPayloadException("record body ends at ${bytes.size}, needed ${position + count}")
        }
    }

    fun byte(): Int {
        need(1)
        return bytes[position++].toInt() and 0xFF
    }

    fun unsigned(): Long {
        var result = 0L
        var shift = 0
        while (true) {
            val next = byte()
            result = result or ((next and 0x7F).toLong() shl shift)
            if (next and 0x80 == 0) return result
            shift += 7
            if (shift > 63) throw MirrorPayloadException("number longer than 64 bits")
        }
    }

    fun long(): Long {
        val raw = unsigned()
        return (raw ushr 1) xor -(raw and 1)
    }

    fun int(): Int = long().toInt()

    /** A list length. Checked against what is left, so a broken body cannot ask for a huge list. */
    fun count(): Int {
        val value = unsigned()
        if (value < 0 || value > bytes.size - position) {
            throw MirrorPayloadException("list of $value entries in ${bytes.size - position} bytes")
        }
        return value.toInt()
    }

    fun bool(): Boolean = byte() != 0

    fun double(): Double {
        need(8)
        var bits = 0L
        repeat(8) { bits = (bits shl 8) or (bytes[position++].toLong() and 0xFF) }
        return Double.fromBits(bits)
    }

    fun float(): Float {
        need(4)
        var bits = 0
        repeat(4) { bits = (bits shl 8) or (bytes[position++].toInt() and 0xFF) }
        return Float.fromBits(bits)
    }

    fun string(): String {
        val length = count()
        need(length)
        return String(bytes, position, length, Charsets.UTF_8).also { position += length }
    }

    fun nullableString(): String? = if (bool()) string() else null

    fun nullableDouble(): Double? = if (bool()) double() else null

    fun nullableFloat(): Float? = if (bool()) float() else null

    fun nullableInt(): Int? = if (bool()) int() else null
}
