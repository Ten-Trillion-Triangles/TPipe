package com.TTT.PipeContextProtocol

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Verifies committed-main DynamicFunction semantics across the JVM and native callback adapter. */
class DynamicFunctionParityTest
{
    /** Clears process-wide function registrations between isolated cases. */
    @AfterEach
    fun cleanRegistry()
    {
        FunctionRegistry.clear()
    }

    /** Dynamic handlers receive validated values in their original string form. */
    @Test
    fun dynamicHandlerReceivesValidatedStringArguments()
    {
        val signature = FunctionSignature(
            name = "dynamic_echo",
            parameters = listOf(
                ParameterInfo(
                    name = "mode",
                    type = ParamType.Enum,
                    kotlinType = "kotlin.String",
                    enumValues = listOf("safe", "fast"),
                ),
            ),
            returnType = ReturnTypeInfo(ParamType.String, "kotlin.String"),
        )
        var received: Map<String, String>? = null
        FunctionRegistry.registerDynamicFunction("dynamic_echo", signature) { arguments ->
            received = arguments
            "handled:${arguments.getValue("mode")}"
        }

        val result = runBlocking {
            FunctionInvoker().invoke("dynamic_echo", mapOf("mode" to "fast"))
        }

        assertTrue(result.success)
        assertEquals("handled:fast", result.returnValueAsString)
        assertEquals(mapOf("mode" to "fast"), received)
    }

    /** Primitive parameters remain strings instead of being converted before dynamic dispatch. */
    @Test
    fun dynamicHandlerReceivesRawStringInsteadOfConvertedPrimitive()
    {
        val signature = FunctionSignature(
            name = "dynamic_raw_integer",
            parameters = listOf(
                ParameterInfo("count", ParamType.Int, "kotlin.Int"),
            ),
            returnType = ReturnTypeInfo(ParamType.String, "kotlin.String"),
        )
        var received: Map<String, String>? = null
        FunctionRegistry.registerDynamicFunction("dynamic_raw_integer", signature) { arguments ->
            received = arguments
            "raw:${arguments.getValue("count")}"
        }

        val result = runBlocking {
            FunctionInvoker().invoke("dynamic_raw_integer", mapOf("count" to "007"))
        }

        assertTrue(result.success)
        assertEquals(mapOf("count" to "007"), received)
        assertEquals("raw:007", result.returnValueAsString)
    }

    /** Invalid declared enum values are rejected before calling the handler. */
    @Test
    fun invalidEnumIsRejectedBeforeDynamicHandlerRuns()
    {
        val signature = FunctionSignature(
            name = "dynamic_enum",
            parameters = listOf(
                ParameterInfo(
                    name = "mode",
                    type = ParamType.Enum,
                    kotlinType = "kotlin.String",
                    enumValues = listOf("safe", "fast"),
                ),
            ),
            returnType = ReturnTypeInfo(ParamType.String, "kotlin.String"),
        )
        var invoked = false
        FunctionRegistry.registerDynamicFunction("dynamic_enum", signature) {
            invoked = true
            "unexpected"
        }

        val result = runBlocking {
            FunctionInvoker().invoke("dynamic_enum", mapOf("mode" to "unsafe"))
        }

        assertFalse(result.success)
        assertFalse(invoked)
        assertTrue(result.error.orEmpty().contains("Invalid value 'unsafe'"))
    }

    /** Context binding publishes signature metadata and makes the function invokable. */
    @Test
    fun pcpContextBindingAddsMatchingOptionAndRegistersHandler()
    {
        val context = PcpContext()
        val signature = FunctionSignature(
            name = "context_dynamic_echo",
            parameters = listOf(
                ParameterInfo("value", ParamType.String, "kotlin.String", description = "Echo value"),
            ),
            returnType = ReturnTypeInfo(ParamType.String, "kotlin.String"),
            description = "Dynamically resolved echo",
        )

        context.bindDynamicFunction("context_dynamic_echo", signature) { arguments ->
            "echo:${arguments.getValue("value")}"
        }

        assertEquals(1, context.tpipeOptions.size)
        assertEquals("context_dynamic_echo", context.tpipeOptions.single().functionName)
        assertEquals("Dynamically resolved echo", context.tpipeOptions.single().description)
        val result = runBlocking {
            FunctionInvoker().invoke("context_dynamic_echo", mapOf("value" to "native"))
        }

        assertTrue(result.success)
        assertEquals("echo:native", result.returnValueAsString)
    }

    /** Native callback result text bypasses a second conversion for collection return types. */
    @Test
    fun nativeDynamicResultTextBypassesReturnTypeReencoding()
    {
        val signature = FunctionSignature(
            name = "dynamic_list_result",
            parameters = emptyList(),
            returnType = ReturnTypeInfo(
                ParamType.List,
                "kotlin.collections.List<kotlin.String>",
            ),
        )
        FunctionRegistry.registerNativeFunction(
            signature.name,
            DynamicFunction(signature) { NativeDynamicCallbackResult("[\"first\",\"second\"]") },
        )

        val result = runBlocking {
            FunctionInvoker().invoke(signature.name, emptyMap())
        }

        assertTrue(result.success)
        assertEquals("[\"first\",\"second\"]", result.returnValueAsString)
    }

    /** Cancellation from a suspend dynamic handler remains a coroutine cancellation. */
    @Test
    fun dynamicHandlerCancellationPropagatesOutOfInvoker()
    {
        val signature = FunctionSignature(
            name = "dynamic_cancel",
            parameters = emptyList(),
            returnType = ReturnTypeInfo(ParamType.String, "kotlin.String"),
        )
        FunctionRegistry.registerDynamicFunction("dynamic_cancel", signature) {
            throw kotlinx.coroutines.CancellationException("cancel dynamic handler")
        }

        assertFailsWith<kotlinx.coroutines.CancellationException> {
            runBlocking {
                FunctionInvoker().invoke("dynamic_cancel", emptyMap())
            }
        }
    }

    /** Lambda reflection preserves cancellation instead of wrapping it in InvocationTargetException. */
    @Test
    fun lambdaCancellationPropagatesFromReflectiveInvocation()
    {
        val signature = FunctionSignature(
            name = "lambda_cancel",
            parameters = emptyList(),
            returnType = ReturnTypeInfo(ParamType.String, "kotlin.String"),
        )
        val function = LambdaFunction<() -> String>(
            { throw kotlinx.coroutines.CancellationException("cancel lambda") },
            signature,
        )

        assertFailsWith<kotlinx.coroutines.CancellationException> {
            runBlocking { function.invoke(emptyMap()) }
        }
    }

    /** Public unregister behavior matches main: optional signature guard and Boolean result. */
    @Test
    fun unregisterFunctionOnlyRemovesMatchingSignatureAndReturnsBoolean()
    {
        val registered = FunctionSignature(
            name = "conditional_unregister",
            parameters = emptyList(),
            returnType = ReturnTypeInfo(ParamType.String, "kotlin.String"),
        )
        val different = registered.copy(description = "different binding")
        FunctionRegistry.registerDynamicFunction(registered.name, registered) { "kept" }

        assertFalse(FunctionRegistry.unregisterFunction(registered.name, different))
        assertEquals(registered, FunctionRegistry.getSignature(registered.name))
        assertTrue(FunctionRegistry.unregisterFunction(registered.name, registered))
        assertFalse(FunctionRegistry.unregisterFunction(registered.name))

        FunctionRegistry.registerDynamicFunction(registered.name, registered) { "removed by name" }
        assertTrue(FunctionRegistry.unregisterFunction(registered.name))
        assertFalse(FunctionRegistry.unregisterFunction(registered.name))
    }
}
