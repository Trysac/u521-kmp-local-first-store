package io.github.trysac.kmp_local_first_store

/** State transitions of records and queued operations; every function runs inside one transaction. */
internal class Ledger(
    private val resolver: ConflictResolver,
    private val clientId: String,
) {
    fun put(
        view: TxView,
        id: String,
        value: String,
    ) {
        val baseVersion = view.queued(id)?.baseVersion ?: view.base(id).version
        view.setRecord(id, value)
        view.setQueued(newOperation(view, id, OperationType.PUT, value, baseVersion))
    }

    fun delete(
        view: TxView,
        id: String,
    ) {
        val existing = view.queued(id)
        val neverSent =
            existing != null && existing.type == OperationType.PUT && existing.baseVersion == 0L &&
                existing.attempts == 0
        val alreadyGone = view.record(id) == null && (existing == null || existing.type == OperationType.DELETE)
        if (neverSent) {
            view.clearQueued(id)
            view.setRecord(id, null)
        } else if (!alreadyGone) {
            view.setRecord(id, null)
            val baseVersion = existing?.baseVersion ?: view.base(id).version
            view.setQueued(newOperation(view, id, OperationType.DELETE, null, baseVersion))
        }
    }

    fun ok(
        view: TxView,
        operation: Operation,
        version: Long,
    ) {
        view.setBase(operation.id, BaseInfo(version, operation.value))
        val current = view.queued(operation.id)
        if (current != null) {
            if (current.idempotencyKey == operation.idempotencyKey) {
                view.clearQueued(operation.id)
            } else {
                view.setQueued(current.copy(baseVersion = version))
            }
        }
    }

    fun retry(
        view: TxView,
        operation: Operation,
        now: Long,
    ) {
        val current = view.queued(operation.id)
        if (current != null && current.idempotencyKey == operation.idempotencyKey) {
            val attempts = current.attempts + 1
            view.setQueued(current.copy(attempts = attempts, notBefore = now + Backoff.delayMillis(attempts)))
        }
    }

    fun rejected(
        view: TxView,
        operation: Operation,
    ) {
        view.setFailed(operation)
        val current = view.queued(operation.id)
        if (current != null && current.idempotencyKey == operation.idempotencyKey) {
            view.clearQueued(operation.id)
        }
    }

    fun conflict(
        view: TxView,
        operation: Operation,
        serverValue: String?,
        version: Long,
    ): Operation? {
        val current = view.queued(operation.id)
        val base = view.base(operation.id)
        view.setBase(operation.id, BaseInfo(version, serverValue))
        return if (current == null || current.idempotencyKey != operation.idempotencyKey) {
            current?.let { view.setQueued(it.copy(baseVersion = version)) }
            null
        } else {
            resolveLocal(view, operation, base, BaseInfo(version, serverValue))
        }
    }

    fun pull(
        view: TxView,
        records: List<RemoteRecord>,
    ) {
        for (record in records) {
            val known = Keys.isValidId(record.id) && view.queued(record.id) == null
            if (known && record.version > view.base(record.id).version) {
                view.setBase(record.id, BaseInfo(record.version, record.value))
                view.setRecord(record.id, record.value)
            }
        }
    }

    private fun resolveLocal(
        view: TxView,
        operation: Operation,
        base: BaseInfo,
        server: BaseInfo,
    ): Operation? {
        val resolved = resolver.resolve(operation.id, base.value, operation.value, server.value)
        view.setRecord(operation.id, resolved)
        return if (resolved == server.value) {
            view.clearQueued(operation.id)
            null
        } else {
            val type = if (resolved == null) OperationType.DELETE else OperationType.PUT
            val next = newOperation(view, operation.id, type, resolved, server.version)
            view.setQueued(next)
            next
        }
    }

    private fun newOperation(
        view: TxView,
        id: String,
        type: OperationType,
        value: String?,
        baseVersion: Long,
    ): Operation {
        val sequence = view.nextSequence()
        return Operation(id, type, value, "$clientId-$sequence", baseVersion, sequence)
    }
}
