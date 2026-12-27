package io.github.trysac.kmp_local_first_store

/**
 * Base error of this library.
 *
 * @property code stable machine-readable code such as invalid_id, value_too_large, storage_corrupt,
 * frame_too_large or io_error
 */
public open class StoreException(
    public val code: String,
    message: String,
    cause: Throwable? = null,
) : IllegalArgumentException(message, cause)
