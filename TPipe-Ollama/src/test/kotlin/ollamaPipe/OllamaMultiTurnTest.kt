package ollamaPipe

import com.TTT.Context.ConverseData
import com.TTT.Context.ConverseHistory
import com.TTT.Context.ConverseRole
import com.TTT.Context.ContextWindow
import com.TTT.Pipe.BinaryContent
import com.TTT.Pipe.MultimodalContent
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class OllamaMultiTurnTest
{
    @Test
    fun `OllamaPipe buildChatMessages emits multi-turn messages and attaches images only on final user turn`()
    {
        val pipe = OllamaPipe().apply {
            setSystemPrompt("Ollama system")
            setModel("qwen2.5-coder")
        }
        val history = ConverseHistory().apply {
            add(ConverseData(role = ConverseRole.user, content = MultimodalContent(text = "Task")))
            add(ConverseData(role = ConverseRole.assistant, content = MultimodalContent(text = "Done step 1")))
        }
        val content = MultimodalContent(
            text = "Step 2",
            binaryContent = mutableListOf(BinaryContent.Base64String("AQID", "image/png")),
            context = ContextWindow().apply { converseHistory = history }
        )

        val messages = pipe.buildChatMessages(content)

        assertEquals(4, messages.size)
        assertEquals("system", messages[0].role)
        assertEquals("user", messages[1].role)
        assertNull(messages[1].images)
        assertEquals("assistant", messages[2].role)
        assertNull(messages[2].images)
        assertEquals("user", messages[3].role)
        assertEquals("Step 2", messages[3].content)
        assertNotNull(messages[3].images)
        assertEquals(1, messages[3].images?.size)
    }

    @Test
    fun `OllamaPipe buildChatMessages falls back to single user message when history is empty`()
    {
        val pipe = OllamaPipe().apply {
            setSystemPrompt("Ollama system")
        }
        val messages = pipe.buildChatMessages(MultimodalContent(text = "Hello"))

        assertEquals(2, messages.size)
        assertEquals("system", messages[0].role)
        assertEquals("user", messages[1].role)
        assertEquals("Hello", messages[1].content)
    }
}
