package io.github.trysac.kmp_local_first_store

/** Source of the current time; inject a fake one in tests. */
public fun interface Clock {
    /** Returns the current time in milliseconds since the Unix epoch. */
    public fun nowMillis(): Long
}

/** [Clock] backed by the system clock. */
public object SystemClock : Clock {
    override fun nowMillis(): Long = System.currentTimeMillis()
}
