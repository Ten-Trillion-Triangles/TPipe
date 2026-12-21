package com.TTT.PipeContextProtocol

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.BufferedWriter
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStreamWriter
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharsetDecoder
import java.nio.charset.CodingErrorAction
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Represents a persistent stdio session.
 */
@Serializable
data class StdioSession(
    val sessionId: String,
    @kotlinx.serialization.Transient val process: Process? = null,
    val command: String,
    val args: List<String>,
    val workingDirectory: String?,
    val createdAt: Long,
    val bufferId: String,
    val ownerId: String,
    var isActive: Boolean = true
)

/**
 * Response from session communication.
 *
 * @property output Decoded stdout (or merged stdout+stderr when `mergeStderr = true`).
 * @property error Captured stderr output when `mergeStderr = false`, or the transport error message when [isCommunicationError] is true.
 * @property isActive Whether the underlying session process is still alive.
 * @property isCommunicationError True when the session could not be communicated with (missing session, closed stream, or I/O failure), distinguishing transport errors from normal process stderr output.
 */
@Serializable
data class SessionResponse(
    val output: String,
    val error: String,
    val isActive: Boolean,
    val isCommunicationError: Boolean = false
)

/**
 * Result of session operations.
 */
@Serializable
data class SessionResult(
    val sessionId: String,
    val response: String,
    val isSessionActive: Boolean,
    val bufferId: String
)

/**
 * Non-blocking chunked UTF-8 reader that drains currently available bytes from an [InputStream]
 * without waiting for line terminators, preserving partial multi-byte UTF-8 sequences across reads.
 */
private class ChunkedStreamDecoder(private val inputStream: InputStream)
{
    private val decoder: CharsetDecoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPLACE)
        .onUnmappableCharacter(CodingErrorAction.REPLACE)
    private val chunkBuffer = ByteArray(4096)
    private var carryover = ByteArray(0)

    /**
     * Read and decode all bytes currently available without blocking.
     *
     * @param endOfInput When true, flush any trailing incomplete bytes (e.g., after process exit).
     */
    @Synchronized
    fun readAvailable(endOfInput: Boolean = false): String
    {
        val availableNow = try
        {
            inputStream.available()
        }
        catch(_: Exception)
        {
            0
        }

        if(availableNow <= 0 && carryover.isEmpty() && !endOfInput)
        {
            return ""
        }

        val batch = ByteArrayOutputStream()
        if(carryover.isNotEmpty())
        {
            batch.write(carryover)
            carryover = ByteArray(0)
        }

        try
        {
            while(true)
            {
                val avail = inputStream.available()
                if(avail <= 0)
                {
                    break
                }

                val toRead = minOf(avail, chunkBuffer.size)
                val read = inputStream.read(chunkBuffer, 0, toRead)
                if(read <= 0)
                {
                    break
                }

                batch.write(chunkBuffer, 0, read)
            }
        }
        catch(_: Exception)
        {
            // Stream closed or broken pipe; decode whatever was already collected
        }

        val bytes = batch.toByteArray()
        if(bytes.isEmpty() && !endOfInput)
        {
            return ""
        }

        val inBuffer = ByteBuffer.wrap(bytes)
        val outBuffer = CharBuffer.allocate(maxOf(bytes.size, 16))
        val output = StringBuilder()

        while(true)
        {
            outBuffer.clear()
            val result = decoder.decode(inBuffer, outBuffer, endOfInput)
            outBuffer.flip()
            output.append(outBuffer)

            if(result.isOverflow)
            {
                continue
            }

            break
        }

        if(endOfInput)
        {
            while(true)
            {
                outBuffer.clear()
                val flushResult = decoder.flush(outBuffer)
                outBuffer.flip()
                output.append(outBuffer)

                if(flushResult.isOverflow)
                {
                    continue
                }

                break
            }

            carryover = ByteArray(0)
        }
        else if(inBuffer.hasRemaining())
        {
            carryover = ByteArray(inBuffer.remaining())
            inBuffer.get(carryover)
        }

        return output.toString()
    }

    /**
     * Close the underlying input stream.
     */
    fun close()
    {
        inputStream.close()
    }
}

/**
 * Manages persistent stdio sessions for long-form communication.
 * Handles session lifecycle, buffer management, and cleanup.
 */
object StdioSessionManager
{
    private const val MAX_STDERR_CHARS = 1_048_576
    private const val STDERR_JOIN_TIMEOUT_MS = 100L

    private val activeSessions = ConcurrentHashMap<String, StdioSession>()
    private val sessionReaders = ConcurrentHashMap<String, ChunkedStreamDecoder>()
    private val sessionWriters = ConcurrentHashMap<String, BufferedWriter>()
    private val sessionStderrBuffers = ConcurrentHashMap<String, StringBuilder>()
    private val sessionStderrThreads = ConcurrentHashMap<String, Thread>()
    private val sessionMergeStderr = ConcurrentHashMap<String, Boolean>()
    
    /**
     * Create a new persistent session.
     *
     * @param command Executable to launch.
     * @param args Command-line arguments.
     * @param ownerId Owning user ID for session access control.
     * @param workingDir Optional working directory.
     * @param mergeStderr When true, merge stderr into stdout via [ProcessBuilder.redirectErrorStream]. When false, capture stderr on a background daemon thread.
     */
    suspend fun createSession(
        command: String, 
        args: List<String>, 
        ownerId: String,
        workingDir: String? = null,
        mergeStderr: Boolean = false
    ): StdioSession = withContext(Dispatchers.IO)
    {
        val sessionId = generateSessionId()
        val bufferId = "buffer_$sessionId"
        
        // Always check resource limits before creating session (hard enforced)
        val securityManager = CommandSecurityManager()
        val resourceCheck = securityManager.checkResourceLimits(sessionId)
        if(!resourceCheck.isValid)
        {
            throw SecurityException("Resource limit exceeded: ${resourceCheck.warnings.joinToString(", ")}")
        }
        
        try
        {
            val processBuilder = ProcessBuilder(listOf(command) + args)
            workingDir?.let { processBuilder.directory(java.io.File(it)) }
            if(mergeStderr)
            {
                processBuilder.redirectErrorStream(true)
            }
            
            val process = processBuilder.start()
            
            val reader = ChunkedStreamDecoder(process.inputStream)
            val writer = BufferedWriter(OutputStreamWriter(process.outputStream, Charsets.UTF_8))
            
            sessionReaders[sessionId] = reader
            sessionWriters[sessionId] = writer
            sessionMergeStderr[sessionId] = mergeStderr

            if(!mergeStderr)
            {
                val stderrBuffer = StringBuilder()
                sessionStderrBuffers[sessionId] = stderrBuffer
                val stderrThread = startStderrReader(sessionId, process.errorStream, stderrBuffer)
                sessionStderrThreads[sessionId] = stderrThread
            }
            
            val session = StdioSession(
                sessionId = sessionId,
                process = process,
                command = command,
                args = args,
                workingDirectory = workingDir,
                createdAt = System.currentTimeMillis(),
                bufferId = bufferId,
                ownerId = ownerId,
                isActive = true
            )
            
            activeSessions[sessionId] = session
            session
        }
        catch(e: Exception)
        {
            throw RuntimeException("Failed to create session: ${e.message}", e)
        }
    }
    
    /**
     * Get existing session by ID.
     */
    fun getSession(sessionId: String): StdioSession?
    {
        return activeSessions[sessionId]
    }
    
    /**
     * Get all active sessions.
     */
    fun getActiveSessions(): Collection<StdioSession>
    {
        return activeSessions.values.filter { it.isActive }
    }
    
    /**
     * Send input to session and get response.
     *
     * @param sessionId Target session ID.
     * @param input Text or raw control sequence to write to stdin.
     * @param appendNewline When true, append a platform newline after [input]. Set false for single-character confirmations or raw control bytes.
     */
    suspend fun sendInput(
        sessionId: String,
        input: String,
        appendNewline: Boolean = true
    ): SessionResponse = withContext(Dispatchers.IO)
    {
        val session = activeSessions[sessionId]
            ?: return@withContext SessionResponse("", "Session not found", false, isCommunicationError = true)
        
        val writer = sessionWriters[sessionId]
            ?: return@withContext SessionResponse("", "Session writer not available", false, isCommunicationError = true)
        
        val reader = sessionReaders[sessionId]
            ?: return@withContext SessionResponse("", "Session reader not available", false, isCommunicationError = true)
        
        try
        {
            // Send input
            writer.write(input)
            if(appendNewline)
            {
                writer.newLine()
            }

            writer.flush()
            
            // Read response with timeout and a short settle window so slow stdio hosts can finish writing
            // their protocol payload after any startup or debug noise.
            val output = StringBuilder()
            val timeoutMs = 30_000L
            val initialWaitMs = 5_000L
            val settleWindowMs = 250L
            val settlePollMs = 50L
            val startTime = System.currentTimeMillis()
            var sawOutput = false
            var settledAt: Long? = null

            while(System.currentTimeMillis() - startTime < timeoutMs)
            {
                val chunk = reader.readAvailable(endOfInput = false)
                if(chunk.isNotEmpty())
                {
                    output.append(chunk)
                    sawOutput = true
                    settledAt = null
                }
                else if(session.process?.isAlive == false)
                {
                    val remaining = reader.readAvailable(endOfInput = true)
                    if(remaining.isNotEmpty())
                    {
                        output.append(remaining)
                    }

                    break
                }
                else if(sawOutput)
                {
                    val settledAtValue = settledAt
                    if(settledAtValue == null)
                    {
                        settledAt = System.currentTimeMillis()
                    }
                    else if(System.currentTimeMillis() - settledAtValue >= settleWindowMs)
                    {
                        break
                    }
                }
                else if(System.currentTimeMillis() - startTime >= initialWaitMs)
                {
                    break
                }

                Thread.sleep(settlePollMs)
            }
            
            val stderr = drainStderr(sessionId)
            
            SessionResponse(
                output = output.toString(),
                error = stderr,
                isActive = session.process?.isAlive ?: false,
                isCommunicationError = false
            )
        }
        catch(e: Exception)
        {
            SessionResponse("", "Communication error: ${e.message}", false, isCommunicationError = true)
        }
    }

    /**
     * Drain and clear any stderr output captured by the session's background stderr reader.
     * Returns an empty string when `mergeStderr` is enabled or no stderr has been emitted.
     */
    fun drainStderr(sessionId: String): String
    {
        if(sessionMergeStderr[sessionId] == true)
        {
            return ""
        }

        val session = activeSessions[sessionId]
        val stderrThread = sessionStderrThreads[sessionId]
        if(session?.process?.isAlive == false && stderrThread != null && stderrThread.isAlive)
        {
            try
            {
                stderrThread.join(STDERR_JOIN_TIMEOUT_MS)
            }
            catch(_: InterruptedException)
            {
                Thread.currentThread().interrupt()
            }
        }

        val buffer = sessionStderrBuffers[sessionId] ?: return ""
        synchronized(buffer)
        {
            if(buffer.isEmpty())
            {
                return ""
            }

            val drained = buffer.toString()
            buffer.setLength(0)
            return drained
        }
    }
    
    /**
     * Read output from session with timeout.
     */
    suspend fun readOutput(sessionId: String, timeoutMs: Long = 5000): String = withContext(Dispatchers.IO)
    {
        val session = activeSessions[sessionId]
        val reader = sessionReaders[sessionId] ?: return@withContext ""
        
        try
        {
            val output = StringBuilder()
            val startTime = System.currentTimeMillis()
            
            while(System.currentTimeMillis() - startTime < timeoutMs)
            {
                val chunk = reader.readAvailable(endOfInput = false)
                if(chunk.isNotEmpty())
                {
                    output.append(chunk)
                }
                else if(session?.process?.isAlive == false)
                {
                    val remaining = reader.readAvailable(endOfInput = true)
                    if(remaining.isNotEmpty())
                    {
                        output.append(remaining)
                    }

                    break
                }
                else
                {
                    Thread.sleep(50)
                }
            }
            
            output.toString()
        }
        catch(e: Exception)
        {
            "Error reading output: ${e.message}"
        }
    }
    
    /**
     * Terminate a process and all of its descendants bottom-up.
     * Attempts graceful [Process.destroy] / [ProcessHandle.destroy] first, waits up to [graceMs],
     * and then calls [Process.destroyForcibly] / [ProcessHandle.destroyForcibly] on any survivors.
     *
     * @param process Root process whose tree should be reaped.
     * @param graceMs Milliseconds to wait for graceful termination before escalating to forced termination.
     */
    fun destroyProcessTree(process: Process, graceMs: Long = 500L)
    {
        val trackedHandles = LinkedHashMap<Long, ProcessHandle>()
        val initialDescendants = snapshotDescendants(process)
        initialDescendants.forEach { trackedHandles[it.pid()] = it }

        // Graceful shutdown: deepest descendants first, then root process
        initialDescendants.forEach { handle ->
            runCatching {
                if(handle.isAlive)
                {
                    handle.destroy()
                }
            }
        }

        runCatching {
            if(process.isAlive)
            {
                process.destroy()
            }
        }

        val graceDeadline = System.currentTimeMillis() + graceMs
        while(System.currentTimeMillis() < graceDeadline)
        {
            if(!process.isAlive && trackedHandles.values.none { runCatching { it.isAlive }.getOrDefault(false) })
            {
                return
            }

            Thread.sleep(25L)
        }

        // Re-snapshot descendants in case a child spawned another process during SIGTERM
        val refreshedDescendants = snapshotDescendants(process)
        refreshedDescendants.forEach { trackedHandles[it.pid()] = it }

        trackedHandles.values.toList().asReversed().forEach { handle ->
            runCatching {
                if(handle.isAlive)
                {
                    handle.destroyForcibly()
                }
            }
        }

        runCatching {
            if(process.isAlive)
            {
                process.destroyForcibly()
            }
        }

        val forceDeadline = System.currentTimeMillis() + 5_000L
        runCatching {
            val remaining = (forceDeadline - System.currentTimeMillis()).coerceAtLeast(1L)
            process.waitFor(remaining, TimeUnit.MILLISECONDS)
        }

        trackedHandles.values.forEach { handle ->
            val remaining = forceDeadline - System.currentTimeMillis()
            if(remaining > 0L)
            {
                runCatching {
                    if(handle.isAlive)
                    {
                        handle.onExit().get(remaining, TimeUnit.MILLISECONDS)
                    }
                }
            }
        }
    }

    /**
     * Close session and cleanup resources, reaping any descendant child processes.
     */
    fun closeSession(sessionId: String): Boolean
    {
        val session = activeSessions[sessionId] ?: return false
        val stderrThread = sessionStderrThreads[sessionId]
        var succeeded = true

        try
        {
            // Close streams first so blocked readers/writers release promptly
            runCatching { sessionWriters[sessionId]?.close() }
            runCatching { sessionReaders[sessionId]?.close() }
            runCatching { session.process?.errorStream?.close() }

            // Reap root process and any descendant children
            session.process?.let { process ->
                destroyProcessTree(process)
            }

            // Wait briefly for the stderr daemon reader thread to exit
            if(stderrThread != null && stderrThread.isAlive)
            {
                runCatching { stderrThread.join(200L) }
            }
        }
        catch(_: Exception)
        {
            succeeded = false
        }
        finally
        {
            session.isActive = false
            activeSessions.remove(sessionId)
            sessionReaders.remove(sessionId)
            sessionWriters.remove(sessionId)
            sessionStderrBuffers.remove(sessionId)
            sessionStderrThreads.remove(sessionId)
            sessionMergeStderr.remove(sessionId)
        }

        return succeeded
    }

    private fun snapshotDescendants(process: Process): List<ProcessHandle>
    {
        return runCatching {
            process.toHandle().descendants().use { stream ->
                stream.toList().asReversed()
            }
        }.getOrDefault(emptyList())
    }
    
    /**
     * List all active session IDs.
     */
    fun listActiveSessions(): List<String>
    {
        return activeSessions.keys.toList()
    }

    /**
     * Start a daemon thread that continuously drains stderr into a bounded buffer.
     */
    private fun startStderrReader(
        sessionId: String,
        errorStream: InputStream,
        buffer: StringBuilder
    ): Thread
    {
        return Thread {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)
            val byteBuffer = ByteArray(4096)
            var carryover = ByteArray(0)

            try
            {
                while(true)
                {
                    val read = errorStream.read(byteBuffer)
                    if(read == -1)
                    {
                        break
                    }

                    val combined = if(carryover.isEmpty())
                    {
                        ByteBuffer.wrap(byteBuffer, 0, read)
                    }
                    else
                    {
                        val merged = ByteArray(carryover.size + read)
                        System.arraycopy(carryover, 0, merged, 0, carryover.size)
                        System.arraycopy(byteBuffer, 0, merged, carryover.size, read)
                        carryover = ByteArray(0)
                        ByteBuffer.wrap(merged)
                    }

                    val decoded = decodeBytes(decoder, combined, endOfInput = false)
                    if(combined.hasRemaining())
                    {
                        carryover = ByteArray(combined.remaining())
                        combined.get(carryover)
                    }

                    if(decoded.isNotEmpty())
                    {
                        appendStderrBounded(buffer, decoded)
                    }
                }

                if(carryover.isNotEmpty())
                {
                    val trailing = decodeBytes(decoder, ByteBuffer.wrap(carryover), endOfInput = true)
                    if(trailing.isNotEmpty())
                    {
                        appendStderrBounded(buffer, trailing)
                    }
                }
            }
            catch(_: Exception)
            {
                // Stream closed during session shutdown
            }
        }.apply {
            name = "stdio-stderr-$sessionId"
            isDaemon = true
            start()
        }
    }

    private fun decodeBytes(decoder: CharsetDecoder, inBuffer: ByteBuffer, endOfInput: Boolean): String
    {
        val outBuffer = CharBuffer.allocate(maxOf(inBuffer.remaining(), 16))
        val result = StringBuilder()

        while(true)
        {
            outBuffer.clear()
            val status = decoder.decode(inBuffer, outBuffer, endOfInput)
            outBuffer.flip()
            result.append(outBuffer)

            if(status.isOverflow)
            {
                continue
            }

            break
        }

        if(endOfInput)
        {
            while(true)
            {
                outBuffer.clear()
                val status = decoder.flush(outBuffer)
                outBuffer.flip()
                result.append(outBuffer)

                if(status.isOverflow)
                {
                    continue
                }

                break
            }
        }

        return result.toString()
    }

    private fun appendStderrBounded(buffer: StringBuilder, text: String)
    {
        synchronized(buffer)
        {
            buffer.append(text)
            if(buffer.length > MAX_STDERR_CHARS)
            {
                buffer.delete(0, buffer.length - MAX_STDERR_CHARS)
            }
        }
    }
    
    /**
     * Generate unique session ID.
     */
    private fun generateSessionId(): String
    {
        return "session_${System.currentTimeMillis()}_${(1000..9999).random()}"
    }
}
