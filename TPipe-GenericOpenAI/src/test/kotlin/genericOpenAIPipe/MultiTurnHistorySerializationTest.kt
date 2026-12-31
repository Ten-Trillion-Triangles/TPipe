package genericOpenAIPipe

import com.TTT.Context.ConverseData
import com.TTT.Context.ConverseHistory
import com.TTT.Context.ConverseRole
import com.TTT.Context.ContextWindow
import com.TTT.Pipe.MultimodalContent
import genericOpenAIPipe.api.AnthropicContentBlock
import genericOpenAIPipe.api.AnthropicMessagesRequest
import genericOpenAIPipe.api.AnthropicRequestSerializer
import genericOpenAIPipe.api.ApiMode
import genericOpenAIPipe.api.OpenAIResponsesRequestSerializer
import genericOpenAIPipe.api.fromGenericOpenAI
import genericOpenAIPipe.env.CacheControl
import genericOpenAIPipe.env.ChatMessage
import genericOpenAIPipe.env.GenericOpenAIChatRequest
import genericOpenAIPipe.env.MessageContent
import genericOpenAIPipe.env.OpenAIResponsesInputPart
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MultiTurnHistorySerializationTest
{
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `GenericOpenAIPipe buildMessagesForContent emits multi-turn messages from structured converseHistory`()
    {
        val pipe = GenericOpenAIPipe().apply {
            setSystemPrompt("System contract")
        }
        val history = ConverseHistory().apply {
            add(ConverseData(role = ConverseRole.user, content = MultimodalContent(text = "Original task")))
            add(ConverseData(role = ConverseRole.assistant, content = MultimodalContent(text = "Step 1 result")))
            add(ConverseData(role = ConverseRole.harness, content = MultimodalContent(text = "Harness note")))
        }
        val content = MultimodalContent(
            text = "Select the next path.",
            context = ContextWindow().apply { converseHistory = history }
        )

        val messages = pipe.buildMessagesForContent(content)

        assertEquals("system", messages[0].role)
        assertEquals("user", messages[1].role)
        assertEquals("Original task", (messages[1].content as MessageContent.TextContent).text)
        assertEquals("assistant", messages[2].role)
        assertEquals("Step 1 result", (messages[2].content as MessageContent.TextContent).text)
        assertEquals("user", messages[3].role)
        assertEquals("Harness note", (messages[3].content as MessageContent.TextContent).text)
        assertEquals("assistant", messages[4].role)
        assertEquals("user", messages[5].role)
        assertEquals("Select the next path.", (messages[5].content as MessageContent.TextContent).text)
    }

    @Test
    fun `AnthropicRequestSerializer places breakpoints on lastIndex-1 and lastIndex-3 within 4-breakpoint cap`()
    {
        val pipe = GenericOpenAIPipe().apply {
            setSystemPrompt("Static system prompt")
        }
        val history = ConverseHistory().apply {
            add(ConverseData(role = ConverseRole.user, content = MultimodalContent(text = "Task")))
            add(ConverseData(role = ConverseRole.assistant, content = MultimodalContent(text = "Turn 1")))
            add(ConverseData(role = ConverseRole.user, content = MultimodalContent(text = "Prompt 1")))
            add(ConverseData(role = ConverseRole.assistant, content = MultimodalContent(text = "Turn 2")))
        }
        val messages = pipe.buildMessagesForContent(
            MultimodalContent(text = "Prompt 2", context = ContextWindow().apply { converseHistory = history })
        )
        val req = GenericOpenAIChatRequest(
            model = "MiniMax-M3.1-Flash",
            messages = messages,
            maxTokens = 1024,
            cacheControl = CacheControl(type = "ephemeral", ttl = null)
        )

        val serialized = AnthropicRequestSerializer().serialize(req, ApiMode.Anthropic)
        val decoded = json.decodeFromString<AnthropicMessagesRequest>(serialized)

        assertEquals(5, decoded.messages.size)
        // System block has 1 breakpoint; messages at index 1 (lastIndex-3) and index 3 (lastIndex-1) have breakpoints (total 3 <= 4).
        assertNotNull(decoded.systemBlocks?.last()?.cacheControl)
        assertNotNull((decoded.messages[1].content.last() as AnthropicContentBlock.TextBlock).cacheControl)
        assertNotNull((decoded.messages[3].content.last() as AnthropicContentBlock.TextBlock).cacheControl)
        assertEquals(null, (decoded.messages[0].content.last() as AnthropicContentBlock.TextBlock).cacheControl)
        assertEquals(null, (decoded.messages[2].content.last() as AnthropicContentBlock.TextBlock).cacheControl)
        assertEquals(null, (decoded.messages[4].content.last() as AnthropicContentBlock.TextBlock).cacheControl)
    }

    @Test
    fun `fromGenericOpenAI mirrors penultimate and lookback message cache breakpoints`()
    {
        val messages = listOf(
            ChatMessage("system", MessageContent.TextContent("System")),
            ChatMessage("user", MessageContent.TextContent("U1")),
            ChatMessage("assistant", MessageContent.TextContent("A1")),
            ChatMessage("user", MessageContent.TextContent("U2")),
            ChatMessage("assistant", MessageContent.TextContent("A2")),
            ChatMessage("user", MessageContent.TextContent("U3"))
        )
        val req = GenericOpenAIChatRequest(
            model = "claude-sonnet-4",
            messages = messages,
            maxTokens = 1024,
            cacheControl = CacheControl(type = "ephemeral", ttl = "5m")
        )

        val anthropicReq = fromGenericOpenAI(req)
        assertNotNull(anthropicReq.systemBlocks?.last()?.cacheControl)
        assertNotNull((anthropicReq.messages[1].content.last() as AnthropicContentBlock.TextBlock).cacheControl)
        assertNotNull((anthropicReq.messages[3].content.last() as AnthropicContentBlock.TextBlock).cacheControl)
    }

    @Test
    fun `OpenAIResponsesRequestSerializer emits output_text for assistant messages and input_text for user`()
    {
        val req = GenericOpenAIChatRequest(
            model = "gpt-5.4",
            messages = listOf(
                ChatMessage("system", MessageContent.TextContent("Sys")),
                ChatMessage("user", MessageContent.TextContent("Task")),
                ChatMessage("assistant", MessageContent.TextContent("Answer")),
                ChatMessage("user", MessageContent.TextContent("Followup"))
            )
        )

        val converted = OpenAIResponsesRequestSerializer().convert(req)
        assertEquals("Sys", converted.instructions)
        assertEquals(3, converted.input.size)
        assertIs<OpenAIResponsesInputPart.InputTextPart>(converted.input[0].content.single())
        assertIs<OpenAIResponsesInputPart.OutputTextPart>(converted.input[1].content.single())
        assertIs<OpenAIResponsesInputPart.InputTextPart>(converted.input[2].content.single())
    }

    @Test
    fun `computeStandardizedInputTokens sums uncached plus cache tokens in Anthropic mode and takes max in OpenAI mode`()
    {
        val anthropicPipe = GenericOpenAIPipe().setApiMode(ApiMode.Anthropic)
        assertEquals(10_000, anthropicPipe.computeStandardizedInputTokens(rawInput = 500, cacheRead = 9_000, cacheCreate = 500))

        val openaiPipe = GenericOpenAIPipe().setApiMode(ApiMode.OpenAI)
        assertEquals(10_000, openaiPipe.computeStandardizedInputTokens(rawInput = 10_000, cacheRead = 9_000, cacheCreate = 0))

        val responsesPipe = GenericOpenAIPipe().setApiMode(ApiMode.OpenAIResponses)
        assertEquals(10_000, responsesPipe.computeStandardizedInputTokens(rawInput = 10_000, cacheRead = 9_500, cacheCreate = 0))
    }
}
