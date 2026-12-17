package com.TTT.Pipeline

import com.TTT.Enums.PumpStationForceTarget
import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.Pipe
import com.TTT.Pipe.TokenBudgetSettings
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Proof tests verifying whether [PathExecutionShape.MultiPath] runs post-path phases
 * (`runCompactionPhase`, `postCompactionFunction`, `pruneTurnHistory`) between turns.
 */
class PumpStationMultiPathPostPhaseProofTest
{
    private fun scriptPipe(responseText: String): Pipeline = Pipeline().apply {
        add(object : Pipe()
        {
            override suspend fun generateText(promptInjector: String): String = responseText

            override fun truncateModuleContext(): Pipe = this
        })
    }

    @Test
    fun `MultiPath runs forced compaction and postCompactionFunction between turns`() = runBlocking {
        val events = mutableListOf<PumpStationEvent>()
        var postCompactionCalled = false
        val station = pumpStation("multipath-forced-compaction-proof") {
            pathExecutionShape = PathExecutionShape.MultiPath
            waitPolicy {
                joinAllPathsOnMultiDispatch = true
                defaultTimeoutMs = 30_000L
            }
            maxTurns = 2
            judgeAgent = scriptPipe("""{"isComplete":false,"shouldTerminate":false,"reason":"keep going"}""")
            dispatchAgent = scriptPipe(
                """{"paths":[{"pathName":"p1","inputData":{},"pathSelectionRationale":"step"}],"batchRationale":"go"}"""
            )
            summaryAgent = scriptPipe("compact")
            postCompactionFunction = { latest, _, _ ->
                postCompactionCalled = true
                latest
            }
            path("p1") {
                description = "Work path"
                setExecutionFunction { _, _, _, _ -> MultimodalContent(text = "work output " + "x".repeat(200)) }
            }
        }
        station.setEventObserver { ev -> synchronized(events) { events.add(ev) } }
        station.force(PumpStationForceTarget.Compaction)

        station.executeLocal(MultimodalContent(text = "task"))

        val compactionStartedCount = synchronized(events) { events.count { it is CompactionStarted } }
        assertTrue(compactionStartedCount > 0, "MultiPath must fire CompactionStarted when forced compaction is armed")
        assertTrue(postCompactionCalled, "MultiPath must invoke postCompactionFunction when compaction runs")
    }

    @Test
    fun `MultiPath runs threshold compaction between turns when fill ratio exceeds compactionThreshold`() = runBlocking {
        val events = mutableListOf<PumpStationEvent>()
        val station = pumpStation("multipath-threshold-compaction-proof") {
            pathExecutionShape = PathExecutionShape.MultiPath
            waitPolicy {
                joinAllPathsOnMultiDispatch = true
                defaultTimeoutMs = 30_000L
            }
            maxTurns = 3
            memory {
                mode = PumpStationMemoryManagementMode.Hybrid
                compactionThreshold = 0.25
                strategy = PumpStationCompactionStrategy.Hybrid
            }
            compaction {
                strategy = PumpStationCompactionStrategy.Hybrid
                threshold = 0.25
            }
            judgeAgent = scriptPipe("""{"isComplete":false,"shouldTerminate":false,"reason":"keep going"}""")
            dispatchAgent = scriptPipe(
                """{"paths":[{"pathName":"p1","inputData":{},"pathSelectionRationale":"step"}],"batchRationale":"go"}"""
            )
            summaryAgent = scriptPipe("compact")
            path("p1") {
                description = "Work path"
                setExecutionFunction { _, _, _, _ -> MultimodalContent(text = "payload " + "y".repeat(6_000)) }
            }
        }
        station.setTokenBudgetRecursive(TokenBudgetSettings(contextWindowSize = 4_000, maxTokens = 256))
        station.setEventObserver { ev -> synchronized(events) { events.add(ev) } }

        station.executeLocal(MultimodalContent(text = "task"))

        val compactionStartedCount = synchronized(events) { events.count { it is CompactionStarted } }
        assertTrue(compactionStartedCount > 0, "MultiPath must trigger threshold compaction when fill ratio exceeds 0.25")
    }

    @Test
    fun `MultiPath runs pruneTurnHistory between turns when turnHistory exceeds maxTurnHistorySize`() = runBlocking {
        val station = pumpStation("multipath-prune-history-proof") {
            pathExecutionShape = PathExecutionShape.MultiPath
            waitPolicy {
                joinAllPathsOnMultiDispatch = true
                defaultTimeoutMs = 30_000L
            }
            maxTurns = 4
            judgeAgent = scriptPipe("""{"isComplete":false,"shouldTerminate":false,"reason":"keep going"}""")
            dispatchAgent = scriptPipe(
                """{"paths":[{"pathName":"p1","inputData":{},"pathSelectionRationale":"step"}],"batchRationale":"go"}"""
            )
            path("p1") {
                description = "Work path"
                setExecutionFunction { _, _, _, _ -> MultimodalContent(text = "turn output") }
            }
        }
        station.setMaxTurnHistorySize(2)

        station.executeLocal(MultimodalContent(text = "task"))

        assertTrue(
            station.turnHistory.history.size < 5 &&
                station.turnHistory.history.any { it.content.text.contains("[Summary of ") },
            "MultiPath must prune turnHistory across turns (actual=${station.turnHistory.history.size})"
        )
    }
}
