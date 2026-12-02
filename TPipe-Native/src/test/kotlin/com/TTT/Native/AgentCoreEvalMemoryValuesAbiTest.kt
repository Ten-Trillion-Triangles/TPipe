package com.TTT.Native

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * Verifies the AgentCore evaluation / memory value normalize C route
 * reproduces the JVM's exact smithy [Document] round-trip, nullable-field
 * filling, and required-field validation.
 */
class AgentCoreEvalMemoryValuesAbiTest
{
    private fun readJson(doc: String): String
    {
        val size = intArrayOf(0)
        val bytes = doc.toByteArray(Charsets.UTF_8)
        val queryStatus = NativeBridge.agentCoreEvalMemoryValuesNormalize(bytes, null, size)
        assertEquals(0, queryStatus, "normalize size query failed for: $doc")
        val buffer = ByteArray(size[0])
        assertEquals(0, NativeBridge.agentCoreEvalMemoryValuesNormalize(bytes, buffer, size), "normalize read failed for: $doc")
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    private fun reject(doc: String, expected: Int)
    {
        val size = intArrayOf(0)
        assertEquals(expected, NativeBridge.agentCoreEvalMemoryValuesNormalize(doc.toByteArray(Charsets.UTF_8), null, size), "expected $expected for: $doc")
    }

    @Test
    fun simulationTurnRoundTripsDocuments()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val full = readJson(
            """{"op":"simulationTurn","input":{"a":1,"b":"x","nested":{"c":[1,2]}},"stop":true,"metadata":{"k":"v"}}""",
        )
        assertTrue(full.contains("\"input\":{\"a\":1,\"b\":\"x\",\"nested\":{\"c\":[1,2]}}"), "the nested Document input must round-trip as JSON: $full")
        assertTrue(full.contains("\"stop\":true"), "the supplied stop flag must win: $full")
        assertTrue(full.contains("\"metadata\":{\"k\":\"v\"}"), "the metadata map must round-trip: $full")

        val scalar = readJson("""{"op":"simulationTurn","input":"plain"}""")
        assertTrue(scalar.contains("\"input\":\"plain\""), "a scalar Document input must round-trip: $scalar")
        assertTrue(scalar.contains("\"stop\":false"), "the default stop flag must be false: $scalar")
        assertTrue(scalar.contains("\"metadata\":{}"), "the default metadata map must be empty: $scalar")
    }

    @Test
    fun simulationContextRoundTrips()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val out = readJson(
            """{"op":"simulationContext","scenario":{"s":true},"turnIndex":2,"priorTurns":[{"t":1},[]]}""",
        )
        assertTrue(out.contains("\"scenario\":{\"s\":true}"), "the scenario Document must round-trip: $out")
        assertTrue(out.contains("\"turnIndex\":2"), "the turn index must round-trip: $out")
        assertTrue(out.contains("\"priorTurns\":[{\"t\":1},[]]"), "the prior-turns Document array must round-trip: $out")
    }

    @Test
    fun simulationResultRoundTripsTurns()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val out = readJson(
            """{"op":"simulationResult","scenario":{"goal":"win"},"turns":[{"input":{"u":1}},{"input":"two","stop":true,"metadata":{"m":"n"}}],"stoppedBy":"exhausted"}""",
        )
        assertTrue(out.contains("\"stoppedBy\":\"exhausted\""), "the stop reason must round-trip: $out")
        assertTrue(out.contains("\"input\":{\"u\":1}"), "turn-0 Document input must round-trip: $out")
        assertTrue(out.contains("\"input\":\"two\""), "turn-1 Document input must round-trip: $out")
        assertTrue(out.contains("\"metadata\":{\"m\":\"n\"}"), "turn-1 metadata must round-trip: $out")
    }

    @Test
    fun datasetExecutionFillsNullables()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val full = readJson(
            """{"op":"datasetExecution","traceId":"t-1","sessionId":"s-1","output":{"rows":[1,2,3]}}""",
        )
        assertTrue(full.contains("\"traceId\":\"t-1\""), "the trace id must round-trip: $full")
        assertTrue(full.contains("\"sessionId\":\"s-1\""), "the session id must round-trip: $full")
        assertTrue(full.contains("\"output\":{\"rows\":[1,2,3]}"), "the Document output must round-trip: $full")

        val empty = readJson("""{"op":"datasetExecution"}""")
        assertTrue(empty.contains("\"traceId\":null"), "an omitted trace id must stay null: $empty")
        assertTrue(empty.contains("\"sessionId\":null"), "an omitted session id must stay null: $empty")
        assertTrue(empty.contains("\"output\":null"), "an omitted output must stay null: $empty")
    }

    @Test
    fun memoryRecordFailureFillsNullables()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val full = readJson(
            """{"op":"memoryRecordFailure","recordId":"rec-1","status":"FAILED","message":"boom"}""",
        )
        assertTrue(full.contains("\"recordId\":\"rec-1\""), "the record id must round-trip: $full")
        assertTrue(full.contains("\"status\":\"FAILED\""), "the status must round-trip: $full")
        assertTrue(full.contains("\"message\":\"boom\""), "the message must round-trip: $full")

        val partial = readJson("""{"op":"memoryRecordFailure","recordId":"rec-2"}""")
        assertTrue(partial.contains("\"recordId\":\"rec-2\""), "the supplied record id must win: $partial")
        assertTrue(partial.contains("\"status\":null"), "the omitted status must stay null: $partial")
        assertTrue(partial.contains("\"message\":null"), "the omitted message must stay null: $partial")

        reject("""{"op":"nope"}""", -1)
        reject("""{"op":"simulationTurn"}""", -1)
        val size = intArrayOf(0)
        assertEquals(-3, NativeBridge.agentCoreEvalMemoryValuesNormalize(null, null, size), "a null document must reject with NULL_ARGUMENT")
    }
}
