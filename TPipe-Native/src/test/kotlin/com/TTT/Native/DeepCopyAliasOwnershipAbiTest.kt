package com.TTT.Native

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Verifies that a JVM deep-copy alias is independently releasable on the ABI. */
class DeepCopyAliasOwnershipAbiTest
{
    @Test
    fun `releasing an erased deep-copy alias does not invalidate its source`()
    {
        assertTrue(TpipeAbiFeature.PIPE)
        assertTrue(TpipeNative.init(null))

        val source = NativeBridge.createTokenBudgetSettings()
        try {
            assertFalse(source.isNull)
            assertEquals(0, NativeBridge.tokenBudgetSetMaxTokens(source, 321, true))

            val alias = NativeBridge.utilityDeepCopyHandleAs(source, Any::class.java.name)
            assertEquals(source.raw, alias.raw)

            // The alias has its own retained ownership reference even though JVM
            // deepCopy returns the same object and therefore the same opaque handle.
            assertEquals(0, NativeBridge.releaseTokenBudgetSettings(alias))
            assertEquals(321, NativeBridge.tokenBudgetGetMaxTokens(source))
            assertTrue(HandleRegistry.lookup(source) != null)

            assertEquals(0, NativeBridge.releaseTokenBudgetSettings(source))
            assertTrue(HandleRegistry.lookup(source) == null)
        }

        finally {
            TpipeNative.shutdown()
        }
    }
}
