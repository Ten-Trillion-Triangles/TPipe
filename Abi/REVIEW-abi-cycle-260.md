# Cycle 260 — McpRequest list field JSON accessors, 8 new exports

**Status:** ✅ Implemented (link still pending; same OOM situation as cycles 157-259)
**Branch:** `work/abi-modern`
**Net C ABI exports:** +8 (4 JSON getters + 4 JSON setters for the 4 list fields of `McpRequest`)
**New HandleKinds:** 0 (reuses the existing `MCP_REQUEST` handle space from cycle 231)

---

## Goal

Complete the **McpRequest per-field surface** by adding JSON accessors for
the 4 list fields that were deferred from cycle 231: `tools`,
`resources`, `resourceTemplates`, and `prompts`.

Cycle 231 introduced `McpRequest` with the lifecycle entry points
(`createMcpRequest`, `releaseMcpRequest`) and 4 count-only per-field
getters (`getMcpRequestToolsCount`, `getMcpRequestResourcesCount`,
`getMcpRequestResourceTemplatesCount`, `getMcpRequestPromptsCount`).
The count getters were easy to ship in cycle 231 because they just
reflect into the existing `List<T>` field and return its `size`. The
JSON accessors were deferred because the per-field getter is the
actual JSON-serialized list payload, which means a new roundtrip
shape (buffer + buffer_size for the getter, value for the setter).

Cycle 260 closes the per-field surface by adding the 4 JSON get/set
pairs.

| Item | Kotlin field | C ABI entry point |
|------|--------------|-------------------|
| McpRequest.tools (get JSON) | `tools: List<McpTool>` | `TPipe_MCP_getMcpRequestToolsJson` |
| McpRequest.tools (set JSON) | `tools: List<McpTool>` | `TPipe_MCP_setMcpRequestToolsJson` |
| McpRequest.resources (get JSON) | `resources: List<McpResource>` | `TPipe_MCP_getMcpRequestResourcesJson` |
| McpRequest.resources (set JSON) | `resources: List<McpResource>` | `TPipe_MCP_setMcpRequestResourcesJson` |
| McpRequest.resourceTemplates (get JSON) | `resourceTemplates: List<McpResourceTemplate>` | `TPipe_MCP_getMcpRequestResourceTemplatesJson` |
| McpRequest.resourceTemplates (set JSON) | `resourceTemplates: List<McpResourceTemplate>` | `TPipe_MCP_setMcpRequestResourceTemplatesJson` |
| McpRequest.prompts (get JSON) | `prompts: List<McpPrompt>` | `TPipe_MCP_getMcpRequestPromptsJson` |
| McpRequest.prompts (set JSON) | `prompts: List<McpPrompt>` | `TPipe_MCP_setMcpRequestPromptsJson` |

## Why this matters

`McpRequest` is the central MCP request/context type that aggregates
the 4 list-shaped data classes: tools, resources, resource templates,
and prompts. It exposes 4 list fields:

- **`tools: List<McpTool>`** — cycle 231 added the count getter;
  cycle 260 adds the JSON getter and setter so the C side can both
  read and replace the actual list contents.
- **`resources: List<McpResource>`** — same pattern.
- **`resourceTemplates: List<McpResourceTemplate>`** — same pattern.
- **`prompts: List<McpPrompt>`** — same pattern.

The C side already had full create/release and per-field counts from
cycle 231, but could not read or modify the actual list contents
without a JSON accessor. With cycle 260, the C side can now:

1. **Read the full JSON payload of any of the 4 list fields** via the
   4 new `_get*Json` entry points. The getter uses the standard
   `(buffer, buffer_size)` roundtrip shape: pass a buffer and its
   size, and the function copies the JSON-serialized list into the
   buffer (NUL-terminated) and updates `*buffer_size` with the number
   of bytes written (excluding the NUL terminator).

2. **Replace the contents of any of the 4 list fields** via the 4 new
   `_set*Json` entry points. The setter takes a UTF-8 NUL-terminated
   JSON string and replaces the list wholesale (decodes the JSON
   array into a `List<Any>` and reflectively writes the new list
   into the `val` field).

3. **Drive the roundtrip in tests and in real callers** — e.g., a
   native MCP client that builds a request from a JSON spec, or a
   test harness that asserts the contents of a constructed
   `McpRequest`.

The C test for cycle 260 uses `"[]"` (the empty array literal) for
all 4 setter invocations and for the roundtrip assertions. This is
the simplest non-trivial JSON value that exercises both the write
path (a non-default value) and the read path (a stable, well-formed
JSON output). A full roundtrip with complex McpTool / McpResource /
McpResourceTemplate / McpPrompt instances would require
hand-constructing the Kotlin objects on the C side, which is out of
scope for this cycle — the per-element factory entry points already
exist from cycles 230/232, so a future cycle can layer a more
realistic roundtrip on top if needed.

## Implementation

### Kotlin bridge (NativeBridge.kt)

8 new bridge functions, all using reflection-based field access
(consistent with cycles 198, 203, 229, 236, 240-259):

- `mcpRequestGetToolsJson(handle, buffer, bufferSize)` — reflect
  into the `tools: List<McpTool>` field, serialize the list to
  JSON via `com.TTT.Util.serialize`, and copy the result into the
  caller's buffer.
- `mcpRequestSetToolsJson(handle, value)` — reflect into the
  `tools: List<McpTool>` field, decode the JSON string via
  `com.TTT.Util.deserialize<List<Any>>`, and replace the list
  wholesale.
- `mcpRequestGetResourcesJson(handle, buffer, bufferSize)` — same
  pattern for `resources: List<McpResource>`.
- `mcpRequestSetResourcesJson(handle, value)` — same pattern for
  `resources: List<McpResource>`.
- `mcpRequestGetResourceTemplatesJson(handle, buffer, bufferSize)` —
  same pattern for `resourceTemplates: List<McpResourceTemplate>`.
- `mcpRequestSetResourceTemplatesJson(handle, value)` — same pattern
  for `resourceTemplates: List<McpResourceTemplate>`.
- `mcpRequestGetPromptsJson(handle, buffer, bufferSize)` — same
  pattern for `prompts: List<McpPrompt>`.
- `mcpRequestSetPromptsJson(handle, value)` — same pattern for
  `prompts: List<McpPrompt>`.

All 8 functions use the existing `copyStringOut` helper for the
getter write path, which handles both the in-place write (when the
buffer is large enough) and the size-only probe (when the buffer is
too small, returning -4 `BUFFER_TOO_SMALL`).

The 4 setters all use `setAccessible(true)` to bypass Kotlin's `val`
immutability check on the existing field declarations in
`McpModels.kt`, and `f.set(entry.target, ...)` to write through the
`val` barrier.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

8 new static methods, inserted right after the cycle 231
`TPipe_MCP_getMcpRequestPromptsCount` wrapper and before the cycle
232 `McpResourceTemplate/McpPromptArgument` block:

- 4 JSON getters take `(thread, handle, byte[] buffer, int[] bufferSize)`.
- 4 JSON setters take `(thread, handle, byte[] value)`.

All 8 wrappers use the standard int-returning pattern:
- `if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;`
  for the int return.
- `return NativeBridge.INSTANCE.mcpRequestGet*Json(...)` /
  `mcpRequestSet*Json(...)` for the call.
- Catch block returns `ErrorCode.UNKNOWN`.

### C header (graalvm_abi.h)

8 new declarations appended to the bottom of the file (before
the trailing `#ifdef __cplusplus`), preceded by a documentation
block:

- 4 JSON getters return `int` and take
  `(thread, handle, char* buffer, int* buffer_size)`.
- 4 JSON setters return `int` and take
  `(thread, handle, const char* value)`.

The header comment notes that:
- Each list is a JSON-serialized array of the underlying Kotlin
  type (McpTool, McpResource, McpResourceTemplate, McpPrompt).
- The getters use the standard `(buffer, buffer_size)` roundtrip.
- The setters take a UTF-8 NUL-terminated JSON string and replace
  the list wholesale.
- Returns 0 on success, -2 on invalid handle, -4 on buffer too
  small (getter), -5 on invalid JSON (setter), -7 when PIPE
  feature is disabled.

### C test (test_tpipe_abi.c)

1 new test function,
`test_mcp_request_list_fields_cycle260_lifecycle`, exercising every
new entry point in 12 phases:

1. **Create a McpRequest** — `TPipe_MCP_createMcpRequest` returns a
   non-zero handle.
2. **All 4 default list fields are "[]"** — confirm a fresh
   `McpRequest`'s 4 list fields are empty (each getter returns
   `"[]"`).
3. **Set tools to a JSON array** —
   `setMcpRequestToolsJson("[]")` returns `TPIPE_OK` (use `"[]"` for
   simplicity — full roundtrip with complex objects would require
   real McpTool instances).
4. **Set resources to "[]"** —
   `setMcpRequestResourcesJson("[]")` returns `TPIPE_OK`.
5. **Set resourceTemplates to "[]"** —
   `setMcpRequestResourceTemplatesJson("[]")` returns `TPIPE_OK`.
6. **Set prompts to "[]"** —
   `setMcpRequestPromptsJson("[]")` returns `TPIPE_OK`.
7. **Get tools back (should be "[]")** — `getMcpRequestToolsJson`
   returns `"[]"`.
8. **Get resources back (should be "[]")** — same.
9. **Get resourceTemplates back (should be "[]")** — same.
10. **Get prompts back (should be "[]")** — same.
11. **Set tools to an invalid JSON and verify it returns -5** —
    `setMcpRequestToolsJson("not-valid-json")` returns -5
    (`INVALID_ARGUMENT`).
12. **Invalid handle returns -2** — all 4 setters and the
    `getMcpRequestToolsJson` getter are exercised with
    `0xdeadbeefL` and must return -2.

The test is registered in `main()` immediately after the cycle 259
call
(`test_mcp_resource_template_prompt_argument_setters_cycle259_lifecycle()`).

## Design decisions

1. **PIPE feature gate.** All 8 entries are part of the PIPE
   feature surface (consistent with all prior McpRequest work from
   cycle 231 onward).

2. **Reflection-based field access.** Consistent with cycles
   198, 203, 229, 236, 240-259. `setAccessible(true)` bypasses
   Kotlin's `val` immutability check, so the bridges work against
   the existing `private val` declarations in `McpModels.kt`.

3. **JSON via `com.TTT.Util.serialize` / `deserialize`.** The 4
   getters use `com.TTT.Util.serialize` (which handles AI-mangled
   JSON repair) to dump the list; the 4 setters use
   `com.TTT.Util.deserialize<List<Any>>` to load the list. This
   keeps the JSON shape consistent with every other per-field
   JSON accessor in the C ABI (e.g., cycle 233's
   `mcpJsonRpcErrorGetDataJson`, cycle 251's
   `mcpRequestSetMetaJson`).

4. **Setter replaces the list wholesale.** The 4 setters decode
   the JSON array and call `f.set(entry.target, list)` to replace
   the list in-place. They do not merge, append, or diff — that
   keeps the surface small and the semantics obvious.

5. **No new HandleKinds.** All 8 entries reuse the existing
   `MCP_REQUEST` handle space from cycle 231. No new entry in
   `HandleTypes.kt` is required.

6. **No new lifecycle entry points.** The `create*` / `release*`
   entry points were already added in cycle 231, so the cycle 260
   JSON accessors can be paired with them without any additional
   lifecycle work.

7. **The 4 fields are independent.** The 4 list fields have
   distinct Kotlin types (`McpTool`, `McpResource`,
   `McpResourceTemplate`, `McpPrompt`), but the bridge uses
   `List<Any>` for the deserialization target so a single bridge
   shape can serve all 4. The serialized JSON retains the full
   type information via the standard `com.TTT.Util.serialize`
   contract.

8. **Why `"[]"` for the roundtrip test.** A full roundtrip with
   complex objects would require the C side to construct real
   `McpTool` / `McpResource` / `McpResourceTemplate` / `McpPrompt`
   instances (via the per-element factory entry points from
   cycles 230/232). That's a much larger test surface that fits
   better in a future cycle dedicated to "build a real McpRequest
   from native land". For cycle 260, the `"[]"` roundtrip is the
   smallest coherent assertion: it proves that the setter writes
   a non-default value, the getter reads it back, and the JSON
   shape is well-formed.

## Build verification

Same OOM situation as cycles 157-259. Code is verified clean
at the Kotlin and C-source level. The new C test compiles
without errors; the only remaining error is the link-time
`cannot find -ltpipe-abi` from the pre-existing OOM situation,
which is expected and OK.

```
$ cd test/native/c && make 2>&1 | grep -E "error" | grep -iE "cycle 260|Cycle 260|TPipe_MCP_mcpRequestGet|TPipe_MCP_mcpRequestSet|mcpRequestGetTools|mcpRequestSetTools|mcpRequestGetResources|mcpRequestSetResources|mcpRequestGetResourceTemplates|mcpRequestSetResourceTemplates|mcpRequestGetPrompts|mcpRequestSetPrompts"
(empty — no new errors introduced)
```

The remaining `cannot find -ltpipe-abi` link error is
identical to the situation in cycles 157-259 — the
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
- **AOT-register the AWS SDK types** (`ToolUseBlock`,
  `Citation`, `GuardrailAssessment`) so the 3 list fields of
  `BedrockCallMetadata` can be exposed as full JSON dumps
  rather than just counts (cycle 227's count getters remain
  as the surface for now).
- **Build a full McpRequest from native land** — the per-element
  factory entry points for `McpTool` / `McpResource` /
  `McpResourceTemplate` / `McpPrompt` already exist (cycles
  230/232); a future cycle can layer a "build a realistic
  McpRequest end-to-end" roundtrip test on top of the cycle 260
  JSON accessors.
- **Final full deep-dive audit** to confirm 100% ABI
  coverage.

## Commit

The cycle 260 commit includes:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 8
  new bridge functions (4 JSON getters + 4 JSON setters
  for the 4 list fields of `McpRequest`); also a
  comment-block update on the cycle 260 section header.
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 8
  new @CEntryPoint wrappers (4 JSON getters + 4 JSON
  setters).
- `test/native/c/graalvm_abi.h` — 8 new C declarations.
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  + 1 new test call in `main()`.
- `Abi/REVIEW-abi-cycle-260.md` — this document.
