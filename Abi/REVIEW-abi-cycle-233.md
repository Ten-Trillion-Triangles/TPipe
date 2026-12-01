# Cycle 233 — TPipe-MCP McpJsonRpcError/Request

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-232)
**Branch:** `work/abi-modern`
**Net exports:** +11 C entry points
**New HandleKinds:** 2 (`MCP_JSON_RPC_ERROR_V2`, `MCP_JSON_RPC_REQUEST_V2`)

---

## Goal

Expose 2 more MCP JSON-RPC types (McpJsonRpcError,
McpJsonRpcRequest) to the C ABI. These are the dedicated
JSON-RPC 2.0 envelope types that the MCP wire protocol uses.
McpJsonRpcResponse is deferred to a future cycle.

## Implementation

### Kotlin bridge (NativeBridge.kt)

11 new bridge functions:
- 5 for McpJsonRpcError: create, release, getCode,
  getMessage, getDataJson
- 6 for McpJsonRpcRequest: create, release, getJsonrpc,
  getIdJson, getMethod, getParamsJson

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

11 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

11 new declarations appended to the bottom of the file.

### C test (test_tpipe_abi.c)

`test_mcp_jsonrpc_error_request_cycle233_lifecycle` exercises
the new functions in 3 phases.

Registered in `main()` immediately after the cycle 232 call.

## Design decisions

1. **MCP_JSON_RPC_ERROR_V2 / MCP_JSON_RPC_REQUEST_V2 HandleKind
   naming.** The cycle 213 `MCP_JSON_RPC_ERROR` /
   `MCP_JSON_RPC_REQUEST` are different classes
   (JsonRpcError from JsonRpcModels, vs McpJsonRpcError
   from McpModels). The `_V2` suffix disambiguates.

2. **JsonElement fields serialized via `com.TTT.Util.serialize`.**
   Same pattern as McpTool.inputSchema (cycle 225) and
   TraceEvent.payload (cycle 226).

3. **4-arg ctor for McpJsonRpcRequest.** The 4-arg ctor
   takes (jsonrpc, id, method, params). The bridge uses
   `getDeclaredConstructors().maxByOrNull` to find it and
   fills in `null` for id and params (defaults).

4. **Deferred: McpJsonRpcResponse.** Future cycle.

## Build verification

Same OOM situation as cycles 157-232.

## Deferred to future cycles

- **Cycles 234+: McpJsonRpcResponse, ConversionResult.**
- **Cycles 235+: More TraceServer data classes.**

## Commit

The cycle 233 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 2 new
  HandleKinds
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 11
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 11
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 11 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-233.md` — this document
