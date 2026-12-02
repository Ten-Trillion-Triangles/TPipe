package genericOpenAIPipe

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream

class GenericOpenAIPipeAbiLifecycleTest
{
    @Test
    fun abiReleaseClosesAndJoinsThePipeOwnedHttpClient() = runBlocking<Unit>
    {
        val pipe = GenericOpenAIPipe().setApiKey("release-test-key")
        pipe.init()
        val client = requireNotNull(pipe.httpClientForTest())
        val clientJob = requireNotNull(client.coroutineContext[Job])

        invokeAbiReleaseCleanup(pipe)

        assertNull(pipe.httpClientForTest())
        assertTrue(clientJob.isCompleted, "ABI release waits until the owned client has terminated")
    }

    @Test
    fun abiReleaseCancelsAndJoinsActiveClientWork() = runBlocking<Unit>
    {
        val pipe = GenericOpenAIPipe().setApiKey("release-active-test-key")
        pipe.init()
        val client = requireNotNull(pipe.httpClientForTest())
        val clientJob = requireNotNull(client.coroutineContext[Job])
        val started = CompletableDeferred<Unit>()
        val activeWork = CoroutineScope(client.coroutineContext).launch {
            started.complete(Unit)
            awaitCancellation()
        }

        try
        {
            started.await()
            invokeAbiReleaseCleanup(pipe)

            assertTrue(activeWork.isCancelled)
            assertTrue(clientJob.isCompleted, "ABI release cancels active client work before joining")
        }

        finally
        {
            activeWork.cancel()
            activeWork.join()
        }
    }

    @Test
    fun abiReleaseClosesTheActiveDirectStreamingConnection()
    {
        val pipe = GenericOpenAIPipe()
        val connection = CloseTrackingStreamingConnection()
        val activeConnection = GenericOpenAIPipe::class.java.getDeclaredField("activeStreamingConnection").apply {
            isAccessible = true
        }

        activeConnection.set(pipe, connection)

        invokeAbiReleaseCleanup(pipe)

        assertEquals(1, connection.closeCount)
        assertNull(activeConnection.get(pipe))
    }

    @Test
    fun abiReleaseLeavesAnInjectedClientOwnedByItsCaller() = runBlocking<Unit>
    {
        val client = HttpClient(MockEngine { respond("ok", HttpStatusCode.OK) })
        val pipe = GenericOpenAIPipe().also { it.injectHttpClientForTest(client) }
        try
        {
            invokeAbiReleaseCleanup(pipe)

            assertSame(client, pipe.httpClientForTest())
            assertTrue(requireNotNull(client.coroutineContext[Job]).isActive)
        }

        finally
        {
            client.close()
            client.coroutineContext[Job]?.join()
        }
    }

    private fun invokeAbiReleaseCleanup(pipe: GenericOpenAIPipe)
    {
        pipe.javaClass.getDeclaredMethod("closeHttpClientForAbiRelease").apply {
            isAccessible = true
        }.invoke(pipe)
    }

    private class CloseTrackingStreamingConnection : HttpStreamingConnection
    {
        var closeCount = 0

        override val responseCode: Int = 200
        override val outputStream: OutputStream = ByteArrayOutputStream()
        override val inputStream = ByteArrayInputStream(ByteArray(0))

        override fun disconnect() = Unit
        override fun close() { closeCount++ }
    }
}
