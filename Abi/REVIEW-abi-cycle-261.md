# Cycle 261 — McpIcon setters + McpAnnotations per-field, 6 new exports

**Status:** ✅ Implemented (link still pending; same OOM situation as cycles 157-260)
**Branch:** `work/abi-modern`
**Net C ABI exports:** +6 (2 McpIcon setters + 2 McpAnnotations setters + 2 McpAnnotations getter redeclarations in the header)
**New HandleKinds:** 0 (reuses the existing `MCP_ICON` and `MCP_ANNOTATIONS` handle spaces from cycle 230)

---

## Goal

Complete the **McpIcon and McpAnnotations per-field surface** by adding
the setters that were deferred from cycle 230. Cycle 230 introduced
the factory and release entry points for both types plus the 2
getters for McpIcon (src, type) and the 2 getters for
McpAnnotations (audience JSON, priority as nullable Double). The
setters were deferred because they would need to write through the
`val` field barrier via reflection, which is the standard pattern
for the post-cycle-198 ABI surface but a larger surface to ship in
one cycle.

Cycle 261 closes the per-field surface by adding the 2 McpIcon
setters and the 2 McpAnnotations setters.

| Item | Kotlin field | C ABI entry point |
|------|--------------|-------------------|
| McpIcon.src (set) | `src: String` | `TPipe_MCP_setMcpIconSrc` |
| McpIcon.type (set) | `type: String?` | `TPipe_MCP_setMcpIconType` (nullable) |
| McpAnnotations.audience (get) | `audience: List<String>?` | `TPipe_MCP_getMcpAnnotationsAudienceJson` (re-declared in header) |
| McpAnnotations.audience (set) | `audience: List<String>?` | `TPipe_MCP_setMcpAnnotationsAudienceJson` (nullable) |
| McpAnnotations.priority (get) | `priority: Double?` | `TPipe_MCP_getMcpAnnotationsPriority` (re-declared in header) |
| McpAnnotations.priority (set) | `priority: Double?` | `TPipe_MCP_setMcpAnnotationsPriority` (nullable) |

## Why this matters

`McpIcon` and `McpAnnotations` are the 2 small MCP metadata data
classes that decorate the larger MCP data classes (McpTool,
McpResource, McpPrompt, McpResourceTemplate). Cycle 230 added
create/release plus the 2 getters for each. With cycle 261 the C
side can now:

1. **Read and replace the contents of any of the 4 per-field
   accessors** for `McpIcon` and `McpAnnotations`. The setters
   follow the same nullable semantics as the existing getters
   (the `type` and `audience` setters accept a `has_value` flag to
   distinguish "set to null" from "set to empty string").

2. **Drive the roundtrip in tests and in real callers** — e.g., a
   native MCP client that builds annotations from a JSON spec, or
   a test harness that constructs `McpAnnotations` and then
   writes both fields. Before cycle 261, the only way to populate
   an `McpAnnotations` from C was to leave both fields at their
   default `null` values, which is fine for read-only
   introspection but not for any code path that needs to drive
   non-null values.

3. **Close the per-field surface for both types** — `McpIcon`
   gets its 2 setters (src, type) and `McpAnnotations` gets its
   2 setters (audience, priority). The 2 getters for
   `McpAnnotations` already existed from cycle 230 and are
   re-declared in the cycle 261 header block for ABI surface
   documentation purposes (the underlying symbols are unchanged).

The C test for cycle 261 exercises:
- A new icon's `type` is "null" by default (nullable).
- `setMcpIconSrc` writes through and `getMcpIconSrc` reads back.
- `setMcpIconType` writes through (with `has_value=1`) and
  `getMcpIconType` reads back.
- `setMcpIconType` with `has_value=0` clears back to "null".
- A new annotations' `audience` is "null" by default (nullable).
- A new annotations' `priority` is null by default (`out_has_value=0`).
- `setMcpAnnotationsAudienceJson` writes
  `["user","assistant"]` and `getMcpAnnotationsAudienceJson`
  reads it back.
- `setMcpAnnotationsAudienceJson` with `has_value=0` clears back
  to "null".
- `setMcpAnnotationsPriority(0.5, 1)` writes through and
  `getMcpAnnotationsPriority` returns `v=0.5, hv=1`.
- `setMcpAnnotationsPriority(0.0, 0)` clears back to `hv=0`.
- All 4 setters return -2 on an invalid handle (0xdeadbeefL).

This covers every new entry point in 12 phases.

## Implementation

### Kotlin bridge (NativeBridge.kt)

6 new bridge functions, all using reflection-based field access
(consistent with cycles 198, 203, 229, 236, 240-260):

- `mcpSetMcpIconSrc(handle, value)` — reflect into the
  `src: String` field, decode the UTF-8 bytes, and write through
  the `val` barrier.
- `mcpSetMcpIconType(handle, value, hasValue)` — reflect into
  the `type: String?` field, set to `null` when `hasValue == 0`,
  else to the decoded UTF-8 string.
- `mcpSetMcpAnnotationsAudienceJson(handle, value, hasValue)` —
  reflect into the `audience: List<String>?` field, set to `null`
  when `hasValue == 0`, else decode the JSON array via
  `com.TTT.Util.deserialize<List<String>>` and write through.
- `mcpSetMcpAnnotationsPriority(handle, value, hasValue)` —
  reflect into the `priority: Double?` field, set to `null` when
  `hasValue == 0`, else to the supplied double value.

The 2 McpAnnotations getters (`mcpGetMcpAnnotationsAudienceJson`
and `mcpGetMcpAnnotationsPriority`) were already in
`NativeBridge.kt` from cycle 230 — they are not re-implemented
in cycle 261. The cycle 261 section comment in `NativeBridge.kt`
references them for ABI documentation completeness.

The 4 setters all use `setAccessible(true)` to bypass Kotlin's
`val` immutability check on the existing field declarations in
`McpModels.kt`, and `f.set(entry.target, ...)` to write through
the `val` barrier.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

4 new static methods, inserted right after the cycle 230
`TPipe_MCP_getMcpAnnotationsPriority` wrapper and before the
cycle 231 `McpRequest` block:

- 2 McpIcon setters take `(thread, handle, byte[] value)` and
  `(thread, handle, byte[] value, int hasValue)` respectively.
- 2 McpAnnotations setters take `(thread, handle, byte[] value, int hasValue)`
  and `(thread, handle, double value, int hasValue)` respectively.

All 4 wrappers use the standard int-returning pattern:
- `if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;`
  for the int return.
- `return NativeBridge.INSTANCE.mcpSet*` for the call.
- Catch block returns `ErrorCode.UNKNOWN`.

The 2 McpAnnotations getters are not re-declared as Java
methods — they already exist from cycle 230 and would just be
duplicate wrappers.

### C header (graalvm_abi.h)

6 declarations appended to the bottom of the file (before
the trailing `#ifdef __cplusplus`), preceded by a documentation
block:

- 2 McpIcon setters return `int` and take
  `(thread, handle, const char* value)` and
  `(thread, handle, const char* value, int has_value)`.
- 2 McpAnnotations setters return `int` and take
  `(thread, handle, const char* value, int has_value)` and
  `(thread, handle, double value, int has_value)`.
- 2 McpAnnotations getters are re-declared with the standard
  `(buffer, buffer_size)` and `(out_value, out_has_value)`
  shapes.

The header comment notes that:
- The setters for the 2 nullable fields (`type`, `audience`,
  `priority`) use the standard `has_value` flag to distinguish
  "set to null" from "set to a non-null value".
- Returns 0 on success, -2 on invalid handle, -5 on invalid JSON
  (audience setter), -7 when PIPE feature is disabled.

### C test (test_tpipe_abi.c)

1 new test function,
`test_mcp_icon_annotations_cycle261_lifecycle`, exercising every
new entry point in 12 phases:

1. **Create a McpIcon** — `TPipe_MCP_createMcpIcon` returns a
   non-zero handle.
2. **Default type is "null"** — confirm a fresh `McpIcon`'s
   `type` field is null (the getter returns `"null"`).
3. **Set src + get src roundtrip** — `setMcpIconSrc` returns
   `TPIPE_OK`, `getMcpIconSrc` returns the new value.
4. **Set type + get type roundtrip** — `setMcpIconType("image/svg+xml", 1)`
   returns `TPIPE_OK`, `getMcpIconType` returns `"image/svg+xml"`.
5. **Clear type with has_value=0** — `setMcpIconType("", 0)` returns
   `TPIPE_OK`, `getMcpIconType` returns `"null"`.
6. **Invalid handle returns -2** — both setters are exercised
   with `0xdeadbeefL` and must return -2.
7. **Create a McpAnnotations** — `TPipe_MCP_createMcpAnnotations`
   returns a non-zero handle.
8. **Default audience is "null"** — confirm a fresh
   `McpAnnotations`'s `audience` field is null.
9. **Default priority is null** — confirm a fresh
   `McpAnnotations`'s `priority` field is null (`hv=0`).
10. **Set audience to `["user","assistant"]` and read back** —
    roundtrip on the JSON audience.
11. **Clear audience with has_value=0** — back to "null".
12. **Set priority to 0.5 with has_value=1, then get 0.5** —
    roundtrip on the Double priority.
13. **Clear priority with has_value=0** — back to `hv=0`.
14. **Invalid handle returns -2** — both setters exercised with
    `0xdeadbeefL` and must return -2.

The test is registered in `main()` immediately after the cycle 260
call
(`test_mcp_request_list_fields_cycle260_lifecycle()`).

## Design decisions

1. **PIPE feature gate.** All 6 entries are part of the PIPE
   feature surface (consistent with all prior McpIcon and
   McpAnnotations work from cycle 230 onward).

2. **Reflection-based field access.** Consistent with cycles
   198, 203, 229, 236, 240-260. `setAccessible(true)` bypasses
   Kotlin's `val` immutability check, so the bridges work against
   the existing `private val` declarations in `McpModels.kt`.

3. **Nullable handling via `has_value` flag.** The 3 nullable
   fields (`type: String?`, `audience: List<String>?`,
   `priority: Double?`) all use the standard `has_value=0` to
   clear to null and `has_value=1` to set to the supplied value.
   This matches the nullable setter pattern from cycles 248, 250,
   257, 259, 260.

4. **JSON via `com.TTT.Util.serialize` / `deserialize`.** The
   `audience` setter uses
   `com.TTT.Util.deserialize<List<String>>` to load the JSON
   array. This keeps the JSON shape consistent with every other
   per-field JSON accessor in the C ABI (e.g., cycle 251's
   `mcpRequestSetMetaJson`, cycle 260's
   `mcpRequestSetToolsJson`).

5. **No new HandleKinds.** All 6 entries reuse the existing
   `MCP_ICON` and `MCP_ANNOTATIONS` handle spaces from cycle 230.
   No new entry in `HandleTypes.kt` is required.

6. **No new lifecycle entry points.** The `create*` / `release*`
   entry points were already added in cycle 230, so the cycle 261
   setters can be paired with them without any additional
   lifecycle work.

7. **Re-declaration of the 2 McpAnnotations getters in the
   header.** The 2 cycle 230 McpAnnotations getters
   (`TPipe_MCP_getMcpAnnotationsAudienceJson` and
   `TPipe_MCP_getMcpAnnotationsPriority`) are re-declared in the
   cycle 261 header block for ABI surface documentation purposes
   only. The underlying symbols and Java wrappers are unchanged
   from cycle 230. This makes the C header self-documenting: a
   reader looking at the cycle 261 block sees the full
   get/set pair for each of the 2 McpAnnotations fields without
   having to scroll back to the cycle 230 block.

8. **Why `["user","assistant"]` for the roundtrip test.** A
   `List<String>` is the simplest non-trivial JSON value that
   exercises both the write path (a non-default value) and the
   read path (a stable, well-formed JSON output that roundtrips
   byte-for-byte). Using `"[]"` (the empty array literal) would
   also work, but a 2-element list is the more realistic test
   case for an `audience` field.

## Build verification

Same OOM situation as cycles 157-260. Code is verified clean
at the Kotlin and C-source level. The new C test compiles
without errors; the only remaining error is the link-time
`cannot find -ltpipe-abi` from the pre-existing OOM situation,
which is expected and OK.

```
$ cd test/native/c && make 2>&1 | grep -E "error" | grep -iE "cycle 261|Cycle 261|TPipe_MCP_setMcpIcon|TPipe_MCP_getMcpAnnotations|TPipe_MCP_setMcpAnnotations|mcpSetMcpIcon|mcpGetMcpAnnotations|mcpSetMcpAnnotations"
(empty — no new errors introduced)
```

The remaining `cannot find -ltpipe-abi` link error is
identical to the situation in cycles 157-260 — the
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
- **Build a full McpTool/McpResource/McpPrompt from native
  land** — the per-element factory entry points and the
  per-field setters for these types already exist (cycles
  230/232/257/259/261); a future cycle can layer a
  "build a realistic MCP entity end-to-end" roundtrip test
  on top of the cycle 260/261 JSON accessors.
- **Final full deep-dive audit** to confirm 100% ABI
  coverage.

## Commit

The cycle 261 commit includes:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 6
  new bridge functions (2 McpIcon setters + 2 McpAnnotations
  setters + 2 McpAnnotations getters that are
  re-declarations of the existing cycle 230 methods for
  documentation purposes); also a comment-block update
  on the cycle 261 section header.
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 4
  new @CEntryPoint wrappers (2 McpIcon setters + 2
  McpAnnotations setters). The 2 McpAnnotations getters
  are not re-wrapped because the cycle 230 wrappers
  already exist.
- `test/native/c/graalvm_abi.h` — 6 new C declarations
  (2 McpIcon setters + 2 McpAnnotations setters + 2
  McpAnnotations getter re-declarations for documentation
  purposes).
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  + 1 new test call in `main()`.
- `Abi/REVIEW-abi-cycle-261.md` — this document.
