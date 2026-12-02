package com.TTT.Native

import genericOpenAIPipe.GenericOpenAIPipe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GenericOpenAIPipeShutdownAbiTest
{
    @Test
    fun `shutdown closes an owned provider client before invalidating its live handle`() = runBlocking<Unit> {
        assertTrue(TpipeNative.init(null))
        val handle = NativeBridge.createGenericOpenAIPipe()
        val pipe = TpipeNative.resolveHandle(handle, HandleKind.GENERIC_OPENAI_PIPE)!!.target as GenericOpenAIPipe
        pipe.setApiKey("shutdown-test-key").init()
        val clientJob = requireNotNull(pipe.httpClientForTest()?.coroutineContext?.get(Job))
        var shutdownCompleted = false

        try {
            shutdownCompleted = TpipeNative.shutdown()
            assertTrue(shutdownCompleted)
            assertTrue(clientJob.isCompleted, "shutdown must join the owned Ktor client before isolate teardown")
            assertNull(pipe.httpClientForTest())
            assertNull(HandleRegistry.lookup(handle))
        }

        finally {
            if(!shutdownCompleted)
            {
                if(HandleRegistry.lookup(handle) != null)
                {
                    NativeBridge.releaseGenericOpenAIPipe(handle)
                }

                TpipeNative.shutdown()
            }
        }
    }

    @Test
    fun `shutdown reports failure when owned client work exceeds the bounded close wait`() = runBlocking<Unit> {
        assertTrue(TpipeNative.init(null))
        val handle = NativeBridge.createGenericOpenAIPipe()
        val pipe = TpipeNative.resolveHandle(handle, HandleKind.GENERIC_OPENAI_PIPE)!!.target as GenericOpenAIPipe
        pipe.setApiKey("shutdown-timeout-test-key").init()
        val client = requireNotNull(pipe.httpClientForTest())
        val clientJob = requireNotNull(client.coroutineContext[Job])
        val workStarted = CompletableDeferred<Unit>()
        val allowWorkToFinish = CompletableDeferred<Unit>()
        val activeWork = CoroutineScope(client.coroutineContext).launch {
            workStarted.complete(Unit)
            withContext(NonCancellable) { allowWorkToFinish.await() }
        }

        var shutdownSucceeded: Boolean? = null
        var retrySucceeded: Boolean? = null

        try {
            workStarted.await()
            val shutdownResult = TpipeNative.shutdown()
            shutdownSucceeded = shutdownResult

            assertFalse(shutdownResult)
            assertFalse(TpipeNative.finalizeNative(), "finalization must remain blocked while cleanup is pending")
            assertNull(HandleRegistry.lookup(handle))
        }

        finally {
            allowWorkToFinish.complete(Unit)
            activeWork.join()
            clientJob.join()
            if(shutdownSucceeded == false)
            {
                retrySucceeded = TpipeNative.shutdown()
            }

            else if(shutdownSucceeded == null)
            {
                if(HandleRegistry.lookup(handle) != null)
                {
                    NativeBridge.releaseGenericOpenAIPipe(handle)
                }

                if(TpipeNative.isInitialized()) retrySucceeded = TpipeNative.shutdown()
            }
        }

        assertTrue(retrySucceeded == true, "shutdown should retry pending cleanup successfully")
        assertTrue(TpipeNative.init(null), "init is safe again after pending cleanup succeeds")
        assertTrue(TpipeNative.shutdown())
    }

    @Test
    fun `final release timeout retains provider resources for shutdown retry`() = runBlocking<Unit> {
        assertTrue(TpipeNative.init(null))
        val handle = NativeBridge.createGenericOpenAIPipe()
        val pipe = TpipeNative.resolveHandle(handle, HandleKind.GENERIC_OPENAI_PIPE)!!.target as GenericOpenAIPipe
        pipe.setApiKey("release-timeout-test-key").init()
        val client = requireNotNull(pipe.httpClientForTest())
        val clientJob = requireNotNull(client.coroutineContext[Job])
        val workStarted = CompletableDeferred<Unit>()
        val allowWorkToFinish = CompletableDeferred<Unit>()
        val activeWork = CoroutineScope(client.coroutineContext).launch {
            workStarted.complete(Unit)
            withContext(NonCancellable) { allowWorkToFinish.await() }
        }

        var releaseReturnedFailure = false
        var shutdownSucceeded = false

        try {
            workStarted.await()
            assertEquals(-1, NativeBridge.releaseGenericOpenAIPipe(handle))
            releaseReturnedFailure = true
            assertNull(HandleRegistry.lookup(handle))
            assertFalse(TpipeNative.finalizeNative(), "finalization must not discard a failed release's client")
        }

        finally {
            allowWorkToFinish.complete(Unit)
            activeWork.join()
            clientJob.join()
            if(!releaseReturnedFailure && HandleRegistry.lookup(handle) != null)
            {
                NativeBridge.releaseGenericOpenAIPipe(handle)
            }

            shutdownSucceeded = TpipeNative.shutdown()
        }

        assertTrue(shutdownSucceeded, "runtime shutdown retries resources retained by failed final release")
        assertTrue(TpipeNative.init(null))
        assertTrue(TpipeNative.shutdown())
    }
}
