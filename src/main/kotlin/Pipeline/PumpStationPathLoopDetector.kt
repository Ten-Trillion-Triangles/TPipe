package com.TTT.Pipeline

import com.TTT.Pipe.BinaryContent
import com.TTT.Pipe.MultimodalContent
import java.security.MessageDigest


/**
 * Deterministic, bounded-memory path-call loop detector owned by [PumpStation].
 *
 * Observes [PumpStationEvent] traffic (`PathStarted`, `SuperPathRouted`, `PathCompleted`,
 * `PathFailed`) to correlate outer paths, resolved [SuperPath] inner tools, normalized
 * input hashes, and multimodal output hashes (including [BinaryContent] payloads so
 * visually distinct screenshots never collide). Evaluates four complementary loop
 * patterns:
 * - [PathLoopKind.IdenticalCall]: repeated identical `(effectivePathName, inputHash)` calls
 *   within a sliding window without intervening progress mutations.
 * - [PathLoopKind.RepeatingCycle]: consecutive repeating cycles of length `2..maxCycleLength`
 *   with matching `(effectivePathName, inputHash, outputHash)` signatures.
 * - [PathLoopKind.OutputStagnation]: consecutive calls to the same effective path returning
 *   identical non-empty output (even with slightly varying arguments).
 * - [PathLoopKind.ConsecutiveSameOuterPath]: optional soft streak on the same outer path.
 *
 * Thread-safe via an internal monitor lock so concurrent MultiPath coroutines and
 * [PumpStation.runHealthCheckPhase] can safely observe and evaluate without blocking I/O.
 */
internal class PumpStationPathLoopDetector
{
    private data class PendingCall(
        val outerPathName: String,
        var effectivePathName: String,
        val inputHash: String,
        val inputPreview: String
    )

    private data class PathCallObservation(
        val turnIndex: Int,
        val outerPathName: String,
        val effectivePathName: String,
        val inputHash: String,
        val outputHash: String,
        val hasNonEmptyOutput: Boolean,
        val succeeded: Boolean,
        val inputPreview: String,
        val outputPreview: String,
        val mutationEpoch: Int
    )

    private val lock = Any()
    private val pendingByOuterPath = HashMap<String, ArrayDeque<PendingCall>>()
    private val observations = ArrayDeque<PathCallObservation>()

    private var mutationEpoch: Int = 0
    private var lastTriggerTurn: Int = Int.MIN_VALUE / 2
    private var lastTriggerKey: String? = null

    //================================================================================
    // Event ingestion & lifecycle
    //================================================================================

    /**
     * Resets all in-flight call tracking, observation history, progress epoch, and cooldowns.
     */
    fun reset()
    {
        synchronized(lock) {
            pendingByOuterPath.clear()
            observations.clear()
            mutationEpoch = 0
            lastTriggerTurn = Int.MIN_VALUE / 2
            lastTriggerKey = null
        }
    }

    /**
     * Ingests a [PumpStationEvent] into the bounded observation buffer.
     *
     * @param event Event emitted through [PumpStation.emitEvent].
     * @param config Active [PumpStationPathLoopDetectionConfig], or null when disabled.
     * @return Effective tool name resolved for completed/failed events when available, or null.
     */
    fun observe(event: PumpStationEvent, config: PumpStationPathLoopDetectionConfig?): String?
    {
        if(config == null) return null

        synchronized(lock) {
            when(event)
            {
                is PathStarted ->
                {
                    val normalizedInput = normalizeWhitespace(event.inputPreview.orEmpty())
                    val hash = hashString(normalizedInput)
                    val queue = pendingByOuterPath.getOrPut(event.pathName) { ArrayDeque() }
                    queue.addLast(
                        PendingCall(
                            outerPathName = event.pathName,
                            effectivePathName = event.pathName,
                            inputHash = hash,
                            inputPreview = normalizedInput.take(MAX_PREVIEW_CHARS)
                        )
                    )
                    return null
                }

                is SuperPathRouted ->
                {
                    val effective = if(!event.targetPathName.isNullOrBlank())
                    {
                        "${event.superPathName}/${event.targetPathName}"
                    }

                    else
                    {
                        "${event.superPathName}:${event.op}"
                    }

                    val queue = pendingByOuterPath[event.superPathName]
                    val match = queue?.firstOrNull { it.effectivePathName == event.superPathName }
                        ?: queue?.lastOrNull()
                    if(match != null)
                    {
                        match.effectivePathName = effective
                    }

                    return null
                }

                is PathCompleted ->
                {
                    val pending = popPendingLocked(event.pathName)
                    val effectiveName = pending?.effectivePathName ?: event.pathName
                    val inputHash = pending?.inputHash ?: "0"
                    val inputPreview = pending?.inputPreview.orEmpty()

                    if(matchesPathSet(event.pathName, effectiveName, config.progressResetPaths))
                    {
                        mutationEpoch++
                    }

                    val (outputHash, hasOutput, outputPreview) = fingerprintMultimodalOutput(event.result)
                    appendObservationLocked(
                        PathCallObservation(
                            turnIndex = event.turnIndex,
                            outerPathName = event.pathName,
                            effectivePathName = effectiveName,
                            inputHash = inputHash,
                            outputHash = outputHash,
                            hasNonEmptyOutput = hasOutput,
                            succeeded = true,
                            inputPreview = inputPreview,
                            outputPreview = outputPreview,
                            mutationEpoch = mutationEpoch
                        )
                    )
                    return effectiveName
                }

                is PathFailed ->
                {
                    val pending = popPendingLocked(event.pathName)
                    val effectiveName = pending?.effectivePathName ?: event.pathName
                    val inputHash = pending?.inputHash ?: "0"
                    val inputPreview = pending?.inputPreview.orEmpty()
                    val errorText = normalizeWhitespace(event.errorMessage ?: event.error.name)

                    appendObservationLocked(
                        PathCallObservation(
                            turnIndex = event.turnIndex,
                            outerPathName = event.pathName,
                            effectivePathName = effectiveName,
                            inputHash = inputHash,
                            outputHash = hashString("FAIL:$errorText"),
                            hasNonEmptyOutput = errorText.isNotBlank(),
                            succeeded = false,
                            inputPreview = inputPreview,
                            outputPreview = errorText.take(MAX_PREVIEW_CHARS),
                            mutationEpoch = mutationEpoch
                        )
                    )
                    return effectiveName
                }

                else -> return null
            }
        }
    }

    //================================================================================
    // Loop evaluation
    //================================================================================

    /**
     * Evaluates recent observations against [config] and returns a [PathLoopSignal] if
     * an active loop pattern exceeds configured thresholds outside cooldown.
     *
     * @param currentTurnIndex Current [PumpStationTaskState.turnIndex].
     * @param config Active [PumpStationPathLoopDetectionConfig].
     * @return Detected [PathLoopSignal], or null if healthy or within cooldown.
     */
    fun evaluate(currentTurnIndex: Int, config: PumpStationPathLoopDetectionConfig): PathLoopSignal?
    {
        synchronized(lock) {
            if(observations.isEmpty()) return null

            val candidate = detectIdenticalCallLocked(config)
                ?: detectRepeatingCycleLocked(config)
                ?: detectOutputStagnationLocked(config)
                ?: detectConsecutiveSameOuterPathLocked(config)
                ?: return null

            if(currentTurnIndex - lastTriggerTurn < config.minTurnsBetweenTriggers &&
                candidate.triggerKey == lastTriggerKey
            )
            {
                return null
            }

            lastTriggerTurn = currentTurnIndex
            lastTriggerKey = candidate.triggerKey
            return candidate
        }
    }

    //================================================================================
    // Internal rule evaluators
    //================================================================================

    private fun detectIdenticalCallLocked(config: PumpStationPathLoopDetectionConfig): PathLoopSignal?
    {
        val threshold = config.maxIdenticalCalls?.takeIf { it >= 2 } ?: return null
        val windowSize = config.identicalCallWindow.coerceAtLeast(threshold)
        val window = observations.takeLast(windowSize)
        if(window.size < threshold) return null

        val grouped = window
            .filter { !matchesPathSet(it.outerPathName, it.effectivePathName, config.exemptPaths) }
            .groupBy { Triple(it.effectivePathName, it.inputHash, it.mutationEpoch) }

        val match = grouped.entries
            .filter { it.value.size >= threshold }
            .maxByOrNull { it.value.last().turnIndex }
            ?: return null

        val (triple, hits) = match
        val sample = hits.last()
        val key = "identical_call:${triple.first}:${triple.second}:${triple.third}"
        return PathLoopSignal(
            kind = PathLoopKind.IdenticalCall,
            triggerReason = "path_loop:identical_call",
            triggerKey = key,
            effectivePathNames = listOf(triple.first),
            repeatCount = hits.size,
            cycleLength = 1,
            sampleInputPreview = sample.inputPreview.ifBlank { null },
            sampleOutputPreview = sample.outputPreview.ifBlank { null },
            summary = "'${triple.first}' called ${hits.size}x with identical arguments in last ${window.size} calls"
        )
    }

    private fun detectRepeatingCycleLocked(config: PumpStationPathLoopDetectionConfig): PathLoopSignal?
    {
        val minRepeats = config.maxCycleRepeats?.takeIf { it >= 2 } ?: return null
        val maxLen = config.maxCycleLength.coerceAtLeast(2)
        val list = observations.toList()

        for(cycleLen in 2..maxLen)
        {
            val needed = cycleLen * minRepeats
            if(list.size < needed) continue

            val tail = list.subList(list.size - needed, list.size)
            val referenceBlock = tail.subList(tail.size - cycleLen, tail.size)

            // Skip cycles made exclusively of exempt polling/wait paths.
            val hasNonExempt = referenceBlock.any { obs ->
                !matchesPathSet(obs.outerPathName, obs.effectivePathName, config.exemptPaths)
            }
            if(!hasNonExempt) continue

            // Skip if all elements in the reference block are the exact same call signature
            // (IdenticalCall handles period-1 loops with a more specific signal).
            val distinctInBlock = referenceBlock.map { Triple(it.effectivePathName, it.inputHash, it.outputHash) }.toSet()
            if(distinctInBlock.size < 2) continue

            var allBlocksMatch = true
            for(blockIdx in 0 until minRepeats - 1)
            {
                val offset = blockIdx * cycleLen
                for(pos in 0 until cycleLen)
                {
                    val a = tail[offset + pos]
                    val b = referenceBlock[pos]
                    if(a.effectivePathName != b.effectivePathName ||
                        a.inputHash != b.inputHash ||
                        a.outputHash != b.outputHash ||
                        a.mutationEpoch != b.mutationEpoch
                    )
                    {
                        allBlocksMatch = false
                        break
                    }
                }

                if(!allBlocksMatch) break
            }

            if(allBlocksMatch)
            {
                val names = referenceBlock.map { it.effectivePathName }
                val sigKey = referenceBlock.joinToString("|") { "${it.effectivePathName}:${it.inputHash}:${it.outputHash}" }
                val epoch = referenceBlock.last().mutationEpoch
                val key = "repeating_cycle:$cycleLen:$epoch:$sigKey"
                val chain = names.joinToString(" -> ")
                return PathLoopSignal(
                    kind = PathLoopKind.RepeatingCycle,
                    triggerReason = "path_loop:repeating_cycle",
                    triggerKey = key,
                    effectivePathNames = names,
                    repeatCount = minRepeats,
                    cycleLength = cycleLen,
                    sampleInputPreview = referenceBlock.last().inputPreview.ifBlank { null },
                    sampleOutputPreview = referenceBlock.last().outputPreview.ifBlank { null },
                    summary = "Cycle [$chain] repeated ${minRepeats}x consecutively with identical inputs and outputs"
                )
            }
        }

        return null
    }

    private fun detectOutputStagnationLocked(config: PumpStationPathLoopDetectionConfig): PathLoopSignal?
    {
        val threshold = config.maxConsecutiveSameOutput?.takeIf { it >= 2 } ?: return null
        if(observations.size < threshold) return null

        val tail = observations.takeLast(threshold)
        val anchor = tail.last()
        if(!anchor.hasNonEmptyOutput) return null
        if(matchesPathSet(anchor.outerPathName, anchor.effectivePathName, config.exemptPaths)) return null

        val allMatch = tail.all { obs ->
            obs.effectivePathName == anchor.effectivePathName &&
                obs.outputHash == anchor.outputHash &&
                obs.mutationEpoch == anchor.mutationEpoch &&
                obs.hasNonEmptyOutput
        }
        if(!allMatch) return null

        val key = "output_stagnation:${anchor.effectivePathName}:${anchor.outputHash}:${anchor.mutationEpoch}"
        return PathLoopSignal(
            kind = PathLoopKind.OutputStagnation,
            triggerReason = "path_loop:output_stagnation",
            triggerKey = key,
            effectivePathNames = listOf(anchor.effectivePathName),
            repeatCount = threshold,
            cycleLength = 1,
            sampleInputPreview = anchor.inputPreview.ifBlank { null },
            sampleOutputPreview = anchor.outputPreview.ifBlank { null },
            summary = "'${anchor.effectivePathName}' returned identical output ${threshold}x consecutively"
        )
    }

    private fun detectConsecutiveSameOuterPathLocked(config: PumpStationPathLoopDetectionConfig): PathLoopSignal?
    {
        val threshold = config.maxConsecutiveSameOuterPath?.takeIf { it >= 2 } ?: return null
        if(observations.size < threshold) return null

        val tail = observations.takeLast(threshold)
        val anchor = tail.last()
        if(matchesPathSet(anchor.outerPathName, anchor.effectivePathName, config.exemptPaths)) return null

        val allMatch = tail.all { obs ->
            obs.outerPathName == anchor.outerPathName &&
                !matchesPathSet(obs.outerPathName, obs.effectivePathName, config.exemptPaths)
        }
        if(!allMatch) return null

        val distinctEffective = tail.map { it.effectivePathName }.distinct()
        val key = "consecutive_outer_path:${anchor.outerPathName}:${anchor.mutationEpoch}"
        return PathLoopSignal(
            kind = PathLoopKind.ConsecutiveSameOuterPath,
            triggerReason = "path_loop:consecutive_outer_path",
            triggerKey = key,
            effectivePathNames = distinctEffective,
            repeatCount = threshold,
            cycleLength = 1,
            sampleInputPreview = anchor.inputPreview.ifBlank { null },
            sampleOutputPreview = anchor.outputPreview.ifBlank { null },
            summary = "Outer path '${anchor.outerPathName}' called ${threshold}x consecutively"
        )
    }

    //================================================================================
    // Internal helpers
    //================================================================================

    private fun popPendingLocked(outerPathName: String): PendingCall?
    {
        val queue = pendingByOuterPath[outerPathName] ?: return null
        if(queue.isEmpty()) return null
        return queue.removeFirst()
    }

    private fun appendObservationLocked(observation: PathCallObservation)
    {
        if(observations.size >= MAX_OBSERVATIONS)
        {
            observations.removeFirst()
        }

        observations.addLast(observation)
    }

    companion object
    {
        private const val MAX_OBSERVATIONS = 32
        private const val MAX_PREVIEW_CHARS = 160
        private val WHITESPACE_REGEX = Regex("""\s+""")

        /**
         * Builds a default concise steering hint when [PathLoopAction.SteerDirectly] fires
         * without a custom [PumpStationPathLoopDetectionConfig.directSteeringHintBuilder].
         *
         * @param signal Detected [PathLoopSignal].
         * @return Bounded advisory text suitable for append-only `BeforeDispatch` steering.
         */
        internal fun defaultDirectSteeringHint(signal: PathLoopSignal): String
        {
            val pathsLabel = signal.effectivePathNames.distinct().joinToString(", ")
            return "[HARNESS LOOP ADVISORY] ${signal.summary}. " +
                "Stop repeating the same call sequence ($pathsLabel); inspect current state, " +
                "change strategy, or advance to the next step."
        }

        internal fun matchesPathSet(outerPathName: String, effectivePathName: String, patterns: Set<String>): Boolean
        {
            if(patterns.isEmpty()) return false
            val outerLower = outerPathName.lowercase()
            val effectiveLower = effectivePathName.lowercase()
            for(pattern in patterns)
            {
                val p = pattern.lowercase()
                if(outerLower == p || effectiveLower == p || effectiveLower.endsWith("/$p"))
                {
                    return true
                }
            }

            return false
        }

        internal fun normalizeWhitespace(raw: String): String =
            raw.replace(WHITESPACE_REGEX, " ").trim()

        private fun hashString(value: String): String
        {
            val digest = MessageDigest.getInstance("SHA-256")
            val bytes = digest.digest(value.toByteArray(Charsets.UTF_8))
            return bytes.take(8).joinToString("") { "%02x".format(it) }
        }

        /**
         * Computes a stable output fingerprint covering both normalized text and any
         * attached [BinaryContent] payloads so visually distinct screenshots do not collide.
         */
        private fun fingerprintMultimodalOutput(content: MultimodalContent?): Triple<String, Boolean, String>
        {
            if(content == null) return Triple("empty", false, "")

            val normalizedText = normalizeWhitespace(content.text)
            val binaries = content.binaryContent
            val hasOutput = normalizedText.isNotBlank() || binaries.isNotEmpty()
            if(!hasOutput) return Triple("empty", false, "")

            val digest = MessageDigest.getInstance("SHA-256")
            digest.update(normalizedText.toByteArray(Charsets.UTF_8))
            digest.update(0.toByte())

            for(item in binaries)
            {
                when(item)
                {
                    is BinaryContent.Bytes ->
                    {
                        digest.update("B:${item.mimeType}:${item.data.size}:".toByteArray(Charsets.UTF_8))
                        digest.update(item.data)
                    }

                    is BinaryContent.Base64String ->
                    {
                        digest.update("S:${item.mimeType}:${item.data.length}:".toByteArray(Charsets.UTF_8))
                        digest.update(item.data.toByteArray(Charsets.UTF_8))
                    }

                    is BinaryContent.CloudReference ->
                    {
                        digest.update("C:${item.mimeType}:${item.uri}".toByteArray(Charsets.UTF_8))
                    }

                    is BinaryContent.TextDocument ->
                    {
                        digest.update("T:${item.mimeType}:".toByteArray(Charsets.UTF_8))
                        digest.update(item.content.toByteArray(Charsets.UTF_8))
                    }
                }

                digest.update(0.toByte())
            }

            val hash = digest.digest().take(8).joinToString("") { "%02x".format(it) }
            val preview = if(binaries.isNotEmpty())
            {
                val mediaTag = "[+${binaries.size} binary]"
                if(normalizedText.isBlank()) mediaTag else "${normalizedText.take(MAX_PREVIEW_CHARS - mediaTag.length - 1)} $mediaTag"
            }

            else
            {
                normalizedText.take(MAX_PREVIEW_CHARS)
            }

            return Triple(hash, true, preview)
        }
    }
}
