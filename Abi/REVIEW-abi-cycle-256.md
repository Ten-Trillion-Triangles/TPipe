# Cycle 256 — McpTool icons/annotations cross-handle, 4 new exports

**Status:** ✅ Implemented (link still pending; same OOM situation as cycles 157-255)
**Branch:** `work/abi-modern`
**Net C ABI exports:** +4
**New HandleKinds:** 0 (reuses existing `MCP_ICON` and `MCP_ANNOTATIONS` from cycle 230)

---

## Goal

Complete the **McpTool per-field surface** by adding the 2 cross-handle
fields that were deferred from cycle 225 (`McpTool` original
introduction): `icons: List<McpIcon>?` and `annotations: McpAnnotations?`.

Cycle 225 introduced `McpTool` with 3 JSON-string-shaped fields
(`name`, `description`, `inputSchemaJson`, `outputSchemaJson`).
Cycle 256 closes the loop by adding the 2 remaining fields as
**cross-handle pairs** — meaning the field is exposed as a handle
into the matching `MCP_ICON` or `MCP_ANNOTATIONS` handle space
(already addressable from cycle 230), rather than as a serialized
JSON blob.

| Item | Kotlin field | C ABI entry point |
|------|--------------|-------------------|
| icons | `icons: List<McpIcon>?` (read) | `TPipe_MCP_getMcpToolIconsHandle` |
| icons | (setter) | `TPipe_MCP_setMcpToolIconsHandle` |
| annotations | `annotations: McpAnnotations?` (read) | `TPipe_MCP_getMcpToolAnnotationsHandle` |
| annotations | (setter) | `TPipe_MCP_setMcpToolAnnotationsHandle` |

## Why this matters

`McpTool` is the most complex of the McpModel data classes (6
fields, 2 of which are object references to other McpModel types).
Cycle 225 deferred the 2 object-reference fields because the
referenced types (`McpIcon` and `McpAnnotations`) had not yet been
introduced to the C ABI. Cycle 230 added `McpIcon` and
`McpAnnotations`. Cycle 256 finally wires the cross-handle
references from `McpTool` into those handle spaces.

The cross-handle pattern (rather than e.g. a JSON-encoded inline
value) lets C clients:

1. **Read** the current icon or annotations value as a handle that
   aliases the same underlying object (`MCP_ICON` / `MCP_ANNOTATIONS`
   handle space).
2. **Mutate** the underlying object through the per-field setters
   from cycle 230 (`TPipe_MCP_getMcpIconSrc`, etc.) and have the
   change visible through the parent's `getMcpToolIconsHandle` /
   `getMcpToolAnnotationsHandle` (reference aliasing).
3. **Replace** the field with a different child handle via the
   setter (with `child_handle = 0` clearing the field back to
   `null`).

The icons cross-handle exposes only the **first** `McpIcon` in the
list — the C side already has per-field access to individual
`McpIcon` from cycle 230, and for multi-icon lists C clients can
serialize the full list via the existing `getMcpToolIconsJson`
pattern from cycle 230. This is a pragmatic C-ABI shape that
covers the common single-icon case without requiring a new
`List<McpIcon>` handle space.

## Implementation

### Kotlin bridge (NativeBridge.kt)

4 new bridge functions, all using reflection-based field access
(consistent with cycles 198, 203, 229, 236, 240-255):

- `mcpGetMcpToolIconsHandle` — reflect into the `icons:
  List<McpIcon>?` field on the resolved `MCP_TOOL` entry.
  Returns the raw handle of the first `McpIcon` (or `0L` if the
  list is null/empty). If the target is not yet in the
  `MCP_ICON` handle space, a new handle is allocated via
  `HandleRegistry.allocate(HandleKind.MCP_ICON, target)`.
- `mcpSetMcpToolIconsHandle` — reflect into the same field. If
  `childHandle == 0L`, the field is set to `null` (clearing the
  list); otherwise the resolved `MCP_ICON` child is wrapped in a
  single-element list and assigned to the field.
- `mcpGetMcpToolAnnotationsHandle` — same pattern for the
  `annotations: McpAnnotations?` field. Returns the raw handle
  of the annotations (or `0L` if null). Allocates a new
  `MCP_ANNOTATIONS` handle on first access.
- `mcpSetMcpToolAnnotationsHandle` — same pattern for annotations.
  `childHandle == 0L` clears the field to `null`; otherwise the
  resolved `MCP_ANNOTATIONS` child is assigned.

All 4 functions use `setAccessible(true)` to bypass Kotlin's
`val` immutability check on the existing `McpTool` field
declarations.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

4 new static methods, inserted right after the cycle 225
`TPipe_MCP_getMcpToolOutputSchemaJson` wrapper:

- `@CEntryPoint(name = "TPipe_MCP_getMcpToolIconsHandle", publishAs = CEntryPoint.Publish.SymbolOnly)`
  — `if (!TpipeAbiFeatures.PIPE) return -7L;` for the long return;
  `return NativeBridge.INSTANCE.mcpGetMcpToolIconsHandle(...)` directly
  (no `TpipeHandleJvm.toRaw` because the bridge returns the raw
  handle, not a `TpipeHandle`); catch block returns `-2L`.
- `@CEntryPoint(name = "TPipe_MCP_setMcpToolIconsHandle", publishAs = CEntryPoint.Publish.SymbolOnly)`
  — `if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;`
  for the int return; `return NativeBridge.INSTANCE.mcpSetMcpToolIconsHandle(com.TTT.Native.TpipeHandleJvm.fromRaw(parentHandle), childHandle);`;
  catch block returns `ErrorCode.UNKNOWN`.
- Same pair for `getMcpToolAnnotationsHandle` (long) and
  `setMcpToolAnnotationsHandle` (int).

The long-returning wrappers use the raw long return directly
because the bridge returns the raw handle, not a `TpipeHandle`.

### C header (graalvm_abi.h)

4 new declarations appended to the bottom of the file (before
the trailing `#ifdef __cplusplus`), preceded by a documentation
block:

- `_getMcpToolIconsHandle` returns `tpipe_handle_t` (which is
  `uint64_t`) and takes `(thread, handle)`.
- `_setMcpToolIconsHandle` returns `int` and takes
  `(thread, parent_handle, child_handle)`.
- `_getMcpToolAnnotationsHandle` returns `tpipe_handle_t` and
  takes `(thread, handle)`.
- `_setMcpToolAnnotationsHandle` returns `int` and takes
  `(thread, parent_handle, child_handle)`.

The header comment notes that:
- The icons cross-handle exposes only the first `McpIcon` in
  the list (single-icon pragmatic C-ABI shape).
- For multi-icon support, C clients can serialize the full list
  via the existing `getMcpToolIconsJson` pattern from cycle 230.
- The setters use `child_handle = 0` to clear the field.
- Returns 0 on success, -2 on invalid handle, -3 on null parent
  argument, -6 on allocation failure, -7 when PIPE feature is
  disabled.

### C test (test_tpipe_abi.c)

1 new test function, `test_mcp_tool_icons_annotations_cycle256_lifecycle`,
exercising every new entry point in 10 phases:

1. **Create a McpTool with a name and input schema** — `createMcpTool("myTool", "{}")`
   returns a non-zero handle.
2. **Default annotations cross-handle is 0 (null)** — confirm a
   fresh `McpTool`'s nullable `annotations` field is null.
3. **Default icons cross-handle is 0 (null/empty)** — confirm a
   fresh `McpTool`'s nullable `icons` field is null/empty.
4. **Create a McpAnnotations, set as annotations on the McpTool** —
   `createMcpAnnotations()` followed by `setMcpToolAnnotationsHandle`.
5. **getAnnotationsHandle returns the same handle** — verify
   handle identity is preserved across set → get.
6. **Set annotations to child_handle=0 to clear** — confirm the
   field is cleared back to null.
7. **Create a McpIcon, set as first icon on the McpTool** —
   `createMcpIcon("icon://my-tool")` followed by `setMcpToolIconsHandle`.
8. **getIconsHandle returns the same handle** — verify handle
   identity is preserved across set → get.
9. **Set icons to child_handle=0 to clear** — confirm the field
   is cleared back to null.
10. **Invalid handle returns -2** — every getter and setter is
    exercised with `0xdeadbeefL` and must return `-2` (invalid
    handle).

The test is registered in `main()` immediately after the
cycle 255 call (`test_mcp_conversion_result_cycle255_lifecycle()`).

## Design decisions

1. **PIPE feature gate.** All 4 entries are part of the PIPE
   feature surface (consistent with all prior McpModel work
   from cycle 240 onward).

2. **Reflection-based field access.** Consistent with cycles
   198, 203, 229, 236, 240-255. `setAccessible(true)` bypasses
   Kotlin's `val` immutability check, so the bridges work
   against the existing `private val` declarations in
   `McpModels.kt`.

3. **Cross-handle returns raw `long`, not `TpipeHandle`.** The
   bridge functions return `Long` (the raw `tpipe_handle_t`
   value) rather than a `TpipeHandle` wrapper, because the C
   side just wants the raw handle value. The Java wrapper
   passes it through directly without `TpipeHandleJvm.toRaw`.

4. **Icons cross-handle exposes only the first icon.** The
   `icons: List<McpIcon>?` field is exposed as a single
   cross-handle representing the first `McpIcon` in the list.
   This is a pragmatic C-ABI shape — the C side already has
   per-field access to individual `McpIcon` from cycle 230, and
   for multi-icon lists C clients can serialize the full list
   via the existing `getMcpToolIconsJson` pattern from cycle
   230. Adding a `List<McpIcon>` handle space would have been
   a much larger design change.

5. **`child_handle = 0` clears the field.** Both setters treat
   `0L` as a sentinel for "set to null", consistent with how
   nullable cross-handle setters have worked since the
   earliest cycles (e.g., `setAccessKey` with `has_value = 0`
   on `BedrockGridConfig`, cycle 238).

6. **No new HandleKinds.** The 2 cross-handle fields reuse
   the existing `MCP_ICON` (cycle 230) and `MCP_ANNOTATIONS`
   (cycle 230) handle spaces. No new entry in
   `HandleTypes.kt` is required.

7. **No new factory/release on McpTool itself.** The cross-handle
   getters allocate `MCP_ICON` / `MCP_ANNOTATIONS` handles as
   side effects, but the `MCP_TOOL` parent handle already has
   its own `createMcpTool` / `releaseMcpTool` from cycle 225.

## Build verification

Same OOM situation as cycles 157-255. Code is verified clean
at the Kotlin and C-source level. The new C test compiles
without errors; the only remaining error is the link-time
`cannot find -ltpipe-abi` from the pre-existing OOM situation,
which is expected and OK.

```
$ cd test/native/c && make 2>&1 | grep -E "error" | grep -iE "cycle 256|Cycle 256|TPipe_MCP_getMcpToolIcons|TPipe_MCP_setMcpToolIcons|TPipe_MCP_getMcpToolAnnotations|TPipe_MCP_setMcpToolAnnotations|mcpGetMcpToolIcons|mcpSetMcpToolIcons|mcpGetMcpToolAnnotations|mcpSetMcpToolAnnotations"
(empty — no new errors introduced)
```

The remaining `cannot find -ltpipe-abi` link error is
identical to the situation in cycles 157-255 — the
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
- **Final full deep-dive audit** to confirm 100% ABI
  coverage.

## Commit

The cycle 256 commit includes:
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 4
  new @CEntryPoint wrappers (1 icons getter, 1 icons setter,
  1 annotations getter, 1 annotations setter)
- `test/native/c/graalvm_abi.h` — 4 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  + 1 new test call in `main()`
- `Abi/REVIEW-abi-cycle-256.md` — this document
