package genericOpenAIPipe

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class GenericOpenAIPipeMainParityContractTest
{
    @Test
    fun acceptsExactLoopbackHttpAndRejectsNonLoopbackOrSpoofedTargets()
    {
        listOf(
            "http://localhost:8080/v1",
            "http://127.0.0.1:8080/v1",
            "http://127.42.9.8:8080/v1",
            "http://[::1]:8080/v1",
        ).forEach { url ->
            assertEquals(url, GenericOpenAIPipe().setBaseUrl(url).baseUrlForTest())
        }

        listOf(
            "http://127.0.0.1.example.com/v1",
            "http://localhost.example.com/v1",
            "http://192.168.1.20:8080/v1",
            "https://user:password@example.com/v1",
            "https://example.com/v1?api_key=secret",
            "https://example.com/v1#fragment",
            "not a url",
        ).forEach { url ->
            assertThrows(IllegalArgumentException::class.java) {
                GenericOpenAIPipe().setBaseUrl(url)
            }
        }
    }

    @Test
    fun exactLoopbackEndpointMayInitializeWithoutApiKey() = runBlocking<Unit>
    {
        val pipe = GenericOpenAIPipe().setBaseUrl("http://127.0.0.1:8080/v1")
        try
        {
            pipe.initForTest()
        }

        finally
        {
            pipe.closeHttpClientForTest()
        }
    }

    @Test
    fun streamingTimeoutsRemainConfigurableAndValidatePositiveValues()
    {
        val pipe = GenericOpenAIPipe()

        assertSame(pipe, pipe.setStreamingTimeouts(7_000, 321_000))
        assertEquals(7_000, pipe.streamingConnectTimeoutForTest())
        assertEquals(321_000, pipe.streamingReadTimeoutForTest())
        assertThrows(IllegalArgumentException::class.java) {
            pipe.setStreamingTimeouts(0, 1)
        }

        assertThrows(IllegalArgumentException::class.java) {
            pipe.setStreamingTimeouts(1, 0)
        }
    }
}

private fun GenericOpenAIPipe.baseUrlForTest(): String =
    javaClass.getDeclaredField("baseUrl").let { field ->
        field.isAccessible = true
        field.get(this) as String
    }

private fun GenericOpenAIPipe.streamingConnectTimeoutForTest(): Int =
    javaClass.getDeclaredField("streamingConnectTimeoutMs").let { field ->
        field.isAccessible = true
        field.getInt(this)
    }

private fun GenericOpenAIPipe.streamingReadTimeoutForTest(): Int =
    javaClass.getDeclaredField("streamingReadTimeoutMs").let { field ->
        field.isAccessible = true
        field.getInt(this)
    }

private fun GenericOpenAIPipe.closeHttpClientForTest()
{
    javaClass.getDeclaredMethod("closeHttpClientForAbiRelease").apply {
        isAccessible = true
    }.invoke(this)
}
