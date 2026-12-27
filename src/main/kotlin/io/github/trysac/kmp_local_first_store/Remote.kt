package io.github.trysac.kmp_local_first_store

/**
 * The server side seen by the store.
 *
 * Implementations must return [RemoteResult.Retryable] for network problems instead of throwing,
 * and must treat a repeated idempotency key as the same operation.
 */
public interface Remote {
    /** Sends one [operation] and reports the outcome. */
    public suspend fun send(operation: Operation): RemoteResult

    /** Returns the server state of the records so that stores converge; empty by default. */
    public suspend fun pull(): List<RemoteRecord> = emptyList()
}

/**
 * A record as the server holds it.
 *
 * @property id record id
 * @property value value, null when deleted
 * @property version server version
 */
public data class RemoteRecord(
    val id: String,
    val value: String?,
    val version: Long,
)
