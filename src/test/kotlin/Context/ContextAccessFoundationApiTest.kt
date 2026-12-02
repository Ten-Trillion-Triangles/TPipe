package com.TTT.Context

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Guards the selected-main ContextAccess foundation before C routing is added. */
class ContextAccessFoundationApiTest
{
    @Test
    fun selectedMainContextAccessFoundationTypesArePresent()
    {
        val requiredTypes = listOf(
            "com.TTT.Context.ContextAccess",
            "com.TTT.Context.ContextAccessScope",
            "com.TTT.Context.ContextResourceMetadata",
            "com.TTT.Context.Persistence.ContextResourceMetadataBackend"
        )
        val missing = requiredTypes.filter { typeName ->
            runCatching { Class.forName(typeName) }.isFailure
        }

        assertTrue(missing.isEmpty(), "Missing selected-main ContextAccess foundation types: $missing")
    }

    @Test
    fun rootRightsAreSnapshottedAndAttenuationOnlyRemovesAuthority()
    {
        val selector = ContextResourceSelector.Resource("resource-a")
        val mutableReadableResources = mutableSetOf(selector)
        val root = ContextAccess.issueRootScope(
            ExecutionPrincipal("root"),
            ContextAccessRights(readableResources = mutableReadableResources)
        )

        mutableReadableResources.clear()
        assertEquals(setOf(selector), root.rights.readableResources)

        val attenuated = root.attenuate(
            ContextAccessRights(
                readableResources = setOf(ContextResourceSelector.Resource("resource-b")),
                delegable = true
            )
        )
        assertTrue(attenuated.rights.readableResources.isEmpty())
        assertEquals("root", attenuated.principal.id)
        assertTrue(!attenuated.rights.delegable)
    }

    @Test
    fun nestedScopeIntersectsRightsAndKeepsTheAmbientPrincipal()
    {
        val ambient = ContextAccess.issueRootScope(
            ExecutionPrincipal("ambient"),
            ContextAccessRights(readableResources = setOf(ContextResourceSelector.Resource("allowed")))
        )
        val requested = ContextAccess.issueRootScope(
            ExecutionPrincipal("requested"),
            ContextAccessRights(readableResources = setOf(ContextResourceSelector.Resource("other"))),
            ContextAccessEnforcementMode.REQUIRE_ENROLLMENT
        )

        ContextAccess.withScope(ambient)
        {
            ContextAccess.withScope(requested)
            {
                val effective = ContextAccess.currentScope()
                assertEquals("ambient", effective?.principal?.id)
                assertTrue(effective?.rights?.readableResources.isNullOrEmpty())
                assertEquals(ContextAccessEnforcementMode.REQUIRE_ENROLLMENT, effective?.enforcementMode)
            }

            assertEquals("ambient", ContextAccess.currentScope()?.principal?.id)
        }

        assertNull(ContextAccess.currentScope())
    }

    @Test
    fun coroutineScopeFollowsDispatcherAndRestoresThreadLocal()
    {
        runBlocking {
            val scope = ContextAccess.issueRootScope(
                ExecutionPrincipal("coroutine-agent"),
                ContextAccessRights()
            )
            assertNull(ContextAccess.currentScope())

            ContextAccess.withCoroutineScope(scope)
            {
                assertEquals("coroutine-agent", ContextAccess.currentScope()?.principal?.id)
                withContext(Dispatchers.Default)
                {
                    assertEquals("coroutine-agent", ContextAccess.currentScope()?.principal?.id)
                }
            }

            assertNull(ContextAccess.currentScope())
        }
    }

    @Test
    fun failedContainmentResolverCannotAddResourceAuthorityAndCancellationPropagates()
    {
        runBlocking {
            val parent = ContextAccess.issueRootScope(
                ExecutionPrincipal("parent"),
                ContextAccessRights(
                    readableResources = setOf(ContextResourceSelector.Boundary("boundary")),
                    delegable = true
                )
            )
            val requested = ContextAccessRights(
                readableResources = setOf(ContextResourceSelector.Resource("resource"))
            )
            val failed = parent.attenuateForResources(requested) { _, _ ->
                throw IllegalStateException("metadata unavailable")
            }

            assertTrue(failed.rights.readableResources.isEmpty())

            assertFailsWith<CancellationException> {
                ContextAccess.attenuateForResources(parent, requested) { _, _ ->
                    throw CancellationException("preserve cancellation")
                }
            }
        }
    }
}
