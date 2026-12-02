package com.TTT.MCP.Server

import com.TTT.PipeContextProtocol.FunctionRegistry
import io.ktor.server.engine.EmbeddedServer
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URL
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class McpHttpHostTest
{
    private val validAuthKey = "test-secret-token"
    private val initializeBody = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2024-11-05","capabilities":{},"clientInfo":{"name":"test","version":"1.0"}}}"""

    private data class McpHttpResponse(val status: Int, val body: String, val challenge: String?)

    private var serverPort: Int = 0
    private var server: EmbeddedServer<*, *>? = null

    private fun startServer(requestedPort: Int, authKey: String? = null): Int
    {
        server = McpHttpHost.createServer(requestedPort, authKey, "127.0.0.1")
        server!!.start(wait = false)
        serverPort = runBlocking { server!!.engine.resolvedConnectors().single().port }
        return serverPort
    }

    private fun stopServer()
    {
        val activeServer = server
        val activePort = serverPort
        activeServer?.stop(gracePeriodMillis = 1_000, timeoutMillis = 2_000)
        server = null
        serverPort = 0
        if(activePort > 0)
        {
            ServerSocket().use { socket ->
                socket.reuseAddress = true
                socket.bind(InetSocketAddress("127.0.0.1", activePort))
            }
        }
    }

    private fun sendInitializeRequest(token: String? = null, path: String = "/mcp"): McpHttpResponse
    {
        if(serverPort <= 0) return McpHttpResponse(-1, "Server not started", null)

        val conn = URL("http://127.0.0.1:$serverPort$path").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("Accept", "application/json, text/event-stream")
        if(token != null) conn.setRequestProperty("Authorization", "Bearer $token")
        conn.connectTimeout = 3_000
        conn.readTimeout = 3_000
        conn.doOutput = true
        conn.outputStream.use { it.write(initializeBody.toByteArray()) }

        val status = conn.responseCode
        val response = (if(status >= 400) conn.errorStream else conn.inputStream)
            ?.use { BufferedReader(InputStreamReader(it)).readText() }
            .orEmpty()
        val challenge = conn.getHeaderField("WWW-Authenticate")
        conn.disconnect()
        return McpHttpResponse(status, response, challenge)
    }

    @After
    fun tearDown()
    {
        stopServer()
        FunctionRegistry.clear()
    }

    @Test
    fun testPortZeroBindsAndHandlesInitialize()
    {
        val port = startServer(0)
        assertTrue("Ktor should resolve port zero to an available port", port in 1..65535)
        assertEquals("Unauthenticated MCP initialize should succeed", 200, sendInitializeRequest().status)
    }

    @Test
    fun testAuthEnabledRejectsRequestsWithoutToken()
    {
        startServer(0, validAuthKey)
        val response = sendInitializeRequest()
        assertEquals("Server should reject a missing Bearer token", 401, response.status)
        assertEquals("Rejected requests should receive the Bearer challenge", "Bearer", response.challenge)
    }

    @Test
    fun testAuthEnabledRejectsWrongToken()
    {
        startServer(0, validAuthKey)
        val response = sendInitializeRequest("wrong-token")
        assertEquals("Server should reject an invalid Bearer token", 401, response.status)
        assertEquals("Rejected requests should receive the Bearer challenge", "Bearer", response.challenge)
    }

    @Test
    fun testAuthEnabledAcceptsCorrectToken()
    {
        startServer(0, validAuthKey)
        assertEquals("Server should accept a valid Bearer token", 200, sendInitializeRequest(validAuthKey).status)
    }

    @Test
    fun testAuthEnabledRejectsSubpathWithoutToken()
    {
        startServer(0, validAuthKey)
        val response = sendInitializeRequest(path = "/mcp/subpath")
        assertEquals("Server should reject a missing Bearer token on subpaths", 401, response.status)
        assertEquals("Rejected requests should receive the Bearer challenge", "Bearer", response.challenge)
    }

    @Test
    fun testAuthEnabledRejectsNormalizedAndPercentEncodedPathBypass()
    {
        startServer(0, validAuthKey)
        for(bypassPath in listOf("//mcp", "/%6dcp"))
        {
            val response = sendInitializeRequest(path = bypassPath)
            assertEquals("Server should reject unauthenticated $bypassPath", 401, response.status)
            assertEquals("Rejected $bypassPath should receive the Bearer challenge", "Bearer", response.challenge)
        }
    }

    @Test
    fun testNoAuthServerAcceptsRequests()
    {
        startServer(0)
        assertEquals("Server without an auth key should accept MCP initialize", 200, sendInitializeRequest().status)
    }
}
