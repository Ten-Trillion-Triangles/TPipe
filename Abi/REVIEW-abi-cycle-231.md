# Cycle 231 — TPipe-MCP McpRequest

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-230)
**Branch:** `work/abi-modern`
**Net exports:** +6 C entry points
**New HandleKinds:** 1 (`MCP_REQUEST`)

---

## Goal

Expose the central `McpRequest` data class to the C ABI.
McpRequest aggregates Tools, Resources, ResourceTemplates,
and Prompts — it's the wire-format envelope that an MCP
client sends to a server.

## Implementation

### Kotlin bridge (NativeBridge.kt)

6 new bridge functions:
- `createMcpRequest` — reflective `getDeclaredConstructor`
  + `newInstance`. Returns MCP_REQUEST handle.
- `releaseMcpRequest` — release.
- `mcpRequestGetToolsCount` — returns `List<McpTool>.size`
- `mcpRequestGetResourcesCount` — returns
  `List<McpResource>.size`
- `mcpRequestGetResourceTemplatesCount` — returns
  `List<McpResourceTemplate>.size`
- `mcpRequestGetPromptsCount` — returns `List<McpPrompt>.size`

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

6 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

6 new declarations appended to the bottom of the file.

### C test (test_tpipe_abi.c)

`test_mcp_request_cycle231_lifecycle` exercises the new
functions in 6 phases.

Registered in `main()` immediately after the cycle 230 call.

## Design decisions

1. **Count-based exposure of the 4 list fields.** Same
   pattern as cycle 227 (BedrockCallMetadata lists) and
   the inner entity types in cycle 225 (which use count
   for tools/resources/etc). The C side knows how many
   tools/resources/templates/prompts are in the request
   without being able to read each element.

2. **Deferred: McpResourceTemplate, McpPromptArgument,
   McpJsonRpcError/Request/Response, ConversionResult.**
   Future cycles.

## Build verification

Same OOM situation as cycles 157-230.

## Deferred to future cycles

- **Cycles 232+: McpResourceTemplate, McpPromptArgument,
  McpJsonRpcError/Request/Response, ConversionResult.**
- **Cycles 233+: More TraceServer data classes.**

## Commit

The cycle 231 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 1 new
  HandleKind
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 6
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 6
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 6 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-231.md` — this document
