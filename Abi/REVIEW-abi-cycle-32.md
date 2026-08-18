# Cycle 32 — Pipeline runtime state

## Goal

Ship the Pipeline runtime-state accessors that the C side needs
after a `TPipe_Pipeline_execute` call: token-usage counters,
decision-pipe name, last-failed-pipe handle, lastError presence
flag, pipeMetaData size, and updateGlobalContext flag.

## New symbols (8)

| C symbol | Returns | Source |
|----------|---------|--------|
| `TPipe_Pipeline_getInputTokensSpent` | Int | reflection on `inputTokensSpent` |
| `TPipe_Pipeline_getOutputTokensSpent` | Int | reflection on `outputTokensSpent` |
| `TPipe_Pipeline_getDecisionPipeName` | String | reflection on `decisionPipeName` |
| `TPipe_Pipeline_getLastDecisionPipeName` | String | reflection on `lastDecisionPipeName` |
| `TPipe_Pipeline_getLastFailedPipeHandle` | handle (Pipe) / 0L | reflection on `lastFailedPipe` |
| `TPipe_Pipeline_hasLastError` | 0/1 | reflection on `lastError` |
| `TPipe_Pipeline_getPipeMetadataCount` | Int | reflection on `pipeMetaData` |
| `TPipe_Pipeline_getUpdateGlobalContext` | 0/1 | reflection on `updateGlobalContext` |

## Source mods

None. All access via reflection on private fields of the Pipeline
class.

## Findings during implementation

1. **TPipeBootstrap's two patterns.** The `pipelineGetResultText`
   method uses a different JSON-out pattern (`copyBytesToCBuffer` +
   `if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;`)
   than the rest of the file (the `readOutBuf` / `writeOutResult` /
   `TpipeAbiFeature.PIPE.not()` pattern used by the Manifold / Junction
   bridges). Cycle 32 follows the existing `pipelineGetResultText`
   pattern for the new Pipeline runtime-state methods to stay
   consistent with the file's own conventions.

2. **`lastFailedPipe` returns a wrapped handle.** When the pipeline
   has a failed pipe, the bridge allocates a new Pipe handle and
   returns the raw value. The C side releases it independently of
   the parent pipeline handle.

3. **`hasLastError` is a presence check.** `lastError` is a
   `PipeError?` data class. The bridge reflects on it and returns
   1/0. The actual error JSON is not exposed in cycle 32 (would
   require its own bridge).

## Test results

**Cycle 32 isolated**: 17 / 17 PASS

**Full suite, with pcp_thread_pool enabled**: 866 / 866 PASS
(was 849 / 849 before cycle 32; +17 from cycle 32)

## Exported-symbol count

- Cycle 31: 441 TPipe_* symbols
- Cycle 32: 449 TPipe_* symbols (+8)

## Cumulative progress since restart at `92248e19`

| Cycle | New symbols | Tests passing |
|-------|-------------|---------------|
| 1-13  | 173         | 367 / 367      |
| 14    | 50          | 447 / 447      |
| 15    | 32          | 506 / 506      |
| 16    | 16          | 539 / 539      |
| 17    | 8           | 559 / 559      |
| 18    | 17          | 590 / 590      |
| 19    | 4           | 603 / 603      |
| 20    | 12          | 608 / 608      |
| 21    | 9           | 624 / 624      |
| 22    | 7           | 643 / 643      |
| 23    | 13 (#defines) | 643 / 643     |
| 24    | 0 (audit)   | 643 / 643      |
| 25    | 18          | 643 / 643      |
| 26    | 16          | 711 / 711      |
| 27    | 0 (fix)     | 711 / 711      |
| 28    | 33          | 764 / 764      |
| 29    | 11          | 786 / 786      |
| 30    | 22          | 821 / 821      |
| 31    | 13          | 849 / 849      |
| 32    | 8           | 866 / 866      |

**Total: 449 TPipe_* symbols, 866 / 866 tests passing.**

## Next (cycle 33+)

The remaining work is roughly ordered by ROI:

1. **P2P_RECURSIVE methods** — `dispatchRecursive`, `registerRecursive`,
   `setupRecursiveCalls` on containers. ~6 symbols. Smaller scope.

2. **Manifold bindings mutate** — `addWorker` / `addParticipant` /
   `setRouter` / `setWorker` exposed as first-class handle-producing
   C calls. ~6 symbols.

3. **ContextBank full CRUD** — lorebook add/remove/clear at the bank
   level beyond the cycle 20 evict/clear path. ~6 symbols.

4. **Pipe prompt settings accessors** — `userPromptSize`, `maxTokens`,
   `reasoningBudget`, `subtractReasoningFromInput`, `allowUserPromptTruncation`,
   `preserveJsonInUserPrompt`, `compressUserPrompt`, `truncateContextWindowAsString`,
   `preserveTextMatches`, `truncationMethod`, `pageWeights`,
   `reserveEmptyPageBudget`. ~22 more symbols.

5. **Suspend-callback bridge** — the largest unblocker (~30 symbols)
   that lets the C side register a C function as a suspend callback.
   Unlocks StreamingCallbackBuilder, ProviderInterface, PcpStdioExecutor,
   P2PGlobalAuthMechanism, and KillSwitch.onTripped.
