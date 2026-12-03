package genericOpenAIPipe.api

import com.TTT.P2P.P2PError
import com.TTT.P2P.P2PException
import genericOpenAIPipe.GenericOpenAIPipe
import genericOpenAIPipe.access.GenericOpenAIAccessProfile
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger

class GenericOpenAIProfileParityTest
{
    @Test
    fun endpointProfileSupportsCommittedMainDefaultsAndLegacyMiniMaxRoute()
    {
        Assertions.assertEquals("/v1/messages", GenericOpenAIEndpointProfile.DEFAULT.anthropicMessagesPath)
        Assertions.assertEquals("/anthropic/v1/messages", GenericOpenAIEndpointProfile.miniMax().anthropicMessagesPath)
        Assertions.assertEquals("/v1/chat/completions", GenericOpenAIEndpointProfile.localV1().chatCompletionsPath)

        Assertions.assertThrows(IllegalArgumentException::class.java) {
            GenericOpenAIEndpointProfile(responsesPath = "https://other.example/responses")
        }
    }

    @Test
    fun endpointAndAccessProfilesAreAppliedToPipeRequestsAndUnauthorizedRecoveryIsBounded() = runBlocking<Unit>
    {
        val calls = AtomicInteger()
        val observedAuthorization = mutableListOf<String?>()
        val engine = MockEngine { request ->
            observedAuthorization += request.headers[HttpHeaders.Authorization]
            if(calls.incrementAndGet() == 1)
            {
                respond(
                    """{"error":{"message":"expired","type":"authentication_error","code":"invalid_api_key"}}""",
                    HttpStatusCode.Unauthorized,
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
            }

            else
            {
                respond(
                    content = """{"id":"ok","object":"chat.completion","created":1,"model":"mock","choices":[{"index":0,"message":{"role":"assistant","content":"ok"},"finish_reason":"stop"}],"usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
            }
        }

        var refreshed = false
        var recoveries = 0
        val profile = object : GenericOpenAIAccessProfile {
            override val profileName = "test-profile"
            override val responsesWirePolicy: OpenAIResponsesWirePolicy? = null

            override suspend fun headersForRequest(method: String, url: String, body: ByteArray): Map<String, String> =
                mapOf(HttpHeaders.Authorization to if(refreshed) "Bearer fresh" else "Bearer expired")

            override suspend fun recoverUnauthorized(): Boolean
            {
                recoveries++
                refreshed = true
                return true
            }
        }

        val pipe = GenericOpenAIPipe()
            .setBaseUrl("https://mock.local/v1")
            .setApiMode(ApiMode.OpenAI)
            .setAccessProfile(profile)
            .setEndpointProfile(GenericOpenAIEndpointProfile.localV1())
        pipe.setModel("mock-model")
        pipe.setStreamingEnabled(false)
        pipe.injectHttpClientForTest(HttpClient(engine))

        try
        {
            pipe.initForTest()
            Assertions.assertEquals("ok", pipe.generateTextForTest("hello"))
            Assertions.assertEquals(listOf("Bearer expired", "Bearer fresh"), observedAuthorization)
            Assertions.assertEquals(1, recoveries)
            Assertions.assertEquals(2, calls.get())
            Assertions.assertEquals("/v1/chat/completions", pipe.internalGetEndpointForTest())
        }

        finally
        {
            pipe.abortForTest()
        }
    }

    @Test
    fun accessProfileDoesNotRetryUnauthorizedWhenRecoveryDeclines() = runBlocking<Unit>
    {
        val calls = AtomicInteger()
        val engine = MockEngine {
            calls.incrementAndGet()
            respond(
                """{"error":{"message":"unauthorized","type":"authentication_error","code":"invalid_api_key"}}""",
                HttpStatusCode.Unauthorized,
                headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }

        val profile = object : GenericOpenAIAccessProfile {
            override val profileName = "no-recovery"
            override val responsesWirePolicy: OpenAIResponsesWirePolicy? = null
            override suspend fun headersForRequest(method: String, url: String, body: ByteArray) = mapOf("Authorization" to "Bearer invalid")
            override suspend fun recoverUnauthorized() = false
        }

        val pipe = GenericOpenAIPipe()
            .setBaseUrl("https://mock.local/v1")
            .setAccessProfile(profile)
        pipe.setModel("mock-model")
        pipe.setStreamingEnabled(false)
        pipe.injectHttpClientForTest(HttpClient(engine))

        try
        {
            pipe.initForTest()
            val thrown = runCatching { pipe.generateTextForTest("hello") }.exceptionOrNull()
            Assertions.assertTrue(thrown is P2PException)
            Assertions.assertEquals(P2PError.auth, (thrown as P2PException).errorType)
            Assertions.assertEquals(1, calls.get())
        }

        finally
        {
            pipe.abortForTest()
        }
    }
}
