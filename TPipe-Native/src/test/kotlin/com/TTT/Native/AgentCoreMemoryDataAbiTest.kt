package com.TTT.Native

import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue

class AgentCoreMemoryDataAbiTest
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
    fun memoryConfigResolvesJvmDefaultsAndExplicitOverrides()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")

        assertEquals(
            """{"memoryId":"memory-42","instanceId":"memory-42","contextNamespace":"/tpipe/memory-42/context","todoNamespace":"/tpipe/memory-42/todo","contextIndexNamespace":"/tpipe/memory-42/index/context","todoIndexNamespace":"/tpipe/memory-42/index/todo"}""",
            readString { buffer, size ->
                NativeBridge.agentCoreMemoryConfigResolve(
                    """{"memoryId":"memory-42"}""".toByteArray(Charsets.UTF_8),
                    buffer,
                    size,
                )
            },
        )

        assertEquals(
            """{"memoryId":"memory-42","instanceId":"tenant-7","contextNamespace":"/custom/context","todoNamespace":"/tpipe/tenant-7/todo","contextIndexNamespace":"/tpipe/tenant-7/index/context","todoIndexNamespace":"/tpipe/tenant-7/index/todo"}""",
            readString { buffer, size ->
                NativeBridge.agentCoreMemoryConfigResolve(
                    """{"memoryId":"memory-42","instanceId":"tenant-7","contextNamespace":"/custom/context"}"""
                        .toByteArray(Charsets.UTF_8),
                    buffer,
                    size,
                )
            },
        )
    }

    @Test
    fun memoryManifestUsesJvmDefaultsAndRejectsInvalidFieldTypes()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")

        assertEquals(
            """{"schemaVersion":1,"key":"ctx/a","kind":"CONTEXT","revision":3,"generation":5,"chunkCount":2,"checksum":"abc","codec":"gzip+base64+sha256-serialized","createdAt":"2026-09-25T00:00:00Z"}""",
            readString { buffer, size ->
                NativeBridge.agentCoreMemoryManifestResolve(
                    """{"key":"ctx/a","kind":"CONTEXT","revision":3,"generation":5,"chunkCount":2,"checksum":"abc","createdAt":"2026-09-25T00:00:00Z"}"""
                        .toByteArray(Charsets.UTF_8),
                    buffer,
                    size,
                )
            },
        )

        assertEquals(
            -1,
            NativeBridge.agentCoreMemoryManifestResolve(
                """{"key":"ctx/a","kind":"CONTEXT","revision":"3","generation":5,"chunkCount":2,"checksum":"abc","createdAt":"now"}"""
                    .toByteArray(Charsets.UTF_8),
                null,
                intArrayOf(0),
            ),
        )
    }
}
