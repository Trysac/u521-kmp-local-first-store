package io.github.trysac.kmp_local_first_store

/** Typed access to the store layout inside one storage transaction. */
internal class TxView(
    private val tx: StorageTransaction,
) {
    fun record(id: String): String? = tx.get(Keys.RECORD + id)

    fun setRecord(
        id: String,
        value: String?,
    ) {
        if (value == null) {
            tx.remove(Keys.RECORD + id)
        } else {
            tx.put(Keys.RECORD + id, value)
        }
    }

    fun queued(id: String): Operation? = tx.get(Keys.QUEUE + id)?.let(OpCodec::decode)

    fun setQueued(operation: Operation) {
        tx.put(Keys.QUEUE + operation.id, OpCodec.encode(operation))
    }

    fun clearQueued(id: String) {
        tx.remove(Keys.QUEUE + id)
    }

    fun setFailed(operation: Operation) {
        tx.put(Keys.FAILED + operation.id, OpCodec.encode(operation))
    }

    fun base(id: String): BaseInfo = tx.get(Keys.BASE + id)?.let(OpCodec::decodeBase) ?: BaseInfo(0L, null)

    fun setBase(
        id: String,
        base: BaseInfo,
    ) {
        tx.put(Keys.BASE + id, OpCodec.encodeBase(base))
    }

    fun nextSequence(): Long {
        val next = (tx.get(Keys.SEQ)?.toLongOrNull() ?: 0L) + 1
        tx.put(Keys.SEQ, next.toString())
        return next
    }
}
