package com.TTT.P2P

import com.TTT.Pipe.DummyPipe
import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.Pipe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Verifies [P2PRegistry.factory] acts as the fallback factory in [P2PConcurrencyMode.ISOLATED]
 * when an agent does not supply its own per-agent factory, while per-agent factories keep precedence.
 */
class P2PRegistryDefaultFactoryTest
{
    private val defaultTransport = P2PTransport(transportAddress = "test://default-factory-agent")
    private val overrideTransport = P2PTransport(transportAddress = "test://override-factory-agent")

    private fun testDescriptor(name: String, transport: P2PTransport): P2PDescriptor = P2PDescriptor(
        agentName = name,
        agentDescription = "Test agent",
        transport = transport,
        requiresAuth = false,
        usesConverse = false,
        allowsAgentDuplication = true,
        allowsCustomContext = true,
        allowsCustomAgentJson = true,
        recordsInteractionContext = false,
        recordsPromptContent = false,
        allowsExternalContext = true,
        contextProtocol = ContextProtocol.none
    )

    @AfterEach
    fun tearDown()
    {
        P2PRegistry.factory = null
        P2PRegistry.remove(defaultTransport)
        P2PRegistry.remove(overrideTransport)
    }

    @Test
    fun `isolated dispatch uses global P2PRegistry factory when agent factory is null`() = runBlocking {
        var globalCalls = 0
        P2PRegistry.factory = {
            globalCalls += 1
            object : Pipe()
            {
                override fun truncateModuleContext(): Pipe = this

                override suspend fun generateText(promptInjector: String): String = promptInjector

                override suspend fun executeP2PRequest(request: P2PRequest): P2PResponse
                {
                    return P2PResponse(output = MultimodalContent(text = "from-global-$globalCalls"))
                }
            }
        }

        val placeholder = DummyPipe()
        P2PRegistry.register(
            agent = placeholder,
            transport = defaultTransport,
            descriptor = testDescriptor("default-factory-agent", defaultTransport),
            requirements = P2PRequirements(allowExternalConnections = true),
            concurrencyMode = P2PConcurrencyMode.ISOLATED
        )

        val response = P2PRegistry.executeP2pRequest(
            P2PRequest(transport = defaultTransport, prompt = MultimodalContent(text = "ping"))
        )

        assertEquals(1, globalCalls)
        assertEquals("from-global-1", response.output?.text)
    }

    @Test
    fun `per-agent factory takes precedence over global P2PRegistry factory`() = runBlocking {
        var globalCalls = 0
        var agentCalls = 0
        P2PRegistry.factory = {
            globalCalls += 1
            DummyPipe()
        }

        P2PRegistry.register(
            factory = {
                agentCalls += 1
                object : Pipe()
                {
                    override fun truncateModuleContext(): Pipe = this

                    override suspend fun generateText(promptInjector: String): String = promptInjector

                    override suspend fun executeP2PRequest(request: P2PRequest): P2PResponse
                    {
                        return P2PResponse(output = MultimodalContent(text = "from-agent-$agentCalls"))
                    }
                }
            },
            transport = overrideTransport,
            descriptor = testDescriptor("override-factory-agent", overrideTransport),
            requirements = P2PRequirements(allowExternalConnections = true)
        )

        val response = P2PRegistry.executeP2pRequest(
            P2PRequest(transport = overrideTransport, prompt = MultimodalContent(text = "ping"))
        )

        assertEquals(0, globalCalls)
        assertEquals(1, agentCalls)
        assertEquals("from-agent-1", response.output?.text)
    }
}
