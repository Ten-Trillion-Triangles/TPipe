# PumpStation

> 💡 **Tip:** **PumpStation** is TPipe's runtime agentic harness. It drives a judge → dispatch → path → memory cycle over multiple turns, routes through named `PathObject` units, and applies memory management, lorebook, DITL hooks, and a per-turn `KillSwitch` to keep the loop bounded and observable.


## Table of Contents
- [What PumpStation Is](#what-pumpstation-is)
- [When to Use It](#when-to-use-it)
- [Architecture at a Glance](#architecture-at-a-glance)
- [Agent Contracts](#agent-contracts)
  - [The Judge Agent Contract](#the-judge-agent-contract)
  - [The Dispatch Agent Contract](#the-dispatch-agent-contract)
  - [The Path Execution Contract](#the-path-execution-contract)
  - [The Goal Agent Contract](#the-goal-agent-contract)
  - [The Post-Goal Agent Contract](#the-post-goal-agent-contract)
  - [The Health Agent Contract](#the-health-agent-contract)
  - [The Path-Safety Agent Contract](#the-path-safety-agent-contract)
  - [The Lorebook Agent Contract](#the-lorebook-agent-contract)
  - [The Summary Agent Contract](#the-summary-agent-contract)
- [Prompt Transport and Latest Output](#prompt-transport-and-latest-output)
- [Implementation Plan Guidance](#implementation-plan-guidance)
- [PathObject and PathRequest](#pathobject-and-pathrequest)
- [DSL Builder](#dsl-builder)
- [DSL Block Reference](#dsl-block-reference)
- [Execution Flow: The Two-Scope Loop](#execution-flow-the-two-scope-loop)
- [Phase Reference](#phase-reference)
- [Memory Management](#memory-management)
- [Concurrency Modes](#concurrency-modes)
- [DITL Hooks](#ditl-hooks)
  - [Pre-Memory Hook](#pre-memory-hook)
- [Path Risk Levels](#path-risk-levels)
- [Loop Guards](#loop-guards)
- [Reserve Paths](#reserve-paths)
- [Super Paths](#super-paths)
- [Async Substrate](#async-substrate)
- [Wait / Join: Suspending the Main Loop](#wait--join-suspending-the-main-loop)
- [Stash, Snapshots, and Pause/Resume](#stash-snapshots-and-pauseresume)
- [Force Flags](#force-flags)
- [Gateway System](#gateway-system)
- [Tracing Support](#tracing-support)
- [Kill Switch Integration](#kill-switch-integration)
- [P2P Integration](#p2p-integration)
- [Common Startup Failures](#common-startup-failures)
- [Best Practices](#best-practices)
- [Cross-References](#cross-references)


## What PumpStation Is

`PumpStation` is a runtime agentic harness — a class that drives an LLM-powered loop over multiple turns. Each turn runs a judge, a dispatch, and a path; between turns the harness updates memory, fires background agents, and (optionally) compacts the conversation history.

The contract surface is wide but the build surface is narrow. PumpStation auto-injects system prompts when the developer does not supply them, reads `MultimodalContent` flags for loop control, and treats `PathObject` as the only thing the dispatch agent can call. There are no mandatory JSON contracts the developer must remember to inject — the harness surfaces the prompts for the agents it owns (judge, dispatch, goal, path-safety, health, lorebook, summary) and auto-injects the path descriptor protocol into the dispatch pipe.

PumpStation implements `P2PInterface`. A pump station can sit inside another pump station as a path's internal agent, and a path can be exposed to the wider P2P registry for distributed dispatch.


## When to Use It

Use `PumpStation` when:

- The task is non-trivial and may require multiple LLM calls to complete
- You want an LLM to decide which step to take next, rather than a fixed state machine
- You want the harness to manage context overflow, memory compaction, and lorebook selection for you
- You want a unified kill switch and tracing surface across the agent loop
- You need path-safety validation or goal-validation (Ralph-loop) semantics

**Don't use it** when:

- A single LLM call is enough — use a plain `Pipeline` or `Pipe`
- The control flow is fully deterministic — use a `Manifold` (state machine) or `Junction` (workflow recipes)
- The agents live on different machines and need registry discovery — use `DistributionGrid`


## Architecture at a Glance

The runtime has two scopes. The outer loop (`runHarnessLoop`) drives turns via `while ((maxTurns <= 0 || turnIndex < maxTurns) && status == Running)` (`maxTurns <= 0` disables the turn cap for unlimited turns), calling the inner cycle (`runTurn`) each iteration, then runs finalization once. The inner cycle runs the per-turn phases (health, judge, dispatch, path, gateway, foreground agents, background agents, memory update, compaction) and returns `Continue` or `Halt(reason)`. A separate transition phase, `runExitFlow`, runs goal validation when the judge says the task is complete or a path signals pass.

```
┌────────────────────────────────────────────────────────────────────────┐
│  runHarnessLoop (outer)                                                │
│                                                                        │
│  runPreInitPhase(content)                  ← ONCE                      │
│  while (maxTurns <= 0 || turnIndex < maxTurns) {                       │
│      runTurn()                            ← inner cycle               │
│          healthCheck → judge → dispatch → path → gateway → fg agents    │
│            → bg agents → memory update → compaction                    │
│          return TurnResult.Continue | Halt(reason)                     │
│  }                                                                     │
│  runFinalizationPhase()                    ← ONCE, returns content    │
└────────────────────────────────────────────────────────────────────────┘
```

The path flow itself:

```
input → preInit → JUDGE → DISPATCH → PathObject → postGenerate → pathValidation
         ↑                                                              ↓
         ←←←←←←←←←←←←←←←← loop ←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←←
                       background:
                       lorebookAgent (mutex-queued)
                       summaryAgent  (mutex-queued)
```

Per-turn, the harness (in order):

1. Refreshes agent instances, system prompts, and propagated settings
2. Runs the optional `healthAgent` if forced, interval or error-ratio is exceeded, built-in `pathLoopDetection` detects a loop, or `healthTriggerFunction` returns a reason
3. Runs the `judgeAgent` (or skips it in FlagTriggered mode without a flag)
4. If the judge says complete or terminates, transitions to `runExitFlow`
5. Runs the `dispatchAgent` and parses a `PathRequest`
6. Repairs malformed dispatch output up to `failurePolicy.maxDispatchRepairAttempts` times
7. Resolves the path by name (case-insensitive across `pathList` and `reservePaths`)
8. Enforces loop guards (consecutive same path, total calls per path)
9. For medium/high risk paths, runs the path-safety gate
10. Emits `PathSelected`/`PathSafetyStarted`/`PathStarted` events
11. Calls `PathObject.execute` (PCP function, execution function, internal agent, or agent builder — in priority order)
12. Reads the path's token usage; folds it into the station accumulator; runs the per-path kill switch
13. Runs the `pathValidationFunction` DITL hook
14. Runs the `pathTransformationFunction` DITL hook
15. Appends the transformed result to `turnHistory` and `rawTurnHistory`
16. Records the result in `taskState.lastPathResult` and `taskState.latestContent`
17. Checks `passPipeline` / `terminatePipeline` flags on the path's result
18. Prunes turn history if `maxTurnHistorySize > 0` and `turnHistory` exceeds `maxTurnHistorySize` (`<= 0` disables count-based pruning)
19. Runs the gateway phase when a gateway was requested, and applies any stage reconfiguration
20. Runs the foreground (Blocking) harness agent slots
21. Queues background (Async) harness agent slots on the station-scoped `asyncScope` (coroutine scope owned by the harness; cancelled by `cancelAsyncJobs` at finalization)
22. Runs the memory update phase (queues lorebook + summary if interval hit or fill pressure)
23. Runs the compaction phase
24. Returns `Continue`

On the next turn, the judge phase starts by calling `drainPendingAsyncResults()`, which merges any `PendingTurnEntry` items produced by async paths or async harness agents during the previous turn into `turnHistory` in monotonic `seq` order, then emits one `AsyncTurnAppended` event per merged entry. The finalization phase performs a second drain immediately before cancelling `asyncScope`.

Context blowout detection runs at every phase boundary. The kill switch check runs after each judge, dispatch, and path phase.


## Agent Contracts

PumpStation owns up to seven distinct agents. Each one has a contract — what it receives as input, what it must output, and how the harness interprets its output. The contracts are documented individually below; the consolidated reference (with field-level JSON schemas) is in **[PumpStation Magic Contracts](../core-concepts/pumpstation-magic-contracts.md)**.

All seven agent slots are optional. A pump station with no judge, no path-safety agent, and no goal agent still runs — it relies on `passPipeline` / `terminatePipeline` flags on path results to exit. The harness emits a `HarnessWarning` event with `code = NoExitSignalConfigured` when **none** of the legitimate exit mechanisms are wired (see [Pre-Init Advisory](#pre-init-advisory) below).

### The Judge Agent Contract

**Type:** `Pipeline?`
**Location:** `PumpStation.judgeAgent` / `setJudgeAgent(...)` / `PumpStationBuilder.judgeAgent`
**Default prompt:** `DEFAULT_JUDGE_PROMPT` in `Pipeline/PumpStationDefaults.kt`

**What the judge receives:**

A `MultimodalContent` built by `buildTurnContent()` (see `Pipeline/PumpStationHelpers.kt:899`). The text carries `turnSummary` (if non-blank) prefixed to a phase-specific question, currently `"Is the task complete? Decide based on the conversation history."` for the Judge phase. History transport is controlled by `historyTransport`; `TextOnly` serializes history into `content.text`, `ContextOnly` attaches it to `context.converseHistory`, and `TextAndContext` carries both forms. The `miniBankContext` is the current `miniBank`. The `metadata` map contains `taskState`, `phase`, `turnIndex`, `runId`, `isInitialTurn`, and `visiblePaths`.

**What the judge must output:**

By default, JSON matching the schema documented in `DEFAULT_JUDGE_PROMPT`:

```json
{
  "isComplete": boolean,
  "shouldTerminate": boolean,
  "reason": string
}
```

`isComplete: true` transitions the harness into the goal-validation exit flow. `shouldTerminate: true` halts the harness immediately with `PumpStationExitReason.TerminateSignal` — there is no goal gate on this path.

The harness parses the JSON via `parseJudgeVerdict` (`Pipeline/PumpStationHelpers.kt:476`). On parse failure, an empty verdict is returned (treated as `isComplete: false`).

**Flag-based override (no JSON):**

The judge can drive the loop entirely via `MultimodalContent` flags. Set `setJudgeJsonContractEnabled(false)` (or `judgeJsonContractEnabled = false` in the DSL). With the JSON contract disabled, the parser is skipped and the verdict comes solely from the flag check:

- `terminatePipeline = true` → `shouldHalt = true`, exit with `TerminateSignal`
- `passPipeline = true` → `isComplete = true`, enter goal validation
- neither set → continue

`JudgeVerdict` is a `data class` defined in `Pipeline/PumpStationModels.kt`:

```kotlin
data class JudgeVerdict(
    val isComplete: Boolean = false,
    val shouldTerminate: Boolean = false,
    val shouldHalt: Boolean = false,
    val reason: PumpStationExitReason? = null
) {
    companion object {
        fun empty(): JudgeVerdict = JudgeVerdict()
    }
}
```

**Judge run mode (FlagTriggered):**

Set `setJudgeRunMode(PumpStationJudgeRunMode.FlagTriggered)`. The judge is skipped on every turn except turns where `requestJudgeNextTurn()` was called. The flag is one-shot — the judge clears it after consuming. A path's `setExecutionFunction` typically calls `station.requestJudgeNextTurn()` when it believes the task is done, deferring the cost of judge LLM calls to the turns that actually need them.

In `FlagTriggered` mode, `maxTurns` is the only turn-count safety net if the dispatch agent never signals. Set it conservatively, or if you set `maxTurns <= 0` (unlimited), pair it with a `KillSwitch` and a reliable exit path.

### The Dispatch Agent Contract

**Type:** `Pipeline?` (required — `P2PInitInternal` throws if `dispatchAgent` is not a `Pipeline`)
**Location:** `PumpStation.dispatchAgent` / `setDispatchAgent(...)` / `PumpStationBuilder.dispatchAgent`
**Default prompt:** `DEFAULT_DISPATCH_PROMPT` in `Pipeline/PumpStationDefaults.kt`

**What the dispatch agent receives:**

A `MultimodalContent` built by `buildTurnContent()` (same builder as the judge). The text is `turnSummary + "Select the next path to invoke."`. The dispatch pipe additionally has `enableHarnessMode()` called on it, which auto-injects the path descriptor protocol into its system prompt so the visible paths and their schemas are presented to the model.

**What the dispatch agent must output:**

A `PathRequest` JSON object:

```json
{
  "pathName": "the exact path name from the visible list",
  "pathSchema": "free-form input schema string for the path",
  "pathSelectionRationale": "1-2 sentence explanation of why this path was picked"
}
```

`pathName` is matched case-insensitively against `pathList` and `reservePaths`. An empty or blank `pathName` ends the turn without calling a path (the loop continues). `pathSchema` is passed to the path as the input — see [The Path Execution Contract](#the-path-execution-contract). `pathSelectionRationale` is optional and may be null; when non-null and `failurePolicy.requirePathSelectionRationale` is true, the harness expects the LLM to commit one each turn, and surfaces a soft nudge in the next dispatch prompt when it does not. See [Dispatch Contract: `pathSelectionRationale`](#dispatch-contract-pathselectionrationale).

`PathRequest` is a `data class` in `Pipeline/PumpStationModels.kt`:

```kotlin
@Serializable
data class PathRequest(
    var pathName: String = "",
    var pathSchema: String = "",
    var pathSelectionRationale: String? = null
)
```

**Repair on parse failure:**

If the harness cannot parse the dispatch output as `PathRequest`, it invokes `buildRepairPrompt` (up to `failurePolicy.maxDispatchRepairAttempts` times) to ask the model to fix its malformed JSON. After the repair budget is exhausted:

- If `failurePolicy.stopHarnessOnInvalidPathRequest` is `true`, the harness records `lastError = DispatchJsonRepairFailed` and the finalization phase emits a `HarnessFailed` event.
- Otherwise the turn continues without a path call.

The error message the harness injects for an unknown path or invalid path request is built by `buildLlmErrorMessage` (`Pipeline/PumpStationHelpers.kt:743`). It is natural-language, names the available paths, and explains what a valid `PathRequest` looks like — the dispatch agent sees this on the next turn as part of `turnHistory`.

Rejected dispatch-output visibility is controlled independently for durable history and the immediate repair request:

```kotlin
pumpStation("safe") {
    retainRejectedDispatchOutputInTurnHistory = false
    includeRejectedDispatchOutputInRepairPrompt = false
}
```

When `retainRejectedDispatchOutputInTurnHistory` is false, recovery notices keep their corrective guidance but omit rejected model text. When `includeRejectedDispatchOutputInRepairPrompt` is false, the repair agent receives a generic parse-failure notice and the required schema without the previous output. Both settings default to `true` for compatibility. Raw dispatch results remain available in `DispatchCompleted` and trace data for programmer observability.

### Prompt Transport and Latest Output

PumpStation builds each judge, dispatch, and goal input through `buildTurnContent(history)`. `historyTransport` selects one representation for the supplied history:

| Mode | `content.text` | `context.converseHistory` | Default |
|---|---|---|---|
| `PumpStationHistoryTransport.TextOnly` | Serialized history | Empty | Yes |
| `PumpStationHistoryTransport.ContextOnly` | Phase text only | Structured history | No |
| `PumpStationHistoryTransport.TextAndContext` | Serialized history | Structured history | No |

The default avoids paying for duplicate history representations. Goal validation separately uses `goalHistorySource`, which defaults to `PumpStationGoalHistorySource.Curated` and supplies the curated `turnHistory`. Set it to `PumpStationGoalHistorySource.Full` when the goal agent must inspect the complete retained `rawTurnHistory`. The selected source is passed through the same `historyTransport` mode. This setting does not change judge/dispatch history or the post-goal input contracts.

Dispatch input can include the latest prior agent output from `taskState.latestContent`. The controls are:

| Setting | Default | Behavior |
|---|---|---|
| `latestContentInjectionEnabled` | `true` | Enables the latest-output block. |
| `latestContentPosition` | `Suffix` | Places the block after the dispatch text. Other values are `Prefix`, `BeforeHistory`, and `AfterHistory`. |
| `deduplicateLatestContentAgainstHistory` | `true` | Suppresses an exact latest-output match already present in `turnHistory`. |

Configure the settings through fluent methods or the DSL:

```kotlin
val station = pumpStation("research") {
    promptConfiguration {
        historyTransport = PumpStationHistoryTransport.TextOnly
        goalHistorySource = PumpStationGoalHistorySource.Curated
        latestContentInjectionEnabled = true
        latestContentPosition = PumpStationLatestContentPosition.Suffix
        deduplicateLatestContentAgainstHistory = true
    }
}
```

The same configuration is available through `setHistoryTransport(...)`, `setGoalHistorySource(...)`, `setLatestContentInjectionEnabled(...)`, `setLatestContentPosition(...)`, and `setDeduplicateLatestContentAgainstHistory(...)` on `PumpStation`.

### Implementation Plan Guidance

`setImplementationPlan(plan: String?)` attaches stable implementation guidance to the station's judge, dispatch, and Pipeline-shaped goal agents. The value is trimmed before storage. A `null` or blank value clears the guidance. The setter returns the station for chaining and applies the overlay immediately to configured control-agent pipes.

The selected pipes receive the following system-prompt block during `applySystemPrompt()`:

```text
Implementation plan:
<trimmed plan text>
```

The overlay is applied to every pipe in `judgeAgent` and `dispatchAgent`, plus every pipe in `goalAgent` when the goal agent is a `Pipeline`. Intervention, health, lorebook, summary, pre-init, path-safety, and post-goal agents retain their own prompt configuration. The overlay is transient and rebuilt from each pipe's raw system prompt, which keeps repeated per-turn refreshes idempotent. See [Pipe System Prompt Processing](../core-concepts/pipe-class.md#system-prompt-processing).

PumpStation prompt refreshes reuse a configured custom judge, dispatch, or goal prompt. The default prompt is selected only when the corresponding custom prompt is absent. The implementation-plan block is applied after that prompt is selected, so custom prompts and the plan remain present across refreshes. The refresh path is implemented in `Pipeline/PumpStationLoop.kt:83`; the plan setter and target selection are in `Pipeline/PumpStation.kt:3634`.

Configure the plan through the fluent API or the DSL:

```kotlin
val station = PumpStation()
    .setJudgeAgent(judgePipeline)
    .setDispatchAgent(dispatchPipeline)
    .setGoalAgent(goalPipeline)
    .setImplementationPlan("Follow the declared research workflow and preserve source citations.")
```

```kotlin
val station = pumpStation("research-station") {
    judgeAgent = judgePipeline
    dispatchAgent = dispatchPipeline
    goalAgent = goalPipeline
    implementationPlan("Follow the declared research workflow and preserve source citations.")
    path("research") {
        description = "Performs a single research query."
        schema = "{\"query\": \"the question to research\"}"
        setExecutionFunction { content, _, _, _ -> content }
    }
}
```

`getImplementationPlan()` returns the normalized value, or `null` when guidance is disabled. Plan mutation is permitted between executions. Calling `setImplementationPlan(...)` during `executeLocal(...)` throws `IllegalStateException`; the lifecycle guard is released after normal and exceptional exits. If applying the new plan fails, the previous plan is restored and the original error is rethrown. The DSL method is `PumpStationDsl.kt:823`, and builder-to-station wiring is `PumpStationDsl.kt:1265`.

### Dispatch Contract Shape: `PathExecutionShape`

`PumpStation` runs in one of two dispatch contract shapes, selected by `pathExecutionShape` on the builder or `setPathExecutionShape(...)` on the station. The shape controls which prompt template the harness injects into the dispatch pipe, which parser the harness runs against the dispatch LLM's output, and which event types fire during the dispatch phase.

| Shape | Default? | Prompt | Parser | Per-path events | Batch events |
|-------|----------|--------|--------|-----------------|--------------|
| `PathExecutionShape.SinglePath` | Yes | `DEFAULT_DISPATCH_PROMPT` | `parseDispatchOutput` → `PathRequest?` | Emitted | Never emitted |
| `PathExecutionShape.MultiPath` | No | `DEFAULT_DISPATCH_PROMPT_MULTI` | `parseDispatchOutputMulti` → `PathRequestList?` | Emitted | `PathBatchStarted`, `PathBatchCompleted`, `PathBatchFailed` |

`SinglePath` is the contract described above: one `PathRequest` per turn, one path invocation per turn. `MultiPath` is described in the next subsection.

When `MultiPath` is active, `runTurn` branches at the dispatch phase and calls `runDispatchPhaseMulti` instead of `runDispatchPhase`. The batch events fire at the fan-out boundary; the per-path events (`PathStarted`, `PathCompleted`, `PathFailed`) still fire individually as each path launches and resolves. The existing single-path consumers that read `DispatchCompleted.pathRequest` continue to work — `runDispatchPhaseMulti` carries the first entry of the parsed `PathRequestList` into that field.

### Multi-Path Dispatch Contract

When `pathExecutionShape = PathExecutionShape.MultiPath`, the dispatch LLM is asked to emit a `PathRequestList` instead of a `PathRequest`. The harness parses the list and launches each path via the existing async substrate, then collects the results at the next judge.

**What the dispatch agent must output:**

```json
{
  "paths": [
    {
      "pathName": "the exact path name from the visible list",
      "pathSchema": "free-form input schema string for the path",
      "pathSelectionRationale": "why this path was chosen"
    }
  ],
  "batchRationale": "why these paths were chosen for fan-out instead of a single path"
}
```

`paths` must be non-empty. Each entry follows the same `PathRequest` contract as single-path dispatch — `pathName` is matched case-insensitively, `pathSchema` is passed to the path as the input, `pathSelectionRationale` is captured per-path. `batchRationale` is optional and surfaces in the `PathBatchStarted` event so the trace visualizer can render it alongside the batch detail.

**`PathRequestList` data class** (`Pipeline/PumpStationModels.kt:327`):

```kotlin
@Serializable
data class PathRequestList(
    val paths: List<PathRequest> = emptyList(),
    val batchRationale: String? = null
)
```

**Default prompt:** `DEFAULT_DISPATCH_PROMPT_MULTI` in `Pipeline/PumpStationDefaults.kt`. The harness chooses between `DEFAULT_DISPATCH_PROMPT` and `DEFAULT_DISPATCH_PROMPT_MULTI` at `buildDispatchSystemPrompt()` time, gated on the station's `pathExecutionShape`. The dispatch pipe's `enableHarnessMode()` injection block is also shape-aware: when `MultiPath` is active, the injected path invocation protocol asks for a `PathRequestList` and binds `jsonOutput` to that schema instead of the `PathRequest` schema.

**Fan-out behavior:**

Each parsed `PathRequest` in the list is launched via `launchAsyncPath` on the station's `asyncScope`. The harness emits `PathBatchStarted` before fan-out, per-path `PathStarted` / `PathCompleted` / `PathFailed` as each path runs, then `PathBatchCompleted` once the last path resolves. Async results merge into `turnHistory` via the existing async-substrate drain at the next judge. Per-path failures do not abort the rest of the batch.

**Repair on parse failure:**

If the harness cannot parse the dispatch output as `PathRequestList`, it invokes `buildMultiPathRepairPrompt` (up to `failurePolicy.maxDispatchRepairAttempts` times) to ask the model to fix its malformed JSON. After the repair budget is exhausted, the harness emits `PathBatchFailed` with `errorMessage` and `repairAttempts`, and:

- If `failurePolicy.stopHarnessOnInvalidPathRequest` is `true`, the harness records `lastError = DispatchJsonRepairFailed` and the finalization phase emits `HarnessFailed`.
- Otherwise the turn continues without launching any path in the batch.

### The Path Execution Contract

**Type:** `PathObject` — see [PathObject and PathRequest](#pathobject-and-pathrequest)
**Location:** `PumpStation.pathList` / `addPath(...)` / `PumpStationBuilder.path("name") { }`

A path receives a `MultimodalContent` and returns a `MultimodalContent`. There is no required JSON contract on the result. The path's content goes through the dispatch path and the loop sees it as the path's output. The harness reads the result's flags:

- `passPipeline = true` → enter goal validation (or exit with `PassSignal` if no goal agent is configured)
- `terminatePipeline = true` → halt with `TerminateSignal` directly, no goal gate
- neither set → result is appended to `turnHistory`, loop continues

`PathObject` is defined in `Pipeline/PumpStation.kt:225`. The path must have at least one execution mechanism configured (see [PathObject and PathRequest](#pathobject-and-pathrequest)).

### The Goal Agent Contract

**Type:** `P2PInterface?`
**Location:** `PumpStation.goalAgent` / `setGoalAgent(...)` / `PumpStationBuilder.goalAgent`
**Default prompt:** `DEFAULT_GOAL_PROMPT` in `Pipeline/PumpStationDefaults.kt`

**What the goal agent receives:**

A `MultimodalContent` built by `buildGoalContent()`. This is the same shape as the judge/dispatch content, with the history selected by `goalHistorySource`: `Curated` uses `turnHistory`, while `Full` uses the complete retained `rawTurnHistory`. The selected history is transported according to `historyTransport`, and `metadata` includes `judgeVerdict` and `rawHistorySize`. The text is `turnSummary + "Verify the work was done."`.

**What the goal agent must output:**

By default, prose text. The goal agent's pass/fail signal is read from the `terminatePipeline` flag on the result:

- `terminatePipeline = false` (default) → goal passed → exit with `JudgeComplete`
- `terminatePipeline = true` → goal failed → append the result to `turnHistory`, increment `taskState.goalFailCount`, and continue the loop (subject to `maxGoalFailAttempts`)

There is no JSON contract on the goal agent. The goal's text is treated as critique feedback when the goal fails; the next turn's judge and dispatch see it in the history.

If `maxGoalFailAttempts` is exceeded, the harness halts with `PumpStationExitReason.GoalValidationFailed`.

### The Post-Goal Agent Contract

**Type:** `P2PInterface?`
**Location:** `PumpStation.postGoalAgent` / `setPostGoalAgent(...)` / `PumpStationBuilder.postGoalAgent`
**Default:** none (optional)

The post-goal surface fires after a successful exit through `runExitFlow` — every configuration that reaches the success exit: judge-driven completion with goal agent passed, path-driven completion with `passPipeline: true` and goal agent passed, or no-goal-agent exit (the post-goal hook still fires on the no-goal-agent halt path).

**What the post-goal agent receives:**

A `MultimodalContent` built by `buildPrunedHistoryContent()` — the same shape judge and dispatch see. The text includes the inline `[CONVERSATION HISTORY]` block, the original input prefix, and the `turnSummary` if one exists. The `context.converseHistory` stays on the pruned `turnHistory`. The post-goal surface is independent of `goalHistorySource`: that setting controls only the configured goal-validation agent.

This is the canonical input shape regardless of whether `goalAgent` is configured. With no `goalAgent`, the no-goal-agent branch in `runExitFlow` calls `runPostGoalHook` with raw history; with `goalAgent` configured and passing, the goal-agent-passed branch calls `runPostGoalHook(buildPrunedHistoryContent())`. The `goalHistorySource` setting applies only while validating a configured goal agent and does not alter either post-goal contract.

**What the post-goal agent must output:**

By default, prose text. The pass/fail signal is read from the `terminatePipeline` flag on the result:

- `terminatePipeline = false` (default) → post-goal passed → harness exits with `JudgeComplete`; the post-goal agent's `MultimodalContent` becomes the final deliverable returned by `executeLocal`.
- `terminatePipeline = true` → post-goal failed → harness exits with `JudgeComplete` anyway (does NOT re-loop — post-success-only semantic). The failure is recorded in the `PostGoalCompleted` event with `passed=false` and `reason=result.text` for observability.

**The synchronous transform: `postGoalFunction`**

A lambda that runs synchronously before the post-goal agent receives the same input. Use it to inject extra context — for example, to read `taskState.lastPathResult` and prepend the path's actual output (which is NOT in the inline history; path execution stores a serialized form, not the raw `MultimodalContent`).

```kotlin
pumpStation("example") {
    dispatchAgent = ...
    goalAgent = ...
    postGoalFunction = { content, station ->
        val pathOutput = station.taskState.lastPathResult?.text.orEmpty()
        MultimodalContent(text = "PATH OUTPUT:\n$pathOutput\n\n${content.text}")
    }
    postGoalAgent = jsonSchemaEnforcementPipe
    path("do-work") { ... }
}
```

**Coverage matrix:**

| Configuration | Post-goal fires? | Input source |
|---------------|------------------|--------------|
| Judge `isComplete=true`, no goal agent | yes | `buildGoalContent(rawTurnHistory)` |
| Judge `isComplete=true`, goal agent passes | yes | `buildPrunedHistoryContent()` (pruned turnHistory) |
| Path `passPipeline=true`, no goal agent | yes | `buildGoalContent(rawTurnHistory)` |
| Path `passPipeline=true`, goal agent passes | yes | `buildPrunedHistoryContent()` (pruned turnHistory) |
| Goal agent fails repeatedly (`maxGoalFailAttempts` exceeded) | NO | n/a — halts via `GoalValidationFailed` |
| Path `terminatePipeline=true` direct halt | NO | n/a — halts via `TerminateSignal` |
| `KillSwitchTripped`, `LoopGuardTripped`, `MaxTurnsHit`, `ContextBlowout` | NO | n/a — failure exit paths |

**Trace event:** `PUMP_STATION_POST_GOAL_COMPLETED` (mapped from the `PostGoalCompleted` event; metadata: `passed`, `reason`, `transformedContent`). Emitted on every successful exit that fires the hook.

### The Health Agent Contract

**Type:** `P2PInterface?`
**Location:** `PumpStation.healthAgent` / `setHealthAgent(...)` / `PumpStationBuilder.healthAgent`
**Default prompt:** `DEFAULT_HEALTH_PROMPT` in `Pipeline/PumpStationDefaults.kt`

The health agent fires **before** the judge on a turn if `healthAgentTurnInterval` turns have passed since the last health check, the rolling 10-call error ratio exceeds `healthAgentErrorRatioThreshold`, built-in `pathLoopDetection` detects an active path-call loop, or `healthTriggerFunction` returns a non-null trigger reason. It is proactive (not reactive like `interventionAgent`). When `healthAgentConcurrencyMode == PumpStationConcurrencyMode.Async` and the check is neither forced nor a loop trigger with `blockOnLoopTrigger = true`, `runHealthCheckPhase()` snapshots `HealthContext` and runs the check in the background without blocking the turn (deduplicating overlapping checks). Forced checks — and loop-triggered checks with `blockOnLoopTrigger = true` — run synchronously so any `BeforeDispatch` steering hint lands before the next dispatch.

When `pathLoopDetectionConfig.action == PathLoopAction.SteerDirectly`, a detected loop enqueues an append-only one-shot steering hint directly at `PumpStationPausePhase.BeforeDispatch` even when no `healthAgent` is configured.

Host hooks let you customize trigger, context, and advisory handling without hardcoding domain logic into `PumpStation`:
- `healthTriggerFunction: (suspend (PumpStation) -> String?)?` — custom anomaly/trigger predicate; return a reason string to wake `healthAgent`, or `null` to stay dormant.
- `preHealthContextFunction: (suspend (HealthContext, PumpStation) -> HealthContext)?` — enriches `HealthContext` before serialization.
- `postHealthCheckFunction: (suspend (HealthReport, PumpStation) -> HealthReport)?` — inspects/transforms `HealthReport` before `HealthCheckCompleted` is emitted (e.g., enqueueing `BeforeDispatch` steering via `steeringService.enqueueOneShot(...)` or clearing `terminateHarness = false` for advisory-only mode).

**What the health agent receives:**

A `MultimodalContent` whose `text` is the JSON-serialized `HealthContext`:

```kotlin
@Serializable
data class HealthContext(
    val runId: String,
    val turnIndex: Int,
    val harnessStatus: PumpStationStatus,
    val lastError: String?,
    val consecutivePathCount: Int,
    val lastSelectedPathName: String?,
    val pathCallCounts: Map<String, Int>,
    val visiblePathNames: List<String>,
    val reservePathNames: List<String>,
    val contextFillPercent: Double,
    val turnHistorySummary: List<String>,
    val recentErrors: List<String>,
    val recentOutcomeDigest: List<String> = emptyList(),
    val triggerReason: String? = null,
    val detectedLoop: PathLoopSignal? = null
)
```

**What the health agent must output:**

A `HealthReport` JSON object:

```kotlin
@Serializable
data class HealthReport(
    val status: HealthStatus = HealthStatus.Unknown,
    val warnings: List<String> = emptyList(),
    val suggestions: List<String> = emptyList(),
    val metrics: Map<String, Double> = emptyMap(),
    val suggestedNextPath: String? = null,
    val terminateHarness: Boolean = false
)
```

`HealthStatus` is the enum `Healthy`, `Degraded`, `Critical`, or `Unknown`. `terminateHarness: true` causes the harness to set `taskState.latestContent.terminatePipeline = true`, which propagates to the next phase boundary and halts the loop.

On parse failure, the harness falls back to `HealthReport()` (all defaults, `Unknown`).

### The Path-Safety Agent Contract

**Type:** `P2PInterface?`
**Location:** `PumpStation.pathSafetyAgent` / `setPathSafetyAgent(...)` / `PumpStationBuilder.pathSafetyAgent`
**Default prompt:** `DEFAULT_PATH_SAFETY_PROMPT` in `Pipeline/PumpStationDefaults.kt`

The path-safety agent runs only for paths with `PathRiskLevel.Medium` or `PathRiskLevel.High`. It sits between `PathSelected` and `PathStarted` and gates whether the path actually runs.

**What the path-safety agent receives:**

The path's input `MultimodalContent`. The path's name, description, schema, and risk level are surfaced in the conversation history.

**What the path-safety agent must output:**

A `PathSafetyVerdict` JSON object:

```json
{
  "safe": boolean,
  "reason": string
}
```

The parser is **strict** on the `safe` field — it must be a JSON boolean literal (`true` or `false`). Strings like `"true"`, numbers, and `null` are rejected; the harness falls back to the flag-based check on the result. To use the strict JSON contract, do nothing; to disable it and rely on `MultimodalContent` flags only, set `pathSafetyJsonContractEnabled = false` (or `setPathSafetyJsonContractEnabled(false)`).

The `reason` field rides into the `PathSafetyCompleted` event's metadata (`reason: String?`) and into the `PUMP_STATION_PATH_SAFETY_COMPLETED` trace event. When the harness rejects the path, the rejection message written to the next dispatch prompt includes the path-safety reason via `buildLlmErrorMessage` (`Pipeline/PumpStationHelpers.kt:743`). The notice names the path, the rejection source, and the reason text.

**Flag-based fallback (when JSON parse fails or the contract is disabled):**

- `terminatePipeline = true` → reject the path, return the original input unchanged
- `passPipeline = true` → approve the path, run it normally
- neither set → reject the path (defensive default)

When a path is rejected by safety, the harness does **not** call the path. The original input flows through as the turn's result so the loop can continue, and the rejection reason is appended to `turnHistory` so the dispatch agent on the next turn can read it.

### The Lorebook Agent Contract

**Type:** `P2PInterface?`
**Location:** `PumpStation.lorebookAgent` / `setLorebookAgent(...)` / `PumpStationBuilder.lorebookAgent`
**Default prompt:** `DEFAULT_LOREBOOK_PROMPT` in `Pipeline/PumpStationDefaults.kt`

The lorebook agent updates `contextWindow.loreBookKeys` with new entries, updates, and removals based on recent turns.

**What the lorebook agent receives:**

A `MultimodalContent` whose `text` is the JSON-serialized `LorebookAgentInput`:

```kotlin
@Serializable
data class LorebookAgentInput(
    val turnsSinceLastUpdate: List<ConverseData>,
    val lastLorebookUpdateTurnIndex: Int,
    val currentLorebook: List<LoreBook>,
    val taskContext: LorebookTaskContext,
    val harnessGeneration: Long
)
```

**What the lorebook agent must output:**

A `LorebookAgentOutput` JSON object:

```kotlin
@Serializable
data class LorebookAgentOutput(
    val compactedThroughTurn: Int,
    val updates: List<LorebookUpdate>,
    val deletions: List<String>
)
```

Each `LorebookUpdate` carries `key`, `value`, `weight`, `linkedKeys`, `aliasKeys`, `requiredKeys`, and an `operation` (either `LorebookOperation.Merge` or `LorebookOperation.Replace`). The cursor is advanced to `compactedThroughTurn` on success; updates whose `compactedThroughTurn` is not strictly greater than the current cursor are discarded silently (pre-emption detection).

If the agent returns a `LoreBook` JSON object (or an array of them) without the typed envelope, the harness falls back to the legacy free-form path (`applyLorebookUpdates`).

Before either path lands, the proposed write is passed to the `preMemoryFunction` DITL hook — see [Pre-Memory Hook](#pre-memory-hook). A rejected proposal does not land and does not advance the cursor.

The lorebook agent runs under `lorebookMutex` so concurrent turns queue their updates in chronological order.

### The Summary Agent Contract

**Type:** `P2PInterface?`
**Location:** `PumpStation.summaryAgent` / `setSummaryAgent(...)` / `PumpStationBuilder.summaryAgent`

The summary agent produces the `turnSummary` string injected at the top of the judge and dispatch user messages on subsequent turns.

**What the summary agent receives:**

`taskState.latestContent` (the most recent content object, typically the path's output).

**What the summary agent must output:**

A `MultimodalContent` whose `text` becomes the new `turnSummary`. The harness replaces the previous summary wholesale. There is no JSON contract — the agent is expected to produce prose.

Before the summary lands, the proposal is passed to the `preMemoryFunction` DITL hook — see [Pre-Memory Hook](#pre-memory-hook). A rejected proposal leaves the previous `turnSummary` in place.

The summary agent runs under `summaryMutex` so concurrent turns queue their updates in chronological order.

If the agent signals `terminatePipeline = true`, the harness records `lastError = P2PRequestInvalid` and skips the summary update. If the agent signals `passPipeline = true`, the harness skips the update but does not error.


## PathObject and PathRequest

`PathObject` is the harness's atom. A pump station owns a set of `PathObject` instances (in `pathList` and `reservePaths`), and the dispatch agent chooses one to invoke by name. The class lives in `Pipeline/PumpStation.kt:225`.

### PathObject Construction

```kotlin
val path = PathObject().apply {
    pathName = "researcher"
    pathDescription = "Performs a single research query and returns the result."
    pathSchema = "{\"query\": \"the question to research\"}"
    riskLevel = PathRiskLevel.Medium
    pcpSchema = PcpContext()  // optional
    setExecutionFunction { content, station, turnHistory, turnSummary ->
        // ... do work ...
        MultimodalContent(text = "research result", passPipeline = false)
    }
}
```

A path is only valid when it has at least one execution mechanism. The priorities at execution time are:

1. **PCP function** — if `pcpSchema.tpipeOptions` is non-empty and the dispatch content carries a `functionName`, the path delegates to `PcpExecutionDispatcher`
2. **Execution function** — `setExecutionFunction { ... }` is called directly with `(content, station, turnHistory, turnSummary)`
3. **Internal agent** — `setInternalAgent(agent)` is called via `agent.executeLocal(content)`. Can be any `P2PInterface` including another `PumpStation`
4. **Agent builder function** — `setAgentBuilderFunction { _ -> ... }` is called per invocation, producing a fresh agent. Useful for clean-slate stateless runs

If none of these are configured, `PathObject.init()` throws `IllegalStateException` at harness startup.

### PathDescriptionData

When the harness boots, every path runs `PathObject.init()`. The result is captured in a `PathDescriptionData` and stored in the path descriptor list. This is what the dispatch agent's system prompt sees:

```kotlin
@Serializable
data class PathDescriptionData(
    val name: String,
    val description: String,
    val inputSchema: String,
    val pcpSchema: PcpContext?,
    val hasInternalAgent: Boolean,
    val hasExecutionFunction: Boolean,
    val isRunsInBackground: Boolean,
    val agentTypeName: String? = null
)
```

`PathDescriptionList` is a wrapper that serializes the full set of visible paths to JSON for prompt injection:

```kotlin
@Serializable
data class PathDescriptionList(
    var paths: MutableList<PathDescriptionData> = mutableListOf()
)
```

### Binding a Function as a PCP Tool

`PathObject` can bind a Kotlin function so the dispatch agent sees it as a callable PCP tool. The pattern mirrors `Pipe.bindNativeFunction` from `PipeContextProtocol/PcpFunctionExtensions.kt`:

```kotlin
import com.TTT.Pipeline.bindFunction

val path = PathObject().apply {
    pathName = "code_review"
    pathDescription = "Process a code review for a given repository."
}
path.bindFunction("processCodeReview", ::processCodeReview)
```

The extension function `PathObject.bindFunction(name, function)`:

1. Calls `FunctionRegistry.registerFunction(name, function)` to create a `FunctionSignature` via reflection
2. Builds `TPipeContextOptions` from the signature (LLM-readable parameter schema: type, description, enumValues, isRequired)
3. Initializes `pcpSchema` if null and appends the new `tpipeOption` to it

The result is additive — multiple `bindFunction` calls accumulate options in `pcpSchema.tpipeOptions`. The schema is serialized into the dispatch agent's prompt context at injection time.

The path is then resolved at execution time by `PathObject.execute(content, ...)` which inspects `content.tools.tPipeContextOptions.functionName` and dispatches via `PcpExecutionDispatcher`.


## DSL Builder

If you want the pump station assembled, validated, and initialized in one place, prefer the Kotlin DSL:

```kotlin
import com.TTT.Pipeline.PumpStation
import com.TTT.Pipeline.pumpStation
import com.TTT.Pipeline.PumpStationMemoryManagementMode
import com.TTT.Pipe.MultimodalContent

val station = pumpStation("research-station") {
    personality = "You are a meticulous research analyst."
    systemTask = "Complete the user's research request to the highest standard."
    userGuidelines = "Cite every claim. Prefer primary sources."
    entryUserPrompt = "Research the history of distributed consensus algorithms."
    implementationPlan("Follow the declared research workflow and preserve source citations.")

    judgeAgent = Pipeline().apply {
        pipelineName = "judge"
        add(OpenRouterPipe().apply {
            setModel("openai/gpt-4o-mini")
            setApiKey(System.getenv("OPENROUTER_API_KEY") ?: "")
        })
    }

    dispatchAgent = Pipeline().apply {
        pipelineName = "dispatcher"
        add(OpenRouterPipe().apply {
            setModel("openai/gpt-4o-mini")
            setApiKey(System.getenv("OPENROUTER_API_KEY") ?: "")
        })
    }

    path("research") {
        description = "Performs a single research query."
        risk = PathRiskLevel.Low
        schema = "{\"query\": \"the question to research\"}"
        setExecutionFunction { content, station, history, summary ->
            // The harness fills content.text with the request schema
            // ... do work ...
            MultimodalContent(text = "research result").apply {
                passPipeline = true
            }
        }
    }

    setMaxHarnessTurns(10)
    setConcurrencyMode(PumpStationConcurrencyMode.Async)
    setMemoryManagementMode(PumpStationMemoryManagementMode.Compaction)
    setCompactionThreshold(0.8)
    setCompactionStrategy(PumpStationCompactionStrategy.Whole)
    setKillSwitch(KillSwitch(inputTokenLimit = 50_000, outputTokenLimit = 10_000))
}
```

The DSL returns a fully initialized `PumpStation` ready for `executeLocal`. The DSL stages are:

| Stage      | Description                                                                 |
|------------|-----------------------------------------------------------------------------|
| `Initial`  | Nothing configured yet. `pumpStation("name") { ... }` enters this stage.    |
| `HasPaths` | At least one `path { }` has been called. Required before `build()`.        |
| `Ready`    | All required and optional configuration is complete. `build()` is called.   |

The stage transitions are tracked by the `PumpStationStage` sealed class in `Pipeline/PumpStationDsl.kt:31`. The compiler enforces the "at least one path" requirement via the builder's generic type parameter — `build()` is only available on `PumpStationBuilder<PumpStationStage.HasPaths>`.


## DSL Block Reference

The `pumpStation { }` builder supports these top-level blocks and setters.

### Top-Level Configuration

| Property / Block         | Type                                       | Default | Description |
|--------------------------|--------------------------------------------|---------|-------------|
| `name`                   | `String`                                   | —       | Unique name for the station. Required. |
| `personality`            | `String`                                   | `""`    | Injected into judge and dispatch prompts ahead of all other instructions. |
| `systemTask`             | `String`                                   | `""`    | "System prompt" layer, second-priority. |
| `userGuidelines`         | `String`                                   | `""`    | Third-priority guidelines. Equivalent to "skills" in other harnesses. |
| `entryUserPrompt`        | `String`                                   | `""`    | Core task, fourth-priority. Set programmatically or via the input content. |
| `implementationPlan`     | `String?`                                  | `null`  | Stable guidance appended to judge, dispatch, and Pipeline-shaped goal system prompts. Blank values clear it. |
| `judgeRunMode`           | `PumpStationJudgeRunMode`                  | `Always`| `Always` (judge every turn) or `FlagTriggered` (judge only when `requestJudgeNextTurn()` is set). |
| `maxHarnessTurns`        | `Int`                                      | `50`    | Safety cap on loop iterations; `<= 0` disables (unlimited). |
| `maxTurns`               | `Int`                                      | `50`    | Canonical setter (`<= 0` disables for unlimited turns). `maxHarnessTurns` is a delegating alias. |
| `maxGoalFailAttempts`    | `Int`                                      | `3`     | Max consecutive goal-validation failures before `GoalValidationFailed` exit. |
| `maxRawTurnHistorySize`  | `Int?`                                     | `null`  | Cap on `rawTurnHistory.history`; `null` or `<= 0` disables. |
| `goalHistorySource`      | `PumpStationGoalHistorySource`             | `Curated` | History supplied to goal validation: curated `turnHistory` or full retained `rawTurnHistory`. |
| `blowoutThreshold`       | `Double`                                   | `0.9`   | Context-window fill ratio that triggers blowout detection. |
| `memoryUpdateTimeoutMs`  | `Long`                                     | `30_000L` | Timeout in ms for memory phase to await in-flight background jobs. |
| `maxBlowoutRecoveries`   | `Int`                                      | `3`     | Max blowout recovery attempts before forced halt. |
| `maxRepairPromptTokens`  | `Int`                                      | `500`   | Token cap for repair/regeneration prompts. |
| `stopHarnessOnInvalidPathRequest` | `Boolean`                         | `false` | Throw on parse failure instead of skipping the turn. |
| `failurePolicy`          | `PumpStationFailurePolicy`                 | defaults | See [Failure Policy](#failure-policy). |
| `concurrencyMode`        | `PumpStationConcurrencyMode?`              | `null`  | Default for harness agents; falls back to `Async`. |
| `maxConcurrentBackgroundAgents` | `Int`                               | `3`     | Cap on concurrent background agents. |
| `maxConcurrentForegroundAgents` | `Int`                               | `3`     | Cap on concurrent foreground agents (hint to paths). |
| `foregroundTurnInterval` | `Int`                                      | `0`     | Turns between foreground agent firings; 0 disables. |
| `backgroundTurnInterval` | `Int`                                      | `5`     | Turns between background agent firings (and fallback when per-memory-agent intervals are null). |
| `lorebookTurnInterval`   | `Int?`                                     | `null`  | Optional per-agent turn interval for `lorebookAgent` (falls back to `backgroundTurnInterval` when null; `<= 0` disables periodic runs; skips Turn 0 when explicitly set). |
| `summaryTurnInterval`    | `Int?`                                     | `null`  | Optional per-agent turn interval for `summaryAgent` (falls back to `backgroundTurnInterval` when null; `<= 0` disables periodic runs while preserving pressure/compaction/force triggers; skips Turn 0 when explicitly set). |
| `memoryManagementMode`   | `PumpStationMemoryManagementMode`          | `Compaction` | `Compaction`, `Truncation`, or `Hybrid`. |
| `compactionThreshold`    | `Double`                                   | `0.8`   | Context-window fill ratio that triggers compaction. |
| `compactionStrategy`     | `PumpStationCompactionStrategy`             | `Whole` | `Whole`, `Chunked`, or `Hybrid`. |
| `maxTurnHistorySize`     | `Int`                                      | `50`    | Cap on `turnHistory.history`; excess entries are summarized (`<= 0` disables count-based pruning). |
| `judgeJsonContractEnabled` | `Boolean`                                | `true`  | When false, judge verdict comes from flags only. |
| `pathSafetyJsonContractEnabled` | `Boolean`                            | `true`  | When false, path-safety verdict comes from flags only. |
| `maxConsecutiveSamePath` | `Int`                                      | `3`     | Loop guard on consecutive same-path dispatch. |
| `maxConsecutiveUnknownPaths` | `Int?`                                 | `null`  | Loop guard on consecutive dispatches of unregistered path names; null disables. |
| `maxTotalPathCallsPerPath` | `Int?`                                   | `null`  | Loop guard on total calls per path; null disables. |
| `pathLimitExceededPolicy` | `PathLimitExceededPolicy`                 | `Skip`  | `Skip`, `Halt`, or `Continue` when the per-path limit is hit. |
| `requirePathSelectionRationale` | `Boolean`                            | `true`  | When true, the harness appends a one-shot reminder to the next dispatch prompt if the LLM returned a null `pathSelectionRationale`. See [Dispatch Contract: `pathSelectionRationale`](#dispatch-contract-pathselectionrationale). |
| `retainRejectedDispatchOutputInTurnHistory` | `Boolean` | `true` | Retain rejected dispatch text in durable agent-facing recovery notices. Set false to keep only sanitized guidance. |
| `includeRejectedDispatchOutputInRepairPrompt` | `Boolean` | `true` | Include the bounded rejected dispatch text in the immediate repair prompt. Set false to send only the parse failure and schema. |
| `asyncPathsAppendToTurnHistory` | `Boolean`                             | `true`  | Station-wide default for whether async paths append their result to `turnHistory` on completion. Per-path opt-out via `suppressHistoryEmit` on the path block. |
| `asyncAgentsAppendToTurnHistory` | `Boolean`                            | `false` | Station-wide default for whether async harness agents append their result to `turnHistory` on completion. Per-slot opt-in via `HarnessAgentSlot.appendsToTurnHistory`. |
| `asyncJobGracePeriodMs` | `Long?`                                     | `null`  | Optional millisecond grace period given to in-flight async coroutines after finalization before `cancelAsyncJobs` cancels the `asyncScope`. `null` (the default) is unbounded. See [Async Substrate](#async-substrate) below. |
| `asyncJobsScopedToStation` | `Boolean`                                | `true`  | When `true`, async work runs on the station-scoped `asyncScope`; when `false`, async work runs on `GlobalScope` (the pre-substrate fire-and-forget behavior). |
| `forcePolicy { }`            | `PumpStationForceConfiguration?`         | `null`  | Arms one-shot force flags at construction. Each declared target fires at the first gate that evaluates it. See [Force Flags](#force-flags). |
| `pathLoopDetection { }`      | `PumpStationPathLoopDetectionConfig?`    | `null`  | Configures opt-in proactive path-call loop detection (identical calls, repeating cycles, output stagnation, or soft outer-path streak) that wakes `healthAgent` or steers directly at `BeforeDispatch`. See [Proactive Path-Loop Detection (`pathLoopDetection`)](#proactive-path-loop-detection-pathloopdetection). |

### Agent Setters

| Property | Type | Description |
|----------|------|-------------|
| `judgeAgent` | `P2PInterface?` | The judge. Should be a `Pipeline`. |
| `dispatchAgent` | `P2PInterface?` | **Required.** Must be a `Pipeline` (P2PInit throws otherwise). |
| `interventionAgent` | `P2PInterface?` | Reactive — fires after a path failure or loop guard trip. |
| `healthAgent` | `P2PInterface?` | Proactive — fires before the judge based on interval, rolling error ratio, or `healthTriggerFunction`. |
| `healthAgentTurnInterval` | `Int?` | Turns between health checks. |
| `healthAgentErrorRatioThreshold` | `Double?` | Rolling 10-call error-ratio trigger. |
| `healthAgentConcurrencyMode` | `PumpStationConcurrencyMode?` | `Blocking` (judge waits) or `Async` (background, non-blocking). |
| `healthTriggerFunction` | `(suspend (PumpStation) -> String?)?` | Optional custom trigger returning a reason string or `null`. |
| `preHealthContextFunction` | `(suspend (HealthContext, PumpStation) -> HealthContext)?` | Optional hook to enrich `HealthContext` before serialization. |
| `postHealthCheckFunction` | `(suspend (HealthReport, PumpStation) -> HealthReport)?` | Optional hook to transform `HealthReport` (e.g., enqueue advisory steering or override `terminateHarness`). |
| `lorebookAgent` | `P2PInterface?` | Updates lorebook entries from recent turns. |
| `summaryAgent` | `P2PInterface?` | Generates `turnSummary`. |
| `goalAgent` | `P2PInterface?` | Validates work when judge says complete or path says pass. |
| `postGoalAgent` | `P2PInterface?` | Fires on successful exit; produces the final deliverable. See [The Post-Goal Agent Contract](#the-post-goal-agent-contract). |
| `postGoalFunction` | `(suspend (MultimodalContent, PumpStation) -> MultimodalContent)?` | Synchronous transform that runs before `postGoalAgent`. Use to inject path output from `taskState.lastPathResult`. |
| `preInitAgent` | `P2PInterface?` | Runs once at startup before the main loop. |
| `pathSafetyAgent` | `P2PInterface?` | Gates medium/high risk path calls. |

Each agent has a matching `*BuilderFunction` setter for `(suspend (PumpStation) -> Pipeline)` (or `P2PInterface`) that produces a fresh agent per turn. When set, the builder function overrides the static agent reference.

### `path("name") { }` Block

Registers a `PathObject` in `pathList`. The block exposes:

| Member                       | Type                    | Description |
|------------------------------|-------------------------|-------------|
| `description`                | `String`                | Human-readable description; injected into the dispatch prompt. |
| `risk`                       | `PathRiskLevel`         | `Low`, `Medium`, or `High`. Triggers path-safety gate at Medium+. |
| `dispatchHint`               | `String`                | Soft guidance surfaced in the dispatch prompt as `"Hint: ..."`. |
| `runsInBackground`           | `Boolean`               | When true, the path runs on the station's `asyncScope` instead of the foreground path flow. |
| `suppressHistoryEmit`        | `Boolean`               | When true (and `runsInBackground` is also true), the path's `PathCompleted` event is still emitted, but the foreground drain skips merging the result into `turnHistory`. |
| `schema`                     | `String`                | Free-form JSON schema for the path's input. |
| `pcpSchema`                  | `PcpContext?`           | Pre-built PCP context for PCP-bound paths. |
| `pathMetadata`               | `MutableMap<Any, Any>`  | Advisory metadata; travels with the path object. |
| `setInternalAgent(agent)`    | `(P2PInterface) -> Unit` | Set the path's internal agent (any P2PInterface, including another PumpStation). |
| `setExecutionFunction(fn)`  | `(... ) -> Unit`         | Set the path's execution function. |
| `bindFunction(function)`     | `(KFunction<*>) -> Unit` | Register a Kotlin function as a PCP tool under the function's own name. |
| `bindFunction(name, function)` | `(String, KFunction<*>) -> Unit` | Register a Kotlin function under a custom name. |
| `build()`                    | `() -> PathObject`      | Build and add the path. Called automatically at end of block. |

### `reservePath("name") { }` Block

Same surface as `path { }` but stores the `PathObject` in `reservePaths` instead of `pathList`. The reserve path is **not** visible to the dispatch agent until its `revealWhen` predicate evaluates to true. Sticky once revealed.

| Member | Type | Description |
|--------|------|-------------|
| `revealWhen(predicate)` | `(taskState, externalContext) -> Boolean` | Predicate evaluated each dispatch turn. |

### `tracing { }` Block

Configures `TraceConfig` for the station:

| Method | Description |
|--------|-------------|
| `enabled(enabled = true)` | Enable or disable tracing. Default enables. |
| `maxHistory(count)` | Max trace events retained per trace. |
| `outputFormat(format)` | `TraceFormat.HTML`, `JSON`, `MARKDOWN`, or `CONSOLE`. |
| `detailLevel(level)` | `TraceDetailLevel.VERBOSE`, `DETAILED`, `STANDARD`, etc. |
| `autoExport(enabled, path)` | Auto-export after each run to a path. |
| `includeContext(include)` | Include context snapshot on every event. |
| `includeMetadata(include)` | Include event metadata. |
| `config(configuration)` | Replace the entire configuration. |

### `killSwitch { }` Block

Configures the `KillSwitch`:

| Field | Type | Description |
|-------|------|-------------|
| `inputTokenLimit` | `Int?` | Max input tokens; null disables. |
| `outputTokenLimit` | `Int?` | Max output tokens; null disables. |
| `onTripped` | `(KillSwitchContext) -> Unit` | Callback on trip; default throws `KillSwitchException`. |

### `compaction { }` Block

A thin alias for the v3 compaction configuration:

| Field | Type | Description |
|-------|------|-------------|
| `mode` | `PumpStationMemoryManagementMode` | Read/write accessor for the builder's `memoryManagementMode`. |
| `compactionThreshold` | `Double` | Read/write accessor for the builder's `compactionThreshold`. |
| `strategy` | `PumpStationCompactionStrategy` | Read/write accessor for the builder's `compactionStrategy`. |

### `pause { }` Block

Configures pause phases for external inspection/intervention:

```kotlin
pumpStation("name") {
    pause { phase(PumpStationPausePhase.BeforeJudge) }
    pause { phase(PumpStationPausePhase.BeforeGoalValidation) }
}
```

The harness suspends at the named phase boundaries until `resume()` is called.

### `forcePolicy { }` Block

Arms one-shot force flags at construction time:

```kotlin
pumpStation("name") {
    forcePolicy {
        force(PumpStationForceTarget.Compaction)
        force(PumpStationForceTarget.Lorebook)
    }
}
```

Each declared target is armed once when the station is built and fires at the first gate that evaluates it, even when that subsystem's own interval or threshold would have skipped it. See [Force Flags](#force-flags).

### `harnessAgent { }` and `harnessAgentBuilder { }` Blocks

Register additional agents that fire during the foreground or background phase. Each block produces a `HarnessAgentSlot`:

| Member | Type | Description |
|--------|------|-------------|
| `agent` | `P2PInterface?` | The agent instance. |
| `builderFunction` | `(suspend (PumpStation) -> P2PInterface)?` | Builder producing a fresh agent per turn. |
| `concurrency` | `PumpStationConcurrencyMode` | `Blocking` (foreground) or `Async` (background). |
| `interval` | `Int` | Turns between firings. |

The blocking slots fire synchronously during the foreground phase. The async slots are queued and launched on the station's `asyncScope`; the result is captured into `turnHistory` when the slot's `appendsToTurnHistory` field is `true` OR the station-wide `asyncAgentsAppendToTurnHistory` is `true`. See [Async Substrate](#async-substrate) below.

Each slot may also carry a stable `name` and an `enabled` flag. Gateway stage actions target a slot by its name, and a disabled slot is skipped by the foreground and background agent phases.

### `gateway { }` and `gatewayStage { }` Blocks

The `gateway { }` block declares a named gateway agent:

| Member | Type | Default | Description |
|---|---|---|---|
| `agent` | `Pipeline?` | `null` | The gateway agent. Must be a `Pipeline` so the system prompt can be injected. |
| `builderFunction` | `(suspend (PumpStation) -> P2PInterface)?` | `null` | Per-turn agent factory, evaluated before each invocation. |
| `systemPrompt` | `String?` | `null` | Saved criteria. Appended to the default contract prompt. |
| `userPrompt` | `String?` | `null` | Injectable instruction, placed per `userPromptPlacement`. |
| `userPromptPlacement` | `PumpStationGatewayPromptPlacement` | `BeforeHistory` | Where the instruction lands. |
| `historySource` | `PumpStationGatewayHistorySource` | `Summarized` | Which history the gateway reads. |
| `todoPageKey` | `String?` | `null` | ContextBank page key of a todo list to bind to. |
| `todoTaskNumber` | `Int?` | `null` | Todo task number to bind to. |

The `gatewayStage { }` block declares one stage in the ordered sequence:

| Member | Type | Default | Description |
|---|---|---|---|
| `gateway` | `String` | `""` | The gateway that gates this stage. |
| `gateBlocking` | `Boolean` | `true` | When false, a "not complete" verdict still advances the stage. |

The stage block also exposes the action helpers `revealPath`, `hidePath`, `setVisiblePaths`, `hideSuperPathMember`, `showSuperPathMember`, `setSuperPathVisibleMembers`, `enableHarnessAgent`, `disableHarnessAgent`, `setHarnessAgents`, `setSetting` and `onEnter`. See [Gateway System](#gateway-system) for the full model.

### `memory { }` Block

Read/write accessors for memory-management fields (`mode`, `compactionThreshold`, `strategy`, `lorebookTurnInterval`, `summaryTurnInterval`, and `safePrune { }`).

```kotlin
memory {
    mode = PumpStationMemoryManagementMode.Hybrid
    compactionThreshold = 0.78
    strategy = PumpStationCompactionStrategy.Hybrid
    lorebookTurnInterval = 20
    summaryTurnInterval = 0
}
```

### `pipelineNames { }` Block

A scope for declaring named pipe references that can be re-bound in the path block.

### `dispatcherRules { }` Block

Reserved for future use. Currently a placeholder. Path selection today is fully driven by the dispatch agent's `PathRequest` output.

### Failure Policy

```kotlin
@Serializable
data class PumpStationFailurePolicy(
    var repairInvalidDispatchJson: Boolean = true,
    var maxDispatchRepairAttempts: Int = 1,
    var stashOversizedOutputs: Boolean = true,
    var callInterventionOnPathFailure: Boolean = true,
    var stopHarnessOnInvalidPathRequest: Boolean = false,
    var requirePathSelectionRationale: Boolean = true,
    var retainRejectedDispatchOutputInTurnHistory: Boolean = true,
    var includeRejectedDispatchOutputInRepairPrompt: Boolean = true
)
```

|| Field | Default | Description |
|-------|---------|-------------|
| `repairInvalidDispatchJson` | `true` | Repair malformed dispatch output up to `maxDispatchRepairAttempts` times. |
| `maxDispatchRepairAttempts` | `1` | Max repair attempts. |
| `stashOversizedOutputs` | `true` | Stash oversized path outputs to keep prompt budgets bounded. |
| `callInterventionOnPathFailure` | `true` | Invoke `interventionAgent` after a path failure. |
| `stopHarnessOnInvalidPathRequest` | `false` | When true, set `lastError = DispatchJsonRepairFailed` after repair budget is exhausted. |
| `requirePathSelectionRationale` | `true` | When true, the harness appends a one-shot reminder to the next dispatch prompt if the LLM returned a null `pathSelectionRationale`. See [Dispatch Contract: `pathSelectionRationale`](#dispatch-contract-pathselectionrationale). The field is mirrored on the `PumpStationBuilder` (`requirePathSelectionRationale: Boolean = true`) and on `PumpStation` itself; `setRequirePathSelectionRationale(Boolean)` keeps both sides in sync. |
| `retainRejectedDispatchOutputInTurnHistory` | `true` | When false, durable recovery notices omit rejected dispatch text while preserving corrective guidance. |
| `includeRejectedDispatchOutputInRepairPrompt` | `true` | When false, repair prompts omit the rejected output and include only the parse failure and required schema. |

### Dispatch Contract: `pathSelectionRationale`

`PathRequest` carries an optional `pathSelectionRationale: String?`. The dispatch LLM writes the reason; the trace and the judge's grading pass read it. The field is nullable so old checkpoints that don't emit it still produce a schema-valid `PathRequest`.

**Field shape:**

```kotlin
@Serializable
data class PathRequest(
    var pathName: String = "",
    var pathSchema: String = "",
    var pathSelectionRationale: String? = null
)
```

`pathSelectionRationale` is serialized into `DispatchCompleted.pathRequest` and into the `PUMP_STATION_DISPATCH_COMPLETED` trace event metadata.

**Failure policy and DSL setter:**

```kotlin
failurePolicy.requirePathSelectionRationale = true   // default

pumpStation("research") {
    setRequirePathSelectionRationale(true)
}
```

**Soft-nudge behavior:**

If the dispatch LLM emits a `PathRequest` with a null or blank `pathSelectionRationale`, `applyRationaleNudgeIfNeeded` (`Pipeline/PumpStationLoop.kt:2830`) appends a one-shot reminder to the next dispatch prompt:

```
the pathSelectionRationale field was empty. The harness is configured to require a
rationale (requirePathSelectionRationale=true). On your next dispatch, commit a brief
(1-2 sentence) `pathSelectionRationale` explaining WHY you picked this path.
```

The reminder is appended at most once per run. A poorly trained model can still emit null and the harness accepts it. Set `failurePolicy.requirePathSelectionRationale = false` to silence the prompt.

**Related fix: judge history injection:**

`buildUserMessageForTurn` (`Pipeline/PumpStationHelpers.kt`) serializes `turnHistory` into the judge and dispatch user prompts. The judge and dispatch agents see the same per-turn content the way the prior phase saw it. See `JudgeDispatchHistoryInjectionTest` for the regression coverage.


## Execution Flow: The Two-Scope Loop

PumpStation's loop has two scopes. Confusing them is the most common documentation error.

### Outer loop: `runHarnessLoop`

`runHarnessLoop` drives turns via `while ((maxTurnsInternal <= 0 || turnIndex < maxTurnsInternal) && status == Running)` (values `<= 0` disable the turn cap). Each iteration calls `runTurn()`. After the while loop exits, it runs `runFinalizationPhase()` once.

```kotlin
internal suspend fun PumpStation.runHarnessLoop(): KillSwitchException? {
    var tripException: KillSwitchException? = null
    while((maxTurnsInternal <= 0 || taskState.turnIndex < maxTurnsInternal) && taskState.status == PumpStationStatus.Running) {
        if(!checkPauseGuards(PumpStationPausePhase.BeforeJudge)) break
        val result = try { runTurn() }
        catch(e: KillSwitchException) {
            taskState.lastError = PumpStationError.KillSwitchTripped
            taskState.exitReason = PumpStationExitReason.KillSwitchTripped
            tripException = e
            break
        }
        if(result is TurnResult.Halt) {
            taskState.exitReason = result.reason
            break
        }
        taskState.turnIndex++
    }
    if(maxTurnsInternal > 0 && taskState.turnIndex >= maxTurnsInternal && taskState.lastError == null) {
        taskState.lastError = PumpStationError.MaxTurnsExceeded
        taskState.exitReason = PumpStationExitReason.MaxTurnsHit
    }
    return tripException
}
```

`TurnResult` is a sealed class in `Pipeline/PumpStationModels.kt:844`:

```kotlin
sealed class TurnResult {
    object Continue : TurnResult()
    data class Halt(val reason: PumpStationExitReason) : TurnResult()
}
```

### Inner cycle: `runTurn`

`runTurn` runs the per-turn phases and returns `Continue` or `Halt(reason)`. The function lives at `Pipeline/PumpStationLoop.kt:1898`.

```kotlin
internal suspend fun PumpStation.runTurn(): TurnResult {
    refreshAgentInstances()
    refreshPipelinesPrompts()
    refreshSettingsPropagation()

    runHealthCheckPhase()
    detectAndHandleContextBlowout(PumpStationPhase.HealthCheck)

    val judgeVerdict = runJudgePhase()
    detectAndHandleContextBlowout(PumpStationPhase.Judge)
    if (judgeVerdict.shouldHalt) {
        return TurnResult.Halt(judgeVerdict.reason ?: PumpStationExitReason.TerminateSignal)
    }
    if (judgeVerdict.isComplete) return runExitFlow()

    val pathRequest = runDispatchPhase() ?: return TurnResult.Continue
    detectAndHandleContextBlowout(PumpStationPhase.Dispatch)
    if (pathRequest.pathName.isBlank()) return TurnResult.Continue

    if (!checkPauseGuards(PumpStationPausePhase.BeforePathExecution)) {
        return TurnResult.Halt(PumpStationExitReason.KillSwitchTripped)
    }
    val pathResult = runPathFlow(pathRequest)
    detectAndHandleContextBlowout(PumpStationPhase.PathExecution)

    if (pathResult != null) {
        taskState.latestContent = pathResult
        if (pathResult.passPipeline) {
            return if (goalAgent == null) {
                TurnResult.Halt(PumpStationExitReason.PassSignal)
            } else {
                runExitFlow()
            }
        }
        if (pathResult.terminatePipeline) {
            return TurnResult.Halt(PumpStationExitReason.TerminateSignal)
        }
    }
    pruneTurnHistory()
    pruneRawTurnHistory()
    runSafePrunePhase()

    runGatewayPhase()

    runForegroundAgentsPhase()
    detectAndHandleContextBlowout(PumpStationPhase.ForegroundAgents)

    runBackgroundAgentsPhase()
    runMemoryUpdatePhase()
    runCompactionPhase()

    return TurnResult.Continue
}
```

### Goal-validation transition: `runExitFlow`

`runExitFlow` is the goal-validation phase. It is called by `runTurn` when the judge says complete OR when a path returns `passPipeline: true` and a goal agent is configured. With no goal agent, the loop exits with `JudgeComplete` or `PassSignal` and the goal gate is skipped.

```kotlin
internal suspend fun PumpStation.runExitFlow(turnSnapshot: PumpStationInterruptSnapshot): TurnResult {
    if (!checkPauseGuards(PumpStationPausePhase.BeforeGoalValidation)) {
        return TurnResult.Halt(PumpStationExitReason.KillSwitchTripped)
    }
    // Phase boundary: BeforeGoalValidation — poll interrupt then drain steering
    // before the goal agent runs. The turnSnapshot is captured at the top of
    // runTurn; if the goal flow throws an interrupt, the catch in
    // runHarnessLoop will use it to rewind the turn.
    injectInterruptForPhase(PumpStationPausePhase.BeforeGoalValidation, turnSnapshot)
    injectSteeringForPhase(PumpStationPausePhase.BeforeGoalValidation)
    if (goalAgent == null) {
        val exitContent = buildGoalContent(rawTurnHistory)
        return runPostGoalHook(exitContent)
    }

    val agent = goalAgentBuilderFunction?.invoke(this) ?: goalAgent!!
    agent.setParentInterface(this)
    agent.P2PInit()
    refreshPipelinesPrompts()

    emitEventInternal(GoalValidationStarted(...))
    val goalContent = buildGoalContent()
    val result = agent.executeLocal(goalContent)
    val passed = !result.terminatePipeline
    emitEventInternal(GoalValidationCompleted(..., passed = passed, ...))

    if (!passed) {
        turnHistory.add(ConverseData(role = ConverseRole.assistant, content = result))
        taskState.goalFailCount++
        if (taskState.goalFailCount > maxGoalFailAttemptsInternal) {
            return TurnResult.Halt(PumpStationExitReason.GoalValidationFailed)
        }
        return TurnResult.Continue
    }

    return runPostGoalHook(buildPrunedHistoryContent())
}
```

The judge saying `isComplete: true` is **not** a terminal signal. It is a transition into goal validation. With no goal agent, the harness exits. With a goal agent, the goal validates — pass means fire the post-goal hook (which produces the final deliverable), fail means re-loop with the goal's critique appended to history (up to `maxGoalFailAttempts`). On every successful exit, the post-goal hook (`runPostGoalHook`) fires before the loop terminates; see [The Post-Goal Agent Contract](#the-post-goal-agent-contract) for the full surface.

### Finalization: `runFinalizationPhase`

After the while loop exits, `runFinalizationPhase` runs once. It drains any pending async results (merging them into `turnHistory` with `AsyncTurnAppended` events), then cancels the station's `asyncScope` so async coroutines cannot outlive `executeLocal`, runs a final compaction if the fill ratio is still above `compactionThreshold`, emits either `HarnessCompleted` or `HarnessFailed`, and returns the harness's deliverable. PumpStation events are published synchronously through one funnel; finalization does not replay an event queue.

```kotlin
internal suspend fun PumpStation.runFinalizationPhase(): MultimodalContent {
    drainPendingAsyncResults()
    cancelAsyncJobs(asyncJobGracePeriodMs)
    if (contextFillRatio() > compactionThreshold) runCompactionPhase()

    val isFailure = taskState.lastError in listOf(
        PumpStationError.MaxTurnsExceeded,
        PumpStationError.KillSwitchTripped,
        PumpStationError.P2PRequestInvalid,
        PumpStationError.InitNotCalled,
        PumpStationError.CompactionInflated
    )
    if (isFailure) {
        emitEventInternal(HarnessFailed(...))
        taskState.status = PumpStationStatus.Failed
    } else {
        emitEventInternal(HarnessCompleted(...))
        taskState.status = PumpStationStatus.Completed
    }

    if (tracingEnabled && RemoteTraceConfig.dispatchAutomatically) {
        PipeTracer.exportTrace(taskState.runId, TraceFormat.HTML)
    }

    return taskState.lastPathResult ?: (taskState.latestContent ?: MultimodalContent())
}
```

`executeLocal` then re-throws the `KillSwitchException` (if any) so the caller sees the trip, and otherwise returns the finalization's content.

### Pre-Init Advisory

`runPreInitPhase` emits a `HarnessWarning` event with `code = NoExitSignalConfigured` when **all** of these are true:

- `judgeAgent == null` AND `judgeAgentBuilderFunction == null`
- `judgeRunModeInternal != PumpStationJudgeRunMode.FlagTriggered`
- `maxTurnsInternal <= 0 || maxTurnsInternal > 1`

The advisory is non-blocking — the harness continues. The `mechanisms` field of the `HarnessWarning` lists the four legitimate exit mechanisms (`JudgeAlways`, `JudgeFlagTriggered`, `PathPassPipeline`, `PathTerminatePipeline`).


## Phase Reference

| `PumpStationPhase`   | When                                                  | What runs |
|----------------------|-------------------------------------------------------|-----------|
| `PreInit`            | Once at start                                         | `preInitAgent`, `preInitFunction`, then `HarnessStarted` event |
| `HealthCheck`        | Top of each turn (if forced, interval, error ratio, path-loop detection, or `healthTriggerFunction` fires) | `healthAgent` (or direct `BeforeDispatch` steering when `PathLoopAction.SteerDirectly`) |
| `Judge`              | Top of each turn (or skipped in FlagTriggered)        | `judgeAgent` |
| `Dispatch`           | After judge, if not complete and not halt             | `dispatchAgent` |
| `PathSafety`         | For medium/high risk paths                            | `pathSafetyAgent` (or `pathSafetyFunction`) |
| `PathExecution`      | After dispatch + safety                               | `PathObject.execute` |
| `PathValidation`     | After path returns                                    | `pathValidationFunction` |
| `Intervention`       | After path failure or loop guard trip                 | `interventionAgent` |
| `Gateway`            | After path execution, before the harness agent slots | Requested gateway agents |
| `ForegroundAgents`   | After path execution (if interval hit)                | Blocking harness agent slots |
| `BackgroundAgents`   | After foreground (if interval hit, async)             | Async harness agent slots |
| `MemoryUpdate`       | After foreground (if interval hit or pressure)        | `lorebookAgent`, `summaryAgent` |
| `Compaction`         | After memory update (if fill ratio hit)               | `summaryAgent` (compaction strategy) |
| `GoalValidation`     | Inside `runExitFlow`                                  | `goalAgent` |
| `Exit`               | Final event (`HarnessCompleted` or `HarnessFailed`)   | none |

`PumpStationPhase` is an enum in `Pipeline/PumpStationModels.kt:37`. Each `PumpStationEvent` carries the phase that produced it; the trace funnel maps it to a more general `TracePhase` (see `Pipeline/PumpStationHelpers.kt:435`).


## Memory Management

PumpStation supports three memory management modes:

| Mode | Behavior |
|------|----------|
| `Compaction` | Default. When `contextFillRatio() > compactionThreshold`, the summary agent condenses `turnHistory` into a new summary. |
| `Truncation` | Leverages TPipe's `TokenBudget` and lorebook selection. Truncates context and selects lorebook entries to fit. |
| `Hybrid` | Both — deployed intelligently when context suddenly explodes before background agents can catch up. |

`PumpStationMemoryManagementMode` is in `Pipeline/PumpStation.kt:70`. When the harness is configured with a lorebook or summary agent, `P2PInitInternal` auto-promotes `Compaction` → `Hybrid` if the developer did not explicitly set the mode.

### Memory Update Cadence & KV-Cache Stability

By default (`lorebookTurnInterval = null`, `summaryTurnInterval = null`), both `lorebookAgent` and `summaryAgent` share `backgroundTurnInterval` (`5`). Because `updateSummary()` overwrites `turnSummary` (which is prepended near the top of the prompt prefix), frequent periodic summary runs invalidate provider prompt-prefix KV caches. For long-horizon agents that rely on prefix caching:
- Set `summaryTurnInterval = 0` so `summaryAgent` only runs on context pressure (`> compactionThreshold`), compaction, or explicit `ForceTarget.Summary`.
- Set `lorebookTurnInterval = 20` (or similar cadence) so `lorebookAgent` continues updating out-of-band without mutating the conversation prefix.
- Set `maxTurnHistorySize = 0` to disable count-based front-popping and let token-budget compaction serve as the sole history trimmer.

### Compaction Strategies

`PumpStationCompactionStrategy` (`Pipeline/PumpStation.kt:92`):

| Strategy | Behavior |
|----------|----------|
| `Whole` | Entire `turnHistory` is passed to the summary agent. Requires it to fit in the agent's context window. On overflow, `branchFailureFunction` is called. |
| `Chunked` | History is split into token-bounded chunks. Each chunk is summarized (sequentially with running summary, or in parallel with bounded concurrency), then folded. Survives very large contexts. |
| `Hybrid` | Dynamically chooses between `Whole` and `Chunked` based on headroom. |

`ChunkFanoutMode` (`Pipeline/PumpStationV3Models.kt:45`):

| Mode | Behavior |
|------|----------|
| `Sequential` | Default. Each chunk's summary carries forward the previous chunk's running summary. Causal order preserved. |
| `Parallel` | Chunks summarized concurrently with bounded concurrency (`maxParallelChunks`). All chunks folded by a second summary call. Cancellation through `coroutineScope` propagates on kill-switch trip. |

### Compaction Result Sealed Type

`CompactionResult` (`Pipeline/PumpStationV3Models.kt:117`) communicates the outcome of every compaction attempt:

```kotlin
sealed class CompactionResult {
    object SkippedBelowThreshold : CompactionResult()
    object SkippedNoAgent : CompactionResult()
    object SkippedCursorAlreadyAdvanced : CompactionResult()
    data class Applied(val inputTokens: Int, val outputTokens: Int, val generation: Long, val fanout: ChunkFanoutMode? = null) : CompactionResult()
    data class Inflated(val inputTokens: Int, val outputTokens: Int, val attempt: Int) : CompactionResult()
    data class DiscardedPreEmpted(val observedGeneration: Long, val currentGeneration: Long) : CompactionResult()
    data class RolledBack(val backupGeneration: Long, val reason: String) : CompactionResult()
    data class HandedOffToTruncation(val contextWindowBefore: Int, val contextWindowAfter: Int) : CompactionResult()
}
```

- `SkippedBelowThreshold` — fill ratio did not exceed `compactionThreshold`
- `SkippedNoAgent` — no summary agent bound
- `SkippedCursorAlreadyAdvanced` — another compaction already covered this range
- `Applied` — `turnHistory` was replaced with the summary
- `Inflated` — LLM summary was larger than input; orchestrator restores backup and retries with smaller scope
- `DiscardedPreEmpted` — cursor moved while LLM was in flight; result dropped without mutation
- `RolledBack` — DITL hook or orchestrator restored a backup
- `HandedOffToTruncation` — retry budget exhausted; failure policy's truncation path takes over

### Cursors

Pre-emption detection relies on two cursors:

```kotlin
@Serializable
data class CompactionCursor(
    val generation: Long = 0L,
    val lastCompactedTurnIndex: Int = -1,
    val lastCompactionStrategy: PumpStationCompactionStrategy? = null,
    val lastCompactionInputTokens: Int = 0,
    val lastCompactionOutputTokens: Int = 0,
    val lastCompactionTimestamp: Long = 0L,
    val lastFanoutMode: ChunkFanoutMode? = null
)

@Serializable
data class LorebookCursor(
    val lastUpdatedTurnIndex: Int = -1,
    val lastUpdateTimestamp: Long = 0L,
    val lastUpdateGeneration: Long = 0L
)
```

A strategy function captures the current `generation` on entry, performs the LLM work, and CAS-applies the result only if the generation is still unchanged when the LLM returns. If a concurrent compaction has advanced the generation, the first caller's work is stale and is returned as `DiscardedPreEmpted` without mutating `turnHistory`.

### Backups

```kotlin
@Serializable
data class CompactionBackup(
    val generation: Long,
    val turnIndex: Int,
    val turnHistory: List<ConverseData>,
    val latestContent: MultimodalContent?,
    val contextWindow: ContextWindow,
    val miniBank: MiniBank,
    val createdAt: Long = System.currentTimeMillis()
)
```

Captured before every compaction attempt; pushed to a ring buffer bounded by `maxCompactionBackups` (default 3). Used by `restoreFromBackup` to roll back `Inflated` or pre-empted attempts.


## Concurrency Modes

`PumpStationConcurrencyMode` (`Pipeline/PumpStation.kt:49`):

| Mode | Behavior |
|------|----------|
| `Async` | Background agents fire as soon as possible; queued via `backgroundMutex`. Harness advances without waiting. |
| `Blocking` | Each background agent blocks the harness until completion; agents run in sequence. |

Only some harness agents can run as `Async`. The path-safety, judge, dispatch, goal, and intervention agents are always `Blocking` by design.

`concurrencyMode` is the default for harness agent slots. Individual slots can override via `setConcurrencyMode(...)` on the slot.

### Foreground vs Background Agent Slots

`HarnessAgentSlot` (`Pipeline/PumpStationModels.kt:855`):

```kotlin
data class HarnessAgentSlot(
    val agent: P2PInterface?,
    val concurrency: PumpStationConcurrencyMode,
    val builderFunction: (suspend (harness: PumpStation) -> P2PInterface)? = null,
    val appendsToTurnHistory: Boolean = false
)
```

- **Blocking slots** fire synchronously during the foreground phase, in registration order. The harness awaits each result.
- **Async slots** are queued via `backgroundMutex` and launched on the station-scoped `asyncScope` (`SupervisorJob() + Dispatchers.Default`). The harness continues to the next phase. Failures are isolated. The scope is cancelled by `cancelAsyncJobs` at the end of `executeLocal`, so async coroutines cannot outlive the harness run.

`appendsToTurnHistory` (default `false`) is honoured only for `concurrency = Async` slots. When `true`, the agent's result is captured into a `PendingTurnEntry` and merged into `turnHistory` by the foreground drain at the next safe phase boundary; when `false`, the result is discarded (historical fire-and-forget). The station-wide `asyncAgentsAppendToTurnHistory` flag acts as an umbrella default; per-slot flags override the station default. See [Async Substrate](#async-substrate) below for the full contract.

Both slot types respect `interval` — a slot with `interval = 5` only fires every 5 turns (modulo). The `foregroundTurnInterval` and `backgroundTurnInterval` builder fields are shorthand for setting intervals on the default slot list.

### Background Jobs and Mutexes

The file-scope `backgroundJobs`, `backgroundMutex`, `lorebookMutex`, and `summaryMutex` are all declared in `Pipeline/PumpStationLoop.kt:464`. The lorebook and summary mutexes serialize their respective agent invocations to keep updates chronological; the background mutex serializes enqueueing (so concurrent turns do not race on the jobs list).

The lorebook agent is invoked under `lorebookMutex.withLock` in `updateLorebook` (`PumpStationLoop.kt:1336`). The summary agent under `summaryMutex.withLock` in `updateSummary` (`PumpStationLoop.kt:1504`).


## DITL Hooks

PumpStation exposes six Developer-in-the-Loop hooks plus three agent-level functions. The full lifecycle:

| Hook | Type | When it fires | Receives | Return |
|------|------|---------------|----------|--------|
| `preInitFunction` | `(suspend (MultimodalContent, PumpStation) -> MultimodalContent)?` | Once at startup, after `preInitAgent` | Original content | (Optional) transformed content |
| `preValidationJudgeFunction` | `(suspend (MultimodalContent, MiniBank, PumpStation) -> MiniBank)?` | Before judge fires | Base input + current MiniBank | Replacement MiniBank |
| `preInvokeFunction` | `(suspend (ContextWindow, MiniBank, PumpStation) -> Boolean)?` | Before judge fires | Context + MiniBank | `false` to abort the run with `InterventionTerminated` |
| `preValidationDispatchFunction` | `(suspend (MultimodalContent, ContextWindow, MiniBank, PumpStation) -> MiniBank)?` | Before dispatch fires | Base input + ContextWindow + MiniBank | Replacement MiniBank |
| `postGenerateFunction` | `(suspend (MultimodalContent, PumpStation) -> P2PInterface)?` | After dispatch produces a path request | Dispatch result | Optional `P2PInterface` surfaced in metadata |
| `pathValidationFunction` | `(suspend (MultimodalContent, PumpStation) -> Boolean)?` | After path executes | Path result | `false` to reject the result; original input flows through |
| `pathTransformationFunction` | `(suspend (MultimodalContent, PumpStation) -> MultimodalContent)?` | After path validation passes | Path result | Replacement content for `turnHistory` |
| `preMemoryFunction` | `(suspend (MemoryWriteProposal, PumpStation) -> MemoryWriteProposal?)?` | Before a lorebook/summary write lands | Proposed write | The write to apply (possibly modified), or `null` to reject |
| `postMemoryFunction` | `(suspend (MultimodalContent, PumpStation) -> MultimodalContent)?` | After lorebook/summary agents | Latest content | Replacement content |
| `preCompactionFunction` | `(suspend (MultimodalContent, ConverseData, ConverseHistory, PumpStation) -> MultimodalContent)?` | Before compaction | Latest content + overflow turn + history | Replacement content (advisory) |
| `postCompactionFunction` | `(suspend (MultimodalContent, ConverseHistory, PumpStation) -> MultimodalContent)?` | After compaction | Latest content + new history | Replacement content (advisory) |
| `onContextTruncated` | `(suspend (Boolean, Int) -> Unit)?` | When an agent truncates due to token budgeting | Whether truncated + free space | none |
| `pathSafetyFunction` | `(suspend (PathObject, String, PumpStation) -> Boolean)?` | For medium/high risk paths (alternative to `pathSafetyAgent`) | Path + schema | `true` to approve, `false` to reject |
| `pathLimitExceededFunction` | `(suspend (PathObject, String, PumpStation) -> PathLimitExceededResult)?` | When `maxTotalPathCallsPerPath` is exceeded | Path + reason | Dynamic policy result |
| `compactionRolledBackFunction` | `(suspend (CompactionBackup, String, PumpStation) -> CompactionBackup?)?` | When a backup is restored | Backup + reason | Replacement backup (or null to use as-is) |
| `messageFunction` | `(suspend (Any, PumpStation) -> Any?)?` | On demand when `P2PInterface.sendMessage(message)` is called | Incoming `message: Any` + live `PumpStation` | Optional `Any?` response |
| `externalContextProvider` | `((PumpStationTaskState) -> MutableMap<String, Any>)?` | Per dispatch turn (passed to reserve path `revealWhen`) | Task state | External context map |

The DITL hook order per turn:

1. `preInvokeFunction` (gates the turn)
2. `preValidationJudgeFunction`
3. `judgeAgent` runs
4. `preValidationDispatchFunction`
5. `dispatchAgent` runs
6. `postGenerateFunction` (surfaces optional agent in metadata)
7. (if path selected) `pathSafetyFunction` / `pathSafetyAgent` for medium/high risk
8. `PathObject.execute`
9. `pathValidationFunction` (gates result)
10. `pathTransformationFunction`
11. result appended to `turnHistory` and `rawTurnHistory`
12. (foreground phase) blocking harness agent slots
13. (memory phase) lorebook/summary agents run in the background; each proposed write passes through `preMemoryFunction` before it lands
14. (memory phase) `postMemoryFunction`
15. (compaction phase) `preCompactionFunction`, then `summaryAgent`, then `postCompactionFunction`

Setters on `PumpStation`:

```kotlin
fun setPreInitFunction(fn: (suspend (MultimodalContent, PumpStation) -> MultimodalContent)?): PumpStation
fun setPreValidationJudgeFunction(fn: (suspend (MultimodalContent, MiniBank, PumpStation) -> MiniBank)?): PumpStation
fun setPreInvokeFunction(fn: (suspend (ContextWindow, MiniBank, PumpStation) -> Boolean)?): PumpStation
fun setPreValidationDispatchFunction(fn: (suspend (MultimodalContent, ContextWindow, MiniBank, PumpStation) -> MiniBank)?): PumpStation
fun setPostGenerateFunction(fn: (suspend (MultimodalContent, PumpStation) -> P2PInterface)?): PumpStation
fun setPathValidationFunction(fn: (suspend (MultimodalContent, PumpStation) -> Boolean)?): PumpStation
fun setPathTransformationFunction(fn: (suspend (MultimodalContent, PumpStation) -> MultimodalContent)?): PumpStation
fun setPreMemoryFunction(fn: (suspend (MemoryWriteProposal, PumpStation) -> MemoryWriteProposal?)?): PumpStation
fun setPostMemoryFunction(fn: (suspend (MultimodalContent, PumpStation) -> MultimodalContent)?): PumpStation
fun setPreCompactionFunction(fn: (suspend (MultimodalContent, ConverseData, ConverseHistory, PumpStation) -> MultimodalContent)?): PumpStation
fun setPostCompactionFunction(fn: (suspend (MultimodalContent, ConverseHistory, PumpStation) -> MultimodalContent)?): PumpStation
fun setOnContextTruncated(fn: (suspend (Boolean, Int) -> Unit)?): PumpStation
fun setPathSafetyFunction(fn: (suspend (PathObject, String, PumpStation) -> Boolean)?): PumpStation
fun setPathLimitExceededFunction(fn: (suspend (PathObject, String, PumpStation) -> PathLimitExceededResult)?): PumpStation
fun setCompactionRolledBackFunction(fn: (suspend (CompactionBackup, String, PumpStation) -> CompactionBackup?)?): PumpStation
fun setMessageFunction(func: (suspend (Any, PumpStation) -> Any?)?): PumpStation
fun setExternalContextProvider(provider: ((PumpStationTaskState) -> MutableMap<String, Any>)?): PumpStation
```

All setters return `this` for chaining. The DSL exposes these as `setXyz { ... }` builder setters via the top-level `PumpStationBuilder`.


### Message Hook (`sendMessage`)

`messageFunction` provides an out-of-band bridge between an external host application and a running `PumpStation` (or individual `PathObject`). Unlike lifecycle hooks, it does not fire automatically per turn — it runs whenever `sendMessage(message)` is called on the `P2PInterface`:

```kotlin
val station = pumpStation("external-glue") {
    messageFunction = { message, harness ->
        when(message)
        {
            is GateSignal -> {
                harness.signalGateway(message.gateName)
                harness.getGatewayStageIndex()
            }
            else -> null
        }
    }
    path("work") {
        setMessageFunction { message, path -> "${path.pathName}:$message" }
        setExecutionFunction { content, _, _, _ -> content }
    }
}

// External caller holding only a P2PInterface reference:
val p2pRef: P2PInterface = station
val stageIndex = p2pRef.sendMessage(GateSignal("todo-check"))
```

- Stored as `@Transient @Volatile` so concurrent external callers can invoke `sendMessage()` safely while the harness loop is running.
- Pass `null` to `setMessageFunction(null)` to clear the binding.


### Pre-Memory Hook

`preMemoryFunction` is the developer-side gate between a harness memory agent producing output and that output landing in persistent memory. It is the dedicated place where a developer can approve, modify, or reject a lorebook write or a summary write. (The lorebook and summary agents also carry their own `terminatePipeline` / `passPipeline` write veto, but that is the agent declining, not the developer adjudicating.)

**Type:**

```kotlin
(suspend (proposal: MemoryWriteProposal, harness: PumpStation) -> MemoryWriteProposal?)?
```

**Scope — three write paths are gated:**

| Path | Proposal subtype | What lands on approval |
|------|------------------|-------------------------|
| Typed lorebook envelope (`LorebookAgentOutput`) | `MemoryWriteProposal.Lorebook` (`legacy = false`) | The merged/replaced lorebook entries plus the deletions, then the lorebook cursor advances to `compactedThroughTurn` |
| Legacy free-form lorebook JSON (a `LoreBook` object or array) | `MemoryWriteProposal.Lorebook` (`legacy = true`) | The parsed entries, merged into the lorebook map. The cursor does **not** advance on this path |
| Summary agent output | `MemoryWriteProposal.Summary` | `turnSummary`, replaced wholesale |

`MemoryWriteProposal` is a `@Serializable sealed interface` in `Pipeline/PumpStationMemoryModels.kt` with two data-class subtypes, `Lorebook` and `Summary`. Both carry `runId` and `turnIndex` so a hook can correlate the proposal with the turn that produced it.

**Approve, modify, or reject:**

The return value carries the decision:

- **Return the proposal unchanged** — the write lands as the agent produced it.
- **Return a modified proposal** — the *modified* write lands, not the original. This is the case a Boolean gate cannot express: a developer can strip one lorebook entry, rewrite a summary, change a `LorebookOperation.Merge` into a `LorebookOperation.Replace`, or advance `compactedThroughTurn` to a different turn.
- **Return `null`** — the write is rejected. Nothing lands.

The returned proposal must be the same subtype as the one passed in. A `MemoryWriteProposal.Summary` returned for a lorebook proposal (or vice versa) is treated as a rejection with `reason = "proposal type mismatch"` — the harness does not attempt to coerce between subtypes.

```kotlin
// Illustrative: ALLOWED_KEYS and MAX_SUMMARY_CHARS are developer-defined.
station.setPreMemoryFunction { proposal, _ ->
    when (proposal)
    {
        is MemoryWriteProposal.Lorebook ->
        {
            // Drop entries the agent invented but the developer does not trust.
            val trusted = proposal.updates.filter { it.key in ALLOWED_KEYS }
            proposal.copy(updates = trusted)
        }
        is MemoryWriteProposal.Summary ->
        {
            if (proposal.text.length > MAX_SUMMARY_CHARS) proposal.copy(text = proposal.text.take(MAX_SUMMARY_CHARS))
            else proposal
        }
    }
}
```

The DSL exposes the same hook as a builder property:

```kotlin
val station = pumpStation("research-station") {
    // ...
    preMemoryFunction = { proposal, _ ->
        if (proposal is MemoryWriteProposal.Lorebook)
        {
            proposal.copy(updates = proposal.updates.filter { it.key in ALLOWED_KEYS })
        }
        else proposal
    }
}
```

**Rejection semantics:**

- A rejected **lorebook** write does not land and does **not** advance the lorebook cursor. The turns that were folded into the rejected proposal stay "unlearned" and are re-offered to the lorebook agent on the next memory update.
- A rejected **summary** write leaves the previous `turnSummary` in place. The summary agent's proposal is simply discarded.

**Fail-closed on exception:**

If the hook throws, the write is rejected and the harness continues. The exception message is recorded on the emitted event's `reason` field as `hook exception: <message>`. This matters because the memory update runs inside a background coroutine where an escaping exception would be swallowed and silently kill the job — fail-closed means a broken hook can never silently approve a write.

**Ordering relative to the staleness check:**

On the typed lorebook path, the cursor staleness check runs *before* the hook. An output whose `compactedThroughTurn` is not strictly greater than the current cursor is discarded as a no-op and never reaches the hook — a superseded write is not something the developer needs to adjudicate.

**Background-thread caveat:**

The hook fires inside the memory-update background job, not on the foreground harness loop. It runs under `lorebookMutex` (lorebook) or `summaryMutex` (summary) on the station-scoped `asyncScope` (`Dispatchers.Default`) — or on `GlobalScope` when `asyncJobsScopedToStation` is disabled. A slow hook delays only that memory update; it does not stall the judge/dispatch loop. But it does hold the mutex, so a hook that blocks indefinitely blocks every later lorebook or summary update for the life of the station. Keep the hook fast, and do not call back into the harness's foreground-only surfaces from it.

**Cursor-growth caveat:**

Because a rejected lorebook write leaves the cursor untouched, repeatedly rejecting the same proposal means the lorebook agent is re-fed the same growing slice of turns on every memory update. The agent's input — and its cost — grows without bound. If the intent is to *edit* rather than *block* a write, approve it with a modified proposal (including an advanced `compactedThroughTurn`) instead of rejecting it outright. Reserve rejection for writes that should genuinely not be learned.

**Event:**

Every evaluation publishes a `MemoryWriteEvaluated` event (`Pipeline/PumpStationModels.kt:838`) carrying `kind` (`MemoryWriteKind.LOREBOOK` or `MemoryWriteKind.SUMMARY`), `approved`, `updateCount`, `deletionCount`, `summaryLength`, and `reason`. The event is emitted **only when a hook is bound**, so an unbound station produces no extra event traffic. It surfaces in the trace visualizer under the `🛡` / `MemWrite` label.


## Path Risk Levels

`PathRiskLevel` (`Pipeline/PumpStation.kt:132`):

| Level | Behavior |
|-------|----------|
| `Low` | Path runs without safety gate. Default for every path. |
| `Medium` | Path-safety agent / function fires before the path runs. |
| `High` | Path-safety gate fires. The path is rejected on `safe: false`. |

The safety gate calls `pathSafetyFunction` if set, then falls back to `pathSafetyAgent`. If neither is set, paths above `Low` risk are approved automatically. To force a manual review for medium/high risk paths, configure at least one of them.

Risk level is set on the path object:

```kotlin
path("dangerous") {
    risk = PathRiskLevel.High
    // ...
}
```


## Loop Guards

Three guards run before each path call. All three share the same wiring: on trip, the harness emits a `LoopGuardTripped` event with `guard` naming the guard that fired, sets `taskState.exitReason = LoopGuardTripped` and `taskState.lastError = LoopGuardTriggered`, and halts via `latestContent.terminatePipeline`. The trace visualizer renders all three under the same `ps-bg-warning` background pill and warning fact card, distinguishing them only by the `guard` metadata field on the emitted event.

### `maxConsecutiveSamePath`

Default `3`. When the dispatch agent selects the same path `N` consecutive turns, the harness emits a `LoopGuardTripped` event, optionally invokes `interventionAgent` (if set), and proceeds with the call. The developer can detect this in DITL hooks or in their intervention agent.

After a `LoopGuardTripped`, the consecutive-same-path counter resets to zero rather than staying at the threshold. The next dispatch turn starts fresh and a future return to the tripping path gets the full `maxConsecutiveSamePath` budget again.

### `maxConsecutiveUnknownPaths`

Default `null` (disabled). When the dispatch agent picks a path name that doesn't resolve to any registered path (a name the harness never knew about — for example, a hallucination like `flarble` or a stale name from a prompt that listed removed paths), the harness emits `PathFailed(error=UnknownPath)` and the dispatch loop retries on the next turn. When that failure has happened `N` consecutive turns in a row, the harness trips the new guard.

The counter increments only on `UnknownPath` outcomes and resets on every successful path resolution (any path, including paths that later hit the path-safety gate or trip `maxConsecutiveSamePath`). The guard is also reset when it trips, so a subsequent run of a different station on the same PumpStation instance does not inherit the streak.

This guard is the safety net for the LLM-stuck-on-unknown-path failure mode that the existing loop guards do not cover. `maxConsecutiveSamePath` and `maxTotalPathCallsPerPath` only fire on a path that successfully resolves; if the LLM dispatches a name that never existed in the registry, those guards never see it. `maxConsecutiveUnknownPaths` closes that gap.

The trace event carries `metadata.guard = "maxConsecutiveUnknownPaths"`, `metadata.pathName` is the actual name the LLM dispatched, and `metadata.detail = "consecutive=<n>, limit=<n>"`.

### `maxTotalPathCallsPerPath`

Default `null` (disabled). When set, after the call count for a path exceeds the cap, the harness emits `LoopGuardTripped` and consults the policy:

| `PathLimitExceededPolicy` | Behavior |
|---------------------------|----------|
| `Skip` | Move the path to `reservePaths` (effectively hiding it from dispatch). The path is no longer visible until revealed. |
| `Halt` | Set `lastError = MaxTurnsExceeded` and return the input unchanged. The finalization phase emits a `HarnessFailed` event. |
| `Continue` | Log the violation via a `PathFailed` event and proceed with the call anyway. |

The `pathLimitExceededFunction` DITL hook can override the static policy with a dynamic result.

All three loop-guard events are emitted on `PumpStationPhase.PathExecution` and share the same wire shape — see [`LoopGuardTripped`](api/pumpstation-models.md#path-and-loop-guard-events) for the field-level contract and the `guard` discriminator.

### Proactive Path-Loop Detection (`pathLoopDetection`)

Unlike the hard-ceiling loop guards above (which inspect only outer `pathName` and immediately halt or hide paths), `pathLoopDetection` is an opt-in, **soft** detector (`null` by default) that correlates `PathStarted`, `SuperPathRouted`, `PathCompleted`, and `PathFailed` events across a bounded 32-call ring buffer to detect succeeding or failing loops and wake `healthAgent` (or steer directly via `PathLoopAction.SteerDirectly`) without halting the harness:

- **`IdenticalCall`** (`maxIdenticalCalls`, `identicalCallWindow`): same `(effectivePathName, inputHash)` repeated within a sliding window without intervening `progressResetPaths` mutations.
- **`RepeatingCycle`** (`maxCycleRepeats`, `maxCycleLength`): consecutive repeats of a multi-call cycle (`A -> B -> A -> B`) matching `(effectivePathName, inputHash, outputHash)`.
- **`OutputStagnation`** (`maxConsecutiveSameOutput`): consecutive calls to the same effective tool returning identical non-empty output (including a content hash over `MultimodalContent.binaryContent` so visually distinct screenshots do not falsely collide).
- **`ConsecutiveSameOuterPath`** (`maxConsecutiveSameOuterPath`, default `null`): optional soft streak check on the same outer path name.

`exemptPaths` excludes legitimate polling/wait tools (exact match or `/tool` suffix match), `progressResetPaths` advances the progress epoch on mutating paths (preventing false positives during normal TDD edit-test cycles), and `blockOnLoopTrigger = true` runs the loop-triggered health check synchronously so any steering hint lands at `BeforeDispatch` before the next dispatch turn. See [`PumpStationPathLoopDetectionConfig`](api/pumpstation-models.md#pumpstationpathloopdetectionconfig).


## Reserve Paths

Reserve paths are stored in `reservePaths` and are not visible to the dispatch agent until their `revealWhen` predicate evaluates to true. This is useful for:

- Token-cost control: a rarely-needed path is hidden from the dispatch prompt until the situation warrants it
- Capability gating: a path only becomes available after a specific event in the harness
- Progressive disclosure: a path's description can be revealed based on the current turn index, error ratio, or task state

```kotlin
reservePath("sandboxed-shell") {
    description = "Runs a shell command in a sandbox."
    risk = PathRiskLevel.High
    revealWhen { taskState, _ ->
        taskState.turnIndex > 3 && taskState.lastSelectedPathName != "sandboxed-shell"
    }
    setExecutionFunction { content, station, _, _ ->
        // ... run shell command ...
        MultimodalContent(text = "shell output")
    }
}
```

Once a reserve path is revealed, it stays visible for the remainder of the run (sticky). The `getVisiblePathDescriptorsInternal` method (`Pipeline/PumpStation.kt:1739`) is responsible for filtering reserve paths based on `revealWhen`. The set of revealed reserve paths is tracked in the internal `revealedReservePaths` set.

A `ReservePathRevealed` event is emitted on the first turn a reserve path becomes visible, with `pathName` and the full list of reserve paths.

A `SuperPathRouted` event (or the trace node `PUMP_STATION_SUPERPATH_ROUTED`) is emitted on every SuperPath resolution branch.


## Super Paths

A `SuperPath` (`Pipeline/PumpStationSuperPath.kt`) is a **bundle of contained paths exposed as a single dispatchable path** — the "connector of paths," mirroring what a connector is to a pipeline. It is the prompt-cache-friendly counterpart to the reserve/reveal system:

| Mechanism | What's hidden | Cost of discovery |
|-----------|---------------|-------------------|
| Reserve/reveal | Paths are removed from the menu and re-added on demand | **Breaks the dispatch prompt cache** every time the visible set changes |
| `SuperPath` | Paths are bundled behind one stable menu line | **1–2 extra LLM query turns**; the learned knowledge then persists in conversation history, and the menu line never changes |

Use a `SuperPath` when you have many related paths (e.g. a tool suite) that you don't want to carry individually in the dispatch menu, but where you also don't want the cache churn of reveal/hide.

### How it works

Only the `SuperPath` itself appears in the dispatch menu — its contained paths are **never individually registered** on the station. The menu line carries an auto-generated **protocol schema** (the cache-stable line) that documents three query ops:

| op | extra fields | effect |
|----|--------------|--------|
| `list` | — | reply with the names + descriptions of every contained path (the "initial search") |
| `describe` | `pathName` | reply with the contained path's `PathDescriptionData` — the same record the dispatch agent would see in its own system prompt |
| `invoke` | `pathName`, `args` | route into that contained path and run it through its **normal execution stack** ("like normal") |

If the input carries **no valid envelope op**, the `SuperPath` falls back to **schema sniffing**: it parses the input JSON and matches it against each contained path's required top-level keys. A unique match is invoked with the whole candidate as input; multiple matches produce a **disambiguation reply**; zero matches fall back to the listing. A developer `customRouter` can override both the envelope and sniffing when strict, deterministic control is needed.

An invoked contained path's loop-control flags (`passPipeline`, `terminatePipeline`, `interuptPipeline`) are carried on the returned content unchanged, so exit mechanics behave exactly as they do for a directly dispatched path. Results are stamped with `metadata["routedVia"] = "<superPath>/<innerPath>"`.

```kotlin
pumpStation("research") {
    judgeAgent = Pipeline()
    dispatchAgent = Pipeline()

    superPath("researchTools") {
        description = "Bundles the research tool suite behind one dispatchable path."
        listingMessage = "Available: webSearch, factCheck — query me to use them."
        path("webSearch") {
            description = "Searches the web."
            schema = """{"required":["query"]}"""
            setInternalAgent(webSearchAgent)
        }
        path("factCheck") {
            description = "Verifies a claim."
            aliases("fact_check", "verifyClaim")
            setExecutionFunction { content, _, _, _ -> MultimodalContent(text = "verified") }
        }
    }
}
```

### Path Aliases

Contained paths can register alternate lookup names via `alias(...)` / `aliases(...)` in the DSL (`ContainedPathBlock`) or `registerAlias` / `registerAliases` / `getAliasesFor` on `SuperPath`. Aliases resolve case-insensitively after exact canonical-name matching across `describe`, `invoke`, and all visibility controls (`hidePath`, `showPath`, `isPathVisible`, `setVisiblePaths`, `setPathAvailability`, `setPathHiddenReason`), while remaining omitted from `resolveProtocolSchema()` (`One of: ...`) and `list` replies so the menu stays compact and KV-cache-stable. Aliases never shadow existing canonical contained-path names.

### Cost and kill switch

Because contained paths are not members of the station's `pathList`, **per-inner-path kill switches are not individually enforced** by the harness — the `SuperPath`'s own `killSwitch` and the station-level checks cover cost. A `SuperPath` may nest other `SuperPath`s up to a depth of 4 (init-time error beyond).

### Dynamic visibility

Contained paths inside a `SuperPath` can be hidden or shown at runtime without mutating the dispatch menu line, keeping the dispatch prompt cache intact. Visibility is non-sticky and enforced on `list`, `describe`, `invoke`, schema sniffing, and `customRouter`.

| Mechanism | API / DSL | Behavior |
|---|---|---|
| Imperative | `hidePath`, `showPath`, `hidePaths`, `showPaths`, `setVisiblePaths` | Toggles contained paths by name (retrievable via `station.getSuperPath(name)`). |
| Per-path predicate | `availableWhen(reasonWhenHidden) { taskState, ctx -> ... }` / `setPathAvailability` | Evaluates on every visibility check; optional `initiallyHidden` / `hiddenReason`. |
| Bundle policy | `setAccessPolicy` / `setVisibilityFilter` | Evaluates a single filter across all contained paths. |
| Gateway stage | `hideSuperPathMember`, `showSuperPathMember`, `setSuperPathVisibleMembers` | Toggles inner paths on stage transitions without altering `pathList`. |
| Behavior flags | `stealthHiddenPaths`, `notifyOnVisibilityChange`, `omitPathNamesFromSchema` | Masks hidden paths as unknown; appends tail `ConverseRole.harness` notices on change; omits `One of: ...` from `resolveProtocolSchema()` (automatic when dynamic rules are set). |

All three control layers compose with AND: a contained path is usable only when not imperatively hidden and all configured predicates allow it. Denied calls emit `SuperPathRouted(op = "denied", success = false)`, and `notifyOnVisibilityChange = true` emits `SuperPathVisibilityChanged`.

```kotlin
superPath("fileTools") {
    description = "File reading and editing tools."
    notifyOnVisibilityChange = true
    path("readFile") {
        description = "Reads a file."
        setExecutionFunction { ... }
    }
    path("writeFile") {
        description = "Writes a file."
        availableWhen(reasonWhenHidden = "Plan mode active.") { _, ctx ->
            ctx["planMode"] != true
        }
        setExecutionFunction { ... }
    }
}
```


## Async Substrate

Async work in `PumpStation` comes from two sources: paths marked with `isRunsInBackground = true`, and additional harness agent slots configured with `concurrency = PumpStationConcurrencyMode.Async`. Both sources run as coroutines outside the foreground turn loop, and both need a way to land their results back into the harness conversation without corrupting it. The async substrate is the thread-safe interface that makes that possible.

### State and Lifetime

The substrate is anchored by four pieces of state, all declared on `PumpStation`:

| Field | Type | Purpose |
|-------|------|---------|
| `asyncScope` | `CoroutineScope` (`SupervisorJob() + Dispatchers.Default`) | The scope backing every async coroutine launched by the harness. Replaces the pre-substrate `GlobalScope.launch` calls so async work cannot outlive `executeLocal`. |
| `pendingAsyncResults` | `Channel<PendingTurnEntry>` (`UNLIMITED`) | Queue of async-produced turn entries awaiting foreground drain. Bounded by `maxConcurrentBackgroundAgents` in practice. |
| `historyMutex` | `Mutex` | Serializes async-origin writes to `turnHistory` and `rawTurnHistory`. Foreground code paths keep their single-coroutine funnel and do not need to acquire this mutex. |
| `asyncSeqCounter` | `AtomicLong` | Monotonic id assigned to every `PendingTurnEntry` at enqueue time. The foreground drain sorts pending entries by `seq` so out-of-order async completions still produce a deterministic merge order from the LLM's perspective. |

`ConverseHistory` is a plain data class with no internal lock, so direct mutation of `turnHistory` from async code is NOT safe. The single thread-safe access point is `appendTurnEntryAsync(entry, source)` (and its batch sibling `appendTurnEntriesAsync`), which acquires `historyMutex`, appends the entry, and emits an `AsyncTurnAppended` event.

### Drain Ordering

The foreground calls `drainPendingAsyncResults()` at two safe phase boundaries:

1. **Start of `runJudgePhase`** — so the judge sees async completions from prior turns
2. **Start of `runFinalizationPhase`** — so any final-turn async work lands before finalization completes

The drain batch-pulls everything currently buffered in `pendingAsyncResults`, sorts by `seq`, and merges into `turnHistory` (and `rawTurnHistory`) under `historyMutex`. Producers may continue to enqueue after the drain returns; the next drain picks them up. Per-path opt-out via `PathObject.setSuppressHistoryEmit` is honoured during the merge.

The `seq`-based ordering is chosen over wall-clock completion order because, from the LLM's perspective inside the harness, intent order (the order producers declared their work) is more stable than completion order under concurrent completions. A `Channel` preserves submission order naturally; sorting by `seq` makes the property explicit and observable.

### Per-Producer Opt-In and Opt-Out

Four flags govern whether an async result is captured into `turnHistory`:

| Flag | Default | Scope | Effect |
|------|---------|-------|--------|
| `asyncPathsAppendToTurnHistory` (station) | `true` | All async paths | Umbrella switch. When `false`, the drain returns 0 regardless of per-path opt-out. |
| `PathObject.setSuppressHistoryEmit` (per-path) | `false` | One async path | Per-path override. When `true`, the path's `PathCompleted` event still fires, but the drain skips the history merge. |
| `asyncAgentsAppendToTurnHistory` (station) | `false` | All async harness agents | Umbrella switch. When `false`, async agents run fire-and-forget (results discarded). |
| `HarnessAgentSlot.appendsToTurnHistory` (per-slot) | `false` | One async agent | Per-slot override. The slot's value OR-ed with the station default. When true, the result is captured into a `PendingTurnEntry` and merged. |

### Cancellation Lifecycle

`runFinalizationPhase` calls `drainPendingAsyncResults()` first, then `cancelAsyncJobs()`. Events emitted during cancellation are delivered synchronously through the PumpStation event funnel. `cancelAsyncJobs` honors `asyncJobGracePeriodMs`:

- **`null` (the default)**: the wait is unbounded. `cancelAsyncJobs` yields once so any in-flight suspend point can make progress, then cancels `asyncScope`. Long-running async paths (e.g. an async path that wraps a multi-minute LLM call) are not artificially timeboxed.
- **A millisecond value**: the wait is bounded by `withTimeoutOrNull(gracePeriodMs) { yield() }`. Coroutines that do not finish within the window are cancelled; their partial results are NOT merged into `turnHistory`.

The default is `null` because TPipe intentionally does not impose arbitrary timeouts on user work. Developers who need a hard upper bound should set this to a value that matches their worst-case LLM round-trip plus safety margin (e.g. 30 minutes for production agent harnesses).

`asyncJobsScopedToStation` defaults to `true` so async coroutines cannot outlive `executeLocal`. Setting it to `false` restores the pre-substrate `GlobalScope.launch` behavior, which is preserved for back-compat but should be considered legacy.

### Pushing From Custom Async Agents

Custom async harness agents and DITL hooks running on `asyncScope` should use `appendTurnEntryAsync` (or `appendTurnEntriesAsync` for batches) to land results in the conversation. The corresponding `AsyncTurnAppended` event carries the `source` identifier and the `seq` so observers can correlate the merge back to the dispatch. Direct mutation of `turnHistory` from async code is unsafe because `ConverseHistory` is a plain data class with no internal lock.

```kotlin
pumpStation("research") {
    asyncAgentsAppendToTurnHistory = true
    asyncJobGracePeriodMs = 30 * 60 * 1000L  // 30 minutes

    harnessAgentBuilder({ station ->
        MyAsyncResearchAgent(station)
    }, concurrency = PumpStationConcurrencyMode.Async)
}
```

The full public API surface (setters, getters, drain internals) is documented in **[PumpStation API Reference](../api/pumpstation.md#async-substrate)**.


## Wait / Join: Suspending the Main Loop

Sometimes the "main agent" — a path's `executionFunction`, a DITL hook, or external code — needs the harness main loop to **go to sleep until a condition is met**, then resume forward. The wait / join mode gives that a first-class surface without changing the existing fire-and-collect behavior (the feature is off by default).

The canonical use case is **join-all-paths**: you fan out a batch of sub-agent paths in parallel and want the loop to block until *every* one of them has returned a value, rather than discovering the batch settled on the next judge turn.

### The Wait / Join API

```kotlin
val station = buildTestStation()

// 1. Join all in-flight async paths (the "join-all-paths" mode)
station.waitUntil(AllPathsSettled(batchName = "research"), "join", timeoutMs = 30_000)

// 2. Wake on a specific event flowing through the harness funnel
station.waitUntil(OnEvent(filter = { it is PathCompleted && it.pathName == "done" }), "evt")

// 3. Wait on a polled external condition
station.waitUntil(OnCondition({ externalState.ready }, pollIntervalMs = 50), "cond")

// 4. Manual control (the "main agent" releases / cancels from elsewhere)
val handle = station.requestWait(AllPathsSettled(), "h")
// ...later, from a DITL hook or observer:
station.releaseWait("h")   // or station.cancelWait("h")
```

`waitUntil` suspends the calling coroutine; the harness resumes when the condition holds. Three spec shapes are supported (all in `PumpStationWaitSpec`):

| Spec | Resolves when | Typical use |
|------|---------------|-------------|
| `AllPathsSettled` | The in-flight async path counter returns to zero | Join a fanned-out batch of sub-agents |
| `OnEvent(filter)` | A `PumpStationEvent` matching `filter` is emitted | Wake the loop on a specific harness event |
| `OnCondition(predicate, interval)` | A polled predicate returns true | Wait on external state the harness doesn't emit events for |

### First-Class Join Mode (MultiPath)

By default a MultiPath dispatch fans out a batch of async paths and **fires-and-collects on the next judge turn** — the KDoc calls this the "Phase 1" behavior. To make the join first-class, opt in:

```kotlin
pumpStation("research-fanout") {
    pathExecutionShape = PathExecutionShape.MultiPath
    waitPolicy {
        joinAllPathsOnMultiDispatch = true   // block the dispatch turn until all legs settle
        defaultTimeoutMs = 30_000L           // warn + continue on a slow leg
    }
    path("agentA") { ... }
    path("agentB") { ... }
}
```

When enabled, `runDispatchPhaseMulti` joins on an `AllPathsSettled` wait (the join-all-paths mode) before the turn returns, so the judge's next call sees the whole batch in one context. When disabled (the default), the existing behavior is preserved exactly — the flag only turns the join on.

### Timeout: Warn + Continue

A timed-out wait does **not** halt the harness. It emits `WaitCompleted(satisfied = false, reason = Timeout)` and the loop advances — the judge sees whatever has settled so far and decides. This matches the harness's soft-correction philosophy (hints, nudges, warnings). Set `defaultTimeoutMs` / the `timeoutMs` argument to bound a join; leave it `null` for an unbounded wait.

### Events

| Event | Carries |
|-------|---------|
| `WaitStarted(waitName, specLabel, timeoutMs)` | A wait was requested and the loop is now suspended |
| `WaitCompleted(waitName, specLabel, satisfied, reason, elapsedMs)` | A wait settled (`Resolved` / `Timeout` / `Cancelled` / `ForceHalted`) |

Both map to trace types `PUMP_STATION_WAIT_STARTED` / `PUMP_STATION_WAIT_COMPLETED` (icons `💤` / `☑️`).

### Cancellation Boundaries

The wait service is torn down cleanly on the three "stale condition" boundaries — `forceHalt`, `cancelAsyncJobs`, and `restoreSnapshot` all call `waitService.cancelAll()` so a suspended loop is never left blocking on a condition that can no longer be satisfied. A wait is a transient rendezvous, not snapshot state: it is intentionally not part of `PumpStationSnapshot`.

### Scope: Paths Only

The join metric (`inFlightPathCount`) counts **`launchAsyncPath` legs only** — the paths you dispatched. The interval-gated async harness-agent slots (`runBackgroundAgentsPhase`) do not participate, so a join does not block on scheduled utility agents. This is the locked "paths only" join scope.


## Stash, Snapshots, and Pause/Resume

### Stash

`PumpStation.stash: MutableMap<String, ConverseData>` is an in-memory escape hatch for content that would blow out the prompt budget. DITL hooks (typically `pathTransformationFunction`) can move oversized content into the stash and replace the `turnHistory` entry with a placeholder. A path designed to handle the stashed data can call `station.retrieveStash(stashId)` to pull it back.

The stash manifest (`station.getStashManifest(): List<StashEntry>`) surfaces rich metadata without loading the full content:

```kotlin
@Serializable
data class StashEntry(
    val id: String,
    val sourcePath: String?,
    val createdTurn: Int,
    val reason: StashReason,
    val tokenEstimate: Int?,
    val byteSize: Long?,
    val preview: String
)
```

`StashReason` (`Pipeline/PumpStationModels.kt:115`):

```kotlin
enum class StashReason {
    TokenOverflow,
    BinaryPayload,
    ErrorLog,
    UnsafeForPrompt,
    DeveloperRequested,
    BackgroundResult
}
```

A path can reach back into the stash via the extension `PathObject.getStashContent(stashId, station)` (`Pipeline/PumpStationPathObjectExtensions.kt:55`).

### Snapshots

`saveSnapshot()` and `restoreSnapshot(snapshot)` are the high-risk-boundary save/restore. The snapshot captures the full task state plus the curated and raw history, context window, MiniBank, and stash manifest.

```kotlin
@Serializable
data class PumpStationSnapshot(
    val taskState: PumpStationTaskState,
    val turnHistory: ConverseHistory,
    val rawTurnHistory: ConverseHistory,
    val turnSummary: String,
    val contextWindow: ContextWindow,
    val miniBank: MiniBank,
    val stashManifest: List<StashEntry>,
    val visiblePathNames: List<String>,
    val reservePathNames: List<String>
)
```

After `restoreSnapshot`, `harnessIsReady` is set to `true` and a `HarnessResumed` event is emitted.

### Pause and Resume

`pauseAt(vararg phases)` registers pause phases. The harness calls `checkPauseGuards(phase)` at the named phase boundaries; if the current phase is in the pause set, the harness emits `HarnessSuspended` and suspends on a rendezvous channel.

`resume()` clears the pause phases, emits `HarnessResumed`, and sends a signal to the suspended `checkPauseGuards` call.

Pause phases: `BeforeJudge`, `AfterJudge`, `BeforeDispatch`, `AfterDispatch`, `BeforePathSafety`, `BeforePathExecution`, `AfterPathExecution`, `BeforeMemoryUpdate`, `BeforeCompaction`, `BeforeGoalValidation`, `BeforeExit`.

## Steering: Mid-Loop Context Injection

The steering feature lets external callers inject `MultimodalContent` into the agent's visible `turnHistory` at configurable `PumpStationPausePhase` boundaries without disrupting the running loop. Unlike `pauseAt()`, steering does not halt the harness — the injection is non-blocking and thread-safe under the existing `Mutex`-protected history writes.

### Configuration Surface (DSL)

Configure initial persistent overlays and one-shot instructions inside the `pumpStation { }` block:

```kotlin
pumpStation("my-station") {
    path("search") { /* ... */ }

    steeringPolicy {
        // Persistent overlay — fires on every BeforeJudge
        persistentOverlay(PumpStationPausePhase.BeforeJudge) {
            text("Always verify the user's last request before proceeding.")
        }

        // One-shot — fires once at the next AfterDispatch, then discarded
        phaseBoundContent(PumpStationPausePhase.AfterDispatch) {
            text("Check the async channel for pending path results.")
        }
    }
}
```

The `SteeringPolicyBuilder` exposes two overloads per method:
- `persistentOverlay(phase, content: MultimodalContent)` / `persistentOverlay(phase, text: String)`
- `phaseBoundContent(phase, content: MultimodalContent)` / `phaseBoundContent(phase, text: String)`

### Runtime API

Push new instructions at runtime without halting the loop:

```kotlin
// One-shot — fires at the next occurrence of the phase, then discarded
station.steer(PumpStationPausePhase.BeforeJudge) {
    text("User just asked: focus on the security audit.")
}

// Persistent — fires on every occurrence until cleared or replaced
station.steerPersistent(PumpStationPausePhase.BeforeJudge) {
    text("Budget is $50. Do not exceed.")
}

// Clear the persistent overlay
station.clearSteering(PumpStationPausePhase.BeforeJudge)
```

All three methods are `suspend` and may be called concurrently with the running loop from any thread or coroutine context.

### Phase Boundaries (11 chokepoints)

Steering is injected at every one of the 11 `PumpStationPausePhase` boundaries in the harness loop. Each chokepoint is wired via the `injectSteeringForPhase(phase)` extension on `PumpStation`, called at the right semantic boundary in `PumpStationLoop.kt`:

| Phase | Location | Purpose |
|-------|----------|---------|
| `BeforeJudge` | `runTurn` before `runJudgePhase()` | Inject guidance before the judge LLM decides |
| `AfterJudge` | `runTurn` after `runJudgePhase()` | Inject guidance after the judge returns |
| `BeforeDispatch` | `runTurn` before `runDispatchPhase()` | Inject guidance before the dispatch LLM picks a path |
| `AfterDispatch` | `runTurn` after `runDispatchPhase()` | Inject guidance after dispatch returns |
| `BeforePathSafety` | `invokePath` before path safety check | Inject guidance before the safety check |
| `BeforePathExecution` | `runTurn` before `invokePath()` | Inject guidance before the path runs |
| `AfterPathExecution` | `runTurn` after `invokePath()` | Inject guidance after the path completes |
| `BeforeMemoryUpdate` | `runTurn` before memory update | Inject guidance before history is written |
| `BeforeCompaction` | `runTurn` before compaction | Inject guidance before compaction runs |
| `BeforeGoalValidation` | `runExitFlow` | Inject guidance before goal validation |
| `BeforeExit` | `runExitFlow` before harness exit | Inject guidance on the exit path |

### Combination Semantics

At each phase boundary, the drain returns a list ordered as:
1. **Persistent overlay first** (if set for that phase) — fires on every match
2. **One-shot instructions** in FIFO order — fire once, then discarded

After the drain, the persistent overlay remains in place; the one-shot queue is empty for that phase.

### Metadata Provenance

Every injected entry carries a canonical `metadata["steering"]` envelope with four fields:

| Key | Type | Description |
|-----|------|-------------|
| `phase` | `String` | The `PumpStationPausePhase.name` at which the entry was drained |
| `persistent` | `Boolean` | `true` if the entry was a persistent overlay, `false` if one-shot |
| `injectionId` | `String` | UUID for tracing and audit |
| `timestamp` | `Long` | Epoch milliseconds at drain time |

This envelope is namespaced under `"steering"` and merges with any existing `MultimodalContent.metadata` keys without overwriting them. Downstream features (summarization exclusion, audit trails, debugging overlays) can inspect this envelope to distinguish steered entries from regular user-role history.

### How It Works

1. **Producer side** (`steer` / `steerPersistent` / `clearSteering` / DSL `steeringPolicy` block): writes to `PumpStationSteeringService`, a thread-safe store using `Mutex` + `Channel` + `ConcurrentHashMap`.
2. **Consumer side** (harness loop at each phase boundary): calls the boundary drain, which:
   - Combines persistent overlay (if set) + one-shot queue (FIFO)
   - Merges explicit-phase and `steerNow` entries by enqueue sequence
   - Stamps each entry with the canonical `metadata["steering"]` envelope
   - Returns a `List<MultimodalContent>` ready for `turnHistory.add()`
3. **Loop wiring**: `injectSteeringForPhase(phase)` wraps the drain + append, sitting at the right semantic boundary in `PumpStationLoop.kt` (see Phase Boundaries table above).

The loop is never halted, never signaled, never awaited. Concurrent `steer()` calls are safe under the service's `Mutex`.

### Interactive Target Routing and Next-Boundary Controls

Momentary `steer`, `steerNow`, `interrupt`, and `interruptNow` controls target
`PumpStationControlTargetMode.DeepestActive` by default. A blocking foreground
`PathObject` records its nested PumpStation while the path is executing, so a
root control follows the active path chain to the deepest station. Async and
`MultiPath` work is intentionally excluded from this implicit route. Use
`Local` independently for steering or interrupts when controls must remain at
the calling station:

```kotlin
station.setSteeringTargetMode(PumpStationControlTargetMode.Local)
station.setInterruptTargetMode(PumpStationControlTargetMode.Local)
```

`steerNow(...)` and `interruptNow(...)` enqueue phase-agnostic one-shot entries.
The loop consumes them atomically at the next phase boundary reached by the
resolved target; neither API samples the current phase or preempts an in-flight
provider request. `interruptNow` preserves normal snapshot rewind and
interrupt-overflow-to-steering behavior. Persistent steering overlays remain
owned by the station where they were configured.

### Event Publication and PumpStationSession

Every PumpStation event is published synchronously through one funnel. The
legacy `setEventObserver` callback, additive `addEventObserver` subscriptions,
and tracing each receive one publication; finalization does not replay an event
queue and no value-based event deduplication is performed. An additive
subscription is removed with its returned `AutoCloseable`.

`openSession(sessionId)` creates a UI/runtime facade with a monotonic update
sequence and an unlimited `updates` channel. It attaches to the root and the
active foreground child chain, and its `execute` call is serialized per
session. Controls and `abort()` bypass that execution mutex, allowing a UI to
steer or interrupt a blocked execution. Closing a session removes only its own
event and callback registrations and does not abort the station. Stream update
source attribution is a snapshot of the active route at callback time; streams
from simultaneous async/background branches are not source-exact.

Session callbacks are propagated through the recursive P2P removal contract,
including provider-specific callback fields and dynamically created nested
PumpStations. Callback removal is identity-based, so developer-owned event and
stream observers survive session teardown.

### Reference Locations

| Component | File |
|-----------|------|
| Model classes (one-shot, persistent, configuration) | `src/main/kotlin/Pipeline/PumpStationSteeringModels.kt` |
| Thread-safe service | `src/main/kotlin/Pipeline/PumpStationSteeringService.kt` |
| DSL block (`steeringPolicy { }`, `SteeringPolicyBuilder`) | `src/main/kotlin/Pipeline/PumpStationDsl.kt` |
| Runtime API + drain helper | `src/main/kotlin/Pipeline/PumpStation.kt` (lines ~807-920) |
| 11 chokepoint injections | `src/main/kotlin/Pipeline/PumpStationLoop.kt` (10 sites) + `src/main/kotlin/Pipeline/PumpStation.kt` (1 site) |
| Regression tests (27 tests across 3 classes) | `src/test/kotlin/Pipeline/PumpStationSteering{Service,Dsl,Runtime}Test.kt` |

### Example: Hybrid Persistent + One-Shot

```kotlin
pumpStation("hybrid-station") {
    path("search") { /* ... */ }

    steeringPolicy {
        // Persistent: budget reminder fires on every BeforeJudge
        persistentOverlay(PumpStationPausePhase.BeforeJudge, "Budget: $50. Track spend.")
    }
}

// At runtime, push a one-shot nudge for a specific turn
station.steer(PumpStationPausePhase.BeforeJudge) {
    text("User just asked about a refund — be empathetic.")
}

// At every BeforeJudge: the persistent overlay fires + the one-shot fires once
// At the next BeforeJudge: only the persistent overlay fires
```

## Interrupt: Hard Rewind-and-Restart

The interrupt feature is a sibling to steering with opposite semantics. Where steering **adds** content to the running turn, an interrupt **stops the active turn mid-flight, rewinds the harness state to the BeforeJudge of the current turn, and re-enters `runTurn` from the top** — the same turn slot, same `turnIndex`, but with the interrupt message injected into `turnHistory` and the in-flight turn's partial work discarded. This is the equivalent of a hard interrupt in other LLM harnesses (OpenAI Agents SDK, Claude Code).

Like steering, interrupts are thread-safe, fire at the same 11 `PumpStationPausePhase` boundaries, and never block the producer caller. Unlike steering, interrupts are inherently one-shot: there is no persistent overlay because a "persistent interrupt" is just steering under a different name.

### When To Use Interrupt vs Steering

| Concern | Use steering | Use interrupt |
|---------|--------------|---------------|
| "Add a hint to the next judge call" | ✓ | |
| "Add a one-shot reminder to the next dispatch" | ✓ | |
| "User pressed the stop button" | | ✓ |
| "A watchdog decided the path is looping — kill it and try a different strategy" | | ✓ |
| "Framework sent a new instruction that must be seen BEFORE the in-flight turn's path completes" | | ✓ |
| "Periodic nudge the agent should see on every turn" | ✓ (`steerPersistent`) | |

### Configuration Surface (DSL)

Seed the interrupt queue at construction time. Unlike steering, there is no persistent overlay — only an initial queue:

```kotlin
pumpStation("my-station") {
    path("search") { /* ... */ }

    interruptPolicy {
        // Seed the queue: the first entry fires as the first interrupt,
        // the rest are forwarded to the steering service or dropped (see
        // Combination Semantics below).
        initialQueue[PumpStationPausePhase.BeforeJudge] = listOf(
            MultimodalContent(text = "preloaded: switch to a cheaper model")
        )
    }
}
```

The `PumpStationInterruptPolicyBuilder` exposes the `initialQueue` map directly (function-call form also available: `initialQueue(phase, contents)`). Indexer form `initialQueue[BeforeJudge] = ...` is the idiomatic shape.

### Runtime API

Push a new interrupt at runtime without waiting for the loop:

```kotlin
// Standard: pass a MultimodalContent payload
station.interrupt(PumpStationPausePhase.BeforeJudge, MultimodalContent(
    text = "halt the in-flight turn and switch to a different path"
))

// Convenience overload: pass a plain string
station.interrupt(PumpStationPausePhase.AfterDispatch, "stop and pivot")

// Inspect the queue depth at any phase
val pending = station.interruptService.queueDepth(PumpStationPausePhase.BeforeJudge)
```

Both methods are `suspend` and may be called concurrently with the running loop from any thread or coroutine context. The interrupt is queued asynchronously; the caller does not block.

### Rewind Mechanics

When an interrupt fires at a phase boundary:

1. The harness throws `PumpStationInterruptException(content, snapshot)` carrying the interrupt message (with the canonical `metadata["interrupt"]` envelope) and the `PumpStationInterruptSnapshot` taken at the top of the current `runTurn` (`BeforeJudge`).
2. The catch handler in `runHarnessLoop` (around the `runTurn` invocation) restores the snapshot — `turnHistory` and the four `taskState` fields (`latestContent`, `lastPathResult`, `selectedPathName`, `originalInput`) — appends the interrupt message to `turnHistory` with the `metadata["interrupt"]` envelope, and `continue`s the `while` loop.
3. `taskState.turnIndex` is **not** advanced. The interrupted turn slot is re-attempted. The judge LLM sees the interrupt message plus the pre-turn history on re-entry.
4. The in-flight turn's partial work — judge LLM call output, dispatch output, path output, foreground agents — is discarded by the rewind.

For interrupts that arrive BEFORE `runTurn` is entered (during finalization or between turns), an outer-snapshot pattern in `runHarnessLoop` catches them at the outer loop's `BeforeJudge` poll.

### Phase Boundaries (11 chokepoints)

Interrupts are polled at every one of the 11 `PumpStationPausePhase` boundaries in the harness loop, paired with the existing steering drain call:

| Phase | Location | Purpose |
|-------|----------|---------|
| `BeforeJudge` | `runHarnessLoop` outer poll + `runTurn` start | Catch interrupts that arrive between turns or at the very start of a turn |
| `AfterJudge` | `runTurn` after `runJudgePhase()` | Cancel the in-flight turn after the judge returns |
| `BeforeDispatch` | `runTurn` before `runDispatchPhase()` | Cancel before dispatch picks a path |
| `AfterDispatch` | `runTurn` after `runDispatchPhase()` | Cancel after dispatch returns but before path execution |
| `BeforePathSafety` | `invokePath` before path safety check | Cancel before safety check |
| `BeforePathExecution` | `runTurn` before `invokePath()` | Cancel before the path runs |
| `AfterPathExecution` | `runTurn` after `invokePath()` | Cancel after the path completes (rejects the path's result) |
| `BeforeMemoryUpdate` | `runTurn` before memory update | Cancel before history is written |
| `BeforeCompaction` | `runTurn` before compaction | Cancel before compaction runs |
| `BeforeGoalValidation` | `runExitFlow` | Cancel before goal validation |
| `BeforeExit` | `runFinalizationPhase` | Cancel on the exit path before finalization completes |

The BeforeExit poll is special: the harness loop has already returned by the time finalization runs, so re-entry is not possible. The interrupt message is appended to `turnHistory` and finalization proceeds with the message in context.

### Combination Semantics

Multiple `interrupt()` calls queued for the same phase before the next poll:

1. The first entry becomes the active interrupt (the rewind target). The harness stops, rewinds, and re-enters with this entry in `turnHistory`.
2. Subsequent entries are forwarded to `steer()` for the same phase as one-shot steering instructions. They fire at the next phase boundary if the rewind re-enters the loop.
3. If the steering service is not configured for the phase (no one-shot channel and no persistent overlay), the overflow entries are silently dropped AND an `InterruptOverflowDropped` event is emitted with `droppedCount` and `firstDroppedText` for observability. Caller's contract: if guarantees are needed, also call `steer()` with the same content.

### Metadata Provenance

Every injected interrupt message carries a canonical `metadata["interrupt"]` envelope:

| Key | Type | Description |
|-----|------|-------------|
| `phase` | `String` | The `PumpStationPausePhase.name` at which the interrupt was drained |
| `wasRewound` | `Boolean` | `true` — the harness rewound and re-entered the turn on receipt |
| `injectionId` | `String` | UUID for tracing and audit |
| `timestamp` | `Long` | Epoch milliseconds at drain time |

This envelope is namespaced under `"interrupt"` and merges with any existing `MultimodalContent.metadata` keys without overwriting them. The `wasRewound` flag is the key differentiator from steering (which uses `metadata["steering"].persistent` instead).

### How It Works

1. **Producer side** (`interrupt` / `interruptNow` / DSL `interruptPolicy` block): writes to `PumpStationInterruptService`, a thread-safe store with explicit-phase and next-boundary queues.
2. **Consumer side** (harness loop at each phase boundary): calls `pumpStation.injectInterruptForPhase(phase, snapshot)`, which:
   - Drains eligible explicit-phase and next-boundary entries in enqueue order (or no-op if empty)
   - Forwards overflow entries to the steering service (or drops them with an `InterruptOverflowDropped` event)
   - Stamps the entry with the canonical `metadata["interrupt"]` envelope
   - Throws `PumpStationInterruptException(stamped, snapshot)`
3. **Catch handler** in `runHarnessLoop`: restores the snapshot (turnHistory + 4 taskState fields), appends the interrupt message to `turnHistory`, and `continue`s the `while` loop. `taskState.turnIndex` is not advanced.

The in-flight turn is aborted at the throw site. There is no graceful-shutdown path; the catch handler immediately rewinds.

### Reference Locations

| Component | File |
|-----------|------|
| Exception (`PumpStationInterruptException`) | `src/main/kotlin/Pipeline/PumpStationInterruptException.kt` |
| Snapshot (`PumpStationInterruptSnapshot`) | `src/main/kotlin/Pipeline/PumpStationInterruptSnapshot.kt` |
| Configuration (`PumpStationInterruptConfiguration`) | `src/main/kotlin/Pipeline/PumpStationSteeringModels.kt` (sibling to `PumpStationSteeringConfiguration`) |
| DSL block (`interruptPolicy { }`, `PumpStationInterruptPolicyBuilder`) | `src/main/kotlin/Pipeline/PumpStationDsl.kt` |
| Thread-safe service | `src/main/kotlin/Pipeline/PumpStationInterruptService.kt` |
| Runtime API + interrupt snapshot helpers | `src/main/kotlin/Pipeline/PumpStation.kt` (lines ~807-967) |
| 11 chokepoint poll calls + rewind catch | `src/main/kotlin/Pipeline/PumpStationLoop.kt` (10 sites inside `runTurn` / `runExitFlow` + 1 site in `runFinalizationPhase` + outer-snapshot catch in `runHarnessLoop`) |
| Regression tests (12 tests across 6 classes) | `src/test/kotlin/Pipeline/PumpStationInterrupt{Exception,Service,Snapshot,Api,Dsl,Integration}Test.kt` + `src/test/kotlin/Pipeline/PumpStationInjectInterruptTest.kt` |

### Example: User-Initiated Stop Button

```kotlin
pumpStation("interactive-station") {
    path("search") { /* ... */ }
    path("summarize") { /* ... */ }
}

// External UI / framework code — fire from any thread at any time:
fun onUserPressedStop() {
    val station = ... // get the running station reference
    runBlocking {
        station.interrupt(
            PumpStationPausePhase.BeforeJudge,
            "user pressed stop: drop the current path and report progress so far"
        )
    }
}

// Effect: the in-flight turn is discarded, the harness rewinds to the
// most recent BeforeJudge, the judge LLM sees the user-stop message in
// turnHistory, and the re-entered turn proceeds with that context.
```

### Example: Watchdog Cancelling a Looping Path

```kotlin
val watchdogJob = launch {
    while (isActive) {
        delay(60_000)  // 1-minute check
        if (station.taskState.latestContent?.text?.contains("retrying forever")) {
            station.interrupt(
                PumpStationPausePhase.BeforeJudge,
                "watchdog: path appears to be looping, switching strategy"
            )
            break
        }
    }
}
```

## Force Flags

Most PumpStation subsystems are dormant on any given turn: the health agent only fires on its interval or error ratio, the lorebook and summary agents only fire on their interval or on context pressure, compaction only fires past the fill threshold, and the harness agent slots only fire on their turn interval.

A **force flag** is a developer-triggered override of exactly that gate. The subsystem runs at the next point the harness would have evaluated it, then the force is consumed.

### API

```kotlin
station.force(PumpStationForceTarget.Compaction)         // arm a one-shot force
station.isForceArmed(PumpStationForceTarget.Compaction)  // inspect the registry
station.clearForces()                                    // disarm every target
station.clearForces(PumpStationForceTarget.Lorebook)     // disarm one target
```

`force` returns the station, so it chains.

The same request can ride on a `MultimodalContent` — useful when a path's execution function wants a subsystem it cannot reach directly:

```kotlin
path("summarize") {
    setExecutionFunction { content, station, _, _ ->
        // Set the flag on the object you return - that is the one the harness reads.
        MultimodalContent(text = "compaction requested").apply {
            force(PumpStationForceTarget.Compaction)
        }
    }
}
```

The content carrier is read in `PumpStation.invokePath`, right after the path result is produced and before `PathCompleted` is emitted. `forceTargets` is a constructor property, so `copy()` carries it - returning `content.copy(text = "...")` keeps the request.

### Targets

| Target | Gate it overrides | Fires |
|---|---|---|
| `Judge` | The `FlagTriggered` skip and the first-turn skip | Next turn — the judge phase runs before path execution |
| `HealthCheck` | `healthAgentTurnInterval`, `healthAgentErrorRatioThreshold` | Next turn — the health phase runs before path execution |
| `Lorebook` | `lorebookTurnInterval` (falling back to `backgroundTurnInterval`) and context pressure | Same turn — the phase runs after path execution |
| `Summary` | `summaryTurnInterval` (falling back to `backgroundTurnInterval`) and context pressure | Same turn — the phase runs after path execution |
| `Compaction` | The context fill-ratio threshold | Same turn — the phase runs after path execution |
| `ForegroundAgents` | `foregroundTurnInterval` | Same turn — the phase runs after path execution |
| `BackgroundAgents` | `backgroundTurnInterval` | Same turn — the phase runs after path execution |
| `SafePrune` | The history size threshold | Same turn — the phase runs after path execution |

A force armed before the run starts is always live for the first turn; the distinction above only matters for a force armed mid-turn, for example from a path's execution function.

### Semantics

| Property | Behavior |
|---|---|
| One-shot | The force fires at the next gate evaluation and then disarms. Repeated `force` calls queue: N arms produce N future firings. |
| Never conjures configuration | A force overrides a timing gate only. It never enables a subsystem that was never configured — the force is consumed and a `ForceSkipped` event is emitted instead. |
| Awaited when forced | A forced memory agent or async harness slot is awaited (bounded by `memoryUpdateTimeoutMs`) so the forced run is deterministic. Unforced background work stays fire-and-forget. |
| Station-scoped | The registry lives on the station, not in the serialized task state, so it survives `P2PInit` and is not part of a snapshot or resume. A nested station keeps its own registry. |
| Developer-only | Only developer code can arm a force. The LLM cannot — the content carrier is a developer channel, exactly like `interuptPipeline`. |

### Observability

An honoured force emits `ForceApplied`; a force whose subsystem is not configured emits `ForceSkipped`. Both are `PumpStationEvent`s and are mirrored into the trace funnel as the `PUMP_STATION_FORCE_APPLIED` / `PUMP_STATION_FORCE_SKIPPED` trace event types.

The event carries the consuming phase and a `source` string naming the exact site (`memory-update`, `health-check`, `background-agents`, and so on). A forced async harness slot reports `PumpStationPhase.BackgroundAgents` and a forced blocking slot reports `ForegroundAgents`, so the phase alone tells the two slot kinds apart.

### Declaring forces in the DSL

```kotlin
pumpStation("name") {
    forcePolicy {
        force(PumpStationForceTarget.Compaction)
    }
}
```

The `forcePolicy { }` block arms each declared target once at construction.

## Gateway System

A **gateway** is a named, LLM-driven gate that judges whether one step of the task has been completed. When the gate passes, the harness advances to the next **stage** and reconfigures itself — visible paths, agent roster, settings — for the work that comes next.

The gateway is the one part of the harness that sits outside the normal judge → dispatch → path cycle. It observes the work, and decides whether the next stage is allowed to start.

### Phase Position

The gateway phase runs **after path execution and before the foreground harness agents**:

```
health → judge → dispatch → path → GATEWAY → foreground agents → background agents → memory → compaction
```

A gateway judges the work that was *just* performed, so it has to run after the path. It runs before the harness agents so a verdict is available before the next agents fire, and so a stage advance can reconfigure the roster before those agents run.

The phase is a no-op when nothing was requested: the pending-request registry is drained, and an empty drain returns immediately.

### Triggers

There are exactly three typed ways to request an evaluation, and no fuzzy text matching anywhere.

| Trigger | API | Typical caller |
|---|---|---|
| Content flag | `content.requestGateway("todo-check")` | A path's execution function, a DITL hook |
| Direct signal | `station.signalGateway("todo-check")` | External code, a custom harness agent |
| Dispatch contract | `"gatewayRequest": "todo-check"` in the `PathRequest` JSON | The dispatch LLM |

The content carrier rides on `MultimodalContent.gatewayRequests`, which is `@Transient` — the request never crosses a serialization boundary, and `copy()` carries it forward. The dispatch contract field is advertised automatically, because the dispatch JSON example is generated from `examplePromptFor(PathRequest::class)`.

Requests are collected wherever content enters the loop — the turn's input, path results, judge results, memory-update results and compaction results. The registry is drained by the gateway phase, so each request produces at most one evaluation per turn.

The registry lives on the station, outside the serialized task state, so it survives `P2PInit` and is not part of a snapshot or resume. A nested station keeps its own registry — the same model as the force-flag registry.

### Verdict

The gateway agent answers with a `GatewayVerdict` JSON object:

```json
{
  "complete": false,
  "reason": "The unit test file exists but the test suite was not run.",
  "instruction": "Run the test suite and paste the result into the report."
}
```

Parsing is tolerant: typed JSON first, then the `passPipeline` / `terminatePipeline` flags, then fail closed (`complete = false`, `parseFailed = true`). See [Gateway Contract](../core-concepts/pumpstation-magic-contracts.md#gateway-contract-inbound-verdict) for the full contract.

The gateway agent must be a `Pipeline`: the contract is injected into its decision pipe, so a builder that returns any other `P2PInterface` is reported as a `GatewaySkipped` configuration error rather than run without a contract.

### When the Gate Fails

A "not complete" verdict does **not** end the turn. The harness injects the verdict's `instruction` into `turnHistory` as a `ConverseRole.harness` entry, leaves the stage locked, and lets the turn finish normally through safe-prune → foreground agents → background agents → memory update → compaction.

Ending the turn early would skip the memory update and compaction phases, starving the lorebook, summary and compaction managers on exactly the turns when the harness is struggling. The agent keeps its ability to dispatch and do the missing work; what it loses is access to the next stage's capabilities.

The ordering is enforced by the **stage lock**, not by blocking the loop. The harness never refuses to run a phase because a gate failed.

### Stages

A station may declare an ordered sequence of stages. Each stage names the gateway that gates it and carries the reconfiguration to apply when the stage becomes active.

```kotlin
gatewayStage("implementation") {
    gateway = "todo-check"
    setVisiblePaths("implement")
    enableHarnessAgent("reviewer")
}
```

Stage 0 is active from the start: its `onEnter` actions are applied when the harness initializes, and a `GatewayStageAdvanced` event with `fromStage = null` records the initial configuration in the trace.

A stage advances when its gate is met:

| `gateBlocking` | Behavior |
|---|---|
| `true` (default) | The stage advances only when the gating gateway returns `complete = true`. |
| `false` | The gate is advisory: it still evaluates and still emits a verdict, but the stage advances anyway. |

`gateBlocking = false` is the escape hatch for a gate that cannot be satisfied or would otherwise deadlock the harness.

When the stage advances, the new stage's `onEnter` actions run in list order on the foreground harness loop. A failing action is recorded and skipped; the remaining actions still run.

### Reconfiguration Actions

| Action | Effect |
|---|---|
| `RevealPath(name)` | Moves a reserve path into the visible path list, bypassing its `revealWhen` predicate. |
| `HidePath(name)` | Hides a path: a visible path moves back into the reserve list; a reserve path revealed by its `revealWhen` predicate has the predicate neutralised and the sticky reveal flag cleared, so it leaves the visible set. |
| `SetVisiblePaths(names...)` | Replaces the entire visible path set with exactly these names. |
| `HideSuperPathMember(superPath, member, reason?)` | Hides a contained path inside a `SuperPath` without changing the dispatch menu. |
| `ShowSuperPathMember(superPath, member)` | Restores a hidden contained path inside a `SuperPath`. |
| `SetSuperPathVisibleMembers(superPath, members..., hiddenReason?)` | Replaces the visible contained path set inside a `SuperPath`. |
| `SetHarnessAgentEnabled(name, enabled)` | Enables or disables one named harness agent slot. |
| `SetHarnessAgents(slots...)` | Replaces the entire harness agent roster. |
| `SetSetting(setting, value)` | Changes one station setting. |
| `Custom { station -> ... }` | Arbitrary developer-supplied reconfiguration. |

The settings a stage may change are `ForegroundTurnInterval`, `BackgroundTurnInterval`, `LorebookTurnInterval`, `SummaryTurnInterval`, `MaxConcurrentForegroundAgents`, `MaxConcurrentBackgroundAgents`, `CompactionThreshold`, `MaxTurnHistorySize` and `MaxTurns`. A value whose type does not match the target setting is **rejected, not coerced**: the action is recorded as failed and the setting is unchanged.

### Observability

| Event | Trace type | When |
|---|---|---|
| `GatewayEvaluated` | `PUMP_STATION_GATEWAY_EVALUATED` | A gateway produced a verdict. |
| `GatewayStageAdvanced` | `PUMP_STATION_GATEWAY_STAGE_ADVANCED` | The active stage changed. |
| `GatewaySkipped` | `PUMP_STATION_GATEWAY_SKIPPED` | A requested gateway could not be evaluated. |

The active stage index, the stage name and the consecutive-failure count live in `PumpStationTaskState` and are therefore snapshotted.

See [PumpStation Gateway](../core-concepts/pumpstation-gateway.md) for the full concept, including the end-to-end example.

## Tracing Support

PumpStation tracing is keyed by `taskState.runId` (e.g. `ps-1718371200000-1234`). Every `PumpStationEvent` is mirrored into the global `PipeTracer` when tracing is enabled. The trace funnel (`Pipeline/PumpStationHelpers.kt:75`) maps each sealed event subtype to a `PUMP_STATION_*` `TraceEventType`.

The visualizer reads the `phase` and `turnIndex` from the trace event metadata, so each event carries a consistent `turnIndex` regardless of where it was emitted. The original `PumpStationPhase` is preserved in `metadata["phase"]` even when the `TracePhase` is a more generic bucket.

`TraceVisualizer` (in `Debug/TraceVisualizer.kt`) renders per-turn input / output token counts on the harness timeline, paired with the `DispatchCompleted` and `PathCompleted` events that spent them. Use it to spot a runaway-token run (one path dominating the budget) without correlating `inputTokens` / `outputTokens` from individual events by hand.

Trace events emitted by PumpStation:

| `TraceEventType` | Emitted on | Metadata fields |
|------------------|------------|-----------------|
| `PUMP_STATION_STARTED` | `HarnessStarted` and `PreInitCompleted` | runId, turnIndex, phase |
| `PUMP_STATION_HARNESS_WARNING` | `HarnessWarning` | warningCode, mechanisms |
| `PUMP_STATION_COMPLETED` | `HarnessCompleted` | runId, turnIndex, exitReason, finalOutput |
| `PUMP_STATION_FAILED` | `HarnessFailed` | error, errorMessage, exitReason |
| `PUMP_STATION_SUSPENDED` | `HarnessSuspended` | pausedAt, reason |
| `PUMP_STATION_RESUMED` | `HarnessResumed` | runId, turnIndex, phase |
| `PUMP_STATION_HEALTH_CHECK_STARTED` | `HealthCheckStarted` | runId, turnIndex |
| `PUMP_STATION_HEALTH_CHECK_COMPLETED` | `HealthCheckCompleted` | status, warnings, terminateHarness |
| `PUMP_STATION_JUDGE_STARTED` | `JudgeStarted` | runId, turnIndex |
| `PUMP_STATION_JUDGE_SKIPPED` | `JudgeSkipped` | reason, judgeRunMode |
| `PUMP_STATION_JUDGE_COMPLETED` | `JudgeCompleted` | isComplete, shouldTerminate, contentPreview, token usage |
| `PUMP_STATION_DISPATCH_STARTED` | `DispatchStarted` | runId, turnIndex |
| `PUMP_STATION_DISPATCH_COMPLETED` | `DispatchCompleted` | selectedPathName, pathRequest, contentPreview, token usage |
| `PUMP_STATION_PATH_SELECTED` | `PathSelected` | pathName, riskLevel |
| `PUMP_STATION_PATH_SAFETY_STARTED` | `PathSafetyStarted` | pathName, riskLevel |
| `PUMP_STATION_PATH_SAFETY_COMPLETED` | `PathSafetyCompleted` | pathName, riskLevel, approved, reason |
| `PUMP_STATION_PATH_STARTED` | `PathStarted` | pathName, riskLevel |
| `PUMP_STATION_PATH_COMPLETED` | `PathCompleted` | pathName, riskLevel, contentPreview, token usage |
| `PUMP_STATION_PATH_FAILED` | `PathFailed` | pathName, riskLevel, error, errorMessage |
| `PUMP_STATION_PATH_HIDDEN` | `PathHidden` | pathName, reason |
| `PUMP_STATION_PATH_VALIDATION_COMPLETED` | `PathValidationCompleted` | pathName, approved, reason |
| `PUMP_STATION_INTERVENTION_STARTED` | `InterventionStarted` | pathName, trigger |
| `PUMP_STATION_INTERVENTION_COMPLETED` | `InterventionCompleted` | nudges, shouldContinue, contentPreview, token usage |
| `PUMP_STATION_GATEWAY_EVALUATED` | `GatewayEvaluated` | gatewayName, stageName, complete, reason, instruction, parseFailed |
| `PUMP_STATION_GATEWAY_STAGE_ADVANCED` | `GatewayStageAdvanced` | fromStage, toStage, applied, failed |
| `PUMP_STATION_GATEWAY_SKIPPED` | `GatewaySkipped` | gatewayName, reason |
| `PUMP_STATION_FOREGROUND_AGENT_COMPLETED` | `ForegroundAgentCompleted` | agentName, contentPreview, token usage |
| `PUMP_STATION_MEMORY_UPDATE_STARTED` | `MemoryUpdateStarted` | memoryMode |
| `PUMP_STATION_MEMORY_UPDATE_COMPLETED` | `MemoryUpdateCompleted` | memoryMode, compactionPercent, loreBookActive, summaryActive |
| `PUMP_STATION_MEMORY_WRITE_EVALUATED` | `MemoryWriteEvaluated` | kind, approved, updateCount, deletionCount, summaryLength, reason |
| `PUMP_STATION_STASH_CREATED` | `StashCreated` | stashId, sourcePath, reason, tokenEstimate |
| `PUMP_STATION_COMPACTION_STARTED` | `CompactionStarted` | strategy, memoryMode |
| `PUMP_STATION_COMPACTION_COMPLETED` | `CompactionCompleted` and `CompactionAttemptCompleted` | strategy, memoryMode, attempt, fanout, result |
| `PUMP_STATION_COMPACTION_INFLATED` | `CompactionInflated` | inputTokens, outputTokens, attempt, willRetry |
| `PUMP_STATION_COMPACTION_ROLLED_BACK` | `CompactionRolledBack` | backupGeneration, reason |
| `PUMP_STATION_COMPACTION_HANDED_OFF` | `CompactionHandedOffToTruncation` | contextWindowBefore, contextWindowAfter |
| `PUMP_STATION_GOAL_VALIDATION_STARTED` | `GoalValidationStarted` | runId, turnIndex |
| `PUMP_STATION_GOAL_VALIDATION_COMPLETED` | `GoalValidationCompleted` | passed, reason |
| `PUMP_STATION_POST_GOAL_COMPLETED` | `PostGoalCompleted` | passed, reason, transformedContent |
| `PUMP_STATION_RESERVE_PATH_REVEALED` | `ReservePathRevealed` | pathName, reservePathNames |
| `PUMP_STATION_LOOP_GUARD_TRIPPED` | `LoopGuardTripped` | guard, pathName, detail |
| `PUMP_STATION_CONTEXT_BLOWOUT_DETECTED` | `ContextBlowoutDetected` | fillRatio, threshold, afterPhase |
| `PUMP_STATION_BACKGROUND_AGENT_QUEUED` | `BackgroundAgentQueued` | agentName |
| `PUMP_STATION_ASYNC_TURN_APPENDED` | `AsyncTurnAppended` | source, pathName, agentName, seq, contentPreview |
| `PUMP_STATION_NESTED_P2P_COMPLETED` | `NestedP2PCompleted` | pathName, agentName, contentPreview, token usage |
| `PUMP_STATION_FORCE_APPLIED` | `ForceApplied` | target, source |
| `PUMP_STATION_FORCE_SKIPPED` | `ForceSkipped` | target, reason |

Enable tracing:

```kotlin
val station = pumpStation("name") {
    // ...
    tracing {
        enabled()
        outputFormat(TraceFormat.HTML)
        // Defaults to TPipeConfig.getTraceDir(), scoped by configDir and instanceID.
        autoExport(enabled = true)
    }
}
```

Or programmatically: `station.enableTracing(TraceConfig(enabled = true))`. `getTraceReport(format)` returns the rendered trace as a string; `getTraceId()` returns the run ID.


## Kill Switch Integration

`PumpStation` carries a `KillSwitch` (`Pipeline/PumpStation.kt:677`) that propagates to every `PathObject` in `pathList` and `reservePaths`. The harness checks the kill switch at every phase boundary via `recordAndCheckKillSwitch(agent)` (after judge, dispatch, and path execution).

The kill switch enforces `inputTokenLimit` and `outputTokenLimit`. When tripped, the default `KillSwitch.onTripped` callback throws `KillSwitchException`. The harness loop catches the exception at the `runHarnessLoop` boundary and sets `taskState.lastError = KillSwitchTripped` / `exitReason = KillSwitchTripped` before `runFinalizationPhase` emits a `HarnessFailed` event.

Each `PathObject` also has its own kill switch slot, populated by the station's `addPath` and `killSwitch` setter. Per-path limits are checked independently against the path's own token usage.

`KillSwitch` is documented in full in **[KillSwitch - Token Limit Enforcement](../core-concepts/killswitch.md)**. The propagation pattern in PumpStation mirrors the one used by `Manifold`, `Splitter`, `Junction`, `Connector`, `MultiConnector`, and `DistributionGrid`.


## P2P Integration

`PumpStation : P2PInterface` (`Pipeline/PumpStation.kt:667`). The station exposes its child agents and context through the P2P surface:

```kotlin
override fun getContextWindowFromInterface(): ContextWindow? = contextWindow
override fun getMiniBankFromInterface(): MiniBank? = miniBank
override fun getPaths(): String = serialize(getVisiblePathDescriptorsInternal(), false)
```

`executeP2PRequest(request: P2PRequest): P2PResponse?` delegates to `executeLocal(content)` and emits a `NestedP2PCompleted` event annotated with the parent path name. This lets a path issue a nested P2P call (e.g. dispatching to a child agent) and have the visualizer render the nested call as a sub-entry under the parent path's content panel.

`setParentInterface(parent: P2PInterface)` and `getParentP2PInterface(): P2PInterface?` track the parent container when a pump station is nested inside another. The `PathObject.setParentInterface(this)` call is made automatically at path execution time so nested calls are tagged with the station as their parent.

**P2P Concurrency:** PumpStation is stateful — turn index, history, and task state are mutable during a run. When exposed via P2P, register with `P2PConcurrencyMode.ISOLATED` so each inbound request gets a fresh clone. See [P2P Registry and Routing](../advanced-concepts/p2p/p2p-registry-and-routing.md#concurrency-modes) for details.


## Common Startup Failures

### `dispatchAgent must be a Pipeline`

```
PumpStation.init() failed: dispatchAgent must be a Pipeline.
Agents requiring PathRequest schema output must use Pipeline.
```

Cause: `dispatchAgent` is null or not a `Pipeline`.

Fix: assign a `Pipeline` to `dispatchAgent` (or `pumpStationBuilder.dispatchAgent`).

### `PathObject.init() failed: pathName is required`

Cause: a `PathObject` was added without a `pathName`.

Fix: set `pathName` on every `PathObject` before adding to the station.

### `PathObject.init() failed for path 'X': no execution mechanism configured`

Cause: the path has none of `executionFunction`, `internalAgent`, `agentBuilderFunction`, or a bound PCP function.

Fix: wire at least one execution mechanism on the path.

### `MaxTurnsExceeded`

The loop hit `maxTurns` (default 50) before any of the legitimate exit signals fired. Inspect `taskState.lastError` and `taskState.exitReason` to confirm. Common causes:

- Judge never says `isComplete: true` (in `Always` mode) or `requestJudgeNextTurn` is never set (in `FlagTriggered` mode)
- No path returns `passPipeline = true`
- No `terminatePipeline` either
- A `HarnessWarning` with `code = NoExitSignalConfigured` was emitted at startup if none of the above are configured

Fix: increase `maxTurns` conservatively (or set `maxTurns = 0` / `<= 0` to disable the turn cap for long-running generalist agents, paired with a `KillSwitch`), wire an exit signal, or supply a goal agent if you want the loop to keep verifying until the goal accepts.

### `KillSwitchTripped`

Token usage exceeded the configured input or output cap. The loop boundary catches the `KillSwitchException` and transitions to failure. Increase the cap on the `KillSwitch` (e.g. `KillSwitch(inputTokenLimit = 100_000, outputTokenLimit = 20_000)`) or optimize the agents to use fewer tokens.

### `CompactionInflated`

The summary agent returned a summary whose estimated token count exceeded the input. The orchestrator restored the most recent `CompactionBackup` and retried with a smaller scope until the retry budget was exhausted. The harness then handed off to the truncation path. Increase `maxCompactionAttempts` (default 2) or switch to `Truncation` mode for cost-controlled runs.

### `ContextBlowoutDetected`

The context-window fill ratio exceeded `blowoutThreshold` (default 0.9) at a phase boundary. The harness's recovery policy kicks in (up to `maxBlowoutRecoveries` attempts); after that the run halts.

### Dispatch agent emits invalid JSON for `PathRequest`

By default, the harness attempts up to `maxDispatchRepairAttempts` (default 1) repair round. After the budget is exhausted, the turn continues without a path call. To halt on parse failure, set `stopHarnessOnInvalidPathRequest = true` (or `failurePolicy.stopHarnessOnInvalidPathRequest = true`).

### Path-safety agent rejects a path

The path was not called. The original input flows through as the turn's result so the loop can continue. Inspect `PathSafetyCompleted.approved` and `PathSafetyCompleted.reason` in the trace (or in the `PUMP_STATION_PATH_SAFETY_COMPLETED` event metadata). The reason string also rides into the rejection notice that the dispatch agent sees on the next turn, written to `turnHistory`.

### Path timed out

`java.net.SocketTimeoutException` and transport-level timeouts are classified as `PumpStationError.PathTimeout`. The `PathFailed` event carries `error = PathTimeout`. The harness treats it like any other path failure from a loop-guard / intervention perspective. The distinction is useful for DITL hooks that want to react differently to network stalls.


## Best Practices

- **Start with `PumpStationDefaults.withOpenRouter(config) { ... }`** from `TPipe-Defaults` for a pre-wired station. Override slots only when you need custom behavior.
- **Wire at least one exit signal** before running. Judge with default prompt, or a path that returns `passPipeline = true`, or `FlagTriggered` mode with a path-bound `requestJudgeNextTurn()`.
- **Set `maxTurns` conservatively in `FlagTriggered` mode.** The judge's absence means a runaway dispatch agent can loop forever otherwise; if you configure `maxTurns = 0` (unlimited) for a generalist agent, always pair it with a `KillSwitch` and a reliable exit signal.
- **Use a `goalAgent` for Ralph-loop semantics.** The goal agent forces a re-loop with critique if the work isn't acceptable, up to `maxGoalFailAttempts`.
- **Use reserve paths for expensive capabilities.** Hide them from the dispatch prompt until needed; their `revealWhen` predicate gates visibility.
- **Bind functions as PCP tools** rather than writing full `setExecutionFunction` closures. The dispatch agent gets typed parameter schema and the path stays lightweight.
- **Set a `KillSwitch` with a non-zero token cap** on every station. The default `recommendedKillSwitchConfig()` (50K input / 10K output) is a safe starting point.
- **Configure tracing during development.** The visualizer's turn-centric layout is the fastest way to understand what the harness is doing.
- **Use `saveSnapshot()` / `restoreSnapshot()` for rollback** at high-risk boundaries (e.g. before a destructive path call).
- **Don't share a single `PumpStation` instance across concurrent `executeLocal` calls.** Build a fresh station per concurrent run.
- **Tune compaction strategy per workload.** `Whole` is the cheapest when history fits; `Chunked` is the only option when history has blown past the agent's context window.
- **Test the magic contracts.** The judge, dispatch, and path-safety agents have structured JSON outputs. Validate them in your test suite — `parseJudgeVerdict`, `parseDispatchOutput`, and `parsePathSafetyVerdict` are accessible for direct invocation.
- **Read the dispatch rationale.** To see why a station picked a path on a given turn, inspect `DispatchCompleted.pathRequest.pathSelectionRationale` in the trace. Leave `requirePathSelectionRationale = true` (the default) in production; flip it off only when running with a downstream model that has not been instructed to emit the field.


## Cross-References

- **[PumpStation Magic Contracts](../core-concepts/pumpstation-magic-contracts.md)** — Field-level JSON schemas and parser locations
- **[PumpStation API Reference](../api/pumpstation.md)** — Public properties, methods, and setters
- **[PumpStation Models API](../api/pumpstation-models.md)** — Enums, sealed events, data classes
- **[Container Overview](container-overview.md)** — Comparison with Manifold, Junction, DistributionGrid, Splitter
- **[Manifold](manifold.md)** — State-machine alternative
- **[DistributionGrid](distributiongrid.md)** — Distributed harness alternative
- **[Junction](junction.md)** — Discussion and workflow harness alternative
- **[Cross-Cutting Topics](cross-cutting-topics.md)** — Tracing events, KillSwitch propagation, P2P integration patterns
- **[KillSwitch](../core-concepts/killswitch.md)** — Token limit enforcement
- **[Developer-in-the-Loop Functions](../core-concepts/developer-in-the-loop.md)** — Hook system overview
- **[Tracing and Debugging](../core-concepts/tracing-and-debugging.md)** — Global tracing system
- **[P2P Interface](../api/p2p-interface.md)** — P2P contract for TPipe containers
- **[Pipe Context Protocol](../advanced-concepts/pipe-context-protocol.md)** — PCP for bound functions on paths
- **[TPipe-Defaults Package](../api/tpipe-defaults-package.md)** — `PumpStationDefaults` factory reference

---
