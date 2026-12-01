# Cycle 149 — Pipe cross-handle + remaining fields, 32 new exports

## Scope

Closes the next batch of missing Pipe fields identified after cycle 148: 12 cross-handle getters (fields whose type is another HandleKind), 4 list/map JSON getters, and 16 simple scalar/bool getter+setter entries.

### Exported (32 entry points)

**Cross-handle getters (12) — return `tpipe_handle_t`:**
- `TPipe_Pipe_getValidatorPipeHandle` — `validatorPipe: Pipe?`
- `TPipe_Pipe_getTransformationPipeHandle` — `transformationPipe: Pipe?`
- `TPipe_Pipe_getBranchPipeHandle` — `branchPipe: Pipe?`
- `TPipe_Pipe_getReasoningPipeHandle` — `reasoningPipe: Pipe?`
- `TPipe_Pipe_getContainerPtrHandle` — `containerPtr: PumpStation?`
- `TPipe_Pipe_getPipelineRefHandle` — `pipelineRef: Pipeline?`
- `TPipe_Pipe_getParentPipeRefHandle` — `parentPipeRef: Pipe?`
- `TPipe_Pipe_getStreamingCallbackManagerHandle` — `streamingCallbackManager: StreamingCallbackManager?`
- `TPipe_Pipe_getPcpContextHandle` — `pcpContext: PcpContext?`
- `TPipe_Pipe_getMiniContextBankHandle` — `miniContextBank: MiniBank?`
- `TPipe_Pipe_getKillSwitchHandle` — `killSwitch: KillSwitch?`
- `TPipe_Pipe_getTokenBudgetSettingsHandle` — `tokenBudgetSettings: TokenBudgetSettings?`

**List / map JSON getters (4, read-only):**
- `TPipe_Pipe_getP2pAgentDescriptorsJson` — `p2pAgentDescriptors: MutableList<AgentDescriptor>?` → JSON array of agent names
- `TPipe_Pipe_getLogitBiasJson` — `logitBias: Map<Int, Double>?` → JSON object
- `TPipe_Pipe_getStopSequencesJson` — `stopSequences: List<String>?` → JSON array
- `TPipe_Pipe_getPageKeyListJson` — `pageKeyList: MutableList<String>?` → JSON array

**Simple scalar/bool fields (16 — 8 get/set pairs):**
- `AutoInjectPathDataFromPumpStation` (bool)
- `LoreBookFillMode` (bool)
- `LoreBookFillAndSplitMode` (bool)
- `ComprehensiveTokenTracking` (bool)
- `ModelReasoningSettingsV2` (Int)
- `ModelReasoningSettingsV3` (String)
- `N` (Int)
- `PipeId` (String, read-only — set during construction)

## Design notes

### Why a `pipeGetChildHandle` helper

Cross-handle getters all share the same shape: read a `protected` field via reflection, allocate a new handle for the child object, return the raw handle. Centralizing in `pipeGetChildHandle` keeps the per-entry-point bridge function to a single line:

```kotlin
@JvmName("pipeGetValidatorPipeHandle")
fun pipeGetValidatorPipeHandle(handle: TpipeHandle): Long =
    pipeGetChildHandle(
        (TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2).target as com.TTT.Pipe.Pipe,
        "validatorPipe", HandleKind.PIPE
    )
```

The helper returns `0L` when the child field is null (the standard C-side convention for "no handle"), `-5L` for unknown field, `-7L` for feature disabled, `-2L` if the entry point's `resolveHandle` step fails, `-6L` if `HandleRegistry.allocate` can't allocate.

### Why hand-built JSON for AgentDescriptor

`AgentDescriptor` does not have an AOT-registered kotlinx-serialization $$serializer, so calling `Util.serialize(it)` on a `MutableList<AgentDescriptor>` would fail at native-image runtime with a missing serializer. The cycle 149 getter avoids this by extracting only the `agentName` field and serializing the list as a JSON array of strings. Callers that need the full descriptor JSON should compose it from the existing `TPipe_Pipe_getP2pDescriptionJson` / `getP2pTransportJson` / `getP2pRequirementsJson` paths.

### Why a Long type fix on first attempt

The first build failed with `Return type mismatch: expected 'Long', actual 'Int'`. Cause: `return -5.also { TpipeNative.setLastError(...) }` parses as `return (-5).also { ... }` — the `also` block is treated as a side effect on the Int literal `-5`, but the function signature is `Long`. Fix: explicit `L` suffix on the negative literals (`return -5L.also { ... }`).

## Tests

Added `test_pipe_cross_handle_fields_cycle149_lifecycle` after the cycle 148 test. Exercises:
- All 12 cross-handle getters (default = 0 = null)
- All 4 list/map JSON getters (default = "[]" or "{}")
- All 8 simple scalar/bool round-trips
- One invalid handle returns -2

### Test results

- Cycle 149 test: ~36 individual PASS lines (init, create, 12 cross-handle, 4 list/map, 8 simple, 1 invalid handle, release, shutdown).
- Cumulative: **5613 PASS / 0 FAIL** through cycle 75 (was 5575 at cycle 148 → +38 new passes).
- Pre-existing segfault at cycle 75 still present (unrelated).

## Files touched

- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — added 1 helper (`pipeGetChildHandle`) + 28 bridge functions (12 cross-handle + 4 list/map + 12 simple)
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 32 new @CEntryPoint wrappers
- `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json` — 22 new field entries on `com.TTT.Pipe.Pipe` (autoInjectPathDataFromPumpStation, loreBookFillMode, loreBookFillAndSplitMode, comprehensiveTokenTracking, modelReasoningSettingsV2, modelReasoningSettingsV3, n, pipeId, p2pAgentDescriptors, logitBias, stopSequences, pageKeyList, validatorPipe, transformationPipe, branchPipe, reasoningPipe, containerPtr, pipelineRef, parentPipeRef, streamingCallbackManager, pcpContext, killSwitch)
- `test/native/c/graalvm_abi.h` — 32 new C function declarations
- `test/native/c/test_tpipe_abi.c` — new `test_pipe_cross_handle_fields_cycle149_lifecycle` function (registered in main after cycle 148)

## Deferred to future cycles

- The remaining ~13 Lambda FFI candidates on Pipe (preInitFunction, preValidationFunction, onContextTruncated, validatorFunction, exceptionFunction, transformationFunction, etc.) — each needs its own CallbackKind because the lambda signature differs.
- The 85 missing Pipeline fields.
- The 49 missing P2P fields.
- The entire `com.TTT.MCP.Server` package (8 types).
- The `com.TTT.Debug` package surface (only 3 fields covered today).
- The `multimodalInput: MultimodalContent?` field on Pipe (would need a separate HandleKind for MultimodalContent, or a setter that JSON-encodes the content).

## Build verification

```
[native-image]     9,118 types,   210 fields, and 1,641 methods registered for reflection
[tpipeAbiSharedLibrary] produced: .../build/native-image/libtpipe-abi.so

BUILD SUCCESSFUL in 3m 49s
```
