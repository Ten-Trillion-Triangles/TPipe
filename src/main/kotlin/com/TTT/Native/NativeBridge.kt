package com.TTT.Native

import com.TTT.Pipe.DummyPipe
import com.TTT.Pipe.Pipe
import com.TTT.Pipeline.Pipeline
import kotlinx.coroutines.runBlocking

/**
 * The Kotlin-side shim layer. The Java-side [com.TTT.Native.TPipeBootstrap] @CEntryPoint
 * declarations call into this class; this class then calls into the real TPipe API.
 *
 * The split is intentional:
 *  - The Java side is small and uses only Java types and annotations. It is the
 *    surface that GraalVM's @CEntryPoint processor sees.
 *  - The Kotlin side uses value classes, sealed classes, suspend functions, and the
 *    full TPipe API. It is the implementation.
 *
 * Methods on this class are grouped by feature group. Each method has a `TpipeHandle`
 * as its first argument (the object being operated on) and returns an `Int` (the
 * `TPipe_ErrorCode` value, 0 for OK, negative for error). Additional out-params and
 * result objects flow through the method signature.
 *
 * The class is stateless; all state lives in [TpipeNative], [HandleRegistry], and
 * [CallbackRegistry]. The methods are safe to call from multiple threads as long as
 * no two threads operate on the same handle simultaneously.
 *
 * ## Cycle 1 limitations
 *
 * - Pipes are instantiated as [DummyPipe] (a no-op test pipe). Real provider pipes
 *   (Bedrock, Ollama, OpenRouter, GenericOpenAI) are cycle 2+ — they require
 *   additional wiring through TPipe's provider module system.
 * - The bridge does not support adding a Pipeline as a child of another Pipeline.
 *   The current main `Pipeline.add(pipe: Pipe)` signature only takes Pipes. Nested
 *   pipelines land in cycle 2 once the @CEntryPoint surface is broadened to handle
 *   the multimodal content path.
 */
object NativeBridge {
    //============================================= Feature gate =========================================

    /**
     * Returns 0 if the feature is enabled, -7 (TPIPE_ERR_FEATURE_DISABLED) if not.
     * The C-side shims use this as a one-liner: `if (NativeBridge.requirePipe() != 0) return -7;`
     */
    fun requirePipe(): Int = if (TpipeAbiFeature.PIPE) 0 else -7
    fun requirePipeline(): Int = if (TpipeAbiFeature.PIPELINE) 0 else -7

    //============================================= Pipe =====================================================================

    /**
     * Create a Pipe with default settings. Cycle 1 uses [DummyPipe] as the concrete
     * subclass because the real provider modules (Bedrock, Ollama, etc.) are
     * external and not yet wired through the ABI. Cycle 2 introduces a
     * `TPipe_Pipe_createWithProvider` that lets the host pick a provider.
     */
    @JvmName("createPipe")
    fun createPipe(): TpipeHandle {
        if (TpipeAbiFeature.PIPE.not()) return TpipeHandle.NULL
        val pipe = DummyPipe()
        return HandleRegistry.allocate(HandleKind.PIPE, pipe)
    }

    /** Release a Pipe. Returns 0 on success, -2 if the handle is invalid. */
    @JvmName("releasePipe")
    fun releasePipe(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        PipeResultStash.remove(entry.target as Pipe)
        HandleRegistry.release(handle)
        return 0
    }

    /** Set the pipe's name (the `pipeName` property). */
    @JvmName("pipeSetName")
    fun pipeSetName(handle: TpipeHandle, name: String): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as Pipe
        pipe.pipeName = name
        return 0
    }

    /**
     * Read the pipe's name into a host buffer.
     * See `graalvm-abi-symbol-export.md` for the buffer/size protocol.
     */
    @JvmName("pipeGetName")
    fun pipeGetName(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as Pipe
        return copyStringOut(pipe.pipeName, buffer, bufferSize)
    }

    @JvmName("pipeSetSystemPrompt")
    fun pipeSetSystemPrompt(handle: TpipeHandle, prompt: String): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as Pipe
        pipe.setSystemPrompt(prompt)
        return 0
    }

    @JvmName("pipeGetSystemPrompt")
    fun pipeGetSystemPrompt(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as Pipe
        return copyStringOut(pipe.getSystemPromptText(), buffer, bufferSize)
    }

    @JvmName("pipeSetUserPrompt")
    fun pipeSetUserPrompt(handle: TpipeHandle, prompt: String): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as Pipe
        pipe.setUserPrompt(prompt)
        return 0
    }

    /**
     * Execute the pipe synchronously. Returns 0 on success. The user prompt must
     * already be set; the result text is retrievable via [pipeGetResultText].
     *
     * Cycle-1 implementation: wraps the suspend `pipe.execute(...)` call in
     * `runBlocking`. The DummyPipe returns a placeholder string, so cycle-1 execute
     * always succeeds; real provider integration is cycle 2.
     */
    @JvmName("pipeExecute")
    fun pipeExecute(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as Pipe
        return try {
            val prompt = pipe.userPromptForBridge()
            val result = runBlocking { pipe.execute(prompt) }
            PipeResultStash.put(pipe, result)
            0
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            -200 // TPIPE_ERR_PIPE_EXECUTION_FAILED
        }
    }

    /** Read the most recent execute() result text into a host buffer. */
    @JvmName("pipeGetResultText")
    fun pipeGetResultText(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as Pipe
        val text = PipeResultStash.get(pipe) ?: ""
        return copyStringOut(text, buffer, bufferSize)
    }

    //============================================= Pipeline =====================================================================

    @JvmName("createPipeline")
    fun createPipeline(): TpipeHandle {
        if (TpipeAbiFeature.PIPELINE.not()) return TpipeHandle.NULL
        val pipeline = Pipeline()
        return HandleRegistry.allocate(HandleKind.PIPELINE, pipeline)
    }

    @JvmName("releasePipeline")
    fun releasePipeline(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        PipelineResultStash.remove(entry.target as Pipeline)
        HandleRegistry.release(handle)
        return 0
    }

    @JvmName("pipelineSetName")
    fun pipelineSetName(handle: TpipeHandle, name: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val pipeline = entry.target as Pipeline
        pipeline.pipelineName = name
        return 0
    }

    @JvmName("pipelineGetName")
    fun pipelineGetName(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val pipeline = entry.target as Pipeline
        return copyStringOut(pipeline.pipelineName, buffer, bufferSize)
    }

    /**
     * Add a pipe to the end of the pipeline. The pipe handle must be a valid PIPE
     * handle. Returns 0 on success.
     */
    @JvmName("pipelineAddPipe")
    fun pipelineAddPipe(pipelineHandle: TpipeHandle, pipeHandle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val pipelineEntry = TpipeNative.resolveHandle(pipelineHandle, HandleKind.PIPELINE) ?: return -2
        val pipeEntry = TpipeNative.resolveHandle(pipeHandle, HandleKind.PIPE) ?: return -2
        val pipeline = pipelineEntry.target as Pipeline
        val pipe = pipeEntry.target as Pipe
        pipeline.add(pipe)
        return 0
    }

    /**
     * Execute the pipeline. Cycle 1 just runs the inner pipeline.
     */
    @JvmName("pipelineExecute")
    fun pipelineExecute(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val pipeline = entry.target as Pipeline
        return try {
            val result = runBlocking { pipeline.execute("") }
            PipelineResultStash.put(pipeline, result)
            0
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            -201 // TPIPE_ERR_PIPELINE_EXECUTION_FAILED
        }
    }

    @JvmName("pipelineGetResultText")
    fun pipelineGetResultText(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val pipeline = entry.target as Pipeline
        val text = PipelineResultStash.get(pipeline) ?: ""
        return copyStringOut(text, buffer, bufferSize)
    }

    //============================================= Internal helpers =====================================================================

    /**
     * Copy a Kotlin string into a host buffer using the size-query protocol.
     * If `buffer` is null, sets `bufferSize[0]` to the required size and returns 0.
     * If `buffer` is non-null and too small, sets `bufferSize[0]` to the required size
     * and returns -4 (TPIPE_ERR_BUFFER_TOO_SMALL).
     * If `buffer` is non-null and large enough, copies the UTF-8 bytes and returns 0.
     */
    private fun copyStringOut(value: String, buffer: ByteArray?, bufferSize: IntArray): Int {
        val bytes = value.toByteArray(Charsets.UTF_8)
        val required = bytes.size + 1 // include null terminator
        bufferSize[0] = required
        if (buffer == null) return 0
        if (buffer.size < required) return -4
        System.arraycopy(bytes, 0, buffer, 0, bytes.size)
        buffer[bytes.size] = 0
        return 0
    }
}

/**
 * Read the current user prompt text from a Pipe. The `userPrompt` field is
 * `protected` in Pipe.kt, so we expose this small bridge extension to read it
 * without reflection.
 */
private fun Pipe.userPromptForBridge(): String = getUserPromptForBridge()

private fun Pipe.getUserPromptForBridge(): String {
    // Reflection-free access: userPrompt is the field set by setUserPrompt.
    // We read it via reflection in cycle 1 because the field is protected and
    // there is no public getter. Cycle 2 adds a public getter to Pipe.kt and
    // we drop the reflection.
    val field = Pipe::class.java.getDeclaredField("userPrompt")
    field.isAccessible = true
    return (field.get(this) as? String) ?: ""
}

/**
 * Stash for per-pipe execute() result text. Kept separate from the Pipe's own
 * state because the result is normally consumed by the next pipe in a pipeline;
 * the C side wants to read it back explicitly.
 */
private object PipeResultStash {
    private val map = java.util.concurrent.ConcurrentHashMap<Pipe, String>()
    fun put(pipe: Pipe, text: String) { map[pipe] = text }
    fun get(pipe: Pipe): String? = map[pipe]
    fun remove(pipe: Pipe) { map.remove(pipe) }
}

private object PipelineResultStash {
    private val map = java.util.concurrent.ConcurrentHashMap<Pipeline, String>()
    fun put(pipeline: Pipeline, text: String) { map[pipeline] = text }
    fun get(pipeline: Pipeline): String? = map[pipeline]
    fun remove(pipeline: Pipeline) { map.remove(pipeline) }
}
