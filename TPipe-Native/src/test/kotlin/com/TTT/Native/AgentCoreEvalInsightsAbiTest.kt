package com.TTT.Native

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

class AgentCoreEvalInsightsAbiTest
{
    private fun build(doc: String): String
    {
        val size = intArrayOf(0)
        val bytes = doc.toByteArray(Charsets.UTF_8)
        assertEquals(0, NativeBridge.agentCoreEvaluationInsightsBuild(bytes, null, size), "query failed for: $doc")
        val buffer = ByteArray(size[0])
        assertEquals(0, NativeBridge.agentCoreEvaluationInsightsBuild(bytes, buffer, size), "read failed for: $doc")
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    @Test
    fun builtinInsightsCarryTheirStableIds()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val fa = build("""{"op":"failureAnalysis"}""")
        assertTrue(fa.contains("\"insightId\":\"Builtin.Insight.FailureAnalysis\""), "out: $fa")
        val ui = build("""{"op":"userIntent"}""")
        assertTrue(ui.contains("\"insightId\":\"Builtin.Insight.UserIntent\""), "out: $ui")
        val es = build("""{"op":"executionSummary"}""")
        assertTrue(es.contains("\"insightId\":\"Builtin.Insight.ExecutionSummary\""), "out: $es")
    }

    @Test
    fun fromIdBuildsASdkInsightFromItsStableId()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val out = build("""{"op":"fromId","insightId":"My.Custom.Insight"}""")
        assertTrue(out.contains("\"insightId\":\"My.Custom.Insight\""), "out: $out")
        // missing the id is rejected through the route error channel
        val size = intArrayOf(0)
        assertEquals(-1, NativeBridge.agentCoreEvaluationInsightsBuild(
            """{"op":"fromId"}""".toByteArray(Charsets.UTF_8), null, size))
    }

    @Test
    fun rejectsUnknownOpsAndNullDocs()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val size = intArrayOf(0)
        assertEquals(-1, NativeBridge.agentCoreEvaluationInsightsBuild(
            """{"op":"nope"}""".toByteArray(Charsets.UTF_8), null, size))
        assertEquals(-3, NativeBridge.agentCoreEvaluationInsightsBuild(null, null, size))
    }
}
