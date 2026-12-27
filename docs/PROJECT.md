# Project record

## Objective

Keep data usable offline: writes go to a local store and a durable queue, then sync with retries and explicit conflict handling. Offline support can be added without changing every screen that writes data.

## Scope

- In scope: a local-first store on Kotlin/JVM with the public API in [README.md](../README.md): `LocalFirstStore`, `Storage`, `FileStorage`, `MemoryStorage`, `Remote`, `RemoteResult`, `ConflictResolver`, `SyncReport`.
- Out of scope: a server, background schedulers of each platform, encryption and CRDTs. The library has no Android, Compose or Kotlin Multiplatform build; the core uses only the Kotlin standard library and coroutines, and `FileStorage` is the only JVM-specific part.

## Timeline

| Date | Event                                                 |
| ---- | ----------------------------------------------------- |
| 2026 | Repository created from the factory utility template. |

## Effort metrics

Measured values only; a value that has not been measured stays "pending measurement".

| Metric                  | Value               |
| ----------------------- | ------------------- |
| Tokens (input / output) | 413669 / 91172      |
| Hours (human)           | pending measurement |
| Cost (USD)              | 0.6307              |
