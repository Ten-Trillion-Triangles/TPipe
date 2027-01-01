package com.TTT.Pipeline

import com.TTT.Pipe.BinaryContent
import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.Pipe
import com.TTT.Util.deserialize
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue


class PumpStationPathLoopDetectionTest
{
    @Test
    fun `disabled by default never triggers health agent on repeated identical calls`()
    {
        val healthCalls = mutableListOf<String>()
        val station = PumpStation().setDispatchAgent(Pipeline())
        station.setHealthAgent(capturingHealthPipe(healthCalls))

        runBlocking {
            for(turn in 1..6)
            {
                station.taskState.turnIndex = turn
                emitToolRoundTrip(
                    station = station,
                    turnIndex = turn,
                    pathName = "web_browser",
                    superTarget = "browser.click",
                    inputPreview = """{"op":"invoke","pathName":"browser.click","args":{"ref":"e1"}}""",
                    output = MultimodalContent(text = """{"ok":true}""")
                )
                station.runHealthCheckPhase()
            }
        }

        assertTrue(healthCalls.isEmpty(), "Path loop detection must stay dormant when not configured")
    }


    @Test
    fun `identical succeeding calls trigger health agent with IdenticalCall signal`()
    {
        val capturedContexts = mutableListOf<HealthContext>()
        val station = pumpStation("identical-call-loop") {
            dispatchAgent = Pipeline()
            healthAgent = contextCapturingHealthPipe(capturedContexts)
            pathLoopDetection {
                maxIdenticalCalls = 3
                identicalCallWindow = 8
                minTurnsBetweenTriggers = 4
            }
            path("noop") { setExecutionFunction { content, _, _, _ -> content } }
        }

        val events = mutableListOf<PumpStationEvent>()
        station.setEventObserver(events::add)

        runBlocking {
            for(turn in 1..3)
            {
                station.taskState.turnIndex = turn
                emitToolRoundTrip(
                    station = station,
                    turnIndex = turn,
                    pathName = "web_browser",
                    superTarget = "browser.click",
                    inputPreview = """{"op":"invoke","pathName":"browser.click","args":{"ref":"e1"}}""",
                    output = MultimodalContent(text = """{"ok":true}""")
                )
                station.runHealthCheckPhase()
            }
        }

        assertEquals(1, capturedContexts.size, "Health agent should fire once on the 3rd identical call")
        val ctx = capturedContexts.single()
        val loop = ctx.detectedLoop
        assertNotNull(loop, "HealthContext.detectedLoop must be populated")
        assertEquals(PathLoopKind.IdenticalCall, loop.kind)
        assertEquals(listOf("web_browser/browser.click"), loop.effectivePathNames)
        assertEquals(3, loop.repeatCount)
        assertEquals("path_loop:identical_call", ctx.triggerReason)

        val started = events.filterIsInstance<HealthCheckStarted>().single()
        assertEquals("path_loop:identical_call", started.triggerReason)
    }


    @Test
    fun `repeating cycle A B A B A B triggers health agent with RepeatingCycle signal`()
    {
        val capturedContexts = mutableListOf<HealthContext>()
        val station = pumpStation("cycle-loop") {
            dispatchAgent = Pipeline()
            healthAgent = contextCapturingHealthPipe(capturedContexts)
            path("noop") { setExecutionFunction { content, _, _, _ -> content } }
            pathLoopDetection {
                maxIdenticalCalls = 10
                maxCycleRepeats = 3
                maxCycleLength = 4
                maxConsecutiveSameOutput = 10
                minTurnsBetweenTriggers = 4
            }
        }

        runBlocking {
            for(turn in 1..6)
            {
                station.taskState.turnIndex = turn
                if(turn % 2 == 1)
                {
                    emitToolRoundTrip(
                        station = station,
                        turnIndex = turn,
                        pathName = "web_browser",
                        superTarget = "browser.press",
                        inputPreview = """{"op":"invoke","pathName":"browser.press","args":{"key":"ArrowRight"}}""",
                        output = MultimodalContent(text = """{"ok":true}""")
                    )
                }

                else
                {
                    emitToolRoundTrip(
                        station = station,
                        turnIndex = turn,
                        pathName = "web_browser",
                        superTarget = "browser.console",
                        inputPreview = """{"op":"invoke","pathName":"browser.console","args":{}}""",
                        output = MultimodalContent(text = "[]")
                    )
                }

                station.runHealthCheckPhase()
            }
        }

        assertEquals(1, capturedContexts.size, "Health agent should fire on the 3rd repeat of the A->B cycle")
        val loop = capturedContexts.single().detectedLoop
        assertNotNull(loop)
        assertEquals(PathLoopKind.RepeatingCycle, loop.kind)
        assertEquals(2, loop.cycleLength)
        assertEquals(3, loop.repeatCount)
        assertEquals(listOf("web_browser/browser.press", "web_browser/browser.console"), loop.effectivePathNames)
        assertEquals("path_loop:repeating_cycle", capturedContexts.single().triggerReason)
    }


    @Test
    fun `output stagnation triggers when varying args return identical output N times`()
    {
        val capturedContexts = mutableListOf<HealthContext>()
        val station = pumpStation("output-stagnation") {
            dispatchAgent = Pipeline()
            healthAgent = contextCapturingHealthPipe(capturedContexts)
            pathLoopDetection {
                maxIdenticalCalls = 10
                maxCycleRepeats = 10
                maxConsecutiveSameOutput = 5
                minTurnsBetweenTriggers = 4
            }
            path("noop") { setExecutionFunction { content, _, _, _ -> content } }
        }

        runBlocking {
            for(turn in 1..5)
            {
                station.taskState.turnIndex = turn
                emitToolRoundTrip(
                    station = station,
                    turnIndex = turn,
                    pathName = "web_browser",
                    superTarget = "browser.click",
                    inputPreview = """{"op":"invoke","pathName":"browser.click","args":{"ref":"e$turn"}}""",
                    output = MultimodalContent(text = """{"ok":true}""")
                )
                station.runHealthCheckPhase()
            }
        }

        assertEquals(1, capturedContexts.size, "Health agent should fire on 5 consecutive identical outputs")
        val loop = capturedContexts.single().detectedLoop
        assertNotNull(loop)
        assertEquals(PathLoopKind.OutputStagnation, loop.kind)
        assertEquals(5, loop.repeatCount)
        assertEquals(listOf("web_browser/browser.click"), loop.effectivePathNames)
        assertEquals("path_loop:output_stagnation", capturedContexts.single().triggerReason)
    }


    @Test
    fun `multimodal screenshot outputs with different image bytes do not falsely collide while identical bytes do`()
    {
        val capturedContexts = mutableListOf<HealthContext>()
        val station = pumpStation("multimodal-screenshot-loop") {
            dispatchAgent = Pipeline()
            healthAgent = contextCapturingHealthPipe(capturedContexts)
            pathLoopDetection {
                maxIdenticalCalls = 10
                maxCycleRepeats = 10
                maxConsecutiveSameOutput = 3
                minTurnsBetweenTriggers = 4
            }
            path("noop") { setExecutionFunction { content, _, _, _ -> content } }
        }

        runBlocking {
            // 5 screenshots with identical text metadata but DISTINCT image bytes -> never triggers.
            for(turn in 1..5)
            {
                station.taskState.turnIndex = turn
                val distinctImg = BinaryContent.Bytes(
                    data = byteArrayOf(turn.toByte(), (turn * 7).toByte(), 42, 99),
                    mimeType = "image/png",
                    filename = "slide-$turn.png"
                )
                emitToolRoundTrip(
                    station = station,
                    turnIndex = turn,
                    pathName = "web_browser",
                    superTarget = "browser.screenshot",
                    inputPreview = """{"op":"invoke","pathName":"browser.screenshot","args":{"label":"slide-$turn"}}""",
                    output = MultimodalContent(
                        text = """{"ok":true}""",
                        binaryContent = mutableListOf(distinctImg)
                    )
                )
                station.runHealthCheckPhase()
            }

            assertTrue(capturedContexts.isEmpty(), "Distinct screenshot bytes must not trigger OutputStagnation")

            // Now 3 consecutive screenshots returning the EXACT same frozen image bytes -> MUST trigger.
            val frozenBytes = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
            for(turn in 6..8)
            {
                station.taskState.turnIndex = turn
                val sameImg = BinaryContent.Bytes(
                    data = frozenBytes.copyOf(),
                    mimeType = "image/png",
                    filename = "slide.png"
                )
                emitToolRoundTrip(
                    station = station,
                    turnIndex = turn,
                    pathName = "web_browser",
                    superTarget = "browser.screenshot",
                    inputPreview = """{"op":"invoke","pathName":"browser.screenshot","args":{"label":"check-$turn"}}""",
                    output = MultimodalContent(
                        text = """{"ok":true}""",
                        binaryContent = mutableListOf(sameImg)
                    )
                )
                station.runHealthCheckPhase()
            }
        }

        assertEquals(1, capturedContexts.size, "Identical frozen screenshot bytes must trigger OutputStagnation")
        assertEquals(PathLoopKind.OutputStagnation, capturedContexts.single().detectedLoop?.kind)
    }


    @Test
    fun `progressResetPaths prevent false triggers during normal TDD red edit green cycles`()
    {
        val capturedContexts = mutableListOf<HealthContext>()
        val station = pumpStation("tdd-progress-reset") {
            dispatchAgent = Pipeline()
            healthAgent = contextCapturingHealthPipe(capturedContexts)
            pathLoopDetection {
                maxIdenticalCalls = 3
                identicalCallWindow = 8
                maxCycleRepeats = 3
                maxConsecutiveSameOutput = 3
                progressResetPaths = setOf("fs_edit", "fs_write", "fs.edit")
            }
            path("noop") { setExecutionFunction { content, _, _, _ -> content } }
        }

        runBlocking {
            for(round in 0..3)
            {
                val testTurn = round * 2 + 1
                station.taskState.turnIndex = testTurn
                emitToolRoundTrip(
                    station = station,
                    turnIndex = testTurn,
                    pathName = "shell_exec",
                    superTarget = null,
                    inputPreview = """{"command":"./gradlew test"}""",
                    output = MultimodalContent(text = "AssertionError: failing test\nexitCode: 1")
                )
                station.runHealthCheckPhase()

                val editTurn = round * 2 + 2
                station.taskState.turnIndex = editTurn
                emitToolRoundTrip(
                    station = station,
                    turnIndex = editTurn,
                    pathName = "fs_edit",
                    superTarget = null,
                    inputPreview = """{"path":"App.kt","step":$round}""",
                    output = MultimodalContent(text = "Applied edit")
                )
                station.runHealthCheckPhase()
            }
        }

        assertTrue(capturedContexts.isEmpty(), "Intervening progressResetPaths edits must reset loop epochs")
    }


    @Test
    fun `exemptPaths ignore polling and wait tools while still catching non-exempt loops`()
    {
        val capturedContexts = mutableListOf<HealthContext>()
        val station = pumpStation("exempt-paths") {
            dispatchAgent = Pipeline()
            healthAgent = contextCapturingHealthPipe(capturedContexts)
            pathLoopDetection {
                maxIdenticalCalls = 3
                maxCycleRepeats = 3
                maxConsecutiveSameOutput = 3
                exemptPaths = setOf("wait", "terminal.status", "browser.wait", "take_notes")
            }
            path("noop") { setExecutionFunction { content, _, _, _ -> content } }
        }

        runBlocking {
            for(turn in 1..5)
            {
                station.taskState.turnIndex = turn
                emitToolRoundTrip(
                    station = station,
                    turnIndex = turn,
                    pathName = "shell_terminal",
                    superTarget = "terminal.status",
                    inputPreview = """{"op":"invoke","pathName":"terminal.status","args":{"sessionId":"s1"}}""",
                    output = MultimodalContent(text = "running")
                )
                station.runHealthCheckPhase()
            }

            for(turn in 6..10)
            {
                station.taskState.turnIndex = turn
                emitToolRoundTrip(
                    station = station,
                    turnIndex = turn,
                    pathName = "wait",
                    superTarget = null,
                    inputPreview = """{"seconds":2}""",
                    output = MultimodalContent(text = "waited")
                )
                station.runHealthCheckPhase()
            }
        }

        assertTrue(capturedContexts.isEmpty(), "Exempt polling/wait tools must never trigger path loop detection")
    }


    @Test
    fun `cooldown suppresses duplicate triggers for same signature and reset clears state`()
    {
        val capturedContexts = mutableListOf<HealthContext>()
        val station = pumpStation("cooldown-test") {
            dispatchAgent = Pipeline()
            healthAgent = contextCapturingHealthPipe(capturedContexts)
            pathLoopDetection {
                maxIdenticalCalls = 3
                identicalCallWindow = 8
                minTurnsBetweenTriggers = 4
            }
            path("noop") { setExecutionFunction { content, _, _, _ -> content } }
        }

        runBlocking {
            for(turn in 1..3)
            {
                station.taskState.turnIndex = turn
                emitToolRoundTrip(
                    station = station,
                    turnIndex = turn,
                    pathName = "fs_list",
                    superTarget = null,
                    inputPreview = """{"path":"."}""",
                    output = MultimodalContent(text = "[a, b]")
                )
                station.runHealthCheckPhase()
            }

            assertEquals(1, capturedContexts.size)

            // Turn 4 and 5 are inside cooldown window (< 4 turns since turn 3).
            for(turn in 4..5)
            {
                station.taskState.turnIndex = turn
                emitToolRoundTrip(
                    station = station,
                    turnIndex = turn,
                    pathName = "fs_list",
                    superTarget = null,
                    inputPreview = """{"path":"."}""",
                    output = MultimodalContent(text = "[a, b]")
                )
                station.runHealthCheckPhase()
            }

            assertEquals(1, capturedContexts.size, "Same signature within cooldown must be suppressed")

            // Turn 7 satisfies cooldown (7 - 3 >= 4) and re-triggers.
            station.taskState.turnIndex = 7
            emitToolRoundTrip(
                station = station,
                turnIndex = 7,
                pathName = "fs_list",
                superTarget = null,
                inputPreview = """{"path":"."}""",
                output = MultimodalContent(text = "[a, b]")
            )
            station.runHealthCheckPhase()
            assertEquals(2, capturedContexts.size, "Persisting loop after cooldown must re-trigger")

            // Reset clears history and cooldown.
            station.resetHealthTelemetry()
            station.taskState.turnIndex = 1
            emitToolRoundTrip(
                station = station,
                turnIndex = 1,
                pathName = "fs_list",
                superTarget = null,
                inputPreview = """{"path":"."}""",
                output = MultimodalContent(text = "[a, b]")
            )
            station.runHealthCheckPhase()
            assertEquals(2, capturedContexts.size, "Reset telemetry must clear prior call history")
        }
    }


    @Test
    fun `blockOnLoopTrigger executes health check synchronously even when concurrency mode is Async`()
    {
        val healthFinished = CompletableDeferred<Boolean>()
        val station = pumpStation("blocking-loop-trigger") {
            dispatchAgent = Pipeline()
            healthAgentConcurrencyMode = PumpStationConcurrencyMode.Async
            healthAgent = object : Pipe()
            {
                override suspend fun generateText(promptInjector: String): String = ""
                override fun truncateModuleContext(): Pipe = this
                override suspend fun executeLocal(content: MultimodalContent): MultimodalContent
                {
                    kotlinx.coroutines.delay(40)
                    healthFinished.complete(true)
                    return MultimodalContent(
                        text = """{"status":"Degraded","warnings":["Loop detected"],"suggestions":["Change approach"],"terminateHarness":false}"""
                    )
                }
            }
            postHealthCheckFunction = { report, st ->
                st.steeringService.enqueueOneShot(
                    PumpStationPausePhase.BeforeDispatch,
                    MultimodalContent(text = "[STEER] Break out of loop")
                )
                report
            }
            pathLoopDetection {
                maxIdenticalCalls = 3
                blockOnLoopTrigger = true
            }
            path("noop") { setExecutionFunction { content, _, _, _ -> content } }
        }

        runBlocking {
            for(turn in 1..3)
            {
                station.taskState.turnIndex = turn
                emitToolRoundTrip(
                    station = station,
                    turnIndex = turn,
                    pathName = "web_browser",
                    superTarget = "browser.click",
                    inputPreview = """{"op":"invoke","pathName":"browser.click","args":{"ref":"e1"}}""",
                    output = MultimodalContent(text = """{"ok":true}""")
                )
                station.runHealthCheckPhase()
            }

            // Because blockOnLoopTrigger = true, the health check and its post-hook steering
            // MUST already be completed when runHealthCheckPhase() returns.
            assertTrue(healthFinished.isCompleted, "blockOnLoopTrigger must wait for healthAgent before returning")
            val steered = station.steeringService.drainForPhase(PumpStationPausePhase.BeforeDispatch)
            assertEquals(1, steered.size)
            assertTrue(steered.single().text.contains("Break out of loop"))
        }
    }


    @Test
    fun `SteerDirectly injects one-shot steering at BeforeDispatch even when healthAgent is null`()
    {
        val station = pumpStation("direct-steer-loop") {
            dispatchAgent = Pipeline()
            path("noop") { setExecutionFunction { content, _, _, _ -> content } }
            pathLoopDetection {
                maxIdenticalCalls = 3
                action = PathLoopAction.SteerDirectly
                minTurnsBetweenTriggers = 4
            }
        }

        runBlocking {
            for(turn in 1..3)
            {
                station.taskState.turnIndex = turn
                emitToolRoundTrip(
                    station = station,
                    turnIndex = turn,
                    pathName = "web_browser",
                    superTarget = "browser.click",
                    inputPreview = """{"op":"invoke","pathName":"browser.click","args":{"ref":"e1"}}""",
                    output = MultimodalContent(text = """{"ok":true}""")
                )
                station.runHealthCheckPhase()
            }

            val steered = station.steeringService.drainForPhase(PumpStationPausePhase.BeforeDispatch)
            assertEquals(1, steered.size, "SteerDirectly must enqueue a one-shot steering hint without healthAgent")
            assertTrue(steered.single().text.contains("web_browser/browser.click"))
        }
    }


    @Test
    fun `maxConsecutiveSameOuterPath triggers when explicitly configured`()
    {
        val capturedContexts = mutableListOf<HealthContext>()
        val station = pumpStation("outer-path-streak") {
            dispatchAgent = Pipeline()
            healthAgent = contextCapturingHealthPipe(capturedContexts)
            pathLoopDetection {
                maxIdenticalCalls = null
                maxCycleRepeats = null
                maxConsecutiveSameOutput = null
                maxConsecutiveSameOuterPath = 4
            }
            path("noop") { setExecutionFunction { content, _, _, _ -> content } }
        }

        runBlocking {
            for(turn in 1..4)
            {
                station.taskState.turnIndex = turn
                emitToolRoundTrip(
                    station = station,
                    turnIndex = turn,
                    pathName = "web_browser",
                    superTarget = "browser.step_$turn",
                    inputPreview = """{"step":$turn}""",
                    output = MultimodalContent(text = "result_$turn")
                )
                station.runHealthCheckPhase()
            }
        }

        assertEquals(1, capturedContexts.size)
        val loop = capturedContexts.single().detectedLoop
        assertNotNull(loop)
        assertEquals(PathLoopKind.ConsecutiveSameOuterPath, loop.kind)
        assertEquals(4, loop.repeatCount)
    }


    @Test
    fun `MultiPath fan-out correlates concurrent PathStarted SuperPathRouted and PathCompleted events`()
    {
        val capturedContexts = mutableListOf<HealthContext>()
        val station = pumpStation("multipath-correlation") {
            pathExecutionShape = PathExecutionShape.MultiPath
            dispatchAgent = Pipeline()
            healthAgent = contextCapturingHealthPipe(capturedContexts)
            pathLoopDetection {
                maxIdenticalCalls = 3
                identicalCallWindow = 8
            }
            path("noop") { setExecutionFunction { content, _, _, _ -> content } }
        }

        runBlocking {
            for(turn in 1..3)
            {
                station.taskState.turnIndex = turn
                // Two concurrent web_browser calls started in one MultiPath batch.
                station.emitEventInternal(
                    PathStarted(
                        runId = "r1",
                        turnIndex = turn,
                        pathName = "web_browser",
                        riskLevel = PathRiskLevel.Low,
                        inputPreview = """{"op":"invoke","pathName":"browser.console","args":{}}"""
                    )
                )
                station.emitEventInternal(
                    PathStarted(
                        runId = "r1",
                        turnIndex = turn,
                        pathName = "web_browser",
                        riskLevel = PathRiskLevel.Low,
                        inputPreview = """{"op":"invoke","pathName":"browser.click","args":{"ref":"e1"}}"""
                    )
                )
                station.emitEventInternal(
                    SuperPathRouted(
                        runId = "r1",
                        turnIndex = turn,
                        superPathName = "web_browser",
                        op = "invoke",
                        targetPathName = "browser.console",
                        success = true
                    )
                )
                station.emitEventInternal(
                    PathCompleted(
                        runId = "r1",
                        turnIndex = turn,
                        pathName = "web_browser",
                        riskLevel = PathRiskLevel.Low,
                        result = MultimodalContent(text = "[]")
                    )
                )
                station.emitEventInternal(
                    SuperPathRouted(
                        runId = "r1",
                        turnIndex = turn,
                        superPathName = "web_browser",
                        op = "invoke",
                        targetPathName = "browser.click",
                        success = true
                    )
                )
                station.emitEventInternal(
                    PathCompleted(
                        runId = "r1",
                        turnIndex = turn,
                        pathName = "web_browser",
                        riskLevel = PathRiskLevel.Low,
                        result = MultimodalContent(text = """{"ok":true}""")
                    )
                )
                station.runHealthCheckPhase()
            }
        }

        assertEquals(1, capturedContexts.size)
        val loop = capturedContexts.single().detectedLoop
        assertNotNull(loop)
        assertEquals(PathLoopKind.IdenticalCall, loop.kind)
        assertTrue(
            loop.effectivePathNames.contains("web_browser/browser.console") ||
                loop.effectivePathNames.contains("web_browser/browser.click")
        )
    }


    private fun emitToolRoundTrip(
        station: PumpStation,
        turnIndex: Int,
        pathName: String,
        superTarget: String?,
        inputPreview: String,
        output: MultimodalContent
    )
    {
        station.emitEventInternal(
            PathStarted(
                runId = "test-run",
                turnIndex = turnIndex,
                pathName = pathName,
                riskLevel = PathRiskLevel.Low,
                inputPreview = inputPreview
            )
        )
        if(superTarget != null)
        {
            station.emitEventInternal(
                SuperPathRouted(
                    runId = "test-run",
                    turnIndex = turnIndex,
                    superPathName = pathName,
                    op = "invoke",
                    targetPathName = superTarget,
                    success = true
                )
            )
        }

        station.emitEventInternal(
            PathCompleted(
                runId = "test-run",
                turnIndex = turnIndex,
                pathName = pathName,
                riskLevel = PathRiskLevel.Low,
                result = output
            )
        )
    }


    private fun capturingHealthPipe(sink: MutableList<String>): Pipe = object : Pipe()
    {
        override suspend fun generateText(promptInjector: String): String = ""
        override fun truncateModuleContext(): Pipe = this
        override suspend fun executeLocal(content: MultimodalContent): MultimodalContent
        {
            sink.add(content.text)
            return MultimodalContent(text = """{"status":"Healthy","warnings":[],"suggestions":[],"terminateHarness":false}""")
        }
    }


    private fun contextCapturingHealthPipe(sink: MutableList<HealthContext>): Pipe = object : Pipe()
    {
        override suspend fun generateText(promptInjector: String): String = ""
        override fun truncateModuleContext(): Pipe = this
        override suspend fun executeLocal(content: MultimodalContent): MultimodalContent
        {
            val parsed = deserialize<HealthContext>(content.text)
            assertNotNull(parsed, "HealthContext JSON must deserialize cleanly: ${content.text}")
            sink.add(parsed)
            return MultimodalContent(
                text = """{"status":"Degraded","warnings":["Loop observed"],"suggestions":["Change approach"],"terminateHarness":false}"""
            )
        }
    }
}
