package io.github.trysac.kmp_local_first_store

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.IOException

/** Tests of the store: local answers, queue, retries, rejections. */
@OptIn(ExperimentalCoroutinesApi::class)
class LocalFirstStoreTest {
    private val clock = ManualClock()
    private val server = FakeServer()
    private val remote = FakeRemote(server)
    private val storage = MemoryStorage()

    private fun store(
        resolver: ConflictResolver = ServerWins,
        target: Remote = remote,
    ): LocalFirstStore = LocalFirstStore(storage, target, resolver, clock, "c1")

    @Test
    fun `reads and writes are answered locally without calling the remote`() =
        runTest {
            val s = store(target = ForbiddenRemote)
            s.put("a", "1")
            assertEquals("1", s.get("a"))
            s.delete("a")
            assertNull(s.get("a"))
        }

    @Test
    fun `a failed transaction leaves neither the record nor the operation`() =
        runTest {
            val failing = FailingStorage(storage)
            val s = LocalFirstStore(failing, remote, ServerWins, clock, "c1")
            failing.failing = true
            assertThrows<IOException> { s.put("a", "1") }
            failing.failing = false
            assertNull(s.get("a"))
            assertTrue(storage.keys("").isEmpty())
            s.put("a", "1")
            s.sync()
            failing.failing = true
            assertThrows<IOException> { s.delete("a") }
            failing.failing = false
            assertEquals("1", s.get("a"))
            assertTrue(s.pendingOperations().isEmpty())
        }

    @Test
    fun `sync sends in order and merges two changes of one id`() =
        runTest {
            val s = store()
            s.put("a", "1")
            s.put("b", "2")
            s.put("a", "3")
            assertEquals(2, s.pendingOperations().size)
            assertEquals(SyncReport(2, 0, 0, 0), s.sync())
            assertEquals(listOf("b", "a"), remote.sent.map { it.id })
            assertEquals("3", server.values["a"])
            assertEquals(1L, server.versions["a"])
        }

    @Test
    fun `a put followed by a delete of a record never sent sends nothing`() =
        runTest {
            val s = store()
            s.put("a", "1")
            s.delete("a")
            s.delete("missing")
            assertNull(s.get("a"))
            assertEquals(SyncReport(0, 0, 0, 0), s.sync())
            assertTrue(remote.sent.isEmpty())
        }

    @Test
    fun `a delete of a sent record is sent`() =
        runTest {
            val s = store()
            s.put("a", "1")
            s.sync()
            s.delete("a")
            s.delete("a")
            assertEquals(listOf(OperationType.DELETE), s.pendingOperations().map { it.type })
            assertEquals(SyncReport(1, 0, 0, 0), s.sync())
            assertNull(server.values["a"])
            assertEquals(2L, server.versions["a"])
        }

    @Test
    fun `a delete after an attempted put is still sent`() =
        runTest {
            val s = store(ClientWins)
            remote.fault = { if (remote.sent.size == 1) Fault.DROP_AFTER else Fault.NONE }
            s.put("a", "1")
            s.sync()
            s.delete("a")
            clock.now = 1_000
            val report = s.sync()
            assertEquals(SyncReport(1, 0, 1, 0), report)
            assertNull(server.values["a"])
            assertEquals(2L, server.versions["a"])
        }

    @Test
    fun `the idempotency key stays the same in every retry`() =
        runTest {
            val s = store()
            remote.fault = { if (remote.sent.size < 3) Fault.DROP_BEFORE else Fault.NONE }
            s.put("a", "1")
            s.sync()
            clock.now = 1_000
            s.sync()
            clock.now = 3_000
            assertEquals(SyncReport(1, 0, 0, 0), s.sync())
            assertEquals(3, remote.sent.size)
            assertEquals(
                1,
                remote.sent
                    .map { it.idempotencyKey }
                    .toSet()
                    .size,
            )
            assertEquals("c1-1", remote.sent[0].idempotencyKey)
        }

    @Test
    fun `a retryable failure waits with exponential backoff`() =
        runTest {
            val s = store()
            remote.fault = { Fault.DROP_BEFORE }
            s.put("a", "1")
            assertEquals(SyncReport(0, 0, 0, 1), s.sync())
            assertEquals(1_000L, s.pendingOperations()[0].notBefore)
            clock.now = 999
            assertEquals(SyncReport(0, 0, 0, 1), s.sync())
            assertEquals(1, remote.sent.size)
            clock.now = 1_000
            s.sync()
            assertEquals(2, remote.sent.size)
            assertEquals(3_000L, s.pendingOperations()[0].notBefore)
            assertEquals(2, s.pendingOperations()[0].attempts)
        }

    @Test
    fun `a rejected operation moves to failed operations and does not block other ids`() =
        runTest {
            val s = store()
            remote.fault = { if (it.id == "bad") Fault.REJECT else Fault.NONE }
            s.put("bad", "x")
            s.put("good", "v")
            assertEquals(SyncReport(1, 1, 0, 0), s.sync())
            assertEquals(listOf("bad"), s.failedOperations().map { it.id })
            assertEquals("v", server.values["good"])
            assertEquals("x", s.get("bad"))
        }

    @Test
    fun `server wins on conflict`() =
        runTest {
            server.values["a"] = "server"
            server.versions["a"] = 1L
            val s = store(ServerWins)
            s.put("a", "local")
            assertEquals(SyncReport(0, 0, 1, 0), s.sync())
            assertEquals("server", s.get("a"))
        }

    @Test
    fun `client wins on conflict`() =
        runTest {
            server.values["a"] = "server"
            server.versions["a"] = 1L
            val s = store(ClientWins)
            s.put("a", "local")
            assertEquals(SyncReport(1, 0, 1, 0), s.sync())
            assertEquals("local", server.values["a"])
            assertEquals(2L, server.versions["a"])
        }

    @Test
    fun `a custom merge receives base local and server values`() =
        runTest {
            val calls = mutableListOf<Triple<String?, String?, String?>>()
            val merge =
                ConflictResolver { _, base, local, srv ->
                    calls.add(Triple(base, local, srv))
                    "$local+$srv"
                }
            val s = store(merge)
            s.put("a", "base")
            s.sync()
            server.values["a"] = "srv"
            server.versions["a"] = 2L
            s.put("a", "loc")
            assertEquals(SyncReport(1, 0, 1, 0), s.sync())
            assertEquals(listOf(Triple<String?, String?, String?>("base", "loc", "srv")), calls)
            assertEquals("loc+srv", server.values["a"])
            assertEquals("loc+srv", s.get("a"))
            assertEquals(3L, server.versions["a"])
        }

    @Test
    fun `a delete in conflict is resolved by the resolver`() =
        runTest {
            val s = store(ClientWins)
            s.put("a", "1")
            s.sync()
            server.values["a"] = "x"
            server.versions["a"] = 2L
            s.delete("a")
            assertEquals(SyncReport(1, 0, 1, 0), s.sync())
            assertNull(server.values["a"])
            assertNull(s.get("a"))
        }

    @Test
    fun `a change made while an operation is in flight is kept`() =
        runTest {
            val s = store()
            remote.beforeSend = { if (it.value == "old") s.put("a", "new") }
            s.put("a", "old")
            assertEquals(SyncReport(1, 0, 0, 1), s.sync())
            assertEquals(SyncReport(1, 0, 0, 0), s.sync())
            assertEquals("new", server.values["a"])
            assertEquals(2L, server.versions["a"])
        }

    @Test
    fun `a conflict on an operation replaced in flight keeps the newer change`() =
        runTest {
            server.values["a"] = "srv"
            server.versions["a"] = 1L
            val s = store(ClientWins)
            remote.beforeSend = { if (it.value == "old") s.put("a", "new") }
            s.put("a", "old")
            assertEquals(SyncReport(0, 0, 1, 1), s.sync())
            assertEquals(SyncReport(1, 0, 0, 0), s.sync())
            assertEquals("new", server.values["a"])
        }

    @Test
    fun `observe emits the local value first then each change without repeats`() =
        runTest {
            val s = store()
            val seen = mutableListOf<String?>()
            val job = launch(UnconfinedTestDispatcher(testScheduler)) { s.observe("a").collect { seen.add(it) } }
            s.put("a", "1")
            advanceUntilIdle()
            s.put("a", "1")
            advanceUntilIdle()
            s.put("a", "2")
            advanceUntilIdle()
            s.delete("a")
            advanceUntilIdle()
            job.cancel()
            assertEquals(listOf(null, "1", "2", null), seen)
        }

    @Test
    fun `observe shows values pulled from the server`() =
        runTest {
            server.values["a"] = "remote"
            server.versions["a"] = 1L
            val s = store()
            val seen = mutableListOf<String?>()
            val job = launch(UnconfinedTestDispatcher(testScheduler)) { s.observe("a").collect { seen.add(it) } }
            s.sync()
            advanceUntilIdle()
            job.cancel()
            assertEquals(listOf(null, "remote"), seen)
        }

    @Test
    fun `pull applies newer server records and skips pending and invalid ones`() =
        runTest {
            val s = store()
            s.put("a", "1")
            s.sync()
            server.values["a"] = null
            server.versions["a"] = 2L
            server.values[""] = "bad"
            server.versions[""] = 1L
            remote.fault = { Fault.DROP_BEFORE }
            s.put("p", "mine")
            server.values["p"] = "theirs"
            server.versions["p"] = 5L
            s.sync()
            assertNull(s.get("a"))
            assertEquals("mine", s.get("p"))
            server.versions["a"] = 1L
            server.values["a"] = "stale"
            s.sync()
            assertNull(s.get("a"))
        }

    @Test
    fun `invalid input is rejected with a typed error`() =
        runTest {
            val s = store()
            assertEquals("invalid_id", assertThrows<StoreException> { s.get("") }.code)
            assertEquals("invalid_id", assertThrows<StoreException> { s.put("x".repeat(513), "v") }.code)
            assertEquals("invalid_id", assertThrows<StoreException> { s.delete("") }.code)
            assertEquals("invalid_id", assertThrows<StoreException> { s.observe("") }.code)
            assertEquals("value_too_large", assertThrows<StoreException> { s.put("a", "x".repeat(1_000_001)) }.code)
        }

    @Test
    fun `a malformed stored operation is reported as corrupt`() =
        runTest {
            val s = store()
            storage.transaction { it.put("q/x", "garbage") }
            assertEquals("storage_corrupt", assertThrows<StoreException> { s.pendingOperations() }.code)
        }

    @Test
    fun `default clock and client id work`() =
        runTest {
            val s = LocalFirstStore(MemoryStorage(), remote, ServerWins)
            s.put("a", "1")
            assertEquals(SyncReport(1, 0, 0, 0), s.sync())
            assertTrue(SystemClock.nowMillis() > 0)
        }

    @Test
    fun `built in resolvers pick a side`() {
        assertEquals("d", ServerWins.resolve("a", "b", "c", "d"))
        assertEquals("c", ClientWins.resolve("a", "b", "c", "d"))
    }
}
