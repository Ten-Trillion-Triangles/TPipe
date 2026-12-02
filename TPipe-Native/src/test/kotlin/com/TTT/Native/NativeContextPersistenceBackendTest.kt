package com.TTT.Native

import com.TTT.Context.ContextWindow
import com.TTT.Context.ContextResourceKind
import com.TTT.Context.ContextResourceMetadata
import com.TTT.Context.LockRequest
import com.TTT.Context.LoreBook
import com.TTT.Context.LoreBookQueryResult
import com.TTT.Context.Persistence.ContextLockBackend
import com.TTT.Context.Persistence.ContextQueryBackend
import com.TTT.Context.Persistence.ContextResourceMetadataBackend
import com.TTT.Context.TodoList
import com.TTT.Context.TodoListTask
import com.TTT.Context.TodoTaskArray
import com.TTT.Util.serialize
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class NativeContextPersistenceBackendTest
{
    @Test
    fun `all provider-neutral operations cross the callback with exact values`() = runBlocking {
        val contextWindow = ContextWindow().apply {
            contextElements += "persisted C page"
            version = 17L
        }

        val todoList = TodoList(
            tasks = TodoTaskArray(mutableListOf(TodoListTask(4, "C-backed task", isComplete = true))),
            version = 9L,
        )
        val requests = mutableListOf<JsonObject>()
        val backend = NativeContextPersistenceBackend("c-host", 91L) { token, request ->
            assertEquals(91L, token)
            val parsed = Json.parseToJsonElement(request).jsonObject
            requests += parsed
            val result = when(parsed.getValue("operation").let { (it as JsonPrimitive).content }) {
                "getContextWindow" -> Json.parseToJsonElement(serialize(contextWindow))
                "putContextWindow", "putTodoList" -> JsonNull
                "deleteContextWindow" -> JsonPrimitive(true)
                "listContextWindowKeys" -> JsonArray(listOf(JsonPrimitive("window/key")))
                "getTodoList" -> Json.parseToJsonElement(serialize(todoList))
                "deleteTodoList" -> JsonPrimitive(false)
                "listTodoListKeys" -> JsonArray(listOf(JsonPrimitive("todo/key")))
                else -> error("Unexpected operation: $parsed")
            }

            buildJsonObject {
                put("ok", true)
                put("result", result)
            }.toString()
        }

        assertEquals("c-host", backend.id)
        assertEquals(contextWindow.contextElements, backend.getContextWindow("window/\"one\"")?.contextElements)
        backend.putContextWindow("window/\"one\"", contextWindow)
        assertEquals(true, backend.deleteContextWindow("window/\"one\""))
        assertEquals(listOf("window/key"), backend.listContextWindowKeys())
        assertEquals(todoList, backend.getTodoList("todo/one"))
        backend.putTodoList("todo/one", todoList)
        assertEquals(false, backend.deleteTodoList("todo/one"))
        assertEquals(listOf("todo/key"), backend.listTodoListKeys())

        assertEquals(
            listOf(
                "getContextWindow", "putContextWindow", "deleteContextWindow", "listContextWindowKeys",
                "getTodoList", "putTodoList", "deleteTodoList", "listTodoListKeys",
            ),
            requests.map { (it.getValue("operation") as JsonPrimitive).content },
        )
        assertEquals("window/\"one\"", (requests[0].getValue("key") as JsonPrimitive).content)
        assertEquals(
            contextWindow.contextElements,
            com.TTT.Util.deserialize<ContextWindow>(requests[1].getValue("value").toString(), useRepair = false)
                ?.contextElements,
        )
        assertEquals(
            todoList,
            com.TTT.Util.deserialize<TodoList>(requests[5].getValue("value").toString(), useRepair = false),
        )
    }

    @Test
    fun `missing values deletes and empty key lists remain distinct`() = runBlocking {
        val backend = NativeContextPersistenceBackend("c-host", 92L) { _, request ->
            val operation = (Json.parseToJsonElement(request).jsonObject.getValue("operation") as JsonPrimitive).content
            val result = when(operation)
            {
                "getContextWindow", "getTodoList" -> JsonNull
                "deleteContextWindow", "deleteTodoList" -> JsonPrimitive(false)
                "listContextWindowKeys", "listTodoListKeys" -> JsonArray(emptyList())
                else -> JsonNull
            }

            buildJsonObject {
                put("ok", true)
                put("result", result)
            }.toString()
        }

        assertEquals(null, backend.getContextWindow("missing"))
        assertEquals(null, backend.getTodoList("missing"))
        assertEquals(false, backend.deleteContextWindow("missing"))
        assertEquals(false, backend.deleteTodoList("missing"))
        assertEquals(emptyList<String>(), backend.listContextWindowKeys())
        assertEquals(emptyList<String>(), backend.listTodoListKeys())
    }

    @Test
    fun `optional metadata query and lock capabilities retain their exact contracts`() = runBlocking {
        val metadata = ContextResourceMetadata(
            resourceKind = ContextResourceKind.TODO_LIST,
            resourceId = "resource-17",
            boundaryId = "workspace-3",
        )
        val lockRequest = LockRequest("Lore-Key", "page-a,page-b", isPageKey = false, lockState = false)
        val queryResult = LoreBookQueryResult(LoreBook().apply {
            key = "Lore-Key"
            value = "lore value"
            weight = 17
        }, extraction = "matched text")
        val requests = mutableListOf<JsonObject>()
        val backend = createNativeContextPersistenceBackend(
            "c-host",
            93L,
            NativeContextPersistenceCapabilities.ALL,
        ) { _, request ->
            val parsed = Json.parseToJsonElement(request).jsonObject
            requests += parsed
            val operation = (parsed.getValue("operation") as JsonPrimitive).content
            val result = when(operation)
            {
                "getResourceMetadata" -> Json.parseToJsonElement(serialize(metadata))
                "putResourceMetadata", "addLock" -> JsonNull
                "deleteResourceMetadata", "removeLock" -> JsonPrimitive(true)
                "resourceExists" -> JsonPrimitive(false)
                "getLockKeys" -> JsonArray(listOf(JsonPrimitive("lore-key"), JsonPrimitive("page-a")))
                "isKeyLocked" -> JsonPrimitive(true)
                "isPageLocked" -> JsonPrimitive(false)
                "updateLockState" -> JsonPrimitive(false)
                "queryLorebook" -> Json.parseToJsonElement(serialize(listOf(queryResult)))
                "simulateLorebookTrigger" -> JsonArray(listOf(JsonPrimitive("Lore-Key")))
                else -> error("Unexpected operation: $parsed")
            }

            buildJsonObject {
                put("ok", true)
                put("result", result)
            }.toString()
        }

        val metadataBackend = backend as ContextResourceMetadataBackend
        val lockBackend = backend as ContextLockBackend
        val queryBackend = backend as ContextQueryBackend

        assertEquals(metadata, metadataBackend.getResourceMetadata(ContextResourceKind.TODO_LIST, "todo/key"))
        metadataBackend.putResourceMetadata(ContextResourceKind.TODO_LIST, "todo/key", metadata)
        assertEquals(true, metadataBackend.deleteResourceMetadata(ContextResourceKind.TODO_LIST, "todo/key"))
        assertEquals(false, metadataBackend.resourceExists(ContextResourceKind.TODO_LIST, "todo/key"))
        assertEquals(setOf("lore-key", "page-a"), lockBackend.getLockKeys())
        assertEquals(true, lockBackend.isKeyLocked("Lore-Key"))
        assertEquals(false, lockBackend.isPageLocked("page-a"))
        lockBackend.addLock(lockRequest)
        assertEquals(true, lockBackend.removeLock("Lore-Key"))
        assertEquals(false, lockBackend.updateLockState("Lore-Key", true))
        assertEquals(listOf(queryResult), queryBackend.queryLorebook(
            key = "page/key",
            query = "matched",
            minWeight = 9,
            requiredKeys = listOf("must"),
            aliasKeys = listOf("aka"),
            extractRegex = "m.*",
        ))
        assertEquals(listOf("Lore-Key"), queryBackend.simulateLorebookTrigger("page/key", "text"))

        assertEquals(
            listOf(
                "getResourceMetadata", "putResourceMetadata", "deleteResourceMetadata", "resourceExists",
                "getLockKeys", "isKeyLocked", "isPageLocked", "addLock", "removeLock", "updateLockState",
                "queryLorebook", "simulateLorebookTrigger",
            ),
            requests.map { (it.getValue("operation") as JsonPrimitive).content },
        )
        assertEquals("TODO_LIST", (requests[0].getValue("kind") as JsonPrimitive).content)
        assertEquals(lockRequest, com.TTT.Util.deserialize<LockRequest>(requests[7].getValue("request").toString(), false))
        assertEquals("9", requests[10].getValue("minWeight").toString())
        assertEquals(listOf("must"), com.TTT.Util.deserialize<List<String>>(requests[10].getValue("requiredKeys").toString(), false))
        assertEquals(listOf("aka"), com.TTT.Util.deserialize<List<String>>(requests[10].getValue("aliasKeys").toString(), false))
    }

    @Test
    fun `optional metadata existence preserves unknown separately from absence`() = runBlocking {
        var existsResponse: JsonElement = JsonNull
        val backend = createNativeContextPersistenceBackend(
            "c-host",
            94L,
            NativeContextPersistenceCapabilities.RESOURCE_METADATA,
        ) { _, request ->
            assertEquals("resourceExists", (Json.parseToJsonElement(request).jsonObject.getValue("operation") as JsonPrimitive).content)
            buildJsonObject {
                put("ok", true)
                put("result", existsResponse)
            }.toString()
        }

        val metadataBackend = backend as ContextResourceMetadataBackend

        assertEquals(null, metadataBackend.resourceExists(ContextResourceKind.CONTEXT_WINDOW, "page/key"))
        existsResponse = JsonPrimitive(false)
        assertEquals(false, metadataBackend.resourceExists(ContextResourceKind.CONTEXT_WINDOW, "page/key"))
        existsResponse = JsonPrimitive(true)
        assertEquals(true, metadataBackend.resourceExists(ContextResourceKind.CONTEXT_WINDOW, "page/key"))
    }

    @Test
    fun `callback absence malformed results and backend errors throw`()
    {
        val callbacks = listOf<(Long, String) -> String?>(
            { _, _ -> null },
            { _, _ -> "not-json" },
            { _, _ -> "{\"ok\":false,\"error\":\"storage unavailable\"}" },
            { _, _ -> "{\"ok\":true}" },
        )

        callbacks.forEachIndexed { index, callback ->
            val backend = NativeContextPersistenceBackend("c-host", index + 1L, callback)
            assertThrows(IllegalStateException::class.java) {
                runBlocking { backend.getContextWindow("key") }
            }
        }

        val invalidDelete = NativeContextPersistenceBackend("c-host", 99L) { _, _ ->
            "{\"ok\":true,\"result\":null}"
        }

        assertThrows(IllegalStateException::class.java) {
            runBlocking { invalidDelete.deleteTodoList("key") }
        }
    }
}
