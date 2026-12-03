package com.TTT.Pipeline

import com.TTT.P2P.KillSwitch
import com.TTT.P2P.P2PInterface
import com.TTT.Pipe.MultimodalContent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class SessionStreamingTestAgent(private val supportsRemoval: Boolean = true) : P2PInterface
{
    override var killSwitch: KillSwitch? = null
    private val callbacks = java.util.concurrent.CopyOnWriteArrayList<suspend (String) -> Unit>()

    override fun setStreamingCallbackRecursive(callback: suspend (String) -> Unit)
    {
        if(callbacks.none { it === callback }) callbacks.add(callback)
    }

    override fun removeStreamingCallbackRecursive(callback: suspend (String) -> Unit)
    {
        callbacks.removeIf { it === callback }
    }

    override fun supportsStreamingCallbackRemoval(): Boolean = supportsRemoval

    fun callbackCount(): Int = callbacks.size

    suspend fun emit(chunk: String)
    {
        callbacks.forEach { it(chunk) }
    }
}

class PumpStationSessionLifecycleTest
{
    @Test
    fun sessionAggregatesRootAndForegroundChildEventsWithMonotonicAttribution()
    {
        val root = PumpStation()
        val child = PumpStation()
        root.setRunIdForTest("session-root")
        child.setRunIdForTest("session-child")
        val session = root.openSession("session-events")
        try
        {
            root.emitEventInternal(
                HarnessStarted(runId = "session-root", turnIndex = 0, originalInput = MultimodalContent(text = "x"))
            )
            root.activateForegroundChild("research", child)
            child.emitEventInternal(HarnessResumed(runId = "session-child", turnIndex = 1))

            runBlocking {
                val first = session.updates.receive() as PumpStationSessionEventUpdate
                val second = session.updates.receive() as PumpStationSessionEventUpdate
                assertTrue(first.sequence < second.sequence)
                assertEquals(0, first.source.depth)
                assertEquals("session-root", first.source.runId)
                assertEquals(1, second.source.depth)
                assertEquals(listOf("research"), second.source.pathChain)
            }
        }

        finally
        {
            session.close()
        }
    }

    @Test
    fun nestedStreamingUpdatesAreDetachedWithoutRemovingDeveloperCallbacks()
    {
        val root = PumpStation()
        val child = PumpStation()
        val agent = SessionStreamingTestAgent()
        child.addPath(PathObject().apply {
            pathName = "browser"
            setInternalAgent(agent)
        })
        val developerChunks = mutableListOf<String>()
        val developerCallback: suspend (String) -> Unit = { developerChunks += it }
        child.setStreamingCallbackRecursive(developerCallback)
        root.activateForegroundChild("research", child)

        val session = root.openSession("session-streams")
        try
        {
            runBlocking {
                agent.emit("nested chunk")
                val update = session.updates.receive() as PumpStationSessionStreamUpdate
                assertEquals("nested chunk", update.chunk)
                assertEquals(1, update.source.depth)
                assertEquals(listOf("research"), update.source.pathChain)
            }
        }

        finally
        {
            session.close()
        }

        runBlocking { agent.emit("developer callback remains") }
        assertEquals(listOf("nested chunk", "developer callback remains"), developerChunks)
    }

    @Test
    fun sessionDoesNotInstallItsCallbackOnLegacyAgentsWithoutRemovalSupport()
    {
        val legacy = SessionStreamingTestAgent(supportsRemoval = false)
        val root = PumpStation()
        root.addPath(PathObject().apply {
            pathName = "legacy"
            setInternalAgent(legacy)
        })

        val session = root.openSession("legacy-session")
        try
        {
            assertEquals(0, legacy.callbackCount())
        }

        finally
        {
            session.close()
        }
    }

    @Test
    fun controlsBypassSessionExecutionMutexAndAbortCancelsTheBlockedRun()
    {
        runBlocking {
            val entered = CompletableDeferred<Unit>()
            val root = PumpStation()
                .setDispatchAgent(Pipeline())
                .setPreInitFunction { content, _ ->
                    entered.complete(Unit)
                    CompletableDeferred<Unit>().await()
                    content
                }

            val session = root.openSession("blocked-session")
            try
            {
                val execution = async { session.execute(MultimodalContent(text = "input")) }
                entered.await()

                session.steerNow("while blocked")
                assertEquals(
                    "while blocked",
                    root.steeringService.drainForBoundary(PumpStationPausePhase.BeforeExit).single().text
                )

                session.abort()
                execution.join()
                assertTrue(execution.isCancelled)
            }

            finally
            {
                session.close()
            }
        }
    }
}
