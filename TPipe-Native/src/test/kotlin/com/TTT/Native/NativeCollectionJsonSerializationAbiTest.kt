package com.TTT.Native

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Guards JSON list bridges against erased/star-projected collection serializers. */
class NativeCollectionJsonSerializationAbiTest
{
    private fun readNativeString(reader: (ByteArray?, IntArray) -> Int): String
    {
        val size = intArrayOf(0)
        assertEquals(0, reader(null, size))
        val buffer = ByteArray(size[0])
        assertEquals(0, reader(buffer, size))
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    private fun withAbi(block: () -> Unit)
    {
        val initializedHere = !TpipeNative.isInitialized() && TpipeNative.init(null)
        assertTrue(initializedHere || TpipeNative.isInitialized())
        try {
            block()
        }

        finally {
            if(initializedHere) assertTrue(TpipeNative.shutdown())
        }
    }

    @Test
    fun `path description list getter returns typed descriptor JSON after ABI round trip`() = withAbi {
        val handle = NativeBridge.pathDescriptionListCreate()
        assertTrue(handle.raw != 0L)
        try {
            val input = """[{"name":"planner\nprimary","description":"line one\nline two","inputSchema":"{}","pcpSchema":null,"hasInternalAgent":false,"hasExecutionFunction":true,"isRunsInBackground":false}]"""
            assertEquals(0, NativeBridge.pathDescriptionListSetPathsJson(handle, input.toByteArray()))

            val output = Json.parseToJsonElement(readNativeString { buffer, size ->
                NativeBridge.pathDescriptionListGetPathsJson(handle, buffer, size)
            }).jsonArray
            val descriptor = output.single().jsonObject
            assertEquals("planner\nprimary", descriptor.getValue("name").jsonPrimitive.content)
            assertEquals("line one\nline two", descriptor.getValue("description").jsonPrimitive.content)

            assertEquals(0, NativeBridge.pathDescriptionListSetPathsJson(handle, Json.encodeToString(output).toByteArray()))
            val roundTripped = Json.parseToJsonElement(readNativeString { buffer, size ->
                NativeBridge.pathDescriptionListGetPathsJson(handle, buffer, size)
            }).jsonArray.single().jsonObject
            assertEquals("planner\nprimary", roundTripped.getValue("name").jsonPrimitive.content)
        }

        finally {
            assertEquals(0, NativeBridge.pathDescriptionListRelease(handle))
        }
    }

    @Test
    fun `failure analysis string-list getters return valid escaped JSON`() = withAbi {
        val handle = NativeBridge.failureAnalysisCreate()
        assertTrue(handle.raw != 0L)
        try {
            val fixes = """["first\nfix","quoted \"fix\""]"""
            val path = """["pipeline\nentry","terminal"]"""
            assertEquals(0, NativeBridge.failureAnalysisSetSuggestedFixesJson(handle, fixes.toByteArray()))
            assertEquals(0, NativeBridge.failureAnalysisSetExecutionPathJson(handle, path.toByteArray()))

            val actualFixes = Json.parseToJsonElement(readNativeString { buffer, size ->
                NativeBridge.failureAnalysisGetSuggestedFixesJson(handle, buffer, size)
            }).jsonArray.map { it.jsonPrimitive.content }
            val actualPath = Json.parseToJsonElement(readNativeString { buffer, size ->
                NativeBridge.failureAnalysisGetExecutionPathJson(handle, buffer, size)
            }).jsonArray.map { it.jsonPrimitive.content }
            assertEquals(listOf("first\nfix", "quoted \"fix\""), actualFixes)
            assertEquals(listOf("pipeline\nentry", "terminal"), actualPath)
        }

        finally {
            assertEquals(0, NativeBridge.failureAnalysisRelease(handle))
        }
    }

    @Test
    fun `interrupt snapshot turn history getter preserves non-empty typed entries and escapes content`() = withAbi {
        val handle = NativeBridge.pumpStationInterruptSnapshotCreate()
        assertTrue(handle.raw != 0L)
        try {
            assertEquals(0, NativeBridge.psisSetTurnHistoryCopyJson(handle, "[]".toByteArray()))
            assertEquals(
                "[]",
                readNativeString { buffer, size -> NativeBridge.psisGetTurnHistoryCopyJson(handle, buffer, size) },
            )

            val input = """[{"role":"user","content":{"text":"snapshot line\ncontinued \"quoted\""}}]"""
            assertEquals(0, NativeBridge.psisSetTurnHistoryCopyJson(handle, input.toByteArray()))
            val getterJson = readNativeString { buffer, size ->
                NativeBridge.psisGetTurnHistoryCopyJson(handle, buffer, size)
            }

            val output = Json.parseToJsonElement(getterJson).jsonArray.single().jsonObject
            assertEquals("user", output.getValue("role").jsonPrimitive.content)
            assertEquals(
                "snapshot line\ncontinued \"quoted\"",
                output.getValue("content").jsonObject.getValue("text").jsonPrimitive.content,
            )

            assertEquals(0, NativeBridge.psisSetTurnHistoryCopyJson(handle, getterJson.toByteArray()))
            val roundTripped = Json.parseToJsonElement(readNativeString { buffer, size ->
                NativeBridge.psisGetTurnHistoryCopyJson(handle, buffer, size)
            }).jsonArray.single().jsonObject
            assertEquals("user", roundTripped.getValue("role").jsonPrimitive.content)
            assertEquals(
                "snapshot line\ncontinued \"quoted\"",
                roundTripped.getValue("content").jsonObject.getValue("text").jsonPrimitive.content,
            )
        }

        finally {
            assertEquals(0, NativeBridge.pumpStationInterruptSnapshotRelease(handle))
        }
    }
}
