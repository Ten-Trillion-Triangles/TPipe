package com.TTT.PipeContextProtocol

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * TDD tests for live streaming callbacks, process handles, silent exit-0 handling,
 * and Kotlin `println`/`print` streaming across PCP code executors.
 */
class PcpCodeExecutorStreamingAndSilentExitTest
{
    @Test
    fun `PythonExecutor succeeds on silent exit-0 script without false timeout`() = runBlocking {
        val executor = PythonExecutor().apply {
            setSecurityLevel(PythonSecurityLevel.PERMISSIVE)
        }
        val request = PcPRequest(
            argumentsOrFunctionParams = listOf("x = 1 + 1")
        )
        val context = PcpContext().apply {
            transport = Transport.Python
            pythonOptions.timeoutMs = 15_000
        }

        val result = executor.execute(
            request = request,
            context = context,
            onOutputChunk = null,
            onProcessStarted = null
        )

        assertTrue(result.success, "Expected silent exit-0 Python script to succeed, error=${result.error}")
        assertEquals(null, result.error)
        assertFalse(result.outputBuffer?.timedOut == true, "Silent exit-0 must not set timedOut=true")
    }

    @Test
    fun `PythonExecutor streams stdout and stderr chunks live and exposes Process handle`() = runBlocking {
        val executor = PythonExecutor().apply {
            setSecurityLevel(PythonSecurityLevel.PERMISSIVE)
        }
        val streamed = mutableListOf<Pair<String, String>>()
        var startedProcess: Process? = null
        val script = """
            import sys
            print("py-line-1", flush=True)
            sys.stderr.write("py-err-1\n")
            sys.stderr.flush()
            print("py-line-2", flush=True)
        """.trimIndent()
        val request = PcPRequest(
            argumentsOrFunctionParams = listOf(script)
        )
        val context = PcpContext().apply {
            transport = Transport.Python
            pythonOptions.timeoutMs = 15_000
            pythonOptions.permissions.addAll(listOf(Permissions.Read, Permissions.Write, Permissions.Execute))
        }

        val result = executor.execute(
            request = request,
            context = context,
            onOutputChunk = { stream, chunk ->
                synchronized(streamed) { streamed.add(stream to chunk) }
            },
            onProcessStarted = { process ->
                startedProcess = process
            }
        )

        assertTrue(result.success, "Expected Python script to succeed, error=${result.error}")
        assertNotNull(startedProcess, "Expected onProcessStarted to receive live Process")
        val stdoutJoined = streamed.filter { it.first == "stdout" }.joinToString("") { it.second }
        val stderrJoined = streamed.filter { it.first == "stderr" }.joinToString("") { it.second }
        assertTrue(stdoutJoined.contains("py-line-1") && stdoutJoined.contains("py-line-2"), "Missing streamed stdout: $streamed")
        assertTrue(stderrJoined.contains("py-err-1"), "Missing streamed stderr: $streamed")
    }

    @Test
    fun `JavaScriptExecutor succeeds on silent exit-0 and streams stdout and stderr live`() = runBlocking {
        val executor = JavaScriptExecutor()
        val silentResult = executor.execute(
            request = PcPRequest(
                argumentsOrFunctionParams = listOf("const x = 2 + 2;")
            ),
            context = PcpContext().apply {
                transport = Transport.JavaScript
                javascriptOptions.timeoutMs = 15_000
            },
            onOutputChunk = null,
            onProcessStarted = null
        )
        assertTrue(silentResult.success, "Expected silent exit-0 JS script to succeed, error=${silentResult.error}")
        assertFalse(silentResult.outputBuffer?.timedOut == true)

        val streamed = mutableListOf<Pair<String, String>>()
        var startedProcess: Process? = null
        val result = executor.execute(
            request = PcPRequest(
                argumentsOrFunctionParams = listOf(
                    """
                    console.log("js-line-1");
                    console.error("js-err-1");
                    console.log("js-line-2");
                    """.trimIndent()
                )
            ),
            context = PcpContext().apply {
                transport = Transport.JavaScript
                javascriptOptions.timeoutMs = 15_000
            },
            onOutputChunk = { stream, chunk ->
                synchronized(streamed) { streamed.add(stream to chunk) }
            },
            onProcessStarted = { process ->
                startedProcess = process
            }
        )

        assertTrue(result.success, "Expected JS script to succeed, error=${result.error}")
        assertNotNull(startedProcess, "Expected onProcessStarted to receive live Process")
        val stdoutJoined = streamed.filter { it.first == "stdout" }.joinToString("") { it.second }
        val stderrJoined = streamed.filter { it.first == "stderr" }.joinToString("") { it.second }
        assertTrue(stdoutJoined.contains("js-line-1") && stdoutJoined.contains("js-line-2"), "Missing streamed JS stdout: $streamed")
        assertTrue(stderrJoined.contains("js-err-1"), "Missing streamed JS stderr: $streamed")
    }

    @Test
    fun `KotlinExecutor streams println and print live when callback supplied and preserves default rejection otherwise`() = runBlocking {
        val executor = KotlinExecutor()
        val script = """
            print("kt-")
            println("hello")
            println()
            println("world")
            40 + 2
        """.trimIndent()
        val request = PcPRequest(
            argumentsOrFunctionParams = listOf(script)
        )
        val context = PcpContext().apply {
            transport = Transport.Kotlin
            kotlinOptions.timeoutMs = 30_000
        }

        // Default two-arg execute keeps unqualified println rejected for backward compatibility.
        val legacyResult = executor.execute(request, context)
        assertFalse(legacyResult.success, "Legacy execute without output callback must keep rejecting unqualified println")

        // Streaming execute injects print/println receiver and captures both stdout and return value.
        val streamed = mutableListOf<Pair<String, String>>()
        val result = executor.execute(
            request = request,
            context = context,
            onOutputChunk = { stream, chunk ->
                synchronized(streamed) { streamed.add(stream to chunk) }
            }
        )

        assertTrue(result.success, "Expected streaming Kotlin script to succeed, error=${result.error}")
        val stdoutJoined = streamed.filter { it.first == "stdout" }.joinToString("") { it.second }
        assertTrue(stdoutJoined.contains("kt-hello") && stdoutJoined.contains("world"), "Missing streamed Kotlin stdout: $streamed")
        assertTrue(result.output.contains("kt-hello") && result.output.contains("42"), "Expected stdout and return value in output: ${result.output}")
        assertEquals(42, result.nativeOutput)
    }
}
