package com.TTT.Pipeline

import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.Pipe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MemoryAndHealthTest
{
    @Test
    fun testHealthCheckFiresWhenIntervalReached()
    {
        val station = PumpStation().setDispatchAgent(Pipeline())
        station.setHealthAgent(MockP2PAgent(script = listOf(MultimodalContent(text = "{}"))))
        station.setHealthAgentTurnInterval(2)
        val events = mutableListOf<PumpStationEvent>()
        station.setEventObserver(events::add)

        runBlocking {
            station.taskState.turnIndex = 2
            station.runHealthCheckPhase()
        }

        assertTrue(events.any { it is HealthCheckStarted }, "HealthCheckStarted should be emitted when interval reached")
    }

    @Test
    fun testMemoryUpdateEmitsStartedAndCompletedEvents()
    {
        val station = PumpStation().setDispatchAgent(Pipeline())
        val summary = MockP2PAgent(script = listOf(MultimodalContent(text = "summary")))
        station.setSummaryAgent(summary)
        station.setBackgroundTurnInterval(1)

        val events = mutableListOf<PumpStationEvent>()
        station.setEventObserver(events::add)

        runBlocking {
            station.runMemoryUpdatePhase()
        }

        assertTrue(events.any { it is MemoryUpdateStarted }, "MemoryUpdateStarted should be emitted")
        assertTrue(events.any { it is MemoryUpdateCompleted }, "MemoryUpdateCompleted should be emitted")
    }

    @Test
    fun testCompactionPhaseSkippedWhenBelowThreshold()
    {
        val station = PumpStation().setDispatchAgent(Pipeline())
        station.setCompactionThreshold(0.99)  // very high; nothing triggers

        val events = mutableListOf<PumpStationEvent>()
        station.setEventObserver(events::add)

        runBlocking {
            station.runCompactionPhase()
        }

        // No CompactionStarted event expected since ratio < threshold
        assertTrue(events.none { it is CompactionStarted }, "CompactionStarted should NOT be emitted below threshold")
    }

    @Test
    fun testCompactionEmitsInflatedEventWhenOutputExceedsInput()
    {
        // Summary agent returns a much larger string than the input. The orchestrator
        // should emit a CompactionInflated event before retrying or handing off.
        val station = PumpStation().setDispatchAgent(Pipeline())
        repeat(10) { station.turnHistory.add(com.TTT.Context.ConverseData(role = com.TTT.Context.ConverseRole.user, content = com.TTT.Pipe.MultimodalContent(text = "a".repeat(40)))) }
        station.setSummaryAgent(MockP2PAgent(script = listOf(com.TTT.Pipe.MultimodalContent(text = "x".repeat(2000)))))
        station.setCompactionThreshold(0.0)
        station.setMaxCompactionAttempts(1)

        val events = mutableListOf<PumpStationEvent>()
        station.setEventObserver(events::add)
        runBlocking { station.runCompactionPhase() }

        val inflated = events.filterIsInstance<CompactionInflated>()
        assertTrue(inflated.isNotEmpty(), "expected CompactionInflated event, got $events")
        assertEquals(false, inflated.first().willRetry)
    }

    @Test
    fun testCompactionEmitsHandedOffEventOnFinalFailure()
    {
        // After the retry budget is exhausted, the orchestrator hands off to truncation
        // and emits a CompactionHandedOffToTruncation event.
        val station = PumpStation().setDispatchAgent(Pipeline())
        repeat(10) { station.turnHistory.add(com.TTT.Context.ConverseData(role = com.TTT.Context.ConverseRole.user, content = com.TTT.Pipe.MultimodalContent(text = "a".repeat(40)))) }
        station.setSummaryAgent(MockP2PAgent(script = listOf(com.TTT.Pipe.MultimodalContent(text = "x".repeat(2000)))))
        station.setCompactionThreshold(0.0)
        station.setMaxCompactionAttempts(1)

        val events = mutableListOf<PumpStationEvent>()
        station.setEventObserver(events::add)
        runBlocking { station.runCompactionPhase() }

        assertTrue(events.any { it is CompactionHandedOffToTruncation }, "expected CompactionHandedOffToTruncation event")
    }

    @Test
    fun testRollingErrorRatioStaysAccuratePastFourCallsAndRecovers()
    {
        val station = PumpStation().setDispatchAgent(Pipeline())
        // 10 successes followed by 3 failures -> 3 / 10 = 0.30 (exceeds 0.25 even past turn 4)
        repeat(10) { idx ->
            station.emitEventInternal(
                PathCompleted(
                    runId = "r-roll",
                    turnIndex = idx,
                    pathName = "shell_exec",
                    riskLevel = PathRiskLevel.Low,
                    result = MultimodalContent(text = "ok")
                )
            )
        }
        repeat(3) { idx ->
            station.emitEventInternal(
                PathFailed(
                    runId = "r-roll",
                    turnIndex = 10 + idx,
                    pathName = "shell_exec",
                    riskLevel = PathRiskLevel.Low,
                    error = PumpStationError.PathExecutionException,
                    errorMessage = "Missing manifest"
                )
            )
        }

        assertEquals(0.3, station.computeErrorRatio(), 0.001)

        // 10 new successes flush the 3 failures out of the 10-call sliding window.
        repeat(10) { idx ->
            station.emitEventInternal(
                PathCompleted(
                    runId = "r-roll",
                    turnIndex = 13 + idx,
                    pathName = "shell_exec",
                    riskLevel = PathRiskLevel.Low,
                    result = MultimodalContent(text = "ok")
                )
            )
        }

        assertEquals(0.0, station.computeErrorRatio(), 0.001)
    }

    @Test
    fun testHealthTriggerPreAndPostHooksEnrichContextEnqueueSteeringAndClearTerminate()
    {
        val station = PumpStation().setDispatchAgent(Pipeline())
        var capturedContextJson: String? = null
        val responder = object : Pipe()
        {
            override suspend fun generateText(promptInjector: String): String = ""
            override fun truncateModuleContext(): Pipe = this
            override suspend fun executeLocal(content: MultimodalContent): MultimodalContent
            {
                capturedContextJson = content.text
                return MultimodalContent(
                    text = """
                        {
                          "status": "Degraded",
                          "warnings": ["Repeated missing manifest error"],
                          "suggestions": ["Inspect checkpoint state"],
                          "terminateHarness": true
                        }
                    """.trimIndent()
                )
            }
        }
        var triggerAnswer: String? = null
        station.setHealthAgent(responder)
        station.setHealthTriggerFunction { triggerAnswer }
        station.setPreHealthContextFunction { ctx, _ ->
            ctx.copy(recentErrors = ctx.recentErrors + "injected-diagnostic")
        }
        station.setPostHealthCheckFunction { report, st ->
            st.steeringService.enqueueOneShot(
                PumpStationPausePhase.BeforeDispatch,
                MultimodalContent(text = "[HARNESS HEALTH ADVISORY] ${report.warnings.firstOrNull()}")
            )
            report.copy(terminateHarness = false)
        }

        val events = mutableListOf<PumpStationEvent>()
        station.setEventObserver(events::add)

        runBlocking {
            station.taskState.turnIndex = 3
            station.runHealthCheckPhase()
            assertTrue(events.isEmpty(), "health check must stay dormant when healthTriggerFunction returns null")

            triggerAnswer = "repeated_error_fingerprint"
            station.runHealthCheckPhase()
            val drained = station.drainSteeringForBoundary(PumpStationPausePhase.BeforeDispatch)
            assertEquals(1, drained.size)
            assertTrue(drained.first().text.contains("Repeated missing manifest error"))
        }

        val completed = events.filterIsInstance<HealthCheckCompleted>().single()
        assertEquals(HealthStatus.Degraded, completed.status)
        assertEquals(1, completed.warnings)
        assertEquals(listOf("Repeated missing manifest error"), completed.warningMessages)
        assertEquals(listOf("Inspect checkpoint state"), completed.suggestions)
        assertFalse(completed.terminateHarness, "postHealthCheckFunction override should keep terminateHarness=false")
        assertFalse(station.pendingHealthTerminationInternal.get())
        assertNotNull(capturedContextJson)
        assertTrue(capturedContextJson!!.contains("repeated_error_fingerprint"))
        assertTrue(capturedContextJson!!.contains("injected-diagnostic"))
    }

    @Test
    fun testAsyncHealthCheckDoesNotBlockForegroundTurnAndDeduplicatesOverlap()
    {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var invocations = 0

        val station = PumpStation().setDispatchAgent(Pipeline())
        station.setHealthAgentBuilderFunction {
            invocations++
            object : Pipe()
            {
                override suspend fun generateText(promptInjector: String): String = ""
                override fun truncateModuleContext(): Pipe = this
                override suspend fun executeLocal(content: MultimodalContent): MultimodalContent
                {
                    started.complete(Unit)
                    release.await()
                    return MultimodalContent(text = """{"status":"Healthy","warnings":[],"suggestions":[],"terminateHarness":false}""")
                }
            }
        }
        station.setHealthAgentConcurrencyMode(PumpStationConcurrencyMode.Async)
        station.setHealthTriggerFunction { "anomaly" }

        val events = mutableListOf<PumpStationEvent>()
        station.setEventObserver(events::add)

        runBlocking {
            station.taskState.turnIndex = 5
            // Must return immediately without waiting for `release`.
            station.runHealthCheckPhase()
            started.await()
            assertEquals(1, invocations)

            // Second trigger while first is in-flight must be skipped.
            station.taskState.turnIndex = 6
            station.runHealthCheckPhase()
            assertEquals(1, invocations)

            release.complete(Unit)
            var waited = 0
            while(events.none { it is HealthCheckCompleted } && waited < 50)
            {
                delay(20)
                waited++
            }
        }

        val completed = events.filterIsInstance<HealthCheckCompleted>()
        assertEquals(1, completed.size, "Async health check should complete once in background")
        assertEquals(HealthStatus.Healthy, completed.single().status)
        assertFalse(station.healthCheckInFlightInternal.get())
    }

    @Test
    fun testParseHealthReportKeepsNumericMetricsWhenNonNumericEntriesPresent()
    {
        val station = PumpStation().setDispatchAgent(Pipeline())
        val raw = """{"status":"Healthy","warnings":[],"suggestions":[],"metrics":{"tool":"web_browser","loop":false,"count":2}}"""

        val report = station.parseHealthReport(MultimodalContent(text = raw))

        assertEquals(HealthStatus.Healthy, report.status)
        assertEquals(emptyList(), report.warnings)
        assertEquals(emptyList(), report.suggestions)
        assertEquals(mapOf("count" to 2.0), report.metrics)
    }

    @Test
    fun testParseHealthReportExtractsJsonWhenProseContainsBraces()
    {
        val station = PumpStation().setDispatchAgent(Pipeline())
        val raw = """
            Checking {"paths":[]} output before verdict:
            {"status":"Degraded","warnings":["loop"],"suggestions":["stop"],"terminateHarness":false}
        """.trimIndent()

        val report = station.parseHealthReport(MultimodalContent(text = raw))

        assertEquals(HealthStatus.Degraded, report.status)
        assertEquals(listOf("loop"), report.warnings)
        assertEquals(listOf("stop"), report.suggestions)
        assertFalse(report.terminateHarness)
    }
}

/**
 * Regression test for the v3 CompactionInflated isFailure fix.
 *
 * Before the fix: `runFinalizationPhase` did not include `CompactionInflated` in its
 * `isFailure` list, so a harness that completed a task but tripped `handOffToTruncation`
 * mid-loop ended with `status=Completed` AND `lastError=CompactionInflated`. The TaskState
 * signaled failure while the harness signaled success — a confusing state.
 *
 * After the fix: `taskState.status = PumpStationStatus.Failed` and
 * `taskState.lastError = PumpStationError.CompactionInflated` are consistent.
 */
