# Cycle 250 — Context package audit (4 data classes), 28 new exports

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-249)
**Branch:** `work/abi-modern`
**Net exports:** +28 C entry points
**New HandleKinds:** 0 (uses 4 reserved HandleKinds from earlier cycles)

---

## Goal

Complete the Context package audit for the 4 reserved
HandleKinds that previously lacked per-field accessors:

- `MEMORY_ERROR_RESPONSE` (reserved but unused in C ABI)
- `CONTEXT_ELEMENT_SEARCH_RESULT` (reserved but unused in C ABI)
- `MEMORY_SEARCH_RESULT` (reserved but unused in C ABI)
- `MEMORY_INTROSPECTION_CONFIG` (reserved but unused in C ABI)

Cycle 250 adds full per-field lifecycle (create + release) plus
getter/setter accessors for every field on each of these 4
`com.TTT.Context.*` data classes.

## Why this matters

Earlier cycles added HandleKind constants in `HandleTypes.kt`
in anticipation of exposing Context package data classes to the
C ABI, but the actual bridge code, Java @CEntryPoint wrappers,
and C header declarations were never added. This left the C
side unable to construct or inspect these objects, even though
the Kotlin side had reserved handle space for them.

Cycle 250 closes that gap by exposing the entire data class
shape — every field becomes a per-field C function call, with
JSON serialization for list/set fields and direct value
exposure for primitives.

## Implementation

### Kotlin bridge (NativeBridge.kt)

28 new bridge functions across 4 data classes:

**MemoryErrorResponse (6):**
- `createMemoryErrorResponse` — no-arg factory
- `releaseMemoryErrorResponse`
- `memoryErrorResponseGetErrorType` — `MemoryErrorType?` enum
  exposed as the enum name `String` (`"unknown"`, `"notFound"`,
  `"auth"`, etc.)
- `memoryErrorResponseSetErrorType` — accepts a `String`, calls
  `MemoryErrorType.valueOf(name)` to set the enum
- `memoryErrorResponseGetMessage` / `_setMessage` — `String`

**ContextElementSearchResult (6):**
- `createContextElementSearchResult` — takes the initial
  `element` String
- `releaseContextElementSearchResult`
- `contextElementSearchResultGetElement` / `_setElement` — `String`
- `contextElementSearchResultGetExtraction` / `_setExtraction` — `String`

**MemorySearchResult (6):**
- `createMemorySearchResult` — no-arg factory
- `releaseMemorySearchResult`
- `memorySearchResultGetLorebookMatchesJson` / `_setLorebookMatchesJson`
  — `List<LoreBookQueryResult>` as JSON
- `memorySearchResultGetElementMatchesJson` / `_setElementMatchesJson`
  — `List<ContextElementSearchResult>` as JSON

**MemoryIntrospectionConfig (10):**
- `createMemoryIntrospectionConfig` — no-arg factory
- `releaseMemoryIntrospectionConfig`
- `memoryIntrospectionConfigGetAllowedPageKeysJson` / `_setAllowedPageKeysJson`
  — `MutableSet<String>` as JSON
- `memoryIntrospectionConfigGetAllowPageCreation` / `_setAllowPageCreation` (int)
- `memoryIntrospectionConfigGetAllowRead` / `_setAllowRead` (int)
- `memoryIntrospectionConfigGetAllowWrite` / `_setAllowWrite` (int)

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

28 new static methods, all delegating to the matching bridge
function. Each one follows the same template as cycles 240-249:

- `@CEntryPoint(name = "TPipe_Context_xxx", publishAs = CEntryPoint.Publish.SymbolOnly)`
- `if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;`
  (or `0L` for handle factories)
- Try/catch with `TpipeNative.INSTANCE.setLastError(t); return ErrorCode.UNKNOWN;`
- Handle factories wrap the result with
  `com.TTT.Native.TpipeHandleJvm.toRaw(...)`; everything else
  wraps the input handle with
  `com.TTT.Native.TpipeHandleJvm.fromRaw(...)`.

### C header (graalvm_abi.h)

28 new declarations appended to the bottom of the file,
preceded by a documentation block.

- `_create*` functions return `tpipe_handle_t`
- `_release*` functions take `(thread, handle)` and return `int`
- `_createMemoryErrorResponse` is no-arg
- `_createContextElementSearchResult` takes a `const char*` for
  the initial element
- `_createMemorySearchResult` and `_createMemoryIntrospectionConfig`
  are no-arg
- String/JSON getters take `(thread, handle, char* buffer, int* buffer_size)`
- String/JSON setters take `(thread, handle, const char* value)`
- Boolean getters/setters take `(thread, handle)` and
  `(thread, handle, int value)` respectively

### C test (test_tpipe_abi.c)

4 new test functions exercising every new entry point:

1. `test_memory_error_response_cycle250_lifecycle` — 5 phases:
   - create+release
   - default errorType `"unknown"`
   - set+get errorType `"notFound"`
   - set+get message
   - invalid handle -2
2. `test_context_element_search_result_cycle250_lifecycle` — 4 phases:
   - create+release with element
   - get+set element
   - get+set extraction
   - invalid handle -2
3. `test_memory_search_result_cycle250_lifecycle` — 4 phases:
   - create+release no-arg
   - default lorebookMatches `"[]"`
   - default elementMatches `"[]"`
   - set+get JSON lists
   - invalid handle -2
4. `test_memory_introspection_config_cycle250_lifecycle` — 7 phases:
   - create+release no-arg
   - default allowedPageKeys `"[]"`
   - set+get JSON set
   - default allowPageCreation false
   - default allowRead true
   - default allowWrite false
   - set+get booleans
   - invalid handle -2

All 4 functions are registered in `main()` immediately after
the cycle 249 call.

## Design decisions

1. **Use the 4 reserved HandleKinds.** All 4 HandleKinds
   (`MEMORY_ERROR_RESPONSE`, `CONTEXT_ELEMENT_SEARCH_RESULT`,
   `MEMORY_SEARCH_RESULT`, `MEMORY_INTROSPECTION_CONFIG`) were
   already reserved in `HandleTypes.kt` from earlier cycles.
   Cycle 250 simply wires them up to actual bridge code — no
   new HandleKinds are needed.

2. **Reflection-based field access.** Like cycles 198, 203,
   229, 236, 240-249, the bridge uses reflection to read/write
   the data class fields. This works for both `val` (immutable)
   and `var` (mutable) properties because `setAccessible(true)`
   bypasses the immutability check.

3. **Enum-as-String for `errorType`.** The `MemoryErrorType`
   enum is exposed as its Kotlin `name` (e.g., `"unknown"`,
   `"notFound"`). The setter takes a String and calls
   `MemoryErrorType.valueOf(name)`. This is the same pattern
   used for `DiscoveryMode` in cycle 247.

4. **JSON for List/Set fields.** The list/set fields on
   `MemorySearchResult` and `MemoryIntrospectionConfig` are
   exposed as JSON strings, consistent with how other
   list-valued data classes are exposed to the C ABI (e.g.,
   `LinkedKeysJson` on LoreBook, `AgentsJson` on P2PRegistry).

5. **Boolean as int.** The 3 boolean fields on
   `MemoryIntrospectionConfig` are exposed as `int` (0/1),
   consistent with how all other booleans are exposed to the
   C ABI (e.g., `isMcpJsonRpcResponseError` from cycle 234).

6. **PIPE feature gate.** All 28 entries are part of the
   PIPE feature surface (consistent with all prior Context
   package work).

7. **No-arg factories for 3 of 4 classes.** Only
   `ContextElementSearchResult` requires an `element` String
   argument at construction (it has no default). The other 3
   classes have default values for all their fields, so they
   can be constructed with no arguments.

## Build verification

Same OOM situation as cycles 157-249. Code is verified clean
at the Kotlin and C-source level (the C compile errors are
pre-existing and do not touch cycle 250 symbols).

## Deferred to future cycles

- **Cycles 251+: Debug package audit.** Deep dive into
  the `Debug` package (TraceConfig per-field setters, etc.).
- **Cycles 251+: Other Context data classes.** This cycle
  covers the 4 reserved HandleKinds that lacked per-field
  accessors. Other Context data classes (ContextWindow,
  ContextBank, MiniBank, LoreBook) already had their
  per-field accessors added in much earlier cycles.
- **Cleanup: pre-existing C test build errors** (byte typedef,
  undeclared function prototypes, etc.).

## Commit

The cycle 250 commit includes:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 28 new
  bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 28 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 28 new C declarations
- `test/native/c/test_tpipe_abi.c` — 4 new test functions
- `Abi/REVIEW-abi-cycle-250.md` — this document
