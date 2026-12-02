package com.TTT.Native

import com.TTT.Pipe.DummyPipe
import com.TTT.Pipe.Pipe
import org.junit.jupiter.api.Assertions.assertAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Regression coverage for restoring the original nullable JVM Pipe callbacks. */
class PipeCallbackBindingAbiTest
{
    @Test
    fun `rebinding and clearing legacy callbacks restores their original null values`()
    {
        assertTrue(TpipeNative.init(null))
        val pipe = DummyPipe()
        val pipeHandle = HandleRegistry.allocate(HandleKind.PIPE, pipe)
        val callbackTokens = mutableListOf<Long>()

        fun register(kind: CallbackRegistry.CallbackKind): Long
        {
            return CallbackRegistry.register(kind, 1L, 0L).also(callbackTokens::add)
        }

        try
        {
            val firstValidatorToken = register(CallbackRegistry.CallbackKind.BOOL_STRING_CALLBACK)
            val secondValidatorToken = register(CallbackRegistry.CallbackKind.BOOL_STRING_CALLBACK)
            val firstTransformationToken = register(CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK)
            val secondTransformationToken = register(CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK)
            val firstFailureToken = register(CallbackRegistry.CallbackKind.TWO_STRING_BOOL_CALLBACK)
            val secondFailureToken = register(CallbackRegistry.CallbackKind.TWO_STRING_BOOL_CALLBACK)

            assertEquals(0, NativeBridge.pipeSetStringValidatorFunctionCallback(pipeHandle, firstValidatorToken))
            assertEquals(0, NativeBridge.pipeSetStringValidatorFunctionCallback(pipeHandle, secondValidatorToken))
            assertEquals(0, NativeBridge.pipeSetStringTransformationFunctionCallback(pipeHandle, firstTransformationToken))
            assertEquals(0, NativeBridge.pipeSetStringTransformationFunctionCallback(pipeHandle, secondTransformationToken))
            assertEquals(0, NativeBridge.pipeSetStringOnFailureCallback(pipeHandle, firstFailureToken))
            assertEquals(0, NativeBridge.pipeSetStringOnFailureCallback(pipeHandle, secondFailureToken))

            assertEquals(0, NativeBridge.pipeSetStringValidatorFunctionCallback(pipeHandle, 0L))
            assertEquals(0, NativeBridge.pipeSetStringTransformationFunctionCallback(pipeHandle, 0L))
            assertEquals(0, NativeBridge.pipeSetStringOnFailureCallback(pipeHandle, 0L))

            val validatorField = Pipe::class.java.getDeclaredField("validatorFunction").apply { isAccessible = true }
            val transformationField = Pipe::class.java.getDeclaredField("transformationFunction").apply { isAccessible = true }
            val failureField = Pipe::class.java.getDeclaredField("onFailure").apply { isAccessible = true }
            assertAll(
                { assertNull(validatorField.get(pipe), "validator should return to its original null callback") },
                { assertNull(transformationField.get(pipe), "transformation should return to its original null callback") },
                { assertNull(failureField.get(pipe), "onFailure should return to its original null callback") },
            )
        }

        finally
        {
            NativeBridge.pipeSetStringValidatorFunctionCallback(pipeHandle, 0L)
            NativeBridge.pipeSetStringTransformationFunctionCallback(pipeHandle, 0L)
            NativeBridge.pipeSetStringOnFailureCallback(pipeHandle, 0L)
            callbackTokens.forEach(CallbackRegistry::release)
            assertEquals(0, NativeBridge.releasePipe(pipeHandle))
            assertTrue(TpipeNative.shutdown())
        }
    }
}
