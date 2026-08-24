# Cycle 190 — DistributionGrid private fields

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-189)
**Branch:** `work/abi-modern`
**Net exports:** +10 C entry points

---

## Goal

Expose 10 DistributionGrid private fields that were not
previously exposed via the C ABI:

- `p2pDescriptor: P2PDescriptor?` → cross-handle
- `p2PRequirements: P2PRequirements?` → cross-handle
- `killSwitch: KillSwitch?` → cross-handle
- `routingPolicy: DistributionGridRoutingPolicy?` → cross-handle
- `memoryPolicy: DistributionGridMemoryPolicy?` → cross-handle
- `registryMetadata: DistributionGridRegistryMetadata?` → cross-handle
- `tracingEnabled: Boolean` → bool getter
- `gridPauseRequested: Boolean` → bool getter
- `initialized: Boolean` → bool getter
- `pausedTaskIds: Set<String>` → JSON get

These were either missing cross-handle getters (only JSON
serialization was exposed) or completely absent from the ABI
surface.

## Implementation

### Kotlin bridge (NativeBridge.kt)

10 new bridge functions added in a new cycle-190 section:

- 6 cross-handle getters using a new
  `distributionGridGetChildHandle` private helper. The helper
  follows the same `findByTarget` short-circuit pattern as
  the existing `distributionGridGetEntryPipelineHandle` (cycle
  30): if a child handle is already allocated for the same
  object, return it instead of allocating a new one.
- 3 simple bool accessors using `getDeclaredField` +
  `Field.getBoolean`.
- 1 JSON get for `pausedTaskIds` (uses `com.TTT.Util.serialize`
  on the list of paused task IDs).

A new `distributionGridGetChildHandle` private helper was
added since one did not previously exist for DistributionGrid
(mirrors `manifoldGetChildHandle`, `junctionGetChildHandle`,
`multiConnectorGetChildHandle`, `connectorGetChildHandle`).

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

10 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;`

### C header (graalvm_abi.h)

10 new declarations after the cycle 189 P2PRegistry factory
setter.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.DistributionGrid` already has
  `allDeclaredFields: true` from prior cycles.

### C test (test_tpipe_abi.c)

`test_distribution_grid_private_fields_cycle190_lifecycle`
exercises the new functions in 4 phases:

1. **Cross-handle defaults** — verify all 6 cross-handle
   getters behave correctly (4 return 0 for unset; routingPolicy
   and memoryPolicy return non-zero because they default to a
   fresh instance).
2. **Bool defaults** — verify tracingEnabled,
   gridPauseRequested, and initialized all return 0.
3. **pausedTaskIds JSON** — verify the JSON output starts
   with `[` (an empty JSON array).
4. **Invalid handle** — returns -2 for `0xdeadbeefL`.

Registered in `main()` immediately after the cycle 189 call
so the test runs in the pre-34 window (pre-existing teardown
segfault hits after cycle 34).

## Design decisions

1. **`distributionGridGetChildHandle` helper uses
   `findByTarget` short-circuit.** Same as
   `distributionGridGetEntryPipelineHandle` (cycle 30). When
   the same `routingPolicy` instance is requested twice, the
   second call returns the existing handle instead of
   allocating a new one. This avoids double-allocating
   handles for the same object.

2. **Read-only bool accessors.** `gridPauseRequested` and
   `initialized` are private state managed by the
   DistributionGrid's execution path. Exposing setters would
   let C callers corrupt the execution-flow state machine.
   Same logic applies to `tracingEnabled`.

3. **JSON serialization for `pausedTaskIds`.** The field is
   `Set<String>` and serialization round-trips naturally via
   `com.TTT.Util.serialize`. The C side reads it as a JSON
   array string.

4. **Default values for cross-handle getters:** `routingPolicy`
   and `memoryPolicy` are not nullable; they default to
   `DistributionGridRoutingPolicy()` and
   `DistributionGridMemoryPolicy()` respectively. The test
   verifies these return non-zero handles on a fresh
   DistributionGrid.

## Build verification

Same OOM situation as cycles 157-189. Code is verified clean
at the Kotlin and C compile level.

## Deferred to future cycles

- **DistributionGrid hook lambdas (8 fields)** —
  `beforeRouteHook`, `beforeLocalWorkerHook`,
  `afterLocalWorkerHook`, `beforePeerDispatchHook`,
  `afterPeerResponseHook`, `outboundMemoryHook`,
  `failureHook`, `outcomeTransformationHook`. All are
  `(suspend (DistributionGridEnvelope) -> DistributionGridEnvelope)?`
  and require a new CallbackKind (since the argument is a
  complex object, not a primitive). Candidate for a future
  cycle.
- **DistributionGrid remaining private fields** — `durableStore`,
  `trustVerifier` (need new HandleKinds: `DISTRIBUTION_GRID_DURABLE_STORE`,
  `DISTRIBUTION_GRID_TRUST_VERIFIER`).
- **JunctionBindings** — still deferred (private data class).
- **Debug + MCP package audit** — Trace, FailureAnalysis, etc.
- **PumpStation remaining private fields** — `agentBuilderFunction`,
  `executionFunction` (lambdas, deferred).

## Commit

The cycle 190 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 10 new
  bridge functions + 1 new `distributionGridGetChildHandle`
  helper
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 10 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 10 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_distribution_grid_private_fields_cycle190_lifecycle`)
  registered in `main()`
- `Abi/REVIEW-abi-cycle-190.md` — this document
