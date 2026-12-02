package com.TTT.MCP.Server

import com.TTT.PipeContextProtocol.FunctionRegistry
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URL
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue

@Retention(AnnotationRetention.RUNTIME)
annotation class IntegrationTest

@IntegrationTest
class McpBridgeHttpHostTest {

    private val testMcpJson = """
        {
            "tools": [
                {
                    "name": "test_tool",
                    "description": "A test tool",
                    "inputSchema": {
                        "type": "object",
                        "properties": {
                            "param1": {"type": "string"},
                            "param2": {"type": "integer"}
                        },
                        "required": ["param1"]
                    }
                },
                {
                    "name": "echo_tool",
                    "description": "Echoes input back",
                    "inputSchema": {
                        "type": "object",
                        "properties": {
                            "message": {"type": "string"}
                        },
                        "required": ["message"]
                    }
                }
            ],
            "prompts": [
                {
                    "name": "test_prompt",
                    "description": "A test prompt",
                    "arguments": [
                        {"name": "arg1", "description": "Arg 1", "required": true}
                    ]
                }
            ],
            "resources": [
                {
                    "uri": "file://test.txt",
                    "name": "test_resource",
                    "description": "A test resource"
                }
            ],
            "resourceTemplates": [
                {
                    "uriTemplate": "file://{path}",
                    "name": "test_template",
                    "description": "A test template"
                }
            ]
        }
    """.trimIndent()

    private val validAuthKey = "test-secret-token"

    private var serverPort: Int = 0
    private var server: io.ktor.server.engine.EmbeddedServer<*, *>? = null
    private var sessionId: String? = null
    private var lastAuthChallenge: String? = null

    private fun startServer(port: Int, authKey: String? = null, mcpJson: String? = null): Boolean {
        val jsonToUse = mcpJson ?: testMcpJson
        System.setProperty("TPIPE_MCP_JSON", jsonToUse)
        sessionId = null

        server = McpBridgeHttpHost.createServer(port, authKey, "127.0.0.1")
        server!!.start(wait = false)
        serverPort = runBlocking { server!!.engine.resolvedConnectors().single().port }
        return serverPort in 1..65535
    }

    private fun stopServer() {
        val activeServer = server
        val activePort = serverPort
        activeServer?.stop(gracePeriodMillis = 1_000, timeoutMillis = 2_000)
        server = null
        serverPort = 0
        sessionId = null
        if(activePort > 0)
        {
            ServerSocket().use { socket ->
                socket.reuseAddress = true
                socket.bind(InetSocketAddress("127.0.0.1", activePort))
            }
        }
    }

    private fun sendJsonRpcRequest(
        method: String,
        params: Map<String, Any>? = null,
        token: String? = null,
        path: String = "/mcp/bridge",
    ): Pair<Int, String>
    {
        lastAuthChallenge = null
        if (serverPort <= 0) {
            return -1 to "Server not started (serverPort=$serverPort)"
        }
        val url = URL("http://127.0.0.1:$serverPort$path")
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("Accept", "application/json, text/event-stream")
        if(method != "initialize")
        {
            sessionId?.let { conn.setRequestProperty("Mcp-Session-Id", it) }
        }

        if (token != null) {
            conn.setRequestProperty("Authorization", "Bearer $token")
        }
        conn.doOutput = true
        conn.connectTimeout = 10000
        conn.readTimeout = 10000

        val requestBody = buildString {
            append("""{"jsonrpc":"2.0","id":1,"method":"$method"""")
            if (params != null) {
                append(",\"params\":")
                append(params.entries.joinToString(",", "{", "}") {
                    "${formatValue(it.key)}:${formatValue(it.value)}"
                })
            }
            append("}")
        }

        try {
            conn.outputStream.use { it.write(requestBody.toByteArray()) }
        } catch (e: Exception) {
            return -1 to "Write failed: ${e.message}"
        }

        try {
            val status = conn.responseCode
            lastAuthChallenge = conn.getHeaderField("WWW-Authenticate")
            conn.getHeaderField("Mcp-Session-Id")?.let { sessionId = it }
            val body = try {
                conn.inputStream.use { i -> BufferedReader(InputStreamReader(i)).readText() }
            } catch (e: Exception) {
                "No body: ${e.message}"
            }
            return status to body
        } catch (e: Exception) {
            return -1 to "Read failed: ${e.message}"
        }
    }

    private fun formatValue(value: Any?): String = when(value) {
        null -> "null"
        is String -> kotlinx.serialization.json.JsonPrimitive(value).toString()
        is Number -> kotlinx.serialization.json.JsonPrimitive(value).toString()
        is Boolean -> kotlinx.serialization.json.JsonPrimitive(value).toString()
        is Map<*, *> -> value.entries.joinToString(",", "{", "}") { (key, nestedValue) ->
            "${kotlinx.serialization.json.JsonPrimitive(key.toString())}:${formatValue(nestedValue)}"
        }

        is Iterable<*> -> value.joinToString(",", "[", "]", transform = ::formatValue)
        is Array<*> -> value.joinToString(",", "[", "]", transform = ::formatValue)
        else -> kotlinx.serialization.json.JsonPrimitive(value.toString()).toString()
    }

    private fun initializeServer(token: String? = null): Pair<Int, String>
    {
        val response = sendJsonRpcRequest("initialize", mapOf(
            "protocolVersion" to "2024-11-05",
            "capabilities" to emptyMap<String, Any>(),
            "clientInfo" to mapOf("name" to "test", "version" to "1.0")
        ), token)
        if(response.first == 200)
        {
            assertNotNull("Successful initialize should negotiate Mcp-Session-Id", sessionId)
        }

        return response
    }

    @Test
    fun testRunWithPortZeroAndValidEnvVarSetsUpServer()
    {
        val originalEnv = System.getenv("TPIPE_MCP_JSON")
        try {
            System.setProperty("TPIPE_MCP_JSON", testMcpJson)
            startServer(0)

            val (status, _) = sendJsonRpcRequest("initialize", mapOf(
                "protocolVersion" to "2024-11-05",
                "capabilities" to emptyMap<String, Any>(),
                "clientInfo" to mapOf("name" to "test", "version" to "1.0")
            ))

            assertEquals("Server should respond with 200 for valid MCP request", 200, status)
        }
        finally
        {
            System.clearProperty("TPIPE_MCP_JSON")
            if (originalEnv == null) {
                System.clearProperty("TPIPE_MCP_JSON")
            }
            stopServer()
        }
    }

    @Test
    fun testMissingTpipeMcpJsonThrowsIllegalStateException()
    {
        System.clearProperty("TPIPE_MCP_JSON")
        System.clearProperty("TPIPE_MCP_JSON")

        var exceptionThrown = false
        var serverThread: Thread? = null

        try
        {
            val latch = CountDownLatch(1)
            serverThread = thread(start = false) {
                try
                {
                    McpBridgeHttpHost.run(0)
                } catch (e: IllegalStateException) {
                    if (e.message?.contains("TPIPE_MCP_JSON") == true) {
                        exceptionThrown = true
                    }
                } catch (e: Exception) {
                } finally
                {
                    latch.countDown()
                }
            }
            serverThread.start()
            latch.await()
        }
        finally
        {
            serverThread?.interrupt()
            serverThread?.join(2000)
        }

        assertTrue("Should throw IllegalStateException when TPIPE_MCP_JSON is missing", exceptionThrown)
    }

    @Test
    fun testAuthInstallsBearerAuthOnServer()
    {
        System.setProperty("TPIPE_MCP_JSON", testMcpJson)
        try
        {
            startServer(0, validAuthKey)

            val (initStatus, _) = initializeServer(validAuthKey)
            assertEquals("Should accept valid token for initialize", 200, initStatus)

            val (toolsStatus, _) = sendJsonRpcRequest("tools/list", token = validAuthKey)
            assertEquals("Should accept valid token for tools/list", 200, toolsStatus)
        }
        finally
        {
            System.clearProperty("TPIPE_MCP_JSON")
            stopServer()
        }
    }

    @Test
    fun testAuthRejectsWrongTokenReturns401()
    {
        System.setProperty("TPIPE_MCP_JSON", testMcpJson)
        try
        {
            startServer(0, validAuthKey)

            val (status, _) = sendJsonRpcRequest("initialize", mapOf(
                "protocolVersion" to "2024-11-05",
                "capabilities" to emptyMap<String, Any>(),
                "clientInfo" to mapOf("name" to "test", "version" to "1.0")
            ), token = "wrong-token")

            assertEquals("Should return 401 for wrong token", 401, status)
            assertEquals("Rejected requests should receive the Bearer challenge", "Bearer", lastAuthChallenge)
        }

        finally
        {
            System.clearProperty("TPIPE_MCP_JSON")
            stopServer()
        }
    }

    @Test
    fun testAuthRejectsMissingTokenReturns401()
    {
        System.setProperty("TPIPE_MCP_JSON", testMcpJson)
        try
        {
            startServer(0, validAuthKey)

            val (status, _) = initializeServer()

            assertEquals("Should return 401 when the Bearer token is missing", 401, status)
            assertEquals("Rejected requests should receive the Bearer challenge", "Bearer", lastAuthChallenge)
        }

        finally
        {
            System.clearProperty("TPIPE_MCP_JSON")
            stopServer()
        }
    }

    @Test
    fun testAuthRejectsSubpathWithoutTokenReturns401()
    {
        System.setProperty("TPIPE_MCP_JSON", testMcpJson)
        try
        {
            startServer(0, validAuthKey)

            val (status, _) = sendJsonRpcRequest(
                "initialize",
                mapOf(
                    "protocolVersion" to "2024-11-05",
                    "capabilities" to emptyMap<String, Any>(),
                    "clientInfo" to mapOf("name" to "test", "version" to "1.0"),
                ),
                path = "/mcp/bridge/subpath",
            )

            assertEquals("Should return 401 when the Bearer token is missing on subpaths", 401, status)
            assertEquals("Rejected requests should receive the Bearer challenge", "Bearer", lastAuthChallenge)
        }

        finally
        {
            System.clearProperty("TPIPE_MCP_JSON")
            stopServer()
        }
    }

    @Test
    fun testAuthAcceptsCorrectTokenReturns200()
    {
        System.setProperty("TPIPE_MCP_JSON", testMcpJson)
        try
        {
            startServer(0, validAuthKey)

            val (status, _) = sendJsonRpcRequest("initialize", mapOf(
                "protocolVersion" to "2024-11-05",
                "capabilities" to emptyMap<String, Any>(),
                "clientInfo" to mapOf("name" to "test", "version" to "1.0")
            ), token = validAuthKey)

            assertEquals("Should return 200 for correct token", 200, status)
        }
        finally
        {
            System.clearProperty("TPIPE_MCP_JSON")
            stopServer()
        }
    }

    @Test
    fun testAuthEnabledRejectsNormalizedAndPercentEncodedPathBypass()
    {
        System.setProperty("TPIPE_MCP_JSON", testMcpJson)
        try
        {
            startServer(0, authKey = validAuthKey)

            for(bypassPath in listOf("//mcp/bridge", "/mcp//bridge", "/mcp/%62ridge"))
            {
                val (status, _) = sendJsonRpcRequest(
                    "initialize",
                    mapOf(
                        "protocolVersion" to "2024-11-05",
                        "capabilities" to emptyMap<String, Any>(),
                        "clientInfo" to mapOf("name" to "test", "version" to "1.0")
                    ),
                    path = bypassPath,
                )

                assertEquals("Should return 401 for unauthenticated $bypassPath", 401, status)
                assertEquals("Should return Bearer challenge for $bypassPath", "Bearer", lastAuthChallenge)
            }
        }

        finally
        {
            System.clearProperty("TPIPE_MCP_JSON")
            stopServer()
        }
    }

    @Test
    fun testMcpJsonToolsListViaHttpEndpoint()
    {
        System.setProperty("TPIPE_MCP_JSON", testMcpJson)
        try
        {
            startServer(0)

            val (initStatus, _) = initializeServer()
            assertEquals("Initialize should succeed", 200, initStatus)

            val (status, body) = sendJsonRpcRequest("tools/list")

            assertEquals("tools/list should return 200", 200, status)
            assertTrue("Response should contain tools or result", body.contains("tools") || body.contains("result"))
        }
        finally
        {
            System.clearProperty("TPIPE_MCP_JSON")
            stopServer()
        }
    }

    @Test
    fun testMcpJsonResourcesListViaHttpEndpoint()
    {
        System.setProperty("TPIPE_MCP_JSON", testMcpJson)
        try
        {
            startServer(0)

            val (initStatus, _) = initializeServer()
            assertEquals("Initialize should succeed", 200, initStatus)

            val (status, body) = sendJsonRpcRequest("resources/list")

            assertEquals("resources/list should return 200", 200, status)
            assertTrue("Response should contain resources or result", body.contains("resources") || body.contains("result"))
        }
        finally
        {
            System.clearProperty("TPIPE_MCP_JSON")
            stopServer()
        }
    }

    @After
    fun tearDown()
    {
        stopServer()
        FunctionRegistry.clear()
    }

}
