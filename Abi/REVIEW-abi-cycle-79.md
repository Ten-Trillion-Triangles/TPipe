# Cycle 79 — Pipe scalar field accessors

## Goal

Close the remaining simple scalar fields on the Pipe class that
the C ABI was missing. These are 1:1 mappings of public `var`
fields on `Pipe` (`timeoutStrategy`, `maxRetryAttempts`,
`saveSnapshot`, `cacheInput`, `injectTodoList`,
`currentPipelineId`, `todoPageKey`, `todoListInstructions`,
`jsonInput`, `jsonOutput`) plus three action helpers
(`forceCacheInput`, `forceSaveSnapshot`, `cacheInputNow`) and
two diagnostic helpers (`hasError`, `clearLastError`,
`getLastErrorJson`, `getPipeMetadataJson`).

## New symbols (24)

| symbol | purpose |
|--------|---------|
| `TPipe_Pipe_getTimeoutStrategyOrdinal` | `PipeTimeoutStrategy` ordinal |
| `TPipe_Pipe_setTimeoutStrategyOrdinal` | setter, validates 0..2 |
| `TPipe_Pipe_getMaxRetryAttempts` | retry count |
| `TPipe_Pipe_setMaxRetryAttempts` | setter |
| `TPipe_Pipe_getSaveSnapshot` | 0/1 |
| `TPipe_Pipe_setSaveSnapshot` | setter |
| `TPipe_Pipe_getCacheInput` | 0/1 |
| `TPipe_Pipe_setCacheInput` | setter |
| `TPipe_Pipe_getInjectTodoList` | 0/1 |
| `TPipe_Pipe_setInjectTodoList` | setter |
| `TPipe_Pipe_getCurrentPipelineId` | nullable string |
| `TPipe_Pipe_setCurrentPipelineId` | setter |
| `TPipe_Pipe_getTodoPageKey` | string |
| `TPipe_Pipe_setTodoPageKey` | setter |
| `TPipe_Pipe_getTodoListInstructions` | string |
| `TPipe_Pipe_setTodoListInstructions` | setter |
| `TPipe_Pipe_getJsonInput` | string |
| `TPipe_Pipe_setJsonInput` | setter |
| `TPipe_Pipe_getJsonOutput` | string |
| `TPipe_Pipe_setJsonOutput` | setter |
| `TPipe_Pipe_forceCacheInputJson` | `forceCacheInput` w/ JSON content |
| `TPipe_Pipe_forceSaveSnapshot` | toggles `saveSnapshot = true` |
| `TPipe_Pipe_cacheInputNow` | toggles `cacheInput = true` |
| `TPipe_Pipe_hasError` | 0/1 from `lastError != null` |
| `TPipe_Pipe_clearLastError` | sets `lastError = null` |
| `TPipe_Pipe_getLastErrorJson` | `PipeError` as JSON |
| `TPipe_Pipe_getPipeMetadataJson` | `MutableMap<Any,Any>` as JSON |

## Source mods

### New bridge methods (Kotlin)

24 new methods in `NativeBridge.kt`. Most are direct property
accessors (no reflection). Three use reflection on private
fields:

* `pipeClearLastError` — `Pipe::class.java.getDeclaredField("lastError")`
* `pipeGetLastErrorJson` — same field
* `pipeForceCacheInputJson` — `Pipe::class.java.getDeclaredField("pipeMetadata")`

The reflection on `lastError` was added to the JVM-side
reflection test in `NativeBridgeTest.kt` so the native-image
tracing agent captures the field metadata.

### AOT workaround (forceCacheInputJson)

`Pipe.forceCacheInput(content)` calls
`pipeMetadata[USER_PROMPT_SNAPSHOT] = content.deepCopy()`. The
`deepCopy()` helper walks the data-class via
`KClass.memberProperties` and reflects on `getText()` to read
the field — the `text` getter is not registered for native
reflection, so the call fails with
`MissingReflectionRegistrationError` at runtime.

The bridge avoids this by:
1. Hand-rolling a regex-based parser for the "text" field of
   the input JSON (`parseMultimodalContentJson`)
2. Constructing a fresh `MultimodalContent` with the text
   field set by direct property assignment (no reflection)
3. Writing the result into `pipeMetadata[USER_PROMPT_SNAPSHOT]`
   via reflection on `Pipe.pipeMetadata` (a `MutableMap`)

This keeps the call path reflection-free at runtime except for
the single map write.

### New C entry points (Java @CEntryPoint)

24 new `@CEntryPoint` declarations in `TPipeBootstrap.java`. The
six string-out params follow the standard
`int[] sizeHolder + byte[] bytes + copyBytesToCBuffer` pattern.

### C header

`graalvm_abi.h` gained 24 new function declarations + a
doc comment block.

### C test

`test_tpipe_abi.c` gained
`test_pipe_scalar_fields_cycle79_lifecycle` covering:

* All 10 scalar field round-trips (default + set/get)
* `timeoutStrategy` invalid ordinal → -5
* `currentPipelineId` defaults to empty (nullable)
* `forceCacheInputJson` round-trip → `getCachedInput` contains text
* `forceCacheInputJson` invalid JSON → -5
* `forceSaveSnapshot` toggles flag
* `cacheInputNow` toggles flag
* `hasError` default = 0
* `getLastErrorJson` no-error = "null"
* `clearLastError` idempotent
* `getPipeMetadataJson` contains the snapshot key (set by
  `forceCacheInputJson` above)
* Three negative-path tests with `0xdeadbeefL` handle

### Cycle 77 test fix

The cycle 77 PipeTracer `addEventJson` test was using
`eventType: "EXECUTION_START"` / `phase: "BEGIN"` — neither
of which is a valid `TraceEventType` / `TracePhase` enum
value. The test only ran in the post-34 ordering, so the
segfault hid the failure. Cycle 79's test reorder exposed it.

The test JSON now uses:
* `eventType: "PIPE_START"` / `phase: "EXECUTION"`
* `eventType: "PIPE_END"` / `phase: "EXECUTION"`
* `eventType: "PIPE_SUCCESS"` / `phase: "EXECUTION"`

Plus the missing `content: null` and `contextSnapshot: null`
fields that the `TraceEvent` data class requires.

## Test results

2256 PASS / 0 FAIL in `test_tpipe_abi`. The exit 139 (SIGSEGV)
is the pre-existing teardown segfault from cycle 34, unchanged
by this cycle.

## Next step

Remaining work for 1:1 ABI coverage:

1. **Kotlin lambda FFI** — the global auth mechanism setter,
   validator/transformation/manager/init/failure function setters
   on Pipe/Pipeline/Manifold/Junction are still blocked on a
   general-purpose FFI for Kotlin function types.
2. **Continue audit** — every new audit pass still turns up
   small sets of unused accessors. Cycle 80 will likely add
   more scalar accessors on the other container types
   (Pipeline, Manifold, Junction) that mirror what cycle 79
   just added on Pipe.

## ABI symbol count

Before cycle 79: 863 TPipe_* function symbols.
After cycle 79:  887 TPipe_* function symbols (863 + 24 new
exports).
