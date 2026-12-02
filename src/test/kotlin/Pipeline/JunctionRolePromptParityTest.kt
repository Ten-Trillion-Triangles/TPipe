package com.TTT.Pipeline

import com.TTT.P2P.AgentRequest
import com.TTT.Pipe.Pipe
import com.TTT.Util.examplePromptFor
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JunctionRolePromptParityTest
{
    private class RecordingPipe : Pipe()
    {
        override suspend fun generateText(promptInjector: String): String = ""
        override fun truncateModuleContext(): Pipe = this

        fun configuredSystemPrompt(): String? = toPipeSettings().systemPrompt
    }

    private fun pipeline(): Pair<Pipeline, RecordingPipe>
    {
        val pipe = RecordingPipe()
        val pipeline = Pipeline().add(pipe)
        runBlocking { pipeline.init(true) }
        return pipeline to pipe
    }

    @Test
    fun participantBindingReceivesTheDefaultRoleContract()
    {
        val (moderator, _) = pipeline()
        val (participant, participantPipe) = pipeline()

        Junction()
            .setModerator(moderator)
            .addParticipant("reviewer", participant)
            .setRounds(1)

        assertTrue(
            participantPipe.configuredSystemPrompt()
                ?.contains("You are a participant in a Junction discussion") == true,
            "Binding a participant must install Junction's public default role contract when no prompt is set."
        )
    }

    @Test
    fun explicitRolePromptOverridesDefaultButNotDeveloperPrompt()
    {
        val (moderator, _) = pipeline()
        val (participant, participantPipe) = pipeline()
        val junction = Junction().setModerator(moderator)

        val setParticipantPrompt = Junction::class.java.getMethod(
            "setParticipantSystemPrompt",
            String::class.java
        )
        setParticipantPrompt.invoke(junction, "custom participant contract")
        junction.addParticipant("reviewer", participant).setRounds(1)
        assertEquals("custom participant contract", participantPipe.configuredSystemPrompt())

        val (moderator2, _) = pipeline()
        val (preconfigured, preconfiguredPipe) = pipeline()
        preconfiguredPipe.setSystemPrompt("developer-owned prompt")
        Junction()
            .setModerator(moderator2)
            .addParticipant("reviewer", preconfigured)
            .setRounds(1)
        assertEquals("developer-owned prompt", preconfiguredPipe.configuredSystemPrompt())
    }

    @Test
    fun manifoldBindingUsesTheManagerDecisionPipe()
    {
        val managerPipe = RecordingPipe()
        managerPipe.jsonOutput = examplePromptFor(AgentRequest::class)
        val managerPipeline = Pipeline().add(managerPipe)
        runBlocking { managerPipeline.init(true) }
        val manifold = Manifold().setManagerPipeline(managerPipeline)

        val (moderator, _) = pipeline()
        Junction()
            .setModerator(moderator)
            .addParticipant("manager", manifold)
            .setRounds(1)

        assertTrue(
            managerPipe.configuredSystemPrompt()
                ?.contains("You are a participant in a Junction discussion") == true,
            "A Manifold binding must inject the role contract into its manager decision pipe."
        )
    }

    @Test
    fun distributionGridBindingUsesItsFirstPipelineDecisionPipe()
    {
        val routerPipe = RecordingPipe()
        val routerPipeline = Pipeline().add(routerPipe)
        runBlocking { routerPipeline.init(true) }
        val workerPipe = RecordingPipe()
        val workerPipeline = Pipeline().add(workerPipe)
        runBlocking { workerPipeline.init(true) }
        val grid = DistributionGrid()
            .setRouter(routerPipeline)
            .setWorker(workerPipeline)

        val (moderator, _) = pipeline()
        Junction()
            .setModerator(moderator)
            .addParticipant("grid", grid)
            .setRounds(1)

        assertTrue(
            routerPipe.configuredSystemPrompt()
                ?.contains("You are a participant in a Junction discussion") == true,
            "A DistributionGrid binding must inject into its first registered pipeline."
        )
        assertEquals("", workerPipe.configuredSystemPrompt())
    }

    @Test
    fun junctionBuilderRolePromptSetterFlowsIntoBinding()
    {
        val (moderator, _) = pipeline()
        val (participant, participantPipe) = pipeline()

        junction {
            moderator("moderator", moderator)
            participantSystemPrompt("builder participant contract")
            participant("reviewer", participant)
            rounds(1)
        }

        assertEquals("builder participant contract", participantPipe.configuredSystemPrompt())
    }
}
