package com.TTT.Util

import com.TTT.Debug.TraceDetailLevel
import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.Pipe
import com.TTT.Pipe.TokenUsage
import com.TTT.Pipeline.DispatchCompleted
import com.TTT.Pipeline.JudgeCompleted
import com.TTT.Pipeline.Pipeline
import com.TTT.Pipeline.pumpStation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Verifies prompt-cache token accounting across [TokenUsage], [Pipeline], and
 * [com.TTT.Pipeline.PumpStation] trace events.
 */
class TokenUsageCacheMetricsTest
{
    @Test
    fun `TokenUsage recalculateTotals rolls up cacheReadInputTokens and cacheCreationInputTokens across children`()
    {
        val child = TokenUsage(
            inputTokens = 1000,
            outputTokens = 100,
            cacheReadInputTokens = 750,
            cacheCreationInputTokens = 150
        )
        child.recalculateTotals()

        val parent = TokenUsage(
            inputTokens = 200,
            outputTokens = 50,
            cacheReadInputTokens = 100,
            cacheCreationInputTokens = 25
        )
        parent.addChildUsage("child-1", child)

        assertEquals(850, parent.totalCacheReadInputTokens)
        assertEquals(175, parent.totalCacheCreationInputTokens)
        assertEquals(1200, parent.totalInputTokens)
        assertEquals(150, parent.totalOutputTokens)
    }

    @Test
    fun `PumpStation propagates cacheReadInputTokens and cacheCreationInputTokens to DispatchCompleted and trace metadata`() = runBlocking {
        val dispatchPipe = object : Pipe()
        {
            override suspend fun generateText(promptInjector: String): String
            {
                pipeTokenUsage.cacheReadInputTokens = 4200
                pipeTokenUsage.cacheCreationInputTokens = 800
                pipeTokenUsage.recalculateTotals()
                return """{"pathName":"done","inputData":{"ok":true}}"""
            }

            override fun truncateModuleContext(): Pipe = this
        }.apply {
            enableComprehensiveTokenTracking()
        }

        val judgePipe = object : Pipe()
        {
            override suspend fun generateText(promptInjector: String): String
            {
                pipeTokenUsage.cacheReadInputTokens = 2100
                pipeTokenUsage.cacheCreationInputTokens = 300
                pipeTokenUsage.recalculateTotals()
                return """{"isComplete":true,"shouldTerminate":false,"reason":"done"}"""
            }

            override fun truncateModuleContext(): Pipe = this
        }.apply {
            enableComprehensiveTokenTracking()
        }

        val seenDispatch = mutableListOf<DispatchCompleted>()
        val seenJudge = mutableListOf<JudgeCompleted>()

        val station = pumpStation("cache-metrics-test") {
            dispatchAgent = Pipeline().add(dispatchPipe).apply { runBlocking { init(initPipes = true) } }
            judgeAgent = Pipeline().add(judgePipe).apply { runBlocking { init(initPipes = true) } }
            skipJudgeOnFirstTurn = true
            tracing {
                enabled(true)
                detailLevel(TraceDetailLevel.DEBUG)
                includeMetadata(true)
            }
            path("done") {
                description = "Finish immediately"
                setExecutionFunction { _, _, _, _ -> MultimodalContent(text = "finished") }
            }
        }

        val session = station.openSession("cache-session")
        val collector = this@runBlocking.launch {
            for(update in session.updates)
            {
                if(update is com.TTT.Pipeline.PumpStationSessionEventUpdate)
                {
                    val event = update.event
                    if(event is DispatchCompleted) seenDispatch += event
                    if(event is JudgeCompleted) seenJudge += event
                }
            }
        }
        try
        {
            session.execute(MultimodalContent(text = "start"))
        }
        finally
        {
            session.close()
            collector.join()
        }

        assertTrue(seenDispatch.isNotEmpty(), "Expected DispatchCompleted event")
        assertEquals(4200, seenDispatch.first().cacheReadInputTokens)
        assertEquals(800, seenDispatch.first().cacheCreationInputTokens)

        assertTrue(seenJudge.isNotEmpty(), "Expected JudgeCompleted event")
        assertEquals(2100, seenJudge.first().cacheReadInputTokens)
        assertEquals(300, seenJudge.first().cacheCreationInputTokens)

        val traceJson = station.getTraceReport(com.TTT.Debug.TraceFormat.JSON)
        assertTrue(traceJson.contains("\"cacheReadTokens\":4200"), "Expected cacheReadTokens in trace JSON")
        assertTrue(traceJson.contains("\"cacheCreationTokens\":800"), "Expected cacheCreationTokens in trace JSON")
    }
}
