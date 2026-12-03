package com.TTT.Native

import com.TTT.Context.ContextAccess
import com.TTT.Context.ContextAccessEnforcementMode
import com.TTT.Context.ContextAccessOperation
import com.TTT.Context.ContextAccessRights
import com.TTT.Context.ContextBank
import com.TTT.Context.ContextResourceKind
import com.TTT.Context.ContextResourceSelector
import com.TTT.Context.ContextWindow
import com.TTT.Context.ExecutionPrincipal
import com.TTT.Context.MiniBank
import com.TTT.Context.SerializedFrameEstimator
import com.TTT.Context.StorageMode
import com.TTT.Context.TodoList
import com.TTT.Context.TodoListTask
import com.TTT.Context.TodoTaskArray
import com.TTT.Enums.TodoInjectionPoint
import com.TTT.P2P.P2PInterface
import com.TTT.Pipe.DummyPipe
import com.TTT.Pipe.TruncationSettings
import com.TTT.PipeContextProtocol.FunctionRegistry
import com.TTT.PipeContextProtocol.FunctionSignature
import com.TTT.PipeContextProtocol.NativeFunction
import com.TTT.PipeContextProtocol.ParamType
import com.TTT.PipeContextProtocol.ReturnTypeInfo
import com.TTT.Pipeline.Connector
import com.TTT.Pipeline.DistributionGrid
import com.TTT.Pipeline.Junction
import com.TTT.Pipeline.Manifold
import com.TTT.Pipeline.MultiConnector
import com.TTT.Pipeline.PathObject
import com.TTT.Pipeline.Pipeline
import com.TTT.Pipeline.PumpStation
import com.TTT.Pipeline.Splitter
import com.TTT.Util.ReasoningStream
import com.TTT.Util.serialize
import com.TTT.Util.stateHash
import com.TTT.Util.stateSnapshot
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoreMainCatchupSliceAAbiTest
{
    private fun readString(call: (ByteArray?, IntArray) -> Int): String
    {
        val size = intArrayOf(0)
        val queryRc = call(null, size)
        assertEquals(0, queryRc)
        val buf = ByteArray(size[0])
        val rc = call(buf, size)
        assertEquals(0, rc)
        return String(buf, 0, size[0] - 1, Charsets.UTF_8)
    }

    @Before
    fun setUp()
    {
        TpipeNative.init(null)
    }

    @After
    fun tearDown()
    {
        FunctionRegistry.clear()
        CallbackRegistry.clear()
    }

    @Test
    fun `todoInjectionPoint getters and setters round-trip and reject invalid ordinals`()
    {
        val pipe = DummyPipe()
        val handle = HandleRegistry.allocate(HandleKind.PIPE, pipe)
        try {
            assertEquals(TodoInjectionPoint.SystemPrompt.ordinal, pipeGetTodoInjectionPoint(handle))
            for(point in TodoInjectionPoint.entries)
            {
                assertEquals(0, pipeSetTodoInjectionPoint(handle, point.ordinal))
                assertEquals(point.ordinal, pipeGetTodoInjectionPoint(handle))
            }

            assertEquals(-5, pipeSetTodoInjectionPoint(handle, -1))
            assertEquals(-5, pipeSetTodoInjectionPoint(handle, 999))
            assertEquals(-2, pipeGetTodoInjectionPoint(TpipeHandle.NULL))
        }

        finally {
            HandleRegistry.release(handle)
        }
    }

    @Test
    fun `contextBank replaceTodoListSuspendJson replaces atomically and enforces scope`() = runBlocking {
        val key = "slice-a-replace-todo-${System.nanoTime()}"
        val initial = TodoList(
            tasks = TodoTaskArray(mutableListOf(TodoListTask(taskNumber = 1, task = "Old Task", completionRequirements = "old"))),
        )
        ContextBank.emplaceTodoListSuspend(key, initial, StorageMode.MEMORY_ONLY, allowUpdatesOnly = false)

        val replacement = TodoList(
            tasks = TodoTaskArray(mutableListOf(TodoListTask(taskNumber = 1, task = "Fresh Task", completionRequirements = "atomic"))),
        )
        val replacementJson = serialize(replacement)
        assertEquals(
            0,
            contextBankReplaceTodoListSuspendJson(
                key.toByteArray(Charsets.UTF_8),
                replacementJson.toByteArray(Charsets.UTF_8),
                StorageMode.MEMORY_ONLY.ordinal,
                1,
            ),
        )
        val loaded = ContextBank.getPagedTodoListSuspend(key, copy = true, skipRemote = true)
        assertEquals(listOf("Fresh Task"), loaded.tasks.tasks.map { it.task })

        val readOnlyScope = ContextAccess.issueRootScope(
            principal = ExecutionPrincipal("reader"),
            rights = ContextAccessRights(readableResources = setOf(ContextResourceSelector.Resource(key))),
            enforcementMode = ContextAccessEnforcementMode.REQUIRE_ENROLLMENT,
        )
        val scopeHandle = HandleRegistry.allocate(HandleKind.CONTEXT_ACCESS_SCOPE, readOnlyScope)
        try {
            val deniedRc = contextBankReplaceTodoListSuspendScopedJson(
                scopeHandle,
                key.toByteArray(Charsets.UTF_8),
                replacementJson.toByteArray(Charsets.UTF_8),
                StorageMode.MEMORY_ONLY.ordinal,
                1,
            )
            assertEquals(-105, deniedRc)

            val writeScope = ContextAccess.issueRootScope(
                principal = ExecutionPrincipal("writer"),
                rights = ContextAccessRights(
                    readableResources = setOf(ContextResourceSelector.Resource(key)),
                    writableResources = setOf(ContextResourceSelector.Resource(key)),
                ),
                enforcementMode = ContextAccessEnforcementMode.LEGACY_COMPATIBLE,
            )
            val writeHandle = HandleRegistry.allocate(HandleKind.CONTEXT_ACCESS_SCOPE, writeScope)
            try {
                val second = TodoList(
                    tasks = TodoTaskArray(mutableListOf(TodoListTask(taskNumber = 1, task = "Scoped Task", isComplete = true))),
                )
                assertEquals(
                    0,
                    contextBankReplaceTodoListSuspendScopedJson(
                        writeHandle,
                        key.toByteArray(Charsets.UTF_8),
                        serialize(second).toByteArray(Charsets.UTF_8),
                        StorageMode.MEMORY_ONLY.ordinal,
                        1,
                    ),
                )
                val afterScoped = ContextBank.getPagedTodoListSuspend(key, copy = true, skipRemote = true)
                assertEquals(listOf("Scoped Task"), afterScoped.tasks.tasks.map { it.task })
            }

            finally {
                HandleRegistry.release(writeHandle)
            }
        }

        finally {
            HandleRegistry.release(scopeHandle)
            ContextBank.deleteTodoListSuspend(key, skipRemote = true)
        }
    }

    @Test
    fun `stateHashOptions, utilStateHash, and pipeStateSnapshot detect state drift`()
    {
        val opts = stateHashOptionsCreate()
        assertNotEquals(0L, opts.raw)
        val pipe = DummyPipe()
        val pipeHandle = HandleRegistry.allocate(HandleKind.PIPE, pipe)
        try {
            assertEquals(64, stateHashOptionsGetMaxDepth(opts))
            assertEquals(0, stateHashOptionsSetMaxDepth(opts, 16))
            assertEquals(16, stateHashOptionsGetMaxDepth(opts))
            assertEquals(-5, stateHashOptionsSetMaxDepth(opts, -1))

            assertEquals(10000, stateHashOptionsGetMaxObjects(opts))
            assertEquals(0, stateHashOptionsSetMaxObjects(opts, 500))
            assertEquals(500, stateHashOptionsGetMaxObjects(opts))
            assertEquals(-5, stateHashOptionsSetMaxObjects(opts, -2))

            assertEquals(0, stateHashOptionsGetEncodeFunctionIdentity(opts))
            assertEquals(0, stateHashOptionsSetEncodeFunctionIdentity(opts, 1))
            assertEquals(1, stateHashOptionsGetEncodeFunctionIdentity(opts))

            val nullHash = readString { buf, sz -> utilStateHash(TpipeHandle.NULL, TpipeHandle.NULL, buf, sz) }
            assertEquals(stateHash(null), nullHash)
            assertEquals(0, utilIsDirty(TpipeHandle.NULL, nullHash.toByteArray(), TpipeHandle.NULL))

            val snap1 = readString { buf, sz -> pipeStateSnapshot(pipeHandle, buf, sz) }
            assertEquals(pipe.stateSnapshot(), snap1)
            assertEquals(0, pipeIsDirtySince(pipeHandle, snap1.toByteArray()))

            pipe.setTemperature(0.75)
            assertEquals(1, pipeIsDirtySince(pipeHandle, snap1.toByteArray()))
            assertEquals(1, utilIsDirty(pipeHandle, snap1.toByteArray(), opts))
        }

        finally {
            HandleRegistry.release(pipeHandle)
            assertEquals(0, stateHashOptionsRelease(opts))
        }
    }

    @Test
    fun `pipe preExecuteFunction callback registration, validation, and clearing`()
    {
        val pipe = DummyPipe()
        val handle = HandleRegistry.allocate(HandleKind.PIPE, pipe)
        val dummyToken = CallbackRegistry.register(CallbackRegistry.CallbackKind.HANDLE_MMC_VOID_CALLBACK, 1L, 0L)
        val wrongToken = CallbackRegistry.register(CallbackRegistry.CallbackKind.BOOL_STRING_CALLBACK, 1L, 0L)
        try {
            assertEquals(0, pipeHasPreExecuteFunction(handle))
            assertEquals(-5, pipeSetPreExecuteFunctionCallback(handle, wrongToken))
            assertEquals(0, pipeSetPreExecuteFunctionCallback(handle, dummyToken))
            assertEquals(1, pipeHasPreExecuteFunction(handle))
            assertNotNull(pipe.preExecuteFunction)
            assertEquals(0, pipeClearPreExecuteFunctionCallback(handle))
            assertEquals(0, pipeHasPreExecuteFunction(handle))
            assertNull(pipe.preExecuteFunction)
        }

        finally {
            CallbackRegistry.release(dummyToken)
            CallbackRegistry.release(wrongToken)
            HandleRegistry.release(handle)
        }
    }

    @Test
    fun `p2pInterface and all 10 implementors support sendMessage and messageFunction hooks`() = runBlocking {
        val pipe = DummyPipe()
        pipe.setMessageFunction { msg, self -> "pipe-ack:$msg:${self === pipe}" }
        val pipeHandle = HandleRegistry.allocate(HandleKind.PIPE, pipe)
        val p2pHandle = HandleRegistry.allocate(HandleKind.P2P_INTERFACE, object : P2PInterface {
            override var killSwitch: com.TTT.P2P.KillSwitch? = null
        })
        val badToken = CallbackRegistry.register(CallbackRegistry.CallbackKind.BOOL_STRING_CALLBACK, 1L, 0L)
        val msgToken = CallbackRegistry.register(CallbackRegistry.CallbackKind.STRING_HANDLE_STRING_CALLBACK, 1L, 0L)

        val targets: List<Triple<HandleKind, Any, String>> = listOf(
            Triple(HandleKind.PIPELINE, Pipeline(), "pipeline"),
            Triple(HandleKind.CONNECTOR, Connector(), "connector"),
            Triple(HandleKind.MULTI_CONNECTOR, MultiConnector(), "multiConnector"),
            Triple(HandleKind.SPLITTER, Splitter(), "splitter"),
            Triple(HandleKind.MANIFOLD, Manifold(), "manifold"),
            Triple(HandleKind.JUNCTION, Junction(), "junction"),
            Triple(HandleKind.DISTRIBUTION_GRID, DistributionGrid(), "distributionGrid"),
            Triple(HandleKind.PUMP_STATION, PumpStation(), "pumpStation"),
            Triple(HandleKind.PATH_OBJECT, PathObject(), "pathObject"),
        )
        val allocated = targets.map { HandleRegistry.allocate(it.first, it.second) }
        try {
            val p2pHasResp = intArrayOf(-1)
            val p2pResp = readString { b, s -> p2pInterfaceSendMessage(p2pHandle, "hi".toByteArray(), b, s, p2pHasResp) }
            assertEquals(0, p2pHasResp[0])
            assertEquals("", p2pResp)

            val pipeHasResp = intArrayOf(-1)
            val viaP2p = readString { b, s -> p2pInterfaceSendMessage(pipeHandle, "hello".toByteArray(), b, s, pipeHasResp) }
            assertEquals(1, pipeHasResp[0])
            assertEquals("pipe-ack:hello:true", viaP2p)

            val viaPipe = readString { b, s -> pipeSendMessage(pipeHandle, "world".toByteArray(), b, s, pipeHasResp) }
            assertEquals(1, pipeHasResp[0])
            assertEquals("pipe-ack:world:true", viaPipe)
            assertEquals(1, pipeHasMessageFunction(pipeHandle))
            assertEquals(0, pipeClearMessageFunctionCallback(pipeHandle))
            assertEquals(0, pipeHasMessageFunction(pipeHandle))

            assertEquals(-5, pipeSetMessageFunctionCallback(pipeHandle, badToken))
            assertEquals(-5, pipelineSetMessageFunctionCallback(allocated[0], badToken))
            assertEquals(-5, connectorSetMessageFunctionCallback(allocated[1], badToken))
            assertEquals(-5, multiConnectorSetMessageFunctionCallback(allocated[2], badToken))
            assertEquals(-5, splitterSetMessageFunctionCallback(allocated[3], badToken))
            assertEquals(-5, manifoldSetMessageFunctionCallback(allocated[4], badToken))
            assertEquals(-5, junctionSetMessageFunctionCallback(allocated[5], badToken))
            assertEquals(-5, distributionGridSetMessageFunctionCallback(allocated[6], badToken))
            assertEquals(-5, pumpStationSetMessageFunctionCallback(allocated[7], badToken))
            assertEquals(-5, pathObjectSetMessageFunctionCallback(allocated[8], badToken))

            assertEquals(0, pipelineSetMessageFunctionCallback(allocated[0], msgToken))
            assertEquals(1, pipelineHasMessageFunction(allocated[0]))
            assertEquals(0, pipelineClearMessageFunctionCallback(allocated[0]))
            assertEquals(0, pipelineHasMessageFunction(allocated[0]))

            assertEquals(0, connectorSetMessageFunctionCallback(allocated[1], msgToken))
            assertEquals(1, connectorHasMessageFunction(allocated[1]))
            assertEquals(0, connectorClearMessageFunctionCallback(allocated[1]))
            assertEquals(0, connectorHasMessageFunction(allocated[1]))

            assertEquals(0, multiConnectorSetMessageFunctionCallback(allocated[2], msgToken))
            assertEquals(1, multiConnectorHasMessageFunction(allocated[2]))
            assertEquals(0, multiConnectorClearMessageFunctionCallback(allocated[2]))
            assertEquals(0, multiConnectorHasMessageFunction(allocated[2]))

            assertEquals(0, splitterSetMessageFunctionCallback(allocated[3], msgToken))
            assertEquals(1, splitterHasMessageFunction(allocated[3]))
            assertEquals(0, splitterClearMessageFunctionCallback(allocated[3]))
            assertEquals(0, splitterHasMessageFunction(allocated[3]))

            assertEquals(0, manifoldSetMessageFunctionCallback(allocated[4], msgToken))
            assertEquals(1, manifoldHasMessageFunction(allocated[4]))
            assertEquals(0, manifoldClearMessageFunctionCallback(allocated[4]))
            assertEquals(0, manifoldHasMessageFunction(allocated[4]))

            assertEquals(0, junctionSetMessageFunctionCallback(allocated[5], msgToken))
            assertEquals(1, junctionHasMessageFunction(allocated[5]))
            assertEquals(0, junctionClearMessageFunctionCallback(allocated[5]))
            assertEquals(0, junctionHasMessageFunction(allocated[5]))

            assertEquals(0, distributionGridSetMessageFunctionCallback(allocated[6], msgToken))
            assertEquals(1, distributionGridHasMessageFunction(allocated[6]))
            assertEquals(0, distributionGridClearMessageFunctionCallback(allocated[6]))
            assertEquals(0, distributionGridHasMessageFunction(allocated[6]))

            assertEquals(0, pumpStationSetMessageFunctionCallback(allocated[7], msgToken))
            assertEquals(1, pumpStationHasMessageFunction(allocated[7]))
            assertEquals(0, pumpStationClearMessageFunctionCallback(allocated[7]))
            assertEquals(0, pumpStationHasMessageFunction(allocated[7]))

            assertEquals(0, pathObjectSetMessageFunctionCallback(allocated[8], msgToken))
            assertEquals(1, pathObjectHasMessageFunction(allocated[8]))
            assertEquals(0, pathObjectClearMessageFunctionCallback(allocated[8]))
            assertEquals(0, pathObjectHasMessageFunction(allocated[8]))
        }

        finally {
            CallbackRegistry.release(badToken)
            CallbackRegistry.release(msgToken)
            HandleRegistry.release(pipeHandle)
            HandleRegistry.release(p2pHandle)
            allocated.forEach { HandleRegistry.release(it) }
        }
    }

    @Test
    fun `functionRegistry registerAlias and registerAliasAndRemoveSource round-trip`()
    {
        FunctionRegistry.clear()
        FunctionRegistry.registerNativeFunction(
            "origTool",
            object : NativeFunction()
    {
                override val signature = FunctionSignature(
                    name = "origTool",
                    parameters = emptyList(),
                    returnType = ReturnTypeInfo(ParamType.String, "kotlin.String"),
                    description = "Original tool",
                )
                override suspend fun invoke(parameters: Map<String, Any?>): Any? = "ok"
                override fun validate(): Boolean = true
            },
        )

        val aliasBuf = ByteArray(4096)
        val aliasSz = intArrayOf(aliasBuf.size)
        assertEquals(0, functionRegistryRegisterAlias("aliasOne".toByteArray(), "origTool".toByteArray(), aliasBuf, aliasSz))
        val aliasSig = String(aliasBuf, 0, aliasSz[0] - 1, Charsets.UTF_8)
        assertTrue(aliasSig.contains("aliasOne"))
        assertNotNull(FunctionRegistry.getSignature("origTool"))
        assertNotNull(FunctionRegistry.getSignature("aliasOne"))

        val movedBuf = ByteArray(4096)
        val movedSz = intArrayOf(movedBuf.size)
        assertEquals(0, functionRegistryRegisterAliasAndRemoveSource("aliasTwo".toByteArray(), "origTool".toByteArray(), movedBuf, movedSz))
        val movedSig = String(movedBuf, 0, movedSz[0] - 1, Charsets.UTF_8)
        assertTrue(movedSig.contains("aliasTwo"))
        assertNull(FunctionRegistry.getSignature("origTool"))
        assertNotNull(FunctionRegistry.getSignature("aliasTwo"))

        val sz = intArrayOf(0)
        assertEquals(-5, functionRegistryRegisterAlias("bad".toByteArray(), "missing".toByteArray(), null, sz))
    }

    @Test
    fun `reasoningStream and serializedFrameEstimator match Kotlin APIs`()
    {
        assertEquals(ReasoningStream.OPEN_TAG, readString { b, s -> reasoningStreamGetOpenTag(b, s) })
        assertEquals(ReasoningStream.CLOSE_TAG, readString { b, s -> reasoningStreamGetCloseTag(b, s) })
        val splitJson = readString { b, s ->
            reasoningStreamSplitJson("<think>plan</think>answer".toByteArray(), b, s)
        }

        assertTrue(splitJson.contains("\"reasoning\":\"plan\""))
        assertTrue(splitJson.contains("\"text\":\"answer\""))

        val window = ContextWindow().apply {
            contextElements.add("hello context")
        }

        val bank = MiniBank().apply {
            contextMap["p1"] = window
        }

        val settings = TruncationSettings()
        val wH = HandleRegistry.allocate(HandleKind.CONTEXT_WINDOW, window)
        val bH = HandleRegistry.allocate(HandleKind.MINI_BANK, bank)
        val sH = HandleRegistry.allocate(HandleKind.TRUNCATION_SETTINGS, settings)
        try {
            assertEquals(SerializedFrameEstimator.estimateTokens(window, settings), serializedFrameEstimatorEstimateTokens(wH, sH))
            assertEquals(SerializedFrameEstimator.frameCost(window, settings), serializedFrameEstimatorFrameCost(wH, sH))
            assertEquals(SerializedFrameEstimator.contentTokens(window, settings), serializedFrameEstimatorContentTokens(wH, sH))
            assertEquals(SerializedFrameEstimator.estimateMiniBankTokens(bank, settings), serializedFrameEstimatorEstimateMiniBankTokens(bH, sH))
            assertEquals(SerializedFrameEstimator.miniBankFrameCost(bank, settings), serializedFrameEstimatorMiniBankFrameCost(bH, sH))
            assertEquals(SerializedFrameEstimator.miniBankContentTokens(bank, settings), serializedFrameEstimatorMiniBankContentTokens(bH, sH))
        }

        finally {
            HandleRegistry.release(wH)
            HandleRegistry.release(bH)
            HandleRegistry.release(sH)
        }
    }
}
