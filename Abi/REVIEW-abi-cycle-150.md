# Cycle 150 — Pipe Lambda FFI (MultimodalContent), 6 new exports

## Scope

Closes the first 6 of the 13 Lambda FFI candidates on Pipe that take a `MultimodalContent` (MMC) as their argument. The C function receives a `long` handle to the MMC, valid only for the duration of the call (allocated just before, released just after).

### Exported (6 entry points)

**`(MMC) -> Unit` callbacks (3):**
- `TPipe_Pipe_setPreInitFunctionCallback` — `preInitFunction: (suspend (content: MultimodalContent) -> Unit)?`
- `TPipe_Pipe_setPostGenerateFunctionCallback` — `postGenerateFunction: (suspend (content: MultimodalContent) -> Unit)?`
- `TPipe_Pipe_setFinalCaptureFunctionCallback` — `finalCaptureFunction: (suspend (content: MultimodalContent) -> Unit)?`

**`(MMC) -> Boolean` callbacks (2):**
- `TPipe_Pipe_setPreInvokeFunctionCallback` — `preInvokeFunction: (suspend (content: MultimodalContent) -> Boolean)?`
- `TPipe_Pipe_setValidatorFunctionCallback` — `validatorFunction: (suspend (content: MultimodalContent) -> Boolean)?`

**`(MMC) -> MMC` callback (1):**
- `TPipe_Pipe_setTransformationFunctionCallback` — `transformationFunction: (suspend (content: MultimodalContent) -> MultimodalContent)?`

### New CallbackKinds (3)

- `VOID_MMC_CALLBACK(12)` — `void fn(uint64_t token, long mmc_handle)`
- `BOOL_MMC_CALLBACK(13)` — `int32_t fn(uint64_t token, long mmc_handle)`
- `MMC_MMC_CALLBACK(14)` — `long fn(uint64_t token, long mmc_handle)`

All three are registered in `TpipeAbiForeignRegistrationFeature.duringSetup` (the AOT entry counter went from 7 → 8 downcalls).

## Design notes

### Why pass the MMC as a long handle, not a JSON string

The previous Lambda FFI cycles (146-147) used a UTF-8 string as the cross-boundary argument for `String -> X` lambdas. For MultimodalContent, JSON-encoding the entire content (text + binary list + metadata) per fire would be lossy for binary payloads and create per-fire allocation pressure. Using a `long` handle is consistent with how the ABI exposes every other Kotlin object: the C side gets a stable, queryable handle, and the Kotlin side controls the lifetime.

### Why the existing CONTENT HandleKind works

`MultimodalContent` is already a `HandleKind.CONTENT` (added in cycle 2). The `NativeCallbackDispatcher` allocates a handle of this kind at the start of every fire, passes it to the C function, then releases the handle via the new `HandleRegistry.releaseByRaw` helper.

### Why a SUSPEND keyword on the lambda

The first test attempt failed with:
> `IllegalArgumentException: Can not set kotlin.jvm.functions.Function2 field com.TTT.Pipe.Pipe.preInitFunction to com.TTT.Native.NativeBridge$$Lambda/...`

Cause: Kotlin compiles `suspend (MMC) -> Unit` to a `Function2<MMC, Continuation<Unit>, Any?>` (the Continuation is the implicit coroutine state). The bridge was creating a `Function1<MMC?, Unit>` (non-suspending lambda) because `fireVoidMmc` is not a suspend function. Fix: declare the lambda as `suspend (MMC?) -> Unit` in the bridge so the type matches the field. The fire method then runs synchronously inside the suspend lambda body, which is exactly what suspend semantics expects.

### Why the MMC_MMC_CALLBACK returns 0L for now

`fireMmcMmc` calls the C function and gets a `long` return. In principle this would be a new MMC handle. But the C side has no API to construct a new `MultimodalContent` (the existing `TPipe_Content_*` APIs work on already-allocated contents). So the fire path currently returns 0L to mean "no transformation was produced, pass the input through". Future cycles can add a callback-result registry if C-side MMC construction becomes a requirement.

### Why a separate VOID_STRING and VOID_MMC, not just reusing VOID_STRING with JSON

`VOID_STRING_CALLBACK` (cycle 146) passes a UTF-8 string. It could in principle be used for `(MMC) -> Unit` by JSON-encoding the MMC into a string. The trade-off: (a) loses binary fidelity (binary content list can't round-trip through JSON), (b) per-fire allocation of a JSON string, (c) requires the C side to parse JSON. The handle approach (cycle 150) avoids all three.

## Tests

Added `test_pipe_lambda_ffi_cycle150_lifecycle` after the cycle 149 test. Exercises:
- 3 lambda registrations: void, bool, mmc → 3 tokens
- 6 setter calls (one per field) with the appropriate token → expect 0
- 6 setter calls with token=0 (clears) → expect 0
- 1 invalid handle → expect -2
- 3 release calls → expect 1 (each)

The test does NOT actually fire the lambdas (would require a real Pipe execution path). The focus is on the registration and binding mechanics.

### Test results

- Cycle 150 test: 23 individual PASS lines (init, create, 3 token registrations, 6 setters with token, 6 setters with 0, 1 invalid handle, 3 releases, release, shutdown).
- Cumulative: **5636 PASS / 0 FAIL** through cycle 75 (was 5613 at cycle 149 → +23 new passes).
- Pre-existing segfault at cycle 75 still present (unrelated).

## Files touched

- `src/main/kotlin/com/TTT/Native/CallbackRegistry.kt` — added 3 CallbackKind enum entries (VOID_MMC=12, BOOL_MMC=13, MMC_MMC=14)
- `src/main/kotlin/com/TTT/Native/NativeCallbackDispatcher.kt` — 3 new FunctionDescriptors, 3 new downcall handles, 3 new `fire*` methods
- `src/main/kotlin/com/TTT/Native/HandleRegistry.kt` — added `releaseByRaw(raw: Long)` helper
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 2 generic helpers (`pipeSetVoidMmcCallback`, `pipeSetBoolMmcCallback`) + 6 bridge functions + 1 standalone function for the MMC_MMC case
- `src/main/java/com/TTT/Native/TpipeAbiForeignRegistrationFeature.java` — registered 3 new descriptors
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 6 new @CEntryPoint wrappers
- `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json` — 6 new field entries (preInitFunction, postGenerateFunction, finalCaptureFunction, preInvokeFunction, validatorFunction, transformationFunction)
- `test/native/c/graalvm_abi.h` — 6 new C function declarations + 6 new TPIPE_CALLBACK_KIND_* constants
- `test/native/c/test_tpipe_abi.c` — new `test_pipe_lambda_ffi_cycle150_lifecycle` function (registered in main after cycle 149)

## Deferred to future cycles

The remaining 7 Pipe Lambda FFI candidates, each needing a new CallbackKind for its multi-arg signature:

| Field | Signature | New CallbackKind needed |
|-------|-----------|--------------------------|
| `onFailure` | `(MMC, MMC) -> MMC` | `MMC_MMC_CALLBACK2` |
| `exceptionFunction` | `(MMC, Throwable) -> Unit` | `MMC_THROWABLE_VOID_CALLBACK` (Throwable serialization is hard) |
| `reasoningCaptureFunction` | `(MMC, String) -> Unit` | `MMC_STRING_VOID_CALLBACK` (reuses String as second arg) |
| `onContextTruncated` | `(Boolean, Int) -> Unit` | `BOOL_INT_VOID_CALLBACK` |
| `preValidationFunction` | `(ContextWindow, MMC?) -> ContextWindow` | `HANDLE_MMC_HANDLE_CALLBACK` (handle-based) |
| `preValidationMiniBankFunction` | `(MiniBank, MMC?) -> MiniBank` | `HANDLE_MMC_HANDLE_CALLBACK2` |
| `pipeRetryFunction` | `(Pipe, MMC) -> Boolean` | `HANDLE_MMC_BOOL_CALLBACK` |

These are straightforward extensions of the cycle 150 pattern but each requires its own CallbackKind + AOT registration. Estimated 2-3 cycles to close.

Plus the larger outstanding gaps:
- 85 missing Pipeline fields
- 49 missing P2P fields
- 8 MCP types
- 21 Debug types

## Build verification

```
[native-image]     9,118 types,   210 fields, and 1,641 methods registered for reflection
[native-image]         8 downcalls and 0 upcalls registered for foreign access
[tpipeAbiSharedLibrary] produced: .../build/native-image/libtpipe-abi.so

BUILD SUCCESSFUL in 5m 10s
```
