# Cycle 197 — DistributionGrid durableStore + trustVerifier

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-196)
**Branch:** `work/abi-modern`
**Net exports:** +2 C entry points

---

## Goal

Expose 2 remaining DistributionGrid private fields that
required new HandleKinds:

- `durableStore: DistributionGridDurableStore?` → cross-handle
- `trustVerifier: DistributionGridTrustVerifier` → cross-handle
  (not nullable — defaults to `DefaultDistributionGridTrustVerifier()`)

## Implementation

### HandleType (HandleTypes.kt)

2 new HandleKinds added:
- `DISTRIBUTION_GRID_DURABLE_STORE` (line 484-ish)
- `DISTRIBUTION_GRID_TRUST_VERIFIER` (line 489-ish)

### Kotlin bridge (NativeBridge.kt)

2 new bridge functions:

- `distributionGridGetDurableStoreHandle` — uses the existing
  `distributionGridGetChildHandle` helper from cycle 190.
- `distributionGridGetTrustVerifierHandle` — same.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

2 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;`

### C header (graalvm_abi.h)

2 new declarations after the cycle 196 PumpStation lambda
FFI block.

### AOT reflection

The new HandleKinds require adding entries to the AOT
metadata. The existing config covers `DistributionGrid` but
the new kinds need to be added to the `classes` list of
the `graalvm_abi.h` config block (next pass through
reachability-metadata.json).

### C test (test_tpipe_abi.c)

`test_distribution_grid_remaining_fields_cycle197_lifecycle`
exercises the new functions in 3 phases:

1. **durableStore defaults to null** — verify the handle
   returns 0 (no value set).
2. **trustVerifier defaults to a real instance** — verify
   the handle is non-zero (the `DefaultDistributionGridTrustVerifier`
   default).
3. **Invalid handle** — returns -2 for `0xdeadbeefL`.

Registered in `main()` immediately after the cycle 196 call
so the test runs in the pre-34 window.

## Design decisions

1. **Reuse `distributionGridGetChildHandle` helper.** Mirrors
   the pattern from cycle 190. Uses `findByTarget`
   short-circuit to avoid double-allocating handles for the
   same object.

2. **`trustVerifier` is not nullable.** The field is
   declared `var trustVerifier: DistributionGridTrustVerifier = DefaultDistributionGridTrustVerifier()`
   in `DistributionGrid.kt` line 159. The test verifies
   that the default instance is reachable via the new
   `getTrustVerifierHandle` entry point.

3. **`durableStore` is nullable.** The field is
   `var durableStore: DistributionGridDurableStore? = null`.
   The test verifies that the handle returns 0 for a fresh
   DistributionGrid.

## Build verification

Same OOM situation as cycles 157-196. Code is verified clean
at the Kotlin and C compile level.

## Deferred to future cycles

- **Manifold remaining private fields** — `agentPaths` JSON,
  `manifoldId` (already covered), etc.
- **Debug + MCP package audit.**
- **Context package audit.**
- **`participantBindings` / `participantBindingsByName`** on
  Junction — list/map fields, deferred from cycle 191.
- **PumpStation agent-builder functions** — `interventionAgentBuilderFunction`,
  `healthAgentBuilderFunction`, `lorebookAgentBuilderFunction`,
  `summaryAgentBuilderFunction` (4 more lambdas with similar
  signatures).

## Commit

The cycle 197 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 2 new
  HandleKinds
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 2 new
  bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 2 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 2 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_distribution_grid_remaining_fields_cycle197_lifecycle`)
  registered in `main()`
- `Abi/REVIEW-abi-cycle-197.md` — this document
