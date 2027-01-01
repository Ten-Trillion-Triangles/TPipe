package com.TTT.Pipeline

import com.TTT.Context.ConverseData
import com.TTT.Context.ConverseHistory
import com.TTT.Context.ContextWindow
import com.TTT.Context.MiniBank
import com.TTT.Debug.TraceConfig
import com.TTT.Debug.TraceDetailLevel
import com.TTT.Debug.TraceFormat
import com.TTT.Enums.PumpStationForceTarget
import com.TTT.Enums.PumpStationGatewayHistorySource
import com.TTT.Enums.PumpStationGatewayPromptPlacement
import com.TTT.Enums.PumpStationGatewaySetting
import com.TTT.Enums.PumpStationGoalHistorySource
import com.TTT.Enums.PumpStationHistoryTransport
import com.TTT.Enums.PumpStationLatestContentPosition
import com.TTT.P2P.KillSwitch
import com.TTT.P2P.KillSwitchContext
import com.TTT.P2P.P2PInterface
import com.TTT.Pipe.MultimodalContent
import com.TTT.PipeContextProtocol.PcpContext
import kotlinx.coroutines.runBlocking
import kotlin.reflect.KFunction

/**
 * DSL marker annotation to restrict nested builder scopes so memory, path, and
 * dispatcherRules blocks do not leak methods into one another.
 */
@DslMarker
annotation class PumpStationDslMarker

/**
 * Sealed class representing the state machine stages for type-safe PumpStation DSL building.
 *
 * - [Initial]   : Nothing configured yet
 * - [HasPaths]  : At least one path { } has been called
 * - [Ready]     : All required and optional configuration is complete (build() available)
 */
sealed class PumpStationStage
{
    object Initial   : PumpStationStage()
    object HasPaths : PumpStationStage()
    object Ready      : PumpStationStage()
}

//=========================================PumpStationBuilder========================================================

/**
 * Root PumpStation DSL builder. Generic over the current configuration stage so
 * [build] can only be called once at least one path has been declared. Mirrors
 * [com.TTT.Pipeline.ManifoldBuilder]'s pattern from [ManifoldDsl.kt].
 *
 * @param name Unique name for this PumpStation instance.
 */
@PumpStationDslMarker
class PumpStationBuilder<S : PumpStationStage> @PublishedApi internal constructor(val name: String)
{
//=========================================Tracing Configuration===================================================

    /**
     * Optional tracing configuration. Set via the `tracing { }` DSL block; applied to the built
     * station in [PumpStationBuilder.build]. Null when the user did not configure tracing.
     */
    var tracingConfiguration: TraceConfig? = null

    /**
     * Optional kill switch configuration. Set via the `killSwitch { }` DSL block; applied to
     * the built station in [build] (before path registration so propagation
     * to [com.TTT.Pipeline.PathObject] happens up front). Null when the user did not configure
     * a kill switch.
     */
    var killSwitchConfiguration: KillSwitch? = null

    /**
     * Optional compaction configuration. Set via the `compaction { }` DSL block;
     * applied to the built station in [build] (after the station is constructed
     * but before path registration, so per-path compaction settings see the
     * configured values). Null when the developer did not configure compaction.
     */
    var compactionConfiguration: CompactionBlock? = null

    /**
     * Optional steering configuration. Set via the `steeringPolicy { }` DSL block;
     * applied to the built station in [build] by constructing a [PumpStationSteeringService]
     * from this configuration and passing it to the [PumpStation] constructor.
     * Null when the user did not configure steering.
     */
    var steeringConfiguration: PumpStationSteeringConfiguration? = null

    /**
     * Configuration captured from the `interruptPolicy { ... }` DSL block.
     * Null when the user did not configure interrupts. Applied at construction
     * time by seeding [PumpStationInterruptService].
     */
    var interruptConfiguration: PumpStationInterruptConfiguration? = null

    /**
     * Configuration captured from the `waitPolicy { ... }` DSL block.
     * Null when the user did not configure a wait / join mode. Applied at
     * construction time by constructing a [PumpStationWaitService], passing it
     * to the [PumpStation] constructor, and forwarding
     * [joinAllPathsOnMultiDispatch] / [defaultTimeoutMs] through the fluent
     * setters.
     */
    var waitConfiguration: PumpStationWaitConfiguration? = null

    /**
     * Force configuration captured from the `forcePolicy { }` DSL block. The declared
     * targets are armed as one-shot forces on the built station at construction time.
     * Null when the user did not configure any force flags.
     */
    var forceConfiguration: PumpStationForceConfiguration? = null

    /** Optional stable implementation guidance for the station control agents. */
    var implementationPlan: String? = null

    /** Optional ContextBank todo-list page key for dispatch prompt injection. */
    var todoPageKey: String? = null

    /** Placement target for automatic todo-list injection; defaults to a prefix-cache-safe target. */
    var todoInjectionPoint: com.TTT.Enums.TodoInjectionPoint = com.TTT.Enums.TodoInjectionPoint.AfterUserPromptWithConverse

    /** Optional custom instructions accompanying injected todo lists. */
    var todoListInstructions: String = ""

//=========================================Agent Assignments=========================================================

    /**
     * Optional judge agent that evaluates if the harness task is complete.
     * If not present, must receive explicit pass/terminate signals.
     */
    var judgeAgent: P2PInterface? = null

    /**
     * REQUIRED: Agent that evaluates what the next steps in the harness need to be
     * and dispatches calls to the appropriate paths.
     */
    var dispatchAgent: P2PInterface? = null

    /**
     * Dispatch contract shape for this station. Defaults to
     * [com.TTT.Pipeline.PathExecutionShape.SinglePath] (preserves the
     * pre-existing dispatch JSON contract). Set to
     * [com.TTT.Pipeline.PathExecutionShape.MultiPath] to switch to the
     * multi-path dispatch contract where the dispatch LLM emits a
     * [com.TTT.Pipeline.PathRequestList] and the harness fans the list out
     * via the existing async substrate.
     *
     * DSL usage follows the assignment pattern used elsewhere in this
     * builder (e.g. `judgeAgent = ...`, `dispatchAgent = ...`):
     *
     *     pumpStation("example") {
     *         judgeAgent = Pipeline()
     *         dispatchAgent = Pipeline()
     *         pathExecutionShape = PathExecutionShape.MultiPath
     *         path("noop") { ... }
     *     }
     *
     * The assignment must precede any `path(...)` call because `path()`
     * promotes the Initial-stage builder and the promoted builder copies
     * the value of `pathExecutionShape` at promotion time.
     */
    var pathExecutionShape: PathExecutionShape = PathExecutionShape.SinglePath

    /**
     * Optional agent that can intervene with path calls, enforcing correct behavior
     * and providing nudges/hints to steer the dispatch and judge agents.
     */
    var interventionAgent: P2PInterface? = null

    /**
     * Optional background lorebook agent invoked to update the lorebook
     * of the PumpStation internal context window/minibank.
     */
    var lorebookAgent: P2PInterface? = null

    /**
     * Optional background agent to generate summaries of events for compaction
     * and turn history drop-off.
     */
    var summaryAgent: P2PInterface? = null

    /**
     * Optional goal agent. Scans work done by the harness once in exit state.
     * Fires [MultimodalContent.terminatePipeline] to signal failure and force resume.
     */
    var goalAgent: P2PInterface? = null

    /**
     * Optional agent that fires after the goal agent passes (or when no goal
     * agent is configured and the harness is exiting through [runExitFlow]).
     * Receives the harness's pruned [turnHistory] (the same view judge/dispatch
     * see) as its input — not the goal agent's output. The goal agent's job is
     * to loop back and update turn history on compliance failure; the post-goal
     * surface needs the full run context to do its work (schema enforcement,
     * output shaping, cross-turn reasoning). May set
     * [MultimodalContent.terminatePipeline] on its result to signal failure.
     * Fires on every successful exit through [runExitFlow] — broad coverage
     * including the no-goal-agent and passPipeline-routed paths — but NOT on
     * the [PumpStationExitReason.GoalValidationFailed] failure-exhaustion halt
     * path or the [MultimodalContent.terminatePipeline] direct halt path.
     * Output becomes the harness's final deliverable; a non-passing agent
     * halts the harness with [PumpStationExitReason.JudgeComplete] (does NOT
     * re-loop — post-success-only semantic).
     *
     * Path output is NOT in the inline history by default; if your post-goal
     * agent needs the path's actual [MultimodalContent], read it from
     * `taskState.lastPathResult` inside a [postGoalFunction] lambda.
     */
    var postGoalAgent: P2PInterface? = null

    /**
     * Optional agent that fires prior to starting the harness.
     * Used for any initial setup or state handling.
     */
    var preInitAgent: P2PInterface? = null

    /**
     * DITL agent invoked to check path safety when a path is medium or high risk.
     */
    var pathSafetyAgent: P2PInterface? = null

    /**
     * Proactive health monitoring agent. Fires before judge based on
     * [healthAgentTurnInterval] or [healthAgentErrorRatioThreshold].
     */
    var healthAgent: P2PInterface? = null

    /**
     * Builder function for [judgeAgent] - creates a fresh instance per harness invocation.
     */
    var judgeAgentBuilderFunction: (suspend (PumpStation) -> Pipeline)? = null

    /**
     * Builder function for [dispatchAgent] - creates a fresh instance per harness invocation.
     */
    var dispatchAgentBuilderFunction: (suspend (PumpStation) -> Pipeline)? = null

    /**
     * Builder function for [interventionAgent] - creates a fresh instance per harness invocation.
     */
    var interventionAgentBuilderFunction: (suspend (PumpStation) -> P2PInterface)? = null

    /**
     * Builder function for [lorebookAgent] - creates a fresh instance per harness invocation.
     */
    var lorebookAgentBuilderFunction: (suspend (PumpStation) -> P2PInterface)? = null

    /**
     * Builder function for [summaryAgent] - creates a fresh instance per harness invocation.
     */
    var summaryAgentBuilderFunction: (suspend (PumpStation) -> P2PInterface)? = null

    /**
     * Builder function for [goalAgent] - creates a fresh instance per harness invocation.
     */
    var goalAgentBuilderFunction: (suspend (PumpStation) -> P2PInterface)? = null

    /**
     * Builder function for [postGoalAgent] - creates a fresh instance per harness
     * invocation. When non-null, this overrides any value set via [setPostGoalAgent].
     *
     * @see [postGoalAgent]
     */
    var postGoalAgentBuilderFunction: (suspend (PumpStation) -> P2PInterface)? = null

    /**
     * Builder function for healthAgent - creates fresh instance each invocation.
     */
    var healthAgentBuilderFunction: (suspend (PumpStation) -> P2PInterface)? = null

    /**
     * Fire healthAgent every N turns. null = disabled.
     */
    var healthAgentTurnInterval: Int? = null

    /**
     * Fire healthAgent when error ratio exceeds threshold. null = disabled.
     */
    var healthAgentErrorRatioThreshold: Double? = null

    /**
     * Concurrency mode: Blocking (judge waits) or Async (judge fires immediately).
     */
    var healthAgentConcurrencyMode: PumpStationConcurrencyMode? = null

    /**
     * Optional generic trigger predicate for [healthAgent]. Returning a non-null
     * trigger reason wakes the health agent; null leaves it dormant unless another
     * built-in trigger fires.
     */
    var healthTriggerFunction: (suspend (PumpStation) -> String?)? = null

    /**
     * Optional hook invoked before serializing [HealthContext] for [healthAgent].
     */
    var preHealthContextFunction: (suspend (HealthContext, PumpStation) -> HealthContext)? = null

    /**
     * Optional hook invoked after parsing [HealthReport] and before emitting
     * [HealthCheckCompleted] or acting on `terminateHarness`.
     */
    var postHealthCheckFunction: (suspend (HealthReport, PumpStation) -> HealthReport)? = null

    /**
     * Optional configuration for proactive path-call loop detection that wakes
     * [healthAgent] (or injects append-only steering when [PathLoopAction.SteerDirectly]).
     * Null disables built-in path-call loop detection.
     */
    var pathLoopDetectionConfig: PumpStationPathLoopDetectionConfig? = null

    /**
     * Harness agent slots. The DSL `harnessAgent { }` and `harnessAgentBuilder { }`
     * blocks append to this list. Captured here, applied to the station in [build].
     */
    internal val harnessAgentSlots: MutableList<HarnessAgentSlot> = mutableListOf()

    /**
     * The named gateways registered through [gateway]. Carried forward when a path block
     * promotes the builder, so a gateway declared before the first path survives.
     */
    internal val gatewayConfigs: MutableList<PumpStationGatewayConfig> = mutableListOf()

    /**
     * The ordered gateway stage sequence registered through [gatewayStage].
     */
    internal val gatewayStageDefinitions: MutableList<PumpStationGatewayStage> = mutableListOf()

//=========================================Configuration============================================================

    /**
     * Persona / personality string. Injected into the judge and dispatch system prompts
     * ahead of every other instruction so the agent prioritises the persona.
     */
    var personality: String = ""

    /**
     * Treated as the "system prompt" for the harness.
     * Injected after core harness system instructions.
     */
    var systemTask: String = ""

    /**
     * User guidelines the judge and dispatch agents should follow.
     * Where traditional "skills" in other harnesses would be injected.
     */
    var userGuidelines: String = ""

    /**
     * Initial user prompt sent to the harness via MultimodalContent input
     * or P2P executeLocal invocation.
     */
    var entryUserPrompt: String = ""

    /**
     * Maximum harness turns before forced exit (`<= 0` disables the cap for unlimited turns).
     * Delegating alias for [maxTurns]; the harness loop reads the canonical [maxTurns] field,
     * so writing this var has the same effect as writing [maxTurns].
     * Kept as a top-level DSL var so existing pumpStation blocks using
     * `maxHarnessTurns = N` continue to work.
     */
    var maxHarnessTurns: Int
        get() = maxTurns
        set(value) { maxTurns = value }

    /**
     * Controls when the judge agent runs. Defaults to [PumpStationJudgeRunMode.Always] (judge fires
     * every turn). Set to [PumpStationJudgeRunMode.FlagTriggered] to skip the judge except on turns
     * where the dispatch agent (or any code holding a [PumpStation] reference) has called
     * [PumpStation.requestJudgeNextTurn].
     *
     * Trade-off: in `FlagTriggered` mode, [maxTurns] is the only turn-count safety net if the dispatch
     * never signals - set it conservatively, or pair unlimited turns (`<= 0`) with a [KillSwitch]
     * and reliable exit path.
     */
    var judgeRunMode: PumpStationJudgeRunMode = PumpStationJudgeRunMode.Always

    /**
     * When true (default), the judge phase is skipped on turn 0 and the harness proceeds
     * directly to dispatch. The judge LLM gets a verdict vote starting on turn 1, after at
     * least one path has run and produced real output.
     *
     * Prevents the live-judge failure mode where the judge LLM sees the pre-dispatch state
     * (system task + user prompt with no paths yet) and hallucinates `isComplete=true` based
     * on an imagined brief. Without this guard the harness short-circuits before any path
     * ever runs and the loop is permanently broken.
     *
     * Set to false to restore the legacy "judge fires on every turn including turn 0" behavior.
     * Has no effect when [judgeRunMode] is [PumpStationJudgeRunMode.FlagTriggered] — that
     * mode's `no_flag_set` skip takes precedence.
     */
    var skipJudgeOnFirstTurn: Boolean = true

    /**
     * Maximum number of concurrent background agents.
     * Excess requests are queued and batched.
     */
    var maxConcurrentBackgroundAgents: Int = 3

    /**
     * When true, async paths are appended to turnHistory on completion. The
     * default is true. Per-path opt-out is available via the path builder's
     *  property.
     */
    var asyncPathsAppendToTurnHistory: Boolean = true

    /**
     * When true, async harness agents are appended to turnHistory on
     * completion. The default is false (fire-and-forget). Per-slot opt-in is
     * available via the harness agent builder's  property.
     */
    var asyncAgentsAppendToTurnHistory: Boolean = false

    /**
     * Optional grace period (milliseconds) given to in-flight async coroutines
     * after runFinalizationPhase before the station cancels its async scope.
     * When null (the default), the cancel is unbounded and long-running async
     * work is not artificially timeboxed. Set this to a value that matches the
     * worst-case LLM round-trip plus safety margin when a hard upper bound is
     * required.
     */
    var asyncJobGracePeriodMs: Long? = null

    /**
     * When true, async work runs on a station-scoped CoroutineScope that is
     * cancelled at the end of executeLocal. The default is true. Set to false
     * to fall back to the pre-substrate GlobalScope fire-and-forget behavior.
     */
    var asyncJobsScopedToStation: Boolean = true

    /**
     * Maximum number of concurrent foreground agents spawned by path calls
     * or by the dispatch agent.
     */
    var maxConcurrentForegroundAgents: Int = 3

    /**
     * Number of turns to wait before firing foreground agents.
     * Allows customizing speed, time, and token costs.
     */
    var foregroundTurnInterval: Int = 0

    /**
     * Number of turns to wait before firing background agents.
     * Allows customizing frequency of background agents.
     */
    var backgroundTurnInterval: Int = 5

    /**
     * Optional turn interval for [lorebookAgent]. When null, falls back to
     * [backgroundTurnInterval]. Values `<= 0` disable periodic runs.
     */
    var lorebookTurnInterval: Int? = null

    /**
     * Optional turn interval for [summaryAgent]. When null, falls back to
     * [backgroundTurnInterval]. Values `<= 0` disable periodic runs.
     */
    var summaryTurnInterval: Int? = null

    /**
     * Default memory management mode. Defaults to Compaction.
     */
    var memoryManagementMode: PumpStationMemoryManagementMode = PumpStationMemoryManagementMode.Compaction

    /**
     * % filled ratio of available context window space before triggering compaction.
     */
    var compactionThreshold: Double = 0.8

    /**
     * Default strategy for compaction if compaction is enabled.
     */
    var compactionStrategy: PumpStationCompactionStrategy = PumpStationCompactionStrategy.Whole

    /**
     * Master switch for the optional SafePrune phase. Defaults to false — feature is
     * fully opt-in.
     */
    var safePruneEnabled: Boolean = false

    /**
     * Minimum turnHistory size required for SafePrune to fire on a given turn.
     */
    var safePruneSizeThreshold: Int = 30

    /**
     * Number of most-recent entries that SafePrune strategies must NOT mutate.
     */
    var safePruneProtectRecentN: Int = 3

    /**
     * Window size for the DeduplicateByHash strategy.
     */
    var safePruneHashWindow: Int = 10

    /**
     * Maximum tool-response text length before StripLongToolArguments replaces it.
     */
    var safePruneMaxToolArgLength: Int = 2000

    /**
     * Per-strategy enable flags. Edited by [enableSafePruneStrategy] / [disableSafePruneStrategy].
     */
    internal val safePruneEnabledStrategies: MutableSet<SafePruneStrategy> = mutableSetOf()

    /**
     * Per-strategy policy overrides at the builder level. Empty by default.
     */
    internal val safePruneStrategyPolicies: MutableMap<SafePruneStrategy, SafePrunePolicy> = mutableMapOf()

    /**
     * Per-strategy dry-run flags at the builder level. Empty by default.
     */
    internal val safePruneStrategyDryRun: MutableSet<SafePruneStrategy> = mutableSetOf()

    /**
     * Enable a SafePrune strategy at the builder level.
     */
    fun enableSafePruneStrategy(strategy: SafePruneStrategy)
    {
        safePruneEnabledStrategies.add(strategy)
    }

    /**
     * Disable a SafePrune strategy at the builder level.
     */
    fun disableSafePruneStrategy(strategy: SafePruneStrategy)
    {
        safePruneEnabledStrategies.remove(strategy)
    }

    /**
     * Replace the entire enabled-strategy set at the builder level.
     */
    fun setSafePruneStrategies(strategies: Set<SafePruneStrategy>)
    {
        safePruneEnabledStrategies.clear()
        safePruneEnabledStrategies.addAll(strategies)
    }

    /**
     * Set a per-strategy policy override at the builder level. Pass null to clear.
     */
    fun setSafePruneStrategyPolicy(strategy: SafePruneStrategy, policy: SafePrunePolicy?)
    {
        if (policy == null) safePruneStrategyPolicies.remove(strategy)
        else safePruneStrategyPolicies[strategy] = policy
    }

    /**
     * Enable or disable dry-run mode for a single strategy at the builder level.
     */
    fun setSafePruneStrategyDryRun(strategy: SafePruneStrategy, dryRun: Boolean)
    {
        if (dryRun) safePruneStrategyDryRun.add(strategy)
        else safePruneStrategyDryRun.remove(strategy)
    }

    /**
     * Enable or disable dry-run mode for every strategy at once.
     */
    fun setSafePruneStrategyDryRunAll(dryRun: Boolean)
    {
        if (dryRun) safePruneStrategyDryRun.addAll(SafePruneStrategy.entries)
        else safePruneStrategyDryRun.clear()
    }

    /**
     * Maximum number of ConverseHistory elements in turn history.
     * Excess elements are popped from the stack.
     */
    var maxTurnHistorySize: Int = 50

    /**
     * Maximum number of turns the harness loop will run end-to-end. This is
     * the canonical loop-guard setter; the harness loop in
     * [com.TTT.Pipeline.PumpStationLoop.runHarnessLoop] reads the corresponding
     * [PumpStation.maxTurnsInternal] and terminates with
     * [PumpStationError.MaxTurnsExceeded] / [PumpStationExitReason.MaxTurnsHit]
     * when `maxTurns > 0` and the cap is hit. Passing `<= 0` (e.g., `0`) disables
     * the turn cap (unlimited turns; pair with a [KillSwitch] and exit signal).
     * [maxHarnessTurns] is a delegating alias for symmetry.
     */
    var maxTurns: Int = 50

    /**
     * Overall concurrency mode applied across the harness's spawn decisions.
     * Mirrors [PumpStation.setConcurrencyMode].
     */
    var concurrencyMode: PumpStationConcurrencyMode? = null

    /**
     * Maximum number of consecutive goal-evaluation failures before the
     * harness gives up on the current task. Defaults to 3.
     */
    var maxGoalFailAttempts: Int = 3

    /**
     * Maximum number of raw turn history entries to retain, or null to
     * disable the cap. Distinct from the ConverseHistory turn history cap.
     */
    var maxRawTurnHistorySize: Int? = null

    /** History representation supplied to PumpStation agents. */
    var historyTransport: PumpStationHistoryTransport = PumpStationHistoryTransport.ContextOnly

    /** History source supplied to the goal-validation agent. */
    var goalHistorySource: PumpStationGoalHistorySource = PumpStationGoalHistorySource.Curated

    /** Whether latest prior agent output is injected into dispatch text. */
    var latestContentInjectionEnabled: Boolean = true

    /** Location of latest prior agent output in dispatch text. */
    var latestContentPosition: PumpStationLatestContentPosition = PumpStationLatestContentPosition.Suffix

    /** Whether exact latest-output duplicates in turn history are suppressed. */
    var deduplicateLatestContentAgainstHistory: Boolean = true

    /** Whether MultiPath dispatches and drained async results carry explicit call/result attribution. */
    var recordMultiPathCallAttribution: Boolean = false

    /** Whether streaming callbacks propagate into internal control and background agents. */
    var streamInternalControlAgents: Boolean = true

    /**
     * Threshold (0.0-1.0) of context window utilization that triggers
     * blowout detection. Defaults to 0.9 (90%).
     */
    var blowoutThreshold: Double = 0.9

    /**
     * Timeout in milliseconds for memory update operations. Defaults to 30s.
     */
    var memoryUpdateTimeoutMs: Long = 30_000L

    /**
     * Maximum number of blowout recovery attempts before forced halt.
     * Defaults to 3.
     */
    var maxBlowoutRecoveries: Int = 3

    /**
     * Maximum number of tokens allowed in a repair/regeneration prompt.
     * Defaults to 500.
     */
    var maxRepairPromptTokens: Int = 500

    /**
     * If true, throw error and exit PumpStation when dispatch agent generates invalid JSON
     * for a path request. This property delegates to [failurePolicy] so the DSL
     * and runtime share one authoritative value.
     */
    var stopHarnessOnInvalidPathRequest: Boolean
        get() = failurePolicy.stopHarnessOnInvalidPathRequest
        set(value) { failurePolicy.stopHarnessOnInvalidPathRequest = value }

    /**
     * If true, the dispatch LLM must commit a non-null
     * [PathRequest.pathSelectionRationale] on every dispatch turn.
     * A blank/null rationale causes the harness to append a soft Hint
     * to the next-turn dispatch history (no hard dispatch failure).
     */
    var requirePathSelectionRationale: Boolean = true

    /** Whether raw rejected output appears in future-agent turn-history notices. */
    var retainRejectedDispatchOutputInTurnHistory: Boolean
        get() = failurePolicy.retainRejectedDispatchOutputInTurnHistory
        set(value) { failurePolicy.retainRejectedDispatchOutputInTurnHistory = value }

    /** Whether raw rejected output is included in the immediate repair prompt. */
    var includeRejectedDispatchOutputInRepairPrompt: Boolean
        get() = failurePolicy.includeRejectedDispatchOutputInRepairPrompt
        set(value) { failurePolicy.includeRejectedDispatchOutputInRepairPrompt = value }

    /** Whether path input parameters are normalized against `pathSchema` before execution. */
    var normalizePathInputParameters: Boolean
        get() = failurePolicy.normalizePathInputParameters
        set(value) { failurePolicy.normalizePathInputParameters = value }

    /**
     * Whether unambiguous fuzzy parameter matching also allows trailing whole-token
     * (suffix) matches (e.g., `name` -> `symbolName`). Defaults to `false` (prefix-only
     * whole-token and tight Levenshtein matching).
     */
    var allowFuzzySuffixParamMatch: Boolean
        get() = failurePolicy.allowFuzzySuffixParamMatch
        set(value) { failurePolicy.allowFuzzySuffixParamMatch = value }

    /**
     * Failure recovery policy for common failure modes.
     */
    var failurePolicy: PumpStationFailurePolicy = PumpStationFailurePolicy()

//=========================================Loop Guards==============================================================

    /**
     * Maximum consecutive dispatch turns that can select the same path.
     * Null disables the guard. The guard is opt-in: set this explicitly when a
     * station should police repeated path selection.
     */
    var maxConsecutiveSamePath: Int? = null

    /**
     * Maximum total dispatch calls allowed per specific path.
     * null means unlimited.
     */
    var maxTotalPathCallsPerPath: Int? = null

    /**
     * Loop guard: maximum consecutive dispatches of unregistered path names
     * before halting with [PumpStationExitReason.LoopGuardTripped]. Null
     * (the default) preserves today's unbounded behavior — the harness
     * will keep retrying a non-existent path until the turn budget exhausts.
     */
    var maxConsecutiveUnknownPaths: Int? = null

    /**
     * Loop guard: maximum consecutive turns where dispatch fails before halting
     * with [PumpStationExitReason.Error] and
     * [PumpStationError.DispatchJsonRepairFailed]. Null (the default)
     * preserves existing unbounded behavior.
     */
    var maxConsecutiveDispatchFailures: Int? = null

    /**
     * Policy for how the harness responds when [maxTotalPathCallsPerPath] is exceeded.
     */
    var pathLimitExceededPolicy: PathLimitExceededPolicy = PathLimitExceededPolicy.Skip

    /**
     * Optional DITL function invoked when [maxTotalPathCallsPerPath] is exceeded.
     * Allows dynamic runtime policy instead of static [PathLimitExceededPolicy].
     */
    var pathLimitExceededFunction: (suspend (PathObject, String, PumpStation) -> PathLimitExceededResult)? = null

    /**
     * When false, the harness will not auto-inject the JSON-contract wrapper around
     * the judge agent's system prompt. Defaults to true.
     */
    var judgeJsonContractEnabled: Boolean = true

    /**
     * When false, the harness will not require a JSON contract verdict from the
     * path safety agent. Defaults to true.
     */
    var pathSafetyJsonContractEnabled: Boolean = true

//=========================================Reserve Paths & External Context=========================================

    /**
     * Paths stored in reserve are loaded into dispatch agent's system prompt dynamically.
     * Useful for keeping token costs under control.
     */
    val reservePaths: MutableMap<String, PathObject> = mutableMapOf()

    /**
     * External context provider called each dispatch turn to supply additional
     * context to the reserve path reveal predicate.
     */
    var externalContextProvider: ((PumpStationTaskState) -> MutableMap<String, Any>)? = null

//=========================================Pause Phases=============================================================

    /**
     * Phase boundaries at which the harness can pause for external inspection/intervention.
     * Populated by the `pause { }` DSL block; applied in [build] via
     * [PumpStation.pauseAt].
     */
    internal val pausePhases: MutableSet<PumpStationPausePhase> = mutableSetOf()

//=========================================System Prompts==========================================================

    /**
     * Custom judge system prompt. When set, replaces the harness default
     * judge prompt and disables the auto-injected JSON contract wrapper.
     */
    var judgeSystemPrompt: String? = null

    /**
     * Custom dispatch system prompt. When set, replaces the harness default
     * dispatch prompt.
     */
    var dispatchSystemPrompt: String? = null

    /**
     * Custom path-safety system prompt. When set, replaces the harness default
     * path-safety prompt and disables the auto-injected JSON contract wrapper.
     */
    var pathSafetySystemPrompt: String? = null

    /**
     * Custom health-agent system prompt.
     */
    var healthSystemPrompt: String? = null

    /**
     * Custom lorebook-agent system prompt.
     */
    var lorebookSystemPrompt: String? = null

    /**
     * Custom goal-agent system prompt.
     */
    var goalSystemPrompt: String? = null

//=========================================Event Observers=========================================================

    /**
     * Synchronous observer for every [PumpStationEvent] emitted by the harness.
     * Primarily intended for test observability.
     */
    var eventObserver: ((PumpStationEvent) -> Unit)? = null

//=========================================DITL Hooks===============================================================

    /**
     * DITL function invoked at the very beginning of harness runtime.
     * Activates prior to any action or state. Allows inspection and formatting
     * of the input content object.
     */
    var preInitFunction: (suspend (MultimodalContent, PumpStation) -> MultimodalContent)? = null

    /**
     * Pre-validation DITL call for the judge agent.
     * Allows context adjustment prior to the LLM call.
     */
    var preValidationJudgeFunction: (suspend (MultimodalContent, MiniBank, PumpStation) -> MiniBank)? = null

    /**
     * DITL function invoked just after the judge agent returns. Allows the
     * developer to transform the verdict (or replace it) before the harness loop
     * decides what to do next.
     */
    var postJudgeFunction: (suspend (MultimodalContent, PumpStation) -> MultimodalContent)? = null

    /**
     * Pre-validation DITL call for the dispatch agent.
     * Invoked prior to running the dispatch agent.
     */
    var preValidationDispatchFunction: (suspend (MultimodalContent, ContextWindow, MiniBank, PumpStation) -> MiniBank)? = null

    /**
     * DITL function invoked just prior to the judge agent.
     * Allows developer to decide to shut down and end the harness loop based on logic.
     */
    var preInvokeFunction: (suspend (ContextWindow, MiniBank, PumpStation) -> Boolean)? = null

    /**
     * DITL function invoked when a path request is made to a high risk path
     * or if a DITL agent at medium risk found issues.
     * Allows graceful handling of human input or other intervention.
     */
    var pathSafetyFunction: (suspend (PathObject, String, PumpStation) -> Boolean)? = null

    /**
     * DITL function invoked after the dispatch agent has generated its path output.
     */
    var postGenerateFunction: (suspend (MultimodalContent, PumpStation) -> P2PInterface)? = null

    /**
     * DITL function invoked after the path has fully executed.
     * If false, an error occurs and recovery is attempted.
     */
    var pathValidationFunction: (suspend (MultimodalContent, PumpStation) -> Boolean)? = null

    /**
     * DITL function to allow content transformation after path execution
     * and just before results are injected into harness history.
     */
    var pathTransformationFunction: (suspend (MultimodalContent, PumpStation) -> MultimodalContent)? = null

    /**
     * DITL function that executes after memory agents complete a memory update task.
     */
    var postMemoryFunction: (suspend (MultimodalContent, PumpStation) -> MultimodalContent)? = null

    /**
     * DITL function that fires immediately before a memory agent's output is written to
     * persistent memory. Return the write to apply (possibly modified) or null to reject it.
     */
    var preMemoryFunction: (suspend (proposal: MemoryWriteProposal, PumpStation) -> MemoryWriteProposal?)? = null

    /**
     * DITL function that fires when a memory blowout has been detected.
     * Allows developer intervention before compaction triggers.
     */
    var preCompactionFunction: (suspend (MultimodalContent, ConverseData, ConverseHistory, PumpStation) -> MultimodalContent)? = null

    /**
     * DITL function that fires after a TPipe emergency compaction/memory event happens.
     */
    var postCompactionFunction: (suspend (MultimodalContent, ConverseHistory, PumpStation) -> MultimodalContent)? = null

    /**
     * DITL function that fires when the context window is truncated to make room.
     * Allows the developer to react before the harness loop continues.
     */
    var onContextTruncated: (suspend (wasTruncated: Boolean, remainingFreeSpace: Int) -> Unit)? = null

    /**
     * DITL function fired after the goal agent passes (or when no goal agent is
     * configured and the harness is exiting through [runExitFlow]). Synchronous
     * transformation: receives the harness's pruned [turnHistory] content (the
     * same input [postGoalAgent] will see) and returns a possibly-modified
     * [MultimodalContent]. Precedes [postGoalAgent] when both are configured —
     * the agent receives the function's return value. Fires on every successful
     * exit through [runExitFlow] (broad coverage); does NOT fire on the
     * [PumpStationExitReason.GoalValidationFailed] failure-exhaustion halt path
     * or the [MultimodalContent.terminatePipeline] direct halt path.
     *
     * Use this lambda to read `taskState.lastPathResult` and inject the path's
     * actual output into the post-goal agent's input — the inline
     * [CONVERSATION HISTORY] block does not contain the path's
     * [MultimodalContent] directly (path execution stores a serialized form,
     * not the raw object).
     */
    var postGoalFunction: (suspend (MultimodalContent, PumpStation) -> MultimodalContent)? = null

    /**
     * DITL message hook invoked via [P2PInterface.sendMessage] to allow external applications
     * to send commands, signals, or adjustments into this PumpStation harness.
     */
    var messageFunction: (suspend (message: Any, harness: PumpStation) -> Any?)? = null

//=========================================Nested Blocks Storage====================================================

    internal val pathObjects: MutableMap<String, PathObject> = mutableMapOf()
    internal val dispatcherRules: MutableList<DispatcherRule> = mutableListOf()

//=========================================Nested Block Methods=====================================================

    /**
     * Configure memory management settings.
     */
    fun memory(block: MemoryBlock.() -> Unit)
    {
        val mb = MemoryBlock(this)
        mb.block()
    }

    /**
     * Configure history transport and latest-output placement.
     *
     * @param block Prompt configuration values to apply.
     */
    fun promptConfiguration(block: PromptConfigurationBlock.() -> Unit)
    {
        val targetBuilder = resolveActiveBuilder()
        val promptBlock = PromptConfigurationBlock(targetBuilder)
        promptBlock.block()
    }

    /** Configure stable implementation guidance for judge, dispatch, and goal agents. */
    fun implementationPlan(plan: String?): PumpStationBuilder<S>
    {
        val targetBuilder = resolveActiveBuilder()
        targetBuilder.implementationPlan = com.TTT.Pipe.normalizeImplementationPlan(plan)
        return this
    }

    /**
     * Declare a path that the dispatch agent can select.
     *
     * @param pathName Unique name for this path.
     * @param block Builder block that configures the path.
     * @return A [PumpStationBuilder] in the [PumpStationStage.Ready] stage - the
     *         stage the [build] call is gated to.
     */
    fun path(pathName: String, block: PathBlock.() -> Unit): PumpStationBuilder<PumpStationStage.Ready>
    {
        val pb = PathBlock(pathName, this)
        pb.block()
        pb.build()
        return promote()
    }

    /**
     * Declare a reserve path that can be dynamically revealed.
     *
     * @param pathName Unique name for this reserve path.
     * @param block Builder block that configures the reserve path.
     * @return A [PumpStationBuilder] in the [PumpStationStage.Ready] stage - the
     *         stage the [build] call is gated to.
     */
    fun reservePath(pathName: String, block: ReservePathBlock.() -> Unit): PumpStationBuilder<PumpStationStage.Ready>
    {
        val rpb = ReservePathBlock(pathName, this)
        rpb.block()
        rpb.build()
        return promote()
    }

    /**
     * Declare a [SuperPath] that bundles multiple contained paths behind a single
     * dispatchable path. The contained paths are reachable only through the [SuperPath]'s
     * query protocol (list / describe / invoke) or schema sniffing, so they never appear
     * in the dispatch menu individually — one stable menu line keeps the prompt cache
     * intact while the LLM discovers the inner paths across 1–2 turns.
     *
     * Use this in place of the reserve/reveal system when you want to keep related paths
     * grouped and avoid cache-breaks caused by revealing or hiding paths.
     *
     * @param pathName The [SuperPath]'s own name (the menu line the dispatch agent sees).
     * @param block Builder block that configures the [SuperPath] and its contained paths.
     * @return A [PumpStationBuilder] in the [PumpStationStage.Ready] stage - the
     *         stage the [build] call is gated to.
     */
    fun superPath(pathName: String, block: SuperPathBlock.() -> Unit): PumpStationBuilder<PumpStationStage.Ready>
    {
        val spb = SuperPathBlock(pathName, this)
        spb.block()
        spb.build()
        return promote()
    }

    /**
     * Configure dispatcher rules that govern path selection constraints.
     *
     * @param block Builder block that configures dispatcher rules.
     * @return This builder for method chaining.
     */
    fun dispatcherRules(block: DispatcherRulesBlock.() -> Unit): PumpStationBuilder<S>
    {
        val targetBuilder = resolveActiveBuilder()
        val drb = DispatcherRulesBlock(targetBuilder)
        drb.block()
        return this
    }

    /**
     * Configure tracing for the harness. The captured configuration is applied to the built station
     * via [build] so every emitted [PumpStationEvent] is mirrored into the
     * global [com.TTT.Debug.PipeTracer] for export and visualization.
     *
     * @param block Builder block that enables tracing and configures its detail level, format, and
     *              auto-export behavior.
     * @return This builder for method chaining.
     */
    fun tracing(block: PumpStationTracingDsl.() -> Unit): PumpStationBuilder<S>
    {
        val targetBuilder = resolveActiveBuilder()
        require(targetBuilder.tracingConfiguration == null) {
            "Tracing has already been configured for this PumpStation DSL."
        }
        val dsl = PumpStationTracingDsl()
        dsl.block()
        targetBuilder.tracingConfiguration = dsl.build()
        return this
    }

    /**
     * Configure a [KillSwitch] on the built [PumpStation]. The switch auto-enforces the
     * configured [KillSwitchBlock.inputTokenLimit] / [KillSwitchBlock.outputTokenLimit] in the
     * harness loop (mirrors [com.TTT.Pipeline.Manifold.checkKillSwitch]) and propagates to
     * every [com.TTT.Pipeline.PathObject] the station owns.
     *
     * @param block DSL block that configures limits and an optional trip callback.
     * @return This builder for method chaining.
     * @throws IllegalArgumentException if a kill switch has already been configured.
     */
    fun killSwitch(block: KillSwitchBlock.() -> Unit): PumpStationBuilder<S>
    {
        val targetBuilder = resolveActiveBuilder()
        require(targetBuilder.killSwitchConfiguration == null) {
            "KillSwitch has already been configured for this PumpStation DSL."
        }
        val dsl = KillSwitchBlock()
        dsl.block()
        targetBuilder.killSwitchConfiguration = dsl.build()
        return this
    }

    /**
     * Configure steering instructions. Inside the block, declare per-phase persistent
     * overlays and one-shot instructions. The configured rules are applied to the
     * built station as a [PumpStationSteeringService] at construction time.
     */
    fun steeringPolicy(block: SteeringPolicyBuilder.() -> Unit): PumpStationBuilder<S>
    {
        val targetBuilder = resolveActiveBuilder()
        val builder = SteeringPolicyBuilder()
        builder.block()
        targetBuilder.steeringConfiguration = builder.build()
        return this
    }

    /**
     * Configure interrupt instructions. Inside the block, declare per-phase
     * initial queue entries. The configured rules are applied to the built
     * station's [PumpStationInterruptService] at construction time.
     *
     * Example:
     * ```
     * pumpStation {
     *     interruptPolicy {
     *         initialQueue[BeforeJudge] = listOf(MultimodalContent(text = "preloaded"))
     *     }
     * }
     * ```
     */
    fun interruptPolicy(block: PumpStationInterruptPolicyBuilder.() -> Unit): PumpStationBuilder<S>
    {
        val targetBuilder = resolveActiveBuilder()
        val builder = PumpStationInterruptPolicyBuilder()
        builder.block()
        targetBuilder.interruptConfiguration = builder.build()
        return this
    }

    /**
     * Configure wait / join mode. Inside the block, declare whether a
     * MultiPath dispatch should join on all in-flight paths
     * ([WaitPolicyBuilder.joinAllPathsOnMultiDispatch]) and the default
     * timeout for joins / [PumpStation.waitUntil] calls
     * ([WaitPolicyBuilder.defaultTimeoutMs]). The configured policy is applied
     * to the built station as a [PumpStationWaitService] at construction time.
     *
     * Example:
     * ```
     * pumpStation {
     *     pathExecutionShape = PathExecutionShape.MultiPath
     *     waitPolicy {
     *         joinAllPathsOnMultiDispatch = true
     *         defaultTimeoutMs = 30_000
     *     }
     * }
     * ```
     */
    fun waitPolicy(block: WaitPolicyBuilder.() -> Unit): PumpStationBuilder<S>
    {
        val targetBuilder = resolveActiveBuilder()
        require(targetBuilder.waitConfiguration == null) {
            "waitPolicy { } has already been configured for this PumpStation DSL."
        }
        val builder = WaitPolicyBuilder()
        builder.block()
        targetBuilder.waitConfiguration = builder.build()
        return this
    }

    /**
     * Configure force flags. Inside the block, declare the harness subsystems that
     * must be force-activated when the station starts. Each entry is armed once at
     * construction time and fires at the first gate that evaluates it, even when the
     * subsystem's own interval or threshold would otherwise skip it.
     *
     * Example:
     * ```
     * pumpStation {
     *     forcePolicy {
     *         force(PumpStationForceTarget.Compaction)
     *     }
     * }
     * ```
     */
    fun forcePolicy(block: PumpStationForcePolicyBuilder.() -> Unit): PumpStationBuilder<S>
    {
        val targetBuilder = resolveActiveBuilder()
        require(targetBuilder.forceConfiguration == null) {
            "forcePolicy { } has already been configured for this PumpStation DSL."
        }
        val builder = PumpStationForcePolicyBuilder()
        builder.block()
        targetBuilder.forceConfiguration = builder.build()
        return this
    }

    /**
     * Configure proactive path-call loop detection that wakes `healthAgent` (or steers
     * directly at `BeforeDispatch`) when identical calls, short repeating cycles, or
     * output stagnation are observed.
     *
     * Example:
     * ```
     * pumpStation {
     *     pathLoopDetection {
     *         maxIdenticalCalls = 3
     *         maxCycleRepeats = 3
     *         maxConsecutiveSameOutput = 5
     *         blockOnLoopTrigger = true
     *     }
     * }
     * ```
     */
    fun pathLoopDetection(block: PumpStationPathLoopDetectionBuilder.() -> Unit): PumpStationBuilder<S>
    {
        val targetBuilder = resolveActiveBuilder()
        val builder = PumpStationPathLoopDetectionBuilder()
        builder.block()
        targetBuilder.pathLoopDetectionConfig = builder.build()
        return this
    }

    /**
     * Configure compaction for the harness. The captured configuration is applied
     * to the built station via [build] so the per-attempt orchestrator picks up
     * the developer-chosen strategy, fan-out mode, retry budget, chunk budget, and
     * the pre-prune / rollback DITL hooks. Mirrors the [tracing] / [killSwitch]
     * block shape.
     */
    fun compaction(block: CompactionBlock.() -> Unit): PumpStationBuilder<S>
    {
        val targetBuilder = resolveActiveBuilder()
        require(targetBuilder.compactionConfiguration == null) {
            "compaction { } block already configured on this builder"
        }
        val dsl = CompactionBlock()
        dsl.block()
        targetBuilder.compactionConfiguration = dsl
        return this
    }

    /**
     * Configure pause phases for the harness. Each `add(phase)` call appends
     * to the built station via [PumpStation.pauseAt].
     *
     * @param block Builder block that adds phases to the pause set.
     * @return This builder for method chaining.
     */
    fun pause(block: PauseBlock.() -> Unit): PumpStationBuilder<S>
    {
        val targetBuilder = resolveActiveBuilder()
        val pb = PauseBlock(targetBuilder)
        pb.block()
        return this
    }

    /**
     * Add a static additional harness agent. The block body is unused - the
     * slot is built from the agent / concurrency args. The block exists only
     * for shape symmetry with the rest of the DSL.
     */
    fun harnessAgent(
        agent: P2PInterface,
        concurrency: PumpStationConcurrencyMode = PumpStationConcurrencyMode.Blocking,
        name: String? = null,
        enabled: Boolean = true,
        block: (HarnessAgentSlotDsl.() -> Unit) = {}
    ): PumpStationBuilder<S>
    {
        val targetBuilder = resolveActiveBuilder()
        val dsl = HarnessAgentSlotDsl()
        dsl.block()
        targetBuilder.harnessAgentSlots.add(
            HarnessAgentSlot(agent = agent, concurrency = concurrency, builderFunction = null, name = name, enabled = enabled)
        )
        return this
    }

    /**
     * Add a builder-function additional harness agent. The block body is unused.
     */
    fun harnessAgentBuilder(
        fn: suspend (PumpStation) -> P2PInterface,
        concurrency: PumpStationConcurrencyMode = PumpStationConcurrencyMode.Async,
        name: String? = null,
        enabled: Boolean = true,
        block: (HarnessAgentSlotDsl.() -> Unit) = {}
    ): PumpStationBuilder<S>
    {
        val targetBuilder = resolveActiveBuilder()
        val dsl = HarnessAgentSlotDsl()
        dsl.block()
        targetBuilder.harnessAgentSlots.add(
            HarnessAgentSlot(agent = null, concurrency = concurrency, builderFunction = fn, name = name, enabled = enabled)
        )
        return this
    }

    /**
     * Register a named gateway agent.
     *
     * The gateway is a gate that evaluates whether a step of the task has been completed.
     * It can be invoked by a flag on a content object, a direct signal to the station, or
     * a magic contract in the dispatch agent's output.
     *
     * @param name The gateway name. Stage definitions and request carriers refer to it.
     * @param block The gateway configuration block.
     * @return This builder for chaining.
     */
    fun gateway(name: String, block: GatewayBlock.() -> Unit): PumpStationBuilder<S>
    {
        val targetBuilder = resolveActiveBuilder()
        val dsl = GatewayBlock()
        dsl.block()
        targetBuilder.gatewayConfigs.add(dsl.toConfig(name))
        return this
    }

    /**
     * Register a stage in the ordered gateway stage sequence.
     *
     * A stage becomes active when the previous stage's gate is met. Its reconfiguration
     * runs at that moment, so the harness is laid out for the work that comes next.
     *
     * @param name The stage name. Surfaced in events and traces.
     * @param block The stage configuration block.
     * @return This builder for chaining.
     */
    fun gatewayStage(name: String, block: GatewayStageBlock.() -> Unit): PumpStationBuilder<S>
    {
        val targetBuilder = resolveActiveBuilder()
        val dsl = GatewayStageBlock()
        dsl.block()
        targetBuilder.gatewayStageDefinitions.add(dsl.toStage(name))
        return this
    }

    /**
     * Resolve the builder that nested block methods should write their
     * configuration into. Mirrors [ManifoldDsl]'s `peekBuilder` pattern: if a
     * [path] or [reservePath] call has promoted the builder to
     * [PumpStationStage.Ready], the promoted builder is on the stack and
     * becomes the target. Otherwise the active `this` builder is the target.
     */
    @PublishedApi
    internal fun resolveActiveBuilder(): PumpStationBuilder<*>
    {
        val stackBuilder = PumpStationBuilder.peekBuilder()
        return if(stackBuilder != null && stackBuilder !== this)
        {
            @Suppress("UNCHECKED_CAST")
            stackBuilder as PumpStationBuilder<*>
        }
        else
        {
            this
        }
    }

    /**
     * Promote the active builder to [PumpStationStage.Ready] by creating a new
     * builder that copies the parent's configuration and pushing it onto the
     * stack. The original `this` builder is no longer the active one; the
     * top-level `pumpStation` entry function will pop the final ready-stage
     * builder and call [build] on it.
     */
    @PublishedApi
    internal fun promote(): PumpStationBuilder<PumpStationStage.Ready>
    {
        val promoted = PumpStationBuilder<PumpStationStage.Ready>(name).copyFrom(this)
        @Suppress("UNCHECKED_CAST")
        PumpStationBuilder.pushBuilder(promoted as PumpStationBuilder<*>)
        @Suppress("UNCHECKED_CAST")
        return promoted as PumpStationBuilder<PumpStationStage.Ready>
    }

    /**
     * Copy every captured configuration field from [source] into this builder.
     * Used by [promote] to carry over the Initial-stage configuration into the
     * Ready-stage builder.
     */
    @PublishedApi
    internal fun copyFrom(source: PumpStationBuilder<*>): PumpStationBuilder<*>
    {
        tracingConfiguration = source.tracingConfiguration
        killSwitchConfiguration = source.killSwitchConfiguration
        compactionConfiguration = source.compactionConfiguration
        steeringConfiguration = source.steeringConfiguration
        interruptConfiguration = source.interruptConfiguration
        waitConfiguration = source.waitConfiguration
        forceConfiguration = source.forceConfiguration
        implementationPlan = source.implementationPlan
        todoPageKey = source.todoPageKey
        todoInjectionPoint = source.todoInjectionPoint
        todoListInstructions = source.todoListInstructions
        judgeAgent = source.judgeAgent
        dispatchAgent = source.dispatchAgent
        interventionAgent = source.interventionAgent
        lorebookAgent = source.lorebookAgent
        summaryAgent = source.summaryAgent
        goalAgent = source.goalAgent
        postGoalAgent = source.postGoalAgent
        postGoalFunction = source.postGoalFunction
        preInitAgent = source.preInitAgent
        pathSafetyAgent = source.pathSafetyAgent
        healthAgent = source.healthAgent
        judgeAgentBuilderFunction = source.judgeAgentBuilderFunction
        dispatchAgentBuilderFunction = source.dispatchAgentBuilderFunction
        interventionAgentBuilderFunction = source.interventionAgentBuilderFunction
        lorebookAgentBuilderFunction = source.lorebookAgentBuilderFunction
        summaryAgentBuilderFunction = source.summaryAgentBuilderFunction
        goalAgentBuilderFunction = source.goalAgentBuilderFunction
        postGoalAgentBuilderFunction = source.postGoalAgentBuilderFunction
        healthAgentBuilderFunction = source.healthAgentBuilderFunction
        healthAgentTurnInterval = source.healthAgentTurnInterval
        healthAgentErrorRatioThreshold = source.healthAgentErrorRatioThreshold
        healthAgentConcurrencyMode = source.healthAgentConcurrencyMode
        healthTriggerFunction = source.healthTriggerFunction
        preHealthContextFunction = source.preHealthContextFunction
        postHealthCheckFunction = source.postHealthCheckFunction
        pathLoopDetectionConfig = source.pathLoopDetectionConfig
        harnessAgentSlots.addAll(source.harnessAgentSlots)
        personality = source.personality
        systemTask = source.systemTask
        userGuidelines = source.userGuidelines
        entryUserPrompt = source.entryUserPrompt
        judgeRunMode = source.judgeRunMode
        skipJudgeOnFirstTurn = source.skipJudgeOnFirstTurn
        maxConcurrentBackgroundAgents = source.maxConcurrentBackgroundAgents
        maxConcurrentForegroundAgents = source.maxConcurrentForegroundAgents
        foregroundTurnInterval = source.foregroundTurnInterval
        backgroundTurnInterval = source.backgroundTurnInterval
        lorebookTurnInterval = source.lorebookTurnInterval
        summaryTurnInterval = source.summaryTurnInterval
        memoryManagementMode = source.memoryManagementMode
        compactionThreshold = source.compactionThreshold
        compactionStrategy = source.compactionStrategy
        maxTurnHistorySize = source.maxTurnHistorySize
        maxTurns = source.maxTurns
        concurrencyMode = source.concurrencyMode
        maxGoalFailAttempts = source.maxGoalFailAttempts
        maxRawTurnHistorySize = source.maxRawTurnHistorySize
        historyTransport = source.historyTransport
        goalHistorySource = source.goalHistorySource
        latestContentInjectionEnabled = source.latestContentInjectionEnabled
        latestContentPosition = source.latestContentPosition
        deduplicateLatestContentAgainstHistory = source.deduplicateLatestContentAgainstHistory
        recordMultiPathCallAttribution = source.recordMultiPathCallAttribution
        streamInternalControlAgents = source.streamInternalControlAgents
        pathExecutionShape = source.pathExecutionShape
        blowoutThreshold = source.blowoutThreshold
        memoryUpdateTimeoutMs = source.memoryUpdateTimeoutMs
        maxBlowoutRecoveries = source.maxBlowoutRecoveries
        maxRepairPromptTokens = source.maxRepairPromptTokens
        stopHarnessOnInvalidPathRequest = source.stopHarnessOnInvalidPathRequest
        requirePathSelectionRationale = source.requirePathSelectionRationale
        failurePolicy = source.failurePolicy
        maxConsecutiveSamePath = source.maxConsecutiveSamePath
        maxTotalPathCallsPerPath = source.maxTotalPathCallsPerPath
        maxConsecutiveUnknownPaths = source.maxConsecutiveUnknownPaths
        maxConsecutiveDispatchFailures = source.maxConsecutiveDispatchFailures
        pathLimitExceededPolicy = source.pathLimitExceededPolicy
        pathLimitExceededFunction = source.pathLimitExceededFunction
        judgeJsonContractEnabled = source.judgeJsonContractEnabled
        pathSafetyJsonContractEnabled = source.pathSafetyJsonContractEnabled
        reservePaths.putAll(source.reservePaths)
        gatewayConfigs.addAll(source.gatewayConfigs)
        gatewayStageDefinitions.addAll(source.gatewayStageDefinitions)
        externalContextProvider = source.externalContextProvider
        pausePhases.addAll(source.pausePhases)
        judgeSystemPrompt = source.judgeSystemPrompt
        dispatchSystemPrompt = source.dispatchSystemPrompt
        pathSafetySystemPrompt = source.pathSafetySystemPrompt
        healthSystemPrompt = source.healthSystemPrompt
        lorebookSystemPrompt = source.lorebookSystemPrompt
        goalSystemPrompt = source.goalSystemPrompt

        // SafePrune configuration — must be carried forward when `path()` promotes an
        // Initial-stage builder into a Ready-stage builder via copyFrom. Otherwise
        // config set inside `pumpStation { memory { safePrune { ... } } path(...) { ... } }`
        // is silently dropped on the promoted builder and `runSafePrunePhase` never
        // fires even though the user enabled the phase. Fixes a real bug uncovered
        // during the 2026-07-04 live SafePrune verification run.
        safePruneEnabled = source.safePruneEnabled
        safePruneSizeThreshold = source.safePruneSizeThreshold
        safePruneProtectRecentN = source.safePruneProtectRecentN
        safePruneHashWindow = source.safePruneHashWindow
        safePruneMaxToolArgLength = source.safePruneMaxToolArgLength
        safePruneEnabledStrategies.addAll(source.safePruneEnabledStrategies)
        safePruneStrategyPolicies.putAll(source.safePruneStrategyPolicies)
        safePruneStrategyDryRun.addAll(source.safePruneStrategyDryRun)

        eventObserver = source.eventObserver
        preInitFunction = source.preInitFunction
        preValidationJudgeFunction = source.preValidationJudgeFunction
        postJudgeFunction = source.postJudgeFunction
        preValidationDispatchFunction = source.preValidationDispatchFunction
        preInvokeFunction = source.preInvokeFunction
        pathSafetyFunction = source.pathSafetyFunction
        postGenerateFunction = source.postGenerateFunction
        pathValidationFunction = source.pathValidationFunction
        pathTransformationFunction = source.pathTransformationFunction
        postMemoryFunction = source.postMemoryFunction
        preMemoryFunction = source.preMemoryFunction
        preCompactionFunction = source.preCompactionFunction
        postCompactionFunction = source.postCompactionFunction
        onContextTruncated = source.onContextTruncated
        messageFunction = source.messageFunction
        pathObjects.putAll(source.pathObjects)
        dispatcherRules.addAll(source.dispatcherRules)
        return this
    }

//=========================================Build====================================================================

    /**
     * Build and return the configured [PumpStation]. This call is only type-safe
     * on a [PumpStationBuilder] in the [PumpStationStage.Ready] stage; the entry
     * function [pumpStation] handles the promotion. The runtime checks below
     * are kept as a safety net in case a caller manually crafts a Ready-stage
     * builder.
     *
     * @return Fully configured PumpStation ready for initialization.
     * @throws IllegalArgumentException if required configuration is missing.
     */
    fun build(): PumpStation {
        // Validate required pieces
        require(dispatchAgent != null) { "dispatchAgent is required" }
        require(dispatchAgent is Pipeline) { "dispatchAgent must be a Pipeline" }
        require(pathObjects.isNotEmpty()) { "At least one path is required" }

        // Validate path names are unique (case-insensitive)
        val pathNames = pathObjects.keys.map { it.lowercase() }
        require(pathNames.size == pathNames.toSet().size) {
            "Path names must be unique (case-insensitive)"
        }

        val steeringService = steeringConfiguration?.let { PumpStationSteeringService(it) }
            ?: PumpStationSteeringService()
        val waitService = PumpStationWaitService()
        val station = PumpStation(steeringService = steeringService, waitService = waitService)
            .setSteeringTargetMode(
                steeringConfiguration?.targetMode ?: PumpStationControlTargetMode.DeepestActive
            )
            .setInterruptTargetMode(
                interruptConfiguration?.targetMode ?: PumpStationControlTargetMode.DeepestActive
            )

        // Seed the interrupt service with the configured initial queue.
        // The service is created in PumpStation's primary constructor as an
        // empty PumpStationInterruptService, so this is the only place to
        // populate it before executeLocal runs.
        runBlocking {
            interruptConfiguration?.initialQueue?.forEach { (phase, contents) ->
                contents.forEach { station.interruptService.enqueue(phase, it) }
            }
        }

        // Wait / join configuration - applied through the fluent setters so the
        // DSL round-trips with the public surface.
        waitConfiguration?.let { cfg ->
            station.setWaitAllPathsOnMultiDispatch(cfg.joinAllPathsOnMultiDispatch)
            station.setWaitDefaultTimeoutMs(cfg.defaultTimeoutMs)
        }

        // Force flags - armed through the public fluent API so the DSL round-trips
        // with the public surface.
        forceConfiguration?.let { cfg ->
            cfg.initialForces.forEach { station.force(it) }
        }

        // Gateway system - applied through the public fluent API so the DSL round-trips
        // with the public surface.
        gatewayConfigs.forEach { station.setGateway(it) }
        station.setGatewayStages(gatewayStageDefinitions.toList())

        // Apply all configuration to the station using the public fluent setters.
        station
            .setJudgeAgent(judgeAgent as? Pipeline)
            .setDispatchAgent(dispatchAgent as? Pipeline)
            .setInterventionAgent(interventionAgent)
            .setHealthAgent(healthAgent)
            .setHealthAgentBuilderFunction(healthAgentBuilderFunction)
            .setHealthAgentTurnInterval(healthAgentTurnInterval)
            .setHealthAgentErrorRatioThreshold(healthAgentErrorRatioThreshold)
            .setHealthAgentConcurrencyMode(healthAgentConcurrencyMode)
            .setHealthTriggerFunction(healthTriggerFunction)
            .setPreHealthContextFunction(preHealthContextFunction)
            .setPostHealthCheckFunction(postHealthCheckFunction)
            .setPathLoopDetectionConfig(pathLoopDetectionConfig)
            .setLorebookAgent(lorebookAgent)
            .setSummaryAgent(summaryAgent)
            .setGoalAgent(goalAgent)
            .setPostGoalAgent(postGoalAgent)
            .setPostGoalFunction(postGoalFunction)
            .setPreInitAgent(preInitAgent)
            .setPathSafetyAgent(pathSafetyAgent)
            .setPathExecutionShape(pathExecutionShape)

        // Agent builder functions
        station
            .setJudgeAgentBuilderFunction(judgeAgentBuilderFunction)
            .setDispatchAgentBuilderFunction(dispatchAgentBuilderFunction)
            .setInterventionAgentBuilderFunction(interventionAgentBuilderFunction)
            .setLorebookAgentBuilderFunction(lorebookAgentBuilderFunction)
            .setSummaryAgentBuilderFunction(summaryAgentBuilderFunction)
            .setGoalAgentBuilderFunction(goalAgentBuilderFunction)
            .setPostGoalAgentBuilderFunction(postGoalAgentBuilderFunction)

        // Magic-contract toggles
        station
            .setJudgeJsonContractEnabled(judgeJsonContractEnabled)
            .setPathSafetyJsonContractEnabled(pathSafetyJsonContractEnabled)

        // Custom system prompts
        station
            .setJudgeSystemPrompt(judgeSystemPrompt)
            .setDispatchSystemPrompt(dispatchSystemPrompt)
            .setPathSafetySystemPrompt(pathSafetySystemPrompt)
            .setHealthSystemPrompt(healthSystemPrompt)
            .setLorebookSystemPrompt(lorebookSystemPrompt)
            .setGoalSystemPrompt(goalSystemPrompt)
            .setImplementationPlan(implementationPlan)
            .setTodoInjectionPoint(todoInjectionPoint)
            .also { station ->
                if(todoListInstructions.isNotBlank()) station.setTodoListInstructions(todoListInstructions)
                val key = todoPageKey
                if(!key.isNullOrBlank()) station.setTodoListPageKey(key)
            }

        // Event observer
        eventObserver?.let { station.setEventObserver(it) }

        // Concurrency / max-turns parity
        concurrencyMode?.let { station.setConcurrencyMode(it) }

        // Personality
        station.setPersonality(personality)

        // Additional harness agents (append each entry directly)
        for (slot in harnessAgentSlots)
        {
            if (slot.builderFunction != null)
            {
                station.addHarnessAgentBuilder(slot.builderFunction!!, slot.concurrency, slot.name, slot.enabled)
            }
            else if (slot.agent != null)
            {
                station.addHarnessAgent(slot.agent!!, slot.concurrency, slot.name, slot.enabled)
            }
        }

        // Prompts and metadata
        station
            .setSystemTask(systemTask)
            .setUserGuidelines(userGuidelines)
            .setEntryUserPrompt(entryUserPrompt)

        // Loop / concurrency / memory knobs
        station
            .setMaxTurns(maxTurns)
            .setJudgeRunMode(judgeRunMode)
            .setSkipJudgeOnFirstTurn(skipJudgeOnFirstTurn)
            .setMaxConcurrentBackgroundAgents(maxConcurrentBackgroundAgents)
            .setMaxConcurrentForegroundAgents(maxConcurrentForegroundAgents)
            .setAsyncPathsAppendToTurnHistory(asyncPathsAppendToTurnHistory)
            .setAsyncAgentsAppendToTurnHistory(asyncAgentsAppendToTurnHistory)
            .setAsyncJobGracePeriodMs(asyncJobGracePeriodMs)
            .setAsyncJobsScopedToStation(asyncJobsScopedToStation)
            .setForegroundTurnInterval(foregroundTurnInterval)
            .setBackgroundTurnInterval(backgroundTurnInterval)
            .setLorebookTurnInterval(lorebookTurnInterval)
            .setSummaryTurnInterval(summaryTurnInterval)
            .setMemoryManagementMode(memoryManagementMode)
            .setCompactionThreshold(compactionThreshold)
            .setCompactionStrategy(compactionStrategy)
            .setMaxTurnHistorySize(maxTurnHistorySize)
            .setMaxGoalFailAttempts(maxGoalFailAttempts)
            .setMaxRawTurnHistorySize(maxRawTurnHistorySize)
            .setHistoryTransport(historyTransport)
            .setGoalHistorySource(goalHistorySource)
            .setLatestContentInjectionEnabled(latestContentInjectionEnabled)
            .setLatestContentPosition(latestContentPosition)
            .setDeduplicateLatestContentAgainstHistory(deduplicateLatestContentAgainstHistory)
            .setRecordMultiPathCallAttribution(recordMultiPathCallAttribution)
            .setStreamInternalControlAgents(streamInternalControlAgents)
            .setBlowoutThreshold(blowoutThreshold)
            .setMemoryUpdateTimeoutMs(memoryUpdateTimeoutMs)
            .setMaxBlowoutRecoveries(maxBlowoutRecoveries)
            .setMaxRepairPromptTokens(maxRepairPromptTokens)
            .setRequirePathSelectionRationale(requirePathSelectionRationale)
            .setFailurePolicy(failurePolicy)

        // SafePrune configuration
        station
            .setSafePruneEnabled(safePruneEnabled)
            .setSafePruneSizeThreshold(safePruneSizeThreshold)
            .setSafePruneProtectRecentN(safePruneProtectRecentN)
            .setSafePruneHashWindow(safePruneHashWindow)
            .setSafePruneMaxToolArgLength(safePruneMaxToolArgLength)
            .setSafePruneStrategies(safePruneEnabledStrategies.toSet())
            .setSafePruneStrategyPolicies(safePruneStrategyPolicies.toMap())
            .setSafePruneStrategyDryRunAll(false)
        // Apply per-strategy dry-run flags individually to preserve which strategies
        // are marked, since the master toggle above clears all.
        for (strategy in safePruneStrategyDryRun)
        {
            station.setSafePruneStrategyDryRun(strategy, true)
        }

        // Tracing
        tracingConfiguration?.let { station.enableTracing(it) }

        // Loop guards
        station
            .setMaxConsecutiveSamePath(maxConsecutiveSamePath)
            .setMaxTotalPathCallsPerPath(maxTotalPathCallsPerPath)
            .setMaxConsecutiveUnknownPaths(maxConsecutiveUnknownPaths)
            .setMaxConsecutiveDispatchFailures(maxConsecutiveDispatchFailures)
            .setPathLimitExceededFunction(pathLimitExceededFunction)

        // pathLimitExceededPolicy is a public var on PumpStation
        station.pathLimitExceededPolicy = pathLimitExceededPolicy

        // External context provider
        externalContextProvider?.let { station.setExternalContextProvider(it) }

        // Pause phases
        if (pausePhases.isNotEmpty())
        {
            station.pauseAt(*pausePhases.toTypedArray())
        }

        // DITL hooks
        station
            .setPreInitFunction(preInitFunction)
            .setPreValidationJudgeFunction(preValidationJudgeFunction)
            .setPreValidationDispatchFunction(preValidationDispatchFunction)
            .setPreInvokeFunction(preInvokeFunction)
            .setPathSafetyFunction(pathSafetyFunction)
            .setPostGenerateFunction(postGenerateFunction)
            .setPathValidationFunction(pathValidationFunction)
            .setPathTransformationFunction(pathTransformationFunction)
            .setPostMemoryFunction(postMemoryFunction)
            .setPreMemoryFunction(preMemoryFunction)
            .setPreCompactionFunction(preCompactionFunction)
            .setPostCompactionFunction(postCompactionFunction)
            .setPostJudgeFunction(postJudgeFunction)
            .setOnContextTruncated(onContextTruncated)
            .setMessageFunction(messageFunction)

        // Compaction configuration - applied before path registration so the
        // per-path settings see the configured values on the first addPath call.
        compactionConfiguration?.let { cfg ->
            cfg.strategy?.let { station.setCompactionStrategy(it) }
            cfg.fanout?.let { station.setCompactionFanoutMode(it) }
            cfg.threshold?.let { station.setCompactionThreshold(it) }
            cfg.maxAttempts?.let { station.setMaxCompactionAttempts(it) }
            cfg.chunkTokenBudget?.let { station.setChunkTokenBudget(it) }
            cfg.maxChunks?.let { station.setMaxChunks(it) }
            cfg.maxParallelChunks?.let { station.setMaxParallelChunks(it) }
            cfg.maxBackups?.let { station.setMaxCompactionBackups(it) }
            cfg.hybridWholeHeadroom?.let { station.setHybridWholeHeadroom(it) }
            cfg.prePruneTransform?.let { station.setPrePruneTransform(it) }
            cfg.rolledBackFunction?.let { station.setCompactionRolledBackFunction(it) }
        }

        // Kill switch - assign before path registration so the propagation in
        // PumpStation.addPath picks up the configured switch on the first path added.
        killSwitchConfiguration?.let { station.killSwitch = it }

        // Paths - add each entry to the station directly
        for ((_, path) in pathObjects)
        {
            station.addPath(path)
        }
        for ((_, path) in reservePaths)
        {
            station.addReservePath(path)
        }

        // Dispatcher rules - add each entry directly
        for (rule in dispatcherRules)
        {
            station.addDispatcherRule(rule)
        }

        return station
    }

//=========================================Companion Object=========================================================

    companion object {
        /**
         * Thread-local stack to track builder instances during DSL execution.
         * When a `path { }` or `reservePath { }` call promotes the builder to
         * [PumpStationStage.Ready], the new builder is pushed onto the stack so
         * subsequent configuration methods (`tracing { }`, `killSwitch { }`,
         * `pause { }`, `harnessAgent { }`, etc.) can find the right builder to
         * attach their configuration to. The entry function [pumpStation] pops
         * the final builder and calls [build] on it.
         */
        private val builderStack = ThreadLocal.withInitial { mutableListOf<PumpStationBuilder<*>>() }

        /**
         * Push a builder onto the stack.
         */
        @PublishedApi
        internal fun pushBuilder(builder: PumpStationBuilder<*>)
        {
            builderStack.get().add(builder)
        }

        /**
         * Pop a builder from the stack.
         */
        @PublishedApi
        internal fun popBuilder(): PumpStationBuilder<*>? {
            return if(builderStack.get().isNotEmpty()) {
                builderStack.get().removeAt(builderStack.get().size - 1)
            }
            else null
        }

        /**
         * Peek at the top of the stack without removing it.
         */
        @PublishedApi
        internal fun peekBuilder(): PumpStationBuilder<*>? {
            return if(builderStack.get().isNotEmpty()) {
                builderStack.get().last()
            }
            else null
        }

        /**
         * Peek at the top of the stack from outside the package. Public for
         * advanced callers; the canonical use is internal configuration flow.
         */
        fun currentBuilder(): PumpStationBuilder<*>? {
            return peekBuilder()
        }
    }
}

/**
 * Builder for memory management configuration.
 */
@PumpStationDslMarker
class MemoryBlock(private val builder: PumpStationBuilder<*>)
{
    var mode: PumpStationMemoryManagementMode
        get() = builder.memoryManagementMode
        set(value) { builder.memoryManagementMode = value }

    var compactionThreshold: Double
        get() = builder.compactionThreshold
        set(value) { builder.compactionThreshold = value }

    var strategy: PumpStationCompactionStrategy
        get() = builder.compactionStrategy
        set(value) { builder.compactionStrategy = value }

    /** Optional turn interval override for [PumpStationBuilder.lorebookAgent]. */
    var lorebookTurnInterval: Int?
        get() = builder.lorebookTurnInterval
        set(value) { builder.lorebookTurnInterval = value }

    /** Optional turn interval override for [PumpStationBuilder.summaryAgent]. */
    var summaryTurnInterval: Int?
        get() = builder.summaryTurnInterval
        set(value) { builder.summaryTurnInterval = value }

    /**
     * Configure the optional SafePrune phase. Off by default; call inside the block
     * to enable individual strategies. Usage:
     * ```
     * pumpStation {
     *     memory {
     *         safePrune {
     *             enabled = true
     *             enable(SafePruneStrategy.DropPureEchoes)
     *             enable(SafePruneStrategy.ReplaceWithSummaryRef)
     *         }
     *     }
     * }
     * ```
     */
    fun safePrune(block: SafePruneBlock.() -> Unit)
    {
        SafePruneBlock(builder).block()
    }
}

/**
 * Builder for the optional SafePrune phase. All knobs have safe defaults — the master
 * switch is off until [enabled] is set to true and at least one strategy is enabled.
 */
@PumpStationDslMarker
class SafePruneBlock(private val builder: PumpStationBuilder<*>)
{
    var enabled: Boolean
        get() = builder.safePruneEnabled
        set(value) { builder.safePruneEnabled = value }

    var sizeThreshold: Int
        get() = builder.safePruneSizeThreshold
        set(value) { builder.safePruneSizeThreshold = value }

    var protectRecentN: Int
        get() = builder.safePruneProtectRecentN
        set(value) { builder.safePruneProtectRecentN = value }

    var hashWindow: Int
        get() = builder.safePruneHashWindow
        set(value) { builder.safePruneHashWindow = value }

    var maxToolArgLength: Int
        get() = builder.safePruneMaxToolArgLength
        set(value) { builder.safePruneMaxToolArgLength = value }

    /**
     * Enable a single SafePrune strategy.
     */
    fun enable(strategy: SafePruneStrategy)
    {
        builder.enableSafePruneStrategy(strategy)
    }

    /**
     * Disable a single SafePrune strategy.
     */
    fun disable(strategy: SafePruneStrategy)
    {
        builder.disableSafePruneStrategy(strategy)
    }

    /**
     * Enable every SafePrune strategy. Use with caution — strategy D (DeduplicateByHash)
     * and E (StripLongToolArguments) have riskier behavior profiles.
     */
    fun enableAll()
    {
        builder.setSafePruneStrategies(SafePruneStrategy.entries.toSet())
    }

    /**
     * Disable every SafePrune strategy without turning the master switch off.
     */
    fun disableAll()
    {
        builder.setSafePruneStrategies(emptySet())
    }

    /**
     * Set a per-strategy policy override.
     */
    fun policy(strategy: SafePruneStrategy, policy: SafePrunePolicy)
    {
        builder.setSafePruneStrategyPolicy(strategy, policy)
    }

    /**
     * Clear a per-strategy policy override (strategy falls back to global knobs).
     */
    fun clearPolicy(strategy: SafePruneStrategy)
    {
        builder.setSafePruneStrategyPolicy(strategy, null)
    }

    /**
     * Enable or disable dry-run mode for a single strategy.
     */
    fun dryRun(strategy: SafePruneStrategy, dryRun: Boolean)
    {
        builder.setSafePruneStrategyDryRun(strategy, dryRun)
    }

    /**
     * Enable or disable dry-run mode for every strategy at once.
     */
    fun dryRunAll(dryRun: Boolean)
    {
        builder.setSafePruneStrategyDryRunAll(dryRun)
    }
}

/**
 * Standalone DSL builder for [PathObject]. Mirrors [PathBlock]'s surface but is NOT parented to a
 * [PumpStationBuilder]. Use [pathObject] for the entry point or [pathObjectBuilder] for staged construction.
 *
 * The resulting [PathObject] can be attached to a [PumpStation] via [PumpStation.addPath] or constructed
 * once and reused across multiple harnesses.
 *
 * @param pathName Unique name for the path. Will be set on [PathObject.pathName].
 */
@PumpStationDslMarker
class PathBuilder(internal val pathName: String)
{
    val pathObject = PathObject()

    init { pathObject.pathName = pathName }

    var description: String
        get() = pathObject.pathDescription
        set(value) { pathObject.pathDescription = value }

    var risk: PathRiskLevel
        get() = pathObject.riskLevel
        set(value) { pathObject.riskLevel = value }

    var dispatchHint: String
        get() = pathObject.dispatchHint
        set(value) { pathObject.dispatchHint = value }

    /**
     * Mark this path as one that runs in the background. When true, the harness is expected to launch
     * the path on its background scheduler rather than awaiting the result inline.
     */
    var runsInBackground: Boolean
        get() = pathObject.isRunsInBackground
        set(value) { pathObject.setRunsInBackground(value) }

    /**
     * When true, an async path will NOT append its result to turnHistory on completion. The path still
     * fires the PathCompleted event so observers can see the result, but the foreground drain will skip
     * the history merge. Only takes effect when runsInBackground is also true.
     */
    var suppressHistoryEmit: Boolean
        get() = pathObject.isSuppressHistoryEmit
        set(value) { pathObject.setSuppressHistoryEmit(value) }

    /**
     * JSON schema used by the dispatch agent when this path is not bound to a PCP function. Mirrors
     * [PathObject.pathSchema].
     */
    var schema: String
        get() = pathObject.pathSchema
        set(value) { pathObject.pathSchema = value }

    /**
     * Optional pre-built PCP schema. If the developer wants full control over the [PcpContext] (e.g. to
     * merge external tools or pre-load options), set this directly. The [bindFunction] helper appends to
     * whatever schema is already set, so binding a function after this assignment is additive.
     */
    var pcpSchema: PcpContext?
        get() = pathObject.pcpSchema
        set(value) { pathObject.pcpSchema = value }

    /**
     * Developer-supplied metadata map. Travels with the [PathObject] into the built station and can be
     * read by the path's own execution closure or by DITL hooks.
     */
    var pathMetadata: MutableMap<Any, Any>
        get() = pathObject.pathMetadata
        set(value) { pathObject.pathMetadata.clear(); pathObject.pathMetadata.putAll(value) }

    /**
     * Bind a Kotlin function to this path, registering it in [FunctionRegistry] and populating the PCP
     * schema under the function's own name.
     */
    fun bindFunction(function: KFunction<*>)
    {
        pathObject.bindFunction(function.name, function)
    }

    /**
     * Bind a Kotlin function to this path under an explicit name. Use this overload when the registered
     * PCP function name should differ from [KFunction.name].
     */
    fun bindFunction(name: String, function: KFunction<*>)
    {
        pathObject.bindFunction(name, function)
    }

    /**
     * Set an internal agent to execute this path. When assigned, the agent builder function is skipped
     * at execution time.
     */
    fun setInternalAgent(agent: P2PInterface)
    {
        pathObject.setInternalAgent(agent)
    }

    /**
     * Set the raw execution function for this path. This is the fallback when no internal agent or
     * agent builder is present.
     */
    fun setExecutionFunction(function: (suspend (MultimodalContent, PumpStation, ConverseHistory?, String) -> MultimodalContent)?)
    {
        pathObject.setExecutionFunction(function)
    }

    /**
     * Sets the output capture function that observes the final [MultimodalContent] just before it returns
     * from the path to the caller. Fires on every successful return from [PathObject.execute] (PCP,
     * executionFunction, internalAgent, agentBuilderFunction) and from [PathObject.executeLocal]. Awaited
     * inline so consumers observe content in deterministic order.
     *
     * @see PathObject.outputCaptureFunction
     */
    fun setOutputCaptureFunction(func: suspend (content: MultimodalContent) -> Unit)
    {
        pathObject.setOutputCaptureFunction(func)
    }

    /**
     * Sets the DITL message hook invoked when [PathObject.sendMessage] is called on this path.
     *
     * @param func The message hook, or `null` to clear the binding.
     */
    fun setMessageFunction(func: (suspend (message: Any, path: PathObject) -> Any?)?)
    {
        pathObject.setMessageFunction(func)
    }

    /**
     * Build and return the configured [PathObject]. Idempotent — safe to call multiple times.
     */
    fun build(): PathObject = pathObject
}

/**
 * Builder for path configuration.
 */
@PumpStationDslMarker
class PathBlock(private val pathName: String, private val builder: PumpStationBuilder<*>)
{
    val pathObject = PathObject()

    init { pathObject.pathName = pathName }

    var description: String
        get() = pathObject.pathDescription
        set(value) { pathObject.pathDescription = value }

    var risk: PathRiskLevel
        get() = pathObject.riskLevel
        set(value) { pathObject.riskLevel = value }

    var dispatchHint: String
        get() = pathObject.dispatchHint
        set(value) { pathObject.dispatchHint = value }

    /**
     * Mark this path as one that runs in the background. When true, the harness
     * is expected to launch the path on its background scheduler rather than
     * awaiting the result inline.
     */
    var runsInBackground: Boolean
        get() = pathObject.isRunsInBackground
        set(value) { pathObject.setRunsInBackground(value) }

    /**
     * When true, an async path will NOT append its result to turnHistory on
     * completion. The path still fires the PathCompleted event so observers
     * can see the result, but the foreground drain will skip the history
     * merge. Only takes effect when runsInBackground is also true.
     */
    var suppressHistoryEmit: Boolean
        get() = pathObject.isSuppressHistoryEmit
        set(value) { pathObject.setSuppressHistoryEmit(value) }

    /**
     * JSON schema used by the dispatch agent when this path is not bound to a
     * PCP function. Mirrors [PathObject.pathSchema].
     */
    var schema: String
        get() = pathObject.pathSchema
        set(value) { pathObject.pathSchema = value }

    /**
     * Optional pre-built PCP schema. If the developer wants full control over
     * the [PcpContext] (e.g. to merge external tools or pre-load options), set
     * this directly. The [bindFunction] helper appends to whatever schema is
     * already set, so binding a function after this assignment is additive.
     */
    var pcpSchema: PcpContext?
        get() = pathObject.pcpSchema
        set(value) { pathObject.pcpSchema = value }

    /**
     * Developer-supplied metadata map. Travels with the [PathObject] into the
     * built station and can be read by the path's own execution closure or by
     * DITL hooks. Currently advisory - there is no built-in runtime consumer
     * of the map - but it is a public field on [PathObject] and we surface it
     * here to keep the door open.
     */
    var pathMetadata: MutableMap<Any, Any>
        get() = pathObject.pathMetadata
        set(value) { pathObject.pathMetadata.clear(); pathObject.pathMetadata.putAll(value) }

    /**
     * Bind a Kotlin function to this path, registering it in [FunctionRegistry]
     * and populating the PCP schema under the function's own name.
     *
     * @param function The KFunction to bind.
     */
    fun bindFunction(function: KFunction<*>)
    {
        pathObject.bindFunction(function.name, function)
    }

    /**
     * Bind a Kotlin function to this path under an explicit name. Use this
     * overload when the registered PCP function name should differ from
     * [KFunction.name] (e.g. to namespace, or to support a developer-chosen
     * schema name).
     *
     * @param name The name to register the function under. Must match the
     *             functionName the dispatch agent will emit when requesting
     *             this path.
     * @param function The KFunction to bind.
     */
    fun bindFunction(name: String, function: KFunction<*>)
    {
        pathObject.bindFunction(name, function)
    }

    /**
     * Set an internal agent to execute this path.
     * When assigned, the agent builder function is skipped at execution time.
     *
     * @param agent The P2PInterface agent to set.
     */
    fun setInternalAgent(agent: P2PInterface)
    {
        pathObject.setInternalAgent(agent)
    }

    /**
     * Set the raw execution function for this path.
     * This is the fallback when no internal agent or agent builder is present.
     *
     * @param function The suspend function to invoke when this path is called.
     */
    fun setExecutionFunction(function: (suspend (MultimodalContent, PumpStation, ConverseHistory?, String) -> MultimodalContent)?)
    {
        pathObject.setExecutionFunction(function)
    }

    /**
     * Sets the output capture function that observes the final [MultimodalContent] just before it returns
     * from the path to the caller. Fires on every successful return from [PathObject.execute] (PCP,
     * executionFunction, internalAgent, agentBuilderFunction) and from [PathObject.executeLocal]. Awaited
     * inline so consumers observe content in deterministic order.
     *
     * @see PathObject.outputCaptureFunction
     */
    fun setOutputCaptureFunction(func: suspend (content: MultimodalContent) -> Unit)
    {
        pathObject.setOutputCaptureFunction(func)
    }

    /**
     * Sets the DITL message hook invoked when [PathObject.sendMessage] is called on this path.
     *
     * @param func The message hook, or `null` to clear the binding.
     */
    fun setMessageFunction(func: (suspend (message: Any, path: PathObject) -> Any?)?)
    {
        pathObject.setMessageFunction(func)
    }

    /**
     * Build and add this path to the parent builder.
     */
    fun build(): PathObject {
        builder.pathObjects[pathName] = pathObject
        return pathObject
    }
}

/**
 * Builder for reserve path configuration.
 */
@PumpStationDslMarker
class ReservePathBlock(private val pathName: String, private val builder: PumpStationBuilder<*>)
{
    val pathObject = PathObject()

    init { pathObject.pathName = pathName }

    var description: String
        get() = pathObject.pathDescription
        set(value) { pathObject.pathDescription = value }

    var risk: PathRiskLevel
        get() = pathObject.riskLevel
        set(value) { pathObject.riskLevel = value }

    var pcpSchema: PcpContext?
        get() = pathObject.pcpSchema
        set(value) { pathObject.pcpSchema = value }

    var pathMetadata: MutableMap<Any, Any>
        get() = pathObject.pathMetadata
        set(value) { pathObject.pathMetadata.clear(); pathObject.pathMetadata.putAll(value) }

    /**
     * Bind a Kotlin function to this reserve path under its own name.
     */
    fun bindFunction(function: KFunction<*>)
    {
        pathObject.bindFunction(function.name, function)
    }

    /**
     * Bind a Kotlin function to this reserve path under an explicit name.
     */
    fun bindFunction(name: String, function: KFunction<*>)
    {
        pathObject.bindFunction(name, function)
    }

    /**
     * Set an internal agent to execute this reserve path.
     *
     * @param agent The P2PInterface agent to set.
     */
    fun setInternalAgent(agent: P2PInterface)
    {
        pathObject.setInternalAgent(agent)
    }

    /**
     * Set the predicate that determines when this reserve path should be revealed.
     *
     * @param predicate Function that receives task state and external context,
     *                  returns true if path should be revealed.
     */
    fun revealWhen(predicate: (PumpStationTaskState, MutableMap<String, Any>) -> Boolean)
    {
        pathObject.revealWhen = predicate
    }

    /**
     * Sets the DITL message hook invoked when [PathObject.sendMessage] is called on this reserve path.
     *
     * @param func The message hook, or `null` to clear the binding.
     */
    fun setMessageFunction(func: (suspend (message: Any, path: PathObject) -> Any?)?)
    {
        pathObject.setMessageFunction(func)
    }

    /**
     * Build and add this reserve path to the parent builder.
     */
    fun build(): PathObject {
        builder.reservePaths[pathName] = pathObject
        return pathObject
    }
}

/**
 * Builder for [SuperPath] configuration. The block configures the outer bundle
 * (its menu line, listing override, and strict router) and declares the contained
 * paths via nested `path(name) { }` blocks.
 *
 * ```kotlin
 * superPath("researchTools") {
 *     description = "Bundles the research tool suite behind a single dispatchable path."
 *     listingMessage = "Available: webSearch, factCheck, summarize — query me to use them."
 *     path("webSearch") {
 *         description = "Searches the web."
 *         schema = """{"query": "string"}"""
 *         setInternalAgent(webSearchAgent)
 *     }
 *     path("factCheck") {
 *         description = "Verifies a claim."
 *         setExecutionFunction { content, _, _, _ -> ... }
 *     }
 * }
 * ```
 *
 * The contained paths are NOT registered on the station's path menu individually — only
 * the [SuperPath] itself appears. They are reached through the query protocol
 * (list / describe / invoke) or schema sniffing.
 */
@PumpStationDslMarker
class SuperPathBlock(private val pathName: String, private val builder: PumpStationBuilder<*>)
{
    val superPath = SuperPath()

    init { superPath.pathName = pathName }

    /**
     * The [SuperPath]'s own menu-line description. This is what the dispatch agent sees in its
     * system prompt — describe the *bundle's* capability, not the individual contained paths.
     */
    var description: String
        get() = superPath.pathDescription
        set(value) { superPath.pathDescription = value }

    /**
     * Optional override for the `list` / zero-match reply. When null (the default), the reply
     * is auto-generated from the contained paths' names and descriptions.
     */
    var listingMessage: String?
        get() = superPath.defaultListingMessage
        set(value) { superPath.defaultListingMessage = value }

    /**
     * Risk level applied to the [SuperPath] itself (not to the contained paths individually —
     * per-inner-path risk gating is not enforced by the harness; see [SuperPath]).
     */
    var risk: PathRiskLevel
        get() = superPath.riskLevel
        set(value) { superPath.riskLevel = value }

    /**
     * Optional dispatch hint advisory to the LLM. Soft guidance only.
     */
    var dispatchHint: String
        get() = superPath.dispatchHint
        set(value) { superPath.dispatchHint = value }

    /**
     * When true, hidden contained paths are treated identically to unknown paths in LLM-facing
     * replies while traces still record `op = "denied"`.
     */
    var stealthHiddenPaths: Boolean
        get() = superPath.stealthHiddenPaths
        set(value) { superPath.stealthHiddenPaths = value }

    /**
     * When true, [PumpStation] appends a tail-only harness notice to `turnHistory` whenever the
     * visible contained path set changes between turns.
     */
    var notifyOnVisibilityChange: Boolean
        get() = superPath.notifyOnVisibilityChange
        set(value) { superPath.notifyOnVisibilityChange = value }

    /**
     * When true, the static `One of: ...` path-name list is omitted from the auto-generated
     * protocol schema. Automatically implied when any dynamic visibility rule is configured.
     */
    var omitPathNamesFromSchema: Boolean
        get() = superPath.omitPathNamesFromSchema
        set(value) { superPath.omitPathNamesFromSchema = value }

    /**
     * Set a bundle-level access policy evaluated for every contained path on each visibility check.
     */
    fun setAccessPolicy(policy: ((PathObject, PumpStation, MutableMap<String, Any>) -> SuperPathVisibilityDecision)?)
    {
        superPath.setAccessPolicy(policy)
    }

    /**
     * Convenience wrapper over [setAccessPolicy] using a boolean predicate with an optional shared
     * [reasonWhenHidden].
     */
    fun setVisibilityFilter(
        reasonWhenHidden: String? = null,
        filter: ((PathObject, PumpStationTaskState, MutableMap<String, Any>) -> Boolean)?
    )
    {
        superPath.setVisibilityFilter(reasonWhenHidden, filter)
    }

    /**
     * Set a strict router that overrides the built-in envelope + sniff resolution. Return null
     * from the router to defer to the built-in resolution for that call.
     *
     * @param router The routing function, or null to clear.
     */
    fun setCustomRouter(router: ((MultimodalContent, PumpStation, ConverseHistory?, String) -> PathObject?)?)
    {
        superPath.customRouter = router
    }

    /**
     * Declare a contained path inside this [SuperPath]. The contained path is reachable only
     * through the [SuperPath]'s query protocol — it is never registered on the station's
     * path menu.
     *
     * @param containedName The contained path's name (what the LLM targets via `describe` / `invoke`).
     * @param block Builder block configuring the contained [PathObject].
     */
    fun path(containedName: String, block: ContainedPathBlock.() -> Unit)
    {
        val cpb = ContainedPathBlock(containedName)
        cpb.block()
        superPath.addPath(cpb.pathObject)
        if (cpb.aliases.isNotEmpty())
        {
            superPath.registerAliases(containedName, cpb.aliases)
        }

        if (!cpb.hiddenReason.isNullOrBlank())
        {
            superPath.setPathHiddenReason(containedName, cpb.hiddenReason)
        }
        if (cpb.availabilityPredicate != null)
        {
            superPath.setPathAvailability(containedName, cpb.hiddenReason, cpb.availabilityPredicate)
        }
        if (cpb.initiallyHidden)
        {
            superPath.hidePath(containedName, cpb.hiddenReason)
        }
    }

    /**
     * Build and add this [SuperPath] to the parent builder. Validates at build time that the
     * bundle is non-empty and every contained path has at least one execution mechanism —
     * matching the [PathObject] house rule, but without invoking the contained agents'
     * P2PInit (that still happens once, at station init).
     *
     * @return The configured [SuperPath].
     */
    fun build(): SuperPath
    {
        require(superPath.containedPaths.isNotEmpty())
        {
            "superPath('$pathName') requires at least one contained path declared via path(\"name\")."
        }
        for (p in superPath.containedPaths)
        {
            require(p.pathName.isNotBlank())
            {
                "superPath('$pathName') contains a named path with a blank name."
            }
            val hasMechanism = p.isExecutionFunctionSet || p.isInternalAgentSet ||
                (p.pcpSchema != null && p.pcpSchema!!.tpipeOptions.isNotEmpty())
            require(hasMechanism)
            {
                "Contained path '${p.pathName}' in superPath('$pathName') has no execution mechanism. " +
                "Set one of: execution function, internal agent, or a bound PCP function."
            }
        }
        // Auto-generate the cache-stable menu line unless the developer overrode it.
        if (superPath.pathSchema.isBlank())
        {
            superPath.pathSchema = superPath.resolveProtocolSchema()
        }
        builder.pathObjects[pathName] = superPath
        return superPath
    }
}

/**
 * Builder for a contained [PathObject] inside a [SuperPathBlock]. Thin surface over
 * [PathObject] mirroring the [PathBlock] DSL members (minus reserve/harness concerns,
 * which do not apply to contained paths).
 */
@PumpStationDslMarker
class ContainedPathBlock(private val pathName: String)
{
    val pathObject = PathObject()

    init { pathObject.pathName = pathName }

    /**
     * The contained path's description. This is what the dispatch LLM reads in the
     * `list` and `describe` replies, so describe the *inner* path's capability.
     */
    var description: String
        get() = pathObject.pathDescription
        set(value) { pathObject.pathDescription = value }

    /**
     * The contained path's input schema. Drives schema sniffing (required-key match) and
     * is what the `describe` reply surfaces.
     */
    var schema: String
        get() = pathObject.pathSchema
        set(value) { pathObject.pathSchema = value }

    /**
     * Risk level for the contained path. Advisory only — the harness does not run
     * per-inner-path safety gates (contained paths are not in the station's path menu).
     */
    var risk: PathRiskLevel
        get() = pathObject.riskLevel
        set(value) { pathObject.riskLevel = value }

    /**
     * Optional pre-built PCP schema for the contained path.
     */
    var pcpSchema: PcpContext?
        get() = pathObject.pcpSchema
        set(value) { pathObject.pcpSchema = value }

    /**
     * When true, this contained path starts hidden inside its parent [SuperPath].
     */
    var initiallyHidden: Boolean = false

    /**
     * Optional default reason surfaced when this contained path is hidden.
     */
    var hiddenReason: String? = null

    internal var availabilityPredicate: SuperPathAvailabilityPredicate? = null

    private val _aliases = linkedSetOf<String>()

    internal val aliases: Set<String>
        get() = _aliases

    /**
     * Registers an alternate lookup [name] that resolves to this contained path for
     * `describe`, `invoke`, and visibility controls without appearing in `One of: ...` or `op=list`.
     *
     * @param name Alias string to register.
     */
    fun alias(name: String)
    {
        if (name.isNotBlank())
        {
            _aliases.add(name.trim())
        }
    }

    /**
     * Registers alternate lookup [names] for this contained path.
     *
     * @param names Alias strings to register.
     */
    fun aliases(vararg names: String)
    {
        for (name in names)
        {
            alias(name)
        }
    }

    /**
     * Registers a collection of alternate lookup [names] for this contained path.
     *
     * @param names Alias strings to register.
     */
    fun aliases(names: Collection<String>)
    {
        for (name in names)
        {
            alias(name)
        }
    }

    /**
     * Registers a non-sticky dynamic availability predicate for this contained path.
     */
    fun availableWhen(reasonWhenHidden: String? = null, predicate: SuperPathAvailabilityPredicate)
    {
        availabilityPredicate = predicate
        if (reasonWhenHidden != null)
        {
            hiddenReason = reasonWhenHidden
        }
    }

    /**
     * Bind a Kotlin function to this contained path under its own name.
     */
    fun bindFunction(function: KFunction<*>)
    {
        pathObject.bindFunction(function.name, function)
    }

    /**
     * Bind a Kotlin function to this contained path under an explicit name.
     */
    fun bindFunction(name: String, function: KFunction<*>)
    {
        pathObject.bindFunction(name, function)
    }

    /**
     * Set an internal agent to execute this contained path.
     *
     * @param agent The P2PInterface agent to set.
     */
    fun setInternalAgent(agent: P2PInterface)
    {
        pathObject.setInternalAgent(agent)
    }

    /**
     * Set the raw execution function for this contained path.
     *
     * @param function The suspend function to invoke when this contained path is routed to.
     */
    fun setExecutionFunction(function: (suspend (MultimodalContent, PumpStation, ConverseHistory?, String) -> MultimodalContent)?)
    {
        pathObject.setExecutionFunction(function)
    }

    /**
     * Set the output capture function that observes the final [MultimodalContent] just before
     * it returns from the contained path.
     */
    fun setOutputCaptureFunction(func: suspend (content: MultimodalContent) -> Unit)
    {
        pathObject.setOutputCaptureFunction(func)
    }
}

/**
 * Builder for dispatcher rules configuration.
 */
@PumpStationDslMarker
class DispatcherRulesBlock(private val builder: PumpStationBuilder<*>)
{
    /**
     * Set maximum consecutive dispatch turns that can select a specific path.
     *
     * @param pathName Name of the path to limit.
     * @param count Maximum consecutive turns allowed.
     */
    fun maxConsecutive(pathName: String, count: Int)
    {
        builder.dispatcherRules.add(MaxConsecutiveRule(pathName, count))
    }

    /**
     * Require that any of the specified paths have been executed before
     * the given path can be selected.
     *
     * @param pathName Name of the path that has prerequisites.
     * @param requireAny List of path names that must have been executed first.
     */
    fun before(pathName: String, requireAny: List<String>)
    {
        builder.dispatcherRules.add(BeforeRule(pathName, requireAny))
    }

    /**
     * Suggest a path to fire after the given path completes.
     *
     * @param pathName Name of the path that triggers the suggestion.
     * @param suggest Name of the path to suggest after completion.
     */
    fun after(pathName: String, suggest: String)
    {
        builder.dispatcherRules.add(AfterRule(pathName, suggest))
    }

    /**
     * Get all configured dispatcher rules.
     */
    fun getRules(): List<DispatcherRule> = builder.dispatcherRules.toList()
}

//=========================================Dispatcher Rules Types====================================================

/**
 * Sealed class representing all dispatcher rule types.
 */
sealed class DispatcherRule

/**
 * Rule that limits maximum consecutive dispatch turns for a specific path.
 */
data class MaxConsecutiveRule(
    val pathName: String,
    val maxCount: Int
) : DispatcherRule()

/**
 * Rule that requires certain paths to have been executed before
 * a given path can be selected.
 */
data class BeforeRule(
    val pathName: String,
    val requireAny: List<String>
) : DispatcherRule()

/**
 * Rule that suggests a path to fire after a given path completes.
 */
data class AfterRule(
    val pathName: String,
    val suggest: String
) : DispatcherRule()

/**
 * Builder for pause phases. Each `add(phase)` call appends to the parent
 * builder's pause set; the build step forwards to
 * [PumpStation.pauseAt].
 */
@PumpStationDslMarker
class PauseBlock(private val builder: PumpStationBuilder<*>)
{
    /**
     * Add a single phase to the pause set.
     */
    fun add(phase: PumpStationPausePhase)
    {
        builder.pausePhases.add(phase)
    }

    /**
     * Add a vararg list of phases to the pause set.
     */
    fun addAll(phases: Iterable<PumpStationPausePhase>)
    {
        builder.pausePhases.addAll(phases)
    }

    /**
     * Read-only view of the captured phases. Mutate via [add] / [addAll].
     */
    val phases: Set<PumpStationPausePhase> get() = builder.pausePhases
}

/**
 * DSL block for declaring a named gateway agent.
 *
 * Usage:
 * ```kotlin
 * pumpStation {
 *     gateway("todo-check") {
 *         agent = todoPipeline
 *         systemPrompt = "The step is done when the unit test file exists."
 *         userPrompt = "Focus on task 3."
 *         userPromptPlacement = PumpStationGatewayPromptPlacement.BeforeHistory
 *     }
 * }
 * ```
 */
@PumpStationDslMarker
class GatewayBlock
{
    /** The gateway agent. Must be a [Pipeline] so the system prompt can be injected. */
    var agent: Pipeline? = null

    /** Optional per-turn agent factory, evaluated before each invocation. */
    var builderFunction: (suspend (PumpStation) -> P2PInterface)? = null

    /**
     * The saved criteria string. It is appended to the gateway's default contract prompt,
     * so the verdict contract can never be lost.
     */
    var systemPrompt: String? = null

    /** The injectable instruction handed to the gateway on every evaluation. */
    var userPrompt: String? = null

    /** Where [userPrompt] lands in the assembled prompt. */
    var userPromptPlacement: PumpStationGatewayPromptPlacement = PumpStationGatewayPromptPlacement.BeforeHistory

    /** Which history the gateway reads: the curated view or the full event log. */
    var historySource: PumpStationGatewayHistorySource = PumpStationGatewayHistorySource.Summarized

    /** Optional ContextBank page key of a todo list this gateway is bound to. */
    var todoPageKey: String? = null

    /** Optional todo task number this gateway is bound to. */
    var todoTaskNumber: Int? = null

    /**
     * When true, advertises `gatewayRequest` and this gateway's name in the dispatch LLM's
     * JSON schema. Defaults to false (programmatic-only via `PumpStation.signalGateway`).
     */
    var llmRequestable: Boolean = false

    /**
     * Build the runtime configuration for this gateway.
     *
     * @param name The gateway name.
     * @return The configuration.
     */
    internal fun toConfig(name: String): PumpStationGatewayConfig = PumpStationGatewayConfig(
        name = name,
        agent = agent,
        builderFunction = builderFunction,
        systemPrompt = systemPrompt,
        userPrompt = userPrompt,
        userPromptPlacement = userPromptPlacement,
        historySource = historySource,
        todoPageKey = todoPageKey,
        todoTaskNumber = todoTaskNumber,
        llmRequestable = llmRequestable
    )
}

/**
 * DSL block for declaring a stage in the ordered gateway stage sequence.
 *
 * Usage:
 * ```kotlin
 * pumpStation {
 *     gatewayStage("implementation") {
 *         gateway = "todo-check"
 *         setVisiblePaths("write-tests", "run-tests")
 *         enableHarnessAgent("reviewer")
 *     }
 * }
 * ```
 */
@PumpStationDslMarker
class GatewayStageBlock
{
    /** The gateway that gates this stage. */
    var gateway: String = ""

    /**
     * When false, a "not complete" verdict still advances the stage. Use this for advisory
     * gates, and as the escape hatch for a gate that cannot be satisfied.
     */
    var gateBlocking: Boolean = true

    internal val actions: MutableList<PumpStationStageAction> = mutableListOf()

    /** Reveal a reserve path when this stage becomes active. */
    fun revealPath(pathName: String)
    {
        actions.add(PumpStationStageAction.RevealPath(pathName))
    }

    /** Hide a path when this stage becomes active. */
    fun hidePath(pathName: String)
    {
        actions.add(PumpStationStageAction.HidePath(pathName))
    }

    /** Replace the entire visible path set when this stage becomes active. */
    fun setVisiblePaths(vararg pathNames: String)
    {
        actions.add(PumpStationStageAction.SetVisiblePaths(pathNames.toList()))
    }

    /** Hide a contained path inside a [SuperPath] when this stage becomes active. */
    fun hideSuperPathMember(superPathName: String, memberPathName: String, reason: String? = null)
    {
        actions.add(PumpStationStageAction.HideSuperPathMember(superPathName, memberPathName, reason))
    }

    /** Show a contained path inside a [SuperPath] when this stage becomes active. */
    fun showSuperPathMember(superPathName: String, memberPathName: String)
    {
        actions.add(PumpStationStageAction.ShowSuperPathMember(superPathName, memberPathName))
    }

    /** Replace the visible contained path set inside a [SuperPath] when this stage becomes active. */
    fun setSuperPathVisibleMembers(superPathName: String, vararg memberPathNames: String, hiddenReason: String? = null)
    {
        actions.add(PumpStationStageAction.SetSuperPathVisibleMembers(superPathName, memberPathNames.toList(), hiddenReason))
    }

    /** Enable a named harness agent slot when this stage becomes active. */
    fun enableHarnessAgent(slotName: String)
    {
        actions.add(PumpStationStageAction.SetHarnessAgentEnabled(slotName, true))
    }

    /** Disable a named harness agent slot when this stage becomes active. */
    fun disableHarnessAgent(slotName: String)
    {
        actions.add(PumpStationStageAction.SetHarnessAgentEnabled(slotName, false))
    }

    /** Replace the entire harness agent roster when this stage becomes active. */
    fun setHarnessAgents(vararg slots: HarnessAgentSlot)
    {
        actions.add(PumpStationStageAction.SetHarnessAgents(slots.toList()))
    }

    /** Change a station setting when this stage becomes active. */
    fun setSetting(setting: PumpStationGatewaySetting, value: PumpStationGatewaySettingValue)
    {
        actions.add(PumpStationStageAction.SetSetting(setting, value))
    }

    /** Arbitrary reconfiguration to run when this stage becomes active. */
    fun onEnter(action: suspend (PumpStation) -> Unit)
    {
        actions.add(PumpStationStageAction.Custom(action))
    }

    /**
     * Build the runtime stage definition.
     *
     * @param name The stage name.
     * @return The stage.
     */
    internal fun toStage(name: String): PumpStationGatewayStage = PumpStationGatewayStage(
        name = name,
        gateway = gateway,
        gateBlocking = gateBlocking,
        onEnter = actions.toList()
    )
}

/**
 * Optional body for `harnessAgent { }` / `harnessAgentBuilder { }` blocks.
 * Currently a no-op container - the harness agent slot is built from the
 * function args alone. Kept as a typed hook for future per-slot
 * configuration (priority, weight, conditional attachment, etc.).
 */
@PumpStationDslMarker
class HarnessAgentSlotDsl
{
    // Reserved for future per-slot configuration. Intentionally empty so the
    // call-site shape matches the rest of the DSL.
}

//=========================================Entry Point=============================================================

/**
 * Entry point for the PumpStation DSL.
 *
 * @param name Unique name for this PumpStation instance.
 * @param block Builder block that configures the PumpStation.
 * @return Fully configured PumpStation ready for initialization.
 */
fun pumpStation(name: String, block: PumpStationBuilder<PumpStationStage.Initial>.() -> Unit): PumpStation
{
    val initialBuilder = PumpStationBuilder<PumpStationStage.Initial>(name)
    PumpStationBuilder.pushBuilder(initialBuilder)
    initialBuilder.block()
    // After the block runs, the top-of-stack is either the initial builder
    // (no path/reservePath was called - but we have a runtime require() for
    // that) or the most-recently-promoted Ready-stage builder.
    val finalBuilder = PumpStationBuilder.popBuilder() ?: initialBuilder
    return finalBuilder.build()
}

/**
 * Factory function to create the initial [PumpStationBuilder] in the
 * [PumpStationStage.Initial] stage. Mirrors [manifoldBuilder] from
 * [ManifoldDsl].
 */
fun pumpStationBuilder(name: String): PumpStationBuilder<PumpStationStage.Initial>
{
    return PumpStationBuilder<PumpStationStage.Initial>(name)
}

/**
 * Standalone entry point for constructing a [PathObject] outside the [pumpStation] harness context.
 * Mirrors the [pumpStation] / [pumpStationBuilder] dual pattern in a single call. The returned [PathObject]
 * is fully configured and ready to attach to any harness via [PumpStation.addPath].
 *
 * @param pathName Unique name for the path.
 * @param block Builder block that configures the path.
 * @return Fully configured [PathObject].
 */
fun pathObject(pathName: String, block: PathBuilder.() -> Unit): PathObject
{
    val builder = PathBuilder(pathName)
    builder.block()
    return builder.build()
}

/**
 * Factory function to create a standalone [PathBuilder] for staged/manual construction. Mirrors
 * [pumpStationBuilder] for the path-level DSL.
 *
 * @param pathName Unique name for the path.
 */
fun pathObjectBuilder(pathName: String): PathBuilder
{
    return PathBuilder(pathName)
}

//=========================================Tracing DSL================================================================

/**
 * Nested DSL block for configuring [PumpStation] tracing. Mirrors the Manifold/Junction tracing
 * patterns. Usage:
 *
 * ```
 * pumpStation("MyAgent") {
 *     tracing {
 *         enabled()
 *         detailLevel(TraceDetailLevel.VERBOSE)
 *         outputFormat(TraceFormat.HTML)
 *         autoExport(enabled = true, path = "~/.my-traces/")
 *     }
 *     // ... agents, paths, etc.
 * }
 * ```
 */
@PumpStationDslMarker
class PumpStationTracingDsl
{
    private var config = TraceConfig(enabled = true)

    /**
     * Enable (or explicitly disable) tracing. Defaults to enabling.
     */
    fun enabled(enabled: Boolean = true): PumpStationTracingDsl
    {
        config = config.copy(enabled = enabled)
        return this
    }

    /**
     * Set the maximum number of trace events retained per trace.
     */
    fun maxHistory(count: Int): PumpStationTracingDsl
    {
        config = config.copy(maxHistory = count)
        return this
    }

    /**
     * Set the trace output format. Used by [PumpStation.getTraceReport] when no format is supplied.
     */
    fun outputFormat(format: TraceFormat): PumpStationTracingDsl
    {
        config = config.copy(outputFormat = format)
        return this
    }

    /**
     * Set the detail level. Lower levels gate out DETAILED/INTERNAL events.
     */
    fun detailLevel(level: TraceDetailLevel): PumpStationTracingDsl
    {
        config = config.copy(detailLevel = level)
        return this
    }

    /**
     * Enable automatic file export after each run.
     *
     * @param enabled Whether automatic export is enabled.
     * @param path Destination directory; defaults to the active instance's trace directory.
     * @return This DSL for method chaining.
     */
    fun autoExport(enabled: Boolean = true, path: String = com.TTT.Config.TPipeConfig.getTraceDir()): PumpStationTracingDsl
    {
        config = config.copy(autoExport = enabled, exportPath = path)
        return this
    }

    /**
     * Include the context snapshot on every event (slightly larger trace, more replayable).
     */
    fun includeContext(include: Boolean = true): PumpStationTracingDsl
    {
        config = config.copy(includeContext = include)
        return this
    }

    /**
     * Include event metadata (path names, risk levels, fill ratios, etc.) in the trace.
     */
    fun includeMetadata(include: Boolean = true): PumpStationTracingDsl
    {
        config = config.copy(includeMetadata = include)
        return this
    }

    /**
     * Include raw binary payloads inside trace event content and context snapshots.
     *
     * @param include Whether to keep raw binary bytes/base64 in trace copies.
     * @return This DSL for method chaining.
     */
    fun includeBinaryInTrace(include: Boolean = true): PumpStationTracingDsl
    {
        config = config.copy(includeBinaryInTrace = include)
        return this
    }

    /**
     * Attach [com.TTT.Debug.TraceEvent.contextSnapshot] only on lifecycle boundary events
     * instead of duplicating history on every event.
     *
     * @param boundariesOnly Whether to restrict context snapshots to boundary events.
     * @return This DSL for method chaining.
     */
    fun snapshotContextOnBoundariesOnly(boundariesOnly: Boolean = true): PumpStationTracingDsl
    {
        config = config.copy(snapshotContextOnBoundariesOnly = boundariesOnly)
        return this
    }

    /**
     * Replace the entire configuration with a pre-built [TraceConfig].
     */
    fun config(configuration: TraceConfig): PumpStationTracingDsl
    {
        config = configuration
        return this
    }

    /**
     * Build the immutable [TraceConfig] captured by this DSL block.
     */
    fun build(): TraceConfig = config
}

//=========================================Steering Policy Builder===================================================

/**
 * DSL builder for the steering policy block. Holds initial persistent overlays
 * and one-shot instructions to be applied when the PumpStation is built.
 *
 * Usage:
 * ```
 * pumpStation("example") {
 *     steeringPolicy {
 *         persistentOverlay(
 *             PumpStationPausePhase.BeforeJudge,
 *             MultimodalContent(text = "Always verify the user's last request.")
 *         )
 *         phaseBoundContent(
 *             PumpStationPausePhase.AfterDispatch,
 *             MultimodalContent(text = "Check the async channel for pending path results.")
 *         )
 *     }
 * }
 * ```
 */
@PumpStationDslMarker
class SteeringPolicyBuilder
{
    private val persistentOverlays: MutableMap<PumpStationPausePhase, MultimodalContent> = mutableMapOf()
    private val oneShotInstructions: MutableMap<PumpStationPausePhase, MutableList<MultimodalContent>> = mutableMapOf()

    /** Routing mode for phase steering controls issued against this station. */
    var targetMode: PumpStationControlTargetMode = PumpStationControlTargetMode.DeepestActive

    /**
     * Set a persistent overlay for [phase]. The instruction fires on every occurrence
     * of [phase] until replaced by another `persistentOverlay` call or cleared at runtime.
     */
    fun persistentOverlay(phase: PumpStationPausePhase, content: MultimodalContent)
    {
        persistentOverlays[phase] = content
    }

    /**
     * Convenience overload accepting a plain text string. Constructs a [MultimodalContent]
     * with the given text and registers it as a persistent overlay.
     */
    fun persistentOverlay(phase: PumpStationPausePhase, text: String)
    {
        persistentOverlays[phase] = MultimodalContent(text = text)
    }

    /**
     * Enqueue a one-shot instruction for [phase]. It fires at the next occurrence of
     * [phase] and is then discarded.
     */
    fun phaseBoundContent(phase: PumpStationPausePhase, content: MultimodalContent)
    {
        oneShotInstructions.getOrPut(phase) { mutableListOf() }.add(content)
    }

    /**
     * Convenience overload accepting a plain text string. Constructs a [MultimodalContent]
     * with the given text and enqueues it as a one-shot.
     */
    fun phaseBoundContent(phase: PumpStationPausePhase, text: String)
    {
        oneShotInstructions.getOrPut(phase) { mutableListOf() }.add(MultimodalContent(text = text))
    }

    /**
     * Build the configuration object that the [PumpStationBuilder.build] method
     * will pass to the [PumpStationSteeringService] constructor.
     */
    internal fun build(): PumpStationSteeringConfiguration
    {
        return PumpStationSteeringConfiguration(
            initialPersistentOverlays = persistentOverlays.toMap(),
            initialOneShotInstructions = oneShotInstructions.mapValues { it.value.toList() },
            targetMode = targetMode
        )
    }
}

//=========================================Wait Policy Block=========================================================

/**
 * Configuration block set via `pumpStation { waitPolicy { ... } }`. Declares
 * the wait / join behavior of the built station: whether a MultiPath dispatch
 * joins on all in-flight paths, and the default timeout for joins /
 * [PumpStation.waitUntil] calls.
 *
 * The block builds a [PumpStationWaitConfiguration] that
 * [PumpStationBuilder.build] applies through the public fluent setters.
 */
@PumpStationDslMarker
class WaitPolicyBuilder
{
    /**
     * When true, a MultiPath dispatch that fans out a batch of async paths
     * joins on [AllPathsSettled] before the loop advances. Defaults to false
     * to preserve the existing fire-and-collect behavior.
     */
    var joinAllPathsOnMultiDispatch: Boolean = false

    /**
     * Default timeout in milliseconds for joins and [PumpStation.waitUntil]
     * calls that pass no explicit timeout. Null (the default) means unbounded
     * until the condition is satisfied. A timed-out join degrades to
     * warn + continue.
     */
    var defaultTimeoutMs: Long? = null

    /**
     * Build the [PumpStationWaitConfiguration] the
     * [PumpStationBuilder.build] method applies to the built station.
     */
    internal fun build(): PumpStationWaitConfiguration
    {
        return PumpStationWaitConfiguration(
            joinAllPathsOnMultiDispatch = joinAllPathsOnMultiDispatch,
            defaultTimeoutMs = defaultTimeoutMs,
            defaultPollIntervalMs = 50,
            initialWaits = emptyList()
        )
    }
}

//=========================================Force Policy Block=========================================================

/**
 * Configuration captured from the `forcePolicy { }` DSL block and applied to a
 * [PumpStation] at construction. Each declared target is armed as a one-shot force.
 */
class PumpStationForceConfiguration(
    val initialForces: Set<PumpStationForceTarget> = emptySet()
)

/**
 * DSL block for declaring force flags via `pumpStation { forcePolicy { ... } }`.
 *
 * Mirrors the shape of [WaitPolicyBuilder] and [SteeringPolicyBuilder] for force
 * flags.
 *
 * Usage:
 * ```
 * pumpStation {
 *     forcePolicy {
 *         force(PumpStationForceTarget.Compaction)
 *     }
 * }
 * ```
 */
@PumpStationDslMarker
class PumpStationForcePolicyBuilder
{
    /** The targets armed once at construction time. */
    val initialForces: MutableSet<PumpStationForceTarget> = mutableSetOf()

    /**
     * Arm [target] at construction time. The subsystem fires at the first gate that
     * evaluates it, even when its own interval or threshold would skip it.
     *
     * @param target The subsystem to force-activate.
     */
    fun force(target: PumpStationForceTarget)
    {
        initialForces.add(target)
    }

    /**
     * Build the [PumpStationForceConfiguration] the [PumpStationBuilder.build] method
     * applies to the built station.
     */
    internal fun build(): PumpStationForceConfiguration =
        PumpStationForceConfiguration(initialForces.toSet())
}

//=========================================Interrupt Policy Block====================================================

/**
 * Configuration block set via `pumpStation { interruptPolicy { ... } }`. Holds
 * the initial interrupts queued at construction time. Unlike steering, there
 * is no persistent overlay — interrupts are inherently discrete.
 */
data class PumpStationInterruptConfiguration(
    val initialQueue: Map<PumpStationPausePhase, List<MultimodalContent>> = emptyMap()
)
{
    /** Routing mode for momentary controls created from this configuration. */
    var targetMode: PumpStationControlTargetMode = PumpStationControlTargetMode.DeepestActive

    /** Constructor that adds target routing without changing the original data-class ABI. */
    constructor(
        initialQueue: Map<PumpStationPausePhase, List<MultimodalContent>>,
        targetMode: PumpStationControlTargetMode
    ) : this(initialQueue)
    {
        this.targetMode = targetMode
    }
}

/**
 * DSL block for seeding [PumpStationInterruptService] at construction time.
 * Mirrors the shape of [SteeringPolicyBuilder] but for interrupts.
 *
 * Usage:
 * ```
 * pumpStation {
 *     interruptPolicy {
 *         initialQueue[BeforeJudge] = listOf(MultimodalContent(text = "preloaded"))
 *     }
 * }
 * ```
 */
@PumpStationDslMarker
class PumpStationInterruptPolicyBuilder
{
    /** Routing mode for momentary interrupt controls. */
    var targetMode: PumpStationControlTargetMode = PumpStationControlTargetMode.DeepestActive

    /**
     * Initial queue, exposed as a MutableMap so the DSL caller can use both
     * the function-call form (`initialQueue(phase, contents)`) and the
     * indexer form (`initialQueue[BeforeJudge] = listOf(...)`).
     */
    val initialQueue: MutableMap<PumpStationPausePhase, List<MultimodalContent>> = mutableMapOf()

    /**
     * Seed the initial queue for [phase]. The entries are enqueued in order at
     * construction time, so the first one fires as the first interrupt.
     */
    fun initialQueue(phase: PumpStationPausePhase, contents: List<MultimodalContent>)
    {
        initialQueue[phase] = contents
    }

    internal fun build(): PumpStationInterruptConfiguration
    {
        return PumpStationInterruptConfiguration(
            initialQueue = initialQueue.toMap(),
            targetMode = targetMode
        )
    }
}

//=========================================KillSwitch Block========================================================

/**
 * DSL block for configuring a [KillSwitch] on a [PumpStationBuilder]. Captures the
 * input/output token limits and an optional trip callback, then produces an immutable
 * [KillSwitch] via [build]. Mirrors the block style used by [PumpStationTracingDsl].
 *
 * Example:
 * ```
 * pumpStation("my-station") {
 *     killSwitch {
 *         inputTokenLimit = 100_000
 *         outputTokenLimit = 50_000
 *         onTripped = { ctx ->
 *             logger.error("Kill switch tripped: ${ctx.reason}")
 *             throw KillSwitchException(ctx)
 *         }
 *     }
 * }
 * ```
 */
@PumpStationDslMarker
class KillSwitchBlock
{
    /** Maximum tokens allowed for input (prompt + context). null = no limit. */
    var inputTokenLimit: Int? = null

    /** Maximum tokens allowed for output (response + reasoning). null = no limit. */
    var outputTokenLimit: Int? = null

    /**
     * Callback invoked when the kill switch trips. Default throws [com.TTT.P2P.KillSwitchException].
     * Typed as `(KillSwitchContext) -> Unit` in the DSL to allow custom handlers (e.g. logging
     * before re-throwing). When null, the built [KillSwitch] uses the package default
     * `onTripped` which throws [com.TTT.P2P.KillSwitchException].
     */
    var onTripped: ((KillSwitchContext) -> Unit)? = null

    /**
     * Build the immutable [KillSwitch] captured by this DSL block. When [onTripped] is null,
     * the default throwing callback is used so the harness loop's [com.TTT.P2P.KillSwitchException]
     * catch can transition the run to a [com.TTT.Pipeline.PumpStationError.KillSwitchTripped] state.
     */
    fun build(): KillSwitch
    {
        val handler = onTripped
        return if (handler == null)
        {
            KillSwitch(
                inputTokenLimit = inputTokenLimit,
                outputTokenLimit = outputTokenLimit
            )
        }
        else
        {
            KillSwitch(
                inputTokenLimit = inputTokenLimit,
                outputTokenLimit = outputTokenLimit,
                onTripped = { ctx ->
                    handler(ctx)
                    // If the user's callback returns without throwing, fall through to the
                    // default behavior so the harness still gets a deterministic termination
                    // signal. This matches the contract of (KillSwitchContext) -> Nothing but
                    // surfaces the user's handler result through the standard failure path.
                    throw com.TTT.P2P.KillSwitchException(ctx)
                }
            )
        }
    }
}

//=========================================Compaction Block=========================================================

/**
 * DSL block for configuring the PumpStation v3 compaction orchestrator. Captures the
 * strategy, threshold, fan-out mode, retry budget, chunk budgets, and the pre-prune /
 * rollback DITL hooks, then applies them to the built station via [PumpStationBuilder.build].
 *
 * Mirrors the block style used by [PumpStationTracingDsl] and [KillSwitchBlock]. Every
 * field is optional; unset fields fall back to the [PumpStation] defaults
 * (Whole strategy, 0.8 threshold, Sequential fan-out, 2 attempts, etc.).
 *
 * Example:
 * ```
 * pumpStation("my-station") {
 *     compaction {
 *         strategy = PumpStationCompactionStrategy.Hybrid
 *         fanout = ChunkFanoutMode.Parallel
 *         maxAttempts = 2
 *         chunkTokenBudget = 1500
 *         maxBackups = 3
 *         prePrune { turns, _ -> turns.filter { it.content.text.isNotBlank() } }
 *         onRolledBack { backup, reason, _ -> null }
 *     }
 * }
 * ```
 */
@PumpStationDslMarker
class CompactionBlock
{
    /** Compaction strategy. Null = leave the [PumpStation] default. */
    var strategy: PumpStationCompactionStrategy? = null

    /** Context fill ratio that triggers compaction. Null = leave the default. */
    var threshold: Double? = null

    /** Chunk fan-out mode for the [PumpStationCompactionStrategy.Chunked] strategy. */
    var fanout: ChunkFanoutMode? = null

    /** Maximum number of compaction attempts before handing off to truncation. */
    var maxAttempts: Int? = null

    /** Token budget per chunk for the Chunked strategy. */
    var chunkTokenBudget: Int? = null

    /** Hard cap on the number of chunks produced by a single attempt. */
    var maxChunks: Int? = null

    /** Semaphore permit count for the [ChunkFanoutMode.Parallel] strategy. */
    var maxParallelChunks: Int? = null

    /** Maximum number of [CompactionBackup] snapshots retained. */
    var maxBackups: Int? = null

    /** Headroom threshold for Hybrid -> Whole. */
    var hybridWholeHeadroom: Double? = null

    /** Replace the default pre-prune transform. */
    var prePruneTransform: (suspend (List<ConverseData>, PumpStation) -> List<ConverseData>)? = null

    /** DITL hook fired when a [CompactionBackup] is restored. */
    var rolledBackFunction: (suspend (CompactionBackup, String, PumpStation) -> CompactionBackup?)? = null

    /**
     * Register a pre-prune transform. Convenience for the most common use case.
     * Equivalent to setting [prePruneTransform] directly.
     */
    fun prePrune(transform: suspend (List<ConverseData>, PumpStation) -> List<ConverseData>)
    {
        prePruneTransform = transform
    }

    /**
     * Register a rollback DITL hook. Convenience for the most common use case.
     * Equivalent to setting [rolledBackFunction] directly.
     */
    fun onRolledBack(handler: suspend (CompactionBackup, String, PumpStation) -> CompactionBackup?)
    {
        rolledBackFunction = handler
    }
}

/**
 * DSL block for PumpStation prompt transport and latest-output placement.
 */
@PumpStationDslMarker
class PromptConfigurationBlock(private val builder: PumpStationBuilder<*>)
{
    /** History transport used by judge, dispatch, and goal content. */
    var historyTransport: PumpStationHistoryTransport
        get() = builder.historyTransport
        set(value) { builder.historyTransport = value }

    /** History source used by goal validation; defaults to curated history. */
    var goalHistorySource: PumpStationGoalHistorySource
        get() = builder.goalHistorySource
        set(value) { builder.goalHistorySource = value }

    /** Whether latest prior agent output is injected into dispatch text. */
    var latestContentInjectionEnabled: Boolean
        get() = builder.latestContentInjectionEnabled
        set(value) { builder.latestContentInjectionEnabled = value }

    /** Position of latest prior agent output in dispatch text. */
    var latestContentPosition: PumpStationLatestContentPosition
        get() = builder.latestContentPosition
        set(value) { builder.latestContentPosition = value }

    /** Whether exact latest-output duplicates in turn history are suppressed. */
    var deduplicateLatestContentAgainstHistory: Boolean
        get() = builder.deduplicateLatestContentAgainstHistory
        set(value) { builder.deduplicateLatestContentAgainstHistory = value }

    /**
     * Whether MultiPath dispatches record compact `PathRequestList` JSON assistant entries
     * and drained async path results record attributed `[Path Result: ...]` harness entries.
     */
    var recordMultiPathCallAttribution: Boolean
        get() = builder.recordMultiPathCallAttribution
        set(value) { builder.recordMultiPathCallAttribution = value }
}


/**
 * DSL builder for [PumpStationPathLoopDetectionConfig].
 */
@PumpStationDslMarker
class PumpStationPathLoopDetectionBuilder
{
    /** Maximum identical `(effectivePathName, inputHash)` calls in [identicalCallWindow]. Null disables. */
    var maxIdenticalCalls: Int? = 3

    /** Sliding observation window size for [maxIdenticalCalls]. */
    var identicalCallWindow: Int = 8

    /** Maximum consecutive repeats of a length `2..maxCycleLength` cycle. Null disables. */
    var maxCycleRepeats: Int? = 3

    /** Maximum cycle length checked by [maxCycleRepeats]. */
    var maxCycleLength: Int = 4

    /** Maximum consecutive identical non-empty outputs from the same effective path. Null disables. */
    var maxConsecutiveSameOutput: Int? = 5

    /** Optional soft ceiling on consecutive calls to the same outer path. Null disables. */
    var maxConsecutiveSameOuterPath: Int? = null

    /** Minimum harness turns between repeated triggers for the same loop signature. */
    var minTurnsBetweenTriggers: Int = 4

    /** Whether a detected loop wakes `healthAgent` or enqueues a direct `BeforeDispatch` steering hint. */
    var action: PathLoopAction = PathLoopAction.TriggerHealthAgent

    /** When true, runs the loop-triggered health check synchronously even if concurrency mode is `Async`. */
    var blockOnLoopTrigger: Boolean = false

    /** Outer or effective path names (or `/tool` suffixes) excluded from loop detection. */
    var exemptPaths: Set<String> = emptySet()

    /** Outer or effective path names (or `/tool` suffixes) whose completion advances the progress epoch. */
    var progressResetPaths: Set<String> = emptySet()

    /** Optional formatter for [PathLoopAction.SteerDirectly] steering hints. */
    var directSteeringHintBuilder: ((PathLoopSignal) -> String)? = null

    /**
     * Builds the immutable [PumpStationPathLoopDetectionConfig].
     */
    internal fun build(): PumpStationPathLoopDetectionConfig = PumpStationPathLoopDetectionConfig(
        maxIdenticalCalls = maxIdenticalCalls,
        identicalCallWindow = identicalCallWindow,
        maxCycleRepeats = maxCycleRepeats,
        maxCycleLength = maxCycleLength,
        maxConsecutiveSameOutput = maxConsecutiveSameOutput,
        maxConsecutiveSameOuterPath = maxConsecutiveSameOuterPath,
        minTurnsBetweenTriggers = minTurnsBetweenTriggers,
        action = action,
        blockOnLoopTrigger = blockOnLoopTrigger,
        exemptPaths = exemptPaths,
        progressResetPaths = progressResetPaths,
        directSteeringHintBuilder = directSteeringHintBuilder
    )
}

