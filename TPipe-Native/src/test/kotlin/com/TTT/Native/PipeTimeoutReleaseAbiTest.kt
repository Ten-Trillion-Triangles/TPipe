package com.TTT.Native

import com.TTT.Pipe.Pipe
import com.TTT.Pipe.PipeTimeoutManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.ConcurrentMap

class PipeTimeoutReleaseAbiTest
{
    @Test
    fun `releasing final pipe deep-copy alias clears its native timeout ownership`()
    {
        assumeTrue(TpipeAbiFeature.PIPE)
        assertTrue(TpipeNative.init(null))

        var trackedPipe: Pipe? = null
        try {
            val source = NativeBridge.createPipe()
            assertFalse(source.isNull)
            val pipe = HandleRegistry.lookup(source)!!.target as Pipe
            trackedPipe = pipe

            val alias = NativeBridge.utilityDeepCopyHandle(source)
            assertEquals(source.raw, alias.raw, "JVM deepCopy of the non-data Pipe must preserve alias identity")
            assertSame(pipe, HandleRegistry.lookup(alias)?.target)

            PipeTimeoutManager.startTracking(pipe, 60_000L)
            val timers = timeoutTimers()
            assertNotNull(timers[pipe], "the source pipe should own an active timeout")

            assertEquals(0, NativeBridge.releasePipe(alias))
            assertNotNull(timers[pipe], "releasing one retained alias must not tear down the source timeout")

            assertEquals(0, NativeBridge.releasePipe(source))
            assertNull(timers[pipe], "final C-handle release must clear the pipe's timer")
            assertFalse(PipeTimeoutManager.isTimeout(pipe))
        }

        finally {
            trackedPipe?.let(PipeTimeoutManager::stopTracking)
            TpipeNative.shutdown()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun timeoutTimers(): ConcurrentMap<Pipe, kotlinx.coroutines.Job> =
        PipeTimeoutManager::class.java.getDeclaredField("timers").apply { isAccessible = true }
            .get(PipeTimeoutManager) as ConcurrentMap<Pipe, kotlinx.coroutines.Job>
}
