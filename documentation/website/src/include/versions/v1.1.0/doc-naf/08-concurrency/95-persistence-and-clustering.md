---
title: Persistence and Clustering
---

Every stateful concurrent tool keeps its state in a pluggable **store**. The default stores are
in memory, so they are node-local and lost on restart. The `nuts-concurrent-jdbc` module ships
a JDBC store for each tool (PostgreSQL, MySQL, Oracle, SQL Server, generic SQL/H2). With a
JDBC store the tool survives restarts and stays correct when several nodes share the same
database. No Redis is needed.

### How it works (since 1.2.0)

Load/save stores carry a `version` and expose `compareAndSave(next, expectedVersion)`.
The tools run `load → compute → compareAndSave` and retry on conflict. In SQL that is a
single conditional statement: `UPDATE … SET …, version = version + 1 WHERE id = ? AND version = ?`.
Tools that execute work (once value, cached value refresh, retry call, saga) also write an
**execution lease** (owner + deadline) through the same compare-and-save, so exactly one node
executes. A crashed owner's lease is taken over once it expires (default 5 minutes, extended
on every state write). `NLockStore` is operation-based (`tryAcquire`, `renew`, `release`), and
each operation is a single conditional statement.

Third-party stores that do not implement `compareAndSave` keep the pre-1.2 behaviour: an
unconditional save, which is correct only when a single JVM uses the store.
Existing tables need the `version` column: see `nuts-concurrent-jdbc/src/main/sql/UPGRADE.md`.

### Guarantees per tool (with a shared JDBC store)

| Tool | Survives a restart | Correct across nodes | On store contention |
|---|---|---|---|
| `NRateLimitValue` | yes (tokens) | yes, the limit is exact | fails closed (not allowed) |
| `NAttemptGuard` | yes (failures, level, lock) | yes, no lost failure | fails closed (reported locked) |
| `NCircuitBreakerCall` | yes (an open circuit stays open) | yes, every failure is counted and the state is shared | outcome recording retries up to 200 times |
| `NOnceValue` (with an id) | yes (no recomputation, failures are final too) | yes, computed once and the others wait | — |
| `NCachedValue` (with an id) | yes (valid until its expiry) | yes, one node refreshes and everyone sees the refresh | throws after 200 attempts |
| `NRetryCall` | yes (result and attempt count) | yes, one execution at a time, lease takeover after a crash | claim fails with an exception |
| `NSagaCallable` | yes (steps already run are not re-run) | yes, one executor, the others get "already running" | claim fails with an exception |
| `NLock` (`NLockFactory.of(store)`) | lease-based | yes, one owner; an expired lease goes to exactly one taker; no foreign release or renew | — |
| `NBulkheadCall` | configuration only | **node-local by design**: permits are per JVM (`NBulkheadCallBackendAsSemaphore`) | — |
| `NWorkBalancer` | configuration only | **node-local by design**: running jobs and worker load are per JVM | — |

### Node-local by design

* **Anonymous** `NOnceValue` and `NCachedValue` (created without an id, for instance with
  `NOnceValue.ofSupplier(...)` or `NCachedValue.of(supplier)`) never touch a store. They can
  never be shared, because their id is random. Give them an id to make them persistent and
  cluster-wide.
* `NBulkheadCall` limits concurrency **per JVM**. A cluster-wide bulkhead needs a
  store-backed `NBulkheadCallBackend`, which is not provided.
* `NWorkBalancer` balances jobs among the workers of one JVM.
* Memory and file locks (`NLockFactory.ofMem()`, file-based `NLock`, the workspace locks) are
  node-local or host-local. Use `NLockFactory.of(new NLockStoreJdbc(...))` for a cluster-wide lock.

### Assumptions and limits

* Leases, lock deadlines and windows use the application clock. Nodes must be NTP-synchronised.
* Store leases have **no fencing token**. A node paused longer than its lease (for example by a
  GC pause) can still act after another node took over. The state writes of the tools are
  protected (the stale owner's next compare-and-save fails), but side effects in user code are not.
* `close()` on a rate limit, once value, retry call, circuit breaker or bulkhead deletes the
  stored state for **all** nodes. `NAttemptGuard.close()` does not.
