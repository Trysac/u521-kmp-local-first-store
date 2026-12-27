package io.github.trysac.kmp_local_first_store

/** Reads and writes inside one [Storage.transaction]; reads see the writes made before. */
public interface StorageTransaction {
    /** Returns the value of [key] or null. */
    public fun get(key: String): String?

    /** Sets [key] to [value]. */
    public fun put(
        key: String,
        value: String,
    )

    /** Removes [key]. */
    public fun remove(key: String)
}

/** Durable key/value storage with atomic transactions. */
public interface Storage : AutoCloseable {
    /** Returns the value of [key] or null. */
    public suspend fun get(key: String): String?

    /** Returns the sorted keys starting with [prefix]. */
    public suspend fun keys(prefix: String): List<String>

    /**
     * Runs [block] atomically: when it throws, none of its writes becomes visible.
     * Transactions never run concurrently.
     */
    public suspend fun <T> transaction(block: (StorageTransaction) -> T): T

    override fun close() {
        // Nothing to release by default.
    }
}
