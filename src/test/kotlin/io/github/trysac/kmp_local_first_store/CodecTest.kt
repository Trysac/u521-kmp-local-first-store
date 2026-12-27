package io.github.trysac.kmp_local_first_store

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Tests of the internal encodings and of the backoff table. */
class CodecTest {
    @Test
    fun `fields round trip including null empty and unicode`() {
        val fields = listOf("a", null, "", "h\u00e9llo:5;", "n;")
        assertEquals(fields, Codec.decode(Codec.encode(fields)))
    }

    @Test
    fun `malformed text is rejected`() {
        for (text in listOf("5:ab", "x:", "-1:", "3", "2:a", "99999999999:a")) {
            assertEquals("storage_corrupt", assertThrows<StoreException> { Codec.decode(text) }.code)
        }
    }

    @Test
    fun `operations and bases round trip`() {
        val operation = Operation("a", OperationType.DELETE, null, "k-1", 4L, 9L, 2, 1_500L)
        assertEquals(operation, OpCodec.decode(OpCodec.encode(operation)))
        val base = BaseInfo(3L, null)
        assertEquals(base, OpCodec.decodeBase(OpCodec.encodeBase(base)))
    }

    @Test
    fun `wrong operations and bases are rejected`() {
        val badType = Codec.encode(listOf("a", "X", null, "k", "0", "1", "0", "0"))
        val badNumber = Codec.encode(listOf("a", "PUT", null, "k", "zero", "1", "0", "0"))
        val nullId = Codec.encode(listOf(null, "PUT", null, "k", "0", "1", "0", "0"))
        for (text in listOf(badType, badNumber, nullId, Codec.encode(listOf("a")))) {
            assertEquals("storage_corrupt", assertThrows<StoreException> { OpCodec.decode(text) }.code)
        }
        assertEquals(
            "storage_corrupt",
            assertThrows<StoreException> { OpCodec.decodeBase(Codec.encode(listOf("1"))) }.code,
        )
    }

    @Test
    fun `backoff doubles from one second to five minutes`() {
        assertEquals(1_000L, Backoff.delayMillis(0))
        assertEquals(1_000L, Backoff.delayMillis(1))
        assertEquals(2_000L, Backoff.delayMillis(2))
        assertEquals(4_000L, Backoff.delayMillis(3))
        assertEquals(256_000L, Backoff.delayMillis(9))
        assertEquals(300_000L, Backoff.delayMillis(10))
        assertEquals(300_000L, Backoff.delayMillis(1_000))
    }
}
