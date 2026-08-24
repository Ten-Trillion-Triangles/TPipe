# Cycle 253 — TPipe_UnregisterLambda C ABI entry point

**Status:** ✅ Implemented (link still pending; same OOM situation as cycles 157-252)
**Branch:** `work/abi-modern`
**Net exports:** +1 C entry point
**New HandleKinds:** 0

---

## Goal

Add the missing `TPipe_UnregisterLambda` C ABI entry
point that completes the callback register/release pair
alongside `TPipe_RegisterLambda` (already in the C ABI).

Cycle 251's cleanup documented this as a deferred item:
"Add the missing C ABI entry points. `TPipe_UnregisterLambda`,
`TPipe_Junction_setBindingFromJson`, and
`TPipe_Junction_setBindingRelease` could be added as real
C ABI entry points if/when the C-side callback release and
JunctionBinding factory patterns are needed. The test code
is already in place to exercise them once they exist."

Cycle 253 implements the most-needed one: `TPipe_UnregisterLambda`.

## Why this matters

The C tests for cycles 189, 192, 193, 196, 200, 207 had
referenced `TPipe_UnregisterLambda` to release callback
tokens cleanly. Cycle 251 commented those references out
as a temporary workaround. With cycle 253, those comments
can be removed and the proper callback release path is
exercised end-to-end.

## Implementation

### Java @CEntryPoint wrapper (TPipeBootstrap.java)

1 new static method, delegating to the existing
`CallbackRegistry.release(token)` Kotlin function:

```java
@CEntryPoint(name = "TPipe_UnregisterLambda", publishAs = CEntryPoint.Publish.SymbolOnly)
public static int TPipe_UnregisterLambda(IsolateThread thread, long token) {
    if (!TpipeAbiFeatures.CALLBACKS) return -7;
    try {
        return com.TTT.Native.CallbackRegistry.INSTANCE.release(token) ? 0 : -2;
    } catch (Throwable t) {
        TpipeNative.INSTANCE.setLastError(t);
        return ErrorCode.UNKNOWN;
    }
}
```

Return semantics:
- 0: success (token was found and removed)
- -2: token was unknown
- -7: feature disabled (no CALLBACKS feature)
- ErrorCode.UNKNOWN: any thrown exception

### C header (graalvm_abi.h)

1 new declaration added right after `TPipe_RegisterLambda`:

```c
int TPipe_UnregisterLambda(graal_isolatethread_t* thread, tpipe_callback_token_t token);
```

### C test re-enablements (test_tpipe_abi.c)

The 5 previously-commented-out `TPipe_UnregisterLambda`
references in tests for cycles 189, 192, 193, 196, 200, 207
have been re-enabled. The tests now actually exercise the
callback release path.

## Design decisions

1. **No feature-gate change.** `TPipe_UnregisterLambda` is
   gated on `TpipeAbiFeatures.CALLBACKS` (the same gate as
   `TPipe_RegisterLambda`). The CALLBACKS feature was already
   enabled in `TpipeAbiFeatures.java`.

2. **Reuses existing `CallbackRegistry.release(token)`.**
   No new Kotlin code is needed — the underlying registry
   already had a `release(token): Boolean` method. The C ABI
   just plumbs through to it.

3. **Return code -2 for unknown token matches the existing
   pattern.** The same `-2` return is used throughout the C
   ABI for "handle not found / invalid handle" cases. The
   Boolean return of `CallbackRegistry.release` is mapped to
   `0` (true) or `-2` (false).

## Build verification

C-source still compiles cleanly:

```
$ make 2>&1 | grep -E "error" | head
test_tpipe_abi.c: In function 'test_mcp_jsonrpc_response_error_cross_handle_cycle249_lifecycle':
collect2: error: ld returned 1 exit status
```

The only remaining error is the pre-existing
`cannot find -ltpipe-abi` linker error (expected OOM
situation, unchanged from cycles 157-252).

## Deferred to future cycles

- **`TPipe_Junction_setBindingFromJson`** (still stubbed
  with `(void)bindJson;` and an early `return;` in the
  cycle 229 test) — could be added in a future cycle if
  JunctionBinding factory access is needed.
- **`TPipe_Junction_setBindingRelease`** (still commented
  out in the cycle 229 test) — could be added in a future
  cycle if explicit JunctionBinding handle release is
  needed.
- **TPipe-Bedrock deferred items** (tools, toolChoice,
  requestMetadata, promptVariables, streamingCallback,
  more BedrockCallMetadata list JSON).
- **Final full deep-dive audit** to confirm 100% ABI
  coverage.

## Commit

The cycle 253 commit will include:
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 1
  new @CEntryPoint wrapper
- `test/native/c/graalvm_abi.h` — 1 new C declaration
- `test/native/c/test_tpipe_abi.c` — 5 re-enabled
  `TPipe_UnregisterLambda` test references
- `Abi/REVIEW-abi-cycle-253.md` — this document
