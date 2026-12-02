package com.TTT.Native

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/** Verifies that container entrypoints follow their own independently selectable feature groups. */
class ManifoldDistributionGridFeatureSelectionAbiTest
{
    private fun readNativeString(reader: (ByteArray?, IntArray) -> Int): String
    {
        val size = intArrayOf(0)
        assertEquals(0, reader(null, size))
        val buffer = ByteArray(size[0])
        assertEquals(0, reader(buffer, size))
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    @Test
    fun `manifold remains available without pipeline feature`()
    {
        assumeTrue(
            TpipeAbiFeature.enabledGroups() == listOf("core", "handle", "callbacks", "content", "manifold"),
            "Run this regression with -PtpipeAbi.include=core,handle,callbacks,manifold,content",
        )
        assertTrue(TpipeAbiFeature.MANIFOLD)
        assertFalse(TpipeAbiFeature.PIPELINE)

        TpipeNative.init(null)
        val manifold = NativeBridge.createManifold()
        try {
            assertFalse(manifold.isNull)
            assertTrue(readNativeString { buffer, size -> NativeBridge.manifoldGetId(manifold, buffer, size) }.isNotBlank())
            assertEquals(0L, NativeBridge.manifoldGetP2pDescriptorHandle(manifold))
            assertEquals(0, NativeBridge.manifoldClearTransformationFunctionCallback(manifold))
        }

        finally {
            if(!manifold.isNull) assertEquals(0, NativeBridge.releaseManifold(manifold))
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `distribution grid remains available without pipeline feature`()
    {
        assumeTrue(
            TpipeAbiFeature.enabledGroups() == listOf("core", "handle", "callbacks", "content", "distribution_grid"),
            "Run this regression with -PtpipeAbi.include=core,handle,callbacks,distribution_grid,content",
        )
        assertTrue(TpipeAbiFeature.DISTRIBUTION_GRID)
        assertFalse(TpipeAbiFeature.PIPELINE)

        TpipeNative.init(null)
        val grid = NativeBridge.createDistributionGrid()
        try {
            assertFalse(grid.isNull)
            assertTrue(readNativeString { buffer, size -> NativeBridge.distributionGridGetId(grid, buffer, size) }.isNotBlank())
            assertEquals(0L, NativeBridge.distributionGridGetP2pDescriptorHandle(grid))
            assertEquals(0, NativeBridge.distributionGridClearBeforeRouteHookCallback(grid))
        }

        finally {
            if(!grid.isNull) assertEquals(0, NativeBridge.releaseDistributionGrid(grid))
            TpipeNative.shutdown()
        }
    }
}
