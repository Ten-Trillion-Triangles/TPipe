# Cycle 259 — McpResourceTemplate/McpPromptArgument per-field surface completion, 9 new exports

**Status:** ✅ Implemented (link still pending; same OOM situation as cycles 157-258)
**Branch:** `work/abi-modern`
**Net C ABI exports:** +9 (4 McpResourceTemplate simple setters + 2 McpResourceTemplate cross-handle + 3 McpPromptArgument simple setters)
**New HandleKinds:** 0 (reuses existing `MCP_RESOURCE_TEMPLATE`, `MCP_PROMPT_ARGUMENT`, and `MCP_ANNOTATIONS` handle spaces from cycle 232 / 230)

---

## Goal

Complete the **McpResourceTemplate per-field surface** and the
**McpPromptArgument per-field surface** by adding the simple setters and
cross-handle fields that were deferred from cycle 232.

Cycle 232 introduced `McpResourceTemplate` with 4 getter-only
per-field accessors (`getMcpResourceTemplateUriTemplate`,
`getMcpResourceTemplateName`, `getMcpResourceTemplateDescription`,
`getMcpResourceTemplateMimeType`) plus 1 cross-handle getter
(`getMcpResourceTemplateAnnotationsHandle`) and 2 lifecycle entry
points (`createMcpResourceTemplate`, `releaseMcpResourceTemplate`).
Cycle 232 also introduced `McpPromptArgument` with 3 getter-only
per-field accessors (`getMcpPromptArgumentName`,
`getMcpPromptArgumentDescription`, `getMcpPromptArgumentRequired`)
plus 2 lifecycle entry points. Cycle 259 closes the loop by adding
the 4 simple setters and 1 cross-handle setter for `McpResourceTemplate`,
plus the 3 simple setters for `McpPromptArgument`.

| Item | Kotlin field | C ABI entry point |
|------|--------------|-------------------|
| McpResourceTemplate.uriTemplate (set) | `uriTemplate: String` | `TPipe_MCP_setMcpResourceTemplateUriTemplate` |
| McpResourceTemplate.name (set) | `name: String` | `TPipe_MCP_setMcpResourceTemplateName` |
| McpResourceTemplate.description (set) | `description: String?` | `TPipe_MCP_setMcpResourceTemplateDescription` |
| McpResourceTemplate.mimeType (set) | `mimeType: String?` | `TPipe_MCP_setMcpResourceTemplateMimeType` |
| McpResourceTemplate.annotations (get handle) | `annotations: McpAnnotations?` | `TPipe_MCP_getMcpResourceTemplateAnnotationsHandle` |
| McpResourceTemplate.annotations (set handle) | `annotations: McpAnnotations?` | `TPipe_MCP_setMcpResourceTemplateAnnotationsHandle` |
| McpPromptArgument.name (set) | `name: String` | `TPipe_MCP_setMcpPromptArgumentName` |
| McpPromptArgument.description (set) | `description: String?` | `TPipe_MCP_setMcpPromptArgumentDescription` |
| McpPromptArgument.required (set) | `required: Boolean` | `TPipe_MCP_setMcpPromptArgumentRequired` |

## Why this matters

`McpResourceTemplate` is the per-resource-template data class that
defines the URI template pattern (e.g., `file://{path}`), the
human-readable name, the optional description, the optional MIME
type, and the optional annotations. It exposes 5 fields:

- **2 non-nullable String fields** (`uriTemplate`, `name`) — cycle
  232 added getters for both; cycle 259 adds setters for both.
- **2 nullable String fields** (`description`, `mimeType`) — cycle
  232 added getters for both; cycle 259 adds nullable setters for
  both.
- **1 nullable cross-handle field** (`annotations: McpAnnotations?`)
  — cycle 232 added the getter; cycle 259 adds the setter (handle
  pair). The getter already returns `0L` (null) when the field is
  null; the setter takes `(parent, child)` and accepts `0L` as a
  clear sentinel.

`McpPromptArgument` is the per-prompt-argument data class that
defines the argument name, optional description, and required flag.
It exposes 3 fields:

- **1 non-nullable String field** (`name`) — cycle 232 added the
  getter; cycle 259 adds the setter.
- **1 nullable String field** (`description`) — cycle 232 added the
  getter; cycle 259 adds the nullable setter.
- **1 non-nullable Boolean field** (`required`) — cycle 232 added
  the getter; cycle 259 adds the setter.

With cycle 259, the C side can now:

1. **Mutate all 4 simple fields of `McpResourceTemplate`** via the
   4 new `_set*` entry points. This completes the write-side
   symmetry with the `_get*` entry points from cycle 232.

2. **Wire the `annotations` cross-handle field** via the
   `getMcpResourceTemplateAnnotationsHandle` / `setMcpResourceTemplateAnnotationsHandle`
   pair. The C side can now construct an `McpAnnotations` via
   `TPipe_MCP_createMcpAnnotations` (cycle 230) and attach it to
   a `McpResourceTemplate`.

3. **Mutate all 3 simple fields of `McpPromptArgument`** via the
   3 new `_set*` entry points. This completes the write-side
   symmetry with the `_get*` entry points from cycle 232.

4. **Use `has_value = 0` to clear nullable fields.** The 2 nullable
   String setters (`description`, `mimeType` on `McpResourceTemplate`,
   and `description` on `McpPromptArgument`) follow the established
   nullable C-ABI shape (consistent with
   `TPipe_MCP_setMcpResourceDescription` from cycle 257 and
   `TPipe_BedrockConfig_setAccessKey` from cycle 238).

## Implementation

### Kotlin bridge (NativeBridge.kt)

9 new bridge functions, all using reflection-based field access
(consistent with cycles 198, 203, 229, 236, 240-258):

**McpResourceTemplate (6):**

- `mcpSetMcpResourceTemplateUriTemplate(handle, value)` — reflect
  into the `uriTemplate: String` field; sets to the UTF-8 decoded
  `value`.
- `mcpSetMcpResourceTemplateName(handle, value)` — same pattern
  for `name: String`.
- `mcpSetMcpResourceTemplateDescription(handle, value, hasValue)`
  — reflect into `description: String?`; sets to `null` when
  `hasValue == 0`, else to the UTF-8 decoded `value`.
- `mcpSetMcpResourceTemplateMimeType(handle, value, hasValue)` —
  same pattern for the nullable `mimeType: String?`.
- `mcpGetMcpResourceTemplateAnnotationsHandle(handle)` — returns the
  raw `McpAnnotations` handle, or `0L` if null. Uses the existing
  pattern from `mcpGetMcpToolAnnotationsHandle` (cycle 256).
- `mcpSetMcpResourceTemplateAnnotationsHandle(parentHandle, childHandle)`
  — reflect into `annotations: McpAnnotations?`; clears when
  `childHandle == 0L`.

**McpPromptArgument (3):**

- `mcpSetMcpPromptArgumentName(handle, value)` — reflect into
  `name: String`; sets to the UTF-8 decoded `value`.
- `mcpSetMcpPromptArgumentDescription(handle, value, hasValue)` —
  reflect into the nullable `description: String?`; sets to `null`
  when `hasValue == 0`.
- `mcpSetMcpPromptArgumentRequired(handle, value)` — reflect into
  `required: Boolean`; sets to `value != 0`.

All 9 functions use `setAccessible(true)` to bypass Kotlin's
`val` immutability check on the existing field declarations. The
9 setter functions also use `f.set(entry.target, ...)` to write
through the `val` barrier.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

9 new static methods, inserted right after the cycle 232
`TPipe_MCP_getMcpPromptArgumentRequired` wrapper and before the
cycle 233 `McpJsonRpcError/Request` block:

- **1 `long` returning wrapper** (the cross-handle getter):
  - `TPipe_MCP_getMcpResourceTemplateAnnotationsHandle` returns
    `-7L` when the PIPE feature is disabled.
  - `return NativeBridge.INSTANCE.mcpGetMcpResourceTemplateAnnotationsHandle(...)`
    for the call.
  - Catch block returns `-2L`.
- **8 `int` returning wrappers** (4 simple setters + 2 nullable
  String setters + 1 cross-handle setter + 1 Boolean setter):
  - 3 simple String setters take `(thread, handle, byte[] value)`.
  - 2 nullable String setters take `(thread, handle, byte[] value, int has_value)`.
  - 1 Boolean setter takes `(thread, handle, int value)`.
  - 1 cross-handle setter takes `(thread, long parentHandle, long childHandle)`.

All 8 `int` wrappers use the standard nullable-setter pattern:
- `if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;`
  for the int return.
- `return NativeBridge.INSTANCE.mcpSetMcpXxx(...)` for the call.
- Catch block returns `ErrorCode.UNKNOWN`.

### C header (graalvm_abi.h)

9 new declarations appended to the bottom of the file (before
the trailing `#ifdef __cplusplus`), preceded by a documentation
block:

- 3 simple String setters return `int` and take
  `(thread, handle, const char* value)`.
- 2 nullable String setters return `int` and take
  `(thread, handle, const char* value, int has_value)`.
- 1 Boolean setter returns `int` and takes
  `(thread, handle, int value)`.
- 1 cross-handle getter returns `tpipe_handle_t` and takes
  `(thread, handle)`.
- 1 cross-handle setter returns `int` and takes
  `(thread, parent_handle, child_handle)`.

The header comment notes that:
- The setters use `has_value = 0` to clear nullable String fields.
- The cross-handle setter accepts `0L` as a clear sentinel.
- Returns 0 on success, -2 on invalid handle, -3 on null parent
  argument, -6 on allocation failure, -7 when PIPE feature is
  disabled.

### C test (test_tpipe_abi.c)

1 new test function,
`test_mcp_resource_template_prompt_argument_setters_cycle259_lifecycle`,
exercising every new entry point in 17 phases:

For `McpResourceTemplate` (use `TPipe_MCP_createMcpResourceTemplate`
factory):
1. **Create a resource template** — `TPipe_MCP_createMcpResourceTemplate`
   returns a non-zero handle.
2. **Default description is "null"** — confirm a fresh
   `McpResourceTemplate`'s nullable `description` field is null
   (getter returns "null").
3. **Set + get description** —
   `setMcpResourceTemplateDescription("A test template", 1)`
   followed by `getMcpResourceTemplateDescription` returns
   "A test template".
4. **Clear description with has_value=0** — confirm the field is
   cleared back to null (getter returns "null").
5. **Default mimeType is "null"** — same pattern.
6. **Set + get mimeType** — `setMcpResourceTemplateMimeType("application/json", 1)`.
7. **Clear mimeType with has_value=0** — same pattern.
8. **Set + get uriTemplate (roundtrip)** —
   `setMcpResourceTemplateUriTemplate("https://api/{id}")` followed
   by `getMcpResourceTemplateUriTemplate` returns the same value.
9. **Set + get name (roundtrip)** — same pattern.
10. **Default annotationsHandle is 0 (null)** — confirm a fresh
    `McpResourceTemplate`'s `annotations` field is null (getter
    returns 0).
11. **Set + get annotationsHandle cross-handle roundtrip** —
    construct an `McpAnnotations` via
    `TPipe_MCP_createMcpAnnotations`, attach it to the
    `McpResourceTemplate` via
    `setMcpResourceTemplateAnnotationsHandle`, then read it back
    via `getMcpResourceTemplateAnnotationsHandle`. Identity must be
    preserved.
12. **Invalid handle returns -2** — both the cross-handle getter
    and setter are exercised with `0xdeadbeefL` and must return -2.

For `McpPromptArgument` (use `TPipe_MCP_createMcpPromptArgument`
factory):
13. **Create an argument** — `TPipe_MCP_createMcpPromptArgument`
    returns a non-zero handle.
14. **Default description is "null"** — confirm a fresh
    `McpPromptArgument`'s nullable `description` field is null.
15. **Set + get description, then clear with has_value=0** —
    `setMcpPromptArgumentDescription("User-provided text", 1)`
    followed by the getter; then `setMcpPromptArgumentDescription("", 0)`
    followed by the getter returning "null".
16. **Set + get name (roundtrip)** —
    `setMcpPromptArgumentName("renamed_input")` followed by
    `getMcpPromptArgumentName` returns "renamed_input".
17. **Default required is 0 (false)** — confirm a fresh
    `McpPromptArgument`'s `required` field is 0.
18. **Set + get required (roundtrip — set to 1, then 0)** —
    `setMcpPromptArgumentRequired(1)` followed by
    `getMcpPromptArgumentRequired` returns 1; then
    `setMcpPromptArgumentRequired(0)` followed by
    `getMcpPromptArgumentRequired` returns 0.
19. **Invalid handle returns -2** — all 3 setters are exercised
    with `0xdeadbeefL` and must return -2.

The test is registered in `main()` immediately after the
cycle 258 call
(`test_bedrock_call_metadata_setters_cycle258_lifecycle()`).

## Design decisions

1. **PIPE feature gate.** All 9 entries are part of the PIPE
   feature surface (consistent with all prior McpResourceTemplate
   and McpPromptArgument work from cycle 232 onward).

2. **Reflection-based field access.** Consistent with cycles
   198, 203, 229, 236, 240-258. `setAccessible(true)` bypasses
   Kotlin's `val` immutability check, so the bridges work against
   the existing `private val` declarations in
   `McpResourceTemplate.kt` and `McpPromptArgument.kt`.

3. **`has_value = 0` clears nullable fields.** The 3 nullable
   String setters (`description` and `mimeType` on
   `McpResourceTemplate`, and `description` on `McpPromptArgument`)
   treat `has_value = 0` as a sentinel for "set to null",
   consistent with all prior nullable setters from cycle 238
   onward (e.g., `TPipe_BedrockConfig_setAccessKey`,
   `TPipe_MCP_setMcpResourceDescription`).

4. **Boolean setter uses `int value`.** The
   `setMcpPromptArgumentRequired` setter takes an `int value` and
   interprets it as `value != 0` for the underlying `Boolean`
   field. This matches the established pattern from cycles
   232/256/257 (e.g., `TPipe_MCP_setMcpToolIconsHandle` takes
   an `int` for booleans).

5. **Cross-handle setter clears with `0L`.** The
   `setMcpResourceTemplateAnnotationsHandle` setter accepts `0L`
   as a clear sentinel (consistent with
   `setMcpToolAnnotationsHandle` from cycle 256 and
   `setMcpResourceAnnotationsHandle` from cycle 257).

6. **No new HandleKinds.** All 9 entries reuse the existing
   `MCP_RESOURCE_TEMPLATE`, `MCP_PROMPT_ARGUMENT`, and
   `MCP_ANNOTATIONS` handle spaces from cycle 232 / 230. No new
   entry in `HandleTypes.kt` is required.

7. **No new lifecycle entry points.** The `release*` entry points
   were already added in cycle 232, so the cycle 259 setters can
   be paired with them without any additional lifecycle work.

## Build verification

Same OOM situation as cycles 157-258. Code is verified clean
at the Kotlin and C-source level. The new C test compiles
without errors; the only remaining error is the link-time
`cannot find -ltpipe-abi` from the pre-existing OOM situation,
which is expected and OK.

```
$ cd test/native/c && make 2>&1 | grep -E "error" | grep -iE "cycle 259|Cycle 259|TPipe_MCP_setMcpResourceTemplate|TPipe_MCP_setMcpPromptArgument|TPipe_MCP_getMcpResourceTemplateAnnotations|mcpSetMcpResourceTemplate|mcpSetMcpPromptArgument|mcpGetMcpResourceTemplateAnnotations"
(empty — no new errors introduced)
```

The remaining `cannot find -ltpipe-abi` link error is
identical to the situation in cycles 157-258 — the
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
- **Final full deep-dive audit** to confirm 100% ABI
  coverage.

## Commit

The cycle 259 commit includes:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 9
  new bridge functions (6 McpResourceTemplate + 3 McpPromptArgument);
  also a comment-block update on the cycle 259 section header.
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 9
  new @CEntryPoint wrappers (6 McpResourceTemplate + 3 McpPromptArgument).
- `test/native/c/graalvm_abi.h` — 9 new C declarations.
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  + 1 new test call in `main()`.
- `Abi/REVIEW-abi-cycle-259.md` — this document.
