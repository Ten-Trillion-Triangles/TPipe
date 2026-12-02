package com.TTT

import com.TTT.P2P.ContextProtocol
import com.TTT.P2P.InMemoryP2PHostedRegistryStore
import com.TTT.P2P.P2PDescriptor
import com.TTT.P2P.P2PHostedListingKind
import com.TTT.P2P.P2PHostedListingMetadata
import com.TTT.P2P.P2PHostedRegistry
import com.TTT.P2P.P2PHostedRegistryClient
import com.TTT.P2P.P2PHostedRegistryListing
import com.TTT.P2P.P2PHostedRegistryPolicySettings
import com.TTT.P2P.P2PHostedRegistryPublishRequest
import com.TTT.P2P.P2PRegistry
import com.TTT.P2P.P2PRequest
import com.TTT.P2P.P2PRequirements
import com.TTT.P2P.P2PTransport
import com.TTT.P2P.P2PTrustedRegistryAdmissionPolicy
import com.TTT.P2P.P2PTrustedRegistrySource
import com.TTT.P2P.SupportedContentTypes
import com.TTT.P2P.DefaultP2PHostedRegistryPolicy
import com.TTT.PipeContextProtocol.Transport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class P2PRegistryTrustedRegistrySourceTest
{
    @Test
    fun trustedSourceAutoPullImportsAgentListings()
    {
        runBlocking {
            val transport = P2PTransport(Transport.Tpipe, "trusted-source-auto-pull")
            val hostedRegistry = hostedRegistry(transport)

            try
            {
                registerHostedRegistry(hostedRegistry, transport)
                publishAgentListing(transport, "trusted-agent", "Trusted Agent")

                P2PRegistry.addTrustedRegistrySource(
                    P2PTrustedRegistrySource(
                        sourceId = "trusted-source",
                        transport = transport,
                        autoPullOnRegister = true
                    )
                )

                assertTrue(P2PRegistry.listClientAgents().any { it.agentName == "trusted-agent" })
                assertTrue(P2PRegistry.requestTemplates.containsKey("trusted-agent"))
            }
            finally
            {
                P2PRegistry.clearTrustedRegistryImportState()
                P2PRegistry.remove(transport)
            }
        }
    }

    @Test
    fun trustedSourceAdmissionFilterRejectsListingsBeforeImport()
    {
        runBlocking {
            val transport = P2PTransport(Transport.Tpipe, "trusted-source-filter")
            val hostedRegistry = hostedRegistry(transport)

            try
            {
                registerHostedRegistry(hostedRegistry, transport)
                publishAgentListing(transport, "blocked-agent", "Blocked Agent")

                P2PRegistry.addTrustedRegistrySource(
                    P2PTrustedRegistrySource(
                        sourceId = "trusted-filter-source",
                        transport = transport,
                        admissionFilter = { _, listing ->
                            if(listing.publicDescriptor?.agentName == "blocked-agent") {
                                "blocked by test filter"
                            } else ""
                        }
                    )
                )

                P2PRegistry.pullTrustedRegistrySources()

                assertFalse(P2PRegistry.listClientAgents().any { it.agentName == "blocked-agent" })
            }
            finally
            {
                P2PRegistry.clearTrustedRegistryImportState()
                P2PRegistry.remove(transport)
            }
        }
    }

    @Test
    fun trustedSourceRefreshRemovesStaleImportedListings()
    {
        runBlocking {
            val transport = P2PTransport(Transport.Tpipe, "trusted-source-refresh")
            val hostedRegistry = hostedRegistry(transport)

            try
            {
                registerHostedRegistry(hostedRegistry, transport)
                val published = publishAgentListing(transport, "refresh-agent", "Refresh Agent")

                P2PRegistry.addTrustedRegistrySource(
                    P2PTrustedRegistrySource(
                        sourceId = "refresh-source",
                        transport = transport,
                        autoPullOnRegister = true
                    )
                )
                assertTrue(P2PRegistry.listClientAgents().any { it.agentName == "refresh-agent" })

                P2PHostedRegistryClient.removeListing(
                    transport = transport,
                    request = com.TTT.P2P.P2PHostedRegistryRemoveRequest(
                        listingId = published.listing!!.listingId,
                        leaseId = published.lease!!.leaseId
                    ),
                    authBody = "publisher-token"
                )

                P2PRegistry.pullTrustedRegistrySources()

                assertFalse(P2PRegistry.listClientAgents().any { it.agentName == "refresh-agent" })
            }
            finally
            {
                P2PRegistry.clearTrustedRegistryImportState()
                P2PRegistry.remove(transport)
            }
        }
    }

    @Test
    fun trustedSourceCollisionsAreRejectedAndRecorded()
    {
        runBlocking {
            val transport = P2PTransport(Transport.Tpipe, "trusted-source-collision")
            val hostedRegistry = hostedRegistry(transport)

            try
            {
                registerHostedRegistry(hostedRegistry, transport)
                publishAgentListing(transport, "collision-agent", "Collision Agent")

                P2PRegistry.loadAgents(
                    listOf(
                        P2PDescriptor(
                            agentName = "collision-agent",
                            agentDescription = "Manual agent",
                            transport = P2PTransport(Transport.Http, "https://example.com/manual"),
                            requiresAuth = false,
                            usesConverse = false,
                            allowsAgentDuplication = false,
                            allowsCustomContext = false,
                            allowsCustomAgentJson = false,
                            recordsInteractionContext = false,
                            recordsPromptContent = false,
                            allowsExternalContext = false,
                            contextProtocol = ContextProtocol.none,
                            supportedContentTypes = mutableListOf(SupportedContentTypes.text)
                        )
                    )
                )

                P2PRegistry.addTrustedRegistrySource(
                    P2PTrustedRegistrySource(
                        sourceId = "collision-source",
                        transport = transport,
                        autoPullOnRegister = true
                    )
                )

                val collisions = P2PRegistry.getTrustedRegistryImportCollisions()
                assertEquals(1, collisions.size)
                assertEquals("collision-agent", collisions.first().agentName)
            }
            finally
            {
                P2PRegistry.clearTrustedRegistryImportState()
                P2PRegistry.remove(transport)
            }
        }
    }

    @Test
    fun trustedSourceAutoRefreshTickerIsOptionalAndCanRefresh()
    {
        runBlocking {
            val transport = P2PTransport(Transport.Tpipe, "trusted-source-ticker")
            val hostedRegistry = hostedRegistry(transport)

            try
            {
                registerHostedRegistry(hostedRegistry, transport)
                val published = publishAgentListing(transport, "ticker-agent", "Ticker Agent")

                P2PRegistry.addTrustedRegistrySource(
                    P2PTrustedRegistrySource(
                        sourceId = "ticker-source",
                        transport = transport,
                        autoPullOnRegister = true
                    )
                )
                assertTrue(P2PRegistry.listClientAgents().any { it.agentName == "ticker-agent" })

                P2PRegistry.startTrustedRegistryAutoRefresh(50L)
                assertTrue(P2PRegistry.isTrustedRegistryAutoRefreshRunning())

                P2PHostedRegistryClient.removeListing(
                    transport = transport,
                    request = com.TTT.P2P.P2PHostedRegistryRemoveRequest(
                        listingId = published.listing!!.listingId,
                        leaseId = published.lease!!.leaseId
                    ),
                    authBody = "publisher-token"
                )

                delay(160L)

                assertFalse(P2PRegistry.listClientAgents().any { it.agentName == "ticker-agent" })
                P2PRegistry.stopTrustedRegistryAutoRefresh()
                assertFalse(P2PRegistry.isTrustedRegistryAutoRefreshRunning())
            }
            finally
            {
                P2PRegistry.clearTrustedRegistryImportState()
                P2PRegistry.remove(transport)
            }
        }
    }

    @Test
    fun trustedSourceAutoRefreshStopCompletesCancelledJob()
    {
        runBlocking {
            val refreshJobField = P2PRegistry::class.java.getDeclaredField("trustedRegistryRefreshJob")
                .apply { isAccessible = true }
            val refreshScopeField = P2PRegistry::class.java.getDeclaredField("trustedRegistryRefreshScope")
                .apply { isAccessible = true }

            try
            {
                P2PRegistry.startTrustedRegistryAutoRefresh(3_600_000L)
                val refreshJob = refreshJobField.get(P2PRegistry) as? Job
                val refreshScope = refreshScopeField.get(P2PRegistry) as kotlinx.coroutines.CoroutineScope

                assertTrue(refreshJob != null)
                yield()
                P2PRegistry.stopTrustedRegistryAutoRefresh()

                assertTrue(refreshJob.isCompleted)
                assertFalse(refreshScope.coroutineContext[Job]?.isActive == true)
            }

            finally
            {
                P2PRegistry.clearTrustedRegistryImportState()
            }
        }
    }

    @Test
    fun trustedSourceAdmissionCallbackCanStopItsOwnRefresh()
    {
        runBlocking {
            val transport = P2PTransport(Transport.Tpipe, "trusted-source-reentrant-stop")
            val callbackReturned = CompletableDeferred<Unit>()
            var refreshJob: Job? = null

            try
            {
                val hostedRegistry = hostedRegistry(transport)
                registerHostedRegistry(hostedRegistry, transport)
                publishAgentListing(transport, "reentrant-stop-agent", "Reentrant Stop Agent")
                P2PRegistry.addTrustedRegistrySource(
                    P2PTrustedRegistrySource(
                        sourceId = "reentrant-stop-source",
                        transport = transport,
                        admissionFilter = { _, _ ->
                            P2PRegistry.stopTrustedRegistryAutoRefresh()
                            callbackReturned.complete(Unit)
                            null
                        },
                    ),
                )

                P2PRegistry.startTrustedRegistryAutoRefresh(10L)
                val refreshJobField = P2PRegistry::class.java.getDeclaredField("trustedRegistryRefreshJob")
                    .apply { isAccessible = true }
                refreshJob = refreshJobField.get(P2PRegistry) as? Job
                assertTrue(refreshJob != null)

                withTimeout(5_000L) { callbackReturned.await() }
                withTimeout(5_000L) {
                    while(refreshJob?.isCompleted != true) delay(5L)
                }

                assertTrue(refreshJob?.isCompleted == true)
                assertFalse(P2PRegistry.isTrustedRegistryAutoRefreshRunning())
            }

            finally
            {
                P2PRegistry.clearTrustedRegistryImportState()
                P2PRegistry.remove(transport)
            }
        }
    }

    @Test
    fun trustedSourceAdmissionCallbackCanReenterStopWhileExternalStopJoins()
    {
        runBlocking {
            val transport = P2PTransport(Transport.Tpipe, "trusted-source-external-reentrant-stop")
            val callbackEntered = CountDownLatch(1)
            val allowCallbackToStop = CountDownLatch(1)
            val callbackStopCompleted = CountDownLatch(1)
            val stopperCompleted = CountDownLatch(1)
            val stopperFailure = AtomicReference<Throwable?>(null)
            var stopper: Thread? = null

            try
            {
                val hostedRegistry = hostedRegistry(transport)
                registerHostedRegistry(hostedRegistry, transport)
                publishAgentListing(transport, "external-reentrant-stop-agent", "External Reentrant Stop Agent")
                P2PRegistry.addTrustedRegistrySource(
                    P2PTrustedRegistrySource(
                        sourceId = "external-reentrant-stop-source",
                        transport = transport,
                        admissionFilter = { _, _ ->
                            callbackEntered.countDown()
                            allowCallbackToStop.await(5, TimeUnit.SECONDS)
                            P2PRegistry.stopTrustedRegistryAutoRefresh()
                            callbackStopCompleted.countDown()
                            null
                        },
                    ),
                )
                P2PRegistry.startTrustedRegistryAutoRefresh(10L)
                assertTrue(callbackEntered.await(5, TimeUnit.SECONDS), "refresh callback did not start")

                val externalStopper = Thread {
                    try
                    {
                        P2PRegistry.stopTrustedRegistryAutoRefresh()
                    }

                    catch(failure: Throwable)
                    {
                        stopperFailure.set(failure)
                    }

                    finally
                    {
                        stopperCompleted.countDown()
                    }
                }.apply {
                    isDaemon = true
                }

                stopper = externalStopper
                externalStopper.start()

                val waitDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while(externalStopper.state != Thread.State.WAITING &&
                    externalStopper.state != Thread.State.TIMED_WAITING &&
                    System.nanoTime() < waitDeadline
                )
                {
                    Thread.yield()
                }

                assertTrue(
                    externalStopper.state == Thread.State.WAITING ||
                        externalStopper.state == Thread.State.TIMED_WAITING,
                    "external stop did not reach its wait for refresh completion",
                )

                allowCallbackToStop.countDown()
                assertTrue(
                    callbackStopCompleted.await(5, TimeUnit.SECONDS),
                    "callback could not re-enter stop while external stop was waiting",
                )
                assertTrue(stopperCompleted.await(5, TimeUnit.SECONDS), "external stop did not complete")
                assertNull(stopperFailure.get(), stopperFailure.get()?.message)
                assertFalse(P2PRegistry.isTrustedRegistryAutoRefreshRunning())
            }

            finally
            {
                allowCallbackToStop.countDown()
                stopper?.takeIf { it.isAlive }?.interrupt()
                P2PRegistry.clearTrustedRegistryImportState()
                P2PRegistry.remove(transport)
            }
        }
    }

    @Test
    fun trustedSourceAdmissionPolicyCanRequireVerificationAndExposeProvenance()
    {
        runBlocking {
            val transport = P2PTransport(Transport.Tpipe, "trusted-source-provenance")
            val hostedRegistry = hostedRegistry(transport)

            try
            {
                registerHostedRegistry(hostedRegistry, transport)
                publishAgentListing(
                    transport = transport,
                    agentName = "verified-agent",
                    title = "Verified Agent",
                    attestationRef = "signed-agent"
                )

                P2PRegistry.addTrustedRegistrySource(
                    P2PTrustedRegistrySource(
                        sourceId = "verified-source",
                        transport = transport,
                        autoPullOnRegister = true,
                        admissionPolicy = P2PTrustedRegistryAdmissionPolicy(
                            requireVerificationEvidence = true,
                            sourceLabel = "public-registry"
                        )
                    )
                )

                val imported = P2PRegistry.listTrustedImportedAgents()
                assertEquals(1, imported.size)
                assertEquals("verified-agent", imported.first().agentName)
                assertEquals("signed-agent", imported.first().attestationRef)
                assertEquals("public-registry", imported.first().sourceLabel)
            }
            finally
            {
                P2PRegistry.clearTrustedRegistryImportState()
                P2PRegistry.remove(transport)
            }
        }
    }

    @Test
    fun trustedSourceStatusesTrackSuccessfulAndFailedPulls()
    {
        runBlocking {
            val transport = P2PTransport(Transport.Tpipe, "trusted-source-status")
            val hostedRegistry = hostedRegistry(transport)

            try
            {
                registerHostedRegistry(hostedRegistry, transport)
                publishAgentListing(transport, "status-agent", "Status Agent")

                P2PRegistry.addTrustedRegistrySource(
                    P2PTrustedRegistrySource(
                        sourceId = "status-source",
                        transport = transport,
                        autoPullOnRegister = true
                    )
                )

                val successStatus = P2PRegistry.getTrustedRegistrySourceStatuses()
                    .first { it.sourceId == "status-source" }
                assertTrue(successStatus.lastPullAttemptEpochMillis > 0L)
                assertTrue(successStatus.lastSuccessfulPullEpochMillis > 0L)
                assertEquals("", successStatus.lastFailureReason)
                assertEquals(1, successStatus.importedAgentCount)

                P2PRegistry.addTrustedRegistrySource(
                    P2PTrustedRegistrySource(
                        sourceId = "failing-source",
                        transport = P2PTransport(Transport.Tpipe, "missing-hosted-registry"),
                        autoPullOnRegister = true
                    )
                )

                val failureStatus = P2PRegistry.getTrustedRegistrySourceStatuses()
                    .first { it.sourceId == "failing-source" }
                assertTrue(failureStatus.lastPullAttemptEpochMillis > 0L)
                assertEquals(0, failureStatus.lastSuccessfulPullEpochMillis)
                assertTrue(failureStatus.lastFailureReason.isNotBlank())
            }
            finally
            {
                P2PRegistry.clearTrustedRegistryImportState()
                P2PRegistry.remove(transport)
            }
        }
    }

    private fun hostedRegistry(transport: P2PTransport): P2PHostedRegistry
    {
        return P2PHostedRegistry(
            registryName = transport.transportAddress,
            transport = transport,
            store = InMemoryP2PHostedRegistryStore(),
            policy = DefaultP2PHostedRegistryPolicy(
                P2PHostedRegistryPolicySettings(
                    authMechanism = { token -> token == "publisher-token" }
                )
            )
        )
    }

    private fun registerHostedRegistry(hostedRegistry: P2PHostedRegistry, transport: P2PTransport)
    {
        P2PRegistry.register(
            agent = hostedRegistry,
            transport = transport,
            descriptor = hostedRegistry.getP2pDescription(),
            requirements = hostedRegistry.getP2pRequirements()
        )
    }

    private suspend fun publishAgentListing(
        transport: P2PTransport,
        agentName: String,
        title: String,
        attestationRef: String = ""
    ): com.TTT.P2P.P2PHostedRegistryMutationResult
    {
        return P2PHostedRegistryClient.publishListing(
            transport = transport,
            authBody = "publisher-token",
            request = P2PHostedRegistryPublishRequest(
                requestedLeaseSeconds = 300,
                listing = P2PHostedRegistryListing(
                    kind = P2PHostedListingKind.AGENT,
                    metadata = P2PHostedListingMetadata(
                        title = title,
                        summary = "$title summary",
                        categories = mutableListOf("agents/general")
                    ),
                    publicDescriptor = P2PDescriptor(
                        agentName = agentName,
                        agentDescription = title,
                        transport = P2PTransport(
                            transportMethod = Transport.Http,
                            transportAddress = "https://example.com/$agentName"
                        ),
                        requiresAuth = false,
                        usesConverse = false,
                        allowsAgentDuplication = false,
                        allowsCustomContext = false,
                        allowsCustomAgentJson = false,
                        recordsInteractionContext = false,
                        recordsPromptContent = false,
                        allowsExternalContext = false,
                        contextProtocol = ContextProtocol.none,
                        supportedContentTypes = mutableListOf(SupportedContentTypes.text),
                        requestTemplate = P2PRequest()
                    ),
                    attestationRef = attestationRef
                )
            )
        )
    }

    @Test
    fun removeAndClearClientAgentsReconcileTrustedSourceMappingsAndSynchronization()
    {
        runBlocking {
            val transport = P2PTransport(Transport.Tpipe, "trusted-source-remove-clear")
            val hostedRegistry = hostedRegistry(transport)
            try
            {
                registerHostedRegistry(hostedRegistry, transport)
                val firstPublish = publishAgentListing(transport, "alpha-agent", "Alpha Agent")
                val secondPublish = publishAgentListing(transport, "beta-agent", "Beta Agent")
                assertTrue(firstPublish.accepted && secondPublish.accepted)

                P2PRegistry.addTrustedRegistrySource(
                    P2PTrustedRegistrySource(
                        sourceId = "source-remove-clear",
                        transport = transport,
                        autoPullOnRegister = true
                    )
                )

                assertEquals(2, P2PRegistry.listTrustedImportedAgents().size)
                assertEquals(
                    2,
                    P2PRegistry.getTrustedRegistrySourceStatuses()
                        .first { it.sourceId == "source-remove-clear" }
                        .importedAgentCount
                )

                // listingId != agentName ("alpha-agent"); must still remove trusted record & update count.
                assertTrue(P2PRegistry.removeClientAgent("alpha-agent"))
                val remaining = P2PRegistry.listTrustedImportedAgents()
                assertEquals(listOf("beta-agent"), remaining.map { it.agentName })
                assertEquals(
                    1,
                    P2PRegistry.getTrustedRegistrySourceStatuses()
                        .first { it.sourceId == "source-remove-clear" }
                        .importedAgentCount
                )

                // Re-pulling must cleanly re-import alpha-agent without desyncing tracking maps.
                P2PRegistry.pullTrustedRegistrySources(listOf("source-remove-clear"))
                assertEquals(setOf("alpha-agent", "beta-agent"), P2PRegistry.listTrustedImportedAgents().map { it.agentName }.toSet())

                P2PRegistry.clearClientAgents()
                assertTrue(P2PRegistry.listTrustedImportedAgents().isEmpty())
                assertEquals(
                    0,
                    P2PRegistry.getTrustedRegistrySourceStatuses()
                        .first { it.sourceId == "source-remove-clear" }
                        .importedAgentCount
                )

                // Concurrent remove/clear + pull/list must not throw ConcurrentModificationException.
                val errors = mutableListOf<Throwable>()
                val pullJob = launch(Dispatchers.Default) {
                    runCatching {
                        repeat(15) {
                            P2PRegistry.pullTrustedRegistrySources(listOf("source-remove-clear"))
                            P2PRegistry.listTrustedImportedAgents()
                        }
                    }.onFailure { synchronized(errors) { errors.add(it) } }
                }

                val mutateJob = launch(Dispatchers.Default) {
                    runCatching {
                        repeat(30) { idx ->
                            P2PRegistry.removeClientAgent(if(idx % 2 == 0) "alpha-agent" else "beta-agent")
                            if(idx % 7 == 0)
                            {
                                P2PRegistry.clearClientAgents()
                            }
                        }
                    }.onFailure { synchronized(errors) { errors.add(it) } }
                }

                pullJob.join()
                mutateJob.join()
                assertTrue(errors.isEmpty(), "Concurrent remove/clear/pull threw: $errors")
            }

            finally
            {
                P2PRegistry.clearTrustedRegistryImportState()
                P2PRegistry.remove(transport)
            }
        }
    }
}
