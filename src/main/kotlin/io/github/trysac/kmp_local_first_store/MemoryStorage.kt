package io.github.trysac.kmp_local_first_store

/** Volatile [Storage] kept in memory; useful for tests and for platforms that persist elsewhere. */
public class MemoryStorage : Storage {
    private val state = StateMap()

    override suspend fun get(key: String): String? = state.get(key)

    override suspend fun keys(prefix: String): List<String> = state.keys(prefix)

    override suspend fun <T> transaction(block: (StorageTransaction) -> T): T = state.transaction({ }, block)
}
