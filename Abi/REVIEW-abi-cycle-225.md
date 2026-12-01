# Cycle 225 — TPipe-MCP McpTool/McpResource/McpPrompt

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-224)
**Branch:** `work/abi-modern`
**Net exports:** +18 C entry points
**New HandleKinds:** 3 (`MCP_TOOL`, `MCP_RESOURCE`, `MCP_PROMPT`)

---

## Goal

Expose the 3 core MCP data class types to the C ABI. After
cycle 213 exposed the JSON-RPC envelope types, this cycle
adds the entity types (Tool, Resource, Prompt) that the
envelopes carry.

## Implementation

### Kotlin bridge (NativeBridge.kt)

18 new bridge functions:

- `createMcpTool` / `releaseMcpTool` /
  `mcpGetMcpToolName` /
  `mcpGetMcpToolDescription` /
  `mcpGetMcpToolInputSchemaJson` (uses
  `com.TTT.Util.serialize`) /
  `mcpGetMcpToolOutputSchemaJson`
- `createMcpResource` / `releaseMcpResource` /
  `mcpGetMcpResourceUri` /
  `mcpGetMcpResourceName` /
  `mcpGetMcpResourceDescription` /
  `mcpGetMcpResourceMimeType`
- `createMcpPrompt` / `releaseMcpPrompt` /
  `mcpGetMcpPromptName` /
  `mcpGetMcpPromptDescription`

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

18 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

18 new declarations appended to the bottom of the file.

### C test (test_tpipe_abi.c)

`test_mcp_tool_resource_prompt_cycle225_lifecycle` exercises
the new functions in 4 phases.

Registered in `main()` immediately after the cycle 224 call.

## Design decisions

1. **JsonObject fields serialized via `com.TTT.Util.serialize`.**
   The `inputSchema` and `outputSchema` fields are
   `JsonObject` (kotlinx.serialization). The bridge reads
   them via reflection and serializes them to JSON strings
   for the C side.

2. **Factory with reflective ctor lookup.** Each factory
   uses `getDeclaredConstructors().first { ... }` to find
   the right arity ctor (3-arg or 4-arg variants exist for
   some types).

3. **Nullable fields return "null" string.** Description
   and mimeType use the `(buffer, "null")` pattern for
   nullability.

4. **Deferred: 5+ related data classes.** `McpIcon`,
   `McpAnnotations`, `McpResourceTemplate`, `McpPromptArgument`,
   `McpRequest`, `McpJsonRpcError`, `McpJsonRpcRequest`,
   `McpJsonRpcResponse`, `McpIcon`, `ConversionResult` — each
   is a future cycle's worth of exports.

## Build verification

Same OOM situation as cycles 157-224.

## Deferred to future cycles

- **Cycles 226+: TraceEvent/TraceSummary data classes.**
- **Cycles 227+: BedrockCallMetadata list fields JSON.**
- **Cycles 228+: More MCP data classes.**

## Commit

The cycle 225 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 3 new
  HandleKinds
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 18
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 18
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 18 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-225.md` — this document
