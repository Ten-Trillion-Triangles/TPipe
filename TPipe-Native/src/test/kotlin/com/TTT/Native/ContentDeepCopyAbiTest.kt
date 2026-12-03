package com.TTT.Native

import com.TTT.Pipe.BinaryContent
import com.TTT.Pipe.MultimodalContent
import com.TTT.Util.deepCopy
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

class ContentDeepCopyAbiTest
{
    @Test
    fun `content handle deep copy matches JVM nested mutable and binary state behavior`()
    {
        assumeTrue(
            TpipeAbiFeature.PIPE && TpipeAbiFeature.CONTENT,
            "content deep-copy parity requires pipe and content feature groups",
        )
        assertTrue(TpipeNative.init(null))

        val sourceHandle = NativeBridge.createContent()
        var abiCopyHandle = TpipeHandle.NULL
        try {
            val source = HandleRegistry.lookup(sourceHandle)!!.target as MultimodalContent
            val sourceItems = mutableListOf("before-copy")
            val sourceNested = linkedMapOf("items" to sourceItems)
            val sourceBytes = byteArrayOf(1, 2, 3)
            source.text = "before-copy"
            source.binaryContent += BinaryContent.Bytes(sourceBytes, "application/octet-stream")
            source.metadata["nested"] = sourceNested

            val jvmCopy = source.deepCopy()
            abiCopyHandle = NativeBridge.utilityDeepCopyHandle(sourceHandle)

            assertFalse(abiCopyHandle.isNull)
            assertTrue(abiCopyHandle.raw != sourceHandle.raw)
            val abiCopy = HandleRegistry.lookup(abiCopyHandle)!!.target as MultimodalContent
            val jvmItems = ((jvmCopy.metadata["nested"] as Map<*, *>)["items"] as List<*>)
            val abiNested = abiCopy.metadata["nested"] as MutableMap<*, *>
            val abiItems = abiNested["items"] as MutableList<String>
            val jvmBytes = (jvmCopy.binaryContent.single() as BinaryContent.Bytes).data
            val abiBytes = (abiCopy.binaryContent.single() as BinaryContent.Bytes).data

            assertEquals(jvmCopy.text, abiCopy.text)
            assertEquals(jvmCopy.metadata, abiCopy.metadata)
            assertNotSame(source.metadata, abiCopy.metadata)
            assertNotSame(sourceNested, abiNested)
            assertNotSame(sourceItems, abiItems)
            assertEquals(listOf("before-copy"), jvmItems)
            assertEquals(listOf("before-copy"), abiItems)
            // deepCopyInternal returns primitive arrays as-is; preserve that existing JVM behavior on the ABI path.
            assertSame(sourceBytes, jvmBytes)
            assertSame(sourceBytes, abiBytes)
            sourceBytes[0] = 9
            assertEquals(listOf<Byte>(9, 2, 3), jvmBytes.toList())
            assertEquals(listOf<Byte>(9, 2, 3), abiBytes.toList())

            sourceItems += "source-only"
            assertEquals(listOf("before-copy"), jvmItems)
            assertEquals(listOf("before-copy"), abiItems)

            abiItems += "abi-copy-only"
            assertEquals(listOf("before-copy", "source-only"), sourceItems)
            assertEquals(listOf("before-copy"), jvmItems)

            source.text = "source-after-copy"
            assertEquals("before-copy", abiCopy.text)
            abiCopy.text = "copy-after-source"
            assertEquals("source-after-copy", source.text)
        }

        finally {
            if(!abiCopyHandle.isNull && abiCopyHandle.raw != sourceHandle.raw)
            {
                NativeBridge.releaseContent(abiCopyHandle)
            }

            if(!sourceHandle.isNull) NativeBridge.releaseContent(sourceHandle)
            TpipeNative.shutdown()
        }
    }
}
