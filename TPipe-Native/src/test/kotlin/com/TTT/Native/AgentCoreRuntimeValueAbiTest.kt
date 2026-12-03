package com.TTT.Native

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * Verifies the AgentCore runtime value normalize C route reproduces the
 * JVM's exact data-class defaults, AWS [CommandExecutionStatus] value
 * mapping, and host-config default filling.
 */
class AgentCoreRuntimeValueAbiTest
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
        NativeBridge.agentCoreRuntimeValueNormalize(doc.toByteArray(Charsets.UTF_8), buffer, size)

    @Test
    fun rawResponseRoundTrips()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val out = readJson(
            """{"op":"rawResponse","statusCode":201,"body":"hello","sessionId":"s-1","requestId":"r-1"}""",
        ) { buffer, size -> normalize("""{"op":"rawResponse","statusCode":201,"body":"hello","sessionId":"s-1","requestId":"r-1"}""", buffer, size) }
        assertTrue(out.contains("\"statusCode\":201"), "statusCode must round-trip: $out")
        assertTrue(out.contains("\"body\":\"hello\""), "body must round-trip: $out")
        assertTrue(out.contains("\"sessionId\":\"s-1\""), "sessionId must round-trip: $out")
        assertTrue(out.contains("\"requestId\":\"r-1\""), "requestId must round-trip: $out")
    }

    @Test
    fun commandResultMapsStatusValues()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val completed =
            readJson(
                """{"op":"commandResult","stdout":"out","stderr":"err","exitCode":0,"status":"Completed","runtimeSessionId":"rs-1"}""",
            ) { buffer, size ->
                normalize(
                    """{"op":"commandResult","stdout":"out","stderr":"err","exitCode":0,"status":"Completed","runtimeSessionId":"rs-1"}""",
                    buffer,
                    size,
                )
            }

        assertTrue(completed.contains("\"status\":\"COMPLETED\""), "Completed must map to the getValue() string: $completed")
        assertTrue(completed.contains("\"exitCode\":0"), "exitCode must round-trip: $completed")

        val timedOut =
            readJson(
                """{"op":"commandResult","stdout":"","stderr":"","status":"TimedOut"}""",
            ) { buffer, size ->
                normalize("""{"op":"commandResult","stdout":"","stderr":"","status":"TimedOut"}""", buffer, size)
            }

        assertTrue(timedOut.contains("\"status\":\"TIMED_OUT\""), "TimedOut must map to its value string: $timedOut")
        assertTrue(timedOut.contains("\"exitCode\":null"), "an omitted exitCode must stay null: $timedOut")

        val unknown =
            readJson(
                """{"op":"commandResult","stdout":"o","status":"Mystery"}""",
            ) { buffer, size -> normalize("""{"op":"commandResult","stdout":"o","status":"Mystery"}""", buffer, size) }
        assertTrue(unknown.contains("\"status\":\"Mystery\""), "an unknown status must map to SdkUnknown and keep its value: $unknown")
    }

    @Test
    fun runtimeHostConfigFillsDefaults()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val defaults = readJson("""{"op":"runtimeHostConfig"}""") { buffer, size ->
            normalize("""{"op":"runtimeHostConfig"}""", buffer, size)
        }

        assertTrue(defaults.contains("\"bindAddress\":\"0.0.0.0\""), "the bind default must be 0.0.0.0: $defaults")
        assertTrue(defaults.contains("\"port\":8080"), "the port default must be 8080: $defaults")
        assertTrue(defaults.contains("\"invocationPath\":\"/invocations\""), "the invocation default must be /invocations: $defaults")
        assertTrue(defaults.contains("\"sessionMode\":\"ISOLATED\""), "the mode default must be ISOLATED: $defaults")
        assertTrue(defaults.contains("\"abortOnClientDisconnect\":true"), "the abort default must be true: $defaults")

        val partial =
            readJson(
                """{"op":"runtimeHostConfig","port":9090,"sessionMode":"SHARED","abortOnClientDisconnect":false}""",
            ) { buffer, size ->
                normalize(
                    """{"op":"runtimeHostConfig","port":9090,"sessionMode":"SHARED","abortOnClientDisconnect":false}""",
                    buffer,
                    size,
                )
            }

        assertTrue(partial.contains("\"port\":9090"), "the supplied port must win: $partial")
        assertTrue(partial.contains("\"sessionMode\":\"SHARED\""), "the supplied mode must win: $partial")
        assertTrue(partial.contains("\"abortOnClientDisconnect\":false"), "the supplied abort flag must win: $partial")
        assertTrue(partial.contains("\"pingPath\":\"/ping\""), "the omitted pingPath must keep its default: $partial")
    }

    @Test
    fun mcpHostConfigFillsDefaults()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val defaults = readJson("""{"op":"mcpHostConfig"}""") { buffer, size ->
            normalize("""{"op":"mcpHostConfig"}""", buffer, size)
        }

        assertTrue(defaults.contains("\"port\":8000"), "the MCP port default must be 8000: $defaults")
        assertTrue(defaults.contains("\"path\":\"/mcp\""), "the MCP path default must be /mcp: $defaults")
        assertTrue(defaults.contains("\"authKey\":null"), "the MCP authKey default must be null: $defaults")

        val full =
            readJson(
                """{"op":"mcpHostConfig","bindAddress":"127.0.0.1","port":8001,"path":"/mcp","authKey":"k-1"}""",
            ) { buffer, size ->
                normalize(
                    """{"op":"mcpHostConfig","bindAddress":"127.0.0.1","port":8001,"path":"/mcp","authKey":"k-1"}""",
                    buffer,
                    size,
                )
            }

        assertTrue(full.contains("\"bindAddress\":\"127.0.0.1\""), "the supplied bind address must win: $full")
        assertTrue(full.contains("\"authKey\":\"k-1\""), "the supplied auth key must win: $full")
    }

    @Test
    fun rejectsUnknownOpsAndNullDocs()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val size = intArrayOf(0)
        assertEquals(
            -1,
            normalize("""{"op":"nope"}""", null, size),
            "an unknown op must reject via the route error",
        )
        assertEquals(
            -1,
            normalize("""{"op":"runtimeHostConfig","sessionMode":"Bogus"}""", null, size),
            "an unknown session mode must reject via the route error",
        )
        assertEquals(-3, NativeBridge.agentCoreRuntimeValueNormalize(null, null, size), "a null document must reject with NULL_ARGUMENT")
    }
}
