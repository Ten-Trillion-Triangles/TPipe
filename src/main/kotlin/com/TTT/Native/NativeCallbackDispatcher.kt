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
}
