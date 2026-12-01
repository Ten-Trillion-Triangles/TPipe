# Cycle 92 — DistributionGrid status arrays

## Goal

Expose 3 more DistributionGrid read-only accessors that
returned complex status objects / string lists, completing
the post-cycle-88 audit of public getters the C ABI was
missing.

## New symbols (3)

| symbol | purpose |
|--------|---------|
| `TPipe_DistributionGrid_getBootstrapCatalogSourceStatusesJson` | JSON array of status objects |
| `TPipe_DistributionGrid_getPublicListingAutoRenewIdsJson` | JSON array of strings |
| `TPipe_DistributionGrid_getPublicListingAutoRenewStatusesJson` | JSON array of status objects |

## Source mods

### New bridge methods (Kotlin)

3 new methods in `NativeBridge.kt`. The two complex status
arrays serialize each element via `Util.serialize(obj, encodedefault = true)`
(cycle 84/87's pattern) to produce one JSON object per
element, then joined into a JSON array. The simple ID list
reuses the `distributionGridListToJson` helper from cycle 88.

### New C entry points (Java @CEntryPoint)

3 new `@CEntryPoint` declarations in `TPipeBootstrap.java`,
all following the standard `readOutBuf` + `writeOutResult`
helper pattern with explicit `bufferSize.isNull()` guard.

### C header

`graalvm_abi.h` gained 3 new function declarations + a
doc comment block.

### C test

`test_distribution_grid_collection_getters_cycle88_lifecycle`
was extended with 3 default-empty (`[]`) checks for the new
status arrays.

## Test results

2517 PASS / 0 FAIL in `test_tpipe_abi`. The exit 139 (SIGSEGV)
is the pre-existing teardown segfault from cycle 34, unchanged
by this cycle.

## Next step

Remaining work for 1:1 ABI coverage:

1. **Kotlin lambda FFI** — see cycle 78 review for the full list
   of function-typed setters that are still blocked.
2. **Continue audit** — every cycle still turns up small sets
   of unused accessors. Cycle 93 will likely target the
   TrustVerifier / DurableStore / SummaryAgent getters on
   DistributionGrid and Manifold.
3. **Future refactor** — cycle 90 added the NULL guard but the
   bodies still use the old `sizeHolder`/`bytes` pattern. A
   future cycle can swap them to `readOutBuf`/`writeOutResult`
   for cleaner code (cosmetic, no behavior change).

## ABI symbol count

Before cycle 92: 957 TPipe_* function symbols.
After cycle 92:  960 TPipe_* function symbols (957 + 3 new
exports).
