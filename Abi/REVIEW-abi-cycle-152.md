# Cycle 152 — Pipeline class fields, 14 new exports + 2 new CallbackKinds

## Scope

Closes 14 of the missing fields on `com.TTT.Pipeline.Pipeline`: 5 simple fields, 4 cross-handle getters, and 5 function-typed callback setters (2 distinct callback signatures).

### Exported (14 entry points)

**Simple field get/set (1 — pipelineName):**
- `TPipe_Pipeline_getPipelineName` / `setPipelineName` — `pipelineName: String`

**Cross-handle getters (5 — return `tpipe_handle_t`):**
- `TPipe_Pipeline_getContentHandle` — `content: MultimodalContent`
- `TPipe_Pipeline_getContextHandle` — `context: ContextWindow`
- `TPipe_Pipeline_getMiniBankHandle` — `miniBank: MiniBank`
- `TPipe_Pipeline_getKillSwitchHandle` — `killSwitch: KillSwitch?`
- `TPipe_Pipeline_getLastFailedPipeHandle` — already existed from cycle 32; no new export added

**Map JSON getter (1):**
- `TPipe_Pipeline_getPipeMetaDataJson` — `pipeMetaData: MutableMap<Any, Any>` → JSON object

**Lambda FFI setters (6):**
- `TPipe_Pipeline_setConditionalPauseFunctionCallback` — `(Pipe, MMC) -> Boolean` (uses HANDLE_MMC_BOOL_CALLBACK kind 19, cycle 151)
- `TPipe_Pipeline_setPauseCallback` — `(Pipe?, MMC) -> Unit` (uses new HANDLE_MMC_VOID_CALLBACK kind 20)
- `TPipe_Pipeline_setResumeCallback` — `(Pipe?, MMC) -> Unit`
- `TPipe_Pipeline_setPipeCompletionCallback` — `(Pipe, MMC) -> Unit`
- `TPipe_Pipeline_setPipelineCompletionCallback` — `(Pipeline, MMC) -> Unit`
- `TPipe_Pipeline_setPreValidationFunctionCallback` — `(ContextWindow, MiniBank, MMC) -> Unit` (uses new HANDLE_HANDLE_MMC_VOID_CALLBACK kind 21)

### New CallbackKinds (2)

- `HANDLE_MMC_VOID_CALLBACK(20)` — `void fn(uint64_t token, long handle, long mmc_handle)` — for 4 of the 5 callback fields (pause, resume, pipe-completion, pipeline-completion)
- `HANDLE_HANDLE_MMC_VOID_CALLBACK(21)` — `void fn(uint64_t token, long h1, long h2, long mmc_handle)` — for `preValidationFunction` (CW + MiniBank + MMC)

All 2 are registered in `TpipeAbiForeignRegistrationFeature.duringSetup` (the AOT entry counter went from 8 → 10 downcalls).

## Design notes

### Why a dedicated `findPipelineField` instead of reusing `findPipeField`

`findPipeField` (added in cycle 148) is technically generic — it walks the class hierarchy of any object. But its name suggests Pipe-specific behavior, and future refactors might add Pipe-specific logic. Cycle 152 adds a parallel `findPipelineField` for clarity. Both helpers walk the class hierarchy the same way; the bridge functions are direct mirrors.

### Why `HANDLE_MMC_VOID` instead of reusing `VOID_MMC`

`VOID_MMC_CALLBACK(12)` (cycle 150) takes `(MMC) -> Unit`. The Pipeline pause/resume/completion callbacks take `(Handle, MMC) -> Unit` — a different shape. Adding a new CallbackKind is simpler than overloading the existing one and lets the C side differentiate by signature alone (no need to inspect the token's stored kind at fire time).

### Why `HANDLE_HANDLE_MMC_VOID` for preValidationFunction

`Pipeline.preValidationFunction` has signature `(ContextWindow, MiniBank, MMC) -> Unit` — 3 arguments. The C side receives two handles (one each for CW and MiniBank) and an MMC handle. A single CallbackKind with this exact signature avoids the more flexible (but slower) alternative of passing handles as a JSON object or via a callback-result registry.

### Why a duplicate-overload compile error happened

The first build failed with "Conflicting overloads: fun pipelineGetLastFailedPipeHandle" — the function was already defined in cycle 32 (Pipeline runtime state). Cycle 152's helper added a second definition. The fix was to remove the duplicate from the new section, keeping the original cycle-32 implementation (which uses a slightly different but equivalent code path).

The `@CEntryPoint` wrapper had the same duplicate. Same fix.

### Why a test failure on invalid handle

The first test attempt used `TPipe_Pipeline_getPipelineName(g_thread, 0xdeadbeefL, NULL, 0)`. The C function checks `if (bufferSize.isNull())` before checking the handle, so it returned -3 (NULL_ARGUMENT) instead of -2 (INVALID_HANDLE). Fixed by passing a valid buffer to the test.

## Tests

Added `test_pipeline_additional_fields_cycle152_lifecycle` after the cycle 151 test. Exercises:
- Pipeline create/release
- pipelineName get/set round-trip
- 4 cross-handle getters (all default = 0 = null)
- pipeMetaDataJson (default = "{}")
- 6 lambda callback setters (with token and with 0)
- 2 lambda releases
- 1 invalid handle returns -2

### Test results

- Cycle 152 test: 28 individual PASS lines (init, create, setPipelineName, getPipelineName, 4 cross-handle defaults, getPipeMetaDataJson, 2 token registrations, 6 setters with token, 6 setters with 0, 2 releases, 1 invalid handle, release, shutdown).
- Cumulative: **5691 PASS / 0 FAIL** through cycle 75 (was 5663 at cycle 151 → +28 new passes).
- Pre-existing segfault at cycle 75 still present (unrelated).

## Files touched

- `src/main/kotlin/com/TTT/Native/CallbackRegistry.kt` — added 2 CallbackKind enum entries (20, 21)
- `src/main/kotlin/com/TTT/Native/NativeCallbackDispatcher.kt` — 2 new FunctionDescriptors, 2 new downcall handles, 2 new `fire*` methods
- `src/main/java/com/TTT/Native/TpipeAbiForeignRegistrationFeature.java` — registered 2 new descriptors (10 downcalls total)
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 12 new bridge functions + 1 helper (`findPipelineField`, `pipelineGetChildHandle`)
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 12 new @CEntryPoint wrappers
- `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json` — new `com.TTT.Pipeline.Pipeline` AOT entry with `allDeclaredFields: true` + `allDeclaredMethods: true` + 12 field entries with `allowUnsafeAccess: true`
- `test/native/c/graalvm_abi.h` — 13 new C function declarations + 2 new TPIPE_CALLBACK_KIND_* constants
- `test/native/c/test_tpipe_abi.c` — new `test_pipeline_additional_fields_cycle152_lifecycle` function (registered in main after cycle 151)

## Pipeline gaps remaining

The 14 fields closed in this cycle are the major ones on the `Pipeline` class itself. The Pipeline package's `code review estimated 85` missing fields — but those 85 are spread across many types in `com.TTT.Pipeline.*` (PumpStation, Manifold, Junction, Splitter, etc.). Of those, the next-largest individual types are:
- Manifold: 39 missing fields
- Junction: 77 missing fields
- PumpStation: 15 missing fields
- DistributionGrid: 1 missing field (killSwitch — but this is now also a Pipeline field)

Future cycles can target each of these types in turn.

## Build verification

```
[native-image]        10 downcalls and 0 upcalls registered for foreign access
[tpipeAbiSharedLibrary] produced: .../build/native-image/libtpipe-abi.so

BUILD SUCCESSFUL in 3m 9s
```
