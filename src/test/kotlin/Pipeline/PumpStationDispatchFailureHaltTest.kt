package com.TTT.Pipeline

import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.Pipe
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Verifies that PumpStation halts when dispatch repeatedly fails or when
 * [PumpStationFailurePolicy.stopHarnessOnInvalidPathRequest] is enabled,
 * even when [maxHarnessTurns] is 0 (unlimited) and no KillSwitch is attached.
 */
class PumpStationDispatchFailureHaltTest
{
    private fun throwingPipe(message: String = "simulated provider failure"): Pipe
    {
        return object : Pipe()
        {
            override suspend fun generateText(promptInjector: String): String
            {
                throw IllegalStateException(message)
            }

            override fun truncateModuleContext(): Pipe = this
        }
    }

    private fun scriptedPipe(vararg responses: String): Pipe
    {
        val queue = ArrayDeque(responses.toList())
        return object : Pipe()
        {
            override suspend fun generateText(promptInjector: String): String
            {
                return if(queue.isNotEmpty()) queue.removeFirst() else ""
            }

            override fun truncateModuleContext(): Pipe = this
        }
    }

    @Test
    fun `stopHarnessOnInvalidPathRequest halts on turn 0 without KillSwitch or turn cap`() = runBlocking {
        withTimeout(5_000) {
            val events = mutableListOf<PumpStationEvent>()
            val station = pumpStation("stop-invalid-dispatch-${System.nanoTime()}") {
                maxHarnessTurns = 0
                stopHarnessOnInvalidPathRequest = true
                eventObserver = { ev -> synchronized(events) { events.add(ev) } }
                judgeRunMode = PumpStationJudgeRunMode.FlagTriggered
                skipJudgeOnFirstTurn = true
                dispatchAgent = Pipeline().add(scriptedPipe("not valid json", "still not json"))
                judgeAgent = Pipeline().add(scriptedPipe("""{"isComplete": false, "shouldTerminate": false}"""))
                path("noop") {
                    description = "no-op"
                    setExecutionFunction { content, _, _, _ -> content }
                }
            }

            station.executeLocal(MultimodalContent(text = "go"))

            assertEquals(PumpStationStatus.Failed, station.taskState.status)
            assertEquals(PumpStationError.DispatchJsonRepairFailed, station.taskState.lastError)
            assertEquals(PumpStationExitReason.Error, station.taskState.exitReason)
            assertTrue(events.any { it is HarnessFailed && it.error == PumpStationError.DispatchJsonRepairFailed })
        }
    }

    @Test
    fun `maxConsecutiveDispatchFailures halts SinglePath when dispatch pipe throws repeatedly`() = runBlocking {
        withTimeout(5_000) {
            val events = mutableListOf<PumpStationEvent>()
            val station = pumpStation("max-dispatch-fail-single-${System.nanoTime()}") {
                pathExecutionShape = PathExecutionShape.SinglePath
                maxHarnessTurns = 0
                maxConsecutiveDispatchFailures = 3
                stopHarnessOnInvalidPathRequest = false
                eventObserver = { ev -> synchronized(events) { events.add(ev) } }
                judgeRunMode = PumpStationJudgeRunMode.FlagTriggered
                skipJudgeOnFirstTurn = true
                dispatchAgent = Pipeline().add(throwingPipe())
                judgeAgent = Pipeline().add(scriptedPipe("""{"isComplete": false, "shouldTerminate": false}"""))
                path("noop") {
                    description = "no-op"
                    setExecutionFunction { content, _, _, _ -> content }
                }
            }

            station.executeLocal(MultimodalContent(text = "go"))

            assertEquals(PumpStationStatus.Failed, station.taskState.status)
            assertEquals(PumpStationError.DispatchJsonRepairFailed, station.taskState.lastError)
            assertEquals(PumpStationExitReason.Error, station.taskState.exitReason)
            assertEquals(3, events.count { it is PathFailed && it.error == PumpStationError.DispatchJsonRepairFailed })
            assertTrue(events.any { it is HarnessFailed && it.error == PumpStationError.DispatchJsonRepairFailed })
        }
    }

    @Test
    fun `maxConsecutiveDispatchFailures halts MultiPath when dispatch pipe throws repeatedly`() = runBlocking {
        withTimeout(5_000) {
            val events = mutableListOf<PumpStationEvent>()
            val station = pumpStation("max-dispatch-fail-multi-${System.nanoTime()}") {
                pathExecutionShape = PathExecutionShape.MultiPath
                maxHarnessTurns = 0
                maxConsecutiveDispatchFailures = 3
                stopHarnessOnInvalidPathRequest = false
                eventObserver = { ev -> synchronized(events) { events.add(ev) } }
                judgeRunMode = PumpStationJudgeRunMode.FlagTriggered
                skipJudgeOnFirstTurn = true
                dispatchAgent = Pipeline().add(throwingPipe())
                judgeAgent = Pipeline().add(scriptedPipe("""{"isComplete": false, "shouldTerminate": false}"""))
                path("noop") {
                    description = "no-op"
                    setExecutionFunction { content, _, _, _ -> content }
                }
            }

            station.executeLocal(MultimodalContent(text = "go"))

            assertEquals(PumpStationStatus.Failed, station.taskState.status)
            assertEquals(PumpStationError.DispatchJsonRepairFailed, station.taskState.lastError)
            assertEquals(PumpStationExitReason.Error, station.taskState.exitReason)
            assertEquals(3, events.count { it is PathBatchFailed })
            assertTrue(events.any { it is HarnessFailed && it.error == PumpStationError.DispatchJsonRepairFailed })
        }
    }

    @Test
    fun `valid dispatch resets consecutiveDispatchFailureCount so transient glitches do not trip guard`() = runBlocking {
        withTimeout(5_000) {
            val validFinish = """{"pathName":"finish","inputData":{},"pathSelectionRationale":"done"}"""
            val validStep = """{"pathName":"step","inputData":{},"pathSelectionRationale":"ok"}"""
            // Turn 0: 2 repairable failures -> Turn 1: 2 failures -> Turn 2: valid step (resets counter)
            // -> Turn 3: 2 failures -> Turn 4: 2 failures -> Turn 5: valid finish (passes pipeline)
            val dispatch = scriptedPipe(
                "bad0", "bad0-repair",
                "bad1", "bad1-repair",
                validStep,
                "bad3", "bad3-repair",
                "bad4", "bad4-repair",
                validFinish
            )
            val station = pumpStation("dispatch-fail-reset-${System.nanoTime()}") {
                pathExecutionShape = PathExecutionShape.SinglePath
                maxHarnessTurns = 0
                maxConsecutiveDispatchFailures = 3
                stopHarnessOnInvalidPathRequest = false
                judgeRunMode = PumpStationJudgeRunMode.FlagTriggered
                skipJudgeOnFirstTurn = true
                dispatchAgent = Pipeline().add(dispatch)
                judgeAgent = Pipeline().add(scriptedPipe("""{"isComplete": false, "shouldTerminate": false}"""))
                path("step") {
                    description = "intermediate step"
                    setExecutionFunction { content, _, _, _ -> MultimodalContent(text = "stepped", context = content.context) }
                }
                path("finish") {
                    description = "finish run"
                    setExecutionFunction { content, _, _, _ ->
                        MultimodalContent(text = "completed", context = content.context).apply { passPipeline = true }
                    }
                }
            }

            station.executeLocal(MultimodalContent(text = "go"))

            assertEquals(PumpStationStatus.Completed, station.taskState.status)
            assertEquals(PumpStationExitReason.PassSignal, station.taskState.exitReason)
            assertEquals(null, station.taskState.lastError)
        }
    }
}
