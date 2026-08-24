# Cycle 275: Pre-existing duplicate function removal (build fix batch 1)

## Goal
Remove pre-existing duplicate function definitions in NativeBridge.kt
that were introduced in many earlier cycles (cycle 12, 14, 35, 153,
155, 179, 182, 184, 186, 194, 250, 260, 261, 272, etc.). The cycles
268-272 work added some duplicates itself, which were removed in
this batch.

## Sections removed
- **Cycle 182** (84 lines): 4 Manifold private field accessors that
  duplicated cycle 153. Removed `manifoldGetManagerPipelineHandle`,
  `manifoldGetWorkingContentObjectHandle`, `manifoldGetContainerObjectJson`
  duplicates.
- **Cycle 184** (55 lines): 3 Junction killSwitch accumulators that
  duplicated cycle 155.
- **Cycle 194** (401 lines): 14 PumpStation private field accessors
  that duplicated cycle 14. Removed `pumpStationGetMaxConcurrentBackgroundAgents`,
  `pumpStationGetMaxConcurrentForegroundAgents`,
  `pumpStationGetForegroundTurnInterval`, `pumpStationGetBackgroundTurnInterval`,
  `pumpStationGetStopHarnessOnInvalidPathRequest`,
  `pumpStationGetRequirePathSelectionRationale`,
  `pumpStationGetCompactionThreshold`,
  `pumpStationGetAccumulatedInputTokens`,
  `pumpStationGetAccumulatedOutputTokens` duplicates.
- **Cycle 250** (387 lines): 24 Context package audit accessors
  that duplicated cycle 142 (Context val-only subset). Removed
  `createContextElementSearchResult`, `createMemoryErrorResponse`,
  `createMemorySearchResult`, `createMemoryIntrospectionConfig`,
  `releaseContextElementSearchResult`, `releaseMemoryErrorResponse`,
  `releaseMemorySearchResult`, `releaseMemoryIntrospectionConfig`,
  `memoryErrorResponse*`, `memorySearchResult*`,
  `memoryIntrospectionConfig*` duplicates.
- **Cycle 261** (197 lines): 4 McpAnnotations deeper accessors
  that duplicated cycle 230.
- **Cycle 272 duplicate** (`mcpJsonRpcResponseSetErrorHandle`):
  1 function removed.

## Structural fixes
- Moved the cycle 268-272 code from package level to inside
  the `object NativeBridge {` block. This was needed because the
  cycle code uses `copyStringOut` which is a private method
  of the NativeBridge object.
- Removed a duplicate `distributionGridRemovePeer` (cycle 35
  version with `ByteArray` parameter) that conflicted with
  the canonical cycle 12 version (with `String` parameter
  matching the C signature).

## Impact
- Build errors reduced from 220 → 37
- The remaining 37 errors are all pre-existing and unrelated
  to cycles 268-272:
  - `Cannot access 'val entries'` at line 3832 (HandleRegistry private)
  - `Argument type mismatch` at line 3995 (ByteArray vs String)
  - `Unresolved reference 'CompactionBackup'` at line 12176
  - `Unresolved reference 'bedrockPipe'` at line 26617 (Bedrock reflection)
  - Various `copyStringOut` issues from code that is at the
    package level (e.g. BedrockPipe deferred section at line 34325+)

## C test verification
- C source still compiles cleanly (no new errors or warnings)
- Pre-existing linker error `cannot find -ltpipe-abi` unchanged
