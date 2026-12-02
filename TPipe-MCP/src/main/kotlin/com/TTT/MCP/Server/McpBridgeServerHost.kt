package com.TTT.MCP.Server

import com.TTT.MCP.Bridge.McpJsonParser
import com.TTT.MCP.Bridge.McpToPcpConverter
import com.TTT.MCP.Bridge.McpProtocolHandler
import com.TTT.MCP.Models.JsonRpcRequest
import com.TTT.MCP.Models.JsonRpcResponse
import com.TTT.PipeContextProtocol.PcpContext
import com.TTT.PipeContextProtocol.PcpRegistry
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.server.ServerOptions
import io.modelcontextprotocol.kotlin.sdk.server.StdioServerTransport
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.ServerCapabilities
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.io.asSink
import kotlinx.io.asSource
import kotlinx.io.buffered
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch

/**
 * Holds an already-closed stdin until the SDK session close callback is installed, preventing the native `/dev/null`
 * one-shot fixture from racing past the callback while leaving ordinary stream behavior unchanged.
 */
private class SessionInputStream(private val delegate: InputStream) : InputStream()
{
    private val eofGate = CountDownLatch(1)

    @Volatile
    private var closed = false

    /** Release the initial EOF latch once the MCP session close callback is attached. */
    fun releaseInitialEof() = eofGate.countDown()

    override fun read(): Int
    {
        if(closed) return -1
        val value = try {
            delegate.read()
        }

        catch(t: Throwable)
        {
            // Hold an immediate input failure until createSession() has returned
            // and the host has installed the session close callback.
            eofGate.await()
            throw t
        }

        if(value == -1) eofGate.await()
        return value
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int
    {
        if(closed) return -1
        val count = try {
            delegate.read(buffer, offset, length)
        }

        catch(t: Throwable)
        {
            eofGate.await()
            throw t
        }

        if(count == -1) eofGate.await()
        return count
    }

    override fun close()
    {
        // Release any pending EOF gate and mark closed without closing process-global System.in.
        closed = true
        eofGate.countDown()
    }
}

private class NonClosingOutputStream(private val delegate: OutputStream) : OutputStream()
{
    override fun write(b: Int) = delegate.write(b)

    override fun write(b: ByteArray, off: Int, len: Int) = delegate.write(b, off, len)

    override fun flush() = delegate.flush()

    override fun close() = delegate.flush()
}

/**
 * Unified MCP bridge server that combines TPipe-MCP bridge with MCP server functionality.
 * 
 * This class bridges incoming MCP JSON requests to PCP context operations:
 * - Accepts MCP JSON string via constructor and converts to [PcpContext]
 * - Routes JSON-RPC requests via [McpProtocolHandler] to appropriate handlers
 * - Uses MCP Kotlin SDK [Server] with [StdioServerTransport] for stdio transport
 * - Sets PCP context globally via [PcpRegistry.setContext] before handling requests
 * 
 * This differs from [McpServerHost] which assumes pre-configured PCP context.
 * McpBridgeServerHost handles the bridge conversion from raw MCP JSON.
 *
 * @param mcpJson The MCP JSON string containing tools, resources, templates, and prompts
 * @param capabilities The MCP server capabilities to expose (default: tools, resources, prompts)
 * @param serverInfo Server implementation information
 * @throws IllegalArgumentException if MCP JSON is malformed or missing required fields
 */
class McpBridgeServerHost(
    private val mcpJson: String,
    private val capabilities: ServerCapabilities = ServerCapabilities(
        tools = ServerCapabilities.Tools(listChanged = true),
        resources = ServerCapabilities.Resources(subscribe = null, listChanged = true),
        prompts = ServerCapabilities.Prompts(listChanged = true)
    ),
    private val serverInfo: Implementation = Implementation(name = "tpipe-bridge", version = "1.0.0")
) {
    private val mcpJsonParser = McpJsonParser()
    private val mcpToPcpConverter = McpToPcpConverter()
    
    val pcpContext: PcpContext
    private val protocolHandler: McpProtocolHandler
    private val toolRegistry: McpToolRegistry
    private val resourceProvider: McpResourceProvider
    private val promptProvider: McpPromptProvider
    private val server: Server
    
    init {
        val mcpRequest = mcpJsonParser.parseJson(mcpJson)
        pcpContext = mcpToPcpConverter.convert(mcpRequest)
        
        toolRegistry = McpToolRegistry(pcpContext)
        resourceProvider = McpResourceProvider(pcpContext)
        promptProvider = McpPromptProvider(pcpContext)
        
        protocolHandler = McpProtocolHandler(
            pcpContext = pcpContext,
            toolRegistry = toolRegistry,
            resourceProvider = resourceProvider,
            promptProvider = promptProvider,
            serverInfo = serverInfo,
            capabilities = capabilities
        )
        
        server = Server(
            serverInfo = serverInfo,
            options = ServerOptions(capabilities = capabilities)
        ) {
            val tools = toolRegistry.listTools()
            tools.forEach { tool ->
                addTool(
                    name = tool.name,
                    description = tool.description ?: "",
                    inputSchema = tool.inputSchema
                ) { request ->
                    val arguments = request.params.arguments?.toMap()?.mapValues { (_, value) ->
                        (value as? JsonPrimitive)?.content ?: value.toString()
                    } ?: emptyMap()
                    toolRegistry.callTool(request.params.name, arguments)
                }
            }

            resourceProvider.listResources().resources.forEach { resource ->
                addResource(
                    uri = resource.uri,
                    name = resource.name,
                    description = resource.description ?: "",
                    mimeType = resource.mimeType ?: "text/plain"
                ) { request ->
                    resourceProvider.readResource(request.params.uri)
                }
            }

            promptProvider.listPrompts().forEach { prompt ->
                addPrompt(prompt) { request ->
                    val arguments = request.params.arguments
                        ?.mapValues { (_, value) -> value.toString() }
                        ?: emptyMap()
                    promptProvider.getPrompt(request.params.name, arguments)
                }
            }
        }
    }
    
    fun handleRequest(request: JsonRpcRequest): JsonRpcResponse {
        runBlocking {
            PcpRegistry.updateGlobalContext(pcpContext)
        }
        return protocolHandler.route(request)
    }
    
    fun getServer(): Server = server

    suspend fun runOnce() {
        PcpRegistry.updateGlobalContext(pcpContext)
        val input = SessionInputStream(System.`in`)
        val output = NonClosingOutputStream(System.out)
        val transport = StdioServerTransport(
            input.asSource().buffered(),
            output.asSink().buffered()
        )
        try {
            val session = server.createSession(transport)
            val closed = CompletableDeferred<Unit>()
            session.onClose { closed.complete(Unit) }
            input.releaseInitialEof()
            closed.await()
        }

        finally {
            input.releaseInitialEof()
            try {
                transport.close()
            }

            catch(_: Throwable)
            {
                // Preserve the original failure while still attempting best-effort transport cleanup.
            }
        }
    }

    suspend fun runLoop() {
        PcpRegistry.updateGlobalContext(pcpContext)
        val input = SessionInputStream(System.`in`)
        val output = NonClosingOutputStream(System.out)
        val transport = StdioServerTransport(
            input.asSource().buffered(),
            output.asSink().buffered()
        )
        try {
            val session = server.createSession(transport)
            val closed = CompletableDeferred<Unit>()
            session.onClose { closed.complete(Unit) }
            input.releaseInitialEof()
            closed.await()
        }

        catch(_: CancellationException)
        {
            // Expected when shutdown() is called
        }

        finally {
            input.releaseInitialEof()
            try {
                transport.close()
            }

            catch(_: Throwable)
            {
                // Preserve the original failure while still attempting best-effort transport cleanup.
            }
        }
    }

    fun shutdown() {
        runBlocking { server.close() }
    }
}
