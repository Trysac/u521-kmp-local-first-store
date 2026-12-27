# kmp-local-first-store

Keeps data usable offline on Kotlin/JVM. Reads and writes are served from a local store, each write is queued durably, and `sync()` sends the queue to a server with retries and explicit conflict handling. Apps that call the server on every write stop working without a connection; this library lets them keep working and reconcile later.

## Installation

The package is not published. Use it as an included Gradle build from a clone of the repository.
Tested with JDK 21, Kotlin 2.4.21 and Gradle 9.8.2 (the repository's wrapper):

```
git clone https://github.com/Trysac/u521-kmp-local-first-store.git
```

In your consumer project, `settings.gradle.kts` (the clone sits next to the consumer folder):

```kotlin
rootProject.name = "consumer"

includeBuild("../u521-kmp-local-first-store")
```

In `build.gradle.kts`:

```kotlin
plugins {
    kotlin("jvm") version "2.4.21"
    application
}

repositories {
    mavenCentral()
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation("io.github.trysac:kmp-local-first-store:0.1.0")
}
```

The consumer needs a Gradle wrapper: copy `gradlew`, `gradlew.bat` and `gradle/` from the repository into it. The Usage example below runs as `src/main/kotlin/Consumer.kt` with these files.

To build the library itself: `java scripts/Gradle.java build`.

## Usage

```kotlin
import io.github.trysac.kmp_local_first_store.*
import kotlinx.coroutines.runBlocking

fun main() = runBlocking {
    val remote = object : Remote {
        override suspend fun send(operation: Operation) = RemoteResult.Ok(1)
    }
    val store = LocalFirstStore(MemoryStorage(), remote, ServerWins)
    store.put("note-1", "hello")
    println(store.get("note-1"))
    println(store.sync())
}
```

## Public API

- `LocalFirstStore(storage, remote, resolver, clock, clientId)`: `get(id)` and `put(id, value)` use only local storage; `delete(id)`; `observe(id)` is a `Flow<String?>` without repeated values; `sync()` returns a `SyncReport(sent, failed, conflicts, pending)`; `pendingOperations()` and `failedOperations()`; `lastPullError`.
- `Storage`: `get`, `keys(prefix)`, `transaction { }`. Implementations: `MemoryStorage` (volatile) and `FileStorage(path)` (append-only log, CRC32 per transaction, torn tail dropped on open).
- `Remote`: `send(operation): RemoteResult`, and optional `pull(): List<RemoteRecord>` (default empty).
- `RemoteResult`: `Ok(version)`, `Retryable(reason)`, `Rejected(reason)`, `Conflict(serverValue, version)`.
- `ConflictResolver`: `ServerWins`, `ClientWins`, or your own `resolve(id, base, local, server)`.
- Behaviour: `put` and `delete` write the record and the queued operation in one transaction. Two pending changes of one id become one operation; a `put` followed by `delete` of a record never sent sends nothing. Every operation has an `idempotencyKey` that is the same in every retry. `Retryable` results back off from 1 s doubling up to 5 min; `Rejected` operations move to `failedOperations()` and do not block other ids. A conflict is resolved at most three rounds per id per sync.
- Errors: `StoreException` with a stable `code`: `invalid_id`, `value_too_large`, `storage_corrupt`, `frame_too_large`, `io_error`.
- Limits: ids 1 to 512 characters; values up to 1,000,000 characters; log transactions up to 16 MiB by default; up to 100,000 pulled records per sync.

## Why not a full sync engine

A full sync engine with a server component handles more cases, but this library only provides the client side: a local store, a durable queue and a conflict hook, and leaves the server to the application.

## What was tested

The logic ran on the JVM only (JDK 21). Nothing ran on a device, an emulator or iOS. Tests use no external service: the loopback test starts a local HTTP server on 127.0.0.1 and no test calls a remote host. A log cut at every byte is reopened and compared with the last committed transaction; random operation sequences with failures converge on two stores and a server after `sync()`.

## How to verify

```
git clone https://github.com/Trysac/u521-kmp-local-first-store.git
cd u521-kmp-local-first-store
java scripts/Gradle.java test
java scripts/Check.java
```

`scripts/Check.java` runs the full local gate (format, lint, tests, coverage, docs, secrets, audit).

## Security

See [docs/SECURITY.md](docs/SECURITY.md) for the threat model.

## License

MIT
