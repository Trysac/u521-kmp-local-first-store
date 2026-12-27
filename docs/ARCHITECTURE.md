# Architecture

`LocalFirstStore` sits on a `Storage` (key/value with atomic transactions) and a `Remote`.

## Layout in storage

| Key | Content |
|---|---|
| `r/<id>` | local value of the record |
| `q/<id>` | the single pending operation of the id |
| `f/<id>` | the last rejected operation of the id |
| `b/<id>` | last server value and version known (the base for conflicts) |
| `m/seq` | operation sequence counter |

`put` and `delete` change `r/` and `q/` in one `Storage.transaction`. A queue holds one operation per id, so merging replaces it. A `put` of a record never sent (base version 0, no attempt) followed by a `delete` removes the operation.

## Sync

`sync()` runs under a mutex. It sends the operations ordered by sequence, skips those under backoff (`notBefore`), and commits each result in its own transaction that re-reads the queue, so a change made while a send was in flight is kept. `Ok` clears the operation and records the new version as base. `Retryable` counts an attempt and sets `notBefore`. `Rejected` moves the operation to `f/`. `Conflict` calls the `ConflictResolver` with base, local and server values and re-queues the resolved value on the server version, for at most three rounds per id per sync. After sending, `Remote.pull()` records newer than the local base are applied to ids without a pending operation.

## FileStorage log

Each transaction is a frame: int length, payload, int CRC32. Opening replays the frames up to the first incomplete or invalid one and truncates the rest. Writes are positional and flushed before the transaction becomes visible in memory.

## Limits

Ids up to 512 characters, values up to 1,000,000 characters, log transactions up to 16 MiB, pulled records up to 100,000 per sync. Errors are `StoreException` with a stable `code`.
