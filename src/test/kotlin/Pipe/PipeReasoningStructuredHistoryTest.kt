package com.TTT.Pipe

import com.TTT.Context.ConverseData
import com.TTT.Context.ConverseHistory
import com.TTT.Context.ConverseHistoryMessageBuilder
import com.TTT.Context.ConverseRole
import com.TTT.Context.ContextWindow
import com.TTT.Structs.ReasoningRoundDirective
import com.TTT.Structs.ReasoningRoundMode
import kotlinx.coroutines.runBlocking
import kotlin.test.*


/**
 * Verifies how [Pipe.executeReasoningPipe] and [Pipe.injectTPipeReasoning] handle structured
 * [ContextWindow.converseHistory] payloads (such as PumpStation's `ContextOnly` transport).
 *
 * Covers two contracts:
 * 1. The reasoning pipe must never receive the parent pipe's structured `context.converseHistory`
 *    entries as live multi-turn `assistant` wire messages; instead, prior turns are folded into a
 *    read-only reference transcript and historical binary attachments are preserved.
 * 2. `BeforeUserPromptWithConverse` and `AfterUserPromptWithConverse` must inject reasoning into
 *    structured `context.converseHistory` without mutating the caller's history, and fall back to
 *    plain-text placement when no history is present.
 */
class PipeReasoningStructuredHistoryTest
{
    private class CapturingPipe(
        private val responseProvider: (MultimodalContent) -> String
    ) : Pipe()
    {
        val capturedContents = mutableListOf<MultimodalContent>()

        override suspend fun generateContent(content: MultimodalContent): MultimodalContent
        {
            val snapshot = content.copy(
                binaryContent = content.binaryContent.toMutableList(),
                context = content.context.copy().apply {
                    loreBookKeys = content.context.loreBookKeys.toMutableMap()
                    contextElements = content.context.contextElements.toMutableList()
                    converseHistory = ConverseHistory(content.context.converseHistory.history.toMutableList())
                }
            )
            capturedContents.add(snapshot)
            return MultimodalContent(text = responseProvider(content))
        }

        override suspend fun generateText(promptInjector: String): String
        {
            return ""
        }

        override fun truncateModuleContext(): Pipe
        {
            return this
        }
    }

    private val validRolePlayJson = """
        {
            "characterProfile": {
                "characterBackground": "Bigwang McDouchebag, hypergrowth CEO.",
                "expertiseDomain": "Category creation",
                "worldview": "Ship fast",
                "typicalTerminology": ["10x", "substrate"]
            },
            "problemView": {
                "problemInterpretation": "Build an iconic pitch deck for TPipe.",
                "characterInsights": ["Lead with substrate positioning"],
                "methodology": "Bold narrative"
            },
            "inCharacterThinking": {
                "thoughtProcess": ["Start with the pain of ad-hoc chains"],
                "appliedExpertise": "Series B storytelling",
                "reasoningStyle": "Direct and punchy"
            },
            "characterSolution": {
                "proposedApproach": "Create an 8-slide HTML deck in /tmp.",
                "characterRationale": "Visual proof wins rooms.",
                "uniqueAdvantages": ["Fast", "Memorable"]
            },
            "signatureStyle": "We build the floor agents stand on."
        }
    """.trimIndent()

    private fun buildPumpStationTurn2History(): ConverseHistory
    {
        return ConverseHistory(
            mutableListOf(
                ConverseData(
                    role = ConverseRole.user,
                    content = MultimodalContent(text = "What is TPipe?")
                ),
                ConverseData(
                    role = ConverseRole.assistant,
                    content = MultimodalContent(
                        text = """{"paths":[{"pathName":"tpipe_reference","inputData":{"op":"invoke","pathName":"tpipe.listDocs","args":{}}}],"batchRationale":"List TPipe docs."}"""
                    )
                ),
                ConverseData(
                    role = ConverseRole.harness,
                    content = MultimodalContent(text = "[Path Result: tpipe_reference]\nTPipe docs: why-tpipe.md")
                ),
                ConverseData(
                    role = ConverseRole.assistant,
                    content = MultimodalContent(
                        text = """{"paths":[{"pathName":"respond","inputData":{"message":"TPipe is an operating environment for AI agents."}}]}"""
                    )
                ),
                ConverseData(
                    role = ConverseRole.harness,
                    content = MultimodalContent(text = "[Path Result: respond]\nTPipe is an operating environment for AI agents.")
                ),
                ConverseData(
                    role = ConverseRole.user,
                    content = MultimodalContent(text = "Next task: Create a pitch deck for TPipe bigwang style.")
                )
            )
        )
    }

    private suspend fun buildParentWithRolePlayReasoning(
        injectionMethod: String,
        rounds: Int = 1,
        roundDirectives: Map<Int, ReasoningRoundDirective> = emptyMap(),
        reasoningResponseProvider: (MultimodalContent) -> String = { validRolePlayJson }
    ): Pair<CapturingPipe, CapturingPipe>
    {
        val parent = CapturingPipe { """{"paths":[{"pathName":"shell_exec","inputData":{"command":"ls"}}]}""" }
            .setPipeName("dispatch-parent") as CapturingPipe
        parent.setSystemPrompt("You are the dispatcher in an agentic harness. Return PathRequestList JSON.")

        val reasoning = CapturingPipe(reasoningResponseProvider)
            .setPipeName("roleplay-reasoning") as CapturingPipe
        reasoning.setSystemPrompt("ROLE PLAY AS BIGWANG. Return MethodActorResponse JSON.")
        reasoning.pipeMetadata["reasoningMethod"] = "RolePlay"
        reasoning.pipeMetadata["injectionMethod"] = injectionMethod
        reasoning.pipeMetadata["reasoningRounds"] = rounds
        reasoning.pipeMetadata["reinforceSystemPrompt"] = true
        if(roundDirectives.isNotEmpty())
        {
            reasoning.pipeMetadata["roundDirectives"] = roundDirectives
        }

        parent.setReasoningPipe(reasoning)
        parent.init()
        return parent to reasoning
    }


    private fun contextWithHistory(history: ConverseHistory): ContextWindow
    {
        return ContextWindow().apply {
            converseHistory = history
        }
    }


    @Test
    fun `executeReasoningPipe strips structured converseHistory and folds it as reference transcript`() = runBlocking {
        val (parent, reasoning) = buildParentWithRolePlayReasoning(injectionMethod = "AfterUserPrompt")
        val history = buildPumpStationTurn2History()
        val input = MultimodalContent(
            text = "Select the next path to invoke.",
            context = contextWithHistory(history)
        )

        parent.execute(input)

        assertEquals(1, reasoning.capturedContents.size)
        val reasoningInput = reasoning.capturedContents.single()

        assertFalse(
            ConverseHistoryMessageBuilder.hasStructuredHistory(reasoningInput),
            "Reasoning pipe must not receive parent structured converseHistory as live multi-turn assistant messages"
        )
        assertTrue(reasoningInput.context.converseHistory.history.isEmpty())
        assertTrue(reasoningInput.text.contains("##DOWNSTREAM TARGET CONTEXT (REFERENCE ONLY)##"))
        assertTrue(reasoningInput.text.contains("##CONVERSATION HISTORY (REFERENCE ONLY)##"))
        assertTrue(reasoningInput.text.contains("[User]"))
        assertTrue(reasoningInput.text.contains("[Prior Downstream Output]"))
        assertTrue(reasoningInput.text.contains("[Harness / Tool Result]"))
        assertTrue(reasoningInput.text.contains("Next task: Create a pitch deck for TPipe bigwang style."))
        assertTrue(reasoningInput.text.contains("##USER PROMPT##"))
        assertTrue(reasoningInput.text.contains("##SYSTEM PROMPT##"))

        val historyIdx = reasoningInput.text.indexOf("##CONVERSATION HISTORY (REFERENCE ONLY)##")
        val systemReinforceIdx = reasoningInput.text.indexOf("##SYSTEM PROMPT##")
        assertTrue(historyIdx < systemReinforceIdx, "Reference history must precede trailing system prompt reinforcement")

        assertEquals(1, parent.capturedContents.size)
        val parentInput = parent.capturedContents.single()
        assertEquals(
            6,
            parentInput.context.converseHistory.history.size,
            "Parent pipe must retain its full structured converseHistory"
        )
        assertTrue(parentInput.text.contains("CONTINUE FROM PREVIOUS THINKING:"))
        assertTrue(parentInput.text.contains("Bigwang McDouchebag"))
    }


    @Test
    fun `executeReasoningPipe preserves historical binary attachments when clearing structured history`() = runBlocking {
        val (parent, reasoning) = buildParentWithRolePlayReasoning(injectionMethod = "AfterUserPrompt")
        val screenshot = BinaryContent.Base64String(
            data = "iVBORw0KGgo=",
            mimeType = "image/png"
        )
        val history = ConverseHistory(
            mutableListOf(
                ConverseData(
                    role = ConverseRole.user,
                    content = MultimodalContent(text = "Inspect the rendered pitch deck.")
                ),
                ConverseData(
                    role = ConverseRole.harness,
                    content = MultimodalContent(
                        text = "[Path Result: web_browser]\nCaptured screenshot.",
                        binaryContent = mutableListOf(screenshot)
                    )
                )
            )
        )
        val input = MultimodalContent(
            text = "Select the next path to invoke.",
            context = contextWithHistory(history)
        )

        parent.execute(input)

        val reasoningInput = reasoning.capturedContents.single()
        assertTrue(reasoningInput.context.converseHistory.history.isEmpty())
        assertEquals(1, reasoningInput.binaryContent.size)
        assertEquals(screenshot, reasoningInput.binaryContent.single())
    }


    @Test
    fun `executeReasoningPipe clears structured history in legacy multi-round converse mode`() = runBlocking {
        val (parent, reasoning) = buildParentWithRolePlayReasoning(
            injectionMethod = "AfterUserPrompt",
            rounds = 2
        )
        val input = MultimodalContent(
            text = "Select the next path to invoke.",
            context = contextWithHistory(buildPumpStationTurn2History())
        )

        parent.execute(input)

        assertEquals(2, reasoning.capturedContents.size)
        for(roundInput in reasoning.capturedContents)
        {
            assertTrue(
                roundInput.context.converseHistory.history.isEmpty(),
                "Multi-round reasoning pipe must not carry parent structured converseHistory"
            )
        }

        val firstRoundText = reasoning.capturedContents.first().text
        assertTrue(firstRoundText.contains("##CONVERSATION HISTORY (REFERENCE ONLY)##"))
        assertTrue(firstRoundText.contains("Next task: Create a pitch deck for TPipe bigwang style."))
    }


    @Test
    fun `executeReasoningPipe extracts latest user prompt from structured history in directive-round mode`() = runBlocking {
        val directives = mapOf(
            1 to ReasoningRoundDirective(focusPoint = "Narrative hook", mode = ReasoningRoundMode.Blind),
            2 to ReasoningRoundDirective(focusPoint = "Final synthesis", mode = ReasoningRoundMode.Merge)
        )
        val (parent, reasoning) = buildParentWithRolePlayReasoning(
            injectionMethod = "AfterUserPrompt",
            rounds = 2,
            roundDirectives = directives
        )
        val input = MultimodalContent(
            text = "Select the next path to invoke.",
            context = contextWithHistory(buildPumpStationTurn2History())
        )

        parent.execute(input)

        assertEquals(2, reasoning.capturedContents.size)
        for(roundInput in reasoning.capturedContents)
        {
            assertTrue(roundInput.context.converseHistory.history.isEmpty())
        }

        assertTrue(
            reasoning.capturedContents.first().text.contains("Next task: Create a pitch deck for TPipe bigwang style."),
            "Directive round must extract the latest user prompt from structured history rather than the dispatch nudge"
        )
    }


    @Test
    fun `AfterUserPromptWithConverse appends reasoning entry to structured context converseHistory without mutating caller`() = runBlocking {
        val (parent, _) = buildParentWithRolePlayReasoning(injectionMethod = "AfterUserPromptWithConverse")
        val callerHistory = buildPumpStationTurn2History()
        val originalSize = callerHistory.history.size
        val input = MultimodalContent(
            text = "Select the next path to invoke.",
            context = contextWithHistory(callerHistory)
        )

        parent.execute(input)

        assertEquals(
            originalSize,
            callerHistory.history.size,
            "Caller's ConverseHistory instance must not be mutated in place"
        )

        val parentInput = parent.capturedContents.single()
        assertEquals(originalSize + 1, parentInput.context.converseHistory.history.size)
        val injected = parentInput.context.converseHistory.history.last()
        assertEquals(ConverseRole.system, injected.role)
        assertTrue(injected.content.text.contains("CONTINUE FROM PREVIOUS THINKING:"))
        assertTrue(injected.content.text.contains("Bigwang McDouchebag"))
    }


    @Test
    fun `BeforeUserPromptWithConverse prepends reasoning entry to structured context converseHistory without mutating caller`() = runBlocking {
        val (parent, _) = buildParentWithRolePlayReasoning(injectionMethod = "BeforeUserPromptWithConverse")
        val callerHistory = buildPumpStationTurn2History()
        val originalSize = callerHistory.history.size
        val input = MultimodalContent(
            text = "Select the next path to invoke.",
            context = contextWithHistory(callerHistory)
        )

        parent.execute(input)

        assertEquals(
            originalSize,
            callerHistory.history.size,
            "Caller's ConverseHistory instance must not be mutated in place"
        )

        val parentInput = parent.capturedContents.single()
        assertEquals(originalSize + 1, parentInput.context.converseHistory.history.size)
        val injected = parentInput.context.converseHistory.history.first()
        assertEquals(ConverseRole.system, injected.role)
        assertTrue(injected.content.text.contains("CONTINUE FROM PREVIOUS THINKING:"))
        assertTrue(injected.content.text.contains("Bigwang McDouchebag"))
        assertEquals("What is TPipe?", parentInput.context.converseHistory.history[1].content.text)
    }


    @Test
    fun `WithConverse injectors fall back to plain text when no converse history is present`() = runBlocking {
        val (afterParent, _) = buildParentWithRolePlayReasoning(injectionMethod = "AfterUserPromptWithConverse")
        afterParent.execute(MultimodalContent(text = "Explain TPipe."))

        val afterCaptured = afterParent.capturedContents.single()
        assertTrue(afterCaptured.text.startsWith("Explain TPipe."))
        assertTrue(afterCaptured.text.contains("CONTINUE FROM PREVIOUS THINKING:"))
        assertTrue(afterCaptured.text.contains("Bigwang McDouchebag"))

        val (beforeParent, _) = buildParentWithRolePlayReasoning(injectionMethod = "BeforeUserPromptWithConverse")
        beforeParent.execute(MultimodalContent(text = "Explain TPipe."))

        val beforeCaptured = beforeParent.capturedContents.single()
        assertTrue(beforeCaptured.text.contains("CONTINUE FROM PREVIOUS THINKING:"))
        assertTrue(beforeCaptured.text.contains("Bigwang McDouchebag"))
        assertTrue(beforeCaptured.text.endsWith("Explain TPipe."))
    }
}
