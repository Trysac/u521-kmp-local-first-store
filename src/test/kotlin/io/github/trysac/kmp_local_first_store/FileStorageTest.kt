package io.github.trysac.kmp_local_first_store

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.CRC32

/** Tests of the file log and of the transaction semantics. */
class FileStorageTest {
    @TempDir
    lateinit var dir: Path

    private suspend fun Storage.write(vararg changes: Pair<String, String?>) {
        transaction { tx ->
            for ((key, value) in changes) {
                if (value == null) tx.remove(key) else tx.put(key, value)
            }
        }
    }

    private suspend fun Storage.dump(): Map<String, String> = keys("").associateWith { requireNotNull(get(it)) }

    private fun rawFrame(payload: ByteArray): ByteArray {
        val crc = CRC32()
        crc.update(payload)
        return ByteBuffer
            .allocate(8 + payload.size)
            .putInt(payload.size)
            .put(payload)
            .putInt(crc.value.toInt())
            .array()
    }

    @Test
    fun `a log cut at any byte reopens without loss`() =
        runBlocking {
            val full = dir.resolve("full.log")
            val model = mutableMapOf<String, String>()
            val checkpoints = mutableListOf<Pair<Long, Map<String, String>>>()
            val steps: List<List<Pair<String, String?>>> =
                listOf(
                    listOf("a" to "1", "b" to "h\u00e9llo \u2713"),
                    listOf("a" to "2"),
                    listOf("b" to null, "c" to "x".repeat(50)),
                    listOf("d" to ""),
                )
            FileStorage(full).use { storage ->
                for (step in steps) {
                    storage.write(*step.toTypedArray())
                    for ((key, value) in step) {
                        if (value == null) model.remove(key) else model[key] = value
                    }
                    checkpoints.add(Files.size(full) to model.toMap())
                }
            }
            val bytes = Files.readAllBytes(full)
            val cut = dir.resolve("cut.log")
            for (length in 0..bytes.size) {
                Files.write(cut, bytes.copyOf(length))
                val expected = checkpoints.lastOrNull { it.first <= length }?.second ?: emptyMap()
                FileStorage(cut).use { reopened ->
                    assertEquals(expected, reopened.dump(), "cut at $length")
                    reopened.write("z" to "after")
                }
                FileStorage(
                    cut,
                ).use { assertEquals(expected + ("z" to "after"), it.dump(), "append after cut at $length") }
            }
        }

    @Test
    fun `committed data survives a reopen and keys are sorted by prefix`() =
        runBlocking {
            val path = dir.resolve("a.log")
            FileStorage(path).use {
                it.write("p/2" to "b", "p/1" to "a", "q/1" to "c")
                assertEquals(listOf("p/1", "p/2"), it.keys("p/"))
            }
            FileStorage(path).use {
                assertEquals("a", it.get("p/1"))
                assertNull(it.get("zzz"))
            }
        }

    @Test
    fun `a failing transaction block leaves nothing behind`() =
        runBlocking {
            val path = dir.resolve("b.log")
            FileStorage(path).use { storage ->
                storage.write("a" to "1")
                val size = Files.size(path)
                assertThrows<IllegalStateException> {
                    storage.transaction { tx ->
                        tx.put("a", "2")
                        check(false) { "boom" }
                    }
                }
                assertEquals("1", storage.get("a"))
                assertEquals(size, Files.size(path))
                storage.transaction { tx ->
                    tx.put("k", "v")
                    assertEquals("v", tx.get("k"))
                    tx.remove("a")
                    assertNull(tx.get("a"))
                    assertEquals(null, tx.get("missing"))
                }
                storage.transaction { }
                assertEquals(mapOf("k" to "v"), storage.dump())
            }
        }

    @Test
    fun `memory storage rolls back and reads its own writes`() =
        runBlocking {
            val storage = MemoryStorage()
            storage.write("a" to "1")
            assertThrows<IllegalStateException> {
                storage.transaction { tx ->
                    tx.put("a", "2")
                    check(false) { "boom" }
                }
            }
            assertEquals(mapOf("a" to "1"), storage.dump())
            storage.close()
        }

    @Test
    fun `garbage or a bad checksum after the last good frame is dropped`() =
        runBlocking {
            val path = dir.resolve("c.log")
            FileStorage(path).use {
                it.write("a" to "1")
                it.write("a" to "2")
            }
            val bytes = Files.readAllBytes(path)
            bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
            Files.write(path, bytes)
            FileStorage(path).use { assertEquals(mapOf("a" to "1"), it.dump()) }
            Files.write(path, Files.readAllBytes(path) + byteArrayOf(-1, -1, -1, -1, 5, 6))
            FileStorage(path).use { assertEquals(mapOf("a" to "1"), it.dump()) }
        }

    @Test
    fun `a frame with a valid checksum but a malformed payload is dropped`() =
        runBlocking {
            val payloads =
                listOf(
                    byteArrayOf(0, 0, 0, 5),
                    byteArrayOf(0, 0, 0, 1, 7),
                    byteArrayOf(0, 0, 0, 0, 9),
                    byteArrayOf(0, 0, 0, 1, 1, 0, 0, 0, 100),
                    byteArrayOf(-1, -1, -1, -1),
                    byteArrayOf(0, 0),
                    byteArrayOf(0, 0, 0, 1),
                )
            for ((index, payload) in payloads.withIndex()) {
                val path = dir.resolve("m$index.log")
                FileStorage(path).use { it.write("a" to "1") }
                val good = Files.size(path)
                Files.write(path, Files.readAllBytes(path) + rawFrame(payload))
                FileStorage(path).use { assertEquals(mapOf("a" to "1"), it.dump(), "payload $index") }
                assertEquals(good, Files.size(path))
            }
        }

    @Test
    fun `an oversized transaction is refused`() =
        runBlocking {
            val path = dir.resolve("d.log")
            FileStorage(path, 16).use { storage ->
                val error = assertThrows<StoreException> { storage.write("a" to "x".repeat(100)) }
                assertEquals("frame_too_large", error.code)
                assertEquals(emptyMap<String, String>(), storage.dump())
            }
        }

    @Test
    fun `a path that cannot be opened gives a typed error`() {
        val error = assertThrows<StoreException> { FileStorage(dir) }
        assertEquals("io_error", error.code)
    }

    @Test
    fun `a closed log reports an io error on write`() =
        runBlocking {
            val storage = FileStorage(dir.resolve("e.log"))
            storage.close()
            val error = assertThrows<StoreException> { storage.write("a" to "1") }
            assertEquals("io_error", error.code)
        }
}
