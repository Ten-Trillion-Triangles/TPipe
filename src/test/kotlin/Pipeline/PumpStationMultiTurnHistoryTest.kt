package com.TTT.Pipeline

import com.TTT.Context.ConverseData
import com.TTT.Context.ConverseHistoryMessageBuilder
import com.TTT.Context.ConverseRole
import com.TTT.Pipe.BinaryContent
import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.Pipe
import com.TTT.Pipe.TokenBudgetSettings
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PumpStationMultiTurnHistoryTest
{
    @Test
    fun `originalInput is anchored in structured history without mutating turnHistory`()
    {
        val station = PumpStation()
        station.taskState.originalInput = MultimodalContent(text = "Build chronicle-kv")
        station.taskState.phase = PumpStationPhase.Dispatch

        val turn0Content = station.buildTurnContent()
        assertEquals(0, station.turnHistory.history.size, "station.turnHistory must not be mutated")
        assertEquals(1, turn0Content.context.converseHistory.history.size)
        assertEquals(ConverseRole.user, turn0Content.context.converseHistory.history[0].role)
        assertEquals("Build chronicle-kv", turn0Content.context.converseHistory.history[0].content.text)
        assertFalse(turn0Content.text.contains("Build chronicle-kv"))
        assertEquals("", turn0Content.text)

        // Simulate Turn 0 path completion and Turn 1 dispatch
        station.turnHistory.add(ConverseData(role = ConverseRole.assistant, content = MultimodalContent(text = "Wrote DESIGN.md")))
        val turn1Content = station.buildTurnContent()
        val msgsT0 = ConverseHistoryMessageBuilder.buildMultiTurnMessages(turn0Content.context.converseHistory, turn0Content.text)
        val msgsT1 = ConverseHistoryMessageBuilder.buildMultiTurnMessages(turn1Content.context.converseHistory, turn1Content.text)

        assertEquals(1, msgsT0.size, "Turn 0 must not synthesize an assistant acknowledgment bridge")
        assertEquals("user", msgsT0[0].role)
        assertEquals("Build chronicle-kv", msgsT0[0].text)
        assertEquals(msgsT0[0], msgsT1[0], "Initial user message must remain byte-for-byte identical between T0 and T1")
        assertEquals("assistant", msgsT1[1].role)
        assertEquals("Wrote DESIGN.md", msgsT1[1].text)
        assertEquals("user", msgsT1[2].role)
        assertEquals("Select the next path to invoke.", msgsT1[2].text)
    }

    @Test
    fun `blank entryUserPrompt omits placeholder task claim in default system prompts`()
    {
        val station = PumpStation()
        station.entryUserPrompt = ""

        val dispatchPrompt = station.buildDispatchSystemPrompt()
        val judgePrompt = station.buildJudgeSystemPrompt()
        val goalPrompt = station.buildGoalSystemPrompt()

        assertFalse(dispatchPrompt.contains("The original task is: \n"))
        assertTrue(dispatchPrompt.contains("first user message in the conversation history"))
        assertTrue(judgePrompt.contains("first user message in the conversation history"))
        assertTrue(goalPrompt.contains("first user message in the conversation history"))

        station.entryUserPrompt = "Ship feature X"
        assertTrue(station.buildDispatchSystemPrompt().contains("The original task is: Ship feature X"))
        assertTrue(station.buildJudgeSystemPrompt().contains("The original task is: Ship feature X"))
        assertTrue(station.buildGoalSystemPrompt().contains("The original task is: Ship feature X"))
    }

    @Test
    fun `pipe execute accepts blank text when structured converseHistory is populated`() = runBlocking {
        var receivedCount = 0
        val pipe = object : Pipe()
        {
            override suspend fun generateContent(content: MultimodalContent): MultimodalContent
            {
                receivedCount = content.context.converseHistory.history.size
                return MultimodalContent(text = "ok")
            }

            override suspend fun generateText(promptInjector: String): String = ""

            override fun truncateModuleContext(): Pipe = this
        }

        val input = MultimodalContent(text = "").apply {
            context.converseHistory.add(ConverseData(role = ConverseRole.user, content = MultimodalContent(text = "Create skill")))
        }

        val out = pipe.execute(input)
        assertEquals("ok", out.text)
        assertEquals(1, receivedCount)
    }

    @Test
    fun `generateText-only Pipe subclass receives fallback CONVERSATION HISTORY`() = runBlocking {
        var capturedPrompt = ""
        val customPipe = object : Pipe()
        {
            override suspend fun generateText(promptInjector: String): String
            {
                capturedPrompt = promptInjector
                return "ok"
            }

            override fun truncateModuleContext(): Pipe = this
        }

        val station = PumpStation()
        station.taskState.originalInput = MultimodalContent(text = "Original Task")
        station.turnHistory.add(ConverseData(role = ConverseRole.assistant, content = MultimodalContent(text = "Step 1 done")))
        val content = station.buildTurnContent()

        val result = customPipe.generateContent(content)
        assertEquals("ok", result.text)
        assertTrue(capturedPrompt.contains("[CONVERSATION HISTORY]"))
        assertTrue(capturedPrompt.contains("Original Task"))
        assertTrue(capturedPrompt.contains("Step 1 done"))
    }

    @Test
    fun `single-path executePath preserves binaryContent in turnHistory and rawTurnHistory`() = runBlocking {
        val image = BinaryContent.Bytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47), "image/png", "shot.png")
        val station = pumpStation("SinglePathMediaStation") {
            dispatchAgent = Pipeline().apply {
                add(object : Pipe()
                {
                    override suspend fun generateText(promptInjector: String): String = "{}"

                    override fun truncateModuleContext(): Pipe = this
                })
            }
            path("browser_screenshot") {
                description = "Take screenshot"
                setExecutionFunction { _, _, _, _ ->
                    MultimodalContent(text = "Browser screenshot captured", binaryContent = mutableListOf(image))
                }
            }
        }

        val path = station.getPath("browser_screenshot")!!
        val result = station.invokePathInternal(path, MultimodalContent(text = "go"))
        assertEquals(listOf<BinaryContent>(image), result.binaryContent)

        val historyEntry = station.turnHistory.history.last()
        val rawEntry = station.rawTurnHistory.history.last()
        assertEquals(listOf<BinaryContent>(image), historyEntry.content.binaryContent)
        assertEquals(listOf<BinaryContent>(image), rawEntry.content.binaryContent)
    }

    @Test
    fun `MultiPath run keeps screenshot binaryContent across follow-up text-only tool turn`() = runBlocking {
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        val image = BinaryContent.Bytes(pngBytes, "image/png", "wiki.png")
        val capturedInputs = mutableListOf<MultimodalContent>()
        val replies = mutableListOf(
            """{"paths":[{"pathName":"screenshot","pathSelectionRationale":"capture"}],"batchRationale":"step1"}""",
            """{"paths":[{"pathName":"close_session","pathSelectionRationale":"cleanup"}],"batchRationale":"step2"}""",
            """{"paths":[{"pathName":"respond","pathSelectionRationale":"done"}],"batchRationale":"step3"}"""
        )
        val dispatchPipe = Pipeline().apply {
            add(object : Pipe()
            {
                override suspend fun generateContent(content: MultimodalContent): MultimodalContent
                {
                    capturedInputs.add(content)
                    return MultimodalContent(text = replies.removeAt(0))
                }

                override suspend fun generateText(promptInjector: String): String = "{}"

                override fun truncateModuleContext(): Pipe = this
            })
        }

        val station = pumpStation("MultiPathMediaStation") {
            pathExecutionShape = PathExecutionShape.MultiPath
            dispatchAgent = dispatchPipe
            recordMultiPathCallAttribution = true
            path("screenshot") {
                description = "Capture screenshot"
                setExecutionFunction { _, _, _, _ ->
                    MultimodalContent(text = "Browser screenshot captured", binaryContent = mutableListOf(image))
                }
            }
            path("close_session") {
                description = "Close browser session"
                setExecutionFunction { _, _, _, _ ->
                    MultimodalContent(text = "Session closed")
                }
            }
            path("respond") {
                description = "Final answer"
                setExecutionFunction { _, _, _, _ ->
                    MultimodalContent(text = "done").apply { passPipeline = true }
                }
            }
        }

        station.executeLocal(MultimodalContent(text = "Open wikipedia and explain screenshot"))
        assertTrue(capturedInputs.size >= 3, "Expected at least 3 dispatch turns, got ${capturedInputs.size}")

        val turn1Messages = ConverseHistoryMessageBuilder.buildMultiTurnMessages(
            history = capturedInputs[1].context.converseHistory,
            currentUserPrompt = capturedInputs[1].text
        )
        assertEquals(1, turn1Messages.count { it.binaryContent.isNotEmpty() }, "Turn 1 must carry the screenshot once in history")

        val turn2Messages = ConverseHistoryMessageBuilder.buildMultiTurnMessages(
            history = capturedInputs[2].context.converseHistory,
            currentUserPrompt = capturedInputs[2].text
        )
        assertEquals(1, turn2Messages.count { it.binaryContent.isNotEmpty() }, "Turn 2 must still carry the screenshot after close_session")
        assertEquals(listOf<BinaryContent>(image), turn2Messages.first { it.binaryContent.isNotEmpty() }.binaryContent)
    }

    @Test
    fun `saveSnapshot with populated memoryActionResult serializes cleanly via kotlinx Json`()
    {
        val station = PumpStation()
        station.taskState.memoryActionResult = MemoryActionResult(
            memoryMode = PumpStationMemoryManagementMode.Compaction,
            memoryStrategy = PumpStationCompactionStrategy.Whole,
            loreBookActive = false,
            summaryActive = true,
            compactionPercent = 0.75,
            budgetSettings = TokenBudgetSettings(contextWindowSize = 128_000, maxTokens = 8_192)
        )

        val snapshot = station.saveSnapshot()
        val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
        val encoded = json.encodeToString(PumpStationSnapshot.serializer(), snapshot)
        assertTrue(encoded.contains("Compaction"))
        assertTrue(encoded.contains("128000"))
    }
}
