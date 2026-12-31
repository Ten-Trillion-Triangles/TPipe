package com.TTT.Native

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock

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
 * support. Setter APIs receive the registration token, but callback invocation
 * passes the registered opaque `user_data` as the first callback argument. A
 * host that wants the token there must explicitly register `user_data == token`.
 *
 * @see Abi/specs/graalvm-abi-callback-bridge.md
 */
object CallbackRegistry
{
    private val entries = ConcurrentHashMap<Long, CallbackEntry>()
    private val nextToken = AtomicLong(1) // 0 is the "null token" sentinel
    private val lifecycleLock = ReentrantLock()
    private val invocationsDrained = lifecycleLock.newCondition()
    private val activeInvocations = HashMap<Long, Int>()
    private val invocationsOnCurrentThread = ThreadLocal<MutableList<CallbackEntry>?>()
    private var clearing = false

    /** A lease that keeps a registered C function pointer alive through its downcall. */
    internal class InvocationLease internal constructor(
        internal val entry: CallbackEntry,
        private val owner: Thread,
    ) : AutoCloseable
    {
        private val closed = AtomicBoolean(false)

        override fun close()
        {
            check(Thread.currentThread() === owner) { "Callback invocation leases must close on their acquiring thread" }
            if(closed.compareAndSet(false, true))
            {
                finishInvocation(entry)
            }
        }
    }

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
        val userData: Long,
    )
    {
        /** Optional host deallocator for malloc-like string callback results. */
        var resultDeallocator: Long = 0L
            private set

        constructor(
            token: Long,
            kind: CallbackKind,
            function: Long,
            userData: Long,
            resultDeallocator: Long,
        ) : this(token, kind, function, userData)
        {
            this.resultDeallocator = resultDeallocator
        }
    }

    /** Discriminator for the callback signature. The C side passes one of these at register time. */
    enum class CallbackKind(val intValue: Int)
    {
        STREAMING_TEXT(1),         // void fn(uint64_t user_data, const char*, size_t)
        STREAMING_REASONING(2),    // same
        PIPE_COMPLETION(3),        // void fn(uint64_t user_data, tpipe_handle_t, tpipe_handle_t)
        PIPELINE_COMPLETION(4),    // same
        P2P_REQUEST(5),            // tpipe_handle_t fn(uint64_t user_data, tpipe_handle_t)
        VALIDATION(6),             // int32_t fn(uint64_t user_data, tpipe_handle_t)
        TRANSFORMATION(7),         // tpipe_handle_t fn(uint64_t user_data, tpipe_handle_t)
        BOOL_STRING_CALLBACK(8),   // int32_t fn(uint64_t user_data, const char*, size_t) — for (String) -> Boolean lambdas
        VOID_STRING_CALLBACK(9),   // void fn(uint64_t user_data, const char*, size_t) — for (String) -> Unit lambdas
        HANDLE_NOARGS_CALLBACK(10), // tpipe_handle_t fn(uint64_t user_data) — for () -> Handle lambdas (e.g. P2PRegistry.factory)
        STRING_STRING_CALLBACK(11), // const char* fn(uint64_t user_data, const char*, size_t) — malloc-owned result, freed by TPipe
        // Cycle 150: Lambdas that take a MultimodalContent (passed as a long
        // handle, valid only for the duration of the call). The C function
        // can read the content via TPipe_Pipe_* getters and, for the
        // MMC_MMC_CALLBACK kind, return a freshly-created content handle.
        VOID_MMC_CALLBACK(12),       // void fn(uint64_t user_data, long mmc_handle)
        BOOL_MMC_CALLBACK(13),       // int32_t fn(uint64_t user_data, long mmc_handle) — 0=false, non-zero=true
        MMC_MMC_CALLBACK(14),        // long fn(uint64_t user_data, long mmc_handle) — returns a new MMC handle
        // Cycle 151: Multi-arg lambdas.
        MMC_MMC_MMC_CALLBACK(15),    // long fn(uint64_t user_data, long original_mmc, long processed_mmc) — for (MMC, MMC) -> MMC
        MMC_STRING_VOID_CALLBACK(16),// void fn(uint64_t user_data, long mmc_handle, const char* text, size_t text_len) — for (MMC, String) -> Unit
        BOOL_INT_VOID_CALLBACK(17),  // void fn(uint64_t user_data, int32_t was_truncated, int32_t remaining_free_space) — for (Boolean, Int) -> Unit
        HANDLE_MMC_HANDLE_CALLBACK(18), // long fn(uint64_t user_data, long handle_in, long mmc_handle) — for (Handle, MMC?) -> Handle
        HANDLE_MMC_BOOL_CALLBACK(19),// int32_t fn(uint64_t user_data, long handle_in, long mmc_handle) — for (Handle, MMC) -> Boolean
        // Cycle 152: Pipeline lambda callbacks. HANDLE_MMC_VOID covers
        // (Handle, MMC) -> Unit lambdas (pauseCallback, pipeCompletionCallback,
        // pipelineCompletionCallBack, resumeCallback). HANDLE_HANDLE_MMC_VOID
        // covers the 3-handle preValidationFunction (CW, MiniBank, MMC) -> Unit.
        HANDLE_MMC_VOID_CALLBACK(20),         // void fn(uint64_t user_data, long handle, long mmc)
        HANDLE_HANDLE_MMC_VOID_CALLBACK(21), // void fn(uint64_t user_data, long h1, long h2, long mmc)
        // Cycle 154: Manifold lambda callbacks. contextTruncationFunction
        // and transformationFunction reuse existing kinds 12 (VOID_MMC) and
        // 14 (MMC_MMC). The two new kinds cover the multi-arg lambda
        // signatures.
        MMC_HANDLE_BOOL_CALLBACK(22),         // int32_t fn(uint64_t user_data, long mmc, long manifold_handle) — for (MMC, Manifold?) -> Boolean
        MMC_HANDLE_HANDLE_BOOL_CALLBACK(23),  // int32_t fn(uint64_t user_data, long mmc, long agent, long manifold) — for (MMC, P2PInterface, Manifold) -> Boolean
        // Cycle 161: Splitter lambda callbacks. onPipeLineFinish reuses
        // HANDLE_HANDLE_MMC_VOID_CALLBACK (kind 21). onSplitterFinish is
        // (Handle) -> Unit which has no existing kind.
        HANDLE_VOID_CALLBACK(24),             // void fn(uint64_t user_data, long handle) — for (Handle) -> Unit
        // Cycle 168: PumpStation.revealWhen lambda. The signature is
        // (PumpStationTaskState, MutableMap<String, Any>) -> Boolean.
        // The map is serialized as a JSON string on the Kotlin side
        // before being passed to the C function.
        INT_STRING_BOOL_CALLBACK(25),         // int32_t fn(uint64_t user_data, int32_t task_state_ordinal, const char* context_json, size_t context_len) — for (TaskState, Map) -> Boolean
        BOOL_NOARGS_CALLBACK(26),             // int32_t fn(uint64_t user_data) — for () -> Boolean lambdas
        STREAMING_COMPLETE(27),               // void fn(uint64_t user_data) — for stream completion callbacks
        TWO_STRING_BOOL_CALLBACK(28),         // int32_t fn(uint64_t user_data, const char*, size_t, const char*, size_t) — for (String, String) -> Boolean lambdas
        BPE_ENCODER_CALLBACK(29),             // int32_t fn(uint64_t user_data, const char*, size_t) — token count for Dictionary.BpeEncoder
        SERIALIZER_PROVIDER_CALLBACK(30),    // uint64_t fn(uint64_t user_data, const char*, size_t) — serializer handle for type-argument descriptors
        VOID_TWO_STRING_CALLBACK(31),        // void fn(uint64_t user_data, const char*, size_t, const char*, size_t)
        HANDLE_HANDLE_STRING_CALLBACK(32),   // const char* fn(uint64_t user_data, long, long) — for (Handle, Handle) -> String? lambdas
        // Native C uses tpipe_handle_t (uint64_t) for both handle arguments.
        THROWABLE_MMC_VOID_CALLBACK(33),     // void fn(uint64_t user_data, tpipe_handle_t mmc, tpipe_handle_t throwable)
        THROWABLE_STRING_VOID_CALLBACK(34),  // void fn(uint64_t user_data, long throwable, const char*, size_t)
        STRING_NOARGS_CALLBACK(35),          // const char* fn(uint64_t user_data) — for () -> String tasks
        STRING_CONTENT_CALLBACK(36),         // tpipe_handle_t fn(uint64_t user_data, const char*, size_t) — PCP return object
        STRING_HANDLE_STRING_CALLBACK(37),   // const char* fn(uint64_t user_data, const char* msg, size_t msg_len, tpipe_handle_t target)
        HANDLE_STRING_CALLBACK(38),          // const char* fn(uint64_t user_data, tpipe_handle_t target) — for (Handle) -> String? lambdas
        GENERIC(99);                // void fn(uint64_t user_data, void*, size_t)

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
    fun register(kind: CallbackKind, function: Long, userData: Long): Long =
        register(kind, function, userData, 0L)

    /**
     * Register a callback and, for STRING_STRING_CALLBACK, its result
     * deallocator. A zero deallocator selects the legacy libc free() path.
     */
    fun register(
        kind: CallbackKind,
        function: Long,
        userData: Long,
        resultDeallocator: Long,
    ): Long
    {
        if(function == 0L) return 0L
        if(resultDeallocator != 0L &&
            kind != CallbackKind.STRING_STRING_CALLBACK &&
            kind != CallbackKind.STRING_HANDLE_STRING_CALLBACK &&
            kind != CallbackKind.HANDLE_STRING_CALLBACK
        )
        {
            TpipeNative.setLastError(
                -5,
                "A result deallocator is valid only for STRING_STRING_CALLBACK, STRING_HANDLE_STRING_CALLBACK, or HANDLE_STRING_CALLBACK",
            )
            return 0L
        }

        val token = nextToken.getAndIncrement()
        val entry = CallbackEntry(token, kind, function, userData, resultDeallocator)
        lifecycleLock.lock()
        try {
            if(clearing)
            {
                TpipeNative.setLastError(-1, "Cannot register a callback while callback shutdown is draining")
                return 0L
            }

            entries[token] = entry
        }

        finally {
            lifecycleLock.unlock()
        }

        return token
    }

    /** Look up a callback by token. Returns null if not found. */
    fun lookup(token: Long): CallbackEntry?
    {
        if(token == 0L) return null
        return entries[token]
    }

    /**
     * Acquire a lease for a callback function pointer before a foreign downcall.
     * A null result means the registration was removed before invocation began.
     */
    internal fun acquire(entry: CallbackEntry): InvocationLease?
    {
        lifecycleLock.lock()
        try {
            val threadList = invocationsOnCurrentThread.get()
            val activeEntry = threadList?.lastOrNull { it === entry }
                ?: entries[entry.token]?.takeIf { it === entry }
                ?: return null
            activeInvocations[activeEntry.token] = (activeInvocations[activeEntry.token] ?: 0) + 1
            val list = threadList ?: mutableListOf<CallbackEntry>().also { invocationsOnCurrentThread.set(it) }
            list.add(activeEntry)
            return InvocationLease(activeEntry, Thread.currentThread())
        }

        finally {
            lifecycleLock.unlock()
        }
    }

    /** True when the current thread is synchronously executing a registered C callback. */
    internal fun isInvokingOnCurrentThread(): Boolean = !invocationsOnCurrentThread.get().isNullOrEmpty()

    /** True while shutdown has closed registration and is draining callbacks or native state. */
    internal fun isShutdownInProgress(): Boolean
    {
        lifecycleLock.lock()
        try {
            return clearing
        }

        finally {
            lifecycleLock.unlock()
        }
    }

    /**
     * Release a callback after preventing new invocations and waiting for any active
     * downcalls to drain. Releasing the callback currently on this thread, or waiting
     * for another active callback from inside a callback, returns false; the host can
     * retry after the active callback has returned. An unrelated inactive registration
     * can still be released reentrantly.
     */
    fun release(token: Long): Boolean
    {
        lifecycleLock.lock()
        try {
            val entry = entries[token] ?: return false
            val currentInvocations = invocationsOnCurrentThread.get().orEmpty()
            if(currentInvocations.any { it === entry }) return false
            if(currentInvocations.isNotEmpty() && (activeInvocations[token] ?: 0) > 0) return false
            if(!entries.remove(token, entry)) return false
            while((activeInvocations[token] ?: 0) > 0)
            {
                invocationsDrained.awaitUninterruptibly()
            }

            return true
        }

        finally {
            lifecycleLock.unlock()
        }
    }

    /** Number of live callbacks. Useful for diagnostics. */
    fun size(): Int = entries.size

    /**
     * Clear all callbacks. Called from [TpipeNative.shutdown]. Tokens issued
     * before this call are no longer valid.
     */
    internal fun beginShutdown(): Boolean
    {
        check(!isInvokingOnCurrentThread()) {
            "TPipe callback shutdown cannot run reentrantly from a native callback"
        }

        lifecycleLock.lock()
        try {
            if(clearing) return false
            clearing = true
            entries.clear()
            while(activeInvocations.isNotEmpty())
            {
                invocationsDrained.awaitUninterruptibly()
            }

            return true
        }

        finally {
            lifecycleLock.unlock()
        }
    }

    /** Reopen callback registration after all shutdown-owned native state has been torn down. */
    internal fun finishShutdown()
    {
        lifecycleLock.lock()
        try {
            check(clearing) { "Callback shutdown was not started" }
            clearing = false
            invocationsDrained.signalAll()
        }

        finally {
            lifecycleLock.unlock()
        }
    }

    fun clear()
    {
        check(beginShutdown()) { "Callback shutdown is already in progress" }
        finishShutdown()
        // Don't reset the token counter; the next register should hand out a token
        // strictly greater than any previously issued. This avoids a subtle bug
        // where a C side that captured a token before shutdown sees it accidentally
        // re-bound after re-init.
    }

    private fun finishInvocation(entry: CallbackEntry)
    {
        lifecycleLock.lock()
        try {
            val current = invocationsOnCurrentThread.get()
                ?: error("Callback invocation lease is not active on this thread")
            val localIndex = current.indexOfLast { it === entry }
            check(localIndex >= 0) { "Callback invocation lease is not active on this thread" }
            current.removeAt(localIndex)
            if(current.isEmpty()) invocationsOnCurrentThread.remove()

            val remaining = (activeInvocations[entry.token] ?: 0) - 1
            if(remaining <= 0) activeInvocations.remove(entry.token)
            else activeInvocations[entry.token] = remaining
            invocationsDrained.signalAll()
        }

        finally {
            lifecycleLock.unlock()
        }
    }

}
