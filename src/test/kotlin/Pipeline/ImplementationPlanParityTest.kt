package com.TTT.Pipeline

import com.TTT.Context.ContextAccess
import com.TTT.Context.ContextAccessRights
import com.TTT.Context.ExecutionPrincipal
import com.TTT.P2P.AgentDescriptor
import com.TTT.P2P.AgentRequest
import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.Pipe
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicReference

/** Contract tests for implementation-plan parity with committed main. */
class ImplementationPlanParityTest
{
    @Test
    fun pipeOverlayIsNormalizedIdempotentAndClearable()
    {
        val pipe = PlanTestPipe("overlay").setSystemPrompt("Base prompt")

        pipe.setImplementationPlanOverlay("  finish the task  ").applySystemPrompt()
        val first = pipe.getSystemPromptForTest()
        pipe.applySystemPrompt()

        assertEquals("Base prompt\n\nImplementation plan:\nfinish the task", first)
        assertEquals(first, pipe.getSystemPromptForTest())
        pipe.setImplementationPlanOverlay(" \n\t ").applySystemPrompt()
        assertEquals("Base prompt", pipe.getSystemPromptForTest())
    }

    @Test
    fun manifoldPlanIsNormalizedAndAppliedOnlyToControlPipes()
    {
        val primary = PlanTestPipe("primary").setSystemPrompt("primary")
        val dispatch = PlanTestPipe("dispatch")
            .setSystemPrompt("dispatch")
            .setJsonOutput(AgentRequest())
        val unrelated = PlanTestPipe("unrelated").setSystemPrompt("unrelated")
        val manifold = Manifold().setManagerPipeline(Pipeline().add(primary).add(dispatch).add(unrelated))

        assertSame(manifold, manifold.setImplementationPlan("  delegate safely  "))
        assertEquals("delegate safely", manifold.getImplementationPlan())
        assertTrue(primary.getSystemPromptForTest().contains("Implementation plan:\ndelegate safely"))
        assertTrue(dispatch.getSystemPromptForTest().contains("Implementation plan:\ndelegate safely"))
        assertFalse(unrelated.getSystemPromptForTest().contains("Implementation plan:"))

        manifold.setImplementationPlan(" \n\t ")
        assertEquals(null, manifold.getImplementationPlan())
        assertEquals("primary", primary.getSystemPromptForTest())
        assertFalse(dispatch.getSystemPromptForTest().contains("Implementation plan:"))
    }

    @Test
    fun pumpStationPlanIsNormalizedAndAppliedToConfiguredControlPipelines()
    {
        val judge = planPipeline("judge")
        val dispatch = planPipeline("dispatch")
        val goal = planPipeline("goal")
        val unrelated = planPipeline("unrelated")
        val station = PumpStation()
            .setJudgeAgent(judge)
            .setDispatchAgent(dispatch)
            .setGoalAgent(goal)

        assertSame(station, station.setImplementationPlan("  verify output  "))
        assertEquals("verify output", station.getImplementationPlan())
        (judge.getPipes() + dispatch.getPipes() + goal.getPipes()).forEach { pipe ->
            assertTrue(pipe.getSystemPromptForTest().contains("Implementation plan:\nverify output"))
        }

        assertFalse(unrelated.getPipes().first().getSystemPromptForTest().contains("Implementation plan:"))

        station.setJudgeSystemPrompt("Custom judge contract")
        assertTrue(judge.getPipes().first().getSystemPromptForTest().contains(
            "Custom judge contract\n\nImplementation plan:\nverify output"
        ))

        station.setImplementationPlan("   ")
        assertEquals(null, station.getImplementationPlan())
        (judge.getPipes() + dispatch.getPipes() + goal.getPipes()).forEach { pipe ->
            assertFalse(pipe.getSystemPromptForTest().contains("Implementation plan:"))
        }
    }

    @Test
    fun bothBuildersCarryNormalizedPlanAcrossStagePromotion()
    {
        val managerPipe = PlanTestPipe("dsl-dispatch")
            .setJsonOutput(AgentRequest())
            .setTokenBudget(com.TTT.Pipe.TokenBudgetSettings(
                contextWindowSize = 4096,
                userPromptSize = 1024,
                maxTokens = 256
            ))
        val workerPipe = PlanTestPipe("worker")
            .setContextWindowSize(2048)
            .autoTruncateContext()
        val manifold = manifold {
            manager {
                pipeline { add(managerPipe) }
                agentDispatchPipe("dsl-dispatch")
            }

            worker("worker") { pipeline { add(workerPipe) } }
            implementationPlan("  follow the manager contract  ")
        }

        assertEquals("follow the manager contract", manifold.getImplementationPlan())
        assertTrue(managerPipe.getSystemPromptForTest().contains("Implementation plan:\nfollow the manager contract"))

        val station = pumpStation("implementation-plan-dsl") {
            judgeAgent = planResponsePipeline("{\"isComplete\":false,\"shouldTerminate\":false}")
            dispatchAgent = planResponsePipeline("{\"pathName\":\"work\",\"pathSchema\":\"{}\"}")
            path("work") {
                description = "work"
                schema = "{}"
                setExecutionFunction { content, _, _, _ ->
                    com.TTT.Pipe.MultimodalContent(text = "done", context = content.context)
                }
            }

            implementationPlan("  use the declared workflow  ")
        }

        assertEquals("use the declared workflow", station.getImplementationPlan())
        assertTrue(station.getDispatchAgent()!!.getPipes().first().getSystemPromptForTest()
            .contains("Implementation plan:\nuse the declared workflow"))
    }

    @Test
    fun lifecycleGuardRejectsPlanMutationOnlyDuringExecution()
    {
        val guard = ImplementationPlanLifecycleGuard()

        guard.beginExecution()
        assertFailsWith<IllegalStateException> {
            guard.mutateBetweenExecutions { "not allowed" }
        }

        guard.endExecution()
        assertEquals("allowed", guard.mutateBetweenExecutions { "allowed" })
    }

    @Test
    fun manifoldExecutionReinstallsThreadLocalContextScopeAcrossDispatcherChanges()
    {
        val scopeSeenInInit = AtomicReference<String?>()
        val managerPipe = PlanTestPipe("manager")
            .setP2PAgentList(mutableListOf(AgentDescriptor(agentName = "unused")))
            .setJsonOutput(AgentRequest())
        val manifold = Manifold()
            .setManagerPipeline(Pipeline().add(managerPipe))
            .setManifoldInitFunction { _, _ ->
                withContext(Dispatchers.Default)
                {
                    scopeSeenInInit.set(ContextAccess.currentScope()?.principal?.id)
                }

                false
            }

        val scope = ContextAccess.issueRootScope(
            ExecutionPrincipal("manifold-context-scope"),
            ContextAccessRights()
        )

        ContextAccess.withScope(scope)
        {
            runBlocking { manifold.execute(MultimodalContent(text = "scoped task")) }
        }

        assertEquals(
            "manifold-context-scope",
            scopeSeenInInit.get(),
            "Manifold.execute must reinstall a caller's thread-local scope across dispatcher changes"
        )
    }

    private fun planPipeline(name: String): Pipeline = Pipeline().add(PlanTestPipe(name).setSystemPrompt(name))

    private fun planResponsePipeline(response: String): Pipeline = Pipeline().add(object : Pipe()
    {
        init { pipeName = "scripted" }
        override suspend fun generateText(promptInjector: String): String = response
        override fun truncateModuleContext(): Pipe = this
    })

    private class PlanTestPipe(name: String) : Pipe()
    {
        init { pipeName = name }

        override suspend fun generateText(promptInjector: String): String = ""

        override fun truncateModuleContext(): Pipe = this
    }
}
