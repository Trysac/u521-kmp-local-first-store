package io.github.trysac.kmp_local_first_store

/** Exponential retry delay: 1 s, 2 s, 4 s ... capped at 5 min. */
public object Backoff {
    /** Delay after the first failure. */
    public const val MIN_DELAY_MILLIS: Long = 1_000L

    /** Largest delay. */
    public const val MAX_DELAY_MILLIS: Long = 300_000L
    private const val MAX_SHIFT = 20

    /** Returns the delay in milliseconds after [attempts] failed attempts (1 gives 1 s). */
    public fun delayMillis(attempts: Int): Long {
        val shift = (attempts - 1).coerceIn(0, MAX_SHIFT)
        return minOf(MIN_DELAY_MILLIS shl shift, MAX_DELAY_MILLIS)
    }
}
