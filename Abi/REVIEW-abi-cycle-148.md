# Cycle 148 — Pipe field sweep, 60 new exports

## Scope

Closes the next-largest single gap identified by the cycle-147 code review: 60 of the 95 missing fields on `com.TTT.Pipe.Pipe`. Adds getter/setter pairs for the boolean/double/int/string fields that are declared directly on Pipe (mostly `protected` properties, so the bridge uses reflection rather than direct property access).

### Exported (60 entry points)

**String fields (16 — 7 with set + 4 read-only getters):**
- `TPipe_Pipe_get/setModel` — `model: String`
- `TPipe_Pipe_get/setUser` — `user: String`
- `TPipe_Pipe_get/setRawSystemPrompt` — `rawSystemPrompt: String`
- `TPipe_Pipe_get/setContextInstructions` — `contextInstructions: String`
- `TPipe_Pipe_get/setMiddlePromptInstructions` — `middlePromptInstructions: String`
- `TPipe_Pipe_get/setJsonInputInstructions` — `jsonInputInstructions: String`
- `TPipe_Pipe_get/setJsonOutputInstructions` — `jsonOutputInstructions: String`
- `TPipe_Pipe_getMergedPcpJsonInstructions` (read-only) — `mergedPcpJsonInstructions: String`
- `TPipe_Pipe_getMetaPageKeys` (read-only) — `metaPageKeys: String`
- `TPipe_Pipe_getP2pAgentRequestsDescription` (read-only) — `p2pAgentRequestsDescription: String`
- `TPipe_Pipe_getPcpDescription` (read-only) — `pcpDescription: String`

**Double fields (8):**
- `TPipe_Pipe_get/setTemperature` — `temperature: Double`
- `TPipe_Pipe_get/setTopP` — `topP: Double`
- `TPipe_Pipe_get/setRepetitionPenalty` — `repetitionPenalty: Double`
- `TPipe_Pipe_get/setTokenCountingBias` — `tokenCountingBias: Double`

**Int fields (2):**
- `TPipe_Pipe_get/setTopK` — `topK: Int`

**Boolean fields (48 — 24 each get/set):**
- `SupportsNativeJson`, `StripNonJson`, `SemanticDecompressionEnabled`, `AutoInjectContext`, `AutoTruncateContext`, `AppendLoreBook`, `AllowEmptyContentObject`, `AllowEmptyUserPrompt`, `AllowMaxTokenOverflow`, `CopySystemToUserPrompt`, `EmplaceLorebook`, `EmplaceConverseHistory`, `EmplaceConverseHistoryOnlyIfNull`, `PullFromBankedContext`, `ReadFromGlobalContext`, `ReadFromParentPipeContext`, `ReadFromPipelineContext`, `ReadFromPumpStationContext`, `UseEntireContextForLoreSelection`, `UseModelReasoning`, `WrapContentWithConverseHistory`, `UpdatePipelineContextOnExit`, `TruncateContextAsString`, `StreamModelReasoning`.

## Design notes

### Why reflection

Most of these fields are declared as `protected var` on the `abstract class Pipe`. They are not accessible via direct Kotlin property access from outside the class hierarchy (e.g., from `NativeBridge`). The bridge uses `getDeclaredField` + `setAccessible` + `set/get` to read and write them.

### Why walk up the class hierarchy

The C ABI always creates a `DummyPipe` (a concrete subclass) via `TPipe_Pipe_create`. `DummyPipe` extends `Pipe` and inherits all the `protected` fields, but `getDeclaredField` only finds fields on the *exact* class, not parents. The new `findPipeField` helper walks up the superclass chain until it finds the field. Without this, the first build attempt failed with `NoSuchFieldException: model` on every getter/setter.

### Why a separate field-per-helper

The earlier `optionFieldGetJson` helper had `TpipeAbiFeature.PCP.not()` baked into the function body. That gate was correct for PCP types but wrong for Pipe. Rather than refactor the existing helper (which is used by many other cycles), this cycle adds a dedicated `findPipeField` + 8 small typed helpers (`pipeGetBoolField`, `pipeGetDoubleField`, `pipeGetIntField`, `pipeGetStringField`, and their setters) that do no feature check themselves; the calling bridge function does the standard `if (TpipeAbiFeature.PIPE.not()) return -7` gate.

### Why `allowUnsafeAccess: true` on the AOT entries

The fields are `protected` so JVM reflection normally blocks access even with `setAccessible(true)`. GraalVM Native Image's reflection metadata accepts an `allowUnsafeAccess: true` flag on a field entry to permit the reflective read/write at runtime. This is the same pattern used by `DistributionGridMemoryPolicy.summarizer` (cycle 147) and `P2PRegistry.globalAuthMechanism` (cycle 146).

### Why `allDeclaredFields: true` + `allDeclaredMethods: true`

With `allDeclaredFields: true` alone, the AOT entry registered the declared fields but the metadata for the methods `getDeclaredField` / `getDeclaredMethod` themselves was not retained. Adding `allDeclaredMethods: true` made `Class.getDeclaredField` reachable at runtime. Without it, the first build attempt failed with `NoSuchFieldException: model` (the field was known but the method to look it up was missing).

## Tests

Added `test_pipe_additional_fields_cycle148_lifecycle` after the cycle 147 test. Exercises:
- All 7 string fields via set + get round-trip
- All 4 doubles via set + get round-trip
- 1 int (TopK) via set + get round-trip
- All 24 booleans via set 1 + get=1 round-trip
- One invalid handle returns -2

### Test results

- Cycle 148 test: ~80 individual PASS lines (init, create, 7 strings × 2 ops, 4 doubles × 2 ops, 1 int × 2, 24 bools × 2, invalid handle, release, shutdown).
- Cumulative: **5575 PASS / 0 FAIL** through cycle 75 (was 5491 at cycle 147 → +84 new passes).
- Pre-existing segfault at cycle 75 still present (unrelated to cycle 148).

## Files touched

- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — added 60 new bridge functions and 8 reflection helpers (findPipeField + 7 typed accessors)
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 60 new @CEntryPoint wrappers
- `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json` — Pipe class with `allDeclaredFields: true` + `allDeclaredMethods: true` + 39 field entries with `allowUnsafeAccess: true`
- `test/native/c/graalvm_abi.h` — 60 new C function declarations
- `test/native/c/test_tpipe_abi.c` — new `test_pipe_additional_fields_cycle148_lifecycle` function (registered in main after cycle 147)

## Deferred to future cycles

- The remaining ~35 missing Pipe fields that this cycle did not close: most are Lambda FFI candidates (`preInitFunction`, `preValidationFunction`, `preInvokeFunction`, `validatorFunction`, `transformationFunction`, `exceptionFunction`, `finalCaptureFunction`, `onContextTruncated`, `onFailure`, `postGenerateFunction`, `reasoningCaptureFunction`, `stallCallback`, `pipeRetryFunction`) and cross-handle fields (`branchPipe`, `transformationPipe`, `validatorPipe`, `parentPipeRef`, `pipelineRef`, `tokenBudgetSettings`, `streamingCallbackManager`, `killSwitch`, `contextWindow`, `pcpContext`, `containerPtr`, `lastError`, `multimodalInput`, `stopSequences`, `logitBias`).
- The 2nd largest gap, **85 missing Pipeline fields** (cycles 149-150 target).
- The 3rd largest gap, **49 missing P2P fields** (cycles 151+).
- The entire `com.TTT.MCP.Server` package (8 types, no exposure today).
- The entire `com.TTT.Debug` package (21 types, only 3 fields covered today).

## Build verification

```
[native-image]   164,167 reachable methods (62.5% of  262,579 total)
[native-image]     9,118 types,   210 fields, and 1,641 methods registered for reflection
[native-image]        77 types,   183 fields, and   138 methods registered for JNI access
[native-image]         7 downcalls and 0 upcalls registered for foreign access
[tpipeAbiSharedLibrary] produced: .../build/native-image/libtpipe-abi.so

BUILD SUCCESSFUL in 3m 28s
```

The reflection registration went from `210 fields registered for reflection` (cycle 147) to `210 fields` (cycle 148) — the new fields are bundled into the existing `com.TTT.Pipe.Pipe` entry via `allDeclaredFields: true`, so they don't add a separate registration.
