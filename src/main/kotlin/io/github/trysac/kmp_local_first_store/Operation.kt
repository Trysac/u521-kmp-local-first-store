package io.github.trysac.kmp_local_first_store

/** Kind of a queued change. */
public enum class OperationType {
    /** Write a value. */
    PUT,

    /** Remove the record. */
    DELETE,
}

/**
 * A queued change waiting to be sent.
 *
 * @property id record id
 * @property type kind of change
 * @property value new value, null for a delete
 * @property idempotencyKey key that stays the same in every retry of this operation
 * @property baseVersion server version this change was made on top of (0 when unknown)
 * @property sequence order in which the operation was queued
 * @property attempts number of failed sends so far
 * @property notBefore earliest time in epoch milliseconds for the next send
 */
public data class Operation(
    val id: String,
    val type: OperationType,
    val value: String?,
    val idempotencyKey: String,
    val baseVersion: Long,
    val sequence: Long,
    val attempts: Int = 0,
    val notBefore: Long = 0L,
)
