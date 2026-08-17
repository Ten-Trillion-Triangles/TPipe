package com.TTT.Native

import com.TTT.Pipe.Pipe
import com.TTT.Pipeline.Pipeline
import com.TTT.Util.ProcessName

/**
 * The native-side lifecycle singleton. Holds the init state, the capability manifest,
 * and coordinates the handle + callback registries.
 *
 * The C side never calls this class directly. The Java-side @CEntryPoint declarations
 * call into it. Keeping the entry point surface (Java) and the implementation surface
 * (Kotlin) separate lets the Java side stay minimal and lets the Kotlin side use
 * coroutines, value classes, and the rest of the language.
 */
object TpipeNative {
    @Volatile private var initialized: Boolean = false
    @Volatile private var initTimestamp: Long = 0L

    /** Cached capability manifest, computed once on first call. */
    @Volatile private var cachedCapabilitiesJson: String? = null

    /** Cached ABI version string, computed once at init. */
    @Volatile private var abiVersion: String = "2.0.0"

    /** The TPipe library version baked into the .so. */
    @Volatile private var tpipeVersion: String = "1.0.0"

    /** Thread-local last error. The C side reads this via `TPipe_getLastError`. */
    private val lastError = ThreadLocal.withInitial { ErrorInfo() }

    /** The most recent init options. Used by the capability manifest. */
    @Volatile private var lastInitOptions: TpipeInitOptions? = null

    /**
     * Called from `TPipe_init`. Idempotent. Returns true on success, false on error.
     * On error, the thread-local last error is set.
     */
    fun init(options: TpipeInitOptions?): Boolean {
        if (initialized) {
            setLastError(-9, "TPipe is already initialized")
            return false
        }
        try {
            // Apply options.
            if (options != null) {
                ProcessName.set(options.processName)
                HandleRegistry.configure(options.maxHandles)
            } else {
                ProcessName.set("TPipe")
                HandleRegistry.configure(65536L)
            }
            initTimestamp = System.currentTimeMillis()
            initialized = true
            return true
        } catch (t: Throwable) {
            setLastError(-1, "TPipe_init failed: ${t.javaClass.simpleName}: ${t.message}")
            return false
        }
    }

    /**
     * Called from `TPipe_shutdown`. Releases every live handle, clears the callback
     * registry, and resets the handle generation. Idempotent in the sense that calling
     * it when not initialized is a no-op returning false with a NOT_INITIALIZED error.
     */
    fun shutdown(): Boolean {
        if (!initialized) {
            setLastError(-8, "TPipe is not initialized")
            return false
        }
        try {
            // Release every live handle.
            HandleRegistry.forEachLive { entry ->
                releaseUnderlying(entry.target)
            }
            HandleRegistry.reset()
            CallbackRegistry.clear()
            initialized = false
            return true
        } catch (t: Throwable) {
            setLastError(-1, "TPipe_shutdown failed: ${t.javaClass.simpleName}: ${t.message}")
            return false
        }
    }

    /**
     * Returns the cached capability manifest as a JSON string. The first call computes
     * it; subsequent calls return the cached value. The JSON includes the abi version,
     * tpipe version, build timestamp, host, enabled feature groups, the full symbol
     * list, and the implementation limits.
     */
    fun capabilitiesJson(): String {
        cachedCapabilitiesJson?.let { return it }
        val json = buildCapabilitiesJson()
        cachedCapabilitiesJson = json
        return json
    }

    /**
     * Returns the ABI spec version this build conforms to.
     */
    fun abiVersion(): String = abiVersion

    /**
     * Returns the TPipe library version this build contains.
     */
    fun tpipeVersion(): String = tpipeVersion

    /**
     * Returns true if [TpipeNative.init] has been called and [TpipeNative.shutdown]
     * has not been called since.
     */
    fun isInitialized(): Boolean = initialized

    /**
     * Sets the most recent error in the current thread. Called from the @CEntryPoint
     * shims when an exception is caught.
     */
    fun setLastError(code: Int, message: String) {
        lastError.get().also {
            it.code = code
            it.message = message
            it.timestampMs = System.currentTimeMillis()
        }
    }

    /**
     * Sets the most recent error from a thrown exception. Picks a sensible code
     * based on the exception type.
     */
    fun setLastError(t: Throwable) {
        val code = when (t) {
            is IllegalArgumentException -> -5
            is IllegalStateException -> -103
            is NullPointerException -> -3
            is OutOfMemoryError -> -6
            else -> -1
        }
        setLastError(code, "${t.javaClass.simpleName}: ${t.message ?: "<no message>"}")
    }

    /**
     * Returns the most recent error in the current thread as a JSON string. Returns
     * an empty string if no error has been set.
     */
    fun lastErrorJson(): String {
        val err = lastError.get()
        if (err.code == 0 && err.message.isEmpty()) return ""
        return buildString {
            append("{\"code\":")
            append(err.code)
            append(",\"message\":\"")
            append(jsonEscape(err.message))
            append("\",\"timestamp\":")
            append(err.timestampMs)
            append("}")
        }
    }

    /**
     * Returns the symbolic name for a TPipe error code (e.g. "TPIPE_ERR_NOT_INITIALIZED"
     * for -8). Returns "TPIPE_ERR_UNKNOWN" for codes not in the registry.
     */
    fun errorName(code: Int): String = when (code) {
        0 -> "TPIPE_OK"
        -1 -> "TPIPE_ERR_UNKNOWN"
        -2 -> "TPIPE_ERR_INVALID_HANDLE"
        -3 -> "TPIPE_ERR_NULL_ARGUMENT"
        -4 -> "TPIPE_ERR_BUFFER_TOO_SMALL"
        -5 -> "TPIPE_ERR_INVALID_ARGUMENT"
        -6 -> "TPIPE_ERR_OUT_OF_MEMORY"
        -7 -> "TPIPE_ERR_FEATURE_DISABLED"
        -8 -> "TPIPE_ERR_NOT_INITIALIZED"
        -9 -> "TPIPE_ERR_ALREADY_INITIALIZED"
        -100 -> "TPIPE_ERR_PROVIDER_ERROR"
        -101 -> "TPIPE_ERR_TIMEOUT"
        -102 -> "TPIPE_ERR_RATE_LIMITED"
        -103 -> "TPIPE_ERR_INVALID_STATE"
        -104 -> "TPIPE_ERR_NOT_SUPPORTED"
        -200 -> "TPIPE_ERR_PIPE_EXECUTION_FAILED"
        -201 -> "TPIPE_ERR_PIPELINE_EXECUTION_FAILED"
        -202 -> "TPIPE_ERR_CONTEXT_OVERFLOW"
        -203 -> "TPIPE_ERR_KILL_SWITCH_TRIPPED"
        -300 -> "TPIPE_ERR_PCP_SECURITY_VIOLATION"
        -301 -> "TPIPE_ERR_PCP_EXECUTION_FAILED"
        -400 -> "TPIPE_ERR_P2P_CONNECTION_FAILED"
        -401 -> "TPIPE_ERR_P2P_DISCOVERY_FAILED"
        -402 -> "TPIPE_ERR_P2P_AUTH_FAILED"
        else -> "TPIPE_ERR_UNKNOWN"
    }

    /**
     * Looks up a handle and asserts it is of the expected kind. Returns the entry on
     * success, or null on failure (with the thread-local last error set). The C-side
     * shims call this as the first line of every function.
     */
    fun resolveHandle(handle: TpipeHandle, expected: HandleKind): HandleRegistry.Entry? {
        val entry = HandleRegistry.lookup(handle)
        if (entry == null) {
            setLastError(-2, "Invalid or released handle: 0x${handle.raw.toString(16)}")
            return null
        }
        if (entry.kind != expected) {
            setLastError(-2, "Wrong handle kind: expected $expected, got ${entry.kind}")
            return null
        }
        return entry
    }

    /** Helper for safely calling close()/dispose() on common TPipe types during shutdown. */
    private fun releaseUnderlying(target: Any) {
        try {
            when (target) {
                is Pipe -> {
                    // Pipe has no close() method; nothing to do. The handle
                    // registry entry is removed by the caller.
                }
                is Pipeline -> {
                    // Pipeline has no close() method; nothing to do.
                }
            }
        } catch (_: Throwable) {
            // Swallow: shutdown should be best-effort. The last error from each
            // release attempt is not surfaced.
        }
    }

    private fun buildCapabilitiesJson(): String = buildString {
        append("{\"abiVersion\":\"")
        append(abiVersion)
        append("\",\"tpipeVersion\":\"")
        append(tpipeVersion)
        append("\",\"buildTimestamp\":\"")
        append(java.time.Instant.ofEpochMilli(initTimestamp).toString())
        append("\",\"host\":\"")
        append(hostTriple())
        append("\",\"featureGroups\":[")
        append(TpipeAbiFeature.enabledGroups().joinToString(",") { "\"$it\"" })
        append("],\"symbols\":[")
        // Cycle 1: hand-listed. Cycle 2: introspect the bootstrap class.
        append("\"TPipe_init\",")
        append("\"TPipe_shutdown\",")
        append("\"TPipe_isInitialized\",")
        append("\"TPipe_getVersion\",")
        append("\"TPipe_getCapabilities\",")
        append("\"TPipe_getLastError\",")
        append("\"TPipe_errorString\",")
        append("\"TPipe_RegisterLambda\",")
        append("\"TPipe_ReleaseLambda\",")
        append("\"TPipe_Pipe_create\",")
        append("\"TPipe_Pipe_release\",")
        append("\"TPipe_Pipe_setName\",")
        append("\"TPipe_Pipe_getName\",")
        append("\"TPipe_Pipe_setSystemPrompt\",")
        append("\"TPipe_Pipe_getSystemPrompt\",")
        append("\"TPipe_Pipe_setUserPrompt\",")
        append("\"TPipe_Pipe_execute\",")
        append("\"TPipe_Pipeline_create\",")
        append("\"TPipe_Pipeline_release\",")
        append("\"TPipe_Pipeline_setName\",")
        append("\"TPipe_Pipeline_getName\",")
        append("\"TPipe_Pipeline_add\",")
        append("\"TPipe_Pipeline_execute\",")
        append("\"TPipe_Pipeline_release\"")
        append("],\"limits\":{\"maxHandleCount\":")
        append(HandleRegistry.size()) // current; the configured max is also exposed in init
        append(",\"maxStringLength\":16777216,\"maxArrayLength\":1048576}}")
    }

    private fun hostTriple(): String {
        val os = System.getProperty("os.name") ?: "unknown"
        val arch = System.getProperty("os.arch") ?: "unknown"
        val osNorm = os.lowercase().let {
            when {
                it.contains("linux") -> "linux"
                it.contains("mac") || it.contains("darwin") -> "darwin"
                it.contains("windows") -> "windows"
                else -> it
            }
        }
        return "$osNorm-$arch"
    }

    private fun jsonEscape(s: String): String = buildString(s.length + 2) {
        for (ch in s) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                else -> if (ch.code < 0x20) append("\\u%04x".format(ch.code)) else append(ch)
            }
        }
    }

    /** Per-thread error info. */
    private class ErrorInfo {
        var code: Int = 0
        var message: String = ""
        var timestampMs: Long = 0L
    }
}

/**
 * The init options struct as the C side sees it. Mirrors `TPipe_InitOptions` from
 * `graalvm-abi-initialization.md`.
 */
data class TpipeInitOptions(
    val structVersion: Int = 1,
    val processName: String = "TPipe",
    val enableRemoteMemory: Boolean = false,
    val enableTracing: Boolean = false,
    val maxHandles: Long = 65536L,
    val maxStringLength: Long = 16L * 1024L * 1024L
) {
    companion object {
        const val STRUCT_VERSION: Int = 1
    }
}
