# Cycle 162 — PumpStation outputCaptureFunction Lambda FFI

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-161)
**Branch:** `work/abi-modern`
**Net exports:** +1 C entry point

---

## Goal

Close the deferred `outputCaptureFunction` lambda field on
PumpStation's PathObject class.

`outputCaptureFunction: (suspend (MultimodalContent) -> Unit)?` fires on
every successful return from PathObject.execute / executeLocal. The C
side receives an MMC handle and returns void. This matches the
existing `VOID_MMC_CALLBACK` (kind 12) signature perfectly.

The `revealWhen` field (2-arg Boolean) is deferred to a future
cycle because it requires a new CallbackKind
(`INT_STRING_BOOL` or similar) — the task state enum + MutableMap
context don't fit any existing kind cleanly. The MutableMap would
need to be serialized (e.g. as JSON) before being passed to the C
side.

## Implementation

### Kotlin bridge (NativeBridge.kt)

One new bridge function added in a new cycle-162 section:

- `pumpStationSetOutputCaptureFunctionCallback` — binds a token to
  `outputCaptureFunction` on every PathObject in the PumpStation.

The PumpStation has two internal maps of PathObject:
`pathList: MutableMap<String, PathObject>` and
`reservePaths: MutableMap<String, PathObject>` (line 1234, 1241).
The setter binds the callback to every PathObject in both maps. This
is necessary because the field lives on PathObject, not PumpStation,
and there can be multiple PathObject instances per station (one per
registered path).

The wrapper lambda uses the existing
`NativeCallbackDispatcher.fireVoidMmc(token, mmc)` to dispatch the
MMC to the C function. `token = 0` clears the field.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

One new static method:

- `TPipe_PumpStation_setOutputCaptureFunctionCallback`

### C header (graalvm_abi.h)

One new declaration.

### AOT reflection (reachability-metadata.json)

Added one new entry:

- `com.TTT.Pipeline.PathObject` (`allDeclaredFields: true`, `allDeclaredMethods: true`)

This ensures the reflective field access on PathObject's
`outputCaptureFunction` field compiles into the native image.

### C test (test_tpipe_abi.c)

`test_pump_station_output_capture_lambda_cycle162_lifecycle` exercises
the new function in 3 phases:

1. **token = 0** — clears the field on every PathObject (idempotent
   on default null state).
2. **Invalid handle** — returns -2 for `0xdeadbeefL`.
3. **Register + bind + release** — register a `VOID_MMC` callback
   (kind 12), bind via `setOutputCaptureFunctionCallback`, then
   release.

The C callback is a static no-op function. The test does not
exercise the actual Kotlin-to-C dispatch (which would require
firing the PathObject lifecycle), since the C ABI surface test only
needs to verify the binding mechanism works.

## Design decisions

1. **Iterate over all PathObjects in both maps.** PathObject is
   not a HandleKind, so we can't bind per-PathObject. The setter
   binds the callback to every PathObject in `pathList` and
   `reservePaths`. This is a fan-out: a single C token controls
   all PathObjects in the station. This matches the design pattern
   of "one output capture function for the whole station".

2. **Reused existing `VOID_MMC_CALLBACK` (kind 12).** The C
   signature `void fn(uint64_t, long)` matches the Kotlin type
   exactly. No new CallbackKind needed.

3. **Did not add a getter for outputCaptureFunction.** The field
   is function-typed and doesn't have a meaningful JSON
   representation. The setter is the only meaningful access.

4. **Deferred `revealWhen` (2-arg Boolean).** The C signature would
   need to be `int32_t fn(uint64_t, int32_t task_state_ordinal,
   const char* context_str, size_t context_len) — for
   (PumpStationTaskState, MutableMap<String, Any>) -> Boolean`.
   The MutableMap needs to be serialized as JSON (or key=value
   pairs) before being passed to the C side. This is a separate
   design decision deferred to a future cycle.

## Build verification

Same OOM situation as cycles 157-161. Code is verified clean at the
Kotlin and C compile level.

## Deferred to future cycles

- **PumpStation.revealWhen** — needs new CallbackKind (INT_STRING_BOOL
  or similar) for `(PumpStationTaskState, MutableMap<String, Any>) -> Boolean`
- **P2P lambda FFI candidates** (from cycles 158/159/161):
  - `P2PAgentListing.factory` (returns P2PInterface, not a handle)
  - `P2PHostedRegistry.authMechanism` (deferred from cycle 146 — may
    be on `P2PHostedRegistryPolicySettings`)
  - `KillSwitch` interface lambdas
- **Other P2P hosted registry nested fields** — see cycle 157 REVIEW
- **JunctionBinding setters** — see cycle 159 REVIEW
- **MCP + Debug package audit** — many types and function-typed
  fields remain unexplored

## Commit

The cycle 162 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 1 new bridge
  function
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 1 new
  @CEntryPoint wrapper
- `test/native/c/graalvm_abi.h` — 1 new C declaration
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_pump_station_output_capture_lambda_cycle162_lifecycle`)
  with 1 static callback
- `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json` —
  1 new AOT entry (PathObject)
- `Abi/REVIEW-abi-cycle-162.md` — this document
