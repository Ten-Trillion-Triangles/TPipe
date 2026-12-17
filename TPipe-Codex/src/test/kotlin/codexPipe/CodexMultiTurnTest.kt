package codexPipe

import com.TTT.Context.ConverseData
import com.TTT.Context.ConverseHistory
import com.TTT.Context.ConverseRole
import com.TTT.Context.ContextWindow
import com.TTT.Pipe.MultimodalContent
import genericOpenAIPipe.api.ApiMode
import genericOpenAIPipe.api.OpenAIResponsesRequestSerializer
import genericOpenAIPipe.env.GenericOpenAIChatRequest
import genericOpenAIPipe.env.OpenAIResponsesInputPart
import genericOpenAIPipe.env.OpenAIResponsesRequest
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class CodexMultiTurnTest
{
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `Codex pipe builds multi-turn Responses payload with output_text for assistant turns`()
    {
        val pipe = CodexPipes.create("gpt-5.4").apply {
            setSystemPrompt("Codex system")
        }
        val history = ConverseHistory().apply {
            add(ConverseData(role = ConverseRole.user, content = MultimodalContent(text = "Inspect repo")))
            add(ConverseData(role = ConverseRole.assistant, content = MultimodalContent(text = "Read files")))
        }
        val messages = pipe.buildMessagesForContent(
            MultimodalContent(text = "Next step", context = ContextWindow().apply { converseHistory = history })
        )

        val serialized = OpenAIResponsesRequestSerializer().serialize(
            GenericOpenAIChatRequest(model = "gpt-5.4", messages = messages),
            ApiMode.OpenAIResponses
        )
        val converted = json.decodeFromString<OpenAIResponsesRequest>(serialized)

        assertEquals(3, converted.input.size)
        assertEquals("user", converted.input[0].role)
        assertIs<OpenAIResponsesInputPart.InputTextPart>(converted.input[0].content.single())
        assertEquals("assistant", converted.input[1].role)
        assertIs<OpenAIResponsesInputPart.OutputTextPart>(converted.input[1].content.single())
        assertEquals("user", converted.input[2].role)
        assertIs<OpenAIResponsesInputPart.InputTextPart>(converted.input[2].content.single())
    }
}
