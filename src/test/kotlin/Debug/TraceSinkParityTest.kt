package com.TTT.Debug

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

class TraceSinkParityTest
{
    @AfterEach
    fun cleanup()
    {
        runCatching {
            val sinkType = Class.forName("com.TTT.Debug.TraceSink")
            PipeTracer::class.java.getMethod("clearSinks").invoke(PipeTracer)
        }

        PipeTracer.clearTrace("trace-sink-parity-test")
        PipeTracer.disable()
    }

    @Test
    fun namedSinksReceiveEventsAndRemovalDoesNotAlterTraceHistory()
    {
        val sinkType = traceSinkType()
        assertTrue(sinkType.isInterface)
        val firstEvents = mutableListOf<Pair<String, TraceEvent>>()
        val replacementEvents = mutableListOf<Pair<String, TraceEvent>>()
        val register = PipeTracer::class.java.getMethod("registerSink", String::class.java, sinkType)
        val remove = PipeTracer::class.java.getMethod("removeSink", String::class.java)
        val clear = PipeTracer::class.java.getMethod("clearSinks")
        val firstEvent = event(1L)
        val replacementEvent = event(2L)
        val removedEvent = event(3L)
        val clearedEvent = event(4L)

        PipeTracer.clearTrace("trace-sink-parity-test")
        PipeTracer.enable()
        register.invoke(PipeTracer, "capture", sinkProxy(sinkType, firstEvents))
        PipeTracer.addEvent("trace-sink-parity-test", firstEvent)

        register.invoke(PipeTracer, "capture", sinkProxy(sinkType, replacementEvents))
        PipeTracer.addEvent("trace-sink-parity-test", replacementEvent)
        remove.invoke(PipeTracer, "capture")
        PipeTracer.addEvent("trace-sink-parity-test", removedEvent)

        register.invoke(PipeTracer, "capture", sinkProxy(sinkType, replacementEvents))
        clear.invoke(PipeTracer)
        PipeTracer.addEvent("trace-sink-parity-test", clearedEvent)

        assertEquals(listOf("trace-sink-parity-test" to firstEvent), firstEvents)
        assertEquals(listOf("trace-sink-parity-test" to replacementEvent), replacementEvents)
        assertEquals(
            listOf(firstEvent, replacementEvent, removedEvent, clearedEvent),
            PipeTracer.getTrace("trace-sink-parity-test")
        )
    }

    @Test
    fun oneFailingSinkDoesNotPreventOtherSinksOrTraceHistory()
    {
        val sinkType = traceSinkType()
        val delivered = mutableListOf<Pair<String, TraceEvent>>()
        val register = PipeTracer::class.java.getMethod("registerSink", String::class.java, sinkType)
        PipeTracer.clearTrace("trace-sink-parity-test")
        PipeTracer.enable()

        register.invoke(PipeTracer, "failing", sinkProxy(sinkType) { _, _ -> error("sink failure") })
        register.invoke(PipeTracer, "capture", sinkProxy(sinkType, delivered))
        val event = event(5L)
        PipeTracer.addEvent("trace-sink-parity-test", event)

        assertEquals(listOf("trace-sink-parity-test" to event), delivered)
        assertEquals(listOf(event), PipeTracer.getTrace("trace-sink-parity-test"))
    }

    private fun traceSinkType(): Class<*>
    {
        return try
        {
            Class.forName("com.TTT.Debug.TraceSink")
        }

        catch(_: ClassNotFoundException)
        {
            fail("selected-main TraceSink API has not been ported to ABI-Modern")
        }
    }

    private fun sinkProxy(
        sinkType: Class<*>,
        events: MutableList<Pair<String, TraceEvent>>
    ): Any = sinkProxy(sinkType) { traceId, event -> events += traceId to event }

    private fun sinkProxy(
        sinkType: Class<*>,
        onEvent: (String, TraceEvent) -> Unit
    ): Any
    {
        val handler = InvocationHandler { proxy, method, arguments ->
            when(method.name)
            {
                "onEvent" ->
                {
                    onEvent(arguments!![0] as String, arguments[1] as TraceEvent)
                    null
                }

                "toString" -> "TraceSinkParityTestProxy"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === arguments?.get(0)
                else -> null
            }
        }

        return Proxy.newProxyInstance(sinkType.classLoader, arrayOf(sinkType), handler)
    }

    private fun event(timestamp: Long) = TraceEvent(
        timestamp = timestamp,
        pipeId = "pipe",
        pipeName = "Pipe",
        eventType = TraceEventType.PIPE_START,
        phase = TracePhase.INITIALIZATION,
        content = null,
        contextSnapshot = null,
    )
}
