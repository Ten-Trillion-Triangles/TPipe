package com.TTT.Native

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Guards the MCP request JSON bridge against losing the declared element types of its public collections. */
class McpRequestTypedCollectionAbiTest
{
    private fun readNativeString(reader: (ByteArray?, IntArray) -> Int): String
    {
        val size = intArrayOf(0)
        assertEquals(0, reader(null, size))
        val buffer = ByteArray(size[0])
        assertEquals(0, reader(buffer, size))
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    private fun withRequest(block: (TpipeHandle) -> Unit)
    {
        val initializedHere = !TpipeNative.isInitialized() && TpipeNative.init(null)
        assertTrue(initializedHere || TpipeNative.isInitialized())
        val handle = NativeBridge.createMcpRequest()
        try {
            assertTrue(handle.raw != 0L)
            block(handle)
        }

        finally {
            if(handle.raw != 0L) assertEquals(0, NativeBridge.releaseMcpRequest(handle))
            if(initializedHere) assertTrue(TpipeNative.shutdown())
        }
    }

    private fun assertJsonRoundTrip(
        handle: TpipeHandle,
        input: String,
        setter: (TpipeHandle, ByteArray) -> Int,
        getter: (TpipeHandle, ByteArray?, IntArray) -> Int,
        validate: (kotlinx.serialization.json.JsonObject) -> Unit,
    )
    {
        assertEquals(0, setter(handle, input.toByteArray()))
        val firstGetterJson = readNativeString { buffer, size -> getter(handle, buffer, size) }
        val first = Json.parseToJsonElement(firstGetterJson)
        validate(first.jsonArray.single().jsonObject)

        assertEquals(0, setter(handle, firstGetterJson.toByteArray()))
        val second = Json.parseToJsonElement(readNativeString { buffer, size -> getter(handle, buffer, size) })
        assertEquals(first, second)
    }

    @Test
    fun `tools preserve typed nested schema annotations and escaped text`() = withRequest { handle ->
        assertJsonRoundTrip(
            handle,
            """[{"name":"lookup","description":"tool\nline","inputSchema":{"type":"object","properties":{"query":{"type":"string"}}},"outputSchema":{"type":"object"},"icons":[{"src":"data:image/png;base64,AA==","type":"image/png"}],"annotations":{"audience":["assistant"],"priority":0.7}}]""",
            NativeBridge::mcpRequestSetToolsJson,
            NativeBridge::mcpRequestGetToolsJson,
        ) { tool ->
            assertEquals("lookup", tool.getValue("name").jsonPrimitive.content)
            assertEquals("tool\nline", tool.getValue("description").jsonPrimitive.content)
            assertEquals("string", tool.getValue("inputSchema").jsonObject.getValue("properties")
                .jsonObject.getValue("query").jsonObject.getValue("type").jsonPrimitive.content)
            assertEquals("assistant", tool.getValue("annotations").jsonObject.getValue("audience")
                .jsonArray.single().jsonPrimitive.content)
        }
    }

    @Test
    fun `resources preserve typed fields and annotations`() = withRequest { handle ->
        assertJsonRoundTrip(
            handle,
            """[{"uri":"file:///tmp/report","name":"report","description":"resource\nline","mimeType":"text/plain","annotations":{"audience":["user"],"priority":0.2}}]""",
            NativeBridge::mcpRequestSetResourcesJson,
            NativeBridge::mcpRequestGetResourcesJson,
        ) { resource ->
            assertEquals("file:///tmp/report", resource.getValue("uri").jsonPrimitive.content)
            assertEquals("resource\nline", resource.getValue("description").jsonPrimitive.content)
            assertEquals("user", resource.getValue("annotations").jsonObject.getValue("audience")
                .jsonArray.single().jsonPrimitive.content)
        }
    }

    @Test
    fun `resource templates preserve their typed URI template`() = withRequest { handle ->
        assertJsonRoundTrip(
            handle,
            """[{"uriTemplate":"file:///reports/{name}","name":"report-template","description":"template"}]""",
            NativeBridge::mcpRequestSetResourceTemplatesJson,
            NativeBridge::mcpRequestGetResourceTemplatesJson,
        ) { template ->
            assertEquals("file:///reports/{name}", template.getValue("uriTemplate").jsonPrimitive.content)
            assertEquals("report-template", template.getValue("name").jsonPrimitive.content)
        }
    }

    @Test
    fun `prompts preserve typed arguments required flags and annotations`() = withRequest { handle ->
        assertJsonRoundTrip(
            handle,
            """[{"name":"summarize","description":"prompt","arguments":[{"name":"topic","description":"subject","required":true}],"annotations":{"audience":["assistant"],"priority":0.8}}]""",
            NativeBridge::mcpRequestSetPromptsJson,
            NativeBridge::mcpRequestGetPromptsJson,
        ) { prompt ->
            assertEquals("summarize", prompt.getValue("name").jsonPrimitive.content)
            val argument = prompt.getValue("arguments").jsonArray.single().jsonObject
            assertEquals("topic", argument.getValue("name").jsonPrimitive.content)
            assertEquals("true", argument.getValue("required").jsonPrimitive.content)
            assertEquals("assistant", prompt.getValue("annotations").jsonObject.getValue("audience")
                .jsonArray.single().jsonPrimitive.content)
        }
    }
}
