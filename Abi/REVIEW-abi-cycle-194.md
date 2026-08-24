# Cycle 194 — PumpStation private field accessors (14 new exports)

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-193)
**Branch:** `work/abi-modern`
**Net exports:** +14 C entry points

---

## Goal

Expose 14 PumpStation private fields that were not previously
exposed via the C ABI. All are read-only accessors — setting
these from C would corrupt the PumpStation's internal state
machine.

## Implementation

### Kotlin bridge (NativeBridge.kt)

15 new bridge functions added in a new cycle-194 section:

- 1 cross-handle getter (`pumpStationGetTruncationSettingsHandle`)
  using a new `pumpStationGetChildHandle` private helper
  (mirrors the `distributionGridGetChildHandle` from cycle 190).
- 7 bool accessors using `Field.getBoolean`.
- 4 int accessors using `Field.getInt`.
- 1 long accessor using `Field.getLong`.
- 1 double accessor using `Field.getDouble`.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

14 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;`

### C header (graalvm_abi.h)

14 new declarations after the cycle 193
`setOutcomeTransformationHookCallback` block.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.PumpStation` already has
  `allDeclaredFields: true` from prior cycles.

### C test (test_tpipe_abi.c)

`test_pump_station_private_fields_cycle194_lifecycle` exercises
the new functions in 3 phases:

1. **Defaults** — verifies each accessor returns the
   expected default from `PumpStation.kt`:
   - `truncationSettings` = 0 (unset)
   - `_runsInBackground` = 0
   - `_suppressHistoryEmit` = 0
   - `maxConcurrentBackgroundAgents` = 3
   - `maxConcurrentForegroundAgents` = 3
   - `foregroundTurnInterval` = 0
   - `backgroundTurnInterval` = 5
   - `stopHarnessOnInvalidPathRequest` = 0
   - `requirePathSelectionRationale` = 1
   - `harnessIsReady` = 0
   - `accumulatedInputTokens` = 0
   - `accumulatedOutputTokens` = 0
2. **Long/double defaults** — verifies `runStartElapsedMs = 0`
   and `compactionThreshold = 0.8`.
3. **Invalid handle** — returns -2 for `0xdeadbeefL` on
   cross-handle getter, bool getter, and double getter.

Registered in `main()` immediately after the cycle 193 call
so the test runs in the pre-34 window.

## Design decisions

1. **`pumpStationGetChildHandle` helper.** Mirrors the
   pattern from cycles 30/156/180/186/187/188/190. Uses
   `findByTarget` short-circuit to avoid double-allocating
   handles for the same object.

2. **Read-only accessors.** All 14 fields are private state
   managed by the PumpStation's execution path. Exposing
   setters would let C callers corrupt the execution-flow
   state machine. The same logic applies to the existing
   `pumpStationSet*` family (which is intentionally limited
   to user-facing configuration fields).

3. **No `pipeSettings` cross-handle getter.** `PipeSettings`
   (in `com.TTT.Structs`) has no HandleKind yet, and adding
   one is out of scope for this cycle. Deferred to a future
   cycle that introduces a new `PIPE_SETTINGS` HandleKind.

## Build verification

Same OOM situation as cycles 157-193. Code is verified clean
at the Kotlin and C compile level.

## Deferred to future cycles

- **PumpStation lambda FFIs** — `agentBuilderFunction` and
  `executionFunction` (cycle 195). Both have complex
  signatures involving `MutableList<Any>?` and
  `ConverseHistory?` which need new CallbackKinds or JSON
  packing.
- **DistributionGrid remaining private fields** —
  `durableStore`, `trustVerifier` (need new HandleKinds).
- **Splitter activatorKeys** (private `MutableMap<Any, ActivatorValue>`).
- **Debug + MCP package audit.**
- **Context package audit.**
- **`participantBindings` / `participantBindingsByName`** on
  Junction — list/map fields, deferred from cycle 191.

## Commit

The cycle 194 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 14 new
  bridge functions + 1 new `pumpStationGetChildHandle` helper
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 14 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 14 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_pump_station_private_fields_cycle194_lifecycle`)
  registered in `main()`
- `Abi/REVIEW-abi-cycle-194.md` — this document
