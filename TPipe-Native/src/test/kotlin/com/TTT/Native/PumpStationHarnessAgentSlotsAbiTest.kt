package com.TTT.Native

import com.TTT.Pipeline.PumpStation
import com.TTT.Pipeline.Pipeline
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger

class PumpStationHarnessAgentSlotsAbiTest
{
    @Test
    fun `slots json propagates failure to materialize a direct agent handle`()
    {
        assertTrue(TpipeNative.init(TpipeInitOptions(maxHandles = 1L)))
        try {
            val agent = Pipeline()
            val station = PumpStation().apply { addHarnessAgent(agent) }
            val stationHandle = HandleRegistry.allocate(HandleKind.PUMP_STATION, station)
            assertFalse(stationHandle.isNull)

            val bufferSize = intArrayOf(0)
            assertEquals(
                -6,
                NativeBridge.pumpStationGetAdditionalHarnessAgentSlotsJson(
                    stationHandle,
                    null,
                    bufferSize,
                ),
            )
            assertEquals(0, bufferSize[0])
            assertEquals(1, HandleRegistry.size())
            assertNull(HandleRegistry.findByTarget(agent))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `slots json does not strand handles when a later slot exceeds capacity`()
    {
        assertTrue(TpipeNative.init(TpipeInitOptions(maxHandles = 2L)))
        try {
            val firstAgent = Pipeline()
            val secondAgent = Pipeline()
            val station = PumpStation().apply {
                addHarnessAgent(firstAgent)
                addHarnessAgent(secondAgent)
            }

            val stationHandle = HandleRegistry.allocate(HandleKind.PUMP_STATION, station)
            assertFalse(stationHandle.isNull)
            assertEquals(1, HandleRegistry.size())

            val bufferSize = intArrayOf(0)
            assertEquals(
                -6,
                NativeBridge.pumpStationGetAdditionalHarnessAgentSlotsJson(
                    stationHandle,
                    null,
                    bufferSize,
                ),
            )

            assertEquals(0, bufferSize[0])
            assertEquals(1, HandleRegistry.size())
            assertNull(HandleRegistry.findByTarget(firstAgent))
            assertNull(HandleRegistry.findByTarget(secondAgent))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `slots json accepts a live handle with the sign bit set`()
    {
        assertTrue(TpipeNative.init(TpipeInitOptions(maxHandles = 2L)))
        val generationField = HandleRegistry::class.java.getDeclaredField("generation").apply {
            isAccessible = true
        }

        val generation = generationField.get(HandleRegistry) as AtomicInteger
        val originalGeneration = generation.get()
        try {
            generation.set(1 shl (TpipeHandle.GENERATION_BITS - 1))
            val agent = Pipeline()
            val station = PumpStation().apply { addHarnessAgent(agent) }
            val stationHandle = HandleRegistry.allocate(HandleKind.PUMP_STATION, station)
            assertTrue(stationHandle.raw < 0L)

            val bufferSize = intArrayOf(0)
            assertEquals(
                0,
                NativeBridge.pumpStationGetAdditionalHarnessAgentSlotsJson(
                    stationHandle,
                    null,
                    bufferSize,
                ),
            )
            val buffer = ByteArray(bufferSize[0])
            assertEquals(
                0,
                NativeBridge.pumpStationGetAdditionalHarnessAgentSlotsJson(
                    stationHandle,
                    buffer,
                    bufferSize,
                ),
            )

            val agentHandle = HandleRegistry.findByTarget(agent)!!.handle.raw
            assertTrue(agentHandle < 0L)
            val json = String(buffer, 0, bufferSize[0] - 1, Charsets.UTF_8)
            assertTrue(json.contains("\"agentHandle\":$agentHandle"), json)
        }

        finally {
            generation.set(originalGeneration)
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `slots json length failure does not strand newly materialized handles`()
    {
        assertTrue(TpipeNative.init(TpipeInitOptions(maxHandles = 2L, maxStringLength = 1L)))
        try {
            val agent = Pipeline()
            val station = PumpStation().apply { addHarnessAgent(agent) }
            val stationHandle = HandleRegistry.allocate(HandleKind.PUMP_STATION, station)
            assertFalse(stationHandle.isNull)
            assertEquals(1, HandleRegistry.size())

            val bufferSize = intArrayOf(123)
            assertEquals(
                -5,
                NativeBridge.pumpStationGetAdditionalHarnessAgentSlotsJson(
                    stationHandle,
                    null,
                    bufferSize,
                ),
            )

            assertEquals(0, bufferSize[0])
            assertEquals(1, HandleRegistry.size())
            assertNull(HandleRegistry.findByTarget(agent))
        }

        finally {
            TpipeNative.shutdown()
        }
    }
}
