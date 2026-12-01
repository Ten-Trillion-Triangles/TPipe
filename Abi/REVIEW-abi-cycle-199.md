# Cycle 199 — Manifold remaining private fields

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-198)
**Branch:** `work/abi-modern`
**Net exports:** +2 C entry points

---

## Goal

Expose 2 remaining Manifold private fields that were not
previously exposed via the C ABI:

- `workerComponentsByAgentName: MutableMap<String, P2PInterface>`
  → JSON object mapping agent name → PUMP_STATION handle
- `workingContentObject: MultimodalContent` → JSON for
  MultimodalContent

Most other Manifold fields were already covered by cycles
30/81/87/156/181/182/191/198. These 2 fields were missed.

## Implementation

### Kotlin bridge (NativeBridge.kt)

2 new bridge functions:

- `manifoldGetWorkerComponentsByAgentNameJson` — reads the
  private map, allocates a PUMP_STATION handle for each
  component (with `findByTarget` short-circuit), and
  serializes the map of name → handle ID.
- `manifoldGetWorkingContentObjectJson` — reads the private
  field and serializes the `MultimodalContent` to JSON.
  Returns the string `"null"` if the field is null (which
  shouldn't happen since the field defaults to a fresh
  `MultimodalContent()`, but defensive).

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

2 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;`

### C header (graalvm_abi.h)

2 new declarations after the cycle 198 Junction participant
bindings block.

### AOT reflection

No new entries needed.

### C test (test_tpipe_abi.c)

`test_manifold_remaining_fields_cycle199_lifecycle` exercises
the new functions in 3 phases:

1. **`workerComponentsByAgentName` defaults to empty** — verify
   the JSON object starts with `{`.
2. **`workingContentObject` defaults to a real MMC** — verify
   the JSON output is non-null.
3. **Invalid handle** — returns -2 for `0xdeadbeefL`.

Registered in `main()` immediately after the cycle 198 call
so the test runs in the pre-34 window.

## Design decisions

1. **JSON output for both.** Both fields are containers
   (map / complex object). JSON is the most flexible wire
   format for the C side.

2. **PUMP_STATION handle for each component.** The
   `workerComponentsByAgentName` map's values are
   `P2PInterface` instances. We use PUMP_STATION as the
   HandleKind stand-in (same pattern as cycles 153/155/156).

3. **Reuse `findByTarget` short-circuit.** The handle
   allocation is gated by `findByTarget` to avoid
   double-allocating handles for the same object.

## Build verification

Same OOM situation as cycles 157-198. Code is verified clean
at the Kotlin and C compile level.

## Deferred to future cycles

- **Debug package audit (Trace, FailureAnalysis, PipeTracer)**
  — covered in cycle 200.
- **Context package audit** — covered in cycle 201.
- **PumpStation agent-builder functions** —
  `interventionAgentBuilderFunction`, `healthAgentBuilderFunction`,
  `lorebookAgentBuilderFunction`, `summaryAgentBuilderFunction`
  (4 more lambdas with similar signatures). Cycle 202.
- **AOT metadata update for new HandleKinds** — added in
  cycle 197 (`DISTRIBUTION_GRID_DURABLE_STORE`,
  `DISTRIBUTION_GRID_TRUST_VERIFIER`) and cycle 191
  (`JUNCTION_BINDING`).

## Commit

The cycle 199 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 2 new
  bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 2 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 2 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_manifold_remaining_fields_cycle199_lifecycle`)
  registered in `main()`
- `Abi/REVIEW-abi-cycle-199.md` — this document
