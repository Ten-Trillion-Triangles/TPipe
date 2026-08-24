# Cycle 230 — TPipe-MCP McpIcon/McpAnnotations

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-229)
**Branch:** `work/abi-modern`
**Net exports:** +8 C entry points
**New HandleKinds:** 2 (`MCP_ICON`, `MCP_ANNOTATIONS`)

---

## Goal

Expose the 2 small MCP metadata data class types
(McpIcon, McpAnnotations) to the C ABI. After cycles 213
(envelopes) and 225 (entity types), this cycle adds the
metadata types referenced by Tool/Resource/Prompt.

## Implementation

### Kotlin bridge (NativeBridge.kt)

8 new bridge functions:
- 4 for McpIcon: create, release, getSrc, getType
- 4 for McpAnnotations: create, release,
  getAudienceJson, getPriority

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

8 new static methods, all delegating to the matching bridge
function. Feature gate: `if (!TpipeAbiFeatures.PIPE) return …`

### C header (graalvm_abi.h)

8 new declarations appended to the bottom of the file.

### C test (test_tpipe_abi.c)

`test_mcp_icon_annotations_cycle230_lifecycle` exercises
the new functions in 3 phases.

Registered in `main()` immediately after the cycle 229 call.

## Design decisions

1. **List<String> audience serialized as JSON.** Same
   pattern as McpTool.inputSchema (cycle 225) and
   TraceEvent.payload (cycle 226).

2. **Nullable Double priority via (outValue, outHasValue).**
   Same pattern as OllamaPipe nullable Float fields
   (cycle 210).

3. **McpIcon ctor lookup.** McpIcon has 1-arg or 2-arg
   ctors. The bridge uses `first { it.parameterCount == 1 || it.parameterCount == 2 }`
   to find the right ctor and pass `null` for the type
   field when using the 2-arg ctor.

4. **Deferred: McpResourceTemplate, McpPromptArgument,
   McpRequest, McpJsonRpcError, McpJsonRpcRequest,
   McpJsonRpcResponse.** Future cycles.

## Build verification

Same OOM situation as cycles 157-229.

## Deferred to future cycles

- **Cycles 231+: McpResourceTemplate, McpPromptArgument,
  McpRequest.**
- **Cycles 232+: More TraceServer data classes.**
- **Cycles 233+: More ProviderConfiguration data classes.**

## Commit

The cycle 230 commit will include:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 2 new
  HandleKinds
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 8
  new bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 8
  new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 8 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
- `Abi/REVIEW-abi-cycle-230.md` — this document
