package com.TTT.Native

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * Verifies the AgentCore runtime wire-JSON codec C routes preserve the JVM codec's
 * exact field spelling, legacy-input handling, and error-discriminator behavior.
 */
class AgentCoreRuntimeCodecAbiTest
{
    /** Two-phase sized read: the caller's lambda captures the fixed input JSON. */
    private fun readJson(reader: (ByteArray?, IntArray) -> Int): String
    {
        val size = intArrayOf(0)
        val queryStatus = reader(null, size)
        assertEquals(0, queryStatus, "codec size query failed")
        val buffer = ByteArray(size[0])
        assertEquals(0, reader(buffer, size), "codec read failed")
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    @Test
    fun decodeRequestPreservesPromptSessionAndStream()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val input = "{\"prompt\":\"say hi\",\"sessionId\":\"s-1\",\"stream\":true}".toByteArray(Charsets.UTF_8)
        val out = readJson { buffer, size -> NativeBridge.agentCoreRuntimeJsonDecodeRequest(input, buffer, size) }
        assertTrue(out.contains("\"prompt\":\"say hi\""), "decoded request must carry the prompt: $out")
        assertTrue(out.contains("\"sessionId\":\"s-1\""), "decoded request must carry the session: $out")
        assertTrue(out.contains("\"stream\":true"), "decoded request must carry the stream flag: $out")
    }

    @Test
    fun decodeRequestRetainsLegacyInput()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val input = "{\"input\":\"legacy\"}".toByteArray(Charsets.UTF_8)
        val out = readJson { buffer, size -> NativeBridge.agentCoreRuntimeJsonDecodeRequest(input, buffer, size) }
        assertTrue(out.contains("\"input\":\"legacy\""), "decoded request must retain legacy input: $out")
    }

    @Test
    fun encodeRequestEmitsCanonicalPromptFromLegacyInput()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val input = "{\"input\":\"legacy\",\"stream\":false}".toByteArray(Charsets.UTF_8)
        val out = readJson { buffer, size -> NativeBridge.agentCoreRuntimeJsonEncodeRequest(input, buffer, size) }
        assertTrue(out.contains("\"prompt\":\"legacy\""), "encoded request must promote legacy input: $out")
    }

    @Test
    fun encodeRequestReproducesPromptShape()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val input = "{\"prompt\":\"say hi\",\"stream\":true}".toByteArray(Charsets.UTF_8)
        val out = readJson { buffer, size -> NativeBridge.agentCoreRuntimeJsonEncodeRequest(input, buffer, size) }
        assertTrue(out.contains("\"prompt\":\"say hi\""), "encoded request must carry the prompt: $out")
        assertTrue(out.contains("\"stream\":true"), "encoded request must carry the stream flag: $out")
    }

    @Test
    fun decodeResponsePreservesOutputSessionAndStream()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val input = "{\"output\":\"done\",\"sessionId\":\"s-9\",\"streamed\":true}".toByteArray(Charsets.UTF_8)
        val out = readJson { buffer, size -> NativeBridge.agentCoreRuntimeJsonDecodeResponse(input, buffer, size) }
        assertTrue(out.contains("\"output\":\"done\""), "decoded response must carry output: $out")
        assertTrue(out.contains("\"sessionId\":\"s-9\""), "decoded response must carry session: $out")
        assertTrue(out.contains("\"streamed\":true"), "decoded response must carry stream flag: $out")
    }

    @Test
    fun decodePingMapsWireTimeField()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val input = "{\"status\":\"Healthy\",\"time_of_last_update\":1234567890}".toByteArray(Charsets.UTF_8)
        val out = readJson { buffer, size -> NativeBridge.agentCoreRuntimeJsonDecodePing(input, buffer, size) }
        assertTrue(out.contains("\"status\":\"Healthy\""), "decoded ping must carry status: $out")
        assertTrue(out.contains("\"timeOfLastUpdate\":1234567890"), "decoded ping maps wire field: $out")
    }

    @Test
    fun decodeStreamEventPreservesTextSessionAndDone()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val input = "{\"type\":\"final\",\"text\":\"done\",\"done\":true}".toByteArray(Charsets.UTF_8)
        val out = readJson { buffer, size -> NativeBridge.agentCoreRuntimeJsonDecodeStreamEvent(input, buffer, size) }
        assertTrue(out.contains("\"text\":\"done\""), "decoded event must carry text: $out")
        assertTrue(out.contains("\"done\":true"), "decoded event must reflect done: $out")
    }

    @Test
    fun malformedAndNullInputsSurfaceDistinctErrorCodes()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val size = intArrayOf(0)
        assertEquals(
            -1,
            NativeBridge.agentCoreRuntimeJsonDecodeRequest("{}".toByteArray(Charsets.UTF_8), null, size),
            "an empty request document must surface a bridge failure",
        )
        assertEquals(
            -1,
            NativeBridge.agentCoreRuntimeJsonDecodeResponse("not-json".toByteArray(Charsets.UTF_8), null, size),
            "a malformed response document must surface a bridge failure",
        )
        assertEquals(
            -3,
            NativeBridge.agentCoreRuntimeJsonDecodePing(null, null, size),
            "a null ping input must surface a null argument",
        )
        assertEquals(
            -3,
            NativeBridge.agentCoreRuntimeJsonEncodeRequest(null, null, size),
            "a null encode input must surface a null argument",
        )
    }

    @Test
    fun encodeResponseEmitsCanonicalContentShape()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val input = """{"output":"done","sessionId":"s-1"}""".toByteArray(Charsets.UTF_8)
        val out = readJson { buffer, size ->
            NativeBridge.agentCoreRuntimeJsonEncodeResponse(input, 1, buffer, size)
        }

        assertTrue(out.contains("\"output\":{\"text\":\"done\"}"), "encoded response must Core-serialize content: $out")
        assertTrue(out.contains("\"sessionId\":\"s-1\""), "includeSessionId=true must embed the session: $out")
    }

    @Test
    fun encodeResponseOmitsSessionWhenFlagIsZero()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val input = """{"output":"done","sessionId":"s-1"}""".toByteArray(Charsets.UTF_8)
        val out = readJson { buffer, size ->
            NativeBridge.agentCoreRuntimeJsonEncodeResponse(input, 0, buffer, size)
        }

        assertTrue(!out.contains("\"sessionId\""), "includeSessionId=false must omit the session: $out")
    }

    @Test
    fun encodeErrorEmitsWireErrorDocument()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val input = """{"error":"boom","retryable":true,"sessionId":"s-2"}""".toByteArray(Charsets.UTF_8)
        val out = readJson { buffer, size -> NativeBridge.agentCoreRuntimeJsonEncodeError(input, buffer, size) }
        assertTrue(out.contains("\"type\":\"error\""), "encoded error must carry the wire type: $out")
        assertTrue(out.contains("\"message\":\"boom\""), "encoded error must carry the message: $out")
        assertTrue(out.contains("\"retryable\":true"), "encoded error must carry retryability: $out")
        assertTrue(out.contains("\"sessionId\":\"s-2\""), "encoded error must carry the session: $out")
    }

    @Test
    fun encodePingMapsFieldToWireName()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val input = """{"status":"Healthy","timeOfLastUpdate":1234567890}""".toByteArray(Charsets.UTF_8)
        val out = readJson { buffer, size -> NativeBridge.agentCoreRuntimeJsonEncodePing(input, buffer, size) }
        assertTrue(out.contains("\"status\":\"Healthy\""), "encoded ping must carry status: $out")
        assertTrue(out.contains("\"time_of_last_update\":1234567890"), "encoded ping maps to the wire field: $out")
    }

    @Test
    fun encodeStreamEventLabelsChunkAndFinal()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val chunk = readJson { buffer, size ->
            NativeBridge.agentCoreRuntimeJsonEncodeStreamEvent("""{"text":"part"}""".toByteArray(Charsets.UTF_8), buffer, size)
        }

        assertTrue(chunk.contains("\"type\":\"chunk\""), "a non-terminal event must be labeled a chunk: $chunk")
        val final = readJson { buffer, size ->
            NativeBridge.agentCoreRuntimeJsonEncodeStreamEvent(
                """{"text":"done","done":true}""".toByteArray(Charsets.UTF_8),
                buffer,
                size,
            )
        }

        assertTrue(final.contains("\"type\":\"final\""), "a done event must be labeled final: $final")
    }

    @Test
    fun shellFrameDecodeSplitsChannelAndPayload()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val out = readJson { buffer, size ->
            NativeBridge.agentCoreShellFrameDecode("014869".toByteArray(Charsets.UTF_8), buffer, size)
        }

        assertTrue(out.contains("\"channelCode\":1"), "the channel byte must decode to code 1: $out")
        assertTrue(out.contains("\"payloadHex\":\"4869\""), "the payload must survive as hex: $out")
    }

    @Test
    fun shellStatusDecodeParsesJsonAndPlainText()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val jsonOut = readJson { buffer, size ->
            NativeBridge.agentCoreShellStatusDecode("""{"status":"exit","exitCode":2}""".toByteArray(Charsets.UTF_8), buffer, size)
        }

        assertTrue(jsonOut.contains("\"status\":\"exit\""), "the JSON status must parse: $jsonOut")
        assertTrue(jsonOut.contains("\"exitCode\":2"), "the exit code must parse: $jsonOut")

        val plainOut = readJson { buffer, size ->
            NativeBridge.agentCoreShellStatusDecode("plain-text".toByteArray(Charsets.UTF_8), buffer, size)
        }

        assertTrue(plainOut.contains("\"status\":\"plain-text\""), "a plain-text status must be retained: $plainOut")
    }
}
