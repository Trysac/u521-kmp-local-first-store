package io.github.trysac.kmp_local_first_store

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

private suspend fun loadOperations(
    storage: Storage,
    prefix: String,
): List<Operation> {
    val operations = storage.keys(prefix).mapNotNull { key -> storage.get(key)?.let(OpCodec::decode) }
    return operations.sortedBy { it.sequence }
}

/** Mutable counters of one sync run. */
private class Counts {
    var sent: Int = 0
    var failed: Int = 0
    var conflicts: Int = 0
}

/**
 * Keeps data usable offline. Reads and writes use only the local [storage]; each write also queues one
 * operation per id in the same transaction. [sync] sends the queue to [remote].
 *
 * @param storage local storage for records and the queue
 * @param remote the server
 * @param resolver decides conflicts
 * @param clock time source for the retry backoff
 * @param clientId prefix of the idempotency keys; must differ between devices
 */
public class LocalFirstStore(
    private val storage: Storage,
    private val remote: Remote,
    resolver: ConflictResolver,
    private val clock: Clock = SystemClock,
    clientId: String = UUID.randomUUID().toString(),
) {
    private val ledger = Ledger(resolver, clientId)
    private val syncLock = Mutex()
    private val changes = MutableStateFlow(0L)

    /** Error of the last failed pull, null after a successful one. */
    @Volatile
    public var lastPullError: Exception? = null
        private set

    /** Returns the local value of [id] or null, without calling the remote. */
    public suspend fun get(id: String): String? {
        Keys.checkId(id)
        return storage.get(Keys.RECORD + id)
    }

    /** Writes [value] locally and queues it for sync, atomically. */
    public suspend fun put(
        id: String,
        value: String,
    ) {
        Keys.checkId(id)
        Keys.checkValue(value)
        storage.transaction { ledger.put(TxView(it), id, value) }
        changes.update { it + 1 }
    }

    /** Deletes the record locally and queues the deletion for sync, atomically. */
    public suspend fun delete(id: String) {
        Keys.checkId(id)
        storage.transaction { ledger.delete(TxView(it), id) }
        changes.update { it + 1 }
    }

    /** Emits the local value of [id] first, then each change, never the same value twice in a row. */
    public fun observe(id: String): Flow<String?> {
        Keys.checkId(id)
        return changes.map { storage.get(Keys.RECORD + id) }.distinctUntilChanged()
    }

    /** Returns the queued operations ordered by sequence. */
    public suspend fun pendingOperations(): List<Operation> = loadOperations(storage, Keys.QUEUE)

    /** Returns the operations rejected by the remote. */
    public suspend fun failedOperations(): List<Operation> = loadOperations(storage, Keys.FAILED)

    /** Sends the queue in order, resolves conflicts, pulls the server state and reports the result. */
    public suspend fun sync(): SyncReport =
        syncLock.withLock {
            val now = clock.nowMillis()
            val counts = Counts()
            for (operation in loadOperations(storage, Keys.QUEUE)) {
                syncOperation(operation, now, counts)
            }
            val records =
                try {
                    remote.pull().take(Keys.MAX_PULL_RECORDS)
                } catch (e: CancellationException) {
                    throw e
                } catch (
                    @Suppress("TooGenericExceptionCaught") e: Exception,
                ) {
                    lastPullError = e
                    emptyList()
                }
            if (records.isNotEmpty()) {
                commit { ledger.pull(it, records) }
            }
            SyncReport(counts.sent, counts.failed, counts.conflicts, storage.keys(Keys.QUEUE).size)
        }

    private suspend fun syncOperation(
        first: Operation,
        now: Long,
        counts: Counts,
    ) {
        var next: Operation? = first
        var round = 0
        while (next != null && round < MAX_CONFLICT_ROUNDS && next.notBefore <= maxOf(now, clock.nowMillis())) {
            next = send(next, counts)
            round++
        }
    }

    private suspend fun send(
        operation: Operation,
        counts: Counts,
    ): Operation? {
        var follow: Operation? = null
        val sendResult =
            try {
                remote.send(operation)
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught") e: Exception,
            ) {
                RemoteResult.Retryable(e.message ?: "send failed")
            }
        when (val result = sendResult) {
            is RemoteResult.Ok -> {
                commit { ledger.ok(it, operation, result.version) }
                counts.sent++
            }

            is RemoteResult.Retryable -> {
                val now = clock.nowMillis()
                commit { ledger.retry(it, operation, now) }
            }

            is RemoteResult.Rejected -> {
                commit { ledger.rejected(it, operation) }
                counts.failed++
            }

            is RemoteResult.Conflict -> {
                counts.conflicts++
                follow =
                    storage.transaction { ledger.conflict(TxView(it), operation, result.serverValue, result.version) }
                changes.update { it + 1 }
            }
        }
        return follow
    }

    private suspend fun commit(block: (TxView) -> Unit) {
        storage.transaction { block(TxView(it)) }
        changes.update { it + 1 }
    }

    private companion object {
        const val MAX_CONFLICT_ROUNDS = 3
    }
}
