package io.github.trysac.kmp_local_first_store

/**
 * Outcome of one [LocalFirstStore.sync] call.
 *
 * @property sent operations the remote accepted
 * @property failed operations rejected and moved to the failed list
 * @property conflicts conflicts met and resolved
 * @property pending operations still queued after the call
 */
public data class SyncReport(
    val sent: Int,
    val failed: Int,
    val conflicts: Int,
    val pending: Int,
)
