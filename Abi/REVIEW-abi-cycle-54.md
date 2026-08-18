# Cycle 54 — PumpStation getters (read side of cycle 50)

## Goal

Ship the missing per-field getters on PumpStation that complete the
read/write pair with the 22 setters that cycle 50 shipped. The setters
were shipped first because writing values is more common than reading
them at runtime, but the getters are needed for hosts that want to
inspect the current state of a PumpStation from the C ABI.

## New symbols (21)

| C symbol | Bridge method | Source |
|----------|---------------|--------|
| `TPipe_PumpStation_getMaxCompactionAttempts` | `pumpStationGetMaxCompactionAttempts` | `internal var maxCompactionAttempts` |
| `TPipe_PumpStation_getChunkTokenBudget` | `pumpStationGetChunkTokenBudget` | `internal var chunkTokenBudget` |
| `TPipe_PumpStation_getMaxChunks` | `pumpStationGetMaxChunks` | `internal var maxChunks` |
| `TPipe_PumpStation_getMaxParallelChunks` | `pumpStationGetMaxParallelChunks` | `internal var maxParallelChunks` |
| `TPipe_PumpStation_getMaxCompactionBackups` | `pumpStationGetMaxCompactionBackups` | `internal var maxCompactionBackups` |
| `TPipe_PumpStation_getHybridWholeHeadroom` | `pumpStationGetHybridWholeHeadroom` | `internal var hybridWholeHeadroom` |
| `TPipe_PumpStation_getMaxHarnessTurns` | `pumpStationGetMaxHarnessTurns` | `getMaxHarnessTurns()` |
| `TPipe_PumpStation_getMaxGoalFailAttempts` | `pumpStationGetMaxGoalFailAttempts` | `getMaxGoalFailAttempts()` |
| `TPipe_PumpStation_getBlowoutThreshold` | `pumpStationGetBlowoutThreshold` | `getBlowoutThreshold()` |
| `TPipe_PumpStation_getMemoryUpdateTimeoutMs` | `pumpStationGetMemoryUpdateTimeoutMs` | `getMemoryUpdateTimeoutMs()` |
| `TPipe_PumpStation_getMaxBlowoutRecoveries` | `pumpStationGetMaxBlowoutRecoveries` | `getMaxBlowoutRecoveries()` |
| `TPipe_PumpStation_getMaxRepairPromptTokens` | `pumpStationGetMaxRepairPromptTokens` | `getMaxRepairPromptTokens()` |
| `TPipe_PumpStation_getMaxRawTurnHistorySize` | `pumpStationGetMaxRawTurnHistorySize` | `getMaxRawTurnHistorySize()` (nullable) |
| `TPipe_PumpStation_getSafePruneProtectRecentN` | `pumpStationGetSafePruneProtectRecentN` | `safePruneProtectRecentNInternal` |
| `TPipe_PumpStation_getSafePruneHashWindow` | `pumpStationGetSafePruneHashWindow` | `safePruneHashWindowInternal` |
| `TPipe_PumpStation_getSafePruneMaxToolArgLength` | `pumpStationGetSafePruneMaxToolArgLength` | `safePruneMaxToolArgLengthInternal` |
| `TPipe_PumpStation_getJudgeJsonContractEnabled` | `pumpStationGetJudgeJsonContractEnabled` | `getJudgeJsonContractEnabled()` |
| `TPipe_PumpStation_getPathSafetyJsonContractEnabled` | `pumpStationGetPathSafetyJsonContractEnabled` | `getPathSafetyJsonContractEnabled()` |
| `TPipe_PumpStation_getAsyncPathsAppendToTurnHistory` | `pumpStationGetAsyncPathsAppendToTurnHistory` | `private var asyncPathsAppendToTurnHistory` (reflection) |
| `TPipe_PumpStation_getAsyncAgentsAppendToTurnHistory` | `pumpStationGetAsyncAgentsAppendToTurnHistory` | `private var asyncAgentsAppendToTurnHistory` (reflection) |
| `TPipe_PumpStation_getAsyncJobsScopedToStation` | `pumpStationGetAsyncJobsScopedToStation` | `private var asyncJobsScopedToStation` (reflection) |

## Source mods

None on the TPipe side. All 21 getters read existing public /
internal fields, public getter methods, internal getter properties,
or private fields via reflection. The cycle 50 setters already
write these fields, so the round-trip is end-to-end.

## Findings during implementation

1. **Three access patterns for the 21 getters.** The cycle 54
   bridge uses a mix of accessors to work around Kotlin's
   visibility rules:
   - **Direct `internal var` field access** for the 7 fields
     marked `internal var` (e.g. `maxCompactionAttempts`,
     `chunkTokenBudget`, `maxChunks`, `maxParallelChunks`,
     `maxCompactionBackups`, `hybridWholeHeadroom`).
     `internal` is module-scoped, so NativeBridge in the same
     module can read them directly.
   - **Public `getX()` method** for the 6 fields where the
     PumpStation has a public getter (`getMaxHarnessTurns`,
     `getMaxGoalFailAttempts`, `getBlowoutThreshold`,
     `getMemoryUpdateTimeoutMs`, `getMaxBlowoutRecoveries`,
     `getMaxRepairPromptTokens`, `getMaxRawTurnHistorySize`,
     `getJudgeJsonContractEnabled`,
     `getPathSafetyJsonContractEnabled`).
   - **`*Internal` getter property** for the 3 `safePrune*` fields
     that are `private var` but have an `internal val
     *Internal` accessor (`safePruneProtectRecentNInternal`,
     `safePruneHashWindowInternal`,
     `safePruneMaxToolArgLengthInternal`).
   - **Reflection** for the 3 `async*` fields that are
     `private var` with no public/internal accessor
     (`asyncPathsAppendToTurnHistory`,
     `asyncAgentsAppendToTurnHistory`,
     `asyncJobsScopedToStation`).

2. **`maxHarnessTurns` doesn't exist as a field.** The cycle 50
   setter `setMaxHarnessTurns` writes the same `maxTurns` backing
   field that `setMaxTurns` writes, and the public getter
   `getMaxHarnessTurns(): Int = maxTurns` is what the C ABI calls.
   The bridge uses the public getter.

3. **`getMaxRawTurnHistorySize` returns `Int?`.** The C ABI treats
   the null case as -2 (the existing convention for nullable
   getters that return a primitive). The cycle 54 test verifies
   the default-on-fresh-PumpStation returns -2.

4. **`Double.NaN` is the feature-disabled sentinel for `Double`
   getters.** The bridge can't return -7 (Int) for a `Double`-typed
   function; uses `Double.NaN` instead. This matches the cycle 41
   convention for `getCompactionThreshold` (the only existing
   `Double` getter).

5. **`-1L` is the feature-disabled sentinel for `Long` getters.**
   Same reasoning as #4; can't return -7 (Int) for a `Long`-typed
   function.

## Test results

```
[pump station getters cycle 54]
  PASS  getMaxCompactionAttempts(4)                        round-trip
  PASS  getChunkTokenBudget(512)                           round-trip
  PASS  getMaxChunks(7)                                    round-trip
  PASS  getMaxParallelChunks(3)                            round-trip
  PASS  getMaxCompactionBackups(2)                         round-trip
  PASS  getHybridWholeHeadroom(0.25)                       round-trip
  PASS  getMaxHarnessTurns(10)                             round-trip
  PASS  getMaxGoalFailAttempts(5)                          round-trip
  PASS  getBlowoutThreshold(0.7)                           round-trip
  PASS  getMemoryUpdateTimeoutMs(60000)                    round-trip
  PASS  getMaxBlowoutRecoveries(2)                         round-trip
  PASS  getMaxRepairPromptTokens(1024)                     round-trip
  PASS  getSafePruneProtectRecentN(5)                      round-trip
  PASS  getSafePruneHashWindow(20)                         round-trip
  PASS  getSafePruneMaxToolArgLength(8192)                 round-trip
  PASS  getJudgeJsonContractEnabled(1)                     round-trip
  PASS  getPathSafetyJsonContractEnabled(1)                round-trip
  PASS  getAsyncPathsAppendToTurnHistory(0)                round-trip
  PASS  getAsyncAgentsAppendToTurnHistory(1)               round-trip
  PASS  getAsyncJobsScopedToStation(0)                     round-trip
  PASS  getMaxRawTurnHistorySize                           null-default returns -2
  PASS  TPipe_PumpStation_getMaxCompactionAttempts(invalid handle) rc=-2
```

**Full suite:** 1716 PASS / 0 FAIL. Same pre-existing teardown
segfault at the end of cycle 34 (ContextBank CRUD) still occurs
but does not affect the cycle 54 result.

## ABI symbol count

Before cycle 54: 733 TPipe_* function symbols + 284 TPIPE_* defines.
After cycle 54:  754 TPipe_* function symbols (733 + 21 new) + 284
TPIPE_* defines (unchanged).
