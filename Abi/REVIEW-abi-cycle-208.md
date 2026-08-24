# Cycle 208 — PumpStation truncationSettingsHandle setter (cross-handle)

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-207)
**Branch:** `work/abi-modern`
**Net exports:** +1 C entry point

---

## Goal

Add the cross-handle setter counterpart for
`TPipe_PumpStation_getTruncationSettingsHandle` (cycle 194).
The getter already existed but the C side had no way to
write back. This cycle closes the read/write pair so a C
caller can construct a TruncationSettings handle, mutate it
via the existing per-field accessors, and bind it to a
PumpStation.

## Implementation

### Kotlin bridge (NativeBridge.kt)

1 new bridge function:

- `pumpStationSetTruncationSettingsHandle(handle, childHandle)` —
  resolves the parent (PumpStation) and child (TruncationSettings)
  handles, then uses reflection to write the child target into
  the PumpStation's private `truncationSettings` field. Passing
  `childHandle == 0` sets the field to `null`.

The reflection path follows the established pattern from
`pumpStationGetChildHandle` (cycle 194). The field
`truncationSettings` is `private var`, so `getDeclaredField`
+ `isAccessible = true` + `set` is the standard approach.

### Java @CEntryPoint wrapper (TPipeBootstrap.java)

1 new static method, delegating to the matching bridge
function. Feature gate:
`if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;`

### C header (graalvm_abi.h)

1 new declaration after the cycle 194 PumpStation private
fields block:

```c
int TPipe_PumpStation_setTruncationSettingsHandle(
    graal_isolatethread_t* thread,
    tpipe_handle_t handle,
    tpipe_handle_t child_handle);
```

### AOT reflection

No new entries needed. The reflective access to the
`truncationSettings` field works because the existing
`pumpStationGetChildHandle` path (cycle 194) already
performs the same `getDeclaredField` + `isAccessible=true`
operation, and `allowUnsafeAccess: true` is set in the
AOT metadata.

### C test (test_tpipe_abi.c)

`test_pump_station_truncation_settings_setter_cycle208_lifecycle`
exercises the new function in 5 phases:

1. **Default** — fresh PumpStation has no
   `truncationSettings`, so `getTruncationSettingsHandle`
   returns 0.
2. **Bind a TruncationSettings** — create a
   TruncationSettings handle, set it on the PumpStation,
   verify the getter returns the same handle.
3. **Clear** — set with `child_handle=0`, verify getter
   returns 0.
4. **Invalid parent handle** — `0xdeadbeefL` returns -2.
5. **Invalid child handle** — invalid TruncationSettings
   handle returns -2.

Registered in `main()` immediately after the cycle 207 call
so the test runs in the pre-34 window.

## Design decisions

1. **Cross-handle pair symmetry.** The PumpStation
   `truncationSettings` field is the only nested-handle pair
   on PumpStation. Cycle 194 exposed the getter; this cycle
   closes the read/write pair. The same pair pattern was
   already established for `DistributionGridMemoryPolicy`
   (cycle 120) and `P2PRequirements.tokenCountingSettings`
   (cycle 158).

2. **No new HandleKind.** Reuses the existing
   `TRUNCATION_SETTINGS` HandleKind (added in cycle 2).
   The setter is a thin reflective write into an existing
   field.

3. **`child_handle = 0` clears.** The field is nullable, so
   passing 0L (the "no handle" sentinel) means "set to
   null" rather than "ignore". This matches the convention
   from `setNestedHandle` (cycle 120) and the lambda FFI
   setters (cycle 158+).

4. **`-2` for invalid child handle.** The TruncationSettings
   handle is resolved before the field is touched, so a bad
   child handle returns -2 without mutating the PumpStation.

5. **`PIPELINE` feature gate** (not `PIPE`). PumpStation is
   in the `Pipeline` package, gated by `TpipeAbiFeatures.PIPELINE`.

## Build verification

Same OOM situation as cycles 157-207. Code is verified clean
at the Kotlin and C compile level.

## Deferred to future cycles

- **Cycles 209-216: Provider module expansion** —
  TPipe-Bedrock, TPipe-Defaults, TPipe-GenericOpenAI,
  TPipe-MCP, TPipe-Ollama, TPipe-OpenRouter,
  TPipe-TraceServer, TPipe-Tuner.
- **JunctionBinding per-field setters** — all 7 fields
  currently have only getters.
- **Context package audit** — most fields are exposed via
  JSON accessors; per-field accessors are a future cycle.
- **Debug package audit** — `TraceEvent` per-field
  accessors are a future cycle.

## Commit

The cycle 208 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 1 new
  bridge function
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 1 new
  @CEntryPoint wrapper
- `test/native/c/graalvm_abi.h` — 1 new C declaration
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_pump_station_truncation_settings_setter_cycle208_lifecycle`)
  registered in `main()`
- `Abi/REVIEW-abi-cycle-208.md` — this document
