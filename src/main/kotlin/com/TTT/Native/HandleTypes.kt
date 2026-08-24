package com.TTT.Native

/**
 * Opaque 64-bit handle. The C ABI's only representation of a TPipe object.
 *
 * A handle is a registry index. The C side never sees a raw [com.TTT.Pipe.Pipe],
 * [com.TTT.Pipeline.Pipeline], or any other TPipe class. It always sees a `tpipe_handle_t`
 * (which in C is `uint64_t`).
 *
 * The handle value has three parts, packed into a single `Long`:
 *  - **Generation** (16 bits, top): incremented on every `TPipe_init` and on registry
 *    overflow. Detects stale handles across `TPipe_shutdown` / `TPipe_init` cycles.
 *  - **Kind** (8 bits, middle): one of [HandleKind]. The C side never needs to know this,
 *    but a debugger can extract it.
 *  - **Index** (40 bits, bottom): index into the [HandleRegistry]'s backing map.
 *
 * The 40-bit index supports up to ~1 trillion live handles per generation, which is
 * more than any realistic TPipe program will create. The 16-bit generation means
 * the registry can be shut down and restarted 65,536 times before handles from
 * prior generations can collide (and even then, the generation check rejects them).
 *
 * @see Abi/specs/graalvm-abi-symbol-export.md for the C-visible contract
 */
@JvmInline
value class TpipeHandle(val raw: Long) {
    /** True if this is the null sentinel (raw == 0L). */
    val isNull: Boolean get() = raw == 0L

    companion object {
        /** The null handle. Every TPipe_*_create returns 0 to signal failure. */
        val NULL: TpipeHandle = TpipeHandle(0L)

        /**
         * Factory for Java callers. Kotlin code can use the value-class constructor
         * directly (`TpipeHandle(42L)`); Java code uses this factory because
         * Kotlin value classes are awkward to construct from Java.
         */
        @JvmStatic
        fun fromRaw(raw: Long): TpipeHandle = TpipeHandle(raw)

        /** Number of bits reserved for the index portion. */
        const val INDEX_BITS: Int = 40

        /** Number of bits reserved for the kind portion. */
        const val KIND_BITS: Int = 8

        /** Number of bits reserved for the generation portion. */
        const val GENERATION_BITS: Int = 64 - INDEX_BITS - KIND_BITS // 16

        /** Mask for the index bits. */
        const val INDEX_MASK: Long = (1L shl INDEX_BITS) - 1L

        /** Mask for the kind bits, shifted to its position. */
        const val KIND_MASK: Long = ((1L shl KIND_BITS) - 1L) shl INDEX_BITS

        /** Mask for the generation bits, shifted to its position. */
        const val GENERATION_MASK: Long = ((1L shl GENERATION_BITS) - 1L) shl (INDEX_BITS + KIND_BITS)

        /**
         * Pack a (generation, kind, index) triple into a single handle value.
         * Returns [NULL] if any of the inputs is out of range.
         */
        fun pack(generation: Int, kind: HandleKind, index: Long): TpipeHandle {
            require(generation in 0 until (1 shl GENERATION_BITS)) { "generation overflow" }
            require(index in 0 until (1L shl INDEX_BITS)) { "index overflow" }
            val raw = (generation.toLong() shl (INDEX_BITS + KIND_BITS)) or
                (kind.ordinal.toLong() shl INDEX_BITS) or
                index
            return TpipeHandle(raw)
        }

        /** Extract the generation from a handle. */
        fun generationOf(handle: TpipeHandle): Int =
            ((handle.raw and GENERATION_MASK) ushr (INDEX_BITS + KIND_BITS)).toInt()

        /** Extract the kind from a handle. */
        fun kindOf(handle: TpipeHandle): HandleKind {
            val ordinal = ((handle.raw and KIND_MASK) ushr INDEX_BITS).toInt()
            return HandleKind.entries.getOrElse(ordinal) { HandleKind.UNKNOWN }
        }

        /** Extract the index from a handle. */
        fun indexOf(handle: TpipeHandle): Long = handle.raw and INDEX_MASK
    }
}

/**
 * The kind of object a handle points to. Determines which C function is appropriate
 * to call on it (e.g. a `TPipe_Pipeline_*` function on a [PIPELINE] handle).
 */
enum class HandleKind {
    /** Unrecognized or null. The C side should never see this except from corrupt handles. */
    UNKNOWN,

    /** A [com.TTT.Pipe.Pipe] instance. */
    PIPE,

    /** A [com.TTT.Pipeline.Pipeline] instance. */
    PIPELINE,

    /** A [com.TTT.Pipe.MultimodalContent] instance. Cycle 2+. */
    CONTENT,

    /** A [com.TTT.Context.ContextWindow] instance. Cycle 2+. */
    CONTEXT_WINDOW,

    /** A [com.TTT.Context.ConverseHistory] instance. Cycle 2+. */
    CONVERSE_HISTORY,

    /** A [com.TTT.Context.MiniBank] instance. Cycle 2+. */
    MINI_BANK,

    /** A [com.TTT.Pipeline.Manifold] instance. Cycle 2+. */
    MANIFOLD,

    /** A [com.TTT.Pipeline.Junction] instance. Cycle 2+. */
    JUNCTION,

    /** A [com.TTT.Pipeline.DistributionGrid] instance. Cycle 2+. */
    DISTRIBUTION_GRID,

    /** A [com.TTT.Pipeline.Splitter] instance. */
    SPLITTER,

    /** A [com.TTT.Pipeline.Connector] instance. */
    CONNECTOR,

    /** A [com.TTT.Pipeline.MultiConnector] instance. */
    MULTI_CONNECTOR,

    /** A [com.TTT.P2P.AgentDescriptor] instance. Cycle 2+. */
    AGENT_DESCRIPTOR,

    /** A [com.TTT.Pipe.TokenBudgetSettings] instance. Cycle 2+. */
    TOKEN_BUDGET,

    /** A [com.TTT.Pipe.TruncationSettings] instance. Cycle 2+. */
    TRUNCATION_SETTINGS,

    /** A [com.TTT.Config.TPipeConfig] instance. Cycle 2+. */
    TPIPE_CONFIG,

    /** A [com.TTT.Pipe.StreamingCallbackManager] instance. Cycle 2+. */
    STREAMING_CALLBACK_MANAGER,

    /** A [com.TTT.P2P.P2PDescriptor] instance. */
    P2P_DESCRIPTOR,

    /** A [com.TTT.P2P.P2PRequest] instance. */
    P2P_REQUEST,

    /** A [com.TTT.P2P.P2PResponse] instance. */
    P2P_RESPONSE,

    /** A [com.TTT.Context.MemoryIntrospectionConfig] instance. */
    MEMORY_INTROSPECTION_CONFIG,

    /** A [com.TTT.Pipeline.PumpStation] instance. */
    PUMP_STATION,

    /**
     * A [com.TTT.P2P.P2PHostedRegistry] instance.
     *
     * The hosted registry is a per-instance class (not a singleton), so the
     * C ABI wraps each constructed registry in a handle. Cycle 16 exposes
     * create/release + listing inspection + upsert/remove; the rest of
     * the surface (auth policy, audit, search) lands in a later cycle.
     */
    P2P_HOSTED_REGISTRY,

    /**
     * A [com.TTT.PipeContextProtocol.PcpThreadPool] instance.
     *
     * Bounded thread pool for PCP code-execution sandboxes. Cycle 17
     * exposes create/release + max-concurrency read; the submit / shutdown
     * surface lands in a later cycle that also wires the suspend
     * callback bridge.
     */
    PCP_THREAD_POOL,

    /** A [com.TTT.P2P.P2PRequirements] instance. Added in cycle 103. */
    P2P_REQUIREMENTS,

    /** A [com.TTT.P2P.KillSwitch] instance. Added in cycle 104. */
    KILL_SWITCH,

    /** A [com.TTT.PipeContextProtocol.PcpContext] instance. Added in cycle 107. */
    PCP_CONTEXT,

    /** A [com.TTT.PipeContextProtocol.StdioContextOptions] instance. Added in cycle 108. */
    STDIO_CONTEXT_OPTIONS,

    /** A [com.TTT.PipeContextProtocol.TPipeContextOptions] instance. Added in cycle 108. */
    TPIPE_CONTEXT_OPTIONS,

    /** A [com.TTT.PipeContextProtocol.HttpContextOptions] instance. Added in cycle 108. */
    HTTP_CONTEXT_OPTIONS,

    /** A [com.TTT.PipeContextProtocol.PcPRequest] instance. Added in cycle 109. */
    PCP_REQUEST,

    /** A [com.TTT.PipeContextProtocol.PcPRequestList] instance. Added in cycle 109. */
    PCP_REQUEST_LIST,

    /** A [com.TTT.Pipe.TokenUsage] instance. Added in cycle 110. */
    TOKEN_USAGE,

    /** A [com.TTT.Pipe.TruncationPreview] instance. Added in cycle 110. */
    TRUNCATION_PREVIEW,

    /** A [com.TTT.Pipe.BudgetAllocations] instance. Added in cycle 110. */
    BUDGET_ALLOCATIONS,

    /** A [com.TTT.P2P.AgentRequest] instance. Added in cycle 111. */
    AGENT_REQUEST,

    /** A [com.TTT.P2P.CustomJsonSchema] instance. Added in cycle 111. */
    CUSTOM_JSON_SCHEMA,

    /** A [com.TTT.P2P.P2PRejection] instance. Added in cycle 111. */
    P2P_REJECTION,

    /** A [com.TTT.P2P.P2PTrustedRegistryAdmissionPolicy] instance. Added in cycle 111. */
    P2P_TRUSTED_REGISTRY_ADMISSION_POLICY,

    /** A [com.TTT.P2P.P2PTrustedRegistryImportCollision] instance. Added in cycle 111. */
    P2P_TRUSTED_REGISTRY_IMPORT_COLLISION,

    /** A [com.TTT.P2P.P2PHostedRegistryListingStats] instance. Added in cycle 112. */
    P2P_HOSTED_REGISTRY_LISTING_STATS,

    /** A [com.TTT.P2P.P2PHostedListingLease] instance. Added in cycle 112. */
    P2P_HOSTED_LISTING_LEASE,

    /** A [com.TTT.P2P.P2PHostedListingMetadata] instance. Added in cycle 112. */
    P2P_HOSTED_LISTING_METADATA,

    /** A [com.TTT.P2P.P2PHostedRegistryStatus] instance. Added in cycle 113. */
    P2P_HOSTED_REGISTRY_STATUS,

    /** A [com.TTT.P2P.P2PHostedRegistryInfo] instance. Added in cycle 113. */
    P2P_HOSTED_REGISTRY_INFO,

    /** A [com.TTT.P2P.P2PHostedRegistryMutationResult] instance. Added in cycle 113. */
    P2P_HOSTED_REGISTRY_MUTATION_RESULT,

    /** A [com.TTT.P2P.P2PHostedRegistryPolicySettings] instance. Added in cycle 163. */
    P2P_HOSTED_REGISTRY_POLICY_SETTINGS,

    /** A [com.TTT.Pipeline.DistributionGridProtocolVersion] instance. Added in cycle 114. */
    DISTRIBUTION_GRID_PROTOCOL_VERSION,

    /** A [com.TTT.P2P.P2PTransport] instance. Added in cycle 115. */
    P2P_TRANSPORT,

    /**
     * A [com.TTT.P2P.P2PInterface] instance. Added in cycle 267.
     * Used for the JunctionBinding.component cross-handle setter.
     */
    P2P_INTERFACE,

    /** A [com.TTT.P2P.P2PHostedRegistryPublishRequest] instance. Added in cycle 116. */
    P2P_HOSTED_REGISTRY_PUBLISH_REQUEST,

    /** A [com.TTT.P2P.P2PHostedRegistryUpdateRequest] instance. Added in cycle 116. */
    P2P_HOSTED_REGISTRY_UPDATE_REQUEST,

    /** A [com.TTT.P2P.P2PHostedRegistryRenewRequest] instance. Added in cycle 116. */
    P2P_HOSTED_REGISTRY_RENEW_REQUEST,

    /** A [com.TTT.P2P.P2PHostedRegistryRemoveRequest] instance. Added in cycle 116. */
    P2P_HOSTED_REGISTRY_REMOVE_REQUEST,

    /** A [com.TTT.P2P.P2PHostedRegistryGetRequest] instance. Added in cycle 116. */
    P2P_HOSTED_REGISTRY_GET_REQUEST,

    /** A [com.TTT.P2P.P2PHostedRegistryModerateRequest] instance. Added in cycle 116. */
    P2P_HOSTED_REGISTRY_MODERATE_REQUEST,

    /** A [com.TTT.P2P.P2PHostedRegistryListing] instance. Added in cycle 117. */
    P2P_HOSTED_REGISTRY_LISTING,

    /** A [com.TTT.Pipeline.DistributionGridNodeAdvertisement] instance. Added in cycle 119. */
    DISTRIBUTION_GRID_NODE_ADVERTISEMENT,

    /** A [com.TTT.Pipeline.DistributionGridRegistryAdvertisement] instance. Added in cycle 119. */
    DISTRIBUTION_GRID_REGISTRY_ADVERTISEMENT,

    /** A [com.TTT.Pipeline.DistributionGridNodeMetadata] instance. Added in cycle 120. */
    DISTRIBUTION_GRID_NODE_METADATA,

    /** A [com.TTT.Pipeline.DistributionGridRegistrationLease] instance. Added in cycle 120. */
    DISTRIBUTION_GRID_REGISTRATION_LEASE,

    /** A [com.TTT.Pipeline.DistributionGridRegistryMetadata] instance. Added in cycle 120. */
    DISTRIBUTION_GRID_REGISTRY_METADATA,

    /** A [com.TTT.Pipeline.DistributionGridTracePolicy] instance. Added in cycle 121. */
    DISTRIBUTION_GRID_TRACE_POLICY,

    /** A [com.TTT.Pipeline.DistributionGridRoutingPolicy] instance. Added in cycle 121. */
    DISTRIBUTION_GRID_ROUTING_POLICY,

    /** A [com.TTT.P2P.P2PHostedRegistryFacetRequest] instance. Added in cycle 123. */
    P2P_HOSTED_REGISTRY_FACET_REQUEST,

    /** A [com.TTT.P2P.P2PHostedRegistryFacetBucket] instance. Added in cycle 123. */
    P2P_HOSTED_REGISTRY_FACET_BUCKET,

    /** A [com.TTT.P2P.P2PHostedRegistryFacetResult] instance. Added in cycle 123. */
    P2P_HOSTED_REGISTRY_FACET_RESULT,

    /** A [com.TTT.P2P.P2PHostedRegistryAuditRecord] instance. Added in cycle 124. */
    P2P_HOSTED_REGISTRY_AUDIT_RECORD,

    /** A [com.TTT.P2P.P2PHostedRegistryAuditQuery] instance. Added in cycle 124. */
    P2P_HOSTED_REGISTRY_AUDIT_QUERY,

    /** A [com.TTT.P2P.P2PHostedRegistryAuditQueryResult] instance. Added in cycle 124. */
    P2P_HOSTED_REGISTRY_AUDIT_QUERY_RESULT,

    /** A [com.TTT.P2P.P2PHostedRegistryQuery] instance. Added in cycle 125. */
    P2P_HOSTED_REGISTRY_QUERY,

    /** A [com.TTT.P2P.P2PHostedRegistryQueryResult] instance. Added in cycle 125. */
    P2P_HOSTED_REGISTRY_QUERY_RESULT,

    /** A [com.TTT.Pipeline.DistributionGridCredentialPolicy] instance. Added in cycle 126. */
    DISTRIBUTION_GRID_CREDENTIAL_POLICY,

    /** A [com.TTT.Pipeline.DistributionGridNegotiatedPolicy] instance. Added in cycle 126. */
    DISTRIBUTION_GRID_NEGOTIATED_POLICY,

    /** A [com.TTT.Pipeline.DistributionGridSessionRef] instance. Added in cycle 126. */
    DISTRIBUTION_GRID_SESSION_REF,

    /** A [com.TTT.Pipeline.DistributionGridPublicListingOptions] instance. Added in cycle 126. */
    DISTRIBUTION_GRID_PUBLIC_LISTING_OPTIONS,

    /** A [com.TTT.Pipeline.DistributionGridBootstrapCatalogSource] instance. Added in cycle 126. */
    DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE,

    /** A [com.TTT.Pipeline.DistributionGridMemoryPolicy] instance. Added in cycle 127. */
    DISTRIBUTION_GRID_MEMORY_POLICY,

    /** A [com.TTT.Pipeline.DistributionGridRegistryQuery] instance. Added in cycle 128. */
    DISTRIBUTION_GRID_REGISTRY_QUERY,

    /** A [com.TTT.Pipeline.DistributionGridSessionRecord] instance. Added in cycle 128. */
    DISTRIBUTION_GRID_SESSION_RECORD,

    /** A [com.TTT.Pipeline.DistributionGridRegistryQueryResult] instance. Added in cycle 129. */
    DISTRIBUTION_GRID_REGISTRY_QUERY_RESULT,

    /** A [com.TTT.Pipeline.DistributionGridRpcMessage] instance. Added in cycle 129. */
    DISTRIBUTION_GRID_RPC_MESSAGE,

    /** A [com.TTT.Pipeline.DistributionGridHandshakeRequest] instance. Added in cycle 130. */
    DISTRIBUTION_GRID_HANDSHAKE_REQUEST,

    /** A [com.TTT.Pipeline.DistributionGridHandshakeResponse] instance. Added in cycle 130. */
    DISTRIBUTION_GRID_HANDSHAKE_RESPONSE,

    /** A [com.TTT.P2P.P2PAgentListing] instance. Added in cycle 131. */
    P2P_AGENT_LISTING,

    /** A [com.TTT.P2P.P2PTrustedRegistrySource] instance. Added in cycle 131. */
    P2P_TRUSTED_REGISTRY_SOURCE,

    /** A [com.TTT.P2P.P2PTrustedImportedAgentInfo] instance. Added in cycle 131. */
    P2P_TRUSTED_IMPORTED_AGENT_INFO,

    /** A [com.TTT.P2P.P2PTrustedRegistrySourceStatus] instance. Added in cycle 131. */
    P2P_TRUSTED_REGISTRY_SOURCE_STATUS,

    /** A [com.TTT.P2P.P2PHostedRegistryRpcMessage] instance. Added in cycle 132. */
    P2P_HOSTED_REGISTRY_RPC_MESSAGE,

    /** A [com.TTT.Pipeline.DistributionGridRegistrationRequest] instance. Added in cycle 134. */
    DISTRIBUTION_GRID_REGISTRATION_REQUEST,

    /** A [com.TTT.Pipeline.DistributionGridPublicListingAutoRenewStatus] instance. Added in cycle 134. */
    DISTRIBUTION_GRID_PUBLIC_LISTING_AUTO_RENEW_STATUS,

    /** A [com.TTT.Pipeline.DistributionGridBootstrapCatalogSourceStatus] instance. Added in cycle 134. */
    DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE_STATUS,

    /** A [com.TTT.Pipeline.DistributionGridFailure] instance. Added in cycle 135. */
    DISTRIBUTION_GRID_FAILURE,

    /** A [com.TTT.Pipeline.DistributionGridOutcome] instance. Added in cycle 135. */
    DISTRIBUTION_GRID_OUTCOME,

    /** A [com.TTT.Pipeline.DistributionGridDirective] instance. Added in cycle 135. */
    DISTRIBUTION_GRID_DIRECTIVE,

    /** A [com.TTT.Pipeline.DistributionGridMemorySection] instance. Added in cycle 136. */
    DISTRIBUTION_GRID_MEMORY_SECTION,

    /** A [com.TTT.Pipeline.DistributionGridHopRecord] instance. Added in cycle 136. */
    DISTRIBUTION_GRID_HOP_RECORD,

    /** A [com.TTT.Pipeline.DistributionGridMemoryEnvelope] instance. Added in cycle 137. */
    DISTRIBUTION_GRID_MEMORY_ENVELOPE,

    /** A [com.TTT.Pipeline.DistributionGridSummarizerContext] instance. Added in cycle 137. */
    DISTRIBUTION_GRID_SUMMARIZER_CONTEXT,

    /** A [com.TTT.Pipeline.DistributionGridEnvelope] instance. Added in cycle 138. */
    DISTRIBUTION_GRID_ENVELOPE,

    /** A [com.TTT.Pipeline.DistributionGridDurableState] instance. Added in cycle 139. Closes the DistributionGrid value-type family. */
    DISTRIBUTION_GRID_DURABLE_STATE,

    /** A [com.TTT.Pipe.PagePreview] instance. Added in cycle 141. */
    PAGE_PREVIEW,

    /** A [com.TTT.Pipe.PipeError] instance. Added in cycle 141. */
    PIPE_ERROR,

    /** A [com.TTT.Pipe.StallEvent] instance. Added in cycle 141. */
    STALL_EVENT,

    /** A [com.TTT.Pipe.StreamingStallConfig] instance. Added in cycle 141. */
    STREAMING_STALL_CONFIG,

    /** A [com.TTT.Pipe.TimeoutBundle] instance. Added in cycle 141. */
    TIMEOUT_BUNDLE,

    /** A [com.TTT.Context.CacheConfig] instance. Added in cycle 142. */
    CACHE_CONFIG,

    /** A [com.TTT.Context.CacheStatistics] instance. Added in cycle 142. */
    CACHE_STATISTICS,

    /** A [com.TTT.Context.ContextElementSearchResult] instance. Added in cycle 142. */
    CONTEXT_ELEMENT_SEARCH_RESULT,

    /** A [com.TTT.Context.LockRequest] instance. Added in cycle 142. */
    LOCK_REQUEST,

    /** A [com.TTT.Context.LoreBookQueryResult] instance. Added in cycle 142. */
    LORE_BOOK_QUERY_RESULT,

    /** A [com.TTT.Context.MemorySearchResult] instance. Added in cycle 142. */
    MEMORY_SEARCH_RESULT,

    /** A [com.TTT.Context.LoreBook] instance. Added in cycle 143. */
    LORE_BOOK,

    /** A [com.TTT.Context.ConverseData] instance. Added in cycle 143. */
    CONVERSE_DATA,

    /** A [com.TTT.Context.MemoryErrorResponse] instance. Added in cycle 143. */
    MEMORY_ERROR_RESPONSE,

    /** A [com.TTT.Context.TodoList] instance. Added in cycle 143. */
    TODO_LIST,

    /** A [com.TTT.Context.KeyBundle] instance. Added in cycle 144. */
    KEY_BUNDLE,

    /** A [com.TTT.Context.StorageMetadata] instance. Added in cycle 144. */
    STORAGE_METADATA,

    /** A [com.TTT.Context.TodoListTask] instance. Added in cycle 144. */
    TODO_LIST_TASK,

    /** A [com.TTT.Context.TodoTaskArray] instance. Added in cycle 144. */
    TODO_TASK_ARRAY,

    /** A [com.TTT.Pipeline.DiscussionState] instance. Added in cycle 156. */
    DISCUSSION_STATE,

    /** A [com.TTT.Pipeline.JunctionWorkflowState] instance. Added in cycle 156. */
    JUNCTION_WORKFLOW_STATE,

    /** A [com.TTT.Pipeline.JunctionMemoryPolicy] instance. Added in cycle 156. */
    JUNCTION_MEMORY_POLICY,

    /** A [com.TTT.Debug.TraceConfig] instance. Added in cycle 156. */
    TRACING_CONFIG,

    /** A [com.TTT.Pipeline.TaskProgress] instance. Added in cycle 164. */
    MANIFOLD_TASK_PROGRESS,

    /**
     * A [com.TTT.Pipeline.JunctionBinding] instance. Added in cycle 191.
     *
     * JunctionBinding was made public in cycle 191 to enable full ABI
     * access. Each Junction has 7 binding slots (moderator, participants,
     * planner, actor, verifier, adjuster, output) that previously had no
     * C-side handle representation.
     */
    JUNCTION_BINDING,

    /**
     * A [com.TTT.Pipeline.DistributionGridDurableStore] instance.
     * Added in cycle 197.
     *
     * DistributionGrid has a private `durableStore: DistributionGridDurableStore?`
     * field that was not previously accessible from the C ABI.
     */
    DISTRIBUTION_GRID_DURABLE_STORE,

    /**
     * A [com.TTT.Pipeline.DistributionGridTrustVerifier] instance.
     * Added in cycle 197.
     *
     * DistributionGrid has a private `trustVerifier: DistributionGridTrustVerifier`
     * field that was not previously accessible from the C ABI.
     */
    DISTRIBUTION_GRID_TRUST_VERIFIER,

    /**
     * A [bedrockPipe.BedrockPipe] instance. Added in cycle 209.
     *
     * BedrockPipe is a Pipe subclass that targets AWS Bedrock.
     * Previously the C ABI could only create DummyPipe instances;
     * cycle 209 introduces real BedrockPipe construction so the
     * TPipe-Bedrock provider module is reachable from native code.
     */
    BEDROCK_PIPE,

    /**
     * A [bedrockPipe.BedrockCallMetadata] instance. Added in cycle 209.
     *
     * Per-call metadata harvested from a Bedrock response. Each
     * BedrockPipe has a private `lastCallMetadata: BedrockCallMetadata?`
     * field; the C side can read it via cross-handle and inspect
     * each field individually.
     */
    BEDROCK_CALL_METADATA,

    /**
     * A [bedrockPipe.BedrockMultimodalPipe] instance.
     * Added in cycle 228.
     *
     * BedrockMultimodalPipe is a BedrockPipe subclass that
     * adds multimodal content support (image/document
     * formats). The C side uses BEDROCK_PIPE for the
     * underlying type (since BedrockMultimodalPipe IS-A
     * BedrockPipe); the BEDROCK_MULTIMODAL_PIPE HandleKind
     * exists for type discrimination.
     */
    BEDROCK_MULTIMODAL_PIPE,

    /**
     * An [ollamaPipe.OllamaPipe] instance. Added in cycle 210.
     *
     * OllamaPipe is a Pipe subclass that targets a local Ollama
     * server. Before cycle 210 the C ABI could only create
     * DummyPipe instances; cycle 210 introduces real OllamaPipe
     * construction with per-field accessors for the most common
     * configuration knobs (ip, port, useChatApi, keepAlive,
     * think, numKeep, minP, typicalP, numCtx, numGpu, numThread).
     */
    OLLAMA_PIPE,

    /**
     * An [openrouterPipe.OpenRouterPipe] instance. Added in cycle 211.
     *
     * OpenRouterPipe is a Pipe subclass that targets the
     * OpenRouter.ai aggregation API. Cycle 211 introduces
     * real OpenRouterPipe construction with per-field
     * accessors for the most common configuration knobs
     * (apiKey, baseUrl, httpReferer, openRouterTitle,
     * serviceTier, sessionId, topLogprobs, minP, topA,
     * openRouterTopK).
     */
    OPEN_ROUTER_PIPE,

    /**
     * A [genericOpenAIPipe.GenericOpenAIPipe] instance.
     * Added in cycle 212.
     *
     * GenericOpenAIPipe is a Pipe subclass that targets the
     * OpenAI Chat Completions / Responses API. It can also
     * target OpenAI-compatible APIs by changing the
     * `baseUrl` and switching `apiMode` between OpenAI,
     * OpenAIResponses, and AnthropicMessages.
     */
    GENERIC_OPENAI_PIPE,

    /**
     * A [com.TTT.MCP.Models.JsonRpcRequest] instance.
     * Added in cycle 213.
     */
    MCP_JSON_RPC_REQUEST,

    /**
     * A [com.TTT.MCP.Models.JsonRpcResponse] instance.
     * Added in cycle 213.
     */
    MCP_JSON_RPC_RESPONSE,

    /**
     * A [com.TTT.MCP.Models.JsonRpcError] instance.
     * Added in cycle 213.
     */
    MCP_JSON_RPC_ERROR,

    /**
     * A [com.TTT.MCP.Models.McpTool] instance.
     * Added in cycle 225.
     */
    MCP_TOOL,

    /**
     * A [com.TTT.MCP.Models.McpResource] instance.
     * Added in cycle 225.
     */
    MCP_RESOURCE,

    /**
     * A [com.TTT.MCP.Models.McpPrompt] instance.
     * Added in cycle 225.
     */
    MCP_PROMPT,

    /**
     * A [com.TTT.MCP.Models.McpIcon] instance.
     * Added in cycle 230.
     */
    MCP_ICON,

    /**
     * A [com.TTT.MCP.Models.McpAnnotations] instance.
     * Added in cycle 230.
     */
    MCP_ANNOTATIONS,

    /**
     * A [com.TTT.MCP.Models.McpRequest] instance.
     * Added in cycle 231.
     *
     * McpRequest is the central MCP type that aggregates
     * Tools, Resources, ResourceTemplates, and Prompts.
     * The 4 list fields are exposed as count getters since
     * the inner MCP entity types are not registered for AOT
     * serialization.
     */
    MCP_REQUEST,

    /**
     * A [com.TTT.MCP.Models.McpResourceTemplate] instance.
     * Added in cycle 232.
     */
    MCP_RESOURCE_TEMPLATE,

    /**
     * A [com.TTT.MCP.Models.McpPromptArgument] instance.
     * Added in cycle 232.
     */
    MCP_PROMPT_ARGUMENT,

    /**
     * A [com.TTT.MCP.Models.McpJsonRpcError] instance.
     * Added in cycle 233.
     */
    MCP_JSON_RPC_ERROR_V2,

    /**
     * A [com.TTT.MCP.Models.McpJsonRpcRequest] instance.
     * Added in cycle 233.
     */
    MCP_JSON_RPC_REQUEST_V2,

    /**
     * A [com.TTT.MCP.Models.McpJsonRpcResponse] instance.
     * Added in cycle 233.
     */
    MCP_JSON_RPC_RESPONSE_V2,
    // (HandleKind reserved in cycle 233; full per-field accessors
    //  added in cycle 234.)

    /**
     * A [com.TTT.TraceServer.AuthRequest] instance.
     * Added in cycle 235.
     */
    TRACE_AUTH_REQUEST,

    /**
     * A [com.TTT.TraceServer.AuthResponse] instance.
     * Added in cycle 235.
     */
    TRACE_AUTH_RESPONSE,

    /**
     * A [com.TTT.TraceServer.RefreshRequest] instance.
     * Added in cycle 235.
     */
    TRACE_REFRESH_REQUEST,

    /**
     * A [com.TTT.TraceServer.RefreshResponse] instance.
     * Added in cycle 235.
     */
    TRACE_REFRESH_RESPONSE,

    /**
     * A [com.TTT.TraceServer.ErrorEnvelope] instance.
     * Added in cycle 235.
     */
    TRACE_ERROR_ENVELOPE,

    /**
     * A [Defaults.BedrockGridConfiguration] instance.
     * Added in cycle 237.
     */
    BEDROCK_GRID_CONFIGURATION,

    /**
     * A [Defaults.OllamaGridConfiguration] instance.
     * Added in cycle 237.
     */
    OLLAMA_GRID_CONFIGURATION,

    /**
     * A [Defaults.DistributionGridPublicListingDefaultsConfiguration] instance.
     * Added in cycle 239.
     */
    DISTRIBUTION_GRID_PUBLIC_LISTING_DEFAULTS_CONFIGURATION,

    /**
     * A [Defaults.DistributionGridRoleSeed] instance.
     * Added in cycle 240.
     */
    DISTRIBUTION_GRID_ROLE_SEED,

    /**
     * A [com.TTT.TraceServer.HealthTracesInfo] instance.
     * Added in cycle 241.
     */
    HEALTH_TRACES_INFO,

    /**
     * A [com.TTT.TraceServer.AuthConfigEnvelope] instance.
     * Added in cycle 241.
     */
    AUTH_CONFIG_ENVELOPE,

    /**
     * A [com.TTT.TraceServer.auth.HashedPassword] instance.
     * Added in cycle 241.
     */
    HASHED_PASSWORD,

    /**
     * A [com.TTT.TraceServer.HealthStoreInfo] instance.
     * Added in cycle 242.
     */
    HEALTH_STORE_INFO,

    /**
     * A [com.TTT.TraceServer.TraceListEnvelope] instance.
     * Added in cycle 242.
     */
    TRACE_LIST_ENVELOPE,

    /**
     * A [com.TTT.TraceServer.HealthEnvelope] instance.
     * Added in cycle 243.
     */
    HEALTH_ENVELOPE,

    /**
     * A [Defaults.DistributionGridBootstrapCatalogConfiguration] instance.
     * Added in cycle 244.
     */
    DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_CONFIGURATION,

    /**
     * A [Defaults.HostedRegistryConfiguration] instance.
     * Added in cycle 245.
     */
    HOSTED_REGISTRY_CONFIGURATION,

    /**
     * A [Defaults.TrustedRegistrySourceConfiguration] instance.
     * Added in cycle 246.
     */
    TRUSTED_REGISTRY_SOURCE_CONFIGURATION,

    /**
     * A [Defaults.DistributionGridDefaultsConfiguration] instance.
     * Added in cycle 247.
     */
    DISTRIBUTION_GRID_DEFAULTS_CONFIGURATION,

    /**
     * A [com.TTT.Debug.TraceNode] instance.
     * Added in cycle 252.
     */
    TRACE_NODE,

    /**
     * A [com.TTT.MCP.Models.ConversionResult] instance.
     * Added in cycle 255.
     */
    MCP_CONVERSION_RESULT,

    /**
     * A [com.TTT.MCP.Models.JsonRpcBatchRequest] instance.
     * Added in cycle 264.
     */
    MCP_JSON_RPC_BATCH_REQUEST,

    /**
     * A [com.TTT.MCP.Models.JsonRpcBatchResponse] instance.
     * Added in cycle 264.
     */
    MCP_JSON_RPC_BATCH_RESPONSE,

    /**
     * A [com.TTT.TraceServer.TraceEvent] instance.
     * Added in cycle 226.
     */
    TRACE_EVENT,

    /**
     * A [com.TTT.TraceServer.TraceSummary] instance.
     * Added in cycle 226.
     */
    TRACE_SUMMARY,

    /**
     * A [Defaults.BedrockConfiguration] instance.
     * Added in cycle 214.
     *
     * BedrockConfiguration is the data class from
     * TPipe-Defaults that holds AWS Bedrock provider
     * settings (region, model, pipeCount, inferenceProfile,
     * useConverseApi, credentials). Exposed to the C ABI
     * so callers can build a complete configuration
     * before instantiating a BedrockPipe.
     */
    BEDROCK_CONFIGURATION,

    /**
     * A [Defaults.OllamaConfiguration] instance.
     * Added in cycle 214 (HandleKind reserved) and cycle 220
     * (per-field accessors implemented).
     */
    OLLAMA_CONFIGURATION,

    /**
     * A [Defaults.OpenRouterConfiguration] instance.
     * Added in cycle 222.
     */
    OPEN_ROUTER_CONFIGURATION,

    /**
     * A [Defaults.GenericOpenAIConfiguration] instance.
     * Added in cycle 224.
     */
    GENERIC_OPENAI_CONFIGURATION,

    /**
     * A [com.TTT.TraceServer.TracePayload] instance.
     * Added in cycle 215.
     *
     * TracePayload is the data class from TPipe-TraceServer
     * that holds a trace to be uploaded to the trace server.
     * Fields: pipelineId, htmlContent, name, status, tags,
     * kind.
     */
    TRACE_PAYLOAD,

    /**
     * A [com.TTT.Pipeline.ParticipantOpinion] instance.
     * Added in cycle 268.
     *
     * ParticipantOpinion captures one participant's contribution
     * during a Junction round. Previously only accessible as part
     * of DiscussionState.participantOpinions via JSON; the
     * standalone handle enables per-field inspection.
     */
    PARTICIPANT_OPINION,

    /**
     * A [com.TTT.Pipeline.VotingResult] instance.
     * Added in cycle 268.
     *
     * VotingResult stores the tally for one vote option in a
     * Junction round. Previously only accessible as part of
     * DiscussionState.voteResults via JSON.
     */
    VOTING_RESULT,

    /**
     * A [com.TTT.Pipeline.ModeratorDirective] instance.
     * Added in cycle 268.
     *
     * ModeratorDirective is emitted by the moderator pipeline to
     * control the next Junction step. Previously had no handle
     * representation; cycle 268 adds factory + 5 per-field
     * accessors + 1 list accessor.
     */
    MODERATOR_DIRECTIVE,

    /**
     * A [com.TTT.Pipeline.DiscussionDecision] instance.
     * Added in cycle 268.
     *
     * DiscussionDecision is the final structured decision
     * artifact emitted by the Junction harness. Per-field
     * accessors already existed on Junction (cycle 176);
     * cycle 268 adds standalone factory/release for
     * constructing detached decisions.
     */
    DISCUSSION_DECISION,

    /**
     * A [com.TTT.Pipeline.JunctionWorkflowPhaseResult] instance.
     * Added in cycle 268.
     *
     * JunctionWorkflowPhaseResult captures one workflow
     * phase result. Previously only accessible as part of
     * JunctionWorkflowState.phaseResults via JSON.
     */
    JUNCTION_WORKFLOW_PHASE_RESULT,

    /**
     * A [com.TTT.Pipeline.JunctionWorkflowOutcome] instance.
     * Added in cycle 268.
     *
     * JunctionWorkflowOutcome is the final structured
     * workflow artifact. Previously had no C ABI
     * representation at all.
     */
    JUNCTION_WORKFLOW_OUTCOME,

    /**
     * A [com.TTT.Pipeline.PathDescriptionData] instance.
     * Added in cycle 268.
     *
     * PathDescriptionData is the immutable record produced
     * by PathObject.init() capturing the fully initialized
     * path configuration. 7 fields exposed per-field.
     */
    PATH_DESCRIPTION_DATA,

    /**
     * A [com.TTT.Pipeline.PathDescriptionList] instance.
     * Added in cycle 268.
     *
     * PathDescriptionList is the container for all path
     * descriptors used for serialization.
     */
    PATH_DESCRIPTION_LIST,

    /**
     * A [com.TTT.Pipeline.PathRequest] instance.
     * Added in cycle 268.
     *
     * PathRequest is the request object called by the LLM
     * to invoke a given path. 3 fields exposed per-field.
     */
    PATH_REQUEST,

    /**
     * A [com.TTT.Pipeline.MemoryActionResult] instance.
     * Added in cycle 268.
     *
     * MemoryActionResult defines the harness state of
     * memory after a memory management push.
     */
    MEMORY_ACTION_RESULT,

    /**
     * A [com.TTT.Debug.FailureAnalysis] instance.
     * Added in cycle 268.
     *
     * FailureAnalysis is the result of pipeline.getFailureAnalysis().
     * The fields are also exposed as JSON accessors on the
     * Pipeline/Manifold/Junction/etc. parents, but the standalone
     * handle enables direct inspection.
     */
    FAILURE_ANALYSIS,

    /**
     * A [com.TTT.Pipeline.PathObject] instance.
     * Added in cycle 270.
     *
     * PathObject is the per-path abstraction used by PumpStation.
     * Previously only constructible via the `pumpStationAddPathJson`
     * entry point (which parses a subset of fields); cycle 270
     * adds a direct factory + per-field accessors so the C side
     * can fully configure a PathObject before adding it to a
     * PumpStation.
     */
    PATH_OBJECT,

    /**
     * A [com.TTT.Pipeline.PumpStationInterruptSnapshot] instance.
     * Added in cycle 271.
     *
     * PumpStationInterruptSnapshot captures the per-turn
     * interruption state of a PumpStation harness (turn index,
     * latest content, last path result, selected path name,
     * original input, turn history copy).
     */
    PUMP_STATION_INTERRUPT_SNAPSHOT,
}
