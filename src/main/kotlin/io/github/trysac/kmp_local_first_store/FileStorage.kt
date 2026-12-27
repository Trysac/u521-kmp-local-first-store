package io.github.trysac.kmp_local_first_store

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/**
 * [Storage] backed by an append-only log file. Each transaction is one frame with a length and a
 * CRC32, flushed to disk before it becomes visible. Opening replays the frames and truncates a
 * torn tail, so a stop at any byte loses no committed transaction.
 *
 * This is the only JVM-specific part of the library. Call [close] when done.
 *
 * @param path log file, created when missing
 * @param maxFrameBytes largest accepted transaction payload
 */
public class FileStorage(
    path: Path,
    private val maxFrameBytes: Int = DEFAULT_MAX_FRAME_BYTES,
) : Storage {
    private val log: FileChannel = openChannel(path)
    private var end: Long = 0L
    private val state: StateMap = recover(path)

    override suspend fun get(key: String): String? = state.get(key)

    override suspend fun keys(prefix: String): List<String> = state.keys(prefix)

    override suspend fun <T> transaction(block: (StorageTransaction) -> T): T = state.transaction(::append, block)

    override fun close() {
        log.close()
    }

    private fun recover(path: Path): StateMap {
        try {
            val replayed = LogCodec.replay(Files.readAllBytes(path))
            log.truncate(replayed.goodLength.toLong())
            end = replayed.goodLength.toLong()
            return StateMap(replayed.state)
        } catch (e: IOException) {
            log.close()
            throw StoreException("io_error", "cannot recover the log", e)
        }
    }

    private fun append(writes: Map<String, String?>) {
        val frame = LogCodec.frame(writes, maxFrameBytes)
        try {
            val buffer = ByteBuffer.wrap(frame)
            var position = end
            while (buffer.hasRemaining()) {
                position += log.write(buffer, position)
            }
            log.force(true)
            end = position
        } catch (e: IOException) {
            throw StoreException("io_error", "cannot append to the log", e)
        }
    }

    private companion object {
        const val DEFAULT_MAX_FRAME_BYTES = 16 * 1024 * 1024

        fun openChannel(path: Path): FileChannel {
            try {
                return FileChannel.open(
                    path,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.READ,
                    StandardOpenOption.WRITE,
                )
            } catch (e: IOException) {
                throw StoreException("io_error", "cannot open the log", e)
            }
        }
    }
}
