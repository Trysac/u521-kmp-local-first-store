# Testing

## Running

```sh
java scripts/Gradle.java test   # JUnit 5 and jqwik tests
java scripts/Check.java         # every gate, as CI and the factory run it
```

## Test files

- `CodecTest.kt`: field encoding round trip including null, empty and unicode values; rejection of malformed text, operations and bases; the backoff table from 1 s to 5 min.
- `FileStorageTest.kt`: a log cut at every byte reopens without loss (`a log cut at any byte reopens without loss`); committed data survives reopen; a failing transaction leaves nothing behind; garbage or a bad checksum after the last good frame is dropped; a valid checksum with a malformed payload is dropped; oversized transactions are refused with `frame_too_large`; an unopenable path and a closed log give `io_error`.
- `LocalFirstStoreTest.kt`: local reads and writes without calling the remote; atomicity of failed transactions; ordered sync and merging of two changes of one id; put-then-delete of an unsent record sends nothing; idempotency key stability across retries; exponential backoff; rejected operations; `ServerWins`, `ClientWins` and a custom merge; delete in conflict; changes made during an in-flight send; `observe` without repeats; pull behaviour; typed input errors; corrupt stored operations; default clock and client id.
- `ConvergencePropertyTest.kt`: jqwik property `random operations converge after sync` with two stores and one fake server under random faults.
- `ReadmeExampleTest.kt`: runs the README example.
- `TestSupport.kt`: `ManualClock`, `FakeServer` with version and idempotency-key handling, and `FakeRemote` with scripted faults.

## Policy

- Tests exercise the public API and assert returned values, thrown exceptions and their codes.
- Property tests state invariants such as convergence and round trips.
- Tests are deterministic: no network, no wall clock, no dependence on test order.

## Layout

Tests live in `src/test/kotlin/io/github/trysac/kmp_local_first_store/`, one `*Test.kt` class per area.
