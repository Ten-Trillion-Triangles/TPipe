package com.TTT.MCP.Server

import com.TTT.PipeContextProtocol.PcpContext
import io.modelcontextprotocol.kotlin.sdk.types.ServerCapabilities
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.PrintStream
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds

/** Regression coverage for EOF and exceptional stdio transport teardown. */
class McpStdioLifecycleTest
{
    private class FailingInputStream : InputStream()
    {
        override fun read(): Int = throw IOException("synthetic stdio failure")
    }

    @Test
    fun `root host returns when stdin reaches EOF`()
    {
        val originalIn = System.`in`
        val originalOut = System.out
        val output = PrintStream(ByteArrayOutputStream())
        System.setIn(ByteArrayInputStream(ByteArray(0)))
        System.setOut(output)
        val host = McpServerHost(
            PcpContext(),
            ServerCapabilities(tools = ServerCapabilities.Tools()),
        )
        try {
            runBlocking { withTimeout(5.seconds) { host.runOnce() } }
        }

        finally {
            host.shutdown()
            System.setIn(originalIn)
            System.setOut(originalOut)
        }
    }

    @Test
    fun `bridge host returns when stdin reaches EOF`()
    {
        val originalIn = System.`in`
        val originalOut = System.out
        val output = PrintStream(ByteArrayOutputStream())
        System.setIn(ByteArrayInputStream(ByteArray(0)))
        System.setOut(output)
        val host = McpBridgeServerHost("{\"tools\":[]}")
        try {
            runBlocking { withTimeout(5.seconds) { host.runOnce() } }
        }

        finally {
            host.shutdown()
            System.setIn(originalIn)
            System.setOut(originalOut)
        }
    }

    @Test
    fun `root host returns when stdin fails before close callback registration`()
    {
        val originalIn = System.`in`
        val originalOut = System.out
        System.setIn(FailingInputStream())
        System.setOut(PrintStream(ByteArrayOutputStream()))
        val host = McpServerHost(
            PcpContext(),
            ServerCapabilities(tools = ServerCapabilities.Tools()),
        )
        try {
            runBlocking { withTimeout(5.seconds) { host.runOnce() } }
        }

        finally {
            host.shutdown()
            System.setIn(originalIn)
            System.setOut(originalOut)
        }
    }

    @Test
    fun `bridge host returns when stdin fails before close callback registration`()
    {
        val originalIn = System.`in`
        val originalOut = System.out
        System.setIn(FailingInputStream())
        System.setOut(PrintStream(ByteArrayOutputStream()))
        val host = McpBridgeServerHost("{\"tools\":[]}")
        try {
            runBlocking { withTimeout(5.seconds) { host.runOnce() } }
        }

        finally {
            host.shutdown()
            System.setIn(originalIn)
            System.setOut(originalOut)
        }
    }
}
