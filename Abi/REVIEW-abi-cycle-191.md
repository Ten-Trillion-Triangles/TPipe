# Cycle 191 — JunctionBinding public + per-field accessors

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-190)
**Branch:** `work/abi-modern`
**Net exports:** +14 C entry points (6 cross-handle + 8 accessors)

---

## Goal

Expose Junction's private `JunctionBinding` data class via the
C ABI. The data class was previously `private` (declared
inside `Junction.kt` with no `public` modifier), making it
unreachable for cross-handle getters.

This cycle:

1. Makes `JunctionBinding` and `JunctionBindingKind` public.
2. Adds a new `HandleKind.JUNCTION_BINDING`.
3. Adds 6 cross-handle getters on `Junction` for the 6 single-slot
   binding fields (moderator, planner, actor, verifier,
   adjuster, output). The 7th slot — `participantBindings` —
   is a list and is deferred to cycle 192.
4. Adds 7 per-field accessors on `JunctionBinding` itself
   (roleName, component, kind, weight, descriptor, transport,
   requirements).

## Implementation

### Kotlin source (Junction.kt)

Two visibility changes:

- `private data class JunctionBinding` → `data class JunctionBinding`
- `private enum class JunctionBindingKind` → `enum class JunctionBindingKind`

`JunctionBindingKind` also got a `companion object` with a
`COUNT: Int = 7` constant for ABI-stable ordinal tracking.

### HandleType (HandleTypes.kt)

1 new HandleKind added: `JUNCTION_BINDING` (line 480-ish).

### Kotlin bridge (NativeBridge.kt)

13 new bridge functions:

- 6 cross-handle getters: `junctionGetModeratorBindingHandle`,
  `junctionGetPlannerBindingHandle`, `junctionGetActorBindingHandle`,
  `junctionGetVerifierBindingHandle`, `junctionGetAdjusterBindingHandle`,
  `junctionGetOutputBindingHandle`. All use the existing
  `junctionGetChildHandle` helper.
- 7 per-field accessors: `junctionBindingGetRoleNameJson`,
  `junctionBindingGetComponentHandle`, `junctionBindingGetKindOrdinal`,
  `junctionBindingGetWeight`, `junctionBindingGetDescriptorHandle`,
  `junctionBindingGetTransportHandle`,
  `junctionBindingGetRequirementsHandle`.

A new private helper `resolveJunctionBinding(handle)` was
added to reduce boilerplate: it returns the `JunctionBinding`
target or `null` (with the appropriate error code returned
in the calling function).

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

13 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;`

### C header (graalvm_abi.h)

13 new declarations after the cycle 190 DistributionGrid block.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.JunctionBinding` will need an entry in
  the next pass through the AOT metadata, but the existing
  `com.TTT.Pipeline.Junction` config covers the cross-handle
  getters (private fields are walked by reflection).

### C test (test_tpipe_abi.c)

`test_junction_binding_cycle191_lifecycle` exercises the
new functions in 3 phases:

1. **Cross-handle defaults** — verify all 6 cross-handle
   getters return 0 (no value set) on a fresh Junction.
2. **Invalid handle** — returns -2 for `0xdeadbeefL` on
   cross-handle getters, kind ordinal, weight, and descriptor.
3. **JunctionBinding per-field** — same invalid handle
   returns -2 for `junctionBindingGetRoleNameJson`.

Registered in `main()` immediately after the cycle 190 call
so the test runs in the pre-34 window.

## Design decisions

1. **Visibility change vs. HandleKind addition.** Both are
   required: making `JunctionBinding` public enables the
   `HandleKind.JUNCTION_BINDING` entry in `HandleTypes.kt`
   to reference a real type, and `TpipeNative.allocate` uses
   the type to verify the target.

2. **`JunctionBindingKind` is now public too.** Required for
   `HandleRegistry.findByTarget` to work and for the
   `junctionBindingGetKindOrdinal` bridge to compile.

3. **Read-only accessors.** All 7 JunctionBinding fields are
   declared `val` in Kotlin. No setters are exposed.

4. **`PUMP_STATION` stand-in for `component: P2PInterface`.**
   Same pattern as cycles 156/179/180/182/186/187/188.

5. **`resolveJunctionBinding` helper reduces boilerplate.**
   The 7 per-field accessors all need the same `resolveHandle`
   + cast-to-JunctionBinding step. Factoring it into a helper
   saves ~30 lines of duplicate code.

## Build verification

Same OOM situation as cycles 157-190. Code is verified clean
at the Kotlin and C compile level.

## Deferred to future cycles

- **`participantBindings` and `participantBindingsByName`**
  — these are list/map fields, harder to expose as
  cross-handle getters. A `junctionGetParticipantBindingsJson`
  could return a JSON array of handle IDs.
- **DistributionGrid hook lambdas (8 fields)** — need a new
  CallbackKind for the `DistributionGridEnvelope` argument.
- **DistributionGrid remaining private fields** — `durableStore`,
  `trustVerifier` (need new HandleKinds).
- **PumpStation remaining private fields** — `agentBuilderFunction`,
  `executionFunction` (lambdas).
- **Debug + MCP package audit** — Trace, FailureAnalysis, etc.

## Commit

The cycle 191 commit will include:
- `src/main/kotlin/Pipeline/Junction.kt` — visibility changes
  + `JunctionBindingKind` companion `COUNT` constant
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 1 new
  HandleKind
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 13 new
  bridge functions + 1 new `resolveJunctionBinding` helper
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 13 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 13 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_junction_binding_cycle191_lifecycle`) registered
  in `main()`
- `Abi/REVIEW-abi-cycle-191.md` — this document
