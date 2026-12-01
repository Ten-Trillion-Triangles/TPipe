package genericOpenAIPipe.access

import genericOpenAIPipe.api.OpenAIResponsesWirePolicy

/**
 * Supplies request authentication and endpoint-specific transport behavior to
 * [genericOpenAIPipe.GenericOpenAIPipe]. Access profiles are transient runtime
 * collaborators and are never part of serialized pipe configuration.
 */
interface GenericOpenAIAccessProfile
{
    /** Safe name used for diagnostics and trace metadata. */
    val profileName: String

    /** Optional policy for the OpenAI Responses serializer and wire transport. */
    val responsesWirePolicy: OpenAIResponsesWirePolicy?

    /** Builds authentication and profile headers for one request. */
    suspend fun headersForRequest(method: String, url: String, body: ByteArray): Map<String, String>

    /** Returns true when one bounded retry may be attempted after an unauthorized response. */
    suspend fun recoverUnauthorized(): Boolean

    /**
     * Recovers auth for a request using [observedHeaders]. The default preserves
     * compatibility for profiles that do not need to inspect the old credential.
     */
    suspend fun recoverUnauthorized(observedHeaders: Map<String, String>): Boolean = recoverUnauthorized()
}
