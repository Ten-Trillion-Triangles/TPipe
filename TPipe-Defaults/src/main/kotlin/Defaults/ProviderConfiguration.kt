package Defaults

import com.TTT.Debug.TraceConfig
import com.TTT.Enums.ContextWindowSettings
import com.TTT.P2P.P2PDescriptor
import com.TTT.P2P.P2PHostedListingKind
import com.TTT.P2P.P2PHostedRegistryPolicySettings
import com.TTT.P2P.P2PHostedRegistryQuery
import com.TTT.P2P.P2PRequirements
import com.TTT.P2P.P2PTransport
import com.TTT.P2P.P2PTrustedRegistryAdmissionPolicy
import com.TTT.Pipe.TokenBudgetSettings
import com.TTT.Pipeline.DistributionGridBootstrapCatalogSource
import com.TTT.Pipeline.DistributionGridDurableStore
import com.TTT.Pipeline.DistributionGridMemoryPolicy
import com.TTT.Pipeline.DistributionGridPeerDiscoveryMode
import com.TTT.Pipeline.DistributionGridPublicListingOptions
import com.TTT.Pipeline.DistributionGridRegistryAdvertisement
import com.TTT.Pipeline.DistributionGridRegistryMetadata
import com.TTT.Pipeline.DistributionGridRoutingPolicy
import com.TTT.Pipeline.DistributionGridTrustVerifier
import env.CacheControl
import env.Plugin
import env.ProviderPreferences
import env.ResponseFormat
import env.bedrockEnv

/**
 * Base configuration interface for provider-specific parameters.
 * Each provider implements this to define their required configuration.
 */
sealed class ProviderConfiguration 
{
    /**
     * Validates the configuration parameters for this provider.
     *
     * @return true if configuration is valid, false otherwise
     */
    abstract fun validate(): Boolean
}

/**
 * Configuration surface for Manifold-specific manager-memory behavior in `TPipe-Defaults`.
 *
 * @param enableManagerBudgetControl If true, enable built-in manager shared-history control on created manifolds.
 * @param managerTokenBudget Optional explicit token budget for manager shared-history control.
 * @param managerContextWindowSize Optional compatibility context-window override when explicit manager token budgeting is not supplied.
 * @param managerTruncationMethod Optional truncation method for the manager shared-history path.
 */
data class ManifoldMemoryConfiguration(
    var enableManagerBudgetControl: Boolean = true,
    var managerTokenBudget: TokenBudgetSettings? = null,
    var managerContextWindowSize: Int? = null,
    var managerTruncationMethod: ContextWindowSettings? = null
)

/**
 * Configuration for AWS Bedrock provider with region, credentials, and model settings.
 *
 * @param region AWS region for Bedrock API calls (required)
 * @param model Bedrock model identifier to use (required)
 * @param pipeCount Number of pipes to create in the manager pipeline
 * @param inferenceProfile Optional inference profile for binding calls
 * @param useConverseApi Whether to use Converse API instead of Invoke API
 * @param accessKey AWS access key (optional if using profile or IAM)
 * @param secretKey AWS secret key (optional if using profile or IAM)
 * @param sessionToken AWS session token for temporary credentials (optional)
 * @param profileName AWS profile name to use (optional)
 * @param manifoldMemory Manifold manager-memory defaults applied by `TPipe-Defaults`
 */
data class BedrockConfiguration(
    var region: String,
    var model: String,
    var pipeCount: Int = 2,
    var inferenceProfile: String = "",
    var useConverseApi: Boolean = true,
    var accessKey: String? = null,
    var secretKey: String? = null,
    var sessionToken: String? = null,
    var profileName: String? = null,
    var manifoldMemory: ManifoldMemoryConfiguration = ManifoldMemoryConfiguration()
) : ProviderConfiguration() 
{
    override fun validate(): Boolean = region.isNotBlank() && model.isNotBlank() && pipeCount > 0

    fun make(region: String, model: String)
    {
        val inferenceProfile = bedrockEnv.getInferenceProfileId(model)
        this.inferenceProfile = inferenceProfile ?: ""
        this.region = region
        this.model = model
    }
}

/**
 * Configuration for Ollama provider with host, model, and connection settings.
 *
 * @param model Model name to use (required)
 * @param pipeCount Number of pipes to create in the manager pipeline
 * @param host Ollama server host
 * @param port Ollama server port
 * @param timeout Connection timeout in milliseconds
 * @param useHttps Whether to use HTTPS for connections
 * @param manifoldMemory Manifold manager-memory defaults applied by `TPipe-Defaults`
 */
data class OllamaConfiguration(
    val model: String,
    val pipeCount: Int = 2,
    val host: String = "localhost",
    val port: Int = 11434,
    val timeout: Long = 30000,
    val useHttps: Boolean = false,
    val manifoldMemory: ManifoldMemoryConfiguration = ManifoldMemoryConfiguration()
) : ProviderConfiguration() 
{
    override fun validate(): Boolean = host.isNotBlank() && model.isNotBlank() && port > 0 && pipeCount > 0
}

/**
 * Optional descriptor or requirements seed for one defaults-owned `DistributionGrid` role.
 *
 * @param descriptor Optional explicit descriptor override for the seeded role.
 * @param requirements Optional explicit requirements override for the seeded role.
 */
data class DistributionGridRoleSeed(
    var descriptor: P2PDescriptor? = null,
    var requirements: P2PRequirements? = null
)

/**
 * Optional non-provider defaults that may be mirrored into the `DistributionGrid` DSL along with provider-backed
 * router and worker roles.
 *
 * Unset values intentionally mean "leave the core DSL or runtime default alone."
 *
 * @param p2pDescriptor Optional outward grid-node descriptor seed.
 * @param p2pRequirements Optional outward grid-node requirements seed.
 * @param routerSeed Optional descriptor or requirements seed for the defaults-owned router role.
 * @param workerSeed Optional descriptor or requirements seed for the defaults-owned worker role.
 * @param routingPolicy Optional routing-policy seed.
 * @param memoryPolicy Optional memory-policy seed.
 * @param traceConfig Optional trace configuration seed.
 * @param discoveryMode Optional discovery-mode seed.
 * @param registryMetadata Optional registry-metadata seed.
 * @param trustVerifier Optional trust verifier seed.
 * @param bootstrapRegistries Optional bootstrap registry seeds.
 * @param durableStore Optional durable-store seed.
 * @param maxHops Optional `DistributionGrid.setMaxHops(...)` seed.
 * @param rpcTimeoutMillis Optional `DistributionGrid.setRpcTimeout(...)` seed.
 * @param maxSessionDurationSeconds Optional `DistributionGrid.setMaxSessionDuration(...)` seed.
 */
data class DistributionGridDefaultsConfiguration(
    var p2pDescriptor: P2PDescriptor? = null,
    var p2pRequirements: P2PRequirements? = null,
    var routerSeed: DistributionGridRoleSeed = DistributionGridRoleSeed(),
    var workerSeed: DistributionGridRoleSeed = DistributionGridRoleSeed(),
    var routingPolicy: DistributionGridRoutingPolicy? = null,
    var memoryPolicy: DistributionGridMemoryPolicy? = null,
    var traceConfig: TraceConfig? = null,
    var discoveryMode: DistributionGridPeerDiscoveryMode? = null,
    var registryMetadata: DistributionGridRegistryMetadata? = null,
    var trustVerifier: DistributionGridTrustVerifier? = null,
    var bootstrapRegistries: MutableList<DistributionGridRegistryAdvertisement> = mutableListOf(),
    var durableStore: DistributionGridDurableStore? = null,
    var maxHops: Int? = null,
    var rpcTimeoutMillis: Long? = null,
    var maxSessionDurationSeconds: Int? = null
)

/**
 * Grid-specific Bedrock defaults configuration.
 *
 * @param region AWS region for Bedrock API calls.
 * @param model Bedrock model identifier to use.
 * @param inferenceProfile Optional inference profile for binding calls.
 * @param useConverseApi Whether to use Converse API instead of Invoke API.
 * @param accessKey AWS access key.
 * @param secretKey AWS secret key.
 * @param sessionToken AWS session token for temporary credentials.
 * @param profileName AWS profile name to use.
 * @param gridDefaults Optional non-provider `DistributionGrid` defaults to mirror into the DSL.
 */
data class BedrockGridConfiguration(
    var region: String,
    var model: String,
    var inferenceProfile: String = "",
    var useConverseApi: Boolean = true,
    var accessKey: String? = null,
    var secretKey: String? = null,
    var sessionToken: String? = null,
    var profileName: String? = null,
    var gridDefaults: DistributionGridDefaultsConfiguration = DistributionGridDefaultsConfiguration(),
    var pipeCount: Int = 1
) : ProviderConfiguration()
{
    @Deprecated("Binary compatibility bridge", level = DeprecationLevel.HIDDEN)
    constructor(
        region: String,
        model: String,
        inferenceProfile: String = "",
        useConverseApi: Boolean = true,
        accessKey: String? = null,
        secretKey: String? = null,
        sessionToken: String? = null,
        profileName: String? = null,
        gridDefaults: DistributionGridDefaultsConfiguration = DistributionGridDefaultsConfiguration()
    ) : this(
        region = region,
        model = model,
        inferenceProfile = inferenceProfile,
        useConverseApi = useConverseApi,
        accessKey = accessKey,
        secretKey = secretKey,
        sessionToken = sessionToken,
        profileName = profileName,
        gridDefaults = gridDefaults,
        pipeCount = 1
    )

    /** Legacy binary-compatibility `copy` bridge preserving the pre-`pipeCount` signature. */
    @Deprecated("Binary compatibility bridge", level = DeprecationLevel.HIDDEN)
    fun copy(
        region: String = this.region,
        model: String = this.model,
        inferenceProfile: String = this.inferenceProfile,
        useConverseApi: Boolean = this.useConverseApi,
        accessKey: String? = this.accessKey,
        secretKey: String? = this.secretKey,
        sessionToken: String? = this.sessionToken,
        profileName: String? = this.profileName,
        gridDefaults: DistributionGridDefaultsConfiguration = this.gridDefaults
    ): BedrockGridConfiguration = copy(
        region = region,
        model = model,
        inferenceProfile = inferenceProfile,
        useConverseApi = useConverseApi,
        accessKey = accessKey,
        secretKey = secretKey,
        sessionToken = sessionToken,
        profileName = profileName,
        gridDefaults = gridDefaults,
        pipeCount = this.pipeCount
    )

    override fun validate(): Boolean = region.isNotBlank() && model.isNotBlank()

    internal fun toProviderConfiguration(): BedrockConfiguration
    {
        return BedrockConfiguration(
            region = region,
            model = model,
            pipeCount = 1,
            inferenceProfile = inferenceProfile,
            useConverseApi = useConverseApi,
            accessKey = accessKey,
            secretKey = secretKey,
            sessionToken = sessionToken,
            profileName = profileName
        )
    }
}

/**
 * Configuration for OpenRouter provider with API key, model, and endpoint settings.
 *
 * @param model OpenRouter model identifier to use (required)
 * @param apiKey OpenRouter API key for authentication (required)
 * @param pipeCount Number of pipes to create in the manager pipeline
 * @param baseUrl Base URL for OpenRouter API (defaults to official endpoint)
 * @param httpReferer HTTP Referer header for site traffic tracking
 * @param openRouterTitle OpenRouter Title header to identify the application
 * @param manifoldMemory Manifold manager-memory defaults applied by `TPipe-Defaults`
 */
data class OpenRouterConfiguration(
    var model: String,
    var apiKey: String,
    var pipeCount: Int = 2,
    var baseUrl: String = "https://openrouter.ai/api/v1",
    var httpReferer: String = "",
    var openRouterTitle: String = "",
    var manifoldMemory: ManifoldMemoryConfiguration = ManifoldMemoryConfiguration(),
    // Extended parameters
    var reasoningEffort: String? = null,
    var cacheControl: String? = null,
    var serviceTier: String? = null,
    var sessionId: String? = null,
    var logprobs: Boolean? = null,
    var topLogprobs: Int? = null,
    var minP: Double? = null,
    var topA: Double? = null,
    var topK: Int? = null,
    var repetitionPenalty: Double? = null,
    var parallelToolCalls: Boolean? = null,
    var structuredOutputs: Boolean? = null,
    var verbosity: String? = null,
    var user: String? = null,
    var providerPreferences: ProviderPreferences? = null,
    var plugins: List<Plugin>? = null,
    var responseFormat: ResponseFormat? = null
) : ProviderConfiguration()
{
    override fun validate(): Boolean = model.isNotBlank() && apiKey.isNotBlank() && pipeCount > 0
}

/**
 * Configuration for the GenericOpenAI provider when used through `TPipe-Defaults`.
 *
 * The GenericOpenAI pipe is provider-agnostic — it speaks the OpenAI wire format but the
 * `baseUrl` field lets it target OpenAI, MiniMax, Together, Anyscale, local Ollama, vLLM,
 * and llama.cpp endpoints. The default `baseUrl` resolves to the official OpenAI endpoint.
 *
 * @param model Model identifier the underlying pipe should report to the API.
 * @param apiKey API key. May be left blank if the GenericOpenAI env resolver supplies it.
 * @param pipeCount Number of pipes to create when this configuration drives a manager pipeline.
 * @param baseUrl Base URL of the OpenAI-compatible endpoint.
 * @param apiMode Wire-format selector. Values: "OpenAI", "OpenAIResponses", "Anthropic".
 *  The factory translates this string to the package-private `ApiMode` enum on
 *  [genericOpenAIPipe.GenericOpenAIPipe.setApiMode].
 * @param endpointProfile Endpoint paths used by each wire mode. Use
 *  [genericOpenAIPipe.api.GenericOpenAIEndpointProfile.localV1] for local servers
 *  exposing all routes beneath `/v1`.
 * @param httpReferer HTTP Referer header (some gateways require it for traffic tracking).
 * @param appTitle Application title header (OpenRouter-style identification).
 * @param sessionId Optional sticky session identifier.
 * @param verbosity Optional verbosity hint passed through to OpenAI-style endpoints.
 * @param reasoningEffort Optional reasoning-effort hint (low / medium / high) passed
 *  through to providers that support it.
 * @param parallelToolCalls When non-null, configure the underlying pipe to allow or
 *  disallow parallel function calls.
 * @param structuredOutputs When non-null, toggle structured JSON-schema output on the
 *  underlying pipe.
 * @param manifoldMemory Manifold-specific manager-memory defaults applied by `TPipe-Defaults`.
 */
data class GenericOpenAIConfiguration(
    var model: String,
    var apiKey: String = "",
    var pipeCount: Int = 1,
    var baseUrl: String = "https://api.openai.com/v1",
    var apiMode: String = "OpenAI",
    var endpointProfile: genericOpenAIPipe.api.GenericOpenAIEndpointProfile =
        genericOpenAIPipe.api.GenericOpenAIEndpointProfile.DEFAULT,
    var httpReferer: String = "",
    var appTitle: String = "",
    var sessionId: String? = null,
    var verbosity: String? = null,
    var reasoningEffort: String? = null,
    var parallelToolCalls: Boolean? = null,
    var structuredOutputs: Boolean? = null,
    var manifoldMemory: ManifoldMemoryConfiguration = ManifoldMemoryConfiguration()
) : ProviderConfiguration()
{
    override fun validate(): Boolean = model.isNotBlank() && pipeCount > 0
}

/**
 * Configuration for the subscription-backed Codex OAuth transport.
 *
 * @param model Codex model slug to use (required).
 * @param pipeCount Number of shared-manager pipes to create.
 * @param credentialStorePath Optional TPipe-owned OAuth file path. The default is
 *  `~/.tpipe/codex/auth.json` and can also be selected through `TPIPE_CODEX_AUTH_FILE`.
 * @param importCodexCliCredentialsIfMissing Whether to import file-backed Codex CLI OAuth
 *  credentials once when the TPipe store is empty.
 * @param cliAuthFile Optional Codex CLI auth file override for that one-way import.
 * @param manifoldMemory Manifold manager-memory defaults applied by `TPipe-Defaults`.
 */
data class CodexConfiguration(
    var model: String,
    var pipeCount: Int = 2,
    var credentialStorePath: String? = null,
    var importCodexCliCredentialsIfMissing: Boolean = true,
    var cliAuthFile: String? = null,
    var manifoldMemory: ManifoldMemoryConfiguration = ManifoldMemoryConfiguration()
) : ProviderConfiguration()
{
    override fun validate(): Boolean = model.isNotBlank() && pipeCount > 0
}

/**
 * Grid-specific Ollama defaults configuration.
 *
 * @param model Model name to use.
 * @param host Ollama host.
 * @param port Ollama port.
 * @param timeout Connection timeout in milliseconds.
 * @param useHttps Whether to use HTTPS for connections.
 * @param gridDefaults Optional non-provider `DistributionGrid` defaults to mirror into the DSL.
 */
data class OllamaGridConfiguration(
    val model: String,
    val host: String = "localhost",
    val port: Int = 11434,
    val timeout: Long = 30000,
    val useHttps: Boolean = false,
    val gridDefaults: DistributionGridDefaultsConfiguration = DistributionGridDefaultsConfiguration(),
    val pipeCount: Int = 1,
    val useBearerAuth: Boolean = false
) : ProviderConfiguration()
{
    @Deprecated("Binary compatibility bridge", level = DeprecationLevel.HIDDEN)
    constructor(
        model: String,
        host: String = "localhost",
        port: Int = 11434,
        timeout: Long = 30000,
        useHttps: Boolean = false,
        gridDefaults: DistributionGridDefaultsConfiguration = DistributionGridDefaultsConfiguration()
    ) : this(
        model = model,
        host = host,
        port = port,
        timeout = timeout,
        useHttps = useHttps,
        gridDefaults = gridDefaults,
        pipeCount = 1,
        useBearerAuth = false
    )

    /** Legacy binary-compatibility `copy` bridge preserving the pre-`pipeCount` signature. */
    @Deprecated("Binary compatibility bridge", level = DeprecationLevel.HIDDEN)
    fun copy(
        model: String = this.model,
        host: String = this.host,
        port: Int = this.port,
        timeout: Long = this.timeout,
        useHttps: Boolean = this.useHttps,
        gridDefaults: DistributionGridDefaultsConfiguration = this.gridDefaults
    ): OllamaGridConfiguration = copy(
        model = model,
        host = host,
        port = port,
        timeout = timeout,
        useHttps = useHttps,
        gridDefaults = gridDefaults,
        pipeCount = this.pipeCount,
        useBearerAuth = this.useBearerAuth
    )

    override fun validate(): Boolean = host.isNotBlank() && model.isNotBlank() && port > 0

    internal fun toProviderConfiguration(): OllamaConfiguration
    {
        return OllamaConfiguration(
            model = model,
            pipeCount = 1,
            host = host,
            port = port,
            timeout = timeout,
            useHttps = useHttps
        )
    }
}

/**
 * Store-selection mode for hosted-registry defaults.
 */
enum class HostedRegistryStoreMode
{
    MEMORY,
    FILE_JSON
}

/**
 * Thin defaults configuration for constructing a hosted-registry host.
 */
data class HostedRegistryConfiguration(
    var registryName: String = "",
    var transport: P2PTransport = P2PTransport(),
    var storeMode: HostedRegistryStoreMode = HostedRegistryStoreMode.MEMORY,
    var durableFilePath: String = "",
    var policySettings: P2PHostedRegistryPolicySettings = P2PHostedRegistryPolicySettings()
)
{
    fun validate(): Boolean
    {
        if(registryName.isBlank() || transport.transportAddress.isBlank())
        {
            return false
        }
        if(storeMode == HostedRegistryStoreMode.FILE_JSON && durableFilePath.isBlank())
        {
            return false
        }
        return true
    }
}

/**
 * Thin defaults configuration for plain `P2PRegistry` trusted hosted-registry imports.
 */
data class TrustedRegistrySourceConfiguration(
    var sourceId: String = "",
    var transport: P2PTransport = P2PTransport(),
    var authBody: String = "",
    var transportAuthBody: String = "",
    var autoPullOnRegister: Boolean = false,
    var includeInAutoRefresh: Boolean = true,
    var textQuery: String = "",
    var categories: MutableList<String> = mutableListOf(),
    var tags: MutableList<String> = mutableListOf(),
    var admissionPolicy: P2PTrustedRegistryAdmissionPolicy = P2PTrustedRegistryAdmissionPolicy(),
    var requireVerificationEvidence: Boolean? = null,
    var minimumRemainingLeaseMillis: Long? = null
)
{
    fun validate(): Boolean
    {
        return sourceId.isNotBlank() && transport.transportAddress.isNotBlank()
    }
}

/**
 * Thin defaults configuration for `DistributionGrid` hosted bootstrap-catalog setup.
 */
data class DistributionGridBootstrapCatalogConfiguration(
    var sourceId: String = "",
    var transport: P2PTransport = P2PTransport(),
    var authBody: String = "",
    var transportAuthBody: String = "",
    var autoPullOnInit: Boolean = false,
    var categories: MutableList<String> = mutableListOf(),
    var tags: MutableList<String> = mutableListOf(),
    var trustDomainIds: MutableList<String> = mutableListOf()
)
{
    fun validate(): Boolean
    {
        return sourceId.isNotBlank() && transport.transportAddress.isNotBlank()
    }
}

/**
 * Thin defaults configuration for public hosted-grid listing metadata.
 */
data class DistributionGridPublicListingDefaultsConfiguration(
    var title: String = "",
    var summary: String = "",
    var categories: MutableList<String> = mutableListOf(),
    var tags: MutableList<String> = mutableListOf(),
    var requestedLeaseSeconds: Int = 3600
)
{
    fun validate(): Boolean
    {
        return requestedLeaseSeconds > 0
    }
}
