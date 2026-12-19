package com.TTT.Native

import com.TTT.Context.ConverseHistory
import com.TTT.Context.ConverseRole
import com.TTT.Enums.PumpStationGatewaySetting
import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.TokenUsage
import com.TTT.Pipeline.PumpStation
import com.TTT.Pipeline.SuperPath
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class AbiDriftCatchupTest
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

    private fun readString(call: (ByteArray?, IntArray) -> Int): String
    {
        val sz = IntArray(1)
        assertEquals(0, call(null, sz))
        val buf = ByteArray(sz[0])
        assertEquals(0, call(buf, sz))
        val end = buf.indexOf(0).let { if(it < 0) buf.size else it }
        return String(buf, 0, end, Charsets.UTF_8)
    }

    @Test
    fun pumpStationGatewaySettingOrdinalsMatchHeader()
    {
        assertEquals(0, PumpStationGatewaySetting.ForegroundTurnInterval.ordinal)
        assertEquals(1, PumpStationGatewaySetting.BackgroundTurnInterval.ordinal)
        assertEquals(2, PumpStationGatewaySetting.LorebookTurnInterval.ordinal)
        assertEquals(3, PumpStationGatewaySetting.SummaryTurnInterval.ordinal)
        assertEquals(4, PumpStationGatewaySetting.MaxConcurrentForegroundAgents.ordinal)
        assertEquals(5, PumpStationGatewaySetting.MaxConcurrentBackgroundAgents.ordinal)
        assertEquals(6, PumpStationGatewaySetting.CompactionThreshold.ordinal)
        assertEquals(7, PumpStationGatewaySetting.MaxTurnHistorySize.ordinal)
        assertEquals(8, PumpStationGatewaySetting.MaxTurns.ordinal)
    }

    @Test
    fun pumpStationIntervalsAndDispatchFailureGuardRoundTrip()
    {
        val ps = PumpStation()
        val h = HandleRegistry.allocate(HandleKind.PUMP_STATION, ps)
        try {
            val v = IntArray(1)
            val has = IntArray(1)

            assertEquals(0, pumpStationGetLorebookTurnInterval(h, v, has))
            assertEquals(0, has[0])
            assertEquals(0, pumpStationSetLorebookTurnInterval(h, 4, 1))
            assertEquals(0, pumpStationGetLorebookTurnInterval(h, v, has))
            assertEquals(1, has[0])
            assertEquals(4, v[0])
            assertEquals(0, pumpStationSetLorebookTurnInterval(h, 0, 0))
            assertEquals(0, pumpStationGetLorebookTurnInterval(h, v, has))
            assertEquals(0, has[0])

            assertEquals(0, pumpStationGetSummaryTurnInterval(h, v, has))
            assertEquals(0, has[0])
            assertEquals(0, pumpStationSetSummaryTurnInterval(h, 7, 1))
            assertEquals(0, pumpStationGetSummaryTurnInterval(h, v, has))
            assertEquals(1, has[0])
            assertEquals(7, v[0])
            assertEquals(0, pumpStationSetSummaryTurnInterval(h, 0, 0))
            assertEquals(0, pumpStationGetSummaryTurnInterval(h, v, has))
            assertEquals(0, has[0])

            assertEquals(0, pumpStationGetMaxConsecutiveDispatchFailures(h, v, has))
            assertEquals(0, has[0])
            assertEquals(0, pumpStationSetMaxConsecutiveDispatchFailures(h, 3, 1))
            assertEquals(0, pumpStationGetMaxConsecutiveDispatchFailures(h, v, has))
            assertEquals(1, has[0])
            assertEquals(3, v[0])
            assertEquals(0, pumpStationSetMaxConsecutiveDispatchFailures(h, 0, 0))
            assertEquals(0, pumpStationGetMaxConsecutiveDispatchFailures(h, v, has))
            assertEquals(0, has[0])
        }

        finally {
            HandleRegistry.release(h)
        }
    }

    @Test
    fun pumpStationHealthHookValidationAndClear()
    {
        val ps = PumpStation()
        val h = HandleRegistry.allocate(HandleKind.PUMP_STATION, ps)
        try {
            assertEquals(0, pumpStationHasHealthTriggerFunction(h))
            assertEquals(0, pumpStationHasPreHealthContextFunction(h))
            assertEquals(0, pumpStationHasPostHealthCheckFunction(h))

            assertEquals(-5, pumpStationSetHealthTriggerFunctionCallback(h, 99999L))
            assertEquals(-5, pumpStationSetPreHealthContextFunctionCallback(h, 99999L))
            assertEquals(-5, pumpStationSetPostHealthCheckFunctionCallback(h, 99999L))

            assertEquals(0, pumpStationClearHealthTriggerFunctionCallback(h))
            assertEquals(0, pumpStationClearPreHealthContextFunctionCallback(h))
            assertEquals(0, pumpStationClearPostHealthCheckFunctionCallback(h))
        }

        finally {
            HandleRegistry.release(h)
        }
    }

    @Test
    fun gatewayConfigExAndSummaryIncludeLlmRequestable()
    {
        val cfgH = pumpStationGatewayConfigCreateEx(
            name = "gate-ex".toByteArray(Charsets.UTF_8),
            agentPipelineHandle = TpipeHandle.NULL,
            builderToken = 0L,
            systemPrompt = "sys".toByteArray(Charsets.UTF_8),
            userPrompt = "usr".toByteArray(Charsets.UTF_8),
            userPromptPlacementOrdinal = 0,
            historySourceOrdinal = 0,
            todoPageKey = null,
            todoTaskNumber = 0,
            hasTodoTaskNumber = 0,
            llmRequestable = 1,
        )
        assertNotEquals(TpipeHandle.NULL, cfgH)
        try {
            val summary = readString { buf, sz -> pumpStationGatewayConfigGetSummaryJson(cfgH, buf, sz) }
            assertTrue(summary.contains("\"llmRequestable\":true"), "Expected llmRequestable=true in $summary")
        }

        finally {
            pumpStationGatewayConfigRelease(cfgH)
        }

        val cfgDefaultH = pumpStationGatewayConfigCreate(
            name = "gate-def".toByteArray(Charsets.UTF_8),
            agentPipelineHandle = TpipeHandle.NULL,
            builderToken = 0L,
            systemPrompt = null,
            userPrompt = null,
            userPromptPlacementOrdinal = 0,
            historySourceOrdinal = 0,
            todoPageKey = null,
            todoTaskNumber = 0,
            hasTodoTaskNumber = 0,
        )
        assertNotEquals(TpipeHandle.NULL, cfgDefaultH)
        try {
            val summary = readString { buf, sz -> pumpStationGatewayConfigGetSummaryJson(cfgDefaultH, buf, sz) }
            assertTrue(summary.contains("\"llmRequestable\":false"), "Expected llmRequestable=false in $summary")
        }

        finally {
            pumpStationGatewayConfigRelease(cfgDefaultH)
        }
    }

    @Test
    fun superPathAliasesRoundTrip()
    {
        val sp = SuperPath()
        val spH = HandleRegistry.allocate(HandleKind.SUPER_PATH, sp)
        try {
            assertEquals(0, superPathRegisterAlias(spH, "alt1".toByteArray(), "target".toByteArray()))
            assertEquals(0, superPathRegisterAliasesJson(spH, "target".toByteArray(), "[\"alt2\",\"alt3\"]".toByteArray()))
            val json = readString { buf, sz -> superPathGetAliasesForJson(spH, "target".toByteArray(), buf, sz) }
            assertEquals("[\"alt1\",\"alt2\",\"alt3\"]", json)
        }

        finally {
            HandleRegistry.release(spH)
        }
    }

    @Test
    fun pathExecutionStructuredExceptionRoundTrip()
    {
        val input = """{"code":"BAD_ARG","message":"missing id","pathName":"search","retryable":false,"details":{"field":"id"}}"""
        val exH = pathExecutionStructuredExceptionCreateFromJson(input.toByteArray(Charsets.UTF_8))
        assertNotEquals(TpipeHandle.NULL, exH)
        try {
            val out = readString { buf, sz -> pathExecutionStructuredExceptionGetErrorJson(exH, buf, sz) }
            assertTrue(out.contains("\"code\":\"BAD_ARG\""), out)
            assertTrue(out.contains("\"retryable\":false"), out)
            assertTrue(out.contains("\"field\":\"id\""), out)
        }

        finally {
            HandleRegistry.release(exH)
        }
    }

    @Test
    fun tokenUsageAndPipeCacheAccessorsRoundTrip()
    {
        val usageH = NativeBridge.createTokenUsage()
        assertNotEquals(0L, usageH)
        try {
            assertEquals(0, NativeBridge.tokenUsageSetCacheReadInputTokens(usageH, "12".toByteArray()))
            assertEquals(0, NativeBridge.tokenUsageSetCacheCreationInputTokens(usageH, "34".toByteArray()))
            assertEquals(0, NativeBridge.tokenUsageSetTotalCacheReadInputTokens(usageH, "56".toByteArray()))
            assertEquals(0, NativeBridge.tokenUsageSetTotalCacheCreationInputTokens(usageH, "78".toByteArray()))

            assertEquals("12", readString { buf, sz -> NativeBridge.tokenUsageGetCacheReadInputTokens(usageH, buf, sz) })
            assertEquals("34", readString { buf, sz -> NativeBridge.tokenUsageGetCacheCreationInputTokens(usageH, buf, sz) })
            assertEquals("56", readString { buf, sz -> NativeBridge.tokenUsageGetTotalCacheReadInputTokens(usageH, buf, sz) })
            assertEquals("78", readString { buf, sz -> NativeBridge.tokenUsageGetTotalCacheCreationInputTokens(usageH, buf, sz) })
        }

        finally {
            NativeBridge.releaseTokenUsage(usageH)
        }

        val pipeH = NativeBridge.createPipe()
        assertNotEquals(TpipeHandle.NULL, pipeH)
        try {
            assertEquals(0, pipeAddChildUsageWithCache(pipeH, "child-c".toByteArray(), 10, 20, 30, 40))
            assertEquals(30, pipeGetTotalCacheReadInputTokens(pipeH))
            assertEquals(40, pipeGetTotalCacheCreationInputTokens(pipeH))
            assertEquals(0, pipeGetCacheReadInputTokens(pipeH))
            assertEquals(0, pipeGetCacheCreationInputTokens(pipeH))
            val childJson = readString { buf, sz -> NativeBridge.pipeGetChildPipeTokensJson(pipeH, buf, sz) }
            assertTrue(childJson.contains("\"cacheReadInputTokens\":30"), childJson)
            assertTrue(childJson.contains("\"cacheCreationInputTokens\":40"), childJson)
            assertTrue(childJson.contains("\"totalCacheReadInputTokens\":30"), childJson)
            assertTrue(childJson.contains("\"totalCacheCreationInputTokens\":40"), childJson)
        }

        finally {
            NativeBridge.releasePipe(pipeH)
        }
    }

    @Test
    fun converseHistoryMessageBuilderBridgeRoundTrip()
    {
        assertEquals("assistant", readString { buf, sz ->
            converseHistoryMessageBuilderMapRoleToWire(ConverseRole.assistant.ordinal, buf, sz)
        })
        assertEquals("user", readString { buf, sz ->
            converseHistoryMessageBuilderMapRoleToWire(ConverseRole.user.ordinal, buf, sz)
        })

        val emptyContent = MultimodalContent(text = "hi")
        val emptyH = HandleRegistry.allocate(HandleKind.CONTENT, emptyContent)
        try {
            assertEquals(0, converseHistoryMessageBuilderHasStructuredHistory(emptyH))
        }

        finally {
            HandleRegistry.release(emptyH)
        }

        val history = ConverseHistory()
        history.add(ConverseRole.user, MultimodalContent(text = "hello"))
        history.add(ConverseRole.assistant, MultimodalContent(text = "hi there"))
        val richContent = MultimodalContent(text = "next").apply { context.converseHistory = history }
        val richH = HandleRegistry.allocate(HandleKind.CONTENT, richContent)
        val histH = HandleRegistry.allocate(HandleKind.CONVERSE_HISTORY, history)
        try {
            assertEquals(1, converseHistoryMessageBuilderHasStructuredHistory(richH))
            val json = readString { buf, sz ->
                converseHistoryMessageBuilderBuildMultiTurnMessagesJson(histH, "next".toByteArray(), 1, buf, sz)
            }
            assertTrue(json.contains("\"role\":\"user\",\"text\":\"hello\""), json)
            assertTrue(json.contains("\"role\":\"assistant\",\"text\":\"hi there\""), json)
            assertTrue(json.contains("\"role\":\"user\",\"text\":\"next\""), json)
            assertFalse(json.isBlank())
        }

        finally {
            HandleRegistry.release(histH)
            HandleRegistry.release(richH)
        }
    }
}
