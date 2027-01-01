package com.TTT.Pipeline

import com.TTT.Context.ContextAccessDeniedException
import com.TTT.Context.ContextAccess
import com.TTT.Context.ContextAccessScope
import com.TTT.Context.ConverseData
import com.TTT.Context.ConverseHistory
import com.TTT.Context.ConverseRole
import com.TTT.Context.LoreBook
import com.TTT.Enums.MemoryWriteKind
import com.TTT.Enums.PumpStationForceTarget
import com.TTT.P2P.KillSwitch
import com.TTT.P2P.KillSwitchContext
import com.TTT.P2P.KillSwitchException
import com.TTT.P2P.P2PInterface
import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.Pipe
import com.TTT.Pipe.TokenBudgetSettings
import com.TTT.Util.deserialize
import com.TTT.Util.extractJson
import com.TTT.Debug.PipeTracer
import com.TTT.Debug.RemoteTraceConfig
import com.TTT.Debug.TraceFormat
import com.TTT.Util.serialize
import com.TTT.Util.deepCopy
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import java.util.UUID
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/**
 * PumpStation loop body. Houses runHarnessLoop, runTurn, runPreInitPhase,
 * runFinalizationPhase, and the per-phase methods (runJudgePhase, etc.).
 *
 * This file is split out from PumpStation.kt to keep each file focused.
 * All methods here operate on the PumpStation instance via internal access.
 */

private val resumeSignal = Channel<Unit>(Channel.RENDEZVOUS)

/**
 * Fallback budget for awaiting a forced async subsystem when the station's
 * memory-update timeout is not a positive value.
 */
private const val DEFAULT_FORCED_AWAIT_TIMEOUT_MS = 30_000L

/**
 * Returns the list of path descriptors currently visible to the dispatch agent.
 */
internal fun PumpStation.getVisibleDescriptors(): List<PathDescriptionData> =
    getVisiblePathDescriptorsForDispatch().paths

/**
 * Diffs visible inner paths on every visible [SuperPath] with `notifyOnVisibilityChange = true`,
 * emitting [SuperPathVisibilityChanged] and appending a prefix-cache-friendly `ConverseRole.harness`
 * notice to the tail of [PumpStation.turnHistory] whenever the visible set changed.
 */
internal fun PumpStation.syncSuperPathVisibilityNotices()
{
    for (sp in visibleSuperPaths())
    {
        if (!sp.notifyOnVisibilityChange) continue
        val diff = sp.pollVisibilityDiff(this) ?: continue

        emitEventInternal(SuperPathVisibilityChanged(
            runId = taskState.runId,
            turnIndex = taskState.turnIndex,
            superPathName = sp.pathName,
            visiblePathNames = diff.visiblePathNames,
            hiddenPathNames = diff.hiddenPathNames,
            newlyShown = diff.newlyShown,
            newlyHidden = diff.newlyHidden
        ))

        val availableText = if (diff.visiblePathNames.isEmpty()) "(none)" else diff.visiblePathNames.joinToString(", ")
        val parts = mutableListOf<String>()
        if (diff.newlyShown.isNotEmpty())
        {
            parts.add("newly available: ${diff.newlyShown.joinToString(", ")}")
        }
        if (!sp.stealthHiddenPaths && diff.newlyHidden.isNotEmpty())
        {
            parts.add("now unavailable: ${diff.newlyHidden.joinToString(", ")}")
        }
        val deltaSuffix = if (parts.isNotEmpty()) " (${parts.joinToString("; ")})" else ""
        val notice = "[Harness Notice] SuperPath '${sp.pathName}' available paths updated$deltaSuffix — currently available: $availableText."
        turnHistory.add(
            ConverseData(
                role = ConverseRole.harness,
                content = MultimodalContent(text = notice)
            )
        )
    }
}

/**
 * R.1: Refresh agent instances per turn. Invokes builder functions to get
 * fresh, thread-safe agent instances for this turn. If no builder is set,
 * the existing instance is kept.
 */
internal suspend fun PumpStation.refreshAgentInstances()
{
    judgeAgentBuilderFunction?.let { fn ->
        judgeAgent = fn(this)
        judgeAgent?.setParentInterface(this)
        judgeAgent?.P2PInit()
    }
    dispatchAgentBuilderFunction?.let { fn ->
        dispatchAgent = fn(this)
        dispatchAgent?.setParentInterface(this)
        dispatchAgent?.P2PInit()
    }
    goalAgentBuilderFunction?.let { fn ->
        goalAgent = fn(this)
        goalAgent?.setParentInterface(this)
        goalAgent?.P2PInit()
    }
    applyTodoConfigurationToAgents()
}

/**
 * R.2: Refresh system prompts on all relevant pipelines. Custom prompts are
 * used if set; otherwise auto-injected defaults are applied. The dispatch
 * pipe always has enableHarnessMode() called so path descriptors are re-injected.
 */
internal fun PumpStation.refreshPipelinesPrompts()
{
    val judgePrompt = customJudgeSystemPrompt ?: buildJudgeSystemPrompt()
    val dispatchPrompt = customDispatchSystemPrompt ?: buildDispatchSystemPrompt()
    val goalPrompt = customGoalSystemPrompt ?: buildGoalSystemPrompt()
    val healthPrompt = customHealthSystemPrompt ?: buildHealthSystemPrompt()
    val lorebookPrompt = customLorebookSystemPrompt ?: buildLorebookSystemPrompt()

    applyPromptsToPipeline(judgeAgent, judgePrompt, buildJudgeFooter())
    applyPromptsToPipeline(dispatchAgent, dispatchPrompt, buildDispatchFooter())
    if(goalAgent is Pipeline)
    {
        applyPromptsToPipeline(goalAgent as Pipeline, goalPrompt, null)
    }

    if(healthAgentInternal is Pipeline && !healthCheckInFlightInternal.get())
    {
        applyPromptsToPipeline(healthAgentInternal as Pipeline, healthPrompt, null)
    }

    if(lorebookAgentInternal is Pipeline)
    {
        applyPromptsToPipeline(lorebookAgentInternal as Pipeline, lorebookPrompt, null)
    }
}

internal fun PumpStation.applyPromptsToPipeline(
    agent: Pipeline?,
    customPrompt: String?,
    customFooter: String?
)
{
    if (agent == null) return
    // Prompt application can be the first operation that needs the pipeline's
    // ownership chain. Attach an otherwise-unparented agent before applying
    // the prompt so dispatch harness-mode injection can reach this station.
    // Preserve explicit nesting supplied by the caller.
    if(agent.getParentP2PInterface() == null)
    {
        agent.setParentInterface(this)
    }

    val pipes = agent.getPipes()
    for (pipe in pipes)
    {
        val prompt = customPrompt ?: defaultPromptFor(agent)
        val footer = customFooter ?: defaultFooterFor(agent)
        pipe.setSystemPrompt(prompt)
        pipe.setFooterPrompt(footer)
        pipe.setImplementationPlanOverlay(implementationPlanInternal)
        if (agent == dispatchAgent) pipe.enableHarnessMode()
        pipe.applySystemPrompt()
    }
}

internal fun PumpStation.defaultPromptFor(agent: P2PInterface): String
{
    return when (agent)
{
        judgeAgent -> DEFAULT_JUDGE_PROMPT
        dispatchAgent -> DEFAULT_DISPATCH_PROMPT
        goalAgent -> DEFAULT_GOAL_PROMPT
        healthAgentInternal -> DEFAULT_HEALTH_PROMPT
        lorebookAgentInternal -> DEFAULT_LOREBOOK_PROMPT
        else -> "You are an agent in an agentic harness."
    }
}

internal fun PumpStation.defaultFooterFor(agent: P2PInterface): String
{
    return when (agent)
{
        judgeAgent -> DEFAULT_JUDGE_FOOTER
        dispatchAgent -> DEFAULT_DISPATCH_FOOTER
        else -> ""
    }
}

/**
 * Check pause guards at a phase boundary. Returns true to continue, false to halt.
 * Suspends if a pause is requested at this phase until resume() is called.
 */
internal suspend fun PumpStation.checkPauseGuards(phase: PumpStationPausePhase): Boolean
{
    // KillSwitch check
    if (killSwitch != null && taskState.exitReason == PumpStationExitReason.KillSwitchTripped)
{
        return false
    }
    if (taskState.exitReason != null) return false
    if (taskState.isPaused && phase in taskState.pausedAt)
{
        emitEventInternal(HarnessSuspended(
            runId = taskState.runId,
            turnIndex = taskState.turnIndex,
            pausedAt = taskState.pausedAt,
            reason = taskState.pauseReason
        ))
        awaitResumeSignal()
    }
    return true
}

private suspend fun PumpStation.awaitResumeSignal()
{
    resumeSignal.receive()
}

/**
 * Wakes up a suspended checkPauseGuards call. Called by PumpStation.resume()
 * after the bookkeeping (clearing isPaused, pausedAt, pauseReason) and after
 * emitting HarnessResumed.
 */
internal fun PumpStation.notifyResume()
{
    resumeSignal.trySend(Unit)
}

/**
 * Drain the steering service for [phase] and append each returned entry to
 * turnHistory. Called at every phase boundary in the harness loop, BEFORE
 * the phase-specific work begins. The drain is non-blocking and does not
 * halt the loop.
 *
 * Persistent overlays (when set) fire on every occurrence; one-shot
 * instructions fire once and are then discarded. Each injected entry
 * carries a canonical `metadata["steering"]` envelope stamped by
 * [PumpStation.drainSteeringForPhase].
 *
 * @param phase The PumpStationPausePhase boundary to inject at
 */
internal suspend fun PumpStation.injectSteeringForPhase(phase: PumpStationPausePhase)
{
    val entries = drainSteeringForBoundary(phase)
    entries.forEach { entry ->
        turnHistory.add(ConverseData(role = ConverseRole.harness, content = entry))
        // Emit one trace event per drained entry so the visualizer can render
        // the canonical envelope as labeled rows in the pump HTML. The
        // envelope is already stamped on entry.metadata["steering"] by
        // drainSteeringForPhase (see PumpStation.kt:904).
        @Suppress("UNCHECKED_CAST")
        val envelope = entry.metadata["steering"] as? Map<String, Any>
        val injectionId = (envelope?.get("injectionId") as? String) ?: java.util.UUID.randomUUID().toString()
        val persistent = (envelope?.get("persistent") as? Boolean) ?: false
        val contentPreview = entry.text.take(160)
        emitEventInternal(
            SteeringInjected(
                runId = taskState.runId,
                turnIndex = taskState.turnIndex,
                phase = taskState.phase,
                boundaryPhase = phase,
                persistent = persistent,
                injectionId = injectionId,
                contentPreview = contentPreview
            )
        )
    }
}

/**
 * Poll the interrupt service for [phase]. If a pending entry exists, throw
 * [PumpStationInterruptException] carrying the entry's content and [snapshot]
 * (the [PumpStationInterruptSnapshot] taken at the most recent BeforeJudge of
 * the current turn). If no entry is pending, this is a no-op.
 *
 * The exception is caught at the top of [runHarnessLoop] around the [runTurn]
 * invocation. The catch handler restores the snapshot, appends the entry to
 * turnHistory with the canonical `metadata["interrupt"]` envelope, and
 * re-invokes [runTurn] without incrementing `taskState.turnIndex`.
 *
 * Combination semantics: if the service has more than one entry queued, the
 * first is thrown as the interrupt; the rest are forwarded to the steering
 * service as one-shot steering instructions. If the steering service is not
 * configured for the phase (or throws), the overflow entries are silently
 * dropped and an [InterruptOverflowDropped] event is emitted for observability
 * (operator-confirmed requirement, 2026-07-24).
 */
internal suspend fun PumpStation.injectInterruptForPhase(
    phase: PumpStationPausePhase,
    snapshot: PumpStationInterruptSnapshot
)
{
    val eligible = interruptService.drainAllForBoundary(phase)
    if (eligible.isEmpty()) return
    val first = eligible.first()

    // Stamp the canonical interrupt envelope onto the entry before it goes
    // out to the catch handler. The envelope uses the `interrupt` key so the
    // judge LLM and trace visualizer can branch on producer type.
    val now = System.currentTimeMillis()
    val envelope: Map<String, Any> = mapOf(
        "phase" to phase.name,
        "wasRewound" to true,
        "injectionId" to UUID.randomUUID().toString(),
        "timestamp" to now
    )
    val mergedMetadata: MutableMap<Any, Any> = mutableMapOf()
    first.metadata.forEach { (k, v) -> mergedMetadata[k] = v }
    mergedMetadata["interrupt"] = envelope
    // Use deepCopy() (com.TTT.Util.deepCopy) instead of data-class .copy() so the
    // body-level var current values (passPipeline, currentPipe, modelReasoning,
    // pipeError, etc.) are preserved on the interrupt content. A shallow
    // data-class .copy() re-runs the body initializer and substitutes the defaults.
    val stamped = first.deepCopy()
    stamped.metadata = mergedMetadata

    // Emit the InterruptFired trace event BEFORE throwing so the visualizer
    // can render the canonical envelope as labeled rows in the pump HTML.
    // The catch handlers in runHarnessLoop / runFinalizationPhase do not
    // need to emit — the event is already on the trace path.
    emitEventInternal(InterruptFired(
        runId = taskState.runId,
        turnIndex = taskState.turnIndex,
        phase = taskState.phase,
        boundaryPhase = phase,
        wasRewound = true,
        injectionId = envelope["injectionId"] as String,
        contentPreview = stamped.text.take(160)
    ))

    // Forward any overflow entries to steering. Best-effort: if the steering
    // service has no one-shot channel and no persistent overlay for the phase,
    // the entries are silently dropped AND an InterruptOverflowDropped event
    // is emitted for observability (operator-confirmed requirement).
    val overflow = eligible.drop(1)
    var droppedCount = 0
    var firstDroppedText: String? = null
    overflow.forEach { extra ->
        try
        {
            steeringService.enqueueOneShot(phase, extra)
        }
        catch (_: Throwable)
        {
            droppedCount++
            if (firstDroppedText == null) firstDroppedText = extra.text.take(200)
        }
    }
    if (droppedCount > 0)
    {
        emitEventInternal(InterruptOverflowDropped(
            runId = taskState.runId,
            turnIndex = taskState.turnIndex,
            boundaryPhase = phase,
            droppedCount = droppedCount,
            firstDroppedText = firstDroppedText
        ))
    }

    throw PumpStationInterruptException(stamped, snapshot)
}

/**
 * Generic DITL wrap helper. Runs the preHook, then operation, then postHook.
 * If preHook is null, runs operation directly. If postHook is null, returns operation result.
 */
internal suspend fun <T> withDitlWrap(
    preHook: (suspend () -> T?)?,
    operation: suspend () -> T,
    postHook: (suspend (T) -> T)?
): T
{
    if (preHook != null)
{
        val preResult = preHook()
        if (preResult != null)
{
            val result = operation()
            return postHook?.invoke(result) ?: result
        }
    }
    val result = operation()
    return postHook?.invoke(result) ?: result
}

/**
 * Emit a [ForceApplied] event for a force flag that was honoured.
 *
 * @param target The subsystem that was force-activated.
 * @param source The harness phase that consumed the force.
 */
internal fun PumpStation.emitForceApplied(target: PumpStationForceTarget, phase: PumpStationPhase, source: String)
{
    emitEventInternal(ForceApplied(
        runId = taskState.runId,
        turnIndex = taskState.turnIndex,
        phase = phase,
        target = target,
        source = source
    ))
}

/**
 * Emit a [ForceSkipped] event for a force flag that could not be honoured because
 * the subsystem was never configured.
 *
 * @param target The subsystem that could not be force-activated.
 * @param reason Why the force could not be honoured.
 */
internal fun PumpStation.emitForceSkipped(target: PumpStationForceTarget, phase: PumpStationPhase, reason: String)
{
    emitEventInternal(ForceSkipped(
        runId = taskState.runId,
        turnIndex = taskState.turnIndex,
        phase = phase,
        target = target,
        reason = reason
    ))
}

/**
 * Consume an armed one-shot force for [target], if any.
 *
 * A force is claimed by the first subsystem gate that evaluates it, so exactly one
 * firing results even when several consumers race for the same target.
 *
 * @param target The subsystem whose force is being claimed.
 * @return True when a force was armed and has now been consumed.
 */
internal fun PumpStation.consumeForce(target: PumpStationForceTarget): Boolean =
    forceService.consume(target)

/**
 * Run the agent pipeline and return its result. Falls back to executeLocal
 * for non-Pipeline P2PInterface implementations. This is the standard way
 * the harness invokes judge/dispatch/goal agents.
 *
 * Wires the agent pipeline as a child of the harness when the agent has no
 * parent of its own, so the dispatch pipe's applySystemPrompt() can walk the
 * P2PInterface ownership tree and reach the nearest PumpStation via
 * [Pipe.getNearestPumpStationParent]. Without this, the path-injection block
 * at Pipe.kt:2319-2341 silently no-ops. The condition is conditional on no
 * existing parent: an agent the developer explicitly nested inside another
 * container keeps its original wiring.
 */
internal suspend fun PumpStation.runAgent(agent: Pipeline?, input: MultimodalContent): MultimodalContent
{
    if (agent == null) return input
    if (agent.getParentP2PInterface() == null)
    {
        agent.setParentInterface(this)
    }
    return agent.execute(input)
}

/**
 * Run the judge agent, parse the verdict, check flags.
 * Returns JudgeVerdict indicating what to do next.
 */
internal suspend fun PumpStation.runJudgePhase(): JudgeVerdict
{
    // Drain any async path or async harness agent results that completed
    // since the previous drain. The judge LLM will see them merged into
    // [turnHistory] for this turn's reasoning.
    drainPendingAsyncResults()
    taskState.phase = PumpStationPhase.Judge

    // FlagTriggered mode: honor the one-shot requestJudgeNextTurn flag. When the flag is false the
    // judge phase is skipped (no LLM call, no JudgeStarted/JudgeCompleted) and a JudgeSkipped event
    // is emitted in their place so the trace/visualizer can show what happened. The flag is
    // automatically cleared after the judge consumes it on the next run.
    // A forced judge run overrides both the FlagTriggered skip and the
    // first-turn skip. The force is consumed at the top of the phase so an
    // armed Judge force never lingers into a later turn.
    val judgeForced = consumeForce(PumpStationForceTarget.Judge)

    if (judgeRunModeInternal == PumpStationJudgeRunMode.FlagTriggered)
    {
        if (!taskState.requestJudgeNextTurn && !judgeForced)
        {
            emitEventInternal(JudgeSkipped(
                runId = taskState.runId,
                turnIndex = taskState.turnIndex,
                reason = "no_flag_set",
                judgeRunMode = PumpStationJudgeRunMode.FlagTriggered
            ))
            return JudgeVerdict.empty()
        }
        // Flag is set: clear it (one-shot) and fall through to the normal judge flow.
        taskState.requestJudgeNextTurn = false
    }
    else if (skipJudgeOnFirstTurnInternal && taskState.turnIndex == 0 && !judgeForced)
    {
        // First-turn guard: skip the judge on turn 0 to prevent the live-judge failure mode
        // where a judge LLM sees the pre-dispatch state and hallucinates isComplete=true
        // before any path has run. The harness continues into dispatch and at least one
        // path execution; the judge gets a real verdict vote on turn 1+.
        //
        // Only fires in PumpStationJudgeRunMode.Always — the FlagTriggered branch above
        // already short-circuits and keeps its canonical "no_flag_set" reason. The
        // "first_turn" reason is reserved for the Always-mode guard.
        emitEventInternal(JudgeSkipped(
            runId = taskState.runId,
            turnIndex = taskState.turnIndex,
            reason = "first_turn",
            judgeRunMode = PumpStationJudgeRunMode.Always
        ))
        return JudgeVerdict.empty()
    }

    if (judgeForced && judgeAgent == null)
    {
        emitForceSkipped(PumpStationForceTarget.Judge, PumpStationPhase.Judge, "no judge agent configured")
    }

    emitEventInternal(JudgeStarted(
        runId = taskState.runId,
        turnIndex = taskState.turnIndex
    ))

    // Pre-invoke gate
    if (preInvokeFunctionInternal?.invoke(contextWindow, miniBank, this) == false)
{
        return JudgeVerdict(
            shouldHalt = true,
            reason = PumpStationExitReason.InterventionTerminated
        )
    }

    // The force is reported as applied only once the judge was actually allowed to
    // run: a pre-invoke veto means the judge never executed, so claiming the force
    // was honoured would be a lie the trace would carry forever.
    if (judgeForced && judgeAgent != null)
    {
        emitForceApplied(PumpStationForceTarget.Judge, PumpStationPhase.Judge, "judge")
    }

    // Pre-validation
    val baseInput = buildTurnContent()
    val input = preValidationJudgeFunctionInternal?.invoke(baseInput, miniBank, this)
        ?.let { baseInput.copy(miniBankContext = it) } ?: baseInput

    // Judge LLM call
    val result = runAgent(judgeAgent, input)
    val judgeUsage = agentTokenUsage(judgeAgent)
    val judgeCache = agentCacheUsage(judgeAgent)

    // Post-judge hook
    val postResult = postJudgeFunctionInternal?.invoke(result, this) ?: result
    collectGatewayRequests(postResult)

    // Parse verdict + flag check.
    // When the judge contract is disabled (judgeExpectsJsonContract = false), the
    // JSON parser is skipped and the verdict comes solely from the flag check on
    // the agent's MultimodalContent. This matches the canonical loop-control
    // pattern documented on checkMultimodalFlags: "agents signal via flags, not
    // via magic contracts."
    val parsed = if (judgeExpectsJsonContract) parseJudgeVerdict(postResult) else JudgeVerdict.empty()
    val verdict = parsed.withFlagCheck(postResult)

    taskState.latestContent = postResult
    emitEventInternal(JudgeCompleted(
        runId = taskState.runId,
        turnIndex = taskState.turnIndex,
        isComplete = verdict.isComplete,
        shouldTerminate = verdict.shouldTerminate,
        result = postResult,
        inputTokens = judgeUsage?.first,
        outputTokens = judgeUsage?.second?.first,
        totalTokens = judgeUsage?.second?.second,
        cacheReadInputTokens = judgeCache?.first,
        cacheCreationInputTokens = judgeCache?.second
    ))
    recordAndCheckKillSwitch(judgeAgent)
    return verdict
}

/**
 * Run the dispatch agent, parse the path request, attempt repair on parse failure.
 * Returns null if dispatch fails irrecoverably.
 */
internal suspend fun PumpStation.runDispatchPhase(): PathRequest?
{
    taskState.phase = PumpStationPhase.Dispatch
    emitEventInternal(DispatchStarted(
        runId = taskState.runId,
        turnIndex = taskState.turnIndex
    ))

    val baseInput = buildDispatchContent()
    val input = preValidationDispatchFunctionInternal?.invoke(baseInput, contextWindow, miniBank, this)
        ?.let { baseInput.copy(miniBankContext = it) } ?: baseInput

    var currentDispatchInput = input
    var result = runAgent(dispatchAgent, cloneDispatchInput(currentDispatchInput))

    // Flag check at the DITL hook point: the universal loop-control contract.
    // If the dispatch agent signaled halt on its response, we don't fire the
    // post-generate hook — the harness needs to see the halt signal first.
    val dispatchFlags = checkMultimodalFlags(result, "Dispatch")
    if (dispatchFlags.shouldHalt)
{
        taskState.lastError = PumpStationError.P2PRequestInvalid
        taskState.exitReason = PumpStationExitReason.Error
        return null
    }

    // Post-generate DITL hook: fires after the dispatch agent has produced
    // its path output. The hook may return a P2PInterface (e.g. an alternate
    // agent the developer wants exposed for tracing) which we surface in
    // the result's metadata. The actual path request is still parsed below
    // from the original output.
    postGenerateFunctionInternal?.invoke(result, this)?.let { returnedAgent ->
        result.metadata["postGenerateAgent"] = returnedAgent
    }

    var repairAttempts = 0
    var dispatchUsage = agentTokenUsage(dispatchAgent)
    recordAndCheckKillSwitch(dispatchAgent)

    while (repairAttempts <= failurePolicy.maxDispatchRepairAttempts)
{
        val flags = checkMultimodalFlags(result, "Dispatch")
        if (flags.shouldHalt)
{
            taskState.lastError = PumpStationError.P2PRequestInvalid
            taskState.exitReason = PumpStationExitReason.Error
            return null
        }
        val parseResult = parseDispatchOutputDetailed(result)
        val pathRequest = (parseResult as? DispatchParseResult.Success)?.value
        val parseDiagnostic = (parseResult as? DispatchParseResult.Failure)?.diagnostic
        if (pathRequest != null)
{
            val autoRepairs = (parseResult as DispatchParseResult.Success).repairsApplied
            if(autoRepairs.isNotEmpty())
            {
                emitEventInternal(DispatchAutoRepaired(
                    runId = taskState.runId,
                    turnIndex = taskState.turnIndex,
                    rulesApplied = autoRepairs,
                    multiPath = false
                ))
            }
            // Empty pathName is treated as a harness error, not a "I'm done" sentinel.
            // The dispatch LLM MUST always pick a path from the visible list. Returning
            // empty pathName silently would let the loop spin without progress; instead we
            // emit PathFailed, append a hint to the conversation history so the next
            // dispatch LLM sees the constraint, and let the loop continue to the next
            // turn. The harness safety net (maxTurns) bounds the retry count.
            if (pathRequest.pathName.isBlank())
{
                val hintMessage = "[Harness Notice] Your dispatch output was a valid PathRequest " +
                    "JSON but the pathName field was empty. Empty pathName is NOT a valid " +
                    "signal — you MUST pick an exact path name from the visible list above. " +
                    "If you cannot make progress, pick a path whose purpose is to ask the " +
                    "user for clarification. To signal task completion, use a path that sets " +
                    "passPipeline=true on its result, not an empty pathName."
                turnHistory.add(
                    ConverseData(
                        role = ConverseRole.harness,
                        content = MultimodalContent(text = hintMessage)
                    )
                )
                emitEventInternal(PathFailed(
                    runId = taskState.runId,
                    turnIndex = taskState.turnIndex,
                    pathName = "(empty)",
                    riskLevel = PathRiskLevel.Low,
                    error = PumpStationError.DispatchJsonRepairFailed,
                    errorMessage = "Dispatch returned a valid PathRequest with empty pathName. " +
                        "Hint appended to turn history."
                ))
                consecutiveDispatchFailureCount += 1
                val limit = maxConsecutiveDispatchFailuresInternal
                if (failurePolicy.stopHarnessOnInvalidPathRequest || (limit != null && consecutiveDispatchFailureCount >= limit))
{
                    taskState.lastError = PumpStationError.DispatchJsonRepairFailed
                    taskState.exitReason = PumpStationExitReason.Error
                    consecutiveDispatchFailureCount = 0
                }
            emitEventInternal(DispatchCompleted(
                runId = taskState.runId,
                turnIndex = taskState.turnIndex,
                selectedPathName = null,
                pathRequest = pathRequest,
                result = result,
                inputTokens = dispatchUsage?.first,
                outputTokens = dispatchUsage?.second?.first,
                totalTokens = dispatchUsage?.second?.second,
                cacheReadInputTokens = agentCacheUsage(dispatchAgent)?.first,
                cacheCreationInputTokens = agentCacheUsage(dispatchAgent)?.second
            ))
            return null
        }
        consecutiveDispatchFailureCount = 0
        emitEventInternal(DispatchCompleted(
            runId = taskState.runId,
            turnIndex = taskState.turnIndex,
            selectedPathName = pathRequest.pathName,
            pathRequest = pathRequest,
            result = result,
            inputTokens = dispatchUsage?.first,
            outputTokens = dispatchUsage?.second?.first,
            totalTokens = dispatchUsage?.second?.second,
            cacheReadInputTokens = agentCacheUsage(dispatchAgent)?.first,
            cacheCreationInputTokens = agentCacheUsage(dispatchAgent)?.second
        ))
            // Soft-nudge: if the policy requires a rationale and the dispatch LLM
            // emitted null/blank rationale, append a Hint to turn history so the
            // next dispatch LLM sees the field it forgot.
            applyRationaleNudgeIfNeeded(pathRequest, pathRequest.pathSelectionRationale)
            pathRequest.gatewayRequest?.takeIf { it.isNotBlank() }?.let { gatewayService.request(it) }
            return pathRequest
        }

        // Parse failed
        if (!failurePolicy.repairInvalidDispatchJson) break
        if (repairAttempts >= failurePolicy.maxDispatchRepairAttempts) break
        repairAttempts++

        emitEventInternal(DispatchRepairStarted(
            runId = taskState.runId,
            turnIndex = taskState.turnIndex,
            attempt = repairAttempts,
            maxAttempts = failurePolicy.maxDispatchRepairAttempts,
            multiPath = false
        ))
        currentDispatchInput = buildPrefixPreservingRepairContent(
            currentDispatchInput,
            result,
            multiPath = false,
            diagnostic = parseDiagnostic
        )
        result = runAgent(dispatchAgent, cloneDispatchInput(currentDispatchInput))
        dispatchUsage = agentTokenUsage(dispatchAgent)
        recordAndCheckKillSwitch(dispatchAgent)
    }

    // Repair exhausted
    emitEventInternal(DispatchCompleted(
        runId = taskState.runId,
        turnIndex = taskState.turnIndex,
        selectedPathName = null,
        pathRequest = null,
        result = result,
        inputTokens = dispatchUsage?.first,
        outputTokens = dispatchUsage?.second?.first,
        totalTokens = dispatchUsage?.second?.second,
        cacheReadInputTokens = agentCacheUsage(dispatchAgent)?.first,
        cacheCreationInputTokens = agentCacheUsage(dispatchAgent)?.second
    ))
    emitEventInternal(PathFailed(
        runId = taskState.runId,
        turnIndex = taskState.turnIndex,
        pathName = "(unknown)",
        riskLevel = PathRiskLevel.Low,
        error = PumpStationError.DispatchJsonRepairFailed,
        errorMessage = "Repair exhausted after $repairAttempts attempts"
    ))
    consecutiveDispatchFailureCount += 1
    val limit = maxConsecutiveDispatchFailuresInternal
    if (failurePolicy.stopHarnessOnInvalidPathRequest || (limit != null && consecutiveDispatchFailureCount >= limit))
{
        taskState.lastError = PumpStationError.DispatchJsonRepairFailed
        taskState.exitReason = PumpStationExitReason.Error
        consecutiveDispatchFailureCount = 0
    }
    return null
}

/**
 * Multi-path dispatch phase. Mirrors [runDispatchPhase] but parses a
 * [PathRequestList] and launches every parsed path via the existing async
 * substrate. Emits [PathBatchStarted] before fan-out, [PathBatchCompleted]
 * after fan-out, [PathBatchFailed] on parse/repair exhaustion.
 *
 * Returns `null` on success — `runTurn`'s "no foreground path this turn"
 * branch then continues the loop. The async paths' results drain at the
 * next judge via [drainPendingAsyncResults] and merge into turn history.
 *
 * Phase 2 will replace this null-return pattern with structured concurrency
 * (coroutineScope / async / awaitAll) and proper halt-flag aggregation.
 */
internal suspend fun PumpStation.runDispatchPhaseMulti(): Boolean
{
    taskState.phase = PumpStationPhase.Dispatch
    emitEventInternal(DispatchStarted(
        runId = taskState.runId,
        turnIndex = taskState.turnIndex
    ))

    val baseInput = buildDispatchContent()
    val input = preValidationDispatchFunctionInternal?.invoke(baseInput, contextWindow, miniBank, this)
        ?.let { baseInput.copy(miniBankContext = it) } ?: baseInput

    var currentDispatchInput = input
    var result = runAgent(dispatchAgent, cloneDispatchInput(currentDispatchInput))

    val dispatchFlags = checkMultimodalFlags(result, "Dispatch")
    if (dispatchFlags.shouldHalt)
{
        taskState.lastError = PumpStationError.P2PRequestInvalid
        taskState.exitReason = PumpStationExitReason.Error
        return false
    }

    postGenerateFunctionInternal?.invoke(result, this)?.let { returnedAgent ->
        result.metadata["postGenerateAgent"] = returnedAgent
    }

    var repairAttempts = 0
    var dispatchUsage = agentTokenUsage(dispatchAgent)
    recordAndCheckKillSwitch(dispatchAgent)

    while (repairAttempts <= failurePolicy.maxDispatchRepairAttempts)
{
        val flags = checkMultimodalFlags(result, "Dispatch")
        if (flags.shouldHalt)
{
            taskState.lastError = PumpStationError.P2PRequestInvalid
            taskState.exitReason = PumpStationExitReason.Error
            return false
        }
        val parseResult = parseDispatchOutputMultiDetailed(result)
        val pathRequestList = (parseResult as? DispatchParseResult.Success)?.value
        val parseDiagnostic = (parseResult as? DispatchParseResult.Failure)?.diagnostic
        pathRequestList?.paths?.forEach { request ->
            request.gatewayRequest?.takeIf { it.isNotBlank() }?.let { gatewayService.request(it) }
        }
        if (pathRequestList != null && pathRequestList.paths.isNotEmpty())
{
            val autoRepairs = (parseResult as DispatchParseResult.Success).repairsApplied
            if(autoRepairs.isNotEmpty())
            {
                emitEventInternal(DispatchAutoRepaired(
                    runId = taskState.runId,
                    turnIndex = taskState.turnIndex,
                    rulesApplied = autoRepairs,
                    multiPath = true
                ))
            }
            consecutiveDispatchFailureCount = 0
            val callSummaries = pathRequestList.paths.map { summarizePathRequestForHistory(it) }
            if(recordMultiPathCallAttributionInternal && asyncPathsAppendToTurnHistoryInternal)
            {
                val dispatchEntry = ConverseData(
                    role = ConverseRole.assistant,
                    content = MultimodalContent(text = formatDispatchedPathsAsHistoryJson(pathRequestList))
                )
                historyMutexInternal.withLock {
                    turnHistory.add(dispatchEntry)
                    rawTurnHistory.add(dispatchEntry)
                }
            }

            emitEventInternal(PathBatchStarted(
                runId = taskState.runId,
                turnIndex = taskState.turnIndex,
                pathNames = pathRequestList.paths.map { it.pathName },
                batchRationale = pathRequestList.batchRationale
            ))

            var succeededCount = 0
            var failedCount = 0
            var unknownCount = 0
            var lastUnknownPathName: String? = null
            for((index, request) in pathRequestList.paths.withIndex())
{
                val resolved = resolvePathWithRepair(request)
                if (resolved == null)
{
                    failedCount++
                    unknownCount++
                    lastUnknownPathName = request.pathName
                    emitEventInternal(PathFailed(
                        runId = taskState.runId,
                        turnIndex = taskState.turnIndex,
                        pathName = request.pathName,
                        riskLevel = PathRiskLevel.Low,
                        error = PumpStationError.UnknownPath,
                        errorMessage = "Path '${request.pathName}' not found in batch"
                    ))
                    val errorNotice = buildLlmErrorMessage(
                        PumpStationError.UnknownPath,
                        mapOf(
                            "pathName" to request.pathName,
                            "availablePaths" to getVisiblePathNames(),
                            "suggestions" to suggestSimilarPathNames(request.pathName)
                        )
                    )
                    pendingAsyncResultsInternal.trySend(
                        PendingTurnEntry(
                            seq = asyncSeqCounterInternal.incrementAndGet(),
                            turnIndex = taskState.turnIndex,
                            pathName = request.pathName,
                            agentName = null,
                            source = "unknownPath",
                            result = MultimodalContent(text = errorNotice),
                            inputTokens = null,
                            outputTokens = null,
                            totalTokens = null,
                            passPipeline = false,
                            terminatePipeline = false,
                            callSummary = callSummaries[index]
                        )
                    )
                    continue
                }
                if(resolved.repairRule != null)
                {
                    emitEventInternal(DispatchAutoRepaired(
                        runId = taskState.runId,
                        turnIndex = taskState.turnIndex,
                        rulesApplied = listOf(resolved.repairRule),
                        multiPath = true
                    ))
                }
                val resolvedPath = resolved.path
                val pathInput = buildPathInput(resolvedPath, resolved.effectiveRequest)
                try
{
                    launchAsyncPath(
                        resolvedPath,
                        pathInput,
                        deferParentPublication = true,
                        callSummary = callSummaries[index]
                    )
                    succeededCount++
                }
                catch (e: Exception)
{
                    failedCount++
                    emitEventInternal(PathFailed(
                        runId = taskState.runId,
                        turnIndex = taskState.turnIndex,
                        pathName = request.pathName,
                        riskLevel = resolvedPath.riskLevel,
                        error = classifyPathException(e),
                        errorMessage = e.message
                    ))
                }
            }

            if(succeededCount > 0)
            {
                consecutiveUnknownPathCount = 0
            }

            else if(unknownCount > 0)
            {
                consecutiveUnknownPathCount += 1
                val limit = maxConsecutiveUnknownPathsInternal
                if(limit != null && consecutiveUnknownPathCount >= limit)
                {
                    val observed = consecutiveUnknownPathCount
                    consecutiveUnknownPathCount = 0
                    emitEventInternal(LoopGuardTripped(
                        runId = taskState.runId,
                        turnIndex = taskState.turnIndex,
                        guard = "maxConsecutiveUnknownPaths",
                        pathName = lastUnknownPathName ?: "(unknown)",
                        detail = "consecutive=$observed, limit=$limit",
                        metric = "consecutive",
                        observed = observed,
                        limit = limit
                    ))
                    taskState.lastError = PumpStationError.LoopGuardTriggered
                    taskState.exitReason = PumpStationExitReason.LoopGuardTripped
                }
            }

            emitEventInternal(PathBatchCompleted(
                runId = taskState.runId,
                turnIndex = taskState.turnIndex,
                totalPaths = pathRequestList.paths.size,
                succeededPaths = succeededCount,
                failedPaths = failedCount
            ))

            emitEventInternal(DispatchCompleted(
                runId = taskState.runId,
                turnIndex = taskState.turnIndex,
                selectedPathName = pathRequestList.paths.firstOrNull()?.pathName,
                pathRequest = pathRequestList.paths.firstOrNull(),
                result = result,
                inputTokens = dispatchUsage?.first,
                outputTokens = dispatchUsage?.second?.first,
                totalTokens = dispatchUsage?.second?.second,
                cacheReadInputTokens = agentCacheUsage(dispatchAgent)?.first,
                cacheCreationInputTokens = agentCacheUsage(dispatchAgent)?.second
            ))

            // Wait / join (Group W): when the developer opted into the
            // first-class join mode, block this (foreground) turn until every
            // fanned-out path leg has settled. A slow leg degrades to
            // warn + continue — waitUntil returns an unsatisfied result on
            // timeout and the loop advances to the judge, which reads
            // whatever has landed. Default (flag off) leaves the existing
            // fire-and-collect path untouched.
            if (waitAllPathsOnMultiDispatchInternal && succeededCount > 0)
            {
                val joinTimeout = waitDefaultTimeoutMsInternal
                waitUntil(
                    spec = AllPathsSettled(batchName = pathRequestList.batchRationale),
                    name = "multi-join-${taskState.turnIndex}",
                    timeoutMs = joinTimeout
                )
            }

            return true
        }

        if (!failurePolicy.repairInvalidDispatchJson) break
        if (repairAttempts >= failurePolicy.maxDispatchRepairAttempts) break
        repairAttempts++

        emitEventInternal(DispatchRepairStarted(
            runId = taskState.runId,
            turnIndex = taskState.turnIndex,
            attempt = repairAttempts,
            maxAttempts = failurePolicy.maxDispatchRepairAttempts,
            multiPath = true
        ))
        currentDispatchInput = buildPrefixPreservingRepairContent(
            currentDispatchInput,
            result,
            multiPath = true,
            diagnostic = parseDiagnostic
        )
        result = runAgent(dispatchAgent, cloneDispatchInput(currentDispatchInput))
        dispatchUsage = agentTokenUsage(dispatchAgent)
        recordAndCheckKillSwitch(dispatchAgent)
    }

    emitEventInternal(PathBatchFailed(
        runId = taskState.runId,
        turnIndex = taskState.turnIndex,
        errorMessage = "Multi-path repair exhausted after $repairAttempts attempts",
        repairAttempts = repairAttempts
    ))
    consecutiveDispatchFailureCount += 1
    val limit = maxConsecutiveDispatchFailuresInternal
    if (failurePolicy.stopHarnessOnInvalidPathRequest || (limit != null && consecutiveDispatchFailureCount >= limit))
{
        taskState.lastError = PumpStationError.DispatchJsonRepairFailed
        taskState.exitReason = PumpStationExitReason.Error
        consecutiveDispatchFailureCount = 0
    }
    return false
}

/**
 * Formats a concise, non-sensitive structural diagnostic line describing where a JSON
 * parse failed and whether the output was actually truncated.
 */
private fun formatJsonDiagnosticSummary(diagnostic: com.TTT.Util.JsonParseDiagnostic): String
{
    val locationPart = when
    {
        diagnostic.offset != null && diagnostic.line != null && diagnostic.column != null ->
            "at offset ${diagnostic.offset} (line ${diagnostic.line}, column ${diagnostic.column})"
        diagnostic.offset != null -> "at offset ${diagnostic.offset}"
        else -> "(exact offset unavailable)"
    }
    val truncationVerdict = if(diagnostic.likelyTruncated)
    {
        "Output appears truncated before closing JSON structure (total ${diagnostic.totalLength} chars)."
    }

    else
    {
        "Output was NOT truncated (total ${diagnostic.totalLength} chars); structural syntax error $locationPart."
    }

    return "$truncationVerdict Parser detail: ${diagnostic.message}"
}


/**
 * Builds a bounded diagnostic echo of [rawText] centered around [diagnostic]'s failure offset
 * (or the tail when truncated) so the repair LLM sees the real syntax error instead of only
 * the first [budget] characters of a large payload.
 */
private fun buildDiagnosticOutputWindow(
    rawText: String,
    diagnostic: com.TTT.Util.JsonParseDiagnostic,
    budget: Int
): String
{
    val safeBudget = budget.coerceAtLeast(1)
    if(rawText.length <= safeBudget)
    {
        return rawText
    }

    val errorOffset = diagnostic.offset
    if(errorOffset != null && !diagnostic.likelyTruncated)
    {
        val half = safeBudget / 2
        val start = (errorOffset - half).coerceAtLeast(0)
        val end = (start + safeBudget).coerceAtMost(rawText.length)
        val adjustedStart = (end - safeBudget).coerceAtLeast(0)
        val splitPoint = errorOffset.coerceIn(adjustedStart, end)
        val prefixEllipsis = if(adjustedStart > 0) "...[truncated ${adjustedStart} chars before] " else ""
        val suffixEllipsis = if(end < rawText.length) " ...[truncated ${rawText.length - end} chars after]" else ""
        return prefixEllipsis +
            rawText.substring(adjustedStart, splitPoint) +
            " <<<ERROR HERE>>> " +
            rawText.substring(splitPoint, end) +
            suffixEllipsis
    }

    val start = (rawText.length - safeBudget).coerceAtLeast(0)
    return "...[truncated ${start} chars before] " + rawText.substring(start)
}


/**
 * Build a repair prompt asking the dispatch agent to fix its malformed JSON.
 */
internal fun PumpStation.buildRepairPrompt(
    badOutput: MultimodalContent,
    diagnostic: com.TTT.Util.JsonParseDiagnostic? = null
): MultimodalContent
{
    val effectiveDiagnostic = diagnostic ?: com.TTT.Util.diagnoseJsonParseFailure(badOutput.text)
    val diagnosticLine = formatJsonDiagnosticSummary(effectiveDiagnostic)
    val previousOutput = if (failurePolicy.includeRejectedDispatchOutputInRepairPrompt)
    {
        val window = buildDiagnosticOutputWindow(badOutput.text, effectiveDiagnostic, maxRepairPromptTokensInternal)
        "Previous output: $window"
    }
    else
    {
        "Previous output omitted by PumpStationFailurePolicy."
    }
    val repairText = """
[Harness Notice] Your previous dispatch output was not parseable as a PathRequest JSON.
$diagnosticLine
$previousOutput

Please retry with a valid PathRequest JSON object. The schema is:
{
  "pathName": "the exact path name from the visible list",
  "inputData": { ... path-specific input fields ... }
}
""".trimIndent()
    return MultimodalContent(text = repairText)
}

/**
 * Multi-path variant of [buildRepairPrompt]. Targets the [PathRequestList]
 * schema when the station is in [PathExecutionShape.MultiPath] mode.
 */
internal fun PumpStation.buildMultiPathRepairPrompt(
    badOutput: MultimodalContent,
    diagnostic: com.TTT.Util.JsonParseDiagnostic? = null
): MultimodalContent
{
    val effectiveDiagnostic = diagnostic ?: com.TTT.Util.diagnoseJsonParseFailure(badOutput.text)
    val diagnosticLine = formatJsonDiagnosticSummary(effectiveDiagnostic)
    val previousOutput = if (failurePolicy.includeRejectedDispatchOutputInRepairPrompt)
    {
        val window = buildDiagnosticOutputWindow(badOutput.text, effectiveDiagnostic, maxRepairPromptTokensInternal)
        "Previous output: $window"
    }
    else
    {
        "Previous output omitted by PumpStationFailurePolicy."
    }
    val repairText = """
[Harness Notice] Your previous dispatch output was not parseable as a PathRequestList JSON.
$diagnosticLine
$previousOutput

Please retry with a valid PathRequestList JSON object. The schema is:
{
  "paths": [
    {"pathName": "...", "inputData": { ... path-specific input fields ... }, "pathSelectionRationale": "..."}
  ],
  "batchRationale": "..."
}
""".trimIndent()
    return MultimodalContent(text = repairText)
}

/**
 * Returns an isolated shallow-to-history copy of [content] so a dispatch agent that
 * mutates its input's `context` or `text` cannot corrupt `currentDispatchInput` across
 * repair retries.
 */
private fun cloneDispatchInput(content: MultimodalContent): MultimodalContent
{
    val copiedHistory = ConverseHistory().apply {
        history.addAll(content.context.converseHistory.history)
    }
    val copiedContext = content.context.copy().apply {
        loreBookKeys = content.context.loreBookKeys.toMutableMap()
        contextElements = content.context.contextElements.toMutableList()
        converseHistory = copiedHistory
    }
    return content.copy(context = copiedContext)
}

/**
 * Build a dispatch repair input that preserves the KV-cache prefix of [baseInput].
 *
 * In [PumpStationHistoryTransport.ContextOnly] mode, the existing
 * `baseInput.context.converseHistory.history` is kept verbatim as the prefix and the
 * failed turn + rejected assistant output are appended strictly at the tail, with the
 * repair notice placed in `text`. In text-transport modes, the repair notice is
 * appended as a suffix to `baseInput.text` so the entire prior prompt remains intact.
 *
 * @param baseInput The dispatch input whose output failed to parse.
 * @param badOutput The unparseable output returned by the dispatch agent.
 * @param multiPath True when repairing a [PathRequestList] dispatch.
 * @param diagnostic Optional pre-computed JSON parse diagnostic for [badOutput].
 * @return A [MultimodalContent] preserving the cached prefix for the retry call.
 */
internal fun PumpStation.buildPrefixPreservingRepairContent(
    baseInput: MultimodalContent,
    badOutput: MultimodalContent,
    multiPath: Boolean,
    diagnostic: com.TTT.Util.JsonParseDiagnostic? = null
): MultimodalContent
{
    val effectiveDiagnostic = diagnostic ?: com.TTT.Util.diagnoseJsonParseFailure(badOutput.text)
    val repairNoticeText = if(multiPath)
    {
        buildMultiPathRepairPrompt(badOutput, effectiveDiagnostic).text
    }

    else
    {
        buildRepairPrompt(badOutput, effectiveDiagnostic).text
    }

    val copiedHistory = ConverseHistory().apply {
        history.addAll(baseInput.context.converseHistory.history)
    }
    val copiedContext = baseInput.context.copy().apply {
        loreBookKeys = baseInput.context.loreBookKeys.toMutableMap()
        contextElements = baseInput.context.contextElements.toMutableList()
        converseHistory = copiedHistory
    }

    if(historyTransportInternal == com.TTT.Enums.PumpStationHistoryTransport.ContextOnly)
    {
        if(baseInput.text.isNotBlank())
        {
            copiedHistory.history.add(
                ConverseData(
                    role = ConverseRole.user,
                    content = MultimodalContent(text = baseInput.text)
                )
            )
        }

        val rejectedAssistantText = if(failurePolicy.includeRejectedDispatchOutputInRepairPrompt)
        {
            buildDiagnosticOutputWindow(badOutput.text, effectiveDiagnostic, maxRepairPromptTokensInternal)
                .ifBlank { "(empty output)" }
        }

        else
        {
            "(unparseable dispatch output omitted by policy)"
        }

        copiedHistory.history.add(
            ConverseData(
                role = ConverseRole.assistant,
                content = MultimodalContent(text = rejectedAssistantText)
            )
        )

        return baseInput.copy(
            text = repairNoticeText,
            context = copiedContext
        )
    }

    val combinedText = if(baseInput.text.isBlank())
    {
        repairNoticeText
    }

    else
    {
        "${baseInput.text}\n\n$repairNoticeText"
    }

    return baseInput.copy(
        text = combinedText,
        context = copiedContext
    )
}

/**
 * Resolve the path and call invokePath(). On unknown path, emit PathFailed
 * and replace latestContent with an LLM-targeted error message.
 */
/**
 * Resolve the path and call invokePath(). On unknown path, emit PathFailed
 * and replace latestContent with an LLM-targeted error message.
 *
 * Returns the [MultimodalContent] produced by the path, so the caller
 * ([runTurn]) can inspect `passPipeline` / `terminatePipeline` flags and act on
 * them (e.g. trigger [PumpStationExitReason.PassSignal] or halt with
 * [PumpStationError.PathExecutionException]). Returns null when the path is
 * not found.
 */
internal suspend fun PumpStation.runPathFlow(request: PathRequest): MultimodalContent?
{
    val path = resolvePath(request.pathName)
    if (path == null)
{
        emitEventInternal(PathFailed(
            runId = taskState.runId,
            turnIndex = taskState.turnIndex,
            pathName = request.pathName,
            riskLevel = PathRiskLevel.Low,
            error = PumpStationError.UnknownPath,
            errorMessage = "Path '${request.pathName}' not found"
        ))
        taskState.latestContent = MultimodalContent(
            text = buildLlmErrorMessage(
                PumpStationError.UnknownPath,
                mapOf("pathName" to request.pathName, "availablePaths" to getVisiblePathNames())
            )
        )
        // maxConsecutiveUnknownPaths guard: bump the streak counter and trip
        // when the limit is reached. Mirrors the maxConsecutiveSamePath trip
        // at PumpStation.kt:3074-3098 — emit LoopGuardTripped, set the
        // exitReason + lastError, mark latestContent.terminatePipeline so
        // the runTurn halt path at PumpStationLoop.kt:2897-2900 stops the
        // harness. Reset the counter on the trip so a subsequent run on
        // a different station doesn't inherit the streak.
        consecutiveUnknownPathCount += 1
        val limit = maxConsecutiveUnknownPathsInternal
        if (limit != null && consecutiveUnknownPathCount >= limit)
        {
            emitEventInternal(LoopGuardTripped(
                runId = taskState.runId,
                turnIndex = taskState.turnIndex,
                guard = "maxConsecutiveUnknownPaths",
                pathName = request.pathName,
                detail = "consecutive=$consecutiveUnknownPathCount, limit=$limit",
                metric = "consecutive",
                observed = consecutiveUnknownPathCount,
                limit = limit
            ))
            emitEventInternal(PathFailed(
                runId = taskState.runId,
                turnIndex = taskState.turnIndex,
                phase = PumpStationPhase.PathExecution,
                pathName = request.pathName,
                riskLevel = PathRiskLevel.Low,
                error = PumpStationError.LoopGuardTriggered,
                errorMessage = "maxConsecutiveUnknownPaths exceeded for path '${request.pathName}'"
            ))
            taskState.latestContent = (taskState.latestContent ?: MultimodalContent())
                .also { it.terminatePipeline = true }
            taskState.lastError = PumpStationError.LoopGuardTriggered
            taskState.exitReason = PumpStationExitReason.LoopGuardTripped
            consecutiveUnknownPathCount = 0
            // Return a non-null result with terminatePipeline set so the
            // runTurn halt path at PumpStationLoop.kt:2897-2900 (which reads
            // `pathResult.terminatePipeline`) stops the harness. Mirrors the
            // maxConsecutiveSamePath trip mechanic at PumpStation.kt:3093-3098.
            return MultimodalContent(text = request.pathName)
                .also { it.terminatePipeline = true }
        }
        return null
    }
    // Resolved path — the LLM picked a real name. Reset the streak so a
    // subsequent run of unknown paths starts a fresh count.
    consecutiveUnknownPathCount = 0
    val input = buildPathInput(path, request)

    // Async path: launch on the station-scoped scope, enqueue a PendingTurnEntry
    // on completion, and return immediately so the foreground turn continues.
    // The result lands in turnHistory on the next foreground drain
    // (start of judge phase or start of finalization).
    if (path.isRunsInBackground)
    {
        launchAsyncPath(path, input)
        return null
    }

    return invokePathInternal(path, input)
}

/**
 * Launch an async path execution on the station's asyncScope. Captures the
 * path's result into a [PendingTurnEntry] tagged with a monotonic [seq] and
 * enqueues it for foreground publication. The foreground drain updates path
 * result state and applies the configured history policy. Exceptions are
 * caught and reported as [PathFailed] events so they don't escape into the
 * harness's exception boundary.
 */
private suspend fun PumpStation.launchAsyncPath(
    path: PathObject,
    input: MultimodalContent,
    deferParentPublication: Boolean = true,
    callSummary: String? = null
)
{
    val pathName = path.pathName
    val riskLevel = path.riskLevel
    val seq = asyncSeqCounterInternal.incrementAndGet()
    val turnIndexSnapshot = taskState.turnIndex
    val dispatcher = asyncScope

    val launchOn: kotlinx.coroutines.CoroutineScope =
        if (asyncJobsScopedToStationInternal) dispatcher
        else kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.GlobalScope.coroutineContext)
    val semaphore = kotlinx.coroutines.sync.Semaphore(
        permits = maxConcurrentBackgroundAgentsInternal.coerceAtLeast(1)
    )

    // Wait / join (Group W): register this leg as in-flight so an
    // AllPathsSettled join blocks until it (and any siblings) settle.
    bumpInFlightPath(+1)

    val accessScope = ContextAccess.currentScope()
    val inheritedContext = capturedCallerCoroutineContext(kotlin.coroutines.coroutineContext)
    launchOn.launch(inheritedContext) {
        try
        {
            val result = withCapturedContextAccessScope(accessScope) {
                semaphore.withPermit {
                    invokePathInternal(
                        path,
                        input,
                        registerAsInteractiveControlPath = false,
                        publishResultToParent = !deferParentPublication
                    )
                }
            }
            currentCoroutineContext().ensureActive()
            val entry = PendingTurnEntry(
                seq = seq,
                turnIndex = turnIndexSnapshot,
                pathName = pathName,
                agentName = null,
                source = "asyncPath",
                result = result,
                inputTokens = null,
                outputTokens = null,
                totalTokens = null,
                passPipeline = result.passPipeline,
                terminatePipeline = result.terminatePipeline,
                callSummary = callSummary
            )
            pendingAsyncResultsInternal.trySend(entry)
            // Wait / join (Group W): this leg settled successfully; unblock any join.
            bumpInFlightPath(-1)
            waitService.notifyPathSettled(this@launchAsyncPath)
        }
        catch (e: kotlinx.coroutines.CancellationException)
        {
            // Honour cancellation: do not enqueue a partial result. A cancelled
            // leg is torn down with the station scope, so the whole-scope
            // cancelAll() releases any pending join; do not decrement here.
            throw e
        }
        catch (e: Throwable)
        {
            if(e is ContextAccessDeniedException)
            {
                throw e
            }
            val errorCode = classifyPathException(e)
            val errorMsg = e.message ?: e::class.simpleName ?: "Path failed"
            emitEventInternal(PathFailed(
                runId = taskState.runId,
                turnIndex = turnIndexSnapshot,
                phase = PumpStationPhase.PathExecution,
                pathName = pathName,
                riskLevel = riskLevel,
                error = errorCode,
                errorMessage = errorMsg
            ))
            val failureNotice = buildLlmErrorMessage(
                errorCode,
                mapOf(
                    "pathName" to pathName,
                    "input" to input.text.take(400),
                    "exceptionMessage" to errorMsg
                )
            )
            pendingAsyncResultsInternal.trySend(
                PendingTurnEntry(
                    seq = seq,
                    turnIndex = turnIndexSnapshot,
                    pathName = pathName,
                    agentName = null,
                    source = "asyncPathError",
                    result = MultimodalContent(text = failureNotice),
                    inputTokens = null,
                    outputTokens = null,
                    totalTokens = null,
                    passPipeline = false,
                    terminatePipeline = false,
                    callSummary = callSummary
                )
            )
            // Wait / join (Group W): a failed leg still counts as settled, so an
            // AllPathsSettled join is not blocked by a leg that threw.
            bumpInFlightPath(-1)
            waitService.notifyPathSettled(this@launchAsyncPath)
        }
    }
}

/**
 * Build the input MultimodalContent for a path execution.
 *
 * A non-empty dispatch `inputData` object is passed to the selected path as JSON. When `inputData` is empty, the
 * legacy dispatch `pathSchema` field carries the path's input shape, but a chat-mode LLM can freely emit non-JSON
 * content there (e.g. `"pathSchema": "Hello I am not valid JSON"`). Concatenating that raw string
 * into the path LLM's prompt makes the path obediently research the schema
 * text instead of the user's topic.
 *
 * Warn-and-continue contract:
 *   - When the dispatch emits a non-empty `inputData`, it is serialized directly as the path input. Otherwise, when
 *     the dispatch emits a non-empty `pathSchema`, we try to round-trip
 *     it through [extractJson]<[PathRequest]>. If that fails (or produces a
 *     default schema), the dispatch-emitted schema is treated as garbage.
 *     We:
 *     1. Append a `[Harness Notice]` hint to `turnHistory` so the next
 *        dispatch LLM sees the constraint (see
 *        [PumpStation.buildPathSchemaFallbackMessage]); and
 *     2. Use the path's own canonical [PathObject.pathSchema] as the
 *        authoritative input, so the path LLM sees the real research topic
 *        plus the path's own schema — never the dispatch's garbage.
 *   - When the dispatch emits a valid JSON schema, it passes through
 *     unchanged (canonical pattern is pathName-only dispatch where the
 *     field is empty; runtime-customized schemas remain supported).
 */
internal fun PumpStation.buildPathInput(path: PathObject, request: PathRequest): MultimodalContent
{
    val base = buildTurnContent()
    /*
     * Validate the legacy dispatch-emitted schema before merging it with the user's input. A non-JSON schema is
     * treated as garbage and discarded with a hint; structured inputData bypasses this compatibility path.
     */
    val structuredInputPresent = request.inputData.isNotEmpty()
    val effectiveSchema = if (structuredInputPresent)
    {
        ""
    }
    else
    {
        val dispatchSchema = request.pathSchema
        /*
         * Treat the legacy pathSchema as valid only when it round-trips through a JSON parse and yields a JsonObject
         * envelope. A non-object value is treated as garbage and falls into the [Harness Notice] fallback path.
         */
        val dispatchSchemaIsValid = dispatchSchema.isNotEmpty() &&
            runCatching {
                val element = kotlinx.serialization.json.Json.parseToJsonElement(dispatchSchema)
                element is kotlinx.serialization.json.JsonObject
            }.getOrDefault(false)
        when
        {
            dispatchSchema.isEmpty()       -> path.pathSchema
            dispatchSchemaIsValid          -> dispatchSchema
            else                           -> run {
                turnHistory.add(
                    ConverseData(
                        role = ConverseRole.harness,
                        content = MultimodalContent(
                            text = buildPathSchemaFallbackMessage(
                                mapOf(
                                    "pathName" to request.pathName,
                                    "output" to dispatchSchema
                                )
                            )
                        )
                    )
                )
                path.pathSchema
            }
        }
    }
    val originalInputText = taskState.originalInput?.text?.takeIf { it.isNotBlank() }
    if (structuredInputPresent)
    {
        val effectiveInputData = if(failurePolicy.normalizePathInputParameters)
        {
            val (normalized, rules) = normalizeJsonObjectForSchema(
                request.inputData,
                path.pathSchema,
                allowSuffixMatch = failurePolicy.allowFuzzySuffixParamMatch
            )
            if(rules.isNotEmpty())
            {
                emitEventInternal(
                    DispatchAutoRepaired(
                        runId = taskState.runId,
                        turnIndex = taskState.turnIndex,
                        rulesApplied = rules,
                        multiPath = pathExecutionShape == PathExecutionShape.MultiPath
                    )
                )
            }

            normalized
        }

        else
        {
            request.inputData
        }

        base.text = effectiveInputData.toString()
    }
    else
    {
        base.text = when
        {
            originalInputText != null && effectiveSchema.isNotEmpty() -> "$originalInputText\n\n$effectiveSchema"
            originalInputText != null -> originalInputText
            effectiveSchema.isNotEmpty() -> effectiveSchema
            else -> base.text
        }
    }
    base.metadata.putAll(
        mutableMapOf<Any, Any>(
            "selectedPath" to path.pathName,
            "pathRequest" to request
        )
    )
    return base
}

//=========================================Group I: Health/Memory/Compaction==========================================
// Shared file-level job tracking for background memory agents. Lives at file scope
// because background agents may be queued from suspend functions across many
// turn invocations; the mutex guarantees only one queue mutation at a time.

internal val backgroundJobs: MutableList<Job> = mutableListOf()
internal val backgroundMutex: Mutex = Mutex()

/**
 * Returns true if the current context fill ratio exceeds the configured
 * [compactionThreshold]. Used by all three compaction strategies to gate
 * whether compaction should fire this turn.
 */
internal fun PumpStation.shouldCompact(): Boolean =
    contextFillRatio() > compactionThresholdInternal

//=========================================v3: Pre-prune==========================================================

/**
 * Pre-prune step applied to the raw [turnHistory] before it reaches the summary agent.
 * Pure-Kotlin transforms that drop noise the LLM doesn't need to see, so the LLM cost
 * of compaction is paid on the smallest possible input. The default implementation is
 * the chain in [defaultPrePruneForCompaction]; the developer can replace it via
 * [PumpStation.setPrePruneTransform] or extend it via
 * [PumpStation.appendPrePruneTransform].
 */
internal suspend fun PumpStation.prePruneForCompaction(rawTurns: List<ConverseData>): List<ConverseData>
{
    val custom = prePruneTransformInternal
    val baseList = if (custom != null)
    {
        custom.invoke(rawTurns, this)
    }
    else
    {
        defaultPrePruneForCompaction(rawTurns)
    }
    var result = baseList
    for (extra in extraPrePruneTransformsInternal)
    {
        result = extra.invoke(result, this)
    }
    return result
}

/**
 * Default pre-prune transform. The eight rules run in order; each drops or rewrites
 * a specific kind of noise:
 *  1. Drop blank turns (no text, no binary, no context).
 *  2. Drop stash placeholders (the full content is already in `stashInternal`).
 *  3. Keep only the most-recent system message.
 *  4. Drop pure echo turns (text exactly equal to the previous turn's text).
 *  5. Collapse adjacent tool-call/result pairs.
 *  6. Strip excess metadata keys (keep only the allowlist).
 *  7. Normalize whitespace (collapse runs of newlines, trim per turn).
 *  8. Drop turns already in [turnSummary] (case-insensitive contains check).
 */
internal fun PumpStation.defaultPrePruneForCompaction(rawTurns: List<ConverseData>): List<ConverseData>
{
    val turnSummaryLower = turnSummary.lowercase()

    // Rule 1: drop blank
    var turns = rawTurns.filter { turn ->
        turn.content.text.isNotBlank() || turn.content.binaryContent.isNotEmpty()
    }

    // Rule 2: drop stash placeholders
    turns = turns.filter { it.content.metadata["stashId"] == null }

    // Rule 3: keep only the most-recent system message
    val lastSystemIndex = turns.indexOfLast { it.role == ConverseRole.system }
    turns = turns.filterIndexed { i, turn ->
        turn.role != ConverseRole.system || i == lastSystemIndex
    }

    // Rule 4: drop pure echoes (text exactly equal to previous turn's text after trim)
    turns = turns.fold(mutableListOf<ConverseData>()) { acc, turn ->
        val last = acc.lastOrNull()
        if (last != null && last.content.text.trim() == turn.content.text.trim())
        {
            acc  // drop this echo
        }
        else
        {
            acc.add(turn)
            acc
        }
    }.toList()

    // Rule 5: collapse adjacent tool-call/result pairs into a single summary turn.
    // Heuristic: a ConverseRole.tool_response turn followed by a ConverseRole.assistant turn
    // whose text is JSON containing a "name" field that names the same tool. Best
    // effort; drops the pair and inserts a single assistant turn noting the call.
    val collapsed = mutableListOf<ConverseData>()
    var i = 0
    while (i < turns.size)
    {
        val current = turns[i]
        val next = turns.getOrNull(i + 1)
        if (current.role == ConverseRole.tool_response && next != null && next.role == ConverseRole.assistant)
        {
            collapsed.add(ConverseData(
                role = ConverseRole.assistant,
                content = MultimodalContent(text = "[tool-call: ${current.content.text.take(120)}]")
            ))
            i += 2
        }
        else
        {
            collapsed.add(current)
            i += 1
        }
    }
    turns = collapsed

    // Rule 6: strip excess metadata (keep only the allowlist).
    val allowedMeta = setOf("stashId", "pathName", "toolName", "tokenCount")
    turns = turns.map { turn ->
        if (turn.content.metadata.isEmpty()) turn
        else
        {
            val kept = turn.content.metadata.filterKeys { it in allowedMeta }
            if (kept.size == turn.content.metadata.size) turn
            else
            {
                val c = turn.content.deepCopy()
                c.metadata.clear()
                c.metadata.putAll(kept)
                ConverseData(role = turn.role, content = c)
            }
        }
    }

    // Rule 7: normalize whitespace per turn.
    turns = turns.map { turn ->
        val normalized = turn.content.text.replace(Regex("\n{3,}"), "\n\n").trim()
        if (normalized == turn.content.text) turn
        else
        {
            val c = turn.content.deepCopy()
            c.text = normalized
            ConverseData(role = turn.role, content = c)
        }
    }

    // Rule 8: drop turns already in turnSummary (case-insensitive contains).
    if (turnSummaryLower.isNotBlank())
    {
        turns = turns.filter { turn ->
            val text = turn.content.text.lowercase()
            !turnSummaryLower.contains(text)
        }
    }

    return turns
}

//=========================================v3.5: SafePrune phase================================================

/**
 * Run the optional SafePrune phase. Fires when [safePruneEnabledInternal] is true
 * and the size gate is met. Each enabled [SafePruneStrategy] runs in declared order
 * against the same turnHistory snapshot; later strategies see the output of earlier
 * ones. The protect-recent-N tail of the history is never mutated.
 *
 * No LLM call. Emits a single [SafePruneApplied] event with a [SafePruneReport] when
 * at least one strategy fires and the size gate is met. When disabled or below
 * threshold, no event is emitted.
 */
internal suspend fun PumpStation.runSafePrunePhase()
{
    // A forced run bypasses the history size threshold. It does not enable the
    // feature: safe prune still requires the developer to have turned it on and
    // selected at least one strategy.
    val forced = consumeForce(PumpStationForceTarget.SafePrune)
    if (!safePruneEnabledInternal)
    {
        if (forced) emitForceSkipped(PumpStationForceTarget.SafePrune, PumpStationPhase.SafePrune, "safe prune not enabled")
        return
    }
    if (safePruneEnabledStrategiesInternal.isEmpty())
    {
        if (forced) emitForceSkipped(PumpStationForceTarget.SafePrune, PumpStationPhase.SafePrune, "no safe prune strategies enabled")
        return
    }
    if (!forced && turnHistory.history.size <= safePruneSizeThresholdInternal) return
    if (forced) emitForceApplied(PumpStationForceTarget.SafePrune, PumpStationPhase.SafePrune, "safe-prune")

    val originalCount = turnHistory.history.size
    val originalChars = turnHistory.history.sumOf { it.content.text.length }

    val snapshot = turnHistory.history.toList()
    val globalProtectBoundary = resolveSafePruneProtectBoundary(safePruneProtectRecentNInternal, snapshot.size)

    val enabledSnapshot = safePruneEnabledStrategiesInternal.toSet()
    val dryRunSet = safePruneStrategyDryRunInternal
    val isAnyDryRun = enabledSnapshot.any { it in dryRunSet }

    // Two parallel pipelines: the actual list (only non-dry-run strategies applied)
    // and the hypothetical list (all strategies applied, including dry-run).
    // The hypothetical list is what the SafePruneDryRunCompleted report carries;
    // the actual list is what replaces turnHistory when no dry-run is active.
    var workingActual = snapshot
    var workingHypothetical = snapshot

    fun runStrategy(
        strategy: SafePruneStrategy,
        apply: (List<ConverseData>, Int) -> List<ConverseData>,
        hypotheticalApply: (List<ConverseData>, Int) -> List<ConverseData> = apply
    )
    {
        if (strategy !in enabledSnapshot) return
        val boundary = resolveStrategyBoundary(strategy, snapshot.size, globalProtectBoundary)
        if (strategy !in dryRunSet)
        {
            workingActual = apply(workingActual, boundary)
        }
        workingHypothetical = hypotheticalApply(workingHypothetical, boundary)
    }

    runStrategy(SafePruneStrategy.ReplaceWithSummaryRef,
        { entries, boundary -> applyReplaceWithSummaryRef(entries, boundary, turnSummary) })
    runStrategy(SafePruneStrategy.DropPureEchoes,
        { entries, boundary -> applyDropPureEchoes(entries, boundary) })
    runStrategy(SafePruneStrategy.CollapseToolCallResults,
        { entries, boundary -> applyCollapseToolCallResults(entries, boundary) })
    runStrategy(SafePruneStrategy.DeduplicateByHash,
        { entries, boundary -> applyDeduplicateByHash(entries, boundary, safePruneHashWindowInternal.coerceAtLeast(1)) })
    runStrategy(SafePruneStrategy.StripLongToolArguments,
        { entries, boundary -> applyStripLongToolArguments(entries, boundary, safePruneMaxToolArgLengthInternal.coerceAtLeast(1)) })
    runStrategy(SafePruneStrategy.MetadataOnlyCompression,
        { entries, boundary -> applyMetadataOnlyCompression(entries, boundary) })

    // Determine if any mutation happened. Use the hypothetical list for the report
    // (which is what the dry-run consumer cares about) and the actual list for the
    // mutation (which is what turnHistory will become).
    val actualChars = workingActual.sumOf { it.content.text.length }
    val actualCountChanged = workingActual.size != snapshot.size
    val actualTextChanged = actualChars != originalChars

    if (!actualCountChanged && !actualTextChanged && !isAnyDryRun)
    {
        // No strategy produced a mutation. Skip both event emissions.
        return
    }

    val hypotheticalChars = workingHypothetical.sumOf { it.content.text.length }
    val hypotheticalTokensRemoved = (originalChars - hypotheticalChars).coerceAtLeast(0) / 4
    val hypotheticalCount = workingHypothetical.size

    // The report always describes the HYPOTHETICAL effect (full strategy sweep).
    // That way observers comparing reports across dry-run on/off see consistent numbers.
    val report = SafePruneReport(
        enabledFlags = enabledSnapshot,
        originalCount = originalCount,
        finalCount = hypotheticalCount,
        tokensRemoved = hypotheticalTokensRemoved,
        firedAtTurnIndex = taskState.turnIndex
    )

    if (isAnyDryRun)
    {
        // Dry-run strategies don't get applied, but non-dry-run strategies DO.
        // The history still reflects the partial (non-dry-run) effect; the report
        // describes the full hypothetical effect for observability.
        turnHistory.history.clear()
        turnHistory.history.addAll(workingActual)
        emitEventInternal(SafePruneDryRunCompleted(
            runId = taskState.runId,
            turnIndex = taskState.turnIndex,
            phase = PumpStationPhase.SafePruneDryRun,
            report = report
        ))
        return
    }

    turnHistory.history.clear()
    turnHistory.history.addAll(workingActual)

    emitEventInternal(SafePruneApplied(
        runId = taskState.runId,
        turnIndex = taskState.turnIndex,
        phase = PumpStationPhase.SafePrune,
        report = report
    ))
}

/**
 * Resolve the protectBoundary from a protectRecentN value. Clamps to [0, snapshotSize].
 */
internal fun resolveSafePruneProtectBoundary(protectRecentN: Int, snapshotSize: Int): Int
{
    val protectN = protectRecentN.coerceAtLeast(0)
    return (snapshotSize - protectN).coerceAtLeast(0)
}

/**
 * Resolve the effective protectBoundary for a single strategy, honouring any
 * per-strategy [SafePrunePolicy] override. Falls back to the PumpStation-global
 * boundary when the policy is null or when the policy's protectRecentN is null.
 *
 * The caller passes [snapshotSize] (the current turnHistory size) so the boundary
 * is computed against the actual history, not against the strategies set.
 */
internal fun PumpStation.resolveStrategyBoundary(
    strategy: SafePruneStrategy,
    snapshotSize: Int,
    globalBoundary: Int
): Int
{
    val policy = safePruneStrategyPoliciesInternal[strategy]
    val effectiveProtectN = policy?.protectRecentN ?: return globalBoundary
    return resolveSafePruneProtectBoundary(effectiveProtectN, snapshotSize)
}

/**
 * Strategy A: rewrite entries older than [protectBoundary] whose text already appears
 * in [turnSummary] to a `[See turnSummary]` marker. Metadata preserved.
 */
internal fun applyReplaceWithSummaryRef(
    entries: List<ConverseData>,
    protectBoundary: Int,
    turnSummary: String
): List<ConverseData>
{
    if (turnSummary.isBlank() || protectBoundary >= entries.size) return entries
    val summaryLower = turnSummary.lowercase()
    return entries.mapIndexed { index, turn ->
        if (index < protectBoundary)
        {
            val text = turn.content.text
            if (text.isNotBlank() && summaryLower.contains(text.lowercase()))
            {
                val rewritten = turn.content.deepCopy()
                rewritten.text = "[See turnSummary]"
                ConverseData(role = turn.role, content = rewritten)
            }
            else turn
        }
        else turn
    }
}

/**
 * Strategy B: drop entries whose trimmed text matches the immediately-preceding entry's
 * trimmed text. Applied to entries older than [protectBoundary].
 */
internal fun applyDropPureEchoes(
    entries: List<ConverseData>,
    protectBoundary: Int
): List<ConverseData>
{
    if (entries.isEmpty()) return entries
    val result = mutableListOf<ConverseData>()
    for ((index, turn) in entries.withIndex())
    {
        if (index < protectBoundary)
        {
            // index is within the eligible region — apply echo check
            val last = result.lastOrNull()
            if (last != null && last.content.text.trim() == turn.content.text.trim() && turn.content.text.isNotBlank())
            {
                // drop pure echo
            }
            else
            {
                result.add(turn)
            }
        }
        else
        {
            // protected region — never mutate
            result.add(turn)
        }
    }
    return result
}

/**
 * Strategy C: collapse adjacent agent/tool_result pairs into a single assistant
 * turn with a `[tool-call: {preview}]` marker. Applied to entries older than [protectBoundary].
 *
 * Heuristic: a ConverseRole.agent turn followed by any of the tool-response roles
 * (tool_response / pcp_response / mcp_response) is treated as a single tool invocation
 * and replaced with a marker that preserves a 120-char preview of the call text.
 */
internal fun applyCollapseToolCallResults(
    entries: List<ConverseData>,
    protectBoundary: Int
): List<ConverseData>
{
    if (entries.size < 2) return entries
    val toolResponseRoles = setOf(
        ConverseRole.tool_response,
        ConverseRole.pcp_response,
        ConverseRole.mcp_response
    )
    val result = mutableListOf<ConverseData>()
    var index = 0
    while (index < entries.size)
    {
        val current = entries[index]
        val next = entries.getOrNull(index + 1)

        if (index >= protectBoundary)
        {
            // protected region — never mutate
            result.add(current)
            index += 1
            continue
        }

        if (current.role == ConverseRole.agent && next != null && next.role in toolResponseRoles)
        {
            val preview = current.content.text.take(120)
            result.add(ConverseData(
                role = ConverseRole.assistant,
                content = MultimodalContent(text = "[tool-call: $preview]")
            ))
            index += 2
        }
        else
        {
            result.add(current)
            index += 1
        }
    }
    return result
}

/**
 * Strategy D: drop entries whose text SHA-256 matches an earlier entry within the last
 * [hashWindow] positions. Entries older than [protectBoundary] are eligible.
 */
internal fun applyDeduplicateByHash(
    entries: List<ConverseData>,
    protectBoundary: Int,
    hashWindow: Int
): List<ConverseData>
{
    if (entries.isEmpty()) return entries
    val result = mutableListOf<ConverseData>()
    val recentHashes = ArrayDeque<String>(hashWindow)
    for ((index, turn) in entries.withIndex())
    {
        if (index >= protectBoundary)
        {
            // protected region — never mutate
            result.add(turn)
            recentHashes.addLast(hashText(turn.content.text))
            if (recentHashes.size > hashWindow) recentHashes.removeFirst()
            continue
        }
        val hash = hashText(turn.content.text)
        if (turn.content.text.isNotBlank() && hash in recentHashes)
        {
            // drop duplicate within window
        }
        else
        {
            result.add(turn)
            recentHashes.addLast(hash)
            if (recentHashes.size > hashWindow) recentHashes.removeFirst()
        }
    }
    return result
}

/**
 * Strategy E: replace tool_response entries whose text length exceeds [maxLength]
 * with a `[tool-call: {name} — args truncated, was {N} chars]` stub. Entries older than
 * [protectBoundary] are eligible.
 */
internal fun applyStripLongToolArguments(
    entries: List<ConverseData>,
    protectBoundary: Int,
    maxLength: Int
): List<ConverseData>
{
    return entries.mapIndexed { index, turn ->
        if (index < protectBoundary && turn.role == ConverseRole.tool_response && turn.content.text.length > maxLength)
        {
            val name = extractToolName(turn.content.text)
            val stub = "[tool-call: $name — args truncated, was ${turn.content.text.length} chars]"
            val rewritten = turn.content.deepCopy()
            rewritten.text = stub
            ConverseData(role = turn.role, content = rewritten)
        }
        else turn
    }
}

/**
 * Strategy F: drop system-role entries whose text is empty and which carry only
 * metadata. Entries older than [protectBoundary] are eligible. Entries whose metadata
 * includes `pathName` or `tokenCount` are preserved regardless (those keys carry
 * signal for downstream tracing).
 */
internal fun applyMetadataOnlyCompression(
    entries: List<ConverseData>,
    protectBoundary: Int
): List<ConverseData>
{
    val protectedKeys = setOf("pathName", "tokenCount")
    return entries.filterIndexed { index, turn ->
        if (index < protectBoundary &&
            turn.role == ConverseRole.system &&
            turn.content.text.isBlank() &&
            turn.content.metadata.isNotEmpty() &&
            protectedKeys.none { it in turn.content.metadata.keys })
        {
            false
        }
        else true
    }
}

private fun hashText(text: String): String
{
    val digest = java.security.MessageDigest.getInstance("SHA-256")
    val bytes = digest.digest(text.toByteArray(Charsets.UTF_8))
    return bytes.joinToString("") { "%02x".format(it) }
}

private fun extractToolName(toolResponseText: String): String
{
    val match = Regex("\"name\"\\s*:\\s*\"([^\"]+)\"").find(toolResponseText)
    return match?.groupValues?.get(1) ?: "unknown"
}

//=========================================v3: Strategy implementations=============================================

/**
 * Estimated token count for a list of [ConverseData] entries. Used by the [Inflated]
 * check in every strategy: the output's estimated tokens must not exceed the input's.
 * The estimate is a rough character-based heuristic matching the existing
 * [contextFillRatio] math (4 chars per token).
 */
internal fun estimateTokensForCompaction(turns: List<ConverseData>): Int
{
    return turns.sumOf { it.content.text.length } / 4
}

/**
 * Whole-strategy compaction. Summarizes the entire pre-pruned turn history into a
 * single assistant message and clears the previous history.
 *
 * The function takes the pre-pruned turn list and a [capturedGeneration] so the
 * orchestrator owns the cursor. The summary agent is invoked under
 * [summaryMutex][com.TTT.Pipeline.PumpStation.summaryMutex] so concurrent async
 * summary updates serialize against this call. The CAS check on return drops the
 * result if the cursor has moved in the meantime (a concurrent compaction committed
 * first).
 */
internal suspend fun PumpStation.compactWholeWithCapturedState(
    prePrunedTurns: List<ConverseData>,
    capturedGeneration: Long
): CompactionResult
{
    if (summaryAgentInternal == null) return CompactionResult.SkippedNoAgent

    val inputTokens = estimateTokensForCompaction(prePrunedTurns)
    val summaryContent = MultimodalContent(text = prePrunedTurns.joinToString("\n") { "[${it.role}] ${it.content.text}" })

    val summary = summaryMutex.withLock {
        // Re-check the CAS inside the lock so we don't waste an LLM call if a concurrent
        // compaction committed between our entry and our summary-agent invocation.
        if (compactionCursorWrite.generation != capturedGeneration) return@withLock null
        summaryAgentInternal!!.executeLocal(summaryContent)
    } ?: return CompactionResult.DiscardedPreEmpted(
        observedGeneration = capturedGeneration,
        currentGeneration = compactionCursorWrite.generation
    )

    val outputTokens = summary.text.length / 4
    if (outputTokens > inputTokens)
    {
        return CompactionResult.Inflated(inputTokens, outputTokens, attempt = 1)
    }

    // CAS apply
    return if (compactionCursorWrite.generation == capturedGeneration)
    {
        applyCompactionResult(summary, prePrunedTurns.size, capturedGeneration, inputTokens, outputTokens, null)
    }
    else
    {
        CompactionResult.DiscardedPreEmpted(capturedGeneration, compactionCursorWrite.generation)
    }
}

/**
 * Sequential chunked strategy. Partitions the pre-pruned turns into roughly equal
 * contiguous chunks, then summarizes each in order, carrying the running summary
 * forward as context for the next chunk. Causal ordering is preserved.
 */
internal suspend fun PumpStation.compactChunkedSequentialWithCapturedState(
    prePrunedTurns: List<ConverseData>,
    capturedGeneration: Long
): CompactionResult
{
    if (summaryAgentInternal == null) return CompactionResult.SkippedNoAgent

    val inputTokens = estimateTokensForCompaction(prePrunedTurns)
    val chunkCount = computeChunkCount(inputTokens, prePrunedTurns.size)
    val chunks = prePrunedTurns.chunkRounded(chunkCount)

    var runningSummary: String? = null
    for ((index, chunk) in chunks.withIndex())
    {
        // Pre-check CAS: bail if a concurrent compaction committed.
        if (compactionCursorWrite.generation != capturedGeneration)
        {
            return CompactionResult.DiscardedPreEmpted(capturedGeneration, compactionCursorWrite.generation)
        }
        val prompt = if (runningSummary == null)
        {
            MultimodalContent(text = chunk.joinToString("\n") { "[${it.role}] ${it.content.text}" })
        }
        else
        {
            MultimodalContent(
                text = "PREVIOUS SUMMARY:\n${runningSummary}\n\nNEW TURNS TO INCORPORATE:\n${
                    chunk.joinToString("\n") { "[${it.role}] ${it.content.text}" }
                }"
            )
        }
        val chunkSummary = summaryMutex.withLock {
            if (compactionCursorWrite.generation != capturedGeneration) null
            else summaryAgentInternal!!.executeLocal(prompt)
        } ?: return CompactionResult.DiscardedPreEmpted(capturedGeneration, compactionCursorWrite.generation)
        runningSummary = chunkSummary.text
    }

    val finalText = runningSummary ?: return CompactionResult.SkippedBelowThreshold
    val finalContent = MultimodalContent(text = finalText)
    val outputTokens = finalText.length / 4
    if (outputTokens > inputTokens)
    {
        return CompactionResult.Inflated(inputTokens, outputTokens, attempt = 1)
    }
    return if (compactionCursorWrite.generation == capturedGeneration)
    {
        applyCompactionResult(finalContent, prePrunedTurns.size, capturedGeneration, inputTokens, outputTokens, ChunkFanoutMode.Sequential)
    }
    else
    {
        CompactionResult.DiscardedPreEmpted(capturedGeneration, compactionCursorWrite.generation)
    }
}

/**
 * Parallel chunked strategy. Partitions the pre-pruned turns into roughly equal
 * chunks, summarizes each concurrently with bounded concurrency (semaphore permit
 * count = [PumpStation.maxParallelChunksInternal]), then folds the per-chunk
 * summaries into one final summary via a second summary-agent call.
 *
 * Cancellation propagates through the [coroutineScope]: if the kill switch trips or
 * the scope is cancelled, in-flight chunk coroutines throw [CancellationException]
 * and the fold is skipped.
 */
internal suspend fun PumpStation.compactChunkedParallelWithCapturedState(
    prePrunedTurns: List<ConverseData>,
    capturedGeneration: Long
): CompactionResult
{
    if (summaryAgentInternal == null) return CompactionResult.SkippedNoAgent

    val inputTokens = estimateTokensForCompaction(prePrunedTurns)
    val chunkCount = computeChunkCount(inputTokens, prePrunedTurns.size)
    val chunks = prePrunedTurns.chunkRounded(chunkCount)
    val permits = maxParallelChunksInternal.coerceAtLeast(1)
    val semaphore = Semaphore(permits = permits)

    val perChunkSummaries: List<MultimodalContent?> = coroutineScope {
        chunks.mapIndexed { idx, chunk ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    summaryMutex.withLock {
                        if (compactionCursorWrite.generation != capturedGeneration) null
                        else
                        {
                            val prompt = MultimodalContent(
                                text = chunk.joinToString("\n") { "[${it.role}] ${it.content.text}" }
                            )
                            summaryAgentInternal!!.executeLocal(prompt)
                        }
                    }
                }
            }
        }.awaitAll()
    }

    // If any chunk saw a moved cursor, the fold is invalid.
    if (perChunkSummaries.any { it == null })
    {
        return CompactionResult.DiscardedPreEmpted(capturedGeneration, compactionCursorWrite.generation)
    }

    // Fold the per-chunk summaries into one final summary.
    val foldInput = perChunkSummaries
        .filterNotNull()
        .joinToString("\n\n=== Chunk Boundary ===\n\n") { it.text }
    val folded = summaryMutex.withLock {
        if (compactionCursorWrite.generation != capturedGeneration) null
        else summaryAgentInternal!!.executeLocal(MultimodalContent(text = foldInput))
    } ?: return CompactionResult.DiscardedPreEmpted(capturedGeneration, compactionCursorWrite.generation)

    val outputTokens = folded.text.length / 4
    if (outputTokens > inputTokens)
    {
        return CompactionResult.Inflated(inputTokens, outputTokens, attempt = 1)
    }
    return if (compactionCursorWrite.generation == capturedGeneration)
    {
        applyCompactionResult(folded, prePrunedTurns.size, capturedGeneration, inputTokens, outputTokens, ChunkFanoutMode.Parallel)
    }
    else
    {
        CompactionResult.DiscardedPreEmpted(capturedGeneration, compactionCursorWrite.generation)
    }
}

/**
 * Hybrid strategy. Picks Whole if there is enough headroom, otherwise Chunked
 * (with the configured fan-out mode). Skips entirely if there is no current memory
 * pressure.
 */
internal suspend fun PumpStation.compactHybridWithCapturedState(
    prePrunedTurns: List<ConverseData>,
    capturedGeneration: Long,
    attempt: Int
): CompactionResult
{
    val headroom = 1.0 - contextFillRatio()
    return if (headroom >= hybridWholeHeadroomInternal)
    {
        compactWholeWithCapturedState(prePrunedTurns, capturedGeneration)
    }
    else
    {
        if (compactionFanoutModeInternal == ChunkFanoutMode.Parallel)
        {
            compactChunkedParallelWithCapturedState(prePrunedTurns, capturedGeneration)
        }
        else
        {
            compactChunkedSequentialWithCapturedState(prePrunedTurns, capturedGeneration)
        }
    }
}

//=========================================v3: Backup ring + restore==============================================

/**
 * Push a [CompactionBackup] onto the ring buffer. Drops the oldest backup if the
 * buffer exceeds [PumpStation.maxCompactionBackupsInternal].
 */
internal fun PumpStation.pushCompactionBackup(backup: CompactionBackup)
{
    val ring = compactionBackupsInternal
    ring.addLast(backup)
    while (ring.size > maxCompactionBackupsInternal)
    {
        ring.removeFirst()
    }
}

/**
 * Restore the most-recent [CompactionBackup] to the harness. Emits
 * [CompactionRolledBack] so observability can see the rollback. Returns the
 * restored backup so the orchestrator can continue with the retry or handoff.
 *
 * If the DITL [PumpStation.compactionRolledBackFunction] is bound, it runs first
 * and may return a replacement backup that is used instead of the rolled-back one.
 */
internal suspend fun PumpStation.restoreFromBackup(
    backup: CompactionBackup,
    reason: String
): CompactionBackup?
{
    emitEventInternal(CompactionRolledBack(
        runId = taskState.runId,
        turnIndex = taskState.turnIndex,
        backupGeneration = backup.generation,
        reason = reason
    ))

    val ditl = compactionRolledBackFunctionInternal
    val effective = if (ditl != null) ditl.invoke(backup, reason, this) else null

    val apply = effective ?: backup
    turnHistory.history.clear()
    turnHistory.history.addAll(apply.turnHistory)
    taskState.latestContent = apply.latestContent
    contextWindow.loreBookKeys.clear()
    contextWindow.loreBookKeys.putAll(apply.contextWindow.loreBookKeys)
    // MiniBank is a small map; replace wholesale.
    miniBank.contextMap.clear()
    miniBank.contextMap.putAll(apply.miniBank.contextMap)

    // Roll the cursor back so the next attempt can re-claim the slot.
    compactionCursorWrite = compactionCursorWrite.copy(generation = backup.generation)

    return apply
}

/**
 * Compute the number of chunks to use for the Chunked strategy. Returns at least 1,
 * capped by [PumpStation.maxChunksInternal].
 */
internal fun PumpStation.computeChunkCount(inputTokens: Int, turnsCount: Int): Int
{
    if (turnsCount <= 1) return 1
    val byBudget = if (chunkTokenBudgetInternal <= 0) 1 else maxOf(1, inputTokens / chunkTokenBudgetInternal)
    val byTurns = turnsCount
    val raw = minOf(byBudget, byTurns, maxChunksInternal)
    return maxOf(1, raw)
}

/**
 * Partition a list into [chunkCount] roughly-equal contiguous slices. Used by the
 * Chunked strategies. Always returns at least one chunk (the input itself if
 * chunkCount is 1 or the list is small).
 */
internal fun <T> List<T>.chunkRounded(chunkCount: Int): List<List<T>>
{
    if (chunkCount <= 1 || size <= 1) return listOf(this)
    val n = minOf(chunkCount, size)
    val chunkSize = (size + n - 1) / n  // ceil
    return this.chunked(chunkSize)
}

/**
 * Apply a successful compaction result. Replaces [turnHistory] with a single
 * assistant message containing the summary, then advances the [compactionCursor].
 * Returns [CompactionResult.Applied].
 */
internal fun PumpStation.applyCompactionResult(
    summary: MultimodalContent,
    previousHistorySize: Int,
    generation: Long,
    inputTokens: Int,
    outputTokens: Int,
    fanout: ChunkFanoutMode?
): CompactionResult.Applied
{
    turnHistory.history.clear()
    turnHistory.add(ConverseData(role = ConverseRole.assistant, content = summary))
    compactionCursorWrite = CompactionCursor(
        generation = generation,
        lastCompactedTurnIndex = taskState.turnIndex,
        lastCompactionStrategy = compactionStrategyInternal,
        lastCompactionInputTokens = inputTokens,
        lastCompactionOutputTokens = outputTokens,
        lastCompactionTimestamp = System.currentTimeMillis(),
        lastFanoutMode = fanout
    )
    return CompactionResult.Applied(inputTokens, outputTokens, generation, fanout)
}

/**
 * Run the proactive health check. Fires if forced, turn interval, error ratio,
 * built-in path-loop detection, or custom [healthTriggerFunction] triggers.
 */
internal suspend fun PumpStation.runHealthCheckPhase()
{
    // A forced health check bypasses the interval, error-ratio, loop-detector, and custom trigger gates.
    val forced = consumeForce(PumpStationForceTarget.HealthCheck)
    val loopConfig = pathLoopDetectionConfigInternal
    val detectedLoop = if(loopConfig != null)
    {
        pathLoopDetectorInternal.evaluate(taskState.turnIndex, loopConfig)
    }

    else null

    // Direct steering action operates even when no healthAgent is configured.
    if(detectedLoop != null && loopConfig != null && loopConfig.action == PathLoopAction.SteerDirectly)
    {
        val hintText = loopConfig.directSteeringHintBuilder?.invoke(detectedLoop)
            ?: PumpStationPathLoopDetector.defaultDirectSteeringHint(detectedLoop)
        steeringService.enqueueOneShot(
            PumpStationPausePhase.BeforeDispatch,
            MultimodalContent(text = hintText)
        )
        if(!forced) return
    }

    if(healthAgentInternal == null && healthAgentBuilderFunctionInternal == null)
    {
        if(forced) emitForceSkipped(PumpStationForceTarget.HealthCheck, PumpStationPhase.HealthCheck, "no health agent configured")
        return
    }

    val turnsSinceLast = taskState.turnIndex - lastHealthCheckTurnInternal
    val errorRatio = computeErrorRatio()
    val triggerReason: String? = when
    {
        forced -> "forced"
        healthAgentTurnIntervalInternal != null && turnsSinceLast >= healthAgentTurnIntervalInternal!! -> "turn_interval"
        healthAgentErrorRatioThresholdInternal != null && errorRatio >= healthAgentErrorRatioThresholdInternal!! -> "error_ratio"
        detectedLoop != null -> detectedLoop.triggerReason
        else -> healthTriggerFunctionInternal?.invoke(this)
    }
    if(triggerReason == null) return

    // Deduplicate overlapping non-forced checks while an async health check is already running.
    val acquiredFlag = healthCheckInFlightInternal.compareAndSet(false, true)
    if(!forced && !acquiredFlag) return

    try
    {
        if(forced) emitForceApplied(PumpStationForceTarget.HealthCheck, PumpStationPhase.HealthCheck, "health-check")

        val agent = healthAgentBuilderFunctionInternal?.invoke(this) ?: healthAgentInternal!!
        if(healthAgentBuilderFunctionInternal != null)
        {
            agent.setParentInterface(this)
            agent.P2PInit()
            if(agent is Pipeline)
            {
                val healthPrompt = customHealthSystemPrompt ?: buildHealthSystemPrompt()
                applyPromptsToPipeline(agent, healthPrompt, null)
            }
        }

        val turnIndexSnapshot = taskState.turnIndex
        lastHealthCheckTurnInternal = turnIndexSnapshot

        val baseContext = buildHealthContextData(triggerReason, detectedLoop)
        val finalContext = preHealthContextFunctionInternal?.invoke(baseContext, this) ?: baseContext
        val healthContextContent = MultimodalContent(text = serialize(finalContext, false))
        val runSynchronously = forced || (detectedLoop != null && loopConfig?.blockOnLoopTrigger == true)

        if(healthAgentConcurrencyModeInternal == PumpStationConcurrencyMode.Async && !runSynchronously)
        {
            val launched = backgroundMutex.withLock {
                val job = launchAsyncJob {
                    try
                    {
                        executeHealthCheckWork(agent, healthContextContent, turnIndexSnapshot, triggerReason)
                    }
                    catch(e: kotlinx.coroutines.CancellationException)
                    {
                        throw e
                    }
                    catch(e: Throwable)
                    {
                        emitEventInternal(
                            HealthCheckCompleted(
                                runId = taskState.runId,
                                turnIndex = turnIndexSnapshot,
                                status = HealthStatus.Unknown,
                                warnings = 1,
                                terminateHarness = false,
                                warningMessages = listOf("Async health check failed: ${e.message ?: e::class.simpleName}")
                            )
                        )
                    }
                    finally
                    {
                        if(acquiredFlag) healthCheckInFlightInternal.set(false)
                    }
                }
                backgroundJobs += job
                job
            }
            // Referenced to keep background tracking explicit.
            launched
        }
        else
        {
            try
            {
                executeHealthCheckWork(agent, healthContextContent, turnIndexSnapshot, triggerReason)
            }
            finally
            {
                if(acquiredFlag) healthCheckInFlightInternal.set(false)
            }
        }
    }
    catch(e: Throwable)
    {
        if(acquiredFlag) healthCheckInFlightInternal.set(false)
        throw e
    }
}

private suspend fun PumpStation.executeHealthCheckWork(
    agent: P2PInterface,
    healthContextContent: MultimodalContent,
    turnIndexSnapshot: Int,
    triggerReason: String?
)
{
    emitEventInternal(
        HealthCheckStarted(
            runId = taskState.runId,
            turnIndex = turnIndexSnapshot,
            triggerReason = triggerReason
        )
    )
    val result = agent.executeLocal(healthContextContent)
    val healthUsage = agentTokenUsage(agent)
    val rawReport = parseHealthReport(result)
    val report = postHealthCheckFunctionInternal?.invoke(rawReport, this) ?: rawReport
    if(report.terminateHarness)
    {
        taskState.latestContent?.terminatePipeline = true
        pendingHealthTerminationInternal.set(true)
    }

    emitEventInternal(
        HealthCheckCompleted(
            runId = taskState.runId,
            turnIndex = turnIndexSnapshot,
            status = report.status,
            warnings = report.warnings.size,
            terminateHarness = report.terminateHarness,
            warningMessages = report.warnings,
            suggestions = report.suggestions,
            inputTokens = healthUsage?.first,
            outputTokens = healthUsage?.second?.first,
            totalTokens = healthUsage?.second?.second
        )
    )
}

/**
 * Queue memory agents (lorebook, summary) for background execution. Block on
 * them if context fill ratio exceeds [compactionThreshold] so the harness does
 * not advance into a context blowout.
 */
internal suspend fun PumpStation.runMemoryUpdatePhase()
{
    emitEventInternal(MemoryUpdateStarted(
        runId = taskState.runId,
        turnIndex = taskState.turnIndex,
        memoryMode = memoryManagementModeInternal
    ))

    val lorebookForced = consumeForce(PumpStationForceTarget.Lorebook)
    val summaryForced = consumeForce(PumpStationForceTarget.Summary)
    val legacyIntervalHit = (backgroundTurnIntervalInternal > 0 && taskState.turnIndex % backgroundTurnIntervalInternal == 0)
    val lorebookIntervalHit = lorebookTurnIntervalInternal?.let { interval ->
        interval > 0 && taskState.turnIndex > 0 && taskState.turnIndex % interval == 0
    } ?: legacyIntervalHit
    val summaryIntervalHit = summaryTurnIntervalInternal?.let { interval ->
        interval > 0 && taskState.turnIndex > 0 && taskState.turnIndex % interval == 0
    } ?: legacyIntervalHit
    val pressure = contextFillRatio() > compactionThresholdInternal

    // A forced run is independent per agent: the lorebook and summary agents share
    // the interval / pressure gate (unless overridden), and each is forceable on its own.
    val lorebookRuns = lorebookAgentInternal != null && (lorebookIntervalHit || pressure || lorebookForced)
    val summaryRuns = summaryAgentInternal != null && (summaryIntervalHit || pressure || summaryForced)

    // An unconfigured target is reported outside the run gate. The force is consumed
    // either way, so it must never disappear without a trace - otherwise a forced
    // target with no agent configured would look exactly like a force that fired.
    if (lorebookForced && lorebookAgentInternal == null)
    {
        emitForceSkipped(PumpStationForceTarget.Lorebook, PumpStationPhase.MemoryUpdate, "no lorebook agent configured")
    }
    if (summaryForced && summaryAgentInternal == null)
    {
        emitForceSkipped(PumpStationForceTarget.Summary, PumpStationPhase.MemoryUpdate, "no summary agent configured")
    }

    if(lorebookRuns || summaryRuns)
    {
        // A forced agent is awaited below (bounded by the memory-update timeout) so the
        // forced run is deterministic. A background job that finalization cancels before
        // it is ever dispatched would never reach the agent at all, which would turn a
        // forced run into a silent no-op.
        val forcedJobs = mutableListOf<Job>()
        if (lorebookRuns)
        {
            if (lorebookForced) emitForceApplied(PumpStationForceTarget.Lorebook, PumpStationPhase.MemoryUpdate, "memory-update")
            val lorebookJob = backgroundMutex.withLock {
                val launched = launchAsyncJob { updateLorebook() }
                backgroundJobs += launched
                launched
            }
            if (lorebookForced) forcedJobs += lorebookJob
        }
        if (summaryRuns)
        {
            if (summaryForced) emitForceApplied(PumpStationForceTarget.Summary, PumpStationPhase.MemoryUpdate, "memory-update")
            val summaryJob = backgroundMutex.withLock {
                val launched = launchAsyncJob { updateSummary() }
                backgroundJobs += launched
                launched
            }
            if (summaryForced) forcedJobs += summaryJob
        }
        awaitForcedJobs(forcedJobs)
    }

    if (pressure)
    {
        withTimeoutOrNull(memoryUpdateTimeoutMsInternal) {
            backgroundJobs.forEach { it.join() }
        }
        backgroundJobs.clear()
    }

    val result = MemoryActionResult(
        memoryMode = memoryManagementModeInternal,
        memoryStrategy = compactionStrategyInternal,
        loreBookActive = lorebookAgentInternal != null,
        summaryActive = summaryAgentInternal != null,
        compactionPercent = contextFillRatio(),
        budgetSettings = tokenBudgetSettings ?: TokenBudgetSettings()
    )
    taskState.memoryActionResult = result

    // Post-memory DITL hook: fires after the lorebook/summary agents have
    // completed (or the memory-update timeout elapsed). The hook receives the
    // current latestContent and may return a transformed version which
    // replaces it. Allows the developer to scrub secrets, normalize output,
    // or annotate the content before the next phase.
    val currentContent = taskState.latestContent
    if (currentContent != null)
{
        // Flag check at the DITL hook point: if the memory agents (or the
        // path that produced latestContent) signaled halt on the content,
        // surface it through lastError and skip the hook.
        val memFlags = checkMultimodalFlags(currentContent, "Memory")
        if (memFlags.shouldHalt)
{
            taskState.lastError = PumpStationError.P2PRequestInvalid
            return
        }
        if (!memFlags.shouldPass)
{
            postMemoryFunctionInternal?.invoke(currentContent, this)?.let { transformed ->
                taskState.latestContent = transformed
                collectGatewayRequests(transformed)
            }
        }
    }

    emitEventInternal(MemoryUpdateCompleted(
        runId = taskState.runId,
        turnIndex = taskState.turnIndex,
        memoryMode = memoryManagementModeInternal,
        result = result
    ))
}

/**
 * v3: Run the compaction strategy with multi-attempt retry and pre-emption detection.
 *
 * The phase is split into a [runCompactionAttempt] per-attempt function (which the
 * orchestrator calls in a loop) and this top-level function (which owns the
 * pre/post-DITL hooks and the event emissions). The attempt loop runs up to
 * [PumpStation.maxCompactionAttemptsInternal] times; on [CompactionResult.Inflated]
 * or [CompactionResult.RolledBack], the orchestrator restores the most-recent
 * [CompactionBackup] and retries with a smaller scope. If the retry budget is
 * exhausted, the harness hands off to the existing truncation path. The kill
 * switch is not part of this cascade.
 */
internal suspend fun PumpStation.runCompactionPhase(): CompactionResult
{
    val initialStrategy = compactionStrategyInternal
    val initialMemoryMode = memoryManagementModeInternal
    // A forced compaction bypasses the fill-ratio threshold but still requires a
    // summary agent to produce the compacted history.
    val forced = consumeForce(PumpStationForceTarget.Compaction)

    // Pre-attempt gate: bail before emitting CompactionStarted so observability does
    // not see a started event for an attempt that was never going to run. Mirrors
    // the pre-v3 behavior: no event when below threshold or no summary agent.
    if (!forced && !shouldAttemptCompaction(initialStrategy))
    {
        return CompactionResult.SkippedBelowThreshold
    }
    if (summaryAgentInternal == null)
    {
        if (forced) emitForceSkipped(PumpStationForceTarget.Compaction, PumpStationPhase.Compaction, "no summary agent configured")
        return CompactionResult.SkippedNoAgent
    }
    if (forced) emitForceApplied(PumpStationForceTarget.Compaction, PumpStationPhase.Compaction, "compaction")

    emitEventInternal(CompactionStarted(
        runId = taskState.runId,
        turnIndex = taskState.turnIndex,
        strategy = initialStrategy,
        memoryMode = initialMemoryMode
    ))

    preCompactionFunctionInternal?.invoke(
        taskState.latestContent ?: MultimodalContent(),
        turnHistory.history.firstOrNull() ?: ConverseData(role = ConverseRole.system, content = MultimodalContent()),
        turnHistory,
        this
    )

    val beforeSize = turnHistory.history.size
    var workingStrategy: PumpStationCompactionStrategy = initialStrategy
    var workingChunkBudget: Int = chunkTokenBudgetInternal
    var lastResult: CompactionResult = CompactionResult.SkippedBelowThreshold
    var attemptsUsed = 0

    while (attemptsUsed < maxCompactionAttemptsInternal)
    {
        attemptsUsed += 1

        // Pre-attempt gate: bail if the strategy is below its threshold.
        if (!forced && !shouldAttemptCompaction(workingStrategy))
        {
            lastResult = CompactionResult.SkippedBelowThreshold
            break
        }
        if (summaryAgentInternal == null)
        {
            lastResult = CompactionResult.SkippedNoAgent
            break
        }

        val result = runCompactionAttempt(workingStrategy, attemptsUsed, workingChunkBudget)
        lastResult = result

        when (result)
        {
            is CompactionResult.Applied,
            is CompactionResult.DiscardedPreEmpted,
            is CompactionResult.SkippedBelowThreshold,
            is CompactionResult.SkippedNoAgent,
            is CompactionResult.SkippedCursorAlreadyAdvanced,
            is CompactionResult.HandedOffToTruncation -> break

            is CompactionResult.Inflated ->
            {
                emitEventInternal(CompactionInflated(
                    runId = taskState.runId,
                    turnIndex = taskState.turnIndex,
                    inputTokens = result.inputTokens,
                    outputTokens = result.outputTokens,
                    attempt = result.attempt,
                    willRetry = attemptsUsed < maxCompactionAttemptsInternal
                ))

                val mostRecent = compactionBackupsInternal.lastOrNull()
                if (mostRecent != null)
                {
                    restoreFromBackup(mostRecent, reason = "Inflated (attempt ${result.attempt})")
                }

                if (attemptsUsed >= maxCompactionAttemptsInternal)
                {
                    lastResult = handOffToTruncation()
                    break
                }

                // Downgrade scope for the next attempt.
                workingStrategy = when (workingStrategy)
                {
                    PumpStationCompactionStrategy.Whole -> PumpStationCompactionStrategy.Chunked
                    PumpStationCompactionStrategy.Chunked -> PumpStationCompactionStrategy.Chunked
                    PumpStationCompactionStrategy.Hybrid -> PumpStationCompactionStrategy.Chunked
                }
                workingChunkBudget = maxOf(1, workingChunkBudget / 2)
            }

            is CompactionResult.RolledBack ->
            {
                if (attemptsUsed >= maxCompactionAttemptsInternal)
                {
                    lastResult = handOffToTruncation()
                    break
                }
                // Strategy stays the same; the rollback is the retry trigger.
            }
        }
    }

    val afterSize = turnHistory.history.size

    if(lastResult is CompactionResult.Applied || lastResult is CompactionResult.HandedOffToTruncation)
    {
        val postCompactionResult = postCompactionFunctionInternal?.invoke(
            taskState.latestContent ?: MultimodalContent(),
            turnHistory,
            this
        )
        collectGatewayRequests(postCompactionResult)
    }

    emitEventInternal(CompactionCompleted(
        runId = taskState.runId,
        turnIndex = taskState.turnIndex,
        strategy = initialStrategy,
        memoryMode = initialMemoryMode,
        previousHistorySize = beforeSize,
        newHistorySize = afterSize,
        result = lastResult
    ))

    return lastResult
}

/**
 * v3: Per-attempt orchestrator. Captures a [CompactionBackup], advances the cursor
 * optimistically, runs the pre-prune + strategy, and emits a [CompactionAttemptCompleted]
 * event. The strategy is parameterized by the working [PumpStationCompactionStrategy]
 * and the working chunk token budget so retry-with-smaller-scope can shrink the input.
 */
internal suspend fun PumpStation.runCompactionAttempt(
    strategy: PumpStationCompactionStrategy,
    attempt: Int,
    chunkBudget: Int
): CompactionResult
{
    if (summaryAgentInternal == null) return CompactionResult.SkippedNoAgent

    val capturedGeneration = compactionCursorWrite.generation + 1
    val capturedTurnIndex = taskState.turnIndex
    val rawTurns = turnHistory.history.toList()

    // Capture backup before doing anything irreversible.
    val backup = CompactionBackup(
        generation = capturedGeneration,
        turnIndex = capturedTurnIndex,
        turnHistory = rawTurns,
        latestContent = taskState.latestContent,
        contextWindow = contextWindow.copy(),
        miniBank = miniBank.copy()
    )
    pushCompactionBackup(backup)

    // Optimistic cursor advance.
    compactionCursorWrite = compactionCursorWrite.copy(
        generation = capturedGeneration,
        lastCompactedTurnIndex = capturedTurnIndex,
        lastCompactionStrategy = strategy
    )

    val prePrunedTurns = prePruneForCompaction(rawTurns)

    // Honor the working chunk budget passed in by the orchestrator.
    val savedChunkBudget = chunkTokenBudget
    chunkTokenBudget = chunkBudget
    try
    {
        val result = when (strategy)
        {
            PumpStationCompactionStrategy.Whole -> compactWholeWithCapturedState(prePrunedTurns, capturedGeneration)
            PumpStationCompactionStrategy.Chunked ->
            {
                if (compactionFanoutModeInternal == ChunkFanoutMode.Parallel)
                {
                    compactChunkedParallelWithCapturedState(prePrunedTurns, capturedGeneration)
                }
                else
                {
                    compactChunkedSequentialWithCapturedState(prePrunedTurns, capturedGeneration)
                }
            }
            PumpStationCompactionStrategy.Hybrid -> compactHybridWithCapturedState(prePrunedTurns, capturedGeneration, attempt)
        }

        emitEventInternal(CompactionAttemptCompleted(
            runId = taskState.runId,
            turnIndex = taskState.turnIndex,
            attempt = attempt,
            strategy = strategy,
            fanout = compactionFanoutModeInternal.takeIf { strategy == PumpStationCompactionStrategy.Chunked },
            result = result
        ))

        return result
    }
    finally
    {
        chunkTokenBudget = savedChunkBudget
    }
}

/**
 * v3: True if the strategy is configured to fire at the current fill ratio. Mirrors
 * the pre-v3 `shouldCompact()` behavior for the per-strategy case and adds
 * [PumpStationCompactionStrategy.Hybrid] headroom handling.
 */
internal fun PumpStation.shouldAttemptCompaction(strategy: PumpStationCompactionStrategy): Boolean
{
    return when (strategy)
    {
        PumpStationCompactionStrategy.Whole -> shouldCompact()
        PumpStationCompactionStrategy.Chunked -> shouldCompact()
        PumpStationCompactionStrategy.Hybrid -> contextFillRatio() >= compactionThresholdInternal
    }
}

/**
 * v3: Final handoff. Sets the failure state, emits the [CompactionHandedOffToTruncation]
 * event, and returns [CompactionResult.HandedOffToTruncation]. The harness continues;
 * the kill switch is NOT tripped (kill switch is an independent cost-control system).
 */
internal fun PumpStation.handOffToTruncation(): CompactionResult.HandedOffToTruncation
{
    val before = estimateTokensForCompaction(turnHistory.history)
    taskState.lastError = PumpStationError.CompactionInflated
    // Truncate oldest 50% of turn history as the emergency cut. The lorebook holds
    // the canonical facts per the user's design intent; this is just a memory shape fix.
    if (turnHistory.history.isNotEmpty())
    {
        val dropCount = turnHistory.history.size / 2
        repeat(dropCount) { turnHistory.history.removeAt(0) }
    }
    val after = estimateTokensForCompaction(turnHistory.history)
    emitEventInternal(CompactionHandedOffToTruncation(
        runId = taskState.runId,
        turnIndex = taskState.turnIndex,
        contextWindowBefore = before,
        contextWindowAfter = after
    ))
    return CompactionResult.HandedOffToTruncation(before, after)
}

/**
 * Whether a pre-memory hook is bound on this station.
 *
 * The evaluation event is only published when a hook is bound, so an unbound station produces no
 * extra event traffic.
 */
internal val PumpStation.hasPreMemoryHook: Boolean get() = preMemoryFunctionInternal != null

/**
 * Run the developer's pre-memory hook over a proposed write.
 *
 * Returns the write to apply, or null when the write was rejected. A rejection publishes a
 * [MemoryWriteEvaluated] event with `approved = false` before returning null.
 *
 * A *null hook* means no hook is bound and approves the proposal unchanged, without publishing an
 * event. A hook that *returns null* rejects the write. These two cases must not be collapsed —
 * `hook?.invoke(proposal, this) ?: proposal` would silently approve a rejection, so the branch is
 * explicit.
 *
 * Fail-closed: if the hook throws, the write is rejected and the exception is reported on the
 * emitted event rather than escaping into the background coroutine, where [launchAsyncJob] would
 * not catch it.
 *
 * @param proposal The write the memory agent wants to land.
 * @return The approved write, or null when the write was rejected.
 */
internal suspend fun PumpStation.evaluateMemoryWrite(proposal: MemoryWriteProposal): MemoryWriteProposal?
{
    val hook = preMemoryFunctionInternal ?: return proposal
    return try
    {
        val approved = hook(proposal, this)
        if (approved == null)
        {
            emitMemoryWriteEvaluated(proposal, approved = false, reason = "rejected by hook")
        }
        approved
    }
    catch (e: Exception)
    {
        emitMemoryWriteEvaluated(proposal, approved = false, reason = "hook exception: ${e.message}")
        null
    }
}

/**
 * Publish a [MemoryWriteEvaluated] event describing the outcome of a proposed memory write.
 *
 * @param proposal The proposal the developer hook evaluated.
 * @param approved True when the write was allowed to land.
 * @param reason Why the write was rejected, when it was.
 */
internal fun PumpStation.emitMemoryWriteEvaluated(
    proposal: MemoryWriteProposal,
    approved: Boolean,
    reason: String = ""
)
{
    val kind = when (proposal)
    {
        is MemoryWriteProposal.Lorebook -> MemoryWriteKind.LOREBOOK
        is MemoryWriteProposal.Summary -> MemoryWriteKind.SUMMARY
    }
    val updateCount = (proposal as? MemoryWriteProposal.Lorebook)?.updates?.size ?: 0
    val deletionCount = (proposal as? MemoryWriteProposal.Lorebook)?.deletions?.size ?: 0
    val summaryLength = (proposal as? MemoryWriteProposal.Summary)?.text?.length ?: 0
    emitEventInternal(
        MemoryWriteEvaluated(
            runId = taskState.runId,
            turnIndex = taskState.turnIndex,
            kind = kind,
            approved = approved,
            updateCount = updateCount,
            deletionCount = deletionCount,
            summaryLength = summaryLength,
            reason = reason
        )
    )
}

/**
 * Background lorebook update. Locks on [lorebookMutex] so concurrent turns
 * queue their updates in chronological order. v3: tries to parse the agent's
 * response as the typed [LorebookAgentOutput] envelope first; falls back to the
 * legacy free-form JSON path if the typed parse fails. Discards outputs whose
 * [LorebookAgentOutput.compactedThroughTurn] is `<= lorebookCursor.lastUpdatedTurnIndex`
 * (the work has been subsumed by a later update).
 *
 * The legacy free-form JSON contract is preserved (see [applyLorebookUpdates]).
 *
 * Both paths present the proposed write to the developer's pre-memory hook before it lands; see
 * [evaluateMemoryWrite].
 */
internal suspend fun PumpStation.updateLorebook()
{
    if (lorebookAgentInternal == null) return
    lorebookMutex.withLock {
        val input = buildLorebookAgentInput()
        val response = lorebookAgentInternal!!.executeLocal(MultimodalContent(text = serialize(input, false)))

        val flags = checkMultimodalFlags(response, "Lorebook")
        if (flags.shouldHalt)
        {
            taskState.lastError = PumpStationError.P2PRequestInvalid
            taskState.latestContent = response
            return
        }
        if (flags.shouldPass) return

        // Try the typed envelope first.
        val typed = extractJson<LorebookAgentOutput>(response.text)
        if (typed != null)
        {
            // Staleness pre-check stays AHEAD of the hook: a superseded output is a no-op,
            // not a write the developer needs to adjudicate.
            if (typed.compactedThroughTurn <= lorebookCursorInternal.lastUpdatedTurnIndex) return

            val proposal = MemoryWriteProposal.Lorebook(
                runId = taskState.runId,
                turnIndex = taskState.turnIndex,
                updates = typed.updates,
                deletions = typed.deletions,
                compactedThroughTurn = typed.compactedThroughTurn,
                legacy = false
            )
            val approved = evaluateMemoryWrite(proposal)
            if (approved == null) return
            if (approved !is MemoryWriteProposal.Lorebook)
            {
                emitMemoryWriteEvaluated(proposal, approved = false, reason = "proposal type mismatch")
                return
            }
            if (hasPreMemoryHook) emitMemoryWriteEvaluated(approved, approved = true)
            applyTypedLorebookUpdates(approved.toLorebookAgentOutput())
        }
        else
        {
            // Fall back to the legacy free-form JSON path.
            val legacyUpdates = parseLegacyLorebookUpdates(response) ?: return
            val proposal = MemoryWriteProposal.Lorebook(
                runId = taskState.runId,
                turnIndex = taskState.turnIndex,
                updates = legacyUpdates,
                deletions = emptyList(),
                compactedThroughTurn = lorebookCursorInternal.lastUpdatedTurnIndex + 1,
                legacy = true
            )
            val approved = evaluateMemoryWrite(proposal)
            if (approved == null) return
            if (approved !is MemoryWriteProposal.Lorebook)
            {
                emitMemoryWriteEvaluated(proposal, approved = false, reason = "proposal type mismatch")
                return
            }
            if (hasPreMemoryHook) emitMemoryWriteEvaluated(approved, approved = true)
            applyLorebookEntries(approved.updates, approved.deletions)
        }
    }
}

/**
 * Build the [LorebookAgentInput] the lorebook agent sees. Slices
 * `turnHistory.history` by the cursor so the agent only gets the fresh turns.
 * The pre-prune step is applied first, so blank turns, stash placeholders, etc.
 * are not passed through.
 */
internal suspend fun PumpStation.buildLorebookAgentInput(): LorebookAgentInput
{
    val cursor = lorebookCursorInternal
    val freshTurns = prePruneForCompaction(turnHistory.history.toList())
    return LorebookAgentInput(
        turnsSinceLastUpdate = freshTurns,
        lastLorebookUpdateTurnIndex = cursor.lastUpdatedTurnIndex,
        currentLorebook = contextWindow.loreBookKeys.values.toList(),
        taskContext = LorebookTaskContext(
            task = entryUserPrompt,
            persona = personality,
            systemTask = systemTask,
            userGuidelines = userGuidelines
        ),
        harnessGeneration = compactionCursorInternal.generation
    )
}

/**
 * Construct a fresh [LoreBook] from a [LorebookUpdate]. Helper kept as a top-level
 * function (not an extension on [LoreBook]) because [LoreBook] is a `data class` whose
 * primary constructor parameter is marked `@Transient`, and Kotlin's parser can
 * confuse an `LoreBook().also { ... }` chain with an unresolved expression. Centralizing
 * construction here keeps the apply path short and unambiguous.
 */
internal fun newLoreBookFromUpdate(update: LorebookUpdate): LoreBook
{
    val fresh = LoreBook(false)
    fresh.key = update.key
    fresh.value = update.value
    fresh.weight = update.weight
    fresh.linkedKeys.addAll(update.linkedKeys)
    fresh.aliasKeys.addAll(update.aliasKeys)
    fresh.requiredKeys.addAll(update.requiredKeys)
    return fresh
}

/**
 * Apply a [LorebookAgentOutput] from the typed envelope. Discards outputs whose
 * [LorebookAgentOutput.compactedThroughTurn] is not strictly greater than the
 * current cursor (work has been subsumed). Applies deletions before updates so
 * an update + delete on the same key resolves to "no entry". Advances the
 * [lorebookCursor] on success.
 */
internal fun PumpStation.applyTypedLorebookUpdates(output: LorebookAgentOutput)
{
    val cursor = lorebookCursorInternal
    if (output.compactedThroughTurn <= cursor.lastUpdatedTurnIndex)
    {
        return
    }

    applyLorebookEntries(output.updates, output.deletions)

    lorebookCursorWrite = cursor.copy(
        lastUpdatedTurnIndex = output.compactedThroughTurn,
        lastUpdateTimestamp = System.currentTimeMillis(),
        lastUpdateGeneration = compactionCursorInternal.generation
    )
}

/**
 * Parse the legacy free-form lorebook payload into typed updates.
 *
 * The legacy contract is a [LoreBook] object or an array of them. Legacy entries are always
 * merged, which is what the legacy applier has always done.
 *
 * @param response The raw lorebook agent response.
 * @return The parsed updates, or null when the payload did not parse.
 */
internal fun parseLegacyLorebookUpdates(response: MultimodalContent): List<LorebookUpdate>?
{
    val entries = extractJson<List<LoreBook>>(response.text)
        ?: extractJson<LoreBook>(response.text)?.let { listOf(it) }
        ?: return null
    return entries
        .filter { it.key.isNotEmpty() }
        .map { entry ->
            LorebookUpdate(
                key = entry.key,
                value = entry.value,
                weight = entry.weight,
                linkedKeys = entry.linkedKeys.toList(),
                aliasKeys = entry.aliasKeys.toList(),
                requiredKeys = entry.requiredKeys.toList(),
                operation = LorebookOperation.Merge
            )
        }
}

/**
 * Parse the lorebook agent's response and apply each update to
 * [ContextWindow.loreBookKeys]. The agent is expected to return either a
 * single [LoreBook] JSON object or a JSON array of [LoreBook] entries.
 * Silently no-ops on parse failure.
 *
 * This is the direct legacy-path applier. The harness itself routes the legacy path through the
 * developer's pre-memory hook first; see [updateLorebook].
 *
 * @param response The raw lorebook agent response.
 */
internal fun PumpStation.applyLorebookUpdates(response: MultimodalContent)
{
    val updates = parseLegacyLorebookUpdates(response) ?: return
    applyLorebookEntries(updates)
}

/**
 * Apply lorebook updates and deletions to the context window's lorebook map.
 *
 * Honors [LorebookOperation.Merge] and [LorebookOperation.Replace]. Does NOT touch the lorebook
 * cursor — only the typed path advances it.
 *
 * @param updates Entries to merge into or replace within the lorebook map.
 * @param deletions Lorebook keys to remove before applying [updates].
 */
internal fun PumpStation.applyLorebookEntries(
    updates: List<LorebookUpdate>,
    deletions: List<String> = emptyList()
)
{
    val map = contextWindow.loreBookKeys

    // Deletions first.
    for (key in deletions)
    {
        if (key.isNotEmpty()) map.remove(key)
    }

    // Then updates.
    for (update in updates)
    {
        if (update.key.isEmpty()) continue
        val existing = map[update.key]
        if (existing == null)
        {
            val fresh = newLoreBookFromUpdate(update)
            map[update.key] = fresh
        }
        else
        {
            when (update.operation)
            {
                LorebookOperation.Merge ->
                {
                    val incoming = newLoreBookFromUpdate(update)
                    existing.combineValue(incoming)
                }
                LorebookOperation.Replace ->
                {
                    existing.value = update.value
                    existing.weight = update.weight
                    existing.linkedKeys.clear()
                    existing.linkedKeys.addAll(update.linkedKeys)
                    existing.aliasKeys.clear()
                    existing.aliasKeys.addAll(update.aliasKeys)
                    existing.requiredKeys.clear()
                    existing.requiredKeys.addAll(update.requiredKeys)
                }
            }
        }
    }
}

/**
 * Background summary update. Locks on [summaryMutex] so concurrent turns
 * queue their updates in chronological order.
 */
internal suspend fun PumpStation.updateSummary()
{
    if (summaryAgentInternal == null) return
    summaryMutex.withLock {
        val content = taskState.latestContent ?: MultimodalContent()
        val summaryResult = summaryAgentInternal!!.executeLocal(content)

        // Flag check: the summary agent can signal halt/pass via flags.
        // If the agent's response is marked terminate, we surface that
        // through lastError and skip the summary update.
        val flags = checkMultimodalFlags(summaryResult, "Summary")
        if (flags.shouldHalt)
{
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
        if (approved !is MemoryWriteProposal.Summary)
        {
            emitMemoryWriteEvaluated(proposal, approved = false, reason = "proposal type mismatch")
            return
        }
        if (hasPreMemoryHook) emitMemoryWriteEvaluated(approved, approved = true)
        turnSummary = approved.text
    }
}

/**
 * Build the structured JSON context for the health agent. Serializes a
 * [HealthContext] snapshot of the current harness state.
 */
internal fun PumpStation.buildHealthContextData(
    triggerReason: String? = null,
    detectedLoop: PathLoopSignal? = null
): HealthContext
{
    return HealthContext(
        runId = taskState.runId,
        turnIndex = taskState.turnIndex,
        harnessStatus = taskState.status,
        lastError = taskState.lastError?.name,
        consecutivePathCount = consecutivePathCountInternal,
        lastSelectedPathName = lastSelectedPathNameInternal,
        pathCallCounts = pathCallCounts.toMap(),
        visiblePathNames = getVisiblePathNames(),
        reservePathNames = getReservePathNames(),
        contextFillPercent = contextFillRatio(),
        turnHistorySummary = turnHistory.history.takeLast(5).mapNotNull { it.content.text },
        recentErrors = snapshotRecentErrorSummaries(),
        recentOutcomeDigest = snapshotRecentOutcomeDigests(),
        triggerReason = triggerReason,
        detectedLoop = detectedLoop
    )
}

/**
 * Build the structured JSON context for the health agent. Serializes a
 * [HealthContext] snapshot of the current harness state.
 */
internal fun PumpStation.buildHealthContext(triggerReason: String? = null): MultimodalContent
{
    val json = serialize(buildHealthContextData(triggerReason), false)
    return MultimodalContent(text = json)
}

/**
 * Parse a [HealthReport] from a health agent's output. Falls back to a default
 * (Unknown status) report if the JSON cannot be deserialized.
 */
internal fun PumpStation.parseHealthReport(content: MultimodalContent): HealthReport
{
    val stripped = stripHealthMarkdownFences(content.text)
    val candidates = try
    {
        com.TTT.Util.extractAllJsonObjects(stripped)
            .filterIsInstance<kotlinx.serialization.json.JsonObject>()
    }

    catch(_: Exception)
    {
        emptyList()
    }

    val targetObj = candidates.lastOrNull { obj -> obj.containsKey("status") }
        ?: candidates.lastOrNull { obj ->
            obj.containsKey("warnings") ||
                obj.containsKey("suggestions") ||
                obj.containsKey("metrics") ||
                obj.containsKey("terminateHarness") ||
                obj.containsKey("suggestedNextPath")
        }
        ?: tryParseHealthObjectFallback(stripped)

    if(targetObj != null)
    {
        return parseHealthReportObject(targetObj)
    }

    val preview = content.text.replace(Regex("\\s+"), " ").take(240)
    org.slf4j.LoggerFactory.getLogger(PumpStation::class.java)
        .warn("Unable to parse HealthReport JSON from health agent output (preview='{}'); defaulting to Unknown", preview)
    return HealthReport(status = HealthStatus.Unknown)
}

private val HEALTH_LENIENT_JSON = kotlinx.serialization.json.Json {
    ignoreUnknownKeys = true
    isLenient = true
    allowTrailingComma = true
    allowComments = true
}

private val HEALTH_KNOWN_KEYS = setOf(
    "status",
    "warnings",
    "suggestions",
    "metrics",
    "suggestedNextPath",
    "terminateHarness"
)

private fun tryParseHealthObjectFallback(stripped: String): kotlinx.serialization.json.JsonObject?
{
    val jsonStart = stripped.indexOf('{')
    val jsonEnd = stripped.lastIndexOf('}')
    if(jsonStart < 0 || jsonEnd <= jsonStart)
    {
        return null
    }

    val candidate = normalizeHealthStatusCase(stripped.substring(jsonStart, jsonEnd + 1))
    return try
    {
        val parsed = HEALTH_LENIENT_JSON.parseToJsonElement(candidate) as? kotlinx.serialization.json.JsonObject
        parsed?.takeIf { obj -> obj.keys.any { key -> key in HEALTH_KNOWN_KEYS } }
    }

    catch(_: Exception)
    {
        null
    }
}

private fun parseHealthReportObject(obj: kotlinx.serialization.json.JsonObject): HealthReport
{
    val rawStatus = (obj["status"] as? kotlinx.serialization.json.JsonPrimitive)
        ?.takeIf { it.isString }
        ?.content
        ?.trim()
        ?.lowercase()
    val status = when(rawStatus)
    {
        "healthy" -> HealthStatus.Healthy
        "degraded" -> HealthStatus.Degraded
        "critical", "unhealthy" -> HealthStatus.Critical
        "unknown" -> HealthStatus.Unknown
        else -> HealthStatus.Unknown
    }

    val warnings = (obj["warnings"] as? kotlinx.serialization.json.JsonArray)
        ?.mapNotNull { el ->
            (el as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() }
        }
        .orEmpty()

    val suggestions = (obj["suggestions"] as? kotlinx.serialization.json.JsonArray)
        ?.mapNotNull { el ->
            (el as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() }
        }
        .orEmpty()

    val metrics = buildMap<String, Double> {
        val rawMetrics = obj["metrics"] as? kotlinx.serialization.json.JsonObject ?: return@buildMap
        for((key, value) in rawMetrics)
        {
            val primitive = value as? kotlinx.serialization.json.JsonPrimitive ?: continue
            val numeric = primitive.content.toDoubleOrNull()
            if(numeric != null && !primitive.isString && numeric.isFinite())
            {
                put(key, numeric)
            }

            else if(primitive.isString)
            {
                val parsed = primitive.content.toDoubleOrNull()
                if(parsed != null && parsed.isFinite())
                {
                    put(key, parsed)
                }
            }
        }
    }

    val suggestedNextPath = (obj["suggestedNextPath"] as? kotlinx.serialization.json.JsonPrimitive)
        ?.takeIf { it.isString }
        ?.content
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

    val terminateHarness = (obj["terminateHarness"] as? kotlinx.serialization.json.JsonPrimitive)
        ?.let { primitive ->
            when
            {
                primitive.content.equals("true", ignoreCase = true) -> true
                primitive.content.equals("false", ignoreCase = true) -> false
                else -> false
            }
        }
        ?: false

    return HealthReport(
        status = status,
        warnings = warnings,
        suggestions = suggestions,
        metrics = metrics,
        suggestedNextPath = suggestedNextPath,
        terminateHarness = terminateHarness
    )
}

private fun stripHealthMarkdownFences(raw: String): String
{
    val trimmed = raw.trim()
    if(!trimmed.startsWith("```")) return trimmed
    val firstNewline = trimmed.indexOf('\n')
    if(firstNewline < 0) return trimmed
    val withoutOpening = trimmed.substring(firstNewline + 1)
    val closingFence = withoutOpening.lastIndexOf("```")
    return if(closingFence >= 0) withoutOpening.substring(0, closingFence).trim() else withoutOpening.trim()
}

private fun normalizeHealthStatusCase(jsonText: String): String =
    jsonText.replace(Regex(""""status"\s*:\s*"([a-zA-Z]+)"""" )) { match ->
        val mapped = when(match.groupValues[1].lowercase())
        {
            "healthy" -> "Healthy"
            "degraded" -> "Degraded"
            "critical", "unhealthy" -> "Critical"
            "unknown" -> "Unknown"
            else -> match.groupValues[1]
        }
        """"status": "$mapped""""
    }

//=========================================Group J: Foreground/Background Agents====================================

/**
 * Run foreground (Blocking) harness agents at the configured interval.
 * Each agent runs synchronously; the harness awaits its result.
 */
internal suspend fun PumpStation.runForegroundAgentsPhase()
{
    // A forced run bypasses the turn-interval gate.
    val forced = consumeForce(PumpStationForceTarget.ForegroundAgents)
    val intervalHit = foregroundTurnIntervalInternal > 0 &&
                      taskState.turnIndex % foregroundTurnIntervalInternal == 0
    if (!forced && !intervalHit) return

    val blockingSlotCount = additionalHarnessAgentSlotsInternal.count { it.concurrency == PumpStationConcurrencyMode.Blocking && it.enabled }
    if (blockingSlotCount == 0)
    {
        if (forced) emitForceSkipped(PumpStationForceTarget.ForegroundAgents, PumpStationPhase.ForegroundAgents, "no blocking harness agent slots registered")
        return
    }
    if (forced) emitForceApplied(PumpStationForceTarget.ForegroundAgents, PumpStationPhase.ForegroundAgents, "foreground-agents")

    for (slot in additionalHarnessAgentSlotsInternal)
{
        if (slot.concurrency != PumpStationConcurrencyMode.Blocking) continue
        if (!slot.enabled) continue
        val agent = slot.builderFunction?.invoke(this) ?: slot.agent ?: continue
        agent.setParentInterface(this)
        agent.P2PInit()
        val result = agent.executeLocal(buildTurnContent())
        taskState.latestContent = result
        val fgUsage = agentTokenUsage(agent)
        emitEventInternal(ForegroundAgentCompleted(
            runId = taskState.runId,
            turnIndex = taskState.turnIndex,
            agentName = agent::class.simpleName ?: "Unknown",
            result = result,
            inputTokens = fgUsage?.first,
            outputTokens = fgUsage?.second?.first,
            totalTokens = fgUsage?.second?.second
        ))
    }
}

/**
 * Queue background (Async) harness agents. They run as coroutines; the harness
 * continues to the next phase.
 *
 * Async work is launched on the station-scoped [asyncScope] (not [GlobalScope])
 * so [cancelAsyncJobs] can guarantee no async coroutine outlives
 * [executeLocal]. Each launched coroutine respects the per-slot
 * [HarnessAgentSlot.appendsToTurnHistory] opt-in: when true, the result is
 * captured into a [PendingTurnEntry] and merged into [turnHistory] by the
 * foreground drain. When false (the default), the result is discarded, which
 * preserves the historical fire-and-forget semantics.
 */
/**
 * Extracts caller [kotlin.coroutines.CoroutineContext] elements that should propagate onto detached
 * station coroutines without replacing the target scope's [Job] or [kotlin.coroutines.ContinuationInterceptor].
 *
 * @param callerContext The coroutine context active at the suspending launch site.
 * @return A [kotlin.coroutines.CoroutineContext] retaining non-Job, non-dispatcher elements.
 */
private fun capturedCallerCoroutineContext(
    callerContext: kotlin.coroutines.CoroutineContext
): kotlin.coroutines.CoroutineContext =
    callerContext.minusKey(Job).minusKey(kotlin.coroutines.ContinuationInterceptor)


/**
 * Launch an async memory-update job (lorebook or summary) on the station-scoped
 * [asyncScope] so [cancelAsyncJobs] can guarantee no async coroutine outlives
 * [executeLocal]. When the station is configured with
 * [PumpStation.setAsyncJobsScopedToStation] = false, falls back to
 * [GlobalScope] (the pre-substrate behavior).
 */
private suspend fun PumpStation.launchAsyncJob(block: suspend () -> Unit): kotlinx.coroutines.Job
{
    val launchOn: kotlinx.coroutines.CoroutineScope =
        if (asyncJobsScopedToStationInternal) asyncScope
        else kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.GlobalScope.coroutineContext)
    val accessScope = ContextAccess.currentScope()
    val inheritedContext = capturedCallerCoroutineContext(kotlin.coroutines.coroutineContext)
    return launchOn.launch(inheritedContext) { withCapturedContextAccessScope(accessScope, block) }
}

/**
 * Reinstall authority captured before a detached station job was launched.
 *
 * @param scope Authority captured at launch time, or `null` in legacy mode.
 * @param block Detached job to execute.
 * @return The value returned by [block].
 */
private suspend fun <T> withCapturedContextAccessScope(
    scope: ContextAccessScope?,
    block: suspend () -> T
): T
{
    return if(scope == null) block() else ContextAccess.withCoroutineScope(scope, block)
}

internal suspend fun PumpStation.runBackgroundAgentsPhase()
{
    // A forced run bypasses the turn-interval gate.
    val forced = consumeForce(PumpStationForceTarget.BackgroundAgents)
    val intervalHit = backgroundTurnIntervalInternal > 0 &&
                      taskState.turnIndex % backgroundTurnIntervalInternal == 0
    if (!forced && !intervalHit) return

    val asyncSlotCount = additionalHarnessAgentSlotsInternal.count { it.concurrency == PumpStationConcurrencyMode.Async && it.enabled }
    if (asyncSlotCount == 0)
    {
        if (forced) emitForceSkipped(PumpStationForceTarget.BackgroundAgents, PumpStationPhase.BackgroundAgents, "no async harness agent slots registered")
        return
    }
    if (forced) emitForceApplied(PumpStationForceTarget.BackgroundAgents, PumpStationPhase.BackgroundAgents, "background-agents")

    val launchedJobs = mutableListOf<Job>()
    val semaphore = kotlinx.coroutines.sync.Semaphore(
        permits = maxConcurrentBackgroundAgentsInternal.coerceAtLeast(1)
    )
    val dispatcher = asyncScope
    val accessScope = ContextAccess.currentScope()
    val inheritedContext = capturedCallerCoroutineContext(kotlin.coroutines.coroutineContext)

    for (slot in additionalHarnessAgentSlotsInternal)
{
        if (slot.concurrency != PumpStationConcurrencyMode.Async) continue
        if (!slot.enabled) continue
        val appends = slot.appendsToTurnHistory || asyncAgentsAppendToTurnHistoryInternal
        val seq = if (appends) asyncSeqCounterInternal.incrementAndGet() else -1L
        val turnIndexSnapshot = taskState.turnIndex
        val agentNameHint = slot.agent?.let { it::class.simpleName } ?: "HarnessAgent"

        val launchOn: kotlinx.coroutines.CoroutineScope =
            if (asyncJobsScopedToStationInternal) dispatcher
            else kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.GlobalScope.coroutineContext)

        val slotJob = backgroundMutex.withLock {
            val launched = launchOn.launch(inheritedContext) {
                try
                {
                    withCapturedContextAccessScope(accessScope)
                    {
                        val agent = slot.builderFunction?.invoke(this@runBackgroundAgentsPhase) ?: slot.agent
                        if (agent != null)
                        {
                            agent.setParentInterface(this@runBackgroundAgentsPhase)
                            agent.P2PInit()
                            semaphore.withPermit {
                                val result = agent.executeLocal(this@runBackgroundAgentsPhase.buildTurnContent())
                                if (appends)
                                {
                                    currentCoroutineContext().ensureActive()
                                    val entry = PendingTurnEntry(
                                        seq = seq,
                                        turnIndex = turnIndexSnapshot,
                                        pathName = null,
                                        agentName = agentNameHint,
                                        source = "asyncHarnessAgent",
                                        result = result,
                                        inputTokens = null,
                                        outputTokens = null,
                                        totalTokens = null,
                                        passPipeline = result.passPipeline,
                                        terminatePipeline = result.terminatePipeline
                                    )
                                    pendingAsyncResultsInternal.trySend(entry)
                                }
                            }
                        }
                    }
                }
                catch (e: kotlinx.coroutines.CancellationException)
                {
                    // Honour cancellation: do not enqueue a partial result.
                    throw e
                }
                catch (e: Exception)
                {
                    if(e is ContextAccessDeniedException)
                    {
                        throw e
                    }
                    // Isolate failures
                }
            }
            backgroundJobs += launched
            launched
        }
        launchedJobs += slotJob
    }

    // A forced async slot is awaited (bounded by the same background-work budget the
    // finalization phase uses to drain background jobs) so the forced run is
    // deterministic: finalization cancels the station-scoped async scope, and a slot
    // job that has not been dispatched yet would never reach its agent.
    if (forced) awaitForcedJobs(launchedJobs)
}

/**
 * Await the background jobs of a forced subsystem, bounded by the station's
 * memory-update timeout.
 *
 * A non-positive timeout would make [withTimeoutOrNull] skip the block outright,
 * which would drop the forced subsystem on the floor - the exact silent no-op a
 * force must never be. A non-positive value therefore falls back to the default
 * budget instead of skipping the wait.
 *
 * @param jobs The jobs to await. Empty input returns immediately.
 */
private suspend fun PumpStation.awaitForcedJobs(jobs: List<Job>)
{
    if (jobs.isEmpty()) return
    val budgetMs = memoryUpdateTimeoutMsInternal.takeIf { it > 0 } ?: DEFAULT_FORCED_AWAIT_TIMEOUT_MS
    withTimeoutOrNull(budgetMs) {
        jobs.forEach { it.join() }
    }
}

//=========================================Group K: Context Blowout Detection========================================

private val stashIdCounter = java.util.concurrent.atomic.AtomicInteger(0)
internal fun PumpStation.generateStashId(): String =
    "stash-${System.currentTimeMillis()}-${stashIdCounter.incrementAndGet()}"

/**
 * Store a full output outside conversation context and create its compact reference.
 * The placeholder preserves path identity and pipeline control flags for downstream consumers.
 */
internal fun PumpStation.stashOutputForContext(
    content: MultimodalContent,
    sourcePath: String?,
    createdTurn: Int
): MultimodalContent
{
    val stashId = generateStashId()
    val stashedContent = content.deepCopy()
    stashInternal[stashId] = ConverseData(role = ConverseRole.assistant, content = stashedContent)
    stashManifestInternal.add(StashEntry(
        id = stashId,
        sourcePath = sourcePath,
        createdTurn = createdTurn,
        reason = StashReason.TokenOverflow,
        tokenEstimate = content.approximateContextSize().coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
        byteSize = content.approximateContextSize(),
        preview = content.text.take(200)
    ))
    emitEventInternal(StashCreated(
        runId = taskState.runId,
        turnIndex = createdTurn,
        stashId = stashId,
        sourcePath = sourcePath,
        reason = StashReason.TokenOverflow,
        tokenEstimate = content.approximateContextSize().coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    ))
    val placeholder = MultimodalContent(
        text = "[Stashed: $stashId — content was ${content.toString().length} chars due to context blowout. See stash manifest.]"
    )
    sourcePath?.let { placeholder.metadata["pathName"] = it }
    placeholder.metadata["turnIndex"] = createdTurn
    content.metadata["asyncPathSeq"]?.let { placeholder.metadata["asyncPathSeq"] = it }
    placeholder.metadata["stashId"] = stashId
    placeholder.passPipeline = content.passPipeline
    placeholder.terminatePipeline = content.terminatePipeline
    if (taskState.lastPathResult === content)
    {
        taskState.lastPathResult = placeholder
    }
    return placeholder
}

internal const val MIN_BLOWOUT_STASH_BYTES: Long = 2_048L

/**
 * Returns true when [MultimodalContent] is large enough that stashing it meaningfully
 * relieves context pressure and it has not already been replaced by a stash placeholder.
 *
 * @param minBytes Minimum serialized size in bytes required before blowout stashing applies.
 * @return True if blowout stashing should replace this content with a placeholder.
 */
internal fun MultimodalContent.isEligibleForBlowoutStash(
    minBytes: Long = MIN_BLOWOUT_STASH_BYTES
): Boolean
{
    if(metadata.containsKey("stashId"))
    {
        return false
    }

    return approximateContextSize() > minBytes
}

/**
 * Stash an async path result when merging it would exceed the configured context threshold.
 */
internal fun PumpStation.stashAsyncPathOutputIfNeeded(
    content: MultimodalContent,
    sourcePath: String?,
    createdTurn: Int
): MultimodalContent
{
    val fillRatio = contextFillRatio()
    if (!failurePolicy.stashOversizedOutputs || fillRatio <= blowoutThresholdInternal || !content.isEligibleForBlowoutStash())
    {
        return content
    }

    emitEventInternal(ContextBlowoutDetected(
        runId = taskState.runId,
        turnIndex = createdTurn,
        fillRatio = fillRatio,
        threshold = blowoutThresholdInternal,
        afterPhase = PumpStationPhase.PathExecution
    ))
    return stashOutputForContext(content, sourcePath, createdTurn)
}

/**
 * Detect context blowout and handle it. Called at every phase boundary.
 * Returns true if blowout was detected and handled, false otherwise.
 */
internal suspend fun PumpStation.detectAndHandleContextBlowout(afterPhase: PumpStationPhase): Boolean
{
    val fillRatio = contextFillRatio()
    if (fillRatio <= blowoutThresholdInternal) return false

    // BLOWOUT DETECTED
    emitEventInternal(ContextBlowoutDetected(
        runId = taskState.runId,
        turnIndex = taskState.turnIndex,
        fillRatio = fillRatio,
        threshold = blowoutThresholdInternal,
        afterPhase = afterPhase
    ))
    val currentContent = taskState.latestContent ?: MultimodalContent()
    if (failurePolicy.stashOversizedOutputs && currentContent.isEligibleForBlowoutStash())
{
        val placeholder = stashOutputForContext(
            currentContent,
            sourcePath = taskState.selectedPathName,
            createdTurn = taskState.turnIndex
        )
        taskState.latestContent = placeholder

        if (afterPhase == PumpStationPhase.PathExecution)
        {
            taskState.lastPathResult = placeholder
            val pathName = taskState.selectedPathName
            if (pathName != null)
            {
                listOf(turnHistory, rawTurnHistory).forEach { history ->
                    val outputIndex = history.history.indexOfLast { entry ->
                        entry.role == ConverseRole.assistant &&
                            entry.content.metadata["pathName"] == pathName &&
                            entry.content.metadata["turnIndex"] == taskState.turnIndex
                    }
                    if (outputIndex >= 0)
                    {
                        val historyPlaceholder = MultimodalContent(text = placeholder.text)
                        historyPlaceholder.metadata.putAll(placeholder.metadata)
                        historyPlaceholder.passPipeline = placeholder.passPipeline
                        historyPlaceholder.terminatePipeline = placeholder.terminatePipeline
                        history.history[outputIndex].content = historyPlaceholder
                    }
                }
            }
        }
    }

    preCompactionFunctionInternal?.invoke(
        taskState.latestContent ?: MultimodalContent(),
        turnHistory.history.firstOrNull() ?: ConverseData(role = ConverseRole.system, content = MultimodalContent()),
        turnHistory,
        this
    )

    runCompactionPhase()

    onContextTruncatedInternal?.invoke(true, (1.0 - contextFillRatio()).toInt())

    return true
}

//=========================================Group L: Exit Flow with Goal Recursion====================================

/**
 * Run the exit flow. If judge said complete, optionally validate with goal agent.
 * On goal fail, append to history and continue. On goal pass or no goal, halt.
 */
internal suspend fun PumpStation.runExitFlow(turnSnapshot: PumpStationInterruptSnapshot): TurnResult
{
    if (!checkPauseGuards(PumpStationPausePhase.BeforeGoalValidation))
{
        return TurnResult.Halt(PumpStationExitReason.KillSwitchTripped)
    }
    // Phase boundary: BeforeGoalValidation — poll interrupt then drain steering
    // before the goal agent runs. The turnSnapshot is captured at the top of
    // runTurn; if the goal flow throws an interrupt, the catch in
    // runHarnessLoop will use it to rewind the turn.
    injectInterruptForPhase(PumpStationPausePhase.BeforeGoalValidation, turnSnapshot)
    injectSteeringForPhase(PumpStationPausePhase.BeforeGoalValidation)
    if (goalAgent == null)
{
        val exitContent = buildGoalContent(rawTurnHistory)
        return runPostGoalHook(exitContent)
    }

    val agent = goalAgentBuilderFunction?.invoke(this) ?: goalAgent!!
    agent.setParentInterface(this)
    agent.P2PInit()
    refreshPipelinesPrompts()

    emitEventInternal(GoalValidationStarted(
        runId = taskState.runId,
        turnIndex = taskState.turnIndex
    ))
    val goalContent = buildGoalContent()
    val result = agent.executeLocal(goalContent)
    val passed = !result.terminatePipeline
    emitEventInternal(GoalValidationCompleted(
        runId = taskState.runId,
        turnIndex = taskState.turnIndex,
        passed = passed,
        reason = if (!passed) result.text else null
    ))

    if (!passed)
{
        turnHistory.add(ConverseData(role = ConverseRole.assistant, content = result))
        taskState.goalFailCount++
        if (taskState.goalFailCount > maxGoalFailAttemptsInternal)
{
            return TurnResult.Halt(PumpStationExitReason.GoalValidationFailed)
        }
        return TurnResult.Continue
    }

    return runPostGoalHook(buildPrunedHistoryContent())
}

/**
 * Post-success hook fired from [runExitFlow] on every successful exit (broad coverage
 * including the no-goal-agent and passPipeline-routed paths). Runs [postGoalFunction]
 * synchronously if configured, then resolves and runs [postGoalAgent] /
 * [postGoalAgentBuilderFunction] if either is set. Emits [PostGoalCompleted] with
 * `passed=true, transformedContent=false` when neither is configured so observers
 * still correlate every `runExitFlow` invocation.
 *
 * Mirrors the goal agent's content authority (transformation + terminatePipeline
 * signal) but NOT its control-flow authority — a non-passing post-goal agent halts
 * with [PumpStationExitReason.JudgeComplete] instead of returning `Continue`, to
 * prevent infinite re-loop if a post-goal agent always fails. Loop-back on success
 * exit is the harness's call, not the hook's.
 */
internal suspend fun PumpStation.runPostGoalHook(inputContent: MultimodalContent): TurnResult
{
    val transformed = postGoalFunction?.invoke(inputContent, this)
    val contentForAgent = transformed ?: inputContent
    val transformedContentFlag = transformed != null && transformed !== inputContent

    val resolvedAgent: P2PInterface? = postGoalAgentBuilderFunction?.invoke(this) ?: postGoalAgent

    if (resolvedAgent == null)
{
        emitEventInternal(PostGoalCompleted(
            runId = taskState.runId,
            turnIndex = taskState.turnIndex,
            passed = true,
            reason = null,
            transformedContent = transformedContentFlag
        ))
        taskState.latestContent = contentForAgent
        return TurnResult.Halt(PumpStationExitReason.JudgeComplete)
    }

    resolvedAgent.setParentInterface(this)
    resolvedAgent.P2PInit()
    val result = resolvedAgent.executeLocal(contentForAgent)
    val passed = !result.terminatePipeline

    emitEventInternal(PostGoalCompleted(
        runId = taskState.runId,
        turnIndex = taskState.turnIndex,
        passed = passed,
        reason = if (!passed) result.text else null,
        transformedContent = transformedContentFlag
    ))

    taskState.latestContent = result

    return TurnResult.Halt(PumpStationExitReason.JudgeComplete)
}

//=========================================Group M: Main Loop Wiring================================================
// The keystone methods that wire all phase helpers into a single harness loop.
// runPreInitPhase runs once at the start, runHarnessLoop drives the turn loop,
// runTurn runs a single iteration, and runFinalizationPhase emits
// completion/failure before returning the final content.

//=========================================Pre-Init Phase===========================================================

/**
 * Pre-initialization phase. Runs once at the start of executeLocal. Sets the
 * initial taskState, refreshes agent instances and prompts, runs the optional
 * preInitAgent and preInitFunction, emits HarnessStarted, and advances the
 * phase to Judge so the first runTurn iteration starts cleanly.
 */
internal suspend fun PumpStation.runPreInitPhase(content: MultimodalContent)
{
    val isReentry = taskState.status == PumpStationStatus.Completed ||
        taskState.status == PumpStationStatus.Failed ||
        !isAsyncScopeActive()

    if(isReentry)
    {
        reopenForNextRequest()
        taskState.turnIndex = 0
        taskState.goalFailCount = 0
        taskState.selectedPathName = null
        taskState.lastPathResult = null
        taskState.lastError = null
        taskState.exitReason = null
        taskState.requestJudgeNextTurn = false
        taskState.currentPathName = null
        consecutiveDispatchFailureCount = 0
        resetHealthTelemetry()
        turnHistory.add(ConverseRole.user, content)
        rawTurnHistory.add(ConverseRole.user, content)
    }

    else if(turnHistory.history.isEmpty() && (content.text.isNotBlank() || content.binaryContent.isNotEmpty()))
    {
        // Anchor the initial request in turnHistory so follow-up reentries preserve index 0 for KV caching.
        turnHistory.add(ConverseRole.user, content)
        if(rawTurnHistory.history.isEmpty())
        {
            rawTurnHistory.add(ConverseRole.user, content)
        }
    }

    if(taskState.originalInput == null || !isReentry)
    {
        taskState.originalInput = content
    }

    taskState.latestContent = content
    collectGatewayRequests(content)
    taskState.status = PumpStationStatus.Running
    taskState.phase = PumpStationPhase.PreInit

    // Initialize the global PipeTracer stream for this run when tracing is enabled. Doing
    // it here (after P2PInit has set taskState.runId) ensures the trace ID matches the
    // harness's runId and the visualization report can correlate by it.
    if(tracingEnabledInternal && taskState.runId.isNotBlank())
    {
        com.TTT.Debug.PipeTracer.startTrace(taskState.runId)
    }

    refreshAgentInstances()
    refreshPipelinesPrompts()
    refreshSettingsPropagation()

    val initAgent = preInitAgentInternal
    if (initAgent != null)
{
        taskState.latestContent = initAgent.executeLocal(content)
    }
    val initFunction = preInitFunctionInternal
    if (initFunction != null)
{
        taskState.latestContent = initFunction.invoke(content, this)
    }

    emitEventInternal(HarnessStarted(
        runId = taskState.runId,
        turnIndex = 0,
        originalInput = content
    ))

    // No-exit-signal advisory: emit a HarnessWarning when the developer has configured
    // NONE of the four legitimate exit mechanisms documented in [WarningCode.NoExitSignalConfigured]:
    // (1) a judge agent, (2) [requestJudgeNextTurn] bound to a path with judgeRunMode = FlagTriggered,
    // (3) a path that returns [MultimodalContent.passPipeline] = true on success, and
    // (4) a path that returns [MultimodalContent.terminatePipeline] = true on failure.
    // Path (3) and (4) are inferred from the path having a custom executionFunction.
    val hasJudge = judgeAgent != null || judgeAgentBuilderFunction != null
    val isFlagTriggered = judgeRunModeInternal == PumpStationJudgeRunMode.FlagTriggered
    val hasPathExitSignal = pathList.values.any { it.hasExecutionFunction }
    val allowsLongRun = maxTurnsInternal <= 0 || maxTurnsInternal > 1
    if(!hasJudge && !isFlagTriggered && !hasPathExitSignal && allowsLongRun)
    {
        val capNote = if(maxTurnsInternal <= 0)
        {
            "Harness has unlimited turns (maxTurns <= 0) and will run indefinitely until a KillSwitch or external abort stops it."
        }
        else
        {
            "Harness will run until maxTurns and fail with MaxTurnsExceeded."
        }

        emitEventInternal(HarnessWarning(
            runId = taskState.runId,
            turnIndex = 0,
            code = WarningCode.NoExitSignalConfigured,
            message = "No exit signal configured. $capNote Configure one of: " +
                "(1) judge agent, " +
                "(2) requestJudgeNextTurn() bound to a path with judgeRunMode = FlagTriggered, " +
                "(3) passPipeline = true on a path result for success exit, " +
                "(4) terminatePipeline = true for failure exit.",
            mechanisms = listOf(
                ExitMechanism.JudgeAlways,
                ExitMechanism.JudgeFlagTriggered,
                ExitMechanism.PathPassPipeline,
                ExitMechanism.PathTerminatePipeline
            )
        ))
    }

    taskState.phase = PumpStationPhase.Judge
}

//=========================================Harness Loop============================================================

/**
 * Main harness loop. Runs turns until [maxTurns] is reached (when `maxTurns > 0`;
 * values `<= 0` disable the turn cap for unlimited turns), the task
 * is halted by the judge or exit flow, or the harness is suspended/killed.
 * Sets [PumpStationTaskState.lastError] and [PumpStationTaskState.exitReason]
 * when a positive max turns cap is hit so the finalization phase emits a failure event.
 */
/**
 * Drive the harness turn loop. Returns a [KillSwitchException] (re-thrown by the caller after
 * [runFinalizationPhase] has emitted the standard failure event) when the auto-enforcement
 * path trips the switch on token limits. Returns null for normal exit (max turns, halt signal,
 * or no trip).
 *
 * The catch sits at the loop boundary so the harness can transition cleanly: it sets
 * [PumpStationTaskState.lastError] and [PumpStationTaskState.exitReason] to the
 * [PumpStationError.KillSwitchTripped] / [PumpStationExitReason.KillSwitchTripped] pair
 * before breaking out of the loop. The exception itself is returned (not re-thrown) so that
 * [runFinalizationPhase] can still run and emit the [HarnessFailed] event for downstream
 * observers (the visualizer, the trace logger, etc.) before the caller sees the throw.
 */
internal suspend fun PumpStation.runHarnessLoop(): KillSwitchException?
{
    var tripException: KillSwitchException? = null
    while((maxTurnsInternal <= 0 || taskState.turnIndex < maxTurnsInternal) && taskState.status == PumpStationStatus.Running)
{
        if (!checkPauseGuards(PumpStationPausePhase.BeforeJudge)) break
        // Outer snapshot for the new turn. If an interrupt fires during
        // finalization or between turns, the catch handler below restores
        // this snapshot and re-enters the loop with the same turnIndex.
        val turnSnapshot = takeInterruptSnapshot()
        // Phase boundary: BeforeJudge — poll interrupt BEFORE runTurn is
        // entered. If an interrupt arrived between turns, this is the catch
        // point.
        try
        {
            injectInterruptForPhase(PumpStationPausePhase.BeforeJudge, turnSnapshot)
        }
        catch (e: PumpStationInterruptException)
        {
            // Catch here (before runTurn is entered). Rewind, inject, and
            // restart the while loop with the same turnIndex.
            restoreFromInterruptSnapshot(e.snapshot)
            turnHistory.add(ConverseData(role = ConverseRole.harness, content = e.content))
            continue
        }
        val result = try
        {
            runTurn()
        }
        catch (e: KillSwitchException)
        {
            taskState.lastError = PumpStationError.KillSwitchTripped
            taskState.exitReason = PumpStationExitReason.KillSwitchTripped
            tripException = e
            break
        }
        catch (e: PumpStationInterruptException)
        {
            // Inner catch: interrupt fired DURING runTurn. The inner
            // turnSnapshot (taken at the top of runTurn) is the rewind
            // target. turnIndex is NOT advanced; the loop re-enters the
            // same slot with the interrupt message in turnHistory.
            restoreFromInterruptSnapshot(e.snapshot)
            turnHistory.add(ConverseData(role = ConverseRole.harness, content = e.content))
            continue
        }
        if (result is TurnResult.Halt)
{
            taskState.exitReason = result.reason
            break
        }
        taskState.turnIndex++
    }
    if(maxTurnsInternal > 0 && taskState.turnIndex >= maxTurnsInternal && taskState.lastError == null)
    {
        taskState.lastError = PumpStationError.MaxTurnsExceeded
        taskState.exitReason = PumpStationExitReason.MaxTurnsHit
    }
    return tripException
}

//=========================================Single Turn=============================================================

/**
 * One iteration of the harness loop. Returns [TurnResult.Continue] to re-enter
 * the loop or [TurnResult.Halt] to exit. Runs health check, judge, dispatch,
 * path execution, foreground/background agents, memory update, and compaction
 * with context-blowout detection at each phase boundary.
 */
internal suspend fun PumpStation.runTurn(): TurnResult
{
    // Inner snapshot for the current turn. If an interrupt fires during this
    // turn, the catch handler in runHarnessLoop restores this snapshot and
    // re-enters runTurn from BeforeJudge without incrementing turnIndex.
    val turnSnapshot = takeInterruptSnapshot()
    refreshAgentInstances()
    refreshPipelinesPrompts()
    refreshSettingsPropagation()

    runHealthCheckPhase()
    detectAndHandleContextBlowout(PumpStationPhase.HealthCheck)
    if(pendingHealthTerminationInternal.compareAndSet(true, false))
    {
        return TurnResult.Halt(PumpStationExitReason.TerminateSignal)
    }

    // Phase boundary: BeforeJudge — poll interrupt (higher priority than
    // steering) then drain steering.
    injectInterruptForPhase(PumpStationPausePhase.BeforeJudge, turnSnapshot)
    injectSteeringForPhase(PumpStationPausePhase.BeforeJudge)
    val judgeVerdict = runJudgePhase()
    detectAndHandleContextBlowout(PumpStationPhase.Judge)
    // Phase boundary: AfterJudge.
    injectInterruptForPhase(PumpStationPausePhase.AfterJudge, turnSnapshot)
    injectSteeringForPhase(PumpStationPausePhase.AfterJudge)
    if (judgeVerdict.shouldHalt)
{
        return TurnResult.Halt(judgeVerdict.reason ?: PumpStationExitReason.TerminateSignal)
    }
    if (judgeVerdict.isComplete) return runExitFlow(turnSnapshot)

    // Phase boundary: BeforeDispatch.
    injectInterruptForPhase(PumpStationPausePhase.BeforeDispatch, turnSnapshot)
    injectSteeringForPhase(PumpStationPausePhase.BeforeDispatch)
    syncSuperPathVisibilityNotices()
    if (pathExecutionShapeInternal == PathExecutionShape.MultiPath)
    {
        val dispatched = runDispatchPhaseMulti()
        if (!dispatched)
        {
            return taskState.exitReason?.let { TurnResult.Halt(it) } ?: TurnResult.Continue
        }
        detectAndHandleContextBlowout(PumpStationPhase.PathExecution)
    }
    else
    {
        val pathRequest = runDispatchPhase()
        if (pathRequest == null)
        {
            return taskState.exitReason?.let { TurnResult.Halt(it) } ?: TurnResult.Continue
        }
        // Phase boundary: AfterDispatch.
        injectInterruptForPhase(PumpStationPausePhase.AfterDispatch, turnSnapshot)
        injectSteeringForPhase(PumpStationPausePhase.AfterDispatch)
        detectAndHandleContextBlowout(PumpStationPhase.Dispatch)

        if (!checkPauseGuards(PumpStationPausePhase.BeforePathExecution))
        {
            return TurnResult.Halt(PumpStationExitReason.KillSwitchTripped)
        }
        // Phase boundary: BeforePathExecution — sequenced after the pause guard
        // so a suspended harness does not accumulate one-shot interrupt entries
        // on every resume cycle.
        injectInterruptForPhase(PumpStationPausePhase.BeforePathExecution, turnSnapshot)
        injectSteeringForPhase(PumpStationPausePhase.BeforePathExecution)
        val pathResult = runPathFlow(pathRequest)
        // Phase boundary: AfterPathExecution.
        injectInterruptForPhase(PumpStationPausePhase.AfterPathExecution, turnSnapshot)
        injectSteeringForPhase(PumpStationPausePhase.AfterPathExecution)
        if (pathResult != null)
        {
            taskState.latestContent = pathResult
        }
        detectAndHandleContextBlowout(PumpStationPhase.PathExecution)
        if (pathResult != null)
        {
            if (pathResult.passPipeline)
            {
                return if (goalAgent == null)
                {
                    TurnResult.Halt(PumpStationExitReason.PassSignal)
                }
                else
                {
                    runExitFlow(turnSnapshot)
                }
            }
            if (pathResult.terminatePipeline)
            {
                return TurnResult.Halt(PumpStationExitReason.TerminateSignal)
            }
        }
    }
    pruneTurnHistory()
    pruneRawTurnHistory()
    runSafePrunePhase()

    runGatewayPhase()

    runForegroundAgentsPhase()
    detectAndHandleContextBlowout(PumpStationPhase.ForegroundAgents)

    runBackgroundAgentsPhase()
    // Phase boundary: BeforeMemoryUpdate.
    injectInterruptForPhase(PumpStationPausePhase.BeforeMemoryUpdate, turnSnapshot)
    injectSteeringForPhase(PumpStationPausePhase.BeforeMemoryUpdate)
    runMemoryUpdatePhase()
    // Phase boundary: BeforeCompaction.
    injectInterruptForPhase(PumpStationPausePhase.BeforeCompaction, turnSnapshot)
    injectSteeringForPhase(PumpStationPausePhase.BeforeCompaction)
    runCompactionPhase()

    return TurnResult.Continue
}

/**
 * Prune turnHistory if it exceeds maxTurnHistorySize. The oldest entries are
 * popped, summarized into a single ConverseData, and appended to maintain context.
 * rawTurnHistory is not affected (it's the full event log).
 */
internal suspend fun PumpStation.pruneTurnHistory()
{
    if(maxTurnHistorySizeInternal <= 0) return

    while(turnHistory.history.size > maxTurnHistorySizeInternal)
{
        val popped = turnHistory.history.take(turnHistory.history.size - maxTurnHistorySizeInternal + 1)
        turnHistory.history.removeAll(popped.toSet())
        val summary = summarizePoppedEntries(popped)
        turnHistory.add(summary)
    }
}

/**
 * Summarize a list of popped ConverseData entries into a single entry.
 * The summary preserves the key content of the popped entries.
 */
internal fun PumpStation.summarizePoppedEntries(popped: List<ConverseData>): ConverseData
{
    val combinedText = popped.joinToString("\n") { it.content.text }
    return ConverseData(
        role = ConverseRole.assistant,
        content = MultimodalContent(text = "[Summary of ${popped.size} older turns]\n$combinedText")
    )
}

/**
 * Prune rawTurnHistory if maxRawTurnHistorySize is set and exceeded.
 * Unlike pruneTurnHistory, this is a simple FIFO pop (no summarization).
 */
internal fun PumpStation.pruneRawTurnHistory()
{
    val maxSize = maxRawTurnHistorySizeInternal?.takeIf { it > 0 } ?: return
    while(rawTurnHistory.history.size > maxSize)
{
        rawTurnHistory.history.removeAt(0)
    }
}

//=========================================Finalization Phase======================================================

/**
 * Finalization phase. Awaits in-flight
 * background jobs (bounded by [memoryUpdateTimeoutMs]), and runs a final
 * compaction if the context fill ratio is still above [compactionThreshold].
 * Emits either [HarnessCompleted] or [HarnessFailed] based on whether
 * [PumpStationTaskState.lastError] is set, and returns the final output.
 */
internal suspend fun PumpStation.runFinalizationPhase(): MultimodalContent
{
    // Phase boundary: BeforeExit — poll interrupt then drain steering before
    // the loop exits and the final output is returned. This is the last
    // opportunity to inject content that the post-finalization observers may
    // need to see.
    val finalSnapshot = takeInterruptSnapshot()
    try
    {
        injectInterruptForPhase(PumpStationPausePhase.BeforeExit, finalSnapshot)
    }
    catch (e: PumpStationInterruptException)
    {
        // Interrupt fired during finalization. Rewind, inject, and the harness
        // re-enters runHarnessLoop from BeforeJudge (note: the harness loop
        // has already returned by the time finalization runs, so the re-entry
        // is not possible here — instead, the interrupt is logged and the
        // finalization proceeds with the interrupt message appended).
        restoreFromInterruptSnapshot(e.snapshot)
        turnHistory.add(ConverseData(role = ConverseRole.harness, content = e.content))
    }
    injectSteeringForPhase(PumpStationPausePhase.BeforeExit)
    // 1. Drain results that are already queued before teardown begins.
    drainPendingAsyncResults()
    // 2. Cancel the station-scoped async jobs. Producers check cancellation
    //    before enqueueing so a handler that returns after a finite grace
    //    period cannot publish into the completed turn. backgroundJobs is
    //    still drained here for backward compatibility with any pre-substrate
    //    callers that joined via backgroundJobs.forEach.
    cancelAsyncJobs()
    withTimeoutOrNull(memoryUpdateTimeoutMsInternal) {
        backgroundJobs.forEach { it.join() }
    }
    backgroundJobs.clear()
    // Close atomically fences sends from workers that were already past their
    // cancellation check when the grace period expired. Buffered entries
    // remain readable and are published by the final drain below.
    pendingAsyncResultsInternal.close()
    // Async paths can finish during the cancellation yield or while background
    // jobs are joining. Drain after teardown so completed results are reflected
    // in final state and history before the final output is emitted.
    drainPendingAsyncResults()

    if (contextFillRatio() > compactionThresholdInternal)
{
        runCompactionPhase()
    }

    val isFailure = taskState.lastError in listOf(
        PumpStationError.MaxTurnsExceeded,
        PumpStationError.KillSwitchTripped,
        PumpStationError.P2PRequestInvalid,
        PumpStationError.InitNotCalled,
        PumpStationError.DispatchJsonRepairFailed,
        // v3: CompactionInflated is set by handOffToTruncation when the retry budget is exhausted.
        // Treat it as a failure so callers see status=Failed (not Completed) when a mid-loop
        // compaction blowout happened.
        PumpStationError.CompactionInflated
    )

    if (isFailure)
{
        emitEventInternal(HarnessFailed(
            runId = taskState.runId,
            turnIndex = taskState.turnIndex,
            error = taskState.lastError ?: PumpStationError.UnknownPath,
            errorMessage = taskState.lastError?.name,
            exitReason = taskState.exitReason ?: PumpStationExitReason.Error
        ))
        taskState.status = PumpStationStatus.Failed
    } else
    {
        emitEventInternal(HarnessCompleted(
            runId = taskState.runId,
            turnIndex = taskState.turnIndex,
            exitReason = taskState.exitReason ?: PumpStationExitReason.JudgeComplete,
            finalOutput = taskState.latestContent
        ))
        taskState.status = PumpStationStatus.Completed
    }

    // v3: auto-dispatch the trace to the TPipe-TraceServer when both tracing and
    // RemoteTraceConfig.dispatchAutomatically are enabled. PipeTracer.exportTrace
    // already gates on dispatchAutomatically at Debug/PipeTracer.kt:132 and catches
    // HTTP failures internally; the outer `tracingEnabledInternal` check avoids the
    // export call when the developer never opted into tracing.
    //
    // After the implicit first dispatch (from PipeTracer.exportTrace), re-dispatch
    // with `kind = "pumpstation"` so the TraceServer dashboard can render the
    // PumpStation badge + filter chip. The TraceServer's `_upsertSummary` will
    // replace the first entry with this kind-stamped version. Belt-and-suspenders:
    // also stamp `tags["component"] = "pumpstation"` for clients using the
    // `?tag=component:pumpstation` filter path.
    if(tracingEnabledInternal && RemoteTraceConfig.dispatchAutomatically)
    {
        PipeTracer.exportTrace(taskState.runId, com.TTT.Debug.TraceFormat.HTML)
        com.TTT.Debug.RemoteTraceDispatcher.dispatchTrace(
            pipelineId = taskState.runId,
            name = taskState.runId,
            status = when (taskState.status)
            {
                com.TTT.Pipeline.PumpStationStatus.Completed -> "SUCCESS"
                else -> "FAILURE"
            },
            kind = "pumpstation",
        )
    }

    // Prefer the path's actual output (lastPathResult) as the deliverable. The harness's
    // contract is "do the work and return the result" — for a code-generation or research
    // harness, the result is the last path's output, not the judge\'s verdict or the
    // dispatch\'s path-request. latestContent is the "current turn state" used to build
    // prompts; lastPathResult is the "what the harness produced" surface. Falling back to
    // latestContent preserves backward compatibility for harnesses that never set
    // lastPathResult (e.g. tests that wire paths without going through invokePath).
    return taskState.lastPathResult ?: (taskState.latestContent ?: MultimodalContent())
}

/**
 * Read token usage from a [P2PInterface] when it is a [Pipeline]. Returns null for opaque
 * P2PInterface implementations. When non-null, the returned pair's first element is the
 * input token count and the second is a (outputTokens, totalTokens) pair.
 *
 * Used by Judge/Dispatch/Foreground agent emission sites to record per-agent token usage
 * without forcing every harness agent to be a Pipeline.
 */
internal fun agentCacheUsage(agent: P2PInterface?): Pair<Int, Int>?
{
    val pipeline = agent as? Pipeline ?: return null
    val usage = pipeline.getTokenUsage()
    val read = usage.totalCacheReadInputTokens
    val create = usage.totalCacheCreationInputTokens
    if(read <= 0 && create <= 0) return null
    return read to create
}

internal fun agentTokenUsage(agent: P2PInterface?): Pair<Int, Pair<Int, Int>>?
{
    val pipeline = agent as? Pipeline ?: return null
    val usage = pipeline.getTokenUsage()
    val input = usage.totalInputTokens
    val output = usage.totalOutputTokens
    if (input <= 0 && output <= 0) return null
    val total = input + output
    return input to (output to total)
}

/**
 * Auto-enforce a [P2PInterface]'s attached [KillSwitch]. Mirrors [com.TTT.Pipeline.Manifold.checkKillSwitch].
 *
 * If the switch has an [KillSwitch.inputTokenLimit] or [KillSwitch.outputTokenLimit] configured
 * and the supplied counts exceed them, the switch's [KillSwitch.onTripped] callback is invoked
 * synchronously. The default callback throws [KillSwitchException] (see
 * [com.TTT.P2P.KillSwitchException]); the harness loop catches that at the [runHarnessLoop]
 * boundary and transitions the run to a [PumpStationError.KillSwitchTripped] state.
 *
 * The supplied [runStartElapsedMs] is used to populate [KillSwitchContext.elapsedMs]. When zero
 * (e.g. before [PumpStation.P2PInitInternal] has run) elapsedMs defaults to 0.
 *
 * @param inputTokens  The current accumulated input token count for the caller's scope.
 * @param outputTokens The current accumulated output token count for the caller's scope.
 * @param runStartElapsedMs Wall-clock millis when the harness run started.
 * @throws KillSwitchException via the default [KillSwitch.onTripped] when any limit is exceeded.
 */
internal fun P2PInterface.checkKillSwitch(
    inputTokens: Int,
    outputTokens: Int,
    runStartElapsedMs: Long
)
{
    val ks = killSwitch ?: return
    val inputLimit = ks.inputTokenLimit
    val outputLimit = ks.outputTokenLimit
    val inputExceeded = inputLimit != null && inputTokens > inputLimit
    val outputExceeded = outputLimit != null && outputTokens > outputLimit
    if (!inputExceeded && !outputExceeded) return

    val elapsedMs = if (runStartElapsedMs > 0) System.currentTimeMillis() - runStartElapsedMs else 0L
    val reason = when
    {
        inputExceeded -> "input_exceeded"
        outputExceeded -> "output_exceeded"
        else -> return
    }
    ks.onTripped(KillSwitchContext(
        p2pInterface = this,
        inputTokensSpent = inputTokens,
        outputTokensSpent = outputTokens,
        elapsedMs = elapsedMs,
        reason = reason,
        accumulatedInputTokens = inputTokens,
        accumulatedOutputTokens = outputTokens
    ))
}

/**
 * Record the token usage from a single agent call into the station-level accumulator and
 * auto-enforce the station's [PumpStation.killSwitch] against the running total. Returns
 * silently when [agent] is null or not a [Pipeline] (no token usage available).
 *
 * Called from the harness loop after each phase that produces a [Pipeline] response — judge,
 * and dispatch. The path phase uses [PathObject.checkKillSwitch] directly against the
 * path's own per-path usage and additionally calls [PumpStation.addTokenUsage] to fold the
 * path's tokens into the station total.
 *
 * Uses the legacy [Pipeline.inputTokensSpent] / [Pipeline.outputTokensSpent] fields rather
 * than the comprehensive [com.TTT.Pipe.TokenUsage.totalInputTokens] because the latter is
 * reset by [Pipeline.execute] at the start of each agent call. The legacy fields are only
 * overwritten by the comprehensive tracking path, so when a test or a custom agent does not
 * enable comprehensive token tracking, the values survive across calls — which is what the
 * station-level kill switch wants (it tracks the *cumulative* total across all agents).
 */
internal fun PumpStation.recordAndCheckKillSwitch(agent: P2PInterface?)
{
    val pipeline = agent as? Pipeline ?: return
    val inputTokens = pipeline.inputTokensSpent
    val outputTokens = pipeline.outputTokensSpent
    if (inputTokens <= 0 && outputTokens <= 0) return
    addTokenUsage(inputTokens, outputTokens)
    checkKillSwitch(
        accumulatedInputTokensInternal,
        accumulatedOutputTokensInternal,
        runStartElapsedMsInternal
    )
}

//==========================================Nudge=============================================
/**
 * Soft-nudges the dispatch LLM to commit a [PathRequest.pathSelectionRationale]
 * on the next dispatch turn.
 *
 * Returns false (silently) when the failure policy is OFF, when the rationale is
 * already non-blank, or when the station has no runId yet. When the policy is ON
 * AND the rationale is null/blank, append a single "Harness Notice" message to
 * [com.TTT.Pipeline.PumpStation.turnHistory] so the next dispatch sees the field
 * it forgot. The nudge is informational — never a hard dispatch failure.
 *
 * @param request the [PathRequest] returned by the dispatch LLM.
 * @param rationale the rationale string the dispatch LLM emitted. May be null.
 * @return true when a hint was appended, false when the call was silent.
 */
internal fun PumpStation.applyRationaleNudgeIfNeeded(
    request: PathRequest,
    rationale: String?
): Boolean
{
    if (!this.failurePolicy.requirePathSelectionRationale) return false
    if (!rationale.isNullOrBlank()) return false
    if (this.taskState.runId.isBlank()) return false
    // Skip repeat nudges within a run — a prior [Harness Notice] message
    // already told the dispatch LLM what to do; repeating it bloats the
    // prompt without adding signal.
    val alreadyNudged = this.turnHistory.history.any { conv ->
        conv.content.text?.contains("[Harness Notice]") == true
    }
    if (alreadyNudged) return false

    val hintMessage = "[Harness Notice] Your dispatch output was a valid PathRequest JSON but " +
        "the pathSelectionRationale field was empty. The harness is configured to require a " +
        "rationale (requirePathSelectionRationale=true). On your next dispatch, commit a brief " +
        "1-2 sentence explanation of WHY you picked the path you picked."

    this.turnHistory.add(
        ConverseData(
            role = ConverseRole.harness,
            content = MultimodalContent(text = hintMessage)
        )
    )
    return true
}


private const val HISTORY_JSON_MAX_STRING_CHARS = 1_024
private const val HISTORY_JSON_TRUNCATED_PREFIX_CHARS = 256
private const val HISTORY_JSON_MAX_COLLECTION_ENTRIES = 8
private val HISTORY_DISPATCH_JSON = Json { encodeDefaults = false }


/**
 * Serializes a dispatched [PathRequestList] as compact, schema-valid JSON for
 * `ConverseRole.assistant` turn history so historical assistant turns continuously
 * reinforce the exact MultiPath JSON contract instead of pseudo-syntax summaries.
 *
 * Oversized string values are shortened to a bounded real prefix plus a truncation
 * marker while preserving valid JSON types (no `<N chars>` or `<array(N)>` placeholders).
 *
 * @param pathRequestList Dispatched batch of path requests.
 * @return Single-line valid `PathRequestList` JSON string.
 */
internal fun formatDispatchedPathsAsHistoryJson(pathRequestList: PathRequestList): String
{
    val root = buildJsonObject {
        put(
            "paths",
            buildJsonArray {
                for(request in pathRequestList.paths)
                {
                    add(buildJsonObject {
                        put("pathName", request.pathName)
                        if(request.inputData.isNotEmpty())
                        {
                            put("inputData", compactJsonElementForHistory(request.inputData))
                        }

                        if(request.pathSchema.isNotBlank())
                        {
                            put("pathSchema", compactStringForHistory(request.pathSchema))
                        }

                        request.pathSelectionRationale?.takeIf { it.isNotBlank() }?.let {
                            put("pathSelectionRationale", compactStringForHistory(it))
                        }

                        request.gatewayRequest?.takeIf { it.isNotBlank() }?.let {
                            put("gatewayRequest", compactStringForHistory(it))
                        }
                    })
                }
            }
        )
        pathRequestList.batchRationale?.takeIf { it.isNotBlank() }?.let {
            put("batchRationale", compactStringForHistory(it))
        }
    }
    return HISTORY_DISPATCH_JSON.encodeToString(JsonElement.serializer(), root)
}


private fun compactStringForHistory(raw: String): String
{
    if(raw.length <= HISTORY_JSON_MAX_STRING_CHARS) return raw
    return raw.take(HISTORY_JSON_TRUNCATED_PREFIX_CHARS) + "\n... [truncated in history]"
}


private fun compactJsonElementForHistory(element: JsonElement): JsonElement = when(element)
{
    is JsonPrimitive ->
    {
        if(element.isString)
        {
            JsonPrimitive(compactStringForHistory(element.content))
        }

        else
        {
            element
        }
    }

    is JsonArray -> buildJsonArray {
        for(item in element.take(HISTORY_JSON_MAX_COLLECTION_ENTRIES))
        {
            add(compactJsonElementForHistory(item))
        }
    }

    is JsonObject -> buildJsonObject {
        for((key, value) in element)
        {
            put(key, compactJsonElementForHistory(value))
        }
    }
}


/**
 * Formats a compact, deterministic call summary for a dispatched [PathRequest] so
 * MultiPath history records show `op`, inner `pathName`, and bounded scalar arguments
 * without duplicating oversized payloads (e.g., large file writes or artifact text).
 *
 * @param request Dispatched path request to summarize.
 * @return Concise key/value summary string, or empty string when `inputData` is empty.
 */
internal fun summarizePathRequestForHistory(request: PathRequest): String
{
    val maxValueChars = 160
    val data = request.inputData
    if(data.isEmpty()) return ""

    val parts = mutableListOf<String>()
    val op = (data["op"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
    val innerPath = (data["pathName"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
    if(op != null) parts.add("op=$op")
    if(innerPath != null) parts.add("pathName=$innerPath")

    val nestedArgs = data["args"] as? JsonObject
    if(nestedArgs != null)
    {
        for((key, value) in nestedArgs)
        {
            parts.add("$key=${formatJsonValueForSummary(value, maxValueChars)}")
        }
    }

    for((key, value) in data)
    {
        if(key == "op" || key == "pathName" || key == "args") continue
        parts.add("$key=${formatJsonValueForSummary(value, maxValueChars)}")
    }

    return parts.joinToString(", ")
}


private fun formatJsonValueForSummary(value: JsonElement, maxChars: Int): String = when(value)
{
    is JsonPrimitive ->
    {
        val raw = if(value.isString) value.content else value.toString()
        if(raw.length > maxChars) "<${raw.length} chars>" else raw
    }

    is JsonArray -> "<array(${value.size})>"
    is JsonObject -> "<object(${value.size})>"
}


/**
 * Wraps a drained async path output with an explicit `[Path Result: ...]` header so
 * models can unambiguously distinguish completed tool outputs from their own calls.
 *
 * @param pathName Originating path name.
 * @param callSummary Optional compact summary of the call arguments.
 * @param body Raw tool output text.
 * @return Attributed tool-result text for conversation history.
 */
internal fun formatAttributedPathResult(
    pathName: String?,
    callSummary: String?,
    body: String
): String
{
    val label = pathName?.takeIf { it.isNotBlank() } ?: "unknown"
    val suffix = callSummary?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
    return "[Path Result: $label$suffix]\n$body"
}
