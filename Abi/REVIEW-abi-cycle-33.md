# Cycle 33 — Manifold bindings mutate

## Goal

Ship the Manifold mutator methods that the C side needs to compose
a Manifold from native code: addWorker / addWorkerPipeline /
setManagerPipeline / setSummaryPipeline / addP2pAgentName /
setP2pAgentNamesJson.

## New symbols (6)

| C symbol | Bridge method | Source |
|----------|---------------|--------|
| `TPipe_Manifold_addWorkerHandle` | `manifoldAddWorkerHandle` | `Manifold.addWorker(component, desc, req, name)` |
| `TPipe_Manifold_addWorkerPipelineHandle` | `manifoldAddWorkerPipelineHandle` | `Manifold.addWorkerPipeline(pipeline)` |
| `TPipe_Manifold_setManagerPipelineHandle` | `manifoldSetManagerPipelineHandle` | `Manifold.setManagerPipeline(pipeline)` |
| `TPipe_Manifold_setSummaryPipelineHandle` | `manifoldSetSummaryPipelineHandle` | `Manifold.setSummaryPipeline(pipeline)` |
| `TPipe_Manifold_addP2pAgentName` | `manifoldAddP2pAgentName` | `Manifold.addP2pAgentNames(name)` |
| `TPipe_Manifold_setP2pAgentNamesJson` | `manifoldSetP2pAgentNamesJson` | `Manifold.setP2pAgentNames(list)` |

## Source mods

None. All access via existing public methods on `com.TTT.Pipeline.Manifold`.

## Findings during implementation

1. **`Manifold.setManagerPipeline` has a built-in constraint.** It
   walks the supplied pipeline's pipes and requires that at least
   one pipe has `jsonOutput == examplePromptFor(AgentRequest::class)`.
   An empty `TPipe_Pipeline_create()` has no pipes, so the call
   throws `"No pipe in the manager pipeline can make agent calls."`
   and the bridge returns -1 (UNKNOWN). The C test asserts this
   expected failure and documents the constraint. Real users of this
   ABI would pre-populate the manager pipeline with a pipe that has
   its `jsonOutput` set to the AgentRequest schema — the same
   constraint that the Kotlin DSL enforces.

2. **Handle resolution without a kind check.** `addWorkerHandle` and
   `addWorkerPipelineHandle` accept a handle of any kind whose target
   is a `P2PInterface` (or `Pipeline`). The bridge uses
   `HandleRegistry.lookup(TpipeHandle.fromRaw(raw))` directly
   instead of `TpipeNative.resolveHandle(handle, expected)` (which
   enforces a single expected kind) so the same call accepts a
   Pipeline, Junction, Manifold, PumpStation, etc.

3. **Strict -5 for malformed inputs.** The bridge returns -5
   (INVALID_ARGUMENT) explicitly when `Util.deserialize` returns
   null on a malformed descriptor/requirements/agent-names JSON
   string. The earlier `?.let { ... }` form silently swallowed
   parse failures and passed null through to `addWorker`. Cycle 33
   fails loud instead.

## Test results

**Cycle 33 isolated**: 28 / 28 PASS

**Full suite, with pcp_thread_pool enabled**: 894 / 894 PASS
(was 866 / 866 before cycle 33; +28 from cycle 33)

## Exported-symbol count

- Cycle 32: 449 TPipe_* symbols
- Cycle 33: 455 TPipe_* symbols (+6)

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
| 33    | 6           | 894 / 894      |

**Total: 455 TPipe_* symbols, 894 / 894 tests passing.**

## Next (cycle 34+)

Cycle 33 closes the Manifold surface. Remaining work, roughly by ROI:

1. **ContextBank full CRUD** (~6 symbols) — lorebook add/remove/clear
   at the bank level beyond the cycle 20 evict path. Small.

2. **Pipe prompt settings accessors** (~22 symbols) — `userPromptSize`,
   `maxTokens`, `reasoningBudget`, `subtractReasoningFromInput`,
   `allowUserPromptTruncation`, `preserveJsonInUserPrompt`,
   `compressUserPrompt`, `truncateContextWindowAsString`,
   `preserveTextMatches`, `truncationMethod`, `pageWeights`,
   `reserveEmptyPageBudget` — all via reflection on Pipe's protected
   fields. Medium.

3. **P2P_RECURSIVE methods** — most require the suspend-callback
   bridge (`setStreamingCallbackRecursive`, `abortRecursive`,
   `enableStallDetectorRecursive`, `enablePipeTimeoutRecursive`).
   Skip until the callback bridge lands.

4. **Junction + DistributionGrid bindings mutate** — `addPeer`,
   `addPeerDescriptor`, `replacePeer`, `setRouter`, `setWorker`,
   `addBootstrapRegistry`, `addBootstrapCatalogSource`. ~8 symbols.
   Same pattern as cycle 33.

5. **Suspend-callback bridge** — the largest unblocker. ~30 symbols
   for StreamingCallbackBuilder, ProviderInterface, PcpStdioExecutor,
   P2PGlobalAuthMechanism, KillSwitch.onTripped.
