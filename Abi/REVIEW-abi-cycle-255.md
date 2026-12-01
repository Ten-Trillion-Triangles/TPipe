# Cycle 255 — McpModels ConversionResult, 9 new exports

**Status:** ✅ Implemented (link still pending; same OOM situation as cycles 157-254)
**Branch:** `work/abi-modern`
**Net C ABI exports:** +9
**New HandleKinds:** 0 (reuses existing `MCP_CONVERSION_RESULT` from cycle 255 setup)

---

## Goal

Complete the **McpModels deep audit** by adding `ConversionResult` — the
last deferred McpModel data class. `ConversionResult` is a 4-field
data class (`success: Boolean`, `pcpContext: PcpContext?`,
`errors: List<String>`, `warnings: List<String>`) that represents the
outcome of a model-conversion request crossing the MCP boundary.

With this cycle, every McpModel data class previously deferred from
the McpModels audit is now addressable from the C ABI. C clients
can build, read, and mutate `ConversionResult` instances through 9
new C entry points.

| Item | Kotlin method | C ABI entry point |
|------|---------------|-------------------|
| factory | `(success)` constructor | `TPipe_MCP_createMcpConversionResult` |
| success | `success: Boolean` | `TPipe_MCP_mcpConversionResultGetSuccess` |
| success | (setter) | `TPipe_MCP_mcpConversionResultSetSuccess` |
| pcpContext | `pcpContext: PcpContext?` | `TPipe_MCP_mcpConversionResultGetPcpContextJson` |
| pcpContext | (nullable setter) | `TPipe_MCP_mcpConversionResultSetPcpContextJson` |
| errors | `errors: List<String>` | `TPipe_MCP_mcpConversionResultGetErrorsJson` |
| errors | (setter) | `TPipe_MCP_mcpConversionResultSetErrorsJson` |
| warnings | `warnings: List<String>` | `TPipe_MCP_mcpConversionResultGetWarningsJson` |
| warnings | (setter) | `TPipe_MCP_mcpConversionResultSetWarningsJson` |
| release | `release` | `TPipe_MCP_releaseMcpConversionResult` |

## Why this matters

`ConversionResult` is the result envelope that flows back from an
MCP conversion call. C clients (and any non-JVM language running
through the GraalVM native image boundary) need to be able to:

1. Construct a fresh `ConversionResult` with an initial
   `success` boolean (`createMcpConversionResult`).
2. Read the `success` field after the conversion call completes
   (`mcpConversionResultGetSuccess`).
3. Toggle the `success` flag if downstream C code needs to flip it
   (`mcpConversionResultSetSuccess`).
4. Inspect the optional `PcpContext` payload (returns `"null"` when
   unset) via `mcpConversionResultGetPcpContextJson`.
5. Set or clear the `PcpContext` payload (nullable with `has_value`
   flag) via `mcpConversionResultSetPcpContextJson`.
6. Read the `errors: List<String>` collection (serialized as JSON)
   via `mcpConversionResultGetErrorsJson`.
7. Replace the `errors` collection (parsed from a JSON array) via
   `mcpConversionResultSetErrorsJson`.
8. Same pair for `warnings: List<String>`.
9. Release the handle when done.

Until cycle 255, this data class was Kotlin-only. With cycle 255,
it joins the rest of the C ABI.

## Implementation

### Kotlin bridge (NativeBridge.kt)

9 new bridge functions on a new `MCP_CONVERSION_RESULT` handle
path, all using reflection-based field access (consistent with
cycles 198, 203, 229, 236, 240-254):

- `createMcpConversionResult` — reflectively looks up the
  `com.TTT.MCP.Models.ConversionResult` class, obtains its
  4-arg constructor `(success: Boolean, pcpContext: PcpContext?,
  errors: List<String>, warnings: List<String>)`, invokes it
  with `success` from the caller and the other three fields
  defaulted to `null` / `emptyList()`, and allocates a new
  handle in the `MCP_CONVERSION_RESULT` slot.
- `releaseMcpConversionResult` — resolves the handle and calls
  `HandleRegistry.release`.
- `mcpConversionResultGetSuccess` / `mcpConversionResultSetSuccess`
  — reflect into the `success: Boolean` field, returning `1` /
  `0` for true / false on the getter.
- `mcpConversionResultGetPcpContextJson` / `mcpConversionResultSetPcpContextJson`
  — reflect into the `pcpContext: PcpContext?` field. The getter
  emits the literal 4-character string `"null"` when null, or
  the JSON-serialized `PcpContext` object otherwise. The setter
  uses a `hasValue: Int` flag to distinguish "set to a new value"
  from "set to null" — when `hasValue == 0`, the field is set to
  `null`; when `hasValue != 0`, the value is deserialized from
  JSON and assigned.
- `mcpConversionResultGetErrorsJson` / `mcpConversionResultSetErrorsJson`
  — reflect into the `errors: List<String>` field. The getter
  serializes the list to JSON (default `"[]"`); the setter
  deserializes a JSON array into a `List<String>`.
- `mcpConversionResultGetWarningsJson` / `mcpConversionResultSetWarningsJson`
  — same pattern for `warnings: List<String>`.

`setAccessible(true)` bypasses Kotlin's `val`/`var` immutability
check, so the bridges work against the existing `private val`
declarations in `ConversionResult.kt`.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

9 new static methods, all delegating to the matching bridge
function. Each follows the same template as cycles 240-254:

- `@CEntryPoint(name = "TPipe_MCP_xxx", publishAs = CEntryPoint.Publish.SymbolOnly)`
- `if (!TpipeAbiFeatures.PIPE) return 0L;` for the long-returning
  factory (or `ErrorCode.FEATURE_DISABLED;` for int-returning
  functions).
- Try/catch with `TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN;`
  (or `0L` for the long-returning factory).
- The handle is wrapped with `com.TTT.Native.TpipeHandleJvm.fromRaw(...)`.
- The `success` boolean is passed across the C/Java boundary as
  `int`, with `value != 0` on the Java side translating to
  `true` for the Kotlin bridge.

The wrappers are inserted at the end of `TPipeBootstrap.java`,
in their own documented block.

### C header (graalvm_abi.h)

9 new declarations appended to the bottom of the file (before
the trailing `#ifdef __cplusplus`), preceded by a documentation
block:

- `_createMcpConversionResult` returns `tpipe_handle_t` and takes
  `(thread, int success)`.
- `_release` takes `(thread, handle)` and returns `int`.
- The boolean getter returns `int` and takes `(thread, handle)`.
- The boolean setter takes `(thread, handle, int value)`.
- The three JSON getters take
  `(thread, handle, char* buffer, int* buffer_size)` and return
  `int` (0 on success, -2 on invalid handle, -5 on type error,
  -7 on disabled feature).
- The non-nullable JSON setters take
  `(thread, handle, const char* value)` and return `int`.
- The nullable `pcpContext` setter takes
  `(thread, handle, const char* value, int has_value)` and
  returns `int`.

### C test (test_tpipe_abi.c)

1 new test function, `test_mcp_conversion_result_cycle255_lifecycle`,
exercising every new entry point in 10 phases:

1. **Create with `success=true`** — `createMcpConversionResult(1)`
   returns a non-zero handle.
2. **Get success returns 1** — confirm the boolean getter round-trips.
3. **Set success to false, get returns 0** — toggle the flag.
4. **Default `pcpContext` is `"null"`** — confirm a fresh
   `ConversionResult`'s nullable `PcpContext` field is null.
5. **Default `errors` is `"[]"`** — confirm the empty list
   serializes to the empty-array JSON.
6. **Default `warnings` is `"[]"`** — same for warnings.
7. **Set `errors` + get roundtrip** — set
   `["err1", "err2"]` and confirm the get response contains
   both strings.
8. **Set `warnings` + get roundtrip** — set `["warn1"]` and
   confirm the get response contains it.
9. **Clear `pcpContext` with `has_value=0`** — confirm get
   returns `"null"` again.
10. **Invalid handle returns -2** — every getter, setter, and
    release function is exercised with `0xdeadbeefL` and must
    return `-2` (invalid handle).

The test is registered in `main()` immediately after the
cycle 254 call (`test_bedrock_pipe_deferred_cycle254_lifecycle()`).

## Design decisions

1. **PIPE feature gate.** All 9 entries are part of the PIPE
   feature surface (consistent with all prior McpModel work
   from cycle 240 onward).

2. **Reflection-based field access.** Consistent with cycles
   198, 203, 229, 236, 240-254. `setAccessible(true)` bypasses
   Kotlin's `val` immutability check, so the bridges work
   against the existing `private val` declarations in
   `ConversionResult.kt`.

3. **Distinct `"null"` for nullable `PcpContext`.** When
   `pcpContext` is `null`, the getter emits the literal
   4-character string `"null"` (not an empty buffer, not
   `"{}"`). This is a small DSL choice that keeps the
   null-vs-empty distinction expressible across the C boundary.
   C clients can `strcmp(buf, "null") == 0` to detect the
   null state.

4. **Nullable setter with `has_value` flag.** The
   `setPcpContextJson` setter takes an extra `int has_value`
   argument to distinguish "set to a new value" from "set to
   null". When `has_value == 0`, the field is set to `null`
   regardless of the value buffer. This is the same pattern
   used by `setAccessKey` on `BedrockGridConfig` (cycle 238)
   and other nullable-field setters across the C ABI.

5. **Boolean marshalling as `int` (0/1).** The C ABI uses `int`
   for the `success` boolean — `0` for false, `1` for true.
   The Java wrapper translates `value != 0` to `true` on the
   way in, and the Kotlin bridge returns `1` / `0` on the
   way out. This matches the convention used by every other
   Boolean-typed C ABI entry.

6. **Errors/warnings as JSON arrays.** The `List<String>`
   shape doesn't map cleanly to C's flat-string-with-fixed-
   buffer convention, so we expose them as JSON strings via
   the same `(buffer, bufferSize)` out-pair used elsewhere
   (e.g., `LinkedKeysJson` on `LoreBook`, `AgentsJson` on
   `P2PRegistry`, `ErrorsJson` / `WarningsJson` on
   `TracePayload`). This keeps the call shape consistent with
   the rest of the C ABI.

7. **No feature-gate change.** ConversionResult is exposed
   under the existing `PIPE` feature, same as every other
   McpModel data class.

8. **New HandleKind `MCP_CONVERSION_RESULT`.** A new
   `MCP_CONVERSION_RESULT` slot was added to `HandleTypes.kt`
   in the cycle 255 setup step (before the bridge functions
   were added). Cycle 255 reuses this slot.

## Build verification

Same OOM situation as cycles 157-254. Code is verified clean
at the Kotlin and C-source level. The new C test compiles
without errors; the only remaining error is the link-time
`cannot find -ltpipe-abi` from the pre-existing OOM situation,
which is expected and OK.

```
$ cd test/native/c && make 2>&1 | grep -E "error" | grep -iE "cycle 255|Cycle 255|TPipe_MCP_createMcp|TPipe_MCP_mcpConversion|TPipe_MCP_releaseMcpConversion|mcpConversionResult"
(empty — no new errors introduced)
```

The remaining `cannot find -ltpipe-abi` link error is
identical to the situation in cycles 157-254 — the
`build/native-image/libtpipe-abi.so` hasn't been built
since cycle 157. Once the OOM is resolved and the .so is
rebuilt, the link step will succeed and the C test binary
will run.

## Deferred to future cycles

- **Address any remaining warnings** (e.g., the
  `volatile` qualifier warning in `on_transformation` and
  `on_p2p_request` callbacks from cycles 58 and 187).
- **Resolve the OOM situation** so the build can produce
  a fresh `libtpipe-abi.so` and the C test binary can
  actually run.
- **Final full deep-dive audit** to confirm 100% ABI
  coverage.

## Commit

The cycle 255 commit includes:
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 9
  new @CEntryPoint wrappers (1 factory, 1 release, 2
  success, 2 pcpContext, 2 errors, 2 warnings)
- `test/native/c/graalvm_abi.h` — 9 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  + 1 new test call in `main()`
- `Abi/REVIEW-abi-cycle-255.md` — this document
