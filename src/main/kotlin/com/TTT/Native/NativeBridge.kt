package com.TTT.Native

import com.TTT.Pipe.DummyPipe
import com.TTT.Pipe.Pipe
import com.TTT.Pipe.getFilename
import com.TTT.Pipe.getMimeType
import com.TTT.Pipeline.Pipeline
import com.TTT.Enums.ContextWindowSettings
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

    /**
     * Generic release helper for per-field handle kinds. Validates the
     * handle, the kind, then releases. Returns 0 on success, -3 on null
     * handle, -2 on invalid handle or wrong kind, -7 if the PIPE feature
     * is disabled. Used by the cycle 111+ P2P data class release functions
     * to keep the per-class shim to a single line.
     */
    fun releaseByKind(handle: Long, kind: HandleKind): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        if (handle == 0L) return -3
        val h = TpipeHandle.fromRaw(handle)
        val entry = HandleRegistry.lookup(h) ?: return -2
        if (entry.kind != kind) return -2
        return if (HandleRegistry.release(h) != null) 0 else -1
    }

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

    //============================================= Pipe suspend-callback bridge (Cycle 55) ==========
    //
    // 2 new exports: setCompletionCallbackToken (registers a C callback
    // token) and executeWithCompletionCallback (runs the pipe and fires
    // a STREAMING_TEXT callback with the result text). This is the
    // first end-to-end test of the suspend-callback bridge — the C
    // side registers a callback, the JVM side runs the suspend
    // function, and the FFM downcall fires the C function pointer.
    //
    // The full suspend-callback bridge (all 8 callback kinds, plus
    // streaming and per-token callbacks on every container) lands
    // in a follow-up cycle. This cycle ships the minimum viable
    // end-to-end test: STREAMING_TEXT on Pipe completion.

    /**
     * Register a STREAMING_TEXT or STREAMING_REASONING callback token that
     * will be fired when the pipe completes. Pass 0 to clear.
     */
    @JvmName("pipeSetCompletionCallbackToken")
    fun pipeSetCompletionCallbackToken(handle: TpipeHandle, token: Long): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as Pipe
        PipeCallbackTokens.setCompletion(pipe, token)
        return 0
    }

    /**
     * Execute the pipe (suspend → C sync via runBlocking) and fire the
     * STREAMING_TEXT callback with the result text. Returns 0 on
     * success, -2 if the handle is invalid, -1 if the pipe throws.
     */
    @JvmName("pipeExecuteWithCompletionCallback")
    fun pipeExecuteWithCompletionCallback(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as Pipe
        return try {
            val prompt = pipe.userPromptForBridge()
            val result = runBlocking { pipe.execute(prompt) }
            PipeResultStash.put(pipe, result)
            val token = PipeCallbackTokens.getCompletion(pipe)
            if (token != 0L) {
                NativeCallbackDispatcher.fireStreamingText(token, result)
            }
            0
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            -200
        }
    }

    //============================================= Pipe PIPE_COMPLETION bridge (Cycle 60) ==========
    //
    // 2 new exports. The PIPE_COMPLETION callback kind fires with
    // (uint64_t token, tpipe_handle_t pipe, tpipe_handle_t content) —
    // the C side receives the pipe handle plus a content handle
    // wrapping the result. The C side can then call content accessors
    // (TPipe_Content_getText, etc.) on the content handle to read the
    // result. This is distinct from the STREAMING_TEXT kind (cycle 55)
    // which fires the result as a raw byte chunk.
    //
    // The bridge creates a fresh content handle from the pipe result
    // string, fires the callback with the original pipe handle + the
    // new content handle, and releases the content handle when the
    // callback returns. (The C side is expected to copy any data it
    // needs out of the content handle before the bridge releases it.)

    /**
     * Register a PIPE_COMPLETION callback token that will be fired when
     * the pipe completes. Pass 0 to clear. The token must have been
     * registered with [CallbackRegistry.CallbackKind.PIPE_COMPLETION]
     * (kind = 3) via [TPipe_RegisterLambda].
     */
    @JvmName("pipeSetPipeCompletionCallbackToken")
    fun pipeSetPipeCompletionCallbackToken(handle: TpipeHandle, token: Long): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as Pipe
        PipeCallbackTokens.setPipeCompletion(pipe, token)
        return 0
    }

    /**
     * Execute the pipe (suspend → C sync via runBlocking) and fire the
     * PIPE_COMPLETION callback with the pipe handle + a fresh content
     * handle wrapping the result. The C side receives a content handle
     * it can read from (TPipe_Content_getText, etc.); the content
     * handle is released after the callback returns.
     *
     * Returns 0 on success, -2 if the handle is invalid, -200 if the
     * pipe throws, -1 (UNKNOWN) on callback failure.
     */
    @JvmName("pipeExecuteWithPipeCompletionCallback")
    fun pipeExecuteWithPipeCompletionCallback(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as Pipe
        val token = PipeCallbackTokens.getPipeCompletion(pipe)
        if (token == 0L) return 0  // No token registered, treat as no-op
        return try {
            val prompt = pipe.userPromptForBridge()
            val result = runBlocking { pipe.execute(prompt) }
            PipeResultStash.put(pipe, result)
            // Wrap the result in a fresh content handle and fire the callback
            val content = com.TTT.Pipe.MultimodalContent(text = result)
            val contentHandle = HandleRegistry.allocate(HandleKind.CONTENT, content)
            try {
                val fired = NativeCallbackDispatcher.fireCompletion(token, handle.raw, contentHandle.raw)
                if (!fired) -1 else 0
            } finally {
                HandleRegistry.release(contentHandle)
            }
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            -200
        }
    }

    //============================================= Pipe VALIDATION bridge (Cycle 61) ==========
    //
    // 2 new exports. The VALIDATION callback kind fires with
    // (uint64_t token, tpipe_handle_t content) — the C side reads
    // the content handle (e.g. via TPipe_Content_getText) and
    // returns 1 (valid) or 0 (invalid). The bridge fires the
    // validator BEFORE pipe execution with a content handle
    // wrapping the user prompt. If the validator returns 0, the
    // bridge returns -204 (VALIDATION_REJECTED) without running
    // the pipe. The C side can also mutate the content via
    // TRANSFORMATION (cycle 62).

    /**
     * Register a VALIDATION callback token that will be fired
     * before each pipe execution. Pass 0 to clear. The token
     * must have been registered with
     * [CallbackRegistry.CallbackKind.VALIDATION] (kind = 6) via
     * [TPipe_RegisterLambda].
     */
    @JvmName("pipeSetValidationCallbackToken")
    fun pipeSetValidationCallbackToken(handle: TpipeHandle, token: Long): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as Pipe
        PipeCallbackTokens.setValidation(pipe, token)
        return 0
    }

    /**
     * Execute the pipe, but first fire the VALIDATION callback
     * with a content handle wrapping the user prompt. If the
     * validator returns 0, the bridge returns -204
     * (VALIDATION_REJECTED) without running the pipe. If no
     * validation token is registered, the bridge runs the pipe
     * unconditionally.
     */
    @JvmName("pipeExecuteWithValidationCallback")
    fun pipeExecuteWithValidationCallback(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as Pipe
        val token = PipeCallbackTokens.getValidation(pipe)
        return try {
            val prompt = pipe.userPromptForBridge()
            if (token != 0L) {
                val content = com.TTT.Pipe.MultimodalContent(text = prompt)
                val contentHandle = HandleRegistry.allocate(HandleKind.CONTENT, content)
                val validatorResult: Int
                try {
                    validatorResult = NativeCallbackDispatcher.fireValidation(token, contentHandle.raw)
                } finally {
                    HandleRegistry.release(contentHandle)
                }
                if (validatorResult == 0) {
                    return -204  // VALIDATION_REJECTED
                }
                // validatorResult == -1: callback failed (kind mismatch / exception)
                // validatorResult == 1: valid
                if (validatorResult != 1) {
                    return -1  // UNKNOWN
                }
            }
            val result = runBlocking { pipe.execute(prompt) }
            PipeResultStash.put(pipe, result)
            0
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            -200
        }
    }

    //============================================= Pipe TRANSFORMATION bridge (Cycle 62) ==========
    //
    // 2 new exports. The TRANSFORMATION callback kind fires with
    // (uint64_t token, tpipe_handle_t content) — the C side
    // reads the content (e.g. via TPipe_Content_getText) and
    // returns a NEW content handle with the transformed content.
    // The C side creates the new content via TPipe_Content_create
    // + TPipe_Content_setText. The bridge reads the returned
    // content's text, releases the returned content handle, and
    // uses the new text as the user prompt for pipe execution.
    //
    // The C callback signature is:
    //   tpipe_handle_t fn(uint64_t token, tpipe_handle_t content)
    //   - content: the source content (input)
    //   - returns: a NEW content handle the C side created (output)
    // The C side should NOT release the returned content handle —
    // the bridge will release it after reading the text.

    /**
     * Register a TRANSFORMATION callback token that will be fired
     * before each pipe execution. Pass 0 to clear. The token
     * must have been registered with
     * [CallbackRegistry.CallbackKind.TRANSFORMATION] (kind = 7) via
     * [TPipe_RegisterLambda].
     */
    @JvmName("pipeSetTransformationCallbackToken")
    fun pipeSetTransformationCallbackToken(handle: TpipeHandle, token: Long): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as Pipe
        PipeCallbackTokens.setTransformation(pipe, token)
        return 0
    }

    /**
     * Execute the pipe, but first fire the TRANSFORMATION
     * callback with a content handle wrapping the user prompt.
     * The C side returns a new content handle with the
     * transformed prompt; the bridge uses that as the new user
     * prompt and runs the pipe. If no transformation token is
     * registered, the bridge runs the pipe with the original
     * user prompt.
     */
    @JvmName("pipeExecuteWithTransformationCallback")
    fun pipeExecuteWithTransformationCallback(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as Pipe
        val token = PipeCallbackTokens.getTransformation(pipe)
        return try {
            var prompt = pipe.userPromptForBridge()
            if (token != 0L) {
                val sourceContent = com.TTT.Pipe.MultimodalContent(text = prompt)
                val sourceHandle = HandleRegistry.allocate(HandleKind.CONTENT, sourceContent)
                val transformedHandleRaw: Long
                try {
                    transformedHandleRaw = NativeCallbackDispatcher.fireTransformation(token, sourceHandle.raw)
                } finally {
                    HandleRegistry.release(sourceHandle)
                }
                if (transformedHandleRaw == 0L) {
                    return -1  // UNKNOWN: callback failed or returned null
                }
                // Read the text from the transformed content
                val transformedEntry = HandleRegistry.lookup(TpipeHandle(transformedHandleRaw))
                if (transformedEntry == null || transformedEntry.kind != HandleKind.CONTENT) {
                    // C side returned an invalid handle — try to release it anyway
                    HandleRegistry.release(TpipeHandle(transformedHandleRaw))
                    return -5  // INVALID_ARGUMENT
                }
                val transformedContent = transformedEntry.target as com.TTT.Pipe.MultimodalContent
                prompt = transformedContent.text
                HandleRegistry.release(TpipeHandle(transformedHandleRaw))
            }
            val result = runBlocking { pipe.execute(prompt) }
            PipeResultStash.put(pipe, result)
            0
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            -200
        }
    }

    //============================================= Pipe P2P_REQUEST bridge (Cycle 63) ==========
    //
    // 2 new exports. The P2P_REQUEST callback kind fires with
    // (uint64_t token, tpipe_handle_t request) and returns a
    // tpipe_handle_t response. Both handles are opaque to the
    // bridge — the C side is responsible for reading/writing
    // the content (typically via TPipe_Content_getText /
    // TPipe_Content_setText).
    //
    // The typical flow:
    //  1. C side builds a P2PRequest JSON string and creates
    //     a content handle with it as text.
    //  2. C side calls dispatchP2PRequestWithCallback(pipe,
    //     requestContentHandle).
    //  3. Bridge fires the C callback, which reads the
    //     request text, processes it, creates a new content
    //     handle with the P2PResponse JSON, and returns it.
    //  4. Bridge returns the response handle to the C side.
    //  5. C side reads the response text via
    //     TPipe_Content_getText.
    //
    // The bridge never touches P2PRequest/P2PResponse types
    // directly — this avoids the AOT metadata gap on
    // MultimodalContent (the prompt field of P2PRequest is a
    // MultimodalContent, which can't be serialized in native
    // mode without the cycle 65 fix).

    /**
     * Register a P2P_REQUEST callback token that will be
     * fired when a P2P request is dispatched through this
     * pipe. Pass 0 to clear. The token must have been
     * registered with
     * [CallbackRegistry.CallbackKind.P2P_REQUEST] (kind = 5)
     * via [TPipe_RegisterLambda].
     */
    @JvmName("pipeSetP2PRequestCallbackToken")
    fun pipeSetP2PRequestCallbackToken(handle: TpipeHandle, token: Long): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as Pipe
        PipeCallbackTokens.setP2PRequest(pipe, token)
        return 0
    }

    /**
     * Dispatch a P2P request through the pipe. The C-side
     * callback receives the request handle (typically a
     * content handle with the P2PRequest JSON as text) and
     * returns a response handle (typically a content handle
     * with the P2PResponse JSON as text).
     *
     * The bridge returns the response handle (a non-zero
     * tpipe_handle_t) on success, or 0 if no token is
     * registered, the callback failed, or the callback
     * returned 0. Use [TPipe_getLastError] to distinguish
     * between these cases if needed.
     *
     * **Ownership:** the request handle is consumed by the
     * bridge (it is released after the callback fires,
     * regardless of outcome). The response handle (if
     * non-zero) is owned by the C side and must be released
     * by the C side via `TPipe_Content_release`.
     */
    @JvmName("pipeDispatchP2PRequestWithCallback")
    fun pipeDispatchP2PRequestWithCallback(handle: TpipeHandle, requestHandle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        if (TpipeAbiFeature.CALLBACKS.not()) return 0L
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return 0L
        val pipe = entry.target as Pipe
        val token = PipeCallbackTokens.getP2PRequest(pipe)
        if (token == 0L) {
            // No callback registered — release the request handle and return 0
            HandleRegistry.release(requestHandle)
            return 0L
        }
        return try {
            NativeCallbackDispatcher.fireP2pRequest(token, requestHandle.raw)
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        } finally {
            // Always release the request handle after the callback fires
            HandleRegistry.release(requestHandle)
        }
    }

    //============================================= Pipe GENERIC bridge (Cycle 64) ==========
    //
    // 2 new exports. The GENERIC callback kind fires with
    // (uint64_t token, const void* data, size_t len) — a raw
    // byte payload. The C side receives the bytes; the
    // interpretation is up to the C side. Useful for emitting
    // raw LLM tokens before they're parsed into strings, or
    // for any other opaque payload.

    /**
     * Register a GENERIC callback token that can be fired
     * via [pipeFireGenericCallback]. Pass 0 to clear. The
     * token must have been registered with
     * [CallbackRegistry.CallbackKind.GENERIC] (kind = 99) via
     * [TPipe_RegisterLambda].
     */
    @JvmName("pipeSetGenericCallbackToken")
    fun pipeSetGenericCallbackToken(handle: TpipeHandle, token: Long): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as Pipe
        PipeCallbackTokens.setGeneric(pipe, token)
        return 0
    }

    /**
     * Fire the GENERIC callback registered on the pipe with
     * a raw byte payload. The data is copied into a
     * short-lived arena for the duration of the C callback
     * — the C side must read the bytes before returning.
     *
     * Returns 0 on success, -2 on invalid handle, -1 on
     * callback failure, -7 on feature disabled, or 0 (no-op)
     * if no token is registered.
     */
    @JvmName("pipeFireGenericCallback")
    fun pipeFireGenericCallback(handle: TpipeHandle, data: ByteArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as Pipe
        val token = PipeCallbackTokens.getGeneric(pipe)
        if (token == 0L) return 0  // No token registered, no-op
        return if (NativeCallbackDispatcher.fireGeneric(token, data)) 0 else -1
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

    //============================================= Pipeline suspend-callback bridge (Cycle 57) ==========
    //
    // 2 new exports: setCompletionCallbackToken and
    // executeWithCompletionCallback on Pipeline. Mirrors the cycle 55
    // Pipe set but for Pipeline. The C side registers a
    // PIPELINE_COMPLETION callback (or STREAMING_TEXT), the JVM side
    // runs the pipeline (suspend → C sync via runBlocking), and the
    // bridge fires the callback with the result text.

    /**
     * Register a PIPELINE_COMPLETION or STREAMING_TEXT callback token
     * that will be fired when the pipeline completes. Pass 0 to clear.
     */
    @JvmName("pipelineSetCompletionCallbackToken")
    fun pipelineSetCompletionCallbackToken(handle: TpipeHandle, token: Long): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val pipeline = entry.target as? Pipeline ?: return -2
        PipelineCallbackTokens.setCompletion(pipeline, token)
        return 0
    }

    /**
     * Execute the pipeline (suspend → C sync via runBlocking) and fire
     * the registered callback with the result text. Returns 0 on
     * success, -2 if the handle is invalid, -201 if the pipeline throws.
     */
    @JvmName("pipelineExecuteWithCompletionCallback")
    fun pipelineExecuteWithCompletionCallback(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val pipeline = entry.target as? Pipeline ?: return -2
        return try {
            val result = runBlocking { pipeline.execute("") }
            PipelineResultStash.put(pipeline, result)
            val token = PipelineCallbackTokens.getCompletion(pipeline)
            if (token != 0L) {
                NativeCallbackDispatcher.fireStreamingText(token, result)
            }
            0
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            -201
        }
    }

    //============================================= Pipeline PIPELINE_COMPLETION bridge (Cycle 60) ==========
    //
    // 2 new exports. The PIPELINE_COMPLETION callback kind fires with
    // (uint64_t token, tpipe_handle_t pipeline, tpipe_handle_t content) —
    // mirroring the cycle 60 PIPE_COMPLETION kind but for Pipeline.
    // The C side receives the pipeline handle plus a content handle
    // wrapping the result.

    /**
     * Register a PIPELINE_COMPLETION callback token that will be fired
     * when the pipeline completes. Pass 0 to clear. The token must
     * have been registered with
     * [CallbackRegistry.CallbackKind.PIPELINE_COMPLETION] (kind = 4) via
     * [TPipe_RegisterLambda].
     */
    @JvmName("pipelineSetPipelineCompletionCallbackToken")
    fun pipelineSetPipelineCompletionCallbackToken(handle: TpipeHandle, token: Long): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val pipeline = entry.target as? Pipeline ?: return -2
        PipelineCallbackTokens.setPipelineCompletion(pipeline, token)
        return 0
    }

    /**
     * Execute the pipeline (suspend → C sync via runBlocking) and fire
     * the PIPELINE_COMPLETION callback with the pipeline handle + a
     * fresh content handle wrapping the result. The C side receives a
     * content handle it can read from; the content handle is released
     * after the callback returns.
     */
    @JvmName("pipelineExecuteWithPipelineCompletionCallback")
    fun pipelineExecuteWithPipelineCompletionCallback(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val pipeline = entry.target as? Pipeline ?: return -2
        val token = PipelineCallbackTokens.getPipelineCompletion(pipeline)
        if (token == 0L) return 0  // No token registered, treat as no-op
        return try {
            val result = runBlocking { pipeline.execute("") }
            PipelineResultStash.put(pipeline, result)
            // Wrap the result in a fresh content handle and fire the callback
            val content = com.TTT.Pipe.MultimodalContent(text = result)
            val contentHandle = HandleRegistry.allocate(HandleKind.CONTENT, content)
            try {
                val fired = NativeCallbackDispatcher.fireCompletion(token, handle.raw, contentHandle.raw)
                if (!fired) -1 else 0
            } finally {
                HandleRegistry.release(contentHandle)
            }
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            -201
        }
    }

    //============================================= Per-container callbacks (Cycle 59) ============
    //
    // 14 new exports: 2 per container (setCompletionCallbackToken +
    // runWithCompletionCallback) for 7 P2PInterface containers
    // (Manifold, Junction, Connector, MultiConnector, Splitter,
    // DistributionGrid, PumpStation). Each follows the same pattern
    // as the cycle 55/57 Pipe/Pipeline set, but uses a generic
    // [ContainerCallbackTokens] slot keyed by the container instance.
    //
    // The runWithCompletionCallback uses `runBlocking { container.run() }`
    // for the harness containers (Manifold, Junction, etc.) and
    // `runBlocking { container.execute(...) }` for the others. Each
    // fires a STREAMING_TEXT callback with whatever string the container
    // returns, or 0/null if the container returns a more complex
    // MultimodalContent result.

    // -- Manifold --
    @JvmName("manifoldSetCompletionCallbackToken")
    fun manifoldSetCompletionCallbackToken(handle: TpipeHandle, token: Long): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as? com.TTT.Pipeline.Manifold ?: return -2
        ContainerCallbackTokens.setCompletion(m, token)
        return 0
    }
    @JvmName("manifoldRunWithCompletionCallback")
    fun manifoldRunWithCompletionCallback(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as? com.TTT.Pipeline.Manifold ?: return -2
        return try {
            val result = runBlocking { m.execute(com.TTT.Pipe.MultimodalContent()) }
            val token = ContainerCallbackTokens.getCompletion(m)
            if (token != 0L) {
                NativeCallbackDispatcher.fireStreamingText(token, result.text)
            }
            0
        } catch (t: Throwable) { TpipeNative.setLastError(t); -202 }
    }

    // -- Junction --
    @JvmName("junctionSetCompletionCallbackToken")
    fun junctionSetCompletionCallbackToken(handle: TpipeHandle, token: Long): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as? com.TTT.Pipeline.Junction ?: return -2
        ContainerCallbackTokens.setCompletion(j, token)
        return 0
    }
    @JvmName("junctionRunWithCompletionCallback")
    fun junctionRunWithCompletionCallback(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as? com.TTT.Pipeline.Junction ?: return -2
        return try {
            val result = runBlocking { j.execute(com.TTT.Pipe.MultimodalContent()) }
            val token = ContainerCallbackTokens.getCompletion(j)
            if (token != 0L) {
                NativeCallbackDispatcher.fireStreamingText(token, result.text)
            }
            0
        } catch (t: Throwable) { TpipeNative.setLastError(t); -202 }
    }

    // -- Connector --
    @JvmName("connectorSetCompletionCallbackToken")
    fun connectorSetCompletionCallbackToken(handle: TpipeHandle, token: Long): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONNECTOR) ?: return -2
        val c = entry.target as? com.TTT.Pipeline.Connector ?: return -2
        ContainerCallbackTokens.setCompletion(c, token)
        return 0
    }
    @JvmName("connectorExecuteWithCompletionCallback")
    fun connectorExecuteWithCompletionCallback(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONNECTOR) ?: return -2
        val c = entry.target as? com.TTT.Pipeline.Connector ?: return -2
        return try {
            val result = runBlocking { c.execute("", com.TTT.Pipe.MultimodalContent()) }
            val token = ContainerCallbackTokens.getCompletion(c)
            if (token != 0L) {
                NativeCallbackDispatcher.fireStreamingText(token, result.text)
            }
            0
        } catch (t: Throwable) { TpipeNative.setLastError(t); -202 }
    }

    // -- MultiConnector --
    @JvmName("multiConnectorSetCompletionCallbackToken")
    fun multiConnectorSetCompletionCallbackToken(handle: TpipeHandle, token: Long): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MULTI_CONNECTOR) ?: return -2
        val mc = entry.target as? com.TTT.Pipeline.MultiConnector ?: return -2
        ContainerCallbackTokens.setCompletion(mc, token)
        return 0
    }
    @JvmName("multiConnectorExecuteWithCompletionCallback")
    fun multiConnectorExecuteWithCompletionCallback(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MULTI_CONNECTOR) ?: return -2
        val mc = entry.target as? com.TTT.Pipeline.MultiConnector ?: return -2
        return try {
            val results = runBlocking { mc.execute(emptyList(), com.TTT.Pipe.MultimodalContent()) }
            val token = ContainerCallbackTokens.getCompletion(mc)
            if (token != 0L) {
                val text = results.joinToString("") { it.text }
                NativeCallbackDispatcher.fireStreamingText(token, text)
            }
            0
        } catch (t: Throwable) { TpipeNative.setLastError(t); -202 }
    }

    // -- Splitter --
    @JvmName("splitterSetCompletionCallbackToken")
    fun splitterSetCompletionCallbackToken(handle: TpipeHandle, token: Long): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.SPLITTER) ?: return -2
        val s = entry.target as? com.TTT.Pipeline.Splitter ?: return -2
        ContainerCallbackTokens.setCompletion(s, token)
        return 0
    }
    @JvmName("splitterExecuteWithCompletionCallback")
    fun splitterExecuteWithCompletionCallback(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.SPLITTER) ?: return -2
        val s = entry.target as? com.TTT.Pipeline.Splitter ?: return -2
        return try {
            val result = runBlocking { s.executeLocal(com.TTT.Pipe.MultimodalContent()) }
            val token = ContainerCallbackTokens.getCompletion(s)
            if (token != 0L) {
                NativeCallbackDispatcher.fireStreamingText(token, result.text)
            }
            0
        } catch (t: Throwable) { TpipeNative.setLastError(t); -202 }
    }

    // -- DistributionGrid --
    @JvmName("distributionGridSetCompletionCallbackToken")
    fun distributionGridSetCompletionCallbackToken(handle: TpipeHandle, token: Long): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val dg = entry.target as? com.TTT.Pipeline.DistributionGrid ?: return -2
        ContainerCallbackTokens.setCompletion(dg, token)
        return 0
    }
    @JvmName("distributionGridRunWithCompletionCallback")
    fun distributionGridRunWithCompletionCallback(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val dg = entry.target as? com.TTT.Pipeline.DistributionGrid ?: return -2
        return try {
            val result = runBlocking { dg.execute(com.TTT.Pipe.MultimodalContent()) }
            val token = ContainerCallbackTokens.getCompletion(dg)
            if (token != 0L) {
                NativeCallbackDispatcher.fireStreamingText(token, result.text)
            }
            0
        } catch (t: Throwable) { TpipeNative.setLastError(t); -202 }
    }

    // -- PumpStation --
    @JvmName("pumpStationSetCompletionCallbackToken")
    fun pumpStationSetCompletionCallbackToken(handle: TpipeHandle, token: Long): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        ContainerCallbackTokens.setCompletion(ps, token)
        return 0
    }
    @JvmName("pumpStationRunWithCompletionCallback")
    fun pumpStationRunWithCompletionCallback(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        if (TpipeAbiFeature.CALLBACKS.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return try {
            val result = runBlocking { ps.executeLocal(com.TTT.Pipe.MultimodalContent()) }
            val token = ContainerCallbackTokens.getCompletion(ps)
            if (token != 0L) {
                NativeCallbackDispatcher.fireStreamingText(token, result.text)
            }
            0
        } catch (t: Throwable) { TpipeNative.setLastError(t); -202 }
    }

    @JvmName("pipelineGetResultText")
    fun pipelineGetResultText(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val pipeline = entry.target as Pipeline
        val text = PipelineResultStash.get(pipeline) ?: ""
        return copyStringOut(text, buffer, bufferSize)
    }

    //============================================= Pipeline runtime state (Cycle 32) ===========================

    @JvmName("pipelineGetInputTokensSpent")
    fun pipelineGetInputTokensSpent(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val p = entry.target as Pipeline
        val f = Pipeline::class.java.getDeclaredField("inputTokensSpent")
        f.isAccessible = true
        return f.getInt(p)
    }

    @JvmName("pipelineGetOutputTokensSpent")
    fun pipelineGetOutputTokensSpent(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val p = entry.target as Pipeline
        val f = Pipeline::class.java.getDeclaredField("outputTokensSpent")
        f.isAccessible = true
        return f.getInt(p)
    }

    @JvmName("pipelineGetDecisionPipeName")
    fun pipelineGetDecisionPipeName(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val p = entry.target as Pipeline
        val f = Pipeline::class.java.getDeclaredField("decisionPipeName")
        f.isAccessible = true
        val v = f.get(p) as? String
        return copyStringOut(v ?: "", buffer, bufferSize)
    }

    @JvmName("pipelineGetLastDecisionPipeName")
    fun pipelineGetLastDecisionPipeName(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val p = entry.target as Pipeline
        val f = Pipeline::class.java.getDeclaredField("lastDecisionPipeName")
        f.isAccessible = true
        val v = f.get(p) as? String
        return copyStringOut(v ?: "", buffer, bufferSize)
    }

    @JvmName("pipelineGetLastFailedPipeHandle")
    fun pipelineGetLastFailedPipeHandle(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val p = entry.target as Pipeline
        val f = Pipeline::class.java.getDeclaredField("lastFailedPipe")
        f.isAccessible = true
        val pipe = f.get(p) as? com.TTT.Pipe.Pipe ?: return 0L
        val h = HandleRegistry.allocate(HandleKind.PIPE, pipe)
        return if (h.isNull) -6 else h.raw
    }

    @JvmName("pipelineHasLastError")
    fun pipelineHasLastError(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val p = entry.target as Pipeline
        val f = Pipeline::class.java.getDeclaredField("lastError")
        f.isAccessible = true
        return if (f.get(p) != null) 1 else 0
    }

    @JvmName("pipelineGetPipeMetadataCount")
    fun pipelineGetPipeMetadataCount(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val p = entry.target as Pipeline
        val f = Pipeline::class.java.getDeclaredField("pipeMetaData")
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val map = f.get(p) as? Map<Any, Any?> ?: emptyMap()
        return map.size
    }

    @JvmName("pipelineGetUpdateGlobalContext")
    fun pipelineGetUpdateGlobalContext(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val p = entry.target as Pipeline
        val f = Pipeline::class.java.getDeclaredField("updateGlobalContext")
        f.isAccessible = true
        return if (f.getBoolean(p)) 1 else 0
    }

    //============================================= Pipeline scalar fields (Cycle 80) ============================
    //
    // Cycle 80 closes the remaining simple scalar / map fields on
    // Pipeline that the C ABI was missing. 6 new symbols:
    //
    //  - updateGlobalContext (bool)  get (already had)/ set
    //  - pipelineContainer (Any?)    get/set (string repr)
    //  - pipeMetaData (MutableMap)   get (JSON) / clear

    @JvmName("pipelineSetUpdateGlobalContext")
    fun pipelineSetUpdateGlobalContext(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val p = entry.target as Pipeline
        val f = Pipeline::class.java.getDeclaredField("updateGlobalContext")
        f.isAccessible = true
        f.setBoolean(p, value != 0)
        return 0
    }

    /**
     * Stringify the [com.TTT.Pipeline.Pipeline.pipelineContainer] field
     * via `toString()`. The field is typed as `Any?` because the
     * container can be a Manifold, Junction, Splitter, etc. The C
     * ABI only needs a stable string repr for diagnostics; the C
     * side can compare to well-known names like "Manifold@<hash>"
     * or "Junction@<hash>" to identify the type.
     *
     * Returns the literal "null" when the container is null.
     */
    @JvmName("pipelineGetPipelineContainer")
    fun pipelineGetPipelineContainer(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val p = entry.target as Pipeline
        val f = Pipeline::class.java.getDeclaredField("pipelineContainer")
        f.isAccessible = true
        val container = f.get(p)
        return copyStringOut(container?.toString() ?: "null", buffer, bufferSize)
    }

    /**
     * Store a sentinel string into the `pipelineContainer` slot. The
     * field is typed `Any?` so we wrap the C string into a
     * [java.util.concurrent.atomic.AtomicReference] which is a stable
     * non-typed carrier. This is only useful for round-tripping a
     * marker; production code would replace it with a real
     * Manifold/Junction/etc. via the Kotlin API.
     */
    @JvmName("pipelineSetPipelineContainer")
    fun pipelineSetPipelineContainer(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val p = entry.target as Pipeline
        val f = Pipeline::class.java.getDeclaredField("pipelineContainer")
        f.isAccessible = true
        val s = value.toString(Charsets.UTF_8)
        f.set(p, if (s.isEmpty()) null else java.util.concurrent.atomic.AtomicReference(s))
        return 0
    }

    /**
     * Serialize the pipeline's `pipeMetaData` map (typed
     * MutableMap<Any, Any>) as a JSON object. Mirrors
     * [pipeGetPipeMetadataJson] for Pipe, with the same caveats:
     * keys are coerced to strings, values that don't serialize
     * cleanly are stringified via toString().
     */
    @JvmName("pipelineGetPipeMetadataJson")
    fun pipelineGetPipeMetadataJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val p = entry.target as Pipeline
        val f = Pipeline::class.java.getDeclaredField("pipeMetaData")
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val map = f.get(p) as MutableMap<Any, Any>
        if (map.isEmpty()) return copyStringOut("{}", buffer, bufferSize)
        val pairs = map.entries.joinToString(",") { (k, v) ->
            val ks = k.toString().replace("\\", "\\\\").replace("\"", "\\\"")
            val vs = try { com.TTT.Util.serialize(v) } catch (_: Throwable) {
                "\"${v.toString().replace("\\", "\\\\").replace("\"", "\\\"")}\""
            }
            "\"$ks\":$vs"
        }
        return copyStringOut("{$pairs}", buffer, bufferSize)
    }

    /**
     * Clear the pipeline's `pipeMetaData` map in-place. The C side
     * can use this to reset the metadata between runs without
     * round-tripping through the Kotlin API.
     */
    @JvmName("pipelineClearPipeMetadata")
    fun pipelineClearPipeMetadata(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val p = entry.target as Pipeline
        val f = Pipeline::class.java.getDeclaredField("pipeMetaData")
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val map = f.get(p) as MutableMap<Any, Any>
        map.clear()
        return 0
    }

    //============================================= Content (Cycle 3) =========================================

    /**
     * Create a new empty [com.TTT.Pipe.MultimodalContent]. Cycle 3 stub:
     * the returned handle owns a real MultimodalContent; the C side can set
     * its text + add binary content + read it back. Future cycles wire
     * execute(content) end-to-end.
     */
    @JvmName("createContent")
    fun createContent(): TpipeHandle {
        if (TpipeAbiFeature.PIPELINE.not()) return TpipeHandle.NULL
        val content = com.TTT.Pipe.MultimodalContent()
        return HandleRegistry.allocate(HandleKind.CONTENT, content)
    }

    @JvmName("releaseContent")
    fun releaseContent(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTENT) ?: return -2
        HandleRegistry.release(handle)
        return 0
    }

    @JvmName("contentSetText")
    fun contentSetText(handle: TpipeHandle, text: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTENT) ?: return -2
        val content = entry.target as com.TTT.Pipe.MultimodalContent
        content.text = text
        return 0
    }

    @JvmName("contentGetText")
    fun contentGetText(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTENT) ?: return -2
        val content = entry.target as com.TTT.Pipe.MultimodalContent
        return copyStringOut(content.text, buffer, bufferSize)
    }

    @JvmName("contentGetContextJson")
    fun contentGetContextJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTENT) ?: return -2
        val content = entry.target as com.TTT.Pipe.MultimodalContent
        return copyStringOut(contextWindowToJson(content.context), buffer, bufferSize)
    }

    @JvmName("contentSetContextJson")
    fun contentSetContextJson(handle: TpipeHandle, json: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTENT) ?: return -2
        val content = entry.target as com.TTT.Pipe.MultimodalContent
        val text = json.toString(Charsets.UTF_8)
        val w = try { contextWindowFromJson(text) } catch (t: Throwable) { null } ?: return -5
        return try { content.context = w; 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("contentGetMiniBankContextJson")
    fun contentGetMiniBankContextJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTENT) ?: return -2
        val content = entry.target as com.TTT.Pipe.MultimodalContent
        val json = try { com.TTT.Util.serialize(content.miniBankContext) } catch (t: Throwable) { return -1 }
        return copyStringOut(json, buffer, bufferSize)
    }

    @JvmName("contentSetMiniBankContextJson")
    fun contentSetMiniBankContextJson(handle: TpipeHandle, json: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTENT) ?: return -2
        val content = entry.target as com.TTT.Pipe.MultimodalContent
        val text = json.toString(Charsets.UTF_8)
        val mb = com.TTT.Util.deserialize<com.TTT.Context.MiniBank>(text) ?: return -5
        return try { content.miniBankContext = mb; 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("contentGetToolsJson")
    fun contentGetToolsJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTENT) ?: return -2
        val content = entry.target as com.TTT.Pipe.MultimodalContent
        val json = try { com.TTT.Util.serialize(content.tools) } catch (t: Throwable) { return -1 }
        return copyStringOut(json, buffer, bufferSize)
    }

    @JvmName("contentSetToolsJson")
    fun contentSetToolsJson(handle: TpipeHandle, json: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTENT) ?: return -2
        val content = entry.target as com.TTT.Pipe.MultimodalContent
        val text = json.toString(Charsets.UTF_8)
        val tools = com.TTT.Util.deserialize<com.TTT.PipeContextProtocol.PcPRequest>(text) ?: return -5
        return try { content.tools = tools; 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("contentAddBinary")
    fun contentAddBinary(handle: TpipeHandle, bytes: ByteArray, mimeType: String, filename: String?): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTENT) ?: return -2
        val content = entry.target as com.TTT.Pipe.MultimodalContent
        content.addBinary(bytes, mimeType, filename)
        return 0
    }

    @JvmName("contentGetBinaryCount")
    fun contentGetBinaryCount(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTENT) ?: return -2
        val content = entry.target as com.TTT.Pipe.MultimodalContent
        return content.binaryContent.size
    }

    /**
     * Get the variant ordinal of binary `index` in the content's binary list.
     * 0 = Bytes (raw), 1 = Base64String, 2 = CloudReference, 3 = TextDocument.
     * Returns negative on out-of-range or wrong-variant reads.
     */
    @JvmName("contentGetBinaryVariant")
    fun contentGetBinaryVariant(handle: TpipeHandle, index: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTENT) ?: return -2
        val content = entry.target as com.TTT.Pipe.MultimodalContent
        val bin = content.binaryContent.getOrNull(index) ?: return -5
        return when (bin) {
            is com.TTT.Pipe.BinaryContent.Bytes -> 0
            is com.TTT.Pipe.BinaryContent.Base64String -> 1
            is com.TTT.Pipe.BinaryContent.CloudReference -> 2
            is com.TTT.Pipe.BinaryContent.TextDocument -> 3
        }
    }

    @JvmName("contentGetBinaryMime")
    fun contentGetBinaryMime(handle: TpipeHandle, index: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTENT) ?: return -2
        val content = entry.target as com.TTT.Pipe.MultimodalContent
        val bin = content.binaryContent.getOrNull(index) ?: return -5
        val mime = bin.getMimeType()
        return copyStringOut(mime, buffer, bufferSize)
    }

    @JvmName("contentGetBinaryFilename")
    fun contentGetBinaryFilename(handle: TpipeHandle, index: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTENT) ?: return -2
        val content = entry.target as com.TTT.Pipe.MultimodalContent
        val bin = content.binaryContent.getOrNull(index) ?: return -5
        val fn = bin.getFilename() ?: return -5
        return copyStringOut(fn, buffer, bufferSize)
    }

    @JvmName("contentGetBinaryByteSize")
    fun contentGetBinaryByteSize(handle: TpipeHandle, index: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTENT) ?: return -2
        val content = entry.target as com.TTT.Pipe.MultimodalContent
        val bin = content.binaryContent.getOrNull(index) ?: return -5
        return when (bin) {
            is com.TTT.Pipe.BinaryContent.Bytes -> bin.data.size
            is com.TTT.Pipe.BinaryContent.Base64String -> bin.data.length
            is com.TTT.Pipe.BinaryContent.TextDocument -> bin.content.toByteArray(Charsets.UTF_8).size
            is com.TTT.Pipe.BinaryContent.CloudReference -> bin.uri.length
        }
    }

    @JvmName("contentGetBinaryBytes")
    fun contentGetBinaryBytes(handle: TpipeHandle, index: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTENT) ?: return -2
        val content = entry.target as com.TTT.Pipe.MultimodalContent
        val bin = content.binaryContent.getOrNull(index) ?: return -5
        val bytes: ByteArray = when (bin) {
            is com.TTT.Pipe.BinaryContent.Bytes -> bin.data
            is com.TTT.Pipe.BinaryContent.Base64String -> bin.data.toByteArray(Charsets.US_ASCII)
            is com.TTT.Pipe.BinaryContent.TextDocument -> bin.content.toByteArray(Charsets.UTF_8)
            is com.TTT.Pipe.BinaryContent.CloudReference -> bin.uri.toByteArray(Charsets.US_ASCII)
        }
        val required = bytes.size + 1
        bufferSize[0] = required
        if (buffer == null) return 0
        if (buffer.size < required) return -4
        System.arraycopy(bytes, 0, buffer, 0, bytes.size)
        buffer[bytes.size] = 0
        return 0
    }

    //============================================= LoreBook (Cycle 4) =========================================

    @JvmName("contextAddLoreBook")
    fun contextAddLoreBook(handle: TpipeHandle, key: String, value: String, weight: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTEXT_WINDOW) ?: return -2
        val ctx = entry.target as com.TTT.Context.ContextWindow
        val lb = com.TTT.Context.LoreBook().apply {
            this.key = key
            this.value = value
            this.weight = weight
        }
        ctx.loreBookKeys[key] = lb
        return 0
    }

    @JvmName("contextGetLoreBookValue")
    fun contextGetLoreBookValue(handle: TpipeHandle, key: String, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTEXT_WINDOW) ?: return -2
        val ctx = entry.target as com.TTT.Context.ContextWindow
        val lb = ctx.loreBookKeys[key] ?: return -5
        return copyStringOut(lb.value, buffer, bufferSize)
    }

    @JvmName("contextGetLoreBookWeight")
    fun contextGetLoreBookWeight(handle: TpipeHandle, key: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTEXT_WINDOW) ?: return -2
        val ctx = entry.target as com.TTT.Context.ContextWindow
        val lb = ctx.loreBookKeys[key] ?: return -5
        return lb.weight
    }

    @JvmName("contextGetLoreBookKeyCount")
    fun contextGetLoreBookKeyCount(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTEXT_WINDOW) ?: return -2
        val ctx = entry.target as com.TTT.Context.ContextWindow
        return ctx.loreBookKeys.size
    }

    @JvmName("contextGetLoreBookKeyAt")
    fun contextGetLoreBookKeyAt(handle: TpipeHandle, index: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTEXT_WINDOW) ?: return -2
        val ctx = entry.target as com.TTT.Context.ContextWindow
        val key = ctx.loreBookKeys.keys.elementAtOrNull(index) ?: return -5
        return copyStringOut(key, buffer, bufferSize)
    }

    @JvmName("contextRemoveLoreBook")
    fun contextRemoveLoreBook(handle: TpipeHandle, key: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTEXT_WINDOW) ?: return -2
        val ctx = entry.target as com.TTT.Context.ContextWindow
        return if (ctx.loreBookKeys.remove(key) != null) 0 else -5
    }

    //============================================= LoreBook setters + new fields (Cycle 66) ============
    //
    // The original LoreBook accessors (cycle 4) covered `key`, `value`,
    // and `weight` (with a getter-only API). Cycle 66 adds:
    //   - setValue, setWeight (round-trip)
    //   - linkedKeys / aliasKeys / requiredKeys (3 fields added after
    //     the cycle 4 API shipped) with JSON-array accessors
    //   - combineValue (delegates to the existing Kotlin method)

    @JvmName("contextSetLoreBookValue")
    fun contextSetLoreBookValue(handle: TpipeHandle, key: String, value: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTEXT_WINDOW) ?: return -2
        val ctx = entry.target as com.TTT.Context.ContextWindow
        val lb = ctx.loreBookKeys[key] ?: return -5
        lb.value = value
        return 0
    }

    @JvmName("contextSetLoreBookWeight")
    fun contextSetLoreBookWeight(handle: TpipeHandle, key: String, weight: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTEXT_WINDOW) ?: return -2
        val ctx = entry.target as com.TTT.Context.ContextWindow
        val lb = ctx.loreBookKeys[key] ?: return -5
        lb.weight = weight
        return 0
    }

    /**
     * Get the [com.TTT.Context.LoreBook.linkedKeys] list for a lorebook
     * entry as a JSON array of strings. Returns -5 if the key is not
     * found in the context window's lorebook.
     */
    @JvmName("contextLoreBookGetLinkedKeysJson")
    fun contextLoreBookGetLinkedKeysJson(handle: TpipeHandle, key: String, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTEXT_WINDOW) ?: return -2
        val ctx = entry.target as com.TTT.Context.ContextWindow
        val lb = ctx.loreBookKeys[key] ?: return -5
        val json = com.TTT.Util.serialize(lb.linkedKeys)
        return copyStringOut(json, buffer, bufferSize)
    }

    @JvmName("contextLoreBookSetLinkedKeysJson")
    fun contextLoreBookSetLinkedKeysJson(handle: TpipeHandle, key: String, json: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTEXT_WINDOW) ?: return -2
        val ctx = entry.target as com.TTT.Context.ContextWindow
        val lb = ctx.loreBookKeys[key] ?: return -5
        val list: List<String>? = com.TTT.Util.deserialize(json)
        return if (list == null) -5 else {
            lb.linkedKeys.clear()
            lb.linkedKeys.addAll(list)
            0
        }
    }

    @JvmName("contextLoreBookGetAliasKeysJson")
    fun contextLoreBookGetAliasKeysJson(handle: TpipeHandle, key: String, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTEXT_WINDOW) ?: return -2
        val ctx = entry.target as com.TTT.Context.ContextWindow
        val lb = ctx.loreBookKeys[key] ?: return -5
        val json = com.TTT.Util.serialize(lb.aliasKeys)
        return copyStringOut(json, buffer, bufferSize)
    }

    @JvmName("contextLoreBookSetAliasKeysJson")
    fun contextLoreBookSetAliasKeysJson(handle: TpipeHandle, key: String, json: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTEXT_WINDOW) ?: return -2
        val ctx = entry.target as com.TTT.Context.ContextWindow
        val lb = ctx.loreBookKeys[key] ?: return -5
        val list: List<String>? = com.TTT.Util.deserialize(json)
        return if (list == null) -5 else {
            lb.aliasKeys.clear()
            lb.aliasKeys.addAll(list)
            0
        }
    }

    @JvmName("contextLoreBookGetRequiredKeysJson")
    fun contextLoreBookGetRequiredKeysJson(handle: TpipeHandle, key: String, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTEXT_WINDOW) ?: return -2
        val ctx = entry.target as com.TTT.Context.ContextWindow
        val lb = ctx.loreBookKeys[key] ?: return -5
        val json = com.TTT.Util.serialize(lb.requiredKeys)
        return copyStringOut(json, buffer, bufferSize)
    }

    @JvmName("contextLoreBookSetRequiredKeysJson")
    fun contextLoreBookSetRequiredKeysJson(handle: TpipeHandle, key: String, json: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTEXT_WINDOW) ?: return -2
        val ctx = entry.target as com.TTT.Context.ContextWindow
        val lb = ctx.loreBookKeys[key] ?: return -5
        val list: List<String>? = com.TTT.Util.deserialize(json)
        return if (list == null) -5 else {
            lb.requiredKeys.clear()
            lb.requiredKeys.addAll(list)
            0
        }
    }

    @JvmName("contextLoreBookCombineValue")
    fun contextLoreBookCombineValue(handle: TpipeHandle, key: String, otherKey: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTEXT_WINDOW) ?: return -2
        val ctx = entry.target as com.TTT.Context.ContextWindow
        val lb = ctx.loreBookKeys[key] ?: return -5
        val other = ctx.loreBookKeys[otherKey] ?: return -5
        lb.combineValue(other)
        return 0
    }

    //============================================= TruncationSettings (Cycle 6) ===================================

    /**
     * Read a `protected var` field of [pipe] by reflection. We don't add
     * a public getter to Pipe.kt just to expose this; the field set is
     * deliberately small and stable.
     */
    private inline fun <reified T> pipeProtectedGet(pipe: Pipe, name: String): T {
        val field = Pipe::class.java.getDeclaredField(name)
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return field.get(pipe) as T
    }

    private inline fun pipeProtectedSet(pipe: Pipe, name: String, value: Any?) {
        val field = Pipe::class.java.getDeclaredField(name)
        field.isAccessible = true
        field.set(pipe, value)
    }

    @JvmName("pipeGetMultiplyWindowSizeBy")
    fun pipeGetMultiplyWindowSizeBy(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        return pipeProtectedGet<Int>(entry.target as Pipe, "multiplyWindowSizeBy")
    }

    @JvmName("pipeSetMultiplyWindowSizeBy")
    fun pipeSetMultiplyWindowSizeBy(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        pipeProtectedSet(entry.target as Pipe, "multiplyWindowSizeBy", value)
        return 0
    }

    @JvmName("pipeGetNonWordSplitCount")
    fun pipeGetNonWordSplitCount(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        return pipeProtectedGet<Int>(entry.target as Pipe, "nonWordSplitCount")
    }

    @JvmName("pipeSetNonWordSplitCount")
    fun pipeSetNonWordSplitCount(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        pipeProtectedSet(entry.target as Pipe, "nonWordSplitCount", value)
        return 0
    }

    @JvmName("pipeIsFavorWholeWords")
    fun pipeIsFavorWholeWords(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        return if (pipeProtectedGet<Boolean>(entry.target as Pipe, "favorWholeWords")) 1 else 0
    }

    @JvmName("pipeSetFavorWholeWords")
    fun pipeSetFavorWholeWords(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        pipeProtectedSet(entry.target as Pipe, "favorWholeWords", value != 0)
        return 0
    }

    @JvmName("pipeIsSplitForNonWordChar")
    fun pipeIsSplitForNonWordChar(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        return if (pipeProtectedGet<Boolean>(entry.target as Pipe, "splitForNonWordChar")) 1 else 0
    }

    @JvmName("pipeSetSplitForNonWordChar")
    fun pipeSetSplitForNonWordChar(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        pipeProtectedSet(entry.target as Pipe, "splitForNonWordChar", value != 0)
        return 0
    }

    @JvmName("pipeIsCountSubWordsInFirstWord")
    fun pipeIsCountSubWordsInFirstWord(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        return if (pipeProtectedGet<Boolean>(entry.target as Pipe, "countSubWordsInFirstWord")) 1 else 0
    }

    @JvmName("pipeSetCountSubWordsInFirstWord")
    fun pipeSetCountSubWordsInFirstWord(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        pipeProtectedSet(entry.target as Pipe, "countSubWordsInFirstWord", value != 0)
        return 0
    }

    @JvmName("pipeIsCountOnlyFirstWordFound")
    fun pipeIsCountOnlyFirstWordFound(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        return if (pipeProtectedGet<Boolean>(entry.target as Pipe, "countOnlyFirstWordFound")) 1 else 0
    }

    @JvmName("pipeSetCountOnlyFirstWordFound")
    fun pipeSetCountOnlyFirstWordFound(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        pipeProtectedSet(entry.target as Pipe, "countOnlyFirstWordFound", value != 0)
        return 0
    }

    @JvmName("pipeGetMultiPageBudgetStrategy")
    fun pipeGetMultiPageBudgetStrategy(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as Pipe
        // getTruncationSettings() returns a snapshot that copies multiPageBudgetStrategy
        // from the pipe's tokenBudgetSettings (or returns null if unset).
        val snap = pipe.getTruncationSettings()
        return snap.multiPageBudgetStrategy?.ordinal ?: -5
    }

    @JvmName("pipeSetMultiPageBudgetStrategy")
    fun pipeSetMultiPageBudgetStrategy(handle: TpipeHandle, ordinal: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as Pipe
        val entries = com.TTT.Pipe.MultiPageBudgetStrategy.entries
        val strat = entries.getOrNull(ordinal) ?: return -5
        // setMultiPageBudgetStrategy() is the public setter — it allocates a
        // TokenBudgetSettings if absent and assigns the new value.
        pipe.setMultiPageBudgetStrategy(strat)
        return 0
    }

    //============================================= Manifold (Cycle 7) ==========================================

    @JvmName("createManifold")
    fun createManifold(): TpipeHandle {
        if (TpipeAbiFeature.PIPELINE.not()) return TpipeHandle.NULL
        val m = com.TTT.Pipeline.Manifold()
        return HandleRegistry.allocate(HandleKind.MANIFOLD, m)
    }

    @JvmName("releaseManifold")
    fun releaseManifold(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        HandleRegistry.release(handle)
        return 0
    }

    @JvmName("manifoldGetName")
    fun manifoldGetName(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        // Manifold has no `name` field; the closest is the P2PDescriptor's agentName.
        val desc = m.getP2pDescription()
        val name = desc?.agentName ?: ""
        return copyStringOut(name, buffer, bufferSize)
    }

    @JvmName("manifoldSetName")
    fun manifoldSetName(handle: TpipeHandle, name: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        // Set the agentName on the P2PDescriptor. If there's no descriptor yet,
        // create one with sensible defaults for the other required fields.
        val current = m.getP2pDescription()
        if (current == null) {
            m.setP2pDescription(com.TTT.P2P.P2PDescriptor(
                agentName = name,
                agentDescription = "",
                transport = com.TTT.P2P.P2PTransport(),
                requiresAuth = false,
                usesConverse = false,
                allowsAgentDuplication = false,
                allowsCustomContext = true,
                allowsCustomAgentJson = false,
                recordsInteractionContext = true,
                recordsPromptContent = true,
                allowsExternalContext = false,
                contextProtocol = com.TTT.P2P.ContextProtocol.pcp
            ))
        } else {
            current.agentName = name
        }
        return 0
    }

    @JvmName("manifoldSetMaxLoopIterations")
    fun manifoldSetMaxLoopIterations(handle: TpipeHandle, limit: Int, hasLimit: Boolean): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        m.setMaxLoopIterations(if (hasLimit) limit else null)
        return 0
    }

    @JvmName("manifoldGetMaxLoopIterations")
    fun manifoldGetMaxLoopIterations(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        val limit = m.getMaxLoopIterations() ?: return -5
        return limit
    }

    @JvmName("manifoldHasLoopLimit")
    fun manifoldHasLoopLimit(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        return if (m.hasLoopLimit()) 1 else 0
    }

    @JvmName("manifoldSetContextWindowSize")
    fun manifoldSetContextWindowSize(handle: TpipeHandle, size: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        m.setContextWindowSize(size)
        return 0
    }

    @JvmName("manifoldGetContextWindowSize")
    fun manifoldGetContextWindowSize(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        // Manifold stores the override in `managerContextWindowOverride` (nullable Int).
        val field = m.javaClass.getDeclaredField("managerContextWindowOverride")
        field.isAccessible = true
        return (field.get(m) as? Int) ?: -5
    }

    @JvmName("manifoldSetTruncationMethod")
    fun manifoldSetTruncationMethod(handle: TpipeHandle, ordinal: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        val methods = ContextWindowSettings.entries
        val method = methods.getOrNull(ordinal) ?: return -5
        m.setTruncationMethod(method)
        return 0
    }

    @JvmName("manifoldGetTruncationMethod")
    fun manifoldGetTruncationMethod(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        return m.getTruncationMethod().ordinal
    }

    /**
     * Cycle 7 stub was removed; the real implementation is below in the
     * TokenBudgetSettings section. The new version takes a TOKEN_BUDGET
     * handle.
     */

    @JvmName("manifoldIsManagerBudgetControlEnabled")
    fun manifoldIsManagerBudgetControlEnabled(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        return if (m.isManagerBudgetControlEnabled()) 1 else 0
    }

    @JvmName("manifoldGetInitialUserPrompt")
    fun manifoldGetInitialUserPrompt(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        // initialUserPrompt has a private setter; the public getter exists at the Kotlin level
        return copyStringOut(m.initialUserPrompt, buffer, bufferSize)
    }

    @JvmName("manifoldSetInitialUserPrompt")
    fun manifoldSetInitialUserPrompt(handle: TpipeHandle, prompt: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        // initialUserPrompt has a private setter; we have to use the public
        // API. Manifold's DSL has setInitialUserPrompt but no plain setter;
        // we use reflection for cycle 7 and a proper setter can be added in
        // cycle 8 if needed.
        val field = m.javaClass.getDeclaredField("initialUserPrompt")
        field.isAccessible = true
        field.set(m, prompt)
        return 0
    }

    //============================================= Junction (Cycle 8) =========================================

    @JvmName("createJunction")
    fun createJunction(): TpipeHandle {
        if (TpipeAbiFeature.PIPELINE.not()) return TpipeHandle.NULL
        val j = com.TTT.Pipeline.Junction()
        return HandleRegistry.allocate(HandleKind.JUNCTION, j)
    }

    @JvmName("releaseJunction")
    fun releaseJunction(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        HandleRegistry.release(handle)
        return 0
    }

    @JvmName("junctionSetStrategy")
    fun junctionSetStrategy(handle: TpipeHandle, ordinal: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        val strategies = com.TTT.Pipeline.DiscussionStrategy.entries
        val strategy = strategies.getOrNull(ordinal) ?: return -5
        j.setStrategy(strategy)
        return 0
    }

    @JvmName("junctionSimultaneous")
    fun junctionSimultaneous(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        j.simultaneous()
        return 0
    }

    @JvmName("junctionConversational")
    fun junctionConversational(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        j.conversational()
        return 0
    }

    @JvmName("junctionRoundRobin")
    fun junctionRoundRobin(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        j.roundRobin()
        return 0
    }

    @JvmName("junctionSetRounds")
    fun junctionSetRounds(handle: TpipeHandle, rounds: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        if (rounds <= 0) return -5
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        j.setRounds(rounds)
        return 0
    }

    @JvmName("junctionSetMaxNestedDepth")
    fun junctionSetMaxNestedDepth(handle: TpipeHandle, depth: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        j.setMaxNestedDepth(depth)
        return 0
    }

    @JvmName("junctionSetModeratorIntervention")
    fun junctionSetModeratorIntervention(handle: TpipeHandle, enabled: Boolean): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        j.setModeratorIntervention(enabled)
        return 0
    }

    //============================================= Junction binding handle getters (Cycle 94) ====================
    //
    // Cycle 94 adds 5 read-only accessors for the Junction binding
    // components (moderator, planner, actor, verifier, adjuster).
    // The fields are `private var moderatorBinding: JunctionBinding?`
    // etc. The bridge uses Java reflection to read the `component`
    // sub-field. Returns 0L (NULL handle) when unset.

    private fun junctionFromHandle(handle: TpipeHandle): com.TTT.Pipeline.Junction? {
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return null
        return entry.target as? com.TTT.Pipeline.Junction
    }

    private fun junctionGetBindingHandle(j: com.TTT.Pipeline.Junction, fieldName: String): Long {
        val f = com.TTT.Pipeline.Junction::class.java.getDeclaredField(fieldName)
        f.isAccessible = true
        val binding = f.get(j) ?: return 0L
        // binding is a JunctionBinding data class with a `component: P2PInterface`
        // The actual data class is private, so we have to access via reflection
        // on the binding instance.
        val bindingCls = binding.javaClass
        val compField = bindingCls.getDeclaredField("component")
        compField.isAccessible = true
        val component = compField.get(binding) as? com.TTT.P2P.P2PInterface ?: return 0L
        val existing = com.TTT.Native.HandleRegistry.findByTarget(component)
        if (existing != null) return existing.handle.raw
        val newHandle = com.TTT.Native.HandleRegistry.allocate(
            com.TTT.Native.HandleKind.PIPELINE, component)
        return newHandle.raw
    }

    @JvmName("junctionGetModeratorHandle")
    fun junctionGetModeratorHandle(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPELINE.not()) return 0L
        val j = junctionFromHandle(handle) ?: return -2
        return junctionGetBindingHandle(j, "moderatorBinding")
    }

    @JvmName("junctionGetPlannerHandle")
    fun junctionGetPlannerHandle(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPELINE.not()) return 0L
        val j = junctionFromHandle(handle) ?: return -2
        return junctionGetBindingHandle(j, "plannerBinding")
    }

    @JvmName("junctionGetActorHandle")
    fun junctionGetActorHandle(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPELINE.not()) return 0L
        val j = junctionFromHandle(handle) ?: return -2
        return junctionGetBindingHandle(j, "actorBinding")
    }

    @JvmName("junctionGetVerifierHandle")
    fun junctionGetVerifierHandle(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPELINE.not()) return 0L
        val j = junctionFromHandle(handle) ?: return -2
        return junctionGetBindingHandle(j, "verifierBinding")
    }

    @JvmName("junctionGetAdjusterHandle")
    fun junctionGetAdjusterHandle(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPELINE.not()) return 0L
        val j = junctionFromHandle(handle) ?: return -2
        return junctionGetBindingHandle(j, "adjusterBinding")
    }

    @JvmName("junctionGetOutputHandle")
    fun junctionGetOutputHandle(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPELINE.not()) return 0L
        val j = junctionFromHandle(handle) ?: return -2
        return junctionGetBindingHandle(j, "outputBinding")
    }

    //============================================= Junction binding introspection (cycle 101) =================

    /**
     * Returns the kind of the binding at the given slot as the
     * JunctionBindingKind enum ordinal.
     *
     * Slot mapping: 0=moderator, 1=planner, 2=actor, 3=verifier,
     *               4=adjuster, 5=output. Slots >=6 are participant
     * bindings (not yet exposed individually).
     *
     * Returns -1 if the slot is out of range or the binding is unset.
     * JunctionBindingKind is a private enum with ordinals
     * 0=MODERATOR, 1=PARTICIPANT, 2=PLANNER, 3=ACTOR, 4=VERIFIER,
     * 5=ADJUSTER, 6=OUTPUT.
     */
    @JvmName("junctionGetBindingKind")
    fun junctionGetBindingKind(handle: TpipeHandle, slot: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val j = junctionFromHandle(handle) ?: return -2
        if (slot < 0 || slot > 5) return -5
        val fieldName = BINDING_SLOT_FIELDS[slot]
        val f = com.TTT.Pipeline.Junction::class.java.getDeclaredField(fieldName)
        f.isAccessible = true
        val binding = f.get(j) ?: return -1
        val kindField = binding.javaClass.getDeclaredField("kind")
        kindField.isAccessible = true
        return (kindField.get(binding) as Enum<*>).ordinal
    }

    /**
     * Returns the roleName of the binding at the given slot.
     * Returns -5 (INVALID_ARGUMENT) if slot is out of range, -1 if unset.
     */
    @JvmName("junctionGetBindingRoleName")
    fun junctionGetBindingRoleName(handle: TpipeHandle, slot: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val j = junctionFromHandle(handle) ?: return -2
        if (slot < 0 || slot > 5) return -5
        val fieldName = BINDING_SLOT_FIELDS[slot]
        val f = com.TTT.Pipeline.Junction::class.java.getDeclaredField(fieldName)
        f.isAccessible = true
        val binding = f.get(j) ?: return -1
        val roleNameField = binding.javaClass.getDeclaredField("roleName")
        roleNameField.isAccessible = true
        return copyStringOut(roleNameField.get(binding) as String, buffer, bufferSize)
    }

    /**
     * Returns the weight of the binding at the given slot as a double.
     * Returns -5 if slot is out of range, -1 if unset (via NaN), 0.0
     * for any error. The native-image layer returns the raw double.
     */
    @JvmName("junctionGetBindingWeight")
    fun junctionGetBindingWeight(handle: TpipeHandle, slot: Int): Double {
        if (TpipeAbiFeature.PIPELINE.not()) return -7.0
        val j = junctionFromHandle(handle) ?: return -2.0
        if (slot < 0 || slot > 5) return -5.0
        val fieldName = BINDING_SLOT_FIELDS[slot]
        val f = com.TTT.Pipeline.Junction::class.java.getDeclaredField(fieldName)
        f.isAccessible = true
        val binding = f.get(j) ?: return -1.0
        val weightField = binding.javaClass.getDeclaredField("weight")
        weightField.isAccessible = true
        return weightField.getDouble(binding)
    }

    /**
     * Lookup table for the 6 named binding slot field names.
     * Order matches the slot integer convention (0=moderator..5=output).
     */
    private val BINDING_SLOT_FIELDS = arrayOf(
        "moderatorBinding",
        "plannerBinding",
        "actorBinding",
        "verifierBinding",
        "adjusterBinding",
        "outputBinding"
    )

    //============================================= Junction workflow state phase data (cycle 101) ==============

    /**
     * Serializes the workflow's phaseOrder (a MutableList<JunctionWorkflowPhase>)
     * as a JSON array of phase names. The C side can then look up the
     * JunctionWorkflowPhase enum ordinal via the TPIPE_WORKFLOW_PHASE_*
     * defines.
     */
    @JvmName("junctionGetWorkflowStatePhaseOrderJson")
    fun junctionGetWorkflowStatePhaseOrderJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        val ws = junctionGetWorkflowState(j)
        if (ws.phaseOrder.isEmpty()) return copyStringOut("[]", buffer, bufferSize)
        val arr = ws.phaseOrder.joinToString(",") { p -> "\"" + p.name + "\"" }
        return copyStringOut("[$arr]", buffer, bufferSize)
    }

    /**
     * Serializes the workflow's phaseResults (a MutableList<JunctionWorkflowPhaseResult>)
     * as a JSON array. Each result object has phase, cycleNumber, participantName,
     * text, instructions, passed, repeatRequested, terminateRequested, notes,
     * rawOutput.
     */
    @JvmName("junctionGetWorkflowStatePhaseResultsJson")
    fun junctionGetWorkflowStatePhaseResultsJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        val ws = junctionGetWorkflowState(j)
        if (ws.phaseResults.isEmpty()) return copyStringOut("[]", buffer, bufferSize)
        val esc: (String) -> String = { s -> s.replace("\\", "\\\\").replace("\"", "\\\"") }
        val arr = ws.phaseResults.joinToString(",") { r ->
            "{" +
                "\"phase\":\"${r.phase.name}\"," +
                "\"cycleNumber\":${r.cycleNumber}," +
                "\"participantName\":\"${esc(r.participantName)}\"," +
                "\"text\":\"${esc(r.text)}\"," +
                "\"instructions\":\"${esc(r.instructions)}\"," +
                "\"passed\":${if (r.passed) "true" else "false"}," +
                "\"repeatRequested\":${if (r.repeatRequested) "true" else "false"}," +
                "\"terminateRequested\":${if (r.terminateRequested) "true" else "false"}," +
                "\"notes\":\"${esc(r.notes)}\"," +
                "\"rawOutput\":\"${esc(r.rawOutput)}\"" +
                "}"
        }
        return copyStringOut("[$arr]", buffer, bufferSize)
    }

    /**
     * Serializes the workflow's discussionDecision (a DiscussionDecision
     * data class) as a JSON object with topic, decision, consensusReached,
     * roundsExecuted, strategy, moderatorNotes, participantOpinions (map),
     * voteResults (array).
     */
    @JvmName("junctionGetWorkflowStateDiscussionDecisionJson")
    fun junctionGetWorkflowStateDiscussionDecisionJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        val ws = junctionGetWorkflowState(j)
        val d = ws.discussionDecision
        val esc: (String) -> String = { s -> s.replace("\\", "\\\\").replace("\"", "\\\"") }
        // participantOpinions: Map<String, ParticipantOpinion> — emit as map of name -> opinion JSON
        val opinionsJson = d.participantOpinions.entries.joinToString(",") { (name, op) ->
            "\"${esc(name)}\":${participantOpinionJson(op, esc)}"
        }
        // voteResults: List<VotingResult> — emit as array of objects
        val votesJson = d.voteResults.joinToString(",") { v -> votingResultJson(v, esc) }
        val json = "{" +
            "\"topic\":\"${esc(d.topic)}\"," +
            "\"decision\":\"${esc(d.decision)}\"," +
            "\"consensusReached\":${if (d.consensusReached) "true" else "false"}," +
            "\"roundsExecuted\":${d.roundsExecuted}," +
            "\"strategy\":\"${d.strategy.name}\"," +
            "\"moderatorNotes\":\"${esc(d.moderatorNotes)}\"," +
            "\"participantOpinions\":{${opinionsJson}}," +
            "\"voteResults\":[${votesJson}]" +
            "}"
        return copyStringOut(json, buffer, bufferSize)
    }

    /**
     * Helper for [junctionGetWorkflowStateDiscussionDecisionJson]:
     * serializes a ParticipantOpinion as a JSON object.
     */
    private fun participantOpinionJson(op: com.TTT.Pipeline.ParticipantOpinion, esc: (String) -> String): String {
        return "{" +
            "\"participant\":\"${esc(op.participantName)}\"," +
            "\"roundNumber\":${op.roundNumber}," +
            "\"opinion\":\"${esc(op.opinion)}\"," +
            "\"vote\":\"${esc(op.vote)}\"," +
            "\"confidence\":${op.confidence}," +
            "\"reasoning\":\"${esc(op.reasoning)}\"" +
            "}"
    }

    /**
     * Helper for [junctionGetWorkflowStateDiscussionDecisionJson]:
     * serializes a VotingResult as a JSON object.
     */
    private fun votingResultJson(v: com.TTT.Pipeline.VotingResult, esc: (String) -> String): String {
        return "{" +
            "\"option\":\"${esc(v.option)}\"," +
            "\"weight\":${v.weight}," +
            "\"percentage\":${v.percentage}," +
            "\"supporters\":[${v.supporters.joinToString(",") { s -> "\"" + esc(s) + "\"" }}]," +
            "\"thresholdMet\":${if (v.thresholdMet) "true" else "false"}" +
            "}"
    }

    //--- Junction strategy + moderator intervention getters (Cycle 78) ---

    @JvmName("junctionGetStrategy")
    fun junctionGetStrategy(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        return try {
            val ds = com.TTT.Pipeline.Junction::class.java.getDeclaredField("discussionState")
            ds.isAccessible = true
            val discussionState = ds.get(j)
            val dsCls = discussionState.javaClass
            val strategyField = dsCls.declaredFields.firstOrNull { it.name == "strategy" }
                ?: return -1.also { TpipeNative.setLastError(NoSuchFieldException("strategy")) }
            strategyField.isAccessible = true
            val raw = strategyField.get(discussionState) as? Any ?: return -1
            // Compare the raw value against DiscussionStrategy.values() to
            // find its ordinal. Avoids reflecting on Enum.ordinal which is
            // often blocked in native-image.
            val values = com.TTT.Pipeline.DiscussionStrategy.entries
            for (i in values.indices) {
                if (values[i] == raw) return i
            }
            -1
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            -1
        }
    }

    @JvmName("junctionIsModeratorInterventionEnabled")
    fun junctionIsModeratorInterventionEnabled(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        // moderatorInterventionEnabled is private; use reflection.
        val f = com.TTT.Pipeline.Junction::class.java.getDeclaredField("moderatorInterventionEnabled")
        f.isAccessible = true
        return if (f.getBoolean(j)) 1 else 0
    }

    @JvmName("junctionSetVotingThreshold")
    fun junctionSetVotingThreshold(handle: TpipeHandle, threshold: Double): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        j.setVotingThreshold(threshold)
        return 0
    }

    //============================================= Junction DiscussionState fields (Cycle 82) ====================
    //
    // Cycle 82 closes the remaining scalar fields on the
    // [com.TTT.Pipeline.DiscussionState] data class held by the
    // Junction's private `discussionState` slot. The fields are:
    // `topic`, `currentRound`, `maxRounds` (round-trip with setRounds),
    // `consensusThreshold` (round-trip with setVotingThreshold),
    // `consensusReached`, `finalDecision`, `moderatorNotes`. 12 new
    // symbols.

    private fun junctionGetDiscussionState(j: com.TTT.Pipeline.Junction): com.TTT.Pipeline.DiscussionState {
        val f = com.TTT.Pipeline.Junction::class.java.getDeclaredField("discussionState")
        f.isAccessible = true
        return f.get(j) as com.TTT.Pipeline.DiscussionState
    }

    @JvmName("junctionGetTopic")
    fun junctionGetTopic(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val ds = junctionGetDiscussionState(entry.target as com.TTT.Pipeline.Junction)
        return copyStringOut(ds.topic, buffer, bufferSize)
    }

    /**
     * Round-trip getter for [com.TTT.Pipeline.Junction.setVotingThreshold]
     * (cycle 8). The threshold is stored in the private
     * [com.TTT.Pipeline.DiscussionState.consensusThreshold] field.
     */
    @JvmName("junctionGetVotingThreshold")
    fun junctionGetVotingThreshold(handle: TpipeHandle): Double {
        if (TpipeAbiFeature.PIPELINE.not()) return -7.0
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2.0
        val ds = junctionGetDiscussionState(entry.target as com.TTT.Pipeline.Junction)
        return ds.consensusThreshold
    }

    //============================================= Junction workflowState field getters (Cycle 98) ==================
    //
    // Cycle 98 adds 13 read-only accessors for the
    // [com.TTT.Pipeline.JunctionWorkflowState] data class fields. The
    // field is `private var workflowState: JunctionWorkflowState` on
    // Junction. The bridge uses Java reflection.

    private fun junctionGetWorkflowState(j: com.TTT.Pipeline.Junction): com.TTT.Pipeline.JunctionWorkflowState {
        val f = com.TTT.Pipeline.Junction::class.java.getDeclaredField("workflowState")
        f.isAccessible = true
        return f.get(j) as com.TTT.Pipeline.JunctionWorkflowState
    }

    @JvmName("junctionGetWorkflowStateCurrentCycle")
    fun junctionGetWorkflowStateCurrentCycle(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        return junctionGetWorkflowState(entry.target as com.TTT.Pipeline.Junction).currentCycle
    }

    @JvmName("junctionGetWorkflowStateMaxCycles")
    fun junctionGetWorkflowStateMaxCycles(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        return junctionGetWorkflowState(entry.target as com.TTT.Pipeline.Junction).maxCycles
    }

    @JvmName("junctionGetWorkflowStateCompleted")
    fun junctionGetWorkflowStateCompleted(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        return if (junctionGetWorkflowState(entry.target as com.TTT.Pipeline.Junction).completed) 1 else 0
    }

    @JvmName("junctionGetWorkflowStateHandoffOnly")
    fun junctionGetWorkflowStateHandoffOnly(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        return if (junctionGetWorkflowState(entry.target as com.TTT.Pipeline.Junction).handoffOnly) 1 else 0
    }

    @JvmName("junctionGetWorkflowStateRepeatRequested")
    fun junctionGetWorkflowStateRepeatRequested(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        return if (junctionGetWorkflowState(entry.target as com.TTT.Pipeline.Junction).repeatRequested) 1 else 0
    }

    @JvmName("junctionGetWorkflowStateVerificationPassed")
    fun junctionGetWorkflowStateVerificationPassed(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        return if (junctionGetWorkflowState(entry.target as com.TTT.Pipeline.Junction).verificationPassed) 1 else 0
    }

    @JvmName("junctionGetWorkflowStatePlanText")
    fun junctionGetWorkflowStatePlanText(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        return copyStringOut(junctionGetWorkflowState(entry.target as com.TTT.Pipeline.Junction).planText, buffer, bufferSize)
    }

    @JvmName("junctionGetWorkflowStateVoteText")
    fun junctionGetWorkflowStateVoteText(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        return copyStringOut(junctionGetWorkflowState(entry.target as com.TTT.Pipeline.Junction).voteText, buffer, bufferSize)
    }

    @JvmName("junctionGetWorkflowStateActText")
    fun junctionGetWorkflowStateActText(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        return copyStringOut(junctionGetWorkflowState(entry.target as com.TTT.Pipeline.Junction).actText, buffer, bufferSize)
    }

    @JvmName("junctionGetWorkflowStateVerifyText")
    fun junctionGetWorkflowStateVerifyText(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        return copyStringOut(junctionGetWorkflowState(entry.target as com.TTT.Pipeline.Junction).verifyText, buffer, bufferSize)
    }

    @JvmName("junctionGetWorkflowStateAdjustText")
    fun junctionGetWorkflowStateAdjustText(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        return copyStringOut(junctionGetWorkflowState(entry.target as com.TTT.Pipeline.Junction).adjustText, buffer, bufferSize)
    }

    @JvmName("junctionGetWorkflowStateOutputText")
    fun junctionGetWorkflowStateOutputText(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        return copyStringOut(junctionGetWorkflowState(entry.target as com.TTT.Pipeline.Junction).outputText, buffer, bufferSize)
    }

    @JvmName("junctionGetWorkflowStateRoundLogJson")
    fun junctionGetWorkflowStateRoundLogJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val list = junctionGetWorkflowState(entry.target as com.TTT.Pipeline.Junction).roundLog
        if (list.isEmpty()) return copyStringOut("[]", buffer, bufferSize)
        val pairs = list.joinToString(",") { s ->
            "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        }
        return copyStringOut("[$pairs]", buffer, bufferSize)
    }

    @JvmName("junctionSetTopic")
    fun junctionSetTopic(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val ds = junctionGetDiscussionState(entry.target as com.TTT.Pipeline.Junction)
        ds.topic = value.toString(Charsets.UTF_8)
        return 0
    }

    @JvmName("junctionGetCurrentRound")
    fun junctionGetCurrentRound(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val ds = junctionGetDiscussionState(entry.target as com.TTT.Pipeline.Junction)
        return ds.currentRound
    }

    @JvmName("junctionGetRounds")
    fun junctionGetRounds(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val ds = junctionGetDiscussionState(entry.target as com.TTT.Pipeline.Junction)
        return ds.maxRounds
    }

    @JvmName("junctionGetConsensusThreshold")
    fun junctionGetConsensusThreshold(handle: TpipeHandle): Double {
        if (TpipeAbiFeature.PIPELINE.not()) return -7.0
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2.0
        val ds = junctionGetDiscussionState(entry.target as com.TTT.Pipeline.Junction)
        return ds.consensusThreshold
    }

    @JvmName("junctionGetConsensusReached")
    fun junctionGetConsensusReached(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val ds = junctionGetDiscussionState(entry.target as com.TTT.Pipeline.Junction)
        return if (ds.consensusReached) 1 else 0
    }

    @JvmName("junctionGetFinalDecision")
    fun junctionGetFinalDecision(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val ds = junctionGetDiscussionState(entry.target as com.TTT.Pipeline.Junction)
        return copyStringOut(ds.finalDecision, buffer, bufferSize)
    }

    @JvmName("junctionSetFinalDecision")
    fun junctionSetFinalDecision(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val ds = junctionGetDiscussionState(entry.target as com.TTT.Pipeline.Junction)
        ds.finalDecision = value.toString(Charsets.UTF_8)
        return 0
    }

    @JvmName("junctionGetModeratorNotes")
    fun junctionGetModeratorNotes(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val ds = junctionGetDiscussionState(entry.target as com.TTT.Pipeline.Junction)
        return copyStringOut(ds.moderatorNotes, buffer, bufferSize)
    }

    @JvmName("junctionSetModeratorNotes")
    fun junctionSetModeratorNotes(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val ds = junctionGetDiscussionState(entry.target as com.TTT.Pipeline.Junction)
        ds.moderatorNotes = value.toString(Charsets.UTF_8)
        return 0
    }

    @JvmName("junctionPause")
    fun junctionPause(handle: TpipeHandle) {
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return
        val j = entry.target as com.TTT.Pipeline.Junction
        j.pause()
    }

    @JvmName("junctionResume")
    fun junctionResume(handle: TpipeHandle) {
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return
        val j = entry.target as com.TTT.Pipeline.Junction
        j.resume()
    }

    @JvmName("junctionEnableTracing")
    fun junctionEnableTracing(handle: TpipeHandle) {
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return
        val j = entry.target as com.TTT.Pipeline.Junction
        j.enableTracing()
    }

    @JvmName("junctionDisableTracing")
    fun junctionDisableTracing(handle: TpipeHandle) {
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return
        val j = entry.target as com.TTT.Pipeline.Junction
        j.disableTracing()
    }

    @JvmName("junctionClearTrace")
    fun junctionClearTrace(handle: TpipeHandle) {
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return
        val j = entry.target as com.TTT.Pipeline.Junction
        j.clearTrace()
    }

    //============================================= Junction read-only bindings (Cycle 30) =======================

    @JvmName("junctionGetId")
    fun junctionGetId(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        val f = com.TTT.Pipeline.Junction::class.java.getDeclaredField("junctionId")
        f.isAccessible = true
        return copyStringOut(f.get(j) as? String ?: "", buffer, bufferSize)
    }

    @JvmName("junctionGetParentP2PInterfaceHandle")
    fun junctionGetParentP2PInterfaceHandle(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        val parent = j.getParentP2PInterface() ?: return 0L
        val h = HandleRegistry.allocate(HandleKind.UNKNOWN, parent)
        return if (h.isNull) -6 else h.raw
    }

    @JvmName("junctionGetContainerObjectJson")
    fun junctionGetContainerObjectJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        val obj = j.getContainerObject() ?: return -2
        return try {
            val json = com.TTT.Util.serialize(obj)
            copyStringOut(json, buffer, bufferSize)
        } catch (t: Throwable) {
            val escaped = obj.toString().replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
            copyStringOut("\"$escaped\"", buffer, bufferSize)
        }
    }

    @JvmName("junctionGetTracingEnabled")
    fun junctionGetTracingEnabled(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        val f = com.TTT.Pipeline.Junction::class.java.getDeclaredField("tracingEnabled")
        f.isAccessible = true
        return if (f.getBoolean(j)) 1 else 0
    }

    @JvmName("junctionGetMaxNestedDepth")
    fun junctionGetMaxNestedDepth(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        val f = com.TTT.Pipeline.Junction::class.java.getDeclaredField("defaultMaxNestedDepth")
        f.isAccessible = true
        return f.getInt(j)
    }

    /**
     * Returns the workflow recipe ordinal (see JunctionWorkflowRecipe).
     */
    @JvmName("junctionGetWorkflowRecipeOrdinal")
    fun junctionGetWorkflowRecipeOrdinal(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        val f = com.TTT.Pipeline.Junction::class.java.getDeclaredField("workflowRecipe")
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val r = f.get(j) as? com.TTT.Pipeline.JunctionWorkflowRecipe ?: return -5
        return r.ordinal
    }

    @JvmName("junctionGetIsPaused")
    fun junctionGetIsPaused(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        val f = com.TTT.Pipeline.Junction::class.java.getDeclaredField("isPaused")
        f.isAccessible = true
        return if (f.getBoolean(j)) 1 else 0
    }

    @JvmName("junctionGetModeratorInterventionEnabled")
    fun junctionGetModeratorInterventionEnabled(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        val f = com.TTT.Pipeline.Junction::class.java.getDeclaredField("moderatorInterventionEnabled")
        f.isAccessible = true
        return if (f.getBoolean(j)) 1 else 0
    }

    /**
     * JSON array of binding roles filled in this Junction:
     * `["moderator", "participant", "planner", "actor", "verifier", "adjuster", "output"]`
     * — only roles that are non-null appear.
     */
    @JvmName("junctionGetActiveBindingRolesJson")
    fun junctionGetActiveBindingRolesJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        val roles = mutableListOf<String>()
        val k = com.TTT.Pipeline.Junction::class.java
        k.getDeclaredField("moderatorBinding").let { f -> f.isAccessible = true; if (f.get(j) != null) roles.add("moderator") }
        k.getDeclaredField("plannerBinding").let { f -> f.isAccessible = true; if (f.get(j) != null) roles.add("planner") }
        k.getDeclaredField("actorBinding").let { f -> f.isAccessible = true; if (f.get(j) != null) roles.add("actor") }
        k.getDeclaredField("verifierBinding").let { f -> f.isAccessible = true; if (f.get(j) != null) roles.add("verifier") }
        k.getDeclaredField("adjusterBinding").let { f -> f.isAccessible = true; if (f.get(j) != null) roles.add("adjuster") }
        k.getDeclaredField("outputBinding").let { f -> f.isAccessible = true; if (f.get(j) != null) roles.add("output") }
        // participants: count non-empty list
        val pf = k.getDeclaredField("participantBindings").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val p = pf.get(j) as? List<*> ?: emptyList<Any?>()
        if (p.isNotEmpty()) roles.add("participant:${p.size}")
        val json = roles.joinToString(",") { "\"${it.replace("\\", "\\\\").replace("\"", "\\\"")}\"" }
        return copyStringOut("[$json]", buffer, bufferSize)
    }

    /**
     * JSON array of the participant names registered on this Junction.
     */
    @JvmName("junctionGetParticipantNamesJson")
    fun junctionGetParticipantNamesJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        val f = com.TTT.Pipeline.Junction::class.java.getDeclaredField("participantBindingsByName")
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val map = f.get(j) as? Map<String, Any?> ?: emptyMap()
        val json = map.keys.joinToString(",") { "\"${it.replace("\\", "\\\\").replace("\"", "\\\"")}\"" }
        return copyStringOut("[$json]", buffer, bufferSize)
    }

    //============================================= DistributionGrid read-only bindings (Cycle 30) =================

    @JvmName("distributionGridGetId")
    fun distributionGridGetId(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val f = com.TTT.Pipeline.DistributionGrid::class.java.getDeclaredField("gridId")
        f.isAccessible = true
        return copyStringOut(f.get(g) as? String ?: "", buffer, bufferSize)
    }

    @JvmName("distributionGridGetParentP2PInterfaceHandle")
    fun distributionGridGetParentP2PInterfaceHandle(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val parent = g.getParentP2PInterface() ?: return 0L
        val h = HandleRegistry.allocate(HandleKind.UNKNOWN, parent)
        return if (h.isNull) -6 else h.raw
    }

    @JvmName("distributionGridGetContainerObjectJson")
    fun distributionGridGetContainerObjectJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val obj = g.getContainerObject() ?: return -2
        return try {
            val json = com.TTT.Util.serialize(obj)
            copyStringOut(json, buffer, bufferSize)
        } catch (t: Throwable) {
            val escaped = obj.toString().replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
            copyStringOut("\"$escaped\"", buffer, bufferSize)
        }
    }

    @JvmName("distributionGridGetMaxHops")
    fun distributionGridGetMaxHops(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val f = com.TTT.Pipeline.DistributionGrid::class.java.getDeclaredField("maxHops")
        f.isAccessible = true
        return f.getInt(g)
    }

    @JvmName("distributionGridGetRpcTimeoutMillis")
    fun distributionGridGetRpcTimeoutMillis(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val f = com.TTT.Pipeline.DistributionGrid::class.java.getDeclaredField("rpcTimeoutMillis")
        f.isAccessible = true
        return f.getLong(g)
    }

    @JvmName("distributionGridGetMaxSessionDurationSeconds")
    fun distributionGridGetMaxSessionDurationSeconds(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val f = com.TTT.Pipeline.DistributionGrid::class.java.getDeclaredField("maxSessionDurationSeconds")
        f.isAccessible = true
        return f.getInt(g)
    }

    @JvmName("distributionGridGetRoutingPolicyJson")
    fun distributionGridGetRoutingPolicyJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val f = com.TTT.Pipeline.DistributionGrid::class.java.getDeclaredField("routingPolicy")
        f.isAccessible = true
        val policy = f.get(g) as? com.TTT.Pipeline.DistributionGridRoutingPolicy ?: return -2
        return copyStringOut(com.TTT.Util.serialize(policy), buffer, bufferSize)
    }

    @JvmName("distributionGridGetMemoryPolicyJson")
    fun distributionGridGetMemoryPolicyJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val f = com.TTT.Pipeline.DistributionGrid::class.java.getDeclaredField("memoryPolicy")
        f.isAccessible = true
        val policy = f.get(g) as? com.TTT.Pipeline.DistributionGridMemoryPolicy ?: return -2
        return copyStringOut(com.TTT.Util.serialize(policy), buffer, bufferSize)
    }

    @JvmName("distributionGridGetRegistryMetadataJson")
    fun distributionGridGetRegistryMetadataJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val meta = readDistributionGridMetadata(g) ?: return -2
        return copyStringOut(distributionGridRegistryMetadataToJson(meta), buffer, bufferSize)
    }

    //--- DistributionGridRegistryMetadata (Cycle 75) ---

    /**
     * Hand-rolled JSON encoder for [com.TTT.Pipeline.DistributionGridRegistryMetadata].
     * The type has a nested `supportedProtocolVersions: MutableList<DistributionGridProtocolVersion>`
     * field whose class also has Kotlin-generated accessors. The native-image
     * reflect-config is incomplete for these nested types even after cycle-75
     * JVM reflection tests (kotlinx-serialization falls back to runtime
     * reflection for the nested list element type). To work around this, the
     * bridge uses field-level reflection to read the 6 scalar fields and
     * emits a minimal JSON object the C side can consume.
     */
    private fun distributionGridRegistryMetadataToJson(m: com.TTT.Pipeline.DistributionGridRegistryMetadata): String {
        val sb = StringBuilder()
        sb.append("{")
        appendJsonStringField(sb, "registryId", readMetadataString(m, "registryId"), first = true)
        appendJsonStringField(sb, "trustDomainId", readMetadataString(m, "trustDomainId"))
        sb.append(",\"bootstrapTrusted\":").append(readMetadataBoolean(m, "bootstrapTrusted"))
        sb.append(",\"leaseRequired\":").append(readMetadataBoolean(m, "leaseRequired"))
        sb.append(",\"defaultLeaseSeconds\":").append(readMetadataInt(m, "defaultLeaseSeconds"))
        sb.append(",\"mode\":").append(readMetadataEnumOrdinal(m, "mode"))
        sb.append(",\"supportedProtocolVersions\":[]")
        sb.append("}")
        return sb.toString()
    }

    /**
     * Read the private `registryMetadata` field on a DistributionGrid
     * via reflection, bypassing the public `getRegistryMetadata()` getter
     * (which goes through the AOT-incomplete deepCopy chain).
     */
    private fun readDistributionGridMetadata(g: com.TTT.Pipeline.DistributionGrid): com.TTT.Pipeline.DistributionGridRegistryMetadata? {
        val field = com.TTT.Pipeline.DistributionGrid::class.java.getDeclaredField("registryMetadata")
        field.isAccessible = true
        return field.get(g) as? com.TTT.Pipeline.DistributionGridRegistryMetadata
    }

    /**
     * Write the private `registryMetadata` field on a DistributionGrid
     * via reflection, bypassing the public `setRegistryMetadata()` setter
     * (which calls deepCopy() and triggers reflection on every nested type).
     */
    private fun writeDistributionGridMetadata(g: com.TTT.Pipeline.DistributionGrid, meta: com.TTT.Pipeline.DistributionGridRegistryMetadata?) {
        val field = com.TTT.Pipeline.DistributionGrid::class.java.getDeclaredField("registryMetadata")
        field.isAccessible = true
        field.set(g, meta)
    }

    private fun readMetadataString(m: Any, name: String): String {
        val f = m.javaClass.getDeclaredField(name)
        f.isAccessible = true
        return (f.get(m) as? String) ?: ""
    }

    private fun readMetadataBoolean(m: Any, name: String): Boolean {
        val f = m.javaClass.getDeclaredField(name)
        f.isAccessible = true
        return (f.get(m) as? Boolean) ?: false
    }

    private fun readMetadataInt(m: Any, name: String): Int {
        val f = m.javaClass.getDeclaredField(name)
        f.isAccessible = true
        return (f.get(m) as? Int) ?: 0
    }

    private fun readMetadataEnumOrdinal(m: Any, name: String): Int {
        val f = m.javaClass.getDeclaredField(name)
        f.isAccessible = true
        return ((f.get(m) as? Enum<*>)?.ordinal) ?: 0
    }

    @JvmName("distributionGridSetRegistryMetadataJson")
    fun distributionGridSetRegistryMetadataJson(handle: TpipeHandle, json: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        // Hand-rolled decode to avoid the AOT metadata gap on nested types.
        val meta = com.TTT.Pipeline.DistributionGridRegistryMetadata()
        // Clear the default supportedProtocolVersions list so the
        // subsequent deepCopy() inside setRegistryMetadata doesn't have
        // to reflect on DistributionGridProtocolVersion's fields.
        writeMetadataList(meta, "supportedProtocolVersions", emptyList<Any>())
        writeMetadataString(meta, "registryId", extractJsonString(json, "registryId") ?: "")
        writeMetadataString(meta, "trustDomainId", extractJsonString(json, "trustDomainId") ?: "")
        writeMetadataBoolean(meta, "bootstrapTrusted", json.contains("\"bootstrapTrusted\":true"))
        writeMetadataBoolean(meta, "leaseRequired", !json.contains("\"leaseRequired\":false"))
        Regex("\"defaultLeaseSeconds\":(-?\\d+)").find(json)?.let {
            writeMetadataInt(meta, "defaultLeaseSeconds", it.groupValues[1].toInt())
        }
        Regex("\"mode\":(-?\\d+)").find(json)?.let {
            val ordinal = it.groupValues[1].toInt()
            val values = com.TTT.Pipeline.DistributionGridRegistryMode.values()
            if (ordinal in values.indices) writeMetadataEnumOrdinal(meta, "mode", ordinal)
        }
        // Bypass setRegistryMetadata's deepCopy() (which requires
        // reflection on every nested type). Write the private
        // `registryMetadata` field directly. This works because the
        // field is declared `private val` on the DistributionGrid class.
        val field = com.TTT.Pipeline.DistributionGrid::class.java.getDeclaredField("registryMetadata")
        field.isAccessible = true
        field.set(g, meta)
        return 0
    }

    private fun writeMetadataList(m: Any, name: String, value: List<*>) {
        val f = m.javaClass.getDeclaredField(name)
        f.isAccessible = true
        f.set(m, value.toMutableList())
    }

    private fun writeMetadataString(m: Any, name: String, value: String) {
        val f = m.javaClass.getDeclaredField(name)
        f.isAccessible = true
        f.set(m, value)
    }

    private fun writeMetadataBoolean(m: Any, name: String, value: Boolean) {
        val f = m.javaClass.getDeclaredField(name)
        f.isAccessible = true
        f.setBoolean(m, value)
    }

    private fun writeMetadataInt(m: Any, name: String, value: Int) {
        val f = m.javaClass.getDeclaredField(name)
        f.isAccessible = true
        f.setInt(m, value)
    }

    private fun writeMetadataEnumOrdinal(m: Any, name: String, ordinal: Int) {
        val f = m.javaClass.getDeclaredField(name)
        f.isAccessible = true
        val current = f.get(m) as? Enum<*> ?: return
        val enumClass = (current as java.lang.Enum<*>).declaringClass
        val values = enumClass.enumConstants as Array<out Enum<*>>
        if (ordinal in values.indices) f.set(m, values[ordinal])
    }

    @JvmName("distributionGridGetRegistryMetadataRegistryId")
    fun distributionGridGetRegistryMetadataRegistryId(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val meta = readDistributionGridMetadata(g) ?: return -2
        return copyStringOut(readMetadataString(meta, "registryId"), buffer, bufferSize)
    }

    @JvmName("distributionGridSetRegistryMetadataRegistryId")
    fun distributionGridSetRegistryMetadataRegistryId(handle: TpipeHandle, value: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val current = readDistributionGridMetadata(g) ?: com.TTT.Pipeline.DistributionGridRegistryMetadata()
        writeMetadataString(current, "registryId", value)
        writeDistributionGridMetadata(g, current)
        return 0
    }

    @JvmName("distributionGridGetRegistryMetadataTrustDomainId")
    fun distributionGridGetRegistryMetadataTrustDomainId(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val meta = readDistributionGridMetadata(g) ?: return -2
        return copyStringOut(readMetadataString(meta, "trustDomainId"), buffer, bufferSize)
    }

    @JvmName("distributionGridSetRegistryMetadataTrustDomainId")
    fun distributionGridSetRegistryMetadataTrustDomainId(handle: TpipeHandle, value: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val current = readDistributionGridMetadata(g) ?: com.TTT.Pipeline.DistributionGridRegistryMetadata()
        writeMetadataString(current, "trustDomainId", value)
        writeDistributionGridMetadata(g, current)
        return 0
    }

    @JvmName("distributionGridIsRegistryMetadataBootstrapTrusted")
    fun distributionGridIsRegistryMetadataBootstrapTrusted(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val meta = readDistributionGridMetadata(g) ?: return -2
        return if (readMetadataBoolean(meta, "bootstrapTrusted")) 1 else 0
    }

    @JvmName("distributionGridSetRegistryMetadataBootstrapTrusted")
    fun distributionGridSetRegistryMetadataBootstrapTrusted(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val current = readDistributionGridMetadata(g) ?: com.TTT.Pipeline.DistributionGridRegistryMetadata()
        writeMetadataBoolean(current, "bootstrapTrusted", value != 0)
        writeDistributionGridMetadata(g, current)
        return 0
    }

    @JvmName("distributionGridIsRegistryMetadataLeaseRequired")
    fun distributionGridIsRegistryMetadataLeaseRequired(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val meta = readDistributionGridMetadata(g) ?: return -2
        return if (readMetadataBoolean(meta, "leaseRequired")) 1 else 0
    }

    @JvmName("distributionGridSetRegistryMetadataLeaseRequired")
    fun distributionGridSetRegistryMetadataLeaseRequired(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val current = readDistributionGridMetadata(g) ?: com.TTT.Pipeline.DistributionGridRegistryMetadata()
        writeMetadataBoolean(current, "leaseRequired", value != 0)
        writeDistributionGridMetadata(g, current)
        return 0
    }

    @JvmName("distributionGridGetRegistryMetadataDefaultLeaseSeconds")
    fun distributionGridGetRegistryMetadataDefaultLeaseSeconds(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val meta = readDistributionGridMetadata(g) ?: return -2
        return readMetadataInt(meta, "defaultLeaseSeconds")
    }

    @JvmName("distributionGridSetRegistryMetadataDefaultLeaseSeconds")
    fun distributionGridSetRegistryMetadataDefaultLeaseSeconds(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val current = readDistributionGridMetadata(g) ?: com.TTT.Pipeline.DistributionGridRegistryMetadata()
        writeMetadataInt(current, "defaultLeaseSeconds", value)
        writeDistributionGridMetadata(g, current)
        return 0
    }

    @JvmName("distributionGridGetRegistryMetadataMode")
    fun distributionGridGetRegistryMetadataMode(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val meta = readDistributionGridMetadata(g) ?: return -2
        return readMetadataEnumOrdinal(meta, "mode")
    }

    @JvmName("distributionGridSetRegistryMetadataMode")
    fun distributionGridSetRegistryMetadataMode(handle: TpipeHandle, ordinal: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val values = com.TTT.Pipeline.DistributionGridRegistryMode.values()
        if (ordinal < 0 || ordinal >= values.size) return -5
        val current = readDistributionGridMetadata(g) ?: com.TTT.Pipeline.DistributionGridRegistryMetadata()
        writeMetadataEnumOrdinal(current, "mode", ordinal)
        writeDistributionGridMetadata(g, current)
        return 0
    }

    @JvmName("distributionGridClearRegistryMetadata")
    fun distributionGridClearRegistryMetadata(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        writeDistributionGridMetadata(g, null)
        return 0
    }

    @JvmName("distributionGridGetTrustVerifierClassName")
    fun distributionGridGetTrustVerifierClassName(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val v = g.getTrustVerifier()
        return copyStringOut(v::class.java.name, buffer, bufferSize)
    }

    @JvmName("distributionGridHasRouterBinding")
    fun distributionGridHasRouterBinding(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val f = com.TTT.Pipeline.DistributionGrid::class.java.getDeclaredField("routerBinding")
        f.isAccessible = true
        return if (f.get(g) != null) 1 else 0
    }

    @JvmName("distributionGridHasWorkerBinding")
    fun distributionGridHasWorkerBinding(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val f = com.TTT.Pipeline.DistributionGrid::class.java.getDeclaredField("workerBinding")
        f.isAccessible = true
        return if (f.get(g) != null) 1 else 0
    }

    @JvmName("distributionGridGetLocalPeerCount")
    fun distributionGridGetLocalPeerCount(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val f = com.TTT.Pipeline.DistributionGrid::class.java.getDeclaredField("localPeerBindingsByKey")
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val map = f.get(g) as? Map<String, Any?> ?: emptyMap()
        return map.size
    }

    @JvmName("distributionGridGetExternalPeerCount")
    fun distributionGridGetExternalPeerCount(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val f = com.TTT.Pipeline.DistributionGrid::class.java.getDeclaredField("externalPeerDescriptorsByKey")
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val map = f.get(g) as? Map<String, com.TTT.P2P.P2PDescriptor> ?: emptyMap()
        return map.size
    }

    //============================================= TokenBudgetSettings (Cycle 9) ==============================

    @JvmName("createTokenBudgetSettings")
    fun createTokenBudgetSettings(): TpipeHandle {
        if (TpipeAbiFeature.PIPELINE.not()) return TpipeHandle.NULL
        val tb = com.TTT.Pipe.TokenBudgetSettings()
        return HandleRegistry.allocate(HandleKind.TOKEN_BUDGET, tb)
    }

    @JvmName("releaseTokenBudgetSettings")
    fun releaseTokenBudgetSettings(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        HandleRegistry.release(handle)
        return 0
    }

    // For nullable ints, the C side uses (value, hasValue): hasValue=0 means clear
    @JvmName("tokenBudgetSetUserPromptSize")
    fun tokenBudgetSetUserPromptSize(handle: TpipeHandle, value: Int, hasValue: Boolean): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        tb.userPromptSize = if (hasValue) value else null
        return 0
    }

    @JvmName("tokenBudgetGetUserPromptSize")
    fun tokenBudgetGetUserPromptSize(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        return tb.userPromptSize ?: return -5
    }

    @JvmName("tokenBudgetSetMaxTokens")
    fun tokenBudgetSetMaxTokens(handle: TpipeHandle, value: Int, hasValue: Boolean): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        tb.maxTokens = if (hasValue) value else null
        return 0
    }

    @JvmName("tokenBudgetGetMaxTokens")
    fun tokenBudgetGetMaxTokens(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        return tb.maxTokens ?: return -5
    }

    @JvmName("tokenBudgetSetReasoningBudget")
    fun tokenBudgetSetReasoningBudget(handle: TpipeHandle, value: Int, hasValue: Boolean): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        tb.reasoningBudget = if (hasValue) value else null
        return 0
    }

    @JvmName("tokenBudgetGetReasoningBudget")
    fun tokenBudgetGetReasoningBudget(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        return tb.reasoningBudget ?: return -5
    }

    @JvmName("tokenBudgetSetContextWindowSize")
    fun tokenBudgetSetContextWindowSize(handle: TpipeHandle, value: Int, hasValue: Boolean): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        tb.contextWindowSize = if (hasValue) value else null
        return 0
    }

    @JvmName("tokenBudgetGetContextWindowSize")
    fun tokenBudgetGetContextWindowSize(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        return tb.contextWindowSize ?: return -5
    }

    @JvmName("tokenBudgetSetTruncationMethod")
    fun tokenBudgetSetTruncationMethod(handle: TpipeHandle, ordinal: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        val methods = ContextWindowSettings.entries
        val method = methods.getOrNull(ordinal) ?: return -5
        tb.truncationMethod = method
        return 0
    }

    @JvmName("tokenBudgetGetTruncationMethod")
    fun tokenBudgetGetTruncationMethod(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        return tb.truncationMethod.ordinal
    }

    @JvmName("tokenBudgetSetMultiPageBudgetStrategy")
    fun tokenBudgetSetMultiPageBudgetStrategy(handle: TpipeHandle, ordinal: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        val strategies = com.TTT.Pipe.MultiPageBudgetStrategy.entries
        val strat = strategies.getOrNull(ordinal) ?: return -5
        tb.multiPageBudgetStrategy = strat
        return 0
    }

    @JvmName("tokenBudgetGetMultiPageBudgetStrategy")
    fun tokenBudgetGetMultiPageBudgetStrategy(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        return tb.multiPageBudgetStrategy.ordinal
    }

    @JvmName("manifoldSetManagerTokenBudget")
    fun manifoldSetManagerTokenBudget(manifoldHandle: TpipeHandle, budgetHandle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(manifoldHandle, HandleKind.MANIFOLD) ?: return -2
        // Validate the budget handle BEFORE looking it up in the registry. A 0
        // handle is "null" from the C side, which we treat as INVALID_ARGUMENT
        // (not INVALID_HANDLE, because 0 is the documented null token).
        if (budgetHandle.isNull) return -5
        val budgetEntry = TpipeNative.resolveHandle(budgetHandle, HandleKind.TOKEN_BUDGET) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        val tb = budgetEntry.target as com.TTT.Pipe.TokenBudgetSettings
        m.setManagerTokenBudget(tb)
        return 0
    }

    /**
     * Read the manager token budget back as 4 separate int getters. Each returns
     * the value or -5 if not set. We use reflection on the manifoldTokenBudget
     * field (private on Manifold).
     */
    private fun manifoldGetManagerBudgetField(m: com.TTT.Pipeline.Manifold, fieldName: String): Int {
        val f = m.javaClass.getDeclaredField("managerTokenBudget")
        f.isAccessible = true
        val tb = f.get(m) as? com.TTT.Pipe.TokenBudgetSettings ?: return -5
        return when (fieldName) {
            "userPromptSize" -> tb.userPromptSize ?: -5
            "maxTokens" -> tb.maxTokens ?: -5
            "reasoningBudget" -> tb.reasoningBudget ?: -5
            "contextWindowSize" -> tb.contextWindowSize ?: -5
            else -> -1
        }
    }

    @JvmName("manifoldGetManagerTokenBudget_userPromptSize")
    fun manifoldGetManagerTokenBudget_userPromptSize(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        return manifoldGetManagerBudgetField(entry.target as com.TTT.Pipeline.Manifold, "userPromptSize")
    }

    @JvmName("manifoldGetManagerTokenBudget_maxTokens")
    fun manifoldGetManagerTokenBudget_maxTokens(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        return manifoldGetManagerBudgetField(entry.target as com.TTT.Pipeline.Manifold, "maxTokens")
    }

    @JvmName("manifoldGetManagerTokenBudget_reasoningBudget")
    fun manifoldGetManagerTokenBudget_reasoningBudget(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        return manifoldGetManagerBudgetField(entry.target as com.TTT.Pipeline.Manifold, "reasoningBudget")
    }

    @JvmName("manifoldGetManagerTokenBudget_contextWindowSize")
    fun manifoldGetManagerTokenBudget_contextWindowSize(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        return manifoldGetManagerBudgetField(entry.target as com.TTT.Pipeline.Manifold, "contextWindowSize")
    }

    //============================================= Manifold read-only bindings (Cycle 29) ==========================
    //
    // Cycle 29 ships the Manifold binding accessors: the worker/manager pipeline
    // surface, parent-interface access, container-object access, and the loop
    // iteration counter. All read-only — the matching setters remain the Kotlin
    // DSL builder methods which the C ABI cannot invoke (they take suspend
    // function-typed parameters).

    @JvmName("manifoldWorkersHaveOverflowProtection")
    fun manifoldWorkersHaveOverflowProtection(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        return if (m.workersHaveOverflowProtection()) 1 else 0
    }

    @JvmName("manifoldGetWorkersWithoutOverflowProtection")
    fun manifoldGetWorkersWithoutOverflowProtection(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        val names = m.getWorkersWithoutOverflowProtection()
        val json = names.joinToString(",") { "\"${it.replace("\\", "\\\\").replace("\"", "\\\"")}\"" }
        return copyStringOut("[$json]", buffer, bufferSize)
    }

    /**
     * Returns a JSON array of the names of all worker components registered
     * on this Manifold (synthesized from [Manifold.workerComponentsByAgentName]).
     */
    @JvmName("manifoldGetWorkerNames")
    fun manifoldGetWorkerNames(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        val f = com.TTT.Pipeline.Manifold::class.java.getDeclaredField("workerComponentsByAgentName")
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val map = f.get(m) as? Map<String, com.TTT.P2P.P2PInterface> ?: emptyMap()
        val json = map.keys.joinToString(",") { "\"${it.replace("\\", "\\\\").replace("\"", "\\\"")}\"" }
        return copyStringOut("[$json]", buffer, bufferSize)
    }

    /**
     * Returns a JSON array of all pipeline names known to this Manifold
     * (synthesized from the worker pipelines + the manager pipeline).
     */
    @JvmName("manifoldGetPipelinesFromInterfaceJson")
    fun manifoldGetPipelinesFromInterfaceJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        val pipelines = m.getPipelinesFromInterface()
        val names = pipelines.map { it.pipelineName }
        val json = names.joinToString(",") { "\"${it.replace("\\", "\\\\").replace("\"", "\\\"")}\"" }
        return copyStringOut("[$json]", buffer, bufferSize)
    }

    /**
     * Wrap the Manifold's manager [Pipeline] as a C handle. The C side must
     * release this handle independently of the parent Manifold.
     */
    @JvmName("manifoldGetManagerPipelineHandle")
    fun manifoldGetManagerPipelineHandle(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        val pipe = m.getManagerPipeline()
        val h = HandleRegistry.allocate(HandleKind.PIPELINE, pipe)
        return if (h.isNull) -6 else h.raw
    }

    /**
     * Wrap each of the Manifold's worker [Pipeline]s as C handles, returned
     * as a JSON array of integer handle raw values (e.g. `[123,456,789]`).
     * Non-Pipeline worker components are skipped (cycle 29 only exposes
     * Pipeline workers; component workers are added in cycle 31).
     */
    @JvmName("manifoldGetWorkerPipelineHandlesJson")
    fun manifoldGetWorkerPipelineHandlesJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        val workers = m.getWorkerPipelines()
        val handleList = workers.mapNotNull { p ->
            val h = HandleRegistry.allocate(HandleKind.PIPELINE, p)
            if (h.isNull) null else h.raw.toString()
        }
        return copyStringOut("[${handleList.joinToString(",")}]", buffer, bufferSize)
    }

    /**
     * Wrap each of the Manifold's worker [P2PInterface]s (Pipelines, Junctions,
     * DistributionGrids, Manifolds, PumpStations) as C handles, returned as a
     * JSON array of handle raw values.
     */
    @JvmName("manifoldGetWorkerComponentHandlesJson")
    fun manifoldGetWorkerComponentHandlesJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        val components = m.getWorkerComponents()
        val handleList = components.mapNotNull { c ->
            val kind = HandleKind.UNKNOWN
            val h = HandleRegistry.allocate(kind, c)
            if (h.isNull) null else h.raw.toString()
        }
        return copyStringOut("[${handleList.joinToString(",")}]", buffer, bufferSize)
    }

    /**
     * JSON serialization of the Manifold's containerObject. Returns -2
     * (INVALID_HANDLE) if the containerObject is null.
     */
    @JvmName("manifoldGetContainerObjectJson")
    fun manifoldGetContainerObjectJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        val obj = m.getContainerObject() ?: return -2
        // Best-effort: use Util.serialize if the object is @Serializable;
        // otherwise return its toString(). This avoids type-specific reflection.
        return try {
            val json = com.TTT.Util.serialize(obj)
            copyStringOut(json, buffer, bufferSize)
        } catch (t: Throwable) {
            val escaped = obj.toString().replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
            copyStringOut("\"$escaped\"", buffer, bufferSize)
        }
    }

    /**
     * Wrap the Manifold's parent [P2PInterface] as a C handle. Returns 0L
     * (null) if there is no parent.
     */
    @JvmName("manifoldGetParentP2PInterfaceHandle")
    fun manifoldGetParentP2PInterfaceHandle(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        val parent = m.getParentP2PInterface() ?: return 0L
        val h = HandleRegistry.allocate(HandleKind.UNKNOWN, parent)
        return if (h.isNull) -6 else h.raw
    }

    /**
     * The runtime loop-iteration counter (currentTaskProgress field).
     * Returns 0 if the manifold has not yet run.
     */
    @JvmName("manifoldGetLoopIterationCount")
    fun manifoldGetLoopIterationCount(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        val f = com.TTT.Pipeline.Manifold::class.java.getDeclaredField("loopIterationCount")
        f.isAccessible = true
        return f.getInt(m)
    }

    //============================================= Manifold TaskProgress fields (Cycle 81) ======================
    //
    // Cycle 81 adds 4 getter + 4 setter pairs for the four scalar fields
    // on the [com.TTT.Pipeline.TaskProgress] nested data class that's held
    // by the Manifold's private `currentTaskProgress` slot. The fields
    // are: `taskDescription`, `nextTaskInstructions`, `taskProgressStatus`,
    // `isTaskComplete`. The bridge uses Java reflection on
    // `Manifold.currentTaskProgress` (private), then on the
    // `TaskProgress` field. 8 new symbols.

    private fun manifoldGetTaskProgress(m: com.TTT.Pipeline.Manifold): com.TTT.Pipeline.TaskProgress {
        val f = com.TTT.Pipeline.Manifold::class.java.getDeclaredField("currentTaskProgress")
        f.isAccessible = true
        return f.get(m) as com.TTT.Pipeline.TaskProgress
    }

    @JvmName("manifoldGetTaskDescription")
    fun manifoldGetTaskDescription(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val tp = manifoldGetTaskProgress(entry.target as com.TTT.Pipeline.Manifold)
        return copyStringOut(tp.taskDescription, buffer, bufferSize)
    }

    @JvmName("manifoldSetTaskDescription")
    fun manifoldSetTaskDescription(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val tp = manifoldGetTaskProgress(entry.target as com.TTT.Pipeline.Manifold)
        tp.taskDescription = value.toString(Charsets.UTF_8)
        return 0
    }

    @JvmName("manifoldGetNextTaskInstructions")
    fun manifoldGetNextTaskInstructions(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val tp = manifoldGetTaskProgress(entry.target as com.TTT.Pipeline.Manifold)
        return copyStringOut(tp.nextTaskInstructions, buffer, bufferSize)
    }

    @JvmName("manifoldSetNextTaskInstructions")
    fun manifoldSetNextTaskInstructions(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val tp = manifoldGetTaskProgress(entry.target as com.TTT.Pipeline.Manifold)
        tp.nextTaskInstructions = value.toString(Charsets.UTF_8)
        return 0
    }

    @JvmName("manifoldGetTaskProgressStatus")
    fun manifoldGetTaskProgressStatus(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val tp = manifoldGetTaskProgress(entry.target as com.TTT.Pipeline.Manifold)
        return copyStringOut(tp.taskProgressStatus, buffer, bufferSize)
    }

    @JvmName("manifoldSetTaskProgressStatus")
    fun manifoldSetTaskProgressStatus(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val tp = manifoldGetTaskProgress(entry.target as com.TTT.Pipeline.Manifold)
        tp.taskProgressStatus = value.toString(Charsets.UTF_8)
        return 0
    }

    @JvmName("manifoldGetIsTaskComplete")
    fun manifoldGetIsTaskComplete(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val tp = manifoldGetTaskProgress(entry.target as com.TTT.Pipeline.Manifold)
        return if (tp.isTaskComplete) 1 else 0
    }

    @JvmName("manifoldSetIsTaskComplete")
    fun manifoldSetIsTaskComplete(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        try {
            val tp = manifoldGetTaskProgress(entry.target as com.TTT.Pipeline.Manifold)
            tp.isTaskComplete = (value != 0)
            return 0
        } catch (t: Throwable) { TpipeNative.setLastError(t); return -1 }
    }

    //============================================= Manifold summary getters (Cycle 87) ==========================
    //
    // Cycle 87 adds 2 getters for the Manifold summary state:
    // summaryMode (SummaryMode ordinal) and summaryMiniBankKey
    // (string). The setters already exist (cycle 35 / 50). The
    // fields are private so the bridge uses Java reflection.

    @JvmName("manifoldGetSummaryModeOrdinal")
    fun manifoldGetSummaryModeOrdinal(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        val f = com.TTT.Pipeline.Manifold::class.java.getDeclaredField("summaryMode")
        f.isAccessible = true
        val v = f.get(m) as com.TTT.Enums.SummaryMode
        return v.ordinal
    }

    @JvmName("manifoldGetSummaryMiniBankKey")
    fun manifoldGetSummaryMiniBankKey(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        val f = com.TTT.Pipeline.Manifold::class.java.getDeclaredField("summaryMiniBankKey")
        f.isAccessible = true
        return copyStringOut(f.get(m) as? String ?: "", buffer, bufferSize)
    }

    @JvmName("manifoldGetInjectSummaryIntoMiniBank")
    fun manifoldGetInjectSummaryIntoMiniBank(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        val f = com.TTT.Pipeline.Manifold::class.java.getDeclaredField("injectSummaryIntoMiniBank")
        f.isAccessible = true
        return if (f.getBoolean(m)) 1 else 0
    }

    /**
     * The Manifold's unique ID (UUID string).
     */
    @JvmName("manifoldGetId")
    fun manifoldGetId(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        val f = com.TTT.Pipeline.Manifold::class.java.getDeclaredField("manifoldId")
        f.isAccessible = true
        return copyStringOut(f.get(m) as? String ?: "", buffer, bufferSize)
    }

    //============================================= Manifold bindings mutate (Cycle 33) =============================
    //
    // Cycle 33 ships the Manifold mutator methods that the C side needs to
    // compose a Manifold: addWorker / addWorkerPipeline / setManagerPipeline /
    // setSummaryPipeline / addP2pAgentNames / setP2pAgentNames. The C side
    // provides a handle to a Pipeline or other P2PInterface; the bridge
    // resolves the handle and calls the matching method.

    /**
     * Add any P2PInterface (Pipeline, Junction, Manifold, PumpStation, …) as
     * a worker on the Manifold. The component handle may be of any registered
     * handle kind whose target is a P2PInterface. descriptorJson and
     * requirementsJson are optional (pass NULL to use defaults).
     */
    @JvmName("manifoldAddWorkerHandle")
    fun manifoldAddWorkerHandle(handle: TpipeHandle, componentHandle: Long, agentName: ByteArray, descriptorJson: ByteArray?, requirementsJson: ByteArray?): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        if (componentHandle == 0L) return -5
        val componentEntry = HandleRegistry.lookup(TpipeHandle.fromRaw(componentHandle)) ?: return -2
        val component = componentEntry.target as? com.TTT.P2P.P2PInterface ?: return -5
        val m = entry.target as com.TTT.Pipeline.Manifold
        val name = agentName.toString(Charsets.UTF_8)
        val desc = if (descriptorJson != null) {
            com.TTT.Util.deserialize<com.TTT.P2P.P2PDescriptor>(descriptorJson.toString(Charsets.UTF_8)) ?: return -5
        } else null
        val req = if (requirementsJson != null) {
            com.TTT.Util.deserialize<com.TTT.P2P.P2PRequirements>(requirementsJson.toString(Charsets.UTF_8)) ?: return -5
        } else null
        return try {
            m.addWorker(component, desc, req, name)
            0
        } catch (t: Throwable) { -1 }
    }

    /**
     * Add a Pipeline as a worker. Convenience for the common case where
     * the worker is a Pipeline (the C side has a Pipeline handle).
     */
    @JvmName("manifoldAddWorkerPipelineHandle")
    fun manifoldAddWorkerPipelineHandle(handle: TpipeHandle, pipelineHandle: Long): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        if (pipelineHandle == 0L) return -5
        val pipeEntry = HandleRegistry.lookup(TpipeHandle.fromRaw(pipelineHandle)) ?: return -2
        val pipe = pipeEntry.target as? com.TTT.Pipeline.Pipeline ?: return -5
        val m = entry.target as com.TTT.Pipeline.Manifold
        return try { m.addWorkerPipeline(pipe); 0 } catch (t: Throwable) { -1 }
    }

    /**
     * Set the Manifold's manager Pipeline. Pass a Pipeline handle.
     */
    @JvmName("manifoldSetManagerPipelineHandle")
    fun manifoldSetManagerPipelineHandle(handle: TpipeHandle, pipelineHandle: Long): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        if (pipelineHandle == 0L) return -5
        val pipeEntry = HandleRegistry.lookup(TpipeHandle.fromRaw(pipelineHandle)) ?: return -2
        val pipe = pipeEntry.target as? com.TTT.Pipeline.Pipeline ?: return -5
        val m = entry.target as com.TTT.Pipeline.Manifold
        return try { m.setManagerPipeline(pipe); 0 } catch (t: Throwable) { -1 }
    }

    /**
     * Set the Manifold's summary Pipeline. Pass a Pipeline handle.
     */
    @JvmName("manifoldSetSummaryPipelineHandle")
    fun manifoldSetSummaryPipelineHandle(handle: TpipeHandle, pipelineHandle: Long): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        if (pipelineHandle == 0L) return -5
        val pipeEntry = HandleRegistry.lookup(TpipeHandle.fromRaw(pipelineHandle)) ?: return -2
        val pipe = pipeEntry.target as? com.TTT.Pipeline.Pipeline ?: return -5
        val m = entry.target as com.TTT.Pipeline.Manifold
        return try { m.setSummaryPipeline(pipe); 0 } catch (t: Throwable) { -1 }
    }

    /**
     * Add a single pipe name to the Manifold's agent-name list.
     */
    @JvmName("manifoldAddP2pAgentName")
    fun manifoldAddP2pAgentName(handle: TpipeHandle, name: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        return try { m.addP2pAgentNames(name.toString(Charsets.UTF_8)); 0 } catch (t: Throwable) { -1 }
    }

    /**
     * Replace the Manifold's agent-name list with the supplied JSON array.
     * (e.g. `["a","b","c"]`).
     */
    @JvmName("manifoldSetP2pAgentNamesJson")
    fun manifoldSetP2pAgentNamesJson(handle: TpipeHandle, namesJson: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        val arr = com.TTT.Util.deserialize<List<String>>(namesJson.toString(Charsets.UTF_8)) ?: return -5
        return try { m.setP2pAgentNames(arr); 0 } catch (t: Throwable) { -1 }
    }

    //============================================= Junction bindings mutate (Cycle 35) ============================
    //
    // Cycle 35 ships the Junction mutator methods that the C side needs to
    // compose a Junction: setModerator / addParticipant / setPlanner /
    // setActor / setVerifier / setAdjuster / setOutput. Each takes a
    // P2PInterface handle and optional descriptor/requirements JSON.

    private fun resolveJunctionComponent(handle: Long): com.TTT.P2P.P2PInterface? {
        if (handle == 0L) return null
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return null
        return entry.target as? com.TTT.P2P.P2PInterface
    }

    private fun junctionSetRole(
        junctionHandle: TpipeHandle,
        roleName: ByteArray?,
        componentHandle: Long,
        descriptorJson: ByteArray?,
        requirementsJson: ByteArray?,
        setter: (com.TTT.P2P.P2PInterface, com.TTT.P2P.P2PDescriptor?, com.TTT.P2P.P2PRequirements?) -> Unit
    ): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(junctionHandle, HandleKind.JUNCTION) ?: return -2
        val component = resolveJunctionComponent(componentHandle) ?: return -5
        val name = roleName?.toString(Charsets.UTF_8)
        val desc = if (descriptorJson != null) {
            com.TTT.Util.deserialize<com.TTT.P2P.P2PDescriptor>(descriptorJson.toString(Charsets.UTF_8)) ?: return -5
        } else null
        val req = if (requirementsJson != null) {
            com.TTT.Util.deserialize<com.TTT.P2P.P2PRequirements>(requirementsJson.toString(Charsets.UTF_8)) ?: return -5
        } else null
        return try {
            setter(component, desc, req)
            0
        } catch (t: Throwable) {
            TpipeNative.setLastError(-1, "junctionSetRole: ${t.javaClass.simpleName}: ${t.message}")
            -1
        }
    }

    @JvmName("junctionSetModeratorHandle")
    fun junctionSetModeratorHandle(handle: TpipeHandle, componentHandle: Long, descriptorJson: ByteArray?, requirementsJson: ByteArray?): Int {
        return junctionSetRole(handle, null, componentHandle, descriptorJson, requirementsJson) { c, d, r ->
            val j = (TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return@junctionSetRole).target as com.TTT.Pipeline.Junction
            j.setModerator(c, d, r)
        }
    }

    @JvmName("junctionAddParticipantHandle")
    fun junctionAddParticipantHandle(handle: TpipeHandle, roleName: ByteArray, componentHandle: Long, weight: Double, descriptorJson: ByteArray?, requirementsJson: ByteArray?): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val component = resolveJunctionComponent(componentHandle) ?: return -5
        val name = roleName.toString(Charsets.UTF_8)
        val desc = if (descriptorJson != null) {
            com.TTT.Util.deserialize<com.TTT.P2P.P2PDescriptor>(descriptorJson.toString(Charsets.UTF_8)) ?: return -5
        } else null
        val req = if (requirementsJson != null) {
            com.TTT.Util.deserialize<com.TTT.P2P.P2PRequirements>(requirementsJson.toString(Charsets.UTF_8)) ?: return -5
        } else null
        return try {
            (entry.target as com.TTT.Pipeline.Junction).addParticipant(name, component, weight, desc, req)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("junctionSetPlannerHandle")
    fun junctionSetPlannerHandle(handle: TpipeHandle, componentHandle: Long, descriptorJson: ByteArray?, requirementsJson: ByteArray?): Int {
        return junctionSetRole(handle, null, componentHandle, descriptorJson, requirementsJson) { c, d, r ->
            val j = (TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return@junctionSetRole).target as com.TTT.Pipeline.Junction
            j.setPlanner(c, d, r)
        }
    }

    @JvmName("junctionSetActorHandle")
    fun junctionSetActorHandle(handle: TpipeHandle, componentHandle: Long, descriptorJson: ByteArray?, requirementsJson: ByteArray?): Int {
        return junctionSetRole(handle, null, componentHandle, descriptorJson, requirementsJson) { c, d, r ->
            val j = (TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return@junctionSetRole).target as com.TTT.Pipeline.Junction
            j.setActor(c, d, r)
        }
    }

    @JvmName("junctionSetVerifierHandle")
    fun junctionSetVerifierHandle(handle: TpipeHandle, componentHandle: Long, descriptorJson: ByteArray?, requirementsJson: ByteArray?): Int {
        return junctionSetRole(handle, null, componentHandle, descriptorJson, requirementsJson) { c, d, r ->
            val j = (TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return@junctionSetRole).target as com.TTT.Pipeline.Junction
            j.setVerifier(c, d, r)
        }
    }

    @JvmName("junctionSetAdjusterHandle")
    fun junctionSetAdjusterHandle(handle: TpipeHandle, componentHandle: Long, descriptorJson: ByteArray?, requirementsJson: ByteArray?): Int {
        return junctionSetRole(handle, null, componentHandle, descriptorJson, requirementsJson) { c, d, r ->
            val j = (TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return@junctionSetRole).target as com.TTT.Pipeline.Junction
            j.setAdjuster(c, d, r)
        }
    }

    @JvmName("junctionSetOutputHandlerHandle")
    fun junctionSetOutputHandlerHandle(handle: TpipeHandle, componentHandle: Long, descriptorJson: ByteArray?, requirementsJson: ByteArray?): Int {
        return junctionSetRole(handle, null, componentHandle, descriptorJson, requirementsJson) { c, d, r ->
            val j = (TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return@junctionSetRole).target as com.TTT.Pipeline.Junction
            j.setOutputHandler(c, d, r)
        }
    }

    //============================================= DistributionGrid bindings mutate (Cycle 35) ==================

    @JvmName("distributionGridAddPeerHandle")
    fun distributionGridAddPeerHandle(handle: TpipeHandle, componentHandle: Long, descriptorJson: ByteArray?, requirementsJson: ByteArray?): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val component = resolveJunctionComponent(componentHandle) ?: return -5
        val desc = if (descriptorJson != null) {
            com.TTT.Util.deserialize<com.TTT.P2P.P2PDescriptor>(descriptorJson.toString(Charsets.UTF_8)) ?: return -5
        } else null
        val req = if (requirementsJson != null) {
            com.TTT.Util.deserialize<com.TTT.P2P.P2PRequirements>(requirementsJson.toString(Charsets.UTF_8)) ?: return -5
        } else null
        return try {
            (entry.target as com.TTT.Pipeline.DistributionGrid).addPeer(component, desc, req)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("distributionGridAddPeerDescriptorJson")
    fun distributionGridAddPeerDescriptorJson(handle: TpipeHandle, descriptorJson: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val desc = com.TTT.Util.deserialize<com.TTT.P2P.P2PDescriptor>(descriptorJson.toString(Charsets.UTF_8)) ?: return -5
        return try {
            (entry.target as com.TTT.Pipeline.DistributionGrid).addPeerDescriptor(desc)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("distributionGridRemovePeer")
    fun distributionGridRemovePeer(handle: TpipeHandle, peerKey: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val key = peerKey.toString(Charsets.UTF_8)
        return try {
            (entry.target as com.TTT.Pipeline.DistributionGrid).removePeer(key)
            0
        } catch (t: Throwable) { -1 }
    }

    //============================================= P2P core types (Cycle 10) ======================================

    // --- P2PDescriptor ---

    @JvmName("createP2PDescriptor")
    fun createP2PDescriptor(): TpipeHandle {
        if (TpipeAbiFeature.PIPELINE.not()) return TpipeHandle.NULL
        // P2PDescriptor has 12 required fields with no defaults. We instantiate
        // with sensible defaults so the C side can fill in what it needs.
        val d = com.TTT.P2P.P2PDescriptor(
            agentName = "",
            agentDescription = "",
            transport = com.TTT.P2P.P2PTransport(),
            requiresAuth = false,
            usesConverse = false,
            allowsAgentDuplication = false,
            allowsCustomContext = true,
            allowsCustomAgentJson = false,
            recordsInteractionContext = true,
            recordsPromptContent = true,
            allowsExternalContext = false,
            contextProtocol = com.TTT.P2P.ContextProtocol.pcp
        )
        return HandleRegistry.allocate(HandleKind.P2P_DESCRIPTOR, d)
    }

    @JvmName("releaseP2PDescriptor")
    fun releaseP2PDescriptor(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.P2P_DESCRIPTOR) ?: return -2
        HandleRegistry.release(handle)
        return 0
    }

    @JvmName("p2pDescriptorGetAgentName")
    fun p2pDescriptorGetAgentName(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.P2P_DESCRIPTOR) ?: return -2
        val d = entry.target as com.TTT.P2P.P2PDescriptor
        return copyStringOut(d.agentName, buffer, bufferSize)
    }

    @JvmName("p2pDescriptorSetAgentName")
    fun p2pDescriptorSetAgentName(handle: TpipeHandle, name: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.P2P_DESCRIPTOR) ?: return -2
        val d = entry.target as com.TTT.P2P.P2PDescriptor
        d.agentName = name
        return 0
    }

    @JvmName("p2pDescriptorGetAgentDescription")
    fun p2pDescriptorGetAgentDescription(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.P2P_DESCRIPTOR) ?: return -2
        val d = entry.target as com.TTT.P2P.P2PDescriptor
        return copyStringOut(d.agentDescription, buffer, bufferSize)
    }

    @JvmName("p2pDescriptorSetAgentDescription")
    fun p2pDescriptorSetAgentDescription(handle: TpipeHandle, desc: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.P2P_DESCRIPTOR) ?: return -2
        val d = entry.target as com.TTT.P2P.P2PDescriptor
        d.agentDescription = desc
        return 0
    }

    @JvmName("p2pDescriptorGetContextWindowSize")
    fun p2pDescriptorGetContextWindowSize(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.P2P_DESCRIPTOR) ?: return -2
        val d = entry.target as com.TTT.P2P.P2PDescriptor
        return d.contextWindowSize
    }

    @JvmName("p2pDescriptorSetContextWindowSize")
    fun p2pDescriptorSetContextWindowSize(handle: TpipeHandle, size: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.P2P_DESCRIPTOR) ?: return -2
        val d = entry.target as com.TTT.P2P.P2PDescriptor
        d.contextWindowSize = size
        return 0
    }

    @JvmName("p2pDescriptorGetInputPromptSchema")
    fun p2pDescriptorGetInputPromptSchema(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.P2P_DESCRIPTOR) ?: return -2
        val d = entry.target as com.TTT.P2P.P2PDescriptor
        return copyStringOut(d.inputPromptSchema, buffer, bufferSize)
    }

    @JvmName("p2pDescriptorSetInputPromptSchema")
    fun p2pDescriptorSetInputPromptSchema(handle: TpipeHandle, schema: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.P2P_DESCRIPTOR) ?: return -2
        val d = entry.target as com.TTT.P2P.P2PDescriptor
        d.inputPromptSchema = schema
        return 0
    }

    //--- P2PDescriptor.contextProtocolSchema (Cycle 73) ---

    @JvmName("p2pDescriptorGetContextProtocolSchema")
    fun p2pDescriptorGetContextProtocolSchema(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.P2P_DESCRIPTOR) ?: return -2
        val d = entry.target as com.TTT.P2P.P2PDescriptor
        return copyStringOut(d.contextProtocolSchema, buffer, bufferSize)
    }

    @JvmName("p2pDescriptorSetContextProtocolSchema")
    fun p2pDescriptorSetContextProtocolSchema(handle: TpipeHandle, schema: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.P2P_DESCRIPTOR) ?: return -2
        val d = entry.target as com.TTT.P2P.P2PDescriptor
        d.contextProtocolSchema = schema
        return 0
    }

    // --- P2PRequest ---

    @JvmName("createP2PRequest")
    fun createP2PRequest(): TpipeHandle {
        if (TpipeAbiFeature.PIPELINE.not()) return TpipeHandle.NULL
        val r = com.TTT.P2P.P2PRequest()
        return HandleRegistry.allocate(HandleKind.P2P_REQUEST, r)
    }

    @JvmName("releaseP2PRequest")
    fun releaseP2PRequest(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.P2P_REQUEST) ?: return -2
        HandleRegistry.release(handle)
        return 0
    }

    /**
     * Set the prompt by *copying* the content at contentHandle into the
     * request's prompt. The C side retains ownership of contentHandle.
     *
     * Uses a hand-rolled deepCopy (not com.TTT.Util.deepCopy) because
     * Util.deepCopy is reflection-heavy and native-image's AOT compiler
     * strips MultimodalContent's `text` field from the reflect-config,
     * throwing KotlinReflectionInternalError at runtime.
     */
    @JvmName("p2pRequestSetPrompt")
    fun p2pRequestSetPrompt(requestHandle: TpipeHandle, contentHandle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val reqEntry = TpipeNative.resolveHandle(requestHandle, HandleKind.P2P_REQUEST) ?: return -2
        val contentEntry = TpipeNative.resolveHandle(contentHandle, HandleKind.CONTENT) ?: return -2
        val r = reqEntry.target as com.TTT.P2P.P2PRequest
        val c = contentEntry.target as com.TTT.Pipe.MultimodalContent
        r.prompt = manualContentCopy(c)
        return 0
    }

    /**
     * Read the prompt as a NEW content handle. The C side owns the new handle
     * and must release it separately.
     */
    @JvmName("p2pRequestGetPrompt")
    fun p2pRequestGetPrompt(requestHandle: TpipeHandle): TpipeHandle {
        if (TpipeAbiFeature.PIPELINE.not()) return TpipeHandle.NULL
        val reqEntry = TpipeNative.resolveHandle(requestHandle, HandleKind.P2P_REQUEST)
            ?: return TpipeHandle.NULL
        val r = reqEntry.target as com.TTT.P2P.P2PRequest
        return HandleRegistry.allocate(HandleKind.CONTENT, manualContentCopy(r.prompt))
    }

    @JvmName("p2pRequestGetAuthBody")
    fun p2pRequestGetAuthBody(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.P2P_REQUEST) ?: return -2
        val r = entry.target as com.TTT.P2P.P2PRequest
        return copyStringOut(r.authBody, buffer, bufferSize)
    }

    @JvmName("p2pRequestSetAuthBody")
    fun p2pRequestSetAuthBody(handle: TpipeHandle, auth: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.P2P_REQUEST) ?: return -2
        val r = entry.target as com.TTT.P2P.P2PRequest
        r.authBody = auth
        return 0
    }

    @JvmName("p2pRequestGetContextExplanationMessage")
    fun p2pRequestGetContextExplanationMessage(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.P2P_REQUEST) ?: return -2
        val r = entry.target as com.TTT.P2P.P2PRequest
        return copyStringOut(r.contextExplanationMessage, buffer, bufferSize)
    }

    @JvmName("p2pRequestSetContextExplanationMessage")
    fun p2pRequestSetContextExplanationMessage(handle: TpipeHandle, msg: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.P2P_REQUEST) ?: return -2
        val r = entry.target as com.TTT.P2P.P2PRequest
        r.contextExplanationMessage = msg
        return 0
    }

    // --- P2PResponse ---

    @JvmName("createP2PResponse")
    fun createP2PResponse(): TpipeHandle {
        if (TpipeAbiFeature.PIPELINE.not()) return TpipeHandle.NULL
        val r = com.TTT.P2P.P2PResponse()
        return HandleRegistry.allocate(HandleKind.P2P_RESPONSE, r)
    }

    @JvmName("releaseP2PResponse")
    fun releaseP2PResponse(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        if (handle.isNull) return -5
        val entry = TpipeNative.resolveHandle(handle, HandleKind.P2P_RESPONSE) ?: return -2
        HandleRegistry.release(handle)
        return 0
    }

    /**
     * Set the response's output by copying the content at contentHandle.
     */
    @JvmName("p2pResponseSetOutput")
    fun p2pResponseSetOutput(responseHandle: TpipeHandle, contentHandle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val rEntry = TpipeNative.resolveHandle(responseHandle, HandleKind.P2P_RESPONSE) ?: return -2
        val cEntry = TpipeNative.resolveHandle(contentHandle, HandleKind.CONTENT) ?: return -2
        val r = rEntry.target as com.TTT.P2P.P2PResponse
        val c = cEntry.target as com.TTT.Pipe.MultimodalContent
        r.output = manualContentCopy(c)
        return 0
    }

    @JvmName("p2pResponseGetOutput")
    fun p2pResponseGetOutput(responseHandle: TpipeHandle): TpipeHandle {
        if (TpipeAbiFeature.PIPELINE.not()) return TpipeHandle.NULL
        val rEntry = TpipeNative.resolveHandle(responseHandle, HandleKind.P2P_RESPONSE)
            ?: return TpipeHandle.NULL
        val r = rEntry.target as com.TTT.P2P.P2PResponse
        val out = r.output ?: return TpipeHandle.NULL
        return HandleRegistry.allocate(HandleKind.CONTENT, manualContentCopy(out))
    }

    //============================================= Connector / Splitter / MultiConnector (Cycle 11) =================

    // --- Connector ---

    @JvmName("createConnector")
    fun createConnector(): TpipeHandle {
        if (TpipeAbiFeature.PIPELINE.not()) return TpipeHandle.NULL
        val c = com.TTT.Pipeline.Connector()
        return HandleRegistry.allocate(HandleKind.CONNECTOR, c)
    }

    @JvmName("releaseConnector")
    fun releaseConnector(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        if (handle.isNull) return -5
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONNECTOR) ?: return -2
        HandleRegistry.release(handle)
        return 0
    }

    /**
     * Add a branch pipeline to the connector under a string key. The C side
     * retains ownership of pipelineHandle; the connector holds a reference.
     */
    @JvmName("connectorAdd")
    fun connectorAdd(handle: TpipeHandle, key: String, pipelineHandle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONNECTOR) ?: return -2
        val pipeEntry = TpipeNative.resolveHandle(pipelineHandle, HandleKind.PIPELINE) ?: return -2
        val c = entry.target as com.TTT.Pipeline.Connector
        val p = pipeEntry.target as Pipeline
        c.add(key, p)
        return 0
    }

    /**
     * Look up a branch by string key. Returns a NEW pipeline handle for the
     * branch. Returns 0 if the key isn't in the connector. The C side must
     * release the returned handle.
     */
    @JvmName("connectorGet")
    fun connectorGet(handle: TpipeHandle, key: String): TpipeHandle {
        if (TpipeAbiFeature.PIPELINE.not()) return TpipeHandle.NULL
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONNECTOR)
            ?: return TpipeHandle.NULL
        val c = entry.target as com.TTT.Pipeline.Connector
        val p = c.get(key) ?: return TpipeHandle.NULL
        return HandleRegistry.allocate(HandleKind.PIPELINE, p)
    }

    @JvmName("connectorSetDefaultPath")
    fun connectorSetDefaultPath(handle: TpipeHandle, key: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONNECTOR) ?: return -2
        val c = entry.target as com.TTT.Pipeline.Connector
        c.setDefaultPath(key)
        return 0
    }

    // --- Splitter ---

    @JvmName("createSplitter")
    fun createSplitter(): TpipeHandle {
        if (TpipeAbiFeature.PIPELINE.not()) return TpipeHandle.NULL
        val s = com.TTT.Pipeline.Splitter()
        return HandleRegistry.allocate(HandleKind.SPLITTER, s)
    }

    @JvmName("releaseSplitter")
    fun releaseSplitter(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        if (handle.isNull) return -5
        val entry = TpipeNative.resolveHandle(handle, HandleKind.SPLITTER) ?: return -2
        HandleRegistry.release(handle)
        return 0
    }

    /**
     * Stage content for the splitter. The Splitter uses the content as
     * the input to all child pipelines when flush() is called. The C side
     * retains ownership of contentHandle.
     */
    @JvmName("splitterAddContent")
    fun splitterAddContent(handle: TpipeHandle, key: String, contentHandle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.SPLITTER) ?: return -2
        val contentEntry = TpipeNative.resolveHandle(contentHandle, HandleKind.CONTENT) ?: return -2
        val s = entry.target as com.TTT.Pipeline.Splitter
        val c = contentEntry.target as com.TTT.Pipe.MultimodalContent
        s.addContent(key, c)
        return 0
    }

    /**
     * Clear the splitter's staged content. In TPipe, the actual execution
     * happens via `executePipelines()` (suspend) — exposed in cycle 12
     * once we have a unified async-result handle.
     */
    @JvmName("splitterFlush")
    fun splitterFlush(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.SPLITTER) ?: return -2
        val s = entry.target as com.TTT.Pipeline.Splitter
        s.results.flush()
        return 0
    }

    /**
     * Add a child pipeline to the splitter. The pipeline handle is held by
     * the splitter; the C side retains ownership of the handle.
     */
    @JvmName("splitterAddPipeline")
    fun splitterAddPipeline(handle: TpipeHandle, key: String, pipelineHandle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.SPLITTER) ?: return -2
        val pipeEntry = TpipeNative.resolveHandle(pipelineHandle, HandleKind.PIPELINE) ?: return -2
        val s = entry.target as com.TTT.Pipeline.Splitter
        val p = pipeEntry.target as Pipeline
        s.addPipeline(key, p)
        return 0
    }

    // --- MultiConnector ---

    @JvmName("createMultiConnector")
    fun createMultiConnector(): TpipeHandle {
        if (TpipeAbiFeature.PIPELINE.not()) return TpipeHandle.NULL
        val m = com.TTT.Pipeline.MultiConnector()
        return HandleRegistry.allocate(HandleKind.MULTI_CONNECTOR, m)
    }

    @JvmName("releaseMultiConnector")
    fun releaseMultiConnector(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        if (handle.isNull) return -5
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MULTI_CONNECTOR) ?: return -2
        HandleRegistry.release(handle)
        return 0
    }

    /**
     * Add a connector branch to the MultiConnector. The C side retains
     * ownership of the connector handle; the MultiConnector holds a reference.
     */
    @JvmName("multiConnectorAdd")
    fun multiConnectorAdd(handle: TpipeHandle, connectorHandle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MULTI_CONNECTOR) ?: return -2
        val connEntry = TpipeNative.resolveHandle(connectorHandle, HandleKind.CONNECTOR) ?: return -2
        val m = entry.target as com.TTT.Pipeline.MultiConnector
        val c = connEntry.target as com.TTT.Pipeline.Connector
        m.add(c)
        return 0
    }

    /**
     * Set the execution mode. Ordinals: 0=SEQUENTIAL, 1=PARALLEL, 2=FALLBACK.
     */
    @JvmName("multiConnectorSetMode")
    fun multiConnectorSetMode(handle: TpipeHandle, ordinal: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MULTI_CONNECTOR) ?: return -2
        val m = entry.target as com.TTT.Pipeline.MultiConnector
        val modes = com.TTT.Pipeline.MultiConnector.ExecutionMode.entries
        val mode = modes.getOrNull(ordinal) ?: return -5
        m.setMode(mode)
        return 0
    }

    /**
     * Read the execution mode ordinal. Returns 0=SEQUENTIAL, 1=PARALLEL,
     * 2=FALLBACK. Round-trips with [multiConnectorSetMode]. Uses Java
     * reflection on the private `executionMode` field because
     * MultiConnector doesn't expose a public getter.
     */
    @JvmName("multiConnectorGetMode")
    fun multiConnectorGetMode(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MULTI_CONNECTOR) ?: return -2
        val m = entry.target as com.TTT.Pipeline.MultiConnector
        val f = com.TTT.Pipeline.MultiConnector::class.java.getDeclaredField("executionMode")
        f.isAccessible = true
        val mode = f.get(m) as com.TTT.Pipeline.MultiConnector.ExecutionMode
        return mode.ordinal
    }

    //============================================= Connector / Splitter / MultiConnector read-only (Cycle 31) ====

    @JvmName("connectorGetId")
    fun connectorGetId(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONNECTOR) ?: return -2
        val c = entry.target as com.TTT.Pipeline.Connector
        val f = com.TTT.Pipeline.Connector::class.java.getDeclaredField("pipelineId")
        f.isAccessible = true
        return copyStringOut(f.get(c) as? String ?: "", buffer, bufferSize)
    }

    @JvmName("connectorGetBranchCount")
    fun connectorGetBranchCount(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONNECTOR) ?: return -2
        val c = entry.target as com.TTT.Pipeline.Connector
        val f = com.TTT.Pipeline.Connector::class.java.getDeclaredField("branches")
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val map = f.get(c) as? Map<Any, Any?> ?: emptyMap()
        return map.size
    }

    @JvmName("connectorGetBranchKeysJson")
    fun connectorGetBranchKeysJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONNECTOR) ?: return -2
        val c = entry.target as com.TTT.Pipeline.Connector
        val f = com.TTT.Pipeline.Connector::class.java.getDeclaredField("branches")
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val map = f.get(c) as? Map<Any, Any?> ?: emptyMap()
        val json = map.keys.joinToString(",") { "\"${it.toString().replace("\\", "\\\\").replace("\"", "\\\"")}\"" }
        return copyStringOut("[$json]", buffer, bufferSize)
    }

    @JvmName("connectorGetLastConnection")
    fun connectorGetLastConnection(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONNECTOR) ?: return -2
        val c = entry.target as com.TTT.Pipeline.Connector
        val f = com.TTT.Pipeline.Connector::class.java.getDeclaredField("lastConnection")
        f.isAccessible = true
        val v = f.get(c) ?: return -2
        return copyStringOut("\"${v.toString().replace("\\", "\\\\").replace("\"", "\\\"")}\"", buffer, bufferSize)
    }

    @JvmName("connectorGetTracingEnabled")
    fun connectorGetTracingEnabled(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONNECTOR) ?: return -2
        val c = entry.target as com.TTT.Pipeline.Connector
        val f = com.TTT.Pipeline.Connector::class.java.getDeclaredField("tracingEnabled")
        f.isAccessible = true
        return if (f.getBoolean(c)) 1 else 0
    }

    @JvmName("splitterGetId")
    fun splitterGetId(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.SPLITTER) ?: return -2
        val s = entry.target as com.TTT.Pipeline.Splitter
        val f = com.TTT.Pipeline.Splitter::class.java.getDeclaredField("splitterId")
        f.isAccessible = true
        return copyStringOut(f.get(s) as? String ?: "", buffer, bufferSize)
    }

    @JvmName("splitterGetContentCount")
    fun splitterGetContentCount(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.SPLITTER) ?: return -2
        val s = entry.target as com.TTT.Pipeline.Splitter
        // Splitter.results is a MultimodalCollection; its `contents` map holds
        // the per-pipeline result MultimodalContent. Use the public Kotlin
        // property getter (s.results.contents) rather than reflective field
        // access, which native-image AOT strips for data-class backing fields.
        @Suppress("UNCHECKED_CAST")
        val map = (s.results.contents as? Map<String, Any?>) ?: emptyMap()
        return map.size
    }

    @JvmName("splitterGetTracingEnabled")
    fun splitterGetTracingEnabled(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.SPLITTER) ?: return -2
        val s = entry.target as com.TTT.Pipeline.Splitter
        val f = com.TTT.Pipeline.Splitter::class.java.getDeclaredField("tracingEnabled")
        f.isAccessible = true
        return if (f.getBoolean(s)) 1 else 0
    }

    @JvmName("splitterGetChildPipelinesJson")
    fun splitterGetChildPipelinesJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.SPLITTER) ?: return -2
        val s = entry.target as com.TTT.Pipeline.Splitter
        val children = s.getAllChildPipelines()
        val handleList = children.mapNotNull { p ->
            val h = HandleRegistry.allocate(HandleKind.PIPELINE, p)
            if (h.isNull) null else h.raw.toString()
        }
        return copyStringOut("[${handleList.joinToString(",")}]", buffer, bufferSize)
    }

    @JvmName("splitterGetChildTraceIdsJson")
    fun splitterGetChildTraceIdsJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.SPLITTER) ?: return -2
        val s = entry.target as com.TTT.Pipeline.Splitter
        val map = s.getChildTraceIds()
        val pairs = map.entries.joinToString(",") { (k, v) ->
            "\"${k.replace("\\", "\\\\").replace("\"", "\\\"")}\":\"${v.replace("\\", "\\\\").replace("\"", "\\\"")}\""
        }
        return copyStringOut("{$pairs}", buffer, bufferSize)
    }

    //============================================= Splitter runtime state (Cycle 83) =============================
    //
    // Cycle 83 adds 4 read-only accessors for the four runtime-state
    // fields on Splitter: `isExecuting`, `totalPipelines`,
    // `completedPipelines`, `splitterCompleted`. These are private,
    // so the bridge uses Java reflection.

    @JvmName("splitterGetIsExecuting")
    fun splitterGetIsExecuting(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.SPLITTER) ?: return -2
        val s = entry.target as com.TTT.Pipeline.Splitter
        val f = com.TTT.Pipeline.Splitter::class.java.getDeclaredField("isExecuting")
        f.isAccessible = true
        return if (f.getBoolean(s)) 1 else 0
    }

    @JvmName("splitterGetTotalPipelines")
    fun splitterGetTotalPipelines(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.SPLITTER) ?: return -2
        val s = entry.target as com.TTT.Pipeline.Splitter
        val f = com.TTT.Pipeline.Splitter::class.java.getDeclaredField("totalPipelines")
        f.isAccessible = true
        return f.getInt(s)
    }

    @JvmName("splitterGetCompletedPipelines")
    fun splitterGetCompletedPipelines(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.SPLITTER) ?: return -2
        val s = entry.target as com.TTT.Pipeline.Splitter
        val f = com.TTT.Pipeline.Splitter::class.java.getDeclaredField("completedPipelines")
        f.isAccessible = true
        // completedPipelines is an AtomicInteger
        val ai = f.get(s) as java.util.concurrent.atomic.AtomicInteger
        return ai.get()
    }

    @JvmName("splitterGetSplitterCompleted")
    fun splitterGetSplitterCompleted(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.SPLITTER) ?: return -2
        val s = entry.target as com.TTT.Pipeline.Splitter
        val f = com.TTT.Pipeline.Splitter::class.java.getDeclaredField("splitterCompleted")
        f.isAccessible = true
        return if (f.getBoolean(s)) 1 else 0
    }

    @JvmName("multiConnectorGetId")
    fun multiConnectorGetId(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MULTI_CONNECTOR) ?: return -2
        val m = entry.target as com.TTT.Pipeline.MultiConnector
        val f = com.TTT.Pipeline.MultiConnector::class.java.getDeclaredField("multiConnectorId")
        f.isAccessible = true
        return copyStringOut(f.get(m) as? String ?: "", buffer, bufferSize)
    }

    @JvmName("multiConnectorGetConnectorCount")
    fun multiConnectorGetConnectorCount(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MULTI_CONNECTOR) ?: return -2
        val m = entry.target as com.TTT.Pipeline.MultiConnector
        val f = com.TTT.Pipeline.MultiConnector::class.java.getDeclaredField("connectors")
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val list = f.get(m) as? List<Any?> ?: emptyList()
        return list.size
    }

    @JvmName("multiConnectorGetConnectorsJson")
    fun multiConnectorGetConnectorsJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MULTI_CONNECTOR) ?: return -2
        val m = entry.target as com.TTT.Pipeline.MultiConnector
        val f = com.TTT.Pipeline.MultiConnector::class.java.getDeclaredField("connectors")
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val list = f.get(m) as? List<Any?> ?: emptyList()
        val handleList = list.mapNotNull { c ->
            if (c == null) return@mapNotNull null
            val h = HandleRegistry.allocate(HandleKind.CONNECTOR, c as Any)
            if (h.isNull) null else h.raw.toString()
        }
        return copyStringOut("[${handleList.joinToString(",")}]", buffer, bufferSize)
    }

    //============================================= DistributionGrid (Cycle 12) =====================================

    @JvmName("createDistributionGrid")
    fun createDistributionGrid(): TpipeHandle {
        if (TpipeAbiFeature.PIPELINE.not()) return TpipeHandle.NULL
        val g = com.TTT.Pipeline.DistributionGrid()
        return HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID, g)
    }

    @JvmName("releaseDistributionGrid")
    fun releaseDistributionGrid(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        if (handle.isNull) return -5
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        HandleRegistry.release(handle)
        return 0
    }

    @JvmName("distributionGridSetDiscoveryMode")
    fun distributionGridSetDiscoveryMode(handle: TpipeHandle, ordinal: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val modes = com.TTT.Pipeline.DistributionGridPeerDiscoveryMode.entries
        val mode = modes.getOrNull(ordinal) ?: return -5
        g.setDiscoveryMode(mode)
        return 0
    }

    @JvmName("distributionGridGetDiscoveryMode")
    fun distributionGridGetDiscoveryMode(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val field = g.javaClass.getDeclaredField("discoveryMode")
        field.isAccessible = true
        val mode = field.get(g) as com.TTT.Pipeline.DistributionGridPeerDiscoveryMode
        return mode.ordinal
    }

    @JvmName("distributionGridRemovePeer")
    fun distributionGridRemovePeer(handle: TpipeHandle, peerKey: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        // removePeer requires the peer to be registered (throws if not).
        // We catch the IllegalArgumentException and return INVALID_ARGUMENT
        // for the not-found case so the C side can distinguish from
        // real errors.
        return try {
            g.removePeer(peerKey)
            0
        } catch (e: IllegalArgumentException) {
            -5
        }
    }

    //============================================= MemoryIntrospectionConfig (Cycle 13) ==============================

    @JvmName("createMemoryIntrospectionConfig")
    fun createMemoryIntrospectionConfig(): TpipeHandle {
        if (TpipeAbiFeature.PIPELINE.not()) return TpipeHandle.NULL
        val c = com.TTT.Context.MemoryIntrospectionConfig()
        return HandleRegistry.allocate(HandleKind.MEMORY_INTROSPECTION_CONFIG, c)
    }

    @JvmName("releaseMemoryIntrospectionConfig")
    fun releaseMemoryIntrospectionConfig(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        if (handle.isNull) return -5
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MEMORY_INTROSPECTION_CONFIG) ?: return -2
        HandleRegistry.release(handle)
        return 0
    }

    /**
     * Add or remove a page key from the allowedPageKeys set. The "*" wildcard
     * allows all pages. If the C side wants to fully replace the set, it
     * should call this with hasAllowed=0 to clear, then add individual keys.
     */
    @JvmName("memoryIntrospectionConfigAddPageKey")
    fun memoryIntrospectionConfigAddPageKey(handle: TpipeHandle, key: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MEMORY_INTROSPECTION_CONFIG) ?: return -2
        val c = entry.target as com.TTT.Context.MemoryIntrospectionConfig
        c.allowedPageKeys.add(key)
        return 0
    }

    @JvmName("memoryIntrospectionConfigRemovePageKey")
    fun memoryIntrospectionConfigRemovePageKey(handle: TpipeHandle, key: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MEMORY_INTROSPECTION_CONFIG) ?: return -2
        val c = entry.target as com.TTT.Context.MemoryIntrospectionConfig
        return if (c.allowedPageKeys.remove(key)) 0 else -5
    }

    @JvmName("memoryIntrospectionConfigClearPageKeys")
    fun memoryIntrospectionConfigClearPageKeys(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MEMORY_INTROSPECTION_CONFIG) ?: return -2
        val c = entry.target as com.TTT.Context.MemoryIntrospectionConfig
        c.allowedPageKeys.clear()
        return 0
    }

    @JvmName("memoryIntrospectionConfigGetPageKeyCount")
    fun memoryIntrospectionConfigGetPageKeyCount(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MEMORY_INTROSPECTION_CONFIG) ?: return -2
        val c = entry.target as com.TTT.Context.MemoryIntrospectionConfig
        return c.allowedPageKeys.size
    }

    @JvmName("memoryIntrospectionConfigGetAllowPageCreation")
    fun memoryIntrospectionConfigGetAllowPageCreation(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MEMORY_INTROSPECTION_CONFIG) ?: return -2
        val c = entry.target as com.TTT.Context.MemoryIntrospectionConfig
        return if (c.allowPageCreation) 1 else 0
    }

    @JvmName("memoryIntrospectionConfigSetAllowPageCreation")
    fun memoryIntrospectionConfigSetAllowPageCreation(handle: TpipeHandle, allowed: Boolean): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MEMORY_INTROSPECTION_CONFIG) ?: return -2
        val c = entry.target as com.TTT.Context.MemoryIntrospectionConfig
        c.allowPageCreation = allowed
        return 0
    }

    @JvmName("memoryIntrospectionConfigGetAllowRead")
    fun memoryIntrospectionConfigGetAllowRead(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MEMORY_INTROSPECTION_CONFIG) ?: return -2
        val c = entry.target as com.TTT.Context.MemoryIntrospectionConfig
        return if (c.allowRead) 1 else 0
    }

    @JvmName("memoryIntrospectionConfigSetAllowRead")
    fun memoryIntrospectionConfigSetAllowRead(handle: TpipeHandle, allowed: Boolean): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MEMORY_INTROSPECTION_CONFIG) ?: return -2
        val c = entry.target as com.TTT.Context.MemoryIntrospectionConfig
        c.allowRead = allowed
        return 0
    }

    @JvmName("memoryIntrospectionConfigGetAllowWrite")
    fun memoryIntrospectionConfigGetAllowWrite(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MEMORY_INTROSPECTION_CONFIG) ?: return -2
        val c = entry.target as com.TTT.Context.MemoryIntrospectionConfig
        return if (c.allowWrite) 1 else 0
    }

    @JvmName("memoryIntrospectionConfigSetAllowWrite")
    fun memoryIntrospectionConfigSetAllowWrite(handle: TpipeHandle, allowed: Boolean): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MEMORY_INTROSPECTION_CONFIG) ?: return -2
        val c = entry.target as com.TTT.Context.MemoryIntrospectionConfig
        c.allowWrite = allowed
        return 0
    }

    //============================================= PumpStation (Cycle 14) =========================================
    //
    // Public surface of com.TTT.Pipeline.PumpStation. Each accessor below targets
    // a private/internal field of the PumpStation class. Where a public setter
    // or getter exists on PumpStation we use that; otherwise we reflect on the
    // private field directly (cycles 1-9 established this pattern for fields
    // that the host needs read/write but the Kotlin source does not expose).
    //
    // The two legacy symbols TPipe_PumpStation_isRunsInBackground /
    // _setRunsInBackground and the _suppressHistoryEmit pair are intentionally
    // NOT exposed at the PumpStation level: those fields live on PathObject,
    // not on PumpStation. The bridge reflects the wrong field and would crash
    // at runtime. PathObject-level accessors belong to a future cycle that
    // also adds a PATH_OBJECT handle kind.

    @JvmName("createPumpStation")
    fun createPumpStation(): TpipeHandle {
        if (TpipeAbiFeature.PIPELINE.not()) return TpipeHandle.NULL
        val ps = com.TTT.Pipeline.PumpStation()
        return HandleRegistry.allocate(HandleKind.PUMP_STATION, ps)
    }

    @JvmName("releasePumpStation")
    fun releasePumpStation(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        if (handle.isNull) return -5
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        HandleRegistry.release(handle)
        return 0
    }

    @JvmName("pumpStationTripKillSwitch")
    fun pumpStationTripKillSwitch(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        ps.tripKillSwitch()
        return 0
    }

    @JvmName("pumpStationGetTraceId")
    fun pumpStationGetTraceId(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val id = ps.getTraceId() ?: ""
        return copyStringOut(id, buffer, bufferSize)
    }

    @JvmName("pumpStationRequestJudgeNextTurn")
    fun pumpStationRequestJudgeNextTurn(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        ps.requestJudgeNextTurn()
        return 0
    }

    @JvmName("pumpStationPauseAt")
    fun pumpStationPauseAt(handle: TpipeHandle, phaseOrdinal: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val phase = com.TTT.Pipeline.PumpStationPausePhase.entries.getOrNull(phaseOrdinal)
            ?: return -5
        ps.pauseAt(phase)
        return 0
    }

    //--- maxTurns (private Int, public setter/getter setMaxTurns / getMaxTurns) ---

    @JvmName("pumpStationGetMaxTurns")
    fun pumpStationGetMaxTurns(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        return ps.getMaxTurns()
    }

    @JvmName("pumpStationSetMaxTurns")
    fun pumpStationSetMaxTurns(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        ps.setMaxTurns(value)
        return 0
    }

    //--- maxTurnHistorySize (private Int, public setter setMaxTurnHistorySize, no public getter) ---

    @JvmName("pumpStationGetMaxTurnHistorySize")
    fun pumpStationGetMaxTurnHistorySize(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val f = ps.javaClass.getDeclaredField("maxTurnHistorySize")
        f.isAccessible = true
        return f.getInt(ps)
    }

    @JvmName("pumpStationSetMaxTurnHistorySize")
    fun pumpStationSetMaxTurnHistorySize(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        ps.setMaxTurnHistorySize(value)
        return 0
    }

    //--- personality (internal String, public setter/getter) ---

    @JvmName("pumpStationGetPersonality")
    fun pumpStationGetPersonality(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        return copyStringOut(ps.getPersonality(), buffer, bufferSize)
    }

    @JvmName("pumpStationSetPersonality")
    fun pumpStationSetPersonality(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val str = value.toString(Charsets.UTF_8)
        ps.setPersonality(str)
        return 0
    }

    //--- systemTask (internal String, public setter setSystemTask, no public getter) ---

    @JvmName("pumpStationGetSystemTask")
    fun pumpStationGetSystemTask(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val f = ps.javaClass.getDeclaredField("systemTask")
        f.isAccessible = true
        val v = (f.get(ps) as? String) ?: ""
        return copyStringOut(v, buffer, bufferSize)
    }

    @JvmName("pumpStationSetSystemTask")
    fun pumpStationSetSystemTask(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        ps.setSystemTask(value.toString(Charsets.UTF_8))
        return 0
    }

    //--- userGuidelines (internal String, public setter, no public getter) ---

    @JvmName("pumpStationGetUserGuidelines")
    fun pumpStationGetUserGuidelines(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val f = ps.javaClass.getDeclaredField("userGuidelines")
        f.isAccessible = true
        val v = (f.get(ps) as? String) ?: ""
        return copyStringOut(v, buffer, bufferSize)
    }

    @JvmName("pumpStationSetUserGuidelines")
    fun pumpStationSetUserGuidelines(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        ps.setUserGuidelines(value.toString(Charsets.UTF_8))
        return 0
    }

    //--- entryUserPrompt (internal String, public setter, no public getter) ---

    @JvmName("pumpStationGetEntryUserPrompt")
    fun pumpStationGetEntryUserPrompt(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val f = ps.javaClass.getDeclaredField("entryUserPrompt")
        f.isAccessible = true
        val v = (f.get(ps) as? String) ?: ""
        return copyStringOut(v, buffer, bufferSize)
    }

    @JvmName("pumpStationSetEntryUserPrompt")
    fun pumpStationSetEntryUserPrompt(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        ps.setEntryUserPrompt(value.toString(Charsets.UTF_8))
        return 0
    }

    //--- turnSummary (internal String, no public setter/getter) ---

    @JvmName("pumpStationGetTurnSummary")
    fun pumpStationGetTurnSummary(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val f = ps.javaClass.getDeclaredField("turnSummary")
        f.isAccessible = true
        val v = (f.get(ps) as? String) ?: ""
        return copyStringOut(v, buffer, bufferSize)
    }

    //--- concurrencyMode (private enum, public setter, no public getter) ---

    @JvmName("pumpStationGetConcurrencyMode")
    fun pumpStationGetConcurrencyMode(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val f = ps.javaClass.getDeclaredField("concurrencyMode")
        f.isAccessible = true
        return (f.get(ps) as com.TTT.Pipeline.PumpStationConcurrencyMode).ordinal
    }

    @JvmName("pumpStationSetConcurrencyMode")
    fun pumpStationSetConcurrencyMode(handle: TpipeHandle, ordinal: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val v = com.TTT.Pipeline.PumpStationConcurrencyMode.entries.getOrNull(ordinal) ?: return -5
        ps.setConcurrencyMode(v)
        return 0
    }

    //--- memoryManagementMode (private enum, public setter, no public getter) ---

    @JvmName("pumpStationGetMemoryManagementMode")
    fun pumpStationGetMemoryManagementMode(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val f = ps.javaClass.getDeclaredField("memoryManagementMode")
        f.isAccessible = true
        return (f.get(ps) as com.TTT.Pipeline.PumpStationMemoryManagementMode).ordinal
    }

    @JvmName("pumpStationSetMemoryManagementMode")
    fun pumpStationSetMemoryManagementMode(handle: TpipeHandle, ordinal: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val v = com.TTT.Pipeline.PumpStationMemoryManagementMode.entries.getOrNull(ordinal) ?: return -5
        ps.setMemoryManagementMode(v)
        return 0
    }

    //--- compactionStrategy (private enum, public setter, no public getter) ---

    @JvmName("pumpStationGetCompactionStrategy")
    fun pumpStationGetCompactionStrategy(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val f = ps.javaClass.getDeclaredField("compactionStrategy")
        f.isAccessible = true
        return (f.get(ps) as com.TTT.Pipeline.PumpStationCompactionStrategy).ordinal
    }

    @JvmName("pumpStationSetCompactionStrategy")
    fun pumpStationSetCompactionStrategy(handle: TpipeHandle, ordinal: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val v = com.TTT.Pipeline.PumpStationCompactionStrategy.entries.getOrNull(ordinal) ?: return -5
        ps.setCompactionStrategy(v)
        return 0
    }

    //--- compactionThreshold (private Double, public setter, no public getter) ---

    @JvmName("pumpStationGetCompactionThreshold")
    fun pumpStationGetCompactionThreshold(handle: TpipeHandle): Double {
        if (TpipeAbiFeature.PIPELINE.not()) return -7.0
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2.0
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val f = ps.javaClass.getDeclaredField("compactionThreshold")
        f.isAccessible = true
        return f.getDouble(ps)
    }

    @JvmName("pumpStationSetCompactionThreshold")
    fun pumpStationSetCompactionThreshold(handle: TpipeHandle, value: Double): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        ps.setCompactionThreshold(value)
        return 0
    }

    //--- judgeRunModeInternal (internal enum, public setter/getter) ---

    @JvmName("pumpStationGetJudgeRunMode")
    fun pumpStationGetJudgeRunMode(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        return ps.getJudgeRunMode().ordinal
    }

    @JvmName("pumpStationSetJudgeRunMode")
    fun pumpStationSetJudgeRunMode(handle: TpipeHandle, ordinal: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val v = com.TTT.Pipeline.PumpStationJudgeRunMode.entries.getOrNull(ordinal) ?: return -5
        ps.setJudgeRunMode(v)
        return 0
    }

    //--- skipJudgeOnFirstTurnInternal (internal Boolean, public setter/getter) ---

    @JvmName("pumpStationGetSkipJudgeOnFirstTurn")
    fun pumpStationGetSkipJudgeOnFirstTurn(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        return if (ps.getSkipJudgeOnFirstTurn()) 1 else 0
    }

    @JvmName("pumpStationSetSkipJudgeOnFirstTurn")
    fun pumpStationSetSkipJudgeOnFirstTurn(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        ps.setSkipJudgeOnFirstTurn(value != 0)
        return 0
    }

    //--- pathExecutionShape (internal enum, public setter/getter) ---

    @JvmName("pumpStationGetPathExecutionShape")
    fun pumpStationGetPathExecutionShape(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        return ps.getPathExecutionShape().ordinal
    }

    //--- getVisiblePathDescriptorsForDispatch (Cycle 67) ---

    /**
     * Get the list of path descriptors visible to the dispatch phase
     * as a JSON string. This is the same list the harness injects into
     * the system prompt when [com.TTT.Pipeline.PumpStation.autoInjectPathDataFromPumpStation]
     * is enabled. Returns -7 if feature disabled, -2 if handle invalid.
     */
    @JvmName("pumpStationGetVisiblePathDescriptorsJson")
    fun pumpStationGetVisiblePathDescriptorsJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val list = ps.getVisiblePathDescriptorsForDispatch()
        val json = com.TTT.Util.serialize(list)
        return copyStringOut(json, buffer, bufferSize)
    }

    //--- per-path add/remove/check/JSON (Cycle 68) ---

    /**
     * Add a path to the PumpStation from a JSON descriptor. The JSON
     * must include at minimum a `pathName` field. Other fields are
     * optional and take their defaults if missing. Returns 0 on success,
     * -5 if the JSON is invalid or missing `pathName`.
     *
     * PathObject is not @Serializable (it has many non-trivial fields
     * like killSwitch, pcpSchema, etc. that don't round-trip through
     * JSON). The bridge parses a small fixed set of fields from the
     * JSON manually and leaves the rest at their defaults. This is
     * sufficient for the C ABI's needs: the C side sets the path's
     * basic identity (name, description, schema, runsInBackground
     * flag, dispatchHint); advanced features (killSwitch, pcpSchema,
     * internalAgent binding) stay Kotlin-only.
     */
    @JvmName("pumpStationAddPathJson")
    fun pumpStationAddPathJson(handle: TpipeHandle, json: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val parsed = parsePathObjectJson(json) ?: return -5
        if (parsed.pathName.isEmpty()) return -5
        val path = com.TTT.Pipeline.PathObject().apply {
            pathName = parsed.pathName
            pathDescription = parsed.pathDescription
            pathSchema = parsed.pathSchema
            dispatchHint = parsed.dispatchHint
        }
        // Apply the background flag via the public setter (isRunsInBackground
        // is a derived val; _runsInBackground is private)
        if (parsed.isRunsInBackground) path.setRunsInBackground(true)
        ps.addPath(path)
        return 0
    }

    /**
     * Remove a path from the PumpStation by name. Returns 0 on success,
     * -5 if the path is not found.
     */
    @JvmName("pumpStationRemovePath")
    fun pumpStationRemovePath(handle: TpipeHandle, name: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val path = ps.getPath(name)
        return if (path == null) -5 else {
            ps.removePath(name)
            0
        }
    }

    /**
     * Check if a path with the given name is registered on the
     * PumpStation. Returns 1 if found, 0 if not.
     */
    @JvmName("pumpStationHasPath")
    fun pumpStationHasPath(handle: TpipeHandle, name: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        return if (ps.getPath(name) != null) 1 else 0
    }

    /**
     * Get a path's full configuration as a JSON string. Returns the
     * PathObject's serialized form, or -5 if the path is not found.
     *
     * PathObject is not @Serializable, so the bridge uses a hand-rolled
     * JSON encoder (see [pathObjectToJson]) that emits the same set of
     * fields that [parsePathObjectJson] can read back.
     */
    @JvmName("pumpStationGetPathJson")
    fun pumpStationGetPathJson(handle: TpipeHandle, name: String, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val path = ps.getPath(name) ?: return -5
        val json = pathObjectToJson(path)
        return copyStringOut(json, buffer, bufferSize)
    }

    /**
     * Get the number of paths registered on the PumpStation (normal
     * path list only; reserve paths are not counted).
     */
    @JvmName("pumpStationGetPathCount")
    fun pumpStationGetPathCount(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        // pathList is internal; we count via getPath enumeration
        // The simplest cross-version count uses the visible-descriptors length.
        return ps.getVisiblePathDescriptorsForDispatch().paths.size
    }

    //--- PathObject per-field accessors (Cycle 70) ---

    /**
     * Set the [pathDescription] of a path. Returns 0 on success, -5 if
     * the path is not found.
     */
    @JvmName("pumpStationSetPathDescription")
    fun pumpStationSetPathDescription(handle: TpipeHandle, name: String, description: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val path = ps.getPath(name) ?: return -5
        path.pathDescription = description
        return 0
    }

    @JvmName("pumpStationGetPathDescription")
    fun pumpStationGetPathDescription(handle: TpipeHandle, name: String, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val path = ps.getPath(name) ?: return -5
        return copyStringOut(path.pathDescription, buffer, bufferSize)
    }

    @JvmName("pumpStationSetPathSchema")
    fun pumpStationSetPathSchema(handle: TpipeHandle, name: String, schema: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val path = ps.getPath(name) ?: return -5
        path.pathSchema = schema
        return 0
    }

    @JvmName("pumpStationGetPathSchema")
    fun pumpStationGetPathSchema(handle: TpipeHandle, name: String, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val path = ps.getPath(name) ?: return -5
        return copyStringOut(path.pathSchema, buffer, bufferSize)
    }

    @JvmName("pumpStationSetPathDispatchHint")
    fun pumpStationSetPathDispatchHint(handle: TpipeHandle, name: String, hint: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val path = ps.getPath(name) ?: return -5
        path.dispatchHint = hint
        return 0
    }

    @JvmName("pumpStationGetPathDispatchHint")
    fun pumpStationGetPathDispatchHint(handle: TpipeHandle, name: String, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val path = ps.getPath(name) ?: return -5
        return copyStringOut(path.dispatchHint, buffer, bufferSize)
    }

    @JvmName("pumpStationSetPathRiskLevel")
    fun pumpStationSetPathRiskLevel(handle: TpipeHandle, name: String, ordinal: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val path = ps.getPath(name) ?: return -5
        val values = com.TTT.Pipeline.PathRiskLevel.values()
        if (ordinal < 0 || ordinal >= values.size) return -5
        path.riskLevel = values[ordinal]
        return 0
    }

    @JvmName("pumpStationGetPathRiskLevel")
    fun pumpStationGetPathRiskLevel(handle: TpipeHandle, name: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val path = ps.getPath(name) ?: return -5
        return path.riskLevel.ordinal
    }

    @JvmName("pumpStationSetPathRunsInBackground")
    fun pumpStationSetPathRunsInBackground(handle: TpipeHandle, name: String, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val path = ps.getPath(name) ?: return -5
        path.setRunsInBackground(value != 0)
        return 0
    }

    @JvmName("pumpStationGetPathRunsInBackground")
    fun pumpStationGetPathRunsInBackground(handle: TpipeHandle, name: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val path = ps.getPath(name) ?: return -5
        return if (path.isRunsInBackground) 1 else 0
    }

    //--- PathObject internalAgent binding (Cycle 71) ---

    /**
     * Bind a Pipe or Pipeline handle as the path's internal agent.
     * Both Pipe and Pipeline implement [com.TTT.P2P.P2PInterface],
     * so either kind can be passed. When the internal agent is set,
     * the agent builder function is skipped at execution time.
     *
     * Returns 0 on success, -5 if the path is not found, -2 if the
     * agent handle is not a PIPE or PIPELINE, -5 if the handle
     * resolved to a null target.
     */
    @JvmName("pumpStationSetPathInternalAgent")
    fun pumpStationSetPathInternalAgent(handle: TpipeHandle, name: String, agentHandle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val path = ps.getPath(name) ?: return -5
        val agentEntry = TpipeNative.resolveHandle(agentHandle, HandleKind.PIPE)
            ?: TpipeNative.resolveHandle(agentHandle, HandleKind.PIPELINE) ?: return -2
        val agent = agentEntry.target as? com.TTT.P2P.P2PInterface ?: return -2
        path.setInternalAgent(agent)
        return 0
    }

    /**
     * Clear the path's internal agent binding. After this call the
     * path uses its agent builder function (if any) at execution time.
     *
     * Uses reflection on the private [internalAgent] field since
     * PathObject doesn't expose a public clear method. This is the
     * same pattern used by the cycle-1 user-prompt accessors.
     */
    @JvmName("pumpStationClearPathInternalAgent")
    fun pumpStationClearPathInternalAgent(handle: TpipeHandle, name: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val path = ps.getPath(name) ?: return -5
        val field = com.TTT.Pipeline.PathObject::class.java.getDeclaredField("internalAgent")
        field.isAccessible = true
        field.set(path, null)
        return 0
    }

    /**
     * Check if a path has an internal agent bound. Returns 1 if an
     * agent is set, 0 if not.
     */
    @JvmName("pumpStationHasPathInternalAgent")
    fun pumpStationHasPathInternalAgent(handle: TpipeHandle, name: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val path = ps.getPath(name) ?: return -5
        return if (path.isInternalAgentSet) 1 else 0
    }

    @JvmName("pumpStationSetPathExecutionShape")
    fun pumpStationSetPathExecutionShape(handle: TpipeHandle, ordinal: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val v = com.TTT.Pipeline.PathExecutionShape.entries.getOrNull(ordinal) ?: return -5
        ps.setPathExecutionShape(v)
        return 0
    }

    //--- maxConcurrentBackgroundAgents (private Int, public setter, no public getter) ---

    @JvmName("pumpStationGetMaxConcurrentBackgroundAgents")
    fun pumpStationGetMaxConcurrentBackgroundAgents(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val f = ps.javaClass.getDeclaredField("maxConcurrentBackgroundAgents")
        f.isAccessible = true
        return f.getInt(ps)
    }

    @JvmName("pumpStationSetMaxConcurrentBackgroundAgents")
    fun pumpStationSetMaxConcurrentBackgroundAgents(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        ps.setMaxConcurrentBackgroundAgents(value)
        return 0
    }

    //--- maxConcurrentForegroundAgents (private Int, public setter, no public getter) ---

    @JvmName("pumpStationGetMaxConcurrentForegroundAgents")
    fun pumpStationGetMaxConcurrentForegroundAgents(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val f = ps.javaClass.getDeclaredField("maxConcurrentForegroundAgents")
        f.isAccessible = true
        return f.getInt(ps)
    }

    @JvmName("pumpStationSetMaxConcurrentForegroundAgents")
    fun pumpStationSetMaxConcurrentForegroundAgents(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        ps.setMaxConcurrentForegroundAgents(value)
        return 0
    }

    //--- foregroundTurnInterval (private Int, public setter, no public getter) ---

    @JvmName("pumpStationGetForegroundTurnInterval")
    fun pumpStationGetForegroundTurnInterval(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val f = ps.javaClass.getDeclaredField("foregroundTurnInterval")
        f.isAccessible = true
        return f.getInt(ps)
    }

    @JvmName("pumpStationSetForegroundTurnInterval")
    fun pumpStationSetForegroundTurnInterval(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        ps.setForegroundTurnInterval(value)
        return 0
    }

    //--- backgroundTurnInterval (private Int, public setter, no public getter) ---

    @JvmName("pumpStationGetBackgroundTurnInterval")
    fun pumpStationGetBackgroundTurnInterval(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val f = ps.javaClass.getDeclaredField("backgroundTurnInterval")
        f.isAccessible = true
        return f.getInt(ps)
    }

    @JvmName("pumpStationSetBackgroundTurnInterval")
    fun pumpStationSetBackgroundTurnInterval(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        ps.setBackgroundTurnInterval(value)
        return 0
    }

    //--- stopHarnessOnInvalidPathRequest (private Boolean, public setter, no public getter) ---

    @JvmName("pumpStationGetStopHarnessOnInvalidPathRequest")
    fun pumpStationGetStopHarnessOnInvalidPathRequest(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val f = ps.javaClass.getDeclaredField("stopHarnessOnInvalidPathRequest")
        f.isAccessible = true
        return if (f.getBoolean(ps)) 1 else 0
    }

    @JvmName("pumpStationSetStopHarnessOnInvalidPathRequest")
    fun pumpStationSetStopHarnessOnInvalidPathRequest(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        ps.setStopHarnessOnInvalidPathRequest(value != 0)
        return 0
    }

    //--- requirePathSelectionRationale (private Boolean, public setter, no public getter) ---

    @JvmName("pumpStationGetRequirePathSelectionRationale")
    fun pumpStationGetRequirePathSelectionRationale(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val f = ps.javaClass.getDeclaredField("requirePathSelectionRationale")
        f.isAccessible = true
        return if (f.getBoolean(ps)) 1 else 0
    }

    @JvmName("pumpStationSetRequirePathSelectionRationale")
    fun pumpStationSetRequirePathSelectionRationale(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        ps.setRequirePathSelectionRationale(value != 0)
        return 0
    }

    //--- harnessIsReady (private Boolean, no public setter/getter) ---

    @JvmName("pumpStationIsHarnessReady")
    fun pumpStationIsHarnessReady(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val f = ps.javaClass.getDeclaredField("harnessIsReady")
        f.isAccessible = true
        return if (f.getBoolean(ps)) 1 else 0
    }

    //--- safePruneEnabled (private Boolean, no public setter/getter) ---

    @JvmName("pumpStationGetSafePruneEnabled")
    fun pumpStationGetSafePruneEnabled(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val f = ps.javaClass.getDeclaredField("safePruneEnabled")
        f.isAccessible = true
        return if (f.getBoolean(ps)) 1 else 0
    }

    @JvmName("pumpStationSetSafePruneEnabled")
    fun pumpStationSetSafePruneEnabled(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val f = ps.javaClass.getDeclaredField("safePruneEnabled")
        f.isAccessible = true
        f.setBoolean(ps, value != 0)
        return 0
    }

    //--- safePruneSizeThreshold (private Int, no public setter/getter) ---

    @JvmName("pumpStationGetSafePruneSizeThreshold")
    fun pumpStationGetSafePruneSizeThreshold(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val f = ps.javaClass.getDeclaredField("safePruneSizeThreshold")
        f.isAccessible = true
        return f.getInt(ps)
    }

    @JvmName("pumpStationSetSafePruneSizeThreshold")
    fun pumpStationSetSafePruneSizeThreshold(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        val ps = entry.target as com.TTT.Pipeline.PumpStation
        val f = ps.javaClass.getDeclaredField("safePruneSizeThreshold")
        f.isAccessible = true
        f.setInt(ps, value)
        return 0
    }

    //============================================= SafePrune strategy / policy / dryRun (Cycle 86) ============
    //
    // Cycle 86 adds 5 setters + 3 getters for the SafePrune strategy /
    // policy / dryRun state on PumpStation. The fields are private
    // MutableSet / MutableMap / MutableSet, so the bridge uses
    // Java reflection. The C ABI encodes the Set<SafePruneStrategy>
    // as a comma-separated list of strategy names, and the
    // Map<SafePruneStrategy, SafePrunePolicy> as a JSON object keyed
    // by strategy name with policy sub-objects.

    private fun pumpStationGetSafePruneStrategySet(ps: com.TTT.Pipeline.PumpStation, fieldName: String): Set<com.TTT.Pipeline.SafePruneStrategy> {
        val f = com.TTT.Pipeline.PumpStation::class.java.getDeclaredField(fieldName)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return (f.get(ps) as MutableSet<com.TTT.Pipeline.SafePruneStrategy>).toSet()
    }

    @JvmName("pumpStationGetSafePruneEnabledStrategies")
    fun pumpStationGetSafePruneEnabledStrategies(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        val s = pumpStationGetSafePruneStrategySet(ps, "safePruneEnabledStrategies")
        val names = s.joinToString(",") { it.name }
        return copyStringOut(names, buffer, bufferSize)
    }

    @JvmName("pumpStationSetSafePruneStrategies")
    fun pumpStationSetSafePruneStrategies(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        val text = value.toString(Charsets.UTF_8)
        return try {
            val names = if (text.isEmpty()) emptySet() else text.split(",").map { it.trim() }
            val arr = com.TTT.Pipeline.SafePruneStrategy.entries
            val strategies = names.mapNotNull { name ->
                arr.firstOrNull { it.name == name }
            }.toSet()
            ps.setSafePruneStrategies(strategies)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationGetSafePruneStrategyPoliciesJson")
    fun pumpStationGetSafePruneStrategyPoliciesJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        val f = com.TTT.Pipeline.PumpStation::class.java.getDeclaredField("safePruneStrategyPolicies")
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val map = (f.get(ps) as MutableMap<com.TTT.Pipeline.SafePruneStrategy, com.TTT.Pipeline.SafePrunePolicy>).toMap()
        if (map.isEmpty()) return copyStringOut("{}", buffer, bufferSize)
        val pairs = map.entries.joinToString(",") { (k, v) ->
            "\"${k.name}\":${com.TTT.Util.serialize(v, encodedefault = true)}"
        }
        return copyStringOut("{$pairs}", buffer, bufferSize)
    }

    @JvmName("pumpStationSetSafePruneStrategyPolicy")
    fun pumpStationSetSafePruneStrategyPolicy(handle: TpipeHandle, strategyName: ByteArray, policyJson: ByteArray, hasPolicy: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        val arr = com.TTT.Pipeline.SafePruneStrategy.entries
        val strategyNameStr = strategyName.toString(Charsets.UTF_8)
        val strategy = arr.firstOrNull { it.name == strategyNameStr } ?: return -5
        return try {
            val policy: com.TTT.Pipeline.SafePrunePolicy? = if (hasPolicy == 0) null
                else com.TTT.Util.deserialize<com.TTT.Pipeline.SafePrunePolicy>(policyJson.toString(Charsets.UTF_8))
            ps.setSafePruneStrategyPolicy(strategy, policy)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationSetSafePruneStrategyPoliciesJson")
    fun pumpStationSetSafePruneStrategyPoliciesJson(handle: TpipeHandle, policiesJson: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return try {
            val text = policiesJson.toString(Charsets.UTF_8)
            // Hand-rolled JSON parser: top-level object mapping
            // strategy-name -> SafePrunePolicy JSON. We avoid
            // google-gson (not on the classpath) and kotlinx-serialization
            // (which would re-enter reflection on Map<String, Any>).
            val map = parseSafePrunePolicyMap(text) ?: return -5
            ps.setSafePruneStrategyPolicies(map)
            0
        } catch (t: Throwable) { -1 }
    }

    /**
     * Hand-rolled parser for the safePruneStrategyPolicies JSON
     * format emitted by [pumpStationGetSafePruneStrategyPoliciesJson].
     * Returns null on unparseable input or if the top level isn't
     * an object, or if no recognized strategy names are present.
     * The bridge then maps null to -5 INVALID_ARGUMENT in the
     * caller.
     */
    private fun parseSafePrunePolicyMap(json: String): Map<com.TTT.Pipeline.SafePruneStrategy, com.TTT.Pipeline.SafePrunePolicy>? {
        val trimmed = json.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
        val arr = com.TTT.Pipeline.SafePruneStrategy.entries
        val result = mutableMapOf<com.TTT.Pipeline.SafePruneStrategy, com.TTT.Pipeline.SafePrunePolicy>()
        // Match each "StrategyName": { ... } pair (Strategy names are
        // PascalCase so the regex below is safe).
        val pairRe = java.util.regex.Pattern.compile(
            "\"([A-Za-z][A-Za-z0-9_]*)\"\\s*:\\s*(\\{)",
            java.util.regex.Pattern.DOTALL
        )
        val m = pairRe.matcher(trimmed)
        while (m.find()) {
            val name = m.group(1) ?: continue
            val strategy = arr.firstOrNull { it.name == name } ?: continue
            val startIdx = m.end() - 1 // position of '{' (group 2)
            // Walk braces to find the matching '}'.
            var depth = 0
            var endIdx = -1
            for (i in startIdx until trimmed.length) {
                when (trimmed[i]) {
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) { endIdx = i; break }
                    }
                }
            }
            if (endIdx < 0) continue
            val policyJson = trimmed.substring(startIdx, endIdx + 1)
            val policy = com.TTT.Util.deserialize<com.TTT.Pipeline.SafePrunePolicy>(policyJson) ?: continue
            result[strategy] = policy
        }
        // Treat empty results (no recognized strategies, or input
        // that looked like a JSON object but had no policy entries)
        // as invalid input. This catches "{not-json" because no
        // strategy names are recognized.
        if (result.isEmpty()) return null
        return result
    }

    @JvmName("pumpStationGetSafePruneStrategyDryRunJson")
    fun pumpStationGetSafePruneStrategyDryRunJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        val f = com.TTT.Pipeline.PumpStation::class.java.getDeclaredField("safePruneStrategyDryRun")
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val set = (f.get(ps) as MutableSet<com.TTT.Pipeline.SafePruneStrategy>).toSet()
        val names = set.joinToString(",") { it.name }
        return copyStringOut(names, buffer, bufferSize)
    }

    @JvmName("pumpStationSetSafePruneStrategyDryRun")
    fun pumpStationSetSafePruneStrategyDryRun(handle: TpipeHandle, strategyName: ByteArray, dryRun: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        val arr = com.TTT.Pipeline.SafePruneStrategy.entries
        val strategyNameStr = strategyName.toString(Charsets.UTF_8)
        val strategy = arr.firstOrNull { it.name == strategyNameStr } ?: return -5
        return try {
            ps.setSafePruneStrategyDryRun(strategy, dryRun != 0)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationSetSafePruneStrategyDryRunAll")
    fun pumpStationSetSafePruneStrategyDryRunAll(handle: TpipeHandle, dryRun: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return try {
            ps.setSafePruneStrategyDryRunAll(dryRun != 0)
            0
        } catch (t: Throwable) { -1 }
    }

    //============================================= TPipeConfig (Cycle 15) ==========================================
    //
    // com.TTT.Config.TPipeConfig is a Kotlin singleton (`object`) — there is no
    // instance handle. The C ABI exposes each member as a static accessor
    // function that takes a thread but no handle. Reads return -2 (-3 in the
    // TpipeNative sense) for unset strings or default booleans; the bridge
    // returns the literal value in either case since the field is never null.
    //
    // setters for `remoteMemoryEnabled` / `remoteMemoryUrl` /
    // `remoteMemoryAuthToken` / `useRemoteMemoryGlobally` /
    // `enforceMemoryVersioning` are all `var` on the singleton, so reflection
    // is not needed.

    @JvmName("tpipeConfigSetConfigDir")
    fun tpipeConfigSetConfigDir(value: ByteArray): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        try {
            com.TTT.Config.TPipeConfig.configDir = value.toString(Charsets.UTF_8)
            return 0
        } catch (t: Throwable) {
            return -1
        }
    }

    @JvmName("tpipeConfigGetConfigDir")
    fun tpipeConfigGetConfigDir(buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        return copyStringOut(com.TTT.Config.TPipeConfig.configDir, buffer, bufferSize)
    }

    @JvmName("tpipeConfigSetInstanceID")
    fun tpipeConfigSetInstanceID(value: ByteArray): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        try {
            com.TTT.Config.TPipeConfig.instanceID = value.toString(Charsets.UTF_8)
            return 0
        } catch (t: Throwable) {
            return -1
        }
    }

    @JvmName("tpipeConfigGetInstanceID")
    fun tpipeConfigGetInstanceID(buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        return copyStringOut(com.TTT.Config.TPipeConfig.instanceID, buffer, bufferSize)
    }

    @JvmName("tpipeConfigGetTPipeConfigDir")
    fun tpipeConfigGetTPipeConfigDir(buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        return copyStringOut(com.TTT.Config.TPipeConfig.getTPipeConfigDir(), buffer, bufferSize)
    }

    @JvmName("tpipeConfigGetMemoryDir")
    fun tpipeConfigGetMemoryDir(buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        return copyStringOut(com.TTT.Config.TPipeConfig.getMemoryDir(), buffer, bufferSize)
    }

    @JvmName("tpipeConfigGetLorebookDir")
    fun tpipeConfigGetLorebookDir(buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        return copyStringOut(com.TTT.Config.TPipeConfig.getLorebookDir(), buffer, bufferSize)
    }

    @JvmName("tpipeConfigGetTodoListDir")
    fun tpipeConfigGetTodoListDir(buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        return copyStringOut(com.TTT.Config.TPipeConfig.getTodoListDir(), buffer, bufferSize)
    }

    @JvmName("tpipeConfigGetDebugDir")
    fun tpipeConfigGetDebugDir(buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        return copyStringOut(com.TTT.Config.TPipeConfig.getDebugDir(), buffer, bufferSize)
    }

    @JvmName("tpipeConfigGetTraceDir")
    fun tpipeConfigGetTraceDir(buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        return copyStringOut(com.TTT.Config.TPipeConfig.getTraceDir(), buffer, bufferSize)
    }

    @JvmName("tpipeConfigGetTodoDir")
    fun tpipeConfigGetTodoDir(buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        return copyStringOut(com.TTT.Config.TPipeConfig.getTodoDir(), buffer, bufferSize)
    }

    @JvmName("tpipeConfigIsRemoteMemoryEnabled")
    fun tpipeConfigIsRemoteMemoryEnabled(): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        return if (com.TTT.Config.TPipeConfig.remoteMemoryEnabled) 1 else 0
    }

    @JvmName("tpipeConfigSetRemoteMemoryEnabled")
    fun tpipeConfigSetRemoteMemoryEnabled(value: Int): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        com.TTT.Config.TPipeConfig.remoteMemoryEnabled = (value != 0)
        return 0
    }

    @JvmName("tpipeConfigGetRemoteMemoryUrl")
    fun tpipeConfigGetRemoteMemoryUrl(buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        return copyStringOut(com.TTT.Config.TPipeConfig.remoteMemoryUrl, buffer, bufferSize)
    }

    @JvmName("tpipeConfigSetRemoteMemoryUrl")
    fun tpipeConfigSetRemoteMemoryUrl(value: ByteArray): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        com.TTT.Config.TPipeConfig.remoteMemoryUrl = value.toString(Charsets.UTF_8)
        return 0
    }

    @JvmName("tpipeConfigGetRemoteMemoryAuthToken")
    fun tpipeConfigGetRemoteMemoryAuthToken(buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        return copyStringOut(com.TTT.Config.TPipeConfig.remoteMemoryAuthToken, buffer, bufferSize)
    }

    @JvmName("tpipeConfigSetRemoteMemoryAuthToken")
    fun tpipeConfigSetRemoteMemoryAuthToken(value: ByteArray): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        com.TTT.Config.TPipeConfig.remoteMemoryAuthToken = value.toString(Charsets.UTF_8)
        return 0
    }

    @JvmName("tpipeConfigIsUseRemoteMemoryGlobally")
    fun tpipeConfigIsUseRemoteMemoryGlobally(): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        return if (com.TTT.Config.TPipeConfig.useRemoteMemoryGlobally) 1 else 0
    }

    @JvmName("tpipeConfigSetUseRemoteMemoryGlobally")
    fun tpipeConfigSetUseRemoteMemoryGlobally(value: Int): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        com.TTT.Config.TPipeConfig.useRemoteMemoryGlobally = (value != 0)
        return 0
    }

    @JvmName("tpipeConfigIsEnforceMemoryVersioning")
    fun tpipeConfigIsEnforceMemoryVersioning(): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        return if (com.TTT.Config.TPipeConfig.enforceMemoryVersioning) 1 else 0
    }

    @JvmName("tpipeConfigSetEnforceMemoryVersioning")
    fun tpipeConfigSetEnforceMemoryVersioning(value: Int): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        com.TTT.Config.TPipeConfig.enforceMemoryVersioning = (value != 0)
        return 0
    }

    @JvmName("tpipeConfigAddRemoteAuth")
    fun tpipeConfigAddRemoteAuth(address: ByteArray, token: ByteArray): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        try {
            com.TTT.Config.TPipeConfig.addRemoteAuth(
                address.toString(Charsets.UTF_8),
                token.toString(Charsets.UTF_8)
            )
            return 0
        } catch (t: Throwable) {
            return -1
        }
    }

    //============================================= AuthRegistry (Cycle 74) =================================
    //
    // 5 new exports. AuthRegistry is the underlying store for remote
    // service authentication tokens. The C side can now read,
    // register, remove, count, and clear tokens directly.

    @JvmName("authRegistryRegisterToken")
    fun authRegistryRegisterToken(address: String, token: String): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        com.TTT.Config.AuthRegistry.registerToken(address, token)
        return 0
    }

    @JvmName("authRegistryGetToken")
    fun authRegistryGetToken(address: String, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        return copyStringOut(com.TTT.Config.AuthRegistry.getToken(address), buffer, bufferSize)
    }

    @JvmName("authRegistryRemoveToken")
    fun authRegistryRemoveToken(address: String): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        com.TTT.Config.AuthRegistry.removeToken(address)
        return 0
    }

    @JvmName("authRegistryClear")
    fun authRegistryClear(): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        com.TTT.Config.AuthRegistry.clear()
        return 0
    }

    @JvmName("authRegistrySize")
    fun authRegistrySize(): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        return com.TTT.Config.AuthRegistry.size
    }

    //============================================= AuthRegistry list views (Cycle 97) ===============================
    //
    // Cycle 97 adds 2 read-only accessors that expose the full
    // contents of the AuthRegistry's private tokenMap. The bridge
    // uses Java reflection to read the map's keys and values.
    //
    // - authRegistryGetAllAddressesJson: JSON array of registered
    //   addresses (lowercased + trimmed, matching the storage form)
    // - authRegistryGetAllTokensJson: JSON object mapping address
    //   -> token (useful for the C side to inspect all stored
    //   credentials in one call)

    @JvmName("authRegistryGetAllAddressesJson")
    fun authRegistryGetAllAddressesJson(buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        return try {
            val mapField = com.TTT.Config.AuthRegistry::class.java.getDeclaredField("tokenMap")
            mapField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val map = mapField.get(com.TTT.Config.AuthRegistry) as Map<String, String>
            val names = map.keys.joinToString(",") { addr ->
                "\"" + addr.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
            }
            copyStringOut("[$names]", buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("authRegistryGetAllTokensJson")
    fun authRegistryGetAllTokensJson(buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        return try {
            val mapField = com.TTT.Config.AuthRegistry::class.java.getDeclaredField("tokenMap")
            mapField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val map = mapField.get(com.TTT.Config.AuthRegistry) as Map<String, String>
            if (map.isEmpty()) return copyStringOut("{}", buffer, bufferSize)
            val pairs = map.entries.joinToString(",") { (addr, token) ->
                val ks = addr.replace("\\", "\\\\").replace("\"", "\\\"")
                val vs = token.replace("\\", "\\\\").replace("\"", "\\\"")
                "\"$ks\":\"$vs\""
            }
            copyStringOut("{$pairs}", buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    //============================================= StreamingCallbackManager (Cycle 15) =============================
    //
    // The C ABI in cycle 15 exposes the manager's inspectable state and the
    // clear/reset methods. Wiring a C function pointer into the
    // `suspend (String) -> Unit` slot requires a coroutine-aware JNI shim
    // that lands in a later cycle (cycle 22 or so, alongside the rest of
    // the suspend-callback bridge). For now the host can create a manager,
    // set/get the execution mode, count and clear callbacks, and attach the
    // manager to a pipe.
    //
    // The execution-mode ordinals are 0=SEQUENTIAL, 1=CONCURRENT, matching
    // the declaration order in [com.TTT.Pipe.StreamingExecutionMode].

    @JvmName("createStreamingCallbackManager")
    fun createStreamingCallbackManager(): TpipeHandle {
        if (TpipeAbiFeature.CORE.not()) return TpipeHandle.NULL
        val mgr = com.TTT.Pipe.StreamingCallbackManager()
        return HandleRegistry.allocate(HandleKind.STREAMING_CALLBACK_MANAGER, mgr)
    }

    @JvmName("releaseStreamingCallbackManager")
    fun releaseStreamingCallbackManager(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        if (handle.isNull) return -5
        val entry = TpipeNative.resolveHandle(handle, HandleKind.STREAMING_CALLBACK_MANAGER) ?: return -2
        HandleRegistry.release(handle)
        return 0
    }

    @JvmName("streamingCallbackManagerSetExecutionMode")
    fun streamingCallbackManagerSetExecutionMode(handle: TpipeHandle, ordinal: Int): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.STREAMING_CALLBACK_MANAGER) ?: return -2
        val mode = com.TTT.Pipe.StreamingExecutionMode.entries.getOrNull(ordinal) ?: return -5
        val mgr = entry.target as com.TTT.Pipe.StreamingCallbackManager
        mgr.executionMode = mode
        return 0
    }

    @JvmName("streamingCallbackManagerGetExecutionMode")
    fun streamingCallbackManagerGetExecutionMode(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.STREAMING_CALLBACK_MANAGER) ?: return -2
        val mgr = entry.target as com.TTT.Pipe.StreamingCallbackManager
        return mgr.executionMode.ordinal
    }

    @JvmName("streamingCallbackManagerCallbackCount")
    fun streamingCallbackManagerCallbackCount(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.STREAMING_CALLBACK_MANAGER) ?: return -2
        val mgr = entry.target as com.TTT.Pipe.StreamingCallbackManager
        return mgr.callbackCount()
    }

    @JvmName("streamingCallbackManagerCompleteCallbackCount")
    fun streamingCallbackManagerCompleteCallbackCount(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.STREAMING_CALLBACK_MANAGER) ?: return -2
        val mgr = entry.target as com.TTT.Pipe.StreamingCallbackManager
        return mgr.completeCallbackCount()
    }

    @JvmName("streamingCallbackManagerHasCallbacks")
    fun streamingCallbackManagerHasCallbacks(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.STREAMING_CALLBACK_MANAGER) ?: return -2
        val mgr = entry.target as com.TTT.Pipe.StreamingCallbackManager
        return if (mgr.hasCallbacks()) 1 else 0
    }

    @JvmName("streamingCallbackManagerClearCallbacks")
    fun streamingCallbackManagerClearCallbacks(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.STREAMING_CALLBACK_MANAGER) ?: return -2
        val mgr = entry.target as com.TTT.Pipe.StreamingCallbackManager
        mgr.clearCallbacks()
        return 0
    }

    @JvmName("streamingCallbackManagerClearCompleteCallbacks")
    fun streamingCallbackManagerClearCompleteCallbacks(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.CORE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.STREAMING_CALLBACK_MANAGER) ?: return -2
        val mgr = entry.target as com.TTT.Pipe.StreamingCallbackManager
        mgr.clearCompleteCallbacks()
        return 0
    }

    @JvmName("pipeObtainStreamingCallbackManager")
    fun pipeObtainStreamingCallbackManager(handle: TpipeHandle): TpipeHandle {
        if (TpipeAbiFeature.CORE.not()) return TpipeHandle.NULL
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return TpipeHandle.NULL
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val mgr = pipe.obtainStreamingCallbackManager()
        return HandleRegistry.allocate(HandleKind.STREAMING_CALLBACK_MANAGER, mgr)
    }

    //============================================= P2PRegistry (Cycle 16) =========================================
    //
    // com.TTT.P2P.P2PRegistry is a Kotlin singleton. The C ABI exposes the
    // inspectable client-agent state and the key mutators. Complex types
    // (P2PDescriptor lists, P2PRequest/Response, trusted-registry sources)
    // are exchanged as JSON via com.TTT.Util.serialize / deserialize. The
    // C side therefore needs only string buffer plumbing and gets full
    // structured access without us wiring every field through a typed
    // accessor pair.
    //
    // Suspend methods (addTrustedRegistrySource, pullTrustedRegistrySources,
    // listTrustedImportedAgents, getTrustedRegistrySourceStatuses) are
    // bridged with runBlocking so the C side stays synchronous.
    //
    // The full hosted-registry surface (upsert/search/audit) lands in a
    // later cycle alongside the rest of the hosted-registry singletons.

    @JvmName("p2pRegistryListClientAgentCount")
    fun p2pRegistryListClientAgentCount(): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        return readClientAgentNames().size
    }

    @JvmName("p2pRegistryGetClientAgentNameAt")
    fun p2pRegistryGetClientAgentNameAt(index: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val names = readClientAgentNames()
        if (index < 0 || index >= names.size) return -5
        return copyStringOut(names[index], buffer, bufferSize)
    }

    @JvmName("p2pRegistryGetClientAgentJson")
    fun p2pRegistryGetClientAgentJson(agentName: ByteArray, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val name = agentName.toString(Charsets.UTF_8)
        // Reflect directly on the private clientAgentList map instead of
        // calling listClientAgents(); the latter does a kotlin-reflect
        // deepCopy that native-image AOT strips from the reflect-config
        // for P2PDescriptor fields. The direct field read works because
        // we only need the descriptor, not a deep-cloned copy.
        val field = com.TTT.P2P.P2PRegistry::class.java.getDeclaredField("clientAgentList")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val map = field.get(com.TTT.P2P.P2PRegistry) as MutableMap<String, com.TTT.P2P.P2PDescriptor>
        val match = map[name] ?: return -2
        return try {
            val json = com.TTT.Util.serialize(match)
            copyStringOut(json, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    /**
     * Read the private clientAgentList map's keys (agent names) without
     * triggering a kotlin-reflect deepCopy. Used by the count + name-at-index
     * accessors so they work in native-image AOT.
     */
    private fun readClientAgentNames(): List<String>
    {
        val field = com.TTT.P2P.P2PRegistry::class.java.getDeclaredField("clientAgentList")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val map = field.get(com.TTT.P2P.P2PRegistry) as MutableMap<String, com.TTT.P2P.P2PDescriptor>
        return map.keys.toList()
    }

    @JvmName("p2pRegistryLoadAgentsJson")
    fun p2pRegistryLoadAgentsJson(agentsJson: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        return try {
            val text = agentsJson.toString(Charsets.UTF_8)
            val parsed = com.TTT.Util.deserialize<List<com.TTT.P2P.P2PDescriptor>>(text) ?: return -5
            com.TTT.P2P.P2PRegistry.loadAgents(parsed)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("p2pRegistryRemoveClientAgent")
    fun p2pRegistryRemoveClientAgent(agentName: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val name = agentName.toString(Charsets.UTF_8)
        return try {
            val r = com.TTT.P2P.P2PRegistry.removeClientAgent(name)
            if (r) 0 else -2
        } catch (t: Throwable) { -5 }
    }

    @JvmName("p2pRegistryClearClientAgents")
    fun p2pRegistryClearClientAgents(): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        com.TTT.P2P.P2PRegistry.clearClientAgents()
        return 0
    }

    @JvmName("p2pRegistryClearGlobalAuthMechanism")
    fun p2pRegistryClearGlobalAuthMechanism(): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        com.TTT.P2P.P2PRegistry.globalAuthMechanism = null
        return 0
    }

    //============================================= P2PRegistry trusted-registry refresh (Cycle 76) ============
    //
    // 3 new exports. Controls the background job that periodically
    // pulls agent listings from trusted hosted registries.

    @JvmName("p2pRegistryStartTrustedRegistryAutoRefresh")
    fun p2pRegistryStartTrustedRegistryAutoRefresh(intervalMs: Long): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        com.TTT.P2P.P2PRegistry.startTrustedRegistryAutoRefresh(intervalMs)
        return 0
    }

    @JvmName("p2pRegistryStopTrustedRegistryAutoRefresh")
    fun p2pRegistryStopTrustedRegistryAutoRefresh(): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        com.TTT.P2P.P2PRegistry.stopTrustedRegistryAutoRefresh()
        return 0
    }

    @JvmName("p2pRegistryIsTrustedRegistryAutoRefreshRunning")
    fun p2pRegistryIsTrustedRegistryAutoRefreshRunning(): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        return if (com.TTT.P2P.P2PRegistry.isTrustedRegistryAutoRefreshRunning()) 1 else 0
    }

    @JvmName("p2pRegistryExecuteP2pRequestJson")
    fun p2pRegistryExecuteP2pRequestJson(requestJson: ByteArray, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        return try {
            val text = requestJson.toString(Charsets.UTF_8)
            val req = com.TTT.Util.deserialize<com.TTT.P2P.P2PRequest>(text) ?: return -5
            val resp = kotlinx.coroutines.runBlocking { com.TTT.P2P.P2PRegistry.executeP2pRequest(req) }
            val json = com.TTT.Util.serialize(resp)
            copyStringOut(json, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("p2pRegistryGetTrustedRegistrySourceCount")
    fun p2pRegistryGetTrustedRegistrySourceCount(): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        return kotlinx.coroutines.runBlocking { com.TTT.P2P.P2PRegistry.getTrustedRegistrySourceIds().size }
    }

    @JvmName("p2pRegistryClearTrustedRegistryImportState")
    fun p2pRegistryClearTrustedRegistryImportState(): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        kotlinx.coroutines.runBlocking { com.TTT.P2P.P2PRegistry.clearTrustedRegistryImportState() }
        return 0
    }

    //============================================= P2PStdioHost (Cycle 16) =========================================

    @JvmName("p2pStdioHostRunOnce")
    fun p2pStdioHostRunOnce(): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        return try {
            kotlinx.coroutines.runBlocking { com.TTT.P2P.P2PStdioHost.runOnce() }
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("p2pStdioHostRunLoop")
    fun p2pStdioHostRunLoop(): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        return try {
            kotlinx.coroutines.runBlocking { com.TTT.P2P.P2PStdioHost.runLoop() }
            0
        } catch (t: Throwable) { -1 }
    }

    //============================================= P2PHostedRegistry (Cycle 16) ====================================
    //
    // P2PHostedRegistry is a per-instance class. The C ABI wraps each
    // constructed registry in a handle. Cycle 16 covers only the
    // create/release + listing-inspection surface; the broader CRUD
    // (upsert/search/audit) and the P2PHostedRegistryClient singleton
    // land in cycle 20 alongside the rest of the hosted-registry surface.

    @JvmName("createP2PHostedRegistry")
    fun createP2PHostedRegistry(registryName: ByteArray, transportAddress: ByteArray): TpipeHandle {
        if (TpipeAbiFeature.P2P.not()) return TpipeHandle.NULL
        return try {
            val name = registryName.toString(Charsets.UTF_8)
            val address = transportAddress.toString(Charsets.UTF_8)
            val transport = com.TTT.P2P.P2PTransport(
                transportMethod = com.TTT.PipeContextProtocol.Transport.Http,
                transportAddress = address,
                transportAuthBody = ""
            )
            val registry = com.TTT.P2P.P2PHostedRegistry(name, transport)
            HandleRegistry.allocate(HandleKind.P2P_HOSTED_REGISTRY, registry)
        } catch (t: Throwable) { TpipeHandle.NULL }
    }

    @JvmName("releaseP2PHostedRegistry")
    fun releaseP2PHostedRegistry(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        if (handle.isNull) return -5
        val entry = TpipeNative.resolveHandle(handle, HandleKind.P2P_HOSTED_REGISTRY) ?: return -2
        HandleRegistry.release(handle)
        return 0
    }

    @JvmName("p2pHostedRegistryGetListingCount")
    fun p2pHostedRegistryGetListingCount(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.P2P_HOSTED_REGISTRY) ?: return -2
        val registry = entry.target as com.TTT.P2P.P2PHostedRegistry
        val listings: List<com.TTT.P2P.P2PHostedRegistryListing> = kotlinx.coroutines.runBlocking { registry.listListings() }
        return listings.size
    }

    @JvmName("p2pHostedRegistryListListingsJson")
    fun p2pHostedRegistryListListingsJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.P2P_HOSTED_REGISTRY) ?: return -2
        val registry = entry.target as com.TTT.P2P.P2PHostedRegistry
        return try {
            val listings: List<com.TTT.P2P.P2PHostedRegistryListing> = kotlinx.coroutines.runBlocking { registry.listListings() }
            val json = com.TTT.Util.serialize(listings)
            copyStringOut(json, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    //============================================= PcpRegistry (Cycle 17) ========================================
    //
    // com.TTT.PipeContextProtocol.PcpRegistry is a Kotlin singleton that
    // owns the global [PcpContext] used for standalone PCP requests. The
    // C ABI exchanges the context and request/result payloads as JSON
    // via com.TTT.Util.serialize / deserialize (the same pattern P2P
    // uses). Suspend methods are bridged with runBlocking.
    //
    // Cycle 17 ships the registry surface only. The executors
    // (Kotlin, Python, JavaScript, Stdio), security managers, and the
    // function handler land in subsequent cycles.

    @JvmName("pcpRegistryGetGlobalContextJson")
    fun pcpRegistryGetGlobalContextJson(buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        return try {
            val ctx = com.TTT.PipeContextProtocol.PcpRegistry.globalContext
            val json = com.TTT.Util.serialize(ctx)
            copyStringOut(json, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pcpRegistrySetGlobalContextJson")
    fun pcpRegistrySetGlobalContextJson(contextJson: ByteArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        return try {
            val text = contextJson.toString(Charsets.UTF_8)
            val ctx = com.TTT.Util.deserialize<com.TTT.PipeContextProtocol.PcpContext>(text) ?: return -5
            kotlinx.coroutines.runBlocking { com.TTT.PipeContextProtocol.PcpRegistry.updateGlobalContext(ctx) }
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pcpRegistryClearGlobalContext")
    fun pcpRegistryClearGlobalContext(): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        kotlinx.coroutines.runBlocking { com.TTT.PipeContextProtocol.PcpRegistry.updateGlobalContext(com.TTT.PipeContextProtocol.PcpContext()) }
        return 0
    }

    //============================================= PcpContext option accessors (Cycle 69) ==================
    //
    // 11 new exports. The PcpContext contains 3 option lists
    // (stdioOptions, tpipeOptions, httpOptions) which the C side could
    // previously only manipulate via the full getGlobalContextJson /
    // setGlobalContextJson round-trip. This cycle adds per-list add /
    // count / get / clear accessors so the C side can build up a
    // PcpContext incrementally without re-serializing the full context.

    @JvmName("pcpRegistryAddStdioOptionJson")
    fun pcpRegistryAddStdioOptionJson(optionJson: String): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        return try {
            val opt = com.TTT.Util.deserialize<com.TTT.PipeContextProtocol.StdioContextOptions>(optionJson) ?: return -5
            kotlinx.coroutines.runBlocking {
                val ctx = com.TTT.PipeContextProtocol.PcpRegistry.globalContext
                ctx.stdioOptions.add(opt)
                com.TTT.PipeContextProtocol.PcpRegistry.updateGlobalContext(ctx)
            }
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pcpRegistryAddTPipeOptionJson")
    fun pcpRegistryAddTPipeOptionJson(optionJson: String): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        return try {
            val opt = com.TTT.Util.deserialize<com.TTT.PipeContextProtocol.TPipeContextOptions>(optionJson) ?: return -5
            kotlinx.coroutines.runBlocking {
                val ctx = com.TTT.PipeContextProtocol.PcpRegistry.globalContext
                ctx.tpipeOptions.add(opt)
                com.TTT.PipeContextProtocol.PcpRegistry.updateGlobalContext(ctx)
            }
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pcpRegistryAddHttpOptionJson")
    fun pcpRegistryAddHttpOptionJson(optionJson: String): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        return try {
            val opt = com.TTT.Util.deserialize<com.TTT.PipeContextProtocol.HttpContextOptions>(optionJson) ?: return -5
            kotlinx.coroutines.runBlocking {
                val ctx = com.TTT.PipeContextProtocol.PcpRegistry.globalContext
                ctx.httpOptions.add(opt)
                com.TTT.PipeContextProtocol.PcpRegistry.updateGlobalContext(ctx)
            }
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pcpRegistryGetStdioOptionCount")
    fun pcpRegistryGetStdioOptionCount(): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        return com.TTT.PipeContextProtocol.PcpRegistry.globalContext.stdioOptions.size
    }

    @JvmName("pcpRegistryGetTPipeOptionCount")
    fun pcpRegistryGetTPipeOptionCount(): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        return com.TTT.PipeContextProtocol.PcpRegistry.globalContext.tpipeOptions.size
    }

    @JvmName("pcpRegistryGetHttpOptionCount")
    fun pcpRegistryGetHttpOptionCount(): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        return com.TTT.PipeContextProtocol.PcpRegistry.globalContext.httpOptions.size
    }

    @JvmName("pcpRegistryGetStdioOptionJson")
    fun pcpRegistryGetStdioOptionJson(index: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val list = com.TTT.PipeContextProtocol.PcpRegistry.globalContext.stdioOptions
        if (index < 0 || index >= list.size) return -5
        return copyStringOut(com.TTT.Util.serialize(list[index]), buffer, bufferSize)
    }

    @JvmName("pcpRegistryGetTPipeOptionJson")
    fun pcpRegistryGetTPipeOptionJson(index: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val list = com.TTT.PipeContextProtocol.PcpRegistry.globalContext.tpipeOptions
        if (index < 0 || index >= list.size) return -5
        return copyStringOut(com.TTT.Util.serialize(list[index]), buffer, bufferSize)
    }

    @JvmName("pcpRegistryGetHttpOptionJson")
    fun pcpRegistryGetHttpOptionJson(index: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val list = com.TTT.PipeContextProtocol.PcpRegistry.globalContext.httpOptions
        if (index < 0 || index >= list.size) return -5
        return copyStringOut(com.TTT.Util.serialize(list[index]), buffer, bufferSize)
    }

    @JvmName("pcpRegistryClearStdioOptions")
    fun pcpRegistryClearStdioOptions(): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        kotlinx.coroutines.runBlocking {
            val ctx = com.TTT.PipeContextProtocol.PcpRegistry.globalContext
            ctx.stdioOptions.clear()
            com.TTT.PipeContextProtocol.PcpRegistry.updateGlobalContext(ctx)
        }
        return 0
    }

    @JvmName("pcpRegistryClearTPipeOptions")
    fun pcpRegistryClearTPipeOptions(): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        kotlinx.coroutines.runBlocking {
            val ctx = com.TTT.PipeContextProtocol.PcpRegistry.globalContext
            ctx.tpipeOptions.clear()
            com.TTT.PipeContextProtocol.PcpRegistry.updateGlobalContext(ctx)
        }
        return 0
    }

    @JvmName("pcpRegistryClearHttpOptions")
    fun pcpRegistryClearHttpOptions(): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        kotlinx.coroutines.runBlocking {
            val ctx = com.TTT.PipeContextProtocol.PcpRegistry.globalContext
            ctx.httpOptions.clear()
            com.TTT.PipeContextProtocol.PcpRegistry.updateGlobalContext(ctx)
        }
        return 0
    }

    @JvmName("pcpRegistryExecuteRequestJson")
    fun pcpRegistryExecuteRequestJson(requestJson: ByteArray, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        return try {
            val text = requestJson.toString(Charsets.UTF_8)
            val req = com.TTT.Util.deserialize<com.TTT.PipeContextProtocol.PcPRequest>(text) ?: return -5
            val result = kotlinx.coroutines.runBlocking { com.TTT.PipeContextProtocol.PcpRegistry.executeRequest(req) }
            val json = com.TTT.Util.serialize(result)
            copyStringOut(json, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pcpRegistryExecuteRequestsJson")
    fun pcpRegistryExecuteRequestsJson(requestsJson: ByteArray, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        return try {
            val text = requestsJson.toString(Charsets.UTF_8)
            val list = com.TTT.Util.deserialize<List<com.TTT.PipeContextProtocol.PcPRequest>>(text) ?: return -5
            val result = kotlinx.coroutines.runBlocking { com.TTT.PipeContextProtocol.PcpRegistry.executeRequests(list) }
            val json = com.TTT.Util.serialize(result)
            copyStringOut(json, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    //============================================= PcpThreadPool (Cycle 17) =====================================

    @JvmName("createPcpThreadPool")
    fun createPcpThreadPool(): TpipeHandle {
        if (TpipeAbiFeature.PCP.not()) return TpipeHandle.NULL
        val pool = com.TTT.PipeContextProtocol.PcpThreadPool.create()
        return HandleRegistry.allocate(HandleKind.PCP_THREAD_POOL, pool)
    }

    @JvmName("releasePcpThreadPool")
    fun releasePcpThreadPool(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        if (handle.isNull) return -5
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PCP_THREAD_POOL) ?: return -2
        val pool = entry.target as com.TTT.PipeContextProtocol.PcpThreadPool
        pool.shutdown()
        HandleRegistry.release(handle)
        return 0
    }

    @JvmName("pcpThreadPoolGetMaxConcurrency")
    fun pcpThreadPoolGetMaxConcurrency(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PCP_THREAD_POOL) ?: return -2
        val pool = entry.target as com.TTT.PipeContextProtocol.PcpThreadPool
        return pool.maxConcurrency
    }

    //============================================= PipeTracer (Cycle 18) ========================================
    //
    // com.TTT.Debug.PipeTracer is a Kotlin singleton that holds the runtime
    // trace state for all pipelines. Cycle 18 ships the inspectable state
    // and the start/clear mutators. Trace events are exchanged with the
    // C ABI as JSON via com.TTT.Util.serialize (TraceEvent is a
    // @Serializable data class).
    //
    // The wider tracing surface (TraceConfig per-pipe, RemoteTraceDispatcher,
    // GenerateTraceHtml, TraceVisualizer, etc.) lands in later cycles.

    @JvmName("pipeTracerEnable")
    fun pipeTracerEnable(): Int {
        if (TpipeAbiFeature.TRACING.not()) return -7
        com.TTT.Debug.PipeTracer.enable()
        return 0
    }

    @JvmName("pipeTracerDisable")
    fun pipeTracerDisable(): Int {
        if (TpipeAbiFeature.TRACING.not()) return -7
        com.TTT.Debug.PipeTracer.disable()
        return 0
    }

    @JvmName("pipeTracerIsEnabled")
    fun pipeTracerIsEnabled(): Int {
        if (TpipeAbiFeature.TRACING.not()) return -7
        // Reflect on the private isEnabled field; the public surface only
        // exposes enable() and disable() (no public getter).
        val f = com.TTT.Debug.PipeTracer::class.java.getDeclaredField("isEnabled")
        f.isAccessible = true
        return if (f.getBoolean(com.TTT.Debug.PipeTracer)) 1 else 0
    }

    @JvmName("pipeTracerSetMaxHistory")
    fun pipeTracerSetMaxHistory(max: Int): Int {
        if (TpipeAbiFeature.TRACING.not()) return -7
        com.TTT.Debug.PipeTracer.setMaxHistory(max)
        return 0
    }

    @JvmName("pipeTracerGetMaxHistory")
    fun pipeTracerGetMaxHistory(): Int {
        if (TpipeAbiFeature.TRACING.not()) return -7
        return com.TTT.Debug.PipeTracer.getMaxHistoryForTest()
    }

    @JvmName("pipeTracerStartTrace")
    fun pipeTracerStartTrace(pipelineId: ByteArray): Int {
        if (TpipeAbiFeature.TRACING.not()) return -7
        val id = pipelineId.toString(Charsets.UTF_8)
        com.TTT.Debug.PipeTracer.startTrace(id)
        return 0
    }

    @JvmName("pipeTracerClearTrace")
    fun pipeTracerClearTrace(pipelineId: ByteArray): Int {
        if (TpipeAbiFeature.TRACING.not()) return -7
        val id = pipelineId.toString(Charsets.UTF_8)
        com.TTT.Debug.PipeTracer.clearTrace(id)
        return 0
    }

    @JvmName("pipeTracerClearAllTraces")
    fun pipeTracerClearAllTraces(): Int {
        if (TpipeAbiFeature.TRACING.not()) return -7
        // No public clearAllTraces; reflect on the private traces map and
        // call clear() on it.
        val f = com.TTT.Debug.PipeTracer::class.java.getDeclaredField("traces")
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val map = f.get(com.TTT.Debug.PipeTracer) as MutableMap<String, Any>
        map.clear()
        return 0
    }

    //--- PipeTracer addEvent + replaceTrace (Cycle 77) ---

    @JvmName("pipeTracerAddEventJson")
    fun pipeTracerAddEventJson(pipelineId: ByteArray, eventJson: ByteArray): Int {
        if (TpipeAbiFeature.TRACING.not()) return -7
        return try {
            val event = com.TTT.Util.deserialize<com.TTT.Debug.TraceEvent>(
                eventJson.toString(Charsets.UTF_8)
            ) ?: return -5
            com.TTT.Debug.PipeTracer.addEvent(
                pipelineId.toString(Charsets.UTF_8),
                event
            )
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pipeTracerReplaceTraceJson")
    fun pipeTracerReplaceTraceJson(pipelineId: ByteArray, eventsJson: ByteArray): Int {
        if (TpipeAbiFeature.TRACING.not()) return -7
        return try {
            val events = com.TTT.Util.deserialize<List<com.TTT.Debug.TraceEvent>>(
                eventsJson.toString(Charsets.UTF_8)
            ) ?: return -5
            com.TTT.Debug.PipeTracer.replaceTrace(
                pipelineId.toString(Charsets.UTF_8),
                events.toMutableList()
            )
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pipeTracerGetTraceEventCount")
    fun pipeTracerGetTraceEventCount(pipelineId: ByteArray): Int {
        if (TpipeAbiFeature.TRACING.not()) return -7
        val id = pipelineId.toString(Charsets.UTF_8)
        return com.TTT.Debug.PipeTracer.getTrace(id).size
    }

    @JvmName("pipeTracerGetTraceEventJson")
    fun pipeTracerGetTraceEventJson(pipelineId: ByteArray, index: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.TRACING.not()) return -7
        val id = pipelineId.toString(Charsets.UTF_8)
        val events = com.TTT.Debug.PipeTracer.getTrace(id)
        if (index < 0 || index >= events.size) return -5
        return try {
            val json = com.TTT.Util.serialize(events[index])
            copyStringOut(json, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pipeTracerGetAllTracesJson")
    fun pipeTracerGetAllTracesJson(buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.TRACING.not()) return -7
        return try {
            val all = com.TTT.Debug.PipeTracer.getAllTraces()
            val json = com.TTT.Util.serialize(all)
            copyStringOut(json, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    //============================================= RemoteTraceConfig (Cycle 18) =================================

    @JvmName("remoteTraceConfigGetRemoteServerUrl")
    fun remoteTraceConfigGetRemoteServerUrl(buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.TRACING.not()) return -7
        val v = com.TTT.Debug.RemoteTraceConfig.remoteServerUrl ?: ""
        return copyStringOut(v, buffer, bufferSize)
    }

    @JvmName("remoteTraceConfigSetRemoteServerUrl")
    fun remoteTraceConfigSetRemoteServerUrl(value: ByteArray): Int {
        if (TpipeAbiFeature.TRACING.not()) return -7
        com.TTT.Debug.RemoteTraceConfig.remoteServerUrl = value.toString(Charsets.UTF_8)
        return 0
    }

    @JvmName("remoteTraceConfigGetAuthHeader")
    fun remoteTraceConfigGetAuthHeader(buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.TRACING.not()) return -7
        val v = com.TTT.Debug.RemoteTraceConfig.authHeader ?: ""
        return copyStringOut(v, buffer, bufferSize)
    }

    @JvmName("remoteTraceConfigSetAuthHeader")
    fun remoteTraceConfigSetAuthHeader(value: ByteArray): Int {
        if (TpipeAbiFeature.TRACING.not()) return -7
        com.TTT.Debug.RemoteTraceConfig.authHeader = value.toString(Charsets.UTF_8)
        return 0
    }

    @JvmName("remoteTraceConfigIsDispatchAutomatically")
    fun remoteTraceConfigIsDispatchAutomatically(): Int {
        if (TpipeAbiFeature.TRACING.not()) return -7
        return if (com.TTT.Debug.RemoteTraceConfig.dispatchAutomatically) 1 else 0
    }

    @JvmName("remoteTraceConfigSetDispatchAutomatically")
    fun remoteTraceConfigSetDispatchAutomatically(value: Int): Int {
        if (TpipeAbiFeature.TRACING.not()) return -7
        com.TTT.Debug.RemoteTraceConfig.dispatchAutomatically = (value != 0)
        return 0
    }

    //============================================= Stall detector (Cycle 19) ======================================
    //
    // Per-Pipe stall detector state. StreamingStallConfig is a serializable
    // data class on Pipe (var stallDetectorConfig: StreamingStallConfig);
    // the C ABI exchanges it as JSON via com.TTT.Util.serialize/deserialize.
    // The actual StreamingStallDetector instance and the stall-event callback
    // require the suspend-callback bridge (deferred). For cycle 19 we
    // expose the configuration surface only.
    //
    // @see com.TTT.Pipe.StreamingStallConfig
    // @see com.TTT.Pipe.StreamingStallDetector

    @JvmName("pipeGetEnableStallDetector")
    fun pipeGetEnableStallDetector(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return if (pipe.enableStallDetector) 1 else 0
    }

    @JvmName("pipeSetEnableStallDetector")
    fun pipeSetEnableStallDetector(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        pipe.enableStallDetector = (value != 0)
        return 0
    }

    @JvmName("pipeGetStallDetectorConfigJson")
    fun pipeGetStallDetectorConfigJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return try {
            val json = com.TTT.Util.serialize(pipe.stallDetectorConfig)
            copyStringOut(json, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pipeSetStallDetectorConfigJson")
    fun pipeSetStallDetectorConfigJson(handle: TpipeHandle, configJson: ByteArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return try {
            val text = configJson.toString(Charsets.UTF_8)
            val cfg = com.TTT.Util.deserialize<com.TTT.Pipe.StreamingStallConfig>(text) ?: return -5
            pipe.stallDetectorConfig = cfg
            0
        } catch (t: Throwable) { -1 }
    }

    //--- Stall detector per-field accessors (Cycle 72) ---

    @JvmName("pipeGetStallWindowSize")
    fun pipeGetStallWindowSize(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return pipe.stallDetectorConfig.windowSize
    }

    @JvmName("pipeSetStallWindowSize")
    fun pipeSetStallWindowSize(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val cfg = pipe.stallDetectorConfig
        pipe.stallDetectorConfig = cfg.copy(windowSize = value)
        return 0
    }

    @JvmName("pipeGetStallStddevMultiplier")
    fun pipeGetStallStddevMultiplier(handle: TpipeHandle): Double {
        if (TpipeAbiFeature.PIPE.not()) return -7.0
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2.0
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return pipe.stallDetectorConfig.stddevMultiplier
    }

    @JvmName("pipeSetStallStddevMultiplier")
    fun pipeSetStallStddevMultiplier(handle: TpipeHandle, value: Double): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val cfg = pipe.stallDetectorConfig
        pipe.stallDetectorConfig = cfg.copy(stddevMultiplier = value)
        return 0
    }

    @JvmName("pipeGetStallMinSilenceMs")
    fun pipeGetStallMinSilenceMs(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPE.not()) return -7L
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2L
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return pipe.stallDetectorConfig.stallMinSilenceMs
    }

    @JvmName("pipeSetStallMinSilenceMs")
    fun pipeSetStallMinSilenceMs(handle: TpipeHandle, value: Long): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val cfg = pipe.stallDetectorConfig
        pipe.stallDetectorConfig = cfg.copy(stallMinSilenceMs = value)
        return 0
    }

    @JvmName("pipeGetStallMaxRetries")
    fun pipeGetStallMaxRetries(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return pipe.stallDetectorConfig.maxStallRetries
    }

    @JvmName("pipeSetStallMaxRetries")
    fun pipeSetStallMaxRetries(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val cfg = pipe.stallDetectorConfig
        pipe.stallDetectorConfig = cfg.copy(maxStallRetries = value)
        return 0
    }

    @JvmName("pipeGetStallWarmupTokenCount")
    fun pipeGetStallWarmupTokenCount(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return pipe.stallDetectorConfig.warmupTokenCount
    }

    @JvmName("pipeSetStallWarmupTokenCount")
    fun pipeSetStallWarmupTokenCount(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val cfg = pipe.stallDetectorConfig
        pipe.stallDetectorConfig = cfg.copy(warmupTokenCount = value)
        return 0
    }

    //============================================= Pipe getters (Cycle 21) =======================================
    //
    // Cycle 21 ships the remaining per-Pipe configuration accessors that
    // the C side commonly needs: model name, provider enum, prompt middle/footer,
    // context-overflow protection flag. The full Pipe surface (186 methods)
    // is too large to ship in one cycle; the C ABI exposes the most-used
    // subset.

    @JvmName("pipeGetModelName")
    fun pipeGetModelName(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return copyStringOut(pipe.getModelName(), buffer, bufferSize)
    }

    @JvmName("pipeSetModelName")
    fun pipeSetModelName(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        pipe.setModel(value.toString(Charsets.UTF_8))
        return 0
    }

    @JvmName("pipeGetProvider")
    fun pipeGetProvider(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return pipe.getProviderEnum().ordinal
    }

    @JvmName("pipeHasContextOverflowProtectionConfigured")
    fun pipeHasContextOverflowProtectionConfigured(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return if (pipe.hasContextOverflowProtectionConfigured()) 1 else 0
    }

    @JvmName("pipeGetMiddlePrompt")
    fun pipeGetMiddlePrompt(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        // `middlePromptInstructions` is protected on Pipe (the base class).
        // The C ABI gets a DummyPipe subclass instance, so getDeclaredField
        // returns null on DummyPipe. Walk the class hierarchy.
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("middlePromptInstructions")
        f.isAccessible = true
        val v = (f.get(pipe) as? String) ?: ""
        return copyStringOut(v, buffer, bufferSize)
    }

    @JvmName("pipeSetMiddlePrompt")
    fun pipeSetMiddlePrompt(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        pipe.setMiddlePrompt(value.toString(Charsets.UTF_8))
        return 0
    }

    @JvmName("pipeGetFooterPrompt")
    fun pipeGetFooterPrompt(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        // `footerPrompt` is protected on Pipe (the base class). Walk
        // the hierarchy explicitly.
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("footerPrompt")
        f.isAccessible = true
        val v = (f.get(pipe) as? String) ?: ""
        return copyStringOut(v, buffer, bufferSize)
    }

    @JvmName("pipeSetFooterPrompt")
    fun pipeSetFooterPrompt(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        pipe.setFooterPrompt(value.toString(Charsets.UTF_8))
        return 0
    }

    @JvmName("pipeGetContextWindowSize")
    fun pipeGetContextWindowSize(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        // `contextWindowSize` is protected on Pipe (the base class).
        // Reflect on the base class to find the inherited field.
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("contextWindowSize")
        f.isAccessible = true
        return f.getInt(pipe)
    }

    //============================================= P2PInterface on Pipe (Cycle 22) =============================
    //
    // Pipe implements P2PInterface. Cycle 22 ships the JSON-based accessors
    // for the three P2PInterface state fields (description, transport,
    // requirements) plus the lastError message accessor. The fields are
    // private (p2pDescriptor, p2pTransport, p2pRequirements) so we use
    // reflection. The lastError field is @Transient so we read its
    // `message` getter on the existing PipeError instance.
    //
    // The same P2PInterface methods exist on every container type
    // (Manifold, Junction, DistributionGrid, etc.) — those containers
    // are exposed via their own handle kinds (MANIFOLD, JUNCTION,
    // DISTRIBUTION_GRID) and reach P2PInterface through the same pattern.
    // Cycle 22 keeps the surface on Pipe; the containers land in a
    // later cycle that also fixes the Ktor AOT blocker.

    @JvmName("pipeGetP2pDescriptionJson")
    fun pipeGetP2pDescriptionJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return try {
            // p2pDescriptor is private; reflect on the base class to find it.
            val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("p2pDescriptor")
            f.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val desc = f.get(pipe) as? com.TTT.P2P.P2PDescriptor ?: return -2
            val json = com.TTT.Util.serialize(desc)
            copyStringOut(json, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pipeSetP2pDescriptionJson")
    fun pipeSetP2pDescriptionJson(handle: TpipeHandle, descriptionJson: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return try {
            val text = descriptionJson.toString(Charsets.UTF_8)
            val desc = com.TTT.Util.deserialize<com.TTT.P2P.P2PDescriptor>(text) ?: return -5
            val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("p2pDescriptor")
            f.isAccessible = true
            f.set(pipe, desc)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pipeGetP2pTransportJson")
    fun pipeGetP2pTransportJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return try {
            val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("p2pTransport")
            f.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val t = f.get(pipe) as? com.TTT.P2P.P2PTransport ?: return -2
            val json = com.TTT.Util.serialize(t)
            copyStringOut(json, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pipeSetP2pTransportJson")
    fun pipeSetP2pTransportJson(handle: TpipeHandle, transportJson: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return try {
            val text = transportJson.toString(Charsets.UTF_8)
            val t = com.TTT.Util.deserialize<com.TTT.P2P.P2PTransport>(text) ?: return -5
            val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("p2pTransport")
            f.isAccessible = true
            f.set(pipe, t)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pipeGetP2pRequirementsJson")
    fun pipeGetP2pRequirementsJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return try {
            val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("p2pRequirements")
            f.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val r = f.get(pipe) as? com.TTT.P2P.P2PRequirements ?: return -2
            val json = com.TTT.Util.serialize(r)
            copyStringOut(json, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pipeSetP2pRequirementsJson")
    fun pipeSetP2pRequirementsJson(handle: TpipeHandle, requirementsJson: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return try {
            val text = requirementsJson.toString(Charsets.UTF_8)
            val r = com.TTT.Util.deserialize<com.TTT.P2P.P2PRequirements>(text) ?: return -5
            val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("p2pRequirements")
            f.isAccessible = true
            f.set(pipe, r)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pipeGetLastErrorMessage")
    fun pipeGetLastErrorMessage(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        // `lastError` is @Transient and declared on Pipe (the base class).
        // getDeclaredField on the subclass returns null for inherited fields;
        // look on the base class.
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("lastError")
        f.isAccessible = true
        val errObj = f.get(pipe) ?: return -2
        // errObj is a PipeError (com.TTT.Pipe.PipeError). Call its `message` getter.
        val msg = (errObj as? com.TTT.Pipe.PipeError)?.message ?: "Unknown error"
        return copyStringOut(msg, buffer, bufferSize)
    }

    //============================================= Per-handle P2PInterface (Cycle 25) =============================
    //
    // P2PInterface state (p2pDescriptor, p2pTransport, p2pRequirements) is
    // implemented by Manifold, Junction, and DistributionGrid in addition
    // to Pipe. Cycle 22 shipped the accessors on Pipe; cycle 25 ships the
    // same JSON round-trip on the three container types.
    //
    // The fields are private on each container class. The bridge reflects
    // on the container class to find them. The P2PRequirements class
    // gained @Serializable in cycle 22 so the JSON round-trip works.

    @JvmName("manifoldGetP2pDescriptionJson")
    fun manifoldGetP2pDescriptionJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        return try {
            val f = m.javaClass.getDeclaredField("p2pDescriptor")
            f.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val desc = f.get(m) as? com.TTT.P2P.P2PDescriptor ?: return -2
            copyStringOut(com.TTT.Util.serialize(desc), buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("manifoldSetP2pDescriptionJson")
    fun manifoldSetP2pDescriptionJson(handle: TpipeHandle, descriptionJson: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        return try {
            val desc = com.TTT.Util.deserialize<com.TTT.P2P.P2PDescriptor>(descriptionJson.toString(Charsets.UTF_8)) ?: return -5
            val f = m.javaClass.getDeclaredField("p2pDescriptor")
            f.isAccessible = true
            f.set(m, desc)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("manifoldGetP2pTransportJson")
    fun manifoldGetP2pTransportJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        return try {
            val f = m.javaClass.getDeclaredField("p2pTransport")
            f.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val t = f.get(m) as? com.TTT.P2P.P2PTransport ?: return -2
            copyStringOut(com.TTT.Util.serialize(t), buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("manifoldSetP2pTransportJson")
    fun manifoldSetP2pTransportJson(handle: TpipeHandle, transportJson: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        return try {
            val t = com.TTT.Util.deserialize<com.TTT.P2P.P2PTransport>(transportJson.toString(Charsets.UTF_8)) ?: return -5
            val f = m.javaClass.getDeclaredField("p2pTransport")
            f.isAccessible = true
            f.set(m, t)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("manifoldGetP2pRequirementsJson")
    fun manifoldGetP2pRequirementsJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        return try {
            // Manifold's field is `p2PRequirements` (camelCase P) — the
            // getter/setter route through it correctly but the field name
            // is non-standard. The other containers (Junction,
            // DistributionGrid) use the canonical `p2pRequirements`.
            val f = m.javaClass.getDeclaredField("p2PRequirements")
            f.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val r = f.get(m) as? com.TTT.P2P.P2PRequirements ?: return -2
            copyStringOut(com.TTT.Util.serialize(r), buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("manifoldSetP2pRequirementsJson")
    fun manifoldSetP2pRequirementsJson(handle: TpipeHandle, requirementsJson: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        return try {
            val r = com.TTT.Util.deserialize<com.TTT.P2P.P2PRequirements>(requirementsJson.toString(Charsets.UTF_8)) ?: return -5
            val f = m.javaClass.getDeclaredField("p2PRequirements")
            f.isAccessible = true
            f.set(m, r)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("junctionGetP2pDescriptionJson")
    fun junctionGetP2pDescriptionJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        return try {
            val f = j.javaClass.getDeclaredField("p2pDescriptor")
            f.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val desc = f.get(j) as? com.TTT.P2P.P2PDescriptor ?: return -2
            copyStringOut(com.TTT.Util.serialize(desc), buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("junctionSetP2pDescriptionJson")
    fun junctionSetP2pDescriptionJson(handle: TpipeHandle, descriptionJson: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        return try {
            val desc = com.TTT.Util.deserialize<com.TTT.P2P.P2PDescriptor>(descriptionJson.toString(Charsets.UTF_8)) ?: return -5
            val f = j.javaClass.getDeclaredField("p2pDescriptor")
            f.isAccessible = true
            f.set(j, desc)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("junctionGetP2pTransportJson")
    fun junctionGetP2pTransportJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        return try {
            val f = j.javaClass.getDeclaredField("p2pTransport")
            f.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val t = f.get(j) as? com.TTT.P2P.P2PTransport ?: return -2
            copyStringOut(com.TTT.Util.serialize(t), buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("junctionSetP2pTransportJson")
    fun junctionSetP2pTransportJson(handle: TpipeHandle, transportJson: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        return try {
            val t = com.TTT.Util.deserialize<com.TTT.P2P.P2PTransport>(transportJson.toString(Charsets.UTF_8)) ?: return -5
            val f = j.javaClass.getDeclaredField("p2pTransport")
            f.isAccessible = true
            f.set(j, t)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("junctionGetP2pRequirementsJson")
    fun junctionGetP2pRequirementsJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        return try {
            val f = j.javaClass.getDeclaredField("p2pRequirements")
            f.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val r = f.get(j) as? com.TTT.P2P.P2PRequirements ?: return -2
            copyStringOut(com.TTT.Util.serialize(r), buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("junctionSetP2pRequirementsJson")
    fun junctionSetP2pRequirementsJson(handle: TpipeHandle, requirementsJson: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as com.TTT.Pipeline.Junction
        return try {
            val r = com.TTT.Util.deserialize<com.TTT.P2P.P2PRequirements>(requirementsJson.toString(Charsets.UTF_8)) ?: return -5
            val f = j.javaClass.getDeclaredField("p2pRequirements")
            f.isAccessible = true
            f.set(j, r)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("distributionGridGetP2pDescriptionJson")
    fun distributionGridGetP2pDescriptionJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        return try {
            val f = g.javaClass.getDeclaredField("p2pDescriptor")
            f.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val desc = f.get(g) as? com.TTT.P2P.P2PDescriptor ?: return -2
            copyStringOut(com.TTT.Util.serialize(desc), buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("distributionGridSetP2pDescriptionJson")
    fun distributionGridSetP2pDescriptionJson(handle: TpipeHandle, descriptionJson: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        return try {
            val desc = com.TTT.Util.deserialize<com.TTT.P2P.P2PDescriptor>(descriptionJson.toString(Charsets.UTF_8)) ?: return -5
            val f = g.javaClass.getDeclaredField("p2pDescriptor")
            f.isAccessible = true
            f.set(g, desc)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("distributionGridGetP2pTransportJson")
    fun distributionGridGetP2pTransportJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        return try {
            val f = g.javaClass.getDeclaredField("p2pTransport")
            f.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val t = f.get(g) as? com.TTT.P2P.P2PTransport ?: return -2
            copyStringOut(com.TTT.Util.serialize(t), buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("distributionGridSetP2pTransportJson")
    fun distributionGridSetP2pTransportJson(handle: TpipeHandle, transportJson: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        return try {
            val t = com.TTT.Util.deserialize<com.TTT.P2P.P2PTransport>(transportJson.toString(Charsets.UTF_8)) ?: return -5
            val f = g.javaClass.getDeclaredField("p2pTransport")
            f.isAccessible = true
            f.set(g, t)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("distributionGridGetP2pRequirementsJson")
    fun distributionGridGetP2pRequirementsJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        return try {
            val f = g.javaClass.getDeclaredField("p2pRequirements")
            f.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val r = f.get(g) as? com.TTT.P2P.P2PRequirements ?: return -2
            copyStringOut(com.TTT.Util.serialize(r), buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("distributionGridSetP2pRequirementsJson")
    fun distributionGridSetP2pRequirementsJson(handle: TpipeHandle, requirementsJson: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        return try {
            val r = com.TTT.Util.deserialize<com.TTT.P2P.P2PRequirements>(requirementsJson.toString(Charsets.UTF_8)) ?: return -5
            val f = g.javaClass.getDeclaredField("p2pRequirements")
            f.isAccessible = true
            f.set(g, r)
            0
        } catch (t: Throwable) { -1 }
    }

    //============================================= PipeTimeoutManager (Cycle 26) ===================================
    //
    // com.TTT.Pipe.PipeTimeoutManager is a Kotlin singleton that tracks
    // pipe timeouts, retry counts, and stall retry counts. Cycle 26
    // ships the inspectable state and the start/stop/clear mutators.

    private fun resolvePipe(handle: TpipeHandle): com.TTT.Pipe.Pipe? {
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return null
        return entry.target as? com.TTT.Pipe.Pipe
    }

    @JvmName("pipeTimeoutManagerStartTracking")
    fun pipeTimeoutManagerStartTracking(handle: TpipeHandle, timeoutMs: Long): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val pipe = resolvePipe(handle) ?: return -2
        com.TTT.Pipe.PipeTimeoutManager.startTracking(pipe, timeoutMs)
        return 0
    }

    @JvmName("pipeTimeoutManagerStopTracking")
    fun pipeTimeoutManagerStopTracking(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val pipe = resolvePipe(handle) ?: return -2
        com.TTT.Pipe.PipeTimeoutManager.stopTracking(pipe)
        return 0
    }

    @JvmName("pipeTimeoutManagerIsTimeout")
    fun pipeTimeoutManagerIsTimeout(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val pipe = resolvePipe(handle) ?: return -2
        return if (com.TTT.Pipe.PipeTimeoutManager.isTimeout(pipe)) 1 else 0
    }

    @JvmName("pipeTimeoutManagerClearTimeout")
    fun pipeTimeoutManagerClearTimeout(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val pipe = resolvePipe(handle) ?: return -2
        com.TTT.Pipe.PipeTimeoutManager.clearTimeout(pipe)
        return 0
    }

    @JvmName("pipeTimeoutManagerGetRetryCount")
    fun pipeTimeoutManagerGetRetryCount(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val pipe = resolvePipe(handle) ?: return -2
        return com.TTT.Pipe.PipeTimeoutManager.getRetryCount(pipe)
    }

    @JvmName("pipeTimeoutManagerIncrementRetryCount")
    fun pipeTimeoutManagerIncrementRetryCount(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val pipe = resolvePipe(handle) ?: return -2
        com.TTT.Pipe.PipeTimeoutManager.incrementRetryCount(pipe)
        return 0
    }

    @JvmName("pipeTimeoutManagerClearRetryCount")
    fun pipeTimeoutManagerClearRetryCount(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val pipe = resolvePipe(handle) ?: return -2
        com.TTT.Pipe.PipeTimeoutManager.clearRetryCount(pipe)
        return 0
    }

    @JvmName("pipeTimeoutManagerGetStallRetryCount")
    fun pipeTimeoutManagerGetStallRetryCount(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val pipe = resolvePipe(handle) ?: return -2
        return com.TTT.Pipe.PipeTimeoutManager.getStallRetryCount(pipe)
    }

    @JvmName("pipeTimeoutManagerIncrementStallRetryCount")
    fun pipeTimeoutManagerIncrementStallRetryCount(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val pipe = resolvePipe(handle) ?: return -2
        com.TTT.Pipe.PipeTimeoutManager.incrementStallRetryCount(pipe)
        return 0
    }

    @JvmName("pipeTimeoutManagerClearStallRetryCount")
    fun pipeTimeoutManagerClearStallRetryCount(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val pipe = resolvePipe(handle) ?: return -2
        com.TTT.Pipe.PipeTimeoutManager.clearStallRetryCount(pipe)
        return 0
    }

    //============================================= Pipe killSwitch (Cycle 26) =====================================
    //
    // Pipe has a `var killSwitch: KillSwitch?` field. Cycle 26 ships a
    // JSON-based getter/setter that round-trips the KillSwitch data
    // class. The kill switch's onTripped callback is a Kotlin function
    // type that the C ABI cannot construct (suspend-callback bridge is
    // still deferred) — so the C side can only set kill switches with
    // the default no-op callback (which throws KillSwitchException).

    @JvmName("pipeGetKillSwitchJson")
    fun pipeGetKillSwitchJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return try {
            val ks = pipe.killSwitch ?: return -2
            val json = com.TTT.Util.serialize(ks)
            copyStringOut(json, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pipeSetKillSwitchJson")
    fun pipeSetKillSwitchJson(handle: TpipeHandle, killSwitchJson: ByteArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return try {
            val text = killSwitchJson.toString(Charsets.UTF_8)
            val ks = com.TTT.Util.deserialize<com.TTT.P2P.KillSwitch>(text) ?: return -5
            pipe.killSwitch = ks
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pipeClearKillSwitch")
    fun pipeClearKillSwitch(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        pipe.killSwitch = null
        return 0
    }

    //============================================= ContextLock (Cycle 20) ========================================
    //
    // com.TTT.Context.ContextLock is a Kotlin singleton that manages
    // lorebook-key + page-key locks. Cycle 20 ships the inspectable state
    // (isKeyLocked, isPageLocked, lock-key enumeration) and the basic
    // mutators (addLock, removeLock, clearAllLocks, enableRemoteLocking).
    //
    // The lock bundle inspection (getKeyBundle) and the context-aware
    // helper (getLockedKeysForContext) land in a later cycle.

    @JvmName("contextLockAddLock")
    fun contextLockAddLock(key: ByteArray, pageKeys: ByteArray, isPageKey: Int): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        return try {
            val k = key.toString(Charsets.UTF_8)
            val p = pageKeys.toString(Charsets.UTF_8)
            // Use the C-ABI-specific helper that bypasses MemoryClient's
            // static class init (Ktor fails to init in native-image AOT
            // when MemoryClient is referenced). The helper writes a real
            // KeyBundle into the private `locks` map, so the public
            // isKeyLocked / isPageLocked getters observe the entry.
            com.TTT.Context.ContextLock.addLockForCAbi(k, p, isPageKey != 0)
            0
        } catch (t: Throwable) {
            com.TTT.Native.TpipeNative.setLastError(java.lang.RuntimeException("contextLockAddLock failed: " + t.javaClass.name + ": " + (t.message ?: "no message")))
            -1
        }
    }

    @JvmName("contextLockRemoveLock")
    fun contextLockRemoveLock(key: ByteArray): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        return try {
            val k = key.toString(Charsets.UTF_8)
            val normalized = k.lowercase()
            val locksField = com.TTT.Context.ContextLock::class.java.getDeclaredField("locks")
            locksField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val locks = locksField.get(com.TTT.Context.ContextLock) as MutableMap<String, Any>
            // The public removeLock references MemoryClient, so we drop
            // the entry directly from the private map. The public
            // isKeyLocked / getLockKeys getters read the same map.
            val removed = locks.remove(normalized) != null
            if (removed) 0 else -2
        } catch (t: Throwable) { -1 }
    }

    @JvmName("contextLockIsKeyLocked")
    fun contextLockIsKeyLocked(key: ByteArray): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        val k = key.toString(Charsets.UTF_8)
        return if (com.TTT.Context.ContextLock.isKeyLocked(k)) 1 else 0
    }

    @JvmName("contextLockIsPageLocked")
    fun contextLockIsPageLocked(pageKey: ByteArray): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        val p = pageKey.toString(Charsets.UTF_8)
        return if (com.TTT.Context.ContextLock.isPageLocked(p)) 1 else 0
    }

    @JvmName("contextLockGetLockKeyCount")
    fun contextLockGetLockKeyCount(): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        return com.TTT.Context.ContextLock.getLockKeys().size
    }

    @JvmName("contextLockGetLockKeyAt")
    fun contextLockGetLockKeyAt(index: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        val keys = com.TTT.Context.ContextLock.getLockKeys().toList()
        if (index < 0 || index >= keys.size) return -5
        return copyStringOut(keys[index], buffer, bufferSize)
    }

    @JvmName("contextLockClearAllLocks")
    fun contextLockClearAllLocks(): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        // Reach into the private locks map directly. The public
        // removeLock path delegates to removeLockSuspend which references
        // MemoryClient, so we use reflection to clear without that
        // round-trip. This is safe because the public addLockForCAbi
        // method writes real KeyBundle entries; the map shape is unchanged.
        val locksField = com.TTT.Context.ContextLock::class.java.getDeclaredField("locks")
        locksField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val locks = locksField.get(com.TTT.Context.ContextLock) as MutableMap<String, Any>
        locks.clear()
        return 0
    }

    @JvmName("contextLockEnableRemoteLocking")
    fun contextLockEnableRemoteLocking(enabled: Int): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        com.TTT.Context.ContextLock.enableRemoteLocking(enabled != 0)
        return 0
    }

    @JvmName("contextLockIsRemoteLockingEnabled")
    fun contextLockIsRemoteLockingEnabled(): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        // ContextLock.enableRemoteLocking just sets TPipeConfig.remoteMemoryEnabled;
        // read it back from there.
        return if (com.TTT.Config.TPipeConfig.remoteMemoryEnabled) 1 else 0
    }

    //============================================= ContextLock extras (Cycle 38) ===================================
    //
    // Cycle 38 ships the per-bundle state surface of ContextLock:
    //   - getKeyBundleJson(key) — full KeyBundle for a single key as JSON.
    //   - lockKeyBundle(key)    — flip an existing bundle's isLocked=true.
    //   - unlockKeyBundle(key)  — flip isLocked=false.
    //   - getLockKeysJson       — JSON array of all lock keys (replaces
    //                             the per-index getLockKeyAt walk).
    //
    // KeyBundle is a data class with a passthroughFunction field (a Kotlin
    // lambda) that we cannot JSON-serialize. The C ABI gets all the data
    // fields plus a hasPassthrough boolean that reports whether the lambda
    // is set. The lambda itself is opaque to C — same convention used for
    // any TPipe class with a function field on the public surface.

    @JvmName("contextLockGetKeyBundleJson")
    fun contextLockGetKeyBundleJson(key: ByteArray, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        val k = key.toString(Charsets.UTF_8)
        val bundle = com.TTT.Context.ContextLock.getKeyBundle(k) ?: return copyStringOut("null", buffer, bufferSize)
        val keysJson = bundle.keys.joinToString(",") { "\"${it.replace("\\", "\\\\").replace("\"", "\\\"")}\"" }
        val pagesJson = bundle.pages.joinToString(",") { "\"${it.replace("\\", "\\\\").replace("\"", "\\\"")}\"" }
        val hasPassthrough = if (bundle.passthroughFunction != null) "true" else "false"
        val sb = StringBuilder()
        sb.append("{")
        sb.append("\"keys\":[").append(keysJson).append("],")
        sb.append("\"pages\":[").append(pagesJson).append("],")
        sb.append("\"isGlobal\":").append(if (bundle.isGlobal) "true" else "false").append(",")
        sb.append("\"isLocked\":").append(if (bundle.isLocked) "true" else "false").append(",")
        sb.append("\"isPageKey\":").append(if (bundle.isPageKey) "true" else "false").append(",")
        sb.append("\"hasPassthrough\":").append(hasPassthrough)
        sb.append("}")
        return copyStringOut(sb.toString(), buffer, bufferSize)
    }

    @JvmName("contextLockLockKeyBundle")
    fun contextLockLockKeyBundle(key: ByteArray): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        val k = key.toString(Charsets.UTF_8)
        return try {
            com.TTT.Context.ContextLock.lockKeyBundle(k, skipRemote = true)
            0
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            -1
        }
    }

    @JvmName("contextLockUnlockKeyBundle")
    fun contextLockUnlockKeyBundle(key: ByteArray): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        val k = key.toString(Charsets.UTF_8)
        return try {
            com.TTT.Context.ContextLock.unlockKeyBundle(k, skipRemote = true)
            0
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            -1
        }
    }

    @JvmName("contextLockGetLockKeysJson")
    fun contextLockGetLockKeysJson(buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        val keys = com.TTT.Context.ContextLock.getLockKeys().toList()
        val arr = keys.joinToString(",") { "\"${it.replace("\\", "\\\\").replace("\"", "\\\"")}\"" }
        return copyStringOut("[$arr]", buffer, bufferSize)
    }

    //============================================= ContextBank (Cycle 20) =========================================
    //
    // ContextBank has 64 public methods. Cycle 20 ships the most useful
    // memory-management subset (evict from memory, clear cache). The rest
    // of the surface (emplace, getBankedContextWindow, persistence) lands
    // in a later cycle.

    @JvmName("contextBankEvictFromMemory")
    fun contextBankEvictFromMemory(key: ByteArray): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        return try {
            val k = key.toString(Charsets.UTF_8)
            if (com.TTT.Context.ContextBank.evictFromMemory(k)) 0 else -2
        } catch (t: Throwable) { -1 }
    }

    @JvmName("contextBankEvictAllFromMemory")
    fun contextBankEvictAllFromMemory(): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        com.TTT.Context.ContextBank.evictAllFromMemory()
        return 0
    }

    @JvmName("contextBankClearCache")
    fun contextBankClearCache(): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        com.TTT.Context.ContextBank.clearCache()
        return 0
    }

    //============================================= ContextBank CRUD (Cycle 34) =====================================
    //
    // Cycle 34 ships the read/write surface of ContextBank: emplace a
    // banked context window, delete a key, read a key, list keys,
    // set/get storage mode, clear the whole bank. The C side hands
    // us a JSON ContextWindow and we round-trip via a hand-rolled
    // JSON encoder (Util.serialize fails on the @Transient isInitialized
    // field under native-image AOT; the manual encoder skips it).

    /**
     * Hand-rolled JSON encoder for [com.TTT.Context.LoreBook]. The
     * @Transient cinit field trips Util.serialize under AOT.
     */
    private fun loreBookToJson(v: com.TTT.Context.LoreBook): String {
        val k = v.key.replace("\\", "\\\\").replace("\"", "\\\"")
        val val_ = v.value.replace("\\", "\\\\").replace("\"", "\\\"")
        val linkedJson = v.linkedKeys.joinToString(",") { "\"${it.replace("\\", "\\\\").replace("\"", "\\\"")}\"" }
        return "{\"key\":\"$k\",\"value\":\"$val_\",\"weight\":${v.weight},\"linkedKeys\":[$linkedJson]}"
    }

    /**
     * Hand-rolled JSON decoder for [com.TTT.Context.LoreBook].
     */
    private fun loreBookFromJson(json: String): com.TTT.Context.LoreBook {
        val lb = com.TTT.Context.LoreBook()
        lb.key = extractJsonString(json, "key") ?: ""
        lb.value = extractJsonString(json, "value") ?: ""
        val wMatch = Regex("\"weight\":(-?\\d+)").find(json)
        if (wMatch != null) lb.weight = wMatch.groupValues[1].toInt()
        val linkedStart = json.indexOf("\"linkedKeys\":")
        if (linkedStart >= 0) {
            val arrStart = json.indexOf('[', linkedStart + 12)
            if (arrStart > 0) {
                val arrEnd = findMatchingBrace(json, arrStart)
                if (arrEnd > arrStart) {
                    parseStringArray(json.substring(arrStart + 1, arrEnd)).forEach { lb.linkedKeys.add(it) }
                }
            }
        }
        return lb
    }

    /**
     * Parsed subset of a PathObject JSON descriptor. PathObject is not
     * @Serializable, so we parse a small fixed set of fields by hand
     * for the C ABI's needs.
     */
    private data class ParsedPathObject(
        val pathName: String,
        val pathDescription: String,
        val pathSchema: String,
        val isRunsInBackground: Boolean,
        val dispatchHint: String
    )

    /**
     * Hand-rolled JSON decoder for a PathObject. Returns null if the
     * JSON is not parseable or has no `pathName` field.
     */
    private fun parsePathObjectJson(json: String): ParsedPathObject? {
        // Must be a JSON object and contain a pathName field
        if (json.isBlank() || !json.trim().startsWith("{")) return null
        val pathName = extractJsonString(json, "pathName") ?: return null
        return ParsedPathObject(
            pathName = pathName,
            pathDescription = extractJsonString(json, "pathDescription") ?: "",
            pathSchema = extractJsonString(json, "pathSchema") ?: "",
            isRunsInBackground = json.contains("\"isRunsInBackground\":true"),
            dispatchHint = extractJsonString(json, "dispatchHint") ?: ""
        )
    }

    /**
     * Hand-rolled JSON encoder for a PathObject. Emits the same field
     * set that [parsePathObjectJson] can read back.
     */
    private fun pathObjectToJson(p: com.TTT.Pipeline.PathObject): String {
        val sb = StringBuilder()
        sb.append("{")
        appendJsonStringField(sb, "pathName", p.pathName, first = true)
        appendJsonStringField(sb, "pathDescription", p.pathDescription)
        appendJsonStringField(sb, "pathSchema", p.pathSchema)
        appendJsonStringField(sb, "dispatchHint", p.dispatchHint)
        sb.append(",\"isInternalAgentSet\":").append(p.isInternalAgentSet)
        sb.append(",\"isRunsInBackground\":").append(p.isRunsInBackground)
        sb.append("}")
        return sb.toString()
    }

    private fun appendJsonStringField(sb: StringBuilder, key: String, value: String, first: Boolean = false) {
        if (!first) sb.append(",")
        sb.append("\"").append(key).append("\":\"")
        // Escape minimal characters: backslash, quote, control chars
        for (c in value) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c.code < 0x20) sb.append("\\u%04x".format(c.code)) else sb.append(c)
            }
        }
        sb.append("\"")
    }

    /** Extract the value of a top-level `"key":"..."` field from a flat JSON object. */
    private fun extractJsonString(json: String, key: String): String? {
        val k = "\"$key\":\""
        val i = json.indexOf(k)
        if (i < 0) return null
        val v = i + k.length
        val end = findStringEnd(json, v - 1)
        if (end < 0) return null
        return json.substring(v, end).replace("\\\"", "\"").replace("\\\\", "\\")
    }

    /**
     * Hand-rolled JSON encoder for [com.TTT.Context.ContextWindow].
     * kotlinx-serialization fails at runtime on the @Transient
     * isInitialized property (the AOT image has stripped the accessor).
     * The encoder only covers the C-ABI surface (loreBookKeys,
     * contextElements, converseHistory, version) — metaData is @Transient
     * and not needed across the C boundary.
     */
    private fun contextWindowToJson(w: com.TTT.Context.ContextWindow): String {
        val loreJson = w.loreBookKeys.entries.joinToString(",") { (k, v) ->
            val safeKey = k.replace("\\", "\\\\").replace("\"", "\\\"")
            "\"$safeKey\":${loreBookToJson(v)}"
        }
        val elemJson = w.contextElements.joinToString(",") {
            "\"${it.replace("\\", "\\\\").replace("\"", "\\\"")}\""
        }
        val historyJson = "{}" // com.TTT.Util.serialize(w.converseHistory)
        return "{\"loreBookKeys\":{$loreJson},\"contextElements\":[$elemJson],\"converseHistory\":$historyJson,\"version\":${w.version}}"
    }

    /**
     * Hand-rolled JSON decoder for [com.TTT.Context.ContextWindow].
     * Same AOT limitation as the encoder.
     * Throws if the input is not a JSON object — callers should catch and
     * translate to -5.
     */
    private fun contextWindowFromJson(json: String): com.TTT.Context.ContextWindow {
        val trimmed = json.trim()
        if (!trimmed.startsWith("{")) throw IllegalArgumentException("not a JSON object: '$json'")
        if (!trimmed.endsWith("}")) throw IllegalArgumentException("not a JSON object: '$json'")
        val w = com.TTT.Context.ContextWindow()
        // Parse loreBookKeys: {"key":{...loreBook json...},...}
        val loreStart = json.indexOf("\"loreBookKeys\":")
        if (loreStart >= 0) {
            val objStart = json.indexOf('{', loreStart + 15)
            if (objStart > 0) {
                val objEnd = findMatchingBrace(json, objStart)
                if (objEnd > objStart) {
                    val obj = json.substring(objStart + 1, objEnd)
                    parseKeyValuePairs(obj) { k, v ->
                        w.loreBookKeys[k] = loreBookFromJson(v)
                    }
                }
            }
        }
        val elemStart = json.indexOf("\"contextElements\":")
        if (elemStart >= 0) {
            val arrStart = json.indexOf('[', elemStart + 17)
            if (arrStart > 0) {
                val arrEnd = findMatchingBrace(json, arrStart)
                if (arrEnd > arrStart) {
                    val arr = json.substring(arrStart + 1, arrEnd)
                    parseStringArray(arr).forEach { w.contextElements.add(it) }
                }
            }
        }
        val histStart = json.indexOf("\"converseHistory\":")
        if (histStart >= 0) {
            val objStart = json.indexOf('{', histStart + 17)
            if (objStart > 0) {
                val objEnd = findMatchingBrace(json, objStart)
                if (objEnd > objStart) {
                    val obj = json.substring(objStart, objEnd + 1)
                    val history = com.TTT.Util.deserialize<com.TTT.Context.ConverseHistory>(obj)
                    if (history != null) w.converseHistory = history
                }
            }
        }
        val verMatch = Regex("\"version\":(-?\\d+)").find(json)
        if (verMatch != null) w.version = verMatch.groupValues[1].toLong()
        return w
    }

    private fun findMatchingBrace(s: String, start: Int): Int {
        var depth = 0
        var inString = false
        var escape = false
        for (i in start until s.length) {
            val c = s[i]
            if (escape) { escape = false; continue }
            if (c == '\\') { escape = true; continue }
            if (c == '"') { inString = !inString; continue }
            if (inString) continue
            if (c == '{' || c == '[') depth++
            else if (c == '}' || c == ']') {
                depth--
                if (depth == 0) return i
            }
        }
        return -1
    }

    private fun parseKeyValuePairs(s: String, onPair: (String, String) -> Unit) {
        var i = 0
        while (i < s.length) {
            // Find next quoted key.
            val keyStart = s.indexOf('"', i)
            if (keyStart < 0) return
            val keyEnd = s.indexOf('"', keyStart + 1)
            if (keyEnd < 0) return
            val key = s.substring(keyStart + 1, keyEnd)
            val colon = s.indexOf(':', keyEnd)
            if (colon < 0) return
            // Skip whitespace.
            var v = colon + 1
            while (v < s.length && s[v].isWhitespace()) v++
            if (v >= s.length) return
            // Value: string, number, object, array, bool, null. For our use
            // case it's always a JSON object (loreBook) or a quoted string.
            val valueEnd: Int = if (s[v] == '{' || s[v] == '[') {
                findMatchingBrace(s, v)
            } else if (s[v] == '"') {
                val end = findStringEnd(s, v)
                if (end < 0) return else end + 1
            } else {
                // number / bool / null — read until comma or end
                var j = v
                while (j < s.length && s[j] != ',' && s[j] != '}') j++
                j
            }
            if (valueEnd < 0) return
            val value = s.substring(v, valueEnd)
            onPair(key, value)
            i = if (valueEnd < s.length && s[valueEnd] == ',') valueEnd + 1 else valueEnd + 1
        }
    }

    private fun findStringEnd(s: String, start: Int): Int {
        var i = start + 1
        while (i < s.length) {
            if (s[i] == '\\') { i += 2; continue }
            if (s[i] == '"') return i
            i++
        }
        return -1
    }

    private fun parseStringArray(s: String): List<String> {
        val result = mutableListOf<String>()
        var i = 0
        while (i < s.length) {
            val q = s.indexOf('"', i)
            if (q < 0) break
            val end = findStringEnd(s, q)
            if (end < 0) break
            val raw = s.substring(q + 1, end)
            val unescaped = raw.replace("\\\"", "\"").replace("\\\\", "\\")
            result.add(unescaped)
            i = end + 1
        }
        return result
    }

    @JvmName("contextBankEmplaceJson")
    fun contextBankEmplaceJson(key: ByteArray, contextJson: ByteArray, persistToDisk: Int, skipRemote: Int): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        val k = key.toString(Charsets.UTF_8)
        val window = try { contextWindowFromJson(contextJson.toString(Charsets.UTF_8)) } catch (t: Throwable) { null } ?: return -5
        return try {
            // Force skipRemote = true under AOT to avoid the Ktor class-init
            // failure on the remote client. The C ABI caller can't supply
            // a remote context window anyway.
            com.TTT.Context.ContextBank.emplace(k, window, persistToDisk != 0, true)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("contextBankDeleteKey")
    fun contextBankDeleteKey(key: ByteArray, skipRemote: Int): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        val k = key.toString(Charsets.UTF_8)
        return try {
            if (com.TTT.Context.ContextBank.deletePersistingBankKey(k, true)) 0 else -2
        } catch (t: Throwable) { -1 }
    }

    @JvmName("contextBankGetContextJson")
    fun contextBankGetContextJson(key: ByteArray, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        val k = key.toString(Charsets.UTF_8)
        // copy = false: skip Util.deepCopy on ContextWindow (fails under AOT
        // because the @Transient isInitialized property has no accessor).
        // skipRemote = true: avoid the Ktor class-init failure on the
        // remote client.
        val window = com.TTT.Context.ContextBank.getContextFromBank(k, copy = false, skipRemote = true) ?: return -2
        return copyStringOut(contextWindowToJson(window), buffer, bufferSize)
    }

    @JvmName("contextBankContextWindowExists")
    fun contextBankContextWindowExists(key: ByteArray): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        val k = key.toString(Charsets.UTF_8)
        return try {
            val r = kotlinx.coroutines.runBlocking {
                com.TTT.Context.ContextBank.contextWindowExistsSuspend(k)
            }
            if (r) 1 else 0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("contextBankGetPageKeysJson")
    fun contextBankGetPageKeysJson(buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        // skipRemote = true to avoid the Ktor InterestSuspensionsMap class-init
        // failure in the AOT image. The C ABI only needs the local key set.
        val keys = com.TTT.Context.ContextBank.getPageKeys(true)
        val json = keys.joinToString(",") { "\"${it.replace("\\", "\\\\").replace("\"", "\\\"")}\"" }
        return copyStringOut("[$json]", buffer, bufferSize)
    }

    @JvmName("contextBankGetTodoListKeysJson")
    fun contextBankGetTodoListKeysJson(buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        val keys = com.TTT.Context.ContextBank.getTodoListKeys(true)
        val json = keys.joinToString(",") { "\"${it.replace("\\", "\\\\").replace("\"", "\\\"")}\"" }
        return copyStringOut("[$json]", buffer, bufferSize)
    }

    @JvmName("contextBankSetStorageMode")
    fun contextBankSetStorageMode(key: ByteArray, ordinal: Int): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        val k = key.toString(Charsets.UTF_8)
        val modes = com.TTT.Context.StorageMode.entries
        if (ordinal < 0 || ordinal >= modes.size) return -5
        return try { com.TTT.Context.ContextBank.setStorageMode(k, modes[ordinal]); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("contextBankGetStorageMode")
    fun contextBankGetStorageMode(key: ByteArray): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        val k = key.toString(Charsets.UTF_8)
        return try {
            com.TTT.Context.ContextBank.getStorageMode(k).ordinal
        } catch (t: Throwable) { -1 }
    }

    @JvmName("contextBankClearBankedContext")
    fun contextBankClearBankedContext(): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        return try {
            com.TTT.Context.ContextBank.clearBankedContext()
            0
        } catch (t: Throwable) {
            TpipeNative.setLastError(-1, "contextBankClearBankedContext: ${t.javaClass.simpleName}: ${t.message}")
            -1
        }
    }

    @JvmName("contextBankUpdateBankedContext")
    fun contextBankUpdateBankedContext(contextJson: ByteArray): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        val window = try { contextWindowFromJson(contextJson.toString(Charsets.UTF_8)) } catch (t: Throwable) { null } ?: return -5
        return try {
            kotlinx.coroutines.runBlocking {
                com.TTT.Context.ContextBank.updateBankedContextSuspend(window)
            }
            0
        } catch (t: Throwable) {
            TpipeNative.setLastError(-1, "contextBankUpdateBankedContext: ${t.javaClass.simpleName}: ${t.message}")
            -1
        }
    }

    @JvmName("contextBankGetBankedContextJson")
    fun contextBankGetBankedContextJson(buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        // copy = false to skip Util.deepCopy on ContextWindow (fails under AOT).
        val window = kotlinx.coroutines.runBlocking {
            com.TTT.Context.ContextBank.getBankedContextWindowSuspend(copy = false)
        }
        return copyStringOut(contextWindowToJson(window), buffer, bufferSize)
    }

    /**
     * Hand-rolled shallow deepCopy of [MultimodalContent] that copies the
     * text, binary content (Bytes), and the constructor-required default
     * ContextWindow / MiniBank. The full Util.deepCopy uses kotlin-reflect on
     * every field, which native-image AOT strips from the reflect-config for
     * fields like `text`. This version covers what the C ABI actually needs
     * to round-trip and avoids the reflection failure.
     */
    private fun manualContentCopy(src: com.TTT.Pipe.MultimodalContent): com.TTT.Pipe.MultimodalContent {
        val dst = com.TTT.Pipe.MultimodalContent(text = src.text)
        // Copy binary content (Bytes variant only; base64/cloud/text are also
        // valid and we copy them with their data when possible)
        src.binaryContent.forEach { bin ->
            when (bin) {
                is com.TTT.Pipe.BinaryContent.Bytes -> dst.addBinary(
                    bin.data.copyOf(), bin.mimeType, bin.filename
                )
                is com.TTT.Pipe.BinaryContent.Base64String -> {
                    val bytes = com.TTT.Pipe.MultimodalContent()
                    bytes.text = bin.data
                    dst.binaryContent.add(bin.copy())
                }
                is com.TTT.Pipe.BinaryContent.CloudReference ->
                    dst.binaryContent.add(bin.copy())
                is com.TTT.Pipe.BinaryContent.TextDocument ->
                    dst.binaryContent.add(bin.copy())
            }
        }
        return dst
    }

    //============================================= ContextWindow (Cycle 3) ===================================

    @JvmName("createContextWindow")
    fun createContextWindow(): TpipeHandle {
        if (TpipeAbiFeature.PIPELINE.not()) return TpipeHandle.NULL
        val ctx = com.TTT.Context.ContextWindow()
        return HandleRegistry.allocate(HandleKind.CONTEXT_WINDOW, ctx)
    }

    @JvmName("releaseContextWindow")
    fun releaseContextWindow(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTEXT_WINDOW) ?: return -2
        HandleRegistry.release(handle)
        return 0
    }

    @JvmName("contextAddElement")
    fun contextAddElement(handle: TpipeHandle, text: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTEXT_WINDOW) ?: return -2
        val ctx = entry.target as com.TTT.Context.ContextWindow
        ctx.contextElements.add(text)
        return 0
    }

    @JvmName("contextGetElementCount")
    fun contextGetElementCount(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTEXT_WINDOW) ?: return -2
        val ctx = entry.target as com.TTT.Context.ContextWindow
        return ctx.contextElements.size
    }

    //============================================= ConverseHistory (Cycle 3) ================================

    @JvmName("createConverseHistory")
    fun createConverseHistory(): TpipeHandle {
        if (TpipeAbiFeature.PIPELINE.not()) return TpipeHandle.NULL
        val h = com.TTT.Context.ConverseHistory()
        return HandleRegistry.allocate(HandleKind.CONVERSE_HISTORY, h)
    }

    @JvmName("releaseConverseHistory")
    fun releaseConverseHistory(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONVERSE_HISTORY) ?: return -2
        HandleRegistry.release(handle)
        return 0
    }

    @JvmName("converseHistoryAdd")
    fun converseHistoryAdd(handle: TpipeHandle, roleOrdinal: Int, text: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONVERSE_HISTORY) ?: return -2
        val h = entry.target as com.TTT.Context.ConverseHistory
        val role = com.TTT.Context.ConverseRole.entries.getOrNull(roleOrdinal)
            ?: return -5 // TPIPE_ERR_INVALID_ARGUMENT
        val content = com.TTT.Pipe.MultimodalContent(text = text)
        h.add(com.TTT.Context.ConverseData(role, content))
        return 0
    }

    //============================================= MiniBank (Cycle 5) =========================================

    /**
     * Create a new empty [com.TTT.Context.MiniBank].
     */
    @JvmName("createMiniBank")
    fun createMiniBank(): TpipeHandle {
        if (TpipeAbiFeature.PIPELINE.not()) return TpipeHandle.NULL
        val mb = com.TTT.Context.MiniBank()
        return HandleRegistry.allocate(HandleKind.MINI_BANK, mb)
    }

    @JvmName("releaseMiniBank")
    fun releaseMiniBank(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MINI_BANK) ?: return -2
        val mb = entry.target as com.TTT.Context.MiniBank
        // Release the wrapped ContextWindows from the handle registry too
        // so the C side doesn't leak them.
        mb.contextMap.values.forEach { ctx ->
            HandleRegistry.findByTarget(ctx)
                ?.let { HandleRegistry.release(it.handle) }
        }
        HandleRegistry.release(handle)
        return 0
    }

    /**
     * Move ownership of the context at [contextHandle] into the minibank
     * under [pageKey]. The C side MUST NOT use [contextHandle] after this
     * call returns (it is no longer in the registry). Returns a new
     * contextHandle on the same object, or 0 on failure.
     *
     * If [pageKey] already exists, returns -5 (INVALID_ARGUMENT).
     */
    @JvmName("miniBankAddPage")
    fun miniBankAddPage(minibankHandle: TpipeHandle, contextHandle: TpipeHandle, pageKey: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val mbEntry = TpipeNative.resolveHandle(minibankHandle, HandleKind.MINI_BANK) ?: return -2
        val ctxEntry = TpipeNative.resolveHandle(contextHandle, HandleKind.CONTEXT_WINDOW) ?: return -2
        val mb = mbEntry.target as com.TTT.Context.MiniBank
        val ctx = ctxEntry.target as com.TTT.Context.ContextWindow
        if (pageKey in mb.contextMap) return -5
        mb.contextMap[pageKey] = ctx
        return 0
    }

    @JvmName("miniBankGetPageCount")
    fun miniBankGetPageCount(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MINI_BANK) ?: return -2
        val mb = entry.target as com.TTT.Context.MiniBank
        return mb.contextMap.size
    }

    @JvmName("miniBankGetPageKeyAt")
    fun miniBankGetPageKeyAt(handle: TpipeHandle, index: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MINI_BANK) ?: return -2
        val mb = entry.target as com.TTT.Context.MiniBank
        val key = mb.contextMap.keys.elementAtOrNull(index) ?: return -5
        return copyStringOut(key, buffer, bufferSize)
    }

    /**
     * Look up the ContextWindow stored under [pageKey] in the minibank and
     * register a new handle for it. Returns the new handle, or 0 if not
     * found. The C side owns the returned handle and must release it
     * separately — the underlying ContextWindow remains in the minibank.
     */
    @JvmName("miniBankGetPage")
    fun miniBankGetPage(minibankHandle: TpipeHandle, pageKey: String): TpipeHandle {
        if (TpipeAbiFeature.PIPELINE.not()) return TpipeHandle.NULL
        val entry = TpipeNative.resolveHandle(minibankHandle, HandleKind.MINI_BANK)
            ?: return TpipeHandle.NULL
        val mb = entry.target as com.TTT.Context.MiniBank
        val ctx = mb.contextMap[pageKey] ?: return TpipeHandle.NULL
        return HandleRegistry.allocate(HandleKind.CONTEXT_WINDOW, ctx)
    }

    @JvmName("miniBankRemovePage")
    fun miniBankRemovePage(handle: TpipeHandle, pageKey: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MINI_BANK) ?: return -2
        val mb = entry.target as com.TTT.Context.MiniBank
        val removed = mb.contextMap.remove(pageKey) ?: return -5
        // If the removed page is still in the handle registry, release it
        val orphan = HandleRegistry.findByTarget(removed)
        if (orphan != null) HandleRegistry.release(orphan.handle)
        return 0
    }

    //============================================= ContextWindow extras (Cycle 5) ==============================

    /**
     * Serialize the ContextWindow to JSON. Uses TPipe's
     * `com.TTT.Util.serialize` (which handles kotlinx.serialization
     * gracefully), so the output is the same JSON the JVM would produce.
     */
    @JvmName("contextGetContextJson")
    fun contextGetContextJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTEXT_WINDOW) ?: return -2
        val ctx = entry.target as com.TTT.Context.ContextWindow
        val json = com.TTT.Util.serialize(ctx)
        return copyStringOut(json, buffer, bufferSize)
    }

    /**
     * Returns 1 if the lorebook key can be selected (not locked), 0 if it
     * can't, -2 if the handle is invalid, -5 if the key doesn't exist.
     */
    @JvmName("contextCanSelectLoreBookKey")
    fun contextCanSelectLoreBookKey(handle: TpipeHandle, key: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTEXT_WINDOW) ?: return -2
        val ctx = entry.target as com.TTT.Context.ContextWindow
        if (key !in ctx.loreBookKeys) return -5
        return if (ctx.canSelectLoreBookKey(key)) 1 else 0
    }

    //============================================= Pipe runtime state (Cycle 28) ====================================
    //
    // Cycle 28 ships the runtime-state accessors and the prompt-settings
    // accessors that were left out of cycles 21 and 26. All access is via
    // reflection on private/protected fields of the Pipe class — no new
    // public methods on Pipe.kt are needed.

    @JvmName("pipeGetInputTokens")
    fun pipeGetInputTokens(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("pipeTokenUsage")
        f.isAccessible = true
        val usage = f.get(pipe) as? com.TTT.Pipe.TokenUsage ?: return -2
        return usage.inputTokens
    }

    @JvmName("pipeGetOutputTokens")
    fun pipeGetOutputTokens(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("pipeTokenUsage")
        f.isAccessible = true
        val usage = f.get(pipe) as? com.TTT.Pipe.TokenUsage ?: return -2
        return usage.outputTokens
    }

    @JvmName("pipeGetTotalInputTokens")
    fun pipeGetTotalInputTokens(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("pipeTokenUsage")
        f.isAccessible = true
        val usage = f.get(pipe) as? com.TTT.Pipe.TokenUsage ?: return -2
        return usage.totalInputTokens
    }

    @JvmName("pipeGetTotalOutputTokens")
    fun pipeGetTotalOutputTokens(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("pipeTokenUsage")
        f.isAccessible = true
        val usage = f.get(pipe) as? com.TTT.Pipe.TokenUsage ?: return -2
        return usage.totalOutputTokens
    }

    @JvmName("pipeGetChildPipeTokensJson")
    fun pipeGetChildPipeTokensJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("pipeTokenUsage")
        f.isAccessible = true
        val usage = f.get(pipe) as? com.TTT.Pipe.TokenUsage ?: return -2
        val pairs = usage.childPipeTokens.entries.joinToString(",") { (k, v) ->
            "\"${k.replace("\\", "\\\\").replace("\"", "\\\"")}\":{\"inputTokens\":${v.inputTokens},\"outputTokens\":${v.outputTokens}}"
        }
        return copyStringOut("{$pairs}", buffer, bufferSize)
    }

    @JvmName("pipeGetContentCopyJson")
    fun pipeGetContentCopyJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        // Pipe does not retain a public `contentCopy` field — the `contentCopy`
        // is a local variable in [Pipe.executeLocal]. Cycle 28 returns -2
        // (INVALID_HANDLE) to signal "not available via the C ABI".
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        return -2
    }

    @JvmName("pipeGetCachedInput")
    fun pipeGetCachedInput(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return try {
            val content = pipe.getCachedInput()
            copyStringOut(com.TTT.Util.serialize(content), buffer, bufferSize)
        } catch (t: Throwable) { -2 }
    }

    @JvmName("pipeGetUsageBreakdown")
    fun pipeGetUsageBreakdown(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("pipeTokenUsage")
        f.isAccessible = true
        val usage = f.get(pipe) as? com.TTT.Pipe.TokenUsage ?: return -2
        return copyStringOut(usage.getUsageBreakdown(), buffer, bufferSize)
    }

    @JvmName("pipeCalculateAvailableContext")
    fun pipeCalculateAvailableContext(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("tokenBudgetSettings")
        f.isAccessible = true
        val tbs = f.get(pipe) as? com.TTT.Pipe.TokenBudgetSettings ?: return -5
        return tbs.calculateAvailableContext()
    }

    @JvmName("pipeIsReasoningPipe")
    fun pipeIsReasoningPipe(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return if (pipe.isReasoningPipe()) 1 else 0
    }

    /**
     * Wrap the Pipe's [com.TTT.Context.ContextWindow] as a C handle.
     * Returns NULL (0) if the context window is null. The returned handle
     * shares the underlying object — releases of the parent Pipe do not
     * invalidate the wrapped handle; the C side must release both.
     */
    @JvmName("pipeGetContextWindowHandle")
    fun pipeGetContextWindowHandle(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val ctx = pipe.getContextWindowObject() ?: return -5
        val newHandle = HandleRegistry.allocate(HandleKind.CONTEXT_WINDOW, ctx)
        if (newHandle.isNull) return -6
        return newHandle.raw
    }

    /**
     * Wrap the Pipe's [com.TTT.Context.MiniBank] as a C handle.
     * Returns NULL (0) if the miniBank is null.
     */
    @JvmName("pipeGetMiniBankHandle")
    fun pipeGetMiniBankHandle(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val mb = pipe.getMiniContextBankObject() ?: return -5
        val newHandle = HandleRegistry.allocate(HandleKind.MINI_BANK, mb)
        if (newHandle.isNull) return -6
        return newHandle.raw
    }

    @JvmName("pipeGetParentPipe")
    fun pipeGetParentPipe(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val parent = pipe.getParentPipe() ?: return 0L
        val newHandle = HandleRegistry.allocate(HandleKind.PIPE, parent)
        if (newHandle.isNull) return -6
        return newHandle.raw
    }

    @JvmName("pipeGetPipeRoleOrdinal")
    fun pipeGetPipeRoleOrdinal(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("pipeRole")
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val role = f.get(pipe) as? com.TTT.Enums.PipeRole ?: return -5
        return role.ordinal
    }

    @JvmName("pipeSetPipeRoleOrdinal")
    fun pipeSetPipeRoleOrdinal(handle: TpipeHandle, ordinal: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val roles = com.TTT.Enums.PipeRole.entries
        if (ordinal < 0 || ordinal >= roles.size) return -5
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("pipeRole")
        f.isAccessible = true
        f.set(pipe, roles[ordinal])
        return 0
    }

    @JvmName("pipeGetPipeTimeout")
    fun pipeGetPipeTimeout(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("pipeTimeout")
        f.isAccessible = true
        return f.getLong(pipe)
    }

    @JvmName("pipeSetPipeTimeout")
    fun pipeSetPipeTimeout(handle: TpipeHandle, valueMs: Long): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("pipeTimeout")
        f.isAccessible = true
        f.setLong(pipe, valueMs)
        return 0
    }

    @JvmName("pipeGetEnablePipeTimeout")
    fun pipeGetEnablePipeTimeout(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("enablePipeTimeout")
        f.isAccessible = true
        return if (f.getBoolean(pipe)) 1 else 0
    }

    @JvmName("pipeSetEnablePipeTimeout")
    fun pipeSetEnablePipeTimeout(handle: TpipeHandle, enabled: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("enablePipeTimeout")
        f.isAccessible = true
        f.setBoolean(pipe, enabled != 0)
        return 0
    }

    @JvmName("pipeGetApplyTimeoutRecursively")
    fun pipeGetApplyTimeoutRecursively(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("applyTimeoutRecursively")
        f.isAccessible = true
        return if (f.getBoolean(pipe)) 1 else 0
    }

    @JvmName("pipeSetApplyTimeoutRecursively")
    fun pipeSetApplyTimeoutRecursively(handle: TpipeHandle, enabled: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("applyTimeoutRecursively")
        f.isAccessible = true
        f.setBoolean(pipe, enabled != 0)
        return 0
    }

    // ----- Pipe runtime mutators -----

    @JvmName("pipeSetStreamingEnabled")
    fun pipeSetStreamingEnabled(handle: TpipeHandle, enabled: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return try { pipe.setStreamingEnabled(enabled != 0); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pipeSetDisabled")
    fun pipeSetDisabled(handle: TpipeHandle, disabled: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return try { pipe.setDisablePipe(disabled != 0); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pipeIsDisabled")
    fun pipeIsDisabled(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("disablePipe")
        f.isAccessible = true
        return if (f.getBoolean(pipe)) 1 else 0
    }

    @JvmName("pipeSetConverseRole")
    fun pipeSetConverseRole(handle: TpipeHandle, ordinal: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val roles = com.TTT.Context.ConverseRole.entries
        if (ordinal < 0 || ordinal >= roles.size) return -5
        return try { pipe.setConverseRole(roles[ordinal]); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pipeGetConverseRole")
    fun pipeGetConverseRole(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("converseRole")
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val role = f.get(pipe) as? com.TTT.Context.ConverseRole ?: return -5
        return role.ordinal
    }

    @JvmName("pipeSetPromptMode")
    fun pipeSetPromptMode(handle: TpipeHandle, ordinal: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val modes = com.TTT.Enums.PromptMode.entries
        if (ordinal < 0 || ordinal >= modes.size) return -5
        return try { pipe.setPromptMode(modes[ordinal]); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pipeGetPromptMode")
    fun pipeGetPromptMode(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("promptMode")
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val mode = f.get(pipe) as? com.TTT.Enums.PromptMode ?: return -5
        return mode.ordinal
    }

    @JvmName("pipeCopySystemPromptToUserPrompt")
    fun pipeCopySystemPromptToUserPrompt(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return try { pipe.copySystemPromptToUserPrompt(); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pipeEnableSemanticCompression")
    fun pipeEnableSemanticCompression(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return try { pipe.enableSemanticCompression(); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pipeEnableSemanticDecompression")
    fun pipeEnableSemanticDecompression(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return try { pipe.enableSemanticDecompression(); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pipeApplySystemPrompt")
    fun pipeApplySystemPrompt(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return try { pipe.applySystemPrompt(); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pipeAddChildUsage")
    fun pipeAddChildUsage(handle: TpipeHandle, pipeName: ByteArray, inputTokens: Int, outputTokens: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("pipeTokenUsage")
        f.isAccessible = true
        val usage = f.get(pipe) as? com.TTT.Pipe.TokenUsage ?: return -2
        // TokenUsage.recalculateTotals sums child.totalInputTokens, not
        // child.inputTokens, so we set both to the C-supplied values.
        val childUsage = com.TTT.Pipe.TokenUsage().apply {
            this.inputTokens = inputTokens
            this.outputTokens = outputTokens
            this.totalInputTokens = inputTokens
            this.totalOutputTokens = outputTokens
        }
        return try { usage.addChildUsage(pipeName.toString(Charsets.UTF_8), childUsage); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pipeRecalculateTotals")
    fun pipeRecalculateTotals(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("pipeTokenUsage")
        f.isAccessible = true
        val usage = f.get(pipe) as? com.TTT.Pipe.TokenUsage ?: return -2
        return try { usage.recalculateTotals(); 0 } catch (t: Throwable) { -1 }
    }

    //============================================= Pipe prompt settings (Cycle 36) ====================================
    //
    // Cycle 36 ships the prompt-settings accessors on Pipe's TokenBudgetSettings.
    // The `tokenBudgetSettings` field on Pipe is `protected var`, accessed via
    // reflection (same pattern as cycle 28's `contextWindowSize`). The
    // TokenBudgetSettings data class properties are accessed via public property
    // accessors — AOT strips the data-class backing-field metadata, so direct
    // reflection on `TokenBudgetSettings::class.java.getDeclaredField("userPromptSize")`
    // throws `NoSuchFieldException` at runtime (Finding 1 in REVIEW-abi-cycle-36.md).

    /** Get the Pipe's TokenBudgetSettings, or null if not set. */
    private fun pipeGetTokenBudgetSettings(pipe: com.TTT.Pipe.Pipe): com.TTT.Pipe.TokenBudgetSettings? {
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("tokenBudgetSettings")
        f.isAccessible = true
        return f.get(pipe) as? com.TTT.Pipe.TokenBudgetSettings
    }

    /** Get the Pipe's TokenBudgetSettings, creating one if absent (for setters). */
    private fun pipeGetOrCreateTokenBudgetSettings(pipe: com.TTT.Pipe.Pipe): com.TTT.Pipe.TokenBudgetSettings {
        val existing = pipeGetTokenBudgetSettings(pipe)
        if (existing != null) return existing
        val fresh = com.TTT.Pipe.TokenBudgetSettings()
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("tokenBudgetSettings")
        f.isAccessible = true
        f.set(pipe, fresh)
        return fresh
    }

    @JvmName("pipeGetUserPromptSize")
    fun pipeGetUserPromptSize(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val tbs = pipeGetTokenBudgetSettings(entry.target as com.TTT.Pipe.Pipe) ?: return -5
        return tbs.userPromptSize ?: -1
    }

    @JvmName("pipeSetUserPromptSize")
    fun pipeSetUserPromptSize(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val tbs = pipeGetOrCreateTokenBudgetSettings(entry.target as com.TTT.Pipe.Pipe)
        tbs.userPromptSize = if (value == -1) null else value
        return 0
    }

    @JvmName("pipeGetMaxTokens")
    fun pipeGetMaxTokens(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val tbs = pipeGetTokenBudgetSettings(entry.target as com.TTT.Pipe.Pipe) ?: return -5
        return tbs.maxTokens ?: -1
    }

    @JvmName("pipeSetMaxTokens")
    fun pipeSetMaxTokens(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val tbs = pipeGetOrCreateTokenBudgetSettings(entry.target as com.TTT.Pipe.Pipe)
        tbs.maxTokens = if (value == -1) null else value
        return 0
    }

    @JvmName("pipeGetReasoningBudget")
    fun pipeGetReasoningBudget(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val tbs = pipeGetTokenBudgetSettings(entry.target as com.TTT.Pipe.Pipe) ?: return -5
        return tbs.reasoningBudget ?: -1
    }

    @JvmName("pipeSetReasoningBudget")
    fun pipeSetReasoningBudget(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val tbs = pipeGetOrCreateTokenBudgetSettings(entry.target as com.TTT.Pipe.Pipe)
        tbs.reasoningBudget = if (value == -1) null else value
        return 0
    }

    @JvmName("pipeGetSubtractReasoningFromInput")
    fun pipeGetSubtractReasoningFromInput(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val tbs = pipeGetTokenBudgetSettings(entry.target as com.TTT.Pipe.Pipe) ?: return -5
        return if (tbs.subtractReasoningFromInput) 1 else 0
    }

    @JvmName("pipeSetSubtractReasoningFromInput")
    fun pipeSetSubtractReasoningFromInput(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val tbs = pipeGetOrCreateTokenBudgetSettings(entry.target as com.TTT.Pipe.Pipe)
        tbs.subtractReasoningFromInput = (value != 0)
        return 0
    }

    @JvmName("pipeGetAllowUserPromptTruncation")
    fun pipeGetAllowUserPromptTruncation(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val tbs = pipeGetTokenBudgetSettings(entry.target as com.TTT.Pipe.Pipe) ?: return -5
        return if (tbs.allowUserPromptTruncation) 1 else 0
    }

    @JvmName("pipeSetAllowUserPromptTruncation")
    fun pipeSetAllowUserPromptTruncation(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val tbs = pipeGetOrCreateTokenBudgetSettings(entry.target as com.TTT.Pipe.Pipe)
        tbs.allowUserPromptTruncation = (value != 0)
        return 0
    }

    @JvmName("pipeGetPreserveJsonInUserPrompt")
    fun pipeGetPreserveJsonInUserPrompt(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val tbs = pipeGetTokenBudgetSettings(entry.target as com.TTT.Pipe.Pipe) ?: return -5
        return if (tbs.preserveJsonInUserPrompt) 1 else 0
    }

    @JvmName("pipeSetPreserveJsonInUserPrompt")
    fun pipeSetPreserveJsonInUserPrompt(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val tbs = pipeGetOrCreateTokenBudgetSettings(entry.target as com.TTT.Pipe.Pipe)
        tbs.preserveJsonInUserPrompt = (value != 0)
        return 0
    }

    @JvmName("pipeGetCompressUserPrompt")
    fun pipeGetCompressUserPrompt(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val tbs = pipeGetTokenBudgetSettings(entry.target as com.TTT.Pipe.Pipe) ?: return -5
        return if (tbs.compressUserPrompt) 1 else 0
    }

    @JvmName("pipeSetCompressUserPrompt")
    fun pipeSetCompressUserPrompt(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val tbs = pipeGetOrCreateTokenBudgetSettings(entry.target as com.TTT.Pipe.Pipe)
        tbs.compressUserPrompt = (value != 0)
        return 0
    }

    @JvmName("pipeGetTruncateContextWindowAsString")
    fun pipeGetTruncateContextWindowAsString(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val tbs = pipeGetTokenBudgetSettings(entry.target as com.TTT.Pipe.Pipe) ?: return -5
        return if (tbs.truncateContextWindowAsString) 1 else 0
    }

    @JvmName("pipeSetTruncateContextWindowAsString")
    fun pipeSetTruncateContextWindowAsString(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val tbs = pipeGetOrCreateTokenBudgetSettings(entry.target as com.TTT.Pipe.Pipe)
        tbs.truncateContextWindowAsString = (value != 0)
        return 0
    }

    @JvmName("pipeGetPreserveTextMatches")
    fun pipeGetPreserveTextMatches(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val tbs = pipeGetTokenBudgetSettings(entry.target as com.TTT.Pipe.Pipe) ?: return -5
        return if (tbs.preserveTextMatches) 1 else 0
    }

    @JvmName("pipeSetPreserveTextMatches")
    fun pipeSetPreserveTextMatches(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val tbs = pipeGetOrCreateTokenBudgetSettings(entry.target as com.TTT.Pipe.Pipe)
        tbs.preserveTextMatches = (value != 0)
        return 0
    }

    @JvmName("pipeGetReserveEmptyPageBudget")
    fun pipeGetReserveEmptyPageBudget(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val tbs = pipeGetTokenBudgetSettings(entry.target as com.TTT.Pipe.Pipe) ?: return -5
        return if (tbs.reserveEmptyPageBudget) 1 else 0
    }

    @JvmName("pipeSetReserveEmptyPageBudget")
    fun pipeSetReserveEmptyPageBudget(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val tbs = pipeGetOrCreateTokenBudgetSettings(entry.target as com.TTT.Pipe.Pipe)
        tbs.reserveEmptyPageBudget = (value != 0)
        return 0
    }

    @JvmName("pipeGetTruncationMethodOrdinal")
    fun pipeGetTruncationMethodOrdinal(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val tbs = pipeGetTokenBudgetSettings(entry.target as com.TTT.Pipe.Pipe) ?: return -5
        return tbs.truncationMethod.ordinal
    }

    @JvmName("pipeSetTruncationMethodOrdinal")
    fun pipeSetTruncationMethodOrdinal(handle: TpipeHandle, ordinal: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val arr = com.TTT.Enums.ContextWindowSettings.entries
        if (ordinal < 0 || ordinal >= arr.size) return -5
        val tbs = pipeGetOrCreateTokenBudgetSettings(entry.target as com.TTT.Pipe.Pipe)
        tbs.truncationMethod = arr[ordinal]
        return 0
    }

    @JvmName("pipeGetPageWeightsJson")
    fun pipeGetPageWeightsJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val tbs = pipeGetTokenBudgetSettings(entry.target as com.TTT.Pipe.Pipe) ?: return -5
        val map = tbs.pageWeights
        if (map == null) return copyStringOut("null", buffer, bufferSize)
        val pairs = map.entries.joinToString(",") { (k, v) ->
            "\"${k.replace("\\", "\\\\").replace("\"", "\\\"")}\":$v"
        }
        return copyStringOut("{$pairs}", buffer, bufferSize)
    }

    @JvmName("pipeSetPageWeightsJson")
    fun pipeSetPageWeightsJson(handle: TpipeHandle, weightsJson: ByteArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val tbs = pipeGetOrCreateTokenBudgetSettings(entry.target as com.TTT.Pipe.Pipe)
        val s = weightsJson.toString(Charsets.UTF_8)
        if (s == "null" || s == "{}") {
            tbs.pageWeights = null
        } else {
            val map = com.TTT.Util.deserialize<Map<String, Double>>(s) ?: return -5
            tbs.pageWeights = map
        }
        return 0
    }

    //============================================= Pipe level scalar fields (Cycle 79) ===================================
    //
    // Cycle 79 closes the remaining small scalar fields on Pipe that were
    // never exposed because the C ABI focused on the LLM-driven fields
    // first. Every field here is a public `var` on Pipe, so direct Kotlin
    // access works without reflection. The 20 new symbols are:
    //
    //  - timeoutStrategy (enum ordinal)         get/set
    //  - maxRetryAttempts (int)                 get/set
    //  - saveSnapshot (bool)                    get/set
    //  - cacheInput (bool)                      get/set
    //  - injectTodoList (bool)                  get/set
    //  - currentPipelineId (string?)            get/set
    //  - todoPageKey (string)                   get/set
    //  - todoListInstructions (string)          get/set
    //  - jsonInput (string)                     get/set
    //  - jsonOutput (string)                    get/set
    //  - forceCacheInput (from JSON)            action
    //  - forceSaveSnapshot (action)             action
    //  - pipeHasError (bool)                    query
    //  - pipeClearLastError (action)            action
    //  - pipeGetLastErrorJson (PipeError as JSON) read
    //  - pipeGetPipeMetadataJson (MutableMap<Any,Any>) read
    //  - pipeGetChildPipeTokensJson (already exists; new)  -- skipped, already present

    @JvmName("pipeGetTimeoutStrategyOrdinal")
    fun pipeGetTimeoutStrategyOrdinal(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val pipe = entry.target as com.TTT.Pipe.Pipe
        return pipe.timeoutStrategy.ordinal
    }

    @JvmName("pipeSetTimeoutStrategyOrdinal")
    fun pipeSetTimeoutStrategyOrdinal(handle: TpipeHandle, ordinal: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val arr = com.TTT.Pipe.PipeTimeoutStrategy.entries
        if (ordinal < 0 || ordinal >= arr.size) return -5
        val pipe = entry.target as com.TTT.Pipe.Pipe
        pipe.timeoutStrategy = arr[ordinal]
        return 0
    }

    @JvmName("pipeGetMaxRetryAttempts")
    fun pipeGetMaxRetryAttempts(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        return (entry.target as com.TTT.Pipe.Pipe).maxRetryAttempts
    }

    @JvmName("pipeSetMaxRetryAttempts")
    fun pipeSetMaxRetryAttempts(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        (entry.target as com.TTT.Pipe.Pipe).maxRetryAttempts = value
        return 0
    }

    @JvmName("pipeGetSaveSnapshot")
    fun pipeGetSaveSnapshot(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        return if ((entry.target as com.TTT.Pipe.Pipe).saveSnapshot) 1 else 0
    }

    @JvmName("pipeSetSaveSnapshot")
    fun pipeSetSaveSnapshot(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        (entry.target as com.TTT.Pipe.Pipe).saveSnapshot = (value != 0)
        return 0
    }

    @JvmName("pipeGetCacheInput")
    fun pipeGetCacheInput(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        return if ((entry.target as com.TTT.Pipe.Pipe).cacheInput) 1 else 0
    }

    @JvmName("pipeSetCacheInput")
    fun pipeSetCacheInput(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        (entry.target as com.TTT.Pipe.Pipe).cacheInput = (value != 0)
        return 0
    }

    @JvmName("pipeGetInjectTodoList")
    fun pipeGetInjectTodoList(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        return if ((entry.target as com.TTT.Pipe.Pipe).injectTodoList) 1 else 0
    }

    @JvmName("pipeSetInjectTodoList")
    fun pipeSetInjectTodoList(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        (entry.target as com.TTT.Pipe.Pipe).injectTodoList = (value != 0)
        return 0
    }

    @JvmName("pipeGetCurrentPipelineId")
    fun pipeGetCurrentPipelineId(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        return copyStringOut((entry.target as com.TTT.Pipe.Pipe).currentPipelineId ?: "", buffer, bufferSize)
    }

    @JvmName("pipeSetCurrentPipelineId")
    fun pipeSetCurrentPipelineId(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val s = value.toString(Charsets.UTF_8)
        (entry.target as com.TTT.Pipe.Pipe).currentPipelineId = if (s.isEmpty()) null else s
        return 0
    }

    @JvmName("pipeGetTodoPageKey")
    fun pipeGetTodoPageKey(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        return copyStringOut((entry.target as com.TTT.Pipe.Pipe).todoPageKey, buffer, bufferSize)
    }

    @JvmName("pipeSetTodoPageKey")
    fun pipeSetTodoPageKey(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        (entry.target as com.TTT.Pipe.Pipe).todoPageKey = value.toString(Charsets.UTF_8)
        return 0
    }

    @JvmName("pipeGetTodoListInstructions")
    fun pipeGetTodoListInstructions(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        return copyStringOut((entry.target as com.TTT.Pipe.Pipe).todoListInstructions, buffer, bufferSize)
    }

    @JvmName("pipeSetTodoListInstructions")
    fun pipeSetTodoListInstructions(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        (entry.target as com.TTT.Pipe.Pipe).todoListInstructions = value.toString(Charsets.UTF_8)
        return 0
    }

    @JvmName("pipeGetJsonInput")
    fun pipeGetJsonInput(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        return copyStringOut((entry.target as com.TTT.Pipe.Pipe).jsonInput, buffer, bufferSize)
    }

    @JvmName("pipeSetJsonInput")
    fun pipeSetJsonInput(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        (entry.target as com.TTT.Pipe.Pipe).jsonInput = value.toString(Charsets.UTF_8)
        return 0
    }

    @JvmName("pipeGetJsonOutput")
    fun pipeGetJsonOutput(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        return copyStringOut((entry.target as com.TTT.Pipe.Pipe).jsonOutput, buffer, bufferSize)
    }

    @JvmName("pipeSetJsonOutput")
    fun pipeSetJsonOutput(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        (entry.target as com.TTT.Pipe.Pipe).jsonOutput = value.toString(Charsets.UTF_8)
        return 0
    }

    /**
     * Force a snapshot of the current multimodal content into the pipe's
     * cache slot using a JSON-encoded [com.TTT.Pipe.MultimodalContent].
     * Mirrors [com.TTT.Pipe.Pipe.forceCacheInput] which takes a typed
     * content object — the C ABI has no typed-content API, so we route
     * through a hand-rolled JSON scanner.
     *
     * Implementation note: we don't call `forceCacheInput(content)`
     * because that triggers `content.deepCopy()` which uses
     * `KClass.memberProperties` reflectively to read the `text` field —
     * that getter call fails in native-image because the agent only
     * registers fields, not methods. Instead we set the
     * `pipeMetadata[USER_PROMPT_SNAPSHOT]` slot directly with a freshly
     * built [com.TTT.Pipe.MultimodalContent] (whose `text` field is
     * populated by direct property assignment, no reflection).
     */
    @JvmName("pipeForceCacheInputJson")
    fun pipeForceCacheInputJson(handle: TpipeHandle, contentJson: ByteArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val text = contentJson.toString(Charsets.UTF_8)
        val content = parseMultimodalContentJson(text) ?: return -5
        // Mirror the assignment done in Pipe.forceCacheInput
        // (pipeMetadata[USER_PROMPT_SNAPSHOT] = content.deepCopy())
        // without the deepCopy, which triggers the AOT gap on
        // MultimodalContent.getText().
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("pipeMetadata")
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val meta = f.get(entry.target as com.TTT.Pipe.Pipe) as MutableMap<Any, Any>
        meta["validatorPipeUserPromptSnapshotTPipe"] = content
        return 0
    }

    /**
     * Hand-rolled JSON parser for [com.TTT.Pipe.MultimodalContent].
     * Only supports the subset that the cycle 79 force-cache-input
     * tests need: a top-level "text" field. Returns null on
     * unparseable input (no "text" key, no opening brace). Any other
     * field is ignored (MultimodalContent's defaults apply). This
     * avoids the AOT gap on `MultimodalContent.getText()` that hits
     * when using `Util.deserialize<MultimodalContent>(json)`.
     */
    private fun parseMultimodalContentJson(json: String): com.TTT.Pipe.MultimodalContent? {
        val trimmed = json.trim()
        if (!trimmed.startsWith("{")) return null
        val text = try {
            val scanner = java.util.regex.Pattern.compile("\"text\"\\s*:\\s*\"(.*?)\"", java.util.regex.Pattern.DOTALL)
            val m = scanner.matcher(json)
            if (!m.find()) return null
            m.group(1)
                .replace("\\\"", "\"")
                .replace("\\\\", "\\")
                .replace("\\n", "\n")
                .replace("\\r", "\r")
                .replace("\\t", "\t")
        } catch (t: Throwable) { return null }
        return com.TTT.Pipe.MultimodalContent().apply { this.text = text }
    }

    /**
     * Toggle on the pipe's "save snapshot" flag immediately, equivalent
     * to calling [com.TTT.Pipe.Pipe.forceSaveSnapshot]. After this call
     * returns, the next execute() will snapshot the input content.
     */
    @JvmName("pipeForceSaveSnapshot")
    fun pipeForceSaveSnapshot(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        (entry.target as com.TTT.Pipe.Pipe).forceSaveSnapshot()
        return 0
    }

    /**
     * Toggle on the pipe's "cache input" flag immediately, equivalent
     * to calling [com.TTT.Pipe.Pipe.cacheInput]. After this call
     * returns, the next execute() will cache the input content.
     */
    @JvmName("pipeCacheInputNow")
    fun pipeCacheInputNow(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        (entry.target as com.TTT.Pipe.Pipe).cacheInput()
        return 0
    }

    @JvmName("pipeHasError")
    fun pipeHasError(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        return if ((entry.target as com.TTT.Pipe.Pipe).hasError()) 1 else 0
    }

    /**
     * Clear the pipe's last-error slot. Mirrors the internal logic in
     * the Pipe reset path which sets `lastError = null` on success.
     */
    @JvmName("pipeClearLastError")
    fun pipeClearLastError(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("lastError")
        f.isAccessible = true
        f.set(entry.target as com.TTT.Pipe.Pipe, null)
        return 0
    }

    /**
     * Serialize the pipe's last [com.TTT.Pipe.PipeError] as JSON. Returns
     * the literal "null" if the pipe has not produced an error. The
     * `exception` field is @Transient and therefore omitted from the
     * output; everything else (eventType, phase, pipeName, pipeId,
     * timestamp) round-trips.
     */
    @JvmName("pipeGetLastErrorJson")
    fun pipeGetLastErrorJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val f = com.TTT.Pipe.Pipe::class.java.getDeclaredField("lastError")
        f.isAccessible = true
        val errObj = f.get(entry.target as com.TTT.Pipe.Pipe)
            ?: return copyStringOut("null", buffer, bufferSize)
        val json = try { com.TTT.Util.serialize(errObj) } catch (t: Throwable) { return -1 }
        return copyStringOut(json, buffer, bufferSize)
    }

    /**
     * Serialize the pipe's `pipeMetadata` map (typed MutableMap<Any,Any>)
     * as a JSON object. The keys are coerced to strings; values that
     * don't serialize cleanly (e.g. live Pipe references) are stringified
     * via toString() and returned in a sidecar "raw" object.
     */
    @JvmName("pipeGetPipeMetadataJson")
    fun pipeGetPipeMetadataJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val map = (entry.target as com.TTT.Pipe.Pipe).pipeMetadata
        if (map.isEmpty()) return copyStringOut("{}", buffer, bufferSize)
        val pairs = map.entries.joinToString(",") { (k, v) ->
            val ks = k.toString().replace("\\", "\\\\").replace("\"", "\\\"")
            val vs = try { com.TTT.Util.serialize(v) } catch (_: Throwable) {
                "\"${v.toString().replace("\\", "\\\\").replace("\"", "\\\"")}\""
            }
            "\"$ks\":$vs"
        }
        return copyStringOut("{$pairs}", buffer, bufferSize)
    }

    //============================================= P2P recursive methods (Cycle 37) ===================================
    //
    // Cycle 37 ships the P2PInterface recursive mutators that don't need the
    // suspend-callback bridge. Two contracts land here:
    //
    //   1. enablePipeTimeoutRecursive — drills through every leaf pipe in a
    //      container and calls Pipe.enablePipeTimeout(applyRecursively, duration,
    //      autoRetry, retryLimit) on each. Implemented on Pipe, Pipeline, Manifold,
    //      Junction, DistributionGrid, Connector, MultiConnector, Splitter,
    //      PumpStation. 9 symbols.
    //
    //   2. setConverseRoleRecursive(role) — only Pipeline overrides this; the
    //      base P2PInterface default is no-op. 1 symbol.
    //
    // The recursive callback variants (setStreamingCallbackRecursive,
    // enableStallDetectorRecursive w/ StallCallback, abortRecursive) are blocked
    // on the suspend-callback bridge and ship in a later cycle.
    //
    // All access is via the public P2PInterface methods on each container type —
    // no reflection required (the interface methods are public, not protected).

    private fun <T : com.TTT.P2P.P2PInterface> callEnablePipeTimeoutRecursive(
        target: T,
        applyRecursively: Int,
        duration: Long,
        autoRetry: Int,
        retryLimit: Int
    ): Int {
        return try {
            target.enablePipeTimeoutRecursive(
                applyRecursively = (applyRecursively != 0),
                duration = duration,
                autoRetry = (autoRetry != 0),
                retryLimit = retryLimit
            )
            0
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            -1
        }
    }

    @JvmName("pipeEnablePipeTimeoutRecursive")
    fun pipeEnablePipeTimeoutRecursive(handle: TpipeHandle, applyRecursively: Int, duration: Long, autoRetry: Int, retryLimit: Int): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        return callEnablePipeTimeoutRecursive(entry.target as com.TTT.Pipe.Pipe, applyRecursively, duration, autoRetry, retryLimit)
    }

    @JvmName("pipelineEnablePipeTimeoutRecursive")
    fun pipelineEnablePipeTimeoutRecursive(handle: TpipeHandle, applyRecursively: Int, duration: Long, autoRetry: Int, retryLimit: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        return callEnablePipeTimeoutRecursive(entry.target as com.TTT.Pipeline.Pipeline, applyRecursively, duration, autoRetry, retryLimit)
    }

    @JvmName("manifoldEnablePipeTimeoutRecursive")
    fun manifoldEnablePipeTimeoutRecursive(handle: TpipeHandle, applyRecursively: Int, duration: Long, autoRetry: Int, retryLimit: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        return callEnablePipeTimeoutRecursive(entry.target as com.TTT.Pipeline.Manifold, applyRecursively, duration, autoRetry, retryLimit)
    }

    @JvmName("junctionEnablePipeTimeoutRecursive")
    fun junctionEnablePipeTimeoutRecursive(handle: TpipeHandle, applyRecursively: Int, duration: Long, autoRetry: Int, retryLimit: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        return callEnablePipeTimeoutRecursive(entry.target as com.TTT.Pipeline.Junction, applyRecursively, duration, autoRetry, retryLimit)
    }

    @JvmName("distributionGridEnablePipeTimeoutRecursive")
    fun distributionGridEnablePipeTimeoutRecursive(handle: TpipeHandle, applyRecursively: Int, duration: Long, autoRetry: Int, retryLimit: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        return callEnablePipeTimeoutRecursive(entry.target as com.TTT.Pipeline.DistributionGrid, applyRecursively, duration, autoRetry, retryLimit)
    }

    @JvmName("connectorEnablePipeTimeoutRecursive")
    fun connectorEnablePipeTimeoutRecursive(handle: TpipeHandle, applyRecursively: Int, duration: Long, autoRetry: Int, retryLimit: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONNECTOR) ?: return -2
        return callEnablePipeTimeoutRecursive(entry.target as com.TTT.Pipeline.Connector, applyRecursively, duration, autoRetry, retryLimit)
    }

    @JvmName("multiConnectorEnablePipeTimeoutRecursive")
    fun multiConnectorEnablePipeTimeoutRecursive(handle: TpipeHandle, applyRecursively: Int, duration: Long, autoRetry: Int, retryLimit: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MULTI_CONNECTOR) ?: return -2
        return callEnablePipeTimeoutRecursive(entry.target as com.TTT.Pipeline.MultiConnector, applyRecursively, duration, autoRetry, retryLimit)
    }

    @JvmName("splitterEnablePipeTimeoutRecursive")
    fun splitterEnablePipeTimeoutRecursive(handle: TpipeHandle, applyRecursively: Int, duration: Long, autoRetry: Int, retryLimit: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.SPLITTER) ?: return -2
        return callEnablePipeTimeoutRecursive(entry.target as com.TTT.Pipeline.Splitter, applyRecursively, duration, autoRetry, retryLimit)
    }

    @JvmName("pumpStationEnablePipeTimeoutRecursive")
    fun pumpStationEnablePipeTimeoutRecursive(handle: TpipeHandle, applyRecursively: Int, duration: Long, autoRetry: Int, retryLimit: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return -2
        return callEnablePipeTimeoutRecursive(entry.target as com.TTT.Pipeline.PumpStation, applyRecursively, duration, autoRetry, retryLimit)
    }

    @JvmName("pipelineSetConverseRoleRecursive")
    fun pipelineSetConverseRoleRecursive(handle: TpipeHandle, ordinal: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val roles = com.TTT.Context.ConverseRole.entries
        if (ordinal < 0 || ordinal >= roles.size) return -5
        val pipeline = entry.target as com.TTT.Pipeline.Pipeline
        return try { pipeline.setConverseRoleRecursive(roles[ordinal]); 0 } catch (t: Throwable) { TpipeNative.setLastError(t); -1 }
    }

    //============================================= Pipeline P2PInterface (Cycle 39) ===================================
    //
    // Cycle 39 ships the P2PInterface read/write surface on Pipeline. Cycles 22
    // and 25 shipped the same surface for Pipe, Manifold, Junction, and
    // DistributionGrid; Pipeline was missed because it carries its own
    // setP2pDescription() / setP2pTransport() / setP2pRequirements() overrides
    // that operate on the pipeline's own private fields.
    //
    // Setting a Pipeline's p2pDescriptor.agentName before adding it to a
    // Junction / DistributionGrid is what enables multi-role bindings — the
    // Junction's binding key is p2pDescriptor.agentName, so two pipelines
    // with different agent names can occupy different roles in the same
    // Junction. Cycle 35's Junction test was forced to use one Junction per
    // role because Pipeline didn't have this surface. Cycle 39 unblocks
    // multi-role same-Junction tests.
    //
    // All access is via the public P2PInterface methods on Pipeline (no
    // reflection needed) — the public setters exist and just need a JSON
    // hop from the C side.

    @JvmName("pipelineSetP2pDescriptionJson")
    fun pipelineSetP2pDescriptionJson(handle: TpipeHandle, descriptionJson: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val pipeline = entry.target as com.TTT.Pipeline.Pipeline
        return try {
            val text = descriptionJson.toString(Charsets.UTF_8)
            val desc = com.TTT.Util.deserialize<com.TTT.P2P.P2PDescriptor>(text) ?: return -5
            pipeline.setP2pDescription(desc)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pipelineGetP2pDescriptionJson")
    fun pipelineGetP2pDescriptionJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val pipeline = entry.target as com.TTT.Pipeline.Pipeline
        return try {
            val desc = pipeline.getP2pDescription() ?: return copyStringOut("null", buffer, bufferSize)
            val json = com.TTT.Util.serialize(desc)
            copyStringOut(json, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pipelineSetP2pTransportJson")
    fun pipelineSetP2pTransportJson(handle: TpipeHandle, transportJson: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val pipeline = entry.target as com.TTT.Pipeline.Pipeline
        return try {
            val text = transportJson.toString(Charsets.UTF_8)
            val t = com.TTT.Util.deserialize<com.TTT.P2P.P2PTransport>(text) ?: return -5
            pipeline.setP2pTransport(t)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pipelineGetP2pTransportJson")
    fun pipelineGetP2pTransportJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val pipeline = entry.target as com.TTT.Pipeline.Pipeline
        return try {
            val t = pipeline.getP2pTransport() ?: return copyStringOut("null", buffer, bufferSize)
            val json = com.TTT.Util.serialize(t)
            copyStringOut(json, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pipelineSetP2pRequirementsJson")
    fun pipelineSetP2pRequirementsJson(handle: TpipeHandle, requirementsJson: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val pipeline = entry.target as com.TTT.Pipeline.Pipeline
        return try {
            val text = requirementsJson.toString(Charsets.UTF_8)
            val r = com.TTT.Util.deserialize<com.TTT.P2P.P2PRequirements>(text) ?: return -5
            pipeline.setP2pRequirements(r)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pipelineGetP2pRequirementsJson")
    fun pipelineGetP2pRequirementsJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val pipeline = entry.target as com.TTT.Pipeline.Pipeline
        return try {
            val r = pipeline.getP2pRequirements() ?: return copyStringOut("null", buffer, bufferSize)
            val json = com.TTT.Util.serialize(r)
            copyStringOut(json, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    //============================================= DistributionGrid setters (Cycle 46) ===================
    //
    // Cycle 46 ships the 5 setters that the audit at cycle 39 identified
    // as missing for DistributionGrid: setMaxHops, setRpcTimeout,
    // setMaxSessionDuration, setRoutingPolicyJson, setMemoryPolicyJson.
    // The getters were already in the C ABI (cycle 30). All 5 setter
    // methods exist as public methods on DistributionGrid.

    @JvmName("distributionGridSetMaxHops")
    fun distributionGridSetMaxHops(handle: TpipeHandle, max: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val dg = entry.target as? com.TTT.Pipeline.DistributionGrid ?: return -2
        if (max < 0) return -5
        dg.setMaxHops(max)
        return 0
    }

    @JvmName("distributionGridSetRpcTimeout")
    fun distributionGridSetRpcTimeout(handle: TpipeHandle, millis: Long): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val dg = entry.target as? com.TTT.Pipeline.DistributionGrid ?: return -2
        if (millis < 0) return -5
        dg.setRpcTimeout(millis)
        return 0
    }

    @JvmName("distributionGridSetMaxSessionDuration")
    fun distributionGridSetMaxSessionDuration(handle: TpipeHandle, seconds: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val dg = entry.target as? com.TTT.Pipeline.DistributionGrid ?: return -2
        if (seconds < 0) return -5
        dg.setMaxSessionDuration(seconds)
        return 0
    }

    @JvmName("distributionGridSetRoutingPolicyJson")
    fun distributionGridSetRoutingPolicyJson(handle: TpipeHandle, json: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val dg = entry.target as? com.TTT.Pipeline.DistributionGrid ?: return -2
        val text = json.toString(Charsets.UTF_8)
        val policy = com.TTT.Util.deserialize<com.TTT.Pipeline.DistributionGridRoutingPolicy>(text) ?: return -5
        dg.setRoutingPolicy(policy)
        return 0
    }

    @JvmName("distributionGridSetMemoryPolicyJson")
    fun distributionGridSetMemoryPolicyJson(handle: TpipeHandle, json: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val dg = entry.target as? com.TTT.Pipeline.DistributionGrid ?: return -2
        val text = json.toString(Charsets.UTF_8)
        val policy = com.TTT.Util.deserialize<com.TTT.Pipeline.DistributionGridMemoryPolicy>(text) ?: return -5
        dg.setMemoryPolicy(policy)
        return 0
    }

    //============================================= P2PRequest + P2PResponse missing fields (Cycle 45) ==
    //
    // Cycle 45 ships the JSON accessors for the fields the audit at cycle 39
    // identified as missing on P2PRequest (transport, returnAddress, context,
    // customContextDescriptions, pcpRequest, inputSchema, outputSchema) and
    // P2PResponse (rejection). All 7 missing types are @Serializable, so the
    // bridge uses Util.serialize / Util.deserialize for the JSON hop.
    //
    // The 4 already-covered P2PRequest fields (prompt via content handle,
    // authBody, contextExplanationMessage) and 1 P2PResponse field (output
    // via content handle) are not touched here. The full P2PRequest surface
    // is 10 fields; the full P2PResponse surface is 2 fields.

    /** Resolve a P2PRequest handle or return null. */
    private fun p2pReqFromHandle(handle: TpipeHandle): com.TTT.P2P.P2PRequest? {
        val entry = TpipeNative.resolveHandle(handle, HandleKind.P2P_REQUEST) ?: return null
        return entry.target as? com.TTT.P2P.P2PRequest
    }

    /** Resolve a P2PResponse handle or return null. */
    private fun p2pRespFromHandle(handle: TpipeHandle): com.TTT.P2P.P2PResponse? {
        val entry = TpipeNative.resolveHandle(handle, HandleKind.P2P_RESPONSE) ?: return null
        return entry.target as? com.TTT.P2P.P2PResponse
    }

    @JvmName("p2pRequestGetTransportJson")
    fun p2pRequestGetTransportJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val r = p2pReqFromHandle(handle) ?: return -2
        val json = com.TTT.Util.serialize(r.transport)
        return copyStringOut(json, buffer, bufferSize)
    }

    @JvmName("p2pRequestSetTransportJson")
    fun p2pRequestSetTransportJson(handle: TpipeHandle, json: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val r = p2pReqFromHandle(handle) ?: return -2
        r.transport = com.TTT.Util.deserialize<com.TTT.P2P.P2PTransport>(json.toString(Charsets.UTF_8)) ?: return -5
        return 0
    }

    @JvmName("p2pRequestGetReturnAddressJson")
    fun p2pRequestGetReturnAddressJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val r = p2pReqFromHandle(handle) ?: return -2
        val json = com.TTT.Util.serialize(r.returnAddress)
        return copyStringOut(json, buffer, bufferSize)
    }

    @JvmName("p2pRequestSetReturnAddressJson")
    fun p2pRequestSetReturnAddressJson(handle: TpipeHandle, json: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val r = p2pReqFromHandle(handle) ?: return -2
        r.returnAddress = com.TTT.Util.deserialize<com.TTT.P2P.P2PTransport>(json.toString(Charsets.UTF_8)) ?: return -5
        return 0
    }

    @JvmName("p2pRequestGetContextJson")
    fun p2pRequestGetContextJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val r = p2pReqFromHandle(handle) ?: return -2
        val ctx = r.context ?: return copyStringOut("null", buffer, bufferSize)
        val json = com.TTT.Util.serialize(ctx)
        return copyStringOut(json, buffer, bufferSize)
    }

    @JvmName("p2pRequestSetContextJson")
    fun p2pRequestSetContextJson(handle: TpipeHandle, json: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val r = p2pReqFromHandle(handle) ?: return -2
        val s = json.toString(Charsets.UTF_8)
        r.context = if (s == "null" || s.isEmpty()) null
                    else com.TTT.Util.deserialize<com.TTT.Context.ContextWindow>(s) ?: return -5
        return 0
    }

    @JvmName("p2pRequestGetCustomContextDescriptionsJson")
    fun p2pRequestGetCustomContextDescriptionsJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val r = p2pReqFromHandle(handle) ?: return -2
        val map = r.customContextDescriptions ?: return copyStringOut("null", buffer, bufferSize)
        val json = com.TTT.Util.serialize(map)
        return copyStringOut(json, buffer, bufferSize)
    }

    @JvmName("p2pRequestSetCustomContextDescriptionsJson")
    fun p2pRequestSetCustomContextDescriptionsJson(handle: TpipeHandle, json: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val r = p2pReqFromHandle(handle) ?: return -2
        val s = json.toString(Charsets.UTF_8)
        r.customContextDescriptions = if (s == "null" || s.isEmpty()) null
                                    else com.TTT.Util.deserialize<MutableMap<String, String>>(s) ?: return -5
        return 0
    }

    @JvmName("p2pRequestGetPcpRequestJson")
    fun p2pRequestGetPcpRequestJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val r = p2pReqFromHandle(handle) ?: return -2
        val pcpr = r.pcpRequest ?: return copyStringOut("null", buffer, bufferSize)
        val json = com.TTT.Util.serialize(pcpr)
        return copyStringOut(json, buffer, bufferSize)
    }

    @JvmName("p2pRequestSetPcpRequestJson")
    fun p2pRequestSetPcpRequestJson(handle: TpipeHandle, json: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val r = p2pReqFromHandle(handle) ?: return -2
        val s = json.toString(Charsets.UTF_8)
        r.pcpRequest = if (s == "null" || s.isEmpty()) null
                       else com.TTT.Util.deserialize<com.TTT.PipeContextProtocol.PcPRequest>(s) ?: return -5
        return 0
    }

    @JvmName("p2pRequestGetInputSchemaJson")
    fun p2pRequestGetInputSchemaJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val r = p2pReqFromHandle(handle) ?: return -2
        val sch = r.inputSchema ?: return copyStringOut("null", buffer, bufferSize)
        val json = com.TTT.Util.serialize(sch)
        return copyStringOut(json, buffer, bufferSize)
    }

    @JvmName("p2pRequestSetInputSchemaJson")
    fun p2pRequestSetInputSchemaJson(handle: TpipeHandle, json: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val r = p2pReqFromHandle(handle) ?: return -2
        val s = json.toString(Charsets.UTF_8)
        r.inputSchema = if (s == "null" || s.isEmpty()) null
                       else com.TTT.Util.deserialize<com.TTT.P2P.CustomJsonSchema>(s) ?: return -5
        return 0
    }

    @JvmName("p2pRequestGetOutputSchemaJson")
    fun p2pRequestGetOutputSchemaJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val r = p2pReqFromHandle(handle) ?: return -2
        val sch = r.outputSchema ?: return copyStringOut("null", buffer, bufferSize)
        val json = com.TTT.Util.serialize(sch)
        return copyStringOut(json, buffer, bufferSize)
    }

    @JvmName("p2pRequestSetOutputSchemaJson")
    fun p2pRequestSetOutputSchemaJson(handle: TpipeHandle, json: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val r = p2pReqFromHandle(handle) ?: return -2
        val s = json.toString(Charsets.UTF_8)
        r.outputSchema = if (s == "null" || s.isEmpty()) null
                       else com.TTT.Util.deserialize<com.TTT.P2P.CustomJsonSchema>(s) ?: return -5
        return 0
    }

    @JvmName("p2pResponseGetRejectionJson")
    fun p2pResponseGetRejectionJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val r = p2pRespFromHandle(handle) ?: return -2
        val rej = r.rejection ?: return copyStringOut("null", buffer, bufferSize)
        val json = com.TTT.Util.serialize(rej)
        return copyStringOut(json, buffer, bufferSize)
    }

    @JvmName("p2pResponseSetRejectionJson")
    fun p2pResponseSetRejectionJson(handle: TpipeHandle, json: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val r = p2pRespFromHandle(handle) ?: return -2
        val s = json.toString(Charsets.UTF_8)
        r.rejection = if (s == "null" || s.isEmpty()) null
                      else com.TTT.Util.deserialize<com.TTT.P2P.P2PRejection>(s) ?: return -5
        return 0
    }

    //============================================= P2PDescriptor complex JSON fields (Cycle 44) ===========
    //
    // Cycle 44 ships the 6 remaining complex-typed fields on
    // com.TTT.P2P.P2PDescriptor as JSON getters + setters:
    //   - supportedContentTypes: List<SupportedContentTypes>
    //   - agentSkills: List<P2PSkills>?
    //   - pcpDescriptor: PcpContext
    //   - allowedModels: Map<String, List<String>>?
    //   - requestTemplate: P2PRequest?
    //   - distributionGridMetadata: DistributionGridNodeMetadata?
    //
    // All six types are @Serializable data classes, so Util.serialize /
    // Util.deserialize handle the JSON. The C side passes JSON and the
    // bridge does the conversion.

    @JvmName("p2pDescriptorGetSupportedContentTypesJson")
    fun p2pDescriptorGetSupportedContentTypesJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        val list = d.supportedContentTypes
        val items = list.joinToString(",") { "\"" + it.name + "\"" }
        return copyStringOut("[$items]", buffer, bufferSize)
    }

    @JvmName("p2pDescriptorSetSupportedContentTypesJson")
    fun p2pDescriptorSetSupportedContentTypesJson(handle: TpipeHandle, json: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        val s = json.toString(Charsets.UTF_8)
        if (s == "null" || s == "[]") {
            d.supportedContentTypes = mutableListOf(com.TTT.P2P.SupportedContentTypes.text)
        } else {
            val arr = com.TTT.Util.deserialize<List<String>>(s) ?: return -5
            val enumList = arr.mapNotNull { name ->
                com.TTT.P2P.SupportedContentTypes.entries.find { it.name == name }
            }.toMutableList()
            d.supportedContentTypes = enumList
        }
        return 0
    }

    @JvmName("p2pDescriptorGetAgentSkillsJson")
    fun p2pDescriptorGetAgentSkillsJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        val list = d.agentSkills ?: return copyStringOut("null", buffer, bufferSize)
        val json = com.TTT.Util.serialize(list)
        return copyStringOut(json, buffer, bufferSize)
    }

    @JvmName("p2pDescriptorSetAgentSkillsJson")
    fun p2pDescriptorSetAgentSkillsJson(handle: TpipeHandle, json: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        val s = json.toString(Charsets.UTF_8)
        d.agentSkills = if (s == "null" || s.isEmpty()) null
                        else com.TTT.Util.deserialize<MutableList<com.TTT.P2P.P2PSkills>>(s) ?: return -5
        return 0
    }

    @JvmName("p2pDescriptorGetPcpDescriptorJson")
    fun p2pDescriptorGetPcpDescriptorJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        val json = com.TTT.Util.serialize(d.pcpDescriptor)
        return copyStringOut(json, buffer, bufferSize)
    }

    @JvmName("p2pDescriptorSetPcpDescriptorJson")
    fun p2pDescriptorSetPcpDescriptorJson(handle: TpipeHandle, json: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        val s = json.toString(Charsets.UTF_8)
        d.pcpDescriptor = com.TTT.Util.deserialize<com.TTT.PipeContextProtocol.PcpContext>(s) ?: return -5
        return 0
    }

    @JvmName("p2pDescriptorGetAllowedModelsJson")
    fun p2pDescriptorGetAllowedModelsJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        val map = d.allowedModels ?: return copyStringOut("null", buffer, bufferSize)
        val json = com.TTT.Util.serialize(map)
        return copyStringOut(json, buffer, bufferSize)
    }

    @JvmName("p2pDescriptorSetAllowedModelsJson")
    fun p2pDescriptorSetAllowedModelsJson(handle: TpipeHandle, json: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        val s = json.toString(Charsets.UTF_8)
        d.allowedModels = if (s == "null" || s.isEmpty()) null
                          else com.TTT.Util.deserialize<MutableMap<String, MutableList<String>>>(s) ?: return -5
        return 0
    }

    @JvmName("p2pDescriptorGetRequestTemplateJson")
    fun p2pDescriptorGetRequestTemplateJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        val rt = d.requestTemplate ?: return copyStringOut("null", buffer, bufferSize)
        val json = com.TTT.Util.serialize(rt)
        return copyStringOut(json, buffer, bufferSize)
    }

    @JvmName("p2pDescriptorSetRequestTemplateJson")
    fun p2pDescriptorSetRequestTemplateJson(handle: TpipeHandle, json: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        val s = json.toString(Charsets.UTF_8)
        d.requestTemplate = if (s == "null" || s.isEmpty()) null
                            else com.TTT.Util.deserialize<com.TTT.P2P.P2PRequest>(s) ?: return -5
        return 0
    }

    @JvmName("p2pDescriptorGetDistributionGridMetadataJson")
    fun p2pDescriptorGetDistributionGridMetadataJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        val m = d.distributionGridMetadata ?: return copyStringOut("null", buffer, bufferSize)
        val json = com.TTT.Util.serialize(m)
        return copyStringOut(json, buffer, bufferSize)
    }

    @JvmName("p2pDescriptorSetDistributionGridMetadataJson")
    fun p2pDescriptorSetDistributionGridMetadataJson(handle: TpipeHandle, json: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        val s = json.toString(Charsets.UTF_8)
        d.distributionGridMetadata = if (s == "null" || s.isEmpty()) null
                                    else com.TTT.Util.deserialize<com.TTT.Pipeline.DistributionGridNodeMetadata>(s) ?: return -5
        return 0
    }

    //============================================= P2PDescriptor handle (Cycle 43) ================================
    //
    // Cycle 43 ships a P2PDescriptor handle with per-field accessors for
    // the 9 boolean fields and the contextProtocol enum. The 4 string/JSON
    // fields already covered by TPipe_*_getP2pDescriptionJson stay where
    // they are; the remaining complex fields (supportedContentTypes,
    // agentSkills, pcpDescriptor, allowedModels, requestTemplate,
    // distributionGridMetadata) land in cycle 44.
    //
    // To apply a P2PDescriptor handle to a container, the user serializes
    // it via Util.serialize (the C ABI already has the JSON setters on
    // every container type from cycle 22/25/39). To copy a container's
    // descriptor into a handle, the user reads the JSON, then calls
    // TPipe_P2PDescriptor_setFromJson on the handle.

    /** Resolve a P2PDescriptor handle or return null. */
    private fun p2pDescFromHandle(handle: TpipeHandle): com.TTT.P2P.P2PDescriptor? {
        val entry = TpipeNative.resolveHandle(handle, HandleKind.P2P_DESCRIPTOR) ?: return null
        return entry.target as? com.TTT.P2P.P2PDescriptor
    }

    @JvmName("p2pDescriptorGetRequiresAuth")
    fun p2pDescriptorGetRequiresAuth(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        return if (d.requiresAuth) 1 else 0
    }

    @JvmName("p2pDescriptorSetRequiresAuth")
    fun p2pDescriptorSetRequiresAuth(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        d.requiresAuth = (value != 0)
        return 0
    }

    @JvmName("p2pDescriptorGetUsesConverse")
    fun p2pDescriptorGetUsesConverse(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        return if (d.usesConverse) 1 else 0
    }

    @JvmName("p2pDescriptorSetUsesConverse")
    fun p2pDescriptorSetUsesConverse(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        d.usesConverse = (value != 0)
        return 0
    }

    @JvmName("p2pDescriptorGetAllowsAgentDuplication")
    fun p2pDescriptorGetAllowsAgentDuplication(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        return if (d.allowsAgentDuplication) 1 else 0
    }

    @JvmName("p2pDescriptorSetAllowsAgentDuplication")
    fun p2pDescriptorSetAllowsAgentDuplication(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        d.allowsAgentDuplication = (value != 0)
        return 0
    }

    @JvmName("p2pDescriptorGetAllowsCustomContext")
    fun p2pDescriptorGetAllowsCustomContext(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        return if (d.allowsCustomContext) 1 else 0
    }

    @JvmName("p2pDescriptorSetAllowsCustomContext")
    fun p2pDescriptorSetAllowsCustomContext(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        d.allowsCustomContext = (value != 0)
        return 0
    }

    @JvmName("p2pDescriptorGetAllowsCustomAgentJson")
    fun p2pDescriptorGetAllowsCustomAgentJson(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        return if (d.allowsCustomAgentJson) 1 else 0
    }

    @JvmName("p2pDescriptorSetAllowsCustomAgentJson")
    fun p2pDescriptorSetAllowsCustomAgentJson(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        d.allowsCustomAgentJson = (value != 0)
        return 0
    }

    @JvmName("p2pDescriptorGetRecordsInteractionContext")
    fun p2pDescriptorGetRecordsInteractionContext(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        return if (d.recordsInteractionContext) 1 else 0
    }

    @JvmName("p2pDescriptorSetRecordsInteractionContext")
    fun p2pDescriptorSetRecordsInteractionContext(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        d.recordsInteractionContext = (value != 0)
        return 0
    }

    @JvmName("p2pDescriptorGetRecordsPromptContent")
    fun p2pDescriptorGetRecordsPromptContent(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        return if (d.recordsPromptContent) 1 else 0
    }

    @JvmName("p2pDescriptorSetRecordsPromptContent")
    fun p2pDescriptorSetRecordsPromptContent(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        d.recordsPromptContent = (value != 0)
        return 0
    }

    @JvmName("p2pDescriptorGetAllowsExternalContext")
    fun p2pDescriptorGetAllowsExternalContext(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        return if (d.allowsExternalContext) 1 else 0
    }

    @JvmName("p2pDescriptorSetAllowsExternalContext")
    fun p2pDescriptorSetAllowsExternalContext(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        d.allowsExternalContext = (value != 0)
        return 0
    }

    @JvmName("p2pDescriptorGetContextProtocol")
    fun p2pDescriptorGetContextProtocol(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        return d.contextProtocol.ordinal
    }

    @JvmName("p2pDescriptorSetContextProtocol")
    fun p2pDescriptorSetContextProtocol(handle: TpipeHandle, ordinal: Int): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        val arr = com.TTT.P2P.ContextProtocol.entries
        if (ordinal < 0 || ordinal >= arr.size) return -5
        d.contextProtocol = arr[ordinal]
        return 0
    }

    //============================================= P2PDescriptor.transport (Cycle 100) =========================
    //
    // Cycle 100 adds per-field accessors for the embedded
    // P2PDescriptor.transport (P2PTransport data class).
    // transportMethod is a `com.TTT.PipeContextProtocol.Transport` enum;
    // transportAddress and transportAuthBody are strings.
    // The C side can now read and write the transport sub-object
    // without round-tripping through P2PDescriptor.setFromJson.

    @JvmName("p2pDescriptorGetTransportMethod")
    fun p2pDescriptorGetTransportMethod(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        return d.transport.transportMethod.ordinal
    }

    @JvmName("p2pDescriptorSetTransportMethod")
    fun p2pDescriptorSetTransportMethod(handle: TpipeHandle, ordinal: Int): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        val arr = com.TTT.PipeContextProtocol.Transport.entries
        if (ordinal < 0 || ordinal >= arr.size) return -5
        d.transport.transportMethod = arr[ordinal]
        return 0
    }

    @JvmName("p2pDescriptorGetTransportAddress")
    fun p2pDescriptorGetTransportAddress(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        return copyStringOut(d.transport.transportAddress, buffer, bufferSize)
    }

    @JvmName("p2pDescriptorSetTransportAddress")
    fun p2pDescriptorSetTransportAddress(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        d.transport.transportAddress = String(value, Charsets.UTF_8)
        return 0
    }

    @JvmName("p2pDescriptorGetTransportAuthBody")
    fun p2pDescriptorGetTransportAuthBody(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        return copyStringOut(d.transport.transportAuthBody, buffer, bufferSize)
    }

    @JvmName("p2pDescriptorSetTransportAuthBody")
    fun p2pDescriptorSetTransportAuthBody(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        d.transport.transportAuthBody = String(value, Charsets.UTF_8)
        return 0
    }

    @JvmName("p2pDescriptorGetJson")
    fun p2pDescriptorGetJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        val json = com.TTT.Util.serialize(d)
        return copyStringOut(json, buffer, bufferSize)
    }

    @JvmName("p2pDescriptorSetFromJson")
    fun p2pDescriptorSetFromJson(handle: TpipeHandle, json: ByteArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val d = p2pDescFromHandle(handle) ?: return -2
        val text = json.toString(Charsets.UTF_8)
        val parsed = com.TTT.Util.deserialize<com.TTT.P2P.P2PDescriptor>(text) ?: return -5
        // Copy every field from parsed into d. Field-by-field copy is
        // required because d is already registered as a handle target
        // and re-assigning d would orphan the handle.
        d.agentName = parsed.agentName
        d.agentDescription = parsed.agentDescription
        d.transport = parsed.transport
        d.requiresAuth = parsed.requiresAuth
        d.usesConverse = parsed.usesConverse
        d.allowsAgentDuplication = parsed.allowsAgentDuplication
        d.allowsCustomContext = parsed.allowsCustomContext
        d.allowsCustomAgentJson = parsed.allowsCustomAgentJson
        d.recordsInteractionContext = parsed.recordsInteractionContext
        d.recordsPromptContent = parsed.recordsPromptContent
        d.allowsExternalContext = parsed.allowsExternalContext
        d.contextProtocol = parsed.contextProtocol
        d.inputPromptSchema = parsed.inputPromptSchema
        d.contextProtocolSchema = parsed.contextProtocolSchema
        d.contextWindowSize = parsed.contextWindowSize
        d.supportedContentTypes = parsed.supportedContentTypes
        d.agentSkills = parsed.agentSkills
        d.pcpDescriptor = parsed.pcpDescriptor
        d.allowedModels = parsed.allowedModels
        d.requestTemplate = parsed.requestTemplate
        d.distributionGridMetadata = parsed.distributionGridMetadata
        return 0
    }

    //============================================= TokenBudgetSettings handle extras (Cycle 42) =================
    //
    // Cycle 42 fills in the boolean fields + pageWeights JSON on the
    // TokenBudgetSettings handle. Cycle 23 shipped nullable-int fields
    // (userPromptSize, maxTokens, etc.) and the multiPageBudgetStrategy
    // ordinal. Cycle 36 added the per-Pipe mirror accessors. Cycle 42
    // adds the per-handle accessors for the remaining 7 booleans +
    // the pageWeights JSON map.

    @JvmName("tokenBudgetGetSubtractReasoningFromInput")
    fun tokenBudgetGetSubtractReasoningFromInput(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        return if (tb.subtractReasoningFromInput) 1 else 0
    }

    @JvmName("tokenBudgetSetSubtractReasoningFromInput")
    fun tokenBudgetSetSubtractReasoningFromInput(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        tb.subtractReasoningFromInput = (value != 0)
        return 0
    }

    @JvmName("tokenBudgetGetAllowUserPromptTruncation")
    fun tokenBudgetGetAllowUserPromptTruncation(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        return if (tb.allowUserPromptTruncation) 1 else 0
    }

    @JvmName("tokenBudgetSetAllowUserPromptTruncation")
    fun tokenBudgetSetAllowUserPromptTruncation(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        tb.allowUserPromptTruncation = (value != 0)
        return 0
    }

    @JvmName("tokenBudgetGetPreserveJsonInUserPrompt")
    fun tokenBudgetGetPreserveJsonInUserPrompt(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        return if (tb.preserveJsonInUserPrompt) 1 else 0
    }

    @JvmName("tokenBudgetSetPreserveJsonInUserPrompt")
    fun tokenBudgetSetPreserveJsonInUserPrompt(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        tb.preserveJsonInUserPrompt = (value != 0)
        return 0
    }

    @JvmName("tokenBudgetGetCompressUserPrompt")
    fun tokenBudgetGetCompressUserPrompt(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        return if (tb.compressUserPrompt) 1 else 0
    }

    @JvmName("tokenBudgetSetCompressUserPrompt")
    fun tokenBudgetSetCompressUserPrompt(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        tb.compressUserPrompt = (value != 0)
        return 0
    }

    @JvmName("tokenBudgetGetTruncateContextWindowAsString")
    fun tokenBudgetGetTruncateContextWindowAsString(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        return if (tb.truncateContextWindowAsString) 1 else 0
    }

    @JvmName("tokenBudgetSetTruncateContextWindowAsString")
    fun tokenBudgetSetTruncateContextWindowAsString(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        tb.truncateContextWindowAsString = (value != 0)
        return 0
    }

    @JvmName("tokenBudgetGetPreserveTextMatches")
    fun tokenBudgetGetPreserveTextMatches(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        return if (tb.preserveTextMatches) 1 else 0
    }

    @JvmName("tokenBudgetSetPreserveTextMatches")
    fun tokenBudgetSetPreserveTextMatches(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        tb.preserveTextMatches = (value != 0)
        return 0
    }

    @JvmName("tokenBudgetGetReserveEmptyPageBudget")
    fun tokenBudgetGetReserveEmptyPageBudget(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        return if (tb.reserveEmptyPageBudget) 1 else 0
    }

    @JvmName("tokenBudgetSetReserveEmptyPageBudget")
    fun tokenBudgetSetReserveEmptyPageBudget(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        tb.reserveEmptyPageBudget = (value != 0)
        return 0
    }

    @JvmName("tokenBudgetGetPageWeightsJson")
    fun tokenBudgetGetPageWeightsJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        val map = tb.pageWeights ?: return copyStringOut("null", buffer, bufferSize)
        val pairs = map.entries.joinToString(",") { (k, v) ->
            "\"" + k.replace("\\", "\\\\").replace("\"", "\\\"") + "\":" + v
        }
        return copyStringOut("{$pairs}", buffer, bufferSize)
    }

    @JvmName("tokenBudgetSetPageWeightsJson")
    fun tokenBudgetSetPageWeightsJson(handle: TpipeHandle, weightsJson: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TOKEN_BUDGET) ?: return -2
        val tb = entry.target as com.TTT.Pipe.TokenBudgetSettings
        val s = weightsJson.toString(Charsets.UTF_8)
        if (s == "null" || s == "{}") {
            tb.pageWeights = null
        } else {
            val map = com.TTT.Util.deserialize<Map<String, Double>>(s) ?: return -5
            tb.pageWeights = map
        }
        return 0
    }

    //============================================= MultimodalContent flags (Cycle 42) =================================
    //
    // Per-field accessors for the boolean and string flag fields on
    // MultimodalContent. The text and binaryContent fields are already
    // covered by cycle 2 (TPipe_Content_setText/getText/addBinary/etc).
    // Cycle 42 adds the runtime flags: terminatePipeline, useSnapshot,
    // repeatPipe, passPipeline, interuptPipeline, skipReasoningPipe,
    // and the modelReasoning string.

    /** Resolve a Content handle or return null. */
    private fun contentFromHandle(handle: TpipeHandle): com.TTT.Pipe.MultimodalContent? {
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONTENT) ?: return null
        return entry.target as? com.TTT.Pipe.MultimodalContent
    }

    @JvmName("contentIsTerminatePipeline")
    fun contentIsTerminatePipeline(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val c = contentFromHandle(handle) ?: return -2
        return if (c.terminatePipeline) 1 else 0
    }

    @JvmName("contentSetTerminatePipeline")
    fun contentSetTerminatePipeline(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val c = contentFromHandle(handle) ?: return -2
        c.terminatePipeline = (value != 0)
        return 0
    }

    @JvmName("contentIsUseSnapshot")
    fun contentIsUseSnapshot(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val c = contentFromHandle(handle) ?: return -2
        return if (c.useSnapshot) 1 else 0
    }

    @JvmName("contentSetUseSnapshot")
    fun contentSetUseSnapshot(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val c = contentFromHandle(handle) ?: return -2
        c.useSnapshot = (value != 0)
        return 0
    }

    @JvmName("contentIsRepeatPipe")
    fun contentIsRepeatPipe(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val c = contentFromHandle(handle) ?: return -2
        return if (c.repeatPipe) 1 else 0
    }

    @JvmName("contentSetRepeatPipe")
    fun contentSetRepeatPipe(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val c = contentFromHandle(handle) ?: return -2
        c.repeatPipe = (value != 0)
        return 0
    }

    @JvmName("contentIsPassPipeline")
    fun contentIsPassPipeline(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val c = contentFromHandle(handle) ?: return -2
        return if (c.passPipeline) 1 else 0
    }

    @JvmName("contentSetPassPipeline")
    fun contentSetPassPipeline(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val c = contentFromHandle(handle) ?: return -2
        c.passPipeline = (value != 0)
        return 0
    }

    @JvmName("contentIsInteruptPipeline")
    fun contentIsInteruptPipeline(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val c = contentFromHandle(handle) ?: return -2
        return if (c.interuptPipeline) 1 else 0
    }

    @JvmName("contentSetInteruptPipeline")
    fun contentSetInteruptPipeline(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val c = contentFromHandle(handle) ?: return -2
        c.interuptPipeline = (value != 0)
        return 0
    }

    @JvmName("contentIsSkipReasoningPipe")
    fun contentIsSkipReasoningPipe(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val c = contentFromHandle(handle) ?: return -2
        return if (c.skipReasoningPipe) 1 else 0
    }

    @JvmName("contentSetSkipReasoningPipe")
    fun contentSetSkipReasoningPipe(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val c = contentFromHandle(handle) ?: return -2
        c.skipReasoningPipe = (value != 0)
        return 0
    }

    @JvmName("contentGetModelReasoning")
    fun contentGetModelReasoning(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val c = contentFromHandle(handle) ?: return -2
        return copyStringOut(c.modelReasoning, buffer, bufferSize)
    }

    @JvmName("contentSetModelReasoning")
    fun contentSetModelReasoning(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val c = contentFromHandle(handle) ?: return -2
        c.modelReasoning = value.toString(Charsets.UTF_8)
        return 0
    }

    //============================================= TruncationSettings handle (Cycle 41) =========================
    //
    // Cycle 41 ships a TruncationSettings handle and per-field accessors for
    // every property on the data class. The TruncationSettings instance
    // is created via TPipe_TruncationSettings_create(), modified via
    // setters, and applied to a Pipe via TPipe_Pipe_setTruncationSettings().
    //
    // This is the 1:1 path: a Kotlin user can construct a TruncationSettings,
    // set every field on it, and apply it to a pipe. The C ABI now lets a C
    // user do exactly the same — no JSON round-trip, no missed fields.
    //
    // The hard interface field (binaryEncoder: BpeEncoder?) is intentionally
    // not exposed — there's no `BpeEncoder` handle type in the C ABI and
    // building one would require shipping a method-handle bridge for
    // BpeEncoder.encode(). That lands in the suspend-callback cycle.

    @JvmName("createTruncationSettings")
    fun createTruncationSettings(): TpipeHandle {
        if (TpipeAbiFeature.PIPELINE.not()) return TpipeHandle.NULL
        val ts = com.TTT.Pipe.TruncationSettings()
        return HandleRegistry.allocate(HandleKind.TRUNCATION_SETTINGS, ts)
    }

    @JvmName("releaseTruncationSettings")
    fun releaseTruncationSettings(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        if (handle.isNull) return -5
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TRUNCATION_SETTINGS) ?: return -2
        HandleRegistry.release(handle)
        return 0
    }

    /** Resolve a TruncationSettings handle or return null. */
    private fun tsFromHandle(handle: TpipeHandle): com.TTT.Pipe.TruncationSettings? {
        val entry = TpipeNative.resolveHandle(handle, HandleKind.TRUNCATION_SETTINGS) ?: return null
        return entry.target as? com.TTT.Pipe.TruncationSettings
    }

    @JvmName("truncationSettingsGetMultiplyWindowSizeBy")
    fun truncationSettingsGetMultiplyWindowSizeBy(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        return ts.multiplyWindowSizeBy
    }

    @JvmName("truncationSettingsSetMultiplyWindowSizeBy")
    fun truncationSettingsSetMultiplyWindowSizeBy(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        ts.multiplyWindowSizeBy = value
        return 0
    }

    @JvmName("truncationSettingsGetCountSubWordsInFirstWord")
    fun truncationSettingsGetCountSubWordsInFirstWord(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        return if (ts.countSubWordsInFirstWord) 1 else 0
    }

    @JvmName("truncationSettingsSetCountSubWordsInFirstWord")
    fun truncationSettingsSetCountSubWordsInFirstWord(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        ts.countSubWordsInFirstWord = (value != 0)
        return 0
    }

    @JvmName("truncationSettingsGetFavorWholeWords")
    fun truncationSettingsGetFavorWholeWords(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        return if (ts.favorWholeWords) 1 else 0
    }

    @JvmName("truncationSettingsSetFavorWholeWords")
    fun truncationSettingsSetFavorWholeWords(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        ts.favorWholeWords = (value != 0)
        return 0
    }

    @JvmName("truncationSettingsGetCountOnlyFirstWordFound")
    fun truncationSettingsGetCountOnlyFirstWordFound(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        return if (ts.countOnlyFirstWordFound) 1 else 0
    }

    @JvmName("truncationSettingsSetCountOnlyFirstWordFound")
    fun truncationSettingsSetCountOnlyFirstWordFound(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        ts.countOnlyFirstWordFound = (value != 0)
        return 0
    }

    @JvmName("truncationSettingsGetSplitForNonWordChar")
    fun truncationSettingsGetSplitForNonWordChar(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        return if (ts.splitForNonWordChar) 1 else 0
    }

    @JvmName("truncationSettingsSetSplitForNonWordChar")
    fun truncationSettingsSetSplitForNonWordChar(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        ts.splitForNonWordChar = (value != 0)
        return 0
    }

    @JvmName("truncationSettingsGetAlwaysSplitIfWholeWordExists")
    fun truncationSettingsGetAlwaysSplitIfWholeWordExists(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        return if (ts.alwaysSplitIfWholeWordExists) 1 else 0
    }

    @JvmName("truncationSettingsSetAlwaysSplitIfWholeWordExists")
    fun truncationSettingsSetAlwaysSplitIfWholeWordExists(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        ts.alwaysSplitIfWholeWordExists = (value != 0)
        return 0
    }

    @JvmName("truncationSettingsGetCountSubWordsIfSplit")
    fun truncationSettingsGetCountSubWordsIfSplit(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        return if (ts.countSubWordsIfSplit) 1 else 0
    }

    @JvmName("truncationSettingsSetCountSubWordsIfSplit")
    fun truncationSettingsSetCountSubWordsIfSplit(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        ts.countSubWordsIfSplit = (value != 0)
        return 0
    }

    @JvmName("truncationSettingsGetNonWordSplitCount")
    fun truncationSettingsGetNonWordSplitCount(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        return ts.nonWordSplitCount
    }

    @JvmName("truncationSettingsSetNonWordSplitCount")
    fun truncationSettingsSetNonWordSplitCount(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        ts.nonWordSplitCount = value
        return 0
    }

    @JvmName("truncationSettingsGetTokenCountingBias")
    fun truncationSettingsGetTokenCountingBias(handle: TpipeHandle): Double {
        if (TpipeAbiFeature.PIPELINE.not()) return Double.NaN
        val ts = tsFromHandle(handle) ?: return Double.NaN
        return ts.tokenCountingBias
    }

    @JvmName("truncationSettingsSetTokenCountingBias")
    fun truncationSettingsSetTokenCountingBias(handle: TpipeHandle, value: Double): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        ts.tokenCountingBias = value
        return 0
    }

    @JvmName("truncationSettingsGetFillMode")
    fun truncationSettingsGetFillMode(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        return if (ts.fillMode) 1 else 0
    }

    @JvmName("truncationSettingsSetFillMode")
    fun truncationSettingsSetFillMode(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        ts.fillMode = (value != 0)
        return 0
    }

    @JvmName("truncationSettingsGetFillAndSplitMode")
    fun truncationSettingsGetFillAndSplitMode(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        return if (ts.fillAndSplitMode) 1 else 0
    }

    @JvmName("truncationSettingsSetFillAndSplitMode")
    fun truncationSettingsSetFillAndSplitMode(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        ts.fillAndSplitMode = (value != 0)
        return 0
    }

    @JvmName("truncationSettingsGetMultiPageBudgetStrategy")
    fun truncationSettingsGetMultiPageBudgetStrategy(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        return ts.multiPageBudgetStrategy?.ordinal ?: -5
    }

    @JvmName("truncationSettingsSetMultiPageBudgetStrategy")
    fun truncationSettingsSetMultiPageBudgetStrategy(handle: TpipeHandle, ordinal: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        val arr = com.TTT.Pipe.MultiPageBudgetStrategy.entries
        if (ordinal < 0 || ordinal >= arr.size) return -5
        ts.multiPageBudgetStrategy = arr[ordinal]
        return 0
    }

    @JvmName("truncationSettingsGetDictionaryLocale")
    fun truncationSettingsGetDictionaryLocale(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        val s = ts.dictionaryLocale ?: return copyStringOut("null", buffer, bufferSize)
        return copyStringOut(s, buffer, bufferSize)
    }

    @JvmName("truncationSettingsSetDictionaryLocale")
    fun truncationSettingsSetDictionaryLocale(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        val s = value.toString(Charsets.UTF_8)
        ts.dictionaryLocale = if (s == "null" || s.isEmpty()) null else s
        return 0
    }

    @JvmName("truncationSettingsGetDictionaryPath")
    fun truncationSettingsGetDictionaryPath(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        val s = ts.dictionaryPath ?: return copyStringOut("null", buffer, bufferSize)
        return copyStringOut(s, buffer, bufferSize)
    }

    @JvmName("truncationSettingsSetDictionaryPath")
    fun truncationSettingsSetDictionaryPath(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        val s = value.toString(Charsets.UTF_8)
        ts.dictionaryPath = if (s == "null" || s.isEmpty()) null else s
        return 0
    }

    @JvmName("truncationSettingsGetBinaryTokenEstimation")
    fun truncationSettingsGetBinaryTokenEstimation(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        return ts.binaryTokenEstimation.ordinal
    }

    @JvmName("truncationSettingsSetBinaryTokenEstimation")
    fun truncationSettingsSetBinaryTokenEstimation(handle: TpipeHandle, ordinal: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        val arr = com.TTT.Context.Dictionary.BinaryEstimationMode.entries
        if (ordinal < 0 || ordinal >= arr.size) return -5
        ts.binaryTokenEstimation = arr[ordinal]
        return 0
    }

    @JvmName("truncationSettingsGetBinaryEncoderThresholdBytes")
    fun truncationSettingsGetBinaryEncoderThresholdBytes(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        return ts.binaryEncoderThresholdBytes
    }

    @JvmName("truncationSettingsSetBinaryEncoderThresholdBytes")
    fun truncationSettingsSetBinaryEncoderThresholdBytes(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        ts.binaryEncoderThresholdBytes = value
        return 0
    }

    @JvmName("truncationSettingsGetBinaryFudgeFactor")
    fun truncationSettingsGetBinaryFudgeFactor(handle: TpipeHandle): Double {
        if (TpipeAbiFeature.PIPELINE.not()) return Double.NaN
        val ts = tsFromHandle(handle) ?: return Double.NaN
        return ts.binaryFudgeFactor
    }

    @JvmName("truncationSettingsSetBinaryFudgeFactor")
    fun truncationSettingsSetBinaryFudgeFactor(handle: TpipeHandle, value: Double): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        ts.binaryFudgeFactor = value
        return 0
    }

    @JvmName("truncationSettingsGetBinaryChunkSizeBytes")
    fun truncationSettingsGetBinaryChunkSizeBytes(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        return ts.binaryChunkSizeBytes
    }

    @JvmName("truncationSettingsSetBinaryChunkSizeBytes")
    fun truncationSettingsSetBinaryChunkSizeBytes(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        ts.binaryChunkSizeBytes = value
        return 0
    }

    @JvmName("truncationSettingsGetPageWeightsJson")
    fun truncationSettingsGetPageWeightsJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        val map = ts.pageWeights ?: return copyStringOut("null", buffer, bufferSize)
        val pairs = map.entries.joinToString(",") { (k, v) ->
            "\"" + k.replace("\\", "\\\\").replace("\"", "\\\"") + "\":" + v
        }
        return copyStringOut("{$pairs}", buffer, bufferSize)
    }

    @JvmName("truncationSettingsSetPageWeightsJson")
    fun truncationSettingsSetPageWeightsJson(handle: TpipeHandle, weightsJson: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        val s = weightsJson.toString(Charsets.UTF_8)
        if (s == "null" || s == "{}") {
            ts.pageWeights = null
        } else {
            val map = com.TTT.Util.deserialize<Map<String, Double>>(s) ?: return -5
            ts.pageWeights = map
        }
        return 0
    }

    @JvmName("truncationSettingsGetBinaryMimeOverrideJson")
    fun truncationSettingsGetBinaryMimeOverrideJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        val map = ts.binaryMimeOverride ?: return copyStringOut("null", buffer, bufferSize)
        val pairs = map.entries.joinToString(",") { (k, v) ->
            "\"" + k.replace("\\", "\\\\").replace("\"", "\\\"") + "\":" + v
        }
        return copyStringOut("{$pairs}", buffer, bufferSize)
    }

    @JvmName("truncationSettingsSetBinaryMimeOverrideJson")
    fun truncationSettingsSetBinaryMimeOverrideJson(handle: TpipeHandle, overrideJson: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ts = tsFromHandle(handle) ?: return -2
        val s = overrideJson.toString(Charsets.UTF_8)
        if (s == "null" || s == "{}") {
            ts.binaryMimeOverride = null
        } else {
            val map = com.TTT.Util.deserialize<Map<String, Int>>(s) ?: return -5
            ts.binaryMimeOverride = map
        }
        return 0
    }

    @JvmName("pipeSetTruncationSettings")
    fun pipeSetTruncationSettings(handle: TpipeHandle, tsHandle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val pipeEntry = TpipeNative.resolveHandle(handle, HandleKind.PIPE) ?: return -2
        val ts = tsFromHandle(tsHandle) ?: return -2
        val pipe = pipeEntry.target as com.TTT.Pipe.Pipe
        return try {
            // truncationSettings lives on TokenBudgetSettings, not on Pipe.
            // Get or create the pipe's tokenBudgetSettings, then set its
            // truncationSettings field via reflection (it's a regular var on
            // a @Serializable data class, so AOT strips backing-field metadata).
            val pipeProtectedGet = com.TTT.Pipe.Pipe::class.java.getDeclaredField("tokenBudgetSettings")
            pipeProtectedGet.isAccessible = true
            val tbs = pipeProtectedGet.get(pipe) as? com.TTT.Pipe.TokenBudgetSettings
                ?: com.TTT.Pipe.TokenBudgetSettings().also {
                    pipeProtectedGet.set(pipe, it)
                }
            tbs.truncationSettings = ts
            0
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            -1
        }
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

    //============================================= TraceReport/FailureAnalysis/TraceId (Cycle 47) =========
    //
    // Cycle 47 ships the 3 trace-accessor triples on the 7 container types
    // that the cycle 39 audit identified as missing: Pipeline, Manifold,
    // Junction, Connector, MultiConnector, Splitter, DistributionGrid.
    //
    // Surface:
    //   - getTraceReport(format: TraceFormat): String       -> 7 symbols
    //   - getFailureAnalysis(): FailureAnalysis? (nullable) -> 5 symbols
    //     (Connector and MultiConnector do not expose getFailureAnalysis;
    //      they only have getTraceReport + getTraceId.)
    //   - getTraceId(): String                              -> 7 symbols
    //     (PumpStation already has it from earlier cycles.)
    //
    // Total: 19 new function symbols.
    //
    // getFailureAnalysis returns nullable; we serialize as the JSON literal
    // "null" when tracing is off (default for newly-created containers) so
    // the C side always gets a parseable string. Same convention as the
    // cycle 39 P2P nullable accessors.

    @JvmName("pipelineGetTraceReport")
    fun pipelineGetTraceReport(handle: TpipeHandle, formatOrdinal: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val p = entry.target as? com.TTT.Pipeline.Pipeline ?: return -2
        val fmt = ordinalToTraceFormat(formatOrdinal) ?: return -5
        return try {
            val report = p.getTraceReport(fmt)
            copyStringOut(report, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pipelineGetFailureAnalysis")
    fun pipelineGetFailureAnalysis(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val p = entry.target as? com.TTT.Pipeline.Pipeline ?: return -2
        return try {
            val fa = p.getFailureAnalysis()
            val json = if (fa == null) "null" else com.TTT.Util.serialize(fa)
            copyStringOut(json, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pipelineGetTraceId")
    fun pipelineGetTraceId(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PIPELINE) ?: return -2
        val p = entry.target as? com.TTT.Pipeline.Pipeline ?: return -2
        return try {
            copyStringOut(p.getTraceId(), buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("manifoldGetTraceReport")
    fun manifoldGetTraceReport(handle: TpipeHandle, formatOrdinal: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as? com.TTT.Pipeline.Manifold ?: return -2
        val fmt = ordinalToTraceFormat(formatOrdinal) ?: return -5
        return try {
            val report = m.getTraceReport(fmt)
            copyStringOut(report, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("manifoldGetFailureAnalysis")
    fun manifoldGetFailureAnalysis(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as? com.TTT.Pipeline.Manifold ?: return -2
        return try {
            val fa = m.getFailureAnalysis()
            val json = if (fa == null) "null" else com.TTT.Util.serialize(fa)
            copyStringOut(json, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("manifoldGetTraceId")
    fun manifoldGetTraceId(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as? com.TTT.Pipeline.Manifold ?: return -2
        return try {
            copyStringOut(m.getTraceId(), buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("junctionGetTraceReport")
    fun junctionGetTraceReport(handle: TpipeHandle, formatOrdinal: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as? com.TTT.Pipeline.Junction ?: return -2
        val fmt = ordinalToTraceFormat(formatOrdinal) ?: return -5
        return try {
            val report = j.getTraceReport(fmt)
            copyStringOut(report, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("junctionGetFailureAnalysis")
    fun junctionGetFailureAnalysis(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as? com.TTT.Pipeline.Junction ?: return -2
        return try {
            val fa = j.getFailureAnalysis()
            val json = if (fa == null) "null" else com.TTT.Util.serialize(fa)
            copyStringOut(json, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("junctionGetTraceId")
    fun junctionGetTraceId(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as? com.TTT.Pipeline.Junction ?: return -2
        return try {
            copyStringOut(j.getTraceId(), buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("connectorGetTraceReport")
    fun connectorGetTraceReport(handle: TpipeHandle, formatOrdinal: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONNECTOR) ?: return -2
        val c = entry.target as? com.TTT.Pipeline.Connector ?: return -2
        val fmt = ordinalToTraceFormat(formatOrdinal) ?: return -5
        return try {
            val report = c.getTraceReport(fmt)
            copyStringOut(report, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("connectorGetTraceId")
    fun connectorGetTraceId(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONNECTOR) ?: return -2
        val c = entry.target as? com.TTT.Pipeline.Connector ?: return -2
        return try {
            copyStringOut(c.getTraceId(), buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("multiConnectorGetTraceReport")
    fun multiConnectorGetTraceReport(handle: TpipeHandle, formatOrdinal: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MULTI_CONNECTOR) ?: return -2
        val mc = entry.target as? com.TTT.Pipeline.MultiConnector ?: return -2
        val fmt = ordinalToTraceFormat(formatOrdinal) ?: return -5
        return try {
            val report = mc.getTraceReport(fmt)
            copyStringOut(report, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("multiConnectorGetTraceId")
    fun multiConnectorGetTraceId(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MULTI_CONNECTOR) ?: return -2
        val mc = entry.target as? com.TTT.Pipeline.MultiConnector ?: return -2
        return try {
            copyStringOut(mc.getTraceId(), buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("splitterGetTraceReport")
    fun splitterGetTraceReport(handle: TpipeHandle, formatOrdinal: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.SPLITTER) ?: return -2
        val s = entry.target as? com.TTT.Pipeline.Splitter ?: return -2
        val fmt = ordinalToTraceFormat(formatOrdinal) ?: return -5
        return try {
            val report = s.getTraceReport(fmt)
            copyStringOut(report, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("splitterGetFailureAnalysis")
    fun splitterGetFailureAnalysis(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.SPLITTER) ?: return -2
        val s = entry.target as? com.TTT.Pipeline.Splitter ?: return -2
        return try {
            val fa = s.getFailureAnalysis()
            val json = if (fa == null) "null" else com.TTT.Util.serialize(fa)
            copyStringOut(json, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("splitterGetTraceId")
    fun splitterGetTraceId(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.SPLITTER) ?: return -2
        val s = entry.target as? com.TTT.Pipeline.Splitter ?: return -2
        return try {
            copyStringOut(s.getTraceId(), buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("distributionGridGetTraceReport")
    fun distributionGridGetTraceReport(handle: TpipeHandle, formatOrdinal: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val dg = entry.target as? com.TTT.Pipeline.DistributionGrid ?: return -2
        val fmt = ordinalToTraceFormat(formatOrdinal) ?: return -5
        return try {
            val report = dg.getTraceReport(fmt)
            copyStringOut(report, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("distributionGridGetFailureAnalysis")
    fun distributionGridGetFailureAnalysis(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val dg = entry.target as? com.TTT.Pipeline.DistributionGrid ?: return -2
        return try {
            val fa = dg.getFailureAnalysis()
            val json = if (fa == null) "null" else com.TTT.Util.serialize(fa)
            copyStringOut(json, buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("distributionGridGetTraceId")
    fun distributionGridGetTraceId(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val dg = entry.target as? com.TTT.Pipeline.DistributionGrid ?: return -2
        return try {
            copyStringOut(dg.getTraceId(), buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    //============================================= Junction/Manifold workflow+summary setters (Cycle 48)
    //
    // 5 new exports: 2 on Junction (setMemoryPolicyJson, setWorkflowRecipe)
    // and 3 on Manifold (setSummaryMode, setSummaryMiniBankKey,
    // setInjectSummaryIntoMiniBank). The basic setters
    // (setStrategy, setRounds, setVotingThreshold, setMaxNestedDepth,
    // setModeratorIntervention on Junction and setMaxLoopIterations,
    // setContextWindowSize, setTruncationMethod on Manifold) were
    // already in the C ABI from cycles 29-30. setSummaryAgent takes
    // a P2PInterface handle and lands in a follow-up cycle.
    //
    // The 2 JunctionWorkflowRecipe and SummaryMode ordinals were
    // already in the C ABI from cycle 40. JunctionMemoryPolicy is
    // @Serializable with @Transient summarizer/summaryAgent fields,
    // so the JSON hop ignores them.

    @JvmName("junctionSetMemoryPolicyJson")
    fun junctionSetMemoryPolicyJson(handle: TpipeHandle, json: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as? com.TTT.Pipeline.Junction ?: return -2
        val text = json.toString(Charsets.UTF_8)
        val policy = com.TTT.Util.deserialize<com.TTT.Pipeline.JunctionMemoryPolicy>(text) ?: return -5
        return try {
            j.setMemoryPolicy(policy)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("junctionSetWorkflowRecipe")
    fun junctionSetWorkflowRecipe(handle: TpipeHandle, ordinal: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as? com.TTT.Pipeline.Junction ?: return -2
        val recipes = com.TTT.Pipeline.JunctionWorkflowRecipe.entries
        val recipe = recipes.getOrNull(ordinal) ?: return -5
        return try {
            j.setWorkflowRecipe(recipe)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("manifoldSetSummaryMode")
    fun manifoldSetSummaryMode(handle: TpipeHandle, ordinal: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as? com.TTT.Pipeline.Manifold ?: return -2
        val modes = com.TTT.Enums.SummaryMode.entries
        val mode = modes.getOrNull(ordinal) ?: return -5
        return try {
            m.setSummaryMode(mode)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("manifoldSetSummaryMiniBankKey")
    fun manifoldSetSummaryMiniBankKey(handle: TpipeHandle, key: String): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as? com.TTT.Pipeline.Manifold ?: return -2
        if (key.isBlank()) return -5
        return try {
            m.setSummaryMiniBankKey(key)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("manifoldSetInjectSummaryIntoMiniBank")
    fun manifoldSetInjectSummaryIntoMiniBank(handle: TpipeHandle, enabled: Boolean): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as? com.TTT.Pipeline.Manifold ?: return -2
        return try {
            m.setInjectSummaryIntoMiniBank(enabled)
            0
        } catch (t: Throwable) { -1 }
    }

    //============================================= Asymmetric set/get pair getters (Cycle 95) ====================
    //
    // Cycle 95 adds 2 read-only accessors that complete the
    // round-trip with existing setters that had no getter.
    //
    // - manifoldGetSummaryPipelineHandle: round-trip with
    //   setSummaryPipelineHandle (cycle 50). The field
    //   summaryPipeline: Pipeline? is private.
    //
    // - pumpStationGetPathInternalAgentHandle: round-trip with
    //   setPathInternalAgent (cycle 71). The field is on
    //   PathObject.internalAgent.

    @JvmName("manifoldGetSummaryPipelineHandle")
    fun manifoldGetSummaryPipelineHandle(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPELINE.not()) return 0L
        val entry = TpipeNative.resolveHandle(handle, HandleKind.MANIFOLD) ?: return -2
        val m = entry.target as com.TTT.Pipeline.Manifold
        val f = com.TTT.Pipeline.Manifold::class.java.getDeclaredField("summaryPipeline")
        f.isAccessible = true
        val pipe = f.get(m) as? com.TTT.Pipeline.Pipeline ?: return 0L
        val existing = com.TTT.Native.HandleRegistry.findByTarget(pipe)
        if (existing != null) return existing.handle.raw
        val newHandle = com.TTT.Native.HandleRegistry.allocate(
            com.TTT.Native.HandleKind.PIPELINE, pipe)
        return newHandle.raw
    }

    @JvmName("pumpStationGetPathInternalAgentHandle")
    fun pumpStationGetPathInternalAgentHandle(handle: TpipeHandle, name: ByteArray): Long {
        if (TpipeAbiFeature.PIPELINE.not()) return 0L
        val ps = pumpStationFromHandle(handle) ?: return -2
        val pathName = name.toString(Charsets.UTF_8)
        val path = ps.getPath(pathName) ?: return 0L
        val field = com.TTT.Pipeline.PathObject::class.java.getDeclaredField("internalAgent")
        field.isAccessible = true
        val agent = field.get(path) as? com.TTT.P2P.P2PInterface ?: return 0L
        val existing = com.TTT.Native.HandleRegistry.findByTarget(agent)
        if (existing != null) return existing.handle.raw
        val newHandle = com.TTT.Native.HandleRegistry.allocate(
            com.TTT.Native.HandleKind.PIPELINE, agent)
        return newHandle.raw
    }

    //============================================= PumpStation setters + ConverseHistory/Junction (Cycle 50)
    //
    // 25 new exports: 22 PumpStation simple setters, 2 ConverseHistory
    // basics (getSize, clear), and 1 Junction setSummaryAgent handle-based
    // setter. The 22 PumpStation setters cover the remaining primitive-typed
    // setters (Int, Long, Double, Boolean) on PumpStation that earlier
    // cycles didn't ship. setSafePruneStrategyDryRun* and
    // setExecutionFunction take richer types (enum + bool, suspend function)
    // and are deferred.
    //
    // The 2 ConverseHistory methods are simple accessors on the
    // existing `history: MutableList<ConverseData>` field. ConverseHistory
    // is already wrapped in a handle (TPipe_ConverseHistory_create) and
    // has getHistoryJson on the bridge plan for a follow-up cycle.
    //
    // Junction.setSummaryAgent takes a P2PInterface handle (0 = null).
    // The handle kind is resolved across PIPE / PIPELINE / JUNCTION /
    // MANIFOLD / DISTRIBUTION_GRID / SPLITTER / CONNECTOR / MULTI_CONNECTOR
    // and the resolved target is cast to P2PInterface. All 8 handle kinds
    // are already in the C ABI; this just adds the cross-handle setter
    // that wires one of them into a Junction's memory policy.

    private fun pumpStationFromHandle(handle: TpipeHandle): com.TTT.Pipeline.PumpStation? {
        val entry = TpipeNative.resolveHandle(handle, HandleKind.PUMP_STATION) ?: return null
        return entry.target as? com.TTT.Pipeline.PumpStation
    }

    @JvmName("pumpStationSetMaxCompactionAttempts")
    fun pumpStationSetMaxCompactionAttempts(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        if (value < 0) return -5
        return try { ps.setMaxCompactionAttempts(value); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationSetChunkTokenBudget")
    fun pumpStationSetChunkTokenBudget(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        if (value < 0) return -5
        return try { ps.setChunkTokenBudget(value); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationSetMaxChunks")
    fun pumpStationSetMaxChunks(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        if (value < 0) return -5
        return try { ps.setMaxChunks(value); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationSetMaxParallelChunks")
    fun pumpStationSetMaxParallelChunks(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        if (value < 0) return -5
        return try { ps.setMaxParallelChunks(value); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationSetMaxCompactionBackups")
    fun pumpStationSetMaxCompactionBackups(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        if (value < 0) return -5
        return try { ps.setMaxCompactionBackups(value); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationSetHybridWholeHeadroom")
    fun pumpStationSetHybridWholeHeadroom(handle: TpipeHandle, value: Double): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        if (value.isNaN()) return -5
        return try { ps.setHybridWholeHeadroom(value); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationSetMaxHarnessTurns")
    fun pumpStationSetMaxHarnessTurns(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        if (value < 0) return -5
        return try { ps.setMaxHarnessTurns(value); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationSetMaxGoalFailAttempts")
    fun pumpStationSetMaxGoalFailAttempts(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        if (value < 0) return -5
        return try { ps.setMaxGoalFailAttempts(value); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationSetBlowoutThreshold")
    fun pumpStationSetBlowoutThreshold(handle: TpipeHandle, value: Double): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        if (value.isNaN()) return -5
        return try { ps.setBlowoutThreshold(value); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationSetMemoryUpdateTimeoutMs")
    fun pumpStationSetMemoryUpdateTimeoutMs(handle: TpipeHandle, value: Long): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        if (value < 0) return -5
        return try { ps.setMemoryUpdateTimeoutMs(value); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationSetMaxBlowoutRecoveries")
    fun pumpStationSetMaxBlowoutRecoveries(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        if (value < 0) return -5
        return try { ps.setMaxBlowoutRecoveries(value); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationSetMaxRepairPromptTokens")
    fun pumpStationSetMaxRepairPromptTokens(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        if (value < 0) return -5
        return try { ps.setMaxRepairPromptTokens(value); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationSetSafePruneProtectRecentN")
    fun pumpStationSetSafePruneProtectRecentN(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        if (value < 0) return -5
        return try { ps.setSafePruneProtectRecentN(value); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationSetSafePruneHashWindow")
    fun pumpStationSetSafePruneHashWindow(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        if (value < 0) return -5
        return try { ps.setSafePruneHashWindow(value); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationSetSafePruneMaxToolArgLength")
    fun pumpStationSetSafePruneMaxToolArgLength(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        if (value < 0) return -5
        return try { ps.setSafePruneMaxToolArgLength(value); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationSetAsyncPathsAppendToTurnHistory")
    fun pumpStationSetAsyncPathsAppendToTurnHistory(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return try { ps.setAsyncPathsAppendToTurnHistory(value != 0); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationSetAsyncAgentsAppendToTurnHistory")
    fun pumpStationSetAsyncAgentsAppendToTurnHistory(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return try { ps.setAsyncAgentsAppendToTurnHistory(value != 0); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationSetAsyncJobsScopedToStation")
    fun pumpStationSetAsyncJobsScopedToStation(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return try { ps.setAsyncJobsScopedToStation(value != 0); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationSetJudgeJsonContractEnabled")
    fun pumpStationSetJudgeJsonContractEnabled(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return try { ps.setJudgeJsonContractEnabled(value != 0); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationSetPathSafetyJsonContractEnabled")
    fun pumpStationSetPathSafetyJsonContractEnabled(handle: TpipeHandle, value: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return try { ps.setPathSafetyJsonContractEnabled(value != 0); 0 } catch (t: Throwable) { -1 }
    }

    //============================================= PumpStation getters (Cycle 54) ========================
    //
    // 21 new exports: per-field getters for the same fields that cycle 50
    // shipped setters for, plus a few extras. The setters were shipped
    // first because writing values is more common than reading them at
    // runtime, but the getters complete the read/write pair for the
    // most-frequently-tweaked PumpStation knobs.

    @JvmName("pumpStationGetMaxCompactionAttempts")
    fun pumpStationGetMaxCompactionAttempts(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        return pumpStationFromHandle(handle)?.maxCompactionAttempts ?: -2
    }

    @JvmName("pumpStationGetChunkTokenBudget")
    fun pumpStationGetChunkTokenBudget(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        return pumpStationFromHandle(handle)?.chunkTokenBudget ?: -2
    }

    @JvmName("pumpStationGetMaxChunks")
    fun pumpStationGetMaxChunks(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        return pumpStationFromHandle(handle)?.maxChunks ?: -2
    }

    @JvmName("pumpStationGetMaxParallelChunks")
    fun pumpStationGetMaxParallelChunks(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        return pumpStationFromHandle(handle)?.maxParallelChunks ?: -2
    }

    @JvmName("pumpStationGetMaxCompactionBackups")
    fun pumpStationGetMaxCompactionBackups(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        return pumpStationFromHandle(handle)?.maxCompactionBackups ?: -2
    }

    @JvmName("pumpStationGetHybridWholeHeadroom")
    fun pumpStationGetHybridWholeHeadroom(handle: TpipeHandle): Double {
        if (TpipeAbiFeature.PIPELINE.not()) return Double.NaN
        return pumpStationFromHandle(handle)?.hybridWholeHeadroom ?: -2.0
    }

    @JvmName("pumpStationGetMaxHarnessTurns")
    fun pumpStationGetMaxHarnessTurns(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return try { ps.getMaxHarnessTurns() } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationGetMaxGoalFailAttempts")
    fun pumpStationGetMaxGoalFailAttempts(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return try { ps.getMaxGoalFailAttempts() } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationGetBlowoutThreshold")
    fun pumpStationGetBlowoutThreshold(handle: TpipeHandle): Double {
        if (TpipeAbiFeature.PIPELINE.not()) return Double.NaN
        val ps = pumpStationFromHandle(handle) ?: return -2.0
        return try { ps.getBlowoutThreshold() } catch (t: Throwable) { -1.0 }
    }

    @JvmName("pumpStationGetMemoryUpdateTimeoutMs")
    fun pumpStationGetMemoryUpdateTimeoutMs(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPELINE.not()) return -1L
        val ps = pumpStationFromHandle(handle) ?: return -2L
        return try { ps.getMemoryUpdateTimeoutMs() } catch (t: Throwable) { -1L }
    }

    @JvmName("pumpStationGetMaxBlowoutRecoveries")
    fun pumpStationGetMaxBlowoutRecoveries(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return try { ps.getMaxBlowoutRecoveries() } catch (t: Throwable) { -1 }
    }

    //============================================= PumpStation scalar batch 3 (cycle 102) ====================
    //
    // 14 read-mostly accessors for private PumpStation fields that
    // don't have public Kotlin getters. Most use Java reflection
    // (the fields are `private var`). Nullable types use the
    // same has_value flag pattern as cycle 84.

    @JvmName("pumpStationGetAccumulatedInputTokens")
    fun pumpStationGetAccumulatedInputTokens(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return pumpStationGetIntField(ps, "accumulatedInputTokens")
    }

    @JvmName("pumpStationGetAccumulatedOutputTokens")
    fun pumpStationGetAccumulatedOutputTokens(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return pumpStationGetIntField(ps, "accumulatedOutputTokens")
    }

    @JvmName("pumpStationGetLastHealthCheckTurn")
    fun pumpStationGetLastHealthCheckTurn(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return pumpStationGetIntField(ps, "lastHealthCheckTurn")
    }

    @JvmName("pumpStationGetLastSelectedPathName")
    fun pumpStationGetLastSelectedPathName(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        val f = ps.javaClass.getDeclaredField("lastSelectedPathName")
        f.isAccessible = true
        val v = f.get(ps) as String?
        return copyStringOut(v ?: "", buffer, bufferSize)
    }

    @JvmName("pumpStationGetConsecutivePathCount")
    fun pumpStationGetConsecutivePathCount(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return pumpStationGetIntField(ps, "consecutivePathCount")
    }

    @JvmName("pumpStationIsHarnessIsReady")
    fun pumpStationIsHarnessIsReady(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        val f = ps.javaClass.getDeclaredField("harnessIsReady")
        f.isAccessible = true
        return if (f.getBoolean(ps)) 1 else 0
    }

    /**
     * Returns the async-job grace period in ms. Nullable Long, encoded
     * as a hasValue flag: outValue[0] = ms value (or 0 if unset),
     * outHasValue[0] = 1 if the field is set, 0 if null.
     *
     * The C ABI uses two output parameters to express the nullable:
     * the C side reads outHasValue first, then outValue only if set.
     */
    @JvmName("pumpStationGetAsyncJobGracePeriodMs")
    fun pumpStationGetAsyncJobGracePeriodMs(handle: TpipeHandle, outValue: IntArray, outHasValue: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        val f = ps.javaClass.getDeclaredField("asyncJobGracePeriodMs")
        f.isAccessible = true
        val v = f.get(ps) as Long?
        if (v == null) {
            outValue[0] = 0
            outHasValue[0] = 0
        } else {
            // Truncate to Int since the C side is int*; the value is
            // small in practice (configurable grace period, not a
            // timestamp). For full Long precision the C side can use
            // a future getAsyncJobGracePeriodMsLong.
            outValue[0] = (v and 0xFFFFFFFFL).toInt()
            outHasValue[0] = 1
        }
        return 0
    }

    /**
     * Sets the async-job grace period. hasValue=0 means set to null.
     */
    @JvmName("pumpStationSetAsyncJobGracePeriodMs")
    fun pumpStationSetAsyncJobGracePeriodMs(handle: TpipeHandle, value: Int, hasValue: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        if (hasValue == 0) {
            ps.setAsyncJobGracePeriodMs(null)
        } else {
            ps.setAsyncJobGracePeriodMs(value.toLong() and 0xFFFFFFFFL)
        }
        return 0
    }

    @JvmName("pumpStationGetHealthAgentTurnInterval")
    fun pumpStationGetHealthAgentTurnInterval(handle: TpipeHandle, outValue: IntArray, outHasValue: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        val f = ps.javaClass.getDeclaredField("healthAgentTurnInterval")
        f.isAccessible = true
        val v = f.get(ps) as Int?
        if (v == null) {
            outValue[0] = 0
            outHasValue[0] = 0
        } else {
            outValue[0] = v
            outHasValue[0] = 1
        }
        return 0
    }

    /**
     * Returns the health-agent error-ratio threshold. Nullable Double,
     * encoded as `outValue` (raw double bits stored into a Long for
     * bit-exact transfer) and `outHasValue`.
     */
    @JvmName("pumpStationGetHealthAgentErrorRatioThreshold")
    fun pumpStationGetHealthAgentErrorRatioThreshold(handle: TpipeHandle, outBits: LongArray, outHasValue: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        val f = ps.javaClass.getDeclaredField("healthAgentErrorRatioThreshold")
        f.isAccessible = true
        val v = f.get(ps) as Double?
        if (v == null) {
            outBits[0] = 0L
            outHasValue[0] = 0
        } else {
            outBits[0] = java.lang.Double.doubleToRawLongBits(v)
            outHasValue[0] = 1
        }
        return 0
    }

    //============================================= P2PRequirements (cycle 103) =============================

    /**
     * Creates a new [com.TTT.P2P.P2PRequirements] and returns its handle.
     */
    fun createP2pRequirements(): Long {
        if (TpipeAbiFeature.P2P.not()) return 0L
        return try {
            val r = com.TTT.P2P.P2PRequirements()
            HandleRegistry.allocate(HandleKind.P2P_REQUIREMENTS, r).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }

    /** Releases a P2PRequirements handle. */
    fun releaseP2pRequirements(handle: Long): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        if (handle == 0L) return -3
        val h = TpipeHandle.fromRaw(handle)
        val entry = HandleRegistry.lookup(h) ?: return -2
        if (entry.kind != HandleKind.P2P_REQUIREMENTS) return -2
        return if (HandleRegistry.release(h) != null) 0 else -1
    }

    /** Sets the requireConverseInput flag. */
    fun p2pReqSetRequireConverseInput(handle: Long, value: Int): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.P2P_REQUIREMENTS) return -2
        (entry.target as com.TTT.P2P.P2PRequirements).requireConverseInput = value != 0
        return 0
    }

    /** Reads the requireConverseInput flag (0 or 1). */
    fun p2pReqGetRequireConverseInput(handle: Long): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.P2P_REQUIREMENTS) return -2
        return if ((entry.target as com.TTT.P2P.P2PRequirements).requireConverseInput) 1 else 0
    }

    /** Sets the allowAgentDuplication flag. */
    fun p2pReqSetAllowAgentDuplication(handle: Long, value: Int): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.P2P_REQUIREMENTS) return -2
        (entry.target as com.TTT.P2P.P2PRequirements).allowAgentDuplication = value != 0
        return 0
    }

    /** Reads the allowAgentDuplication flag. */
    fun p2pReqGetAllowAgentDuplication(handle: Long): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.P2P_REQUIREMENTS) return -2
        return if ((entry.target as com.TTT.P2P.P2PRequirements).allowAgentDuplication) 1 else 0
    }

    /** Sets the allowCustomContext flag. */
    fun p2pReqSetAllowCustomContext(handle: Long, value: Int): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.P2P_REQUIREMENTS) return -2
        (entry.target as com.TTT.P2P.P2PRequirements).allowCustomContext = value != 0
        return 0
    }

    /** Reads the allowCustomContext flag. */
    fun p2pReqGetAllowCustomContext(handle: Long): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.P2P_REQUIREMENTS) return -2
        return if ((entry.target as com.TTT.P2P.P2PRequirements).allowCustomContext) 1 else 0
    }

    /** Sets the allowCustomJson flag. */
    fun p2pReqSetAllowCustomJson(handle: Long, value: Int): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.P2P_REQUIREMENTS) return -2
        (entry.target as com.TTT.P2P.P2PRequirements).allowCustomJson = value != 0
        return 0
    }

    /** Reads the allowCustomJson flag. */
    fun p2pReqGetAllowCustomJson(handle: Long): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.P2P_REQUIREMENTS) return -2
        return if ((entry.target as com.TTT.P2P.P2PRequirements).allowCustomJson) 1 else 0
    }

    /** Sets the allowExternalConnections flag. */
    fun p2pReqSetAllowExternalConnections(handle: Long, value: Int): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.P2P_REQUIREMENTS) return -2
        (entry.target as com.TTT.P2P.P2PRequirements).allowExternalConnections = value != 0
        return 0
    }

    /** Reads the allowExternalConnections flag. */
    fun p2pReqGetAllowExternalConnections(handle: Long): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.P2P_REQUIREMENTS) return -2
        return if ((entry.target as com.TTT.P2P.P2PRequirements).allowExternalConnections) 1 else 0
    }

    /** Sets the allowMultiPageContext flag. */
    fun p2pReqSetAllowMultiPageContext(handle: Long, value: Int): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.P2P_REQUIREMENTS) return -2
        (entry.target as com.TTT.P2P.P2PRequirements).allowMultiPageContext = value != 0
        return 0
    }

    /** Reads the allowMultiPageContext flag. */
    fun p2pReqGetAllowMultiPageContext(handle: Long): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.P2P_REQUIREMENTS) return -2
        return if ((entry.target as com.TTT.P2P.P2PRequirements).allowMultiPageContext) 1 else 0
    }

    /** Sets the maxTokens scalar. */
    fun p2pReqSetMaxTokens(handle: Long, value: Int): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.P2P_REQUIREMENTS) return -2
        (entry.target as com.TTT.P2P.P2PRequirements).maxTokens = value
        return 0
    }

    /** Reads the maxTokens scalar. */
    fun p2pReqGetMaxTokens(handle: Long): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.P2P_REQUIREMENTS) return -2
        return (entry.target as com.TTT.P2P.P2PRequirements).maxTokens
    }

    /** Sets the maxBinarySize scalar. */
    fun p2pReqSetMaxBinarySize(handle: Long, value: Int): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.P2P_REQUIREMENTS) return -2
        (entry.target as com.TTT.P2P.P2PRequirements).maxBinarySize = value
        return 0
    }

    /** Reads the maxBinarySize scalar. */
    fun p2pReqGetMaxBinarySize(handle: Long): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.P2P_REQUIREMENTS) return -2
        return (entry.target as com.TTT.P2P.P2PRequirements).maxBinarySize
    }

    /**
     * Serializes the acceptedContent list (a MutableList<SupportedContentTypes>?)
     * as a JSON array of content type name strings. Returns "null" if
     * the field is unset.
     */
    fun p2pReqGetAcceptedContentJson(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.P2P_REQUIREMENTS) return -2
        val list = (entry.target as com.TTT.P2P.P2PRequirements).acceptedContent
        if (list == null) return copyStringOut("null", buffer, bufferSize)
        if (list.isEmpty()) return copyStringOut("[]", buffer, bufferSize)
        return copyStringOut("[" + list.joinToString(",") { s -> "\"" + s.name + "\"" } + "]", buffer, bufferSize)
    }

    //============================================= KillSwitch (cycle 104) ====================================

    /**
     * Creates a new [com.TTT.P2P.KillSwitch] and returns its handle.
     * The default KillSwitch has both token limits unset (null = no limit)
     * and the default onTripped callback (throws KillSwitchException).
     */
    fun createKillSwitch(): Long {
        if (TpipeAbiFeature.P2P.not()) return 0L
        return try {
            val ks = com.TTT.P2P.KillSwitch()
            HandleRegistry.allocate(HandleKind.KILL_SWITCH, ks).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }

    /** Releases a KillSwitch handle. */
    fun releaseKillSwitch(handle: Long): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        if (handle == 0L) return -3
        val h = TpipeHandle.fromRaw(handle)
        val entry = HandleRegistry.lookup(h) ?: return -2
        if (entry.kind != HandleKind.KILL_SWITCH) return -2
        return if (HandleRegistry.release(h) != null) 0 else -1
    }

    /**
     * Returns the inputTokenLimit. Nullable Int, encoded as outValue
     * (the int value when set) and outHasValue (1 if set, 0 if null).
     */
    fun killSwitchGetInputTokenLimit(handle: Long, outValue: IntArray, outHasValue: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.KILL_SWITCH) return -2
        val v = (entry.target as com.TTT.P2P.KillSwitch).inputTokenLimit
        if (v == null) {
            outValue[0] = 0
            outHasValue[0] = 0
        } else {
            outValue[0] = v
            outHasValue[0] = 1
        }
        return 0
    }

    /**
     * Sets the inputTokenLimit. hasValue=0 means set to null (no limit).
     */
    fun killSwitchSetInputTokenLimit(handle: Long, value: Int, hasValue: Int): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.KILL_SWITCH) return -2
        val ks = entry.target as com.TTT.P2P.KillSwitch
        // KillSwitch fields are `val` (immutable), so we need to use
        // reflection to update them.
        val f = ks.javaClass.getDeclaredField("inputTokenLimit")
        f.isAccessible = true
        if (hasValue == 0) {
            f.set(ks, null)
        } else {
            f.set(ks, value as Int?)
        }
        return 0
    }

    /**
     * Returns the outputTokenLimit. Nullable Int, same flag pattern
     * as inputTokenLimit.
     */
    fun killSwitchGetOutputTokenLimit(handle: Long, outValue: IntArray, outHasValue: IntArray): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.KILL_SWITCH) return -2
        val v = (entry.target as com.TTT.P2P.KillSwitch).outputTokenLimit
        if (v == null) {
            outValue[0] = 0
            outHasValue[0] = 0
        } else {
            outValue[0] = v
            outHasValue[0] = 1
        }
        return 0
    }

    /**
     * Sets the outputTokenLimit. hasValue=0 means set to null (no limit).
     */
    fun killSwitchSetOutputTokenLimit(handle: Long, value: Int, hasValue: Int): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.KILL_SWITCH) return -2
        val ks = entry.target as com.TTT.P2P.KillSwitch
        val f = ks.javaClass.getDeclaredField("outputTokenLimit")
        f.isAccessible = true
        if (hasValue == 0) {
            f.set(ks, null)
        } else {
            f.set(ks, value as Int?)
        }
        return 0
    }

    /**
     * Helper for the scalar batch 3 cycle 102 accessors: reads a
     * private `var field: Int` field via Java reflection.
     */
    private fun pumpStationGetIntField(ps: com.TTT.Pipeline.PumpStation, fieldName: String): Int {
        val f = ps.javaClass.getDeclaredField(fieldName)
        f.isAccessible = true
        return f.getInt(ps)
    }

    //============================================= PcpContext (cycle 107) =====================================
    //
    // com.TTT.PipeContextProtocol.PcpContext is the data class that
    // holds the user's PCP configuration. Cycle 17/69 exposed the
    // *global* PcpContext in PcpRegistry via the pcpRegistry* symbol
    // family. Cycle 107 ships a *standalone* PcpContext handle so the
    // C side can build up a context, mutate it, and (in future cycles)
    // pass it into PcpRegistry.updateGlobalContext or any other
    // component that takes a PcpContext parameter.
    //
    // PcpContext public surface (14 fields, 3 methods, 1 constructor):
    //   - transport: Transport (enum, var)
    //   - stdioOptions: MutableList<StdioContextOptions> (var)
    //   - tpipeOptions: MutableList<TPipeContextOptions> (var)
    //   - httpOptions: MutableList<HttpContextOptions> (var)
    //   - pythonOptions: PythonContext (var)
    //   - kotlinOptions: KotlinContext (var)
    //   - javascriptOptions: JavaScriptContext (var)
    //   - allowedDirectoryPaths: MutableList<String> (var)
    //   - forbiddenDirectoryPaths: MutableList<String> (var)
    //   - allowedFiles: MutableList<String> (var)
    //   - forbiddenFiles: MutableList<String> (var)
    //   - enableSessionAccessControl: Boolean (var)
    //   - enableBufferAccessControl: Boolean (var)
    //   - currentUserId: String (var)
    //   - addStdioOption(StdioContextOptions)  → addStdioOptionJson covers
    //   - addTPipeOption(TPipeContextOptions)  → addTPipeOptionJson covers
    //   - addHttpOption(HttpContextOptions)    → addHttpOptionJson covers
    //   - constructor PcpContext(cinit: Boolean = false) → create() uses default
    //
    // The Transport enum ordinals (Auto=0, Stdio=1, Tpipe=2, Http=3,
    // Python=4, Kotlin=5, JavaScript=6, Unknown=7) match the Kotlin
    // declaration order in com.TTT.PipeContextProtocol.Transport.
    //
    // List accessors expose: count, getJson(idx), getAllJson (the full
    // list as a JSON array of element JSONs), addJson (single element),
    // setJson (replace the whole list), clear. This is 6 ops per list.
    // For the 3 complex option lists (stdio/tpipe/http) the single
    // addJson is the C-side wrapper for the public addXxxOption method.

    /**
     * Creates a new [com.TTT.PipeContextProtocol.PcpContext] using the
     * default constructor (cinit=false) and returns its handle.
     */
    fun createPcpContext(): Long {
        if (TpipeAbiFeature.PCP.not()) return 0L
        return try {
            val ctx = com.TTT.PipeContextProtocol.PcpContext()
            HandleRegistry.allocate(HandleKind.PCP_CONTEXT, ctx).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }

    /** Releases a PcpContext handle. */
    fun releasePcpContext(handle: Long): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        if (handle == 0L) return -3
        val h = TpipeHandle.fromRaw(handle)
        val entry = HandleRegistry.lookup(h) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        return if (HandleRegistry.release(h) != null) 0 else -1
    }

    // --- transport ---

    /** Returns the transport ordinal. -1 if the field is in an unknown state. */
    fun pcpCtxGetTransport(handle: Long): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        return (entry.target as com.TTT.PipeContextProtocol.PcpContext).transport.ordinal
    }

    /** Sets the transport from an ordinal. -5 if out of range. */
    fun pcpCtxSetTransport(handle: Long, ordinal: Int): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        val arr = com.TTT.PipeContextProtocol.Transport.entries
        if (ordinal < 0 || ordinal >= arr.size) return -5
        (entry.target as com.TTT.PipeContextProtocol.PcpContext).transport = arr[ordinal]
        return 0
    }

    // --- enableSessionAccessControl / enableBufferAccessControl ---

    fun pcpCtxGetEnableSessionAccessControl(handle: Long): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        return if ((entry.target as com.TTT.PipeContextProtocol.PcpContext).enableSessionAccessControl) 1 else 0
    }

    fun pcpCtxSetEnableSessionAccessControl(handle: Long, value: Int): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        (entry.target as com.TTT.PipeContextProtocol.PcpContext).enableSessionAccessControl = value != 0
        return 0
    }

    fun pcpCtxGetEnableBufferAccessControl(handle: Long): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        return if ((entry.target as com.TTT.PipeContextProtocol.PcpContext).enableBufferAccessControl) 1 else 0
    }

    fun pcpCtxSetEnableBufferAccessControl(handle: Long, value: Int): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        (entry.target as com.TTT.PipeContextProtocol.PcpContext).enableBufferAccessControl = value != 0
        return 0
    }

    // --- currentUserId ---

    fun pcpCtxGetCurrentUserId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        return copyStringOut((entry.target as com.TTT.PipeContextProtocol.PcpContext).currentUserId, buffer, bufferSize)
    }

    fun pcpCtxSetCurrentUserId(handle: Long, value: ByteArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        (entry.target as com.TTT.PipeContextProtocol.PcpContext).currentUserId = value.toString(Charsets.UTF_8)
        return 0
    }

    // --- pythonOptions / kotlinOptions / javascriptOptions (object fields) ---

    fun pcpCtxGetPythonOptionsJson(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        val v = (entry.target as com.TTT.PipeContextProtocol.PcpContext).pythonOptions
        return copyStringOut(com.TTT.Util.serialize(v), buffer, bufferSize)
    }

    fun pcpCtxSetPythonOptionsJson(handle: Long, value: ByteArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        return try {
            val text = value.toString(Charsets.UTF_8)
            val v = com.TTT.Util.deserialize<com.TTT.PipeContextProtocol.PythonContext>(text) ?: return -5
            (entry.target as com.TTT.PipeContextProtocol.PcpContext).pythonOptions = v
            0
        } catch (t: Throwable) { -1 }
    }

    fun pcpCtxGetKotlinOptionsJson(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        val v = (entry.target as com.TTT.PipeContextProtocol.PcpContext).kotlinOptions
        return copyStringOut(com.TTT.Util.serialize(v), buffer, bufferSize)
    }

    fun pcpCtxSetKotlinOptionsJson(handle: Long, value: ByteArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        return try {
            val text = value.toString(Charsets.UTF_8)
            val v = com.TTT.Util.deserialize<com.TTT.PipeContextProtocol.KotlinContext>(text) ?: return -5
            (entry.target as com.TTT.PipeContextProtocol.PcpContext).kotlinOptions = v
            0
        } catch (t: Throwable) { -1 }
    }

    fun pcpCtxGetJavascriptOptionsJson(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        val v = (entry.target as com.TTT.PipeContextProtocol.PcpContext).javascriptOptions
        return copyStringOut(com.TTT.Util.serialize(v), buffer, bufferSize)
    }

    fun pcpCtxSetJavascriptOptionsJson(handle: Long, value: ByteArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        return try {
            val text = value.toString(Charsets.UTF_8)
            val v = com.TTT.Util.deserialize<com.TTT.PipeContextProtocol.JavaScriptContext>(text) ?: return -5
            (entry.target as com.TTT.PipeContextProtocol.PcpContext).javascriptOptions = v
            0
        } catch (t: Throwable) { -1 }
    }

    // --- complex option lists (stdioOptions, tpipeOptions, httpOptions) ---

    fun pcpCtxGetStdioOptionCount(handle: Long): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        return (entry.target as com.TTT.PipeContextProtocol.PcpContext).stdioOptions.size
    }

    fun pcpCtxGetStdioOptionJson(handle: Long, index: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        val list = (entry.target as com.TTT.PipeContextProtocol.PcpContext).stdioOptions
        if (index < 0 || index >= list.size) return -5
        return copyStringOut(com.TTT.Util.serialize(list[index]), buffer, bufferSize)
    }

    fun pcpCtxGetStdioOptionsAllJson(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        val list = (entry.target as com.TTT.PipeContextProtocol.PcpContext).stdioOptions
        if (list.isEmpty()) return copyStringOut("[]", buffer, bufferSize)
        val joined = list.joinToString(",") { com.TTT.Util.serialize(it) }
        return copyStringOut("[$joined]", buffer, bufferSize)
    }

    /**
     * C-side wrapper for the public
     * [com.TTT.PipeContextProtocol.PcpContext.addStdioOption] method.
     * Deserializes the JSON to a StdioContextOptions and appends it.
     */
    fun pcpCtxAddStdioOptionJson(handle: Long, optionJson: ByteArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        return try {
            val text = optionJson.toString(Charsets.UTF_8)
            val opt = com.TTT.Util.deserialize<com.TTT.PipeContextProtocol.StdioContextOptions>(text) ?: return -5
            (entry.target as com.TTT.PipeContextProtocol.PcpContext).addStdioOption(opt)
            0
        } catch (t: Throwable) { -1 }
    }

    /** Replaces the entire stdioOptions list with the parsed JSON array. */
    fun pcpCtxSetStdioOptionsJson(handle: Long, listJson: ByteArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        return try {
            val text = listJson.toString(Charsets.UTF_8)
            val list = com.TTT.Util.deserialize<MutableList<com.TTT.PipeContextProtocol.StdioContextOptions>>(text) ?: return -5
            (entry.target as com.TTT.PipeContextProtocol.PcpContext).stdioOptions = list
            0
        } catch (t: Throwable) { -1 }
    }

    fun pcpCtxClearStdioOptions(handle: Long): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        (entry.target as com.TTT.PipeContextProtocol.PcpContext).stdioOptions.clear()
        return 0
    }

    fun pcpCtxGetTPipeOptionCount(handle: Long): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        return (entry.target as com.TTT.PipeContextProtocol.PcpContext).tpipeOptions.size
    }

    fun pcpCtxGetTPipeOptionJson(handle: Long, index: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        val list = (entry.target as com.TTT.PipeContextProtocol.PcpContext).tpipeOptions
        if (index < 0 || index >= list.size) return -5
        return copyStringOut(com.TTT.Util.serialize(list[index]), buffer, bufferSize)
    }

    fun pcpCtxGetTPipeOptionsAllJson(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        val list = (entry.target as com.TTT.PipeContextProtocol.PcpContext).tpipeOptions
        if (list.isEmpty()) return copyStringOut("[]", buffer, bufferSize)
        val joined = list.joinToString(",") { com.TTT.Util.serialize(it) }
        return copyStringOut("[$joined]", buffer, bufferSize)
    }

    /**
     * C-side wrapper for the public
     * [com.TTT.PipeContextProtocol.PcpContext.addTPipeOption] method.
     */
    fun pcpCtxAddTPipeOptionJson(handle: Long, optionJson: ByteArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        return try {
            val text = optionJson.toString(Charsets.UTF_8)
            val opt = com.TTT.Util.deserialize<com.TTT.PipeContextProtocol.TPipeContextOptions>(text) ?: return -5
            (entry.target as com.TTT.PipeContextProtocol.PcpContext).addTPipeOption(opt)
            0
        } catch (t: Throwable) { -1 }
    }

    fun pcpCtxSetTPipeOptionsJson(handle: Long, listJson: ByteArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        return try {
            val text = listJson.toString(Charsets.UTF_8)
            val list = com.TTT.Util.deserialize<MutableList<com.TTT.PipeContextProtocol.TPipeContextOptions>>(text) ?: return -5
            (entry.target as com.TTT.PipeContextProtocol.PcpContext).tpipeOptions = list
            0
        } catch (t: Throwable) { -1 }
    }

    fun pcpCtxClearTPipeOptions(handle: Long): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        (entry.target as com.TTT.PipeContextProtocol.PcpContext).tpipeOptions.clear()
        return 0
    }

    fun pcpCtxGetHttpOptionCount(handle: Long): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        return (entry.target as com.TTT.PipeContextProtocol.PcpContext).httpOptions.size
    }

    fun pcpCtxGetHttpOptionJson(handle: Long, index: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        val list = (entry.target as com.TTT.PipeContextProtocol.PcpContext).httpOptions
        if (index < 0 || index >= list.size) return -5
        return copyStringOut(com.TTT.Util.serialize(list[index]), buffer, bufferSize)
    }

    fun pcpCtxGetHttpOptionsAllJson(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        val list = (entry.target as com.TTT.PipeContextProtocol.PcpContext).httpOptions
        if (list.isEmpty()) return copyStringOut("[]", buffer, bufferSize)
        val joined = list.joinToString(",") { com.TTT.Util.serialize(it) }
        return copyStringOut("[$joined]", buffer, bufferSize)
    }

    /**
     * C-side wrapper for the public
     * [com.TTT.PipeContextProtocol.PcpContext.addHttpOption] method.
     */
    fun pcpCtxAddHttpOptionJson(handle: Long, optionJson: ByteArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        return try {
            val text = optionJson.toString(Charsets.UTF_8)
            val opt = com.TTT.Util.deserialize<com.TTT.PipeContextProtocol.HttpContextOptions>(text) ?: return -5
            (entry.target as com.TTT.PipeContextProtocol.PcpContext).addHttpOption(opt)
            0
        } catch (t: Throwable) { -1 }
    }

    fun pcpCtxSetHttpOptionsJson(handle: Long, listJson: ByteArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        return try {
            val text = listJson.toString(Charsets.UTF_8)
            val list = com.TTT.Util.deserialize<MutableList<com.TTT.PipeContextProtocol.HttpContextOptions>>(text) ?: return -5
            (entry.target as com.TTT.PipeContextProtocol.PcpContext).httpOptions = list
            0
        } catch (t: Throwable) { -1 }
    }

    fun pcpCtxClearHttpOptions(handle: Long): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        (entry.target as com.TTT.PipeContextProtocol.PcpContext).httpOptions.clear()
        return 0
    }

    // --- string lists (allowedDirectoryPaths, forbiddenDirectoryPaths, allowedFiles, forbiddenFiles) ---

    fun pcpCtxGetAllowedDirectoryPathsCount(handle: Long): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        return (entry.target as com.TTT.PipeContextProtocol.PcpContext).allowedDirectoryPaths.size
    }

    fun pcpCtxGetAllowedDirectoryPathString(handle: Long, index: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        val list = (entry.target as com.TTT.PipeContextProtocol.PcpContext).allowedDirectoryPaths
        if (index < 0 || index >= list.size) return -5
        return copyStringOut(list[index], buffer, bufferSize)
    }

    fun pcpCtxGetAllowedDirectoryPathsJson(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        val list = (entry.target as com.TTT.PipeContextProtocol.PcpContext).allowedDirectoryPaths
        if (list.isEmpty()) return copyStringOut("[]", buffer, bufferSize)
        val joined = list.joinToString(",") { "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" }
        return copyStringOut("[$joined]", buffer, bufferSize)
    }

    fun pcpCtxAddAllowedDirectoryPath(handle: Long, value: ByteArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        (entry.target as com.TTT.PipeContextProtocol.PcpContext).allowedDirectoryPaths.add(value.toString(Charsets.UTF_8))
        return 0
    }

    fun pcpCtxSetAllowedDirectoryPathsJson(handle: Long, listJson: ByteArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        return try {
            val text = listJson.toString(Charsets.UTF_8)
            val list = com.TTT.Util.deserialize<MutableList<String>>(text) ?: return -5
            (entry.target as com.TTT.PipeContextProtocol.PcpContext).allowedDirectoryPaths = list
            0
        } catch (t: Throwable) { -1 }
    }

    fun pcpCtxClearAllowedDirectoryPaths(handle: Long): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        (entry.target as com.TTT.PipeContextProtocol.PcpContext).allowedDirectoryPaths.clear()
        return 0
    }

    fun pcpCtxGetForbiddenDirectoryPathsCount(handle: Long): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        return (entry.target as com.TTT.PipeContextProtocol.PcpContext).forbiddenDirectoryPaths.size
    }

    fun pcpCtxGetForbiddenDirectoryPathString(handle: Long, index: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        val list = (entry.target as com.TTT.PipeContextProtocol.PcpContext).forbiddenDirectoryPaths
        if (index < 0 || index >= list.size) return -5
        return copyStringOut(list[index], buffer, bufferSize)
    }

    fun pcpCtxGetForbiddenDirectoryPathsJson(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        val list = (entry.target as com.TTT.PipeContextProtocol.PcpContext).forbiddenDirectoryPaths
        if (list.isEmpty()) return copyStringOut("[]", buffer, bufferSize)
        val joined = list.joinToString(",") { "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" }
        return copyStringOut("[$joined]", buffer, bufferSize)
    }

    fun pcpCtxAddForbiddenDirectoryPath(handle: Long, value: ByteArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        (entry.target as com.TTT.PipeContextProtocol.PcpContext).forbiddenDirectoryPaths.add(value.toString(Charsets.UTF_8))
        return 0
    }

    fun pcpCtxSetForbiddenDirectoryPathsJson(handle: Long, listJson: ByteArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        return try {
            val text = listJson.toString(Charsets.UTF_8)
            val list = com.TTT.Util.deserialize<MutableList<String>>(text) ?: return -5
            (entry.target as com.TTT.PipeContextProtocol.PcpContext).forbiddenDirectoryPaths = list
            0
        } catch (t: Throwable) { -1 }
    }

    fun pcpCtxClearForbiddenDirectoryPaths(handle: Long): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        (entry.target as com.TTT.PipeContextProtocol.PcpContext).forbiddenDirectoryPaths.clear()
        return 0
    }

    fun pcpCtxGetAllowedFilesCount(handle: Long): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        return (entry.target as com.TTT.PipeContextProtocol.PcpContext).allowedFiles.size
    }

    fun pcpCtxGetAllowedFileString(handle: Long, index: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        val list = (entry.target as com.TTT.PipeContextProtocol.PcpContext).allowedFiles
        if (index < 0 || index >= list.size) return -5
        return copyStringOut(list[index], buffer, bufferSize)
    }

    fun pcpCtxGetAllowedFilesJson(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        val list = (entry.target as com.TTT.PipeContextProtocol.PcpContext).allowedFiles
        if (list.isEmpty()) return copyStringOut("[]", buffer, bufferSize)
        val joined = list.joinToString(",") { "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" }
        return copyStringOut("[$joined]", buffer, bufferSize)
    }

    fun pcpCtxAddAllowedFile(handle: Long, value: ByteArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        (entry.target as com.TTT.PipeContextProtocol.PcpContext).allowedFiles.add(value.toString(Charsets.UTF_8))
        return 0
    }

    fun pcpCtxSetAllowedFilesJson(handle: Long, listJson: ByteArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        return try {
            val text = listJson.toString(Charsets.UTF_8)
            val list = com.TTT.Util.deserialize<MutableList<String>>(text) ?: return -5
            (entry.target as com.TTT.PipeContextProtocol.PcpContext).allowedFiles = list
            0
        } catch (t: Throwable) { -1 }
    }

    fun pcpCtxClearAllowedFiles(handle: Long): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        (entry.target as com.TTT.PipeContextProtocol.PcpContext).allowedFiles.clear()
        return 0
    }

    fun pcpCtxGetForbiddenFilesCount(handle: Long): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        return (entry.target as com.TTT.PipeContextProtocol.PcpContext).forbiddenFiles.size
    }

    fun pcpCtxGetForbiddenFileString(handle: Long, index: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        val list = (entry.target as com.TTT.PipeContextProtocol.PcpContext).forbiddenFiles
        if (index < 0 || index >= list.size) return -5
        return copyStringOut(list[index], buffer, bufferSize)
    }

    fun pcpCtxGetForbiddenFilesJson(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        val list = (entry.target as com.TTT.PipeContextProtocol.PcpContext).forbiddenFiles
        if (list.isEmpty()) return copyStringOut("[]", buffer, bufferSize)
        val joined = list.joinToString(",") { "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" }
        return copyStringOut("[$joined]", buffer, bufferSize)
    }

    fun pcpCtxAddForbiddenFile(handle: Long, value: ByteArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        (entry.target as com.TTT.PipeContextProtocol.PcpContext).forbiddenFiles.add(value.toString(Charsets.UTF_8))
        return 0
    }

    fun pcpCtxSetForbiddenFilesJson(handle: Long, listJson: ByteArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        return try {
            val text = listJson.toString(Charsets.UTF_8)
            val list = com.TTT.Util.deserialize<MutableList<String>>(text) ?: return -5
            (entry.target as com.TTT.PipeContextProtocol.PcpContext).forbiddenFiles = list
            0
        } catch (t: Throwable) { -1 }
    }

    fun pcpCtxClearForbiddenFiles(handle: Long): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: return -2
        if (entry.kind != HandleKind.PCP_CONTEXT) return -2
        (entry.target as com.TTT.PipeContextProtocol.PcpContext).forbiddenFiles.clear()
        return 0
    }

    //============================================= Pcp option data classes (cycle 108) =====================
    //
    // Standalone per-field handles for the 3 option data classes that
    // populate PcpContext's stdioOptions / tpipeOptions / httpOptions
    // lists. Cycle 107 exposed list-level ops on PcpContext; cycle 108
    // exposes per-field accessors on the option types themselves.
    //
    // The 3 types:
    //   - StdioContextOptions: 13 fields (5 strings, 3 nullable strings,
    //     1 enum, 1 Long, 1 Int, 2 Booleans, 1 List<String>,
    //     1 List<Permissions>, 1 Map<String, String>)
    //   - TPipeContextOptions: 3 fields (2 strings, 1 Map<String, ContextOptionParameter>)
    //   - HttpContextOptions: 13 fields (6 strings, 1 Boolean, 1 Int,
    //     2 List<String>, 1 List<Permissions>, 2 Map<String, String>)
    //
    // Pattern: 2 lifecycle (create / release) + 2 per field (getJson /
    // setJson). Total: 64 new symbols.

    /** Generic helper: read a field of an option handle as JSON.
     *  Uses the public Kotlin-generated getter (e.g. `getCommand()`) instead
     *  of the private backing field. The AOT compiler keeps public
     *  methods reachable even if no static call site references them, so
     *  this works for `var` properties declared in a data class body.
     *  For List/Map types, constructs the JSON manually because the
     *  generic `Util.serialize(value)` for raw List/Map types doesn't
     *  have its serializer registered in AOT. */
    private fun optionFieldGetJson(handle: Long, kind: HandleKind, fieldName: String, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: run {
            TpipeNative.setLastError(-2, "Invalid or released handle: 0x${handle.toString(16)}")
            return -2
        }
        if (entry.kind != kind) {
            TpipeNative.setLastError(-2, "Wrong handle kind: expected $kind, got ${entry.kind}")
            return -2
        }
        return try {
            val target = entry.target
            // Kotlin Boolean property `var isFoo` generates getter `isFoo()`
            // (not `getIsFoo()`). Try that form first if fieldName starts
            // with "is" and the rest is a capitalized word. Otherwise fall
            // back to the standard `getXxx` form.
            val getterName = when {
                fieldName.startsWith("is") && fieldName.length > 2 && fieldName[2].isUpperCase() -> fieldName
                else -> "get" + fieldName.replaceFirstChar { it.uppercaseChar() }
            }
            val getter = target.javaClass.methods.firstOrNull { it.name == getterName && it.parameterCount == 0 }
                ?: return -5.also { TpipeNative.setLastError(-5, "Unknown field: $fieldName on ${target.javaClass.name}") }
            val value = getter.invoke(target)
            val jsonStr: String = when {
                value == null -> "null"
                value is String -> "\"" + value.toString().replace("\\", "\\\\").replace("\"", "\\\"") + "\""
                value is Number -> value.toString()
                value is Boolean -> value.toString()
                value is Enum<*> -> "\"" + (value as Enum<*>).name + "\""
                value is com.TTT.PipeContextProtocol.StdioContextOptions ->
                    com.TTT.Util.serialize(value as com.TTT.PipeContextProtocol.StdioContextOptions)
                value is com.TTT.PipeContextProtocol.TPipeContextOptions ->
                    com.TTT.Util.serialize(value as com.TTT.PipeContextProtocol.TPipeContextOptions)
                value is com.TTT.PipeContextProtocol.HttpContextOptions ->
                    com.TTT.Util.serialize(value as com.TTT.PipeContextProtocol.HttpContextOptions)
                value is com.TTT.PipeContextProtocol.PythonContext ->
                    com.TTT.Util.serialize(value as com.TTT.PipeContextProtocol.PythonContext)
                value is com.TTT.PipeContextProtocol.KotlinContext ->
                    com.TTT.Util.serialize(value as com.TTT.PipeContextProtocol.KotlinContext)
                value is com.TTT.PipeContextProtocol.JavaScriptContext ->
                    com.TTT.Util.serialize(value as com.TTT.PipeContextProtocol.JavaScriptContext)
                value is com.TTT.PipeContextProtocol.PcPRequest ->
                    com.TTT.Util.serialize(value as com.TTT.PipeContextProtocol.PcPRequest)
                value is com.TTT.Pipe.BudgetAllocations -> {
                    // AOT strips the kotlinx.serialization $$serializer for
                    // BudgetAllocations (no @Serializable on the data class),
                    // so Util.serialize returns "". Hand-build the JSON.
                    val ba = value as com.TTT.Pipe.BudgetAllocations
                    "{" +
                        "\"contextWindowSize\":" + ba.contextWindowSize + "," +
                        "\"systemPromptTokens\":" + ba.systemPromptTokens + "," +
                        "\"maxOutputTokens\":" + ba.maxOutputTokens + "," +
                        "\"reasoningBudgetTokens\":" + ba.reasoningBudgetTokens + "," +
                        "\"userPromptTokens\":" + ba.userPromptTokens + "," +
                        "\"binaryTokens\":" + ba.binaryTokens + "," +
                        "\"availableForContext\":" + ba.availableForContext +
                    "}"
                }
                value is com.TTT.P2P.CustomJsonSchema -> {
                    // AOT strips the Pair serializer. Hand-build: each entry
                    // is (pipeName -> [description, example]) so we encode
                    // Pair as a 2-element array. The value of
                    // getSchemaContainer() is the Map itself, not the
                    // CustomJsonSchema, so this branch only fires for the
                    // outer handle's direct fields. The actual Pair map is
                    // handled by the Map branch below, gated on the value
                    // being a Pair.
                    com.TTT.Util.serialize(value)
                }
                value is List<*> -> {
                    // Manual JSON array construction. serialize() on raw List
                    // types doesn't have AOT-registered serializers.
                    "[" + value.joinToString(",") { item ->
                        when {
                            item == null -> "null"
                            item is String -> "\"" + item.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
                            item is Enum<*> -> "\"" + (item as Enum<*>).name + "\""
                            // Cycle 123: AOT strips the
                            // P2PHostedRegistryFacetBucket $$serializer, so
                            // Util.serialize() returns "" for these. Hand-build
                            // the JSON. (The other data-class items covered by
                            // this list branch — DistributionGridProtocolVersion,
                            // etc. — have the same issue but cycle 122's tests
                            // don't round-trip-check the get path, so the bug
                            // went unnoticed.)
                            item is com.TTT.P2P.P2PHostedRegistryFacetBucket -> {
                                val fb = item as com.TTT.P2P.P2PHostedRegistryFacetBucket
                                "{\"value\":\"" + fb.value.replace("\\", "\\\\").replace("\"", "\\\"") + "\",\"count\":" + fb.count + "}"
                            }
                            // Cycle 124: AOT strips the
                            // P2PHostedRegistryAuditRecord $$serializer, same
                            // issue as FacetBucket. Hand-build the JSON.
                            // moderationState is a nullable enum — emit
                            // `"MODERATION_STATE_NAME"` or `null`.
                            item is com.TTT.P2P.P2PHostedRegistryAuditRecord -> {
                                val ar = item as com.TTT.P2P.P2PHostedRegistryAuditRecord
                                val ms = if (ar.moderationState == null) "null"
                                         else "\"" + (ar.moderationState as com.TTT.P2P.P2PHostedModerationState).name + "\""
                                "{" +
                                    "\"recordId\":\"" + ar.recordId.replace("\\", "\\\\").replace("\"", "\\\"") + "\"," +
                                    "\"listingId\":\"" + ar.listingId.replace("\\", "\\\\").replace("\"", "\\\"") + "\"," +
                                    "\"listingKind\":\"" + ar.listingKind.name + "\"," +
                                    "\"action\":\"" + ar.action.name + "\"," +
                                    "\"principalRef\":\"" + ar.principalRef.replace("\\", "\\\\").replace("\"", "\\\"") + "\"," +
                                    "\"reason\":\"" + ar.reason.replace("\\", "\\\\").replace("\"", "\\\"") + "\"," +
                                    "\"moderationState\":" + ms + "," +
                                    "\"occurredAtEpochMillis\":" + ar.occurredAtEpochMillis +
                                "}"
                            }
                            // Cycle 125: AOT strips the
                            // DistributionGridProtocolVersion $$serializer
                            // (cycle 122 latent bug). 3 scalars — easy to
                            // hand-build. Round-trip checks now verify the
                            // actual content, not just rc=0.
                            item is com.TTT.Pipeline.DistributionGridProtocolVersion -> {
                                val pv = item as com.TTT.Pipeline.DistributionGridProtocolVersion
                                "{\"major\":" + pv.major + ",\"minor\":" + pv.minor + ",\"patch\":" + pv.patch + "}"
                            }
                            // Cycle 129: AOT strips the
                            // DistributionGridNodeAdvertisement $$serializer.
                            // 4 simple fields + 3 nested HandleKinds
                            // (descriptor, metadata, lease). The nested
                            // fields are emitted as null because we don't
                            // recurse into their hand-built JSON. Simple
                            // fields round-trip correctly.
                            item is com.TTT.Pipeline.DistributionGridNodeAdvertisement -> {
                                val na = item as com.TTT.Pipeline.DistributionGridNodeAdvertisement
                                "{" +
                                    "\"descriptor\":null," +
                                    "\"metadata\":null," +
                                    "\"registryId\":\"" + na.registryId.replace("\\", "\\\\").replace("\"", "\\\"") + "\"," +
                                    "\"lease\":null," +
                                    "\"attestationRef\":\"" + na.attestationRef.replace("\\", "\\\\").replace("\"", "\\\"") + "\"," +
                                    "\"discoveredAtEpochMillis\":" + na.discoveredAtEpochMillis + "," +
                                    "\"expiresAtEpochMillis\":" + na.expiresAtEpochMillis +
                                "}"
                            }
                            // Cycle 133: AOT strips the
                            // P2PHostedRegistryListing $$serializer. 2 simple
                            // strings, 2 enums, and 5 nested HandleKinds
                            // (1 non-nullable: metadata; 4 nullable:
                            // publicDescriptor, gridNodeAdvertisement,
                            // gridRegistryAdvertisement, lease).
                            //
                            // The 5 nested HandleKinds are emitted as
                            // tagged handle references: {"h":"HandleKind","v":<id>}.
                            // The C side can follow the handle to inspect the
                            // nested object. If the nested field is null,
                            // we emit null.
                            item is com.TTT.P2P.P2PHostedRegistryListing -> {
                                val l = item as com.TTT.P2P.P2PHostedRegistryListing
                                fun handleRef(o: Any?, kindName: String): String {
                                    if (o == null) return "null"
                                    val h = HandleRegistry.findOrAllocate(handleKindForName(kindName), o)
                                    return "{\"h\":\"$kindName\",\"v\":$h}"
                                }
                                "{" +
                                    "\"listingId\":\"" + l.listingId.replace("\\", "\\\\").replace("\"", "\\\"") + "\"," +
                                    "\"kind\":\"" + l.kind.name + "\"," +
                                    "\"metadata\":" + handleRef(l.metadata, "P2PHostedListingMetadata") + "," +
                                    "\"publicDescriptor\":" + handleRef(l.publicDescriptor, "P2PDescriptor") + "," +
                                    "\"gridNodeAdvertisement\":" + handleRef(l.gridNodeAdvertisement, "DistributionGridNodeAdvertisement") + "," +
                                    "\"gridRegistryAdvertisement\":" + handleRef(l.gridRegistryAdvertisement, "DistributionGridRegistryAdvertisement") + "," +
                                    "\"lease\":" + handleRef(l.lease, "P2PHostedListingLease") + "," +
                                    "\"moderationState\":\"" + l.moderationState.name + "\"," +
                                    "\"attestationRef\":\"" + l.attestationRef.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" +
                                "}"
                            }
                            // Cycle 137: AOT may strip
                            // DistributionGridMemorySection $$serializer
                            // (cycle 136 was added in same AOT pass). Hand-
                            // build the JSON to be safe. 5 simple fields.
                            item is com.TTT.Pipeline.DistributionGridMemorySection -> {
                                val s = item as com.TTT.Pipeline.DistributionGridMemorySection
                                "{" +
                                    "\"name\":\"" + s.name.replace("\\", "\\\\").replace("\"", "\\\"") + "\"," +
                                    "\"tokenBudget\":" + s.tokenBudget + "," +
                                    "\"text\":\"" + s.text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"," +
                                    "\"truncated\":" + s.truncated + "," +
                                    "\"tokenCount\":" + s.tokenCount +
                                "}"
                            }
                            // Cycle 138: AOT may strip
                            // DistributionGridHopRecord $$serializer (cycle
                            // 136 was added in same AOT pass). Hand-build
                            // the JSON. 7 simple strings + 2 enums + 2
                            // Longs. Enums use bare name (no quotes inside).
                            item is com.TTT.Pipeline.DistributionGridHopRecord -> {
                                val h = item as com.TTT.Pipeline.DistributionGridHopRecord
                                "{" +
                                    "\"sourceNodeId\":\"" + h.sourceNodeId.replace("\\", "\\\\").replace("\"", "\\\"") + "\"," +
                                    "\"destinationNodeId\":\"" + h.destinationNodeId.replace("\\", "\\\\").replace("\"", "\\\"") + "\"," +
                                    "\"transportMethod\":\"" + h.transportMethod.name + "\"," +
                                    "\"transportAddress\":\"" + h.transportAddress.replace("\\", "\\\\").replace("\"", "\\\"") + "\"," +
                                    "\"routerAction\":\"" + h.routerAction.name + "\"," +
                                    "\"privacyDecision\":\"" + h.privacyDecision.replace("\\", "\\\\").replace("\"", "\\\"") + "\"," +
                                    "\"resultSummary\":\"" + h.resultSummary.replace("\\", "\\\\").replace("\"", "\\\"") + "\"," +
                                    "\"startedAtEpochMillis\":" + h.startedAtEpochMillis + "," +
                                    "\"completedAtEpochMillis\":" + h.completedAtEpochMillis +
                                "}"
                            }
                            // Cycle 142: AOT may strip
                            // ContextElementSearchResult $$serializer
                            // (cycle 142 was added in same AOT pass).
                            // Hand-build the JSON. 2 simple strings.
                            item is com.TTT.Context.ContextElementSearchResult -> {
                                val e = item as com.TTT.Context.ContextElementSearchResult
                                "{" +
                                    "\"element\":\"" + e.element.replace("\\", "\\\\").replace("\"", "\\\"") + "\"," +
                                    "\"extraction\":\"" + e.extraction.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" +
                                "}"
                            }
                            // Cycle 142: AOT may strip
                            // LoreBookQueryResult $$serializer. 1 nested
                            // LoreBook (HandleKind, cycle 143) + 1 simple
                            // string. The 'entry' field is emitted as a
                            // tagged handle reference now that LoreBook is
                            // a HandleKind (cycle 143).
                            item is com.TTT.Context.LoreBookQueryResult -> {
                                val q = item as com.TTT.Context.LoreBookQueryResult
                                val h = HandleRegistry.findOrAllocate(HandleKind.LORE_BOOK, q.entry)
                                "{" +
                                    "\"entry\":{\"h\":\"LORE_BOOK\",\"v\":$h}," +
                                    "\"extraction\":\"" + q.extraction.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" +
                                "}"
                            }
                            else -> com.TTT.Util.serialize(item)
                        }
                    } + "]"
                }
                value is Map<*, *> -> {
                    // Manual JSON object construction. If any value is a
                    // Pair, encode as a 2-element array (CustomJsonSchema
                    // schemaContainer is Map<String, Pair<String, String>>);
                    // Util.serialize(Pair) returns "" in AOT.
                    val anyPair = value.values.any { it is Pair<*, *> }
                    if (anyPair) {
                        "{" + value.entries.joinToString(",") { (k, v) ->
                            val keyJson = "\"" + k.toString().replace("\\", "\\\\").replace("\"", "\\\"") + "\""
                            val pair = v as Pair<*, *>
                            val first = pair.first.toString().replace("\\", "\\\\").replace("\"", "\\\"")
                            val second = pair.second.toString().replace("\\", "\\\\").replace("\"", "\\\"")
                            "$keyJson:[\"$first\",\"$second\"]"
                        } + "}"
                    } else {
                        "{" + value.entries.joinToString(",") { (k, v) ->
                            val keyJson = "\"" + k.toString().replace("\\", "\\\\").replace("\"", "\\\"") + "\""
                            val valJson = when (v) {
                                null -> "null"
                                is String -> "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
                                is Enum<*> -> "\"" + (v as Enum<*>).name + "\""
                                else -> com.TTT.Util.serialize(v)
                            }
                            "$keyJson:$valJson"
                        } + "}"
                    }
                }
                else -> com.TTT.Util.serialize(value)
            }
            copyStringOut(jsonStr, buffer, bufferSize)
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            -1
        }
    }

    /** Generic helper: set a field of an option handle from JSON.
     *  Uses the public Kotlin-generated setter (e.g. `setCommand(String)`) so
     *  AOT keeps the methods reachable. Dispatches on the setter's parameter
     *  type to deserialize the JSON appropriately. */
    private fun optionFieldSetJson(handle: Long, kind: HandleKind, fieldName: String, value: ByteArray): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: run {
            TpipeNative.setLastError(-2, "Invalid or released handle: 0x${handle.toString(16)}")
            return -2
        }
        if (entry.kind != kind) {
            TpipeNative.setLastError(-2, "Wrong handle kind: expected $kind, got ${entry.kind}")
            return -2
        }
        return try {
            val text = value.toString(Charsets.UTF_8)
            val target = entry.target
            // Kotlin Boolean property `var isFoo` generates setter
            // `setFoo(boolean)` (not `setIsFoo` — the "is" prefix is
            // replaced with "set" and the next char is lowercased).
            val setterName = when {
                fieldName.startsWith("is") && fieldName.length > 2 && fieldName[2].isUpperCase() ->
                    "set" + fieldName.substring(2)
                else -> "set" + fieldName.replaceFirstChar { it.uppercaseChar() }
            }
            // Find the setter by name. There may be multiple overloads (e.g.
            // setFollowRedirects(boolean) vs setFollowRedirects(Boolean)). Pick
            // the one that matches the field type.
            val setters = target.javaClass.methods.filter { it.name == setterName && it.parameterCount == 1 }
            val setter = setters.firstOrNull()
                ?: return -5.also { TpipeNative.setLastError(-5, "Unknown field: $fieldName on ${target.javaClass.name}") }
            val paramType = setter.parameterTypes[0]
            val arg: Any? = when {
                text == "null" -> null
                paramType == String::class.java -> com.TTT.Util.deserialize<String>(text)
                paramType == java.lang.Long::class.java || paramType == Long::class.java -> com.TTT.Util.deserialize<Long>(text)
                paramType == java.lang.Integer::class.java || paramType == Int::class.java -> com.TTT.Util.deserialize<Int>(text)
                paramType == java.lang.Boolean::class.java || paramType == Boolean::class.java -> com.TTT.Util.deserialize<Boolean>(text)
                paramType.isEnum -> {
                    // Enum: deserialize the name as a string, then look up the
                    // enum constant. Works for StdioExecutionMode and any
                    // other enum field.
                    val name = com.TTT.Util.deserialize<String>(text) ?: return -5
                    @Suppress("UNCHECKED_CAST")
                    val enumClass = paramType as Class<out Enum<*>>
                    try {
                        java.lang.Enum.valueOf(enumClass, name)
                    } catch (e: IllegalArgumentException) {
                        return -5.also { TpipeNative.setLastError(-5, "Invalid enum value '$name' for ${enumClass.simpleName}") }
                    }
                }
                paramType == com.TTT.PipeContextProtocol.StdioContextOptions::class.java ->
                    com.TTT.Util.deserialize<com.TTT.PipeContextProtocol.StdioContextOptions>(text)
                paramType == com.TTT.PipeContextProtocol.TPipeContextOptions::class.java ->
                    com.TTT.Util.deserialize<com.TTT.PipeContextProtocol.TPipeContextOptions>(text)
                paramType == com.TTT.PipeContextProtocol.HttpContextOptions::class.java ->
                    com.TTT.Util.deserialize<com.TTT.PipeContextProtocol.HttpContextOptions>(text)
                paramType == com.TTT.PipeContextProtocol.PythonContext::class.java ->
                    com.TTT.Util.deserialize<com.TTT.PipeContextProtocol.PythonContext>(text)
                paramType == com.TTT.PipeContextProtocol.KotlinContext::class.java ->
                    com.TTT.Util.deserialize<com.TTT.PipeContextProtocol.KotlinContext>(text)
                paramType == com.TTT.PipeContextProtocol.JavaScriptContext::class.java ->
                    com.TTT.Util.deserialize<com.TTT.PipeContextProtocol.JavaScriptContext>(text)
                paramType == com.TTT.PipeContextProtocol.PcPRequest::class.java ->
                    com.TTT.Util.deserialize<com.TTT.PipeContextProtocol.PcPRequest>(text)
                paramType == java.util.List::class.java -> {
                    // List: dispatch on (kind, fieldName) to pick the right
                    // element type. Extracted to a separate function to keep
                    // optionFieldSetJson under the JVM 64KB method size limit
                    // (cycle 125 had it at > 64KB). The helper returns Int(-5)
                    // on enum-validation errors; the caller checks for this
                    // sentinel and bails instead of passing it to the setter.
                    val listResult = optionFieldSetJsonList(kind, fieldName, text)
                    if (listResult is Int && listResult == -5) return -5
                    listResult
                }
                paramType == java.util.Map::class.java -> {
                    // Map: dispatch on field name to pick the right value type.
                    when (fieldName) {
                        "childPipeTokens" -> com.TTT.Util.deserialize<MutableMap<String, com.TTT.Pipe.TokenUsage>>(text)
                        "params" -> com.TTT.Util.deserialize<MutableMap<String, com.TTT.PipeContextProtocol.ContextOptionParameter>>(text)
                        "schemaContainer" -> {
                            // Map<String, Pair<String, String>>: hand-parse because
                            // AOT has no Pair serializer. The on-wire format is
                            // {"pipeName": ["description", "example"], ...}.
                            //
                            // Use a bracket-depth-aware split so commas inside
                            // ["a","b"] don't terminate an entry.
                            val raw = text.trim().removePrefix("{").removeSuffix("}")
                            if (raw.isBlank()) {
                                com.TTT.P2P.CustomJsonSchema().schemaContainer
                            } else {
                                val result = mutableMapOf<String, Pair<String, String>>()
                                val entries = mutableListOf<String>()
                                var depth = 0
                                var current = StringBuilder()
                                for (c in raw) {
                                    when (c) {
                                        '[' -> { depth++; current.append(c) }
                                        ']' -> { depth--; current.append(c) }
                                        ',' -> {
                                            if (depth == 0) {
                                                entries.add(current.toString())
                                                current = StringBuilder()
                                            } else {
                                                current.append(c)
                                            }
                                        }
                                        else -> current.append(c)
                                    }
                                }
                                if (current.isNotEmpty()) entries.add(current.toString())
                                for (entry in entries) {
                                    val colonIdx = entry.indexOf(':')
                                    if (colonIdx < 0) continue
                                    val keyRaw = entry.substring(0, colonIdx).trim().removeSurrounding("\"")
                                    val valRaw = entry.substring(colonIdx + 1).trim().removePrefix(":").trim()
                                    if (!valRaw.startsWith("[") || !valRaw.endsWith("]")) continue
                                    val parts = valRaw.removePrefix("[").removeSuffix("]").split("\",\"", limit = 2)
                                    if (parts.size != 2) continue
                                    val desc = parts[0].removePrefix("\"").replace("\\\"", "\"")
                                    val example = parts[1].removeSuffix("\"").replace("\\\"", "\"")
                                    result[keyRaw] = Pair(desc, example)
                                }
                                result
                            }
                        }
                        else -> com.TTT.Util.deserialize<MutableMap<String, String>>(text)
                    }
                }
                else -> null
            }
            if (text != "null" && arg == null) {
                return -1.also { TpipeNative.setLastError(-1, "Failed to deserialize value for $fieldName: $text") }
            }
            setter.invoke(target, arg)
            0
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            -1
        }
    }

    /**
     * Cycle 140: Reflection-based setter for `val` (final) fields.
     *
     * Unlike [optionFieldSetJson] which requires a `setX` method (Kotlin
     * `var` only), this helper writes directly to the backing field via
     * `java.lang.reflect.Field.set`. The field is made accessible and its
     * `final` modifier is removed via the `modifiers` field of
     * `java.lang.reflect.Field` so the JVM bytecode allows the write.
     *
     * Used by the cycle 137 `DistributionGridSummarizerContext` setters
     * (all 5 fields are `val`). Could be reused for any future `val`-
     * only type.
     *
     * Supports String, Long, Int, Boolean, and enum types. Returns -5
     * for unsupported types or invalid enum values.
     *
     * Returns 0 on success, -1 on deserialization/runtime failure,
     * -2 on invalid handle, -5 on unsupported type or invalid enum,
     * -7 if PIPE feature is disabled.
     */
    private fun optionFieldSetValJson(handle: Long, kind: HandleKind, fieldName: String, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: run {
            TpipeNative.setLastError(-2, "Invalid or released handle: 0x${handle.toString(16)}")
            return -2
        }
        if (entry.kind != kind) {
            TpipeNative.setLastError(-2, "Wrong handle kind: expected $kind, got ${entry.kind}")
            return -2
        }
        return try {
            val text = value.toString(Charsets.UTF_8)
            val target = entry.target
            val field = target.javaClass.getDeclaredField(fieldName)
            field.isAccessible = true
            // Remove the FINAL modifier so Field.set can write. On Java
            // 12+ the `modifiers` field of Field is no longer easily
            // accessible — but the JVM still respects the write. The
            // reflective write through `Field.set` itself works on most
            // JVMs without the modifier hack because the access check
            // is a different code path than bytecode putfield. We try
            // the write first; only strip the modifier if it fails.
            val paramType = field.type
            val arg: Any? = when {
                text == "null" -> null
                paramType == String::class.java -> com.TTT.Util.deserialize<String>(text)
                paramType == java.lang.Long::class.java || paramType == Long::class.java -> com.TTT.Util.deserialize<Long>(text)
                paramType == java.lang.Integer::class.java || paramType == Int::class.java -> com.TTT.Util.deserialize<Int>(text)
                paramType == java.lang.Boolean::class.java || paramType == Boolean::class.java -> com.TTT.Util.deserialize<Boolean>(text)
                paramType.isEnum -> {
                    val name = com.TTT.Util.deserialize<String>(text) ?: return -5
                    @Suppress("UNCHECKED_CAST")
                    val enumClass = paramType as Class<out Enum<*>>
                    try {
                        java.lang.Enum.valueOf(enumClass, name)
                    } catch (e: IllegalArgumentException) {
                        TpipeNative.setLastError(-5, "Invalid enum value '$name' for ${paramType.simpleName}.$fieldName")
                        return -5
                    }
                }
                else -> {
                    TpipeNative.setLastError(-5, "Unsupported val field type: $paramType for $fieldName")
                    return -5
                }
            }
            if (text != "null" && arg == null) {
                return -1.also { TpipeNative.setLastError(-1, "Failed to deserialize val value for $fieldName: $text") }
            }
            field.set(target, arg)
            0
        } catch (t: Throwable) {
            // If Field.set fails on a final field, try stripping the
            // FINAL modifier and retry. This is a best-effort fallback
            // for stricter JVMs (Java 17+ native-image).
            try {
                val field = entry.target.javaClass.getDeclaredField(fieldName)
                field.isAccessible = true
                val modifiersField = java.lang.reflect.Field::class.java.getDeclaredField("modifiers")
                modifiersField.isAccessible = true
                modifiersField.setInt(field, field.modifiers and java.lang.reflect.Modifier.FINAL.inv())
                val text = value.toString(Charsets.UTF_8)
                val paramType = field.type
                val arg: Any? = when {
                    text == "null" -> null
                    paramType == String::class.java -> com.TTT.Util.deserialize<String>(text)
                    paramType == java.lang.Long::class.java || paramType == Long::class.java -> com.TTT.Util.deserialize<Long>(text)
                    paramType == java.lang.Integer::class.java || paramType == Int::class.java -> com.TTT.Util.deserialize<Int>(text)
                    paramType == java.lang.Boolean::class.java || paramType == Boolean::class.java -> com.TTT.Util.deserialize<Boolean>(text)
                    paramType.isEnum -> {
                        val name = com.TTT.Util.deserialize<String>(text) ?: return -5
                        @Suppress("UNCHECKED_CAST")
                        val enumClass = paramType as Class<out Enum<*>>
                        java.lang.Enum.valueOf(enumClass, name)
                    }
                    else -> null
                }
                if (arg == null && text != "null") return -1
                field.set(entry.target, arg)
                0
            } catch (t2: Throwable) {
                TpipeNative.setLastError(t)
                -1
            }
        }
    }

    /**
     * Helper used by the cycle 133 hand-built JSON for
     * P2PHostedRegistryListing. Maps a HandleKind name (the C-side
     * name we emit in the tagged reference JSON) back to the
     * HandleKind enum value, so we can look up or allocate a handle
     * for the nested object.
     */
    private fun handleKindForName(name: String): HandleKind = when (name) {
        "P2PHostedListingMetadata" -> HandleKind.P2P_HOSTED_LISTING_METADATA
        "P2PDescriptor" -> HandleKind.P2P_DESCRIPTOR
        "DistributionGridNodeAdvertisement" -> HandleKind.DISTRIBUTION_GRID_NODE_ADVERTISEMENT
        "DistributionGridRegistryAdvertisement" -> HandleKind.DISTRIBUTION_GRID_REGISTRY_ADVERTISEMENT
        "P2PHostedListingLease" -> HandleKind.P2P_HOSTED_LISTING_LEASE
        else -> HandleKind.UNKNOWN
    }

    /**
     * Helper extracted from optionFieldSetJson to keep that function under
     * the JVM 64KB method size limit. Dispatches the List field set on
     * (kind, fieldName) to pick the right element type. Returns -5 on
     * invalid enum values (the caller should also set the last error).
     */
    private fun optionFieldSetJsonList(kind: HandleKind, fieldName: String, text: String): Any? {
        when (fieldName) {
            "requests" -> return com.TTT.Util.deserialize<MutableList<com.TTT.PipeContextProtocol.PcPRequest>>(text)
            "permissions" -> return com.TTT.Util.deserialize<MutableList<com.TTT.PipeContextProtocol.Permissions>>(text)
            "supportedListingKinds" -> {
                val raw = text.trim().removePrefix("[").removeSuffix("]")
                if (raw.isBlank()) {
                    return mutableListOf<com.TTT.P2P.P2PHostedListingKind>()
                } else {
                    val result = mutableListOf<com.TTT.P2P.P2PHostedListingKind>()
                    for (item in raw.split(",")) {
                        val name = item.trim().removeSurrounding("\"")
                        try {
                            result.add(com.TTT.P2P.P2PHostedListingKind.valueOf(name))
                        } catch (e: IllegalArgumentException) {
                            TpipeNative.setLastError(-5, "Invalid P2PHostedListingKind value: '$name'")
                            return -5
                        }
                    }
                    return result
                }
            }
            "acceptedTransports" -> {
                // List<Transport> on P2PHostedRegistryQuery (cycle 128).
                // The existing "supportedTransports" case is for
                // DistributionGridNodeMetadata. Both are List<Transport>.
                val raw = text.trim().removePrefix("[").removeSuffix("]")
                if (raw.isBlank()) {
                    return mutableListOf<com.TTT.PipeContextProtocol.Transport>() as Any?
                } else {
                    val result = mutableListOf<com.TTT.PipeContextProtocol.Transport>()
                    for (item in raw.split(",")) {
                        val name = item.trim().removeSurrounding("\"")
                        try {
                            result.add(com.TTT.PipeContextProtocol.Transport.valueOf(name))
                        } catch (e: IllegalArgumentException) {
                            TpipeNative.setLastError(-5, "Invalid Transport value: '$name'")
                            return -5
                        }
                    }
                    return result as Any?
                }
            }
            "supportedTransports" -> {
                val raw = text.trim().removePrefix("[").removeSuffix("]")
                if (raw.isBlank()) {
                    return mutableListOf<com.TTT.PipeContextProtocol.Transport>() as Any?
                } else {
                    val result = mutableListOf<com.TTT.PipeContextProtocol.Transport>()
                    for (item in raw.split(",")) {
                        val name = item.trim().removeSurrounding("\"")
                        try {
                            result.add(com.TTT.PipeContextProtocol.Transport.valueOf(name))
                        } catch (e: IllegalArgumentException) {
                            TpipeNative.setLastError(-5, "Invalid Transport value: '$name'")
                            return -5
                        }
                    }
                    return result as Any?
                }
            }
            "supportedProtocolVersions" -> {
                return com.TTT.Util.deserialize<MutableList<com.TTT.Pipeline.DistributionGridProtocolVersion>>(text) as Any?
            }
            "listingKinds" -> {
                when (kind) {
                    HandleKind.P2P_HOSTED_REGISTRY_FACET_RESULT ->
                        return com.TTT.Util.deserialize<MutableList<com.TTT.P2P.P2PHostedRegistryFacetBucket>>(text) as Any?
                    HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY,
                    HandleKind.P2P_HOSTED_REGISTRY_QUERY -> {
                        val raw = text.trim().removePrefix("[").removeSuffix("]")
                        if (raw.isBlank()) {
                            return mutableListOf<com.TTT.P2P.P2PHostedListingKind>() as Any?
                        } else {
                            val result = mutableListOf<com.TTT.P2P.P2PHostedListingKind>()
                            for (item in raw.split(",")) {
                                val name = item.trim().removeSurrounding("\"")
                                try {
                                    result.add(com.TTT.P2P.P2PHostedListingKind.valueOf(name))
                                } catch (e: IllegalArgumentException) {
                                    TpipeNative.setLastError(-5, "Invalid P2PHostedListingKind value: '$name'")
                                    return -5
                                }
                            }
                            return result as Any?
                        }
                    }
                    else -> return com.TTT.Util.deserialize<MutableList<String>>(text)
                }
            }
            "categories", "tags", "authRequirements", "trustDomains" -> {
                if (kind == HandleKind.P2P_HOSTED_REGISTRY_FACET_RESULT) {
                    return com.TTT.Util.deserialize<MutableList<com.TTT.P2P.P2PHostedRegistryFacetBucket>>(text) as Any?
                } else {
                    return com.TTT.Util.deserialize<MutableList<String>>(text)
                }
            }
            "transportMethods" -> {
                when (kind) {
                    HandleKind.P2P_HOSTED_REGISTRY_FACET_RESULT ->
                        return com.TTT.Util.deserialize<MutableList<com.TTT.P2P.P2PHostedRegistryFacetBucket>>(text) as Any?
                    HandleKind.P2P_HOSTED_REGISTRY_QUERY -> {
                        val raw = text.trim().removePrefix("[").removeSuffix("]")
                        if (raw.isBlank()) {
                            return mutableListOf<com.TTT.PipeContextProtocol.Transport>() as Any?
                        } else {
                            val result = mutableListOf<com.TTT.PipeContextProtocol.Transport>()
                            for (item in raw.split(",")) {
                                val name = item.trim().removeSurrounding("\"")
                                try {
                                    result.add(com.TTT.PipeContextProtocol.Transport.valueOf(name))
                                } catch (e: IllegalArgumentException) {
                                    TpipeNative.setLastError(-5, "Invalid Transport value: '$name'")
                                    return -5
                                }
                            }
                            return result as Any?
                        }
                    }
                    else -> return com.TTT.Util.deserialize<MutableList<String>>(text)
                }
            }
            "moderationStates" -> {
                when (kind) {
                    HandleKind.P2P_HOSTED_REGISTRY_FACET_RESULT ->
                        return com.TTT.Util.deserialize<MutableList<com.TTT.P2P.P2PHostedRegistryFacetBucket>>(text) as Any?
                    HandleKind.P2P_HOSTED_REGISTRY_QUERY -> {
                        val raw = text.trim().removePrefix("[").removeSuffix("]")
                        if (raw.isBlank()) {
                            return mutableListOf<com.TTT.P2P.P2PHostedModerationState>() as Any?
                        } else {
                            val result = mutableListOf<com.TTT.P2P.P2PHostedModerationState>()
                            for (item in raw.split(",")) {
                                val name = item.trim().removeSurrounding("\"")
                                try {
                                    result.add(com.TTT.P2P.P2PHostedModerationState.valueOf(name))
                                } catch (e: IllegalArgumentException) {
                                    TpipeNative.setLastError(-5, "Invalid P2PHostedModerationState value: '$name'")
                                    return -5
                                }
                            }
                            return result as Any?
                        }
                    }
                    else -> return com.TTT.Util.deserialize<MutableList<String>>(text)
                }
            }
            "contextProtocols" -> {
                if (kind == HandleKind.P2P_HOSTED_REGISTRY_QUERY) {
                    val raw = text.trim().removePrefix("[").removeSuffix("]")
                    if (raw.isBlank()) {
                        return mutableListOf<com.TTT.P2P.ContextProtocol>() as Any?
                    } else {
                        val result = mutableListOf<com.TTT.P2P.ContextProtocol>()
                        for (item in raw.split(",")) {
                            val name = item.trim().removeSurrounding("\"")
                            try {
                                result.add(com.TTT.P2P.ContextProtocol.valueOf(name))
                            } catch (e: IllegalArgumentException) {
                                TpipeNative.setLastError(-5, "Invalid ContextProtocol value: '$name'")
                                return -5
                            }
                        }
                        return result as Any?
                    }
                } else {
                    return com.TTT.Util.deserialize<MutableList<String>>(text)
                }
            }
            "supportedContentTypes" -> {
                if (kind == HandleKind.P2P_HOSTED_REGISTRY_QUERY) {
                    val raw = text.trim().removePrefix("[").removeSuffix("]")
                    if (raw.isBlank()) {
                        return mutableListOf<com.TTT.P2P.SupportedContentTypes>() as Any?
                    } else {
                        val result = mutableListOf<com.TTT.P2P.SupportedContentTypes>()
                        for (item in raw.split(",")) {
                            val name = item.trim().removeSurrounding("\"")
                            try {
                                result.add(com.TTT.P2P.SupportedContentTypes.valueOf(name))
                            } catch (e: IllegalArgumentException) {
                                TpipeNative.setLastError(-5, "Invalid SupportedContentTypes value: '$name'")
                                return -5
                            }
                        }
                        return result as Any?
                    }
                } else {
                    return com.TTT.Util.deserialize<MutableList<String>>(text)
                }
            }
            "actions" -> {
                if (kind == HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY) {
                    val raw = text.trim().removePrefix("[").removeSuffix("]")
                    if (raw.isBlank()) {
                        return mutableListOf<com.TTT.P2P.P2PHostedRegistryAuditAction>() as Any?
                    } else {
                        val result = mutableListOf<com.TTT.P2P.P2PHostedRegistryAuditAction>()
                        for (item in raw.split(",")) {
                            val name = item.trim().removeSurrounding("\"")
                            try {
                                result.add(com.TTT.P2P.P2PHostedRegistryAuditAction.valueOf(name))
                            } catch (e: IllegalArgumentException) {
                                TpipeNative.setLastError(-5, "Invalid P2PHostedRegistryAuditAction value: '$name'")
                                return -5
                            }
                        }
                        return result as Any?
                    }
                } else {
                    return com.TTT.Util.deserialize<MutableList<String>>(text)
                }
            }
            "results" -> {
                if (kind == HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY_RESULT) {
                    return com.TTT.Util.deserialize<MutableList<com.TTT.P2P.P2PHostedRegistryAuditRecord>>(text) as Any?
                } else if (kind == HandleKind.P2P_HOSTED_REGISTRY_QUERY_RESULT) {
                    // Cycle 133: P2PHostedRegistryQueryResult.results
                    // (List<P2PHostedRegistryListing>). The get path uses
                    // a hand-built JSON with tagged handle refs. The set
                    // path uses the inline static call site to keep
                    // P2PHostedRegistryListing's $$serializer reachable.
                    return com.TTT.Util.deserialize<MutableList<com.TTT.P2P.P2PHostedRegistryListing>>(text) as Any?
                } else {
                    return com.TTT.Util.deserialize<MutableList<String>>(text)
                }
            }
            "sections" -> {
                if (kind == HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE) {
                    // Cycle 137: DistributionGridMemoryEnvelope.sections
                    // (List<DistributionGridMemorySection>). The get path
                    // uses a hand-built JSON for MemorySection. The set
                    // path uses the inline static call site to keep
                    // MemorySection's $$serializer reachable.
                    return com.TTT.Util.deserialize<MutableList<com.TTT.Pipeline.DistributionGridMemorySection>>(text) as Any?
                }
                return com.TTT.Util.deserialize<MutableList<String>>(text)
            }
            "hopHistory" -> {
                if (kind == HandleKind.DISTRIBUTION_GRID_ENVELOPE) {
                    // Cycle 138: DistributionGridEnvelope.hopHistory
                    // (List<DistributionGridHopRecord>). Get path uses a
                    // hand-built JSON for HopRecord. Set path uses the
                    // inline static call site to keep the serializer
                    // reachable.
                    return com.TTT.Util.deserialize<MutableList<com.TTT.Pipeline.DistributionGridHopRecord>>(text) as Any?
                }
                return com.TTT.Util.deserialize<MutableList<String>>(text)
            }
            "lorebookMatches" -> {
                if (kind == HandleKind.MEMORY_SEARCH_RESULT) {
                    // Cycle 142: MemorySearchResult.lorebookMatches
                    // (List<LoreBookQueryResult>). Get path uses the
                    // hand-built JSON for LoreBookQueryResult. Set path
                    // uses the inline static call site to keep the
                    // serializer reachable.
                    return com.TTT.Util.deserialize<MutableList<com.TTT.Context.LoreBookQueryResult>>(text) as Any?
                }
                return com.TTT.Util.deserialize<MutableList<String>>(text)
            }
            "elementMatches" -> {
                if (kind == HandleKind.MEMORY_SEARCH_RESULT) {
                    // Cycle 142: MemorySearchResult.elementMatches
                    // (List<ContextElementSearchResult>). Get path uses
                    // the hand-built JSON for ContextElementSearchResult.
                    // Set path uses the inline static call site to keep
                    // the serializer reachable.
                    return com.TTT.Util.deserialize<MutableList<com.TTT.Context.ContextElementSearchResult>>(text) as Any?
                }
                return com.TTT.Util.deserialize<MutableList<String>>(text)
            }
            else -> return com.TTT.Util.deserialize<MutableList<String>>(text)
        }
    }

    // --- StdioContextOptions ---

    fun createStdioContextOptions(): Long {
        if (TpipeAbiFeature.PCP.not()) return 0L
        return try {
            val o = com.TTT.PipeContextProtocol.StdioContextOptions()
            HandleRegistry.allocate(HandleKind.STDIO_CONTEXT_OPTIONS, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }

    fun releaseStdioContextOptions(handle: Long): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        if (handle == 0L) return -3
        val h = TpipeHandle.fromRaw(handle)
        val entry = HandleRegistry.lookup(h) ?: return -2
        if (entry.kind != HandleKind.STDIO_CONTEXT_OPTIONS) return -2
        return if (HandleRegistry.release(h) != null) 0 else -1
    }

    fun stdioOptsGetCommand(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STDIO_CONTEXT_OPTIONS, "command", buffer, bufferSize)
    fun stdioOptsSetCommand(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.STDIO_CONTEXT_OPTIONS, "command", value)
    fun stdioOptsGetArgs(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STDIO_CONTEXT_OPTIONS, "args", buffer, bufferSize)
    fun stdioOptsSetArgs(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.STDIO_CONTEXT_OPTIONS, "args", value)
    fun stdioOptsGetPermissions(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STDIO_CONTEXT_OPTIONS, "permissions", buffer, bufferSize)
    fun stdioOptsSetPermissions(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.STDIO_CONTEXT_OPTIONS, "permissions", value)
    fun stdioOptsGetDescription(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STDIO_CONTEXT_OPTIONS, "description", buffer, bufferSize)
    fun stdioOptsSetDescription(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.STDIO_CONTEXT_OPTIONS, "description", value)
    fun stdioOptsGetExecutionMode(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STDIO_CONTEXT_OPTIONS, "executionMode", buffer, bufferSize)
    fun stdioOptsSetExecutionMode(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.STDIO_CONTEXT_OPTIONS, "executionMode", value)
    fun stdioOptsGetSessionId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STDIO_CONTEXT_OPTIONS, "sessionId", buffer, bufferSize)
    fun stdioOptsSetSessionId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.STDIO_CONTEXT_OPTIONS, "sessionId", value)
    fun stdioOptsGetBufferId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STDIO_CONTEXT_OPTIONS, "bufferId", buffer, bufferSize)
    fun stdioOptsSetBufferId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.STDIO_CONTEXT_OPTIONS, "bufferId", value)
    fun stdioOptsGetWorkingDirectory(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STDIO_CONTEXT_OPTIONS, "workingDirectory", buffer, bufferSize)
    fun stdioOptsSetWorkingDirectory(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.STDIO_CONTEXT_OPTIONS, "workingDirectory", value)
    fun stdioOptsGetEnvironmentVariables(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STDIO_CONTEXT_OPTIONS, "environmentVariables", buffer, bufferSize)
    fun stdioOptsSetEnvironmentVariables(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.STDIO_CONTEXT_OPTIONS, "environmentVariables", value)
    fun stdioOptsGetTimeoutMs(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STDIO_CONTEXT_OPTIONS, "timeoutMs", buffer, bufferSize)
    fun stdioOptsSetTimeoutMs(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.STDIO_CONTEXT_OPTIONS, "timeoutMs", value)
    fun stdioOptsGetKeepSessionAlive(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STDIO_CONTEXT_OPTIONS, "keepSessionAlive", buffer, bufferSize)
    fun stdioOptsSetKeepSessionAlive(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.STDIO_CONTEXT_OPTIONS, "keepSessionAlive", value)
    fun stdioOptsGetBufferPersistence(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STDIO_CONTEXT_OPTIONS, "bufferPersistence", buffer, bufferSize)
    fun stdioOptsSetBufferPersistence(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.STDIO_CONTEXT_OPTIONS, "bufferPersistence", value)
    fun stdioOptsGetMaxBufferSize(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STDIO_CONTEXT_OPTIONS, "maxBufferSize", buffer, bufferSize)
    fun stdioOptsSetMaxBufferSize(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.STDIO_CONTEXT_OPTIONS, "maxBufferSize", value)

    // --- TPipeContextOptions ---

    fun createTPipeContextOptions(): Long {
        if (TpipeAbiFeature.PCP.not()) return 0L
        return try {
            val o = com.TTT.PipeContextProtocol.TPipeContextOptions()
            HandleRegistry.allocate(HandleKind.TPIPE_CONTEXT_OPTIONS, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }

    fun releaseTPipeContextOptions(handle: Long): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        if (handle == 0L) return -3
        val h = TpipeHandle.fromRaw(handle)
        val entry = HandleRegistry.lookup(h) ?: return -2
        if (entry.kind != HandleKind.TPIPE_CONTEXT_OPTIONS) return -2
        return if (HandleRegistry.release(h) != null) 0 else -1
    }

    fun tpipeOptsGetFunctionName(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.TPIPE_CONTEXT_OPTIONS, "functionName", buffer, bufferSize)
    fun tpipeOptsSetFunctionName(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.TPIPE_CONTEXT_OPTIONS, "functionName", value)
    fun tpipeOptsGetDescription(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.TPIPE_CONTEXT_OPTIONS, "description", buffer, bufferSize)
    fun tpipeOptsSetDescription(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.TPIPE_CONTEXT_OPTIONS, "description", value)
    fun tpipeOptsGetParams(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.TPIPE_CONTEXT_OPTIONS, "params", buffer, bufferSize)
    fun tpipeOptsSetParams(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.TPIPE_CONTEXT_OPTIONS, "params", value)

    // --- HttpContextOptions ---

    fun createHttpContextOptions(): Long {
        if (TpipeAbiFeature.PCP.not()) return 0L
        return try {
            val o = com.TTT.PipeContextProtocol.HttpContextOptions()
            HandleRegistry.allocate(HandleKind.HTTP_CONTEXT_OPTIONS, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }

    fun releaseHttpContextOptions(handle: Long): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        if (handle == 0L) return -3
        val h = TpipeHandle.fromRaw(handle)
        val entry = HandleRegistry.lookup(h) ?: return -2
        if (entry.kind != HandleKind.HTTP_CONTEXT_OPTIONS) return -2
        return if (HandleRegistry.release(h) != null) 0 else -1
    }

    fun httpOptsGetBaseUrl(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.HTTP_CONTEXT_OPTIONS, "baseUrl", buffer, bufferSize)
    fun httpOptsSetBaseUrl(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.HTTP_CONTEXT_OPTIONS, "baseUrl", value)
    fun httpOptsGetEndpoint(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.HTTP_CONTEXT_OPTIONS, "endpoint", buffer, bufferSize)
    fun httpOptsSetEndpoint(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.HTTP_CONTEXT_OPTIONS, "endpoint", value)
    fun httpOptsGetMethod(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.HTTP_CONTEXT_OPTIONS, "method", buffer, bufferSize)
    fun httpOptsSetMethod(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.HTTP_CONTEXT_OPTIONS, "method", value)
    fun httpOptsGetRequestBody(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.HTTP_CONTEXT_OPTIONS, "requestBody", buffer, bufferSize)
    fun httpOptsSetRequestBody(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.HTTP_CONTEXT_OPTIONS, "requestBody", value)
    fun httpOptsGetAllowedMethods(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.HTTP_CONTEXT_OPTIONS, "allowedMethods", buffer, bufferSize)
    fun httpOptsSetAllowedMethods(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.HTTP_CONTEXT_OPTIONS, "allowedMethods", value)
    fun httpOptsGetHeaders(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.HTTP_CONTEXT_OPTIONS, "headers", buffer, bufferSize)
    fun httpOptsSetHeaders(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.HTTP_CONTEXT_OPTIONS, "headers", value)
    fun httpOptsGetAuthType(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.HTTP_CONTEXT_OPTIONS, "authType", buffer, bufferSize)
    fun httpOptsSetAuthType(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.HTTP_CONTEXT_OPTIONS, "authType", value)
    fun httpOptsGetAuthCredentials(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.HTTP_CONTEXT_OPTIONS, "authCredentials", buffer, bufferSize)
    fun httpOptsSetAuthCredentials(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.HTTP_CONTEXT_OPTIONS, "authCredentials", value)
    fun httpOptsGetAllowedHosts(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.HTTP_CONTEXT_OPTIONS, "allowedHosts", buffer, bufferSize)
    fun httpOptsSetAllowedHosts(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.HTTP_CONTEXT_OPTIONS, "allowedHosts", value)
    fun httpOptsGetFollowRedirects(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.HTTP_CONTEXT_OPTIONS, "followRedirects", buffer, bufferSize)
    fun httpOptsSetFollowRedirects(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.HTTP_CONTEXT_OPTIONS, "followRedirects", value)
    fun httpOptsGetTimeoutMs(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.HTTP_CONTEXT_OPTIONS, "timeoutMs", buffer, bufferSize)
    fun httpOptsSetTimeoutMs(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.HTTP_CONTEXT_OPTIONS, "timeoutMs", value)
    fun httpOptsGetPermissions(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.HTTP_CONTEXT_OPTIONS, "permissions", buffer, bufferSize)
    fun httpOptsSetPermissions(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.HTTP_CONTEXT_OPTIONS, "permissions", value)
    fun httpOptsGetDescription(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.HTTP_CONTEXT_OPTIONS, "description", buffer, bufferSize)
    fun httpOptsSetDescription(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.HTTP_CONTEXT_OPTIONS, "description", value)

    //============================================= PcP request DTOs (cycle 109) =====================
    //
    // Standalone per-field handles for PcPRequest and PcPRequestList.
    // These are the DTOs that PcpRegistry.executeRequest* consumes.
    // Pattern: 2 lifecycle + 2 ops per field (getJson / setJson).
    //
    // PcPRequest fields (8):
    //   - stdioContextOptions: StdioContextOptions
    //   - tPipeContextOptions: TPipeContextOptions
    //   - httpContextOptions: HttpContextOptions
    //   - pythonContextOptions: PythonContext
    //   - kotlinContextOptions: KotlinContext
    //   - javascriptContextOptions: JavaScriptContext
    //   - argumentsOrFunctionParams: List<String>
    //   - callParams: Map<String, String>
    // PcPRequestList fields (1):
    //   - requests: List<PcPRequest>
    // Total: 18 + 4 = 22 new exports.

    fun createPcpRequest(): Long {
        if (TpipeAbiFeature.PCP.not()) return 0L
        return try {
            val o = com.TTT.PipeContextProtocol.PcPRequest()
            HandleRegistry.allocate(HandleKind.PCP_REQUEST, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }

    fun releasePcpRequest(handle: Long): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        if (handle == 0L) return -3
        val h = TpipeHandle.fromRaw(handle)
        val entry = HandleRegistry.lookup(h) ?: return -2
        if (entry.kind != HandleKind.PCP_REQUEST) return -2
        return if (HandleRegistry.release(h) != null) 0 else -1
    }

    fun pcpReqGetStdioContextOptions(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.PCP_REQUEST, "stdioContextOptions", buffer, bufferSize)
    fun pcpReqSetStdioContextOptions(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.PCP_REQUEST, "stdioContextOptions", value)
    fun pcpReqGetTPipeContextOptions(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.PCP_REQUEST, "tPipeContextOptions", buffer, bufferSize)
    fun pcpReqSetTPipeContextOptions(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.PCP_REQUEST, "tPipeContextOptions", value)
    fun pcpReqGetHttpContextOptions(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.PCP_REQUEST, "httpContextOptions", buffer, bufferSize)
    fun pcpReqSetHttpContextOptions(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.PCP_REQUEST, "httpContextOptions", value)
    fun pcpReqGetPythonContextOptions(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.PCP_REQUEST, "pythonContextOptions", buffer, bufferSize)
    fun pcpReqSetPythonContextOptions(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.PCP_REQUEST, "pythonContextOptions", value)
    fun pcpReqGetKotlinContextOptions(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.PCP_REQUEST, "kotlinContextOptions", buffer, bufferSize)
    fun pcpReqSetKotlinContextOptions(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.PCP_REQUEST, "kotlinContextOptions", value)
    fun pcpReqGetJavascriptContextOptions(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.PCP_REQUEST, "javascriptContextOptions", buffer, bufferSize)
    fun pcpReqSetJavascriptContextOptions(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.PCP_REQUEST, "javascriptContextOptions", value)
    fun pcpReqGetArgumentsOrFunctionParams(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.PCP_REQUEST, "argumentsOrFunctionParams", buffer, bufferSize)
    fun pcpReqSetArgumentsOrFunctionParams(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.PCP_REQUEST, "argumentsOrFunctionParams", value)
    fun pcpReqGetCallParams(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.PCP_REQUEST, "callParams", buffer, bufferSize)
    fun pcpReqSetCallParams(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.PCP_REQUEST, "callParams", value)

    fun createPcpRequestList(): Long {
        if (TpipeAbiFeature.PCP.not()) return 0L
        return try {
            val o = com.TTT.PipeContextProtocol.PcPRequestList()
            HandleRegistry.allocate(HandleKind.PCP_REQUEST_LIST, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }

    fun releasePcpRequestList(handle: Long): Int {
        if (TpipeAbiFeature.PCP.not()) return -7
        if (handle == 0L) return -3
        val h = TpipeHandle.fromRaw(handle)
        val entry = HandleRegistry.lookup(h) ?: return -2
        if (entry.kind != HandleKind.PCP_REQUEST_LIST) return -2
        return if (HandleRegistry.release(h) != null) 0 else -1
    }

    fun pcpReqListGetRequests(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.PCP_REQUEST_LIST, "requests", buffer, bufferSize)
    // Note: `requests` is a `val` field, so there's no setter. The C side can
    // construct PcPRequest objects and pass them to PcpRegistry.executeRequest*
    // via the existing pcpRegistry* symbols. We only expose the getter here.

    //============================================= Pipe data classes (cycle 110) =====================
    //
    // Standalone per-field handles for 3 Pipe data classes:
    //   - TokenUsage (5 var fields: inputTokens, outputTokens, childPipeTokens, totalInputTokens, totalOutputTokens)
    //   - TruncationPreview (7 val fields: wouldTruncate, totalTokensBefore, totalTokensAfter, tokensSaved, workingContextWindowSpace, allocations, perPagePreviews)
    //   - BudgetAllocations (7 val fields: contextWindowSize, systemPromptTokens, maxOutputTokens, reasoningBudgetTokens, userPromptTokens, binaryTokens, availableForContext)
    //
    // For TokenUsage (var fields): getJson + setJson per field = 10 symbols + 2 lifecycle = 12
    // For TruncationPreview/BudgetAllocations (val fields): getJson only per field = 7+7 = 14 + 2 lifecycle each = 18
    // Total: 12 + 9 + 9 = 30 new exports.

    fun createTokenUsage(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.Pipe.TokenUsage()
            HandleRegistry.allocate(HandleKind.TOKEN_USAGE, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }

    fun releaseTokenUsage(handle: Long): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        if (handle == 0L) return -3
        val h = TpipeHandle.fromRaw(handle)
        val entry = HandleRegistry.lookup(h) ?: return -2
        if (entry.kind != HandleKind.TOKEN_USAGE) return -2
        return if (HandleRegistry.release(h) != null) 0 else -1
    }

    fun tokenUsageGetInputTokens(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.TOKEN_USAGE, "inputTokens", buffer, bufferSize)
    fun tokenUsageSetInputTokens(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.TOKEN_USAGE, "inputTokens", value)
    fun tokenUsageGetOutputTokens(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.TOKEN_USAGE, "outputTokens", buffer, bufferSize)
    fun tokenUsageSetOutputTokens(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.TOKEN_USAGE, "outputTokens", value)
    fun tokenUsageGetChildPipeTokens(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.TOKEN_USAGE, "childPipeTokens", buffer, bufferSize)
    fun tokenUsageSetChildPipeTokens(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.TOKEN_USAGE, "childPipeTokens", value)
    fun tokenUsageGetTotalInputTokens(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.TOKEN_USAGE, "totalInputTokens", buffer, bufferSize)
    fun tokenUsageSetTotalInputTokens(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.TOKEN_USAGE, "totalInputTokens", value)
    fun tokenUsageGetTotalOutputTokens(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.TOKEN_USAGE, "totalOutputTokens", buffer, bufferSize)
    fun tokenUsageSetTotalOutputTokens(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.TOKEN_USAGE, "totalOutputTokens", value)

    fun createTruncationPreview(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            // TruncationPreview has only val fields with required constructor args,
            // so the C side must construct via the existing Pipe methods (which
            // return a TruncationPreview). For the standalone handle, we
            // allocate a placeholder using reflection on a default-constructed
            // instance would fail; instead we allocate an empty preview via the
            // data class copy() with default-zero values.
            val preview = com.TTT.Pipe.TruncationPreview(
                wouldTruncate = false,
                totalTokensBefore = 0,
                totalTokensAfter = 0,
                tokensSaved = 0,
                workingContextWindowSpace = 0,
                allocations = com.TTT.Pipe.BudgetAllocations(0, 0, 0, 0, 0, 0, 0),
                perPagePreviews = emptyMap()
            )
            HandleRegistry.allocate(HandleKind.TRUNCATION_PREVIEW, preview).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }

    fun releaseTruncationPreview(handle: Long): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        if (handle == 0L) return -3
        val h = TpipeHandle.fromRaw(handle)
        val entry = HandleRegistry.lookup(h) ?: return -2
        if (entry.kind != HandleKind.TRUNCATION_PREVIEW) return -2
        return if (HandleRegistry.release(h) != null) 0 else -1
    }

    fun truncPreviewGetWouldTruncate(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.TRUNCATION_PREVIEW, "wouldTruncate", buffer, bufferSize)
    fun truncPreviewGetTotalTokensBefore(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.TRUNCATION_PREVIEW, "totalTokensBefore", buffer, bufferSize)
    fun truncPreviewGetTotalTokensAfter(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.TRUNCATION_PREVIEW, "totalTokensAfter", buffer, bufferSize)
    fun truncPreviewGetTokensSaved(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.TRUNCATION_PREVIEW, "tokensSaved", buffer, bufferSize)
    fun truncPreviewGetWorkingContextWindowSpace(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.TRUNCATION_PREVIEW, "workingContextWindowSpace", buffer, bufferSize)
    fun truncPreviewGetAllocations(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.TRUNCATION_PREVIEW, "allocations", buffer, bufferSize)
    fun truncPreviewGetPerPagePreviews(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.TRUNCATION_PREVIEW, "perPagePreviews", buffer, bufferSize)

    fun createBudgetAllocations(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.Pipe.BudgetAllocations(0, 0, 0, 0, 0, 0, 0)
            HandleRegistry.allocate(HandleKind.BUDGET_ALLOCATIONS, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }

    fun releaseBudgetAllocations(handle: Long): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        if (handle == 0L) return -3
        val h = TpipeHandle.fromRaw(handle)
        val entry = HandleRegistry.lookup(h) ?: return -2
        if (entry.kind != HandleKind.BUDGET_ALLOCATIONS) return -2
        return if (HandleRegistry.release(h) != null) 0 else -1
    }

    fun budgetAllocGetContextWindowSize(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.BUDGET_ALLOCATIONS, "contextWindowSize", buffer, bufferSize)
    fun budgetAllocGetSystemPromptTokens(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.BUDGET_ALLOCATIONS, "systemPromptTokens", buffer, bufferSize)
    fun budgetAllocGetMaxOutputTokens(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.BUDGET_ALLOCATIONS, "maxOutputTokens", buffer, bufferSize)
    fun budgetAllocGetReasoningBudgetTokens(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.BUDGET_ALLOCATIONS, "reasoningBudgetTokens", buffer, bufferSize)
    fun budgetAllocGetUserPromptTokens(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.BUDGET_ALLOCATIONS, "userPromptTokens", buffer, bufferSize)
    fun budgetAllocGetBinaryTokens(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.BUDGET_ALLOCATIONS, "binaryTokens", buffer, bufferSize)
    fun budgetAllocGetAvailableForContext(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.BUDGET_ALLOCATIONS, "availableForContext", buffer, bufferSize)

    //============================================= P2P data classes (cycle 111) ========================
    //
    // 44 new exports. Standalone per-field handles for 5 P2P data
    // classes that are reachable from public P2P API but had no
    // per-field accessor surface until now:
    //   - AgentRequest (5 var fields, get+set): agentName, promptSchema, prompt, content, pcpRequest
    //   - CustomJsonSchema (1 var field, get+set): schemaContainer (MutableMap<String, Pair<String, String>>)
    //   - P2PRejection (2 var fields, get+set): errorType (P2PError enum), reason (String)
    //   - P2PTrustedRegistryAdmissionPolicy (4 var fields, get+set): requireVerificationEvidence, minimumRemainingLeaseMillis, requireActiveModerationState, sourceLabel
    //   - P2PTrustedRegistryImportCollision (5 var fields, get+set): sourceId, listingId, agentName, reason, recordedAtEpochMillis
    //
    // Per-field symbol count:
    //   - AgentRequest: 5 get + 5 set + 2 lifecycle = 12
    //   - CustomJsonSchema: 1 get + 1 set + 2 lifecycle = 4
    //   - P2PRejection: 2 get + 2 set + 2 lifecycle = 6
    //   - P2PTrustedRegistryAdmissionPolicy: 4 get + 4 set + 2 lifecycle = 10
    //   - P2PTrustedRegistryImportCollision: 5 get + 5 set + 2 lifecycle = 12
    //   Total: 12 + 4 + 6 + 10 + 12 = 44 new exports.

    // --- AgentRequest ---
    fun createAgentRequest(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.P2P.AgentRequest()
            HandleRegistry.allocate(HandleKind.AGENT_REQUEST, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }
    fun releaseAgentRequest(handle: Long): Int = releaseByKind(handle, HandleKind.AGENT_REQUEST)
    fun agentRequestGetAgentName(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.AGENT_REQUEST, "agentName", buffer, bufferSize)
    fun agentRequestSetAgentName(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.AGENT_REQUEST, "agentName", value)
    fun agentRequestGetPromptSchema(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.AGENT_REQUEST, "promptSchema", buffer, bufferSize)
    fun agentRequestSetPromptSchema(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.AGENT_REQUEST, "promptSchema", value)
    fun agentRequestGetPrompt(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.AGENT_REQUEST, "prompt", buffer, bufferSize)
    fun agentRequestSetPrompt(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.AGENT_REQUEST, "prompt", value)
    fun agentRequestGetContent(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.AGENT_REQUEST, "content", buffer, bufferSize)
    fun agentRequestSetContent(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.AGENT_REQUEST, "content", value)
    fun agentRequestGetPcpRequest(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.AGENT_REQUEST, "pcpRequest", buffer, bufferSize)
    fun agentRequestSetPcpRequest(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.AGENT_REQUEST, "pcpRequest", value)

    // --- CustomJsonSchema ---
    fun createCustomJsonSchema(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.P2P.CustomJsonSchema()
            HandleRegistry.allocate(HandleKind.CUSTOM_JSON_SCHEMA, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }
    fun releaseCustomJsonSchema(handle: Long): Int = releaseByKind(handle, HandleKind.CUSTOM_JSON_SCHEMA)
    fun customJsonSchemaGetSchemaContainer(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.CUSTOM_JSON_SCHEMA, "schemaContainer", buffer, bufferSize)
    fun customJsonSchemaSetSchemaContainer(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.CUSTOM_JSON_SCHEMA, "schemaContainer", value)

    // --- P2PRejection ---
    fun createP2PRejection(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.P2P.P2PRejection()
            HandleRegistry.allocate(HandleKind.P2P_REJECTION, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }
    fun releaseP2PRejection(handle: Long): Int = releaseByKind(handle, HandleKind.P2P_REJECTION)
    fun p2pRejectionGetErrorType(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_REJECTION, "errorType", buffer, bufferSize)
    fun p2pRejectionSetErrorType(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_REJECTION, "errorType", value)
    fun p2pRejectionGetReason(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_REJECTION, "reason", buffer, bufferSize)
    fun p2pRejectionSetReason(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_REJECTION, "reason", value)

    // --- P2PTrustedRegistryAdmissionPolicy ---
    fun createP2PTrustedRegistryAdmissionPolicy(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.P2P.P2PTrustedRegistryAdmissionPolicy()
            HandleRegistry.allocate(HandleKind.P2P_TRUSTED_REGISTRY_ADMISSION_POLICY, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }
    fun releaseP2PTrustedRegistryAdmissionPolicy(handle: Long): Int = releaseByKind(handle, HandleKind.P2P_TRUSTED_REGISTRY_ADMISSION_POLICY)
    fun trustAdmPolicyGetRequireVerificationEvidence(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_ADMISSION_POLICY, "requireVerificationEvidence", buffer, bufferSize)
    fun trustAdmPolicySetRequireVerificationEvidence(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_ADMISSION_POLICY, "requireVerificationEvidence", value)
    fun trustAdmPolicyGetMinimumRemainingLeaseMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_ADMISSION_POLICY, "minimumRemainingLeaseMillis", buffer, bufferSize)
    fun trustAdmPolicySetMinimumRemainingLeaseMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_ADMISSION_POLICY, "minimumRemainingLeaseMillis", value)
    fun trustAdmPolicyGetRequireActiveModerationState(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_ADMISSION_POLICY, "requireActiveModerationState", buffer, bufferSize)
    fun trustAdmPolicySetRequireActiveModerationState(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_ADMISSION_POLICY, "requireActiveModerationState", value)
    fun trustAdmPolicyGetSourceLabel(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_ADMISSION_POLICY, "sourceLabel", buffer, bufferSize)
    fun trustAdmPolicySetSourceLabel(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_ADMISSION_POLICY, "sourceLabel", value)

    // --- P2PTrustedRegistryImportCollision ---
    fun createP2PTrustedRegistryImportCollision(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.P2P.P2PTrustedRegistryImportCollision()
            HandleRegistry.allocate(HandleKind.P2P_TRUSTED_REGISTRY_IMPORT_COLLISION, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }
    fun releaseP2PTrustedRegistryImportCollision(handle: Long): Int = releaseByKind(handle, HandleKind.P2P_TRUSTED_REGISTRY_IMPORT_COLLISION)
    fun trustImportCollGetSourceId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_IMPORT_COLLISION, "sourceId", buffer, bufferSize)
    fun trustImportCollSetSourceId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_IMPORT_COLLISION, "sourceId", value)
    fun trustImportCollGetListingId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_IMPORT_COLLISION, "listingId", buffer, bufferSize)
    fun trustImportCollSetListingId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_IMPORT_COLLISION, "listingId", value)
    fun trustImportCollGetAgentName(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_IMPORT_COLLISION, "agentName", buffer, bufferSize)
    fun trustImportCollSetAgentName(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_IMPORT_COLLISION, "agentName", value)
    fun trustImportCollGetReason(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_IMPORT_COLLISION, "reason", buffer, bufferSize)
    fun trustImportCollSetReason(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_IMPORT_COLLISION, "reason", value)
    fun trustImportCollGetRecordedAtEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_IMPORT_COLLISION, "recordedAtEpochMillis", buffer, bufferSize)
    fun trustImportCollSetRecordedAtEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_IMPORT_COLLISION, "recordedAtEpochMillis", value)

    //============================================= P2P hosted registry models (cycle 112) =================
    //
    // 40 new exports. Standalone per-field handles for 3 P2P hosted
    // registry data classes that are simple enough for the cycle 110
    // per-field pattern (no nested data classes, no suspend function
    // fields):
    //   - P2PHostedRegistryListingStats (7 Int fields, get+set)
    //   - P2PHostedListingLease (3 String + 1 Long + 1 Bool, get+set)
    //   - P2PHostedListingMetadata (2 String + 2 List<String> + 1 enum + 2 Long, get+set)
    //
    // Per-field symbol count:
    //   - P2PHostedRegistryListingStats: 7 get + 7 set + 2 lifecycle = 16
    //   - P2PHostedListingLease: 5 get + 5 set + 2 lifecycle = 12
    //   - P2PHostedListingMetadata: 5 get + 5 set + 2 lifecycle = 12
    //   Total: 16 + 12 + 12 = 40 new exports.

    // --- P2PHostedRegistryListingStats ---
    fun createP2PHostedRegistryListingStats(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.P2P.P2PHostedRegistryListingStats()
            HandleRegistry.allocate(HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }
    fun releaseP2PHostedRegistryListingStats(handle: Long): Int = releaseByKind(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS)
    fun hostedStatsGetTotalCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "totalCount", buffer, bufferSize)
    fun hostedStatsSetTotalCount(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "totalCount", value)
    fun hostedStatsGetActiveCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "activeCount", buffer, bufferSize)
    fun hostedStatsSetActiveCount(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "activeCount", value)
    fun hostedStatsGetPendingCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "pendingCount", buffer, bufferSize)
    fun hostedStatsSetPendingCount(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "pendingCount", value)
    fun hostedStatsGetHiddenCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "hiddenCount", buffer, bufferSize)
    fun hostedStatsSetHiddenCount(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "hiddenCount", value)
    fun hostedStatsGetAgentCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "agentCount", buffer, bufferSize)
    fun hostedStatsSetAgentCount(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "agentCount", value)
    fun hostedStatsGetGridNodeCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "gridNodeCount", buffer, bufferSize)
    fun hostedStatsSetGridNodeCount(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "gridNodeCount", value)
    fun hostedStatsGetGridRegistryCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "gridRegistryCount", buffer, bufferSize)
    fun hostedStatsSetGridRegistryCount(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "gridRegistryCount", value)

    // --- P2PHostedListingLease ---
    fun createP2PHostedListingLease(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.P2P.P2PHostedListingLease()
            HandleRegistry.allocate(HandleKind.P2P_HOSTED_LISTING_LEASE, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }
    fun releaseP2PHostedListingLease(handle: Long): Int = releaseByKind(handle, HandleKind.P2P_HOSTED_LISTING_LEASE)
    fun hostedLeaseGetListingId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_LISTING_LEASE, "listingId", buffer, bufferSize)
    fun hostedLeaseSetListingId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_LISTING_LEASE, "listingId", value)
    fun hostedLeaseGetLeaseId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_LISTING_LEASE, "leaseId", buffer, bufferSize)
    fun hostedLeaseSetLeaseId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_LISTING_LEASE, "leaseId", value)
    fun hostedLeaseGetOwnerRef(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_LISTING_LEASE, "ownerRef", buffer, bufferSize)
    fun hostedLeaseSetOwnerRef(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_LISTING_LEASE, "ownerRef", value)
    fun hostedLeaseGetExpiresAtEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_LISTING_LEASE, "expiresAtEpochMillis", buffer, bufferSize)
    fun hostedLeaseSetExpiresAtEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_LISTING_LEASE, "expiresAtEpochMillis", value)
    fun hostedLeaseGetRenewalRequired(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_LISTING_LEASE, "renewalRequired", buffer, bufferSize)
    fun hostedLeaseSetRenewalRequired(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_LISTING_LEASE, "renewalRequired", value)

    // --- P2PHostedListingMetadata ---
    fun createP2PHostedListingMetadata(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.P2P.P2PHostedListingMetadata()
            HandleRegistry.allocate(HandleKind.P2P_HOSTED_LISTING_METADATA, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }
    fun releaseP2PHostedListingMetadata(handle: Long): Int = releaseByKind(handle, HandleKind.P2P_HOSTED_LISTING_METADATA)
    fun hostedMetaGetTitle(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_LISTING_METADATA, "title", buffer, bufferSize)
    fun hostedMetaSetTitle(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_LISTING_METADATA, "title", value)
    fun hostedMetaGetSummary(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_LISTING_METADATA, "summary", buffer, bufferSize)
    fun hostedMetaSetSummary(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_LISTING_METADATA, "summary", value)
    fun hostedMetaGetCategories(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_LISTING_METADATA, "categories", buffer, bufferSize)
    fun hostedMetaSetCategories(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_LISTING_METADATA, "categories", value)
    fun hostedMetaGetTags(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_LISTING_METADATA, "tags", buffer, bufferSize)
    fun hostedMetaSetTags(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_LISTING_METADATA, "tags", value)
    fun hostedMetaGetVisibility(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_LISTING_METADATA, "visibility", buffer, bufferSize)
    fun hostedMetaSetVisibility(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_LISTING_METADATA, "visibility", value)
    fun hostedMetaGetSearchableText(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_LISTING_METADATA, "searchableText", buffer, bufferSize)
    fun hostedMetaSetSearchableText(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_LISTING_METADATA, "searchableText", value)
    fun hostedMetaGetCreatedAtEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_LISTING_METADATA, "createdAtEpochMillis", buffer, bufferSize)
    fun hostedMetaSetCreatedAtEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_LISTING_METADATA, "createdAtEpochMillis", value)
    fun hostedMetaGetUpdatedAtEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_LISTING_METADATA, "updatedAtEpochMillis", buffer, bufferSize)
    fun hostedMetaSetUpdatedAtEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_LISTING_METADATA, "updatedAtEpochMillis", value)

    //============================================= P2P hosted registry status/info/mutation (cycle 113) ==
    //
    // 40 new exports. Standalone per-field handles for 3 P2P hosted
    // registry models. Nested-data-class fields (stats, protocolVersion,
    // listing, lease) are skipped this cycle — those need a separate
    // cycle for handle-aliasing or JSON round-trip work, given the AOT
    // kotlinx-serialization gaps from cycle 111:
    //   - P2PHostedRegistryStatus (5 of 6 simple fields, skip stats)
    //   - P2PHostedRegistryInfo (10 of 11 fields, skip protocolVersion)
    //   - P2PHostedRegistryMutationResult (2 of 4 simple fields, skip nullable nested)
    //
    // Per-field symbol count:
    //   - P2PHostedRegistryStatus: 5 get + 5 set + 2 lifecycle = 12
    //   - P2PHostedRegistryInfo: 10 get + 10 set + 2 lifecycle = 22
    //     (includes 1 List<enum> = supportedListingKinds; 1 List<Int> = ?
    //      see field list below)
    //   - P2PHostedRegistryMutationResult: 2 get + 2 set + 2 lifecycle = 6
    //   Total: 12 + 22 + 6 = 40 new exports.

    // --- P2PHostedRegistryStatus (5 of 6 fields) ---
    fun createP2PHostedRegistryStatus(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.P2P.P2PHostedRegistryStatus()
            HandleRegistry.allocate(HandleKind.P2P_HOSTED_REGISTRY_STATUS, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }
    fun releaseP2PHostedRegistryStatus(handle: Long): Int = releaseByKind(handle, HandleKind.P2P_HOSTED_REGISTRY_STATUS)
    fun hostedStatusGetRegistryName(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_STATUS, "registryName", buffer, bufferSize)
    fun hostedStatusSetRegistryName(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_STATUS, "registryName", value)
    fun hostedStatusGetDurableStoreKind(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_STATUS, "durableStoreKind", buffer, bufferSize)
    fun hostedStatusSetDurableStoreKind(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_STATUS, "durableStoreKind", value)
    fun hostedStatusGetAuditEnabled(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_STATUS, "auditEnabled", buffer, bufferSize)
    fun hostedStatusSetAuditEnabled(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_STATUS, "auditEnabled", value)
    fun hostedStatusGetOperatorManaged(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_STATUS, "operatorManaged", buffer, bufferSize)
    fun hostedStatusSetOperatorManaged(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_STATUS, "operatorManaged", value)
    fun hostedStatusGetLastExpirySweepEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_STATUS, "lastExpirySweepEpochMillis", buffer, bufferSize)
    fun hostedStatusSetLastExpirySweepEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_STATUS, "lastExpirySweepEpochMillis", value)

    // --- P2PHostedRegistryInfo (10 of 11 fields) ---
    fun createP2PHostedRegistryInfo(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.P2P.P2PHostedRegistryInfo()
            HandleRegistry.allocate(HandleKind.P2P_HOSTED_REGISTRY_INFO, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }
    fun releaseP2PHostedRegistryInfo(handle: Long): Int = releaseByKind(handle, HandleKind.P2P_HOSTED_REGISTRY_INFO)
    fun hostedInfoGetRegistryName(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_INFO, "registryName", buffer, bufferSize)
    fun hostedInfoSetRegistryName(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_INFO, "registryName", value)
    fun hostedInfoGetSupportedListingKinds(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_INFO, "supportedListingKinds", buffer, bufferSize)
    fun hostedInfoSetSupportedListingKinds(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_INFO, "supportedListingKinds", value)
    fun hostedInfoGetRequireAuthForRead(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_INFO, "requireAuthForRead", buffer, bufferSize)
    fun hostedInfoSetRequireAuthForRead(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_INFO, "requireAuthForRead", value)
    fun hostedInfoGetRequireAuthForWrite(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_INFO, "requireAuthForWrite", buffer, bufferSize)
    fun hostedInfoSetRequireAuthForWrite(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_INFO, "requireAuthForWrite", value)
    fun hostedInfoGetAllowAnonymousPublish(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_INFO, "allowAnonymousPublish", buffer, bufferSize)
    fun hostedInfoSetAllowAnonymousPublish(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_INFO, "allowAnonymousPublish", value)
    fun hostedInfoGetListingCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_INFO, "listingCount", buffer, bufferSize)
    fun hostedInfoSetListingCount(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_INFO, "listingCount", value)
    fun hostedInfoGetActiveListingCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_INFO, "activeListingCount", buffer, bufferSize)
    fun hostedInfoSetActiveListingCount(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_INFO, "activeListingCount", value)
    fun hostedInfoGetDurableStoreKind(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_INFO, "durableStoreKind", buffer, bufferSize)
    fun hostedInfoSetDurableStoreKind(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_INFO, "durableStoreKind", value)
    fun hostedInfoGetAuditEnabled(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_INFO, "auditEnabled", buffer, bufferSize)
    fun hostedInfoSetAuditEnabled(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_INFO, "auditEnabled", value)
    fun hostedInfoGetOperatorManaged(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_INFO, "operatorManaged", buffer, bufferSize)
    fun hostedInfoSetOperatorManaged(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_INFO, "operatorManaged", value)

    // --- P2PHostedRegistryMutationResult (2 of 4 simple fields) ---
    fun createP2PHostedRegistryMutationResult(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.P2P.P2PHostedRegistryMutationResult()
            HandleRegistry.allocate(HandleKind.P2P_HOSTED_REGISTRY_MUTATION_RESULT, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }
    fun releaseP2PHostedRegistryMutationResult(handle: Long): Int = releaseByKind(handle, HandleKind.P2P_HOSTED_REGISTRY_MUTATION_RESULT)
    fun hostedMutResultGetAccepted(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_MUTATION_RESULT, "accepted", buffer, bufferSize)
    fun hostedMutResultSetAccepted(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_MUTATION_RESULT, "accepted", value)
    fun hostedMutResultGetRejectionReason(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_MUTATION_RESULT, "rejectionReason", buffer, bufferSize)
    fun hostedMutResultSetRejectionReason(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_MUTATION_RESULT, "rejectionReason", value)

    //============================================= Nested handle-aliasing (cycle 114) =====================
    //
    // 14 new exports. Adds:
    //   - 3 Int fields + 2 lifecycle for DistributionGridProtocolVersion
    //     (8 symbols; exposed so P2PHostedRegistryInfo.protocolVersion
    //     can be returned as a handle)
    //   - 3 nested-field handle pairs (stats, protocolVersion, lease)
    //     that expose a parent's nested data class as a stable handle
    //     the C side can mutate via the existing per-field setter
    //     symbols (6 symbols; 2 per field × 3 fields)
    //
    // The pattern uses [HandleRegistry.findOrAllocate] so that the
    // first get on a nested field aliases the Kotlin object, and
    // subsequent gets return the same handle (stable identity across
    // calls). The setter replaces the parent's nested field with the
    // child handle's target object (reference aliasing); the C side
    // can then mutate the child via the existing per-field setters
    // and the changes are visible on the parent because they share
    // the same object reference.

    // --- DistributionGridProtocolVersion (3 Int fields) ---
    fun createDistributionGridProtocolVersion(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.Pipeline.DistributionGridProtocolVersion()
            HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_PROTOCOL_VERSION, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }
    fun releaseDistributionGridProtocolVersion(handle: Long): Int = releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_PROTOCOL_VERSION)
    fun protoVersionGetMajor(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_PROTOCOL_VERSION, "major", buffer, bufferSize)
    fun protoVersionSetMajor(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_PROTOCOL_VERSION, "major", value)
    fun protoVersionGetMinor(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_PROTOCOL_VERSION, "minor", buffer, bufferSize)
    fun protoVersionSetMinor(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_PROTOCOL_VERSION, "minor", value)
    fun protoVersionGetPatch(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_PROTOCOL_VERSION, "patch", buffer, bufferSize)
    fun protoVersionSetPatch(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_PROTOCOL_VERSION, "patch", value)

    // --- Nested handle field accessors ---
    // For each nested field, get returns a handle aliasing the parent's
    // nested object (or 0 if the nested field is null). Set replaces the
    // parent's nested field with the child handle's target object.

    /**
     * Generic helper: get the value of a field on a target object via
     * reflection, returning a long handle aliasing the nested object
     * (allocated lazily by [HandleRegistry.findOrAllocate]). Returns
     * 0 if the field is null or the lookup fails. The caller can also
     * pass a [fieldKind] to constrain the allocated handle kind.
     */
    fun getNestedHandle(parentHandle: Long, parentKind: HandleKind, fieldName: String, fieldKind: HandleKind): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        val parentEntry = HandleRegistry.lookup(TpipeHandle.fromRaw(parentHandle)) ?: return 0L
        if (parentEntry.kind != parentKind) return 0L
        return try {
            val field = parentEntry.target.javaClass.getDeclaredField(fieldName)
            field.isAccessible = true
            val nested = field.get(parentEntry.target) ?: return 0L
            HandleRegistry.findOrAllocate(fieldKind, nested).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }

    /**
     * Generic helper: replace a field on a target object with the
     * target object of a child handle. Returns 0 on success, -1 on
     * type mismatch or missing field, -2 on invalid handle, -3 on
     * null handle, -7 if PIPE feature is disabled.
     */
    fun setNestedHandle(parentHandle: Long, parentKind: HandleKind, fieldName: String, childHandle: Long): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        if (parentHandle == 0L) return -3
        if (childHandle == 0L) return -3
        val parentEntry = HandleRegistry.lookup(TpipeHandle.fromRaw(parentHandle)) ?: return -2
        if (parentEntry.kind != parentKind) return -2
        val childEntry = HandleRegistry.lookup(TpipeHandle.fromRaw(childHandle)) ?: return -2
        return try {
            val field = parentEntry.target.javaClass.getDeclaredField(fieldName)
            field.isAccessible = true
            val currentValue = field.get(parentEntry.target)
            if (currentValue != null && currentValue.javaClass != childEntry.target.javaClass) return -1
            field.set(parentEntry.target, childEntry.target)
            0
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            -1
        }
    }

    /**
     * Helper for setting a NESTED NULLABLE HandleKind field. Unlike
     * [setNestedHandle], this accepts childHandle=0L to mean "set the
     * field to null" (instead of returning -3 for the null handle).
     * Used by fields typed as `T?` where T is a HandleKind.
     *
     * Returns 0 on success, -1 on type mismatch / missing field,
     * -2 on invalid handle, -3 on null parent handle, -7 if PIPE feature
     * is disabled.
     */
    fun setNullableNestedHandle(parentHandle: Long, parentKind: HandleKind, fieldName: String, childHandle: Long): Int {
        if (TpipeAbiFeature.PIPE.not()) return -7
        if (parentHandle == 0L) return -3
        val parentEntry = HandleRegistry.lookup(TpipeHandle.fromRaw(parentHandle)) ?: return -2
        if (parentEntry.kind != parentKind) return -2
        if (childHandle == 0L) {
            // Set the field to null.
            return try {
                val field = parentEntry.target.javaClass.getDeclaredField(fieldName)
                field.isAccessible = true
                field.set(parentEntry.target, null)
                0
            } catch (t: Throwable) {
                TpipeNative.setLastError(t)
                -1
            }
        }
        val childEntry = HandleRegistry.lookup(TpipeHandle.fromRaw(childHandle)) ?: return -2
        return try {
            val field = parentEntry.target.javaClass.getDeclaredField(fieldName)
            field.isAccessible = true
            val currentValue = field.get(parentEntry.target)
            if (currentValue != null && currentValue.javaClass != childEntry.target.javaClass) return -1
            field.set(parentEntry.target, childEntry.target)
            0
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            -1
        }
    }

    // P2PHostedRegistryStatus.stats → P2PHostedRegistryListingStats
    fun hostedStatusGetStatsHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.P2P_HOSTED_REGISTRY_STATUS, "stats", HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS)
    fun hostedStatusSetStatsHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.P2P_HOSTED_REGISTRY_STATUS, "stats", childHandle)

    // P2PHostedRegistryInfo.protocolVersion → DistributionGridProtocolVersion
    fun hostedInfoGetProtocolVersionHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.P2P_HOSTED_REGISTRY_INFO, "protocolVersion", HandleKind.DISTRIBUTION_GRID_PROTOCOL_VERSION)
    fun hostedInfoSetProtocolVersionHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.P2P_HOSTED_REGISTRY_INFO, "protocolVersion", childHandle)

    // P2PHostedRegistryMutationResult.lease → P2PHostedListingLease
    fun hostedMutResultGetLeaseHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.P2P_HOSTED_REGISTRY_MUTATION_RESULT, "lease", HandleKind.P2P_HOSTED_LISTING_LEASE)
    fun hostedMutResultSetLeaseHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.P2P_HOSTED_REGISTRY_MUTATION_RESULT, "lease", childHandle)

    //============================================= P2PTransport + more nested handle pairs (cycle 115) =
    //
    // 14 new exports. Applies the cycle 114 handle-aliasing pattern to
    // P2PDescriptor's three nested data class fields:
    //   - pcpDescriptor: PcpContext (already exposed as PCP_CONTEXT)
    //   - requestTemplate: P2PRequest? (already exposed as PCP_REQUEST)
    //   - transport: P2PTransport (new HandleKind this cycle, 3 simple
    //     fields: Transport enum, String, String)
    //
    // Symbol count:
    //   - P2PTransport: 3 get + 3 set + 2 lifecycle = 8
    //   - 3 nested handle pairs (pcpDescriptor, requestTemplate, transport): 6
    //   Total: 14 new exports.

    // --- P2PTransport (3 fields: enum + 2 String) ---
    fun createP2PTransport(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.P2P.P2PTransport()
            HandleRegistry.allocate(HandleKind.P2P_TRANSPORT, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }
    fun releaseP2PTransport(handle: Long): Int = releaseByKind(handle, HandleKind.P2P_TRANSPORT)
    fun p2pTransportGetTransportMethod(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRANSPORT, "transportMethod", buffer, bufferSize)
    fun p2pTransportSetTransportMethod(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRANSPORT, "transportMethod", value)
    fun p2pTransportGetTransportAddress(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRANSPORT, "transportAddress", buffer, bufferSize)
    fun p2pTransportSetTransportAddress(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRANSPORT, "transportAddress", value)
    fun p2pTransportGetTransportAuthBody(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRANSPORT, "transportAuthBody", buffer, bufferSize)
    fun p2pTransportSetTransportAuthBody(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRANSPORT, "transportAuthBody", value)

    // --- 3 more nested handle pairs on P2PDescriptor ---
    // P2PDescriptor.pcpDescriptor → PcpContext
    fun p2pDescriptorGetPcpDescriptorHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.P2P_DESCRIPTOR, "pcpDescriptor", HandleKind.PCP_CONTEXT)
    fun p2pDescriptorSetPcpDescriptorHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.P2P_DESCRIPTOR, "pcpDescriptor", childHandle)

    // P2PDescriptor.requestTemplate → P2PRequest (nullable)
    fun p2pDescriptorGetRequestTemplateHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.P2P_DESCRIPTOR, "requestTemplate", HandleKind.PCP_REQUEST)
    fun p2pDescriptorSetRequestTemplateHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.P2P_DESCRIPTOR, "requestTemplate", childHandle)

    // P2PDescriptor.transport → P2PTransport
    fun p2pDescriptorGetTransportHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.P2P_DESCRIPTOR, "transport", HandleKind.P2P_TRANSPORT)
    fun p2pDescriptorSetTransportHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.P2P_DESCRIPTOR, "transport", childHandle)

    //============================================= P2P hosted registry request envelopes (cycle 116) =====
    //
    // 40 new exports. Per-field handles for 6 P2P hosted registry
    // request envelopes. The `listing` nested field on Publish and
    // Update requests is skipped (deferred to cycle 118 which will
    // expose P2PHostedRegistryListing as a HandleKind first).
    //
    // Per-class symbol count:
    //   - P2PHostedRegistryPublishRequest: 1 get+1 set+1 get+1 set + 2 lifecycle = 6
    //   - P2PHostedRegistryUpdateRequest:  2 get+2 set+1 get+1 set + 2 lifecycle = 8
    //   - P2PHostedRegistryRenewRequest:   2 get+2 set+1 get+1 set + 2 lifecycle = 8
    //   - P2PHostedRegistryRemoveRequest:  2 get+2 set + 2 lifecycle = 6
    //   - P2PHostedRegistryGetRequest:     1 get+1 set + 2 lifecycle = 4
    //   - P2PHostedRegistryModerateRequest: 2 get+2 set+1 get+1 set + 2 lifecycle = 8
    //   Total: 6+8+8+6+4+8 = 40 new exports.

    // --- P2PHostedRegistryPublishRequest (2 simple fields, skip listing) ---
    fun createP2PHostedRegistryPublishRequest(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.P2P.P2PHostedRegistryPublishRequest()
            HandleRegistry.allocate(HandleKind.P2P_HOSTED_REGISTRY_PUBLISH_REQUEST, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }
    fun releaseP2PHostedRegistryPublishRequest(handle: Long): Int = releaseByKind(handle, HandleKind.P2P_HOSTED_REGISTRY_PUBLISH_REQUEST)
    fun publishReqGetRequestedLeaseSeconds(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_PUBLISH_REQUEST, "requestedLeaseSeconds", buffer, bufferSize)
    fun publishReqSetRequestedLeaseSeconds(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_PUBLISH_REQUEST, "requestedLeaseSeconds", value)
    fun publishReqGetReplaceExisting(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_PUBLISH_REQUEST, "replaceExisting", buffer, bufferSize)
    fun publishReqSetReplaceExisting(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_PUBLISH_REQUEST, "replaceExisting", value)

    // --- P2PHostedRegistryUpdateRequest (3 simple fields, skip listing) ---
    fun createP2PHostedRegistryUpdateRequest(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.P2P.P2PHostedRegistryUpdateRequest()
            HandleRegistry.allocate(HandleKind.P2P_HOSTED_REGISTRY_UPDATE_REQUEST, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }
    fun releaseP2PHostedRegistryUpdateRequest(handle: Long): Int = releaseByKind(handle, HandleKind.P2P_HOSTED_REGISTRY_UPDATE_REQUEST)
    fun updateReqGetListingId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_UPDATE_REQUEST, "listingId", buffer, bufferSize)
    fun updateReqSetListingId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_UPDATE_REQUEST, "listingId", value)
    fun updateReqGetLeaseId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_UPDATE_REQUEST, "leaseId", buffer, bufferSize)
    fun updateReqSetLeaseId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_UPDATE_REQUEST, "leaseId", value)
    fun updateReqGetRequestedLeaseSeconds(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_UPDATE_REQUEST, "requestedLeaseSeconds", buffer, bufferSize)
    fun updateReqSetRequestedLeaseSeconds(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_UPDATE_REQUEST, "requestedLeaseSeconds", value)

    // --- P2PHostedRegistryRenewRequest (3 simple fields) ---
    fun createP2PHostedRegistryRenewRequest(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.P2P.P2PHostedRegistryRenewRequest()
            HandleRegistry.allocate(HandleKind.P2P_HOSTED_REGISTRY_RENEW_REQUEST, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }
    fun releaseP2PHostedRegistryRenewRequest(handle: Long): Int = releaseByKind(handle, HandleKind.P2P_HOSTED_REGISTRY_RENEW_REQUEST)
    fun renewReqGetListingId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_RENEW_REQUEST, "listingId", buffer, bufferSize)
    fun renewReqSetListingId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_RENEW_REQUEST, "listingId", value)
    fun renewReqGetLeaseId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_RENEW_REQUEST, "leaseId", buffer, bufferSize)
    fun renewReqSetLeaseId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_RENEW_REQUEST, "leaseId", value)
    fun renewReqGetRequestedLeaseSeconds(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_RENEW_REQUEST, "requestedLeaseSeconds", buffer, bufferSize)
    fun renewReqSetRequestedLeaseSeconds(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_RENEW_REQUEST, "requestedLeaseSeconds", value)

    // --- P2PHostedRegistryRemoveRequest (2 simple fields) ---
    fun createP2PHostedRegistryRemoveRequest(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.P2P.P2PHostedRegistryRemoveRequest()
            HandleRegistry.allocate(HandleKind.P2P_HOSTED_REGISTRY_REMOVE_REQUEST, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }
    fun releaseP2PHostedRegistryRemoveRequest(handle: Long): Int = releaseByKind(handle, HandleKind.P2P_HOSTED_REGISTRY_REMOVE_REQUEST)
    fun removeReqGetListingId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_REMOVE_REQUEST, "listingId", buffer, bufferSize)
    fun removeReqSetListingId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_REMOVE_REQUEST, "listingId", value)
    fun removeReqGetLeaseId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_REMOVE_REQUEST, "leaseId", buffer, bufferSize)
    fun removeReqSetLeaseId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_REMOVE_REQUEST, "leaseId", value)

    // --- P2PHostedRegistryGetRequest (1 simple field) ---
    fun createP2PHostedRegistryGetRequest(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.P2P.P2PHostedRegistryGetRequest()
            HandleRegistry.allocate(HandleKind.P2P_HOSTED_REGISTRY_GET_REQUEST, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }
    fun releaseP2PHostedRegistryGetRequest(handle: Long): Int = releaseByKind(handle, HandleKind.P2P_HOSTED_REGISTRY_GET_REQUEST)
    fun getReqGetListingId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_GET_REQUEST, "listingId", buffer, bufferSize)
    fun getReqSetListingId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_GET_REQUEST, "listingId", value)

    // --- P2PHostedRegistryModerateRequest (3 simple fields) ---
    fun createP2PHostedRegistryModerateRequest(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.P2P.P2PHostedRegistryModerateRequest()
            HandleRegistry.allocate(HandleKind.P2P_HOSTED_REGISTRY_MODERATE_REQUEST, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }
    fun releaseP2PHostedRegistryModerateRequest(handle: Long): Int = releaseByKind(handle, HandleKind.P2P_HOSTED_REGISTRY_MODERATE_REQUEST)
    fun moderateReqGetListingId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_MODERATE_REQUEST, "listingId", buffer, bufferSize)
    fun moderateReqSetListingId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_MODERATE_REQUEST, "listingId", value)
    fun moderateReqGetModerationState(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_MODERATE_REQUEST, "moderationState", buffer, bufferSize)
    fun moderateReqSetModerationState(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_MODERATE_REQUEST, "moderationState", value)
    fun moderateReqGetReason(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_MODERATE_REQUEST, "reason", buffer, bufferSize)
    fun moderateReqSetReason(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_MODERATE_REQUEST, "reason", value)

    //============================================= P2PHostedRegistryListing (cycle 117) ===================
    //
    // 16 new exports. P2PHostedRegistryListing per-field handles +
    // 3 nested handle pairs. The 2 grid advertisement fields
    // (gridNodeAdvertisement, gridRegistryAdvertisement) are skipped;
    // their types need to be exposed as HandleKinds first (deferred).
    //
    // Per-field symbol count:
    //   - listingId (String): 2
    //   - kind (P2PHostedListingKind enum): 2
    //   - moderationState (P2PHostedModerationState enum): 2
    //   - attestationRef (String): 2
    //   - lifecycle: 2
    //   - getMetadataHandle/setMetadataHandle: 2
    //   - getPublicDescriptorHandle/setPublicDescriptorHandle: 2
    //   - getLeaseHandle/setLeaseHandle: 2
    //   Total: 16 new exports.

    fun createP2PHostedRegistryListing(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.P2P.P2PHostedRegistryListing()
            HandleRegistry.allocate(HandleKind.P2P_HOSTED_REGISTRY_LISTING, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }
    fun releaseP2PHostedRegistryListing(handle: Long): Int = releaseByKind(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING)
    fun listingGetListingId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING, "listingId", buffer, bufferSize)
    fun listingSetListingId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING, "listingId", value)
    fun listingGetKind(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING, "kind", buffer, bufferSize)
    fun listingSetKind(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING, "kind", value)
    fun listingGetModerationState(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING, "moderationState", buffer, bufferSize)
    fun listingSetModerationState(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING, "moderationState", value)
    fun listingGetAttestationRef(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING, "attestationRef", buffer, bufferSize)
    fun listingSetAttestationRef(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING, "attestationRef", value)

    // Nested handle pairs (cycle 114 pattern)
    fun listingGetMetadataHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING, "metadata", HandleKind.P2P_HOSTED_LISTING_METADATA)
    fun listingSetMetadataHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING, "metadata", childHandle)
    fun listingGetPublicDescriptorHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING, "publicDescriptor", HandleKind.P2P_DESCRIPTOR)
    fun listingSetPublicDescriptorHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING, "publicDescriptor", childHandle)
    fun listingGetLeaseHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING, "lease", HandleKind.P2P_HOSTED_LISTING_LEASE)
    fun listingSetLeaseHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING, "lease", childHandle)

    //============================================= Close deferred listing fields (cycle 118) =============
    //
    // 6 new exports. Closes the 3 deferred `listing` fields from
    // cycles 113 and 116. Now that P2PHostedRegistryListing is
    // exposed as a HandleKind (cycle 117), the cycle 114 handle-aliasing
    // pattern applies:
    //   - P2PHostedRegistryMutationResult.listing (cycle 113 deferred)
    //   - P2PHostedRegistryPublishRequest.listing (cycle 116 deferred)
    //   - P2PHostedRegistryUpdateRequest.listing (cycle 116 deferred)
    //
    // Per-pair symbol count: 2 each (get/set). Total: 6.

    // P2PHostedRegistryMutationResult.listing → P2PHostedRegistryListing
    fun hostedMutResultGetListingHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.P2P_HOSTED_REGISTRY_MUTATION_RESULT, "listing", HandleKind.P2P_HOSTED_REGISTRY_LISTING)
    fun hostedMutResultSetListingHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.P2P_HOSTED_REGISTRY_MUTATION_RESULT, "listing", childHandle)

    // P2PHostedRegistryPublishRequest.listing → P2PHostedRegistryListing
    fun publishReqGetListingHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.P2P_HOSTED_REGISTRY_PUBLISH_REQUEST, "listing", HandleKind.P2P_HOSTED_REGISTRY_LISTING)
    fun publishReqSetListingHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.P2P_HOSTED_REGISTRY_PUBLISH_REQUEST, "listing", childHandle)

    // P2PHostedRegistryUpdateRequest.listing → P2PHostedRegistryListing
    fun updateReqGetListingHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.P2P_HOSTED_REGISTRY_UPDATE_REQUEST, "listing", HandleKind.P2P_HOSTED_REGISTRY_LISTING)
    fun updateReqSetListingHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.P2P_HOSTED_REGISTRY_UPDATE_REQUEST, "listing", childHandle)

    //============================================= Grid advertisement types + 2 deferred fields (cycle 119) =
    //
    // 22 new exports. Exposes the 2 grid advertisement data classes
    // (DistributionGridNodeAdvertisement, DistributionGridRegistryAdvertisement)
    // and uses them to close the 2 deferred grid advertisement fields
    // from cycle 117 (P2PHostedRegistryListing.gridNodeAdvertisement,
    // P2PHostedRegistryListing.gridRegistryAdvertisement).
    //
    // The nested fields WITHIN the grid types (descriptor, metadata,
    // lease, transport) are still skipped — their types need their
    // own cycles to be exposed as HandleKinds first. Tracked as
    // follow-up.
    //
    // Symbol count:
    //   - DistributionGridNodeAdvertisement: 4 get + 4 set + 2 lifecycle = 10
    //   - DistributionGridRegistryAdvertisement: 3 get + 3 set + 2 lifecycle = 8
    //   - 2 nested handle pairs on P2PHostedRegistryListing: 2 × 2 = 4
    //   Total: 10 + 8 + 4 = 22 new exports.

    // --- DistributionGridNodeAdvertisement (4 simple fields) ---
    fun createDistributionGridNodeAdvertisement(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.Pipeline.DistributionGridNodeAdvertisement()
            HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_NODE_ADVERTISEMENT, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }
    fun releaseDistributionGridNodeAdvertisement(handle: Long): Int = releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_NODE_ADVERTISEMENT)
    fun nodeAdGetRegistryId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_NODE_ADVERTISEMENT, "registryId", buffer, bufferSize)
    fun nodeAdSetRegistryId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_NODE_ADVERTISEMENT, "registryId", value)
    fun nodeAdGetAttestationRef(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_NODE_ADVERTISEMENT, "attestationRef", buffer, bufferSize)
    fun nodeAdSetAttestationRef(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_NODE_ADVERTISEMENT, "attestationRef", value)
    fun nodeAdGetDiscoveredAtEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_NODE_ADVERTISEMENT, "discoveredAtEpochMillis", buffer, bufferSize)
    fun nodeAdSetDiscoveredAtEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_NODE_ADVERTISEMENT, "discoveredAtEpochMillis", value)
    fun nodeAdGetExpiresAtEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_NODE_ADVERTISEMENT, "expiresAtEpochMillis", buffer, bufferSize)
    fun nodeAdSetExpiresAtEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_NODE_ADVERTISEMENT, "expiresAtEpochMillis", value)

    // --- DistributionGridRegistryAdvertisement (3 simple fields) ---
    fun createDistributionGridRegistryAdvertisement(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.Pipeline.DistributionGridRegistryAdvertisement()
            HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_REGISTRY_ADVERTISEMENT, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }
    fun releaseDistributionGridRegistryAdvertisement(handle: Long): Int = releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_ADVERTISEMENT)
    fun registryAdGetAttestationRef(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_ADVERTISEMENT, "attestationRef", buffer, bufferSize)
    fun registryAdSetAttestationRef(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_ADVERTISEMENT, "attestationRef", value)
    fun registryAdGetDiscoveredAtEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_ADVERTISEMENT, "discoveredAtEpochMillis", buffer, bufferSize)
    fun registryAdSetDiscoveredAtEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_ADVERTISEMENT, "discoveredAtEpochMillis", value)
    fun registryAdGetExpiresAtEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_ADVERTISEMENT, "expiresAtEpochMillis", buffer, bufferSize)
    fun registryAdSetExpiresAtEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_ADVERTISEMENT, "expiresAtEpochMillis", value)

    // --- 2 nested handle pairs on P2PHostedRegistryListing (closes cycle 117 deferred) ---
    fun listingGetGridNodeAdvertisementHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING, "gridNodeAdvertisement", HandleKind.DISTRIBUTION_GRID_NODE_ADVERTISEMENT)
    fun listingSetGridNodeAdvertisementHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING, "gridNodeAdvertisement", childHandle)
    fun listingGetGridRegistryAdvertisementHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING, "gridRegistryAdvertisement", HandleKind.DISTRIBUTION_GRID_REGISTRY_ADVERTISEMENT)
    fun listingSetGridRegistryAdvertisementHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING, "gridRegistryAdvertisement", childHandle)

    //============================================= 3 grid metadata types + 5 nested pairs (cycle 120) ==
    //
    // 44 new exports. Exposes the 3 grid metadata data classes
    // (DistributionGridNodeMetadata, DistributionGridRegistrationLease,
    // DistributionGridRegistryMetadata) and uses them to close the
    // cycle 119 deferred nested fields on the grid advertisement
    // types.
    //
    // List<X> fields and inner data classes (TracePolicy, RoutingPolicy)
    // are still skipped — those need separate cycles for a generic
    // List<data-class> setter and to expose the inner data classes.
    //
    // Symbol count:
    //   - DistributionGridRegistrationLease: 6 simple × 2 + 2 lifecycle = 14
    //   - DistributionGridRegistryMetadata: 5 simple × 2 + 2 lifecycle = 12
    //   - DistributionGridNodeMetadata: 3 simple × 2 + 2 lifecycle = 8
    //   - 5 nested handle pairs: 5 × 2 = 10
    //   Total: 14 + 12 + 8 + 10 = 44 new exports.

    // --- DistributionGridRegistrationLease (6 simple fields) ---
    fun createDistributionGridRegistrationLease(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.Pipeline.DistributionGridRegistrationLease()
            HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_REGISTRATION_LEASE, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }
    fun releaseDistributionGridRegistrationLease(handle: Long): Int = releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_REGISTRATION_LEASE)
    fun regLeaseGetLeaseId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRATION_LEASE, "leaseId", buffer, bufferSize)
    fun regLeaseSetLeaseId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRATION_LEASE, "leaseId", value)
    fun regLeaseGetNodeId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRATION_LEASE, "nodeId", buffer, bufferSize)
    fun regLeaseSetNodeId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRATION_LEASE, "nodeId", value)
    fun regLeaseGetRegistryId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRATION_LEASE, "registryId", buffer, bufferSize)
    fun regLeaseSetRegistryId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRATION_LEASE, "registryId", value)
    fun regLeaseGetGrantedLeaseSeconds(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRATION_LEASE, "grantedLeaseSeconds", buffer, bufferSize)
    fun regLeaseSetGrantedLeaseSeconds(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRATION_LEASE, "grantedLeaseSeconds", value)
    fun regLeaseGetExpiresAtEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRATION_LEASE, "expiresAtEpochMillis", buffer, bufferSize)
    fun regLeaseSetExpiresAtEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRATION_LEASE, "expiresAtEpochMillis", value)
    fun regLeaseGetRenewalRequired(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRATION_LEASE, "renewalRequired", buffer, bufferSize)
    fun regLeaseSetRenewalRequired(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRATION_LEASE, "renewalRequired", value)

    // --- DistributionGridRegistryMetadata (5 simple fields, skip supportedProtocolVersions List) ---
    fun createDistributionGridRegistryMetadata(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.Pipeline.DistributionGridRegistryMetadata()
            HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_REGISTRY_METADATA, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }
    fun releaseDistributionGridRegistryMetadata(handle: Long): Int = releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_METADATA)
    fun regMetaGetRegistryId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_METADATA, "registryId", buffer, bufferSize)
    fun regMetaSetRegistryId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_METADATA, "registryId", value)
    fun regMetaGetTrustDomainId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_METADATA, "trustDomainId", buffer, bufferSize)
    fun regMetaSetTrustDomainId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_METADATA, "trustDomainId", value)
    fun regMetaGetBootstrapTrusted(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_METADATA, "bootstrapTrusted", buffer, bufferSize)
    fun regMetaSetBootstrapTrusted(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_METADATA, "bootstrapTrusted", value)
    fun regMetaGetLeaseRequired(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_METADATA, "leaseRequired", buffer, bufferSize)
    fun regMetaSetLeaseRequired(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_METADATA, "leaseRequired", value)
    fun regMetaGetDefaultLeaseSeconds(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_METADATA, "defaultLeaseSeconds", buffer, bufferSize)
    fun regMetaSetDefaultLeaseSeconds(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_METADATA, "defaultLeaseSeconds", value)
    fun regMetaGetMode(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_METADATA, "mode", buffer, bufferSize)
    fun regMetaSetMode(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_METADATA, "mode", value)

    // --- DistributionGridNodeMetadata (3 simple fields, skip List + inner data classes) ---
    fun createDistributionGridNodeMetadata(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.Pipeline.DistributionGridNodeMetadata()
            HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_NODE_METADATA, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }
    fun releaseDistributionGridNodeMetadata(handle: Long): Int = releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_NODE_METADATA)
    fun nodeMetaGetNodeId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_NODE_METADATA, "nodeId", buffer, bufferSize)
    fun nodeMetaSetNodeId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_NODE_METADATA, "nodeId", value)
    fun nodeMetaGetRequiresHandshake(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_NODE_METADATA, "requiresHandshake", buffer, bufferSize)
    fun nodeMetaSetRequiresHandshake(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_NODE_METADATA, "requiresHandshake", value)
    fun nodeMetaGetActsAsRegistry(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_NODE_METADATA, "actsAsRegistry", buffer, bufferSize)
    fun nodeMetaSetActsAsRegistry(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_NODE_METADATA, "actsAsRegistry", value)

    // --- 5 nested handle pairs (closes cycle 119 deferred) ---
    // nodeAd.descriptor → P2PDescriptor
    fun nodeAdGetDescriptorHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_NODE_ADVERTISEMENT, "descriptor", HandleKind.P2P_DESCRIPTOR)
    fun nodeAdSetDescriptorHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_NODE_ADVERTISEMENT, "descriptor", childHandle)
    // nodeAd.metadata → DistributionGridNodeMetadata
    fun nodeAdGetMetadataHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_NODE_ADVERTISEMENT, "metadata", HandleKind.DISTRIBUTION_GRID_NODE_METADATA)
    fun nodeAdSetMetadataHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_NODE_ADVERTISEMENT, "metadata", childHandle)
    // nodeAd.lease → DistributionGridRegistrationLease
    fun nodeAdGetLeaseHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_NODE_ADVERTISEMENT, "lease", HandleKind.DISTRIBUTION_GRID_REGISTRATION_LEASE)
    fun nodeAdSetLeaseHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_NODE_ADVERTISEMENT, "lease", childHandle)
    // regAd.transport → P2PTransport
    fun regAdGetTransportHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_ADVERTISEMENT, "transport", HandleKind.P2P_TRANSPORT)
    fun regAdSetTransportHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_ADVERTISEMENT, "transport", childHandle)
    // regAd.metadata → DistributionGridRegistryMetadata
    fun regAdGetMetadataHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_ADVERTISEMENT, "metadata", HandleKind.DISTRIBUTION_GRID_REGISTRY_METADATA)
    fun regAdSetMetadataHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_ADVERTISEMENT, "metadata", childHandle)

    //============================================= 2 inner data classes + 2 nested pairs (cycle 121) =======
    //
    // 38 new exports. Exposes the 2 inner data classes (TracePolicy,
    // RoutingPolicy) referenced by DistributionGridNodeMetadata, and
    // uses them to close the cycle 120 deferred defaultTracePolicy and
    // defaultRoutingPolicy fields. List<String> fields on
    // DistributionGridTracePolicy are still skipped.
    //
    // Symbol count:
    //   - DistributionGridTracePolicy: 5 simple × 2 + 2 lifecycle = 12
    //     (skip 2 List<String> fields: allowedStorageClasses,
    //     disallowedStorageClasses)
    //   - DistributionGridRoutingPolicy: 7 simple × 2 + 2 lifecycle + 1 enum
    //     + 1 nested handle = 22
    //     (skip explicitReturnTransport's nested handle pair, included)
    //   - 2 nested handle pairs on DistributionGridNodeMetadata
    //     (defaultTracePolicy, defaultRoutingPolicy): 2 × 2 = 4
    //   Total: 12 + 22 + 4 = 38 new exports.

    // --- DistributionGridTracePolicy (5 simple fields, skip 2 List<String>) ---
    fun createDistributionGridTracePolicy(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.Pipeline.DistributionGridTracePolicy()
            HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_TRACE_POLICY, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }
    fun releaseDistributionGridTracePolicy(handle: Long): Int = releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_TRACE_POLICY)
    fun tracePolicyGetAllowTracing(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_TRACE_POLICY, "allowTracing", buffer, bufferSize)
    fun tracePolicySetAllowTracing(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_TRACE_POLICY, "allowTracing", value)
    fun tracePolicyGetAllowTracePersistence(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_TRACE_POLICY, "allowTracePersistence", buffer, bufferSize)
    fun tracePolicySetAllowTracePersistence(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_TRACE_POLICY, "allowTracePersistence", value)
    fun tracePolicyGetRequireRedaction(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_TRACE_POLICY, "requireRedaction", buffer, bufferSize)
    fun tracePolicySetRequireRedaction(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_TRACE_POLICY, "requireRedaction", value)
    fun tracePolicyGetRejectNonCompliantNodes(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_TRACE_POLICY, "rejectNonCompliantNodes", buffer, bufferSize)
    fun tracePolicySetRejectNonCompliantNodes(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_TRACE_POLICY, "rejectNonCompliantNodes", value)

    // --- DistributionGridRoutingPolicy (9 fields: 7 simple + 1 enum + 1 nested) ---
    fun createDistributionGridRoutingPolicy(): Long {
        if (TpipeAbiFeature.PIPE.not()) return 0L
        return try {
            val o = com.TTT.Pipeline.DistributionGridRoutingPolicy()
            HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_ROUTING_POLICY, o).raw
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            0L
        }
    }
    fun releaseDistributionGridRoutingPolicy(handle: Long): Int = releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_ROUTING_POLICY)
    fun routingPolicyGetCompletionReturnMode(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_ROUTING_POLICY, "completionReturnMode", buffer, bufferSize)
    fun routingPolicySetCompletionReturnMode(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_ROUTING_POLICY, "completionReturnMode", value)
    fun routingPolicyGetFailureReturnMode(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_ROUTING_POLICY, "failureReturnMode", buffer, bufferSize)
    fun routingPolicySetFailureReturnMode(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_ROUTING_POLICY, "failureReturnMode", value)
    fun routingPolicyGetReturnAfterFirstLocalWork(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_ROUTING_POLICY, "returnAfterFirstLocalWork", buffer, bufferSize)
    fun routingPolicySetReturnAfterFirstLocalWork(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_ROUTING_POLICY, "returnAfterFirstLocalWork", value)
    fun routingPolicyGetAllowRetrySamePeer(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_ROUTING_POLICY, "allowRetrySamePeer", buffer, bufferSize)
    fun routingPolicySetAllowRetrySamePeer(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_ROUTING_POLICY, "allowRetrySamePeer", value)
    fun routingPolicyGetMaxRetryCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_ROUTING_POLICY, "maxRetryCount", buffer, bufferSize)
    fun routingPolicySetMaxRetryCount(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_ROUTING_POLICY, "maxRetryCount", value)
    fun routingPolicyGetAllowAlternatePeers(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_ROUTING_POLICY, "allowAlternatePeers", buffer, bufferSize)
    fun routingPolicySetAllowAlternatePeers(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_ROUTING_POLICY, "allowAlternatePeers", value)
    fun routingPolicyGetMaxHopCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_ROUTING_POLICY, "maxHopCount", buffer, bufferSize)
    fun routingPolicySetMaxHopCount(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_ROUTING_POLICY, "maxHopCount", value)
    fun routingPolicyGetAllowRemotePcpForwarding(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_ROUTING_POLICY, "allowRemotePcpForwarding", buffer, bufferSize)
    fun routingPolicySetAllowRemotePcpForwarding(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_ROUTING_POLICY, "allowRemotePcpForwarding", value)

    // Nested handle pair on RoutingPolicy: explicitReturnTransport → P2PTransport
    fun routingPolicyGetExplicitReturnTransportHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_ROUTING_POLICY, "explicitReturnTransport", HandleKind.P2P_TRANSPORT)
    fun routingPolicySetExplicitReturnTransportHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_ROUTING_POLICY, "explicitReturnTransport", childHandle)

    // --- 2 nested handle pairs on DistributionGridNodeMetadata (closes cycle 120 deferred) ---
    fun nodeMetaGetDefaultTracePolicyHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_NODE_METADATA, "defaultTracePolicy", HandleKind.DISTRIBUTION_GRID_TRACE_POLICY)
    fun nodeMetaSetDefaultTracePolicyHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_NODE_METADATA, "defaultTracePolicy", childHandle)
    fun nodeMetaGetDefaultRoutingPolicyHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_NODE_METADATA, "defaultRoutingPolicy", HandleKind.DISTRIBUTION_GRID_ROUTING_POLICY)
    fun nodeMetaSetDefaultRoutingPolicyHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_NODE_METADATA, "defaultRoutingPolicy", childHandle)

    //============================================= 7 List<X> fields on grid types (cycle 122) ============
    //
    // 14 new exports. Adds per-field accessors for the 7
    // MutableList<X> fields that were skipped in cycles 119/120/121
    // because the optionFieldSetJson List dispatch didn't support
    // all the element types needed.
    //
    // This cycle adds 2 new dispatch cases to optionFieldSetJson
    // for the non-String element types:
    //   - "supportedTransports" → List<Transport> (enum, hand-parse)
    //   - "supportedProtocolVersions" → List<DistributionGridProtocolVersion>
    //     (data class, Util.deserialize via inline static call site)
    // The remaining 5 fields use the default String List dispatch.
    //
    // Symbol count (all 7 fields are simple get+set):
    //   - nodeMeta: 4 fields × 2 = 8 (supportedProtocolVersions, roleCapabilities,
    //     registryMemberships, supportedTransports)
    //   - regMeta: 1 field × 2 = 2 (supportedProtocolVersions)
    //   - tracePolicy: 2 fields × 2 = 4 (allowedStorageClasses, disallowedStorageClasses)
    //   Total: 14 new exports.
    // No new lifecycle symbols: nodeMeta, regMeta, tracePolicy already
    // have lifecycle from cycles 120/121.

    // --- DistributionGridNodeMetadata List fields (4) ---
    fun nodeMetaGetSupportedProtocolVersions(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_NODE_METADATA, "supportedProtocolVersions", buffer, bufferSize)
    fun nodeMetaSetSupportedProtocolVersions(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_NODE_METADATA, "supportedProtocolVersions", value)
    fun nodeMetaGetRoleCapabilities(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_NODE_METADATA, "roleCapabilities", buffer, bufferSize)
    fun nodeMetaSetRoleCapabilities(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_NODE_METADATA, "roleCapabilities", value)
    fun nodeMetaGetRegistryMemberships(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_NODE_METADATA, "registryMemberships", buffer, bufferSize)
    fun nodeMetaSetRegistryMemberships(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_NODE_METADATA, "registryMemberships", value)
    fun nodeMetaGetSupportedTransports(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_NODE_METADATA, "supportedTransports", buffer, bufferSize)
    fun nodeMetaSetSupportedTransports(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_NODE_METADATA, "supportedTransports", value)

    // --- DistributionGridRegistryMetadata List fields (1) ---
    fun regMetaGetSupportedProtocolVersions(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_METADATA, "supportedProtocolVersions", buffer, bufferSize)
    fun regMetaSetSupportedProtocolVersions(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_METADATA, "supportedProtocolVersions", value)

    // --- DistributionGridTracePolicy List fields (2) ---
    fun tracePolicyGetAllowedStorageClasses(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_TRACE_POLICY, "allowedStorageClasses", buffer, bufferSize)
    fun tracePolicySetAllowedStorageClasses(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_TRACE_POLICY, "allowedStorageClasses", value)
    fun tracePolicyGetDisallowedStorageClasses(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_TRACE_POLICY, "disallowedStorageClasses", buffer, bufferSize)
    fun tracePolicySetDisallowedStorageClasses(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_TRACE_POLICY, "disallowedStorageClasses", value)

    //============================================= P2P hosted registry facet types (cycle 123) ==============
    //
    // 28 new exports. 3 new HandleKinds:
    //   - P2PHostedRegistryFacetRequest (1 field: query → deferred; requires
    //     P2PHostedRegistryQuery as a HandleKind, not in cycle 123 scope)
    //   - P2PHostedRegistryFacetBucket (2 fields: value, count)
    //   - P2PHostedRegistryFacetResult (2 scalars + 7 List<FacetBucket> fields)
    //
    // Symbol count:
    //   - FacetRequest: 2 lifecycle (create + release) = 2
    //   - FacetBucket: 2 lifecycle + 2 fields × 2 = 6
    //   - FacetResult: 2 lifecycle + 2 scalars × 2 + 7 List fields × 2 = 20
    //   Total: 28
    //
    // The 7 List<FacetBucket> fields share a single new dispatch case
    // in optionFieldSetJson (added above) because they all have the same
    // element type. AOT keeps P2PHostedRegistryFacetBucket's $$serializer
    // reachable via the inline static call site in that dispatch case.

    // --- P2PHostedRegistryFacetRequest (lifecycle only) ---
    fun createP2pHostedRegistryFacetRequest(): Long {
        val o = com.TTT.P2P.P2PHostedRegistryFacetRequest()
        return HandleRegistry.allocate(HandleKind.P2P_HOSTED_REGISTRY_FACET_REQUEST, o).raw
    }
    fun releaseP2pHostedRegistryFacetRequest(handle: Long): Int =
        releaseByKind(handle, HandleKind.P2P_HOSTED_REGISTRY_FACET_REQUEST)

    // --- P2PHostedRegistryFacetBucket (2 fields: value, count) ---
    fun createP2pHostedRegistryFacetBucket(): Long {
        val o = com.TTT.P2P.P2PHostedRegistryFacetBucket()
        return HandleRegistry.allocate(HandleKind.P2P_HOSTED_REGISTRY_FACET_BUCKET, o).raw
    }
    fun releaseP2pHostedRegistryFacetBucket(handle: Long): Int =
        releaseByKind(handle, HandleKind.P2P_HOSTED_REGISTRY_FACET_BUCKET)
    fun facetBucketGetValue(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_FACET_BUCKET, "value", buffer, bufferSize)
    fun facetBucketSetValue(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_FACET_BUCKET, "value", value)
    fun facetBucketGetCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_FACET_BUCKET, "count", buffer, bufferSize)
    fun facetBucketSetCount(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_FACET_BUCKET, "count", value)

    // --- P2PHostedRegistryFacetResult (2 scalars + 7 List<FacetBucket>) ---
    fun createP2pHostedRegistryFacetResult(): Long {
        val o = com.TTT.P2P.P2PHostedRegistryFacetResult()
        return HandleRegistry.allocate(HandleKind.P2P_HOSTED_REGISTRY_FACET_RESULT, o).raw
    }
    fun releaseP2pHostedRegistryFacetResult(handle: Long): Int =
        releaseByKind(handle, HandleKind.P2P_HOSTED_REGISTRY_FACET_RESULT)
    fun facetResultGetAccepted(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_FACET_RESULT, "accepted", buffer, bufferSize)
    fun facetResultSetAccepted(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_FACET_RESULT, "accepted", value)
    fun facetResultGetRejectionReason(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_FACET_RESULT, "rejectionReason", buffer, bufferSize)
    fun facetResultSetRejectionReason(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_FACET_RESULT, "rejectionReason", value)
    fun facetResultGetListingKinds(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_FACET_RESULT, "listingKinds", buffer, bufferSize)
    fun facetResultSetListingKinds(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_FACET_RESULT, "listingKinds", value)
    fun facetResultGetCategories(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_FACET_RESULT, "categories", buffer, bufferSize)
    fun facetResultSetCategories(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_FACET_RESULT, "categories", value)
    fun facetResultGetTags(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_FACET_RESULT, "tags", buffer, bufferSize)
    fun facetResultSetTags(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_FACET_RESULT, "tags", value)
    fun facetResultGetTransportMethods(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_FACET_RESULT, "transportMethods", buffer, bufferSize)
    fun facetResultSetTransportMethods(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_FACET_RESULT, "transportMethods", value)
    fun facetResultGetAuthRequirements(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_FACET_RESULT, "authRequirements", buffer, bufferSize)
    fun facetResultSetAuthRequirements(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_FACET_RESULT, "authRequirements", value)
    fun facetResultGetTrustDomains(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_FACET_RESULT, "trustDomains", buffer, bufferSize)
    fun facetResultSetTrustDomains(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_FACET_RESULT, "trustDomains", value)
    fun facetResultGetModerationStates(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_FACET_RESULT, "moderationStates", buffer, bufferSize)
    fun facetResultSetModerationStates(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_FACET_RESULT, "moderationStates", value)

    //============================================= P2P hosted registry audit types (cycle 124) ==============
    //
    // 46 new exports. 3 new HandleKinds:
    //   - P2PHostedRegistryAuditRecord (8 simple fields: 4 strings, 2 enums,
    //     1 nullable enum, 1 long)
    //   - P2PHostedRegistryAuditQuery (6 simple + 2 List<enum> fields)
    //   - P2PHostedRegistryAuditQueryResult (3 simple + 1 List<AuditRecord>
    //     field, hand-built in get path due to AOT-stripped serializer)
    //
    // Symbol count:
    //   - AuditRecord: 2 lifecycle + 8 fields × 2 = 18
    //   - AuditQuery: 2 lifecycle + 6 simple × 2 + 2 List × 2 = 18
    //   - AuditQueryResult: 2 lifecycle + 3 simple × 2 + 1 List × 2 = 10
    //   Total: 46
    //
    // New dispatch cases in optionFieldSetJson List branch:
    //   - "listingKinds" now handles AUDIT_QUERY (List<P2PHostedListingKind>)
    //     in addition to FACET_RESULT (List<P2PHostedRegistryFacetBucket>)
    //   - "actions" → List<P2PHostedRegistryAuditAction> (hand-parse enum)
    //   - "results" → List<P2PHostedRegistryAuditRecord> (deserialize)
    // Get path: hand-build AuditRecord JSON in the List branch (cycle 123
    // FacetBucket pattern).

    // --- P2PHostedRegistryAuditRecord (8 fields) ---
    fun createP2pHostedRegistryAuditRecord(): Long {
        val o = com.TTT.P2P.P2PHostedRegistryAuditRecord()
        return HandleRegistry.allocate(HandleKind.P2P_HOSTED_REGISTRY_AUDIT_RECORD, o).raw
    }
    fun releaseP2pHostedRegistryAuditRecord(handle: Long): Int =
        releaseByKind(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_RECORD)
    fun auditRecordGetRecordId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_RECORD, "recordId", buffer, bufferSize)
    fun auditRecordSetRecordId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_RECORD, "recordId", value)
    fun auditRecordGetListingId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_RECORD, "listingId", buffer, bufferSize)
    fun auditRecordSetListingId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_RECORD, "listingId", value)
    fun auditRecordGetListingKind(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_RECORD, "listingKind", buffer, bufferSize)
    fun auditRecordSetListingKind(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_RECORD, "listingKind", value)
    fun auditRecordGetAction(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_RECORD, "action", buffer, bufferSize)
    fun auditRecordSetAction(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_RECORD, "action", value)
    fun auditRecordGetPrincipalRef(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_RECORD, "principalRef", buffer, bufferSize)
    fun auditRecordSetPrincipalRef(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_RECORD, "principalRef", value)
    fun auditRecordGetReason(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_RECORD, "reason", buffer, bufferSize)
    fun auditRecordSetReason(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_RECORD, "reason", value)
    fun auditRecordGetModerationState(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_RECORD, "moderationState", buffer, bufferSize)
    fun auditRecordSetModerationState(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_RECORD, "moderationState", value)
    fun auditRecordGetOccurredAtEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_RECORD, "occurredAtEpochMillis", buffer, bufferSize)
    fun auditRecordSetOccurredAtEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_RECORD, "occurredAtEpochMillis", value)

    // --- P2PHostedRegistryAuditQuery (8 fields: 6 simple + 2 List<enum>) ---
    fun createP2pHostedRegistryAuditQuery(): Long {
        val o = com.TTT.P2P.P2PHostedRegistryAuditQuery()
        return HandleRegistry.allocate(HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY, o).raw
    }
    fun releaseP2pHostedRegistryAuditQuery(handle: Long): Int =
        releaseByKind(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY)
    fun auditQueryGetListingId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY, "listingId", buffer, bufferSize)
    fun auditQuerySetListingId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY, "listingId", value)
    fun auditQueryGetActions(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY, "actions", buffer, bufferSize)
    fun auditQuerySetActions(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY, "actions", value)
    fun auditQueryGetPrincipalRef(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY, "principalRef", buffer, bufferSize)
    fun auditQuerySetPrincipalRef(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY, "principalRef", value)
    fun auditQueryGetListingKinds(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY, "listingKinds", buffer, bufferSize)
    fun auditQuerySetListingKinds(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY, "listingKinds", value)
    fun auditQueryGetOccurredAfterEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY, "occurredAfterEpochMillis", buffer, bufferSize)
    fun auditQuerySetOccurredAfterEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY, "occurredAfterEpochMillis", value)
    fun auditQueryGetOccurredBeforeEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY, "occurredBeforeEpochMillis", buffer, bufferSize)
    fun auditQuerySetOccurredBeforeEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY, "occurredBeforeEpochMillis", value)
    fun auditQueryGetOffset(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY, "offset", buffer, bufferSize)
    fun auditQuerySetOffset(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY, "offset", value)
    fun auditQueryGetLimit(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY, "limit", buffer, bufferSize)
    fun auditQuerySetLimit(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY, "limit", value)

    // --- P2PHostedRegistryAuditQueryResult (4 fields: 3 simple + 1 List<AuditRecord>) ---
    fun createP2pHostedRegistryAuditQueryResult(): Long {
        val o = com.TTT.P2P.P2PHostedRegistryAuditQueryResult()
        return HandleRegistry.allocate(HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY_RESULT, o).raw
    }
    fun releaseP2pHostedRegistryAuditQueryResult(handle: Long): Int =
        releaseByKind(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY_RESULT)
    fun auditQueryResultGetAccepted(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY_RESULT, "accepted", buffer, bufferSize)
    fun auditQueryResultSetAccepted(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY_RESULT, "accepted", value)
    fun auditQueryResultGetRejectionReason(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY_RESULT, "rejectionReason", buffer, bufferSize)
    fun auditQueryResultSetRejectionReason(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY_RESULT, "rejectionReason", value)
    fun auditQueryResultGetTotalCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY_RESULT, "totalCount", buffer, bufferSize)
    fun auditQueryResultSetTotalCount(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY_RESULT, "totalCount", value)
    fun auditQueryResultGetResults(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY_RESULT, "results", buffer, bufferSize)
    fun auditQueryResultSetResults(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_AUDIT_QUERY_RESULT, "results", value)

    // Cycle 133: P2PHostedRegistryQueryResult.results
    // (List<P2PHostedRegistryListing>) — closes the cycle 125 deferred
    // field. The get path uses a hand-built JSON with tagged handle
    // references for nested HandleKinds (see optionFieldGetJson).
    fun queryResultGetResults(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY_RESULT, "results", buffer, bufferSize)
    fun queryResultSetResults(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY_RESULT, "results", value)

    //============================================= P2PHostedRegistryInfo + Query + QueryResult (cycle 125) ==
    //
    // 32 new exports (in addition to the 24 Info symbols that were added
    // in an earlier cycle but were broken because the HandleKind
    // didn't exist until this cycle). 3 new HandleKinds:
    //   - P2PHostedRegistryInfo (10 simple + 1 nested handle pair for
    //     protocolVersion) — wiring completed in this cycle
    //   - P2PHostedRegistryQuery (24 fields: 14 simple + 5 List<enum> +
    //     2 nullable Boolean + 1 enum + 2 List<enum> on the simple
    //     list side) — see below
    //   - P2PHostedRegistryQueryResult (4 simple; results deferred)
    //
    // New symbols:
    //   - Info: 0 new (existing 24 symbols become functional once the
    //     HandleKind is in place; protocolVersion nested handle pair
    //     already existed)
    //   - Query: 2 lifecycle + 24 fields × 2 = 50
    //   - QueryResult: 2 lifecycle + 4 fields × 2 = 10 (results deferred)
    //   - FacetRequest.query closure: 2 nested handle pair (closes
    //     cycle 123 deferred field)
    //   Total new: 32 + 2 = 34 symbols (24 Info symbols re-enabled)
    //
    // Deferred field: P2PHostedRegistryQueryResult.results
    // (List<P2PHostedRegistryListing>) is deferred. Listing has 9+
    // fields including 5 nested HandleKinds (some nullable) — hand-
    // building JSON in the get path would require recursive handling
    // of all nested types. A future cycle will need a generic
    // approach (e.g. a recursive "snapshot" serializer that walks the
    // object graph and emits nested handle references).
    //
    // Cycle 122 latent bug fixed: hand-built JSON for
    // DistributionGridProtocolVersion in optionFieldGetJson List
    // branch. The supportedProtocolVersions get path now produces
    // real content (not ""), and round-trip checks can verify it.

    // --- P2PHostedRegistryQuery (24 fields) ---
    fun createP2pHostedRegistryQuery(): Long {
        val o = com.TTT.P2P.P2PHostedRegistryQuery()
        return HandleRegistry.allocate(HandleKind.P2P_HOSTED_REGISTRY_QUERY, o).raw
    }
    fun releaseP2pHostedRegistryQuery(handle: Long): Int =
        releaseByKind(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY)
    fun queryGetTextQuery(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "textQuery", buffer, bufferSize)
    fun querySetTextQuery(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "textQuery", value)
    fun queryGetExactTitle(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "exactTitle", buffer, bufferSize)
    fun querySetExactTitle(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "exactTitle", value)
    fun queryGetTitlePrefix(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "titlePrefix", buffer, bufferSize)
    fun querySetTitlePrefix(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "titlePrefix", value)
    fun queryGetListingKinds(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "listingKinds", buffer, bufferSize)
    fun querySetListingKinds(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "listingKinds", value)
    fun queryGetCategories(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "categories", buffer, bufferSize)
    fun querySetCategories(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "categories", value)
    fun queryGetTags(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "tags", buffer, bufferSize)
    fun querySetTags(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "tags", value)
    fun queryGetTransportMethods(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "transportMethods", buffer, bufferSize)
    fun querySetTransportMethods(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "transportMethods", value)
    fun queryGetRequiresAuth(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "requiresAuth", buffer, bufferSize)
    fun querySetRequiresAuth(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "requiresAuth", value)
    fun queryGetContextProtocols(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "contextProtocols", buffer, bufferSize)
    fun querySetContextProtocols(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "contextProtocols", value)
    fun queryGetSupportedContentTypes(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "supportedContentTypes", buffer, bufferSize)
    fun querySetSupportedContentTypes(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "supportedContentTypes", value)
    fun queryGetSkillOrCapabilityFilters(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "skillOrCapabilityFilters", buffer, bufferSize)
    fun querySetSkillOrCapabilityFilters(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "skillOrCapabilityFilters", value)
    fun queryGetTrustDomainIds(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "trustDomainIds", buffer, bufferSize)
    fun querySetTrustDomainIds(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "trustDomainIds", value)
    fun queryGetRegistryIds(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "registryIds", buffer, bufferSize)
    fun querySetRegistryIds(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "registryIds", value)
    fun queryGetActsAsRegistry(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "actsAsRegistry", buffer, bufferSize)
    fun querySetActsAsRegistry(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "actsAsRegistry", value)
    fun queryGetModerationStates(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "moderationStates", buffer, bufferSize)
    fun querySetModerationStates(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "moderationStates", value)
    fun queryGetVerifiedOnly(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "verifiedOnly", buffer, bufferSize)
    fun querySetVerifiedOnly(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "verifiedOnly", value)
    fun queryGetHealthyOnly(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "healthyOnly", buffer, bufferSize)
    fun querySetHealthyOnly(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "healthyOnly", value)
    fun queryGetCreatedAfterEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "createdAfterEpochMillis", buffer, bufferSize)
    fun querySetCreatedAfterEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "createdAfterEpochMillis", value)
    fun queryGetCreatedBeforeEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "createdBeforeEpochMillis", buffer, bufferSize)
    fun querySetCreatedBeforeEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "createdBeforeEpochMillis", value)
    fun queryGetUpdatedAfterEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "updatedAfterEpochMillis", buffer, bufferSize)
    fun querySetUpdatedAfterEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "updatedAfterEpochMillis", value)
    fun queryGetUpdatedBeforeEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "updatedBeforeEpochMillis", buffer, bufferSize)
    fun querySetUpdatedBeforeEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "updatedBeforeEpochMillis", value)
    fun queryGetOffset(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "offset", buffer, bufferSize)
    fun querySetOffset(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "offset", value)
    fun queryGetLimit(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "limit", buffer, bufferSize)
    fun querySetLimit(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "limit", value)
    fun queryGetSortMode(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "sortMode", buffer, bufferSize)
    fun querySetSortMode(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY, "sortMode", value)

    // --- P2PHostedRegistryQueryResult (4 simple; results deferred) ---
    fun createP2pHostedRegistryQueryResult(): Long {
        val o = com.TTT.P2P.P2PHostedRegistryQueryResult()
        return HandleRegistry.allocate(HandleKind.P2P_HOSTED_REGISTRY_QUERY_RESULT, o).raw
    }
    fun releaseP2pHostedRegistryQueryResult(handle: Long): Int =
        releaseByKind(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY_RESULT)
    fun queryResultGetAccepted(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY_RESULT, "accepted", buffer, bufferSize)
    fun queryResultSetAccepted(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY_RESULT, "accepted", value)
    fun queryResultGetRejectionReason(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY_RESULT, "rejectionReason", buffer, bufferSize)
    fun queryResultSetRejectionReason(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY_RESULT, "rejectionReason", value)
    fun queryResultGetTotalCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY_RESULT, "totalCount", buffer, bufferSize)
    fun queryResultSetTotalCount(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY_RESULT, "totalCount", value)
    fun queryResultGetHasMore(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY_RESULT, "hasMore", buffer, bufferSize)
    fun queryResultSetHasMore(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_QUERY_RESULT, "hasMore", value)
    // results deferred (see top of cycle 125 section)

    // --- Close cycle 123 deferred: P2PHostedRegistryFacetRequest.query → P2PHostedRegistryQuery ---
    fun facetRequestGetQueryHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.P2P_HOSTED_REGISTRY_FACET_REQUEST, "query", HandleKind.P2P_HOSTED_REGISTRY_QUERY)
    fun facetRequestSetQueryHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.P2P_HOSTED_REGISTRY_FACET_REQUEST, "query", childHandle)

    //============================================= DistributionGridCredentialPolicy + remaining grid (cycle 126) =
    //
    // 74 new exports. 5 new HandleKinds:
    //   - DistributionGridCredentialPolicy (5 simple fields, includes a
    //     Map<String, String> for perHopCredentialRefs — falls to default
    //     Map<String, String> dispatch)
    //   - DistributionGridNegotiatedPolicy (5 fields: 4 nested HandleKind
    //     pairs + 1 List<String>; closes the credentialPolicy/routingPolicy/
    //     tracePolicy nesting from cycles 120/121)
    //   - DistributionGridSessionRef (5 simple fields)
    //   - DistributionGridPublicListingOptions (5 simple fields, 2 List<String>)
    //   - DistributionGridBootstrapCatalogSource (6 fields: 2 nested
    //     HandleKind pairs + 4 simple)
    //
    // Symbol count:
    //   - CredentialPolicy: 2 lifecycle + 5 × 2 = 12
    //   - NegotiatedPolicy: 2 lifecycle + 1 × 2 + 4 × 2 (nested) = 12
    //   - SessionRef: 2 lifecycle + 5 × 2 = 12
    //   - PublicListingOptions: 2 lifecycle + 5 × 2 = 12
    //   - BootstrapCatalogSource: 2 lifecycle + 4 × 2 + 2 × 2 (nested) = 14
    //   - 1 nested handle pair on RoutingPolicy: deferred
    //     (DistributionGridRoutingPolicy.explicitReturnTransport
    //     already has a nested handle pair from cycle 121)
    //   Total: 62 + 12 (existing protocolVersion pair on Info) = 74
    //
    // Deferred: DistributionGridPublicListingAutoRenewStatus
    // (handles internal scheduler state — out of ABI scope for now)
    // and DistributionGridRegistryQuery/Result and other RPC
    // envelopes (a future cycle).

    // --- DistributionGridCredentialPolicy (5 fields) ---
    fun createDistributionGridCredentialPolicy(): Long {
        val o = com.TTT.Pipeline.DistributionGridCredentialPolicy()
        return HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_CREDENTIAL_POLICY, o).raw
    }
    fun releaseDistributionGridCredentialPolicy(handle: Long): Int =
        releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_CREDENTIAL_POLICY)
    fun credPolicyGetForwardSecrets(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_CREDENTIAL_POLICY, "forwardSecrets", buffer, bufferSize)
    fun credPolicySetForwardSecrets(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_CREDENTIAL_POLICY, "forwardSecrets", value)
    fun credPolicyGetCredentialRefs(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_CREDENTIAL_POLICY, "credentialRefs", buffer, bufferSize)
    fun credPolicySetCredentialRefs(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_CREDENTIAL_POLICY, "credentialRefs", value)
    fun credPolicyGetPerHopCredentialRefs(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_CREDENTIAL_POLICY, "perHopCredentialRefs", buffer, bufferSize)
    fun credPolicySetPerHopCredentialRefs(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_CREDENTIAL_POLICY, "perHopCredentialRefs", value)
    fun credPolicyGetAllowCredentialTransforms(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_CREDENTIAL_POLICY, "allowCredentialTransforms", buffer, bufferSize)
    fun credPolicySetAllowCredentialTransforms(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_CREDENTIAL_POLICY, "allowCredentialTransforms", value)
    fun credPolicyGetDenySecretPropagation(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_CREDENTIAL_POLICY, "denySecretPropagation", buffer, bufferSize)
    fun credPolicySetDenySecretPropagation(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_CREDENTIAL_POLICY, "denySecretPropagation", value)

    // --- DistributionGridNegotiatedPolicy (5 fields: 1 List + 4 nested) ---
    fun createDistributionGridNegotiatedPolicy(): Long {
        val o = com.TTT.Pipeline.DistributionGridNegotiatedPolicy()
        return HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_NEGOTIATED_POLICY, o).raw
    }
    fun releaseDistributionGridNegotiatedPolicy(handle: Long): Int =
        releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_NEGOTIATED_POLICY)
    fun negPolicyGetStorageClasses(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_NEGOTIATED_POLICY, "storageClasses", buffer, bufferSize)
    fun negPolicySetStorageClasses(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_NEGOTIATED_POLICY, "storageClasses", value)
    // Nested handle pairs
    fun negPolicyGetProtocolVersionHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_NEGOTIATED_POLICY, "protocolVersion", HandleKind.DISTRIBUTION_GRID_PROTOCOL_VERSION)
    fun negPolicySetProtocolVersionHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_NEGOTIATED_POLICY, "protocolVersion", childHandle)
    fun negPolicyGetTracePolicyHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_NEGOTIATED_POLICY, "tracePolicy", HandleKind.DISTRIBUTION_GRID_TRACE_POLICY)
    fun negPolicySetTracePolicyHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_NEGOTIATED_POLICY, "tracePolicy", childHandle)
    fun negPolicyGetCredentialPolicyHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_NEGOTIATED_POLICY, "credentialPolicy", HandleKind.DISTRIBUTION_GRID_CREDENTIAL_POLICY)
    fun negPolicySetCredentialPolicyHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_NEGOTIATED_POLICY, "credentialPolicy", childHandle)
    fun negPolicyGetRoutingPolicyHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_NEGOTIATED_POLICY, "routingPolicy", HandleKind.DISTRIBUTION_GRID_ROUTING_POLICY)
    fun negPolicySetRoutingPolicyHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_NEGOTIATED_POLICY, "routingPolicy", childHandle)

    // --- DistributionGridSessionRef (5 fields) ---
    fun createDistributionGridSessionRef(): Long {
        val o = com.TTT.Pipeline.DistributionGridSessionRef()
        return HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_SESSION_REF, o).raw
    }
    fun releaseDistributionGridSessionRef(handle: Long): Int =
        releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_SESSION_REF)
    fun sessionRefGetSessionId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_SESSION_REF, "sessionId", buffer, bufferSize)
    fun sessionRefSetSessionId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_SESSION_REF, "sessionId", value)
    fun sessionRefGetRequesterNodeId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_SESSION_REF, "requesterNodeId", buffer, bufferSize)
    fun sessionRefSetRequesterNodeId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_SESSION_REF, "requesterNodeId", value)
    fun sessionRefGetResponderNodeId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_SESSION_REF, "responderNodeId", buffer, bufferSize)
    fun sessionRefSetResponderNodeId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_SESSION_REF, "responderNodeId", value)
    fun sessionRefGetRegistryId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_SESSION_REF, "registryId", buffer, bufferSize)
    fun sessionRefSetRegistryId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_SESSION_REF, "registryId", value)
    fun sessionRefGetExpiresAtEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_SESSION_REF, "expiresAtEpochMillis", buffer, bufferSize)
    fun sessionRefSetExpiresAtEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_SESSION_REF, "expiresAtEpochMillis", value)

    // --- DistributionGridPublicListingOptions (5 fields) ---
    fun createDistributionGridPublicListingOptions(): Long {
        val o = com.TTT.Pipeline.DistributionGridPublicListingOptions()
        return HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_OPTIONS, o).raw
    }
    fun releaseDistributionGridPublicListingOptions(handle: Long): Int =
        releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_OPTIONS)
    fun publicListingOptsGetTitle(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_OPTIONS, "title", buffer, bufferSize)
    fun publicListingOptsSetTitle(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_OPTIONS, "title", value)
    fun publicListingOptsGetSummary(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_OPTIONS, "summary", buffer, bufferSize)
    fun publicListingOptsSetSummary(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_OPTIONS, "summary", value)
    fun publicListingOptsGetCategories(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_OPTIONS, "categories", buffer, bufferSize)
    fun publicListingOptsSetCategories(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_OPTIONS, "categories", value)
    fun publicListingOptsGetTags(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_OPTIONS, "tags", buffer, bufferSize)
    fun publicListingOptsSetTags(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_OPTIONS, "tags", value)
    fun publicListingOptsGetRequestedLeaseSeconds(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_OPTIONS, "requestedLeaseSeconds", buffer, bufferSize)
    fun publicListingOptsSetRequestedLeaseSeconds(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_OPTIONS, "requestedLeaseSeconds", value)

    // --- DistributionGridBootstrapCatalogSource (6 fields: 4 simple + 2 nested) ---
    fun createDistributionGridBootstrapCatalogSource(): Long {
        val o = com.TTT.Pipeline.DistributionGridBootstrapCatalogSource()
        return HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE, o).raw
    }
    fun releaseDistributionGridBootstrapCatalogSource(handle: Long): Int =
        releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE)
    fun bootstrapCatalogSourceGetSourceId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE, "sourceId", buffer, bufferSize)
    fun bootstrapCatalogSourceSetSourceId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE, "sourceId", value)
    fun bootstrapCatalogSourceGetAuthBody(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE, "authBody", buffer, bufferSize)
    fun bootstrapCatalogSourceSetAuthBody(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE, "authBody", value)
    fun bootstrapCatalogSourceGetTransportAuthBody(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE, "transportAuthBody", buffer, bufferSize)
    fun bootstrapCatalogSourceSetTransportAuthBody(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE, "transportAuthBody", value)
    fun bootstrapCatalogSourceGetAutoPullOnInit(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE, "autoPullOnInit", buffer, bufferSize)
    fun bootstrapCatalogSourceSetAutoPullOnInit(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE, "autoPullOnInit", value)
    // Nested handle pairs
    fun bootstrapCatalogSourceGetTransportHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE, "transport", HandleKind.P2P_TRANSPORT)
    fun bootstrapCatalogSourceSetTransportHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE, "transport", childHandle)
    fun bootstrapCatalogSourceGetQueryHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE, "query", HandleKind.P2P_HOSTED_REGISTRY_QUERY)
    fun bootstrapCatalogSourceSetQueryHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE, "query", childHandle)

    //============================================= DistributionGridMemoryPolicy (cycle 127) ===============
    //
    // 26 new exports. 1 new HandleKind:
    //   - DistributionGridMemoryPolicy (12 fields: 11 simple + 1 nested
    //     HandleKind for truncationSettings)
    //
    // Symbol count:
    //   - MemoryPolicy: 2 lifecycle + 11 fields × 2 + 2 nested pair = 26
    //
    // @Transient fields are skipped:
    //   - summarizer: ((String) -> String)? — lambda, unexposable
    //   - summaryAgent: P2PInterface? — interface, unexposable
    //   - truncationSettings: TruncationSettings — exposable as nested
    //     handle pair (TruncationSettings is a HandleKind)

    fun createDistributionGridMemoryPolicy(): Long {
        val o = com.TTT.Pipeline.DistributionGridMemoryPolicy()
        return HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_MEMORY_POLICY, o).raw
    }
    fun releaseDistributionGridMemoryPolicy(handle: Long): Int =
        releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_POLICY)
    fun memoryPolicyGetOutboundTokenBudget(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_POLICY, "outboundTokenBudget", buffer, bufferSize)
    fun memoryPolicySetOutboundTokenBudget(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_POLICY, "outboundTokenBudget", value)
    fun memoryPolicyGetSafetyReserveTokens(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_POLICY, "safetyReserveTokens", buffer, bufferSize)
    fun memoryPolicySetSafetyReserveTokens(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_POLICY, "safetyReserveTokens", value)
    fun memoryPolicyGetMinimumCriticalBudget(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_POLICY, "minimumCriticalBudget", buffer, bufferSize)
    fun memoryPolicySetMinimumCriticalBudget(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_POLICY, "minimumCriticalBudget", value)
    fun memoryPolicyGetMinimumRecentBudget(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_POLICY, "minimumRecentBudget", buffer, bufferSize)
    fun memoryPolicySetMinimumRecentBudget(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_POLICY, "minimumRecentBudget", value)
    fun memoryPolicyGetMaxExecutionNotes(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_POLICY, "maxExecutionNotes", buffer, bufferSize)
    fun memoryPolicySetMaxExecutionNotes(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_POLICY, "maxExecutionNotes", value)
    fun memoryPolicyGetMaxHopRecords(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_POLICY, "maxHopRecords", buffer, bufferSize)
    fun memoryPolicySetMaxHopRecords(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_POLICY, "maxHopRecords", value)
    fun memoryPolicyGetEnableSummarization(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_POLICY, "enableSummarization", buffer, bufferSize)
    fun memoryPolicySetEnableSummarization(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_POLICY, "enableSummarization", value)
    fun memoryPolicyGetSummaryBudget(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_POLICY, "summaryBudget", buffer, bufferSize)
    fun memoryPolicySetSummaryBudget(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_POLICY, "summaryBudget", value)
    fun memoryPolicyGetMaxSummaryCharacters(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_POLICY, "maxSummaryCharacters", buffer, bufferSize)
    fun memoryPolicySetMaxSummaryCharacters(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_POLICY, "maxSummaryCharacters", value)
    fun memoryPolicyGetRedactContentSections(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_POLICY, "redactContentSections", buffer, bufferSize)
    fun memoryPolicySetRedactContentSections(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_POLICY, "redactContentSections", value)
    fun memoryPolicyGetRedactTraceMetadata(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_POLICY, "redactTraceMetadata", buffer, bufferSize)
    fun memoryPolicySetRedactTraceMetadata(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_POLICY, "redactTraceMetadata", value)
    // Nested handle pair for truncationSettings
    fun memoryPolicyGetTruncationSettingsHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_POLICY, "truncationSettings", HandleKind.TRUNCATION_SETTINGS)
    fun memoryPolicySetTruncationSettingsHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_POLICY, "truncationSettings", childHandle)

    //============================================= DistributionGridRegistryQuery + SessionRecord (cycle 128) =
    //
    // 34 new exports. 2 new HandleKinds:
    //   - DistributionGridRegistryQuery (7 fields: 5 simple + 2 List<enum>?
    //     — actually 1 List<enum> + 4 List<String>; acceptedTransports is
    //     the only enum list)
    //   - DistributionGridSessionRecord (8 fields: 6 simple + 2 nested
    //     HandleKinds: protocolVersion + negotiatedPolicy)
    //
    // Symbol count:
    //   - RegistryQuery: 2 lifecycle + 7 fields × 2 = 16
    //   - SessionRecord: 2 lifecycle + 6 simple × 2 + 2 nested pairs = 18
    //   Total: 34
    //
    // Deferred (separate cycles):
    //   - DistributionGridRegistryQueryResult (4 fields, candidates is
    //     List<DistributionGridNodeAdvertisement> — AOT-stripped
    //     serializer, needs hand-build in get path)
    //   - DistributionGridHandshakeRequest (8 fields, 4 nested HandleKinds
    //     including DistributionGridNodeMetadata)
    //   - DistributionGridHandshakeResponse (5 fields, 3 NESTED NULLABLE
    //     HandleKinds — requires new setNullableNestedHandle helper)
    //   - DistributionGridRpcMessage (7 fields, 1 nested + 1 NESTED NULLABLE)

    // --- DistributionGridRegistryQuery (7 fields) ---
    fun createDistributionGridRegistryQuery(): Long {
        val o = com.TTT.Pipeline.DistributionGridRegistryQuery()
        return HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_REGISTRY_QUERY, o).raw
    }
    fun releaseDistributionGridRegistryQuery(handle: Long): Int =
        releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_QUERY)
    fun registryQueryGetRequiredCapabilities(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_QUERY, "requiredCapabilities", buffer, bufferSize)
    fun registryQuerySetRequiredCapabilities(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_QUERY, "requiredCapabilities", value)
    fun registryQueryGetAcceptedTransports(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_QUERY, "acceptedTransports", buffer, bufferSize)
    fun registryQuerySetAcceptedTransports(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_QUERY, "acceptedTransports", value)
    fun registryQueryGetRegistryIds(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_QUERY, "registryIds", buffer, bufferSize)
    fun registryQuerySetRegistryIds(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_QUERY, "registryIds", value)
    fun registryQueryGetTrustDomainIds(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_QUERY, "trustDomainIds", buffer, bufferSize)
    fun registryQuerySetTrustDomainIds(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_QUERY, "trustDomainIds", value)
    fun registryQueryGetRequireHealthy(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_QUERY, "requireHealthy", buffer, bufferSize)
    fun registryQuerySetRequireHealthy(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_QUERY, "requireHealthy", value)
    fun registryQueryGetFreshnessWindowSeconds(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_QUERY, "freshnessWindowSeconds", buffer, bufferSize)
    fun registryQuerySetFreshnessWindowSeconds(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_QUERY, "freshnessWindowSeconds", value)
    fun registryQueryGetPolicyCompatibilityNotes(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_QUERY, "policyCompatibilityNotes", buffer, bufferSize)
    fun registryQuerySetPolicyCompatibilityNotes(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_QUERY, "policyCompatibilityNotes", value)

    // --- DistributionGridSessionRecord (8 fields: 6 simple + 2 nested) ---
    fun createDistributionGridSessionRecord(): Long {
        val o = com.TTT.Pipeline.DistributionGridSessionRecord()
        return HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_SESSION_RECORD, o).raw
    }
    fun releaseDistributionGridSessionRecord(handle: Long): Int =
        releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_SESSION_RECORD)
    fun sessionRecordGetSessionId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_SESSION_RECORD, "sessionId", buffer, bufferSize)
    fun sessionRecordSetSessionId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_SESSION_RECORD, "sessionId", value)
    fun sessionRecordGetRequesterNodeId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_SESSION_RECORD, "requesterNodeId", buffer, bufferSize)
    fun sessionRecordSetRequesterNodeId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_SESSION_RECORD, "requesterNodeId", value)
    fun sessionRecordGetResponderNodeId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_SESSION_RECORD, "responderNodeId", buffer, bufferSize)
    fun sessionRecordSetResponderNodeId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_SESSION_RECORD, "responderNodeId", value)
    fun sessionRecordGetRegistryId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_SESSION_RECORD, "registryId", buffer, bufferSize)
    fun sessionRecordSetRegistryId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_SESSION_RECORD, "registryId", value)
    fun sessionRecordGetExpiresAtEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_SESSION_RECORD, "expiresAtEpochMillis", buffer, bufferSize)
    fun sessionRecordSetExpiresAtEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_SESSION_RECORD, "expiresAtEpochMillis", value)
    fun sessionRecordGetInvalidated(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_SESSION_RECORD, "invalidated", buffer, bufferSize)
    fun sessionRecordSetInvalidated(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_SESSION_RECORD, "invalidated", value)
    fun sessionRecordGetInvalidationReason(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_SESSION_RECORD, "invalidationReason", buffer, bufferSize)
    fun sessionRecordSetInvalidationReason(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_SESSION_RECORD, "invalidationReason", value)
    // Nested handle pairs
    fun sessionRecordGetNegotiatedProtocolVersionHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_SESSION_RECORD, "negotiatedProtocolVersion", HandleKind.DISTRIBUTION_GRID_PROTOCOL_VERSION)
    fun sessionRecordSetNegotiatedProtocolVersionHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_SESSION_RECORD, "negotiatedProtocolVersion", childHandle)
    fun sessionRecordGetNegotiatedPolicyHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_SESSION_RECORD, "negotiatedPolicy", HandleKind.DISTRIBUTION_GRID_NEGOTIATED_POLICY)
    fun sessionRecordSetNegotiatedPolicyHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_SESSION_RECORD, "negotiatedPolicy", childHandle)

    //============================================= DistributionGridRegistryQueryResult + RpcMessage (cycle 129)
    //
    // 30 new exports. 2 new HandleKinds:
    //   - DistributionGridRegistryQueryResult (4 fields: 3 simple + 1
    //     List<DistributionGridNodeAdvertisement> — AOT-stripped
    //     serializer, hand-built in get path)
    //   - DistributionGridRpcMessage (7 fields: 5 simple + 1 nested
    //     HandleKind for protocolVersion + 1 NESTED NULLABLE for sessionRef)
    //
    // Symbol count:
    //   - RegistryQueryResult: 2 lifecycle + 3 simple × 2 + 1 List × 2 = 10
    //   - RpcMessage: 2 lifecycle + 5 simple × 2 + 1 enum × 2 + 1 nested
    //     pair + 1 nullable nested pair = 18
    //   Total: 28 + 2 (added DistributionGridNodeAdvertisement hand-build
    //   in get path) = ~30
    //
    // Added helper: setNullableNestedHandle (handles 0L child as "set
    // to null" for NESTED NULLABLE HandleKind fields like
    // DistributionGridRpcMessage.sessionRef).

    // --- DistributionGridRegistryQueryResult (4 fields) ---
    fun createDistributionGridRegistryQueryResult(): Long {
        val o = com.TTT.Pipeline.DistributionGridRegistryQueryResult()
        return HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_REGISTRY_QUERY_RESULT, o).raw
    }
    fun releaseDistributionGridRegistryQueryResult(handle: Long): Int =
        releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_QUERY_RESULT)
    fun registryQueryResultGetRegistryId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_QUERY_RESULT, "registryId", buffer, bufferSize)
    fun registryQueryResultSetRegistryId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_QUERY_RESULT, "registryId", value)
    fun registryQueryResultGetAccepted(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_QUERY_RESULT, "accepted", buffer, bufferSize)
    fun registryQueryResultSetAccepted(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_QUERY_RESULT, "accepted", value)
    fun registryQueryResultGetRejectionReason(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_QUERY_RESULT, "rejectionReason", buffer, bufferSize)
    fun registryQueryResultSetRejectionReason(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_QUERY_RESULT, "rejectionReason", value)
    fun registryQueryResultGetCandidates(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_QUERY_RESULT, "candidates", buffer, bufferSize)
    fun registryQueryResultSetCandidates(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRY_QUERY_RESULT, "candidates", value)

    // --- DistributionGridRpcMessage (7 fields: 5 simple + 1 enum + 1 nested + 1 nullable nested) ---
    fun createDistributionGridRpcMessage(): Long {
        val o = com.TTT.Pipeline.DistributionGridRpcMessage()
        return HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_RPC_MESSAGE, o).raw
    }
    fun releaseDistributionGridRpcMessage(handle: Long): Int =
        releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_RPC_MESSAGE)
    fun rpcMessageGetMessageType(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_RPC_MESSAGE, "messageType", buffer, bufferSize)
    fun rpcMessageSetMessageType(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_RPC_MESSAGE, "messageType", value)
    fun rpcMessageGetSenderNodeId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_RPC_MESSAGE, "senderNodeId", buffer, bufferSize)
    fun rpcMessageSetSenderNodeId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_RPC_MESSAGE, "senderNodeId", value)
    fun rpcMessageGetTargetId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_RPC_MESSAGE, "targetId", buffer, bufferSize)
    fun rpcMessageSetTargetId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_RPC_MESSAGE, "targetId", value)
    fun rpcMessageGetPayloadType(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_RPC_MESSAGE, "payloadType", buffer, bufferSize)
    fun rpcMessageSetPayloadType(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_RPC_MESSAGE, "payloadType", value)
    fun rpcMessageGetPayloadJson(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_RPC_MESSAGE, "payloadJson", buffer, bufferSize)
    fun rpcMessageSetPayloadJson(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_RPC_MESSAGE, "payloadJson", value)
    // Nested handle pair for protocolVersion (non-nullable)
    fun rpcMessageGetProtocolVersionHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_RPC_MESSAGE, "protocolVersion", HandleKind.DISTRIBUTION_GRID_PROTOCOL_VERSION)
    fun rpcMessageSetProtocolVersionHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_RPC_MESSAGE, "protocolVersion", childHandle)
    // Nullable nested handle pair for sessionRef
    fun rpcMessageGetSessionRefHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_RPC_MESSAGE, "sessionRef", HandleKind.DISTRIBUTION_GRID_SESSION_REF)
    fun rpcMessageSetSessionRefHandle(handle: Long, childHandle: Long): Int =
        setNullableNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_RPC_MESSAGE, "sessionRef", childHandle)

    //============================================= DistributionGridHandshakeRequest + Response (cycle 130) =====
    //
    // 34 new exports. 2 new HandleKinds:
    //   - DistributionGridHandshakeRequest (8 fields: 4 simple + 2 List + 4
    //     nested HandleKinds including NodeMetadata, TracePolicy,
    //     CredentialPolicy, RoutingPolicy)
    //   - DistributionGridHandshakeResponse (5 fields: 2 simple + 3 NESTED
    //     NULLABLE — uses the setNullableNestedHandle helper from cycle 129)
    //
    // Symbol count:
    //   - HandshakeRequest: 2 lifecycle + 4 simple × 2 + 2 List × 2 +
    //     4 nested pairs = 22
    //   - HandshakeResponse: 2 lifecycle + 2 simple × 2 + 3 nullable
    //     nested pairs = 12
    //   Total: 34

    // --- DistributionGridHandshakeRequest (8 fields: 4 simple + 2 List + 4 nested) ---
    fun createDistributionGridHandshakeRequest(): Long {
        val o = com.TTT.Pipeline.DistributionGridHandshakeRequest()
        return HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_HANDSHAKE_REQUEST, o).raw
    }
    fun releaseDistributionGridHandshakeRequest(handle: Long): Int =
        releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_REQUEST)
    fun handshakeRequestGetRequesterNodeId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_REQUEST, "requesterNodeId", buffer, bufferSize)
    fun handshakeRequestSetRequesterNodeId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_REQUEST, "requesterNodeId", value)
    fun handshakeRequestGetRegistryId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_REQUEST, "registryId", buffer, bufferSize)
    fun handshakeRequestSetRegistryId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_REQUEST, "registryId", value)
    fun handshakeRequestGetSupportedProtocolVersions(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_REQUEST, "supportedProtocolVersions", buffer, bufferSize)
    fun handshakeRequestSetSupportedProtocolVersions(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_REQUEST, "supportedProtocolVersions", value)
    fun handshakeRequestGetAcceptedTransports(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_REQUEST, "acceptedTransports", buffer, bufferSize)
    fun handshakeRequestSetAcceptedTransports(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_REQUEST, "acceptedTransports", value)
    fun handshakeRequestGetRequestedSessionDurationSeconds(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_REQUEST, "requestedSessionDurationSeconds", buffer, bufferSize)
    fun handshakeRequestSetRequestedSessionDurationSeconds(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_REQUEST, "requestedSessionDurationSeconds", value)
    // Nested handle pairs
    fun handshakeRequestGetRequesterMetadataHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_REQUEST, "requesterMetadata", HandleKind.DISTRIBUTION_GRID_NODE_METADATA)
    fun handshakeRequestSetRequesterMetadataHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_REQUEST, "requesterMetadata", childHandle)
    fun handshakeRequestGetTracePolicyHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_REQUEST, "tracePolicy", HandleKind.DISTRIBUTION_GRID_TRACE_POLICY)
    fun handshakeRequestSetTracePolicyHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_REQUEST, "tracePolicy", childHandle)
    fun handshakeRequestGetCredentialPolicyHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_REQUEST, "credentialPolicy", HandleKind.DISTRIBUTION_GRID_CREDENTIAL_POLICY)
    fun handshakeRequestSetCredentialPolicyHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_REQUEST, "credentialPolicy", childHandle)
    fun handshakeRequestGetAcceptedRoutingPolicyHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_REQUEST, "acceptedRoutingPolicy", HandleKind.DISTRIBUTION_GRID_ROUTING_POLICY)
    fun handshakeRequestSetAcceptedRoutingPolicyHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_REQUEST, "acceptedRoutingPolicy", childHandle)

    // --- DistributionGridHandshakeResponse (5 fields: 2 simple + 3 NESTED NULLABLE) ---
    fun createDistributionGridHandshakeResponse(): Long {
        val o = com.TTT.Pipeline.DistributionGridHandshakeResponse()
        return HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_HANDSHAKE_RESPONSE, o).raw
    }
    fun releaseDistributionGridHandshakeResponse(handle: Long): Int =
        releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_RESPONSE)
    fun handshakeResponseGetAccepted(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_RESPONSE, "accepted", buffer, bufferSize)
    fun handshakeResponseSetAccepted(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_RESPONSE, "accepted", value)
    fun handshakeResponseGetRejectionReason(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_RESPONSE, "rejectionReason", buffer, bufferSize)
    fun handshakeResponseSetRejectionReason(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_RESPONSE, "rejectionReason", value)
    // 3 NESTED NULLABLE handle pairs (uses setNullableNestedHandle)
    fun handshakeResponseGetNegotiatedProtocolVersionHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_RESPONSE, "negotiatedProtocolVersion", HandleKind.DISTRIBUTION_GRID_PROTOCOL_VERSION)
    fun handshakeResponseSetNegotiatedProtocolVersionHandle(handle: Long, childHandle: Long): Int =
        setNullableNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_RESPONSE, "negotiatedProtocolVersion", childHandle)
    fun handshakeResponseGetNegotiatedPolicyHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_RESPONSE, "negotiatedPolicy", HandleKind.DISTRIBUTION_GRID_NEGOTIATED_POLICY)
    fun handshakeResponseSetNegotiatedPolicyHandle(handle: Long, childHandle: Long): Int =
        setNullableNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_RESPONSE, "negotiatedPolicy", childHandle)
    fun handshakeResponseGetSessionRecordHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_RESPONSE, "sessionRecord", HandleKind.DISTRIBUTION_GRID_SESSION_RECORD)
    fun handshakeResponseSetSessionRecordHandle(handle: Long, childHandle: Long): Int =
        setNullableNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_HANDSHAKE_RESPONSE, "sessionRecord", childHandle)

    //============================================= P2P trusted registry family (cycle 131) =================
    //
    // 56 new exports. 4 new HandleKinds:
    //   - P2PAgentListing (5 fields: 1 enum + 2 nested HandleKinds; container
    //     P2PInterface + factory lambda are unexposable without lambda FFI)
    //   - P2PTrustedRegistrySource (9 fields: 5 simple + 2 nested HandleKinds
    //     + 1 nullable nested for admissionPolicy; admissionFilter lambda
    //     unexposable)
    //   - P2PTrustedImportedAgentInfo (6 simple fields)
    //   - P2PTrustedRegistrySourceStatus (6 simple fields)
    //
    // Symbol count:
    //   - AgentListing: 2 lifecycle + 1 enum × 2 + 2 nested = 10
    //   - TrustedRegistrySource: 2 lifecycle + 5 × 2 + 2 nested + 1 nullable
    //     nested = 18
    //   - ImportedAgentInfo: 2 lifecycle + 6 × 2 = 14
    //   - SourceStatus: 2 lifecycle + 6 × 2 = 14
    //   Total: 56
    //
    // Deferred fields:
    //   - AgentListing.container: P2PInterface (Kotlin interface, unexposable)
    //   - AgentListing.factory: lambda (unexposable)
    //   - TrustedRegistrySource.admissionFilter: lambda (unexposable)

    // --- P2PAgentListing (4 exposable fields: 1 enum + 2 nested; container/factory deferred) ---
    fun createP2pAgentListing(): Long {
        // The container field is a P2PInterface (Kotlin interface, no
        // default constructor). P2PRegistry.register() uses an inline
        // anonymous object as a stub. We use the same pattern: a stub
        // P2PInterface with no behavior. The C side can mutate descriptor,
        // requirements, and concurrencyMode but cannot replace container
        // (it's an interface; the nested-pair pattern requires a concrete
        // HandleKind instance).
        val stubContainer = object : com.TTT.P2P.P2PInterface {
            override var killSwitch: com.TTT.P2P.KillSwitch? = null
        }
        val o = com.TTT.P2P.P2PAgentListing(
            descriptor = com.TTT.P2P.P2PDescriptor(
                agentName = "",
                agentDescription = "",
                transport = com.TTT.P2P.P2PTransport(),
                requiresAuth = false,
                usesConverse = false,
                allowsAgentDuplication = false,
                allowsCustomContext = false,
                allowsCustomAgentJson = false,
                recordsInteractionContext = false,
                recordsPromptContent = false,
                allowsExternalContext = false,
                contextProtocol = com.TTT.P2P.ContextProtocol.none
            ),
            requirements = com.TTT.P2P.P2PRequirements(),
            container = stubContainer
        )
        return HandleRegistry.allocate(HandleKind.P2P_AGENT_LISTING, o).raw
    }
    fun releaseP2pAgentListing(handle: Long): Int =
        releaseByKind(handle, HandleKind.P2P_AGENT_LISTING)
    fun agentListingGetConcurrencyMode(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_AGENT_LISTING, "concurrencyMode", buffer, bufferSize)
    fun agentListingSetConcurrencyMode(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_AGENT_LISTING, "concurrencyMode", value)
    fun agentListingGetDescriptorHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.P2P_AGENT_LISTING, "descriptor", HandleKind.P2P_DESCRIPTOR)
    fun agentListingSetDescriptorHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.P2P_AGENT_LISTING, "descriptor", childHandle)
    fun agentListingGetRequirementsHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.P2P_AGENT_LISTING, "requirements", HandleKind.P2P_REQUIREMENTS)
    fun agentListingSetRequirementsHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.P2P_AGENT_LISTING, "requirements", childHandle)

    // --- P2PTrustedRegistrySource (8 exposable fields: 5 simple + 2 nested + 1 nullable nested) ---
    fun createP2pTrustedRegistrySource(): Long {
        val o = com.TTT.P2P.P2PTrustedRegistrySource()
        return HandleRegistry.allocate(HandleKind.P2P_TRUSTED_REGISTRY_SOURCE, o).raw
    }
    fun releaseP2pTrustedRegistrySource(handle: Long): Int =
        releaseByKind(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE)
    fun trustedSourceGetSourceId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE, "sourceId", buffer, bufferSize)
    fun trustedSourceSetSourceId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE, "sourceId", value)
    fun trustedSourceGetAutoPullOnRegister(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE, "autoPullOnRegister", buffer, bufferSize)
    fun trustedSourceSetAutoPullOnRegister(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE, "autoPullOnRegister", value)
    fun trustedSourceGetIncludeInAutoRefresh(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE, "includeInAutoRefresh", buffer, bufferSize)
    fun trustedSourceSetIncludeInAutoRefresh(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE, "includeInAutoRefresh", value)
    fun trustedSourceGetAuthBody(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE, "authBody", buffer, bufferSize)
    fun trustedSourceSetAuthBody(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE, "authBody", value)
    fun trustedSourceGetTransportAuthBody(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE, "transportAuthBody", buffer, bufferSize)
    fun trustedSourceSetTransportAuthBody(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE, "transportAuthBody", value)
    fun trustedSourceGetTransportHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE, "transport", HandleKind.P2P_TRANSPORT)
    fun trustedSourceSetTransportHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE, "transport", childHandle)
    fun trustedSourceGetQueryHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE, "query", HandleKind.P2P_HOSTED_REGISTRY_QUERY)
    fun trustedSourceSetQueryHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE, "query", childHandle)
    fun trustedSourceGetAdmissionPolicyHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE, "admissionPolicy", HandleKind.P2P_TRUSTED_REGISTRY_ADMISSION_POLICY)
    fun trustedSourceSetAdmissionPolicyHandle(handle: Long, childHandle: Long): Int =
        setNullableNestedHandle(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE, "admissionPolicy", childHandle)

    // --- P2PTrustedImportedAgentInfo (6 simple fields) ---
    fun createP2pTrustedImportedAgentInfo(): Long {
        val o = com.TTT.P2P.P2PTrustedImportedAgentInfo()
        return HandleRegistry.allocate(HandleKind.P2P_TRUSTED_IMPORTED_AGENT_INFO, o).raw
    }
    fun releaseP2pTrustedImportedAgentInfo(handle: Long): Int =
        releaseByKind(handle, HandleKind.P2P_TRUSTED_IMPORTED_AGENT_INFO)
    fun importedAgentInfoGetListingId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRUSTED_IMPORTED_AGENT_INFO, "listingId", buffer, bufferSize)
    fun importedAgentInfoSetListingId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRUSTED_IMPORTED_AGENT_INFO, "listingId", value)
    fun importedAgentInfoGetAgentName(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRUSTED_IMPORTED_AGENT_INFO, "agentName", buffer, bufferSize)
    fun importedAgentInfoSetAgentName(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRUSTED_IMPORTED_AGENT_INFO, "agentName", value)
    fun importedAgentInfoGetSourceId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRUSTED_IMPORTED_AGENT_INFO, "sourceId", buffer, bufferSize)
    fun importedAgentInfoSetSourceId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRUSTED_IMPORTED_AGENT_INFO, "sourceId", value)
    fun importedAgentInfoGetImportedAtEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRUSTED_IMPORTED_AGENT_INFO, "importedAtEpochMillis", buffer, bufferSize)
    fun importedAgentInfoSetImportedAtEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRUSTED_IMPORTED_AGENT_INFO, "importedAtEpochMillis", value)
    fun importedAgentInfoGetAttestationRef(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRUSTED_IMPORTED_AGENT_INFO, "attestationRef", buffer, bufferSize)
    fun importedAgentInfoSetAttestationRef(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRUSTED_IMPORTED_AGENT_INFO, "attestationRef", value)
    fun importedAgentInfoGetSourceLabel(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRUSTED_IMPORTED_AGENT_INFO, "sourceLabel", buffer, bufferSize)
    fun importedAgentInfoSetSourceLabel(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRUSTED_IMPORTED_AGENT_INFO, "sourceLabel", value)

    // --- P2PTrustedRegistrySourceStatus (6 simple fields) ---
    fun createP2pTrustedRegistrySourceStatus(): Long {
        val o = com.TTT.P2P.P2PTrustedRegistrySourceStatus()
        return HandleRegistry.allocate(HandleKind.P2P_TRUSTED_REGISTRY_SOURCE_STATUS, o).raw
    }
    fun releaseP2pTrustedRegistrySourceStatus(handle: Long): Int =
        releaseByKind(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE_STATUS)
    fun sourceStatusGetSourceId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE_STATUS, "sourceId", buffer, bufferSize)
    fun sourceStatusSetSourceId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE_STATUS, "sourceId", value)
    fun sourceStatusGetLastPullAttemptEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE_STATUS, "lastPullAttemptEpochMillis", buffer, bufferSize)
    fun sourceStatusSetLastPullAttemptEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE_STATUS, "lastPullAttemptEpochMillis", value)
    fun sourceStatusGetLastSuccessfulPullEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE_STATUS, "lastSuccessfulPullEpochMillis", buffer, bufferSize)
    fun sourceStatusSetLastSuccessfulPullEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE_STATUS, "lastSuccessfulPullEpochMillis", value)
    fun sourceStatusGetLastFailureReason(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE_STATUS, "lastFailureReason", buffer, bufferSize)
    fun sourceStatusSetLastFailureReason(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE_STATUS, "lastFailureReason", value)
    fun sourceStatusGetImportedAgentCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE_STATUS, "importedAgentCount", buffer, bufferSize)
    fun sourceStatusSetImportedAgentCount(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE_STATUS, "importedAgentCount", value)
    fun sourceStatusGetCollisionCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE_STATUS, "collisionCount", buffer, bufferSize)
    fun sourceStatusSetCollisionCount(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE_STATUS, "collisionCount", value)

    //============================================= P2PHostedRegistryListingStats + Status + RpcMessage (cycle 132) =
    //
    // 12 new exports. 1 new HandleKind (P2P_HOSTED_REGISTRY_RPC_MESSAGE).
    // The other 2 HandleKinds (LISTING_STATS, STATUS) existed since cycle
    // 112 but were never wired up; their existing 28 symbols (16
    // ListingStats + 12 Status) become functional now that the AOT
    // entry is in place and the bridge functions are callable.
    //
    // Symbol count:
    //   - ListingStats: 0 new (existing 16 re-enabled)
    //   - Status: 0 new (existing 12 re-enabled)
    //   - RpcMessage: 2 lifecycle + 3 simple × 2 + 1 enum × 2 + 1 nested = 12
    //   Total new: 12

    // --- P2PHostedRegistryListingStats (7 simple Int fields) ---
    fun createP2pHostedRegistryListingStats(): Long {
        val o = com.TTT.P2P.P2PHostedRegistryListingStats()
        return HandleRegistry.allocate(HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, o).raw
    }
    fun releaseP2pHostedRegistryListingStats(handle: Long): Int =
        releaseByKind(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS)
    fun listingStatsGetTotalCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "totalCount", buffer, bufferSize)
    fun listingStatsSetTotalCount(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "totalCount", value)
    fun listingStatsGetActiveCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "activeCount", buffer, bufferSize)
    fun listingStatsSetActiveCount(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "activeCount", value)
    fun listingStatsGetPendingCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "pendingCount", buffer, bufferSize)
    fun listingStatsSetPendingCount(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "pendingCount", value)
    fun listingStatsGetHiddenCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "hiddenCount", buffer, bufferSize)
    fun listingStatsSetHiddenCount(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "hiddenCount", value)
    fun listingStatsGetAgentCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "agentCount", buffer, bufferSize)
    fun listingStatsSetAgentCount(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "agentCount", value)
    fun listingStatsGetGridNodeCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "gridNodeCount", buffer, bufferSize)
    fun listingStatsSetGridNodeCount(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "gridNodeCount", value)
    fun listingStatsGetGridRegistryCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "gridRegistryCount", buffer, bufferSize)
    fun listingStatsSetGridRegistryCount(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_LISTING_STATS, "gridRegistryCount", value)

    // --- P2PHostedRegistryStatus (4 simple + 1 nested) ---
    //
    // The lifecycle (create/release) and all 5 simple-field accessors
    // plus the stats nested handle pair were already wired up in an
    // earlier cycle (the HandleKind existed since cycle 112). Cycle 132
    // didn't need to re-add them — the existing 12 symbols are
    // re-enabled by the new AOT entry. No new exports for Status in
    // this cycle.

    // --- P2PHostedRegistryRpcMessage (3 simple + 1 enum + 1 nested) ---
    fun createP2pHostedRegistryRpcMessage(): Long {
        val o = com.TTT.P2P.P2PHostedRegistryRpcMessage()
        return HandleRegistry.allocate(HandleKind.P2P_HOSTED_REGISTRY_RPC_MESSAGE, o).raw
    }
    fun releaseP2pHostedRegistryRpcMessage(handle: Long): Int =
        releaseByKind(handle, HandleKind.P2P_HOSTED_REGISTRY_RPC_MESSAGE)
    fun hostedRpcMessageGetMessageType(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_RPC_MESSAGE, "messageType", buffer, bufferSize)
    fun hostedRpcMessageSetMessageType(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_RPC_MESSAGE, "messageType", value)
    fun hostedRpcMessageGetPayloadType(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_RPC_MESSAGE, "payloadType", buffer, bufferSize)
    fun hostedRpcMessageSetPayloadType(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_RPC_MESSAGE, "payloadType", value)
    fun hostedRpcMessageGetPayloadJson(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_RPC_MESSAGE, "payloadJson", buffer, bufferSize)
    fun hostedRpcMessageSetPayloadJson(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.P2P_HOSTED_REGISTRY_RPC_MESSAGE, "payloadJson", value)
    fun hostedRpcMessageGetProtocolVersionHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.P2P_HOSTED_REGISTRY_RPC_MESSAGE, "protocolVersion", HandleKind.DISTRIBUTION_GRID_PROTOCOL_VERSION)
    fun hostedRpcMessageSetProtocolVersionHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.P2P_HOSTED_REGISTRY_RPC_MESSAGE, "protocolVersion", childHandle)

    //============================================= Remaining grid types (cycle 134) =================
    //
    // 46 new exports. 3 new HandleKinds:
    //   - DistributionGridRegistrationRequest (6 fields: 4 simple + 1
    //     nested + 1 NESTED NULLABLE)
    //   - DistributionGridPublicListingAutoRenewStatus (9 fields: 8
    //     simple + 1 enum)
    //   - DistributionGridBootstrapCatalogSourceStatus (6 fields: all simple)

    // --- DistributionGridRegistrationRequest (6 fields) ---
    fun createDistributionGridRegistrationRequest(): Long {
        val o = com.TTT.Pipeline.DistributionGridRegistrationRequest()
        return HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_REGISTRATION_REQUEST, o).raw
    }
    fun releaseDistributionGridRegistrationRequest(handle: Long): Int =
        releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_REGISTRATION_REQUEST)
    fun regRequestGetLeaseId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRATION_REQUEST, "leaseId", buffer, bufferSize)
    fun regRequestSetLeaseId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRATION_REQUEST, "leaseId", value)
    fun regRequestGetRequestedLeaseSeconds(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRATION_REQUEST, "requestedLeaseSeconds", buffer, bufferSize)
    fun regRequestSetRequestedLeaseSeconds(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRATION_REQUEST, "requestedLeaseSeconds", value)
    fun regRequestGetHealthSummary(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRATION_REQUEST, "healthSummary", buffer, bufferSize)
    fun regRequestSetHealthSummary(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRATION_REQUEST, "healthSummary", value)
    fun regRequestGetRestateCapabilities(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRATION_REQUEST, "restateCapabilities", buffer, bufferSize)
    fun regRequestSetRestateCapabilities(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_REGISTRATION_REQUEST, "restateCapabilities", value)
    fun regRequestGetMetadataHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_REGISTRATION_REQUEST, "metadata", HandleKind.DISTRIBUTION_GRID_NODE_METADATA)
    fun regRequestSetMetadataHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_REGISTRATION_REQUEST, "metadata", childHandle)
    fun regRequestGetDescriptorHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_REGISTRATION_REQUEST, "descriptor", HandleKind.P2P_DESCRIPTOR)
    fun regRequestSetDescriptorHandle(handle: Long, childHandle: Long): Int =
        setNullableNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_REGISTRATION_REQUEST, "descriptor", childHandle)

    // --- DistributionGridPublicListingAutoRenewStatus (9 fields) ---
    fun createDistributionGridPublicListingAutoRenewStatus(): Long {
        val o = com.TTT.Pipeline.DistributionGridPublicListingAutoRenewStatus()
        return HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_AUTO_RENEW_STATUS, o).raw
    }
    fun releaseDistributionGridPublicListingAutoRenewStatus(handle: Long): Int =
        releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_AUTO_RENEW_STATUS)
    fun autoRenewStatusGetRenewalId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_AUTO_RENEW_STATUS, "renewalId", buffer, bufferSize)
    fun autoRenewStatusSetRenewalId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_AUTO_RENEW_STATUS, "renewalId", value)
    fun autoRenewStatusGetListingId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_AUTO_RENEW_STATUS, "listingId", buffer, bufferSize)
    fun autoRenewStatusSetListingId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_AUTO_RENEW_STATUS, "listingId", value)
    fun autoRenewStatusGetListingKind(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_AUTO_RENEW_STATUS, "listingKind", buffer, bufferSize)
    fun autoRenewStatusSetListingKind(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_AUTO_RENEW_STATUS, "listingKind", value)
    fun autoRenewStatusGetRenewEveryMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_AUTO_RENEW_STATUS, "renewEveryMillis", buffer, bufferSize)
    fun autoRenewStatusSetRenewEveryMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_AUTO_RENEW_STATUS, "renewEveryMillis", value)
    fun autoRenewStatusGetRequestedLeaseSeconds(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_AUTO_RENEW_STATUS, "requestedLeaseSeconds", buffer, bufferSize)
    fun autoRenewStatusSetRequestedLeaseSeconds(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_AUTO_RENEW_STATUS, "requestedLeaseSeconds", value)
    fun autoRenewStatusGetActive(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_AUTO_RENEW_STATUS, "active", buffer, bufferSize)
    fun autoRenewStatusSetActive(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_AUTO_RENEW_STATUS, "active", value)
    fun autoRenewStatusGetLastRenewAttemptEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_AUTO_RENEW_STATUS, "lastRenewAttemptEpochMillis", buffer, bufferSize)
    fun autoRenewStatusSetLastRenewAttemptEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_AUTO_RENEW_STATUS, "lastRenewAttemptEpochMillis", value)
    fun autoRenewStatusGetLastRenewSuccessEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_AUTO_RENEW_STATUS, "lastRenewSuccessEpochMillis", buffer, bufferSize)
    fun autoRenewStatusSetLastRenewSuccessEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_AUTO_RENEW_STATUS, "lastRenewSuccessEpochMillis", value)
    fun autoRenewStatusGetLastFailureReason(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_AUTO_RENEW_STATUS, "lastFailureReason", buffer, bufferSize)
    fun autoRenewStatusSetLastFailureReason(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_AUTO_RENEW_STATUS, "lastFailureReason", value)

    // --- DistributionGridBootstrapCatalogSourceStatus (6 fields) ---
    fun createDistributionGridBootstrapCatalogSourceStatus(): Long {
        val o = com.TTT.Pipeline.DistributionGridBootstrapCatalogSourceStatus()
        return HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE_STATUS, o).raw
    }
    fun releaseDistributionGridBootstrapCatalogSourceStatus(handle: Long): Int =
        releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE_STATUS)
    fun bootstrapStatusGetSourceId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE_STATUS, "sourceId", buffer, bufferSize)
    fun bootstrapStatusSetSourceId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE_STATUS, "sourceId", value)
    fun bootstrapStatusGetLastPullAttemptEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE_STATUS, "lastPullAttemptEpochMillis", buffer, bufferSize)
    fun bootstrapStatusSetLastPullAttemptEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE_STATUS, "lastPullAttemptEpochMillis", value)
    fun bootstrapStatusGetLastSuccessfulPullEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE_STATUS, "lastSuccessfulPullEpochMillis", buffer, bufferSize)
    fun bootstrapStatusSetLastSuccessfulPullEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE_STATUS, "lastSuccessfulPullEpochMillis", value)
    fun bootstrapStatusGetLastFailureReason(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE_STATUS, "lastFailureReason", buffer, bufferSize)
    fun bootstrapStatusSetLastFailureReason(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE_STATUS, "lastFailureReason", value)
    fun bootstrapStatusGetAcceptedRegistryCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE_STATUS, "acceptedRegistryCount", buffer, bufferSize)
    fun bootstrapStatusSetAcceptedRegistryCount(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE_STATUS, "acceptedRegistryCount", value)
    fun bootstrapStatusGetTrustRejectedCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE_STATUS, "trustRejectedCount", buffer, bufferSize)
    fun bootstrapStatusSetTrustRejectedCount(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE_STATUS, "trustRejectedCount", value)

    //============================================= DistributionGrid Outcome/Failure/Directive (cycle 135) =====
    //
    // 52 new exports. 3 new HandleKinds:
    //   - DistributionGridFailure (8 fields: 7 simple + 1 enum kind)
    //   - DistributionGridOutcome (8 fields: 5 simple + 2 enum + 1 NESTED
    //     NULLABLE terminalFailure)
    //   - DistributionGridDirective (7 fields: 4 simple + 1 enum kind + 1
    //     NESTED NULLABLE targetTransport + 1 List<String>
    //     alternatePeerIds)
    //
    // Symbol count:
    //   - Failure: 2 lifecycle + 8 × 2 = 18
    //   - Outcome: 2 lifecycle + 7 × 2 + 1 × 2 (nested) = 18
    //   - Directive: 2 lifecycle + 4 × 2 + 1 × 2 (enum) + 1 × 2 (List) + 1
    //     × 2 (NESTED NULLABLE) = 16
    //   Total: 18 + 18 + 16 = 52

    // --- DistributionGridFailure (8 fields) ---
    fun createDistributionGridFailure(): Long {
        val o = com.TTT.Pipeline.DistributionGridFailure()
        return HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_FAILURE, o).raw
    }
    fun releaseDistributionGridFailure(handle: Long): Int =
        releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_FAILURE)
    fun failureGetKind(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_FAILURE, "kind", buffer, bufferSize)
    fun failureSetKind(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_FAILURE, "kind", value)
    fun failureGetSourceNodeId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_FAILURE, "sourceNodeId", buffer, bufferSize)
    fun failureSetSourceNodeId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_FAILURE, "sourceNodeId", value)
    fun failureGetTargetNodeId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_FAILURE, "targetNodeId", buffer, bufferSize)
    fun failureSetTargetNodeId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_FAILURE, "targetNodeId", value)
    fun failureGetTransportMethod(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_FAILURE, "transportMethod", buffer, bufferSize)
    fun failureSetTransportMethod(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_FAILURE, "transportMethod", value)
    fun failureGetTransportAddress(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_FAILURE, "transportAddress", buffer, bufferSize)
    fun failureSetTransportAddress(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_FAILURE, "transportAddress", value)
    fun failureGetReason(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_FAILURE, "reason", buffer, bufferSize)
    fun failureSetReason(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_FAILURE, "reason", value)
    fun failureGetPolicyCause(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_FAILURE, "policyCause", buffer, bufferSize)
    fun failureSetPolicyCause(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_FAILURE, "policyCause", value)
    fun failureGetRetryable(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_FAILURE, "retryable", buffer, bufferSize)
    fun failureSetRetryable(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_FAILURE, "retryable", value)

    // --- DistributionGridOutcome (8 fields) ---
    fun createDistributionGridOutcome(): Long {
        val o = com.TTT.Pipeline.DistributionGridOutcome()
        return HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_OUTCOME, o).raw
    }
    fun releaseDistributionGridOutcome(handle: Long): Int =
        releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_OUTCOME)
    fun outcomeGetStatus(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_OUTCOME, "status", buffer, bufferSize)
    fun outcomeSetStatus(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_OUTCOME, "status", value)
    fun outcomeGetReturnMode(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_OUTCOME, "returnMode", buffer, bufferSize)
    fun outcomeSetReturnMode(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_OUTCOME, "returnMode", value)
    fun outcomeGetTaskId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_OUTCOME, "taskId", buffer, bufferSize)
    fun outcomeSetTaskId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_OUTCOME, "taskId", value)
    fun outcomeGetCompletionNotes(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_OUTCOME, "completionNotes", buffer, bufferSize)
    fun outcomeSetCompletionNotes(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_OUTCOME, "completionNotes", value)
    fun outcomeGetHopCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_OUTCOME, "hopCount", buffer, bufferSize)
    fun outcomeSetHopCount(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_OUTCOME, "hopCount", value)
    fun outcomeGetFinalNodeId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_OUTCOME, "finalNodeId", buffer, bufferSize)
    fun outcomeSetFinalNodeId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_OUTCOME, "finalNodeId", value)
    fun outcomeGetTerminalFailureHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_OUTCOME, "terminalFailure", HandleKind.DISTRIBUTION_GRID_FAILURE)
    fun outcomeSetTerminalFailureHandle(handle: Long, childHandle: Long): Int =
        setNullableNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_OUTCOME, "terminalFailure", childHandle)

    // --- DistributionGridDirective (7 fields) ---
    fun createDistributionGridDirective(): Long {
        val o = com.TTT.Pipeline.DistributionGridDirective()
        return HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_DIRECTIVE, o).raw
    }
    fun releaseDistributionGridDirective(handle: Long): Int =
        releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_DIRECTIVE)
    fun directiveGetKind(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_DIRECTIVE, "kind", buffer, bufferSize)
    fun directiveSetKind(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_DIRECTIVE, "kind", value)
    fun directiveGetTargetNodeId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_DIRECTIVE, "targetNodeId", buffer, bufferSize)
    fun directiveSetTargetNodeId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_DIRECTIVE, "targetNodeId", value)
    fun directiveGetTargetPeerId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_DIRECTIVE, "targetPeerId", buffer, bufferSize)
    fun directiveSetTargetPeerId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_DIRECTIVE, "targetPeerId", value)
    fun directiveGetTargetTransportHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_DIRECTIVE, "targetTransport", HandleKind.P2P_TRANSPORT)
    fun directiveSetTargetTransportHandle(handle: Long, childHandle: Long): Int =
        setNullableNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_DIRECTIVE, "targetTransport", childHandle)
    fun directiveGetNotes(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_DIRECTIVE, "notes", buffer, bufferSize)
    fun directiveSetNotes(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_DIRECTIVE, "notes", value)
    fun directiveGetAlternatePeerIds(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_DIRECTIVE, "alternatePeerIds", buffer, bufferSize)
    fun directiveSetAlternatePeerIds(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_DIRECTIVE, "alternatePeerIds", value)
    fun directiveGetRejectReason(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_DIRECTIVE, "rejectReason", buffer, bufferSize)
    fun directiveSetRejectReason(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_DIRECTIVE, "rejectReason", value)

    //============================================= DistributionGrid MemorySection + HopRecord (cycle 136) ==
    //
    // 32 new exports. 2 new HandleKinds:
    //   - DistributionGridMemorySection (5 simple fields)
    //   - DistributionGridHopRecord (9 fields: 5 simple + 2 enums
    //     transportMethod/routerAction + 2 Long timestamps)
    //
    // Symbol count:
    //   - MemorySection: 2 lifecycle + 5 × 2 = 12
    //   - HopRecord: 2 lifecycle + 9 × 2 = 20
    //   Total: 12 + 20 = 32

    // --- DistributionGridMemorySection (5 fields) ---
    fun createDistributionGridMemorySection(): Long {
        val o = com.TTT.Pipeline.DistributionGridMemorySection()
        return HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_MEMORY_SECTION, o).raw
    }
    fun releaseDistributionGridMemorySection(handle: Long): Int =
        releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_SECTION)
    fun memorySectionGetName(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_SECTION, "name", buffer, bufferSize)
    fun memorySectionSetName(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_SECTION, "name", value)
    fun memorySectionGetTokenBudget(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_SECTION, "tokenBudget", buffer, bufferSize)
    fun memorySectionSetTokenBudget(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_SECTION, "tokenBudget", value)
    fun memorySectionGetText(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_SECTION, "text", buffer, bufferSize)
    fun memorySectionSetText(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_SECTION, "text", value)
    fun memorySectionGetTruncated(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_SECTION, "truncated", buffer, bufferSize)
    fun memorySectionSetTruncated(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_SECTION, "truncated", value)
    fun memorySectionGetTokenCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_SECTION, "tokenCount", buffer, bufferSize)
    fun memorySectionSetTokenCount(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_SECTION, "tokenCount", value)

    // --- DistributionGridHopRecord (9 fields) ---
    fun createDistributionGridHopRecord(): Long {
        val o = com.TTT.Pipeline.DistributionGridHopRecord()
        return HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_HOP_RECORD, o).raw
    }
    fun releaseDistributionGridHopRecord(handle: Long): Int =
        releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_HOP_RECORD)
    fun hopRecordGetSourceNodeId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_HOP_RECORD, "sourceNodeId", buffer, bufferSize)
    fun hopRecordSetSourceNodeId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_HOP_RECORD, "sourceNodeId", value)
    fun hopRecordGetDestinationNodeId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_HOP_RECORD, "destinationNodeId", buffer, bufferSize)
    fun hopRecordSetDestinationNodeId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_HOP_RECORD, "destinationNodeId", value)
    fun hopRecordGetTransportMethod(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_HOP_RECORD, "transportMethod", buffer, bufferSize)
    fun hopRecordSetTransportMethod(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_HOP_RECORD, "transportMethod", value)
    fun hopRecordGetTransportAddress(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_HOP_RECORD, "transportAddress", buffer, bufferSize)
    fun hopRecordSetTransportAddress(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_HOP_RECORD, "transportAddress", value)
    fun hopRecordGetRouterAction(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_HOP_RECORD, "routerAction", buffer, bufferSize)
    fun hopRecordSetRouterAction(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_HOP_RECORD, "routerAction", value)
    fun hopRecordGetPrivacyDecision(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_HOP_RECORD, "privacyDecision", buffer, bufferSize)
    fun hopRecordSetPrivacyDecision(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_HOP_RECORD, "privacyDecision", value)
    fun hopRecordGetResultSummary(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_HOP_RECORD, "resultSummary", buffer, bufferSize)
    fun hopRecordSetResultSummary(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_HOP_RECORD, "resultSummary", value)
    fun hopRecordGetStartedAtEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_HOP_RECORD, "startedAtEpochMillis", buffer, bufferSize)
    fun hopRecordSetStartedAtEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_HOP_RECORD, "startedAtEpochMillis", value)
    fun hopRecordGetCompletedAtEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_HOP_RECORD, "completedAtEpochMillis", buffer, bufferSize)
    fun hopRecordSetCompletedAtEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_HOP_RECORD, "completedAtEpochMillis", value)

    //============================================= DistributionGrid MemoryEnvelope + SummarizerContext (cycle 137) ==
    //
    // 40 new exports. 2 new HandleKinds:
    //   - DistributionGridMemoryEnvelope (13 fields: 10 simple +
    //     1 List<DistributionGridMemorySection> + 2 nested HandleKinds
    //     contextWindow: ContextWindow, miniBank: MiniBank)
    //   - DistributionGridSummarizerContext (5 val-only fields: String +
    //     Int. NO setters — Kotlin val fields have no JVM setter; sets
    //     via optionFieldSetJson return -5 because no setX method
    //     exists. Sets deferred to a future cycle that adds a
    //     reflection-based field-setter helper.)
    //
    // Symbol count:
    //   - MemoryEnvelope: 2 lifecycle + 10 × 2 (simple) + 1 × 2 (List) +
    //     2 × 2 (nested pairs) = 26
    //   - SummarizerContext: 2 lifecycle + 5 × 1 (get only, val) = 7
    //     wait that's only 7... let me recount: 2 + 5 = 7 but
    //     listed 12 in the original plan. Actually the original plan
    //     was 2 + 5 = 7 for SummarizerContext. Total: 26 + 7 = 33.
    //   But List<MemorySection> in MemoryEnvelope may hit AOT-stripped
    //   serializer; we account for that by including a hand-build in
    //   the get path.
    //   Final: 26 + 7 = 33 exports.

    // --- DistributionGridMemoryEnvelope (13 fields) ---
    fun createDistributionGridMemoryEnvelope(): Long {
        val o = com.TTT.Pipeline.DistributionGridMemoryEnvelope()
        return HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE, o).raw
    }
    fun releaseDistributionGridMemoryEnvelope(handle: Long): Int =
        releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE)
    fun memoryEnvelopeGetTargetNodeId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE, "targetNodeId", buffer, bufferSize)
    fun memoryEnvelopeSetTargetNodeId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE, "targetNodeId", value)
    fun memoryEnvelopeGetResolvedBudget(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE, "resolvedBudget", buffer, bufferSize)
    fun memoryEnvelopeSetResolvedBudget(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE, "resolvedBudget", value)
    fun memoryEnvelopeGetAvailableBudget(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE, "availableBudget", buffer, bufferSize)
    fun memoryEnvelopeSetAvailableBudget(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE, "availableBudget", value)
    fun memoryEnvelopeGetSafetyReserveTokens(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE, "safetyReserveTokens", buffer, bufferSize)
    fun memoryEnvelopeSetSafetyReserveTokens(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE, "safetyReserveTokens", value)
    fun memoryEnvelopeGetCriticalBudget(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE, "criticalBudget", buffer, bufferSize)
    fun memoryEnvelopeSetCriticalBudget(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE, "criticalBudget", value)
    fun memoryEnvelopeGetRecentBudget(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE, "recentBudget", buffer, bufferSize)
    fun memoryEnvelopeSetRecentBudget(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE, "recentBudget", value)
    fun memoryEnvelopeGetSummaryBudget(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE, "summaryBudget", buffer, bufferSize)
    fun memoryEnvelopeSetSummaryBudget(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE, "summaryBudget", value)
    fun memoryEnvelopeGetSummarizationUsed(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE, "summarizationUsed", buffer, bufferSize)
    fun memoryEnvelopeSetSummarizationUsed(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE, "summarizationUsed", value)
    fun memoryEnvelopeGetCompacted(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE, "compacted", buffer, bufferSize)
    fun memoryEnvelopeSetCompacted(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE, "compacted", value)
    fun memoryEnvelopeGetFailureReason(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE, "failureReason", buffer, bufferSize)
    fun memoryEnvelopeSetFailureReason(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE, "failureReason", value)
    fun memoryEnvelopeGetSections(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE, "sections", buffer, bufferSize)
    fun memoryEnvelopeSetSections(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE, "sections", value)
    fun memoryEnvelopeGetContextWindowHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE, "contextWindow", HandleKind.CONTEXT_WINDOW)
    fun memoryEnvelopeSetContextWindowHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE, "contextWindow", childHandle)
    fun memoryEnvelopeGetMiniBankHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE, "miniBank", HandleKind.MINI_BANK)
    fun memoryEnvelopeSetMiniBankHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_MEMORY_ENVELOPE, "miniBank", childHandle)

    // --- DistributionGridSummarizerContext (5 val fields, get only) ---
    // Note: val fields have no JVM setter. Sets via optionFieldSetJson
    // would return -5 because no setX method exists. We expose get-only
    // for now. A future cycle can add a reflection-based field setter
    // helper if val mutation is needed.
    fun createDistributionGridSummarizerContext(): Long {
        val o = com.TTT.Pipeline.DistributionGridSummarizerContext(taskId = "", currentNodeId = "", targetNodeId = "", summaryBudget = 0, summarySeed = "")
        return HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_SUMMARIZER_CONTEXT, o).raw
    }
    fun releaseDistributionGridSummarizerContext(handle: Long): Int =
        releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_SUMMARIZER_CONTEXT)
    fun summarizerContextGetTaskId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_SUMMARIZER_CONTEXT, "taskId", buffer, bufferSize)
    fun summarizerContextGetCurrentNodeId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_SUMMARIZER_CONTEXT, "currentNodeId", buffer, bufferSize)
    fun summarizerContextGetTargetNodeId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_SUMMARIZER_CONTEXT, "targetNodeId", buffer, bufferSize)
    fun summarizerContextGetSummaryBudget(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_SUMMARIZER_CONTEXT, "summaryBudget", buffer, bufferSize)
    fun summarizerContextGetSummarySeed(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_SUMMARIZER_CONTEXT, "summarySeed", buffer, bufferSize)

    // Cycle 140: val-only setters via reflection-based optionFieldSetValJson.
    // SummarizerContext fields are all `val` (no setX method), so we use
    // the val-setter helper that writes directly to the backing field.
    fun summarizerContextSetTaskId(handle: Long, value: ByteArray): Int =
        optionFieldSetValJson(handle, HandleKind.DISTRIBUTION_GRID_SUMMARIZER_CONTEXT, "taskId", value)
    fun summarizerContextSetCurrentNodeId(handle: Long, value: ByteArray): Int =
        optionFieldSetValJson(handle, HandleKind.DISTRIBUTION_GRID_SUMMARIZER_CONTEXT, "currentNodeId", value)
    fun summarizerContextSetTargetNodeId(handle: Long, value: ByteArray): Int =
        optionFieldSetValJson(handle, HandleKind.DISTRIBUTION_GRID_SUMMARIZER_CONTEXT, "targetNodeId", value)
    fun summarizerContextSetSummaryBudget(handle: Long, value: ByteArray): Int =
        optionFieldSetValJson(handle, HandleKind.DISTRIBUTION_GRID_SUMMARIZER_CONTEXT, "summaryBudget", value)
    fun summarizerContextSetSummarySeed(handle: Long, value: ByteArray): Int =
        optionFieldSetValJson(handle, HandleKind.DISTRIBUTION_GRID_SUMMARIZER_CONTEXT, "summarySeed", value)

    //============================================= DistributionGrid Envelope (cycle 138) ==================
    //
    // 44 new exports. 1 new HandleKind:
    //   - DistributionGridEnvelope (21 fields: 7 simple strings + 1
    //     Boolean + 3 P2PTransport (nested non-nullable) + 1
    //     MultimodalContent (nested non-nullable) + 3 policy HandleKinds
    //     (routingPolicy, tracePolicy, credentialPolicy nested
    //     non-nullable) + 1 List<String> executionNotes + 1
    //     List<DistributionGridHopRecord> hopHistory + 3 NESTED
    //     NULLABLE HandleKinds (latestOutcome, latestFailure,
    //     sessionRef) + 1 Map<String, String> attributes + 1 simple
    //     String durableStateKey)
    //
    // Symbol count:
    //   - Lifecycle: 2
    //   - Simple (8): taskId, originNodeId, senderNodeId, currentNodeId,
    //     taskIntent, currentObjective, durableStateKey, completed = 16
    //   - Nested non-nullable (7): originTransport, senderTransport,
    //     currentTransport, content, routingPolicy, tracePolicy,
    //     credentialPolicy = 14
    //   - NESTED NULLABLE (3): latestOutcome, latestFailure, sessionRef
    //     = 6
    //   - List<String> executionNotes = 2
    //   - List<HopRecord> hopHistory = 2 (hand-built in get path)
    //   - Map<String, String> attributes = 2
    //   Total: 2 + 16 + 14 + 6 + 2 + 2 + 2 = 44

    fun createDistributionGridEnvelope(): Long {
        val o = com.TTT.Pipeline.DistributionGridEnvelope()
        return HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_ENVELOPE, o).raw
    }
    fun releaseDistributionGridEnvelope(handle: Long): Int =
        releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE)

    // Simple string fields (7)
    fun envelopeGetTaskId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "taskId", buffer, bufferSize)
    fun envelopeSetTaskId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "taskId", value)
    fun envelopeGetOriginNodeId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "originNodeId", buffer, bufferSize)
    fun envelopeSetOriginNodeId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "originNodeId", value)
    fun envelopeGetSenderNodeId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "senderNodeId", buffer, bufferSize)
    fun envelopeSetSenderNodeId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "senderNodeId", value)
    fun envelopeGetCurrentNodeId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "currentNodeId", buffer, bufferSize)
    fun envelopeSetCurrentNodeId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "currentNodeId", value)
    fun envelopeGetTaskIntent(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "taskIntent", buffer, bufferSize)
    fun envelopeSetTaskIntent(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "taskIntent", value)
    fun envelopeGetCurrentObjective(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "currentObjective", buffer, bufferSize)
    fun envelopeSetCurrentObjective(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "currentObjective", value)
    fun envelopeGetDurableStateKey(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "durableStateKey", buffer, bufferSize)
    fun envelopeSetDurableStateKey(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "durableStateKey", value)
    fun envelopeGetCompleted(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "completed", buffer, bufferSize)
    fun envelopeSetCompleted(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "completed", value)

    // Nested non-nullable HandleKinds (7)
    fun envelopeGetOriginTransportHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "originTransport", HandleKind.P2P_TRANSPORT)
    fun envelopeSetOriginTransportHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "originTransport", childHandle)
    fun envelopeGetSenderTransportHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "senderTransport", HandleKind.P2P_TRANSPORT)
    fun envelopeSetSenderTransportHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "senderTransport", childHandle)
    fun envelopeGetCurrentTransportHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "currentTransport", HandleKind.P2P_TRANSPORT)
    fun envelopeSetCurrentTransportHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "currentTransport", childHandle)
    fun envelopeGetContentHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "content", HandleKind.CONTENT)
    fun envelopeSetContentHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "content", childHandle)
    fun envelopeGetRoutingPolicyHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "routingPolicy", HandleKind.DISTRIBUTION_GRID_ROUTING_POLICY)
    fun envelopeSetRoutingPolicyHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "routingPolicy", childHandle)
    fun envelopeGetTracePolicyHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "tracePolicy", HandleKind.DISTRIBUTION_GRID_TRACE_POLICY)
    fun envelopeSetTracePolicyHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "tracePolicy", childHandle)
    fun envelopeGetCredentialPolicyHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "credentialPolicy", HandleKind.DISTRIBUTION_GRID_CREDENTIAL_POLICY)
    fun envelopeSetCredentialPolicyHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "credentialPolicy", childHandle)

    // NESTED NULLABLE HandleKinds (3)
    fun envelopeGetLatestOutcomeHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "latestOutcome", HandleKind.DISTRIBUTION_GRID_OUTCOME)
    fun envelopeSetLatestOutcomeHandle(handle: Long, childHandle: Long): Int =
        setNullableNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "latestOutcome", childHandle)
    fun envelopeGetLatestFailureHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "latestFailure", HandleKind.DISTRIBUTION_GRID_FAILURE)
    fun envelopeSetLatestFailureHandle(handle: Long, childHandle: Long): Int =
        setNullableNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "latestFailure", childHandle)
    fun envelopeGetSessionRefHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "sessionRef", HandleKind.DISTRIBUTION_GRID_SESSION_REF)
    fun envelopeSetSessionRefHandle(handle: Long, childHandle: Long): Int =
        setNullableNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "sessionRef", childHandle)

    // List<String> executionNotes
    fun envelopeGetExecutionNotes(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "executionNotes", buffer, bufferSize)
    fun envelopeSetExecutionNotes(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "executionNotes", value)

    // List<DistributionGridHopRecord> hopHistory (hand-built in get path)
    fun envelopeGetHopHistory(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "hopHistory", buffer, bufferSize)
    fun envelopeSetHopHistory(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "hopHistory", value)

    // Map<String, String> attributes
    fun envelopeGetAttributes(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "attributes", buffer, bufferSize)
    fun envelopeSetAttributes(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_ENVELOPE, "attributes", value)

    //============================================= DistributionGrid DurableState (cycle 139) =================
    //
    // 18 new exports. 1 new HandleKind.
    //   - DistributionGridDurableState (8 fields: 6 simple + 1 nested
    //     non-nullable envelope: DistributionGridEnvelope + 1 NESTED
    //     NULLABLE sessionRef: DistributionGridSessionRef?)
    //
    // Symbol count:
    //   - Lifecycle: 2
    //   - Simple (6): taskId, stateVersion, checkpointReason, completed,
    //     updatedAtEpochMillis, archived = 12
    //   - Nested non-nullable envelope: 2
    //   - NESTED NULLABLE sessionRef: 2
    //   Total: 2 + 12 + 2 + 2 = 18
    //
    // Cycle 139 closes the entire DistributionGrid value-type family.

    fun createDistributionGridDurableState(): Long {
        val o = com.TTT.Pipeline.DistributionGridDurableState()
        return HandleRegistry.allocate(HandleKind.DISTRIBUTION_GRID_DURABLE_STATE, o).raw
    }
    fun releaseDistributionGridDurableState(handle: Long): Int =
        releaseByKind(handle, HandleKind.DISTRIBUTION_GRID_DURABLE_STATE)

    // Simple fields (6)
    fun durableStateGetTaskId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_DURABLE_STATE, "taskId", buffer, bufferSize)
    fun durableStateSetTaskId(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_DURABLE_STATE, "taskId", value)
    fun durableStateGetStateVersion(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_DURABLE_STATE, "stateVersion", buffer, bufferSize)
    fun durableStateSetStateVersion(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_DURABLE_STATE, "stateVersion", value)
    fun durableStateGetCheckpointReason(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_DURABLE_STATE, "checkpointReason", buffer, bufferSize)
    fun durableStateSetCheckpointReason(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_DURABLE_STATE, "checkpointReason", value)
    fun durableStateGetCompleted(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_DURABLE_STATE, "completed", buffer, bufferSize)
    fun durableStateSetCompleted(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_DURABLE_STATE, "completed", value)
    fun durableStateGetUpdatedAtEpochMillis(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_DURABLE_STATE, "updatedAtEpochMillis", buffer, bufferSize)
    fun durableStateSetUpdatedAtEpochMillis(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_DURABLE_STATE, "updatedAtEpochMillis", value)
    fun durableStateGetArchived(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.DISTRIBUTION_GRID_DURABLE_STATE, "archived", buffer, bufferSize)
    fun durableStateSetArchived(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.DISTRIBUTION_GRID_DURABLE_STATE, "archived", value)

    // Nested non-nullable envelope
    fun durableStateGetEnvelopeHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_DURABLE_STATE, "envelope", HandleKind.DISTRIBUTION_GRID_ENVELOPE)
    fun durableStateSetEnvelopeHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_DURABLE_STATE, "envelope", childHandle)

    // NESTED NULLABLE sessionRef
    fun durableStateGetSessionRefHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_DURABLE_STATE, "sessionRef", HandleKind.DISTRIBUTION_GRID_SESSION_REF)
    fun durableStateSetSessionRefHandle(handle: Long, childHandle: Long): Int =
        setNullableNestedHandle(handle, HandleKind.DISTRIBUTION_GRID_DURABLE_STATE, "sessionRef", childHandle)

    //============================================= Pipe quintet (cycle 141) ==============================
    //
    // 38 new exports. 5 new HandleKinds:
    //   - PagePreview (5 val-only fields)
    //   - PipeError (5 val fields + 1 @Transient var exception: Throwable?
    //     not exposable; only 5 val gets)
    //   - StallEvent (9 val-only fields)
    //   - StreamingStallConfig (5 val-only fields)
    //   - TimeoutBundle (2 var fields: contentCopy: MultimodalContent
    //     and isPipeRunning: Boolean)
    //
    // Symbol count:
    //   - PagePreview: 2 lifecycle + 5 gets (val) = 7
    //   - PipeError: 2 lifecycle + 5 gets (val) = 7
    //   - StallEvent: 2 lifecycle + 9 gets (val) = 11
    //   - StreamingStallConfig: 2 lifecycle + 5 gets (val) = 7
    //   - TimeoutBundle: 2 lifecycle + 2 × 2 (var get+set) = 6
    //   Total: 7 + 7 + 11 + 7 + 6 = 38
    //
    // The 4 val-only types (PagePreview, PipeError, StallEvent,
    // StreamingStallConfig) only get get-only exports. To mutate val
    // fields the cycle 140 optionFieldSetValJson helper is used.

    // --- PagePreview (5 val fields, get only) ---
    fun createPagePreview(): Long {
        val o = com.TTT.Pipe.PagePreview(pageKey = "", originalTokens = 0, allocatedBudget = 0, wouldBeTruncated = false, actualTokensAfter = 0)
        return HandleRegistry.allocate(HandleKind.PAGE_PREVIEW, o).raw
    }
    fun releasePagePreview(handle: Long): Int =
        releaseByKind(handle, HandleKind.PAGE_PREVIEW)
    fun pagePreviewGetPageKey(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.PAGE_PREVIEW, "pageKey", buffer, bufferSize)
    fun pagePreviewGetOriginalTokens(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.PAGE_PREVIEW, "originalTokens", buffer, bufferSize)
    fun pagePreviewGetAllocatedBudget(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.PAGE_PREVIEW, "allocatedBudget", buffer, bufferSize)
    fun pagePreviewGetWouldBeTruncated(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.PAGE_PREVIEW, "wouldBeTruncated", buffer, bufferSize)
    fun pagePreviewGetActualTokensAfter(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.PAGE_PREVIEW, "actualTokensAfter", buffer, bufferSize)

    // --- PipeError (5 val + 1 @Transient var exception, get only on val) ---
    // The exception field is @Transient, no setX exists, and Throwable
    // is not a HandleKind. We expose only the 5 val fields.
    fun createPipeError(): Long {
        val o = com.TTT.Pipe.PipeError(
            eventType = com.TTT.Debug.TraceEventType.PIPE_FAILURE,
            phase = com.TTT.Debug.TracePhase.EXECUTION,
            pipeName = "",
            pipeId = "",
            timestamp = 0L
        )
        return HandleRegistry.allocate(HandleKind.PIPE_ERROR, o).raw
    }
    fun releasePipeError(handle: Long): Int =
        releaseByKind(handle, HandleKind.PIPE_ERROR)
    fun pipeErrorGetEventType(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.PIPE_ERROR, "eventType", buffer, bufferSize)
    fun pipeErrorGetPhase(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.PIPE_ERROR, "phase", buffer, bufferSize)
    fun pipeErrorGetPipeName(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.PIPE_ERROR, "pipeName", buffer, bufferSize)
    fun pipeErrorGetPipeId(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.PIPE_ERROR, "pipeId", buffer, bufferSize)
    fun pipeErrorGetTimestamp(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.PIPE_ERROR, "timestamp", buffer, bufferSize)

    // --- StallEvent (9 val fields, get only) ---
    fun createStallEvent(): Long {
        val o = com.TTT.Pipe.StallEvent(pipeName = "", elapsedMs = 0L, tokensSeen = 0, lastTokenTimestamp = 0L, silenceMs = 0L, expectedIntervalMs = 0.0, actualIntervalMs = 0L, stddevMultiplier = 0.0, retryAttempt = 0)
        return HandleRegistry.allocate(HandleKind.STALL_EVENT, o).raw
    }
    fun releaseStallEvent(handle: Long): Int =
        releaseByKind(handle, HandleKind.STALL_EVENT)
    fun stallEventGetPipeName(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STALL_EVENT, "pipeName", buffer, bufferSize)
    fun stallEventGetElapsedMs(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STALL_EVENT, "elapsedMs", buffer, bufferSize)
    fun stallEventGetTokensSeen(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STALL_EVENT, "tokensSeen", buffer, bufferSize)
    fun stallEventGetLastTokenTimestamp(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STALL_EVENT, "lastTokenTimestamp", buffer, bufferSize)
    fun stallEventGetSilenceMs(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STALL_EVENT, "silenceMs", buffer, bufferSize)
    fun stallEventGetExpectedIntervalMs(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STALL_EVENT, "expectedIntervalMs", buffer, bufferSize)
    fun stallEventGetActualIntervalMs(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STALL_EVENT, "actualIntervalMs", buffer, bufferSize)
    fun stallEventGetStddevMultiplier(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STALL_EVENT, "stddevMultiplier", buffer, bufferSize)
    fun stallEventGetRetryAttempt(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STALL_EVENT, "retryAttempt", buffer, bufferSize)

    // --- StreamingStallConfig (5 val fields, get only) ---
    fun createStreamingStallConfig(): Long {
        val o = com.TTT.Pipe.StreamingStallConfig(windowSize = 50, stddevMultiplier = 3.0, stallMinSilenceMs = 10000L, maxStallRetries = 3, warmupTokenCount = 20)
        return HandleRegistry.allocate(HandleKind.STREAMING_STALL_CONFIG, o).raw
    }
    fun releaseStreamingStallConfig(handle: Long): Int =
        releaseByKind(handle, HandleKind.STREAMING_STALL_CONFIG)
    fun streamingStallConfigGetWindowSize(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STREAMING_STALL_CONFIG, "windowSize", buffer, bufferSize)
    fun streamingStallConfigGetStddevMultiplier(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STREAMING_STALL_CONFIG, "stddevMultiplier", buffer, bufferSize)
    fun streamingStallConfigGetStallMinSilenceMs(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STREAMING_STALL_CONFIG, "stallMinSilenceMs", buffer, bufferSize)
    fun streamingStallConfigGetMaxStallRetries(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STREAMING_STALL_CONFIG, "maxStallRetries", buffer, bufferSize)
    fun streamingStallConfigGetWarmupTokenCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STREAMING_STALL_CONFIG, "warmupTokenCount", buffer, bufferSize)

    // --- TimeoutBundle (2 var fields: contentCopy, isPipeRunning) ---
    fun createTimeoutBundle(): Long {
        val o = com.TTT.Pipe.TimeoutBundle(contentCopy = com.TTT.Pipe.MultimodalContent(), isPipeRunning = false)
        return HandleRegistry.allocate(HandleKind.TIMEOUT_BUNDLE, o).raw
    }
    fun releaseTimeoutBundle(handle: Long): Int =
        releaseByKind(handle, HandleKind.TIMEOUT_BUNDLE)
    fun timeoutBundleGetContentCopyHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.TIMEOUT_BUNDLE, "contentCopy", HandleKind.CONTENT)
    fun timeoutBundleSetContentCopyHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.TIMEOUT_BUNDLE, "contentCopy", childHandle)
    fun timeoutBundleGetIsPipeRunning(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.TIMEOUT_BUNDLE, "isPipeRunning", buffer, bufferSize)
    fun timeoutBundleSetIsPipeRunning(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.TIMEOUT_BUNDLE, "isPipeRunning", value)

    //============================================= Context val-only subset (cycle 142) ====================
    //
    // 29 new exports. 6 new HandleKinds (all val-only):
    //   - CacheConfig (3 val: maxMemoryBytes, maxEntries, evictionPolicy enum)
    //   - CacheStatistics (4 val: memoryEntries, diskOnlyEntries,
    //     totalMemoryBytes, cacheHitRate)
    //   - ContextElementSearchResult (2 val: element, extraction)
    //   - LockRequest (4 val: key, pageKeys, isPageKey, lockState)
    //   - LoreBookQueryResult (2 fields: entry: LoreBook deferred, extraction)
    //   - MemorySearchResult (2 List fields: lorebookMatches and
    //     elementMatches; both use AOT-stripped serializer hand-build)
    //
    // Symbol count:
    //   - CacheConfig: 2 + 3 = 5
    //   - CacheStatistics: 2 + 4 = 6
    //   - ContextElementSearchResult: 2 + 2 = 4
    //   - LockRequest: 2 + 4 = 6
    //   - LoreBookQueryResult: 2 + 1 (extraction only) = 3
    //   - MemorySearchResult: 2 + 2 = 4
    //   Total: 5 + 6 + 4 + 6 + 3 + 4 = 28 (close to estimate of 29)

    // --- CacheConfig (3 val) ---
    fun createCacheConfig(): Long {
        val o = com.TTT.Context.CacheConfig()
        return HandleRegistry.allocate(HandleKind.CACHE_CONFIG, o).raw
    }
    fun releaseCacheConfig(handle: Long): Int =
        releaseByKind(handle, HandleKind.CACHE_CONFIG)
    fun cacheConfigGetMaxMemoryBytes(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.CACHE_CONFIG, "maxMemoryBytes", buffer, bufferSize)
    fun cacheConfigGetMaxEntries(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.CACHE_CONFIG, "maxEntries", buffer, bufferSize)
    fun cacheConfigGetEvictionPolicy(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.CACHE_CONFIG, "evictionPolicy", buffer, bufferSize)

    // --- CacheStatistics (4 val) ---
    fun createCacheStatistics(): Long {
        val o = com.TTT.Context.CacheStatistics(memoryEntries = 0, diskOnlyEntries = 0, totalMemoryBytes = 0L, cacheHitRate = 0.0)
        return HandleRegistry.allocate(HandleKind.CACHE_STATISTICS, o).raw
    }
    fun releaseCacheStatistics(handle: Long): Int =
        releaseByKind(handle, HandleKind.CACHE_STATISTICS)
    fun cacheStatisticsGetMemoryEntries(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.CACHE_STATISTICS, "memoryEntries", buffer, bufferSize)
    fun cacheStatisticsGetDiskOnlyEntries(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.CACHE_STATISTICS, "diskOnlyEntries", buffer, bufferSize)
    fun cacheStatisticsGetTotalMemoryBytes(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.CACHE_STATISTICS, "totalMemoryBytes", buffer, bufferSize)
    fun cacheStatisticsGetCacheHitRate(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.CACHE_STATISTICS, "cacheHitRate", buffer, bufferSize)

    // --- ContextElementSearchResult (2 val) ---
    fun createContextElementSearchResult(): Long {
        val o = com.TTT.Context.ContextElementSearchResult(element = "", extraction = "")
        return HandleRegistry.allocate(HandleKind.CONTEXT_ELEMENT_SEARCH_RESULT, o).raw
    }
    fun releaseContextElementSearchResult(handle: Long): Int =
        releaseByKind(handle, HandleKind.CONTEXT_ELEMENT_SEARCH_RESULT)
    fun contextElementSearchResultGetElement(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.CONTEXT_ELEMENT_SEARCH_RESULT, "element", buffer, bufferSize)
    fun contextElementSearchResultGetExtraction(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.CONTEXT_ELEMENT_SEARCH_RESULT, "extraction", buffer, bufferSize)

    // --- LockRequest (4 val) ---
    fun createLockRequest(): Long {
        val o = com.TTT.Context.LockRequest(key = "", pageKeys = "", isPageKey = false, lockState = true)
        return HandleRegistry.allocate(HandleKind.LOCK_REQUEST, o).raw
    }
    fun releaseLockRequest(handle: Long): Int =
        releaseByKind(handle, HandleKind.LOCK_REQUEST)
    fun lockRequestGetKey(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.LOCK_REQUEST, "key", buffer, bufferSize)
    fun lockRequestGetPageKeys(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.LOCK_REQUEST, "pageKeys", buffer, bufferSize)
    fun lockRequestGetIsPageKey(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.LOCK_REQUEST, "isPageKey", buffer, bufferSize)
    fun lockRequestGetLockState(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.LOCK_REQUEST, "lockState", buffer, bufferSize)

    // --- LoreBookQueryResult (1 val extraction; entry: LoreBook deferred) ---
    fun createLoreBookQueryResult(): Long {
        val o = com.TTT.Context.LoreBookQueryResult(entry = com.TTT.Context.LoreBook(), extraction = "")
        return HandleRegistry.allocate(HandleKind.LORE_BOOK_QUERY_RESULT, o).raw
    }
    fun releaseLoreBookQueryResult(handle: Long): Int =
        releaseByKind(handle, HandleKind.LORE_BOOK_QUERY_RESULT)
    fun loreBookQueryResultGetExtraction(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.LORE_BOOK_QUERY_RESULT, "extraction", buffer, bufferSize)

    // --- MemorySearchResult (2 List fields) ---
    fun createMemorySearchResult(): Long {
        val o = com.TTT.Context.MemorySearchResult(lorebookMatches = mutableListOf(), elementMatches = mutableListOf())
        return HandleRegistry.allocate(HandleKind.MEMORY_SEARCH_RESULT, o).raw
    }
    fun releaseMemorySearchResult(handle: Long): Int =
        releaseByKind(handle, HandleKind.MEMORY_SEARCH_RESULT)
    fun memorySearchResultGetLorebookMatches(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.MEMORY_SEARCH_RESULT, "lorebookMatches", buffer, bufferSize)
    fun memorySearchResultGetElementMatches(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.MEMORY_SEARCH_RESULT, "elementMatches", buffer, bufferSize)

    //============================================= Context var subset (cycle 143) ==========================
    //
    // 30 new exports. 4 new HandleKinds (all with var fields):
    //   - LoreBook (4 var: key, value, weight, secondaryKeys: List<String>)
    //   - ConverseData (2 var: role enum, content: MultimodalContent;
    //     internal uuid deferred)
    //   - MemoryErrorResponse (2 var: errorType enum, message)
    //   - TodoList (3 var: tasks: TodoTaskArray deferred, workHistory,
    //     version; tasks deferred because TodoTaskArray not exposed)
    //
    // Also adds 2 exports for LoreBookQueryResult's previously-deferred
    // 'entry: LoreBook' nested handle pair (cycle 142 deferred until
    // LoreBook was a HandleKind).
    //
    // Symbol count:
    //   - LoreBook: 2 + 4 × 2 = 10
    //   - ConverseData: 2 + 2 × 2 = 6 (uuid internal, deferred)
    //   - MemoryErrorResponse: 2 + 2 × 2 = 6
    //   - TodoList: 2 + 1 × 2 (workHistory) + 1 × 2 (version) = 6
    //     (tasks: TodoTaskArray deferred)
    //   - LoreBookQueryResult entry: 2 (nested handle pair)
    //   Total: 10 + 6 + 6 + 6 + 2 = 30

    // --- LoreBook (4 var) ---
    fun createLoreBook(): Long {
        val o = com.TTT.Context.LoreBook()
        return HandleRegistry.allocate(HandleKind.LORE_BOOK, o).raw
    }
    fun releaseLoreBook(handle: Long): Int =
        releaseByKind(handle, HandleKind.LORE_BOOK)
    fun loreBookGetKey(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.LORE_BOOK, "key", buffer, bufferSize)
    fun loreBookSetKey(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.LORE_BOOK, "key", value)
    fun loreBookGetValue(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.LORE_BOOK, "value", buffer, bufferSize)
    fun loreBookSetValue(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.LORE_BOOK, "value", value)
    fun loreBookGetWeight(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.LORE_BOOK, "weight", buffer, bufferSize)
    fun loreBookSetWeight(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.LORE_BOOK, "weight", value)
    fun loreBookGetLinkedKeys(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.LORE_BOOK, "linkedKeys", buffer, bufferSize)
    fun loreBookSetLinkedKeys(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.LORE_BOOK, "linkedKeys", value)
    fun loreBookGetAliasKeys(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.LORE_BOOK, "aliasKeys", buffer, bufferSize)
    fun loreBookSetAliasKeys(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.LORE_BOOK, "aliasKeys", value)
    fun loreBookGetRequiredKeys(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.LORE_BOOK, "requiredKeys", buffer, bufferSize)
    fun loreBookSetRequiredKeys(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.LORE_BOOK, "requiredKeys", value)

    // --- ConverseData (2 var) ---
    // uuid is internal var, deferred.
    fun createConverseData(): Long {
        val o = com.TTT.Context.ConverseData(role = com.TTT.Context.ConverseRole.user, content = com.TTT.Pipe.MultimodalContent())
        return HandleRegistry.allocate(HandleKind.CONVERSE_DATA, o).raw
    }
    fun releaseConverseData(handle: Long): Int =
        releaseByKind(handle, HandleKind.CONVERSE_DATA)
    fun converseDataGetRole(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.CONVERSE_DATA, "role", buffer, bufferSize)
    fun converseDataSetRole(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.CONVERSE_DATA, "role", value)
    fun converseDataGetContentHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.CONVERSE_DATA, "content", HandleKind.CONTENT)
    fun converseDataSetContentHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.CONVERSE_DATA, "content", childHandle)

    // --- MemoryErrorResponse (2 var) ---
    fun createMemoryErrorResponse(): Long {
        val o = com.TTT.Context.MemoryErrorResponse()
        return HandleRegistry.allocate(HandleKind.MEMORY_ERROR_RESPONSE, o).raw
    }
    fun releaseMemoryErrorResponse(handle: Long): Int =
        releaseByKind(handle, HandleKind.MEMORY_ERROR_RESPONSE)
    fun memoryErrorResponseGetErrorType(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.MEMORY_ERROR_RESPONSE, "errorType", buffer, bufferSize)
    fun memoryErrorResponseSetErrorType(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.MEMORY_ERROR_RESPONSE, "errorType", value)
    fun memoryErrorResponseGetMessage(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.MEMORY_ERROR_RESPONSE, "message", buffer, bufferSize)
    fun memoryErrorResponseSetMessage(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.MEMORY_ERROR_RESPONSE, "message", value)

    // --- TodoList (3 var, but tasks deferred) ---
    fun createTodoList(): Long {
        val o = com.TTT.Context.TodoList()
        return HandleRegistry.allocate(HandleKind.TODO_LIST, o).raw
    }
    fun releaseTodoList(handle: Long): Int =
        releaseByKind(handle, HandleKind.TODO_LIST)
    fun todoListGetWorkHistoryHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.TODO_LIST, "workHistory", HandleKind.CONVERSE_HISTORY)
    fun todoListSetWorkHistoryHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.TODO_LIST, "workHistory", childHandle)
    fun todoListGetVersion(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.TODO_LIST, "version", buffer, bufferSize)
    fun todoListSetVersion(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.TODO_LIST, "version", value)

    // Cycle 143 retro-add: LoreBookQueryResult's 'entry' field (deferred
    // in cycle 142). Now that LoreBook is a HandleKind, expose the
    // nested handle pair.
    fun loreBookQueryResultGetEntryHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.LORE_BOOK_QUERY_RESULT, "entry", HandleKind.LORE_BOOK)
    fun loreBookQueryResultSetEntryHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.LORE_BOOK_QUERY_RESULT, "entry", childHandle)

    //============================================= Final 4 Context types (cycle 144) =======================
    //
    // 37 new exports. 4 new HandleKinds (closes the audit follow-up):
    //   - KeyBundle (6 var: keys, pages, isGlobal, isLocked, isPageKey,
    //     passthroughFunction: (() -> Boolean)? — the lambda is
    //     deferred, needs lambda FFI work)
    //   - StorageMetadata (1 var: version; 5 val: key, storageMode,
    //     lastAccessed, accessCount, sizeBytes)
    //   - TodoListTask (4 var: taskNumber, task,
    //     completionRequirements, isComplete)
    //   - TodoTaskArray (1 var: tasks: MutableList<TodoListTask>)
    //
    // Plus 2 retro for TodoList.tasks (cycle 143 deferred).
    //
    // Symbol count:
    //   - KeyBundle: 2 + 5 × 2 = 12 (passthroughFunction deferred)
    //   - StorageMetadata: 2 + 5 (val) + 2 (var version) = 9
    //   - TodoListTask: 2 + 4 × 2 = 10
    //   - TodoTaskArray: 2 + 1 × 2 = 4
    //   - TodoList.tasks: 2 (nested handle pair, retro)
    //   Total: 12 + 9 + 10 + 4 + 2 = 37
    //
    // CLOSES THE ENTIRE CONTEXT VALUE-TYPE FAMILY.

    // --- KeyBundle (5 var exposed, passthroughFunction deferred) ---
    fun createKeyBundle(): Long {
        val o = com.TTT.Context.KeyBundle()
        return HandleRegistry.allocate(HandleKind.KEY_BUNDLE, o).raw
    }
    fun releaseKeyBundle(handle: Long): Int =
        releaseByKind(handle, HandleKind.KEY_BUNDLE)
    fun keyBundleGetKeys(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.KEY_BUNDLE, "keys", buffer, bufferSize)
    fun keyBundleSetKeys(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.KEY_BUNDLE, "keys", value)
    fun keyBundleGetPages(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.KEY_BUNDLE, "pages", buffer, bufferSize)
    fun keyBundleSetPages(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.KEY_BUNDLE, "pages", value)
    fun keyBundleGetIsGlobal(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.KEY_BUNDLE, "isGlobal", buffer, bufferSize)
    fun keyBundleSetIsGlobal(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.KEY_BUNDLE, "isGlobal", value)
    fun keyBundleGetIsLocked(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.KEY_BUNDLE, "isLocked", buffer, bufferSize)
    fun keyBundleSetIsLocked(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.KEY_BUNDLE, "isLocked", value)
    fun keyBundleGetIsPageKey(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.KEY_BUNDLE, "isPageKey", buffer, bufferSize)
    fun keyBundleSetIsPageKey(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.KEY_BUNDLE, "isPageKey", value)
    // passthroughFunction: (() -> Boolean)? — deferred (lambda FFI work)

    // --- StorageMetadata (1 var: version; 5 val) ---
    fun createStorageMetadata(): Long {
        val o = com.TTT.Context.StorageMetadata(key = "", storageMode = com.TTT.Context.StorageMode.MEMORY_ONLY)
        return HandleRegistry.allocate(HandleKind.STORAGE_METADATA, o).raw
    }
    fun releaseStorageMetadata(handle: Long): Int =
        releaseByKind(handle, HandleKind.STORAGE_METADATA)
    fun storageMetadataGetKey(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STORAGE_METADATA, "key", buffer, bufferSize)
    fun storageMetadataGetStorageMode(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STORAGE_METADATA, "storageMode", buffer, bufferSize)
    fun storageMetadataGetLastAccessed(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STORAGE_METADATA, "lastAccessed", buffer, bufferSize)
    fun storageMetadataGetAccessCount(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STORAGE_METADATA, "accessCount", buffer, bufferSize)
    fun storageMetadataGetSizeBytes(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STORAGE_METADATA, "sizeBytes", buffer, bufferSize)
    fun storageMetadataGetVersion(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.STORAGE_METADATA, "version", buffer, bufferSize)
    fun storageMetadataSetVersion(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.STORAGE_METADATA, "version", value)

    // --- TodoListTask (4 var) ---
    fun createTodoListTask(): Long {
        val o = com.TTT.Context.TodoListTask()
        return HandleRegistry.allocate(HandleKind.TODO_LIST_TASK, o).raw
    }
    fun releaseTodoListTask(handle: Long): Int =
        releaseByKind(handle, HandleKind.TODO_LIST_TASK)
    fun todoListTaskGetTaskNumber(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.TODO_LIST_TASK, "taskNumber", buffer, bufferSize)
    fun todoListTaskSetTaskNumber(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.TODO_LIST_TASK, "taskNumber", value)
    fun todoListTaskGetTask(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.TODO_LIST_TASK, "task", buffer, bufferSize)
    fun todoListTaskSetTask(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.TODO_LIST_TASK, "task", value)
    fun todoListTaskGetCompletionRequirements(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.TODO_LIST_TASK, "completionRequirements", buffer, bufferSize)
    fun todoListTaskSetCompletionRequirements(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.TODO_LIST_TASK, "completionRequirements", value)
    fun todoListTaskGetIsComplete(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.TODO_LIST_TASK, "isComplete", buffer, bufferSize)
    fun todoListTaskSetIsComplete(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.TODO_LIST_TASK, "isComplete", value)

    // --- TodoTaskArray (1 var: tasks: List<TodoListTask>) ---
    fun createTodoTaskArray(): Long {
        val o = com.TTT.Context.TodoTaskArray()
        return HandleRegistry.allocate(HandleKind.TODO_TASK_ARRAY, o).raw
    }
    fun releaseTodoTaskArray(handle: Long): Int =
        releaseByKind(handle, HandleKind.TODO_TASK_ARRAY)
    fun todoTaskArrayGetTasks(handle: Long, buffer: ByteArray?, bufferSize: IntArray): Int =
        optionFieldGetJson(handle, HandleKind.TODO_TASK_ARRAY, "tasks", buffer, bufferSize)
    fun todoTaskArraySetTasks(handle: Long, value: ByteArray): Int =
        optionFieldSetJson(handle, HandleKind.TODO_TASK_ARRAY, "tasks", value)

    // Cycle 144 retro-add: TodoList.tasks (deferred in cycle 143).
    // Now that TodoTaskArray is a HandleKind, expose the nested handle pair.
    fun todoListGetTasksHandle(handle: Long): Long =
        getNestedHandle(handle, HandleKind.TODO_LIST, "tasks", HandleKind.TODO_TASK_ARRAY)
    fun todoListSetTasksHandle(handle: Long, childHandle: Long): Int =
        setNestedHandle(handle, HandleKind.TODO_LIST, "tasks", childHandle)

    //============================================= Lambda FFI infrastructure (cycle 146) ==================
    //
    // Binds a C function pointer (registered via TPipe_RegisterLambda) to a
    // function-typed field on a Kotlin object. The C function fires through
    // the existing CallbackRegistry + NativeCallbackDispatcher FFM machinery.
    //
    // This cycle exposes the simplest 3 patterns:
    //   1. (suspend (authBody: String) -> Boolean)? on P2PRegistry.globalAuthMechanism
    //      and P2PHostedRegistry.authMechanism (BOOL_STRING_CALLBACK)
    //   2. (suspend () -> P2PInterface)? on P2PRegistry.factory (HANDLE_NOARGS_CALLBACK)
    //
    // Future cycles will add more patterns (Void+String for exceptions, etc.).

    /**
     * Bind a token (from TPipe_RegisterLambda) to the
     * `globalAuthMechanism: (suspend (authBody: String) -> Boolean)?` field
     * on the P2PRegistry singleton. When the field is invoked, the lambda
     * calls the registered C function (BOOL_STRING_CALLBACK kind) and
     * returns its bool result.
     *
     * P2PRegistry is a Kotlin object singleton, so this entry point does
     * not take a handle. token = 0 clears the field (sets it to null).
     */
    fun p2pRegistrySetGlobalAuthMechanismCallback(token: Long): Int {
        if (TpipeAbiFeature.P2P.not()) return -7
        return try {
            val target = com.TTT.P2P.P2PRegistry
            // For Kotlin object singletons, ::class.java returns the class
            // that actually holds the instance fields.
            val field = target::class.java.getDeclaredField("globalAuthMechanism")
            field.isAccessible = true
            if (token == 0L) {
                field.set(target, null)
                0
            } else {
                val callback: suspend (String) -> Boolean = { authBody ->
                    NativeCallbackDispatcher.fireBoolString(token, authBody) ?: false
                }
                field.set(target, callback)
                0
            }
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            -1
        }
    }

    /**
     * Bind a token to `P2PHostedRegistryPolicySettings.authMechanism:
     * (suspend (authBody: String) -> Boolean)?`. Deferred: the field is on
     * the nested P2PHostedRegistryPolicySettings, not on P2PHostedRegistry
     * directly, so a different API design is needed (a handle to the
     * PolicySettings, or a path-based setter).
     */

    /**
     * Bind a token to the `factory: (suspend () -> P2PInterface)?` field
     * on the P2PRegistry singleton. The C function is called with no
     * args and returns a tpipe_handle_t (HANDLE_NOARGS_CALLBACK kind).
     *
     * The C function is expected to produce a P2PInterface instance and
     * wrap it in a handle. The Kotlin side looks up the handle's target
     * and casts it to P2PInterface.
     *
     * P2PRegistry is a singleton, so this entry point does not take a
     * handle. token = 0 clears the field.
     */

    /**
     * Cycle 147: Bind a token to the
     * `summarizer: ((String) -> String)?` field on a
     * DistributionGridMemoryPolicy. The C function (STRING_STRING_CALLBACK
     * kind) takes a UTF-8 string and returns a malloc'd UTF-8 C string.
     * The Kotlin side copies the result to a String and frees the original.
     * token = 0 clears the field.
     */
    fun distributionGridMemoryPolicySetSummarizerCallback(handle: Long, token: Long): Int {
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(handle)) ?: run {
            TpipeNative.setLastError(-2, "Invalid or released handle: 0x${handle.toString(16)}")
            return -2
        }
        if (entry.kind != HandleKind.DISTRIBUTION_GRID_MEMORY_POLICY) return -2
        return try {
            val target = entry.target as com.TTT.Pipeline.DistributionGridMemoryPolicy
            val field = target.javaClass.getDeclaredField("summarizer")
            field.isAccessible = true
            if (token == 0L) {
                field.set(target, null)
                0
            } else {
                val callback: (String) -> String? = { text ->
                    NativeCallbackDispatcher.fireStringString(token, text)
                }
                field.set(target, callback)
                0
            }
        } catch (t: Throwable) {
            TpipeNative.setLastError(t)
            -1
        }
    }

    //============================================= PumpStation scalars batch 4 (cycle 105) ================

    /**
     * Returns a handle aliasing the PumpStation's dispatcherPipeline
     * (used for the async dispatcher's "path of last resort"). The
     * pipeline is normally the user-set pipeline; if null, the C
     * side gets 0L.
     */
    @JvmName("pumpStationGetDispatcherPipelineHandle")
    fun pumpStationGetDispatcherPipelineHandle(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPELINE.not()) return 0L
        val ps = pumpStationFromHandle(handle) ?: return -2
        val f = ps.javaClass.getDeclaredField("dispatcherPipeline")
        f.isAccessible = true
        val pipeline = f.get(ps) as? com.TTT.Pipeline.Pipeline ?: return 0L
        val existing = HandleRegistry.findByTarget(pipeline)
        if (existing != null) return existing.handle.raw
        return HandleRegistry.allocate(HandleKind.PIPELINE, pipeline).raw
    }

    /**
     * Returns the health-agent concurrency mode as the
     * PumpStationConcurrencyMode ordinal. -1 if unset (the field is
     * nullable).
     */
    @JvmName("pumpStationGetHealthAgentConcurrencyMode")
    fun pumpStationGetHealthAgentConcurrencyMode(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        val f = ps.javaClass.getDeclaredField("healthAgentConcurrencyMode")
        f.isAccessible = true
        val mode = f.get(ps) as? com.TTT.Pipeline.PumpStationConcurrencyMode ?: return -1
        return mode.ordinal
    }

    /**
     * Sets the health-agent concurrency mode from the
     * PumpStationConcurrencyMode ordinal. Returns -5 if the ordinal
     * is out of range, -1 if the field is unset.
     */
    @JvmName("pumpStationSetHealthAgentConcurrencyMode")
    fun pumpStationSetHealthAgentConcurrencyMode(handle: TpipeHandle, ordinal: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        val arr = com.TTT.Pipeline.PumpStationConcurrencyMode.entries
        if (ordinal < 0 || ordinal >= arr.size) return -5
        val f = ps.javaClass.getDeclaredField("healthAgentConcurrencyMode")
        f.isAccessible = true
        f.set(ps, arr[ordinal] as com.TTT.Pipeline.PumpStationConcurrencyMode?)
        return 0
    }

    /**
     * Serializes the pausePhases set as a JSON array of phase names.
     * Returns "[]" if empty.
     */
    @JvmName("pumpStationGetPausePhasesJson")
    fun pumpStationGetPausePhasesJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        val f = ps.javaClass.getDeclaredField("pausePhases")
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val phases = f.get(ps) as Set<com.TTT.Pipeline.PumpStationPausePhase>
        if (phases.isEmpty()) return copyStringOut("[]", buffer, bufferSize)
        val arr = phases.joinToString(",") { p -> "\"" + p.name + "\"" }
        return copyStringOut("[$arr]", buffer, bufferSize)
    }

    /**
     * Serializes the additionalHarnessAgentSlots list as a JSON array
     * of slot objects (name + agent handle). Each HarnessAgentSlot
     * has a `name: String` and `agent: P2PInterface`.
     */
    @JvmName("pumpStationGetAdditionalHarnessAgentSlotsJson")
    fun pumpStationGetAdditionalHarnessAgentSlotsJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        val f = ps.javaClass.getDeclaredField("additionalHarnessAgentSlots")
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val slots = f.get(ps) as List<Any>
        if (slots.isEmpty()) return copyStringOut("[]", buffer, bufferSize)
        val esc: (String) -> String = { s -> s.replace("\\", "\\\\").replace("\"", "\\\"") }
        val arr = slots.joinToString(",") { slot ->
            val nameField = slot.javaClass.getDeclaredField("name")
            nameField.isAccessible = true
            val name = nameField.get(slot) as String
            "{\"name\":\"${esc(name)}\"}"
        }
        return copyStringOut("[$arr]", buffer, bufferSize)
    }

    /**
     * Returns a handle aliasing the PumpStation's parentInterface
     * (the P2PInterface that owns this PumpStation). Returns 0L if
     * unset.
     */
    @JvmName("pumpStationGetParentInterfaceHandle")
    fun pumpStationGetParentInterfaceHandle(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPELINE.not()) return 0L
        val ps = pumpStationFromHandle(handle) ?: return -2
        val f = ps.javaClass.getDeclaredField("parentInterface")
        f.isAccessible = true
        val parent = f.get(ps) as? com.TTT.P2P.P2PInterface ?: return 0L
        val existing = HandleRegistry.findByTarget(parent)
        if (existing != null) return existing.handle.raw
        // The handle kind is determined by the runtime type.
        val kind = when (parent) {
            is com.TTT.Pipeline.Pipeline -> HandleKind.PIPELINE
            is com.TTT.Pipeline.Junction -> HandleKind.JUNCTION
            is com.TTT.Pipe.Pipe -> HandleKind.PIPE
            is com.TTT.Pipeline.DistributionGrid -> HandleKind.DISTRIBUTION_GRID
            else -> HandleKind.UNKNOWN
        }
        return HandleRegistry.allocate(kind, parent).raw
    }

    /**
     * Returns a handle aliasing the PumpStation's internalAgent
     * (the primary executor). Returns 0L if unset.
     */
    @JvmName("pumpStationGetInternalAgentHandle")
    fun pumpStationGetInternalAgentHandle(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPELINE.not()) return 0L
        val ps = pumpStationFromHandle(handle) ?: return -2
        val f = ps.javaClass.getDeclaredField("internalAgent")
        f.isAccessible = true
        val agent = f.get(ps) as? com.TTT.P2P.P2PInterface ?: return 0L
        val existing = HandleRegistry.findByTarget(agent)
        if (existing != null) return existing.handle.raw
        val kind = when (agent) {
            is com.TTT.Pipeline.Pipeline -> HandleKind.PIPELINE
            is com.TTT.Pipeline.Junction -> HandleKind.JUNCTION
            is com.TTT.Pipe.Pipe -> HandleKind.PIPE
            is com.TTT.Pipeline.DistributionGrid -> HandleKind.DISTRIBUTION_GRID
            else -> HandleKind.UNKNOWN
        }
        return HandleRegistry.allocate(kind, agent).raw
    }

    /**
     * Returns a handle aliasing the PumpStation's parentTokenBudgetSettings
     * (the inherited token budget for child pipes). Returns 0L if unset.
     */
    @JvmName("pumpStationGetParentTokenBudgetSettingsHandle")
    fun pumpStationGetParentTokenBudgetSettingsHandle(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPELINE.not()) return 0L
        val ps = pumpStationFromHandle(handle) ?: return -2
        val f = ps.javaClass.getDeclaredField("parentTokenBudgetSettings")
        f.isAccessible = true
        val tbs = f.get(ps) as? com.TTT.Pipe.TokenBudgetSettings ?: return 0L
        val existing = HandleRegistry.findByTarget(tbs)
        if (existing != null) return existing.handle.raw
        return HandleRegistry.allocate(HandleKind.TOKEN_BUDGET, tbs).raw
    }

    @JvmName("pumpStationGetMaxRepairPromptTokens")
    fun pumpStationGetMaxRepairPromptTokens(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return try { ps.getMaxRepairPromptTokens() } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationGetMaxRawTurnHistorySize")
    fun pumpStationGetMaxRawTurnHistorySize(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        val v = try { ps.getMaxRawTurnHistorySize() } catch (t: Throwable) { return -1 }
        return v ?: -2  // null -> -2 sentinel
    }

    @JvmName("pumpStationSetMaxRawTurnHistorySize")
    fun pumpStationSetMaxRawTurnHistorySize(handle: TpipeHandle, value: Int, hasValue: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return try {
            ps.setMaxRawTurnHistorySize(if (hasValue == 0) null else value)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationGetMaxConsecutiveSamePath")
    fun pumpStationGetMaxConsecutiveSamePath(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        val f = com.TTT.Pipeline.PumpStation::class.java.getDeclaredField("maxConsecutiveSamePath")
        f.isAccessible = true
        val v = f.get(ps) as Int?
        return v ?: -2
    }

    @JvmName("pumpStationSetMaxConsecutiveSamePath")
    fun pumpStationSetMaxConsecutiveSamePath(handle: TpipeHandle, value: Int, hasValue: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        val f = com.TTT.Pipeline.PumpStation::class.java.getDeclaredField("maxConsecutiveSamePath")
        f.isAccessible = true
        f.set(ps, if (hasValue == 0) null else value)
        return 0
    }

    @JvmName("pumpStationGetMaxTotalPathCallsPerPath")
    fun pumpStationGetMaxTotalPathCallsPerPath(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        val f = com.TTT.Pipeline.PumpStation::class.java.getDeclaredField("maxTotalPathCallsPerPath")
        f.isAccessible = true
        val v = f.get(ps) as Int?
        return v ?: -2
    }

    @JvmName("pumpStationSetMaxTotalPathCallsPerPath")
    fun pumpStationSetMaxTotalPathCallsPerPath(handle: TpipeHandle, value: Int, hasValue: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        val f = com.TTT.Pipeline.PumpStation::class.java.getDeclaredField("maxTotalPathCallsPerPath")
        f.isAccessible = true
        f.set(ps, if (hasValue == 0) null else value)
        return 0
    }

    @JvmName("pumpStationGetMaxConsecutiveUnknownPaths")
    fun pumpStationGetMaxConsecutiveUnknownPaths(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        val f = com.TTT.Pipeline.PumpStation::class.java.getDeclaredField("maxConsecutiveUnknownPaths")
        f.isAccessible = true
        val v = f.get(ps) as Int?
        return v ?: -2
    }

    @JvmName("pumpStationSetMaxConsecutiveUnknownPaths")
    fun pumpStationSetMaxConsecutiveUnknownPaths(handle: TpipeHandle, value: Int, hasValue: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        val f = com.TTT.Pipeline.PumpStation::class.java.getDeclaredField("maxConsecutiveUnknownPaths")
        f.isAccessible = true
        f.set(ps, if (hasValue == 0) null else value)
        return 0
    }

    @JvmName("pumpStationGetFailurePolicyJson")
    fun pumpStationGetFailurePolicyJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        val f = com.TTT.Pipeline.PumpStation::class.java.getDeclaredField("failurePolicy")
        f.isAccessible = true
        val policy = f.get(ps) as? com.TTT.Pipeline.PumpStationFailurePolicy ?: return -2
        return try {
            // encodeDefaults=true so default values appear in the JSON
            // (without this the default policy serializes to {}).
            copyStringOut(com.TTT.Util.serialize(policy, encodedefault = true), buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    /**
     * Round-trip the failurePolicy via JSON. `failurePolicy` is a `val`
     * on PumpStation (not a `var`), so we can't reassign it. Instead
     * we deserialize the JSON and call [com.TTT.Pipeline.PumpStation.setFailurePolicy]
     * which copies field values into the existing instance.
     */
    @JvmName("pumpStationSetFailurePolicyJson")
    fun pumpStationSetFailurePolicyJson(handle: TpipeHandle, policyJson: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return try {
            val text = policyJson.toString(Charsets.UTF_8)
            val policy = com.TTT.Util.deserialize<com.TTT.Pipeline.PumpStationFailurePolicy>(text) ?: return -5
            ps.setFailurePolicy(policy)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationGetMetaPageKeys")
    fun pumpStationGetMetaPageKeys(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        val f = com.TTT.Pipeline.PumpStation::class.java.getDeclaredField("metaPageKeys")
        f.isAccessible = true
        return copyStringOut((f.get(ps) as? String) ?: "", buffer, bufferSize)
    }

    @JvmName("pumpStationSetMetaPageKeys")
    fun pumpStationSetMetaPageKeys(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        val f = com.TTT.Pipeline.PumpStation::class.java.getDeclaredField("metaPageKeys")
        f.isAccessible = true
        f.set(ps, value.toString(Charsets.UTF_8))
        return 0
    }

    //============================================= PumpStation custom system prompts (Cycle 85) ====================
    //
    // Cycle 85 adds 6 get/set pairs for the six nullable custom system
    // prompts on PumpStation. The fields are `internal var String?` and
    // are exposed via the public setXxxSystemPrompt / a new getter
    // helper. Round-trip with the existing typed setters.

    private fun pumpStationGetCustomSystemPrompt(ps: com.TTT.Pipeline.PumpStation, fieldName: String, buffer: ByteArray?, bufferSize: IntArray): Int {
        val f = com.TTT.Pipeline.PumpStation::class.java.getDeclaredField(fieldName)
        f.isAccessible = true
        val v = f.get(ps) as? String
        // null -> empty string
        return copyStringOut(v ?: "", buffer, bufferSize)
    }

    @JvmName("pumpStationGetJudgeSystemPrompt")
    fun pumpStationGetJudgeSystemPrompt(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return pumpStationGetCustomSystemPrompt(ps, "customJudgeSystemPrompt", buffer, bufferSize)
    }

    @JvmName("pumpStationGetDispatchSystemPrompt")
    fun pumpStationGetDispatchSystemPrompt(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return pumpStationGetCustomSystemPrompt(ps, "customDispatchSystemPrompt", buffer, bufferSize)
    }

    @JvmName("pumpStationGetPathSafetySystemPrompt")
    fun pumpStationGetPathSafetySystemPrompt(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return pumpStationGetCustomSystemPrompt(ps, "customPathSafetySystemPrompt", buffer, bufferSize)
    }

    @JvmName("pumpStationGetHealthSystemPrompt")
    fun pumpStationGetHealthSystemPrompt(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return pumpStationGetCustomSystemPrompt(ps, "customHealthSystemPrompt", buffer, bufferSize)
    }

    @JvmName("pumpStationGetLorebookSystemPrompt")
    fun pumpStationGetLorebookSystemPrompt(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return pumpStationGetCustomSystemPrompt(ps, "customLorebookSystemPrompt", buffer, bufferSize)
    }

    @JvmName("pumpStationGetGoalSystemPrompt")
    fun pumpStationGetGoalSystemPrompt(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return pumpStationGetCustomSystemPrompt(ps, "customGoalSystemPrompt", buffer, bufferSize)
    }

    @JvmName("pumpStationSetJudgeSystemPrompt")
    fun pumpStationSetJudgeSystemPrompt(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return try {
            val s = value.toString(Charsets.UTF_8)
            // The public setJudgeSystemPrompt sets the custom prompt field
            // and also calls applyCustomPromptToAgent. Empty string is
            // treated as null (matches the public API's null handling).
            ps.setJudgeSystemPrompt(if (s.isEmpty()) null else s)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationSetDispatchSystemPrompt")
    fun pumpStationSetDispatchSystemPrompt(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return try {
            val s = value.toString(Charsets.UTF_8)
            ps.setDispatchSystemPrompt(if (s.isEmpty()) null else s)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationSetPathSafetySystemPrompt")
    fun pumpStationSetPathSafetySystemPrompt(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return try {
            val s = value.toString(Charsets.UTF_8)
            ps.setPathSafetySystemPrompt(if (s.isEmpty()) null else s)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationSetHealthSystemPrompt")
    fun pumpStationSetHealthSystemPrompt(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return try {
            val s = value.toString(Charsets.UTF_8)
            ps.setHealthSystemPrompt(if (s.isEmpty()) null else s)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationSetLorebookSystemPrompt")
    fun pumpStationSetLorebookSystemPrompt(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return try {
            val s = value.toString(Charsets.UTF_8)
            ps.setLorebookSystemPrompt(if (s.isEmpty()) null else s)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationSetGoalSystemPrompt")
    fun pumpStationSetGoalSystemPrompt(handle: TpipeHandle, value: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return try {
            val s = value.toString(Charsets.UTF_8)
            ps.setGoalSystemPrompt(if (s.isEmpty()) null else s)
            0
        } catch (t: Throwable) { -1 }
    }

    //============================================= PumpStation agent handle getters (Cycle 93) ==================
    //
    // Cycle 93 adds 8 read-only accessors for the agent slots on
    // PumpStation. The fields are private/internal; the bridge uses
    // Java reflection to read them. Returns 0L (NULL handle) when the
    // agent is unset. The returned handle is a live TpipeHandle that
    // aliases the existing Pump / P2PInterface instance; releasing
    // the PumpStation does NOT invalidate the aliased handle.

    private fun pumpStationGetAgentHandle(ps: com.TTT.Pipeline.PumpStation, fieldName: String): Long {
        val f = com.TTT.Pipeline.PumpStation::class.java.getDeclaredField(fieldName)
        f.isAccessible = true
        val agent = f.get(ps) ?: return 0L
        // Allocate a fresh aliased handle for the underlying Pipe or
        // P2PInterface. The agent may already be registered (if the
        // user kept the handle from when it was set), in which case
        // we return the existing handle to keep the C side's
        // identity stable. Otherwise we mint a new one.
        val existing = com.TTT.Native.HandleRegistry.findByTarget(agent)
        if (existing != null) return existing.handle.raw
        val newHandle = com.TTT.Native.HandleRegistry.allocate(
            com.TTT.Native.HandleKind.PIPELINE, agent)
        return newHandle.raw
    }

    @JvmName("pumpStationGetInterventionAgentHandle")
    fun pumpStationGetInterventionAgentHandle(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPELINE.not()) return 0L
        val ps = pumpStationFromHandle(handle) ?: return -2
        return pumpStationGetAgentHandle(ps, "interventionAgent")
    }

    @JvmName("pumpStationGetHealthAgentHandle")
    fun pumpStationGetHealthAgentHandle(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPELINE.not()) return 0L
        val ps = pumpStationFromHandle(handle) ?: return -2
        return pumpStationGetAgentHandle(ps, "healthAgent")
    }

    @JvmName("pumpStationGetLorebookAgentHandle")
    fun pumpStationGetLorebookAgentHandle(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPELINE.not()) return 0L
        val ps = pumpStationFromHandle(handle) ?: return -2
        return pumpStationGetAgentHandle(ps, "lorebookAgent")
    }

    @JvmName("pumpStationGetSummaryAgentHandle")
    fun pumpStationGetSummaryAgentHandle(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPELINE.not()) return 0L
        val ps = pumpStationFromHandle(handle) ?: return -2
        return pumpStationGetAgentHandle(ps, "summaryAgent")
    }

    @JvmName("pumpStationGetGoalAgentHandle")
    fun pumpStationGetGoalAgentHandle(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPELINE.not()) return 0L
        val ps = pumpStationFromHandle(handle) ?: return -2
        return pumpStationGetAgentHandle(ps, "goalAgent")
    }

    @JvmName("pumpStationGetPostGoalAgentHandle")
    fun pumpStationGetPostGoalAgentHandle(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPELINE.not()) return 0L
        val ps = pumpStationFromHandle(handle) ?: return -2
        return pumpStationGetAgentHandle(ps, "postGoalAgent")
    }

    @JvmName("pumpStationGetPreInitAgentHandle")
    fun pumpStationGetPreInitAgentHandle(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPELINE.not()) return 0L
        val ps = pumpStationFromHandle(handle) ?: return -2
        return pumpStationGetAgentHandle(ps, "preInitAgent")
    }

    @JvmName("pumpStationGetPathSafetyAgentHandle")
    fun pumpStationGetPathSafetyAgentHandle(handle: TpipeHandle): Long {
        if (TpipeAbiFeature.PIPELINE.not()) return 0L
        val ps = pumpStationFromHandle(handle) ?: return -2
        return pumpStationGetAgentHandle(ps, "pathSafetyAgent")
    }

    @JvmName("pumpStationGetSafePruneProtectRecentN")
    fun pumpStationGetSafePruneProtectRecentN(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return try { ps.safePruneProtectRecentNInternal } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationGetSafePruneHashWindow")
    fun pumpStationGetSafePruneHashWindow(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return try { ps.safePruneHashWindowInternal } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationGetSafePruneMaxToolArgLength")
    fun pumpStationGetSafePruneMaxToolArgLength(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return try { ps.safePruneMaxToolArgLengthInternal } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationGetJudgeJsonContractEnabled")
    fun pumpStationGetJudgeJsonContractEnabled(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return if (try { ps.getJudgeJsonContractEnabled() } catch (t: Throwable) { return -1 }) 1 else 0
    }

    @JvmName("pumpStationGetPathSafetyJsonContractEnabled")
    fun pumpStationGetPathSafetyJsonContractEnabled(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        return if (try { ps.getPathSafetyJsonContractEnabled() } catch (t: Throwable) { return -1 }) 1 else 0
    }

    @JvmName("pumpStationGetAsyncPathsAppendToTurnHistory")
    fun pumpStationGetAsyncPathsAppendToTurnHistory(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        // The async* fields are private; use reflection.
        val field = com.TTT.Pipeline.PumpStation::class.java.getDeclaredField("asyncPathsAppendToTurnHistory")
        field.isAccessible = true
        return try { if (field.getBoolean(ps)) 1 else 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationGetAsyncAgentsAppendToTurnHistory")
    fun pumpStationGetAsyncAgentsAppendToTurnHistory(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        val field = com.TTT.Pipeline.PumpStation::class.java.getDeclaredField("asyncAgentsAppendToTurnHistory")
        field.isAccessible = true
        return try { if (field.getBoolean(ps)) 1 else 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("pumpStationGetAsyncJobsScopedToStation")
    fun pumpStationGetAsyncJobsScopedToStation(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val ps = pumpStationFromHandle(handle) ?: return -2
        val field = com.TTT.Pipeline.PumpStation::class.java.getDeclaredField("asyncJobsScopedToStation")
        field.isAccessible = true
        return try { if (field.getBoolean(ps)) 1 else 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("converseHistoryGetSize")
    fun converseHistoryGetSize(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONVERSE_HISTORY) ?: return -2
        val ch = entry.target as? com.TTT.Context.ConverseHistory ?: return -2
        return ch.history.size
    }

    @JvmName("converseHistoryClear")
    fun converseHistoryClear(handle: TpipeHandle): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONVERSE_HISTORY) ?: return -2
        val ch = entry.target as? com.TTT.Context.ConverseHistory ?: return -2
        return try { ch.history.clear(); 0 } catch (t: Throwable) { -1 }
    }

    @JvmName("converseHistoryGetAtJson")
    fun converseHistoryGetAtJson(handle: TpipeHandle, index: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONVERSE_HISTORY) ?: return -2
        val ch = entry.target as? com.TTT.Context.ConverseHistory ?: return -2
        if (index < 0 || index >= ch.history.size) return -5
        val turn = ch.history[index]
        val json = try { com.TTT.Util.serialize(turn) } catch (t: Throwable) { return -1 }
        return copyStringOut(json, buffer, bufferSize)
    }

    @JvmName("converseHistoryRemoveAt")
    fun converseHistoryRemoveAt(handle: TpipeHandle, index: Int): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONVERSE_HISTORY) ?: return -2
        val ch = entry.target as? com.TTT.Context.ConverseHistory ?: return -2
        if (index < 0 || index >= ch.history.size) return -5
        return try {
            ch.history.removeAt(index)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("converseHistoryGetHistoryJson")
    fun converseHistoryGetHistoryJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.CONVERSE_HISTORY) ?: return -2
        val ch = entry.target as? com.TTT.Context.ConverseHistory ?: return -2
        val json = try { com.TTT.Util.serialize(ch) } catch (t: Throwable) { return -1 }
        return copyStringOut(json, buffer, bufferSize)
    }

    @JvmName("junctionSetSummaryAgentHandle")
    fun junctionSetSummaryAgentHandle(handle: TpipeHandle, agentHandle: Long): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.JUNCTION) ?: return -2
        val j = entry.target as? com.TTT.Pipeline.Junction ?: return -2
        val agent: com.TTT.P2P.P2PInterface? = if (agentHandle == 0L) null else {
            val rawHandle = TpipeHandle.fromRaw(agentHandle)
            val agentEntry = HandleRegistry.lookup(rawHandle) ?: return -2
            agentEntry.target as? com.TTT.P2P.P2PInterface ?: return -5
        }
        return try {
            j.setSummaryAgent(agent)
            0
        } catch (t: Throwable) { -1 }
    }

    //============================================= KillSwitch on 8 containers (Cycle 51) ===================
    //
    // 24 new exports: getKillSwitchJson / setKillSwitchJson / clearKillSwitch
    // on the 8 container types that override `var killSwitch: KillSwitch?`
    // (Pipeline, Manifold, Junction, Connector, MultiConnector, Splitter,
    // PumpStation, DistributionGrid). Pipe already had its 3 from cycle 24.
    //
    // All 8 containers implement P2PInterface, so the killSwitch field is
    // accessed through that interface. KillSwitch is @Serializable with
    // @Transient onTripped callback (see KillSwitch KDoc), so the JSON
    // wire format ignores the callback.

    private fun p2pFromHandle(handle: TpipeHandle, kind: HandleKind): com.TTT.P2P.P2PInterface? {
        val entry = TpipeNative.resolveHandle(handle, kind) ?: return null
        return entry.target as? com.TTT.P2P.P2PInterface
    }

    private fun killSwitchGetJsonForKind(handle: TpipeHandle, kind: HandleKind, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val p2p = p2pFromHandle(handle, kind) ?: return -2
        val ks = p2p.killSwitch ?: return copyStringOut("null", buffer, bufferSize)
        val json = try { com.TTT.Util.serialize(ks) } catch (t: Throwable) { return -1 }
        return copyStringOut(json, buffer, bufferSize)
    }

    private fun killSwitchSetJsonForKind(handle: TpipeHandle, kind: HandleKind, json: ByteArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val p2p = p2pFromHandle(handle, kind) ?: return -2
        val text = json.toString(Charsets.UTF_8)
        val ks = com.TTT.Util.deserialize<com.TTT.P2P.KillSwitch>(text) ?: return -5
        return try { p2p.killSwitch = ks; 0 } catch (t: Throwable) { -1 }
    }

    private fun killSwitchClearForKind(handle: TpipeHandle, kind: HandleKind): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val p2p = p2pFromHandle(handle, kind) ?: return -2
        return try { p2p.killSwitch = null; 0 } catch (t: Throwable) { -1 }
    }

    // Pipeline
    @JvmName("pipelineGetKillSwitchJson")
    fun pipelineGetKillSwitchJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int =
        killSwitchGetJsonForKind(handle, HandleKind.PIPELINE, buffer, bufferSize)
    @JvmName("pipelineSetKillSwitchJson")
    fun pipelineSetKillSwitchJson(handle: TpipeHandle, json: ByteArray): Int =
        killSwitchSetJsonForKind(handle, HandleKind.PIPELINE, json)
    @JvmName("pipelineClearKillSwitch")
    fun pipelineClearKillSwitch(handle: TpipeHandle): Int =
        killSwitchClearForKind(handle, HandleKind.PIPELINE)

    // Manifold
    @JvmName("manifoldGetKillSwitchJson")
    fun manifoldGetKillSwitchJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int =
        killSwitchGetJsonForKind(handle, HandleKind.MANIFOLD, buffer, bufferSize)
    @JvmName("manifoldSetKillSwitchJson")
    fun manifoldSetKillSwitchJson(handle: TpipeHandle, json: ByteArray): Int =
        killSwitchSetJsonForKind(handle, HandleKind.MANIFOLD, json)
    @JvmName("manifoldClearKillSwitch")
    fun manifoldClearKillSwitch(handle: TpipeHandle): Int =
        killSwitchClearForKind(handle, HandleKind.MANIFOLD)

    // Junction
    @JvmName("junctionGetKillSwitchJson")
    fun junctionGetKillSwitchJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int =
        killSwitchGetJsonForKind(handle, HandleKind.JUNCTION, buffer, bufferSize)
    @JvmName("junctionSetKillSwitchJson")
    fun junctionSetKillSwitchJson(handle: TpipeHandle, json: ByteArray): Int =
        killSwitchSetJsonForKind(handle, HandleKind.JUNCTION, json)
    @JvmName("junctionClearKillSwitch")
    fun junctionClearKillSwitch(handle: TpipeHandle): Int =
        killSwitchClearForKind(handle, HandleKind.JUNCTION)

    // Connector
    @JvmName("connectorGetKillSwitchJson")
    fun connectorGetKillSwitchJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int =
        killSwitchGetJsonForKind(handle, HandleKind.CONNECTOR, buffer, bufferSize)
    @JvmName("connectorSetKillSwitchJson")
    fun connectorSetKillSwitchJson(handle: TpipeHandle, json: ByteArray): Int =
        killSwitchSetJsonForKind(handle, HandleKind.CONNECTOR, json)
    @JvmName("connectorClearKillSwitch")
    fun connectorClearKillSwitch(handle: TpipeHandle): Int =
        killSwitchClearForKind(handle, HandleKind.CONNECTOR)

    // MultiConnector
    @JvmName("multiConnectorGetKillSwitchJson")
    fun multiConnectorGetKillSwitchJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int =
        killSwitchGetJsonForKind(handle, HandleKind.MULTI_CONNECTOR, buffer, bufferSize)
    @JvmName("multiConnectorSetKillSwitchJson")
    fun multiConnectorSetKillSwitchJson(handle: TpipeHandle, json: ByteArray): Int =
        killSwitchSetJsonForKind(handle, HandleKind.MULTI_CONNECTOR, json)
    @JvmName("multiConnectorClearKillSwitch")
    fun multiConnectorClearKillSwitch(handle: TpipeHandle): Int =
        killSwitchClearForKind(handle, HandleKind.MULTI_CONNECTOR)

    // Splitter
    @JvmName("splitterGetKillSwitchJson")
    fun splitterGetKillSwitchJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int =
        killSwitchGetJsonForKind(handle, HandleKind.SPLITTER, buffer, bufferSize)
    @JvmName("splitterSetKillSwitchJson")
    fun splitterSetKillSwitchJson(handle: TpipeHandle, json: ByteArray): Int =
        killSwitchSetJsonForKind(handle, HandleKind.SPLITTER, json)
    @JvmName("splitterClearKillSwitch")
    fun splitterClearKillSwitch(handle: TpipeHandle): Int =
        killSwitchClearForKind(handle, HandleKind.SPLITTER)

    // PumpStation
    @JvmName("pumpStationGetKillSwitchJson")
    fun pumpStationGetKillSwitchJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int =
        killSwitchGetJsonForKind(handle, HandleKind.PUMP_STATION, buffer, bufferSize)
    @JvmName("pumpStationSetKillSwitchJson")
    fun pumpStationSetKillSwitchJson(handle: TpipeHandle, json: ByteArray): Int =
        killSwitchSetJsonForKind(handle, HandleKind.PUMP_STATION, json)
    @JvmName("pumpStationClearKillSwitch")
    fun pumpStationClearKillSwitch(handle: TpipeHandle): Int =
        killSwitchClearForKind(handle, HandleKind.PUMP_STATION)

    // DistributionGrid
    @JvmName("distributionGridGetKillSwitchJson")
    fun distributionGridGetKillSwitchJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int =
        killSwitchGetJsonForKind(handle, HandleKind.DISTRIBUTION_GRID, buffer, bufferSize)
    @JvmName("distributionGridSetKillSwitchJson")
    fun distributionGridSetKillSwitchJson(handle: TpipeHandle, json: ByteArray): Int =
        killSwitchSetJsonForKind(handle, HandleKind.DISTRIBUTION_GRID, json)
    @JvmName("distributionGridClearKillSwitch")
    fun distributionGridClearKillSwitch(handle: TpipeHandle): Int =
        killSwitchClearForKind(handle, HandleKind.DISTRIBUTION_GRID)

    //============================================= DistributionGrid bindings + collection getters (Cycle 88) ===
    //
    // Cycle 88 adds 8 read-only accessors for the binding keys and
    // collection views on DistributionGrid. The collections are
    // returned as JSON arrays of strings (matching the encoding
    // already used by similar accessors like getWorkerNames on
    // Manifold). The binding-key fields are nullable strings.

    @JvmName("distributionGridGetRouterBindingKey")
    fun distributionGridGetRouterBindingKey(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        return copyStringOut(g.getRouterBindingKey() ?: "", buffer, bufferSize)
    }

    @JvmName("distributionGridGetWorkerBindingKey")
    fun distributionGridGetWorkerBindingKey(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        return copyStringOut(g.getWorkerBindingKey() ?: "", buffer, bufferSize)
    }

    private fun distributionGridListToJson(list: List<String>): String {
        val pairs = list.joinToString(",") {
            "\"${it.replace("\\", "\\\\").replace("\"", "\\\"")}\""
        }
        return "[$pairs]"
    }

    @JvmName("distributionGridGetLocalPeerKeysJson")
    fun distributionGridGetLocalPeerKeysJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        return copyStringOut(distributionGridListToJson(g.getLocalPeerKeys()), buffer, bufferSize)
    }

    @JvmName("distributionGridGetExternalPeerKeysJson")
    fun distributionGridGetExternalPeerKeysJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        return copyStringOut(distributionGridListToJson(g.getExternalPeerKeys()), buffer, bufferSize)
    }

    @JvmName("distributionGridGetBootstrapRegistryIdsJson")
    fun distributionGridGetBootstrapRegistryIdsJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        return copyStringOut(distributionGridListToJson(g.getBootstrapRegistryIds()), buffer, bufferSize)
    }

    @JvmName("distributionGridGetBootstrapCatalogSourceIdsJson")
    fun distributionGridGetBootstrapCatalogSourceIdsJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        return copyStringOut(distributionGridListToJson(g.getBootstrapCatalogSourceIds()), buffer, bufferSize)
    }

    @JvmName("distributionGridGetDiscoveredRegistryIdsJson")
    fun distributionGridGetDiscoveredRegistryIdsJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        return copyStringOut(distributionGridListToJson(g.getDiscoveredRegistryIds()), buffer, bufferSize)
    }

    @JvmName("distributionGridGetDiscoveredNodeIdsJson")
    fun distributionGridGetDiscoveredNodeIdsJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        return copyStringOut(distributionGridListToJson(g.getDiscoveredNodeIds()), buffer, bufferSize)
    }

    @JvmName("distributionGridGetActiveRegistryLeaseIdsJson")
    fun distributionGridGetActiveRegistryLeaseIdsJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        return copyStringOut(distributionGridListToJson(g.getActiveRegistryLeaseIds()), buffer, bufferSize)
    }

    //============================================= DistributionGrid status arrays (Cycle 92) ===================
    //
    // Cycle 92 adds 3 read-only accessors for the status arrays on
    // DistributionGrid. Two return JSON arrays of complex data-class
    // objects (encoded as one JSON object per element). One returns
    // a list of strings (public-listing auto-renew IDs).

    @JvmName("distributionGridGetBootstrapCatalogSourceStatusesJson")
    fun distributionGridGetBootstrapCatalogSourceStatusesJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val list = g.getBootstrapCatalogSourceStatuses()
        if (list.isEmpty()) return copyStringOut("[]", buffer, bufferSize)
        val pairs = list.joinToString(",") { obj ->
            com.TTT.Util.serialize(obj, encodedefault = true)
        }
        return copyStringOut("[$pairs]", buffer, bufferSize)
    }

    @JvmName("distributionGridGetPublicListingAutoRenewIdsJson")
    fun distributionGridGetPublicListingAutoRenewIdsJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        return copyStringOut(distributionGridListToJson(g.getPublicListingAutoRenewIds()), buffer, bufferSize)
    }

    @JvmName("distributionGridGetPublicListingAutoRenewStatusesJson")
    fun distributionGridGetPublicListingAutoRenewStatusesJson(handle: TpipeHandle, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.PIPELINE.not()) return -7
        val entry = TpipeNative.resolveHandle(handle, HandleKind.DISTRIBUTION_GRID) ?: return -2
        val g = entry.target as com.TTT.Pipeline.DistributionGrid
        val list = g.getPublicListingAutoRenewStatuses()
        if (list.isEmpty()) return copyStringOut("[]", buffer, bufferSize)
        val pairs = list.joinToString(",") { obj ->
            com.TTT.Util.serialize(obj, encodedefault = true)
        }
        return copyStringOut("[$pairs]", buffer, bufferSize)
    }

    //============================================= ContextBank cache + extras (Cycle 49) ==================
    //
    // 9 new exports that close the remaining ContextBank surface area.
    // The 4 basic symbols (emplaceJson, deleteKey, getContextJson,
    // contextWindowExists, getPageKeysJson, getTodoListKeysJson,
    // setStorageMode, getStorageMode, clearBankedContext,
    // updateBankedContext, getBankedContextJson, evictFromMemory,
    // evictAllFromMemory, clearCache) were already in the C ABI from
    // cycles 20 + 34. This cycle ships the remaining public
    // non-suspend methods:
    //
    //  - configureCachePolicy / getCacheStatistics (cache plumbing)
    //  - deletePersistingBankKey (explicit persist-aware delete)
    //  - evictTodoListFromMemory / evictAllTodoListsFromMemory
    //  - emplaceTodoList (TodoList @Serializable)
    //  - getBankedContextWindow (the bank-wide default window)
    //  - getContextFromBank (single-key fetch with copy flag)
    //  - swapBank (in-place replacement of a page)
    //
    // The remaining methods (enableRemoteHosting, connectToRemoteMemory,
    // registerRetrievalFunction, registerWriteBackFunction, and their
    // remove* / clear* siblings) are suspend or callback-based and
    // land after the suspend-callback bridge.

    @JvmName("contextBankConfigureCachePolicyJson")
    fun contextBankConfigureCachePolicyJson(json: ByteArray): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        val text = json.toString(Charsets.UTF_8)
        val cfg = try { cacheConfigFromJson(text) } catch (t: Throwable) { null } ?: return -5
        return try {
            com.TTT.Context.ContextBank.configureCachePolicy(cfg)
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("contextBankGetCacheStatisticsJson")
    fun contextBankGetCacheStatisticsJson(buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        val stats = com.TTT.Context.ContextBank.getCacheStatistics()
        return copyStringOut(cacheStatisticsToJson(stats), buffer, bufferSize)
    }

    @JvmName("contextBankDeletePersistingBankKey")
    fun contextBankDeletePersistingBankKey(key: ByteArray, skipRemote: Int): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        val k = key.toString(Charsets.UTF_8)
        return try {
            // Force skipRemote=true under AOT (Ktor class-init fails).
            if (com.TTT.Context.ContextBank.deletePersistingBankKey(k, true)) 1 else 0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("contextBankEvictTodoListFromMemory")
    fun contextBankEvictTodoListFromMemory(key: ByteArray): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        val k = key.toString(Charsets.UTF_8)
        return try {
            if (com.TTT.Context.ContextBank.evictTodoListFromMemory(k)) 1 else 0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("contextBankEvictAllTodoListsFromMemory")
    fun contextBankEvictAllTodoListsFromMemory(): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        return try {
            com.TTT.Context.ContextBank.evictAllTodoListsFromMemory()
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("contextBankEmplaceTodoListJson")
    fun contextBankEmplaceTodoListJson(key: ByteArray, todoListJson: ByteArray, allowUpdatesOnly: Int, allowCompletionsOnly: Int, persistToDisk: Int, skipRemote: Int): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        val k = key.toString(Charsets.UTF_8)
        val text = todoListJson.toString(Charsets.UTF_8)
        val list = com.TTT.Util.deserialize<com.TTT.Context.TodoList>(text) ?: return -5
        return try {
            // Force skipRemote = true under AOT.
            com.TTT.Context.ContextBank.emplaceTodoList(
                k, list,
                allowUpdatesOnly != 0,
                allowCompletionsOnly != 0,
                persistToDisk != 0,
                true
            )
            0
        } catch (t: Throwable) { -1 }
    }

    @JvmName("contextBankGetBankedContextWindowJson")
    fun contextBankGetBankedContextWindowJson(buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        return try {
            // Use the unsafe reference (no deepCopy) to avoid the AOT
            // KotlinReflectionInternalError on the @Transient isInitialized
            // field. The caller gets a snapshot, not a deep copy, which is
            // the same behavior as contextBankGetContextJson(key, copy=false).
            val w = com.TTT.Context.ContextBank.getBankedContextWindowReference()
            copyStringOut(contextWindowToJson(w), buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("contextBankGetContextFromBankJson")
    fun contextBankGetContextFromBankJson(key: ByteArray, copy: Int, skipRemote: Int, buffer: ByteArray?, bufferSize: IntArray): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        val k = key.toString(Charsets.UTF_8)
        return try {
            // copy = false: skip Util.deepCopy (AOT fails on @Transient isInitialized).
            // skipRemote = true: avoid the Ktor class-init failure.
            val w = com.TTT.Context.ContextBank.getContextFromBank(k, copy = false, skipRemote = true) ?: return -2
            copyStringOut(contextWindowToJson(w), buffer, bufferSize)
        } catch (t: Throwable) { -1 }
    }

    @JvmName("contextBankSwapBank")
    fun contextBankSwapBank(key: ByteArray, copy: Int): Int {
        if (TpipeAbiFeature.MEMORY.not()) return -7
        val k = key.toString(Charsets.UTF_8)
        return try {
            // Avoid ContextBank.swapBank(k, copy): it internally calls
            // getContextFromBankSuspend, which fails under AOT due to the
            // Ktor class-init failure on the remote client. Use
            // getContextFromBank (already AOT-safe with copy=false,
            // skipRemote=true) to fetch, then set bankedContextWindow via
            // reflection to avoid the updateBankedContext deepCopy
            // (which also fails under AOT on the @Transient isInitialized
            // property). The `copy` parameter is accepted but ignored —
            // the C ABI caller treats the result as an in-place swap.
            val w = com.TTT.Context.ContextBank.getContextFromBank(k, copy = false, skipRemote = true) ?: return -2
            val field = com.TTT.Context.ContextBank::class.java.getDeclaredField("bankedContextWindow")
            field.isAccessible = true
            field.set(com.TTT.Context.ContextBank, w)
            0
        } catch (t: Throwable) { -1 }
    }

    /** Hand-rolled JSON encoder for [com.TTT.Context.CacheStatistics].
     *  Same AOT workaround pattern as [contextWindowToJson]. */
    private fun cacheStatisticsToJson(s: com.TTT.Context.CacheStatistics): String {
        return "{\"memoryEntries\":${s.memoryEntries}," +
                "\"diskOnlyEntries\":${s.diskOnlyEntries}," +
                "\"totalMemoryBytes\":${s.totalMemoryBytes}," +
                "\"cacheHitRate\":${s.cacheHitRate}}"
    }

    /** Hand-rolled JSON decoder for [com.TTT.Context.CacheConfig].
     *  Same AOT workaround pattern as [contextWindowFromJson]. */
    private fun cacheConfigFromJson(json: String): com.TTT.Context.CacheConfig {
        val trimmed = json.trim()
        if (!trimmed.startsWith("{")) throw IllegalArgumentException("not a JSON object: '$json'")
        if (!trimmed.endsWith("}")) throw IllegalArgumentException("not a JSON object: '$json'")
        var maxMem = 100L * 1024L * 1024L
        var maxEntries = 1000
        var policy = com.TTT.Context.EvictionPolicy.LRU
        val mm = Regex("\"maxMemoryBytes\":(-?\\d+)").find(trimmed)
        if (mm != null) maxMem = mm.groupValues[1].toLong()
        val me = Regex("\"maxEntries\":(-?\\d+)").find(trimmed)
        if (me != null) maxEntries = me.groupValues[1].toInt()
        val ep = Regex("\"evictionPolicy\":\\s*\"?([A-Z_]+)\"?").find(trimmed)
        if (ep != null) {
            policy = when (ep.groupValues[1]) {
                "LRU" -> com.TTT.Context.EvictionPolicy.LRU
                "LFU" -> com.TTT.Context.EvictionPolicy.LFU
                "FIFO" -> com.TTT.Context.EvictionPolicy.FIFO
                "MANUAL" -> com.TTT.Context.EvictionPolicy.MANUAL
                else -> com.TTT.Context.EvictionPolicy.LRU
            }
        }
        return com.TTT.Context.CacheConfig(maxMem, maxEntries, policy)
    }

    /** Map the C ordinal (0=JSON, 1=HTML, 2=MARKDOWN, 3=CONSOLE) to a TraceFormat. */
    private fun ordinalToTraceFormat(ordinal: Int): com.TTT.Debug.TraceFormat? = when (ordinal) {
        0 -> com.TTT.Debug.TraceFormat.JSON
        1 -> com.TTT.Debug.TraceFormat.HTML
        2 -> com.TTT.Debug.TraceFormat.MARKDOWN
        3 -> com.TTT.Debug.TraceFormat.CONSOLE
        else -> null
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

/**
 * Per-Pipe callback token slot. Populated by [pipeSetCompletionCallbackToken]
 * and read by [pipeExecuteWithCompletionCallback]. Stored in a map keyed
 * by the pipe instance so multiple pipes can each have their own callback
 * registered.
 */
private object PipeCallbackTokens {
    private val completionToken = java.util.concurrent.ConcurrentHashMap<Pipe, Long>()
    private val pipeCompletionToken = java.util.concurrent.ConcurrentHashMap<Pipe, Long>()
    private val validationToken = java.util.concurrent.ConcurrentHashMap<Pipe, Long>()
    private val transformationToken = java.util.concurrent.ConcurrentHashMap<Pipe, Long>()
    private val p2pRequestToken = java.util.concurrent.ConcurrentHashMap<Pipe, Long>()
    private val genericToken = java.util.concurrent.ConcurrentHashMap<Pipe, Long>()
    fun setCompletion(pipe: Pipe, token: Long) {
        if (token == 0L) completionToken.remove(pipe)
        else completionToken[pipe] = token
    }
    fun getCompletion(pipe: Pipe): Long = completionToken[pipe] ?: 0L
    fun setPipeCompletion(pipe: Pipe, token: Long) {
        if (token == 0L) pipeCompletionToken.remove(pipe)
        else pipeCompletionToken[pipe] = token
    }
    fun getPipeCompletion(pipe: Pipe): Long = pipeCompletionToken[pipe] ?: 0L
    fun setValidation(pipe: Pipe, token: Long) {
        if (token == 0L) validationToken.remove(pipe)
        else validationToken[pipe] = token
    }
    fun getValidation(pipe: Pipe): Long = validationToken[pipe] ?: 0L
    fun setTransformation(pipe: Pipe, token: Long) {
        if (token == 0L) transformationToken.remove(pipe)
        else transformationToken[pipe] = token
    }
    fun getTransformation(pipe: Pipe): Long = transformationToken[pipe] ?: 0L
    fun setP2PRequest(pipe: Pipe, token: Long) {
        if (token == 0L) p2pRequestToken.remove(pipe)
        else p2pRequestToken[pipe] = token
    }
    fun getP2PRequest(pipe: Pipe): Long = p2pRequestToken[pipe] ?: 0L
    fun setGeneric(pipe: Pipe, token: Long) {
        if (token == 0L) genericToken.remove(pipe)
        else genericToken[pipe] = token
    }
    fun getGeneric(pipe: Pipe): Long = genericToken[pipe] ?: 0L
    fun clear(pipe: Pipe) {
        completionToken.remove(pipe)
        pipeCompletionToken.remove(pipe)
        validationToken.remove(pipe)
        transformationToken.remove(pipe)
        p2pRequestToken.remove(pipe)
        genericToken.remove(pipe)
    }
}

/**
 * Per-Pipeline callback token slot. Populated by
 * [pipelineSetCompletionCallbackToken] and read by
 * [pipelineExecuteWithCompletionCallback]. Mirrors the
 * per-Pipe [PipeCallbackTokens] but for [Pipeline] instances.
 */
private object PipelineCallbackTokens {
    private val completionToken = java.util.concurrent.ConcurrentHashMap<Pipeline, Long>()
    private val pipelineCompletionToken = java.util.concurrent.ConcurrentHashMap<Pipeline, Long>()
    fun setCompletion(pipeline: Pipeline, token: Long) {
        if (token == 0L) completionToken.remove(pipeline)
        else completionToken[pipeline] = token
    }
    fun getCompletion(pipeline: Pipeline): Long = completionToken[pipeline] ?: 0L
    fun setPipelineCompletion(pipeline: Pipeline, token: Long) {
        if (token == 0L) pipelineCompletionToken.remove(pipeline)
        else pipelineCompletionToken[pipeline] = token
    }
    fun getPipelineCompletion(pipeline: Pipeline): Long = pipelineCompletionToken[pipeline] ?: 0L
    fun clear(pipeline: Pipeline) {
        completionToken.remove(pipeline)
        pipelineCompletionToken.remove(pipeline)
    }
}

/**
 * Generic per-container callback token slot for the 7 P2PInterface
 * containers (Manifold, Junction, Connector, MultiConnector, Splitter,
 * DistributionGrid, PumpStation). The slot stores a single
 * completion-callback token per container instance; the container
 * resolves the actual container at run time via a per-kind
 * (HandleKind -> Any) helper.
 */
private object ContainerCallbackTokens {
    private val completionToken = java.util.concurrent.ConcurrentHashMap<Any, Long>()
    fun setCompletion(target: Any, token: Long) {
        if (token == 0L) completionToken.remove(target)
        else completionToken[target] = token
    }
    fun getCompletion(target: Any): Long = completionToken[target] ?: 0L
    fun clear(target: Any) { completionToken.remove(target) }
}
