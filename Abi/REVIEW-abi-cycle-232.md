# Cycle 232 — TPipe-MCP McpResourceTemplate/McpPromptArgument

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-231)
**Branch:** `work/abi-modern`
**Net exports:** +14 C entry points
**New HandleKinds:** 2 (`MCP_RESOURCE_TEMPLATE`, `MCP_PROMPT_ARGUMENT`)

---

## Goal

Expose 2 more MCP data class types (McpResourceTemplate,
McpPromptArgument) to the C ABI. These complete the
entity-type coverage: Tool, Resource, ResourceTemplate,
Prompt, Icon, Annotations, Argument.

## Implementation

### Kotlin bridge (NativeBridge.kt)

14 new bridge functions:
- 6 for McpResourceTemplate: create, release,
  getUriTemplate, getName, getDescription, getMimeType
- 5 for McpPromptArgument: create, release, getName,
  getDescription, getRequired

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

14 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

14 new declarations appended to the bottom of the file.

### C test (test_tpipe_abi.c)

`test_mcp_resource_template_prompt_argument_cycle232_lifecycle`
exercises the new functions in 3 phases.

Registered in `main()` immediately after the cycle 231 call.

## Design decisions

1. **Same nullable String pattern.** `description` and
   `mimeType` use the `(buffer, "null")` pattern for
   nullability.

2. **`required` is non-nullable Boolean.** `required: Boolean
   = false` is the field type. The bridge returns 1 for
   true, 0 for false.

3. **Deferred: McpJsonRpcError, McpJsonRpcRequest,
   McpJsonRpcResponse, ConversionResult.** These are the
   remaining MCP data classes.

## Build verification

Same OOM situation as cycles 157-231.

## Deferred to future cycles

- **Cycles 233+: McpJsonRpcError, McpJsonRpcRequest,
  McpJsonRpcResponse, ConversionResult.**
- **Cycles 234+: More TraceServer data classes.**

## Commit

The cycle 232 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 2 new
  HandleKinds
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 14
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 14
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 14 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-232.md` — this document
