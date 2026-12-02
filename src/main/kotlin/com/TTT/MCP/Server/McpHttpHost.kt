package com.TTT.MCP.Server

import com.TTT.PipeContextProtocol.FunctionRegistry
import com.TTT.PipeContextProtocol.PcpContext
import com.TTT.PipeContextProtocol.TPipeContextOptions
import io.ktor.http.*
import io.ktor.http.auth.*
import io.ktor.server.application.*
import io.ktor.server.auth.parseAuthorizationHeader
import io.ktor.server.engine.*
import io.ktor.server.request.path
import io.ktor.server.response.*
import io.ktor.server.sse.*
import io.ktor.server.cio.CIO
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.server.mcpStreamableHttp
import io.modelcontextprotocol.kotlin.sdk.types.ServerCapabilities
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import kotlinx.coroutines.runBlocking
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

private fun Application.installMcpBearerAuth(path: String, authKey: String)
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
 * HTTP transport wrapper for MCP server hosting.
 * Allows MCP clients to connect over HTTP instead of stdio.
 */
object McpHttpHost {

    /**
     * Run the MCP server with HTTP transport on the specified port.
     * @param port The port to listen on
     * @param authKey Optional authentication key. When non-null and non-blank, requires Bearer token auth
     * @param bindAddress The address to bind to (default 127.0.0.1 for local-only access)
     */
    fun run(port: Int, authKey: String? = null, bindAddress: String = "127.0.0.1") {
        runBlocking {
            val server = createServer(port, authKey, bindAddress)
            try {
                server.start(wait = true)
            }

            finally {
                server.stop(gracePeriodMillis = 1_000, timeoutMillis = 2_000)
            }
        }
    }

    /** Creates the default-capability MCP server without starting it. */
    internal fun createServer(
        port: Int,
        authKey: String? = null,
        bindAddress: String = "127.0.0.1",
    ): EmbeddedServer<*, *>
    {
        val host = McpServerHost(createPcpContext(), McpCapabilityConfig().buildServerCapabilities())
        return buildServer(port, authKey, bindAddress, host)
    }

    /**
     * Run with custom capabilities.
     */
    fun run(port: Int, capabilities: ServerCapabilities, authKey: String? = null, bindAddress: String = "127.0.0.1") {
        runBlocking {
            val server = createServer(port, capabilities, authKey, bindAddress)
            try {
                server.start(wait = true)
            }

            finally {
                server.stop(gracePeriodMillis = 1_000, timeoutMillis = 2_000)
            }
        }
    }

    /** Creates the custom-capability MCP server without starting it. */
    internal fun createServer(
        port: Int,
        capabilities: ServerCapabilities,
        authKey: String? = null,
        bindAddress: String = "127.0.0.1",
    ): EmbeddedServer<*, *>
    {
        val host = McpServerHost(createPcpContext(), capabilities)
        return buildServer(port, authKey, bindAddress, host)
    }

    /** Builds the SDK route and applies optional authentication before it runs. */
    private fun buildServer(
        port: Int,
        authKey: String?,
        bindAddress: String,
        host: McpServerHost,
    ): EmbeddedServer<*, *> = embeddedServer(CIO, host = bindAddress, port = port) {
        if(!authKey.isNullOrBlank())
        {
            installMcpBearerAuth("/mcp", authKey)
        }

        mcpStreamableHttp("/mcp") { host.getServer() }
    }

    /** Builds a PCP context from the currently registered functions. */
    private fun createPcpContext(): PcpContext
    {
        val pcpContext = PcpContext()
        FunctionRegistry.listFunctions().forEach { descriptor ->
            pcpContext.addTPipeOption(TPipeContextOptions().apply {
                functionName = descriptor.name
            })
        }
        return pcpContext
    }
}
