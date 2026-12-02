package com.TTT.Native

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

class AgentCoreMemoryExceptionAbiTest
{
    private fun normalize(doc: String): String
    {
        val size = intArrayOf(0)
        val bytes = doc.toByteArray(Charsets.UTF_8)
        assertEquals(0, NativeBridge.agentCoreMemoryExceptionNormalize(bytes, null, size), "query failed for: $doc")
        val buffer = ByteArray(size[0])
        assertEquals(0, NativeBridge.agentCoreMemoryExceptionNormalize(bytes, buffer, size), "read failed for: $doc")
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    @Test
    fun recordFailureRoundTripsNullableFields()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val full = normalize("""{"op":"recordFailure","recordId":"r-1","status":"NOT_FOUND","message":"missing"}""")
        assertTrue(full.contains("\"recordId\":\"r-1\""), "out: $full")
        assertTrue(full.contains("\"status\":\"NOT_FOUND\""), "out: $full")
        assertTrue(full.contains("\"message\":\"missing\""), "out: $full")
        val empty = normalize("""{"op":"recordFailure"}""")
        assertTrue(empty.contains("\"recordId\":null"), "out: $empty")
        assertTrue(empty.contains("\"status\":null"), "out: $empty")
    }

    @Test
    fun backendExceptionEmitsTheFaithfulSummaryMessage()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val out = normalize(
            """{"op":"backendException","operation":"deleteRecords","failures":[
               {"recordId":"r-1","status":"CONFLICT","message":"locked"},
               {"recordId":"r-2"}]}""",
        )
        assertTrue(out.contains("\"operation\":\"deleteRecords\""), "out: $out")
        assertTrue(out.contains("\"failureCount\":2"), "out: $out")
        // the real exception builds its own message via buildString:
        // "record(s): " + failures.joinToString { listOfNotNull(recordId,status,message).joinToString(": ") }
        assertTrue(
            out.contains("AgentCore Memory deleteRecords failed for 2 record(s): r-1: CONFLICT: locked, r-2"),
            "out: $out",
        )
        val q = intArrayOf(0)
        assertEquals(-1, NativeBridge.agentCoreMemoryExceptionNormalize(
            """{"op":"backendException"}""".toByteArray(Charsets.UTF_8), null, q))
    }

    @Test
    fun rejectsUnknownOpsAndNullDocs()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val q = intArrayOf(0)
        assertEquals(-1, NativeBridge.agentCoreMemoryExceptionNormalize(
            """{"op":"nope"}""".toByteArray(Charsets.UTF_8), null, q))
        assertEquals(-3, NativeBridge.agentCoreMemoryExceptionNormalize(null, null, q))
    }
}
