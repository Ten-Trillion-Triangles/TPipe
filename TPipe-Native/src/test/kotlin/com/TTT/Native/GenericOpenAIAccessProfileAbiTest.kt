package com.TTT.Native

import genericOpenAIPipe.GenericOpenAIPipe
import genericOpenAIPipe.access.GenericOpenAIAccessProfile
import genericOpenAIPipe.env.GenericOpenAIEnv
import java.lang.foreign.Arena
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicReference

class GenericOpenAIAccessProfileAbiTest
{
    @AfterEach
    fun clearCallbackObservations()
    {
        GenericOpenAIAccessProfileAbiTestSupport.headerRequest.set(null)
        GenericOpenAIAccessProfileAbiTestSupport.recoveryRequest.set(null)
    }

    @Test
    fun cJsonAccessProfileAndEndpointRoutesRetainProviderBehavior()
    {
        val handle = NativeBridge.createGenericOpenAIPipe()
        try
        {
            assertTrue(handle.raw != 0L)
            assertEquals(
                0,
                NativeBridge.genericOpenAIPipeSetApiKeyDirect(handle, "native-key".toByteArray()),
            )
            assertEquals(
                0,
                NativeBridge.genericOpenAIPipeSetEndpointProfileJson(
                    handle,
                    """{"chatCompletionsPath":"/v1/chat/completions","responsesPath":"/v1/responses","anthropicMessagesPath":"/v1/messages"}""".toByteArray(),
                ),
            )
            val pipe = (TpipeNative.resolveHandle(handle, HandleKind.GENERIC_OPENAI_PIPE)!!.target as GenericOpenAIPipe)
            assertEquals("/v1/chat/completions", pipe.internalGetEndpointForTest())

            val profileJson = """{
                "profileName":"C static profile",
                "headers":{"Authorization":"Bearer c-managed"},
                "responsesWirePolicy":{"emitMaxOutputTokens":false,"forceStreaming":true,"include":["reasoning.encrypted_content"]}
            }""".trimIndent()
            assertEquals(0, NativeBridge.genericOpenAIPipeSetAccessProfileJson(handle, profileJson.toByteArray(), 1))
            assertEquals("Bearer c-managed", runBlocking { pipe.internalGetAuthHeadersForTestAsync() }["Authorization"])

            val installed = pipe.javaClass.getDeclaredField("accessProfile").apply { isAccessible = true }.get(pipe)
            assertNotNull(installed)
            val profileType = Class.forName("genericOpenAIPipe.access.GenericOpenAIAccessProfile")
            assertEquals("C static profile", profileType.getMethod("getProfileName").invoke(installed))
            val policy = profileType.getMethod("getResponsesWirePolicy").invoke(installed)!!
            assertEquals(false, policy.javaClass.getMethod("getEmitMaxOutputTokens").invoke(policy))
            assertEquals(true, policy.javaClass.getMethod("getForceStreaming").invoke(policy))

            assertEquals(
                -5,
                NativeBridge.genericOpenAIPipeSetAccessProfileJson(
                    handle,
                    """{"headersCallbackToken":9223372036854770000}""".toByteArray(),
                    1,
                ),
            )
            assertEquals(
                "Bearer c-managed",
                runBlocking { pipe.internalGetAuthHeadersForTestAsync() }["Authorization"],
                "a rejected profile must not replace the currently installed profile",
            )
            assertEquals(
                0,
                NativeBridge.genericOpenAIPipeSetAccessProfileJson(
                    handle,
                    """{"responsesWirePolicy":{"forceStreaming":true}}""".toByteArray(),
                    1,
                ),
            )
            assertEquals(
                "Bearer native-key",
                runBlocking { pipe.internalGetAuthHeadersForTestAsync() }["Authorization"],
                "a policy-only profile must retain the existing API-key auth path",
            )
            assertEquals(0, NativeBridge.genericOpenAIPipeSetAccessProfileJson(handle, null, 0))
            assertEquals("Bearer native-key", runBlocking { pipe.internalGetAuthHeadersForTestAsync() }["Authorization"])
        }

        finally
        {
            NativeBridge.releaseGenericOpenAIPipe(handle)
        }
    }

    @Test
    fun cAccessProfileFallsBackToConfiguredEnvironmentApiKeyWithoutChangingJvmPipeState()
    {
        val handle = NativeBridge.createGenericOpenAIPipe()
        GenericOpenAIEnv.setApiKey("environment-profile-key")
        try
        {
            assertEquals(
                0,
                NativeBridge.genericOpenAIPipeSetAccessProfileJson(
                    handle,
                    """{"responsesWirePolicy":{"forceStreaming":true}}""".toByteArray(),
                    1,
                ),
            )
            val pipe = TpipeNative.resolveHandle(handle, HandleKind.GENERIC_OPENAI_PIPE)!!.target as GenericOpenAIPipe
            assertEquals(
                "Bearer environment-profile-key",
                runBlocking { pipe.internalGetAuthHeadersForTestAsync() }["Authorization"],
            )
            assertEquals(
                "",
                pipe.javaClass.getDeclaredField("apiKey").apply { isAccessible = true }.get(pipe),
                "C profile fallback must not cache the environment key into the JVM pipe",
            )
        }

        finally
        {
            NativeBridge.genericOpenAIPipeSetAccessProfileJson(handle, null, 0)
            NativeBridge.releaseGenericOpenAIPipe(handle)
            GenericOpenAIEnv.clearApiKey()
        }
    }

    @Test
    fun cAccessProfileRejectsMalformedKnownJsonValuesWithoutReplacingInstalledProfile()
    {
        val handle = NativeBridge.createGenericOpenAIPipe()
        try
        {
            assertEquals(0, NativeBridge.genericOpenAIPipeSetApiKeyDirect(handle, "stable-key".toByteArray()))
            assertEquals(
                0,
                NativeBridge.genericOpenAIPipeSetAccessProfileJson(
                    handle,
                    """{"headers":{"Authorization":"Bearer stable"}}""".toByteArray(),
                    1,
                ),
            )
            val malformedProfiles = listOf(
                """{"headersCallbackToken":"42"}""",
                """{"profileName":42}""",
                """{"responsesWirePolicy":{"emitUser":"false"}}""",
                """{"responsesWirePolicy":{"store":"false"}}""",
                """{"responsesWirePolicy":{"include":["valid",1]}}""",
            )
            malformedProfiles.forEach { json ->
                assertEquals(-5, NativeBridge.genericOpenAIPipeSetAccessProfileJson(handle, json.toByteArray(), 1), json)
                val pipe = TpipeNative.resolveHandle(handle, HandleKind.GENERIC_OPENAI_PIPE)!!.target as GenericOpenAIPipe
                assertEquals(
                    "Bearer stable",
                    runBlocking { pipe.internalGetAuthHeadersForTestAsync() }["Authorization"],
                    "a rejected profile must not replace the installed profile: $json",
                )
            }

            assertEquals(-5, NativeBridge.genericOpenAIPipeSetAccessProfileJson(handle, null, 2))
        }

        finally
        {
            NativeBridge.genericOpenAIPipeSetAccessProfileJson(handle, null, 0)
            NativeBridge.releaseGenericOpenAIPipe(handle)
        }
    }

    @Test
    fun cRequestSerializerDecodesResponsesWirePolicyAfterOptionsConstructorExpansion()
    {
        val request = """{"model":"test","messages":[{"role":"user","content":"hi"}],"max_tokens":32,"temperature":0.7,"user":"caller"}"""
        val options = """{"responsesPolicy":{"emitMaxOutputTokens":false,"emitSamplingParameters":false,"emitUser":false,"store":false,"include":["reasoning.encrypted_content"],"messageItemType":"message","forceStreaming":true}}"""
        val output = ByteArray(4096)
        val size = intArrayOf(output.size)

        assertEquals(
            0,
            NativeBridge.genericOpenAIRequestSerializerSerializeJson(
                request.toByteArray(),
                2,
                options.toByteArray(),
                1,
                output,
                size,
            ),
        )
        val json = String(output, Charsets.UTF_8).substringBefore('\u0000')
        val result = Json.parseToJsonElement(json).jsonObject
        assertFalse(result.containsKey("max_output_tokens"))
        assertFalse(result.containsKey("temperature"))
        assertFalse(result.containsKey("user"))
        assertEquals("false", result["store"].toString())
        assertEquals("true", result["stream"].toString())
        assertTrue(result.containsKey("include"))
        assertEquals("message", result["input"]!!.jsonArray[0].jsonObject["type"].toString().trim('"'))
    }

    @Test
    fun cRegisteredAccessProfileCallbacksReceiveRequestAndUnauthorizedHeaders()
    {
        val arena = Arena.ofShared()
        val headerStub = Linker.nativeLinker().upcallStub(
            MethodHandles.lookup().findStatic(
                GenericOpenAIAccessProfileAbiTestSupport::class.java,
                "headersCallback",
                MethodType.methodType(
                    MemorySegment::class.java,
                    Long::class.javaPrimitiveType,
                    MemorySegment::class.java,
                    Long::class.javaPrimitiveType,
                ),
            ),
            NativeCallbackDispatcher.STRING_STRING_DESCRIPTOR,
            arena,
        )
        val recoveryStub = Linker.nativeLinker().upcallStub(
            MethodHandles.lookup().findStatic(
                GenericOpenAIAccessProfileAbiTestSupport::class.java,
                "recoveryCallback",
                MethodType.methodType(
                    Int::class.javaPrimitiveType,
                    Long::class.javaPrimitiveType,
                    MemorySegment::class.java,
                    Long::class.javaPrimitiveType,
                ),
            ),
            NativeCallbackDispatcher.BOOL_STRING_DESCRIPTOR,
            arena,
        )
        val headerToken = CallbackRegistry.register(
            CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK,
            headerStub.address(),
            0L,
        )
        val recoveryToken = CallbackRegistry.register(
            CallbackRegistry.CallbackKind.BOOL_STRING_CALLBACK,
            recoveryStub.address(),
            0L,
        )
        val handle = NativeBridge.createGenericOpenAIPipe()
        try
        {
            assertEquals(
                0,
                NativeBridge.genericOpenAIPipeSetAccessProfileJson(
                    handle,
                    """{"headersCallbackToken":$headerToken,"recoveryCallbackToken":$recoveryToken}""".toByteArray(),
                    1,
                ),
            )
            val pipe = TpipeNative.resolveHandle(handle, HandleKind.GENERIC_OPENAI_PIPE)!!.target as GenericOpenAIPipe
            assertEquals(
                mapOf("Authorization" to "Bearer callback"),
                runBlocking { pipe.internalGetAuthHeadersForTestAsync() },
            )
            val profile = pipe.javaClass.getDeclaredField("accessProfile").apply { isAccessible = true }
                .get(pipe) as GenericOpenAIAccessProfile
            assertTrue(runBlocking { profile.recoverUnauthorized(mapOf("Authorization" to "Bearer expired")) })

            val headerRequest = Json.parseToJsonElement(
                GenericOpenAIAccessProfileAbiTestSupport.headerRequest.get()!!,
            ).jsonObject
            assertEquals("GET", headerRequest["method"].toString().trim('"'))
            assertTrue(headerRequest["url"].toString().contains("api.openai.com"))
            assertEquals("", headerRequest["body"].toString().trim('"'))
            val recoveryRequest = Json.parseToJsonElement(
                GenericOpenAIAccessProfileAbiTestSupport.recoveryRequest.get()!!,
            ).jsonObject
            assertEquals("Bearer expired", recoveryRequest["Authorization"].toString().trim('"'))
        }

        finally
        {
            NativeBridge.genericOpenAIPipeSetAccessProfileJson(handle, null, 0)
            NativeBridge.releaseGenericOpenAIPipe(handle)
            CallbackRegistry.release(headerToken)
            CallbackRegistry.release(recoveryToken)
            arena.close()
        }
    }
}

private object GenericOpenAIAccessProfileAbiTestSupport
{
    val headerRequest = AtomicReference<String?>(null)
    val recoveryRequest = AtomicReference<String?>(null)
    private val libcMalloc = Linker.nativeLinker().downcallHandle(
        Linker.nativeLinker().defaultLookup().find("malloc").orElseThrow(),
        java.lang.foreign.FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.JAVA_LONG),
    )

    @JvmStatic
    fun headersCallback(userData: Long, argument: MemorySegment, length: Long): MemorySegment
    {
        headerRequest.set(argument.reinterpret(length).toArray(ValueLayout.JAVA_BYTE).toString(Charsets.UTF_8))
        val response = """{"Authorization":"Bearer callback"}""".plus('\u0000').toByteArray(Charsets.UTF_8)
        val result = libcMalloc.invokeWithArguments(response.size.toLong()) as MemorySegment
        response.forEachIndexed { index, byte -> result.reinterpret(response.size.toLong()).set(ValueLayout.JAVA_BYTE, index.toLong(), byte) }
        return result
    }

    @JvmStatic
    fun recoveryCallback(userData: Long, argument: MemorySegment, length: Long): Int
    {
        recoveryRequest.set(argument.reinterpret(length).toArray(ValueLayout.JAVA_BYTE).toString(Charsets.UTF_8))
        return 1
    }
}
