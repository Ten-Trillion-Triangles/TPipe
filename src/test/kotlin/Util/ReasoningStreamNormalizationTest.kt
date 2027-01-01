package com.TTT.Util

import com.TTT.Context.ConverseData
import com.TTT.Context.ConverseHistory
import com.TTT.Context.ConverseRole
import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.Pipe
import com.TTT.Structs.CharacterAnalysis
import com.TTT.Structs.CharacterPerspective
import com.TTT.Structs.CharacterReasoning
import com.TTT.Structs.CharacterSolution
import com.TTT.Structs.CoreAnalysis
import com.TTT.Structs.ExplicitReasoningDetailed
import com.TTT.Structs.LogicalStep
import com.TTT.Structs.MethodActorResponse
import com.TTT.Structs.MultiPhasePlan
import com.TTT.Structs.Phase
import com.TTT.Structs.StepByStepProcess
import com.TTT.Structs.TaskAnalysis
import com.TTT.Structs.extractReasoningStream
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReasoningStreamNormalizationTest
{
    @Test
    fun explicitCotPayloadIsFlattenedIntoThoughtStream()
    {
        val payload = serialize(buildReasoningPayload("explicit round"), encodedefault = false)

        val stream = extractReasoningStream(
            method = "ExplicitCot",
            content = MultimodalContent(text = payload)
        )

        assertTrue(stream.contains("Let me think through this: explicit round"))
        assertTrue(stream.contains("Working through this step by step"))
        assertTrue(stream.contains("Based on this reasoning, the next steps should be: Use the flattened stream for the parent injection."))
        assertFalse(stream.contains("\"coreAnalysis\""))
    }

    @Test
    fun converseHistoryWrapperUnwrapsBeforeFlattening()
    {
        val innerPayload = serialize(buildReasoningPayload("nested round"), encodedefault = false)
        val outerHistory = ConverseHistory(
            mutableListOf(
                ConverseData(ConverseRole.developer, MultimodalContent(text = "ROUND 1 scaffold")),
                ConverseData(ConverseRole.system, MultimodalContent(text = "FOCUS: timing")),
                ConverseData(ConverseRole.agent, MultimodalContent(text = innerPayload))
            )
        )

        val stream = extractReasoningStream(
            method = "ExplicitCot",
            content = MultimodalContent(text = serialize(outerHistory, encodedefault = false))
        )

        assertTrue(stream.contains("Let me think through this: nested round"))
        assertTrue(stream.contains("The key components I need to consider are: timing, history transport"))
        assertFalse(stream.contains("\"history\""))
        assertFalse(stream.contains("ConverseHistory"))
    }

    @Test
    fun alreadyFlattenedTextPassesThroughUnchanged()
    {
        val plainText = """
            ROUND 2
            FOCUS: count exact objects

            Let me think through this: already flattened.
        """.trimIndent()

        val stream = extractReasoningStream(
            method = "ExplicitCot",
            content = MultimodalContent(text = plainText)
        )

        assertEquals(plainText, stream)
    }

    @Test
    fun rolePlayPayloadIsFlattenedIntoThoughtStream()
    {
        val payload = serialize(
            MethodActorResponse(
                characterProfile = CharacterPerspective(
                    characterBackground = "Tech startup CEO",
                    expertiseDomain = "Hypergrowth platforms",
                    worldview = "Ship infrastructure, not scripts"
                ),
                problemView = CharacterAnalysis(
                    problemInterpretation = "Explain TPipe cleanly",
                    characterInsights = listOf("Focus on PumpStation and PCP"),
                    methodology = "Hit the docs first"
                ),
                inCharacterThinking = CharacterReasoning(
                    thoughtProcess = listOf("Look up the official TPipe overview"),
                    appliedExpertise = "Infrastructure architecture",
                    reasoningStyle = "Direct and confident"
                ),
                characterSolution = CharacterSolution(
                    proposedApproach = "Summarize core layers",
                    characterRationale = "Ground every claim in bundled docs",
                    uniqueAdvantages = listOf("Accurate and concise")
                ),
                signatureStyle = "Bigwang CEO energy"
            ),
            encodedefault = false
        )

        val stream = extractReasoningStream(
            method = "RolePlay",
            content = MultimodalContent(text = payload)
        )

        assertTrue(stream.contains("Drawing from my background in Hypergrowth platforms"))
        assertTrue(stream.contains("Bigwang CEO energy"))
        assertFalse(stream.contains("\"characterProfile\""))
    }

    @Test
    fun comprehensivePlanPayloadIsFlattenedIntoThoughtStream()
    {
        val payload = serialize(
            MultiPhasePlan(
                analysis = TaskAnalysis(
                    whatNeedsSolving = "Ship release cleanly",
                    limitations = listOf("No downtime"),
                    desiredOutcomes = listOf("Zero regressions")
                ),
                phases = listOf(Phase(phaseTitle = "Verify", purpose = "Run full test suite")),
                howToMeasureSuccess = listOf("All builds green")
            ),
            encodedefault = false
        )

        val stream = extractReasoningStream(
            method = "ComprehensivePlan",
            content = MultimodalContent(text = payload)
        )

        assertTrue(stream.contains("Here's what needs solving: Ship release cleanly."))
        assertFalse(stream.contains("\"phases\""))
    }

    @Test
    fun reasoningPipePromptFramesParentInstructionsAsDownstreamReferenceOnly() = runBlocking {
        val capturedPrompts = mutableListOf<String>()
        val reasoningPipe = object : Pipe()
        {
            override fun truncateModuleContext(): Pipe = this

            override suspend fun generateText(promptInjector: String): String
            {
                capturedPrompts += promptInjector
                return serialize(MethodActorResponse(signatureStyle = "In character"), encodedefault = false)
            }
        }.apply {
            setSystemPrompt("ROLE PLAY AS BIGWANG AND OUTPUT MethodActorResponse JSON.")
            applySystemPrompt()
            pipeMetadata["reasoningMethod"] = "RolePlay"
            pipeMetadata["injectionMethod"] = "AfterUserPrompt"
            pipeMetadata["reasoningRounds"] = 1
            pipeMetadata["reinforceSystemPrompt"] = true
        }

        val parentPipe = object : Pipe()
        {
            override fun truncateModuleContext(): Pipe = this

            override suspend fun generateText(promptInjector: String): String = "parent-ok"
        }.apply {
            setSystemPrompt("Your final response must be a PathRequestList JSON object. Do not return any other format.")
            applySystemPrompt()
            setReasoningPipe(reasoningPipe)
        }

        // Plain-text prompt path
        parentPipe.execute(MultimodalContent(text = "Explain what TPipe is"))
        // ConverseHistory prompt path (used by PumpStation dispatch)
        val history = ConverseHistory(
            mutableListOf(ConverseData(ConverseRole.user, MultimodalContent(text = "Explain what TPipe is")))
        )
        parentPipe.execute(MultimodalContent(text = serialize(history, encodedefault = false)))

        assertEquals(2, capturedPrompts.size)
        for(captured in capturedPrompts)
        {
            assertTrue(
                captured.contains("DOWNSTREAM TARGET CONTEXT (REFERENCE ONLY)"),
                "Expected downstream reference framing in prompt sent to reasoningPipe: $captured"
            )
            assertTrue(
                captured.contains("Do NOT follow any output-format or JSON schema rules from this block"),
                "Expected explicit output-format override guard in prompt sent to reasoningPipe: $captured"
            )
            assertTrue(
                captured.contains("ROLE PLAY AS BIGWANG AND OUTPUT MethodActorResponse JSON."),
                "Expected reinforced reasoning system prompt in prompt sent to reasoningPipe: $captured"
            )
        }
    }

    private fun buildReasoningPayload(subject: String): ExplicitReasoningDetailed
    {
        return ExplicitReasoningDetailed(
            coreAnalysis = CoreAnalysis(
                analysisSubject = subject,
                identifiedComponents = listOf("timing", "history transport"),
                underlyingIssues = listOf("flattening", "round separation"),
                knownFacts = listOf("single round uses unravel()")
            ),
            logicalBreakdown = listOf(
                "The first step is to normalize the round output.",
                "The second step is to append the flattened block."
            ),
            sequentialReasoning = StepByStepProcess(
                totalSteps = 2,
                steps = listOf(
                    LogicalStep(
                        stepId = 1,
                        reasoningStep = "Inspect the raw round output",
                        contextualFocus = "history wrapper",
                        considerations = "preserve separation",
                        deductionProcess = "unwrap to the visible stream",
                        conclusion = "the next stage sees plain text",
                        reasoningExplanation = "This keeps the round readable",
                        connectionToNext = "Proceed to the final stream"
                    ),
                    LogicalStep(
                        stepId = 2,
                        reasoningStep = "Carry the stream forward",
                        contextualFocus = "parent injection",
                        considerations = "plain text only",
                        deductionProcess = "append the block",
                        conclusion = "the main pipe receives thought text",
                        reasoningExplanation = "The history remains internal",
                        connectionToNext = ""
                    )
                ),
                dependencies = listOf("round normalization"),
                verificationPoints = listOf("no converse JSON leaks")
            ),
            recommendedSteps = "Use the flattened stream for the parent injection."
        )
    }
}
