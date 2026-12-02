package com.TTT.Native

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * Verifies the AgentCore dataset result normalize C route reproduces the JVM's
 * exact AWS SDK builder construction of [EvaluateResponse], the Context
 * sealed variants, smithy Document round-trips, and the derived succeeded flag.
 */
class AgentCoreDatasetResultAbiTest
{
    private fun readJson(doc: String): String
    {
        val size = intArrayOf(0)
        val bytes = doc.toByteArray(Charsets.UTF_8)
        val queryStatus = NativeBridge.agentCoreDatasetResultNormalize(bytes, null, size)
        assertEquals(0, queryStatus, "normalize size query failed for: $doc")
        val buffer = ByteArray(size[0])
        assertEquals(0, NativeBridge.agentCoreDatasetResultNormalize(bytes, buffer, size), "normalize read failed for: $doc")
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    private fun reject(doc: String, expected: Int)
    {
        val size = intArrayOf(0)
        assertEquals(expected, NativeBridge.agentCoreDatasetResultNormalize(doc.toByteArray(Charsets.UTF_8), null, size), "expected $expected for: $doc")
    }

    @Test
    fun caseResultFillsNullablesAndRoundTripsDocuments()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val minimal = readJson("""{"op":"caseResult","index":2,"scenario":{"type":"checkmate"}}""")
        assertTrue(minimal.contains("\"index\":2"), "the case index must round-trip: $minimal")
        assertTrue(minimal.contains("\"type\":\"checkmate\""), "the smithy Document scenario must round-trip: $minimal")
        assertTrue(minimal.contains("\"execution\":null"), "an omitted execution must stay null: $minimal")
        assertTrue(minimal.contains("\"failure\":null"), "an omitted failure must stay null: $minimal")
    }

    @Test
    fun caseResultRoundTripsExecutionEvaluationAndFailure()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val full = readJson(
            """{"op":"caseResult","index":0,"scenario":{"prompt":"hi"},
               "execution":{"traceId":"t-1","sessionId":"s-1","output":{"ok":true}},
               "evaluation":{"evaluationResults":[{"context":{"variant":"spanContext","sessionId":"sess","spanId":"span","traceId":"tr"},
                 "value":0.9,"label":"pass","explanation":"fine",
                 "tokenUsage":{"inputTokens":10,"outputTokens":5,"totalTokens":15},
                 "ignoredReferenceInputFields":["fieldA"],
                 "errorCode":"E1","errorMessage":"em","evaluatorArn":"arn:1","evaluatorId":"id1","evaluatorName":"name1"}]},
               "failure":{"type":"java.io.IOException","message":"boom"}}""",
        )
        assertTrue(full.contains("\"traceId\":\"t-1\""), "the execution trace id must round-trip: $full")
        assertTrue(full.contains("\"output\":{\"ok\":true}"), "the execution output Document must round-trip: $full")
        assertTrue(full.contains("\"variant\":\"spanContext\""), "the SpanContext variant must round-trip: $full")
        assertTrue(full.contains("\"sessionId\":\"sess\""), "the SpanContext fields must unwrap: $full")
        assertTrue(full.contains("\"inputTokens\":\"10\""), "the TokenUsage counts must round-trip: $full")
        assertTrue(full.contains("\"value\":0.9"), "the result value must round-trip: $full")
        assertTrue(full.contains("\"fieldA\""), "the ignored reference input fields must round-trip: $full")
        assertTrue(full.contains("\"java.io.IOException\""), "the throwable failure must round-trip as its class name: $full")
        assertTrue(full.contains("\"message\":\"boom\""), "the failure message must round-trip: $full")
    }

    @Test
    fun runResultDerivesSucceeded()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val failed = readJson(
            """{"op":"runResult","cases":[
               {"index":0,"scenario":{"a":1},"evaluation":{"evaluationResults":[{"evaluatorArn":"arn","evaluatorId":"id","evaluatorName":"n"}]}},
               {"index":1,"scenario":{"b":2},"failure":{"type":"java.lang.IllegalStateException","message":"nope"}}]}""",
        )
        assertTrue(failed.contains("\"succeeded\":false"), "a failed case must keep succeeded false: $failed")

        val ok = readJson(
            """{"op":"runResult","cases":[
               {"index":0,"scenario":{"a":1},"evaluation":{"evaluationResults":[{"evaluatorArn":"arn","evaluatorId":"id","evaluatorName":"n"}]}}]}""",
        )
        assertTrue(ok.contains("\"succeeded\":true"), "a fully-evaluated case set must report succeeded: $ok")
    }

    @Test
    fun evaluateResponseRoundTripsContextVariants()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val out = readJson(
            """{"op":"evaluateResponse","evaluationResults":[
               {"context":{"variant":"sdkUnknown"},"evaluatorArn":"arn:eval","evaluatorId":"id","evaluatorName":"eval","value":1.0,"label":"ok"},
               {"context":{"variant":"spanContext","sessionId":"s"},"evaluatorArn":"arn:eval","evaluatorId":"id2","evaluatorName":"eval2",
                "tokenUsage":{"inputTokens":3,"outputTokens":4,"totalTokens":7}}]}""",
        )
        assertTrue(out.contains("\"variant\":\"sdkUnknown\""), "the SdkUnknown Context variant must round-trip: $out")
        assertTrue(out.contains("\"variant\":\"spanContext\""), "the SpanContext variant must round-trip: $out")
        assertTrue(out.contains("\"sessionId\":\"s\""), "the SpanContext session must unwrap: $out")
        assertTrue(out.contains("\"totalTokens\":\"7\""), "the nested TokenUsage must round-trip: $out")
    }

    @Test
    fun rejectsIncompleteContentUnknownOpsAndNullDocs()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        reject("""{"op":"evaluateResponse","evaluationResults":[{"evaluatorArn":"arn"}]}""", -1)
        reject("""{"op":"nope"}""", -1)
        val size = intArrayOf(0)
        assertEquals(-3, NativeBridge.agentCoreDatasetResultNormalize(null, null, size), "a null document must reject with NULL_ARGUMENT")
    }
}
