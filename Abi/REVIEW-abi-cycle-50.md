# Cycle 50 — PumpStation setters + ConverseHistory + Junction.setSummaryAgent

## Goal

Ship the remaining primitive-typed setters on PumpStation that
earlier cycles didn't cover, plus 2 ConverseHistory basics and 1
Junction.setSummaryAgent handle-based setter. The 21 PumpStation
setters already in the C ABI from cycles 24-25 cover the high-level
tuning knobs (concurrency mode, memory mode, compaction strategy,
judge mode, path execution shape, foreground/background intervals,
safe-prune enable/threshold, etc.). This cycle ships the remaining
12 int setters, 2 double setters, 1 long setter, and 5 bool setters
on PumpStation.

## New symbols (23)

### PumpStation (20)

| C symbol | Bridge method | Source |
|----------|---------------|--------|
| `TPipe_PumpStation_setMaxCompactionAttempts` | `pumpStationSetMaxCompactionAttempts` | `setMaxCompactionAttempts(Int)` |
| `TPipe_PumpStation_setChunkTokenBudget` | `pumpStationSetChunkTokenBudget` | `setChunkTokenBudget(Int)` |
| `TPipe_PumpStation_setMaxChunks` | `pumpStationSetMaxChunks` | `setMaxChunks(Int)` |
| `TPipe_PumpStation_setMaxParallelChunks` | `pumpStationSetMaxParallelChunks` | `setMaxParallelChunks(Int)` |
| `TPipe_PumpStation_setMaxCompactionBackups` | `pumpStationSetMaxCompactionBackups` | `setMaxCompactionBackups(Int)` |
| `TPipe_PumpStation_setHybridWholeHeadroom` | `pumpStationSetHybridWholeHeadroom` | `setHybridWholeHeadroom(Double)` |
| `TPipe_PumpStation_setMaxHarnessTurns` | `pumpStationSetMaxHarnessTurns` | `setMaxHarnessTurns(Int)` |
| `TPipe_PumpStation_setMaxGoalFailAttempts` | `pumpStationSetMaxGoalFailAttempts` | `setMaxGoalFailAttempts(Int)` |
| `TPipe_PumpStation_setBlowoutThreshold` | `pumpStationSetBlowoutThreshold` | `setBlowoutThreshold(Double)` |
| `TPipe_PumpStation_setMemoryUpdateTimeoutMs` | `pumpStationSetMemoryUpdateTimeoutMs` | `setMemoryUpdateTimeoutMs(Long)` |
| `TPipe_PumpStation_setMaxBlowoutRecoveries` | `pumpStationSetMaxBlowoutRecoveries` | `setMaxBlowoutRecoveries(Int)` |
| `TPipe_PumpStation_setMaxRepairPromptTokens` | `pumpStationSetMaxRepairPromptTokens` | `setMaxRepairPromptTokens(Int)` |
| `TPipe_PumpStation_setSafePruneProtectRecentN` | `pumpStationSetSafePruneProtectRecentN` | `setSafePruneProtectRecentN(Int)` |
| `TPipe_PumpStation_setSafePruneHashWindow` | `pumpStationSetSafePruneHashWindow` | `setSafePruneHashWindow(Int)` |
| `TPipe_PumpStation_setSafePruneMaxToolArgLength` | `pumpStationSetSafePruneMaxToolArgLength` | `setSafePruneMaxToolArgLength(Int)` |
| `TPipe_PumpStation_setAsyncPathsAppendToTurnHistory` | `pumpStationSetAsyncPathsAppendToTurnHistory` | `setAsyncPathsAppendToTurnHistory(Boolean)` |
| `TPipe_PumpStation_setAsyncAgentsAppendToTurnHistory` | `pumpStationSetAsyncAgentsAppendToTurnHistory` | `setAsyncAgentsAppendToTurnHistory(Boolean)` |
| `TPipe_PumpStation_setAsyncJobsScopedToStation` | `pumpStationSetAsyncJobsScopedToStation` | `setAsyncJobsScopedToStation(Boolean)` |
| `TPipe_PumpStation_setJudgeJsonContractEnabled` | `pumpStationSetJudgeJsonContractEnabled` | `setJudgeJsonContractEnabled(Boolean)` |
| `TPipe_PumpStation_setPathSafetyJsonContractEnabled` | `pumpStationSetPathSafetyJsonContractEnabled` | `setPathSafetyJsonContractEnabled(Boolean)` |

### ConverseHistory (2)

| C symbol | Bridge method | Source |
|----------|---------------|--------|
| `TPipe_ConverseHistory_getSize` | `converseHistoryGetSize` | `ConverseHistory.history.size` |
| `TPipe_ConverseHistory_clear` | `converseHistoryClear` | `ConverseHistory.history.clear()` |

### Junction (1)

| C symbol | Bridge method | Source |
|----------|---------------|--------|
| `TPipe_Junction_setSummaryAgentHandle` | `junctionSetSummaryAgentHandle` | `Junction.setSummaryAgent(P2PInterface?)` |

`setSummaryAgent` takes a P2PInterface handle (`0L` for null). The
bridge resolves across all 8 P2PInterface handle kinds (PIPE /
PIPELINE / JUNCTION / MANIFOLD / DISTRIBUTION_GRID / SPLITTER /
CONNECTOR / MULTI_CONNECTOR) and casts the resolved target to
`P2PInterface`. This is the only cross-handle setter in the C ABI
that crosses container type boundaries.

## Source mods

None on the TPipe side. All 23 methods are public on their
respective classes.

`setRunsInBackground` and `setSuppressHistoryEmit` were
initially listed in the cycle 50 plan but **do not exist** on
PumpStation. They were removed before the build.

## Findings during implementation

1. **`setRunsInBackground` and `setSuppressHistoryEmit` don't exist
   on PumpStation.** The first build of cycle 50 failed at
   `compileKotlin` with `Unresolved reference 'setRunsInBackground'`.
   A grep over the file showed that these setters are documented in
   the cycle 39 audit notes but never made it into PumpStation.kt.
   Removed; the cycle 50 plan shrunk from 25 to 23 symbols.

2. **`setSummaryAgent` crosses handle-kind boundaries.** Unlike
   every other setter in the C ABI, the `agentHandle` parameter is
   not a `Junction` handle — it's any P2PInterface handle. The
   bridge uses `HandleRegistry.lookup(rawHandle)` (kind-agnostic)
   rather than `TpipeNative.resolveHandle(handle, expectedKind)`.
   The test creates a `Pipeline` handle and passes it as the agent;
   the cast to `P2PInterface` succeeds because Pipeline implements
   P2PInterface.

3. **`getSize`/`clear` operate on the public `history: MutableList`
   field directly.** No suspend required, no JSON serialization.
   Pure field access. Both symbols are < 10 lines of bridge code.

4. **Negative-int validation on PumpStation setters returns -5.**
   The bridge validates `value < 0` for the 12 int setters and
   rejects with `TPIPE_ERR_INVALID_ARGUMENT` before calling the
   Kotlin method. This matches the convention from cycles 41-46.

5. **`Double.NaN` is the error sentinel for double setters.**
   Following the cycle 41-46 pattern: the bridge checks
   `value.isNaN()` and returns -5. The C test uses valid
   finite values (0.5, 0.8) so this path is not exercised at
   runtime but is documented.

## Test results

```
[pump station setters cycle 50]
  PASS  12 PumpStation int setters                         rc=0 each
  PASS  setMaxCompactionAttempts(-1)                       rc=-5 (rejected)
  PASS  2 PumpStation double setters                       rc=0 each
  PASS  setMemoryUpdateTimeoutMs(30000)                    rc=0
  PASS  5 PumpStation bool setters                         rc=0 each
  PASS  invalid handle on int setter                       rc=-2
  PASS  TPipe_ConverseHistory_getSize after 2 adds         == 2
  PASS  TPipe_ConverseHistory_getSize                      == 0 after clear
  PASS  TPipe_ConverseHistory_getSize/clear (0xdeadbeef)   rc=-2
  PASS  TPipe_Junction_setSummaryAgentHandle(pipeline)     rc=0
  PASS  TPipe_Junction_setSummaryAgentHandle(0L=null)      rc=0
  PASS  TPipe_Junction_setSummaryAgentHandle(invalid)      rc=-2
```

**Full suite:** 1535 PASS / 0 FAIL. Same pre-existing teardown
segfault at the end of cycle 34 (ContextBank CRUD) still occurs
but does not affect the cycle 50 result.

## ABI symbol count

Before cycle 50: 677 TPipe_* function symbols + 284 TPIPE_* defines.
After cycle 50:  700 TPipe_* function symbols (677 + 23 new) + 284
TPIPE_* defines (unchanged).
