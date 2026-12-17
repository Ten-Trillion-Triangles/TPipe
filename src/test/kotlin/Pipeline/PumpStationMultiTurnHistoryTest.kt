package com.TTT.Pipeline

import com.TTT.Context.ConverseData
import com.TTT.Context.ConverseHistoryMessageBuilder
import com.TTT.Context.ConverseRole
import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.Pipe
import kotlinx.coroutines.runBlocking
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
        assertEquals("Select the next path to invoke.", turn0Content.text)

        // Simulate Turn 0 path completion and Turn 1 dispatch
        station.turnHistory.add(ConverseData(role = ConverseRole.assistant, content = MultimodalContent(text = "Wrote DESIGN.md")))
        val turn1Content = station.buildTurnContent()
        val msgsT0 = ConverseHistoryMessageBuilder.buildMultiTurnMessages(turn0Content.context.converseHistory, turn0Content.text)
        val msgsT1 = ConverseHistoryMessageBuilder.buildMultiTurnMessages(turn1Content.context.converseHistory, turn1Content.text)

        assertEquals(msgsT0[0], msgsT1[0], "Initial user message must remain byte-for-byte identical between T0 and T1")
        assertEquals("assistant", msgsT1[1].role)
        assertEquals("Wrote DESIGN.md", msgsT1[1].text)
        assertEquals("user", msgsT1[2].role)
        assertEquals("Select the next path to invoke.", msgsT1[2].text)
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
}
