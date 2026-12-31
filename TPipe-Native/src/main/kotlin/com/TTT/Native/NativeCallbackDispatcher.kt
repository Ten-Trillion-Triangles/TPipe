package com.TTT.Native

import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout
import java.util.concurrent.ConcurrentHashMap

/**
 * Fires a previously-registered C callback by registration token. The first
 * native callback argument is the registration's opaque `user_data`, not the
 * token, unless the host deliberately supplied the token as `user_data`.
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
object NativeCallbackDispatcher
{
    private val linker: Linker = Linker.nativeLinker()

    /** Copy a null-terminated callback string within the configured ABI output limit. */
    private fun readNullTerminatedString(resultPtr: Long): String?
    {
        if(resultPtr == 0L) return null
        val maxBytes = TpipeNative.configuredMaxStringLength().coerceAtLeast(1L)
        val span = if(maxBytes >= Long.MAX_VALUE) Long.MAX_VALUE else maxBytes + 1L
        return MemorySegment.ofAddress(resultPtr)
            .reinterpret(span)
            .getString(0L)
    }

    /** Allocate a confined UTF-8 C string with an explicit trailing NUL byte. */
    private fun Arena.allocateUtf8CString(bytes: ByteArray): MemorySegment
    {
        val seg = allocate(bytes.size.toLong() + 1L, 1)
        if(bytes.isNotEmpty())
        {
            MemorySegment.copy(bytes, 0, seg, ValueLayout.JAVA_BYTE, 0L, bytes.size)
        }

        seg.set(ValueLayout.JAVA_BYTE, bytes.size.toLong(), 0)
        return seg
    }

    // -- Function descriptors (one per callback kind) ----------------------------

    /**
     * `void fn(uint64_t user_data, const char* chunk, size_t len)` — used for
     * [CallbackRegistry.CallbackKind.STREAMING_TEXT] and STREAMING_REASONING.
     */
    @JvmField
    val STREAMING_TEXT_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.ofVoid(
        ValueLayout.JAVA_LONG,
        ValueLayout.ADDRESS,
        ValueLayout.JAVA_LONG
    )

    /**
     * `void fn(uint64_t user_data, tpipe_handle_t pipe, tpipe_handle_t content)`
     * — used for PIPE_COMPLETION and PIPELINE_COMPLETION.
     */
    @JvmField
    val COMPLETION_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.ofVoid(
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG
    )

    /**
     * `tpipe_handle_t fn(uint64_t user_data, tpipe_handle_t request)` — used
     * for P2P_REQUEST. Returns a content handle; the C side is expected to
     * produce or look up the response and return the handle.
     */
    @JvmField
    val P2P_REQUEST_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_LONG, // tpipe_handle_t return
        ValueLayout.JAVA_LONG, // user_data
        ValueLayout.JAVA_LONG  // request handle
    )

    /**
     * `int32_t fn(uint64_t user_data, tpipe_handle_t content)` — used for
     * VALIDATION. Returns 1 = valid, 0 = invalid.
     */
    @JvmField
    val VALIDATION_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_INT,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG
    )

    /**
     * `tpipe_handle_t fn(uint64_t user_data, tpipe_handle_t content)` — used
     * for TRANSFORMATION. Returns the transformed-content handle.
     */
    @JvmField
    val TRANSFORMATION_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG
    )

    /**
     * `void fn(uint64_t user_data, void* data, size_t len)` — used for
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
     * `int32_t fn(uint64_t user_data, const char* arg, size_t arg_len)` — for
     * [CallbackRegistry.CallbackKind.BOOL_STRING_CALLBACK]. The C function
     * receives a UTF-8 string argument (e.g. an authBody) and returns
     * non-zero (true) or zero (false).
     */
    @JvmField
    val BOOL_STRING_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_INT,    // return int32_t
        ValueLayout.JAVA_LONG,   // user_data
        ValueLayout.ADDRESS,     // const char* arg
        ValueLayout.JAVA_LONG    // size_t arg_len
    )

    /**
     * `void fn(uint64_t user_data, const char* arg, size_t arg_len)` — for
     * [CallbackRegistry.CallbackKind.VOID_STRING_CALLBACK]. The C function
     * receives a UTF-8 string argument (e.g. a serialized exception class
     * name + message) and returns void.
     */
    @JvmField
    val VOID_STRING_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.ofVoid(
        ValueLayout.JAVA_LONG,   // user_data
        ValueLayout.ADDRESS,     // const char* arg
        ValueLayout.JAVA_LONG    // size_t arg_len
    )

    /**
     * `void fn(uint64_t user_data, long throwable_handle, const char*, size_t)` —
     * for a Throwable-preserving streaming-manager error callback.
     */
    @JvmField
    val THROWABLE_STRING_VOID_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.ofVoid(
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG,
        ValueLayout.ADDRESS,
        ValueLayout.JAVA_LONG,
    )

    /**
     * `tpipe_handle_t fn(uint64_t user_data)` — for
     * [CallbackRegistry.CallbackKind.HANDLE_NOARGS_CALLBACK]. The C function
     * takes no arguments and returns a tpipe_handle_t (e.g. a freshly
     * created P2PInterface handle).
     */
    @JvmField
    val HANDLE_NOARGS_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_LONG,   // return tpipe_handle_t
        ValueLayout.JAVA_LONG    // user_data
    )

    /** `const char* fn(uint64_t user_data)` — for no-argument string-returning callbacks. */
    @JvmField
    val STRING_NOARGS_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.ADDRESS,
        ValueLayout.JAVA_LONG,
    )

    /**
     * `const char* fn(uint64_t user_data, const char* arg, size_t arg_len)` — for
     * [CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK]. The C function
     * receives a UTF-8 string argument and returns a malloc-allocated UTF-8 C string.
     * TPipe copies the bytes and releases the allocation with the registered
     * result deallocator, or libc free() when the legacy registration API was used.
     * Returns null on kind-mismatch / exception / token-not-found.
     */
    @JvmField
    val STRING_STRING_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.ADDRESS,     // return malloc-owned const char*
        ValueLayout.JAVA_LONG,   // user_data
        ValueLayout.ADDRESS,     // const char* arg
        ValueLayout.JAVA_LONG    // size_t arg_len
    )

    @JvmField
    val STRING_HANDLE_STRING_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.ADDRESS,     // return malloc-owned const char* (or NULL)
        ValueLayout.JAVA_LONG,   // user_data
        ValueLayout.ADDRESS,     // const char* msg
        ValueLayout.JAVA_LONG,   // size_t msg_len
        ValueLayout.JAVA_LONG    // tpipe_handle_t target_handle
    )

    @JvmField
    val HANDLE_STRING_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.ADDRESS,     // return malloc-owned const char* (or NULL)
        ValueLayout.JAVA_LONG,   // user_data
        ValueLayout.JAVA_LONG    // tpipe_handle_t target_handle
    )

    /** `tpipe_handle_t fn(uint64_t user_data, const char* arg, size_t len)` for PCP callbacks returning MultimodalContent. */
    @JvmField
    val STRING_CONTENT_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG,
        ValueLayout.ADDRESS,
        ValueLayout.JAVA_LONG,
    )

    /** `void free(void*)` for releasing malloc-owned kind-11 callback results. */
    @JvmField
    val LIBC_FREE_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.ofVoid(ValueLayout.ADDRESS)

    /** `void fn(void*, void*)` for releasing a callback result in the host allocator domain. */
    @JvmField
    val RESULT_DEALLOCATOR_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.ofVoid(
        ValueLayout.ADDRESS,
        ValueLayout.ADDRESS,
    )

    private val LIBC_FREE_DOWNCALL: java.lang.invoke.MethodHandle = linker.downcallHandle(
        linker.defaultLookup().find("free").orElseThrow(),
        LIBC_FREE_DESCRIPTOR,
    )

    private val RESULT_DEALLOCATOR_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(RESULT_DEALLOCATOR_DESCRIPTOR)

    private val BOOL_STRING_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(BOOL_STRING_DESCRIPTOR)
    private val VOID_STRING_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(VOID_STRING_DESCRIPTOR)
    private val THROWABLE_STRING_VOID_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(THROWABLE_STRING_VOID_DESCRIPTOR)
    private val HANDLE_NOARGS_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(HANDLE_NOARGS_DESCRIPTOR)
    private val STRING_NOARGS_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(STRING_NOARGS_DESCRIPTOR)
    private val STRING_STRING_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(STRING_STRING_DESCRIPTOR)
    private val STRING_HANDLE_STRING_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(STRING_HANDLE_STRING_DESCRIPTOR)
    private val HANDLE_STRING_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(HANDLE_STRING_DESCRIPTOR)
    private val STRING_CONTENT_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(STRING_CONTENT_DESCRIPTOR)

    /** `uint64_t fn(uint64_t user_data, const char* arguments_json, size_t arguments_len)` for contextual providers. */
    @JvmField
    val SERIALIZER_PROVIDER_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG,
        ValueLayout.ADDRESS,
        ValueLayout.JAVA_LONG
    )

    private val SERIALIZER_PROVIDER_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(SERIALIZER_PROVIDER_DESCRIPTOR)

    /**
     * `int32_t fn(uint64_t user_data, const char* first, size_t first_len,
     * const char* second, size_t second_len)` — for
     * [CallbackRegistry.CallbackKind.TWO_STRING_BOOL_CALLBACK].
     */
    @JvmField
    val TWO_STRING_BOOL_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_INT,
        ValueLayout.JAVA_LONG,
        ValueLayout.ADDRESS,
        ValueLayout.JAVA_LONG,
        ValueLayout.ADDRESS,
        ValueLayout.JAVA_LONG
    )

    private val TWO_STRING_BOOL_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(TWO_STRING_BOOL_DESCRIPTOR)

    /** `void fn(uint64_t user_data, const char* first, size_t first_len, const char* second, size_t second_len)`. */
    @JvmField
    val VOID_TWO_STRING_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.ofVoid(
        ValueLayout.JAVA_LONG,
        ValueLayout.ADDRESS,
        ValueLayout.JAVA_LONG,
        ValueLayout.ADDRESS,
        ValueLayout.JAVA_LONG
    )

    private val VOID_TWO_STRING_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(VOID_TWO_STRING_DESCRIPTOR)

    /** `int32_t fn(uint64_t user_data, const char* text, size_t text_len)` for BPE encoder callbacks. */
    @JvmField
    val BPE_ENCODER_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_INT,
        ValueLayout.JAVA_LONG,
        ValueLayout.ADDRESS,
        ValueLayout.JAVA_LONG
    )

    private val BPE_ENCODER_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(BPE_ENCODER_DESCRIPTOR)

    // -- Cycle 150: MultimodalContent lambda callbacks ----------------------------

    /**
     * `void fn(uint64_t user_data, long mmc_handle)` — for
     * [CallbackRegistry.CallbackKind.VOID_MMC_CALLBACK]. The C function
     * receives a handle to the MultimodalContent and returns void. The
     * handle is valid only for the duration of the call; the Kotlin side
     * allocates it just before invoking the downcall and releases it
     * after.
     */
    @JvmField
    val VOID_MMC_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.ofVoid(
        ValueLayout.JAVA_LONG,  // user_data
        ValueLayout.JAVA_LONG   // mmc_handle
    )

    /**
     * `int32_t fn(uint64_t user_data, long mmc_handle)` — for
     * [CallbackRegistry.CallbackKind.BOOL_MMC_CALLBACK]. The C function
     * receives a handle to the MultimodalContent and returns 0 (false)
     * or non-zero (true).
     */
    @JvmField
    val BOOL_MMC_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_INT,   // return int32_t
        ValueLayout.JAVA_LONG,  // user_data
        ValueLayout.JAVA_LONG   // mmc_handle
    )

    /**
     * `long fn(uint64_t user_data, long mmc_handle)` — for
     * [CallbackRegistry.CallbackKind.MMC_MMC_CALLBACK]. The C function
     * receives the input MMC handle and returns a new MMC handle
     * (typically a freshly-created [com.TTT.Pipe.MultimodalContent]). The
     * Kotlin side wraps the returned pointer in a new HandleRegistry
     * entry. Returns 0 if the C side signals "no result".
     */
    @JvmField
    val MMC_MMC_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_LONG,  // return tpipe_handle_t (the new MMC handle)
        ValueLayout.JAVA_LONG,  // user_data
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
     * `long fn(uint64_t user_data, long original_mmc, long processed_mmc)` — for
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
     * `void fn(uint64_t user_data, long mmc_handle, const char* text, size_t text_len)`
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
     * `void fn(uint64_t user_data, tpipe_handle_t mmc_handle, tpipe_handle_t throwable_handle)` —
     * for the additive Throwable-preserving exception callback. The JVM FFM
     * descriptor uses `JAVA_LONG` for each ABI `uint64_t` handle. Both handles
     * are valid only while the callback is executing.
     */
    @JvmField
    val THROWABLE_MMC_VOID_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.ofVoid(
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG,
    )

    /**
     * `void fn(uint64_t user_data, int32_t was_truncated, int32_t remaining_free_space)`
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
     * `long fn(uint64_t user_data, long handle_in, long mmc_handle)` — for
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
     * `int32_t fn(uint64_t user_data, long handle_in, long mmc_handle)` — for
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
    private val THROWABLE_MMC_VOID_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(THROWABLE_MMC_VOID_DESCRIPTOR)
    private val BOOL_INT_VOID_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(BOOL_INT_VOID_DESCRIPTOR)
    private val HANDLE_MMC_HANDLE_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(HANDLE_MMC_HANDLE_DESCRIPTOR)
    private val HANDLE_MMC_BOOL_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(HANDLE_MMC_BOOL_DESCRIPTOR)

    /** `const char* fn(uint64_t user_data, long first_handle, long second_handle)`. */
    @JvmField
    val HANDLE_HANDLE_STRING_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.ADDRESS,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG,
    )

    private val HANDLE_HANDLE_STRING_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(HANDLE_HANDLE_STRING_DESCRIPTOR)

    /** `int32_t fn(uint64_t user_data)` — used by no-argument Boolean callbacks. */
    @JvmField
    val BOOL_NOARGS_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.of(
        ValueLayout.JAVA_INT,
        ValueLayout.JAVA_LONG
    )

    private val BOOL_NOARGS_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(BOOL_NOARGS_DESCRIPTOR)

    // -- Cycle 152: Pipeline lambda callbacks ------------------------------------

    /**
     * `void fn(uint64_t user_data, long handle, long mmc_handle)` — for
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
     * `void fn(uint64_t user_data, long h1, long h2, long mmc_handle)` — for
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
     * `void fn(uint64_t user_data, long handle)` — for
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
     * `int32_t fn(uint64_t user_data, int32_t task_state_ordinal,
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
        ValueLayout.ADDRESS,
        ValueLayout.JAVA_LONG
    )

    private val INT_STRING_BOOL_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(INT_STRING_BOOL_DESCRIPTOR)

    // -- Cycle 289: streaming completion callbacks ----------------------------

    /**
     * `void fn(uint64_t user_data)` — for
     * [CallbackRegistry.CallbackKind.STREAMING_COMPLETE].
     */
    @JvmField
    val STREAMING_COMPLETE_DESCRIPTOR: FunctionDescriptor = FunctionDescriptor.ofVoid(
        ValueLayout.JAVA_LONG
    )

    private val STREAMING_COMPLETE_DOWNCALL: java.lang.invoke.MethodHandle =
        linker.downcallHandle(STREAMING_COMPLETE_DESCRIPTOR)

    // -- Cycle 154: Manifold lambda callbacks ----------------------------------

    /**
     * `int32_t fn(uint64_t user_data, long mmc_handle, long manifold_handle)` —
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
     * `int32_t fn(uint64_t user_data, long mmc, long agent, long manifold)` —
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

    /**
     * Wrap a function pointer (raw 64-bit address) into a MemorySegment and
     * invoke the downcall with the given args (after the MemorySegment).
     */
    private fun invokeDowncall(
        handle: java.lang.invoke.MethodHandle,
        entry: CallbackRegistry.CallbackEntry,
        args: Array<Any?>,
        functionPointer: Long = entry.function,
    ): Any?
    {
        val invocation = CallbackRegistry.acquire(entry)
            ?: throw IllegalStateException("C callback was unregistered before its downcall began")
        try {
            val seg = MemorySegment.ofAddress(functionPointer)
            return handle.invokeWithArguments(seg, *args)
        }

        finally {
            invocation.close()
        }
    }

    /** Keep the callback registration live through result handling after its downcall returns. */
    internal fun <T> withCallbackInvocation(
        entry: CallbackRegistry.CallbackEntry,
        resultHandling: () -> T,
    ): T
    {
        val invocation = CallbackRegistry.acquire(entry)
            ?: throw IllegalStateException("C callback was unregistered before its result was copied")
        try {
            return resultHandling()
        }

        finally {
            invocation.close()
        }
    }

    /**
     * Accept a handle returned by a C callback only when it still names a live
     * registry entry. C callbacks return ABI handles, not raw JVM pointers; an
     * unknown value must therefore be treated as a null result rather than
     * being allowed to escape into Kotlin object state.
     */
    private fun liveCallbackHandle(raw: Long, expectedKind: HandleKind? = null): Long
    {
        if(raw == 0L) return 0L
        val entry = HandleRegistry.lookup(TpipeHandle.fromRaw(raw)) ?: return 0L
        return if(expectedKind == null || entry.kind == expectedKind) raw else 0L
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
    fun fireStreamingText(token: Long, chunk: String): Boolean
    {
        val entry = CallbackRegistry.lookup(token) ?: return false
        if(entry.kind != CallbackRegistry.CallbackKind.STREAMING_TEXT &&
            entry.kind != CallbackRegistry.CallbackKind.STREAMING_REASONING)
        {
            return false
        }

        return try {
            val bytes = chunk.toByteArray(Charsets.UTF_8)
            Arena.ofConfined().use { arena ->
                val seg = arena.allocateUtf8CString(bytes)
                invokeDowncall(STREAMING_TEXT_DOWNCALL, entry, arrayOf(entry.userData, seg, bytes.size.toLong()))
            }

            true
        }

        catch(t: Throwable)
        {
            false
        }
    }

    /**
     * Fire a PIPE_COMPLETION or PIPELINE_COMPLETION callback.
     */
    fun fireCompletion(token: Long, sourceHandle: Long, contentHandle: Long): Boolean
    {
        val entry = CallbackRegistry.lookup(token) ?: return false
        if(entry.kind != CallbackRegistry.CallbackKind.PIPE_COMPLETION &&
            entry.kind != CallbackRegistry.CallbackKind.PIPELINE_COMPLETION)
        {
            return false
        }

        return try {
            invokeDowncall(COMPLETION_DOWNCALL, entry, arrayOf(entry.userData, sourceHandle, contentHandle))
            true
        }

        catch(t: Throwable)
        {
            false
        }
    }

    /**
     * Fire a GENERIC callback. `data` is a byte array; the C side
     * interprets it.
     */
    fun fireGeneric(token: Long, data: ByteArray): Boolean
    {
        val entry = CallbackRegistry.lookup(token) ?: return false
        if(entry.kind != CallbackRegistry.CallbackKind.GENERIC) return false
        return try {
            Arena.ofConfined().use { arena ->
                val seg = arena.allocateUtf8CString(data)
                invokeDowncall(GENERIC_DOWNCALL, entry, arrayOf(entry.userData, seg, data.size.toLong()))
            }

            true
        }

        catch(t: Throwable)
        {
            false
        }
    }

    /**
     * Fire a P2P_REQUEST callback. Returns the content handle the C side
     * produced, or 0 (null handle) if the token was not found / kind
     * mismatched / the C side returned 0.
     */
    fun fireP2pRequest(token: Long, requestHandle: Long): Long
    {
        val entry = CallbackRegistry.lookup(token) ?: return 0L
        if(entry.kind != CallbackRegistry.CallbackKind.P2P_REQUEST) return 0L
        return try {
            val returnedHandle = invokeDowncall(P2P_REQUEST_DOWNCALL, entry, arrayOf(entry.userData, requestHandle)) as Long
            liveCallbackHandle(returnedHandle, HandleKind.CONTENT)
        }

        catch(t: Throwable)
        {
            0L
        }
    }

    /**
     * Fire a VALIDATION callback. Returns true (1) / false (0), or -1 on
     * kind-mismatch / exception.
     */
    fun fireValidation(token: Long, contentHandle: Long): Int
    {
        val entry = CallbackRegistry.lookup(token) ?: return -1
        if(entry.kind != CallbackRegistry.CallbackKind.VALIDATION) return -1
        return try {
            (invokeDowncall(VALIDATION_DOWNCALL, entry, arrayOf(entry.userData, contentHandle)) as Int).let { if(it != 0) 1 else 0 }
        }

        catch(t: Throwable)
        {
            -1
        }
    }

    /**
     * Fire a TRANSFORMATION callback. Returns the transformed-content
     * handle, or 0 on kind-mismatch / exception.
     */
    fun fireTransformation(token: Long, contentHandle: Long): Long
    {
        val entry = CallbackRegistry.lookup(token) ?: return 0L
        if(entry.kind != CallbackRegistry.CallbackKind.TRANSFORMATION) return 0L
        return try {
            val returnedHandle = invokeDowncall(
                TRANSFORMATION_DOWNCALL,
                entry,
                arrayOf(entry.userData, contentHandle),
            ) as Long
            liveCallbackHandle(returnedHandle, HandleKind.CONTENT)
        }

        catch(t: Throwable)
        {
            0L
        }
    }

    /**
     * Cycle 146: Fire a BOOL_STRING_CALLBACK. The C function takes a UTF-8
     * string argument and returns an int32_t (0 = false, non-zero = true).
     * Returns null on kind-mismatch / exception / token-not-found.
     */
    fun fireBoolString(token: Long, arg: String): Boolean?
    {
        val entry = CallbackRegistry.lookup(token) ?: return null
        if(entry.kind != CallbackRegistry.CallbackKind.BOOL_STRING_CALLBACK) return null
        return try {
            val bytes = arg.toByteArray(Charsets.UTF_8)
            val result = Arena.ofConfined().use { arena ->
                val seg = arena.allocateUtf8CString(bytes)
                invokeDowncall(BOOL_STRING_DOWNCALL, entry, arrayOf(entry.userData, seg, bytes.size.toLong())) as Int
            }

            result != 0
        }

        catch(t: Throwable)
        {
            null
        }
    }

    /**
     * Fires a C-backed [com.TTT.Context.Dictionary.BpeEncoder] callback and returns its token count.
     * Negative callback results are preserved so the provider's existing encoder-failure fallback can run.
     *
     * @return The callback result, or null when the token/kind is invalid or the downcall fails.
     */
    fun fireBpeEncoder(token: Long, text: String): Int?
    {
        val entry = CallbackRegistry.lookup(token) ?: return null
        if(entry.kind != CallbackRegistry.CallbackKind.BPE_ENCODER_CALLBACK) return null
        return try {
            val bytes = text.toByteArray(Charsets.UTF_8)
            Arena.ofConfined().use { arena ->
                val seg = arena.allocateUtf8CString(bytes)
                invokeDowncall(BPE_ENCODER_DOWNCALL, entry, arrayOf(entry.userData, seg, bytes.size.toLong())) as Int
            }
        }

        catch(_: Throwable)
        {
            null
        }
    }

    /**
     * Fire a BOOL_STRING_CALLBACK while preserving a nullable Kotlin string.
     * A null value is represented by the ABI callback contract as a null
     * pointer with length zero; an empty string remains a non-null pointer with
     * length zero. This distinction is required by nullable TraceServer auth.
     */
    fun fireBoolStringNullable(token: Long, arg: String?): Boolean?
    {
        val entry = CallbackRegistry.lookup(token) ?: return null
        if(entry.kind != CallbackRegistry.CallbackKind.BOOL_STRING_CALLBACK) return null
        return try {
            if(arg == null)
            {
                (invokeDowncall(BOOL_STRING_DOWNCALL, entry, arrayOf(entry.userData, MemorySegment.NULL, 0L)) as Int) != 0
            }

            else
            {
                val bytes = arg.toByteArray(Charsets.UTF_8)
                Arena.ofConfined().use { arena ->
                    val seg = arena.allocateUtf8CString(bytes)
                    (invokeDowncall(BOOL_STRING_DOWNCALL, entry, arrayOf(entry.userData, seg, bytes.size.toLong())) as Int) != 0
                }
            }
        }

        catch(_: Throwable)
        {
            null
        }
    }

    /**
     * Cycle 146: Fire a VOID_STRING_CALLBACK. The C function takes a UTF-8
     * string argument and returns void.
     * Returns true on success, false on kind-mismatch / exception.
     */
    fun fireVoidString(token: Long, arg: String): Boolean
    {
        val entry = CallbackRegistry.lookup(token) ?: return false
        if(entry.kind != CallbackRegistry.CallbackKind.VOID_STRING_CALLBACK) return false
        return try {
            val bytes = arg.toByteArray(Charsets.UTF_8)
            Arena.ofConfined().use { arena ->
                val seg = arena.allocateUtf8CString(bytes)
                invokeDowncall(VOID_STRING_DOWNCALL, entry, arrayOf(entry.userData, seg, bytes.size.toLong()))
            }

            true
        }

        catch(t: Throwable)
        {
            false
        }
    }

    /**
     * Fire a Throwable-aware string callback. A non-null Throwable is exposed
     * through a temporary handle valid only while the callback runs; null is
     * represented by handle zero.
     */
    fun fireThrowableString(token: Long, throwable: Throwable?, text: String): Boolean
    {
        val entry = CallbackRegistry.lookup(token) ?: return false
        if(entry.kind != CallbackRegistry.CallbackKind.THROWABLE_STRING_VOID_CALLBACK) return false
        val throwableHandle = throwable?.let { HandleRegistry.allocate(HandleKind.THROWABLE, it).raw } ?: 0L
        if(throwable != null && throwableHandle == 0L) return false
        return try {
            val bytes = text.toByteArray(Charsets.UTF_8)
            Arena.ofConfined().use { arena ->
                val seg = arena.allocateUtf8CString(bytes)
                invokeDowncall(
                    THROWABLE_STRING_VOID_DOWNCALL,
                    entry,
                    arrayOf(entry.userData, throwableHandle, seg, bytes.size.toLong()),
                )
            }

            true
        }

        catch(_: Throwable)
        {
            false
        }

        finally {
            if(throwableHandle != 0L) HandleRegistry.releaseByRaw(throwableHandle)
        }
    }

    /**
     * Cycle 146: Fire a HANDLE_NOARGS_CALLBACK. The C function takes no
     * arguments and returns a tpipe_handle_t.
     * Returns the C-side handle, or 0 on kind-mismatch / exception.
     * The handle is owned by the C side; the C side is responsible for
     * releasing it via TPipe_ReleaseXxx when done.
     */
    @JvmOverloads
    fun fireHandleNoArgs(token: Long, expectedKind: HandleKind? = null): Long
    {
        val entry = CallbackRegistry.lookup(token) ?: return 0L
        if(entry.kind != CallbackRegistry.CallbackKind.HANDLE_NOARGS_CALLBACK) return 0L
        return try {
            val returnedHandle = invokeDowncall(HANDLE_NOARGS_DOWNCALL, entry, arrayOf(entry.userData)) as Long
            liveCallbackHandle(returnedHandle, expectedKind)
        }

        catch(t: Throwable)
        {
            0L
        }
    }

    /** Fire a no-argument string callback and copy its host-owned result. */
    fun fireStringNoArgs(token: Long): String? =
        fireStringNoArgs(token, ::readNullTerminatedString)

    /**
     * Fire a STRING_HANDLE_STRING_CALLBACK for DITL message hooks:
     * `const char* fn(uint64_t user_data, const char* msg, size_t msg_len, tpipe_handle_t target_handle)`.
     */
    fun fireStringHandleString(token: Long, message: String, targetHandle: Long): String?
    {
        val entry = CallbackRegistry.lookup(token) ?: return null
        if(entry.kind != CallbackRegistry.CallbackKind.STRING_HANDLE_STRING_CALLBACK) return null
        val callbackLease = CallbackRegistry.acquire(entry) ?: return null
        return try {
            val bytes = message.toByteArray(Charsets.UTF_8)
            val resultPtr = Arena.ofConfined().use { arena ->
                val seg = arena.allocateUtf8CString(bytes)
                (invokeDowncall(
                    STRING_HANDLE_STRING_DOWNCALL,
                    entry,
                    arrayOf(entry.userData, seg, bytes.size.toLong(), targetHandle),
                ) as MemorySegment).address()
            }

            if(resultPtr == 0L)
            {
                null
            }

            else
            {
                try {
                    readNullTerminatedString(resultPtr)
                }

                finally {
                    if(!releaseCallbackResult(
                            resultPtr,
                            entry.resultDeallocator,
                            entry.userData,
                            callbackEntry = entry,
                        )
                    )
                    {
                        throw IllegalStateException("STRING_HANDLE_STRING callback result deallocator failed")
                    }
                }
            }
        }

        catch(t: Throwable)
        {
            TpipeNative.setLastError(t)
            null
        }

        finally {
            callbackLease.close()
        }
    }

    /**
     * Fire a HANDLE_STRING_CALLBACK for `(Handle) -> String?` hooks:
     * `const char* fn(uint64_t user_data, tpipe_handle_t target_handle)`.
     */
    fun fireHandleString(token: Long, targetHandle: Long): String?
    {
        val entry = CallbackRegistry.lookup(token) ?: return null
        if(entry.kind != CallbackRegistry.CallbackKind.HANDLE_STRING_CALLBACK) return null
        val callbackLease = CallbackRegistry.acquire(entry) ?: return null
        return try {
            val resultPtr = (invokeDowncall(
                HANDLE_STRING_DOWNCALL,
                entry,
                arrayOf(entry.userData, targetHandle),
            ) as MemorySegment).address()

            if(resultPtr == 0L)
            {
                null
            }

            else
            {
                try {
                    readNullTerminatedString(resultPtr)
                }

                finally {
                    if(!releaseCallbackResult(
                            resultPtr,
                            entry.resultDeallocator,
                            entry.userData,
                            callbackEntry = entry,
                        )
                    )
                    {
                        throw IllegalStateException("HANDLE_STRING callback result deallocator failed")
                    }
                }
            }
        }

        catch(t: Throwable)
        {
            TpipeNative.setLastError(t)
            null
        }

        finally {
            callbackLease.close()
        }
    }

    /** Testable copy boundary; the supplied reader still runs under the callback's registration lease. */
    internal fun fireStringNoArgs(token: Long, copyResult: (Long) -> String?): String?
    {
        val entry = CallbackRegistry.lookup(token) ?: return null
        if(entry.kind != CallbackRegistry.CallbackKind.STRING_NOARGS_CALLBACK) return null
        return try {
            withCallbackInvocation(entry) {
                val resultPtr = (invokeDowncall(STRING_NOARGS_DOWNCALL, entry, arrayOf(entry.userData)) as MemorySegment).address()
                copyResult(resultPtr)
            }
        }

        catch(_: Throwable)
        {
            null
        }
    }

    /** Fire a no-argument Boolean callback, returning null on dispatch failure. */
    fun fireBoolNoArgs(token: Long): Boolean?
    {
        val entry = CallbackRegistry.lookup(token) ?: return null
        if(entry.kind != CallbackRegistry.CallbackKind.BOOL_NOARGS_CALLBACK) return null
        return try {
            (invokeDowncall(BOOL_NOARGS_DOWNCALL, entry, arrayOf(entry.userData)) as Int) != 0
        }

        catch(_: Throwable)
        {
            null
        }
    }

    /** Fire a no-argument streaming completion callback. */
    fun fireStreamingComplete(token: Long): Boolean
    {
        val entry = CallbackRegistry.lookup(token) ?: return false
        if(entry.kind != CallbackRegistry.CallbackKind.STREAMING_COMPLETE) return false
        return try {
            invokeDowncall(STREAMING_COMPLETE_DOWNCALL, entry, arrayOf(entry.userData))
            true
        }

        catch(_: Throwable)
        {
            false
        }
    }

    /**
     * Cycle 147: Fire a STRING_STRING_CALLBACK. The C function takes a
     * UTF-8 string argument and returns a malloc-owned UTF-8 C string. Kotlin
     * copies the result and invokes the registration's result deallocator,
     * falling back to libc free() for legacy registrations.
     * Returns null on kind-mismatch / exception / token-not-found.
     */
    fun fireStringString(token: Long, arg: String): String?
    {
        val entry = CallbackRegistry.lookup(token) ?: return null
        if(entry.kind != CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK) return null
        val callbackLease = CallbackRegistry.acquire(entry) ?: return null
        return try {
            val bytes = arg.toByteArray(Charsets.UTF_8)
            val resultPtr = Arena.ofConfined().use { arena ->
                val seg = arena.allocateUtf8CString(bytes)
                // ADDRESS returns a MemorySegment on the Java 24 FFM API,
                // not a boxed Long. Convert it explicitly before reading and
                // reading the malloc-owned C string.
                (invokeDowncall(STRING_STRING_DOWNCALL, entry, arrayOf(entry.userData, seg, bytes.size.toLong())) as MemorySegment).address()
            }

            if(resultPtr == 0L)
            {
                null
            }

            else
            {
                try {
                    // The default kind-11 contract requires malloc ownership. An
                    // explicitly registered deallocator lets hosts retain the
                    // same behavior with a distinct allocator domain (for
                    // example, an ASan-instrumented C host).
                    readNullTerminatedString(resultPtr)
                }

                finally {
                    if(!releaseCallbackResult(
                            resultPtr,
                            entry.resultDeallocator,
                            entry.userData,
                            callbackEntry = entry,
                        )
                    )
                    {
                        // The copied value is not reported as a successful
                        // callback result when ownership could not be
                        // discharged; otherwise the C side would see success
                        // while the callback result may be leaked.
                        throw IllegalStateException("STRING_STRING callback result deallocator failed")
                    }
                }
            }
        }

        catch(t: Throwable)
        {
            null
        }

        finally {
            callbackLease.close()
        }
    }

    /**
     * Invoke a PCP callback that returns an owned `MultimodalContent` handle.
     * A returned zero is a legitimate null only for a nullable Kotlin return
     * type; non-zero handles must still be live CONTENT handles. Ownership of
     * a live returned handle transfers to the caller, which must release it
     * after retaining the referenced Kotlin value.
     */
    internal fun fireStringContentHandle(token: Long, arg: String): Long?
    {
        val entry = CallbackRegistry.lookup(token) ?: return null
        if(entry.kind != CallbackRegistry.CallbackKind.STRING_CONTENT_CALLBACK) return null
        val callbackLease = CallbackRegistry.acquire(entry) ?: return null
        return try {
            val bytes = arg.toByteArray(Charsets.UTF_8)
            val result = Arena.ofConfined().use { arena ->
                val seg = arena.allocateUtf8CString(bytes)
                invokeDowncall(
                    STRING_CONTENT_DOWNCALL,
                    entry,
                    arrayOf(entry.userData, seg, bytes.size.toLong()),
                ) as Long
            }

            if(result == 0L)
            {
                0L
            }

            else if(liveCallbackHandle(result, HandleKind.CONTENT) == 0L)
            {
                null
            }

            else
            {
                result
            }
        }

        catch(t: Throwable)
        {
            TpipeNative.setLastError(t)
            null
        }

        finally {
            callbackLease.close()
        }
    }

    /**
     * Release a copied STRING_STRING callback result in the allocator domain
     * selected by the registration. The injectable release operation keeps the
     * error contract testable without manufacturing an invalid native function
     * pointer in a JVM test process.
     */
    internal fun releaseCallbackResult(
        resultPtr: Long,
        resultDeallocator: Long,
        userData: Long,
        callbackEntry: CallbackRegistry.CallbackEntry? = null,
        release: (Long, Long, Long) -> Unit = { pointer, deallocator, data ->
            if(deallocator == 0L)
    {
                LIBC_FREE_DOWNCALL.invokeWithArguments(MemorySegment.ofAddress(pointer))
            }

            else
            {
                val entry = callbackEntry
                    ?: throw IllegalStateException("STRING_STRING callback result has no active registration")
                invokeDowncall(
                    RESULT_DEALLOCATOR_DOWNCALL,
                    entry,
                    arrayOf(
                        MemorySegment.ofAddress(pointer),
                        MemorySegment.ofAddress(data),
                    ),
                    functionPointer = resultDeallocator,
                )
            }
        },
    ): Boolean = try {
        release(resultPtr, resultDeallocator, userData)
        true
    }

    catch(t: Throwable)
    {
        TpipeNative.setLastError(
            -1,
            "STRING_STRING callback result deallocator failed: ${t.message ?: t::class.simpleName}",
        )
        false
    }

    /**
     * Fire a contextual serializer provider with JSON metadata for the requested type-argument serializers.
     * The callback returns an existing serializer handle; the provider retains that serializer target through
     * the serializers module, so the caller must keep the returned serializer handle alive while the module is used.
     */
    fun fireSerializerProvider(token: Long, argumentsJson: String): Long
    {
        val entry = CallbackRegistry.lookup(token) ?: return 0L
        if(entry.kind != CallbackRegistry.CallbackKind.SERIALIZER_PROVIDER_CALLBACK) return 0L
        return try {
            val bytes = argumentsJson.toByteArray(Charsets.UTF_8)
            val raw = Arena.ofConfined().use { arena ->
                val seg = arena.allocateUtf8CString(bytes)
                invokeDowncall(
                    SERIALIZER_PROVIDER_DOWNCALL,
                    entry,
                    arrayOf(entry.userData, seg, bytes.size.toLong())
                ) as Long
            }

            liveCallbackHandle(raw, HandleKind.SERIALIZER)
        }

        catch(_: Throwable)
        {
            0L
        }
    }

    /**
     * Fire a two-string Boolean callback, preserving both non-null strings and
     * their byte lengths across the ABI boundary. Returns null when the token
     * is missing, has the wrong kind, or the downcall fails.
     */
    fun fireTwoStringBool(token: Long, first: String, second: String): Boolean?
    {
        val entry = CallbackRegistry.lookup(token) ?: return null
        if(entry.kind != CallbackRegistry.CallbackKind.TWO_STRING_BOOL_CALLBACK) return null
        return try {
            val firstBytes = first.toByteArray(Charsets.UTF_8)
            val secondBytes = second.toByteArray(Charsets.UTF_8)
            Arena.ofConfined().use { arena ->
                val firstSeg = arena.allocateUtf8CString(firstBytes)
                val secondSeg = arena.allocateUtf8CString(secondBytes)
                (invokeDowncall(
                    TWO_STRING_BOOL_DOWNCALL,
                    entry,
                    arrayOf(entry.userData, firstSeg, firstBytes.size.toLong(), secondSeg, secondBytes.size.toLong())
                ) as Int) != 0
            }
        }

        catch(_: Throwable)
        {
            null
        }
    }

    /** Fires a two-string void callback for resource-change notifications. */
    fun fireVoidTwoString(token: Long, first: String, second: String): Boolean
    {
        val entry = CallbackRegistry.lookup(token) ?: return false
        if(entry.kind != CallbackRegistry.CallbackKind.VOID_TWO_STRING_CALLBACK) return false
        return try {
            val firstBytes = first.toByteArray(Charsets.UTF_8)
            val secondBytes = second.toByteArray(Charsets.UTF_8)
            Arena.ofConfined().use { arena ->
                val firstSeg = arena.allocateUtf8CString(firstBytes)
                val secondSeg = arena.allocateUtf8CString(secondBytes)
                invokeDowncall(
                    VOID_TWO_STRING_DOWNCALL,
                    entry,
                    arrayOf(entry.userData, firstSeg, firstBytes.size.toLong(), secondSeg, secondBytes.size.toLong())
                )
            }

            true
        }

        catch(_: Throwable)
        {
            false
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
    fun fireVoidMmc(token: Long, mmc: com.TTT.Pipe.MultimodalContent?): Boolean
    {
        val entry = CallbackRegistry.lookup(token) ?: return false
        if(entry.kind != CallbackRegistry.CallbackKind.VOID_MMC_CALLBACK) return false
        return try {
            if(mmc == null)
            {
                invokeDowncall(VOID_MMC_DOWNCALL, entry, arrayOf(entry.userData, 0L))
            }

            else
            {
                val mmcHandle = HandleRegistry.allocate(HandleKind.CONTENT, mmc).raw
                try {
                    invokeDowncall(VOID_MMC_DOWNCALL, entry, arrayOf(entry.userData, mmcHandle))
                }

                finally {
                    HandleRegistry.releaseByRaw(mmcHandle)
                }
            }

            true
        }

        catch(t: Throwable)
        {
            false
        }
    }

    /**
     * Cycle 150: Fire a BOOL_MMC_CALLBACK. The C function takes a
     * MultimodalContent handle and returns 0 (false) or non-zero (true).
     * Returns null on kind-mismatch / exception / token-not-found.
     */
    fun fireBoolMmc(token: Long, mmc: com.TTT.Pipe.MultimodalContent?): Boolean?
    {
        val entry = CallbackRegistry.lookup(token) ?: return null
        if(entry.kind != CallbackRegistry.CallbackKind.BOOL_MMC_CALLBACK) return null
        return try {
            val mmcHandle: Long
            if(mmc == null)
            {
                mmcHandle = 0L
                val result = invokeDowncall(BOOL_MMC_DOWNCALL, entry, arrayOf(entry.userData, mmcHandle)) as Int
                return result != 0
            }

            else
            {
                mmcHandle = HandleRegistry.allocate(HandleKind.CONTENT, mmc).raw
            }

            try {
                val result = invokeDowncall(BOOL_MMC_DOWNCALL, entry, arrayOf(entry.userData, mmcHandle)) as Int
                result != 0
            }

            finally {
                HandleRegistry.releaseByRaw(mmcHandle)
            }
        }

        catch(t: Throwable)
        {
            null
        }
    }

    /**
     * Cycle 150: Fire a MMC_MMC_CALLBACK. The C function takes an input
     * MMC handle and returns a new MMC handle. The Kotlin side allocates
     * a handle for the input MMC, invokes the downcall, releases the
     * input, and returns the validated ABI handle selected by the callback.
     */
    fun fireMmcMmc(token: Long, mmc: com.TTT.Pipe.MultimodalContent?): Long
    {
        val entry = CallbackRegistry.lookup(token) ?: return 0L
        if(entry.kind != CallbackRegistry.CallbackKind.MMC_MMC_CALLBACK) return 0L
        return try {
            val mmcHandle: Long
            if(mmc == null)
            {
                mmcHandle = 0L
                val newPtr = invokeDowncall(MMC_MMC_DOWNCALL, entry, arrayOf(entry.userData, mmcHandle)) as Long
                return liveCallbackHandle(newPtr, HandleKind.CONTENT)
            }

            else
            {
                mmcHandle = HandleRegistry.allocate(HandleKind.CONTENT, mmc).raw
            }

            try {
                val newPtr = invokeDowncall(MMC_MMC_DOWNCALL, entry, arrayOf(entry.userData, mmcHandle)) as Long
                liveCallbackHandle(newPtr, HandleKind.CONTENT)
            }

            finally {
                HandleRegistry.releaseByRaw(mmcHandle)
            }
        }

        catch(t: Throwable)
        {
            0L
        }
    }

    /**
     * Cycle 151: Fire a MMC_MMC_MMC_CALLBACK for [com.TTT.Pipe.Pipe.onFailure].
     * The C function takes two MMC handles (original + processed) and
     * returns a new MMC handle (or 0 for pass-through). Returns 0L on
     * kind-mismatch / exception / token-not-found.
     */
    fun fireMmcMmcMmc(token: Long, original: com.TTT.Pipe.MultimodalContent?, processed: com.TTT.Pipe.MultimodalContent?): Long
    {
        val entry = CallbackRegistry.lookup(token) ?: return 0L
        if(entry.kind != CallbackRegistry.CallbackKind.MMC_MMC_MMC_CALLBACK) return 0L
        return try {
            val origHandle = original?.let { HandleRegistry.allocate(HandleKind.CONTENT, it).raw } ?: 0L
            val procHandle = processed?.let { HandleRegistry.allocate(HandleKind.CONTENT, it).raw } ?: 0L
            try {
                val newPtr = invokeDowncall(MMC_MMC_MMC_DOWNCALL, entry, arrayOf(entry.userData, origHandle, procHandle)) as Long
                liveCallbackHandle(newPtr, HandleKind.CONTENT)
            }

            finally {
                if(origHandle != 0L) HandleRegistry.releaseByRaw(origHandle)
                if(procHandle != 0L) HandleRegistry.releaseByRaw(procHandle)
            }
        }

        catch(t: Throwable)
        {
            0L
        }
    }

    /**
     * Cycle 151: Fire a MMC_STRING_VOID_CALLBACK for
     * [com.TTT.Pipe.Pipe.reasoningCaptureFunction]. Returns true on success.
     */
    fun fireMmcStringVoid(token: Long, mmc: com.TTT.Pipe.MultimodalContent?, text: String?): Boolean
    {
        val entry = CallbackRegistry.lookup(token) ?: return false
        if(entry.kind != CallbackRegistry.CallbackKind.MMC_STRING_VOID_CALLBACK) return false
        return try {
            val mmcHandle = mmc?.let { HandleRegistry.allocate(HandleKind.CONTENT, it).raw } ?: 0L
            try {
                if(text == null)
                {
                    invokeDowncall(MMC_STRING_VOID_DOWNCALL, entry, arrayOf(entry.userData, mmcHandle, MemorySegment.NULL, 0L))
                }

                else
                {
                    val bytes = text.toByteArray(Charsets.UTF_8)
                    Arena.ofConfined().use { arena ->
                        val seg = arena.allocateUtf8CString(bytes)
                        invokeDowncall(MMC_STRING_VOID_DOWNCALL, entry, arrayOf(entry.userData, mmcHandle, seg, bytes.size.toLong()))
                    }
                }

                true
            }

            finally {
                if(mmcHandle != 0L) HandleRegistry.releaseByRaw(mmcHandle)
            }
        }

        catch(t: Throwable)
        {
            false
        }
    }

    /**
     * Fire the Throwable-preserving exception callback. The C callback receives
     * a temporary CONTENT handle and a temporary THROWABLE handle. Both handles
     * remain valid until this function returns; the callback must not retain
     * either raw value without copying any required data or taking an explicit
     * retained child handle (for example, the Throwable cause).
     */
    fun fireThrowableMmc(
        token: Long,
        mmc: com.TTT.Pipe.MultimodalContent?,
        throwable: Throwable,
    ): Boolean
    {
        val entry = CallbackRegistry.lookup(token) ?: return false
        if(entry.kind != CallbackRegistry.CallbackKind.THROWABLE_MMC_VOID_CALLBACK) return false
        val throwableHandle = HandleRegistry.allocate(HandleKind.THROWABLE, throwable).raw
        if(throwableHandle == 0L) return false
        val mmcHandle = mmc?.let { HandleRegistry.allocate(HandleKind.CONTENT, it).raw } ?: 0L
        if(mmc != null && mmcHandle == 0L)
        {
            HandleRegistry.releaseByRaw(throwableHandle)
            return false
        }

        return try {
            invokeDowncall(
                THROWABLE_MMC_VOID_DOWNCALL,
                entry,
                arrayOf(entry.userData, mmcHandle, throwableHandle),
            )
            true
        }

        catch(_: Throwable)
        {
            false
        }

        finally {
            if(mmcHandle != 0L) HandleRegistry.releaseByRaw(mmcHandle)
            HandleRegistry.releaseByRaw(throwableHandle)
        }
    }

    /**
     * Cycle 151: Fire a BOOL_INT_VOID_CALLBACK for
     * [com.TTT.Pipe.Pipe.onContextTruncated]. Returns true on success.
     */
    fun fireBoolIntVoid(token: Long, wasTruncated: Boolean, remainingFreeSpace: Int): Boolean
    {
        val entry = CallbackRegistry.lookup(token) ?: return false
        if(entry.kind != CallbackRegistry.CallbackKind.BOOL_INT_VOID_CALLBACK) return false
        return try {
            invokeDowncall(BOOL_INT_VOID_DOWNCALL, entry, arrayOf(entry.userData, if(wasTruncated) 1 else 0, remainingFreeSpace))
            true
        }

        catch(t: Throwable)
        {
            false
        }
    }

    /**
     * Cycle 151: Fire a HANDLE_MMC_HANDLE_CALLBACK for
     * [com.TTT.Pipe.Pipe.preValidationFunction] and
     * [com.TTT.Pipe.Pipe.preValidationMiniBankFunction]. The C function
     * takes the input handle and an MMC handle, returns a validated new
     * handle (or the same one).
     */
    fun fireHandleMmcHandle(token: Long, inputHandle: Long, mmc: com.TTT.Pipe.MultimodalContent?): Long
    {
        val entry = CallbackRegistry.lookup(token) ?: return 0L
        if(entry.kind != CallbackRegistry.CallbackKind.HANDLE_MMC_HANDLE_CALLBACK) return 0L
        val expectedKind = HandleRegistry.lookup(TpipeHandle.fromRaw(inputHandle))?.kind ?: return 0L
        return try {
            val mmcHandle = mmc?.let { HandleRegistry.allocate(HandleKind.CONTENT, it).raw } ?: 0L
            try {
                val newPtr = invokeDowncall(HANDLE_MMC_HANDLE_DOWNCALL, entry, arrayOf(entry.userData, inputHandle, mmcHandle)) as Long
                liveCallbackHandle(newPtr, expectedKind)
            }

            finally {
                if(mmcHandle != 0L) HandleRegistry.releaseByRaw(mmcHandle)
            }
        }

        catch(t: Throwable)
        {
            0L
        }
    }

    /**
     * Cycle 151: Fire a HANDLE_MMC_BOOL_CALLBACK for
     * [com.TTT.Pipe.Pipe.pipeRetryFunction]. Returns null on kind-mismatch
     * / exception / token-not-found.
     */
    fun fireHandleMmcBool(token: Long, inputHandle: Long, mmc: com.TTT.Pipe.MultimodalContent?): Boolean?
    {
        val entry = CallbackRegistry.lookup(token) ?: return null
        if(entry.kind != CallbackRegistry.CallbackKind.HANDLE_MMC_BOOL_CALLBACK) return null
        return try {
            val mmcHandle = mmc?.let { HandleRegistry.allocate(HandleKind.CONTENT, it).raw } ?: 0L
            try {
                val result = invokeDowncall(HANDLE_MMC_BOOL_DOWNCALL, entry, arrayOf(entry.userData, inputHandle, mmcHandle)) as Int
                result != 0
            }

            finally {
                if(mmcHandle != 0L) HandleRegistry.releaseByRaw(mmcHandle)
            }
        }

        catch(t: Throwable)
        {
            null
        }
    }

    /**
     * Fire a callback that receives two temporary opaque handles and returns a
     * nullable UTF-8 rejection string. The returned C string is copied without
     * taking ownership across the host/native allocator boundary.
     */
    fun fireHandleHandleString(token: Long, firstHandle: Long, secondHandle: Long): String?
    {
        return fireHandleHandleString(token, firstHandle, secondHandle, ::readNullTerminatedString)
    }

    /** Testable copy boundary; the supplied reader still runs under the callback's registration lease. */
    internal fun fireHandleHandleString(
        token: Long,
        firstHandle: Long,
        secondHandle: Long,
        copyResult: (Long) -> String?,
    ): String?
    {
        val entry = CallbackRegistry.lookup(token) ?: return null
        if(entry.kind != CallbackRegistry.CallbackKind.HANDLE_HANDLE_STRING_CALLBACK) return null
        return try {
            withCallbackInvocation(entry) {
                val resultPtr = (invokeDowncall(
                    HANDLE_HANDLE_STRING_DOWNCALL,
                    entry,
                    arrayOf(entry.userData, firstHandle, secondHandle),
                ) as MemorySegment).address()
                copyResult(resultPtr)
            }
        }

        catch(_: Throwable)
        {
            null
        }
    }

    /**
     * Cycle 152: Fire a HANDLE_MMC_VOID_CALLBACK for Pipeline
     * pause/resume/completion callbacks. Returns true on success.
     */
    fun fireHandleMmcVoid(token: Long, inputHandle: Long, mmc: com.TTT.Pipe.MultimodalContent?): Boolean
    {
        val entry = CallbackRegistry.lookup(token) ?: return false
        if(entry.kind != CallbackRegistry.CallbackKind.HANDLE_MMC_VOID_CALLBACK) return false
        return try {
            val mmcHandle = mmc?.let { HandleRegistry.allocate(HandleKind.CONTENT, it).raw } ?: 0L
            try {
                invokeDowncall(HANDLE_MMC_VOID_DOWNCALL, entry, arrayOf(entry.userData, inputHandle, mmcHandle))
                true
            }

            finally {
                if(mmcHandle != 0L) HandleRegistry.releaseByRaw(mmcHandle)
            }
        }

        catch(t: Throwable)
        {
            false
        }
    }

    /**
     * Cycle 152: Fire a HANDLE_HANDLE_MMC_VOID_CALLBACK for
     * [com.TTT.Pipeline.Pipeline.preValidationFunction] which takes a
     * ContextWindow + MiniBank + MMC. Returns true on success.
     */
    fun fireHandleHandleMmcVoid(token: Long, h1: Long, h2: Long, mmc: com.TTT.Pipe.MultimodalContent?): Boolean
    {
        val entry = CallbackRegistry.lookup(token) ?: return false
        if(entry.kind != CallbackRegistry.CallbackKind.HANDLE_HANDLE_MMC_VOID_CALLBACK) return false
        return try {
            val mmcHandle = mmc?.let { HandleRegistry.allocate(HandleKind.CONTENT, it).raw } ?: 0L
            try {
                invokeDowncall(HANDLE_HANDLE_MMC_VOID_DOWNCALL, entry, arrayOf(entry.userData, h1, h2, mmcHandle))
                true
            }

            finally {
                if(mmcHandle != 0L) HandleRegistry.releaseByRaw(mmcHandle)
            }
        }

        catch(t: Throwable)
        {
            false
        }
    }

    /**
     * Cycle 161: Fire a HANDLE_VOID_CALLBACK for
     * [com.TTT.Pipeline.Splitter.onSplitterFinish] which takes a Splitter
     * handle and returns Unit. Returns true on success, false on
     * kind-mismatch / exception / token-not-found.
     */
    fun fireHandleVoid(token: Long, inputHandle: Long): Boolean
    {
        val entry = CallbackRegistry.lookup(token) ?: return false
        if(entry.kind != CallbackRegistry.CallbackKind.HANDLE_VOID_CALLBACK) return false
        return try {
            invokeDowncall(HANDLE_VOID_DOWNCALL, entry, arrayOf(entry.userData, inputHandle))
            true
        }

        catch(t: Throwable)
        {
            false
        }
    }

    /**
     * Cycle 168: Fire a INT_STRING_BOOL_CALLBACK for
     * [com.TTT.Pipeline.PumpStation.revealWhen] which takes a task
     * state ordinal and a JSON-encoded context map, returns Boolean.
     * Returns null on kind-mismatch / exception / token-not-found.
     */
    fun fireIntStringBool(token: Long, taskStateOrdinal: Int, contextJson: String?): Boolean?
    {
        val entry = CallbackRegistry.lookup(token) ?: return null
        if(entry.kind != CallbackRegistry.CallbackKind.INT_STRING_BOOL_CALLBACK) return null
        return try {
            if(contextJson == null)
            {
                val result = invokeDowncall(INT_STRING_BOOL_DOWNCALL, entry, arrayOf(entry.userData, taskStateOrdinal, MemorySegment.NULL, 0L)) as Int
                result != 0
            }

            else
            {
                val bytes = contextJson.toByteArray(Charsets.UTF_8)
                Arena.ofConfined().use { arena ->
                    val seg = arena.allocateUtf8CString(bytes)
                    val result = invokeDowncall(INT_STRING_BOOL_DOWNCALL, entry, arrayOf(entry.userData, taskStateOrdinal, seg, bytes.size.toLong())) as Int
                    result != 0
                }
            }
        }

        catch(t: Throwable)
        {
            null
        }
    }

    /**
     * Cycle 154: Fire a MMC_HANDLE_BOOL_CALLBACK for
     * [com.TTT.Pipeline.Manifold.manifoldInitFunctionRef]. Returns null
     * on kind-mismatch / exception / token-not-found.
     */
    fun fireMmcHandleBool(token: Long, mmc: com.TTT.Pipe.MultimodalContent?, manifoldHandle: Long): Boolean?
    {
        val entry = CallbackRegistry.lookup(token) ?: return null
        if(entry.kind != CallbackRegistry.CallbackKind.MMC_HANDLE_BOOL_CALLBACK) return null
        return try {
            val mmcHandle = mmc?.let { HandleRegistry.allocate(HandleKind.CONTENT, it).raw } ?: 0L
            try {
                val result = invokeDowncall(MMC_HANDLE_BOOL_DOWNCALL, entry, arrayOf(entry.userData, mmcHandle, manifoldHandle)) as Int
                result != 0
            }

            finally {
                if(mmcHandle != 0L) HandleRegistry.releaseByRaw(mmcHandle)
            }
        }

        catch(t: Throwable)
        {
            null
        }
    }

    /**
     * Cycle 154: Fire a MMC_HANDLE_HANDLE_BOOL_CALLBACK for
     * [com.TTT.Pipeline.Manifold.workerValidatorFunction] and
     * [com.TTT.Pipeline.Manifold.failureFunction]. Returns null on
     * kind-mismatch / exception / token-not-found.
     */
    fun fireMmcHandleHandleBool(token: Long, mmc: com.TTT.Pipe.MultimodalContent?, agentHandle: Long, manifoldHandle: Long): Boolean?
    {
        val entry = CallbackRegistry.lookup(token) ?: return null
        if(entry.kind != CallbackRegistry.CallbackKind.MMC_HANDLE_HANDLE_BOOL_CALLBACK) return null
        return try {
            val mmcHandle = mmc?.let { HandleRegistry.allocate(HandleKind.CONTENT, it).raw } ?: 0L
            try {
                val result = invokeDowncall(MMC_HANDLE_HANDLE_BOOL_DOWNCALL, entry, arrayOf(entry.userData, mmcHandle, agentHandle, manifoldHandle)) as Int
                result != 0
            }

            finally {
                if(mmcHandle != 0L) HandleRegistry.releaseByRaw(mmcHandle)
            }
        }

        catch(t: Throwable)
        {
            null
        }
    }
}
