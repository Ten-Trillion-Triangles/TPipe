package com.TTT.Native

import com.TTT.Context.ConverseRole
import com.TTT.Enums.ProviderName
import com.TTT.Pipe.Pipe
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Regression tests for the dedicated Pipe builder routes added to close the last
 * 1-to-1 tail: setProvider, setReasoning(), setReasoning(tokens),
 * setReasoning(custom), wrapContentWithConverse, autoInjectContext,
 * autoTruncateContext. Each route drives the real Pipe method; assertions read
 * the resulting protected fields via reflection (they are not public).
 */
class PipeBuilderRoutesAbiTest
{
    private fun <T> field(pipe: Pipe, name: String): T
    {
        val f = Pipe::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(pipe) as T
    }

    private fun probe(action: (com.TTT.Native.TpipeHandle) -> Int, check: (com.TTT.Native.TpipeHandle, Pipe) -> Unit)
    {
        TpipeNative.init(null)
        val handle = NativeBridge.createPipe()
        try {
            val pipe = HandleRegistry.lookup(handle)!!.target as Pipe
            val rc = action(handle)
            assertEquals(0, rc, "route should succeed")
            check(handle, pipe)
        }

        finally {
            if(!handle.isNull) NativeBridge.releasePipe(handle)
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `setProviderOrdinal assigns the provider through the real Pipe method`()
    {
        assumeTrue(TpipeAbiFeature.PIPE, "requires the pipe feature group")
        probe({ h -> NativeBridge.pipeSetProviderOrdinal(h, ProviderName.Gpt.ordinal) }) { _, pipe ->
            assertEquals(ProviderName.Gpt, pipe.getProviderEnum())
            assertEquals(ProviderName.Gpt, field<ProviderName>(pipe, "provider"))
        }
    }

    @Test
    fun `setProviderOrdinal rejects an out-of-range ordinal`()
    {
        assumeTrue(TpipeAbiFeature.PIPE, "requires the pipe feature group")
        TpipeNative.init(null)
        val handle = NativeBridge.createPipe()
        try {
            assertEquals(-5, NativeBridge.pipeSetProviderOrdinal(handle, 99999))
        }

        finally {
            if(!handle.isNull) NativeBridge.releasePipe(handle)
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `setReasoning no-arg activates model reasoning`()
    {
        assumeTrue(TpipeAbiFeature.PIPE, "requires the pipe feature group")
        probe({ h -> NativeBridge.pipeSetReasoning(h) }) { _, pipe ->
            assertTrue(field<Boolean>(pipe, "useModelReasoning"))
        }
    }

    @Test
    fun `setReasoningTokens allocates tokens for reasoning`()
    {
        assumeTrue(TpipeAbiFeature.PIPE, "requires the pipe feature group")
        probe({ h -> NativeBridge.pipeSetReasoningTokens(h, 1234) }) { _, pipe ->
            assertTrue(field<Boolean>(pipe, "useModelReasoning"))
            assertEquals(1234, field<Int>(pipe, "modelReasoningSettingsV2"))
        }
    }

    @Test
    fun `setReasoningCustomJson stores the vendor-specific reasoning`()
    {
        assumeTrue(TpipeAbiFeature.PIPE, "requires the pipe feature group")
        // The route takes the raw UTF-8 string (the "Json" suffix marks the byte
        // transport, not a JSON payload) — mirrors Pipe.setReasoning(custom) exactly.
        val custom = "think hard about it"
        probe({ h -> NativeBridge.pipeSetReasoningCustomJson(h, custom.toByteArray(Charsets.UTF_8)) }) { _, pipe ->
            assertTrue(field<Boolean>(pipe, "useModelReasoning"))
            assertEquals("think hard about it", field<String>(pipe, "modelReasoningSettingsV3"))
        }
    }

    @Test
    fun `wrapContentWithConverseOrdinal enables wrapping with the chosen role`()
    {
        assumeTrue(TpipeAbiFeature.PIPE, "requires the pipe feature group")
        probe({ h -> NativeBridge.pipeWrapContentWithConverseOrdinal(h, ConverseRole.user.ordinal) }) { _, pipe ->
            assertTrue(field<Boolean>(pipe, "wrapContentWithConverseHistory"))
            assertEquals(ConverseRole.user, field<ConverseRole>(pipe, "converseRole"))
        }
    }

    @Test
    fun `autoInjectContextJson flags injection and appends the instruction to the system prompt`()
    {
        assumeTrue(TpipeAbiFeature.PIPE, "requires the pipe feature group")
        val instruction = "Always remember the context of the project"
        probe({ h -> NativeBridge.pipeAutoInjectContextJson(h, instruction.toByteArray(Charsets.UTF_8)) }) { _, pipe ->
            assertTrue(field<Boolean>(pipe, "autoInjectContext"))
            assertEquals(instruction, field<String>(pipe, "contextInstructions"))
            assertTrue(pipe.getSystemPromptText().contains(instruction), "instruction should be in the system prompt")
        }
    }

    @Test
    fun `autoTruncateContext flags the selected truncation mode`()
    {
        assumeTrue(TpipeAbiFeature.PIPE, "requires the pipe feature group")
        probe({ h -> NativeBridge.pipeAutoTruncateContext(h, 1, 0) }) { _, pipe ->
            assertTrue(field<Boolean>(pipe, "autoTruncateContext"))
        }

        probe({ h -> NativeBridge.pipeAutoTruncateContext(h, 0, 1) }) { _, pipe ->
            assertTrue(field<Boolean>(pipe, "autoTruncateContext"))
        }
    }
}
