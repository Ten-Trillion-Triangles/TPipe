package com.TTT.Native

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * Verifies the AgentCore payment-challenge parser C route reproduces the
 * JVM's exact field extraction (scheme, network, amount, currency).
 */
class AgentCorePaymentParserAbiTest
{
    private fun readJson(
        reader: (ByteArray?, IntArray) -> Int,
    ): String
    {
        val size = intArrayOf(0)
        val queryStatus = reader(null, size)
        assertEquals(0, queryStatus, "parser size query failed")
        val buffer = ByteArray(size[0])
        assertEquals(0, reader(buffer, size), "parser read failed")
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    @Test
    fun parsesAllChallengeFields()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val out =
            readJson { buffer, size ->
                NativeBridge.agentCoreParsePaymentChallenge(
                    "scheme=exact, network=mpp, amount=42, currency=USD".toByteArray(Charsets.UTF_8),
                    buffer,
                    size,
                )
            }

        assertTrue(out.contains("\"scheme\":\"exact\""), "the scheme must be extracted: $out")
        assertTrue(out.contains("\"network\":\"mpp\""), "the network must be extracted: $out")
        assertTrue(out.contains("\"amount\":\"42\""), "the amount must be extracted: $out")
        assertTrue(out.contains("\"currency\":\"USD\""), "the currency must be extracted: $out")
    }

    @Test
    fun mapsTypeOntoScheme()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val out =
            readJson { buffer, size ->
                NativeBridge.agentCoreParsePaymentChallenge(
                    "type=x402, amount=9".toByteArray(Charsets.UTF_8),
                    buffer,
                    size,
                )
            }

        assertTrue(out.contains("\"scheme\":\"x402\""), "the type alias must map onto scheme: $out")
        assertTrue(out.contains("\"network\":null"), "an absent network must stay null: $out")
    }

    @Test
    fun unparseableChallengeReportsUnknownScheme()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val out =
            readJson { buffer, size ->
                NativeBridge.agentCoreParsePaymentChallenge(
                    "nonsense".toByteArray(Charsets.UTF_8),
                    buffer,
                    size,
                )
            }

        assertTrue(out.contains("\"scheme\":\"unknown\""), "an unparseable challenge must report unknown: $out")
        assertTrue(out.contains("\"network\":null"), "an unparseable challenge must leave the network null: $out")
    }

    @Test
    fun parserRejectsNullInput()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val size = intArrayOf(0)
        assertEquals(
            -3,
            NativeBridge.agentCoreParsePaymentChallenge(null, null, size),
            "a null input must surface a null argument",
        )
    }
}
