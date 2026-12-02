package com.TTT.Native

import com.TTT.Pipe.BinaryContent
import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.Pipe
import com.TTT.Pipe.TruncationSettings
import com.TTT.Context.ContextWindow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

class PipeTokenCountingAbiTest
{
    @Test
    fun `Pipe token counting ABI routes preserve JVM behavior and handle kinds`()
    {
        assumeTrue(
            TpipeAbiFeature.PIPE && TpipeAbiFeature.CONTENT && TpipeAbiFeature.PIPELINE,
            "Pipe token-counting parity requires pipe, content, and pipeline feature groups",
        )
        TpipeNative.init(null)
        val pipeHandle = NativeBridge.createPipe()
        val contentHandle = NativeBridge.createContent()
        val contextHandle = NativeBridge.createContextWindow()
        val truncationHandle = NativeBridge.createTruncationSettings()
        try {
            val pipe = HandleRegistry.lookup(pipeHandle)!!.target as Pipe
            val content = HandleRegistry.lookup(contentHandle)!!.target as MultimodalContent
            val context = HandleRegistry.lookup(contextHandle)!!.target as ContextWindow
            val truncation = HandleRegistry.lookup(truncationHandle)!!.target as TruncationSettings

            content.text = "native token count input"
            assertEquals(
                pipe.countTokens(input = true, content = content),
                NativeBridge.pipeCountTokens(pipeHandle, input = true, contentHandle = contentHandle),
            )
            assertEquals(
                pipe.countTokens(input = false, content = content),
                NativeBridge.pipeCountTokens(pipeHandle, input = false, contentHandle = contentHandle),
            )

            val binary = BinaryContent.Bytes(byteArrayOf(0, 1, 2, 3), "image/png", "count.png")
            content.binaryContent += binary
            assertEquals(
                pipe.countBinaryTokens(content, truncation),
                NativeBridge.pipeCountBinaryTokens(pipeHandle, contentHandle, truncationHandle),
            )
            assertSame(binary, content.binaryContent.single())

            context.contextElements += "context token counting"
            assertEquals(
                pipe.countContextWindowTokens(context, truncation),
                NativeBridge.pipeCountContextWindowTokens(pipeHandle, contextHandle, truncationHandle),
            )

            assertEquals(-2, NativeBridge.pipeCountBinaryTokens(pipeHandle, contentHandle, contentHandle))
            assertEquals(-2, NativeBridge.pipeCountContextWindowTokens(pipeHandle, contentHandle, truncationHandle))
        }

        finally {
            if(!truncationHandle.isNull) NativeBridge.releaseTruncationSettings(truncationHandle)
            if(!contextHandle.isNull) NativeBridge.releaseContextWindow(contextHandle)
            if(!contentHandle.isNull) NativeBridge.releaseContent(contentHandle)
            if(!pipeHandle.isNull) NativeBridge.releasePipe(pipeHandle)
            TpipeNative.shutdown()
        }
    }
}
