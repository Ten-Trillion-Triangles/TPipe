package com.TTT.Pipeline

import com.TTT.Enums.PumpStationForceTarget
import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.Pipe
import com.TTT.Pipe.TokenBudgetSettings
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * RED -> GREEN tests for KV-cache preservation in [PumpStation]:
 * 1. `maxTurnHistorySize <= 0` and `maxRawTurnHistorySize <= 0` disable count-based pruning cleanly without hanging.
 * 2. `lorebookTurnInterval` and `summaryTurnInterval` decouple Lorebook updates from Summary updates while preserving
 *    legacy `backgroundTurnInterval` fallback when both overrides are `null`.
 */
class PumpStationKvCacheMemoryIntervalTest
{
    private fun scriptPipe(
        responseText: String,
        onCall: ((String) -> Unit)? = null
    ): Pipeline = Pipeline().apply {
        add(object : Pipe()
        {
            override suspend fun generateText(promptInjector: String): String
            {
                onCall?.invoke(promptInjector)
                return responseText
            }

            override fun truncateModuleContext(): Pipe = this
        })
    }

    @Test
    fun `maxTurnHistorySize zero disables count-based pruning without hanging and preserves all entries`() = runBlocking {
        val station = pumpStation("kv-unlimited-history") {
            pathExecutionShape = PathExecutionShape.MultiPath
            waitPolicy {
                joinAllPathsOnMultiDispatch = true
                defaultTimeoutMs = 10_000L
            }
            maxTurns = 6
            maxTurnHistorySize = 0
            maxRawTurnHistorySize = 0
            judgeAgent = scriptPipe("""{"isComplete":false,"shouldTerminate":false,"reason":"keep going"}""")
            dispatchAgent = scriptPipe(
                """{"paths":[{"pathName":"p1","inputData":{},"pathSelectionRationale":"step"}],"batchRationale":"go"}"""
            )
            path("p1") {
                description = "Work path"
                setExecutionFunction { _, _, _, _ -> MultimodalContent(text = "step output") }
            }
        }

        withTimeout(5_000L) {
            station.executeLocal(MultimodalContent(text = "task"))
        }

        val entries = station.turnHistory.history
        assertTrue(entries.size >= 6, "Expected all turn entries preserved when maxTurnHistorySize = 0, got ${entries.size}")
        assertFalse(
            entries.any { it.content.text.startsWith("[Summary of ") },
            "Unlimited maxTurnHistorySize = 0 must never front-pop entries into [Summary of ...]"
        )
        assertTrue(
            station.rawTurnHistory.history.size >= 6,
            "Unlimited maxRawTurnHistorySize = 0 must preserve all rawTurnHistory entries"
        )
    }

    @Test
    fun `lorebookTurnInterval 20 and summaryTurnInterval 0 decouple lorebook from summary and keep prefix byte-identical`() = runBlocking {
        val lorebookCalls = AtomicInteger(0)
        val summaryCalls = AtomicInteger(0)
        val dispatchHistories = mutableListOf<List<String>>()
        val dispatchPrompts = mutableListOf<String>()

        val dispatchPipe = object : Pipe()
        {
            override suspend fun generateText(promptInjector: String): String
            {
                dispatchPrompts += promptInjector
                dispatchHistories += contextWindow.converseHistory.history.map { "${it.role}:${it.content.text}" }
                return """{"paths":[{"pathName":"p1","inputData":{},"pathSelectionRationale":"step"}],"batchRationale":"go"}"""
            }

            override fun truncateModuleContext(): Pipe = this
        }

        val station = pumpStation("kv-decoupled-memory") {
            pathExecutionShape = PathExecutionShape.MultiPath
            waitPolicy {
                joinAllPathsOnMultiDispatch = true
                defaultTimeoutMs = 10_000L
            }
            maxTurns = 22
            maxTurnHistorySize = 0
            memory {
                mode = PumpStationMemoryManagementMode.Hybrid
                compactionThreshold = 0.95
                lorebookTurnInterval = 20
                summaryTurnInterval = 0
            }
            judgeAgent = scriptPipe("""{"isComplete":false,"shouldTerminate":false,"reason":"keep going"}""")
            dispatchAgent = Pipeline().apply { add(dispatchPipe) }
            lorebookAgent = scriptPipe("""{"loreBookKeys":{}}""") { lorebookCalls.incrementAndGet() }
            summaryAgent = scriptPipe("summary text") { summaryCalls.incrementAndGet() }
            path("p1") {
                description = "Work path"
                setExecutionFunction { _, _, _, _ -> MultimodalContent(text = "step output") }
            }
        }
        station.setTokenBudgetRecursive(TokenBudgetSettings(contextWindowSize = 256_000, maxTokens = 4_096))

        station.executeLocal(MultimodalContent(text = "task"))

        assertEquals(1, lorebookCalls.get(), "Lorebook should fire exactly once at turn 20 across 22 turns (skipping turn 0)")
        assertEquals(0, summaryCalls.get(), "Summary must not fire periodically below compaction threshold when summaryTurnInterval = 0")
        assertTrue(
            dispatchPrompts.none { it.contains("[TURN SUMMARY]") },
            "Dispatch prompt must not contain [TURN SUMMARY] when summaryTurnInterval = 0 below compaction threshold"
        )
        assertEquals(22, dispatchHistories.size, "Expected 22 dispatch calls")

        for(t in 2 until dispatchHistories.size)
        {
            val prev = dispatchHistories[t - 1]
            val curr = dispatchHistories[t]
            assertTrue(curr.size >= prev.size, "Turn $t history shrunk from ${prev.size} to ${curr.size}")
            for(i in prev.indices)
            {
                assertEquals(
                    prev[i],
                    curr[i],
                    "KV-cache prefix mutated at turn $t, index $i"
                )
            }
        }
    }

    @Test
    fun `explicit force triggers summary when summaryTurnInterval is 0 and null intervals fall back to backgroundTurnInterval`() = runBlocking {
        val forcedSummaryCalls = AtomicInteger(0)
        val forcedStation = pumpStation("kv-forced-summary") {
            pathExecutionShape = PathExecutionShape.MultiPath
            waitPolicy {
                joinAllPathsOnMultiDispatch = true
                defaultTimeoutMs = 10_000L
            }
            maxTurns = 2
            maxTurnHistorySize = 0
            memory {
                mode = PumpStationMemoryManagementMode.Hybrid
                compactionThreshold = 0.95
                lorebookTurnInterval = 20
                summaryTurnInterval = 0
            }
            judgeAgent = scriptPipe("""{"isComplete":false,"shouldTerminate":false,"reason":"keep going"}""")
            dispatchAgent = scriptPipe(
                """{"paths":[{"pathName":"p1","inputData":{},"pathSelectionRationale":"step"}],"batchRationale":"go"}"""
            )
            summaryAgent = scriptPipe("forced summary") { forcedSummaryCalls.incrementAndGet() }
            path("p1") {
                description = "Work path"
                setExecutionFunction { _, _, _, _ -> MultimodalContent(text = "step output") }
            }
        }
        forcedStation.setTokenBudgetRecursive(TokenBudgetSettings(contextWindowSize = 256_000, maxTokens = 4_096))
        forcedStation.force(PumpStationForceTarget.Summary)

        forcedStation.executeLocal(MultimodalContent(text = "task"))
        assertEquals(1, forcedSummaryCalls.get(), "Explicit force must still run summaryAgent when summaryTurnInterval = 0")

        val legacyLorebookCalls = AtomicInteger(0)
        val legacySummaryCalls = AtomicInteger(0)
        val legacyStation = pumpStation("kv-legacy-fallback") {
            pathExecutionShape = PathExecutionShape.MultiPath
            waitPolicy {
                joinAllPathsOnMultiDispatch = true
                defaultTimeoutMs = 10_000L
            }
            maxTurns = 2
            backgroundTurnInterval = 5
            memory {
                mode = PumpStationMemoryManagementMode.Hybrid
                compactionThreshold = 0.95
            }
            judgeAgent = scriptPipe("""{"isComplete":false,"shouldTerminate":false,"reason":"keep going"}""")
            dispatchAgent = scriptPipe(
                """{"paths":[{"pathName":"p1","inputData":{},"pathSelectionRationale":"step"}],"batchRationale":"go"}"""
            )
            lorebookAgent = scriptPipe("""{"loreBookKeys":{}}""") { legacyLorebookCalls.incrementAndGet() }
            summaryAgent = scriptPipe("legacy summary") { legacySummaryCalls.incrementAndGet() }
            path("p1") {
                description = "Work path"
                setExecutionFunction { _, _, _, _ -> MultimodalContent(text = "step output") }
            }
        }
        legacyStation.setTokenBudgetRecursive(TokenBudgetSettings(contextWindowSize = 256_000, maxTokens = 4_096))

        legacyStation.executeLocal(MultimodalContent(text = "task"))
        assertEquals(1, legacyLorebookCalls.get(), "Null lorebookTurnInterval must preserve legacy turn-0 backgroundTurnInterval firing")
        assertEquals(1, legacySummaryCalls.get(), "Null summaryTurnInterval must preserve legacy turn-0 backgroundTurnInterval firing")
    }
}
