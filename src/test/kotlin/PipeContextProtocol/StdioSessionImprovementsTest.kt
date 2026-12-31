package com.TTT.PipeContextProtocol

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * TDD test suite for Transport.Stdio improvements across StdioSessionManager,
 * StdioExecutor, and PcpResponseParser.
 */
class StdioSessionImprovementsTest
{
    @Test
    fun `readOutput and sendInput handle prompts without trailing newline`() = runBlocking {
        val script = """
            printf '>>> '
            IFS= read -r line
            printf 'Password: %s' "${'$'}line"
        """.trimIndent()

        val session = StdioSessionManager.createSession(
            command = "sh",
            args = listOf("-c", script),
            ownerId = "tdd-user"
        )

        try
        {
            val prompt = withTimeoutOrNull(3_000L) {
                StdioSessionManager.readOutput(session.sessionId, timeoutMs = 1_500L)
            }

            assertNotNull(prompt, "readOutput must not block/hang on prompt without newline")
            assertEquals(">>> ", prompt, "Prompt text and trailing space must be preserved verbatim")

            val response = withTimeoutOrNull(3_000L) {
                StdioSessionManager.sendInput(session.sessionId, "secret")
            }

            assertNotNull(response, "sendInput must not block/hang on response without newline")
            assertEquals("Password: secret", response.output, "Response without newline must be preserved verbatim")
        }
        finally
        {
            StdioSessionManager.closeSession(session.sessionId)
        }
    }

    @Test
    fun `readOutput preserves exact line endings without appending extra newline`() = runBlocking {
        val session = StdioSessionManager.createSession(
            command = "sh",
            args = listOf("-c", "printf 'one\\ntwo'"),
            ownerId = "tdd-user"
        )

        try
        {
            val output = withTimeoutOrNull(3_000L) {
                StdioSessionManager.readOutput(session.sessionId, timeoutMs = 2_000L)
            }

            assertNotNull(output, "readOutput should finish promptly")
            assertEquals("one\ntwo", output, "Should not append a trailing newline that was never emitted")
        }
        finally
        {
            StdioSessionManager.closeSession(session.sessionId)
        }
    }

    @Test
    fun `readOutput decodes multi-byte UTF-8 sequences split across chunks`() = runBlocking {
        val script = """
            printf '\360\237'
            sleep 0.15
            printf '\232\200 ok'
        """.trimIndent()

        val session = StdioSessionManager.createSession(
            command = "sh",
            args = listOf("-c", script),
            ownerId = "tdd-user"
        )

        try
        {
            val output = withTimeoutOrNull(4_000L) {
                StdioSessionManager.readOutput(session.sessionId, timeoutMs = 2_500L)
            }

            assertNotNull(output, "readOutput should complete promptly")
            assertEquals("🚀 ok", output, "Split multi-byte UTF-8 sequence must decode intact")
        }
        finally
        {
            StdioSessionManager.closeSession(session.sessionId)
        }
    }

    @Test
    fun `readOutput returns promptly after process exits instead of waiting for full timeout`() = runBlocking {
        val session = StdioSessionManager.createSession(
            command = "sh",
            args = listOf("-c", "printf 'done'"),
            ownerId = "tdd-user"
        )

        try
        {
            val start = System.currentTimeMillis()
            val output = StdioSessionManager.readOutput(session.sessionId, timeoutMs = 5_000L)
            val elapsed = System.currentTimeMillis() - start

            assertEquals("done", output)
            assertTrue(elapsed < 1_500L, "Expected prompt return after EOF, took ${elapsed}ms")
        }
        finally
        {
            StdioSessionManager.closeSession(session.sessionId)
        }
    }

    @Test
    fun `createSession captures stderr separately by default without flagging communication error`() = runBlocking {
        val script = """
            while IFS= read -r line; do
                printf 'out:%s' "${'$'}line"
                printf 'err:%s' "${'$'}line" >&2
            done
        """.trimIndent()

        val session = StdioSessionManager.createSession(
            command = "sh",
            args = listOf("-c", script),
            ownerId = "tdd-user",
            mergeStderr = false
        )

        try
        {
            val response = StdioSessionManager.sendInput(session.sessionId, "ping")

            assertEquals("out:ping", response.output, "stdout should remain isolated when mergeStderr = false")
            assertEquals("err:ping", response.error, "stderr should be captured in SessionResponse.error")
            assertEquals(false, response.isCommunicationError, "process stderr must not set isCommunicationError")
        }
        finally
        {
            StdioSessionManager.closeSession(session.sessionId)
        }
    }

    @Test
    fun `createSession merges stderr into stdout when mergeStderr is true`() = runBlocking {
        val script = """
            while IFS= read -r line; do
                printf 'out:%s ' "${'$'}line"
                printf 'err:%s' "${'$'}line" >&2
            done
        """.trimIndent()

        val session = StdioSessionManager.createSession(
            command = "sh",
            args = listOf("-c", script),
            ownerId = "tdd-user",
            mergeStderr = true
        )

        try
        {
            val response = StdioSessionManager.sendInput(session.sessionId, "ping")

            assertTrue(response.output.contains("out:ping"), "stdout should be present in merged output")
            assertTrue(response.output.contains("err:ping"), "stderr should be merged into output")
            assertEquals("", response.error, "error field should stay empty when mergeStderr = true")
            assertEquals(false, response.isCommunicationError)
        }
        finally
        {
            StdioSessionManager.closeSession(session.sessionId)
        }
    }

    @Test
    fun `sendInput marks missing session as communication error`() = runBlocking {
        val response = StdioSessionManager.sendInput("missing-session-id", "hello")

        assertEquals(false, response.isActive)
        assertEquals(true, response.isCommunicationError)
        assertTrue(response.error.isNotEmpty())
    }

    @Test
    fun `drainStderr returns accumulated startup stderr`() = runBlocking {
        val session = StdioSessionManager.createSession(
            command = "sh",
            args = listOf("-c", "printf 'boot-warn' >&2; cat"),
            ownerId = "tdd-user"
        )

        try
        {
            Thread.sleep(150L)
            val stderr = StdioSessionManager.drainStderr(session.sessionId)
            assertEquals("boot-warn", stderr)
            assertEquals("", StdioSessionManager.drainStderr(session.sessionId), "drainStderr should clear buffer")
        }
        finally
        {
            StdioSessionManager.closeSession(session.sessionId)
        }
    }

    @Test
    fun `sendInput respects appendNewline false for single-byte reads`() = runBlocking {
        // Read two single bytes sequentially and echo each immediately; if a newline were appended,
        // the second byte would be '\n' instead of 'z'.
        val script = """
            a=${'$'}(dd bs=1 count=1 2>/dev/null)
            printf '[%s]' "${'$'}a"
            b=${'$'}(dd bs=1 count=1 2>/dev/null)
            printf '[%s]' "${'$'}b"
        """.trimIndent()

        val session = StdioSessionManager.createSession(
            command = "sh",
            args = listOf("-c", script),
            ownerId = "tdd-user"
        )

        try
        {
            val first = StdioSessionManager.sendInput(session.sessionId, "y", appendNewline = false)
            assertEquals("[y]", first.output, "First single-byte read should return immediately")

            val second = StdioSessionManager.sendInput(session.sessionId, "z", appendNewline = false)
            assertEquals("[z]", second.output, "Second single-byte read should receive 'z', not an appended newline")
        }
        finally
        {
            StdioSessionManager.closeSession(session.sessionId)
        }
    }

    @Test
    fun `closeSession reaps descendant child processes and marks session inactive`() = runBlocking {
        val script = """
            sleep 60 &
            echo "${'$'}!"
            wait
        """.trimIndent()

        val session = StdioSessionManager.createSession(
            command = "sh",
            args = listOf("-c", script),
            ownerId = "tdd-user"
        )

        var childPid: Long? = null
        try
        {
            val output = StdioSessionManager.readOutput(session.sessionId, timeoutMs = 1_500L)
            childPid = output.trim().toLongOrNull()
            assertNotNull(childPid, "Expected child PID from session output, got: '$output'")
            assertTrue(ProcessHandle.of(childPid).map { it.isAlive }.orElse(false), "Child process should be alive before close")

            val parentHandle = session.process?.toHandle()
            val closed = StdioSessionManager.closeSession(session.sessionId)
            assertTrue(closed, "closeSession should return true")
            assertEquals(false, session.isActive, "Session should be marked inactive after close")
            assertEquals(null, StdioSessionManager.getSession(session.sessionId), "Closed session should be removed")

            val deadline = System.currentTimeMillis() + 2_000L
            while(System.currentTimeMillis() < deadline &&
                ProcessHandle.of(childPid).map { it.isAlive }.orElse(false))
            {
                Thread.sleep(50L)
            }

            assertEquals(false, parentHandle?.isAlive ?: false, "Parent process should be terminated")
            assertEquals(false, ProcessHandle.of(childPid).map { it.isAlive }.orElse(false), "Child descendant process should be reaped on close")
        }
        finally
        {
            StdioSessionManager.closeSession(session.sessionId)
            childPid?.let { pid ->
                ProcessHandle.of(pid).ifPresent { if(it.isAlive) it.destroyForcibly() }
            }
        }
    }

    @Test
    fun `PcpResponseParser routes and validates CLOSE with sessionId only`()
    {
        val parser = PcpResponseParser()
        val closeRequest = PcPRequest(
            stdioContextOptions = StdioContextOptions().apply {
                executionMode = StdioExecutionMode.CLOSE
                sessionId = "session_123"
            }
        )

        assertEquals(Transport.Stdio, parser.determineTransport(closeRequest))
        val valid = parser.validatePcpRequest(closeRequest)
        assertTrue(valid.isValid, "CLOSE request with sessionId should be valid: ${valid.errors}")

        val missingSession = PcPRequest(
            stdioContextOptions = StdioContextOptions().apply {
                executionMode = StdioExecutionMode.CLOSE
                command = "sh"
            }
        )
        assertFalse(parser.validatePcpRequest(missingSession).isValid, "CLOSE without sessionId must be invalid")
    }

    @Test
    fun `StdioExecutor CLOSE honors whitelist via session command and owner access control`() = runBlocking {
        val executor = StdioExecutor()
        val session = StdioSessionManager.createSession(
            command = "cat",
            args = emptyList(),
            ownerId = "alice"
        )

        try
        {
            // Different user denied when session access control is enabled
            val wrongOwnerCtx = PcpContext().apply {
                enableSessionAccessControl = true
                currentUserId = "bob"
            }
            val closeReq = PcPRequest(
                stdioContextOptions = StdioContextOptions().apply {
                    executionMode = StdioExecutionMode.CLOSE
                    sessionId = session.sessionId
                }
            )

            val deniedResult = executor.execute(closeReq, wrongOwnerCtx)
            assertFalse(deniedResult.success, "Wrong owner must not close another user's session")
            assertNotNull(StdioSessionManager.getSession(session.sessionId), "Session should still be active")

            // Whitelist context matching session.command ('cat') allows CLOSE without specifying command in request
            val whitelistCtx = PcpContext().apply {
                enableSessionAccessControl = true
                currentUserId = "alice"
                addStdioOption(StdioContextOptions().apply {
                    command = "cat"
                    permissions = mutableListOf(Permissions.Execute)
                })
            }

            val closedResult = executor.execute(closeReq, whitelistCtx)
            assertTrue(closedResult.success, "Owner with whitelisted session command should close session: ${closedResult.error}")
            assertNull(StdioSessionManager.getSession(session.sessionId))
        }
        finally
        {
            StdioSessionManager.closeSession(session.sessionId)
        }
    }

    @Test
    fun `StdioExecutor CONNECT enforces allowShellInput and prevents policy escalation`() = runBlocking {
        val executor = StdioExecutor()
        val session = StdioSessionManager.createSession(
            command = "cat",
            args = emptyList(),
            ownerId = "user1"
        )

        try
        {
            // Default allowShellInput = false rejects shell metacharacters
            val strictReq = PcPRequest(
                stdioContextOptions = StdioContextOptions().apply {
                    command = "cat"
                    executionMode = StdioExecutionMode.CONNECT
                    sessionId = session.sessionId
                    args = mutableListOf("echo a; echo b")
                }
            )
            val strictRes = executor.execute(strictReq, PcpContext().apply { currentUserId = "user1" })
            assertFalse(strictRes.success, "CONNECT should reject injection when allowShellInput = false")
            assertTrue(strictRes.error?.contains("injection", ignoreCase = true) == true)

            // allowShellInput = true on request succeeds when no context whitelist policy is active
            val shellReq = PcPRequest(
                stdioContextOptions = StdioContextOptions().apply {
                    command = "cat"
                    executionMode = StdioExecutionMode.CONNECT
                    sessionId = session.sessionId
                    allowShellInput = true
                    args = mutableListOf("echo a; echo b")
                }
            )
            val shellRes = executor.execute(shellReq, PcpContext().apply { currentUserId = "user1" })
            assertTrue(shellRes.success, "CONNECT should allow shell metacharacters when allowShellInput = true: ${shellRes.error}")
            assertTrue(shellRes.output.contains("echo a; echo b"))

            // When context whitelist specifies allowShellInput = false, request cannot escalate it to true
            val lockedCtx = PcpContext().apply {
                currentUserId = "user1"
                addStdioOption(StdioContextOptions().apply {
                    command = "cat"
                    allowShellInput = false
                    permissions = mutableListOf(Permissions.Execute)
                })
            }
            val escalatedRes = executor.execute(shellReq, lockedCtx)
            assertFalse(escalatedRes.success, "Request must not escalate allowShellInput over context policy")
        }
        finally
        {
            StdioSessionManager.closeSession(session.sessionId)
        }
    }

    @Test
    fun `StdioExecutor CONNECT supports rawInput and appendNewline false`() = runBlocking {
        val executor = StdioExecutor()
        val script = """
            ch=${'$'}(dd bs=1 count=1 2>/dev/null | od -An -tx1 | tr -d ' \n')
            printf 'hex:%s' "${'$'}ch"
        """.trimIndent()
        val session = StdioSessionManager.createSession(
            command = "sh",
            args = listOf("-c", script),
            ownerId = "user1"
        )

        try
        {
            val req = PcPRequest(
                stdioContextOptions = StdioContextOptions().apply {
                    command = "sh"
                    executionMode = StdioExecutionMode.CONNECT
                    sessionId = session.sessionId
                    rawInput = true
                    appendNewline = false
                    args = mutableListOf("\u001b")
                }
            )
            val res = executor.execute(req, PcpContext().apply { currentUserId = "user1" })
            assertTrue(res.success, "rawInput CONNECT should succeed: ${res.error}")
            assertEquals("hex:1b", res.output, "ESC byte (0x1b) must be transmitted intact without newline")
        }
        finally
        {
            StdioSessionManager.closeSession(session.sessionId)
        }
    }

    @Test
    fun `StdioExecutor CONNECT records stderr as ERROR entry in persistent buffer`() = runBlocking {
        val executor = StdioExecutor()
        val script = """
            while IFS= read -r line; do
                printf 'OUT:%s' "${'$'}line"
                printf 'ERR:%s' "${'$'}line" >&2
            done
        """.trimIndent()
        val session = StdioSessionManager.createSession(
            command = "sh",
            args = listOf("-c", script),
            ownerId = "user1",
            mergeStderr = false
        )

        try
        {
            val ctx = PcpContext().apply { currentUserId = "user1" }
            val connectReq = PcPRequest(
                stdioContextOptions = StdioContextOptions().apply {
                    command = "sh"
                    executionMode = StdioExecutionMode.CONNECT
                    sessionId = session.sessionId
                    bufferPersistence = true
                    args = mutableListOf("hello")
                }
            )
            val connectRes = executor.execute(connectReq, ctx)
            assertTrue(connectRes.success, "CONNECT should succeed: ${connectRes.error}")
            assertTrue(connectRes.output.contains("ERR:hello"))
            assertTrue(connectRes.output.contains("OUT:hello"))

            val replayReq = PcPRequest(
                stdioContextOptions = StdioContextOptions().apply {
                    command = "sh"
                    executionMode = StdioExecutionMode.BUFFER_REPLAY
                    bufferId = session.bufferId
                }
            )
            val replayRes = executor.execute(replayReq, ctx)
            assertTrue(replayRes.success, "BUFFER_REPLAY should succeed: ${replayRes.error}")
            assertTrue(replayRes.output.contains("!! ERR:hello"), "Buffer replay should contain ERROR entry")
        }
        finally
        {
            StdioSessionManager.closeSession(session.sessionId)
        }
    }

    @Test
    fun `StdioExecutor ONE_SHOT still blocks injection even when allowShellInput is true`() = runBlocking {
        val executor = StdioExecutor()
        val req = PcPRequest(
            stdioContextOptions = StdioContextOptions().apply {
                command = "echo"
                args = mutableListOf("hi; whoami")
                executionMode = StdioExecutionMode.ONE_SHOT
                allowShellInput = true
            }
        )

        val res = executor.execute(req, PcpContext())
        assertFalse(res.success, "Initial ONE_SHOT spawn must still block injection patterns")
        assertTrue(res.error?.contains("injection", ignoreCase = true) == true)
    }

    @Test
    fun `StdioExecutor ONE_SHOT timeout reaps descendant child processes`() = runBlocking {
        val pidFile = java.io.File.createTempFile("tpipe_child_pid_", ".txt")
        val scriptFile = java.io.File.createTempFile("tpipe_timeout_tree_", ".sh")
        var childPid: Long? = null

        try
        {
            scriptFile.writeText(
                """
                #!/bin/sh
                sleep 60 &
                echo "${'$'}!" > "${pidFile.absolutePath}"
                wait
                """.trimIndent()
            )
            scriptFile.setExecutable(true)

            val executor = StdioExecutor()
            val req = PcPRequest(
                stdioContextOptions = StdioContextOptions().apply {
                    command = scriptFile.absolutePath
                    executionMode = StdioExecutionMode.ONE_SHOT
                    timeoutMs = 600L
                    permissions = mutableListOf(Permissions.Execute)
                }
            )

            val res = executor.execute(req, PcpContext())
            assertFalse(res.success, "Timed-out command should return failure")
            assertTrue(res.error?.contains("timed out", ignoreCase = true) == true)

            childPid = pidFile.readText().trim().toLongOrNull()
            assertNotNull(childPid, "Expected script to record child PID")

            val deadline = System.currentTimeMillis() + 2_000L
            while(System.currentTimeMillis() < deadline &&
                ProcessHandle.of(childPid).map { it.isAlive }.orElse(false))
            {
                Thread.sleep(50L)
            }

            assertEquals(false, ProcessHandle.of(childPid).map { it.isAlive }.orElse(false), "ONE_SHOT timeout must reap descendant child processes")
        }
        finally
        {
            childPid?.let { pid ->
                ProcessHandle.of(pid).ifPresent { if(it.isAlive) it.destroyForcibly() }
            }
            scriptFile.delete()
            pidFile.delete()
        }
    }
}
