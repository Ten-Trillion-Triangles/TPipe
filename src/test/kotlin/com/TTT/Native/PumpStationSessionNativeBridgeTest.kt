package com.TTT.Native

import com.TTT.Pipeline.PreInitCompleted
import com.TTT.Pipeline.PumpStation
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PumpStationSessionNativeBridgeTest
{
    private var stationHandle: TpipeHandle? = null
    private var sessionHandle: TpipeHandle? = null

    @AfterTest
    fun cleanup()
    {
        sessionHandle?.let { NativeBridge.pumpStationSessionRelease(it) }
        stationHandle?.let { HandleRegistry.release(it) }
        HandleRegistry.reset()
    }

    @Test
    fun sessionPollRetainsAnUpdateAcrossSizeQueriesAndShortBuffers()
    {
        val station = PumpStation()
        val stationValue = HandleRegistry.allocate(HandleKind.PUMP_STATION, station)
        stationHandle = stationValue

        val sessionRaw = NativeBridge.pumpStationSessionOpen(stationValue, "native-session".toByteArray())
        assertNotEquals(0L, sessionRaw)
        val sessionValue = TpipeHandle.fromRaw(sessionRaw)
        sessionHandle = sessionValue
        assertEquals(HandleKind.PUMP_STATION_SESSION, HandleRegistry.lookup(sessionValue)?.kind)

        station.emitEventInternal(PreInitCompleted(runId = "run-123", turnIndex = 4))

        val size = intArrayOf(0)
        assertEquals(0, NativeBridge.pumpStationSessionPollUpdateJson(sessionValue, null, size))
        assertTrue(size[0] > 1)

        val tooSmall = ByteArray(size[0] - 1)
        val shortCapacity = intArrayOf(tooSmall.size)
        assertEquals(-4, NativeBridge.pumpStationSessionPollUpdateJson(sessionValue, tooSmall, shortCapacity))
        assertEquals(size[0], shortCapacity[0])

        val output = ByteArray(size[0])
        val outputCapacity = intArrayOf(output.size)
        assertEquals(0, NativeBridge.pumpStationSessionPollUpdateJson(sessionValue, output, outputCapacity))
        val json = String(output, 0, output.indexOf(0), Charsets.UTF_8)
        val root = Json.parseToJsonElement(json).jsonObject
        assertEquals("native-session", root.getValue("sessionId").jsonPrimitive.content)
        assertEquals("run-123", root.getValue("source").jsonObject.getValue("runId").jsonPrimitive.content)
        assertEquals(
            "com.TTT.Pipeline.PreInitCompleted",
            root.getValue("event").jsonObject.getValue("type").jsonPrimitive.content,
        )

        val emptySize = intArrayOf(9)
        assertEquals(1, NativeBridge.pumpStationSessionPollUpdateJson(sessionValue, null, emptySize))
        assertEquals(0, emptySize[0])
    }

    @Test
    fun sessionReleaseDetachesAndInvalidatesItsHandle()
    {
        val stationValue = HandleRegistry.allocate(HandleKind.PUMP_STATION, PumpStation())
        stationHandle = stationValue
        val sessionRaw = NativeBridge.pumpStationSessionOpen(stationValue, null)
        assertNotEquals(0L, sessionRaw)
        val sessionValue = TpipeHandle.fromRaw(sessionRaw)
        sessionHandle = sessionValue

        assertEquals(0, NativeBridge.pumpStationSessionRelease(sessionValue))
        sessionHandle = null
        assertEquals(null, HandleRegistry.lookup(sessionValue))
        assertEquals(-2, NativeBridge.pumpStationSessionGetCurrentControlRouteJson(sessionValue, null, intArrayOf(0)))
    }

    @Test
    fun explicitEmptySessionIdIsNotReplacedWithGeneratedId()
    {
        val stationValue = HandleRegistry.allocate(HandleKind.PUMP_STATION, PumpStation())
        stationHandle = stationValue
        val sessionRaw = NativeBridge.pumpStationSessionOpen(stationValue, byteArrayOf())
        assertNotEquals(0L, sessionRaw)
        val sessionValue = TpipeHandle.fromRaw(sessionRaw)
        sessionHandle = sessionValue

        val size = intArrayOf(0)
        assertEquals(0, NativeBridge.pumpStationSessionGetId(sessionValue, null, size))
        assertEquals(1, size[0])
        val id = ByteArray(1)
        assertEquals(0, NativeBridge.pumpStationSessionGetId(sessionValue, id, intArrayOf(id.size)))
        assertEquals(0.toByte(), id[0])
    }

    @Test
    fun closedUpdateChannelIsDistinctFromAnEmptyOpenChannel()
    {
        val station = PumpStation()
        val stationValue = HandleRegistry.allocate(HandleKind.PUMP_STATION, station)
        stationHandle = stationValue
        val sessionRaw = NativeBridge.pumpStationSessionOpen(stationValue, null)
        assertNotEquals(0L, sessionRaw)
        val sessionValue = TpipeHandle.fromRaw(sessionRaw)
        sessionHandle = sessionValue

        assertEquals(1, NativeBridge.pumpStationSessionPollUpdateJson(sessionValue, null, intArrayOf(0)))
        station.emitEventInternal(PreInitCompleted(runId = "closed-with-buffered-update", turnIndex = 1))
        assertEquals(0, NativeBridge.pumpStationSessionClose(sessionValue))

        val size = intArrayOf(0)
        assertEquals(0, NativeBridge.pumpStationSessionPollUpdateJson(sessionValue, null, size))
        val output = ByteArray(size[0])
        assertEquals(0, NativeBridge.pumpStationSessionPollUpdateJson(sessionValue, output, intArrayOf(output.size)))
        assertTrue(String(output, 0, output.indexOf(0), Charsets.UTF_8).contains("closed-with-buffered-update"))
        assertEquals(2, NativeBridge.pumpStationSessionPollUpdateJson(sessionValue, null, intArrayOf(0)))
    }
}
