package com.TTT.Util

import com.TTT.P2P.AgentRequest
import kotlinx.serialization.KSerializer
import kotlin.test.assertNotNull
import kotlin.test.Test
import kotlin.test.assertTrue

class SchemaGeneratorTest {
    @Test
    fun `serializer schema helper retains the pre-module Kotlin default bridge`()
    {
        val schemaFacade = Class.forName("com.TTT.Util.SchemaKt")
        val legacyDefaultBridge = schemaFacade.getDeclaredMethod(
            "schemaFor\$default",
            KSerializer::class.java,
            SchemaOptions::class.java,
            Int::class.javaPrimitiveType,
            Any::class.java,
        )
        val legacyInlinedDefaultBridge = schemaFacade.getDeclaredMethod(
            "inlinedSchemaFor\$default",
            KSerializer::class.java,
            SchemaOptions::class.java,
            Int::class.javaPrimitiveType,
            Any::class.java,
        )

        assertNotNull(legacyDefaultBridge)
        assertNotNull(legacyInlinedDefaultBridge)
    }

    @Test
    fun `examplePromptFor adds enum legend for AgentRequest`() {
        val output = examplePromptFor(AgentRequest.serializer())
        assertTrue("Enum Legend" in output, "Expected enum legend section in output\n$output")
        assertTrue("promptSchema" in output, "Expected promptSchema enum entry in output\n$output")
        println("examplePromptFor(AgentRequest) output:\n\n$output")
    }
}
