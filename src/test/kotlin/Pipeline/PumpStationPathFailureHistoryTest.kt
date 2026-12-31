package com.TTT.Pipeline

import com.TTT.Pipe.MultimodalContent
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PumpStationPathFailureHistoryTest
{
    @Test
    fun `invokePathInternal returns structured Harness Notice when a path throws a plain exception`()
    {
        val station = buildTestStation()
        val events = mutableListOf<PumpStationEvent>()
        station.setEventObserver(events::add)

        val failingPath = PathObject().apply {
            pathName = "shell_exec"
            pathDescription = "Run shell"
            setExecutionFunction { _, _, _, _ ->
                throw IllegalStateException("boom while running command")
            }
        }
        station.addPath(failingPath)

        val rawInput = """{"command":["git","status"]}"""
        val output = runBlocking {
            station.invokePathInternal(failingPath, MultimodalContent(text = rawInput))
        }

        val failedEvent = events.filterIsInstance<PathFailed>().singleOrNull()
        assertNotNull(failedEvent)
        assertEquals("boom while running command", failedEvent.errorMessage)
        assertEquals(PumpStationError.PathExecutionException, station.getTaskState().lastError)
        assertTrue(output.text.contains("[Harness Notice]"), "Expected Harness Notice, got: ${output.text}")
        assertTrue(output.text.contains("shell_exec"), "Expected pathName in error output, got: ${output.text}")
        assertTrue(output.text.contains("boom while running command"), "Expected exception message, got: ${output.text}")
        assertTrue(output.text.trim() != rawInput, "Output must not silently echo raw input JSON")
    }

    @Test
    fun `invokePathInternal preserves PathExecutionStructuredException metadata and non-retryable guidance`()
    {
        val station = buildTestStation()
        val events = mutableListOf<PumpStationEvent>()
        station.setEventObserver(events::add)

        val deniedPath = PathObject().apply {
            pathName = "shell_exec"
            pathDescription = "Run shell"
            setExecutionFunction { _, _, _, _ ->
                throw PathExecutionStructuredException(
                    PathStructuredError(
                        code = "HOST_POLICY_DENIED",
                        message = "Host permission denied for process.exec",
                        pathName = "shell_exec",
                        retryable = false
                    )
                )
            }
        }
        station.addPath(deniedPath)

        val output = runBlocking {
            station.invokePathInternal(deniedPath, MultimodalContent(text = """{"command":["git","log"]}"""))
        }

        val failedEvent = events.filterIsInstance<PathFailed>().singleOrNull()
        assertNotNull(failedEvent)
        assertEquals("Host permission denied for process.exec", failedEvent.errorMessage)
        assertTrue(output.text.contains("HOST_POLICY_DENIED"), "Expected error code in output: ${output.text}")
        assertTrue(output.text.contains("Host permission denied for process.exec"), "Expected clean message: ${output.text}")
        assertTrue(output.text.contains("Do not retry", ignoreCase = true), "Expected non-retryable guidance: ${output.text}")
    }
}
