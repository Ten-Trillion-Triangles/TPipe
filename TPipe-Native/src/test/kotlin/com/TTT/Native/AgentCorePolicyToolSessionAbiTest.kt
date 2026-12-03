package com.TTT.Native

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * Verifies the AgentCore policy/tool-session normalize C route reproduces
 * the JVM's exact enum coercion, default filling, and session-didn't-construct
 * behavior.
 */
class AgentCorePolicyToolSessionAbiTest
{
    private fun readJson(
        reader: (ByteArray?, IntArray) -> Int,
    ): String
    {
        val size = intArrayOf(0)
        val queryStatus = reader(null, size)
        assertEquals(0, queryStatus, "normalize size query failed")
        val buffer = ByteArray(size[0])
        assertEquals(0, reader(buffer, size), "normalize read failed")
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    @Test
    fun policyConfigNormalizesDefaultsAndOverrides()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val defaults =
            readJson { buffer, size ->
                NativeBridge.agentCorePolicyToolSessionNormalize(
                    """{"op":"policyConfig"}""".toByteArray(Charsets.UTF_8),
                    buffer,
                    size,
                )
            }

        assertTrue(defaults.contains("\"mode\":\"LOG_ONLY\""), "an empty config must normalize to LOG_ONLY: $defaults")
        assertTrue(defaults.contains("\"pollIntervalMillis\":500"), "the poll default must be 500: $defaults")
        assertTrue(defaults.contains("\"timeoutMillis\":30000"), "the timeout default must be 30000: $defaults")

        val enforce =
            readJson { buffer, size ->
                NativeBridge.agentCorePolicyToolSessionNormalize(
                    """{"op":"policyConfig","mode":"ENFORCE","pollIntervalMillis":120,"timeoutMillis":5000}"""
                        .toByteArray(Charsets.UTF_8),
                    buffer,
                    size,
                )
            }

        assertTrue(enforce.contains("\"mode\":\"ENFORCE\""), "the ENFORCE mode must be preserved: $enforce")
        assertTrue(enforce.contains("\"pollIntervalMillis\":120"), "the overridden poll interval must be preserved: $enforce")
        assertTrue(enforce.contains("\"timeoutMillis\":5000"), "the overridden timeout must be preserved: $enforce")
    }

    @Test
    fun policyBindingRoundTrips()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val out =
            readJson { buffer, size ->
                NativeBridge.agentCorePolicyToolSessionNormalize(
                    """{"op":"policyBinding","gatewayIdentifier":"gw-1","policyEngineIdentifier":"pe-1","mode":"ENFORCE"}"""
                        .toByteArray(Charsets.UTF_8),
                    buffer,
                    size,
                )
            }

        assertTrue(out.contains("\"gatewayIdentifier\":\"gw-1\""), "the gateway id must round-trip: $out")
        assertTrue(out.contains("\"policyEngineIdentifier\":\"pe-1\""), "the policy engine id must round-trip: $out")
        assertTrue(out.contains("\"mode\":\"ENFORCE\""), "the binding mode must be preserved: $out")
    }

    @Test
    fun toolSessionRoundTripsBothKinds()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val browser =
            readJson { buffer, size ->
                NativeBridge.agentCorePolicyToolSessionNormalize(
                    """{"op":"toolSession","kind":"browser","sessionId":"bs-1","ownerSessionId":"own-1","browserIdentifier":"br-9"}"""
                        .toByteArray(Charsets.UTF_8),
                    buffer,
                    size,
                )
            }

        assertTrue(browser.contains("\"kind\":\"browser\""), "the browser kind must round-trip: $browser")
        assertTrue(browser.contains("\"browserIdentifier\":\"br-9\""), "the browser identifier must round-trip: $browser")

        val ci =
            readJson { buffer, size ->
                NativeBridge.agentCorePolicyToolSessionNormalize(
                    """{"op":"toolSession","kind":"codeInterpreter","sessionId":"ci-1","ownerSessionId":"own-2","codeInterpreterIdentifier":"ci-7"}"""
                        .toByteArray(Charsets.UTF_8),
                    buffer,
                    size,
                )
            }

        assertTrue(ci.contains("\"kind\":\"codeInterpreter\""), "the code-interpreter kind must round-trip: $ci")
        assertTrue(ci.contains("\"codeInterpreterIdentifier\":\"ci-7\""), "the CI identifier must round-trip: $ci")
    }

    @Test
    fun invalidToolSessionKindRejects()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val size = intArrayOf(0)
        val status =
            NativeBridge.agentCorePolicyToolSessionNormalize(
                """{"op":"toolSession","kind":"nope"}""".toByteArray(Charsets.UTF_8),
                null,
                size,
            )
        assertTrue(status != 0, "an invalid tool-session kind must reject: got $status")
    }

    @Test
    fun normalizeRejectsNullDocument()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val size = intArrayOf(0)
        assertEquals(
            -3,
            NativeBridge.agentCorePolicyToolSessionNormalize(null, null, size),
            "a null document must surface a null argument",
        )
    }
}
