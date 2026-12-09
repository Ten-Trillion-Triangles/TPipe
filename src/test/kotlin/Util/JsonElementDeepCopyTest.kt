package com.TTT.Util

import com.TTT.Pipeline.PathRequest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * Verifies that [deepCopy] preserves immutable `kotlinx.serialization.json.JsonElement`
 * values (such as [PathRequest.inputData]) instead of converting them into `LinkedHashMap`
 * or `ArrayList`.
 */
class JsonElementDeepCopyTest
{
    @Test
    fun `deepCopy preserves PathRequest inputData JsonObject and nested JsonArray`()
    {
        val payload = JsonObject(
            mapOf(
                "path" to JsonPrimitive("AGENTS.md"),
                "items" to JsonArray(listOf(JsonPrimitive("a"), JsonPrimitive("b")))
            )
        )
        val original = PathRequest(
            pathName = "fs_read_range",
            inputData = payload,
            pathSelectionRationale = "Inspect guidelines"
        )

        val copy = original.deepCopy()

        assertIs<JsonObject>(copy.inputData)
        assertEquals(payload, copy.inputData)
        assertEquals(original.pathName, copy.pathName)
    }
}
