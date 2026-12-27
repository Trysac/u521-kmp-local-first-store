package io.github.trysac.kmp_local_first_store

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.zip.CRC32

/** Result of replaying a log: the state and the length of its valid prefix. */
internal class Replayed(
    val state: Map<String, String>,
    val goodLength: Int,
)

/**
 * Log format: a sequence of frames, one per transaction.
 * A frame is: int payload length, payload, int CRC32 of the payload.
 * A payload is: int entry count, then per entry a type byte (1 put, 0 remove),
 * the key and, for a put, the value, each as an int byte length and UTF-8 bytes.
 */
internal object LogCodec {
    private const val OP_PUT = 1
    private const val OP_REMOVE = 0
    private const val INT_BYTES = 4
    private const val FRAME_OVERHEAD = 2 * INT_BYTES

    private class Malformed : Exception()

    fun frame(
        writes: Map<String, String?>,
        maxFrameBytes: Int,
    ): ByteArray {
        val body = ByteArrayOutputStream()
        val out = DataOutputStream(body)
        out.writeInt(writes.size)
        for ((key, value) in writes) {
            out.writeByte(if (value == null) OP_REMOVE else OP_PUT)
            writeText(out, key)
            if (value != null) {
                writeText(out, value)
            }
        }
        val payload = body.toByteArray()
        if (payload.size > maxFrameBytes) {
            throw StoreException("frame_too_large", "transaction exceeds $maxFrameBytes bytes")
        }
        val crc = CRC32()
        crc.update(payload)
        return ByteBuffer
            .allocate(FRAME_OVERHEAD + payload.size)
            .putInt(payload.size)
            .put(payload)
            .putInt(crc.value.toInt())
            .array()
    }

    fun replay(bytes: ByteArray): Replayed {
        val state = HashMap<String, String>()
        var offset = 0
        while (true) {
            val next = replayFrame(bytes, offset, state) ?: break
            offset = next
        }
        return Replayed(state, offset)
    }

    private fun replayFrame(
        bytes: ByteArray,
        offset: Int,
        state: MutableMap<String, String>,
    ): Int? {
        val end = frameEnd(bytes, offset) ?: return null
        val entries = parse(ByteBuffer.wrap(bytes, offset + INT_BYTES, end - offset - FRAME_OVERHEAD))
        entries?.forEach { (key, value) ->
            if (value == null) {
                state.remove(key)
            } else {
                state[key] = value
            }
        }
        return if (entries == null) null else end
    }

    private fun writeText(
        out: DataOutputStream,
        text: String,
    ) {
        val raw = text.toByteArray(StandardCharsets.UTF_8)
        out.writeInt(raw.size)
        out.write(raw)
    }

    private fun frameEnd(
        bytes: ByteArray,
        offset: Int,
    ): Int? {
        if (bytes.size - offset < FRAME_OVERHEAD) {
            return null
        }
        val buffer = ByteBuffer.wrap(bytes)
        val length = buffer.getInt(offset)
        val fits = length >= 0 && length <= bytes.size - offset - FRAME_OVERHEAD
        val crc = CRC32()
        if (fits) {
            crc.update(bytes, offset + INT_BYTES, length)
        }
        val valid = fits && crc.value.toInt() == buffer.getInt(offset + INT_BYTES + length)
        return if (valid) offset + FRAME_OVERHEAD + length else null
    }

    private fun parse(buffer: ByteBuffer): List<Pair<String, String?>>? =
        try {
            readEntries(buffer)
        } catch (ignored: Malformed) {
            null
        }

    private fun readEntries(buffer: ByteBuffer): List<Pair<String, String?>> {
        val count = readInt(buffer)
        if (count < 0 || count > buffer.remaining()) {
            fail()
        }
        val entries = ArrayList<Pair<String, String?>>()
        repeat(count) {
            if (!buffer.hasRemaining()) {
                fail()
            }
            val type = buffer.get().toInt()
            val key = readText(buffer)
            if (type != OP_PUT && type != OP_REMOVE) {
                fail()
            }
            entries.add(key to if (type == OP_PUT) readText(buffer) else null)
        }
        if (buffer.hasRemaining()) {
            fail()
        }
        return entries
    }

    private fun readInt(buffer: ByteBuffer): Int {
        if (buffer.remaining() < INT_BYTES) {
            fail()
        }
        return buffer.getInt()
    }

    private fun readText(buffer: ByteBuffer): String {
        val length = readInt(buffer)
        if (length < 0 || length > buffer.remaining()) {
            fail()
        }
        val raw = ByteArray(length)
        buffer.get(raw)
        return String(raw, StandardCharsets.UTF_8)
    }

    private fun fail(): Nothing = throw Malformed()
}
