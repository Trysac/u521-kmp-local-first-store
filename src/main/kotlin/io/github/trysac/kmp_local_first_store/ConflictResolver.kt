package io.github.trysac.kmp_local_first_store

/** Decides the value of a record when local and server changed it. */
public fun interface ConflictResolver {
    /**
     * Returns the value to keep for [id] (null deletes it).
     *
     * @param base last value known to be on the server, null if none
     * @param local value of the pending local change, null for a delete
     * @param server value now on the server, null when deleted
     */
    public fun resolve(
        id: String,
        base: String?,
        local: String?,
        server: String?,
    ): String?
}

/** Keeps the server value. */
public object ServerWins : ConflictResolver {
    override fun resolve(
        id: String,
        base: String?,
        local: String?,
        server: String?,
    ): String? = server
}

/** Keeps the local value and sends it again on top of the server version. */
public object ClientWins : ConflictResolver {
    override fun resolve(
        id: String,
        base: String?,
        local: String?,
        server: String?,
    ): String? = local
}
