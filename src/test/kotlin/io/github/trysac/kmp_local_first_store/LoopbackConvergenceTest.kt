package io.github.trysac.kmp_local_first_store

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import net.jqwik.api.ForAll
import net.jqwik.api.Property
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.util.Base64
import kotlin.random.Random

/**
 * Property test over real sockets: two stores and one HTTP server bound to 127.0.0.1.
 * Every operation and every pull crosses the loopback network; nothing is replaced by a test double.
 */
class LoopbackConvergenceTest {
    private val ids = listOf("a", "b", "c")

    private fun chaos(random: Random): Fault =
        when (random.nextInt(5)) {
            0 -> Fault.DROP_BEFORE
            1 -> Fault.DROP_AFTER
            else -> Fault.NONE
        }

    @Property(tries = 25)
    fun `random operations converge after sync`(
        @ForAll seed: Long,
    ) {
        runBlocking { converge(seed) }
    }

    private suspend fun converge(seed: Long) {
        val random = Random(seed)
        val state = LoopbackState()
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/") { exchange -> serve(state, exchange) }
        server.start()
        try {
            val base = URI.create("http://127.0.0.1:${server.address.port}")
            val client = HttpClient.newHttpClient()
            val clock = ManualClock()
            val resolver = if (random.nextBoolean()) ServerWins else ClientWins
            val remotes = List(2) { LoopbackRemote(base, client) { chaos(random) } }
            val stores =
                remotes.mapIndexed { index, remote ->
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
                    assertEquals(state.value(id), store.get(id), "seed $seed id $id")
                }
            }
            for (store in stores) {
                assertTrue(store.pendingOperations().isEmpty(), "seed $seed")
            }
        } finally {
            server.stop(0)
        }
    }

    private fun serve(
        state: LoopbackState,
        exchange: HttpExchange,
    ) {
        val body = exchange.requestBody.readBytes().toString(StandardCharsets.UTF_8)
        val reply =
            when (exchange.requestURI.path) {
                "/op" -> state.apply(body)
                "/records" -> state.records()
                else -> null
            }
        val bytes = (reply ?: "").toByteArray(StandardCharsets.UTF_8)
        exchange.sendResponseHeaders(if (reply == null) 404 else 200, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) {
            exchange.responseBody.use { it.write(bytes) }
        }
        exchange.close()
    }
}

/** Server-side state: versions, values and idempotency-key deduplication, shared by all requests. */
private class LoopbackState {
    private val values = HashMap<String, String?>()
    private val versions = HashMap<String, Long>()
    private val applied = HashMap<String, String>()

    /** Body lines: id, type, value, idempotency key, base version; every text token is encoded. */
    @Synchronized
    fun apply(body: String): String {
        val fields = body.split("\n")
        val key = dec(fields[3])
        return applied[key] ?: run {
            val id = dec(fields[0])
            val current = versions[id] ?: 0L
            if (fields[4].toLong() != current) {
                "CONFLICT $current ${encValue(values[id])}"
            } else {
                values[id] = if (fields[1] == OperationType.PUT.name) decValue(fields[2]) else null
                versions[id] = current + 1
                "OK ${current + 1}".also { applied[key] = it }
            }
        }
    }

    @Synchronized
    fun records(): String =
        versions.map { (id, version) -> "${enc(id)} $version ${encValue(values[id])}" }.joinToString("\n")

    @Synchronized
    fun value(id: String): String? = values[id]
}

/** HTTP client side of the protocol; [fault] decides per operation whether the request reaches the server. */
private class LoopbackRemote(
    private val base: URI,
    private val client: HttpClient,
    var fault: (Operation) -> Fault,
) : Remote {
    override suspend fun send(operation: Operation): RemoteResult =
        when (fault(operation)) {
            Fault.NONE -> {
                post(operation)
            }

            Fault.DROP_BEFORE -> {
                RemoteResult.Retryable("offline")
            }

            Fault.DROP_AFTER -> {
                post(operation)
                RemoteResult.Retryable("lost response")
            }

            Fault.REJECT -> {
                RemoteResult.Rejected("invalid")
            }
        }

    override suspend fun pull(): List<RemoteRecord> =
        exchange("/records", "").lines().filter { it.isNotEmpty() }.map { line ->
            val parts = line.split(" ")
            RemoteRecord(dec(parts[0]), decValue(parts[2]), parts[1].toLong())
        }

    private fun post(operation: Operation): RemoteResult {
        val body =
            listOf(
                enc(operation.id),
                operation.type.name,
                encValue(operation.value),
                enc(operation.idempotencyKey),
                operation.baseVersion.toString(),
            ).joinToString("\n")
        val parts = exchange("/op", body).split(" ")
        return when (parts[0]) {
            "OK" -> RemoteResult.Ok(parts[1].toLong())
            "CONFLICT" -> RemoteResult.Conflict(decValue(parts[2]), parts[1].toLong())
            else -> throw IOException("unexpected reply: ${parts.joinToString(" ")}")
        }
    }

    private fun exchange(
        path: String,
        body: String,
    ): String {
        val request =
            HttpRequest
                .newBuilder(base.resolve(path))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() != 200) {
            throw IOException("HTTP ${response.statusCode()} for $path")
        }
        return response.body()
    }
}

private fun enc(text: String): String =
    "+" + Base64.getEncoder().encodeToString(text.toByteArray(StandardCharsets.UTF_8))

private fun dec(token: String): String = String(Base64.getDecoder().decode(token.substring(1)), StandardCharsets.UTF_8)

private fun encValue(text: String?): String = text?.let { enc(it) } ?: "-"

private fun decValue(token: String): String? = if (token == "-") null else dec(token)
