package com.TTT.Native

import com.TTT.P2P.KillSwitch
import com.TTT.P2P.P2PInterface
import com.TTT.Pipeline.Pipeline
import com.TTT.Native.p2pInterfaceGetPipelineCount
import com.TTT.Native.p2pInterfaceGetPipelineHandleAt
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private class PipelineListingP2PInterface(
    private val pipelines: List<Pipeline>,
) : P2PInterface
{
    override var killSwitch: KillSwitch? = null

    override fun getPipelinesFromInterface(): List<Pipeline> = pipelines
}

class P2PInterfacePipelineHandlesAbiTest
{
    @Test
    fun `pipeline listing ABI exposes original pipeline objects as handles`()
    {
        TpipeNative.init(null)
        try {
            val first = Pipeline().apply { pipelineName = "first-native-pipeline" }
            val second = Pipeline().apply { pipelineName = "second-native-pipeline" }
            val wrongKindHandle = HandleRegistry.allocate(HandleKind.P2P_INTERFACE, first)
            val source = PipelineListingP2PInterface(listOf(first, second))
            val sourceHandle = HandleRegistry.allocate(HandleKind.P2P_INTERFACE, source)

            assertEquals(2, p2pInterfaceGetPipelineCount(sourceHandle))

            val firstRaw = p2pInterfaceGetPipelineHandleAt(sourceHandle, 0)
            val secondRaw = p2pInterfaceGetPipelineHandleAt(sourceHandle, 1)
            assertTrue(firstRaw > 0L)
            assertTrue(secondRaw > 0L)

            val firstEntry = HandleRegistry.lookup(TpipeHandle.fromRaw(firstRaw))
            val secondEntry = HandleRegistry.lookup(TpipeHandle.fromRaw(secondRaw))
            assertNotEquals(wrongKindHandle.raw, firstRaw)
            assertSame(first, firstEntry?.target)
            assertSame(second, secondEntry?.target)
            assertEquals(HandleKind.PIPELINE, firstEntry?.kind)
            assertEquals(HandleKind.PIPELINE, secondEntry?.kind)
            assertEquals(HandleKind.P2P_INTERFACE, HandleRegistry.lookup(wrongKindHandle)?.kind)
            assertEquals(0L, p2pInterfaceGetPipelineHandleAt(sourceHandle, -1))
            assertEquals(0L, p2pInterfaceGetPipelineHandleAt(sourceHandle, 2))
        }

        finally {
            TpipeNative.shutdown()
        }
    }
}
