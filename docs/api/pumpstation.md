
### P2P Interface

These are the public methods of the `P2PInterface` contract that `PumpStation` overrides:

| Function | Description |
|----------|-------------|
| `setParentInterface(parent: P2PInterface)` | Sets the parent container reference. |
| `getParentP2PInterface(): P2PInterface?` | Returns the parent container reference. |
| `getPaths(): String` | Serializes the visible path descriptor list. |
| `getContextWindowFromInterface(): ContextWindow?` | Returns the station's `contextWindow`. |
| `getMiniBankFromInterface(): MiniBank?` | Returns the station's `miniBank`. |
| `setTokenBudgetRecursive(budget: TokenBudgetSettings)` | Propagates the budget to all child agents. |
| `getTokenBudgetSettings(): TokenBudgetSettings?` | Returns the station's budget. |
| `setPipeSettingsRecursively(settings: PipeSettings)` | Propagates pipe settings. |
| `P2PInit()` (suspend) | Initializes the harness. |
| `executeLocal(content: MultimodalContent): MultimodalContent` (suspend) | Primary execution entry. |
| `executeP2PRequest(request: P2PRequest): P2PResponse?` (suspend) | P2P entry. |
| `sendMessage(message: Any): Any?` (suspend) | Invokes the station's `messageFunction` if bound, returning `Any?` (or `null`). |


## PathObject Class

`PathObject` lives in `Pipeline/PumpStation.kt:225`. It represents a single path the dispatch agent can invoke.

```kotlin
class PathObject(override var killSwitch: KillSwitch? = null) : P2PInterface
```

### PathObject Public Properties

| Property | Type | Default | Description |
|----------|------|---------|-------------|
| `pathName` | `String` | `""` | Unique identifier. Required. The DSL throws `IllegalArgumentException` at build time if blank. |
| `pathDescription` | `String` | `""` | LLM-facing description. Injected into the dispatch prompt. |
| `pathSchema` | `String` | `""` | Free-form JSON schema for the path's input. |
| `pcpSchema` | `PcpContext?` | `null` | PCP context for PCP-bound paths. |
| `riskLevel` | `PathRiskLevel` | `Low` | Low, Medium, or High. Triggers path-safety gate at Medium+. |
| `dispatchHint` | `String` | `""` | Soft advisory surfaced in the dispatch prompt as `"Hint: ..."`. |
| `revealWhen` | `(taskState, externalContext) -> Boolean` | `{ _, _ -> false }` | Predicate for reserve path visibility. Sticky once revealed. |
| `pathMetadata` | `MutableMap<Any, Any>` | empty | Developer-supplied metadata. |
| `isInternalAgentSet` | `Boolean` (getter) | `false` | True if an internal agent is configured. |
| `isExecutionFunctionSet` | `Boolean` (getter) | `false` | True if an execution function is bound. |
| `isRunsInBackground` | `Boolean` (getter) | `false` | True if the path runs in background. |
| `isSuppressHistoryEmit` | `Boolean` (getter) | `false` | True if the async path's completion is suppressed from being merged into `turnHistory`. Only takes effect when `isRunsInBackground` is also true. |
| `killSwitch` | `KillSwitch?` (override) | `null` | Per-path token cap. Propagated by the station. |
| `messageFunction` | `(suspend (Any, PathObject) -> Any?)?` | `null` | Optional `@Transient @Volatile` DITL message hook invoked via `sendMessage`. |

### PathObject Public Functions

| Function | Description |
|----------|-------------|
| `setInternalAgent(agent: P2PInterface)` | Sets the internal agent. Overrides any agent builder. |
| `setExecutionFunction(function: (suspend (MultimodalContent, PumpStation, ConverseHistory?, String) -> MultimodalContent)?)` | Sets the execution function. |
| `setMessageFunction(func: (suspend (Any, PathObject) -> Any?)?): PathObject` | Sets (or clears with `null`) the path's DITL message hook. |
| `setRunsInBackground(value: Boolean)` | Marks the path as background. |
| `setSuppressHistoryEmit(value: Boolean)` | When `true`, an async path's `PathCompleted` event is still emitted, but the foreground drain skips merging the result into `turnHistory`. Only meaningful when the path is also `isRunsInBackground = true`. |
| `P2PInit()` (suspend, override) | Delegates to `init()`. |
| `sendMessage(message: Any): Any?` (suspend, override) | Invokes the path's `messageFunction` if bound, or returns `null`. |
| `init(): PathDescriptionData` (suspend) | Validates configuration and returns the `PathDescriptionData` record. |
| `getPathTokenUsage(): com.TTT.Pipe.TokenUsage?` | Reads the path's token usage when the internal agent is a `Pipeline`. |
| `getPathLegacyTokenUsage(): Pair<Int, Int>` | Reads legacy `(input, output)` token counters. |
| `setParentInterface(parent: P2PInterface)` (override) | Sets the parent container reference. |
| `getParentP2PInterface(): P2PInterface?` (override) | Returns the parent container reference. |

### PathObject Extension Functions

In `Pipeline/PumpStationPathObjectExtensions.kt`:

```kotlin
fun PathObject.bindFunction(name: String, function: KFunction<*>): PathObject
fun PathObject.getStashContent(stashId: String, station: PumpStation?): ConverseData?
```

`bindFunction` registers a Kotlin function in the global `FunctionRegistry` and populates `pcpSchema` with the function's `TPipeContextOptions`. Throws `IllegalArgumentException` on blank name. Returns `this` for chaining.

`getStashContent` retrieves a stashed `ConverseData` by ID from the parent station's stash. Returns `null` if the station is null or no entry exists.


## SuperPath Class

`SuperPath` lives in `Pipeline/PumpStationSuperPath.kt` and extends `PathObject`. It bundles contained `PathObject`s behind one dispatchable path entry. Retrieve a registered bundle from a station with `station.getSuperPath(name): SuperPath?`.

### SuperPath Public Properties

| Property | Type | Default | Description |
|----------|------|---------|-------------|
| `containedPaths` | `List<PathObject>` | empty | Immutable view of the contained paths. |
| `defaultListingMessage` | `String?` | `null` | Optional override for `list` / zero-match replies when all contained paths are visible. |
| `customRouter` | `((MultimodalContent, PumpStation, ConverseHistory?, String) -> PathObject?)?` | `null` | Optional strict router overriding envelope ops and schema sniffing (subject to visibility checks). |
| `accessPolicy` | `((PathObject, PumpStation, MutableMap<String, Any>) -> SuperPathVisibilityDecision)?` | `null` | Bundle-level visibility policy evaluated across all contained paths. |
| `stealthHiddenPaths` | `Boolean` | `false` | When true, hidden paths return `unknownTargetReply` phrasing while traces still record `op = "denied"`. |
| `notifyOnVisibilityChange` | `Boolean` | `false` | When true, `PumpStation` emits `SuperPathVisibilityChanged` and appends a tail `ConverseRole.harness` notice to `turnHistory` on visibility diffs. |
| `omitPathNamesFromSchema` | `Boolean` | `false` | When true, omits `One of: ...` from `resolveProtocolSchema()`. |
| `hasDynamicVisibility` | `Boolean` (getter) | `false` | True when any dynamic visibility rule or `omitPathNamesFromSchema` is active. |

### SuperPath Public Functions

| Function | Description |
|----------|-------------|
| `addPath(path: PathObject): SuperPath` | Adds one contained path. |
| `addPaths(paths: List<PathObject>): SuperPath` | Adds multiple contained paths. |
| `setContainedPaths(paths: List<PathObject>): SuperPath` | Replaces the contained path list. |
| `registerAlias(alias: String, targetPathName: String): SuperPath` | Registers a case-insensitive lookup alias for `describe`, `invoke`, and visibility controls without adding it to `resolveProtocolSchema()` or `list` (never shadows canonical names). |
| `registerAliases(targetPathName: String, aliases: Collection<String>): SuperPath` | Registers multiple lookup aliases for a contained path. |
| `getAliasesFor(targetPathName: String): Set<String>` | Returns all normalized lowercase aliases registered for a contained path. |
| `hidePath(name: String, reason: String? = null): Boolean` | Hides a contained path by name or alias (case-insensitive) with an optional denial reason. |
| `showPath(name: String): Boolean` | Restores an imperatively hidden contained path. |
| `hidePaths(names: Collection<String>, reason: String? = null): SuperPath` | Hides multiple contained paths. |
| `showPaths(names: Collection<String>): SuperPath` | Restores multiple contained paths. |
| `setVisiblePaths(names: Collection<String>, hiddenReason: String? = null): SuperPath` | Shows only the named contained paths and hides all others. |
| `setPathAvailability(name: String, reasonWhenHidden: String? = null, predicate: SuperPathAvailabilityPredicate?): SuperPath` | Sets or clears a per-path dynamic availability predicate. |
| `setPathHiddenReason(name: String, reason: String?): SuperPath` | Sets or clears the default hidden reason for a contained path. |
| `setAccessPolicy(policy: ...): SuperPath` | Sets or clears `accessPolicy`. |
| `setVisibilityFilter(reasonWhenHidden: String? = null, filter: ((PathObject, PumpStationTaskState, MutableMap<String, Any>) -> Boolean)?): SuperPath` | Convenience wrapper over `setAccessPolicy`. |
| `isPathVisible(name: String, station: PumpStation? = null): Boolean` | Evaluates current visibility for a contained path. |
| `getVisiblePaths(station: PumpStation? = null): List<PathObject>` | Returns currently visible contained paths. |
| `getHiddenPaths(station: PumpStation? = null): List<PathObject>` | Returns currently hidden contained paths. |
| `resolveProtocolSchema(): String` | Builds the static JSON Schema hint for the dispatch menu. |


## TurnResult Sealed Class

`TurnResult` lives in `Pipeline/PumpStationModels.kt:844`:

```kotlin
sealed class TurnResult {
    object Continue : TurnResult()
    data class Halt(val reason: PumpStationExitReason) : TurnResult()
}
```

`runTurn` returns this to the outer `runHarnessLoop`. `Continue` re-enters the loop; `Halt(reason)` exits with the given reason. The outer loop also catches `KillSwitchException` at the loop boundary and transitions to a `Halt(KillSwitchTripped)` state.


## PumpStationBuilder Class

`PumpStationBuilder<S : PumpStationStage>` lives in `Pipeline/PumpStationDsl.kt:48`. The generic type parameter tracks the build stage:

```kotlin
sealed class PumpStationStage {
    object Initial   : PumpStationStage()
    object HasPaths : PumpStationStage()
    object Ready    : PumpStationStage()
}
```

`PumpStationBuilder<PumpStationStage.Initial>` is the entry type. After at least one `path { }` call the builder promotes to `HasPaths` stage. After the build block returns, the builder promotes to `Ready` and `build()` produces the `PumpStation`.

### Builder Block Methods

The `pumpStation { }` DSL surface is comprehensive. The most important blocks and properties:

```kotlin
pumpStation("name") {
    // Core configuration
    personality = "..."
    systemTask = "..."
    userGuidelines = "..."
    entryUserPrompt = "..."
    implementationPlan("Follow the declared workflow and preserve the required output contract.")

    // Dispatch contract — SinglePath (default) emits one PathRequest per turn;
    // MultiPath emits a PathRequestList and fans out via the async substrate.
    pathExecutionShape = PathExecutionShape.MultiPath

    // Direct agent assignment
    judgeAgent = pipeline()
    dispatchAgent = pipeline()
    interventionAgent = pipeline()
    healthAgent = pipeline()
    healthTriggerFunction = { station -> null }
    preHealthContextFunction = { ctx, station -> ctx }
    postHealthCheckFunction = { report, station -> report }
    pathLoopDetection {
        maxIdenticalCalls = 3
        identicalCallWindow = 8
        maxCycleRepeats = 3
        maxCycleLength = 4
        maxConsecutiveSameOutput = 5
        minTurnsBetweenTriggers = 4
        blockOnLoopTrigger = true
        exemptPaths = setOf("wait")
        progressResetPaths = setOf("fs_edit", "fs_write")
    }
    lorebookAgent = pipeline()
    summaryAgent = pipeline()
    goalAgent = pipeline()
    postGoalAgent = pipeline()
    postGoalFunction = { content, station -> content }
    messageFunction = { message, station -> null }
    preInitAgent = pipeline()
    pathSafetyAgent = pipeline()

    // Builder-function assignment
    judgeAgentBuilderFunction = { station -> pipeline() }
    // ... same for all agents

    // Path registration
    path("research") {
        description = "..."
        risk = PathRiskLevel.Low
        schema = "{}"
        pcpSchema = PcpContext()
        runsInBackground = false
        suppressHistoryEmit = false
        dispatchHint = "..."
        pathMetadata = mutableMapOf<Any, Any>()
        setInternalAgent(pipeline())
        setExecutionFunction { content, station, history, summary -> ... }
        setMessageFunction { message, path -> null }
        bindFunction("fn", ::fn)
    }

    // Reserve path
    reservePath("sandboxed") {
        // same surface as path { }
        revealWhen { taskState, ctx -> ... }
    }

    // Memory and concurrency
    memory {
        mode = PumpStationMemoryManagementMode.Hybrid
        lorebookTurnInterval = 20
        summaryTurnInterval = 0
    }
    setLorebookTurnInterval(20) // null = inherit backgroundTurnInterval; <= 0 disables periodic runs
    setSummaryTurnInterval(0)   // null = inherit backgroundTurnInterval; <= 0 disables periodic runs
    setConcurrencyMode(PumpStationConcurrencyMode.Async)
    setMemoryManagementMode(PumpStationMemoryManagementMode.Compaction)
    setCompactionStrategy(PumpStationCompactionStrategy.Whole)
    setCompactionThreshold(0.8)
    setCompactionFanoutMode(ChunkFanoutMode.Sequential)
    setMaxCompactionAttempts(2)
    setChunkTokenBudget(2000)
    setMaxChunks(16)
    setMaxParallelChunks(4)
    setMaxCompactionBackups(3)
    setHybridWholeHeadroom(0.3)
    setPrePruneTransform { turns, station -> turns }
    appendPrePruneTransform { turns, station -> turns }
    setCompactionRolledBackFunction { backup, reason, station -> null }

    // Loop guards
    setMaxHarnessTurns(10) // default 50; <= 0 = unlimited
    setMaxTurns(10)        // default 50; <= 0 = unlimited
    setMaxGoalFailAttempts(3)
    setMaxConsecutiveSamePath(3)
    setMaxTotalPathCallsPerPath(10)
    setPathLimitExceededPolicy(PathLimitExceededPolicy.Skip)
    setMaxRawTurnHistorySize(1000) // null or <= 0 = unlimited
    promptConfiguration {
        historyTransport = PumpStationHistoryTransport.TextOnly
        goalHistorySource = PumpStationGoalHistorySource.Curated
        latestContentInjectionEnabled = true
        latestContentPosition = PumpStationLatestContentPosition.Suffix
        deduplicateLatestContentAgainstHistory = true
    }
    setBlowoutThreshold(0.9)
    setMemoryUpdateTimeoutMs(30_000L)
    setMaxBlowoutRecoveries(3)
    setMaxRepairPromptTokens(500)
    setStopHarnessOnInvalidPathRequest(false)
    setMaxTurnHistorySize(50) // <= 0 = unlimited
    setJudgeJsonContractEnabled(true)
    setPathSafetyJsonContractEnabled(true)
    setRequirePathSelectionRationale(true)
    setJudgeRunMode(PumpStationJudgeRunMode.Always)

    // Health
    setHealthAgentTurnInterval(10)
    setHealthAgentErrorRatioThreshold(0.2)
    setHealthAgentConcurrencyMode(PumpStationConcurrencyMode.Blocking)

    // DITL hooks
    setPreInitFunction { content, station -> content }
    setPreValidationJudgeFunction { content, miniBank, station -> miniBank }
    setPreInvokeFunction { ctx, miniBank, station -> true }
    setPreValidationDispatchFunction { content, ctx, miniBank, station -> miniBank }
    setPostGenerateFunction { content, station -> station }
    setPathValidationFunction { content, station -> true }
    setPathTransformationFunction { content, station -> content }
    setPreMemoryFunction { proposal, station -> proposal }
    setPostMemoryFunction { content, station -> content }
    setPreCompactionFunction { content, overflow, history, station -> content }
    setPostCompactionFunction { content, history, station -> content }
    setOnContextTruncated { wasTruncated, remaining -> }
    setPathSafetyFunction { path, schema, station -> true }
    setPathLimitExceededFunction { path, reason, station -> PathLimitExceededResult(...) }
    setCompactionRolledBackFunction { backup, reason, station -> null }
    setMessageFunction { message, station -> null }
    setExternalContextProvider { taskState -> mutableMapOf() }

    // Custom prompts
    setCustomJudgeSystemPrompt("...")
    setCustomDispatchSystemPrompt("...")
    setCustomPathSafetySystemPrompt("...")
    setCustomHealthSystemPrompt("...")
    setCustomLorebookSystemPrompt("...")
    setCustomGoalSystemPrompt("...")

    // Additional harness agent slots
    harnessAgent {
        agent = pipeline()
        concurrency = PumpStationConcurrencyMode.Blocking
        interval = 5
    }
    harnessAgentBuilder {
        builderFunction = { station -> pipeline() }
        concurrency = PumpStationConcurrencyMode.Async
        interval = 5
    }

    // Kill switch
    killSwitch {
        inputTokenLimit = 50_000
        outputTokenLimit = 10_000
        onTripped = { ctx -> throw KillSwitchException(ctx) }
    }

    // Tracing
    tracing {
        enabled()
        maxHistory(1000)
        outputFormat(TraceFormat.HTML)
        detailLevel(TraceDetailLevel.STANDARD)
        // Defaults to TPipeConfig.getTraceDir(), scoped by configDir and instanceID.
        autoExport(enabled = true)
        includeContext(true)
        includeMetadata(true)
    }

    // Async substrate (paths that opt into runsInBackground; background harness agents)
    asyncPathsAppendToTurnHistory = true
    asyncAgentsAppendToTurnHistory = false
    asyncJobGracePeriodMs = null
    asyncJobsScopedToStation = true

    // Pause phases
    pause { phase(PumpStationPausePhase.BeforeJudge) }
    pause { phase(PumpStationPausePhase.BeforePathExecution) }

    // Pipeline names (reserved for future)
    pipelineNames { }

    // Dispatcher rules (reserved for future)
    dispatcherRules { }
}
```

The `pumpStation("name") { ... }` function returns a fully built `PumpStation`. There is also `pumpStationBuilder("name")` for callers who want to build the builder separately and call `build()` explicitly.

### Implementation-Plan Functions

#### `setImplementationPlan(plan: String?): PumpStation`

Attaches stable implementation guidance to the judge, dispatch, and Pipeline-shaped goal agents. The value is trimmed before storage. `null` and blank values clear the plan.

The plan is appended to each selected pipe's raw system prompt as:

```text
Implementation plan:
<trimmed plan text>
```

The setter applies the plan immediately to configured control-agent pipes and returns the station for chaining. Calling it while `executeLocal(...)` is active throws `IllegalStateException`. If prompt application fails, the prior plan is restored and the error is rethrown. Source: `Pipeline/PumpStation.kt:3634`.

#### `getImplementationPlan(): String?`

Returns the normalized implementation plan, or `null` when the plan is disabled. Source: `Pipeline/PumpStation.kt:3665`.

#### `implementationPlan(plan: String?): PumpStationBuilder<S>`

Stores the normalized plan in the staged builder. The value is copied during builder promotion and applied to the built station. Source: `Pipeline/PumpStationDsl.kt:823`.

### Proactive Path-Loop Detection Functions

#### `setPathLoopDetectionConfig(config: PumpStationPathLoopDetectionConfig?): PumpStation`

Enables or updates proactive path-call loop detection. Passing `null` (the default) disables built-in loop detection and resets any buffered loop-detector state. Returns `this` for chaining. Source: `Pipeline/PumpStation.kt`.

#### `getPathLoopDetectionConfig(): PumpStationPathLoopDetectionConfig?`

Returns the active `PumpStationPathLoopDetectionConfig`, or `null` when disabled. Source: `Pipeline/PumpStation.kt`.

#### `pathLoopDetection(block: PumpStationPathLoopDetectionBuilder.() -> Unit): PumpStationBuilder<S>`

DSL helper inside `pumpStation { }` that constructs a `PumpStationPathLoopDetectionConfig` and applies it via `setPathLoopDetectionConfig(...)`. Safe to call either before or after `path { }` / `superPath { }` promotion. Source: `Pipeline/PumpStationDsl.kt`.

### Prompt Configuration

`PromptConfigurationBlock` lives in `Pipeline/PumpStationDsl.kt`. Its values are copied into the built `PumpStation`, including when a builder is promoted through `path { }`.

| Property | Type | Default | Description |
|---|---|---|---|
| `historyTransport` | `PumpStationHistoryTransport` | `TextOnly` | Selects text, structured-context, or dual history transport. |
| `goalHistorySource` | `PumpStationGoalHistorySource` | `Curated` | Selects curated `turnHistory` or full retained `rawTurnHistory` for goal validation. |
| `latestContentInjectionEnabled` | `Boolean` | `true` | Enables latest prior agent output in dispatch text. |
| `latestContentPosition` | `PumpStationLatestContentPosition` | `Suffix` | Selects `Prefix`, `BeforeHistory`, `AfterHistory`, or `Suffix`. |
| `deduplicateLatestContentAgainstHistory` | `Boolean` | `true` | Suppresses exact latest-output duplicates already present in turn history. |

The equivalent `PumpStation` methods are `setHistoryTransport(...)`, `setGoalHistorySource(...)`, `setLatestContentInjectionEnabled(...)`, `setLatestContentPosition(...)`, and `setDeduplicateLatestContentAgainstHistory(...)`.

### Rejected Dispatch Output Visibility

`PumpStationFailurePolicy.retainRejectedDispatchOutputInTurnHistory` controls whether raw rejected dispatch text is retained in durable agent-facing recovery notices. `includeRejectedDispatchOutputInRepairPrompt` independently controls whether the immediate repair prompt echoes the rejected output. Both default to `true`; setting either to `false` sanitizes that agent-facing surface while `DispatchCompleted` and trace data retain raw output for observability. The DSL exposes both settings directly on `PumpStationBuilder`.

### Prompt Transport Enums

`PumpStationHistoryTransport`, `PumpStationGoalHistorySource`, and `PumpStationLatestContentPosition` live in `src/main/kotlin/Enums/`. `TextOnly`, `Curated`, and `Suffix` are the defaults because they preserve one provider-facing history representation, keep goal prompts context-managed by default, and provide a stable dispatch prefix. `Full` selects the retained raw event history for goal validation.


## Async Substrate

`PumpStation` exposes a thread-safe substrate for code that runs outside the foreground turn loop. Async paths (`isRunsInBackground = true`) and async harness agents (`HarnessAgentSlot` with `concurrency = Async`) launch coroutines on a station-scoped `CoroutineScope` and need a way to land their results into the harness conversation history without corrupting it. The async substrate is that interface.

The full design — what the substrate guarantees, why the default grace period is `null`, and the rationale for monotonic `seq` ordering — is documented in **[PumpStation Container Doc](../containers/pumpstation.md#async-substrate)**. This section is the public API surface.

### Async Substrate Properties

| Property | Type | Default | Description |
|----------|------|---------|-------------|
| `asyncScope` | `kotlinx.coroutines.CoroutineScope` | station-scoped `SupervisorJob() + Dispatchers.Default` | The scope backing every async coroutine launched by the harness. Cancelled by `cancelAsyncJobs()` at the end of `executeLocal`. |

### Async Substrate Public Functions

| Function | Description |
|----------|-------------|
| `appendTurnEntryAsync(entry: ConverseData, source: String = "agent")` (suspend) | The single thread-safe access point for async producers to push a `ConverseData` into `turnHistory`. Acquires the harness history mutex, appends to `turnHistory` and `rawTurnHistory`, and emits an `AsyncTurnAppended` event. Direct mutation of `turnHistory` from async code is NOT safe; always use this method. |
| `appendTurnEntriesAsync(entries: List<ConverseData>, source: String = "agent")` (suspend) | Batch version of `appendTurnEntryAsync`. Acquires the history mutex once and emits a single trailing `AsyncTurnAppended` event for the last entry. |
| `cancelAsyncJobs(gracePeriodMs: Long? = asyncJobGracePeriodMs)` | Cancel in-flight async coroutines. When `gracePeriodMs` is `null` (the default), the wait is unbounded — the harness yields once and then cancels. When set, coroutines that do not finish within the window are cancelled. Safe to call multiple times. Called automatically by `runFinalizationPhase` before `executeLocal` returns. |
| `isAsyncScopeActive(): Boolean` | Returns `true` if `asyncScope` is still active (not yet cancelled). Useful for tests and DITL tooling. |
| `setAsyncPathsAppendToTurnHistory(value: Boolean): PumpStation` | Station-wide default for whether async paths append their result to `turnHistory` on completion. Default `true`. Per-path opt-out via `PathObject.setSuppressHistoryEmit`. |
| `isAsyncPathsAppendToTurnHistory(): Boolean` | Returns the current default. |
| `setAsyncAgentsAppendToTurnHistory(value: Boolean): PumpStation` | Station-wide default for whether async harness agents append their result to `turnHistory` on completion. Default `false` (fire-and-forget). Per-slot opt-in via `HarnessAgentSlot.appendsToTurnHistory`. |
| `isAsyncAgentsAppendToTurnHistory(): Boolean` | Returns the current default. |
| `setAsyncJobGracePeriodMs(ms: Long?): PumpStation` | Optional millisecond grace period given to in-flight async coroutines after `runFinalizationPhase` before `cancelAsyncJobs` cancels `asyncScope`. When `null` (the default), the cancel is unbounded. TPipe intentionally does not impose arbitrary timeouts on user work; developers who need a hard upper bound should set this to a value that matches their worst-case LLM round-trip plus safety margin. |
| `getAsyncJobGracePeriodMs(): Long?` | Returns the current grace period, or `null` if the cancel is unbounded. |
| `setAsyncJobsScopedToStation(value: Boolean): PumpStation` | When `true` (the default), async work runs on the station-scoped `asyncScope` so `cancelAsyncJobs` can guarantee no coroutine outlives `executeLocal`. When `false`, async work runs on `GlobalScope` (the pre-substrate fire-and-forget behavior). |
| `isAsyncJobsScopedToStation(): Boolean` | Returns whether async work runs on the station-scoped `asyncScope`. |

### Drain Ordering

The foreground calls `drainPendingAsyncResults()` at safe phase boundaries (start of judge, start of finalization). The drain merges pending entries into `turnHistory` in monotonic `seq` order, where `seq` is assigned at enqueue time by an `AtomicLong` counter. Out-of-order async completions still produce a deterministic merge order from the LLM's perspective.

Per-path opt-out via `PathObject.setSuppressHistoryEmit` is honoured during the drain. Per-slot opt-in via `HarnessAgentSlot.appendsToTurnHistory` is honoured at enqueue time. The two station-wide defaults (`asyncPathsAppendToTurnHistory`, `asyncAgentsAppendToTurnHistory`) act as the umbrella switches; the per-path / per-slot flags override the station defaults.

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


## Enums

The enums referenced by the API are documented in full in **[PumpStation Models API](pumpstation-models.md)**:

- `PumpStationConcurrencyMode` — Async, Blocking
- `PumpStationMemoryManagementMode` — Compaction, Truncation, Hybrid
- `PumpStationCompactionStrategy` — Whole, Chunked, Hybrid
- `PumpStationJudgeRunMode` — Always, FlagTriggered
- `PathRiskLevel` — Low, Medium, High
- `PathExecutionShape` — SinglePath, MultiPath. Controls whether the dispatch agent emits one `PathRequest` per turn (default) or a `PathRequestList` that the harness fans out across multiple paths.
- `PumpStationStatus` — NotStarted, Running, WaitingOnBackground, Suspended, Completed, Failed, Terminated
- `PumpStationPhase` — PreInit, HealthCheck, Judge, Dispatch, PathSafety, PathExecution, PathValidation, Intervention, ForegroundAgents, BackgroundAgents, Gateway, MemoryUpdate, Compaction, SafePrune, SafePruneDryRun, GoalValidation, Exit
- `PumpStationError` — UnknownPath, InvalidPathRequest, DispatchJsonRepairFailed, PathExecutionException, PathTimeout, TokenBudgetExceeded, MemoryBlowout, KillSwitchTripped, MaxTurnsExceeded, LoopGuardTriggered, P2PRequestInvalid, InitNotCalled, CompactionInflated, CompactionRolledBack
- `PumpStationExitReason` — JudgeComplete, PassSignal, TerminateSignal, MaxTurnsHit, KillSwitchTripped, GoalValidationFailed, InterventionTerminated, Error
- `PumpStationPausePhase` — BeforeJudge, AfterJudge, BeforeDispatch, AfterDispatch, BeforePathSafety, BeforePathExecution, AfterPathExecution, BeforeMemoryUpdate, BeforeCompaction, BeforeGoalValidation, BeforeExit
- `StashReason` — TokenOverflow, BinaryPayload, ErrorLog, UnsafeForPrompt, DeveloperRequested, BackgroundResult
- `PathLimitExceededPolicy` — Skip, Halt, Continue
- `PumpStationHistoryTransport` — TextOnly, ContextOnly, TextAndContext
- `PumpStationLatestContentPosition` — Prefix, BeforeHistory, AfterHistory, Suffix
- `HealthStatus` — Healthy, Degraded, Critical, Unknown
- `PathLoopKind` — IdenticalCall, RepeatingCycle, OutputStagnation, ConsecutiveSameOuterPath
- `PathLoopAction` — TriggerHealthAgent, SteerDirectly
- `WarningCode` — NoExitSignalConfigured
- `ExitMechanism` — JudgeAlways, JudgeFlagTriggered, PathPassPipeline, PathTerminatePipeline
- `ChunkFanoutMode` — Sequential, Parallel
- `LorebookOperation` — Merge, Replace
- `PumpStationGatewayHistorySource` — Summarized, Full
- `PumpStationGatewayPromptPlacement` — SystemPrompt, BeforeHistory, AfterHistory, Suffix
- `PumpStationGatewaySetting` — ForegroundTurnInterval, BackgroundTurnInterval, LorebookTurnInterval, SummaryTurnInterval, MaxConcurrentForegroundAgents, MaxConcurrentBackgroundAgents, CompactionThreshold, MaxTurnHistorySize, MaxTurns

Default prompts are documented in **[PumpStation Magic Contracts](../core-concepts/pumpstation-magic-contracts.md)**.


## Steering and Interrupt Runtime API

Two complementary runtime mechanisms for out-of-band producer calls into the running harness loop. Both are thread-safe and never block the caller; both fire at the same 11 `PumpStationPausePhase` boundaries. They differ in effect: **steering ADDS content** to the running turn, **interrupt REWINDS and RESTARTS** the turn from the top.

### Steering: add content to the running turn

Use `steer(...)` to inject a `MultimodalContent` into `turnHistory` at a future phase boundary without halting the loop. Persistent variants fire on every occurrence; one-shot variants fire once and are discarded.

```kotlin
// One-shot — fires at the next BeforeJudge, then discarded
station.steer(PumpStationPausePhase.BeforeJudge, "user just asked: focus on security")

// Persistent — fires on every BeforeJudge until cleared
station.steerPersistent(PumpStationPausePhase.BeforeJudge, "always check the user's last message")

// Clear the persistent overlay for a phase
station.clearSteering(PumpStationPausePhase.BeforeJudge)

// Drain helper — returns the entries that WOULD be injected at the next
// phase boundary, with the canonical metadata["steering"] envelope applied
val entries: List<MultimodalContent> = station.drainSteeringForPhase(PumpStationPausePhase.BeforeJudge)
```

These APIs are `suspend` extensions on `PumpStation`; the underlying `PumpStationSteeringService` uses a `Mutex` plus bounded semantic queues for thread safety. See [Steering: Mid-Loop Context Injection](../containers/pumpstation.md#steering-mid-loop-context-injection) in the container doc for the full design.

### Interactive target routing and next-boundary controls

Momentary controls target `DeepestActive` by default. The station follows the
strongly-held foreground child chain created by blocking `PathObject` execution
and stops at the deepest active station. Async/background paths and `MultiPath`
fan-out do not become the implicit interactive target. Use `Local` when a
station must keep controls on itself:

```kotlin
station.setSteeringTargetMode(PumpStationControlTargetMode.Local)
station.setInterruptTargetMode(PumpStationControlTargetMode.Local)
val route: PumpStationControlRoute = station.getActiveControlRoute()
```

`steerNow(...)` and `interruptNow(...)` enqueue a message for the next reached
phase boundary without sampling the current phase. The boundary consumer
atomically merges explicit-phase and next-boundary entries, preserving enqueue
order. `interruptNow` keeps the normal snapshot rewind and overflow-to-steering
behavior.

### Interrupt: rewind and restart the turn

Use `interrupt(...)` to stop the active turn mid-flight, inject the message into `turnHistory`, and re-enter `runTurn` from the BeforeJudge of the same turn slot. The in-flight turn's partial work is discarded.

```kotlin
// Standard: pass a MultimodalContent payload
station.interrupt(
    PumpStationPausePhase.BeforeJudge,
    MultimodalContent(text = "halt: switch to a different path")
)

// Convenience: pass a plain text string
station.interrupt(PumpStationPausePhase.AfterDispatch, "stop and pivot")
```

Both are `suspend` extensions on `PumpStation`. The underlying `PumpStationInterruptService` is a thread-safe per-phase FIFO queue with a separate next-boundary queue. The `interruptService` property exposes the service for inspection:

```kotlin
val pending = station.interruptService.queueDepth(PumpStationPausePhase.BeforeJudge)
```

The first interrupt queued for a phase becomes the active rewind target. Subsequent interrupts queued before the next poll are forwarded to the steering service as one-shot entries (or silently dropped with an `InterruptOverflowDropped` event if steering is also not configured for that phase). See [Interrupt: Hard Rewind-and-Restart](../containers/pumpstation.md#interrupt-hard-rewind-and-restart) in the container doc for the full design.

### When to use which

| Use case | Steering | Interrupt |
|----------|----------|-----------|
| Add a hint to the next judge call | yes | |
| Periodic nudge the agent should see on every turn | yes (`steerPersistent`) | |
| User pressed the stop button | | yes |
| Watchdog decided a path is looping | | yes |
| Framework sent a new instruction that must preempt the in-flight turn | | yes |

### PumpStationSession

`openSession(sessionId)` returns a retained facade for a root station. Its
`updates` receive channel combines root and nested foreground events with
streamed text chunks. Every update has a monotonic `sequence`, `sessionId`, and
value-only source attribution (`runId`, `depth`, and `pathChain`).

```kotlin
val session = station.openSession("ui-session")
try {
    val execution = async { session.execute(input) }
    session.steerNow("prioritize the user's latest instruction")
    session.interruptNow("stop and reconsider")
    session.updates.consumeEach { update -> render(update) }
    execution.await()
} finally {
    session.close()
}
```

Session execution is serialized per session. Controls and `abort()` bypass the
execution mutex, so a UI can steer or interrupt a blocked execution. Closing a
session removes only its event and recursive streaming registrations; it does
not abort the station.

### Event publication

`emitEvent(...)` is the single PumpStation event funnel. The legacy observer
from `setEventObserver`, additive observers from `addEventObserver`, and the
trace mirror each receive one synchronous publication. There is no observer
replay queue and no value-based deduplication. Close the `AutoCloseable`
returned by `addEventObserver` to remove only that registration.


## Gateway System

A gateway is a named, LLM-driven gate that judges whether one step of a task has been completed. When the gate passes, the harness advances to the next stage and reconfigures itself for the work that comes next. See [PumpStation Gateway](../core-concepts/pumpstation-gateway.md) for the full concept.

### Runtime API

```kotlin
// Register or replace a named gateway
station.setGateway(
    PumpStationGatewayConfig(
        name = "todo-check",
        agent = gatePipeline,
        systemPrompt = "The step is done when the unit test file exists and the suite passes.",
        userPrompt = "Focus on task 3.",
        userPromptPlacement = PumpStationGatewayPromptPlacement.BeforeHistory,
        historySource = PumpStationGatewayHistorySource.Summarized
    )
)

// Remove a named gateway
station.removeGateway("todo-check")

// Inspect the registered gateways
val gateways: Map<String, PumpStationGatewayConfig> = station.getGateways()
```

### Requesting an evaluation

```kotlin
// From developer code, a DITL hook or a custom harness agent
station.signalGateway("todo-check")

// Inspect the pending-request registry
val pending: Boolean = station.isGatewayRequested("todo-check")

// Discard every pending request without evaluating it
station.clearGatewayRequests()
```

A request may also travel on a `MultimodalContent`:

```kotlin
content.requestGateway("todo-check")
```

`MultimodalContent.gatewayRequests` is `@Transient`, so the request never crosses a serialization boundary. Because the field is a constructor property, `MultimodalContent.copy()` carries it forward. The dispatch agent can request a gate too, by emitting `"gatewayRequest": "todo-check"` in its `PathRequest` JSON.

The pending-request registry lives on the station, outside the serialized task state, so it survives `P2PInit` and is not part of a snapshot or resume. A nested station keeps its own registry.

### Stages

```kotlin
// Set the ordered stage sequence
station.setGatewayStages(
    listOf(
        PumpStationGatewayStage(
            name = "tests",
            gateway = "todo-check",
            onEnter = listOf(PumpStationStageAction.SetVisiblePaths(listOf("write-tests")))
        ),
        PumpStationGatewayStage(
            name = "implementation",
            gateway = "todo-check",
            onEnter = listOf(
                PumpStationStageAction.SetVisiblePaths(listOf("implement")),
                PumpStationStageAction.SetHarnessAgentEnabled("reviewer", true)
            )
        )
    )
)

// Inspect the stage sequence and the active stage
val stages: List<PumpStationGatewayStage> = station.getGatewayStages()
val activeIndex: Int = station.getGatewayStageIndex()
```

Stage 0 is active from the start: its `onEnter` actions are applied when the harness initializes. A stage advances when its gating gateway returns `complete = true`; with `gateBlocking = false` the gate is advisory and the stage advances regardless.

### DSL

The gateway system is also available from the builder:

```kotlin
pumpStation {
    gateway("todo-check") {
        agent = gatePipeline
        systemPrompt = "The step is done when the unit test file exists and the suite passes."
    }
    gatewayStage("implementation") {
        gateway = "todo-check"
        setVisiblePaths("implement")
        enableHarnessAgent("reviewer")
    }
}
```

See [PumpStation Gateway](../core-concepts/pumpstation-gateway.md) for the trigger model, the verdict contract and the stage reconfiguration actions.


## Cross-References

- **[PumpStation Gateway](../core-concepts/pumpstation-gateway.md)** — The gateway agent, the stage model, and the harness reconfiguration
- **[PumpStation Container Doc](../containers/pumpstation.md)** — Architecture, execution flow, design philosophy
- **[PumpStation Async Substrate](../containers/pumpstation.md#async-substrate)** — Thread-safety guarantees, drain ordering, cancellation lifecycle for async paths and agents
- **[PumpStation Magic Contracts](../core-concepts/pumpstation-magic-contracts.md)** — JSON schemas, parsers, default prompts
- **[PumpStation Models API](pumpstation-models.md)** — Sealed events, enums, data classes
- **[TPipe-Defaults Package](tpipe-defaults-package.md#pumpstationdefaults)** — `PumpStationDefaults.withOpenRouter` factory
- **[P2P Interface](p2p-interface.md)** — P2P contract for TPipe containers
- **[KillSwitch](../core-concepts/killswitch.md)** — Token limit enforcement

---

**Next:** [PumpStation Models API →](pumpstation-models.md)
