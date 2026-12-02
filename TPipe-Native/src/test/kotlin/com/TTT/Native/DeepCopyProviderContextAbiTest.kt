package com.TTT.Native

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

class DeepCopyProviderContextAbiTest
{
    @Test
    fun `both deep-copy roots preserve Ollama DTO access and release context`()
    {
        assumeTrue(TpipeAbiFeature.PIPE, "provider DTO deep-copy requires the pipe feature group")
        assertTrue(TpipeNative.init(null))

        val source = NativeBridge.ollamaModelParseHandle(
            """{"model":"llama3","from":"source-model","destination":"source-destination"}""".toByteArray(),
        )
        var runtimeCopy = TpipeHandle.NULL
        var declaredCopy = TpipeHandle.NULL
        var clonedCopy = TpipeHandle.NULL

        fun readField(handle: Long, field: String): String
        {
            val size = intArrayOf(0)
            assertEquals(0, NativeBridge.ollamaModelGetFieldJson(handle, field.toByteArray(), null, size))
            val buffer = ByteArray(size[0])
            assertEquals(0, NativeBridge.ollamaModelGetFieldJson(handle, field.toByteArray(), buffer, size))
            return String(buffer, 0, size[0] - 1, Charsets.UTF_8).trim('"')
        }

        try {
            assertNotEquals(0L, source)
            runtimeCopy = NativeBridge.utilityDeepCopyHandle(TpipeHandle.fromRaw(source))
            declaredCopy = NativeBridge.utilityDeepCopyHandleAs(
                TpipeHandle.fromRaw(source),
                "env.Model",
            )
            clonedCopy = NativeBridge.utilityCloneHandle(TpipeHandle.fromRaw(source))

            assertFalse(runtimeCopy.isNull)
            assertFalse(declaredCopy.isNull)
            assertFalse(clonedCopy.isNull)
            assertNotEquals(source, runtimeCopy.raw)
            assertNotEquals(source, declaredCopy.raw)
            assertNotEquals(source, clonedCopy.raw)
            assertEquals("source-model", readField(runtimeCopy.raw, "from"))
            assertEquals("source-model", readField(declaredCopy.raw, "from"))
            assertEquals("source-model", readField(clonedCopy.raw, "from"))

            assertEquals(
                0,
                NativeBridge.ollamaModelSetFieldJson(
                    runtimeCopy.raw,
                    "from".toByteArray(),
                    "\"runtime-copy\"".toByteArray(),
                ),
            )
            assertEquals(
                0,
                NativeBridge.ollamaModelSetFieldJson(
                    declaredCopy.raw,
                    "destination".toByteArray(),
                    "\"declared-copy\"".toByteArray(),
                ),
            )
            assertEquals(
                0,
                NativeBridge.ollamaModelSetFieldJson(
                    clonedCopy.raw,
                    "from".toByteArray(),
                    "\"clone-copy\"".toByteArray(),
                ),
            )

            assertEquals("runtime-copy", readField(runtimeCopy.raw, "from"))
            assertEquals("declared-copy", readField(declaredCopy.raw, "destination"))
            assertEquals("clone-copy", readField(clonedCopy.raw, "from"))
            assertEquals("source-model", readField(source, "from"))
            assertEquals("source-destination", readField(source, "destination"))
        }

        finally {
            val runtimeReleaseStatus = if(!runtimeCopy.isNull && runtimeCopy.raw != source)
            {
                NativeBridge.ollamaModelRelease(runtimeCopy.raw)
            }

            else
            {
                0
            }

            val declaredReleaseStatus = if(!declaredCopy.isNull && declaredCopy.raw != source &&
                declaredCopy.raw != runtimeCopy.raw
            )
            {
                NativeBridge.ollamaModelRelease(declaredCopy.raw)
            }

            else
            {
                0
            }

            val cloneReleaseStatus = if(!clonedCopy.isNull && clonedCopy.raw != source &&
                clonedCopy.raw != runtimeCopy.raw && clonedCopy.raw != declaredCopy.raw
            )
            {
                NativeBridge.ollamaModelRelease(clonedCopy.raw)
            }

            else
            {
                0
            }

            val sourceReleaseStatus = if(source != 0L) NativeBridge.ollamaModelRelease(source) else 0
            TpipeNative.shutdown()
            assertEquals(0, runtimeReleaseStatus, "release runtime-root deep copy")
            assertEquals(0, declaredReleaseStatus, "release declared-root deep copy")
            assertEquals(0, cloneReleaseStatus, "release cloned DTO")
            assertEquals(0, sourceReleaseStatus, "release source DTO")
        }
    }
}
