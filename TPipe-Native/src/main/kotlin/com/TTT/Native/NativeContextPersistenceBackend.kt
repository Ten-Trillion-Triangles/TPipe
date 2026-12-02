package com.TTT.Native

import com.TTT.Context.ContextResourceKind
import com.TTT.Context.ContextResourceMetadata
import com.TTT.Context.ContextWindow
import com.TTT.Context.LockRequest
import com.TTT.Context.LoreBookQueryResult
import com.TTT.Context.Persistence.ContextLockBackend
import com.TTT.Context.Persistence.ContextPersistenceBackend
import com.TTT.Context.Persistence.ContextQueryBackend
import com.TTT.Context.Persistence.ContextResourceMetadataBackend
import com.TTT.Context.TodoList
import com.TTT.Util.deserialize
import com.TTT.Util.serialize
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** Optional persistence capabilities a native host can explicitly enable. */
internal object NativeContextPersistenceCapabilities
{
    const val RESOURCE_METADATA: Int = 1
    const val QUERY: Int = 2
    const val LOCK: Int = 4
    const val ALL: Int = RESOURCE_METADATA or QUERY or LOCK
}

/** Marker used to remove only an ABI-installed backend during native shutdown. */
internal interface NativeContextPersistenceBackendBinding
{
    val callbackToken: Long
}

/**
 * Base adapter for the provider-neutral memory contract. Optional capabilities
 * are exposed only when the C host opts in, preserving the registry's JVM
 * `is-a` capability checks for base-only backends.
 */
internal open class NativeContextPersistenceBackend internal constructor(
    protected val protocol: NativePersistenceCallbackProtocol,
) : ContextPersistenceBackend, NativeContextPersistenceBackendBinding
{
    internal constructor(
        id: String,
        callbackToken: Long,
        dispatch: (Long, String) -> String? = { token, request ->
            NativeCallbackDispatcher.fireStringString(token, request)
        },
    ) : this(NativePersistenceCallbackProtocol(id, callbackToken, dispatch))

    override val id: String get() = protocol.id
    override val callbackToken: Long get() = protocol.callbackToken

    override suspend fun getContextWindow(key: String): ContextWindow? = protocol.getContextWindow(key)
    override suspend fun putContextWindow(key: String, window: ContextWindow) = protocol.putContextWindow(key, window)
    override suspend fun deleteContextWindow(key: String): Boolean = protocol.deleteContextWindow(key)
    override suspend fun listContextWindowKeys(): List<String> = protocol.listContextWindowKeys()
    override suspend fun getTodoList(key: String): TodoList? = protocol.getTodoList(key)
    override suspend fun putTodoList(key: String, todoList: TodoList) = protocol.putTodoList(key, todoList)
    override suspend fun deleteTodoList(key: String): Boolean = protocol.deleteTodoList(key)
    override suspend fun listTodoListKeys(): List<String> = protocol.listTodoListKeys()
}

/** Construct a backend exposing exactly the optional capabilities selected by the C host. */
internal fun createNativeContextPersistenceBackend(
    id: String,
    callbackToken: Long,
    capabilities: Int,
    dispatch: (Long, String) -> String? = { token, request ->
        NativeCallbackDispatcher.fireStringString(token, request)
    },
): ContextPersistenceBackend
{
    require(capabilities and NativeContextPersistenceCapabilities.ALL.inv() == 0) {
        "Unknown native persistence backend capability bits: $capabilities"
    }

    val protocol = NativePersistenceCallbackProtocol(id, callbackToken, dispatch)
    return when(capabilities)
    {
        0 -> NativeContextPersistenceBackend(protocol)
        NativeContextPersistenceCapabilities.RESOURCE_METADATA -> NativePersistenceMetadataBackend(protocol)
        NativeContextPersistenceCapabilities.QUERY -> NativePersistenceQueryBackend(protocol)
        NativeContextPersistenceCapabilities.LOCK -> NativePersistenceLockBackend(protocol)
        NativeContextPersistenceCapabilities.RESOURCE_METADATA or NativeContextPersistenceCapabilities.QUERY ->
            NativePersistenceMetadataQueryBackend(protocol)
        NativeContextPersistenceCapabilities.RESOURCE_METADATA or NativeContextPersistenceCapabilities.LOCK ->
            NativePersistenceMetadataLockBackend(protocol)
        NativeContextPersistenceCapabilities.QUERY or NativeContextPersistenceCapabilities.LOCK ->
            NativePersistenceQueryLockBackend(protocol)
        NativeContextPersistenceCapabilities.ALL -> NativePersistenceAllCapabilitiesBackend(protocol)
        else -> error("Unsupported native persistence backend capability combination: $capabilities")
    }
}

private class NativePersistenceMetadataBackend(protocol: NativePersistenceCallbackProtocol) :
    NativeContextPersistenceBackend(protocol), ContextResourceMetadataBackend by protocol

private class NativePersistenceQueryBackend(protocol: NativePersistenceCallbackProtocol) :
    NativeContextPersistenceBackend(protocol), ContextQueryBackend by protocol

private class NativePersistenceLockBackend(protocol: NativePersistenceCallbackProtocol) :
    NativeContextPersistenceBackend(protocol), ContextLockBackend by protocol

private class NativePersistenceMetadataQueryBackend(protocol: NativePersistenceCallbackProtocol) :
    NativeContextPersistenceBackend(protocol),
    ContextResourceMetadataBackend by protocol,
    ContextQueryBackend by protocol

private class NativePersistenceMetadataLockBackend(protocol: NativePersistenceCallbackProtocol) :
    NativeContextPersistenceBackend(protocol),
    ContextResourceMetadataBackend by protocol,
    ContextLockBackend by protocol

private class NativePersistenceQueryLockBackend(protocol: NativePersistenceCallbackProtocol) :
    NativeContextPersistenceBackend(protocol),
    ContextQueryBackend by protocol,
    ContextLockBackend by protocol

private class NativePersistenceAllCapabilitiesBackend(protocol: NativePersistenceCallbackProtocol) :
    NativeContextPersistenceBackend(protocol),
    ContextResourceMetadataBackend by protocol,
    ContextQueryBackend by protocol,
    ContextLockBackend by protocol

/** Implements each optional method behind the same strict host callback protocol. */
internal class NativePersistenceCallbackProtocol(
    override val id: String,
    val callbackToken: Long,
    private val dispatch: (Long, String) -> String?,
) : ContextPersistenceBackend, ContextResourceMetadataBackend, ContextQueryBackend, ContextLockBackend
{
    override suspend fun getContextWindow(key: String): ContextWindow? =
        decodeNullable("getContextWindow", invoke("getContextWindow", key))

    override suspend fun putContextWindow(key: String, window: ContextWindow)
    {
        requireVoidResult("putContextWindow", invoke("putContextWindow", key, encode(window)))
    }

    override suspend fun deleteContextWindow(key: String): Boolean =
        decodeBoolean("deleteContextWindow", invoke("deleteContextWindow", key))

    override suspend fun listContextWindowKeys(): List<String> =
        decodeStringList("listContextWindowKeys", invoke("listContextWindowKeys"))

    override suspend fun getTodoList(key: String): TodoList? =
        decodeNullable("getTodoList", invoke("getTodoList", key))

    override suspend fun putTodoList(key: String, todoList: TodoList)
    {
        requireVoidResult("putTodoList", invoke("putTodoList", key, encode(todoList)))
    }

    override suspend fun deleteTodoList(key: String): Boolean =
        decodeBoolean("deleteTodoList", invoke("deleteTodoList", key))

    override suspend fun listTodoListKeys(): List<String> =
        decodeStringList("listTodoListKeys", invoke("listTodoListKeys"))

    override suspend fun getResourceMetadata(
        kind: ContextResourceKind,
        key: String,
    ): ContextResourceMetadata? = decodeNullable(
        "getResourceMetadata",
        invoke("getResourceMetadata", key, fields = mapOf("kind" to JsonPrimitive(kind.name))),
    )

    override suspend fun putResourceMetadata(kind: ContextResourceKind, key: String, metadata: ContextResourceMetadata)
    {
        requireVoidResult(
            "putResourceMetadata",
            invoke(
                "putResourceMetadata",
                key,
                encode(metadata, encodeDefaults = true),
                mapOf("kind" to JsonPrimitive(kind.name)),
            ),
        )
    }

    override suspend fun deleteResourceMetadata(kind: ContextResourceKind, key: String): Boolean = decodeBoolean(
        "deleteResourceMetadata",
        invoke("deleteResourceMetadata", key, fields = mapOf("kind" to JsonPrimitive(kind.name))),
    )

    override suspend fun resourceExists(kind: ContextResourceKind, key: String): Boolean?
    {
        val result = invoke("resourceExists", key, fields = mapOf("kind" to JsonPrimitive(kind.name)))
        return if(result == JsonNull) null else decodeBoolean("resourceExists", result)
    }

    override suspend fun queryLorebook(
        key: String,
        query: String,
        minWeight: Int,
        requiredKeys: List<String>,
        aliasKeys: List<String>,
        extractRegex: String,
    ): List<LoreBookQueryResult> = decodeRequired(
        "queryLorebook",
        invoke(
            "queryLorebook",
            key,
            fields = mapOf(
                "query" to JsonPrimitive(query),
                "minWeight" to JsonPrimitive(minWeight),
                "requiredKeys" to JsonArray(requiredKeys.map(::JsonPrimitive)),
                "aliasKeys" to JsonArray(aliasKeys.map(::JsonPrimitive)),
                "extractRegex" to JsonPrimitive(extractRegex),
            ),
        ),
    )

    override suspend fun simulateLorebookTrigger(key: String, text: String): List<String> = decodeStringList(
        "simulateLorebookTrigger",
        invoke("simulateLorebookTrigger", key, fields = mapOf("text" to JsonPrimitive(text))),
    )

    override suspend fun getLockKeys(): Set<String> = decodeStringList("getLockKeys", invoke("getLockKeys")).toSet()

    override suspend fun isKeyLocked(key: String): Boolean = decodeBoolean("isKeyLocked", invoke("isKeyLocked", key))

    override suspend fun isPageLocked(pageKey: String): Boolean =
        decodeBoolean("isPageLocked", invoke("isPageLocked", pageKey))

    override suspend fun addLock(request: LockRequest)
    {
        requireVoidResult("addLock", invoke("addLock", fields = mapOf("request" to encode(request))))
    }

    override suspend fun removeLock(key: String): Boolean = decodeBoolean("removeLock", invoke("removeLock", key))

    override suspend fun updateLockState(key: String, lockState: Boolean): Boolean = decodeBoolean(
        "updateLockState",
        invoke("updateLockState", key, fields = mapOf("lockState" to JsonPrimitive(lockState))),
    )

    private fun invoke(
        operation: String,
        key: String? = null,
        value: JsonElement? = null,
        fields: Map<String, JsonElement> = emptyMap(),
    ): JsonElement
    {
        val request = buildJsonObject {
            put("operation", JsonPrimitive(operation))
            key?.let { put("key", JsonPrimitive(it)) }
            value?.let { put("value", it) }
            fields.forEach { (name, fieldValue) -> put(name, fieldValue) }
        }

        val response = dispatch(callbackToken, request.toString())
            ?: throw IllegalStateException("C persistence callback for '$id' returned null during $operation")
        val envelope = try {
            Json.parseToJsonElement(response).jsonObject
        }

        catch(t: Throwable)
        {
            throw IllegalStateException("C persistence callback for '$id' returned invalid JSON during $operation", t)
        }

        val ok = (envelope["ok"] as? JsonPrimitive)
            ?.takeUnless { it.isString }
            ?.booleanOrNull
            ?: throw IllegalStateException("C persistence callback for '$id' omitted boolean 'ok' during $operation")
        if(!ok)
        {
            val message = (envelope["error"] as? JsonPrimitive)
                ?.takeIf { it.isString }
                ?.content
                ?: throw IllegalStateException("C persistence callback for '$id' failed without a string 'error' during $operation")
            throw IllegalStateException("C persistence backend '$id' failed during $operation: $message")
        }

        return envelope["result"]
            ?: throw IllegalStateException("C persistence callback for '$id' omitted 'result' during $operation")
    }

    private inline fun <reified T : Any> encode(value: T, encodeDefaults: Boolean = false): JsonElement
    {
        val serialized = serialize(value, encodedefault = encodeDefaults)
        if(serialized.isEmpty())
        {
            throw IllegalStateException("C persistence backend '$id' could not serialize ${value::class.qualifiedName}")
        }

        return try {
            Json.parseToJsonElement(serialized)
        }

        catch(t: Throwable)
        {
            throw IllegalStateException("C persistence backend '$id' produced invalid serialized JSON", t)
        }
    }

    private inline fun <reified T : Any> decodeNullable(operation: String, value: JsonElement): T? =
        if(value == JsonNull) null else decodeRequired(operation, value)

    private inline fun <reified T : Any> decodeRequired(operation: String, value: JsonElement): T =
        deserialize<T>(value.toString(), useRepair = false)
            ?: throw IllegalStateException("C persistence callback for '$id' returned an invalid $operation value")

    private fun decodeBoolean(operation: String, value: JsonElement): Boolean
    {
        val primitive = value as? JsonPrimitive
        return primitive?.takeUnless { it.isString }?.booleanOrNull
            ?: throw IllegalStateException("C persistence callback for '$id' returned a non-boolean $operation result")
    }

    private fun decodeStringList(operation: String, value: JsonElement): List<String>
    {
        val values = value as? JsonArray
            ?: throw IllegalStateException("C persistence callback for '$id' returned a non-array $operation result")
        return values.map { item ->
            (item as? JsonPrimitive)
                ?.takeIf { it.isString }
                ?.content
                ?: throw IllegalStateException("C persistence callback for '$id' returned a non-string key in $operation")
        }
    }

    private fun requireVoidResult(operation: String, value: JsonElement)
    {
        if(value != JsonNull)
        {
            throw IllegalStateException("C persistence callback for '$id' returned a non-null $operation result")
        }
    }
}
