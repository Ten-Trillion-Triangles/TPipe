# Cycle 161 — Splitter Lambda FFI

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-160)
**Branch:** `work/abi-modern`
**Net exports:** +2 C entry points + 1 new CallbackKind

---

## Goal

Close the 2 deferred Splitter lambda fields from cycle 105:

- `onPipeLineFinish: (suspend (Splitter, Pipeline, MultimodalContent) -> Unit)?`
- `onSplitterFinish: (suspend (Splitter) -> Unit)?`

`onPipeLineFinish` reuses the existing `HANDLE_HANDLE_MMC_VOID_CALLBACK`
(CallbackKind 21) — `(Handle, Handle, MMC) -> Unit` — which was
introduced in cycle 152 for `Pipeline.preValidationFunction`. The
Splitter's signature maps directly: Splitter handle, Pipeline handle,
MMC handle.

`onSplitterFinish` requires a new CallbackKind `HANDLE_VOID_CALLBACK`
(kind 24) — `(Handle) -> Unit` — because no existing kind matches
the single-handle + Unit signature. The closest is
`HANDLE_MMC_VOID_CALLBACK` (kind 20) which requires an MMC argument,
and `HANDLE_NOARGS_CALLBACK` (kind 10) which takes no args and
returns a handle.

## Implementation

### New CallbackKind (CallbackRegistry.kt + NativeCallbackDispatcher.kt)

Added `HANDLE_VOID_CALLBACK` (kind 24):

```kotlin
HANDLE_VOID_CALLBACK(24)  // void fn(uint64_t, long handle) — for (Handle) -> Unit
```

Added the corresponding descriptor and downcall in `NativeCallbackDispatcher`:

```kotlin
val HANDLE_VOID_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.ofVoid(
    ValueLayout.JAVA_LONG,  // token
    ValueLayout.JAVA_LONG   // handle
)
```

Added the fire function:

```kotlin
fun fireHandleVoid(token: Long, inputHandle: Long): Boolean
```

Registered the new downcall in
`TpipeAbiForeignRegistrationFeature.duringSetup` so it compiles
into the native image.

### Kotlin bridge (NativeBridge.kt)

Two new bridge functions added in a new cycle-161 section:

- `splitterSetOnPipeLineFinishCallback` — binds a token to
  `onPipeLineFinish`. The wrapper lambda allocates fresh SPLITTER
  and PIPELINE handles for the callback (released in a finally
  block), then calls `fireHandleHandleMmcVoid`.
- `splitterSetOnSplitterFinishCallback` — binds a token to
  `onSplitterFinish`. The wrapper lambda allocates a fresh SPLITTER
  handle, then calls `fireHandleVoid`.

Both setters use the standard `getDeclaredField("fieldName")` +
`setAccessible(true)` + `field.set(s, callback)` pattern. `token = 0`
clears the field (sets to null).

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

Two new static methods:

- `TPipe_Splitter_setOnPipeLineFinishCallback`
- `TPipe_Splitter_setOnSplitterFinishCallback`

### C header (graalvm_abi.h)

Added the new callback kind constant:

```c
#define TPIPE_CALLBACK_KIND_HANDLE_VOID      24
```

Added the two new C function declarations near the existing
Splitter entries.

### AOT reflection

No new entries needed:
- `com.TTT.Pipeline.Splitter` already has `allDeclaredFields: true`
  from prior cycles (cycle 105+).
- The new CallbackKind's descriptor is registered via
  `TpipeAbiForeignRegistrationFeature`.

### C test (test_tpipe_abi.c)

`test_splitter_lambda_ffi_cycle161_lifecycle` exercises the new
functions in 4 phases:

1. **token = 0** — both setters clear the field (idempotent on
   default null state).
2. **Invalid handle** — both setters return -2 for `0xdeadbeefL`.
3. **onPipeLineFinish round-trip** — register an
   `HANDLE_HANDLE_MMC_VOID` callback (kind 21), bind via
   `setOnPipeLineFinishCallback`, then release. Tests both
   `token=0` (clear) and `token!=0` (bind) code paths.
4. **onSplitterFinish round-trip** — register an `HANDLE_VOID`
   callback (kind 24), bind via `setOnSplitterFinishCallback`,
   then release.

The C callbacks are static no-op functions. The test does not
exercise the actual Kotlin-to-C dispatch (which would require
actually firing the Splitter lifecycle), since the C ABI surface
test only needs to verify the binding mechanism works.

## Design decisions

1. **New CallbackKind `HANDLE_VOID_CALLBACK` (kind 24) is minimal.**
   The C signature `void fn(uint64_t, long)` is the simplest possible
   handle-only callback. This keeps the C ABI surface clean — the
   existing kinds 20 (HANDLE_MMC_VOID) and 10 (HANDLE_NOARGS) are
   for richer signatures.

2. **Handle allocation in the wrapper lambda is per-call, not cached.**
   Each fire allocates a fresh Splitter/Pipeline handle and releases
   it in a `finally` block. This matches the existing pattern from
   cycle 151 (`manifoldSetContextTruncationFunctionCallback`) and
   keeps the C-side handle scope narrow.

3. **Did not add `getOnPipeLineFinishCallback` / `getOnSplitterFinishCallback`
   getters.** The fields are function-typed and don't have a meaningful
   JSON representation. The setter is the only meaningful access. The
   cycle 101 introspection pattern (per-slot getter) is not applicable
   here.

## Build verification

Same OOM situation as cycles 157-160. Code is verified clean at the
Kotlin and C compile level. The new CallbackKind 24 is fully
registered (CallbackRegistry + descriptor + downcall + AOT).

## Deferred to future cycles

- **P2P lambda FFI candidates** (from cycles 158/159):
  - `P2PAgentListing.factory` (returns P2PInterface, not a handle)
  - `P2PHostedRegistry.authMechanism` (deferred from cycle 146 — may
    be on `P2PHostedRegistryPolicySettings`)
  - `PumpStation.outputCaptureFunction` (MMC → Unit — uses existing
    VOID_MMC kind 12)
  - `PumpStation.revealWhen` (2-arg Boolean — needs new CallbackKind)
  - `KillSwitch` interface lambdas
- **Other P2P hosted registry nested fields** — see cycle 157 REVIEW
- **JunctionBinding setters** — see cycle 159 REVIEW
- **MCP + Debug package audit** — many types and function-typed
  fields remain unexplored

## Commit

The cycle 161 commit will include:
- `src/main/kotlin/com/TTT/Native/CallbackRegistry.kt` — 1 new
  CallbackKind (HANDLE_VOID_CALLBACK, kind 24)
- `src/main/kotlin/com/TTT/Native/NativeCallbackDispatcher.kt` — 1
  new descriptor + 1 new downcall + 1 new fire function
- `src/main/java/com/TTT/Native/TpipeAbiForeignRegistrationFeature.java`
  — 1 new AOT registration
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 2 new bridge
  functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 2 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 1 new callback kind constant +
  2 new C function declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_splitter_lambda_ffi_cycle161_lifecycle`) with 2 static
  callbacks
- `Abi/REVIEW-abi-cycle-161.md` — this document
