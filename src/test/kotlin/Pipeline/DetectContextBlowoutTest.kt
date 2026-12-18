package com.TTT.Pipeline

import com.TTT.Context.ConverseData
import com.TTT.Context.ConverseRole
import com.TTT.Pipe.MultimodalContent
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DetectContextBlowoutTest
{
    @Test
    fun testBlowoutStashesOversizedContent()
    {
        val station = PumpStation()
        station.setBlowoutThreshold(0.0)  // Always trigger
        station.failurePolicy.stashOversizedOutputs = true
        station.getTaskState().latestContent = MultimodalContent(text = "x".repeat(100_000))

        runBlocking {
            val triggered = station.detectAndHandleContextBlowout(PumpStationPhase.Judge)
            assertTrue(triggered)
        }

        val manifest = station.getStashManifest()
        assertEquals(1, manifest.size)
        assertEquals(StashReason.TokenOverflow, manifest[0].reason)
    }

    @Test
    fun testBlowoutDoesNotTriggerBelowThreshold()
    {
        val station = PumpStation()
        station.setBlowoutThreshold(0.99)  // Very high; never triggered
        station.getTaskState().latestContent = MultimodalContent(text = "small")

        runBlocking {
            val triggered = station.detectAndHandleContextBlowout(PumpStationPhase.Judge)
            assertEquals(false, triggered)
        }
    }

    @Test
    fun testBlowoutDoesNotStashSmallToolOutputWhenHistoryDrivesPressure()
    {
        val station = PumpStation()
        station.setBlowoutThreshold(0.5)
        station.failurePolicy.stashOversizedOutputs = true
        // Seed >200 KB into turnHistory (exceeds 50% of default 400 KB budget)
        station.turnHistory.history.add(
            ConverseData(
                role = ConverseRole.user,
                content = MultimodalContent(text = "h".repeat(300_000))
            )
        )

        val smallOutput = MultimodalContent(text = "git status: clean")
        val asyncResult = station.stashAsyncPathOutputIfNeeded(smallOutput, "git_repo", 1)
        assertEquals("git status: clean", asyncResult.text)
        assertTrue(station.getStashManifest().isEmpty())

        station.getTaskState().latestContent = MultimodalContent(text = "git status: clean")
        station.getTaskState().selectedPathName = "git_repo"
        runBlocking {
            val triggered = station.detectAndHandleContextBlowout(PumpStationPhase.PathExecution)
            assertTrue(triggered)
        }

        assertEquals("git status: clean", station.getTaskState().latestContent?.text)
        assertTrue(station.getStashManifest().isEmpty())
    }

    @Test
    fun testBlowoutDoesNotRestashAlreadyStashedPlaceholder()
    {
        val station = PumpStation()
        station.setBlowoutThreshold(0.0)
        station.failurePolicy.stashOversizedOutputs = true
        val alreadyStashed = MultimodalContent(text = "[Stashed: stash-1 — " + "x".repeat(3_000) + "]").apply {
            metadata["stashId"] = "stash-1"
        }

        val asyncResult = station.stashAsyncPathOutputIfNeeded(alreadyStashed, "git_repo", 1)
        assertEquals(alreadyStashed.text, asyncResult.text)
        assertTrue(station.getStashManifest().isEmpty())

        station.getTaskState().latestContent = alreadyStashed
        runBlocking {
            val triggered = station.detectAndHandleContextBlowout(PumpStationPhase.PathExecution)
            assertTrue(triggered)
        }

        assertTrue(station.getStashManifest().isEmpty())
    }
}
