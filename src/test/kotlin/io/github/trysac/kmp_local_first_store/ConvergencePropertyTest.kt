package io.github.trysac.kmp_local_first_store

import kotlinx.coroutines.runBlocking
import net.jqwik.api.ForAll
import net.jqwik.api.Property
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import kotlin.random.Random

/** Property tests: two stores and one fake server end with the same data. */
class ConvergencePropertyTest {
    private val ids = listOf("a", "b", "c")

    private fun chaos(random: Random): Fault =
        when (random.nextInt(5)) {
            0 -> Fault.DROP_BEFORE
            1 -> Fault.DROP_AFTER
            else -> Fault.NONE
        }

    @Property(tries = 60)
    fun `random operations converge after sync`(
        @ForAll seed: Long,
    ) {
        runBlocking { converge(seed) }
    }

    private suspend fun converge(seed: Long) {
        val random = Random(seed)
        val server = FakeServer()
        val clock = ManualClock()
        val resolver = if (random.nextBoolean()) ServerWins else ClientWins
        val remotes = List(2) { FakeRemote(server, { chaos(random) }) }
        val stores =
            remotes.mapIndexed {
                index,
                remote,
                ->
                LocalFirstStore(MemoryStorage(), remote, resolver, clock, "c$index")
            }
        repeat(60) { step ->
            val store = stores[random.nextInt(2)]
            val id = ids[random.nextInt(ids.size)]
            when (random.nextInt(4)) {
                0, 1 -> store.put(id, "v$step")
                2 -> store.delete(id)
                else -> store.sync()
            }
            clock.now += random.nextLong(0, 3_000)
        }
        remotes.forEach { it.fault = { Fault.NONE } }
        repeat(3) {
            clock.now += 600_000
            stores.forEach { it.sync() }
        }
        for (id in ids) {
            for (store in stores) {
                assertEquals(server.values[id], store.get(id), "seed $seed id $id")
            }
        }
        for (store in stores) {
            assertTrue(store.pendingOperations().isEmpty(), "seed $seed")
        }
    }
}
