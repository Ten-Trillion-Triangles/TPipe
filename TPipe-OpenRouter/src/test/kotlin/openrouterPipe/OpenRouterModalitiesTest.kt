package openrouterPipe

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Verifies [OpenRouterPipe.setModalities] forwards requested output modalities into the
 * serialized OpenRouter chat-completions payload while leaving them omitted by default.
 */
class OpenRouterModalitiesTest
{
    private fun buildRequestJson(pipe: OpenRouterPipe, prompt: String): String
    {
        val method = OpenRouterPipe::class.java.getDeclaredMethod("buildChatRequestJson", String::class.java)
        method.isAccessible = true
        return method.invoke(pipe, prompt) as String
    }

    @Test
    fun `setModalities emits modalities field in OpenRouter request JSON`()
    {
        val pipe = OpenRouterPipe().apply {
            setModel("openai/gpt-4o-mini")
            setModalities(listOf("text", "image"))
        }

        val json = buildRequestJson(pipe, "hi")
        assertTrue(json.contains("\"modalities\""), "Expected modalities key in request JSON: $json")
        assertTrue(json.contains("\"image\""), "Expected image modality in request JSON: $json")
    }

    @Test
    fun `modalities is omitted when unset`()
    {
        val pipe = OpenRouterPipe().apply {
            setModel("openai/gpt-4o-mini")
        }

        val json = buildRequestJson(pipe, "hi")
        assertFalse(json.contains("\"modalities\""), "Did not expect modalities key when unset: $json")
    }
}
