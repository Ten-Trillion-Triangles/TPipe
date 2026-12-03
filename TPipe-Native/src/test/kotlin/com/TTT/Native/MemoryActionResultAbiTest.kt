package com.TTT.Native

import com.TTT.Pipe.TokenBudgetSettings
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MemoryActionResultAbiTest
{
    @Test
    fun `budget settings JSON retains the concrete serializable field`()
    {
        val handle = NativeBridge.memoryActionResultCreate()
        assertTrue(handle.raw != 0L)
        try {
            val entry = HandleRegistry.lookup(handle)
            assertTrue(entry != null)
            val budgetField = entry!!.target.javaClass.getDeclaredField("budgetSettings").apply {
                isAccessible = true
            }

            (budgetField.get(entry.target) as TokenBudgetSettings).userPromptSize = 123

            val size = intArrayOf(0)
            assertEquals(0, NativeBridge.memoryActionResultGetBudgetSettingsJson(handle, null, size))
            assertTrue(size[0] > 1)

            val buffer = ByteArray(size[0])
            assertEquals(0, NativeBridge.memoryActionResultGetBudgetSettingsJson(handle, buffer, size))
            val json = String(buffer, 0, size[0] - 1, Charsets.UTF_8)
            assertTrue(json.startsWith("{"))
            assertTrue(json.contains("userPromptSize"))
        }

        finally {
            assertEquals(0, NativeBridge.memoryActionResultRelease(handle))
        }
    }
}
