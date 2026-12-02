package com.TTT.Native

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * Verifies the AgentCore Gateway config-mapping C route reproduces the JVM's
 * exact `toMcpRemoteClientConfig` behavior: endpoint, nested client fields,
 * namespace prefix, and the temporal-policy request header.
 */
class AgentCoreGatewayConfigAbiTest
{
    private fun readJson(
        reader: (ByteArray?, IntArray) -> Int,
    ): String
    {
        val size = intArrayOf(0)
        val queryStatus = reader(null, size)
        assertEquals(0, queryStatus, "mapping size query failed")
        val buffer = ByteArray(size[0])
        assertEquals(0, reader(buffer, size), "mapping read failed")
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    private val doc =
        """
        {
          "endpoint":"https://gateway.aws.us-east-1.amazonaws.com/mcp/agent-core",
          "namespacePrefix":"gw__",
          "mcp":{"clientName":"my-client","requestHeaders":{"X-Tenant":"t-1"},"requestTimeoutMillis":12345},
          "temporalPolicySession":"pol-1"
        }
        """
            .trimIndent()
            .toByteArray(Charsets.UTF_8)

    @Test
    fun mapsGatewayConfigToMcpRemoteClientConfig()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val out =
            readJson { buffer, size ->
                NativeBridge.agentCoreGatewayConfigToMcp(doc, buffer, size)
            }

        assertTrue(
            out.contains("\"endpoint\":\"https://gateway.aws.us-east-1.amazonaws.com/mcp/agent-core\""),
            "the mapped config must carry the gateway endpoint: $out",
        )
        assertTrue(
            out.contains("\"clientName\":\"my-client\""),
            "the nested client name must survive the mapping: $out",
        )
        assertTrue(
            out.contains("\"X-Tenant\":\"t-1\""),
            "the request header must survive the mapping: $out",
        )
        assertTrue(
            out.contains("\"x-amzn-bedrock-agentcore-policy-session-id\":\"pol-1\""),
            "the temporal-policy session must become the request header: $out",
        )
        assertTrue(
            out.contains("\"namespacePrefix\":\"gw__\""),
            "the namespace prefix must survive the mapping: $out",
        )
        assertTrue(
            out.contains("\"requestTimeoutMillis\":12345"),
            "the long request timeout must survive the mapping: $out",
        )
    }

    @Test
    fun mappingDefaultsMcpSubDocument()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val minimal =
            """{"endpoint":"https://gateway.example/mcp"}""".toByteArray(Charsets.UTF_8)
        val out =
            readJson { buffer, size ->
                NativeBridge.agentCoreGatewayConfigToMcp(minimal, buffer, size)
            }

        assertTrue(
            out.contains("\"endpoint\":\"https://gateway.example/mcp\""),
            "the endpoint must survive when no mcp sub-document is supplied: $out",
        )
        assertTrue(
            out.contains("\"clientName\":\"TPipe-MCP-Remote-Client\""),
            "the default client name must apply when no mcp sub-document is supplied: $out",
        )
    }

    @Test
    fun mappingRejectsNullDocument()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val size = intArrayOf(0)
        assertEquals(
            -3,
            NativeBridge.agentCoreGatewayConfigToMcp(null, null, size),
            "a null document must surface a null argument",
        )
    }
}
