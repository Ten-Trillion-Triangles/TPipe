package com.TTT.MCP.Server

import io.ktor.http.*
import io.ktor.http.auth.*
import io.ktor.server.application.*
import io.ktor.server.auth.parseAuthorizationHeader
import io.ktor.server.engine.*
import io.ktor.server.request.path
import io.ktor.server.response.respond
import io.ktor.server.cio.CIO
import io.modelcontextprotocol.kotlin.sdk.server.mcpStreamableHttp
import kotlinx.coroutines.runBlocking
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Configuration for hosting a TPipe MCP bridge over Streamable HTTP.
 *
 * @param port Port on which the bridge listens.
 * @param authKey Optional bearer-token authentication key.
 * @param bindAddress Address on which the bridge listens.
 * @param path MCP endpoint path.
 */
data class McpHttpHostConfig(
    val port: Int = 8080,
    val authKey: String? = null,
    val bindAddress: String = "127.0.0.1",
    val path: String = "/mcp/bridge"
)

private fun Application.installBridgeMcpBearerAuth(path: String, authKey: String)
{
    val expectedToken = authKey.toByteArray(StandardCharsets.UTF_8)
    val normalizedPath = path.trimEnd('/')

    intercept(ApplicationCallPipeline.Call) {
        val requestPath = call.request.path()
        val matchesProtectedPath = normalizedPath.isEmpty() ||
            requestPath == normalizedPath ||
            requestPath.startsWith("$normalizedPath/")
        if(matchesProtectedPath)
        {
            val authorization = call.request.parseAuthorizationHeader() as? HttpAuthHeader.Single
            val token = authorization
                ?.takeIf { it.authScheme.equals(AuthScheme.Bearer, ignoreCase = true) }
                ?.blob
            val valid = token?.let {
                MessageDigest.isEqual(expectedToken, it.toByteArray(StandardCharsets.UTF_8))
            } ?: false

            if(!valid)
            {
                call.response.headers.append(HttpHeaders.WWWAuthenticate, AuthScheme.Bearer)
                call.respond(HttpStatusCode.Unauthorized)
                finish()
            }
        }
    }
}

/**
 * HTTP transport wrapper for MCP bridge server hosting.
 * Allows MCP clients to connect over HTTP with bridge server conversion.
 */
object McpBridgeHttpHost {

    private const val ENV_MCP_JSON = "TPIPE_MCP_JSON"

    private fun getMcpJson(): String {
        return System.getenv(ENV_MCP_JSON)
            ?: System.getProperty(ENV_MCP_JSON)
            ?: throw IllegalStateException("Missing $ENV_MCP_JSON environment variable or system property")
    }

    private fun createHost(): McpBridgeServerHost {
        val mcpJson = getMcpJson()
        return McpBridgeServerHost(mcpJson)
    }

    /**
     * Run the MCP bridge server with HTTP transport on the specified port.
     * @param port The port to listen on
     * @param authKey Optional authentication key. When non-null and non-blank, requires Bearer token auth
     * @param bindAddress The address to bind to (default 127.0.0.1 for local-only access)
     */
    fun run(port: Int, authKey: String? = null, bindAddress: String = "127.0.0.1")
    {
        run(McpHttpHostConfig(port = port, authKey = authKey, bindAddress = bindAddress))
    }

    /** Run the bridge with explicit bind and endpoint configuration. */
    fun run(config: McpHttpHostConfig)
    {
        require(config.path.startsWith("/")) { "MCP endpoint path must start with '/'." }
        runBlocking {
            val server = createServer(config)
            try {
                server.start(wait = true)
            }

            finally {
                server.stop(gracePeriodMillis = 1_000, timeoutMillis = 2_000)
            }
        }
    }

    /** Creates the bridge server without starting it so tests can inspect its actual bound port. */
    internal fun createServer(
        port: Int,
        authKey: String? = null,
        bindAddress: String = "127.0.0.1",
    ): EmbeddedServer<*, *> = createServer(
        McpHttpHostConfig(port = port, authKey = authKey, bindAddress = bindAddress)
    )

    /** Creates a configured bridge server without starting it. */
    internal fun createServer(config: McpHttpHostConfig): EmbeddedServer<*, *>
    {
        require(config.path.startsWith("/")) { "MCP endpoint path must start with '/'." }
        val host = createHost()
        return embeddedServer(CIO, host = config.bindAddress, port = config.port) {
            if(!config.authKey.isNullOrBlank())
            {
                installBridgeMcpBearerAuth(config.path, config.authKey)
            }

            mcpStreamableHttp(config.path) { host.getServer() }
        }
    }
}
