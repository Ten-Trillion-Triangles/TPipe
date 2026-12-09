package genericOpenAIPipe

import com.TTT.Pipe.MultimodalContent
import com.sun.net.httpserver.HttpServer
import genericOpenAIPipe.api.AnthropicResponseParser
import genericOpenAIPipe.api.ApiMode
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Verifies that [GenericOpenAIPipe] populates `pipe.getTokenUsage()` cache metrics
 * (`cacheReadInputTokens` and `cacheCreationInputTokens`) for both Anthropic streaming
 * and non-streaming responses.
 */
class GenericOpenAICacheTokenUsageTest
{
    @Test
    fun `AnthropicResponseParser preserves cache_read_input_tokens and cache_creation_input_tokens`()
    {
        val json = """
            {
              "id": "msg_1",
              "type": "message",
              "role": "assistant",
              "model": "MiniMax-M3.1-Flash",
              "content": [{"type": "text", "text": "hello"}],
              "stop_reason": "end_turn",
              "usage": {
                "input_tokens": 5000,
                "output_tokens": 120,
                "cache_read_input_tokens": 3600,
                "cache_creation_input_tokens": 900
              }
            }
        """.trimIndent()

        val parsed = AnthropicResponseParser(Json { ignoreUnknownKeys = true }).parse(json, ApiMode.Anthropic)
        assertEquals(3600, parsed.usage?.promptTokensDetails?.cachedTokens)
        assertEquals(900, parsed.usage?.promptTokensDetails?.cacheCreationTokens)
    }

    @Test
    fun `GenericOpenAIPipe streaming Anthropic mode updates pipeTokenUsage cache metrics`() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val sseBody = listOf(
            "event: message_start",
            """data: {"type":"message_start","message":{"id":"msg_s1","type":"message","role":"assistant","model":"MiniMax-M3.1-Flash","content":[],"usage":{"input_tokens":6000,"output_tokens":0,"cache_read_input_tokens":4500,"cache_creation_input_tokens":500}}}""",
            "",
            "event: content_block_delta",
            """data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"ok"}}""",
            "",
            "event: message_delta",
            """data: {"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":25}}""",
            "",
            "event: message_stop",
            """data: {"type":"message_stop"}""",
            ""
        ).joinToString("\n")

        server.createContext("/v1/messages") { exchange ->
            val bytes = sseBody.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try
        {
            val pipe = GenericOpenAIPipe().apply {
                setApiMode(ApiMode.Anthropic)
                setBaseUrl("http://127.0.0.1:${server.address.port}")
                setApiKey("test-key")
                setModel("MiniMax-M3.1-Flash")
                setStreamingEnabled(true)
                enableComprehensiveTokenTracking()
                init()
            }

            val result = pipe.execute(MultimodalContent(text = "ping"))
            assertEquals("ok", result.text)
            assertEquals(4500, pipe.getTokenUsage().totalCacheReadInputTokens)
            assertEquals(500, pipe.getTokenUsage().totalCacheCreationInputTokens)
        }
        finally
        {
            server.stop(0)
        }
    }
}
