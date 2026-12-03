package com.TTT.Native

import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class CallbackKindBehaviorTest
{
    @Test
    fun `unknown callback kind retains the JVM generic fallback`()
    {
        assertSame(CallbackRegistry.CallbackKind.GENERIC, CallbackRegistry.CallbackKind.fromInt(Int.MIN_VALUE))
        assertSame(CallbackRegistry.CallbackKind.GENERIC, CallbackRegistry.CallbackKind.fromInt(Int.MAX_VALUE))
    }
}
