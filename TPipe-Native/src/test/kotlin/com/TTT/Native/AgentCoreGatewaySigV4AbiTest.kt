package com.TTT.Native

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * Verifies the AgentCore Gateway SigV4 signing C route reproduces the JVM's
 * exact canonical-request + HMAC signature behavior (deterministic via a
 * fixed UTC clock).
 */
class AgentCoreGatewaySigV4AbiTest
{
    private fun readJson(
        reader: (ByteArray?, IntArray) -> Int,
    ): String
    {
        val size = intArrayOf(0)
        val queryStatus = reader(null, size)
        assertEquals(0, queryStatus, "codec size query failed")
        val buffer = ByteArray(size[0])
        assertEquals(0, reader(buffer, size), "codec read failed")
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    private val doc =
        """
        {
          "region":"us-east-1",
          "accessKeyId":"AKIDEXAMPLE",
          "secretAccessKey":"wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY",
          "timestamp":"2025-01-01T00:00:00Z",
          "url":"https://gateway.aws.us-east-1.amazonaws.com/mcp/agent-core",
          "method":"POST",
          "headers":{"Content-Type":"application/json"}
        }
        """
            .trimIndent()
            .toByteArray(Charsets.UTF_8)
    private val body = """{"jsonrpc":"2.0","id":1,"method":"tools/list"}""".toByteArray(Charsets.UTF_8)

    @Test
    fun signProducesDeterministicReferenceSignature()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val out =
            readJson { buffer, size ->
                NativeBridge.agentCoreGatewaySigV4Sign(doc, body, buffer, size)
            }

        assertTrue(
            out.contains("\"Host\":\"gateway.aws.us-east-1.amazonaws.com\""),
            "the signed headers must carry the host: $out",
        )
        assertTrue(
            out.contains("\"x-amz-date\":\"20250101T000000Z\""),
            "the signed headers must carry the fixed UTC amz-date: $out",
        )
        assertTrue(
            out.contains(
                "AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20250101/us-east-1/bedrock-agentcore/aws4_request",
            ),
            "the authorization must carry the credential scope: $out",
        )
        assertTrue(
            out.contains("SignedHeaders=content-type;host;x-amz-content-sha256;x-amz-date"),
            "the signed header list must be complete and sorted: $out",
        )
        assertTrue(
            out.contains("ffd8ccac7e715ca08def2247a7e657eb3c5f95c2c2c4ab5aecac1cdcbe035a16"),
            "the signature must match the deterministic reference value: $out",
        )
        assertTrue(
            !out.contains("x-amz-security-token"),
            "no security-token header must be emitted without a session token: $out",
        )
    }

    @Test
    fun signSurfacesSessionToken()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val tokenDoc =
            (String(doc, Charsets.UTF_8).dropLast(1) + ",\"sessionToken\":\"temp-token\"}")
                .toByteArray(Charsets.UTF_8)
        val out =
            readJson { buffer, size ->
                NativeBridge.agentCoreGatewaySigV4Sign(tokenDoc, body, buffer, size)
            }

        assertTrue(
            out.contains("\"x-amz-security-token\":\"temp-token\""),
            "a session token must surface as the security-token header: $out",
        )
    }

    @Test
    fun signRejectsNullDocument()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val size = intArrayOf(0)
        assertEquals(
            -3,
            NativeBridge.agentCoreGatewaySigV4Sign(null, body, null, size),
            "a null document must surface a null argument",
        )
    }
}
