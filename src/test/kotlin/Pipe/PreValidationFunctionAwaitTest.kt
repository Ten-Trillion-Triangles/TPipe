package com.TTT.Pipe

import com.TTT.Context.ContextWindow
import com.TTT.Debug.PipeTracer
import com.TTT.Debug.TraceConfig
import com.TTT.Debug.TraceDetailLevel
import com.TTT.Debug.TraceEventType
import com.TTT.Debug.TracePhase
import com.TTT.Util.deepCopy
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Regression tests ensuring [Pipe.preValidationFunction] is always awaited and its returned
 * [ContextWindow] is always applied regardless of [Pipe.tracingEnabled], and that tracing
 * records the post-validation context snapshot.
 */
class PreValidationFunctionAwaitTest
{
    private class StubPipe(
        private val onGenerate: suspend (MultimodalContent, ContextWindow) -> MultimodalContent
    ) : Pipe()
    {
        fun currentContextWindow(): ContextWindow = contextWindow

        override suspend fun generateText(promptInjector: String): String = ""

        override suspend fun generateContent(content: MultimodalContent): MultimodalContent
        {
            return onGenerate(content, contextWindow)
        }

        override fun truncateModuleContext(): Pipe = this
    }

    @Test
    fun preValidationFunctionAwaitedAndAppliedWhenTracingDisabled() = runBlocking {
        val events = mutableListOf<String>()
        var contextSeenInGenerate: ContextWindow? = null

        val pipe = StubPipe { _, ctx ->
            events.add("generateStart")
            contextSeenInGenerate = ctx.deepCopy()
            MultimodalContent(text = "done")
        }

        pipe.preValidationFunction = { ctx, _ ->
            events.add("preValStart")
            delay(100)
            events.add("preValEnd")
            val updated = ctx.deepCopy()
            updated.addLoreBookEntry("marker", "fromPreValidation")
            updated
        }

        pipe.disableTracing()
        pipe.execute(MultimodalContent(text = "hello"))

        assertEquals(listOf("preValStart", "preValEnd", "generateStart"), events)
        assertTrue(
            contextSeenInGenerate?.loreBookKeys?.containsKey("marker") == true,
            "Expected preValidationFunction result to be visible inside generateContent when tracingEnabled=false"
        )
        assertTrue(
            pipe.currentContextWindow().loreBookKeys.containsKey("marker"),
            "Expected preValidationFunction result to be applied to contextWindow when tracingEnabled=false"
        )
    }

    @Test
    fun preValidationFunctionAwaitedAndTraceCapturesUpdatedContextWhenTracingEnabled() = runBlocking {
        val events = mutableListOf<String>()
        var contextSeenInGenerate: ContextWindow? = null
        val traceId = "pre-val-await-${UUID.randomUUID()}"

        PipeTracer.enable()
        PipeTracer.startTrace(traceId)
        try {
            val pipe = StubPipe { _, ctx ->
                events.add("generateStart")
                contextSeenInGenerate = ctx.deepCopy()
                MultimodalContent(text = "done")
            }

            pipe.preValidationFunction = { ctx, _ ->
                events.add("preValStart")
                delay(100)
                events.add("preValEnd")
                val updated = ctx.deepCopy()
                updated.addLoreBookEntry("marker", "fromPreValidation")
                updated
            }

            pipe.enableTracing(TraceConfig(enabled = true, detailLevel = TraceDetailLevel.VERBOSE, includeMetadata = true))
            pipe.addTraceId(traceId)
            pipe.execute(MultimodalContent(text = "hello"))

            assertEquals(listOf("preValStart", "preValEnd", "generateStart"), events)
            assertTrue(
                contextSeenInGenerate?.loreBookKeys?.containsKey("marker") == true,
                "Expected preValidationFunction result to be visible inside generateContent when tracingEnabled=true"
            )
            assertTrue(
                pipe.currentContextWindow().loreBookKeys.containsKey("marker"),
                "Expected preValidationFunction result to be applied to contextWindow when tracingEnabled=true"
            )

            val successEvent = PipeTracer.getTrace(traceId).firstOrNull {
                it.eventType == TraceEventType.VALIDATION_SUCCESS && it.phase == TracePhase.PRE_VALIDATION
            }

            assertNotNull(successEvent, "Expected PRE_VALIDATION VALIDATION_SUCCESS trace event")
            val tracedContextJson = successEvent.metadata["contextWindow"]?.toString().orEmpty()
            assertTrue(
                tracedContextJson.contains("fromPreValidation"),
                "Expected VALIDATION_SUCCESS trace metadata to capture post-validation contextWindow, got: $tracedContextJson"
            )
        }
        finally
        {
            PipeTracer.clearTrace(traceId)
            PipeTracer.disable()
        }
    }
}
