package com.TTT.Context

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ContextBankContextAccessTest
{
    @Test
    fun unscopedDenyPolicyRejectsContextWindowReadAndWrite()
    {
        val previousPolicy = ContextAccess.currentUnscopedPolicy()
        val key = "context-access-unscoped-${java.util.UUID.randomUUID()}"
        ContextAccess.setUnscopedPolicy(ContextAccessUnscopedPolicy.DENY)

        try
        {
            assertFailsWith<ContextAccessDeniedException>
            {
                ContextBank.getContextFromBank(key, copy = true, skipRemote = true)
            }

            assertFailsWith<ContextAccessDeniedException>
            {
                ContextBank.emplace(key, ContextWindow(), StorageMode.MEMORY_ONLY, skipRemote = true)
            }
        }

        finally
        {
            ContextAccess.setUnscopedPolicy(previousPolicy)
            ContextBank.evictFromMemory(key)
        }
    }

    @Test
    fun strictScopeDeniesReadBeforeRetrievalCallback()
    {
        val key = "context-access-read-${java.util.UUID.randomUUID()}"
        var callbackInvoked = false
        val scope = ContextAccess.issueRootScope(
            ExecutionPrincipal("reader"),
            ContextAccessRights(),
            ContextAccessEnforcementMode.REQUIRE_ENROLLMENT
        )
        ContextBank.registerRetrievalFunction(key)
        {
            callbackInvoked = true
            ContextWindow()
        }

        try
        {
            assertFailsWith<ContextAccessDeniedException> {
                runBlocking {
                    ContextAccess.withCoroutineScope(scope) {
                        ContextBank.getContextFromBankSuspend(key, copy = true, skipRemote = true)
                    }
                }
            }

            assertFalse(callbackInvoked, "Authorization must precede retrieval callbacks")
        }

        finally
        {
            ContextBank.removeRetrievalFunction(key)
        }
    }

    @Test
    fun strictScopeDeniesWriteBeforeWriteBackCallback()
    {
        val key = "context-access-write-${java.util.UUID.randomUUID()}"
        var callbackInvoked = false
        val scope = ContextAccess.issueRootScope(
            ExecutionPrincipal("writer"),
            ContextAccessRights(),
            ContextAccessEnforcementMode.REQUIRE_ENROLLMENT
        )
        ContextBank.registerWriteBackFunction(key)
        { _, _ ->
            callbackInvoked = true
            true
        }

        try
        {
            assertFailsWith<ContextAccessDeniedException> {
                runBlocking {
                    ContextAccess.withCoroutineScope(scope) {
                        ContextBank.emplaceSuspend(
                            key,
                            ContextWindow(),
                            StorageMode.MEMORY_ONLY,
                            skipRemote = true
                        )
                    }
                }
            }

            assertFalse(callbackInvoked, "Authorization must precede write-back callbacks")
        }

        finally
        {
            ContextBank.removeWriteBackFunction(key)
        }
    }

    @Test
    fun enrolledScopeAllowsOnlyMatchingReadsAndEnumeration()
    {
        runBlocking<Unit> {
            val allowedKey = "context-access-allowed-${java.util.UUID.randomUUID()}"
            val deniedKey = "context-access-denied-${java.util.UUID.randomUUID()}"
            val allowedResource = "resource-${java.util.UUID.randomUUID()}"
            val deniedResource = "resource-${java.util.UUID.randomUUID()}"
            val previousPolicy = ContextAccess.currentUnscopedPolicy()
            ContextAccess.setUnscopedPolicy(ContextAccessUnscopedPolicy.LEGACY_ALLOWED)

            try
            {
                ContextBank.emplace(allowedKey, ContextWindow(), StorageMode.MEMORY_ONLY, skipRemote = true)
                ContextBank.emplace(deniedKey, ContextWindow(), StorageMode.MEMORY_ONLY, skipRemote = true)
                ContextBank.registerResourceMetadataSuspend(
                    allowedKey,
                    ContextResourceMetadata(ContextResourceKind.CONTEXT_WINDOW, allowedResource)
                )
                ContextBank.registerResourceMetadataSuspend(
                    deniedKey,
                    ContextResourceMetadata(ContextResourceKind.CONTEXT_WINDOW, deniedResource)
                )
                val scope = ContextAccess.issueRootScope(
                    ExecutionPrincipal("enumerating-reader"),
                    ContextAccessRights(
                        readableResources = setOf(ContextResourceSelector.Resource(allowedResource)),
                        enumerableResources = setOf(ContextResourceSelector.Resource(allowedResource))
                    ),
                    ContextAccessEnforcementMode.REQUIRE_ENROLLMENT
                )

                ContextAccess.withCoroutineScope(scope)
                {
                    ContextBank.getContextFromBankSuspend(allowedKey, copy = true, skipRemote = true)
                    assertFailsWith<ContextAccessDeniedException>
                    {
                        ContextBank.getContextFromBankSuspend(deniedKey, copy = true, skipRemote = true)
                    }

                    val visibleKeys = ContextBank.getPageKeysSuspend(skipRemote = true)
                    assertTrue(allowedKey in visibleKeys)
                    assertFalse(deniedKey in visibleKeys)
                }
            }

            finally
            {
                ContextAccess.setUnscopedPolicy(previousPolicy)
                ContextBank.deleteContextWindowSuspend(allowedKey, skipRemote = true)
                ContextBank.deleteContextWindowSuspend(deniedKey, skipRemote = true)
            }
        }
    }

    @Test
    fun scopedMutableReferenceIsDeniedAndDeleteAuthorityControlsSidecarLifecycle()
    {
        runBlocking<Unit> {
            val key = "context-access-delete-${java.util.UUID.randomUUID()}"
            val resource = "resource-${java.util.UUID.randomUUID()}"
            val previousPolicy = ContextAccess.currentUnscopedPolicy()
            ContextAccess.setUnscopedPolicy(ContextAccessUnscopedPolicy.LEGACY_ALLOWED)
            try
            {
                val original = ContextWindow().apply { contextElements.add("protected") }
                ContextBank.emplace(key, original, StorageMode.MEMORY_ONLY, skipRemote = true)
                ContextBank.registerResourceMetadataSuspend(
                    key,
                    ContextResourceMetadata(ContextResourceKind.CONTEXT_WINDOW, resource)
                )

                val readScope = ContextAccess.issueRootScope(
                    ExecutionPrincipal("read-only"),
                    ContextAccessRights(readableResources = setOf(ContextResourceSelector.Resource(resource))),
                    ContextAccessEnforcementMode.REQUIRE_ENROLLMENT
                )
                ContextAccess.withCoroutineScope(readScope)
                {
                    assertFailsWith<ContextAccessDeniedException>
                    {
                        ContextBank.getContextFromBankSuspend(key, copy = false, skipRemote = true)
                    }

                    assertFailsWith<ContextAccessDeniedException>
                    {
                        ContextBank.deleteContextWindowSuspend(key, skipRemote = true)
                    }
                }

                val deleteScope = ContextAccess.issueRootScope(
                    ExecutionPrincipal("deleter"),
                    ContextAccessRights(deletableResources = setOf(ContextResourceSelector.Resource(resource))),
                    ContextAccessEnforcementMode.REQUIRE_ENROLLMENT
                )
                ContextAccess.withCoroutineScope(deleteScope)
                {
                    assertTrue(ContextBank.deleteContextWindowSuspend(key, skipRemote = true))
                }

                assertFalse(ContextBank.contextWindowExistsSuspend(key))
                assertTrue(
                    ContextBank.getResourceMetadataSuspend(key, ContextResourceKind.CONTEXT_WINDOW) == null
                )
            }

            finally
            {
                ContextAccess.setUnscopedPolicy(previousPolicy)
                ContextBank.deleteContextWindowSuspend(key, skipRemote = true)
            }
        }
    }

    @Test
    fun scopedMemoryEvictionRequiresDeletePermission()
    {
        runBlocking<Unit> {
            val key = "context-access-evict-${java.util.UUID.randomUUID()}"
            val resource = "resource-${java.util.UUID.randomUUID()}"
            try
            {
                ContextBank.configureCachePolicySuspend(CacheConfig(maxEntries = 100))
                ContextBank.emplaceSuspend(
                    key,
                    ContextWindow(),
                    StorageMode.DISK_WITH_CACHE,
                    skipRemote = true
                )
                ContextBank.registerResourceMetadataSuspend(
                    key,
                    ContextResourceMetadata(ContextResourceKind.CONTEXT_WINDOW, resource)
                )
                val readScope = ContextAccess.issueRootScope(
                    ExecutionPrincipal("cache-reader"),
                    ContextAccessRights(readableResources = setOf(ContextResourceSelector.Resource(resource)))
                )
                val cachedEntriesBeforeEviction = ContextBank.getCacheStatistics().memoryEntries

                ContextAccess.withCoroutineScope(readScope)
                {
                    assertFailsWith<ContextAccessDeniedException> { ContextBank.evictFromMemory(key) }
                }

                assertEquals(cachedEntriesBeforeEviction, ContextBank.getCacheStatistics().memoryEntries)
            }

            finally
            {
                ContextBank.deleteContextWindowSuspend(key, skipRemote = true)
                ContextBank.configureCachePolicySuspend(CacheConfig(maxEntries = 100))
            }
        }
    }

    @Test
    fun scopedAutomaticEvictionLeavesUnauthorizedPagesCached()
    {
        runBlocking<Unit> {
            val writableKey = "context-access-cache-write-${java.util.UUID.randomUUID()}"
            val protectedKey = "context-access-cache-protected-${java.util.UUID.randomUUID()}"
            val writableResource = "resource-${java.util.UUID.randomUUID()}"
            val protectedResource = "resource-${java.util.UUID.randomUUID()}"
            try
            {
                ContextBank.configureCachePolicySuspend(CacheConfig(maxEntries = 100))
                for((key, resource) in listOf(
                    writableKey to writableResource,
                    protectedKey to protectedResource
                ))
                {
                    ContextBank.emplaceSuspend(
                        key,
                        ContextWindow(),
                        StorageMode.DISK_WITH_CACHE,
                        skipRemote = true
                    )
                    ContextBank.registerResourceMetadataSuspend(
                        key,
                        ContextResourceMetadata(ContextResourceKind.CONTEXT_WINDOW, resource)
                    )
                }

                val writeScope = ContextAccess.issueRootScope(
                    ExecutionPrincipal("cache-writer"),
                    ContextAccessRights(
                        deletableResources = setOf(ContextResourceSelector.Resource(writableResource))
                    ),
                    ContextAccessEnforcementMode.REQUIRE_ENROLLMENT
                )
                val cachedEntriesBeforeEviction = ContextBank.getCacheStatistics().memoryEntries

                ContextAccess.withCoroutineScope(writeScope)
                {
                    ContextBank.configureCachePolicySuspend(CacheConfig(maxEntries = 1))
                }

                assertTrue(ContextBank.contextWindowExistsSuspend(writableKey))
                assertTrue(ContextBank.contextWindowExistsSuspend(protectedKey))
                assertEquals(
                    cachedEntriesBeforeEviction - 1,
                    ContextBank.getCacheStatistics().memoryEntries,
                    "Only the specifically authorized page should leave the cache"
                )
            }

            finally
            {
                ContextBank.deleteContextWindowSuspend(writableKey, skipRemote = true)
                ContextBank.deleteContextWindowSuspend(protectedKey, skipRemote = true)
                ContextBank.configureCachePolicySuspend(CacheConfig(maxEntries = 100))
            }
        }
    }

    @Test
    fun scopedClearCacheRetainsEntriesWithoutDeletePermission()
    {
        runBlocking<Unit> {
            val key = "context-access-cache-clear-${java.util.UUID.randomUUID()}"
            val resource = "resource-${java.util.UUID.randomUUID()}"
            try
            {
                ContextBank.configureCachePolicySuspend(CacheConfig(maxEntries = 100))
                ContextBank.emplaceSuspend(
                    key,
                    ContextWindow(),
                    StorageMode.DISK_WITH_CACHE,
                    skipRemote = true
                )
                ContextBank.registerResourceMetadataSuspend(
                    key,
                    ContextResourceMetadata(ContextResourceKind.CONTEXT_WINDOW, resource)
                )
                val cachedEntriesBeforeClear = ContextBank.getCacheStatistics().memoryEntries
                val readScope = ContextAccess.issueRootScope(
                    ExecutionPrincipal("cache-reader"),
                    ContextAccessRights(readableResources = setOf(ContextResourceSelector.Resource(resource)))
                )

                ContextAccess.withCoroutineScope(readScope)
                {
                    ContextBank.clearCacheSuspend()
                }

                assertTrue(ContextBank.contextWindowExistsSuspend(key))
                assertEquals(
                    cachedEntriesBeforeClear,
                    ContextBank.getCacheStatistics().memoryEntries,
                    "Cache clear without DELETE authority must retain the in-memory entry"
                )
            }

            finally
            {
                ContextBank.deleteContextWindowSuspend(key, skipRemote = true)
                ContextBank.configureCachePolicySuspend(CacheConfig(maxEntries = 100))
            }
        }
    }

    @Test
    fun synchronousBankedContextClearHonorsEnrolledWriteScope()
    {
        runBlocking<Unit> {
            val resource = "resource-${java.util.UUID.randomUUID()}"
            val previousPolicy = ContextAccess.currentUnscopedPolicy()
            try
            {
                ContextBank.updateBankedContextSuspend(
                    ContextWindow().apply { contextElements.add("before-clear") }
                )
                ContextBank.registerResourceMetadataSuspend(
                    "<banked-context>",
                    ContextResourceMetadata(ContextResourceKind.BANKED_CONTEXT, resource)
                )
                ContextAccess.setUnscopedPolicy(ContextAccessUnscopedPolicy.DENY)
                val writer = ContextAccess.issueRootScope(
                    ExecutionPrincipal("banked-context-writer"),
                    ContextAccessRights(writableResources = setOf(ContextResourceSelector.Resource(resource))),
                    ContextAccessEnforcementMode.REQUIRE_ENROLLMENT
                )

                ContextAccess.withScope(writer)
                {
                    ContextBank.clearBankedContext()
                }

                ContextAccess.setUnscopedPolicy(previousPolicy)
                assertTrue(ContextBank.getBankedContextWindowSuspend().contextElements.isEmpty())
            }

            finally
            {
                ContextAccess.setUnscopedPolicy(previousPolicy)
                ContextBank.deleteResourceMetadataSuspend(
                    "<banked-context>",
                    ContextResourceKind.BANKED_CONTEXT
                )
                ContextBank.updateBankedContextSuspend(ContextWindow())
            }
        }
    }

    @Test
    fun invalidMetadataDenialUsesTheAttemptedMutationOperation()
    {
        runBlocking<Unit> {
            val key = "context-access-invalid-metadata-${java.util.UUID.randomUUID()}"
            val sidecar = File(LocalContextResourceMetadataStore.sidecarPath(ContextResourceKind.CONTEXT_WINDOW, key))
            sidecar.parentFile?.mkdirs()
            sidecar.writeText("""{"resourceKind":"CONTEXT_WINDOW","resourceId":"invalid"}""")
            val scope = ContextAccess.issueRootScope(
                ExecutionPrincipal("invalid-metadata-writer"),
                ContextAccessRights(),
                ContextAccessEnforcementMode.REQUIRE_ENROLLMENT
            )

            try
            {
                val denial = assertFailsWith<ContextAccessDeniedException>
                {
                    ContextAccess.withCoroutineScope(scope)
                    {
                        ContextBank.emplaceSuspend(
                            key,
                            ContextWindow(),
                            StorageMode.MEMORY_ONLY,
                            skipRemote = true
                        )
                    }
                }

                assertEquals(ContextAccessOperation.WRITE, denial.operation)
                assertEquals(ContextAccessDenialReason.INVALID_METADATA, denial.reason)
            }

            finally
            {
                sidecar.delete()
            }
        }
    }

    @Test
    fun contextLockMaintenanceDoesNotExposeThePublicMutableReferencePath()
    {
        runBlocking<Unit> {
            val pageKey = "context-access-lock-page-${java.util.UUID.randomUUID()}"
            val lockKey = "context-access-lock-${java.util.UUID.randomUUID()}"
            val resource = "resource-${java.util.UUID.randomUUID()}"
            try
            {
                ContextBank.emplaceSuspend(
                    pageKey,
                    ContextWindow(),
                    StorageMode.MEMORY_ONLY,
                    skipRemote = true
                )
                ContextBank.registerResourceMetadataSuspend(
                    pageKey,
                    ContextResourceMetadata(ContextResourceKind.CONTEXT_WINDOW, resource)
                )
                val writer = ContextAccess.issueRootScope(
                    ExecutionPrincipal("context-lock-writer"),
                    ContextAccessRights(writableResources = setOf(ContextResourceSelector.Resource(resource))),
                    ContextAccessEnforcementMode.REQUIRE_ENROLLMENT
                )

                ContextAccess.withCoroutineScope(writer)
                {
                    ContextLock.addLockSuspend(lockKey, pageKey, isPageKey = false, skipRemote = true)
                }

                assertTrue(ContextBank.getContextFromBankSuspend(pageKey, skipRemote = true)
                    .metaData["isLocked"] == true)
            }

            finally
            {
                ContextLock.removeLockSuspend(lockKey, skipRemote = true)
                ContextBank.deleteContextWindowSuspend(pageKey, skipRemote = true)
            }
        }
    }

    @Test
    fun typedCreateRequiresCreateAuthorityAndEnrollsTheStoredSnapshot()
    {
        runBlocking<Unit> {
            val key = "context-access-create-${java.util.UUID.randomUUID()}"
            val deniedKey = "context-access-create-denied-${java.util.UUID.randomUUID()}"
            val resource = "resource-${java.util.UUID.randomUUID()}"
            val deniedResource = "resource-${java.util.UUID.randomUUID()}"
            val suppliedWindow = ContextWindow().apply { contextElements.add("initial") }
            try
            {
                val createScope = ContextAccess.issueRootScope(
                    ExecutionPrincipal("creator"),
                    ContextAccessRights(
                        creatableResources = setOf(ContextResourceSelector.Resource(resource)),
                        readableResources = setOf(ContextResourceSelector.Resource(resource))
                    ),
                    ContextAccessEnforcementMode.REQUIRE_ENROLLMENT
                )
                ContextAccess.withCoroutineScope(createScope)
                {
                    ContextBank.createContextWindowSuspend(
                        key,
                        ContextResourceMetadata(ContextResourceKind.CONTEXT_WINDOW, resource),
                        suppliedWindow,
                        StorageMode.MEMORY_ONLY,
                        skipRemote = true
                    )
                    suppliedWindow.contextElements.add("caller-mutation")
                    assertEquals(
                        listOf("initial"),
                        ContextBank.getContextFromBankSuspend(key, skipRemote = true).contextElements
                    )
                }

                val readOnlyScope = ContextAccess.issueRootScope(
                    ExecutionPrincipal("non-creator"),
                    ContextAccessRights(readableResources = setOf(ContextResourceSelector.Resource(deniedResource))),
                    ContextAccessEnforcementMode.REQUIRE_ENROLLMENT
                )
                assertFailsWith<ContextAccessDeniedException>
                {
                    ContextAccess.withCoroutineScope(readOnlyScope)
                    {
                        ContextBank.createContextWindowSuspend(
                            deniedKey,
                            ContextResourceMetadata(ContextResourceKind.CONTEXT_WINDOW, deniedResource),
                            ContextWindow(),
                            StorageMode.MEMORY_ONLY,
                            skipRemote = true
                        )
                    }
                }

                assertFalse(ContextBank.contextWindowExistsSuspend(deniedKey))
            }

            finally
            {
                ContextBank.deleteContextWindowSuspend(key, skipRemote = true)
                ContextBank.deleteContextWindowSuspend(deniedKey, skipRemote = true)
            }
        }
    }

    @Test
    fun typedTodoCreateRequiresCreateAuthorityAndEnrollsTheStoredSnapshot()
    {
        runBlocking<Unit> {
            val key = "context-access-todo-create-${java.util.UUID.randomUUID()}"
            val deniedKey = "context-access-todo-create-denied-${java.util.UUID.randomUUID()}"
            val resource = "resource-${java.util.UUID.randomUUID()}"
            val deniedResource = "resource-${java.util.UUID.randomUUID()}"
            val suppliedTodo = TodoList().apply {
                tasks.tasks.add(TodoListTask(1, "initial"))
            }

            try
            {
                val createScope = ContextAccess.issueRootScope(
                    ExecutionPrincipal("todo-creator"),
                    ContextAccessRights(
                        creatableResources = setOf(ContextResourceSelector.Resource(resource)),
                        readableResources = setOf(ContextResourceSelector.Resource(resource))
                    ),
                    ContextAccessEnforcementMode.REQUIRE_ENROLLMENT
                )
                ContextAccess.withCoroutineScope(createScope)
                {
                    ContextBank.createTodoListSuspend(
                        key,
                        ContextResourceMetadata(ContextResourceKind.TODO_LIST, resource),
                        suppliedTodo,
                        StorageMode.MEMORY_ONLY,
                        skipRemote = true
                    )
                    suppliedTodo.tasks.tasks.add(TodoListTask(2, "caller-mutation"))
                    assertEquals(
                        listOf("initial"),
                        ContextBank.getPagedTodoListSuspend(key, skipRemote = true).tasks.tasks.map { it.task }
                    )
                }

                val readOnlyScope = ContextAccess.issueRootScope(
                    ExecutionPrincipal("todo-non-creator"),
                    ContextAccessRights(readableResources = setOf(ContextResourceSelector.Resource(deniedResource))),
                    ContextAccessEnforcementMode.REQUIRE_ENROLLMENT
                )
                assertFailsWith<ContextAccessDeniedException>
                {
                    ContextAccess.withCoroutineScope(readOnlyScope)
                    {
                        ContextBank.createTodoListSuspend(
                            deniedKey,
                            ContextResourceMetadata(ContextResourceKind.TODO_LIST, deniedResource),
                            TodoList(),
                            StorageMode.MEMORY_ONLY,
                            skipRemote = true
                        )
                    }
                }

                assertFalse(ContextBank.todoListExistsSuspend(deniedKey))
            }

            finally
            {
                ContextBank.deleteTodoListSuspend(key, skipRemote = true)
                ContextBank.deleteTodoListSuspend(deniedKey, skipRemote = true)
            }
        }
    }
}
