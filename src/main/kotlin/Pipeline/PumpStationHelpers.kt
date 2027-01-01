package com.TTT.Pipeline

import com.TTT.Context.ContextWindow
import com.TTT.Context.ConverseData
import com.TTT.Context.ConverseHistory
import com.TTT.Context.ConverseRole
import com.TTT.Context.LoreBook
import com.TTT.Debug.EventPriorityMapper
import com.TTT.Debug.PipeTracer
import com.TTT.Debug.TraceConfig
import com.TTT.Debug.TraceDetailLevel
import com.TTT.Debug.TraceEvent
import com.TTT.Debug.TraceEventType
import com.TTT.Debug.TracePhase
import com.TTT.Enums.PumpStationLatestContentPosition
import com.TTT.Pipe.BinaryContent
import com.TTT.Pipe.MultimodalContent
import com.TTT.PipeContextProtocol.PcPRequest
import com.TTT.Util.extractAllJsonObjects
import com.TTT.Util.extractJson
import com.TTT.Util.isDefault
import com.TTT.Util.levenshteinDistance
import com.TTT.Util.serializeConverseHistory
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive

/**
 * Inline-content preview length for the visualizer. Content longer than this gets truncated
 * in the metadata previews and the visualizer's collapsibles surface a "show full" toggle.
 */
private const val CONTENT_PREVIEW_MAX = 8 * 1024

/**
 * String used to mark a clipped preview. Avoids non-ASCII characters in trace event strings
 * to keep the JSON serializer happy on all platforms.
 */
private const val ELLIPSIS = "..."

/**
 * Extract a string preview from a [MultimodalContent] suitable for stuffing into a metadata map.
 * Returns a tuple of (preview, totalLength). Previews are clipped to [CONTENT_PREVIEW_MAX] chars
 * to keep the trace event size reasonable.
 */
private fun contentPreview(content: MultimodalContent?): Pair<String, Int>
{
    if (content == null) return "" to 0
    val text = content.text
    val reasoning = content.modelReasoning
    val binaryCount = content.binaryContent.size
    val combined = buildString {
        if (text.isNotEmpty())
        {
            append("text=")
            append(if (text.length > CONTENT_PREVIEW_MAX) text.substring(0, CONTENT_PREVIEW_MAX) + ELLIPSIS else text)
        }
        if (reasoning.isNotEmpty())
        {
            if (isNotEmpty()) append("\n")
            append("reasoning=")
            append(if (reasoning.length > CONTENT_PREVIEW_MAX) reasoning.substring(0, CONTENT_PREVIEW_MAX) + ELLIPSIS else reasoning)
        }
        if (binaryCount > 0)
        {
            if (isNotEmpty()) append("\n")
            append("binary=")
            append(binaryCount)
            append(" item(s)")
        }
    }
    return combined to (text.length + reasoning.length)
}

/**
 * Mirror [Pipe] / [Manifold] / [Junction] content capture semantics:
 * content payloads and text previews are captured only at [TraceDetailLevel.VERBOSE] and
 * [TraceDetailLevel.DEBUG] when [TraceConfig.includeContext] is true.
 */
internal fun shouldIncludePumpStationContent(config: TraceConfig): Boolean = when (config.detailLevel)
{
    TraceDetailLevel.MINIMAL,
    TraceDetailLevel.NORMAL -> false
    TraceDetailLevel.VERBOSE,
    TraceDetailLevel.DEBUG -> config.includeContext
}

private val PUMP_STATION_CONTEXT_BOUNDARY_EVENTS: Set<TraceEventType> = setOf(
    TraceEventType.PUMP_STATION_STARTED,
    TraceEventType.PUMP_STATION_COMPLETED,
    TraceEventType.PUMP_STATION_FAILED,
    TraceEventType.PUMP_STATION_COMPACTION_STARTED,
    TraceEventType.PUMP_STATION_COMPACTION_COMPLETED,
    TraceEventType.PUMP_STATION_CONTEXT_BLOWOUT_DETECTED
)

/**
 * Mirror [Pipe] / [Manifold] / [Junction] context-snapshot capture semantics:
 * [TraceEvent.contextSnapshot] is captured at [TraceDetailLevel.NORMAL] and above when
 * [TraceConfig.includeContext] is true.
 *
 * @param config Active tracing configuration.
 * @return True when context snapshots are enabled for this configuration.
 */
internal fun shouldIncludePumpStationContext(config: TraceConfig): Boolean = when(config.detailLevel)
{
    TraceDetailLevel.MINIMAL -> false
    TraceDetailLevel.NORMAL,
    TraceDetailLevel.VERBOSE,
    TraceDetailLevel.DEBUG -> config.includeContext
}

/**
 * Evaluate whether a [TraceEvent.contextSnapshot] should be captured for [eventType].
 * Honors [TraceConfig.snapshotContextOnBoundariesOnly] when enabled.
 *
 * @param config Active tracing configuration.
 * @param eventType Resolved trace event type being emitted.
 * @return True when this event should carry a context snapshot.
 */
internal fun shouldIncludePumpStationContext(config: TraceConfig, eventType: TraceEventType): Boolean
{
    if(!shouldIncludePumpStationContext(config)) return false

    if(!config.snapshotContextOnBoundariesOnly) return true

    return eventType in PUMP_STATION_CONTEXT_BOUNDARY_EVENTS
}

private fun sanitizeBinaryForTrace(item: BinaryContent, includeBinary: Boolean): BinaryContent
{
    if(includeBinary) return item

    return when(item)
    {
        is BinaryContent.Bytes -> BinaryContent.TextDocument(
            content = "[omitted binary payload: ${item.data.size} bytes, mimeType=${item.mimeType}]",
            mimeType = item.mimeType,
            filename = item.filename
        )
        is BinaryContent.Base64String -> BinaryContent.TextDocument(
            content = "[omitted base64 payload: ${item.data.length} chars, mimeType=${item.mimeType}]",
            mimeType = item.mimeType,
            filename = item.filename
        )
        is BinaryContent.CloudReference,
        is BinaryContent.TextDocument -> item
    }
}

private fun copyLoreBookForTrace(source: LoreBook): LoreBook
{
    return LoreBook(cinit = source.cinit).apply {
        key = source.key
        value = source.value
        weight = source.weight
        linkedKeys = source.linkedKeys.toMutableList()
        aliasKeys = source.aliasKeys.toMutableList()
        requiredKeys = source.requiredKeys.toMutableList()
    }
}

private fun copyLeafMultimodalContentForTrace(
    source: MultimodalContent,
    includeBinary: Boolean = true
): MultimodalContent
{
    val copiedBinary = source.binaryContent
        .map { sanitizeBinaryForTrace(it, includeBinary) }
        .toMutableList()

    return MultimodalContent(
        text = source.text,
        binaryContent = copiedBinary,
        terminatePipeline = source.terminatePipeline,
        modelReasoning = source.modelReasoning
    ).apply {
        passPipeline = source.passPipeline
        interuptPipeline = source.interuptPipeline
    }
}

/**
 * Build an immutable, acyclic snapshot of this station's active [ContextWindow] plus active
 * [turnHistory] (stored in `snapshot.converseHistory`, mirroring how [PumpStation] assembles
 * agent context). Retries briefly on [ConcurrentModificationException] so concurrent background
 * lorebook or agent updates can never abort trace emission.
 *
 * @param includeBinary Whether to retain raw binary payloads inside the snapshot copy.
 * @return Snapshot [ContextWindow], or null if concurrent mutations prevented capture.
 */
private fun PumpStation.buildContextSnapshotForTrace(includeBinary: Boolean = true): ContextWindow?
{
    repeat(3) {
        try
        {
            val snapshot = ContextWindow(isInitialized = contextWindow.isInitialized)
            snapshot.version = contextWindow.version
            val lorePairs = contextWindow.loreBookKeys.entries.map { it.key to it.value }
            for ((k, v) in lorePairs)
            {
                snapshot.loreBookKeys[k] = copyLoreBookForTrace(v)
            }
            snapshot.contextElements.addAll(contextWindow.contextElements.toList())
            val sourceHistory = if (turnHistory.history.isNotEmpty())
                turnHistory.history.toList()
            else
                contextWindow.converseHistory.history.toList()
            for (entry in sourceHistory)
            {
                snapshot.converseHistory.history.add(
                    ConverseData(
                        role = entry.role,
                        content = copyLeafMultimodalContentForTrace(entry.content, includeBinary),
                        uuid = entry.uuid
                    )
                )
            }
            return snapshot
        }
        catch (_: RuntimeException)
        {
            // Retry on concurrent unsynchronized collection mutations (CME, IOOBE, NSEE, NPE)
            // from background coroutines so tracing never aborts the harness loop.
        }
    }
    return null
}

private fun appendContentPreviewMetadata(baseMetadata: MutableMap<String, Any>, content: MultimodalContent?)
{
    val (preview, len) = contentPreview(content)
    if (preview.isNotEmpty()) baseMetadata["contentPreview"] = preview
    if (len > 0) baseMetadata["contentLength"] = len
    if (content?.modelReasoning?.isNotEmpty() == true)
    {
        baseMetadata["modelReasoning"] = content.modelReasoning
        baseMetadata["modelReasoningLen"] = content.modelReasoning.length
    }
    if (content?.binaryContent?.isNotEmpty() == true)
    {
        baseMetadata["binaryCount"] = content.binaryContent.size
    }
}

private fun resolvePumpStationEventType(event: PumpStationEvent): TraceEventType = when (event)
{
    is HarnessStarted -> TraceEventType.PUMP_STATION_STARTED
    is PreInitCompleted -> TraceEventType.PUMP_STATION_STARTED
    is HarnessWarning -> TraceEventType.PUMP_STATION_HARNESS_WARNING
    is HarnessCompleted -> TraceEventType.PUMP_STATION_COMPLETED
    is HarnessFailed -> TraceEventType.PUMP_STATION_FAILED
    is HarnessSuspended -> TraceEventType.PUMP_STATION_SUSPENDED
    is HarnessResumed -> TraceEventType.PUMP_STATION_RESUMED
    is WaitStarted -> TraceEventType.PUMP_STATION_WAIT_STARTED
    is WaitCompleted -> TraceEventType.PUMP_STATION_WAIT_COMPLETED
    is SuperPathRouted -> TraceEventType.PUMP_STATION_SUPERPATH_ROUTED
    is SuperPathVisibilityChanged -> TraceEventType.PUMP_STATION_SUPERPATH_VISIBILITY_CHANGED
    is InterruptOverflowDropped -> TraceEventType.PUMP_STATION_INTERRUPT_OVERFLOW_DROPPED
    is HealthCheckStarted -> TraceEventType.PUMP_STATION_HEALTH_CHECK_STARTED
    is HealthCheckCompleted -> TraceEventType.PUMP_STATION_HEALTH_CHECK_COMPLETED
    is JudgeStarted -> TraceEventType.PUMP_STATION_JUDGE_STARTED
    is JudgeSkipped -> TraceEventType.PUMP_STATION_JUDGE_SKIPPED
    is JudgeCompleted -> TraceEventType.PUMP_STATION_JUDGE_COMPLETED
    is DispatchStarted -> TraceEventType.PUMP_STATION_DISPATCH_STARTED
    is DispatchRepairStarted -> TraceEventType.PUMP_STATION_DISPATCH_REPAIR_STARTED
    is DispatchAutoRepaired -> TraceEventType.PUMP_STATION_DISPATCH_AUTO_REPAIRED
    is DispatchCompleted -> TraceEventType.PUMP_STATION_DISPATCH_COMPLETED
    is PathSelected -> TraceEventType.PUMP_STATION_PATH_SELECTED
    is PathSafetyStarted -> TraceEventType.PUMP_STATION_PATH_SAFETY_STARTED
    is PathSafetyCompleted -> TraceEventType.PUMP_STATION_PATH_SAFETY_COMPLETED
    is PathStarted -> TraceEventType.PUMP_STATION_PATH_STARTED
    is PathCompleted -> TraceEventType.PUMP_STATION_PATH_COMPLETED
    is PathFailed -> TraceEventType.PUMP_STATION_PATH_FAILED
    is PathHidden -> TraceEventType.PUMP_STATION_PATH_HIDDEN
    is PathBatchStarted -> TraceEventType.PUMP_STATION_PATH_BATCH_STARTED
    is PathBatchCompleted -> TraceEventType.PUMP_STATION_PATH_BATCH_COMPLETED
    is PathBatchFailed -> TraceEventType.PUMP_STATION_PATH_BATCH_FAILED
    is PathValidationCompleted -> TraceEventType.PUMP_STATION_PATH_VALIDATION_COMPLETED
    is InterventionStarted -> TraceEventType.PUMP_STATION_INTERVENTION_STARTED
    is InterventionCompleted -> TraceEventType.PUMP_STATION_INTERVENTION_COMPLETED
    is ForegroundAgentCompleted -> TraceEventType.PUMP_STATION_FOREGROUND_AGENT_COMPLETED
    is MemoryUpdateStarted -> TraceEventType.PUMP_STATION_MEMORY_UPDATE_STARTED
    is MemoryUpdateCompleted -> TraceEventType.PUMP_STATION_MEMORY_UPDATE_COMPLETED
    is MemoryWriteEvaluated -> TraceEventType.PUMP_STATION_MEMORY_WRITE_EVALUATED
    is StashCreated -> TraceEventType.PUMP_STATION_STASH_CREATED
    is CompactionStarted -> TraceEventType.PUMP_STATION_COMPACTION_STARTED
    is CompactionCompleted -> TraceEventType.PUMP_STATION_COMPACTION_COMPLETED
    is CompactionAttemptCompleted -> TraceEventType.PUMP_STATION_COMPACTION_COMPLETED
    is CompactionInflated -> TraceEventType.PUMP_STATION_COMPACTION_INFLATED
    is CompactionRolledBack -> TraceEventType.PUMP_STATION_COMPACTION_ROLLED_BACK
    is CompactionHandedOffToTruncation -> TraceEventType.PUMP_STATION_COMPACTION_HANDED_OFF
    is SafePruneApplied -> TraceEventType.PUMP_STATION_SAFE_PRUNE_APPLIED
    is SafePruneDryRunCompleted -> TraceEventType.PUMP_STATION_SAFE_PRUNE_DRY_RUN_COMPLETED
    is GoalValidationStarted -> TraceEventType.PUMP_STATION_GOAL_VALIDATION_STARTED
    is GoalValidationCompleted -> TraceEventType.PUMP_STATION_GOAL_VALIDATION_COMPLETED
    is PostGoalCompleted -> TraceEventType.PUMP_STATION_POST_GOAL_COMPLETED
    is ReservePathRevealed -> TraceEventType.PUMP_STATION_RESERVE_PATH_REVEALED
    is LoopGuardTripped -> TraceEventType.PUMP_STATION_LOOP_GUARD_TRIPPED
    is ContextBlowoutDetected -> TraceEventType.PUMP_STATION_CONTEXT_BLOWOUT_DETECTED
    is BackgroundAgentQueued -> TraceEventType.PUMP_STATION_BACKGROUND_AGENT_QUEUED
    is ForceApplied -> TraceEventType.PUMP_STATION_FORCE_APPLIED
    is ForceSkipped -> TraceEventType.PUMP_STATION_FORCE_SKIPPED
    is GatewayEvaluated -> TraceEventType.PUMP_STATION_GATEWAY_EVALUATED
    is GatewayStageAdvanced -> TraceEventType.PUMP_STATION_GATEWAY_STAGE_ADVANCED
    is GatewaySkipped -> TraceEventType.PUMP_STATION_GATEWAY_SKIPPED
    is AsyncTurnAppended -> TraceEventType.PUMP_STATION_ASYNC_TURN_APPENDED
    is NestedP2PCompleted -> TraceEventType.PUMP_STATION_NESTED_P2P_COMPLETED
    is SteeringInjected -> TraceEventType.PUMP_STATION_STEERING_INJECTED
    is InterruptFired -> TraceEventType.PUMP_STATION_INTERRUPT_FIRED
}

//=========================================Trace Funnel============================================================

/**
 * Mirror a [PumpStationEvent] into the global [PipeTracer] when tracing is enabled. The funnel
 * enforces [TraceConfig.detailLevel] via [EventPriorityMapper.shouldTrace] before converting the
 * event, then applies [TraceConfig.includeContext] and [TraceConfig.includeMetadata] during
 * [PumpStationEvent] → [TraceEvent] conversion. The visualizer reads its `turnIndex` from the
 * trace event metadata, so each event carries a consistent structural header (`turnIndex`,
 * `phase`, `runId`) regardless of where it was emitted.
 *
 * This helper is called by PumpStation's single event publication funnel after
 * in-process observers have been notified, so tracing and runtime observers see
 * the same publication exactly once.
 */
internal fun PumpStation.tracePumpStationEvent(event: PumpStationEvent)
{
    if(!tracingEnabledInternal) return
    val traceId = taskState.runId.takeIf { it.isNotBlank() } ?: return
    val config = traceConfigInternal
    val eventType = resolvePumpStationEventType(event)
    if(!EventPriorityMapper.shouldTrace(eventType, config.detailLevel)) return

    val traceEvent = convertPumpStationEvent(event, config, eventType) ?: return
    PipeTracer.addEvent(traceId, traceEvent)
}

/**
 * Classify an exception caught during path execution. B4 fix: transport-
 * layer timeouts (SocketTimeoutException, IOException with "timeout" in
 * the message) are emitted as [PumpStationError.PathTimeout]; everything
 * else falls through to [PumpStationError.PathExecutionException].
 */
internal fun classifyPathException(e: Throwable): PumpStationError = when
{
    e is java.net.SocketTimeoutException -> PumpStationError.PathTimeout
    e is java.io.IOException &&
        e.message?.contains("timeout", ignoreCase = true) == true ->
            PumpStationError.PathTimeout
    else -> PumpStationError.PathExecutionException
}

/**
 * Convert a [PumpStationEvent] to a [TraceEvent] for visualization, honoring [config]. Returns null
 * for events that have no trace representation (currently none, but the safety net keeps the funnel
 * total).
 *
 * The mapping is exhaustive over the [PumpStationEvent] sealed interface. Each branch carries the
 * most useful fields in the metadata map when [TraceConfig.includeMetadata] is true; when false,
 * only the three structural grouping keys (`turnIndex`, `phase`, `runId`) are retained so the
 * turn-centric visualizer continues to group turn cards cleanly.
 */
private fun PumpStation.convertPumpStationEvent(
    event: PumpStationEvent,
    config: TraceConfig,
    eventType: TraceEventType = resolvePumpStationEventType(event)
): TraceEvent?
{
    val pipeId = taskState.runId
    val pipeName = "PumpStation"
    val includeContent = shouldIncludePumpStationContent(config)
    val includeContextSnapshot = shouldIncludePumpStationContext(config, eventType)
    val structuralMetadata: Map<String, Any> = mapOf(
        "turnIndex" to event.turnIndex,
        "phase" to event.phase.name,
        "runId" to event.runId
    )
    val baseMetadata: MutableMap<String, Any> = structuralMetadata.toMutableMap()

    var agentContent: MultimodalContent? = null
    when (event)
    {
        is HarnessStarted ->
        {
            if (includeContent)
            {
                /*
                 * Surface the original input preview so the trace visualizer can
                 * show what the harness was tasked with, even after the input has
                 * been compacted out of turn history. Clipped at
                 * [CONTENT_PREVIEW_MAX] with the standard ellipsis suffix.
                 */
                val previewText = event.originalInput?.text.orEmpty()
                val clipped = if (previewText.length > CONTENT_PREVIEW_MAX)
                    previewText.substring(0, CONTENT_PREVIEW_MAX) + ELLIPSIS
                else
                    previewText
                baseMetadata["originalInputPreview"] = clipped
            }
        }
        is PreInitCompleted -> Unit
        is HarnessWarning ->
        {
            baseMetadata["warningCode"] = event.code.name
            baseMetadata["mechanisms"] = event.mechanisms.joinToString(",") { it.name }
        }
        is HarnessCompleted ->
        {
            baseMetadata["exitReason"] = event.exitReason.name
            if (includeContent)
            {
                baseMetadata["finalOutput"] = event.finalOutput?.toString() ?: ""
            }
        }
        is HarnessFailed ->
        {
            baseMetadata["error"] = event.error.name
            baseMetadata["errorMessage"] = event.errorMessage ?: ""
            baseMetadata["exitReason"] = event.exitReason.name
        }
        is HarnessSuspended ->
        {
            baseMetadata["pausedAt"] = event.pausedAt.map { it.name }
            baseMetadata["reason"] = event.reason ?: ""
        }
        is HarnessResumed -> Unit

        is WaitStarted ->
        {
            baseMetadata["waitName"] = event.waitName
            baseMetadata["specLabel"] = event.specLabel
            baseMetadata["timeoutMs"] = event.timeoutMs ?: -1L
        }
        is WaitCompleted ->
        {
            baseMetadata["waitName"] = event.waitName
            baseMetadata["specLabel"] = event.specLabel
            baseMetadata["satisfied"] = event.satisfied
            baseMetadata["reason"] = event.reason.name
            baseMetadata["elapsedMs"] = event.elapsedMs
        }
        is SuperPathRouted ->
        {
            baseMetadata["superPathName"] = event.superPathName
            baseMetadata["op"] = event.op
            baseMetadata["targetPathName"] = event.targetPathName ?: ""
            baseMetadata["success"] = event.success
        }

        is SuperPathVisibilityChanged ->
        {
            baseMetadata["superPathName"] = event.superPathName
            baseMetadata["visiblePathNames"] = event.visiblePathNames
            baseMetadata["hiddenPathNames"] = event.hiddenPathNames
            baseMetadata["newlyShown"] = event.newlyShown
            baseMetadata["newlyHidden"] = event.newlyHidden
        }

        is InterruptOverflowDropped ->
        {
            baseMetadata["boundaryPhase"] = event.boundaryPhase.name
            baseMetadata["droppedCount"] = event.droppedCount
            if (includeContent)
            {
                baseMetadata["firstDroppedText"] = event.firstDroppedText ?: ""
            }
        }

        is HealthCheckStarted ->
        {
            event.triggerReason?.let { baseMetadata["triggerReason"] = it }
        }
        is HealthCheckCompleted ->
        {
            baseMetadata["status"] = event.status.name
            baseMetadata["warnings"] = event.warnings
            baseMetadata["terminateHarness"] = event.terminateHarness
            if(event.warningMessages.isNotEmpty()) baseMetadata["warningMessages"] = event.warningMessages
            if(event.suggestions.isNotEmpty()) baseMetadata["suggestions"] = event.suggestions
            event.inputTokens?.let { baseMetadata["inputTokens"] = it }
            event.outputTokens?.let { baseMetadata["outputTokens"] = it }
            event.totalTokens?.let { baseMetadata["totalTokens"] = it }
        }
        is JudgeStarted ->
        {
            /*
             * The visualizer renders the "Always" vs "FlagTriggered" badge
             * per turn from this field.
             */
            baseMetadata["judgeRunMode"] = judgeRunModeInternal.name
        }
        is JudgeSkipped ->
        {
            baseMetadata["reason"] = event.reason
            baseMetadata["judgeRunMode"] = event.judgeRunMode.name
        }
        is JudgeCompleted ->
        {
            baseMetadata["isComplete"] = event.isComplete
            baseMetadata["shouldTerminate"] = event.shouldTerminate
            if (includeContent)
            {
                agentContent = event.result
                appendContentPreviewMetadata(baseMetadata, event.result)
            }
            event.inputTokens?.let { baseMetadata["inputTokens"] = it }
            event.outputTokens?.let { baseMetadata["outputTokens"] = it }
            event.totalTokens?.let { baseMetadata["totalTokens"] = it }
            event.cacheReadInputTokens?.takeIf { it > 0 }?.let { baseMetadata["cacheReadTokens"] = it }
            event.cacheCreationInputTokens?.takeIf { it > 0 }?.let { baseMetadata["cacheCreationTokens"] = it }
        }
        is DispatchStarted -> Unit
        is DispatchRepairStarted ->
        {
            baseMetadata["attempt"] = event.attempt
            baseMetadata["maxAttempts"] = event.maxAttempts
            baseMetadata["multiPath"] = event.multiPath
        }
        is DispatchAutoRepaired ->
        {
            baseMetadata["rulesApplied"] = event.rulesApplied.joinToString(",")
            baseMetadata["multiPath"] = event.multiPath
        }
        is DispatchCompleted ->
        {
            baseMetadata["selectedPathName"] = event.selectedPathName ?: ""
            /*
             * Emit JSON-encoded PathRequest so the trace viewer can render
             * all fields (pathName, pathSchema, pathSelectionRationale)
             * cleanly.
             */
            baseMetadata["pathRequest"] = event.pathRequest?.let { com.TTT.Util.serialize(it) } ?: ""
            if (includeContent)
            {
                agentContent = event.result
                appendContentPreviewMetadata(baseMetadata, event.result)
            }
            event.inputTokens?.let { baseMetadata["inputTokens"] = it }
            event.outputTokens?.let { baseMetadata["outputTokens"] = it }
            event.totalTokens?.let { baseMetadata["totalTokens"] = it }
            event.cacheReadInputTokens?.takeIf { it > 0 }?.let { baseMetadata["cacheReadTokens"] = it }
            event.cacheCreationInputTokens?.takeIf { it > 0 }?.let { baseMetadata["cacheCreationTokens"] = it }
        }
        is PathSelected ->
        {
            baseMetadata["pathName"] = event.pathName
            baseMetadata["riskLevel"] = event.riskLevel.name
        }
        is PathSafetyStarted ->
        {
            baseMetadata["pathName"] = event.pathName
            baseMetadata["riskLevel"] = event.riskLevel.name
        }
        is PathSafetyCompleted ->
        {
            baseMetadata["pathName"] = event.pathName
            baseMetadata["riskLevel"] = event.riskLevel.name
            baseMetadata["approved"] = event.approved
            /*
             * Also emit approvedAsInt so JSON consumers that lose Kotlin
             * Boolean nuance on some platforms have a stable numeric
             * representation to key off.
             */
            baseMetadata["approvedAsInt"] = if (event.approved) 1 else 0
            baseMetadata["reason"] = event.reason ?: ""
        }
        is PathStarted ->
        {
            baseMetadata["pathName"] = event.pathName
            baseMetadata["riskLevel"] = event.riskLevel.name
        }
        is PathCompleted ->
        {
            baseMetadata["pathName"] = event.pathName
            baseMetadata["riskLevel"] = event.riskLevel.name
            if (includeContent)
            {
                agentContent = event.result
                appendContentPreviewMetadata(baseMetadata, event.result)
            }
            event.inputTokens?.let { baseMetadata["inputTokens"] = it }
            event.outputTokens?.let { baseMetadata["outputTokens"] = it }
            event.totalTokens?.let { baseMetadata["totalTokens"] = it }
        }
        is PathFailed ->
        {
            baseMetadata["pathName"] = event.pathName
            baseMetadata["riskLevel"] = event.riskLevel.name
            baseMetadata["error"] = event.error.name
            baseMetadata["errorMessage"] = event.errorMessage ?: ""
        }
        is PathHidden ->
        {
            baseMetadata["pathName"] = event.pathName
            baseMetadata["reason"] = event.reason
        }
        is PathBatchStarted ->
        {
            baseMetadata["pathNames"] = event.pathNames.joinToString(",")
            baseMetadata["batchRationale"] = event.batchRationale ?: ""
        }
        is PathBatchCompleted ->
        {
            baseMetadata["totalPaths"] = event.totalPaths
            baseMetadata["succeededPaths"] = event.succeededPaths
            baseMetadata["failedPaths"] = event.failedPaths
        }
        is PathBatchFailed ->
        {
            baseMetadata["errorMessage"] = event.errorMessage
            baseMetadata["repairAttempts"] = event.repairAttempts
        }
        is PathValidationCompleted ->
        {
            baseMetadata["pathName"] = event.pathName
            baseMetadata["approved"] = event.approved
            baseMetadata["reason"] = event.reason ?: ""
        }
        is InterventionStarted ->
        {
            baseMetadata["pathName"] = event.pathName
            baseMetadata["trigger"] = event.trigger.name
        }
        is InterventionCompleted ->
        {
            baseMetadata["nudges"] = event.nudges
            baseMetadata["shouldContinue"] = event.shouldContinue
            if (includeContent)
            {
                agentContent = event.result
                appendContentPreviewMetadata(baseMetadata, event.result)
            }
            event.inputTokens?.let { baseMetadata["inputTokens"] = it }
            event.outputTokens?.let { baseMetadata["outputTokens"] = it }
            event.totalTokens?.let { baseMetadata["totalTokens"] = it }
        }
        is ForegroundAgentCompleted ->
        {
            baseMetadata["agentName"] = event.agentName
            if (includeContent)
            {
                agentContent = event.result
                appendContentPreviewMetadata(baseMetadata, event.result)
            }
            event.inputTokens?.let { baseMetadata["inputTokens"] = it }
            event.outputTokens?.let { baseMetadata["outputTokens"] = it }
            event.totalTokens?.let { baseMetadata["totalTokens"] = it }
        }
        is MemoryUpdateStarted ->
        {
            baseMetadata["memoryMode"] = event.memoryMode.name
        }
        is MemoryUpdateCompleted ->
        {
            baseMetadata["memoryMode"] = event.memoryMode.name
            baseMetadata["compactionPercent"] = event.result.compactionPercent
            baseMetadata["loreBookActive"] = event.result.loreBookActive
            baseMetadata["summaryActive"] = event.result.summaryActive
        }
        is MemoryWriteEvaluated ->
        {
            baseMetadata["kind"] = event.kind.name
            baseMetadata["approved"] = event.approved
            baseMetadata["updateCount"] = event.updateCount
            baseMetadata["deletionCount"] = event.deletionCount
            baseMetadata["summaryLength"] = event.summaryLength
            if (event.reason.isNotEmpty()) baseMetadata["reason"] = event.reason
        }
        is StashCreated ->
        {
            baseMetadata["stashId"] = event.stashId
            baseMetadata["sourcePath"] = event.sourcePath ?: ""
            baseMetadata["reason"] = event.reason.name
            baseMetadata["tokenEstimate"] = event.tokenEstimate ?: -1
        }
        is CompactionStarted ->
        {
            baseMetadata["strategy"] = event.strategy.name
            baseMetadata["memoryMode"] = event.memoryMode.name
        }
        is CompactionCompleted ->
        {
            baseMetadata["strategy"] = event.strategy.name
            baseMetadata["memoryMode"] = event.memoryMode.name
            baseMetadata["previousHistorySize"] = event.previousHistorySize
            baseMetadata["newHistorySize"] = event.newHistorySize
            event.result?.let { baseMetadata["result"] = it::class.simpleName ?: "Unknown" }
        }
        is CompactionAttemptCompleted ->
        {
            // v3: per-attempt event. Uses the same event type as the legacy
            // COMPACTION_COMPLETED slot for visualizer compatibility; metadata
            // includes the attempt index and outcome class name.
            baseMetadata["attempt"] = event.attempt
            baseMetadata["strategy"] = event.strategy.name
            baseMetadata["fanout"] = event.fanout?.name ?: "None"
            baseMetadata["result"] = event.result::class.simpleName ?: "Unknown"
        }
        is CompactionInflated ->
        {
            baseMetadata["inputTokens"] = event.inputTokens
            baseMetadata["outputTokens"] = event.outputTokens
            baseMetadata["attempt"] = event.attempt
            baseMetadata["willRetry"] = event.willRetry
        }
        is CompactionRolledBack ->
        {
            baseMetadata["backupGeneration"] = event.backupGeneration
            baseMetadata["reason"] = event.reason
        }
        is CompactionHandedOffToTruncation ->
        {
            baseMetadata["contextWindowBefore"] = event.contextWindowBefore
            baseMetadata["contextWindowAfter"] = event.contextWindowAfter
        }
        is SafePruneApplied ->
        {
            baseMetadata["originalCount"] = event.report.originalCount
            baseMetadata["finalCount"] = event.report.finalCount
            baseMetadata["tokensRemoved"] = event.report.tokensRemoved
            baseMetadata["enabledFlags"] = event.report.enabledFlags.joinToString(",") { it.name }
        }
        is SafePruneDryRunCompleted ->
        {
            baseMetadata["originalCount"] = event.report.originalCount
            baseMetadata["finalCount"] = event.report.finalCount
            baseMetadata["tokensRemoved"] = event.report.tokensRemoved
            baseMetadata["enabledFlags"] = event.report.enabledFlags.joinToString(",") { it.name }
        }
        is GoalValidationStarted -> Unit
        is GoalValidationCompleted ->
        {
            baseMetadata["passed"] = event.passed
            baseMetadata["reason"] = event.reason ?: ""
        }
        is PostGoalCompleted ->
        {
            baseMetadata["passed"] = event.passed
            baseMetadata["reason"] = event.reason ?: ""
            baseMetadata["transformedContent"] = event.transformedContent
        }
        is ReservePathRevealed ->
        {
            baseMetadata["pathName"] = event.pathName
            baseMetadata["reservePathNames"] = event.reservePathNames
        }
        is LoopGuardTripped ->
        {
            baseMetadata["guard"] = event.guard
            baseMetadata["pathName"] = event.pathName
            baseMetadata["detail"] = event.detail
            baseMetadata["metric"] = event.metric
            baseMetadata["observed"] = event.observed
            baseMetadata["limit"] = event.limit
        }
        is ContextBlowoutDetected ->
        {
            baseMetadata["fillRatio"] = event.fillRatio
            baseMetadata["threshold"] = event.threshold
            baseMetadata["afterPhase"] = event.afterPhase.name
        }
        is BackgroundAgentQueued ->
        {
            baseMetadata["agentName"] = event.agentName
        }
        is ForceApplied ->
        {
            baseMetadata["target"] = event.target.name
            baseMetadata["source"] = event.source
        }
        is ForceSkipped ->
        {
            baseMetadata["target"] = event.target.name
            baseMetadata["reason"] = event.reason
        }
        is GatewayEvaluated ->
        {
            baseMetadata["gatewayName"] = event.gatewayName
            baseMetadata["stageName"] = event.stageName ?: ""
            baseMetadata["complete"] = event.complete
            baseMetadata["reason"] = event.reason
            baseMetadata["instruction"] = event.instruction
            baseMetadata["parseFailed"] = event.parseFailed
        }
        is GatewayStageAdvanced ->
        {
            baseMetadata["fromStage"] = event.fromStage ?: ""
            baseMetadata["toStage"] = event.toStage ?: ""
            baseMetadata["applied"] = event.applied.joinToString(", ")
            baseMetadata["failed"] = event.failed.joinToString(", ")
        }
        is GatewaySkipped ->
        {
            baseMetadata["gatewayName"] = event.gatewayName
            baseMetadata["reason"] = event.reason
        }
        is AsyncTurnAppended ->
        {
            baseMetadata["source"] = event.source
            baseMetadata["pathName"] = event.pathName ?: ""
            baseMetadata["agentName"] = event.agentName ?: ""
            baseMetadata["seq"] = event.seq
            if (includeContent)
            {
                agentContent = event.content
                appendContentPreviewMetadata(baseMetadata, event.content)
            }
        }
        is NestedP2PCompleted ->
        {
            baseMetadata["pathName"] = event.pathName ?: ""
            baseMetadata["agentName"] = event.agentName
            if (includeContent)
            {
                agentContent = event.response
                appendContentPreviewMetadata(baseMetadata, event.response)
            }
            event.inputTokens?.let { baseMetadata["inputTokens"] = it }
            event.outputTokens?.let { baseMetadata["outputTokens"] = it }
            event.totalTokens?.let { baseMetadata["totalTokens"] = it }
        }
        is SteeringInjected ->
        {
            baseMetadata["boundaryPhase"] = event.boundaryPhase.name
            baseMetadata["persistent"] = event.persistent
            baseMetadata["injectionId"] = event.injectionId
            baseMetadata["steering"] = mapOf(
                "phase" to event.boundaryPhase.name,
                "persistent" to event.persistent,
                "injectionId" to event.injectionId,
                "timestamp" to event.timestamp
            )
            if (includeContent)
            {
                baseMetadata["contentPreview"] = event.contentPreview
            }
        }
        is InterruptFired ->
        {
            baseMetadata["boundaryPhase"] = event.boundaryPhase.name
            baseMetadata["wasRewound"] = event.wasRewound
            baseMetadata["injectionId"] = event.injectionId
            baseMetadata["interrupt"] = mapOf(
                "phase" to event.boundaryPhase.name,
                "wasRewound" to event.wasRewound,
                "injectionId" to event.injectionId,
                "timestamp" to event.timestamp
            )
            if (includeContent)
            {
                baseMetadata["contentPreview"] = event.contentPreview
            }
        }
    }

    val contextSnapshot = if(includeContextSnapshot) buildContextSnapshotForTrace(config.includeBinaryInTrace) else null
    val finalMetadata = if(config.includeMetadata) baseMetadata else structuralMetadata

    return TraceEvent(
        timestamp = event.timestamp,
        pipeId = pipeId,
        pipeName = pipeName,
        eventType = eventType,
        phase = mapPumpStationPhaseToTracePhase(event.phase),
        content = if(includeContent) agentContent?.let { copyLeafMultimodalContentForTrace(it, config.includeBinaryInTrace) } else null,
        contextSnapshot = contextSnapshot,
        metadata = finalMetadata
    )
}

/**
 * Map a [PumpStationPhase] to the closest [TracePhase] value. The two enums are
 * not in 1:1 correspondence (TracePhase is a general-purpose phase vocabulary;
 * PumpStationPhase is harness-specific), so we need an explicit mapping rather
 * than `TracePhase.valueOf(event.phase.name)`, which would throw on every event.
 *
 * Returns the closest semantic match. The original [PumpStationPhase] is also
 * preserved in the event's `metadata["phase"]` so the visualizer can render
 * the harness-specific label even when the TracePhase is a more generic bucket.
 */
internal fun mapPumpStationPhaseToTracePhase(phase: PumpStationPhase): TracePhase = when (phase)
{
    PumpStationPhase.PreInit -> TracePhase.INITIALIZATION
    PumpStationPhase.HealthCheck -> TracePhase.MONITORING
    PumpStationPhase.Judge -> TracePhase.VALIDATION
    PumpStationPhase.Dispatch -> TracePhase.ORCHESTRATION
    PumpStationPhase.PathSafety -> TracePhase.VALIDATION
    PumpStationPhase.PathExecution -> TracePhase.EXECUTION
    PumpStationPhase.PathValidation -> TracePhase.VALIDATION
    PumpStationPhase.Intervention -> TracePhase.EXECUTION
    PumpStationPhase.ForegroundAgents -> TracePhase.AGENT_COMMUNICATION
    PumpStationPhase.BackgroundAgents -> TracePhase.AGENT_COMMUNICATION
    PumpStationPhase.Gateway -> TracePhase.AGENT_COMMUNICATION
    PumpStationPhase.MemoryUpdate -> TracePhase.CONTEXT_PREPARATION
    PumpStationPhase.Compaction -> TracePhase.CONTEXT_PREPARATION
    PumpStationPhase.SafePrune -> TracePhase.CONTEXT_PREPARATION
    PumpStationPhase.SafePruneDryRun -> TracePhase.CONTEXT_PREPARATION
    PumpStationPhase.GoalValidation -> TracePhase.VALIDATION
    PumpStationPhase.Exit -> TracePhase.CLEANUP
}

//=========================================Flag Check============================================================

/**
 * Read the standard MultimodalContent flags and convert them to a FlagCheckResult.
 * This is the canonical loop-control pattern: agents signal via flags, not via
 * magic contracts.
 */
internal fun checkMultimodalFlags(content: MultimodalContent, source: String): FlagCheckResult
{
    return FlagCheckResult(
        shouldHalt = content.terminatePipeline,
        shouldPass = content.passPipeline,
        shouldInterrupt = content.interuptPipeline,
        haltReason = content.metadata["haltReason"] as? String ?: "halted by $source"
    )
}

//=========================================Parser Helpers=======================================================

/**
 * Parse the judge agent's text output as a JudgeVerdict.
 * On parse failure, returns an empty (default) verdict — caller should
 * treat this as "not complete, continue loop".
 *
 * Uses TPipe's [com.TTT.Util.extractJson] so judge outputs wrapped in
 * markdown code fences or interleaved with reasoning prose still extract
 * cleanly. extractJson returns the first JSON object that deserializes
 * into [JudgeVerdict] — and our type has no required constructor fields, so
 * any reasonable {...} with optional booleans deserializes.
 *
 * The [com.TTT.Util.isDefault] guard catches the "deserialize-succeeded-but-
 * got-default" failure mode where the LLM emitted `{}` or a bare object that
 * decodes to a JudgeVerdict with all-default false values. Without the guard,
 * such output would be indistinguishable from a real "isComplete=false" verdict;
 * with the guard, default-only objects fall through to [JudgeVerdict.empty].
 */
internal fun PumpStation.parseJudgeVerdict(content: MultimodalContent): JudgeVerdict
{
    val parsed = try { extractJson<JudgeVerdict>(content.text) } catch (_: Exception) { null }
    if (parsed != null && !parsed.isDefault())
    {
        return parsed
    }
    return JudgeVerdict.empty()
}

/**
 * Augment a JudgeVerdict with flag-based halt information. If the source content
 * has terminatePipeline set, shouldHalt is forced to true.
 */
internal fun JudgeVerdict.withFlagCheck(content: MultimodalContent): JudgeVerdict
{
    val flags = checkMultimodalFlags(content, "Judge")
    return if (flags.shouldHalt)
    {
        copy(shouldHalt = true, reason = PumpStationExitReason.TerminateSignal)
    }
    else if (flags.shouldPass)
    {
        copy(isComplete = true, shouldHalt = false)
    }
    else
    {
        this
    }
}

/**
 * Parse the dispatch agent's text output as a PathRequest.
 * On parse failure, returns null — caller should attempt repair.
 */
internal fun PumpStation.parseDispatchOutput(content: MultimodalContent): PathRequest? =
    when(val result = parseDispatchOutputDetailed(content))
    {
        is DispatchParseResult.Success -> result.value
        is DispatchParseResult.Failure -> null
    }


internal fun PumpStation.parseDispatchOutputMulti(content: MultimodalContent): PathRequestList? =
    when(val result = parseDispatchOutputMultiDetailed(content))
    {
        is DispatchParseResult.Success -> result.value
        is DispatchParseResult.Failure -> null
    }

/**
 * Parse the path-safety agent's text output as a structured verdict.
 *
 * The default path-safety system prompt asks the agent to reply with JSON like
 * `{"safe": boolean, "reason": string}`. Previously the harness only checked the
 * `terminatePipeline` / `passPipeline` flags on the agent's [MultimodalContent]
 * (see [PumpStation.invokePathInternal] around the path-safety block) — the agent's
 * actual `{"safe": false}` JSON was completely ignored, so the safety check was a
 * degenerate "always approve" that only failed when the LLM happened to set one of
 * the special flags. This parser reads the structured verdict.
 *
 * Returns `null` when the text is not parseable as a path-safety JSON object. The
 * caller is expected to fall back to the legacy flag-based check in that case so
 * custom agents that don't follow the JSON convention still work.
 *
 * The parser is intentionally strict on the `safe` field:
 *  - The field must be a JSON boolean literal (true / false).
 *  - Strings like "true", numbers, and null are all rejected → caller falls back.
 *  - Missing `safe` returns null.
 *  - Uses [com.TTT.Util.extractAllJsonObjects] so the verdict survives being
 *    wrapped in a markdown code fence or interleaved with reasoning prose.
 *    The first object that contains a `safe` field (boolean literal) wins.
 */
/**
 * Parsed path-safety verdict: the boolean verdict plus the optional reason string.
 * Used by [parsePathSafetyVerdict] to return both fields in a single pass so the
 * dispatch hint can include the actual rejection reason.
 */
internal data class PathSafetyVerdict(
    val approved: Boolean,
    val reason: String?
)

internal fun parsePathSafetyVerdict(text: String): PathSafetyVerdict?
{
    if (text.isBlank()) return null
    val candidates = try { extractAllJsonObjects(text) } catch (_: Exception) { emptyList() }
    for (element in candidates)
    {
        val obj = element as? JsonObject ?: continue
        val safeField = obj["safe"] ?: continue
        val safePrim = safeField as? JsonPrimitive ?: continue
        if (safePrim.isString) continue
        val bool = safePrim.booleanOrNull ?: continue
        val reason = (obj["reason"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        return PathSafetyVerdict(approved = bool, reason = reason)
    }
    return null
}

//=========================================Path Resolution======================================================

/**
 * Result of resolving a [PathRequest] against top-level paths, separator-normalized
 * names, and unambiguous [SuperPath] children.
 */
internal data class ResolvedPathDispatch(
    val path: PathObject,
    val effectiveRequest: PathRequest,
    val repairRule: String? = null
)

private val PATH_SEPARATOR_REGEX = Regex("""[._\-/\s]+""")


/**
 * Normalizes a path name for unambiguous separator/case-insensitive matching.
 */
internal fun normalizePathIdentifier(name: String): String =
    name.trim().lowercase().replace(PATH_SEPARATOR_REGEX, "_")


/**
 * Look up a path by name, searching both normal paths and reserve paths.
 * Returns null if not found. Names are case-insensitive.
 */
internal fun PumpStation.resolvePath(name: String): PathObject?
{
    val lowerName = name.lowercase()
    return pathList[lowerName] ?: reservePaths[lowerName]
}


/**
 * Resolves a [PathRequest] using exact lookup first, then safe unambiguous fallbacks:
 * 1. Exact case-insensitive match on `pathList` / `reservePaths`.
 * 2. Trimmed separator-normalized match (`fs.write` / `fs-write` -> `fs_write`) when unique.
 * 3. Direct-to-[SuperPath] routing when exactly one contained child (or alias) matches.
 *    Routes *through* the owning [SuperPath] so visibility, stealth, and safety gates stay enforced.
 *
 * Never registers contained paths on `station.pathList`.
 *
 * @param request Dispatch request to resolve.
 * @return [ResolvedPathDispatch] when uniquely resolved, or null when unknown/ambiguous.
 */
internal fun PumpStation.resolvePathWithRepair(request: PathRequest): ResolvedPathDispatch?
{
    val rawName = request.pathName
    if(rawName.isBlank())
    {
        return null
    }

    // 1. Exact case-insensitive lookup.
    resolvePath(rawName)?.let { return ResolvedPathDispatch(it, request, null) }

    // 2. Unique separator/whitespace-normalized top-level match.
    val normalizedTarget = normalizePathIdentifier(rawName)
    val allTopLevel = (pathList.values + reservePaths.values).distinct()
    val topLevelMatches = allTopLevel.filter { normalizePathIdentifier(it.pathName) == normalizedTarget }
    if(topLevelMatches.size == 1)
    {
        val matched = topLevelMatches[0]
        return ResolvedPathDispatch(
            path = matched,
            effectiveRequest = request.copy(pathName = matched.pathName),
            repairRule = "normalized_path_name"
        )
    }

    if(topLevelMatches.size > 1)
    {
        return null
    }

    // 3. Unique direct-to-SuperPath routing (preserves visibility, stealth, and safety enforcement).
    val superPathCandidates = mutableListOf<Pair<SuperPath, PathObject>>()
    val visited = mutableSetOf<SuperPath>()

    fun scanSuperPath(sp: SuperPath)
    {
        if(!visited.add(sp))
        {
            return
        }

        for(child in sp.containedPaths)
        {
            if(child is SuperPath)
            {
                scanSuperPath(child)
            }

            else if(child.pathName.equals(rawName.trim(), ignoreCase = true) ||
                sp.getAliasesFor(child.pathName).any { it.equals(rawName.trim(), ignoreCase = true) }
            )
            {
                superPathCandidates.add(sp to child)
            }
        }
    }

    for(p in allTopLevel)
    {
        if(p is SuperPath)
        {
            scanSuperPath(p)
        }
    }

    if(superPathCandidates.isEmpty())
    {
        visited.clear()
        fun scanNormalized(sp: SuperPath)
        {
            if(!visited.add(sp))
            {
                return
            }

            for(child in sp.containedPaths)
            {
                if(child is SuperPath)
                {
                    scanNormalized(child)
                }

                else if(normalizePathIdentifier(child.pathName) == normalizedTarget ||
                    sp.getAliasesFor(child.pathName).any { normalizePathIdentifier(it) == normalizedTarget }
                )
                {
                    superPathCandidates.add(sp to child)
                }
            }
        }

        for(p in allTopLevel)
        {
            if(p is SuperPath)
            {
                scanNormalized(p)
            }
        }
    }

    if(superPathCandidates.size == 1)
    {
        val (owner, child) = superPathCandidates[0]
        val wrappedInput = kotlinx.serialization.json.buildJsonObject {
            put("op", kotlinx.serialization.json.JsonPrimitive("invoke"))
            put("pathName", kotlinx.serialization.json.JsonPrimitive(child.pathName))
            put("args", request.inputData)
        }
        return ResolvedPathDispatch(
            path = owner,
            effectiveRequest = request.copy(
                pathName = owner.pathName,
                inputData = wrappedInput
            ),
            repairRule = "routed_direct_to_superpath"
        )
    }

    return null
}


/**
 * Suggests up to [maxSuggestions] visible path names closest to [unknownName]
 * using normalized token overlap and edit distance.
 */
internal fun PumpStation.suggestSimilarPathNames(unknownName: String, maxSuggestions: Int = 3): List<String>
{
    val query = normalizePathIdentifier(unknownName)
    if(query.isBlank())
    {
        return emptyList()
    }

    val candidates = LinkedHashSet<String>()
    candidates.addAll(getVisiblePathNames())
    for(sp in visibleSuperPaths())
    {
        for(child in sp.getVisiblePaths(this))
        {
            candidates.add(child.pathName)
        }
    }

    val maxAllowedDistance = maxOf(2, query.length / 2)
    return candidates
        .map { candidate ->
            val norm = normalizePathIdentifier(candidate)
            val dist = levenshteinDistance(query, norm)
            val sharesPrefix = norm.startsWith(query.take(3)) || query.startsWith(norm.take(3))
            Triple(candidate, dist, sharesPrefix)
        }
        .filter { (_, dist, sharesPrefix) -> dist <= maxAllowedDistance || sharesPrefix }
        .sortedWith(compareBy<Triple<String, Int, Boolean>> { it.second }.thenByDescending { it.third }.thenBy { it.first })
        .take(maxSuggestions)
        .map { it.first }
}

//=========================================Context Fill Ratio==================================================

/**
 * Estimate the current context window fill ratio. Returns 0.0 if no budget is set.
 * This is a rough estimate based on serialized sizes; exact token counting happens
 * inside the pipes themselves.
 */
internal fun PumpStation.contextFillRatio(): Double
{
    val historySize = turnHistory.history.sumOf { it.content.approximateContextSize() }
    val contentSize = taskState.latestContent?.approximateContextSize() ?: 0L
    val totalSize = historySize + contentSize
    val maxSize = (tokenBudgetSettings?.contextWindowSize ?: 100_000).toLong() * 4  // rough bytes/token
    return if (maxSize == 0L) 0.0 else (totalSize.toDouble() / maxSize)
}

/** Estimates serialized text and raw binary payload size for context-pressure checks. */
internal fun MultimodalContent.approximateContextSize(): Long
{
    val serializedSize = toString().toByteArray(Charsets.UTF_8).size.toLong()
    val rawBinarySize = binaryContent.sumOf { binary ->
        (binary as? BinaryContent.Bytes)?.data?.size?.toLong() ?: 0L
    }
    return serializedSize + rawBinarySize
}

//=========================================Error Ratio=========================================================

/**
 * Compute the current error ratio: failed path calls / total path calls.
 * Returns 0.0 if no path calls have been made.
 */
internal fun PumpStation.computeErrorRatio(): Double
{
    val windowOutcomes = snapshotRecentPathOutcomes()
    if(windowOutcomes.isNotEmpty())
    {
        return windowOutcomes.count { !it }.toDouble() / windowOutcomes.size
    }

    val total = pathCallCounts.values.sum()
    if (total == 0) return 0.0
    val failed = taskState.lastError?.let { 1 } ?: 0
    return failed.toDouble() / total
}

//=========================================Prompt Composition==================================================

/**
 * Resolves the `{entryUserPrompt}` placeholder inside default PumpStation system prompts.
 * When [entryUserPrompt] is blank, replaces `"The original task is: {entryUserPrompt}"` with
 * a pointer to the first user message in conversation history instead of emitting a dangling
 * empty label or forcing callers to invent a misleading placeholder sentence.
 */
private fun PumpStation.applyEntryUserPromptPlaceholder(template: String): String
{
    if(entryUserPrompt.isNotBlank())
    {
        return template.replace("{entryUserPrompt}", entryUserPrompt)
    }

    return template
        .replace(
            "The original task is: {entryUserPrompt}",
            "The original task is the first user message in the conversation history below."
        )
        .replace("{entryUserPrompt}", "")
}

/**
 * Build the system prompt for the judge agent. Composes personality, role framing,
 * systemTask, userGuidelines, and entryUserPrompt into a layered prompt.
 */
internal fun PumpStation.buildJudgeSystemPrompt(): String
{
    val basePrompt = applyEntryUserPromptPlaceholder(DEFAULT_JUDGE_PROMPT)
    val composition = buildString {
        if (personality.isNotBlank()) append("Personality: $personality\n")
        if (systemTask.isNotBlank()) append("System task: $systemTask\n")
        if (userGuidelines.isNotBlank()) append("User guidelines: $userGuidelines\n")
    }
    return basePrompt + "\n" + composition
}

/**
 * Build the system prompt for the dispatch agent. Same layered composition.
 */
internal fun PumpStation.buildDispatchSystemPrompt(): String
{
    val template = when (pathExecutionShapeInternal)
    {
        PathExecutionShape.SinglePath -> DEFAULT_DISPATCH_PROMPT
        PathExecutionShape.MultiPath -> DEFAULT_DISPATCH_PROMPT_MULTI
    }
    return applyEntryUserPromptPlaceholder(template)
        .replace("{personality}", personality)
        .replace("{systemTask}", systemTask)
        .replace("{userGuidelines}", userGuidelines)
}

/**
 * Build the system prompt for the goal agent.
 */
internal fun PumpStation.buildGoalSystemPrompt(): String
{
    return applyEntryUserPromptPlaceholder(DEFAULT_GOAL_PROMPT)
}

/**
 * Build the system prompt for the health monitor agent.
 */
internal fun PumpStation.buildHealthSystemPrompt(): String
{
    return applyEntryUserPromptPlaceholder(DEFAULT_HEALTH_PROMPT)
}

/**
 * Build the system prompt for the lorebook curator agent.
 */
internal fun PumpStation.buildLorebookSystemPrompt(): String
{
    return applyEntryUserPromptPlaceholder(DEFAULT_LOREBOOK_PROMPT)
}

internal fun PumpStation.buildJudgeFooter(): String = DEFAULT_JUDGE_FOOTER
internal fun PumpStation.buildDispatchFooter(): String = DEFAULT_DISPATCH_FOOTER

//=========================================Content Building=====================================================

/**
 * Build the MultimodalContent for the judge/dispatch shared input.
 * - text: turnSummary (if any) + role-specific question
 * - context.converseHistory: turnHistory (curated, agent-facing)
 * - context.loreBookKeys: current lorebook
 * - miniBank: current
 * - metadata: taskState, phase, turnIndex, etc.
 */
internal fun PumpStation.buildTurnContent(): MultimodalContent = buildTurnContent(turnHistory)

internal fun PumpStation.buildTurnContent(history: ConverseHistory): MultimodalContent
{
    val transportedHistory = when(historyTransportInternal)
    {
        com.TTT.Enums.PumpStationHistoryTransport.ContextOnly ->
        {
            val structured = ConverseHistory()
            val orig = taskState.originalInput
            val origText = orig?.text.orEmpty()
            val firstMatchesOriginal = history.history.firstOrNull()?.let {
                it.role == com.TTT.Context.ConverseRole.user && it.content.text == origText
            } == true
            if(orig != null && origText.isNotBlank() && !firstMatchesOriginal)
            {
                structured.history.add(
                    com.TTT.Context.ConverseData(
                        role = com.TTT.Context.ConverseRole.user,
                        content = orig
                    )
                )
            }

            if(turnSummary.isNotBlank())
            {
                structured.history.add(
                    com.TTT.Context.ConverseData(
                        role = com.TTT.Context.ConverseRole.harness,
                        content = MultimodalContent(text = "[TURN SUMMARY]\n$turnSummary\n[/TURN SUMMARY]")
                    )
                )
            }

            structured.history.addAll(history.history)
            structured
        }

        com.TTT.Enums.PumpStationHistoryTransport.TextAndContext -> history
        com.TTT.Enums.PumpStationHistoryTransport.TextOnly -> ConverseHistory()
    }
    val newContext = contextWindow.copy().apply {
        loreBookKeys = contextWindow.loreBookKeys.toMutableMap()
        contextElements = contextWindow.contextElements.toMutableList()
        converseHistory = transportedHistory
    }
    // Avoid appending a redundant dispatch nudge on Turn 0 when structured history contains only the
    // initial user message; otherwise ConverseHistoryMessageBuilder inserts a synthetic "Acknowledged."
    // assistant bridge between the user's request and "Select the next path to invoke.".
    val omitInitialDispatchNudge =
        taskState.phase == PumpStationPhase.Dispatch &&
            historyTransportInternal == com.TTT.Enums.PumpStationHistoryTransport.ContextOnly &&
            transportedHistory.history.size == 1 &&
            transportedHistory.history[0].role == com.TTT.Context.ConverseRole.user
    val turnText = if(omitInitialDispatchNudge) "" else buildUserMessageForTurn(history)
    val content = MultimodalContent(
        text = turnText,
        binaryContent = taskState.latestContent?.binaryContent ?: mutableListOf(),
        context = newContext,
        miniBankContext = miniBank,
        tools = taskState.latestContent?.tools ?: PcPRequest()
    )
    content.metadata.putAll(
        mutableMapOf<Any, Any>(
            "taskState" to taskState,
            "phase" to taskState.phase,
            "turnIndex" to taskState.turnIndex,
            "runId" to taskState.runId,
            "isInitialTurn" to (taskState.turnIndex == 0),
            "visiblePaths" to getVisiblePathNames()
        )
    )
    return content
}

internal const val ATTRIBUTED_PATH_RESULT_PREFIX = "[Path Result: "


/**
 * Returns true when [latestContent] is already represented in [history], matching
 * exact text, exact `asyncPathSeq` attribution metadata, or a formatted
 * `[Path Result: ...]\n<body>` harness entry (for restored histories without metadata).
 *
 * @param history Curated station turn history.
 * @param latestContent Current `taskState.latestContent` candidate.
 * @return True if injecting `[LATEST PRIOR AGENT OUTPUT]` would duplicate an entry in [history].
 */
internal fun isLatestContentInHistory(
    history: ConverseHistory,
    latestContent: MultimodalContent
): Boolean
{
    val latestText = latestContent.text
    val latestSeq = latestContent.metadata["asyncPathSeq"]
    val attributedSuffix = "\n$latestText"

    return history.history.any { entry ->
        val entryText = entry.content.text
        if(entryText == latestText)
        {
            return@any true
        }

        if(entry.role != ConverseRole.harness)
        {
            return@any false
        }

        if(latestSeq != null &&
            entry.content.metadata["asyncPathSeq"] == latestSeq &&
            entryText.endsWith(attributedSuffix)
        )
        {
            return@any true
        }

        entryText.startsWith(ATTRIBUTED_PATH_RESULT_PREFIX) &&
            entryText.endsWith(attributedSuffix) &&
            entryText.removeSuffix(attributedSuffix).endsWith("]")
    }
}


/**
 * Build dispatch input with optional latest-output placement and deduplication.
 *
 * @return Dispatch content assembled from the configured prompt controls.
 */
internal fun PumpStation.buildDispatchContent(): MultimodalContent
{
    val baseContent = buildTurnContent()
    val latestContent = taskState.latestContent
    val latestText = latestContent?.text.orEmpty()

    if(!latestContentInjectionEnabledInternal || latestContent == null || latestText.isBlank())
    {
        return baseContent
    }

    if(deduplicateLatestContentAgainstHistoryInternal &&
        isLatestContentInHistory(turnHistory, latestContent)
    )
    {
        return baseContent
    }

    val latestBlock = "[LATEST PRIOR AGENT OUTPUT]\n$latestText\n[/LATEST PRIOR AGENT OUTPUT]"
    val updatedText = insertBlockAroundHistory(baseContent.text, latestBlock, latestContentPositionInternal)

    return baseContent.copy(text = updatedText)
}

/**
 * Insert [block] into [text] at [position], relative to the conversation-history markers.
 *
 * Shared by the dispatch latest-output block and the gateway's injectable instruction so both
 * use identical marker handling and identical fallback when the markers are absent.
 *
 * @param text The assembled message text.
 * @param block The block to insert.
 * @param position Where the block lands relative to the history markers.
 * @return The text with the block inserted.
 */
internal fun insertBlockAroundHistory(
    text: String,
    block: String,
    position: PumpStationLatestContentPosition
): String
{
    val historyMarker = "[CONVERSATION HISTORY]"
    val historyEndMarker = "[/CONVERSATION HISTORY]"
    val historyStart = text.indexOf(historyMarker)
    val historyEnd = if(historyStart >= 0) text.indexOf(historyEndMarker, historyStart) else -1

    return when(position)
    {
        PumpStationLatestContentPosition.Prefix -> "$block\n\n$text"

        PumpStationLatestContentPosition.BeforeHistory ->
            if(historyStart >= 0) text.substring(0, historyStart) + block + "\n\n" + text.substring(historyStart)
            else text + "\n\n" + block

        PumpStationLatestContentPosition.AfterHistory ->
            if(historyEnd >= 0)
            {
                val insertionPoint = historyEnd + historyEndMarker.length
                text.substring(0, insertionPoint) + "\n\n" + block + text.substring(insertionPoint)
            }

            else text + "\n\n" + block

        PumpStationLatestContentPosition.Suffix -> text + "\n\n" + block
    }
}

/**
 * Collect gateway requests carried by [content] into the station's request registry.
 *
 * Called at each point where externally-authored content enters the harness: the station's
 * own input, path results, and DITL hook results.
 *
 * @param content The content to inspect.
 */
internal fun PumpStation.collectGatewayRequests(content: MultimodalContent?)
{
    content?.gatewayRequests?.forEach { gatewayService.request(it) }
}

/**
 * Build the user-message text for a turn. The system prompt carries
 * personality/systemTask/userGuidelines/entryUserPrompt; the user message
 * just carries the conversational content.
 */
internal fun PumpStation.buildUserMessageForTurn(): String = buildUserMessageForTurn(turnHistory)

internal fun PumpStation.buildUserMessageForTurn(history: ConverseHistory): String
{
    val isContextOnly = historyTransportInternal == com.TTT.Enums.PumpStationHistoryTransport.ContextOnly
    val originalInputPrefix = if(!isContextOnly)
    {
        taskState.originalInput?.text.orEmpty().let { if(it.isNotBlank()) "$it\n\n" else "" }
    }

    else ""
    val summaryPrefix = if(!isContextOnly && turnSummary.isNotBlank())
    {
        "[TURN SUMMARY]\n$turnSummary\n[/TURN SUMMARY]\n\n"
    }

    else ""
    val phaseQuestion = when(taskState.phase)
    {
        PumpStationPhase.Judge -> "Is the task complete? Decide based on the conversation history."
        PumpStationPhase.Dispatch -> "Select the next path to invoke."
        PumpStationPhase.GoalValidation -> "Verify the work was done."
        else -> ""
    }
    // Embed the conversation history into the user message text when not using
    // ContextOnly transport so text-only callers still receive it. Empty history
    // is skipped to keep the no-history case identical to the previous behavior.
    val historyBlock = if(!isContextOnly && history.history.isNotEmpty())
    {
        "\n\n[CONVERSATION HISTORY]\n" + serializeConverseHistory(history) + "\n[/CONVERSATION HISTORY]"
    }

    else ""
    return originalInputPrefix + summaryPrefix + phaseQuestion + historyBlock
}

/**
 * Build the goal-agent content using the configured history source and transport.
 *
 * @return Goal-validation content assembled with the selected history.
 */
internal fun PumpStation.buildGoalContent(): MultimodalContent = buildGoalContent(goalHistoryForValidation())

/**
 * Build the goal-agent content using an explicit history snapshot.
 *
 * @param history Explicit history override used by the no-goal post-goal path.
 * @return Goal-validation content assembled with [history].
 */
internal fun PumpStation.buildGoalContent(history: ConverseHistory): MultimodalContent
{
    val base = buildTurnContent(history)
    base.metadata["judgeVerdict"] = "isComplete=true"
    base.metadata["rawHistorySize"] = rawTurnHistory.history.size
    return base
}

/** Select the retained history configured for goal validation. */
private fun PumpStation.goalHistoryForValidation(): ConverseHistory
{
    return when(goalHistorySourceInternal)
    {
        com.TTT.Enums.PumpStationGoalHistorySource.Curated -> turnHistory
        com.TTT.Enums.PumpStationGoalHistorySource.Full -> rawTurnHistory
    }
}

/**
 * Build pruned-history input for the post-goal hook after goal validation passes.
 * Mirrors [buildTurnContent] with `postGoalInputShape = "prunedHistory"` metadata.
 */
internal fun PumpStation.buildPrunedHistoryContent(): MultimodalContent
{
    val base = buildTurnContent()
    base.metadata["postGoalInputShape"] = "prunedHistory"
    return base
}

//=========================================Error Messages======================================================

/**
 * Build an LLM-targeted error message for the given PumpStationError.
 * Format: natural language, concrete examples, available paths listed.
 */
internal fun PumpStation.buildLlmErrorMessage(
    error: PumpStationError,
    details: Map<String, Any>
): String
{
    return when (error)
    {
        PumpStationError.InvalidPathRequest -> buildInvalidPathRequestMessage(details)
        PumpStationError.UnknownPath -> buildUnknownPathMessage(details)
        PumpStationError.DispatchJsonRepairFailed -> buildRepairFailedMessage(details)
        PumpStationError.PathExecutionException -> buildPathExecutionExceptionMessage(details)
        else -> "[Harness Notice] Error: ${error.name}. Details: $details"
    }
}

internal fun PumpStation.buildInvalidPathRequestMessage(details: Map<String, Any>): String
{
    val output = details["output"] ?: "(no output)"
    val available = (details["availablePaths"] as? List<*>)?.joinToString(", ") ?: "(none)"
    val outputDetails = if (failurePolicy.retainRejectedDispatchOutputInTurnHistory)
    {
        "Output: $output"
    }
    else
    {
        "The rejected dispatch output was omitted from this agent-facing notice."
    }
    return """
[Harness Notice] Your dispatch output was not a valid PathRequest.

What you did: Returned output that doesn't match the PathRequest schema.
$outputDetails

Available paths: $available

What to do instead: Return a PathRequest JSON object matching this schema:
{
  "pathName": "the exact path name from the list above",
  "inputData": { ... path-specific input fields ... }
}
""".trimIndent()
}

/**
 * Build the [Harness Notice] message for a malformed dispatch-emitted
 * `pathSchema`. Used when [PumpStation.buildPathInput] detects that the
 * dispatch LLM emitted a non-empty `pathSchema` that fails
 * [kotlinx.serialization.json.Json.parseToJsonElement] as a JSON object — the
 * dispatch-emitted schema is treated as garbage and the path's own canonical
 * [com.TTT.Pipeline.PathObject.pathSchema] is used instead. The notice
 * teaches the next dispatch LLM to leave the field blank (or return a valid
 * JSON object) instead of leaking the literal schema string into the path
 * LLM's prompt.
 *
 * Format mirrors [buildInvalidPathRequestMessage]: natural language, no JSON
 * schema rewrite (the LLM doesn't need to regenerate the schema, only stop
 * producing garbage when it can't form one).
 *
 * @param details expects keys: `pathName` (the path the dispatch selected),
 * `output` (the raw dispatch pathSchema text we tried to deserialize).
 */
internal fun PumpStation.buildPathSchemaFallbackMessage(details: Map<String, Any>): String
{
    val pathName = details["pathName"] ?: "(unknown)"
    val output = details["output"] ?: "(no output)"
    val outputDetails = if (failurePolicy.retainRejectedDispatchOutputInTurnHistory)
    {
        "What you did: Returned `pathSchema` as: $output"
    }
    else
    {
        "The rejected `pathSchema` value was omitted from this agent-facing notice."
    }
    return """
[Harness Notice] Your dispatch output's pathSchema did not deserialize as a valid PathRequest JSON object.

$outputDetails
Why it's a problem: The path LLM would receive this literal string as its prompt and research it instead of the topic.
What to do instead: Return a pathName in your dispatch JSON. Leave `pathSchema` blank or return it as a valid JSON object. The path's own `pathSchema` (defined on the path at registration time) is the canonical source of truth and will be used as the authoritative schema for path "$pathName".
""".trimIndent()
}

internal fun PumpStation.buildUnknownPathMessage(details: Map<String, Any>): String
{
    val pathName = details["pathName"] ?: "(unknown)"
    val available = (details["availablePaths"] as? List<*>)?.joinToString(", ") ?: "(none)"
    val suggestions = (details["suggestions"] as? List<*>)
        ?.mapNotNull { it?.toString()?.takeIf { s -> s.isNotBlank() } }
        .orEmpty()
    val suggestionLine = if(suggestions.isNotEmpty())
    {
        "\nDid you mean: ${suggestions.joinToString(", ")}?"
    }

    else
    {
        ""
    }
    return """
[Harness Notice] You called a path that doesn't exist: "$pathName".$suggestionLine

Available paths: $available

What to do instead: Pick a path from the list above and call it correctly. If no path matches your intent, return {"pathName": "", "inputData": {}} to end your turn without calling a path.
""".trimIndent()
}

internal fun PumpStation.buildRepairFailedMessage(details: Map<String, Any>): String
{
    val attempts = details["attempts"] ?: "multiple"
    return """
[Harness Notice] Your dispatch output could not be parsed as valid JSON, and $attempts repair attempts failed.

What to do instead: Return ONLY a JSON object matching the PathRequest schema. No prose, no markdown, no explanation — just the JSON.
""".trimIndent()
}

internal fun PumpStation.buildPathExecutionExceptionMessage(details: Map<String, Any>): String
{
    val pathName = details["pathName"] ?: "(unknown)"
    val input = details["input"] ?: "(none)"
    val exception = details["exceptionMessage"] ?: "(no message)"
    return """
[Harness Notice] The path "$pathName" failed during execution.

What you did: Called "$pathName" with input: $input
Why it's a problem: The path threw an exception: "$exception"
What to do instead: You can:
1. Retry with corrected input (if the exception suggests an input error)
2. Call a different path
3. Return {"pathName": "", "inputData": {}} to end your turn
""".trimIndent()
}

internal fun extractStructuredPathError(throwable: Throwable): PathStructuredError?
{
    var current: Throwable? = throwable
    var depth = 0
    while(current != null && depth < 16)
    {
        if(current is PathExecutionStructuredException)
        {
            return current.structuredError
        }

        current = current.cause
        depth++
    }

    return null
}

internal fun formatStructuredPathError(
    pathName: String,
    error: PathStructuredError
): String
{
    val resolvedPath = error.pathName?.takeIf { it.isNotBlank() } ?: pathName
    val guidance = if(error.retryable)
    {
        "You can retry with corrected input, call a different path, or adjust your approach."
    }

    else
    {
        "Do not retry this exact action. Use a different approach or proceed without it."
    }

    val detailsLine = if(error.details.isNotEmpty())
    {
        "\nDetails: ${error.details.entries.joinToString(", ") { (k, v) -> "$k=$v" }}"
    }

    else ""

    return """
[Harness Notice] Path "$resolvedPath" failed (${error.code}): ${error.message}$detailsLine
$guidance
""".trimIndent()
}
