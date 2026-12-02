package com.TTT.Native

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * Verifies the AgentCore policy / observability / gateway-credential C
 * routes preserve the JVM's exact decision, filter, key-set, header, and
 * credential-normalization behavior.
 */
class AgentCorePolicyObservabilityAbiTest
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
    fun traceAttrIsSensitiveFlagsKnownFragment()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        assertEquals(
            1,
            NativeBridge.agentCoreTraceAttrIsSensitive("prompt"),
            "the 'prompt' fragment must be flagged sensitive",
        )
        assertEquals(
            0,
            NativeBridge.agentCoreTraceAttrIsSensitive("model"),
            "the 'model' key must not be flagged",
        )
        assertEquals(
            1,
            NativeBridge.agentCoreTraceAttrIsSensitive("x-jwt-assertion"),
            "the 'jwt' fragment must be flagged case-insensitively",
        )
    }

    @Test
    fun traceAttrFilterMetadataRemovesSensitiveKeys()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val input = """{"prompt":"secret","model":"gpt","api_key":"k"}""".toByteArray(Charsets.UTF_8)
        val out = readJson { buffer, size ->
            NativeBridge.agentCoreTraceAttrFilterMetadata(input, buffer, size)
        }

        assertTrue(out.contains("\"model\":\"gpt\""), "non-sensitive keys must survive: $out")
        assertTrue(!out.contains("prompt"), "the 'prompt' key must be filtered: $out")
        assertTrue(!out.contains("api_key"), "the 'api_key' key must be filtered: $out")
    }

    @Test
    fun traceAttrFilterMetadataRejectsNullDocument()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val size = intArrayOf(0)
        assertEquals(
            -3,
            NativeBridge.agentCoreTraceAttrFilterMetadata(null, null, size),
            "a null document must surface a null argument",
        )
    }

    @Test
    fun traceAttrKeysReportsStableOtelConstants()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val out = readJson { buffer, size ->
            NativeBridge.agentCoreTraceAttrKeys(buffer, size)
        }

        assertTrue(out.contains("\"provider\":\"tpipe.provider\""), "the provider key must be reported: $out")
        assertTrue(out.contains("agentcore.runtime.arn"), "the runtime-arn key must be reported: $out")
        assertTrue(out.contains("agentcore.policy.engine_id"), "the policy engine key must be reported: $out")
        assertTrue(out.contains("agentcore.payments.instrument_id"), "the payments key must be reported: $out")
    }

    @Test
    fun policyEvaluateAllowsByDefault()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        assertEquals(
            1,
            NativeBridge.agentCorePolicyEvaluate("action-x", "{}"),
            "the default log-only policy evaluator must allow any action",
        )
        assertEquals(
            1,
            NativeBridge.agentCorePolicyEvaluate("", ""),
            "the log-only evaluator must allow a blank action with no arguments",
        )
    }

    @Test
    fun policySessionHeaderCarriesExpectedHeader()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val out = readJson { buffer, size ->
            NativeBridge.agentCorePolicySessionHeader("sess-1", buffer, size)
        }

        assertTrue(
            out.contains("\"x-amzn-bedrock-agentcore-policy-session-id\":\"sess-1\""),
            "the temporal policy session must carry its header: $out",
        )
    }

    @Test
    fun policySessionHeaderRejectsBlankSessionId()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val size = intArrayOf(0)
        assertEquals(
            -3,
            NativeBridge.agentCorePolicySessionHeader("  ", null, size),
            "a blank session id must surface a null argument",
        )
    }

    @Test
    fun gatewayCredentialsNormalizeRoundTrips()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val input = """{"accessKeyId":"AKIA","secretAccessKey":"secret","sessionToken":"tok"}"""
            .toByteArray(Charsets.UTF_8)
        val out = readJson { buffer, size ->
            NativeBridge.agentCoreGatewayCredentialsNormalize(input, buffer, size)
        }

        assertTrue(out.contains("\"accessKeyId\":\"AKIA\""), "the access key must round-trip: $out")
        assertTrue(out.contains("\"secretAccessKey\":\"secret\""), "the secret must round-trip: $out")
        assertTrue(out.contains("\"sessionToken\":\"tok\""), "the session token must round-trip: $out")
    }

    @Test
    fun gatewayCredentialsWithoutSessionTokenSurfacesNull()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val input = """{"accessKeyId":"AKIA","secretAccessKey":"secret"}""".toByteArray(Charsets.UTF_8)
        val out = readJson { buffer, size ->
            NativeBridge.agentCoreGatewayCredentialsNormalize(input, buffer, size)
        }

        assertTrue(
            out.contains("\"sessionToken\":null"),
            "a missing session token must surface JSON null, not be dropped: $out",
        )
    }

    @Test
    fun gatewayCredentialsNormalizeRejectsNullDocument()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val size = intArrayOf(0)
        assertEquals(
            -3,
            NativeBridge.agentCoreGatewayCredentialsNormalize(null, null, size),
            "a null document must surface a null argument",
        )
    }
}
