package com.TTT.Native

import com.TTT.Config.TPipeConfig
import com.TTT.Context.ContextBank
import com.TTT.Context.ContextResourceKind
import com.TTT.Context.ContextResourceMetadata
import com.TTT.Context.ContextWindow
import com.TTT.Context.StorageMode
import com.TTT.Context.TodoList
import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipeline.Pipeline
import com.TTT.Util.serialize
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Guards the native boundary for TPipe's selected-main ContextAccess APIs. */
class ContextAccessAbiSurfaceTest
{
    @Test
    fun contextAccessAndScopedContextBankEntrypointsAreExported()
    {
        val requiredEntrypoints = listOf(
            "TPipe_ContextAccess_issueRootScopeJson",
            "TPipe_ContextAccess_attenuateScopeJson",
            "TPipe_ContextAccess_attenuateScopeForResourcesJson",
            "TPipe_ContextAccess_getScopeJson",
            "TPipe_ContextAccess_releaseScope",
            "TPipe_ContextAccess_setUnscopedPolicy",
            "TPipe_ContextAccess_getUnscopedPolicy",
            "TPipe_ContextBank_registerResourceMetadataJson",
            "TPipe_ContextBank_getResourceMetadataJson",
            "TPipe_ContextBank_deleteResourceMetadata",
            "TPipe_ContextBank_getBankedContextScopedJson",
            "TPipe_ContextBank_updateBankedContextScopedJson",
            "TPipe_ContextBank_swapBankScoped",
            "TPipe_ContextBank_getContextFromBankScopedJson",
            "TPipe_ContextBank_createContextWindowScopedJson",
            "TPipe_ContextBank_emplaceSuspendModeScopedJson",
            "TPipe_ContextBank_deleteContextWindowScoped",
            "TPipe_ContextBank_getPageKeysScopedJson",
            "TPipe_ContextBank_getPagedTodoListScopedJson",
            "TPipe_ContextBank_emplaceTodoListSuspendScopedJson",
            "TPipe_ContextBank_createTodoListScopedJson",
            "TPipe_ContextBank_deleteTodoListScoped",
            "TPipe_ContextBank_getTodoListKeysScopedJson",
            "TPipe_Pipeline_executeScoped",
            "TPipe_Pipeline_executeTextScoped",
            "TPipe_Pipeline_executeContentScoped",
            "TPipe_Pipeline_executeWithCompletionCallbackScoped",
            "TPipe_Pipeline_executeWithPipelineCompletionCallbackScoped",
        )
        val methods = Class.forName("com.TTT.Native.TPipeBootstrap").methods
            .map { it.name }
            .toSet()
        val missing = requiredEntrypoints.filterNot(methods::contains)

        assertTrue(missing.isEmpty(), "Missing ContextAccess native entrypoints: $missing")
    }

    @Test
    fun strictReadAttenuationEnumerationAndUnscopedDenyPreserveJvmAuthorization()
    {
        val previousConfigDir = TPipeConfig.configDir
        val previousInstanceId = TPipeConfig.instanceID
        val previousPolicy = com.TTT.Context.ContextAccess.currentUnscopedPolicy()
        val sandbox = Files.createTempDirectory("tpipe-context-access-abi-").toFile()
        val suffix = java.util.UUID.randomUUID().toString()
        TPipeConfig.configDir = sandbox.absolutePath
        TPipeConfig.instanceID = "abi-$suffix"
        val allowedKey = "allowed-$suffix"
        val deniedKey = "denied-$suffix"
        val unregisteredKey = "unregistered-$suffix"
        var rootScope = 0L
        var childScope = 0L
        try
        {
            runBlocking {
                ContextBank.emplaceSuspend(allowedKey, ContextWindow(), StorageMode.MEMORY_ONLY, skipRemote = true)
                ContextBank.emplaceSuspend(deniedKey, ContextWindow(), StorageMode.MEMORY_ONLY, skipRemote = true)
                ContextBank.emplaceSuspend(unregisteredKey, ContextWindow(), StorageMode.MEMORY_ONLY, skipRemote = true)
                ContextBank.registerResourceMetadataSuspend(
                    allowedKey,
                    ContextResourceMetadata(ContextResourceKind.CONTEXT_WINDOW, "resource-allowed-$suffix")
                )
                ContextBank.registerResourceMetadataSuspend(
                    deniedKey,
                    ContextResourceMetadata(ContextResourceKind.CONTEXT_WINDOW, "resource-denied-$suffix")
                )
            }

            val allowedResource = "resource-allowed-$suffix"
            val rights = """{"readableResources":[{"resource":"$allowedResource"}],"enumerableResources":[{"resource":"$allowedResource"}],"delegable":true}"""
            rootScope = NativeBridge.contextAccessIssueRootScopeJson(
                "host-é-$suffix".toByteArray(StandardCharsets.UTF_8),
                rights.toByteArray(StandardCharsets.UTF_8),
                1
            )
            assertNotEquals(0L, rootScope)

            val scopeJson = bridgeString { buffer, size -> NativeBridge.contextAccessGetScopeJson(rootScope, buffer, size) }
            assertEquals(0, scopeJson.first)
            assertTrue(scopeJson.second.contains("host-é-$suffix"), "C-bound scope JSON must preserve UTF-8 principal IDs")
            assertTrue(scopeJson.second.contains("REQUIRE_ENROLLMENT"))

            childScope = NativeBridge.contextAccessAttenuateScopeJson(
                rootScope,
                """{"readableResources":[{"resource":"not-granted-$suffix"}]}""".toByteArray(StandardCharsets.UTF_8)
            )
            assertNotEquals(0L, childScope)

            assertEquals(
                0,
                NativeBridge.contextBankGetContextFromBankScopedJson(
                    rootScope, allowedKey.toByteArray(), 1, 1, null, intArrayOf(0)
                )
            )
            assertEquals(
                -105,
                NativeBridge.contextBankGetContextFromBankScopedJson(
                    rootScope, deniedKey.toByteArray(), 1, 1, null, intArrayOf(0)
                )
            )
            assertEquals(
                -105,
                NativeBridge.contextBankGetContextFromBankScopedJson(
                    rootScope, unregisteredKey.toByteArray(), 1, 1, null, intArrayOf(0)
                )
            )
            assertEquals(
                -105,
                NativeBridge.contextBankGetContextFromBankScopedJson(
                    childScope, allowedKey.toByteArray(), 1, 1, null, intArrayOf(0)
                )
            )

            val visibleKeys = bridgeString { buffer, size -> NativeBridge.contextBankGetPageKeysScopedJson(rootScope, 1, buffer, size) }
            assertEquals(0, visibleKeys.first)
            assertTrue(visibleKeys.second.contains(allowedKey))
            assertFalse(visibleKeys.second.contains(deniedKey))
            assertFalse(visibleKeys.second.contains(unregisteredKey))

            assertEquals(0, NativeBridge.contextAccessSetUnscopedPolicy(1))
            assertEquals(1, NativeBridge.contextAccessGetUnscopedPolicy())
            assertEquals(
                -105,
                NativeBridge.contextBankGetContextFromBankSuspendJson(
                    allowedKey.toByteArray(), 1, 1, null, intArrayOf(0)
                ),
                "Existing no-scope ABI calls must honor the JVM's deny policy"
            )
            assertEquals(
                -105,
                NativeBridge.contextBankGetBankedContextJson(null, intArrayOf(0)),
                "Banked-context reads must preserve the typed denial status"
            )
            assertEquals(
                -105,
                NativeBridge.contextBankGetBankedContextWindowJson(null, intArrayOf(0)),
                "Compatibility banked-context reads must preserve the typed denial status"
            )
            assertEquals(
                -105,
                NativeBridge.contextBankGetContextJson(allowedKey.toByteArray(), null, intArrayOf(0)),
                "Legacy ContextBank page reads must preserve the typed denial status"
            )
            assertEquals(
                -105,
                NativeBridge.contextBankGetContextFromBankJson(
                    allowedKey.toByteArray(), 1, 1, null, intArrayOf(0)
                ),
                "The legacy non-suspend ContextBank page read must preserve the typed denial status"
            )
            assertEquals(
                -105,
                NativeBridge.contextBankSwapBankSuspend(allowedKey.toByteArray(), 1),
                "Suspend-safe bank swaps must preserve the typed denial status"
            )
            assertEquals(
                -105,
                NativeBridge.contextBankDeleteKey(allowedKey.toByteArray(), 1),
                "Legacy suspend-safe page deletion must preserve the typed denial status"
            )
            assertEquals(
                -105,
                NativeBridge.contextBankEmplaceSuspendModeJson(
                    "new-$suffix".toByteArray(), "{}".toByteArray(), StorageMode.MEMORY_ONLY.ordinal, 1, 0
                ),
                "Legacy suspend-safe page creation must preserve the typed denial status"
            )
            assertEquals(
                -105,
                NativeBridge.contextBankUpdateBankedContextSuspendJson("{}".toByteArray()),
                "Legacy banked-context writes must preserve the typed denial status"
            )
            assertEquals(
                -105,
                NativeBridge.contextBankGetPagedTodoListSuspendJson(
                    allowedKey.toByteArray(), 1, 1, null, intArrayOf(0)
                ),
                "Suspend-safe TodoList reads must preserve the typed denial status"
            )
            assertEquals(
                -105,
                NativeBridge.contextBankGetPageKeysJsonWithSkipRemote(1, null, intArrayOf(0)),
                "The explicit skipRemote page enumeration overload must preserve the typed denial status"
            )
            assertEquals(
                -105,
                NativeBridge.contextBankGetBankedContextWindowJsonWithCopy(1, null, intArrayOf(0)),
                "The copy-selecting banked-context overload must preserve the typed denial status"
            )
            assertEquals(
                -105,
                NativeBridge.contextBankGetBankedContextReferenceHandle(),
                "Unsafe banked-context reference retrieval must preserve the typed denial status"
            )
            assertEquals(-105, NativeBridge.contextBankEvictFromMemory(allowedKey.toByteArray()))
            assertEquals(-105, NativeBridge.contextBankEvictAllFromMemory())
            assertEquals(-105, NativeBridge.contextBankClearCache())
            assertEquals(
                -105,
                NativeBridge.contextBankGetPageKeysJson(null, intArrayOf(0)),
                "Legacy key enumeration must preserve the typed denial status"
            )
            assertEquals("TPIPE_ERR_ACCESS_DENIED", TpipeNative.errorName(-105))
        }

        finally
        {
            if(childScope != 0L) NativeBridge.contextAccessReleaseScope(childScope)
            if(rootScope != 0L) NativeBridge.contextAccessReleaseScope(rootScope)
            TPipeConfig.configDir = previousConfigDir
            TPipeConfig.instanceID = previousInstanceId
            com.TTT.Context.ContextAccess.setUnscopedPolicy(previousPolicy)
            runCatching {
                runBlocking {
                    ContextBank.deleteContextWindowSuspend(allowedKey, skipRemote = true)
                    ContextBank.deleteContextWindowSuspend(deniedKey, skipRemote = true)
                    ContextBank.deleteContextWindowSuspend(unregisteredKey, skipRemote = true)
                }
            }

            sandbox.deleteRecursively()
        }
    }

    @Test
    fun scopedTypedCreationAndTodoListOperationsKeepTheirJvmSemantics()
    {
        val previousConfigDir = TPipeConfig.configDir
        val previousInstanceId = TPipeConfig.instanceID
        val sandbox = Files.createTempDirectory("tpipe-context-create-abi-").toFile()
        val suffix = java.util.UUID.randomUUID().toString()
        TPipeConfig.configDir = sandbox.absolutePath
        TPipeConfig.instanceID = "abi-$suffix"
        val contextKey = "create-context-$suffix"
        val todoKey = "create-todo-$suffix"
        var contextScope = 0L
        var todoScope = 0L
        try
        {
            val contextResource = "context-resource-$suffix"
            contextScope = NativeBridge.contextAccessIssueRootScopeJson(
                "context-host".toByteArray(),
                """{"creatableResources":[{"resource":"$contextResource"}],"readableResources":[{"resource":"$contextResource"}],"deletableResources":[{"resource":"$contextResource"}]}""".toByteArray(),
                1
            )
            assertNotEquals(0L, contextScope)
            val metadata = """{"resourceKind":"CONTEXT_WINDOW","resourceId":"$contextResource","schemaVersion":1}"""
            assertEquals(
                0,
                NativeBridge.contextBankCreateContextWindowScopedJson(
                    contextScope,
                    contextKey.toByteArray(),
                    metadata.toByteArray(),
                    "{}".toByteArray(),
                    StorageMode.MEMORY_ONLY.ordinal,
                    1
                )
            )
            assertEquals(
                1,
                NativeBridge.contextBankDeleteContextWindowScoped(contextScope, contextKey.toByteArray(), 1)
            )

            val todoResource = "todo-resource-$suffix"
            todoScope = NativeBridge.contextAccessIssueRootScopeJson(
                "todo-host".toByteArray(),
                """{"creatableResources":[{"resource":"$todoResource"}],"readableResources":[{"resource":"$todoResource"}],"deletableResources":[{"resource":"$todoResource"}],"enumerableResources":[{"resource":"$todoResource"}]}""".toByteArray(),
                1
            )
            assertNotEquals(0L, todoScope)
            val todoMetadata = """{"resourceKind":"TODO_LIST","resourceId":"$todoResource","schemaVersion":1}"""
            assertEquals(
                0,
                NativeBridge.contextBankCreateTodoListScopedJson(
                    todoScope,
                    todoKey.toByteArray(),
                    todoMetadata.toByteArray(),
                    serialize(TodoList()).toByteArray(),
                    StorageMode.MEMORY_ONLY.ordinal,
                    1
                )
            )
            assertEquals(
                0,
                NativeBridge.contextBankGetPagedTodoListScopedJson(todoScope, todoKey.toByteArray(), 1, 1, null, intArrayOf(0))
            )
            val visibleTodos = bridgeString { buffer, size -> NativeBridge.contextBankGetTodoListKeysScopedJson(todoScope, 1, buffer, size) }
            assertEquals(0, visibleTodos.first)
            assertTrue(visibleTodos.second.contains(todoKey))
            assertEquals(1, NativeBridge.contextBankDeleteTodoListScoped(todoScope, todoKey.toByteArray(), 1))
        }

        finally
        {
            if(contextScope != 0L) NativeBridge.contextAccessReleaseScope(contextScope)
            if(todoScope != 0L) NativeBridge.contextAccessReleaseScope(todoScope)
            TPipeConfig.configDir = previousConfigDir
            TPipeConfig.instanceID = previousInstanceId
            runCatching {
                runBlocking {
                    ContextBank.deleteContextWindowSuspend(contextKey, skipRemote = true)
                    ContextBank.deleteTodoListSuspend(todoKey, skipRemote = true)
                }
            }

            sandbox.deleteRecursively()
        }
    }

    @Test
    fun scopedBankedContextReadUpdateAndSwapUseJvmAuthorization()
    {
        val previousConfigDir = TPipeConfig.configDir
        val previousInstanceId = TPipeConfig.instanceID
        val previousPolicy = com.TTT.Context.ContextAccess.currentUnscopedPolicy()
        val originalBankedWindow = runBlocking { ContextBank.getBankedContextWindowSuspend(copy = true) }
        val sandbox = Files.createTempDirectory("tpipe-banked-context-abi-").toFile()
        val suffix = java.util.UUID.randomUUID().toString()
        val pageKey = "bank-page-$suffix"
        val bankedResource = "banked-resource-$suffix"
        val pageResource = "page-resource-$suffix"
        var scope = 0L
        var deniedScope = 0L
        TPipeConfig.configDir = sandbox.absolutePath
        TPipeConfig.instanceID = "abi-$suffix"
        com.TTT.Context.ContextAccess.setUnscopedPolicy(com.TTT.Context.ContextAccessUnscopedPolicy.LEGACY_ALLOWED)
        try
        {
            runBlocking {
                ContextBank.registerResourceMetadataSuspend(
                    "<banked-context>",
                    ContextResourceMetadata(ContextResourceKind.BANKED_CONTEXT, bankedResource)
                )
            }

            val rights = """{"readableResources":[{"resource":"$bankedResource"},{"resource":"$pageResource"}],"writableResources":[{"resource":"$bankedResource"}],"creatableResources":[{"resource":"$pageResource"}],"deletableResources":[{"resource":"$pageResource"}]}"""
            scope = NativeBridge.contextAccessIssueRootScopeJson("bank-host".toByteArray(), rights.toByteArray(), 1)
            assertNotEquals(0L, scope)

            val pageMetadata = """{"resourceKind":"CONTEXT_WINDOW","resourceId":"$pageResource","schemaVersion":1}"""
            assertEquals(
                0,
                NativeBridge.contextBankCreateContextWindowScopedJson(
                    scope,
                    pageKey.toByteArray(),
                    pageMetadata.toByteArray(),
                    "{}".toByteArray(),
                    StorageMode.MEMORY_ONLY.ordinal,
                    1
                )
            )
            assertEquals(
                0,
                bridgeString { buffer, size ->
                    NativeBridge.contextBankGetBankedContextScopedJson(scope, 1, buffer, size)
                }.first
            )
            assertEquals(0, NativeBridge.contextBankUpdateBankedContextScopedJson(scope, "{}".toByteArray()))
            assertEquals(0, NativeBridge.contextBankSwapBankScoped(scope, pageKey.toByteArray(), 1))

            deniedScope = NativeBridge.contextAccessIssueRootScopeJson("denied-host".toByteArray(), "{}".toByteArray(), 1)
            assertNotEquals(0L, deniedScope)
            assertEquals(-105, NativeBridge.contextBankGetBankedContextScopedJson(deniedScope, 1, null, intArrayOf(0)))
            assertEquals(-105, NativeBridge.contextBankGetBankedContextScopedJson(scope, 0, null, intArrayOf(0)))
            assertEquals(-105, NativeBridge.contextBankUpdateBankedContextScopedJson(deniedScope, "{}".toByteArray()))
            assertEquals(-105, NativeBridge.contextBankSwapBankScoped(deniedScope, pageKey.toByteArray(), 1))
        }

        finally
        {
            if(deniedScope != 0L) NativeBridge.contextAccessReleaseScope(deniedScope)
            if(scope != 0L) NativeBridge.contextAccessReleaseScope(scope)
            TPipeConfig.configDir = sandbox.absolutePath
            TPipeConfig.instanceID = "abi-$suffix"
            com.TTT.Context.ContextAccess.setUnscopedPolicy(com.TTT.Context.ContextAccessUnscopedPolicy.LEGACY_ALLOWED)
            runCatching {
                runBlocking {
                    ContextBank.updateBankedContextSuspend(originalBankedWindow)
                    ContextBank.deleteContextWindowSuspend(pageKey, skipRemote = true)
                    ContextBank.deleteResourceMetadataSuspend(pageKey, ContextResourceKind.CONTEXT_WINDOW)
                    ContextBank.deleteResourceMetadataSuspend("<banked-context>", ContextResourceKind.BANKED_CONTEXT)
                }
            }

            TPipeConfig.configDir = previousConfigDir
            TPipeConfig.instanceID = previousInstanceId
            com.TTT.Context.ContextAccess.setUnscopedPolicy(previousPolicy)
            sandbox.deleteRecursively()
        }
    }

    @Test
    fun scopedPipelineExecutionPropagatesTheImmutableScopeToCoroutineChildren()
    {
        val scopeJson = "{}".toByteArray()
        val scope = NativeBridge.contextAccessIssueRootScopeJson("pipeline-host".toByteArray(), scopeJson, 1)
        val observedPrincipals = mutableListOf<String?>()
        val pipeline = Pipeline().apply {
            preValidationFunction = { _, _, _ ->
                observedPrincipals += com.TTT.Context.ContextAccess.currentScope()?.principal?.id
            }
        }

        val pipelineHandle = HandleRegistry.allocate(HandleKind.PIPELINE, pipeline)
        val inputHandle = HandleRegistry.allocate(HandleKind.CONTENT, MultimodalContent(text = "scope-content"))
        var resultHandle = com.TTT.Native.TpipeHandle.NULL
        try
        {
            assertNotEquals(0L, scope)
            assertEquals(0, NativeBridge.pipelineExecuteScoped(pipelineHandle, scope))
            assertEquals("pipeline-host", observedPrincipals.last())

            val textResult = bridgeString { buffer, size ->
                NativeBridge.pipelineExecuteTextScoped(
                    pipelineHandle, scope, "scope-text".toByteArray(), buffer, size
                )
            }

            assertEquals(0, textResult.first)
            assertEquals("scope-text", textResult.second)
            assertEquals("pipeline-host", observedPrincipals.last())

            resultHandle = NativeBridge.pipelineExecuteContentScoped(pipelineHandle, scope, inputHandle)
            assertTrue(!resultHandle.isNull)
            assertEquals("pipeline-host", observedPrincipals.last())
            assertEquals(0, NativeBridge.pipelineExecuteWithCompletionCallbackScoped(pipelineHandle, scope))
            assertEquals("pipeline-host", observedPrincipals.last())
        }

        finally
        {
            if(!resultHandle.isNull) HandleRegistry.release(resultHandle)
            HandleRegistry.release(inputHandle)
            HandleRegistry.release(pipelineHandle)
            NativeBridge.contextAccessReleaseScope(scope)
        }
    }

    private fun bridgeString(call: (ByteArray?, IntArray) -> Int): Pair<Int, String>
    {
        val size = intArrayOf(0)
        val queryStatus = call(null, size)
        if(queryStatus != 0) return queryStatus to ""
        val output = ByteArray(size[0])
        val status = call(output, intArrayOf(output.size))
        val payloadSize = (output.indexOf(0).takeIf { it >= 0 } ?: output.size)
        return status to String(output, 0, payloadSize, StandardCharsets.UTF_8)
    }
}
