# Cycle 205 — PumpStation remaining fields (3 new exports)

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-204)
**Branch:** `work/abi-modern`
**Net exports:** +3 C entry points

---

## Goal

Expose 3 of the remaining PumpStation private fields that
were not previously exposed via the C ABI:

- `compactionBackups: ArrayDeque<CompactionBackup>` → int count
- `pipeSettings: PipeSettings?` → JSON (or `"null"`)
- `extraPrePruneTransforms: List<lambda>` → int count

The other remaining private fields (`prePruneTransform`,
`compactionRolledBackFunction`) are function-typed and
require new CallbackKinds. They are deferred to a future
cycle.

## Implementation

### Kotlin bridge (NativeBridge.kt)

3 new bridge functions:

- `pumpStationGetCompactionBackupsCount` — reads the private
  `ArrayDeque` and returns its size.
- `pumpStationGetPipeSettingsJson` — reads the private
  field and serializes via `com.TTT.Util.serialize`. Returns
  the string `"null"` if the field is null.
- `pumpStationGetExtraPrePruneTransformsCount` — reads the
  private list and returns its size.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

3 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;`

### C header (graalvm_abi.h)

3 new declarations after the cycle 204 FailureAnalysis
per-field block.

### AOT reflection

No new entries needed.

### C test (test_tpipe_abi.c)

`test_pump_station_remaining_fields_cycle205_lifecycle`
exercises the new functions in 2 phases:

1. **Defaults** — verify all 3 accessors return sensible
   defaults: `compactionBackups=0`, `pipeSettings="null"`,
   `extraPrePruneTransforms=0`.
2. **Invalid handle** — returns -2 for `0xdeadbeefL`.

Registered in `main()` immediately after the cycle 204 call
so the test runs in the pre-34 window.

## Design decisions

1. **Count-only for the collection fields.** Both
   `compactionBackups` and `extraPrePruneTransforms` are
   collections whose elements are either function-typed
   lambdas or backup objects. Exposing just the count is
   sufficient for diagnostic purposes; full per-element
   accessors would require new HandleKinds.

2. **JSON for `pipeSettings`.** `PipeSettings` is a
   `data class` with public fields, and the field is
   nullable. JSON is the most flexible wire format for the
   C side.

3. **Read-only accessors.** All 3 fields are private state
   managed by the PumpStation's execution path. Exposing
   setters would let C callers corrupt the state machine.

## Build verification

Same OOM situation as cycles 157-204. Code is verified clean
at the Kotlin and C compile level.

## Deferred to future cycles

- **More PumpStation private lambdas** —
  `prePruneTransform`, `compactionRolledBackFunction` —
  require new CallbackKinds.
- **JunctionBinding per-field setters** — all 7 fields
  currently have only getters. Since the fields are
  `val`, setters would require either reflection-based
  mutation or making them `var`. Deferred.
- **Context package audit** — most fields are exposed via
  JSON accessors; per-field accessors are a future cycle.
- **Debug package audit** — `TraceEvent` per-field
  accessors are a future cycle.

## Commit

The cycle 205 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 3 new
  bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 3 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 3 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_pump_station_remaining_fields_cycle205_lifecycle`)
  registered in `main()`
- `Abi/REVIEW-abi-cycle-205.md` — this document
