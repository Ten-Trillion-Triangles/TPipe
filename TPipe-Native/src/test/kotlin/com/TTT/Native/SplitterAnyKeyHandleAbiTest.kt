package com.TTT.Native

import kotlin.reflect.full.memberFunctions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Covers the JVM Splitter's Any-key contract through retained TPipe ABI object handles. */
class SplitterAnyKeyHandleAbiTest
{
    private fun invokeBridge(name: String, vararg args: Any): Any?
    {
        val function = NativeBridge::class.memberFunctions.firstOrNull { it.name == name }
        assertNotNull(function, "Missing NativeBridge entrypoint $name")
        return function.call(NativeBridge, *args)
    }

    private fun readNativeString(reader: (ByteArray?, IntArray) -> Int): String
    {
        val size = intArrayOf(0)
        assertEquals(0, reader(null, size))
        val buffer = ByteArray(size[0])
        assertEquals(0, reader(buffer, size))
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    @Test
    fun `one retained object key is shared by content pipeline and removal`()
    {
        val initializedHere = !TpipeNative.isInitialized() && TpipeNative.init(null)
        assertTrue(initializedHere || TpipeNative.isInitialized())
        val splitter = NativeBridge.createSplitter()
        val key = NativeBridge.createContent()
        val content = NativeBridge.createContent()
        val pipeline = NativeBridge.createPipeline()
        try {
            assertTrue(splitter.raw != 0L)
            assertTrue(key.raw != 0L)
            assertTrue(content.raw != 0L)
            assertTrue(pipeline.raw != 0L)
            assertEquals(0, NativeBridge.contentSetText(key, "opaque-key"))
            assertEquals(0, NativeBridge.contentSetText(content, "payload"))

            assertEquals(0, invokeBridge("splitterAddContentKeyHandle", splitter, key, content))
            assertEquals(0, invokeBridge("splitterAddPipelineKeyHandle", splitter, key, pipeline))
            assertEquals(1, splitterGetActivatorKeyCount(splitter))

            val keysJson = readNativeString { buffer, size ->
                splitterGetActivatorKeysJson(splitter, buffer, size)
            }

            assertTrue(keysJson.contains("opaque-key"), keysJson)

            assertEquals(0, NativeBridge.splitterRemoveKeyHandle(splitter, key))
            assertEquals(0, splitterGetActivatorKeyCount(splitter))
        }

        finally {
            if(pipeline.raw != 0L) assertEquals(0, NativeBridge.releasePipeline(pipeline))
            if(content.raw != 0L) assertEquals(0, NativeBridge.releaseContent(content))
            if(key.raw != 0L) assertEquals(0, NativeBridge.releaseContent(key))
            if(splitter.raw != 0L) assertEquals(0, NativeBridge.releaseSplitter(splitter))
            if(initializedHere) assertTrue(TpipeNative.shutdown())
        }
    }
}
