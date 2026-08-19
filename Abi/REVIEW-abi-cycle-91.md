# Cycle 91 — Manifold injectSummaryIntoMiniBank getter

## Goal

Close the round-trip on Manifold's `injectSummaryIntoMiniBank`
boolean flag. The setter (setInjectSummaryIntoMiniBank) was
already exposed by cycle 50, but the getter was missing.
1 new symbol.

## New symbols (1)

| symbol | purpose |
|--------|---------|
| `TPipe_Manifold_getInjectSummaryIntoMiniBank` | 0/1 (round-trip with setInjectSummaryIntoMiniBank) |

## Source mods

### New bridge method (Kotlin)

1 new method in `NativeBridge.kt`. The field
`injectSummaryIntoMiniBank: Boolean` is `private var` on
Manifold, so the bridge uses Java reflection.

### New C entry point (Java @CEntryPoint)

1 new `@CEntryPoint` declaration in `TPipeBootstrap.java`.

### C header

`graalvm_abi.h` gained 1 new function declaration + a
doc comment block.

### C test

`test_manifold_summary_getters_cycle87_lifecycle` was extended
with:

* `injectSummaryIntoMiniBank` default = 0
* `injectSummaryIntoMiniBank` round-trip with setter
* `injectSummaryIntoMiniBank` reset to 0

## Test results

2511 PASS / 0 FAIL in `test_tpipe_abi`. The exit 139 (SIGSEGV)
is the pre-existing teardown segfault from cycle 34, unchanged
by this cycle.

## Next step

Remaining work for 1:1 ABI coverage:

1. **Kotlin lambda FFI** — see cycle 78 review for the full list
   of function-typed setters that are still blocked.
2. **Continue audit** — every cycle still turns up small sets
   of unused accessors. Cycle 92 will likely target more
   DistributionGrid status arrays
   (BootstrapCatalogSourceStatuses, PublicListingAutoRenewIds,
   PublicListingAutoRenewStatuses) and the TrustVerifier /
   DurableStore / SummaryAgent getters that didn't fit in
   cycle 88.
3. **Future refactor** — cycle 90 added the NULL guard but the
   bodies still use the old `sizeHolder`/`bytes` pattern. A
   future cycle can swap them to `readOutBuf`/`writeOutResult`
   for cleaner code (cosmetic, no behavior change).

## ABI symbol count

Before cycle 91: 956 TPipe_* function symbols.
After cycle 91:  957 TPipe_* function symbols (956 + 1 new
export).
