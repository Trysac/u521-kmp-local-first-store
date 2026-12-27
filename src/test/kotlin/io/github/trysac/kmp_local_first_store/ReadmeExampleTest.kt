package io.github.trysac.kmp_local_first_store

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Runs the README example as written. */
class ReadmeExampleTest {
    @Test
    fun `SyncReport { sent, failed, conflicts, pending } with backoff 1 s to 5 min as a Flow`() =
        runBlocking {
            val report = SyncReport(sent = 1, failed = 2, conflicts = 3, pending = 4)
            assertEquals(listOf(1, 2, 3, 4), listOf(report.sent, report.failed, report.conflicts, report.pending))
            assertEquals(1_000L, Backoff.MIN_DELAY_MILLIS)
            assertEquals(5 * 60 * 1_000L, Backoff.MAX_DELAY_MILLIS)
            val store = LocalFirstStore(MemoryStorage(), ForbiddenRemote, ServerWins)
            val flow: kotlinx.coroutines.flow.Flow<String?> = store.observe("a")
            assertEquals(null, flow.first())
        }

    @Test
    fun `the README example works`() =
        runBlocking {
            val remote =
                object : Remote {
                    override suspend fun send(operation: Operation) = RemoteResult.Ok(1)
                }
            val store = LocalFirstStore(MemoryStorage(), remote, ServerWins)
            store.put("note-1", "hello")
            assertEquals("hello", store.get("note-1"))
            assertEquals("SyncReport(sent=1, failed=0, conflicts=0, pending=0)", store.sync().toString())
        }
}
