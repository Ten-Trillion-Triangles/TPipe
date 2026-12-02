package com.TTT.MCP.Server

import com.TTT.PipeContextProtocol.PcpContext
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.server.ServerOptions
import io.modelcontextprotocol.kotlin.sdk.server.StdioServerTransport
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.ServerCapabilities
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.io.asSink
import kotlinx.io.asSource
import kotlinx.io.buffered
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch

/**
 * Holds an already-closed stdin at the first EOF until the SDK session has been returned and its close callback is
 * attached. This removes an EOF-vs-callback race for native `/dev/null` hosts without changing normal stream reads.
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
 * Core MCP server wrapper using the MCP Kotlin SDK.
 * Manages server lifecycle with stdio transport for process-based hosting.
 *
 * @param pcpContext The PCP context for function execution
 * @param capabilities The MCP server capabilities to expose
 * @param serverInfo Server implementation information
 */
class McpServerHost(
    private val pcpContext: PcpContext,
    private val capabilities: ServerCapabilities,
    private val serverInfo: Implementation = Implementation(name = "tpipe", version = "1.0.0")
) {
    private val toolRegistry = McpToolRegistry(pcpContext)

    private val server = Server(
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
                val arguments = request.params.arguments?.toMap()?.mapValues { it.value.toString() } ?: emptyMap()
                toolRegistry.callTool(request.params.name, arguments)
            }
        }
    }

    /**
     * Get the underlying MCP Server instance.
     */
    fun getServer(): Server = server

    /**
     * Run the server once, processing requests from stdin until it closes.
     * Suitable for one-shot stdio mode where the MCP client sends requests and stdin closes after.
     */
    suspend fun runOnce() {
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
            // The transport closes the session on stdin EOF or error. Awaiting that
            // lifecycle signal preserves the blocking host contract while allowing
            // one-shot callers to return after EOF instead of joining the thread forever.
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

    /**
     * Run the server in a loop, continuously processing requests from stdin.
     * Suitable for interactive stdio mode where the MCP client sends multiple requests.
     */
    suspend fun runLoop() {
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
            // Interactive mode remains open until the same transport close/EOF signal.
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

    /**
     * Shutdown the server.
     */
    fun shutdown() {
        runBlocking { server.close() }
    }
}
