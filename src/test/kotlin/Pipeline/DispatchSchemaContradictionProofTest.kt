package com.TTT.Pipeline

import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.Pipe
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Regression tests verifying that TPipe's PumpStation dispatch system prompt and `Pipe.jsonOutput`
 * emit a single, consistent contract matching `inputData` — without leaking legacy `pathSchema`,
 * without advertising programmatic-only gateways, and without double-injecting `defaultJsonOutput`
 * across repeated `applySystemPrompt()` calls.
 */
class DispatchSchemaContradictionProofTest
{
    private class CapturingPipe(private val responses: MutableList<String>) : Pipe()
    {
        constructor(singleResponse: String) : this(mutableListOf(singleResponse))

        val capturedPrompts = mutableListOf<String>()
        val capturedJsonOutputs = mutableListOf<String>()

        override suspend fun generateText(promptInjector: String): String = ""

        override suspend fun generateContent(content: MultimodalContent): MultimodalContent
        {
            capturedPrompts.add(getSystemPromptForTest())
            capturedJsonOutputs.add(jsonOutput)
            val next = if(responses.isNotEmpty()) responses.removeAt(0) else "{}"
            return MultimodalContent(text = next)
        }

        override fun truncateModuleContext(): Pipe = this
    }

    @Test
    fun `MultiPath dispatch prompt omits legacy pathSchema, omits gatewayRequest, and does not double-inject across turns`() = runBlocking {
        val dispatchPipe = CapturingPipe(
            mutableListOf(
                """{"paths":[{"pathName":"step","inputData":{"msg":"one"},"pathSelectionRationale":"first"}],"batchRationale":"run step"}""",
                """{"paths":[{"pathName":"echo","inputData":{"msg":"hi"},"pathSelectionRationale":"done"}],"batchRationale":"finish"}"""
            )
        )
        val judgePipe = CapturingPipe(
            """{"isComplete":true,"shouldTerminate":false,"reason":"done"}"""
        )

        val station = pumpStation("dispatch-schema-clean-multi") {
            pathExecutionShape = PathExecutionShape.MultiPath
            waitPolicy {
                joinAllPathsOnMultiDispatch = true
            }
            judgeRunMode = PumpStationJudgeRunMode.FlagTriggered
            judgeAgent = Pipeline().apply { add(judgePipe) }
            dispatchAgent = Pipeline().apply { add(dispatchPipe) }
            path("step") {
                description = "Intermediate step"
                schema = """{"type":"object","required":["msg"],"properties":{"msg":{"type":"string"}}}"""
                setExecutionFunction { content, _, _, _ ->
                    MultimodalContent(text = "step:${content.text}")
                }
            }
            path("echo") {
                description = "Echo message"
                schema = """{"type":"object","required":["msg"],"properties":{"msg":{"type":"string"}}}"""
                setExecutionFunction { _, st, _, _ ->
                    st.requestJudgeNextTurn()
                    MultimodalContent(text = "ok").apply { passPipeline = true }
                }
            }
        }

        station.executeLocal(MultimodalContent(text = "Say hello"))

        assertEquals(2, dispatchPipe.capturedPrompts.size)
        dispatchPipe.capturedPrompts.forEachIndexed { idx, prompt ->
            val reflectedSchemaSection = prompt.substringAfter("\nPathRequestList schema:\n").substringBefore("=== Output Requirement ===")
            assertTrue(reflectedSchemaSection.contains("\"pathName\""), "turn $idx missing pathName")
            assertTrue(reflectedSchemaSection.contains("\"inputData\""), "turn $idx missing inputData")
            assertTrue(reflectedSchemaSection.contains("\"pathSelectionRationale\""), "turn $idx missing pathSelectionRationale")
            assertFalse(prompt.contains("\"pathSchema\""), "turn $idx leaked legacy pathSchema")
            assertFalse(prompt.contains("\"gatewayRequest\""), "turn $idx leaked gatewayRequest without llmRequestable gateway")
            assertFalse(prompt.contains("The json output schema is as follows:"), "turn $idx double-injected defaultJsonOutput")
        }

        dispatchPipe.capturedJsonOutputs.forEach { jsonOut ->
            assertTrue(jsonOut.contains("\"inputData\""))
            assertFalse(jsonOut.contains("\"pathSchema\""))
            assertFalse(jsonOut.contains("\"gatewayRequest\""))
        }
    }

    @Test
    fun `MultiPath dispatch prompt omits gatewayRequest when registered gateways are programmatic-only`() = runBlocking {
        val dispatchPipe = CapturingPipe(
            """{"paths":[{"pathName":"echo","inputData":{"msg":"hi"},"pathSelectionRationale":"test"}],"batchRationale":"single"}"""
        )
        val judgePipe = CapturingPipe(
            """{"isComplete":true,"shouldTerminate":false,"reason":"done"}"""
        )

        val station = pumpStation("dispatch-schema-programmatic-gateway") {
            pathExecutionShape = PathExecutionShape.MultiPath
            waitPolicy {
                joinAllPathsOnMultiDispatch = true
            }
            judgeRunMode = PumpStationJudgeRunMode.FlagTriggered
            judgeAgent = Pipeline().apply { add(judgePipe) }
            dispatchAgent = Pipeline().apply { add(dispatchPipe) }
            gateway("plan_readiness") {
                systemPrompt = "Check readiness"
            }
            path("echo") {
                description = "Echo message"
                setExecutionFunction { _, st, _, _ ->
                    st.requestJudgeNextTurn()
                    MultimodalContent(text = "ok").apply { passPipeline = true }
                }
            }
        }

        station.executeLocal(MultimodalContent(text = "Say hello"))

        val prompt = dispatchPipe.capturedPrompts.single()
        assertFalse(prompt.contains("\"gatewayRequest\""))
        assertFalse(prompt.contains("\"pathSchema\""))
        assertFalse(dispatchPipe.capturedJsonOutputs.single().contains("\"gatewayRequest\""))
    }

    @Test
    fun `MultiPath dispatch prompt advertises gatewayRequest and gateway names when llmRequestable is true`() = runBlocking {
        val dispatchPipe = CapturingPipe(
            """{"paths":[{"pathName":"echo","inputData":{"msg":"hi"},"pathSelectionRationale":"test"}],"batchRationale":"single"}"""
        )
        val judgePipe = CapturingPipe(
            """{"isComplete":true,"shouldTerminate":false,"reason":"done"}"""
        )

        val station = pumpStation("dispatch-schema-llm-gateway") {
            pathExecutionShape = PathExecutionShape.MultiPath
            waitPolicy {
                joinAllPathsOnMultiDispatch = true
            }
            judgeRunMode = PumpStationJudgeRunMode.FlagTriggered
            judgeAgent = Pipeline().apply { add(judgePipe) }
            dispatchAgent = Pipeline().apply { add(dispatchPipe) }
            gateway("review-gate") {
                llmRequestable = true
                systemPrompt = "Review work"
            }
            path("echo") {
                description = "Echo message"
                setExecutionFunction { _, st, _, _ ->
                    st.requestJudgeNextTurn()
                    MultimodalContent(text = "ok").apply { passPipeline = true }
                }
            }
        }

        station.executeLocal(MultimodalContent(text = "Say hello"))

        val prompt = dispatchPipe.capturedPrompts.single()
        assertTrue(prompt.contains("\"gatewayRequest\""))
        assertTrue(prompt.contains("review-gate"))
        assertFalse(prompt.contains("\"pathSchema\""))
        assertTrue(dispatchPipe.capturedJsonOutputs.single().contains("\"gatewayRequest\""))
    }

    @Test
    fun `SinglePath dispatch prompt with requirePathSelectionRationale=false omits pathSchema, gatewayRequest, rationale, and defaultJsonOutput`() = runBlocking {
        val dispatchPipe = CapturingPipe(
            """{"pathName":"echo","inputData":{"msg":"hi"}}"""
        )
        val judgePipe = CapturingPipe(
            """{"isComplete":true,"shouldTerminate":false,"reason":"done"}"""
        )

        val station = pumpStation("dispatch-schema-clean-single") {
            pathExecutionShape = PathExecutionShape.SinglePath
            judgeRunMode = PumpStationJudgeRunMode.FlagTriggered
            judgeAgent = Pipeline().apply { add(judgePipe) }
            dispatchAgent = Pipeline().apply { add(dispatchPipe) }
            failurePolicy = PumpStationFailurePolicy(requirePathSelectionRationale = false)
            path("echo") {
                description = "Echo message"
                setExecutionFunction { _, st, _, _ ->
                    st.requestJudgeNextTurn()
                    MultimodalContent(text = "ok").apply { passPipeline = true }
                }
            }
        }

        station.executeLocal(MultimodalContent(text = "Say hello"))

        val prompt = dispatchPipe.capturedPrompts.single()
        assertTrue(prompt.contains("\"pathName\""))
        assertTrue(prompt.contains("\"inputData\""))
        assertFalse(prompt.contains("\"pathSchema\""))
        assertFalse(prompt.contains("\"gatewayRequest\""))
        assertFalse(prompt.contains("\"pathSelectionRationale\""))
        assertFalse(prompt.contains("The json output schema is as follows:"))
    }

    @Test
    fun `legacy PathRequest with pathSchema still deserializes and executes`() = runBlocking {
        val dispatchPipe = CapturingPipe(
            """{"pathName":"echo","pathSchema":"{\"msg\":\"legacy\"}"}"""
        )
        val judgePipe = CapturingPipe(
            """{"isComplete":true,"shouldTerminate":false,"reason":"done"}"""
        )

        var seenInput = ""
        val station = pumpStation("dispatch-schema-legacy-compat") {
            pathExecutionShape = PathExecutionShape.SinglePath
            judgeRunMode = PumpStationJudgeRunMode.FlagTriggered
            judgeAgent = Pipeline().apply { add(judgePipe) }
            dispatchAgent = Pipeline().apply { add(dispatchPipe) }
            path("echo") {
                description = "Echo message"
                setExecutionFunction { content, st, _, _ ->
                    seenInput = content.text
                    st.requestJudgeNextTurn()
                    MultimodalContent(text = "ok").apply { passPipeline = true }
                }
            }
        }

        station.executeLocal(MultimodalContent(text = "Say hello"))

        assertTrue(seenInput.contains("Say hello"))
        assertTrue(seenInput.contains("legacy"))
    }
}
