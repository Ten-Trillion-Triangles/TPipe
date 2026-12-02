package com.TTT.Native

import com.TTT.Context.ContextWindow
import com.TTT.Context.Persistence.ContextPersistenceBackend
import com.TTT.Context.Persistence.ContextPersistenceRegistry
import com.TTT.Context.Persistence.ContextLockBackend
import com.TTT.Context.Persistence.ContextQueryBackend
import com.TTT.Context.Persistence.ContextResourceMetadataBackend
import com.TTT.Context.TodoList
import java.lang.foreign.Arena
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assumptions.assumeTrue

class ContextPersistenceRegistryAbiTest
{
    @AfterEach
    fun clearBackend()
    {
        ContextPersistenceRegistry.clear()
    }

    @Test
    fun `native persistence registry routes are exported`()
    {
        assumeTrue(TpipeAbiFeatures.MEMORY, "the memory feature group is disabled")
        val requiredEntrypoints = setOf(
            "TPipe_ContextPersistenceRegistry_setBackendCallback",
            "TPipe_ContextPersistenceRegistry_setBackendCallbackWithCapabilities",
            "TPipe_ContextPersistenceRegistry_getBackendIdJson",
            "TPipe_ContextPersistenceRegistry_clearBackend",
        )
        val exportedNames = TPipeBootstrap::class.java.declaredMethods
            .mapNotNull { method ->
                method.getAnnotation(org.graalvm.nativeimage.c.function.CEntryPoint::class.java)?.name
            }

        assertTrue(
            exportedNames.containsAll(requiredEntrypoints),
            "Missing C entrypoints: ${requiredEntrypoints - exportedNames.toSet()}",
        )
        assertTrue(TpipeAbiSymbols.ENABLED_SYMBOLS.toSet().containsAll(requiredEntrypoints))
    }

    @Test
    fun `native backend exposes only opted in optional capabilities`()
    {
        val baseOnly = createNativeContextPersistenceBackend("native", 51L, capabilities = 0) { _, _ -> null }
        assertTrue(baseOnly !is ContextResourceMetadataBackend)
        assertTrue(baseOnly !is ContextQueryBackend)
        assertTrue(baseOnly !is ContextLockBackend)

        val metadataAndQuery = createNativeContextPersistenceBackend(
            "native",
            52L,
            capabilities = NativeContextPersistenceCapabilities.RESOURCE_METADATA or
                NativeContextPersistenceCapabilities.QUERY,
        ) { _, _ -> null }
        assertTrue(metadataAndQuery is ContextResourceMetadataBackend)
        assertTrue(metadataAndQuery is ContextQueryBackend)
        assertTrue(metadataAndQuery !is ContextLockBackend)

        val all = createNativeContextPersistenceBackend(
            "native",
            53L,
            capabilities = NativeContextPersistenceCapabilities.ALL,
        ) { _, _ -> null }
        assertTrue(all is ContextResourceMetadataBackend)
        assertTrue(all is ContextQueryBackend)
        assertTrue(all is ContextLockBackend)
    }

    @Test
    fun `callback registration exposes id and native cleanup preserves jvm backend`()
    {
        assumeTrue(TpipeAbiFeatures.MEMORY, "the memory feature group is disabled")
        val arena = Arena.ofShared()
        val callbackHandle = MethodHandles.lookup().findStatic(
            ContextPersistenceRegistryAbiTestSupport::class.java,
            "nullStringCallback",
            MethodType.methodType(
                MemorySegment::class.java,
                Long::class.javaPrimitiveType,
                MemorySegment::class.java,
                Long::class.javaPrimitiveType,
            ),
        )
        val callback = Linker.nativeLinker().upcallStub(
            callbackHandle,
            NativeCallbackDispatcher.STRING_STRING_DESCRIPTOR,
            arena,
        )
        val token = CallbackRegistry.register(
            CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK,
            callback.address(),
            0L,
        )

        try {
            assertEquals(0, NativeBridge.contextPersistenceRegistrySetBackendCallback(token, "abi-backend".toByteArray()))
            val querySize = intArrayOf(0)
            assertEquals(0, NativeBridge.contextPersistenceRegistryGetBackendIdJson(null, querySize))
            assertEquals("\"abi-backend\"".toByteArray().size + 1, querySize[0])
            val undersized = ByteArray(querySize[0] - 1)
            val undersizedCapacity = intArrayOf(undersized.size)
            assertEquals(-4, NativeBridge.contextPersistenceRegistryGetBackendIdJson(undersized, undersizedCapacity))
            assertEquals(querySize[0], undersizedCapacity[0])

            val output = ByteArray(128)
            val size = intArrayOf(output.size)
            assertEquals(0, NativeBridge.contextPersistenceRegistryGetBackendIdJson(output, size))
            assertEquals("\"abi-backend\"", output.toString(Charsets.UTF_8).trimEnd('\u0000'))

            NativeBridge.clearContextPersistenceBackendCallbackBindings()
            assertEquals("null", readBackendId())
            assertNotNull(CallbackRegistry.lookup(token), "the registry adapter must not own the host callback token")

            val jvmBackend = JvmOwnedContextPersistenceBackend()
            ContextPersistenceRegistry.set(jvmBackend)
            NativeBridge.clearContextPersistenceBackendCallbackBindings()
            assertSame(jvmBackend, ContextPersistenceRegistry.get(), "native shutdown cleanup must preserve a JVM backend")

            assertEquals(0, NativeBridge.contextPersistenceRegistryClearBackend())
            assertEquals("null", readBackendId())
        }

        finally {
            ContextPersistenceRegistry.clear()
            CallbackRegistry.release(token)
            arena.close()
        }
    }

    @Test
    fun `registry cleanup does not clear a concurrently replaced backend`()
    {
        val nativeBackend = NativeContextPersistenceBackend("native", 41L) { _, _ -> null }
        val replacement = JvmOwnedContextPersistenceBackend()
        ContextPersistenceRegistry.set(nativeBackend)
        ContextPersistenceRegistry.set(replacement)

        assertEquals(false, ContextPersistenceRegistry.clearIf(nativeBackend))
        assertSame(replacement, ContextPersistenceRegistry.get())
    }

    private fun readBackendId(): String
    {
        val output = ByteArray(128)
        val size = intArrayOf(output.size)
        assertEquals(0, NativeBridge.contextPersistenceRegistryGetBackendIdJson(output, size))
        return output.toString(Charsets.UTF_8).trimEnd('\u0000')
    }

    private class JvmOwnedContextPersistenceBackend : ContextPersistenceBackend
    {
        override val id: String = "jvm-owned"
        override suspend fun getContextWindow(key: String): ContextWindow? = null
        override suspend fun putContextWindow(key: String, window: ContextWindow) = Unit
        override suspend fun deleteContextWindow(key: String): Boolean = false
        override suspend fun listContextWindowKeys(): List<String> = emptyList()
        override suspend fun getTodoList(key: String): TodoList? = null
        override suspend fun putTodoList(key: String, todoList: TodoList) = Unit
        override suspend fun deleteTodoList(key: String): Boolean = false
        override suspend fun listTodoListKeys(): List<String> = emptyList()
    }
}

private object ContextPersistenceRegistryAbiTestSupport
{
    @JvmStatic
    fun nullStringCallback(userData: Long, request: MemorySegment, requestLength: Long): MemorySegment = MemorySegment.NULL
}
