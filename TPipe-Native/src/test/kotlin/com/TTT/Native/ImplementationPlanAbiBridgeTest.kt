package com.TTT.Native

import com.TTT.Pipeline.Manifold
import com.TTT.Pipeline.PumpStation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ImplementationPlanAbiBridgeTest
{
    @Test
    fun manifoldPlanBridgeNormalizesAndClearsNullableUtf8()
    {
        val handle = HandleRegistry.allocate(HandleKind.MANIFOLD, Manifold())
        try
        {
            assertEquals(0, NativeBridge.manifoldSetImplementationPlan(handle, "  plan α  ".toByteArray()))
            val size = intArrayOf(0)
            assertEquals(0, NativeBridge.manifoldGetImplementationPlan(handle, null, size))
            val output = ByteArray(size[0])
            assertEquals(0, NativeBridge.manifoldGetImplementationPlan(handle, output, intArrayOf(output.size)))
            assertEquals("plan α", output.toString(Charsets.UTF_8).trimEnd('\u0000'))

            assertEquals(0, NativeBridge.manifoldSetImplementationPlan(handle, null))
            assertEquals(-5, NativeBridge.manifoldGetImplementationPlan(handle, null, size))
            assertEquals(0, size[0])
        }

        finally
        {
            HandleRegistry.release(handle)
        }
    }

    @Test
    fun pumpStationPlanBridgeRetainsNullableUtf8Semantics()
    {
        val handle = HandleRegistry.allocate(HandleKind.PUMP_STATION, PumpStation())
        try
        {
            assertEquals(0, NativeBridge.pumpStationSetImplementationPlan(handle, "goal check".toByteArray()))
            val size = intArrayOf(0)
            assertEquals(0, NativeBridge.pumpStationGetImplementationPlan(handle, null, size))
            val output = ByteArray(size[0])
            assertEquals(0, NativeBridge.pumpStationGetImplementationPlan(handle, output, intArrayOf(output.size)))
            assertTrue(output.toString(Charsets.UTF_8).startsWith("goal check"))

            assertEquals(0, NativeBridge.pumpStationSetImplementationPlan(handle, null))
            assertEquals(-5, NativeBridge.pumpStationGetImplementationPlan(handle, null, size))
            assertEquals(0, size[0])
        }

        finally
        {
            HandleRegistry.release(handle)
        }
    }

    @Test
    fun planBridgeRejectsUnreadableOversizedValuesWithoutReplacingCurrentPlan()
    {
        assertFalse(TpipeNative.isInitialized(), "plan bridge test requires a clean native lifecycle")
        assertTrue(TpipeNative.init(TpipeInitOptions(maxStringLength = 4L)))

        val manifoldHandle = HandleRegistry.allocate(HandleKind.MANIFOLD, Manifold())
        val stationHandle = HandleRegistry.allocate(HandleKind.PUMP_STATION, PumpStation())
        try
        {
            assertEquals(0, NativeBridge.manifoldSetImplementationPlan(manifoldHandle, "keep".toByteArray()))
            assertEquals(-5, NativeBridge.manifoldSetImplementationPlan(manifoldHandle, "longer".toByteArray()))
            val manifoldSize = intArrayOf(0)
            assertEquals(0, NativeBridge.manifoldGetImplementationPlan(manifoldHandle, null, manifoldSize))
            val manifoldOutput = ByteArray(manifoldSize[0])
            assertEquals(
                0,
                NativeBridge.manifoldGetImplementationPlan(
                    manifoldHandle,
                    manifoldOutput,
                    intArrayOf(manifoldOutput.size)
                )
            )
            assertEquals("keep", manifoldOutput.toString(Charsets.UTF_8).trimEnd('\u0000'))

            assertEquals(0, NativeBridge.pumpStationSetImplementationPlan(stationHandle, "keep".toByteArray()))
            assertEquals(-5, NativeBridge.pumpStationSetImplementationPlan(stationHandle, "longer".toByteArray()))
            val stationSize = intArrayOf(0)
            assertEquals(0, NativeBridge.pumpStationGetImplementationPlan(stationHandle, null, stationSize))
            val stationOutput = ByteArray(stationSize[0])
            assertEquals(
                0,
                NativeBridge.pumpStationGetImplementationPlan(
                    stationHandle,
                    stationOutput,
                    intArrayOf(stationOutput.size)
                )
            )
            assertEquals("keep", stationOutput.toString(Charsets.UTF_8).trimEnd('\u0000'))
        }

        finally
        {
            HandleRegistry.release(manifoldHandle)
            HandleRegistry.release(stationHandle)
            TpipeNative.shutdown()
        }
    }
}
