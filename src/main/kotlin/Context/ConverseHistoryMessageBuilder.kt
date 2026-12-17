package com.TTT.Context

import com.TTT.Pipe.MultimodalContent

/**
 * Provider-agnostic chat turn emitted by [ConverseHistoryMessageBuilder].
 *
 * @property role Normalized wire role (`"user"` or `"assistant"`).
 * @property text Turn text payload.
 */
data class WireChatMessage(
    val role: String,
    val text: String
)


/**
 * Converts a TPipe [ConverseHistory] plus the current turn's user prompt into an ordered
 * sequence of [WireChatMessage] entries suitable for multi-turn LLM APIs.
 *
 * Prefix-stability invariant: consecutive entries that map to the same wire role are separated
 * by inserting a deterministic bridge message rather than merging backward, so earlier messages
 * remain byte-for-byte identical across turns and preserve KV prompt caches.
 */
object ConverseHistoryMessageBuilder
{
    private const val CONTINUATION_USER_BRIDGE = "Continue."
    private const val ACKNOWLEDGED_ASSISTANT_BRIDGE = "Acknowledged."
    private const val BEGIN_USER_BRIDGE = "Begin task."

    /**
     * Maps a [ConverseRole] to `"assistant"` or `"user"`.
     *
     * @param role Internal TPipe conversation role.
     * @return `"assistant"` for model-authored roles, `"user"` for all user/harness/tool roles.
     */
    fun mapRoleToWire(role: ConverseRole): String = when(role)
    {
        ConverseRole.assistant,
        ConverseRole.agent -> "assistant"
        else -> "user"
    }

    /**
     * Returns true when [content] carries non-empty structured [ConverseHistory].
     *
     * @param content Multimodal content passed into a provider pipe.
     * @return True if `content.context.converseHistory.history` has at least one entry.
     */
    fun hasStructuredHistory(content: MultimodalContent): Boolean =
        content.context.converseHistory.history.isNotEmpty()

    /**
     * Builds an ordered list of [WireChatMessage] entries from [history] followed by [currentUserPrompt].
     *
     * @param history Chronological conversation history.
     * @param currentUserPrompt Current turn prompt appended as the final `"user"` message when non-blank.
     * @param strictAlternation When true, guarantees strict `user`/`assistant` alternation starting on `"user"`.
     * @return Ordered list of [WireChatMessage] entries.
     */
    fun buildMultiTurnMessages(
        history: ConverseHistory,
        currentUserPrompt: String,
        strictAlternation: Boolean = true
    ): List<WireChatMessage>
    {
        val messages = mutableListOf<WireChatMessage>()

        for(entry in history.history)
        {
            val text = entry.content.text
            if(text.isBlank()) continue

            val role = mapRoleToWire(entry.role)
            if(strictAlternation)
            {
                if(messages.isEmpty() && role == "assistant")
                {
                    messages.add(WireChatMessage(role = "user", text = BEGIN_USER_BRIDGE))
                }

                else if(messages.isNotEmpty() && messages.last().role == role)
                {
                    val bridge = if(role == "assistant")
                    {
                        WireChatMessage(role = "user", text = CONTINUATION_USER_BRIDGE)
                    }

                    else
                    {
                        WireChatMessage(role = "assistant", text = ACKNOWLEDGED_ASSISTANT_BRIDGE)
                    }

                    messages.add(bridge)
                }
            }

            messages.add(WireChatMessage(role = role, text = text))
        }

        if(currentUserPrompt.isNotBlank())
        {
            if(strictAlternation && messages.isNotEmpty() && messages.last().role == "user")
            {
                messages.add(WireChatMessage(role = "assistant", text = ACKNOWLEDGED_ASSISTANT_BRIDGE))
            }

            messages.add(WireChatMessage(role = "user", text = currentUserPrompt))
        }

        return messages
    }
}
