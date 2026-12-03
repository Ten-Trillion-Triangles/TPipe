package com.TTT.Native

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * Verifies the AgentCore AG-UI wire-codec C routes preserve the JVM codec's
 * exact wire spelling across both AG-UI packages (Runtime.AgUi and the
 * compact legacy agui package), the milestone event mappers, and the
 * run-input decode/map-to-P2P behavior.
 */
class AgentCoreAgUiCodecAbiTest
{
    /** Two-phase sized read: the caller's lambda captures the fixed input JSON. */
    private fun readJson(reader: (ByteArray?, IntArray) -> Int): String
    {
        val size = intArrayOf(0)
        val queryStatus = reader(null, size)
        assertEquals(0, queryStatus, "AG-UI codec size query failed")
        val buffer = ByteArray(size[0])
        assertEquals(0, reader(buffer, size), "AG-UI codec read failed")
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    @Test
    fun encodeEventSseFramePreservesSseWrapper()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val input = """{"type":"TEXT_MESSAGE_CONTENT","threadId":"t-1","runId":"r-1","messageId":"m-1","delta":"hi"}"""
            .toByteArray(Charsets.UTF_8)
        val out = readJson { buffer, size ->
            NativeBridge.agentCoreAgUiEncodeEvent(input, "sse", buffer, size)
        }

        assertTrue(out.startsWith("data: "), "SSE frame must start with the data: prefix: $out")
        assertTrue(out.contains("\"type\":\"TEXT_MESSAGE_CONTENT\""), "SSE frame must carry the event type: $out")
        assertTrue(out.contains("\"messageId\":\"m-1\""), "SSE frame must carry the message id: $out")
        assertTrue(out.contains("\"delta\":\"hi\""), "SSE frame must carry the delta: $out")
    }

    @Test
    fun encodeEventWebSocketFrameIsBareJson()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val input = """{"type":"RUN_STARTED","threadId":"t-1","runId":"r-1"}""".toByteArray(Charsets.UTF_8)
        val out = readJson { buffer, size ->
            NativeBridge.agentCoreAgUiEncodeEvent(input, "websocket", buffer, size)
        }

        assertTrue(!out.contains("data: "), "WebSocket frame must be bare JSON: $out")
        assertTrue(out.contains("\"type\":\"RUN_STARTED\""), "WebSocket frame must carry the event type: $out")
    }

    @Test
    fun mapEventsStartedEmitsMilestoneSequence()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val input = """{"threadId":"t-1","runId":"r-1","messages":[{"role":"user","content":"hello"}]}"""
            .toByteArray(Charsets.UTF_8)
        val out = readJson { buffer, size ->
            NativeBridge.agentCoreAgUiMapEvents(input, "started", "", buffer, size)
        }

        assertTrue(out.contains("\"type\":\"RUN_STARTED\""), "started sequence must open with RUN_STARTED: $out")
        assertTrue(out.contains("\"type\":\"TEXT_MESSAGE_START\""), "started sequence must open the assistant message: $out")
        assertTrue(out.contains("\"messageId\":\"r-1:assistant\""), "started sequence must carry the assistant correlation: $out")
        assertTrue(out.contains("\"role\":\"assistant\""), "started sequence must label the assistant role: $out")
    }

    @Test
    fun mapEventsContentEmitsSingleDeltaEvent()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val input = """{"threadId":"t-1","runId":"r-1","messages":[{"role":"user","content":"hello"}]}"""
            .toByteArray(Charsets.UTF_8)
        val out = readJson { buffer, size ->
            NativeBridge.agentCoreAgUiMapEvents(input, "content", "chunk", buffer, size)
        }

        assertTrue(out.contains("\"type\":\"TEXT_MESSAGE_CONTENT\""), "content phase must emit the delta event: $out")
        assertTrue(out.contains("\"delta\":\"chunk\""), "content phase must carry the chunk payload: $out")
    }

    @Test
    fun mapEventsFailedEmitsRunError()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val input = """{"threadId":"t-1","runId":"r-1","messages":[{"role":"user","content":"hello"}]}"""
            .toByteArray(Charsets.UTF_8)
        val out = readJson { buffer, size ->
            NativeBridge.agentCoreAgUiMapEvents(input, "failed", "boom", buffer, size)
        }

        assertTrue(out.contains("\"type\":\"RUN_ERROR\""), "failed phase must emit RUN_ERROR: $out")
        assertTrue(out.contains("\"message\":\"boom\""), "failed phase must carry the failure message: $out")
    }

    @Test
    fun mapEventsFinishedEmitsClosingSequence()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val input = """{"threadId":"t-1","runId":"r-1","messages":[{"role":"user","content":"hello"}]}"""
            .toByteArray(Charsets.UTF_8)
        val out = readJson { buffer, size ->
            NativeBridge.agentCoreAgUiMapEvents(input, "finished", "", buffer, size)
        }

        assertTrue(out.contains("\"type\":\"TEXT_MESSAGE_END\""), "finished sequence must close the assistant message: $out")
        assertTrue(out.contains("\"type\":\"RUN_FINISHED\""), "finished sequence must close the run: $out")
    }

    @Test
    fun mapEventsRejectsUnknownPhase()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val input = """{"threadId":"t-1","runId":"r-1","messages":[{"role":"user","content":"hello"}]}"""
            .toByteArray(Charsets.UTF_8)
        val size = intArrayOf(0)
        assertEquals(
            -1,
            NativeBridge.agentCoreAgUiMapEvents(input, "bogus", "", null, size),
            "an unknown phase must surface a bridge failure",
        )
    }

    @Test
    fun decodeInputRoundTripsRunEnvelope()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val input = """{"threadId":"t-1","runId":"r-1","sessionId":"s-1","messages":[{"role":"user","content":"hello"}],"tools":["tool-a"]}"""
            .toByteArray(Charsets.UTF_8)
        val out = readJson { buffer, size ->
            NativeBridge.agentCoreAgUiDecodeInput(input, buffer, size)
        }

        assertTrue(out.contains("\"threadId\":\"t-1\""), "decoded input must carry the thread id: $out")
        assertTrue(out.contains("\"runId\":\"r-1\""), "decoded input must carry the run id: $out")
        assertTrue(out.contains("\"sessionId\":\"s-1\""), "decoded input must carry the session id: $out")
        assertTrue(out.contains("\"role\":\"user\""), "decoded input must carry the message role: $out")
        assertTrue(out.contains("\"content\":\"hello\""), "decoded input must carry the message content: $out")
        assertTrue(
            out.contains("\"tools\":[\"\\\"tool-a\\\"\"]"),
            "decoded input must carry the tool definitions as their exact JSON element form: $out",
        )
    }

    @Test
    fun mapToP2PCarriesSessionAndLatestUserPrompt()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val input = """{"threadId":"t-1","runId":"r-1","sessionId":"s-1","messages":[{"role":"assistant","content":"hi"},{"role":"user","content":"how are you?"}]}"""
            .toByteArray(Charsets.UTF_8)
        val out = readJson { buffer, size ->
            NativeBridge.agentCoreAgUiMapToP2P(input, buffer, size)
        }

        assertTrue(out.contains("\"sessionId\":\"s-1\""), "P2P mapping must carry the session id: $out")
        assertTrue(out.contains("\"threadId\":\"t-1\""), "P2P mapping must carry the thread id: $out")
        assertTrue(out.contains("\"runId\":\"r-1\""), "P2P mapping must carry the run id: $out")
        assertTrue(out.contains("\"prompt\":{"), "P2P mapping must embed the prompt object: $out")
        assertTrue(out.contains("\"text\":\"how are you?\""), "P2P mapping must use the latest user message as the prompt: $out")
        assertTrue(out.contains("\"hasContext\":true"), "P2P mapping with prior context must flag it: $out")
    }

    @Test
    fun legacyAgUiEncodeSseFramePreservesLegacyFields()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val input = """{"type":"TEXT","messageId":"m-9","delta":"x","done":true}""".toByteArray(Charsets.UTF_8)
        val out = readJson { buffer, size ->
            NativeBridge.agentCoreLegacyAgUiEncodeSse(input, buffer, size)
        }

        assertTrue(out.startsWith("data: "), "legacy SSE frame must start with the data: prefix: $out")
        assertTrue(out.contains("\"type\":\"TEXT\""), "legacy frame must carry the event type: $out")
        assertTrue(out.contains("\"messageId\":\"m-9\""), "legacy frame must carry the message id: $out")
        assertTrue(out.contains("\"done\":true"), "legacy frame must carry the done flag: $out")
    }

    @Test
    fun nullInputsSurfaceNullArgumentAcrossAllAgUiRoutes()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val size = intArrayOf(0)
        assertEquals(
            -3,
            NativeBridge.agentCoreAgUiEncodeEvent(null, "sse", null, size),
            "encodeEvent must reject a null document",
        )
        assertEquals(
            -3,
            NativeBridge.agentCoreAgUiMapEvents(null, "started", "", null, size),
            "mapEvents must reject a null document",
        )
        assertEquals(
            -3,
            NativeBridge.agentCoreAgUiDecodeInput(null, null, size),
            "decodeInput must reject a null document",
        )
        assertEquals(
            -3,
            NativeBridge.agentCoreAgUiMapToP2P(null, null, size),
            "mapToP2P must reject a null document",
        )
        assertEquals(
            -3,
            NativeBridge.agentCoreLegacyAgUiEncodeSse(null, null, size),
            "legacy encodeSse must reject a null document",
        )
    }
}
