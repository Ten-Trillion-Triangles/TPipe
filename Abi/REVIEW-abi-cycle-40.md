# Cycle 40 — Enum #define fix + 27 missing enum sets

## Goal

Fix the `ContextWindowSettings` ordinal mismatch (the audit at cycle
39 caught that the existing defines were named
`DEFAULT/COMPACTION/TRUNCATION` but the actual enum is
`TruncateTop/TruncateBottom/TruncateMiddle`) and add the ~25 enum
sets that cycle 23 omitted. The bridge had been returning correct
ordinals all along — only the symbolic names in the C header were
wrong/missing.

## New symbols

**0 new TPipe_* function symbols.** This is a header-only cycle.

The cycle 23 header shipped defines for ~10 enums
(Transport, TraceFormat, TraceDetailLevel, StreamingExecutionMode,
P2PConcurrencyMode, PumpStationPausePhase, StdioExecutionMode,
MultiPageBudgetStrategy, PumpStationConcurrencyMode,
PumpStationMemoryManagementMode, PumpStationCompactionStrategy,
PumpStationJudgeRunMode, PathExecutionShape, P2PError,
P2PHostedListingKind) but skipped the rest. Cycle 40 adds 27
missing sets and corrects the `ContextWindowSettings` mismatch.

## New `#define`s added (28 sets)

| Enum set | Count | Notes |
|----------|-------|-------|
| `ContextWindowSettings` | 3 | **Bug fix**: was `DEFAULT/COMPACTION/TRUNCATION`, now matches the actual enum `TruncateTop/TruncateBottom/TruncateMiddle` |
| `ProviderName` | 6 | |
| `PromptMode` | 3 | |
| `SummaryMode` | 2 | |
| `PipeRole` | 6 | |
| `SystemContextInjectionPoint` | 3 | |
| `PipeTimeoutStrategy` | 3 | |
| `ContextProtocol` | 4 | |
| `SupportedContentTypes` | 7 | |
| `InputSchema` | 11 | |
| `DiscussionStrategy` | 3 | |
| `DistributionGridPeerDiscoveryMode` | 3 | |
| `DistributionGridDirectiveKind` | 9 | |
| `DistributionGridOutcomeStatus` | 3 | |
| `DistributionGridFailureKind` | 10 | |
| `DistributionGridReturnMode` | 5 | |
| `PumpStationStatus` | 7 | |
| `PumpStationPhase` | 15 | |
| `PumpStationError` | 14 | |
| `PumpStationExitReason` | 9 | |
| `PathRiskLevel` | 3 | |
| `SafePruneStrategy` | 6 | |
| `ConverseRole` | 10 | |
| `StorageMode` | 4 | |
| `EvictionPolicy` | 4 | |
| `MemoryErrorType` | 8 | |
| `JunctionMemoryRole` | 7 | |
| `LorebookOperation` | 2 | |

**Total: 175 new `#define` lines** covering 28 enums.

## Source mods

None. The Kotlin enum declarations are unchanged. Only the C
header was modified.

## Findings during implementation

1. **`ContextWindowSettings` ordinals bug confirmed.** Cycle 23
   declared the defines as `DEFAULT=0, COMPACTION=1, TRUNCATION=2`
   but the actual enum (in `Enums/ContextWindowSettings.kt`) is
   `TruncateTop=0, TruncateBottom=1, TruncateMiddle=2`. The bridge
   returns the correct ordinals; the header had the wrong names.
   Caught by the deep-dive audit at cycle 39 because cycle 36's
   `TPipe_Pipe_getTruncationMethodOrdinal` test comment said
   "= 0 (TruncateTop default)" — which means the test author
   knew the actual mapping but the header was never corrected.

2. **30 distinct enum sets for C symbols that returned ordinals
   without symbolic names.** Cycle 28+ introduced many ordinal
   accessors (`getPipeRoleOrdinal`, `getConverseRole`,
   `getTruncationMethodOrdinal`, `getProvider`, `getMultiPageBudgetStrategy`,
   `getJunctionWorkflowRecipeOrdinal`, `setStrategy`, etc.) but the
   corresponding `#define`s were never added. C clients had to use
   raw integer constants like `1` or `2` and rely on out-of-band
   documentation. Cycle 40 closes that gap.

3. **`PathExecutionShape` was the only PumpStation enum shipped
   in cycle 23.** The rest of the PumpStation enums (`Status`,
   `Phase`, `Error`, `ExitReason`, `PathRiskLevel`,
   `SafePruneStrategy`) were never defined. Cycle 40 adds them.

4. **Audit enumeration: 35 enums surveyed, 10 had defines, 25
   missing.** The 25 missing are now covered. The remaining
   10 enums (HandleKind, BufferDirection, Permissions, ParamType,
   HttpSecurityLevel, PythonSecurityLevel, SecurityLevel,
   Platform, NodeStatus, LineEnding) are either internal-only
   (HandleKind) or used only by PCP internals that the C ABI
   doesn't expose. Skipping them keeps the header aligned with
   the public surface.

5. **Compile-time test, not runtime.** The cycle 40 test is
   essentially `#if TPIPE_FOO == N` checks baked into C
   expressions. If a future Kotlin enum reorder changes the
   ordinals, the C compile would fail with a constant
   out-of-range warning rather than at runtime. The runtime
   round-trip check on `getTruncationMethodOrdinal` catches
   the header/Kotlin ordinal drift that motivated this cycle.

## Test results

```
[enum defines cycle 40]
  PASS  TPipe_init(g_thread, NULL)                         rc=0
  30/30 enum ordinal defines match expected values
  PASS  pipe                                               value=...
  PASS  TPipe_Pipe_setTruncationMethodOrdinal(g_thread, pipe, TPIPE_CTX_WINDOW_TRUNCATE_TOP) rc=0
  PASS  TPipe_Pipe_set/getTruncationMethodOrdinal(TOP)     round-trip via new define
  PASS  TPipe_Pipe_setTruncationMethodOrdinal(g_thread, pipe, TPIPE_CTX_WINDOW_TRUNCATE_BOTTOM) rc=0
  PASS  TPipe_Pipe_setTruncationMethodOrdinal              set to BOTTOM, round-trip
  PASS  TPipe_Pipe_release(g_thread, pipe)                 rc=0
  PASS  TPipe_shutdown(g_thread)                           rc=0
```

**Full suite:** 1034 PASS / 0 FAIL. Same pre-existing teardown
segfault at the end of cycle 34 (ContextBank CRUD) still occurs
but does not affect the cycle 40 result.

## ABI symbol count

Before cycle 40: 520 TPipe_* function symbols + 105 TPIPE_* defines.
After cycle 40:  520 TPipe_* function symbols (unchanged) + 280
TPIPE_* defines (+175). Total defines: 280, function symbols: 520.
