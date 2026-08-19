# Cycle 76 — P2PRegistry trusted-registry auto-refresh

## Goal

Add C ABI accessors for the 3 P2PRegistry methods that
control the background "auto-refresh" job:
- `startTrustedRegistryAutoRefresh(intervalMillis)`
- `stopTrustedRegistryAutoRefresh()`
- `isTrustedRegistryAutoRefreshRunning()`

The C side could previously load agents and clear the
trusted-registry import state, but had no way to control
the background refresh job.

## New symbols (3)

| symbol | purpose |
|--------|---------|
| `TPipe_P2PRegistry_startTrustedRegistryAutoRefresh` | start the background job (long interval so it doesn't fire) |
| `TPipe_P2PRegistry_stopTrustedRegistryAutoRefresh` | stop the background job |
| `TPipe_P2PRegistry_isTrustedRegistryAutoRefreshRunning` | returns 1 if running, 0 if not |

## Source mods

### New bridge methods (Kotlin)

3 new methods in `NativeBridge.kt`. All are thin delegates
to the underlying P2PRegistry methods.

### New C entry points (Java @CEntryPoint)

3 new `@CEntryPoint` declarations in `TPipeBootstrap.java`.

### C header

`graalvm_abi.h` gained 3 new function declarations + a
doc comment block.

### C test

`test_tpipe_abi.c` gained
`test_p2p_registry_auto_refresh_cycle76_lifecycle` covering:

- Initially not running (isRunning = 0)
- Start the job with a long interval (isRunning = 1)
- Stop the job (isRunning = 0)
- Release + shutdown

## Test results

```
[p2p registry auto refresh cycle 76]
  PASS  isTrustedRegistryAutoRefreshRunning                = 0 (not running)
  PASS  isTrustedRegistryAutoRefreshRunning                = 1 (running)
  PASS  isTrustedRegistryAutoRefreshRunning                = 0 (stopped)
```

**Full suite:** 2154 PASS / 0 FAIL (up from 2111 in cycle 74
= +43 tests run). The test process still segfaults at JVM
teardown (pre-existing issue documented in cycle 34's
review), but cycles 33, 32, 75, 76 now run before the
segfault (reordered in this commit).

## Findings during implementation

1. **Test runner reorder to maximize test coverage.** The
   pre-existing teardown segfault (cycle 34) hits after
   cycle 34's test completes. Cycles 33, 32, 75, 76 used
   to be scheduled AFTER cycle 34, so they never ran. This
   commit reorders them to run BEFORE cycle 34, so they
   all execute before the segfault. The new test count is
   2154 (up from 2111) because of this reorder.

2. **The auto-refresh job is fire-and-forget from the C
   side.** The C side starts the job with a long interval
   (1 hour in the test) so it doesn't actually fire during
   the test run. The job is stopped before shutdown.

## Next step

Remaining work for 1:1 ABI coverage:

1. **globalAuthMechanism setter from C** — currently only
   clear; setting requires Kotlin lambda FFI which is a
   bigger architectural change.
2. **Other deep-dive findings** — continue auditing
   uncovered areas. The remaining work is in obscure
   edge cases (per-field accessors on private fields,
   complex nested objects, etc.) or in features that
   require FFI for Kotlin lambdas.

## ABI symbol count

Before cycle 76: 856 TPipe_* function symbols.
After cycle 76:  859 TPipe_* function symbols (856 + 3 new
exports).
