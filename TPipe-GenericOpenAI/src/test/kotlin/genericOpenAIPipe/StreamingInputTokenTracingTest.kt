package genericOpenAIPipe

import com.TTT.Debug.PipeTracer
import com.TTT.Debug.TraceConfig
import com.TTT.Debug.TraceEvent
import com.TTT.Debug.TraceEventType
import com.TTT.Pipe.BinaryContent
import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.Pipe
import genericOpenAIPipe.api.ApiMode
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlin.coroutines.suspendCoroutine

/**
 * Pins the contract that input tokens billed by Anthropic streaming endpoints
 * actually appear in the API_CALL_SUCCESS trace event metadata.
 *
 * Anthropic input usage arrives in `message_start.message.usage`, while
 * cumulative output usage arrives in one or more `message_delta` events.
 * These contract tests pin usage capture and trace metadata on both streaming
 * transports without changing the public SSE event model.
 *
 * They cover wire-level capture and the trace-event surface
 * (`PipeTracer.getTrace(...)` API_CALL_SUCCESS metadata).
 */
class StreamingInputTokenTracingTest
{

    private val tracePipelineId = "streaming-input-token-tracing-test"

    @BeforeEach
    fun enableTracing()
    {
        PipeTracer.enable()
        PipeTracer.startTrace(tracePipelineId)
    }

    @AfterEach
    fun disableTracing()
    {
        PipeTracer.getAllTraces().keys.forEach { PipeTracer.clearTrace(it) }
        PipeTracer.disable()
    }

    //=============================================Direct transport usage capture=================================

    @Test
    fun anthropicStreaming_capturesInputTokensFromMessageStart() = runBlocking<Unit>
    {
        // Wire payload faithfully mirrors an Anthropic /v1/messages stream that
        // reports 137 input tokens in the opening message_start event and
        // 42 output tokens in the closing message_delta. The contract under
        // test: both numbers must reach the API_CALL_SUCCESS metadata emitted
        // by `executeStreamingDirect` after the SSE loop completes.
        val sseBody = buildAnthropicStreamWithInputTokens(inputTokens = 137, outputTokens = 42)

        val (pipe, _) = streamingPipeAnthropic(sseBody)
        try
        {
            val text = pipe.generateTextForTest("hi")
            Assertions.assertEquals("Hello", text, "Streamed text should be 'Hello'")

            val successEvent = singleApiCallSuccessEvent()

            // The provider reported 137 input tokens in message_start.usage;
            // the trace must retain them alongside the final output count.
            Assertions.assertEquals(
                137, readIntMetadata(successEvent, "inputTokens"),
                "API_CALL_SUCCESS.metadata.inputTokens must reflect the 137 tokens " +
                    "Anthropic reported in message_start.message.usage.input_tokens. " +
                    "Actual event: " + successEvent
            )
            Assertions.assertEquals(
                42, readIntMetadata(successEvent, "outputTokens"),
                "API_CALL_SUCCESS.metadata.outputTokens must reflect the 42 tokens " +
                    "Anthropic billed in message_delta.usage.output_tokens."
            )
        }
        finally
        {
            pipe.abortForTest()
        }
    }

    @Test
    fun anthropicStreaming_messageStartInputTokensAreNotOverwrittenByMessageDeltaZero() = runBlocking<Unit>
    {
        // Some Anthropic SDK versions report `input_tokens` only on the
        // opening message_start event and either omit or zero-out the field
        // on message_delta. The trace must capture the FIRST accurate value
        // (137 from message_start) and not be erased by a later
        // input_tokens=0 in message_delta. This pins that the message_start
        // path is the canonical input-token source — it cannot simply be
        // skipped because message_delta also has the field.
        val sseBody = buildString {
            append("event: message_start\n")
            append("""data: {"type":"message_start","message":{"id":"msg_y","type":"message","role":"assistant","usage":{"input_tokens":137,"output_tokens":1}}}""")
            append("\n\n")
            append("event: content_block_delta\n")
            append("""data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Hi"}}""")
            append("\n\n")
            append("event: message_delta\n")
            append("""data: {"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"input_tokens":0,"output_tokens":5}}""")
            append("\n\n")
            append("event: message_stop\n")
            append("""data: {"type":"message_stop"}""")
            append("\n\n")
        }

        val (pipe, _) = streamingPipeAnthropic(sseBody)
        try
        {
            pipe.generateTextForTest("hi")
            val successEvent = singleApiCallSuccessEvent()
            Assertions.assertEquals(
                137, readIntMetadata(successEvent, "inputTokens"),
                "The first accurate input-token value from message_start.message.usage " +
                    "must be carried into the API_CALL_SUCCESS trace metadata."
            )
        }
        finally
        {
            pipe.abortForTest()
        }
    }

    //=============================================Usage metadata consistency====================================

    @Test
    fun anthropicStreaming_totalTokensEqualsInputPlusOutput() = runBlocking<Unit>
    {
        // Targets the `totalTokens` synthesis at the bottom of the streaming
        // path. In executeStreamingDirect at `GenericOpenAIPipe.kt:1526`:
        //
        // `totalTokens` must remain the sum of the provider-reported input
        // and output counts for Anthropic streaming.
        val sseBody = buildAnthropicStreamWithInputTokens(inputTokens = 200, outputTokens = 33)

        val (pipe, _) = streamingPipeAnthropic(sseBody)
        try
        {
            pipe.generateTextForTest("hi")
            val successEvent = singleApiCallSuccessEvent()
            val input = readIntMetadata(successEvent, "inputTokens") ?: -1
            val output = readIntMetadata(successEvent, "outputTokens") ?: -1
            val total = readIntMetadata(successEvent, "totalTokens") ?: -1
            Assertions.assertEquals(
                200, input,
                "inputTokens must be 200 (Anthropic billed 200)."
            )
            Assertions.assertEquals(
                33, output,
                "outputTokens must be 33 (Anthropic billed 33 in message_delta)."
            )
            Assertions.assertEquals(
                233, total,
                "totalTokens must equal inputTokens + outputTokens."
            )
        }

        finally
        {
            pipe.abortForTest()
        }
    }

    /** Ensures the direct transport does not mistake message-start's provisional output count for final usage. */
    @Test
    fun anthropicStreaming_directTransportIgnoresProvisionalMessageStartOutputUsage() = runBlocking<Unit>
    {
        val (pipe, _) = streamingPipeAnthropic(buildAnthropicStreamWithProvisionalStartUsage(inputTokens = 61))
        try
        {
            pipe.generateTextForTest("hi")
            val successEvent = singleApiCallSuccessEvent()
            Assertions.assertEquals(61, readIntMetadata(successEvent, "inputTokens"))
            Assertions.assertEquals(0, readIntMetadata(successEvent, "outputTokens"))
            Assertions.assertEquals(61, readIntMetadata(successEvent, "totalTokens"))
        }

        finally
        {
            pipe.abortForTest()
        }
    }

    /** Proves the direct transport returns on a terminal delta while its response stream remains open. */
    @Test
    fun anthropicStreaming_directTransportStopsAtTerminalDeltaBeforeEof() = runBlocking<Unit>
    {
        val sseBody = buildAnthropicStreamWithProvisionalStartUsage(inputTokens = 61, includeMessageStop = false)
        val heldOpenInput = HeldOpenInputStream(sseBody.toByteArray(Charsets.UTF_8))
        val connectionFactory = HttpStreamingConnectionFactory { _, _, _, _, _ ->
            object : HttpStreamingConnection
            {
                override val responseCode: Int = 200
                override val outputStream = ByteArrayOutputStream()
                override val inputStream: InputStream = heldOpenInput

                override fun disconnect() = heldOpenInput.close()
                override fun close() = heldOpenInput.close()
            }
        }

        val pipe = GenericOpenAIPipe()
            .setApiKey("mock-key")
            .setBaseUrl("https://mock.local/v1")
            .setApiMode(ApiMode.Anthropic)

        pipe.setModel("claude-3-5-sonnet-20241022")
        pipe.setMaxTokens(64)
        pipe.setStreamingEnabled(true)
        pipe.injectStreamingConnectionFactoryForTest(connectionFactory)
        instrumentStreamingPipe(pipe, tracePipelineId)
        pipe.initForTest()

        val completed = CountDownLatch(1)
        val result = AtomicReference<String?>()
        val failure = AtomicReference<Throwable?>()
        val worker = Thread({
            try
            {
                result.set(runBlocking { pipe.generateTextForTest("hi") })
            }

            catch(error: Throwable)
            {
                failure.set(error)
            }

            finally
            {
                completed.countDown()
            }
        }, "anthropic-direct-held-open-stream-test").apply {
            isDaemon = true
            start()
        }

        try
        {
            Assertions.assertTrue(
                completed.await(3, TimeUnit.SECONDS),
                "The direct Anthropic transport should return at terminal message_delta without waiting for EOF."
            )
            failure.get()?.let { throw AssertionError("The held-open direct stream failed unexpectedly.", it) }
            Assertions.assertEquals("Hello", result.get())

            val successEvent = singleApiCallSuccessEvent()
            Assertions.assertEquals(61, readIntMetadata(successEvent, "inputTokens"))
            Assertions.assertEquals(0, readIntMetadata(successEvent, "outputTokens"))
            Assertions.assertEquals(61, readIntMetadata(successEvent, "totalTokens"))
        }

        finally
        {
            heldOpenInput.close()
            worker.join(3000)
            pipe.abortForTest()
            Assertions.assertFalse(worker.isAlive, "The held-open direct-stream worker must be released during cleanup.")
        }
    }

    /** Ensures each later positive cumulative input usage count replaces the earlier count. */
    @Test
    fun anthropicStreaming_directTransportUsesLatestPositiveCumulativeInputUsage() = runBlocking<Unit>
    {
        val sseBody = buildAnthropicStreamWithInputTokens(
            inputTokens = 2679,
            outputTokens = 17,
            intermediateInputTokens = 5000,
            finalInputTokens = 10682
        )
        val (pipe, _) = streamingPipeAnthropic(sseBody)
        try
        {
            pipe.generateTextForTest("hi")
            val successEvent = singleApiCallSuccessEvent()
            Assertions.assertEquals(10682, readIntMetadata(successEvent, "inputTokens"))
            Assertions.assertEquals(17, readIntMetadata(successEvent, "outputTokens"))
            Assertions.assertEquals(10699, readIntMetadata(successEvent, "totalTokens"))
        }

        finally
        {
            pipe.abortForTest()
        }
    }

    /** Ensures Ktor accumulates cumulative usage and keeps the latest positive input count. */
    @Test
    fun anthropicStreamingKtor_multimodalPathCapturesProviderTokenUsage() = runBlocking<Unit>
    {
        val sseBody = buildAnthropicStreamWithInputTokens(
            inputTokens = 2679,
            outputTokens = 17,
            intermediateInputTokens = 5000,
            finalInputTokens = 10682
        )
        val httpClient = HttpClient(MockEngine { _ ->
            respond(
                content = sseBody,
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Text.EventStream.toString())
            )
        })
        val pipe = GenericOpenAIPipe()
            .setApiKey("mock-key")
            .setBaseUrl("https://mock.local/v1")
            .setApiMode(ApiMode.Anthropic)

        pipe.setModel("claude-3-5-sonnet-20241022")
        pipe.setMaxTokens(64)
        pipe.setStreamingEnabled(true)
        pipe.injectHttpClientForTest(httpClient)
        pipe.injectStreamingConnectionFactoryForTest(MockStreamingConnectionFactory(responseBodySupplier = { sseBody }))
        instrumentStreamingPipe(pipe, tracePipelineId)
        pipe.initForTest()

        try
        {
            val result = pipe.generateContent(
                MultimodalContent(
                    text = "hi",
                    binaryContent = mutableListOf(
                        BinaryContent.Base64String(data = "AQID", mimeType = "image/png")
                    )
                )
            )
            Assertions.assertEquals("Hello", result.text)

            val successEvent = singleApiCallSuccessEvent()
            Assertions.assertEquals(10682, readIntMetadata(successEvent, "inputTokens"))
            Assertions.assertEquals(17, readIntMetadata(successEvent, "outputTokens"))
            Assertions.assertEquals(10699, readIntMetadata(successEvent, "totalTokens"))
        }

        finally
        {
            pipe.abortForTest()
            httpClient.close()
        }
    }

    /** Proves the Ktor channel loop returns on a terminal delta before its open channel reaches EOF. */
    @Test
    fun anthropicStreamingKtor_stopsAtTerminalDeltaBeforeEof() = runBlocking<Unit>
    {
        val sseBody = buildAnthropicStreamWithProvisionalStartUsage(inputTokens = 61, includeMessageStop = false)
        val responseChannel = ByteChannel(autoFlush = true)
        responseChannel.writeStringUtf8(sseBody)
        responseChannel.flush()
        Assertions.assertFalse(responseChannel.isClosedForRead, "The mock response channel must remain open during the request.")
        val pipe = GenericOpenAIPipe()
            .setApiKey("mock-key")
            .setBaseUrl("https://mock.local/v1")
            .setApiMode(ApiMode.Anthropic)

        pipe.setModel("claude-3-5-sonnet-20241022")
        pipe.setMaxTokens(64)
        pipe.setStreamingEnabled(true)
        instrumentStreamingPipe(pipe, tracePipelineId)
        pipe.initForTest()

        try
        {
            val textBuilder = StringBuilder()
            withTimeout(3_000)
            {
                invokeAnthropicKtorStreamHandler(pipe, responseChannel, textBuilder)
            }

            Assertions.assertEquals("Hello", textBuilder.toString())
            Assertions.assertFalse(responseChannel.isClosedForRead, "The handler must finish before channel EOF.")
        }

        finally
        {
            responseChannel.cancel(IllegalStateException("Test completed."))
            pipe.abortForTest()
        }
    }

    //=============================================Sanity: Responses path already works=================================

    @Test
    fun openAiResponsesStreaming_inputTokensAlreadyFlowThrough() = runBlocking<Unit>
    {
        // Sanity pin: the OpenAIResponses-mode streaming path is already
        // correct (it captures usage.inputTokens from `response.completed`).
        // This test MUST keep passing through any future refactor — if it
        // starts failing, the Responses path regressed.
        val sseBody = """
event: response.created
data: {"type":"response.created","response":{"id":"resp_p","status":"in_progress","model":"MiniMax-M2.7"}}

event: response.output_text.delta
data: {"type":"response.output_text.delta","item_id":"msg_p","output_index":0,"content_index":0,"delta":"Hi"}

event: response.completed
data: {"type":"response.completed","response":{"id":"resp_p","status":"completed","model":"MiniMax-M2.7","usage":{"input_tokens":99,"output_tokens":7,"total_tokens":106}}}

""".trimIndent()

        val (pipe, _) = streamingPipeOpenAIResponses(sseBody)
        try
        {
            pipe.generateTextForTest("hi")
            val successEvent = singleApiCallSuccessEvent()
            Assertions.assertEquals(99, readIntMetadata(successEvent, "inputTokens"))
            Assertions.assertEquals(7, readIntMetadata(successEvent, "outputTokens"))
        }
        finally
        {
            pipe.abortForTest()
        }
    }

    //=============================================Helpers==========================================================

    /**
     * Reproduces the `streamingPipe` helper from OpenAIResponsesPipeDispatchTest
     * but wired for ApiMode.Anthropic. Drives the `executeStreamingDirect`
     * code path via the existing `MockStreamingConnectionFactory` seam. The
     * SseParser parity for Anthropic is already pinned by the existing
     * AnthropicStreamingDispatchTest, so this test stays focused on
     * token-capture semantics rather than parser correctness.
     */
    private suspend fun streamingPipeAnthropic(sseBody: String): Pair<GenericOpenAIPipe, MockStreamingConnectionFactory>
    {
        val factory = MockStreamingConnectionFactory(responseBodySupplier = { sseBody })

        val pipe = GenericOpenAIPipe()
            .setApiKey("mock-key")
            .setBaseUrl("https://mock.local/v1")
            .setApiMode(ApiMode.Anthropic)

        pipe.setModel("claude-3-5-sonnet-20241022")
        pipe.setMaxTokens(64)
        pipe.setStreamingEnabled(true)
        pipe.injectStreamingConnectionFactoryForTest(factory)

        instrumentStreamingPipe(pipe, tracePipelineId)
        pipe.initForTest()
        return pipe to factory
    }

    /**
     * Same shape as [streamingPipeAnthropic] but for OpenAIResponses — used
     * by the sanity test that already passes and pins the unaffected path.
     */
    private suspend fun streamingPipeOpenAIResponses(sseBody: String): Pair<GenericOpenAIPipe, MockStreamingConnectionFactory>
    {
        val factory = MockStreamingConnectionFactory(responseBodySupplier = { sseBody })

        val pipe = GenericOpenAIPipe()
            .setApiKey("mock-key")
            .setBaseUrl("https://mock.local/v1")
            .setApiMode(ApiMode.OpenAIResponses)

        pipe.setModel("MiniMax-M2.7")
        pipe.setMaxTokens(64)
        pipe.setStreamingEnabled(true)
        pipe.injectStreamingConnectionFactoryForTest(factory)

        instrumentStreamingPipe(pipe, tracePipelineId)
        pipe.initForTest()
        return pipe to factory
    }

    /**
     * Build a minimal Anthropic SSE body that carries [inputTokens] on the
     * opening message_start, then optionally updates cumulative input usage
     * with [intermediateInputTokens] and [finalInputTokens].
     * The streamed text is "Hello" so the assertion target is obvious.
     */
    private fun buildAnthropicStreamWithInputTokens(
        inputTokens: Int,
        outputTokens: Int,
        intermediateInputTokens: Int? = null,
        finalInputTokens: Int? = null
    ): String = buildString {
        val intermediateInputField = intermediateInputTokens?.let { "\"input_tokens\":$it," } ?: ""
        val finalInputField = finalInputTokens?.let { "\"input_tokens\":$it," } ?: ""
        append("event: message_start\n")
        append("""data: {"type":"message_start","message":{"id":"msg_a","type":"message","role":"assistant","usage":{"input_tokens":$inputTokens,"output_tokens":1}}}""")
        append("\n\n")
        append("event: content_block_start\n")
        append("""data: {"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""")
        append("\n\n")
        append("event: content_block_delta\n")
        append("""data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Hello"}}""")
        append("\n\n")
        append("event: content_block_stop\n")
        append("""data: {"type":"content_block_stop","index":0}""")
        append("\n\n")
        append("event: message_delta\n")
        append("""data: {"type":"message_delta","delta":{"stop_reason":null},"usage":{$intermediateInputField"output_tokens":9}}""")
        append("\n\n")
        append("event: message_delta\n")
        append("""data: {"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{$finalInputField"output_tokens":$outputTokens}}""")
        append("\n\n")
        append("event: message_stop\n")
        append("""data: {"type":"message_stop"}""")
        append("\n\n")
    }

    /**
     * Builds a stream whose message-start output count is provisional and whose
     * terminal message delta has no final usage block.
     */
    private fun buildAnthropicStreamWithProvisionalStartUsage(
        inputTokens: Int,
        includeMessageStop: Boolean = true
    ): String = buildString {
        append("event: message_start\n")
        append("""data: {"type":"message_start","message":{"id":"msg_usage","type":"message","role":"assistant","usage":{"input_tokens":$inputTokens,"output_tokens":1}}}""")
        append("\n\n")
        append("event: content_block_start\n")
        append("""data: {"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""")
        append("\n\n")
        append("event: content_block_delta\n")
        append("""data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Hello"}}""")
        append("\n\n")
        append("event: content_block_stop\n")
        append("""data: {"type":"content_block_stop","index":0}""")
        append("\n\n")
        append("event: message_delta\n")
        append("""data: {"type":"message_delta","delta":{"stop_reason":"end_turn"}}""")
        append("\n\n")
        if(includeMessageStop)
        {
            append("event: message_stop\n")
            append("""data: {"type":"message_stop"}""")
            append("\n\n")
        }
    }

    /**
     * Input stream that supplies a finite SSE prefix but keeps reads at EOF
     * blocked until the test closes it, modeling a peer that leaves its socket open.
     */
    private class HeldOpenInputStream(body: ByteArray) : InputStream()
    {
        private val bodyStream = ByteArrayInputStream(body)
        private val allowEof = CountDownLatch(1)

        override fun read(): Int = awaitEof(bodyStream.read())

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            awaitEof(bodyStream.read(buffer, offset, length))

        override fun close()
        {
            allowEof.countDown()
        }

        private fun awaitEof(readResult: Int): Int
        {
            if(readResult >= 0)
            {
                return readResult
            }

            allowEof.await()
            return -1
        }
    }

    /** Invokes the private Ktor channel loop without widening its production visibility for tests. */
    private suspend fun invokeAnthropicKtorStreamHandler(
        pipe: GenericOpenAIPipe,
        channel: ByteReadChannel,
        textBuilder: StringBuilder
    )
    {
        val method = GenericOpenAIPipe::class.java.getDeclaredMethod(
            "executeStreamingAnthropic",
            ByteReadChannel::class.java,
            StringBuilder::class.java,
            StringBuilder::class.java,
            Continuation::class.java
        )
        method.isAccessible = true

        suspendCoroutine<Unit> { continuation ->
            try
            {
                val result = method.invoke(pipe, channel, textBuilder, StringBuilder(), continuation)
                if(result !== COROUTINE_SUSPENDED)
                {
                    continuation.resumeWith(Result.success(Unit))
                }
            }

            catch(error: InvocationTargetException)
            {
                continuation.resumeWith(Result.failure(error.targetException))
            }

            catch(error: Throwable)
            {
                continuation.resumeWith(Result.failure(error))
            }
        }
    }

    /**
     * Wire tracing on the pipe with the test pipeline id. Mirrors
     * `TracingTestSupport.instrumentPipeForTracing` without the HTML output
     * to disk — these are contract-pinning tests, not live LLM tests, so
     * the trace artifact on disk is noise.
     */
    private fun instrumentStreamingPipe(pipe: Pipe, pipelineId: String)
    {
        val traceConfig = TraceConfig(
            enabled = true,
            includeMetadata = true
        )
        pipe.enableTracing(traceConfig)
        pipe.addTraceId(pipelineId)
    }

    /**
     * Find the single API_CALL_SUCCESS event in the recorded trace and
     * return it. Fails if there isn't exactly one.
     */
    private fun singleApiCallSuccessEvent(): TraceEvent
    {
        val events = PipeTracer.getTrace(tracePipelineId)
        val successEvents = events.filter { it.eventType == TraceEventType.API_CALL_SUCCESS }
        Assertions.assertEquals(
            1, successEvents.size,
            "Expected exactly one API_CALL_SUCCESS event for pipelineId=$tracePipelineId, " +
                "got ${successEvents.size}. All events: " +
                events.joinToString { "${it.eventType}@${it.timestamp}" }
        )
        return successEvents.first()
    }

    /**
     * Read an Int metadata field from a trace event, returning it as a
     * nullable Int. Mirrors TraceVisualizer's `readTokenField` logic — the
     * trace metadata Map can store numbers as Int, Long, or as a String,
     * depending on which code path wrote it.
     */
    private fun readIntMetadata(event: TraceEvent, key: String): Int?
    {
        val raw = event.metadata[key] ?: return null
        return when (raw)
        {
            is Int -> raw
            is Long -> raw.toInt()
            is Number -> raw.toInt()
            is String -> raw.toIntOrNull()
            else -> raw.toString().toIntOrNull()
        }
    }
}
