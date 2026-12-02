package com.TTT.Pipeline

import com.TTT.P2P.KillSwitch
import com.TTT.P2P.P2PInterface
import com.TTT.Pipe.DummyPipe
import com.TTT.Pipe.MultimodalContent
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PumpStationStreamingCallbackLifecycleTest
{
    @Test
    fun callbacksReachPathOwnedAgentsAndRemovalKeepsUnrelatedRegistration()
    {
        runBlocking {
            val pipe = DummyPipe()
            val pipeline = Pipeline().apply { add(pipe) }
            val path = PathObject().apply {
                pathName = "owned"
                setInternalAgent(pipeline)
            }

            val station = PumpStation()
            station.addPath(path)
            val retainedChunks = mutableListOf<String>()
            val sessionChunks = mutableListOf<String>()
            val retained: suspend (String) -> Unit = { retainedChunks.add(it) }
            val sessionOwned: suspend (String) -> Unit = { sessionChunks.add(it) }

            station.setStreamingCallbackRecursive(retained)
            station.setStreamingCallbackRecursive(sessionOwned)
            pipe.obtainStreamingCallbackManager().emitToAll("before-remove")
            station.removeStreamingCallbackRecursive(sessionOwned)
            pipe.obtainStreamingCallbackManager().emitToAll("after-remove")

            assertEquals(listOf("before-remove", "after-remove"), retainedChunks)
            assertEquals(listOf("before-remove"), sessionChunks)
        }
    }

    @Test
    fun callbacksRegisteredBeforeForegroundActivationArePropagatedAndRemovable()
    {
        runBlocking {
            val childPipe = DummyPipe()
            val childPipeline = Pipeline().apply { add(childPipe) }
            val child = PumpStation().setDispatchAgent(childPipeline)
            val root = PumpStation()
            val chunks = mutableListOf<String>()
            val callback: suspend (String) -> Unit = { chunks.add(it) }

            root.setStreamingCallbackRecursive(callback)
            root.activateForegroundChild("child", child)
            childPipe.obtainStreamingCallbackManager().emitToAll("attached")
            root.removeStreamingCallbackRecursive(callback)
            childPipe.obtainStreamingCallbackManager().emitToAll("detached")

            assertEquals(listOf("attached"), chunks)
        }
    }

    @Test
    fun additiveEventObserversDoNotReplaceOrClearTheLegacyObserver()
    {
        val station = PumpStation()
        val legacyEvents = mutableListOf<PumpStationEvent>()
        val firstEvents = mutableListOf<PumpStationEvent>()
        val secondEvents = mutableListOf<PumpStationEvent>()
        station.setEventObserver(legacyEvents::add)
        val first = station.addEventObserver(firstEvents::add)
        val second = station.addEventObserver(secondEvents::add)

        station.emitEventInternal(HarnessStarted("run", 0, originalInput = MultimodalContent(text = "one")))
        first.close()
        station.setEventObserver(null)
        station.emitEventInternal(HarnessStarted("run", 1, originalInput = MultimodalContent(text = "two")))
        second.close()
        station.emitEventInternal(HarnessStarted("run", 2, originalInput = MultimodalContent(text = "three")))

        assertEquals(1, legacyEvents.size)
        assertEquals(1, firstEvents.size)
        assertEquals(2, secondEvents.size)
    }

    @Test
    fun legacyP2pImplementationsDoNotClaimCallbackRemovalSupport()
    {
        val legacy = object : P2PInterface {
            override var killSwitch: KillSwitch? = null
        }

        assertFalse(legacy.supportsStreamingCallbackRemoval())
        assertTrue(Pipeline().supportsStreamingCallbackRemoval())
        assertTrue(PumpStation().supportsStreamingCallbackRemoval())
    }
}
