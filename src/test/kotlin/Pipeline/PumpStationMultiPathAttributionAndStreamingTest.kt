package com.TTT.Pipeline

import com.TTT.Context.ConverseRole
import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.Pipe
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue


/**
 * Verifies opt-in MultiPath call/result history attribution and
 * `streamInternalControlAgents` callback isolation on [PumpStation].
 */
class PumpStationMultiPathAttributionAndStreamingTest
{
    @Test
    fun `recordMultiPathCallAttribution records valid PathRequestList JSON assistant call and harness result while keeping lastPathResult unwrapped`() = runBlocking {
        val largeContent = "line\n".repeat(400)
        val dispatchOutputs = mutableListOf(
            """{"paths":[{"pathName":"session_and_artifacts","inputData":{"op":"invoke","pathName":"artifact.readText","args":{"artifactId":"abc-123","body":"$largeContent"}},"pathSelectionRationale":"read plan"}],"batchRationale":"inspect"}""".replace("\n", "\\n"),
            """{"paths":[{"pathName":"respond","inputData":{"message":"All done"},"pathSelectionRationale":"finish"}],"batchRationale":"complete"}"""
        )

        val dispatchPipe = Pipeline().apply {
            add(object : Pipe()
            {
                override suspend fun generateText(promptInjector: String): String =
                    if(dispatchOutputs.isNotEmpty()) dispatchOutputs.removeAt(0) else "{}"

                override fun truncateModuleContext(): Pipe = this
            })
        }

        val judgePipe = Pipeline().apply {
            add(object : Pipe()
            {
                override suspend fun generateText(promptInjector: String): String =
                    """{"isComplete":true,"shouldTerminate":false,"reason":"done"}"""

                override fun truncateModuleContext(): Pipe = this
            })
        }

        val station = pumpStation("AttributedMultiPathStation") {
            pathExecutionShape = PathExecutionShape.MultiPath
            waitPolicy {
                joinAllPathsOnMultiDispatch = true
                defaultTimeoutMs = 5_000L
            }
            judgeRunMode = PumpStationJudgeRunMode.FlagTriggered
            dispatchAgent = dispatchPipe
            judgeAgent = judgePipe
            promptConfiguration {
                recordMultiPathCallAttribution = true
            }
            path("session_and_artifacts") {
                description = "Artifact helper"
                setExecutionFunction { _, _, _, _ -> MultimodalContent(text = "# Plan body") }
            }
            path("respond") {
                description = "Final response"
                setExecutionFunction { input, st, _, _ ->
                    st.requestJudgeNextTurn()
                    MultimodalContent(text = "Final plain text")
                }
            }
        }
        station.setJudgeJsonContractEnabled(true)

        val finalOutput = station.executeLocal(MultimodalContent(text = "Check the plan"))
        assertEquals("Final plain text", finalOutput.text)
        assertEquals("Final plain text", station.getTaskState().lastPathResult?.text)

        val history = station.turnHistory.history
        val dispatchCallEntry = history.firstOrNull {
            it.role == ConverseRole.assistant && it.content.text.trimStart().startsWith("{") && it.content.text.contains("session_and_artifacts")
        }
        assertNotNull(dispatchCallEntry, "Expected assistant PathRequestList JSON entry in turnHistory")
        assertFalse(history.any { it.role == ConverseRole.assistant && it.content.text.startsWith("[Dispatched Paths]") }, "Assistant history must not contain [Dispatched Paths] pseudo-syntax")
        assertFalse(dispatchCallEntry.content.text.contains("chars>"), "Assistant history must not contain <N chars> placeholders")
        assertFalse(dispatchCallEntry.content.text.contains("<array("), "Assistant history must not contain <array(N)> placeholders")

        val parsed = Json.parseToJsonElement(dispatchCallEntry.content.text).jsonObject
        val paths = parsed["paths"]?.jsonArray
        assertNotNull(paths, "Assistant history JSON must contain a 'paths' array")
        assertEquals(1, paths.size)
        val firstPath = paths[0].jsonObject
        assertEquals("session_and_artifacts", firstPath["pathName"]?.jsonPrimitive?.content)
        val inputData = firstPath["inputData"]?.jsonObject
        assertNotNull(inputData)
        assertEquals("invoke", inputData["op"]?.jsonPrimitive?.content)
        assertEquals("artifact.readText", inputData["pathName"]?.jsonPrimitive?.content)
        val args = inputData["args"]?.jsonObject
        assertNotNull(args)
        assertEquals("abc-123", args["artifactId"]?.jsonPrimitive?.content)
        val body = args["body"]?.jsonPrimitive?.content
        assertNotNull(body)
        assertTrue(body.endsWith("[truncated in history]"), "Oversized string should be compacted as a valid JSON string")
        assertTrue(body.length < largeContent.length)

        val resultEntry = history.firstOrNull {
            it.role == ConverseRole.harness && it.content.text.startsWith("[Path Result: session_and_artifacts")
        }
        assertTrue(resultEntry != null, "Expected harness [Path Result: ...] entry in turnHistory")
        assertTrue(resultEntry.content.text.contains("op=invoke, pathName=artifact.readText, artifactId=abc-123"))
        assertTrue(resultEntry.content.text.endsWith("# Plan body"))
    }


    @Test
    fun `summarizePathRequestForHistory truncates oversized string values`()
    {
        val largeText = "x".repeat(500)
        val request = PathRequest(
            pathName = "session_and_artifacts",
            inputData = buildJsonObject {
                put("op", JsonPrimitive("invoke"))
                put("pathName", JsonPrimitive("artifact.publishText"))
                put("args", buildJsonObject {
                    put("displayName", JsonPrimitive("ApexCalc Plan"))
                    put("text", JsonPrimitive(largeText))
                })
            }
        )

        val summary = summarizePathRequestForHistory(request)
        assertTrue(summary.contains("op=invoke"))
        assertTrue(summary.contains("pathName=artifact.publishText"))
        assertTrue(summary.contains("displayName=ApexCalc Plan"))
        assertTrue(summary.contains("text=<500 chars>"))
        assertFalse(summary.contains(largeText))
    }


    @Test
    fun `streamInternalControlAgents false isolates streaming callback to dispatchAgent only`()
    {
        val pipes = linkedMapOf<String, Pipe>()
        fun trackingPipeline(label: String): Pipeline
        {
            val pipe = object : Pipe()
            {
                override suspend fun generateText(promptInjector: String): String = ""

                override fun truncateModuleContext(): Pipe = this
            }
            pipes[label] = pipe
            return Pipeline().apply { add(pipe) }
        }

        val station = pumpStation("StreamingIsolationStation") {
            streamInternalControlAgents = false
            dispatchAgent = trackingPipeline("dispatch")
            judgeAgent = trackingPipeline("judge")
            goalAgent = trackingPipeline("goal")
            healthAgent = trackingPipeline("health")
            summaryAgent = trackingPipeline("summary")
            lorebookAgent = trackingPipeline("lorebook")
            path("noop") {
                description = "No-op test path"
                setExecutionFunction { _, _, _, _ -> MultimodalContent(text = "ok") }
            }
        }

        station.setStreamingCallbackRecursive { _ -> }

        val enabled = pipes.filterValues { it.streamingEnabled }.keys.toList()
        assertEquals(listOf("dispatch"), enabled)
    }


    @Test
    fun `streamInternalControlAgents defaults to true and broadcasts to internal agents`()
    {
        val pipes = linkedMapOf<String, Pipe>()
        fun trackingPipeline(label: String): Pipeline
        {
            val pipe = object : Pipe()
            {
                override suspend fun generateText(promptInjector: String): String = ""

                override fun truncateModuleContext(): Pipe = this
            }
            pipes[label] = pipe
            return Pipeline().apply { add(pipe) }
        }

        val station = pumpStation("StreamingBroadcastStation") {
            dispatchAgent = trackingPipeline("dispatch")
            judgeAgent = trackingPipeline("judge")
            goalAgent = trackingPipeline("goal")
            healthAgent = trackingPipeline("health")
            summaryAgent = trackingPipeline("summary")
            lorebookAgent = trackingPipeline("lorebook")
            path("noop") {
                description = "No-op test path"
                setExecutionFunction { _, _, _, _ -> MultimodalContent(text = "ok") }
            }
        }

        station.setStreamingCallbackRecursive { _ -> }

        val enabled = pipes.filterValues { it.streamingEnabled }.keys
        assertTrue(enabled.containsAll(setOf("dispatch", "judge", "goal", "health", "summary", "lorebook")))
    }
}
