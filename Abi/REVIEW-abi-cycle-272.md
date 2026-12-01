# Cycle 272: McpJsonRpc per-field setters

## Goal
Add the missing per-field setters for the three McpJsonRpc
envelope types (Request, Error, Response). Cycles 233-234 added
factory + getter coverage; cycle 272 closes the round-trip loop
so the C side can fully construct a McpJsonRpc envelope before
sending it.

## Exports added (12 total)
- **McpJsonRpcRequest** (4 setters):
  - `setMethod` (String)
  - `setJsonrpc` (String, default "2.0")
  - `setIdJson` (JsonElement?, "null" sentinel for null id)
  - `setParamsJson` (JsonObject?, "null" sentinel for null params)
- **McpJsonRpcError** (3 setters):
  - `setCode` (Int)
  - `setMessage` (String)
  - `setDataJson` (JsonElement?, "null" sentinel)
- **McpJsonRpcResponse** (5 setters):
  - `setJsonrpc` (String)
  - `setIdJson` (JsonElement?)
  - `setResultJson` (JsonObject?)
  - `setErrorHandle` (cross-handle, 0 clears; child_handle must be
    MCP_JSON_RPC_ERROR_V2)

## Pattern
- String fields: `f.set(target, value)` with UTF-8 conversion
- JSON-typed fields: deserialize from UTF-8 string, "null" → null
- Cross-handle: resolve child via `TpipeNative.resolveHandle`, set
  on parent field. 0 → null.

## Test
`test_mcp_jsonrpc_setters_cycle272_lifecycle` exercises factory +
setters + cross-handle error attach + clear + invalid handle
rejection for all three types.

## Verification
- C source compiles cleanly.
- Pre-existing linker error unchanged.
- Pre-existing warnings unchanged.
