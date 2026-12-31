package openrouterPipe

import com.TTT.Context.ConverseData
import com.TTT.Context.ConverseHistory
import com.TTT.Context.ConverseRole
import com.TTT.Context.ContextWindow
import com.TTT.Pipe.MultimodalContent
import env.OpenRouterResponsesInputPart
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class OpenRouterMultiTurnTest
{
    @Test
    fun `OpenRouterPipe buildChatRequestObject emits multi-turn messages from structured converseHistory`()
    {
        val pipe = OpenRouterPipe().apply {
            setSystemPrompt("Router system")
            setModel("anthropic/claude-sonnet-4")
        }
        val history = ConverseHistory().apply {
            add(ConverseData(role = ConverseRole.user, content = MultimodalContent(text = "Task")))
            add(ConverseData(role = ConverseRole.assistant, content = MultimodalContent(text = "Step 1")))
        }
        val content = MultimodalContent(
            text = "Step 2 prompt",
            context = ContextWindow().apply { converseHistory = history }
        )

        val req = pipe.buildChatRequestObject(content, stream = false)

        assertEquals(4, req.messages.size)
        assertEquals("system", req.messages[0].role)
        assertEquals("user", req.messages[1].role)
        assertEquals("Task", req.messages[1].content)
        assertEquals("assistant", req.messages[2].role)
        assertEquals("Step 1", req.messages[2].content)
        assertEquals("user", req.messages[3].role)
        assertEquals("Step 2 prompt", req.messages[3].content)
    }

    @Test
    fun `OpenRouterResponsesRequestSerializer emits output_text for assistant turns`()
    {
        val pipe = OpenRouterPipe().apply {
            setSystemPrompt("Router system")
            setModel("openai/gpt-5.4")
        }
        val history = ConverseHistory().apply {
            add(ConverseData(role = ConverseRole.user, content = MultimodalContent(text = "Hello")))
            add(ConverseData(role = ConverseRole.assistant, content = MultimodalContent(text = "Hi there")))
        }
        val chatReq = pipe.buildChatRequestObject(
            MultimodalContent(text = "Next", context = ContextWindow().apply { converseHistory = history }),
            stream = false
        )

        val responsesReq = OpenRouterResponsesRequestSerializer().convert(chatReq, stream = false)

        assertEquals("Router system", responsesReq.instructions)
        assertEquals(3, responsesReq.input.size)
        assertIs<OpenRouterResponsesInputPart.InputTextPart>(responsesReq.input[0].content.single())
        assertIs<OpenRouterResponsesInputPart.OutputTextPart>(responsesReq.input[1].content.single())
        assertIs<OpenRouterResponsesInputPart.InputTextPart>(responsesReq.input[2].content.single())
    }
}
