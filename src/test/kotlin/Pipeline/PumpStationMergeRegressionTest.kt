package com.TTT.Pipeline

import com.TTT.Pipe.DummyPipe
import com.TTT.Pipe.Pipe
import com.TTT.Pipe.TruncationSettings
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Regression tests for pre-merge fixes on [PumpStation] and [PathObject]:
 * custom system prompt preservation, direct [PathObject.abortRecursive] forwarding,
 * and station-level [PumpStation.truncationSettings] propagation.
 */
class PumpStationMergeRegressionTest
{
    @Test
    fun `refreshPipelinesPrompts preserves custom judge dispatch and goal prompts`()
    {
        val judgePipe = DummyPipe().apply { setSystemPrompt("default-judge") }
        val dispatchPipe = DummyPipe().apply { setSystemPrompt("default-dispatch") }
        val goalPipe = DummyPipe().apply { setSystemPrompt("default-goal") }

        val station = PumpStation().apply {
            setJudgeAgent(Pipeline().apply { add(judgePipe) })
            setDispatchAgent(Pipeline().apply { add(dispatchPipe) })
            setGoalAgent(Pipeline().apply { add(goalPipe) })
            setJudgeSystemPrompt("CUSTOM_JUDGE_PROMPT")
            setDispatchSystemPrompt("CUSTOM_DISPATCH_PROMPT")
            setGoalSystemPrompt("CUSTOM_GOAL_PROMPT")
        }

        station.refreshPipelinesPrompts()

        assertTrue(judgePipe.getSystemPromptForTest().contains("CUSTOM_JUDGE_PROMPT"))
        assertTrue(dispatchPipe.getSystemPromptForTest().contains("CUSTOM_DISPATCH_PROMPT"))
        assertTrue(goalPipe.getSystemPromptForTest().contains("CUSTOM_GOAL_PROMPT"))
    }

    @Test
    fun `pathObject abortRecursive forwards directly to internalAgent`() = runBlocking {
        var aborted = false
        val innerPipe = object : Pipe()
        {
            override fun truncateModuleContext(): Pipe = this

            override suspend fun generateText(promptInjector: String): String = promptInjector

            override suspend fun abortRecursive()
            {
                aborted = true
                super.abortRecursive()
            }
        }

        val path = PathObject().apply {
            pathName = "abort-target"
            setInternalAgent(innerPipe)
        }

        path.abortRecursive()
        assertTrue(aborted, "PathObject.abortRecursive() must forward to internalAgent.abortRecursive()")
    }

    @Test
    fun `pumpStation truncationSettings propagates to added and reserve paths without overriding explicit settings`()
    {
        val stationDefault = TruncationSettings(multiplyWindowSizeBy = 3)
        val explicitPathSettings = TruncationSettings(multiplyWindowSizeBy = 7)

        val station = PumpStation().apply {
            truncationSettings = stationDefault
        }

        val inheritedPath = PathObject().apply { pathName = "inherited" }
        val explicitPath = PathObject().apply {
            pathName = "explicit"
            applyDefaultTruncationSettings(explicitPathSettings)
        }
        val reservePath = PathObject().apply { pathName = "reserve-inherited" }

        station.addPath(inheritedPath)
        station.addPath(explicitPath)
        station.addReservePath(reservePath)

        assertSame(stationDefault, inheritedPath.getTruncationSettingsInternal())
        assertSame(stationDefault, reservePath.getTruncationSettingsInternal())
        assertSame(explicitPathSettings, explicitPath.getTruncationSettingsInternal())
        assertNotSame(stationDefault, explicitPath.getTruncationSettingsInternal())
        assertEquals(7, explicitPath.getTruncationSettingsInternal()?.multiplyWindowSizeBy)
    }
}
