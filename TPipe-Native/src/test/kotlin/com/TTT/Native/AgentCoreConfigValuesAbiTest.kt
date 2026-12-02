package com.TTT.Native

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * Verifies the AgentCore config-values normalize C route reproduces the
 * JVM's exact default filling, enum coercion, and `init` validation for
 * the six AgentCore config value types.
 */
class AgentCoreConfigValuesAbiTest
{
    private fun readJson(
        doc: String,
        reader: (ByteArray?, IntArray) -> Int,
    ): String
    {
        val size = intArrayOf(0)
        val queryStatus = reader(null, size)
        assertEquals(0, queryStatus, "normalize size query failed for: $doc")
        val buffer = ByteArray(size[0])
        assertEquals(0, reader(buffer, size), "normalize read failed for: $doc")
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    private fun normalize(doc: String, buffer: ByteArray?, size: IntArray): Int =
        NativeBridge.agentCoreConfigValuesNormalize(doc.toByteArray(Charsets.UTF_8), buffer, size)

    @Test
    fun runtimeClientConfigFillsDefaultsAndOverrides()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val defaults =
            readJson(
                """{"op":"runtimeClientConfig","endpoint":"https://x.aws"}""",
            ) { buffer, size ->
                normalize("""{"op":"runtimeClientConfig","endpoint":"https://x.aws"}""", buffer, size)
            }

        assertTrue(defaults.contains("\"endpoint\":\"https://x.aws\""), "the endpoint must round-trip: $defaults")
        assertTrue(defaults.contains("\"invocationPath\":\"/invocations\""), "the invocation default must be /invocations: $defaults")
        assertTrue(defaults.contains("\"requestHeaders\":{}"), "the request-headers default must be empty: $defaults")
        assertTrue(defaults.contains("\"sessionHeader\":\"x-amzn-bedrock-agentcore-runtime-session-id\""), "the session-header default: $defaults")
        assertTrue(defaults.contains("\"runtimeArn\":null"), "an omitted runtimeArn must stay null: $defaults")

        val full =
            readJson(
                """{"op":"runtimeClientConfig","endpoint":"https://x.aws","invocationPath":"/in","requestHeaders":{"a":"1"},"runtimeArn":"arn-1","qualifier":"q1"}""",
            ) { buffer, size ->
                normalize(
                    """{"op":"runtimeClientConfig","endpoint":"https://x.aws","invocationPath":"/in","requestHeaders":{"a":"1"},"runtimeArn":"arn-1","qualifier":"q1"}""",
                    buffer,
                    size,
                )
            }

        assertTrue(full.contains("\"invocationPath\":\"/in\""), "the supplied invocation path must win: $full")
        assertTrue(full.contains("\"runtimeArn\":\"arn-1\""), "the supplied runtime arn must win: $full")
        assertTrue(full.contains("\"qualifier\":\"q1\""), "the supplied qualifier must win: $full")
    }

    @Test
    fun shellReconnectEnforcesRange()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val defaults = readJson("""{"op":"shellReconnect"}""") { buffer, size ->
            normalize("""{"op":"shellReconnect"}""", buffer, size)
        }

        assertTrue(defaults.contains("\"maxAttempts\":3"), "the max-attempts default must be 3: $defaults")
        assertTrue(defaults.contains("\"initialDelayMillis\":100"), "the initial-delay default must be 100: $defaults")
        assertTrue(defaults.contains("\"maxDelayMillis\":2000"), "the max-delay default must be 2000: $defaults")

        val custom =
            readJson(
                """{"op":"shellReconnect","maxAttempts":5,"initialDelayMillis":500,"maxDelayMillis":8000}""",
            ) { buffer, size ->
                normalize("""{"op":"shellReconnect","maxAttempts":5,"initialDelayMillis":500,"maxDelayMillis":8000}""", buffer, size)
            }

        assertTrue(custom.contains("\"maxAttempts\":5"), "the supplied max attempts must win: $custom")

        val size = intArrayOf(0)
        assertEquals(
            -1,
            normalize("""{"op":"shellReconnect","maxAttempts":99}""", null, size),
            "an out-of-range maxAttempts must reject via the init check",
        )
    }

    @Test
    fun toolsConfigRoundTripsActionSets()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val browser =
            readJson(
                """{"op":"browserTools","namespace":"ns__","enabledActions":["Run","Close"]}""",
            ) { buffer, size ->
                normalize("""{"op":"browserTools","namespace":"ns__","enabledActions":["Run","Close"]}""", buffer, size)
            }

        assertTrue(browser.contains("\"namespace\":\"ns__\""), "the supplied namespace must win: $browser")
        assertTrue(browser.contains("\"Run\"") && browser.contains("\"Close\""), "the enabled actions must round-trip: $browser")

        val interpreter =
            readJson(
                """{"op":"codeInterpreterTools"}""",
            ) { buffer, size -> normalize("""{"op":"codeInterpreterTools"}""", buffer, size) }
        assertTrue(interpreter.contains("\"namespace\":\"agentcore_code_interpreter__\""), "the default namespace: $interpreter")
        assertTrue(interpreter.contains("\"enabledActions\":[]"), "the default actions must be empty: $interpreter")
    }

    @Test
    fun otelSinkFillsDefaultsAndOverrides()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val defaults = readJson("""{"op":"otelSink"}""") { buffer, size ->
            normalize("""{"op":"otelSink"}""", buffer, size)
        }

        assertTrue(defaults.contains("\"sinkName\":\"agentcore-otel\""), "the sink-name default: $defaults")
        assertTrue(defaults.contains("\"queueCapacity\":1024"), "the queue-capacity default must be 1024: $defaults")
        assertTrue(defaults.contains("\"maximumSerializedSize\":16384"), "the max-size default must be 16384: $defaults")
        assertTrue(defaults.contains("\"dropPolicy\":\"DROP_NEWEST\""), "the drop-policy default must be DROP_NEWEST: $defaults")

        val overrides =
            readJson(
                """{"op":"otelSink","dropPolicy":"DROP_OLDEST","queueCapacity":64,"includeContent":true}""",
            ) { buffer, size ->
                normalize("""{"op":"otelSink","dropPolicy":"DROP_OLDEST","queueCapacity":64,"includeContent":true}""", buffer, size)
            }

        assertTrue(overrides.contains("\"dropPolicy\":\"DROP_OLDEST\""), "the supplied drop policy must win: $overrides")
        assertTrue(overrides.contains("\"queueCapacity\":64"), "the supplied queue capacity must win: $overrides")
        assertTrue(overrides.contains("\"includeContent\":true"), "the supplied include flag must win: $overrides")
    }

    @Test
    fun sessionContextMapsProtocolAndRejectsUnknowns()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val out =
            readJson(
                """{"op":"sessionContext","sessionId":"s-1","protocol":"AGUI","createdAt":12345,"requestCorrelationId":"rc-1","approvedRequestHeaders":{"h":"v"},"threadId":"t-1","runId":"r-1"}""",
            ) { buffer, size ->
                normalize(
                    """{"op":"sessionContext","sessionId":"s-1","protocol":"AGUI","createdAt":12345,"requestCorrelationId":"rc-1","approvedRequestHeaders":{"h":"v"},"threadId":"t-1","runId":"r-1"}""",
                    buffer,
                    size,
                )
            }

        assertTrue(out.contains("\"sessionId\":\"s-1\""), "the session id must round-trip: $out")
        assertTrue(out.contains("\"protocol\":\"AGUI\""), "the protocol must round-trip: $out")
        assertTrue(out.contains("\"createdAt\":12345"), "the creation time must round-trip: $out")
        assertTrue(out.contains("\"requestCorrelationId\":\"rc-1\""), "the supplied correlation id must win: $out")
        assertTrue(out.contains("\"approvedRequestHeaders\":{\"h\":\"v\"}"), "the approved headers must round-trip: $out")

        val size = intArrayOf(0)
        assertEquals(
            -1,
            normalize("""{"op":"sessionContext","sessionId":"s-1","protocol":"Bogus","createdAt":1}""", null, size),
            "an unknown protocol must reject via the route error",
        )
        assertEquals(-3, NativeBridge.agentCoreConfigValuesNormalize(null, null, size), "a null document must reject with NULL_ARGUMENT")
    }
}
