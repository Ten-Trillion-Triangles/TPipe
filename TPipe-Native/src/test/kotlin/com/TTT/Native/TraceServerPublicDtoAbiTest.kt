package com.TTT.Native

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Verifies typed ABI access for TraceServer store and WebSocket DTOs. */
class TraceServerPublicDtoAbiTest
{
    private fun readString(reader: (ByteArray?, IntArray) -> Int): String
    {
        val size = intArrayOf(0)
        assertEquals(0, reader(null, size))
        val buffer = ByteArray(size[0])
        assertEquals(0, reader(buffer, size))
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    private fun withAbi(block: () -> Unit)
    {
        assertTrue(TpipeAbiFeature.TRACING)
        val initializedHere = !TpipeNative.isInitialized() && TpipeNative.init(null)
        assertTrue(initializedHere || TpipeNative.isInitialized())
        try {
            block()
        }

        finally {
            if(initializedHere) assertTrue(TpipeNative.shutdown())
        }
    }

    @Test
    fun `TraceFilter and TraceListResult preserve complete provider DTOs`() = withAbi {
        val filter = NativeBridge.createTraceFilterJson(
            """{"tenant":"tenant-a","status":"SUCCESS","query":"demo","tag":"env:test","since":1234,"limit":7,"offset":2,"tagsById":{"trace-1":{"env":"test"}}}""".toByteArray(),
        )
        val result = NativeBridge.createTraceListResultJson(
            """{"items":[{"id":"trace-1","timestamp":1234,"name":"demo","status":"SUCCESS","kind":"pumpstation"}],"total":9,"limit":7,"offset":2}""".toByteArray(),
        )
        val resultWithoutKind = NativeBridge.createTraceListResultJson(
            """{"items":[{"id":"trace-2","timestamp":1235,"name":"demo-2","status":"RUNNING"}],"total":1,"limit":1,"offset":0}""".toByteArray(),
        )
        val lenientResult = NativeBridge.createTraceListResultJson(
            """{items:[{id:trace-3,timestamp:1236,name:demo-3,status:RUNNING}],total:1,limit:1,offset:0,ignored:true}""".toByteArray(),
        )
        var item = TpipeHandle.NULL
        var secondItem = TpipeHandle.NULL
        try {
            assertFalse(filter.isNull)
            assertEquals("tenant-a", readString { b, s -> NativeBridge.traceFilterGetTenant(filter, b, s) })
            assertEquals("SUCCESS", readString { b, s -> NativeBridge.traceFilterGetStatus(filter, b, s) })
            assertEquals("demo", readString { b, s -> NativeBridge.traceFilterGetQuery(filter, b, s) })
            assertEquals("env:test", readString { b, s -> NativeBridge.traceFilterGetTag(filter, b, s) })
            val since = longArrayOf(0)
            val hasSince = intArrayOf(0)
            assertEquals(0, NativeBridge.traceFilterGetSinceMs(filter, since, hasSince))
            assertEquals(1234L, since[0])
            assertEquals(1, hasSince[0])
            assertEquals(7, NativeBridge.traceFilterGetLimit(filter))
            assertEquals(2, NativeBridge.traceFilterGetOffset(filter))
            assertEquals("{\"trace-1\":{\"env\":\"test\"}}", readString { b, s -> NativeBridge.traceFilterGetTagsByIdJson(filter, b, s) })

            assertFalse(result.isNull)
            assertEquals(1, NativeBridge.traceListResultGetItemsCount(result))
            assertEquals(9, NativeBridge.traceListResultGetTotal(result))
            assertEquals(7, NativeBridge.traceListResultGetLimit(result))
            assertEquals(2, NativeBridge.traceListResultGetOffset(result))
            assertTrue(readString { b, s -> NativeBridge.traceListResultGetItemsJson(result, b, s) }.contains("trace-1"))
            item = NativeBridge.traceListResultGetItemHandleAt(result, 0)
            assertFalse(item.isNull)
            assertEquals("trace-1", readString { b, s -> NativeBridge.traceSummaryGetId(item, b, s) })
            assertEquals("pumpstation", readString { b, s -> NativeBridge.traceSummaryGetKind(item, b, s) })
            secondItem = NativeBridge.traceListResultGetItemHandleAt(result, 0)
            assertEquals(item, secondItem)
            assertEquals(0, NativeBridge.releaseTraceSummary(item))
            item = TpipeHandle.NULL
            assertEquals("trace-1", readString { b, s -> NativeBridge.traceSummaryGetId(secondItem, b, s) })
            assertEquals(0, NativeBridge.releaseTraceSummary(secondItem))
            secondItem = TpipeHandle.NULL
            assertEquals(TpipeHandle.NULL, NativeBridge.traceListResultGetItemHandleAt(result, 1))

            assertFalse(resultWithoutKind.isNull)
            val itemsWithoutKind = readString { b, s -> NativeBridge.traceListResultGetItemsJson(resultWithoutKind, b, s) }
            assertTrue(itemsWithoutKind.contains("trace-2"), itemsWithoutKind)
            assertFalse(itemsWithoutKind.contains("\"kind\""), itemsWithoutKind)

            assertFalse(lenientResult.isNull)
            assertEquals(1, NativeBridge.traceListResultGetItemsCount(lenientResult))
            assertEquals("trace-3", readString { b, s ->
                val lenientItem = NativeBridge.traceListResultGetItemHandleAt(lenientResult, 0)
                try {
                    NativeBridge.traceSummaryGetId(lenientItem, b, s)
                }

                finally {
                    assertEquals(0, NativeBridge.releaseTraceSummary(lenientItem))
                }
            })
        }

        finally {
            assertEquals(0, NativeBridge.releaseTraceListResult(lenientResult))
            assertEquals(0, NativeBridge.releaseTraceListResult(resultWithoutKind))
            if(!item.isNull) assertEquals(0, NativeBridge.releaseTraceSummary(item))
            if(!secondItem.isNull) assertEquals(0, NativeBridge.releaseTraceSummary(secondItem))
            assertEquals(0, NativeBridge.releaseTraceListResult(result))
            assertEquals(0, NativeBridge.releaseTraceFilter(filter))
        }
    }

    @Test
    fun `WebSocket envelope typed fields preserve variant semantics`() = withAbi {
        val summary = NativeBridge.createTraceServerWebSocketEnvelopeJson(
            """{"op":"summary","pipelineId":"pipe-1","timestamp":7,"name":"demo","status":"RUNNING"}""".toByteArray(),
        )
        val event = NativeBridge.createTraceServerWebSocketEnvelopeJson(
            """{"op":"event","pipelineId":"pipe-1","eventId":"evt-1","ts":8,"type":"update","payload":{"x":1}}""".toByteArray(),
        )
        val error = NativeBridge.createTraceServerWebSocketEnvelopeJson(
            """{"op":"error","message":"bad frame"}""".toByteArray(),
        )
        try {
            assertEquals("summary", readString { b, s -> NativeBridge.traceServerWebSocketEnvelopeGetOp(summary, b, s) })
            assertEquals("pipe-1", readString { b, s -> NativeBridge.traceServerWebSocketEnvelopeGetPipelineId(summary, b, s) })
            assertEquals(7L, NativeBridge.traceServerWebSocketEnvelopeGetTimestamp(summary))
            assertEquals("demo", readString { b, s -> NativeBridge.traceServerWebSocketEnvelopeGetName(summary, b, s) })
            assertEquals("RUNNING", readString { b, s -> NativeBridge.traceServerWebSocketEnvelopeGetStatus(summary, b, s) })
            assertEquals(-3L, NativeBridge.traceServerWebSocketEnvelopeGetTs(summary))

            assertEquals("event", readString { b, s -> NativeBridge.traceServerWebSocketEnvelopeGetOp(event, b, s) })
            assertEquals(8L, NativeBridge.traceServerWebSocketEnvelopeGetTs(event))
            assertEquals("evt-1", readString { b, s -> NativeBridge.traceServerWebSocketEnvelopeGetEventId(event, b, s) })
            assertEquals("update", readString { b, s -> NativeBridge.traceServerWebSocketEnvelopeGetType(event, b, s) })
            assertEquals("{\"x\":1}", readString { b, s -> NativeBridge.traceServerWebSocketEnvelopeGetPayloadJson(event, b, s) })

            assertEquals("error", readString { b, s -> NativeBridge.traceServerWebSocketEnvelopeGetOp(error, b, s) })
            assertEquals("bad frame", readString { b, s -> NativeBridge.traceServerWebSocketEnvelopeGetMessage(error, b, s) })
            assertEquals(-3L, NativeBridge.traceServerWebSocketEnvelopeGetTimestamp(error))
        }

        finally {
            assertEquals(0, NativeBridge.releaseTraceServerWebSocketEnvelope(error))
            assertEquals(0, NativeBridge.releaseTraceServerWebSocketEnvelope(event))
            assertEquals(0, NativeBridge.releaseTraceServerWebSocketEnvelope(summary))
        }
    }

    @Test
    fun `ClientSession typed handle preserves immutable fields and map identity`() = withAbi {
        val direct = NativeBridge.createTraceClientSessionJson(
            """{"tenant":"tenant-a","expiresAt":9876,"kind":"REFRESH","parentToken":"access-1"}""".toByteArray(),
        )
        val sessionMap = NativeBridge.traceServerRegistrySessionsFor("tenant-a".toByteArray())
        var mapped = TpipeHandle.NULL
        val defaultMap = NativeBridge.traceServerRegistryClientSessions()
        val typedDefaultMap = NativeBridge.traceServerRegistryDefaultSessions()
        var typedLegacy = TpipeHandle.NULL
        try {
            assertFalse(direct.isNull)
            assertEquals("tenant-a", readString { b, s -> NativeBridge.traceClientSessionGetTenant(direct, b, s) })
            assertEquals(9876L, NativeBridge.traceClientSessionGetExpiresAt(direct))
            assertEquals("REFRESH", readString { b, s -> NativeBridge.traceClientSessionGetKind(direct, b, s) })
            assertEquals("access-1", readString { b, s -> NativeBridge.traceClientSessionGetParentToken(direct, b, s) })

            assertFalse(sessionMap.isNull)
            assertEquals(0, NativeBridge.traceServerSessionMapClear(sessionMap))
            assertEquals(
                0,
                NativeBridge.traceServerSessionMapPutJson(
                    sessionMap,
                    "refresh-1".toByteArray(),
                    """{"tenant":"tenant-a","expiresAt":9876,"kind":"REFRESH","parentToken":"access-1"}""".toByteArray(),
                ),
            )
            mapped = NativeBridge.traceServerSessionMapGetHandle(sessionMap, "refresh-1".toByteArray())
            assertFalse(mapped.isNull)
            assertEquals(mapped, NativeBridge.traceServerSessionMapGetHandle(sessionMap, "refresh-1".toByteArray()))
            assertEquals("tenant-a", readString { b, s -> NativeBridge.traceClientSessionGetTenant(mapped, b, s) })
            assertEquals(9876L, NativeBridge.traceClientSessionGetExpiresAt(mapped))
            assertEquals("REFRESH", readString { b, s -> NativeBridge.traceClientSessionGetKind(mapped, b, s) })
            assertEquals("access-1", readString { b, s -> NativeBridge.traceClientSessionGetParentToken(mapped, b, s) })
            assertEquals(TpipeHandle.NULL, NativeBridge.traceServerSessionMapGetHandle(sessionMap, "missing".toByteArray()))
            assertEquals(1, NativeBridge.traceServerSessionMapRemove(sessionMap, "refresh-1".toByteArray()))
            assertEquals("tenant-a", readString { b, s -> NativeBridge.traceClientSessionGetTenant(mapped, b, s) })

            assertFalse(defaultMap.isNull)
            assertFalse(typedDefaultMap.isNull)
            assertEquals(0, NativeBridge.traceServerClientSessionsPut(defaultMap, "legacy".toByteArray(), 17L))
            assertEquals(
                TpipeHandle.NULL,
                NativeBridge.traceServerClientSessionsGetHandle(defaultMap, "legacy".toByteArray()),
            )
            typedLegacy = NativeBridge.traceServerSessionMapGetHandle(typedDefaultMap, "legacy".toByteArray())
            assertFalse(typedLegacy.isNull)
            assertEquals("default", readString { b, s -> NativeBridge.traceClientSessionGetTenant(typedLegacy, b, s) })
            assertEquals(17L, NativeBridge.traceClientSessionGetExpiresAt(typedLegacy))
            assertEquals("ACCESS", readString { b, s -> NativeBridge.traceClientSessionGetKind(typedLegacy, b, s) })
            assertEquals("null", readString { b, s -> NativeBridge.traceClientSessionGetParentToken(typedLegacy, b, s) })
        }

        finally {
            if(!typedLegacy.isNull) assertEquals(0, NativeBridge.releaseTraceClientSession(typedLegacy))
            if(!mapped.isNull) assertEquals(0, NativeBridge.releaseTraceClientSession(mapped))
            assertEquals(0, NativeBridge.traceServerSessionMapClear(sessionMap))
            assertEquals(0, NativeBridge.traceServerSessionMapRelease(sessionMap))
            assertEquals(0, NativeBridge.traceServerSessionMapRelease(typedDefaultMap))
            assertEquals(1, NativeBridge.traceServerClientSessionsRemove(defaultMap, "legacy".toByteArray()))
            assertEquals(0, NativeBridge.traceServerClientSessionsRelease(defaultMap))
            assertEquals(0, NativeBridge.releaseTraceClientSession(direct))
        }
    }

    @Test
    fun `TraceServer JSON constructors preserve complete immutable DTO fields`() = withAbi {
        val authRequest = NativeBridge.createTraceAuthRequestJson(
            """{"key":"key-1","username":"alice","password":"secret"}""".toByteArray(),
        )
        val authResponse = NativeBridge.createTraceAuthResponseJson(
            """{"token":"access-1","refreshToken":"refresh-1","expiresInMs":60000}""".toByteArray(),
        )
        val refreshRequest = NativeBridge.createTraceRefreshRequestJson(
            """{"refreshToken":"refresh-1"}""".toByteArray(),
        )
        val summary = NativeBridge.createTraceSummaryJson(
            """{"id":"trace-1","timestamp":1234,"name":"demo","status":"SUCCESS","kind":"pumpstation"}""".toByteArray(),
        )
        val payload = NativeBridge.createTracePayloadJson(
            """{"pipelineId":"pipe-1","htmlContent":"<p>ok</p>","name":"demo","status":"SUCCESS","tags":{"env":"test","owner":"abi"},"kind":"pumpstation"}""".toByteArray(),
        )
        val list = NativeBridge.createTraceListEnvelopeJson(
            """{"items":[{"id":"trace-1","timestamp":1234,"name":"demo","status":"SUCCESS"}],"total":9,"limit":7,"offset":2}""".toByteArray(),
        )
        try {
            assertFalse(authRequest.isNull)
            assertEquals("key-1", readString { b, s -> NativeBridge.traceAuthRequestGetKey(authRequest, b, s) })
            assertEquals("alice", readString { b, s -> NativeBridge.traceAuthRequestGetUsername(authRequest, b, s) })
            assertEquals("secret", readString { b, s -> NativeBridge.traceAuthRequestGetPassword(authRequest, b, s) })

            assertFalse(authResponse.isNull)
            assertEquals("access-1", readString { b, s -> NativeBridge.traceAuthResponseGetToken(authResponse, b, s) })
            assertEquals("refresh-1", readString { b, s -> NativeBridge.traceAuthResponseGetRefreshToken(authResponse, b, s) })
            val expires = longArrayOf(0)
            val hasExpires = intArrayOf(0)
            assertEquals(0, NativeBridge.traceAuthResponseGetExpiresInMs(authResponse, expires, hasExpires))
            assertEquals(60000L, expires[0])
            assertEquals(1, hasExpires[0])

            assertFalse(refreshRequest.isNull)
            assertEquals("refresh-1", readString { b, s -> NativeBridge.traceRefreshRequestGetRefreshToken(refreshRequest, b, s) })

            assertFalse(summary.isNull)
            assertEquals("trace-1", readString { b, s -> NativeBridge.traceSummaryGetId(summary, b, s) })
            assertEquals("pumpstation", readString { b, s -> NativeBridge.traceSummaryGetKind(summary, b, s) })

            assertFalse(payload.isNull)
            assertEquals("pipe-1", readString { b, s -> NativeBridge.tracePayloadGetPipelineId(payload, b, s) })
            assertEquals("<p>ok</p>", readString { b, s -> NativeBridge.tracePayloadGetHtmlContent(payload, b, s) })
            assertEquals("pumpstation", readString { b, s -> NativeBridge.tracePayloadGetKind(payload, b, s) })
            assertEquals("{\"env\":\"test\",\"owner\":\"abi\"}", readString { b, s -> NativeBridge.tracePayloadGetTagsJson(payload, b, s) })

            assertFalse(list.isNull)
            assertEquals(9, NativeBridge.traceListEnvelopeGetTotal(list))
            assertEquals(7, NativeBridge.traceListEnvelopeGetLimit(list))
            assertEquals(2, NativeBridge.traceListEnvelopeGetOffset(list))
            val itemsJson = readString { b, s -> NativeBridge.traceListEnvelopeGetItemsJson(list, b, s) }
            assertTrue(itemsJson.contains("trace-1"), itemsJson)
            assertFalse(itemsJson.contains("\"kind\""), itemsJson)
        }

        finally {
            assertEquals(0, NativeBridge.releaseTraceListEnvelope(list))
            assertEquals(0, NativeBridge.releaseTracePayload(payload))
            assertEquals(0, NativeBridge.releaseTraceSummary(summary))
            assertEquals(0, NativeBridge.releaseTraceRefreshRequest(refreshRequest))
            assertEquals(0, NativeBridge.releaseTraceAuthResponse(authResponse))
            assertEquals(0, NativeBridge.releaseTraceAuthRequest(authRequest))
        }
    }
}
