package com.TTT.Native

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

class DistributionGridMemoryPolicyAbiTest
{
    /**
     * Junction-owned builder and binding entrypoints work with only the Junction feature group selected.
     * Run with `-PtpipeAbi.include=core,handle,callbacks,junction,p2p`.
     */
    @Test
    fun junctionFeatureGroupIncludesBuilderAndBindingEntrypoints()
    {
        assumeTrue(
            TpipeAbiFeature.enabledGroups() == listOf("core", "handle", "callbacks", "junction", "p2p"),
            "Run this regression with -PtpipeAbi.include=core,handle,callbacks,junction,p2p"
        )
        assertTrue(TpipeAbiFeature.JUNCTION)
        assertTrue(!TpipeAbiFeature.PIPELINE)
        TpipeNative.init(null)
        var builderHandle = 0L
        var bindingHandle = TpipeHandle.NULL
        try
        {
            builderHandle = entryPoint<Long>("TPipe_JunctionBuilder_create", null)
            assertTrue(builderHandle > 0L)
            bindingHandle = TpipeHandle.fromRaw(entryPoint("TPipe_JunctionBinding_create", null))
            assertTrue(bindingHandle.raw > 0L)

            assertEquals(0, entryPoint<Int>("TPipe_JunctionBinding_setWeight", null, bindingHandle.raw, 0.625))
            assertEquals(0.625, entryPoint<Double>("TPipe_JunctionBinding_getWeight", null, bindingHandle.raw), 0.0)
            assertEquals(0, entryPoint<Int>("TPipe_JunctionBinding_release", null, bindingHandle.raw))
            bindingHandle = TpipeHandle.NULL

            assertEquals(0, entryPoint<Int>("TPipe_JunctionBuilder_release", null, builderHandle))
            builderHandle = 0L
        }

        finally
        {
            if(bindingHandle.raw != 0L)
            {
                entryPoint<Int>("TPipe_JunctionBinding_release", null, bindingHandle.raw)
            }

            if(builderHandle != 0L) entryPoint<Int>("TPipe_JunctionBuilder_release", null, builderHandle)
            TpipeNative.shutdown()
        }
    }

    /** P2P symbols and their shared option-field bridge work without Pipe or PCP enabled. */
    @Test
    fun p2pFeatureGroupIncludesTransportAndAgentRequestRoutes()
    {
        assumeTrue(
            TpipeAbiFeature.enabledGroups() == listOf("core", "handle", "callbacks", "p2p"),
            "Run this regression with -PtpipeAbi.include=core,handle,callbacks,p2p"
        )
        assertTrue(TpipeAbiFeature.P2P)
        assertTrue(!TpipeAbiFeature.PIPE)
        assertTrue(!TpipeAbiFeature.PCP)

        TpipeNative.init(null)
        var transportHandle = 0L
        var agentRequestHandle = 0L
        var descriptorHandle = TpipeHandle.NULL
        var agentDescriptorHandle = TpipeHandle.NULL
        var hostedConfigurationHandle = TpipeHandle.NULL
        var trustedConfigurationHandle = TpipeHandle.NULL
        var admissionPolicyHandle = 0L
        var listingDefaultsHandle = TpipeHandle.NULL
        try
        {
            transportHandle = entryPoint("TPipe_P2PTransport_create", null)
            assertTrue(transportHandle > 0L, "P2P transport creation must be owned by the p2p feature")

            descriptorHandle = NativeBridge.createP2PDescriptor()
            assertTrue(!descriptorHandle.isNull, "P2P descriptor creation must be owned by the p2p feature")
            assertEquals(0, NativeBridge.p2pDescriptorSetTransportHandle(descriptorHandle.raw, transportHandle))
            assertEquals(transportHandle, NativeBridge.p2pDescriptorGetTransportHandle(descriptorHandle.raw))
            assertEquals(0, NativeBridge.releaseP2PDescriptor(descriptorHandle))
            descriptorHandle = TpipeHandle.NULL

            agentDescriptorHandle = NativeBridge.createAgentDescriptor()
            assertTrue(!agentDescriptorHandle.isNull, "AgentDescriptor must be owned by the p2p feature")
            assertEquals(0, NativeBridge.agentDescriptorSetAgentName(agentDescriptorHandle, "p2p-only-agent"))
            assertEquals(0, NativeBridge.releaseAgentDescriptor(agentDescriptorHandle))
            agentDescriptorHandle = TpipeHandle.NULL

            hostedConfigurationHandle = NativeBridge.createHostedRegistryConfiguration()
            assertTrue(!hostedConfigurationHandle.isNull, "HostedRegistryConfiguration must be owned by p2p")
            assertEquals(0, NativeBridge.releaseHostedRegistryConfiguration(hostedConfigurationHandle))
            hostedConfigurationHandle = TpipeHandle.NULL

            trustedConfigurationHandle = NativeBridge.createTrustedRegistrySourceConfiguration()
            assertTrue(!trustedConfigurationHandle.isNull, "TrustedRegistrySourceConfiguration must be owned by p2p")
            admissionPolicyHandle = NativeBridge.createP2PTrustedRegistryAdmissionPolicy()
            assertTrue(admissionPolicyHandle > 0L, "P2P admission policy creation must be owned by p2p")
            assertEquals(
                0,
                NativeBridge.trustedRegistrySourceSetAdmissionPolicyHandle(
                    trustedConfigurationHandle,
                    admissionPolicyHandle,
                ),
            )
            assertEquals(admissionPolicyHandle, NativeBridge.trustedRegistrySourceGetAdmissionPolicyHandle(trustedConfigurationHandle))

            val verificationEvidence = intArrayOf(-1)
            val verificationEvidenceHasValue = intArrayOf(-1)
            assertEquals(
                0,
                NativeBridge.trustedRegistrySourceSetRequireVerificationEvidence(
                    trustedConfigurationHandle,
                    1,
                    1,
                ),
            )
            assertEquals(
                0,
                NativeBridge.trustedRegistrySourceGetRequireVerificationEvidence(
                    trustedConfigurationHandle,
                    verificationEvidence,
                    verificationEvidenceHasValue,
                ),
            )
            assertEquals(1, verificationEvidence[0])
            assertEquals(1, verificationEvidenceHasValue[0])

            val minimumLeaseMillis = longArrayOf(-1L)
            val minimumLeaseHasValue = intArrayOf(-1)
            assertEquals(
                0,
                NativeBridge.trustedRegistrySourceSetMinimumRemainingLeaseMillis(
                    trustedConfigurationHandle,
                    2_500L,
                    1,
                ),
            )
            assertEquals(
                0,
                NativeBridge.trustedRegistrySourceGetMinimumRemainingLeaseMillis(
                    trustedConfigurationHandle,
                    minimumLeaseMillis,
                    minimumLeaseHasValue,
                ),
            )
            assertEquals(2_500L, minimumLeaseMillis[0])
            assertEquals(1, minimumLeaseHasValue[0])

            assertEquals(0, NativeBridge.releaseTrustedRegistrySourceConfiguration(trustedConfigurationHandle))
            trustedConfigurationHandle = TpipeHandle.NULL
            assertEquals(0, NativeBridge.releaseP2PTrustedRegistryAdmissionPolicy(admissionPolicyHandle))
            admissionPolicyHandle = 0L

            listingDefaultsHandle = NativeBridge.createPublicListingDefaultsConfiguration()
            assertTrue(!listingDefaultsHandle.isNull, "PublicListingDefaults must be owned by p2p")
            assertEquals(
                0,
                NativeBridge.publicListingDefaultsSetTitle(
                    listingDefaultsHandle,
                    "p2p-only-listing".toByteArray(Charsets.UTF_8),
                ),
            )
            val listingTitle = ByteArray(64)
            val listingTitleSize = intArrayOf(listingTitle.size)
            assertEquals(
                0,
                NativeBridge.publicListingDefaultsGetTitle(listingDefaultsHandle, listingTitle, listingTitleSize),
            )
            assertEquals(
                "p2p-only-listing",
                String(listingTitle, 0, listingTitleSize[0] - 1, Charsets.UTF_8),
            )
            assertEquals(0, NativeBridge.releasePublicListingDefaultsConfiguration(listingDefaultsHandle))
            listingDefaultsHandle = TpipeHandle.NULL

            assertEquals(0, entryPoint<Int>("TPipe_P2PTransport_release", null, transportHandle))
            transportHandle = 0L

            agentRequestHandle = entryPoint("TPipe_AgentRequest_create", null)
            assertTrue(agentRequestHandle > 0L, "AgentRequest creation must be owned by the p2p feature")
            assertEquals(
                0,
                NativeBridge.agentRequestSetAgentName(
                    agentRequestHandle,
                    "\"p2p-only-agent\"".toByteArray(Charsets.UTF_8),
                ),
            )

            val output = ByteArray(64)
            val outputSize = intArrayOf(output.size)
            assertEquals(0, NativeBridge.agentRequestGetAgentName(agentRequestHandle, output, outputSize))
            assertEquals(
                "\"p2p-only-agent\"",
                String(output, 0, outputSize[0] - 1, Charsets.UTF_8),
            )
        }

        finally
        {
            if(!listingDefaultsHandle.isNull) NativeBridge.releasePublicListingDefaultsConfiguration(listingDefaultsHandle)
            if(!trustedConfigurationHandle.isNull) NativeBridge.releaseTrustedRegistrySourceConfiguration(trustedConfigurationHandle)
            if(admissionPolicyHandle != 0L) NativeBridge.releaseP2PTrustedRegistryAdmissionPolicy(admissionPolicyHandle)
            if(!hostedConfigurationHandle.isNull) NativeBridge.releaseHostedRegistryConfiguration(hostedConfigurationHandle)
            if(!agentDescriptorHandle.isNull) NativeBridge.releaseAgentDescriptor(agentDescriptorHandle)
            if(!descriptorHandle.isNull) NativeBridge.releaseP2PDescriptor(descriptorHandle)
            if(agentRequestHandle != 0L) entryPoint<Int>("TPipe_AgentRequest_release", null, agentRequestHandle)
            if(transportHandle != 0L) entryPoint<Int>("TPipe_P2PTransport_release", null, transportHandle)
            TpipeNative.shutdown()
        }
    }

    /** Hosted-registry Grid factories remain usable with their P2P and DistributionGrid dependencies only. */
    @Test
    fun hostedRegistryGridFactoriesWorkWithoutThePipeGroup()
    {
        assumeTrue(
            TpipeAbiFeature.enabledGroups() == listOf("core", "handle", "callbacks", "distribution_grid", "p2p"),
            "Run this regression with -PtpipeAbi.include=core,handle,callbacks,distribution_grid,p2p"
        )
        assertTrue(TpipeAbiFeature.P2P)
        assertTrue(TpipeAbiFeature.DISTRIBUTION_GRID)
        assertTrue(!TpipeAbiFeature.PIPE)

        TpipeNative.init(null)
        var transportHandle = 0L
        var bootstrapConfigurationHandle = 0L
        var bootstrapSourceHandle = 0L
        var listingConfigurationHandle = 0L
        var listingOptionsHandle = 0L
        try
        {
            transportHandle = entryPoint("TPipe_P2PTransport_create", null)
            assertTrue(transportHandle > 0L)
            assertEquals(
                0,
                NativeBridge.p2pTransportSetTransportAddress(
                    transportHandle,
                    "\"https://grid-catalog.example\"".toByteArray(Charsets.UTF_8),
                ),
            )

            bootstrapConfigurationHandle = entryPoint("TPipe_DistributionGridBootstrapCatalog_create", null)
            assertTrue(bootstrapConfigurationHandle > 0L, "DistributionGrid config creation must not require Pipe")
            assertEquals(
                0,
                NativeBridge.distributionGridBootstrapCatalogSetSourceId(
                    TpipeHandle.fromRaw(bootstrapConfigurationHandle),
                    "abi-grid-catalog".toByteArray(Charsets.UTF_8),
                ),
            )
            assertEquals(
                0,
                NativeBridge.distributionGridBootstrapCatalogSetTransportHandle(
                    TpipeHandle.fromRaw(bootstrapConfigurationHandle),
                    transportHandle,
                ),
            )
            assertEquals(
                -3,
                NativeBridge.distributionGridBootstrapCatalogSetTransportHandle(
                    TpipeHandle.fromRaw(bootstrapConfigurationHandle),
                    0L,
                ),
                "the non-null transport field must reject a null handle",
            )
            assertEquals(
                transportHandle,
                NativeBridge.distributionGridBootstrapCatalogGetTransportHandle(
                    TpipeHandle.fromRaw(bootstrapConfigurationHandle),
                ),
                "rejecting null must preserve the existing transport",
            )
            bootstrapSourceHandle = entryPoint(
                "TPipe_HostedRegistryDefaults_bootstrapCatalogSource",
                null,
                bootstrapConfigurationHandle,
            )
            assertTrue(bootstrapSourceHandle > 0L, "HostedRegistryDefaults must build the DistributionGrid source")
            assertEquals(
                0,
                entryPoint<Int>("TPipe_DistributionGridBootstrapCatalogSource_release", null, bootstrapSourceHandle),
            )
            bootstrapSourceHandle = 0L
            assertEquals(
                0,
                entryPoint<Int>("TPipe_DistributionGridBootstrapCatalog_release", null, bootstrapConfigurationHandle),
            )
            bootstrapConfigurationHandle = 0L

            listingConfigurationHandle = entryPoint("TPipe_PublicListingDefaults_create", null)
            assertTrue(listingConfigurationHandle > 0L)
            listingOptionsHandle = entryPoint(
                "TPipe_HostedRegistryDefaults_publicListingOptions",
                null,
                listingConfigurationHandle,
            )
            assertTrue(listingOptionsHandle > 0L, "HostedRegistryDefaults must build DistributionGrid listing options")
            assertEquals(
                0,
                entryPoint<Int>("TPipe_DistributionGridPublicListingOptions_release", null, listingOptionsHandle),
            )
            listingOptionsHandle = 0L
            assertEquals(
                0,
                entryPoint<Int>("TPipe_PublicListingDefaults_release", null, listingConfigurationHandle),
            )
            listingConfigurationHandle = 0L

            assertEquals(0, entryPoint<Int>("TPipe_P2PTransport_release", null, transportHandle))
            transportHandle = 0L
        }

        finally
        {
            if(listingOptionsHandle != 0L)
            {
                entryPoint<Int>("TPipe_DistributionGridPublicListingOptions_release", null, listingOptionsHandle)
            }

            if(listingConfigurationHandle != 0L)
            {
                entryPoint<Int>("TPipe_PublicListingDefaults_release", null, listingConfigurationHandle)
            }

            if(bootstrapSourceHandle != 0L)
            {
                entryPoint<Int>("TPipe_DistributionGridBootstrapCatalogSource_release", null, bootstrapSourceHandle)
            }

            if(bootstrapConfigurationHandle != 0L)
            {
                entryPoint<Int>("TPipe_DistributionGridBootstrapCatalog_release", null, bootstrapConfigurationHandle)
            }

            if(transportHandle != 0L) entryPoint<Int>("TPipe_P2PTransport_release", null, transportHandle)
            TpipeNative.shutdown()
        }
    }

    /** The summary-agent handle pair must expose the original transient policy field. */
    @Test
    fun summaryAgentHandleRoundTripsAndClearsWithoutChangingJvmIdentity()
    {
        assumeTrue(
            TpipeAbiFeature.DISTRIBUTION_GRID && TpipeAbiFeature.P2P,
            "This regression requires the distribution_grid and p2p feature groups"
        )
        TpipeNative.init(null)
        val policyHandle = TpipeHandle.fromRaw(NativeBridge.createDistributionGridMemoryPolicy())
        val agentHandle = p2pInterfaceCreate()
        val invalidTypeHandle = TpipeHandle.fromRaw(NativeBridge.createDistributionGridMemoryPolicy())
        try
        {
            val policy = HandleRegistry.lookup(policyHandle)!!.target
                as com.TTT.Pipeline.DistributionGridMemoryPolicy
            val agent = HandleRegistry.lookup(agentHandle)!!.target

            assertEquals(0L, NativeBridge.memoryPolicyGetSummaryAgentHandle(policyHandle))
            assertEquals(0, NativeBridge.memoryPolicySetSummaryAgentHandle(policyHandle, agentHandle.raw))
            assertSame(agent, policy.summaryAgent)
            assertEquals(agentHandle.raw, NativeBridge.memoryPolicyGetSummaryAgentHandle(policyHandle))

            assertEquals(-5, NativeBridge.memoryPolicySetSummaryAgentHandle(policyHandle, invalidTypeHandle.raw))
            assertSame(agent, policy.summaryAgent)
            assertEquals(-5, NativeBridge.memoryPolicySetSummaryAgentHandle(policyHandle, 0xdeadbeefL))
            assertSame(agent, policy.summaryAgent)

            assertEquals(0, NativeBridge.memoryPolicySetSummaryAgentHandle(policyHandle, 0L))
            assertNull(policy.summaryAgent)
            assertEquals(0L, NativeBridge.memoryPolicyGetSummaryAgentHandle(policyHandle))
            assertEquals(-2L, NativeBridge.memoryPolicyGetSummaryAgentHandle(TpipeHandle.NULL))
            assertEquals(-2, NativeBridge.memoryPolicySetSummaryAgentHandle(TpipeHandle.NULL, agentHandle.raw))
        }

        finally
        {
            NativeBridge.releaseDistributionGridMemoryPolicy(invalidTypeHandle.raw)
            p2pInterfaceRelease(agentHandle)
            NativeBridge.releaseDistributionGridMemoryPolicy(policyHandle.raw)
            TpipeNative.shutdown()
        }
    }

    /** A nested Junction policy handle must expose its transient summary-agent field. */
    @Test
    fun junctionMemoryPolicyHasStandaloneSummaryAgentSetter()
    {
        assumeTrue(
            TpipeAbiFeature.JUNCTION && TpipeAbiFeature.P2P,
            "This regression requires the junction and p2p feature groups"
        )
        TpipeNative.init(null)
        val junctionHandle = NativeBridge.createJunction()
        val policyHandle = TpipeHandle.fromRaw(NativeBridge.junctionGetJunctionMemoryPolicyHandle(junctionHandle))
        val agentHandle = p2pInterfaceCreate()
        var currentAgentHandle = agentHandle
        val wrongTypeHandle = TpipeHandle.fromRaw(NativeBridge.createDistributionGridMemoryPolicy())
        try
        {
            assertEquals(
                0,
                NativeBridge.junctionSetModeratorHandle(
                    TpipeHandle.fromRaw(junctionHandle.raw),
                    agentHandle.raw,
                    null,
                    null,
                )
            )

            val policy = HandleRegistry.lookup(policyHandle)!!.target
                as com.TTT.Pipeline.JunctionMemoryPolicy
            val agent = HandleRegistry.lookup(agentHandle)!!.target

            assertEquals(0, NativeBridge.junctionSetSummaryAgentHandle(junctionHandle, agentHandle.raw))
            assertSame(agent, policy.summaryAgent)
            assertEquals(0, NativeBridge.junctionSetSummaryAgentHandle(junctionHandle, 0L))
            assertNull(policy.summaryAgent)

            assertEquals(0L, NativeBridge.junctionMemoryPolicyGetSummaryAgentHandle(policyHandle))
            assertEquals(0, NativeBridge.junctionMemoryPolicySetSummaryAgentHandle(policyHandle, agentHandle.raw))
            assertSame(agent, policy.summaryAgent)
            assertEquals(agentHandle.raw, NativeBridge.junctionMemoryPolicyGetSummaryAgentHandle(policyHandle))

            assertEquals(-5, NativeBridge.junctionMemoryPolicySetSummaryAgentHandle(policyHandle, wrongTypeHandle.raw))
            assertSame(agent, policy.summaryAgent)
            assertEquals(-2, NativeBridge.junctionMemoryPolicySetSummaryAgentHandle(policyHandle, 0xdeadbeefL))
            assertSame(agent, policy.summaryAgent)

            assertEquals(0, p2pInterfaceRelease(agentHandle))
            val recreatedAgentHandle = TpipeHandle.fromRaw(NativeBridge.junctionMemoryPolicyGetSummaryAgentHandle(policyHandle))
            currentAgentHandle = recreatedAgentHandle
            assertEquals(HandleKind.P2P_INTERFACE, HandleRegistry.lookup(recreatedAgentHandle)?.kind)
            assertSame(agent, HandleRegistry.lookup(recreatedAgentHandle)?.target)

            assertEquals(0, NativeBridge.junctionMemoryPolicySetSummaryAgentHandle(policyHandle, 0L))
            assertNull(policy.summaryAgent)
            assertEquals(0L, NativeBridge.junctionMemoryPolicyGetSummaryAgentHandle(policyHandle))
            assertEquals(-2L, NativeBridge.junctionMemoryPolicyGetSummaryAgentHandle(TpipeHandle.NULL))
            assertEquals(-2, NativeBridge.junctionMemoryPolicySetSummaryAgentHandle(TpipeHandle.NULL, agentHandle.raw))
        }

        finally
        {
            NativeBridge.releaseDistributionGridMemoryPolicy(wrongTypeHandle.raw)
            p2pInterfaceRelease(currentAgentHandle)
            NativeBridge.releaseJunction(junctionHandle)
            TpipeNative.shutdown()
        }
    }

    private inline fun <reified T> entryPoint(name: String, vararg arguments: Any?): T
    {
        val method = TPipeBootstrap::class.java.declaredMethods.singleOrNull {
            it.name == name && it.parameterCount == arguments.size
        } ?: error("Generated bootstrap does not contain $name/${arguments.size}")
        return method.invoke(null, *arguments) as T
    }
}
