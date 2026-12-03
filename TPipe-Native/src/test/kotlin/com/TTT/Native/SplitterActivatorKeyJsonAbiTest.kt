package com.TTT.Native

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Ensures the Splitter key inspection API emits valid JSON for populated Any-key maps. */
class SplitterActivatorKeyJsonAbiTest
{
    private fun readNativeString(reader: (ByteArray?, IntArray) -> Int): String
    {
        val size = intArrayOf(0)
        assertEquals(0, reader(null, size))
        val buffer = ByteArray(size[0])
        assertEquals(0, reader(buffer, size))
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    @Test
    fun `non-empty string activator keys are returned as valid JSON`()
    {
        assertTrue(TpipeAbiFeature.SPLITTER)
        val initializedHere = !TpipeNative.isInitialized() && TpipeNative.init(null)
        assertTrue(initializedHere || TpipeNative.isInitialized())
        val splitter = NativeBridge.createSplitter()
        val content = NativeBridge.createContent()
        try {
            assertTrue(splitter.raw != 0L)
            assertTrue(content.raw != 0L)
            assertEquals(0, NativeBridge.contentSetText(content, "splitter input"))
            assertEquals(0, NativeBridge.splitterAddContent(splitter, "alpha", content))

            val keysJson = readNativeString { buffer, size ->
                splitterGetActivatorKeysJson(splitter, buffer, size)
            }

            assertEquals("alpha", Json.parseToJsonElement(keysJson).jsonArray.single().jsonPrimitive.content)

            assertEquals(
                0,
                NativeBridge.splitterSetKillSwitchJson(
                    splitter,
                    "{\"inputTokenLimit\":7,\"outputTokenLimit\":11}".toByteArray(),
                ),
            )
            val killSwitchJson = readNativeString { buffer, size ->
                NativeBridge.splitterGetKillSwitchJson(splitter, buffer, size)
            }

            val killSwitchObject = Json.parseToJsonElement(killSwitchJson).jsonObject
            assertEquals("7", killSwitchObject.getValue("inputTokenLimit").jsonPrimitive.content)
            assertEquals("11", killSwitchObject.getValue("outputTokenLimit").jsonPrimitive.content)
            assertEquals(0, NativeBridge.splitterClearKillSwitch(splitter))
            assertEquals("null", readNativeString { buffer, size ->
                NativeBridge.splitterGetKillSwitchJson(splitter, buffer, size)
            })
        }

        finally {
            if(content.raw != 0L) assertEquals(0, NativeBridge.releaseContent(content))
            if(splitter.raw != 0L) assertEquals(0, NativeBridge.releaseSplitter(splitter))
            if(initializedHere) assertTrue(TpipeNative.shutdown())
        }
    }
}
