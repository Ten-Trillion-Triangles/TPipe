package com.TTT.Pipeline

import org.junit.Test
import kotlin.test.assertTrue

class PumpStationNextBoundaryApiTest
{
    @Test
    fun immediateControlAndNextBoundaryServiceContractsArePresent()
    {
        val stationMethods = PumpStation::class.java.methods.map { it.name }.toSet()
        val steeringMethods = PumpStationSteeringService::class.java.methods.map { it.name }.toSet()
        val interruptMethods = PumpStationInterruptService::class.java.methods.map { it.name }.toSet()

        assertTrue("steerNow" in stationMethods)
        assertTrue("interruptNow" in stationMethods)
        assertTrue("enqueueNextBoundary" in steeringMethods)
        assertTrue("enqueueNextBoundary" in interruptMethods)
    }
}
