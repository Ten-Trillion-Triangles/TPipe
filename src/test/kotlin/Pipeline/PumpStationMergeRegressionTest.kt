package com.TTT.Pipeline

import com.TTT.Context.ConverseHistory
import com.TTT.Pipe.DummyPipe
import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.Pipe
import com.TTT.PipeContextProtocol.FunctionRegistry
import com.TTT.PipeContextProtocol.FunctionSignature
import com.TTT.PipeContextProtocol.ParamType
import com.TTT.PipeContextProtocol.PcpContext
import com.TTT.PipeContextProtocol.PcPRequest
import com.TTT.PipeContextProtocol.ReturnTypeInfo
import com.TTT.PipeContextProtocol.TPipeContextOptions
import com.TTT.Util.serialize
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Regression tests for pre-merge fixes on [PumpStation] and [PathObject]:
 * custom system prompt preservation, direct [PathObject.abortRecursive] forwarding,
 * [PathObject.execute] `open` override dispatch, and `pcpRequestFrom` precedence.
 */
class PumpStationMergeRegressionTest
{
    @Test
    fun `refreshPipelinesPrompts preserves custom judge dispatch and goal prompts`()
    {
        val judgePipe = DummyPipe().apply { setSystemPrompt("default-judge") }
        val dispatchPipe = DummyPipe().apply { setSystemPrompt("default-dispatch") }
        val goalPipe = DummyPipe().apply { setSystemPrompt("default-goal") }

        val station = PumpStation().apply {
            setJudgeAgent(Pipeline().apply { add(judgePipe) })
            setDispatchAgent(Pipeline().apply { add(dispatchPipe) })
            setGoalAgent(Pipeline().apply { add(goalPipe) })
            setJudgeSystemPrompt("CUSTOM_JUDGE_PROMPT")
            setDispatchSystemPrompt("CUSTOM_DISPATCH_PROMPT")
            setGoalSystemPrompt("CUSTOM_GOAL_PROMPT")
        }

        station.refreshPipelinesPrompts()

        assertTrue(judgePipe.getSystemPromptForTest().contains("CUSTOM_JUDGE_PROMPT"))
        assertTrue(dispatchPipe.getSystemPromptForTest().contains("CUSTOM_DISPATCH_PROMPT"))
        assertTrue(goalPipe.getSystemPromptForTest().contains("CUSTOM_GOAL_PROMPT"))
    }

    @Test
    fun `pathObject abortRecursive forwards directly to internalAgent`() = runBlocking {
        var aborted = false
        val innerPipe = object : Pipe()
        {
            override fun truncateModuleContext(): Pipe = this

            override suspend fun generateText(promptInjector: String): String = promptInjector

            override suspend fun abortRecursive()
            {
                aborted = true
                super.abortRecursive()
            }
        }

        val path = PathObject().apply {
            pathName = "abort-target"
            setInternalAgent(innerPipe)
        }

        path.abortRecursive()
        assertTrue(aborted, "PathObject.abortRecursive() must forward to internalAgent.abortRecursive()")
    }

    @Test
    fun `pumpStation invokes 5-arg open execute override on PathObject subclass`() = runBlocking {
        var overrideInvoked = false
        val customPath = object : PathObject()
        {
            override suspend fun execute(
                content: MultimodalContent,
                station: PumpStation,
                turnHistory: ConverseHistory?,
                turnSummary: String,
                registerAsInteractiveControlPath: Boolean,
            ): MultimodalContent
            {
                overrideInvoked = true
                return MultimodalContent(text = "subclass-override:${content.text}")
            }
        }.apply {
            pathName = "custom-override-path"
        }

        val station = PumpStation().apply {
            addPath(customPath)
        }

        val result = station.invokePathInternal(customPath, MultimodalContent(text = "ping"))
        assertTrue(overrideInvoked, "PumpStation must invoke the open 5-arg PathObject.execute override")
        assertEquals("subclass-override:ping", result.text)
    }

    @Test
    fun `pcpRequestFrom prioritizes content text JSON over stale tools and falls back only on blank text`() = runBlocking {
        val observed = mutableListOf<String>()
        FunctionRegistry.registerLambda(
            "textFn",
            {
                observed.add("pcp:textFn")
                "from-text-pcp"
            },
            FunctionSignature(
                name = "textFn",
                description = "test text fn",
                parameters = emptyList(),
                returnType = ReturnTypeInfo(type = ParamType.String, kotlinType = "kotlin.String"),
            ),
        )
        FunctionRegistry.registerLambda(
            "toolsFn",
            {
                observed.add("pcp:toolsFn")
                "from-tools-pcp"
            },
            FunctionSignature(
                name = "toolsFn",
                description = "test tools fn",
                parameters = emptyList(),
                returnType = ReturnTypeInfo(type = ParamType.String, kotlinType = "kotlin.String"),
            ),
        )

        val pcpSchema = PcpContext().apply {
            addTPipeOption(TPipeContextOptions().apply { functionName = "textFn" })
            addTPipeOption(TPipeContextOptions().apply { functionName = "toolsFn" })
        }

        val path = PathObject().apply {
            pathName = "pcp-precedence"
            this.pcpSchema = pcpSchema
            setExecutionFunction { content, _, _, _ ->
                observed.add("exec:${content.text}")
                MultimodalContent(text = "from-exec:${content.text}")
            }
        }

        val station = PumpStation().apply {
            addPath(path)
        }

        try
        {
            // 1. Explicit PCP JSON in content.text beats stale content.tools
            val textPcpJson = serialize(
                PcPRequest().apply {
                    tPipeContextOptions = TPipeContextOptions().apply { functionName = "textFn" }
                },
                encodedefault = true,
            )
            val staleTools = PcPRequest().apply {
                tPipeContextOptions = TPipeContextOptions().apply { functionName = "toolsFn" }
            }

            val res1 = path.execute(
                MultimodalContent(text = textPcpJson, tools = staleTools),
                station,
                null,
                "",
            )
            assertEquals("from-text-pcp", res1.text)
            assertEquals(listOf("pcp:textFn"), observed)

            // 2. Non-blank plain text with stale content.tools falls through to executionFunction
            observed.clear()
            val res2 = path.execute(
                MultimodalContent(text = "normal user prompt", tools = staleTools),
                station,
                null,
                "",
            )
            assertEquals("from-exec:normal user prompt", res2.text)
            assertEquals(listOf("exec:normal user prompt"), observed)

            // 3. Blank text with structured content.tools dispatches PCP
            observed.clear()
            val res3 = path.execute(
                MultimodalContent(text = "", tools = staleTools),
                station,
                null,
                "",
            )
            assertEquals("from-tools-pcp", res3.text)
            assertEquals(listOf("pcp:toolsFn"), observed)
        }

        finally
        {
            FunctionRegistry.clear()
        }
    }
}
