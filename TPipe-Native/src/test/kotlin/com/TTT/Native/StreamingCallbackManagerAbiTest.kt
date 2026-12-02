package com.TTT.Native

import com.TTT.Pipe.StreamingCallbackManager
import com.TTT.Pipe.DummyPipe
import com.TTT.Pipe.Pipe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.foreign.Arena
import java.lang.foreign.Linker
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** Regression tests for callback identity and lifecycle through the native ABI bridge. */
class StreamingCallbackManagerAbiTest
{
    /** Deduplicate the same token without merging a distinct token's callback. */
    @Test
    fun `re-adding a completion token preserves JVM callback deduplication`()
    {
        TpipeNative.init(null)
        firstCompletionCallbackCount.set(0)
        secondCompletionCallbackCount.set(0)
        completionCallbackUserData.clear()
        var managerHandle = TpipeHandle.NULL
        var callbackToken = 0L
        var distinctCallbackToken = 0L

        try
        {
            Arena.ofShared().use { arena ->
                val callbackMethod = MethodHandles.lookup().findStatic(
                    StreamingCallbackManagerAbiTest::class.java,
                    "onStreamingComplete",
                    MethodType.methodType(Void.TYPE, Long::class.javaPrimitiveType),
                )
                val callbackStub = Linker.nativeLinker().upcallStub(
                    callbackMethod,
                    NativeCallbackDispatcher.STREAMING_COMPLETE_DESCRIPTOR,
                    arena,
                )
                callbackToken = CallbackRegistry.register(
                    CallbackRegistry.CallbackKind.STREAMING_COMPLETE,
                    callbackStub.address(),
                    0xCAFE,
                )
                distinctCallbackToken = CallbackRegistry.register(
                    CallbackRegistry.CallbackKind.STREAMING_COMPLETE,
                    callbackStub.address(),
                    0xBEEF,
                )
                managerHandle = NativeBridge.createStreamingCallbackManager()
                assertFalse(managerHandle.isNull)

                assertEquals(
                    0,
                    NativeBridge.streamingCallbackManagerAddCompleteCallbackToken(
                        managerHandle,
                        callbackToken,
                    ),
                )
                assertEquals(
                    0,
                    NativeBridge.streamingCallbackManagerAddCompleteCallbackToken(
                        managerHandle,
                        distinctCallbackToken,
                    ),
                )
                val manager = HandleRegistry.lookup(managerHandle)?.target as StreamingCallbackManager
                assertEquals(2, manager.completeCallbackCount())
                assertEquals(
                    0,
                    NativeBridge.streamingCallbackManagerAddCompleteCallbackToken(
                        managerHandle,
                        callbackToken,
                    ),
                )

                assertEquals(2, manager.completeCallbackCount())
                runBlocking { manager.emitCompleteToAll() }
                assertEquals(1, firstCompletionCallbackCount.get())
                assertEquals(1, secondCompletionCallbackCount.get())
                assertEquals(listOf(0xCAFEL, 0xBEEFL), completionCallbackUserData.toList())
            }
        }

        finally
        {
            if(!managerHandle.isNull)
            {
                NativeBridge.streamingCallbackManagerClearCompleteCallbacks(managerHandle)
                NativeBridge.releaseStreamingCallbackManager(managerHandle)
            }

            if(callbackToken != 0L)
            {
                NativeBridge.releaseStreamingCallbackBinding(callbackToken)
                CallbackRegistry.release(callbackToken)
            }

            if(distinctCallbackToken != 0L)
            {
                NativeBridge.releaseStreamingCallbackBinding(distinctCallbackToken)
                CallbackRegistry.release(distinctCallbackToken)
            }

            TpipeNative.shutdown()
        }
    }

    /** Releasing a borrowed ABI handle must not clear the Pipe's live error hook. */
    @Test
    fun `releasing obtained manager handle preserves its pipe-owned error callback`()
    {
        TpipeNative.init(null)
        var pipeHandle = TpipeHandle.NULL
        var managerHandle = TpipeHandle.NULL
        var callbackToken = 0L

        try
        {
            val pipe = DummyPipe()
            pipeHandle = HandleRegistry.allocate(HandleKind.PIPE, pipe)
            val manager = pipe.obtainStreamingCallbackManager()
            callbackToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.VOID_STRING_CALLBACK,
                1L,
                0L,
            )
            managerHandle = NativeBridge.pipeObtainStreamingCallbackManager(pipeHandle)
            assertFalse(managerHandle.isNull)
            assertSame(manager, HandleRegistry.lookup(managerHandle)?.target)
            assertEquals(0, NativeBridge.streamingCallbackManagerSetErrorCallbackToken(managerHandle, callbackToken))

            val boundErrorCallback = manager.onError
            assertNotNull(boundErrorCallback)
            assertEquals(0, NativeBridge.releaseStreamingCallbackManager(managerHandle))
            managerHandle = TpipeHandle.NULL

            assertSame(boundErrorCallback, manager.onError)
        }

        finally
        {
            if(!managerHandle.isNull)
            {
                NativeBridge.releaseStreamingCallbackManager(managerHandle)
            }

            if(!pipeHandle.isNull)
            {
                NativeBridge.releasePipe(pipeHandle)
            }

            if(callbackToken != 0L)
            {
                CallbackRegistry.release(callbackToken)
            }

            TpipeNative.shutdown()
        }
    }

    /** The legacy child-handle getter must register the Pipe as a manager owner. */
    @Test
    fun `legacy manager getter preserves pipe-owned error callback`()
    {
        TpipeNative.init(null)
        var pipeHandle = TpipeHandle.NULL
        var managerHandle = TpipeHandle.NULL
        var callbackToken = 0L

        try
        {
            val pipe = DummyPipe()
            pipeHandle = HandleRegistry.allocate(HandleKind.PIPE, pipe)
            val manager = pipe.obtainStreamingCallbackManager()
            managerHandle = TpipeHandle.fromRaw(NativeBridge.pipeGetStreamingCallbackManagerHandle(pipeHandle))
            assertFalse(managerHandle.isNull)
            assertSame(manager, HandleRegistry.lookup(managerHandle)?.target)
            callbackToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.VOID_STRING_CALLBACK,
                1L,
                0L,
            )
            assertEquals(0, NativeBridge.streamingCallbackManagerSetErrorCallbackToken(managerHandle, callbackToken))
            val boundErrorCallback = manager.onError
            assertNotNull(boundErrorCallback)

            assertEquals(0, NativeBridge.releaseStreamingCallbackManager(managerHandle))
            managerHandle = TpipeHandle.NULL
            assertSame(boundErrorCallback, manager.onError)

            assertEquals(0, NativeBridge.releasePipe(pipeHandle))
            pipeHandle = TpipeHandle.NULL
            assertNull(manager.onError)
        }

        finally
        {
            if(!managerHandle.isNull)
            {
                NativeBridge.releaseStreamingCallbackManager(managerHandle)
            }

            if(!pipeHandle.isNull)
            {
                NativeBridge.releasePipe(pipeHandle)
            }

            if(callbackToken != 0L)
            {
                CallbackRegistry.release(callbackToken)
            }

            TpipeNative.shutdown()
        }
    }

    /** Handle sign bits are opaque and must not be confused with negative error codes. */
    @Test
    fun `legacy manager getter records ownership for negative raw handles`()
    {
        TpipeNative.init(null)
        var pipeHandle = TpipeHandle.NULL
        var managerHandle = TpipeHandle.NULL
        var callbackToken = 0L
        var registryGeneration: AtomicInteger? = null
        var originalGeneration: Int? = null

        try
        {
            val generationField = HandleRegistry::class.java.getDeclaredField("generation").apply {
                isAccessible = true
            }

            registryGeneration = generationField.get(HandleRegistry) as AtomicInteger
            originalGeneration = registryGeneration.get()
            registryGeneration.set(1 shl (TpipeHandle.GENERATION_BITS - 1))

            val pipe = DummyPipe()
            pipeHandle = HandleRegistry.allocate(HandleKind.PIPE, pipe)
            assertTrue(pipeHandle.raw < 0L, "test must exercise the signed handle boundary")
            val manager = pipe.obtainStreamingCallbackManager()
            managerHandle = TpipeHandle.fromRaw(NativeBridge.pipeGetStreamingCallbackManagerHandle(pipeHandle))
            assertTrue(managerHandle.raw < 0L, "manager handle must also have its high sign bit set")
            assertSame(manager, HandleRegistry.lookup(managerHandle)?.target)
            callbackToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.VOID_STRING_CALLBACK,
                1L,
                0L,
            )
            assertEquals(0, NativeBridge.streamingCallbackManagerSetErrorCallbackToken(managerHandle, callbackToken))
            val boundErrorCallback = manager.onError
            assertNotNull(boundErrorCallback)

            assertEquals(0, NativeBridge.releaseStreamingCallbackManager(managerHandle))
            managerHandle = TpipeHandle.NULL
            assertSame(boundErrorCallback, manager.onError)
        }

        finally
        {
            if(!managerHandle.isNull)
            {
                NativeBridge.releaseStreamingCallbackManager(managerHandle)
            }

            if(!pipeHandle.isNull)
            {
                NativeBridge.releasePipe(pipeHandle)
            }

            if(callbackToken != 0L)
            {
                CallbackRegistry.release(callbackToken)
            }

            if(registryGeneration != null && originalGeneration != null)
            {
                registryGeneration.set(originalGeneration)
            }

            TpipeNative.shutdown()
        }
    }

    /** ABI cleanup must not overwrite a later JVM assignment to the public error hook. */
    @Test
    fun `explicit clear and manager release preserve later JVM error callback`()
    {
        TpipeNative.init(null)
        var managerHandle = TpipeHandle.NULL
        var callbackToken = 0L

        try
        {
            managerHandle = NativeBridge.createStreamingCallbackManager()
            val manager = HandleRegistry.lookup(managerHandle)?.target as StreamingCallbackManager
            val originalErrorCallback: (Exception, String) -> Unit = { _, _ -> }
            manager.onError = originalErrorCallback
            callbackToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.VOID_STRING_CALLBACK,
                1L,
                0L,
            )

            assertEquals(0, NativeBridge.streamingCallbackManagerSetErrorCallbackToken(managerHandle, callbackToken))
            val laterJvmCallback: (Exception, String) -> Unit = { _, _ -> }
            manager.onError = laterJvmCallback
            assertEquals(0, NativeBridge.streamingCallbackManagerClearErrorCallback(managerHandle))
            assertSame(laterJvmCallback, manager.onError)

            assertEquals(0, NativeBridge.streamingCallbackManagerSetErrorCallbackToken(managerHandle, callbackToken))
            val latestJvmCallback: (Exception, String) -> Unit = { _, _ -> }
            manager.onError = latestJvmCallback
            assertEquals(0, NativeBridge.releaseStreamingCallbackManager(managerHandle))
            managerHandle = TpipeHandle.NULL
            assertSame(latestJvmCallback, manager.onError)
        }

        finally
        {
            if(!managerHandle.isNull)
            {
                NativeBridge.releaseStreamingCallbackManager(managerHandle)
            }

            if(callbackToken != 0L)
            {
                CallbackRegistry.release(callbackToken)
            }

            TpipeNative.shutdown()
        }
    }

    /** Runtime shutdown must also preserve a JVM replacement of an ABI-owned hook. */
    @Test
    fun `shutdown preserves later JVM error callback`()
    {
        TpipeNative.init(null)
        var managerHandle = TpipeHandle.NULL
        var callbackToken = 0L

        try
        {
            managerHandle = NativeBridge.createStreamingCallbackManager()
            val manager = HandleRegistry.lookup(managerHandle)?.target as StreamingCallbackManager
            callbackToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.VOID_STRING_CALLBACK,
                1L,
                0L,
            )
            assertEquals(0, NativeBridge.streamingCallbackManagerSetErrorCallbackToken(managerHandle, callbackToken))
            val laterJvmCallback: (Exception, String) -> Unit = { _, _ -> }
            manager.onError = laterJvmCallback

            TpipeNative.shutdown()
            managerHandle = TpipeHandle.NULL
            assertSame(laterJvmCallback, manager.onError)
        }

        finally
        {
            if(!managerHandle.isNull)
            {
                NativeBridge.releaseStreamingCallbackManager(managerHandle)
            }

            if(callbackToken != 0L)
            {
                CallbackRegistry.release(callbackToken)
            }

            TpipeNative.shutdown()
        }
    }

    /** Every provider-specific final-release wrapper must retain state for a manager alias. */
    @Test
    fun `provider release wrappers preserve callbacks until manager alias release`()
    {
        data class ProviderCase(
            val name: String,
            val create: () -> TpipeHandle,
            val release: (TpipeHandle) -> Int,
        )

        val providers = listOf(
            ProviderCase("BedrockPipe", { NativeBridge.createBedrockPipe() }, { NativeBridge.releaseBedrockPipe(it) }),
            ProviderCase("BedrockMultimodalPipe", { NativeBridge.createBedrockMultimodalPipe() }, { NativeBridge.releaseBedrockMultimodalPipe(it) }),
            ProviderCase("NovaPipe", { NativeBridge.createNovaPipe() }, { NativeBridge.releaseNovaPipe(it) }),
            ProviderCase("NovaCanvasPipe", { NativeBridge.createNovaCanvasPipe() }, { NativeBridge.releaseNovaCanvasPipe(it) }),
            ProviderCase("OllamaPipe", { NativeBridge.createOllamaPipe() }, { NativeBridge.releaseOllamaPipe(it) }),
            ProviderCase("OpenRouterPipe", { NativeBridge.createOpenRouterPipe() }, { NativeBridge.releaseOpenRouterPipe(it) }),
            ProviderCase("GenericOpenAIPipe", { NativeBridge.createGenericOpenAIPipe() }, { NativeBridge.releaseGenericOpenAIPipe(it) }),
        )

        TpipeNative.init(null)
        var callbackToken = 0L
        try
        {
            callbackToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.VOID_STRING_CALLBACK,
                1L,
                0L,
            )

            providers.forEach { provider ->
                var pipeHandle = TpipeHandle.NULL
                var managerHandle = TpipeHandle.NULL
                try
                {
                    pipeHandle = provider.create()
                    assertFalse(pipeHandle.isNull, "${provider.name} factory")
                    val pipe = HandleRegistry.lookup(pipeHandle)?.target as Pipe
                    val manager = pipe.obtainStreamingCallbackManager()
                    managerHandle = NativeBridge.pipeObtainStreamingCallbackManager(pipeHandle)
                    assertFalse(managerHandle.isNull, "${provider.name} manager alias")
                    assertSame(manager, HandleRegistry.lookup(managerHandle)?.target)
                    assertEquals(
                        0,
                        NativeBridge.streamingCallbackManagerSetErrorCallbackToken(managerHandle, callbackToken),
                        provider.name,
                    )
                    val boundErrorCallback = manager.onError
                    assertNotNull(boundErrorCallback, provider.name)

                    assertEquals(0, provider.release(pipeHandle), provider.name)
                    pipeHandle = TpipeHandle.NULL
                    assertSame(boundErrorCallback, manager.onError, provider.name)

                    assertEquals(0, NativeBridge.releaseStreamingCallbackManager(managerHandle), provider.name)
                    managerHandle = TpipeHandle.NULL
                    assertNull(manager.onError, provider.name)
                }

                finally
                {
                    if(!managerHandle.isNull)
                    {
                        NativeBridge.releaseStreamingCallbackManager(managerHandle)
                    }

                    if(!pipeHandle.isNull)
                    {
                        provider.release(pipeHandle)
                    }
                }
            }
        }

        finally
        {
            if(callbackToken != 0L)
            {
                CallbackRegistry.release(callbackToken)
            }

            TpipeNative.shutdown()
        }
    }

    /** A separately retained manager remains usable after its Pipe handle is released. */
    @Test
    fun `releasing pipe preserves callback while obtained manager handle remains live`()
    {
        TpipeNative.init(null)
        var pipeHandle = TpipeHandle.NULL
        var managerHandle = TpipeHandle.NULL
        var callbackToken = 0L

        try
        {
            val pipe = DummyPipe()
            pipeHandle = HandleRegistry.allocate(HandleKind.PIPE, pipe)
            val manager = pipe.obtainStreamingCallbackManager()
            managerHandle = NativeBridge.pipeObtainStreamingCallbackManager(pipeHandle)
            callbackToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.VOID_STRING_CALLBACK,
                1L,
                0L,
            )
            assertEquals(0, NativeBridge.streamingCallbackManagerSetErrorCallbackToken(managerHandle, callbackToken))
            val boundErrorCallback = manager.onError
            assertNotNull(boundErrorCallback)

            assertEquals(0, NativeBridge.releasePipe(pipeHandle))
            pipeHandle = TpipeHandle.NULL
            assertSame(boundErrorCallback, manager.onError)

            assertEquals(0, NativeBridge.releaseStreamingCallbackManager(managerHandle))
            managerHandle = TpipeHandle.NULL
            assertSame(null, manager.onError)
        }

        finally
        {
            if(!managerHandle.isNull)
            {
                NativeBridge.releaseStreamingCallbackManager(managerHandle)
            }

            if(!pipeHandle.isNull)
            {
                NativeBridge.releasePipe(pipeHandle)
            }

            if(callbackToken != 0L)
            {
                CallbackRegistry.release(callbackToken)
            }

            TpipeNative.shutdown()
        }
    }

    /** Standalone manager release still restores any JVM error callback it replaced. */
    @Test
    fun `releasing standalone manager restores previous JVM error callback`()
    {
        TpipeNative.init(null)
        var managerHandle = TpipeHandle.NULL
        var callbackToken = 0L

        try
        {
            managerHandle = NativeBridge.createStreamingCallbackManager()
            val manager = HandleRegistry.lookup(managerHandle)?.target as StreamingCallbackManager
            val originalErrorCallback: (Exception, String) -> Unit = { _, _ -> }
            manager.onError = originalErrorCallback
            callbackToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.VOID_STRING_CALLBACK,
                1L,
                0L,
            )
            assertEquals(0, NativeBridge.streamingCallbackManagerSetErrorCallbackToken(managerHandle, callbackToken))
            assertNotNull(manager.onError)

            assertEquals(0, NativeBridge.releaseStreamingCallbackManager(managerHandle))
            managerHandle = TpipeHandle.NULL
            assertSame(originalErrorCallback, manager.onError)
        }

        finally
        {
            if(!managerHandle.isNull)
            {
                NativeBridge.releaseStreamingCallbackManager(managerHandle)
            }

            if(callbackToken != 0L)
            {
                CallbackRegistry.release(callbackToken)
            }

            TpipeNative.shutdown()
        }
    }

    /** Configuring a Pipe from its own manager alias is a non-destructive operation. */
    @Test
    fun `configuring from the pipe's own manager preserves callbacks and mode`()
    {
        TpipeNative.init(null)
        var pipeHandle = TpipeHandle.NULL
        var managerHandle = TpipeHandle.NULL
        var chunkToken = 0L
        var completeToken = 0L
        var errorToken = 0L

        try
        {
            val pipe = DummyPipe()
            pipeHandle = HandleRegistry.allocate(HandleKind.PIPE, pipe)
            managerHandle = NativeBridge.pipeObtainStreamingCallbackManager(pipeHandle)
            val manager = HandleRegistry.lookup(managerHandle)?.target as StreamingCallbackManager
            chunkToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.STREAMING_TEXT,
                1L,
                0L,
            )
            completeToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.STREAMING_COMPLETE,
                1L,
                0L,
            )
            errorToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.VOID_STRING_CALLBACK,
                1L,
                0L,
            )
            assertEquals(0, NativeBridge.streamingCallbackManagerSetExecutionMode(managerHandle, 1))
            assertEquals(0, NativeBridge.streamingCallbackManagerAddCallbackToken(managerHandle, chunkToken))
            assertEquals(0, NativeBridge.streamingCallbackManagerAddCompleteCallbackToken(managerHandle, completeToken))
            assertEquals(0, NativeBridge.streamingCallbackManagerSetErrorCallbackToken(managerHandle, errorToken))
            val boundErrorCallback = manager.onError

            assertEquals(
                0,
                NativeBridge.pipeConfigureStreamingCallbacksFromManager(pipeHandle, managerHandle, 1, 1),
            )

            assertEquals(1, manager.callbackCount())
            assertEquals(1, manager.completeCallbackCount())
            assertEquals(1, manager.executionMode.ordinal)
            assertSame(boundErrorCallback, manager.onError)
        }

        finally
        {
            if(!managerHandle.isNull)
            {
                NativeBridge.releaseStreamingCallbackManager(managerHandle)
            }

            if(!pipeHandle.isNull)
            {
                NativeBridge.releasePipe(pipeHandle)
            }

            if(chunkToken != 0L)
            {
                NativeBridge.releaseStreamingCallbackBinding(chunkToken)
                CallbackRegistry.release(chunkToken)
            }

            if(completeToken != 0L)
            {
                NativeBridge.releaseStreamingCallbackBinding(completeToken)
                CallbackRegistry.release(completeToken)
            }

            if(errorToken != 0L)
            {
                CallbackRegistry.release(errorToken)
            }

            TpipeNative.shutdown()
        }
    }

    /** Copying a JVM-replaced source hook must not turn it into an ABI-owned callback. */
    @Test
    fun `configuring from a JVM-replaced source error callback preserves the copied hook`()
    {
        TpipeNative.init(null)
        var pipeHandle = TpipeHandle.NULL
        var sourceManagerHandle = TpipeHandle.NULL
        var callbackToken = 0L

        try
        {
            val pipe = DummyPipe()
            pipeHandle = HandleRegistry.allocate(HandleKind.PIPE, pipe)
            val targetManager = pipe.obtainStreamingCallbackManager()
            val previousTargetCallback: (Exception, String) -> Unit = { _, _ -> }
            targetManager.onError = previousTargetCallback

            sourceManagerHandle = NativeBridge.createStreamingCallbackManager()
            val sourceManager = HandleRegistry.lookup(sourceManagerHandle)?.target as StreamingCallbackManager
            callbackToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.VOID_STRING_CALLBACK,
                1L,
                0L,
            )
            assertEquals(0, NativeBridge.streamingCallbackManagerSetErrorCallbackToken(sourceManagerHandle, callbackToken))
            val copiedJvmCallback: (Exception, String) -> Unit = { _, _ -> }
            sourceManager.onError = copiedJvmCallback

            assertEquals(
                0,
                NativeBridge.pipeConfigureStreamingCallbacksFromManager(pipeHandle, sourceManagerHandle, 1, 1),
            )
            assertSame(copiedJvmCallback, targetManager.onError)

            assertEquals(0, NativeBridge.releasePipe(pipeHandle))
            pipeHandle = TpipeHandle.NULL
            assertSame(copiedJvmCallback, targetManager.onError)
            assertTrue(targetManager.onError !== previousTargetCallback)
        }

        finally
        {
            if(!sourceManagerHandle.isNull)
            {
                NativeBridge.releaseStreamingCallbackManager(sourceManagerHandle)
            }

            if(!pipeHandle.isNull)
            {
                NativeBridge.releasePipe(pipeHandle)
            }

            if(callbackToken != 0L)
            {
                CallbackRegistry.release(callbackToken)
            }

            TpipeNative.shutdown()
        }
    }

    /** A source hook still owned by the ABI restores the target's former JVM hook on release. */
    @Test
    fun `configuring from an ABI-bound source restores the target error callback on release`()
    {
        TpipeNative.init(null)
        var pipeHandle = TpipeHandle.NULL
        var sourceManagerHandle = TpipeHandle.NULL
        var callbackToken = 0L

        try
        {
            val pipe = DummyPipe()
            pipeHandle = HandleRegistry.allocate(HandleKind.PIPE, pipe)
            val targetManager = pipe.obtainStreamingCallbackManager()
            val previousTargetCallback: (Exception, String) -> Unit = { _, _ -> }
            targetManager.onError = previousTargetCallback

            sourceManagerHandle = NativeBridge.createStreamingCallbackManager()
            callbackToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.VOID_STRING_CALLBACK,
                1L,
                0L,
            )
            assertEquals(0, NativeBridge.streamingCallbackManagerSetErrorCallbackToken(sourceManagerHandle, callbackToken))

            assertEquals(
                0,
                NativeBridge.pipeConfigureStreamingCallbacksFromManager(pipeHandle, sourceManagerHandle, 1, 1),
            )
            assertTrue(targetManager.onError !== previousTargetCallback)

            assertEquals(0, NativeBridge.releasePipe(pipeHandle))
            pipeHandle = TpipeHandle.NULL
            assertSame(previousTargetCallback, targetManager.onError)
        }

        finally
        {
            if(!sourceManagerHandle.isNull)
            {
                NativeBridge.releaseStreamingCallbackManager(sourceManagerHandle)
            }

            if(!pipeHandle.isNull)
            {
                NativeBridge.releasePipe(pipeHandle)
            }

            if(callbackToken != 0L)
            {
                CallbackRegistry.release(callbackToken)
            }

            TpipeNative.shutdown()
        }
    }

    companion object {
        private val firstCompletionCallbackCount = AtomicInteger(0)
        private val secondCompletionCallbackCount = AtomicInteger(0)
        private val completionCallbackUserData = CopyOnWriteArrayList<Long>()

        /** Native upcall target that records the test's opaque callback data. */
        @JvmStatic
        fun onStreamingComplete(userData: Long)
        {
            completionCallbackUserData.add(userData)
            when(userData)
            {
                0xCAFEL -> firstCompletionCallbackCount.incrementAndGet()
                0xBEEFL -> secondCompletionCallbackCount.incrementAndGet()
            }
        }
    }
}
