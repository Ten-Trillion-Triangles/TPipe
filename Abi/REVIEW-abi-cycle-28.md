# Cycle 28 — Pipe runtime state + settings

## Goal

Ship the per-Pipe runtime-state accessors and the prompt-settings
accessors that were left out of cycles 21 and 26. All access is via
reflection on private/protected fields of the Pipe class — no new
public methods on Pipe.kt are needed.

## New symbols (33)

### Runtime state — read (8)

| C symbol | Bridge method | Source |
|----------|---------------|--------|
| `TPipe_Pipe_getInputTokens` | `pipeGetInputTokens` | `pipe.pipeTokenUsage.inputTokens` |
| `TPipe_Pipe_getOutputTokens` | `pipeGetOutputTokens` | `pipe.pipeTokenUsage.outputTokens` |
| `TPipe_Pipe_getTotalInputTokens` | `pipeGetTotalInputTokens` | `pipe.pipeTokenUsage.totalInputTokens` |
| `TPipe_Pipe_getTotalOutputTokens` | `pipeGetTotalOutputTokens` | `pipe.pipeTokenUsage.totalOutputTokens` |
| `TPipe_Pipe_getChildPipeTokensJson` | `pipeGetChildPipeTokensJson` | `pipe.pipeTokenUsage.childPipeTokens` (JSON) |
| `TPipe_Pipe_getContentCopyJson` | `pipeGetContentCopyJson` | (returns -2: not retained on Pipe) |
| `TPipe_Pipe_getCachedInput` | `pipeGetCachedInput` | `pipe.getCachedInput()` |
| `TPipe_Pipe_getUsageBreakdown` | `pipeGetUsageBreakdown` | `pipe.pipeTokenUsage.getUsageBreakdown()` |
| `TPipe_Pipe_calculateAvailableContext` | `pipeCalculateAvailableContext` | `pipe.tokenBudgetSettings.calculateAvailableContext()` (returns -5 if null) |
| `TPipe_Pipe_isReasoningPipe` | `pipeIsReasoningPipe` | `pipe.isReasoningPipe()` |
| `TPipe_Pipe_getContextWindowHandle` | `pipeGetContextWindowHandle` | wraps `pipe.getContextWindowObject()` as a `ContextWindow` handle |
| `TPipe_Pipe_getMiniBankHandle` | `pipeGetMiniBankHandle` | wraps `pipe.getMiniContextBankObject()` as a `MiniBank` handle |
| `TPipe_Pipe_getParentPipe` | `pipeGetParentPipe` | wraps `pipe.getParentPipe()` as a `Pipe` handle (0L if null) |
| `TPipe_Pipe_getPipeRoleOrdinal` | `pipeGetPipeRoleOrdinal` | `pipe.pipeRole.ordinal` (returns -5 if null) |
| `TPipe_Pipe_getPipeTimeout` | `pipeGetPipeTimeout` | `pipe.pipeTimeout` (returns Long) |
| `TPipe_Pipe_getEnablePipeTimeout` | `pipeGetEnablePipeTimeout` | `pipe.enablePipeTimeout` |
| `TPipe_Pipe_getApplyTimeoutRecursively` | `pipeGetApplyTimeoutRecursively` | `pipe.applyTimeoutRecursively` |
| `TPipe_Pipe_isDisabled` | `pipeIsDisabled` | `pipe.disablePipe` |
| `TPipe_Pipe_getConverseRole` | `pipeGetConverseRole` | `pipe.converseRole.ordinal` |
| `TPipe_Pipe_getPromptMode` | `pipeGetPromptMode` | `pipe.promptMode.ordinal` |

### Runtime state — mutate (15)

| C symbol | Bridge method | Source |
|----------|---------------|--------|
| `TPipe_Pipe_setPipeRoleOrdinal` | `pipeSetPipeRoleOrdinal` | sets `pipe.pipeRole` |
| `TPipe_Pipe_setPipeTimeout` | `pipeSetPipeTimeout` | sets `pipe.pipeTimeout` |
| `TPipe_Pipe_setEnablePipeTimeout` | `pipeSetEnablePipeTimeout` | sets `pipe.enablePipeTimeout` |
| `TPipe_Pipe_setApplyTimeoutRecursively` | `pipeSetApplyTimeoutRecursively` | sets `pipe.applyTimeoutRecursively` |
| `TPipe_Pipe_setStreamingEnabled` | `pipeSetStreamingEnabled` | calls `pipe.setStreamingEnabled(...)` |
| `TPipe_Pipe_setDisabled` | `pipeSetDisabled` | calls `pipe.setDisablePipe(...)` |
| `TPipe_Pipe_setConverseRole` | `pipeSetConverseRole` | calls `pipe.setConverseRole(...)` |
| `TPipe_Pipe_setPromptMode` | `pipeSetPromptMode` | calls `pipe.setPromptMode(...)` |
| `TPipe_Pipe_copySystemPromptToUserPrompt` | `pipeCopySystemPromptToUserPrompt` | calls `pipe.copySystemPromptToUserPrompt()` |
| `TPipe_Pipe_enableSemanticCompression` | `pipeEnableSemanticCompression` | calls `pipe.enableSemanticCompression()` |
| `TPipe_Pipe_enableSemanticDecompression` | `pipeEnableSemanticDecompression` | calls `pipe.enableSemanticDecompression()` |
| `TPipe_Pipe_applySystemPrompt` | `pipeApplySystemPrompt` | calls `pipe.applySystemPrompt()` |
| `TPipe_Pipe_addChildUsage` | `pipeAddChildUsage` | calls `pipe.pipeTokenUsage.addChildUsage(name, usage)` |
| `TPipe_Pipe_recalculateTotals` | `pipeRecalculateTotals` | calls `pipe.pipeTokenUsage.recalculateTotals()` |

### Handle-returning accessors (3) — bridge wraps existing object as a new C handle

- `TPipe_Pipe_getContextWindowHandle` → `ContextWindow` handle
- `TPipe_Pipe_getMiniBankHandle` → `MiniBank` handle
- `TPipe_Pipe_getParentPipe` → `Pipe` handle (0L if no parent)

The C side must release each returned handle independently.

## Findings during implementation

1. **`isPipeRunning` and `contentCopy` are not Pipe fields.** They appear
   on `com.TTT.Pipe.TimeoutBundle` (a data class internal to
   `PipeTimeoutManager`) and as a local variable in `Pipe.executeLocal`.
   Cycle 28 drops `TPipe_Pipe_isPipeRunning` entirely. `getContentCopyJson`
   ships as a stub that returns -2 (INVALID_HANDLE) so future cycles can
   add the real implementation without breaking the C ABI.

2. **TokenUsage aggregate math** — `com.TTT.Pipe.TokenUsage.recalculateTotals()`
   sums `child.totalInputTokens`, not `child.inputTokens`. The bridge
   sets both on the child before calling `addChildUsage` so the C-supplied
   counts flow into the parent's totals correctly. Documented in the bridge.

3. **`calculateAvailableContext` requires `tokenBudgetSettings` to be
   non-null** (the actual computation lives on that data class). On a
   fresh Pipe the field is null, so the bridge returns -5 (INVALID_ARGUMENT).
   C test asserts -5.

## Test results

**Cycle 28 isolated**: 53 / 53 PASS

**Full suite, with pcp_thread_pool enabled**: 764 / 764 PASS
(was 711 / 711 before cycle 28; +53 from cycle 28)

## Exported-symbol count

- Cycle 27: 362 TPipe_* symbols
- Cycle 28: 395 TPipe_* symbols (+33)

## Next (cycle 29+)

The Pipe surface is now well-covered. Remaining gaps ordered by ROI:

1. **Manifold read-only getters** (~10 symbols):
   `getMaxLoopIterations`, `hasLoopLimit`, `getTruncationMethod`,
   `getContextWindowSize`, `getManagerTokenBudget`,
   `isManagerBudgetControlEnabled`, `workersHaveOverflowProtection`,
   `getWorkersWithoutOverflowProtection`,
   `getPipelinesFromInterface`, `getManagerPipeline`, `getWorkerPipelines`,
   `getWorkerComponents`, `getContainerObject`, `getParentP2PInterface`.

2. **Junction + DistributionGrid read-only getters** — same pattern, ~10
   symbols each.

3. **Manifold bindings** — `addWorker`, `addParticipant`, `setRouter`,
   `setWorker`. The C side can register child components. ~6 symbols.

4. **Connector / Splitter / MultiConnector** — already exposed in cycle 13
   for paths. Add worker-set, default-path, fork-count fields. ~6 symbols.

5. **Suspend-callback bridge** — the largest unblocker. After cycle 28
   ships, the Pipe-side `addChildUsage` etc. is well-covered. The
   remaining ~30 symbols all involve a `suspend` callback parameter
   (StreamingCallbackBuilder, StreamingStallDetector instance,
   ProviderInterface, PcpStdioExecutor, P2PGlobalAuthMechanism, plus
   the `setKillSwitchWithCallback` companion to the cycle 27 setter).
