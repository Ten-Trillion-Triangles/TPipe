package com.TTT.Native

import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout
import java.util.concurrent.ConcurrentHashMap

/**
 * Fires a previously-registered C callback by token.
 *
 * Each callback kind has its own [FunctionDescriptor] (matching the C signature
 * declared in [CallbackRegistry.CallbackKind]). The first call for a given
 * function pointer materializes a [java.lang.invoke.MethodHandle] via
 * [Linker.downcallHandle] and caches it; subsequent calls reuse the cached
 * handle. This avoids the per-fire cost of recomputing the downcall stub
 * and matches the documented GraalVM Native Image best practice for FFM
 * downcalls (cache the [java.lang.invoke.MethodHandle] for the lifetime of
 * the native-image).
 *
 * Memory management: every fire allocates a short-lived [Arena] for the
 * out-args (e.g. a `const char*` chunk for STREAMING_TEXT), copies the bytes
 * in, invokes the downcall, and closes the arena. The C side must copy the
 * bytes out before returning — the segment's lifetime ends at the close.
 *
 * @see Abi/specs/graalvm-abi-callback-bridge.md
 */
object NativeCallbackDispatcher {
    private val linker: Linker = Linker.nativeLinker()

    // -- Function descriptors (one per callback kind) ----------------------------

    /**
     * `void fn(uint64_t token, const char* chunk, size_t len)` — used for
     * [CallbackRegistry.CallbackKind.STREAMING_TEXT] and STREAMING_REASONING.
     */
    @JvmField
    val STREAMING_TEXT_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.ofVoid(
        ValueLayout.JAVA_LONG,
        ValueLayout.ADDRESS,
        ValueLayout.JAVA_LONG
    )

    /**
     * `void fn(uint64_t token, tpipe_handle_t pipe, tpipe_handle_t content)`
     * — used for PIPE_COMPLETION and PIPELINE_COMPLETION.
     */
    @JvmField
    val COMPLETION_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.ofVoid(
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG
    )

    /**
     * `tpipe_handle_t fn(uint64_t token, tpipe_handle_t request)` — used
     * for P2P_REQUEST. Returns a content handle; the C side is expected to
     * produce or look up the response and return the handle.
     */
    @JvmField
    val P2P_REQUEST_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_LONG, // tpipe_handle_t return
        ValueLayout.JAVA_LONG, // token
        ValueLayout.JAVA_LONG  // request handle
    )

    /**
     * `int32_t fn(uint64_t token, tpipe_handle_t content)` — used for
     * VALIDATION. Returns 1 = valid, 0 = invalid.
     */
    @JvmField
    val VALIDATION_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_INT,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG
    )

    /**
     * `tpipe_handle_t fn(uint64_t token, tpipe_handle_t content)` — used
     * for TRANSFORMATION. Returns the transformed-content handle.
     */
    @JvmField
    val TRANSFORMATION_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG
    )

    /**
     * `void fn(uint64_t token, void* data, size_t len)` — used for
     * GENERIC. The host is responsible for interpreting `data`.
     */
    @JvmField
    val GENERIC_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.ofVoid(
        ValueLayout.JAVA_LONG,
        ValueLayout.ADDRESS,
        ValueLayout.JAVA_LONG
    )

    // -- Downcall handles (initialized at object init time) -----------------------
    //
    // The handle is `MethodHandle(MemorySegment, ...args)` — the first arg is
    // the function pointer as a MemorySegment. The handle is materialized
    // when the NativeCallbackDispatcher object initializes, which in
    // native-image happens at image build time. This is the supported
    // pattern for runtime FFM downcalls in GraalVM Native Image.
    //
    // The handle is then cached for the lifetime of the image and reused
    // at runtime with different function pointers.

    private val STREAMING_TEXT_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(STREAMING_TEXT_DESCRIPTOR)
    private val COMPLETION_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(COMPLETION_DESCRIPTOR)
    private val P2P_REQUEST_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(P2P_REQUEST_DESCRIPTOR)
    private val VALIDATION_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(VALIDATION_DESCRIPTOR)
    private val TRANSFORMATION_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(TRANSFORMATION_DESCRIPTOR)
    private val GENERIC_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(GENERIC_DESCRIPTOR)

    // -- Cycle 146: New function descriptors for function-typed field bindings -----

    /**
     * `int32_t fn(uint64_t token, const char* arg, size_t arg_len)` — for
     * [CallbackRegistry.CallbackKind.BOOL_STRING_CALLBACK]. The C function
     * receives a UTF-8 string argument (e.g. an authBody) and returns
     * non-zero (true) or zero (false).
     */
    @JvmField
    val BOOL_STRING_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_INT,    // return int32_t
        ValueLayout.JAVA_LONG,   // token
        ValueLayout.ADDRESS,     // const char* arg
        ValueLayout.JAVA_LONG    // size_t arg_len
    )

    /**
     * `void fn(uint64_t token, const char* arg, size_t arg_len)` — for
     * [CallbackRegistry.CallbackKind.VOID_STRING_CALLBACK]. The C function
     * receives a UTF-8 string argument (e.g. a serialized exception class
     * name + message) and returns void.
     */
    @JvmField
    val VOID_STRING_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.ofVoid(
        ValueLayout.JAVA_LONG,   // token
        ValueLayout.ADDRESS,     // const char* arg
        ValueLayout.JAVA_LONG    // size_t arg_len
    )

    /**
     * `tpipe_handle_t fn(uint64_t token)` — for
     * [CallbackRegistry.CallbackKind.HANDLE_NOARGS_CALLBACK]. The C function
     * takes no arguments and returns a tpipe_handle_t (e.g. a freshly
     * created P2PInterface handle).
     */
    @JvmField
    val HANDLE_NOARGS_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_LONG,   // return tpipe_handle_t
        ValueLayout.JAVA_LONG    // token
    )

    /**
     * `const char* fn(uint64_t token, const char* arg, size_t arg_len)` — for
     * [CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK]. The C function
     * receives a UTF-8 string argument and returns a malloc'd UTF-8 C string.
     * The Kotlin side copies the result to a String and calls `free()` on it.
     * Returns null on kind-mismatch / exception / token-not-found.
     */
    @JvmField
    val STRING_STRING_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.ADDRESS,     // return const char* (heap-allocated)
        ValueLayout.JAVA_LONG,   // token
        ValueLayout.ADDRESS,     // const char* arg
        ValueLayout.JAVA_LONG    // size_t arg_len
    )

    private val BOOL_STRING_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(BOOL_STRING_DESCRIPTOR)
    private val VOID_STRING_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(VOID_STRING_DESCRIPTOR)
    private val HANDLE_NOARGS_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(HANDLE_NOARGS_DESCRIPTOR)
    private val STRING_STRING_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(STRING_STRING_DESCRIPTOR)

    // -- Cycle 150: MultimodalContent lambda callbacks ----------------------------

    /**
     * `void fn(uint64_t token, long mmc_handle)` — for
     * [CallbackRegistry.CallbackKind.VOID_MMC_CALLBACK]. The C function
     * receives a handle to the MultimodalContent and returns void. The
     * handle is valid only for the duration of the call; the Kotlin side
     * allocates it just before invoking the downcall and releases it
     * after.
     */
    @JvmField
    val VOID_MMC_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.ofVoid(
        ValueLayout.JAVA_LONG,  // token
        ValueLayout.JAVA_LONG   // mmc_handle
    )

    /**
     * `int32_t fn(uint64_t token, long mmc_handle)` — for
     * [CallbackRegistry.CallbackKind.BOOL_MMC_CALLBACK]. The C function
     * receives a handle to the MultimodalContent and returns 0 (false)
     * or non-zero (true).
     */
    @JvmField
    val BOOL_MMC_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_INT,   // return int32_t
        ValueLayout.JAVA_LONG,  // token
        ValueLayout.JAVA_LONG   // mmc_handle
    )

    /**
     * `long fn(uint64_t token, long mmc_handle)` — for
     * [CallbackRegistry.CallbackKind.MMC_MMC_CALLBACK]. The C function
     * receives the input MMC handle and returns a new MMC handle
     * (typically a freshly-created [com.TTT.Pipe.MultimodalContent]). The
     * Kotlin side wraps the returned pointer in a new HandleRegistry
     * entry. Returns 0 if the C side signals "no result".
     */
    @JvmField
    val MMC_MMC_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_LONG,  // return tpipe_handle_t (the new MMC handle)
        ValueLayout.JAVA_LONG,  // token
        ValueLayout.JAVA_LONG   // mmc_handle
    )

    private val VOID_MMC_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(VOID_MMC_DESCRIPTOR)
    private val BOOL_MMC_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(BOOL_MMC_DESCRIPTOR)
    private val MMC_MMC_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(MMC_MMC_DESCRIPTOR)

    // -- Cycle 151: Multi-arg lambdas -------------------------------------------

    /**
     * `long fn(uint64_t token, long original_mmc, long processed_mmc)` — for
     * [CallbackRegistry.CallbackKind.MMC_MMC_MMC_CALLBACK]. The C function
     * receives two MMC handles and returns a new MMC handle (or 0 for
     * "pass-through"). For [com.TTT.Pipe.Pipe.onFailure] which gets the
     * original and processed MMCs and returns a fallback MMC.
     */
    @JvmField
    val MMC_MMC_MMC_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG
    )

    /**
     * `void fn(uint64_t token, long mmc_handle, const char* text, size_t text_len)`
     * — for [CallbackRegistry.CallbackKind.MMC_STRING_VOID_CALLBACK]. For
     * [com.TTT.Pipe.Pipe.reasoningCaptureFunction] which gets the MMC and
     * a UTF-8 reasoning text.
     */
    @JvmField
    val MMC_STRING_VOID_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.ofVoid(
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG,
        ValueLayout.ADDRESS,
        ValueLayout.JAVA_LONG
    )

    /**
     * `void fn(uint64_t token, int32_t was_truncated, int32_t remaining_free_space)`
     * — for [CallbackRegistry.CallbackKind.BOOL_INT_VOID_CALLBACK]. For
     * [com.TTT.Pipe.Pipe.onContextTruncated] which gets a Boolean and an Int.
     */
    @JvmField
    val BOOL_INT_VOID_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.ofVoid(
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_INT,
        ValueLayout.JAVA_INT
    )

    /**
     * `long fn(uint64_t token, long handle_in, long mmc_handle)` — for
     * [CallbackRegistry.CallbackKind.HANDLE_MMC_HANDLE_CALLBACK]. For
     * [com.TTT.Pipe.Pipe.preValidationFunction] (ContextWindow -> ContextWindow)
     * and [com.TTT.Pipe.Pipe.preValidationMiniBankFunction] (MiniBank -> MiniBank).
     * The C function receives the input handle and an MMC handle, returns
     * a new handle (or the same one).
     */
    @JvmField
    val HANDLE_MMC_HANDLE_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG
    )

    /**
     * `int32_t fn(uint64_t token, long handle_in, long mmc_handle)` — for
     * [CallbackRegistry.CallbackKind.HANDLE_MMC_BOOL_CALLBACK]. For
     * [com.TTT.Pipe.Pipe.pipeRetryFunction] (Pipe -> Boolean).
     */
    @JvmField
    val HANDLE_MMC_BOOL_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_INT,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG
    )

    private val MMC_MMC_MMC_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(MMC_MMC_MMC_DESCRIPTOR)
    private val MMC_STRING_VOID_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(MMC_STRING_VOID_DESCRIPTOR)
    private val BOOL_INT_VOID_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(BOOL_INT_VOID_DESCRIPTOR)
    private val HANDLE_MMC_HANDLE_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(HANDLE_MMC_HANDLE_DESCRIPTOR)
    private val HANDLE_MMC_BOOL_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(HANDLE_MMC_BOOL_DESCRIPTOR)

    // -- Cycle 152: Pipeline lambda callbacks ------------------------------------

    /**
     * `void fn(uint64_t token, long handle, long mmc_handle)` — for
     * [CallbackRegistry.CallbackKind.HANDLE_MMC_VOID_CALLBACK]. The C
     * function receives a handle (any kind: Pipe, Pipeline, etc.) and
     * an MMC handle, returns void. For pause/resume/pipe-completion/
     * pipeline-completion callbacks on Pipeline.
     */
    @JvmField
    val HANDLE_MMC_VOID_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.ofVoid(
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG
    )

    /**
     * `void fn(uint64_t token, long h1, long h2, long mmc_handle)` — for
     * [CallbackRegistry.CallbackKind.HANDLE_HANDLE_MMC_VOID_CALLBACK].
     * The C function receives two handles and an MMC, returns void.
     * For [com.TTT.Pipeline.Pipeline.preValidationFunction] which takes
     * a ContextWindow + MiniBank + MMC.
     */
    @JvmField
    val HANDLE_HANDLE_MMC_VOID_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.ofVoid(
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG
    )

    private val HANDLE_MMC_VOID_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(HANDLE_MMC_VOID_DESCRIPTOR)
    private val HANDLE_HANDLE_MMC_VOID_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(HANDLE_HANDLE_MMC_VOID_DESCRIPTOR)

    // -- Cycle 161: Splitter lambda callbacks ---------------------------------

    /**
     * `void fn(uint64_t token, long handle)` — for
     * [CallbackRegistry.CallbackKind.HANDLE_VOID_CALLBACK]. The C function
     * receives a single handle, returns void. For
     * [com.TTT.Pipeline.Splitter.onSplitterFinish] which takes a Splitter
     * and returns Unit.
     */
    @JvmField
    val HANDLE_VOID_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.ofVoid(
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG
    )

    private val HANDLE_VOID_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(HANDLE_VOID_DESCRIPTOR)

    // -- Cycle 168: PumpStation.revealWhen lambda callback --------------------

    /**
     * `int32_t fn(uint64_t token, int32_t task_state_ordinal,
     * const char* context_json, size_t context_len)` — for
     * [CallbackRegistry.CallbackKind.INT_STRING_BOOL_CALLBACK]. The C
     * function receives a task state ordinal and a JSON-encoded
     * context map, returns 0 (false) or non-zero (true). For
     * [com.TTT.Pipeline.PumpStation.revealWhen] which takes a
     * PumpStationTaskState and a MutableMap<String, Any> and returns
     * a Boolean.
     */
    @JvmField
    val INT_STRING_BOOL_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_INT,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_INT,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG
    )

    private val INT_STRING_BOOL_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(INT_STRING_BOOL_DESCRIPTOR)

    // -- Cycle 154: Manifold lambda callbacks ----------------------------------

    /**
     * `int32_t fn(uint64_t token, long mmc_handle, long manifold_handle)` —
     * for [CallbackRegistry.CallbackKind.MMC_HANDLE_BOOL_CALLBACK]. The C
     * function receives an MMC handle and a Manifold handle (or 0 for
     * null), returns 0 (false) or non-zero (true). For
     * [com.TTT.Pipeline.Manifold.manifoldInitFunctionRef].
     */
    @JvmField
    val MMC_HANDLE_BOOL_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_INT,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG
    )

    /**
     * `int32_t fn(uint64_t token, long mmc, long agent, long manifold)` —
     * for [CallbackRegistry.CallbackKind.MMC_HANDLE_HANDLE_BOOL_CALLBACK].
     * For [com.TTT.Pipeline.Manifold.workerValidatorFunction] and
     * [com.TTT.Pipeline.Manifold.failureFunction].
     */
    @JvmField
    val MMC_HANDLE_HANDLE_BOOL_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_INT,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG
    )

    private val MMC_HANDLE_BOOL_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(MMC_HANDLE_BOOL_DESCRIPTOR)
    private val MMC_HANDLE_HANDLE_BOOL_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(MMC_HANDLE_HANDLE_BOOL_DESCRIPTOR)

    // -- libc free (used to free malloc'd C strings returned by STRING_STRING) --

    /**
     * `void free(void* ptr)` — libc's free() function. Used by
     * [fireStringString] to release the malloc'd C string returned by the
     * C callback. Exposed with @JvmField so the AOT
     * [com.TTT.Native.TpipeAbiForeignRegistrationFeature] can register it
     * with [RuntimeForeignAccess.registerForDowncall].
     */
    @JvmField
    val LIBC_FREE_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.ofVoid(
        ValueLayout.ADDRESS
    )

    private val LIBC_FREE_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(linker.defaultLookup().find("free").orElseThrow(), LIBC_FREE_DESCRIPTOR)

    /**
     * Wrap a function pointer (raw 64-bit address) into a MemorySegment and
     * invoke the downcall with the given args (after the MemorySegment).
     */
    private fun invokeDowncall(handle: java.lang.invoke.MethodHandle, functionPtr: Long, args: Array<Any?>): Any? {
        val seg = MemorySegment.ofAddress(functionPtr)
        return handle.invokeWithArguments(seg, *args)
    }

    // -- Fire helpers (one per callback kind) ------------------------------------

    /**
     * Fire a STREAMING_TEXT callback. The chunk is encoded as UTF-8 and
     * copied into a short-lived arena that lives for the duration of the
     * downcall. The C side must copy the bytes out before returning.
     *
     * @return true if the callback was fired, false if the token was not
     * found or the kind did not match.
     */
    fun fireStreamingText(token: Long, chunk: String): Boolean {
        val entry = CallbackRegistry.lookup(token) ?: return false
        if (entry.kind != CallbackRegistry.CallbackKind.STREAMING_TEXT &&
            entry.kind != CallbackRegistry.CallbackKind.STREAMING_REASONING) {
            return false
        }
        return try {
            val bytes = chunk.toByteArray(Charsets.UTF_8)
            Arena.ofConfined().use { arena ->
                val seg = arena.allocate(bytes.size.toLong(), 1)
                for ((i, b) in bytes.withIndex()) seg.set(ValueLayout.JAVA_BYTE, i.toLong(), b)
                invokeDowncall(STREAMING_TEXT_DOWNCALL, entry.function, arrayOf(token, seg, bytes.size.toLong()))
            }
            true
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * Fire a PIPE_COMPLETION or PIPELINE_COMPLETION callback.
     */
    fun fireCompletion(token: Long, sourceHandle: Long, contentHandle: Long): Boolean {
        val entry = CallbackRegistry.lookup(token) ?: return false
        if (entry.kind != CallbackRegistry.CallbackKind.PIPE_COMPLETION &&
            entry.kind != CallbackRegistry.CallbackKind.PIPELINE_COMPLETION) {
            return false
        }
        return try {
            invokeDowncall(COMPLETION_DOWNCALL, entry.function, arrayOf(token, sourceHandle, contentHandle))
            true
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * Fire a GENERIC callback. `data` is a byte array; the C side
     * interprets it.
     */
    fun fireGeneric(token: Long, data: ByteArray): Boolean {
        val entry = CallbackRegistry.lookup(token) ?: return false
        if (entry.kind != CallbackRegistry.CallbackKind.GENERIC) return false
        return try {
            Arena.ofConfined().use { arena ->
                val seg = arena.allocate(data.size.toLong(), 1)
                for ((i, b) in data.withIndex()) seg.set(ValueLayout.JAVA_BYTE, i.toLong(), b)
                invokeDowncall(GENERIC_DOWNCALL, entry.function, arrayOf(token, seg, data.size.toLong()))
            }
            true
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * Fire a P2P_REQUEST callback. Returns the content handle the C side
     * produced, or 0 (null handle) if the token was not found / kind
     * mismatched / the C side returned 0.
     */
    fun fireP2pRequest(token: Long, requestHandle: Long): Long {
        val entry = CallbackRegistry.lookup(token) ?: return 0L
        if (entry.kind != CallbackRegistry.CallbackKind.P2P_REQUEST) return 0L
        return try {
            invokeDowncall(P2P_REQUEST_DOWNCALL, entry.function, arrayOf(token, requestHandle)) as Long
        } catch (t: Throwable) {
            0L
        }
    }

    /**
     * Fire a VALIDATION callback. Returns true (1) / false (0), or -1 on
     * kind-mismatch / exception.
     */
    fun fireValidation(token: Long, contentHandle: Long): Int {
        val entry = CallbackRegistry.lookup(token) ?: return -1
        if (entry.kind != CallbackRegistry.CallbackKind.VALIDATION) return -1
        return try {
            (invokeDowncall(VALIDATION_DOWNCALL, entry.function, arrayOf(token, contentHandle)) as Int).let { if (it != 0) 1 else 0 }
        } catch (t: Throwable) {
            -1
        }
    }

    /**
     * Fire a TRANSFORMATION callback. Returns the transformed-content
     * handle, or 0 on kind-mismatch / exception.
     */
    fun fireTransformation(token: Long, contentHandle: Long): Long {
        val entry = CallbackRegistry.lookup(token) ?: return 0L
        if (entry.kind != CallbackRegistry.CallbackKind.TRANSFORMATION) return 0L
        return try {
            invokeDowncall(TRANSFORMATION_DOWNCALL, entry.function, arrayOf(token, contentHandle)) as Long
        } catch (t: Throwable) {
            0L
        }
    }

    /**
     * Cycle 146: Fire a BOOL_STRING_CALLBACK. The C function takes a UTF-8
     * string argument and returns an int32_t (0 = false, non-zero = true).
     * Returns null on kind-mismatch / exception / token-not-found.
     */
    fun fireBoolString(token: Long, arg: String): Boolean? {
        val entry = CallbackRegistry.lookup(token) ?: return null
        if (entry.kind != CallbackRegistry.CallbackKind.BOOL_STRING_CALLBACK) return null
        return try {
            val bytes = arg.toByteArray(Charsets.UTF_8)
            val result = Arena.ofConfined().use { arena ->
                val seg = arena.allocate(bytes.size.toLong(), 1)
                for ((i, b) in bytes.withIndex()) seg.set(ValueLayout.JAVA_BYTE, i.toLong(), b)
                invokeDowncall(BOOL_STRING_DOWNCALL, entry.function, arrayOf(token, seg, bytes.size.toLong())) as Int
            }
            result != 0
        } catch (t: Throwable) {
            null
        }
    }

    /**
     * Cycle 146: Fire a VOID_STRING_CALLBACK. The C function takes a UTF-8
     * string argument and returns void.
     * Returns true on success, false on kind-mismatch / exception.
     */
    fun fireVoidString(token: Long, arg: String): Boolean {
        val entry = CallbackRegistry.lookup(token) ?: return false
        if (entry.kind != CallbackRegistry.CallbackKind.VOID_STRING_CALLBACK) return false
        return try {
            val bytes = arg.toByteArray(Charsets.UTF_8)
            Arena.ofConfined().use { arena ->
                val seg = arena.allocate(bytes.size.toLong(), 1)
                for ((i, b) in bytes.withIndex()) seg.set(ValueLayout.JAVA_BYTE, i.toLong(), b)
                invokeDowncall(VOID_STRING_DOWNCALL, entry.function, arrayOf(token, seg, bytes.size.toLong()))
            }
            true
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * Cycle 146: Fire a HANDLE_NOARGS_CALLBACK. The C function takes no
     * arguments and returns a tpipe_handle_t.
     * Returns the C-side handle, or 0 on kind-mismatch / exception.
     * The handle is owned by the C side; the C side is responsible for
     * releasing it via TPipe_ReleaseXxx when done.
     */
    fun fireHandleNoArgs(token: Long): Long {
        val entry = CallbackRegistry.lookup(token) ?: return 0L
        if (entry.kind != CallbackRegistry.CallbackKind.HANDLE_NOARGS_CALLBACK) return 0L
        return try {
            invokeDowncall(HANDLE_NOARGS_DOWNCALL, entry.function, arrayOf(token)) as Long
        } catch (t: Throwable) {
            0L
        }
    }

    /**
     * Cycle 147: Fire a STRING_STRING_CALLBACK. The C function takes a
     * UTF-8 string argument and returns a malloc'd UTF-8 C string.
     * The Kotlin side copies the result to a String and calls libc's
     * `free()` on the original.
     * Returns null on kind-mismatch / exception / token-not-found.
     */
    fun fireStringString(token: Long, arg: String): String? {
        val entry = CallbackRegistry.lookup(token) ?: return null
        if (entry.kind != CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK) return null
        return try {
            val bytes = arg.toByteArray(Charsets.UTF_8)
            val resultPtr = Arena.ofConfined().use { arena ->
                val seg = arena.allocate(bytes.size.toLong(), 1)
                for ((i, b) in bytes.withIndex()) seg.set(ValueLayout.JAVA_BYTE, i.toLong(), b)
                invokeDowncall(STRING_STRING_DOWNCALL, entry.function, arrayOf(token, seg, bytes.size.toLong())) as Long
            }
            if (resultPtr == 0L) {
                null
            } else {
                try {
                    // Read the null-terminated UTF-8 C string. MemorySegment.getString(0)
                    // is the JDK 22+ API for reading a NUL-terminated string with
                    // UTF-8 charset; the reinterpret(MAX_VALUE) gives the segment
                    // a "as large as needed" size so the read can find the terminator.
                    val resultSeg = MemorySegment.ofAddress(resultPtr).reinterpret(Long.MAX_VALUE)
                    val resultStr = resultSeg.getString(0)
                    resultStr
                } finally {
                    // Free the malloc'd C string via the registered libc free
                    // downcall. We can't use sun.misc.Unsafe.freeMemory() in
                    // GraalVM Native Image without a special substitution, and
                    // mixing allocators (malloc vs Unsafe) is unsafe, so we use
                    // the matching libc free.
                    try {
                        LIBC_FREE_DOWNCALL.invokeWithArguments(MemorySegment.ofAddress(resultPtr))
                    } catch (_: Throwable) {
                        // best-effort free
                    }
                }
            }
        } catch (t: Throwable) {
            null
        }
    }

    /**
     * Cycle 150: Fire a VOID_MMC_CALLBACK. The C function takes a
     * MultimodalContent handle and returns void. The Kotlin side
     * allocates a handle for the input MMC, invokes the downcall, then
     * releases the handle.
     * Returns true on success, false on kind-mismatch / exception /
     * token-not-found.
     */
    fun fireVoidMmc(token: Long, mmc: com.TTT.Pipe.MultimodalContent?): Boolean {
        val entry = CallbackRegistry.lookup(token) ?: return false
        if (entry.kind != CallbackRegistry.CallbackKind.VOID_MMC_CALLBACK) return false
        return try {
            if (mmc == null) {
                invokeDowncall(VOID_MMC_DOWNCALL, entry.function, arrayOf(token, 0L))
            } else {
                val mmcHandle = HandleRegistry.allocate(HandleKind.CONTENT, mmc).raw
                try {
                    invokeDowncall(VOID_MMC_DOWNCALL, entry.function, arrayOf(token, mmcHandle))
                } finally {
                    HandleRegistry.releaseByRaw(mmcHandle)
                }
            }
            true
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * Cycle 150: Fire a BOOL_MMC_CALLBACK. The C function takes a
     * MultimodalContent handle and returns 0 (false) or non-zero (true).
     * Returns null on kind-mismatch / exception / token-not-found.
     */
    fun fireBoolMmc(token: Long, mmc: com.TTT.Pipe.MultimodalContent?): Boolean? {
        val entry = CallbackRegistry.lookup(token) ?: return null
        if (entry.kind != CallbackRegistry.CallbackKind.BOOL_MMC_CALLBACK) return null
        return try {
            val mmcHandle: Long
            if (mmc == null) {
                mmcHandle = 0L
                val result = invokeDowncall(BOOL_MMC_DOWNCALL, entry.function, arrayOf(token, mmcHandle)) as Int
                return result != 0
            } else {
                mmcHandle = HandleRegistry.allocate(HandleKind.CONTENT, mmc).raw
            }
            try {
                val result = invokeDowncall(BOOL_MMC_DOWNCALL, entry.function, arrayOf(token, mmcHandle)) as Int
                result != 0
            } finally {
                HandleRegistry.releaseByRaw(mmcHandle)
            }
        } catch (t: Throwable) {
            null
        }
    }

    /**
     * Cycle 150: Fire a MMC_MMC_CALLBACK. The C function takes an input
     * MMC handle and returns a new MMC handle. The Kotlin side allocates
     * a handle for the input MMC, invokes the downcall, releases the
     * input, and returns the new handle. The C side is responsible for
     * creating a fresh MultimodalContent and exposing it through some
     * getter so the Kotlin side can wrap it.
     *
     * For simplicity, this implementation currently just returns 0 —
     * wrapping a raw C pointer in a Kotlin MultimodalContent requires
     * extra plumbing (the MMC constructor expects a text/binary payload,
     * not a raw pointer). Future cycles can add a callback-result
     * registry if C-side MMC construction becomes a requirement.
     */
    fun fireMmcMmc(token: Long, mmc: com.TTT.Pipe.MultimodalContent?): Long {
        val entry = CallbackRegistry.lookup(token) ?: return 0L
        if (entry.kind != CallbackRegistry.CallbackKind.MMC_MMC_CALLBACK) return 0L
        return try {
            val mmcHandle: Long
            if (mmc == null) {
                mmcHandle = 0L
                val newPtr = invokeDowncall(MMC_MMC_DOWNCALL, entry.function, arrayOf(token, mmcHandle)) as Long
                return if (newPtr == 0L) 0L else 0L  // see doc above — result registry TODO
            } else {
                mmcHandle = HandleRegistry.allocate(HandleKind.CONTENT, mmc).raw
            }
            try {
                val newPtr = invokeDowncall(MMC_MMC_DOWNCALL, entry.function, arrayOf(token, mmcHandle)) as Long
                if (newPtr == 0L) 0L else 0L  // see doc above — result registry TODO
            } finally {
                HandleRegistry.releaseByRaw(mmcHandle)
            }
        } catch (t: Throwable) {
            0L
        }
    }

    /**
     * Cycle 151: Fire a MMC_MMC_MMC_CALLBACK for [com.TTT.Pipe.Pipe.onFailure].
     * The C function takes two MMC handles (original + processed) and
     * returns a new MMC handle (or 0 for pass-through). Returns 0L on
     * kind-mismatch / exception / token-not-found.
     */
    fun fireMmcMmcMmc(token: Long, original: com.TTT.Pipe.MultimodalContent?, processed: com.TTT.Pipe.MultimodalContent?): Long {
        val entry = CallbackRegistry.lookup(token) ?: return 0L
        if (entry.kind != CallbackRegistry.CallbackKind.MMC_MMC_MMC_CALLBACK) return 0L
        return try {
            val origHandle = original?.let { HandleRegistry.allocate(HandleKind.CONTENT, it).raw } ?: 0L
            val procHandle = processed?.let { HandleRegistry.allocate(HandleKind.CONTENT, it).raw } ?: 0L
            try {
                val newPtr = invokeDowncall(MMC_MMC_MMC_DOWNCALL, entry.function, arrayOf(token, origHandle, procHandle)) as Long
                if (newPtr == 0L) 0L else 0L  // see fireMmcMmc — result registry TODO
            } finally {
                if (origHandle != 0L) HandleRegistry.releaseByRaw(origHandle)
                if (procHandle != 0L) HandleRegistry.releaseByRaw(procHandle)
            }
        } catch (t: Throwable) {
            0L
        }
    }

    /**
     * Cycle 151: Fire a MMC_STRING_VOID_CALLBACK for
     * [com.TTT.Pipe.Pipe.reasoningCaptureFunction]. Returns true on success.
     */
    fun fireMmcStringVoid(token: Long, mmc: com.TTT.Pipe.MultimodalContent?, text: String?): Boolean {
        val entry = CallbackRegistry.lookup(token) ?: return false
        if (entry.kind != CallbackRegistry.CallbackKind.MMC_STRING_VOID_CALLBACK) return false
        return try {
            val mmcHandle = mmc?.let { HandleRegistry.allocate(HandleKind.CONTENT, it).raw } ?: 0L
            try {
                if (text == null) {
                    invokeDowncall(MMC_STRING_VOID_DOWNCALL, entry.function, arrayOf(token, mmcHandle, 0L, 0L))
                } else {
                    val bytes = text.toByteArray(Charsets.UTF_8)
                    Arena.ofConfined().use { arena ->
                        val seg = arena.allocate(bytes.size.toLong(), 1)
                        for ((i, b) in bytes.withIndex()) seg.set(ValueLayout.JAVA_BYTE, i.toLong(), b)
                        invokeDowncall(MMC_STRING_VOID_DOWNCALL, entry.function, arrayOf(token, mmcHandle, seg, bytes.size.toLong()))
                    }
                }
                true
            } finally {
                if (mmcHandle != 0L) HandleRegistry.releaseByRaw(mmcHandle)
            }
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * Cycle 151: Fire a BOOL_INT_VOID_CALLBACK for
     * [com.TTT.Pipe.Pipe.onContextTruncated]. Returns true on success.
     */
    fun fireBoolIntVoid(token: Long, wasTruncated: Boolean, remainingFreeSpace: Int): Boolean {
        val entry = CallbackRegistry.lookup(token) ?: return false
        if (entry.kind != CallbackRegistry.CallbackKind.BOOL_INT_VOID_CALLBACK) return false
        return try {
            invokeDowncall(BOOL_INT_VOID_DOWNCALL, entry.function, arrayOf(token, if (wasTruncated) 1 else 0, remainingFreeSpace))
            true
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * Cycle 151: Fire a HANDLE_MMC_HANDLE_CALLBACK for
     * [com.TTT.Pipe.Pipe.preValidationFunction] and
     * [com.TTT.Pipe.Pipe.preValidationMiniBankFunction]. The C function
     * takes the input handle and an MMC handle, returns a new handle
     * (or the same one). For now, returns 0L until the C side has a way
     * to construct / wrap the result handle — same limitation as the
     * MMC_MMC_CALLBACK result-handling TODO.
     */
    fun fireHandleMmcHandle(token: Long, inputHandle: Long, mmc: com.TTT.Pipe.MultimodalContent?): Long {
        val entry = CallbackRegistry.lookup(token) ?: return 0L
        if (entry.kind != CallbackRegistry.CallbackKind.HANDLE_MMC_HANDLE_CALLBACK) return 0L
        return try {
            val mmcHandle = mmc?.let { HandleRegistry.allocate(HandleKind.CONTENT, it).raw } ?: 0L
            try {
                val newPtr = invokeDowncall(HANDLE_MMC_HANDLE_DOWNCALL, entry.function, arrayOf(token, inputHandle, mmcHandle)) as Long
                if (newPtr == 0L) inputHandle else inputHandle  // result registry TODO
            } finally {
                if (mmcHandle != 0L) HandleRegistry.releaseByRaw(mmcHandle)
            }
        } catch (t: Throwable) {
            0L
        }
    }

    /**
     * Cycle 151: Fire a HANDLE_MMC_BOOL_CALLBACK for
     * [com.TTT.Pipe.Pipe.pipeRetryFunction]. Returns null on kind-mismatch
     * / exception / token-not-found.
     */
    fun fireHandleMmcBool(token: Long, inputHandle: Long, mmc: com.TTT.Pipe.MultimodalContent?): Boolean? {
        val entry = CallbackRegistry.lookup(token) ?: return null
        if (entry.kind != CallbackRegistry.CallbackKind.HANDLE_MMC_BOOL_CALLBACK) return null
        return try {
            val mmcHandle = mmc?.let { HandleRegistry.allocate(HandleKind.CONTENT, it).raw } ?: 0L
            try {
                val result = invokeDowncall(HANDLE_MMC_BOOL_DOWNCALL, entry.function, arrayOf(token, inputHandle, mmcHandle)) as Int
                result != 0
            } finally {
                if (mmcHandle != 0L) HandleRegistry.releaseByRaw(mmcHandle)
            }
        } catch (t: Throwable) {
            null
        }
    }

    /**
     * Cycle 152: Fire a HANDLE_MMC_VOID_CALLBACK for Pipeline
     * pause/resume/completion callbacks. Returns true on success.
     */
    fun fireHandleMmcVoid(token: Long, inputHandle: Long, mmc: com.TTT.Pipe.MultimodalContent?): Boolean {
        val entry = CallbackRegistry.lookup(token) ?: return false
        if (entry.kind != CallbackRegistry.CallbackKind.HANDLE_MMC_VOID_CALLBACK) return false
        return try {
            val mmcHandle = mmc?.let { HandleRegistry.allocate(HandleKind.CONTENT, it).raw } ?: 0L
            try {
                invokeDowncall(HANDLE_MMC_VOID_DOWNCALL, entry.function, arrayOf(token, inputHandle, mmcHandle))
                true
            } finally {
                if (mmcHandle != 0L) HandleRegistry.releaseByRaw(mmcHandle)
            }
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * Cycle 152: Fire a HANDLE_HANDLE_MMC_VOID_CALLBACK for
     * [com.TTT.Pipeline.Pipeline.preValidationFunction] which takes a
     * ContextWindow + MiniBank + MMC. Returns true on success.
     */
    fun fireHandleHandleMmcVoid(token: Long, h1: Long, h2: Long, mmc: com.TTT.Pipe.MultimodalContent?): Boolean {
        val entry = CallbackRegistry.lookup(token) ?: return false
        if (entry.kind != CallbackRegistry.CallbackKind.HANDLE_HANDLE_MMC_VOID_CALLBACK) return false
        return try {
            val mmcHandle = mmc?.let { HandleRegistry.allocate(HandleKind.CONTENT, it).raw } ?: 0L
            try {
                invokeDowncall(HANDLE_HANDLE_MMC_VOID_DOWNCALL, entry.function, arrayOf(token, h1, h2, mmcHandle))
                true
            } finally {
                if (mmcHandle != 0L) HandleRegistry.releaseByRaw(mmcHandle)
            }
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * Cycle 161: Fire a HANDLE_VOID_CALLBACK for
     * [com.TTT.Pipeline.Splitter.onSplitterFinish] which takes a Splitter
     * handle and returns Unit. Returns true on success, false on
     * kind-mismatch / exception / token-not-found.
     */
    fun fireHandleVoid(token: Long, inputHandle: Long): Boolean {
        val entry = CallbackRegistry.lookup(token) ?: return false
        if (entry.kind != CallbackRegistry.CallbackKind.HANDLE_VOID_CALLBACK) return false
        return try {
            invokeDowncall(HANDLE_VOID_DOWNCALL, entry.function, arrayOf(token, inputHandle))
            true
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * Cycle 168: Fire a INT_STRING_BOOL_CALLBACK for
     * [com.TTT.Pipeline.PumpStation.revealWhen] which takes a task
     * state ordinal and a JSON-encoded context map, returns Boolean.
     * Returns null on kind-mismatch / exception / token-not-found.
     */
    fun fireIntStringBool(token: Long, taskStateOrdinal: Int, contextJson: String?): Boolean? {
        val entry = CallbackRegistry.lookup(token) ?: return null
        if (entry.kind != CallbackRegistry.CallbackKind.INT_STRING_BOOL_CALLBACK) return null
        return try {
            if (contextJson == null) {
                val result = invokeDowncall(INT_STRING_BOOL_DOWNCALL, entry.function, arrayOf(token, taskStateOrdinal, 0L, 0L)) as Int
                result != 0
            } else {
                val bytes = contextJson.toByteArray(Charsets.UTF_8)
                Arena.ofConfined().use { arena ->
                    val seg = arena.allocate(bytes.size.toLong(), 1)
                    for ((i, b) in bytes.withIndex()) seg.set(ValueLayout.JAVA_BYTE, i.toLong(), b)
                    val result = invokeDowncall(INT_STRING_BOOL_DOWNCALL, entry.function, arrayOf(token, taskStateOrdinal, seg, bytes.size.toLong())) as Int
                    result != 0
                }
            }
        } catch (t: Throwable) {
            null
        }
    }

    /**
     * Cycle 154: Fire a MMC_HANDLE_BOOL_CALLBACK for
     * [com.TTT.Pipeline.Manifold.manifoldInitFunctionRef]. Returns null
     * on kind-mismatch / exception / token-not-found.
     */
    fun fireMmcHandleBool(token: Long, mmc: com.TTT.Pipe.MultimodalContent?, manifoldHandle: Long): Boolean? {
        val entry = CallbackRegistry.lookup(token) ?: return null
        if (entry.kind != CallbackRegistry.CallbackKind.MMC_HANDLE_BOOL_CALLBACK) return null
        return try {
            val mmcHandle = mmc?.let { HandleRegistry.allocate(HandleKind.CONTENT, it).raw } ?: 0L
            try {
                val result = invokeDowncall(MMC_HANDLE_BOOL_DOWNCALL, entry.function, arrayOf(token, mmcHandle, manifoldHandle)) as Int
                result != 0
            } finally {
                if (mmcHandle != 0L) HandleRegistry.releaseByRaw(mmcHandle)
            }
        } catch (t: Throwable) {
            null
        }
    }

    /**
     * Cycle 154: Fire a MMC_HANDLE_HANDLE_BOOL_CALLBACK for
     * [com.TTT.Pipeline.Manifold.workerValidatorFunction] and
     * [com.TTT.Pipeline.Manifold.failureFunction]. Returns null on
     * kind-mismatch / exception / token-not-found.
     */
    fun fireMmcHandleHandleBool(token: Long, mmc: com.TTT.Pipe.MultimodalContent?, agentHandle: Long, manifoldHandle: Long): Boolean? {
        val entry = CallbackRegistry.lookup(token) ?: return null
        if (entry.kind != CallbackRegistry.CallbackKind.MMC_HANDLE_HANDLE_BOOL_CALLBACK) return null
        return try {
            val mmcHandle = mmc?.let { HandleRegistry.allocate(HandleKind.CONTENT, it).raw } ?: 0L
            try {
                val result = invokeDowncall(MMC_HANDLE_HANDLE_BOOL_DOWNCALL, entry.function, arrayOf(token, mmcHandle, agentHandle, manifoldHandle)) as Int
                result != 0
            } finally {
                if (mmcHandle != 0L) HandleRegistry.releaseByRaw(mmcHandle)
            }
        } catch (t: Throwable) {
            null
        }
    }
}
