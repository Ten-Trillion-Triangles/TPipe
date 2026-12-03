package com.TTT.Native

import com.TTT.Pipe.Pipe
import com.TTT.P2P.P2PRegistry
import com.TTT.Pipeline.Pipeline
import com.TTT.Util.ProcessName
import com.TTT.Config.TPipeConfig
import com.TTT.Debug.PipeTracer
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty

/**
 * The native-side lifecycle singleton. Holds the init state, the capability manifest,
 * and coordinates the handle + callback registries.
 *
 * The C side never calls this class directly. The Java-side @CEntryPoint declarations
 * call into it. Keeping the entry point surface (Java) and the implementation surface
 * (Kotlin) separate lets the Java side stay minimal and lets the Kotlin side use
 * coroutines, value classes, and the rest of the language.
 */
/**
 * Deepest cause chain rendered by [TpipeNative.setLastError]. Native mode has no
 * stack trace to hand a C caller, so a runaway chain would produce an unbounded
 * error payload; wrapping an error report in more than this many layers is far
 * more likely to be a cycle than a genuine nesting depth.
 */
private const val MAX_FAILURE_SEGMENTS: Int = 12

/**
 * Native-side lifecycle singleton holding initialization state, capability manifests,
 * and coordinating the handle and callback registries for [TPipeBootstrap].
 */
object TpipeNative
{
    @Volatile private var initialized: Boolean = false
    @Volatile private var runtimeFinalized: Boolean = false
    @Volatile private var initTimestamp: Long = 0L

    /** Cached capability manifest for the current lifecycle/options state. */
    @Volatile private var cachedCapabilitiesJson: String? = null

    /** Cached ABI version string, computed once at init. */
    @Volatile private var abiVersion: String = "2.0.0"

    /** The TPipe library version baked into the .so. */
    @Volatile private var tpipeVersion: String = "1.0.0"

    /** Thread-local last error. The C side reads this via `TPipe_getLastError`. */
    private val lastError = ThreadLocal<ErrorInfo?>()

    /** Serializes init/shutdown/finalizeNative lifecycle transitions. */
    private val lifecycleLock = Any()

    /** The most recent init options. Used by the capability manifest. */
    @Volatile private var lastInitOptions: TpipeInitOptions? = null

    /** Loopback-only remote-memory server owned by the native lifecycle. */
    @Volatile private var remoteMemoryServer: EmbeddedServer<*, *>? = null

    /** Remote-memory flag value observed before the current ABI lifecycle changed it. */
    @Volatile private var nativeLifecyclePreviousRemoteMemory: Boolean? = null

    /** Provider targets retained after a failed cleanup so shutdown can retry safely. */
    private val pendingProviderCleanupLock = Any()
    private val pendingProviderCleanup = java.util.IdentityHashMap<Pipe, Throwable>()

    /** Whether the current thread is in the ABI-only settings application path. */
    internal fun isNativeAbiSettingsApplication(): Boolean = com.TTT.Pipe.NativeAbiSettingsScope.isActive()

    /**
     * Marks a native-ABI settings propagation while retaining the JVM copy contract.
     *
     * The ABI decoder creates one [com.TTT.Structs.PipeSettings] for a request, but recursive propagation can apply
     * that object to several leaves. [com.TTT.Pipe.Pipe.applyPipeSettings] therefore uses generated serialization to
     * detach a copy for each leaf in this scope, avoiding Kotlin reflection while preventing nested mutable state
     * from being shared. Ordinary JVM callers remain on the original reflection-based deepCopy() implementation.
     */
    internal fun <T> withNativeAbiSettingsApplication(block: () -> T): T =
        com.TTT.Pipe.NativeAbiSettingsScope.withActive(block)

    /** Retain a provider target when ABI resource cleanup fails after handle release. */
    internal fun recordPendingProviderCleanup(pipe: Pipe, failure: Throwable)
    {
        synchronized(pendingProviderCleanupLock) {
            val previous = pendingProviderCleanup[pipe]
            if(previous == null)
            {
                pendingProviderCleanup[pipe] = failure
            }

            else if(previous !== failure)
            {
                previous.addSuppressed(failure)
            }
        }
    }

    /** Remove a provider target once its ABI-owned resources have been closed successfully. */
    private fun completePendingProviderCleanup(pipe: Pipe)
    {
        synchronized(pendingProviderCleanupLock) {
            pendingProviderCleanup.remove(pipe)
        }
    }

    /** Snapshot pending targets without holding the lock while cleanup runs. */
    private fun pendingProviderCleanupSnapshot(): List<Pipe> = synchronized(pendingProviderCleanupLock) {
        pendingProviderCleanup.keys.toList()
    }

    /** Check whether native finalization or a new lifecycle must remain blocked. */
    private fun hasPendingProviderCleanup(): Boolean = synchronized(pendingProviderCleanupLock) {
        pendingProviderCleanup.isNotEmpty()
    }

    /** Preserve every cleanup error while presenting the first as the ABI last error. */
    private fun combineProviderCleanupFailures(failures: List<Throwable>): Throwable?
    {
        val primary = failures.firstOrNull() ?: return null
        if(failures.size == 1) return primary
        val details = failures.joinToString("; ") { failure ->
            "${failure.javaClass.simpleName}: ${failure.message ?: "<no message>"}"
        }

        return RuntimeException("Provider cleanup failed for ${failures.size} pipe(s): $details", primary).apply {
            failures.drop(1).forEach { failure ->
                if(failure !== primary) addSuppressed(failure)
            }
        }
    }

    /** Retry resources whose handle was already invalidated after an earlier close timeout. */
    private fun retryPendingProviderCleanup(): Throwable?
    {
        val failures = mutableListOf<Throwable>()
        pendingProviderCleanupSnapshot().forEach { pipe ->
            val failure = NativeBridge.releaseProviderPipeResourcesForAbiShutdown(pipe)
            if(failure == null)
            {
                completePendingProviderCleanup(pipe)
            }

            else
            {
                recordPendingProviderCleanup(pipe, failure)
                failures += failure
            }
        }

        return combineProviderCleanupFailures(failures)
    }

    /**
     * Called from `TPipe_init`. Idempotent. Returns true on success, false on error.
     * On error, the thread-local last error is set.
     */
    fun init(options: TpipeInitOptions?): Boolean = synchronized(lifecycleLock) {
        if(runtimeFinalized)
        {
            setLastError(-103, "TPipe runtime has been finalized and cannot be reinitialized")
            return@synchronized false
        }

        if(CallbackRegistry.isShutdownInProgress())
        {
            setLastError(-103, "TPipe shutdown is still draining native callbacks")
            return@synchronized false
        }

        if(hasPendingProviderCleanup() ||
            (!initialized && NativeBridge.hasNativeOwnedCodexManagers()))
        {
            setLastError(-103, "TPipe has native provider resources awaiting cleanup; retry TPipe_shutdown before initialization")
            return@synchronized false
        }

        if(initialized)
        {
            setLastError(-9, "TPipe is already initialized")
            return@synchronized false
        }

        val effectiveOptions = options ?: TpipeInitOptions()
        if(effectiveOptions.structVersion != TpipeInitOptions.STRUCT_VERSION ||
            effectiveOptions.maxHandles !in 1L..(1L shl TpipeHandle.INDEX_BITS) ||
            effectiveOptions.maxStringLength <= 0L
        )
        {
            setLastError(-5, "TPipe_init received invalid options")
            return@synchronized false
        }

        val previousMaxHandles = HandleRegistry.configuredMaxHandles()
        val previousProcessName = ProcessName.snapshot()
        val previousRemoteMemory = TPipeConfig.remoteMemoryEnabled
        val previousTracing = PipeTracer.isEnabledForNativeRollback()
        val previousOptions = lastInitOptions
        try {
            nativeLifecyclePreviousRemoteMemory = previousRemoteMemory
            com.TTT.Context.ContextBank.resetNativeAbiRemoteHostingLifecycle()
            // Validate/configure the handle table before mutating any process-wide option.
            HandleRegistry.configure(effectiveOptions.maxHandles)
            ProcessName.set(effectiveOptions.processName)
            if(effectiveOptions.enableRemoteMemory)
            {
                TPipeConfig.remoteMemoryEnabled = true
            }

            if(effectiveOptions.enableTracing) PipeTracer.enable() else PipeTracer.disable()
            if(effectiveOptions.enableRemoteMemory) startRemoteMemoryServer()
            lastInitOptions = effectiveOptions
            initTimestamp = System.currentTimeMillis()
            cachedCapabilitiesJson = null
            initialized = true
            true
        }

        catch(t: Throwable)
        {
            if(remoteMemoryServer == null || !previousRemoteMemory) stopRemoteMemoryServer()
            HandleRegistry.configure(previousMaxHandles)
            previousProcessName?.let { ProcessName.set(it) }
            TPipeConfig.remoteMemoryEnabled = previousRemoteMemory
            nativeLifecyclePreviousRemoteMemory = null
            if(previousTracing) PipeTracer.enable() else PipeTracer.disable()
            lastInitOptions = previousOptions
            cachedCapabilitiesJson = null
            setLastError(
                if(t is IllegalArgumentException) -5 else -1,
                "TPipe_init failed: ${t.javaClass.simpleName}: ${t.message}"
            )
            false
        }
    }

    /** Start the in-process remote-memory HTTP surface for an ABI lifecycle. */
    private fun startRemoteMemoryServer()
    {
        if(remoteMemoryServer != null) return
        remoteMemoryServer = embeddedServer(
            Netty,
            port = remoteMemoryPort(),
            host = "127.0.0.1",
            module = com.TTT.module()
        ).start(wait = false)
    }

    /** Resolve the loopback remote-memory port from the host environment. */
    private fun remoteMemoryPort(): Int
    {
        val configured = System.getenv("TPIPE_HTTP_PORT")?.trim().orEmpty()
        if(configured.isEmpty()) return 8080
        return configured.toIntOrNull()?.takeIf { it in 1..65535 }
            ?: throw IllegalArgumentException("TPIPE_HTTP_PORT must be an integer between 1 and 65535")
    }

    /** Stop the in-process remote-memory HTTP surface, if enabled. */
    private fun stopRemoteMemoryServer()
    {
        remoteMemoryServer?.stop(1000, 2000)
        remoteMemoryServer = null
    }

    /** Returns whether the process-wide native runtime has entered its terminal state. */
    fun isRuntimeFinalized(): Boolean = runtimeFinalized

    /**
     * Called from `TPipe_shutdown`. Releases every live handle, clears the callback
     * registry, and resets the handle generation. If provider cleanup previously
     * timed out, an uninitialized shutdown retries those retained resources only.
     */
    fun shutdown(): Boolean
    {
        if(CallbackRegistry.isInvokingOnCurrentThread())
        {
            setLastError(-1, "TPipe_shutdown cannot run reentrantly from a native callback")
            return false
        }

        return synchronized(lifecycleLock) {
            val lifecycleWasInitialized = initialized
            if(!lifecycleWasInitialized && !hasPendingProviderCleanup() &&
                !NativeBridge.hasNativeOwnedCodexManagers())
            {
                setLastError(-8, "TPipe is not initialized")
                return@synchronized false
            }

            if(!CallbackRegistry.beginShutdown())
            {
                setLastError(-1, "TPipe callback shutdown is already in progress")
                return@synchronized false
            }

            HandleRegistry.beginShutdown()
            try {
            if(!lifecycleWasInitialized)
            {
                val retryFailures = buildList {
                    retryPendingProviderCleanup()?.let(::add)
                    addAll(NativeBridge.closeNativeOwnedCodexManagers())
                }

                combineProviderCleanupFailures(retryFailures)?.let {
                    setLastError(it)
                    return@synchronized false
                }

                lastError.remove()
                return@synchronized true
            }

            val providerCleanupFailures = mutableListOf<Throwable>()
            // The C callback token is host-owned and becomes invalid when callback
            // registrations are drained below. Remove only our adapter and retain
            // any JVM-installed process-wide backend.
            NativeBridge.clearContextPersistenceBackendCallbackBindings()
            // Stop only a refresh loop started through this ABI lifecycle. A JVM-owned
            // process-global refresh loop must survive native shutdown.
            P2PRegistry.stopTrustedRegistryAutoRefreshForNativeAbi()
            // Session callbacks are attached to JVM PumpStations and may otherwise
            // outlive the native handles that are invalidated by shutdown.
            NativeBridge.clearPumpStationSessionBindings()
            // Timeout tracking is also process-global and otherwise retains its dispatcher
            // scope even after each individual pipe timer has been stopped.
            val nativeOwnedPipes = java.util.Collections.newSetFromMap(
                java.util.IdentityHashMap<Pipe, Boolean>(),
            )
            nativeOwnedPipes.addAll(pendingProviderCleanupSnapshot())
            HandleRegistry.forEachLive { entry ->
                when(val target = entry.target) {
                    is Pipe -> nativeOwnedPipes += target
                    is Pipeline -> nativeOwnedPipes += target.getPipes()
                }
            }

            com.TTT.Pipe.PipeTimeoutManager.shutdownForPipes(nativeOwnedPipes)
            // GenericOpenAI owns a Ktor client that must be joined before the
            // native isolate tears down, even if the host skips explicit release.
            nativeOwnedPipes.forEach { pipe ->
                val failure = NativeBridge.releaseProviderPipeResourcesForAbiShutdown(pipe)
                if(failure == null)
                {
                    completePendingProviderCleanup(pipe)
                }

                else
                {
                    recordPendingProviderCleanup(pipe, failure)
                    providerCleanupFailures += failure
                }
            }
            // Codex OAuth managers are factory-owned native resources. Close them only after
            // provider pipes are drained, and never close JVM-created managers.
            providerCleanupFailures += NativeBridge.closeNativeOwnedCodexManagers()
            // Release every live handle.
            HandleRegistry.forEachLive { entry ->
                releaseUnderlying(entry.target)
            }

            NativeBridge.clearPumpStationEventObserverBindings()
            NativeBridge.clearPathOutputCaptureBindings()
            NativeBridge.clearPathExecutionFunctionBindings()
            NativeBridge.clearPipelineCallbackBindings()
            NativeBridge.clearPipeLambdaCallbackBindings()
            NativeBridge.clearManifoldCallbackBindings()
            NativeBridge.clearSplitterCallbackBindings()
            NativeBridge.clearJunctionMemoryPolicyCallbackBindings()
            NativeBridge.clearP2PAgentListingCallbackBindings()
            NativeBridge.clearP2PTrustedRegistrySourceCallbackBindings()
            NativeBridge.clearP2PRequirementsCallbackBindings()
            NativeBridge.clearStreamingManagerCallbackBindings()
            NativeBridge.clearDistributionGridCallbackBindings()
            NativeBridge.clearDistributionGridMemoryPolicyCallbackBindings()
            NativeBridge.clearProcessGlobalCallbackBindings()
            NativeBridge.clearP2PHostedPolicyCallbackBindings()
            NativeBridge.clearMemoryCallbackBindings()
            NativeBridge.clearContextBankCallbackBindings()
            NativeBridge.clearMcpResourceSubscriptionManagerCallbackBindings()
            NativeBridge.clearMcpServerSessionLifecycleBindings()
            NativeBridge.clearCallbackFunctionBindings()
            NativeBridge.clearHandleOwnedState()
            HandleRegistry.reset()
            NativeBridge.clearStreamingCallbackBindings()
            NativeBridge.clearP2PAgentListMutexOwners()
            val nativeContextRemoteMemory = com.TTT.Context.ContextBank.stopNativeAbiRemoteHosting()
            stopRemoteMemoryServer()
            com.TTT.Context.ContextBank.restoreNativeAbiRemoteMemory(
                nativeLifecyclePreviousEnabled = nativeLifecyclePreviousRemoteMemory,
                nativeContextPreviousEnabled = nativeContextRemoteMemory
            )
            nativeLifecyclePreviousRemoteMemory = null
            PipeTracer.disable()
            lastInitOptions = null
            initTimestamp = 0L
            cachedCapabilitiesJson = null
            initialized = false
            combineProviderCleanupFailures(providerCleanupFailures)?.let {
                setLastError(it)
                return@synchronized false
            }

            lastError.remove()
            true
        }

        catch(t: Throwable)
        {
            setLastError(-1, "TPipe_shutdown failed: ${t.javaClass.simpleName}: ${t.message}")
            false
        }

        finally {
            // Keep registrations blocked until handle/callback bindings and every other
            // shutdown-owned resource are fully torn down.
            HandleRegistry.finishShutdown()
            CallbackRegistry.finishShutdown()
        }
        }
    }

    /**
     * Permanently shuts down Kotlin's shared coroutine dispatchers before the host tears down
     * the GraalVM isolate. This is intentionally separate from [shutdown]: `shutdown()` is
     * reversible and must preserve the documented init/shutdown/re-init contract, while this
     * terminal operation is only valid after TPipe has been shut down and makes the native
     * process safe to unload or tear down after provider servers have created dispatcher workers.
     */
    @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
    fun finalizeNative(): Boolean = synchronized(lifecycleLock) {
        if(hasPendingProviderCleanup() || NativeBridge.hasNativeOwnedCodexManagers())
        {
            setLastError(-103, "TPipe provider resources are still awaiting cleanup; retry TPipe_shutdown before finalization")
            return@synchronized false
        }

        if(initialized)
        {
            setLastError(-103, "TPipe_finalize requires TPipe_shutdown first")
            return@synchronized false
        }

        if(runtimeFinalized) return@synchronized true
        try {
            kotlinx.coroutines.Dispatchers.shutdown()
            runtimeFinalized = true
            true
        }

        catch(t: Throwable)
        {
            setLastError(-1, "TPipe_finalize failed: ${t.javaClass.simpleName}: ${t.message}")
            false
        }
    }

    /**
     * Returns the cached capability manifest as a JSON string. The first call computes
     * it; subsequent calls return the cached value. The JSON includes the abi version,
     * tpipe version, build timestamp, host, enabled feature groups, the full symbol
     * list, and the implementation limits.
     */
    fun capabilitiesJson(): String
    {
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
    fun setLastError(code: Int, message: String)
    {
        val info = lastError.get() ?: ErrorInfo().also { lastError.set(it) }
        info.code = code
        info.message = message
        info.timestampMs = System.currentTimeMillis()
    }

    /**
     * Sets the most recent error from a thrown exception. Picks a sensible code
     * based on the exception type.
     *
     * A C caller has no stack trace, so the cause chain is the only evidence of
     * what actually ran that survives the ABI boundary. Reporting only the
     * outermost exception hides the real failure whenever the outermost is a
     * wrapper whose own message is empty — `InvocationTargetException` is the
     * common case, and a failed reflective dispatch through the bridge would
     * otherwise be reported as a bare `<no message>` with no way to localize
     * it. The whole chain is therefore rendered, as are suppressed failures,
     * which no ABI caller can reach at all once the catch block returns.
     *
     * @see [describeFailure]
     */
    fun setLastError(t: Throwable)
    {
        val code = when(t)
        {
            is com.TTT.Context.ContextAccessDeniedException -> -105
            is IllegalArgumentException -> -5
            is IllegalStateException -> -103
            is NullPointerException -> -3
            is OutOfMemoryError -> -6
            else -> -1
        }

        setLastError(code, describeFailure(t))
    }

    /**
     * Renders [failure] and its causal chain as one diagnostic line, for
     * example `IllegalStateException: start failed: IOException: no route`.
     *
     * Each distinct message is reported once: an exception that merely repeats
     * the text of something already rendered contributes nothing, which is what
     * keeps reflective wrappers from double-reporting their targets. Causation
     * cycles are broken by identity rather than by depth alone, and the walk
     * stops after [MAX_FAILURE_SEGMENTS] failures.
     */
    private fun describeFailure(failure: Throwable): String
    {
        val rendered = StringBuilder()
        val visited = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Throwable, Boolean>())
        var current: Throwable? = failure
        while(current != null && visited.size < MAX_FAILURE_SEGMENTS && visited.add(current))
        {
            appendFailureSegment(rendered, current.javaClass.simpleName, current.message)
            current.suppressed.forEach { suppressed ->
                if(visited.add(suppressed))
                {
                    appendFailureSegment(rendered, "suppressed ${suppressed.javaClass.simpleName}", suppressed.message)
                }
            }

            current = current.cause
        }

        return rendered.toString()
    }

    /**
     * Appends one `Class: detail` segment to [rendered], skipping it when the
     * same detail has already been reported by an earlier, more specific
     * failure.
     */
    private fun appendFailureSegment(rendered: StringBuilder, className: String, detail: String?)
    {
        val text = detail?.takeIf { it.isNotBlank() } ?: "<no message>"
        if(rendered.contains(text)) return
        if(rendered.isNotEmpty()) rendered.append(": ")
        rendered.append(className).append(": ").append(text)
    }

    /**
     * Returns the most recent error in the current thread as a JSON string. Returns
     * an empty string if no error has been set.
     */
    fun lastErrorJson(): String
    {
        val err = lastError.get() ?: return ""
        if(err.code == 0 && err.message.isEmpty()) return ""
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
    fun errorName(code: Int): String = when(code) {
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
        -105 -> "TPIPE_ERR_ACCESS_DENIED"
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
    fun resolveHandle(handle: TpipeHandle, expected: HandleKind): HandleRegistry.Entry?
    {
        val entry = HandleRegistry.lookup(handle)
        if(entry == null)
        {
            setLastError(-2, "Invalid or released handle: 0x${handle.raw.toString(16)}")
            return null
        }
        // Provider-specific handles wrap real Pipe subclasses. Base Pipe ABI
        // entrypoints must remain usable with those handles, just as the JVM
        // inherited API is usable on the provider instance; retain exact-kind
        // validation for every unrelated handle family.
        if(expected == HandleKind.PIPE && entry.target is Pipe) return entry
        if(expected == HandleKind.PIPELINE && entry.target is Pipeline) return entry
        if(entry.kind != expected)
        {
            setLastError(-2, "Wrong handle kind: expected $expected, got ${entry.kind}")
            return null
        }

        return entry
    }

    /** Helper for safely calling close()/dispose() on common TPipe types during shutdown. */
    private fun releaseUnderlying(target: Any)
    {
        try {
            when(target) {
                is Pipe -> {
                    // Pipe has no close() method; nothing to do. The handle
                    // registry entry is removed by the caller.
                }

                is Pipeline -> {
                    // Pipeline has no close() method; nothing to do.
                }
            }
        }

        catch(_: Throwable)
        {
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
        append(TpipeAbiSymbols.ENABLED_SYMBOLS.joinToString(",") { "\"${jsonEscape(it)}\"" })
        append("],\"limits\":{\"maxHandleCount\":")
        append(HandleRegistry.configuredMaxHandles())
        append(",\"maxStringLength\":")
        append(configuredMaxStringLength())
        append(",\"maxArrayLength\":1048576}}")
    }

    /** Maximum UTF-8 byte length returned by one ABI string-output operation. */
    @JvmName("configuredMaxStringLengthForAbi")
    internal fun configuredMaxStringLength(): Long = lastInitOptions?.maxStringLength ?: 16L * 1024L * 1024L

    private fun hostTriple(): String
    {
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
        for(ch in s)
        {
            when(ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                else -> if(ch.code < 0x20) append("\\u%04x".format(ch.code)) else append(ch)
            }
        }
    }

    /** Per-thread error info. */
    private class ErrorInfo
    {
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
)
{
    companion object {
        const val STRUCT_VERSION: Int = 1
    }
}
