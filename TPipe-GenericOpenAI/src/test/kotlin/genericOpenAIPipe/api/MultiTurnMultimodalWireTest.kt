package genericOpenAIPipe.api

import com.TTT.Context.ContextWindow
import com.TTT.Context.ConverseData
import com.TTT.Context.ConverseHistory
import com.TTT.Context.ConverseRole
import com.TTT.Pipe.BinaryContent
import com.TTT.Pipe.MultimodalContent
import genericOpenAIPipe.GenericOpenAIPipe
import genericOpenAIPipe.env.ContentBlock
import genericOpenAIPipe.env.GenericOpenAIChatRequest
import genericOpenAIPipe.env.MessageContent
import genericOpenAIPipe.env.OpenAIResponsesInputPart
import genericOpenAIPipe.env.OpenAIResponsesRequest
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class MultiTurnMultimodalWireTest
{
    private val json = Json { ignoreUnknownKeys = true }
    private val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    private fun buildContentWithHistoricalImage(currentBinaries: MutableList<BinaryContent> = mutableListOf()): MultimodalContent
    {
        val image = BinaryContent.Bytes(pngBytes, "image/png", "wiki.png")
        val history = ConverseHistory().apply {
            add(ConverseData(role = ConverseRole.user, content = MultimodalContent(text = "Open wikipedia and screenshot")))
            add(ConverseData(role = ConverseRole.assistant, content = MultimodalContent(text = "Calling browser.screenshot")))
            add(ConverseData(role = ConverseRole.harness, content = MultimodalContent(text = "Browser screenshot captured", binaryContent = mutableListOf(image))))
            add(ConverseData(role = ConverseRole.assistant, content = MultimodalContent(text = "Closing browser session")))
            add(ConverseData(role = ConverseRole.harness, content = MultimodalContent(text = "Session closed")))
        }
        return MultimodalContent(
            text = "Select the next path to invoke.",
            binaryContent = currentBinaries,
            context = ContextWindow().apply { converseHistory = history }
        )
    }

    @Test
    fun `OpenAI Chat Completions preserves historical user image without duplicating on final prompt`()
    {
        val image = BinaryContent.Bytes(pngBytes, "image/png", "wiki.png")
        val pipe = GenericOpenAIPipe().apply {
            setApiMode(ApiMode.OpenAI)
            setSystemPrompt("System prompt")
        }

        val messages = pipe.buildMessagesForContent(buildContentWithHistoricalImage(mutableListOf(image)))
        val imageMessages = messages.filter { msg ->
            msg.content is MessageContent.MultimodalContent &&
                (msg.content as MessageContent.MultimodalContent).blocks.any { it is ContentBlock.ImageUrlBlock }
        }
        assertEquals(1, imageMessages.size, "Historical image must appear exactly once across all messages")
        assertEquals("user", imageMessages.single().role)

        val blocks = (imageMessages.single().content as MessageContent.MultimodalContent).blocks
        assertTrue(blocks.any { it is ContentBlock.TextBlock && it.text == "Browser screenshot captured" })
        assertTrue(blocks.any { it is ContentBlock.ImageUrlBlock && it.url.startsWith("data:image/png;base64,") })
    }

    @Test
    fun `Anthropic Messages serializes historical user image block with cache control and no duplicate`()
    {
        val image = BinaryContent.Bytes(pngBytes, "image/png", "wiki.png")
        val pipe = GenericOpenAIPipe().apply {
            setApiMode(ApiMode.Anthropic)
            setSystemPrompt("System prompt")
            setModel("MiniMax-M3.1-Flash")
            setMaxTokens(4096)
            setCacheControl("ephemeral")
        }

        val messages = pipe.buildMessagesForContent(buildContentWithHistoricalImage(mutableListOf(image)))
        val serialized = AnthropicRequestSerializer().serialize(
            GenericOpenAIChatRequest(
                model = "MiniMax-M3.1-Flash",
                messages = messages,
                maxTokens = 4096,
                cacheControl = genericOpenAIPipe.env.CacheControl(type = "ephemeral", ttl = null)
            ),
            ApiMode.Anthropic
        )
        val decoded = json.decodeFromString<AnthropicMessagesRequest>(serialized)
        val imageMsgs = decoded.messages.filter { msg ->
            msg.content.any { it is AnthropicContentBlock.ImageBlock }
        }
        assertEquals(1, imageMsgs.size, "Anthropic request must include historical image exactly once")
        assertEquals("user", imageMsgs.single().role)
    }

    @Test
    fun `OpenAI Responses serializes historical user input_image and keeps assistant output_text`()
    {
        val image = BinaryContent.Bytes(pngBytes, "image/png", "wiki.png")
        val pipe = GenericOpenAIPipe().apply {
            setApiMode(ApiMode.OpenAIResponses)
            setSystemPrompt("System prompt")
            setModel("DeepSeek-Flash")
        }

        val messages = pipe.buildMessagesForContent(buildContentWithHistoricalImage(mutableListOf(image)))
        val serialized = OpenAIResponsesRequestSerializer().serialize(
            GenericOpenAIChatRequest(model = "DeepSeek-Flash", messages = messages),
            ApiMode.OpenAIResponses
        )
        val decoded = json.decodeFromString<OpenAIResponsesRequest>(serialized)
        val imageItems = decoded.input.filter { item ->
            item.content.any { it is OpenAIResponsesInputPart.InputImagePart }
        }
        assertEquals(1, imageItems.size, "Responses request must include historical image exactly once")
        assertEquals("user", imageItems.single().role)

        val assistantItems = decoded.input.filter { it.role == "assistant" }
        assertTrue(assistantItems.isNotEmpty())
        assistantItems.forEach { item ->
            item.content.forEach { part -> assertIs<OpenAIResponsesInputPart.OutputTextPart>(part) }
        }
    }

    @Test
    fun `distinct new current-turn image is still attached to final user message alongside historical image`()
    {
        val newImage = BinaryContent.Bytes(byteArrayOf(1, 2, 3, 4), "image/png", "second.png")
        val pipe = GenericOpenAIPipe().apply {
            setApiMode(ApiMode.OpenAI)
        }

        val messages = pipe.buildMessagesForContent(buildContentWithHistoricalImage(mutableListOf(newImage)))
        val imageMessages = messages.filter { msg ->
            msg.content is MessageContent.MultimodalContent &&
                (msg.content as MessageContent.MultimodalContent).blocks.any { it is ContentBlock.ImageUrlBlock }
        }
        assertEquals(2, imageMessages.size, "Both the historical image and distinct new image must be sent")
        assertEquals(messages.last(), imageMessages.last())
    }
}
