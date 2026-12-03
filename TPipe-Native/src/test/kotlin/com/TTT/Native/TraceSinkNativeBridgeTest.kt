package com.TTT.Native

import com.TTT.Debug.PipeTracer
import com.TTT.Debug.TraceEvent
import com.TTT.Debug.TraceEventType
import com.TTT.Debug.TracePhase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.foreign.Arena
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicReference

class TraceSinkNativeBridgeTest
{
    @AfterEach
    fun cleanup()
    {
        runCatching { bridgeMethod("pipeTracerClearSinks").invoke(NativeBridge, ) }
        PipeTracer.clearTrace(TRACE_ID)
        PipeTracer.disable()
        lastPayload.set(null)
        lastThrowableHandle = 0L
        lastThrowable.set(null)
        callbackCount = 0
    }

    @Test
    fun `C sink receives event JSON and the original temporary Throwable handle`()
    {
        val register = bridgeMethod("pipeTracerRegisterSink", ByteArray::class.java, Long::class.javaPrimitiveType!!)
        val remove = bridgeMethod("pipeTracerRemoveSink", ByteArray::class.java)
        val clear = bridgeMethod("pipeTracerClearSinks")
        val error = IllegalStateException("trace sink parity error")
        var token = 0L

        Arena.ofShared().use { arena ->
            val callbackMethod = MethodHandles.lookup().findStatic(
                TraceSinkNativeBridgeTest::class.java,
                "receiveTraceEvent",
                MethodType.methodType(
                    Void.TYPE,
                    Long::class.javaPrimitiveType,
                    Long::class.javaPrimitiveType,
                    MemorySegment::class.java,
                    Long::class.javaPrimitiveType,
                ),
            )
            val callbackStub = Linker.nativeLinker().upcallStub(
                callbackMethod,
                NativeCallbackDispatcher.THROWABLE_STRING_VOID_DESCRIPTOR,
                arena,
            )
            token = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.THROWABLE_STRING_VOID_CALLBACK,
                callbackStub.address(),
                USER_DATA,
            )

            try {
                assertEquals(0, register.invoke(NativeBridge, SINK_NAME.toByteArray(), token))
                PipeTracer.enable()
                PipeTracer.addEvent(TRACE_ID, traceEvent(error))

                assertEquals(1, callbackCount)
                assertEquals(USER_DATA, lastUserData)
                assertTrue(lastThrowableHandle != 0L)
                assertSame(error, lastThrowable.get())
                assertNull(HandleRegistry.lookup(TpipeHandle.fromRaw(lastThrowableHandle)))

                val envelope = Json.parseToJsonElement(lastPayload.get()!!).jsonObject
                assertEquals(TRACE_ID, envelope.getValue("traceId").jsonPrimitive.content)
                assertEquals("PIPE_FAILURE", envelope.getValue("event").jsonObject.getValue("eventType").jsonPrimitive.content)
                assertFalse(envelope.getValue("event").jsonObject.containsKey("error"))

                assertEquals(0, remove.invoke(NativeBridge, SINK_NAME.toByteArray()))
                PipeTracer.addEvent(TRACE_ID, traceEvent(null, timestamp = 2L))
                assertEquals(1, callbackCount)

                assertEquals(0, clear.invoke(NativeBridge))
            }

            finally {
                clear.invoke(NativeBridge)
                CallbackRegistry.release(token)
            }
        }
    }

    @Test
    fun `C sink registration rejects blank names and non-Throwable callback kinds`()
    {
        val register = bridgeMethod("pipeTracerRegisterSink", ByteArray::class.java, Long::class.javaPrimitiveType!!)
        Arena.ofShared().use { arena ->
            val callbackMethod = MethodHandles.lookup().findStatic(
                TraceSinkNativeBridgeTest::class.java,
                "receiveTraceEvent",
                MethodType.methodType(
                    Void.TYPE,
                    Long::class.javaPrimitiveType,
                    Long::class.javaPrimitiveType,
                    MemorySegment::class.java,
                    Long::class.javaPrimitiveType,
                ),
            )
            val callbackStub = Linker.nativeLinker().upcallStub(
                callbackMethod,
                NativeCallbackDispatcher.THROWABLE_STRING_VOID_DESCRIPTOR,
                arena,
            )
            val wrongKindToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.VOID_STRING_CALLBACK,
                callbackStub.address(),
                USER_DATA,
            )
            try {
                assertEquals(-5, register.invoke(NativeBridge, "  ".toByteArray(), wrongKindToken))
                assertEquals(-5, register.invoke(NativeBridge, SINK_NAME.toByteArray(), wrongKindToken))
            }

            finally {
                CallbackRegistry.release(wrongKindToken)
            }
        }
    }

    private fun bridgeMethod(name: String, vararg parameterTypes: Class<*>): java.lang.reflect.Method =
        NativeBridge::class.java.getMethod(name, *parameterTypes)

    private fun traceEvent(error: Throwable?, timestamp: Long = 1L) = TraceEvent(
        timestamp = timestamp,
        pipeId = "trace-sink-pipe",
        pipeName = "Trace sink pipe",
        eventType = TraceEventType.PIPE_FAILURE,
        phase = TracePhase.EXECUTION,
        content = null,
        contextSnapshot = null,
        error = error,
    )

    companion object {
        private const val TRACE_ID = "trace-sink-native-bridge-test"
        private const val SINK_NAME = "native-bridge-test"
        private const val USER_DATA = 0x1234L
        private val lastPayload = AtomicReference<String?>(null)
        private val lastThrowable = AtomicReference<Throwable?>(null)
        @Volatile private var lastUserData = 0L
        @Volatile private var lastThrowableHandle = 0L
        @Volatile private var callbackCount = 0

        @JvmStatic
        fun receiveTraceEvent(userData: Long, throwableHandle: Long, payload: MemorySegment, payloadSize: Long)
        {
            lastUserData = userData
            lastThrowableHandle = throwableHandle
            callbackCount += 1
            lastPayload.set(
                String(
                    payload.reinterpret(payloadSize).toArray(ValueLayout.JAVA_BYTE),
                    StandardCharsets.UTF_8,
                ),
            )
            lastThrowable.set(
                HandleRegistry.lookup(TpipeHandle.fromRaw(throwableHandle))?.target as? Throwable,
            )
        }
    }
}
