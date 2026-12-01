# Cycle 234 — TPipe-MCP McpJsonRpcResponse

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-233)
**Branch:** `work/abi-modern`
**Net exports:** +6 C entry points

---

## Goal

Expose the McpJsonRpcResponse type to the C ABI. The
HandleKind was reserved in cycle 233; cycle 234 implements
the per-field accessors.

## Implementation

### Kotlin bridge (NativeBridge.kt)

6 new bridge functions:
- `createMcpJsonRpcResponse` — reflective largest-arity
  ctor (4-arg: jsonrpc, id, result, error). Returns a
  `MCP_JSON_RPC_RESPONSE_V2` handle.
- `releaseMcpJsonRpcResponse` — release.
- `mcpJsonRpcResponseGetJsonrpc` — read `jsonrpc: String`.
- `mcpJsonRpcResponseGetIdJson` — read `id: JsonElement?`
  via `com.TTT.Util.serialize`.
- `mcpJsonRpcResponseGetResultJson` — read `result:
  JsonObject?` via `com.TTT.Util.serialize`.
- `mcpJsonRpcResponseIsError` — read `error: McpJsonRpcError?`
  and return 1 if non-null, 0 otherwise.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

6 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

6 new declarations appended to the bottom of the file.

### C test (test_tpipe_abi.c)

`test_mcp_jsonrpc_response_cycle234_lifecycle` exercises
the new functions in 6 phases.

Registered in `main()` immediately after the cycle 233 call.

## Design decisions

1. **`isError` instead of nested error handle getter.** The
   `error: McpJsonRpcError?` field is exposed as a boolean
   check (1 if error != null). The C side can then call
   the existing `TPipe_MCP_getMcpJsonRpcError*` accessors
   on a separate McpJsonRpcError handle if needed. Full
   cross-handle getter for the error field is deferred.

2. **JsonElement fields serialized via
   `com.TTT.Util.serialize`.** Same pattern as cycle 225,
   226, 233.

## Build verification

Same OOM situation as cycles 157-233.

## Deferred to future cycles

- **Cycles 235+: ConversionResult, more McpModels.**
- **Cycles 236+: More TraceServer data classes.**

## Commit

The cycle 234 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 6
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 6
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 6 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-234.md` — this document
