package com.TTT.Pipeline

import com.TTT.Pipe.BinaryContent
import com.TTT.Pipe.MultimodalContent
import com.TTT.PipeContextProtocol.FunctionRegistry
import com.TTT.PipeContextProtocol.PcPRequest
import com.TTT.PipeContextProtocol.TPipeContextOptions
import com.TTT.Util.extractJson
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PathObjectNativeOutputParityTest
{
    private val structuredOutput = MultimodalContent(text = "structured path result").apply {
        addBinary(byteArrayOf(0, 1, 0x7f, 0xff.toByte()), "application/octet-stream", "result.bin")
        metadata["origin"] = "native function"
        terminatePipeline = true
        interuptPipeline = true
        repeatPipe = true
        passPipeline = true
    }

    fun returnStructuredOutput(): MultimodalContent = structuredOutput

    @Test
    fun stationAwareExecutePreservesNativePcpOutputAndToolsRequest()
    {
        runBlocking {
            FunctionRegistry.clear()
            try
            {
                val path = configuredPath()
                val request = pcpRequest()
                val input = MultimodalContent().apply { tools = request }
                var captured: MultimodalContent? = null
                path.setOutputCaptureFunction { captured = it }

                val result = path.execute(input, PumpStation(), null, "")

                assertStructuredResult(result, captured)
            }

            finally
            {
                FunctionRegistry.clear()
            }
        }
    }

    @Test
    fun stationAwareExecuteAcceptsCommittedMainTextRequestWithoutReplacingToolsRoute()
    {
        runBlocking {
            FunctionRegistry.clear()
            try
            {
                val path = configuredPath()
                val input = textEncodedRequest()
                val parsed = assertNotNull(extractJson<PcPRequest>(input.text), "Could not parse serialized PCP request: ${input.text}")
                assertEquals(FUNCTION_NAME, parsed.tPipeContextOptions.functionName, input.text)
                assertEquals(FUNCTION_NAME, path.pcpSchema!!.tpipeOptions.single().functionName)
                var captured: MultimodalContent? = null
                path.setOutputCaptureFunction { captured = it }

                val result = path.execute(input, PumpStation(), null, "")

                assertStructuredResult(result, captured)
            }

            finally
            {
                FunctionRegistry.clear()
            }
        }
    }

    @Test
    fun executeLocalRunsPcpAndPreservesNativeStructuredOutput()
    {
        runBlocking {
            FunctionRegistry.clear()
            try
            {
                val path = configuredPath()
                val input = textEncodedRequest()
                val parsed = assertNotNull(extractJson<PcPRequest>(input.text), "Could not parse serialized PCP request: ${input.text}")
                assertEquals(FUNCTION_NAME, parsed.tPipeContextOptions.functionName, input.text)
                assertEquals(FUNCTION_NAME, path.pcpSchema!!.tpipeOptions.single().functionName)
                var captured: MultimodalContent? = null
                path.setOutputCaptureFunction { captured = it }

                val result = path.executeLocal(input)

                assertStructuredResult(result, captured)
            }

            finally
            {
                FunctionRegistry.clear()
            }
        }
    }

    @Test
    fun executeLocalRetainsInheritedPassThroughWhenNoMechanismIsConfigured()
    {
        runBlocking {
            val input = MultimodalContent(text = "legacy pass-through")
            val path = PathObject()
            var captured: MultimodalContent? = null
            path.setOutputCaptureFunction { captured = it }

            var threw = false
            try
            {
                path.executeLocal(input)
            }

            catch(_: IllegalStateException)
            {
                threw = true
            }

            assertTrue(threw, "Standalone PathObject.executeLocal() without mechanisms throws IllegalStateException")
            assertNull(captured, "Failing standalone executeLocal did not invoke PathObject output capture")
        }
    }

    @Test
    fun executeLocalDoesNotMaskFailureFromConfiguredPcpCall()
    {
        runBlocking {
            FunctionRegistry.clear()
            try
            {
                val missingFunction = "unregisteredStructuredOutput"
                val path = PathObject().apply {
                    pathName = "configured-but-failing"
                    pcpSchema = com.TTT.PipeContextProtocol.PcpContext().apply {
                        addTPipeOption(TPipeContextOptions().apply { functionName = missingFunction })
                    }
                }

                val input = MultimodalContent(
                    text = """{"tPipeContextOptions":{"functionName":"$missingFunction"}}"""
                )

                val error = assertFailsWith<IllegalStateException> {
                    path.executeLocal(input)
                }

                assertTrue(error.message.orEmpty().contains("no standalone execution mechanism"))
            }

            finally
            {
                FunctionRegistry.clear()
            }
        }
    }

    private fun configuredPath(): PathObject = PathObject().apply {
        pathName = "structured-output"
        bindFunction(FUNCTION_NAME, ::returnStructuredOutput)
    }

    private fun pcpRequest() = PcPRequest(
        tPipeContextOptions = TPipeContextOptions().apply { functionName = FUNCTION_NAME }
    )

    private fun textEncodedRequest() = MultimodalContent(
        text = """{"tPipeContextOptions":{"functionName":"$FUNCTION_NAME"}}"""
    )

    private fun assertStructuredResult(result: MultimodalContent, captured: MultimodalContent?)
    {
        assertSame(structuredOutput, result, "PCP should return the original in-process content object")
        assertSame(result, captured, "Path output capture should observe the unflattened result")
        assertEquals("structured path result", result.text)
        assertEquals("native function", result.metadata["origin"])
        assertTrue(result.metadata["pcpOutput"] is String)
        assertTrue((result.metadata["pcpOutput"] as String).isNotEmpty())
        assertEquals(true, result.terminatePipeline)
        assertEquals(true, result.interuptPipeline)
        assertEquals(true, result.repeatPipe)
        assertEquals(true, result.passPipeline)

        val binary = assertIs<BinaryContent.Bytes>(result.binaryContent.single())
        assertEquals("application/octet-stream", binary.mimeType)
        assertEquals("result.bin", binary.filename)
        assertContentEquals(byteArrayOf(0, 1, 0x7f, 0xff.toByte()), binary.data)
        assertNotNull(result.context)
    }

    private companion object
    {
        const val FUNCTION_NAME = "returnStructuredOutput"
    }
}
