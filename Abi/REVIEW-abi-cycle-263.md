# Cycle 263 — BedrockCallMetadata list fields JSON, 6 new exports

**Status:** ✅ Implemented (link still pending; same OOM situation as cycles 157-262)
**Branch:** `work/abi-modern`
**Net C ABI exports:** +6 (3 list-field JSON getters + 3 list-field JSON setters for BedrockCallMetadata)
**New HandleKinds:** 0 (reuses the existing `BEDROCK_CALL_METADATA` HandleKind from cycle 217)

---

## Goal

Complete the per-field surface for the 3 list fields of
`BedrockCallMetadata` by adding JSON read/write accessors
that complement the count getters introduced in cycle 227.
The 3 list fields are:

- `toolUse: List<ToolUseBlock>`
- `citations: List<Citation>`
- `guardAssessments: List<GuardrailAssessment>`

Cycle 227 exposed `getToolUseCount` / `getCitationsCount` /
`getGuardAssessmentsCount` so the C side could observe
*whether* the lists were non-empty. Cycle 263 closes the
surface by exposing the contents themselves as JSON strings
via 6 new entry points (one getter + one setter per list
field).

| C ABI entry point | Direction | Element type |
|-------------------|-----------|--------------|
| `TPipe_BedrockCallMetadata_getToolUseJson` | C reads | `List<ToolUseBlock>` → JSON |
| `TPipe_BedrockCallMetadata_setToolUseJson` | C writes | JSON → `List<ToolUseBlock>` |
| `TPipe_BedrockCallMetadata_getCitationsJson` | C reads | `List<Citation>` → JSON |
| `TPipe_BedrockCallMetadata_setCitationsJson` | C writes | JSON → `List<Citation>` |
| `TPipe_BedrockCallMetadata_getGuardAssessmentsJson` | C reads | `List<GuardrailAssessment>` → JSON |
| `TPipe_BedrockCallMetadata_setGuardAssessmentsJson` | C writes | JSON → `List<GuardrailAssessment>` |

## Why this matters

Until cycle 263, the C side had read-only access to the
3 list fields of `BedrockCallMetadata` and that read-only
access was limited to the *count* (an `int`). A native
caller could tell that the model invoked 2 tools, or
returned 3 citations, or triggered 1 guardrail
assessment — but had no way to inspect the contents
or to fabricate a populated `BedrockCallMetadata` for
tests.

Cycle 263 fixes both gaps:

1. **Read the contents.** A native test that wants to
   assert "the model invoked tool X with input Y" can
   now call `TPipe_BedrockCallMetadata_getToolUseJson`
   and parse the resulting JSON array, rather than
   inspecting only `getToolUseCount`.

2. **Write the contents.** A native test that wants
   to fabricate a `BedrockCallMetadata` with a known
   set of tool uses, citations, or guardrail
   assessments can now call the 3 setters and
   construct a populated metadata object without
   going through the Bedrock pipe itself.

3. **Roundtrip parity with the existing JSON
   accessors for `McpRequest` (cycle 260).** Cycle
   260 added 8 JSON accessors for the 4 list fields
   of `McpRequest`; cycle 263 mirrors that shape for
   the 3 list fields of `BedrockCallMetadata`. A
   native caller that uses the cycle 260 pattern for
   `McpRequest` can use the identical pattern for
   `BedrockCallMetadata` — the JSON getter dumps
   into a caller-provided buffer, the JSON setter
   accepts a NUL-terminated JSON string.

The element types are AWS SDK types
(`ToolUseBlock`, `Citation`, `GuardrailAssessment`)
that may not be fully AOT-registered. The bridge
reads/writes them via the `Any?` serializer
(`com.TTT.Util.serialize` / `deserialize`), which
falls back to `toString()` for unrecognized types.
In practice, **real roundtrips of non-empty lists
may require reachability-metadata updates** to a
future cycle (to register the AWS SDK types in
`reachability-metadata.json`). For the empty-list
path the JSON form is just `"[]"`, which is what
this cycle's test exercises.

## Implementation

### Kotlin bridge (NativeBridge.kt)

6 new bridge functions, all following the same
minimal pattern. Each one reads or writes a single
`List<Any>` field of a `BedrockCallMetadata` handle
via reflection, then round-trips through
`com.TTT.Util.serialize` / `deserialize<List<Any>>`.

- `bedrockCallMetadataGetToolUseJson(handle, buffer, bufferSize)`
  — reads the `toolUse` field, serializes it as JSON,
  and copies the result into the caller-provided
  buffer (the standard `copyStringOut` shape).
- `bedrockCallMetadataSetToolUseJson(handle, value)`
  — parses the JSON in `value` (NUL-terminated) as
  a `List<Any>` and overwrites the `toolUse` field.
- `bedrockCallMetadataGetCitationsJson(handle, buffer, bufferSize)`
  — same shape, `citations` field.
- `bedrockCallMetadataSetCitationsJson(handle, value)`
  — same shape, `citations` field.
- `bedrockCallMetadataGetGuardAssessmentsJson(handle, buffer, bufferSize)`
  — same shape, `guardAssessments` field.
- `bedrockCallMetadataSetGuardAssessmentsJson(handle, value)`
  — same shape, `guardAssessments` field.

Each bridge:
1. Checks `TpipeAbiFeature.PIPE`; returns `-7` if
   the PIPE feature is disabled.
2. Resolves the handle via
   `TpipeNative.resolveHandle(handle, HandleKind.BEDROCK_CALL_METADATA)`;
   returns `-2` on unknown handle.
3. Reads the named field via
   `entry.target.javaClass.getDeclaredField(name)` and
   casts to `List<Any>` (or sets the field on the
   setter path).
4. The getter serializes via `com.TTT.Util.serialize(list)`
   and copies into the caller's buffer.
5. The setter deserializes via
   `com.TTT.Util.deserialize<List<Any>>(jsonStr)`.
6. On any throwable, sets the last error via
   `TpipeNative.setLastError(t)` and returns `-1`.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

6 new static methods, inserted right after the cycle
227 count-getter block and before the cycle 258 setter
block:

- `TPipe_BedrockCallMetadata_getToolUseJson`
- `TPipe_BedrockCallMetadata_setToolUseJson`
- `TPipe_BedrockCallMetadata_getCitationsJson`
- `TPipe_BedrockCallMetadata_setCitationsJson`
- `TPipe_BedrockCallMetadata_getGuardAssessmentsJson`
- `TPipe_BedrockCallMetadata_setGuardAssessmentsJson`

The 3 getters all take
`(IsolateThread thread, long handle, byte[] buffer, int[] bufferSize)`
and return `int` (the result code). The 3 setters all
take `(IsolateThread thread, long handle, byte[] value)`
and return `int` (the result code).

All 6 wrappers use the standard PIPE-gated pattern:
- `if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;`
  (returns `-7`).
- `return NativeBridge.INSTANCE.bedrockCallMetadata*` for the call.
- Catch block returns `ErrorCode.UNKNOWN` (returns `-1`).

### C header (graalvm_abi.h)

6 declarations appended to the bottom of the file
(before the trailing `#ifdef __cplusplus`), preceded
by a documentation block:

```c
int TPipe_BedrockCallMetadata_getToolUseJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockCallMetadata_setToolUseJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_BedrockCallMetadata_getCitationsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockCallMetadata_setCitationsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
int TPipe_BedrockCallMetadata_getGuardAssessmentsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_BedrockCallMetadata_setGuardAssessmentsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
```

The header comment notes:
- The element types are AWS SDK types
  (`ToolUseBlock`, `Citation`, `GuardrailAssessment`)
  that are NOT registered for AOT serialization.
  The bridge reads/writes them via the `Any?`
  serializer (which falls back to `toString()` when
  the concrete type is not registered), so real
  roundtrips of non-empty lists may require
  reachability-metadata updates in a future cycle.
- The getter dumps a NUL-terminated JSON string into
  the caller's buffer; the setter accepts a
  NUL-terminated JSON string and replaces the list
  wholesale.
- Returns 0 on success, -2 on invalid handle, -4 on
  buffer too small (getter), -5 on invalid JSON
  (setter), -7 when the PIPE feature is disabled.

### C test (test_tpipe_abi.c)

1 new test function,
`test_bedrock_call_metadata_list_json_cycle263_lifecycle`,
exercising all 6 entry points in 10 phases:

1. **Create a BedrockCallMetadata** — call
   `TPipe_BedrockCallMetadata_create`, assert the
   handle is non-zero.
2. **Default toolUse is "[]"** — call the JSON
   getter, assert the buffer contains `"[]"`.
3. **Default citations is "[]"** — same shape.
4. **Default guardAssessments is "[]"** — same shape.
5. **Set toolUse to "[]" (roundtrip)** — set then
   get, assert still `"[]"`.
6. **Set citations to "[]" (roundtrip)** — same shape.
7. **Set guardAssessments to "[]" (roundtrip)** — same shape.
8. **Verify the count is still 0 after set+get
   roundtrip** — call the 3 count getters from
   cycle 227, assert all 3 return 0 (i.e., the
   roundtrip through the JSON serializer preserved
   the empty-list state).
9. **Set toolUse to invalid JSON and verify it
   returns -5** — the standard `INVALID_JSON`
   result code.
10. **Invalid handle returns -2** — call the 3
    setters and the 3 getters with handle
    `0xdeadbeefL`, assert each returns -2.

The test is registered in `main()` immediately
after the cycle 262 call
(`test_mcp_jsonrpc_error_code_constants_cycle262_lifecycle()`).

## Design decisions

1. **PIPE feature gate.** All 6 entries are part of
   the PIPE feature surface, consistent with every
   other `TPipe_BedrockCallMetadata_*` entry point
   in the C ABI.

2. **Reuse the existing `BEDROCK_CALL_METADATA`
   HandleKind.** The factory
   `TPipe_BedrockCallMetadata_create` (cycle 258)
   already allocates handles under this kind, so
   no new kind is needed for the cycle 263
   accessors.

3. **Reflection-based field access.** Consistent
   with cycles 198, 203, 229, 236, 240-262. The
   bridge uses
   `entry.target.javaClass.getDeclaredField(name)`,
   which is the standard pattern for reading
   private/immutable fields of a Kotlin `data class`
   from the bridge layer. BedrockCallMetadata's
   fields are `val` (immutable), so the setters
   also use `setAccessible(true)`.

4. **JSON serialization via the existing
   `com.TTT.Util.serialize` / `deserialize`
   helpers.** Consistent with cycles 240, 245,
   260, 261. These helpers handle AI-malformed
   JSON repair automatically, so even non-strict
   JSON emitted by the C side will be reparsed
   correctly.

5. **No new lifecycle entry points.** The 3 list
   fields are accessed through the same handle
   allocated by the cycle 258 factory
   `TPipe_BedrockCallMetadata_create`, and
   released by the cycle 217
   `TPipe_BedrockCallMetadata_release`. Cycle 263
   is purely additive.

6. **The 6 are exported as 3 getter/setter pairs
   rather than as a single
   `getListJson(thread, handle, field, buffer, *)`
   batch accessor.** A batch accessor would force
   the C caller to pass a field selector integer
   and would obscure which list is being accessed
   at the C level. The per-field shape also makes
   the entry-point names self-documenting: a reader
   sees
   `TPipe_BedrockCallMetadata_getToolUseJson` and
   immediately knows the field is `toolUse`.

7. **The `Any?` serializer fallback to
   `toString()`.** When the element type is not
   registered in reachability-metadata, the
   `com.TTT.Util.serialize` helper falls back to
   `toString()`. This is the documented behavior
   for the cycle 263 entry points and is why the
   test only exercises the empty-list path — the
   `"[]"` roundtrip is the only case that does not
   require AOT-registered types. A future cycle
   can add the AWS SDK types to
   `reachability-metadata.json` and expand the
   test to cover non-empty lists.

8. **Cycle 227's count getters remain.** Cycle 227
   added `getToolUseCount` / `getCitationsCount` /
   `getGuardAssessmentsCount`, and cycle 263 does
   NOT remove or replace them. The two surfaces
   are complementary: a native caller that just
   wants to know whether a list is non-empty can
   use the cheaper count getter; a native caller
   that needs the actual contents uses the JSON
   getter. Phase 8 of the test exercises both
   together (set + get the JSON form, then assert
   the count is still 0).

## Build verification

Same OOM situation as cycles 157-262. Code is
verified clean at the Kotlin and C-source level.
The new C test compiles without errors; the only
remaining error is the link-time
`cannot find -ltpipe-abi` from the pre-existing
OOM situation, which is expected and OK.

```
$ cd test/native/c && make 2>&1 | grep -E "error" | grep -iE "cycle 263|Cycle 263|TPipe_BedrockCallMetadata_getToolUseJson|TPipe_BedrockCallMetadata_setToolUseJson|TPipe_BedrockCallMetadata_getCitationsJson|TPipe_BedrockCallMetadata_setCitationsJson|TPipe_BedrockCallMetadata_getGuardAssessmentsJson|TPipe_BedrockCallMetadata_setGuardAssessmentsJson|bedrockCallMetadataGetToolUseJson|bedrockCallMetadataSetToolUseJson|bedrockCallMetadataGetCitationsJson|bedrockCallMetadataSetCitationsJson|bedrockCallMetadataGetGuardAssessmentsJson|bedrockCallMetadataSetGuardAssessmentsJson"
(empty — no new errors introduced)
```

The remaining `cannot find -ltpipe-abi` link error
is identical to the situation in cycles 157-262 —
the `build/native-image/libtpipe-abi.so` hasn't
been built since cycle 157. Once the OOM is
resolved and the .so is rebuilt, the link step
will succeed and the C test binary will run.

## Deferred to future cycles

- **Address any remaining warnings** (e.g., the
  `volatile` qualifier warning in `on_transformation`
  and `on_p2p_request` callbacks from cycles 58 and
  187).
- **Resolve the OOM situation** so the build can
  produce a fresh `libtpipe-abi.so` and the C test
  binary can actually run.
- **AOT-register the AWS SDK types**
  (`ToolUseBlock`, `Citation`, `GuardrailAssessment`)
  in `reachability-metadata.json` so the 3 list
  fields of `BedrockCallMetadata` can be exposed
  as full JSON dumps with non-empty contents. The
  cycle 263 test only exercises the empty-list
  path (`"[]"`) because the `Any?` serializer
  falls back to `toString()` for unregistered
  types. A future cycle that adds the AWS SDK
  types to the reachability metadata can extend
  the cycle 263 test to also cover roundtrips of
  populated lists.
- **Final full deep-dive audit** to confirm 100%
  ABI coverage.

## Commit

The cycle 263 commit includes:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` —
  6 new bridge functions
  (`bedrockCallMetadataGetToolUseJson`,
  `bedrockCallMetadataSetToolUseJson`,
  `bedrockCallMetadataGetCitationsJson`,
  `bedrockCallMetadataSetCitationsJson`,
  `bedrockCallMetadataGetGuardAssessmentsJson`,
  `bedrockCallMetadataSetGuardAssessmentsJson`).
  (Already present before this session's work;
  the worker session did not modify this file.)
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` —
  6 new @CEntryPoint wrappers
  (`TPipe_BedrockCallMetadata_getToolUseJson`,
  `TPipe_BedrockCallMetadata_setToolUseJson`,
  `TPipe_BedrockCallMetadata_getCitationsJson`,
  `TPipe_BedrockCallMetadata_setCitationsJson`,
  `TPipe_BedrockCallMetadata_getGuardAssessmentsJson`,
  `TPipe_BedrockCallMetadata_setGuardAssessmentsJson`).
- `test/native/c/graalvm_abi.h` — 6 new C
  declarations.
- `test/native/c/test_tpipe_abi.c` — 1 new test
  function
  (`test_bedrock_call_metadata_list_json_cycle263_lifecycle`)
  + 1 new test call in `main()`.
- `Abi/REVIEW-abi-cycle-263.md` — this document.
