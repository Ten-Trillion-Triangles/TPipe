package com.TTT.Native

import com.TTT.Context.ContextAccess
import com.TTT.Context.ContextAccessOperation
import com.TTT.Context.ContextAccessRights
import com.TTT.Context.ContextBank
import com.TTT.Context.ContextResourceKind
import com.TTT.Context.ContextResourceMetadata
import com.TTT.Context.ContextResourceSelector
import com.TTT.Context.ExecutionPrincipal
import com.TTT.Context.StorageMode
import com.TTT.Context.TodoListTask
import com.TTT.Enums.PumpStationForceTarget
import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.Pipe
import com.TTT.Pipeline.PathObject
import com.TTT.Pipeline.PathRequest
import com.TTT.Pipeline.PumpStation
import com.TTT.Pipeline.SuperPath
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MainCatchupSliceEAbiTest
{
    @Before
    fun setUp()
    {
        TpipeNative.init(null)
    }

    @After
    fun tearDown()
    {
        TpipeNative.shutdown()
    }

    private fun readStr(fn: (ByteArray?, IntArray) -> Int): Pair<Int, String>
    {
        val buf = ByteArray(16384)
        val sz = intArrayOf(buf.size)
        val rc = fn(buf, sz)
        return rc to buf.copyOf(sz[0].coerceAtLeast(1) - 1).toString(Charsets.UTF_8)
    }

    @Test
    fun `MultimodalContent forceTargets and gatewayRequests routes round-trip`()
    {
        val mc = MultimodalContent(text = "hello")
        val h = HandleRegistry.allocate(HandleKind.CONTENT, mc)
        try {
            assertEquals(0, multimodalContentForce(h, PumpStationForceTarget.Judge.ordinal))
            val (rc1, json1) = readStr { b, s -> multimodalContentGetForceTargetsJson(h, b, s) }
            assertEquals(0, rc1)
            assertTrue(json1.contains("Judge"))

            assertEquals(0, multimodalContentSetForceTargetsJson(h, "[\"Summary\",\"Compaction\"]".toByteArray(), 1))
            val (_, json2) = readStr { b, s -> multimodalContentGetForceTargetsJson(h, b, s) }
            assertTrue(json2.contains("Summary") && json2.contains("Compaction"))
            assertEquals(0, multimodalContentSetForceTargetsJson(h, null, 0))

            assertEquals(0, multimodalContentRequestGateway(h, "gate-alpha".toByteArray()))
            val (rc3, json3) = readStr { b, s -> multimodalContentGetGatewayRequestsJson(h, b, s) }
            assertEquals(0, rc3)
            assertTrue(json3.contains("gate-alpha"))
            assertEquals(0, multimodalContentSetGatewayRequestsJson(h, "[\"gate-beta\"]".toByteArray(), 1))
            assertEquals(-5, multimodalContentRequestGateway(h, "  ".toByteArray()))
        }

        finally {
            HandleRegistry.release(h)
        }
    }

    @Test
    fun `PathRequest gatewayRequest and inputData routes round-trip`()
    {
        val pr = PathRequest(pathName = "worker")
        val h = HandleRegistry.allocate(HandleKind.PATH_REQUEST, pr)
        try {
            val hasArr = intArrayOf(-1)
            val (rc0, _) = readStr { b, s -> pathRequestGetGatewayRequest(h, b, s, hasArr) }
            assertEquals(0, rc0)
            assertEquals(0, hasArr[0])

            assertEquals(0, pathRequestSetGatewayRequest(h, "gate-1".toByteArray(), 1))
            val (rc1, gw) = readStr { b, s -> pathRequestGetGatewayRequest(h, b, s, hasArr) }
            assertEquals(0, rc1)
            assertEquals(1, hasArr[0])
            assertEquals("gate-1", gw)

            assertEquals(0, pathRequestSetInputDataJson(h, "{\"k\":42}".toByteArray()))
            val (rc2, data) = readStr { b, s -> pathRequestGetInputDataJson(h, b, s) }
            assertEquals(0, rc2)
            assertTrue(data.contains("42"))
        }

        finally {
            HandleRegistry.release(h)
        }
    }

    @Test
    fun `PumpStation waitUntil cancelAllWait WaitConfiguration rejected flags and gateway prompt work`()
    {
        val ps = PumpStation()
        val h = HandleRegistry.allocate(HandleKind.PUMP_STATION, ps)
        val cfgH = TpipeHandle.fromRaw(pumpStationWaitConfigurationCreate())
        try {
            assertEquals(0, pumpStationSetIncludeRejectedDispatchOutputInRepairPrompt(h, 1))
            assertEquals(1, pumpStationGetIncludeRejectedDispatchOutputInRepairPrompt(h))
            assertEquals(0, pumpStationSetRetainRejectedDispatchOutputInTurnHistory(h, 0))
            assertEquals(0, pumpStationGetRetainRejectedDispatchOutputInTurnHistory(h))

            assertEquals(50, pumpStationWaitConfigurationGetDefaultPollIntervalMs(cfgH))
            assertEquals(0, pumpStationWaitConfigurationSetDefaultPollIntervalMs(cfgH, 125))
            assertEquals(125, pumpStationWaitConfigurationGetDefaultPollIntervalMs(cfgH))
            assertEquals(-5, pumpStationWaitConfigurationSetDefaultPollIntervalMs(cfgH, 0))

            assertEquals(0, pumpStationCancelAllWaits(h))
            val (rcWait, waitJson) = readStr { b, s ->
                pumpStationWaitUntilAllPathsSettledJson(h, "settled-now".toByteArray(), null, 0, 50L, 1, b, s)
            }

            assertEquals(0, rcWait)
            assertTrue(waitJson.contains("Resolved"))

            val (rcPrompt, prompt) = readStr { b, s -> pumpStationGetDefaultGatewayPrompt(b, s) }
            assertEquals(0, rcPrompt)
            assertTrue(prompt.isNotBlank())
        }

        finally {
            pumpStationWaitConfigurationRelease(cfgH)
            HandleRegistry.release(h)
        }
    }

    @Test
    fun `SuperPath bulk paths visibility schema and constants work`()
    {
        val sp = SuperPath().apply { pathName = "bundle" }
        val p1 = PathObject().apply { pathName = "alpha"; pathSchema = "{\"type\":\"object\"}" }
        val p2 = PathObject().apply { pathName = "beta" }
        val spH = HandleRegistry.allocate(HandleKind.SUPER_PATH, sp)
        val p1H = HandleRegistry.allocate(HandleKind.PATH_OBJECT, p1)
        val p2H = HandleRegistry.allocate(HandleKind.PATH_OBJECT, p2)
        try {
            assertEquals(0, superPathAddPathsJson(spH, "[${p1H.raw},${p2H.raw}]".toByteArray()))
            val (rcH, handlesJson) = readStr { b, s -> superPathGetContainedPathHandlesJson(spH, b, s) }
            assertEquals(0, rcH)
            assertTrue(handlesJson.startsWith("[") && handlesJson.contains(","))

            assertEquals(0, superPathHidePathsJson(spH, "[\"alpha\"]".toByteArray(), "maintenance".toByteArray(), 1))
            assertEquals(false, sp.isPathVisible("alpha"))
            assertEquals(0, superPathShowPathsJson(spH, "[\"alpha\"]".toByteArray()))
            assertEquals(true, sp.isPathVisible("alpha"))

            val (rcSchema, schema) = readStr { b, s -> superPathResolveProtocolSchema(spH, b, s) }
            assertEquals(0, rcSchema)
            assertTrue(schema.contains("pathName"))

            val (rcConsts, consts) = readStr { b, s -> superPathGetProtocolConstantsJson(b, s) }
            assertEquals(0, rcConsts)
            assertTrue(consts.contains("maxRecursionDepth") && consts.contains("disambiguate"))
        }

        finally {
            HandleRegistry.release(p1H)
            HandleRegistry.release(p2H)
            HandleRegistry.release(spH)
        }
    }

    @Test
    fun `TodoListTask id status effectiveStatus Pipe stall and ContextBank requireAccessSuspend work`() = runBlocking {
        val task = TodoListTask()
        val taskH = HandleRegistry.allocate(HandleKind.TODO_LIST_TASK, task)
        val pipe = com.TTT.Pipe.DummyPipe()
        val pipeH = HandleRegistry.allocate(HandleKind.PIPE, pipe)
        val key = "slice_e_access_key"
        try {
            assertEquals(0, todoListTaskSetId(taskH, "t-42".toByteArray()))
            assertEquals("t-42", readStr { b, s -> todoListTaskGetId(taskH, b, s) }.second)
            assertEquals(0, todoListTaskSetStatus(taskH, "in_progress".toByteArray()))
            assertEquals("in_progress", readStr { b, s -> todoListTaskGetStatus(taskH, b, s) }.second)
            assertEquals("InProgress", readStr { b, s -> todoListTaskEffectiveStatus(taskH, b, s) }.second)

            assertEquals(0, pipeIsStallAbortInFlight(pipeH))

            ContextBank.emplaceSuspend(key, com.TTT.Context.ContextWindow(), StorageMode.MEMORY_ONLY, skipRemote = true)
            ContextBank.registerResourceMetadataSuspend(
                key,
                ContextResourceMetadata(ContextResourceKind.CONTEXT_WINDOW, "slice-e-res"),
            )
            val readOnly = ContextAccess.issueRootScope(
                ExecutionPrincipal("reader"),
                ContextAccessRights(readableResources = setOf(ContextResourceSelector.Resource("slice-e-res"))),
            )
            val scopeH = HandleRegistry.allocate(HandleKind.CONTEXT_ACCESS_SCOPE, readOnly)
            try {
                assertEquals(
                    0,
                    contextBankRequireAccessSuspendScoped(
                        scopeH,
                        key.toByteArray(),
                        ContextResourceKind.CONTEXT_WINDOW.ordinal,
                        ContextAccessOperation.READ.ordinal,
                        1,
                    ),
                )
                assertEquals(
                    -105,
                    contextBankRequireAccessSuspendScoped(
                        scopeH,
                        key.toByteArray(),
                        ContextResourceKind.CONTEXT_WINDOW.ordinal,
                        ContextAccessOperation.WRITE.ordinal,
                        1,
                    ),
                )
            }

            finally {
                HandleRegistry.release(scopeH)
            }
        }

        finally {
            ContextBank.deleteContextWindowSuspend(key, skipRemote = true)
            ContextBank.deleteResourceMetadataSuspend(key, ContextResourceKind.CONTEXT_WINDOW)
            HandleRegistry.release(pipeH)
            HandleRegistry.release(taskH)
        }
    }
}
