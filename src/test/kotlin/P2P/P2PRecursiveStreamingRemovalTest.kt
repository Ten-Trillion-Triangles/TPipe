package com.TTT.P2P

import com.TTT.Pipeline.Pipeline
import com.TTT.Pipe.DummyPipe
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class P2PRecursiveStreamingRemovalTest
{
    @Test
    fun recursiveCallbackRemovalContractIsAvailableToSessionOwners()
    {
        val methodNames = P2PInterface::class.java.methods.map { it.name }.toSet()

        assertTrue("removeStreamingCallbackRecursive" in methodNames)
        assertTrue("supportsStreamingCallbackRemoval" in methodNames)
        assertTrue("clearStreamingCallbacksRecursive" in methodNames)
    }

    @Test
    fun removingOneCallbackPreservesOtherCallbacksAndStreamingUntilExplicitClear()
    {
        runBlocking {
            val pipe = DummyPipe()
            val pipeline = Pipeline().apply { add(pipe) }
            val retainedChunks = mutableListOf<String>()
            val removedChunks = mutableListOf<String>()
            val retained: suspend (String) -> Unit = { retainedChunks.add(it) }
            val removed: suspend (String) -> Unit = { removedChunks.add(it) }

            pipeline.setStreamingCallbackRecursive(retained)
            pipeline.setStreamingCallbackRecursive(removed)
            assertTrue(pipeline.supportsStreamingCallbackRemoval())

            pipeline.removeStreamingCallbackRecursive(removed)
            pipe.obtainStreamingCallbackManager().emitToAll("after-remove")

            assertEquals(listOf("after-remove"), retainedChunks)
            assertTrue(removedChunks.isEmpty())
            assertTrue(pipe.streamingEnabled, "removing one callback must not disable another")

            pipeline.clearStreamingCallbacksRecursive()
            pipe.obtainStreamingCallbackManager().emitToAll("after-clear")

            assertEquals(listOf("after-remove"), retainedChunks)
            assertTrue(removedChunks.isEmpty())
            assertTrue(!pipe.streamingEnabled, "explicit clear must disable streaming")
        }
    }
}
