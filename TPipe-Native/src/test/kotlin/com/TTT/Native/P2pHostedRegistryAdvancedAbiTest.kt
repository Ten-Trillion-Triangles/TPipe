package com.TTT.Native

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class P2pHostedRegistryAdvancedAbiTest
{
    @TempDir
    lateinit var tmp: Path

    @Test
    fun storeLifecycleAndDescribeKind()
    {
        assumeTrue(TpipeAbiFeature.P2P, "P2P feature group is disabled")
        TpipeNative.init(null)
        try {
            val mem = NativeBridge.createP2PHostedRegistryStore("memory".toByteArray(), "".toByteArray())
            assertNotEquals(0L, mem.raw, "the memory store handle must be non-null")
            assertEquals("memory", describeKind(mem), "the memory store reports its own kind")
            assertEquals(0, NativeBridge.releaseP2PHostedRegistryStore(mem))

            val fileStore = NativeBridge.createP2PHostedRegistryStore(
                "file".toByteArray(), tmp.resolve("registry.json").toAbsolutePath().toString().toByteArray())
            assertNotEquals(0L, fileStore.raw, "the file store handle must be non-null")
            assertEquals("file-json", describeKind(fileStore), "the file store reports its own kind")
            assertEquals(0, NativeBridge.releaseP2PHostedRegistryStore(fileStore))

            // unknown kind is rejected
            assertEquals(0L, NativeBridge.createP2PHostedRegistryStore("bogus".toByteArray(), "".toByteArray()).raw)
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun advancedRegistryUsesTheFileStore()
    {
        assumeTrue(TpipeAbiFeature.P2P, "P2P feature group is disabled")
        TpipeNative.init(null)
        try {
            val store = NativeBridge.createP2PHostedRegistryStore(
                "file".toByteArray(), tmp.resolve("adv.json").toAbsolutePath().toString().toByteArray())
            assertNotEquals(0L, store.raw)
            val reg = NativeBridge.createP2PHostedRegistryAdvanced(
                "adv-reg".toByteArray(), "127.0.0.1:8080".toByteArray(), store, fromRaw(0L))
            assertNotEquals(0L, reg.raw, "the advanced registry must be constructed with the file store")
            // the registry's own listing-count surface reflects the (empty) file store
            assertEquals(0, NativeBridge.p2pHostedRegistryGetListingCount(reg))
            assertEquals(0, NativeBridge.releaseP2PHostedRegistry(reg))
            assertEquals(0, NativeBridge.releaseP2PHostedRegistryStore(store))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun policyWrapsTheSettingsHandle()
    {
        assumeTrue(TpipeAbiFeature.P2P, "P2P feature group is disabled")
        TpipeNative.init(null)
        try {
            val settings = NativeBridge.createP2PHostedRegistryPolicySettings()
            assertNotEquals(0L, settings)
            val policy = NativeBridge.createP2PHostedRegistryPolicy(
                com.TTT.Native.fromRaw(settings))
            assertNotEquals(0L, policy.raw, "the policy handle must wrap the settings object")
            assertEquals(0, NativeBridge.releaseP2PHostedRegistryPolicy(policy))
            assertEquals(0, NativeBridge.releaseP2PHostedRegistryPolicySettings(settings))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    private fun describeKind(handle: com.TTT.Native.TpipeHandle): String
    {
        val q = intArrayOf(0)
        assertEquals(0, NativeBridge.p2pHostedRegistryStoreDescribeKind(handle, null, q))
        val buf = ByteArray(q[0])
        assertEquals(0, NativeBridge.p2pHostedRegistryStoreDescribeKind(handle, buf, q))
        return String(buf, 0, q[0] - 1, Charsets.UTF_8)
    }
}
