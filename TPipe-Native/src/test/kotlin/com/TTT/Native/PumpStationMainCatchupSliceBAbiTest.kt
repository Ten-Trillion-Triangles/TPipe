package com.TTT.Native

import com.TTT.Enums.PumpStationForceTarget
import com.TTT.Enums.PumpStationGatewayHistorySource
import com.TTT.Enums.PumpStationGatewayPromptPlacement
import com.TTT.Enums.PumpStationGatewaySetting
import com.TTT.Enums.TodoInjectionPoint
import com.TTT.Pipeline.PathObject
import com.TTT.Pipeline.Pipeline
import com.TTT.Pipeline.PumpStation
import com.TTT.Pipeline.SuperPath
import java.lang.foreign.Arena
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PumpStationMainCatchupSliceBAbiTest
{
    private fun readString(call: (ByteArray?, IntArray) -> Int): String
    {
        val size = intArrayOf(0)
        assertEquals(0, call(null, size))
        val buf = ByteArray(size[0])
        assertEquals(0, call(buf, size))
        return String(buf, 0, size[0] - 1, Charsets.UTF_8)
    }

    private fun readStringSingleCall(call: (ByteArray?, IntArray) -> Int): String
    {
        val buf = ByteArray(4096)
        val size = intArrayOf(buf.size)
        assertEquals(0, call(buf, size))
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
        CallbackRegistry.clear()
    }

    @Test
    fun `B1 todo configuration round-trips and validates ordinals`()
    {
        val station = PumpStation()
        val h = HandleRegistry.allocate(HandleKind.PUMP_STATION, station)
        try {
            assertEquals(0, pumpStationSetTodoListPageKey(h, "ps-todo-page".toByteArray()))
            assertEquals("ps-todo-page", readString { b, s -> pumpStationGetTodoListPageKey(h, b, s) })

            assertEquals(0, pumpStationSetTodoInjectionPoint(h, TodoInjectionPoint.AsContext.ordinal))
            assertEquals(TodoInjectionPoint.AsContext.ordinal, pumpStationGetTodoInjectionPoint(h))
            assertEquals(-5, pumpStationSetTodoInjectionPoint(h, 999))

            assertEquals(0, pumpStationSetTodoListInstructions(h, "inst".toByteArray()))
            assertEquals(0, pumpStationSetJudgeTodoListInstructions(h, "judge inst".toByteArray()))
            assertEquals(0, pumpStationSetGoalTodoListInstructions(h, "goal inst".toByteArray()))
            assertEquals(0, pumpStationSetSummaryTodoListInstructions(h, "summary inst".toByteArray()))
        }

        finally {
            HandleRegistry.release(h)
        }
    }

    @Test
    fun `B2 preMemoryFunction callback registration, validation, and clearing`()
    {
        val station = PumpStation()
        val h = HandleRegistry.allocate(HandleKind.PUMP_STATION, station)
        val okToken = CallbackRegistry.register(CallbackRegistry.CallbackKind.STRING_HANDLE_STRING_CALLBACK, 1L, 0L)
        val badToken = CallbackRegistry.register(CallbackRegistry.CallbackKind.BOOL_STRING_CALLBACK, 1L, 0L)
        try {
            assertEquals(0, pumpStationHasPreMemoryFunction(h))
            assertEquals(-5, pumpStationSetPreMemoryFunctionCallback(h, badToken))
            assertEquals(0, pumpStationSetPreMemoryFunctionCallback(h, okToken))
            assertEquals(1, pumpStationHasPreMemoryFunction(h))
            assertNotNull(station.preMemoryFunctionInternal)
            assertEquals(0, pumpStationClearPreMemoryFunctionCallback(h))
            assertEquals(0, pumpStationHasPreMemoryFunction(h))
        }

        finally {
            CallbackRegistry.release(okToken)
            CallbackRegistry.release(badToken)
            HandleRegistry.release(h)
        }
    }

    @Test
    fun `B3 force targets arm, consume, and clear`()
    {
        val station = PumpStation()
        val h = HandleRegistry.allocate(HandleKind.PUMP_STATION, station)
        try {
            val judgeOrd = PumpStationForceTarget.Judge.ordinal
            val summaryOrd = PumpStationForceTarget.Summary.ordinal
            assertEquals(0, pumpStationIsForceArmed(h, judgeOrd))
            assertEquals(0, pumpStationForce(h, judgeOrd))
            assertEquals(0, pumpStationForce(h, summaryOrd))
            assertEquals(1, pumpStationIsForceArmed(h, judgeOrd))
            assertEquals(1, pumpStationIsForceArmed(h, summaryOrd))
            assertEquals(1, pumpStationConsumeForce(h, judgeOrd))
            assertEquals(0, pumpStationIsForceArmed(h, judgeOrd))
            assertEquals(0, pumpStationConsumeForce(h, judgeOrd))
            assertEquals(0, pumpStationClearForces(h, 0, 0))
            assertEquals(0, pumpStationIsForceArmed(h, summaryOrd))
            assertEquals(-5, pumpStationForce(h, 999))
        }

        finally {
            HandleRegistry.release(h)
        }
    }

    @Suppress("unused")
    private fun boolStringFalse(userData: Long, seg: MemorySegment, len: Long): Int = 0

    @Test
    fun `B4 wait policy config and wait handle lifecycle`()
    {
        val station = PumpStation()
        val h = HandleRegistry.allocate(HandleKind.PUMP_STATION, station)
        val arena = Arena.ofConfined()
        val boolStringHandle = MethodHandles.lookup().findVirtual(
            PumpStationMainCatchupSliceBAbiTest::class.java,
            "boolStringFalse",
            MethodType.methodType(
                Int::class.javaPrimitiveType,
                Long::class.javaPrimitiveType,
                MemorySegment::class.java,
                Long::class.javaPrimitiveType,
            ),
        ).bindTo(this)
        val eventStub = Linker.nativeLinker().upcallStub(
            boolStringHandle,
            NativeCallbackDispatcher.BOOL_STRING_DESCRIPTOR,
            arena,
        )
        val eventTok = CallbackRegistry.register(CallbackRegistry.CallbackKind.BOOL_STRING_CALLBACK, eventStub.address(), 0L)
        val condTok = CallbackRegistry.register(CallbackRegistry.CallbackKind.VALIDATION, 1L, 0L)
        try {
            assertEquals(0, pumpStationGetWaitAllPathsOnMultiDispatch(h))
            assertEquals(0, pumpStationSetWaitAllPathsOnMultiDispatch(h, 1))
            assertEquals(1, pumpStationGetWaitAllPathsOnMultiDispatch(h))

            val timeoutOut = longArrayOf(0L)
            val hasTimeoutOut = intArrayOf(0)
            assertEquals(0, pumpStationSetWaitDefaultTimeoutMs(h, 2500L, 1))
            assertEquals(0, pumpStationGetWaitDefaultTimeoutMs(h, timeoutOut, hasTimeoutOut))
            assertEquals(1, hasTimeoutOut[0])
            assertEquals(2500L, timeoutOut[0])
            assertEquals(-5, pumpStationSetWaitDefaultTimeoutMs(h, -1L, 1))
            assertEquals(0, pumpStationSetWaitDefaultTimeoutMs(h, 0L, 0))

            val wh1 = pumpStationRequestWaitAllPathsSettled(h, "w1".toByteArray(), "batch-a".toByteArray(), 5000L, 1)
            assertNotEquals(0L, wh1.raw)
            assertEquals(1, pumpStationGetActiveWaitCount(h))
            assertEquals("w1", readString { b, s -> pumpStationWaitHandleGetWaitName(wh1, b, s) })
            assertEquals("AllPathsSettled", readString { b, s -> pumpStationWaitHandleGetSpecLabel(wh1, b, s) })
            val tsOut = longArrayOf(0L)
            assertEquals(0, pumpStationWaitHandleGetRequestedAtMs(wh1, tsOut))
            assertTrue(tsOut[0] > 0L)

            assertEquals(0, pumpStationWaitHandleSignalRelease(wh1))
            val res1 = readStringSingleCall { b, s -> pumpStationWaitHandleAwaitResolutionJson(wh1, 1000L, 1, b, s) }
            assertTrue(res1.contains("\"satisfied\":true"))
            assertTrue(res1.contains("\"reason\":\"Resolved\""))
            assertEquals(0, pumpStationWaitHandleRelease(wh1))

            val wh2 = pumpStationRequestWaitOnEvent(h, "w2".toByteArray(), "wake".toByteArray(), eventTok, 1000L, 1)
            assertNotEquals(0L, wh2.raw)
            assertEquals("OnEvent", readString { b, s -> pumpStationWaitHandleGetSpecLabel(wh2, b, s) })
            assertEquals(0, pumpStationCancelWait(h, "w2".toByteArray()))
            val res2 = readStringSingleCall { b, s -> pumpStationWaitHandleAwaitResolutionJson(wh2, 1000L, 1, b, s) }
            assertTrue(res2.contains("\"reason\":\"Cancelled\""))
            assertEquals(0, pumpStationWaitHandleRelease(wh2))

            val wh3 = pumpStationRequestWaitOnCondition(h, "w3".toByteArray(), condTok, 25, 1000L, 1)
            assertNotEquals(0L, wh3.raw)
            assertEquals("OnCondition", readString { b, s -> pumpStationWaitHandleGetSpecLabel(wh3, b, s) })
            assertEquals(0, pumpStationWaitHandleCancel(wh3))
            assertEquals(0, pumpStationWaitHandleRelease(wh3))
        }

        finally {
            CallbackRegistry.release(eventTok)
            CallbackRegistry.release(condTok)
            arena.close()
            HandleRegistry.release(h)
        }
    }

    @Test
    fun `B5 superPath creation, visibility control, and station lookup`()
    {
        val station = PumpStation()
        val stH = HandleRegistry.allocate(HandleKind.PUMP_STATION, station)
        val spH = superPathCreate()
        val p1 = PathObject().apply { pathName = "alpha" }
        val p2 = PathObject().apply { pathName = "beta" }
        val p1H = HandleRegistry.allocate(HandleKind.PATH_OBJECT, p1)
        val p2H = HandleRegistry.allocate(HandleKind.PATH_OBJECT, p2)
        val spAsPath = superPathAsPathObjectHandle(spH)
        val availTok = CallbackRegistry.register(CallbackRegistry.CallbackKind.BOOL_STRING_CALLBACK, 1L, 0L)
        val policyTok = CallbackRegistry.register(CallbackRegistry.CallbackKind.STRING_HANDLE_STRING_CALLBACK, 1L, 0L)
        val routerTok = CallbackRegistry.register(CallbackRegistry.CallbackKind.HANDLE_MMC_HANDLE_CALLBACK, 1L, 0L)
        try {
            val sp = HandleRegistry.lookup(spH)!!.target as SuperPath
            sp.pathName = "bundle"
            station.addPath(sp)
            val fetchedSpH = pumpStationGetSuperPathHandle(stH, "bundle".toByteArray())
            assertNotEquals(0L, fetchedSpH.raw)
            assertEquals(0, superPathRelease(fetchedSpH))

            assertEquals(0, superPathAddPath(spH, p1H))
            assertEquals(0, superPathAddPath(spH, p2H))
            assertEquals(2, superPathGetContainedPathCount(spH))
            val names = readString { b, s -> superPathGetContainedPathNamesJson(spH, b, s) }
            assertTrue(names.contains("alpha") && names.contains("beta"))

            assertEquals(0, superPathSetDefaultListingMessage(spH, "choose wisely".toByteArray(), 1))
            val hasMsg = intArrayOf(0)
            val msg = readString { b, s -> superPathGetDefaultListingMessage(spH, b, s, hasMsg) }
            assertEquals(1, hasMsg[0])
            assertEquals("choose wisely", msg)

            assertEquals(0, superPathSetStealthHiddenPaths(spH, 1))
            assertEquals(1, superPathGetStealthHiddenPaths(spH))
            assertEquals(0, superPathSetNotifyOnVisibilityChange(spH, 1))
            assertEquals(1, superPathGetNotifyOnVisibilityChange(spH))
            assertEquals(0, superPathSetOmitPathNamesFromSchema(spH, 1))
            assertEquals(1, superPathGetOmitPathNamesFromSchema(spH))

            assertEquals(1, superPathHidePath(spH, "beta".toByteArray(), "locked".toByteArray(), 1))
            assertEquals(0, superPathIsPathVisible(spH, "beta".toByteArray(), stH))
            assertEquals(1, superPathIsPathVisible(spH, "alpha".toByteArray(), stH))
            assertTrue(readString { b, s -> superPathGetHiddenPathNamesJson(spH, stH, b, s) }.contains("beta"))
            assertEquals(1, superPathShowPath(spH, "beta".toByteArray()))
            assertEquals(1, superPathIsPathVisible(spH, "beta".toByteArray(), stH))

            assertEquals(0, superPathSetVisiblePathsJson(spH, "[\"alpha\"]".toByteArray(), "only alpha".toByteArray(), 1))
            assertEquals(1, superPathIsPathVisible(spH, "alpha".toByteArray(), TpipeHandle.NULL))
            assertEquals(0, superPathIsPathVisible(spH, "beta".toByteArray(), TpipeHandle.NULL))
            assertEquals(0, superPathSetPathHiddenReason(spH, "beta".toByteArray(), "later".toByteArray(), 1))

            assertEquals(0, superPathSetPathAvailabilityCallback(spH, "alpha".toByteArray(), "busy".toByteArray(), 1, availTok))
            assertEquals(1, superPathHasDynamicVisibility(spH))
            assertEquals(0, superPathSetAccessPolicyCallback(spH, policyTok))
            assertEquals(0, superPathSetVisibilityFilterCallback(spH, "filtered".toByteArray(), 1, availTok))
            assertEquals(0, superPathSetCustomRouterCallback(spH, routerTok))

            assertEquals(0, superPathSetPathAvailabilityCallback(spH, "alpha".toByteArray(), null, 0, 0L))
            assertEquals(0, superPathSetAccessPolicyCallback(spH, 0L))
            assertEquals(0, superPathSetVisibilityFilterCallback(spH, null, 0, 0L))
            assertEquals(0, superPathSetCustomRouterCallback(spH, 0L))
            assertEquals(1, superPathShowPath(spH, "beta".toByteArray()))
            assertEquals(0, superPathSetOmitPathNamesFromSchema(spH, 0))
            assertEquals(0, superPathHasDynamicVisibility(spH))
        }

        finally {
            CallbackRegistry.release(availTok)
            CallbackRegistry.release(policyTok)
            CallbackRegistry.release(routerTok)
            HandleRegistry.release(spAsPath)
            HandleRegistry.release(p1H)
            HandleRegistry.release(p2H)
            HandleRegistry.release(spH)
            HandleRegistry.release(stH)
        }
    }

    @Test
    fun `B6 gateway signal, config, stage actions, and stages round-trip`()
    {
        val station = PumpStation()
        val stH = HandleRegistry.allocate(HandleKind.PUMP_STATION, station)
        val agentPipe = Pipeline()
        val pipeH = HandleRegistry.allocate(HandleKind.PIPELINE, agentPipe)
        val customTok = CallbackRegistry.register(CallbackRegistry.CallbackKind.HANDLE_VOID_CALLBACK, 1L, 0L)
        val cfgH = pumpStationGatewayConfigCreate(
            name = "gate-1".toByteArray(),
            agentPipelineHandle = pipeH,
            builderToken = 0L,
            systemPrompt = "sys".toByteArray(),
            userPrompt = "usr".toByteArray(),
            userPromptPlacementOrdinal = PumpStationGatewayPromptPlacement.AfterHistory.ordinal,
            historySourceOrdinal = PumpStationGatewayHistorySource.Full.ordinal,
            todoPageKey = "todo-p".toByteArray(),
            todoTaskNumber = 3,
            hasTodoTaskNumber = 1,
        )
        val stageH = pumpStationGatewayStageCreate("stage-1".toByteArray(), "gate-1".toByteArray(), 1)
        try {
            assertNotEquals(0L, cfgH.raw)
            assertNotEquals(0L, stageH.raw)
            val summary = readString { b, s -> pumpStationGatewayConfigGetSummaryJson(cfgH, b, s) }
            assertTrue(summary.contains("\"name\":\"gate-1\""))
            assertTrue(summary.contains("\"todoTaskNumber\":3"))

            assertEquals(0, pumpStationSetGateway(stH, cfgH))
            assertTrue(readString { b, s -> pumpStationGetGatewayNamesJson(stH, b, s) }.contains("gate-1"))

            assertEquals(0, pumpStationSignalGateway(stH, "gate-1".toByteArray()))
            assertEquals(1, pumpStationIsGatewayRequested(stH, "gate-1".toByteArray()))
            val drained = readStringSingleCall { b, s -> pumpStationDrainGatewayRequestsJson(stH, b, s) }
            assertTrue(drained.contains("gate-1"))
            assertEquals(0, pumpStationIsGatewayRequested(stH, "gate-1".toByteArray()))
            assertEquals(0, pumpStationSignalGateway(stH, "gate-1".toByteArray()))
            assertEquals(0, pumpStationClearGatewayRequests(stH))
            assertEquals(0, pumpStationIsGatewayRequested(stH, "gate-1".toByteArray()))

            assertEquals(0, pumpStationGatewayStageAddActionJson(stageH, """{"type":"RevealPath","pathName":"p1"}""".toByteArray()))
            assertEquals(0, pumpStationGatewayStageAddActionJson(stageH, """{"type":"HideSuperPathMember","superPathName":"sp","memberPathName":"m1","reason":"r"}""".toByteArray()))
            assertEquals(0, pumpStationGatewayStageAddActionJson(stageH, """{"type":"SetSetting","setting":"${PumpStationGatewaySetting.MaxTurns.name}","valueType":"int","value":12}""".toByteArray()))
            assertEquals(-5, pumpStationGatewayStageAddActionJson(stageH, """{"type":"UnknownAction"}""".toByteArray()))
            assertEquals(0, pumpStationGatewayStageAddCustomActionCallback(stageH, customTok))

            assertEquals(0, pumpStationSetGatewayStages(stH, "[${stageH.raw}]".toByteArray()))
            val stagesJson = readString { b, s -> pumpStationGetGatewayStagesJson(stH, b, s) }
            assertTrue(stagesJson.contains("\"name\":\"stage-1\"") && stagesJson.contains("\"actionCount\":4"))
            assertEquals(0, pumpStationGetGatewayStageIndex(stH))

            assertEquals(0, pumpStationRemoveGateway(stH, "gate-1".toByteArray()))
            assertFalse(readString { b, s -> pumpStationGetGatewayNamesJson(stH, b, s) }.contains("gate-1"))
        }

        finally {
            CallbackRegistry.release(customTok)
            assertEquals(0, pumpStationGatewayStageRelease(stageH))
            assertEquals(0, pumpStationGatewayConfigRelease(cfgH))
            HandleRegistry.release(pipeH)
            HandleRegistry.release(stH)
        }
    }
}
