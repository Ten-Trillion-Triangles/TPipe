package com.TTT.Native

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * Verifies the MCP server-side value type normalize C route reproduces the
 * Kotlin defaults, required-field validation, and the faithful JSON render
 * of [McpHttpHostConfig], [ResourceSubscription], and [Subscription].
 */
class McpServerValuesAbiTest
{
    private fun readJson(doc: String): String
    {
        val size = intArrayOf(0)
        val bytes = doc.toByteArray(Charsets.UTF_8)
        val queryStatus = NativeBridge.mcpServerValuesNormalize(bytes, null, size)
        assertEquals(0, queryStatus, "normalize size query failed for: $doc")
        val buffer = ByteArray(size[0])
        assertEquals(0, NativeBridge.mcpServerValuesNormalize(bytes, buffer, size), "normalize read failed for: $doc")
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    private fun reject(doc: String, expected: Int)
    {
        assertEquals(
            expected,
            NativeBridge.mcpServerValuesNormalize(doc.toByteArray(Charsets.UTF_8), null, intArrayOf(0)),
            "expected $expected for: $doc"
        )
    }

    @Test
    fun httpHostFillsDefaults()
    {
        assumeTrue(TpipeAbiFeature.PIPE, "Pipe feature group is disabled")
        val out = readJson("""{"op":"httpHost"}""")
        assertTrue(out.contains("\"port\":8080"), "the default port must round-trip: $out")
        assertTrue(out.contains("\"authKey\":null"), "an omitted auth key must stay null: $out")
        assertTrue(out.contains("\"bindAddress\":\"127.0.0.1\""), "the default bind address must round-trip: $out")
        assertTrue(out.contains("\"path\":\"/mcp/bridge\""), "the default path must round-trip: $out")
    }

    @Test
    fun httpHostOverrides()
    {
        assumeTrue(TpipeAbiFeature.PIPE, "Pipe feature group is disabled")
        val out = readJson("""{"op":"httpHost","port":9100,"authKey":"k","bindAddress":"0.0.0.0","path":"/bridge"}""")
        assertTrue(out.contains("\"port\":9100"), "the supplied port must round-trip: $out")
        assertTrue(out.contains("\"authKey\":\"k\""), "the supplied auth key must round-trip: $out")
        assertTrue(out.contains("\"bindAddress\":\"0.0.0.0\""), "the supplied bind address must round-trip: $out")
        assertTrue(out.contains("\"path\":\"/bridge\""), "the supplied path must round-trip: $out")
    }

    @Test
    fun resourceSubscriptionRoundTrips()
    {
        assumeTrue(TpipeAbiFeature.PIPE, "Pipe feature group is disabled")
        val out = readJson("""{"op":"resourceSubscription","subscriptionId":"sub-1","uri":"file:///a"}""")
        assertTrue(out.contains("\"subscriptionId\":\"sub-1\""), "the subscription id must round-trip: $out")
        assertTrue(out.contains("\"uri\":\"file:///a\""), "the uri must round-trip: $out")
        assertTrue(out.contains("\"watchService\":null"), "an omitted watch service must stay null: $out")
        assertTrue(out.contains("\"parentPath\":null"), "an omitted parent path must stay null: $out")
    }

    @Test
    fun subscriptionRoundTrips()
    {
        assumeTrue(TpipeAbiFeature.PIPE, "Pipe feature group is disabled")
        val out = readJson("""{"op":"subscription","subscriptionId":"sub-1","uri":"file:///a","subscribedAt":42}""")
        assertTrue(out.contains("\"subscriptionId\":\"sub-1\""), "the subscription id must round-trip: $out")
        assertTrue(out.contains("\"subscribedAt\":42"), "the subscribedAt timestamp must round-trip: $out")
    }

    @Test
    fun rejectsBadInputs()
    {
        assumeTrue(TpipeAbiFeature.PIPE, "Pipe feature group is disabled")
        reject("""{"op":"nope"}""", -1)
        reject("""{"op":"resourceSubscription","uri":"file:///a"}""", -1)
        reject("""garbage""", -1)
    }
}
