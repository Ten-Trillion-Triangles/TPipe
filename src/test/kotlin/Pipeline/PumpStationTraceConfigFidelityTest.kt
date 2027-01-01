package com.TTT.Pipeline

import com.TTT.Context.ConverseRole
import com.TTT.Context.LoreBook
import com.TTT.Debug.PipeTracer
import com.TTT.Debug.TraceConfig
import com.TTT.Debug.TraceDetailLevel
import com.TTT.Debug.TraceEventType
import com.TTT.Debug.TraceFormat
import com.TTT.Debug.TraceVisualizer
import com.TTT.Debug.TracingBuilder
import com.TTT.Enums.PumpStationForceTarget
import com.TTT.Pipe.BinaryContent
import com.TTT.Pipe.MultimodalContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/**
 * Comprehensive fidelity & adversarial tests for [PumpStation] tracing configuration:
 *  - [TraceConfig.detailLevel] filtering (MINIMAL / NORMAL / VERBOSE / DEBUG)
 *  - [TraceConfig.includeContext] gating of both content/previews and immutable context snapshots
 *  - [TraceConfig.includeMetadata] structural-key preservation vs full metadata
 *  - [TraceConfig.enabled] = false and [PumpStation.disableTracing] lifecycle + child Pipeline propagation
 *  - [TraceVisualizer] HTML rendering across the entire matrix, content fallback, Context Snapshot UI,
 *    null-header elimination, and XSS escaping
 */
class PumpStationTraceConfigFidelityTest
{
    private fun emitRepresentativeEventSuite(station: PumpStation, runId: String)
    {
        station.contextWindow.loreBookKeys["alpha"] = LoreBook().apply {
            key = "alpha"
            value = "Lorebook fact for turn 0"
            weight = 10
        }
        station.contextWindow.contextElements.add("System note #1")
        station.turnHistory.add(ConverseRole.user, MultimodalContent(text = "Original user request"))

        // STANDARD (with originalInputPreview gated by content capture)
        station.tracePumpStationEvent(
            HarnessStarted(
                runId = runId,
                turnIndex = 0,
                originalInput = MultimodalContent(text = "SECRET_ORIGINAL_INPUT")
            )
        )
        // DETAILED (phase start)
        station.tracePumpStationEvent(JudgeStarted(runId = runId, turnIndex = 0))
        // STANDARD (tokens + content/reasoning)
        station.tracePumpStationEvent(
            JudgeCompleted(
                runId = runId,
                turnIndex = 0,
                isComplete = false,
                shouldTerminate = false,
                result = MultimodalContent(
                    text = "SECRET_JUDGE_TEXT",
                    modelReasoning = "SECRET_JUDGE_REASONING"
                ),
                inputTokens = 120,
                outputTokens = 30,
                totalTokens = 150
            )
        )
        // DETAILED
        station.tracePumpStationEvent(DispatchStarted(runId = runId, turnIndex = 0))
        // STANDARD (pathRequest preserved at NORMAL+, result/reasoning gated by content capture)
        station.tracePumpStationEvent(
            DispatchCompleted(
                runId = runId,
                turnIndex = 0,
                selectedPathName = "search",
                pathRequest = PathRequest(
                    pathName = "search",
                    pathSchema = """{"q":"tpipe"}""",
                    pathSelectionRationale = "need facts"
                ),
                result = MultimodalContent(
                    text = "SECRET_DISPATCH_TEXT",
                    modelReasoning = "SECRET_DISPATCH_REASONING"
                ),
                inputTokens = 200,
                outputTokens = 45,
                totalTokens = 245
            )
        )
        // STANDARD
        station.tracePumpStationEvent(
            PathSelected(runId = runId, turnIndex = 0, pathName = "search", riskLevel = PathRiskLevel.Low)
        )
        station.tracePumpStationEvent(
            PathStarted(runId = runId, turnIndex = 0, pathName = "search", riskLevel = PathRiskLevel.Low)
        )
        // STANDARD (tokens + content)
        station.tracePumpStationEvent(
            PathCompleted(
                runId = runId,
                turnIndex = 0,
                pathName = "search",
                riskLevel = PathRiskLevel.Low,
                result = MultimodalContent(
                    text = "SECRET_PATH_RESULT",
                    modelReasoning = "SECRET_PATH_REASONING"
                ),
                inputTokens = 80,
                outputTokens = 60,
                totalTokens = 140
            )
        )
        // STANDARD (envelope preserved at NORMAL+, contentPreview gated)
        station.tracePumpStationEvent(
            SteeringInjected(
                runId = runId,
                turnIndex = 0,
                phase = PumpStationPhase.Judge,
                boundaryPhase = PumpStationPausePhase.BeforeJudge,
                persistent = false,
                injectionId = "inj-steer-1",
                contentPreview = "SECRET_STEER_HINT"
            )
        )
        // STANDARD (envelope preserved at NORMAL+, contentPreview gated)
        station.tracePumpStationEvent(
            InterruptFired(
                runId = runId,
                turnIndex = 0,
                phase = PumpStationPhase.Dispatch,
                boundaryPhase = PumpStationPausePhase.BeforeDispatch,
                wasRewound = true,
                injectionId = "inj-int-1",
                contentPreview = "SECRET_INTERRUPT_HINT"
            )
        )
        // CRITICAL (count preserved, firstDroppedText gated)
        station.tracePumpStationEvent(
            InterruptOverflowDropped(
                runId = runId,
                turnIndex = 0,
                boundaryPhase = PumpStationPausePhase.BeforeJudge,
                droppedCount = 2,
                firstDroppedText = "SECRET_DROPPED_TEXT"
            )
        )
        // CRITICAL
        station.tracePumpStationEvent(
            PathFailed(
                runId = runId,
                turnIndex = 0,
                pathName = "search",
                riskLevel = PathRiskLevel.Low,
                error = PumpStationError.PathExecutionException,
                errorMessage = "boom"
            )
        )
        // DETAILED (GatewayEvaluated keeps reason & instruction at VERBOSE+)
        station.tracePumpStationEvent(
            GatewayEvaluated(
                runId = runId,
                turnIndex = 0,
                gatewayName = "reviewGate",
                stageName = "stage1",
                complete = false,
                reason = "needs tests",
                instruction = "run unit tests",
                parseFailed = false
            )
        )
        // INTERNAL (DEBUG only)
        station.tracePumpStationEvent(
            ForceSkipped(
                runId = runId,
                turnIndex = 0,
                target = PumpStationForceTarget.Lorebook,
                reason = "no_lorebook_agent"
            )
        )
        station.tracePumpStationEvent(
            GatewaySkipped(
                runId = runId,
                turnIndex = 0,
                gatewayName = "reviewGate",
                reason = "not_configured"
            )
        )
        // STANDARD (exitReason preserved, finalOutput gated)
        station.tracePumpStationEvent(
            HarnessCompleted(
                runId = runId,
                turnIndex = 0,
                exitReason = PumpStationExitReason.JudgeComplete,
                finalOutput = MultimodalContent(text = "SECRET_FINAL_OUTPUT")
            )
        )
    }

    @Test
    fun detailLevelStrictlyFiltersAcrossAllFourLevels()
    {
        val runMinimal = "ps-fidelity-minimal-${System.nanoTime()}"
        val runNormal = "ps-fidelity-normal-${System.nanoTime()}"
        val runVerbose = "ps-fidelity-verbose-${System.nanoTime()}"
        val runDebug = "ps-fidelity-debug-${System.nanoTime()}"

        fun runWith(runId: String, level: TraceDetailLevel): List<TraceEventType>
        {
            PipeTracer.clearTrace(runId)
            val station = PumpStation().enableTracing(TraceConfig(enabled = true, detailLevel = level))
            station.setRunIdForTest(runId)
            emitRepresentativeEventSuite(station, runId)
            return PipeTracer.getTrace(runId).map { it.eventType }
        }

        val minimal = runWith(runMinimal, TraceDetailLevel.MINIMAL)
        assertEquals(
            setOf(
                TraceEventType.PUMP_STATION_INTERRUPT_OVERFLOW_DROPPED,
                TraceEventType.PUMP_STATION_PATH_FAILED
            ),
            minimal.toSet(),
            "MINIMAL must emit ONLY CRITICAL events"
        )

        val normal = runWith(runNormal, TraceDetailLevel.NORMAL)
        assertTrue(TraceEventType.PUMP_STATION_STARTED in normal)
        assertTrue(TraceEventType.PUMP_STATION_JUDGE_COMPLETED in normal)
        assertTrue(TraceEventType.PUMP_STATION_DISPATCH_COMPLETED in normal)
        assertTrue(TraceEventType.PUMP_STATION_PATH_COMPLETED in normal)
        assertTrue(TraceEventType.PUMP_STATION_STEERING_INJECTED in normal)
        assertTrue(TraceEventType.PUMP_STATION_INTERRUPT_FIRED in normal)
        assertTrue(TraceEventType.PUMP_STATION_COMPLETED in normal)
        assertFalse(TraceEventType.PUMP_STATION_JUDGE_STARTED in normal, "NORMAL must filter DETAILED events")
        assertFalse(TraceEventType.PUMP_STATION_DISPATCH_STARTED in normal, "NORMAL must filter DETAILED events")
        assertFalse(TraceEventType.PUMP_STATION_GATEWAY_EVALUATED in normal, "NORMAL must filter DETAILED events")
        assertFalse(TraceEventType.PUMP_STATION_FORCE_SKIPPED in normal, "NORMAL must filter INTERNAL events")
        assertFalse(TraceEventType.PUMP_STATION_GATEWAY_SKIPPED in normal, "NORMAL must filter INTERNAL events")

        val verbose = runWith(runVerbose, TraceDetailLevel.VERBOSE)
        assertTrue(TraceEventType.PUMP_STATION_JUDGE_STARTED in verbose)
        assertTrue(TraceEventType.PUMP_STATION_DISPATCH_STARTED in verbose)
        assertTrue(TraceEventType.PUMP_STATION_GATEWAY_EVALUATED in verbose)
        assertFalse(TraceEventType.PUMP_STATION_FORCE_SKIPPED in verbose, "VERBOSE must filter INTERNAL events")
        assertFalse(TraceEventType.PUMP_STATION_GATEWAY_SKIPPED in verbose, "VERBOSE must filter INTERNAL events")

        val debug = runWith(runDebug, TraceDetailLevel.DEBUG)
        assertTrue(TraceEventType.PUMP_STATION_FORCE_SKIPPED in debug, "DEBUG must include INTERNAL events")
        assertTrue(TraceEventType.PUMP_STATION_GATEWAY_SKIPPED in debug, "DEBUG must include INTERNAL events")
        assertTrue(debug.size > verbose.size && verbose.size > normal.size && normal.size > minimal.size)
    }

    @Test
    fun contentAndPreviewLeakageIsPreventedAtMinimalNormalAndIncludeContextFalse()
    {
        val forbiddenSecrets = listOf(
            "SECRET_ORIGINAL_INPUT",
            "SECRET_JUDGE_TEXT",
            "SECRET_JUDGE_REASONING",
            "SECRET_DISPATCH_TEXT",
            "SECRET_DISPATCH_REASONING",
            "SECRET_PATH_RESULT",
            "SECRET_PATH_REASONING",
            "SECRET_STEER_HINT",
            "SECRET_INTERRUPT_HINT",
            "SECRET_DROPPED_TEXT",
            "SECRET_FINAL_OUTPUT"
        )

        val configs = listOf(
            "minimal" to TraceConfig(enabled = true, detailLevel = TraceDetailLevel.MINIMAL, includeContext = true),
            "normal" to TraceConfig(enabled = true, detailLevel = TraceDetailLevel.NORMAL, includeContext = true),
            "verbose-noctx" to TraceConfig(enabled = true, detailLevel = TraceDetailLevel.VERBOSE, includeContext = false),
            "debug-noctx" to TraceConfig(enabled = true, detailLevel = TraceDetailLevel.DEBUG, includeContext = false)
        )

        for ((label, cfg) in configs)
        {
            val runId = "ps-noleak-$label-${System.nanoTime()}"
            PipeTracer.clearTrace(runId)
            val station = PumpStation().enableTracing(cfg)
            station.setRunIdForTest(runId)
            emitRepresentativeEventSuite(station, runId)

            val trace = PipeTracer.getTrace(runId)
            assertTrue(trace.isNotEmpty(), "$label should emit events")
            for (ev in trace)
            {
                assertNull(ev.content, "$label must not attach TraceEvent.content on ${ev.eventType}")
                assertFalse("contentPreview" in ev.metadata, "$label must omit contentPreview on ${ev.eventType}")
                assertFalse("modelReasoning" in ev.metadata, "$label must omit modelReasoning on ${ev.eventType}")
                assertFalse("originalInputPreview" in ev.metadata, "$label must omit originalInputPreview")
                assertFalse("finalOutput" in ev.metadata, "$label must omit finalOutput")
                assertFalse("firstDroppedText" in ev.metadata, "$label must omit firstDroppedText")
            }

            val html = station.getTraceReport(TraceFormat.HTML)
            val json = station.getTraceReport(TraceFormat.JSON)
            for (secret in forbiddenSecrets)
            {
                assertFalse(html.contains(secret), "$label HTML leaked '$secret'")
                assertFalse(json.contains(secret), "$label JSON leaked '$secret'")
            }

            // Operational fields must still survive when includeMetadata = true
            if (cfg.detailLevel != TraceDetailLevel.MINIMAL)
            {
                val dispatch = trace.first { it.eventType == TraceEventType.PUMP_STATION_DISPATCH_COMPLETED }
                assertTrue((dispatch.metadata["pathRequest"] as? String)?.contains("need facts") == true)
                assertEquals(200, dispatch.metadata["inputTokens"])

                val steer = trace.first { it.eventType == TraceEventType.PUMP_STATION_STEERING_INJECTED }
                assertNotNull(steer.metadata["steering"])
            }
            if (cfg.detailLevel == TraceDetailLevel.VERBOSE || cfg.detailLevel == TraceDetailLevel.DEBUG)
            {
                val gateway = trace.first { it.eventType == TraceEventType.PUMP_STATION_GATEWAY_EVALUATED }
                assertEquals("needs tests", gateway.metadata["reason"])
                assertEquals("run unit tests", gateway.metadata["instruction"])
            }
        }
    }

    @Test
    fun contextSnapshotIsDeepCopiedImmutableAndJsonSerializable()
    {
        val runId = "ps-ctx-snapshot-${System.nanoTime()}"
        PipeTracer.clearTrace(runId)
        val station = PumpStation().enableTracing(
            TraceConfig(enabled = true, detailLevel = TraceDetailLevel.NORMAL, includeContext = true)
        )
        station.setRunIdForTest(runId)

        station.contextWindow.loreBookKeys["hero"] = LoreBook().apply {
            key = "hero"
            value = "Turn 0 lore value"
            weight = 5
            aliasKeys.add("protagonist")
        }
        station.contextWindow.contextElements.add("Turn 0 element")
        station.turnHistory.add(ConverseRole.user, MultimodalContent(text = "Turn 0 user message"))

        station.tracePumpStationEvent(HarnessStarted(runId = runId, turnIndex = 0, originalInput = null))

        // Mutate live station state aggressively after Turn 0 event was traced
        station.contextWindow.loreBookKeys["hero"]!!.value = "MUTATED Turn 1 lore value"
        station.contextWindow.loreBookKeys["hero"]!!.aliasKeys.add("mutated-alias")
        station.contextWindow.contextElements[0] = "MUTATED element"
        station.contextWindow.contextElements.add("Turn 1 element")
        station.turnHistory.history[0].content.text = "MUTATED Turn 0 message"
        station.turnHistory.add(ConverseRole.assistant, MultimodalContent(text = "Turn 1 reply"))

        station.tracePumpStationEvent(
            HarnessCompleted(runId = runId, turnIndex = 1, exitReason = PumpStationExitReason.JudgeComplete, finalOutput = null)
        )

        val trace = PipeTracer.getTrace(runId)
        assertEquals(2, trace.size)

        val snap0 = trace[0].contextSnapshot
        val snap1 = trace[1].contextSnapshot
        assertNotNull(snap0, "NORMAL + includeContext=true must capture contextSnapshot")
        assertNotNull(snap1)

        // Turn 0 snapshot must be untouched by Turn 1 mutations
        assertEquals("Turn 0 lore value", snap0!!.loreBookKeys["hero"]?.value)
        assertEquals(listOf("protagonist"), snap0.loreBookKeys["hero"]?.aliasKeys)
        assertEquals(listOf("Turn 0 element"), snap0.contextElements)
        assertEquals(1, snap0.converseHistory.history.size)
        assertEquals("Turn 0 user message", snap0.converseHistory.history[0].content.text)

        // Turn 1 snapshot must reflect Turn 1 state
        assertEquals("MUTATED Turn 1 lore value", snap1!!.loreBookKeys["hero"]?.value)
        assertEquals(2, snap1.contextElements.size)
        assertEquals(2, snap1.converseHistory.history.size)

        // JSON export must succeed without error
        val json = PipeTracer.exportTrace(runId, TraceFormat.JSON)
        assertFalse(json.startsWith("Error serializing trace"), "JSON serialization failed: $json")
        assertTrue(json.contains("Turn 0 lore value"))
        assertTrue(json.contains("MUTATED Turn 1 lore value"))

        // HTML report must render expandable ps-context-snapshot panel
        val html = station.getTraceReport(TraceFormat.HTML)
        assertTrue(html.contains("<details class=\"ps-context-snapshot\">"), "HTML should render Context Snapshot panel")
        assertTrue(html.contains("Turn 0 lore value"))
        assertTrue(html.contains("Turn 0 user message"))
    }

    @Test
    fun contextSnapshotSurvivesConcurrentBackgroundMutations() = runBlocking {
        val runId = "ps-ctx-concurrency-${System.nanoTime()}"
        PipeTracer.clearTrace(runId)
        val station = PumpStation().enableTracing(
            TraceConfig(enabled = true, detailLevel = TraceDetailLevel.DEBUG, includeContext = true)
        )
        station.setRunIdForTest(runId)

        val mutator = async(Dispatchers.Default) {
            repeat(150) { i ->
                station.contextWindow.loreBookKeys["k-$i"] = LoreBook().apply {
                    key = "k-$i"
                    value = "v-$i"
                }
                station.contextWindow.contextElements.add("e-$i")
                station.turnHistory.history.add(
                    com.TTT.Context.ConverseData(ConverseRole.user, MultimodalContent(text = "m-$i"))
                )
            }
        }
        val emitter = async(Dispatchers.Default) {
            repeat(150) { i ->
                station.tracePumpStationEvent(
                    PathStarted(runId = runId, turnIndex = i % 5, pathName = "p", riskLevel = PathRiskLevel.Low)
                )
            }
        }

        awaitAll(mutator, emitter)
        assertEquals(150, PipeTracer.getTrace(runId).size, "Concurrent mutations must never drop or crash trace emission")
    }

    @Test
    fun includeMetadataFalseRetainsOnlyStructuralKeysAndHtmlFallsBackToContent()
    {
        val runId = "ps-no-meta-${System.nanoTime()}"
        PipeTracer.clearTrace(runId)
        val station = PumpStation().enableTracing(
            TraceConfig(
                enabled = true,
                detailLevel = TraceDetailLevel.DEBUG,
                includeContext = true,
                includeMetadata = false
            )
        )
        station.setRunIdForTest(runId)
        emitRepresentativeEventSuite(station, runId)

        val trace = PipeTracer.getTrace(runId)
        assertTrue(trace.isNotEmpty())
        val expectedKeys = setOf("turnIndex", "phase", "runId")
        for (ev in trace)
        {
            assertEquals(expectedKeys, ev.metadata.keys, "includeMetadata=false must keep ONLY structural keys on ${ev.eventType}")
        }

        val pathEv = trace.first { it.eventType == TraceEventType.PUMP_STATION_PATH_COMPLETED }
        assertNotNull(pathEv.content, "includeContext=true at DEBUG must still populate TraceEvent.content")
        assertEquals("SECRET_PATH_RESULT", pathEv.content?.text)
        assertNotNull(pathEv.contextSnapshot, "includeContext=true at DEBUG must still populate contextSnapshot")

        val html = station.getTraceReport(TraceFormat.HTML)
        assertTrue(html.contains("Turn 0"), "Turn grouping must still work when includeMetadata=false")
        assertTrue(html.contains("<details class=\"ps-event-extras\">"), "HTML extras must fall back to event.content")
        assertTrue(html.contains("SECRET_PATH_RESULT"), "HTML fallback must display event.content text")
        assertTrue(html.contains("SECRET_PATH_REASONING"), "HTML fallback must display event.content reasoning")
        assertTrue(html.contains("<details class=\"ps-context-snapshot\">"), "HTML must still render Context Snapshot panel")
        assertFalse(html.contains("<div class='ps-detail-meta'></div>"), "No empty metadata container divs when includeMetadata=false")
        assertFalse(html.contains("\n                        null\n"), "Header must never print literal null when tokenCard is absent")
    }

    @Test
    fun enableTracingFalseAndDisableTracingHonorLifecycleAndPropagateToChildPipelines()
    {
        val judgePipe = ScriptedTestPipe(response = """{"isComplete": false, "shouldTerminate": false}""")
        val judgePipeline = Pipeline().apply { add(judgePipe) }
        val dispatchPipe = ScriptedTestPipe(response = """{"pathName": "finish", "pathSchema": "{}"}""")
        val dispatchPipeline = Pipeline().apply { add(dispatchPipe) }

        val station = PumpStation()
            .setMaxHarnessTurns(1)
            .setJudgeAgent(judgePipeline)
            .setDispatchAgent(dispatchPipeline)
        station.addPath(PathObject().apply {
            pathName = "finish"
            setExecutionFunction { _, _, _, _ ->
                MultimodalContent(text = "done").apply { passPipeline = true }
            }
        })

        // 1. enableTracing(TraceConfig(enabled = false)) must NOT enable tracing or emit events
        val disabledRunId = "ps-disabled-${System.nanoTime()}"
        PipeTracer.clearTrace(disabledRunId)
        station.setRunIdForTest(disabledRunId)
        station.enableTracing(TraceConfig(enabled = false))
        assertFalse(station.tracingEnabledInternal)
        station.tracePumpStationEvent(HarnessStarted(runId = disabledRunId, turnIndex = 0, originalInput = null))
        assertTrue(PipeTracer.getTrace(disabledRunId).isEmpty(), "enabled=false must emit zero events")

        // 2. Enabling tracing enables both PumpStation and child Pipeline agents
        val activeRunId = "ps-active-${System.nanoTime()}"
        PipeTracer.clearTrace(activeRunId)
        station.setRunIdForTest(activeRunId)
        station.enableTracing(TraceConfig(enabled = true, detailLevel = TraceDetailLevel.DEBUG))
        assertTrue(station.tracingEnabledInternal)
        station.tracePumpStationEvent(HarnessStarted(runId = activeRunId, turnIndex = 0, originalInput = null))
        assertEquals(1, PipeTracer.getTrace(activeRunId).size)

        // 3. disableTracing() stops PumpStation AND child Pipeline agents without breaking unrelated traced pipelines
        val unrelatedPipe = ScriptedTestPipe(response = "unrelated-ok")
        val unrelatedPipeline = Pipeline().apply {
            add(unrelatedPipe)
            enableTracing(TraceConfig(enabled = true, detailLevel = TraceDetailLevel.DEBUG))
        }

        station.disableTracing()
        assertFalse(station.tracingEnabledInternal)
        station.tracePumpStationEvent(
            HarnessCompleted(runId = activeRunId, turnIndex = 0, exitReason = PumpStationExitReason.JudgeComplete, finalOutput = null)
        )
        assertEquals(1, PipeTracer.getTrace(activeRunId).size, "disableTracing() must halt further PumpStation events")

        // Verify child Pipeline tracing was disabled while unrelated Pipeline still traces
        val judgeTraceId = judgePipeline.getTraceId()
        PipeTracer.clearTrace(judgeTraceId)
        val unrelatedTraceId = unrelatedPipeline.getTraceId()
        PipeTracer.clearTrace(unrelatedTraceId)

        runBlocking {
            judgePipeline.executeLocal(MultimodalContent(text = "hello"))
            unrelatedPipeline.executeLocal(MultimodalContent(text = "hello"))
        }

        assertTrue(PipeTracer.getTrace(judgeTraceId).isEmpty(), "disableTracing() must disable child Pipeline tracing")
        assertTrue(PipeTracer.getTrace(unrelatedTraceId).isNotEmpty(), "disableTracing() must NOT disable global PipeTracer for unrelated pipelines")
    }

    @Test
    fun htmlEscapesAdversarialXssPayloadsAndNeverRendersLiteralNullInHeader()
    {
        val xssRunId = "ps-<script>alert('run')</script>"
        PipeTracer.clearTrace(xssRunId)
        val station = PumpStation().enableTracing(
            TraceConfig(enabled = true, detailLevel = TraceDetailLevel.DEBUG, includeContext = true)
        )
        station.setRunIdForTest(xssRunId)
        station.contextWindow.loreBookKeys["<img src=x onerror=alert(1)>"] = LoreBook().apply {
            key = "<img src=x onerror=alert(1)>"
            value = "<script>alert('lore')</script>"
        }
        station.contextWindow.contextElements.add("<svg onload=alert('elem')>")
        station.turnHistory.add(ConverseRole.user, MultimodalContent(text = "<script>alert('turn')</script>"))

        station.tracePumpStationEvent(
            PathSelected(runId = xssRunId, turnIndex = 0, pathName = "<script>alert('path')</script>", riskLevel = PathRiskLevel.High)
        )
        station.tracePumpStationEvent(
            PathFailed(
                runId = xssRunId,
                turnIndex = 0,
                pathName = "<script>alert('path')</script>",
                riskLevel = PathRiskLevel.High,
                error = PumpStationError.PathExecutionException,
                errorMessage = "<img src=x onerror=alert('err')>"
            )
        )

        val html = TraceVisualizer().generateHtmlReport(PipeTracer.getTrace(xssRunId))
        assertFalse(html.contains("<script>"), "Unescaped <script> tag detected in PumpStation HTML")
        assertFalse(html.contains("<img src=x"), "Unescaped <img> XSS tag detected in PumpStation HTML")
        assertFalse(html.contains("<svg onload"), "Unescaped <svg> XSS tag detected in PumpStation HTML")
        assertTrue(html.contains("&lt;script&gt;"), "Escaped script text should still be safely visible")

        // Verify header does NOT contain literal "null" when zero events have token metadata
        val headerSection = html.substringAfter("<div class=\"ps-header\">").substringBefore("</div>")
        assertFalse(headerSection.contains("null"), "Header must not render literal 'null' when tokenCard is null: $headerSection")
    }

    @Test
    fun endToEndMultiTurnMatrixGeneratesValidHtmlAndJson()
    {
        val dumpDirPath = System.getenv("TPIPE_TRACE_MATRIX_DIR")?.takeIf { it.isNotBlank() }
        val dumpDir = dumpDirPath?.let { java.io.File(it).apply { mkdirs() } }

        val matrix: List<Pair<String, TraceConfig>> = listOf(
            "matrix-debug-full" to TraceConfig(enabled = true, detailLevel = TraceDetailLevel.DEBUG, includeContext = true, includeMetadata = true),
            "matrix-verbose-full" to TraceConfig(enabled = true, detailLevel = TraceDetailLevel.VERBOSE, includeContext = true, includeMetadata = true),
            "matrix-normal-default" to TraceConfig(enabled = true, detailLevel = TraceDetailLevel.NORMAL, includeContext = true, includeMetadata = true),
            "matrix-minimal" to TraceConfig(enabled = true, detailLevel = TraceDetailLevel.MINIMAL, includeContext = true, includeMetadata = true),
            "matrix-debug-no-metadata" to TraceConfig(enabled = true, detailLevel = TraceDetailLevel.DEBUG, includeContext = true, includeMetadata = false),
            "matrix-debug-no-context" to TraceConfig(enabled = true, detailLevel = TraceDetailLevel.DEBUG, includeContext = false, includeMetadata = true),
            "matrix-disabled" to TraceConfig(enabled = false, detailLevel = TraceDetailLevel.DEBUG, includeContext = true, includeMetadata = true)
        )

        for ((name, cfg) in matrix)
        {
            val runId = "ps-$name"
            PipeTracer.clearTrace(runId)

            var turnCounter = 0
            val judgePipe = ScriptedTestPipe(response = """{"isComplete": false, "shouldTerminate": false}""")
            val dispatchPipe = ScriptedTestPipe(response = """{"pathName": "analyze", "pathSchema": "{\"topic\":\"trace-fidelity\"}", "pathSelectionRationale": "Gather evidence before concluding"}""")

            val station = PumpStation()
                .setMaxHarnessTurns(2)
                .setJudgeRunMode(PumpStationJudgeRunMode.Always)
                .setJudgeAgent(Pipeline().apply { add(judgePipe) })
                .setDispatchAgent(Pipeline().apply { add(dispatchPipe) })
                .enableTracing(cfg)

            station.contextWindow.loreBookKeys["trace-policy"] = LoreBook().apply {
                key = "trace-policy"
                value = "All TraceConfig flags must be strictly honored across PumpStation turns."
                weight = 10
            }
            station.contextWindow.contextElements.add("Environment: deterministic matrix verification harness")

            station.addPath(PathObject().apply {
                pathName = "analyze"
                setExecutionFunction { _, ps, _, _ ->
                    turnCounter++
                    if (turnCounter == 1)
                    {
                        ps.contextWindow.loreBookKeys["turn-1-finding"] = LoreBook().apply {
                            key = "turn-1-finding"
                            value = "Discovered 61 PUMP_STATION_* event types."
                            weight = 8
                        }
                        MultimodalContent(
                            text = "SENSITIVE_TURN1_ANALYSIS: Collected telemetry for turn 1.",
                            modelReasoning = "SENSITIVE_TURN1_REASONING: Checking priority buckets."
                        )
                    }
                    else
                    {
                        MultimodalContent(
                            text = "SENSITIVE_TURN2_FINAL: All invariants verified.",
                            modelReasoning = "SENSITIVE_TURN2_REASONING: Ready to pass pipeline."
                        ).apply { passPipeline = true }
                    }
                }
            })

            station.setRunIdForTest(runId)
            station.force(PumpStationForceTarget.Lorebook)

            runBlocking {
                station.steer(PumpStationPausePhase.BeforeJudge, "SENSITIVE_STEER_NOTE: Prioritize trace accuracy")
                // Inject deterministic steering + representative warning/failure/memory/internal events
                // around a real multi-turn executeLocal run so every priority bucket is exercised.
                station.executeLocal(MultimodalContent(text = "SENSITIVE_USER_PROMPT: Audit PumpStation tracing"))
            }

            // Use the actual generated runId from executeLocal (which overwrites runId in P2PInit)
            val actualRunId = station.getTraceId() ?: runId
            // Emit one CRITICAL anomaly, one STANDARD memory update, and one INTERNAL skipped event
            // on the final turn so every level (MINIMAL/NORMAL/VERBOSE/DEBUG) has distinct visible output.
            station.tracePumpStationEvent(
                MemoryUpdateCompleted(
                    runId = actualRunId,
                    turnIndex = 1,
                    memoryMode = PumpStationMemoryManagementMode.Hybrid,
                    result = MemoryActionResult(
                        memoryMode = PumpStationMemoryManagementMode.Hybrid,
                        memoryStrategy = PumpStationCompactionStrategy.Whole,
                        loreBookActive = true,
                        summaryActive = true,
                        compactionPercent = 0.42,
                        budgetSettings = com.TTT.Pipe.TokenBudgetSettings()
                    )
                )
            )
            station.tracePumpStationEvent(
                PathFailed(
                    runId = actualRunId,
                    turnIndex = 1,
                    pathName = "flakyProbe",
                    riskLevel = PathRiskLevel.Medium,
                    error = PumpStationError.PathTimeout,
                    errorMessage = "Simulated timeout for matrix visibility"
                )
            )
            station.tracePumpStationEvent(
                GatewaySkipped(
                    runId = actualRunId,
                    turnIndex = 1,
                    gatewayName = "optionalGate",
                    reason = "not_configured"
                )
            )

            val trace = PipeTracer.getTrace(actualRunId)
            val html = TraceVisualizer().generatePumpStationHtmlReport(trace)
            val json = PipeTracer.exportTrace(actualRunId, TraceFormat.JSON)

            assertFalse(json.startsWith("Error serializing trace"), "$name JSON failed: $json")

            if (!cfg.enabled)
            {
                assertTrue(trace.isEmpty(), "$name must record zero events")
                assertTrue(html.contains("(empty trace)"), "$name should render empty placeholder")
            }
            else
            {
                assertTrue(trace.isNotEmpty(), "$name must record events")
                val headerSection = html.substringAfter("<div class=\"ps-header\">").substringBefore("</div>")
                assertFalse(headerSection.contains("null"), "$name header must never contain literal null")
                if (!cfg.includeMetadata)
                {
                    assertFalse(html.contains("<div class='ps-detail-meta'></div>"), "$name must omit empty metadata blocks")
                    assertTrue(html.contains("<details class=\"ps-event-extras\">"), "$name should fall back to event.content")
                }
                if (shouldIncludePumpStationContext(cfg))
                {
                    assertTrue(html.contains("<details class=\"ps-context-snapshot\">"), "$name must render context snapshot")
                }
                else
                {
                    assertFalse(html.contains("<details class=\"ps-context-snapshot\">"), "$name must omit context snapshot")
                    assertFalse(html.contains("SENSITIVE_TURN1_ANALYSIS"), "$name HTML leaked turn 1 content with context disabled")
                    assertFalse(html.contains("SENSITIVE_TURN1_REASONING"), "$name HTML leaked turn 1 reasoning with context disabled")
                    assertFalse(html.contains("SENSITIVE_STEER_NOTE"), "$name HTML leaked steering note with context disabled")
                    assertFalse(html.contains("SENSITIVE_USER_PROMPT"), "$name HTML leaked user prompt with context disabled")
                }
                if (!shouldIncludePumpStationContent(cfg))
                {
                    for (ev in trace)
                    {
                        assertNull(ev.content, "$name must not attach TraceEvent.content on ${ev.eventType}")
                        assertFalse("contentPreview" in ev.metadata, "$name must omit contentPreview on ${ev.eventType}")
                        assertFalse("modelReasoning" in ev.metadata, "$name must omit modelReasoning on ${ev.eventType}")
                        assertFalse("originalInputPreview" in ev.metadata, "$name must omit originalInputPreview")
                        assertFalse("finalOutput" in ev.metadata, "$name must omit finalOutput")
                    }
                    assertFalse(html.contains("<div class='ps-result-line'>"), "$name HTML must not render Result preview lines")
                    assertFalse(html.contains("<pre class='ps-event-text'>"), "$name HTML must not render event content text blocks")
                }
            }

            if (dumpDir != null)
            {
                java.io.File(dumpDir, "$name.html").writeText(html)
                java.io.File(dumpDir, "$name.json").writeText(json)
            }
        }
    }

    @Test
    fun adversarialReviewRegressionsHold()
    {
        // 1. Nested child pipes (validatorPipe) must stop tracing and drop stale traceIds on disableTracing()
        val validator = ScriptedTestPipe(response = "valid")
        val parentPipe = ScriptedTestPipe(response = """{"isComplete": false, "shouldTerminate": false}""").apply {
            setValidatorPipe(validator)
        }
        val judgePipeline = Pipeline().apply { add(parentPipe) }
        val station = PumpStation()
            .setJudgeAgent(judgePipeline)
            .enableTracing(TraceConfig(enabled = true, detailLevel = TraceDetailLevel.DEBUG))

        runBlocking {
            judgePipeline.executeLocal(MultimodalContent(text = "turn-1"))
        }
        val judgeTraceId = judgePipeline.getTraceId()
        assertTrue(PipeTracer.getTrace(judgeTraceId).isNotEmpty(), "Enabled judge pipeline must emit events")

        station.disableTracing()
        PipeTracer.clearTrace(judgeTraceId)
        runBlocking {
            judgePipeline.executeLocal(MultimodalContent(text = "turn-2"))
        }
        assertTrue(
            PipeTracer.getTrace(judgeTraceId).isEmpty(),
            "disableTracing() must recursively disable nested validatorPipe and remove stale pipelineId from activeTraceIds"
        )

        // 2. TraceEvent.content must be immutable against post-capture mutation of MultimodalContent
        val aliasRunId = "ps-alias-${System.nanoTime()}"
        PipeTracer.clearTrace(aliasRunId)
        val aliasStation = PumpStation().enableTracing(
            TraceConfig(enabled = true, detailLevel = TraceDetailLevel.DEBUG, includeContext = true)
        )
        aliasStation.setRunIdForTest(aliasRunId)
        val liveResult = MultimodalContent(text = "ORIGINAL_TEXT", modelReasoning = "ORIGINAL_REASONING")
        aliasStation.tracePumpStationEvent(
            PathCompleted(
                runId = aliasRunId,
                turnIndex = 0,
                pathName = "work",
                riskLevel = PathRiskLevel.Low,
                result = liveResult
            )
        )
        liveResult.text = "MUTATED_AFTER_TRACE"
        liveResult.modelReasoning = "MUTATED_REASONING"
        val captured = PipeTracer.getTrace(aliasRunId).single()
        assertEquals("ORIGINAL_TEXT", captured.content?.text, "TraceEvent.content must be defensively copied")
        assertEquals("ORIGINAL_REASONING", captured.content?.modelReasoning)

        // 3. includeMetadata=false on a COMPLETED run with PostGoalCompleted must NOT show red Goal failure
        val goalRunId = "ps-goal-nometa-${System.nanoTime()}"
        PipeTracer.clearTrace(goalRunId)
        val goalStation = PumpStation().enableTracing(
            TraceConfig(enabled = true, detailLevel = TraceDetailLevel.DEBUG, includeMetadata = false)
        )
        goalStation.setRunIdForTest(goalRunId)
        goalStation.tracePumpStationEvent(
            PostGoalCompleted(runId = goalRunId, turnIndex = 0, passed = true, reason = null, transformedContent = false)
        )
        goalStation.tracePumpStationEvent(
            HarnessCompleted(runId = goalRunId, turnIndex = 0, exitReason = PumpStationExitReason.JudgeComplete, finalOutput = null)
        )
        val goalHtml = TraceVisualizer().generatePumpStationHtmlReport(PipeTracer.getTrace(goalRunId))
        assertFalse(goalHtml.contains("✗ 1 fail"), "Stripped metadata must not falsely mark passed goal checks as failed")
        assertTrue(goalHtml.contains("1 goal checks"), "Goal KPI should show neutral goal check count")

        // 4. State ribbon Errors KPI must count newly-classified CRITICAL events like HARNESS_WARNING
        val warnRunId = "ps-warn-kpi-${System.nanoTime()}"
        PipeTracer.clearTrace(warnRunId)
        val warnStation = PumpStation().enableTracing(
            TraceConfig(enabled = true, detailLevel = TraceDetailLevel.MINIMAL)
        )
        warnStation.setRunIdForTest(warnRunId)
        warnStation.tracePumpStationEvent(
            HarnessWarning(
                runId = warnRunId,
                turnIndex = 0,
                code = WarningCode.NoExitSignalConfigured,
                message = "No exit signal configured",
                mechanisms = emptyList()
            )
        )
        val warnHtml = TraceVisualizer().generatePumpStationHtmlReport(PipeTracer.getTrace(warnRunId))
        assertTrue(warnHtml.contains("HARNESS_WARNING"), "Errors KPI must surface newly mapped CRITICAL events")
    }

    @Test
    fun defaultTraceConfigPreservesBinaryAndEveryEventSnapshot()
    {
        val runId = "ps-default-bin-snap-${System.nanoTime()}"
        PipeTracer.clearTrace(runId)
        val defaultConfig = TraceConfig(enabled = true, detailLevel = TraceDetailLevel.DEBUG)
        assertTrue(defaultConfig.includeBinaryInTrace)
        assertFalse(defaultConfig.snapshotContextOnBoundariesOnly)

        val station = PumpStation().enableTracing(defaultConfig)
        station.setRunIdForTest(runId)
        val pngBytes = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
        station.turnHistory.add(
            ConverseRole.harness,
            MultimodalContent(
                text = "screenshot turn",
                binaryContent = mutableListOf(
                    BinaryContent.Bytes(pngBytes, "image/png", "shot.png"),
                    BinaryContent.Base64String("iVBORw0KGgo=", "image/png", "shot2.png")
                )
            )
        )
        station.tracePumpStationEvent(
            PathCompleted(
                runId = runId,
                turnIndex = 0,
                pathName = "browser",
                riskLevel = PathRiskLevel.Low,
                result = MultimodalContent(
                    text = "captured",
                    binaryContent = mutableListOf(
                        BinaryContent.Bytes(pngBytes, "image/png", "shot.png")
                    )
                )
            )
        )

        val event = PipeTracer.getTrace(runId).single()
        assertNotNull(event.contextSnapshot, "Default config must keep contextSnapshot on non-boundary events")
        val contentBin = event.content?.binaryContent?.single()
        assertTrue(contentBin is BinaryContent.Bytes, "Default config must preserve BinaryContent.Bytes verbatim")
        val snapBins = event.contextSnapshot?.converseHistory?.history?.single()?.content?.binaryContent.orEmpty()
        assertTrue(snapBins[0] is BinaryContent.Bytes)
        assertTrue(snapBins[1] is BinaryContent.Base64String)
    }

    @Test
    fun includeBinaryInTraceFalseReplacesRawPayloadsWithMetadataPlaceholders()
    {
        val runId = "ps-strip-bin-${System.nanoTime()}"
        PipeTracer.clearTrace(runId)
        val config = TraceConfig(
            enabled = true,
            detailLevel = TraceDetailLevel.DEBUG,
            includeContext = true,
            includeBinaryInTrace = false
        )
        val station = PumpStation().enableTracing(config)
        station.setRunIdForTest(runId)

        val pngBytes = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10, 1, 2, 3, 4)
        val cloudRef = BinaryContent.CloudReference("s3://bucket/asset.png", "image/png", "asset.png")
        val textDoc = BinaryContent.TextDocument("hello doc", "text/plain", "note.txt")
        station.turnHistory.add(
            ConverseRole.harness,
            MultimodalContent(
                text = "history with attachments",
                binaryContent = mutableListOf(
                    BinaryContent.Bytes(pngBytes, "image/png", "shot.png"),
                    BinaryContent.Base64String("iVBORw0KGgo=", "image/png", "shot2.png"),
                    cloudRef,
                    textDoc
                )
            )
        )
        station.tracePumpStationEvent(
            PathCompleted(
                runId = runId,
                turnIndex = 0,
                pathName = "browser",
                riskLevel = PathRiskLevel.Low,
                result = MultimodalContent(
                    text = "captured",
                    binaryContent = mutableListOf(
                        BinaryContent.Bytes(pngBytes, "image/png", "event-shot.png"),
                        BinaryContent.Base64String("AAAA", "image/jpeg", "event-shot.jpg")
                    )
                )
            )
        )

        val events = PipeTracer.getTrace(runId)
        val event = events.single()

        val eventBins = event.content?.binaryContent.orEmpty()
        assertEquals(2, eventBins.size, "binaryContent.size must be preserved for display counts")
        val eventFirst = eventBins[0] as? BinaryContent.TextDocument
        assertNotNull(eventFirst, "Bytes payload must be replaced with TextDocument placeholder")
        assertEquals("image/png", eventFirst?.mimeType)
        assertEquals("event-shot.png", eventFirst?.filename)
        assertTrue(eventFirst?.content?.contains("12 bytes") == true)
        val eventSecond = eventBins[1] as? BinaryContent.TextDocument
        assertNotNull(eventSecond, "Base64String payload must be replaced with TextDocument placeholder")
        assertEquals("image/jpeg", eventSecond?.mimeType)
        assertEquals("event-shot.jpg", eventSecond?.filename)
        assertTrue(eventSecond?.content?.contains("4 chars") == true)

        val snapBins = event.contextSnapshot?.converseHistory?.history?.single()?.content?.binaryContent.orEmpty()
        assertEquals(4, snapBins.size)
        assertTrue(snapBins[0] is BinaryContent.TextDocument)
        assertTrue(snapBins[1] is BinaryContent.TextDocument)
        assertEquals(cloudRef, snapBins[2], "CloudReference must pass through untouched")
        assertEquals(textDoc, snapBins[3], "TextDocument must pass through untouched")

        val json = PipeTracer.exportTrace(runId, TraceFormat.JSON)
        assertFalse(json.contains("-119,80,78,71"), "JSON export must not contain raw PNG byte array")
        assertFalse(json.contains("iVBORw0KGgo="), "JSON export must not contain raw base64 payload")
        assertTrue(json.contains("omitted binary payload"))

        val html = TraceVisualizer().generatePumpStationHtmlReport(events)
        assertTrue(html.contains("binary content: 2 item(s)"), "HTML report must preserve binaryCount display")
    }

    @Test
    fun snapshotContextOnBoundariesOnlyFiltersNonBoundaryEvents()
    {
        val runId = "ps-boundary-ctx-${System.nanoTime()}"
        PipeTracer.clearTrace(runId)
        val config = TraceConfig(
            enabled = true,
            detailLevel = TraceDetailLevel.DEBUG,
            includeContext = true,
            snapshotContextOnBoundariesOnly = true
        )
        val station = PumpStation().enableTracing(config)
        station.setRunIdForTest(runId)
        station.turnHistory.add(ConverseRole.user, MultimodalContent(text = "boundary test"))

        // Boundary events: must carry contextSnapshot
        station.tracePumpStationEvent(
            HarnessStarted(runId = runId, turnIndex = 0, originalInput = MultimodalContent(text = "start"))
        )
        station.tracePumpStationEvent(
            CompactionStarted(
                runId = runId,
                turnIndex = 0,
                strategy = PumpStationCompactionStrategy.Chunked,
                memoryMode = PumpStationMemoryManagementMode.Compaction
            )
        )
        station.tracePumpStationEvent(
            CompactionCompleted(
                runId = runId,
                turnIndex = 0,
                strategy = PumpStationCompactionStrategy.Chunked,
                memoryMode = PumpStationMemoryManagementMode.Compaction,
                previousHistorySize = 10,
                newHistorySize = 4
            )
        )
        station.tracePumpStationEvent(
            ContextBlowoutDetected(
                runId = runId,
                turnIndex = 0,
                fillRatio = 0.99,
                threshold = 0.85,
                afterPhase = PumpStationPhase.MemoryUpdate
            )
        )
        station.tracePumpStationEvent(
            HarnessFailed(
                runId = runId,
                turnIndex = 0,
                error = PumpStationError.PathExecutionException,
                errorMessage = "failed",
                exitReason = PumpStationExitReason.TerminateSignal
            )
        )
        station.tracePumpStationEvent(
            HarnessCompleted(
                runId = runId,
                turnIndex = 0,
                exitReason = PumpStationExitReason.JudgeComplete,
                finalOutput = MultimodalContent(text = "done")
            )
        )

        // High-frequency non-boundary events: must NOT carry contextSnapshot
        station.tracePumpStationEvent(
            PathSelected(runId = runId, turnIndex = 0, pathName = "search", riskLevel = PathRiskLevel.Low)
        )
        station.tracePumpStationEvent(
            PathStarted(runId = runId, turnIndex = 0, pathName = "search", riskLevel = PathRiskLevel.Low)
        )
        station.tracePumpStationEvent(
            PathCompleted(
                runId = runId,
                turnIndex = 0,
                pathName = "search",
                riskLevel = PathRiskLevel.Low,
                result = MultimodalContent(text = "res")
            )
        )
        station.tracePumpStationEvent(
            DispatchCompleted(
                runId = runId,
                turnIndex = 0,
                selectedPathName = "search",
                pathRequest = PathRequest(pathName = "search", pathSchema = "{}"),
                result = MultimodalContent(text = "dispatch")
            )
        )
        station.tracePumpStationEvent(
            AsyncTurnAppended(
                runId = runId,
                turnIndex = 0,
                source = "bg",
                pathName = "bgPath",
                agentName = "bgAgent",
                seq = 1L,
                content = MultimodalContent(text = "async")
            )
        )
        station.tracePumpStationEvent(
            MemoryUpdateCompleted(
                runId = runId,
                turnIndex = 0,
                memoryMode = PumpStationMemoryManagementMode.Compaction,
                result = MemoryActionResult(
                    memoryMode = PumpStationMemoryManagementMode.Compaction,
                    memoryStrategy = PumpStationCompactionStrategy.Chunked,
                    loreBookActive = false,
                    summaryActive = false,
                    compactionPercent = 0.0,
                    budgetSettings = com.TTT.Pipe.TokenBudgetSettings()
                )
            )
        )

        val events = PipeTracer.getTrace(runId)
        val boundaryTypes = setOf(
            TraceEventType.PUMP_STATION_STARTED,
            TraceEventType.PUMP_STATION_COMPLETED,
            TraceEventType.PUMP_STATION_FAILED,
            TraceEventType.PUMP_STATION_COMPACTION_STARTED,
            TraceEventType.PUMP_STATION_COMPACTION_COMPLETED,
            TraceEventType.PUMP_STATION_CONTEXT_BLOWOUT_DETECTED
        )
        assertEquals(12, events.size)
        for (ev in events)
        {
            if (ev.eventType in boundaryTypes)
            {
                assertNotNull(ev.contextSnapshot, "Boundary event ${ev.eventType} must retain contextSnapshot")
            }
            else
            {
                assertNull(ev.contextSnapshot, "Non-boundary event ${ev.eventType} must omit contextSnapshot")
            }
        }
    }

    @Test
    fun tracingDslAndBuilderExposeNewFlagsWithParity()
    {
        val dslConfig = PumpStationTracingDsl()
            .enabled(true)
            .detailLevel(TraceDetailLevel.DEBUG)
            .includeContext(true)
            .includeMetadata(true)
            .includeBinaryInTrace(false)
            .snapshotContextOnBoundariesOnly(true)
            .build()

        val builderConfig = TracingBuilder()
            .enabled(true)
            .detailLevel(TraceDetailLevel.DEBUG)
            .includeContext(true)
            .includeMetadata(true)
            .includeBinaryInTrace(false)
            .snapshotContextOnBoundariesOnly(true)
            .build()

        assertEquals(dslConfig, builderConfig)
        assertFalse(dslConfig.includeBinaryInTrace)
        assertTrue(dslConfig.snapshotContextOnBoundariesOnly)
    }
}
