package com.TTT.Native

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * Verifies the AgentCore identity value-type C route reproduces the JVM's
 * exact token masking, scope cache-key, and config validation.
 */
class AgentCoreIdentityAbiTest
{
    private fun readJson(
        reader: (ByteArray?, IntArray) -> Int,
    ): String
    {
        val size = intArrayOf(0)
        val queryStatus = reader(null, size)
        assertEquals(0, queryStatus, "identity size query failed")
        val buffer = ByteArray(size[0])
        assertEquals(0, reader(buffer, size), "identity read failed")
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    @Test
    fun tokenOpMasksTheDiagnosticRepresentation()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val out =
            readJson { buffer, size ->
                NativeBridge.agentCoreIdentityValue(
                    """{"op":"token","value":"abc-123"}""".toByteArray(Charsets.UTF_8),
                    buffer,
                    size,
                )
            }

        assertTrue(out.contains("\"value\":\"abc-123\""), "the token value must round-trip: $out")
        assertTrue(
            out.contains("\"authorizationHeader\":\"Bearer abc-123\""),
            "the authorization header must be Bearer-prefixed: $out",
        )
        assertTrue(
            out.contains("\"redacted\":\"[REDACTED]\""),
            "the diagnostic representation must stay redacted: $out",
        )
        assertTrue(out.contains("\"isBlank\":false"), "a non-blank value must report isBlank false: $out")
    }

    @Test
    fun scopeOpProducesTheDeterministicCacheKey()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val out =
            readJson { buffer, size ->
                NativeBridge.agentCoreIdentityValue(
                    """{"op":"scope","scope":{"principalKind":"WORKLOAD","principalId":"p-1","resourceId":"r-1","scopes":["s-a","s-b"]}}"""
                        .toByteArray(Charsets.UTF_8),
                    buffer,
                    size,
                )
            }

        assertTrue(
            out.contains("\"cacheKey\":\"8:WORKLOAD3:p-13:r-13:s-a3:s-b\""),
            "the scope cache key must be deterministic and non-secret: $out",
        )
        assertTrue(out.contains("\"scopes\":[\"s-a\",\"s-b\"]"), "the scopes must round-trip: $out")
    }

    @Test
    fun configOpRoundTripsTheExpirySkew()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val out =
            readJson { buffer, size ->
                NativeBridge.agentCoreIdentityValue(
                    """{"op":"config","config":{"expirySkewMillis":9000}}""".toByteArray(Charsets.UTF_8),
                    buffer,
                    size,
                )
            }

        assertTrue(out.contains("\"expirySkewMillis\":9000"), "the expiry skew must round-trip: $out")
    }

    @Test
    fun tokenOpRejectsBlankValues()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val size = intArrayOf(0)
        val status =
            NativeBridge.agentCoreIdentityValue(
                """{"op":"token","value":""}""".toByteArray(Charsets.UTF_8),
                null,
                size,
            )
        assertTrue(status != 0, "a blank token value must reject: got $status")
    }
}
