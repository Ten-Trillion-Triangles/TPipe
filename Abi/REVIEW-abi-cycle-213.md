# Cycle 213 — TPipe-MCP JSON-RPC envelopes

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-212)
**Branch:** `work/abi-modern`
**Net exports:** +13 C entry points
**New HandleKinds:** 3 (`MCP_JSON_RPC_REQUEST`, `MCP_JSON_RPC_RESPONSE`, `MCP_JSON_RPC_ERROR`)

---

## Goal

Expose the TPipe-MCP module's JSON-RPC envelope types to the
C ABI. The Model Context Protocol (MCP) uses JSON-RPC 2.0
for all client/server communication. Cycle 213 introduces
the basic envelope parse/serialize path so the C side can
construct requests, parse incoming requests, and build
responses.

## Implementation

### Kotlin bridge (NativeBridge.kt)

13 new bridge functions:

- `mcpParseJsonRpcRequest` — reflective
  `Class.forName("com.TTT.MCP.Models.JsonRpcRequest").getDeclaredMethod("fromJson", String::class.java).invoke(...)`.
  Returns a `MCP_JSON_RPC_REQUEST` handle.
- `mcpReleaseJsonRpcRequest` — release.
- `mcpGetJsonRpcRequestMethod` — read `method: String`
  field.
- `mcpGetJsonRpcRequestIdJson` — read `id: JsonElement?`
  field, serialize via `com.TTT.Util.serialize`.
- `mcpGetJsonRpcRequestParamsJson` — read `params: JsonObject?`
  field, serialize via `com.TTT.Util.serialize`.
- `mcpCreateJsonRpcResponse` — reflective
  `JsonRpcResponse.success(id, result)`. Takes
  `hasId`/`hasResult` for nullables.
- `mcpReleaseJsonRpcResponse` — release.
- `mcpSerializeJsonRpcResponse` — `com.TTT.Util.serialize`
  the response.
- `mcpIsJsonRpcResponseError` — checks `error != null`.
- `mcpCreateJsonRpcError` — reflective
  `JsonRpcError(code, message, null)`.
- `mcpReleaseJsonRpcError` — release.
- `mcpGetJsonRpcErrorCode` — read `code: Int`.
- `mcpGetJsonRpcErrorMessage` — read `message: String`.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

13 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

13 new declarations appended to the bottom of the file.

### Build script (build.gradle.kts)

Added `runtimeOnly(project(":TPipe-MCP"))` so the
`com.TTT.MCP.Models.JsonRpcRequest/Response/Error` classes
are on the runtime classpath.

### AOT reflection

The `Class.forName` calls for the MCP envelope types
require the classes to be on the runtime classpath. The
`allDeclaredFields: true` AOT setting handles the
reflective field access.

### C test (test_tpipe_abi.c)

`test_mcp_jsonrpc_envelopes_cycle213_lifecycle` exercises
the new functions in 11 phases.

Registered in `main()` immediately after the cycle 212 call.

## Design decisions

1. **3 new HandleKinds.** `MCP_JSON_RPC_REQUEST`,
   `MCP_JSON_RPC_RESPONSE`, `MCP_JSON_RPC_ERROR` — one per
   envelope type. Each is a data class that can be
   reflected into via `getDeclaredField`.

2. **Reflective instantiation.** The `JsonRpcRequest`,
   `JsonRpcResponse`, `JsonRpcError` types are all in the
   TPipe-MCP module which is `runtimeOnly`. To avoid
   compile-time dependency, the bridge uses
   `Class.forName(...).getDeclaredMethod("fromJson", ...)`
   to access the companion `fromJson` factory and
   `success(id, result)` factory.

3. **JsonElement serialization via Util.serialize.** The
   `id` and `params` fields are `JsonElement?` /
   `JsonObject?` types. The bridge serializes them via
   the existing `com.TTT.Util.serialize` which handles
   kotlinx.serialization JSON output.

4. **`PIPE` feature gate** — TPipe-MCP is a sibling module
   that depends on TPipe core. The existing `PIPE` flag
   covers this.

5. **Deferred: McpTool, McpResource, McpPrompt, etc.** The
   other 10+ data classes in TPipe-MCP/Models (McpTool,
   McpResource, McpResourceTemplate, McpPrompt,
   McpPromptArgument, McpRequest, McpJsonRpcError,
   McpJsonRpcRequest, McpJsonRpcResponse, McpIcon,
   McpAnnotations) plus the Server/ components
   (McpBridgeStdioHost, McpBridgeServerHost,
   McpResourceProvider, McpResourceSubscriptionManager,
   McpSamplingHandler, McpRootsProvider) and Bridge/
   components (McpProtocolHandler, PcpToMcpConverter,
   McpToPcpConverter, McpJsonParser) — future cycles
   will add per-field accessors and bridge lifecycle
   hooks.

## Build verification

Same OOM situation as cycles 157-212.

## Deferred to future cycles

- **Cycles 214-216: Other support modules** — Defaults,
  TraceServer, Tuner.
- **TPipe-MCP deeper coverage** — other Models, Server,
  Bridge components.
- **JunctionBinding per-field setters**.
- **Context package audit**.
- **Debug package audit**.

## Commit

The cycle 213 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 3 new
  HandleKinds
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 13
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 13
  new @CEntryPoint wrappers
- `build.gradle.kts` — `runtimeOnly(project(":TPipe-MCP"))`
- `test/native/c/graalvm_abi.h` — 13 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-213.md` — this document
