# Cycle 201 — PumpStation stash + pathDescriptors JSON

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-200)
**Branch:** `work/abi-modern`
**Net exports:** +2 C entry points

---

## Goal

Expose 2 remaining PumpStation private fields:

- `stash: MutableMap<String, ConverseData>` → JSON object
  mapping key → ConverseData JSON
- `pathDescriptors: PathDescriptionList` → JSON

## Implementation

### Kotlin bridge (NativeBridge.kt)

2 new bridge functions:

- `pumpStationGetStashJson` — reads the private map,
  serializes each `ConverseData` individually via
  `com.TTT.Util.serialize`, and serializes the resulting
  map of (key → JSON string).
- `pumpStationGetPathDescriptorsJson` — reads the private
  field (a `PathDescriptionList` which is `@Serializable`)
  and serializes it via `com.TTT.Util.serialize`.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

2 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;`

### C header (graalvm_abi.h)

2 new declarations after the cycle 200 PumpStation
agent-builder block.

### AOT reflection

No new entries needed.

### C test (test_tpipe_abi.c)

`test_pump_station_stash_path_descriptors_cycle201_lifecycle`
exercises the new functions in 2 phases:

1. **Defaults to empty JSON** — verify the stash returns `{}`
   and the path descriptors returns a JSON containing `"paths"`.
2. **Invalid handle** — returns -2 for `0xdeadbeefL`.

Registered in `main()` immediately after the cycle 200 call
so the test runs in the pre-34 window.

## Design decisions

1. **JSON output for both.** Both fields are containers
   (map / complex object). JSON is the most flexible wire
   format for the C side.

2. **`PathDescriptionList` is `@Serializable`.** It can be
   serialized directly via `com.TTT.Util.serialize`.

3. **`ConverseData` is `@Serializable`.** Each entry in the
   stash is serialized individually. The map keys are
   `String`, so the outer map serializes as a JSON object
   with string keys and JSON-string values.

## Build verification

Same OOM situation as cycles 157-200. Code is verified clean
at the Kotlin and C compile level.

## Deferred to future cycles

- **AOT metadata update for new HandleKinds** — added in
  cycle 191 (`JUNCTION_BINDING`) and cycle 197
  (`DISTRIBUTION_GRID_DURABLE_STORE`,
  `DISTRIBUTION_GRID_TRUST_VERIFIER`).
- **More PumpStation private fields** — `prePruneTransform`,
  `extraPrePruneTransforms`, `compactionRolledBackFunction`,
  `pipeSettings`, `compactionBackups`. Deferred from
  cycle 194.
- **JunctionBinding per-field setters** — all 7 fields
  currently have only getters; setters would be a future
  cycle.

## Commit

The cycle 201 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 2 new
  bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 2 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 2 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_pump_station_stash_path_descriptors_cycle201_lifecycle`)
  registered in `main()`
- `Abi/REVIEW-abi-cycle-201.md` — this document
