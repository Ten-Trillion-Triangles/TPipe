package com.TTT.Native

import com.TTT.Pipeline.Pipeline
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class GenericOpenAIPipeReleaseKindAbiTest
{
    @Test
    fun `generic OpenAI release rejects and preserves unrelated pipeline handle`()
    {
        TpipeNative.init(null)
        val pipeline = Pipeline()
        val handle = HandleRegistry.allocate(HandleKind.PIPELINE, pipeline)
        try {
            assertEquals(-2, NativeBridge.releaseGenericOpenAIPipe(handle))

            val entry = HandleRegistry.lookup(handle)
            assertNotNull(entry)
            assertSame(pipeline, entry?.target)
            assertEquals(HandleKind.PIPELINE, entry?.kind)
            assertEquals(0, NativeBridge.releasePipeline(handle))
        }

        finally {
            if(HandleRegistry.lookup(handle) != null)
            {
                NativeBridge.releasePipeline(handle)
            }

            TpipeNative.shutdown()
        }
    }
}
