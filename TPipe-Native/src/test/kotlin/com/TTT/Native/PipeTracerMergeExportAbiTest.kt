package com.TTT.Native

import com.TTT.Debug.TraceFormat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

class PipeTracerMergeExportAbiTest
{
    private val ev1 = """{"id":"m1","timestamp":1,"pipeId":"p","pipeName":"P","eventType":"PIPE_START","phase":"INITIALIZATION"}"""
    private val ev2 = """{"id":"m2","timestamp":2,"pipeId":"p","pipeName":"P","eventType":"PIPE_SUCCESS","phase":"POST_PROCESSING"}"""

    @Test
    fun `mergeTrace appends to an existing trace stream`()
    {
        assumeTrue(TpipeAbiFeature.TRACING, "requires the tracing feature group")
        TpipeNative.init(null)
        try {
            val id = "merge-pipe-1".toByteArray(Charsets.UTF_8)
            val e1 = ev1.toByteArray(Charsets.UTF_8)
            // mergeTrace/replaceTrace take a JSON *array* of events.
            val e2 = ("[$ev2]").toByteArray(Charsets.UTF_8)
            // PipeTracer addEvent/startTrace no-op until the tracer is globally enabled.
            assertEquals(0, NativeBridge.pipeTracerEnable())
            assertEquals(0, NativeBridge.pipeTracerAddEventJson(id, e1))
            assertEquals(1, NativeBridge.pipeTracerGetTraceEventCount(id), "one event after addEvent")
            assertEquals(0, NativeBridge.pipeTracerMergeTraceJson(id, e2))
            assertEquals(2, NativeBridge.pipeTracerGetTraceEventCount(id), "two events after mergeTrace")
            assertEquals(0, NativeBridge.pipeTracerClearTrace(id))
            assertEquals(0, NativeBridge.pipeTracerGetTraceEventCount(id), "cleared")
            assertEquals(0, NativeBridge.pipeTracerDisable())
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `mergeTrace rejects an invalid events array`()
    {
        assumeTrue(TpipeAbiFeature.TRACING, "requires the tracing feature group")
        TpipeNative.init(null)
        try {
            val id = "merge-pipe-bad".toByteArray(Charsets.UTF_8)
            assertEquals(-5, NativeBridge.pipeTracerMergeTraceJson(id, "not-json".toByteArray(Charsets.UTF_8)))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    private fun export(id: String, format: TraceFormat): String
    {
        val query = intArrayOf(0)
        assertEquals(0, NativeBridge.pipeTracerExportTrace(id.toByteArray(Charsets.UTF_8), format.ordinal, null, query))
        val buf = ByteArray(query[0])
        val size = intArrayOf(query[0])
        assertEquals(0, NativeBridge.pipeTracerExportTrace(id.toByteArray(Charsets.UTF_8), format.ordinal, buf, size))
        return buf.copyOf(size[0]).toString(Charsets.UTF_8)
    }

    @Test
    fun `exportTrace renders all four trace formats through the real exporter`()
    {
        assumeTrue(TpipeAbiFeature.TRACING, "requires the tracing feature group")
        TpipeNative.init(null)
        try {
            val id = "export-pipe-1"
            val bytes = id.toByteArray(Charsets.UTF_8)
            assertEquals(0, NativeBridge.pipeTracerEnable())
            assertEquals(0, NativeBridge.pipeTracerAddEventJson(bytes, ev1.toByteArray(Charsets.UTF_8)))
            assertEquals(0, NativeBridge.pipeTracerAddEventJson(bytes, ev2.toByteArray(Charsets.UTF_8)))
            val json = export(id, TraceFormat.JSON)
            assertTrue(json.contains("PIPE_START"), "json export: $json")
            val html = export(id, TraceFormat.HTML)
            assertTrue(html.contains("<"), "html export: ${html.take(80)}")
            val md = export(id, TraceFormat.MARKDOWN)
            assertTrue(md.contains("PIPE_START") || md.contains("|"), "markdown export: ${md.take(120)}")
            val console = export(id, TraceFormat.CONSOLE)
            assertTrue(console.contains("PIPE_START") || console.contains("P"), "console export: ${console.take(120)}")
            assertEquals(-5, NativeBridge.pipeTracerExportTrace(bytes, 99, null, intArrayOf(0)), "unknown format ordinal rejected")
        }

        finally {
            TpipeNative.shutdown()
        }
    }
}
