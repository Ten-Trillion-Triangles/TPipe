package genericOpenAIPipe.api

import genericOpenAIPipe.env.OpenAIResponsesInputPart
import genericOpenAIPipe.env.OpenAIResponsesMessageItem
import genericOpenAIPipe.env.OpenAIResponsesRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GenericOpenAIDataClassCompatibilityTest
{
    @Test
    fun requestSerializationOptionsRetainsOldJvmDescriptorsAndCopiesNewPolicy()
    {
        val type = RequestSerializationOptions::class.java
        val legacyConstructor = type.getDeclaredConstructor(Map::class.java)
        val legacyDefaultConstructor = type.getDeclaredConstructor(
            Map::class.java,
            Int::class.javaPrimitiveType,
            Class.forName("kotlin.jvm.internal.DefaultConstructorMarker"),
        )
        val legacyCopy = type.getDeclaredMethod("copy", Map::class.java)
        val legacyCopyDefault = type.getDeclaredMethod(
            "copy\$default",
            type,
            Map::class.java,
            Int::class.javaPrimitiveType,
            Any::class.java,
        )

        assertTrue(RequestSerializationOptions::class.isData)
        assertTrue(java.lang.reflect.Modifier.isPublic(legacyConstructor.modifiers))
        assertTrue(legacyDefaultConstructor.isSynthetic)
        assertTrue(java.lang.reflect.Modifier.isPublic(legacyCopy.modifiers))
        assertTrue(legacyCopyDefault.isSynthetic)

        val policy = OpenAIResponsesWirePolicy(forceStreaming = true)
        val options = RequestSerializationOptions(mapOf("legacy" to true), policy)
        assertEquals(policy, options.copy().responsesPolicy)
        assertEquals(policy, legacyCopy.invoke(options, options.metadata).let {
            (it as RequestSerializationOptions).responsesPolicy
        })
    }

    @Test
    fun responsesModelsRetainLegacyConstructorCopyDescriptorsAndDataClassReflection()
    {
        val itemType = OpenAIResponsesMessageItem::class.java
        val contentType = List::class.java
        val itemLegacyConstructor = itemType.getDeclaredConstructor(String::class.java, contentType)
        val itemLegacyCopy = itemType.getDeclaredMethod("copy", String::class.java, contentType)
        val itemLegacyCopyDefault = itemType.getDeclaredMethod(
            "copy\$default",
            itemType,
            String::class.java,
            contentType,
            Int::class.javaPrimitiveType,
            Any::class.java,
        )
        val requestType = OpenAIResponsesRequest::class.java
        val requestLegacyConstructor = requestType.getDeclaredConstructor(
            String::class.java,
            contentType,
            String::class.java,
            Int::class.javaObjectType,
            Double::class.javaObjectType,
            Double::class.javaObjectType,
            Boolean::class.javaPrimitiveType,
            contentType,
            String::class.java,
            Boolean::class.javaObjectType,
            Class.forName("genericOpenAIPipe.env.OpenAIResponsesTextConfig"),
            Class.forName("genericOpenAIPipe.env.OpenAIResponsesReasoning"),
            String::class.java,
            Class.forName("genericOpenAIPipe.env.PromptCacheOptions"),
        )
        val requestLegacyCopy = requestType.getDeclaredMethod(
            "copy",
            String::class.java,
            contentType,
            String::class.java,
            Int::class.javaObjectType,
            Double::class.javaObjectType,
            Double::class.javaObjectType,
            Boolean::class.javaPrimitiveType,
            contentType,
            String::class.java,
            Boolean::class.javaObjectType,
            Class.forName("genericOpenAIPipe.env.OpenAIResponsesTextConfig"),
            Class.forName("genericOpenAIPipe.env.OpenAIResponsesReasoning"),
            String::class.java,
            Class.forName("genericOpenAIPipe.env.PromptCacheOptions"),
        )
        val requestLegacyCopyDefault = requestType.getDeclaredMethod(
            "copy\$default",
            requestType,
            String::class.java,
            contentType,
            String::class.java,
            Int::class.javaObjectType,
            Double::class.javaObjectType,
            Double::class.javaObjectType,
            Boolean::class.javaPrimitiveType,
            contentType,
            String::class.java,
            Boolean::class.javaObjectType,
            Class.forName("genericOpenAIPipe.env.OpenAIResponsesTextConfig"),
            Class.forName("genericOpenAIPipe.env.OpenAIResponsesReasoning"),
            String::class.java,
            Class.forName("genericOpenAIPipe.env.PromptCacheOptions"),
            Int::class.javaPrimitiveType,
            Any::class.java,
        )

        assertTrue(OpenAIResponsesMessageItem::class.isData)
        assertTrue(OpenAIResponsesRequest::class.isData)
        assertTrue(java.lang.reflect.Modifier.isPublic(itemLegacyConstructor.modifiers))
        assertTrue(java.lang.reflect.Modifier.isPublic(itemLegacyCopy.modifiers))
        assertTrue(itemLegacyCopyDefault.isSynthetic)
        assertTrue(java.lang.reflect.Modifier.isPublic(requestLegacyConstructor.modifiers))
        assertTrue(java.lang.reflect.Modifier.isPublic(requestLegacyCopy.modifiers))
        assertTrue(requestLegacyCopyDefault.isSynthetic)

        val oldContent = listOf<OpenAIResponsesInputPart>(OpenAIResponsesInputPart.InputTextPart("old"))
        val oldItem = itemLegacyConstructor.newInstance("user", oldContent) as OpenAIResponsesMessageItem
        assertEquals("user", oldItem.role)
        assertEquals(oldContent, oldItem.copy().content)

        val request = OpenAIResponsesRequest(
            model = "model",
            input = listOf(oldItem),
            store = false,
            include = listOf("reasoning"),
            serviceTier = "flex",
        )
        assertEquals(false, request.copy().store)
        assertEquals("flex", request.copy(stream = true).serviceTier)
        val copiedLegacy = requestLegacyCopy.invoke(
            request,
            request.model,
            request.input,
            request.instructions,
            request.maxOutputTokens,
            request.temperature,
            request.topP,
            request.stream,
            request.tools,
            request.toolChoice,
            request.parallelToolCalls,
            request.text,
            request.reasoning,
            request.user,
            request.promptCacheOptions,
        ) as OpenAIResponsesRequest
        assertEquals(listOf("reasoning"), copiedLegacy.include)
        assertEquals(false, copiedLegacy.store)
        assertEquals("flex", copiedLegacy.serviceTier)
    }
}
