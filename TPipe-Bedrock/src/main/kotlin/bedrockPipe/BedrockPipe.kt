package bedrockPipe

import aws.sdk.kotlin.services.bedrockruntime.BedrockRuntimeClient
import aws.sdk.kotlin.services.bedrockruntime.model.InvokeModelRequest
import aws.sdk.kotlin.services.bedrockruntime.model.InvokeModelWithResponseStreamRequest
import aws.sdk.kotlin.services.bedrockruntime.model.ConverseRequest
import aws.sdk.kotlin.services.bedrockruntime.model.ConverseStreamRequest
import aws.sdk.kotlin.services.bedrockruntime.model.Message
import aws.sdk.kotlin.services.bedrockruntime.model.ContentBlock
import aws.sdk.kotlin.services.bedrockruntime.model.SystemContentBlock
import aws.sdk.kotlin.services.bedrockruntime.model.InferenceConfiguration
import aws.sdk.kotlin.services.bedrockruntime.model.CachePointBlock
import aws.sdk.kotlin.services.bedrockruntime.model.CachePointType
import aws.sdk.kotlin.services.bedrockruntime.model.ConversationRole
import aws.sdk.kotlin.services.bedrockruntime.model.ResponseStream
import aws.sdk.kotlin.services.bedrockruntime.model.GuardrailStreamConfiguration
import aws.sdk.kotlin.services.bedrockruntime.model.GuardrailConfiguration
import aws.sdk.kotlin.services.bedrockruntime.model.ApplyGuardrailRequest
import aws.sdk.kotlin.services.bedrockruntime.model.ApplyGuardrailResponse
import aws.sdk.kotlin.services.bedrockruntime.model.GuardrailContentBlock
import aws.sdk.kotlin.services.bedrockruntime.model.GuardrailTextBlock
import aws.sdk.kotlin.services.bedrockruntime.model.GuardrailContentSource
import aws.sdk.kotlin.services.bedrockruntime.model.GuardrailTrace
import aws.sdk.kotlin.services.bedrockruntime.model.ServiceTierType
import aws.sdk.kotlin.services.bedrockruntime.model.ServiceTier
import aws.sdk.kotlin.services.bedrockruntime.model.PerformanceConfigLatency
import aws.sdk.kotlin.services.bedrockruntime.model.PerformanceConfiguration
import aws.sdk.kotlin.runtime.auth.credentials.StaticCredentialsProvider
import aws.smithy.kotlin.runtime.auth.awscredentials.Credentials
import aws.smithy.kotlin.runtime.http.engine.okhttp.OkHttpEngine
import aws.smithy.kotlin.runtime.content.Document
import com.TTT.Debug.*
import com.TTT.Enums.ContextWindowSettings
import com.TTT.Pipe.Pipe
import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.StreamingCallbackBuilder
import com.TTT.Pipe.TruncationSettings
import com.TTT.Context.ConverseHistoryMessageBuilder
import com.TTT.Context.Dictionary.BinaryEstimationMode
import env.bedrockEnv
import kotlinx.coroutines.flow.collect
import kotlinx.serialization.json.*
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.builtins.serializer
import kotlin.text.RegexOption
import kotlin.time.Duration.Companion.seconds

/**
 * Defines priority settings to allow the user to control cost optimizations.
 * @see "https://docs.aws.amazon.com/bedrock/latest/userguide/service-tiers-inference.html"
 */
enum class BedrockPriorityTier
{
    Reserved,
    Priority,
    Standard,
    Flex
}

private const val QWEN_TUNED_TOKEN_COUNTING_BIAS = -0.036641221374045754

/** Per-block citation reassembly accumulator. */
private class BlockCitationAcc
{
    var title: String? = null
    var source: String? = null
    var location: aws.sdk.kotlin.services.bedrockruntime.model.CitationLocation? = null
    val textBuilder: StringBuilder = StringBuilder()
}


/**
 * AWS Bedrock provider implementation for TPipe framework.
 * 
 * Supports all AWS Bedrock foundation models including Claude, Titan, Llama, Mistral,
 * Cohere, AI21 Jamba, and DeepSeek models. Automatically handles model-specific request
 * formats and response parsing. Integrates with inference profiles for models requiring
 * provisioned throughput.
 * 
 * @property region AWS region for Bedrock API calls (default: us-east-1)
 * @property bedrockClient AWS Bedrock Runtime client instance
 */
@kotlinx.serialization.Serializable
open class BedrockPipe : Pipe()
{

//=========================================Provider interface===========================================================

    /**
     * Aws does not allow for chars outside of this pattern: ^[a-zA-Z0-9](-*[a-zA-Z0-9])*
     * We need to obliterate all non-conforming chars in this case.
     */

//=========================================Properties===================================================================

    /**
     * AWS region for Bedrock API calls.
     * 
     * Specifies the AWS region where Bedrock services will be accessed.
     * Different regions may have different model availability and pricing.
     * Some models like GPT-OSS are only available in specific regions (us-west-2).
     * 
     * @see setRegion for updating this value
     * @see init for region validation and auto-correction
     */
    @kotlinx.serialization.Serializable
    private var region: String = "us-east-1"
    
    /**
     * Read timeout in seconds for Bedrock API calls.
     * 
     * Controls how long the client will wait for a response from Bedrock before timing out.
     * Default is 3600 seconds (60 minutes) to support Claude 3.7 Sonnet and Claude 4 models
     * which can take up to 60 minutes for complex inference tasks.
     * 
     * Lower values may cause timeouts for long-running inference operations.
     * Higher values increase resource usage but prevent premature timeouts.
     * 
     * @see setReadTimeout for updating this value
     * @see init for client configuration with this timeout
     */
    @kotlinx.serialization.Serializable
    private var readTimeoutSeconds: Long = 3600

    /**
     * AWS Bedrock Runtime client instance.
     * 
     * The primary client used for all Bedrock API interactions including
     * InvokeModel, InvokeModelWithResponseStream, Converse, and ConverseStream operations.
     * Initialized during init() with region-specific configuration and timeout settings.
     * 
     * Null until init() is called, after which it remains active for the pipe's lifetime.
     * Uses OkHttpEngine for HTTP transport with configurable timeouts.
     * 
     * @see init for client initialization
     * @see generateText for client usage in API calls
     */
    @kotlinx.serialization.Transient
    internal var bedrockClient: BedrockRuntimeClient? = null

    /**
     * Stores the last Converse API response for reasoning content extraction.
     */
    @kotlinx.serialization.Transient
    private var lastConverseResponse: aws.sdk.kotlin.services.bedrockruntime.model.ConverseResponse? = null

    /**
     * Per-call metadata harvested from the most recent Bedrock response. Populated
     * by [generateContent] and the streaming variants. Cleared at the start of each
     * call. Use [getLastCallMetadata] to read it after a call returns.
     *
     * NOT serialized in toPipeSettings — it's a per-call observation, not a configuration.
     * NOT thread-safe — concurrent calls on a shared pipe will race this field, same
     * race that exists for [lastConverseResponse].
     *
     * Visibility: the field stays private. Subclass write access (e.g.
     * [BedrockMultimodalPipe] populating it from its non-streaming harvester) goes
     * through [updateLastCallMetadata]. This avoids the platform-declaration clash
     * between a property's synthetic getter and the explicit [getLastCallMetadata]
     * accessor below.
     */
    @kotlinx.serialization.Transient
    private var lastCallMetadata: BedrockCallMetadata? = null

    /**
     * Sets [lastCallMetadata] from a subclass context. Visible to subclasses so they
     * can populate per-call metadata from their own non-streaming harvesters (Task 9).
     *
     * NOT intended to be called from outside the inheritance chain; the public
     * surface for clearing is [clearLastCallMetadata] and the public read accessor
     * is [getLastCallMetadata].
     */
    protected fun updateLastCallMetadata(metadata: BedrockCallMetadata?)
    {
        this.lastCallMetadata = metadata
    }

    /**
     * @return Per-call metadata from the most recent Bedrock response, or null if no
     *         call has been made yet on this pipe instance.
     */
    fun getLastCallMetadata(): BedrockCallMetadata? = lastCallMetadata

    /**
     * Clears the cached per-call metadata. Returns the pipe for chaining.
     */
    fun clearLastCallMetadata(): BedrockPipe
    {
        lastCallMetadata = null
        return this
    }

    /**
     * Per-call performance configuration. When set, Bedrock allocates dedicated
     * inference capacity for the call. Optimized latency costs more than Standard
     * but reduces tail latency for time-sensitive workloads.
     *
     * Default null — service decides performance characteristics based on the
     * service tier setting.
     */
    @kotlinx.serialization.Transient
    private var performanceConfig: PerformanceConfiguration? = null

    /**
     * Configures performance characteristics for subsequent Bedrock calls.
     *
     * @param latency The latency tier. [PerformanceConfigLatency.Optimized] reserves
     *                dedicated capacity; [PerformanceConfigLatency.Standard] uses
     *                shared capacity at lower cost.
     * @return This pipe instance for method chaining.
     */
    fun setPerformanceConfig(latency: PerformanceConfigLatency): BedrockPipe
    {
        this.performanceConfig = PerformanceConfiguration { this.latency = latency }
        return this
    }

    /**
     * @return The current performance configuration, or null if not set.
     */
    fun getPerformanceConfig(): PerformanceConfiguration? = performanceConfig

    /**
     * Clears the performance configuration. Subsequent calls will use default
     * (service-decided) performance.
     */
    fun clearPerformanceConfig(): BedrockPipe
    {
        this.performanceConfig = null
        return this
    }

    /**
     * Per-call request metadata that flows to [CloudTrail][https://docs.aws.amazon.com/bedrock/latest/userguide/logging-cloudtrail.html]
     * invocation logs. Useful for cost attribution, multi-tenant routing
     * attribution, and request tracing across the request lifecycle. The map is
     * merged additively across calls to [setRequestMetadata] on the same pipe;
     * later calls override earlier values for the same key.
     */
    @kotlinx.serialization.Transient
    private var requestMetadata: MutableMap<String, String> = mutableMapOf()

    /**
     * Sets per-call request metadata that flows to CloudTrail invocation logs.
     * Merges [metadata] into the existing map; existing keys are overwritten.
     * Pass an empty map to leave existing entries untouched (use
     * [clearRequestMetadata] to reset).
     *
     * @param metadata Map of string key-value pairs. Keys are user-defined;
     *                 values are visible in CloudTrail.
     * @return This pipe instance for method chaining.
     */
    fun setRequestMetadata(metadata: Map<String, String>): BedrockPipe
    {
        this.requestMetadata.putAll(metadata)
        return this
    }

    /**
     * @return A defensive copy of the current per-call request metadata. The
     *         returned map is independent of the pipe's internal state — mutations
     *         on the returned map do NOT affect subsequent calls. The map is empty
     *         when no metadata has been set.
     */
    fun getRequestMetadata(): Map<String, String> = requestMetadata.toMap()

    /**
     * Clears all per-call request metadata.
     *
     * @return This pipe instance for method chaining.
     */
    fun clearRequestMetadata(): BedrockPipe
    {
        this.requestMetadata.clear()
        return this
    }

    /**
     * Server-side prompt template variables. When set, Bedrock performs prompt
     * template substitution on the server BEFORE sending the request to the
     * model. This is useful for stable prompt-cache keys — the template is
     * cacheable, only the variables change per-call.
     *
     * The map is merged additively across [setPromptVariables] calls; later
     * calls override earlier values for the same key. The user-facing getter
     * ([getPromptVariables]) returns null when no variables have ever been set,
     * and an empty defensive copy after [clearPromptVariables].
     */
    @kotlinx.serialization.Transient
    private var promptVariables: MutableMap<String, String>? = null

    /**
     * Sets server-side prompt template variables for substitution before the
     * request reaches the model. Merges [variables] into the existing map;
     * existing keys are overwritten. Pass an empty map to leave existing
     * entries untouched (use [clearPromptVariables] to reset).
     *
     * @param variables Map of variable-name to template-value pairs. The
     *                  variable names must match the `{{name}}` placeholders
     *                  in the model's prompt template.
     * @return This pipe instance for method chaining.
     */
    fun setPromptVariables(variables: Map<String, String>): BedrockPipe
    {
        val current = this.promptVariables ?: mutableMapOf()
        current.putAll(variables)
        this.promptVariables = current
        return this
    }

    /**
     * @return A defensive copy of the current prompt template variables, or
     *         null when no variables have ever been set on this pipe. The
     *         returned map (when non-null) is independent of the pipe's
     *         internal state — mutations on the returned map do NOT affect
     *         subsequent calls.
     */
    fun getPromptVariables(): Map<String, String>? = promptVariables?.toMap()

    /**
     * Clears all prompt template variables.
     *
     * @return This pipe instance for method chaining.
     */
    fun clearPromptVariables(): BedrockPipe
    {
        this.promptVariables = null
        return this
    }

    /**
     * Applies the pipe's [performanceConfig] to a finished [ConverseRequest], if set.
     * Used by extensions (e.g. [BedrockMultimodalPipe]) that build the request via
     * delegated [build*ConverseRequest] methods and still want a single, explicit
     * site where the wire-level performance config is folded in.
     *
     * Idempotent: if the request already has a performanceConfig, the value is
     * overwritten with the pipe's current setting. Safe to call when no
     * performanceConfig is set — returns the request unchanged.
     */
    protected fun applyPerformanceConfig(converseRequest: aws.sdk.kotlin.services.bedrockruntime.model.ConverseRequest): aws.sdk.kotlin.services.bedrockruntime.model.ConverseRequest {
        val cfg = performanceConfig ?: return converseRequest
        return converseRequest.copy { performanceConfig = cfg }
    }

    /**
     * Applies the pipe's [requestMetadata] to a finished [ConverseRequest], if any
     * entries are set. Used by extensions (e.g. [BedrockMultimodalPipe]) that build the
     * request via delegated [build*ConverseRequest] methods and want a single,
     * explicit site where the wire-level metadata is folded in (same defensive
     * pattern as [applyPerformanceConfig]).
     *
     * Idempotent: overwrites any metadata already set on the request. Safe to
     * call when no metadata has been configured — returns the request unchanged.
     */
    protected fun applyRequestMetadata(converseRequest: aws.sdk.kotlin.services.bedrockruntime.model.ConverseRequest): aws.sdk.kotlin.services.bedrockruntime.model.ConverseRequest {
        if (requestMetadata.isEmpty()) return converseRequest
        return converseRequest.copy { requestMetadata = this@BedrockPipe.requestMetadata.toMap() }
    }

    /**
     * Applies the pipe's [promptVariables] to a finished [ConverseRequest], if any
     * entries are set. Used by extensions (e.g. [BedrockMultimodalPipe]) that build
     * the request via delegated [build*ConverseRequest] methods and want a single,
     * explicit site where wire-level prompt template variables are folded in (same
     * defensive pattern as [applyRequestMetadata]).
     *
     * Idempotent: overwrites any promptVariables already set on the request. Safe
     * to call when no variables have been configured — returns the request
     * unchanged.
     */
    protected fun applyPromptVariables(converseRequest: aws.sdk.kotlin.services.bedrockruntime.model.ConverseRequest): aws.sdk.kotlin.services.bedrockruntime.model.ConverseRequest {
        val vars = promptVariables ?: return converseRequest
        if (vars.isEmpty()) return converseRequest
        return converseRequest.copy {
            promptVariables = vars.toPromptVariableValuesMap()
        }
    }

    /**
     * Wraps each `String` value in the pipe's user-facing promptVariables map into
     * the SDK's [aws.sdk.kotlin.services.bedrockruntime.model.PromptVariableValues]
     * sealed-class instance. The wire field on [aws.sdk.kotlin.services.bedrockruntime.model.ConverseRequest]
     * and [aws.sdk.kotlin.services.bedrockruntime.model.ConverseStreamRequest] is typed
     * `Map<String, PromptVariableValues>?` — the user-facing builder stores plain
     * `String` values and we wrap them into `PromptVariableValues.Text(value)`
     * at the wire boundary.
     */
    private fun Map<String, String>.toPromptVariableValuesMap(): Map<String, aws.sdk.kotlin.services.bedrockruntime.model.PromptVariableValues> =
        mapValues { (_, v) -> aws.sdk.kotlin.services.bedrockruntime.model.PromptVariableValues.Text(v) }

    /**
     * Canonical model identifier that the user asked for before inference profiles/ARN binding.
     * Used to keep the per-family builders and extractors aligned with the requested model.
     */
    @kotlinx.serialization.Transient
    private var requestedModelId: String = ""

    /**
     * Flag to enable Converse API instead of legacy Invoke API.
     * 
     * When true, uses the newer Converse API which provides:
     * - Unified interface across all model families
     * - Better support for multimodal content
     * - Structured message handling with system/user/assistant roles
     * - Enhanced tool calling capabilities
     * 
     * When false, uses the legacy Invoke API with model-specific JSON formats.
     * Some models may have better compatibility with one API over the other.
     * 
     * @see useConverseApi for enabling this mode
     * @see handleConverseGeneration for Converse API execution
     */
    @kotlinx.serialization.Serializable
    protected var useConverseApi: Boolean = false
    
    /**
     * Flag to enable streaming response mode.
     * 
     * When true, uses streaming APIs (InvokeModelWithResponseStream or ConverseStream)
     * to receive response tokens incrementally as they are generated. This provides:
     * - Lower perceived latency for long responses
     * - Real-time token delivery via callbacks
     * - Better user experience for interactive applications
     * 
     * When false, uses standard APIs that return complete responses.
     * Streaming may not be supported by all models or in all regions.
     * 
     * @see enableStreaming for activating streaming mode
     * @see setStreamingCallback for handling streamed tokens
     * @see executeInvokeStream for streaming implementation
     */
    @kotlinx.serialization.Serializable
    override var streamingEnabled: Boolean = false

    /**
     * Suspendable callback function for handling streaming response tokens.
     * 
     * Invoked for each token/chunk received during streaming operations.
     * The callback receives individual text deltas as they arrive from the model.
     * Must be suspendable to handle async operations within the callback.
     * 
     * Null when streaming is disabled or no callback is registered.
     * Automatically enables streaming when set via setStreamingCallback().
     * 
     * @see setStreamingCallback for registering callbacks
     * @see emitStreamingChunk for callback invocation
     */
    @kotlinx.serialization.Transient
    private var streamingCallback: (suspend (String) -> Unit)? = null
    
    /**
     * Tool definitions for Claude function calling capabilities.
     * 
     * Contains JSON objects defining available tools/functions that Claude models
     * can invoke during conversation. Each tool definition includes:
     * - Tool name and description
     * - Input schema with parameter definitions
     * - Required vs optional parameters
     * 
     * Empty list disables tool calling. Only supported by Claude models.
     * Tools are passed in the request and Claude can choose to invoke them.
     * 
     * @see setTools for configuring tool definitions
     * @see buildClaudeRequest for tool integration in requests
     */
    @kotlinx.serialization.Serializable
    private var toolUse: List<JsonObject> = emptyList()
    /**
     * Tool choice strategy for Claude function calling.
     * 
     * Controls how Claude selects and uses available tools:
     * - "auto": Claude decides whether to use tools based on context
     * - "any": Claude must use at least one tool in its response
     * - "tool": Claude must use the specific tool named in the choice
     * - Specific tool name: Forces Claude to use that particular tool
     * 
     * Null allows Claude full autonomy in tool usage decisions.
     * Only effective when toolUse contains tool definitions.
     * 
     * @see setToolChoice for configuring tool selection strategy
     * @see buildClaudeRequest for tool choice integration
     */
    @kotlinx.serialization.Serializable
    private var toolChoice: String? = null
    /**
     * Flag to enable prompt caching for supported models.
     * 
     * When true, enables caching of system prompts and context to reduce
     * processing time and costs for repeated similar requests. Caching:
     * - Stores processed prompt representations on AWS servers
     * - Reduces latency for subsequent requests with cached content
     * - Lowers token processing costs for cached portions
     * 
     * Currently supported by Claude models with "ephemeral" cache control.
     * Cache duration and policies are managed by AWS Bedrock.
     * 
     * @see enableCaching for activating cache mode
     * @see cacheControl for cache policy configuration
     */
    @kotlinx.serialization.Serializable
    private var enableCaching: Boolean = false
    /**
     * Cache control policy for prompt caching.
     * 
     * Specifies the caching behavior when enableCaching is true:
     * - "ephemeral": Short-term caching for immediate reuse within session
     * - Future policies may include "persistent" or custom durations
     * 
     * Null when caching is disabled. The cache policy affects:
     * - How long cached content remains available
     * - Cost implications for cache storage and retrieval
     * - Performance characteristics of cached vs uncached requests
     * 
     * @see enableCaching for cache activation with policy setting
     * @see buildClaudeRequest for cache control integration
     */
    @kotlinx.serialization.Serializable
    private var cacheControl: String? = null
    
    /**
     * Service tier for optimizing performance and cost.
     * 
     * Controls the priority and cost optimization for model inference:
     * - Reserved: Prioritized compute capacity with 99.5% uptime target
     * - Priority: Fastest response times for premium pricing
     * - Standard: Consistent performance for everyday AI tasks (default)
     * - Flex: Cost-effective processing with longer processing times
     * 
     * @see setServiceTier for configuring the service tier
     * @see BedrockPriorityTier for available tier options
     */
    @kotlinx.serialization.Serializable
    private var serviceTier: BedrockPriorityTier = BedrockPriorityTier.Standard
    
    /**
     * Guardrail identifier for content filtering and safety policies.
     * Can be guardrail ID or ARN.
     */
    @kotlinx.serialization.Serializable
    private var guardrailIdentifier: String = ""

    /**
     * Version of the guardrail to use. Can be version number or "DRAFT".
     */
    @kotlinx.serialization.Serializable
    private var guardrailVersion: String = ""

    /**
     * Guardrail trace setting for debugging guardrail decisions.
     * Values: "enabled", "disabled", "enabled_full"
     */
    @kotlinx.serialization.Serializable
    private var guardrailTrace: String = "disabled"

    /**
     * Sets the AWS region for Bedrock API calls.
     * 
     * Configures which AWS region will be used for all Bedrock operations.
     * Different regions have different model availability, pricing, and latency.
     * Some models are region-restricted (e.g., GPT-OSS only in us-west-2).
     * 
     * Must be called before init() to take effect. Region changes after
     * initialization require re-initialization of the Bedrock client.
     * 
     * @param region AWS region code (e.g., "us-east-1", "eu-west-1", "ap-southeast-1")
     * @return This pipe instance for method chaining
     * @see init for region validation and client initialization
     */
    fun setRegion(region: String): BedrockPipe {
        // Store the region for later use during client initialization
        this.region = region
        return this
    }
    
    /**
     * Sets the read timeout for Bedrock API calls.
     * 
     * Controls how long the HTTP client waits for responses before timing out.
     * Critical for models with long inference times like Claude 3.7 Sonnet and Claude 4.
     * 
     * Recommended values:
     * - 60-300 seconds: Fast models (Nova Micro, Llama small)
     * - 600-1800 seconds: Standard models (Claude Sonnet, GPT-OSS)
     * - 3600+ seconds: Slow models (Claude 3.7 Sonnet, Claude 4)
     * 
     * Must be set before init() to take effect.
     * 
     * @param timeoutSeconds Timeout in seconds (minimum 30, recommended 3600 for safety)
     * @return This pipe instance for method chaining
     * @see init for timeout application to HTTP client
     */
    open fun setReadTimeout(timeoutSeconds: Long): BedrockPipe {
        // Store timeout for HTTP client configuration during init()
        this.readTimeoutSeconds = timeoutSeconds
        return this
    }
    
    /**
     * Enables Converse API for supported models.
     * 
     * Switches from legacy Invoke API to the newer Converse API which provides:
     * - Unified request/response format across all model families
     * - Better structured conversation handling with roles
     * - Enhanced multimodal content support
     * - Improved tool calling and function integration
     * - More consistent error handling and response parsing
     * 
     * Some models may have better compatibility or features with Converse API.
     * Can be used with streaming via ConverseStream endpoint.
     * 
     * @return This pipe instance for method chaining
     * @see handleConverseGeneration for Converse API implementation
     * @see generateWithConverseApi for unified Converse handling
     */
    fun useConverseApi(): BedrockPipe {
        // Enable Converse API mode for all subsequent requests
        this.useConverseApi = true
        return this
    }
    
    /**
     * Adds tool definitions for Claude function calling.
     * 
     * Configures available tools that Claude models can invoke during conversation.
     * Each tool definition should be a JSON object containing:
     * - "name": Tool identifier
     * - "description": What the tool does
     * - "input_schema": JSON schema defining parameters
     * 
     * Example tool definition:
     * ```json
     * {
     *   "name": "calculator",
     *   "description": "Performs mathematical calculations",
     *   "input_schema": {
     *     "type": "object",
     *     "properties": {
     *       "expression": {"type": "string", "description": "Math expression to evaluate"}
     *     },
     *     "required": ["expression"]
     *   }
     * }
     * ```
     * 
     * Only supported by Claude models. Tools are included in requests automatically.
     * 
     * @param tools List of tool definitions as JSON objects
     * @return This pipe instance for method chaining
     * @see setToolChoice for controlling tool selection behavior
     * @see buildClaudeRequest for tool integration in requests
     */
    fun setTools(tools: List<JsonObject>): BedrockPipe {
        // Store tool definitions for inclusion in Claude requests
        this.toolUse = tools
        return this
    }
    
    /**
     * Sets tool choice strategy for Claude.
     * 
     * Controls how Claude selects and uses available tools from the toolUse list:
     * 
     * - "auto": Claude autonomously decides whether to use tools based on context
     * - "any": Claude must use at least one available tool in its response
     * - "tool": Claude must use a tool (specific tool can be named)
     * - Specific tool name: Forces Claude to use that exact tool
     * 
     * Tool choice only applies when tools are defined via setTools().
     * Invalid tool names or choices may cause request failures.
     * 
     * @param choice Tool selection strategy ("auto", "any", "tool", or specific tool name)
     * @return This pipe instance for method chaining
     * @see setTools for defining available tools
     * @see buildClaudeRequest for tool choice implementation
     */
    fun setToolChoice(choice: String): BedrockPipe {
        // Store tool choice strategy for Claude requests
        this.toolChoice = choice
        return this
    }
    
    /**
     * Enables prompt caching for Claude.
     * 
     * Activates caching of system prompts and context to improve performance
     * and reduce costs for repeated similar requests. Caching benefits:
     * 
     * - Faster response times for cached content
     * - Lower token processing costs for cached portions
     * - Reduced computational overhead on AWS servers
     * 
     * Currently supports "ephemeral" caching which stores content temporarily
     * for reuse within the same session or short time window.
     * 
     * Cache effectiveness depends on prompt similarity and reuse patterns.
     * Not all content may be cacheable depending on AWS policies.
     * 
     * @param control Cache control type ("ephemeral" is currently supported)
     * @return This pipe instance for method chaining
     * @see buildClaudeRequest for cache control integration
     * @see buildNovaRequest for Nova caching support
     */
    fun enableCaching(control: String = "ephemeral"): BedrockPipe {
        // Enable caching with specified control policy
        this.enableCaching = true
        this.cacheControl = control
        return this
    }

    /**
     * Sets the service tier for optimizing performance and cost.
     * 
     * Configures the priority level for model inference requests:
     * - Reserved: Prioritized compute with 99.5% uptime (requires AWS account team access)
     * - Priority: Fastest response times at premium pricing
     * - Standard: Consistent performance for everyday tasks (default)
     * - Flex: Cost-effective processing with longer processing times
     * 
     * Service tier affects request prioritization, response times, and pricing.
     * On-demand quota is shared across Priority, Standard, and Flex tiers.
     * 
     * @param tier The service tier to use for inference requests
     * @return This pipe instance for method chaining
     * @see BedrockPriorityTier for available tier options
     */
    /**
     * Sets the guardrail to use for content filtering and safety policies.
     * Guardrails evaluate both user inputs and model responses against configured policies
     * including content filters, denied topics, sensitive information filters, and word filters.
     *
     * @param identifier The guardrail identifier (ID or ARN)
     * @param version The guardrail version to use (version number or "DRAFT")
     * @param enableTrace Enable guardrail tracing for debugging (default: false)
     * @return This BedrockPipe instance for method chaining
     *
     * @see clearGuardrail to remove guardrail configuration
     * @see applyGuardrailStandalone for standalone content evaluation
     *
     * @since Requires bedrock:ApplyGuardrail IAM permission
     */
    fun setGuardrail(identifier: String, version: String = "DRAFT", enableTrace: Boolean = false): BedrockPipe {
        this.guardrailIdentifier = identifier
        this.guardrailVersion = version
        this.guardrailTrace = if (enableTrace) "enabled" else "disabled"
        return this
    }

    /**
     * Enables full guardrail tracing which includes both detected and non-detected content
     * for enhanced debugging. Only applies to content filters, denied topics, sensitive
     * information PII detection, and contextual grounding policies.
     *
     * @return This BedrockPipe instance for method chaining
     */
    fun enableFullGuardrailTrace(): BedrockPipe {
        this.guardrailTrace = "enabled_full"
        return this
    }

    /**
     * Clears the guardrail configuration, disabling content filtering.
     *
     * @return This BedrockPipe instance for method chaining
     */
    fun clearGuardrail(): BedrockPipe {
        this.guardrailIdentifier = ""
        this.guardrailVersion = ""
        this.guardrailTrace = "disabled"
        return this
    }

    /**
     * @return The currently configured guardrail identifier (ID or ARN), or empty
     *         string if no guardrail is configured. Reads [guardrailIdentifier].
     */
    fun getGuardrailIdentifier(): String = guardrailIdentifier

    /**
     * Evaluates content against the configured guardrail without invoking foundation models.
     * This allows independent content validation at any stage of your application flow.
     *
     * @param content The text content to evaluate
     * @param source Whether content is from user input ("INPUT") or model output ("OUTPUT")
     * @param fullOutput Return full assessment including non-detected content for debugging
     * @return ApplyGuardrailResponse containing action taken and detailed assessments
     *
     * @throws IllegalStateException if guardrail is not configured
     * @throws IllegalArgumentException if client is not initialized
     *
     * @see setGuardrail to configure guardrail before calling this method
     *
     * @since Requires bedrock:ApplyGuardrail IAM permission
     */
    suspend fun applyGuardrailStandalone(
        content: String,
        source: String = "INPUT",
        fullOutput: Boolean = false
    ): ApplyGuardrailResponse? {
        // Validate guardrail configuration
        if (guardrailIdentifier.isEmpty()) {
            trace(TraceEventType.API_CALL_FAILURE, TracePhase.EXECUTION,
                  metadata = mapOf("error" to "Guardrail not configured"))
            throw IllegalStateException("Guardrail must be configured before calling applyGuardrailStandalone. Use setGuardrail() first.")
        }

        // Validate client initialization
        val client = bedrockClient ?: run {
            trace(TraceEventType.API_CALL_FAILURE, TracePhase.EXECUTION,
                  metadata = mapOf("error" to "Client not initialized"))
            throw IllegalArgumentException("BedrockPipe must be initialized before applying guardrails. Call init() first.")
        }

        trace(TraceEventType.API_CALL_START, TracePhase.EXECUTION,
              metadata = mapOf(
                  "method" to "applyGuardrailStandalone",
                  "guardrailId" to guardrailIdentifier,
                  "guardrailVersion" to guardrailVersion,
                  "source" to source,
                  "contentLength" to content.length,
                  "fullOutput" to fullOutput
              ))

        return try {
            val request = ApplyGuardrailRequest {
                this.guardrailIdentifier = this@BedrockPipe.guardrailIdentifier
                this.guardrailVersion = this@BedrockPipe.guardrailVersion
                this.source = GuardrailContentSource.fromValue(source)
                this.content = listOf(
                    GuardrailContentBlock.Text(
                        GuardrailTextBlock {
                            this.text = content
                        }
                    )
                )
            }

            val response = client.applyGuardrail(request)

            trace(TraceEventType.API_CALL_SUCCESS, TracePhase.EXECUTION,
                  metadata = mapOf(
                      "action" to response.action.toString(),
                      "outputCount" to (response.outputs?.size ?: 0) as Any,
                      "hasAssessments" to (response.assessments?.isNotEmpty() ?: false) as Any
                  ))

            response

        } catch (e: Exception) {
            trace(TraceEventType.API_CALL_FAILURE, TracePhase.EXECUTION,
                  metadata = mapOf("error" to (e.message ?: "Unknown error") as Any), error = e)
            null
        }
    }

    /**
     * Pre-flight guardrail check using [invokeGuardrailChecks] (added in
     * the current aws-sdk-kotlin bedrockruntime generation, an operation introduced to support
     * inline guardrail policy evaluation without invoking any model).
     *
     * The current `InvokeGuardrailChecksRequest` has a fundamentally different
     * shape than the older `ApplyGuardrailRequest`: it takes inline `checks`
     * (a policy config specifying which categories/types to evaluate) and
     * `messages` (a list of role+content messages), NOT the managed
     * `guardrailIdentifier`/`guardrailVersion`/`source`/`content` of the
     * managed-guardrail-by-ID API. For managed-guardrail evaluation, use
     * [applyGuardrailStandalone] instead.
     *
     * This implementation honours the [setGuardrail] precondition as a guard:
     * if no guardrail has been configured on the pipe, the method throws
     * [IllegalStateException] rather than silently no-op (silent no-op would
     * let unsafe prompts through without a guardrail). The wire-level request
     * uses only the inline API; the configured identifier/version is not
     * sent.
     *
     * @param content The content to screen. Only the text portion is included
     *                as a single User-role message in the request.
     * @return [aws.sdk.kotlin.services.bedrockruntime.model.InvokeGuardrailChecksResponse]
     *         containing the assessments for each configured policy, or null
     *         if the call failed (no client, transport error, etc.).
     * @throws IllegalStateException If no guardrail has been configured via
     *         [setGuardrail].
     * @see setGuardrail to satisfy the precondition before calling this method.
     * @see applyGuardrailStandalone for managed-guardrail standalone evaluation.
     * @since Requires the current aws-sdk-kotlin bedrockruntime generation or later.
     */
    suspend fun applyGuardrailPrecheck(
        content: MultimodalContent
    ): aws.sdk.kotlin.services.bedrockruntime.model.InvokeGuardrailChecksResponse?
    {
        if(guardrailIdentifier.isEmpty())
        {
            throw IllegalStateException(
                "Guardrail must be configured before calling applyGuardrailPrecheck. Use setGuardrail() first."
            )
        }

        return try
        {
            val request = aws.sdk.kotlin.services.bedrockruntime.model.InvokeGuardrailChecksRequest {
                messages = listOf(
                    aws.sdk.kotlin.services.bedrockruntime.model.GuardrailChecksMessage {
                        role = aws.sdk.kotlin.services.bedrockruntime.model.GuardrailChecksRole.User
                        this.content = listOf(
                            aws.sdk.kotlin.services.bedrockruntime.model.GuardrailChecksContentBlock.Text(content.text)
                        )
                    }
                )
            }
            bedrockClient?.invokeGuardrailChecks(request)
        }
        catch(e: Exception)
        {
            trace(TraceEventType.API_CALL_FAILURE, TracePhase.EXECUTION,
                  error = e,
                  metadata = mapOf(
                      "method" to "applyGuardrailPrecheck",
                      "guardrailIdentifier" to guardrailIdentifier
                  ))
            null
        }
    }

    fun setServiceTier(tier: BedrockPriorityTier): BedrockPipe
    {
        this.serviceTier = tier
        return this
    }

    /**
     * Maps BedrockPriorityTier enum to AWS SDK ServiceTierType.
     * Protected to allow subclasses like BedrockMultimodalPipe to access it.
     */
    protected fun mapServiceTier(): ServiceTierType
    {
        return when(serviceTier)
        {
            BedrockPriorityTier.Reserved -> ServiceTierType.Reserved
            BedrockPriorityTier.Priority -> ServiceTierType.Priority
            BedrockPriorityTier.Standard -> ServiceTierType.Default
            BedrockPriorityTier.Flex -> ServiceTierType.Flex
        }
    }

    /**
     * Enables streaming mode without assigning a chunk callback.
     * 
     * Activates streaming response delivery where tokens are received incrementally
     * as the model generates them, rather than waiting for the complete response.
     * 
     * Benefits of streaming:
     * - Lower perceived latency for long responses
     * - Real-time token delivery for interactive applications
     * - Better user experience with progressive content display
     * 
     * Without a callback, streaming still improves response timing but tokens
     * are collected internally and returned as a complete string.
     * 
     * @param callback Optional suspendable function that processes each text chunk
     * @param showReasoning If true, attempts to propagate streaming settings to CoT reasoning pipes
     * @param streamReasoning If true, internal model reasoning chunks will also be emitted to callbacks
     * @return This pipe instance for method chaining
     * @see setStreamingCallback for handling individual tokens
     * @see executeInvokeStream for streaming implementation
     */
    fun enableStreaming(
        callback: (suspend (String) -> Unit)? = null,
        showReasoning: Boolean = false,
        streamReasoning: Boolean = true
    ): BedrockPipe {
        this.streamingEnabled = true
        this.streamModelReasoning = streamReasoning

        if(callback != null)
        {
            streamingCallbackManager?.removeCallback(callback)
            this.streamingCallback = callback
            addCallbackToDescendants(callback)
        }

        // Descendant recursion starts below this pipe so this callback uses
        // only the legacy parent-side delivery path.
        @Suppress("UNUSED_PARAMETER")
        val unused = showReasoning

        return this
    }

    /**
     * Disables streaming mode and clears any registered callbacks.
     * 
     * Switches back to standard (non-streaming) API calls where the complete
     * response is received in a single operation. This mode:
     * 
     * - Uses InvokeModel instead of InvokeModelWithResponseStream
     * - Uses Converse instead of ConverseStream
     * - Returns complete responses without incremental delivery
     * - May have higher perceived latency for long responses
     * 
     * Also clears any previously registered streaming callbacks to prevent
     * memory leaks or unexpected callback invocations.
     * 
     * @return This pipe instance for method chaining
     * @see enableStreaming for re-enabling streaming mode
     */
    fun disableStreaming(): BedrockPipe {
        // Disable streaming and clear callback to prevent memory leaks
        this.streamingEnabled = false
        this.streamingCallback = null
        streamingCallbackManager?.clearCallbacks()
        listOfNotNull(validatorPipe, transformationPipe, branchPipe, reasoningPipe).forEach { child ->
            (child as? BedrockPipe)?.disableStreaming()
        }
        return this
    }

    /**
     * Clears Bedrock's legacy callback field as part of the shared recursive
     * TPipe callback cleanup path.
     */
    override fun clearStreamingCallbackState()
    {
        streamingCallback = null
        super.clearStreamingCallbackState()
    }

    /**
     * Removes one callback from Bedrock's legacy callback field and all
     * recursively propagated callback managers.
     *
     * The legacy field is compared by reference so removing one session's
     * callback cannot clear a different callback with equivalent behavior.
     * Streaming remains enabled because other callbacks may still be active.
     * The traversal mirrors [addCallbackToDescendants], including cycle
     * protection and propagation gates for child and reasoning pipes.
     *
     * @param callback Suspendable callback to remove
     */
    override fun removeStreamingCallbackRecursivelyInternal(
        callback: suspend (String) -> Unit,
        visited: MutableSet<String>,
        propagateToChildren: Boolean,
        propagateToReasoning: Boolean,
    )
    {
        if(!visited.add(pipeId)) return

        if(streamingCallback === callback)
        {
            streamingCallback = null
        }
        removeCallbackFromManagerByIdentity(callback)

        if(propagateToChildren)
        {
            listOfNotNull(validatorPipe, transformationPipe, branchPipe).forEach { child ->
                if(child is BedrockPipe)
                {
                    child.removeStreamingCallbackRecursivelyInternal(
                        callback,
                        visited,
                        propagateToChildren,
                        propagateToReasoning,
                    )
                }
                else
                {
                    child.removeStreamingCallbackRecursively(
                        callback,
                        visited,
                        propagateToChildren,
                        propagateToReasoning,
                    )
                }
            }
        }

        if(propagateToReasoning)
        {
            reasoningPipe?.let { reasoning ->
                if(reasoning is BedrockPipe)
                {
                    reasoning.removeStreamingCallbackRecursivelyInternal(
                        callback,
                        visited,
                        propagateToChildren,
                        propagateToReasoning,
                    )
                }
                else
                {
                    reasoning.removeStreamingCallbackRecursively(
                        callback,
                        visited,
                        propagateToChildren,
                        propagateToReasoning,
                    )
                }
            }
        }
    }

    /**
     * Removes a callback manager entry only when the stored function object is
     * the requested callback instance.
     */
    private fun removeCallbackFromManagerByIdentity(callback: suspend (String) -> Unit)
    {
        val manager = streamingCallbackManager ?: return
        val registered = manager.getCallbacks().firstOrNull { it === callback } ?: return
        manager.removeCallback(registered)
    }

    /**
     * Adds a streaming callback to descendant pipes (validator, transformation,
     * branch, reasoning) without registering on this pipe's own manager.
     *
     * Mirrors the recursion intent of [com.TTT.Pipe.Pipe.propagateStreamingCallback]
     * but skips self-registration. Bedrock's emitStreamingChunk override fires both
     * the legacy `streamingCallback` field AND the manager's emitToAll; the legacy
     * field already carries the parent-side callback, so propagating to self would
     * cause the same lambda to fire twice when the parent emits a chunk.
     *
     * @param callback Suspendable callback to propagate
     * @param propagateToChildren Whether to propagate to validator, transformation,
     *                            and branch pipes. Defaults to true.
     * @param propagateToReasoning Whether to propagate to the reasoning pipe.
     *                             Defaults to true.
     * @param registerThis Internal recursion flag used when visiting a
     *                     descendant BedrockPipe.
     */
    private fun addCallbackToDescendants(
        callback: suspend (String) -> Unit,
        propagateToChildren: Boolean = true,
        propagateToReasoning: Boolean = true,
        visited: MutableSet<String> = mutableSetOf(),
        registerThis: Boolean = false,
    )
    {
        if(!visited.add(pipeId)) return

        if(registerThis)
        {
            if(streamingCallback !== callback)
            {
                obtainStreamingCallbackManager().addCallback(callback)
            }
            setStreamingEnabled(true)
        }

        if(propagateToChildren)
        {
            listOfNotNull(validatorPipe, transformationPipe, branchPipe).forEach { child ->
                if(child is BedrockPipe)
                {
                    child.addCallbackToDescendants(
                        callback,
                        propagateToChildren,
                        propagateToReasoning,
                        visited,
                        true,
                    )
                }
                else
                {
                    child.propagateStreamingCallback(
                        callback,
                        visited,
                        propagateToChildren,
                        propagateToReasoning,
                    )
                }
            }
        }

        if(propagateToReasoning)
        {
            reasoningPipe?.let { reasoning ->
                if(reasoning is BedrockPipe)
                {
                    reasoning.addCallbackToDescendants(
                        callback,
                        propagateToChildren,
                        propagateToReasoning,
                        visited,
                        true,
                    )
                }
                else
                {
                    reasoning.propagateStreamingCallback(
                        callback,
                        visited,
                        propagateToChildren,
                        propagateToReasoning,
                    )
                }
            }
        }
    }

    /**
     * Registers a suspendable callback invoked for each streamed text delta.
     *
     * Sets up a callback function that receives individual token chunks as they
     * arrive from the streaming API. The callback must be suspendable to handle
     * async operations like UI updates, logging, or further processing.
     *
     * Callback characteristics:
     * - Invoked once per token/chunk received
     * - Receives raw text deltas (not cumulative text)
     * - Must handle suspending operations properly
     * - Should be fast to avoid blocking the stream
     *
     * Automatically enables streaming mode when a callback is registered.
     * Exceptions in the callback are caught and traced but don't stop streaming.
     *
     * @param callback Suspendable function that processes each text chunk
     * @param propagateToChildren Whether to propagate the callback to validator,
     *                            transformation, and branch pipes. Defaults to true.
     * @param propagateToReasoning Whether to propagate the callback to the reasoning
     *                             pipe. Defaults to true.
     * @return This pipe instance for method chaining
     * @see emitStreamingChunk for callback invocation mechanism
     * @see executeInvokeStream for streaming implementation
     */
    fun setStreamingCallback(
        callback: suspend (String) -> Unit,
        propagateToChildren: Boolean = true,
        propagateToReasoning: Boolean = true,
    ): BedrockPipe {
        streamingCallbackManager?.removeCallback(callback)
        this.streamingCallback = callback
        this.streamingEnabled = true
        addCallbackToDescendants(callback, propagateToChildren, propagateToReasoning)
        return this
    }

    /**
     * Convenience overload for non-suspending callbacks.
     *
     * Wraps a regular (non-suspending) callback function to work with the
     * streaming system. Useful for simple callbacks that don't need async operations:
     *
     * - UI updates that are synchronous
     * - Simple logging or printing
     * - Basic text accumulation or processing
     *
     * The callback is automatically wrapped in a suspending lambda for compatibility
     * with the streaming infrastructure. For async operations, use the suspending
     * version of setStreamingCallback instead.
     *
     * @param callback Regular function that processes each text chunk
     * @param propagateToChildren Whether to propagate the callback to validator,
     *                            transformation, and branch pipes. Defaults to true.
     * @param propagateToReasoning Whether to propagate the callback to the reasoning
     *                             pipe. Defaults to true.
     * @return This pipe instance for method chaining
     * @see setStreamingCallback for suspendable callback version
     */
    fun setStreamingCallback(
        callback: (String) -> Unit,
        propagateToChildren: Boolean = true,
        propagateToReasoning: Boolean = true,
    ): BedrockPipe {
        val wrapped: suspend (String) -> Unit = { chunk -> callback(chunk) }
        streamingCallbackManager?.removeCallback(wrapped)
        this.streamingCallback = wrapped
        this.streamingEnabled = true
        addCallbackToDescendants(wrapped, propagateToChildren, propagateToReasoning)
        return this
    }

    /**
     * Configures multiple streaming callbacks using builder pattern.
     *
     * Allows registering multiple independent callbacks to receive streaming chunks.
     * Each callback can perform different operations (UI updates, logging, metrics)
     * without interfering with each other. Supports configurable execution mode
     * (sequential or concurrent) and automatic error isolation.
     *
     * Propagation to descendant pipes can be gated via
     * [StreamingCallbackBuilder.propagateToChildren] and
     * [StreamingCallbackBuilder.propagateToReasoning].
     *
     * Example usage:
     * ```
     * pipe.streamingCallbacks {
     *     propagateToReasoning = false
     *     propagateToChildren = true
     *     add { chunk -> print(chunk) }
     *     add { chunk -> logToFile(chunk) }
     *     concurrent()
     * }
     * ```
     *
     * @param builder Lambda that configures the StreamingCallbackBuilder
     * @return This pipe instance for method chaining
     */
    fun streamingCallbacks(builder: StreamingCallbackBuilder.() -> Unit): BedrockPipe
    {
        val callbackBuilder = StreamingCallbackBuilder()
        callbackBuilder.builder()
        val manager = callbackBuilder.build()
        val callbacks = manager.getCallbacks()
        streamingCallbackManager = manager
        callbacks.forEach { callback ->
            propagateStreamingCallback(
                callback,
                mutableSetOf(),
                callbackBuilder.propagateToChildren,
                callbackBuilder.propagateToReasoning,
            )
        }
        streamingEnabled = true
        return this
    }
    

    
    /**
     * Initializes the Bedrock client and resolves model configuration.
     * 
     * Performs comprehensive setup for AWS Bedrock integration:
     * 
     * 1. **Inference Profile Resolution**: Loads ~/.aws/inference.txt mappings
     *    and resolves model IDs to inference profile ARNs for provisioned throughput
     * 
     * 2. **Model Validation**: Sets default model if none specified and validates
     *    region requirements for specific models (e.g., GPT-OSS requires us-west-2)
     * 
     * 3. **Client Initialization**: Creates BedrockRuntimeClient with:
     *    - Configured region and timeout settings
     *    - OkHttpEngine for reliable HTTP transport
     *    - Extended timeouts for slow models (Claude 3.7 Sonnet, Claude 4)
     * 
     * Must be called before any text generation operations. Subsequent calls
     * will reinitialize the client with current configuration.
     * 
     * @return This pipe instance for method chaining
     * @throws Exception If client initialization fails or credentials are invalid
     * @see bedrockEnv.loadInferenceConfig for inference profile loading
     * @see generateText for client usage in API calls
     */
    override suspend fun init(): Pipe
    {
        super.init()

        // Load inference profile mappings from ~/.aws/inference.txt
        // This allows mapping model IDs to provisioned throughput ARNs
        bedrockEnv.loadInferenceConfig()
        
        // Track what the user actually requested so we can keep the family-aware builders working
        requestedModelId = model

        // Resolve model to inference profile if configured
        if(model.isNotEmpty())
        {
            // Check if this model has a configured inference profile
            val inferenceId = bedrockEnv.getInferenceProfileId(model)
            if(!inferenceId.isNullOrEmpty())
            {
                // Use inference profile ARN instead of direct model ID
                // This enables provisioned throughput for better performance
                model = bedrockEnv.resolveInferenceProfileForRegion(inferenceId, region)
            }
        }

        else
        {
            // Set default model if none specified
            // Claude 3 Sonnet provides good balance of capability and speed
            requestedModelId = "anthropic.claude-3-sonnet-20240229-v1:0"
            model = requestedModelId
        }
        
        // Validate GPT-OSS region requirement
        if(model.contains("openai.gpt-oss") && region.lowercase() != "us-west-2")
        {
            // GPT-OSS models are only available in us-west-2 region
            // Force region change to ensure API calls succeed
            region = "us-west-2" //Force to us-west-2 since that's the only supported region for gpt.
        }
        
        // Initialize AWS Bedrock Runtime client with timeout configuration
        // For Claude 3.7 Sonnet and Claude 4 models, AWS recommends increasing
        // the read timeout to at least 60 minutes (3600 seconds) as inference can take up to 60 minutes.
        bedrockClient = BedrockRuntimeClient {
            // Set the AWS region for all API calls
            region = this@BedrockPipe.region
            
            // Check bedrockEnv for programmatically set credentials
            val (accessKey, secretKey) = bedrockEnv.getKeys()
            if(accessKey.isNotEmpty() && secretKey.isNotEmpty())
            {
                credentialsProvider = StaticCredentialsProvider(
                    Credentials(accessKey, secretKey)
                )
            }
            // Otherwise uses default credential chain automatically
            
            // Configure HTTP client with extended timeouts for slow models
            httpClient(OkHttpEngine) {
                // Socket read timeout for receiving response data
                socketReadTimeout = readTimeoutSeconds.seconds
                // Connection timeout for establishing initial connection
                connectTimeout = 60.seconds
            }
        }

        return this
    }




    /**
     * Generates text using AWS Bedrock foundation models with automatic API selection.
     * 
     * **Core Functionality:**
     * - Supports both Invoke API and Converse API endpoints with automatic fallback
     * - Handles model-specific request formatting and response parsing
     * - Provides comprehensive error recovery and graceful degradation
     * - Supports streaming and non-streaming response modes
     * 
     * **API Selection Logic:**
     * - Uses Converse API when useConverseApi is enabled
     * - Falls back to Invoke API for DeepSeek models if Converse fails
     * - Automatically handles model-specific request/response formats
     * 
     * **Supported Models:**
     * - Anthropic Claude (all versions including 3.7 Sonnet, Claude 4)
     * - Amazon Nova (Micro, Lite, Pro, Premier)
     * - OpenAI GPT-OSS with Harmony reasoning
     * - DeepSeek R1 with reasoning content
     * - Meta Llama, Mistral, Cohere Command, AI21 Jamba
     * - Amazon Titan, Qwen3 with thinking mode
     * 
     * @param promptInjector User input text to be processed by the model
     * @return Generated text response from the model, or empty string on error
     * @throws Exception Catches all exceptions and returns empty string for graceful degradation
     * @see handleConverseGeneration for Converse API implementation
     * @see extractTextFromResponse for response parsing
     * @see isMaxTokenStopReason for overflow detection
     */
    override suspend fun generateText(promptInjector: String): String
    {
        // Initialize comprehensive tracing for this API call
        trace(TraceEventType.API_CALL_START, TracePhase.EXECUTION,
              metadata = mapOf(
                  "method" to "generateText",
                  "model" to model,
                  "region" to region,
                  "useConverseApi" to useConverseApi,
                  "promptLength" to promptInjector.length
              ))
        
        return try 
        {
            // Ensure the Bedrock client was properly initialized during init()
            val client = bedrockClient ?: run {
                trace(TraceEventType.API_CALL_FAILURE, TracePhase.EXECUTION,
                      metadata = mapOf("error" to "Client not initialized"))
                return ""
            }
            
            val fullPrompt = promptInjector
            val requestedModelId = getRequestedModelId()
            
            // Use unified implementation
            val result = executeBedrockApi(client, requestedModelId, fullPrompt)
            
            // Add comprehensive tracing with reasoning metadata (preserve generateText's detailed tracing)
            val responseMetadata = mutableMapOf<String, Any>(
                "responseLength" to result.text.length,
                "success" to true
            )
            
            if(result.modelReasoning.isNotEmpty())
            {
                responseMetadata["reasoningContent"] = result.modelReasoning
                responseMetadata["modelSupportsReasoning"] = true
                responseMetadata["reasoningEnabled"] = useModelReasoning
                responseMetadata["reasoningLength"] = result.modelReasoning.length
                responseMetadata["hasReasoning"] = true
            }
            else
            {
                responseMetadata["hasReasoning"] = false
            }
            
            trace(TraceEventType.API_CALL_SUCCESS, TracePhase.EXECUTION, 
                  metadata = responseMetadata)
            
            result.text
        } 
        catch(e: Exception)
        {
            // Call exception function if set to allow user handling of API errors
            exceptionFunction?.invoke(MultimodalContent(promptInjector), e)
            
            trace(TraceEventType.API_CALL_FAILURE, TracePhase.EXECUTION,
                  error = e,
                  metadata = mapOf(
                      "errorType" to (e::class.simpleName ?: "Unknown"),
                      "errorMessage" to (e.message ?: "Unknown error")
                  ))
            ""
        }
    }
    
    /**
     * Generates multimodal content using AWS Bedrock foundation models.
     * 
     * Processes multimodal input and returns both generated text and reasoning content.
     * Uses the same model-specific request building logic as generateText but populates
     * both text and modelReasoning fields in the returned MultimodalContent.
     * 
     * For reasoning-capable models (Qwen3, DeepSeek R1, GPT-OSS), the reasoning
     * content is extracted and included regardless of the useModelReasoning flag.
     * 
     * @param content Multimodal content containing text and/or binary data
     * @return Generated multimodal content with both text and modelReasoning populated
     * @see generateText for core generation logic
     * @see extractReasoningContent for reasoning extraction
     */
    override suspend fun generateContent(content: MultimodalContent): MultimodalContent
    {
        trace(TraceEventType.API_CALL_START, TracePhase.EXECUTION,
              content = content,
              metadata = mapOf(
                  "method" to "generateContent",
                  "hasText" to content.text.isNotEmpty(),
                  "hasBinaryContent" to content.binaryContent.isNotEmpty(),
                  "delegateToGenerateText" to false
              ))
        
        return try {
            // Ensure the Bedrock client was properly initialized during init()
            val client = bedrockClient ?: run {
                trace(TraceEventType.API_CALL_FAILURE, TracePhase.EXECUTION,
                      metadata = mapOf("error" to "Client not initialized"))
                return MultimodalContent("")
            }
            
            val fullPrompt = if(!useConverseApi &&
                ConverseHistoryMessageBuilder.hasStructuredHistory(content) &&
                !content.text.contains("[CONVERSATION HISTORY]"))
            {
                val historyBlock = "[CONVERSATION HISTORY]\n${com.TTT.Util.serializeConverseHistory(content.context.converseHistory)}\n[/CONVERSATION HISTORY]"
                if(content.text.isNotBlank()) "${content.text}\n\n$historyBlock" else historyBlock
            }

            else
            {
                content.text
            }
            val requestedModelId = getRequestedModelId()

            // Use unified implementation
            val result = executeBedrockApi(client, requestedModelId, fullPrompt, content)
            
            trace(TraceEventType.API_CALL_SUCCESS, TracePhase.EXECUTION, result,
                  metadata = mapOf(
                      "responseLength" to result.text.length,
                      "reasoningLength" to result.modelReasoning.length,
                      "hasReasoning" to result.modelReasoning.isNotEmpty()
                  ))
            result
            
        }
        catch(e: Exception)
        {
            // Call exception function if set to allow user handling of API errors
            exceptionFunction?.invoke(content, e)
            
            trace(TraceEventType.API_CALL_FAILURE, TracePhase.EXECUTION, error = e)
            MultimodalContent("")
        }
    }
    
    /**
     * Unified internal method for executing Bedrock API calls.
     * This method contains all the shared logic for both generateText() and generateContent().
     * 
     * @param client The BedrockRuntimeClient instance
     * @param requestedModelId The original model identifier used for model-family format selection
     * @param fullPrompt The complete prompt to send to the model
     * @return MultimodalContent containing both text and reasoning
     */
    private suspend fun executeBedrockApi(
        client: BedrockRuntimeClient,
        requestedModelId: String,
        fullPrompt: String,
        structuredContent: MultimodalContent? = null
    ): MultimodalContent
    {
        val targetModelId = model.ifEmpty { requestedModelId }
        
        // Use unified result object
        var result = if(useConverseApi)
        {
            // Converse API path — pass requestedModelId for format selection, targetModelId for the API call
            generateWithConverseApi(client, requestedModelId, targetModelId, fullPrompt, structuredContent)
        }
        else
        {
            // Legacy Invoke API path
            executeInvokeApi(client, requestedModelId, targetModelId, fullPrompt)
        }
        
        // Final common processing: ensures reasoning is extracted and traced
        result = splitInterleavedReasoning(result)
        
        return result
    }

    /**
     * Internal helper for the Invoke API path of executeBedrockApi.
     */
    private suspend fun executeInvokeApi(
        client: BedrockRuntimeClient,
        requestedModelId: String,
        targetModelId: String,
        fullPrompt: String
    ): MultimodalContent {
        // Build model-specific JSON request based on the model family
        trace(TraceEventType.API_CALL_START, TracePhase.EXECUTION,
              metadata = mapOf(
                  "step" to "buildRequest",
                  "modelId" to requestedModelId,
                  "resolvedModelId" to targetModelId
              ))
        
        val requestJson = when
        {
            requestedModelId.contains("openai.gpt-oss") -> buildGptOssRequest(fullPrompt)
            requestedModelId.contains("amazon.nova") -> buildNovaRequest(fullPrompt)
            requestedModelId.contains("minimax") -> buildMiniMaxRequest(fullPrompt)
            requestedModelId.contains("moonshot.kimi") -> buildKimiRequest(fullPrompt)
            requestedModelId.contains("anthropic.claude") -> buildClaudeRequest(fullPrompt)
            requestedModelId.contains("amazon.titan") -> buildTitanRequest(fullPrompt)
            requestedModelId.contains("ai21.j2") -> buildJurassicRequest(fullPrompt)
            requestedModelId.contains("cohere.command") -> buildCohereRequest(fullPrompt)
            requestedModelId.contains("meta.llama") -> buildLlamaRequest(fullPrompt)
            requestedModelId.contains("mistral") -> buildMistralRequest(fullPrompt)
            requestedModelId.contains("qwen") -> buildQwenRequest(fullPrompt)
            isGlmModel(requestedModelId) -> buildGlmRequest(fullPrompt)
            requestedModelId.contains("deepseek") -> 
            {
                buildDeepSeekRequest(fullPrompt)
            }
            else -> buildGenericRequest(fullPrompt)
        }
        
        // Attempt streaming if enabled
        if(streamingEnabled)
        {
            val streamingResult = executeInvokeStream(client, targetModelId, requestJson)
            if(streamingResult != null)
            {
                return streamingResult
            }
        }
        
        // Execute the Invoke API call
        trace(TraceEventType.API_CALL_START, TracePhase.EXECUTION,
              metadata = mapOf("step" to "invokeModel", "requestSize" to requestJson.length))
        
        val invokeRequest = InvokeModelRequest {
            this.modelId = targetModelId
            body = requestJson.toByteArray()
            contentType = "application/json"
            serviceTier = mapServiceTier()
            applyRequestMetadata()

            // Add guardrail configuration if set
            if (this@BedrockPipe.guardrailIdentifier.isNotEmpty()) {
                this.guardrailIdentifier = this@BedrockPipe.guardrailIdentifier
                this.guardrailVersion = this@BedrockPipe.guardrailVersion
                this.trace = aws.sdk.kotlin.services.bedrockruntime.model.Trace.fromValue(guardrailTrace)
            }
        }

        val response = client.invokeModel(invokeRequest)
        val responseBody = response.body?.let { String(it) } ?: ""
        
        // Extract text and reasoning content
        val extractedText = extractTextFromResponse(responseBody, requestedModelId)
        val reasoningContent = extractReasoningContent(responseBody, requestedModelId)
        
        // Collect comprehensive metadata about the response for tracing
        val responseMetadata = mutableMapOf<String, Any>(
            "responseLength" to extractedText.length,
            "responseBodySize" to responseBody.length,
            "success" to true,
            "apiType" to "InvokeAPI"
        )
        
        // Add reasoning metadata if reasoning content was found
        if(reasoningContent.isNotEmpty())
        {
            responseMetadata["reasoningContent"] = reasoningContent
            responseMetadata["modelSupportsReasoning"] = true
            responseMetadata["reasoningEnabled"] = useModelReasoning
        }
        
        // Extract stop reason
        val stopReason = extractStopReasonFromInvokeResponse(responseBody, requestedModelId)
        if(stopReason.isNotEmpty())
        {
            responseMetadata["stopReason"] = stopReason
        }
        
        // Check for max token overflow
        val isMaxTokenOverflow = isMaxTokenStopReason(stopReason)
        if(isMaxTokenOverflow)
        {
            responseMetadata["maxTokenOverflow"] = true
            
            if(allowMaxTokenOverflow && extractedText.isNotEmpty())
            {
                trace(TraceEventType.API_CALL_SUCCESS, TracePhase.EXECUTION, 
                      metadata = responseMetadata + mapOf("overflowAllowed" to true))
            }
            else if(!allowMaxTokenOverflow)
            {
                trace(TraceEventType.API_CALL_FAILURE, TracePhase.EXECUTION,
                      error = RuntimeException("Max tokens exceeded"),
                      metadata = responseMetadata + mapOf("overflowAllowed" to false))
                return MultimodalContent("")
            }
            else
            {
                trace(TraceEventType.API_CALL_FAILURE, TracePhase.EXECUTION,
                      error = RuntimeException("Max tokens exceeded with no content output"),
                      metadata = responseMetadata + mapOf("overflowAllowed" to true, "noContent" to true))
                return MultimodalContent("")
            }
        }
        
        // Extract token usage
        extractTokenUsageFromInvokeResponse(responseBody, requestedModelId)?.let { usage ->
            responseMetadata.putAll(usage)
        }
        
        val result = MultimodalContent(text = extractedText, modelReasoning = reasoningContent)
        
        // Trace successful completion
        trace(TraceEventType.API_CALL_SUCCESS, TracePhase.EXECUTION, result, metadata = responseMetadata)
        
        return result
    }
    
    /**
     * Aborts the current Bedrock API call. Since the AWS SDK respects coroutine
     * cancellation, super.abort() will handle the primary cancellation.
     *
     * The PIPE_FAILURE trace emitted here fires once per ancestor that cancels.
     * Downstream consumers can use the trace metadata to distinguish an
     * ancestor-cancel from a self-abort.
     */
    override suspend fun abort() {
        trace(TraceEventType.PIPE_FAILURE, TracePhase.EXECUTION,
              metadata = mapOf("action" to "abort", "provider" to "Bedrock"))
        super.abort()
    }

    /**
     * Configures context window truncation settings based on the current model's capabilities.
     * 
     * Sets model-specific context window sizes and truncation strategies to maximize
     * context utilization while staying within model limits. Each model family has
     * different context window sizes and optimal truncation approaches.
     * 
     * Context window sizes (in thousands of tokens):
     * - Claude models: 200K tokens
     * - Nova Micro: 128K, Nova Lite/Pro: 300K, Nova Premier: 1M
     * - Llama models: 8K tokens  
     * - GPT-OSS: 128K tokens
     * - Qwen3: 32K (small) or 128K (large) tokens
     * 
     * @return This pipe instance for method chaining
     * @see ContextWindowSettings for available truncation strategies
     */
    override fun truncateModuleContext(): Pipe {
        trace(TraceEventType.CONTEXT_TRUNCATE, TracePhase.CONTEXT_PREPARATION,
              metadata = mapOf(
                  "contextWindowSize" to contextWindowSize,
                  "truncateAsString" to truncateContextAsString,
                  "contextWindowTruncation" to contextWindowTruncation.name
              ))

        // Apply user-supplied TruncationSettings override from TokenBudgetSettings BEFORE the model-default
        // when block runs. This guard ensures user-specified tokenizer tuning survives whatever the provider's
        // model-default reset would otherwise apply on this call (and re-applies at runtime in generateText()).
        tokenBudgetSettings?.truncationSettings?.let { settings ->
            multiplyWindowSizeBy = settings.multiplyWindowSizeBy
            countSubWordsInFirstWord = settings.countSubWordsInFirstWord
            favorWholeWords = settings.favorWholeWords
            countOnlyFirstWordFound = settings.countOnlyFirstWordFound
            splitForNonWordChar = settings.splitForNonWordChar
            alwaysSplitIfWholeWordExists = settings.alwaysSplitIfWholeWordExists
            countSubWordsIfSplit = settings.countSubWordsIfSplit
            nonWordSplitCount = settings.nonWordSplitCount
            tokenCountingBias = settings.tokenCountingBias
            loreBookFillMode = settings.fillMode
            loreBookFillAndSplitMode = settings.fillAndSplitMode
            return this
        }

        // Use default Claude model if none specified
        val modelId = model.ifEmpty { "anthropic.claude-3-sonnet-20240229-v1:0" }
        
        // Configure truncation settings based on model family capabilities
        when
        {
            modelId.contains("anthropic.claude") -> {
                contextWindowTruncation = ContextWindowSettings.TruncateTop
                countSubWordsInFirstWord = true
                favorWholeWords = true
                countOnlyFirstWordFound = false
                splitForNonWordChar = true
                alwaysSplitIfWholeWordExists = false
                countSubWordsIfSplit = true
                nonWordSplitCount = 2
                // Binary: Anthropic Claude 3 patch formula `min(ceil(W/28) * ceil(H/28), 1568)`.
                // Tier-1 override populated at 1024x1024 baseline (1,369 tokens). Operators with
                // varying resolutions should override per-resolution via TruncationSettings.
            }
            modelId.contains("google.gemma-3") -> {
                contextWindowTruncation = ContextWindowSettings.TruncateTop
                countSubWordsInFirstWord = true
                favorWholeWords = true
                countOnlyFirstWordFound = false
                splitForNonWordChar = true
                alwaysSplitIfWholeWordExists = false
                countSubWordsIfSplit = true
                nonWordSplitCount = 2
            }
            modelId.contains("voxtral") -> {
                contextWindowTruncation = ContextWindowSettings.TruncateTop
                countSubWordsInFirstWord = true
                favorWholeWords = true
                countOnlyFirstWordFound = false
                splitForNonWordChar = true
                alwaysSplitIfWholeWordExists = false
                countSubWordsIfSplit = true
                nonWordSplitCount = 2
            }
            modelId.contains("mistral") -> {
                contextWindowTruncation = ContextWindowSettings.TruncateTop
                countSubWordsInFirstWord = true
                favorWholeWords = true
                countOnlyFirstWordFound = false
                splitForNonWordChar = true
                alwaysSplitIfWholeWordExists = false
                countSubWordsIfSplit = true
                nonWordSplitCount = 2
            }
            modelId.contains("amazon.nova-micro") -> {
                contextWindowTruncation = ContextWindowSettings.TruncateTop
                countSubWordsInFirstWord = true
                favorWholeWords = true
                countOnlyFirstWordFound = false
                splitForNonWordChar = true
                alwaysSplitIfWholeWordExists = false
                countSubWordsIfSplit = true
                nonWordSplitCount = 2
            }
            modelId.contains("amazon.nova-lite") || modelId.contains("amazon.nova-pro") -> {
                contextWindowTruncation = ContextWindowSettings.TruncateTop
                countSubWordsInFirstWord = true
                favorWholeWords = true
                countOnlyFirstWordFound = false
                splitForNonWordChar = true
                alwaysSplitIfWholeWordExists = false
                countSubWordsIfSplit = true
                nonWordSplitCount = 2
            }
            modelId.contains("amazon.nova-premier") -> {
                contextWindowTruncation = ContextWindowSettings.TruncateTop
                countSubWordsInFirstWord = true
                favorWholeWords = true
                countOnlyFirstWordFound = false
                splitForNonWordChar = true
                alwaysSplitIfWholeWordExists = false
                countSubWordsIfSplit = true
                nonWordSplitCount = 2
            }
            modelId.contains("meta.llama") -> {
                contextWindowTruncation = ContextWindowSettings.TruncateTop
                countSubWordsInFirstWord = true
                favorWholeWords = true
                countOnlyFirstWordFound = false
                splitForNonWordChar = true
                alwaysSplitIfWholeWordExists = false
                countSubWordsIfSplit = true
                nonWordSplitCount = 2
            }
            modelId.contains("ai21.jamba") -> {
                contextWindowTruncation = ContextWindowSettings.TruncateTop
                countSubWordsInFirstWord = true
                favorWholeWords = true
                countOnlyFirstWordFound = false
                splitForNonWordChar = true
                alwaysSplitIfWholeWordExists = false
                countSubWordsIfSplit = true
                nonWordSplitCount = 2
            }
            modelId.contains("qwen") -> {
                // Tuned with TPipe-Tuner's built-in stress string at an exact 631-token target.
                contextWindowTruncation = ContextWindowSettings.TruncateTop
                countSubWordsInFirstWord = true
                favorWholeWords = false
                countOnlyFirstWordFound = false
                splitForNonWordChar = true
                alwaysSplitIfWholeWordExists = false
                countSubWordsIfSplit = false
                nonWordSplitCount = 2
                tokenCountingBias = QWEN_TUNED_TOKEN_COUNTING_BIAS
            }
            isKimiModel(modelId) -> {
                contextWindowTruncation = ContextWindowSettings.TruncateTop
                countSubWordsInFirstWord = true
                favorWholeWords = true
                countOnlyFirstWordFound = false
                splitForNonWordChar = true
                alwaysSplitIfWholeWordExists = false
                countSubWordsIfSplit = true
                nonWordSplitCount = 2
            }
            modelId.contains("minimax") -> {
                contextWindowTruncation = ContextWindowSettings.TruncateTop
                countSubWordsInFirstWord = true
                favorWholeWords = true
                countOnlyFirstWordFound = false
                splitForNonWordChar = true
                alwaysSplitIfWholeWordExists = false
                countSubWordsIfSplit = true
                nonWordSplitCount = 2
            }
            modelId.contains("deepseek") -> {
                when {
                    isDeepSeekR1(modelId) -> {
                        // R1 settings — contextWindowSize and multiplyWindowSizeBy left for user configuration
                        contextWindowTruncation = ContextWindowSettings.TruncateTop
                        countSubWordsInFirstWord = true
                        favorWholeWords = true
                        countOnlyFirstWordFound = false
                        splitForNonWordChar = true
                        alwaysSplitIfWholeWordExists = false
                        countSubWordsIfSplit = false
                        nonWordSplitCount = 2
                    }

                    isDeepSeekV31(modelId) -> {
                        // V3.1 settings — contextWindowSize and multiplyWindowSizeBy left for user configuration
                        contextWindowTruncation = ContextWindowSettings.TruncateTop
                        countSubWordsInFirstWord = true
                        favorWholeWords = true
                        countOnlyFirstWordFound = false
                        splitForNonWordChar = true
                        alwaysSplitIfWholeWordExists = false
                        countSubWordsIfSplit = false
                        nonWordSplitCount = 2
                    }

                    else -> {
                        // Default DeepSeek settings — contextWindowSize left for user configuration
                        contextWindowTruncation = ContextWindowSettings.TruncateTop
                    }
                }
            }
            modelId.contains("writer.palmyra-x4") -> {
                // contextWindowSize left for user configuration
                contextWindowTruncation = ContextWindowSettings.TruncateTop
                countSubWordsInFirstWord = true
                favorWholeWords = true
                countOnlyFirstWordFound = false
                splitForNonWordChar = true
                alwaysSplitIfWholeWordExists = false
                countSubWordsIfSplit = true
                nonWordSplitCount = 2
            }
            modelId.contains("writer.palmyra-x5") -> {
                contextWindowTruncation = ContextWindowSettings.TruncateTop
                countSubWordsInFirstWord = true
                favorWholeWords = true
                countOnlyFirstWordFound = false
                splitForNonWordChar = true
                alwaysSplitIfWholeWordExists = false
                countSubWordsIfSplit = true
                nonWordSplitCount = 2
            }
            modelId.contains("nvidia.nemotron") -> {
                contextWindowTruncation = ContextWindowSettings.TruncateTop
                countSubWordsInFirstWord = true
                favorWholeWords = true
                countOnlyFirstWordFound = false
                splitForNonWordChar = true
                alwaysSplitIfWholeWordExists = false
                countSubWordsIfSplit = true
                nonWordSplitCount = 2
            }
            modelId.contains("openai.gpt-oss") -> {
                // contextWindowSize left for user configuration
                contextWindowTruncation = ContextWindowSettings.TruncateTop
                countSubWordsInFirstWord = true
                favorWholeWords = true
                countOnlyFirstWordFound = false
                splitForNonWordChar = true
                alwaysSplitIfWholeWordExists = false
                countSubWordsIfSplit = true
                nonWordSplitCount = 2
            }
            isGlmModel(modelId) -> {
                // contextWindowSize and multiplyWindowSizeBy left for user configuration
                contextWindowTruncation = ContextWindowSettings.TruncateTop
                countSubWordsInFirstWord = true
                favorWholeWords = true
                countOnlyFirstWordFound = false
                splitForNonWordChar = true
                alwaysSplitIfWholeWordExists = false
                countSubWordsIfSplit = true
                nonWordSplitCount = 2
            }
            modelId.contains("amazon.nova-2-multimodal-embeddings") -> {
                contextWindowTruncation = ContextWindowSettings.TruncateTop
                countSubWordsInFirstWord = true
                favorWholeWords = true
                countOnlyFirstWordFound = false
                splitForNonWordChar = true
                alwaysSplitIfWholeWordExists = false
                countSubWordsIfSplit = true
                nonWordSplitCount = 2
                // Binary: AWS bills image input per-image flat (1 token). Audio/video path
                // is 12.5 tokens/sec (same FlexiCodec as Voxtral) but requires duration
                // metadata; the current BpeEncoder interface does not expose raw bytes,
                // so this tier-1 override only covers the image case. Audio/video
                // should be pre-resolved by the caller via TruncationSettings.binaryMimeOverride.
            }
            modelId.contains("amazon.nova-2-sonic") -> {
                contextWindowTruncation = ContextWindowSettings.TruncateTop
                countSubWordsInFirstWord = true
                favorWholeWords = true
                countOnlyFirstWordFound = false
                splitForNonWordChar = true
                alwaysSplitIfWholeWordExists = false
                countSubWordsIfSplit = true
                nonWordSplitCount = 2
            }
            modelId.contains("amazon.nova-sonic") -> {
                contextWindowTruncation = ContextWindowSettings.TruncateTop
                countSubWordsInFirstWord = true
                favorWholeWords = true
                countOnlyFirstWordFound = false
                splitForNonWordChar = true
                alwaysSplitIfWholeWordExists = false
                countSubWordsIfSplit = true
                nonWordSplitCount = 2
            }
            modelId.contains("amazon.nova-canvas") -> {
                contextWindowTruncation = ContextWindowSettings.TruncateTop
                countSubWordsInFirstWord = true
                favorWholeWords = true
                countOnlyFirstWordFound = false
                splitForNonWordChar = true
                alwaysSplitIfWholeWordExists = false
                countSubWordsIfSplit = true
                nonWordSplitCount = 2
            }
            modelId.contains("amazon.nova-reel") -> {
                contextWindowTruncation = ContextWindowSettings.TruncateTop
                countSubWordsInFirstWord = true
                favorWholeWords = true
                countOnlyFirstWordFound = false
                splitForNonWordChar = true
                alwaysSplitIfWholeWordExists = false
                countSubWordsIfSplit = true
                nonWordSplitCount = 2
                // Binary: Nova Reel conditioning image. AWS does not publish a per-image cost;
                // 1,000-token placeholder.
            }
            modelId.contains("amazon.titan-embed-image") -> {
                contextWindowTruncation = ContextWindowSettings.TruncateTop
                countSubWordsInFirstWord = true
                favorWholeWords = true
                countOnlyFirstWordFound = false
                splitForNonWordChar = true
                alwaysSplitIfWholeWordExists = false
                countSubWordsIfSplit = true
                nonWordSplitCount = 2
            }
        }
        // Per-model binary TruncationSettings overrides. The framework's getTruncationSettings()
        // reads from the user-supplied `tokenBudgetSettings.truncationSettings` (a nested
        // TruncationSettings inside the TokenBudgetSettings). The pipe itself does NOT
        // have its own `truncationSettings` field -- the binary* fields exist ONLY on the
        // TruncationSettings data class. So we set the binary* fields on the
        // `tokenBudgetSettings.truncationSettings` (creating it if null) so the framework's
        // getTruncationSettings() returns it correctly downstream.
        //
        // Tier-1 (binaryMimeOverride) is the only working path because the current BpeEncoder
        // interface receives base64-encoded text chunks, not raw bytes, so dimension/duration
        // metadata is unreachable through it. Operators with varying-resolution images should
        // populate binaryMimeOverride per-resolution via the user-supplied TruncationSettings.
        val binarySettings = when
        {
            modelId.contains("anthropic.claude") ->
                TruncationSettings(
                    binaryTokenEstimation = BinaryEstimationMode.HYBRID,
                    binaryMimeOverride = mapOf(
                        "image/jpeg" to 1369,
                        "image/png" to 1369,
                        "image/gif" to 1369,
                        "image/webp" to 1369,
                        "application/pdf" to 1369
                    ),
                    binaryEncoderThresholdBytes = 0,
                    binaryFudgeFactor = 1.0
                )
            modelId.contains("google.gemma-3") ->
                TruncationSettings(
                    binaryTokenEstimation = BinaryEstimationMode.HYBRID,
                    binaryMimeOverride = mapOf(
                        "image/jpeg" to 256,
                        "image/png" to 256,
                        "image/webp" to 256,
                        "image/gif" to 256
                    )
                )
            modelId.contains("voxtral") ->
                TruncationSettings(
                    binaryTokenEstimation = BinaryEstimationMode.HYBRID
                )
            modelId.contains("mistral") ->
                TruncationSettings(
                    binaryTokenEstimation = BinaryEstimationMode.HYBRID,
                    binaryMimeOverride = mapOf(
                        "image/jpeg" to 4159,
                        "image/png" to 4159,
                        "image/webp" to 4159
                    )
                )
            modelId.contains("qwen") ->
                TruncationSettings(
                    binaryTokenEstimation = BinaryEstimationMode.HYBRID,
                    binaryMimeOverride = mapOf(
                        "image/jpeg" to 1024,
                        "image/png" to 1024,
                        "image/webp" to 1024
                    )
                )
            isKimiModel(modelId) ->
                TruncationSettings(
                    binaryTokenEstimation = BinaryEstimationMode.HYBRID,
                    binaryMimeOverride = mapOf(
                        "image/jpeg" to 1369,
                        "image/png" to 1369,
                        "image/webp" to 1369
                    ),
                    binaryEncoderThresholdBytes = 0,
                    binaryFudgeFactor = 1.05
                )
            modelId.contains("writer.palmyra-x5") || modelId.contains("writer.palmyra-vision") ->
                TruncationSettings(
                    binaryTokenEstimation = BinaryEstimationMode.HYBRID,
                    binaryMimeOverride = mapOf(
                        "image/jpeg" to 1728,
                        "image/png" to 1728
                    ),
                    binaryFudgeFactor = 1.10
                )
            modelId.contains("nvidia.nemotron") ->
                TruncationSettings(
                    binaryTokenEstimation = BinaryEstimationMode.HYBRID,
                    binaryMimeOverride = mapOf(
                        "image/jpeg" to 1280,
                        "image/png" to 1280
                    )
                )
            modelId.contains("amazon.titan-embed-image") ->
                TruncationSettings(
                    binaryTokenEstimation = BinaryEstimationMode.HYBRID,
                    binaryMimeOverride = mapOf(
                        "image/jpeg" to 1,
                        "image/png" to 1
                    )
                )
            modelId.contains("amazon.nova-2-multimodal-embeddings") ->
                TruncationSettings(
                    binaryTokenEstimation = BinaryEstimationMode.HYBRID,
                    binaryMimeOverride = mapOf(
                        "image/jpeg" to 1,
                        "image/png" to 1,
                        "image/webp" to 1
                    )
                )
            modelId.contains("amazon.nova-2-sonic") ->
                TruncationSettings(
                    binaryTokenEstimation = BinaryEstimationMode.HYBRID
                )
            modelId.contains("amazon.nova-sonic") ->
                TruncationSettings(
                    binaryTokenEstimation = BinaryEstimationMode.HYBRID
                )
            modelId.contains("amazon.nova-canvas") ->
                TruncationSettings(
                    binaryTokenEstimation = BinaryEstimationMode.HYBRID,
                    binaryMimeOverride = mapOf(
                        "image/jpeg" to 1000,
                        "image/png" to 1000
                    )
                )
            modelId.contains("amazon.nova-reel") ->
                TruncationSettings(
                    binaryTokenEstimation = BinaryEstimationMode.HYBRID,
                    binaryMimeOverride = mapOf(
                        "image/jpeg" to 1000,
                        "image/png" to 1000
                    )
                )
            else -> null
        }
        if(binarySettings != null)
        {
            // Merge the per-model binary settings into the user's TokenBudgetSettings.
            // If no tokenBudgetSettings exists, we cannot create one (TokenBudgetSettings
            // is a complex data class with multiPageBudgetStrategy etc.). Operators must
            // supply tokenBudgetSettings for binary token counting to take effect at runtime.
            tokenBudgetSettings?.let { tbs ->
                tbs.truncationSettings = binarySettings
            }
        }
        
        if(truncateContextAsString)
        {
            contextWindow.combineAndTruncateAsString(
                userPrompt,
                contextWindowSize,
                multiplyWindowSizeBy,
                contextWindowTruncation,
                countSubWordsInFirstWord,
                favorWholeWords,
                countOnlyFirstWordFound,
                splitForNonWordChar,
                alwaysSplitIfWholeWordExists,
                countSubWordsIfSplit,
                nonWordSplitCount
            )

        }
        else
        {
            contextWindow.selectAndTruncateContext(
                userPrompt,
                contextWindowSize,
                multiplyWindowSizeBy,
                contextWindowTruncation,
                countSubWordsInFirstWord,
                favorWholeWords,
                countOnlyFirstWordFound,
                splitForNonWordChar,
                alwaysSplitIfWholeWordExists,
                countSubWordsIfSplit,
                nonWordSplitCount,
                tokenCountingBias
            )
        }

        return this
    }

    /**
     * Suspend-safe truncation delegate. Inherits the base class default at Pipe.kt which
     * simply forwards to the synchronous truncateModuleContext(). The base behavior is
     * sufficient because the per-model TruncationSettings are pure CPU work (no remote
     * calls); remote-aware lorebook selection happens in a separate path that overrides
     * this function only when needed.
     *
     * @return This pipe instance for method chaining.
     */
    override suspend fun truncateModuleContextSuspend(): Pipe
    {
        return truncateModuleContext()
    }
    
    /**
     * Builds request JSON for Amazon Nova models.
     * 
     * Uses Nova's Converse API format with system and messages arrays.
     * Maps TPipe parameters to Nova's inferenceConfig structure.
     * Supports prompt caching for Nova models.
     * 
     * @param prompt The formatted prompt text
     * @return JSON request string for Nova models
     */
    fun buildNovaRequest(prompt: String): String
    {
        val requestedModelId = getRequestedModelId()
        val novaReasoning = buildNovaReasoningConfig(requestedModelId)
        val highReasoning = shouldSkipNovaMaxTokens(requestedModelId)
        val toolConfig = buildNovaToolConfig()
        val messages = mutableListOf<JsonObject>()
        
        messages.add(buildJsonObject {
            put("role", "user")
            putJsonArray("content") {
                add(buildJsonObject {
                    put("text", prompt)
                    if(enableCaching && cacheControl != null)
                    {
                        putJsonObject("cache_control") {
                            put("type", cacheControl)
                        }
                    }
                })
            }
        })
        
        return buildJsonObject {
            if(systemPrompt.isNotEmpty())
            {
                putJsonArray("system") {
                    add(buildJsonObject {
                        put("text", systemPrompt)
                        if(enableCaching && cacheControl != null)
                        {
                            putJsonObject("cache_control") {
                                put("type", cacheControl)
                            }
                        }
                    })
                }
            }
            put("messages", JsonArray(messages))
            putJsonObject("inferenceConfig") {
                if(!highReasoning && maxTokens > 0)
                {
                    if(maxTokens > 0) put("maxTokens", maxTokens)
                }
                if(!highReasoning && temperature > 0) put("temperature", temperature)
                if(!highReasoning && topP > 0) put("topP", topP)
                if(!highReasoning && topK > 0) put("topK", if(topK > 128) 128 else topK)
                if(stopSequences.isNotEmpty()) put("stopSequences", JsonArray(stopSequences.map { JsonPrimitive(it) }))
                novaReasoning?.let { put("reasoningConfig", it.json) }
            }
            toolConfig?.let { put("toolConfig", it) }
        }.toString()
    }

    /**
     * Builds request JSON for MiniMax M2 models.
     *
     * These models are reasoning-first and emit interleaved <think> blocks.
     * We keep the same Converse-style requests as Nova/Kimi and push reasoning
     * parameters plus tool configs into `additionalModelRequestFields` so Bedrock
     * can emit both normal text and reasoning detail payloads.
     */
    fun buildMiniMaxRequest(prompt: String): String
    {
        val toolConfig = buildNovaToolConfig()
        val additionalFields = buildMiniMaxAdditionalModelRequestFieldsJson(toolConfig)
        val messages = mutableListOf<JsonObject>()

        messages.add(buildJsonObject {
            put("role", "user")
            putJsonArray("content") {
                add(buildJsonObject {
                    put("text", prompt)
                    if(enableCaching && cacheControl != null)
                    {
                        putJsonObject("cache_control") {
                            put("type", cacheControl)
                        }
                    }
                })
            }
        })

        val systemMessages = mutableListOf<JsonObject>()
        if(systemPrompt.isNotEmpty())
        {
            systemMessages.add(buildJsonObject {
                put("text", systemPrompt)
                if(enableCaching && cacheControl != null)
                {
                    putJsonObject("cache_control") {
                        put("type", cacheControl)
                    }
                }
            })
        }

        if(!pcpContext.tpipeOptions.isEmpty())
        {
            systemMessages.add(buildJsonObject {
                put("text", "Available tools: ${com.TTT.Util.serialize(pcpContext, false)}\n\nEach tool's parameters include an \"isRequired\" field - you MUST provide all parameters where isRequired is true, while parameters where isRequired is false are optional and may be omitted.")
            })
        }

        return buildJsonObject {
            if(systemMessages.isNotEmpty())
            {
                putJsonArray("system") {
                    systemMessages.forEach { add(it) }
                }
            }
            put("messages", JsonArray(messages))
            putJsonObject("inferenceConfig") {
                if(maxTokens > 0) put("maxTokens", maxTokens)
                if(temperature > 0) put("temperature", temperature)
                if(topP > 0) put("topP", topP)
                if(stopSequences.isNotEmpty()) put("stopSequences", JsonArray(stopSequences.map { JsonPrimitive(it) }))
            }
            additionalFields?.let { put("additionalModelRequestFields", it) }
        }.toString()
    }

    private fun buildMiniMaxAdditionalModelRequestFieldsJson(toolConfig: JsonObject?): JsonObject?
    {
        if(topK <= 0 && !useModelReasoning && toolConfig == null)
        {
            return null
        }

        return buildJsonObject {
            if(topK > 0) put("topK", topK)
            if(useModelReasoning) put("reasoning_split", JsonPrimitive(true))
            toolConfig?.let { put("toolConfig", it) }
        }
    }
    
    /**
     * Builds request JSON for Anthropic Claude models.
     * 
     * Creates Messages API format with system and user messages.
     * Includes generation parameters and Claude-specific features like
     * tools, caching, and tool choice configuration.
     * 
     * @param prompt The formatted prompt text
     * @return JSON request string for Claude models
     * @see setTools for tool configuration
     * @see enableCaching for cache control
     */
    fun buildClaudeRequest(prompt: String): String {
        val messages = mutableListOf<JsonObject>()

        messages.add(buildJsonObject {
            put("role", "user")
put("content", if(enableCaching && cacheControl != null) {
                JsonArray(listOf(buildJsonObject {
                    put("type", "text")
                    put("text", prompt)
                    putJsonObject("cache_control") {
                        put("type", cacheControl)
                    }
                }))
            }
            else
            {
                JsonPrimitive(prompt)
            })
        })
        
        return buildJsonObject {
            put("anthropic_version", "bedrock-2023-05-31")
            put("max_tokens", maxTokens)
            if(systemPrompt.isNotEmpty())
            {
put("system", if(enableCaching && cacheControl != null) {
                    JsonArray(listOf(buildJsonObject {
                        put("type", "text")
                        put("text", systemPrompt)
                        putJsonObject("cache_control") {
                            put("type", cacheControl)
                        }
                    }))
                }
                else
                {
                    JsonPrimitive(systemPrompt)
                })
            }
            put("messages", JsonArray(messages))
            if(toolUse.isNotEmpty()) put("tools", JsonArray(toolUse))
            if(toolChoice != null) put("tool_choice", buildJsonObject {
                put("type", toolChoice)
            })
            
            // Add thinking configuration for Claude extended thinking
            if(useModelReasoning)
            {
                put("thinking", buildJsonObject {
                    put("type", "enabled")
                    val budgetTokens = modelReasoningSettingsV2.takeIf { it > 0 }?.coerceAtMost(maxTokens) ?: 4000
                    put("budget_tokens", budgetTokens)
                })
            }
            
            if(temperature > 0) put("temperature", temperature)
            if(topP > 0) put("top_p", topP)
            if(stopSequences.isNotEmpty()) put("stop_sequences", JsonArray(stopSequences.map { JsonPrimitive(it) }))
        }.toString()
    }
    
    /**
     * Builds request JSON for Amazon Titan models.
     * 
     * Uses Titan's text generation format with inputText and textGenerationConfig.
     * Maps TPipe parameters to Titan-specific parameter names.
     * 
     * @param prompt The formatted prompt text
     * @return JSON request string for Titan models
     */
    private fun buildTitanRequest(prompt: String): String
    {
        return buildJsonObject {
            put("inputText", composeLegacyPrompt(prompt))
            putJsonObject("textGenerationConfig") {
                put("maxTokenCount", maxTokens)
                if(temperature > 0) put("temperature", temperature)
                if(topP > 0) put("topP", topP)
                if(stopSequences.isNotEmpty()) put("stopSequences", JsonArray(stopSequences.map { JsonPrimitive(it) }))
            }
        }.toString()
    }
    
    /**
     * Builds request JSON for AI21 Jurassic models.
     * 
     * Uses AI21's simple prompt format with generation parameters.
     * 
     * @param prompt The formatted prompt text
     * @return JSON request string for Jurassic models
     */
    private fun buildJurassicRequest(prompt: String): String
    {
        return buildJsonObject {
            put("prompt", composeLegacyPrompt(prompt))
            if(maxTokens > 0) put("maxTokens", maxTokens)
            if(temperature > 0) put("temperature", temperature)
            if(topP > 0) put("topP", topP)
            if(stopSequences.isNotEmpty()) put("stopSequences", JsonArray(stopSequences.map { JsonPrimitive(it) }))
        }.toString()
    }
    
    /**
     * Builds request JSON for Cohere Command models.
     * 
     * Uses Cohere's generation format with prompt and parameters.
     * Maps topP to 'p' and topK to 'k' per Cohere API requirements.
     * 
     * @param prompt The formatted prompt text
     * @return JSON request string for Cohere models
     */
    private fun buildCohereRequest(prompt: String): String
    {
        return buildJsonObject {
            put("prompt", composeLegacyPrompt(prompt))
            put("max_tokens", maxTokens)
            if(temperature > 0) put("temperature", temperature)
            if(topP > 0) put("p", topP)
            if(topK > 0) put("k", topK)
            if(stopSequences.isNotEmpty()) put("stop_sequences", JsonArray(stopSequences.map { JsonPrimitive(it) }))
        }.toString()
    }
    
    /**
     * Builds request JSON for Meta Llama models.
     * 
     * Uses Llama's generation format with prompt and max_gen_len parameter.
     * 
     * @param prompt The formatted prompt text
     * @return JSON request string for Llama models
     */
    private fun buildLlamaRequest(prompt: String): String
    {
        return buildJsonObject {
            put("prompt", composeLlamaPrompt(prompt))
            put("max_gen_len", maxTokens)
            if(temperature > 0) put("temperature", temperature)
            if(topP > 0) put("top_p", topP)
        }.toString()
    }
    
    /**
     * Builds request JSON for Mistral models.
     * 
     * Uses Mistral's generation format with prompt and generation parameters.
     * Uses 'stop' instead of 'stop_sequences' for stop tokens.
     * 
     * @param prompt The formatted prompt text
     * @return JSON request string for Mistral models
     */
    private fun buildMistralRequest(prompt: String): String {
        return buildJsonObject {
            put("prompt", composeMistralPrompt(prompt))
            put("max_tokens", maxTokens)
            if(temperature > 0) put("temperature", temperature)
            if(topP > 0) put("top_p", topP)
            if(topK > 0) put("top_k", topK)
            if(stopSequences.isNotEmpty()) put("stop", JsonArray(stopSequences.map { JsonPrimitive(it) }))
        }.toString()
    }
    
    /**
     * Builds request JSON for OpenAI GPT-OSS models.
     * 
     * Uses OpenAI Chat Completions format with system/user roles.
     * Supports Harmony reasoning with developer role for PCP context.
     * Includes reasoning_effort parameter for controlling reasoning intensity.
     * 
     * @param prompt The formatted prompt text
     * @return JSON request string for GPT-OSS models
     * @see modelReasoningSettingsV3 for reasoning effort configuration
     */
    fun buildGptOssRequest(prompt: String): String {
        val systemBlocks = mutableListOf<JsonObject>()
        val messages = mutableListOf<JsonObject>()

        // Add system prompt to system array
        if(systemPrompt.isNotEmpty())
        {
            systemBlocks.add(buildJsonObject {
                put("text", systemPrompt)
            })
        }

        // Add PCP context as system instruction (developer role equivalent)
        if(!pcpContext.tpipeOptions.isEmpty())
        {
            val pcpInstructions = "Available tools: ${com.TTT.Util.serialize(pcpContext, false)}\n\nEach tool's parameters include an \"isRequired\" field - you MUST provide all parameters where isRequired is true, while parameters where isRequired is false are optional and may be omitted."
            systemBlocks.add(buildJsonObject {
                put("text", pcpInstructions)
            })
        }

        // Add user message
        messages.add(buildJsonObject {
            put("role", "user")
            put("content", buildJsonArray {
                add(buildJsonObject {
                    put("text", prompt)
                })
            })
        })

        // Build main request object
        return buildJsonObject {
            put("modelId", model) // Note: different field name
            if(systemBlocks.isNotEmpty())
            {
                put("system", JsonArray(systemBlocks))
            }
            put("messages", JsonArray(messages))

            // Inference configuration
            put("inferenceConfig", buildJsonObject {
                if(temperature > 0) put("temperature", temperature)
                if(maxTokens > 0) if(maxTokens > 0) put("maxTokens", maxTokens)
                if(topP > 0) put("topP", topP)
                if(stopSequences.isNotEmpty())
                {
                    put("stopSequences", JsonArray(stopSequences.map { JsonPrimitive(it) }))
                }
            })



            // Model-specific parameters
            put("additionalModelRequestFields", buildJsonObject {
                // Add all model-specific parameters via centralized helper
                val openAIParams = getModelSpecificOpenAIParameterValues("openai.gpt-oss")
                openAIParams.forEach { (key, value) ->
                    anyToJsonElement(value)?.let { put(key, it) }
                }
            })
        }.toString()
    }

    /**
     * Builds a Converse API request object for GPT-OSS models using the same
     * structure as the Invoke API request builder.
     */
    /**
     * Applies guardrail configuration to ConverseRequest builder.
     */
    private fun aws.sdk.kotlin.services.bedrockruntime.model.ConverseRequest.Builder.applyGuardrailConfig() {
        if (this@BedrockPipe.guardrailIdentifier.isNotEmpty()) {
            this.guardrailConfig = GuardrailConfiguration {
                this.guardrailIdentifier = this@BedrockPipe.guardrailIdentifier
                this.guardrailVersion = this@BedrockPipe.guardrailVersion
                this.trace = GuardrailTrace.fromValue(this@BedrockPipe.guardrailTrace)
            }
        }
    }

    /**
     * Applies the pipe's [performanceConfig] to the builder, if set.
     * Used by every [build*ConverseRequest] method and by [toStreamRequest].
     */
    protected fun aws.sdk.kotlin.services.bedrockruntime.model.ConverseRequest.Builder.applyPerformanceConfig() {
        this@BedrockPipe.performanceConfig?.let { this.performanceConfig = it }
    }

    /**
     * Applies the pipe's [requestMetadata] to the ConverseRequest builder, if any
     * entries are set. The [ConverseRequest.requestMetadata] field is typed
     * `Map<String, String>?` (added 1.6.13) and is forwarded directly into the
     * request body. Used by every [build*ConverseRequest] method.
     */
    protected fun aws.sdk.kotlin.services.bedrockruntime.model.ConverseRequest.Builder.applyRequestMetadata() {
        if (this@BedrockPipe.requestMetadata.isNotEmpty()) {
            this.requestMetadata = this@BedrockPipe.requestMetadata.toMap()
        }
    }

    /**
     * Applies the pipe's [promptVariables] to the ConverseRequest builder, if any
     * entries are set. The [ConverseRequest.promptVariables] field is typed
     * `Map<String, String>?` (added 1.6.x with system-prompt template support)
     * and is forwarded directly into the request body. Used by every
     * [build*ConverseRequest] method.
     */
    protected fun aws.sdk.kotlin.services.bedrockruntime.model.ConverseRequest.Builder.applyPromptVariables() {
        val vars = this@BedrockPipe.promptVariables ?: return
        if (vars.isNotEmpty()) {
            this.promptVariables = vars.toPromptVariableValuesMap()
        }
    }

    /**
     * Applies the pipe's [requestMetadata] to an InvokeModelRequest builder.
     *
     * [InvokeModelRequest.requestMetadata] is typed `String?` (NOT a Map field
     * like on ConverseRequest) — the wire format uses an HTTP header
     * `X-Amzn-Bedrock-Request-Metadata` that carries a JSON-encoded string of
     * the form `{"key":"value"}`. We serialize our defensive-copy Map and
     * assign the resulting string.
     *
     * Throws nothing — silently skips when the pipe has no metadata.
     */
    protected fun aws.sdk.kotlin.services.bedrockruntime.model.InvokeModelRequest.Builder.applyRequestMetadata() {
        if (this@BedrockPipe.requestMetadata.isNotEmpty()) {
            this.requestMetadata = this@BedrockPipe.requestMetadata.asJsonString()
        }
    }

    /**
     * Streaming sibling of [InvokeModelRequest]. [InvokeModelWithResponseStreamRequest.requestMetadata]
     * is also a `String?` header field, so we JSON-encode the pipe's map the same way.
     */
    protected fun aws.sdk.kotlin.services.bedrockruntime.model.InvokeModelWithResponseStreamRequest.Builder.applyRequestMetadata() {
        if (this@BedrockPipe.requestMetadata.isNotEmpty()) {
            this.requestMetadata = this@BedrockPipe.requestMetadata.asJsonString()
        }
    }

    /**
     * Serializes a `Map<String, String>` to the JSON-encoded string format
     * expected by the `X-Amzn-Bedrock-Request-Metadata` HTTP header on the
     * Invoke API paths (InvokeModel / InvokeModelWithResponseStream).
     */
    private fun Map<String, String>.asJsonString(): String =
        kotlinx.serialization.json.Json.encodeToString(
            kotlinx.serialization.builtins.MapSerializer(
                String.serializer(),
                String.serializer()
            ),
            this
        )

    fun buildGptOssConverseRequest(modelId: String, contentBlocks: List<ContentBlock>): ConverseRequest {
        // For ContentBlocks, we need to extract text to reuse existing JSON logic
        val promptText = contentBlocks.filterIsInstance<ContentBlock.Text>()
            .joinToString("\n") { it.value }
        
        // First build the JSON structure to reuse existing logic
        val requestJson = buildGptOssRequest(promptText)
        val requestObj = Json.parseToJsonElement(requestJson).jsonObject

        // Create messages array with ContentBlocks
        val messages = mutableListOf<Message>()
        messages.add(Message {
            role = ConversationRole.User
            content = contentBlocks
        })

        // Extract system blocks from JSON structure
        val systemBlocks = mutableListOf<SystemContentBlock>()
        requestObj["system"]?.jsonArray?.forEach { systemBlock ->
            val text = systemBlock.jsonObject["text"]?.jsonPrimitive?.content
            if(!text.isNullOrEmpty())
            {
                systemBlocks.add(SystemContentBlock.Text(text))
            }
        }

        // Build the ConverseRequest with extracted configuration
        return ConverseRequest {
            val targetModelId = modelId.ifEmpty { model }
            this.modelId = targetModelId
            this.messages = messages
            if(systemBlocks.isNotEmpty())
            {
                this.system = systemBlocks
            }

            // Map inference configuration from JSON structure
            val inferenceConfigObj = requestObj["inferenceConfig"]?.jsonObject
            inferenceConfig = InferenceConfiguration {
                maxTokens = inferenceConfigObj?.get("maxTokens")?.jsonPrimitive?.int ?: this@BedrockPipe.maxTokens
                inferenceConfigObj?.get("temperature")?.jsonPrimitive?.double?.let { temperature = it.toFloat() }
                inferenceConfigObj?.get("topP")?.jsonPrimitive?.double?.let { topP = it.toFloat() }
                inferenceConfigObj?.get("stopSequences")?.jsonArray?.let { stopSeqs ->
                    stopSequences = stopSeqs.map { it.jsonPrimitive.content }
                }
            }

            // Handle additional model fields using centralized helper
            val documentMap = getModelSpecificOpenAIParameters(modelId)
            if(documentMap.isNotEmpty())
            {
                additionalModelRequestFields = Document.Map(documentMap)
            }
            
            serviceTier = ServiceTier { type = mapServiceTier() }
            applyPerformanceConfig()
            applyRequestMetadata()
            applyPromptVariables()
            applyGuardrailConfig()
        }
    }

    private fun buildGptOssConverseRequest(modelId: String, prompt: String): ConverseRequest {
        return buildGptOssConverseRequest(modelId, listOf(ContentBlock.Text(prompt)))
    }

    /**
     * Builds request JSON for GLM 4.7 / Flash models.
     *
     * GLM shares the OpenAI-style chat completion surface but exposes a
     * `thinking` configuration that mirrors Claude-style reasoning. This builder
     * adds PCP tool hints, OpenAI parameters, and the GLM thinking payload when
     * `useModelReasoning` is enabled.
     */
    fun buildGlmRequest(prompt: String): String {
        val requestedModelId = getRequestedModelId()
        val messages = mutableListOf<JsonObject>()
        
        messages.add(buildJsonObject {
            put("role", "user")
            put("content", prompt)
        })

        return buildJsonObject {
            if(systemPrompt.isNotEmpty())
            {
                put("system", systemPrompt)
            }
            if(!pcpContext.tpipeOptions.isEmpty())
            {
                val pcpPrompt = "Available tools: ${com.TTT.Util.serialize(pcpContext, false)}\n\nEach tool's parameters include an \"isRequired\" field - you MUST provide all parameters where isRequired is true, while parameters where isRequired is false are optional and may be omitted."
                if(systemPrompt.isNotEmpty())
                {
                    put("system", systemPrompt + "\n\n" + pcpPrompt)
                }
                else
                {
                    put("system", pcpPrompt)
                }
            }

            put("messages", JsonArray(messages))
            
            if(temperature > 0) put("temperature", temperature)
            if(maxTokens > 0) put("max_tokens", maxTokens)
            if(topP > 0) put("top_p", topP)
            if(stopSequences.isNotEmpty())
            {
                put("stop", JsonArray(stopSequences.map { JsonPrimitive(it) }))
            }

            // Add all model-specific parameters via centralized helper (reasoning, top_k, penalties, etc.)
            val openAIParams = getModelSpecificOpenAIParameterValues(requestedModelId)
            openAIParams.forEach { (key, value) ->
                anyToJsonElement(value)?.let { put(key, it) }
            }
        }.toString()
    }

    fun buildGlmConverseRequest(contentBlocks: List<ContentBlock>, modelId: String = ""): ConverseRequest {
        val messages = mutableListOf<Message>()
        messages.add(Message {
            role = ConversationRole.User
            content = contentBlocks
        })

        val systemBlocks = mutableListOf<SystemContentBlock>()
        if(systemPrompt.isNotEmpty())
        {
            systemBlocks.add(SystemContentBlock.Text(systemPrompt))
        }
        if(!pcpContext.tpipeOptions.isEmpty())
        {
            systemBlocks.add(SystemContentBlock.Text(
                "Available tools: ${com.TTT.Util.serialize(pcpContext, false)}\n\nEach tool's parameters include an \"isRequired\" field - you MUST provide all parameters where isRequired is true, while parameters where isRequired is false are optional and may be omitted."
            ))
        }

        val requestedModelId = getRequestedModelId()

        return ConverseRequest {
            val targetModelId = modelId.ifEmpty { model }
            this.modelId = targetModelId
            this.messages = messages
            if(systemBlocks.isNotEmpty()) this.system = systemBlocks

            inferenceConfig = InferenceConfiguration {
                if(this@BedrockPipe.maxTokens > 0) maxTokens = this@BedrockPipe.maxTokens
                if(this@BedrockPipe.temperature > 0) temperature = this@BedrockPipe.temperature.toFloat()
                if(this@BedrockPipe.topP > 0) topP = this@BedrockPipe.topP.toFloat()
                if(this@BedrockPipe.stopSequences.isNotEmpty()) stopSequences = this@BedrockPipe.stopSequences
            }

            // Apply all model-specific parameters via centralized helper
            val documentMap = getModelSpecificOpenAIParameters(requestedModelId)
            if(documentMap.isNotEmpty())
            {
                additionalModelRequestFields = Document.Map(documentMap)
            }

            serviceTier = ServiceTier { type = mapServiceTier() }
            applyPerformanceConfig()
            applyRequestMetadata()
            applyPromptVariables()
            applyGuardrailConfig()
        }
    }

    private fun buildGlmConverseRequest(prompt: String, modelId: String = ""): ConverseRequest {
        return buildGlmConverseRequest(listOf(ContentBlock.Text(prompt)), modelId)
    }

    private fun anyToJsonElement(value: Any?): JsonElement? {
        return when(value) {
            null -> null
            is JsonElement -> value
            is Number -> JsonPrimitive(value.toDouble())
            is Boolean -> JsonPrimitive(value)
            is String -> JsonPrimitive(value)
            is Map<*, *> -> buildJsonObject {
                value.forEach { (key, entryValue) ->
                    if(key is String)
                    {
                        anyToJsonElement(entryValue)?.let { put(key, it) }
                    }
                }
            }
            is List<*> -> buildJsonArray {
                value.forEach { entry ->
                    anyToJsonElement(entry)?.let { add(it) }
                }
            }
            else -> JsonPrimitive(value.toString())
        }
    }
    
    private fun getModelSpecificOpenAIParameters(modelId: String): Map<String, Document?>
    {
        val values = getModelSpecificOpenAIParameterValues(modelId)
        val documentMap = mutableMapOf<String, Document?>()
        values.forEach { (key, value) ->
            convertValueToDocument(value)?.let { documentMap[key] = it }
        }
        return documentMap
    }

    private fun getModelSpecificOpenAIParameterValues(modelId: String): Map<String, Any?>
    {
        val parameterValues = mutableMapOf<String, Any?>()

        when {
            modelId.contains("openai.gpt-oss") ||
            modelId.contains("qwen") ||
            modelId.contains("deepseek") ||
            isGlmModel(modelId) -> {
                // Standard OpenAI parameters
                if(repetitionPenalty != 0.0)
                {
                    parameterValues["frequency_penalty"] = repetitionPenalty
                }
                if(presencePenalty != 0.0)
                {
                    parameterValues["presence_penalty"] = presencePenalty
                }
                seed?.let {
                    parameterValues["seed"] = it
                }
                if(logitBias.isNotEmpty())
                {
                    val logitBiasMap = mutableMapOf<String, Any?>()
                    logitBias.forEach { (tokenId, bias) ->
                        logitBiasMap[tokenId.toString()] = bias
                    }
                    parameterValues["logit_bias"] = logitBiasMap
                }
                if(n > 1)
                {
                    parameterValues["n"] = n
                }
                if(user.isNotEmpty())
                {
                    parameterValues["user"] = user
                }
                
                // top_k support (standardized)
                if(topK > 0)
                {
                    // Clamp topK to valid range for most providers (1-255 or 1-100)
                    val clampedTopK = topK.coerceIn(1, 255)
                    parameterValues["top_k"] = clampedTopK
                }

                // Centralized Reasoning Parameters
                if(useModelReasoning)
                {
                    when {
                        modelId.contains("openai.gpt-oss") -> {
                            parameterValues["reasoning_effort"] = modelReasoningSettingsV3.ifEmpty { "low" }
                            parameterValues["include_reasoning"] = true
                        }
                        modelId.contains("qwen") -> {
                            if(isQwen3Model(modelId))
                            {
                                parameterValues["reasoning_config"] = getNormalizedReasoningEffort()
                            }
                            else
                            {
                                parameterValues["enable_thinking"] = true
                                parameterValues["thinking_budget"] = computeOpenAIReasoningBudget()
                            }
                        }
                        modelId.contains("deepseek") || isGlmModel(modelId) -> {
                            parameterValues["reasoning_config"] = getNormalizedReasoningEffort()
                        }
                    }
                }
            }

            modelId.contains("ai21.j2") || modelId.contains("ai21.jamba") -> {
                if(repetitionPenalty != 0.0 || presencePenalty != 0.0)
                {
                    if(repetitionPenalty != 0.0)
                    {
                        parameterValues["frequencyPenalty"] = mapOf("scale" to repetitionPenalty)
                    }
                    if(presencePenalty != 0.0)
                    {
                        parameterValues["presencePenalty"] = mapOf("scale" to presencePenalty)
                    }
                }
            }
        }

        return parameterValues
    }

    /**
     * Validates OpenAI-specific parameters based on model capabilities.
     * Only validates parameters that are supported by the target model.
     */
    private fun validateOpenAIParametersForModel(modelId: String)
    {
        when {
            modelId.contains("openai.gpt-oss") || modelId.contains("qwen") || modelId.contains("deepseek") || isGlmModel(modelId) -> {
                // These models use OpenAI Chat Completions format - validate all OpenAI parameters
                if(repetitionPenalty < -2.0 || repetitionPenalty > 2.0)
                {
                    throw IllegalArgumentException("repetitionPenalty (mapped to frequency_penalty) must be between -2.0 and 2.0, got: $repetitionPenalty")
                }
                
                if(presencePenalty < -2.0 || presencePenalty > 2.0)
                {
                    throw IllegalArgumentException("presence_penalty must be between -2.0 and 2.0, got: $presencePenalty")
                }
                
                logitBias.values.forEach { bias ->
                    if(bias < -100.0 || bias > 100.0)
                    {
                        throw IllegalArgumentException("logit_bias values must be between -100.0 and 100.0, got: $bias")
                    }
                }
                
                if(n < 1)
                {
                    throw IllegalArgumentException("n must be at least 1, got: $n")
                }
                
                // Warn about potentially problematic combinations
                if(n > 1 && seed != null)
                {
                    trace(TraceEventType.VALIDATION_FAILURE, TracePhase.INITIALIZATION, 
                          metadata = mapOf("warning" to "Using seed with n > 1 may not produce deterministic results"))
                }
            }
            
            modelId.contains("ai21.j2") || modelId.contains("ai21.jamba") -> {
                // AI21 supports penalties but in different format - validate ranges
                if(repetitionPenalty < -2.0 || repetitionPenalty > 2.0)
                {
                    trace(TraceEventType.VALIDATION_FAILURE, TracePhase.INITIALIZATION,
                          metadata = mapOf("warning" to "AI21 penalty range may differ from OpenAI standard"))
                }
                
                // Other OpenAI parameters not supported - warn if set
                if(seed != null || logitBias.isNotEmpty() || n > 1 || user.isNotEmpty())
                {
                    trace(TraceEventType.VALIDATION_FAILURE, TracePhase.INITIALIZATION,
                          metadata = mapOf("warning" to "Some OpenAI parameters not supported by AI21 models"))
                }
            }
            
            else -> {
                // All other models don't support OpenAI parameters - warn if any are set
                if(repetitionPenalty != 0.0 || presencePenalty != 0.0 || seed != null ||
                    logitBias.isNotEmpty() || n > 1 || user.isNotEmpty()) {
                    trace(TraceEventType.VALIDATION_FAILURE, TracePhase.INITIALIZATION,
                          metadata = mapOf(
                              "warning" to "OpenAI parameters not supported by model: $modelId",
                              "supportedModels" to "openai.gpt-oss, qwen, deepseek, ai21.j2/jamba (partial)",
                              "unsupportedModels" to "claude, nova, titan, cohere, llama, mistral, kimi, minimax, writer"
                          ))
                }
            }
        }
    }
    
    /**
     * Builds request JSON for Qwen models using Invoke API.
     * 
     * Qwen3 models support hybrid thinking modes and multilingual capabilities.
     * Uses OpenAI-compatible format with reasoning mode support.
     * 
     * When useModelReasoning is enabled, adds:
     * - enable_thinking: true
     * - thinking_budget: Token budget for reasoning (default: maxTokens/4, min 1000)
     * 
     * Includes PCP context support for tool calling integration.
     * 
     * @param prompt The formatted prompt text
     * @return JSON request string for Qwen3 models
     * @see useModelReasoning for enabling reasoning mode
     * @see modelReasoningSettingsV2 for custom thinking budget
     */
    fun buildQwenRequest(prompt: String): String
    {
        return buildJsonObject {
            val messages = mutableListOf<JsonElement>()
            
            if(systemPrompt.isNotEmpty())
            {
                messages.add(buildJsonObject {
                    put("role", "system")
                    put("content", systemPrompt)
                })
            }
            
            messages.add(buildJsonObject {
                put("role", "user")
                put("content", prompt)
            })
            
            put("messages", JsonArray(messages))
            put("max_tokens", maxTokens)
            if(temperature > 0) put("temperature", temperature)
            if(topP > 0) put("top_p", topP)
            if(stopSequences.isNotEmpty()) put("stop", JsonArray(stopSequences.map { JsonPrimitive(it) }))
            
            // Add all model-specific parameters (top_k, reasoning, penalties, etc.)
            val openAIParams = getModelSpecificOpenAIParameterValues(requestedModelId.ifEmpty { "qwen" })
            openAIParams.forEach { (key, value) ->
                anyToJsonElement(value)?.let { put(key, it) }
            }
        }.toString()
    }
    
    /**
     * Builds request JSON for DeepSeek models using Invoke API.
     * 
     * Uses DeepSeek's simple prompt format for Invoke API.
     * Maps TPipe parameters to DeepSeek's request structure.
     * For V3.1 models, adds thinking parameter when useModelReasoning is enabled.
     * 
     * @param prompt The formatted prompt text
     * @return JSON request string for DeepSeek models
     */
    private fun buildDeepSeekRequest(prompt: String): String
    {
        val fullPrompt = if(systemPrompt.isNotEmpty()) "$systemPrompt\n\n$prompt" else prompt
        
        return buildJsonObject {
            put("prompt", fullPrompt)
            put("max_tokens", maxTokens)
            if(temperature > 0) put("temperature", temperature)
            if(topP > 0) put("top_p", topP)
            if(stopSequences.isNotEmpty()) put("stop", JsonArray(stopSequences.map { JsonPrimitive(it) }))
            
            // Add all model-specific parameters (top_k, reasoning, penalties, etc.)
            val openAIParams = getModelSpecificOpenAIParameterValues("deepseek")
            openAIParams.forEach { (key, value) ->
                anyToJsonElement(value)?.let { put(key, it) }
            }
        }.toString()
    }

    /**
     * Builds ConverseRequest object for DeepSeek models.
     * 
     * Creates a properly structured ConverseRequest with messages and system blocks
     * for DeepSeek models using the Converse API. Maps TPipe parameters to
     * InferenceConfiguration format. For V3.1 models, adds thinking parameter
     * via additionalModelRequestFields when useModelReasoning is enabled.
     * 
     * @param modelId DeepSeek model identifier
     * @param contentBlocks Content blocks for the user message
     * @return ConverseRequest configured for DeepSeek models
     */
    fun buildDeepSeekConverseRequestObject(modelId: String, contentBlocks: List<ContentBlock>): ConverseRequest {
        val messages = mutableListOf<Message>()
        messages.add(Message {
            role = ConversationRole.User
            content = contentBlocks
        })

        val systemBlocks = if(systemPrompt.isNotEmpty()) {
            listOf(SystemContentBlock.Text(systemPrompt))
        } else emptyList()

        return ConverseRequest {
            val targetModelId = modelId.ifEmpty { model }
            this.modelId = targetModelId
            this.messages = messages
            if(systemBlocks.isNotEmpty()) this.system = systemBlocks
            inferenceConfig = InferenceConfiguration {
                if(this@BedrockPipe.maxTokens > 0) maxTokens = this@BedrockPipe.maxTokens
                if(this@BedrockPipe.temperature > 0) temperature = this@BedrockPipe.temperature.toFloat()
                if(this@BedrockPipe.topP > 0) topP = this@BedrockPipe.topP.toFloat()
                if(this@BedrockPipe.stopSequences.isNotEmpty()) stopSequences = this@BedrockPipe.stopSequences
            }
            
            // Add model-specific parameters via centralized helper
            val documentMap = getModelSpecificOpenAIParameters(modelId)
            if(documentMap.isNotEmpty())
            {
                additionalModelRequestFields = Document.Map(documentMap)
            }
            
            serviceTier = ServiceTier { type = mapServiceTier() }
            applyPerformanceConfig()
            applyRequestMetadata()
            applyPromptVariables()
            applyGuardrailConfig()
        }
    }

    private fun buildDeepSeekConverseRequestObject(modelId: String, prompt: String): ConverseRequest {
        return buildDeepSeekConverseRequestObject(modelId, listOf(ContentBlock.Text(prompt)))
    }

    /**
     * Converts a standard ConverseRequest to a ConverseStreamRequest for streaming calls.
     * 
     * Extension function that copies all fields from a ConverseRequest to create
     * a ConverseStreamRequest for use with streaming APIs. Handles guardrail
     * configuration conversion and preserves all request parameters.
     * 
     * @return ConverseStreamRequest with identical configuration
     */
    private fun ConverseRequest.toStreamRequest(): ConverseStreamRequest {
        val original = this
        return ConverseStreamRequest {
            modelId = original.modelId
            messages = original.messages
            inferenceConfig = original.inferenceConfig
            system = original.system
            additionalModelRequestFields = original.additionalModelRequestFields
            additionalModelResponseFieldPaths = original.additionalModelResponseFieldPaths
            performanceConfig = original.performanceConfig
            promptVariables = original.promptVariables
            requestMetadata = original.requestMetadata
            toolConfig = original.toolConfig
            original.guardrailConfig?.let { config ->
                guardrailConfig = GuardrailStreamConfiguration {
                    guardrailIdentifier = config.guardrailIdentifier
                    guardrailVersion = config.guardrailVersion
                    trace = config.trace
                }
            }
        }
    }
    

    
    /**
     * Generates text using the Converse API for GPT-OSS models and returns both text and response object.
     */
    protected suspend fun generateGptOssWithConverseApiAndResponse(client: BedrockRuntimeClient, modelId: String, prompt: String): Pair<String, aws.sdk.kotlin.services.bedrockruntime.model.ConverseResponse?>
    {
        val (text, response) = generateGptOssWithConverseApiInternal(client, modelId, prompt)
        return Pair(text, response)
    }
    
    /**
     * Legacy method for backward compatibility.
     */
    protected suspend fun generateGptOssWithConverseApi(client: BedrockRuntimeClient, modelId: String, prompt: String): String
    {
        return generateGptOssWithConverseApiInternal(client, modelId, prompt).first
    }

    /**
     * Internal method that generates text using the Converse API for GPT-OSS models.
     * 
     * Handles GPT-OSS specific Converse API calls and response parsing including
     * reasoning content extraction. Returns both the generated text and the raw
     * response object for further processing.
     * 
     * @param client BedrockRuntimeClient instance
     * @param modelId GPT-OSS model identifier
     * @param prompt User prompt text
     * @return Pair of (generated text, raw ConverseResponse) - response may be null on error
     */
    private suspend fun generateGptOssWithConverseApiInternal(client: BedrockRuntimeClient, modelId: String, prompt: String): Pair<String, aws.sdk.kotlin.services.bedrockruntime.model.ConverseResponse?>
    {
        val converseRequest = buildGptOssConverseRequest(modelId, prompt)

        val response = client.converse(converseRequest)
        val text = response.output?.asMessage()?.content?.mapNotNull { contentBlock ->
            when(contentBlock)
            {
                is ContentBlock.Text -> contentBlock.value
                is ContentBlock.ReasoningContent -> {
                    // Extract the final message from reasoning content
                    val reasoningBlock = contentBlock.value
                    try {
                        val clazz = reasoningBlock.javaClass
                        val fields = clazz.declaredFields

                        for(field in fields)
                        {
                            field.isAccessible = true
                            val value = field.get(reasoningBlock)

                            if(value is String && value.length > 10 && !value.contains("Sensitive Data Redacted"))
                            {
                                return@mapNotNull value
                            }
                        }
                        null
                    }
                    catch(e: Exception)
                    {
                        null
                    }
                }
                else -> null
            }
        }?.joinToString("\n") ?: ""
        return Pair(text, response)
    }
    
    /**
     * Generates text using the Converse API for DeepSeek models.
     * 
     * Handles DeepSeek-specific Converse API calls with advanced content block parsing
     * including reasoning content extraction using reflection. Falls back to empty
     * string on parsing failures to trigger Invoke API fallback.
     * 
     * @param client BedrockRuntimeClient instance
     * @param modelId DeepSeek model identifier
     * @param prompt User prompt text
     * @return Generated text or empty string on failure
     */
    protected suspend fun generateTextWithConverseApi(client: BedrockRuntimeClient, modelId: String, prompt: String): String
    {
        return try {
            val converseRequest = buildDeepSeekConverseRequestObject(modelId, prompt)
            
            val response = client.converse(converseRequest)
            val outputMessage = response.output?.asMessage()
            val content = outputMessage?.content
            
            // Extract stop reason from Converse API response
            val converseStopReason = response.stopReason?.value ?: ""
            val isConverseOverflow = isMaxTokenStopReason(converseStopReason)
            
            // Extract text content, including from SdkUnknown blocks
            val extractedText = content?.mapNotNull { contentBlock ->
                when(contentBlock)
                {
                    is ContentBlock.Text -> contentBlock.value
                    is ContentBlock.ReasoningContent -> {
                        // Try to extract text from reasoning content using reflection
                        try {
                            val reasoningBlock = contentBlock.value
                            val clazz = reasoningBlock.javaClass
                            val fields = clazz.declaredFields
                            
                            // Look for fields that might contain the actual content
                            for(field in fields)
                            {
                                field.isAccessible = true
                                val value = field.get(reasoningBlock)
                                
                                // If the field value is a string and looks like content, use it
                                if(value is String && value.length > 100 && !value.contains("Sensitive Data Redacted"))
                                {
                                    return@mapNotNull value
                                }
                                
                                // If the field value is a ReasoningTextBlock, dive deeper
                                if(value != null && value.javaClass.simpleName.contains("ReasoningTextBlock"))
                                {
                                    // Access fields of the ReasoningTextBlock
                                    val textBlockClass = value.javaClass
                                    val textBlockFields = textBlockClass.declaredFields
                                    
                                    for(textField in textBlockFields)
                                    {
                                        textField.isAccessible = true
                                        try {
                                            val textValue = textField.get(value)
                                            
                                            // If this field contains actual text content
                                            if(textValue is String && textValue.length > 100 && !textValue.contains("Sensitive Data Redacted"))
                                            {
                                                return@mapNotNull textValue
                                            }
                                        }
                                        catch(e: Exception)
                                        {
                                            // Continue to next field
                                        }
                                    }
                                }
                                
                                // If the field value is a collection or object, try to extract text from it
                                if(value != null && value !is String)
                                {
                                    val valueString = value.toString()
                                    if(valueString.length > 100 && !valueString.contains("Sensitive Data Redacted"))
                                    {
                                        return@mapNotNull valueString
                                    }
                                }
                            }
                            
                            "" // Return empty to trigger fallback
                        }
                        catch(e: Exception)
                        {
                            "" // Return empty to trigger fallback
                        }
                    }
                    is ContentBlock.SdkUnknown -> {
                        // Try to extract text from unknown content block using reflection
                        try {
                            val clazz = contentBlock.javaClass
                            val fields = clazz.declaredFields
                            
                            // Look for fields that might contain the actual content
                            for(field in fields)
                            {
                                field.isAccessible = true
                                val value = field.get(contentBlock)
                                
                                // If the field value is a string and looks like content, use it
                                if(value is String && value.length > 10)
                                {
                                    return@mapNotNull value
                                }
                                
                                // If the field value is a map or object, try to extract text from it
                                if(value != null)
                                {
                                    val valueString = value.toString()
                                    if(valueString.contains("text") && valueString.length > 50)
                                    {
                                        // Try to parse as JSON-like structure
                                        val textPattern = """"text"\s*:\s*"([^"]+)"""
                                        val textMatch = Regex(textPattern).find(valueString)
                                        if(textMatch != null)
                                        {
                                            return@mapNotNull textMatch.groupValues[1]
                                        }
                                    }
                                }
                            }
                            
                            "" // Return empty string to trigger fallback to Invoke API
                        }
                        catch(e: Exception)
                        {
                            null
                        }
                    }
                    else -> null
                }
            }?.joinToString("\n") ?: ""
            
            // Handle max token overflow for Converse API using same logic as Invoke API
            if(isConverseOverflow)
            {
                if(allowMaxTokenOverflow && extractedText.isNotEmpty())
                {
                    // Allow overflow with content - return the partial response
                    return extractedText
                }

                else if(!allowMaxTokenOverflow)
                {
                    // Treat as error - return empty to trigger fallback to Invoke API
                    return ""
                }

                else
                {
                    // No content despite overflow being allowed - still treat as error
                    return ""
                }
            }
            
            extractedText
            
        }
        catch(e: Exception)
        {
            ""
        }
    }
    
    /**
     * Builds request JSON for DeepSeek R1 models using Converse API.
     * 
     * Uses DeepSeek's Converse API format with system and messages arrays.
     * Maps TPipe parameters to DeepSeek's inferenceConfig structure.
     * 
     * @param prompt The formatted prompt text
     * @return JSON request string for DeepSeek Converse API
     */
    private fun buildDeepSeekConverseRequest(prompt: String): String
    {
        val messages = mutableListOf<JsonObject>()
        
        messages.add(buildJsonObject {
            put("role", "user")
            putJsonArray("content") {
                add(buildJsonObject {
                    put("text", prompt)
                })
            }
        })
        
        return buildJsonObject {
            if(systemPrompt.isNotEmpty())
            {
                putJsonArray("system") {
                    add(buildJsonObject {
                        put("text", systemPrompt)
                    })
                }
            }
            put("messages", JsonArray(messages))
            putJsonObject("inferenceConfig") {
                if(maxTokens > 0) put("maxTokens", maxTokens)
                if(temperature > 0) put("temperature", temperature)
                if(topP > 0) put("topP", topP)
                if(stopSequences.isNotEmpty()) put("stopSequences", JsonArray(stopSequences.map { JsonPrimitive(it) }))
            }
        }.toString()
    }
    
    /**
     * Builds generic request JSON for unknown or unsupported models.
     * 
     * Uses a common format that works with most text generation models.
     * Fallback option when model-specific builders are not available.
     * 
     * @param prompt The formatted prompt text
     * @return JSON request string using generic format
     */
    fun buildGenericRequest(prompt: String): String
    {
        return buildJsonObject {
            put("prompt", composeLegacyPrompt(prompt))
            put("max_tokens", maxTokens)
            if(temperature > 0) put("temperature", temperature)
            if(topP > 0) put("top_p", topP)
            if(topK > 0) put("top_k", topK)
            if(stopSequences.isNotEmpty()) put("stop_sequences", JsonArray(stopSequences.map { JsonPrimitive(it) }))
        }.toString()
    }

    /**
     * Preserves the pipe system instructions for legacy InvokeModel providers whose
     * request schemas expose only one free-form prompt field. These providers do
     * not accept the Converse API's top-level system field.
     */
    private fun composeLegacyPrompt(prompt: String): String
    {
        return if(systemPrompt.isEmpty()) prompt else "$systemPrompt\n\n$prompt"
    }

    /**
     * Formats system and user content using the Llama 3+ InvokeModel chat template.
     * Llama receives a single raw prompt string, so omitting this template would
     * silently turn the pipe's system instructions into unstructured user text.
     */
    private fun composeLlamaPrompt(prompt: String): String
    {
        if(systemPrompt.isEmpty()) return prompt

        return "<|begin_of_text|><|start_header_id|>system<|end_header_id|>\n\n" +
            "$systemPrompt<|eot_id|><|start_header_id|>user<|end_header_id|>\n\n" +
            "$prompt<|eot_id|><|start_header_id|>assistant<|end_header_id|>\n"
    }

    /**
     * Formats system and user content using the Mistral text-completion template.
     * Mistral's legacy InvokeModel schema accepts one prompt and represents the
     * instruction turn with `[INST]` delimiters.
     */
    private fun composeMistralPrompt(prompt: String): String
    {
        return if(systemPrompt.isEmpty()) prompt else "<s>[INST] $systemPrompt\n\n$prompt [/INST]"
    }
    
    /**
     * Extracts reasoning content from Converse API response.
     * 
     * Handles ReasoningContent blocks from models that produce reasoning output.
     * Uses the proper AWS SDK structure to access ReasoningTextBlock.text property.
     */
    protected fun extractReasoningFromConverseResponse(response: aws.sdk.kotlin.services.bedrockruntime.model.ConverseResponse): String
    {
        return try {
            val reasoningContent = response.output?.asMessage()?.content?.mapNotNull { contentBlock ->
                when(contentBlock)
                {
                    is ContentBlock.ReasoningContent -> {
                        val reasoningBlock = contentBlock.value
                        
                        // Use the proper AWS SDK structure to extract reasoning
                        when(reasoningBlock)
                        {
                            is aws.sdk.kotlin.services.bedrockruntime.model.ReasoningContentBlock.ReasoningText -> {
                                // Access the ReasoningTextBlock and get its text property
                                val reasoningTextBlock = reasoningBlock.value
                                reasoningTextBlock.text
                            }
                            is aws.sdk.kotlin.services.bedrockruntime.model.ReasoningContentBlock.RedactedContent -> {
                                // Content was redacted by AWS for safety
                                "[Reasoning content redacted by AWS for safety]"
                            }
                            is aws.sdk.kotlin.services.bedrockruntime.model.ReasoningContentBlock.SdkUnknown -> {
                                // Unknown reasoning content type
                                "[Unknown reasoning content type]"
                            }
                        }
                    }
                    else -> null
                }
            }?.joinToString("\n") ?: ""
            
            // Debug logging to verify reasoning content extraction
            if(reasoningContent.isNotEmpty())
            {
                //println("DEBUG: Nova reasoning content extracted: ${reasoningContent.length} characters")
            }
            else
            {
                //println("DEBUG: No Nova reasoning content found in response")
            }
            
            reasoningContent
        }
        catch(e: Exception)
        {
            println("DEBUG: Error extracting Nova reasoning content: ${e.message}")
            ""
        }
    }
    
    /**
     * Builds Converse API request for Claude models.
     * Maps TPipe parameters to Claude's Converse API structure.
     * 
     * @param prompt The formatted prompt text
     * @return ConverseRequest for Claude models
     */
    fun buildClaudeConverseRequest(contentBlocks: List<ContentBlock>, modelId: String = ""): ConverseRequest
    {
        val messages = mutableListOf<Message>()
        
        messages.add(Message {
            role = ConversationRole.User
            content = contentBlocks
        })
        
        val systemBlocks = if(systemPrompt.isNotEmpty()) {
            listOf(SystemContentBlock.Text(systemPrompt))
        } else emptyList()
        
        return ConverseRequest {
            val targetModelId = modelId.ifEmpty { model }
            this.modelId = targetModelId
            this.messages = messages
            if(systemBlocks.isNotEmpty()) this.system = systemBlocks
            
            inferenceConfig = InferenceConfiguration {
                if(this@BedrockPipe.maxTokens > 0) maxTokens = this@BedrockPipe.maxTokens
                if(this@BedrockPipe.temperature > 0) temperature = this@BedrockPipe.temperature.toFloat()
                if(this@BedrockPipe.topP > 0) topP = this@BedrockPipe.topP.toFloat()
                if(this@BedrockPipe.stopSequences.isNotEmpty()) stopSequences = this@BedrockPipe.stopSequences
            }
            
            // Add thinking configuration for Claude extended thinking
            val documentMap = mutableMapOf<String, Document?>()
            
            if(useModelReasoning)
            {
                val budgetTokens = modelReasoningSettingsV2.takeIf { it > 0 }?.coerceAtMost(maxTokens) ?: 4000
                val thinkingConfig = mutableMapOf<String, Document?>()
                thinkingConfig["type"] = Document.String("enabled")
                thinkingConfig["budget_tokens"] = Document.Number(budgetTokens)
                documentMap["thinking"] = Document.Map(thinkingConfig)
            }
            
            // Add model-specific OpenAI parameters (Claude doesn't support any, so this will be empty)
            documentMap.putAll(getModelSpecificOpenAIParameters(model))
            
            if(documentMap.isNotEmpty())
            {
                additionalModelRequestFields = Document.Map(documentMap)
            }
            
            serviceTier = ServiceTier { type = mapServiceTier() }
            applyPerformanceConfig()
            applyRequestMetadata()
            applyPromptVariables()
            applyGuardrailConfig()
        }
    }

    private fun buildClaudeConverseRequest(prompt: String, modelId: String = ""): ConverseRequest {
        return buildClaudeConverseRequest(listOf(ContentBlock.Text(prompt)), modelId)
    }

    /**
     * Builds Converse API request for Nova models.
     * Maps TPipe parameters to Nova's Converse API structure.
     * 
     * @param prompt The formatted prompt text
     * @return ConverseRequest for Nova models
     */
    fun buildNovaConverseRequest(contentBlocks: List<ContentBlock>, modelId: String = ""): ConverseRequest
    {
        val messages = mutableListOf<Message>()
        
        messages.add(Message {
            role = ConversationRole.User
            content = contentBlocks
        })
        
        val systemBlocks = if(systemPrompt.isNotEmpty()) {
            listOf(SystemContentBlock.Text(systemPrompt))
        } else emptyList()
        val requestedModelId = getRequestedModelId()
        val targetModelId = model.ifEmpty { requestedModelId }
        val novaReasoning = buildNovaReasoningConfig(requestedModelId)
        val highReasoning = shouldSkipNovaMaxTokens(requestedModelId)
        val toolConfig = buildNovaToolConfig()
        val additionalFields = buildNovaAdditionalModelRequestFields(requestedModelId, novaReasoning, highReasoning, toolConfig)

        return ConverseRequest {
            this.modelId = targetModelId
            this.messages = messages
            if(systemBlocks.isNotEmpty()) this.system = systemBlocks
            
            inferenceConfig = InferenceConfiguration {
                if(!highReasoning) if(this@BedrockPipe.maxTokens > 0) maxTokens = this@BedrockPipe.maxTokens
                if(!highReasoning && this@BedrockPipe.temperature > 0) temperature = this@BedrockPipe.temperature.toFloat()
                if(!highReasoning && this@BedrockPipe.topP > 0) topP = this@BedrockPipe.topP.toFloat()
                if(this@BedrockPipe.stopSequences.isNotEmpty()) stopSequences = this@BedrockPipe.stopSequences
            }

            additionalFields?.let {
                mapToDocument(it)?.let { document ->
                    additionalModelRequestFields = document
                }
            }
            
            serviceTier = ServiceTier { type = mapServiceTier() }
            applyPerformanceConfig()
            applyRequestMetadata()
            applyPromptVariables()
            applyGuardrailConfig()
        }
    }

    private fun buildNovaConverseRequest(prompt: String, modelId: String = ""): ConverseRequest {
        return buildNovaConverseRequest(listOf(ContentBlock.Text(prompt)), modelId)
    }

    fun buildMiniMaxConverseRequest(contentBlocks: List<ContentBlock>, modelId: String = ""): ConverseRequest
    {
        val messages = mutableListOf<Message>()
        
        messages.add(Message {
            role = ConversationRole.User
            content = contentBlocks
        })

        val systemBlocks = mutableListOf<SystemContentBlock>()
        if(systemPrompt.isNotEmpty())
        {
            systemBlocks.add(SystemContentBlock.Text(systemPrompt))
        }
        if(!pcpContext.tpipeOptions.isEmpty())
        {
            systemBlocks.add(SystemContentBlock.Text(
                "Available tools: ${com.TTT.Util.serialize(pcpContext, false)}\n\nEach tool's parameters include an \"isRequired\" field - you MUST provide all parameters where isRequired is true, while parameters where isRequired is false are optional and may be omitted."
            ))
        }

        val requestedModelId = getRequestedModelId()
        val targetModelId = model.ifEmpty { requestedModelId }
        val toolConfig = buildNovaToolConfig()
        val additionalFields = buildMiniMaxAdditionalModelRequestFieldsJson(toolConfig)

        return ConverseRequest {
            this.modelId = targetModelId
            this.messages = messages
            if(systemBlocks.isNotEmpty()) this.system = systemBlocks

            inferenceConfig = InferenceConfiguration {
                if(this@BedrockPipe.maxTokens > 0) maxTokens = this@BedrockPipe.maxTokens
                if(this@BedrockPipe.temperature > 0) temperature = this@BedrockPipe.temperature.toFloat()
                if(this@BedrockPipe.topP > 0) topP = this@BedrockPipe.topP.toFloat()
                if(this@BedrockPipe.stopSequences.isNotEmpty()) stopSequences = this@BedrockPipe.stopSequences
            }

            additionalFields?.let {
                mapToDocument(jsonObjectToMap(it))?.let { document ->
                    additionalModelRequestFields = document
                }
            }

            serviceTier = ServiceTier { type = mapServiceTier() }
            applyPerformanceConfig()
            applyRequestMetadata()
            applyPromptVariables()
            applyGuardrailConfig()
        }
    }

    private fun buildMiniMaxConverseRequest(prompt: String, modelId: String = ""): ConverseRequest {
        return buildMiniMaxConverseRequest(listOf(ContentBlock.Text(prompt)), modelId)
    }

    private data class NovaReasoningConfig(val json: JsonObject, val map: Map<String, Any>)

    private fun getRequestedModelId(): String {
        if(requestedModelId.isNotEmpty()) return requestedModelId
        val fallback = model.ifEmpty { "anthropic.claude-3-sonnet-20240229-v1:0" }
        requestedModelId = fallback
        return fallback
    }

    private fun isNovaAdvancedModel(modelId: String): Boolean {
        val normalized = modelId.lowercase()
        return normalized.contains("amazon.nova-2") || normalized.contains("amazon.nova-sonic")
    }

    private fun getNormalizedNovaReasoningEffort(): String {
        val effort = modelReasoningSettingsV3.takeIf { it.isNotBlank() }?.lowercase() ?: "medium"
        return when(effort) {
            "low", "medium", "high" -> effort
            else -> "medium"
        }
    }

    private fun shouldSkipNovaMaxTokens(modelId: String): Boolean {
        return isNovaAdvancedModel(modelId) && useModelReasoning && getNormalizedNovaReasoningEffort() == "high"
    }

    private fun buildNovaReasoningConfig(modelId: String): NovaReasoningConfig? {
        if(!isNovaAdvancedModel(modelId) || !useModelReasoning) return null
        val effort = getNormalizedNovaReasoningEffort()
        val json = buildJsonObject {
            put("type", "enabled")
            put("maxReasoningEffort", effort)
        }
        val map = mapOf("type" to "enabled", "maxReasoningEffort" to effort)
        return NovaReasoningConfig(json, map)
    }

    private fun buildNovaAdditionalModelRequestFields(
        modelId: String,
        novaReasoning: NovaReasoningConfig?,
        highReasoning: Boolean,
        toolConfig: JsonObject?
    ): Map<String, Any>? {
        val inferenceConfig = mutableMapOf<String, Any>()
        if(!highReasoning && topK > 0)
        {
            inferenceConfig["topK"] = if(topK > 128) 128 else topK
        }
        if(novaReasoning != null)
        {
            inferenceConfig["reasoningConfig"] = novaReasoning.map
        }
        val fields = mutableMapOf<String, Any>()
        if(inferenceConfig.isNotEmpty())
        {
            fields["inferenceConfig"] = inferenceConfig
        }
        toolConfig?.let {
            val toolMap = jsonObjectToMap(it)
            if(toolMap.isNotEmpty())
            {
                fields["toolConfig"] = toolMap
            }
        }
        
        // Add model-specific OpenAI parameters (Nova doesn't support any, so this will be empty)
        val openAIParams = getModelSpecificOpenAIParameters(modelId)
        openAIParams.forEach { (key, document) ->
            when(document)
            {
                is Document.Number -> fields[key] = document.toString().toDoubleOrNull() ?: 0.0
                is Document.String -> fields[key] = document.toString().removeSurrounding("\"")
                is Document.Boolean -> fields[key] = document.toString().toBoolean()
                is Document.Map -> fields[key] = mapOf<String, Any>() // Simplified for now
                else -> {} // Ignore other types
            }
        }
        
        if(fields.isEmpty()) return null
        return fields
    }

    private fun buildNovaToolConfig(): JsonObject? {
        if(toolUse.isEmpty() && toolChoice.isNullOrEmpty()) return null
        return buildJsonObject {
            if(toolUse.isNotEmpty())
            {
                putJsonArray("tools") {
                    toolUse.forEach { add(it) }
                }
            }
            if(toolChoice != null)
            {
                put("toolChoice", buildJsonObject {
                    put("type", toolChoice)
                })
            }
        }
    }

    private fun mapToDocument(fields: Map<String, Any>): Document? {
        return try {
            Document.Map(convertMapToDocumentMap(fields))
        }
        catch(e: Exception)
        {
            null
        }
    }
    
    /**
     * Recursively converts a Map<String, Any> to Map<String, Document?> with proper Document types.
     * Supports nested maps, lists, and primitive types.
     */
    private fun convertMapToDocumentMap(map: Map<String, Any>): Map<String, Document?> {
        val documentMap = mutableMapOf<String, Document?>()
        for((key, value) in map)
        {
            documentMap[key] = convertValueToDocument(value)
        }
        return documentMap
    }
    
    /**
     * Converts a value to the appropriate Document type.
     */
    private fun convertValueToDocument(value: Any?): Document? {
        return when(value) {
            null -> null
            is String -> Document.String(value)
            is Number -> Document.Number(value)
            is Boolean -> Document.Boolean(value)
            is Map<*, *> -> {
                @Suppress("UNCHECKED_CAST")
                Document.Map(convertMapToDocumentMap(value as Map<String, Any>))
            }
            is List<*> -> {
                Document.List(value.mapNotNull { convertValueToDocument(it) })
            }
            else -> null
        }
    }

    /**
     * Builds request JSON for Moonshot Kimi models.
     *
     * Treats Kimi as reasoning-first with tool-awareness. Includes PCP context,
     * handles reasoningConfig with a configurable token budget, and maps topK
     * and tool definitions into additionalModelRequestFields.
     */
    private fun buildKimiRequest(prompt: String): String {
        val requestedModelId = getRequestedModelId()
        val toolConfig = buildNovaToolConfig()
        val additionalFields = buildKimiAdditionalModelRequestFieldsJson(requestedModelId, toolConfig)

        val messages = mutableListOf<JsonObject>()
        messages.add(buildJsonObject {
            put("role", "user")
            putJsonArray("content") {
                add(buildJsonObject {
                    put("text", prompt)
                    if(enableCaching && cacheControl != null)
                    {
                        putJsonObject("cache_control") {
                            put("type", cacheControl)
                        }
                    }
                })
            }
        })

        val systemMessages = mutableListOf<JsonObject>()
        if(systemPrompt.isNotEmpty())
        {
            systemMessages.add(buildJsonObject {
                put("text", systemPrompt)
                if(enableCaching && cacheControl != null)
                {
                    putJsonObject("cache_control") {
                        put("type", cacheControl)
                    }
                }
            })
        }

        if(!pcpContext.tpipeOptions.isEmpty())
        {
            systemMessages.add(buildJsonObject {
                put("text", "Available tools: ${com.TTT.Util.serialize(pcpContext, false)}\n\nEach tool's parameters include an \"isRequired\" field - you MUST provide all parameters where isRequired is true, while parameters where isRequired is false are optional and may be omitted.")
            })
        }

        return buildJsonObject {
            if(systemMessages.isNotEmpty())
            {
                putJsonArray("system") {
                    systemMessages.forEach { add(it) }
                }
            }

            put("messages", JsonArray(messages))

            putJsonObject("inferenceConfig") {
                if(maxTokens > 0) put("maxTokens", maxTokens)
                if(temperature > 0) put("temperature", temperature)
                if(topP > 0) put("topP", topP)
                if(stopSequences.isNotEmpty())
                {
                    put("stopSequences", JsonArray(stopSequences.map { JsonPrimitive(it) }))
                }
            }

            additionalFields?.let { put("additionalModelRequestFields", it) }
        }.toString()
    }

    /**
     * Builds Converse request for Moonshot Kimi models with tool, system, and PCP setup.
     */
    fun buildKimiConverseRequest(contentBlocks: List<ContentBlock>, modelId: String = ""): ConverseRequest {
        val messages = mutableListOf<Message>()
        messages.add(Message {
            role = ConversationRole.User
            content = contentBlocks
        })

        val systemBlocks = mutableListOf<SystemContentBlock>()
        if(systemPrompt.isNotEmpty())
        {
            systemBlocks.add(SystemContentBlock.Text(systemPrompt))
        }
        if(!pcpContext.tpipeOptions.isEmpty())
        {
            systemBlocks.add(SystemContentBlock.Text(
                "Available tools: ${com.TTT.Util.serialize(pcpContext, false)}\n\nEach tool's parameters include an \"isRequired\" field - you MUST provide all parameters where isRequired is true, while parameters where isRequired is false are optional and may be omitted."
            ))
        }

        val requestedModelId = getRequestedModelId()
        val targetModelId = model.ifEmpty { requestedModelId }
        val toolConfig = buildNovaToolConfig()
        val additionalFields = buildKimiAdditionalModelRequestFieldsJson(requestedModelId, toolConfig)

        return ConverseRequest {
            this.modelId = targetModelId
            this.messages = messages
            if(systemBlocks.isNotEmpty()) this.system = systemBlocks

            inferenceConfig = InferenceConfiguration {
                if(this@BedrockPipe.maxTokens > 0) maxTokens = this@BedrockPipe.maxTokens
                if(this@BedrockPipe.temperature > 0) temperature = this@BedrockPipe.temperature.toFloat()
                if(this@BedrockPipe.topP > 0) topP = this@BedrockPipe.topP.toFloat()
                if(this@BedrockPipe.stopSequences.isNotEmpty()) stopSequences = this@BedrockPipe.stopSequences
            }

            additionalFields?.let {
                mapToDocument(jsonObjectToMap(it))?.let { document ->
                    additionalModelRequestFields = document
                }
            }

            serviceTier = ServiceTier { type = mapServiceTier() }
            applyPerformanceConfig()
            applyRequestMetadata()
            applyPromptVariables()
            applyGuardrailConfig()
        }
    }

    private fun buildKimiConverseRequest(prompt: String, modelId: String = ""): ConverseRequest {
        return buildKimiConverseRequest(listOf(ContentBlock.Text(prompt)), modelId)
    }

    private fun buildKimiAdditionalModelRequestFieldsJson(
        requestedModelId: String,
        toolConfig: JsonObject?
    ): JsonObject? {
        // Kimi 2.5 uses top-level reasoning_config
        if(isKimi25Model(requestedModelId))
        {
            if(!useModelReasoning && toolConfig == null && topK <= 0) return null
            
            return buildJsonObject {
                if(useModelReasoning)
                {
                    put("reasoning_config", getNormalizedReasoningEffort())
                }
                if(topK > 0) put("top_k", topK)
                toolConfig?.let { put("toolConfig", it) }
            }
        }

        // Older/Standard Kimi models use nested inferenceConfig
        val reasoningConfig = buildKimiReasoningConfig(requestedModelId)
        val inferenceConfig = buildJsonObject {
            reasoningConfig?.let { put("reasoningConfig", it) }
            if(topK > 0) put("topK", topK)
        }

        if(inferenceConfig.isEmpty() && toolConfig == null) return null

        return buildJsonObject {
            if(inferenceConfig.isNotEmpty()) put("inferenceConfig", inferenceConfig)
            toolConfig?.let { put("toolConfig", it) }
        }
    }

    private fun buildKimiReasoningConfig(modelId: String): JsonObject? {
        // Kimi K2 Thinking and Kimi 2.5 don't use this nested format
        if(isKimi25Model(modelId) || modelId.contains("-thinking") || !useModelReasoning) return null
        
        val budgetTokens = modelReasoningSettingsV2.takeIf { it > 0 }?.coerceAtMost(maxTokens) ?: maxTokens
        return buildJsonObject {
            put("type", "enabled")
            put("budget_tokens", budgetTokens)
        }
    }

    private fun jsonElementToAny(element: JsonElement): Any? {
        return when(element) {
            is JsonObject -> jsonObjectToMap(element)
            is JsonArray -> element.mapNotNull { jsonElementToAny(it) }
            is JsonPrimitive -> primitiveToAny(element)
            else -> null
        }
    }

    private fun jsonObjectToMap(jsonObject: JsonObject): Map<String, Any> {
        val map = mutableMapOf<String, Any>()
        jsonObject.forEach { (key, value) ->
            jsonElementToAny(value)?.let { map[key] = it }
        }
        return map
    }

    private fun primitiveToAny(primitive: JsonPrimitive): Any? {
        primitive.booleanOrNull?.let { return it }
        primitive.longOrNull?.let { return it }
        primitive.doubleOrNull?.let { return it }
        return primitive.content
    }

    protected fun isKimiModel(modelId: String): Boolean
    {
        return modelId.contains("kimi", ignoreCase = true)
    }

    protected fun isKimi25Model(modelId: String): Boolean
    {
        return modelId.contains("kimi-k2.5", ignoreCase = true)
    }

    /**
     * Determines if the model is DeepSeek R1 (built-in reasoning).
     * R1 models always produce reasoning content automatically.
     * 
     * @param modelId The model identifier to check
     * @return True if the model is DeepSeek R1, false otherwise
     */
    protected fun isDeepSeekR1(modelId: String): Boolean
    {
        return modelId.contains("deepseek.r1", ignoreCase = true) ||
               modelId.contains("us.deepseek.r1", ignoreCase = true)
    }

    /**
     * Determines if the model is DeepSeek V3.1 (hybrid reasoning).
     * V3.1 models require explicit thinking parameter to enable reasoning.
     * 
     * @param modelId The model identifier to check
     * @return True if the model is DeepSeek V3.1, false otherwise
     */
    protected fun isDeepSeekV31(modelId: String): Boolean
    {
        return modelId.contains("deepseek.v3", ignoreCase = true) ||
               modelId.contains("us.deepseek.v3", ignoreCase = true)
    }

    /**
     * Determines if thinking mode should be enabled for DeepSeek models.
     * Only applies to V3.1 models when useModelReasoning is true.
     * R1 models always have reasoning enabled by default.
     * 
     * @param modelId The model identifier to check
     * @return True if thinking parameter should be added, false otherwise
     */
    protected fun shouldEnableDeepSeekThinking(modelId: String): Boolean
    {
        return isDeepSeekV31(modelId) && useModelReasoning
    }

    protected fun isGlmModel(modelId: String): Boolean
    {
        return modelId.contains("glm-4.7", ignoreCase = true)
    }

    protected fun isQwen3Model(modelId: String): Boolean
    {
        return modelId.contains("qwen3", ignoreCase = true) || 
               modelId.contains("-a22b", ignoreCase = true) || 
               modelId.contains("-a3b", ignoreCase = true) ||
               modelId.contains("-a35b", ignoreCase = true)
    }

    private fun getNormalizedReasoningEffort(): String {
        val effort = modelReasoningSettingsV3.takeIf { it.isNotBlank() }?.lowercase()
        if(effort != null)
        {
            return when(effort) {
                "low", "medium", "high" -> effort
                else -> "medium"
            }
        }
        
        if(modelReasoningSettingsV2 > 0)
        {
            return when {
                modelReasoningSettingsV2 >= 2000 -> "high"
                modelReasoningSettingsV2 >= 1000 -> "medium"
                else -> "low"
            }
        }
        
        return "medium"
    }

    private fun computeOpenAIReasoningBudget(): Int
    {
        val configured = modelReasoningSettingsV2.takeIf { it > 0 }
        if(configured != null)
        {
            val maxAllowed = if(maxTokens > 0) maxTokens else configured
            return configured.coerceAtMost(maxAllowed)
        }
        return if(maxTokens > 0) (maxTokens / 4).coerceAtLeast(1000) else 4000
    }

    /**
     * Builds Converse API request for Titan models.
     * Maps TPipe parameters to Titan's Converse API structure.
     * 
     * @param prompt The formatted prompt text
     * @return ConverseRequest for Titan models
     */
    fun buildTitanConverseRequest(contentBlocks: List<ContentBlock>, modelId: String = ""): ConverseRequest
    {
        val messages = mutableListOf<Message>()
        
        messages.add(Message {
            role = ConversationRole.User
            content = contentBlocks
        })
        
        val systemBlocks = if(systemPrompt.isNotEmpty()) {
            listOf(SystemContentBlock.Text(systemPrompt))
        } else emptyList()
        
        return ConverseRequest {
            val targetModelId = modelId.ifEmpty { model }
            this.modelId = targetModelId
            this.messages = messages
            if(systemBlocks.isNotEmpty()) this.system = systemBlocks
            
            inferenceConfig = InferenceConfiguration {
                if(this@BedrockPipe.maxTokens > 0) maxTokens = this@BedrockPipe.maxTokens
                if(this@BedrockPipe.temperature > 0) temperature = this@BedrockPipe.temperature.toFloat()
                if(this@BedrockPipe.topP > 0) topP = this@BedrockPipe.topP.toFloat()
                if(this@BedrockPipe.stopSequences.isNotEmpty()) stopSequences = this@BedrockPipe.stopSequences
            }
            
            // Titan-specific additional model fields
            if(topK > 0)
            {
                val documentMap = mutableMapOf<String, Document?>()
                documentMap["topK"] = Document.Number(this@BedrockPipe.topK)
                additionalModelRequestFields = Document.Map(documentMap)
            }
            
            serviceTier = ServiceTier { type = mapServiceTier() }
            applyPerformanceConfig()
            applyRequestMetadata()
            applyPromptVariables()
            applyGuardrailConfig()
        }
    }

    private fun buildTitanConverseRequest(prompt: String, modelId: String = ""): ConverseRequest {
        return buildTitanConverseRequest(listOf(ContentBlock.Text(prompt)), modelId)
    }

    /**
     * Builds Converse API request for AI21 Jurassic models.
     * 
     * @param prompt The formatted prompt text
     * @return ConverseRequest for AI21 models
     */
    fun buildAI21ConverseRequest(contentBlocks: List<ContentBlock>, modelId: String = ""): ConverseRequest
    {
        val messages = mutableListOf<Message>()
        
        messages.add(Message {
            role = ConversationRole.User
            content = contentBlocks
        })
        
        return ConverseRequest {
            val targetModelId = modelId.ifEmpty { model }
            this.modelId = targetModelId
            this.messages = messages
            
            inferenceConfig = InferenceConfiguration {
                if(this@BedrockPipe.maxTokens > 0) maxTokens = this@BedrockPipe.maxTokens
                if(this@BedrockPipe.temperature > 0) temperature = this@BedrockPipe.temperature.toFloat()
                if(this@BedrockPipe.topP > 0) topP = this@BedrockPipe.topP.toFloat()
                if(this@BedrockPipe.stopSequences.isNotEmpty()) stopSequences = this@BedrockPipe.stopSequences
            }
            
            // AI21-specific additional model fields
            val documentMap = mutableMapOf<String, Document?>()
            if(this@BedrockPipe.topK > 0)
            {
                documentMap["topK"] = Document.Number(this@BedrockPipe.topK)
            }
            documentMap["countPenalty"] = Document.Map(mutableMapOf("scale" to Document.Number(0.0)))
            
            // Add model-specific OpenAI parameters (AI21 supports penalties in custom format)
            val openAIParams = getModelSpecificOpenAIParameters(model)
            documentMap.putAll(openAIParams)
            
            // Set default penalties if no OpenAI parameters were added
            if(!documentMap.containsKey("presencePenalty"))
            {
                documentMap["presencePenalty"] = Document.Map(mutableMapOf("scale" to Document.Number(0.0)))
            }
            if(!documentMap.containsKey("frequencyPenalty"))
            {
                documentMap["frequencyPenalty"] = Document.Map(mutableMapOf("scale" to Document.Number(0.0)))
            }
            
            additionalModelRequestFields = Document.Map(documentMap)
            
            serviceTier = ServiceTier { type = mapServiceTier() }
            applyPerformanceConfig()
            applyRequestMetadata()
            applyPromptVariables()
            applyGuardrailConfig()
        }
    }

    private fun buildAI21ConverseRequest(prompt: String, modelId: String = ""): ConverseRequest {
        return buildAI21ConverseRequest(listOf(ContentBlock.Text(prompt)), modelId)
    }

    /**
     * Builds Converse API request for Cohere Command models.
     * 
     * @param prompt The formatted prompt text
     * @return ConverseRequest for Cohere models
     */
    fun buildCohereConverseRequest(contentBlocks: List<ContentBlock>, modelId: String = ""): ConverseRequest
    {
        val messages = mutableListOf<Message>()
        
        messages.add(Message {
            role = ConversationRole.User
            content = contentBlocks
        })
        
        return ConverseRequest {
            val targetModelId = modelId.ifEmpty { model }
            this.modelId = targetModelId
            this.messages = messages
            
            inferenceConfig = InferenceConfiguration {
                if(this@BedrockPipe.maxTokens > 0) maxTokens = this@BedrockPipe.maxTokens
                if(this@BedrockPipe.temperature > 0) temperature = this@BedrockPipe.temperature.toFloat()
                if(this@BedrockPipe.topP > 0) topP = this@BedrockPipe.topP.toFloat()
                if(this@BedrockPipe.stopSequences.isNotEmpty()) stopSequences = this@BedrockPipe.stopSequences
            }
            
            // Cohere-specific additional model fields
            val documentMap = mutableMapOf<String, Document?>()
            if(this@BedrockPipe.topK > 0)
            {
                documentMap["k"] = Document.Number(this@BedrockPipe.topK)
            }
            documentMap["return_likelihoods"] = Document.String("NONE")
            documentMap["truncate"] = Document.String("END")
            additionalModelRequestFields = Document.Map(documentMap)
            
            serviceTier = ServiceTier { type = mapServiceTier() }
            applyPerformanceConfig()
            applyRequestMetadata()
            applyPromptVariables()
            applyGuardrailConfig()
        }
    }

    private fun buildCohereConverseRequest(prompt: String, modelId: String = ""): ConverseRequest {
        return buildCohereConverseRequest(listOf(ContentBlock.Text(prompt)), modelId)
    }

    /**
     * Builds Converse API request for Meta Llama models.
     * 
     * @param prompt The formatted prompt text
     * @return ConverseRequest for Llama models
     */
    fun buildLlamaConverseRequest(contentBlocks: List<ContentBlock>, modelId: String = ""): ConverseRequest
    {
        val messages = mutableListOf<Message>()
        
        messages.add(Message {
            role = ConversationRole.User
            content = contentBlocks
        })
        
        val systemBlocks = if(systemPrompt.isNotEmpty()) {
            listOf(SystemContentBlock.Text(systemPrompt))
        } else emptyList()
        
        return ConverseRequest {
            val targetModelId = modelId.ifEmpty { model }
            this.modelId = targetModelId
            this.messages = messages
            if(systemBlocks.isNotEmpty()) this.system = systemBlocks
            
            inferenceConfig = InferenceConfiguration {
                if(this@BedrockPipe.maxTokens > 0) maxTokens = this@BedrockPipe.maxTokens
                if(this@BedrockPipe.temperature > 0) temperature = this@BedrockPipe.temperature.toFloat()
                if(this@BedrockPipe.topP > 0) topP = this@BedrockPipe.topP.toFloat()
                if(this@BedrockPipe.stopSequences.isNotEmpty()) stopSequences = this@BedrockPipe.stopSequences
            }
            
            // Llama-specific additional model fields
            if(topK > 0)
            {
                val documentMap = mutableMapOf<String, Document?>()
                documentMap["top_k"] = Document.Number(this@BedrockPipe.topK)
                additionalModelRequestFields = Document.Map(documentMap)
            }
            
            serviceTier = ServiceTier { type = mapServiceTier() }
            applyPerformanceConfig()
            applyRequestMetadata()
            applyPromptVariables()
            applyGuardrailConfig()
        }
    }

    private fun buildLlamaConverseRequest(prompt: String, modelId: String = ""): ConverseRequest {
        return buildLlamaConverseRequest(listOf(ContentBlock.Text(prompt)), modelId)
    }

    /**
     * Builds Converse API request for Mistral models.
     * 
     * @param prompt The formatted prompt text
     * @return ConverseRequest for Mistral models
     */
    fun buildMistralConverseRequest(contentBlocks: List<ContentBlock>, modelId: String = ""): ConverseRequest
    {
        val messages = mutableListOf<Message>()
        
        messages.add(Message {
            role = ConversationRole.User
            content = contentBlocks
        })
        
        val systemBlocks = if(systemPrompt.isNotEmpty()) {
            listOf(SystemContentBlock.Text(systemPrompt))
        } else emptyList()
        
        return ConverseRequest {
            val targetModelId = modelId.ifEmpty { model }
            this.modelId = targetModelId
            this.messages = messages
            if(systemBlocks.isNotEmpty()) this.system = systemBlocks
            
            inferenceConfig = InferenceConfiguration {
                if(this@BedrockPipe.maxTokens > 0) maxTokens = this@BedrockPipe.maxTokens
                if(this@BedrockPipe.temperature > 0) temperature = this@BedrockPipe.temperature.toFloat()
                if(this@BedrockPipe.topP > 0) topP = this@BedrockPipe.topP.toFloat()
                if(this@BedrockPipe.stopSequences.isNotEmpty()) stopSequences = this@BedrockPipe.stopSequences
            }
            
            // Mistral-specific additional model fields
            val documentMap = mutableMapOf<String, Document?>()
            if(this@BedrockPipe.topK > 0)
            {
                documentMap["top_k"] = Document.Number(this@BedrockPipe.topK)
            }
            documentMap["safe_prompt"] = Document.Boolean(false)
            additionalModelRequestFields = Document.Map(documentMap)
            
            serviceTier = ServiceTier { type = mapServiceTier() }
            applyPerformanceConfig()
            applyRequestMetadata()
            applyPromptVariables()
            applyGuardrailConfig()
        }
    }

    private fun buildMistralConverseRequest(prompt: String, modelId: String = ""): ConverseRequest {
        return buildMistralConverseRequest(listOf(ContentBlock.Text(prompt)), modelId)
    }

    /**
     * Builds generic Converse API request for unknown models.
     * Fallback when model-specific builders are not available.
     * 
     * @param prompt The formatted prompt text
     * @return ConverseRequest using generic format
     */
    fun buildGenericConverseRequest(contentBlocks: List<ContentBlock>, modelId: String = ""): ConverseRequest
    {
        val messages = mutableListOf<Message>()
        
        messages.add(Message {
            role = ConversationRole.User
            content = contentBlocks
        })
        
        val systemBlocks = if(systemPrompt.isNotEmpty()) {
            listOf(SystemContentBlock.Text(systemPrompt))
        } else emptyList()
        
        return ConverseRequest {
            val targetModelId = modelId.ifEmpty { model }
            this.modelId = targetModelId
            this.messages = messages
            if(systemBlocks.isNotEmpty()) this.system = systemBlocks
            
            inferenceConfig = InferenceConfiguration {
                if(this@BedrockPipe.maxTokens > 0) maxTokens = this@BedrockPipe.maxTokens
                if(this@BedrockPipe.temperature > 0) temperature = this@BedrockPipe.temperature.toFloat()
                if(this@BedrockPipe.topP > 0) topP = this@BedrockPipe.topP.toFloat()
                if(this@BedrockPipe.stopSequences.isNotEmpty()) stopSequences = this@BedrockPipe.stopSequences
            }
            
            serviceTier = ServiceTier { type = mapServiceTier() }
            applyPerformanceConfig()
            applyRequestMetadata()
            applyPromptVariables()
            applyGuardrailConfig()
        }
    }

    private fun buildGenericConverseRequest(prompt: String, modelId: String = ""): ConverseRequest {
        return buildGenericConverseRequest(listOf(ContentBlock.Text(prompt)), modelId)
    }

    /**
     * Builds Converse API request for Qwen models.
     * 
     * Maps TPipe parameters to Qwen3's Converse API structure.
     * Supports reasoning mode via additionalModelRequestFields:
     * - enable_thinking: Boolean flag to enable reasoning
     * - thinking_budget: Token budget for reasoning (default: maxTokens/4, min 1000)
     * - top_k: Top-K sampling parameter
     * - stop: Stop sequences array
     * 
     * @param contentBlocks List of content blocks (text and/or images)
     * @return ConverseRequest configured for Qwen models
     * @see useModelReasoning for enabling reasoning mode
     * @see modelReasoningSettingsV2 for custom thinking budget
     */
    fun buildQwenConverseRequest(contentBlocks: List<ContentBlock>, modelId: String = ""): ConverseRequest
    {
        val targetModelId = modelId.ifEmpty { model }
        val messages = mutableListOf<Message>()
        
        messages.add(Message {
            role = ConversationRole.User
            content = contentBlocks
        })
        

        val systemBlocks = mutableListOf<SystemContentBlock>()
        
        // Add main system prompt
        if(systemPrompt.isNotEmpty())
        {
            systemBlocks.add(SystemContentBlock.Text(systemPrompt))
        }

        /** Bind PCP context if the model directly supports tool calls.
         * This will happen regardless of weather prompt injection is enabled. Disable prompt injection for
         * models that don't need it.
         */
        if(!pcpContext.tpipeOptions.isEmpty())
        {
            val pcpInstructions = "Available tools: ${com.TTT.Util.serialize(pcpContext, false)}\n\nEach tool's parameters include an \"isRequired\" field - you MUST provide all parameters where isRequired is true, while parameters where isRequired is false are optional and may be omitted."
            systemBlocks.add(SystemContentBlock.Text(pcpInstructions))
        }
        
        return ConverseRequest {
            this.modelId = targetModelId
            this.messages = messages
            if(systemBlocks.isNotEmpty()) this.system = systemBlocks
            
            inferenceConfig = InferenceConfiguration {
                if(this@BedrockPipe.maxTokens > 0) maxTokens = this@BedrockPipe.maxTokens
                if(this@BedrockPipe.temperature > 0) temperature = this@BedrockPipe.temperature.toFloat()
                if(this@BedrockPipe.topP > 0) topP = this@BedrockPipe.topP.toFloat()
            }
            
            // Apply all model-specific parameters via centralized helper
            val documentMap = getModelSpecificOpenAIParameters(targetModelId)
            if(documentMap.isNotEmpty())
            {
                additionalModelRequestFields = Document.Map(documentMap)
            }
            
            serviceTier = ServiceTier { type = mapServiceTier() }
            applyPerformanceConfig()
            applyRequestMetadata()
            applyPromptVariables()
            applyGuardrailConfig()
        }
    }

    private fun buildQwenConverseRequest(prompt: String, modelId: String = ""): ConverseRequest {
        return buildQwenConverseRequest(listOf(ContentBlock.Text(prompt)), modelId)
    }

    /**
     * Generates text using Converse API for all supported models.
     * Uses model-specific Converse request builders.
     * 
     * @param client BedrockRuntimeClient instance
     * @param modelId Model identifier
     * @param prompt The formatted prompt text
     * @return Generated text response
     */
    /**
     * Converts a historical [com.TTT.Pipe.BinaryContent] attachment into a Bedrock Converse
     * [ContentBlock]. Subclasses with multimodal support override this method.
     *
     * @param binary Historical binary attachment from [ConverseHistory].
     * @return Converted Bedrock [ContentBlock], or null when unsupported.
     */
    protected open fun convertHistoryBinaryToConverseBlock(binary: com.TTT.Pipe.BinaryContent): ContentBlock? = null

    /**
     * Builds Bedrock Converse [Message] items from [content.context.converseHistory] plus
     * [content.text], preserving historical binary blocks on their originating user turns,
     * deduplicating trailing [binaryBlocks] already emitted in history, and placing Bedrock
     * [ContentBlock.CachePoint] markers on `lastIndex - 1` (and `lastIndex - 3` when `size >= 4`)
     * when [enableCaching] is active.
     */
    fun buildBedrockConverseMessages(
        content: MultimodalContent,
        binaryBlocks: List<ContentBlock> = emptyList()
    ): List<Message>
    {
        val turns = ConverseHistoryMessageBuilder.buildMultiTurnMessages(
            history = content.context.converseHistory,
            currentUserPrompt = content.text,
            strictAlternation = true
        )
        val lastHistoryBinaries = turns.lastOrNull { it.binaryContent.isNotEmpty() }?.binaryContent.orEmpty()
        val allHistoryBinaryRefs = turns.flatMap { it.binaryContent }
        val trailingBlocks = if(binaryBlocks.isEmpty())
        {
            emptyList()
        }

        else if(content.binaryContent.isNotEmpty() &&
            content.binaryContent.all { candidate ->
                allHistoryBinaryRefs.any { it === candidate } || lastHistoryBinaries.any { it == candidate }
            }
        )
        {
            emptyList()
        }

        else
        {
            binaryBlocks
        }

        val built = turns.mapIndexed { idx, turn ->
            val role = if(turn.role == "assistant") ConversationRole.Assistant else ConversationRole.User
            val blocks = mutableListOf<ContentBlock>()
            if(turn.text.isNotEmpty())
            {
                blocks.add(ContentBlock.Text(turn.text))
            }

            if(role == ConversationRole.User && turn.binaryContent.isNotEmpty())
            {
                turn.binaryContent.mapNotNull(::convertHistoryBinaryToConverseBlock).forEach(blocks::add)
            }

            if(idx == turns.lastIndex && role == ConversationRole.User && trailingBlocks.isNotEmpty())
            {
                blocks.addAll(trailingBlocks)
            }

            if(blocks.isEmpty())
            {
                blocks.add(ContentBlock.Text(""))
            }

            Message {
                this.role = role
                this.content = blocks
            }
        }.toMutableList()

        if(enableCaching && built.size >= 2)
        {
            val breakpointIndices = buildList {
                if(built.size >= 4)
                {
                    add(built.lastIndex - 3)
                }
                add(built.lastIndex - 1)
            }
            for(bpIndex in breakpointIndices)
            {
                val msg = built[bpIndex]
                val updated = msg.content.orEmpty().toMutableList().apply {
                    add(ContentBlock.CachePoint(CachePointBlock { type = CachePointType.Default }))
                }
                built[bpIndex] = Message {
                    this.role = msg.role
                    this.content = updated
                }
            }
        }

        return built
    }

    /**
     * Applies multi-turn [ConverseHistory] messages and cache points to [request] when
     * [content] carries structured history.
     */
    protected fun applyMultiTurnConverseHistory(
        request: ConverseRequest,
        content: MultimodalContent?,
        binaryBlocks: List<ContentBlock> = emptyList()
    ): ConverseRequest
    {
        if(content == null || !ConverseHistoryMessageBuilder.hasStructuredHistory(content))
        {
            return request
        }

        val multiTurnMessages = buildBedrockConverseMessages(content, binaryBlocks)
        val updatedSystem = if(enableCaching && !request.system.isNullOrEmpty())
        {
            val existingSystem = request.system.orEmpty()
            if(existingSystem.lastOrNull() is SystemContentBlock.CachePoint)
            {
                existingSystem
            }

            else
            {
                existingSystem + SystemContentBlock.CachePoint(CachePointBlock { type = CachePointType.Default })
            }
        }

        else
        {
            request.system
        }

        return request.copy {
            messages = multiTurnMessages
            system = updatedSystem
        }
    }

    /**
     * Standardizes Bedrock [pipeTokenUsage] (`inputTokens` = uncached + cacheRead + cacheWrite).
     */
    protected fun syncBedrockTokenUsage(
        rawInput: Int,
        rawOutput: Int,
        cacheRead: Int,
        cacheWrite: Int
    ): Int
    {
        val totalInput = if(rawInput > 0 || cacheRead > 0 || cacheWrite > 0) rawInput + cacheRead + cacheWrite else 0
        if(comprehensiveTokenTracking)
        {
            if(totalInput > 0) pipeTokenUsage.inputTokens = totalInput
            if(rawOutput > 0) pipeTokenUsage.outputTokens = rawOutput
            pipeTokenUsage.cacheReadInputTokens = cacheRead
            pipeTokenUsage.cacheCreationInputTokens = cacheWrite
            pipeTokenUsage.recalculateTotals()
        }
        return totalInput
    }

    private suspend fun generateWithConverseApi(
        client: BedrockRuntimeClient,
        modelId: String,
        resolvedModelId: String,
        prompt: String,
        structuredContent: MultimodalContent? = null
    ): MultimodalContent
    {
        return try {
            val baseRequest = when
            {
                modelId.contains("qwen") -> buildQwenConverseRequest(prompt, resolvedModelId)
                isGlmModel(modelId) -> buildGlmConverseRequest(prompt, resolvedModelId)
                modelId.contains("anthropic.claude") -> buildClaudeConverseRequest(prompt, resolvedModelId)
                modelId.contains("amazon.nova") -> buildNovaConverseRequest(prompt, resolvedModelId)
                modelId.contains("minimax") -> buildMiniMaxConverseRequest(prompt, resolvedModelId)
                isKimiModel(modelId) -> buildKimiConverseRequest(prompt, resolvedModelId)
                modelId.contains("amazon.titan") -> buildTitanConverseRequest(prompt, resolvedModelId)
                modelId.contains("ai21.j2") -> buildAI21ConverseRequest(prompt, resolvedModelId)
                modelId.contains("cohere.command") -> buildCohereConverseRequest(prompt, resolvedModelId)
                modelId.contains("meta.llama") -> buildLlamaConverseRequest(prompt, resolvedModelId)
                modelId.contains("mistral") -> buildMistralConverseRequest(prompt, resolvedModelId)
                modelId.contains("deepseek") -> buildDeepSeekConverseRequestObject(resolvedModelId, prompt)
                modelId.contains("openai.gpt-oss") -> buildGptOssConverseRequest(resolvedModelId, prompt)
                else -> buildGenericConverseRequest(prompt, resolvedModelId) // Fallback
            }
            val converseRequest = applyMultiTurnConverseHistory(baseRequest, structuredContent)
            
            // Check for streaming first
            if(streamingEnabled)
            {
                val streamingResult = executeConverseStream(client, modelId, converseRequest, "ConverseStream")
                if(streamingResult != null)
                {
                    return streamingResult
                }
            }
            
            val response = client.converse(converseRequest)
            println("DEBUG: Converse response: $response")
            val outputMessage = response.output?.asMessage()
            val content = outputMessage?.content
            
            // Extract stop reason from Converse API response
            val converseStopReason = response.stopReason?.value ?: ""
            val isConverseOverflow = isMaxTokenStopReason(converseStopReason)
            
            // Extract text content from response
            val extractedText = content?.mapNotNull { contentBlock ->
                when(contentBlock)
                {
                    is ContentBlock.Text -> contentBlock.value
                    else -> null
                }
            }?.joinToString("\n") ?: ""
            
            // Store the full response for reasoning extraction
            lastConverseResponse = response
            
            // Extract reasoning content from the response
            val reasoningContent = extractReasoningFromConverseResponse(response)
            
            // Collect comprehensive metadata about the response for tracing
            val responseMetadata = mutableMapOf<String, Any>(
                "responseLength" to extractedText.length,
                "success" to true,
                "apiType" to "ConverseAPI"
            )

            // Add stop reason if available
            if(converseStopReason.isNotEmpty())
            {
                responseMetadata["stopReason"] = converseStopReason
            }

            // Extract token usage if available
            response.usage?.let { usage ->
                val cacheRead = usage.cacheReadInputTokens ?: 0
                val cacheWrite = usage.cacheWriteInputTokens ?: 0
                val standardizedInput = syncBedrockTokenUsage(usage.inputTokens, usage.outputTokens, cacheRead, cacheWrite)
                responseMetadata["inputTokens"] = standardizedInput
                responseMetadata["outputTokens"] = usage.outputTokens
                responseMetadata["totalTokens"] = standardizedInput + usage.outputTokens
                if(cacheRead > 0) responseMetadata["cacheReadTokens"] = cacheRead
                if(cacheWrite > 0) responseMetadata["cacheCreationTokens"] = cacheWrite
            }

            // Add reasoning metadata if reasoning content was found
            if(reasoningContent.isNotEmpty())
            {
                responseMetadata["reasoningContent"] = reasoningContent
                responseMetadata["modelSupportsReasoning"] = true
                responseMetadata["reasoningEnabled"] = useModelReasoning
            }

            // Handle max token overflow for Converse API
            if(isConverseOverflow)
            {
                responseMetadata["maxTokenOverflow"] = true

                if(allowMaxTokenOverflow && extractedText.isNotEmpty())
                {
                    // Allow overflow with content
                    val overflowResult = MultimodalContent(text = extractedText, modelReasoning = reasoningContent)
                    trace(TraceEventType.API_CALL_SUCCESS, TracePhase.EXECUTION, overflowResult, metadata = responseMetadata + mapOf("overflowAllowed" to true))
                    return overflowResult
                }

                else if(!allowMaxTokenOverflow)
                {
                    // Treat as error
                    trace(TraceEventType.API_CALL_FAILURE, TracePhase.EXECUTION, 
                          error = RuntimeException("Max tokens exceeded"),
                          metadata = responseMetadata + mapOf("overflowAllowed" to false))
                    return MultimodalContent("")
                }

                else
                {
                    // No content despite overflow being allowed
                    trace(TraceEventType.API_CALL_FAILURE, TracePhase.EXECUTION,
                          error = RuntimeException("Max tokens exceeded with no content output"),
                          metadata = responseMetadata + mapOf("overflowAllowed" to true, "noContent" to true))
                    return MultimodalContent("")
                }
            }
            
            var result = MultimodalContent(text = extractedText, modelReasoning = reasoningContent)
            result = splitInterleavedReasoning(result)

            // Trace successful completion
            trace(TraceEventType.API_CALL_SUCCESS, TracePhase.EXECUTION, result, metadata = responseMetadata)

            return result
            
        }
        catch(e: Exception)
        {
            println("DEBUG: generateWithConverseApi failed for model $modelId: ${e.message}")
            e.printStackTrace()
            trace(TraceEventType.API_CALL_FAILURE, TracePhase.EXECUTION, error = e)
            MultimodalContent("")
        }
    }

    /**
     * Builds ConverseRequest for streaming based on model type.
     * 
     * Factory method that creates appropriate ConverseRequest objects for different
     * model families when using streaming APIs. Routes to model-specific builders.
     * 
     * @param modelId Model identifier to determine request format
     * @param prompt User prompt text
     * @return ConverseRequest for the specified model or null if unsupported
     */
    private fun buildConverseRequestForStreaming(modelId: String, resolvedModelId: String, prompt: String): ConverseRequest? {
        return when {
            modelId.contains("openai.gpt-oss") -> buildGptOssConverseRequest(resolvedModelId, prompt)
            modelId.contains("deepseek" ) -> buildDeepSeekConverseRequestObject(resolvedModelId, prompt)
            modelId.contains("qwen") -> buildQwenConverseRequest(prompt, resolvedModelId)
            isGlmModel(modelId) -> buildGlmConverseRequest(prompt, resolvedModelId)
            modelId.contains("anthropic.claude") -> buildClaudeConverseRequest(prompt, resolvedModelId)
            modelId.contains("amazon.nova") -> buildNovaConverseRequest(prompt, resolvedModelId)
            modelId.contains("amazon.titan") -> buildTitanConverseRequest(prompt, resolvedModelId)
            modelId.contains("ai21.j2") -> buildAI21ConverseRequest(prompt, resolvedModelId)
            modelId.contains("cohere.command") -> buildCohereConverseRequest(prompt, resolvedModelId)
            modelId.contains("meta.llama") -> buildLlamaConverseRequest(prompt, resolvedModelId)
            modelId.contains("mistral") -> buildMistralConverseRequest(prompt, resolvedModelId)
            else -> buildGenericConverseRequest(prompt, resolvedModelId)
        }
    }

    /**
     * Handles Converse API generation with model-specific routing.
     * 
     * Routes Converse API calls to appropriate handlers based on model type.
     * Supports streaming and non-streaming modes with automatic fallback
     * for models that have compatibility issues.
     * 
     * @param client BedrockRuntimeClient instance
     * @param modelId Model identifier for routing
     * @param prompt User prompt text
     * @param originalPrompt Original prompt for fallback scenarios
     * @return Generated text response
     */
    // DEPRECATED: Legacy wrapper function - no longer used
    /**
     * Handles GPT-OSS Converse API calls with streaming support.
     * 
     * Manages GPT-OSS specific Converse API interactions including streaming
     * via ConverseStream when enabled. Includes comprehensive tracing for
     * debugging and monitoring.
     * 
     * @param client BedrockRuntimeClient instance
     * @param modelId GPT-OSS model identifier
     * @param prompt User prompt text
     * @return Generated text response
     */
    private suspend fun handleGptOssConverse(
        client: BedrockRuntimeClient,
        modelId: String,
        prompt: String
    ): String {
        if(streamingEnabled)
        {
            val streamingRequest = buildGptOssConverseRequest(modelId, prompt)
            val streamingResult = executeConverseStream(client, modelId, streamingRequest, "GPT-OSS ConverseStream")
            if(streamingResult != null)
            {
                return streamingResult.text
            }
        }

        trace(TraceEventType.API_CALL_START, TracePhase.EXECUTION,
              metadata = mapOf("apiType" to "GPT-OSS ConverseAPI", "modelId" to modelId, "streaming" to false))
        val result = generateGptOssWithConverseApi(client, modelId, prompt)
        trace(TraceEventType.API_CALL_SUCCESS, TracePhase.EXECUTION,
              metadata = mapOf("responseLength" to result.length, "modelId" to modelId, "streaming" to false))
        return result
    }

    /**
     * Handles DeepSeek Converse API calls with automatic fallback.
     * 
     * Manages DeepSeek specific Converse API interactions with streaming support
     * and automatic fallback to Invoke API when Converse fails or returns
     * SdkUnknown content blocks.
     * 
     * @param client BedrockRuntimeClient instance
     * @param modelId DeepSeek model identifier
     * @param prompt User prompt text
     * @param originalPrompt Original prompt for Invoke API fallback
     * @return Generated text response
     */
    private suspend fun handleDeepSeekConverse(
        client: BedrockRuntimeClient,
        modelId: String,
        prompt: String,
        originalPrompt: String
    ): String {
        if(streamingEnabled)
        {
            val streamingRequest = buildDeepSeekConverseRequestObject(modelId, prompt)
            val streamingResult = executeConverseStream(client, modelId, streamingRequest, "DeepSeek ConverseStream")
            if(streamingResult != null && streamingResult.text.isNotEmpty() && !streamingResult.text.contains("SdkUnknown"))
            {
                return streamingResult.text
            }

            if(streamingResult != null && streamingResult.text.contains("SdkUnknown"))
            {
                trace(TraceEventType.API_CALL_FAILURE, TracePhase.EXECUTION,
                      metadata = mapOf(
                          "apiType" to "DeepSeek ConverseStream",
                          "modelId" to modelId,
                          "streaming" to true,
                          "fallbackReason" to "Converse stream returned SdkUnknown"
                      ))
            }
        }

        trace(TraceEventType.API_CALL_START, TracePhase.EXECUTION,
              metadata = mapOf("apiType" to "DeepSeek ConverseAPI", "modelId" to modelId, "streaming" to false))
        val converseResult = generateWithConverseApi(client, modelId, modelId, prompt)

        if(converseResult.text.isEmpty() || converseResult.text.contains("SdkUnknown"))
        {
            trace(TraceEventType.API_CALL_FAILURE, TracePhase.EXECUTION,
                  metadata = mapOf(
                      "apiType" to "DeepSeek ConverseAPI",
                      "modelId" to modelId,
                      "streaming" to false,
                      "fallbackReason" to "Converse API failed"
                  ))

            val originalUseConverseApi = useConverseApi
            useConverseApi = false
            val invokeResult = generateText(originalPrompt)
            useConverseApi = originalUseConverseApi
            return invokeResult
        }

        trace(TraceEventType.API_CALL_SUCCESS, TracePhase.EXECUTION,
              metadata = mapOf("responseLength" to converseResult.text.length, "modelId" to modelId, "streaming" to false))
        return converseResult.text
    }

    /**
     * Handles generic Converse API calls for all other models.
     * 
     * Manages Converse API interactions for models other than GPT-OSS and DeepSeek.
     * Supports streaming via ConverseStream when enabled and includes tracing.
     * 
     * @param client BedrockRuntimeClient instance
     * @param modelId Model identifier
     * @param prompt User prompt text
     * @return Generated text response
     */
    private suspend fun handleGenericConverse(
        client: BedrockRuntimeClient,
        modelId: String,
        prompt: String
    ): String {
        if(streamingEnabled)
        {
            val streamingRequest = buildConverseRequestForStreaming(modelId, modelId, prompt)
            if(streamingRequest != null)
            {
                val streamingResult = executeConverseStream(client, modelId, streamingRequest, "ConverseStream")
                if(streamingResult != null)
                {
                    return streamingResult.text
                }
            }
        }

        trace(TraceEventType.API_CALL_START, TracePhase.EXECUTION,
              metadata = mapOf("apiType" to "ConverseAPI", "modelId" to modelId, "streaming" to false))
        val result = generateWithConverseApi(client, modelId, modelId, prompt)
        trace(TraceEventType.API_CALL_SUCCESS, TracePhase.EXECUTION,
              metadata = mapOf("responseLength" to result.text.length, "modelId" to modelId, "streaming" to false))
        return result.text
    }

    protected suspend fun executeConverseStream(
        client: BedrockRuntimeClient,
        modelId: String,
        request: ConverseRequest,
        apiLabel: String
    ): MultimodalContent? {
        // DEBUG: Capture the full request including additionalModelRequestFields
        trace(TraceEventType.API_CALL_START, TracePhase.EXECUTION,
              metadata = mapOf(
                  "apiType" to apiLabel,
                  "modelId" to modelId,
                  "streaming" to true,
                  "requestObject" to request.toString(),
                  "hasAdditionalFields" to (request.additionalModelRequestFields != null),
                  "additionalFieldsValue" to (request.additionalModelRequestFields?.toString() ?: "null")
              ))

        // Initialize builders for collecting streaming content
        val textBuilder = StringBuilder()
        val reasoningBuilder = StringBuilder()
        var stopReason = ""
        var overflowDetected = false
        val usageMetadata = mutableMapOf<String, Any>()

        // Per-block tracking for streaming tool-call capture.
        // ConverseStream may contain several content blocks per message — we want
        // to capture each tool-use block with its full input (which is delivered
        // across multiple ContentBlockDelta events as JSON fragments).
        //
        // Block index from the wire event drives all of these maps, so a stream
        // that reorders blocks or interleaves text + tool-use blocks is still
        // reassembled correctly.
        val perBlockToolUseIds = mutableMapOf<Int, String>()                // blockIndex -> toolUseId
        val perBlockToolUseNames = mutableMapOf<Int, String>()               // blockIndex -> tool name
        val perBlockStopReasons = mutableMapOf<Int, String>()                // blockIndex -> stop reason (Task 7; reserved for future use)
        var currentBlockIndex = 0
        val toolUseAccumulator = mutableMapOf<Int, StringBuilder>()          // blockIndex -> accumulated input JSON
        val collectedToolUse = mutableListOf<aws.sdk.kotlin.services.bedrockruntime.model.ToolUseBlock>()

        // Per-block citation reassembly state.
        // AWS streaming pattern (verified via AWS docs): a single content block carries
        // a single citation, accumulated via multiple CitationsDelta events. Each delta
        // updates the citation's metadata (title/source/location) and appends a
        // sourceContent.text fragment. We accumulate per-block and emit one or more
        // Citation objects on ContentBlockStop.
        val collectedCitations = mutableListOf<aws.sdk.kotlin.services.bedrockruntime.model.Citation>()
        val perBlockCitationAcc = mutableMapOf<Int, BlockCitationAcc>()

        return try {
            // Execute the streaming Converse API call
            val finalText = client.converseStream(request.toStreamRequest()) { response ->
                // Process the streaming response events
                response.stream?.collect { event ->

                    // NEW: MessageStart — first block of the assistant message.
                    // We don't currently track anything here beyond acknowledging
                    // it for future tracing; included so the streaming contract
                    // is fully covered.
                    event.asMessageStartOrNull()?.let {
                        // no-op for now
                    }

                    // NEW: ContentBlockStart — capture toolUseId + name per block.
                    // Sets perBlockToolUseIds[blockIndex] + perBlockToolUseNames[blockIndex]
                    // when the start event announces a tool-use block. Text blocks
                    // also produce a start event with start = null; the let-chain
                    // on asToolUseOrNull() handles that cleanly.
                    event.asContentBlockStartOrNull()?.let { startEvent ->
                        currentBlockIndex = startEvent.contentBlockIndex
                        startEvent.start?.asToolUseOrNull()?.let { toolStart ->
                            perBlockToolUseIds[currentBlockIndex] = toolStart.toolUseId
                            perBlockToolUseNames[currentBlockIndex] = toolStart.name
                            // Pre-create the accumulator so the first delta appends
                            // to an empty builder rather than never appending if a
                            // zero-fragment tool-use happens (rare but well-defined).
                            toolUseAccumulator.getOrPut(currentBlockIndex) { StringBuilder() }
                        }
                    }

                    // Handle content block deltas (text, reasoning, AND tool-use input chunks)
                    event.asContentBlockDeltaOrNull()?.let { deltaEvent ->
                        val blockIndex = deltaEvent.contentBlockIndex
                        // Extract text deltas and emit to callback
                        deltaEvent.delta?.asTextOrNull()?.let { deltaText ->
                            /**
                             * A reasoning segment may still be open from
                             * earlier deltas in this stream; close it before
                             * text bytes so subscribers see
                             * [ReasoningStream.OPEN_TAG]...[CLOSE_TAG]text.
                             */
                            if(reasoningSegmentOpen)
                            {
                                emitReasoningStreamingEnd()
                            }

                            textBuilder.append(deltaText)
                            emitStreamingChunk(deltaText)
                        }
                        /**
                         * Extract reasoning deltas for models that support it.
                         * Base hooks gate on [streamModelReasoning] and wrap
                         * the segment in ReasoningStream markers; raw capture
                         * into reasoningBuilder stays unconditional.
                         */
                        deltaEvent.delta?.asReasoningContentOrNull()?.asTextOrNull()?.let { reasoningDelta ->
                            reasoningBuilder.append(reasoningDelta)
                            emitReasoningStreamingChunk(reasoningDelta)
                        }
                        // NEW: ToolUse delta — accumulate input JSON fragments.
                        // ConverseStream splits tool-use input across many delta events;
                        // we reassemble per blockIndex and finalize at ContentBlockStop.
                        deltaEvent.delta?.asToolUseOrNull()?.let { toolDelta ->
                            val acc = toolUseAccumulator.getOrPut(blockIndex) { StringBuilder() }
                            acc.append(toolDelta.input)
                        }
                        // Citation delta — accumulate per-block for reassembly.
                        //
                        // AWS streaming pattern (verified via AWS docs):
                        // "CitationsDelta contains incremental updates to citation
                        // information during streaming responses. This allows
                        // clients to build up citation data progressively as the
                        // response is generated." — so multiple CitationsDelta
                        // events within a single content block are fragments of
                        // ONE citation (same metadata, accumulating text).
                        //
                        // Reassembly key: (title, source, location). All three are
                        // optional per AWS docs; last non-null value wins.
                        deltaEvent.delta?.asCitationOrNull()?.let { citationsDelta ->
                            val blockIndex = deltaEvent.contentBlockIndex ?: 0
                            val acc = perBlockCitationAcc.getOrPut(blockIndex) { BlockCitationAcc() }
                            citationsDelta.title?.let { acc.title = it }
                            citationsDelta.source?.let { acc.source = it }
                            citationsDelta.location?.let { acc.location = it }
                            citationsDelta.sourceContent?.forEach { fragment ->
                                fragment.text?.let { acc.textBuilder.append(it) }
                            }
                        }
                    }

                    // NEW: ContentBlockStop — finalize per-block tool-use captures
                    // and capture per-block stop reason (the message-level stop
                    // reason is captured at MessageStop below).
                    event.asContentBlockStopOrNull()?.let { stopEvent ->
                        val blockIndex = stopEvent.contentBlockIndex
                        perBlockToolUseIds[blockIndex]?.let { toolId ->
                            // The name and input JSON fragments were captured above;
                            // assemble the closed ToolUseBlock and record it.
                            val toolName = perBlockToolUseNames[blockIndex] ?: ""
                            val inputJson = toolUseAccumulator[blockIndex]?.toString() ?: ""
                            collectedToolUse.add(
                                aws.sdk.kotlin.services.bedrockruntime.model.ToolUseBlock {
                                    this.toolUseId = toolId
                                    this.name = toolName
                                    // Bedrock's ToolUseBlock.input is a Document.
                                    // For raw string JSON input, wrap in a String Document.
                                    this.input = if(inputJson.isNotEmpty())
                                    {
                                        aws.smithy.kotlin.runtime.content.Document(inputJson)
                                    }
                                    else
                                    {
                                        null
                                    }
                                }
                            )
                            // Per-block stop reason (informational; MessageStop is the source of truth).
                            // Reserved for future use when Bedrock emits per-block reasons.
                            perBlockStopReasons[blockIndex] = "tool_use_block_closed"
                        }

                        // Finalize citations for this block. The accumulator holds
                        // (title, source, location, accumulatedText).
                        perBlockCitationAcc.remove(stopEvent.contentBlockIndex)?.let { acc ->
                            val citation = aws.sdk.kotlin.services.bedrockruntime.model.Citation {
                                this.title = acc.title ?: ""
                                this.source = acc.source ?: ""
                                this.location = acc.location
                                this.sourceContent = listOf(
                                    aws.sdk.kotlin.services.bedrockruntime.model.CitationSourceContent.Text(acc.textBuilder.toString())
                                )
                            }
                            collectedCitations.add(citation)
                        }
                    }
                    event.asMessageStopOrNull()?.let { stopEvent ->
                        stopEvent.stopReason?.value?.let {
                            stopReason = it
                            overflowDetected = isMaxTokenStopReason(it)
                        }
                    }

                    // Handle metadata events for token usage tracking AND wire-level latency.
                    // Task 8 adds latency capture from `metrics.latencyMs` (ConverseStreamMetrics
                    // was introduced in 1.5.x and exposes `getLatencyMs()` — a primitive `Long`,
                    // so we cannot use Kotlin nullability to detect absence; instead the SDK
                    // returns null for `getMetrics()` itself when no metrics block was sent).
                    event.asMetadataOrNull()?.let { metaEvent ->
                        metaEvent.usage?.let { usage ->
                            val cacheRead = usage.cacheReadInputTokens ?: 0
                            val cacheWrite = usage.cacheWriteInputTokens ?: 0
                            val standardizedInput = syncBedrockTokenUsage(usage.inputTokens, usage.outputTokens, cacheRead, cacheWrite)
                            usageMetadata["inputTokens"] = standardizedInput
                            usageMetadata["outputTokens"] = usage.outputTokens
                            usageMetadata["totalTokens"] = standardizedInput + usage.outputTokens
                            usage.cacheReadInputTokens?.let {
                                usageMetadata["cacheReadInputTokens"] = it.toLong()
                                if(it > 0) usageMetadata["cacheReadTokens"] = it
                            }
                            usage.cacheWriteInputTokens?.let {
                                usageMetadata["cacheWriteInputTokens"] = it.toLong()
                                if(it > 0) usageMetadata["cacheCreationTokens"] = it
                            }
                        }
                        // Task 8: capture per-call latency from ConverseStreamMetrics.
                        // Bedrock always populates this for streaming Converse (it's the
                        // server-side measurement) — surfacing it as `latencyMs` in
                        // usageMetadata flows the value through to the trace and into
                        // `BedrockCallMetadata.latencyMs` below.
                        metaEvent.metrics?.latencyMs?.let { latency ->
                            usageMetadata["latencyMs"] = latency
                        }
                    }
                }

                // Return the accumulated text
                textBuilder.toString()
            }

            // NEW: Populate BedrockCallMetadata with per-call wire-level details.
            // This must come AFTER `finalText` so we have everything from the stream.
            // The ToolUseBlock list, cache tokens, and stop reason survive the call;
            // a subsequent call will overwrite them (same race semantics as
            // lastConverseResponse).
            lastCallMetadata = BedrockCallMetadata(
                toolUse = collectedToolUse.toList(),
                citations = collectedCitations,
                cacheReadInputTokens = (usageMetadata["cacheReadInputTokens"] as? Long),
                cacheWriteInputTokens = (usageMetadata["cacheWriteInputTokens"] as? Long),
                // Task 8: surface server-side per-call latency from
                // ConverseStreamMetrics.latencyMs into BedrockCallMetadata.latencyMs.
                latencyMs = (usageMetadata["latencyMs"] as? Long),
                stopReason = stopReason.ifEmpty { null }
            )

            // Build comprehensive metadata for tracing
            val metadata = mutableMapOf<String, Any>(
                "responseLength" to finalText.length,
                "modelId" to modelId,
                "apiType" to apiLabel,
                "streaming" to true,
                "success" to true
            )

            // Add stop reason if available
            if(stopReason.isNotEmpty())
            {
                metadata["stopReason"] = stopReason
            }

            // Add reasoning content if captured
            if(reasoningBuilder.isNotEmpty())
            {
                metadata["reasoningContent"] = reasoningBuilder.toString()
                metadata["modelSupportsReasoning"] = true
                metadata["reasoningEnabled"] = useModelReasoning
            }

            // Add token usage metrics if available
            if(usageMetadata.isNotEmpty())
            {
                metadata.putAll(usageMetadata)
            }

            // Handle max token overflow scenarios
            if(overflowDetected)
            {
                metadata["maxTokenOverflow"] = true
                return when {
                    allowMaxTokenOverflow && finalText.isNotEmpty() -> {
                        metadata["overflowAllowed"] = true
                        trace(TraceEventType.API_CALL_SUCCESS, TracePhase.EXECUTION, metadata = metadata)
                        val result = MultimodalContent(text = finalText, modelReasoning = reasoningBuilder.toString())
                        splitInterleavedReasoning(result)
                    }
                    !allowMaxTokenOverflow -> {
                        metadata["overflowAllowed"] = false
                        trace(TraceEventType.API_CALL_FAILURE, TracePhase.EXECUTION, metadata = metadata)
                        null
                    }
                    else -> {
                        metadata["overflowAllowed"] = true
                        metadata["noContent"] = true
                        trace(TraceEventType.API_CALL_FAILURE, TracePhase.EXECUTION, metadata = metadata)
                        null
                    }
                }
            }

            // Trace successful completion
            val result = MultimodalContent(text = finalText, modelReasoning = reasoningBuilder.toString())
            
            // Split interleaved reasoning before tracing/returning to ensure captured from tags
            val processedResult = splitInterleavedReasoning(result)
            
            trace(TraceEventType.API_CALL_SUCCESS, TracePhase.EXECUTION, processedResult, metadata = metadata)

            // Notify streaming subscribers that the LLM has finished generating.
            // Success-path only — error branches above return early.
            emitStreamEnd()

            return processedResult

        }
        catch(e: Exception)
        {
            // Trace streaming failure
            trace(TraceEventType.API_CALL_FAILURE, TracePhase.EXECUTION,
                  error = e,
                  metadata = mapOf("apiType" to apiLabel, "modelId" to modelId, "streaming" to true))
            null
        }
    }

    /**
     * Test seam for [executeConverseStream]. Identical behavior to the protected version
     * but takes the [client] as a parameter so same-package tests can inject a fake.
     *
     * The seam accepts a [ConverseStreamRequest] rather than a [ConverseRequest] to mirror
     * the surface that production code paths build. Internally it reverses the
     * `ConverseRequest.toStreamRequest()` mapping via the private
     * [toConverseRequestForTest] extension before delegating to the protected
     * [executeConverseStream].
     *
     * @param client The BedrockRuntimeClient to use (production passes `bedrockClient`;
     *               tests pass a fake).
     * @param modelId The model ID to attribute this call to (used in trace metadata).
     * @param request The full streaming request, including `modelId`, `messages`,
     *                and optional `toolConfig` / `guardrailConfig` / `performanceConfig` /
     *                `promptVariables` / `requestMetadata`.
     * @param apiLabel Trace label (e.g. "ConverseStream").
     * @return The aggregated [MultimodalContent] from the call, or null on failure /
     *         overflow without `allowMaxTokenOverflow`. Per-call wire details land in
     *         [getLastCallMetadata].
     */
    internal suspend fun executeConverseStreamForTest(
        client: BedrockRuntimeClient,
        modelId: String,
        request: ConverseStreamRequest,
        apiLabel: String
    ): MultimodalContent? = executeConverseStream(
        client,
        modelId,
        request.toConverseRequestForTest(),
        apiLabel
    )

    /**
     * Test seam for [toStreamRequest]. Reverses the `ConverseRequest.toStreamRequest()`
     * mapping so [executeConverseStreamForTest] can pass a fully-configured
     * [ConverseStreamRequest] through to the protected [executeConverseStream].
     *
     * Copy direction matches `toStreamRequest()` field-by-field. GuardrailConfig is
     * rebuilt from the stream variant.
     */
    private fun ConverseStreamRequest.toConverseRequestForTest(): ConverseRequest
    {
        return ConverseRequest {
            this.modelId = this@toConverseRequestForTest.modelId
            this.messages = this@toConverseRequestForTest.messages
            this.inferenceConfig = this@toConverseRequestForTest.inferenceConfig
            this.system = this@toConverseRequestForTest.system
            this.additionalModelRequestFields = this@toConverseRequestForTest.additionalModelRequestFields
            this.additionalModelResponseFieldPaths = this@toConverseRequestForTest.additionalModelResponseFieldPaths
            this.performanceConfig = this@toConverseRequestForTest.performanceConfig
            this.promptVariables = this@toConverseRequestForTest.promptVariables
            this.requestMetadata = this@toConverseRequestForTest.requestMetadata
            this.toolConfig = this@toConverseRequestForTest.toolConfig
            this@toConverseRequestForTest.guardrailConfig?.let { gc ->
                this.guardrailConfig = aws.sdk.kotlin.services.bedrockruntime.model.GuardrailConfiguration {
                    guardrailIdentifier = gc.guardrailIdentifier
                    guardrailVersion = gc.guardrailVersion
                    trace = gc.trace
                }
            }
        }
    }

    private suspend fun executeInvokeStream(
        client: BedrockRuntimeClient,
        modelId: String,
        requestJson: String
    ): MultimodalContent? {
        trace(TraceEventType.API_CALL_START, TracePhase.EXECUTION,
              metadata = mapOf(
                  "apiType" to "InvokeModelWithResponseStream",
                  "modelId" to modelId,
                  "streaming" to true,
                  "requestSize" to requestJson.length
              ))

        // Initialize builders for collecting streaming content
        val textBuilder = StringBuilder()
        val reasoningBuilder = StringBuilder()

        // Create the streaming invoke request
        val request = InvokeModelWithResponseStreamRequest {
            val targetModelId = modelId.ifEmpty { model }
            this.modelId = targetModelId
            body = requestJson.toByteArray()
            contentType = "application/json"
            accept = "application/json"

            // Add guardrail configuration if set
            if (this@BedrockPipe.guardrailIdentifier.isNotEmpty()) {
                this.guardrailIdentifier = this@BedrockPipe.guardrailIdentifier
                this.guardrailVersion = this@BedrockPipe.guardrailVersion
                this.trace = aws.sdk.kotlin.services.bedrockruntime.model.Trace.fromValue(guardrailTrace)
            }

            // Per-call request metadata for CloudTrail invocation-log filtering.
            // Serializes the pipe's Map<String,String> to the JSON-encoded header
            // string that InvokeModelRequest / InvokeModelWithResponseStreamRequest
            // put in the X-Amzn-Bedrock-Request-Metadata HTTP header.
            applyRequestMetadata()
        }

        return try {
            // Execute the streaming Invoke API call
            val finalText = client.invokeModelWithResponseStream(request) { response ->
                // Process the streaming response body
                response.body?.collect { event ->
                    // Handle chunk events containing JSON data
                    event.asChunkOrNull()?.let { chunk ->
                        val bytes = chunk.bytes
                        if(bytes != null && bytes.isNotEmpty())
                        {
                            // Decode chunk bytes to string and extract deltas
                            val chunkString = bytes.decodeToString()
                            val (textDelta, reasoningDelta) = extractInvokeStreamDeltas(chunkString, modelId)
                            
                            // Accumulate text deltas and emit to callback
                            if(textDelta.isNotEmpty())
                            {
                                /**
                                 * A reasoning segment may still be open from
                                 * earlier deltas; close it before text bytes
                                 * so subscribers see the closed segment first.
                                 */
                                if(reasoningSegmentOpen)
                                {
                                    emitReasoningStreamingEnd()
                                }

                                textBuilder.append(textDelta)
                                emitStreamingChunk(textDelta)
                            }

                            /**
                             * Accumulate reasoning deltas for tracing. Base
                             * hooks gate on [streamModelReasoning] and wrap
                             * the segment in ReasoningStream markers; raw
                             * capture into reasoningBuilder stays unconditional.
                             */
                            if(reasoningDelta.isNotEmpty())
                            {
                                reasoningBuilder.append(reasoningDelta)
                                emitReasoningStreamingChunk(reasoningDelta)
                            }
                        }
                    }
                }
                // Return the accumulated text
                textBuilder.toString()
            }

            // Build metadata for tracing
            val metadata = mutableMapOf<String, Any>(
                "responseLength" to finalText.length,
                "modelId" to modelId,
                "apiType" to "InvokeModelWithResponseStream",
                "streaming" to true,
                "success" to true
            )

            // Add reasoning content if captured
            if(reasoningBuilder.isNotEmpty())
            {
                metadata["reasoningContent"] = reasoningBuilder.toString()
                metadata["modelSupportsReasoning"] = true
                metadata["reasoningEnabled"] = useModelReasoning
            }

            // Trace successful streaming completion
            trace(TraceEventType.API_CALL_SUCCESS, TracePhase.EXECUTION, metadata = metadata)
            val result = MultimodalContent(text = finalText, modelReasoning = reasoningBuilder.toString())
            // Notify streaming subscribers that the LLM has finished generating.
            emitStreamEnd()
            return splitInterleavedReasoning(result)

        }
        catch(e: Exception)
        {
            // Trace streaming failure
            trace(TraceEventType.API_CALL_FAILURE, TracePhase.EXECUTION,
                  error = e,
                  metadata = mapOf(
                      "apiType" to "InvokeModelWithResponseStream",
                      "modelId" to modelId,
                      "streaming" to true
                  ))

            // Return the empty MultimodalContent rather than null: the parent
            // dispatcher (executeInvokeApi) interprets null as "fall back to
            // non-streaming InvokeModel", which in turn skips ALL callback
            // fan-out. With bedrockClient=valid but the stream request failing,
            // the intent is that streaming errors should still surface the empty
            // response rather than triggering a wasted non-streaming call.
            MultimodalContent("")
        }
    }

    /**
     * Emits a streaming chunk to the registered callback.
     * 
     * Safely invokes the streaming callback with the provided text chunk.
     * Handles exceptions within the callback to prevent stream interruption.
     * Returns immediately if no callback is registered.
     * 
     * @param chunk Text chunk to emit to the callback
     */
    override suspend fun emitStreamingChunk(chunk: String)
    {
        // Invoke legacy single callback for backward compatibility
        val callback = streamingCallback
        if(callback != null)
        {
            try
            {
                callback(chunk)
            }
            catch(e: Exception)
            {
                trace(TraceEventType.API_CALL_FAILURE, TracePhase.EXECUTION,
                      error = e,
                      metadata = mapOf("streamingCallback" to true, "legacy" to true))
            }
        }

        // Invoke all callbacks in the manager
        streamingCallbackManager?.emitToAll(chunk)
    }

    /**
     * Extracts text and reasoning deltas from streaming JSON chunks.
     * 
     * Parses individual JSON chunks from InvokeModelWithResponseStream to extract
     * incremental text and reasoning content. Handles various JSON formats from
     * different models and gracefully handles malformed chunks.
     * 
     * @param chunkJson Raw JSON chunk from streaming response
     * @param modelId Model identifier (currently unused but available for model-specific parsing)
     * @return Pair of (text delta, reasoning delta) - both can be empty strings
     */
    private fun extractInvokeStreamDeltas(chunkJson: String, modelId: String): Pair<String, String> {
        // Clean up the chunk and handle empty input
        val trimmed = chunkJson.trim()
        if(trimmed.isEmpty())
        {
            return "" to ""
        }

        return try {
            // Parse the JSON chunk
            val element = Json.parseToJsonElement(trimmed)
            if(element !is JsonObject)
            {
                // Handle non-JSON text chunks
                if(!trimmed.startsWith("{")) trimmed to "" else "" to ""
            }
            else
            {
                val obj = element

                // Extract text content from various possible field locations
                var text = obj["text"]?.jsonPrimitive?.contentOrNull ?: ""
                if(text.isEmpty())
                {
                    text = obj["completion"]?.jsonPrimitive?.contentOrNull ?: ""
                }
                if(text.isEmpty())
                {
                    text = obj["outputText"]?.jsonPrimitive?.contentOrNull ?: ""
                }
                
                // Check choices array for delta (OpenAI style)
                val choicesDelta = obj["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("delta")?.jsonObject
                
                // Check delta object for text content
                val deltaObj = choicesDelta ?: obj["delta"]?.jsonObject
                deltaObj?.let { d ->
                    if(text.isEmpty())
                    {
                        text = d["content"]?.jsonPrimitive?.contentOrNull ?: ""
                    }
                    if(text.isEmpty())
                    {
                        text = d["text"]?.jsonPrimitive?.contentOrNull ?: ""
                    }
                    if(text.isEmpty())
                    {
                        text = d["completion"]?.jsonPrimitive?.contentOrNull ?: ""
                    }
                }
                
                // Check content array for text blocks
                if(text.isEmpty())
                {
                    obj["content"]?.jsonArray?.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull?.let {
                        text = it
                    }
                }

                // Nova streaming envelope: {contentBlockDelta:{delta:{text:"..."}, contentBlockIndex:N}}
                if(text.isEmpty())
                {
                    obj["contentBlockDelta"]?.jsonObject?.get("delta")?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull?.let {
                        text = it
                    }
                }

                // Fallback to raw text if not JSON structured
                if(text.isEmpty() && !trimmed.startsWith("{"))
                {
                    text = trimmed
                }

                // Extract reasoning content from various possible locations
                var reasoning = ""
                deltaObj?.let { d ->
                    reasoning = d["reasoning_content"]?.jsonPrimitive?.contentOrNull ?: ""
                    
                    if(reasoning.isEmpty())
                    {
                        reasoning = d["reasoning"]?.jsonPrimitive?.contentOrNull ?: ""
                    }
                    
                    if(reasoning.isEmpty())
                    {
                        reasoning = d["thinking"]?.jsonPrimitive?.contentOrNull ?: ""
                    }

                    if(reasoning.isEmpty())
                    {
                        reasoning = d["reasoning_delta"]?.jsonPrimitive?.contentOrNull ?: ""
                    }
                    
                    if(reasoning.isEmpty())
                    {
                        reasoning = d["reasoningText"]?.jsonPrimitive?.contentOrNull ?: ""
                    }
                    
                    if(reasoning.isEmpty())
                    {
                        d["reasoningContent"]?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull?.let {
                            reasoning = it
                        }
                    }
                }
                
                if(reasoning.isEmpty())
                {
                    reasoning = obj["reasoning"]?.jsonPrimitive?.contentOrNull ?: ""
                }

                if(reasoning.isEmpty())
                {
                    reasoning = obj["thinking"]?.jsonPrimitive?.contentOrNull ?: ""
                }

                // Check for guardrail traces that might contain reasoning
                obj["amazon-bedrock-trace"]?.jsonObject?.get("guardrail")?.let {
                    if(reasoning.isEmpty())
                    {
                        reasoning = it.toString()
                    }
                }

                text to reasoning
            }
        }
        catch(_: Exception)
        {
            // Handle JSON parsing errors gracefully
            if(!trimmed.startsWith("{")) trimmed to "" else "" to ""
        }
    }

    /**
     * Determines if the stop reason indicates the model stopped due to max token limit.
     * 
     * This function checks various stop reason strings that different AWS Bedrock models
     * use to indicate they stopped generating due to reaching the maximum token limit.
     * Different model families use different terminology for this condition.
     * 
     * @param stopReason The stop reason extracted from the model response
     * @return True if the stop reason indicates max token overflow
     * 
     * @since This should be called after extracting stop reasons from model responses
     * @see extractStopReasonFromInvokeResponse
     */
    private fun isMaxTokenStopReason(stopReason: String): Boolean
    {
        // Convert to lowercase for case-insensitive matching across different model responses
        return when(stopReason.lowercase())
        {
            "length" -> true           // GPT-OSS, DeepSeek models use this
            "max_tokens" -> true       // Claude models use this specific term
            "max_length" -> true       // Some other models may use this variant
            "token_limit" -> true      // Potential alternative used by some providers
            else -> false              // Unknown stop reason, assume not token overflow
        }
    }
    
    /**
     * Extracts stop reason from Invoke API response.
     * 
     * Parses model-specific JSON response formats to extract the reason why
     * the model stopped generating tokens. Different models use different
     * field names and locations for stop reasons:
     * 
     * - GPT-OSS: choices[0].finish_reason
     * - Claude: stop_reason (top-level)
     * - DeepSeek: choices[0].finish_reason
     * 
     * Used for detecting max token overflow and other completion conditions.
     * 
     * @param responseBody Raw JSON response from Bedrock API
     * @param modelId Model identifier to determine response format
     * @return Stop reason string or empty string if not found/parseable
     * @see isMaxTokenStopReason for overflow detection
     */
    private fun extractStopReasonFromInvokeResponse(responseBody: String, modelId: String): String
    {
        return try {
            val json = Json.parseToJsonElement(responseBody).jsonObject
            when {
                modelId.contains("openai.gpt-oss") -> {
                    json["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("finish_reason")?.jsonPrimitive?.content ?: ""
                }
                modelId.contains("anthropic.claude") -> {
                    json["stop_reason"]?.jsonPrimitive?.content ?: ""
                }
                modelId.contains("deepseek") -> {
                    json["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("finish_reason")?.jsonPrimitive?.content ?: ""
                }
                else -> ""
            }
        }
        catch(e: Exception)
        {
            ""
        }
    }
    
    /**
     * Extracts token usage from Invoke API response.
     * 
     * Parses model-specific JSON response formats to extract token consumption
     * metrics for cost tracking and optimization. Different models report
     * usage in different formats:
     * 
     * - GPT-OSS: usage.prompt_tokens, usage.completion_tokens, usage.total_tokens
     * - Claude: usage.input_tokens, usage.output_tokens
     * - DeepSeek: usage.prompt_tokens, usage.completion_tokens, usage.total_tokens
     * 
     * Returns standardized field names (inputTokens, outputTokens, totalTokens)
     * for consistent usage tracking across all models.
     * 
     * @param responseBody Raw JSON response from Bedrock API
     * @param modelId Model identifier to determine response format
     * @return Map of token usage metrics or null if not available/parseable
     */
    private fun extractTokenUsageFromInvokeResponse(responseBody: String, modelId: String): Map<String, Any>?
    {
        return try {
            val json = Json.parseToJsonElement(responseBody).jsonObject
            val usage = mutableMapOf<String, Any>()
            
            when {
                modelId.contains("openai.gpt-oss") -> {
                    json["usage"]?.jsonObject?.let { usageObj ->
                        usageObj["prompt_tokens"]?.jsonPrimitive?.int?.let { usage["inputTokens"] = it }
                        usageObj["completion_tokens"]?.jsonPrimitive?.int?.let { usage["outputTokens"] = it }
                        usageObj["total_tokens"]?.jsonPrimitive?.int?.let { usage["totalTokens"] = it }
                    }
                }
                modelId.contains("anthropic.claude") -> {
                    json["usage"]?.jsonObject?.let { usageObj ->
                        usageObj["input_tokens"]?.jsonPrimitive?.int?.let { usage["inputTokens"] = it }
                        usageObj["output_tokens"]?.jsonPrimitive?.int?.let { usage["outputTokens"] = it }
                    }
                }
                modelId.contains("deepseek") -> {
                    json["usage"]?.jsonObject?.let { usageObj ->
                        usageObj["prompt_tokens"]?.jsonPrimitive?.int?.let { usage["inputTokens"] = it }
                        usageObj["completion_tokens"]?.jsonPrimitive?.int?.let { usage["outputTokens"] = it }
                        usageObj["total_tokens"]?.jsonPrimitive?.int?.let { usage["totalTokens"] = it }
                    }
                }
            }
            
            if(usage.isNotEmpty()) usage else null
        }
        catch(e: Exception)
        {
            null
        }
    }
    
    /**
     * Extracts reasoning content from model responses for tracing and debugging.
     * 
     * This method searches for reasoning/thinking content in model responses regardless
     * of the useModelReasoning flag setting. Models like DeepSeek R1 and GPT-OSS can
     * produce reasoning content even when not explicitly requested, and we want to
     * capture this for complete tracing information.
     * 
     * Qwen models use different field names depending on the model variant:
     * - Qwen3 Next 80B A3B: Uses `reasoning_content` field
     * - Qwen3 VL 235B A22B: Uses `thinking` field
     * - Legacy Qwen models: May use `reasoning` field
     * 
     * Priority order: reasoning_content > reasoning > thinking > fallbacks
     * 
     * @param responseBody Raw JSON response from Bedrock API
     * @param modelId Model identifier to determine response format
     * @return Extracted reasoning content or empty string if not available
     */
    protected fun extractReasoningContent(responseBody: String, modelId: String): String {
        return try {
            val json = Json.parseToJsonElement(responseBody).jsonObject
            when {
                modelId.contains("qwen") -> {
                    // Qwen3 supports thinking mode with reasoning content
                    json["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.let { choice ->
                        choice.get("message")?.jsonObject?.get("reasoning_content")?.jsonPrimitive?.content
                            ?: choice.get("message")?.jsonObject?.get("reasoning")?.jsonPrimitive?.content
                            ?: choice.get("message")?.jsonObject?.get("thinking")?.jsonPrimitive?.content
                            ?: choice.get("reasoning_content")?.jsonPrimitive?.content
                            ?: choice.get("reasoning")?.jsonPrimitive?.content
                            ?: choice.get("thinking")?.jsonPrimitive?.content
                    } ?: json["reasoning_content"]?.jsonPrimitive?.content 
                       ?: json["reasoning"]?.jsonPrimitive?.content 
                       ?: json["thinking"]?.jsonPrimitive?.content 
                       ?: ""
                }
                
                modelId.contains("openai.gpt-oss") -> {
                    // GPT-OSS can return reasoning in multiple locations within the response
                    // Check the most common locations: message.reasoning, choice.reasoning, or top-level
                    json["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.let { choice ->
                        choice.get("message")?.jsonObject?.get("reasoning")?.jsonPrimitive?.content
                            ?: choice.get("reasoning")?.jsonPrimitive?.content
                            ?: choice.get("thinking")?.jsonPrimitive?.content
                    } ?: json["reasoning"]?.jsonPrimitive?.content ?: ""
                }
                modelId.contains("anthropic.claude") -> {
                    // Claude models can include thinking blocks in their content array
                    // These are separate from the main response text
                    json["content"]?.jsonArray?.mapNotNull { contentItem ->
                        val contentObj = contentItem.jsonObject
                        when {
                            contentObj.containsKey("type") && 
                            contentObj["type"]?.jsonPrimitive?.content == "thinking" -> 
                                contentObj["thinking"]?.jsonPrimitive?.content
                            else -> null
                        }
                    }?.joinToString("\n") ?: ""
                }
                modelId.contains("deepseek") -> {
                    when {
                        isDeepSeekR1(modelId) -> {
                            // R1 models: Use existing logic (preserve current behavior)
                            if(useConverseApi)
                            {
                                val message = json["output"]?.jsonObject?.get("message")?.jsonObject
                                val content = message?.get("content")?.jsonArray
                                content?.mapNotNull { contentItem ->
                                    val contentObj = contentItem.jsonObject
                                    when {
                                        contentObj.containsKey("reasoningContent") -> 
                                            contentObj["reasoningContent"]?.jsonObject?.get("reasoningText")?.jsonPrimitive?.content
                                        else -> null
                                    }
                                }?.joinToString("\n") ?: ""
                            }
                            else
                            {
                                json["reasoning"]?.jsonPrimitive?.content ?: ""
                            }
                        }
                        
                        isDeepSeekV31(modelId) -> {
                            // V3.1 models: Enhanced reasoning extraction
                            if(useConverseApi)
                            {
                                val message = json["output"]?.jsonObject?.get("message")?.jsonObject
                                val content = message?.get("content")?.jsonArray
                                content?.mapNotNull { contentItem ->
                                    val contentObj = contentItem.jsonObject
                                    when {
                                        contentObj.containsKey("reasoningContent") -> 
                                            contentObj["reasoningContent"]?.jsonObject?.get("reasoningText")?.jsonPrimitive?.content
                                        contentObj.containsKey("thinking") -> 
                                            contentObj["thinking"]?.jsonPrimitive?.content
                                        else -> null
                                    }
                                }?.joinToString("\n") ?: ""
                            }
                            else
                            {
                                // Invoke API: Check multiple possible locations
                                json["reasoning"]?.jsonPrimitive?.content 
                                    ?: json["thinking"]?.jsonPrimitive?.content
                                    ?: json["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("reasoning")?.jsonPrimitive?.content
                                    ?: ""
                            }
                        }
                        
                        else -> {
                            // Fallback for unknown DeepSeek models
                            json["reasoning"]?.jsonPrimitive?.content ?: ""
                        }
                    }
                }
                isKimiModel(modelId) -> {
                    val message = json["output"]?.jsonObject?.get("message")?.jsonObject
                    val content = message?.get("content")?.jsonArray
                    val reasoningBlocks = content?.mapNotNull { contentItem ->
                        val contentObj = contentItem.jsonObject
                        when {
                            contentObj.containsKey("reasoningContent") -> contentObj["reasoningContent"]?.jsonObject?.get("reasoningText")?.jsonPrimitive?.content
                            contentObj.containsKey("thinking") -> contentObj["thinking"]?.jsonPrimitive?.content
                            contentObj.containsKey("reasoning") -> contentObj["reasoning"]?.jsonPrimitive?.content
                            else -> null
                        }
                    }?.joinToString("\n")
                    reasoningBlocks?.takeIf { it.isNotBlank() } ?: json["reasoning"]?.jsonPrimitive?.content ?: json["thinking"]?.jsonPrimitive?.content ?: ""
                }
                modelId.contains("minimax") -> {
                    val choice = json["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                    val message = choice?.get("message")?.jsonObject
                    val reasoningDetails = message?.get("reasoning_details")?.jsonArray
                    val reasoningParts = mutableListOf<String>()

                    reasoningDetails?.forEach { detail ->
                        val detailText = detail.jsonObject["text"]?.jsonPrimitive?.content
                        if(!detailText.isNullOrEmpty())
                        {
                            reasoningParts.add(detailText)
                        }
                    }

                    if(reasoningParts.isEmpty())
                    {
                        val contentText = message?.get("content")?.jsonPrimitive?.content
                        if(!contentText.isNullOrEmpty())
                        {
                            reasoningParts.addAll(extractThinkSegmentsFromContent(contentText))
                        }
                    }

                    reasoningParts.joinToString("\n")
                }
                
                isGlmModel(modelId) -> {
                    // GLM 4.7 Flash on Bedrock might use Nova-style or OpenAI-style
                    val message = json["output"]?.jsonObject?.get("message")?.jsonObject
                    val content = message?.get("content")?.jsonArray
                    val novaStyleReasoning = content?.mapNotNull { contentItem ->
                        val contentObj = contentItem.jsonObject
                        when {
                            contentObj.containsKey("reasoningContent") -> 
                                contentObj["reasoningContent"]?.jsonObject?.get("reasoningText")?.jsonPrimitive?.content
                            else -> null
                        }
                    }?.joinToString("\n")
                    
                    if(!novaStyleReasoning.isNullOrEmpty())
                    {
                        novaStyleReasoning
                    }
                    else
                    {
                        val choice = json["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                        val choiceMessage = choice?.get("message")?.jsonObject
                        
                        choiceMessage?.get("reasoning_content")?.jsonPrimitive?.content
                            ?: choiceMessage?.get("thinking")?.jsonPrimitive?.content
                            ?: choiceMessage?.get("reasoning")?.jsonPrimitive?.content
                            ?: json["reasoning_content"]?.jsonPrimitive?.content
                            ?: json["thinking"]?.jsonPrimitive?.content
                            ?: ""
                    }
                }

                else -> "" // Unknown model, no reasoning extraction
            }
        }
        catch(e: Exception)
        {
            "" // Fail silently if JSON parsing fails
        }
    }

    private fun extractThinkSegmentsFromContent(content: String): List<String> {
        val segments = mutableListOf<String>()
        val regex = "<think>(?s:.*?)</think>".toRegex(RegexOption.IGNORE_CASE)
        segments.addAll(regex.findAll(content).mapNotNull { it.groupValues.getOrNull(1)?.trim() })
        
        if(segments.isEmpty() && content.contains("</think>", ignoreCase = true))
        {
             val endTagIndex = content.indexOf("</think>", ignoreCase = true)
             segments.add(content.substring(0, endTagIndex).trim())
        }
        
        return segments.filter { it.isNotEmpty() }
    }

    /**
     * Splits interleaved reasoning from text if present and dedicated reasoning field is empty.
     * 
     * @param content The MultimodalContent to process
     * @return Processed MultimodalContent with reasoning separated if found in tags
     */
    private fun splitInterleavedReasoning(content: MultimodalContent): MultimodalContent {
        if(content.modelReasoning.isNotEmpty()) return content
        
        val text = content.text
        if(text.contains("</think>", ignoreCase = true))
        {
            val thinking = extractThinkSegmentsFromContent(text).joinToString("\n")
            // Clean up both full tags and the implicit start case
            var cleanedText = text.replace("(?si)<think>.*?</think>".toRegex(), "")
            cleanedText = cleanedText.replace("(?si)^.*?</think>".toRegex(), "").trim()
            
            return content.copy(text = cleanedText, modelReasoning = thinking)
        }
        return content
    }
    
    /**
     * Extracts the main generated text from model-specific JSON response formats.
     * 
     * Each model family returns responses in different JSON structures with different
     * field names and nesting levels. This method handles the parsing complexity and
     * extracts only the main response text (not reasoning content).
     * 
     * @param responseBody Raw JSON response from Bedrock API
     * @param modelId Model identifier to determine response format
     * @return Extracted text content or empty string on error
     */
    protected fun extractTextFromResponse(responseBody: String, modelId: String): String
    {
        return try {
            val json = Json.parseToJsonElement(responseBody).jsonObject
            when {
                modelId.contains("qwen") -> {
                    // Qwen3 uses choices array with message content structure
                    json["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.content ?: ""
                }
                
                modelId.contains("openai.gpt-oss") -> {
                    // GPT-OSS uses OpenAI-compatible format: choices[0].message.content
                    json["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.content ?: ""
                }
                modelId.contains("amazon.nova") -> {
                    // Nova uses nested structure: output.message.content[0].text
                    json["output"]?.jsonObject?.get("message")?.jsonObject?.get("content")?.jsonArray?.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.content ?: ""
                }
                isKimiModel(modelId) -> {
                    json["output"]?.jsonObject?.get("message")?.jsonObject?.get("content")?.jsonArray?.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.content ?: ""
                }
                modelId.contains("minimax") -> {
                    val choice = json["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                    val contentElement = choice?.get("message")?.jsonObject?.get("content")
                    when(contentElement)
                    {
                        is JsonPrimitive -> contentElement.content
                        is JsonArray -> contentElement.mapNotNull { element: JsonElement -> element.jsonPrimitive?.content }.joinToString("\n")
                        else -> ""
                    }
                }
                modelId.contains("anthropic.claude") -> {
                    // Claude uses content array: content[0].text
                    json["content"]?.jsonArray?.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.content ?: ""
                }
                modelId.contains("amazon.titan") -> {
                    // Titan uses results array: results[0].outputText
                    json["results"]?.jsonArray?.firstOrNull()?.jsonObject?.get("outputText")?.jsonPrimitive?.content ?: ""
                }
                modelId.contains("ai21.j2") -> {
                    // AI21 Jurassic uses nested structure: completions[0].data.text
                    json["completions"]?.jsonArray?.firstOrNull()?.jsonObject?.get("data")?.jsonObject?.get("text")?.jsonPrimitive?.content ?: ""
                }
                modelId.contains("cohere.command") -> {
                    // Cohere uses generations array: generations[0].text
                    json["generations"]?.jsonArray?.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.content ?: ""
                }
                modelId.contains("meta.llama") -> {
                    // Llama uses simple structure: generation
                    json["generation"]?.jsonPrimitive?.content ?: ""
                }
                modelId.contains("mistral") -> {
                    // Mistral uses outputs array: outputs[0].text
                    json["outputs"]?.jsonArray?.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.content ?: ""
                }
                modelId.contains("deepseek") -> {
                    if(useConverseApi)
                    {
                        // DeepSeek Converse API uses message.content array structure
                        val message = json["output"]?.jsonObject?.get("message")?.jsonObject
                        val content = message?.get("content")?.jsonArray
                        
                        // Extract only text content blocks, skip reasoning content
                        // (reasoning is extracted separately by extractReasoningContent)
                        content?.mapNotNull { contentItem ->
                            val contentObj = contentItem.jsonObject
                            when {
                                contentObj.containsKey("text") -> contentObj["text"]?.jsonPrimitive?.content
                                // Only include reasoning in main text if explicitly requested
                                contentObj.containsKey("reasoningContent") && useModelReasoning -> 
                                    contentObj["reasoningContent"]?.jsonObject?.get("reasoningText")?.jsonPrimitive?.content
                                else -> null
                            }
                        }?.joinToString("\n") ?: ""
                    }
                    else
                    {
                        // DeepSeek Invoke API uses choices array: choices[0].text
                        json["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.content ?: ""
                    }
                }
                
                isGlmModel(modelId) -> {
                    // GLM 4.7 Flash on Bedrock might use Nova-style or OpenAI-style
                    json["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.content
                        ?: json["output"]?.jsonObject?.get("message")?.jsonObject?.get("content")?.jsonArray?.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.content
                        ?: json["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.content
                        ?: json["generation"]?.jsonPrimitive?.content
                        ?: ""
                }

                else -> {
                    // Generic fallback for unknown models - try common field names
                    json["text"]?.jsonPrimitive?.content ?: json["output"]?.jsonPrimitive?.content ?: json["response"]?.jsonPrimitive?.content ?: ""
                }
            }
        }
        catch(e: Exception)
        {
            "" // Fail silently if JSON parsing fails
        }
    }
}
