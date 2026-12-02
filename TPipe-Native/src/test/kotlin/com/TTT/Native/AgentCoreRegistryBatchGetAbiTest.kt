package com.TTT.Native

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * Verifies the AgentCore registry batch-get C route reproduces the JVM's
 * exact `AgentRegistryBatchGetResult` construction: records/errors through the
 * generated AWS registry SDK builders, the sealed enum wire spellings
 * (known singletons + SdkUnknown fallback), smithy Instant round-trips, and
 * the three derived failure booleans.
 */
class AgentCoreRegistryBatchGetAbiTest
{
    private fun readJson(doc: String): String
    {
        val size = intArrayOf(0)
        val bytes = doc.toByteArray(Charsets.UTF_8)
        val queryStatus = NativeBridge.agentCoreRegistryBatchGetNormalize(bytes, null, size)
        assertEquals(0, queryStatus, "registry batch-get size query failed for: $doc")
        val buffer = ByteArray(size[0])
        assertEquals(0, NativeBridge.agentCoreRegistryBatchGetNormalize(bytes, buffer, size), "registry batch-get read failed for: $doc")
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    private fun reject(doc: String, expected: Int)
    {
        val size = intArrayOf(0)
        assertEquals(expected, NativeBridge.agentCoreRegistryBatchGetNormalize(doc.toByteArray(Charsets.UTF_8), null, size), "expected $expected for: $doc")
    }

    private fun parse(doc: String) = Json.parseToJsonElement(doc).jsonObject

    @Test
    fun emptyDocumentYieldsCompleteFailureFalse()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val out = parse(readJson("{}"))
        assertTrue(out["records"]!!.jsonArray.isEmpty(), "omitted records must stay empty: $out")
        assertTrue(out["errors"]!!.jsonArray.isEmpty(), "omitted errors must stay empty: $out")
        assertEquals(false, out["isCompleteFailure"]!!.jsonPrimitive.boolean, "no items at all: completeFailure stays false")
        assertEquals(false, out["hasFailures"]!!.jsonPrimitive.boolean, "no errors: hasFailures stays false")
        assertEquals(false, out["isPartialFailure"]!!.jsonPrimitive.boolean, "no items: partialFailure stays false")
    }

    @Test
    fun recordsAndErrorsRoundTripWithSealedEnums()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val doc = """
            {"records":[
              {"recordId":"rec-1","name":"alpha","recordType":"Agent","status":"Approved","recordArn":"arn:rec-1","registryArn":"arn:reg-1","recordVersion":"v1",
               "createdAt":"2024-05-01T10:00:00Z","updatedAt":"2024-05-02T11:00:00Z",
               "descriptors":{"mcpServer":{"data":"mcp-data",
                 "source":{"fromUrl":{"url":"https://x"}}},
                 "custom":{"data":"c-data"}}},
              {"recordId":"rec-2","recordType":"Mcp","status":"Draft","recordArn":"arn:rec-2","registryArn":"arn:reg-1","name":"beta","recordVersion":"v1","createdAt":"2024-06-01T00:00:00Z","updatedAt":"2024-06-01T00:00:00Z"}
            ],
            "errors":[
              {"recordId":"rec-3","registryId":"reg-1","errorCode":"ResourceNotFound","message":"not found"},
              {"recordId":"rec-4","registryId":"reg-1","errorCode":"weird-unknown-code"}
            ]}
        """.trimIndent()
        val out = parse(readJson(doc))
        val rec0 = out["records"]!!.jsonArray[0].jsonObject
        assertEquals("rec-1", rec0["recordId"]!!.jsonPrimitive.content)
        assertEquals("alpha", rec0["name"]!!.jsonPrimitive.content)
        assertEquals("AGENT", rec0["recordType"]!!.jsonPrimitive.content, "known RecordType singleton must emit its uppercase wire spelling")
        assertEquals("APPROVED", rec0["status"]!!.jsonPrimitive.content, "known RegistryRecordStatus singleton must emit its uppercase wire spelling")
        assertEquals("2024-05-01T10:00:00Z", rec0["createdAt"]!!.jsonPrimitive.content, "smithy Instant must round-trip as its ISO string")
        assertEquals("2024-05-02T11:00:00Z", rec0["updatedAt"]!!.jsonPrimitive.content)
        val descriptors = rec0["descriptors"]!!.jsonObject
        assertEquals("mcp-data", descriptors["mcpServer"]!!.jsonObject["data"]!!.jsonPrimitive.content, "nested Descriptors must round-trip through the generated builders")
        assertEquals("c-data", descriptors["custom"]!!.jsonObject["data"]!!.jsonPrimitive.content)
        val rec1 = out["records"]!!.jsonArray[1].jsonObject
        assertEquals("MCP", rec1["recordType"]!!.jsonPrimitive.content)
        val err0 = out["errors"]!!.jsonArray[0].jsonObject
        assertEquals("ResourceNotFound", err0["errorCode"]!!.jsonPrimitive.content, "known error-code singleton must emit its wire spelling")
        assertEquals("not found", err0["message"]!!.jsonPrimitive.content)
        val err1 = out["errors"]!!.jsonArray[1].jsonObject
        assertEquals("weird-unknown-code", err1["errorCode"]!!.jsonPrimitive.content, "unknown codes must fall back to SdkUnknown keeping the raw wire value")
        assertTrue(out["isPartialFailure"]!!.jsonPrimitive.boolean, "records and errors together: partialFailure")
        assertTrue(out["hasFailures"]!!.jsonPrimitive.boolean, "any error: hasFailures")
        assertEquals(false, out["isCompleteFailure"]!!.jsonPrimitive.boolean, "records present: completeFailure stays false")
    }

    @Test
    fun errorsOnlyYieldsCompleteFailure()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val out = parse(readJson("""{"records":[],"errors":[{"recordId":"r9","registryId":"reg-1","errorCode":"AccessDenied"}]}"""))
        assertTrue(out["isCompleteFailure"]!!.jsonPrimitive.boolean, "no records with errors: completeFailure")
        assertEquals(false, out["isPartialFailure"]!!.jsonPrimitive.boolean, "no records: partialFailure stays false")
        assertTrue(out["hasFailures"]!!.jsonPrimitive.boolean)
        assertEquals("AccessDenied", out["errors"]!!.jsonArray[0].jsonObject["errorCode"]!!.jsonPrimitive.content)
    }

    @Test
    fun nullDocumentRejectsWithNullArgument()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        val size = intArrayOf(0)
        assertEquals(-3, NativeBridge.agentCoreRegistryBatchGetNormalize(null, null, size), "null document must reject with NULL_ARGUMENT")
    }

    @Test
    fun malformedRecordTypeRejectsWithRouteError()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")
        reject("""{"records":[{"recordId":"r1","createdAt":123}]}""", -1)
    }
}
