package Defaults.providers

import Defaults.CodexConfiguration
import Defaults.ManifoldDefaults
import codexPipe.CodexPipes
import codexPipe.auth.CodexAuthManager
import codexPipe.auth.CodexCredentialStore
import codexPipe.auth.FileCodexCredentialStore
import com.TTT.Pipeline.Manifold
import com.TTT.Pipeline.Pipeline
import genericOpenAIPipe.GenericOpenAIPipe
import java.nio.file.Paths

/** Provider target and its shared OAuth owner, exposed only to the native bridge. */
internal data class ManagedCodexValue<T>(
    val value: T,
    val authManager: CodexAuthManager,
)

/** Internal factory for Codex OAuth-backed GenericOpenAI pipes. */
internal object CodexDefaults
{
    /** Invoke the Codex module's internal Native Image cleanup hook without widening its Kotlin API. */
    internal fun closeAuthManagerForNativeAbi(authManager: CodexAuthManager)
    {
        try {
            authManager.javaClass.getMethod("closeForNativeAbi").invoke(authManager)
        }

        catch(e: java.lang.reflect.InvocationTargetException)
        {
            throw (e.targetException ?: e)
        }
    }

    /** Creates a Manifold whose manager pipes share one OAuth manager. */
    fun createManifold(config: CodexConfiguration): Manifold
    {
        return createManagedManifoldForNativeAbi(config).value
    }

    /** Creates a Manifold and preserves its OAuth manager for native lifecycle ownership. */
    @JvmName("createManagedManifoldForNativeAbi")
    internal fun createManagedManifoldForNativeAbi(config: CodexConfiguration): ManagedCodexValue<Manifold>
    {
        val managedPipeline = createManagedManagerPipelineForNativeAbi(config)
        return try {
            val manifold = Manifold().apply {
                setManagerPipeline(managedPipeline.value)
                ManifoldDefaults.applyManifoldMemoryConfiguration(this, config.manifoldMemory)
            }

            ManagedCodexValue(manifold, managedPipeline.authManager)
        }

        catch(t: Throwable)
        {
            runCatching { closeAuthManagerForNativeAbi(managedPipeline.authManager) }
                .onFailure { closeErr -> t.addSuppressed(closeErr) }
            throw t
        }
    }

    /** Builds the selected-main manager pipeline and retains its shared OAuth owner for the ABI. */
    @JvmName("createManagedManagerPipelineForNativeAbi")
    internal fun createManagedManagerPipelineForNativeAbi(
        config: CodexConfiguration,
    ): ManagedCodexValue<Pipeline>
    {
        val authManager = createAuthManager(config)
        return try {
            val pipeline = createManagerPipeline(config, authManager)
            ManifoldDefaults.assignManagerPipelineDefaults(pipeline, config.manifoldMemory)
            ManagedCodexValue(pipeline, authManager)
        }

        catch(t: Throwable)
        {
            runCatching { closeAuthManagerForNativeAbi(authManager) }
                .onFailure { closeErr -> t.addSuppressed(closeErr) }
            throw t
        }
    }

    /** Creates a manager pipeline with one shared auth manager across all pipes. */
    fun createManagerPipeline(config: CodexConfiguration): Pipeline
    {
        val authManager = createAuthManager(config)
        return try {
            createManagerPipeline(config, authManager)
        }

        catch(t: Throwable)
        {
            runCatching { closeAuthManagerForNativeAbi(authManager) }
                .onFailure { closeErr -> t.addSuppressed(closeErr) }
            throw t
        }
    }

    private fun createManagerPipeline(
        config: CodexConfiguration,
        authManager: CodexAuthManager,
    ): Pipeline
    {
        return Pipeline().apply {
            repeat(config.pipeCount) { add(createCodexPipe(config, authManager)) }
        }
    }

    /** Creates one worker pipe with its own manager when no pipeline is shared. */
    fun createWorkerPipe(config: CodexConfiguration): GenericOpenAIPipe =
        createCodexPipe(config, createAuthManager(config))

    /** Builds a manager from the configured TPipe-owned and optional CLI paths. */
    internal fun createAuthManager(config: CodexConfiguration): CodexAuthManager
    {
        val store: CodexCredentialStore = config.credentialStorePath
            ?.takeIf { it.isNotBlank() }
            ?.let { FileCodexCredentialStore(Paths.get(it)) }
            ?: FileCodexCredentialStore()
        val cliPath = config.cliAuthFile
            ?.takeIf { it.isNotBlank() }
            ?.let { Paths.get(it) }
            ?: codexPipe.auth.CodexPaths.codexCliAuthFile()
        return CodexAuthManager(
            credentialStore = store,
            importCodexCliCredentialsIfMissing = config.importCodexCliCredentialsIfMissing,
            cliAuthFile = cliPath,
        )
    }

    /** Creates a configured Codex pipe using the supplied shared auth manager. */
    internal fun createCodexPipe(
        config: CodexConfiguration,
        authManager: CodexAuthManager,
    ): GenericOpenAIPipe = CodexPipes.create(config.model, authManager)
}
