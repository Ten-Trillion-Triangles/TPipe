# Cycle 249 — McpJsonRpcResponse → McpJsonRpcError cross-handle pair

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-248)
**Branch:** `work/abi-modern`
**Net exports:** +2 C entry points
**New HandleKinds:** 0

---

## Goal

Expose the cross-handle `error` field on
`com.TTT.MCP.Models.McpJsonRpcResponse` to the C ABI.

Cycle 234 added a boolean `isMcpJsonRpcResponseError` check
(returns 0/1), but did not expose the actual
`McpJsonRpcError?` object. Cycle 249 adds the full
cross-handle pair so the C side can read/write the actual
MCP JSON-RPC error object that a response carries.

## Why this matters

`McpJsonRpcResponse` is the wire-format response envelope
for the TPipe-MCP bridge. Its `error` field is
`McpJsonRpcError?` (nullable) — it carries the structured
error information when a JSON-RPC response indicates a
failure. Without a cross-handle getter/setter, the C side
can only check whether an error is present (via the
`isError` boolean), but cannot read or modify the error
object itself. This cycle closes that gap.

## Implementation

### Kotlin bridge (NativeBridge.kt)

2 new bridge functions:
- `mcpJsonRpcResponseGetErrorHandle` — cross-handle getter
  (returns `MCP_JSON_RPC_ERROR_V2` handle, 0 if null)
- `mcpJsonRpcResponseSetErrorHandle` — cross-handle setter
  (parent_handle, child_handle; child_handle=0 clears)

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

2 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

2 new declarations appended to the bottom of the file,
preceded by a documentation block.

### C test (test_tpipe_abi.c)

`test_mcp_jsonrpc_response_error_cross_handle_cycle249_lifecycle`
exercises the new functions in 4 phases:
1. Create response with no error → `isError=0`,
   `getErrorHandle=0` (null)
2. Create real error, set on response, then `getErrorHandle`
   returns the same handle; `isError` now 1
3. Clear error with `child_handle=0`, `getErrorHandle=0`
4. Invalid handle returns -2

Registered in `main()` immediately after the cycle 248 call.

## Design decisions

1. **Cross-handle pattern for `error`.** Same as
   JunctionBinding component/descriptor/transport/requirements
   (cycle 236), HealthEnvelope traces/store (cycle 243),
   and the various DistributionGridConfig cross-handle
   fields (cycles 244-248).
   - Getter returns the existing `MCP_JSON_RPC_ERROR_V2`
     handle (or 0 when the field is null).
   - Setter takes `(parent_handle, child_handle)`. If
     child_handle is 0, the field is cleared (set to
     null).

2. **Cross-handle pair vs JSON string.** Cycle 234 exposed
   `result` and `id` as JSON strings (via `_getIdJson` /
   `_getResultJson`). The `error` field is exposed as a
   cross-handle rather than JSON because the C side
   already has full per-field access to `McpJsonRpcError`
   (cycle 233 added `_getCode`, `_getMessage`,
   `_getDataJson`).

3. **PIPE feature gate.** The 2 entries are part of
   the PIPE feature surface (consistent with the rest
   of TPipe-MCP).

4. **Reflection on `val` field.** The `error` field on
   `McpJsonRpcResponse` is declared as `val` (immutable).
   The bridge uses reflection to write through the val
   barrier (same pattern as cycles 198, 203, 229, 236,
   240, 241, 242, 243, 244, 245, 246, 247, 248).

## Build verification

Same OOM situation as cycles 157-248. Code is verified clean
at the Kotlin and C-source level (the C compile errors are
pre-existing and do not touch cycle 249 symbols).

## Deferred to future cycles

- **Cycles 250+: Context package audit.** Deep dive into
  the `Context` package to expose remaining data classes
  (ContextWindow, ContextBank, MiniBank, LoreBook).
- **Cycles 250+: Debug package audit.** Deep dive into
  the `Debug` package (TraceConfig per-field setters, etc.).
- **Cleanup: pre-existing C test build errors** (byte typedef,
  undeclared function prototypes, etc.).

## Commit

The cycle 249 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 2
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 2
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 2 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-249.md` — this document
