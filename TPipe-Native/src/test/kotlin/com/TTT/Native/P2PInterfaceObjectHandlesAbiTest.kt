package com.TTT.Native

import com.TTT.P2P.ContextProtocol
import com.TTT.P2P.KillSwitch
import com.TTT.P2P.P2PDescriptor
import com.TTT.P2P.P2PInterface
import com.TTT.P2P.P2PRequirements
import com.TTT.P2P.P2PTransport
import com.TTT.Pipeline.Pipeline
import com.TTT.Native.p2pInterfaceGetParentP2PInterfaceHandle
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private class StatefulObjectP2PInterface : P2PInterface
{
    override var killSwitch: KillSwitch? = null
    var description: P2PDescriptor? = null
    var transport: P2PTransport? = null
    var requirements: P2PRequirements? = null
    var parent: P2PInterface? = null

    override fun getP2pDescription(): P2PDescriptor? = description
    override fun setP2pDescription(description: P2PDescriptor) { this.description = description }
    override fun getP2pTransport(): P2PTransport? = transport
    override fun setP2pTransport(transport: P2PTransport) { this.transport = transport }
    override fun getP2pRequirements(): P2PRequirements? = requirements
    override fun setP2pRequirements(requirements: P2PRequirements) { this.requirements = requirements }
    override fun getParentP2PInterface(): P2PInterface? = parent
    override fun setParentInterface(parent: P2PInterface) { this.parent = parent }
}

class P2PInterfaceObjectHandlesAbiTest
{
    @Test
    fun `generic P2P accessors preserve descriptor transport and requirements object identity`()
    {
        TpipeNative.init(null)
        try {
            val description = P2PDescriptor(
                agentName = "source",
                agentDescription = "source description",
                transport = P2PTransport(),
                requiresAuth = false,
                usesConverse = false,
                allowsAgentDuplication = false,
                allowsCustomContext = false,
                allowsCustomAgentJson = false,
                recordsInteractionContext = false,
                recordsPromptContent = false,
                allowsExternalContext = false,
                contextProtocol = ContextProtocol.none,
            )
            val transport = P2PTransport(transportAddress = "memory://source")
            val requirements = P2PRequirements(maxTokens = 1234)
            val target = StatefulObjectP2PInterface().apply {
                this.description = description
                this.transport = transport
                this.requirements = requirements
            }

            val targetHandle = HandleRegistry.allocate(HandleKind.P2P_INTERFACE, target)
            val wrongKindDescriptionHandle = HandleRegistry.allocate(HandleKind.P2P_INTERFACE, description)

            val descriptionRaw = p2pInterfaceGetP2pDescriptionHandle(targetHandle)
            val transportRaw = p2pInterfaceGetP2pTransportHandle(targetHandle)
            val requirementsRaw = p2pInterfaceGetP2pRequirementsHandle(targetHandle)
            assertTrue(descriptionRaw > 0L)
            assertTrue(transportRaw > 0L)
            assertTrue(requirementsRaw > 0L)
            assertSame(description, HandleRegistry.lookup(TpipeHandle.fromRaw(descriptionRaw))?.target)
            assertSame(transport, HandleRegistry.lookup(TpipeHandle.fromRaw(transportRaw))?.target)
            assertSame(requirements, HandleRegistry.lookup(TpipeHandle.fromRaw(requirementsRaw))?.target)
            assertEquals(HandleKind.P2P_DESCRIPTOR, HandleRegistry.lookup(TpipeHandle.fromRaw(descriptionRaw))?.kind)
            assertEquals(HandleKind.P2P_TRANSPORT, HandleRegistry.lookup(TpipeHandle.fromRaw(transportRaw))?.kind)
            assertEquals(HandleKind.P2P_REQUIREMENTS, HandleRegistry.lookup(TpipeHandle.fromRaw(requirementsRaw))?.kind)
            assertNotEquals(wrongKindDescriptionHandle.raw, descriptionRaw)
            assertEquals(descriptionRaw, p2pInterfaceGetP2pDescriptionHandle(targetHandle))
            assertEquals(HandleKind.P2P_INTERFACE, HandleRegistry.lookup(wrongKindDescriptionHandle)?.kind)

            val replacementDescription = description.copy(agentName = "replacement")
            val replacementTransport = P2PTransport(transportAddress = "memory://replacement")
            val replacementRequirements = P2PRequirements(maxTokens = 4321)
            val replacementDescriptionHandle = HandleRegistry.allocate(HandleKind.P2P_DESCRIPTOR, replacementDescription)
            val replacementTransportHandle = HandleRegistry.allocate(HandleKind.P2P_TRANSPORT, replacementTransport)
            val replacementRequirementsHandle = HandleRegistry.allocate(HandleKind.P2P_REQUIREMENTS, replacementRequirements)
            assertEquals(0, p2pInterfaceSetP2pDescriptionHandle(targetHandle, replacementDescriptionHandle))
            assertEquals(0, p2pInterfaceSetP2pTransportHandle(targetHandle, replacementTransportHandle))
            assertEquals(0, p2pInterfaceSetP2pRequirementsHandle(targetHandle, replacementRequirementsHandle))
            assertSame(replacementDescription, target.description)
            assertSame(replacementTransport, target.transport)
            assertSame(replacementRequirements, target.requirements)
            assertEquals(-2, p2pInterfaceSetP2pDescriptionHandle(targetHandle, replacementTransportHandle))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `P2P parent getter does not reuse a same-object handle of the wrong kind`()
    {
        TpipeNative.init(null)
        try {
            val parent = Pipeline()
            val wrongKindHandle = HandleRegistry.allocate(HandleKind.P2P_INTERFACE, parent)
            val childHandle = HandleRegistry.allocate(HandleKind.P2P_INTERFACE, StatefulObjectP2PInterface().apply {
                this.parent = parent
            })

            val parentRaw = p2pInterfaceGetParentP2PInterfaceHandle(childHandle)
            val parentEntry = HandleRegistry.lookup(TpipeHandle.fromRaw(parentRaw))

            assertNotEquals(wrongKindHandle.raw, parentRaw)
            assertSame(parent, parentEntry?.target)
            assertEquals(HandleKind.PIPELINE, parentEntry?.kind)
            assertEquals(HandleKind.P2P_INTERFACE, HandleRegistry.lookup(wrongKindHandle)?.kind)
        }

        finally {
            TpipeNative.shutdown()
        }
    }
}
