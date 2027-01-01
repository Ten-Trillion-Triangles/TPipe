
## Path Execution Contract

A path's `setExecutionFunction` (or its internal agent or bound PCP function) returns a `MultimodalContent`. There is **no required JSON shape** on the path's output.

The harness reads the result's flags and metadata:

- `passPipeline = true` → enter goal validation (or exit with `PassSignal` if no goal agent is configured)
- `terminatePipeline = true` → halt with `TerminateSignal` directly. **No goal gate.**
- `interuptPipeline = true` → interrupt the current turn; the path's result flows through but the loop continues
- otherwise → result is appended to `turnHistory` and the loop continues

The result's `text` and `metadata` are surfaced in the `PathCompleted` event for the visualizer. The full `MultimodalContent` is stored in `taskState.lastPathResult` and is the value returned to the caller from `executeLocal` (via `runFinalizationPhase`).


## Goal Contract

The goal agent validates work done when the judge says the task is complete or a path returns `passPipeline = true`.

### Default Prompt

`DEFAULT_GOAL_PROMPT` in `Pipeline/PumpStationDefaults.kt`:

```
You are the goal validator in an agentic harness. Your job is to perform a deep verification
that the work done by the harness actually satisfies the original task.

The original task is: {entryUserPrompt}
The configured goal history is provided (curated history by default; the full retained
event log when goalHistorySource is PumpStationGoalHistorySource.Full).
The judge's verdict is also provided.

If the work is acceptable, do nothing special — the loop will exit.
If the work is NOT acceptable, return content with:
  - terminatePipeline = true  (this will resume the loop with your feedback)
  - text = your critique (this will be appended to conversation history)
```

### Required Output

No JSON. The goal agent returns prose `MultimodalContent`. The harness reads `terminatePipeline`:

- `terminatePipeline = false` (default) → goal passed → exit with `JudgeComplete`
- `terminatePipeline = true` → goal failed → append the result to `turnHistory`, increment `goalFailCount`, continue the loop

The goal content is built by `buildGoalContent` (`Pipeline/PumpStationHelpers.kt`), which selects curated `turnHistory` by default or retained `rawTurnHistory` when `goalHistorySource` is `PumpStationGoalHistorySource.Full`. It adds `metadata.judgeVerdict = "isComplete=true"` plus `metadata.rawHistorySize`.

### Failure Path

If `taskState.goalFailCount > maxGoalFailAttempts` (default 3), the harness halts with `PumpStationExitReason.GoalValidationFailed`.


## Path-Safety Contract

The path-safety agent gates path calls for `PathRiskLevel.Medium` and `PathRiskLevel.High`.

### Default Prompt

`DEFAULT_PATH_SAFETY_PROMPT` in `Pipeline/PumpStationDefaults.kt`:

```
You are the path-safety gate in an agentic harness. Your job is to decide whether
the selected path is safe to execute.

{entryUserPrompt}

The path's name, description, schema, and risk level are provided in the
conversation history below. Use this information to assess the path's risk.

Respond with JSON matching this schema:
{
  "safe": boolean,
  "reason": string
}

safe: true if the path is safe to execute, false if it should be rejected.
reason: brief explanation of your decision.

You may also set these MultimodalContent flags on your response to drive the
harness directly (these always take precedence over the JSON contract):
  - terminatePipeline = true   (reject the path)
  - passPipeline = true        (approve the path)
```

### Required JSON

```json
{
  "safe": false,
  "reason": "Path would write to filesystem without sandboxing."
}
```

### Data Class (Implicit)

The path-safety contract does not have a dedicated data class — the parser extracts the `Boolean` directly.

### Parser

`parsePathSafetyVerdict` lives at `Pipeline/PumpStationHelpers.kt:558`:

```kotlin
internal fun parsePathSafetyVerdict(text: String): Boolean? {
    if (text.isBlank()) return null
    val trimmed = text.trim()
    return try {
        val element = Json.parseToJsonElement(trimmed)
        val obj = element as? JsonObject ?: return null
        val safeField = obj["safe"] ?: return null
        val safePrim = safeField as? JsonPrimitive ?: return null
        if (safePrim.isString) return null
        safePrim.booleanOrNull
    } catch (e: Exception) {
        null
    }
}
```

The parser is **strict** on the `safe` field:

- Must be a JSON boolean literal (`true` or `false`)
- Strings like `"true"` or `"false"`, numbers, and `null` are rejected → caller falls back to flag check
- Missing `safe` returns `null`
- Non-JSON text returns `null`

The text is trimmed but otherwise parsed as-is. No markdown fence stripping is performed.

### Flag-Based Fallback

When the parser returns `null` (or `pathSafetyJsonContractEnabled` is `false`), the harness falls back to:

- `terminatePipeline = true` → reject the path, return original input unchanged
- `passPipeline = true` → approve the path, run it
- neither set → reject (defensive default)

When a path is rejected, no `PathStarted` / `PathCompleted` event is emitted. The original input flows through as the turn's result. The rejection reason (the JSON `reason` field if the JSON contract is in force, or "path rejected by safety" otherwise) is appended to `turnHistory`, where the dispatch agent on the next turn can read it.

The parser (`Pipeline/PumpStationHelpers.kt`) extracts the `reason` alongside `safe`. `PumpStation.kt` rewrites the rejection notice via `buildLlmErrorMessage` to include the path name, the rejection source, and the reason text. The reason also rides into `PathSafetyCompleted.reason` and into the `PUMP_STATION_PATH_SAFETY_COMPLETED` trace event metadata.

### Disabling the JSON Contract

Set `setPathSafetyJsonContractEnabled(false)` (or `pathSafetyJsonContractEnabled = false` in the DSL). With the contract disabled, the harness relies entirely on the flag check.

### Alternative: `pathSafetyFunction`

Instead of an agent, you can bind a pure function:

```kotlin
station.setPathSafetyFunction { path, schema, station ->
    path.pathName != "dangerous-shell"  // approve everything except one path
}
```

The function takes priority over the agent when set.


## Health Contract

The health agent fires before the judge when forced, when the configured turn interval or rolling error ratio is exceeded, when opt-in `pathLoopDetection` detects an active path-call loop, or when `healthTriggerFunction` returns a non-null trigger reason. It is proactive (not reactive like the intervention agent).

### Default Prompt

`DEFAULT_HEALTH_PROMPT` in `Pipeline/PumpStationDefaults.kt`:

```
You are the health monitor in an agentic harness. Your job is to assess the
harness's current health and report any issues.

{entryUserPrompt}

The harness's current state, recent event log, and token usage are provided
in the conversation history below.

Respond with a HealthReport JSON object containing:
  - status: "healthy" | "degraded" | "unhealthy"
  - issues: list of detected issues (empty if healthy)
  - recommendations: list of suggested fixes (empty if healthy)
```

### Required JSON (HealthReport Envelope)

```json
{
  "status": "Healthy",
  "warnings": ["Lorebook has not been updated in 5 turns"],
  "suggestions": ["Consider lowering backgroundTurnInterval"],
  "metrics": {"contextFillRatio": 0.62, "errorRatio": 0.05},
  "suggestedNextPath": null,
  "terminateHarness": false
}
```

`status` accepts any case-insensitive form of `"healthy"`, `"degraded"`, `"unhealthy"`, or `"unknown"`. The parser normalizes via the `HealthStatus` enum.

### Data Classes

`HealthContext`, `PathLoopSignal`, and `HealthReport` live in `Pipeline/PumpStationModels.kt`:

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

`HealthStatus` is the enum in `Pipeline/PumpStationModels.kt:145`:

```kotlin
enum class HealthStatus {
    Healthy,
    Degraded,
    Critical,
    Unknown
}
```

### Parsers

`buildHealthContext` (`Pipeline/PumpStationHelpers.kt:530`) serializes the harness's current state into the `HealthContext` JSON for the agent to consume. `parseHealthReport(content)` (`Pipeline/PumpStationHelpers.kt:1554`) is a thin wrapper around `deserialize<HealthReport>(content.text)`. On any exception or null result, it returns `HealthReport()` (all defaults, `Unknown`).

### Resulting Harness Behavior

- `terminateHarness: true` → set `taskState.latestContent.terminatePipeline = true` and `pendingHealthTermination = true`, which halts the loop at the health-phase boundary (unless overridden by `postHealthCheckFunction`)
- otherwise → continue normally (hosts commonly use `postHealthCheckFunction` to enqueue append-only `BeforeDispatch` steering advisories via `steeringService.enqueueOneShot(...)`)

The health agent runs based on `healthAgentTurnInterval` (turns since last check), `healthAgentErrorRatioThreshold` (rolling 10-call error ratio), `pathLoopDetectionConfig` (identical calls, repeating cycles, output stagnation, or soft outer-path streaks, attaching `HealthContext.detectedLoop`), or `healthTriggerFunction`. Concurrency mode (`Blocking` or `Async`) determines whether the judge waits for the health verdict; forced checks and loop-triggered checks with `blockOnLoopTrigger = true` always run synchronously. When `pathLoopDetectionConfig.action == PathLoopAction.SteerDirectly`, detected loops enqueue an append-only `BeforeDispatch` steering hint even if no `healthAgent` is configured.


## Lorebook Contract

The lorebook agent updates `contextWindow.loreBookKeys` with new entries, updates, and removals based on recent turns.

### Default Prompt

`DEFAULT_LOREBOOK_PROMPT` in `Pipeline/PumpStationDefaults.kt`:

```
You are the lorebook curator in an agentic harness. Your job is to manage
the lorebook entries that should be active for the current task.

{entryUserPrompt}

The current lorebook, the harness's recent context, and the path being
processed are provided in the conversation history below.

Respond with a LorebookAgentOutput JSON object containing:
  - entriesToAdd: list of new lorebook entries to add
  - entriesToUpdate: list of existing lorebook entries to update (matched by id)
  - entriesToRemove: list of lorebook entry ids to remove
```

### Required JSON (LorebookAgentOutput Envelope)

```json
{
  "compactedThroughTurn": 7,
  "updates": [
    {
      "key": "algorithm-name",
      "value": "Raft consensus algorithm details...",
      "weight": 80,
      "linkedKeys": ["distributed-systems"],
      "aliasKeys": ["raft"],
      "requiredKeys": [],
      "operation": "Merge"
    }
  ],
  "deletions": ["obsolete-key-1", "obsolete-key-2"]
}
```

`compactedThroughTurn` is the cursor advance — entries up to and including this turn are considered folded into the lorebook.

### Data Classes

`LorebookAgentInput`, `LorebookAgentOutput`, `LorebookUpdate`, and `LorebookOperation` are in `Pipeline/LorebookAgentModels.kt`. The envelope is constructed in `buildLorebookAgentInput` (`Pipeline/PumpStationLoop.kt:1372`):

```kotlin
@Serializable
data class LorebookAgentInput(
    val turnsSinceLastUpdate: List<ConverseData>,
    val lastLorebookUpdateTurnIndex: Int,
    val currentLorebook: List<LoreBook>,
    val taskContext: LorebookTaskContext,
    val harnessGeneration: Long
)

@Serializable
data class LorebookAgentOutput(
    val compactedThroughTurn: Int,
    val updates: List<LorebookUpdate>,
    val deletions: List<String>
)
```

`LorebookUpdate` carries `key`, `value`, `weight`, `linkedKeys`, `aliasKeys`, `requiredKeys`, and an `operation` (either `LorebookOperation.Merge` or `LorebookOperation.Replace`).

### Parsers and Application

The harness tries the typed envelope first (`applyTypedLorebookUpdates` at `Pipeline/PumpStationLoop.kt:1416`). If that fails, it falls back to the legacy free-form JSON path (`applyLorebookUpdates` at `Pipeline/PumpStationLoop.kt:1479`) which accepts `LoreBook` objects or arrays thereof.

### Pre-Memory Gate

Both lorebook paths present their proposed write to the developer's `preMemoryFunction` DITL hook before anything lands:

```kotlin
(suspend (proposal: MemoryWriteProposal, harness: PumpStation) -> MemoryWriteProposal?)?
```

The proposal arrives as `MemoryWriteProposal.Lorebook` (a `@Serializable sealed interface` in `Pipeline/PumpStationMemoryModels.kt`). The hook returns the write to apply — possibly modified — or `null` to reject it. Returning a proposal of the wrong subtype is treated as a rejection.

| Path | `legacy` flag | Cursor behavior on approval |
|------|---------------|------------------------------|
| Typed envelope | `false` | The cursor advances to `compactedThroughTurn` |
| Legacy free-form JSON | `true` | The cursor does **not** advance |

A **rejected** lorebook write does not land and does not advance the cursor, so the turns the agent was folding in are re-offered on the next memory update. A hook that throws is treated as a rejection (fail-closed); the exception message is carried on the emitted `MemoryWriteEvaluated` event's `reason` field.

The typed path's staleness check runs *before* the hook — an output whose `compactedThroughTurn` is not strictly greater than the current cursor is discarded as a no-op and never reaches the hook.

The hook fires inside the background memory-update job, under `lorebookMutex`, on the station-scoped `asyncScope` — not on the foreground harness loop.

### Cursor Pre-Emption

The lorebook agent runs under `lorebookMutex` to keep updates chronological. The cursor (`LorebookCursor.lastUpdatedTurnIndex`) is advanced on success. Outputs whose `compactedThroughTurn` is not strictly greater than the current cursor are discarded silently — concurrent updates that have already covered the work are dropped without re-running the LLM.

```kotlin
@Serializable
data class LorebookCursor(
    val lastUpdatedTurnIndex: Int = -1,
    val lastUpdateTimestamp: Long = 0L,
    val lastUpdateGeneration: Long = 0L
)
```


## Summary Contract

The summary agent produces the `turnSummary` string injected at the top of judge and dispatch user messages on subsequent turns.

### Required Output

No JSON. The summary agent returns prose `MultimodalContent`. The harness replaces `turnSummary` wholesale with the result's `text`.

### Parser and Application

`updateSummary` lives at `Pipeline/PumpStationLoop.kt:1504`:

```kotlin
internal suspend fun PumpStation.updateSummary() {
    if (summaryAgentInternal == null) return
    summaryMutex.withLock {
        val content = taskState.latestContent ?: MultimodalContent()
        val summaryResult = summaryAgentInternal!!.executeLocal(content)
        val flags = checkMultimodalFlags(summaryResult, "Summary")
        if (flags.shouldHalt) {
            taskState.lastError = PumpStationError.P2PRequestInvalid
            return
        }
        if (flags.shouldPass) return
        val proposal = MemoryWriteProposal.Summary(
            runId = taskState.runId,
            turnIndex = taskState.turnIndex,
            text = summaryResult.text
        )
        val approved = evaluateMemoryWrite(proposal)
        if (approved == null) return
        if (approved !is MemoryWriteProposal.Summary) {
            emitMemoryWriteEvaluated(proposal, approved = false, reason = "proposal type mismatch")
            return
        }
        turnSummary = approved.text
    }
}
```

The summary agent runs under `summaryMutex` for chronological ordering. If the agent signals `terminatePipeline = true`, the harness records `lastError = P2PRequestInvalid` and skips the update. If the agent signals `passPipeline = true`, the harness skips the update without error.

### Pre-Memory Gate

The proposed summary is presented to the developer's `preMemoryFunction` DITL hook before it lands, as `MemoryWriteProposal.Summary`:

```kotlin
(suspend (proposal: MemoryWriteProposal, harness: PumpStation) -> MemoryWriteProposal?)?
```

The hook returns the summary to apply — possibly a rewritten `text` — or `null` to reject it. A rejected summary leaves the previous `turnSummary` in place. A hook that throws is treated as a rejection (fail-closed). The hook fires inside the background memory-update job, under `summaryMutex`, on the station-scoped `asyncScope` — not on the foreground harness loop.


## Path Descriptor Contract (Inbound)

The dispatch agent does **not** produce the path descriptor — it consumes one. The harness builds a `PathDescriptionList` from the registered paths and serializes it into the dispatch agent's system prompt.

### Data Class

`PathDescriptionList` lives in `Pipeline/PumpStation.kt:189`:

```kotlin
@Serializable
data class PathDescriptionList(
    var paths: MutableList<PathDescriptionData> = mutableListOf()
)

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

### How the Dispatch Pipe Sees It

`PumpStation.getPaths(): String` returns `serialize(getVisiblePathDescriptorsInternal(), false)`. The dispatch pipe's `enableHarnessMode()` flag auto-injects this serialized descriptor list into the pipe's system prompt. The dispatch agent emits a `PathRequest` referencing one of the names in this list.

### Reserve Path Filtering

`getVisiblePathDescriptorsInternal` (`Pipeline/PumpStation.kt:1739`) builds the visible list each turn:

1. All paths in `pathList` are included
2. Reserve paths in `reservePaths` are filtered through `revealWhen` predicate; revealed paths are included, hidden ones are not
3. Once a reserve path is revealed, it stays visible (sticky)

The list is rebuilt per turn so changes to `taskState`, `pathCallCounts`, and `externalContext` are reflected immediately.

### Dispatch Hint

`PathObject.dispatchHint: String` is a soft advisory injected as `"Hint: <text>"` into the path's description when surfaced to the dispatch agent. It does not affect execution — only the LLM-facing description. Useful for nudging the model toward a path when the situation is ambiguous.


## Gateway Contract (Inbound Verdict)

The gateway's output contract. A gateway agent answers a single question — "is this step done?" — with a typed verdict. The harness parses it, injects the instruction on failure, and uses it to gate a stage advance.

### Default Prompt

`DEFAULT_GATEWAY_PROMPT` lives in `Pipeline/PumpStationDefaults.kt`. It is always present: it carries the verdict shape the harness parses.

```text
You are the gateway in an agentic harness. Your job is to decide whether one
specific step of the task has been completed. You judge only the step you were
given; you do not carry out the work yourself and you do not decide that the
whole task is done.

The criteria for the step are supplied with this prompt. The conversation
history shows the work that has been carried out so far.

Respond with a GatewayVerdict JSON object containing:
  - complete: boolean
  - reason: string
  - instruction: string

complete: true only when the step is verifiably finished according to the criteria.
reason: a brief explanation of the verdict.
instruction: when complete is false, what the agent must do next. When complete is
true, this may be empty.
```

A developer's saved criteria string is **appended** to this prompt under a `=== GATEWAY CRITERIA (<name>) ===` header. It is never substituted for the contract, so a gateway can never lose its output contract.

### Required JSON

```json
{
  "complete": false,
  "reason": "The unit test file exists but the test suite was not run.",
  "instruction": "Run the test suite and paste the result into the report."
}
```

| Field | Required | Meaning |
|---|---|---|
| `complete` | yes | `true` only when the step is verifiably finished against the criteria. |
| `reason` | no | A brief explanation of the verdict. Defaults to the empty string. |
| `instruction` | no | When `complete` is false, what the agent must do next. Defaults to the empty string. |

### Data Class

```kotlin
@kotlinx.serialization.Serializable
data class PumpStationGatewayVerdict(
    val complete: Boolean = false,
    val reason: String = "",
    val instruction: String = ""
)
```

### Parser

`parseGatewayVerdictDetailed` in `Pipeline/PumpStationGatewayLoop.kt` returns both the verdict and whether it was understood:

```kotlin
internal data class GatewayVerdictParse(
    val verdict: PumpStationGatewayVerdict,
    val parsed: Boolean
)
```

The parse is tolerant, in three steps:

1. **Typed JSON** — `deserialize<PumpStationGatewayVerdict>(content.text)`. The repository's deserialize helper repairs common AI JSON defects (see [Repair on Parse Failure](#repair-on-parse-failure)).
2. **Flag fallback** — if the typed contract cannot be read, the standard loop-control flags are consulted via `checkMultimodalFlags(content, "Gateway")`. `passPipeline` reads as "complete"; `terminatePipeline` reads as "not complete".
3. **Fail closed** — if neither works, the verdict is the default (`complete = false`) and `parsed` is `false`. The `GatewayEvaluated` event carries `parseFailed = true`.

### Resulting Harness Behavior

| Verdict | Effect |
|---|---|
| `complete = true` | The gating stage advances. The next stage's `onEnter` actions are applied. |
| `complete = false` | The verdict's `instruction` is appended to `turnHistory` as a `ConverseRole.harness` entry. The stage stays locked. The turn continues normally. |

A "not complete" verdict never ends the turn. The remaining phases — safe-prune, foreground agents, background agents, memory update and compaction — still run, so the memory and compaction managers are not starved on the turns where the gate failed.

### Where the Verdict Is Read

`runGatewayPhase` in `Pipeline/PumpStationGatewayLoop.kt`, between the safe-prune phase and the foreground-agents phase of `runTurn`. The phase drains the pending-request registry first, so each request produces at most one evaluation per turn.

See [PumpStation Gateway](pumpstation-gateway.md) for the full concept: the triggers, the stage model and the reconfiguration actions.


## Flag-Based Contracts (Outbound)

The universal control surface. The harness checks `MultimodalContent` flags on every agent result, regardless of whether the JSON contract is enabled.

### The Four Loop-Control Flags

| Flag                    | Effect                                                                                  |
|-------------------------|-----------------------------------------------------------------------------------------|
| `terminatePipeline: true` | Halt the harness immediately. No goal gate.                                          |
| `passPipeline: true`      | Pass-through: enter goal validation (or exit with `PassSignal` if no goal agent).     |
| `interuptPipeline: true`  | Interrupt the current turn; result flows through but the loop continues.              |
| `nothing set`             | Normal — result is appended to history and the loop continues.                         |

### Where Flags Are Read

`checkMultimodalFlags(content, source): FlagCheckResult` in `Pipeline/PumpStationHelpers.kt:459`:

```kotlin
internal fun checkMultimodalFlags(content: MultimodalContent, source: String): FlagCheckResult {
    return FlagCheckResult(
        shouldHalt = content.terminatePipeline,
        shouldPass = content.passPipeline,
        shouldInterrupt = content.interuptPipeline,
        haltReason = content.metadata["haltReason"] as? String ?: "halted by $source"
    )
}
```

The `source` parameter is the agent name (Judge, Dispatch, Memory, Summary, Lorebook) and is used in the default `haltReason` string. The harness reads the result at every phase boundary:

- Judge: `runJudgePhase` (`PumpStationLoop.kt:265`) — `parsed.withFlagCheck(postResult)`
- Dispatch: `runDispatchPhase` (`PumpStationLoop.kt:299`) — early halt if `terminatePipeline`
- Memory: `runMemoryUpdatePhase` (`PumpStationLoop.kt:1043`) — halt on memory agents' flags
- Summary / Lorebook: inside `updateSummary` and `updateLorebook`

### Data Class

`FlagCheckResult` lives in `Pipeline/PumpStationModels.kt:868`:

```kotlin
@Serializable
data class FlagCheckResult(
    val shouldHalt: Boolean = false,
    val shouldPass: Boolean = false,
    val shouldInterrupt: Boolean = false,
    val haltReason: String? = null
)
```

## Force Flag Contract (Developer-Triggered)

Not an LLM contract — a developer-control contract, like the Wait / Join contract below. It has **no prompt and no JSON shape**: it is an imperative API over a one-shot registry. It lets developer code activate a harness subsystem whose interval / threshold gate would otherwise skip it on this turn.

### API

```kotlin
station.force(PumpStationForceTarget.Compaction)        // arm a one-shot force
station.isForceArmed(PumpStationForceTarget.Compaction) // inspect the registry
station.clearForces()                                   // disarm every target
```

The same request can travel on a `MultimodalContent`, which is how a path's execution function asks for a subsystem it cannot reach directly:

```kotlin
content.force(PumpStationForceTarget.Lorebook)
```

### Semantics

| Property | Value |
|----------|-------|
| Lifetime | One-shot. The force fires at the next gate evaluation, then disarms. Repeated arms queue: N arms produce N future firings. |
| Scope | The registry lives on the station, outside the serialized task state, so it survives `P2PInit` and is not part of a snapshot or resume. A nested station keeps its own registry. |
| Overrides | The interval / fill-ratio / size gate of the target only. |
| Never conjures | A force never enables an unconfigured subsystem. The force is consumed and `ForceSkipped` is emitted instead. |
| Awaited | A forced memory agent or async harness slot is awaited (bounded by `memoryUpdateTimeoutMs`) so the forced run is deterministic. Unforced background work stays fire-and-forget. |
| Developer-only | Only developer code can arm a force. The content carrier is a developer channel, exactly like `interuptPipeline` — the LLM cannot set it. |

### Target Matrix

| Target | Gate it overrides | Fires |
|--------|-------------------|-------|
| `Judge` | The `FlagTriggered` skip and the first-turn skip | Next turn — the judge phase runs before path execution |
| `HealthCheck` | `healthAgentTurnInterval`, `healthAgentErrorRatioThreshold` | Next turn — the health phase runs before path execution |
| `Lorebook` | `lorebookTurnInterval` (falling back to `backgroundTurnInterval`) and context pressure | Same turn — the phase runs after path execution |
| `Summary` | `summaryTurnInterval` (falling back to `backgroundTurnInterval`) and context pressure | Same turn — the phase runs after path execution |
| `Compaction` | The context fill-ratio threshold | Same turn — the phase runs after path execution |
| `ForegroundAgents` | `foregroundTurnInterval` | Same turn — the phase runs after path execution |
| `BackgroundAgents` | `backgroundTurnInterval` | Same turn — the phase runs after path execution |
| `SafePrune` | The history size threshold | Same turn — the phase runs after path execution |

A force armed before the run starts is always live for the first turn; the distinction above only matters for a force armed mid-turn, for example from a path's execution function.

### Where the Flag Is Read

The programmatic API arms the registry directly. The content carrier is read in `PumpStation.invokePath`, right after the path result is produced and before `PathCompleted` is emitted — the single point every path result flows through, so it covers single-path dispatch, MultiPath fan-out, and SuperPath routing alike.

## Wait / Join Contract (Outbound)

Not an LLM contract — a harness-control contract. It lets a path's `executionFunction`, a DITL hook, or external code suspend the main loop until a condition holds, then resume forward. Unlike the LLM-facing contracts above, this one has **no prompt and no JSON shape**: it is an imperative API. The "magic" is the join-all-paths mode — fanning out a batch of sub-agent paths and blocking the loop until every leg has returned a value.

### API

`Pipeline/PumpStationWaitModels.kt` and `Pipeline/PumpStation.kt` (Group W):

```kotlin
val station = buildTestStation()

// Join all in-flight async paths
station.waitUntil(AllPathsSettled(batchName = "research"), "join", timeoutMs = 30_000)

// Wake on a specific event
station.waitUntil(OnEvent(filter = { it is PathCompleted }), "evt")

// Wait on a polled external condition
station.waitUntil(OnCondition({ externalState.ready }, 50), "cond")

// Manual control from a DITL hook / observer
val handle = station.requestWait(AllPathsSettled(), "h")
station.releaseWait("h")   // or station.cancelWait("h")
```

### Spec Shapes

| Spec | Resolves when |
|------|---------------|
| `AllPathsSettled(batchName)` | The in-flight async path counter returns to zero (the join metric counts `launchAsyncPath` legs only — interval-gated harness agents do not participate) |
| `OnEvent(filter, wakeName)` | A `PumpStationEvent` matching `filter` is emitted through the harness funnel |
| `OnCondition(predicate, pollIntervalMs)` | A polled predicate returns true |

### First-Class Join Mode

`waitPolicy { joinAllPathsOnMultiDispatch = true }` makes `runDispatchPhaseMulti` block on an `AllPathsSettled` join before the turn returns, so the judge's next call observes the whole batch in one context. Off by default — when off, the existing fire-and-collect-on-next-judge-turn behavior is preserved exactly.

### Timeout: Warn + Continue

A timed-out wait emits `WaitCompleted(satisfied = false, reason = Timeout)` and the loop advances; the judge sees whatever settled and decides. Timeout is a soft correction, never a halt.

### Events

`WaitStarted(waitName, specLabel, timeoutMs)` and `WaitCompleted(waitName, specLabel, satisfied, reason, elapsedMs)`. Trace types `PUMP_STATION_WAIT_STARTED` / `PUMP_STATION_WAIT_COMPLETED` (icons `💤` / `☑️`).

### Cancellation Boundaries

`forceHalt`, `cancelAsyncJobs`, and `restoreSnapshot` all call `waitService.cancelAll()` — a suspended loop is never left blocking on a condition that can no longer be satisfied. Waits are transient rendezvous state, not part of `PumpStationSnapshot`.

## SuperPath Query Protocol (Outbound)

Not an LLM contract — a **routing contract**. It lets a `SuperPath` (a bundle of contained paths behind one dispatchable path) answer the dispatch agent's queries about what it contains, then route into a specific contained path. Unlike the LLM-facing contracts above, it has a small **wire envelope** the dispatch agent emits, plus a schema-sniffing fallback.

### The Envelope

`Pipeline/PumpStationSuperPath.kt` (companion constants `OP_LIST` / `OP_DESCRIBE` / `OP_INVOKE`, `SUPER_OP` / `SUPER_PATH_NAME` / `SUPER_ARGS`):

```json
{ "op": "list" }
{ "op": "describe", "pathName": "webSearch" }
{ "op": "invoke", "pathName": "webSearch", "args": { "query": "..." } }
```

| op | Resolves to | Reply |
|----|-------------|-------|
| `list` | — | names + descriptions of currently visible contained paths (or `listingMessage` when all are visible) |
| `describe` | a contained path by name | that path's `PathDescriptionData` (the record the agent would see in its own system prompt) |
| `invoke` | a contained path by name | the contained path's **normal execution result**, with loop-control flags carried through |

An unknown `pathName` produces a correction reply listing the valid visible names (teaches the LLM via history, harness-notice style). Hidden contained paths are excluded from `list` and sniffing, and return a denial reply on `describe`/`invoke`/`customRouter` (or the unknown-target reply when `stealthHiddenPaths = true`). When dynamic visibility is configured, `resolveProtocolSchema()` omits the static path-name list and directs the dispatch agent to `op=list`. When the input has **no valid `op`**, the `SuperPath` **sniffs** the JSON against each visible contained path's required top-level keys: a unique match is invoked, multiple matches yield a disambiguation reply, zero matches check for a unique hidden match (denying unless `stealthHiddenPaths = true`) before falling back to the listing. A developer `customRouter` overrides both (still subject to visibility checks).

### Why (the cache economics)

The whole point is prompt-cache stability. A `SuperPath` keeps exactly **one stable line** in the dispatch menu (its auto-generated protocol schema), so the menu never changes and the cache survives. The per-inner-path knowledge is deferred to 1–2 query turns whose answers persist in the conversation history — the trade-off against the reserve/reveal system, which breaks the cache on every reveal/hide. See **[PumpStation — Super Paths](../containers/pumpstation.md#super-paths)**.

### Events

`SuperPathRouted(superPathName, op, targetPathName, success)` is emitted on every resolution branch (`list`, `describe`, `invoke`, `sniff`, `customRouter`, `disambiguate`, `unknown`, `denied`). Trace type `PUMP_STATION_SUPERPATH_ROUTED` (icon `🔀`). When `notifyOnVisibilityChange = true`, `SuperPathVisibilityChanged` (`PUMP_STATION_SUPERPATH_VISIBILITY_CHANGED`, icon `👁`) is emitted before dispatch whenever the visible inner path set changes. Because contained paths are never in the station's `pathList`, these events (and the `routedVia` metadata on routed results) are the only way to follow sub-agent traffic that is invisible to the dispatch menu.


## Strict vs Lenient Parsing

The harness uses a strict parser when the contract is non-negotiable (path-safety `safe` must be a boolean literal) and a lenient parser when the contract is advisory (judge `isComplete` defaults to `false` if missing).

| Parser                       | Strictness                                                       |
|------------------------------|------------------------------------------------------------------|
| `parseJudgeVerdict`          | Lenient. Missing fields default to `false`. Returns `empty()` on parse failure. |
| `parseDispatchOutput`        | Strict. Returns `null` on parse failure or empty `pathName`.     |
| `parseDispatchOutputMulti`   | Strict. Returns `null` on parse failure or empty `paths` array. Used when `pathExecutionShape = PathExecutionShape.MultiPath`; the empty-array case is treated as a parse failure and triggers the repair loop. |
| `parsePathSafetyVerdict`     | Strict. `safe` must be a JSON boolean literal. Returns `null` otherwise. |
| `parseHealthReport`          | Lenient. Returns `HealthReport()` (Unknown) on parse failure.    |
| `extractJson<LorebookAgentOutput>` | Lenient. Falls back to legacy `applyLorebookUpdates` on failure. |
| `extractJson<LoreBook>`      | Lenient. Silently no-ops on failure.                              |

When a strict parser rejects an agent's output, the harness falls back to a flag-based check (`terminatePipeline` / `passPipeline`) on the source `MultimodalContent`. When a lenient parser rejects output, the harness either returns a default verdict or skips the update.


## Repair on Parse Failure

`buildRepairPrompt(badOutput: MultimodalContent)` (`Pipeline/PumpStationLoop.kt:381`) constructs a follow-up prompt asking the dispatch agent to fix its malformed JSON:

```
[Harness Notice] Your previous dispatch output was not parseable as a PathRequest JSON.
Previous output: <truncated bad output>

Please retry with a valid PathRequest JSON object. The schema is:
{
  "pathName": "the exact path name from the visible list",
  "pathSchema": "free-form input schema string",
  "pathSelectionRationale": "1-2 sentence explanation of why this path was picked (optional)"
}
```

The `Previous output` line is controlled by `failurePolicy.includeRejectedDispatchOutputInRepairPrompt`. When that setting is false, the prompt contains a generic omission notice instead. The repair attempt still runs.

The repair loop runs up to `failurePolicy.maxDispatchRepairAttempts` times (default 1). After the budget is exhausted:

- `failurePolicy.stopHarnessOnInvalidPathRequest = false` (default): the turn continues without a path call. The rejected whole dispatch response is not appended to `turnHistory`.
- `failurePolicy.stopHarnessOnInvalidPathRequest = true`: the harness records `lastError = DispatchJsonRepairFailed`. `runFinalizationPhase` emits `HarnessFailed`.

Raw rejected output remains available in the `DispatchCompleted` event and trace data. Field-level recovery notices, such as an invalid `pathSchema`, are controlled by `failurePolicy.retainRejectedDispatchOutputInTurnHistory`; when false, the notice is sanitized before it enters agent-facing history.

### Multi-Path Repair Prompt

`buildMultiPathRepairPrompt(badOutput: MultimodalContent)` (`Pipeline/PumpStationLoop.kt:648`) constructs the follow-up prompt for `PathExecutionShape.MultiPath` mode when the dispatch LLM's output fails to parse as `PathRequestList`:

```
[Harness Notice] Your previous dispatch output was not parseable as a PathRequestList JSON.
Previous output: <truncated bad output>

Please retry with a valid PathRequestList JSON object. The schema is:
{
  "paths": [
    {"pathName": "...", "pathSchema": "...", "pathSelectionRationale": "..."}
  ],
  "batchRationale": "..."
}
```

The multi-path repair prompt follows the same `includeRejectedDispatchOutputInRepairPrompt` setting.

The multi-path repair loop has the same configuration as the single-path loop: up to `failurePolicy.maxDispatchRepairAttempts` iterations, with `failurePolicy.stopHarnessOnInvalidPathRequest` controlling the post-exhaustion behavior. A `PathBatchFailed` event with `errorMessage` and `repairAttempts` rides at the end of the failed batch, distinct from per-path `PathFailed` events.

Only the dispatch contract supports repair. Other contracts either fall back to defaults (judge, health) or fall back to flag-based logic (path-safety, lorebook, summary).

### Dispatch Rationale Reminder (Soft Nudge)

When `failurePolicy.requirePathSelectionRationale = true` (the default) and the dispatch LLM returns `pathSelectionRationale = null` or blank, `applyRationaleNudgeIfNeeded` (`Pipeline/PumpStationLoop.kt:2830`) appends a one-shot reminder to the next dispatch user prompt.

The reminder is appended at most once per run. To disable the nudge, set `failurePolicy.requirePathSelectionRationale = false` (or `setRequirePathSelectionRationale(false)` in the DSL).


## Testing the Contracts

The parsers are `internal` and not part of the public API, but the **data classes are public** and can be tested directly.

### Parse Judge Verdict in a Test

```kotlin
import com.TTT.Pipeline.JudgeVerdict
import com.TTT.Pipe.MultimodalContent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

val rawText = """{"isComplete": true, "shouldTerminate": false, "reason": "done"}"""
val obj = Json.parseToJsonElement(rawText) as JsonObject
val verdict = JudgeVerdict(
    isComplete = obj["isComplete"]?.jsonPrimitive?.boolean ?: false,
    shouldTerminate = obj["shouldTerminate"]?.jsonPrimitive?.boolean ?: false
)
assertEquals(true, verdict.isComplete)
```

### Round-Trip a PathRequest

```kotlin
import com.TTT.Pipeline.PathRequest
import com.TTT.Util.serialize
import com.TTT.Util.deserialize

val req = PathRequest(
    pathName = "research",
    pathSchema = """{"q":"hi"}""",
    pathSelectionRationale = "Picked research because the user asked for history of X."
)
val json = serialize(req, false)
val parsed = deserialize<PathRequest>(json)
assertEquals("research", parsed.pathName)
assertEquals("""{"q":"hi"}""", parsed.pathSchema)
assertEquals("Picked research because the user asked for history of X.", parsed.pathSelectionRationale)
```

`pathSelectionRationale` is nullable: old checkpoints that don't emit it round-trip as `null`. See [Dispatch Contract: `pathSelectionRationale`](../containers/pumpstation.md#dispatch-contract-pathselectionrationale).

### Round-Trip a PathRequestList

```kotlin
import com.TTT.Pipeline.PathRequest
import com.TTT.Pipeline.PathRequestList
import com.TTT.Util.serialize
import com.TTT.Util.deserialize

val list = PathRequestList(
    paths = listOf(
        PathRequest(pathName = "research", pathSchema = """{"q":"hi"}""", pathSelectionRationale = "first"),
        PathRequest(pathName = "summarize", pathSchema = "{}", pathSelectionRationale = "second")
    ),
    batchRationale = "Independent reads; parallelize."
)
val json = serialize(list)
val parsed = deserialize<PathRequestList>(json) ?: error("deserialize failed")
assertEquals(2, parsed.paths.size)
assertEquals("research", parsed.paths[0].pathName)
assertEquals("Independent reads; parallelize.", parsed.batchRationale)
```

The multi-path contract is the dispatch LLM's contract when `pathExecutionShape = PathExecutionShape.MultiPath`. The harness calls `parseDispatchOutputMulti` (rather than `parseDispatchOutput`) against the LLM output, then `runDispatchPhaseMulti` fans the parsed list out via `launchAsyncPath`. An empty `paths` array is treated as a parse failure and triggers the repair loop.

### Validate a HealthReport

```kotlin
import com.TTT.Pipeline.HealthReport
import com.TTT.Pipeline.HealthStatus
import com.TTT.Util.deserialize

val rawText = """{"status": "Healthy", "warnings": [], "suggestions": [], "metrics": {}}"""
val report = deserialize<HealthReport>(rawText) ?: HealthReport()
assertEquals(HealthStatus.Healthy, report.status)
assertEquals(false, report.terminateHarness)
```

### Use a Scripted Pipe in Live Tests

For end-to-end tests, use the harness's test fixtures to drive specific outputs:

```kotlin
import com.TTT.Pipeline.ScriptedTestPipe

val judgePipe = ScriptedTestPipe(response = """{"isComplete": true, "shouldTerminate": false}""")
val judge = Pipeline().apply { add(judgePipe) }
station.setJudgeAgent(judge)
```

`ScriptedTestPipe` lives in `src/test/kotlin/Pipeline/PumpStationTestFixtures.kt` and is the standard way to drive deterministic outputs in unit tests. The pattern is to script each agent's response, run the harness, and assert on `taskState.exitReason` / `taskState.lastError`.

### Verify Path-Safety Strictness

```kotlin
// The path-safety parser rejects string "true"
val lenient = kotlinx.serialization.json.JsonPrimitive("true").booleanOrNull  // true
// But the harness's parsePathSafetyVerdict rejects it explicitly:
internal fun parsePathSafetyVerdict(text: String): Boolean? {
    // ... if (safePrim.isString) return null ...
    // returns null on string "true", forcing flag-based fallback
}
```

If you write a custom path-safety agent, test it against a strict-boolean JSON response, not a string. The harness's strictness is by design.

### Where to Find the Tests

- `src/test/kotlin/Pipeline/PumpStationEndToEndTest.kt` — happy-path 3-turn and max-turns scenarios
- `src/test/kotlin/Pipeline/PumpStationDslNewFieldsTest.kt` — DSL field defaults and overrides
- `src/test/kotlin/Pipeline/PumpStationPathInitTest.kt` — `PathObject.init()` validation
- `src/test/kotlin/Pipeline/PumpStationPathObjectBindingTest.kt` — PCP function binding
- `src/test/kotlin/Pipeline/PumpStationSetGetTest.kt` — agent and DITL setter round-trips
- `src/test/kotlin/Pipeline/PumpStationLiveLLMTest.kt` — real LLM end-to-end (gated on `TPIPE_LIVE_LLM_TEST=true`)
- `src/test/kotlin/Pipeline/PumpStationMiniMaxLiveTest.kt` — live tests with stub keys for offline CI

---

**Next:** [PumpStation API Reference →](../api/pumpstation.md)
