package com.TTT.Native

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import com.TTT.Pipeline.Pipeline

class ConnectorPathHandleAbiTest
{
    @Test
    fun `cloning a connector lookup gives the clone independent pipeline cleanup`()
    {
        assertTrue(TpipeNative.init(null))

        var connector = TpipeHandle.NULL
        var sourcePipeline = TpipeHandle.NULL
        var key = TpipeHandle.NULL
        var lookupPipeline = TpipeHandle.NULL
        var clonedPipelineHandle = TpipeHandle.NULL
        var clonedPipelineObserver = TpipeHandle.NULL

        try {
            connector = NativeBridge.createConnector()
            sourcePipeline = NativeBridge.createPipeline()
            key = NativeBridge.createContent()
            assertEquals(0, NativeBridge.contentSetText(key, "clone ownership key"))
            assertEquals(0, NativeBridge.connectorAddPathHandle(connector, key.raw, sourcePipeline))

            lookupPipeline = NativeBridge.connectorGetPathHandle(connector, key.raw)
            assertFalse(lookupPipeline.isNull)
            clonedPipelineHandle = NativeBridge.utilityCloneHandle(lookupPipeline)
            assertFalse(clonedPipelineHandle.isNull)

            val sourceTarget = HandleRegistry.lookup(sourcePipeline)?.target
            val clonedTarget = HandleRegistry.lookup(clonedPipelineHandle)?.target as Pipeline
            assertNotSame(sourceTarget, clonedTarget)
            clonedPipelineObserver = HandleRegistry.allocate(HandleKind.PIPELINE, clonedTarget)
            assertFalse(clonedPipelineObserver.isNull)

            val clonedResult = "cloned pipeline runtime state"
            val resultSize = intArrayOf(0)
            assertEquals(
                0,
                NativeBridge.pipelineExecuteText(
                    clonedPipelineHandle,
                    clonedResult.toByteArray(Charsets.UTF_8),
                    null,
                    resultSize,
                ),
            )
            assertPipelineResult(clonedPipelineObserver, clonedResult)
            assertEquals(
                0,
                NativeBridge.pipelineSetPipelineCompletionCallbackToken(clonedPipelineHandle, 0xCAFE),
            )

            assertEquals(0, NativeBridge.releasePipeline(clonedPipelineHandle))
            clonedPipelineHandle = TpipeHandle.NULL
            assertPipelineResult(clonedPipelineObserver, "")
            assertEquals(0, NativeBridge.pipelineExecuteWithPipelineCompletionCallback(clonedPipelineObserver))
        }

        finally {
            if(!clonedPipelineHandle.isNull) NativeBridge.releasePipeline(clonedPipelineHandle)
            if(!clonedPipelineObserver.isNull) NativeBridge.releasePipeline(clonedPipelineObserver)
            if(!lookupPipeline.isNull) NativeBridge.releasePipeline(lookupPipeline)
            if(!key.isNull) NativeBridge.releaseContent(key)
            if(!sourcePipeline.isNull) NativeBridge.releasePipeline(sourcePipeline)
            if(!connector.isNull) NativeBridge.releaseConnector(connector)
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `connector add get default and execute preserve arbitrary handle-backed path keys`()
    {
        assertTrue(TpipeNative.init(null))

        var connector = TpipeHandle.NULL
        var pipeline = TpipeHandle.NULL
        var key = TpipeHandle.NULL
        var input = TpipeHandle.NULL
        var wrongPipelineKind = TpipeHandle.NULL
        var lookupPipeline = TpipeHandle.NULL
        var result = TpipeHandle.NULL

        try {
            connector = NativeBridge.createConnector()
            pipeline = NativeBridge.createPipeline()
            key = NativeBridge.createContent()
            input = NativeBridge.createContent()
            wrongPipelineKind = NativeBridge.createContent()
            assertEquals(0, NativeBridge.contentSetText(key, "handle-backed branch key"))

            assertFalse(connector.isNull)
            assertFalse(pipeline.isNull)
            assertFalse(key.isNull)
            assertFalse(input.isNull)
            assertFalse(wrongPipelineKind.isNull)
            assertEquals(0, NativeBridge.contentSetText(input, "handle-key input"))

            assertEquals(0, NativeBridge.connectorAddPathHandle(connector, key.raw, pipeline))
            assertEquals(0, NativeBridge.connectorAdd(connector, "legacy-string", pipeline))

            val expectedPipelineResult = "pipeline result survives connector lookup release"
            val executionSize = intArrayOf(0)
            assertEquals(
                0,
                NativeBridge.pipelineExecuteText(
                    pipeline,
                    expectedPipelineResult.toByteArray(Charsets.UTF_8),
                    null,
                    executionSize,
                ),
            )
            assertEquals(expectedPipelineResult.length + 1, executionSize[0])

            lookupPipeline = NativeBridge.connectorGetPathHandle(connector, key.raw)
            assertFalse(lookupPipeline.isNull)
            assertNotEquals(pipeline.raw, lookupPipeline.raw)
            assertEquals(HandleKind.PIPELINE, HandleRegistry.lookup(lookupPipeline)?.kind)
            assertSame(
                HandleRegistry.lookup(pipeline)?.target,
                HandleRegistry.lookup(lookupPipeline)?.target,
            )
            assertEquals(0, NativeBridge.connectorSetDefaultPathHandle(connector, key.raw))
            assertEquals(0, NativeBridge.releasePipeline(lookupPipeline))
            lookupPipeline = TpipeHandle.NULL
            assertPipelineResult(pipeline, expectedPipelineResult)

            val legacyLookup = NativeBridge.connectorGet(connector, "legacy-string")
            assertFalse(legacyLookup.isNull)
            assertEquals(0, NativeBridge.releasePipeline(legacyLookup))
            assertPipelineResult(pipeline, expectedPipelineResult)

            result = NativeBridge.connectorExecutePathHandle(connector, key, input)
            assertFalse(result.isNull, TpipeNative.lastErrorJson())
            assertEquals("handle-key input", readText(result))
            assertEquals("handle-key input", readText(input))

            val missingKey = NativeBridge.createContent()
            try {
                assertEquals(0, NativeBridge.contentSetText(missingKey, "different branch key"))
                assertTrue(NativeBridge.connectorGetPathHandle(connector, missingKey.raw).isNull)
                assertEquals(-2, NativeBridge.connectorAddPathHandle(connector, 0L, pipeline))
                assertEquals(-2, NativeBridge.connectorSetDefaultPathHandle(connector, 0L))
                assertEquals(0, NativeBridge.connectorGetPathHandle(connector, 0L).raw)
                assertEquals(-2, NativeBridge.connectorAddPathHandle(connector, key.raw, wrongPipelineKind))
                assertEquals(-2, NativeBridge.connectorAddPathHandle(TpipeHandle.NULL, key.raw, pipeline))
                assertTrue(NativeBridge.connectorGetPathHandle(TpipeHandle.NULL, key.raw).isNull)
                assertEquals(-2, NativeBridge.connectorSetDefaultPathHandle(TpipeHandle.NULL, key.raw))
            }

            finally {
                NativeBridge.releaseContent(missingKey)
            }
        }

        finally {
            if(!result.isNull) NativeBridge.releaseContent(result)
            if(!lookupPipeline.isNull) NativeBridge.releasePipeline(lookupPipeline)
            if(!wrongPipelineKind.isNull) NativeBridge.releaseContent(wrongPipelineKind)
            if(!input.isNull) NativeBridge.releaseContent(input)
            if(!key.isNull) NativeBridge.releaseContent(key)
            if(!pipeline.isNull) NativeBridge.releasePipeline(pipeline)
            if(!connector.isNull) NativeBridge.releaseConnector(connector)
            TpipeNative.shutdown()
        }
    }

    private fun readText(handle: TpipeHandle): String
    {
        val size = intArrayOf(0)
        assertEquals(0, NativeBridge.contentGetText(handle, null, size))
        val buffer = ByteArray(size[0])
        assertEquals(0, NativeBridge.contentGetText(handle, buffer, size))
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    private fun assertPipelineResult(handle: TpipeHandle, expected: String)
    {
        val size = intArrayOf(0)
        assertEquals(0, NativeBridge.pipelineGetResultText(handle, null, size))
        val buffer = ByteArray(size[0])
        assertEquals(0, NativeBridge.pipelineGetResultText(handle, buffer, size))
        assertEquals(expected, String(buffer, 0, size[0] - 1, Charsets.UTF_8))
    }
}
