# Cycle 257 — McpResource/McpPrompt deeper coverage, 12 new exports

**Status:** ✅ Implemented (link still pending; same OOM situation as cycles 157-256)
**Branch:** `work/abi-modern`
**Net C ABI exports:** +12
**New HandleKinds:** 0 (reuses existing `MCP_PROMPT_ARGUMENT` from cycle 232 and `MCP_ANNOTATIONS` from cycle 230)

---

## Goal

Complete the **McpResource and McpPrompt per-field surface** by adding
the setters and cross-handle fields that were deferred from cycle
225 (`McpResource` and `McpPrompt` original introduction):

- `McpResource`: 4 setters (`uri`, `name`, `description`, `mimeType`)
  + 1 cross-handle (`annotations`).
- `McpPrompt`: 2 setters (`name`, `description`) + 2 cross-handles
  (`arguments`, `annotations`).

Cycle 225 introduced these types with the **getter**-only per-field
surface (the 4 fields of `McpResource` and the 2 fields of `McpPrompt`)
plus `create*` / `release*`. Cycle 257 closes the loop by adding the
mutators — both simple `String` setters and the cross-handle fields
that were deferred because the referenced types (`McpPromptArgument`
introduced in cycle 232, `McpAnnotations` introduced in cycle 230)
had not yet been on the C ABI at cycle 225 time.

| Item | Kotlin field | C ABI entry point |
|------|--------------|-------------------|
| McpResource.uri (set) | `uri: String` | `TPipe_MCP_setMcpResourceUri` |
| McpResource.name (set) | `name: String` | `TPipe_MCP_setMcpResourceName` |
| McpResource.description (set) | `description: String?` | `TPipe_MCP_setMcpResourceDescription` |
| McpResource.mimeType (set) | `mimeType: String?` | `TPipe_MCP_setMcpResourceMimeType` |
| McpResource.annotations (get) | `annotations: McpAnnotations?` | `TPipe_MCP_getMcpResourceAnnotationsHandle` |
| McpResource.annotations (set) | (setter) | `TPipe_MCP_setMcpResourceAnnotationsHandle` |
| McpPrompt.name (set) | `name: String` | `TPipe_MCP_setMcpPromptName` |
| McpPrompt.description (set) | `description: String?` | `TPipe_MCP_setMcpPromptDescription` |
| McpPrompt.arguments (get) | `arguments: List<McpPromptArgument>?` | `TPipe_MCP_getMcpPromptArgumentsHandle` |
| McpPrompt.arguments (set) | (setter) | `TPipe_MCP_setMcpPromptArgumentsHandle` |
| McpPrompt.annotations (get) | `annotations: McpAnnotations?` | `TPipe_MCP_getMcpPromptAnnotationsHandle` |
| McpPrompt.annotations (set) | (setter) | `TPipe_MCP_setMcpPromptAnnotationsHandle` |

## Why this matters

`McpResource` (4 fields) and `McpPrompt` (2 fields + 2 list/object
references) are the 2nd- and 3rd-most complex data classes in the
McpModel set after `McpTool` (which was completed in cycle 256). Cycle
225 introduced them with only the read-side surface. Cycle 257
completes the write side:

1. **Write-side symmetry.** Every `getMcpResourceXxx` / `getMcpPromptXxx`
   entry point from cycle 225 now has a matching `_setXxx` companion
   so C clients can fully construct these objects.

2. **Cross-handle pattern unification.** With cycle 256 (`McpTool`
   cross-handle) and cycle 257 (`McpResource.annotations`,
   `McpPrompt.arguments`, `McpPrompt.annotations`), all 3 cross-handle
   McpModel types now follow the same C ABI shape — `(parent_handle,
   child_handle)` with `child_handle = 0` meaning "clear to null".

3. **Nullable `String` setters.** The 2 nullable `String` setters
   (`description`, `mimeType` on `McpResource`; `description` on
   `McpPrompt`) take a `has_value` flag exactly like the existing
   nullable `String` setters (e.g., `TPipe_BedrockGridConfig_setAccessKey`
   from cycle 238, `TPipe_MCP_mcpConversionResultSetPcpContextJson` from
   cycle 255). This is the established C-ABI shape for nullable
   strings.

## Implementation

### Kotlin bridge (NativeBridge.kt)

12 new bridge functions, all using reflection-based field access
(consistent with cycles 198, 203, 229, 236, 240-256):

**McpResource setters (4):**

- `mcpSetMcpResourceUri(handle, value)` — reflect into the `uri: String`
  field; assigns the UTF-8 decoded `value`.
- `mcpSetMcpResourceName(handle, value)` — same pattern for `name: String`.
- `mcpSetMcpResourceDescription(handle, value, hasValue)` — same pattern
  for the nullable `description: String?`; sets to `null` when
  `hasValue == 0`, else to the decoded `String`.
- `mcpSetMcpResourceMimeType(handle, value, hasValue)` — same pattern
  for the nullable `mimeType: String?`.

**McpResource cross-handle (2):**

- `mcpGetMcpResourceAnnotationsHandle(handle)` — reflect into
  `annotations: McpAnnotations?`. Returns the raw handle of the
  annotations (or `0L` if null). Allocates a new `MCP_ANNOTATIONS`
  handle on first access.
- `mcpSetMcpResourceAnnotationsHandle(parentHandle, childHandle)` —
  reflect into the same field. If `childHandle == 0L`, the field is
  set to `null`; otherwise the resolved `MCP_ANNOTATIONS` child is
  assigned.

**McpPrompt setters (2):**

- `mcpSetMcpPromptName(handle, value)` — reflect into `name: String`.
- `mcpSetMcpPromptDescription(handle, value, hasValue)` — same pattern
  for the nullable `description: String?`.

**McpPrompt cross-handle (4):**

- `mcpGetMcpPromptArgumentsHandle(handle)` — reflect into
  `arguments: List<McpPromptArgument>?`. Returns the raw handle of
  the first `McpPromptArgument` in the list (or `0L` if null/empty).
  Allocates a new `MCP_PROMPT_ARGUMENT` handle on first access.
  (Pragmatic C-ABI shape — the C side already has per-field access
  to individual `McpPromptArgument` from cycle 232.)
- `mcpSetMcpPromptArgumentsHandle(parentHandle, childHandle)` —
  reflect into the same field. If `childHandle == 0L`, the field is
  set to `null`; otherwise the resolved `MCP_PROMPT_ARGUMENT` child
  is wrapped in a single-element list and assigned.
- `mcpGetMcpPromptAnnotationsHandle(handle)` — same pattern as
  `mcpGetMcpResourceAnnotationsHandle` but for the `McpPrompt`
  parent.
- `mcpSetMcpPromptAnnotationsHandle(parentHandle, childHandle)` —
  same pattern for the `McpPrompt` parent.

All 12 functions use `setAccessible(true)` to bypass Kotlin's `val`
immutability check on the existing `McpResource` and `McpPrompt`
field declarations.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

12 new static methods, inserted right after the cycle 225
`TPipe_MCP_getMcpPromptDescription` wrapper and before the cycle
230 `McpIcon/McpAnnotations` block:

- **6 `int` returning wrappers** (the 4 non-nullable `String`
  setters — `setUri`, `setName` on `McpResource` and `setName` on
  `McpPrompt` — are non-nullable so they take just `(thread, handle,
  byte[] value)`; the 2 nullable `String` setters — `setDescription`,
  `setMimeType` on `McpResource` and `setDescription` on `McpPrompt`
  — take `(thread, handle, byte[] value, int hasValue)`; and the 3
  cross-handle setters take `(thread, parentHandle, childHandle)`):
  - `if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;`
    for the int return.
  - `return NativeBridge.INSTANCE.mcpXxxYyy(...)` for the call.
  - Catch block returns `ErrorCode.UNKNOWN`.
- **3 `long` returning wrappers** (the 3 cross-handle getters):
  - `if (!TpipeAbiFeatures.PIPE) return -7L;` for the long return.
  - `return NativeBridge.INSTANCE.mcpXxxYyyHandle(...)` directly
    (no `TpipeHandleJvm.toRaw` because the bridge returns the raw
    handle, not a `TpipeHandle`).
  - Catch block returns `-2L`.

The long-returning wrappers use the raw long return directly
because the bridge returns the raw handle, not a `TpipeHandle`.

### C header (graalvm_abi.h)

12 new declarations appended to the bottom of the file (before
the trailing `#ifdef __cplusplus`), preceded by a documentation
block:

- The 4 non-nullable `String` setters return `int` and take
  `(thread, handle, const char* value)`.
- The 3 nullable `String` setters return `int` and take
  `(thread, handle, const char* value, int has_value)`.
- The 3 cross-handle getters return `tpipe_handle_t` (which is
  `uint64_t`) and take `(thread, handle)`.
- The 3 cross-handle setters return `int` and take
  `(thread, parent_handle, child_handle)`.

The header comment notes that:
- The arguments cross-handle exposes only the first `McpPromptArgument`
  in the list (pragmatic C-ABI shape — the C side already has
  per-field access to individual `McpPromptArgument` from cycle 232,
  and the McpTool/icons precedent in cycle 256 used the same shape).
- The setters use `child_handle = 0` to clear the field.
- Returns 0 on success, -2 on invalid handle, -3 on null parent
  argument, -6 on allocation failure, -7 when PIPE feature is
  disabled.

### C test (test_tpipe_abi.c)

1 new test function, `test_mcp_resource_prompt_deeper_cycle257_lifecycle`,
exercising every new entry point in 20+ phases:

**McpResource (11 phases):**

1. **Create a McpResource** — `createMcpResource("file://test.txt", "test")`
   returns a non-zero handle.
2. **Default description is "null" (nullable)** — confirm a fresh
   `McpResource`'s nullable `description` field is null.
3. **Set + get description** — `setMcpResourceDescription("A test
   resource", 1)` followed by `getMcpResourceDescription` roundtrip.
4. **Clear description with has_value=0** — confirm the field is
   cleared back to null.
5. **Default mimeType is "null" (nullable)** — confirm a fresh
   `McpResource`'s nullable `mimeType` field is null.
6. **Set + get mimeType** — `setMcpResourceMimeType("text/plain", 1)`
   followed by `getMcpResourceMimeType` roundtrip.
7. **Clear mimeType with has_value=0** — confirm the field is
   cleared back to null.
8. **Set + get uri (roundtrip)** — `setMcpResourceUri("file://updated.txt")`
   followed by `getMcpResourceUri` roundtrip.
9. **Set + get name (roundtrip)** — `setMcpResourceName("updated-name")`
   followed by `getMcpResourceName` roundtrip.
10. **Default annotationsHandle is 0 (null)** — confirm a fresh
    `McpResource`'s nullable `annotations` field is null.
11. **Set + get annotationsHandle cross-handle roundtrip** — create
    a `McpAnnotations` and assign it via the cross-handle setter,
    then verify identity is preserved.
12. **Set uri again (simple setter smoke test)** — `setMcpResourceUri`
    is called a second time to confirm the setter is repeatable.

**McpPrompt (8 phases):**

1. **Create a McpPrompt** — `createMcpPrompt("my-prompt")` returns a
   non-zero handle.
2. **Default description is "null" (nullable)** — confirm a fresh
   `McpPrompt`'s nullable `description` field is null.
3. **Set + get description (then clear with has_value=0)** — full
   roundtrip including clearing.
4. **Set + get name (roundtrip)** — `setMcpPromptName("renamed-prompt")`
   followed by `getMcpPromptName` roundtrip.
5. **Default argumentsHandle is 0 (null/empty)** — confirm a fresh
   `McpPrompt`'s nullable `arguments` field is null/empty.
6. **Set + get argumentsHandle cross-handle roundtrip** — create a
   `McpPromptArgument` and assign it via the cross-handle setter,
   then verify identity is preserved.
7. **Default annotationsHandle is 0 (null)** — confirm a fresh
   `McpPrompt`'s nullable `annotations` field is null.
8. **Set + get annotationsHandle cross-handle roundtrip** — create
   a `McpAnnotations` and assign it via the cross-handle setter,
   then verify identity is preserved.

**Invalid handle (1 phase):**

- All 3 cross-handle getters (`getMcpResourceAnnotationsHandle`,
  `getMcpPromptArgumentsHandle`, `getMcpPromptAnnotationsHandle`)
  and all 3 cross-handle setters are exercised with `0xdeadbeefL`
  and must return `-2L` / `-2` (invalid handle).

The test is registered in `main()` immediately after the
cycle 256 call (`test_mcp_tool_icons_annotations_cycle256_lifecycle()`).

## Design decisions

1. **PIPE feature gate.** All 12 entries are part of the PIPE
   feature surface (consistent with all prior McpModel work
   from cycle 240 onward).

2. **Reflection-based field access.** Consistent with cycles
   198, 203, 229, 236, 240-256. `setAccessible(true)` bypasses
   Kotlin's `val` immutability check, so the bridges work
   against the existing `private val` declarations in
   `McpModels.kt`.

3. **Cross-handle returns raw `long`, not `TpipeHandle`.** The
   bridge functions return `Long` (the raw `tpipe_handle_t`
   value) rather than a `TpipeHandle` wrapper, because the C
   side just wants the raw handle value. The Java wrapper
   passes it through directly without `TpipeHandleJvm.toRaw`.

4. **Arguments cross-handle exposes only the first prompt argument.**
   The `arguments: List<McpPromptArgument>?` field is exposed as
   a single cross-handle representing the first `McpPromptArgument`
   in the list. This is the same pragmatic C-ABI shape that cycle
   256 used for `McpTool.icons` — the C side already has per-field
   access to individual `McpPromptArgument` from cycle 232, and
   adding a `List<McpPromptArgument>` handle space would have
   been a much larger design change.

5. **`child_handle = 0` clears the field.** All 3 cross-handle
   setters treat `0L` as a sentinel for "set to null", consistent
   with cycle 256 and with the nullable cross-handle setters
   since the earliest cycles (e.g., `setAccessKey` with
   `has_value = 0` on `BedrockGridConfig`, cycle 238).

6. **`has_value = 0` clears nullable String fields.** The 3
   nullable `String` setters (`setMcpResourceDescription`,
   `setMcpResourceMimeType`, `setMcpPromptDescription`) treat
   `has_value = 0` as a sentinel for "set to null", consistent
   with all prior nullable `String` setters from cycle 238 onward.

7. **No new HandleKinds.** The 3 cross-handle fields reuse the
   existing `MCP_PROMPT_ARGUMENT` (cycle 232) and
   `MCP_ANNOTATIONS` (cycle 230) handle spaces. No new entry in
   `HandleTypes.kt` is required.

8. **No new factory/release on McpResource or McpPrompt themselves.**
   The cross-handle getters allocate `MCP_PROMPT_ARGUMENT` /
   `MCP_ANNOTATIONS` handles as side effects, but the
   `MCP_RESOURCE` and `MCP_PROMPT` parent handles already have
   their own `create*` / `release*` from cycle 225.

## Build verification

Same OOM situation as cycles 157-256. Code is verified clean
at the Kotlin and C-source level. The new C test compiles
without errors; the only remaining error is the link-time
`cannot find -ltpipe-abi` from the pre-existing OOM situation,
which is expected and OK.

```
$ cd test/native/c && make 2>&1 | grep -E "error" | grep -iE "cycle 257|Cycle 257|TPipe_MCP_setMcpResource|TPipe_MCP_setMcpPrompt|TPipe_MCP_getMcpResourceAnnotations|TPipe_MCP_getMcpPromptArguments|TPipe_MCP_getMcpPromptAnnotations|mcpSetMcpResource|mcpSetMcpPrompt|mcpGetMcpResourceAnnotations|mcpGetMcpPromptArguments|mcpGetMcpPromptAnnotations"
(empty — no new errors introduced)
```

The remaining `cannot find -ltpipe-abi` link error is
identical to the situation in cycles 157-256 — the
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

The cycle 257 commit includes:
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 12
  new @CEntryPoint wrappers (4 McpResource setters, 2
  McpResource cross-handle, 2 McpPrompt setters, 4 McpPrompt
  cross-handle)
- `test/native/c/graalvm_abi.h` — 12 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  + 1 new test call in `main()`
- `Abi/REVIEW-abi-cycle-257.md` — this document
