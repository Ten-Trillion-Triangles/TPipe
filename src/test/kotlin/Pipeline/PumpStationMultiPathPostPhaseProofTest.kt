package com.TTT.Pipeline

import com.TTT.Enums.PumpStationForceTarget
import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.Pipe
import com.TTT.Pipe.TokenBudgetSettings
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertFalse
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

    @Test
    fun `MultiPath does not invoke postCompactionFunction when compaction is skipped`() = runBlocking {
        var postCompactionCalled = false
        val events = mutableListOf<PumpStationEvent>()
        val station = pumpStation("multipath-skipped-compaction-proof") {
            pathExecutionShape = PathExecutionShape.MultiPath
            waitPolicy {
                joinAllPathsOnMultiDispatch = true
                defaultTimeoutMs = 30_000L
            }
            maxTurns = 2
            memory {
                mode = PumpStationMemoryManagementMode.Hybrid
                compactionThreshold = 0.99
                strategy = PumpStationCompactionStrategy.Hybrid
            }
            compaction {
                strategy = PumpStationCompactionStrategy.Hybrid
                threshold = 0.99
            }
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
                setExecutionFunction { _, _, _, _ -> MultimodalContent(text = "tiny") }
            }
        }
        station.setTokenBudgetRecursive(TokenBudgetSettings(contextWindowSize = 100_000, maxTokens = 256))
        station.setEventObserver { ev -> synchronized(events) { events.add(ev) } }

        // Below threshold -> SkippedBelowThreshold, must not invoke postCompactionFunction.
        val firstResult = station.runCompactionPhase()
        assertTrue(firstResult is CompactionResult.SkippedBelowThreshold, "Expected SkippedBelowThreshold, got $firstResult")
        assertFalse(
            postCompactionCalled,
            "postCompactionFunction must not fire when CompactionResult is $firstResult"
        )

        // With no summaryAgent and force(Compaction) -> SkippedNoAgent, must not invoke postCompactionFunction.
        var noAgentPostCalled = false
        val noAgentStation = pumpStation("multipath-no-agent-compaction-proof") {
            pathExecutionShape = PathExecutionShape.MultiPath
            dispatchAgent = scriptPipe("{}")
            path("p1") {
                description = "Work path"
                setExecutionFunction { _, _, _, _ -> MultimodalContent(text = "ok") }
            }
            postCompactionFunction = { latest, _, _ ->
                noAgentPostCalled = true
                latest
            }
        }
        noAgentStation.force(PumpStationForceTarget.Compaction)
        val noAgentResult = noAgentStation.runCompactionPhase()
        assertTrue(noAgentResult is CompactionResult.SkippedNoAgent, "Expected SkippedNoAgent, got $noAgentResult")
        assertFalse(
            noAgentPostCalled,
            "postCompactionFunction must not fire when CompactionResult is $noAgentResult"
        )

        // Chunked (Sequential) where a concurrent cursor advance pre-empts compaction ->
        // enters attempt loop, returns DiscardedPreEmpted, emits CompactionCompleted, and hits the post-loop gate.
        var chunkedPostCalled = false
        val chunkedEvents = mutableListOf<PumpStationEvent>()
        lateinit var chunkedStation: PumpStation
        chunkedStation = pumpStation("multipath-chunked-preempted-compaction-proof") {
            pathExecutionShape = PathExecutionShape.MultiPath
            dispatchAgent = scriptPipe("{}")
            summaryAgent = Pipeline().apply {
                add(object : Pipe()
                {
                    override suspend fun generateText(promptInjector: String): String
                    {
                        chunkedStation.compactionCursorWrite = chunkedStation.compactionCursorWrite.copy(
                            generation = chunkedStation.compactionCursorWrite.generation + 10
                        )
                        return "compact"
                    }

                    override fun truncateModuleContext(): Pipe = this
                })
            }
            compaction {
                strategy = PumpStationCompactionStrategy.Chunked
                fanout = ChunkFanoutMode.Sequential
            }
            path("p1") {
                description = "Work path"
                setExecutionFunction { _, _, _, _ -> MultimodalContent(text = "ok") }
            }
            postCompactionFunction = { latest, _, _ ->
                chunkedPostCalled = true
                latest
            }
        }
        chunkedStation.turnHistory.add(
            com.TTT.Context.ConverseData(
                role = com.TTT.Context.ConverseRole.user,
                content = MultimodalContent(text = "turn 1")
            )
        )
        chunkedStation.setEventObserver { ev -> synchronized(chunkedEvents) { chunkedEvents.add(ev) } }
        chunkedStation.force(PumpStationForceTarget.Compaction)
        val chunkedResult = chunkedStation.runCompactionPhase()
        val chunkedCompleted = synchronized(chunkedEvents) { chunkedEvents.filterIsInstance<CompactionCompleted>() }
        assertTrue(
            chunkedResult is CompactionResult.DiscardedPreEmpted,
            "Expected DiscardedPreEmpted when cursor advances concurrently, got $chunkedResult"
        )
        assertTrue(chunkedCompleted.isNotEmpty(), "Expected CompactionCompleted event from post-loop path")
        assertFalse(
            chunkedPostCalled,
            "postCompactionFunction must not fire at post-loop gate when CompactionResult is $chunkedResult"
        )
    }
}
