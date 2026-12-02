package com.TTT.Native

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Verifies Junction's ABI JSON views preserve valid JSON for arbitrary model strings. */
class JunctionWorkflowJsonEscapingTest
{
    private fun readNativeString(reader: (ByteArray?, IntArray) -> Int): String
    {
        val size = intArrayOf(0)
        assertEquals(0, reader(null, size))
        val buffer = ByteArray(size[0])
        assertEquals(0, reader(buffer, size))
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    private fun withJunction(block: (TpipeHandle) -> Unit)
    {
        val initializedHere = !TpipeNative.isInitialized() && TpipeNative.init(null)
        assertTrue(initializedHere || TpipeNative.isInitialized())
        var junction: TpipeHandle? = null
        var releaseStatus: Int? = null
        var shutdownSucceeded: Boolean? = null
        try {
            val handle = NativeBridge.createJunction()
            junction = handle
            assertTrue(handle.raw != 0L)
            block(handle)
        }

        finally {
            try {
                junction?.takeIf { it.raw != 0L }?.let { releaseStatus = NativeBridge.releaseJunction(it) }
            }

            finally {
                if(initializedHere) shutdownSucceeded = TpipeNative.shutdown()
            }
        }

        if(releaseStatus != null) assertEquals(0, releaseStatus)
        if(initializedHere) assertEquals(true, shutdownSucceeded)
    }

    @Test
    fun `workflow JSON getters escape control characters at every string depth`()
    {
        withJunction { handle ->
            val phaseResults = """[{"phase":"PLAN","cycleNumber":3,"participantName":"planner","text":"phase line\ncontinued","instructions":"tab\tvalue","passed":true,"repeatRequested":false,"terminateRequested":false,"notes":"control\u0001value","rawOutput":"raw\rline"}]"""
            assertEquals(0, NativeBridge.junctionSetWorkflowStatePhaseResultsJson(handle, phaseResults.toByteArray()))
            val phaseOutput = readNativeString { buffer, size ->
                NativeBridge.junctionGetWorkflowStatePhaseResultsJson(handle, buffer, size)
            }

            val phase = Json.parseToJsonElement(phaseOutput).jsonArray.single().jsonObject
            assertEquals("phase line\ncontinued", phase.getValue("text").jsonPrimitive.content)
            assertEquals("tab\tvalue", phase.getValue("instructions").jsonPrimitive.content)
            assertEquals("control\u0001value", phase.getValue("notes").jsonPrimitive.content)
            assertEquals("raw\rline", phase.getValue("rawOutput").jsonPrimitive.content)
            assertEquals(0, NativeBridge.junctionSetWorkflowStatePhaseResultsJson(handle, phaseOutput.toByteArray()))
            val roundTrippedPhase = Json.parseToJsonElement(
                readNativeString { buffer, size -> NativeBridge.junctionGetWorkflowStatePhaseResultsJson(handle, buffer, size) },
            ).jsonArray.single().jsonObject
            assertEquals("phase line\ncontinued", roundTrippedPhase.getValue("text").jsonPrimitive.content)
            assertEquals("raw\rline", roundTrippedPhase.getValue("rawOutput").jsonPrimitive.content)

            val roundLog = """["round\nline","tab\tvalue","control\u0001value"]"""
            assertEquals(0, NativeBridge.junctionSetWorkflowStateRoundLogJson(handle, roundLog.toByteArray()))
            val roundLogOutput = readNativeString { buffer, size ->
                NativeBridge.junctionGetWorkflowStateRoundLogJson(handle, buffer, size)
            }

            val parsedLog = Json.parseToJsonElement(roundLogOutput).jsonArray
            assertEquals(listOf("round\nline", "tab\tvalue", "control\u0001value"), parsedLog.map { it.jsonPrimitive.content })
            assertEquals(0, NativeBridge.junctionSetWorkflowStateRoundLogJson(handle, roundLogOutput.toByteArray()))
            val roundTrippedLog = Json.parseToJsonElement(
                readNativeString { buffer, size -> NativeBridge.junctionGetWorkflowStateRoundLogJson(handle, buffer, size) },
            ).jsonArray
            assertEquals(listOf("round\nline", "tab\tvalue", "control\u0001value"), roundTrippedLog.map { it.jsonPrimitive.content })

            val decision = """{"topic":"topic\ncontinued","decision":"yes\tindeed","moderatorNotes":"note\u0001control","participantOpinions":{"reviewer\nkey":{"participantName":"reviewer display","participant":"stale alias","opinion":"opinion\ntext","confidence":0.625,"rawOutput":"raw opinion\noutput"}},"voteResults":[{"option":"approve\nchange","weight":0.75,"percentage":75.0,"supporters":["supporter\nname"]}]}"""
            assertEquals(0, NativeBridge.junctionSetWorkflowStateDiscussionDecisionJson(handle, decision.toByteArray()))
            val parsedDecision = Json.parseToJsonElement(
                readNativeString { buffer, size -> NativeBridge.junctionGetWorkflowStateDiscussionDecisionJson(handle, buffer, size) },
            ).jsonObject
            assertEquals("topic\ncontinued", parsedDecision.getValue("topic").jsonPrimitive.content)
            assertEquals("yes\tindeed", parsedDecision.getValue("decision").jsonPrimitive.content)
            assertEquals("note\u0001control", parsedDecision.getValue("moderatorNotes").jsonPrimitive.content)
            val opinions = parsedDecision.getValue("participantOpinions").jsonObject
            assertEquals("reviewer\nkey", opinions.keys.single())
            val opinion = opinions.values.single().jsonObject
            assertEquals("reviewer display", opinion.getValue("participantName").jsonPrimitive.content)
            // Keep the historical short key while exposing the canonical model field for round-trip decoding.
            assertEquals("reviewer display", opinion.getValue("participant").jsonPrimitive.content)
            assertEquals("opinion\ntext", opinion.getValue("opinion").jsonPrimitive.content)
            assertTrue(!opinion.getValue("confidence").jsonPrimitive.isString)
            assertEquals("0.625", opinion.getValue("confidence").jsonPrimitive.content)
            assertEquals("raw opinion\noutput", opinion.getValue("rawOutput").jsonPrimitive.content)
            val vote = parsedDecision.getValue("voteResults").jsonArray.single().jsonObject
            assertEquals("approve\nchange", vote.getValue("option").jsonPrimitive.content)
            assertTrue(!vote.getValue("weight").jsonPrimitive.isString)
            assertEquals("0.75", vote.getValue("weight").jsonPrimitive.content)
            assertTrue(!vote.getValue("percentage").jsonPrimitive.isString)
            assertEquals("75.0", vote.getValue("percentage").jsonPrimitive.content)
            assertEquals("supporter\nname", vote.getValue("supporters").jsonArray.single().jsonPrimitive.content)

            val legacyAliasOnly = """{"participantOpinions":{"legacy":{"participant":"legacy display"}}}"""
            assertEquals(0, NativeBridge.junctionSetWorkflowStateDiscussionDecisionJson(handle, legacyAliasOnly.toByteArray()))
            val legacyOutput = Json.parseToJsonElement(
                readNativeString { buffer, size -> NativeBridge.junctionGetWorkflowStateDiscussionDecisionJson(handle, buffer, size) },
            ).jsonObject
            val legacyOpinion = legacyOutput.getValue("participantOpinions").jsonObject.getValue("legacy").jsonObject
            assertEquals("legacy display", legacyOpinion.getValue("participantName").jsonPrimitive.content)
            assertEquals("legacy display", legacyOpinion.getValue("participant").jsonPrimitive.content)
        }
    }

    @Test
    fun `discussion decision JSON encodes nonfinite vote values as round-trippable strict JSON`()
    {
        withJunction { handle ->
            val decision = """{"participantOpinions":{"reviewer":{"participantName":"reviewer","confidence":NaN}},"voteResults":[{"option":"approve","weight":Infinity,"percentage":-Infinity}]}"""
            assertEquals(0, NativeBridge.junctionSetWorkflowStateDiscussionDecisionJson(handle, decision.toByteArray()))

            val output = readNativeString { buffer, size ->
                NativeBridge.junctionGetWorkflowStateDiscussionDecisionJson(handle, buffer, size)
            }

            val parsed = Json.parseToJsonElement(output).jsonObject
            val opinion = parsed.getValue("participantOpinions").jsonObject.getValue("reviewer").jsonObject
            val vote = parsed.getValue("voteResults").jsonArray.single().jsonObject
            assertTrue(opinion.getValue("confidence").jsonPrimitive.isString)
            assertEquals("NaN", opinion.getValue("confidence").jsonPrimitive.content)
            assertTrue(vote.getValue("weight").jsonPrimitive.isString)
            assertEquals("Infinity", vote.getValue("weight").jsonPrimitive.content)
            assertTrue(vote.getValue("percentage").jsonPrimitive.isString)
            assertEquals("-Infinity", vote.getValue("percentage").jsonPrimitive.content)

            assertEquals(0, NativeBridge.junctionSetWorkflowStateDiscussionDecisionJson(handle, output.toByteArray()))
            val roundTripped = Json.parseToJsonElement(
                readNativeString { buffer, size -> NativeBridge.junctionGetWorkflowStateDiscussionDecisionJson(handle, buffer, size) },
            ).jsonObject
            assertEquals(
                "NaN",
                roundTripped.getValue("participantOpinions").jsonObject.getValue("reviewer").jsonObject
                    .getValue("confidence").jsonPrimitive.content,
            )
            val roundTrippedVote = roundTripped.getValue("voteResults").jsonArray.single().jsonObject
            assertEquals("Infinity", roundTrippedVote.getValue("weight").jsonPrimitive.content)
            assertEquals("-Infinity", roundTrippedVote.getValue("percentage").jsonPrimitive.content)
        }
    }

    @Test
    fun `standalone discussion decision collection JSON getters serialize concrete model types`()
    {
        withJunction { _ ->
            val decision = NativeBridge.discussionDecisionCreate()
            assertTrue(decision.raw != 0L)
            try {
                val opinions = """{"legacy":{"participant":"reviewer\nname","confidence":NaN,"rawOutput":"raw\noutput"},"finite":{"participantName":"finite","confidence":0.625}}"""
                assertEquals(0, NativeBridge.discussionDecisionSetParticipantOpinionsJson(decision, opinions.toByteArray()))

                val opinionsOutput = readNativeString { buffer, size ->
                    NativeBridge.discussionDecisionGetParticipantOpinionsJson(decision, buffer, size)
                }

                assertTrue(opinionsOutput.isNotEmpty(), "standalone participant-opinion getter must return JSON")
                val parsedOpinions = Json.parseToJsonElement(opinionsOutput).jsonObject
                val legacyOpinion = parsedOpinions.getValue("legacy").jsonObject
                assertEquals("reviewer\nname", legacyOpinion.getValue("participantName").jsonPrimitive.content)
                assertEquals("raw\noutput", legacyOpinion.getValue("rawOutput").jsonPrimitive.content)
                assertTrue(legacyOpinion.getValue("confidence").jsonPrimitive.isString)
                assertEquals("NaN", legacyOpinion.getValue("confidence").jsonPrimitive.content)
                val finiteOpinion = parsedOpinions.getValue("finite").jsonObject
                assertTrue(!finiteOpinion.getValue("confidence").jsonPrimitive.isString)
                assertEquals("0.625", finiteOpinion.getValue("confidence").jsonPrimitive.content)

                assertEquals(0, NativeBridge.discussionDecisionSetParticipantOpinionsJson(decision, opinionsOutput.toByteArray()))
                val roundTrippedOpinions = Json.parseToJsonElement(
                    readNativeString { buffer, size -> NativeBridge.discussionDecisionGetParticipantOpinionsJson(decision, buffer, size) },
                ).jsonObject
                assertEquals(
                    "NaN",
                    roundTrippedOpinions.getValue("legacy").jsonObject.getValue("confidence").jsonPrimitive.content,
                )

                val votes = """[{"option":"approve\nchange","weight":Infinity,"percentage":-Infinity},{"option":"maybe","weight":0.75,"percentage":75.0}]"""
                assertEquals(0, NativeBridge.discussionDecisionSetVoteResultsJson(decision, votes.toByteArray()))
                val votesOutput = readNativeString { buffer, size ->
                    NativeBridge.discussionDecisionGetVoteResultsJson(decision, buffer, size)
                }

                assertTrue(votesOutput.isNotEmpty(), "standalone vote-results getter must return JSON")
                val parsedVotes = Json.parseToJsonElement(votesOutput).jsonArray
                val nonfiniteVote = parsedVotes[0].jsonObject
                assertEquals("approve\nchange", nonfiniteVote.getValue("option").jsonPrimitive.content)
                assertTrue(nonfiniteVote.getValue("weight").jsonPrimitive.isString)
                assertEquals("Infinity", nonfiniteVote.getValue("weight").jsonPrimitive.content)
                assertTrue(nonfiniteVote.getValue("percentage").jsonPrimitive.isString)
                assertEquals("-Infinity", nonfiniteVote.getValue("percentage").jsonPrimitive.content)
                val finiteVote = parsedVotes[1].jsonObject
                assertTrue(!finiteVote.getValue("weight").jsonPrimitive.isString)
                assertEquals("0.75", finiteVote.getValue("weight").jsonPrimitive.content)
                assertTrue(!finiteVote.getValue("percentage").jsonPrimitive.isString)
                assertEquals("75.0", finiteVote.getValue("percentage").jsonPrimitive.content)

                assertEquals(0, NativeBridge.discussionDecisionSetVoteResultsJson(decision, votesOutput.toByteArray()))
                val roundTrippedVotes = Json.parseToJsonElement(
                    readNativeString { buffer, size -> NativeBridge.discussionDecisionGetVoteResultsJson(decision, buffer, size) },
                ).jsonArray
                assertEquals("Infinity", roundTrippedVotes[0].jsonObject.getValue("weight").jsonPrimitive.content)
                assertEquals("-Infinity", roundTrippedVotes[0].jsonObject.getValue("percentage").jsonPrimitive.content)
            }

            finally {
                assertEquals(0, NativeBridge.discussionDecisionRelease(decision))
            }
        }
    }

    @Test
    fun `Junction collection JSON getters serialize reflected lists with concrete model types`()
    {
        withJunction { _ ->
            val votingResult = NativeBridge.votingResultCreate()
            assertTrue(votingResult.raw != 0L)
            try {
                val supporters = """["vote\nsupporter"]"""
                assertEquals(0, NativeBridge.votingResultSetSupportersJson(votingResult, supporters.toByteArray()))
                val supportersOutput = readNativeString { buffer, size ->
                    NativeBridge.votingResultGetSupportersJson(votingResult, buffer, size)
                }

                assertTrue(supportersOutput.isNotEmpty(), "voting-result supporters getter must return JSON")
                assertEquals("vote\nsupporter", Json.parseToJsonElement(supportersOutput).jsonArray.single().jsonPrimitive.content)
                assertEquals(0, NativeBridge.votingResultSetSupportersJson(votingResult, supportersOutput.toByteArray()))
            }

            finally {
                assertEquals(0, NativeBridge.votingResultRelease(votingResult))
            }

            val directive = NativeBridge.moderatorDirectiveCreate()
            assertTrue(directive.raw != 0L)
            try {
                val participants = """["selected\nparticipant"]"""
                assertEquals(0, NativeBridge.moderatorDirectiveSetSelectedParticipantsJson(directive, participants.toByteArray()))
                val participantsOutput = readNativeString { buffer, size ->
                    NativeBridge.moderatorDirectiveGetSelectedParticipantsJson(directive, buffer, size)
                }

                assertTrue(participantsOutput.isNotEmpty(), "moderator selected-participants getter must return JSON")
                assertEquals("selected\nparticipant", Json.parseToJsonElement(participantsOutput).jsonArray.single().jsonPrimitive.content)
                assertEquals(0, NativeBridge.moderatorDirectiveSetSelectedParticipantsJson(directive, participantsOutput.toByteArray()))
            }

            finally {
                assertEquals(0, NativeBridge.moderatorDirectiveRelease(directive))
            }

            val outcome = NativeBridge.junctionWorkflowOutcomeCreate()
            assertTrue(outcome.raw != 0L)
            try {
                val phases = """[{"phase":"PLAN","cycleNumber":2,"participantName":"planner","text":"phase\ntext","instructions":"","passed":true,"repeatRequested":false,"terminateRequested":false,"notes":"","rawOutput":"raw\nphase"}]"""
                assertEquals(0, NativeBridge.jwoSetPhaseResultsJson(outcome, phases.toByteArray()))
                val phasesOutput = readNativeString { buffer, size -> NativeBridge.jwoGetPhaseResultsJson(outcome, buffer, size) }
                assertTrue(phasesOutput.isNotEmpty(), "workflow-outcome phase-results getter must return JSON")
                val parsedPhases = Json.parseToJsonElement(phasesOutput).jsonArray.single().jsonObject
                assertEquals("phase\ntext", parsedPhases.getValue("text").jsonPrimitive.content)
                assertEquals("raw\nphase", parsedPhases.getValue("rawOutput").jsonPrimitive.content)
                assertEquals(0, NativeBridge.jwoSetPhaseResultsJson(outcome, phasesOutput.toByteArray()))
            }

            finally {
                assertEquals(0, NativeBridge.junctionWorkflowOutcomeRelease(outcome))
            }
        }
    }

    @Test
    fun `legacy participant alias input and workflow outcome decision JSON retain full values`()
    {
        withJunction { _ ->
            val outcome = NativeBridge.junctionWorkflowOutcomeCreate()
            assertTrue(outcome.raw != 0L)
            try {
                val legacyDecision = """{"topic":"outcome\ntopic","participantOpinions":{"reviewer":{"participant":"reviewer display","confidence":NaN,"rawOutput":"legacy raw\noutput"}},"voteResults":[{"option":"approve","weight":Infinity,"percentage":-Infinity}]}"""
                assertEquals(0, NativeBridge.jwoSetDiscussionDecisionJson(outcome, legacyDecision.toByteArray()))

                val output = readNativeString { buffer, size -> NativeBridge.jwoGetDiscussionDecisionJson(outcome, buffer, size) }
                val parsed = Json.parseToJsonElement(output).jsonObject
                val opinion = parsed.getValue("participantOpinions").jsonObject.getValue("reviewer").jsonObject
                assertEquals("reviewer display", opinion.getValue("participantName").jsonPrimitive.content)
                assertTrue(opinion.getValue("confidence").jsonPrimitive.isString)
                assertEquals("NaN", opinion.getValue("confidence").jsonPrimitive.content)
                assertEquals("legacy raw\noutput", opinion.getValue("rawOutput").jsonPrimitive.content)
                assertEquals("outcome\ntopic", parsed.getValue("topic").jsonPrimitive.content)
                val vote = parsed.getValue("voteResults").jsonArray.single().jsonObject
                assertTrue(vote.getValue("weight").jsonPrimitive.isString)
                assertEquals("Infinity", vote.getValue("weight").jsonPrimitive.content)
                assertTrue(vote.getValue("percentage").jsonPrimitive.isString)
                assertEquals("-Infinity", vote.getValue("percentage").jsonPrimitive.content)

                assertEquals(0, NativeBridge.jwoSetDiscussionDecisionJson(outcome, output.toByteArray()))
                val roundTripped = Json.parseToJsonElement(
                    readNativeString { buffer, size -> NativeBridge.jwoGetDiscussionDecisionJson(outcome, buffer, size) },
                ).jsonObject
                assertEquals(
                    "reviewer display",
                    roundTripped.getValue("participantOpinions").jsonObject.getValue("reviewer").jsonObject
                        .getValue("participantName").jsonPrimitive.content,
                )
                assertTrue(
                    roundTripped.getValue("participantOpinions").jsonObject.getValue("reviewer").jsonObject
                        .getValue("confidence").jsonPrimitive.isString,
                )

                val finiteDecision = """{"participantOpinions":{"finite":{"participantName":"finite","confidence":0.625}},"voteResults":[{"option":"maybe","weight":0.75,"percentage":75.0}]}"""
                assertEquals(0, NativeBridge.jwoSetDiscussionDecisionJson(outcome, finiteDecision.toByteArray()))
                val finite = Json.parseToJsonElement(
                    readNativeString { buffer, size -> NativeBridge.jwoGetDiscussionDecisionJson(outcome, buffer, size) },
                ).jsonObject
                val finiteOpinion = finite.getValue("participantOpinions").jsonObject.getValue("finite").jsonObject
                val finiteVote = finite.getValue("voteResults").jsonArray.single().jsonObject
                assertTrue(!finiteOpinion.getValue("confidence").jsonPrimitive.isString)
                assertEquals("0.625", finiteOpinion.getValue("confidence").jsonPrimitive.content)
                assertTrue(!finiteVote.getValue("weight").jsonPrimitive.isString)
                assertEquals("0.75", finiteVote.getValue("weight").jsonPrimitive.content)
                assertTrue(!finiteVote.getValue("percentage").jsonPrimitive.isString)
                assertEquals("75.0", finiteVote.getValue("percentage").jsonPrimitive.content)
            }

            finally {
                assertEquals(0, NativeBridge.junctionWorkflowOutcomeRelease(outcome))
            }
        }
    }
}
