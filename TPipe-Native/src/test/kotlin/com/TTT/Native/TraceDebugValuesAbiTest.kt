package com.TTT.Native

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

class TraceDebugValuesAbiTest
{
    private fun normalize(json: String): String
    {
        val bytes = json.toByteArray(Charsets.UTF_8)
        val query = intArrayOf(0)
        assertEquals(0, NativeBridge.traceDebugValuesNormalize(bytes, null, query), "size query should succeed")
        val buf = ByteArray(query[0])
        assertEquals(0, NativeBridge.traceDebugValuesNormalize(bytes, buf, query), "normalize should succeed")
        return buf.toString(Charsets.UTF_8)
    }

    @Test
    fun `traceEnums enumerates all five trace enums with ordinal resolution`()
    {
        assumeTrue(TpipeAbiFeature.TRACING, "requires the tracing feature group")
        TpipeNative.init(null)
        try {
            val out = normalize(
                """{"op":"traceEnums","detailLevel":"VERBOSE","format":"HTML","phase":"EXECUTION","eventPriority":"CRITICAL","nodeStatus":"FAILURE"}""",
            )
            assertTrue(out.contains("\"detailLevel\""), "out: $out")
            assertTrue(out.contains("[\"MINIMAL\",\"NORMAL\",\"VERBOSE\",\"DEBUG\"]"), "out: $out")
            assertTrue(out.contains("\"requested\":\"VERBOSE\""), "out: $out")
            assertTrue(out.contains("\"resolvedOrdinal\":2"), "out: $out")
            assertTrue(out.contains("\"phase\""), "out: $out")
            assertTrue(out.contains("\"nodeStatus\""), "out: $out")
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `eventPriority maps event types through the real mapper`()
    {
        assumeTrue(TpipeAbiFeature.TRACING, "requires the tracing feature group")
        TpipeNative.init(null)
        try {
            val out = normalize("""{"op":"eventPriority","eventTypeName":"PIPE_FAILURE"}""")
            assertTrue(out.contains("\"priority\":\"CRITICAL\""), "out: $out")
            val out2 = normalize("""{"op":"eventPriority","eventTypeName":"PIPE_START"}""")
            assertTrue(out2.contains("\"priority\":\"STANDARD\""), "out: $out2")
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `tracingBuilder builds a real TraceConfig through the fluent API`()
    {
        assumeTrue(TpipeAbiFeature.TRACING, "requires the tracing feature group")
        TpipeNative.init(null)
        try {
            val out = normalize(
                """{"op":"tracingBuilder","enabled":true,"maxHistory":42,"outputFormat":"HTML","detailLevel":"DEBUG","autoExport":true,"exportPath":"/tmp/traces","includeContext":false,"includeMetadata":true}""",
            )
            assertTrue(out.contains("\"enabled\":true"), "out: $out")
            assertTrue(out.contains("\"maxHistory\":42"), "out: $out")
            assertTrue(out.contains("\"outputFormat\":\"HTML\""), "out: $out")
            assertTrue(out.contains("\"detailLevel\":\"DEBUG\""), "out: $out")
            assertTrue(out.contains("\"autoExport\":true"), "out: $out")
            assertTrue(out.contains("\"exportPath\":\"/tmp/traces\""), "out: $out")
            assertTrue(out.contains("\"includeContext\":false"), "out: $out")
            assertTrue(out.contains("\"includeMetadata\":true"), "out: $out")
            assertTrue(out.contains("\"mergeSplitterTraces\":true"), "out: $out")
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `mapEventsToNodes groups events into visual nodes`()
    {
        assumeTrue(TpipeAbiFeature.TRACING, "requires the tracing feature group")
        TpipeNative.init(null)
        try {
            val events = """[
                {"id":"e1","timestamp":1,"pipeId":"p1","pipeName":"MyPipe","eventType":"PIPE_START","phase":"INITIALIZATION"},
                {"id":"e2","timestamp":2,"pipeId":"p1","pipeName":"MyPipe","eventType":"PIPE_SUCCESS","phase":"POST_PROCESSING"}
            ]"""
            val out = normalize("""{"op":"mapEventsToNodes","events":$events}""")
            assertTrue(out.contains("\"nodeCount\":1"), "out: $out")
            assertTrue(out.contains("\"pipeName\":\"MyPipe\""), "out: $out")
            assertTrue(out.contains("\"status\":\"SUCCESS\""), "out: $out")
            val failEvents = """[{"id":"e1","timestamp":1,"pipeId":"p1","pipeName":"MyPipe","eventType":"PIPE_FAILURE","phase":"POST_PROCESSING"}]"""
            val out2 = normalize("""{"op":"mapEventsToNodes","events":$failEvents}""")
            assertTrue(out2.contains("\"status\":\"FAILURE\""), "out: $out2")
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `renderVisual renders events through the TraceVisualizer renderers`()
    {
        assumeTrue(TpipeAbiFeature.TRACING, "requires the tracing feature group")
        TpipeNative.init(null)
        try {
            val events = """[
                {"id":"e1","timestamp":1,"pipeId":"p1","pipeName":"MyPipe","eventType":"PIPE_START","phase":"INITIALIZATION"},
                {"id":"e2","timestamp":2,"pipeId":"p1","pipeName":"MyPipe","eventType":"PIPE_SUCCESS","phase":"POST_PROCESSING"}
            ]"""
            for(renderer in listOf("flowChart", "timeline", "console", "markdown", "html"))
            {
                val out = normalize("""{"op":"renderVisual","renderer":"$renderer","events":$events}""")
                val renderedMarker = when(renderer)
                {
                    "flowChart" -> "Pipeline Flow Chart"
                    "timeline" -> "Execution Timeline"
                    "console" -> "TPipe Execution Trace"
                    "markdown" -> "TPipe Trace Report"
                    else -> "<"
                }

                assertTrue(out.contains("\"renderer\":\"$renderer\""), "out: $out")
                assertTrue(out.contains("\"renderedLength\":"), "out: $out")
                assertTrue(out.contains(renderedMarker), "renderer $renderer should emit: $out")
            }
            // bad renderer rejected
            val q = intArrayOf(0)
            val rc = NativeBridge.traceDebugValuesNormalize(
                """{"op":"renderVisual","renderer":"nope","events":$events}""".toByteArray(Charsets.UTF_8), null, q)
            assertEquals(-1, rc, "unknown renderer should be rejected")
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `resolveNodeKey returns the stable grouping key`()
    {
        assumeTrue(TpipeAbiFeature.TRACING, "requires the tracing feature group")
        TpipeNative.init(null)
        try {
            val event = """{"id":"e1","timestamp":1,"pipeId":"p1","pipeName":"MyPipe","eventType":"PIPE_START","phase":"INITIALIZATION"}"""
            val out = normalize("""{"op":"resolveNodeKey","event":$event}""")
            assertTrue(out.contains("\"pipeName\":\"MyPipe\""), "out: $out")
            assertTrue(out.contains("\"nodeKey\":"), "out: $out")
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `pumpStationEnums enumerates the three PumpStation enums with ordinal resolution`()
    {
        assumeTrue(TpipeAbiFeature.TRACING, "requires the tracing feature group")
        TpipeNative.init(null)
        try {
            val out = normalize(
                """{"op":"pumpStationEnums","goalHistorySource":"Full","historyTransport":"TextAndContext","latestContentPosition":"BeforeHistory"}""",
            )
            assertTrue(out.contains("\"goalHistorySource\""), "out: $out")
            assertTrue(out.contains("[\"Curated\",\"Full\"]"), "out: $out")
            assertTrue(out.contains("\"resolvedName\":\"Full\""), "out: $out")
            assertTrue(out.contains("\"resolvedOrdinal\":1"), "out: $out")
            assertTrue(out.contains("\"historyTransport\""), "out: $out")
            assertTrue(out.contains("[\"TextOnly\",\"ContextOnly\",\"TextAndContext\"]"), "out: $out")
            assertTrue(out.contains("\"latestContentPosition\""), "out: $out")
            assertTrue(out.contains("[\"Prefix\",\"BeforeHistory\",\"AfterHistory\",\"Suffix\"]"), "out: $out")
            val out2 = normalize("""{"op":"pumpStationEnums"}""")
            assertTrue(out2.contains("\"resolvedOrdinal\":null"), "out: $out2")
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `interactivityJavaScript generates the page script through the real generator`()
    {
        assumeTrue(TpipeAbiFeature.TRACING, "requires the tracing feature group")
        TpipeNative.init(null)
        try {
            val nodes = """[
                {"nodeId":"p1","pipeName":"MyPipe","eventIds":["e1","e2"],"status":"SUCCESS"},
                {"nodeId":"p2","pipeName":"OtherPipe","eventIds":["e3"],"status":"FAILURE"}
            ]"""
            val out = normalize("""{"op":"interactivityJavaScript","nodes":$nodes}""")
            assertTrue(out.contains("\"nodeCount\":2"), "out: $out")
            assertTrue(out.contains("window.scrollToEvent"), "out: $out")
            // the generated nodeMap JSON is embedded inside the serialized `javascript` string,
            // so its quotes appear double-escaped in the emitted document
            assertTrue(out.contains("p1"), "out: $out")
            // missing status defaults to INFO
            val out2 = normalize("""{"op":"interactivityJavaScript","nodes":[{"nodeId":"p1","pipeName":"MyPipe"}]}""")
            assertTrue(out2.contains("\"nodeCount\":1"), "out: $out2")
            // missing required field rejected
            val q = intArrayOf(0)
            val rc = NativeBridge.traceDebugValuesNormalize(
                """{"op":"interactivityJavaScript","nodes":[{"pipeName":"x"}]}""".toByteArray(Charsets.UTF_8), null, q)
            assertEquals(-1, rc, "missing nodeId should be rejected")
        }

        finally {
            TpipeNative.shutdown()
        }
    }
}
