# Cycle 87 — Manifold summary getters

## Goal

Close the round-trip on Manifold's two summary state fields.
The setters (setSummaryMode, setSummaryMiniBankKey) were
already exposed by cycles 35 and 50, but the corresponding
getters were missing. 2 new symbols.

## New symbols (2)

| symbol | purpose |
|--------|---------|
| `TPipe_Manifold_getSummaryModeOrdinal` | SummaryMode ordinal (0=APPEND, 1=REGENERATE) |
| `TPipe_Manifold_getSummaryMiniBankKey` | string (default "manifold.summary") |

## Source mods

### New bridge methods (Kotlin)

2 new methods in `NativeBridge.kt`. The fields
`summaryMode: SummaryMode` and `summaryMiniBankKey: String`
are private on Manifold, so the bridge uses Java reflection.

### New C entry points (Java @CEntryPoint)

2 new `@CEntryPoint` declarations in `TPipeBootstrap.java`.
The string-out param follows the standard
`readOutBuf` + `writeOutResult` helper pattern from cycle 80.

### C header

`graalvm_abi.h` gained 2 new function declarations + a
doc comment block.

### C test

`test_tpipe_abi.c` gained
`test_manifold_summary_getters_cycle87_lifecycle` covering:

* `summaryMode` default = 0 (APPEND)
* `summaryMode` round-trip with setSummaryMode
* `summaryMode` invalid ordinal → -5
* `summaryMiniBankKey` default contains "manifold.summary"
* `summaryMiniBankKey` round-trip with setSummaryMiniBankKey
* 2 negative-path tests (invalid handle, NULL bufferSize)

## Test results

2467 PASS / 0 FAIL in `test_tpipe_abi`. The exit 139 (SIGSEGV)
is the pre-existing teardown segfault from cycle 34, unchanged
by this cycle.

## Next step

Remaining work for 1:1 ABI coverage:

1. **Kotlin lambda FFI** — see cycle 78 review for the full list
   of function-typed setters that are still blocked.
2. **Continue audit** — cycle 88 will likely target
   DistributionGrid registry state (registry id, trust domain,
   lease settings) which is partially exposed but the
   `set*` setters may be missing for some fields.
3. **Backport the NULL bufferSize fix** to the cycle 79 C
   entry points (see cycle 80 review).

## ABI symbol count

Before cycle 87: 946 TPipe_* function symbols.
After cycle 87:  948 TPipe_* function symbols (946 + 2 new
exports).
