package com.TTT.Native

/**
 * Kotlin-facing mirror of the generated feature constants for the native ABI.
 *
 * The Kotlin-side mirror of the generated [com.TTT.Native.TpipeAbiFeatures] Java class.
 * The Gradle task `generateTpipeAbiBootstrap` writes `TpipeAbiFeatures.java` from the
 * `tpipeAbi { include(...) / exclude(...) }` DSL; these constants delegate to that
 * generated Java class so Kotlin and Java entrypoint gates cannot drift.
 *
 * The Java class is generated before Kotlin and Java compilation. The default selection
 * enables every group; core, handle, and callbacks are always required.
 *
 * @see Abi/specs/graalvm-abi-feature-toggles.md
 */
object TpipeAbiFeature {
    /** Lifecycle symbols (init, shutdown, version, capabilities, error). Always on. */
    const val CORE: Boolean = TpipeAbiFeatures.CORE

    /** Opaque handle type and the handle registry. Always on. */
    const val HANDLE: Boolean = TpipeAbiFeatures.HANDLE

    /** C function pointer / callback bridge. Always on. */
    const val CALLBACKS: Boolean = TpipeAbiFeatures.CALLBACKS

    /** TPipe_Pipe_* symbols. */
    const val PIPE: Boolean = TpipeAbiFeatures.PIPE

    /** TPipe_Pipeline_* symbols. */
    const val PIPELINE: Boolean = TpipeAbiFeatures.PIPELINE

    /** TPipe_Content_* and TPipe_Binary_* symbols. Cycle 2+. */
    const val CONTENT: Boolean = TpipeAbiFeatures.CONTENT

    /** ContextWindow and general Context APIs; ContextBank and ContextLock belong to MEMORY. */
    const val CONTEXT: Boolean = TpipeAbiFeatures.CONTEXT

    /** TPipe_ConverseHistory_* symbols. Cycle 2+. */
    const val CONVERSE: Boolean = TpipeAbiFeatures.CONVERSE

    /** TPipe_Manifold_* symbols. Cycle 2+. */
    const val MANIFOLD: Boolean = TpipeAbiFeatures.MANIFOLD

    /** TPipe_Junction_* symbols. Cycle 2+. */
    const val JUNCTION: Boolean = TpipeAbiFeatures.JUNCTION

    /** TPipe_DistributionGrid_* symbols. Cycle 2+. */
    const val DISTRIBUTION_GRID: Boolean = TpipeAbiFeatures.DISTRIBUTION_GRID

    /** TPipe_Splitter_* symbols. Cycle 2+. */
    const val SPLITTER: Boolean = TpipeAbiFeatures.SPLITTER

    /** TPipe_Connector_* symbols. Cycle 2+. */
    const val CONNECTOR: Boolean = TpipeAbiFeatures.CONNECTOR

    /** TPipe_P2P_* symbols. Cycle 2+. */
    const val P2P: Boolean = TpipeAbiFeatures.P2P

    /** ContextBank, ContextLock, MemoryServer/Client, and MemoryIntrospection/Tools symbols. */
    const val MEMORY: Boolean = TpipeAbiFeatures.MEMORY

    /** TPipe_TPipeConfig_* symbols. Cycle 2+. */
    const val PIPE_CONFIG: Boolean = TpipeAbiFeatures.PIPE_CONFIG

    /** TPipe_TruncationPreview_* symbols. Cycle 2+. */
    const val TRUNCATION: Boolean = TpipeAbiFeatures.TRUNCATION

    /** TPipe_Trace_* symbols. Cycle 2+. */
    const val TRACING: Boolean = TpipeAbiFeatures.TRACING

    /** TPipe_ReasoningRound_* symbols. Cycle 2+. */
    const val REASONING: Boolean = TpipeAbiFeatures.REASONING

    /** Custom envelope for cross-process DistributionGrid handoff. Cycle 3+. */
    const val DISTRIBUTION_GRID_ENVELOPE: Boolean = TpipeAbiFeatures.DISTRIBUTION_GRID_ENVELOPE

    /**
     * TPipe_Pcp* symbols (PcpRegistry, PcpThreadPool, executors). Cycle 17+.
     */
    const val PCP: Boolean = TpipeAbiFeatures.PCP

    /** Codex OAuth, model catalog, and its GenericOpenAI-backed provider integration. */
    const val CODEX: Boolean = TpipeAbiFeatures.CODEX

    /** AgentCore runtime, memory, gateway, identity, policy, tools, and evaluation APIs. */
    const val AGENTCORE: Boolean = TpipeAbiFeatures.AGENTCORE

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
        if (PCP) add("pcp")
        if (CODEX) add("codex")
        if (AGENTCORE) add("agentcore")
    }
}
