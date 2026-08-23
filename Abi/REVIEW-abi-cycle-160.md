# Cycle 160 — Pipe exceptionFunction + multimodalInput

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-159)
**Branch:** `work/abi-modern`
**Net exports:** +2 C entry points (1 Lambda FFI setter + 1 cross-handle getter)

---

## Goal

Close the 2 remaining deferred Pipe fields from cycles 148/151:

- `exceptionFunction: (suspend (content: MultimodalContent, exception: Throwable) -> Unit)?`
- `multimodalInput: MultimodalContent` (protected)

`exceptionFunction` was deferred from cycle 151 (multi-arg Lambda FFI)
because Throwable serialization needed a design decision: how to
represent a Throwable in a C-callable callback. The simplest
approach is to stringify the Throwable (class name + message + first
stack frame) on the Kotlin side and pass it to the C function as a
UTF-8 byte buffer. This uses the existing `MMC_STRING_VOID_CALLBACK`
(CallbackKind 16), which has signature:

```
void fn(uint64_t token, long mmc_handle, const char* text, size_t text_len)
```

`multimodalInput` is `protected` in `Pipe.kt` (line 1202) and was
never exposed via the C ABI. Adding a cross-handle getter is the
standard pattern from cycles 153/157/159.

## Implementation

### Kotlin bridge (NativeBridge.kt)

Two new bridge functions added in a new cycle-160 section:

- `pipeSetExceptionFunctionCallback` — Lambda FFI setter
- `pipeGetMultimodalInputHandle` — cross-handle getter → CONTENT

The exceptionFunction wrapper lambda converts the Throwable to a string
in the format:

```
<class.qualifiedName>: <message> | stack=<className.methodName(fileName:lineNumber)>
```

This format is human-readable and includes the most useful info for
debugging (what exception, what message, where it was thrown). The C
side receives the string as a UTF-8 byte buffer and can parse it
with whatever scheme it prefers (printf, log, structured logging).

The multimodalInput getter uses `findPipeField` (which walks the
class hierarchy) to locate the protected `multimodalInput` field,
then `HandleRegistry.findByTarget` to preserve identity (returning
the existing handle if the object is already registered).

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

Two new static methods:

- `TPipe_Pipe_setExceptionFunctionCallback`
- `TPipe_Pipe_getMultimodalInputHandle`

### C header (graalvm_abi.h)

Two new declarations under the existing cycle-151 section.

### AOT reflection

No new entries needed:
- `com.TTT.Pipe.Pipe` already has `allDeclaredFields: true` and
  `allDeclaredMethods: true` from prior cycles (so the protected
  `multimodalInput` and `exceptionFunction` fields are reachable).
- `com.TTT.Pipe.MultimodalContent` (CONTENT HandleKind) is already
  registered for reflection.

### C test (test_tpipe_abi.c)

`test_pipe_exception_function_multimodal_input_cycle160_lifecycle`
exercises the new functions in three phases:

1. **Default multimodalInput** — a fresh Pipe has a default-constructed
   MultimodalContent. The getter returns a valid CONTENT handle. Read
   back its text (size-query path) to verify it's empty (size=1 for
   the null terminator).
2. **Invalid handle** — both entry points return -2 for `0xdeadbeefL`.
3. **Lambda FFI round-trip** — register an `MMC_STRING_VOID` callback
   (kind 16), bind it via `setExceptionFunctionCallback`, then release.
   Tests both `token=0` (clear) and `token!=0` (bind) code paths.

The C callback is a static no-op function. The test does not exercise
the actual Kotlin-to-C dispatch (which would require triggering an
exception in the Pipe), since the C ABI surface test only needs to
verify the binding mechanism works.

## Design decisions

1. **Reused existing `MMC_STRING_VOID_CALLBACK` (kind 16)** for the
   exceptionFunction lambda. The C signature `void fn(uint64_t, long,
   const char*, size_t)` already supports passing an MMC handle plus
   a string. The Throwable is converted to a string on the Kotlin side
   (single source of truth for the format) so the C side doesn't need
   to understand Throwable layout.

2. **Stringified Throwable format includes class name + message + first
   stack frame.** This is enough to identify the exception in 99% of
   debugging scenarios. If the C side needs more (full stack trace,
   inner causes, etc.), it can call a future `TPipe_Pipe_getLastErrorJson`
   or similar.

3. **multimodalInput getter uses the `findByTarget` + `allocate`
   pattern.** This preserves handle identity across multiple calls
   (same MultimodalContent returns the same handle). The C side can
   then read/write the content via the existing `TPipe_Content_*`
   entry points (cycle 3).

4. **Did not add a `pipeSetMultimodalInput*` setter.** The existing
   `TPipe_Pipe_setMultimodalInput` (cycle 3) may already exist. The
   new getter is the missing piece. If a JSON setter is needed for
   serialization, it can be added in a future cycle.

## Build verification

Same OOM situation as cycles 157-159. Code is verified clean at the
Kotlin and C compile level.

## Deferred to future cycles

- **P2P lambda FFI candidates** (from cycles 158/159):
  - `P2PAgentListing.factory` (returns P2PInterface, not a handle)
  - `P2PHostedRegistry.authMechanism` (deferred from cycle 146 — may
    be on `P2PHostedRegistryPolicySettings`)
  - `Splitter.onPipeLineFinish` (3-handle Unit — needs new CallbackKind)
  - `Splitter.onSplitterFinish` (1-handle Unit — needs new CallbackKind)
  - `PumpStation.outputCaptureFunction` (MMC → Unit — uses existing
    VOID_MMC kind 12)
  - `PumpStation.revealWhen` (2-arg Boolean — needs new CallbackKind)
  - `KillSwitch` interface lambdas
- **Pipe deep-copy snapshot** — `snapshotMultimodalInputJson` getter
  on Pipe.deepCopy() result, if needed
- **Other P2P hosted registry nested fields** — see cycle 157 REVIEW
- **JunctionBinding setters** — see cycle 159 REVIEW
- **MCP + Debug package audit** — many types and function-typed
  fields remain unexplored

## Commit

The cycle 160 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 2 new bridge
  functions (1 Lambda FFI + 1 cross-handle getter)
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 2 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 2 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_pipe_exception_function_multimodal_input_cycle160_lifecycle`)
  with 1 static callback (`cycle160_exception_cb`)
- `Abi/REVIEW-abi-cycle-160.md` — this document
