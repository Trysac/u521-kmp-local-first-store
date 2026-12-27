# Security notes

## Threat model

`io.github.trysac:kmp-local-first-store` is a library with one I/O component, `FileStorage`, which writes a local log file. The main risks are:

**Defended**

- **Crash or torn write**: a log cut at any byte reopens without losing a committed transaction; a truncated or corrupted tail is dropped on open, and each frame is checked with CRC32.
- **Partial failure of a transaction**: a failing block or I/O error leaves neither the record nor the queued operation visible.
- **Duplicate delivery**: each operation carries an idempotency key that is the same in every retry, so the server can deduplicate.
- **Invalid input**: ids and values are length-checked and rejected with `StoreException` codes.
- **Supply chain**: standard library and coroutines only; plugins and dependencies pinned to exact versions; lockfile; OSV-Scanner in the gates; actions pinned by commit SHA.
- **Leaked secrets**: `gitleaks` runs locally and in CI; `.env` files are git-ignored.

**Not defended**

- **Confidentiality of local data**: values are stored in plain text in memory or in the log file; no encryption is provided.
- **Hostile server**: the library trusts the `Remote` implementation for versions and results; a malicious server can set any value or version.
- **Concurrent writers on one file**: `FileStorage` assumes a single process owns the log; no file lock is taken.
- **Tampering with the log**: CRC32 detects accidental corruption, not deliberate modification.
- **Resource exhaustion by callers**: limits exist (512-character ids, 1,000,000-character values, 16 MiB per transaction by default, 100,000 pulled records per sync), but the queue and the in-memory state are otherwise unbounded.

Never deserialize untrusted bytes with `ObjectInputStream`; the log format is a custom binary layout parsed with bounds checks.

## Publishing

Releases are git tags; publishing to Maven Central needs a namespace account and a signing key, which are never stored in the repository.

To report a vulnerability, see [SECURITY.md](../SECURITY.md).
