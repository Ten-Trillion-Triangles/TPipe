package com.TTT.Native

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class COutputBufferSizingTest
{
    @Test
    fun `string output staging is limited by configured UTF-8 byte limit plus terminator`()
    {
        assertEquals(
            16 * 1024 * 1024 + 1,
            TPipeBootstrap.stringOutputScratchCapacity(Int.MAX_VALUE, 16L * 1024L * 1024L),
        )
        assertEquals(128, TPipeBootstrap.stringOutputScratchCapacity(128, 16L * 1024L * 1024L))
        assertEquals(2, TPipeBootstrap.stringOutputScratchCapacity(Int.MAX_VALUE, 1L))
    }

    @Test
    fun `string output staging preserves negative and large configured capacities`()
    {
        assertEquals(-1, TPipeBootstrap.stringOutputScratchCapacity(-1, 16L * 1024L * 1024L))
        assertEquals(
            Int.MAX_VALUE,
            TPipeBootstrap.stringOutputScratchCapacity(Int.MAX_VALUE, Long.MAX_VALUE),
        )
    }

    @Test
    fun `raw output staging is bounded by a proven result maximum without changing small capacities`()
    {
        assertEquals(Int.MAX_VALUE, TPipeBootstrap.binaryOutputScratchCapacity(Int.MAX_VALUE, Int.MAX_VALUE))
        assertEquals(32, TPipeBootstrap.binaryOutputScratchCapacity(Int.MAX_VALUE, 32))
        assertEquals(12, TPipeBootstrap.binaryOutputScratchCapacity(12, 32))
        assertEquals(-1, TPipeBootstrap.binaryOutputScratchCapacity(-1, 32))
    }

    @Test
    fun `base64 decode output bound covers padded and unpadded encodings`()
    {
        assertEquals(0, TPipeBootstrap.base64DecodedOutputUpperBound(0))
        assertEquals(3, TPipeBootstrap.base64DecodedOutputUpperBound(4))
        assertEquals(3, TPipeBootstrap.base64DecodedOutputUpperBound(3))
        assertEquals(18, TPipeBootstrap.base64DecodedOutputUpperBound(24))
    }
}
