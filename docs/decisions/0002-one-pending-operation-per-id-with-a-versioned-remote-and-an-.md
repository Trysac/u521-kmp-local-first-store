# One pending operation per id with a versioned remote and an optional pull

Status: accepted (generated, pending human review)

## Context

Offline writes need a durable queue, retries that cannot duplicate effects, and conflict handling, without a server or CRDTs. The specification names no success result and no way to learn server changes.

## Decision

Each id has at most one queued operation, replaced on every local change, so merging and put-then-delete cancellation are local rules. Operations carry an idempotency key and the server version they were based on. RemoteResult.Ok returns the new version and Remote has an optional pull() so stores converge after sync(). Storage transactions are synchronous blocks applied atomically; FileStorage appends one CRC-framed record per transaction and truncates a torn tail on open.

## Consequences

Ordering is per id and across ids by queue sequence, and intermediate values of one id are never sent. A change merged after an uncertain send gets a new key and may conflict with its own earlier send, which the resolver handles. Remotes must deduplicate by idempotency key. The log has no compaction yet.
