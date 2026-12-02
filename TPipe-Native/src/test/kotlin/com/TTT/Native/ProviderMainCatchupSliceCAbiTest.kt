package com.TTT.Native

import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ProviderMainCatchupSliceCAbiTest
{
    private fun readString(call: (ByteArray?, IntArray) -> Int): String
    {
        val size = intArrayOf(0)
        assertEquals(0, call(null, size))
        val buf = ByteArray(size[0])
        assertEquals(0, call(buf, size))
        return String(buf, 0, size[0] - 1, Charsets.UTF_8)
    }

    @Before
    fun setUp()
    {
        TpipeNative.init(null)
    }

    @Test
    fun `C1 GenericOpenAI MantleServiceTier and pipe setters round-trip`()
    {
        assertEquals("default", readString { b, s -> genericOpenAIMantleServiceTierToWireValue(0, b, s) })
        assertEquals("priority", readString { b, s -> genericOpenAIMantleServiceTierToWireValue(1, b, s) })
        assertEquals("flex", readString { b, s -> genericOpenAIMantleServiceTierToWireValue(2, b, s) })
        val sz = intArrayOf(0)
        assertEquals(-5, genericOpenAIMantleServiceTierToWireValue(99, null, sz))

        val pipe = NativeBridge.createGenericOpenAIPipe()
        assertNotEquals(0L, pipe.raw)
        try {
            val ord = intArrayOf(-1)
            val has = intArrayOf(-1)
            assertEquals(0, genericOpenAIPipeGetBedrockMantleServiceTier(pipe, ord, has))
            assertEquals(0, has[0])

            assertEquals(0, genericOpenAIPipeSetBedrockMantleServiceTier(pipe, 1, 1))
            assertEquals(0, genericOpenAIPipeGetBedrockMantleServiceTier(pipe, ord, has))
            assertEquals(1, has[0])
            assertEquals(1, ord[0])

            assertEquals(-5, genericOpenAIPipeSetBedrockMantleServiceTier(pipe, 99, 1))
            assertEquals(0, genericOpenAIPipeSetBedrockMantleServiceTier(pipe, 0, 0))
            assertEquals(0, genericOpenAIPipeGetBedrockMantleServiceTier(pipe, ord, has))
            assertEquals(0, has[0])

            val hasTier = intArrayOf(-1)
            assertEquals("", readString { b, s -> genericOpenAIPipeGetLastResponseServiceTier(pipe, b, s, hasTier) })
            assertEquals(0, hasTier[0])
            assertEquals(0, genericOpenAIPipeSetLastResponseServiceTier(pipe, "flex".toByteArray(), 1))
            assertEquals("flex", readString { b, s -> genericOpenAIPipeGetLastResponseServiceTier(pipe, b, s, hasTier) })
            assertEquals(1, hasTier[0])
            assertEquals(0, genericOpenAIPipeSetLastResponseServiceTier(pipe, null, 0))
            assertEquals("", readString { b, s -> genericOpenAIPipeGetLastResponseServiceTier(pipe, b, s, hasTier) })
            assertEquals(0, hasTier[0])
        }

        finally {
            HandleRegistry.release(pipe)
        }
    }

    @Test
    fun `C2 Ollama OLL-A through I pipe setters and DTO normalizers round-trip`()
    {
        val pipe = NativeBridge.createOllamaPipe()
        assertNotEquals(0L, pipe.raw)
        try {
            val has = intArrayOf(-1)
            val intVal = intArrayOf(-1)

            assertEquals(0, ollamaPipeSetThinkLevel(pipe, "high".toByteArray()))
            assertEquals("high", readString { b, s -> ollamaPipeGetThinkLevel(pipe, b, s, has) })
            assertEquals(1, has[0])
            assertEquals(0, ollamaPipeDisableThink(pipe))
            assertEquals("", readString { b, s -> ollamaPipeGetThinkLevel(pipe, b, s, has) })
            assertEquals(0, has[0])

            assertEquals(0, ollamaPipeSetDraftNumPredict(pipe, 64))
            assertEquals(0, ollamaPipeGetDraftNumPredict(pipe, intVal, has))
            assertEquals(1, has[0])
            assertEquals(64, intVal[0])

            assertEquals(0, ollamaPipeSetLogprobs(pipe, 1))
            assertEquals(0, ollamaPipeGetLogprobs(pipe, intVal, has))
            assertEquals(1, has[0])
            assertEquals(1, intVal[0])

            assertEquals(0, ollamaPipeSetTopLogprobs(pipe, 5))
            assertEquals(0, ollamaPipeGetTopLogprobs(pipe, intVal, has))
            assertEquals(1, has[0])
            assertEquals(5, intVal[0])

            val embedEndpoint = readString { b, s -> ollamaEndpointsGetEmbedEndpoint(b, s) }
            assertTrue(embedEndpoint.endsWith("/api/embed"))

            val normReq = readString { b, s ->
                ollamaEmbedRequestNormalizeJson(
                    """{"model":"nomic-embed-text","input":"hello","truncate":true,"dimensions":256}""".toByteArray(),
                    b,
                    s,
                )
            }

            assertTrue(normReq.contains("nomic-embed-text") && normReq.contains("256"))

            val normResp = readString { b, s ->
                ollamaEmbedResponseNormalizeJson(
                    """{"model":"nomic-embed-text","embeddings":[[0.1,0.2]],"prompt_eval_count":4}""".toByteArray(),
                    b,
                    s,
                )
            }

            assertTrue(normResp.contains("nomic-embed-text") && normResp.contains("prompt_eval_count"))

            val normChat = readString { b, s ->
                ollamaChatRequestNormalizeJson(
                    """{"model":"qwen3","messages":[{"role":"tool","content":"42","tool_name":"calc","tool_call_id":"call_1"}],"think":"medium","logprobs":true,"top_logprobs":3}""".toByteArray(),
                    b,
                    s,
                )
            }

            assertTrue(normChat.contains("qwen3") && normChat.contains("tool_name") && normChat.contains("top_logprobs"))
            val sz = intArrayOf(0)
            assertEquals(-5, ollamaChatRequestNormalizeJson("{bad json".toByteArray(), null, sz))
        }

        finally {
            HandleRegistry.release(pipe)
        }
    }

    @Test
    fun `C3 OpenRouter P2 fields, ToolCallStreamAccumulator, and Responses serializer-parser round-trip`()
    {
        val pipe = NativeBridge.createOpenRouterPipe()
        assertNotEquals(0L, pipe.raw)
        val acc = openRouterToolCallAccumulatorCreate()
        assertNotEquals(0L, acc.raw)
        try {
            val has = intArrayOf(-1)
            assertEquals(0, openRouterPipeSetFlatReasoningEffort(pipe, "high".toByteArray()))
            assertEquals("high", readString { b, s -> openRouterPipeGetFlatReasoningEffort(pipe, b, s, has) })
            assertEquals(1, has[0])

            assertEquals(0, openRouterPipeSetStreamOptions(pipe, 1))
            val so = readString { b, s -> openRouterPipeGetStreamOptionsJson(pipe, b, s, has) }
            assertEquals(1, has[0])
            assertTrue(so.contains("include_usage"))

            assertEquals(0, openRouterPipeSetImageConfigJson(pipe, """{"aspect_ratio":"16:9"}""".toByteArray()))
            assertTrue(readString { b, s -> openRouterPipeGetImageConfigJson(pipe, b, s, has) }.contains("16:9"))
            assertEquals(-5, openRouterPipeSetImageConfigJson(pipe, "[1,2]".toByteArray()))

            assertEquals(0, openRouterPipeSetPredictionJson(pipe, """{"type":"content","content":"hi"}""".toByteArray()))
            assertTrue(readString { b, s -> openRouterPipeGetPredictionJson(pipe, b, s, has) }.contains("content"))

            assertEquals(0, openRouterPipeSetPromptCacheKey(pipe, "cache-key-1".toByteArray()))
            assertEquals("cache-key-1", readString { b, s -> openRouterPipeGetPromptCacheKey(pipe, b, s, has) })

            assertEquals(0, openRouterPipeSetPromptCacheOptionsJson(pipe, """{"ttl":"5m"}""".toByteArray()))
            assertTrue(readString { b, s -> openRouterPipeGetPromptCacheOptionsJson(pipe, b, s, has) }.contains("5m"))

            assertEquals(0, openRouterPipeSetMetadataJson(pipe, """{"env":"test"}""".toByteArray()))
            assertTrue(readString { b, s -> openRouterPipeGetMetadataJson(pipe, b, s, has) }.contains("env"))

            assertEquals(0, openRouterPipeSetFallbackModelsJson(pipe, """["openai/gpt-4o","anthropic/claude-3.5-sonnet"]""".toByteArray()))
            assertTrue(readString { b, s -> openRouterPipeGetFallbackModelsJson(pipe, b, s, has) }.contains("openai/gpt-4o"))

            assertEquals(0, openRouterPipeSetStopServerToolsWhenJson(pipe, """{"max_calls":2}""".toByteArray()))
            assertTrue(readString { b, s -> openRouterPipeGetStopServerToolsWhenJson(pipe, b, s, has) }.contains("max_calls"))

            assertEquals(0, openRouterPipeGetResponsesMode(pipe))
            assertEquals(0, openRouterPipeSetResponsesMode(pipe, 1))
            assertEquals(1, openRouterPipeGetResponsesMode(pipe))
            assertEquals(0, openRouterPipeSetContextLengthFromCatalog(pipe, 128000))

            // ToolCallStreamAccumulator merges multi-chunk fragments by index
            assertEquals(
                0,
                openRouterToolCallAccumulatorAddDeltaJson(
                    acc,
                    """{"index":0,"id":"call_1","type":"function","function":{"name":"lookup","arguments":"{\"q\":"}}""".toByteArray(),
                ),
            )
            assertEquals(
                0,
                openRouterToolCallAccumulatorAddDeltaJson(
                    acc,
                    """{"index":0,"function":{"arguments":"\"abc\"}"}}""".toByteArray(),
                ),
            )
            val merged = readString { b, s -> openRouterToolCallAccumulatorGetResultJson(acc, b, s) }
            assertTrue(merged.contains("call_1") && merged.contains("lookup") && merged.contains("abc"))

            // Responses serializer & parser
            val ser = readString { b, s ->
                openRouterResponsesSerializeChatRequestJson(
                    """{"model":"openai/gpt-4o-mini","messages":[{"role":"system","content":"be brief"},{"role":"user","content":"hi"}]}""".toByteArray(),
                    0,
                    b,
                    s,
                )
            }

            assertTrue(ser.contains("openai/gpt-4o-mini") && ser.contains("be brief"))

            val flat = readString { b, s ->
                openRouterResponsesParseAndFlattenJson(
                    """{"id":"resp_1","object":"response","model":"openai/gpt-4o","status":"completed","output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"hello world"}]}],"usage":{"input_tokens":3,"output_tokens":2,"total_tokens":5}}""".toByteArray(),
                    b,
                    s,
                )
            }

            assertTrue(flat.contains("hello world") && flat.contains("\"total_tokens\":5"))
        }

        finally {
            assertEquals(0, openRouterToolCallAccumulatorRelease(acc))
            HandleRegistry.release(pipe)
        }
    }
}
