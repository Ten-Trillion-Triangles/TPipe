package genericOpenAIPipe.api

/** Typed Responses API wire and transport policy for provider-specific backends. */
data class OpenAIResponsesWirePolicy(
    val emitMaxOutputTokens: Boolean = true,
    val emitSamplingParameters: Boolean = true,
    val emitUser: Boolean = true,
    val store: Boolean? = null,
    val include: List<String>? = null,
    val messageItemType: String? = null,
    val forceStreaming: Boolean = false,
    val emitEmptyToolsWhenNone: Boolean = false,
    val emptyToolChoice: String? = null,
    val emptyParallelToolCalls: Boolean? = null,
)
