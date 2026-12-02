package com.TTT.Native

import com.TTT.Pipe.BinaryContent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ContentBinaryVariantAbiTest
{
    @Test
    fun `content ABI appends every JVM BinaryContent variant without rewriting values`()
    {
        TpipeNative.init(null)
        val content = NativeBridge.createContent()
        try {
            assertEquals(
                0,
                NativeBridge.contentAddBinary(
                    content,
                    byteArrayOf(1, 2, 3),
                    "image/png",
                    "raw.png",
                ),
            )
            assertEquals(
                0,
                NativeBridge.contentAddBinaryBase64String(content, "AQID", "image/png", "encoded.png"),
            )
            assertEquals(
                0,
                NativeBridge.contentAddBinaryCloudReference(
                    content,
                    "s3://bucket/document.pdf",
                    "application/pdf",
                    null,
                ),
            )
            assertEquals(
                0,
                NativeBridge.contentAddBinaryTextDocument(
                    content,
                    "plain document",
                    "text/plain",
                    "notes.txt",
                ),
            )

            val target = HandleRegistry.lookup(content)!!.target as com.TTT.Pipe.MultimodalContent
            assertEquals(
                listOf(
                    BinaryContent.Bytes(byteArrayOf(1, 2, 3), "image/png", "raw.png"),
                    BinaryContent.Base64String("AQID", "image/png", "encoded.png"),
                    BinaryContent.CloudReference("s3://bucket/document.pdf", "application/pdf", null),
                    BinaryContent.TextDocument("plain document", "text/plain", "notes.txt"),
                ),
                target.binaryContent,
            )
            assertEquals(1, NativeBridge.contentGetBinaryVariant(content, 1))
            assertEquals(2, NativeBridge.contentGetBinaryVariant(content, 2))
            assertEquals(3, NativeBridge.contentGetBinaryVariant(content, 3))

            val invalid = TpipeHandle.fromRaw(0xdeadbeefL)
            assertEquals(
                -2,
                NativeBridge.contentAddBinaryCloudReference(invalid, "s3://bucket/invalid", "application/pdf", null),
            )
        }

        finally {
            if(!content.isNull) assertEquals(0, NativeBridge.releaseContent(content))
            TpipeNative.shutdown()
        }
    }
}
