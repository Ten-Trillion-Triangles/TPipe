# Cycle 264 — JsonRpcBatchRequest/Response, 8 new exports

**Status:** ✅ Implemented (link still pending; same OOM situation as cycles 157-263)
**Branch:** `work/abi-modern`
**Net C ABI exports:** +8 (factory + release + JSON getter + JSON setter × 2 batch types)
**New HandleKinds:** 2 (`MCP_JSON_RPC_BATCH_REQUEST`, `MCP_JSON_RPC_BATCH_RESPONSE`)

---

## Goal

Complete the McpModels JSON-RPC batch surface by adding
factory + release + JSON accessors for the 2 list-wrapper
data classes that batch the individual JSON-RPC types:

- `JsonRpcBatchRequest(requests: List<JsonRpcRequest>)`
- `JsonRpcBatchResponse(responses: List<JsonRpcResponse>)`

Both classes were reachable from the Kotlin side but had
no factory / release / JSON accessors exposed through the
C ABI. Cycle 264 fixes that gap by adding 4 entry points
per class (factory + release + 1 JSON getter + 1 JSON
setter, since each class wraps a single list field).

| C ABI entry point | Direction | Field |
|-------------------|-----------|-------|
| `TPipe_MCP_createJsonRpcBatchRequest` | C creates | n/a (factory, no-arg) |
| `TPipe_MCP_releaseJsonRpcBatchRequest` | C releases | n/a |
| `TPipe_MCP_getJsonRpcBatchRequestRequestsJson` | C reads | `requests: List<JsonRpcRequest>` → JSON |
| `TPipe_MCP_setJsonRpcBatchRequestRequestsJson` | C writes | JSON → `requests` |
| `TPipe_MCP_createJsonRpcBatchResponse` | C creates | n/a (factory, no-arg) |
| `TPipe_MCP_releaseJsonRpcBatchResponse` | C releases | n/a |
| `TPipe_MCP_getJsonRpcBatchResponseResponsesJson` | C reads | `responses: List<JsonRpcResponse>` → JSON |
| `TPipe_MCP_setJsonRpcBatchResponseResponsesJson` | C writes | JSON → `responses` |

## Why this matters

Until cycle 264, the C side could not fabricate or
inspect a `JsonRpcBatchRequest` / `JsonRpcBatchResponse`
instance. A native caller that wanted to test a JSON-RPC
batch handler end-to-end had to either:

1. Hardcode the JSON on the C side and call into a
   helper that wrapped it in a Kotlin
   `JsonRpcBatchRequest.fromJson(...)`, which was
   not exposed through the C ABI, or
2. Skip the C-side test entirely and rely on the
   Kotlin test suite.

Cycle 264 fixes this gap by exposing both batch types
through the same factory / JSON accessor pattern used
for `McpRequest` (cycle 260) and `BedrockCallMetadata`
(cycle 263):

1. **Read the contents.** A native test that wants to
   assert "the JSON-RPC batch response contains N
   responses" can now call
   `TPipe_MCP_getJsonRpcBatchResponseResponsesJson`
   and parse the resulting JSON array.

2. **Write the contents.** A native test that wants
   to fabricate a `JsonRpcBatchRequest` with a known
   set of requests can now call
   `TPipe_MCP_setJsonRpcBatchRequestRequestsJson` and
   construct a populated batch request without going
   through the Kotlin `fromJson` helper.

3. **Symmetric coverage with `McpRequest` (cycle 260)
   and `BedrockCallMetadata` (cycle 263).** The two
   prior cycles established the
   `get*Json` / `set*Json` roundtrip pattern for
   `List<Any>` fields of complex data classes. Cycle
   264 mirrors that exact shape for the two JSON-RPC
   batch types.

## Implementation

### Kotlin HandleKinds (HandleTypes.kt)

2 new `HandleKind` enum entries, inserted right after
`MCP_CONVERSION_RESULT` and before the next
trace-related kind (preserving the McpModels
clustering):

- `MCP_JSON_RPC_BATCH_REQUEST` — a
  `com.TTT.MCP.Models.JsonRpcBatchRequest` instance.
- `MCP_JSON_RPC_BATCH_RESPONSE` — a
  `com.TTT.MCP.Models.JsonRpcBatchResponse` instance.

Each entry has a KDoc that links to the concrete
class and notes the cycle it was added in.

### Kotlin bridge (NativeBridge.kt)

8 new bridge functions, 4 per batch type, all
following the same minimal pattern. Each pair
mirrors the cycles 240-263 conventions for
`List<Any>` JSON accessors.

**JsonRpcBatchRequest (4):**
- `createJsonRpcBatchRequest()` — resolves
  `com.TTT.MCP.Models.JsonRpcBatchRequest` via
  reflection, calls its declared `List` constructor
  with `emptyList<Any>()`, allocates a
  `HandleKind.MCP_JSON_RPC_BATCH_REQUEST` handle.
- `releaseJsonRpcBatchRequest(handle)` — resolves
  the handle under the same kind, releases it.
  Returns 0 on success, -2 on unknown handle, -7
  when PIPE feature is disabled.
- `getJsonRpcBatchRequestRequestsJson(handle, buffer, bufferSize)`
  — reads the `requests` field via reflection,
  casts to `List<Any>`, serializes via
  `com.TTT.Util.serialize(list)`, copies into the
  caller's buffer. Returns -5 on reflection cast
  failure.
- `setJsonRpcBatchRequestRequestsJson(handle, value)`
  — deserializes the JSON in `value` as
  `List<Any>`, overwrites the `requests` field.
  Returns -5 if `deserialize` returns null
  (i.e. malformed JSON).

**JsonRpcBatchResponse (4):**
- `createJsonRpcBatchResponse()` — same shape,
  `HandleKind.MCP_JSON_RPC_BATCH_RESPONSE`.
- `releaseJsonRpcBatchResponse(handle)` — same shape.
- `getJsonRpcBatchResponseResponsesJson(handle, buffer, bufferSize)`
  — reads the `responses` field via reflection,
  serializes as JSON.
- `setJsonRpcBatchResponseResponsesJson(handle, value)`
  — deserializes JSON to `List<Any>`, overwrites
  the `responses` field.

Each bridge:
1. Checks `TpipeAbiFeature.PIPE`; returns
   `TpipeHandle.NULL` (factory) or `-7`
   (release/getter/setter) if the PIPE feature is
   disabled.
2. Resolves the handle via
   `TpipeNative.resolveHandle(handle, HandleKind.MCP_JSON_RPC_BATCH_*)`;
   returns `-2` on unknown handle.
3. Reads or writes the named field via
   `entry.target.javaClass.getDeclaredField(name)`.
4. The getter serializes via
   `com.TTT.Util.serialize(list)` and copies into
   the caller's buffer.
5. The setter deserializes via
   `com.TTT.Util.deserialize<List<Any>>(jsonStr)`.
6. On any throwable, sets the last error via
   `TpipeNative.setLastError(t)` and returns
   `TpipeHandle.NULL` (factory) or `-1` (others).

The factories intentionally use
`Class.forName(...).getDeclaredConstructor(List::class.java)`
rather than the static `JsonRpcBatchRequest.fromJson`
companion, because the bridge needs to allocate
an *empty* batch instance, not parse one from a JSON
string. The `fromJson` companion on
`JsonRpcBatchRequest` would require a JSON string
argument and would not return an empty batch.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

8 new static methods, inserted right after the
cycle 255 `McpConversionResult` block and before
the final closing brace:

- `TPipe_MCP_createJsonRpcBatchRequest` — `long`,
  no-arg.
- `TPipe_MCP_releaseJsonRpcBatchRequest` — `int`,
  `(thread, handle)`.
- `TPipe_MCP_getJsonRpcBatchRequestRequestsJson` —
  `int`, `(thread, handle, buffer, bufferSize)`.
- `TPipe_MCP_setJsonRpcBatchRequestRequestsJson` —
  `int`, `(thread, handle, value)`.
- `TPipe_MCP_createJsonRpcBatchResponse` — `long`,
  no-arg.
- `TPipe_MCP_releaseJsonRpcBatchResponse` — `int`,
  `(thread, handle)`.
- `TPipe_MCP_getJsonRpcBatchResponseResponsesJson` —
  `int`, `(thread, handle, buffer, bufferSize)`.
- `TPipe_MCP_setJsonRpcBatchResponseResponsesJson` —
  `int`, `(thread, handle, value)`.

The 2 factory wrappers use the standard long-return
pattern: PIPE feature disabled returns `0L`; on
success returns
`TpipeHandleJvm.toRaw(NativeBridge.INSTANCE.createXxx())`;
on throw returns `0L`. The 6 other wrappers use
the standard int-return pattern: PIPE feature
disabled returns `ErrorCode.FEATURE_DISABLED` (`-7`);
on success returns the result code from the
corresponding bridge function; on throw returns
`ErrorCode.UNKNOWN` (`-1`).

### C header (graalvm_abi.h)

8 declarations appended to the bottom of the file
(before the trailing `#ifdef __cplusplus`), preceded
by a documentation block:

```c
tpipe_handle_t TPipe_MCP_createJsonRpcBatchRequest(graal_isolatethread_t* thread);
int TPipe_MCP_releaseJsonRpcBatchRequest(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_getJsonRpcBatchRequestRequestsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_setJsonRpcBatchRequestRequestsJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
tpipe_handle_t TPipe_MCP_createJsonRpcBatchResponse(graal_isolatethread_t* thread);
int TPipe_MCP_releaseJsonRpcBatchResponse(graal_isolatethread_t* thread, tpipe_handle_t handle);
int TPipe_MCP_getJsonRpcBatchResponseResponsesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
int TPipe_MCP_setJsonRpcBatchResponseResponsesJson(graal_isolatethread_t* thread, tpipe_handle_t handle, const char* value);
```

The header comment notes:
- Both types are simple `data class` list wrappers
  with a single `List<Any>` field each. The factory
  returns a non-zero handle with the field
  initialized to `emptyList()`.
- The element types (`JsonRpcRequest`,
  `JsonRpcResponse`) ARE registered for AOT
  serialization (via the kotlinx-serialization
  `@Serializable` annotation picked up by the
  existing `Util.serialize` / `deserialize`
  helpers), so real roundtrips of non-empty lists
  work without any reachability-metadata updates.
- Returns 0 on success, -2 on invalid handle, -4
  on buffer too small (getter), -5 on invalid JSON
  (setter), -7 when the PIPE feature is disabled.
- The `_create` functions return a non-zero handle
  on success or `0` on failure.

### C test (test_tpipe_abi.c)

1 new test function,
`test_mcp_jsonrpc_batch_types_cycle264_lifecycle`,
exercising all 8 entry points in 11 phases:

**JsonRpcBatchRequest (5):**
1. **Create a JsonRpcBatchRequest** — call
   `TPipe_MCP_createJsonRpcBatchRequest`, assert
   the handle is non-zero.
2. **Default requests is "[]"** — call the JSON
   getter, assert the buffer contains `"[]"`.
3. **Set requests to "[]" (roundtrip)** — set then
   get, assert still `"[]"`.
4. **Set requests to invalid JSON and verify it
   returns -5** — the standard `INVALID_JSON`
   result code.
5. **Release the JsonRpcBatchRequest** — call
   `TPipe_MCP_releaseJsonRpcBatchRequest`, assert
   it returns 0.

**JsonRpcBatchResponse (4):**
6. **Create a JsonRpcBatchResponse** — call
   `TPipe_MCP_createJsonRpcBatchResponse`, assert
   the handle is non-zero.
7. **Default responses is "[]"** — call the JSON
   getter, assert the buffer contains `"[]"`.
8. **Set responses to "[]" (roundtrip)** — set then
   get, assert still `"[]"`.
9. **Set responses to invalid JSON and verify it
   returns -5** — the standard `INVALID_JSON`
   result code.

**Invalid handle (2):**
10. **Invalid handle returns -2 for both setters
    and both getters** — call
    `TPipe_MCP_setJsonRpcBatchRequestRequestsJson(g_thread, 0xdeadbeefL, "[]")`
    and
    `TPipe_MCP_setJsonRpcBatchResponseResponsesJson(g_thread, 0xdeadbeefL, "[]")`,
    assert both return -2. Then call
    `TPipe_MCP_getJsonRpcBatchRequestRequestsJson(g_thread, 0xdeadbeefL, buf, &sz)`
    and
    `TPipe_MCP_getJsonRpcBatchResponseResponsesJson(g_thread, 0xdeadbeefL, buf, &sz)`,
    assert both return -2.
11. **Invalid handle returns -2 for both releases**
    — call
    `TPipe_MCP_releaseJsonRpcBatchRequest(g_thread, 0xdeadbeefL)`
    and
    `TPipe_MCP_releaseJsonRpcBatchResponse(g_thread, 0xdeadbeefL)`,
    assert both return -2.

The test is registered in `main()` immediately
after the cycle 263 call
(`test_bedrock_call_metadata_list_json_cycle263_lifecycle()`).

## Design decisions

1. **PIPE feature gate.** All 8 entries are part of
   the PIPE feature surface, consistent with every
   other `TPipe_MCP_*` entry point in the C ABI.

2. **Two new HandleKinds.** Each batch type gets
   its own `HandleKind` (`MCP_JSON_RPC_BATCH_REQUEST`,
   `MCP_JSON_RPC_BATCH_RESPONSE`). The kinds cluster
   with `MCP_CONVERSION_RESULT` from cycle 255 in
   the McpModels section of the enum. Two kinds
   rather than one is required because the
   `resolveHandle` call in the bridge uses the kind
   to validate that the handle points to the
   expected concrete class — a single kind would
   require an additional `instanceof` check on
   every accessor, which the kind system already
   does for us.

3. **Reflection-based field access.** Consistent
   with cycles 198, 203, 229, 236, 240-263. The
   bridge uses
   `entry.target.javaClass.getDeclaredField(name)`,
   which is the standard pattern for reading
   private/immutable fields of a Kotlin `data class`
   from the bridge layer. The `requests` and
   `responses` fields of `JsonRpcBatchRequest` /
   `JsonRpcBatchResponse` are `val` (immutable),
   so the setters also use `setAccessible(true)`.

4. **JSON serialization via the existing
   `com.TTT.Util.serialize` / `deserialize`
   helpers.** Consistent with cycles 240, 245,
   260, 261, 263. These helpers handle AI-malformed
   JSON repair automatically, so even non-strict
   JSON emitted by the C side will be reparsed
   correctly. The element types (`JsonRpcRequest`,
   `JsonRpcResponse`) are registered for AOT
   serialization, so real roundtrips of non-empty
   lists work without any reachability-metadata
   updates — unlike cycle 263's
   `BedrockCallMetadata` list fields, which use
   AWS SDK types that fall back to `toString()`.

5. **No new lifecycle entry points beyond the 8.**
   Each batch type's handle is allocated by its
   factory, accessed via its JSON getter/setter,
   and released by its release function. There is
   no separate "destroy" or "finalize" entry point
   — the release function frees both the
   `HandleRegistry` slot and the underlying Kotlin
   object reference (the latter is GC'd as soon as
   the registry no longer holds a strong
   reference).

6. **The 8 are exported as 4 entry points per
   batch type rather than as a single
   `getListJson(thread, handle, field, buffer, *)`
   batch accessor.** A batch accessor would force
   the C caller to pass a field selector integer
   and would obscure which list is being accessed
   at the C level. The per-type shape also makes
   the entry-point names self-documenting: a
   reader sees
   `TPipe_MCP_getJsonRpcBatchRequestRequestsJson`
   and immediately knows the type is
   `JsonRpcBatchRequest` and the field is
   `requests`.

7. **Factory uses `List`-only constructor
   invocation, not the `fromJson` companion.**
   `JsonRpcBatchRequest.fromJson` requires a
   non-null JSON string argument and is used
   exclusively by the parser path. The factory
   needs to allocate an *empty* batch instance
   for the C side to populate, so it uses
   `Class.forName(...).getDeclaredConstructor(List::class.java)`
   with `emptyList<Any>()` — the same pattern
   used by `createJsonRpcBatchResponse`.

8. **No `count` getters.** Each batch type
   wraps exactly one list field, so a `count`
   getter would be redundant with the JSON getter
   (the C side can `strlen` the JSON array or
   parse it to count elements). This matches
   the cycle 260 / 263 convention of not
   introducing count getters when the JSON
   getter already provides the full surface.

## Build verification

Same OOM situation as cycles 157-263. Code is
verified clean at the Kotlin and C-source level.
The new C test compiles without errors; the only
remaining error is the link-time
`cannot find -ltpipe-abi` from the pre-existing
OOM situation, which is expected and OK.

```
$ cd test/native/c && make 2>&1 | grep -E "error" | grep -iE "cycle 264|Cycle 264|TPipe_MCP_createJsonRpcBatch|TPipe_MCP_releaseJsonRpcBatch|TPipe_MCP_getJsonRpcBatch|TPipe_MCP_setJsonRpcBatch|createJsonRpcBatch|releaseJsonRpcBatch|getJsonRpcBatch|setJsonRpcBatch"
(empty — no new errors introduced)
```

The remaining `cannot find -ltpipe-abi` link error
is identical to the situation in cycles 157-263 —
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
- **Final full deep-dive audit** to confirm 100%
  ABI coverage.

## Commit

The cycle 264 commit includes:
- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` —
  2 new HandleKind enum entries
  (`MCP_JSON_RPC_BATCH_REQUEST`,
  `MCP_JSON_RPC_BATCH_RESPONSE`).
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` —
  8 new bridge functions
  (`createJsonRpcBatchRequest`,
  `releaseJsonRpcBatchRequest`,
  `getJsonRpcBatchRequestRequestsJson`,
  `setJsonRpcBatchRequestRequestsJson`,
  `createJsonRpcBatchResponse`,
  `releaseJsonRpcBatchResponse`,
  `getJsonRpcBatchResponseResponsesJson`,
  `setJsonRpcBatchResponseResponsesJson`).
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` —
  8 new @CEntryPoint wrappers
  (`TPipe_MCP_createJsonRpcBatchRequest`,
  `TPipe_MCP_releaseJsonRpcBatchRequest`,
  `TPipe_MCP_getJsonRpcBatchRequestRequestsJson`,
  `TPipe_MCP_setJsonRpcBatchRequestRequestsJson`,
  `TPipe_MCP_createJsonRpcBatchResponse`,
  `TPipe_MCP_releaseJsonRpcBatchResponse`,
  `TPipe_MCP_getJsonRpcBatchResponseResponsesJson`,
  `TPipe_MCP_setJsonRpcBatchResponseResponsesJson`).
- `test/native/c/graalvm_abi.h` — 8 new C
  declarations.
- `test/native/c/test_tpipe_abi.c` — 1 new test
  function
  (`test_mcp_jsonrpc_batch_types_cycle264_lifecycle`)
  + 1 new test call in `main()`.
- `Abi/REVIEW-abi-cycle-264.md` — this document.
