package io.github.trysac.kmp_local_first_store

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.TreeMap

/** Transaction that buffers its writes until the block succeeds. */
internal class BufferedTransaction(
    private val base: Map<String, String>,
) : StorageTransaction {
    val writes: MutableMap<String, String?> = LinkedHashMap()

    override fun get(key: String): String? = if (writes.containsKey(key)) writes[key] else base[key]

    override fun put(
        key: String,
        value: String,
    ) {
        writes[key] = value
    }

    override fun remove(key: String) {
        writes[key] = null
    }
}

/** Sorted in-memory state guarded by a mutex; shared by the storage implementations. */
internal class StateMap(
    initial: Map<String, String> = emptyMap(),
) {
    private val data = TreeMap(initial)
    private val mutex = Mutex()

    suspend fun get(key: String): String? = mutex.withLock { data[key] }

    suspend fun keys(prefix: String): List<String> =
        mutex.withLock {
            data.tailMap(prefix).keys.takeWhile { it.startsWith(prefix) }
        }

    suspend fun <T> transaction(
        persist: (Map<String, String?>) -> Unit,
        block: (StorageTransaction) -> T,
    ): T =
        mutex.withLock {
            val tx = BufferedTransaction(data)
            val result = block(tx)
            if (tx.writes.isNotEmpty()) {
                persist(tx.writes)
                for ((key, value) in tx.writes) {
                    if (value == null) {
                        data.remove(key)
                    } else {
                        data[key] = value
                    }
                }
            }
            result
        }
}
