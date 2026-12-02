package com.TTT.Native

import com.TTT.Context.ContextBank
import com.TTT.Context.ContextWindow
import com.TTT.Context.StorageMode
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.foreign.Arena
import java.lang.foreign.Linker
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType
import java.util.concurrent.atomic.AtomicReference

/** JVM regression coverage for callback-bearing ContextBank ABI routes. */
class ContextBankAbiMutationTest
{

    private fun readNativeString(reader: (ByteArray?, IntArray) -> Int): String
    {
        val size = intArrayOf(0)
        assertEquals(0, reader(null, size))
        val buffer = ByteArray(size[0])
        assertEquals(0, reader(buffer, size))
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    companion object {
        private val callbackFailure = AtomicReference<String?>(null)

        @JvmStatic
        fun mutateContextWindow(token: Long, contextHandle: Long)
        {
            try {
                val handle = TpipeHandle.fromRaw(contextHandle)
                if(NativeBridge.contextAddElement(handle, "abi-callback") != 0)
                {
                    callbackFailure.set("contextAddElement failed")
                }

                else if(NativeBridge.contextWindowSetVersion(handle, 42L) != 0)
                {
                    callbackFailure.set("contextWindowSetVersion failed")
                }
            }

            catch(error: Throwable)
            {
                callbackFailure.set(error.toString())
            }
        }
    }

    @Test
    fun `ContextBank callback routes preserve reference and deep-copy semantics`()
    {
        TpipeNative.init(null)
        val referenceKey = "abi-jvm-reference-${System.nanoTime()}"
        val mutationKey = "abi-jvm-mutation-${System.nanoTime()}"
        val todoKey = "abi-jvm-todo-${System.nanoTime()}"
        callbackFailure.set(null)
        Arena.ofShared().use { arena ->
            val callbackMethod = MethodHandles.lookup().findStatic(
                ContextBankAbiMutationTest::class.java,
                "mutateContextWindow",
                MethodType.methodType(
                    Void.TYPE,
                    Long::class.javaPrimitiveType,
                    Long::class.javaPrimitiveType,
                ),
            )
            val callbackStub = Linker.nativeLinker().upcallStub(
                callbackMethod,
                NativeCallbackDispatcher.HANDLE_VOID_DESCRIPTOR,
                arena,
            )
            val callbackToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.HANDLE_VOID_CALLBACK,
                callbackStub.address(),
                0L,
            )
            try {
                runBlocking {
                    ContextBank.emplaceSuspend(
                        referenceKey,
                        ContextWindow().apply { contextElements += "reference" },
                        StorageMode.MEMORY_ONLY,
                        skipRemote = true,
                    )
                    ContextBank.emplaceSuspend(
                        mutationKey,
                        ContextWindow().apply { contextElements += "before" },
                        StorageMode.MEMORY_ONLY,
                        skipRemote = true,
                    )
                }

                assertEquals(0, NativeBridge.contextBankWithContextWindowReference(referenceKey.toByteArray(), 1, callbackToken))
                val referenced = runBlocking {
                    ContextBank.getContextFromBankSuspend(referenceKey, copy = false, skipRemote = true)
                }

                assertTrue(referenced.contextElements.contains("abi-callback"))
                assertEquals(42L, referenced.version)

                assertEquals(
                    0,
                    NativeBridge.contextBankMutateContextWindow(
                        mutationKey.toByteArray(),
                        StorageMode.MEMORY_ONLY.ordinal,
                        1,
                        callbackToken,
                    ),
                )
                val mutated = runBlocking {
                    ContextBank.getContextFromBankSuspend(mutationKey, copy = true, skipRemote = true)
                }

                assertTrue(mutated.contextElements.contains("before"))
                assertTrue(mutated.contextElements.contains("abi-callback"))
                assertEquals(42L, mutated.version)
                assertEquals(null, callbackFailure.get())

                assertEquals(-5, NativeBridge.contextBankMutateContextWindow(mutationKey.toByteArray(), 0, 1, 0L))

                assertEquals(
                    0,
                    NativeBridge.contextBankEmplaceWithMutexTodoListJson(
                        todoKey.toByteArray(),
                        "{\"tasks\":{\"tasks\":[{\"taskNumber\":1,\"task\":\"jvm mutex todo\",\"completionRequirements\":\"\",\"isComplete\":false}]},\"workHistory\":{\"entries\":[]}}".toByteArray(),
                        1,
                        0,
                        0,
                        1,
                    ),
                )
                assertTrue(
                    readNativeString { buffer, size ->
                        NativeBridge.contextBankGetPagedTodoListWithMutexJson(todoKey.toByteArray(), 1, 1, buffer, size)
                    }.contains("tasks"),
                )
            }

            finally {
                CallbackRegistry.release(callbackToken)
                TpipeNative.shutdown()
            }
        }
    }
}
