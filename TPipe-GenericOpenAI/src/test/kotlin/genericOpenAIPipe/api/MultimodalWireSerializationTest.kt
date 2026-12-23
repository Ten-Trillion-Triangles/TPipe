package genericOpenAIPipe.api

import com.TTT.Context.ContextWindow
import com.TTT.Context.ConverseData
import com.TTT.Context.ConverseHistory
import com.TTT.Context.ConverseRole
import com.TTT.Pipe.BinaryContent
import com.TTT.Pipe.MultimodalContent
import com.TTT.Util.deserialize
import com.TTT.Util.serialize
import genericOpenAIPipe.GenericOpenAIPipe
import genericOpenAIPipe.env.CacheControl
import genericOpenAIPipe.env.ChatMessage
import genericOpenAIPipe.env.ContentBlock
import genericOpenAIPipe.env.GenericOpenAIChatRequest
import genericOpenAIPipe.env.MessageContent
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test
import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Wire-level serialization tests for multimodal images and PDFs across all
 * GenericOpenAI API modes (Anthropic primary, Anthropic secondary
 * [fromGenericOpenAI], OpenAI Chat Completions, and OpenAI Responses).
 */
class MultimodalWireSerializationTest
{
    private val json = Json { ignoreUnknownKeys = true }
    private val sampleBytes = byteArrayOf(1, 2, 3, 4)
    private val sampleBase64 = Base64.getEncoder().encodeToString(sampleBytes)

//=========================================AnthropicRequestSerializer Tests=========================================

    @Test
    fun `AnthropicRequestSerializer emits base64 image blocks for all image MIME types without url field`()
    {
        val mimeTypes = listOf("image/png", "image/jpeg", "image/webp", "image/gif", "image/avif")
        for(mimeType in mimeTypes)
        {
            val req = GenericOpenAIChatRequest(
                model = "claude-sonnet-4-20250514",
                messages = listOf(
                    ChatMessage(
                        role = "user",
                        content = MessageContent.MultimodalContent(
                            listOf(
                                ContentBlock.TextBlock("Describe"),
                                ContentBlock.ImageUrlBlock(url = "data:$mimeType;base64,$sampleBase64")
                            )
                        )
                    )
                ),
                maxTokens = 1024
            )

            val raw = AnthropicRequestSerializer().serialize(req, ApiMode.Anthropic)
            val contentArray = firstMessageContentArray(raw)
            assertEquals(2, contentArray.size, "Expected text + image block for $mimeType")

            val imageBlock = contentArray[1].jsonObject
            assertEquals("image", imageBlock["type"]?.jsonPrimitive?.content)

            val source = imageBlock["source"]!!.jsonObject
            assertEquals("base64", source["type"]?.jsonPrimitive?.content)
            assertEquals(mimeType, source["media_type"]?.jsonPrimitive?.content)
            assertEquals(sampleBase64, source["data"]?.jsonPrimitive?.content)
            assertFalse("url" in source, "Base64 image source must not include 'url' field for $mimeType")
        }
    }

    @Test
    fun `AnthropicRequestSerializer handles data URI extra parameters and whitespace in base64 payload`()
    {
        val req = GenericOpenAIChatRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(
                ChatMessage(
                    role = "user",
                    content = MessageContent.MultimodalContent(
                        listOf(
                            ContentBlock.ImageUrlBlock(url = "data:image/png;charset=utf-8;base64,AQI\nDB A==")
                        )
                    )
                )
            ),
            maxTokens = 1024
        )

        val raw = AnthropicRequestSerializer().serialize(req, ApiMode.Anthropic)
        val contentArray = firstMessageContentArray(raw)
        assertEquals(1, contentArray.size, "Image-only message must not inject empty text block")

        val imageBlock = contentArray[0].jsonObject
        assertEquals("image", imageBlock["type"]?.jsonPrimitive?.content)
        val source = imageBlock["source"]!!.jsonObject
        assertEquals("base64", source["type"]?.jsonPrimitive?.content)
        assertEquals("image/png", source["media_type"]?.jsonPrimitive?.content)
        assertEquals("AQIDBA==", source["data"]?.jsonPrimitive?.content)
        assertFalse("url" in source)
    }

    @Test
    fun `AnthropicRequestSerializer emits url image blocks for http and https URLs without media_type or data`()
    {
        val urls = listOf("https://example.com/photo.png", "http://example.com/photo.jpg")
        for(url in urls)
        {
            val req = GenericOpenAIChatRequest(
                model = "claude-sonnet-4-20250514",
                messages = listOf(
                    ChatMessage(
                        role = "user",
                        content = MessageContent.MultimodalContent(
                            listOf(ContentBlock.ImageUrlBlock(url = url))
                        )
                    )
                ),
                maxTokens = 1024
            )

            val raw = AnthropicRequestSerializer().serialize(req, ApiMode.Anthropic)
            val contentArray = firstMessageContentArray(raw)
            assertEquals(1, contentArray.size)

            val imageBlock = contentArray[0].jsonObject
            assertEquals("image", imageBlock["type"]?.jsonPrimitive?.content)
            val source = imageBlock["source"]!!.jsonObject
            assertEquals("url", source["type"]?.jsonPrimitive?.content)
            assertEquals(url, source["url"]?.jsonPrimitive?.content)
            assertFalse("media_type" in source, "URL image source must not include 'media_type'")
            assertFalse("data" in source, "URL image source must not include 'data'")
        }
    }

    @Test
    fun `AnthropicRequestSerializer emits document blocks for base64 and url PDFs`()
    {
        val base64Req = GenericOpenAIChatRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(
                ChatMessage(
                    role = "user",
                    content = MessageContent.MultimodalContent(
                        listOf(ContentBlock.ImageUrlBlock(url = "data:application/pdf;base64,$sampleBase64"))
                    )
                )
            ),
            maxTokens = 1024
        )
        val base64Raw = AnthropicRequestSerializer().serialize(base64Req, ApiMode.Anthropic)
        val base64Block = firstMessageContentArray(base64Raw)[0].jsonObject
        assertEquals("document", base64Block["type"]?.jsonPrimitive?.content)
        val base64Source = base64Block["source"]!!.jsonObject
        assertEquals("base64", base64Source["type"]?.jsonPrimitive?.content)
        assertEquals("application/pdf", base64Source["media_type"]?.jsonPrimitive?.content)
        assertEquals(sampleBase64, base64Source["data"]?.jsonPrimitive?.content)
        assertFalse("url" in base64Source)

        val urlReq = GenericOpenAIChatRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(
                ChatMessage(
                    role = "user",
                    content = MessageContent.MultimodalContent(
                        listOf(ContentBlock.ImageUrlBlock(url = "https://example.com/report.pdf?download=1"))
                    )
                )
            ),
            maxTokens = 1024
        )
        val urlRaw = AnthropicRequestSerializer().serialize(urlReq, ApiMode.Anthropic)
        val urlBlock = firstMessageContentArray(urlRaw)[0].jsonObject
        assertEquals("document", urlBlock["type"]?.jsonPrimitive?.content)
        val urlSource = urlBlock["source"]!!.jsonObject
        assertEquals("url", urlSource["type"]?.jsonPrimitive?.content)
        assertEquals("https://example.com/report.pdf?download=1", urlSource["url"]?.jsonPrimitive?.content)
        assertFalse("media_type" in urlSource)
        assertFalse("data" in urlSource)

        val extensionlessPdfReq = GenericOpenAIChatRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(
                ChatMessage(
                    role = "user",
                    content = MessageContent.MultimodalContent(
                        listOf(
                            ContentBlock.ImageUrlBlock(
                                url = "https://example.com/download/123",
                                detail = "auto",
                                mimeType = "application/pdf"
                            )
                        )
                    )
                )
            ),
            maxTokens = 1024
        )
        val extRaw = AnthropicRequestSerializer().serialize(extensionlessPdfReq, ApiMode.Anthropic)
        val extBlock = firstMessageContentArray(extRaw)[0].jsonObject
        assertEquals("document", extBlock["type"]?.jsonPrimitive?.content)
        val extSource = extBlock["source"]!!.jsonObject
        assertEquals("url", extSource["type"]?.jsonPrimitive?.content)
        assertEquals("https://example.com/download/123", extSource["url"]?.jsonPrimitive?.content)
        assertFalse("media_type" in extSource)
        assertFalse("data" in extSource)
    }

    @Test
    fun `AnthropicRequestSerializer applies cache_control to trailing image and document blocks`()
    {
        val req = GenericOpenAIChatRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(
                ChatMessage(
                    role = "user",
                    content = MessageContent.MultimodalContent(
                        listOf(ContentBlock.ImageUrlBlock(url = "data:image/png;base64,$sampleBase64"))
                    )
                ),
                ChatMessage(
                    role = "assistant",
                    content = MessageContent.TextContent("Seen image.")
                ),
                ChatMessage(
                    role = "user",
                    content = MessageContent.MultimodalContent(
                        listOf(ContentBlock.ImageUrlBlock(url = "data:application/pdf;base64,$sampleBase64"))
                    )
                ),
                ChatMessage(
                    role = "assistant",
                    content = MessageContent.TextContent("Seen PDF.")
                ),
                ChatMessage(
                    role = "user",
                    content = MessageContent.TextContent("Summarize both.")
                )
            ),
            maxTokens = 1024,
            cacheControl = CacheControl(type = "ephemeral", ttl = null)
        )

        val raw = AnthropicRequestSerializer().serialize(req, ApiMode.Anthropic)
        val messages = json.parseToJsonElement(raw).jsonObject["messages"]!!.jsonArray
        // lastIndex = 4 -> breakpoints at 1 (assistant) and 3 (assistant); shift to 0 & 2 by having 4 messages:
        assertEquals(5, messages.size)

        val reqFour = req.copy(messages = req.messages.dropLast(1))
        val rawFour = AnthropicRequestSerializer().serialize(reqFour, ApiMode.Anthropic)
        val messagesFour = json.parseToJsonElement(rawFour).jsonObject["messages"]!!.jsonArray
        // lastIndex = 3 -> breakpoints at index 0 (image) and index 2 (document)
        val imgBlockFour = messagesFour[0].jsonObject["content"]!!.jsonArray[0].jsonObject
        val docBlockFour = messagesFour[2].jsonObject["content"]!!.jsonArray[0].jsonObject
        assertEquals("image", imgBlockFour["type"]?.jsonPrimitive?.content)
        assertEquals("document", docBlockFour["type"]?.jsonPrimitive?.content)
        val imgCache = imgBlockFour["cache_control"]?.jsonObject
        val docCache = docBlockFour["cache_control"]?.jsonObject
        assertEquals("ephemeral", imgCache?.get("type")?.jsonPrimitive?.content)
        assertEquals("ephemeral", docCache?.get("type")?.jsonPrimitive?.content)
    }

    @Test
    fun `AnthropicRequestSerializer rejects malformed and unsupported ImageUrlBlock sources`()
    {
        val invalidUrls = listOf(
            "",
            "data:image/png,notbase64",
            "data:image/png;base64,",
            "data:;base64,AAAA",
            "s3://bucket/image.png",
            "file:///tmp/image.png",
            "data:video/mp4;base64,AAAA",
            "data:application/octet-stream;base64,AAAA"
        )

        for(url in invalidUrls)
        {
            val req = GenericOpenAIChatRequest(
                model = "claude-sonnet-4-20250514",
                messages = listOf(
                    ChatMessage(
                        role = "user",
                        content = MessageContent.MultimodalContent(
                            listOf(ContentBlock.ImageUrlBlock(url = url))
                        )
                    )
                ),
                maxTokens = 1024
            )

            assertFailsWith<IllegalArgumentException>(message = "Expected IllegalArgumentException for '$url'") {
                AnthropicRequestSerializer().serialize(req, ApiMode.Anthropic)
            }
        }
    }

//=========================================Secondary Anthropic Path Tests===========================================

    @Test
    fun `fromGenericOpenAI and OpenAIRequestSerializer Anthropic mode match AnthropicRequestSerializer`()
    {
        val req = GenericOpenAIChatRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(
                ChatMessage(role = "system", content = MessageContent.PlainContent("Be precise.")),
                ChatMessage(
                    role = "user",
                    content = MessageContent.MultimodalContent(
                        listOf(
                            ContentBlock.TextBlock("Check these"),
                            ContentBlock.ImageUrlBlock(url = "data:image/png;base64,$sampleBase64"),
                            ContentBlock.ImageUrlBlock(url = "https://example.com/chart.webp"),
                            ContentBlock.ImageUrlBlock(url = "data:application/pdf;base64,$sampleBase64")
                        )
                    )
                ),
                ChatMessage(role = "assistant", content = MessageContent.PlainContent("Done."))
            ),
            maxTokens = 1024,
            cacheControl = CacheControl(type = "ephemeral", ttl = "5m")
        )

        val primary = json.parseToJsonElement(AnthropicRequestSerializer().serialize(req, ApiMode.Anthropic))
        val secondary = json.parseToJsonElement(OpenAIRequestSerializer().serialize(req, ApiMode.Anthropic))
        val fromFn = json.parseToJsonElement(serialize(fromGenericOpenAI(req), encodedefault = false))

        assertEquals(primary, secondary, "OpenAIRequestSerializer(ApiMode.Anthropic) must match AnthropicRequestSerializer")
        assertEquals(primary, fromFn, "fromGenericOpenAI() must match AnthropicRequestSerializer")
    }

    @Test
    fun `fromGenericOpenAI applies cache_control to trailing image and document blocks`()
    {
        val req = GenericOpenAIChatRequest(
            model = "claude-sonnet-4-20250514",
            messages = listOf(
                ChatMessage(
                    role = "user",
                    content = MessageContent.MultimodalContent(
                        listOf(ContentBlock.ImageUrlBlock(url = "data:image/png;base64,$sampleBase64"))
                    )
                ),
                ChatMessage(role = "assistant", content = MessageContent.TextContent("OK")),
                ChatMessage(
                    role = "user",
                    content = MessageContent.MultimodalContent(
                        listOf(ContentBlock.ImageUrlBlock(url = "data:application/pdf;base64,$sampleBase64"))
                    )
                ),
                ChatMessage(role = "assistant", content = MessageContent.TextContent("OK2"))
            ),
            maxTokens = 1024,
            cacheControl = CacheControl(type = "ephemeral", ttl = null)
        )

        val raw = serialize(fromGenericOpenAI(req), encodedefault = false)
        val messages = json.parseToJsonElement(raw).jsonObject["messages"]!!.jsonArray
        assertEquals(
            "ephemeral",
            messages[0].jsonObject["content"]!!.jsonArray[0].jsonObject["cache_control"]?.jsonObject?.get("type")?.jsonPrimitive?.content
        )
        assertEquals(
            "ephemeral",
            messages[2].jsonObject["content"]!!.jsonArray[0].jsonObject["cache_control"]?.jsonObject?.get("type")?.jsonPrimitive?.content
        )
    }

//=========================================OpenAI Chat Completions Tests============================================

    @Test
    fun `OpenAIRequestSerializer emits standard OpenAI content array and nested image_url object`()
    {
        val req = GenericOpenAIChatRequest(
            model = "gpt-4o",
            messages = listOf(
                ChatMessage(role = "system", content = MessageContent.PlainContent("System note")),
                ChatMessage(
                    role = "user",
                    content = MessageContent.MultimodalContent(
                        listOf(
                            ContentBlock.TextBlock("Look at both"),
                            ContentBlock.ImageUrlBlock(url = "data:image/png;base64,$sampleBase64", detail = "high"),
                            ContentBlock.ImageUrlBlock(url = "https://example.com/a.png", detail = null)
                        )
                    )
                ),
                ChatMessage(role = "assistant", content = MessageContent.TextContent("Got it"))
            )
        )

        val raw = OpenAIRequestSerializer().serialize(req, ApiMode.OpenAI)
        val messages = json.parseToJsonElement(raw).jsonObject["messages"]!!.jsonArray

        // TextContent and PlainContent remain raw strings
        assertEquals("System note", (messages[0].jsonObject["content"] as JsonPrimitive).content)
        assertEquals("Got it", (messages[2].jsonObject["content"] as JsonPrimitive).content)

        // MultimodalContent must be a JSON array, NOT {"type": "multi", "blocks": [...]}
        val contentElem = messages[1].jsonObject["content"]
        assertIs<JsonArray>(contentElem, "OpenAI Chat Completions multimodal content must be a JSON array, got: $contentElem")
        assertEquals(3, contentElem.size)

        val textPart = contentElem[0].jsonObject
        assertEquals("text", textPart["type"]?.jsonPrimitive?.content)
        assertEquals("Look at both", textPart["text"]?.jsonPrimitive?.content)

        val highImgPart = contentElem[1].jsonObject
        assertEquals("image_url", highImgPart["type"]?.jsonPrimitive?.content)
        val highImgObj = assertIs<JsonObject>(highImgPart["image_url"], "image_url must be a JSON object")
        assertEquals("data:image/png;base64,$sampleBase64", highImgObj["url"]?.jsonPrimitive?.content)
        assertEquals("high", highImgObj["detail"]?.jsonPrimitive?.content)

        val nullDetailImgPart = contentElem[2].jsonObject
        val nullDetailImgObj = assertIs<JsonObject>(nullDetailImgPart["image_url"])
        assertEquals("https://example.com/a.png", nullDetailImgObj["url"]?.jsonPrimitive?.content)
        assertFalse("detail" in nullDetailImgObj, "detail must be omitted when null")
    }

    @Test
    fun `ChatMessage deserializes raw strings, standard OpenAI arrays, and legacy object wrappers`()
    {
        val plain = deserialize<ChatMessage>("""{"role":"user","content":"hello"}""")
        assertEquals("hello", (plain?.content as MessageContent.TextContent).text)

        val legacyText = deserialize<ChatMessage>("""{"role":"user","content":{"type":"text","text":"legacy"}}""")
        assertEquals("legacy", (legacyText?.content as MessageContent.TextContent).text)

        val legacyPlain = deserialize<ChatMessage>("""{"role":"user","content":{"type":"plain","content":"plain-legacy"}}""")
        assertEquals("plain-legacy", (legacyPlain?.content as MessageContent.TextContent).text)

        val standardArray = deserialize<ChatMessage>(
            """{"role":"user","content":[{"type":"text","text":"hi"},{"type":"image_url","image_url":{"url":"https://example.com/x.png","detail":"low"}}]}"""
        )
        val arrayContent = assertIs<MessageContent.MultimodalContent>(standardArray?.content)
        assertEquals(2, arrayContent.blocks.size)
        assertEquals("hi", (arrayContent.blocks[0] as ContentBlock.TextBlock).text)
        val arrayImg = arrayContent.blocks[1] as ContentBlock.ImageUrlBlock
        assertEquals("https://example.com/x.png", arrayImg.url)
        assertEquals("low", arrayImg.detail)

        val legacyMulti = deserialize<ChatMessage>(
            """{"role":"user","content":{"type":"multi","blocks":[{"type":"text","text":"old"},{"type":"image_url","image_url":"https://example.com/old.png"}]}}"""
        )
        val multiContent = assertIs<MessageContent.MultimodalContent>(legacyMulti?.content)
        assertEquals(2, multiContent.blocks.size)
        assertEquals("old", (multiContent.blocks[0] as ContentBlock.TextBlock).text)
        assertEquals("https://example.com/old.png", (multiContent.blocks[1] as ContentBlock.ImageUrlBlock).url)
    }

//=========================================HTTP-Boundary MockEngine Tests===========================================

    @Test
    fun `GenericOpenAIPipe sends valid image and PDF payloads at HTTP boundary across all ApiModes`() = runBlocking<Unit>
    {
        val imageContent = MultimodalContent(
            text = "Inspect screenshot",
            binaryContent = mutableListOf(BinaryContent.Bytes(sampleBytes, "image/png", "shot.png"))
        )

        val anthropicBody = captureRequestBody(ApiMode.Anthropic, imageContent)
        val anthropicContent = firstMessageContentArray(anthropicBody)
        assertEquals("text", anthropicContent[0].jsonObject["type"]?.jsonPrimitive?.content)
        assertEquals("Inspect screenshot", anthropicContent[0].jsonObject["text"]?.jsonPrimitive?.content)
        val anthropicImg = anthropicContent[1].jsonObject
        assertEquals("image", anthropicImg["type"]?.jsonPrimitive?.content)
        assertEquals("base64", anthropicImg["source"]!!.jsonObject["type"]?.jsonPrimitive?.content)
        assertEquals("image/png", anthropicImg["source"]!!.jsonObject["media_type"]?.jsonPrimitive?.content)
        assertEquals(sampleBase64, anthropicImg["source"]!!.jsonObject["data"]?.jsonPrimitive?.content)

        val pdfContent = MultimodalContent(
            text = "Read PDF",
            binaryContent = mutableListOf(BinaryContent.Bytes(sampleBytes, "application/pdf", "doc.pdf"))
        )
        val anthropicPdfBody = captureRequestBody(ApiMode.Anthropic, pdfContent)
        val anthropicPdfBlock = firstMessageContentArray(anthropicPdfBody)[1].jsonObject
        assertEquals("document", anthropicPdfBlock["type"]?.jsonPrimitive?.content)
        assertEquals("application/pdf", anthropicPdfBlock["source"]!!.jsonObject["media_type"]?.jsonPrimitive?.content)
        assertEquals(sampleBase64, anthropicPdfBlock["source"]!!.jsonObject["data"]?.jsonPrimitive?.content)

        val openAiBody = captureRequestBody(ApiMode.OpenAI, imageContent)
        val openAiContent = assertIs<JsonArray>(
            json.parseToJsonElement(openAiBody).jsonObject["messages"]!!.jsonArray[0].jsonObject["content"]
        )
        assertEquals("image_url", openAiContent[1].jsonObject["type"]?.jsonPrimitive?.content)
        val openAiImgObj = assertIs<JsonObject>(openAiContent[1].jsonObject["image_url"])
        assertEquals("data:image/png;base64,$sampleBase64", openAiImgObj["url"]?.jsonPrimitive?.content)
        assertEquals("auto", openAiImgObj["detail"]?.jsonPrimitive?.content)

        val responsesBody = captureRequestBody(ApiMode.OpenAIResponses, imageContent)
        val responsesContent = json.parseToJsonElement(responsesBody)
            .jsonObject["input"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray
        assertEquals("input_text", responsesContent[0].jsonObject["type"]?.jsonPrimitive?.content)
        assertEquals("input_image", responsesContent[1].jsonObject["type"]?.jsonPrimitive?.content)
        assertEquals("data:image/png;base64,$sampleBase64", responsesContent[1].jsonObject["image_url"]?.jsonPrimitive?.content)
    }

    @Test
    fun `GenericOpenAIPipe preserves image attachment with multi-turn converseHistory across all ApiModes`() = runBlocking<Unit>
    {
        val history = ConverseHistory().apply {
            add(ConverseData(role = ConverseRole.user, content = MultimodalContent(text = "Start")))
            add(ConverseData(role = ConverseRole.assistant, content = MultimodalContent(text = "Ready")))
        }
        val content = MultimodalContent(
            text = "Analyze latest screenshot",
            binaryContent = mutableListOf(BinaryContent.Bytes(sampleBytes, "image/png")),
            context = ContextWindow().apply { converseHistory = history }
        )

        val anthropicBody = captureRequestBody(ApiMode.Anthropic, content)
        val anthropicMsgs = json.parseToJsonElement(anthropicBody).jsonObject["messages"]!!.jsonArray
        assertEquals(3, anthropicMsgs.size)
        val anthropicLastContent = anthropicMsgs.last().jsonObject["content"]!!.jsonArray
        assertEquals("image", anthropicLastContent.last().jsonObject["type"]?.jsonPrimitive?.content)

        val openAiBody = captureRequestBody(ApiMode.OpenAI, content)
        val openAiMsgs = json.parseToJsonElement(openAiBody).jsonObject["messages"]!!.jsonArray
        assertEquals(3, openAiMsgs.size)
        val openAiLastContent = assertIs<JsonArray>(openAiMsgs.last().jsonObject["content"])
        assertEquals("image_url", openAiLastContent.last().jsonObject["type"]?.jsonPrimitive?.content)

        val responsesBody = captureRequestBody(ApiMode.OpenAIResponses, content)
        val responsesInput = json.parseToJsonElement(responsesBody).jsonObject["input"]!!.jsonArray
        assertEquals(3, responsesInput.size)
        val responsesLastContent = responsesInput.last().jsonObject["content"]!!.jsonArray
        assertEquals("input_image", responsesLastContent.last().jsonObject["type"]?.jsonPrimitive?.content)
    }

//=========================================Helpers==================================================================

    private fun firstMessageContentArray(rawJson: String): JsonArray
    {
        val root = json.parseToJsonElement(rawJson).jsonObject
        val messages = root["messages"]!!.jsonArray
        val content = messages[0].jsonObject["content"]
        return assertIs<JsonArray>(content, "Expected messages[0].content to be a JSON array, got: $content")
    }

    private suspend fun captureRequestBody(apiMode: ApiMode, content: MultimodalContent): String
    {
        var capturedBody = ""
        val engine = MockEngine { request ->
            capturedBody = when(val body = request.body)
            {
                is OutgoingContent.ByteArrayContent -> body.bytes().decodeToString()
                else -> body.toString()
            }
            val canned = when(apiMode)
            {
                is ApiMode.Anthropic -> cannedAnthropicBody
                is ApiMode.OpenAI -> cannedChatCompletionsBody
                is ApiMode.OpenAIResponses -> cannedResponsesBody
            }
            respond(
                content = canned,
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            )
        }

        val client = HttpClient(engine)
        val pipe = GenericOpenAIPipe()
            .setApiKey("test-key")
            .setBaseUrl("https://mock.multimodal.test")
            .setApiMode(apiMode)
            .setStreamingEnabled(false)
            .also {
                it.setModel("test-model")
                it.setMaxTokens(1024)
                it.injectHttpClientForTest(client)
            }

        try
        {
            pipe.initForTest()
            val result = pipe.generateContent(content)
            assertNotNull(result)
            return capturedBody
        }
        finally
        {
            pipe.abortForTest()
            client.close()
        }
    }

    private val cannedAnthropicBody = """
        {
          "id": "msg-mm-1",
          "type": "message",
          "role": "assistant",
          "content": [ { "type": "text", "text": "ok" } ],
          "model": "test-model",
          "stop_reason": "end_turn",
          "usage": { "input_tokens": 1, "output_tokens": 1 }
        }
    """.trimIndent()

    private val cannedChatCompletionsBody = """
        {
          "id": "chatcmpl-mm-1",
          "object": "chat.completion",
          "created": 1700000000,
          "model": "test-model",
          "choices": [
            {
              "index": 0,
              "message": { "role": "assistant", "content": "ok" },
              "finish_reason": "stop"
            }
          ],
          "usage": { "prompt_tokens": 1, "completion_tokens": 1, "total_tokens": 2 }
        }
    """.trimIndent()

    private val cannedResponsesBody = """
        {
          "id": "resp-mm-1",
          "object": "response",
          "created_at": 1700000000,
          "status": "completed",
          "model": "test-model",
          "output": [
            {
              "type": "message",
              "id": "msg-resp-1",
              "role": "assistant",
              "status": "completed",
              "content": [ { "type": "output_text", "text": "ok", "annotations": [] } ]
            }
          ],
          "usage": { "input_tokens": 1, "output_tokens": 1, "total_tokens": 2 }
        }
    """.trimIndent()
}
