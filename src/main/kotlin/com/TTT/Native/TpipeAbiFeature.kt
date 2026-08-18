package com.TTT.Native

/**
 * Source of truth for which ABI feature groups are compiled into the shared library.
 *
 * The Kotlin-side mirror of the generated [com.TTT.Native.TpipeAbiFeatures] Java class.
 * A Gradle task (`generateTpipeAbiBootstrap`) writes the Java class from the
 * `tpipeAbi { include(...) }` DSL; this file holds the same flags as Kotlin `const val`s
 * so the rest of the Kotlin code can read them with idiomatic syntax.
 *
 * The two MUST stay in sync. The build is responsible for ensuring that.
 *
 * @see Abi/specs/graalvm-abi-feature-toggles.md
 */
object TpipeAbiFeature {
    /** Lifecycle symbols (init, shutdown, version, capabilities, error). Always on. */
    const val CORE: Boolean = true

    /** Opaque handle type and the handle registry. Always on. */
    const val HANDLE: Boolean = true

    /** C function pointer / callback bridge. Always on. */
    const val CALLBACKS: Boolean = true

    /** TPipe_Pipe_* symbols. */
    const val PIPE: Boolean = true

    /** TPipe_Pipeline_* symbols. */
    const val PIPELINE: Boolean = true

    /** TPipe_Content_* and TPipe_Binary_* symbols. Cycle 2+. */
    const val CONTENT: Boolean = false

    /** TPipe_Context_* and TPipe_ContextWindow_* symbols. Cycle 2+. */
    const val CONTEXT: Boolean = false

    /** TPipe_ConverseHistory_* symbols. Cycle 2+. */
    const val CONVERSE: Boolean = false

    /** TPipe_Manifold_* symbols. Cycle 2+. */
    const val MANIFOLD: Boolean = false

    /** TPipe_Junction_* symbols. Cycle 2+. */
    const val JUNCTION: Boolean = false

    /** TPipe_DistributionGrid_* symbols. Cycle 2+. */
    const val DISTRIBUTION_GRID: Boolean = false

    /** TPipe_Splitter_* symbols. Cycle 2+. */
    const val SPLITTER: Boolean = false

    /** TPipe_Connector_* symbols. Cycle 2+. */
    const val CONNECTOR: Boolean = false

    /** TPipe_P2P_* symbols. Cycle 2+. */
    const val P2P: Boolean = true

    /** TPipe_MemoryServer_* and TPipe_MemoryClient_* symbols. Cycle 2+. */
    const val MEMORY: Boolean = false

    /** TPipe_TPipeConfig_* symbols. Cycle 2+. */
    const val PIPE_CONFIG: Boolean = false

    /** TPipe_TruncationPreview_* symbols. Cycle 2+. */
    const val TRUNCATION: Boolean = false

    /** TPipe_Trace_* symbols. Cycle 2+. */
    const val TRACING: Boolean = false

    /** TPipe_ReasoningRound_* symbols. Cycle 2+. */
    const val REASONING: Boolean = false

    /** Custom envelope for cross-process DistributionGrid handoff. Cycle 3+. */
    const val DISTRIBUTION_GRID_ENVELOPE: Boolean = false

    /**
     * TPipe_Pcp* symbols (PcpRegistry, PcpThreadPool, executors). Cycle 17+.
     */
    const val PCP: Boolean = true

    /**
     * Returns the list of feature groups currently enabled, as a stable lowercase identifier.
     * Used to populate the `featureGroups` field of the capability manifest.
     */
    fun enabledGroups(): List<String> = buildList {
        if (CORE) add("core")
        if (HANDLE) add("handle")
        if (CALLBACKS) add("callbacks")
        if (PIPE) add("pipe")
        if (PIPELINE) add("pipeline")
        if (CONTENT) add("content")
        if (CONTEXT) add("context")
        if (CONVERSE) add("converse")
        if (MANIFOLD) add("manifold")
        if (JUNCTION) add("junction")
        if (DISTRIBUTION_GRID) add("distribution_grid")
        if (SPLITTER) add("splitter")
        if (CONNECTOR) add("connector")
        if (P2P) add("p2p")
        if (MEMORY) add("memory")
        if (PIPE_CONFIG) add("pipe_config")
        if (TRUNCATION) add("truncation")
        if (TRACING) add("tracing")
        if (REASONING) add("reasoning")
        if (DISTRIBUTION_GRID_ENVELOPE) add("distribution_grid_envelope")
    }
}
