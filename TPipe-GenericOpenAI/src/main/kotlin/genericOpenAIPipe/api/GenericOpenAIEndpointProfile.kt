package genericOpenAIPipe.api

import kotlinx.serialization.Serializable
import java.net.URI

/** Endpoint paths selected by [genericOpenAIPipe.GenericOpenAIPipe] for each API mode. */
@Serializable
data class GenericOpenAIEndpointProfile(
    val chatCompletionsPath: String = "/chat/completions",
    val responsesPath: String = "/responses",
    val anthropicMessagesPath: String = "/v1/messages",
)
{
    init
    {
        validatePath("chatCompletionsPath", chatCompletionsPath)
        validatePath("responsesPath", responsesPath)
        validatePath("anthropicMessagesPath", anthropicMessagesPath)
    }

    private fun validatePath(name: String, path: String)
    {
        require(path.isNotBlank()) { "$name cannot be blank" }
        require(path.startsWith("/") && !path.startsWith("//")) { "$name must be an absolute path" }
        require(!path.contains('?') && !path.contains('#') && !path.contains("://")) {
            "$name must not contain a query, fragment, or host component"
        }
        val uri = runCatching { URI(path) }.getOrNull()
        require(uri != null && uri.scheme == null && uri.rawAuthority == null) {
            "$name must be a valid absolute path without a host component"
        }
    }

    companion object
    {
        /** Standard GenericOpenAI endpoint paths, including Anthropic `/v1/messages`. */
        val DEFAULT: GenericOpenAIEndpointProfile = GenericOpenAIEndpointProfile()

        /** Common local-server paths with a shared `/v1` prefix. */
        fun localV1(): GenericOpenAIEndpointProfile = GenericOpenAIEndpointProfile(
            chatCompletionsPath = "/v1/chat/completions",
            responsesPath = "/v1/responses",
            anthropicMessagesPath = "/v1/messages",
        )

        /** Legacy MiniMax Anthropic-compatible route. */
        fun miniMax(): GenericOpenAIEndpointProfile = DEFAULT.copy(
            anthropicMessagesPath = "/anthropic/v1/messages",
        )
    }
}
