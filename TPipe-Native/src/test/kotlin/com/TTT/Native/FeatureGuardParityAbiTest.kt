package com.TTT.Native

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/** Verifies bridge-side guards agree with generated symbol feature groups. */
class FeatureGuardParityAbiTest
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
    fun `trace node bridge follows tracing group without pipeline`()
    {
        assumeTrue(
            TpipeAbiFeature.enabledGroups() == listOf("core", "handle", "callbacks", "tracing"),
            "Run this regression with -PtpipeAbi.include=core,handle,callbacks,tracing",
        )
        assertTrue(TpipeAbiFeature.TRACING)
        assertFalse(TpipeAbiFeature.PIPELINE)

        TpipeNative.init(null)
        val node = createTraceNode(
            "node-1".toByteArray(),
            "pipe-1".toByteArray(),
            "INFO".toByteArray(),
        )
        try {
            assertTrue(node > 0L)
            val nodeHandle = TpipeHandle.fromRaw(node)
            assertEquals("node-1", readString { buffer, size -> traceNodeGetNodeId(nodeHandle, buffer, size) })
            assertEquals("pipe-1", readString { buffer, size -> traceNodeGetPipeName(nodeHandle, buffer, size) })
        }

        finally {
            if(node > 0L) assertEquals(0, releaseTraceNode(TpipeHandle.fromRaw(node)))
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `MCP annotations bridge follows pipe group without pipeline`()
    {
        assumeTrue(
            TpipeAbiFeature.enabledGroups() == listOf("core", "handle", "callbacks", "pipe"),
            "Run this regression with -PtpipeAbi.include=core,handle,callbacks,pipe",
        )
        assertTrue(TpipeAbiFeature.PIPE)
        assertFalse(TpipeAbiFeature.PIPELINE)

        TpipeNative.init(null)
        val annotations = createMcpAnnotations()
        try {
            assertTrue(annotations > 0L)
            assertEquals("null", readString { buffer, size -> mcpGetMcpAnnotationsAudienceJson(TpipeHandle.fromRaw(annotations), buffer, size) })
        }

        finally {
            if(annotations > 0L) assertEquals(0, releaseMcpAnnotations(TpipeHandle.fromRaw(annotations)))
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `context bridge follows context group without pipeline`()
    {
        assumeTrue(
            TpipeAbiFeature.enabledGroups() == listOf("core", "handle", "callbacks", "context"),
            "Run this regression with -PtpipeAbi.include=core,handle,callbacks,context",
        )
        assertTrue(TpipeAbiFeature.CONTEXT)
        assertFalse(TpipeAbiFeature.PIPELINE)

        TpipeNative.init(null)
        val result = createContextElementSearchResultWithElement("seed".toByteArray())
        val config = NativeBridge.createMemoryIntrospectionConfig()
        try {
            assertTrue(result > 0L)
            val resultHandle = TpipeHandle.fromRaw(result)
            assertEquals(0, contextElementSearchResultSetElement(resultHandle, "updated".toByteArray()))
            assertEquals("\"updated\"", readString { buffer, size -> NativeBridge.contextElementSearchResultGetElement(result, buffer, size) })
            assertFalse(config.isNull)
            assertEquals(0, NativeBridge.memoryIntrospectionConfigSetAllowRead(config, false))
            assertEquals(0, NativeBridge.memoryIntrospectionConfigGetAllowRead(config))
        }

        finally {
            if(config.isNull.not()) assertEquals(0, NativeBridge.releaseMemoryIntrospectionConfig(config))
            if(result > 0L) assertEquals(0, NativeBridge.releaseContextElementSearchResult(result))
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `manifold private-field bridge follows manifold group without pipeline`()
    {
        assumeTrue(
            TpipeAbiFeature.enabledGroups() == listOf("core", "handle", "callbacks", "manifold"),
            "Run this regression with -PtpipeAbi.include=core,handle,callbacks,manifold",
        )
        assertTrue(TpipeAbiFeature.MANIFOLD)
        assertFalse(TpipeAbiFeature.PIPELINE)

        TpipeNative.init(null)
        val manifold = NativeBridge.createManifold()
        try {
            assertFalse(manifold.isNull)
            assertEquals(
                0,
                manifoldSetAgentPipeNamesJson(manifold, "[\"alpha\",\"beta\"]".toByteArray()),
            )
            assertEquals(
                "[\"alpha\",\"beta\"]",
                readString { buffer, size -> manifoldGetAgentPipeNamesJson(manifold, buffer, size) },
            )
        }

        finally {
            if(manifold.isNull.not()) assertEquals(0, NativeBridge.releaseManifold(manifold))
            TpipeNative.shutdown()
        }
    }
}
