package com.TTT.Context

import com.TTT.Pipe.MultimodalContent
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConverseHistoryMessageBuilderTest
{
    @Test
    fun `empty history with non-blank prompt emits single user message`()
    {
        val result = ConverseHistoryMessageBuilder.buildMultiTurnMessages(
            history = ConverseHistory(),
            currentUserPrompt = "Select the next path."
        )

        assertEquals(listOf(WireChatMessage(role = "user", text = "Select the next path.")), result)
    }

    @Test
    fun `empty history and blank prompt emits empty list`()
    {
        val result = ConverseHistoryMessageBuilder.buildMultiTurnMessages(
            history = ConverseHistory(),
            currentUserPrompt = "   "
        )

        assertTrue(result.isEmpty())
    }

    @Test
    fun `alternating user and assistant entries preserve order and append current prompt`()
    {
        val history = ConverseHistory().apply {
            add(ConverseRole.user, MultimodalContent(text = "Build chronicle-kv"))
            add(ConverseRole.assistant, MultimodalContent(text = "Created DESIGN.md"))
        }

        val result = ConverseHistoryMessageBuilder.buildMultiTurnMessages(
            history = history,
            currentUserPrompt = "Select the next path."
        )

        assertEquals(
            listOf(
                WireChatMessage(role = "user", text = "Build chronicle-kv"),
                WireChatMessage(role = "assistant", text = "Created DESIGN.md"),
                WireChatMessage(role = "user", text = "Select the next path.")
            ),
            result
        )
    }

    @Test
    fun `consecutive assistant entries insert deterministic separator and preserve prefix byte-for-byte`()
    {
        val historyT1 = ConverseHistory().apply {
            add(ConverseRole.user, MultimodalContent(text = "Task prompt"))
            add(ConverseRole.assistant, MultimodalContent(text = "Path 1 output"))
        }
        val msgsT1 = ConverseHistoryMessageBuilder.buildMultiTurnMessages(
            history = historyT1,
            currentUserPrompt = "Select the next path."
        )

        val historyT2 = ConverseHistory().apply {
            add(ConverseRole.user, MultimodalContent(text = "Task prompt"))
            add(ConverseRole.assistant, MultimodalContent(text = "Path 1 output"))
            add(ConverseRole.assistant, MultimodalContent(text = "Path 2 output"))
        }
        val msgsT2 = ConverseHistoryMessageBuilder.buildMultiTurnMessages(
            history = historyT2,
            currentUserPrompt = "Select the next path."
        )

        assertEquals("user", msgsT2[0].role)
        assertEquals("assistant", msgsT2[1].role)
        assertEquals("user", msgsT2[2].role)
        assertEquals("assistant", msgsT2[3].role)
        assertEquals("user", msgsT2[4].role)

        // Prefix invariant: messages 0..1 from T1 are byte-for-byte identical in T2.
        assertEquals(msgsT1.subList(0, 2), msgsT2.subList(0, 2))
    }

    @Test
    fun `consecutive user and harness entries insert assistant acknowledgment and end on user`()
    {
        val history = ConverseHistory().apply {
            add(ConverseRole.user, MultimodalContent(text = "Initial request"))
            add(ConverseRole.harness, MultimodalContent(text = "[TURN SUMMARY]\nSummary text\n[/TURN SUMMARY]"))
            add(ConverseRole.tool_response, MultimodalContent(text = "Tool output"))
        }

        val result = ConverseHistoryMessageBuilder.buildMultiTurnMessages(
            history = history,
            currentUserPrompt = "Select the next path."
        )

        for(i in 1 until result.size)
        {
            assertFalse(result[i].role == result[i - 1].role, "Adjacent roles must alternate at index $i: $result")
        }

        assertEquals("user", result.first().role)
        assertEquals("user", result.last().role)
        assertEquals("Select the next path.", result.last().text)
    }

    @Test
    fun `leading assistant entry inserts user opener when strict alternation is enabled`()
    {
        val history = ConverseHistory().apply {
            add(ConverseRole.assistant, MultimodalContent(text = "Assistant output"))
        }

        val result = ConverseHistoryMessageBuilder.buildMultiTurnMessages(
            history = history,
            currentUserPrompt = "Next step"
        )

        assertEquals("user", result[0].role)
        assertEquals("assistant", result[1].role)
        assertEquals("Assistant output", result[1].text)
        assertEquals("user", result[2].role)
        assertEquals("Next step", result[2].text)
    }

    @Test
    fun `blank history entries are skipped`()
    {
        val history = ConverseHistory().apply {
            add(ConverseRole.user, MultimodalContent(text = "Hello"))
            add(ConverseRole.assistant, MultimodalContent(text = "   "))
            add(ConverseRole.assistant, MultimodalContent(text = "Real response"))
        }

        val result = ConverseHistoryMessageBuilder.buildMultiTurnMessages(
            history = history,
            currentUserPrompt = "Continue"
        )

        assertEquals(
            listOf(
                WireChatMessage(role = "user", text = "Hello"),
                WireChatMessage(role = "assistant", text = "Real response"),
                WireChatMessage(role = "user", text = "Continue")
            ),
            result
        )
    }

    @Test
    fun `strictAlternation false preserves consecutive roles without separators`()
    {
        val history = ConverseHistory().apply {
            add(ConverseRole.user, MultimodalContent(text = "U1"))
            add(ConverseRole.harness, MultimodalContent(text = "H1"))
        }

        val result = ConverseHistoryMessageBuilder.buildMultiTurnMessages(
            history = history,
            currentUserPrompt = "U2",
            strictAlternation = false
        )

        assertEquals(
            listOf(
                WireChatMessage(role = "user", text = "U1"),
                WireChatMessage(role = "user", text = "H1"),
                WireChatMessage(role = "user", text = "U2")
            ),
            result
        )
    }
}
