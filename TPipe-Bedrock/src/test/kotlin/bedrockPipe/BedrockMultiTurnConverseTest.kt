package bedrockPipe

import aws.sdk.kotlin.services.bedrockruntime.model.ContentBlock
import aws.sdk.kotlin.services.bedrockruntime.model.ConversationRole
import aws.sdk.kotlin.services.bedrockruntime.model.SystemContentBlock
import com.TTT.Context.ConverseData
import com.TTT.Context.ConverseHistory
import com.TTT.Context.ConverseRole
import com.TTT.Context.ContextWindow
import com.TTT.Pipe.BinaryContent
import com.TTT.Pipe.MultimodalContent
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BedrockMultiTurnConverseTest
{
    @Test
    fun `buildBedrockConverseMessages enforces strict alternation and places CachePoints within 4-point cap`()
    {
        val pipe = BedrockMultimodalPipe().apply {
            setSystemPrompt("Bedrock system prompt")
            enableCaching()
        }
        val history = ConverseHistory().apply {
            add(ConverseData(role = ConverseRole.user, content = MultimodalContent(text = "Task")))
            add(ConverseData(role = ConverseRole.assistant, content = MultimodalContent(text = "A1")))
            add(ConverseData(role = ConverseRole.user, content = MultimodalContent(text = "U2")))
            add(ConverseData(role = ConverseRole.assistant, content = MultimodalContent(text = "A2")))
        }
        val content = MultimodalContent(
            text = "Current prompt",
            context = ContextWindow().apply { converseHistory = history }
        )

        val baseRequest = pipe.buildClaudeConverseRequest(listOf(ContentBlock.Text(content.text)), "anthropic.claude-sonnet-4")
        val updated = object : BedrockMultimodalPipe()
        {
            init
            {
                setSystemPrompt("Bedrock system prompt")
                enableCaching()
            }

            fun applyForTest() = applyMultiTurnConverseHistory(baseRequest, content)
        }.applyForTest()

        val msgs = updated.messages.orEmpty()
        assertEquals(5, msgs.size)
        for(i in 1 until msgs.size)
        {
            assertTrue(msgs[i].role != msgs[i - 1].role, "Bedrock Converse requires strict User/Assistant alternation")
        }
        assertEquals(ConversationRole.User, msgs.first().role)
        assertEquals(ConversationRole.User, msgs.last().role)

        // System has CachePoint; messages[1] (lastIndex-3) and messages[3] (lastIndex-1) have CachePoint (total 3 <= 4).
        assertTrue(updated.system?.lastOrNull() is SystemContentBlock.CachePoint)
        assertTrue(msgs[1].content?.lastOrNull() is ContentBlock.CachePoint)
        assertTrue(msgs[3].content?.lastOrNull() is ContentBlock.CachePoint)
    }

    @Test
    fun `syncBedrockTokenUsage records total inputTokens and cache read and creation counts`()
    {
        val pipe = object : BedrockMultimodalPipe()
        {
            init
            {
                enableComprehensiveTokenTracking()
            }

            fun syncForTest() = syncBedrockTokenUsage(rawInput = 400, rawOutput = 150, cacheRead = 9_000, cacheWrite = 600)
        }

        val totalIn = pipe.syncForTest()
        assertEquals(10_000, totalIn)
        assertEquals(10_000, pipe.getTokenUsage().inputTokens)
        assertEquals(150, pipe.getTokenUsage().outputTokens)
        assertEquals(9_000, pipe.getTokenUsage().cacheReadInputTokens)
        assertEquals(600, pipe.getTokenUsage().cacheCreationInputTokens)
    }

    @Test
    fun `buildBedrockConverseMessages preserves historical user images and deduplicates matching trailing binary`()
    {
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        val image = BinaryContent.Bytes(pngBytes, "image/png", "shot.png")
        val history = ConverseHistory().apply {
            add(ConverseData(role = ConverseRole.user, content = MultimodalContent(text = "Screenshot captured", binaryContent = mutableListOf(image))))
            add(ConverseData(role = ConverseRole.assistant, content = MultimodalContent(text = "Closing tab")))
            add(ConverseData(role = ConverseRole.harness, content = MultimodalContent(text = "Tab closed")))
        }
        val content = MultimodalContent(
            text = "Current prompt",
            binaryContent = mutableListOf(image),
            context = ContextWindow().apply { converseHistory = history }
        )

        val pipe = BedrockMultimodalPipe()
        val trailingImageBlock = ContentBlock.Image(
            aws.sdk.kotlin.services.bedrockruntime.model.ImageBlock {
                format = aws.sdk.kotlin.services.bedrockruntime.model.ImageFormat.Png
                source = aws.sdk.kotlin.services.bedrockruntime.model.ImageSource.Bytes(pngBytes)
            }
        )
        val msgs = pipe.buildBedrockConverseMessages(content, listOf(trailingImageBlock))
        val msgsWithImages = msgs.filter { msg -> msg.content.orEmpty().any { it is ContentBlock.Image } }
        assertEquals(1, msgsWithImages.size, "Historical image must appear exactly once on the earlier User turn")
        assertEquals(ConversationRole.User, msgsWithImages.single().role)
        assertTrue(msgsWithImages.single().content.orEmpty().any { it is ContentBlock.Text && it.value == "Screenshot captured" })
    }
}
