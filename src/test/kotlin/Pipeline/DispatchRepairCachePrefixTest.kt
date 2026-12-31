package com.TTT.Pipeline

import com.TTT.Context.ConverseData
import com.TTT.Context.ConverseHistory
import com.TTT.Context.ConverseRole
import com.TTT.Enums.PumpStationHistoryTransport
import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.Pipe
import com.TTT.Pipe.TokenBudgetSettings
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Verifies that dispatch JSON repair retries preserve the cached prompt prefix
 * across history transport modes and never leak rejected output when disabled.
 */
class DispatchRepairCachePrefixTest
{
    private class RecordingDispatchPipe(private val responses: MutableList<String>) : Pipe()
    {
        val seenInputs = mutableListOf<MultimodalContent>()

        override suspend fun generateText(promptInjector: String): String = ""

        override suspend fun generateContent(content: MultimodalContent): MultimodalContent
        {
            seenInputs.add(content)
            val next = if(responses.isNotEmpty()) responses.removeAt(0) else "{}"
            return MultimodalContent(text = next)
        }

        override fun truncateModuleContext(): Pipe = this
    }

    @Test
    fun `ContextOnly multi-path repair retry preserves exact converseHistory prefix and appends failure at tail`() = runBlocking {
        val dispatchPipe = RecordingDispatchPipe(
            mutableListOf(
                "not valid json at all",
                """{"paths":[{"pathName":"echo","inputData":{"msg":"ok"},"pathSelectionRationale":"retry"}],"batchRationale":"retry"}"""
            )
        )
        val judgePipe = RecordingDispatchPipe(
            mutableListOf("""{"isComplete":true,"shouldTerminate":false,"reason":"done"}""")
        )
        val station = pumpStation("repair-prefix-multi") {
            pathExecutionShape = PathExecutionShape.MultiPath
            waitPolicy {
                joinAllPathsOnMultiDispatch = true
            }
            judgeRunMode = PumpStationJudgeRunMode.FlagTriggered
            judgeAgent = Pipeline().apply { add(judgePipe) }
            dispatchAgent = Pipeline().apply { add(dispatchPipe) }
            promptConfiguration {
                historyTransport = PumpStationHistoryTransport.ContextOnly
            }
            failurePolicy = PumpStationFailurePolicy(
                repairInvalidDispatchJson = true,
                maxDispatchRepairAttempts = 1
            )
            path("echo") {
                description = "Echo"
                setExecutionFunction { content, st, _, _ ->
                    st.requestJudgeNextTurn()
                    MultimodalContent(text = "ECHO:${content.text}").apply { passPipeline = true }
                }
            }
        }

        val exit = station.executeLocal(MultimodalContent(text = "Do the work"))
        assertEquals(2, dispatchPipe.seenInputs.size)

        val initialInput = dispatchPipe.seenInputs[0]
        val retryInput = dispatchPipe.seenInputs[1]
        val initialHistory = initialInput.context.converseHistory.history
        val retryHistory = retryInput.context.converseHistory.history

        assertEquals(initialHistory.size + 1, retryHistory.size)
        for(i in initialHistory.indices)
        {
            assertEquals(initialHistory[i].role, retryHistory[i].role)
            assertEquals(initialHistory[i].content.text, retryHistory[i].content.text)
        }

        assertEquals(ConverseRole.user, retryHistory[0].role)
        assertEquals(ConverseRole.assistant, retryHistory.last().role)
        assertTrue(retryHistory.last().content.text.contains("not valid json at all"))
        assertTrue(retryInput.text.contains("PathRequestList"))
        assertTrue(retryInput.text.contains("inputData"))
        assertTrue(exit.text.contains("ECHO") || station.getTaskState().lastPathResult?.text?.contains("ECHO") == true)
    }

    @Test
    fun `ContextOnly single-path repair respects includeRejectedDispatchOutputInRepairPrompt=false`()
    {
        val station = pumpStation("repair-prefix-redact") {
            pathExecutionShape = PathExecutionShape.SinglePath
            dispatchAgent = Pipeline()
            promptConfiguration {
                historyTransport = PumpStationHistoryTransport.ContextOnly
            }
            failurePolicy = PumpStationFailurePolicy(
                includeRejectedDispatchOutputInRepairPrompt = false
            )
            path("noop") {
                description = "No-op"
                setExecutionFunction { c, _, _, _ -> c }
            }
        }

        val prefixHistory = ConverseHistory().apply {
            history.add(ConverseData(role = ConverseRole.user, content = MultimodalContent(text = "Original user request")))
            history.add(ConverseData(role = ConverseRole.assistant, content = MultimodalContent(text = "Prior step output")))
        }
        val baseInput = MultimodalContent(text = "Select the next path to invoke.").apply {
            context.converseHistory = prefixHistory
        }
        val secretBad = MultimodalContent(text = "SECRET_LEAK_TOKEN_999")

        val retryInput = station.buildPrefixPreservingRepairContent(baseInput, secretBad, multiPath = false)
        assertEquals(4, retryInput.context.converseHistory.history.size)
        assertEquals("Original user request", retryInput.context.converseHistory.history[0].content.text)
        assertEquals("Prior step output", retryInput.context.converseHistory.history[1].content.text)
        assertFalse(retryInput.text.contains("SECRET_LEAK_TOKEN_999"))
        assertFalse(retryInput.context.converseHistory.history.last().content.text.contains("SECRET_LEAK_TOKEN_999"))
    }

    @Test
    fun `TextOnly repair appends notice as suffix preserving exact baseInput prefix`()
    {
        val station = pumpStation("repair-prefix-textonly") {
            pathExecutionShape = PathExecutionShape.MultiPath
            dispatchAgent = Pipeline()
            promptConfiguration {
                historyTransport = PumpStationHistoryTransport.TextOnly
            }
            path("noop") {
                description = "No-op"
                setExecutionFunction { c, _, _, _ -> c }
            }
        }
        val baseInput = MultimodalContent(text = "PREFIX_HISTORY_AND_PROMPT")
        val retryInput = station.buildPrefixPreservingRepairContent(baseInput, MultimodalContent(text = "bad"), multiPath = true)

        assertTrue(retryInput.text.startsWith("PREFIX_HISTORY_AND_PROMPT\n\n"))
        assertTrue(retryInput.text.contains("PathRequestList"))
        assertTrue(retryInput.text.contains("\"inputData\""))
    }

    @Test
    fun `DEFAULT_DISPATCH_PROMPT_MULTI and buildMultiPathRepairPrompt advertise inputData`()
    {
        assertTrue(DEFAULT_DISPATCH_PROMPT_MULTI.contains("\"inputData\""))
        assertFalse(DEFAULT_DISPATCH_PROMPT_MULTI.contains("\"pathSchema\""))

        val station = pumpStation("repair-schema-check") {
            pathExecutionShape = PathExecutionShape.MultiPath
            dispatchAgent = Pipeline()
            path("noop") {
                description = "No-op"
                setExecutionFunction { c, _, _, _ -> c }
            }
        }
        val repairText = station.buildMultiPathRepairPrompt(MultimodalContent(text = "oops")).text
        assertTrue(repairText.contains("\"inputData\""))
        assertFalse(repairText.contains("\"pathSchema\""))
    }

    @Test
    fun `ContextOnly multi-path repair retry preserves converseHistory when tokenBudgetSettings is enabled`() = runBlocking {
        val dispatchPipe = RecordingDispatchPipe(
            mutableListOf(
                "not valid json at all",
                """{"paths":[{"pathName":"echo","inputData":{"msg":"ok"},"pathSelectionRationale":"retry"}],"batchRationale":"retry"}"""
            )
        ).apply {
            setTokenBudget(
                TokenBudgetSettings(
                    contextWindowSize = 128_000,
                    maxTokens = 4_096,
                    allowUserPromptTruncation = true
                )
            )
        }
        val judgePipe = RecordingDispatchPipe(
            mutableListOf("""{"isComplete":true,"shouldTerminate":false,"reason":"done"}""")
        )
        val station = pumpStation("repair-prefix-budgeted-multi") {
            pathExecutionShape = PathExecutionShape.MultiPath
            waitPolicy {
                joinAllPathsOnMultiDispatch = true
            }
            judgeRunMode = PumpStationJudgeRunMode.FlagTriggered
            judgeAgent = Pipeline().apply { add(judgePipe) }
            dispatchAgent = Pipeline().apply { add(dispatchPipe) }
            promptConfiguration {
                historyTransport = PumpStationHistoryTransport.ContextOnly
            }
            failurePolicy = PumpStationFailurePolicy(
                repairInvalidDispatchJson = true,
                maxDispatchRepairAttempts = 1
            )
            path("echo") {
                description = "Echo"
                setExecutionFunction { content, st, _, _ ->
                    st.requestJudgeNextTurn()
                    MultimodalContent(text = "ECHO:${content.text}").apply { passPipeline = true }
                }
            }
        }

        val exit = station.executeLocal(MultimodalContent(text = "Do the work"))
        assertEquals(2, dispatchPipe.seenInputs.size)

        val initialHistory = dispatchPipe.seenInputs[0].context.converseHistory.history
        val retryHistory = dispatchPipe.seenInputs[1].context.converseHistory.history

        assertTrue(initialHistory.isNotEmpty())
        assertEquals(initialHistory.size + 1, retryHistory.size)
        assertTrue(retryHistory.any { it.content.text.contains("Do the work") })
        assertEquals(ConverseRole.assistant, retryHistory.last().role)
        assertTrue(retryHistory.last().content.text.contains("not valid json at all"))
        assertTrue(exit.text.contains("ECHO") || station.getTaskState().lastPathResult?.text?.contains("ECHO") == true)
    }
}
