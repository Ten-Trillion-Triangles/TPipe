package com.TTT.Native

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * Verifies the AgentCore shell-codec C route reproduces the JVM's exact
 * frame encoding/decoding and status parsing.
 */
class AgentCoreShellCodecAbiTest
{
    private fun readJson(
        reader: (ByteArray?, IntArray) -> Int,
    ): String
    {
        val size = intArrayOf(0)
        val queryStatus = reader(null, size)
        assertEquals(0, queryStatus, "shell-codec size query failed")
        val buffer = ByteArray(size[0])
        assertEquals(0, reader(buffer, size), "shell-codec read failed")
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    @Test
    fun encodeProducesChannelPrefixPlusPayload()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val out =
            readJson { buffer, size ->
                NativeBridge.agentCoreShellCodec(
                    """{"op":"encode","channel":1,"payloadBase64":"aGk="}""".toByteArray(Charsets.UTF_8),
                    buffer,
                    size,
                )
            }

        assertTrue(out.contains("\"channelCode\":1"), "the frame must carry its channel code: $out")
        assertTrue(
            out.contains("\"encodedBase64\":\"AWhp\""),
            "the encoded bytes must be the channel prefix plus payload: $out",
        )
        assertTrue(out.contains("\"encodedLength\":3"), "the encoded length must count the prefix byte: $out")
    }

    @Test
    fun decodeRetainsTheCloseChannel()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val out =
            readJson { buffer, size ->
                NativeBridge.agentCoreShellCodec(
                    """{"op":"decode","bytesBase64":"/3o="}""".toByteArray(Charsets.UTF_8),
                    buffer,
                    size,
                )
            }

        assertTrue(out.contains("\"channelCode\":255"), "a close frame must decode to channel 255: $out")
        assertTrue(out.contains("\"payloadBase64\":\"eg==\""), "the payload bytes must survive the decode: $out")
    }

    @Test
    fun statusParsesJsonAndPlainTextPayloads()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val json =
            readJson { buffer, size ->
                NativeBridge.agentCoreShellCodec(
                    """{"op":"status","payloadBase64":"eyJzdGF0dXMiOiJkb25lIiwiZXhpdENvZGUiOjAsIm1lc3NhZ2UiOiJvayJ9"}""".toByteArray(Charsets.UTF_8),
                    buffer,
                    size,
                )
            }

        assertTrue(json.contains("\"status\":\"done\""), "the JSON payload must parse the status: $json")
        assertTrue(json.contains("\"exitCode\":0"), "the JSON payload must parse the exit code: $json")
        assertTrue(json.contains("\"message\":\"ok\""), "the JSON payload must parse the message: $json")

        val plain =
            readJson { buffer, size ->
                NativeBridge.agentCoreShellCodec(
                    """{"op":"status","payloadBase64":"cGxhaW4tdGV4dA=="}""".toByteArray(Charsets.UTF_8),
                    buffer,
                    size,
                )
            }

        assertTrue(plain.contains("\"status\":\"plain-text\""), "a plain payload must become the status: $plain")
        assertTrue(plain.contains("\"exitCode\":null"), "a plain payload must leave the exit code absent: $plain")
    }

    @Test
    fun shellCodecRejectsNullDocument()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val size = intArrayOf(0)
        assertEquals(
            -3,
            NativeBridge.agentCoreShellCodec(null, null, size),
            "a null document must surface a null argument",
        )
    }
}
