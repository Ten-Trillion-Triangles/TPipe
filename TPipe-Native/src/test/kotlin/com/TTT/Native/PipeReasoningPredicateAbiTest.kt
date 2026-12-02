package com.TTT.Native

import com.TTT.Pipe.Pipe
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

class PipeReasoningPredicateAbiTest
{
    @Test
    fun `reasoning-pipe predicate follows the JVM parent relationship`()
    {
        assumeTrue(TpipeAbiFeature.PIPE, "reasoning-pipe predicate requires the pipe feature group")
        TpipeNative.init(null)
        val parentHandle = NativeBridge.createPipe()
        val childHandle = NativeBridge.createPipe()
        try {
            val parent = HandleRegistry.lookup(parentHandle)!!.target as Pipe
            val child = HandleRegistry.lookup(childHandle)!!.target as Pipe

            assertFalse(parent.isReasoningPipe())
            assertFalse(child.isReasoningPipe())
            assertEquals(0, NativeBridge.pipeIsReasoningPipe(parentHandle))
            assertEquals(0, NativeBridge.pipeIsReasoningPipe(childHandle))

            assertEquals(0, NativeBridge.pipeSetReasoningPipeHandle(parentHandle, childHandle))

            assertTrue(child.isReasoningPipe())
            assertEquals(1, NativeBridge.pipeIsReasoningPipe(childHandle))
            assertFalse(parent.isReasoningPipe())
            assertEquals(0, NativeBridge.pipeIsReasoningPipe(parentHandle))
        }

        finally {
            if(!parentHandle.isNull) NativeBridge.releasePipe(parentHandle)
            if(!childHandle.isNull) NativeBridge.releasePipe(childHandle)
            TpipeNative.shutdown()
        }
    }
}
