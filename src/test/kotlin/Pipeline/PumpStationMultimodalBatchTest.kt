package com.TTT.Pipeline

import com.TTT.Context.ConverseData
import com.TTT.Context.ConverseHistory
import com.TTT.Context.ConverseRole
import com.TTT.Enums.PumpStationHistoryTransport
import com.TTT.Pipe.BinaryContent
import com.TTT.Pipe.MultimodalContent
import com.TTT.Util.serializeConverseHistory
import org.junit.Test
import java.util.Base64
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Tests that parallel PumpStation async path batches preserve binary attachments
 * across drained entries and that [serializeConverseHistory] never leaks raw
 * binary bytes into text prompts or conversation history JSON.
 */
class PumpStationMultimodalBatchTest
{
    @Test
    fun testDrainPreservesScreenshotWhenLaterPathInBatchIsTextOnly()
    {
        val station = buildTestStation().setAsyncPathsAppendToTurnHistory(true)
        val pngBytes = byteArrayOf(10, 20, 30, 40)

        station.pendingAsyncResultsInternal.trySend(
            PendingTurnEntry(
                seq = 1L,
                turnIndex = 0,
                pathName = "browser.screenshot",
                agentName = null,
                source = "asyncPath",
                result = MultimodalContent(
                    text = "captured screenshot",
                    binaryContent = mutableListOf(BinaryContent.Bytes(pngBytes, "image/png", "shot.png"))
                )
            )
        )
        station.pendingAsyncResultsInternal.trySend(
            PendingTurnEntry(
                seq = 2L,
                turnIndex = 0,
                pathName = "bash.run",
                agentName = null,
                source = "asyncPath",
                result = MultimodalContent(text = "exit code 0")
            )
        )

        val merged = station.drainPendingAsyncResults()
        assertEquals(2, merged)

        val latest = station.taskState.latestContent
        assertNotNull(latest)
        assertEquals("exit code 0", latest.text)
        assertEquals(1, latest.binaryContent.size, "Screenshot from seq=1 must survive text-only seq=2")
        val latestBytes = latest.binaryContent[0] as BinaryContent.Bytes
        assertContentEquals(pngBytes, latestBytes.data)
        assertEquals("image/png", latestBytes.mimeType)

        val turnContent = station.buildTurnContent()
        assertEquals(1, turnContent.binaryContent.size)
        assertContentEquals(pngBytes, (turnContent.binaryContent[0] as BinaryContent.Bytes).data)
    }

    @Test
    fun testDrainAggregatesMultipleImagesInSeqOrderWithoutMutatingHistoryEntries()
    {
        val station = buildTestStation().setAsyncPathsAppendToTurnHistory(true)
        val imgA = byteArrayOf(1, 2, 3)
        val imgB = byteArrayOf(4, 5, 6)

        station.pendingAsyncResultsInternal.trySend(
            PendingTurnEntry(
                seq = 2L,
                turnIndex = 0,
                pathName = "shot.b",
                agentName = null,
                source = "asyncPath",
                result = MultimodalContent(
                    text = "second",
                    binaryContent = mutableListOf(BinaryContent.Bytes(imgB, "image/jpeg", "b.jpg"))
                )
            )
        )
        station.pendingAsyncResultsInternal.trySend(
            PendingTurnEntry(
                seq = 1L,
                turnIndex = 0,
                pathName = "shot.a",
                agentName = null,
                source = "asyncPath",
                result = MultimodalContent(
                    text = "first",
                    binaryContent = mutableListOf(BinaryContent.Bytes(imgA, "image/png", "a.png"))
                )
            )
        )

        val merged = station.drainPendingAsyncResults()
        assertEquals(2, merged)

        val latest = station.taskState.latestContent!!
        assertEquals(2, latest.binaryContent.size)
        assertContentEquals(imgA, (latest.binaryContent[0] as BinaryContent.Bytes).data)
        assertContentEquals(imgB, (latest.binaryContent[1] as BinaryContent.Bytes).data)

        // Mutating latestContent.binaryContent must not mutate history entries
        latest.binaryContent.clear()
        assertEquals(1, station.turnHistory.history[0].content.binaryContent.size)
        assertEquals(1, station.turnHistory.history[1].content.binaryContent.size)
    }

    @Test
    fun testSubsequentTextOnlyBatchDoesNotLeakPriorTurnImages()
    {
        val station = buildTestStation().setAsyncPathsAppendToTurnHistory(true)
        val oldPng = byteArrayOf(9, 8, 7)

        station.pendingAsyncResultsInternal.trySend(
            PendingTurnEntry(
                seq = 1L,
                turnIndex = 0,
                pathName = "browser.screenshot",
                agentName = null,
                source = "asyncPath",
                result = MultimodalContent(
                    text = "turn 0 shot",
                    binaryContent = mutableListOf(BinaryContent.Bytes(oldPng, "image/png"))
                )
            )
        )
        assertEquals(1, station.drainPendingAsyncResults())
        assertEquals(1, station.taskState.latestContent?.binaryContent?.size)

        station.pendingAsyncResultsInternal.trySend(
            PendingTurnEntry(
                seq = 2L,
                turnIndex = 1,
                pathName = "bash.run",
                agentName = null,
                source = "asyncPath",
                result = MultimodalContent(text = "turn 1 text only")
            )
        )
        assertEquals(1, station.drainPendingAsyncResults())
        assertTrue(
            station.taskState.latestContent?.binaryContent?.isEmpty() == true,
            "Prior turn images must not leak into a text-only batch"
        )
    }

    @Test
    fun testSerializeConverseHistoryAndBuildTurnContentStripBinaryFromTextWithoutMutatingHistory()
    {
        val rawBytes = byteArrayOf(11, 22, 33, 44, 55)
        val base64 = Base64.getEncoder().encodeToString(rawBytes)
        val history = ConverseHistory().apply {
            add(
                ConverseData(
                    role = ConverseRole.assistant,
                    content = MultimodalContent(
                        text = "screenshot captured",
                        binaryContent = mutableListOf(
                            BinaryContent.Bytes(rawBytes, "image/png", "screen.png"),
                            BinaryContent.Base64String(base64, "image/png", "b64.png")
                        )
                    )
                )
            )
        }

        val serialized = serializeConverseHistory(history)
        assertFalse(serialized.contains("\"binaryContent\""), "Serialized history JSON must omit binaryContent")
        assertFalse(serialized.contains(base64), "Serialized history JSON must not contain raw base64 payloads")
        assertTrue(serialized.contains("screenshot captured"))

        // In-memory history entry must remain completely intact
        assertEquals(2, history.history[0].content.binaryContent.size)

        for(transport in listOf(PumpStationHistoryTransport.TextOnly, PumpStationHistoryTransport.TextAndContext))
        {
            val station = buildTestStation()
                .setAsyncPathsAppendToTurnHistory(true)
                .setHistoryTransport(transport)
            station.pendingAsyncResultsInternal.trySend(
                PendingTurnEntry(
                    seq = 1L,
                    turnIndex = 0,
                    pathName = "browser.screenshot",
                    agentName = null,
                    source = "asyncPath",
                    result = MultimodalContent(
                        text = "shot ready",
                        binaryContent = mutableListOf(BinaryContent.Bytes(rawBytes, "image/png"))
                    )
                )
            )
            station.drainPendingAsyncResults()

            val turnContent = station.buildTurnContent()
            assertFalse(
                turnContent.text.contains("\"binaryContent\""),
                "buildTurnContent($transport) must not serialize binaryContent into prompt text"
            )
            assertEquals(1, turnContent.binaryContent.size, "buildTurnContent($transport) must still carry latest binaryContent")
            assertEquals(1, station.turnHistory.history[0].content.binaryContent.size)
        }
    }
}
