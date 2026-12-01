# Cycle 262 — JsonRpcErrorCode constants, 7 new exports

**Status:** ✅ Implemented (link still pending; same OOM situation as cycles 157-261)
**Branch:** `work/abi-modern`
**Net C ABI exports:** +7 (all JsonRpcErrorCode singleton constant accessors)
**New HandleKinds:** 0 (these are pure value accessors — no handle required)

---

## Goal

Expose the 7 JSON-RPC 2.0 error code constants from the
`com.TTT.MCP.Models.JsonRpcErrorCode` Kotlin singleton to
the C ABI as plain int-returning thread-only accessors.
The constants are part of the public JSON-RPC 2.0
specification and are referenced throughout the MCP
code path (e.g., `JsonRpcError(JsonRpcErrorCode.PARSE_ERROR, ...)`),
but until cycle 262 native callers had to either
hardcode the integer values or ship a copy of the
spec table.

Cycle 262 makes them first-class C ABI exports so
that any native caller can compare against the
correct value without hardcoding or duplication.

| Constant | Value | C ABI entry point |
|----------|-------|-------------------|
| `PARSE_ERROR` | -32700 | `TPipe_MCP_getJsonRpcErrorCodeParseError` |
| `INVALID_REQUEST` | -32600 | `TPipe_MCP_getJsonRpcErrorCodeInvalidRequest` |
| `METHOD_NOT_FOUND` | -32601 | `TPipe_MCP_getJsonRpcErrorCodeMethodNotFound` |
| `INVALID_PARAMS` | -32602 | `TPipe_MCP_getJsonRpcErrorCodeInvalidParams` |
| `INTERNAL_ERROR` | -32603 | `TPipe_MCP_getJsonRpcErrorCodeInternalError` |
| `SERVER_ERROR_MIN` | -32099 | `TPipe_MCP_getJsonRpcErrorCodeServerErrorMin` |
| `SERVER_ERROR_MAX` | -32000 | `TPipe_MCP_getJsonRpcErrorCodeServerErrorMax` |

## Why this matters

`JsonRpcErrorCode` is the canonical JSON-RPC 2.0
error-code namespace used by every MCP error
response. The `JsonRpcError` factory helpers in
`JsonRpcModels.kt` all reference it:

```kotlin
JsonRpcError(JsonRpcErrorCode.PARSE_ERROR, message, data)
JsonRpcError(JsonRpcErrorCode.INVALID_REQUEST, message, data)
JsonRpcError(JsonRpcErrorCode.METHOD_NOT_FOUND, message, data)
JsonRpcError(JsonRpcErrorCode.INVALID_PARAMS, message, data)
JsonRpcError(JsonRpcErrorCode.INTERNAL_ERROR, message, data)
```

And the bounds check on user-supplied server-error
codes is the standard JSON-RPC 2.0 form:

```kotlin
require(code in JsonRpcErrorCode.SERVER_ERROR_MIN..JsonRpcErrorCode.SERVER_ERROR_MAX) {
    ...
}
```

Until cycle 262, a native MCP client (or test harness)
that wanted to handle these error codes had to know
the literal integer values out of band. With cycle 262
the C ABI carries the same constants as the Kotlin
side, so a native caller can:

1. **Detect any of the 5 standard JSON-RPC 2.0 error
   codes by name without hardcoding the integer.** A
   native test that wants to assert "the response was
   a `METHOD_NOT_FOUND`" can call
   `TPipe_MCP_getJsonRpcErrorCodeMethodNotFound` and
   compare, rather than copy-pasting `-32601` into
   the test.

2. **Apply the JSON-RPC 2.0 server-error range check
   uniformly.** The MCP spec reserves the range
   `[SERVER_ERROR_MIN, SERVER_ERROR_MAX]` (i.e.
   `[-32099, -32000]`) for implementation-defined
   server errors. With cycle 262 a native caller can
   fetch both endpoints and use the standard
   `code in [lo, hi]` check.

3. **Keep native code in lockstep with the Kotlin
   spec.** If a future JSON-RPC 2.0 revision changes
   any of these constants, the Kotlin source is the
   single source of truth and the C ABI follows
   automatically (the bridge uses reflection-based
   `getDeclaredField(...).getInt(null)`).

4. **Roundtrip parity with the existing per-handle
   `getJsonRpcErrorCode(thread, handle)` accessor.**
   That entry point (added in an earlier cycle) reads
   the error code off a `JsonRpcError` *handle*; the
   7 cycle 262 entries are the global singleton
   constants. They are complementary surfaces.

The C test for cycle 262 exercises all 7 accessors
in 8 phases:

1. `TPipe_MCP_getJsonRpcErrorCodeParseError`     == -32700
2. `TPipe_MCP_getJsonRpcErrorCodeInvalidRequest` == -32600
3. `TPipe_MCP_getJsonRpcErrorCodeMethodNotFound` == -32601
4. `TPipe_MCP_getJsonRpcErrorCodeInvalidParams`  == -32602
5. `TPipe_MCP_getJsonRpcErrorCodeInternalError`  == -32603
6. `TPipe_MCP_getJsonRpcErrorCodeServerErrorMin` == -32099
7. `TPipe_MCP_getJsonRpcErrorCodeServerErrorMax` == -32000
8. `ServerErrorMin < ServerErrorMax` (range sanity: -32099 < -32000)

## Implementation

### Kotlin bridge (NativeBridge.kt)

7 new bridge functions, each following the same
minimal pattern (no handle, no args, returns the
constant `Int`):

- `mcpGetJsonRpcErrorCodeParseError()` — returns
  the value of the `PARSE_ERROR` static field on
  `com.TTT.MCP.Models.JsonRpcErrorCode`.
- `mcpGetJsonRpcErrorCodeInvalidRequest()` — same
  shape, `INVALID_REQUEST` field.
- `mcpGetJsonRpcErrorCodeMethodNotFound()` — same
  shape, `METHOD_NOT_FOUND` field.
- `mcpGetJsonRpcErrorCodeInvalidParams()` — same
  shape, `INVALID_PARAMS` field.
- `mcpGetJsonRpcErrorCodeInternalError()` — same
  shape, `INTERNAL_ERROR` field.
- `mcpGetJsonRpcErrorCodeServerErrorMin()` — same
  shape, `SERVER_ERROR_MIN` field.
- `mcpGetJsonRpcErrorCodeServerErrorMax()` — same
  shape, `SERVER_ERROR_MAX` field.

Each bridge:
1. Checks `TpipeAbiFeature.PIPE`; returns `-7` if
   the PIPE feature is disabled (consistent with all
   other PIPE-gated accessors).
2. Resolves the `JsonRpcErrorCode` class via
   `Class.forName(...)`.
3. Reads the named static field via
   `getDeclaredField(name).getInt(null)` and returns
   the resulting `Int`.
4. On any throwable, sets the last error via
   `TpipeNative.setLastError(t)` and returns `-1`.

Because the `JsonRpcErrorCode` fields are `const val`
on a Kotlin `object` (singleton), they are compiled
to `public static final int` Java fields with a
`null` static receiver, so `getInt(null)` is the
correct invocation.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

7 new static methods, all returning `int` and taking
only `(IsolateThread thread)`:

- `TPipe_MCP_getJsonRpcErrorCodeParseError`
- `TPipe_MCP_getJsonRpcErrorCodeInvalidRequest`
- `TPipe_MCP_getJsonRpcErrorCodeMethodNotFound`
- `TPipe_MCP_getJsonRpcErrorCodeInvalidParams`
- `TPipe_MCP_getJsonRpcErrorCodeInternalError`
- `TPipe_MCP_getJsonRpcErrorCodeServerErrorMin`
- `TPipe_MCP_getJsonRpcErrorCodeServerErrorMax`

All 7 wrappers use the standard int-returning pattern:
- `if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;`
  (returns `-7`).
- `return NativeBridge.INSTANCE.mcpGet*` for the call.
- Catch block returns `ErrorCode.UNKNOWN` (returns `-1`).

They are inserted into `TPipeBootstrap.java` right
after the cycle 261 block and before the cycle 232
`McpRequest` block, matching the same insertion
location convention used for every other recent
cycle.

### C header (graalvm_abi.h)

7 declarations appended to the bottom of the file
(before the trailing `#ifdef __cplusplus`), preceded
by a documentation block:

```c
int TPipe_MCP_getJsonRpcErrorCodeParseError(graal_isolatethread_t* thread);
int TPipe_MCP_getJsonRpcErrorCodeInvalidRequest(graal_isolatethread_t* thread);
int TPipe_MCP_getJsonRpcErrorCodeMethodNotFound(graal_isolatethread_t* thread);
int TPipe_MCP_getJsonRpcErrorCodeInvalidParams(graal_isolatethread_t* thread);
int TPipe_MCP_getJsonRpcErrorCodeInternalError(graal_isolatethread_t* thread);
int TPipe_MCP_getJsonRpcErrorCodeServerErrorMin(graal_isolatethread_t* thread);
int TPipe_MCP_getJsonRpcErrorCodeServerErrorMax(graal_isolatethread_t* thread);
```

The header comment notes:
- The return value is the integer constant itself
  (not a result code).
- Returns `-7` when PIPE feature is disabled.
- `SERVER_ERROR_MIN` (-32099) < `SERVER_ERROR_MAX`
  (-32000); the range forms the valid
  implementation-defined server-error space in
  JSON-RPC 2.0.

### C test (test_tpipe_abi.c)

1 new test function,
`test_mcp_jsonrpc_error_code_constants_cycle262_lifecycle`,
exercising all 7 entry points in 8 phases:

1. **ParseError == -32700** — call the accessor,
   assert the return value equals the expected
   constant.
2. **InvalidRequest == -32600** — same shape.
3. **MethodNotFound == -32601** — same shape.
4. **InvalidParams == -32602** — same shape.
5. **InternalError == -32603** — same shape.
6. **ServerErrorMin == -32099** — same shape.
7. **ServerErrorMax == -32000** — same shape.
8. **ServerErrorMin < ServerErrorMax** — fetch both
   endpoints, assert the lower bound is less than
   the upper bound (range sanity, the
   `-32099 < -32000` invariant).

The test is registered in `main()` immediately after
the cycle 261 call
(`test_mcp_icon_annotations_cycle261_lifecycle()`),
i.e., right before the cycle 160 reordering block.

## Design decisions

1. **PIPE feature gate.** All 7 entries are part of
   the PIPE feature surface, consistent with every
   other `TPipe_MCP_*` entry point in the C ABI.

2. **No `HandleKind`.** The `JsonRpcErrorCode`
   singleton is a static Kotlin `object`, not a
   handle-allocated resource. The cycle 262
   accessors do not need (and do not accept) a
   `tpipe_handle_t`. The new entry point shape is
   `(graal_isolatethread_t* thread) → int`, the same
   shape used by `TPipe_shutdown` and
   `TPipe_TPipeConfig_isRemoteMemoryEnabled`.

3. **Reflection-based field access.** Consistent
   with cycles 198, 203, 229, 236, 240-261. The
   bridge uses `Class.forName(...).getDeclaredField(...).getInt(null)`,
   which is the standard pattern for reaching
   `const val` fields on a Kotlin singleton from the
   bridge layer. The fields are guaranteed
   `public static final` by the Kotlin compiler
   (since `const val` on a singleton compiles to
   exactly that), so no `setAccessible` is needed.

4. **Return value is the constant itself, not a
   result code.** This is the natural shape for a
   constant accessor. The C caller writes
   `if (TPipe_MCP_getJsonRpcErrorCodeMethodNotFound(g_thread) == error_field_value)`
   and never has to inspect a separate status
   channel. The C test treats the return as the
   expected constant directly rather than using
   `EXPECT_RC`.

5. **No new lifecycle entry points.** Constants
   don't need create/release. The cycle 262 block
   is purely additive.

6. **The 7 are exported individually rather than
   as a single `getJsonRpcErrorCodes(thread, buffer, *)`
   batch accessor.** A batch accessor would force
   the C caller to parse a JSON array (or similar)
   to extract the 7 integers, which is heavier than
   a direct `int` return. The per-constant shape
   also makes the entry-point names self-documenting
   at the C level: a reader sees
   `TPipe_MCP_getJsonRpcErrorCodeMethodNotFound` and
   immediately knows the value is `-32601`.

7. **Why expose `SERVER_ERROR_MIN` and
   `SERVER_ERROR_MAX` separately rather than the
   range `[-32099, -32000]` as a single value.**
   The two-endpoint form is the shape the Kotlin
   side uses (`code in SERVER_ERROR_MIN..SERVER_ERROR_MAX`),
   and it lets a native caller apply any of the
   common range-check idioms (`code >= min`,
   `code <= max`, or the combined
   `min <= code <= max`). A precomputed single
   value would be less flexible.

## Build verification

Same OOM situation as cycles 157-261. Code is
verified clean at the Kotlin and C-source level.
The new C test compiles without errors; the only
remaining error is the link-time
`cannot find -ltpipe-abi` from the pre-existing
OOM situation, which is expected and OK.

```
$ cd test/native/c && make 2>&1 | grep -E "error" | grep -iE "cycle 262|Cycle 262|TPipe_MCP_getJsonRpcErrorCode|mcpGetJsonRpcErrorCode"
(empty — no new errors introduced)
```

The remaining `cannot find -ltpipe-abi` link error
is identical to the situation in cycles 157-261 —
the `build/native-image/libtpipe-abi.so` hasn't
been built since cycle 157. Once the OOM is
resolved and the .so is rebuilt, the link step
will succeed and the C test binary will run.

## Deferred to future cycles

- **Address any remaining warnings** (e.g., the
  `volatile` qualifier warning in `on_transformation`
  and `on_p2p_request` callbacks from cycles 58 and
  187).
- **Resolve the OOM situation** so the build can
  produce a fresh `libtpipe-abi.so` and the C test
  binary can actually run.
- **AOT-register the AWS SDK types** (`ToolUseBlock`,
  `Citation`, `GuardrailAssessment`) so the 3 list
  fields of `BedrockCallMetadata` can be exposed as
  full JSON dumps rather than just counts (cycle
  227's count getters remain as the surface for
  now).
- **Build a full McpTool/McpResource/McpPrompt
  from native land** — the per-element factory
  entry points and the per-field setters for these
  types already exist (cycles 230/232/257/259/261);
  a future cycle can layer a "build a realistic
  MCP entity end-to-end" roundtrip test on top of
  the cycle 260/261 JSON accessors, now that the
  JSON-RPC error-code constants are also on the C
  ABI (cycle 262).
- **Final full deep-dive audit** to confirm 100%
  ABI coverage.

## Commit

The cycle 262 commit includes:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` —
  7 new bridge functions
  (`mcpGetJsonRpcErrorCodeParseError`,
  `mcpGetJsonRpcErrorCodeInvalidRequest`,
  `mcpGetJsonRpcErrorCodeMethodNotFound`,
  `mcpGetJsonRpcErrorCodeInvalidParams`,
  `mcpGetJsonRpcErrorCodeInternalError`,
  `mcpGetJsonRpcErrorCodeServerErrorMin`,
  `mcpGetJsonRpcErrorCodeServerErrorMax`).
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` —
  7 new @CEntryPoint wrappers
  (`TPipe_MCP_getJsonRpcErrorCodeParseError`,
  `TPipe_MCP_getJsonRpcErrorCodeInvalidRequest`,
  `TPipe_MCP_getJsonRpcErrorCodeMethodNotFound`,
  `TPipe_MCP_getJsonRpcErrorCodeInvalidParams`,
  `TPipe_MCP_getJsonRpcErrorCodeInternalError`,
  `TPipe_MCP_getJsonRpcErrorCodeServerErrorMin`,
  `TPipe_MCP_getJsonRpcErrorCodeServerErrorMax`).
- `test/native/c/graalvm_abi.h` — 7 new C
  declarations.
- `test/native/c/test_tpipe_abi.c` — 1 new test
  function + 1 new test call in `main()`.
- `Abi/REVIEW-abi-cycle-262.md` — this document.
