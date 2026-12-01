# ABI Sweep Lens Inventory

**Why this file exists.** The sweep phase reports a headline number like `9/11 lenses`. On its own
that number is unauditable: it does not say *which* two lenses were skipped, and therefore does not
say *which areas of TPipe were never examined*. A skipped lens is not a slower sweep — it is a
permanent hole, because whatever that lens was written to look for is simply never looked at, while
the run still reports a superficially healthy count. Recording the lens list durably is what makes
the count interpretable. **An area that no lens returned findings for has NOT been verified clean;
it has not been swept.** Those are different claims and must never be conflated.

Canonical definition: the `LENSES` array in `.claude/workflows/abi-modern-completion.js`.

## The 11 lenses

| # | key | Scope it is responsible for |
|---|-----|-----------------------------|
| 1 | `core-containers` | Core container layer: `src/main/kotlin/Pipeline/` (Pipeline, Manifold, Junction, Connector, Splitter, MultiConnector, DistributionGrid, PumpStation) and `src/main/kotlin/Pipe/`. Every public type, field, constructor, method, and function-typed property must be checked for C reachability (declared in header **and** implemented as a bridge entrypoint **and** exported). |
| 2 | `context-memory` | Context/memory layer: `src/main/kotlin/Context/` (ContextWindow, ContextBank, MiniBank, LoreBook, ConverseHistory), persistence backends, and the memory/truncation/summary surfaces. Includes the `deepCopy()` alias-safety contract for handles. Also: behaviour that differs between JVM and native mode. |
| 3 | `p2p-pcp` | `src/main/kotlin/P2P/` (registry, discovery, routing, authentication, interfaces, distribution envelopes) and `src/main/kotlin/PipeContextProtocol/` (Pcp, FunctionInvoker, AST validation, multi-language tool execution). Flagged highest-risk for native mode (classloaders, script engines, reflection, dynamic proxies). |
| 4 | `providers` | Provider modules: `TPipe-Bedrock/`, `TPipe-Ollama/`, `TPipe-OpenRouter/`, `TPipe-Codex/`, `TPipe-GenericOpenAI/`, `TPipe-MCP/`, `TPipe-Defaults/`, `TPipe-Tuner/`, `TPipe-TraceServer/`. |
| 5 | `agentcore` | The AgentCore surface (runtime, registry, gateway, tools, evaluation, identity, policy, payments, AG-UI, tracing). |
| 6 | `feature-toggles` | The `tpipeAbi.include` / `tpipeAbi.exclude` feature-group selection contract and physical pruning. |
| 7 | `reflection` | Reflection reachability: which parts of TPipe use reflection, and whether the GraalVM configuration makes them behave identically in JVM and native mode. |
| 8 | `callbacks` | Callback registration/invocation/reentrancy/exception/timeout/unregister/final-release for DynamicFunction and TraceSink. |
| 9 | `json-serialization` | JSON handling and the `serialize()`/`deserialize()` malformed-JSON repair paths, plus DTO state/route coverage. |
| 10 | `harness-coverage` | The C fixture and LLDB harness: which public surface has a test, which does not. |
| 11 | `jvm-gap` | Divergence between JVM-mode and native-mode behaviour anywhere in the surface. |

## Recorded sweep outcomes

### `wf_b302a364-bf1` (2026-09-25)

- **Ran: 9 of 11.** Reported `lensesRun: 9`, `rawGaps: 126`.
- **NOT SWEPT: `core-containers` (lens 1) and `context-memory` (lens 2).** Both agents were
  rejected with HTTP 429 (`your plan allows 3 running and 2 queued`) because the fan-out was
  unbounded and the account permits only 3 concurrent requests. A rejected agent resolves to
  `null`, so both holes were invisible in the result.
- **Consequence, stated plainly:** the core container layer and the context/memory layer — the two
  largest and most central surfaces in TPipe — were never examined in that cycle. The 126 raw gaps
  came from the other 9 lenses only. Any completeness claim resting on that run is limited to those
  9 areas.
- **Mitigation applied:** fan-out is now bounded to 3 (`batchParallel`), and the sweep names any
  dropped lens by key in the run result, the critic prompt, and the ledger, so a hole can no longer
  present itself as a healthy count.

### `main-8108b982` Catch-up Sweep (2026-12-01)

- **Ran: 11 of 11 lenses.** Audited all 66 commits between `0dc8d569` and `8108b982` across all 11 modules:
  - `core-containers`: Covered via Slice A (`TodoInjectionPoint`, `Pipe.preExecuteFunction`, `StateHasher`, `P2PInterface.sendMessage` + all 10 containers) and Slice B (`PumpStation` Todo/PreMemory/Force/Wait/Gateway + `SuperPath`).
  - `context-memory`: Covered via Slice A (`ContextBank.replaceTodoListSuspend` plain + scoped, `SerializedFrameEstimator`).
  - `p2p-pcp`: Covered via Slice A (`P2PInterface.sendMessage` across all 10 implementors, `FunctionRegistry.registerAlias*`, `ReasoningStream`); K2 scripting `PipeContextProtocol/scripting/*` verified clean in Native Image build.
  - `providers` & `agentcore`: Covered via Slice C (`GenericOpenAI` `MantleServiceTier`, `Ollama` OLL-A..I & embeddings, `OpenRouter` OR-A..L & catalog/info), Slice D (`GenericOpenAIPipe.enableStreaming`, `setReasoningConfig`, `OpenRouterOptions.ProviderPreferences`), and Slice E (`GenericOpenAIPipe.enableStreamingWithOptions`); `AnthropicThinkingConfig`/`AnthropicOutputConfig`/`AnthropicCacheControl` are internal request-serialization DTOs exercised via `GenericOpenAIPipe`.
  - `feature-toggles`: Verified via `core,handle,callbacks,pipe` reduced image (**1,702** exports, `0` leaked disabled-group symbols, `test_feature_selection` 12/12).
  - `reflection`, `callbacks`, `json-serialization`, `harness-coverage`, `jvm-gap`: Verified via `StateHasher` Kotlin reflection + `STRING_HANDLE_STRING` callback + `12,354/0` broad C + `6,170` LLDB smoke + Slices A/B/C/E C+LLDB (`238/238` added symbols covered in C) + full root `:test` (`2,868/0`).

## Rules for future cycles

1. A lens that returns nothing is recorded **by name** as unswept — never described as clean or
   verified, and never folded into a count that implies coverage.
2. The first thing a new cycle does is re-run the lenses named as unswept in the previous cycle's
   ledger entry. Holes, not counts, drive the next cycle's work.
3. When the lens list itself changes, update this file in the same change — a stale inventory makes
   historical ledger entries uninterpretable, which is the failure this file was created to fix.
