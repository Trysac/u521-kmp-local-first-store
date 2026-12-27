package io.github.trysac.kmp_local_first_store

import java.io.IOException

/** Clock moved by hand. */
class ManualClock(
    var now: Long = 0L,
) : Clock {
    override fun nowMillis(): Long = now
}

/** Failure injected by [FakeRemote]. */
enum class Fault { NONE, DROP_BEFORE, DROP_AFTER, REJECT }

/** In-memory server with versions and idempotency-key deduplication. */
class FakeServer {
    val values = HashMap<String, String?>()
    val versions = HashMap<String, Long>()
    private val applied = HashMap<String, RemoteResult>()

    fun handle(operation: Operation): RemoteResult {
        val current = versions[operation.id] ?: 0L
        return applied[operation.idempotencyKey]
            ?: if (operation.baseVersion != current) {
                RemoteResult.Conflict(values[operation.id], current)
            } else {
                values[operation.id] = if (operation.type == OperationType.PUT) operation.value else null
                versions[operation.id] = current + 1
                RemoteResult.Ok(current + 1).also { applied[operation.idempotencyKey] = it }
            }
    }

    fun snapshot(): List<RemoteRecord> = versions.map { (id, version) -> RemoteRecord(id, values[id], version) }
}

/** Remote over [FakeServer] with scripted faults. */
class FakeRemote(
    val server: FakeServer,
    var fault: (Operation) -> Fault = { Fault.NONE },
    var beforeSend: suspend (Operation) -> Unit = {},
) : Remote {
    val sent = mutableListOf<Operation>()

    override suspend fun send(operation: Operation): RemoteResult {
        sent.add(operation)
        beforeSend(operation)
        return when (fault(operation)) {
            Fault.NONE -> {
                server.handle(operation)
            }

            Fault.DROP_BEFORE -> {
                RemoteResult.Retryable("offline")
            }

            Fault.DROP_AFTER -> {
                server.handle(operation)
                RemoteResult.Retryable("lost response")
            }

            Fault.REJECT -> {
                RemoteResult.Rejected("invalid")
            }
        }
    }

    override suspend fun pull(): List<RemoteRecord> = server.snapshot()
}

/** Remote that fails the test when it is used. */
object ForbiddenRemote : Remote {
    override suspend fun send(operation: Operation): RemoteResult =
        throw AssertionError("the remote must not be called")

    override suspend fun pull(): List<RemoteRecord> = throw AssertionError("the remote must not be called")
}

/** Storage whose transactions fail after running the block when [failing] is set. */
class FailingStorage(
    private val inner: Storage,
) : Storage by inner {
    var failing = false

    override suspend fun <T> transaction(block: (StorageTransaction) -> T): T =
        inner.transaction { tx ->
            val result = block(tx)
            if (failing) {
                throw IOException("disk full")
            }
            result
        }
}
