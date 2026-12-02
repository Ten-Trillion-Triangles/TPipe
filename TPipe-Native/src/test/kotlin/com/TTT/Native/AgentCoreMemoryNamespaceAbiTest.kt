package com.TTT.Native

import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue

class AgentCoreMemoryNamespaceAbiTest
{
    private fun readString(reader: (ByteArray?, IntArray) -> Int): String
    {
        val size = intArrayOf(0)
        assertEquals(0, reader(null, size))
        val buffer = ByteArray(size[0])
        assertEquals(0, reader(buffer, size))
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    @Test
    fun templateAndConfigurationRoutesPreserveJvmExpansionAndValidation()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")

        val variables = "{\"tenant\":\"acme\",\"actor\":\"default\"}"
        val overrides = "{\"actor\":\"guest\"}"
        val template = "/tenant/{tenant}/actor/{actor}"
        assertEquals(
            "/tenant/acme/actor/guest",
            readString { buffer, size ->
                NativeBridge.agentCoreMemoryNamespaceTemplateExpand(
                    template.toByteArray(Charsets.UTF_8),
                    variables.toByteArray(Charsets.UTF_8),
                    overrides.toByteArray(Charsets.UTF_8),
                    buffer,
                    size,
                )
            },
        )

        val strategies = """{"facts":{"template":"users/{tenant}/actor-{actor}/facts/","variables":$variables}}"""
        assertEquals(
            "users/acme/actor-7/facts/",
            readString { buffer, size ->
                NativeBridge.agentCoreMemoryNamespaceConfigurationExpand(
                    strategies.toByteArray(Charsets.UTF_8),
                    "facts".toByteArray(Charsets.UTF_8),
                    "{\"actor\":\"7\"}".toByteArray(Charsets.UTF_8),
                    buffer,
                    size,
                )
            },
        )
    }

    @Test
    fun templateRoutesRejectMissingVariablesAndNonStringMapValues()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")

        val missingVariableStatus = NativeBridge.agentCoreMemoryNamespaceTemplateExpand(
            "users/{tenant}".toByteArray(Charsets.UTF_8),
            "{}".toByteArray(Charsets.UTF_8),
            "{}".toByteArray(Charsets.UTF_8),
            null,
            intArrayOf(0),
        )
        assertEquals(-1, missingVariableStatus)

        val nonStringValueStatus = NativeBridge.agentCoreMemoryNamespaceTemplateExpand(
            "users/{tenant}".toByteArray(Charsets.UTF_8),
            "{\"tenant\":42}".toByteArray(Charsets.UTF_8),
            "{}".toByteArray(Charsets.UTF_8),
            null,
            intArrayOf(0),
        )
        assertEquals(-1, nonStringValueStatus)
    }
}
