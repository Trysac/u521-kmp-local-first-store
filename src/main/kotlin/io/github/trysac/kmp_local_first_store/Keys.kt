package io.github.trysac.kmp_local_first_store

/** Key layout and input limits. */
internal object Keys {
    const val RECORD = "r/"
    const val QUEUE = "q/"
    const val FAILED = "f/"
    const val BASE = "b/"
    const val SEQ = "m/seq"
    const val MAX_ID_LENGTH = 512
    const val MAX_VALUE_LENGTH = 1_000_000
    const val MAX_PULL_RECORDS = 100_000

    fun isValidId(id: String): Boolean = id.isNotEmpty() && id.length <= MAX_ID_LENGTH

    fun checkId(id: String) {
        if (!isValidId(id)) {
            throw StoreException("invalid_id", "id must have 1 to $MAX_ID_LENGTH characters")
        }
    }

    fun checkValue(value: String) {
        if (value.length > MAX_VALUE_LENGTH) {
            throw StoreException("value_too_large", "value exceeds $MAX_VALUE_LENGTH characters")
        }
    }
}
