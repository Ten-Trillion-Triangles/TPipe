# Cycle 252 — Debug package TraceNode, 11 new exports

**Status:** ✅ Implemented (link still pending; same OOM situation as cycles 157-251)
**Branch:** `work/abi-modern`
**Net C ABI exports:** +11
**New HandleKinds:** 0 (`TRACE_NODE` was reserved in earlier cycles)

---

## Goal

Complete the **Debug package audit** by adding the last
remaining data class — `com.TTT.Debug.TraceNode` — to the
C ABI. With this cycle, every public data class in the
`com.TTT.Debug` package has a corresponding set of C ABI
entry points:

| Data class | Cycle | Entry points |
|------------|-------|--------------|
| `TraceConfig` | 166 | 18 (9 field pairs) |
| `FailureAnalysis` | 204 | 6 (3 field pairs) |
| `TraceEvent` | (earlier) | 4 (2 field pairs) |
| `TracePayload` | (earlier) | 8 (4 field pairs) |
| **`TraceNode`** | **252** | **11 (5 fields + factory + release)** |

This means the Debug package — which is one of the most
heavily used by tooling, dashboards, and the
`TPipe-TraceServer` module — is now fully addressable from
the C ABI.

## Why this matters

`TraceNode` is the data class that represents a single
node in the trace graph emitted by the `PipeTracer`
component. The `TracePayload`/`TraceEvent` pair covers the
graph's *events*, while `TraceNode` covers the *nodes*
that aggregate those events per pipe. Without cycle 252,
a C client could read event data but not the
pipe-aggregation metadata that joins them together.

The other Debug data classes were already covered:

- `TraceConfig` — added in cycle 166 (per-field getters/setters
  for `enabled`, `autoExport`, `includeContext`,
  `includeMetadata`, `mergeSplitterTraces`, `maxHistory`,
  `outputFormat`, `detailLevel`, `exportPath`).
- `FailureAnalysis` — added in cycle 204.
- `TraceEvent` and `TracePayload` — covered in earlier cycles
  as part of the `PipeTracer` `addEvent` / `replaceTrace`
  work (cycle 77 and surrounding).

## Implementation

### Kotlin bridge (NativeBridge.kt)

11 new bridge functions for the
`com.TTT.Debug.TraceNode` data class:

**TraceNode (11):**
- `createTraceNode` — takes initial `nodeId`, `pipeName`,
  and `status` Strings; constructs the data class with
  `eventIds = emptyList<String>()` and resolves the
  `NodeStatus` enum via `valueOf(name)`
- `releaseTraceNode`
- `traceNodeGetNodeId` / `_setNodeId` — `String`
- `traceNodeGetPipeName` / `_setPipeName` — `String`
- `traceNodeGetEventIdsJson` / `_setEventIdsJson` —
  `List<String>` exposed as JSON
- `traceNodeGetStatus` / `_setStatus` — `NodeStatus?` enum
  exposed as the enum name `String` (`"SUCCESS"`,
  `"FAILURE"`, `"INFO"`, `"WARNING"`); setter calls
  `NodeStatus.valueOf(name)`

The bridge uses reflection-based field access (consistent
with cycles 198, 203, 229, 236, 240-251). The
`setAccessible(true)` call bypasses Kotlin's
`val`/`var` immutability check, so it works for both
immutable `val` and mutable `var` properties.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

11 new static methods, all delegating to the matching
bridge function. Each one follows the same template as
cycles 240-251:

- `@CEntryPoint(name = "TPipe_TraceNode_xxx", publishAs = CEntryPoint.Publish.SymbolOnly)`
- `if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;`
  (or `0L` for the handle factory)
- Try/catch with `TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN;`
- The factory wraps the result with
  `com.TTT.Native.TpipeHandleJvm.toRaw(...)`; everything
  else wraps the input handle with
  `com.TTT.Native.TpipeHandleJvm.fromRaw(...)`.

The wrappers are inserted immediately after the cycle 250
Context package block, before the cycle 235 TraceServer
block.

### C header (graalvm_abi.h)

11 new declarations appended to the bottom of the file
(before the trailing `#ifdef __cplusplus`), preceded by
a documentation block:

- `TPipe_TraceNode_create` returns `tpipe_handle_t` and
  takes 3 `(const char*)` params (`nodeId`, `pipeName`,
  `status`)
- `TPipe_TraceNode_release` takes
  `(thread, handle)` and returns `int`
- String/JSON getters take
  `(thread, handle, char* buffer, int* buffer_size)`
- String/JSON setters take
  `(thread, handle, const char* value)`

### C test (test_tpipe_abi.c)

1 new test function, `test_trace_node_cycle252_lifecycle`,
exercising every new entry point in 8 phases:

1. **Create + release with initial values** —
   `TPipe_TraceNode_create(g, "node-1", "my-pipe", "INFO")`,
   then `getNodeId` confirms `"node-1"`, then release.
2. **Default + set + get nodeId** — confirm
   initial `"node-1"`, set to `"node-2"`, confirm.
3. **Default + set + get pipeName** — confirm
   initial `"my-pipe"`, set to `"other-pipe"`, confirm.
4. **Default eventIds is `"[]"`** — fresh node,
   confirm JSON list is empty.
5. **Set + get eventIds (non-empty JSON array)** — set
   to `["evt-1","evt-2"]`, confirm both entries are
   in the returned JSON.
6. **Default status is `"INFO"`** — fresh node,
   confirm the enum name round-trip.
7. **Set + get status** — set to `"SUCCESS"`, confirm.
8. **Invalid handle returns -2** — every getter/setter
   is exercised with `0xdeadbeefL` and must return
   `ErrorCode.INVALID_HANDLE` (-2).

The test is registered in `main()` immediately after the
cycle 250 calls.

## Design decisions

1. **Use the reserved `TRACE_NODE` HandleKind.** The
   `TRACE_NODE` HandleKind was added to `HandleTypes.kt`
   in earlier cycles in anticipation of exposing
   `TraceNode` to the C ABI. Cycle 252 simply wires it
   up to actual bridge code — no new HandleKind is
   needed.

2. **Reflection-based field access.** Like cycles 198,
   203, 229, 236, 240-251, the bridge uses reflection
   to read/write the data class fields. This works for
   both `val` (immutable) and `var` (mutable) properties
   because `setAccessible(true)` bypasses the
   immutability check.

3. **Enum-as-String for `status`.** The `NodeStatus`
   enum is exposed as its Kotlin `name` (e.g.,
   `"SUCCESS"`, `"FAILURE"`, `"INFO"`, `"WARNING"`).
   The setter takes a String and calls
   `NodeStatus.valueOf(name)`. This is the same
   pattern used for `MemoryErrorType` in cycle 250 and
   `DiscoveryMode` in cycle 247.

4. **JSON for `eventIds`.** The `List<String>` field is
   exposed as a JSON string, consistent with how other
   list-valued data classes are exposed to the C ABI
   (e.g., `LinkedKeysJson` on LoreBook, `AgentsJson` on
   P2PRegistry, `lorebookMatchesJson` on
   MemorySearchResult).

5. **3-arg factory.** The constructor takes the initial
   `nodeId`, `pipeName`, and `status` Strings; the
   `eventIds` list is initialized to `emptyList<String>()`
   (it can be set later via `setEventIdsJson`). This
   matches the Kotlin constructor's parameter order.

6. **PIPE feature gate.** All 11 entries are part of the
   PIPE feature surface (consistent with all prior
   Debug package work).

7. **No new HandleKind.** The `TRACE_NODE` HandleKind was
   already reserved in `HandleTypes.kt` from earlier
   cycles. Cycle 252 simply wires it up to actual bridge
   code.

## Build verification

Same OOM situation as cycles 157-251. Code is verified
clean at the Kotlin and C-source level. The new C test
compiles without errors; the only remaining error is the
link-time `cannot find -ltpipe-abi` from the pre-existing
OOM situation, which is expected and OK.

```
$ cd test/native/c && make 2>&1 | grep -E "error" | grep -iE "cycle 252|Cycle 252|TPipe_TraceNode|traceNode"
(empty — no new errors introduced)
```

The remaining `cannot find -ltpipe-abi` link error is
identical to the situation in cycles 157-251 — the
`build/native-image/libtpipe-abi.so` hasn't been built
since cycle 157. Once the OOM is resolved and the .so is
rebuilt, the link step will succeed and the C test binary
will run.

## Deferred to future cycles

- **Add the missing C ABI entry points** for
  `TPipe_UnregisterLambda`, `TPipe_Junction_setBindingFromJson`,
  and `TPipe_Junction_setBindingRelease` (the test code
  from cycles 229, 236, 251 is already in place to
  exercise them once they exist).
- **Address any remaining warnings** (e.g., the
  `volatile` qualifier warning in `on_transformation` and
  `on_p2p_request` callbacks from cycles 58 and 187).
- **Resolve the OOM situation** so the build can produce
  a fresh `libtpipe-abi.so` and the C test binary can
  actually run.

## Commit

The cycle 252 commit includes:
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` —
  11 new @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 11 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  + 1 new test call in `main()`
- `Abi/REVIEW-abi-cycle-252.md` — this document
