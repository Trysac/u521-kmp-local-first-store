package io.github.trysac.kmp_local_first_store

/** Answer of the remote to one operation. */
public sealed interface RemoteResult {
    /**
     * The operation was applied.
     *
     * @property version server version after the change
     */
    public data class Ok(
        val version: Long = 0L,
    ) : RemoteResult

    /**
     * Temporary failure: the operation is retried later with the same idempotency key.
     *
     * @property reason short description
     */
    public data class Retryable(
        val reason: String = "",
    ) : RemoteResult

    /**
     * Permanent failure: the operation moves to the failed list.
     *
     * @property reason short description
     */
    public data class Rejected(
        val reason: String = "",
    ) : RemoteResult

    /**
     * The server holds a different version of the record.
     *
     * @property serverValue value on the server, null when deleted
     * @property version version of the server value
     */
    public data class Conflict(
        val serverValue: String?,
        val version: Long,
    ) : RemoteResult
}
