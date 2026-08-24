package com.TTT.Native

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * The callback registry: maps stable 64-bit tokens (handed out to the C side) to
 * C function pointers + opaque user-data.
 *
 * The C side calls [register] to get a token. The C side then passes the token to
 * TPipe APIs that take a callback (e.g. `TPipe_Pipe_setStreamingCallback`). TPipe's
 * internal code, when it would normally fire a Kotlin lambda, instead looks up the
 * token here and calls the C function pointer through JNI.
 *
 * The token is the only thing either side ever holds. The C side never gives the
 * JVM a raw function pointer; the JVM never holds a function pointer across an
 * API boundary. This sidesteps the JVM's lack of first-class function-pointer
 * support.
 *
 * @see Abi/specs/graalvm-abi-callback-bridge.md
 */
object CallbackRegistry {
    private val entries = ConcurrentHashMap<Long, CallbackEntry>()
    private val nextToken = AtomicLong(1) // 0 is the "null token" sentinel

    /**
     * One callback registration. `function` is the raw C function pointer as a `Long`
     * (a 64-bit value on all modern platforms; native-image runs on 64-bit only).
     * `userData` is the opaque value the host passed at registration; the C function
     * will receive it on every fire. `kind` discriminates the signature so the right
     * JNI shim can be called.
     */
    data class CallbackEntry(
        val token: Long,
        val kind: CallbackKind,
        val function: Long,
        val userData: Long
    )

    /** Discriminator for the callback signature. The C side passes one of these at register time. */
    enum class CallbackKind(val intValue: Int) {
        STREAMING_TEXT(1),         // void fn(uint64_t, const char*, size_t)
        STREAMING_REASONING(2),    // same
        PIPE_COMPLETION(3),        // void fn(uint64_t, tpipe_handle_t, tpipe_handle_t)
        PIPELINE_COMPLETION(4),    // same
        P2P_REQUEST(5),            // tpipe_handle_t fn(uint64_t, tpipe_handle_t)
        VALIDATION(6),             // int32_t fn(uint64_t, tpipe_handle_t)
        TRANSFORMATION(7),         // tpipe_handle_t fn(uint64_t, tpipe_handle_t)
        BOOL_STRING_CALLBACK(8),   // int32_t fn(uint64_t, const char*, size_t) — for (String) -> Boolean lambdas
        VOID_STRING_CALLBACK(9),   // void fn(uint64_t, const char*, size_t) — for (String) -> Unit lambdas
        HANDLE_NOARGS_CALLBACK(10), // tpipe_handle_t fn(uint64_t) — for () -> Handle lambdas (e.g. P2PRegistry.factory)
        STRING_STRING_CALLBACK(11), // const char* fn(uint64_t, const char*, size_t) — for (String) -> String lambdas (caller frees the result)
        // Cycle 150: Lambdas that take a MultimodalContent (passed as a long
        // handle, valid only for the duration of the call). The C function
        // can read the content via TPipe_Pipe_* getters and, for the
        // MMC_MMC_CALLBACK kind, return a freshly-created content handle.
        VOID_MMC_CALLBACK(12),       // void fn(uint64_t token, long mmc_handle)
        BOOL_MMC_CALLBACK(13),       // int32_t fn(uint64_t token, long mmc_handle) — 0=false, non-zero=true
        MMC_MMC_CALLBACK(14),        // long fn(uint64_t token, long mmc_handle) — returns a new MMC handle
        // Cycle 151: Multi-arg lambdas.
        MMC_MMC_MMC_CALLBACK(15),    // long fn(uint64_t token, long original_mmc, long processed_mmc) — for (MMC, MMC) -> MMC
        MMC_STRING_VOID_CALLBACK(16),// void fn(uint64_t token, long mmc_handle, const char* text, size_t text_len) — for (MMC, String) -> Unit
        BOOL_INT_VOID_CALLBACK(17),  // void fn(uint64_t token, int32_t was_truncated, int32_t remaining_free_space) — for (Boolean, Int) -> Unit
        HANDLE_MMC_HANDLE_CALLBACK(18), // long fn(uint64_t token, long handle_in, long mmc_handle) — for (Handle, MMC?) -> Handle
        HANDLE_MMC_BOOL_CALLBACK(19),// int32_t fn(uint64_t token, long handle_in, long mmc_handle) — for (Handle, MMC) -> Boolean
        // Cycle 152: Pipeline lambda callbacks. HANDLE_MMC_VOID covers
        // (Handle, MMC) -> Unit lambdas (pauseCallback, pipeCompletionCallback,
        // pipelineCompletionCallBack, resumeCallback). HANDLE_HANDLE_MMC_VOID
        // covers the 3-handle preValidationFunction (CW, MiniBank, MMC) -> Unit.
        HANDLE_MMC_VOID_CALLBACK(20),         // void fn(uint64_t, long handle, long mmc)
        HANDLE_HANDLE_MMC_VOID_CALLBACK(21), // void fn(uint64_t, long h1, long h2, long mmc)
        // Cycle 154: Manifold lambda callbacks. contextTruncationFunction
        // and transformationFunction reuse existing kinds 12 (VOID_MMC) and
        // 14 (MMC_MMC). The two new kinds cover the multi-arg lambda
        // signatures.
        MMC_HANDLE_BOOL_CALLBACK(22),         // int32_t fn(uint64_t, long mmc, long manifold_handle) — for (MMC, Manifold?) -> Boolean
        MMC_HANDLE_HANDLE_BOOL_CALLBACK(23),  // int32_t fn(uint64_t, long mmc, long agent, long manifold) — for (MMC, P2PInterface, Manifold) -> Boolean
        // Cycle 161: Splitter lambda callbacks. onPipeLineFinish reuses
        // HANDLE_HANDLE_MMC_VOID_CALLBACK (kind 21). onSplitterFinish is
        // (Handle) -> Unit which has no existing kind.
        HANDLE_VOID_CALLBACK(24),             // void fn(uint64_t, long handle) — for (Handle) -> Unit
        // Cycle 168: PumpStation.revealWhen lambda. The signature is
        // (PumpStationTaskState, MutableMap<String, Any>) -> Boolean.
        // The map is serialized as a JSON string on the Kotlin side
        // before being passed to the C function.
        INT_STRING_BOOL_CALLBACK(25),         // int32_t fn(uint64_t, int32_t task_state_ordinal, const char* context_json, size_t context_len) — for (TaskState, Map) -> Boolean
        GENERIC(99);                // void fn(uint64_t, void*, size_t)

        companion object {
            @JvmStatic
            fun fromInt(value: Int): CallbackKind =
                entries.firstOrNull { it.intValue == value } ?: GENERIC
        }
    }

    /**
     * Register a C function pointer. Returns the token (a non-zero `Long`) or 0
     * on failure (which only happens if the C function pointer is null).
     */
    fun register(kind: CallbackKind, function: Long, userData: Long): Long {
        if (function == 0L) return 0L
        val token = nextToken.getAndIncrement()
        entries[token] = CallbackEntry(token, kind, function, userData)
        return token
    }

    /** Look up a callback by token. Returns null if not found. */
    fun lookup(token: Long): CallbackEntry? {
        if (token == 0L) return null
        return entries[token]
    }

    /**
     * Release a callback. Returns true if the token was found and removed.
     * Safe to call from any thread.
     */
    fun release(token: Long): Boolean = entries.remove(token) != null

    /** Number of live callbacks. Useful for diagnostics. */
    fun size(): Int = entries.size

    /**
     * Clear all callbacks. Called from [TpipeNative.shutdown]. Tokens issued
     * before this call are no longer valid.
     */
    fun clear() {
        entries.clear()
        // Don't reset the token counter; the next register should hand out a token
        // strictly greater than any previously issued. This avoids a subtle bug
        // where a C side that captured a token before shutdown sees it accidentally
        // re-bound after re-init.
    }
}
