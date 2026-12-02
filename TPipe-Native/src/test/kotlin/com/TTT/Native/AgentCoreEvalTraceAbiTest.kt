package com.TTT.Native

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * Verifies the AgentCore evaluation-trace-adapter C route reproduces the JVM's
 * exact redaction: sensitive metadata keys dropped, content gated by the flag,
 * nested metadata structures preserved.
 */
class AgentCoreEvalTraceAbiTest
{
    private fun readJson(reader: (ByteArray?, IntArray) -> Int): String
    {
        val size = intArrayOf(0)
        val queryStatus = reader(null, size)
        assertEquals(0, queryStatus, "codec size query failed")
        val buffer = ByteArray(size[0])
        assertEquals(0, reader(buffer, size), "codec read failed")
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    private val events =
        """
        [
          {"timestamp":1,"pipeId":"p-1","pipeName":"pl-1","eventType":"PIPE_SUCCESS","phase":"EXECUTION",
           "content":"hello","metadata":{"prompt":"secret","model":"gpt","n":5,"flag":true,
           "nested":{"k":"v"}}},
          {"timestamp":2,"pipeId":"p-2","pipeName":"pl-2","eventType":"PIPE_FAILURE","phase":"ERROR"}
        ]
        """
            .trimIndent()
            .toByteArray(Charsets.UTF_8)

    @Test
    fun toRecordsRedactsSensitiveKeysByDefault()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val out =
            readJson { buffer, size ->
                NativeBridge.agentCoreEvalTraceToRecords(events, false, buffer, size)
            }

        assertTrue(out.contains("\"traceId\":\"p-1\""), "the trace id must survive: $out")
        assertTrue(out.contains("\"eventType\":\"PIPE_SUCCESS\""), "the event type must survive: $out")
        assertTrue(out.contains("\"model\":\"gpt\""), "non-sensitive metadata must survive: $out")
        assertTrue(!out.contains("secret"), "the sensitive prompt value must be dropped: $out")
        assertTrue(!out.contains("\"content\""), "content must be omitted when the flag is off: $out")
        assertTrue(out.contains("\"traceId\":\"p-2\""), "every event must produce a record: $out")
    }

    @Test
    fun toRecordsEmitsContentWhenFlagged()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val out =
            readJson { buffer, size ->
                NativeBridge.agentCoreEvalTraceToRecords(events, true, buffer, size)
            }

        assertTrue(out.contains("\"content\":\"hello\""), "content must be emitted when flagged: $out")
    }

    @Test
    fun toRecordsPreservesNestedMetadataStructures()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val out =
            readJson { buffer, size ->
                NativeBridge.agentCoreEvalTraceToRecords(events, false, buffer, size)
            }

        assertTrue(
            out.contains("\"nested\":{\"k\":\"v\"}"),
            "nested metadata objects must round-trip as real JSON: $out",
        )
    }

    @Test
    fun toRecordsRejectsNullDocument()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val size = intArrayOf(0)
        assertEquals(
            -3,
            NativeBridge.agentCoreEvalTraceToRecords(null, false, null, size),
            "a null document must surface a null argument",
        )
    }

    @Test
    fun toRecordsRejectsMalformedEvents()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val notArray = """{"a":1}""".toByteArray(Charsets.UTF_8)
        val size = intArrayOf(0)
        assertEquals(
            -1,
            NativeBridge.agentCoreEvalTraceToRecords(notArray, false, null, size),
            "a non-array document must surface a parse error",
        )
    }
}
