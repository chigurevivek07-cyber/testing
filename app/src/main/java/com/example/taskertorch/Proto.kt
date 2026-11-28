package com.example.taskertorch

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/*
 * A very small "protobuf" reader and writer. The Android TV remote connection sends its
 * messages in the protobuf format. Only the few field types the TV needs are supported
 * (numbers, text, raw bytes and messages inside messages), so no extra library is needed.
 */

/** Builds one protobuf message. */
class ProtoWriter {
    private val out = ByteArrayOutputStream()

    private fun writeVarint(value: Long) {
        var v = value
        while ((v and 0x7FL.inv()) != 0L) {
            out.write(((v and 0x7F) or 0x80).toInt())
            v = v ushr 7
        }
        out.write(v.toInt())
    }

    private fun tag(field: Int, wireType: Int) = writeVarint(((field shl 3) or wireType).toLong())

    fun int(field: Int, value: Int): ProtoWriter {
        tag(field, 0)
        writeVarint(value.toLong())
        return this
    }

    fun bytes(field: Int, data: ByteArray): ProtoWriter {
        tag(field, 2)
        writeVarint(data.size.toLong())
        out.write(data, 0, data.size)
        return this
    }

    fun string(field: Int, text: String): ProtoWriter = bytes(field, text.toByteArray(Charsets.UTF_8))

    /** A message inside this message. */
    fun message(field: Int, build: ProtoWriter.() -> Unit): ProtoWriter {
        val inner = ProtoWriter().apply(build)
        return bytes(field, inner.toByteArray())
    }

    fun toByteArray(): ByteArray = out.toByteArray()
}

/** One field read from a protobuf message. [value] is for numbers, [bytes] for text and nested messages. */
class ProtoField(val number: Int, val value: Long, val bytes: ByteArray?)

/** Reads a protobuf message into a list of fields. */
class ProtoReader(private val data: ByteArray) {
    private var pos = 0

    fun fields(): List<ProtoField> {
        val result = ArrayList<ProtoField>()
        while (pos < data.size) {
            val tag = readVarint()
            val number = (tag ushr 3).toInt()
            val wireType = (tag and 7).toInt()
            when (wireType) {
                0 -> result.add(ProtoField(number, readVarint(), null))
                2 -> {
                    val length = readVarint().toInt()
                    if (length < 0 || pos + length > data.size) throw IOException("Bad message from TV")
                    result.add(ProtoField(number, 0, data.copyOfRange(pos, pos + length)))
                    pos += length
                }
                1 -> skip(8)
                5 -> skip(4)
                else -> throw IOException("Unsupported field type $wireType")
            }
        }
        return result
    }

    private fun skip(count: Int) {
        if (pos + count > data.size) throw IOException("Bad message from TV")
        pos += count
    }

    private fun readVarint(): Long {
        var result = 0L
        var shift = 0
        while (true) {
            if (pos >= data.size || shift > 63) throw IOException("Bad message from TV")
            val b = data[pos++].toInt()
            result = result or ((b and 0x7F).toLong() shl shift)
            if ((b and 0x80) == 0) return result
            shift += 7
        }
    }
}

fun List<ProtoField>.find(number: Int): ProtoField? = firstOrNull { it.number == number }

/** The TV sends and expects each message after its length (a "varint" number). */
object ProtoFraming {
    private const val MAX_MESSAGE_BYTES = 1_000_000

    fun write(out: OutputStream, message: ByteArray) {
        val frame = ByteArrayOutputStream()
        var length = message.size
        while ((length and 0x7F.inv()) != 0) {
            frame.write((length and 0x7F) or 0x80)
            length = length ushr 7
        }
        frame.write(length)
        frame.write(message, 0, message.size)
        out.write(frame.toByteArray())
        out.flush()
    }

    fun read(input: InputStream): ByteArray {
        var length = 0
        var shift = 0
        while (true) {
            val b = input.read()
            if (b < 0) throw EOFException("The TV closed the connection")
            length = length or ((b and 0x7F) shl shift)
            if ((b and 0x80) == 0) break
            shift += 7
            if (shift > 28) throw IOException("Bad message length from TV")
        }
        if (length < 0 || length > MAX_MESSAGE_BYTES) throw IOException("Bad message length from TV")

        val buffer = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(buffer, read, length - read)
            if (n < 0) throw EOFException("The TV closed the connection")
            read += n
        }
        return buffer
    }
}
