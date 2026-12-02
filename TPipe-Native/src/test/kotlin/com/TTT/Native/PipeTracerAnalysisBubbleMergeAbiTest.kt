package com.TTT.Native

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

class PipeTracerAnalysisBubbleMergeAbiTest
{
    private val id = "analysis-pipe".toByteArray(Charsets.UTF_8)

    @Test
    fun `getFailureAnalysis returns a FailureAnalysis handle driving the field accessors`()
    {
        assumeTrue(TpipeAbiFeature.TRACING, "requires the tracing feature group")
        TpipeNative.init(null)
        try {
            assertEquals(0, NativeBridge.pipeTracerEnable())
            val failJson = """{"id":"f1","timestamp":1,"pipeId":"p","pipeName":"FailingPipe","eventType":"PIPE_FAILURE","phase":"EXECUTION"}"""
            assertEquals(0, NativeBridge.pipeTracerAddEventJson(id, failJson.toByteArray(Charsets.UTF_8)))

            val handle = NativeBridge.pipeTracerGetFailureAnalysis(id)
            assertFalse(handle.isNull, "failure analysis handle should be allocated")

            // Two-phase read of the failureReason through the established accessor.
            val size = intArrayOf(0)
            val rc = NativeBridge.failureAnalysisGetFailureReason(handle, null, size)
            assertTrue(rc in listOf(0, -4), "reason size query returned $rc")
            val buf = ByteArray(size[0])
            val read = intArrayOf(size[0])
            assertEquals(0, NativeBridge.failureAnalysisGetFailureReason(handle, buf, read), "reason read")
            val reason = buf.copyOf(read[0]).toString(Charsets.UTF_8)
            assertTrue(reason.isNotEmpty(), "failureReason should be non-empty, got: $reason")

            // lastSuccessfulPipe accessor (null for a trace with no PIPE_SUCCESS).
            val lsSize = intArrayOf(0)
            NativeBridge.failureAnalysisGetLastSuccessfulPipe(handle, null, lsSize)
            val lsBuf = ByteArray(lsSize[0])
            assertEquals(0, NativeBridge.failureAnalysisGetLastSuccessfulPipe(handle, lsBuf, intArrayOf(lsSize[0])))
            val lastSuccess = lsBuf.copyOf(lsSize[0]).toString(Charsets.UTF_8).trimEnd('\u0000')
            assertTrue(lastSuccess in listOf("null", ""), "lastSuccess should be null, was: $lastSuccess")

            assertEquals(0, NativeBridge.failureAnalysisRelease(handle))
            assertEquals(0, NativeBridge.pipeTracerDisable())
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `bubbleMerge accepts a container handle array without throwing`()
    {
        assumeTrue(TpipeAbiFeature.TRACING, "requires the tracing feature group")
        TpipeNative.init(null)
        try {
            val parent = NativeBridge.createPipeline()
            val child = NativeBridge.createPipeline()
            assertFalse(parent.isNull, "parent pipeline handle")
            assertFalse(child.isNull, "child pipeline handle")
            try {
                // Seed distinct PipeTracer streams so the faithful bubbleMerge has
                // real streams to bubble; containers whose trace id has no stream
                // are skipped by the implementation (vararg path still executes).
                val pTraceId = "bubble-parent-stream".toByteArray(Charsets.UTF_8)
                val cTraceId = "bubble-child-stream".toByteArray(Charsets.UTF_8)
                assertEquals(0, NativeBridge.pipeTracerEnable())
                assertEquals(0, NativeBridge.pipeTracerStartTrace(pTraceId))
                assertEquals(0, NativeBridge.pipeTracerStartTrace(cTraceId))
                val cEvent = """{"id":"bc1","timestamp":1,"pipeId":"c","pipeName":"ChildPipe","eventType":"PIPE_START","phase":"INITIALIZATION"}"""
                assertEquals(0, NativeBridge.pipeTracerAddEventJson(cTraceId, cEvent.toByteArray(Charsets.UTF_8)))

                // Drive the real TraceStreamMerger.bubbleMerge over [parent, child]
                // container handles.
                val handlesJson = """[${parent.raw},${child.raw}]"""
                assertEquals(0, NativeBridge.traceStreamBubbleMerge(handlesJson.toByteArray(Charsets.UTF_8)))

                // Empty / short arrays take the real no-op branch.
                assertEquals(0, NativeBridge.traceStreamBubbleMerge("[]".toByteArray(Charsets.UTF_8)))
                assertEquals(0, NativeBridge.traceStreamBubbleMerge("[${parent.raw}]".toByteArray(Charsets.UTF_8)))

                assertEquals(0, NativeBridge.pipeTracerDisable())
            }

            finally {
                if(!parent.isNull) NativeBridge.releasePipeline(parent)
                if(!child.isNull) NativeBridge.releasePipeline(child)
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `bubbleMerge rejects a non-JSON handles array`()
    {
        assumeTrue(TpipeAbiFeature.TRACING, "requires the tracing feature group")
        TpipeNative.init(null)
        try {
            assertEquals(-5, NativeBridge.traceStreamBubbleMerge("not-json".toByteArray(Charsets.UTF_8)))
        }

        finally {
            TpipeNative.shutdown()
        }
    }
}
