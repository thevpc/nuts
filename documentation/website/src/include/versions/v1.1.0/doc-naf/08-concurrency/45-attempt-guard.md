---
title: Attempt Guard
---

`NAttemptGuard` (since 1.2.0) locks an operation after **N consecutive failures**, with an
**exponential, capped** lock duration. Use it for brute-force protection of logins, 2FA
codes, PINs and similar checks. It is the "temporary lockout" model of Keycloak or ASP.NET
Identity. A rate limit does not fit this case: it refills over time, and it does not reset
on success.

### Example

```java
NAttemptGuard guard = NAttemptGuardFactory.of()          // or NAttemptGuardFactory.of(store)
        .ofBuilder("2fa:" + userId)
        .maxFailures(5)                                  // lock after 5 consecutive failures
        .baseLock(NDuration.ofSeconds(30))               // first lock: 30s
        .multiplier(2)                                   // then 60s, 120s, ...
        .maxLock(NDuration.ofMinutes(30))                // ... up to 30 min
        .failureWindow(NDuration.ofHours(1))             // forget after 1h without failure (optional)
        .build();

NAttemptGuardState s = guard.check();
if (s.locked()) {
    // refuse, e.g. HTTP 429 with "Retry-After: " + s.retryAfter().toSeconds()
} else if (verify(code)) {
    guard.recordSuccess();
} else {
    s = guard.recordFailure();   // s.locked() becomes true on the 5th failure
}
```

### Semantics

* The guard locks once `failures >= maxFailures`. The n-th lock lasts `min(baseLock * multiplier^(n-1), maxLock)`.
* **Failures recorded while locked are ignored**: they neither extend nor escalate the lock and are not counted. Hammering a victim's account therefore cannot keep it locked forever.
* When a lock expires the failure count restarts at 0 and the escalation level is kept, so the next `maxFailures` failures lock again, for longer.
* `recordSuccess()` and `reset()` clear failures, level and any active lock.
* With a `failureWindow`, a quiet period of that length clears failures and level. The period counts from the last failure or from the end of the last lock, whichever is later.
* `close()` does **not** delete the stored state.
* `check()` is read-only. `NAttemptGuardState` exposes `locked()`, `retryAfter()`, `lockedUntil()`, `failures()` and `level()`.
* The configuration is not persisted: every node builds the guard with its own settings over the shared state.
* `clock(Clock)` injects a time source for tests.

### Persistence and clusters

The state lives in the factory's `NAttemptGuardStore`. The default store is in memory and
node-local. `NAttemptGuardStoreJdbc` (module `nuts-concurrent-jdbc`, table `attempt_guard`)
makes the guard survive restarts and hold across nodes. Every mutation is a compare-and-save,
so concurrent failures on several nodes are all counted. A failure is never silently dropped:
if the store stays contended, `recordFailure()` reports the guard as locked (fail closed).
Nodes must have synchronised clocks (NTP), because lock deadlines are absolute.
