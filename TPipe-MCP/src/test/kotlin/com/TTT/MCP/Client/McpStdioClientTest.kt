package com.TTT.MCP.Client

import com.TTT.PipeContextProtocol.FunctionInvoker
import com.TTT.PipeContextProtocol.FunctionRegistry
import com.TTT.PipeContextProtocol.ParamType
import com.TTT.PipeContextProtocol.PcpContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Contract tests for direct stdio process configuration, lifecycle bounds, and PCP tool binding. */
class McpStdioClientTest
{
    private class FakeStdioMcpProcess(
        private val toolName: String
    ) : Process()
    {
        private val stdinPipeIn = PipedInputStream(65_536)
        private val stdinPipeOut = PipedOutputStream(stdinPipeIn)
        private val stdoutPipeIn = PipedInputStream(65_536)
        private val stdoutPipeOut = PipedOutputStream(stdoutPipeIn)
        private val stderrStream = ByteArrayInputStream(ByteArray(0))
        private val alive = AtomicBoolean(true)

        @Volatile
        var lastCalledToolName: String? = null

        @Volatile
        var lastCalledArguments: JsonObject? = null

        private val worker = Thread({
            try
            {
                val reader = BufferedReader(InputStreamReader(stdinPipeIn, Charsets.UTF_8))
                val writer = BufferedWriter(OutputStreamWriter(stdoutPipeOut, Charsets.UTF_8))
                while(alive.get())
                {
                    val line = reader.readLine() ?: break
                    if(line.isBlank()) continue
                    val requestJson = Json.parseToJsonElement(line).jsonObject
                    val id = requestJson["id"] ?: JsonNull
                    val response = when(requestJson["method"]?.jsonPrimitive?.content)
                    {
                        "initialize" -> buildJsonObject {
                            put("jsonrpc", "2.0")
                            put("id", id)
                            put("result", buildJsonObject {
                                put("protocolVersion", "2025-11-25")
                                put("capabilities", buildJsonObject {
                                    put("tools", buildJsonObject {})
                                })
                                put("serverInfo", buildJsonObject {
                                    put("name", "fake-stdio-server")
                                    put("version", "1.0")
                                })
                            })
                        }
                        "notifications/initialized" -> null
                        "tools/list" -> buildJsonObject {
                            put("jsonrpc", "2.0")
                            put("id", id)
                            put("result", buildJsonObject {
                                put("tools", buildJsonArray {
                                    add(buildJsonObject {
                                        put("name", toolName)
                                        put("description", "stdio typed test tool")
                                        put("inputSchema", buildJsonObject {
                                            put("type", "object")
                                            put("properties", buildJsonObject {
                                                put("count", buildJsonObject { put("type", "integer") })
                                                put("enabled", buildJsonObject { put("type", "boolean") })
                                                put("items", buildJsonObject { put("type", "array") })
                                                put("options", buildJsonObject { put("type", "object") })
                                                put("mode", buildJsonObject {
                                                    put("type", "string")
                                                    put("enum", buildJsonArray {
                                                        add(JsonPrimitive("fast"))
                                                        add(JsonPrimitive("safe"))
                                                    })
                                                })
                                                put("union", buildJsonObject {
                                                    put("type", buildJsonArray {
                                                        add(JsonPrimitive("string"))
                                                        add(JsonPrimitive("null"))
                                                    })
                                                })
                                                put("code", buildJsonObject { put("type", "string") })
                                            })
                                            put("required", buildJsonArray {
                                                add(JsonPrimitive("count"))
                                                add(JsonPrimitive("enabled"))
                                                add(JsonPrimitive("items"))
                                                add(JsonPrimitive("options"))
                                            })
                                        })
                                    })
                                })
                            })
                        }
                        "tools/call" -> {
                            val params = requestJson["params"]?.jsonObject
                            lastCalledToolName = params?.get("name")?.jsonPrimitive?.content
                            lastCalledArguments = params?.get("arguments")?.jsonObject
                            buildJsonObject {
                                put("jsonrpc", "2.0")
                                put("id", id)
                                put("result", buildJsonObject {
                                    put("content", buildJsonArray {
                                        add(buildJsonObject {
                                            put("type", "text")
                                            put("text", "stdio-accepted")
                                        })
                                    })
                                })
                            }
                        }
                        else -> null
                    }
                    if(response != null)
                    {
                        writer.write(response.toString())
                        writer.newLine()
                        writer.flush()
                    }
                }
            }

            catch(_: IOException)
            {
                // Expected when the test closes the fake stdio process.
            }

            finally
            {
                alive.set(false)
            }
        }, "fake-mcp-stdio-server").apply {
            isDaemon = true
            start()
        }

        override fun getOutputStream(): OutputStream = stdinPipeOut

        override fun getInputStream(): InputStream = stdoutPipeIn

        override fun getErrorStream(): InputStream = stderrStream

        override fun waitFor(): Int
        {
            worker.join()
            return 0
        }

        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean
        {
            worker.join(unit.toMillis(timeout))
            return !worker.isAlive
        }

        override fun exitValue(): Int
        {
            if(alive.get()) throw IllegalThreadStateException("Process still running")
            return 0
        }

        override fun destroy()
        {
            alive.set(false)
            runCatching { stdinPipeOut.close() }
            runCatching { stdinPipeIn.close() }
            runCatching { stdoutPipeOut.close() }
            runCatching { stdoutPipeIn.close() }
            worker.interrupt()
        }

        override fun isAlive(): Boolean = alive.get() && worker.isAlive
    }

    @Test
    fun `configuration rejects empty or blank commands`()
    {
        assertFailsWith<IllegalArgumentException>
        {
            McpStdioClientConfig(emptyList())
        }
        assertFailsWith<IllegalArgumentException>
        {
            McpStdioClientConfig(listOf(" "))
        }
    }

    @Test
    fun `connect passes argv directly to the process launcher`()
    {
        var command: List<String>? = null
        val client = McpStdioClient(
            McpStdioClientConfig(listOf("mcp-server", "--port", "4000")),
            McpStdioProcessLauncher { builder ->
                command = builder.command()
                throw IOException("test launcher")
            }
        )

        assertFailsWith<IOException>
        {
            runBlocking { client.connect() }
        }
        assertEquals(listOf("mcp-server", "--port", "4000"), command)
    }

    @Test
    fun `toPcpContext binds stdio tools with config namespace and native JSON arguments`()
    {
        runBlocking {
            val toolName = "stdio-typed-${UUID.randomUUID()}"
            val exposedName = "local__$toolName"
            val fakeProcess = FakeStdioMcpProcess(toolName)
            val client = McpStdioClient(
                McpStdioClientConfig(
                    command = listOf("fake-mcp-stdio"),
                    namespacePrefix = "local__"
                ),
                McpStdioProcessLauncher { fakeProcess }
            )
            try
            {
                val context = client.toPcpContext()
                assertTrue(context.tpipeOptions.any { it.functionName == exposedName })

                val signature = FunctionRegistry.getSignature(exposedName)
                assertNotNull(signature)
                val paramTypes = signature.parameters.associate { it.name to it.type }
                assertEquals(ParamType.Int, paramTypes["count"])
                assertEquals(ParamType.Bool, paramTypes["enabled"])
                assertEquals(ParamType.List, paramTypes["items"])
                assertEquals(ParamType.Map, paramTypes["options"])
                assertEquals(ParamType.Enum, paramTypes["mode"])
                assertEquals(ParamType.String, paramTypes["union"])
                assertEquals(ParamType.String, paramTypes["code"])

                val result = FunctionInvoker().invoke(
                    exposedName,
                    mapOf(
                        "count" to "7",
                        "enabled" to "true",
                        "items" to "[\"one\", 2, false]",
                        "options" to "{\"limit\": 2, \"verbose\": true}",
                        "mode" to "fast",
                        "union" to "value",
                        "code" to "123"
                    )
                )

                assertTrue(result.success, result.error.orEmpty())
                assertEquals(toolName, fakeProcess.lastCalledToolName)
                val received = fakeProcess.lastCalledArguments
                assertEquals(7L, received?.get("count")?.jsonPrimitive?.long)
                assertEquals(true, received?.get("enabled")?.jsonPrimitive?.boolean)
                assertEquals("one", received?.get("items")?.jsonArray?.get(0)?.jsonPrimitive?.content)
                assertEquals(2L, received?.get("options")?.jsonObject?.get("limit")?.jsonPrimitive?.long)
                assertEquals(true, received?.get("options")?.jsonObject?.get("verbose")?.jsonPrimitive?.boolean)
                assertEquals("fast", received?.get("mode")?.jsonPrimitive?.content)
                assertEquals("value", received?.get("union")?.jsonPrimitive?.content)
                assertTrue(received?.get("code")?.jsonPrimitive?.isString == true)
                assertEquals("123", received?.get("code")?.jsonPrimitive?.content)

                val invalidResult = FunctionInvoker().invoke(
                    exposedName,
                    mapOf(
                        "count" to "not-an-int",
                        "enabled" to "true",
                        "items" to "[]",
                        "options" to "{}"
                    )
                )
                assertFalse(invalidResult.success)
            }

            finally
            {
                client.closeSuspend()
            }

            assertNull(FunctionRegistry.getSignature(exposedName))
        }
    }

    @Test
    fun `bindToolsToPcp supports explicit namespace override idempotent rebind and collision rejection`()
    {
        runBlocking {
            val toolName = "stdio-bind-${UUID.randomUUID()}"
            val exposedName = "override__$toolName"
            val firstClient = McpStdioClient(
                McpStdioClientConfig(
                    command = listOf("fake-mcp-stdio-1"),
                    namespacePrefix = "default__"
                ),
                McpStdioProcessLauncher { FakeStdioMcpProcess(toolName) }
            )
            val secondClient = McpStdioClient(
                McpStdioClientConfig(command = listOf("fake-mcp-stdio-2")),
                McpStdioProcessLauncher { FakeStdioMcpProcess(toolName) }
            )
            try
            {
                val context = PcpContext()
                firstClient.bindToolsToPcp(context, "override__")
                assertTrue(context.tpipeOptions.any { it.functionName == exposedName })

                // Rebinding the same tool from the same client is idempotent.
                val reboundContext = PcpContext()
                firstClient.bindToolsToPcp(reboundContext, "override__")
                assertTrue(reboundContext.tpipeOptions.any { it.functionName == exposedName })

                // Colliding with an existing registration from another client is rejected.
                assertFailsWith<IllegalArgumentException>
                {
                    secondClient.bindToolsToPcp(PcpContext(), "override__")
                }
            }

            finally
            {
                secondClient.closeSuspend()
                firstClient.closeSuspend()
            }

            assertNull(FunctionRegistry.getSignature(exposedName))
        }
    }
}
