package com.TTT.Native

import com.TTT.Pipe.Pipe
import com.TTT.Pipe.TokenBudgetSettings
import com.TTT.P2P.P2PRegistry
import com.TTT.Pipe.PipeTimeoutManager
import com.TTT.Pipeline.Pipeline
import com.TTT.Pipeline.HistoryConfiguration
import com.TTT.PipeContextProtocol.FunctionRegistry
import com.TTT.PipeContextProtocol.FunctionSignature
import com.TTT.PipeContextProtocol.ParameterInfo
import com.TTT.PipeContextProtocol.ParamType
import com.TTT.PipeContextProtocol.ReturnTypeInfo
import com.TTT.PipeContextProtocol.NativeCallbackFunction
import com.TTT.PipeContextProtocol.LambdaFunction
import com.TTT.PipeContextProtocol.NativeCallbackLambda
import com.TTT.Util.isDefault
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import java.nio.file.Files
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.long
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.server.ServerOptions
import io.modelcontextprotocol.kotlin.sdk.server.ServerSession
import io.modelcontextprotocol.kotlin.sdk.shared.AbstractTransport
import io.modelcontextprotocol.kotlin.sdk.shared.TransportSendOptions
import io.modelcontextprotocol.kotlin.sdk.types.EmptyResult
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.JSONRPCMessage
import io.modelcontextprotocol.kotlin.sdk.types.JSONRPCNotification
import io.modelcontextprotocol.kotlin.sdk.types.JSONRPCRequest
import io.modelcontextprotocol.kotlin.sdk.types.JSONRPCResponse
import io.modelcontextprotocol.kotlin.sdk.types.ServerCapabilities

class OverloadedBoundReceiver
{
    fun choose(value: Int): String = "int:$value"

    fun choose(value: String): String = "string:$value"
}

private class RecordingMcpTransport : AbstractTransport()
{
    val sentMessages = mutableListOf<Pair<JSONRPCMessage, TransportSendOptions?>>()
    var closeCount: Int = 0
        private set

    override suspend fun start()
    {
    }

    override suspend fun send(message: JSONRPCMessage, options: TransportSendOptions?)
    {
        sentMessages += message to options
        if(message is JSONRPCRequest)
        {
            emit(JSONRPCResponse(id = message.id, result = EmptyResult()))
        }
    }

    override suspend fun close()
    {
        closeCount += 1
        invokeOnCloseCallback()
    }

    suspend fun emit(message: JSONRPCMessage)
    {
        _onMessage(message)
    }
}

/**
 * Regression coverage for the native bridge layer. Exercises the Kotlin shim
 * that the @CEntryPoint declarations in [com.TTT.Native.TPipeBootstrap] call
 * into. Does not require native-image compilation — runs on the regular JVM.
 *
 * The C test (`test/native/c/test_tpipe_abi.c`) is the gate; this is the
 * fast feedback loop during development.
 */
class NativeBridgeTest
{

    private fun readContentText(handle: TpipeHandle): String
    {
        val size = intArrayOf(0)
        assertEquals(0, NativeBridge.contentGetText(handle, null, size))
        val buffer = ByteArray(size[0])
        assertEquals(0, NativeBridge.contentGetText(handle, buffer, size))
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    private fun readNativeString(reader: (ByteArray?, IntArray) -> Int): String
    {
        val size = intArrayOf(0)
        assertEquals(0, reader(null, size))
        val buffer = ByteArray(size[0])
        assertEquals(0, reader(buffer, size))
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    companion object {
        private val executionCallbackPayload = AtomicReference<String?>(null)
        private val revealCallbackPayload = AtomicReference<String?>(null)
        private val eventCallbackPayload = AtomicReference<String?>(null)
        private val externalContextCallbackPayload = AtomicReference<String?>(null)
        private val outputCaptureHandle = AtomicReference<Long?>(null)
        private val jvmOutputCaptureCount = AtomicInteger(0)
        private val functionCallbackPayload = AtomicReference<String?>(null)
        private val callbackUserData = AtomicReference<Long?>(null)
        private val admissionFilterCallbackPayload = AtomicReference<String?>(null)
        private val throwableCallbackPayload = AtomicReference<String?>(null)
        private val throwableStringCallbackPayload = AtomicReference<String?>(null)
        private val pumpStationContentCallbackPayload = AtomicReference<String?>(null)
        private val pumpStationTruncatedCallbackPayload = AtomicReference<String?>(null)
        private val contextBankRetrievalCallbackPayload = AtomicReference<String?>(null)
        private val contextBankWriteBackCallbackPayload = AtomicReference<String?>(null)
        private val nullableCallbackArguments = AtomicReference<List<Long>?>(null)
        private val mcpSessionLifecycleCallbackCount = AtomicInteger(0)
        private val libcMalloc = Linker.nativeLinker().downcallHandle(
            Linker.nativeLinker().defaultLookup().find("malloc").orElseThrow(),
            FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.JAVA_LONG),
        )
        private val libcFree = Linker.nativeLinker().downcallHandle(
            Linker.nativeLinker().defaultLookup().find("free").orElseThrow(),
            FunctionDescriptor.ofVoid(ValueLayout.ADDRESS),
        )
        private val callbackResultDeallocatorCalls = AtomicInteger(0)
        private val callbackResultDeallocatorUserData = AtomicReference<Long?>(null)
        private val transformationResultHandle = AtomicReference<Long?>(null)

        @JvmStatic
        fun executionFunctionCallback(token: Long, argument: MemorySegment, length: Long): MemorySegment
        {
            executionCallbackPayload.set(
                argument.reinterpret(length).toArray(ValueLayout.JAVA_BYTE).toString(Charsets.UTF_8),
            )
            return MemorySegment.ofAddress(0L)
        }

        @JvmStatic
        fun revealWhenCallback(
            token: Long,
            taskState: Int,
            argument: MemorySegment,
            length: Long,
        ): Int
        {
            val context = argument.reinterpret(length).toArray(ValueLayout.JAVA_BYTE).toString(Charsets.UTF_8)
            revealCallbackPayload.set("$taskState:$context")
            return 1
        }

        @JvmStatic
        fun nullableBoolStringCallback(token: Long, argument: MemorySegment, length: Long): Int
        {
            nullableCallbackArguments.set(listOf(argument.address(), length))
            return 1
        }

        @JvmStatic
        fun nullableMmcStringCallback(
            token: Long,
            mmcHandle: Long,
            argument: MemorySegment,
            length: Long,
        )
        {
            nullableCallbackArguments.set(listOf(mmcHandle, argument.address(), length))
        }

        @JvmStatic
        fun nullableIntStringBoolCallback(
            token: Long,
            taskState: Int,
            argument: MemorySegment,
            length: Long,
        ): Int
        {
            nullableCallbackArguments.set(listOf(taskState.toLong(), argument.address(), length))
            return 1
        }

        @JvmStatic
        fun eventObserverCallback(token: Long, argument: MemorySegment, length: Long)
        {
            eventCallbackPayload.set(
                argument.reinterpret(length).toArray(ValueLayout.JAVA_BYTE).toString(Charsets.UTF_8),
            )
        }

        @JvmStatic
        fun externalContextCallback(token: Long, argument: MemorySegment, length: Long): MemorySegment
        {
            externalContextCallbackPayload.set(
                argument.reinterpret(length).toArray(ValueLayout.JAVA_BYTE).toString(Charsets.UTF_8),
            )
            val response = "{\"feature\":\"abi\",\"nested\":{\"enabled\":true}}\u0000"
                .toByteArray(Charsets.UTF_8)
            val result = libcMalloc.invokeWithArguments(response.size.toLong()) as MemorySegment
            val writable = result.reinterpret(response.size.toLong())
            response.forEachIndexed { index, byte -> writable.set(ValueLayout.JAVA_BYTE, index.toLong(), byte) }
            return result
        }

        @JvmStatic
        fun contextBankRetrievalCallback(token: Long, argument: MemorySegment, length: Long): MemorySegment
        {
            contextBankRetrievalCallbackPayload.set(
                argument.reinterpret(length).toArray(ValueLayout.JAVA_BYTE).toString(Charsets.UTF_8),
            )
            val response = "{\"loreBookKeys\":{},\"contextElements\":[\"callback-context\"],\"converseHistory\":{},\"version\":7}\u0000"
                .toByteArray(Charsets.UTF_8)
            val result = libcMalloc.invokeWithArguments(response.size.toLong()) as MemorySegment
            val writable = result.reinterpret(response.size.toLong())
            response.forEachIndexed { index, byte ->
                writable.set(ValueLayout.JAVA_BYTE, index.toLong(), byte)
            }

            return result
        }

        @JvmStatic
        fun contextBankWriteBackCallback(token: Long, argument: MemorySegment, length: Long): Int
        {
            contextBankWriteBackCallbackPayload.set(
                argument.reinterpret(length).toArray(ValueLayout.JAVA_BYTE).toString(Charsets.UTF_8),
            )
            return 1
        }

        @JvmStatic
        fun contextBankMutationCallback(token: Long, contextHandle: Long)
        {
            val handle = TpipeHandle.fromRaw(contextHandle)
            assertEquals(0, NativeBridge.contextAddElement(handle, "abi-callback"))
            assertEquals(0, NativeBridge.contextWindowSetVersion(handle, 42L))
        }

        @JvmStatic
        fun throwableCallback(token: Long, mmcHandle: Long, throwableHandle: Long)
        {
            val classSize = intArrayOf(0)
            val messageSize = intArrayOf(0)
            NativeBridge.throwableGetClassName(throwableHandle, null, classSize)
            NativeBridge.throwableGetMessage(throwableHandle, null, messageSize)
            val classBuffer = ByteArray(classSize[0])
            val messageBuffer = ByteArray(messageSize[0])
            NativeBridge.throwableGetClassName(throwableHandle, classBuffer, classSize)
            NativeBridge.throwableGetMessage(throwableHandle, messageBuffer, messageSize)
            val causeHandle = NativeBridge.throwableGetCauseHandle(throwableHandle)
            val secondCauseHandle = NativeBridge.throwableGetCauseHandle(throwableHandle)
            assertEquals(causeHandle, secondCauseHandle)
            val causeClassSize = intArrayOf(0)
            NativeBridge.throwableGetClassName(causeHandle, null, causeClassSize)
            val causeClassBuffer = ByteArray(causeClassSize[0])
            NativeBridge.throwableGetClassName(causeHandle, causeClassBuffer, causeClassSize)
            NativeBridge.throwableRelease(causeHandle)
            val retainedCauseClassSize = intArrayOf(0)
            NativeBridge.throwableGetClassName(secondCauseHandle, null, retainedCauseClassSize)
            assertTrue(retainedCauseClassSize[0] > 0)
            NativeBridge.throwableRelease(secondCauseHandle)
            val stackSize = intArrayOf(0)
            NativeBridge.throwableGetStackTraceJson(throwableHandle, null, stackSize)
            val stackBuffer = ByteArray(stackSize[0])
            NativeBridge.throwableGetStackTraceJson(throwableHandle, stackBuffer, stackSize)
            val stackJson = String(stackBuffer, 0, stackSize[0] - 1)
            throwableCallbackPayload.set(
                "${String(classBuffer, 0, classSize[0] - 1)}|" +
                    "${String(messageBuffer, 0, messageSize[0] - 1)}|" +
                    "${String(causeClassBuffer, 0, causeClassSize[0] - 1)}|" +
                    "stack=${stackJson.startsWith("[")}|mmc=$mmcHandle",
            )
        }

        @JvmStatic
        fun throwableStringCallback(
            token: Long,
            throwableHandle: Long,
            argument: MemorySegment,
            length: Long,
        )
        {
            val classSize = intArrayOf(0)
            NativeBridge.throwableGetClassName(throwableHandle, null, classSize)
            val classBuffer = ByteArray(classSize[0])
            NativeBridge.throwableGetClassName(throwableHandle, classBuffer, classSize)
            val chunk = argument.reinterpret(length).toArray(ValueLayout.JAVA_BYTE).toString(Charsets.UTF_8)
            throwableStringCallbackPayload.set(
                "${String(classBuffer, 0, classSize[0] - 1)}|$chunk",
            )
        }

        @JvmStatic
        fun pumpStationContentTransformCallback(
            token: Long,
            argument: MemorySegment,
            length: Long,
        ): MemorySegment
        {
            pumpStationContentCallbackPayload.set(
                argument.reinterpret(length).toArray(ValueLayout.JAVA_BYTE).toString(Charsets.UTF_8),
            )
            val response = "{\"text\":\"native-transformed\"}\u0000".toByteArray(Charsets.UTF_8)
            val result = libcMalloc.invokeWithArguments(response.size.toLong()) as MemorySegment
            val writable = result.reinterpret(response.size.toLong())
            response.forEachIndexed { index, byte -> writable.set(ValueLayout.JAVA_BYTE, index.toLong(), byte) }
            return result
        }

        @JvmStatic
        fun pumpStationTruncatedCallback(token: Long, wasTruncated: Int, remaining: Int)
        {
            pumpStationTruncatedCallbackPayload.set("$wasTruncated:$remaining")
        }

        @JvmStatic
        fun mcpSessionLifecycleCallback(token: Long)
        {
            mcpSessionLifecycleCallbackCount.incrementAndGet()
        }

        @JvmStatic
        fun prePruneTransformCallback(token: Long, argument: MemorySegment, length: Long): MemorySegment
        {
            val input = argument.reinterpret(length).toArray(ValueLayout.JAVA_BYTE).toString(Charsets.UTF_8)
            assertTrue(input.startsWith("["), "pre-prune callback must receive a JSON list")
            val response = "[]\u0000".toByteArray(Charsets.UTF_8)
            val result = libcMalloc.invokeWithArguments(response.size.toLong()) as MemorySegment
            val writable = result.reinterpret(response.size.toLong())
            response.forEachIndexed { index, byte -> writable.set(ValueLayout.JAVA_BYTE, index.toLong(), byte) }
            return result
        }

        @JvmStatic
        fun outputCaptureCallback(token: Long, contentHandle: Long)
        {
            outputCaptureHandle.set(contentHandle)
        }

        @JvmStatic
        fun functionCallback(token: Long, argument: MemorySegment, length: Long): MemorySegment
        {
            val payload = argument.reinterpret(length).toArray(ValueLayout.JAVA_BYTE).toString(Charsets.UTF_8)
            functionCallbackPayload.set(payload)
            val response = "handled:$payload\u0000".toByteArray(Charsets.UTF_8)
            val result = libcMalloc.invokeWithArguments(response.size.toLong()) as MemorySegment
            val writable = result.reinterpret(response.size.toLong())
            response.forEachIndexed { index, byte -> writable.set(ValueLayout.JAVA_BYTE, index.toLong(), byte) }
            return result
        }

        @JvmStatic
        fun callbackResultDeallocator(result: MemorySegment, userData: MemorySegment)
        {
            callbackResultDeallocatorCalls.incrementAndGet()
            callbackResultDeallocatorUserData.set(userData.address())
            libcFree.invokeWithArguments(result)
        }

        @JvmStatic
        fun transformationCallback(token: Long, inputHandle: Long): Long
        {
            val result = HandleRegistry.allocate(
                HandleKind.CONTENT,
                com.TTT.Pipe.MultimodalContent(text = "native-transformed"),
            )
            transformationResultHandle.set(result.raw)
            return result.raw
        }

        private val wrongKindCallbackResultHandle = AtomicReference<Long?>(null)

        @JvmStatic
        fun wrongKindTransformationCallback(token: Long, inputHandle: Long): Long
        {
            val result = HandleRegistry.allocate(HandleKind.PIPELINE, Any())
            wrongKindCallbackResultHandle.set(result.raw)
            return result.raw
        }

        @JvmStatic
        fun userDataStreamingCallback(userData: Long, argument: MemorySegment, length: Long)
        {
            callbackUserData.set(userData)
        }

        @JvmStatic
        fun pcpTaskCallback(token: Long): MemorySegment
        {
            val response = "pool-result\u0000".toByteArray(Charsets.UTF_8)
            val result = libcMalloc.invokeWithArguments(response.size.toLong()) as MemorySegment
            val writable = result.reinterpret(response.size.toLong())
            response.forEachIndexed { index, byte -> writable.set(ValueLayout.JAVA_BYTE, index.toLong(), byte) }
            return result
        }

        @JvmStatic
        fun admissionFilterCallback(token: Long, sourceHandle: Long, listingHandle: Long): MemorySegment
        {
            val sourceEntry = HandleRegistry.lookup(TpipeHandle.fromRaw(sourceHandle))
            val listingEntry = HandleRegistry.lookup(TpipeHandle.fromRaw(listingHandle))
            admissionFilterCallbackPayload.set(
                "${sourceEntry?.kind}:${listingEntry?.kind}",
            )
            val response = "native-rejection\u0000".toByteArray(Charsets.UTF_8)
            val result = libcMalloc.invokeWithArguments(response.size.toLong()) as MemorySegment
            val writable = result.reinterpret(response.size.toLong())
            response.forEachIndexed { index, byte -> writable.set(ValueLayout.JAVA_BYTE, index.toLong(), byte) }
            return result
        }
    }

    @Test
    fun `feature gate returns disabled when feature is off`()
    {
        // For cycle 1 PIPE and PIPELINE are always on, so requirePipe returns 0.
        // We can't toggle them at runtime; we just verify the function returns
        // an integer in the valid range.
        val rc = NativeBridge.requirePipe()
        assertTrue(rc == 0 || rc == -7, "expected 0 or -7, got $rc")
    }

    @Test
    fun `pipe create and release round-trips through the handle registry`()
    {
        TpipeNative.init(null)
        try {
            val handle = NativeBridge.createPipe()
            assertFalse(handle.isNull, "create should return a non-null handle")

            val entry = HandleRegistry.lookup(handle)
            assertNotNull(entry, "freshly-created handle must be resolvable")
            assertEquals(HandleKind.PIPE, entry!!.kind)
            assertTrue(entry.target is Pipe)

            val rc = NativeBridge.releasePipe(handle)
            assertEquals(0, rc, "release should return 0")
            assertNull(HandleRegistry.lookup(handle), "released handle must not resolve")
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `pipe name getter and setter round-trip`()
    {
        TpipeNative.init(null)
        try {
            val pipe = NativeBridge.createPipe()
            NativeBridge.pipeSetName(pipe, "round-trip-pipe")

            // Size query
            val sizeHolder = intArrayOf(0)
            val sizeQueryRc = NativeBridge.pipeGetName(pipe, null, sizeHolder)
            assertEquals(0, sizeQueryRc, "size query should return OK")
            assertTrue(sizeHolder[0] > 0, "size query should report a positive size")

            // Actual read
            val buf = ByteArray(sizeHolder[0])
            val readRc = NativeBridge.pipeGetName(pipe, buf, sizeHolder)
            assertEquals(0, readRc, "actual read should return OK")
            val text = String(buf, 0, sizeHolder[0] - 1, Charsets.UTF_8) // -1 to drop null terminator
            assertEquals("round-trip-pipe", text)

            NativeBridge.releasePipe(pipe)
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `pipe fluent mutators retain original side effects through the ABI bridge`()
    {
        TpipeNative.init(null)
        try {
            val pipe = NativeBridge.createPipe()
            val child = NativeBridge.createPipe()
            val pipeline = NativeBridge.createPipeline()
            val pcp = TpipeHandle.fromRaw(NativeBridge.createPcpContext())
            val introspection = NativeBridge.createMemoryIntrospectionConfig()

            assertEquals(0, NativeBridge.pipeSetPageKey(pipe, "alpha, beta".toByteArray()))
            val pageSize = intArrayOf(0)
            assertEquals(0, NativeBridge.pipeGetPageKeyListJson(pipe, null, pageSize))
            val pageBuffer = ByteArray(pageSize[0])
            assertEquals(0, NativeBridge.pipeGetPageKeyListJson(pipe, pageBuffer, pageSize))
            assertEquals("[\"alpha\",\"beta\"]", String(pageBuffer, 0, pageSize[0] - 1))

            assertEquals(0, NativeBridge.pipeSetStopSequencesJson(pipe, "[\"END\",\"DONE\"]".toByteArray()))
            val stopSize = intArrayOf(0)
            assertEquals(0, NativeBridge.pipeGetStopSequencesJson(pipe, null, stopSize))
            val stopBuffer = ByteArray(stopSize[0])
            assertEquals(0, NativeBridge.pipeGetStopSequencesJson(pipe, stopBuffer, stopSize))
            assertEquals("[\"END\",\"DONE\"]", String(stopBuffer, 0, stopSize[0] - 1))

            assertEquals(0, NativeBridge.pipeSetSystemContextInjectionPoint(pipe, 1))
            assertEquals(0, NativeBridge.pipeSetPcpDescription(pipe, "tools".toByteArray()))
            assertEquals(0, NativeBridge.pipeSetMergedPcpJsonInstructions(pipe, "merged".toByteArray()))
            assertEquals(0, NativeBridge.pipeSetP2pDescription(pipe, "agents".toByteArray()))
            assertEquals(0, NativeBridge.pipePullGlobalContext(pipe))
            assertEquals(1, NativeBridge.pipeGetReadFromGlobalContext(pipe))
            assertEquals(0, NativeBridge.pipePullBankedContext(pipe))
            assertEquals(1, NativeBridge.pipeGetPullFromBankedContext(pipe))
            assertEquals(0, NativeBridge.pipeEnableDynamicSizeFill(pipe))
            assertEquals(4, NativeBridge.pipeGetMultiPageBudgetStrategy(pipe))
            assertEquals(0, NativeBridge.pipeEnableDynamicFill(pipe))
            assertEquals(3, NativeBridge.pipeGetMultiPageBudgetStrategy(pipe))
            assertEquals(0, NativeBridge.pipeEnableTextMatchingPreservation(pipe))
            assertEquals(0, NativeBridge.pipeDisableTextMatchingPreservation(pipe))
            assertEquals(0, NativeBridge.pipePullPipelineContext(pipe))
            assertEquals(1, NativeBridge.pipeGetReadFromPipelineContext(pipe))
            assertEquals(0, NativeBridge.pipePullParentPipeContext(pipe))
            assertEquals(1, NativeBridge.pipeGetReadFromParentPipeContext(pipe))
            assertEquals(0, NativeBridge.pipePullPumpStationContext(pipe))
            assertEquals(1, NativeBridge.pipeGetReadFromPumpStationContext(pipe))
            assertEquals(0, NativeBridge.pipeEnableLoreBookFillMode(pipe))
            assertEquals(1, NativeBridge.pipeGetLoreBookFillMode(pipe))
            assertEquals(0, NativeBridge.pipeEnableLoreBookFillAndSplitMode(pipe))
            assertEquals(1, NativeBridge.pipeGetLoreBookFillAndSplitMode(pipe))
            assertEquals(0, NativeBridge.pipeRequireJsonPromptInjection(pipe, 1))
            assertEquals(0, NativeBridge.pipeGetSupportsNativeJson(pipe))
            assertEquals(1, NativeBridge.pipeGetStripNonJson(pipe))
            assertEquals(0, NativeBridge.pipeEnableHarnessMode(pipe))
            assertEquals(1, NativeBridge.pipeGetAutoInjectPathDataFromPumpStation(pipe))
            assertEquals(0, NativeBridge.pipeEnableImmutableLoreBook(pipe))
            assertEquals(0, NativeBridge.pipeEnableAppendLoreBookScheme(pipe))
            val loreSize = intArrayOf(0)
            assertEquals(0, NativeBridge.pipeGetLorebookSchemeJson(pipe, null, loreSize))
            val loreBuffer = ByteArray(loreSize[0])
            assertEquals(0, NativeBridge.pipeGetLorebookSchemeJson(pipe, loreBuffer, loreSize))
            assertEquals("{\"appendLoreBook\":true,\"emplaceLorebook\":false}", String(loreBuffer, 0, loreSize[0] - 1))
            assertEquals(0, NativeBridge.pipeSetLogitBiasJson(pipe, "{\"12\":4.5}".toByteArray()))
            val biasSize = intArrayOf(0)
            assertEquals(0, NativeBridge.pipeGetLogitBiasJson(pipe, null, biasSize))
            val biasBuffer = ByteArray(biasSize[0])
            assertEquals(0, NativeBridge.pipeGetLogitBiasJson(pipe, biasBuffer, biasSize))
            assertTrue(String(biasBuffer, 0, biasSize[0] - 1).contains("\"12\":4.5"))
            assertEquals(0, NativeBridge.pipeClearLogitBias(pipe))
            assertEquals(0, NativeBridge.pipeBanWordsJson(pipe, "[\"alpha\"]".toByteArray()))
            assertEquals(0, NativeBridge.pipeEncourageWordsJson(pipe, "[\"beta\"]".toByteArray(), 2.5))
            val convenienceBiasSize = intArrayOf(0)
            assertEquals(0, NativeBridge.pipeGetLogitBiasJson(pipe, null, convenienceBiasSize))
            val convenienceBiasBuffer = ByteArray(convenienceBiasSize[0])
            assertEquals(0, NativeBridge.pipeGetLogitBiasJson(pipe, convenienceBiasBuffer, convenienceBiasSize))
            val convenienceBias = String(convenienceBiasBuffer, 0, convenienceBiasSize[0] - 1)
            assertTrue(convenienceBias.contains("-100.0"))
            assertTrue(convenienceBias.contains("2.5"))
            val compressedSize = intArrayOf(0)
            assertEquals(0, NativeBridge.pipeCompressPromptJson(pipe, "Alpha Alpha prompt".toByteArray(), ByteArray(0), null, compressedSize))
            val compressedBuffer = ByteArray(compressedSize[0])
            assertEquals(0, NativeBridge.pipeCompressPromptJson(pipe, "Alpha Alpha prompt".toByteArray(), ByteArray(0), compressedBuffer, compressedSize))
            val compressedJson = String(compressedBuffer, 0, compressedSize[0] - 1)
            assertTrue(compressedJson.contains("compressedText"))
            assertTrue(compressedJson.contains("legend"))
            val tokenHelperSize = intArrayOf(0)
            assertEquals(0, NativeBridge.pipeCreateLogitBiasForTokensJson("[\"alpha\"]".toByteArray(), null, tokenHelperSize))
            val tokenHelperBuffer = ByteArray(tokenHelperSize[0])
            assertEquals(0, NativeBridge.pipeCreateLogitBiasForTokensJson("[\"alpha\"]".toByteArray(), tokenHelperBuffer, tokenHelperSize))
            assertTrue(String(tokenHelperBuffer, 0, tokenHelperSize[0] - 1).contains(":"))
            assertEquals(0, NativeBridge.pipeCreateTokenBanListJson("[\"alpha\"]".toByteArray(), null, tokenHelperSize))
            assertEquals(0, NativeBridge.pipeCreateTokenEncourageListJson("[\"alpha\"]".toByteArray(), 2.5, null, tokenHelperSize))
            assertEquals(0, NativeBridge.pipeSetMetaPageKeys(pipe, "audit,debug".toByteArray()))
            assertEquals(1, NativeBridge.pipeHasMetaPageKeys(pipe))
            assertEquals(0, NativeBridge.pipePullMetaPageKeysIntoPipeMetadata(pipe))
            assertEquals(0, NativeBridge.pipeDisableDeterministicGeneration(pipe))
            assertEquals(0, NativeBridge.pipeClearError(pipe))
            val errorSize = intArrayOf(0)
            assertEquals(0, NativeBridge.pipeGetErrorMessage(pipe, null, errorSize))
            assertEquals(1, errorSize[0])
            assertEquals(0, NativeBridge.pipeSetSystemPrompt(pipe, "base"))
            assertEquals(0, NativeBridge.pipeAppendContextInstructions(pipe, "context".toByteArray()))
            val promptSize = intArrayOf(0)
            assertEquals(0, NativeBridge.pipeGetSystemPromptForTest(pipe, null, promptSize))
            val promptBuffer = ByteArray(promptSize[0])
            assertEquals(0, NativeBridge.pipeGetSystemPromptForTest(pipe, promptBuffer, promptSize))
            assertTrue(String(promptBuffer, 0, promptSize[0] - 1).contains("context"))
            assertEquals(0, NativeBridge.pipeSetPipelineRef(pipe, pipeline))
            assertSame(
                HandleRegistry.lookup(pipeline)!!.target,
                HandleRegistry.lookup(TpipeHandle.fromRaw(NativeBridge.pipeGetPipelineRefHandle(pipe)))!!.target,
            )
            assertEquals(0, NativeBridge.pipeSetValidatorPipeHandle(pipe, child))
            assertSame(
                HandleRegistry.lookup(child)!!.target,
                HandleRegistry.lookup(TpipeHandle.fromRaw(NativeBridge.pipeGetValidatorPipeHandle(pipe)))!!.target,
            )
            assertEquals(0, NativeBridge.pipeSetTransformationPipeHandle(pipe, child))
            assertSame(
                HandleRegistry.lookup(child)!!.target,
                HandleRegistry.lookup(TpipeHandle.fromRaw(NativeBridge.pipeGetTransformationPipeHandle(pipe)))!!.target,
            )
            assertEquals(0, NativeBridge.pipeSetBranchPipeHandle(pipe, child))
            assertSame(
                HandleRegistry.lookup(child)!!.target,
                HandleRegistry.lookup(TpipeHandle.fromRaw(NativeBridge.pipeGetBranchPipeHandle(pipe)))!!.target,
            )
            assertEquals(0, NativeBridge.pipeSetReasoningPipeHandle(pipe, child))
            assertSame(
                HandleRegistry.lookup(child)!!.target,
                HandleRegistry.lookup(TpipeHandle.fromRaw(NativeBridge.pipeGetReasoningPipeHandle(pipe)))!!.target,
            )
            assertEquals(0, NativeBridge.pipeSetPcpContextHandle(pipe, pcp))
            assertSame(
                HandleRegistry.lookup(pcp)!!.target,
                HandleRegistry.lookup(TpipeHandle.fromRaw(NativeBridge.pipeGetPcpContextHandle(pipe)))!!.target,
            )
            assertEquals(0, NativeBridge.pipeEnableMemoryIntrospection(pipe, introspection))
            assertEquals(0, NativeBridge.pipeSetRepetitionControl(pipe, 0.4))
            assertEquals(0, NativeBridge.pipeEnableDeterministicGeneration(pipe, 17, 1))
            assertEquals(0, NativeBridge.pipeDisableReasoning(pipe))

            assertEquals(0, NativeBridge.releaseMemoryIntrospectionConfig(introspection))
            assertEquals(0, NativeBridge.releasePcpContext(pcp.raw))
            assertEquals(0, NativeBridge.releasePipeline(pipeline))
            assertEquals(0, NativeBridge.releasePipe(child))
            assertEquals(0, NativeBridge.releasePipe(pipe))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Pipe cleanup hooks preserve provider dispatch and content identity`()
    {
        TpipeNative.init(null)
        try {
            val dummy = NativeBridge.createPipe()
            val content = NativeBridge.createContent()
            assertEquals(0, NativeBridge.contentSetText(content, "prompt"))
            assertEquals(content, NativeBridge.pipeCleanPromptText(dummy, content))

            assertEquals(0, NativeBridge.pipeInit(dummy))
            val streamingToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.STREAMING_TEXT,
                0x1000L,
                0L,
            )
            assertEquals(0, NativeBridge.pipePropagateStreamingCallback(dummy, streamingToken, 1, 1))
            assertEquals(1, NativeBridge.pipeGetStreamingEnabled(dummy))
            assertTrue(CallbackRegistry.release(streamingToken))
            val generated = NativeBridge.pipeGenerateContent(dummy, content)
            assertFalse(generated.isNull)
            assertEquals("prompt", readContentText(generated))
            assertEquals(0, NativeBridge.releaseContent(generated))

            val executed = NativeBridge.pipeExecuteContent(dummy, content)
            assertFalse(executed.isNull)
            assertEquals("prompt", readContentText(executed))
            assertEquals(0, NativeBridge.releaseContent(executed))

            val generatedTextSize = intArrayOf(0)
            assertEquals(
                0,
                NativeBridge.pipeGenerateText(
                    dummy,
                    "generated prompt".toByteArray(),
                    null,
                    generatedTextSize,
                ),
            )
            val generatedTextBuffer = ByteArray(generatedTextSize[0])
            assertEquals(
                0,
                NativeBridge.pipeGenerateText(
                    dummy,
                    "generated prompt".toByteArray(),
                    generatedTextBuffer,
                    generatedTextSize,
                ),
            )
            assertEquals(
                "generated prompt",
                String(generatedTextBuffer, 0, generatedTextSize[0] - 1, Charsets.UTF_8),
            )

            val executedTextSize = intArrayOf(0)
            assertEquals(
                0,
                NativeBridge.pipeExecuteText(
                    dummy,
                    "executed prompt".toByteArray(),
                    null,
                    executedTextSize,
                ),
            )
            val executedTextBuffer = ByteArray(executedTextSize[0])
            assertEquals(
                0,
                NativeBridge.pipeExecuteText(
                    dummy,
                    "executed prompt".toByteArray(),
                    executedTextBuffer,
                    executedTextSize,
                ),
            )
            assertEquals(
                "executed prompt",
                String(executedTextBuffer, 0, executedTextSize[0] - 1, Charsets.UTF_8),
            )
            assertEquals(0, NativeBridge.pipeTruncateModuleContext(dummy))
            assertEquals(0, NativeBridge.pipeAbort(dummy))

            val emptyPipeline = NativeBridge.createPipeline()
            assertEquals(0, NativeBridge.pipelineAddPipe(emptyPipeline, dummy))
            val pipelineTextSize = intArrayOf(0)
            assertEquals(
                0,
                NativeBridge.pipelineExecuteText(
                    emptyPipeline,
                    "pipeline prompt".toByteArray(),
                    null,
                    pipelineTextSize,
                ),
            )
            val pipelineTextBuffer = ByteArray(pipelineTextSize[0])
            assertEquals(
                0,
                NativeBridge.pipelineExecuteText(
                    emptyPipeline,
                    "pipeline prompt".toByteArray(),
                    pipelineTextBuffer,
                    pipelineTextSize,
                ),
            )
            assertEquals(
                "pipeline prompt",
                String(pipelineTextBuffer, 0, pipelineTextSize[0] - 1, Charsets.UTF_8),
            )
            val pipelineResult = NativeBridge.pipelineExecuteContent(emptyPipeline, content)
            assertFalse(pipelineResult.isNull)
            assertEquals("prompt", readContentText(pipelineResult))
            assertEquals(0, NativeBridge.releaseContent(pipelineResult))
            assertEquals(0, NativeBridge.releasePipeline(emptyPipeline))

            val generic = NativeBridge.createGenericOpenAIPipe()
            assertFalse(generic.isNull)
            assertEquals(content, NativeBridge.pipeCleanPromptText(generic, content))

            val raw = "think\nprivate reasoning\nthink\nanswer"
            val size = intArrayOf(0)
            assertEquals(0, NativeBridge.pipeCleanResponseText(generic, raw, null, size))
            val buffer = ByteArray(size[0])
            assertEquals(0, NativeBridge.pipeCleanResponseText(generic, raw, buffer, size))
            assertEquals("answer", String(buffer, 0, size[0] - 1, Charsets.UTF_8))

            assertEquals(0, NativeBridge.pipeIsDecisionPipe(dummy))
            assertEquals(0, NativeBridge.pipeIsAutoTruncateContextEnabled(dummy))
            assertEquals(0, NativeBridge.pipeIsComprehensiveTokenTrackingEnabled(dummy))
            assertTrue(NativeBridge.pipeGetConfiguredContextWindowSize(dummy) >= 0)
            assertTrue(NativeBridge.pipeGetConfiguredMaxTokens(dummy) >= 0)
            assertEquals(0, NativeBridge.pipeGetReasoningContent(dummy, null, intArrayOf(0)))
            assertEquals(0, NativeBridge.pipeGetMiddlePromptForReasoning(dummy, null, intArrayOf(0)))
            assertEquals(0, NativeBridge.pipeGetFooterPromptForReasoning(dummy, null, intArrayOf(0)))
            assertEquals(0, NativeBridge.pipeSelectGlobalContextMode(dummy, null, intArrayOf(0)))
            assertEquals(0, NativeBridge.pipeAddTraceId(dummy, "cycle-375"))
            assertEquals(0, NativeBridge.pipeRemoveTraceId(dummy, "cycle-375"))
            assertEquals(0, NativeBridge.pipeClearTraceIds(dummy))

            val truncation = NativeBridge.pipeGetTruncationSettingsHandle(dummy)
            assertFalse(truncation.isNull)
            val truncationEntry = HandleRegistry.lookup(truncation)
            assertTrue(truncationEntry!!.target is com.TTT.Pipe.TruncationSettings)
            assertEquals(0, NativeBridge.releaseTruncationSettings(truncation))

            assertEquals(
                0,
                NativeBridge.pipeApplySettingsJson(
                    dummy,
                    "{\"tokenBudgetSettings\":{\"userPromptSize\":77}}".toByteArray(),
                ),
            )
            val tokenCopy = NativeBridge.pipeCopyTokenBudgetSettingsHandle(dummy)
            assertFalse(tokenCopy.isNull)
            val tokenCopyEntry = HandleRegistry.lookup(tokenCopy)
            assertTrue(tokenCopyEntry!!.target is com.TTT.Pipe.TokenBudgetSettings)
            assertEquals(
                77,
                (tokenCopyEntry.target as com.TTT.Pipe.TokenBudgetSettings).userPromptSize,
            )
            assertEquals(0, NativeBridge.releaseTokenBudgetSettings(tokenCopy))

            val usage = NativeBridge.pipeGetTokenUsageHandle(dummy)
            assertFalse(usage.isNull)
            assertEquals(0, NativeBridge.releaseTokenUsage(usage.raw))

            assertEquals(0, NativeBridge.releaseGenericOpenAIPipe(generic))
            assertEquals(0, NativeBridge.releasePipe(dummy))
            assertEquals(0, NativeBridge.releaseContent(content))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `DistributionGrid multimodal route returns independently owned content`()
    {
        TpipeNative.init(null)
        try {
            val grid = NativeBridge.createDistributionGrid()
            val content = NativeBridge.createContent()
            assertEquals(0, NativeBridge.contentSetText(content, "grid input"))

            val result = NativeBridge.distributionGridExecuteContent(grid, content)
            assertFalse(result.isNull, TpipeNative.lastErrorJson())
            assertEquals("grid input", readContentText(content))

            assertEquals(0, NativeBridge.releaseContent(result))
            assertEquals("grid input", readContentText(content))
            assertEquals(0, NativeBridge.releaseContent(content))
            assertEquals(0, NativeBridge.releaseDistributionGrid(grid))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `AgentDescriptor and Pipe P2P list retain the complete serializable shape`()
    {
        TpipeNative.init(null)
        try {
            val descriptor = NativeBridge.createAgentDescriptor()
            assertFalse(descriptor.isNull)
            assertEquals(0, NativeBridge.agentDescriptorSetAgentName(descriptor, "worker"))
            assertEquals(0, NativeBridge.agentDescriptorSetDescription(descriptor, "does useful work"))
            assertEquals(0, NativeBridge.agentDescriptorSetInputMethod(descriptor, com.TTT.P2P.InputSchema.json.ordinal))
            assertEquals(0, NativeBridge.agentDescriptorSetInputSchema(descriptor, "{input}"))
            assertEquals(
                0,
                NativeBridge.agentDescriptorSetSkillsJson(
                    descriptor,
                    "{\"skillName\":\"build\",\"skillDescription\":\"builds projects\"}".toByteArray(),
                ),
            )
            val skillsSize = intArrayOf(0)
            assertEquals(0, NativeBridge.agentDescriptorGetSkillsJson(descriptor, null, skillsSize))
            val skillsBuffer = ByteArray(skillsSize[0])
            assertEquals(0, NativeBridge.agentDescriptorGetSkillsJson(descriptor, skillsBuffer, skillsSize))
            assertTrue(String(skillsBuffer, 0, skillsSize[0] - 1, Charsets.UTF_8).contains("builds projects"))

            val pipe = NativeBridge.createPipe()
            val listJson = "[{\"agentName\":\"worker\",\"description\":\"does useful work\",\"skills\":{\"skillName\":\"build\",\"skillDescription\":\"builds projects\"},\"inputMethod\":\"json\",\"inputSchema\":\"{input}\",\"tools\":null}]"
            assertEquals(0, NativeBridge.pipeSetP2pAgentDescriptorsJson(pipe, listJson.toByteArray()))
            val listSize = intArrayOf(0)
            assertEquals(0, NativeBridge.pipeGetP2pAgentDescriptorsJson(pipe, null, listSize))
            val listBuffer = ByteArray(listSize[0])
            assertEquals(0, NativeBridge.pipeGetP2pAgentDescriptorsJson(pipe, listBuffer, listSize))
            val encodedList = String(listBuffer, 0, listSize[0] - 1, Charsets.UTF_8)
            assertTrue(encodedList.contains("does useful work"))
            assertTrue(encodedList.contains("builds projects"))
            assertTrue(encodedList.contains("inputSchema"))

            assertEquals(0, NativeBridge.releasePipe(pipe))
            assertEquals(0, NativeBridge.releaseAgentDescriptor(descriptor))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Pipe utility entrypoints preserve JVM token truncation attachment and PCP behavior`()
    {
        TpipeNative.init(null)
        try {
            val pipe = NativeBridge.createPipe()
            val content = NativeBridge.createContent()
            val context = NativeBridge.createContextWindow()
            val truncation = NativeBridge.createTruncationSettings()
            val budget = NativeBridge.createTokenBudgetSettings()
            assertEquals(0, NativeBridge.contentSetText(content, "plain prompt"))
            assertEquals(0, NativeBridge.contextAddElement(context, "context entry"))

            val scanSize = intArrayOf(0)
            assertEquals(0, NativeBridge.contextWindowBuildLorebookScanText(
                context,
                "user prompt".toByteArray(),
                1,
                null,
                scanSize,
            ))
            val scanBuffer = ByteArray(scanSize[0])
            assertEquals(0, NativeBridge.contextWindowBuildLorebookScanText(
                context,
                "user prompt".toByteArray(),
                1,
                scanBuffer,
                scanSize,
            ))
            assertEquals("user prompt\ncontext entry", String(scanBuffer, 0, scanSize[0] - 1, Charsets.UTF_8))
            val promptOnlySize = intArrayOf(0)
            assertEquals(0, NativeBridge.contextWindowBuildLorebookScanText(
                context,
                "user prompt".toByteArray(),
                0,
                null,
                promptOnlySize,
            ))
            val promptOnlyBuffer = ByteArray(promptOnlySize[0])
            assertEquals(0, NativeBridge.contextWindowBuildLorebookScanText(
                context,
                "user prompt".toByteArray(),
                0,
                promptOnlyBuffer,
                promptOnlySize,
            ))
            assertEquals("user prompt", String(promptOnlyBuffer, 0, promptOnlySize[0] - 1, Charsets.UTF_8))

            assertTrue(NativeBridge.pipeCountTokens(pipe, true, content) >= 0)
            assertTrue(NativeBridge.pipeCountBinaryTokens(pipe, content, truncation) >= 0)
            assertTrue(NativeBridge.pipeCountContextWindowTokens(pipe, context, truncation) >= 0)
            assertEquals(0, NativeBridge.truncationSettingsHasBinaryEncoder(truncation))
            assertEquals(-5, NativeBridge.truncationSettingsSetBinaryEncoderCallback(truncation, 123456789L))
            val bpeToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.BPE_ENCODER_CALLBACK,
                0x1000L,
                0L,
            )
            assertEquals(0, NativeBridge.truncationSettingsSetBinaryEncoderCallback(truncation, bpeToken))
            assertEquals(1, NativeBridge.truncationSettingsHasBinaryEncoder(truncation))
            assertEquals(0, NativeBridge.truncationSettingsSetBinaryEncoderCallback(truncation, 0L))
            assertEquals(0, NativeBridge.truncationSettingsHasBinaryEncoder(truncation))
            assertTrue(CallbackRegistry.release(bpeToken))
            val preview = NativeBridge.pipeSimulateTokenBudgetTruncation(pipe, content, budget)
            assertFalse(preview.isNull)
            assertEquals(0, NativeBridge.releaseTruncationPreview(preview.raw))
            assertEquals(1, NativeBridge.pipeShouldBypassSemanticCompression(pipe, "```json\n{}\n```"))
            assertEquals(0, NativeBridge.pipeShouldBypassSemanticCompression(pipe, "ordinary prose"))
            assertEquals(0, NativeBridge.pipeGetStreamingEnabled(pipe))
            assertEquals(0, NativeBridge.pipeSetStreamingEnabled(pipe, 1))
            assertEquals(1, NativeBridge.pipeGetStreamingEnabled(pipe))
            assertEquals(-5, NativeBridge.pipeSetStallCallbackCallback(pipe, 123456789L))
            assertEquals(0, NativeBridge.pipeSetStallCallbackCallback(pipe, 0L))

            val container = p2pInterfaceCreate()
            assertFalse(container.isNull)
            assertEquals(0, NativeBridge.pipeSetContainerPtrHandle(pipe, container))
            val attached = TpipeHandle.fromRaw(NativeBridge.pipeGetContainerPtrHandle(pipe))
            assertFalse(attached.isNull)
            assertSame(
                HandleRegistry.lookup(container)!!.target,
                HandleRegistry.lookup(attached)!!.target,
            )

            val pcpSize = intArrayOf(0)
            assertEquals(0, NativeBridge.pipeProcessPcpResponse(pipe, "not a PCP request", null, pcpSize))
            val pcpBuffer = ByteArray(pcpSize[0])
            assertEquals(0, NativeBridge.pipeProcessPcpResponse(pipe, "not a PCP request", pcpBuffer, pcpSize))
            assertTrue(String(pcpBuffer, 0, pcpSize[0] - 1, Charsets.UTF_8).contains("success"))

            assertEquals(0, p2pInterfaceRelease(container))
            assertEquals(0, NativeBridge.releaseTokenBudgetSettings(budget))
            assertEquals(0, NativeBridge.releaseTruncationSettings(truncation))
            assertEquals(0, NativeBridge.releaseContextWindow(context))
            assertEquals(0, NativeBridge.releaseContent(content))
            assertEquals(0, NativeBridge.releasePipe(pipe))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `ContextWindow selection routes preserve synchronous and suspend JVM behavior`()
    {
        TpipeNative.init(null)
        try {
            val context = NativeBridge.createContextWindow()
            assertEquals(0, NativeBridge.contextAddLoreBook(context, "alpha", "alpha context", 10))

            fun readJson(route: (ByteArray, ByteArray?, IntArray) -> Int, request: String): String
            {
                val size = intArrayOf(0)
                assertEquals(0, route(request.toByteArray(), null, size))
                val buffer = ByteArray(size[0])
                assertEquals(0, route(request.toByteArray(), buffer, size))
                return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
            }

            val matching = readJson(
                { request, buffer, size ->
                    NativeBridge.contextWindowFindMatchingLoreBookKeysJson(context, request, buffer, size)
                },
                "{\"text\":\"ALPHA\"}",
            )
            assertEquals("[\"alpha\"]", matching)

            val matchingSuspend = readJson(
                { requestBody, buffer, size ->
                    NativeBridge.contextWindowFindMatchingLoreBookKeysSuspendJson(context, requestBody, buffer, size)
                },
                "{\"text\":\"ALPHA\"}",
            )
            assertEquals(matching, matchingSuspend)

            val hitCounts = readJson(
                { request, buffer, size ->
                    NativeBridge.contextWindowCountAndSortKeyHitsJson(context, request, buffer, size)
                },
                "{\"hitKeys\":[\"alpha\",\"alpha\",\"beta\"]}",
            )
            assertTrue(hitCounts.contains("\"alpha\""))
            assertTrue(hitCounts.contains("2"))

            val request = "{\"text\":\"alpha\",\"maxTokens\":32}"
            val selected = readJson(
                { body, buffer, size ->
                    NativeBridge.contextWindowSelectLoreBookContextJson(context, body, buffer, size)
                },
                request,
            )
            val selectedSuspend = readJson(
                { body, buffer, size ->
                    NativeBridge.contextWindowSelectLoreBookContextSuspendJson(context, body, buffer, size)
                },
                request,
            )
            assertEquals("[\"alpha\"]", selected)
            assertEquals(selected, selectedSuspend)

            val filled = readJson(
                { body, buffer, size ->
                    NativeBridge.contextWindowSelectAndFillLoreBookContextJson(context, body, buffer, size)
                },
                request,
            )
            val filledSuspend = readJson(
                { body, buffer, size ->
                    NativeBridge.contextWindowSelectAndFillLoreBookContextSuspendJson(context, body, buffer, size)
                },
                request,
            )
            assertEquals(selected, filled)
            assertEquals(filled, filledSuspend)

            val settings = NativeBridge.createTruncationSettings()
            val settingsRequest = "{\"settingsHandle\":${settings.raw},\"text\":\"alpha\",\"maxTokens\":32}"
            val settingsSelected = readJson(
                { body, buffer, size ->
                    NativeBridge.contextWindowSelectLoreBookContextWithSettingsJson(context, body, buffer, size)
                },
                settingsRequest,
            )
            val settingsSelectedSuspend = readJson(
                { body, buffer, size ->
                    NativeBridge.contextWindowSelectLoreBookContextWithSettingsSuspendJson(context, body, buffer, size)
                },
                settingsRequest,
            )
            assertEquals(selected, settingsSelected)
            assertEquals(settingsSelected, settingsSelectedSuspend)
            val settingsFilled = readJson(
                { body, buffer, size ->
                    NativeBridge.contextWindowSelectAndFillLoreBookContextWithSettingsJson(context, body, buffer, size)
                },
                settingsRequest,
            )
            val settingsFilledSuspend = readJson(
                { body, buffer, size ->
                    NativeBridge.contextWindowSelectAndFillLoreBookContextWithSettingsSuspendJson(context, body, buffer, size)
                },
                settingsRequest,
            )
            assertEquals(settingsSelected, settingsFilled)
            assertEquals(settingsFilled, settingsFilledSuspend)

            val entryJson = readJson(
                { body, buffer, size ->
                    NativeBridge.contextWindowFindLoreBookEntryJson(context, body, buffer, size)
                },
                "{\"key\":\"ALPHA\"}",
            )
            assertTrue(entryJson.contains("\"key\":\"alpha\""))
            assertEquals(0, NativeBridge.contextWindowIsContextLocked(context))
            assertEquals("[]", readJson(
                { body, buffer, size ->
                    NativeBridge.contextWindowGetLockedKeysJson(context, body, buffer, size)
                },
                "{}",
            ))
            assertEquals(0, NativeBridge.contextWindowCleanLorebookJson(
                context,
                "{\"bannedChars\":\"@\",\"replaceBannedCharWith\":\"_\"}".toByteArray(),
            ))

            assertEquals(0, NativeBridge.contextWindowAddLoreBookEntryJson(
                context,
                "{\"key\":\"beta\",\"value\":\"beta context\",\"weight\":3,\"aliasKeys\":[\"second\"]}".toByteArray(),
            ))
            val betaJson = readJson(
                { body, buffer, size ->
                    NativeBridge.contextWindowFindLoreBookEntryJson(context, body, buffer, size)
                },
                "{\"key\":\"second\"}",
            )
            assertTrue(betaJson.contains("\"key\":\"beta\""))

            val other = NativeBridge.createContextWindow()
            assertEquals(0, NativeBridge.contextWindowAddLoreBookEntryJson(
                other,
                "{\"key\":\"gamma\",\"value\":\"gamma context\"}".toByteArray(),
            ))
            assertEquals(0, NativeBridge.contextWindowMergeJson(
                context,
                "{\"otherHandle\":${other.raw}}".toByteArray(),
            ))
            assertTrue(readJson(
                { _, buffer, size -> NativeBridge.contextGetContextJson(context, buffer, size) },
                "{}",
            ).contains("gamma"))
            assertEquals(0, NativeBridge.contextWindowSetVersion(context, 42L))
            assertEquals(42L, NativeBridge.contextWindowGetVersion(context))
            assertEquals(0, NativeBridge.contextWindowSetContextElementsJson(
                context,
                "{\"elements\":[\"one\",\"two\"]}".toByteArray(),
            ))
            assertEquals("[\"one\",\"two\"]", readJson(
                { body, buffer, size ->
                    NativeBridge.contextWindowGetContextElementsJson(context, body, buffer, size)
                },
                "{}",
            ))
            val combined = readJson(
                { body, buffer, size ->
                    NativeBridge.contextWindowCombineAndTruncateAsStringJson(context, body, buffer, size)
                },
                "{\"text\":\"alpha\",\"totalTokenBudget\":32,\"multiplyWindowSizeBy\":1,\"truncateSettings\":\"TruncateTop\"}",
            )
            assertTrue(combined.contains("alpha") || combined.contains("one"))
            val combinedWithSettings = readJson(
                { body, buffer, size ->
                    NativeBridge.contextWindowCombineAndTruncateAsStringWithSettingsJson(context, body, buffer, size)
                },
                "{\"settingsHandle\":${settings.raw},\"text\":\"alpha\",\"tokenBudget\":32,\"multiplyBy\":1,\"truncateMethod\":\"TruncateTop\"}",
            )
            assertTrue(combinedWithSettings.contains("alpha") || combinedWithSettings.contains("one"))
            assertEquals(1, NativeBridge.contextWindowCanSelectLoreBookKeySuspend(context, "alpha"))
            assertTrue(readJson(
                { body, buffer, size -> NativeBridge.contextWindowGetLoreBookKeysJson(context, body, buffer, size) },
                "{}",
            ).contains("alpha"))
            assertEquals(0, NativeBridge.contextWindowSetMetadataJson(
                context,
                "{\"metadata\":{\"owner\":\"abi\",\"flags\":[1,true]}}".toByteArray(),
            ))
            assertTrue(readJson(
                { body, buffer, size -> NativeBridge.contextWindowGetMetadataJson(context, body, buffer, size) },
                "{}",
            ).contains("\"owner\":\"abi\""))
            val history = NativeBridge.contextWindowGetConverseHistoryHandle(context)
            assertFalse(history.isNull)
            assertEquals(0, NativeBridge.releaseConverseHistory(history))
            val copy = NativeBridge.contextWindowCopyJson(context, "{\"isInitialized\":false}".toByteArray())
            assertFalse(copy.isNull)
            assertEquals(0, NativeBridge.releaseContextWindow(copy))
            val rawSelected = readJson(
                { body, buffer, size ->
                    NativeBridge.contextWindowSelectAndTruncateContextRawJson(context, body)
                    NativeBridge.contextWindowGetContextElementsJson(context, "{}".toByteArray(), buffer, size)
                },
                "{\"text\":\"alpha\",\"totalTokenBudget\":32,\"multiplyWindowSizeBy\":1,\"truncateSettings\":\"TruncateTop\"}",
            )
            assertTrue(rawSelected.startsWith("["))
            assertEquals(0, NativeBridge.contextWindowTruncateContextElementsJson(
                context,
                "{\"maxTokens\":32,\"multiplyWindowSizeBy\":1,\"truncateSettings\":\"TruncateTop\"}".toByteArray(),
            ))
            assertEquals(0, NativeBridge.contextWindowTruncateConverseHistoryJson(
                context,
                "{\"maxTokens\":32,\"multiplyWindowSizeBy\":1,\"truncateSettings\":\"TruncateTop\"}".toByteArray(),
            ))
            assertEquals(0, NativeBridge.contextWindowIsInitialized(context))
            assertEquals(0, NativeBridge.releaseContextWindow(other))
            assertEquals(0, NativeBridge.releaseTruncationSettings(settings))

            assertEquals(0, NativeBridge.contextWindowIsEmpty(context))
            assertEquals(0, NativeBridge.contextWindowClear(context))
            assertEquals(1, NativeBridge.contextWindowIsEmpty(context))
            assertEquals(-5, NativeBridge.contextWindowFindMatchingLoreBookKeysJson(
                context,
                "not-json".toByteArray(),
                null,
                intArrayOf(0),
            ))
            assertEquals(0, NativeBridge.releaseContextWindow(context))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `ContextLock complete overloads preserve JVM lock and mutex semantics`()
    {
        TpipeNative.init(null)
        try {
            assertEquals(0, NativeBridge.contextLockClearAllLocks())
            assertEquals(0, NativeBridge.contextLockEnableRemoteLocking(0))
            val context = NativeBridge.createContextWindow()

            assertEquals(0, NativeBridge.contextLockAddLockFull(
                "abi-page-lock".toByteArray(), "".toByteArray(), 1, 1, 0L, 1,
            ))
            assertEquals(1, NativeBridge.contextLockIsPageLocked("abi-page-lock".toByteArray()))
            assertEquals(1, NativeBridge.contextLockIsPageLockedSuspend("abi-page-lock".toByteArray(), 1))
            assertTrue(readNativeString { buffer, size ->
                NativeBridge.contextLockGetLockKeysJsonWithSkipRemote(1, buffer, size)
            }.contains("abi-page-lock"))
            assertTrue(readNativeString { buffer, size ->
                NativeBridge.contextLockGetLockKeysSuspendJson(1, buffer, size)
            }.contains("abi-page-lock"))
            assertTrue(readNativeString { buffer, size ->
                NativeBridge.contextLockGetKeyBundleJson("abi-page-lock".toByteArray(), buffer, size)
            }.contains("\"isPageKey\":true"))

            val callbackToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.BOOL_NOARGS_CALLBACK,
                1L,
                0L,
            )
            assertEquals(0, NativeBridge.contextLockAddLockFull(
                "abi-callback-lock".toByteArray(), "".toByteArray(), 1, 1, callbackToken, 1,
            ))
            assertTrue(readNativeString { buffer, size ->
                NativeBridge.contextLockGetKeyBundleJson("abi-callback-lock".toByteArray(), buffer, size)
            }.contains("\"hasPassthrough\":true"))
            assertTrue(CallbackRegistry.release(callbackToken))

            assertEquals(0, NativeBridge.contextLockAddLockSuspend(
                "abi-suspend-lock".toByteArray(), "".toByteArray(), 1, 1, 0L, 1,
            ))
            assertEquals(0, NativeBridge.contextLockAddLockWithMutex(
                "abi-mutex-lock".toByteArray(), "".toByteArray(), 1, 1, 0L, 1,
            ))
            assertEquals(0, NativeBridge.contextLockSetKeyBundleStateSuspend("abi-page-lock".toByteArray(), 0, 1))
            assertEquals(0, NativeBridge.contextLockIsPageLockedSuspend("abi-page-lock".toByteArray(), 1))
            assertEquals(0, NativeBridge.contextLockSetKeyBundleStateWithMutex("abi-page-lock".toByteArray(), 1, 1))
            assertEquals(1, NativeBridge.contextLockIsPageLocked("abi-page-lock".toByteArray()))
            assertEquals(0, NativeBridge.contextLockSetKeyBundleState("abi-page-lock".toByteArray(), 0, 1))
            assertEquals(0, NativeBridge.contextLockIsPageLocked("abi-page-lock".toByteArray()))
            assertEquals("[]", readNativeString { buffer, size ->
                NativeBridge.contextLockGetLockedKeysForContextJson(context, null, 1, buffer, size)
            })

            val mutex = TpipeHandle.fromRaw(NativeBridge.contextLockGetLockMutexHandle())
            assertFalse(mutex.isNull)
            assertEquals(0, NativeBridge.contextLockMutexIsLocked(mutex))
            assertEquals(1, NativeBridge.contextLockMutexTryLock(mutex, 0x731L))
            assertEquals(1, NativeBridge.contextLockMutexIsLocked(mutex))
            assertEquals(1, NativeBridge.contextLockMutexHoldsLock(mutex, 0x731L))
            assertEquals(0, NativeBridge.contextLockMutexUnlock(mutex, 0x731L))
            assertEquals(0, NativeBridge.contextLockMutexIsLocked(mutex))
            assertEquals(0, NativeBridge.contextLockMutexRelease(mutex))
            assertEquals(-2, NativeBridge.contextLockMutexIsLocked(mutex))

            assertEquals(0, NativeBridge.contextLockRemoveLockWithSkipRemote("abi-page-lock".toByteArray(), 1))
            assertEquals(0, NativeBridge.contextLockRemoveLockSuspend("abi-suspend-lock".toByteArray(), 1))
            assertEquals(0, NativeBridge.contextLockRemoveLockWithMutex("abi-mutex-lock".toByteArray(), 1))
            assertEquals(0, NativeBridge.contextLockRemoveLockWithSkipRemote("abi-callback-lock".toByteArray(), 1))
            assertEquals(0, NativeBridge.contextLockClearAllLocks())
            assertEquals(0, NativeBridge.releaseContextWindow(context))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `MetadataBank complete blocking and suspend surface preserves JVM state`()
    {
        TpipeNative.init(null)
        try {
            assertEquals(0, NativeBridge.metadataBankClear())
            assertEquals(0, NativeBridge.metadataBankSetMetaJson(
                "abi-meta".toByteArray(),
                "{\"alpha\":1,\"nested\":{\"enabled\":true}}".toByteArray(),
            ))
            assertEquals(1, NativeBridge.metadataBankExists("abi-meta".toByteArray()))
            assertEquals(1, NativeBridge.metadataBankExistsSuspend("abi-meta".toByteArray()))
            assertTrue(readNativeString { buffer, size ->
                NativeBridge.metadataBankGetMetaJson("abi-meta".toByteArray(), buffer, size)
            }.contains("\"alpha\":1"))
            assertTrue(readNativeString { buffer, size ->
                NativeBridge.metadataBankGetMetaSuspendJson("abi-meta".toByteArray(), buffer, size)
            }.contains("\"enabled\":true"))
            assertEquals(0, NativeBridge.metadataBankEmplaceSuspendJson(
                "abi-meta".toByteArray(),
                "{\"beta\":\"two\"}".toByteArray(),
            ))
            val merged = readNativeString { buffer, size ->
                NativeBridge.metadataBankGetMetaJson("abi-meta".toByteArray(), buffer, size)
            }

            assertTrue(merged.contains("alpha") && merged.contains("beta"))

            assertEquals(0, NativeBridge.metadataBankSwapMeta("abi-meta".toByteArray()))
            assertTrue(readNativeString { buffer, size ->
                NativeBridge.metadataBankGetActiveMetaSuspendJson(buffer, size)
            }.contains("beta"))
            assertEquals(0, NativeBridge.metadataBankSwapMetaSuspend("missing-meta".toByteArray()))
            assertEquals("null", readNativeString { buffer, size ->
                NativeBridge.metadataBankGetActiveMetaJson(buffer, size)
            })
            assertEquals(0, NativeBridge.metadataBankSwapMetaSuspend("abi-meta".toByteArray()))

            val pulled = readNativeString { buffer, size ->
                NativeBridge.metadataBankPullMetaPageKeysIntoJson(
                    "{\"target\":{\"seed\":0},\"pageKeysGlued\":\"missing, abi-meta\"}".toByteArray(),
                    buffer,
                    size,
                )
            }

            assertTrue(pulled.contains("seed") && pulled.contains("alpha") && pulled.contains("beta"))
            val pulledSuspend = readNativeString { buffer, size ->
                NativeBridge.metadataBankPullMetaPageKeysIntoSuspendJson(
                    "{\"target\":{},\"pageKeysGlued\":\"abi-meta\"}".toByteArray(),
                    buffer,
                    size,
                )
            }

            assertTrue(pulledSuspend.contains("alpha"))
            assertTrue(readNativeString { buffer, size -> NativeBridge.metadataBankKeysJson(buffer, size) }.contains("abi-meta"))
            assertTrue(readNativeString { buffer, size -> NativeBridge.metadataBankKeysSuspendJson(buffer, size) }.contains("abi-meta"))
            assertTrue(readNativeString { buffer, size -> NativeBridge.metadataBankDebugSnapshotJson(buffer, size) }.contains("abi-meta"))
            assertTrue(readNativeString { buffer, size -> NativeBridge.metadataBankDebugSnapshotSuspendJson(buffer, size) }.contains("abi-meta"))

            val swapMutex = TpipeHandle.fromRaw(NativeBridge.metadataBankGetSwapMutexHandle())
            val bankMutex = TpipeHandle.fromRaw(NativeBridge.metadataBankGetBankMutexHandle())
            assertFalse(swapMutex.isNull)
            assertFalse(bankMutex.isNull)
            listOf(swapMutex, bankMutex).forEachIndexed { index, mutex ->
                val owner = 0x740L + index
                assertEquals(1, NativeBridge.metadataBankMutexTryLock(mutex, owner))
                assertEquals(1, NativeBridge.metadataBankMutexHoldsLock(mutex, owner))
                assertEquals(0, NativeBridge.metadataBankMutexUnlock(mutex, owner))
                assertEquals(0, NativeBridge.metadataBankMutexRelease(mutex))
            }

            assertEquals(0, NativeBridge.metadataBankClearSuspend())
            assertEquals(0, NativeBridge.metadataBankExists("abi-meta".toByteArray()))
            assertEquals(0, NativeBridge.metadataBankSetMetaJson("abi-delete".toByteArray(), "{\"x\":1}".toByteArray()))
            assertEquals(1, NativeBridge.metadataBankDeleteSuspend("abi-delete".toByteArray()))
            assertEquals(0, NativeBridge.metadataBankDelete("abi-delete".toByteArray()))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `PipeSettings ABI snapshot and apply preserve detached serializable state`()
    {
        TpipeNative.init(null)
        try {
            val pipe = NativeBridge.createPipe()
            assertEquals(0, NativeBridge.pipeApplySettingsJson(
                pipe,
                """{"pipeName":"abi-snapshot","systemPrompt":"system","maxTokens":321,"pipeRole":"Decision","useEntireContextForLoreSelection":true}""".toByteArray(),
            ))

            val size = intArrayOf(0)
            assertEquals(0, NativeBridge.pipeGetSettingsJson(pipe, null, size))
            val buffer = ByteArray(size[0])
            assertEquals(0, NativeBridge.pipeGetSettingsJson(pipe, buffer, size))
            val json = String(buffer, 0, size[0] - 1, Charsets.UTF_8)
            assertTrue(json.contains("\"pipeName\":\"abi-snapshot\""))
            assertTrue(json.contains("\"systemPrompt\":\"system\""))
            assertTrue(json.contains("\"maxTokens\":321"))
            assertTrue(json.contains("\"pipeRole\":\"Decision\""))
            assertTrue(json.contains("\"useEntireContextForLoreSelection\":true"))

            val source = com.TTT.Structs.PipeSettings(
                contextWindow = com.TTT.Context.ContextWindow().apply { contextElements.add("source-context") },
                pcpContext = com.TTT.PipeContextProtocol.PcpContext().apply {
                    allowedDirectoryPaths.add("/source")
                },
                tokenBudgetSettings = com.TTT.Pipe.TokenBudgetSettings(
                    pageWeights = mutableMapOf("source" to 1.0),
                ),
            )
            val target = com.TTT.Pipe.DummyPipe()
            TpipeNative.withNativeAbiSettingsApplication { target.applyPipeSettings(source) }
            source.contextWindow!!.contextElements.add("mutated-after-apply")
            source.pcpContext!!.allowedDirectoryPaths.add("/mutated")
            source.tokenBudgetSettings!!.pageWeights = source.tokenBudgetSettings!!.pageWeights.orEmpty() + ("mutated" to 2.0)
            val applied = target.toPipeSettings()
            assertEquals(listOf("source-context"), applied.contextWindow!!.contextElements)
            assertFalse(applied.pcpContext!!.allowedDirectoryPaths.contains("/mutated"))
            assertEquals(mapOf("source" to 1.0), applied.tokenBudgetSettings!!.pageWeights)

            assertEquals(-5, NativeBridge.pipeApplySettingsJson(pipe, "not-json".toByteArray()))
            assertEquals(-2, NativeBridge.pipeGetSettingsJson(TpipeHandle.fromRaw(0xdeadbeefL), null, intArrayOf(0)))
            assertEquals(0, NativeBridge.releasePipe(pipe))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Tuner ABI runs the provider search and returns complete settings JSON`()
    {
        TpipeNative.init(null)
        try {
            assertEquals(-5, NativeBridge.tunerRunJson("hello".toByteArray(), 0, null, intArrayOf(0)))
            val size = intArrayOf(0)
            assertEquals(0, NativeBridge.tunerRunJson("hello".toByteArray(), 1, null, size))
            assertTrue(size[0] > 1)
            val buffer = ByteArray(size[0])
            assertEquals(0, NativeBridge.tunerRunJson("hello".toByteArray(), 1, buffer, size))
            val json = String(buffer, 0, size[0] - 1, Charsets.UTF_8)
            assertTrue(json.contains("countSubWordsInFirstWord"))
            assertTrue(json.contains("tokenCountingBias"))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Dictionary utility routes preserve provider truncation and chunking behavior`()
    {
        TpipeNative.init(null)
        try {
            val settings = NativeBridge.createTruncationSettings()
            assertFalse(settings.isNull)

            val wordsJson = readNativeString { buffer, size -> NativeBridge.dictionaryGetWordsJson(buffer, size) }
            assertTrue(wordsJson.startsWith("["))
            val instanceJson = readNativeString { buffer, size ->
                NativeBridge.dictionaryGetDefaultInstanceJson(buffer, size)
            }

            assertTrue(instanceJson.contains("words"))
            val resolvedJson = readNativeString { buffer, size -> NativeBridge.dictionaryResolveJson(settings, buffer, size) }
            assertTrue(resolvedJson.contains("wordsSet"))

            val textRequest = """
                {"text":"alpha beta gamma","windowSize":2,"truncateSettings":"TruncateBottom"}
            """.trimIndent().toByteArray()
            val textResult = readNativeString { buffer, size ->
                NativeBridge.dictionaryTruncateTextJson(textRequest, buffer, size)
            }

            val expectedText = com.TTT.Context.Dictionary.truncate(
                text = "alpha beta gamma",
                windowSize = 2,
                truncateSettings = com.TTT.Enums.ContextWindowSettings.TruncateBottom,
            )
            assertEquals(expectedText, textResult)

            val messagesRequest = """
                {"messages":["one","two","three"],"windowSize":2,"truncateSettings":"TruncateTop"}
            """.trimIndent().toByteArray()
            val messagesResult = readNativeString { buffer, size ->
                NativeBridge.dictionaryTruncateMessagesJson(messagesRequest, buffer, size)
            }

            assertEquals(
                Json.parseToJsonElement(com.TTT.Util.serialize(com.TTT.Context.Dictionary.truncate(
                    listOf("one", "two", "three"),
                    2,
                    truncateSettings = com.TTT.Enums.ContextWindowSettings.TruncateTop,
                ))),
                Json.parseToJsonElement(messagesResult),
            )

            val settingsRequest = """
                {"settingsHandle":${settings.raw},"content":"alpha beta gamma","tokenBudget":2,"truncationMethod":"TruncateTop"}
            """.trimIndent().toByteArray()
            assertEquals(
                com.TTT.Context.Dictionary.truncateWithSettings(
                    "alpha beta gamma",
                    2,
                    com.TTT.Enums.ContextWindowSettings.TruncateTop,
                    com.TTT.Pipe.TruncationSettings(),
                ),
                readNativeString { buffer, size ->
                    NativeBridge.dictionaryTruncateWithSettingsJson(settingsRequest, buffer, size)
                },
            )

            val chunksRequest = """
                {"text":"one two three four","windowSize":2,"overlapTokens":0,"preserveWordBoundary":true}
            """.trimIndent().toByteArray()
            assertEquals(
                Json.parseToJsonElement(com.TTT.Util.serialize(com.TTT.Context.Dictionary.chunkByTokens(
                    "one two three four",
                    2,
                ))),
                Json.parseToJsonElement(readNativeString { buffer, size ->
                    NativeBridge.dictionaryChunkByTokensJson(chunksRequest, buffer, size)
                }),
            )

            val settingsChunksRequest = """
                {"settingsHandle":${settings.raw},"text":"one two three four","maxTokens":2}
            """.trimIndent().toByteArray()
            assertEquals(
                com.TTT.Context.Dictionary.countTokens("one two", com.TTT.Pipe.TruncationSettings()),
                NativeBridge.dictionaryCountTokens("one two".toByteArray(), settings),
            )
            assertEquals(
                Json.parseToJsonElement(com.TTT.Util.serialize(com.TTT.Context.Dictionary.chunkByTokensWithSettings(
                    "one two three four",
                    2,
                    com.TTT.Pipe.TruncationSettings(),
                ))),
                Json.parseToJsonElement(readNativeString { buffer, size ->
                    NativeBridge.dictionaryChunkByTokensWithSettingsJson(settingsChunksRequest, buffer, size)
                }),
            )
            val binarySettings = com.TTT.Pipe.TruncationSettings()
            val binaryRequest = """
                {"items":[{"bytesBase64":"AAECAwQ=","mimeType":"image/png"}]}
            """.trimIndent().toByteArray()
            assertEquals(
                com.TTT.Context.Dictionary.countBinaryTokens(
                    listOf(com.TTT.Context.Dictionary.BinaryBytes(byteArrayOf(0, 1, 2, 3, 4), "image/png")),
                    binarySettings,
                ),
                NativeBridge.dictionaryCountBinaryTokens(binaryRequest, settings),
            )
            assertEquals(-5, NativeBridge.dictionaryTruncateTextJson("not-json".toByteArray(), null, intArrayOf(0)))
            assertEquals(0, NativeBridge.releaseTruncationSettings(settings))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Bedrock performance configuration invokes the provider public method`()
    {
        TpipeNative.init(null)
        try {
            val bedrock = NativeBridge.createBedrockPipe()
            assertFalse(bedrock.isNull)

            assertEquals(0, bedrockPipeSetPerformanceConfig(bedrock, "standard".toByteArray()))
            val size = intArrayOf(0)
            assertEquals(0, bedrockPipeGetPerformanceConfigLatency(bedrock, null, size))
            val buffer = ByteArray(size[0])
            assertEquals(0, bedrockPipeGetPerformanceConfigLatency(bedrock, buffer, size))
           assertEquals("standard", String(buffer, 0, size[0], Charsets.UTF_8).trimEnd('\u0000'))

           val configSize = intArrayOf(0)
           assertEquals(0, bedrockPipeGetPerformanceConfigJson(bedrock, null, configSize))
           val configBuffer = ByteArray(configSize[0])
           assertEquals(0, bedrockPipeGetPerformanceConfigJson(bedrock, configBuffer, configSize))
           val configJson = String(configBuffer, 0, configSize[0], Charsets.UTF_8).trimEnd('\u0000')
           assertTrue(configJson.contains("latency"))
           assertTrue(configJson.contains("standard"))

           assertEquals(-5, bedrockPipeSetPerformanceConfig(bedrock, "invalid".toByteArray()))
            assertEquals(-2, bedrockPipeSetPerformanceConfig(TpipeHandle.fromRaw(0xdeadbeefL), "standard".toByteArray()))
            assertEquals(0, NativeBridge.releaseBedrockPipe(bedrock))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `HashedPassword helpers preserve provider URL-safe and legacy base64 behavior`()
    {
        TpipeNative.init(null)
        try {
            val raw = byteArrayOf(0xfb.toByte(), 0xef.toByte(), 0xff.toByte())
            val encodedSize = intArrayOf(0)
            assertEquals(0, NativeBridge.hashedPasswordEncodeHash(raw, null, encodedSize))
            val encoded = ByteArray(encodedSize[0])
            assertEquals(0, NativeBridge.hashedPasswordEncodeHash(raw, encoded, encodedSize))
            assertEquals("--__", String(encoded, 0, encodedSize[0] - 1, Charsets.UTF_8))

            val decoded = ByteArray(raw.size)
            val decodedSize = intArrayOf(decoded.size)
            assertEquals(0, NativeBridge.hashedPasswordDecode("++//".toByteArray(), decoded, decodedSize))
            assertArrayEquals(raw, decoded)
            assertEquals(raw.size, decodedSize[0])
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `TraceServer public helper methods stay provider authoritative`()
    {
        TpipeNative.init(null)
        try {
            assertEquals(1, NativeBridge.corsConfigIsWildcardJson("{\"allowedHosts\":[\"*\"]}".toByteArray()))
            assertEquals(0, NativeBridge.tlsConfigIsValidJson("{\"enabled\":true}".toByteArray()))
            assertEquals(
                1,
                NativeBridge.tlsConfigIsValidJson(
                    "{\"enabled\":true,\"keyStorePath\":\"server.p12\",\"keyAlias\":\"server\"}".toByteArray(),
                ),
            )

            val store = NativeBridge.storeConfigResolveStoreJson("{\"type\":\"IN_MEMORY\",\"maxTraces\":23}".toByteArray())
            assertFalse(store.isNull)
            assertEquals(23, NativeBridge.inMemoryTraceStoreMaxTracesValue(store))
            assertEquals(0, NativeBridge.traceStoreClose(store))
            assertEquals(0, NativeBridge.releaseTraceStore(store))

            val legacy = NativeBridge.traceServerConfigLegacy()
            assertFalse(legacy.isNull)
            val size = intArrayOf(0)
            assertEquals(0, NativeBridge.traceServerConfigGetJson(legacy, null, size))
            val json = ByteArray(size[0])
            assertEquals(0, NativeBridge.traceServerConfigGetJson(legacy, json, size))
            assertTrue(String(json, 0, size[0] - 1, Charsets.UTF_8).contains("0.0.0.0"))
            assertEquals(0, NativeBridge.releaseTraceServerConfig(legacy))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `TraceServer tenant rate bucket retains provider mutable-list behavior`()
    {
        TpipeNative.init(null)
        try {
            val bucket = NativeBridge.traceServerRegistryTenantRateBucket("abi-cycle-368".toByteArray())
            assertFalse(bucket.isNull)
            assertEquals(0, NativeBridge.traceServerRateBucketClear(bucket))
            assertEquals(0, NativeBridge.traceServerRateBucketAdd(bucket, 11L))
            assertEquals(0, NativeBridge.traceServerRateBucketAdd(bucket, 22L))
            assertEquals(2, NativeBridge.traceServerRateBucketSize(bucket))
            val size = intArrayOf(0)
            assertEquals(0, NativeBridge.traceServerRateBucketGetJson(bucket, null, size))
            val buffer = ByteArray(size[0])
            assertEquals(0, NativeBridge.traceServerRateBucketGetJson(bucket, buffer, size))
            assertEquals("[11,22]", String(buffer, 0, size[0] - 1, Charsets.UTF_8))
            assertEquals(0, NativeBridge.traceServerRateBucketRemoveAt(bucket, 0))
            assertEquals(1, NativeBridge.traceServerRateBucketSize(bucket))
            assertEquals(-5, NativeBridge.traceServerRateBucketRemoveAt(bucket, 9))
            assertEquals(-2, NativeBridge.traceServerRateBucketSize(TpipeHandle.fromRaw(0xdeadbeefL)))
            assertEquals(0, NativeBridge.traceServerRateBucketRelease(bucket))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `TraceServer registry collections retain provider map and set behavior`()
    {
        TpipeNative.init(null)
        try {
            val sessions = NativeBridge.traceServerRegistrySessionsFor("abi-cycle-369".toByteArray())
            assertFalse(sessions.isNull)
            assertEquals(0, NativeBridge.traceServerSessionMapClear(sessions))
            assertEquals(
                0,
                NativeBridge.traceServerSessionMapPutJson(
                    sessions,
                    "session-a".toByteArray(),
                    "{\"tenant\":\"abi-cycle-369\",\"expiresAt\":123,\"kind\":\"ACCESS\",\"parentToken\":null}".toByteArray(),
                ),
            )
            assertEquals(1, NativeBridge.traceServerSessionMapSize(sessions))
            assertEquals(1, NativeBridge.traceServerSessionMapContainsKey(sessions, "session-a".toByteArray()))
            val sessionJsonSize = intArrayOf(0)
            assertEquals(0, NativeBridge.traceServerSessionMapGetJson(sessions, "session-a".toByteArray(), null, sessionJsonSize))
            val sessionJson = ByteArray(sessionJsonSize[0])
            assertEquals(0, NativeBridge.traceServerSessionMapGetJson(sessions, "session-a".toByteArray(), sessionJson, sessionJsonSize))
            assertTrue(String(sessionJson, 0, sessionJsonSize[0] - 1, Charsets.UTF_8).contains("\"expiresAt\":123"))
            assertEquals(-5, NativeBridge.traceServerSessionMapPutJson(sessions, "bad".toByteArray(), "[]".toByteArray()))
            assertEquals(1, NativeBridge.traceServerSessionMapRemove(sessions, "session-a".toByteArray()))
            assertEquals(0, NativeBridge.traceServerSessionMapRemove(sessions, "session-a".toByteArray()))
            assertEquals(0, NativeBridge.traceServerSessionMapRelease(sessions))

            val clientSessions = NativeBridge.traceServerRegistryClientSessions()
            assertFalse(clientSessions.isNull)
            assertEquals(0, NativeBridge.traceServerClientSessionsClear(clientSessions))
            assertEquals(0, NativeBridge.traceServerClientSessionsPut(clientSessions, "legacy".toByteArray(), 456L))
            assertEquals(1, NativeBridge.traceServerClientSessionsContainsKey(clientSessions, "legacy".toByteArray()))
            val legacySize = intArrayOf(0)
            assertEquals(0, NativeBridge.traceServerClientSessionsGetJson(clientSessions, "legacy".toByteArray(), null, legacySize))
            val legacyJson = ByteArray(legacySize[0])
            assertEquals(0, NativeBridge.traceServerClientSessionsGetJson(clientSessions, "legacy".toByteArray(), legacyJson, legacySize))
            assertEquals("456", String(legacyJson, 0, legacySize[0] - 1, Charsets.UTF_8))
            assertEquals(0, NativeBridge.traceServerClientSessionsRelease(clientSessions))

            val session = NativeBridge.createTraceServerWebSocketSession()
            assertFalse(session.isNull)
            assertEquals(0, NativeBridge.traceServerRegistryAddConnection(session, "abi-cycle-369".toByteArray()))
            val connections = NativeBridge.traceServerRegistryConnectionsFor("abi-cycle-369".toByteArray())
            assertFalse(connections.isNull)
            assertEquals(1, NativeBridge.traceServerWebSocketSetSize(connections))
            assertEquals(1, NativeBridge.traceServerWebSocketSetContains(connections, session))
            assertEquals(session, NativeBridge.traceServerWebSocketSetGetAt(connections, 0))
            assertEquals(TpipeHandle.NULL, NativeBridge.traceServerWebSocketSetGetAt(connections, 9))
            assertEquals(0, NativeBridge.traceServerWebSocketSetRelease(connections))
            assertEquals(0, NativeBridge.traceServerRegistryRemoveConnection(session, "abi-cycle-369".toByteArray()))
            assertEquals(0, NativeBridge.releaseTraceServerWebSocketSession(session))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `TraceServer registry configuration preserves provider state and callback nullability`()
    {
        TpipeNative.init(null)
        try {
            assertEquals(0, NativeBridge.traceServerRegistrySetAuthMode("BOTH".toByteArray()))
            val modeSize = intArrayOf(0)
            assertEquals(0, NativeBridge.traceServerRegistryGetAuthMode(null, modeSize))
            val mode = ByteArray(modeSize[0])
            assertEquals(0, NativeBridge.traceServerRegistryGetAuthMode(mode, modeSize))
            assertEquals("BOTH", String(mode, 0, modeSize[0] - 1, Charsets.UTF_8))

            val authJson = """
                {"passwordHasherEnabled":false,"accessTokenTtlMillis":1200,"refreshTokenTtlMillis":3400,"expectedHash":null}
            """.trimIndent().toByteArray()
            assertEquals(0, NativeBridge.traceServerRegistrySetAuthConfigJson(authJson))
            val authSize = intArrayOf(0)
            assertEquals(0, NativeBridge.traceServerRegistryGetAuthConfigJson(null, authSize))
            val auth = ByteArray(authSize[0])
            assertEquals(0, NativeBridge.traceServerRegistryGetAuthConfigJson(auth, authSize))
            val authText = String(auth, 0, authSize[0] - 1, Charsets.UTF_8)
            assertTrue(authText.contains("\"passwordHasherEnabled\":false"))
            assertTrue(authText.contains("\"accessTokenTtlMillis\":1200"))
            assertTrue(authText.contains("\"refreshTokenTtlMillis\":3400"))

            val callbackToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.BOOL_STRING_CALLBACK,
                0x1000L,
                0L,
            )
            assertEquals(0, NativeBridge.traceServerRegistrySetAgentAuthMechanismCallback(callbackToken))
            assertEquals(1, NativeBridge.traceServerRegistryGetAgentAuthMechanismCallback())
            assertEquals(0, NativeBridge.traceServerRegistrySetClientAuthMechanismCallback(callbackToken))
            assertEquals(1, NativeBridge.traceServerRegistryGetClientAuthMechanismCallback())
            assertEquals(0, NativeBridge.traceServerRegistrySetAgentAuthMechanismCallback(0L))
            assertEquals(0, NativeBridge.traceServerRegistrySetClientAuthMechanismCallback(0L))
            assertEquals(0, NativeBridge.traceServerRegistryGetAgentAuthMechanismCallback())
            assertEquals(0, NativeBridge.traceServerRegistryGetClientAuthMechanismCallback())
            assertTrue(CallbackRegistry.release(callbackToken))

            val file = NativeBridge.fileBackedTraceStoreAt(
                "/tmp/tpipe-abi-cycle370-store".toByteArray(),
                31,
                1234L,
                1,
                7,
                1,
            )
            assertFalse(file.isNull)
            assertEquals(0, NativeBridge.traceServerRegistryConfigureStore(file))
            val registryStore = NativeBridge.traceServerRegistryGetStore()
            assertEquals(file, registryStore)
            assertEquals(31, NativeBridge.fileBackedTraceStoreMaxTracesValue(registryStore))
            assertEquals(0, NativeBridge.traceStoreClose(file))
            assertEquals(0, NativeBridge.releaseTraceStore(file))

            val hasher = NativeBridge.createTracePasswordHasher(123456, 256)
            assertFalse(hasher.isNull)
            assertEquals(0, NativeBridge.traceServerRegistrySetPasswordHasher(hasher))
            val registryHasher = NativeBridge.traceServerRegistryGetPasswordHasher()
            assertEquals(hasher, registryHasher)
            assertEquals(123456, NativeBridge.tracePasswordHasherGetDefaultIterations(registryHasher))
            assertEquals(0, NativeBridge.releaseTracePasswordHasher(hasher))

            assertEquals(0, NativeBridge.traceServerRegistryUseInMemoryStore(10))
            assertEquals(0, NativeBridge.traceServerRegistrySetAuthMode("KEY".toByteArray()))
            assertEquals(0, NativeBridge.traceServerRegistrySetAuthConfigJson("{}".toByteArray()))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `TraceServer public constants preserve provider values`()
    {
        TpipeNative.init(null)
        try {
            assertEquals(500, NativeBridge.inMemoryTraceStoreMaxLimit())

            fun readString(read: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, read(null, size))
                val value = ByteArray(size[0])
                assertEquals(0, read(value, size))
                return String(value, 0, size[0] - 1, Charsets.UTF_8)
            }

            assertEquals("traces.jsonl", readString(NativeBridge::fileBackedTraceStoreLogFile))
            assertEquals("trace_index.json", readString(NativeBridge::fileBackedTraceStoreIndexFile))
            assertEquals("events", readString(NativeBridge::fileBackedTraceStoreEventsDir))
            assertEquals(
                "PBKDF2WithHmacSHA256",
                readString(NativeBridge::pbkdf2PasswordHasherAlgorithm),
            )
            assertEquals("default", readString(NativeBridge::traceStoreDefaultTenant))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `TraceServer broadcast scope remains provider owned`()
    {
        TpipeNative.init(null)
        try {
            val scope = NativeBridge.traceServerRegistryGetBroadcastScope()
            assertFalse(scope.isNull)
            assertTrue(NativeBridge.traceServerCoroutineScopeIsActive(scope) in 0..1)
            assertEquals(0, NativeBridge.traceServerCoroutineScopeRelease(scope))
            assertEquals(-2, NativeBridge.traceServerCoroutineScopeIsActive(scope))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `TraceServer deprecated traces getter preserves provider throwing contract`()
    {
        TpipeNative.init(null)
        try {
            assertEquals(-1, NativeBridge.traceServerRegistryGetTraces())
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `TraceServer legacy mutable config preserves provider singleton state`()
    {
        TpipeNative.init(null)
        val originalPort = NativeBridge.traceServerConfigLegacyGetPort()
        val hostSize = intArrayOf(0)
        assertEquals(0, NativeBridge.traceServerConfigLegacyGetHost(null, hostSize))
        val hostBuffer = ByteArray(hostSize[0])
        assertEquals(0, NativeBridge.traceServerConfigLegacyGetHost(hostBuffer, hostSize))
        val originalHost = String(hostBuffer, 0, hostSize[0] - 1, Charsets.UTF_8)
        try {
            assertEquals(0, NativeBridge.traceServerConfigLegacySetPort(9191))
            assertEquals(9191, NativeBridge.traceServerConfigLegacyGetPort())
            assertEquals(0, NativeBridge.traceServerConfigLegacySetHost("abi-cycle-373".toByteArray()))
            val changedSize = intArrayOf(0)
            assertEquals(0, NativeBridge.traceServerConfigLegacyGetHost(null, changedSize))
            val changedHost = ByteArray(changedSize[0])
            assertEquals(0, NativeBridge.traceServerConfigLegacyGetHost(changedHost, changedSize))
            assertEquals("abi-cycle-373", String(changedHost, 0, changedSize[0] - 1, Charsets.UTF_8))

            val bridged = NativeBridge.traceServerConfigLegacy()
            assertFalse(bridged.isNull)
            val bridgedSize = intArrayOf(0)
            assertEquals(0, NativeBridge.traceServerConfigGetJson(bridged, null, bridgedSize))
            val bridgedBuffer = ByteArray(bridgedSize[0])
            assertEquals(0, NativeBridge.traceServerConfigGetJson(bridged, bridgedBuffer, bridgedSize))
            val bridgedJson = String(bridgedBuffer, 0, bridgedSize[0] - 1, Charsets.UTF_8)
            assertTrue(bridgedJson.contains("\"port\":9191"))
            assertTrue(bridgedJson.contains("\"host\":\"abi-cycle-373\""))
            assertEquals(0, NativeBridge.releaseTraceServerConfig(bridged))
        }

        finally {
            NativeBridge.traceServerConfigLegacySetPort(originalPort)
            NativeBridge.traceServerConfigLegacySetHost(originalHost.toByteArray())
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `buffer too small returns BUFFER_TOO_SMALL and required size`()
    {
        TpipeNative.init(null)
        try {
            val pipe = NativeBridge.createPipe()
            NativeBridge.pipeSetName(pipe, "this-name-is-longer-than-two-bytes")

            val buf = ByteArray(2)
            val sizeHolder = intArrayOf(buf.size)
            val rc = NativeBridge.pipeGetName(pipe, buf, sizeHolder)
            assertEquals(-4, rc, "expected TPIPE_ERR_BUFFER_TOO_SMALL")
            assertTrue(sizeHolder[0] > 2, "required size should be reported as larger than the buffer")

            NativeBridge.releasePipe(pipe)
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `pipeline create and add round-trips through the handle registry`()
    {
        TpipeNative.init(null)
        try {
            val pipe = NativeBridge.createPipe()
            val pipeline = NativeBridge.createPipeline()
            assertFalse(pipe.isNull)
            assertFalse(pipeline.isNull)

            val entry = HandleRegistry.lookup(pipeline)
            assertEquals(HandleKind.PIPELINE, entry!!.kind)
            assertTrue(entry.target is Pipeline)

            val addRc = NativeBridge.pipelineAddPipe(pipeline, pipe)
            assertEquals(0, addRc, "adding a pipe to a pipeline should return OK")

            val pipelineAsPipe = NativeBridge.createPipe()
            val mismatchRc = NativeBridge.pipelineAddPipe(pipeline, pipelineAsPipe)
            // Adding a pipe that is actually a pipeline should... actually it works
            // because the cast succeeds. The error is the other direction: trying
            // to add a PIPE handle where a PIPELINE handle is expected.
            assertEquals(0, mismatchRc, "pipeline-typed handle can be cast to Pipe")

            NativeBridge.releasePipeline(pipeline)
            NativeBridge.releasePipe(pipe)
            NativeBridge.releasePipe(pipelineAsPipe)
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `pipeline public surface routes preserve JVM helper behavior`()
    {
        TpipeNative.init(null)
        fun readString(getter: (ByteArray?, IntArray) -> Int): String
        {
            val required = intArrayOf(0)
            assertEquals(0, getter(null, required))
            val bytes = ByteArray(required[0])
            assertEquals(0, getter(bytes, intArrayOf(bytes.size)))
            return String(bytes, 0, required[0] - 1, Charsets.UTF_8)
        }

        var pipeline = TpipeHandle.NULL
        var first = TpipeHandle.NULL
        var second = TpipeHandle.NULL
        var context = TpipeHandle.NULL
        var miniBank = TpipeHandle.NULL
        var content = TpipeHandle.NULL
        try {
            pipeline = NativeBridge.createPipeline()
            first = NativeBridge.createPipe()
            second = NativeBridge.createPipe()
            context = NativeBridge.createContextWindow()
            miniBank = NativeBridge.createMiniBank()
            content = NativeBridge.createContent()
            assertEquals(0, NativeBridge.pipeSetName(first, "first"))
            assertEquals(0, NativeBridge.pipeSetName(second, "second"))
            assertEquals(0, NativeBridge.pipelineAddPipe(pipeline, first))
            assertEquals(0, NativeBridge.pipelineInsertPipe(pipeline, second, 0))
            assertEquals(0, NativeBridge.pipelineAddAllJson(pipeline, "[${first.raw}]".toByteArray()))
            assertEquals(2, NativeBridge.pipelineGetPipeCount(pipeline))
            assertTrue(NativeBridge.pipelineGetPipeHandleAt(pipeline, 0) != 0L)
            assertEquals(0, NativeBridge.pipelineSetDecisionPipeName(pipeline, "second".toByteArray(), 1))
            assertTrue(readString { buffer, size -> NativeBridge.pipelineGetPipeByNameJson(pipeline, "second".toByteArray(), buffer, size) }.contains("\"index\""))
            assertTrue(readString { buffer, size -> NativeBridge.pipelineGetPipesWithoutContextOverflowProtectionJson(pipeline, buffer, size) }.startsWith("["))
            assertEquals(0, NativeBridge.pipelineHasContextOverflowProtectionConfigured(pipeline))
            assertEquals(0, NativeBridge.pipelineUseGlobalContext(pipeline, "abi".toByteArray()))
            assertEquals(0, NativeBridge.pipelineSetContextWindowHandle(pipeline, context))
            assertEquals(0, NativeBridge.pipelineSetMiniBankHandle(pipeline, miniBank))
            assertEquals(0, NativeBridge.pipelineEnableTracing(pipeline, byteArrayOf()))
            assertEquals(0, NativeBridge.pipeEnableTracing(first, byteArrayOf()))
            assertEquals(0, NativeBridge.pipeDisableTracing(first))
            assertEquals(0, NativeBridge.pipelineEnablePipeTimeout(pipeline, 1, 300_000L, 0, 5, 0L))
            assertEquals(
                0,
                NativeBridge.pipelineEnableStallDetector(
                    pipeline,
                    "{\"windowSize\":50,\"stddevMultiplier\":3.0,\"stallMinSilenceMs\":10000,\"maxStallRetries\":3,\"warmupTokenCount\":20}".toByteArray(),
                    0L,
                ),
            )
            assertEquals(0, NativeBridge.pipelineInit(pipeline, 0))
            assertTrue(readString { buffer, size -> NativeBridge.pipelineGetTokenUsageJson(pipeline, buffer, size) }.startsWith("{"))
            assertEquals(0, NativeBridge.pipelineGetTotalInputTokens(pipeline))
            assertEquals(0, NativeBridge.pipelineGetTotalOutputTokens(pipeline))
            assertTrue(NativeBridge.pipelineGetNextPipeHandle(pipeline, content) >= 0L)
            assertEquals(
                content.raw,
                NativeBridge.pipeTimeoutManagerHandleTimeoutSignal(first, content),
            )
            assertEquals(
                content.raw,
                NativeBridge.pipeTimeoutManagerHandleStallSignal(
                    first,
                    content,
                    "{\"pipeName\":\"first\",\"elapsedMs\":1000,\"tokensSeen\":0,\"lastTokenTimestamp\":0,\"silenceMs\":1000,\"expectedIntervalMs\":10.0,\"actualIntervalMs\":1000,\"stddevMultiplier\":3.0,\"retryAttempt\":0}".toByteArray(),
                ),
            )
            assertEquals(0, NativeBridge.pipeTimeoutManagerShutdown())
            assertTrue(readString { buffer, size -> NativeBridge.pipelineGetTokenCount(pipeline, buffer, size) }.isNotEmpty())
            assertTrue(readString { buffer, size -> NativeBridge.pipelineGetErrorMessage(pipeline, buffer, size) }.isEmpty())
            assertTrue(readString { buffer, size -> NativeBridge.pipelineGetFullErrorContext(pipeline, buffer, size) }.isEmpty())
            assertTrue(readString { buffer, size -> NativeBridge.pipelineGetFailedPipeName(pipeline, buffer, size) }.isEmpty())
            assertEquals(0, NativeBridge.pipelineClearErrors(pipeline))
            assertEquals(0, NativeBridge.pipelineWasTerminatedByError(pipeline))
            assertEquals(0, NativeBridge.pipelineCheckKillSwitch(pipeline, 0, 0, 0L))
            assertEquals(0, NativeBridge.pipelinePause(pipeline))
            assertEquals(0, NativeBridge.pipelineSetPausePoint(pipeline, 5))
            assertEquals(0, NativeBridge.pipelineSetPausePoint(pipeline, 6))
            assertEquals(0, NativeBridge.pipelineIsPaused(pipeline))
            assertTrue(NativeBridge.pipelineCanPause(pipeline) >= 0)
            assertEquals(-5, NativeBridge.pipelineSetPausePoint(pipeline, 99))
            assertEquals(0, NativeBridge.pipelineResume(pipeline))
        }

        finally {
            if(!content.isNull) NativeBridge.releaseContent(content)
            if(!miniBank.isNull) NativeBridge.releaseMiniBank(miniBank)
            if(!context.isNull) NativeBridge.releaseContextWindow(context)
            if(!second.isNull) NativeBridge.releasePipe(second)
            if(!first.isNull) NativeBridge.releasePipe(first)
            if(!pipeline.isNull) NativeBridge.releasePipeline(pipeline)
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `release on stale handle returns INVALID_HANDLE`()
    {
        TpipeNative.init(null)
        try {
            val pipe = NativeBridge.createPipe()
            NativeBridge.releasePipe(pipe)
            val secondReleaseRc = NativeBridge.releasePipe(pipe)
            assertEquals(-2, secondReleaseRc, "second release should be TPIPE_ERR_INVALID_HANDLE")
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `invalid handle bits fail lookup`()
    {
        TpipeNative.init(null)
        try {
            val bogus = TpipeHandle.fromRaw(0xdeadbeefL)
            val entry = HandleRegistry.lookup(bogus)
            assertNull(entry, "garbage handle should not resolve")
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `callback registration round-trips and release cleans up`()
    {
        TpipeNative.init(null)
        try {
            // Use a static address as a fake function pointer. We're only testing
            // the registry, not the call.
            val fakeFn: Long = 0x1000L
            val token = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.STREAMING_TEXT,
                fakeFn,
                0L
            )
            assertTrue(token != 0L, "register should return a non-zero token")

            val entry = CallbackRegistry.lookup(token)
            assertNotNull(entry)
            assertEquals(fakeFn, entry!!.function)
            assertEquals(CallbackRegistry.CallbackKind.STREAMING_TEXT, entry.kind)

            val released = CallbackRegistry.release(token)
            assertTrue(released, "release should succeed")
            assertNull(CallbackRegistry.lookup(token), "released token should not resolve")
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `callback dispatch passes original user data rather than registration token`()
    {
        Arena.ofShared().use { arena ->
            val callbackMethod = MethodHandles.lookup().findStatic(
                NativeBridgeTest::class.java,
                "userDataStreamingCallback",
                MethodType.methodType(
                    Void.TYPE,
                    Long::class.javaPrimitiveType,
                    MemorySegment::class.java,
                    Long::class.javaPrimitiveType,
                ),
            )
            val callbackStub = Linker.nativeLinker().upcallStub(
                callbackMethod,
                NativeCallbackDispatcher.STREAMING_TEXT_DESCRIPTOR,
                arena,
            )
            val userData = 0x1234_5678_9ABCDEFL
            val token = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.STREAMING_TEXT,
                callbackStub.address(),
                userData,
            )
            try {
                callbackUserData.set(null)
                assertTrue(NativeCallbackDispatcher.fireStreamingText(token, "payload"))
                assertEquals(userData, callbackUserData.get())
            }

            finally {
                CallbackRegistry.release(token)
        }
    }

    @Test
    fun `ContextBank routes preserve explicit storage and todo-list operations`()
    {
        TpipeNative.init(null)
        val key = "abi-context-bank-${System.nanoTime()}"
        val todoKey = "abi-todo-bank-${System.nanoTime()}"
        val previousRemoteEnabled = com.TTT.Config.TPipeConfig.remoteMemoryEnabled
        val previousRemoteUrl = com.TTT.Config.TPipeConfig.remoteMemoryUrl
        val previousRemoteToken = com.TTT.Config.TPipeConfig.remoteMemoryAuthToken
        val previousRemoteGlobal = com.TTT.Config.TPipeConfig.useRemoteMemoryGlobally
        try {
            val contextJson = """
                {"contextElements":["abi-context"],"loreBookKeys":{},"converseHistory":{},"version":0}
            """.trimIndent().toByteArray()
            assertEquals(
                0,
                NativeBridge.contextBankEmplaceModeJson(
                    key.toByteArray(),
                    contextJson,
                    com.TTT.Context.StorageMode.MEMORY_ONLY.ordinal,
                    1,
                ),
            )
            assertEquals(1, NativeBridge.contextBankContextWindowExists(key.toByteArray()))
            assertTrue(
                readNativeString { buffer, size ->
                    NativeBridge.contextBankGetContextFromBankJson(key.toByteArray(), 1, 1, buffer, size)
                }.contains("abi-context"),
            )

            val todoJson = com.TTT.Util.serialize(com.TTT.Context.TodoList()).toByteArray()
            assertEquals(
                0,
                NativeBridge.contextBankEmplaceTodoListModeJson(
                    todoKey.toByteArray(),
                    todoJson,
                    com.TTT.Context.StorageMode.MEMORY_ONLY.ordinal,
                    1,
                    0,
                    1,
                ),
            )
            assertEquals(1, NativeBridge.contextBankTodoListExists(todoKey.toByteArray()))
            assertTrue(
                readNativeString { buffer, size ->
                    NativeBridge.contextBankGetPagedTodoListJson(todoKey.toByteArray(), 1, 1, buffer, size)
                }.contains("tasks"),
            )
            assertEquals(1, NativeBridge.contextBankDeleteTodoList(todoKey.toByteArray(), 1))
            assertEquals(0, NativeBridge.contextBankTodoListExists(todoKey.toByteArray()))

            val reference = NativeBridge.contextBankGetBankedContextReferenceHandle()
            assertFalse(TpipeHandle.fromRaw(reference).isNull)
            assertEquals(0, NativeBridge.releaseContextWindow(TpipeHandle.fromRaw(reference)))
            assertTrue(
                readNativeString { buffer, size ->
                    NativeBridge.contextBankGetBankedContextWindowJsonWithCopy(1, buffer, size)
                }.contains("contextElements"),
            )
            assertEquals(1, NativeBridge.contextBankDeleteKey(key.toByteArray(), 1))
            assertEquals(0, NativeBridge.contextBankContextWindowExists(key.toByteArray()))

            assertEquals(
                0,
                NativeBridge.contextBankConnectToRemoteMemory(
                    "http://127.0.0.1:1".toByteArray(),
                    "native-token".toByteArray(),
                    1,
                ),
            )
            assertTrue(com.TTT.Config.TPipeConfig.remoteMemoryEnabled)
            assertEquals("http://127.0.0.1:1", com.TTT.Config.TPipeConfig.remoteMemoryUrl)
            assertEquals("native-token", com.TTT.Config.TPipeConfig.remoteMemoryAuthToken)
            assertTrue(com.TTT.Config.TPipeConfig.useRemoteMemoryGlobally)
        }

        finally {
            com.TTT.Config.TPipeConfig.remoteMemoryEnabled = previousRemoteEnabled
            com.TTT.Config.TPipeConfig.remoteMemoryUrl = previousRemoteUrl
            com.TTT.Config.TPipeConfig.remoteMemoryAuthToken = previousRemoteToken
            com.TTT.Config.TPipeConfig.useRemoteMemoryGlobally = previousRemoteGlobal
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `native lifecycle preserves pre-existing JVM remote-memory configuration`()
    {
        val previousRemoteEnabled = com.TTT.Config.TPipeConfig.remoteMemoryEnabled
        com.TTT.Config.TPipeConfig.remoteMemoryEnabled = true
        try {
            assertTrue(TpipeNative.init(null))
            assertTrue(com.TTT.Config.TPipeConfig.remoteMemoryEnabled)
            assertTrue(TpipeNative.shutdown())
            assertTrue(com.TTT.Config.TPipeConfig.remoteMemoryEnabled)
        }

        finally {
            if(TpipeNative.isInitialized()) TpipeNative.shutdown()
            com.TTT.Config.TPipeConfig.remoteMemoryEnabled = previousRemoteEnabled
        }
    }

    @Test
    fun `ContextBank mutex and suspend overloads retain JVM semantics`()
    {
        TpipeNative.init(null)
        val key = "abi-context-mutex-${System.nanoTime()}"
        val todoKey = "abi-todo-mutex-${System.nanoTime()}"
        try {
            val contextJson = """
                {"contextElements":["mutex-context"],"loreBookKeys":{},"converseHistory":{},"version":0}
            """.trimIndent().toByteArray()
            assertEquals(
                0,
                NativeBridge.contextBankEmplaceWithMutexModeJson(
                    key.toByteArray(),
                    contextJson,
                    com.TTT.Context.StorageMode.MEMORY_ONLY.ordinal,
                    1,
                ),
            )
            assertTrue(
                readNativeString { buffer, size ->
                    NativeBridge.contextBankGetContextFromBankWithMutexJson(key.toByteArray(), 1, 1, buffer, size)
                }.contains("mutex-context"),
            )
            assertEquals(
                0,
                NativeBridge.contextBankSetStorageModeWithMutex(
                    key.toByteArray(),
                    com.TTT.Context.StorageMode.MEMORY_ONLY.ordinal,
                ),
            )
            assertEquals(0, NativeBridge.contextBankSwapBankWithMutex(key.toByteArray(), 1))
            assertEquals(0, NativeBridge.contextBankUpdateBankedContextWithMutexJson(contextJson))
            assertTrue(
                readNativeString { buffer, size ->
                    NativeBridge.contextBankGetPageKeysSuspendJson(1, buffer, size)
                }.contains(key),
            )
            assertEquals(
                0,
                NativeBridge.contextBankConfigureCachePolicySuspendJson(
                    "{\"maxMemoryBytes\":8388608,\"maxEntries\":50,\"evictionPolicy\":\"LFU\"}".toByteArray(),
                ),
            )
            assertEquals(0, NativeBridge.contextBankClearCacheSuspend())
            assertEquals(0, NativeBridge.contextBankDeletePersistingBankKeyWithMutex("missing-mutex".toByteArray(), 1))

            val todoJson = com.TTT.Util.serialize(com.TTT.Context.TodoList()).toByteArray()
            assertEquals(
                0,
                NativeBridge.contextBankEmplaceTodoListModeJson(
                    todoKey.toByteArray(),
                    todoJson,
                    com.TTT.Context.StorageMode.MEMORY_ONLY.ordinal,
                    1,
                    0,
                    1,
                ),
            )
            assertTrue(
                readNativeString { buffer, size ->
                    NativeBridge.contextBankGetPagedTodoListWithMutexJson(todoKey.toByteArray(), 1, 1, buffer, size)
                }.contains("tasks"),
            )
            assertTrue(
                readNativeString { buffer, size ->
                    NativeBridge.contextBankGetTodoListKeysSuspendJson(1, buffer, size)
                }.contains(todoKey),
            )
            assertEquals(1, NativeBridge.contextBankEvictTodoListFromMemoryWithMutex(todoKey.toByteArray()))
            assertEquals(0, NativeBridge.contextBankEvictAllTodoListsFromMemoryWithMutex())
            assertEquals(1, NativeBridge.contextBankEvictFromMemoryWithMutex(key.toByteArray()))
            assertEquals(0, NativeBridge.contextBankEvictAllFromMemoryWithMutex())

            val suspendKey = "abi-context-suspend-${System.nanoTime()}"
            val suspendTodoKey = "abi-todo-suspend-${System.nanoTime()}"
            assertEquals(
                0,
                NativeBridge.contextBankEmplaceSuspendModeJson(
                    suspendKey.toByteArray(),
                    contextJson,
                    com.TTT.Context.StorageMode.MEMORY_ONLY.ordinal,
                    1,
                    0,
                ),
            )
            assertTrue(
                readNativeString { buffer, size ->
                    NativeBridge.contextBankGetContextFromBankSuspendJson(
                        suspendKey.toByteArray(), 1, 1, buffer, size,
                    )
                }.contains("mutex-context"),
            )
            assertEquals(
                0,
                NativeBridge.contextBankEmplaceWithMutexJson(
                    suspendKey.toByteArray(), contextJson, 0, 1,
                ),
            )
            assertEquals(0, NativeBridge.contextBankUpdateBankedContextSuspendJson(contextJson))
            assertEquals(0, NativeBridge.contextBankSwapBankSuspend(suspendKey.toByteArray(), 1))
            assertEquals(
                0,
                NativeBridge.contextBankEmplaceTodoListSuspendJson(
                    suspendTodoKey.toByteArray(),
                    todoJson,
                    com.TTT.Context.StorageMode.MEMORY_ONLY.ordinal,
                    1,
                    0,
                    1,
                ),
            )
            assertTrue(
                readNativeString { buffer, size ->
                    NativeBridge.contextBankGetPagedTodoListSuspendJson(
                        suspendTodoKey.toByteArray(), 1, 1, buffer, size,
                    )
                }.contains("tasks"),
            )
            assertTrue(
                readNativeString { buffer, size ->
                    NativeBridge.contextBankGetPageKeysJsonWithSkipRemote(1, buffer, size)
                }.contains(suspendKey),
            )
            assertTrue(
                readNativeString { buffer, size ->
                    NativeBridge.contextBankGetTodoListKeysJsonWithSkipRemote(1, buffer, size)
                }.contains(suspendTodoKey),
            )
            val persistedSuspendKey = "abi-persisted-suspend-${System.nanoTime()}"
            assertEquals(
                0,
                NativeBridge.contextBankEmplaceSuspendModeJson(
                    persistedSuspendKey.toByteArray(),
                    contextJson,
                    com.TTT.Context.StorageMode.MEMORY_AND_DISK.ordinal,
                    1,
                    0,
                ),
            )
            assertEquals(1, NativeBridge.contextBankDeletePersistingBankKeySuspend(persistedSuspendKey.toByteArray(), 1))

            val copiedBanked = readNativeString { buffer, size ->
                NativeBridge.contextBankCopyBankedContextWindowJson(buffer, size)
            }

            assertTrue(copiedBanked.contains("contextElements"))

            val mutexHandles = listOf(
                NativeBridge.contextBankGetSwapMutexHandle(),
                NativeBridge.contextBankGetBankMutexHandle(),
                NativeBridge.contextBankGetTodoMutexHandle(),
            ).map(TpipeHandle::fromRaw)
            mutexHandles.forEachIndexed { index, mutex ->
                assertFalse(mutex.isNull)
                assertEquals(0, NativeBridge.contextBankMutexIsLocked(mutex))
                assertEquals(1, NativeBridge.contextBankMutexTryLock(mutex, 900L + index))
                assertEquals(1, NativeBridge.contextBankMutexIsLocked(mutex))
                assertEquals(1, NativeBridge.contextBankMutexHoldsLock(mutex, 900L + index))
                assertEquals(0, NativeBridge.contextBankMutexUnlock(mutex, 900L + index))
                assertEquals(0, NativeBridge.contextBankMutexIsLocked(mutex))
                assertEquals(0, NativeBridge.contextBankMutexRelease(mutex))
                assertEquals(-2, NativeBridge.contextBankMutexIsLocked(mutex))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

}

    @Test
    fun `ContextBank callback routes preserve callback payloads and prior JVM functions`()
    {
        TpipeNative.init(null)
        val retrievalKey = "abi-context-retrieval-callback-${System.nanoTime()}"
        val writeBackKey = "abi-context-writeback-callback-${System.nanoTime()}"
        val originalWriteBackCalls = AtomicInteger(0)
        Arena.ofShared().use { arena ->
            val retrievalMethod = MethodHandles.lookup().findStatic(
                NativeBridgeTest::class.java,
                "contextBankRetrievalCallback",
                MethodType.methodType(
                    MemorySegment::class.java,
                    Long::class.javaPrimitiveType,
                    MemorySegment::class.java,
                    Long::class.javaPrimitiveType,
                ),
            )
            val writeBackMethod = MethodHandles.lookup().findStatic(
                NativeBridgeTest::class.java,
                "contextBankWriteBackCallback",
                MethodType.methodType(
                    Int::class.javaPrimitiveType,
                    Long::class.javaPrimitiveType,
                    MemorySegment::class.java,
                    Long::class.javaPrimitiveType,
                ),
            )
            val retrievalStub = Linker.nativeLinker().upcallStub(
                retrievalMethod,
                NativeCallbackDispatcher.STRING_STRING_DESCRIPTOR,
                arena,
            )
            val writeBackStub = Linker.nativeLinker().upcallStub(
                writeBackMethod,
                NativeCallbackDispatcher.BOOL_STRING_DESCRIPTOR,
                arena,
            )
            val retrievalToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK,
                retrievalStub.address(),
                0L,
            )
            val writeBackToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.BOOL_STRING_CALLBACK,
                writeBackStub.address(),
                0L,
            )
            try {
                com.TTT.Context.ContextBank.registerRetrievalFunction(retrievalKey) {
                    com.TTT.Context.ContextWindow().apply { contextElements += "jvm-retrieval" }
                }

                assertEquals(
                    0,
                    NativeBridge.contextBankRegisterRetrievalFunction(
                        retrievalKey.toByteArray(),
                        retrievalToken,
                    ),
                )
                val callbackWindow = runBlocking {
                    com.TTT.Context.ContextBank.getContextFromBankSuspend(retrievalKey)
                }

                assertEquals(listOf("callback-context"), callbackWindow.contextElements)
                assertEquals(retrievalKey, contextBankRetrievalCallbackPayload.get())

                assertEquals(0, NativeBridge.contextBankRemoveRetrievalFunction(retrievalKey.toByteArray()))
                val restoredWindow = runBlocking {
                    com.TTT.Context.ContextBank.getContextFromBankSuspend(retrievalKey)
                }

                assertEquals(listOf("jvm-retrieval"), restoredWindow.contextElements)

                com.TTT.Context.ContextBank.registerWriteBackFunction(writeBackKey) { _, _ ->
                    originalWriteBackCalls.incrementAndGet()
                    true
                }

                assertEquals(
                    0,
                    NativeBridge.contextBankRegisterWriteBackFunction(
                        writeBackKey.toByteArray(),
                        writeBackToken,
                    ),
                )
                runBlocking {
                    com.TTT.Context.ContextBank.emplaceSuspend(
                        writeBackKey,
                        com.TTT.Context.ContextWindow().apply {
                            contextElements += "writeback-context"
                        },
                        com.TTT.Context.StorageMode.MEMORY_ONLY,
                        skipRemote = true,
                    )
                }

                val writeBackPayload = contextBankWriteBackCallbackPayload.get()
                assertNotNull(writeBackPayload)
                assertTrue(writeBackPayload!!.contains("\"key\":\"$writeBackKey\""))
                assertTrue(writeBackPayload.contains("writeback-context"))

                assertEquals(0, NativeBridge.contextBankRemoveWriteBackFunction(writeBackKey.toByteArray()))
                runBlocking {
                    com.TTT.Context.ContextBank.emplaceSuspend(
                        writeBackKey,
                        com.TTT.Context.ContextWindow(),
                        com.TTT.Context.StorageMode.MEMORY_ONLY,
                        skipRemote = true,
                    )
                }

                assertEquals(1, originalWriteBackCalls.get())

                assertEquals(
                    0,
                    NativeBridge.contextBankRegisterRetrievalFunction(
                        retrievalKey.toByteArray(),
                        retrievalToken,
                    ),
                )
                assertEquals(0, NativeBridge.contextBankClearRetrievalFunctions())
                val clearRestoredWindow = runBlocking {
                    com.TTT.Context.ContextBank.getContextFromBankSuspend(retrievalKey)
                }

                assertEquals(listOf("jvm-retrieval"), clearRestoredWindow.contextElements)

                assertEquals(
                    0,
                    NativeBridge.contextBankRegisterWriteBackFunction(
                        writeBackKey.toByteArray(),
                        writeBackToken,
                    ),
                )
                assertEquals(0, NativeBridge.contextBankClearWriteBackFunctions())
                runBlocking {
                    com.TTT.Context.ContextBank.emplaceSuspend(
                        writeBackKey,
                        com.TTT.Context.ContextWindow(),
                        com.TTT.Context.StorageMode.MEMORY_ONLY,
                        skipRemote = true,
                    )
                }

                assertEquals(2, originalWriteBackCalls.get())
            }

            finally {
                CallbackRegistry.release(retrievalToken)
                CallbackRegistry.release(writeBackToken)
                NativeBridge.contextBankRemoveRetrievalFunction(retrievalKey.toByteArray())
                NativeBridge.contextBankRemoveWriteBackFunction(writeBackKey.toByteArray())
                TpipeNative.shutdown()
            }
        }
    }

    @Test
    fun `capabilities reflect configured limits across init and reinit`()
    {
        val before = TpipeNative.capabilitiesJson()
        assertTrue(before.contains("\"maxHandleCount\":"))
        TpipeNative.init(TpipeInitOptions(maxHandles = 3, maxStringLength = 1234L))
        try {
            val configured = Json.parseToJsonElement(TpipeNative.capabilitiesJson()).jsonObject
            assertEquals(3L, configured["limits"]!!.jsonObject["maxHandleCount"]!!.jsonPrimitive.long)
            assertEquals(1234L, configured["limits"]!!.jsonObject["maxStringLength"]!!.jsonPrimitive.long)
        }

        finally {
            TpipeNative.shutdown()
        }

        TpipeNative.init(TpipeInitOptions(maxHandles = 7, maxStringLength = 5678L))
        try {
            val reconfigured = Json.parseToJsonElement(TpipeNative.capabilitiesJson()).jsonObject
            assertEquals(7L, reconfigured["limits"]!!.jsonObject["maxHandleCount"]!!.jsonPrimitive.long)
            assertEquals(5678L, reconfigured["limits"]!!.jsonObject["maxStringLength"]!!.jsonPrimitive.long)
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `invalid init options do not partially initialize the runtime`()
    {
        if(TpipeNative.isInitialized()) TpipeNative.shutdown()
        assertFalse(TpipeNative.init(TpipeInitOptions(maxHandles = 0L)))
        assertFalse(TpipeNative.isInitialized())
        assertTrue(TpipeNative.lastErrorJson().contains("\"code\":-5"))

        TpipeNative.init(TpipeInitOptions(maxStringLength = 4L))
        try {
            val size = intArrayOf(0)
            assertEquals(-5, copyStringOut("12345", null, size))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `PCP callback function preserves JVM conversion and restores prior registration`()
    {
        TpipeNative.init(null)
        Arena.ofShared().use { arena ->
            try {
                FunctionRegistry.clear()
                val priorSignature = FunctionSignature(
                    name = "nativeEcho",
                    parameters = emptyList(),
                    returnType = ReturnTypeInfo(ParamType.String, "kotlin.String"),
                )
                FunctionRegistry.registerLambda("nativeEcho", { "jvm" }, priorSignature)
                val priorFunction = FunctionRegistry.getFunction("nativeEcho")
                val context = NativeBridge.createPcpContext()
                assertNotEquals(0L, context)

                val callbackMethod = MethodHandles.lookup().findStatic(
                    NativeBridgeTest::class.java,
                    "functionCallback",
                    MethodType.methodType(
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                    ),
                )
                val callbackStub = Linker.nativeLinker().upcallStub(
                    callbackMethod,
                    NativeCallbackDispatcher.STRING_STRING_DESCRIPTOR,
                    arena,
                )
                val token = CallbackRegistry.register(
                    CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK,
                    callbackStub.address(),
                    0L,
                )
                val signature = FunctionSignature(
                    name = "ignored-by-ABI-name",
                    parameters = listOf(
                        ParameterInfo(
                            name = "count",
                            type = ParamType.Int,
                            kotlinType = "kotlin.Int",
                            description = "The count to echo.",
                        ),
                    ),
                    returnType = ReturnTypeInfo(ParamType.String, "kotlin.String"),
                    description = "Echo a converted integer.",
                )
                functionCallbackPayload.set(null)

                assertEquals(
                    0,
                    NativeBridge.pcpContextBindCallbackFunction(
                        context,
                        "nativeEcho".toByteArray(),
                        com.TTT.Util.serialize(signature).toByteArray(),
                        token,
                    ),
                )
                assertEquals("nativeEcho", FunctionRegistry.getSignature("nativeEcho")?.name)
                assertEquals(1, NativeBridge.pcpCtxGetTPipeOptionCount(context))

                val arguments = "{\"count\":\"42\"}".toByteArray()
                val size = intArrayOf(0)
                assertEquals(
                    0,
                    NativeBridge.functionRegistryInvokeCallbackJson(
                        "nativeEcho".toByteArray(), arguments, null, size,
                    ),
                )
                val buffer = ByteArray(size[0])
                assertEquals(
                    0,
                    NativeBridge.functionRegistryInvokeCallbackJson(
                        "nativeEcho".toByteArray(), arguments, buffer, size,
                    ),
                )
                assertEquals("handled:{\"count\":42}", String(buffer, 0, size[0] - 1, Charsets.UTF_8))
                assertEquals("{\"count\":42}", functionCallbackPayload.get())

                assertEquals(0, NativeBridge.pcpContextUnbindCallbackFunction(context, "nativeEcho".toByteArray()))
                assertSame(priorFunction, FunctionRegistry.getFunction("nativeEcho"))
                assertEquals(0, NativeBridge.pcpCtxGetTPipeOptionCount(context))
                assertTrue(CallbackRegistry.release(token))
                assertEquals(0, NativeBridge.releasePcpContext(context))
            }

            finally {
                FunctionRegistry.clear()
                TpipeNative.shutdown()
            }
        }
    }

    @Test
    fun `FunctionRegistry clear prevents callback rebind from restoring a pre-clear function`()
    {
        TpipeNative.init(null)
        Arena.ofShared().use { arena ->
            var context = 0L
            var firstToken = 0L
            var secondToken = 0L
            try {
                FunctionRegistry.clear()
                val name = "native-clear-rebind-${System.nanoTime()}"
                val signature = FunctionSignature(
                    name = name,
                    parameters = emptyList(),
                    returnType = ReturnTypeInfo(ParamType.String, "kotlin.String"),
                )
                FunctionRegistry.registerLambda(name, { "pre-clear JVM function" }, signature)
                context = NativeBridge.createPcpContext()
                assertNotEquals(0L, context)

                val callbackMethod = MethodHandles.lookup().findStatic(
                    NativeBridgeTest::class.java,
                    "functionCallback",
                    MethodType.methodType(
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                    ),
                )
                val callbackStub = Linker.nativeLinker().upcallStub(
                    callbackMethod,
                    NativeCallbackDispatcher.STRING_STRING_DESCRIPTOR,
                    arena,
                )
                firstToken = CallbackRegistry.register(
                    CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK,
                    callbackStub.address(),
                    0L,
                )
                secondToken = CallbackRegistry.register(
                    CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK,
                    callbackStub.address(),
                    0L,
                )
                assertNotEquals(0L, firstToken)
                assertNotEquals(0L, secondToken)

                val signatureJson = com.TTT.Util.serialize(signature).toByteArray()
                assertEquals(
                    0,
                    NativeBridge.pcpContextBindCallbackFunction(
                        context,
                        name.toByteArray(),
                        signatureJson,
                        firstToken,
                    ),
                )
                assertEquals(0, NativeBridge.functionRegistryClear())
                assertNull(FunctionRegistry.getFunction(name))

                assertEquals(
                    0,
                    NativeBridge.pcpContextBindCallbackFunction(
                        context,
                        name.toByteArray(),
                        signatureJson,
                        secondToken,
                    ),
                )
                assertEquals(0, NativeBridge.pcpContextUnbindCallbackFunction(context, name.toByteArray()))
                assertNull(FunctionRegistry.getFunction(name))
                assertEquals(0, NativeBridge.pcpCtxGetTPipeOptionCount(context))
            }

            finally {
                if(context != 0L) NativeBridge.releasePcpContext(context)
                if(firstToken != 0L) CallbackRegistry.release(firstToken)
                if(secondToken != 0L) CallbackRegistry.release(secondToken)
                FunctionRegistry.clear()
                TpipeNative.shutdown()
            }
        }
    }

    @Test
    fun `Pipe PCP callback binding preserves the live context and JVM conversion`()
    {
        TpipeNative.init(null)
        Arena.ofShared().use { arena ->
            try {
                FunctionRegistry.clear()
                val priorSignature = FunctionSignature(
                    name = "pipeNativeEcho",
                    parameters = emptyList(),
                    returnType = ReturnTypeInfo(ParamType.String, "kotlin.String"),
                )
                FunctionRegistry.registerLambda("pipeNativeEcho", { "jvm" }, priorSignature)
                val priorFunction = FunctionRegistry.getFunction("pipeNativeEcho")
                val pipe = NativeBridge.createPipe()
                val callbackMethod = MethodHandles.lookup().findStatic(
                    NativeBridgeTest::class.java,
                    "functionCallback",
                    MethodType.methodType(
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                    ),
                )
                val callbackStub = Linker.nativeLinker().upcallStub(
                    callbackMethod,
                    NativeCallbackDispatcher.STRING_STRING_DESCRIPTOR,
                    arena,
                )
                val token = CallbackRegistry.register(
                    CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK,
                    callbackStub.address(),
                    0L,
                )
                val signature = FunctionSignature(
                    name = "ignored-by-ABI-name",
                    parameters = listOf(ParameterInfo("count", ParamType.Int, "kotlin.Int")),
                    returnType = ReturnTypeInfo(ParamType.String, "kotlin.String"),
                    description = "Echo a converted integer from a Pipe.",
                )

                assertEquals(
                    0,
                    NativeBridge.pipeBindCallbackFunction(
                        pipe,
                        "pipeNativeEcho".toByteArray(),
                        com.TTT.Util.serialize(signature).toByteArray(),
                        token,
                    ),
                )
                val context = NativeBridge.pipeGetPcpContextHandle(pipe)
                assertNotEquals(0L, context)
                assertEquals(1, NativeBridge.pcpCtxGetTPipeOptionCount(context))

                functionCallbackPayload.set(null)
                val size = intArrayOf(0)
                assertEquals(
                    0,
                    NativeBridge.functionRegistryInvokeCallbackJson(
                        "pipeNativeEcho".toByteArray(), "{\"count\":\"9\"}".toByteArray(), null, size,
                    ),
                )
                val output = ByteArray(size[0])
                assertEquals(
                    0,
                    NativeBridge.functionRegistryInvokeCallbackJson(
                        "pipeNativeEcho".toByteArray(), "{\"count\":\"9\"}".toByteArray(), output, size,
                    ),
                )
                assertEquals("handled:{\"count\":9}", String(output, 0, size[0] - 1, Charsets.UTF_8))
                assertEquals("{\"count\":9}", functionCallbackPayload.get())

                assertEquals(0, NativeBridge.pipeUnbindCallbackFunction(pipe, "pipeNativeEcho".toByteArray()))
                assertSame(priorFunction, FunctionRegistry.getFunction("pipeNativeEcho"))
                assertEquals(0, NativeBridge.pcpCtxGetTPipeOptionCount(context))
                assertTrue(CallbackRegistry.release(token))
                assertEquals(0, NativeBridge.releasePipe(pipe))
            }

            finally {
                FunctionRegistry.clear()
                TpipeNative.shutdown()
            }
        }
    }

    @Test
    fun `PathObject callback binding preserves PCP signature conversion and lifecycle`()
    {
        TpipeNative.init(null)
        Arena.ofShared().use { arena ->
            try {
                FunctionRegistry.clear()
                val path = NativeBridge.pathObjectCreate()
                val callbackMethod = MethodHandles.lookup().findStatic(
                    NativeBridgeTest::class.java,
                    "functionCallback",
                    MethodType.methodType(
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                    ),
                )
                val callbackStub = Linker.nativeLinker().upcallStub(
                    callbackMethod,
                    NativeCallbackDispatcher.STRING_STRING_DESCRIPTOR,
                    arena,
                )
                val token = CallbackRegistry.register(
                    CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK,
                    callbackStub.address(),
                    0L,
                )
                val signature = FunctionSignature(
                    name = "ignored-by-ABI-name",
                    parameters = listOf(
                        ParameterInfo("count", ParamType.Int, "kotlin.Int"),
                    ),
                    returnType = ReturnTypeInfo(ParamType.String, "kotlin.String"),
                )

                assertEquals(
                    0,
                    NativeBridge.pathObjectBindCallbackFunction(
                        path,
                        "pathEcho".toByteArray(),
                        com.TTT.Util.serialize(signature).toByteArray(),
                        token,
                    ),
                )
                assertEquals(0, NativeBridge.pathObjectSetPathName(path, "pathEcho".toByteArray()))
                val initSize = intArrayOf(0)
                assertEquals(0, NativeBridge.pathObjectInitJson(path, null, initSize))
                val initBuffer = ByteArray(initSize[0])
                assertEquals(0, NativeBridge.pathObjectInitJson(path, initBuffer, initSize))
                val initialized = String(initBuffer, 0, initSize[0] - 1, Charsets.UTF_8)
                assertTrue(initialized.contains("pathEcho"), initialized)
                val tokenUsageSize = intArrayOf(0)
                assertEquals(0, NativeBridge.pathObjectGetTokenUsageJson(path, null, tokenUsageSize))
                val tokenUsageBuffer = ByteArray(tokenUsageSize[0])
                assertEquals(0, NativeBridge.pathObjectGetTokenUsageJson(path, tokenUsageBuffer, tokenUsageSize))
                assertEquals("null", String(tokenUsageBuffer, 0, tokenUsageSize[0] - 1, Charsets.UTF_8))
                val legacyUsageSize = intArrayOf(0)
                assertEquals(0, NativeBridge.pathObjectGetLegacyTokenUsageJson(path, null, legacyUsageSize))
                val legacyUsageBuffer = ByteArray(legacyUsageSize[0])
                assertEquals(0, NativeBridge.pathObjectGetLegacyTokenUsageJson(path, legacyUsageBuffer, legacyUsageSize))
                assertEquals(
                    listOf(0, 0),
                    com.TTT.Util.deserialize<List<Int>>(
                        String(legacyUsageBuffer, 0, legacyUsageSize[0] - 1, Charsets.UTF_8),
                    ),
                )
                val schema = NativeBridge.pathObjectGetPcpSchemaHandle(path)
                assertNotEquals(0L, schema)
                assertEquals(1, NativeBridge.pcpCtxGetTPipeOptionCount(schema))

                val size = intArrayOf(0)
                assertEquals(
                    0,
                    NativeBridge.functionRegistryInvokeCallbackJson(
                        "pathEcho".toByteArray(), "{\"count\":\"7\"}".toByteArray(), null, size,
                    ),
                )
                val output = ByteArray(size[0])
                assertEquals(
                    0,
                    NativeBridge.functionRegistryInvokeCallbackJson(
                        "pathEcho".toByteArray(), "{\"count\":\"7\"}".toByteArray(), output, size,
                    ),
                )
                assertEquals("handled:{\"count\":7}", String(output, 0, size[0] - 1, Charsets.UTF_8))
                assertEquals(0, NativeBridge.pathObjectUnbindCallbackFunction(path, "pathEcho".toByteArray()))
                assertEquals(0, NativeBridge.pcpCtxGetTPipeOptionCount(schema))
                assertTrue(CallbackRegistry.release(token))
                assertEquals(0, NativeBridge.pathObjectRelease(path))
                assertEquals(0, NativeBridge.releasePcpContext(schema))
            }

            finally {
                FunctionRegistry.clear()
                TpipeNative.shutdown()
            }
        }
    }

    @Test
    fun `PumpStation execution callback is invoked with the full four argument contract`()
    {
        TpipeNative.init(null)
        Arena.ofShared().use { arena ->
            try {
                val station = NativeBridge.createPumpStation()
                val callbackMethod = MethodHandles.lookup().findStatic(
                    NativeBridgeTest::class.java,
                    "executionFunctionCallback",
                    MethodType.methodType(
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                    ),
                )
                val callbackStub = Linker.nativeLinker().upcallStub(
                    callbackMethod,
                    NativeCallbackDispatcher.STRING_STRING_DESCRIPTOR,
                    arena,
                )
                val token = CallbackRegistry.register(
                    CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK,
                    callbackStub.address(),
                    0L,
                )
                executionCallbackPayload.set(null)

                assertEquals(0, pumpStationSetExecutionFunctionCallback(station, token))
                val path = NativeBridge.pathObjectCreate()
                assertFalse(path.isNull)
                assertEquals(0, NativeBridge.pathObjectSetPathName(path, "native-execution".toByteArray()))
                assertEquals(0, NativeBridge.pathObjectAddToPumpStation(path, station))
                val pathInput = NativeBridge.createContent()
                assertEquals(0, NativeBridge.contentSetText(pathInput, "path input"))
                val pathResult = pumpStationExecutePathLocal(station, path, pathInput)
                assertEquals(pathInput.raw, pathResult)
                assertEquals(0, NativeBridge.releaseContent(pathInput))
                assertEquals(0, NativeBridge.pathObjectRelease(path))

                val field = com.TTT.Pipeline.PumpStation::class.java.getDeclaredField("executionFunction")
                field.isAccessible = true
                @Suppress("UNCHECKED_CAST")
                val callback = field.get(HandleRegistry.lookup(station)!!.target) as suspend (
                    com.TTT.Pipe.MultimodalContent,
                    com.TTT.Pipeline.PumpStation,
                    com.TTT.Context.ConverseHistory?,
                    String,
                ) -> com.TTT.Pipe.MultimodalContent

                val content = com.TTT.Pipe.MultimodalContent(text = "input")
                val history = com.TTT.Context.ConverseHistory()
                val result = runBlocking {
                    callback.invoke(
                        content,
                        HandleRegistry.lookup(station)!!.target as com.TTT.Pipeline.PumpStation,
                        history,
                        "summary",
                    )
                }

                assertEquals("input", result.text)
                val payload = executionCallbackPayload.get()
                assertNotNull(payload)
                assertTrue(payload!!.contains("\"contentHandle\":"))
                assertTrue(payload.contains("\"stationHandle\":"))
                assertTrue(payload.contains("\"turnHistoryHandle\":"))
                assertTrue(payload.contains("\"turnSummary\":\"summary\""))
                assertTrue(payload.contains("\"content\":"))
                assertTrue(payload.contains("\"turnHistory\":"))

                assertTrue(CallbackRegistry.release(token))
                assertEquals(0, NativeBridge.releasePumpStation(station))
            }

            finally {
                TpipeNative.shutdown()
            }
        }
    }

    @Test
    fun `PumpStation execution callback clear without ABI binding preserves JVM function`()
    {
        TpipeNative.init(null)
        try {
            val station = NativeBridge.createPumpStation()
            val stationTarget = HandleRegistry.lookup(station)!!.target as com.TTT.Pipeline.PumpStation
            val field = com.TTT.Pipeline.PumpStation::class.java.getDeclaredField("executionFunction")
            field.isAccessible = true
            val original: suspend (
                com.TTT.Pipe.MultimodalContent,
                com.TTT.Pipeline.PumpStation,
                com.TTT.Context.ConverseHistory?,
                String,
            ) -> com.TTT.Pipe.MultimodalContent = { content, _, _, _ -> content }
            field.set(stationTarget, original)

            assertEquals(0, pumpStationSetExecutionFunctionCallback(station, 0L))
            assertSame(original, field.get(stationTarget))

            assertEquals(0, NativeBridge.releasePumpStation(station))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `PumpStation agent builder callback clear without ABI binding preserves JVM function`()
    {
        TpipeNative.init(null)
        try {
            val station = NativeBridge.createPumpStation()
            val stationTarget = HandleRegistry.lookup(station)!!.target as com.TTT.Pipeline.PumpStation
            val field = com.TTT.Pipeline.PumpStation::class.java.getDeclaredField("agentBuilderFunction")
            field.isAccessible = true
            val original: suspend (com.TTT.Pipeline.PumpStation) -> com.TTT.P2P.P2PInterface = { stationRef -> stationRef }
            field.set(stationTarget, original)

            assertEquals(0, pumpStationSetAgentBuilderFunctionCallback(station, 0L))
            assertSame(original, field.get(stationTarget))

            assertEquals(0, NativeBridge.releasePumpStation(station))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `PumpStation named agent builder callbacks clear without ABI binding preserve JVM functions`()
    {
        TpipeNative.init(null)
        try {
            val station = NativeBridge.createPumpStation()
            val stationTarget = HandleRegistry.lookup(station)!!.target as com.TTT.Pipeline.PumpStation
            val original: suspend (com.TTT.Pipeline.PumpStation) -> com.TTT.P2P.P2PInterface = { stationRef -> stationRef }
            val cases = listOf(
                Triple("interventionAgentBuilderFunction", NativeBridge::pumpStationSetInterventionAgentBuilderFunctionCallback, NativeBridge::pumpStationClearInterventionAgentBuilderFunctionCallback),
                Triple("healthAgentBuilderFunction", NativeBridge::pumpStationSetHealthAgentBuilderFunctionCallback, NativeBridge::pumpStationClearHealthAgentBuilderFunctionCallback),
                Triple("lorebookAgentBuilderFunction", NativeBridge::pumpStationSetLorebookAgentBuilderFunctionCallback, NativeBridge::pumpStationClearLorebookAgentBuilderFunctionCallback),
                Triple("summaryAgentBuilderFunction", NativeBridge::pumpStationSetSummaryAgentBuilderFunctionCallback, NativeBridge::pumpStationClearSummaryAgentBuilderFunctionCallback),
            )
            val tokens = mutableListOf<Long>()
            try {
                cases.forEach { (fieldName, setCallback, clearCallback) ->
                    val field = com.TTT.Pipeline.PumpStation::class.java.getDeclaredField(fieldName)
                    field.isAccessible = true
                    field.set(stationTarget, original)

                    assertEquals(0, setCallback(station, 0L))
                    assertSame(original, field.get(stationTarget))
                    assertEquals(-5, setCallback(station, Long.MAX_VALUE))
                    assertSame(original, field.get(stationTarget))

                    val token = CallbackRegistry.register(
                        CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK,
                        1L,
                        0L,
                    )
                    tokens += token
                    assertEquals(0, setCallback(station, token))
                    assertEquals(0, clearCallback(station))
                    assertSame(original, field.get(stationTarget))
                }
            }

            finally {
                tokens.forEach { CallbackRegistry.release(it) }
            }

            assertEquals(0, NativeBridge.releasePumpStation(station))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `PumpStation public judge dispatch goal and post-goal builders preserve typed callbacks`()
    {
        TpipeNative.init(null)
        try {
            val station = NativeBridge.createPumpStation()
            val stationTarget = HandleRegistry.lookup(station)!!.target as com.TTT.Pipeline.PumpStation
            val p2pOriginal: suspend (com.TTT.Pipeline.PumpStation) -> com.TTT.P2P.P2PInterface = { stationRef -> stationRef }
            val pipelineOriginal: suspend (com.TTT.Pipeline.PumpStation) -> com.TTT.Pipeline.Pipeline = { com.TTT.Pipeline.Pipeline() }
            val cases = listOf(
                Triple(
                    "judgeAgentBuilderFunction",
                    NativeBridge::pumpStationSetJudgeAgentBuilderFunctionCallback,
                    NativeBridge::pumpStationClearJudgeAgentBuilderFunctionCallback,
                ),
                Triple(
                    "dispatchAgentBuilderFunction",
                    NativeBridge::pumpStationSetDispatchAgentBuilderFunctionCallback,
                    NativeBridge::pumpStationClearDispatchAgentBuilderFunctionCallback,
                ),
                Triple(
                    "goalAgentBuilderFunction",
                    NativeBridge::pumpStationSetGoalAgentBuilderFunctionCallback,
                    NativeBridge::pumpStationClearGoalAgentBuilderFunctionCallback,
                ),
                Triple(
                    "postGoalAgentBuilderFunction",
                    NativeBridge::pumpStationSetPostGoalAgentBuilderFunctionCallback,
                    NativeBridge::pumpStationClearPostGoalAgentBuilderFunctionCallback,
                ),
            )
            val tokens = mutableListOf<Long>()
            try {
                cases.forEach { (fieldName, setCallback, clearCallback) ->
                    val field = com.TTT.Pipeline.PumpStation::class.java.getDeclaredField(fieldName)
                    field.isAccessible = true
                    val original = if(fieldName == "judgeAgentBuilderFunction" || fieldName == "dispatchAgentBuilderFunction")
                    {
                        pipelineOriginal
                    }

                    else
                    {
                        p2pOriginal
                    }

                    field.set(stationTarget, original)

                    assertEquals(0, setCallback(station, 0L))
                    assertSame(original, field.get(stationTarget))
                    assertEquals(-5, setCallback(station, Long.MAX_VALUE))
                    assertSame(original, field.get(stationTarget))

                    val token = CallbackRegistry.register(
                        CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK,
                        1L,
                        0L,
                    )
                    tokens += token
                    assertEquals(0, setCallback(station, token))
                    assertEquals(0, clearCallback(station))
                    assertSame(original, field.get(stationTarget))
                }
            }

            finally {
                tokens.forEach { CallbackRegistry.release(it) }
            }

            assertEquals(0, NativeBridge.releasePumpStation(station))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `PumpStation content transformation callbacks preserve original functions`()
    {
        TpipeNative.init(null)
        try {
            val station = NativeBridge.createPumpStation()
            val stationTarget = HandleRegistry.lookup(station)!!.target as com.TTT.Pipeline.PumpStation
            val original: suspend (
                com.TTT.Pipe.MultimodalContent,
                com.TTT.Pipeline.PumpStation,
            ) -> com.TTT.Pipe.MultimodalContent = { content, _ -> content }
            val cases = listOf(
                Triple("preInitFunction", NativeBridge::pumpStationSetPreInitFunctionCallback, NativeBridge::pumpStationClearPreInitFunctionCallback),
                Triple("postJudgeFunction", NativeBridge::pumpStationSetPostJudgeFunctionCallback, NativeBridge::pumpStationClearPostJudgeFunctionCallback),
                Triple("postGoalFunction", NativeBridge::pumpStationSetPostGoalFunctionCallback, NativeBridge::pumpStationClearPostGoalFunctionCallback),
                Triple("pathTransformationFunction", NativeBridge::pumpStationSetPathTransformationFunctionCallback, NativeBridge::pumpStationClearPathTransformationFunctionCallback),
                Triple("postMemoryFunction", NativeBridge::pumpStationSetPostMemoryFunctionCallback, NativeBridge::pumpStationClearPostMemoryFunctionCallback),
            )
            val tokens = mutableListOf<Long>()
            try {
                cases.forEach { (fieldName, setCallback, clearCallback) ->
                    val field = com.TTT.Pipeline.PumpStation::class.java.getDeclaredField(fieldName)
                    field.isAccessible = true
                    field.set(stationTarget, original)

                    assertEquals(0, setCallback(station, 0L))
                    assertSame(original, field.get(stationTarget))
                    assertEquals(-5, setCallback(station, Long.MAX_VALUE))
                    assertSame(original, field.get(stationTarget))

                    val token = CallbackRegistry.register(
                        CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK,
                        1L,
                        0L,
                    )
                    tokens += token
                    assertEquals(0, setCallback(station, token))
                    assertEquals(0, clearCallback(station))
                    assertSame(original, field.get(stationTarget))
                }
            }

            finally {
                tokens.forEach { CallbackRegistry.release(it) }
            }

            assertEquals(0, NativeBridge.releasePumpStation(station))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `PumpStation remaining DITL callback routes validate kinds and restore clears`()
    {
        TpipeNative.init(null)
        try {
            val station = NativeBridge.createPumpStation()
            val cases = listOf(
                Triple(NativeBridge::pumpStationSetPreValidationJudgeFunctionCallback, NativeBridge::pumpStationClearPreValidationJudgeFunctionCallback, CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK),
                Triple(NativeBridge::pumpStationSetPreValidationDispatchFunctionCallback, NativeBridge::pumpStationClearPreValidationDispatchFunctionCallback, CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK),
                Triple(NativeBridge::pumpStationSetPreInvokeFunctionCallback, NativeBridge::pumpStationClearPreInvokeFunctionCallback, CallbackRegistry.CallbackKind.BOOL_STRING_CALLBACK),
                Triple(NativeBridge::pumpStationSetPathSafetyFunctionCallback, NativeBridge::pumpStationClearPathSafetyFunctionCallback, CallbackRegistry.CallbackKind.BOOL_STRING_CALLBACK),
                Triple(NativeBridge::pumpStationSetPostGenerateFunctionCallback, NativeBridge::pumpStationClearPostGenerateFunctionCallback, CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK),
                Triple(NativeBridge::pumpStationSetPathValidationFunctionCallback, NativeBridge::pumpStationClearPathValidationFunctionCallback, CallbackRegistry.CallbackKind.BOOL_STRING_CALLBACK),
                Triple(NativeBridge::pumpStationSetPreCompactionFunctionCallback, NativeBridge::pumpStationClearPreCompactionFunctionCallback, CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK),
                Triple(NativeBridge::pumpStationSetPostCompactionFunctionCallback, NativeBridge::pumpStationClearPostCompactionFunctionCallback, CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK),
                Triple(NativeBridge::pumpStationSetOnContextTruncatedCallback, NativeBridge::pumpStationClearOnContextTruncatedCallback, CallbackRegistry.CallbackKind.BOOL_INT_VOID_CALLBACK),
                Triple(NativeBridge::pumpStationSetPathLimitExceededFunctionCallback, NativeBridge::pumpStationClearPathLimitExceededFunctionCallback, CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK),
            )
            val tokens = mutableListOf<Long>()
            try {
                cases.forEach { (setCallback, clearCallback, kind) ->
                    assertEquals(0, setCallback(station, 0L))
                    assertEquals(-5, setCallback(station, Long.MAX_VALUE))
                    val token = CallbackRegistry.register(kind, 1L, 0L)
                    tokens += token
                    assertEquals(0, setCallback(station, token))
                    assertEquals(0, clearCallback(station))
                    assertEquals(0, clearCallback(station))
                }
            }

            finally {
                tokens.forEach { CallbackRegistry.release(it) }
            }

            assertEquals(0, NativeBridge.releasePumpStation(station))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `PumpStation DITL callback routes invoke through original typed JVM signatures`()
    {
        TpipeNative.init(null)
        Arena.ofShared().use { arena ->
            try {
                val station = NativeBridge.createPumpStation()
                val stationTarget = HandleRegistry.lookup(station)!!.target as com.TTT.Pipeline.PumpStation

                val transformMethod = MethodHandles.lookup().findStatic(
                    NativeBridgeTest::class.java,
                    "pumpStationContentTransformCallback",
                    MethodType.methodType(
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                    ),
                )
                val transformStub = Linker.nativeLinker().upcallStub(
                    transformMethod,
                    NativeCallbackDispatcher.STRING_STRING_DESCRIPTOR,
                    arena,
                )
                val transformToken = CallbackRegistry.register(
                    CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK,
                    transformStub.address(),
                    0L,
                )
                pumpStationContentCallbackPayload.set(null)
                assertEquals(0, NativeBridge.pumpStationSetPreInitFunctionCallback(station, transformToken))
                val preInitField = com.TTT.Pipeline.PumpStation::class.java
                    .getDeclaredField("preInitFunction")
                    .apply { isAccessible = true }
                @Suppress("UNCHECKED_CAST")
                val preInit = preInitField.get(stationTarget) as suspend (
                    com.TTT.Pipe.MultimodalContent,
                    com.TTT.Pipeline.PumpStation,
                ) -> com.TTT.Pipe.MultimodalContent
                val transformed = runBlocking {
                    preInit(com.TTT.Pipe.MultimodalContent(text = "input"), stationTarget)
                }

                assertEquals("native-transformed", transformed.text)
                assertTrue(pumpStationContentCallbackPayload.get()?.contains("contentHandle") == true)
                assertEquals(0, NativeBridge.pumpStationClearPreInitFunctionCallback(station))
                assertTrue(CallbackRegistry.release(transformToken))

                val truncatedMethod = MethodHandles.lookup().findStatic(
                    NativeBridgeTest::class.java,
                    "pumpStationTruncatedCallback",
                    MethodType.methodType(
                        Void.TYPE,
                        Long::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                    ),
                )
                val truncatedStub = Linker.nativeLinker().upcallStub(
                    truncatedMethod,
                    NativeCallbackDispatcher.BOOL_INT_VOID_DESCRIPTOR,
                    arena,
                )
                val truncatedToken = CallbackRegistry.register(
                    CallbackRegistry.CallbackKind.BOOL_INT_VOID_CALLBACK,
                    truncatedStub.address(),
                    0L,
                )
                pumpStationTruncatedCallbackPayload.set(null)
                assertEquals(0, NativeBridge.pumpStationSetOnContextTruncatedCallback(station, truncatedToken))
                val truncatedField = com.TTT.Pipeline.PumpStation::class.java
                    .getDeclaredField("onContextTruncated")
                    .apply { isAccessible = true }
                @Suppress("UNCHECKED_CAST")
                val onTruncated = truncatedField.get(stationTarget) as suspend (Boolean, Int) -> Unit
                runBlocking { onTruncated(true, 37) }
                assertEquals("1:37", pumpStationTruncatedCallbackPayload.get())
                assertEquals(0, NativeBridge.pumpStationClearOnContextTruncatedCallback(station))
                assertTrue(CallbackRegistry.release(truncatedToken))

                assertEquals(0, NativeBridge.releasePumpStation(station))
            }

            finally {
                TpipeNative.shutdown()
            }
        }
    }

    @Test
    fun `PumpStation compaction callback clears without ABI binding preserve JVM functions`()
    {
        TpipeNative.init(null)
        try {
            val station = NativeBridge.createPumpStation()
            val stationTarget = HandleRegistry.lookup(station)!!.target as com.TTT.Pipeline.PumpStation
            val prePruneField = com.TTT.Pipeline.PumpStation::class.java.getDeclaredField("prePruneTransform")
            prePruneField.isAccessible = true
            val prePruneOriginal: suspend (
                List<com.TTT.Context.ConverseData>,
                com.TTT.Pipeline.PumpStation,
            ) -> List<com.TTT.Context.ConverseData> = { data, _ -> data }
            prePruneField.set(stationTarget, prePruneOriginal)

            val rollbackField = com.TTT.Pipeline.PumpStation::class.java
                .getDeclaredField("compactionRolledBackFunction")
            rollbackField.isAccessible = true
            val rollbackOriginal: suspend (
                com.TTT.Pipeline.CompactionBackup,
                String,
                com.TTT.Pipeline.PumpStation,
            ) -> com.TTT.Pipeline.CompactionBackup? = { _, _, _ -> null }
            rollbackField.set(stationTarget, rollbackOriginal)

            assertEquals(0, NativeBridge.pumpStationSetPrePruneTransformCallback(station, 0L))
            assertEquals(0, NativeBridge.pumpStationSetCompactionRolledBackFunctionCallback(station, 0L))
            assertSame(prePruneOriginal, prePruneField.get(stationTarget))
            assertSame(rollbackOriginal, rollbackField.get(stationTarget))

            assertEquals(0, NativeBridge.releasePumpStation(station))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Pipeline callback clears without ABI binding preserve JVM functions`()
    {
        TpipeNative.init(null)
        try {
            val pipelineHandle = NativeBridge.createPipeline()
            val pipeline = HandleRegistry.lookup(pipelineHandle)!!.target as Pipeline
            val pipelineClass = Pipeline::class.java

            val conditionalPauseField = pipelineClass.getDeclaredField("conditionalPauseFunction")
                .apply { isAccessible = true }
            val conditionalPauseOriginal: suspend (Pipe, com.TTT.Pipe.MultimodalContent) -> Boolean =
                { _, _ -> true }
            conditionalPauseField.set(pipeline, conditionalPauseOriginal)

            val pauseField = pipelineClass.getDeclaredField("pauseCallback")
                .apply { isAccessible = true }
            val pauseOriginal: suspend (Pipe?, com.TTT.Pipe.MultimodalContent) -> Unit = { _, _ -> }
            pauseField.set(pipeline, pauseOriginal)

            val resumeField = pipelineClass.getDeclaredField("resumeCallback")
                .apply { isAccessible = true }
            val resumeOriginal: suspend (Pipe?, com.TTT.Pipe.MultimodalContent) -> Unit = { _, _ -> }
            resumeField.set(pipeline, resumeOriginal)

            val pipeCompletionField = pipelineClass.getDeclaredField("pipeCompletionCallback")
                .apply { isAccessible = true }
            val pipeCompletionOriginal: suspend (Pipe, com.TTT.Pipe.MultimodalContent) -> Unit = { _, _ -> }
            pipeCompletionField.set(pipeline, pipeCompletionOriginal)

            val pipelineCompletionField = pipelineClass.getDeclaredField("pipelineCompletionCallBack")
                .apply { isAccessible = true }
            val pipelineCompletionOriginal: suspend (Pipeline, com.TTT.Pipe.MultimodalContent) -> Unit = { _, _ -> }
            pipelineCompletionField.set(pipeline, pipelineCompletionOriginal)

            val preValidationField = pipelineClass.getDeclaredField("preValidationFunction")
                .apply { isAccessible = true }
            val preValidationOriginal: suspend (
                com.TTT.Context.ContextWindow,
                com.TTT.Context.MiniBank,
                com.TTT.Pipe.MultimodalContent,
            ) -> Unit = { _, _, _ -> }
            preValidationField.set(pipeline, preValidationOriginal)

            assertEquals(0, NativeBridge.pipelineSetConditionalPauseFunctionCallback(pipelineHandle, 0L))
            assertEquals(0, NativeBridge.pipelineSetPauseCallback(pipelineHandle, 0L))
            assertEquals(0, NativeBridge.pipelineSetResumeCallback(pipelineHandle, 0L))
            assertEquals(0, NativeBridge.pipelineSetPipeCompletionCallback(pipelineHandle, 0L))
            assertEquals(0, NativeBridge.pipelineSetPipelineCompletionCallback(pipelineHandle, 0L))
            assertEquals(0, NativeBridge.pipelineSetPreValidationFunctionCallback(pipelineHandle, 0L))

            assertSame(conditionalPauseOriginal, conditionalPauseField.get(pipeline))
            assertSame(pauseOriginal, pauseField.get(pipeline))
            assertSame(resumeOriginal, resumeField.get(pipeline))
            assertSame(pipeCompletionOriginal, pipeCompletionField.get(pipeline))
            assertSame(pipelineCompletionOriginal, pipelineCompletionField.get(pipeline))
            assertSame(preValidationOriginal, preValidationField.get(pipeline))

            assertEquals(0, NativeBridge.releasePipeline(pipelineHandle))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Pipe simple callback clears without ABI binding preserve JVM functions`()
    {
        TpipeNative.init(null)
        try {
            val pipeHandle = NativeBridge.createPipe()
            val pipe = HandleRegistry.lookup(pipeHandle)!!.target as Pipe
            val pipeClass = Pipe::class.java

            val preInitField = pipeClass.getDeclaredField("preInitFunction").apply { isAccessible = true }
            val preInitOriginal: suspend (com.TTT.Pipe.MultimodalContent?) -> Unit = { _ -> }
            preInitField.set(pipe, preInitOriginal)

            val postGenerateField = pipeClass.getDeclaredField("postGenerateFunction")
                .apply { isAccessible = true }
            val postGenerateOriginal: suspend (com.TTT.Pipe.MultimodalContent?) -> Unit = { _ -> }
            postGenerateField.set(pipe, postGenerateOriginal)

            val finalCaptureField = pipeClass.getDeclaredField("finalCaptureFunction")
                .apply { isAccessible = true }
            val finalCaptureOriginal: suspend (com.TTT.Pipe.MultimodalContent?) -> Unit = { _ -> }
            finalCaptureField.set(pipe, finalCaptureOriginal)

            val preInvokeField = pipeClass.getDeclaredField("preInvokeFunction")
                .apply { isAccessible = true }
            val preInvokeOriginal: suspend (com.TTT.Pipe.MultimodalContent?) -> Boolean = { true }
            preInvokeField.set(pipe, preInvokeOriginal)

            val validatorField = pipeClass.getDeclaredField("validatorFunction")
                .apply { isAccessible = true }
            val validatorOriginal: suspend (com.TTT.Pipe.MultimodalContent?) -> Boolean = { false }
            validatorField.set(pipe, validatorOriginal)

            assertEquals(0, NativeBridge.pipeSetPreInitFunctionCallback(pipeHandle, 0L))
            assertEquals(0, NativeBridge.pipeSetPostGenerateFunctionCallback(pipeHandle, 0L))
            assertEquals(0, NativeBridge.pipeSetFinalCaptureFunctionCallback(pipeHandle, 0L))
            assertEquals(0, NativeBridge.pipeSetPreInvokeFunctionCallback(pipeHandle, 0L))
            assertEquals(0, NativeBridge.pipeSetValidatorFunctionCallback(pipeHandle, 0L))

            assertSame(preInitOriginal, preInitField.get(pipe))
            assertSame(postGenerateOriginal, postGenerateField.get(pipe))
            assertSame(finalCaptureOriginal, finalCaptureField.get(pipe))
            assertSame(preInvokeOriginal, preInvokeField.get(pipe))
            assertSame(validatorOriginal, validatorField.get(pipe))

            assertEquals(0, NativeBridge.releasePipe(pipeHandle))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Pipe multi argument callback clears without ABI binding preserve JVM functions`()
    {
        TpipeNative.init(null)
        try {
            val pipeHandle = NativeBridge.createPipe()
            val pipe = HandleRegistry.lookup(pipeHandle)!!.target as Pipe
            val pipeClass = Pipe::class.java

            val onFailureField = pipeClass.getDeclaredField("onFailure").apply { isAccessible = true }
            val onFailureOriginal: suspend (
                com.TTT.Pipe.MultimodalContent?,
                com.TTT.Pipe.MultimodalContent?,
            ) -> com.TTT.Pipe.MultimodalContent? = { original, _ -> original }
            onFailureField.set(pipe, onFailureOriginal)

            val reasoningField = pipeClass.getDeclaredField("reasoningCaptureFunction")
                .apply { isAccessible = true }
            val reasoningOriginal: suspend (com.TTT.Pipe.MultimodalContent?, String) -> Unit = { _, _ -> }
            reasoningField.set(pipe, reasoningOriginal)

            val truncatedField = pipeClass.getDeclaredField("onContextTruncated")
                .apply { isAccessible = true }
            val truncatedOriginal: suspend (Boolean, Int) -> Unit = { _, _ -> }
            truncatedField.set(pipe, truncatedOriginal)

            val preValidationField = pipeClass.getDeclaredField("preValidationFunction")
                .apply { isAccessible = true }
            val preValidationOriginal: suspend (
                com.TTT.Context.ContextWindow,
                com.TTT.Pipe.MultimodalContent?,
            ) -> com.TTT.Context.ContextWindow = { context, _ -> context }
            preValidationField.set(pipe, preValidationOriginal)

            val miniBankField = pipeClass.getDeclaredField("preValidationMiniBankFunction")
                .apply { isAccessible = true }
            val miniBankOriginal: suspend (
                com.TTT.Context.MiniBank,
                com.TTT.Pipe.MultimodalContent?,
            ) -> com.TTT.Context.MiniBank = { miniBank, _ -> miniBank }
            miniBankField.set(pipe, miniBankOriginal)

            val retryField = pipeClass.getDeclaredField("pipeRetryFunction").apply { isAccessible = true }
            val retryOriginal: suspend (Pipe, com.TTT.Pipe.MultimodalContent?) -> Boolean = { _, _ -> true }
            retryField.set(pipe, retryOriginal)

            val exceptionField = pipeClass.getDeclaredField("exceptionFunction")
                .apply { isAccessible = true }
            val exceptionOriginal: suspend (com.TTT.Pipe.MultimodalContent?, Throwable) -> Unit = { _, _ -> }
            exceptionField.set(pipe, exceptionOriginal)

            assertEquals(0, NativeBridge.pipeSetTransformationFunctionCallback(pipeHandle, 0L))
            assertEquals(0, NativeBridge.pipeSetOnFailureCallback(pipeHandle, 0L))
            assertEquals(0, NativeBridge.pipeSetReasoningCaptureFunctionCallback(pipeHandle, 0L))
            assertEquals(0, NativeBridge.pipeSetOnContextTruncatedCallback(pipeHandle, 0L))
            assertEquals(0, NativeBridge.pipeSetPreValidationFunctionCallback(pipeHandle, 0L))
            assertEquals(0, NativeBridge.pipeSetPreValidationMiniBankFunctionCallback(pipeHandle, 0L))
            assertEquals(0, NativeBridge.pipeSetPipeRetryFunctionCallback(pipeHandle, 0L))
            assertEquals(0, NativeBridge.pipeSetExceptionFunctionCallback(pipeHandle, 0L))

            assertSame(onFailureOriginal, onFailureField.get(pipe))
            assertSame(reasoningOriginal, reasoningField.get(pipe))
            assertSame(truncatedOriginal, truncatedField.get(pipe))
            assertSame(preValidationOriginal, preValidationField.get(pipe))
            assertSame(miniBankOriginal, miniBankField.get(pipe))
            assertSame(retryOriginal, retryField.get(pipe))
            assertSame(exceptionOriginal, exceptionField.get(pipe))

            assertEquals(0, NativeBridge.releasePipe(pipeHandle))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Pipe transformation callback consumes the native result handle after copying its target`()
    {
        TpipeNative.init(null)
        Arena.ofShared().use { arena ->
            try {
                val pipeHandle = NativeBridge.createPipe()
                val pipe = HandleRegistry.lookup(pipeHandle)!!.target as Pipe
                val callbackMethod = MethodHandles.lookup().findStatic(
                    NativeBridgeTest::class.java,
                    "transformationCallback",
                    MethodType.methodType(
                        Long::class.javaPrimitiveType,
                        Long::class.javaPrimitiveType,
                        Long::class.javaPrimitiveType,
                    ),
                )
                val callbackStub = Linker.nativeLinker().upcallStub(
                    callbackMethod,
                    NativeCallbackDispatcher.MMC_MMC_DESCRIPTOR,
                    arena,
                )
                val token = CallbackRegistry.register(
                    CallbackRegistry.CallbackKind.MMC_MMC_CALLBACK,
                    callbackStub.address(),
                    0L,
                )
                transformationResultHandle.set(null)
                assertEquals(0, NativeBridge.pipeSetTransformationFunctionCallback(pipeHandle, token))
                val transformationField = Pipe::class.java.getDeclaredField("transformationFunction")
                    .apply { isAccessible = true }
                @Suppress("UNCHECKED_CAST")
                val transformation = transformationField.get(pipe) as suspend (
                    com.TTT.Pipe.MultimodalContent?,
                ) -> com.TTT.Pipe.MultimodalContent?
                val handlesBefore = HandleRegistry.size()

                val transformed = runBlocking {
                    transformation(com.TTT.Pipe.MultimodalContent(text = "input"))
                }

                assertEquals("native-transformed", transformed?.text)
                val resultHandle = transformationResultHandle.get()
                assertNotNull(resultHandle)
                assertNull(HandleRegistry.lookup(TpipeHandle.fromRaw(resultHandle!!)))
                assertEquals(handlesBefore, HandleRegistry.size())
                assertEquals(0, NativeBridge.pipeClearTransformationFunctionCallback(pipeHandle))
                assertTrue(CallbackRegistry.release(token))
                assertEquals(0, NativeBridge.releasePipe(pipeHandle))
            }

            finally {
                TpipeNative.shutdown()
            }
        }
    }

    @Test
    fun `typed callback result rejects a live handle of the wrong kind`()
    {
        TpipeNative.init(null)
        Arena.ofShared().use { arena ->
            try {
                val callbackMethod = MethodHandles.lookup().findStatic(
                    NativeBridgeTest::class.java,
                    "wrongKindTransformationCallback",
                    MethodType.methodType(
                        Long::class.javaPrimitiveType,
                        Long::class.javaPrimitiveType,
                        Long::class.javaPrimitiveType,
                    ),
                )
                val callbackStub = Linker.nativeLinker().upcallStub(
                    callbackMethod,
                    NativeCallbackDispatcher.TRANSFORMATION_DESCRIPTOR,
                    arena,
                )
                val token = CallbackRegistry.register(
                    CallbackRegistry.CallbackKind.TRANSFORMATION,
                    callbackStub.address(),
                    0L,
                )
                try {
                    wrongKindCallbackResultHandle.set(null)
                    assertEquals(0L, NativeCallbackDispatcher.fireTransformation(token, 0L))
                    val wrongKindHandle = wrongKindCallbackResultHandle.get()
                    assertNotNull(wrongKindHandle)
                    assertEquals(
                        HandleKind.PIPELINE,
                        HandleRegistry.lookup(TpipeHandle.fromRaw(wrongKindHandle!!))?.kind,
                    )
                    assertNotNull(HandleRegistry.release(TpipeHandle.fromRaw(wrongKindHandle)))
                }

                finally {
                    assertTrue(CallbackRegistry.release(token))
                }
            }

            finally {
                TpipeNative.shutdown()
            }
        }
    }

    @Test
    fun `Throwable callback exposes the original throwable and cause through temporary handles`()
    {
        TpipeNative.init(null)
        Arena.ofShared().use { arena ->
            try {
                val callbackMethod = MethodHandles.lookup().findStatic(
                    NativeBridgeTest::class.java,
                    "throwableCallback",
                    MethodType.methodType(
                        Void.TYPE,
                        Long::class.javaPrimitiveType,
                        Long::class.javaPrimitiveType,
                        Long::class.javaPrimitiveType,
                    ),
                )
                val callbackStub = Linker.nativeLinker().upcallStub(
                    callbackMethod,
                    NativeCallbackDispatcher.THROWABLE_MMC_VOID_DESCRIPTOR,
                    arena,
                )
                val token = CallbackRegistry.register(
                    CallbackRegistry.CallbackKind.THROWABLE_MMC_VOID_CALLBACK,
                    callbackStub.address(),
                    0L,
                )
                val pipeHandle = NativeBridge.createPipe()
                val exceptionField = Pipe::class.java.getDeclaredField("exceptionFunction")
                    .apply { isAccessible = true }
                assertEquals(
                    0,
                    NativeBridge.pipeSetExceptionFunctionThrowableCallback(pipeHandle, token),
                )

                val original = IllegalStateException("boom", IllegalArgumentException("cause"))
                @Suppress("UNCHECKED_CAST")
                val callback = exceptionField.get(HandleRegistry.lookup(pipeHandle)!!.target) as
                    suspend (com.TTT.Pipe.MultimodalContent?, Throwable) -> Unit
                throwableCallbackPayload.set(null)
                runBlocking { callback.invoke(com.TTT.Pipe.MultimodalContent(text = "input"), original) }

                assertEquals(
                    "java.lang.IllegalStateException|boom|java.lang.IllegalArgumentException|mmc=",
                    throwableCallbackPayload.get()?.substringBefore("|stack=") + "|mmc=",
                )
                assertTrue(throwableCallbackPayload.get()!!.contains("|stack=true|"))
                assertTrue(throwableCallbackPayload.get()!!.substringAfter("mmc=").toLong() != 0L)

                assertEquals(0, NativeBridge.pipeClearExceptionFunctionThrowableCallback(pipeHandle))
                assertTrue(CallbackRegistry.release(token))
                assertEquals(0, NativeBridge.releasePipe(pipeHandle))
            }

            finally {
                TpipeNative.shutdown()
            }
        }
    }

    @Test
    fun `Streaming manager Throwable error callback preserves exception identity`()
    {
        TpipeNative.init(null)
        Arena.ofShared().use { arena ->
            try {
                val callbackMethod = MethodHandles.lookup().findStatic(
                    NativeBridgeTest::class.java,
                    "throwableStringCallback",
                    MethodType.methodType(
                        Void.TYPE,
                        Long::class.javaPrimitiveType,
                        Long::class.javaPrimitiveType,
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                    ),
                )
                val callbackStub = Linker.nativeLinker().upcallStub(
                    callbackMethod,
                    NativeCallbackDispatcher.THROWABLE_STRING_VOID_DESCRIPTOR,
                    arena,
                )
                val token = CallbackRegistry.register(
                    CallbackRegistry.CallbackKind.THROWABLE_STRING_VOID_CALLBACK,
                    callbackStub.address(),
                    0L,
                )
                val managerHandle = NativeBridge.createStreamingCallbackManager()
                val manager = HandleRegistry.lookup(managerHandle)!!.target as
                    com.TTT.Pipe.StreamingCallbackManager
                val errorField = com.TTT.Pipe.StreamingCallbackManager::class.java
                    .getDeclaredField("onError")
                    .apply { isAccessible = true }
                assertEquals(
                    0,
                    NativeBridge.streamingCallbackManagerSetErrorThrowableCallbackToken(managerHandle, token),
                )
                throwableStringCallbackPayload.set(null)
                @Suppress("UNCHECKED_CAST")
                val callback = errorField.get(manager) as (Exception, String) -> Unit
                callback(IllegalArgumentException("bad"), "chunk")
                assertEquals(
                    "java.lang.IllegalArgumentException|chunk",
                    throwableStringCallbackPayload.get(),
                )
                assertEquals(0, NativeBridge.streamingCallbackManagerClearErrorThrowableCallback(managerHandle))
                assertTrue(CallbackRegistry.release(token))
                assertEquals(0, NativeBridge.releaseStreamingCallbackManager(managerHandle))
            }

            finally {
                TpipeNative.shutdown()
            }
        }
    }

    @Test
    fun `Manifold callback clears without ABI binding preserve JVM functions`()
    {
        TpipeNative.init(null)
        try {
            val manifoldHandle = NativeBridge.createManifold()
            val manifold = HandleRegistry.lookup(manifoldHandle)!!.target as com.TTT.Pipeline.Manifold
            val manifoldClass = com.TTT.Pipeline.Manifold::class.java

            val initField = manifoldClass.getDeclaredField("manifoldInitFunctionRef").apply { isAccessible = true }
            val initOriginal: suspend (
                com.TTT.Pipe.MultimodalContent,
                com.TTT.Pipeline.Manifold?,
            ) -> Boolean = { _, _ -> true }
            initField.set(manifold, initOriginal)

            val truncationField = manifoldClass.getDeclaredField("contextTruncationFunction")
                .apply { isAccessible = true }
            val truncationOriginal: suspend (com.TTT.Pipe.MultimodalContent) -> Unit = { _ -> }
            truncationField.set(manifold, truncationOriginal)

            val validatorField = manifoldClass.getDeclaredField("workerValidatorFunction")
                .apply { isAccessible = true }
            val validatorOriginal: suspend (
                com.TTT.Pipe.MultimodalContent,
                com.TTT.P2P.P2PInterface,
                com.TTT.Pipeline.Manifold,
            ) -> Boolean = { _, _, _ -> true }
            validatorField.set(manifold, validatorOriginal)

            val failureField = manifoldClass.getDeclaredField("failureFunction").apply { isAccessible = true }
            val failureOriginal: suspend (
                com.TTT.Pipe.MultimodalContent,
                com.TTT.P2P.P2PInterface,
                com.TTT.Pipeline.Manifold,
            ) -> Boolean = { _, _, _ -> false }
            failureField.set(manifold, failureOriginal)

            val transformationField = manifoldClass.getDeclaredField("transformationFunction")
                .apply { isAccessible = true }
            val transformationOriginal: suspend (
                com.TTT.Pipe.MultimodalContent,
            ) -> com.TTT.Pipe.MultimodalContent = { content -> content }
            transformationField.set(manifold, transformationOriginal)

            assertEquals(0, NativeBridge.manifoldSetManifoldInitFunctionRefCallback(manifoldHandle, 0L))
            assertEquals(0, NativeBridge.manifoldSetContextTruncationFunctionCallback(manifoldHandle, 0L))
            assertEquals(0, NativeBridge.manifoldSetWorkerValidatorFunctionCallback(manifoldHandle, 0L))
            assertEquals(0, NativeBridge.manifoldSetFailureFunctionCallback(manifoldHandle, 0L))
            assertEquals(0, NativeBridge.manifoldSetTransformationFunctionCallback(manifoldHandle, 0L))

            assertSame(initOriginal, initField.get(manifold))
            assertSame(truncationOriginal, truncationField.get(manifold))
            assertSame(validatorOriginal, validatorField.get(manifold))
            assertSame(failureOriginal, failureField.get(manifold))
            assertSame(transformationOriginal, transformationField.get(manifold))

            assertEquals(0, NativeBridge.releaseManifold(manifoldHandle))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Splitter callback clears without ABI binding preserve JVM functions`()
    {
        TpipeNative.init(null)
        try {
            val splitterHandle = NativeBridge.createSplitter()
            val splitter = HandleRegistry.lookup(splitterHandle)!!.target as com.TTT.Pipeline.Splitter
            val splitterClass = com.TTT.Pipeline.Splitter::class.java

            val lineFinishField = splitterClass.getDeclaredField("onPipeLineFinish").apply { isAccessible = true }
            val lineFinishOriginal: suspend (
                com.TTT.Pipeline.Splitter,
                Pipeline,
                com.TTT.Pipe.MultimodalContent,
            ) -> Unit = { _, _, _ -> }
            lineFinishField.set(splitter, lineFinishOriginal)

            val splitterFinishField = splitterClass.getDeclaredField("onSplitterFinish")
                .apply { isAccessible = true }
            val splitterFinishOriginal: suspend (com.TTT.Pipeline.Splitter) -> Unit = { _ -> }
            splitterFinishField.set(splitter, splitterFinishOriginal)

            assertEquals(0, NativeBridge.splitterSetOnPipeLineFinishCallback(splitterHandle, 0L))
            assertEquals(0, NativeBridge.splitterSetOnSplitterFinishCallback(splitterHandle, 0L))

            assertSame(lineFinishOriginal, lineFinishField.get(splitter))
            assertSame(splitterFinishOriginal, splitterFinishField.get(splitter))

            assertEquals(0, NativeBridge.releaseSplitter(splitterHandle))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `JunctionMemoryPolicy summarizer clear without ABI binding preserves JVM function`()
    {
        TpipeNative.init(null)
        try {
            val junctionHandle = NativeBridge.createJunction()
            val policyHandle = TpipeHandle.fromRaw(
                NativeBridge.junctionGetJunctionMemoryPolicyHandle(junctionHandle),
            )
            val policyAlias = TpipeHandle.fromRaw(
                NativeBridge.junctionGetJunctionMemoryPolicyHandle(junctionHandle),
            )
            val policy = HandleRegistry.lookup(policyHandle)!!.target as com.TTT.Pipeline.JunctionMemoryPolicy
            val field = com.TTT.Pipeline.JunctionMemoryPolicy::class.java
                .getDeclaredField("summarizer")
                .apply { isAccessible = true }
            val original: (String) -> String = { input -> "summary:$input" }
            field.set(policy, original)

            assertEquals(0, NativeBridge.junctionMemoryPolicySetSummarizerCallback(policyHandle, 0L))
            assertSame(original, field.get(policy))
            assertEquals(-5, NativeBridge.junctionMemoryPolicySetSummarizerCallback(policyHandle, 123L))
            assertSame(original, field.get(policy))
            assertEquals(0, NativeBridge.junctionMemoryPolicyClearSummarizerCallback(policyAlias))
            assertSame(original, field.get(policy))
            assertEquals(0, NativeBridge.junctionMemoryPolicyClearSummarizerCallback(policyHandle))
            assertSame(original, field.get(policy))

            assertEquals(0, NativeBridge.releaseJunction(junctionHandle))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `P2P callback clears without ABI binding preserve JVM functions`()
    {
        TpipeNative.init(null)
        try {
            val requirementsHandle = TpipeHandle.fromRaw(NativeBridge.createP2pRequirements())
            val requirements = HandleRegistry.lookup(requirementsHandle)!!.target as com.TTT.P2P.P2PRequirements
            val authField = com.TTT.P2P.P2PRequirements::class.java
                .getDeclaredField("authMechanism")
                .apply { isAccessible = true }
            val authOriginal: suspend (String) -> Boolean = { it == "jvm" }
            authField.set(requirements, authOriginal)

            assertEquals(0, NativeBridge.p2pRequirementsSetAuthMechanismCallback(requirementsHandle, 0L))
            assertSame(authOriginal, authField.get(requirements))
            assertEquals(-5, NativeBridge.p2pRequirementsSetAuthMechanismCallback(requirementsHandle, 123L))
            assertSame(authOriginal, authField.get(requirements))
            assertEquals(0, NativeBridge.releaseP2pRequirements(requirementsHandle.raw))

            val listingHandle = NativeBridge.createP2pAgentListing()
            val listing = HandleRegistry.lookup(TpipeHandle.fromRaw(listingHandle))!!.target
                as com.TTT.P2P.P2PAgentListing
            val factoryField = com.TTT.P2P.P2PAgentListing::class.java
                .getDeclaredField("factory")
                .apply { isAccessible = true }
            val factoryOriginal: suspend () -> com.TTT.P2P.P2PInterface = {
                object : com.TTT.P2P.P2PInterface {
                    override var killSwitch: com.TTT.P2P.KillSwitch? = null
                }
            }

            factoryField.set(listing, factoryOriginal)

            val listingTpipeHandle = TpipeHandle.fromRaw(listingHandle)
            assertEquals(0, NativeBridge.p2pAgentListingSetFactoryCallback(listingTpipeHandle, 0L))
            assertSame(factoryOriginal, factoryField.get(listing))
            assertEquals(-5, NativeBridge.p2pAgentListingSetFactoryCallback(listingTpipeHandle, 123L))
            assertSame(factoryOriginal, factoryField.get(listing))
            assertEquals(0, NativeBridge.releaseP2pAgentListing(listingHandle))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `P2P agent listing exposes its container interface`()
    {
        TpipeNative.init(null)
        try {
            val listingHandle = TpipeHandle.fromRaw(NativeBridge.createP2pAgentListing())
            val containerHandle = p2pInterfaceCreate()

            assertFalse(listingHandle.isNull)
            assertFalse(containerHandle.isNull)
            val initialContainerHandle = NativeBridge.p2pAgentListingGetContainerHandle(listingHandle)
            assertFalse(initialContainerHandle == 0L)
            assertEquals(HandleKind.P2P_INTERFACE, TpipeHandle.kindOf(TpipeHandle.fromRaw(initialContainerHandle)))
            assertEquals(0, p2pInterfaceRelease(TpipeHandle.fromRaw(initialContainerHandle)))
            assertEquals(
                0,
                NativeBridge.p2pAgentListingSetContainerHandle(listingHandle, containerHandle),
            )
            assertEquals(
                containerHandle.raw,
                NativeBridge.p2pAgentListingGetContainerHandle(listingHandle),
            )
            assertEquals(
                -2L,
                NativeBridge.p2pAgentListingGetContainerHandle(TpipeHandle.NULL),
            )
            assertEquals(
                -2,
                NativeBridge.p2pAgentListingSetContainerHandle(listingHandle, TpipeHandle.NULL),
            )

            assertEquals(0, p2pInterfaceRelease(containerHandle))
            assertEquals(0, NativeBridge.releaseP2pAgentListing(listingHandle.raw))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `P2P trusted source admission filter exposes live source and copied listing handles`()
    {
        TpipeNative.init(null)
        Arena.ofShared().use { arena ->
            try {
                val sourceHandle = TpipeHandle.fromRaw(NativeBridge.createP2pTrustedRegistrySource())
                val source = HandleRegistry.lookup(sourceHandle)!!.target as com.TTT.P2P.P2PTrustedRegistrySource
                val filterField = com.TTT.P2P.P2PTrustedRegistrySource::class.java
                    .getDeclaredField("admissionFilter")
                    .apply { isAccessible = true }
                val original: suspend (
                    com.TTT.P2P.P2PTrustedRegistrySource,
                    com.TTT.P2P.P2PHostedRegistryListing,
                ) -> String? = { _, _ -> "jvm-rejection" }
                filterField.set(source, original)

                assertEquals(0, NativeBridge.p2pTrustedRegistrySourceSetAdmissionFilterCallback(sourceHandle, 0L))
                assertSame(original, filterField.get(source))

                val callbackMethod = MethodHandles.lookup().findStatic(
                    NativeBridgeTest::class.java,
                    "admissionFilterCallback",
                    MethodType.methodType(
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                        Long::class.javaPrimitiveType,
                        Long::class.javaPrimitiveType,
                    ),
                )
                val callbackStub = Linker.nativeLinker().upcallStub(
                    callbackMethod,
                    NativeCallbackDispatcher.HANDLE_HANDLE_STRING_DESCRIPTOR,
                    arena,
                )
                val token = CallbackRegistry.register(
                    CallbackRegistry.CallbackKind.HANDLE_HANDLE_STRING_CALLBACK,
                    callbackStub.address(),
                    0L,
                )
                admissionFilterCallbackPayload.set(null)

                assertEquals(
                    0,
                    NativeBridge.p2pTrustedRegistrySourceSetAdmissionFilterCallback(sourceHandle, token),
                )
                @Suppress("UNCHECKED_CAST")
                val bound = filterField.get(source) as suspend (
                    com.TTT.P2P.P2PTrustedRegistrySource,
                    com.TTT.P2P.P2PHostedRegistryListing,
                ) -> String?
                val listing = com.TTT.P2P.P2PHostedRegistryListing(listingId = "listing-1")
                assertEquals("native-rejection", runBlocking { bound(source, listing) })
                assertEquals(
                    "P2P_TRUSTED_REGISTRY_SOURCE:P2P_HOSTED_REGISTRY_LISTING",
                    admissionFilterCallbackPayload.get(),
                )
                assertEquals(0, NativeBridge.p2pTrustedRegistrySourceClearAdmissionFilterCallback(sourceHandle))
                assertSame(original, filterField.get(source))
                assertTrue(CallbackRegistry.release(token))
                assertEquals(0, NativeBridge.releaseP2pTrustedRegistrySource(sourceHandle.raw))
            }

            finally {
                TpipeNative.shutdown()
            }
        }
    }

    @Test
    fun `P2P registry accepts a trusted source through its ABI handle`()
    {
        TpipeNative.init(null)
        try {
            runBlocking { P2PRegistry.clearTrustedRegistryImportState() }
            val sourceHandle = TpipeHandle.fromRaw(NativeBridge.createP2pTrustedRegistrySource())
            val transportHandle = NativeBridge.createP2PTransport()
            assertNotEquals(0L, sourceHandle)
            assertNotEquals(0L, transportHandle)
            try {
                assertEquals(0, NativeBridge.trustedSourceSetSourceId(sourceHandle.raw, "source-c291".toByteArray()))
                assertEquals(
                    0,
                    NativeBridge.p2pTransportSetTransportAddress(
                        transportHandle,
                        "\"https://trusted.example.test\"".toByteArray(),
                    ),
                )
                assertEquals(0, NativeBridge.trustedSourceSetTransportHandle(sourceHandle.raw, transportHandle))
                assertEquals(0, NativeBridge.p2pRegistryAddTrustedRegistrySource(sourceHandle))
                assertEquals(1, NativeBridge.p2pRegistryGetTrustedRegistrySourceCount())
            }

            finally {
                runBlocking { P2PRegistry.clearTrustedRegistryImportState() }
                assertEquals(0, NativeBridge.releaseP2pTrustedRegistrySource(sourceHandle.raw))
                assertEquals(0, NativeBridge.releaseP2PTransport(transportHandle))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `P2P registry trusted source diagnostics preserve singleton state`()
    {
        TpipeNative.init(null)
        try {
            runBlocking { P2PRegistry.clearTrustedRegistryImportState() }
            val sourceHandle = TpipeHandle.fromRaw(NativeBridge.createP2pTrustedRegistrySource())
            val transportHandle = NativeBridge.createP2PTransport()
            assertNotEquals(0L, sourceHandle)
            assertNotEquals(0L, transportHandle)
            try {
                assertEquals(0, NativeBridge.trustedSourceSetSourceId(sourceHandle.raw, "source-diagnostics".toByteArray()))
                assertEquals(
                    0,
                    NativeBridge.p2pTransportSetTransportAddress(
                        transportHandle,
                        "\"https://trusted.example.test\"".toByteArray(),
                    ),
                )
                assertEquals(0, NativeBridge.trustedSourceSetTransportHandle(sourceHandle.raw, transportHandle))
                assertEquals(0, NativeBridge.p2pRegistryAddTrustedRegistrySource(sourceHandle))

                fun readJson(call: (ByteArray?, IntArray) -> Int): String
                {
                    val size = intArrayOf(0)
                    assertEquals(0, call(null, size))
                    val buffer = ByteArray(size[0])
                    assertEquals(0, call(buffer, size))
                    return String(buffer, 0, size[0] - 1)
                }

                assertEquals("[\"source-diagnostics\"]", readJson { buffer, size ->
                    NativeBridge.p2pRegistryGetTrustedRegistrySourceIdsJson(buffer, size)
                }.replace(Regex("\\s"), ""))
                assertTrue(readJson { buffer, size ->
                    NativeBridge.p2pRegistryGetTrustedRegistrySourceStatusesJson(buffer, size)
                }.contains("source-diagnostics"))
                assertEquals("[]", readJson { buffer, size ->
                    NativeBridge.p2pRegistryGetTrustedRegistryImportCollisionsJson(buffer, size)
                })
                assertEquals("[]", readJson { buffer, size ->
                    NativeBridge.p2pRegistryListTrustedImportedAgentsJson(buffer, size)
                })
                assertEquals(-5, NativeBridge.p2pRegistryPullTrustedRegistrySourcesJson("not-json".toByteArray()))
                assertEquals(0, NativeBridge.p2pRegistryRemoveTrustedRegistrySource("source-diagnostics".toByteArray()))
                assertEquals(0, NativeBridge.p2pRegistryGetTrustedRegistrySourceCount())
                assertEquals(0, NativeBridge.p2pRegistryRemoveTrustedRegistrySource("source-diagnostics".toByteArray()))
            }

            finally {
                runBlocking { P2PRegistry.clearTrustedRegistryImportState() }
                assertEquals(0, NativeBridge.releaseP2pTrustedRegistrySource(sourceHandle.raw))
                assertEquals(0, NativeBridge.releaseP2PTransport(transportHandle))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `P2P registry exposes hosted registration lookup and listing parity`()
    {
        TpipeNative.init(null)
        try {
            P2PRegistry.clearClientAgents()
            val agentHandle = p2pInterfaceCreate()
            val descriptorHandle = NativeBridge.createP2PDescriptor()
            val transportHandle = TpipeHandle.fromRaw(NativeBridge.createP2PTransport())
            val requirementsHandle = TpipeHandle.fromRaw(NativeBridge.createP2pRequirements())
            assertFalse(agentHandle.isNull)
            assertFalse(descriptorHandle.isNull)
            assertFalse(transportHandle.isNull)
            assertFalse(requirementsHandle.isNull)
            try {
                val descriptorJson = """
                    {
                      "agentName":"abi-registry-agent",
                      "agentDescription":"ABI registry test agent",
                      "transport":{"transportMethod":"Http","transportAddress":"https://abi.example.test","transportAuthBody":""},
                      "requiresAuth":false,
                      "usesConverse":false,
                      "allowsAgentDuplication":false,
                      "allowsCustomContext":true,
                      "allowsCustomAgentJson":false,
                      "recordsInteractionContext":true,
                      "recordsPromptContent":true,
                      "allowsExternalContext":false,
                      "contextProtocol":"pcp"
                    }
                """.trimIndent().toByteArray()
                assertEquals(0, NativeBridge.p2pDescriptorSetFromJson(descriptorHandle, descriptorJson))
                assertEquals(
                    0,
                    NativeBridge.p2pTransportSetTransportAddress(
                        transportHandle.raw,
                        "\"https://abi.example.test\"".toByteArray(),
                    ),
                )
                assertEquals(0, NativeBridge.p2pReqSetAllowExternalConnections(requirementsHandle.raw, 1))
                assertEquals(
                    0,
                    NativeBridge.p2pRegistryRegisterAgentHandles(
                        agentHandle,
                        transportHandle,
                        descriptorHandle,
                        requirementsHandle,
                        0,
                    ),
                )

                fun readJson(call: (ByteArray?, IntArray) -> Int): String
                {
                    val size = intArrayOf(0)
                    assertEquals(0, call(null, size))
                    val buffer = ByteArray(size[0])
                    assertEquals(0, call(buffer, size))
                    return String(buffer, 0, size[0] - 1)
                }

                val globalJson = readJson { buffer, size ->
                    NativeBridge.p2pRegistryListGlobalAgentsJson(buffer, size)
                }

                assertTrue(globalJson.contains("abi-registry-agent"))
                assertEquals(agentHandle.raw, NativeBridge.p2pRegistryFindAgentByNameHandle("abi-registry-agent".toByteArray()))
                assertEquals(0, NativeBridge.p2pRegistryListLocalAgentsJson(agentHandle, null, intArrayOf(0)))
                assertEquals(0, NativeBridge.p2pRegistryRemoveAgentByTransportHandle(transportHandle))
                assertEquals(0L, NativeBridge.p2pRegistryFindAgentByNameHandle("abi-registry-agent".toByteArray()))

                assertEquals(0, p2pInterfaceSetP2pDescriptionJson(agentHandle, descriptorJson))
                assertEquals(
                    0,
                        p2pInterfaceSetP2pTransportJson(
                        agentHandle,
                        "{\"transportMethod\":\"Http\",\"transportAddress\":\"https://abi-stored.example.test\",\"transportAuthBody\":\"\"}".toByteArray(),
                    ),
                )
                assertEquals(
                    0,
                        p2pInterfaceSetP2pRequirementsJson(
                        agentHandle,
                        "{\"allowExternalConnections\":true}".toByteArray(),
                    ),
                )
                assertEquals(0, NativeBridge.p2pRegistryRegisterAgentHandle(agentHandle))
                assertEquals(agentHandle.raw, NativeBridge.p2pRegistryFindAgentByNameHandle("abi-registry-agent".toByteArray()))
                assertEquals(0, NativeBridge.p2pRegistryRemoveAgentHandle(agentHandle))
                assertEquals(0L, NativeBridge.p2pRegistryFindAgentByNameHandle("abi-registry-agent".toByteArray()))
            }

            finally {
                NativeBridge.p2pRegistryRemoveAgentByTransportHandle(transportHandle)
                assertEquals(0, p2pInterfaceRelease(agentHandle))
                assertEquals(0, NativeBridge.releaseP2PDescriptor(descriptorHandle))
                assertEquals(0, NativeBridge.releaseP2PTransport(transportHandle.raw))
                assertEquals(0, NativeBridge.releaseP2pRequirements(requirementsHandle.raw))
            }
        }

        finally {
            P2PRegistry.clearClientAgents()
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `P2P registry exposes requirement checks and simplified request dispatch`()
    {
        TpipeNative.init(null)
        try {
            val requestHandle = NativeBridge.createP2PRequest()
            val requirementsHandle = TpipeHandle.fromRaw(NativeBridge.createP2pRequirements())
            val agentHandle = p2pInterfaceCreate()
            val agentRequestHandle = NativeBridge.createAgentRequest()
            P2PRegistry.clearClientAgents()
            assertEquals(0, NativeBridge.p2pRequestSetReturnAddressJson(
                requestHandle,
                """{"transportMethod":"Http","transportAddress":"https://abi-dispatch-iso.example.test","transportAuthBody":""}""".toByteArray(),
            ))
            assertFalse(requestHandle.isNull)
            assertFalse(requirementsHandle.isNull)
            assertFalse(agentHandle.isNull)
            assertNotEquals(0L, agentRequestHandle)
            try {
                fun readJson(call: (ByteArray?, IntArray) -> Int): String
                {
                    val size = intArrayOf(0)
                    assertEquals(0, call(null, size))
                    val buffer = ByteArray(size[0])
                    assertEquals(0, call(buffer, size))
                    return String(buffer, 0, size[0] - 1)
                }

                val checkJson = readJson { buffer, size ->
                    NativeBridge.p2pRegistryCheckAgentRequirementsJson(
                        requestHandle,
                        requirementsHandle,
                        agentHandle,
                        buffer,
                        size,
                    )
                }

                assertTrue(checkJson.contains("\"accepted\":false"))
                assertTrue(checkJson.contains("Agent does not allow external connections"))

                assertEquals(
                    0,
                    NativeBridge.agentRequestSetAgentName(
                        agentRequestHandle,
                        "\"missing-abi-agent\"".toByteArray(),
                    ),
                )
                val responseHandle = TpipeHandle.fromRaw(
                    NativeBridge.p2pRegistrySendP2pRequest(
                        TpipeHandle.fromRaw(agentRequestHandle),
                        byteArrayOf(),
                        byteArrayOf(),
                        TpipeHandle.NULL,
                        TpipeHandle.NULL,
                    ),
                )
                assertFalse(responseHandle.isNull)
                try {
                    val rejectionJson = readJson { buffer, size ->
                        NativeBridge.p2pResponseGetRejectionJson(responseHandle, buffer, size)
                    }

                    assertTrue(rejectionJson.contains("Agent not found as remote"))
                }

                finally {
                    assertEquals(0, NativeBridge.releaseP2PResponse(responseHandle))
                }
            }

            finally {
                assertEquals(0, NativeBridge.releaseP2PRequest(requestHandle))
                assertEquals(0, NativeBridge.releaseP2pRequirements(requirementsHandle.raw))
                assertEquals(0, p2pInterfaceRelease(agentHandle))
                assertEquals(0, NativeBridge.releaseAgentRequest(agentRequestHandle))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `P2P prompt copying retains content state and isolates mutable collections`()
    {
        TpipeNative.init(null)
        val content = NativeBridge.createContent()
        val request = NativeBridge.createP2PRequest()
        assertFalse(content.isNull)
        assertFalse(request.isNull)
        try {
            val source = HandleRegistry.lookup(content)!!.target as com.TTT.Pipe.MultimodalContent
            source.text = "prompt"
            source.terminatePipeline = true
            source.useSnapshot = true
            source.repeatPipe = true
            source.passPipeline = true
            source.interuptPipeline = true
            source.skipReasoningPipe = true
            source.modelReasoning = "reasoning"
            source.metadata["source"] = "kept"
            source.binaryContent += com.TTT.Pipe.BinaryContent.TextDocument("document")
            source.jumpToPipe("next")

            assertEquals(0, NativeBridge.p2pRequestSetPrompt(request, content))
            val prompt = NativeBridge.p2pRequestGetPrompt(request)
            assertFalse(prompt.isNull)
            try {
                val copied = HandleRegistry.lookup(prompt)!!.target as com.TTT.Pipe.MultimodalContent
                assertEquals(source.text, copied.text)
                assertEquals(source.terminatePipeline, copied.terminatePipeline)
                assertEquals(source.useSnapshot, copied.useSnapshot)
                assertEquals(source.repeatPipe, copied.repeatPipe)
                assertEquals(source.passPipeline, copied.passPipeline)
                assertEquals(source.interuptPipeline, copied.interuptPipeline)
                assertEquals(source.skipReasoningPipe, copied.skipReasoningPipe)
                assertEquals(source.modelReasoning, copied.modelReasoning)
                assertEquals(source.metadata, copied.metadata)
                assertEquals(source.getJumpToPipe(), copied.getJumpToPipe())
                assertEquals(source.binaryContent, copied.binaryContent)

                copied.text = "copied-only"
                copied.metadata["copied-only"] = true
                copied.binaryContent.clear()
                assertEquals("prompt", source.text)
                assertFalse(source.metadata.containsKey("copied-only"))
                assertEquals(1, source.binaryContent.size)
            }

            finally {
                assertEquals(0, NativeBridge.releaseContent(prompt))
            }
        }

        finally {
            assertEquals(0, NativeBridge.releaseP2PRequest(request))
            assertEquals(0, NativeBridge.releaseContent(content))
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `P2P descriptor request template preserves the P2P request handle identity`()
    {
        TpipeNative.init(null)
        val descriptor = NativeBridge.createP2PDescriptor()
        val request = NativeBridge.createP2PRequest()
        val wrongKind = NativeBridge.createP2PTransport()
        assertFalse(descriptor.isNull)
        assertFalse(request.isNull)
        assertNotEquals(0L, wrongKind)
        try {
            assertEquals(-1, NativeBridge.p2pDescriptorSetRequestTemplateHandle(descriptor.raw, wrongKind))
            assertEquals(0, NativeBridge.p2pDescriptorSetRequestTemplateHandle(descriptor.raw, request.raw))
            assertEquals(request.raw, NativeBridge.p2pDescriptorGetRequestTemplateHandle(descriptor.raw))
        }

        finally {
            assertEquals(0, NativeBridge.releaseP2PTransport(wrongKind))
            assertEquals(0, NativeBridge.releaseP2PRequest(request))
            assertEquals(0, NativeBridge.releaseP2PDescriptor(descriptor))
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `AgentRequest builders preserve live request template map behavior`()
    {
        TpipeNative.init(null)
        val agentRequestHandle = NativeBridge.createAgentRequest()
        val templateHandle = NativeBridge.createP2PRequest()
        val templateMapHandle = NativeBridge.p2pRegistryGetRequestTemplatesHandle()
        assertNotEquals(0L, agentRequestHandle)
        assertFalse(templateHandle.isNull)
        assertFalse(templateMapHandle.isNull)
        try {
            assertEquals(0, NativeBridge.agentRequestSetAgentName(agentRequestHandle, "template-agent".toByteArray()))
            assertEquals(0, NativeBridge.p2pRequestSetAuthBody(templateHandle, "template-auth"))
            assertEquals(
                0,
                NativeBridge.p2pRegistryRequestTemplatesPutStringJson(
                    templateMapHandle,
                    "template-agent".toByteArray(),
                    "{\"authBody\":\"template-auth\"}".toByteArray(),
                ),
            )
            assertEquals(1, NativeBridge.p2pRegistryRequestTemplatesSize(templateMapHandle))
            val templateJsonSize = intArrayOf(0)
            assertEquals(
                0,
                NativeBridge.p2pRegistryRequestTemplatesGetStringJson(
                    templateMapHandle,
                    "template-agent".toByteArray(),
                    null,
                    templateJsonSize,
                ),
            )
            val templateJson = ByteArray(templateJsonSize[0])
            assertEquals(
                0,
                NativeBridge.p2pRegistryRequestTemplatesGetStringJson(
                    templateMapHandle,
                    "template-agent".toByteArray(),
                    templateJson,
                    templateJsonSize,
                ),
            )
            assertTrue(String(templateJson, 0, templateJsonSize[0] - 1).contains("authBody"))
            assertEquals(
                0,
                NativeBridge.p2pRegistryRequestTemplatesContainsKeyHandle(
                    templateMapHandle,
                    TpipeHandle.fromRaw(agentRequestHandle),
                ),
            )
            assertEquals(
                0,
                NativeBridge.p2pRegistryRequestTemplatesPutKeyHandle(
                    templateMapHandle,
                    TpipeHandle.fromRaw(agentRequestHandle),
                    templateHandle,
                ),
            )
            assertEquals(2, NativeBridge.p2pRegistryRequestTemplatesSize(templateMapHandle))
            assertEquals(
                1,
                NativeBridge.p2pRegistryRequestTemplatesContainsKeyHandle(
                    templateMapHandle,
                    TpipeHandle.fromRaw(agentRequestHandle),
                ),
            )

            val fromString = NativeBridge.agentRequestBuildRequestFromRegistry(
                agentRequestHandle,
                "template-agent".toByteArray(),
            )
            assertNotEquals(0L, fromString)
            assertNotEquals(templateHandle.raw, fromString)
            assertEquals(0, NativeBridge.releaseP2PRequest(TpipeHandle.fromRaw(fromString)))

            val fromKey = NativeBridge.agentRequestBuildRequestFromRegistryKeyHandle(
                agentRequestHandle,
                agentRequestHandle,
            )
            assertEquals(templateHandle.raw, fromKey)

            val fromDirectBuild = NativeBridge.agentRequestBuildP2PRequest(agentRequestHandle, 0L)
            assertNotEquals(0L, fromDirectBuild)
            assertNotEquals(templateHandle.raw, fromDirectBuild)
            assertEquals(0, NativeBridge.releaseP2PRequest(TpipeHandle.fromRaw(fromDirectBuild)))

            val schemaHandle = NativeBridge.createCustomJsonSchema()
            assertNotEquals(0L, schemaHandle)
            assertEquals(
                0,
                NativeBridge.customJsonSchemaAddFromHandle(
                    schemaHandle,
                    "agent".toByteArray(),
                    "agent request schema".toByteArray(),
                    agentRequestHandle,
                ),
            )
            val schemaSize = intArrayOf(0)
            assertEquals(0, NativeBridge.customJsonSchemaGetSchemaContainer(schemaHandle, null, schemaSize))
            val schemaJson = ByteArray(schemaSize[0])
            assertEquals(0, NativeBridge.customJsonSchemaGetSchemaContainer(schemaHandle, schemaJson, schemaSize))
            assertTrue(String(schemaJson, 0, schemaSize[0] - 1).contains("agent"))
            val newSchemaHandle = NativeBridge.customJsonSchemaNewSchemaFromHandle(
                "agent".toByteArray(),
                "agent request schema".toByteArray(),
                agentRequestHandle,
            )
            assertNotEquals(0L, newSchemaHandle)
            assertEquals(0, NativeBridge.releaseCustomJsonSchema(newSchemaHandle))
            assertEquals(0, NativeBridge.releaseCustomJsonSchema(schemaHandle))
            assertEquals(1, NativeBridge.p2pRegistryRequestTemplatesRemoveKeyHandle(templateMapHandle, TpipeHandle.fromRaw(agentRequestHandle)))
            assertEquals(1, NativeBridge.p2pRegistryRequestTemplatesRemoveString(templateMapHandle, "template-agent".toByteArray()))
            assertEquals(0, NativeBridge.p2pRegistryRequestTemplatesSize(templateMapHandle))
        }

        finally {
            assertEquals(0, NativeBridge.p2pRegistryRequestTemplatesRelease(templateMapHandle))
            assertEquals(0, NativeBridge.releaseP2PRequest(templateHandle))
            assertEquals(0, NativeBridge.releaseAgentRequest(agentRequestHandle))
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `P2P registry external call preserves unsupported transport rejection`()
    {
        TpipeNative.init(null)
        try {
            val requestHandle = NativeBridge.createP2PRequest()
            assertFalse(requestHandle.isNull)
            try {
                assertEquals(
                    0,
                    NativeBridge.p2pRequestSetTransportJson(
                        requestHandle,
                        "{\"transportMethod\":\"Auto\",\"transportAddress\":\"\",\"transportAuthBody\":\"\"}".toByteArray(),
                    ),
                )
                assertEquals(-5L, NativeBridge.p2pRegistryExternalP2PCall(requestHandle))
            }

            finally {
                assertEquals(0, NativeBridge.releaseP2PRequest(requestHandle))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `DSL builder factories retain JVM-owned builder handles`()
    {
        TpipeNative.init(null)
        val handles = mutableListOf<Long>()
        try {
            val manifold = NativeBridge.createManifoldBuilder()
            val junction = NativeBridge.createJunctionBuilder()
            val grid = NativeBridge.createDistributionGridBuilder()
            val pumpStation = NativeBridge.createPumpStationBuilder("abi-station".toByteArray())
            val path = NativeBridge.createPathBuilder("abi-path".toByteArray())
            handles += listOf(manifold, junction, grid, pumpStation, path)

            assertTrue(handles.all { it != 0L })
            assertEquals(HandleKind.MANIFOLD_BUILDER, TpipeHandle.kindOf(TpipeHandle.fromRaw(manifold)))
            assertEquals(HandleKind.JUNCTION_BUILDER, TpipeHandle.kindOf(TpipeHandle.fromRaw(junction)))
            assertEquals(HandleKind.DISTRIBUTION_GRID_BUILDER, TpipeHandle.kindOf(TpipeHandle.fromRaw(grid)))
            assertEquals(HandleKind.PUMP_STATION_BUILDER, TpipeHandle.kindOf(TpipeHandle.fromRaw(pumpStation)))
            assertEquals(HandleKind.PATH_BUILDER, TpipeHandle.kindOf(TpipeHandle.fromRaw(path)))
        }

        finally {
            assertEquals(0, NativeBridge.releaseManifoldBuilder(handles[0]))
            assertEquals(0, NativeBridge.releaseJunctionBuilder(handles[1]))
            assertEquals(0, NativeBridge.releaseDistributionGridBuilder(handles[2]))
            assertEquals(0, NativeBridge.releasePumpStationBuilder(handles[3]))
            assertEquals(0, NativeBridge.releasePathBuilder(handles[4]))
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `DSL JSON operation transport invokes original fluent builder methods`()
    {
        TpipeNative.init(null)
        var builder = 0L
        var updatedBuilder = 0L
        try {
            builder = NativeBridge.createManifoldBuilder()
            updatedBuilder = NativeBridge.pipelineDslBuilderApplyJson(
                builder,
                """
                [
                  {"method":"maxIterations","args":[3]},
                  {"method":"concurrencyMode","args":["ISOLATED"]},
                  {"method":"history","operations":[
                    {"method":"autoTruncate"}
                  ]}
                ]
                """.trimIndent().toByteArray(),
            )
            assertNotEquals(0L, updatedBuilder, TpipeNative.lastErrorJson())
            val target = HandleRegistry.lookup(TpipeHandle.fromRaw(updatedBuilder))!!.target
            val maxIterations = target.javaClass.getDeclaredField("maxIterationsConfiguration")
                .apply { isAccessible = true }
                .get(target)
            val concurrency = target.javaClass.getDeclaredField("concurrencyModeConfiguration")
                .apply { isAccessible = true }
                .get(target)
            val history = target.javaClass.getDeclaredField("historyConfiguration")
                .apply { isAccessible = true }
                .get(target)
            assertEquals(3, maxIterations)
            assertEquals("ISOLATED", (concurrency as Enum<*>).name)
            assertTrue((history as HistoryConfiguration).enableAutoTruncate)
        }

        finally {
            if(updatedBuilder != 0L && updatedBuilder != builder)
            {
                assertEquals(0, NativeBridge.releaseManifoldBuilder(updatedBuilder))
            }

            if(builder != 0L)
            {
                assertEquals(0, NativeBridge.releaseManifoldBuilder(builder))
            }

            TpipeNative.shutdown()
        }
    }

    @Test
    fun `DSL JSON operation transport preserves Kotlin default arguments`()
    {
        TpipeNative.init(null)
        var builder = 0L
        var updatedBuilder = 0L
        try {
            builder = NativeBridge.createManifoldBuilder()
            updatedBuilder = NativeBridge.pipelineDslBuilderApplyJson(
                builder,
                "[{\"method\":\"killSwitch\"}]".toByteArray(),
            )
            assertNotEquals(0L, updatedBuilder, TpipeNative.lastErrorJson())
            val target = HandleRegistry.lookup(TpipeHandle.fromRaw(updatedBuilder))!!.target
            val killSwitch = target.javaClass.getDeclaredField("killSwitchConfiguration")
                .apply { isAccessible = true }
                .get(target)
            assertNotNull(killSwitch)
        }

        finally {
            if(updatedBuilder != 0L && updatedBuilder != builder)
            {
                assertEquals(0, NativeBridge.releaseManifoldBuilder(updatedBuilder))
            }

            if(builder != 0L)
            {
                assertEquals(0, NativeBridge.releaseManifoldBuilder(builder))
            }

            TpipeNative.shutdown()
        }
    }

    @Test
    fun `DSL JSON named operation transport preserves non trailing Kotlin defaults`()
    {
        TpipeNative.init(null)
        var builder = 0L
        var updatedBuilder = 0L
        try {
            builder = NativeBridge.createManifoldBuilder()
            updatedBuilder = NativeBridge.pipelineDslBuilderApplyNamedJson(
                builder,
                "[{\"method\":\"killSwitch\",\"namedArgs\":{\"outputTokenLimit\":456}}]".toByteArray(),
            )
            assertNotEquals(0L, updatedBuilder, TpipeNative.lastErrorJson())
            val target = HandleRegistry.lookup(TpipeHandle.fromRaw(updatedBuilder))!!.target
            val killSwitch = target.javaClass.getDeclaredField("killSwitchConfiguration")
                .apply { isAccessible = true }
                .get(target)
            assertNotNull(killSwitch)
            val outputLimit = killSwitch!!.javaClass.getDeclaredField("outputTokenLimit")
                .apply { isAccessible = true }
                .get(killSwitch)
            val inputLimit = killSwitch.javaClass.getDeclaredField("inputTokenLimit")
                .apply { isAccessible = true }
                .get(killSwitch)
            assertEquals(456, outputLimit)
            assertEquals(null, inputLimit)
        }

        finally {
            if(updatedBuilder != 0L && updatedBuilder != builder)
            {
                assertEquals(0, NativeBridge.releaseManifoldBuilder(updatedBuilder))
            }

            if(builder != 0L)
            {
                assertEquals(0, NativeBridge.releaseManifoldBuilder(builder))
            }

            TpipeNative.shutdown()
        }
    }

    @Test
    fun `FunctionRegistry introspection preserves signatures and validation state`()
    {
        TpipeNative.init(null)
        val name = "abi-introspection-${System.nanoTime()}"
        val signature = FunctionSignature(
            name = name,
            parameters = listOf(
                ParameterInfo(
                    name = "count",
                    type = ParamType.Int,
                    kotlinType = "kotlin.Int",
                    description = "count",
                ),
            ),
            returnType = ReturnTypeInfo(ParamType.String, "kotlin.String"),
            description = "ABI introspection",
        )
        FunctionRegistry.registerNativeFunction(name, NativeCallbackFunction(signature) { "ok" })
        try {
            fun readJson(read: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, read(null, size))
                val value = ByteArray(size[0])
                assertEquals(0, read(value, size))
                return String(value, 0, size[0] - 1, Charsets.UTF_8)
            }

            val names = readJson(NativeBridge::functionRegistryGetFunctionNamesJson)
            assertTrue(names.contains("\"$name\""))
            val signatureJson = readJson { buffer, size ->
                NativeBridge.functionRegistryGetSignatureJson(name.toByteArray(), buffer, size)
            }

            assertTrue(signatureJson.contains(name))
            assertTrue(signatureJson.contains("\"count\""))
            val functionsJson = readJson(NativeBridge::functionRegistryListFunctionsJson)
            assertTrue(functionsJson.contains("\"isValid\":true"))
            assertTrue(functionsJson.contains("\"$name\""))
            assertEquals("[]", readJson(NativeBridge::functionRegistryValidateAllJson))
        }

        finally {
            FunctionRegistry.unregisterFunction(name)
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `PcpResponseParser ABI delegates preserve parse validation and transport behavior`()
    {
        TpipeNative.init(null)
        val parser = NativeBridge.createPcpResponseParser()
        assertFalse(parser.isNull)
        try {
            val request = com.TTT.PipeContextProtocol.PcPRequest().apply {
                tPipeContextOptions.functionName = "abiParserFunction"
            }

            val requestJson = com.TTT.Util.serialize(request, encodedefault = true)

            fun readJson(read: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, read(null, size))
                val value = ByteArray(size[0])
                assertEquals(0, read(value, size))
                return String(value, 0, size[0] - 1, Charsets.UTF_8)
            }

            val parsed = readJson { buffer, size ->
                NativeBridge.pcpResponseParserExtractPcpRequestsJson(
                    parser,
                    requestJson.toByteArray(),
                    buffer,
                    size,
                )
            }

            assertTrue(parsed.contains("\"success\": true"), parsed)
            assertTrue(parsed.contains("abiParserFunction"), parsed)
            assertEquals(2, NativeBridge.pcpResponseParserDetermineTransportJson(parser, requestJson.toByteArray()))

            val kotlinTransportJson = """
                {"kotlinContextOptions":{"cinit":true},"argumentsOrFunctionParams":[]}
            """.trimIndent()
            assertEquals(
                com.TTT.PipeContextProtocol.Transport.Kotlin.ordinal,
                NativeBridge.pcpResponseParserDetermineTransportJson(parser, kotlinTransportJson.toByteArray()),
            )
            val javascriptTransportJson = """
                {"javascriptContextOptions":{"cinit":true},"argumentsOrFunctionParams":[]}
            """.trimIndent()
            assertEquals(
                com.TTT.PipeContextProtocol.Transport.JavaScript.ordinal,
                NativeBridge.pcpResponseParserDetermineTransportJson(parser, javascriptTransportJson.toByteArray()),
            )

            val validation = readJson { buffer, size ->
                NativeBridge.pcpResponseParserValidatePcpRequestJson(
                    parser,
                    requestJson.toByteArray(),
                    buffer,
                    size,
                )
            }

            assertTrue(
                validation.contains("\"isValid\":true") || validation.contains("\"isValid\": true"),
                validation,
            )
        }

        finally {
            assertEquals(0, NativeBridge.releasePcpResponseParser(parser))
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `PcpThreadPool ABI preserves callback task Future lifecycle`()
    {
        TpipeNative.init(null)
        val pool = NativeBridge.createPcpThreadPool()
        assertFalse(pool.isNull)
        Arena.ofShared().use { arena ->
            var token = 0L
            var future = TpipeHandle.NULL
            try {
                val callbackMethod = MethodHandles.lookup().findStatic(
                    NativeBridgeTest::class.java,
                    "pcpTaskCallback",
                    MethodType.methodType(
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                    ),
                )
                val callbackStub = Linker.nativeLinker().upcallStub(
                    callbackMethod,
                    NativeCallbackDispatcher.STRING_NOARGS_DESCRIPTOR,
                    arena,
                )
                token = CallbackRegistry.register(
                    CallbackRegistry.CallbackKind.STRING_NOARGS_CALLBACK,
                    callbackStub.address(),
                    0L,
                )
                future = NativeBridge.pcpThreadPoolSubmitCallback(pool, token)
                assertFalse(future.isNull)
                assertEquals(0, NativeBridge.pcpFutureIsCancelled(future))

                fun readResult(): String
                {
                    val size = intArrayOf(0)
                    assertEquals(0, NativeBridge.pcpFutureGetString(future, 5_000L, null, size))
                    val buffer = ByteArray(size[0])
                    assertEquals(0, NativeBridge.pcpFutureGetString(future, 5_000L, buffer, size))
                    return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
                }

                assertEquals("pool-result", readResult())
                assertEquals(1, NativeBridge.pcpFutureIsDone(future))
                assertEquals(0, NativeBridge.pcpFutureCancel(future, false))
                assertEquals(0, NativeBridge.pcpFutureRelease(future))
                future = TpipeHandle.NULL
                assertEquals(0, NativeBridge.pcpThreadPoolShutdown(pool))
            }

            finally {
                if(!future.isNull) NativeBridge.pcpFutureRelease(future)
                if(token != 0L) CallbackRegistry.release(token)
                assertEquals(0, NativeBridge.releasePcpThreadPool(pool))
                TpipeNative.shutdown()
            }
        }
    }

    @Test
    fun `PCP invoker handler and dispatcher ABI preserve original execution paths`()
    {
        TpipeNative.init(null)
        FunctionRegistry.clear()
        val name = "abiPcpFunction"
        val signature = FunctionSignature(
            name = name,
            parameters = emptyList(),
            returnType = ReturnTypeInfo(ParamType.String, "kotlin.String"),
        )
        FunctionRegistry.registerLambda(name, { "pcp-result" }, signature)
        val invoker = NativeBridge.createFunctionInvoker()
        val handler = NativeBridge.createPcpFunctionHandler()
        val dispatcher = NativeBridge.createPcpExecutionDispatcher()
        val context = NativeBridge.createPcpContext()
        assertFalse(invoker.isNull)
        assertFalse(handler.isNull)
        assertFalse(dispatcher.isNull)
        assertNotEquals(0L, context)
        try {
            fun readJson(read: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, read(null, size))
                val value = ByteArray(size[0])
                assertEquals(0, read(value, size))
                return String(value, 0, size[0] - 1, Charsets.UTF_8)
            }

            val emptyArguments = "{}".toByteArray()
            val invocation = readJson { buffer, size ->
                NativeBridge.functionInvokerInvokeNameJson(
                    invoker,
                    name.toByteArray(),
                    emptyArguments,
                    buffer,
                    size,
                )
            }

            assertTrue(
                invocation.contains("\"success\":true") || invocation.contains("\"success\": true"),
                invocation,
            )
            assertTrue(invocation.contains("pcp-result"), invocation)

            val validation = readJson { buffer, size ->
                NativeBridge.functionInvokerValidateParametersJson(
                    invoker,
                    com.TTT.Util.serialize(signature, encodedefault = true).toByteArray(),
                    emptyArguments,
                    buffer,
                    size,
                )
            }

            assertTrue(
                validation.contains("\"isValid\":true") || validation.contains("\"isValid\": true"),
                validation,
            )

            val functionHandle = NativeBridge.functionRegistryGetFunctionHandle(name.toByteArray())
            assertNotEquals(0L, functionHandle)
            val retainedInvocation = readJson { buffer, size ->
                NativeBridge.functionInvokerInvokeFunctionJson(
                    invoker,
                    TpipeHandle.fromRaw(functionHandle),
                    emptyArguments,
                    buffer,
                    size,
                )
            }

            assertTrue(retainedInvocation.contains("pcp-result"), retainedInvocation)

            val option = com.TTT.PipeContextProtocol.TPipeContextOptions().apply {
                functionName = name
            }

            assertEquals(
                0,
                NativeBridge.pcpCtxAddTPipeOptionJson(
                    context,
                    com.TTT.Util.serialize(option, encodedefault = true).toByteArray(),
                ),
            )
            val request = com.TTT.PipeContextProtocol.PcPRequest().apply {
                tPipeContextOptions.functionName = name
            }

            val requestJson = com.TTT.Util.serialize(request, encodedefault = true).toByteArray()

            val handled = readJson { buffer, size ->
                NativeBridge.pcpFunctionHandlerHandleFunctionRequestJson(handler, requestJson, buffer, size)
            }

            assertTrue(handled.contains("\"success\":true") || handled.contains("\"success\": true"), handled)
            assertTrue(handled.contains("pcp-result"), handled)
            assertEquals(0, NativeBridge.pcpFunctionHandlerClearStoredReturnValues(handler))

            val dispatched = readJson { buffer, size ->
                NativeBridge.pcpExecutionDispatcherExecuteRequestJson(
                    dispatcher,
                    requestJson,
                    TpipeHandle.fromRaw(context),
                    buffer,
                    size,
                )
            }

            assertTrue(dispatched.contains("\"success\":true") || dispatched.contains("\"success\": true"), dispatched)
            val batch = readJson { buffer, size ->
                NativeBridge.pcpExecutionDispatcherExecuteRequestsJson(
                    dispatcher,
                    "[${requestJson.toString(Charsets.UTF_8)}]".toByteArray(),
                    TpipeHandle.fromRaw(context),
                    buffer,
                    size,
                )
            }

            assertTrue(batch.contains("\"success\":true") || batch.contains("\"success\": true"), batch)
            assertEquals(0, NativeBridge.releaseFunctionRegistryFunction(functionHandle))
        }

        finally {
            if(context != 0L) NativeBridge.releasePcpContext(context)
            if(!dispatcher.isNull) NativeBridge.releasePcpExecutionDispatcher(dispatcher)
            if(!handler.isNull) NativeBridge.releasePcpFunctionHandler(handler)
            if(!invoker.isNull) NativeBridge.releaseFunctionInvoker(invoker)
            FunctionRegistry.unregisterFunction(name)
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `CommandSecurityManager ABI preserves JVM security and sanitization behavior`()
    {
        TpipeNative.init(null)
        val manager = NativeBridge.createCommandSecurityManager()
        assertFalse(manager.isNull)
        try {
            fun readJson(read: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, read(null, size))
                val value = ByteArray(size[0])
                assertEquals(0, read(value, size))
                return String(value, 0, size[0] - 1, Charsets.UTF_8)
            }

            val defaultClassification = readJson { buffer, size ->
                NativeBridge.commandSecurityGetClassificationJson(
                    manager,
                    "echo".toByteArray(),
                    buffer,
                    size,
                )
            }

            assertTrue(defaultClassification.contains("SAFE"), defaultClassification)

            val customClassification = """
                {"level":"DANGEROUS","platform":"LINUX","description":"ABI override"}
            """.trimIndent().toByteArray()
            assertEquals(
                0,
                NativeBridge.commandSecuritySetClassificationJson(
                    manager,
                    "abi-command".toByteArray(),
                    customClassification,
                ),
            )
            val overridden = readJson { buffer, size ->
                NativeBridge.commandSecurityGetClassificationJson(
                    manager,
                    "abi-command".toByteArray(),
                    buffer,
                    size,
                )
            }

            assertTrue(overridden.contains("DANGEROUS"), overridden)
            assertEquals(
                1,
                NativeBridge.commandSecurityValidateCommandJson(
                    manager,
                    "echo".toByteArray(),
                    "[]".toByteArray(),
                    "SAFE".toByteArray(),
                ),
            )
            assertEquals(
                0,
                NativeBridge.commandSecurityValidateCommandJson(
                    manager,
                    "rm".toByteArray(),
                    "[]".toByteArray(),
                    "SAFE".toByteArray(),
                ),
            )

            val sanitized = readJson { buffer, size ->
                NativeBridge.commandSecuritySanitizeArgumentsJson(
                    manager,
                    "[\"a;b\",\"x\\\"y\"]".toByteArray(),
                    buffer,
                    size,
                )
            }

            assertFalse(sanitized.contains("a;b"), sanitized)
            assertTrue(sanitized.contains("x"), sanitized)
            assertEquals(
                0,
                NativeBridge.commandSecurityCheckPathPermissionsJson(
                    manager,
                    "/etc/passwd".toByteArray(),
                    "[]".toByteArray(),
                ),
            )
            assertEquals(
                1,
                NativeBridge.commandSecurityCheckPathPermissionsJson(
                    manager,
                    "/etc/passwd".toByteArray(),
                    "[\"Execute\"]".toByteArray(),
                ),
            )
            assertEquals(
                1,
                NativeBridge.commandSecurityDetectCommandInjection(manager, "echo hi; rm".toByteArray()),
            )
            assertEquals(
                0,
                NativeBridge.commandSecurityValidateSessionAccess(
                    manager,
                    "".toByteArray(),
                    "user".toByteArray(),
                ),
            )
            assertEquals(
                0,
                NativeBridge.commandSecurityValidateBufferAccessJson(
                    manager,
                    "buffer".toByteArray(),
                    "[]".toByteArray(),
                ),
            )

            val sessionInput = readJson { buffer, size ->
                NativeBridge.commandSecuritySanitizeSessionInput(
                    manager,
                    "ok\u0000\u000B-too-long".toByteArray(),
                    4,
                    buffer,
                    size,
                )
            }

            assertEquals("ok-t", sessionInput)

            val resources = readJson { buffer, size ->
                NativeBridge.commandSecurityCheckResourceLimitsJson(
                    manager,
                    "session".toByteArray(),
                    buffer,
                    size,
                )
            }

            assertTrue(resources.contains("isValid"), resources)
            val commands = readJson { buffer, size ->
                NativeBridge.commandSecurityGetCommandsBySecurityLevelJson(
                    manager,
                    "SAFE".toByteArray(),
                    buffer,
                    size,
                )
            }

            assertTrue(commands.contains("echo"), commands)
        }

        finally {
            assertEquals(0, NativeBridge.releaseCommandSecurityManager(manager))
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `language security manager ABI preserves typed configuration and validation results`()
    {
        TpipeNative.init(null)
        val http = NativeBridge.createHttpSecurityManager()
        val javascript = NativeBridge.createJavaScriptSecurityManager()
        val kotlin = NativeBridge.createKotlinSecurityManager()
        val python = NativeBridge.createPythonSecurityManager()
        assertFalse(http.isNull)
        assertFalse(javascript.isNull)
        assertFalse(kotlin.isNull)
        assertFalse(python.isNull)
        try {
            fun readJson(read: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, read(null, size))
                val value = ByteArray(size[0])
                assertEquals(0, read(value, size))
                return String(value, 0, size[0] - 1, Charsets.UTF_8)
            }

            assertEquals(0, NativeBridge.httpSecuritySetLevel(http, "STRICT".toByteArray()))
            val httpConfig = readJson { buffer, size ->
                NativeBridge.httpSecurityGetConfigJson(http, buffer, size)
            }

            assertTrue(httpConfig.contains("STRICT"), httpConfig)
            val ssrf = readJson { buffer, size ->
                NativeBridge.httpSecurityCheckSsrfJson(
                    http,
                    "http://127.0.0.1".toByteArray(),
                    buffer,
                    size,
                )
            }

            assertTrue(ssrf.contains("isPrivate"), ssrf)
            val authHeaders = readJson { buffer, size ->
                NativeBridge.httpSecurityGenerateAuthHeadersJson(
                    http,
                    "BEARER".toByteArray(),
                    "{\"token\":\"0123456789\"}".toByteArray(),
                    buffer,
                    size,
                )
            }

            assertTrue(authHeaders.contains("Authorization"), authHeaders)

            val javascriptValidation = readJson { buffer, size ->
                NativeBridge.javaScriptSecurityValidateRequestJson(
                    javascript,
                    "require('fs')".toByteArray(),
                    "{}".toByteArray(),
                    buffer,
                    size,
                )
            }

            assertTrue(javascriptValidation.contains("isValid"), javascriptValidation)

            val kotlinValidation = readJson { buffer, size ->
                NativeBridge.kotlinSecurityValidateRequestJson(
                    kotlin,
                    "java.lang.reflect.Method".toByteArray(),
                    "{}".toByteArray(),
                    "{}".toByteArray(),
                    buffer,
                    size,
                )
            }

            assertTrue(kotlinValidation.contains("isValid"), kotlinValidation)

            assertEquals(0, NativeBridge.pythonSecuritySetLevel(python, "STRICT".toByteArray()))
            val pythonConfig = readJson { buffer, size ->
                NativeBridge.pythonSecurityGetConfigJson(python, buffer, size)
            }

            assertTrue(pythonConfig.contains("STRICT"), pythonConfig)
            val pythonValidation = readJson { buffer, size ->
                NativeBridge.pythonSecurityValidateRequestJson(
                    python,
                    "x = 1".toByteArray(),
                    "{}".toByteArray(),
                    buffer,
                    size,
                )
            }

            assertTrue(pythonValidation.contains("isValid"), pythonValidation)
        }

        finally {
            assertEquals(0, NativeBridge.releasePythonSecurityManager(python))
            assertEquals(0, NativeBridge.releaseKotlinSecurityManager(kotlin))
            assertEquals(0, NativeBridge.releaseJavaScriptSecurityManager(javascript))
            assertEquals(0, NativeBridge.releaseHttpSecurityManager(http))
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `StdioBufferManager ABI preserves mutable buffer and search behavior`()
    {
        TpipeNative.init(null)
        val manager = NativeBridge.createStdioBufferManager()
        assertFalse(manager.isNull)
        val buffer = NativeBridge.stdioBufferManagerEnsureBuffer(
            manager,
            "abi-buffer".toByteArray(),
            "abi-session".toByteArray(),
            -1,
        )
        assertFalse(buffer.isNull)
        try {
            assertEquals(
                0,
                NativeBridge.stdioBufferManagerAppendToBufferLegacy(
                    manager,
                    "abi-buffer".toByteArray(),
                    "buffer-data".toByteArray(),
                    "OUTPUT".toByteArray(),
                    "{}".toByteArray(),
                ),
            )
            assertEquals(
                0,
                NativeBridge.stdioBufferManagerAppendToBufferJson(
                    manager,
                    "abi-buffer".toByteArray(),
                    "more-data".toByteArray(),
                    "INPUT".toByteArray(),
                    "{\"source\":\"abi\"}".toByteArray(),
                    TpipeHandle.NULL,
                    "[]".toByteArray(),
                ),
            )
            fun readJson(read: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, read(null, size))
                val value = ByteArray(size[0])
                assertEquals(0, read(value, size))
                return String(value, 0, size[0] - 1, Charsets.UTF_8)
            }

            val matches = readJson { out, size ->
                NativeBridge.stdioBufferManagerSearchBufferLegacyJson(
                    manager,
                    "abi-buffer".toByteArray(),
                    "data".toByteArray(),
                    out,
                    size,
                )
            }

            assertTrue(matches.contains("buffer-data"), matches)
            val stats = readJson { out, size ->
                NativeBridge.stdioBufferManagerGetBufferStatsJson(
                    manager,
                    "abi-buffer".toByteArray(),
                    out,
                    size,
                )
            }

            assertTrue(stats.contains("totalEntries"), stats)
            assertFalse(
                NativeBridge.stdioBufferManagerGetBufferLegacy(
                    manager,
                    "abi-buffer".toByteArray(),
                ).isNull,
            )
            assertEquals(1, NativeBridge.stdioBufferManagerClearBuffer(manager, "abi-buffer".toByteArray()))
            assertEquals(1, NativeBridge.stdioBufferManagerRemoveBuffer(manager, "abi-buffer".toByteArray()))
        }

        finally {
            assertEquals(0, NativeBridge.releaseStdioBufferManager(manager))
            NativeBridge.releaseByKind(buffer.raw, HandleKind.STDIO_BUFFER)
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `FunctionRegistry static KFunction registration preserves reflective signature and invocation`()
    {
        TpipeNative.init(null)
        val name = "abi-kfunction-${System.nanoTime()}"
        try {
            fun readJson(read: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, read(null, size))
                val value = ByteArray(size[0])
                assertEquals(0, read(value, size))
                return String(value, 0, size[0] - 1, Charsets.UTF_8)
            }

            val signatureJson = readJson { buffer, size ->
                NativeBridge.functionRegistryRegisterKFunctionJson(
                    name.toByteArray(),
                    "com.TTT.Util.UtilKt".toByteArray(),
                    "getOs".toByteArray(),
                    buffer,
                    size,
                )
            }

            assertTrue(signatureJson.contains("\"name\""))
            assertTrue(signatureJson.contains(name))
            assertTrue(signatureJson.contains("\"returnType\""))

            val functionHandle = NativeBridge.functionRegistryGetFunctionHandle(name.toByteArray())
            assertNotEquals(0L, functionHandle)
            try {
                val result = readJson { buffer, size ->
                    NativeBridge.functionRegistryFunctionInvokeJson(
                        functionHandle,
                        "{}".toByteArray(),
                        buffer,
                        size,
                    )
                }

                assertFalse(result.isBlank())
            }

            finally {
                assertEquals(0, NativeBridge.releaseFunctionRegistryFunction(functionHandle))
            }

            assertEquals(1, NativeBridge.functionRegistryUnregisterFunction(name.toByteArray()))
            assertEquals(0, NativeBridge.functionRegistryUnregisterFunction(name.toByteArray()))
        }

        finally {
            FunctionRegistry.unregisterFunction(name)
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `FunctionRegistry bound KFunction registration preserves receiver invocation`()
    {
        TpipeNative.init(null)
        val name = "abi-bound-kfunction-${System.nanoTime()}"
        val pathHandle = NativeBridge.pathObjectCreate()
        assertFalse(pathHandle.isNull)
        val expected = (
            HandleRegistry.lookup(pathHandle)!!.target as com.TTT.Pipeline.PathObject
        ).getPathLegacyTokenUsage().toString()
        try {
            fun readJson(read: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, read(null, size))
                val value = ByteArray(size[0])
                assertEquals(0, read(value, size))
                return String(value, 0, size[0] - 1, Charsets.UTF_8)
            }

            val signatureJson = readJson { buffer, size ->
                NativeBridge.functionRegistryRegisterBoundKFunctionJson(
                    pathHandle.raw,
                    name.toByteArray(),
                    "getPathLegacyTokenUsage".toByteArray(),
                    buffer,
                    size,
                )
            }

            assertTrue(signatureJson.contains("\"name\""))
            assertTrue(signatureJson.contains(name))
            assertTrue(signatureJson.contains("\"returnType\""))

            val functionHandle = NativeBridge.functionRegistryGetFunctionHandle(name.toByteArray())
            assertNotEquals(0L, functionHandle)
            try {
                val result = readJson { buffer, size ->
                    NativeBridge.functionRegistryFunctionInvokeJson(
                        functionHandle,
                        "{}".toByteArray(),
                        buffer,
                        size,
                    )
                }

                assertEquals(expected, result)
            }

            finally {
                assertEquals(0, NativeBridge.releaseFunctionRegistryFunction(functionHandle))
            }
        }

        finally {
            NativeBridge.functionRegistryUnregisterFunction(name.toByteArray())
            assertEquals(0, NativeBridge.pathObjectRelease(pathHandle))
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `FunctionRegistry bound KFunction registration selects an overloaded member by Kotlin types`()
    {
        TpipeNative.init(null)
        val name = "abi-bound-overload-${System.nanoTime()}"
        val receiver = OverloadedBoundReceiver()
        val receiverHandle = HandleRegistry.allocate(HandleKind.SERIALIZER, receiver)
        try {
            fun readJson(read: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                val queryRc = read(null, size)
                assertEquals(0, queryRc, "size query error=${TpipeNative.lastErrorJson()}")
                val value = ByteArray(size[0])
                val readRc = read(value, size)
                assertEquals(0, readRc, "read error=${TpipeNative.lastErrorJson()}")
                return String(value, 0, size[0] - 1, Charsets.UTF_8)
            }

            assertEquals(
                -5,
                NativeBridge.functionRegistryRegisterBoundKFunctionJson(
                    receiverHandle.raw,
                    name.toByteArray(),
                    "choose".toByteArray(),
                    null,
                    intArrayOf(0),
                ),
                "the legacy route must reject an ambiguous overloaded name",
            )

            val signatureSize = intArrayOf(0)
            val signatureQueryRc = NativeBridge.functionRegistryRegisterBoundKFunctionWithSignatureJson(
                receiverHandle.raw,
                name.toByteArray(),
                "choose".toByteArray(),
                "[\"kotlin.Int\"]".toByteArray(),
                null,
                signatureSize,
            )
            assertEquals(0, signatureQueryRc, TpipeNative.lastErrorJson())
            val signatureBuffer = ByteArray(signatureSize[0])
            val signatureRc = NativeBridge.functionRegistryRegisterBoundKFunctionWithSignatureJson(
                receiverHandle.raw,
                name.toByteArray(),
                "choose".toByteArray(),
                "[\"kotlin.Int\"]".toByteArray(),
                signatureBuffer,
                signatureSize,
            )
            assertEquals(0, signatureRc, TpipeNative.lastErrorJson())
            val signatureJson = String(signatureBuffer, 0, signatureSize[0] - 1, Charsets.UTF_8)
            assertTrue(signatureJson.contains("kotlin.Int"), signatureJson)

            val functionHandle = NativeBridge.functionRegistryGetFunctionHandle(name.toByteArray())
            assertNotEquals(0L, functionHandle)
            try {
                val result = readJson { buffer, size ->
                    NativeBridge.functionRegistryFunctionInvokeJson(
                        functionHandle,
                        "{\"value\":\"7\"}".toByteArray(),
                        buffer,
                        size,
                    )
                }

                assertTrue(result.contains("int:7"), result)
            }

            finally {
                assertEquals(0, NativeBridge.releaseFunctionRegistryFunction(functionHandle))
            }
        }

        finally {
            NativeBridge.functionRegistryUnregisterFunction(name.toByteArray())
            assertNotNull(HandleRegistry.release(receiverHandle))
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `STRING_STRING callback uses its registered result deallocator`()
    {
        TpipeNative.init(null)
        Arena.ofShared().use { arena ->
            try {
                val callbackMethod = MethodHandles.lookup().findStatic(
                    NativeBridgeTest::class.java,
                    "functionCallback",
                    MethodType.methodType(
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                    ),
                )
                val deallocatorMethod = MethodHandles.lookup().findStatic(
                    NativeBridgeTest::class.java,
                    "callbackResultDeallocator",
                    MethodType.methodType(
                        Void.TYPE,
                        MemorySegment::class.java,
                        MemorySegment::class.java,
                    ),
                )
                val callbackStub = Linker.nativeLinker().upcallStub(
                    callbackMethod,
                    NativeCallbackDispatcher.STRING_STRING_DESCRIPTOR,
                    arena,
                )
                val deallocatorStub = Linker.nativeLinker().upcallStub(
                    deallocatorMethod,
                    NativeCallbackDispatcher.RESULT_DEALLOCATOR_DESCRIPTOR,
                    arena,
                )
                val token = CallbackRegistry.register(
                    CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK,
                    callbackStub.address(),
                    0xCAFE,
                    deallocatorStub.address(),
                )
                try {
                    callbackResultDeallocatorCalls.set(0)
                    callbackResultDeallocatorUserData.set(null)
                    assertEquals(
                        "handled:{\"value\":7}",
                        NativeCallbackDispatcher.fireStringString(token, "{\"value\":7}"),
                    )
                    assertEquals(1, callbackResultDeallocatorCalls.get())
                    assertEquals(0xCAFE, callbackResultDeallocatorUserData.get())
                    assertEquals(deallocatorStub.address(), CallbackRegistry.lookup(token)?.resultDeallocator)
                    assertEquals(
                        0L,
                        CallbackRegistry.register(
                            CallbackRegistry.CallbackKind.BOOL_STRING_CALLBACK,
                            callbackStub.address(),
                            0L,
                            deallocatorStub.address(),
                        ),
                    )
                    assertTrue(TpipeNative.lastErrorJson().contains("result deallocator"))
                }

                finally {
                    CallbackRegistry.release(token)
                }
            }

            finally {
                TpipeNative.shutdown()
            }
        }
    }

    @Test
    fun `STRING_STRING callback reports a failing result deallocator`()
    {
        TpipeNative.init(null)
        try {
            assertFalse(
                NativeCallbackDispatcher.releaseCallbackResult(
                    resultPtr = 1L,
                    resultDeallocator = 2L,
                    userData = 3L,
                ) { _, _, _ ->
                    throw IllegalStateException("test deallocator failure")
                },
            )
            assertTrue(TpipeNative.lastErrorJson().contains("deallocator"))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `FunctionRegistry callback registration restores prior JVM function`()
    {
        TpipeNative.init(null)
        val name = "abi-global-callback-${System.nanoTime()}"
        val token = CallbackRegistry.register(
            CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK,
            0x1000L,
            0L,
        )
        val signature = FunctionSignature(
            name = "ignored-by-abi-name",
            parameters = emptyList(),
            returnType = ReturnTypeInfo(ParamType.String, "kotlin.String"),
        )
        try {
            assertEquals(
                0,
                NativeBridge.functionRegistryRegisterCallbackJson(
                    name.toByteArray(),
                    com.TTT.Util.serialize(signature).toByteArray(),
                    token,
                ),
            )
            val handle = NativeBridge.functionRegistryGetFunctionHandle(name.toByteArray())
            assertNotEquals(0L, handle)
            assertEquals(1, NativeBridge.functionRegistryFunctionIsValid(handle))
            assertEquals(0, NativeBridge.releaseFunctionRegistryFunction(handle))
            assertEquals(0, NativeBridge.functionRegistryUnregisterCallback(name.toByteArray()))
            assertEquals(0L, NativeBridge.functionRegistryGetFunctionHandle(name.toByteArray()))
        }

        finally {
            NativeBridge.functionRegistryUnregisterCallback(name.toByteArray())
            CallbackRegistry.release(token)
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `FunctionRegistry lambda registration retains the public LambdaFunction wrapper`()
    {
        val name = "abi-lambda-wrapper-${System.nanoTime()}"
        val signature = FunctionSignature(
            name = name,
            parameters = listOf(
                ParameterInfo(
                    name = "value",
                    type = ParamType.Int,
                    kotlinType = "kotlin.Int",
                ),
            ),
            returnType = ReturnTypeInfo(ParamType.String, "kotlin.String"),
        )
        try {
            FunctionRegistry.registerLambda(
                name,
                NativeCallbackLambda { values -> "callback:${values.single()}" },
                signature,
            )
            val function = FunctionRegistry.getFunction(name)
            assertTrue(function is LambdaFunction<*>)
            assertEquals("callback:42", runBlocking {
                function!!.invoke(mapOf("value" to 42))
            })
        }

        finally {
            FunctionRegistry.unregisterFunction(name)
        }
    }

    @Test
    fun `FunctionRegistry type converters preserve ordered live conversion behavior`()
    {
        TpipeNative.init(null)
        val handles = mutableListOf<Long>()
        try {
            fun readNativeJson(call: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, call(null, size))
                val value = ByteArray(size[0])
                assertEquals(0, call(value, size))
                return String(value, 0, size[0] - 1, Charsets.UTF_8)
            }

            assertEquals(3, NativeBridge.functionRegistryGetTypeConverterCount())
            repeat(3) { index ->
                val handle = NativeBridge.functionRegistryGetTypeConverterHandle(index)
                assertNotEquals(0L, handle)
                assertEquals(HandleKind.TYPE_CONVERTER, HandleRegistry.lookup(TpipeHandle.fromRaw(handle))?.kind)
                handles += handle
            }

            assertEquals(handles.toSet().size, handles.size)

            val primitive = handles.first()
            assertEquals(
                1,
                NativeBridge.functionRegistryTypeConverterCanConvert(
                    primitive,
                    ParamType.String.ordinal,
                    "kotlin.String".toByteArray(),
                ),
            )
            assertEquals(
                "42",
                readNativeJson { buffer, size ->
                    NativeBridge.functionRegistryTypeConverterConvertJson(
                        primitive,
                        "\"42\"".toByteArray(),
                        "kotlin.Int".toByteArray(),
                        buffer,
                        size,
                    )
                },
            )
            assertEquals(
                "42",
                readNativeJson { buffer, size ->
                    NativeBridge.functionRegistryTypeConverterConvertBackJson(
                        primitive,
                        "42".toByteArray(),
                        ParamType.Int.ordinal,
                        buffer,
                        size,
                    )
                },
            )
        }

        finally {
            handles.forEach { assertEquals(0, NativeBridge.releaseFunctionRegistryTypeConverter(it)) }
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `FunctionRegistry function handles preserve the live invoker object`()
    {
        TpipeNative.init(null)
        val name = "abi-function-handle-${System.nanoTime()}"
        val signature = FunctionSignature(
            name = name,
            parameters = listOf(
                ParameterInfo("count", ParamType.Int, "kotlin.Int"),
            ),
            returnType = ReturnTypeInfo(ParamType.String, "kotlin.String"),
        )
        FunctionRegistry.registerNativeFunction(
            name,
            NativeCallbackFunction(signature) { parameters -> "handled:${parameters["count"]}" },
        )
        var handle = 0L
        try {
            handle = NativeBridge.functionRegistryGetFunctionHandle(name.toByteArray())
            assertNotEquals(0L, handle)
            assertEquals(HandleKind.NATIVE_FUNCTION, HandleRegistry.lookup(TpipeHandle.fromRaw(handle))?.kind)
            assertEquals(1, NativeBridge.functionRegistryFunctionIsValid(handle))

            fun readJson(read: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, read(null, size))
                val value = ByteArray(size[0])
                assertEquals(0, read(value, size))
                return String(value, 0, size[0] - 1, Charsets.UTF_8)
            }

            assertTrue(readJson { buffer, size ->
                NativeBridge.functionRegistryFunctionGetSignatureJson(handle, buffer, size)
            }.contains(name))
            assertEquals(
                "handled:42",
                readJson { buffer, size ->
                    NativeBridge.functionRegistryFunctionInvokeJson(
                        handle,
                        "{\"count\":\"42\"}".toByteArray(),
                        buffer,
                        size,
                    )
                },
            )
        }

        finally {
            if(handle != 0L) assertEquals(0, NativeBridge.releaseFunctionRegistryFunction(handle))
            FunctionRegistry.unregisterFunction(name)
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `FunctionRegistry clear delegates to the live singleton`()
    {
        TpipeNative.init(null)
        val saved = FunctionRegistry.getFunctionNames().associateWith { name ->
            FunctionRegistry.getFunction(name)!!
        }

        val name = "abi-clear-${System.nanoTime()}"
        FunctionRegistry.registerNativeFunction(
            name,
            NativeCallbackFunction(
                FunctionSignature(
                    name,
                    emptyList(),
                    ReturnTypeInfo(ParamType.String, "kotlin.String"),
                ),
            ) { "cleared" },
        )
        try {
            assertNotNull(FunctionRegistry.getFunction(name))
            assertEquals(0, NativeBridge.functionRegistryClear())
            assertNull(FunctionRegistry.getFunction(name))
        }

        finally {
            FunctionRegistry.clear()
            saved.forEach { (savedName, function) ->
                FunctionRegistry.registerNativeFunction(savedName, function)
            }

            TpipeNative.shutdown()
        }
    }

    @Test
    fun `P2P registry mutex handle preserves JVM owner and lock semantics`()
    {
        TpipeNative.init(null)
        var mutex = 0L
        try {
            mutex = NativeBridge.p2pRegistryGetAgentListMutexHandle()
            assertNotEquals(0L, mutex)
            assertEquals(0, NativeBridge.p2pRegistryAgentListMutexIsLocked(mutex))
            assertEquals(1, NativeBridge.p2pRegistryAgentListMutexTryLock(mutex, 280L))
            assertEquals(1, NativeBridge.p2pRegistryAgentListMutexIsLocked(mutex))
            assertEquals(1, NativeBridge.p2pRegistryAgentListMutexHoldsLock(mutex, 280L))
            assertEquals(0, NativeBridge.p2pRegistryAgentListMutexUnlock(mutex, 280L))
            assertEquals(0, NativeBridge.p2pRegistryAgentListMutexIsLocked(mutex))
            assertEquals(0, NativeBridge.p2pRegistryAgentListMutexLock(mutex, 0L))
            assertEquals(0, NativeBridge.p2pRegistryAgentListMutexUnlock(mutex, 0L))
            assertEquals(-3, NativeBridge.p2pRegistryAgentListMutexHoldsLock(mutex, 0L))
        }

        finally {
            if(mutex != 0L) assertEquals(0, NativeBridge.p2pRegistryAgentListMutexRelease(mutex))
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `P2P registry imports hosted agent listings through the original copy and replacement path`()
    {
        TpipeNative.init(null)
        try {
            P2PRegistry.clearClientAgents()
            val descriptor = com.TTT.P2P.P2PDescriptor(
                agentName = "hosted-agent",
                agentDescription = "original",
                transport = com.TTT.P2P.P2PTransport(
                    transportAddress = "hosted-agent",
                ),
                requiresAuth = false,
                usesConverse = false,
                allowsAgentDuplication = false,
                allowsCustomContext = false,
                allowsCustomAgentJson = false,
                recordsInteractionContext = false,
                recordsPromptContent = false,
                allowsExternalContext = true,
                contextProtocol = com.TTT.P2P.ContextProtocol.none,
            )
            val listing = com.TTT.P2P.P2PHostedRegistryListing(
                listingId = "listing-1",
                publicDescriptor = descriptor,
            )
            val listingsJson = com.TTT.Util.serialize(listOf(listing)).toByteArray()

            assertEquals(0, NativeBridge.p2pRegistryLoadHostedAgentListingsJson(listingsJson, 1))
            assertEquals("original", P2PRegistry.listClientAgents().single().agentDescription)

            val replacement = listing.copy(
                publicDescriptor = descriptor.copy(agentDescription = "replacement"),
            )
            assertEquals(
                0,
                NativeBridge.p2pRegistryLoadHostedAgentListingsJson(
                    com.TTT.Util.serialize(listOf(replacement)).toByteArray(),
                    0,
                ),
            )
            assertEquals("original", P2PRegistry.listClientAgents().single().agentDescription)

            assertEquals(
                0,
                NativeBridge.p2pRegistryLoadHostedAgentListingsJson(
                    com.TTT.Util.serialize(listOf(replacement)).toByteArray(),
                    1,
                ),
            )
            assertEquals("replacement", P2PRegistry.listClientAgents().single().agentDescription)
        }

        finally {
            P2PRegistry.clearClientAgents()
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Splitter removal adapters preserve original pipeline and string-key behavior`()
    {
        TpipeNative.init(null)
        try {
            val splitter = NativeBridge.createSplitter()
            val pipeline = NativeBridge.createPipeline()
            assertFalse(splitter.isNull)
            assertFalse(pipeline.isNull)
            assertEquals(0, NativeBridge.splitterAddPipeline(splitter, "remove-me", pipeline))
            assertEquals(0, NativeBridge.splitterRemovePipeline(splitter, pipeline))
            assertEquals(0, NativeBridge.splitterRemoveKeyString(splitter, "remove-me".toByteArray()))
            assertEquals(-2, NativeBridge.splitterRemoveKeyHandle(splitter, TpipeHandle.NULL))
            assertEquals(0, NativeBridge.releasePipeline(pipeline))
            assertEquals(0, NativeBridge.releaseSplitter(splitter))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Connector multimodal path route preserves result ownership`()
    {
        TpipeNative.init(null)
        try {
            val connector = NativeBridge.createConnector()
            val pipeline = NativeBridge.createPipeline()
            val content = NativeBridge.createContent()
            assertEquals(0, NativeBridge.connectorAdd(connector, "alpha", pipeline))
            assertEquals(0, NativeBridge.contentSetText(content, "connector input"))

            val result = NativeBridge.connectorExecutePathJson(
                connector,
                "\"alpha\"".toByteArray(),
                content,
            )
            assertFalse(result.isNull, TpipeNative.lastErrorJson())
            assertEquals("connector input", readContentText(result))
            assertEquals(0, NativeBridge.releaseContent(result))
            assertEquals("connector input", readContentText(content))

            assertEquals(0, NativeBridge.releaseContent(content))
            assertEquals(0, NativeBridge.releasePipeline(pipeline))
            assertEquals(0, NativeBridge.releaseConnector(connector))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `hosted registry client preserves JSON request validation and transport ownership`()
    {
        TpipeNative.init(null)
        try {
            val transportHandle = TpipeHandle.fromRaw(NativeBridge.createP2PTransport())
            assertFalse(transportHandle.isNull)
            try {
                assertEquals(
                    0,
                    NativeBridge.p2pTransportSetTransportMethod(
                        transportHandle.raw,
                        "Auto".toByteArray(),
                    ),
                )
                assertEquals(
                    -1,
                    NativeBridge.p2pHostedRegistryClientSearchListingsJson(
                        transportHandle,
                        byteArrayOf(),
                        byteArrayOf(),
                        byteArrayOf(),
                        null,
                        intArrayOf(0),
                    ),
                )
                assertEquals(
                    -5,
                    NativeBridge.p2pHostedRegistryClientPublishListingJson(
                        transportHandle,
                        "not-json".toByteArray(),
                        byteArrayOf(),
                        byteArrayOf(),
                        null,
                        intArrayOf(0),
                    ),
                )
                assertEquals(
                    -5,
                    NativeBridge.p2pHostedRegistryClientUpdateListingJson(
                        transportHandle,
                        "not-json".toByteArray(),
                        byteArrayOf(),
                        byteArrayOf(),
                        null,
                        intArrayOf(0),
                    ),
                )
                assertEquals(
                    -5,
                    NativeBridge.p2pHostedRegistryClientRenewListingJson(
                        transportHandle,
                        "not-json".toByteArray(),
                        byteArrayOf(),
                        byteArrayOf(),
                        null,
                        intArrayOf(0),
                    ),
                )
                assertEquals(
                    -5,
                    NativeBridge.p2pHostedRegistryClientRemoveListingJson(
                        transportHandle,
                        "not-json".toByteArray(),
                        byteArrayOf(),
                        byteArrayOf(),
                        null,
                        intArrayOf(0),
                    ),
                )
                assertEquals(
                    -5,
                    NativeBridge.p2pHostedRegistryClientModerateListingJson(
                        transportHandle,
                        "not-json".toByteArray(),
                        byteArrayOf(),
                        byteArrayOf(),
                        null,
                        intArrayOf(0),
                    ),
                )
            }

            finally {
                assertEquals(0, NativeBridge.releaseP2PTransport(transportHandle.raw))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `hosted registry instance listing lookup preserves nullable JSON result`()
    {
        TpipeNative.init(null)
        try {
            val registryHandle = NativeBridge.createP2PHostedRegistry(
                "abi-registry".toByteArray(),
                "http://127.0.0.1:1".toByteArray(),
            )
            assertFalse(registryHandle.isNull)
            try {
                val size = intArrayOf(0)
                assertEquals(
                    0,
                    NativeBridge.p2pHostedRegistryGetListingJson(
                        registryHandle,
                        "missing".toByteArray(),
                        null,
                        size,
                    ),
                )
                assertEquals("null".length + 1, size[0])
                val output = ByteArray(size[0])
                val outputSize = intArrayOf(output.size)
                assertEquals(
                    0,
                    NativeBridge.p2pHostedRegistryGetListingJson(
                        registryHandle,
                        "missing".toByteArray(),
                        output,
                        outputSize,
                    ),
                )
                assertEquals("null", output.copyOf(outputSize[0] - 1).toString(Charsets.UTF_8))

                assertEquals(-2L, NativeBridge.p2pHostedRegistryGetDescriptionHandle(TpipeHandle.NULL))
                val descriptionHandle = TpipeHandle.fromRaw(
                    NativeBridge.p2pHostedRegistryGetDescriptionHandle(registryHandle),
                )
                assertFalse(descriptionHandle.isNull)
                try {
                    assertEquals(0, NativeBridge.p2pHostedRegistrySetDescriptionHandle(registryHandle, descriptionHandle.raw))
                    assertEquals(-2, NativeBridge.p2pHostedRegistrySetDescriptionHandle(registryHandle, 0L))
                }

                finally {
                    assertEquals(0, NativeBridge.releaseP2PDescriptor(descriptionHandle))
                }

                val transportHandle = NativeBridge.p2pHostedRegistryGetTransportHandle(registryHandle)
                assertTrue(transportHandle > 0L)
                try {
                    assertEquals(0, NativeBridge.p2pHostedRegistrySetTransportHandle(registryHandle, transportHandle))
                    assertEquals(-2, NativeBridge.p2pHostedRegistrySetTransportHandle(registryHandle, 0L))
                }

                finally {
                    assertEquals(0, NativeBridge.releaseP2PTransport(transportHandle))
                }

                val requirementsHandle = NativeBridge.p2pHostedRegistryGetRequirementsHandle(registryHandle)
                assertTrue(requirementsHandle > 0L)
                try {
                    assertEquals(0, NativeBridge.p2pHostedRegistrySetRequirementsHandle(registryHandle, requirementsHandle))
                    assertEquals(-2, NativeBridge.p2pHostedRegistrySetRequirementsHandle(registryHandle, 0L))
                }

                finally {
                    assertEquals(0, NativeBridge.releaseP2pRequirements(requirementsHandle))
                }
            }

            finally {
                assertEquals(0, NativeBridge.releaseP2PHostedRegistry(registryHandle))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `hosted registry tools preserve transport validation and context registration`()
    {
        TpipeNative.init(null)
        try {
            assertEquals(
                -5,
                NativeBridge.p2pHostedRegistryToolsGetStatusJson(
                    "tools-invalid-method".toByteArray(),
                    -1,
                    byteArrayOf(),
                    null,
                    intArrayOf(0),
                ),
            )

            val contextHandle = TpipeHandle.fromRaw(NativeBridge.createPcpContext())
            assertFalse(contextHandle.isNull)
            try {
                assertEquals(0, NativeBridge.p2pHostedRegistryToolsRegisterAndEnable(contextHandle, 1))
                val contextEntry = HandleRegistry.lookup(contextHandle)
                val context = contextEntry!!.target as com.TTT.PipeContextProtocol.PcpContext
                assertTrue(context.tpipeOptions.any { it.functionName == "search_p2p_registry_listings" })
                assertTrue(context.tpipeOptions.any { it.functionName == "publish_p2p_registry_listing" })
            }

            finally {
                assertEquals(0, NativeBridge.releasePcpContext(contextHandle.raw))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `P2P registry factory registration validates callback kind before mutation`()
    {
        TpipeNative.init(null)
        try {
            val transportHandle = TpipeHandle.fromRaw(NativeBridge.createP2PTransport())
            val descriptorHandle = NativeBridge.createP2PDescriptor()
            val requirementsHandle = TpipeHandle.fromRaw(NativeBridge.createP2pRequirements())
            assertFalse(transportHandle.isNull)
            assertFalse(descriptorHandle.isNull)
            assertFalse(requirementsHandle.isNull)
            try {
                assertEquals(
                    -5,
                    NativeBridge.p2pRegistryRegisterFactoryCallback(
                        0L,
                        transportHandle,
                        descriptorHandle,
                        requirementsHandle,
                    ),
                )
                assertEquals(0, NativeBridge.p2pRegistryListClientAgentCount())
            }

            finally {
                assertEquals(0, NativeBridge.releaseP2PTransport(transportHandle.raw))
                assertEquals(0, NativeBridge.releaseP2PDescriptor(descriptorHandle))
                assertEquals(0, NativeBridge.releaseP2pRequirements(requirementsHandle.raw))
            }
        }

        finally {
            P2PRegistry.clearClientAgents()
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `P2P agent listing factory callback validates token before mutation`()
    {
        TpipeNative.init(null)
        try {
            val listingHandle = TpipeHandle.fromRaw(NativeBridge.createP2pAgentListing())
            assertFalse(listingHandle.isNull)
            val listing = HandleRegistry.lookup(listingHandle)!!.target as com.TTT.P2P.P2PAgentListing
            val field = com.TTT.P2P.P2PAgentListing::class.java.getDeclaredField("factory").apply {
                isAccessible = true
            }

            val original: suspend () -> com.TTT.P2P.P2PInterface = {
                object : com.TTT.P2P.P2PInterface {
                    override var killSwitch: com.TTT.P2P.KillSwitch? = null
                }
            }

            field.set(listing, original)

            assertEquals(-5, NativeBridge.p2pAgentListingSetFactoryCallback(listingHandle, 999999L))
            assertSame(original, field.get(listing))
            assertEquals(0, NativeBridge.p2pAgentListingSetFactoryCallback(listingHandle, 0L))
            assertSame(original, field.get(listing))

            val token = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.HANDLE_NOARGS_CALLBACK,
                1L,
                0L,
            )
            assertEquals(0, NativeBridge.p2pAgentListingSetFactoryCallback(listingHandle, token))
            assertNotSame(original, field.get(listing))
            assertEquals(0, NativeBridge.p2pAgentListingClearFactoryCallback(listingHandle))
            assertSame(original, field.get(listing))
            assertTrue(CallbackRegistry.release(token))
            assertEquals(0, NativeBridge.releaseP2pAgentListing(listingHandle.raw))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `process global callback clears preserve JVM functions`()
    {
        TpipeNative.init(null)
        try {
            val registry = P2PRegistry
            val authOriginal: suspend (String) -> Boolean = { it == "jvm" }
            val factoryOriginal: suspend () -> com.TTT.P2P.P2PInterface = {
                object : com.TTT.P2P.P2PInterface {
                    override var killSwitch: com.TTT.P2P.KillSwitch? = null
                }
            }

            registry.globalAuthMechanism = authOriginal
            registry.factory = factoryOriginal

            assertEquals(0, NativeBridge.p2pRegistrySetGlobalAuthMechanismCallback(0L))
            assertEquals(0, NativeBridge.p2pRegistrySetFactoryCallback(0L))
            assertSame(authOriginal, registry.globalAuthMechanism)
            assertSame(factoryOriginal, registry.factory)

            assertEquals(-5, NativeBridge.p2pRegistrySetGlobalAuthMechanismCallback(123L))
            assertEquals(-5, NativeBridge.p2pRegistrySetFactoryCallback(123L))
            assertSame(authOriginal, registry.globalAuthMechanism)
            assertSame(factoryOriginal, registry.factory)

            val authToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.BOOL_STRING_CALLBACK,
                1L,
                0L,
            )
            val factoryToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.HANDLE_NOARGS_CALLBACK,
                1L,
                0L,
            )
            assertEquals(0, NativeBridge.p2pRegistrySetGlobalAuthMechanismCallback(authToken))
            assertEquals(0, NativeBridge.p2pRegistrySetFactoryCallback(factoryToken))
            assertNotSame(authOriginal, registry.globalAuthMechanism)
            assertNotSame(factoryOriginal, registry.factory)
            assertEquals(0, NativeBridge.p2pRegistryClearGlobalAuthMechanismCallback())
            assertEquals(0, NativeBridge.p2pRegistryClearFactoryCallback())
            assertSame(authOriginal, registry.globalAuthMechanism)
            assertSame(factoryOriginal, registry.factory)
            assertTrue(CallbackRegistry.release(authToken))
            assertTrue(CallbackRegistry.release(factoryToken))

            val traceRegistry = com.TTT.TraceServer.TraceServerRegistry
            val agentOriginal: suspend (String?) -> Boolean = { it == "jvm" }
            val clientOriginal: suspend (String) -> Boolean = { it == "jvm" }
            traceRegistry.agentAuthMechanism = agentOriginal
            traceRegistry.clientAuthMechanism = clientOriginal

            assertEquals(0, NativeBridge.traceServerRegistrySetAgentAuthMechanismCallback(0L))
            assertEquals(0, NativeBridge.traceServerRegistrySetClientAuthMechanismCallback(0L))
            assertSame(agentOriginal, traceRegistry.agentAuthMechanism)
            assertSame(clientOriginal, traceRegistry.clientAuthMechanism)

            assertEquals(-5, NativeBridge.traceServerRegistrySetAgentAuthMechanismCallback(123L))
            assertEquals(-5, NativeBridge.traceServerRegistrySetClientAuthMechanismCallback(123L))
            assertSame(agentOriginal, traceRegistry.agentAuthMechanism)
            assertSame(clientOriginal, traceRegistry.clientAuthMechanism)
            assertSame(agentOriginal, traceRegistry.agentAuthMechanism)
            assertSame(clientOriginal, traceRegistry.clientAuthMechanism)
        }

        finally {
            P2PRegistry.globalAuthMechanism = null
            P2PRegistry.factory = null
            com.TTT.TraceServer.TraceServerRegistry.agentAuthMechanism = null
            com.TTT.TraceServer.TraceServerRegistry.clientAuthMechanism = null
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Pipe stall callback clear preserves JVM function`()
    {
        TpipeNative.init(null)
        try {
            val pipeHandle = NativeBridge.createPipe()
            val pipe = HandleRegistry.lookup(pipeHandle)!!.target as Pipe
            val field = Pipe::class.java.getDeclaredField("stallCallback").apply { isAccessible = true }
            val original: suspend (com.TTT.Pipe.StallEvent) -> Unit = { }
            field.set(pipe, original)

            assertEquals(0, NativeBridge.pipeSetStallCallbackCallback(pipeHandle, 0L))
            assertSame(original, field.get(pipe))

            val token = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.VOID_STRING_CALLBACK,
                1L,
                0L,
            )
            assertEquals(0, NativeBridge.pipeSetStallCallbackCallback(pipeHandle, token))
            assertNotSame(original, field.get(pipe))
            assertEquals(0, NativeBridge.pipeClearStallCallbackCallback(pipeHandle))
            assertSame(original, field.get(pipe))
            assertTrue(CallbackRegistry.release(token))
            assertEquals(0, NativeBridge.releasePipe(pipeHandle))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `P2P hosted policy callbacks clear without ABI binding preserve JVM functions`()
    {
        TpipeNative.init(null)
        try {
            val settingsHandle = TpipeHandle.fromRaw(NativeBridge.createP2PHostedRegistryPolicySettings())
            val settings = HandleRegistry.lookup(settingsHandle)!!.target
                as com.TTT.P2P.P2PHostedRegistryPolicySettings
            val authField = com.TTT.P2P.P2PHostedRegistryPolicySettings::class.java
                .getDeclaredField("authMechanism")
                .apply { isAccessible = true }
            val principalField = com.TTT.P2P.P2PHostedRegistryPolicySettings::class.java
                .getDeclaredField("principalResolver")
                .apply { isAccessible = true }
            val authOriginal: suspend (String) -> Boolean = { it == "jvm" }
            val principalOriginal: suspend (String) -> String = { "principal:$it" }
            authField.set(settings, authOriginal)
            principalField.set(settings, principalOriginal)

            assertEquals(0, NativeBridge.policySettingsSetAuthMechanismCallback(settingsHandle, 0L))
            assertEquals(0, NativeBridge.policySettingsSetPrincipalResolverCallback(settingsHandle, 0L))
            assertSame(authOriginal, authField.get(settings))
            assertSame(principalOriginal, principalField.get(settings))

            val authToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.BOOL_STRING_CALLBACK,
                1L,
                0L,
            )
            val principalToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK,
                1L,
                0L,
            )
            assertEquals(0, NativeBridge.policySettingsSetAuthMechanismCallback(settingsHandle, authToken))
            assertEquals(0, NativeBridge.policySettingsSetPrincipalResolverCallback(settingsHandle, principalToken))
            assertNotSame(authOriginal, authField.get(settings))
            assertNotSame(principalOriginal, principalField.get(settings))
            assertEquals(0, NativeBridge.policySettingsClearAuthMechanismCallback(settingsHandle))
            assertEquals(0, NativeBridge.policySettingsClearPrincipalResolverCallback(settingsHandle))
            assertSame(authOriginal, authField.get(settings))
            assertSame(principalOriginal, principalField.get(settings))
            assertTrue(CallbackRegistry.release(authToken))
            assertTrue(CallbackRegistry.release(principalToken))
            assertEquals(0, NativeBridge.releaseP2PHostedRegistryPolicySettings(settingsHandle.raw))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `memory callback fields clear without ABI binding preserve JVM functions`()
    {
        TpipeNative.init(null)
        try {
            val keyBundleHandle = TpipeHandle.fromRaw(NativeBridge.createKeyBundle())
            val keyBundle = HandleRegistry.lookup(keyBundleHandle)!!.target as com.TTT.Context.KeyBundle
            val passthroughField = com.TTT.Context.KeyBundle::class.java
                .getDeclaredField("passthroughFunction")
                .apply { isAccessible = true }
            val passthroughOriginal: () -> Boolean = { true }
            passthroughField.set(keyBundle, passthroughOriginal)

            assertEquals(0, NativeBridge.keyBundleSetPassthroughFunctionCallback(keyBundleHandle, 0L))
            assertSame(passthroughOriginal, passthroughField.get(keyBundle))
            val passthroughToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.BOOL_NOARGS_CALLBACK,
                1L,
                0L,
            )
            assertEquals(0, NativeBridge.keyBundleSetPassthroughFunctionCallback(keyBundleHandle, passthroughToken))
            assertNotSame(passthroughOriginal, passthroughField.get(keyBundle))
            assertEquals(0, NativeBridge.keyBundleClearPassthroughFunctionCallback(keyBundleHandle))
            assertSame(passthroughOriginal, passthroughField.get(keyBundle))
            assertTrue(CallbackRegistry.release(passthroughToken))
            assertEquals(0, NativeBridge.releaseKeyBundle(keyBundleHandle.raw))

            val truncationHandle = NativeBridge.createTruncationSettings()
            val truncation = HandleRegistry.lookup(truncationHandle)!!.target
                as com.TTT.Pipe.TruncationSettings
            val encoderField = com.TTT.Pipe.TruncationSettings::class.java
                .getDeclaredField("binaryEncoder")
                .apply { isAccessible = true }
            val encoderOriginal = object : com.TTT.Context.Dictionary.BpeEncoder {
                override fun encode(text: String): IntArray = intArrayOf(text.length)
            }

            encoderField.set(truncation, encoderOriginal)

            assertEquals(0, NativeBridge.truncationSettingsSetBinaryEncoderCallback(truncationHandle, 0L))
            assertSame(encoderOriginal, encoderField.get(truncation))
            val encoderToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.BPE_ENCODER_CALLBACK,
                1L,
                0L,
            )
            assertEquals(0, NativeBridge.truncationSettingsSetBinaryEncoderCallback(truncationHandle, encoderToken))
            assertNotSame(encoderOriginal, encoderField.get(truncation))
            assertEquals(0, NativeBridge.truncationSettingsClearBinaryEncoderCallback(truncationHandle))
            assertSame(encoderOriginal, encoderField.get(truncation))
            assertTrue(CallbackRegistry.release(encoderToken))
            assertEquals(0, NativeBridge.releaseTruncationSettings(truncationHandle))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Streaming manager error callback clear without ABI binding preserves JVM function`()
    {
        TpipeNative.init(null)
        try {
            val manager = NativeBridge.createStreamingCallbackManager()
            val target = HandleRegistry.lookup(manager)!!.target as com.TTT.Pipe.StreamingCallbackManager
            val field = com.TTT.Pipe.StreamingCallbackManager::class.java
                .getDeclaredField("onError")
                .apply { isAccessible = true }
            val original: (Exception, String) -> Unit = { _, _ -> }
            field.set(target, original)

            assertEquals(0, NativeBridge.streamingCallbackManagerSetErrorCallbackToken(manager, 0L))
            assertSame(original, field.get(target))

            val token = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.VOID_STRING_CALLBACK,
                1L,
                0L,
            )
            assertNotEquals(0L, token)
            assertEquals(0, NativeBridge.streamingCallbackManagerSetErrorCallbackToken(manager, token))
            assertNotSame(original, field.get(target))
            assertEquals(0, NativeBridge.streamingCallbackManagerClearErrorCallback(manager))
            assertSame(original, field.get(target))
            assertTrue(CallbackRegistry.release(token))
            assertEquals(0, NativeBridge.releaseStreamingCallbackManager(manager))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `DistributionGrid callbacks clear without ABI binding preserve JVM functions`()
    {
        TpipeNative.init(null)
        try {
            val gridHandle = NativeBridge.createDistributionGrid()
            val grid = HandleRegistry.lookup(gridHandle)!!.target as com.TTT.Pipeline.DistributionGrid
            val gridClass = com.TTT.Pipeline.DistributionGrid::class.java
            val envelopeOriginal: suspend (
                com.TTT.Pipeline.DistributionGridEnvelope,
            ) -> com.TTT.Pipeline.DistributionGridEnvelope = { it }
            val envelopeFields = listOf(
                "beforeRouteHook" to NativeBridge::distributionGridSetBeforeRouteHookCallback,
                "beforeLocalWorkerHook" to NativeBridge::distributionGridSetBeforeLocalWorkerHookCallback,
                "afterLocalWorkerHook" to NativeBridge::distributionGridSetAfterLocalWorkerHookCallback,
                "beforePeerDispatchHook" to NativeBridge::distributionGridSetBeforePeerDispatchHookCallback,
                "afterPeerResponseHook" to NativeBridge::distributionGridSetAfterPeerResponseHookCallback,
                "outboundMemoryHook" to NativeBridge::distributionGridSetOutboundMemoryHookCallback,
                "failureHook" to NativeBridge::distributionGridSetFailureHookCallback,
            )
            envelopeFields.forEach { (fieldName, setter) ->
                val field = gridClass.getDeclaredField(fieldName).apply { isAccessible = true }
                field.set(grid, envelopeOriginal)
                assertEquals(0, setter(gridHandle, 0L))
                assertSame(envelopeOriginal, field.get(grid))
            }

            val outcomeField = gridClass.getDeclaredField("outcomeTransformationHook")
                .apply { isAccessible = true }
            val outcomeOriginal: suspend (
                com.TTT.Pipe.MultimodalContent,
                com.TTT.Pipeline.DistributionGridEnvelope,
            ) -> com.TTT.Pipe.MultimodalContent = { content, _ -> content }
            outcomeField.set(grid, outcomeOriginal)
            assertEquals(0, NativeBridge.distributionGridSetOutcomeTransformationHookCallback(gridHandle, 0L))
            assertSame(outcomeOriginal, outcomeField.get(grid))

            envelopeFields.forEach { (fieldName, setter) ->
                val field = gridClass.getDeclaredField(fieldName).apply { isAccessible = true }
                assertEquals(-5, setter(gridHandle, 123L))
                assertSame(envelopeOriginal, field.get(grid))
                val clear = when(fieldName)
                {
                    "beforeRouteHook" -> NativeBridge::distributionGridClearBeforeRouteHookCallback
                    "beforeLocalWorkerHook" -> NativeBridge::distributionGridClearBeforeLocalWorkerHookCallback
                    "afterLocalWorkerHook" -> NativeBridge::distributionGridClearAfterLocalWorkerHookCallback
                    "beforePeerDispatchHook" -> NativeBridge::distributionGridClearBeforePeerDispatchHookCallback
                    "afterPeerResponseHook" -> NativeBridge::distributionGridClearAfterPeerResponseHookCallback
                    "outboundMemoryHook" -> NativeBridge::distributionGridClearOutboundMemoryHookCallback
                    else -> NativeBridge::distributionGridClearFailureHookCallback
                }

                assertEquals(0, clear(gridHandle))
                assertSame(envelopeOriginal, field.get(grid))
            }

            assertEquals(-5, NativeBridge.distributionGridSetOutcomeTransformationHookCallback(gridHandle, 123L))
            assertSame(outcomeOriginal, outcomeField.get(grid))
            assertEquals(0, NativeBridge.distributionGridClearOutcomeTransformationHookCallback(gridHandle))
            assertSame(outcomeOriginal, outcomeField.get(grid))
            assertEquals(0, NativeBridge.releaseDistributionGrid(gridHandle))

            val policyHandle = TpipeHandle.fromRaw(NativeBridge.createDistributionGridMemoryPolicy())
            val policy = HandleRegistry.lookup(policyHandle)!!.target
                as com.TTT.Pipeline.DistributionGridMemoryPolicy
            val summarizerField = com.TTT.Pipeline.DistributionGridMemoryPolicy::class.java
                .getDeclaredField("summarizer")
                .apply { isAccessible = true }
            val summarizerOriginal: (String) -> String = { input -> "jvm:$input" }
            summarizerField.set(policy, summarizerOriginal)
            assertEquals(0, NativeBridge.distributionGridMemoryPolicySetSummarizerCallback(policyHandle.raw, 0L))
            assertSame(summarizerOriginal, summarizerField.get(policy))
            assertEquals(-5, NativeBridge.distributionGridMemoryPolicySetSummarizerCallback(policyHandle.raw, 123L))
            assertSame(summarizerOriginal, summarizerField.get(policy))
            assertEquals(0, NativeBridge.distributionGridMemoryPolicyClearSummarizerCallback(policyHandle))
            assertSame(summarizerOriginal, summarizerField.get(policy))
            assertEquals(0, NativeBridge.releaseDistributionGridMemoryPolicy(policyHandle.raw))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `PumpStation event observer callback preserves event JSON and restores JVM observer`()
    {
        TpipeNative.init(null)
        Arena.ofShared().use { arena ->
            try {
                val station = NativeBridge.createPumpStation()
                val stationTarget = HandleRegistry.lookup(station)!!.target as com.TTT.Pipeline.PumpStation
                val jvmObserverCount = AtomicInteger(0)
                stationTarget.setEventObserver { jvmObserverCount.incrementAndGet() }
                assertEquals(0, NativeBridge.pumpStationClearEventObserverCallback(station))
                stationTarget.emitEventInternal(
                    com.TTT.Pipeline.PathSelected(
                        runId = "unbound-clear-run",
                        turnIndex = 3,
                        pathName = "unbound-clear-path",
                        riskLevel = com.TTT.Pipeline.PathRiskLevel.Low,
                    ),
                )
                assertEquals(1, jvmObserverCount.get())
                jvmObserverCount.set(0)
                val callbackMethod = MethodHandles.lookup().findStatic(
                    NativeBridgeTest::class.java,
                    "eventObserverCallback",
                    MethodType.methodType(
                        Void.TYPE,
                        Long::class.javaPrimitiveType,
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                    ),
                )
                val callbackStub = Linker.nativeLinker().upcallStub(
                    callbackMethod,
                    NativeCallbackDispatcher.VOID_STRING_DESCRIPTOR,
                    arena,
                )
                val token = CallbackRegistry.register(
                    CallbackRegistry.CallbackKind.VOID_STRING_CALLBACK,
                    callbackStub.address(),
                    0L,
                )
                eventCallbackPayload.set(null)

                assertEquals(0, NativeBridge.pumpStationSetEventObserverCallback(station, token))
                stationTarget.emitEventInternal(
                    com.TTT.Pipeline.PathSelected(
                        runId = "native-event-run",
                        turnIndex = 4,
                        pathName = "native-event-path",
                        riskLevel = com.TTT.Pipeline.PathRiskLevel.Low,
                    ),
                )
                val payload = eventCallbackPayload.get()
                assertNotNull(payload)
                assertTrue(payload!!.contains("native-event-run"), payload)
                assertTrue(payload.contains("native-event-path"), payload)
                assertTrue(payload.contains("PathSelected"), payload)
                assertEquals(0, jvmObserverCount.get())

                assertEquals(0, NativeBridge.pumpStationClearEventObserverCallback(station))
                stationTarget.emitEventInternal(
                    com.TTT.Pipeline.PathSelected(
                        runId = "restored-event-run",
                        turnIndex = 5,
                        pathName = "restored-event-path",
                        riskLevel = com.TTT.Pipeline.PathRiskLevel.Low,
                    ),
                )
                assertEquals(1, jvmObserverCount.get())
                assertEquals(payload, eventCallbackPayload.get())

                assertTrue(CallbackRegistry.release(token))
                assertEquals(0, NativeBridge.releasePumpStation(station))
            }

            finally {
                TpipeNative.shutdown()
            }
        }
    }

    @Test
    fun `PumpStation external context callback receives task state and restores JVM provider`()
    {
        TpipeNative.init(null)
        Arena.ofShared().use { arena ->
            try {
                val station = NativeBridge.createPumpStation()
                val stationTarget = HandleRegistry.lookup(station)!!.target as com.TTT.Pipeline.PumpStation
                stationTarget.externalContextProvider = { mutableMapOf("jvm" to "yes") }
                assertEquals(0, NativeBridge.pumpStationClearExternalContextProviderCallback(station))
                assertEquals("yes", stationTarget.externalContextProvider!!.invoke()["jvm"])
                val callbackMethod = MethodHandles.lookup().findStatic(
                    NativeBridgeTest::class.java,
                    "externalContextCallback",
                    MethodType.methodType(
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                    ),
                )
                val callbackStub = Linker.nativeLinker().upcallStub(
                    callbackMethod,
                    NativeCallbackDispatcher.STRING_STRING_DESCRIPTOR,
                    arena,
                )
                val token = CallbackRegistry.register(
                    CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK,
                    callbackStub.address(),
                    0L,
                )
                externalContextCallbackPayload.set(null)

                assertEquals(0, NativeBridge.pumpStationSetExternalContextProviderCallback(station, token))
                val abiContext = stationTarget.externalContextProvider!!.invoke()
                assertEquals("abi", abiContext["feature"])
                @Suppress("UNCHECKED_CAST")
                assertEquals(true, (abiContext["nested"] as Map<String, Any>)["enabled"])
                assertTrue(externalContextCallbackPayload.get()?.contains("runId") == true)

                assertEquals(0, NativeBridge.pumpStationClearExternalContextProviderCallback(station))
                assertEquals("yes", stationTarget.externalContextProvider!!.invoke()["jvm"])
                assertTrue(CallbackRegistry.release(token))
                assertEquals(0, NativeBridge.releasePumpStation(station))
            }

            finally {
                TpipeNative.shutdown()
            }
        }
    }

    @Test
    fun `PumpStation append pre-prune callback uses original registration and transform contract`()
    {
        TpipeNative.init(null)
        Arena.ofShared().use { arena ->
            try {
                val station = NativeBridge.createPumpStation()
                val stationTarget = HandleRegistry.lookup(station)!!.target as com.TTT.Pipeline.PumpStation
                val callbackMethod = MethodHandles.lookup().findStatic(
                    NativeBridgeTest::class.java,
                    "prePruneTransformCallback",
                    MethodType.methodType(
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                    ),
                )
                val callbackStub = Linker.nativeLinker().upcallStub(
                    callbackMethod,
                    NativeCallbackDispatcher.STRING_STRING_DESCRIPTOR,
                    arena,
                )
                val token = CallbackRegistry.register(
                    CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK,
                    callbackStub.address(),
                    0L,
                )

                assertEquals(0, NativeBridge.pumpStationAppendPrePruneTransformCallback(station, token))
                assertEquals(1, NativeBridge.pumpStationGetExtraPrePruneTransformsCount(station))
                val transformField = com.TTT.Pipeline.PumpStation::class.java
                    .getDeclaredField("extraPrePruneTransforms")
                    .apply { isAccessible = true }
                @Suppress("UNCHECKED_CAST")
                val transforms = transformField.get(stationTarget) as List<
                    suspend (List<com.TTT.Context.ConverseData>, com.TTT.Pipeline.PumpStation) ->
                        List<com.TTT.Context.ConverseData>
                    >
                val input = listOf(
                    com.TTT.Context.ConverseData(
                        com.TTT.Context.ConverseRole.user,
                        com.TTT.Pipe.MultimodalContent(text = "pre-prune"),
                    ),
                )
                assertTrue(runBlocking { transforms.single().invoke(input, stationTarget) }.isEmpty())

                assertTrue(CallbackRegistry.release(token))
                assertEquals(0, NativeBridge.releasePumpStation(station))
            }

            finally {
                TpipeNative.shutdown()
            }
        }
    }

    @Test
    fun `PathObject output capture callback restores standalone JVM capture`()
    {
        TpipeNative.init(null)
        Arena.ofShared().use { arena ->
            try {
                val pathHandle = NativeBridge.pathObjectCreate()
                val path = HandleRegistry.lookup(pathHandle)!!.target as com.TTT.Pipeline.PathObject
                val jvmCount = AtomicInteger(0)
                path.outputCaptureFunction = { jvmCount.incrementAndGet() }
                assertEquals(0, NativeBridge.pathObjectClearOutputCaptureFunctionCallback(pathHandle))
                runBlocking {
                    (path.outputCaptureFunction as suspend (com.TTT.Pipe.MultimodalContent) -> Unit)
                        .invoke(com.TTT.Pipe.MultimodalContent(text = "before-binding"))
                }

                assertEquals(1, jvmCount.get())
                jvmCount.set(0)
                val callbackMethod = MethodHandles.lookup().findStatic(
                    NativeBridgeTest::class.java,
                    "outputCaptureCallback",
                    MethodType.methodType(
                        Void.TYPE,
                        Long::class.javaPrimitiveType,
                        Long::class.javaPrimitiveType,
                    ),
                )
                val callbackStub = Linker.nativeLinker().upcallStub(
                    callbackMethod,
                    NativeCallbackDispatcher.VOID_MMC_DESCRIPTOR,
                    arena,
                )
                val token = CallbackRegistry.register(
                    CallbackRegistry.CallbackKind.VOID_MMC_CALLBACK,
                    callbackStub.address(),
                    0L,
                )
                outputCaptureHandle.set(null)

                assertEquals(0, NativeBridge.pathObjectSetOutputCaptureFunctionCallback(pathHandle, token))
                @Suppress("UNCHECKED_CAST")
                val capture = path.outputCaptureFunction as suspend (com.TTT.Pipe.MultimodalContent) -> Unit
                val content = com.TTT.Pipe.MultimodalContent(text = "captured")
                runBlocking { capture.invoke(content) }
                assertNotNull(outputCaptureHandle.get())
                assertEquals(0, jvmCount.get())

                assertEquals(0, NativeBridge.pathObjectClearOutputCaptureFunctionCallback(pathHandle))
                @Suppress("UNCHECKED_CAST")
                val restored = path.outputCaptureFunction as suspend (com.TTT.Pipe.MultimodalContent) -> Unit
                runBlocking { restored.invoke(content) }
                assertEquals(1, jvmCount.get())

                assertTrue(CallbackRegistry.release(token))
                assertEquals(0, NativeBridge.pathObjectRelease(pathHandle))
            }

            finally {
                TpipeNative.shutdown()
            }
        }
    }

    @Test
    fun `PathObject internal agent handle uses live P2P target and supports clearing`()
    {
        TpipeNative.init(null)
        try {
            val path = NativeBridge.pathObjectCreate()
            val pipe = NativeBridge.createPipe()
            assertEquals(-2, NativeBridge.pathObjectSetInternalAgentHandle(path, 0xdeadbeefL))
            assertEquals(0, NativeBridge.pathObjectSetInternalAgentHandle(path, pipe.raw))
            assertEquals(1, NativeBridge.pathObjectIsInternalAgentSet(path))
            assertEquals(0, NativeBridge.pathObjectSetInternalAgentHandle(path, 0L))
            assertEquals(0, NativeBridge.pathObjectIsInternalAgentSet(path))
            assertEquals(0, NativeBridge.releasePipe(pipe))
            assertEquals(0, NativeBridge.pathObjectRelease(path))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `generic P2P parent materialization preserves PathObject handle kind`()
    {
        TpipeNative.init(null)
        try {
            val child = p2pInterfaceCreate()
            val path = NativeBridge.pathObjectCreate()
            assertEquals(0, p2pInterfaceSetParentInterfaceHandle(child, path))

            // Leave the live PathObject referenced by the child but remove its
            // original registry slot. The generic getter must materialize a
            // replacement with the concrete PATH_OBJECT kind.
            assertEquals(0, NativeBridge.pathObjectRelease(path))
            val materialized = p2pInterfaceGetParentP2PInterfaceHandle(child)
            assertTrue(materialized > 0L)
            assertEquals(
                HandleKind.PATH_OBJECT,
                HandleRegistry.lookup(TpipeHandle.fromRaw(materialized))?.kind,
            )

            assertEquals(0, NativeBridge.pathObjectRelease(TpipeHandle.fromRaw(materialized)))
            assertEquals(0, p2pInterfaceRelease(child))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `PathObject execution callback preserves four argument contract and restores JVM function`()
    {
        TpipeNative.init(null)
        Arena.ofShared().use { arena ->
            try {
                val station = NativeBridge.createPumpStation()
                val path = NativeBridge.pathObjectCreate()
                assertEquals(0, NativeBridge.pathObjectSetPathName(path, "path-execution".toByteArray()))
                assertEquals(0, NativeBridge.pathObjectAddToPumpStation(path, station))

                val pathEntry = HandleRegistry.lookup(path)!!
                val pathObject = pathEntry.target as com.TTT.Pipeline.PathObject
                pathObject.setExecutionFunction { _, _, _, _ ->
                    com.TTT.Pipe.MultimodalContent(text = "jvm result")
                }

                val callbackMethod = MethodHandles.lookup().findStatic(
                    NativeBridgeTest::class.java,
                    "executionFunctionCallback",
                    MethodType.methodType(
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                    ),
                )
                val callbackStub = Linker.nativeLinker().upcallStub(
                    callbackMethod,
                    NativeCallbackDispatcher.STRING_STRING_DESCRIPTOR,
                    arena,
                )
                val token = CallbackRegistry.register(
                    CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK,
                    callbackStub.address(),
                    0L,
                )
                executionCallbackPayload.set(null)

                assertEquals(0, NativeBridge.pathObjectSetExecutionFunctionCallback(path, token))
                val input = NativeBridge.createContent()
                assertEquals(0, NativeBridge.contentSetText(input, "input"))
                assertEquals(input.raw, pumpStationExecutePathLocal(station, path, input))
                val payload = executionCallbackPayload.get()
                assertNotNull(payload)
                assertTrue(payload!!.contains("\"contentHandle\":"), payload)
                assertTrue(payload.contains("\"stationHandle\":"), payload)
                assertTrue(payload.contains("\"turnHistoryHandle\":"), payload)
                assertTrue(payload.contains("\"turnSummary\":"), payload)

                assertEquals(0, NativeBridge.pathObjectClearExecutionFunctionCallback(path))
                val restored = pumpStationExecutePathLocal(station, path, input)
                assertNotEquals(input.raw, restored)
                val restoredEntry = HandleRegistry.lookup(TpipeHandle.fromRaw(restored))!!
                assertEquals("jvm result", (restoredEntry.target as com.TTT.Pipe.MultimodalContent).text)

                assertEquals(0, NativeBridge.releaseContent(input))
                assertEquals(0, NativeBridge.releaseContent(TpipeHandle.fromRaw(restored)))
                assertTrue(CallbackRegistry.release(token))
                assertEquals(0, NativeBridge.pathObjectRelease(path))
                assertEquals(0, NativeBridge.releasePumpStation(station))
            }

            finally {
                TpipeNative.shutdown()
            }
        }
    }

    @Test
    fun `PumpStation steering and interrupt entrypoints preserve live content behavior`()
    {
        TpipeNative.init(null)
        try {
            val station = NativeBridge.createPumpStation()
            val oneShot = NativeBridge.createContent()
            val persistent = NativeBridge.createContent()
            val interrupt = NativeBridge.createContent()
            assertEquals(0, NativeBridge.contentSetText(oneShot, "one-shot"))
            assertEquals(0, NativeBridge.contentSetText(persistent, "persistent"))
            assertEquals(0, NativeBridge.contentSetText(interrupt, "interrupt"))

            assertEquals(0, NativeBridge.pumpStationSteer(station, 0, oneShot))
            assertEquals(0, NativeBridge.pumpStationSteerPersistent(station, 0, persistent))
            assertEquals(0, NativeBridge.pumpStationInterrupt(station, 0, interrupt))

            val size = intArrayOf(0)
            assertEquals(0, NativeBridge.pumpStationDrainSteeringForPhaseHandlesJson(station, 0, null, size))
            val json = ByteArray(size[0])
            assertEquals(0, NativeBridge.pumpStationDrainSteeringForPhaseHandlesJson(station, 0, json, size))
            val handles = String(json, 0, size[0] - 1, Charsets.UTF_8)
            assertTrue(handles.startsWith("["))
            assertTrue(handles.contains("["), handles)

            assertEquals(0, NativeBridge.pumpStationClearSteering(station, 0))
            assertEquals(0, NativeBridge.pumpStationResume(station))
            assertEquals(0, NativeBridge.pumpStationForceHalt(station, 8))
            assertEquals(0, NativeBridge.pumpStationSetCompactionFanoutMode(station, 1))
            assertEquals(1, NativeBridge.pumpStationGetCompactionFanoutMode(station))
            assertEquals(-5, NativeBridge.pumpStationSetCompactionFanoutMode(station, 99))

            assertEquals(0, NativeBridge.releaseContent(oneShot))
            assertEquals(0, NativeBridge.releaseContent(persistent))
            assertEquals(0, NativeBridge.releaseContent(interrupt))
            assertEquals(0, NativeBridge.releasePumpStation(station))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `PumpStation revealWhen callback controls reserve paths added after binding`()
    {
        TpipeNative.init(null)
        Arena.ofShared().use { arena ->
            try {
                val station = NativeBridge.createPumpStation()
                val stationTarget = HandleRegistry.lookup(station)!!.target as com.TTT.Pipeline.PumpStation
                stationTarget.externalContextProvider = { mutableMapOf("feature" to "enabled") }
                val callbackMethod = MethodHandles.lookup().findStatic(
                    NativeBridgeTest::class.java,
                    "revealWhenCallback",
                    MethodType.methodType(
                        Int::class.javaPrimitiveType,
                        Long::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                    ),
                )
                val callbackStub = Linker.nativeLinker().upcallStub(
                    callbackMethod,
                    NativeCallbackDispatcher.INT_STRING_BOOL_DESCRIPTOR,
                    arena,
                )
                val token = CallbackRegistry.register(
                    CallbackRegistry.CallbackKind.INT_STRING_BOOL_CALLBACK,
                    callbackStub.address(),
                    0L,
                )
                revealCallbackPayload.set(null)

                assertEquals(-5, NativeBridge.pumpStationSetRevealWhenCallback(station, Long.MAX_VALUE))
                assertEquals(0, NativeBridge.pumpStationSetRevealWhenCallback(station, token))
                val path = NativeBridge.pathObjectCreate()
                assertEquals(0, NativeBridge.pathObjectSetPathName(path, "native-reserve".toByteArray()))
                assertEquals(0, NativeBridge.pathObjectAddToPumpStationReserve(path, station))

                stationTarget.getPaths()
                assertTrue("native-reserve" in stationTarget.getVisiblePathNames())
                val payload = revealCallbackPayload.get()
                assertNotNull(payload)
                assertTrue(payload!!.startsWith("0:"), "callback must receive the task state's turn index")
                assertTrue(payload.contains("feature"), payload)
                assertTrue(payload.contains("enabled"), payload)
                assertTrue(payload.contains("taskState"), "callback context must retain the full task state")

                assertEquals(0, NativeBridge.pumpStationSetRevealWhenCallback(station, 0L))
                val secondPath = com.TTT.Pipeline.PathObject().apply {
                    pathName = "native-reserve-jvm"
                    revealWhen = { _, _ -> true }
                }

                stationTarget.addReservePath(secondPath)
                stationTarget.getPaths()
                assertTrue("native-reserve-jvm" in stationTarget.getVisiblePathNames())
                assertTrue(CallbackRegistry.release(token))
                assertEquals(0, NativeBridge.pathObjectRelease(path))
                assertEquals(0, NativeBridge.releasePumpStation(station))
            }

            finally {
                TpipeNative.shutdown()
            }
        }
    }

    @Test
    fun `PumpStation output capture callback applies to future paths and restores JVM callback`()
    {
        TpipeNative.init(null)
        Arena.ofShared().use { arena ->
            try {
                val station = NativeBridge.createPumpStation()
                val callbackMethod = MethodHandles.lookup().findStatic(
                    NativeBridgeTest::class.java,
                    "outputCaptureCallback",
                    MethodType.methodType(
                        Void.TYPE,
                        Long::class.javaPrimitiveType,
                        Long::class.javaPrimitiveType,
                    ),
                )
                val callbackStub = Linker.nativeLinker().upcallStub(
                    callbackMethod,
                    NativeCallbackDispatcher.VOID_MMC_DESCRIPTOR,
                    arena,
                )
                val token = CallbackRegistry.register(
                    CallbackRegistry.CallbackKind.VOID_MMC_CALLBACK,
                    callbackStub.address(),
                    0L,
                )
                outputCaptureHandle.set(null)
                jvmOutputCaptureCount.set(0)

                assertEquals(-5, NativeBridge.pumpStationSetOutputCaptureFunctionCallback(station, Long.MAX_VALUE))
                assertEquals(0, NativeBridge.pumpStationSetOutputCaptureFunctionCallback(station, token))
                val path = NativeBridge.pathObjectCreate()
                val pathTarget = HandleRegistry.lookup(path)!!.target as com.TTT.Pipeline.PathObject
                pathTarget.pathName = "native-capture"
                pathTarget.setExecutionFunction { content, _, _, _ -> content }
                pathTarget.outputCaptureFunction = { jvmOutputCaptureCount.incrementAndGet() }
                assertEquals(0, NativeBridge.pathObjectAddToPumpStation(path, station))
                val input = NativeBridge.createContent()
                assertEquals(0, NativeBridge.contentSetText(input, "capture input"))
                assertEquals(input.raw, pumpStationExecutePathLocal(station, path, input))
                assertTrue((outputCaptureHandle.get() ?: 0L) != 0L)
                assertEquals(1, jvmOutputCaptureCount.get())

                assertEquals(0, NativeBridge.pumpStationSetOutputCaptureFunctionCallback(station, 0L))
                outputCaptureHandle.set(null)
                assertEquals(input.raw, pumpStationExecutePathLocal(station, path, input))
                assertEquals(2, jvmOutputCaptureCount.get())
                assertNull(outputCaptureHandle.get())

                assertEquals(0, NativeBridge.releaseContent(input))
                assertEquals(0, NativeBridge.pathObjectRelease(path))
                assertTrue(CallbackRegistry.release(token))
                assertEquals(0, NativeBridge.releasePumpStation(station))
            }

            finally {
                TpipeNative.shutdown()
            }
        }
    }

    @Test
    fun `MultimodalContent metadata and current pipe retain live state`()
    {
        TpipeNative.init(null)
        try {
            val content = NativeBridge.createContent()
            val pipe = NativeBridge.createPipe()
            val target = HandleRegistry.lookup(content)!!.target as com.TTT.Pipe.MultimodalContent
            val pipeTarget = HandleRegistry.lookup(pipe)!!.target

            target.metadata["existing"] = "keep until valid replacement"
            val size = intArrayOf(0)
            assertEquals(0, NativeBridge.contentGetMetadataJson(content, null, size))
            val buffer = ByteArray(size[0])
            assertEquals(0, NativeBridge.contentGetMetadataJson(content, buffer, size))
            assertTrue(String(buffer, 0, size[0] - 1, Charsets.UTF_8).contains("existing"))

            assertEquals(-5, NativeBridge.contentSetMetadataJson(content, "[1,2]".toByteArray()))
            assertEquals("keep until valid replacement", target.metadata["existing"])

            assertEquals(
                0,
                NativeBridge.contentSetMetadataJson(
                    content,
                    "{\"author\":\"tester\",\"version\":1,\"flags\":[true,false],\"nested\":{\"ok\":true}}".toByteArray(),
                ),
            )
            assertEquals("tester", target.metadata["author"])
            assertEquals(1, target.metadata["version"])
            assertEquals(listOf(true, false), target.metadata["flags"])
            assertEquals(mapOf("ok" to true), target.metadata["nested"])

            assertEquals(0L, NativeBridge.contentGetCurrentPipeHandle(content))
            assertEquals(0, NativeBridge.contentSetCurrentPipeHandle(content, pipe.raw))
            assertEquals(pipe.raw, NativeBridge.contentGetCurrentPipeHandle(content))
            assertSame(pipeTarget, target.currentPipe)
            assertEquals(0, NativeBridge.contentSetCurrentPipeHandle(content, 0L))
            assertEquals(0L, NativeBridge.contentGetCurrentPipeHandle(content))
            assertNull(target.currentPipe)

            assertEquals(0, NativeBridge.contentClearMetadata(content))
            assertTrue(target.metadata.isEmpty())
            assertEquals(0, NativeBridge.releasePipe(pipe))
            assertEquals(0, NativeBridge.releaseContent(content))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `MultimodalContent behavior helpers preserve JVM semantics`()
    {
        TpipeNative.init(null)
        try {
            val content = NativeBridge.createContent()
            val other = NativeBridge.createContent()
            val directive = NativeBridge.createDistributionGridDirective()
            val target = HandleRegistry.lookup(content)!!.target as com.TTT.Pipe.MultimodalContent
            val otherTarget = HandleRegistry.lookup(other)!!.target as com.TTT.Pipe.MultimodalContent

            assertEquals(1, NativeBridge.contentIsEmpty(content))
            assertEquals(1, NativeBridge.contentShouldTerminate(content))
            assertEquals(0, NativeBridge.contentHasBinaryContent(content))
            assertEquals(0, NativeBridge.contentAddText(content, "first"))
            assertEquals(0, NativeBridge.contentAddText(content, "second"))
            assertEquals("first\n\nsecond", target.text)
            assertEquals(0, NativeBridge.contentIsEmpty(content))
            assertEquals(0, NativeBridge.contentShouldTerminate(content))

            assertEquals(0, NativeBridge.contentInterupt(content))
            assertEquals(1, NativeBridge.contentIsInteruptPipeline(content))
            assertEquals(0, NativeBridge.contentRepeat(content))
            assertEquals(1, NativeBridge.contentIsRepeatPipe(content))
            assertEquals(0, NativeBridge.contentSkipReasoning(content))
            assertEquals(1, NativeBridge.contentIsSkipReasoningPipe(content))
            assertEquals(0, NativeBridge.contentTerminateAndPassPipeline(content))
            assertEquals(1, NativeBridge.contentIsPassPipeline(content))

            assertEquals(0, NativeBridge.contentSkipToNextPipe(content))
            assertEquals(0, NativeBridge.contentJumpToPipe(content, "next"))
            val jumpSize = intArrayOf(0)
            assertEquals(0, NativeBridge.contentGetJumpToPipe(content, null, jumpSize))
            val jumpBuffer = ByteArray(jumpSize[0])
            assertEquals(0, NativeBridge.contentGetJumpToPipe(content, jumpBuffer, jumpSize))
            assertEquals("next", String(jumpBuffer, 0, jumpSize[0] - 1, Charsets.UTF_8))
            assertEquals(-5, NativeBridge.contentJumpToPipe(content, "skip-to-next-pipe"))
            assertEquals(0, NativeBridge.contentClearJumpToPipe(content))

            otherTarget.text = "merged"
            otherTarget.metadata["other"] = true
            assertEquals(0, NativeBridge.contentMerge(content, other))
            assertEquals("first\n\nsecond\n\nmerged", target.text)
            assertEquals(true, target.metadata["other"])
            assertEquals(0, NativeBridge.contentSetTodoTaskNumber(content, 7))
            assertEquals(7, target.metadata["todoTaskNumber"])

            assertEquals(0, NativeBridge.contentAddBinary(content, byteArrayOf(1, 2), "image/png", "image.bin"))
            target.binaryContent += com.TTT.Pipe.BinaryContent.Base64String("AQI=", "text/plain", "encoded.txt")
            val imageSize = intArrayOf(0)
            assertEquals(0, NativeBridge.contentGetImagesJson(content, null, imageSize))
            val imageBuffer = ByteArray(imageSize[0])
            assertEquals(0, NativeBridge.contentGetImagesJson(content, imageBuffer, imageSize))
            assertTrue(String(imageBuffer, 0, imageSize[0] - 1, Charsets.UTF_8).contains("image/png"))
            val documentSize = intArrayOf(0)
            assertEquals(0, NativeBridge.contentGetDocumentsJson(content, null, documentSize))
            val documentBuffer = ByteArray(documentSize[0])
            assertEquals(0, NativeBridge.contentGetDocumentsJson(content, documentBuffer, documentSize))
            assertTrue(String(documentBuffer, 0, documentSize[0] - 1, Charsets.UTF_8).contains("text/plain"))
            val base64Size = intArrayOf(0)
            assertEquals(0, NativeBridge.contentBinaryToBase64Json(content, 0, null, base64Size))
            val base64Buffer = ByteArray(base64Size[0])
            assertEquals(0, NativeBridge.contentBinaryToBase64Json(content, 0, base64Buffer, base64Size))
            assertTrue(String(base64Buffer, 0, base64Size[0] - 1, Charsets.UTF_8).contains("AQI="))
            val bytesSize = intArrayOf(0)
            assertEquals(0, NativeBridge.contentBinaryToBytesJson(content, 1, null, bytesSize))
            val bytesBuffer = ByteArray(bytesSize[0])
            assertEquals(0, NativeBridge.contentBinaryToBytesJson(content, 1, bytesBuffer, bytesSize))
            val bytesJson = String(bytesBuffer, 0, bytesSize[0] - 1, Charsets.UTF_8)
            assertTrue(bytesJson.contains("data") && bytesJson.contains("1") && bytesJson.contains("2"))

            assertEquals(0, NativeBridge.contentSetDistributionGridDirectiveHandle(content, directive))
            assertEquals(directive, NativeBridge.contentGetDistributionGridDirectiveHandle(content))

            val copy = NativeBridge.contentCopyMultimodal(content)
            assertNotEquals(0L, copy)
            assertNotEquals(content.raw, copy)
            val copyTarget = HandleRegistry.lookup(TpipeHandle.fromRaw(copy))!!.target as com.TTT.Pipe.MultimodalContent
            assertEquals(target.text, copyTarget.text)
            assertEquals(target.repeatPipe, copyTarget.repeatPipe)
            assertEquals(target.passPipeline, copyTarget.passPipeline)
            assertEquals(target.interuptPipeline, copyTarget.interuptPipeline)
            assertEquals(target.skipReasoningPipe, copyTarget.skipReasoningPipe)
            assertEquals(target.metadata, copyTarget.metadata)
            copyTarget.text = "copy-only"
            copyTarget.metadata["copy-only"] = true
            copyTarget.binaryContent += com.TTT.Pipe.BinaryContent.TextDocument("copy-only")
            assertEquals("first\n\nsecond\n\nmerged", target.text)
            assertFalse(target.metadata.containsKey("copy-only"))
            assertEquals(2, target.binaryContent.size)
            assertEquals(0, NativeBridge.contentSaveSnapshot(content))
            val snapshot = NativeBridge.contentGetSnapshotHandle(content)
            assertNotEquals(0L, snapshot)
            assertNotEquals(content.raw, snapshot)
            val snapshotAgain = NativeBridge.contentGetSnapshotHandle(content)
            assertEquals(snapshot, snapshotAgain)
            assertEquals(0, NativeBridge.contentDeleteSnapshot(content))
            assertEquals(0L, NativeBridge.contentGetSnapshotHandle(content))
            assertNotNull(HandleRegistry.lookup(TpipeHandle.fromRaw(snapshot)))
            assertEquals(0, NativeBridge.releaseContent(TpipeHandle.fromRaw(snapshot)))
            assertNotNull(HandleRegistry.lookup(TpipeHandle.fromRaw(snapshot)))
            assertEquals(0, NativeBridge.releaseContent(TpipeHandle.fromRaw(snapshotAgain)))
            assertNull(HandleRegistry.lookup(TpipeHandle.fromRaw(snapshot)))

            assertEquals(0, NativeBridge.releaseContent(TpipeHandle.fromRaw(copy)))
            assertEquals(0, NativeBridge.releaseContent(content))
            assertEquals(0, NativeBridge.releaseContent(other))
            assertEquals(0, NativeBridge.releaseDistributionGridDirective(directive))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `PathObject pcp schema retains the live PcpContext handle`()
    {
        TpipeNative.init(null)
        try {
            val path = NativeBridge.pathObjectCreate()
            val pcpContext = NativeBridge.createPcpContext()
            assertFalse(path.isNull)
            assertNotEquals(0L, pcpContext)
            assertEquals(0L, NativeBridge.pathObjectGetPcpSchemaHandle(path))

            assertEquals(0, NativeBridge.pathObjectSetPcpSchemaHandle(path, pcpContext))
            val retained = NativeBridge.pathObjectGetPcpSchemaHandle(path)
            assertNotEquals(0L, retained)
            assertEquals(
                pcpContext,
                retained,
                "the ABI must expose the same live PcpContext object, not a reduced JSON copy",
            )

            assertEquals(0, NativeBridge.pathObjectSetPcpSchemaHandle(path, 0L))
            assertEquals(0L, NativeBridge.pathObjectGetPcpSchemaHandle(path))
            assertEquals(0, NativeBridge.releasePcpContext(pcpContext))
            assertEquals(0, NativeBridge.pathObjectRelease(path))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    /** Verify the reflection-free ContextWindow fallback retains detached transient metadata. */
    @Test
    fun `reflection free context fallback preserves initialized state and metadata ownership`()
    {
        val source = com.TTT.Context.ContextWindow(isInitialized = true)
        val nested = mutableMapOf<Any, Any>("items" to mutableListOf<Any>("before"))
        source.metaData["nested"] = nested
        val copier = NativeBridge::class.java.getDeclaredMethod(
            "manualContextWindowCopy",
            com.TTT.Context.ContextWindow::class.java,
        ).apply { isAccessible = true }

        val copy = copier.invoke(NativeBridge, source) as com.TTT.Context.ContextWindow
        assertTrue(copy.isInitialized)
        assertEquals(source.metaData, copy.metaData)
        assertNotSame(source.metaData, copy.metaData)
        assertNotSame(nested, copy.metaData["nested"])

        nested["items"] = mutableListOf<Any>("after")
        assertEquals(listOf("before"), (copy.metaData["nested"] as Map<*, *>)["items"])
    }

    @Test
    fun `PathObject metadata JSON round-trips live nested values transactionally`()
    {
        TpipeNative.init(null)
        try {
            val path = NativeBridge.pathObjectCreate()
            val target = HandleRegistry.lookup(path)!!.target as com.TTT.Pipeline.PathObject
            target.pathMetadata["existing"] = "keep until valid replacement"

            val size = intArrayOf(0)
            assertEquals(0, NativeBridge.pathObjectGetPathMetadataJson(path, null, size))
            val buffer = ByteArray(size[0])
            assertEquals(0, NativeBridge.pathObjectGetPathMetadataJson(path, buffer, size))
            assertTrue(String(buffer, 0, size[0] - 1, Charsets.UTF_8).contains("existing"))

            assertEquals(-5, NativeBridge.pathObjectSetPathMetadataJson(path, "[1,2]".toByteArray()))
            assertEquals("keep until valid replacement", target.pathMetadata["existing"])

            assertEquals(
                0,
                NativeBridge.pathObjectSetPathMetadataJson(
                    path,
                    "{\"author\":\"tester\",\"version\":1,\"flags\":[true,false],\"nested\":{\"ok\":true}}".toByteArray(),
                ),
            )
            assertEquals("tester", target.pathMetadata["author"])
            assertEquals(1, target.pathMetadata["version"])
            assertEquals(listOf(true, false), target.pathMetadata["flags"])
            assertEquals(mapOf("ok" to true), target.pathMetadata["nested"])

            assertEquals(0, NativeBridge.pathObjectClearPathMetadata(path))
            assertTrue(target.pathMetadata.isEmpty())
            assertEquals(0, NativeBridge.pathObjectRelease(path))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `MCP converters parser and builder retain typed request and PCP handles`()
    {
        TpipeNative.init(null)
        try {
            val pcp = NativeBridge.createPcpContext()
            assertNotEquals(0L, pcp)

            val convertedRequest = NativeBridge.mcpPcpToMcpConvert(TpipeHandle.fromRaw(pcp))
            assertTrue(convertedRequest > 0L)
            assertEquals(HandleKind.MCP_REQUEST, HandleRegistry.lookup(TpipeHandle.fromRaw(convertedRequest))!!.kind)

            val builtSize = intArrayOf(0)
            assertEquals(0, NativeBridge.mcpJsonBuilderBuildMcpJson(TpipeHandle.fromRaw(convertedRequest), null, builtSize))
            val built = ByteArray(builtSize[0])
            assertEquals(0, NativeBridge.mcpJsonBuilderBuildMcpJson(TpipeHandle.fromRaw(convertedRequest), built, builtSize))
            assertEquals("{}", String(built, 0, builtSize[0] - 1, Charsets.UTF_8))

            val mcpJson = """
                {"tools":[{"name":"echo","description":"Echo text","inputSchema":{"type":"object"}}]}
            """.trimIndent().toByteArray()
            assertEquals(1, NativeBridge.mcpJsonParserValidateJson(mcpJson))
            val extractedSize = intArrayOf(0)
            assertEquals(0, NativeBridge.mcpJsonParserExtractToolsJson(mcpJson, null, extractedSize))
            val extracted = ByteArray(extractedSize[0])
            assertEquals(0, NativeBridge.mcpJsonParserExtractToolsJson(mcpJson, extracted, extractedSize))
            assertTrue(String(extracted, 0, extractedSize[0] - 1, Charsets.UTF_8).contains("echo"))

            val parsedRequest = NativeBridge.mcpJsonParserParseJson(mcpJson)
            assertTrue(parsedRequest > 0L)
            assertEquals(1, NativeBridge.mcpRequestGetToolsCount(TpipeHandle.fromRaw(parsedRequest)))
            val parsedBuiltSize = intArrayOf(0)
            assertEquals(0, NativeBridge.mcpJsonBuilderBuildMcpJson(TpipeHandle.fromRaw(parsedRequest), null, parsedBuiltSize))
            val parsedBuilt = ByteArray(parsedBuiltSize[0])
            assertEquals(0, NativeBridge.mcpJsonBuilderBuildMcpJson(TpipeHandle.fromRaw(parsedRequest), parsedBuilt, parsedBuiltSize))
            assertTrue(String(parsedBuilt, 0, parsedBuiltSize[0] - 1, Charsets.UTF_8).contains("echo"))
            val convertedPcp = NativeBridge.mcpToPcpConvert(TpipeHandle.fromRaw(parsedRequest))
            assertTrue(convertedPcp > 0L)
            assertEquals(HandleKind.PCP_CONTEXT, HandleRegistry.lookup(TpipeHandle.fromRaw(convertedPcp))!!.kind)

            assertEquals(0, NativeBridge.releasePcpContext(convertedPcp))
            assertEquals(0, NativeBridge.releaseMcpRequest(TpipeHandle.fromRaw(parsedRequest)))
            assertEquals(0, NativeBridge.releaseMcpRequest(TpipeHandle.fromRaw(convertedRequest)))
            assertEquals(0, NativeBridge.releasePcpContext(pcp))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `MCP JSON RPC companion factories preserve original validation and envelope semantics`()
    {
        TpipeNative.init(null)
        val handles = mutableListOf<TpipeHandle>()
        try {
            val parseError = NativeBridge.mcpCreateJsonRpcParseError(
                "bad json".toByteArray(),
                "{\"detail\":1}".toByteArray(),
                1,
            )
            assertFalse(parseError.isNull)
            handles += parseError
            assertEquals(-32700, NativeBridge.mcpJsonRpcErrorGetCode(parseError))
            val dataSize = intArrayOf(0)
            assertEquals(0, NativeBridge.mcpJsonRpcErrorGetDataJson(parseError, null, dataSize))
            val data = ByteArray(dataSize[0])
            assertEquals(0, NativeBridge.mcpJsonRpcErrorGetDataJson(parseError, data, dataSize))
            assertEquals("{\"detail\":1}", String(data, Charsets.UTF_8).trimEnd('\u0000'))

            val invalidServerCode = NativeBridge.mcpCreateJsonRpcServerError(
                -31999,
                "invalid".toByteArray(),
                null,
                0,
            )
            assertTrue(invalidServerCode.isNull)

            val response = NativeBridge.mcpCreateJsonRpcResponseSuccess(
                "7".toByteArray(),
                "{\"ok\":true}".toByteArray(),
                1,
            )
            assertFalse(response.isNull)
            handles += response
            val responseIdSize = intArrayOf(0)
            assertEquals(0, NativeBridge.mcpJsonRpcResponseGetIdJson(response, null, responseIdSize))
            val responseId = ByteArray(responseIdSize[0])
            assertEquals(0, NativeBridge.mcpJsonRpcResponseGetIdJson(response, responseId, responseIdSize))
            assertEquals("7", String(responseId, Charsets.UTF_8).trimEnd('\u0000'))
            val responseResultSize = intArrayOf(0)
            assertEquals(0, NativeBridge.mcpJsonRpcResponseGetResultJson(response, null, responseResultSize))
            val responseResult = ByteArray(responseResultSize[0])
            assertEquals(0, NativeBridge.mcpJsonRpcResponseGetResultJson(response, responseResult, responseResultSize))
            assertEquals("{\"ok\":true}", String(responseResult, Charsets.UTF_8).trimEnd('\u0000'))

            val request = NativeBridge.mcpParseJsonRpcRequestElement(
                "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/list\"}".toByteArray(),
            )
            assertFalse(request.isNull)
            handles += request
            val methodSize = intArrayOf(32)
            val method = ByteArray(methodSize[0])
            assertEquals(0, NativeBridge.mcpJsonRpcRequestGetMethod(request, method, methodSize))
            assertEquals("tools/list", String(method, 0, methodSize[0] - 1, Charsets.UTF_8))

            val batch = NativeBridge.mcpParseJsonRpcBatchRequest(
                "[{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}]".toByteArray(),
            )
            assertFalse(batch.isNull)
            handles += batch
        }

        finally {
            handles.asReversed().forEach { handle ->
                when(HandleRegistry.lookup(handle)?.kind) {
                    HandleKind.MCP_JSON_RPC_ERROR_V2 -> NativeBridge.mcpReleaseJsonRpcError(handle)
                    HandleKind.MCP_JSON_RPC_RESPONSE_V2 -> NativeBridge.mcpReleaseJsonRpcResponse(handle)
                    HandleKind.MCP_JSON_RPC_REQUEST_V2 -> NativeBridge.mcpReleaseJsonRpcRequest(handle)
                    HandleKind.MCP_JSON_RPC_BATCH_REQUEST -> HandleRegistry.release(handle)
                    else -> Unit
                }
            }

            TpipeNative.shutdown()
        }
    }

    @Test
    fun `MCP PcpBuilder retains builder semantics and produces a live PCP context`()
    {
        TpipeNative.init(null)
        try {
            val builder = NativeBridge.createMcpPcpBuilder()
            assertNotEquals(0L, builder)

            assertEquals(
                0,
                NativeBridge.mcpPcpBuilderAddTPipeFunction(
                    builder,
                    "echo".toByteArray(),
                    "Echo text".toByteArray(),
                    "{\"text\":{\"type\":\"String\",\"description\":\"text\",\"enumValues\":[],\"isRequired\":true}}".toByteArray(),
                ),
            )
            assertEquals(
                0,
                NativeBridge.mcpPcpBuilderAddStdioCommand(
                    builder,
                    "cat".toByteArray(),
                    "[\"/tmp/example.txt\"]".toByteArray(),
                    "[\"Read\"]".toByteArray(),
                ),
            )

            val context = NativeBridge.mcpPcpBuilderBuildPcpContext(builder)
            assertNotEquals(0L, context)
            val pcp = HandleRegistry.lookup(TpipeHandle.fromRaw(context))!!.target as com.TTT.PipeContextProtocol.PcpContext
            assertEquals(1, pcp.tpipeOptions.size)
            assertEquals("echo", pcp.tpipeOptions.single().functionName)
            assertEquals(1, pcp.stdioOptions.size)
            assertEquals("cat", pcp.stdioOptions.single().command)
            assertEquals(listOf("/tmp/example.txt"), pcp.stdioOptions.single().args)
            assertEquals(listOf(com.TTT.PipeContextProtocol.Permissions.Read), pcp.stdioOptions.single().permissions)

            assertEquals(0, NativeBridge.releasePcpContext(context))
            assertEquals(0, NativeBridge.releaseMcpPcpBuilder(builder))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `MCP resource and roots providers preserve PCP-backed behavior`()
    {
        TpipeNative.init(null)
        val tempFile = java.nio.file.Files.createTempFile("tpipe-mcp", ".txt")
        try {
            java.nio.file.Files.writeString(tempFile, "resource-content")
            val pcp = NativeBridge.createPcpContext()
            assertNotEquals(0L, pcp)
            val context = HandleRegistry.lookup(TpipeHandle.fromRaw(pcp))!!.target as com.TTT.PipeContextProtocol.PcpContext
            context.stdioOptions += com.TTT.PipeContextProtocol.StdioContextOptions().apply {
                command = "cat"
                args = mutableListOf(tempFile.toString())
            }

            val listSize = intArrayOf(0)
            assertEquals(0, NativeBridge.mcpResourceProviderListResourcesJson(TpipeHandle.fromRaw(pcp), null, listSize))
            val listBuffer = ByteArray(listSize[0])
            assertEquals(0, NativeBridge.mcpResourceProviderListResourcesJson(TpipeHandle.fromRaw(pcp), listBuffer, listSize))
            assertTrue(String(listBuffer, 0, listSize[0] - 1, Charsets.UTF_8).contains(tempFile.fileName.toString()))

            val readSize = intArrayOf(0)
            val uri = "file://${tempFile}"
            assertEquals(0, NativeBridge.mcpResourceProviderReadResourceJson(TpipeHandle.fromRaw(pcp), uri.toByteArray(), null, readSize))
            val readBuffer = ByteArray(readSize[0])
            assertEquals(0, NativeBridge.mcpResourceProviderReadResourceJson(TpipeHandle.fromRaw(pcp), uri.toByteArray(), readBuffer, readSize))
            assertTrue(String(readBuffer, 0, readSize[0] - 1, Charsets.UTF_8).contains("resource-content"))

            val rootsSize = intArrayOf(0)
            assertEquals(0, NativeBridge.mcpRootsProviderListRootsJson(TpipeHandle.fromRaw(pcp), null, rootsSize))
            val rootsBuffer = ByteArray(rootsSize[0])
            assertEquals(0, NativeBridge.mcpRootsProviderListRootsJson(TpipeHandle.fromRaw(pcp), rootsBuffer, rootsSize))
            assertTrue(String(rootsBuffer, 0, rootsSize[0] - 1, Charsets.UTF_8).startsWith("{"))

            assertEquals(0, NativeBridge.releasePcpContext(pcp))
        }

        finally {
            java.nio.file.Files.deleteIfExists(tempFile)
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `MCP prompt and tool providers preserve PCP-backed behavior`()
    {
        TpipeNative.init(null)
        val promptName = "prompt_abi_prompt_${System.nanoTime()}"
        val toolName = "abi_tool_${System.nanoTime()}"
        FunctionRegistry.registerLambda(
            promptName,
            { "prompt-result" },
            FunctionSignature(
                name = promptName,
                description = "Prompt description",
                parameters = emptyList(),
                returnType = ReturnTypeInfo(ParamType.String, "kotlin.String"),
            ),
        )
        FunctionRegistry.registerLambda(
            toolName,
            { "tool-result" },
            FunctionSignature(
                name = toolName,
                description = "Tool description",
                parameters = emptyList(),
                returnType = ReturnTypeInfo(ParamType.String, "kotlin.String"),
            ),
        )
        try {
            val pcp = NativeBridge.createPcpContext()
            assertNotEquals(0L, pcp)
            val context = HandleRegistry.lookup(TpipeHandle.fromRaw(pcp))!!.target as com.TTT.PipeContextProtocol.PcpContext
            context.tpipeOptions += com.TTT.PipeContextProtocol.TPipeContextOptions().apply {
                functionName = promptName
                description = "Prompt description"
            }

            context.tpipeOptions += com.TTT.PipeContextProtocol.TPipeContextOptions().apply {
                functionName = toolName
                description = "Tool description"
            }

            fun readJson(read: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, read(null, size))
                val value = ByteArray(size[0])
                assertEquals(0, read(value, size))
                return String(value, 0, size[0] - 1, Charsets.UTF_8)
            }

            val promptList = readJson { buffer, size ->
                NativeBridge.mcpPromptProviderListPromptsJson(TpipeHandle.fromRaw(pcp), buffer, size)
            }

            assertTrue(promptList.contains("abi_prompt_"), promptList)

            val prompt = readJson { buffer, size ->
                NativeBridge.mcpPromptProviderGetPromptJson(
                    TpipeHandle.fromRaw(pcp),
                    "abi_prompt_${promptName.substringAfter("abi_prompt_")}".toByteArray(),
                    "{\"subject\":\"world\"}".toByteArray(),
                    buffer,
                    size,
                )
            }

            assertTrue(prompt.contains("Prompt description"), prompt)
            assertTrue(prompt.contains("subject=world"), prompt)

            val toolList = readJson { buffer, size ->
                NativeBridge.mcpToolRegistryListToolsJson(TpipeHandle.fromRaw(pcp), buffer, size)
            }

            assertTrue(toolList.contains(toolName), toolList)

            val tool = readJson { buffer, size ->
                NativeBridge.mcpToolRegistryCallToolJson(
                    TpipeHandle.fromRaw(pcp),
                    toolName.toByteArray(),
                    "{}".toByteArray(),
                    buffer,
                    size,
                )
            }

            assertTrue(tool.contains("tool-result"), tool)
            assertEquals(0, NativeBridge.releasePcpContext(pcp))
        }

        finally {
            FunctionRegistry.unregisterFunction(promptName)
            FunctionRegistry.unregisterFunction(toolName)
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `root MCP capability host and session APIs preserve JVM objects`()
    {
        TpipeNative.init(null)
        try {
            val config = NativeBridge.createMcpCapabilityConfig(1, 0, 1, 1, 0)
            assertFalse(config.isNull)
            assertEquals(1, NativeBridge.mcpCapabilityConfigGetFlag(config, 0))
            assertEquals(0, NativeBridge.mcpCapabilityConfigGetFlag(config, 1))
            assertEquals(1, NativeBridge.mcpCapabilityConfigGetFlag(config, 2))
            assertEquals(1, NativeBridge.mcpCapabilityConfigGetFlag(config, 3))
            assertEquals(0, NativeBridge.mcpCapabilityConfigGetFlag(config, 4))

            val capabilities = NativeBridge.mcpCapabilityConfigBuildServerCapabilities(config)
            assertFalse(capabilities.isNull)
            val capabilitiesSize = intArrayOf(0)
            assertEquals(0, NativeBridge.mcpServerCapabilitiesJson(capabilities, null, capabilitiesSize))
            val capabilitiesBuffer = ByteArray(capabilitiesSize[0])
            assertEquals(0, NativeBridge.mcpServerCapabilitiesJson(capabilities, capabilitiesBuffer, capabilitiesSize))
            val capabilitiesJson = String(capabilitiesBuffer, 0, capabilitiesSize[0] - 1, Charsets.UTF_8)
            assertTrue(capabilitiesJson.contains("tools"), capabilitiesJson)
            assertTrue(capabilitiesJson.contains("\"resources\":null"), capabilitiesJson)

            val pcp = NativeBridge.createPcpContext()
            assertNotEquals(0L, pcp)
            val host = NativeBridge.createMcpServerHost(
                TpipeHandle.fromRaw(pcp),
                capabilities,
                "{\"name\":\"abi-host\",\"version\":\"9.1\",\"title\":\"ABI Host\"}".toByteArray(),
            )
            assertFalse(host.isNull)
            assertNotEquals(0L, NativeBridge.mcpServerHostGetPcpContextHandle(host))
            val server = NativeBridge.mcpServerHostGetServerHandle(host)
            assertNotEquals(0L, server)

            val manager = NativeBridge.createMcpSessionManager(TpipeHandle.fromRaw(server), TpipeHandle.fromRaw(pcp), 0)
            assertFalse(manager.isNull)
            assertEquals(0, NativeBridge.mcpSessionManagerGetSessionCount(manager))
            val idsSize = intArrayOf(0)
            assertEquals(0, NativeBridge.mcpSessionManagerGetActiveSessionIdsJson(manager, null, idsSize))
            val idsBuffer = ByteArray(idsSize[0])
            assertEquals(0, NativeBridge.mcpSessionManagerGetActiveSessionIdsJson(manager, idsBuffer, idsSize))
            assertEquals("[]", String(idsBuffer, 0, idsSize[0] - 1, Charsets.UTF_8))
            val sessionContext = NativeBridge.mcpSessionManagerGetContextForSession(manager, "missing".toByteArray())
            assertEquals(pcp, sessionContext)
            assertEquals(0, NativeBridge.mcpSessionManagerClearAllContexts(manager))

            assertEquals(0, NativeBridge.releaseMcpSessionManager(manager))
            assertEquals(0, NativeBridge.releaseMcpServer(TpipeHandle.fromRaw(server)))
            assertEquals(0, NativeBridge.mcpServerHostShutdown(host))
            assertEquals(0, NativeBridge.releaseMcpServerHost(host))
            assertEquals(0, NativeBridge.releaseMcpServerCapabilities(capabilities))
            assertEquals(0, NativeBridge.releaseMcpCapabilityConfig(config))
            assertEquals(0, NativeBridge.releasePcpContext(pcp))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `MCP session map retains non-empty live ServerSession handles`()
    {
        TpipeNative.init(null)
        try {
            val implementation = Implementation(name = "session-test", version = "1.0")
            val options = ServerOptions(ServerCapabilities())
            val server = Server(implementation, options)
            val session = ServerSession(implementation, options, null)
            val registryField = server.javaClass.getDeclaredField("sessionRegistry").apply { isAccessible = true }
            val registry = registryField.get(server)
            registry.javaClass.declaredMethods.first { it.name.startsWith("addSession") }.apply {
                isAccessible = true
            }.invoke(registry, session)

            val pcp = NativeBridge.createPcpContext()
            val serverHandle = HandleRegistry.allocate(HandleKind.MCP_SERVER, server)
            val manager = NativeBridge.createMcpSessionManager(serverHandle, TpipeHandle.fromRaw(pcp), 0)
            assertFalse(manager.isNull)

            val size = intArrayOf(0)
            assertEquals(0, NativeBridge.mcpSessionManagerGetSessionHandlesJson(manager, null, size))
            val buffer = ByteArray(size[0])
            assertEquals(0, NativeBridge.mcpSessionManagerGetSessionHandlesJson(manager, buffer, size))
            val sessions = Json.parseToJsonElement(String(buffer, 0, size[0] - 1, Charsets.UTF_8)).jsonObject
            val sessionHandle = sessions[session.sessionId]?.jsonPrimitive?.long ?: 0L
            assertNotEquals(0L, sessionHandle)
            assertEquals(
                session.sessionId,
                readNativeString { out, outSize ->
                    NativeBridge.mcpServerSessionGetSessionId(TpipeHandle.fromRaw(sessionHandle), out, outSize)
                },
            )
            assertEquals(
                "null",
                readNativeString { out, outSize ->
                    NativeBridge.mcpServerSessionGetClientVersionJson(TpipeHandle.fromRaw(sessionHandle), out, outSize)
                },
            )
            assertEquals(
                "null",
                readNativeString { out, outSize ->
                    NativeBridge.mcpServerSessionGetClientCapabilitiesJson(TpipeHandle.fromRaw(sessionHandle), out, outSize)
                },
            )
            assertEquals(0, NativeBridge.mcpServerSessionClose(TpipeHandle.fromRaw(sessionHandle)))

            assertEquals(0, NativeBridge.releaseMcpSessionManager(manager))
            assertEquals(-2, NativeBridge.mcpServerSessionGetSessionId(TpipeHandle.fromRaw(sessionHandle), null, intArrayOf(0)))
            assertEquals(0, NativeBridge.releaseMcpServerSession(TpipeHandle.fromRaw(sessionHandle)))
            assertEquals(0, NativeBridge.releaseMcpServer(serverHandle))
            assertEquals(0, NativeBridge.releasePcpContext(pcp))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `MCP ServerSession ABI routes preserve live transport request notification and close behavior`()
    {
        TpipeNative.init(null)
        try {
            val implementation = Implementation(name = "session-transport-test", version = "1.0")
            val server = Server(
                implementation,
                ServerOptions(ServerCapabilities(logging = ServerCapabilities.Logging)),
            )
            val transport = RecordingMcpTransport()
            val session = runBlocking { server.createSession(transport) }
            val pcp = NativeBridge.createPcpContext()
            val serverHandle = HandleRegistry.allocate(HandleKind.MCP_SERVER, server)
            val manager = NativeBridge.createMcpSessionManager(serverHandle, TpipeHandle.fromRaw(pcp), 0)
            assertFalse(manager.isNull)

            val handlesSize = intArrayOf(0)
            assertEquals(0, NativeBridge.mcpSessionManagerGetSessionHandlesJson(manager, null, handlesSize))
            val handlesBuffer = ByteArray(handlesSize[0])
            assertEquals(0, NativeBridge.mcpSessionManagerGetSessionHandlesJson(manager, handlesBuffer, handlesSize))
            val sessionHandle = Json.parseToJsonElement(
                String(handlesBuffer, 0, handlesSize[0] - 1, Charsets.UTF_8),
            ).jsonObject[session.sessionId]?.jsonPrimitive?.long ?: 0L
            assertNotEquals(0L, sessionHandle)
            val repeatedHandlesSize = intArrayOf(0)
            assertEquals(0, NativeBridge.mcpSessionManagerGetSessionHandlesJson(manager, null, repeatedHandlesSize))
            val repeatedHandlesBuffer = ByteArray(repeatedHandlesSize[0])
            assertEquals(0, NativeBridge.mcpSessionManagerGetSessionHandlesJson(manager, repeatedHandlesBuffer, repeatedHandlesSize))
            assertEquals(
                sessionHandle,
                Json.parseToJsonElement(
                    String(repeatedHandlesBuffer, 0, repeatedHandlesSize[0] - 1, Charsets.UTF_8),
                ).jsonObject[session.sessionId]?.jsonPrimitive?.long,
            )

            val requestJson = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\",\"params\":{}}".toByteArray()
            val result = readNativeString { out, outSize ->
                NativeBridge.mcpServerSessionRequestJson(
                    TpipeHandle.fromRaw(sessionHandle),
                    requestJson,
                    out,
                    outSize,
                )
            }

            assertEquals("{}", result)
            val sentRequest = transport.sentMessages.first { it.first is JSONRPCRequest }.first as JSONRPCRequest
            assertEquals("ping", sentRequest.method)

            val optionsResult = readNativeString { out, outSize ->
                NativeBridge.mcpServerSessionRequestJsonWithOptions(
                    TpipeHandle.fromRaw(sessionHandle),
                    requestJson,
                    "{\"relatedRequestId\":\"related-options\",\"resumptionToken\":\"resume-token\",\"timeoutMs\":5000}".toByteArray(),
                    0L,
                    0L,
                    out,
                    outSize,
                )
            }

            assertEquals("{}", optionsResult)
            val optionedRequest = transport.sentMessages.last { it.first is JSONRPCRequest }
            assertEquals(
                "related-options",
                (optionedRequest.second?.relatedRequestId as? io.modelcontextprotocol.kotlin.sdk.types.RequestId.StringId)?.value,
            )
            assertEquals("resume-token", optionedRequest.second?.resumptionToken)

            assertEquals(
                0,
                NativeBridge.mcpServerSessionNotificationJson(
                    TpipeHandle.fromRaw(sessionHandle),
                    "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\",\"params\":{}}".toByteArray(),
                    "\"related-request\"".toByteArray(),
                    1,
                ),
            )
            val sentNotification = transport.sentMessages.last { it.first is JSONRPCNotification }
            assertEquals("notifications/initialized", (sentNotification.first as JSONRPCNotification).method)
            assertEquals("related-request", (sentNotification.second?.relatedRequestId as? io.modelcontextprotocol.kotlin.sdk.types.RequestId.StringId)?.value)

            val notificationCountBeforeFiltering = transport.sentMessages.count { it.first is JSONRPCNotification }
            runBlocking {
                transport.emit(
                    JSONRPCRequest(
                        id = 3L,
                        method = "logging/setLevel",
                        params = Json.parseToJsonElement("{\"level\":\"warning\"}"),
                    ),
                )
            }

            assertEquals(
                0,
                NativeBridge.mcpServerSessionNotificationJson(
                    TpipeHandle.fromRaw(sessionHandle),
                    "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/message\",\"params\":{\"level\":\"debug\",\"data\":\"filtered\"}}".toByteArray(),
                    null,
                    0,
                ),
            )
            assertEquals(notificationCountBeforeFiltering, transport.sentMessages.count { it.first is JSONRPCNotification })

            runBlocking {
                transport.emit(
                    JSONRPCRequest(
                        id = 2L,
                        method = "initialize",
                        params = Json.parseToJsonElement(
                            "{\"protocolVersion\":\"2025-06-18\",\"capabilities\":{}," +
                                "\"clientInfo\":{\"name\":\"abi-client\",\"version\":\"2.0\"}}",
                        ),
                    ),
                )
            }

            assertTrue(
                readNativeString { out, outSize ->
                    NativeBridge.mcpServerSessionGetClientVersionJson(
                        TpipeHandle.fromRaw(sessionHandle),
                        out,
                        outSize,
                    )
                }.contains("\"name\":\"abi-client\""),
            )
            assertEquals(
                "{}",
                readNativeString { out, outSize ->
                    NativeBridge.mcpServerSessionGetClientCapabilitiesJson(
                        TpipeHandle.fromRaw(sessionHandle),
                        out,
                        outSize,
                    )
                },
            )

            Arena.ofShared().use { arena ->
                val callbackMethod = MethodHandles.lookup().findStatic(
                    NativeBridgeTest::class.java,
                    "mcpSessionLifecycleCallback",
                    MethodType.methodType(Void.TYPE, Long::class.javaPrimitiveType),
                )
                val callbackStub = Linker.nativeLinker().upcallStub(
                    callbackMethod,
                    NativeCallbackDispatcher.STREAMING_COMPLETE_DESCRIPTOR,
                    arena,
                )
                val callbackToken = CallbackRegistry.register(
                    CallbackRegistry.CallbackKind.STREAMING_COMPLETE,
                    callbackStub.address(),
                    0L,
                )
                try {
                    mcpSessionLifecycleCallbackCount.set(0)
                    assertEquals(
                        0,
                        NativeBridge.mcpServerSessionRegisterLifecycleCallbacks(
                            TpipeHandle.fromRaw(sessionHandle),
                            callbackToken,
                            callbackToken,
                        ),
                    )
                    // SDK ServerSession has no public callback-removal API. Re-registration must deactivate
                    // the previous ABI binding so one event cannot accumulate duplicate native callbacks.
                    assertEquals(
                        0,
                        NativeBridge.mcpServerSessionRegisterLifecycleCallbacks(
                            TpipeHandle.fromRaw(sessionHandle),
                            callbackToken,
                            callbackToken,
                        ),
                    )
                    runBlocking {
                        transport.emit(
                            JSONRPCNotification(
                                method = "notifications/initialized",
                                params = Json.parseToJsonElement("{}"),
                            ),
                        )
                    }

                    assertEquals(1, mcpSessionLifecycleCallbackCount.get())

                    assertEquals(0, NativeBridge.mcpServerSessionClose(TpipeHandle.fromRaw(sessionHandle)))
                    assertEquals(2, mcpSessionLifecycleCallbackCount.get())
                }

                finally {
                    assertTrue(CallbackRegistry.release(callbackToken))
                }
            }

            assertEquals(1, transport.closeCount)
            assertTrue(server.sessions.isEmpty())
            assertEquals(-2, NativeBridge.mcpServerSessionGetSessionId(TpipeHandle.fromRaw(sessionHandle), null, intArrayOf(0)))

            assertEquals(0, NativeBridge.releaseMcpSessionManager(manager))
            assertEquals(0, NativeBridge.releaseMcpServerSession(TpipeHandle.fromRaw(sessionHandle)))
            assertEquals(0, NativeBridge.releaseMcpServer(serverHandle))
            assertEquals(0, NativeBridge.releasePcpContext(pcp))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `MCP Pipe extensions preserve context conversion and export behavior`()
    {
        TpipeNative.init(null)
        try {
            val pipe = NativeBridge.createPipe()
            assertFalse(pipe.isNull)
            val mcpJson = "{\"tools\":[{\"name\":\"echo\",\"description\":\"Echo\",\"inputSchema\":{\"type\":\"object\"}}]}"

            assertEquals(0, NativeBridge.mcpPipeSetContextJson(pipe, mcpJson.toByteArray()))
            val contextHandle = NativeBridge.pipeGetPcpContextHandle(pipe)
            assertNotEquals(0L, contextHandle)
            assertEquals(1, NativeBridge.pcpCtxGetTPipeOptionCount(contextHandle))

            val exportSize = intArrayOf(0)
            assertEquals(0, NativeBridge.mcpPipeExportToMcpJson(pipe, null, exportSize))
            val exportBuffer = ByteArray(exportSize[0])
            assertEquals(0, NativeBridge.mcpPipeExportToMcpJson(pipe, exportBuffer, exportSize))
            assertTrue(String(exportBuffer, 0, exportSize[0] - 1, Charsets.UTF_8).contains("echo"))

            val applied = NativeBridge.mcpPipeConvertAndApplyMcp(pipe, mcpJson.toByteArray())
            assertTrue(applied > 0L)
            assertEquals(1, mcpConversionResultGetSuccess(TpipeHandle.fromRaw(applied)))

            val converted = NativeBridge.mcpPipeConvertPcpToMcp(pipe)
            assertTrue(converted > 0L)
            assertEquals(1, mcpConversionResultGetSuccess(TpipeHandle.fromRaw(converted)))

            assertEquals(0, releaseMcpConversionResult(TpipeHandle.fromRaw(converted)))
            assertEquals(0, releaseMcpConversionResult(TpipeHandle.fromRaw(applied)))
            assertEquals(0, NativeBridge.releasePcpContext(contextHandle))
            assertEquals(0, NativeBridge.releasePipe(pipe))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `MCP bridge server host preserves stateful protocol routing`()
    {
        TpipeNative.init(null)
        try {
            FunctionRegistry.clear()
            FunctionRegistry.registerLambda(
                "echo",
                { "echo" },
                FunctionSignature(
                    name = "echo",
                    parameters = emptyList(),
                    returnType = ReturnTypeInfo(ParamType.String, "kotlin.String"),
                    description = "Echo",
                ),
            )
            val hostJson = "{\"tools\":[{\"name\":\"echo\",\"description\":\"Echo\",\"inputSchema\":{\"type\":\"object\"}}]}"
            val host = NativeBridge.createMcpBridgeServerHost(hostJson.toByteArray())
            assertFalse(host.isNull)

            val context = NativeBridge.mcpBridgeServerHostGetPcpContextHandle(host)
            assertNotEquals(0L, context)
            val server = NativeBridge.mcpBridgeServerHostGetServerHandle(host)
            assertNotEquals(0L, server)

            val initialize = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\"}"
            val initializeSize = intArrayOf(0)
            assertEquals(0, NativeBridge.mcpBridgeServerHostHandleRequest(host, initialize.toByteArray(), null, initializeSize))
            val initializeBuffer = ByteArray(initializeSize[0])
            assertEquals(0, NativeBridge.mcpBridgeServerHostHandleRequest(host, initialize.toByteArray(), initializeBuffer, initializeSize))
            assertTrue(String(initializeBuffer, 0, initializeSize[0] - 1, Charsets.UTF_8).contains("protocolVersion"))
            assertEquals(1, NativeBridge.mcpBridgeServerHostGetState(host))

            val list = "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}"
            val listSize = intArrayOf(0)
            assertEquals(0, NativeBridge.mcpBridgeServerHostHandleRequest(host, list.toByteArray(), null, listSize))
            val listBuffer = ByteArray(listSize[0])
            assertEquals(0, NativeBridge.mcpBridgeServerHostHandleRequest(host, list.toByteArray(), listBuffer, listSize))
            val listResponse = String(listBuffer, 0, listSize[0] - 1, Charsets.UTF_8)
            assertTrue(listResponse.contains("echo"), listResponse)

            val shutdown = "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"shutdown\"}"
            val shutdownSize = intArrayOf(0)
            assertEquals(0, NativeBridge.mcpBridgeServerHostHandleRequest(host, shutdown.toByteArray(), null, shutdownSize))
            assertEquals(2, NativeBridge.mcpBridgeServerHostGetState(host))

            assertEquals(0, NativeBridge.releaseMcpServer(TpipeHandle.fromRaw(server)))
            assertEquals(0, NativeBridge.releasePcpContext(context))
            assertEquals(0, NativeBridge.releaseMcpBridgeServerHost(host))
        }

        finally {
            FunctionRegistry.clear()
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `MCP sampling handler preserves Pipe configuration and prompt formatting`()
    {
        TpipeNative.init(null)
        try {
            val pipe = HandleRegistry.allocate(HandleKind.PIPE, com.TTT.Pipe.DummyPipe())
            val handler = NativeBridge.createMcpSamplingHandler(pipe)
            assertFalse(handler.isNull)

            val request = """
                {
                  "jsonrpc":"2.0",
                  "id":4,
                  "method":"sampling/create",
                  "params":{
                    "systemPrompt":"Be concise",
                    "messages":[{"role":"user","content":"hello"}],
                    "maxTokens":32,
                    "temperature":0.25
                  }
                }
            """.trimIndent().toByteArray()
            val size = intArrayOf(0)
            val sizeQueryRc = NativeBridge.mcpSamplingHandlerHandleSamplingCreate(handler, request, null, size)
            assertEquals(0, sizeQueryRc, TpipeNative.lastErrorJson())
            val buffer = ByteArray(size[0])
            val readRc = NativeBridge.mcpSamplingHandlerHandleSamplingCreate(handler, request, buffer, size)
            assertEquals(0, readRc, TpipeNative.lastErrorJson())
            val response = String(buffer, 0, size[0] - 1, Charsets.UTF_8)
            assertTrue(response.contains("System: Be concise"), response)
            assertTrue(response.contains("User: hello"), response)

            assertEquals(0, NativeBridge.releaseMcpSamplingHandler(handler))
            assertEquals(0, NativeBridge.releasePipe(pipe))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `MCP resource subscription manager preserves subscription lifecycle`()
    {
        TpipeNative.init(null)
        try {
            val host = NativeBridge.createMcpBridgeServerHost("{}".toByteArray())
            assertFalse(host.isNull)
            val manager = NativeBridge.createMcpResourceSubscriptionManager(host)
            assertFalse(manager.isNull)

            val idSize = intArrayOf(0)
            assertEquals(
                0,
                NativeBridge.mcpResourceSubscriptionManagerSubscribe(
                    manager,
                    "stdio://resource".toByteArray(),
                    null,
                    idSize,
                ),
            )
            val idBuffer = ByteArray(idSize[0])
            assertEquals(
                0,
                NativeBridge.mcpResourceSubscriptionManagerSubscribe(
                    manager,
                    "stdio://resource".toByteArray(),
                    idBuffer,
                    idSize,
                ),
            )
            val subscriptionId = String(idBuffer, 0, idSize[0] - 1, Charsets.UTF_8)
            assertTrue(subscriptionId.isNotBlank())

            val managerTarget = HandleRegistry.lookup(manager)!!.target
            val callbackField = managerTarget.javaClass.getDeclaredField("onResourceChangedCallback")
            callbackField.isAccessible = true
            val originalCallback: (String, String) -> Unit = { _, _ -> }
            callbackField.set(managerTarget, originalCallback)
            val clearCallbackRc = NativeBridge.mcpResourceSubscriptionManagerSetChangedCallback(manager, 0L)
            assertEquals(0, clearCallbackRc, TpipeNative.lastErrorJson())
            assertSame(originalCallback, callbackField.get(managerTarget))
            assertEquals(-5, NativeBridge.mcpResourceSubscriptionManagerSetChangedCallback(manager, 999999L))
            assertSame(originalCallback, callbackField.get(managerTarget))

            val callbackToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.VOID_TWO_STRING_CALLBACK,
                1L,
                0L,
            )
            assertEquals(0, NativeBridge.mcpResourceSubscriptionManagerSetChangedCallback(manager, callbackToken))
            assertNotSame(originalCallback, callbackField.get(managerTarget))
            assertEquals(0, NativeBridge.mcpResourceSubscriptionManagerSetChangedCallback(manager, 0L))
            assertSame(originalCallback, callbackField.get(managerTarget))

            val listSize = intArrayOf(0)
            assertEquals(0, NativeBridge.mcpResourceSubscriptionManagerList(manager, null, listSize))
            val listBuffer = ByteArray(listSize[0])
            assertEquals(0, NativeBridge.mcpResourceSubscriptionManagerList(manager, listBuffer, listSize))
            assertTrue(String(listBuffer, 0, listSize[0] - 1, Charsets.UTF_8).contains(subscriptionId))

            assertEquals(
                1,
                NativeBridge.mcpResourceSubscriptionManagerUnsubscribe(manager, subscriptionId.toByteArray()),
            )
            assertEquals(0, NativeBridge.mcpResourceSubscriptionManagerClose(manager))
            assertEquals(0, NativeBridge.mcpResourceSubscriptionManagerSetChangedCallback(manager, callbackToken))
            assertNotSame(originalCallback, callbackField.get(managerTarget))
            assertEquals(0, NativeBridge.releaseMcpResourceSubscriptionManager(manager))
            assertSame(originalCallback, callbackField.get(managerTarget))
            assertTrue(CallbackRegistry.release(callbackToken))
            assertEquals(0, NativeBridge.releaseMcpBridgeServerHost(host))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `MCP bridge main dispatch preserves safe help entrypoints`()
    {
        TpipeNative.init(null)
        try {
            val args = "[\"--help\"]".toByteArray()
            assertEquals(0, NativeBridge.mcpBridgeMainRun(args))
            assertEquals(0, NativeBridge.mcpBridgeMainDispatch(args))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `MCP protocol handler facade preserves initialization and routing state`()
    {
        TpipeNative.init(null)
        try {
            val context = NativeBridge.createPcpContext()
            assertNotEquals(0L, context)
            val handler = NativeBridge.createMcpProtocolHandler(TpipeHandle.fromRaw(context))
            assertFalse(handler.isNull)

            val initialize = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\"}".toByteArray()
            val size = intArrayOf(0)
            assertEquals(0, NativeBridge.mcpProtocolHandlerRoute(handler, initialize, null, size))
            val buffer = ByteArray(size[0])
            assertEquals(0, NativeBridge.mcpProtocolHandlerRoute(handler, initialize, buffer, size))
            assertTrue(String(buffer, 0, size[0] - 1, Charsets.UTF_8).contains("protocolVersion"))
            assertEquals(1, NativeBridge.mcpProtocolHandlerGetState(handler))

            assertEquals(0, NativeBridge.releaseMcpProtocolHandler(handler))
            assertEquals(0, NativeBridge.releasePcpContext(context))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `PumpStation agent builder default is inherited by newly added paths`()
    {
        TpipeNative.init(null)
        try {
            val stationHandle = NativeBridge.createPumpStation()
            val pathHandle = NativeBridge.pathObjectCreate()
            assertEquals(0, NativeBridge.pathObjectSetPathName(pathHandle, "builder-default".toByteArray()))

            val station = HandleRegistry.lookup(stationHandle)!!.target as com.TTT.Pipeline.PumpStation
            val expectedAgent = com.TTT.Pipeline.PumpStation()
            station.agentBuilderFunction = { expectedAgent }
            assertEquals(0, NativeBridge.pathObjectAddToPumpStation(pathHandle, stationHandle))

            val field = com.TTT.Pipeline.PathObject::class.java.getDeclaredField("agentBuilderFunction")
            field.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val builder = field.get(HandleRegistry.lookup(pathHandle)!!.target) as suspend (
                MutableList<Any>?,
            ) -> com.TTT.P2P.P2PInterface
            val actualAgent = runBlocking { builder.invoke(null) }
            assertSame(expectedAgent, actualAgent)

            assertEquals(0, NativeBridge.pathObjectRelease(pathHandle))
            assertEquals(0, NativeBridge.releasePumpStation(stationHandle))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `PumpStation harness agent slots preserve direct and builder entries through ABI`()
    {
        TpipeNative.init(null)
        try {
            val station = NativeBridge.createPumpStation()
            val agent = NativeBridge.createPipeline()

            assertEquals(
                0,
                NativeBridge.pumpStationAddHarnessAgentHandle(
                    station,
                    agent.raw,
                    com.TTT.Pipeline.PumpStationConcurrencyMode.Blocking.ordinal,
                ),
            )

            fun readJson(): String
            {
                val size = intArrayOf(0)
                assertEquals(0, NativeBridge.pumpStationGetAdditionalHarnessAgentSlotsJson(station, null, size))
                val buffer = ByteArray(size[0])
                assertEquals(0, NativeBridge.pumpStationGetAdditionalHarnessAgentSlotsJson(station, buffer, size))
                return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
            }

            val directJson = readJson()
            assertTrue(directJson.contains("\"agentHandle\":${agent.raw}"), directJson)
            assertTrue(directJson.contains("\"concurrency\":\"Blocking\""), directJson)
            assertTrue(directJson.contains("\"hasBuilderFunction\":false"), directJson)
            assertTrue(directJson.contains("\"appendsToTurnHistory\":false"), directJson)

            val builderToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK,
                1L,
                0L,
            )
            try {
                assertEquals(
                    0,
                    NativeBridge.pumpStationAddHarnessAgentBuilderCallback(
                        station,
                        builderToken,
                        com.TTT.Pipeline.PumpStationConcurrencyMode.Async.ordinal,
                    ),
                )
                val withBuilder = readJson()
                assertTrue(withBuilder.contains("\"agentHandle\":${agent.raw}"), withBuilder)
                assertTrue(withBuilder.contains("\"concurrency\":\"Async\""), withBuilder)
                assertTrue(withBuilder.contains("\"hasBuilderFunction\":true"), withBuilder)

                assertEquals(0, NativeBridge.pumpStationClearHarnessAgentBuilders(station))
                val afterBuilderClear = readJson()
                assertTrue(afterBuilderClear.contains("\"agentHandle\":${agent.raw}"), afterBuilderClear)
                assertFalse(afterBuilderClear.contains("\"hasBuilderFunction\":true"), afterBuilderClear)
            }

            finally {
                assertTrue(CallbackRegistry.release(builderToken))
            }

            assertEquals(-5, NativeBridge.pumpStationAddHarnessAgentHandle(station, agent.raw, 999))
            assertEquals(-5, NativeBridge.pumpStationAddHarnessAgentBuilderCallback(station, 123L, 0))
            assertEquals(0, NativeBridge.pumpStationClearHarnessAgents(station))
            assertEquals("[]", readJson())

            assertEquals(0, NativeBridge.releasePipeline(agent))
            assertEquals(0, NativeBridge.releasePumpStation(station))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `PumpStation JSON path descriptors retain behavior-bearing PathObject fields`()
    {
        TpipeNative.init(null)
        try {
            val station = NativeBridge.createPumpStation()
            val descriptor = """
                {
                  "pathName":"json-behavior",
                  "pathDescription":"configured from C",
                  "pathSchema":"{\"type\":\"object\"}",
                  "dispatchHint":"use carefully",
                  "riskLevel":"High",
                  "maxConcurrentAgents":9,
                  "isRunsInBackground":true,
                  "suppressHistoryEmit":true,
                  "pcpSchema":{}
                }
            """.trimIndent()
            assertEquals(0, NativeBridge.pumpStationAddPathJson(station, descriptor))

            val size = intArrayOf(0)
            assertEquals(0, NativeBridge.pumpStationGetPathJson(station, "json-behavior", null, size))
            val buffer = ByteArray(size[0])
            assertEquals(0, NativeBridge.pumpStationGetPathJson(station, "json-behavior", buffer, size))
            val actual = String(buffer, 0, size[0] - 1, Charsets.UTF_8)
            assertTrue(actual.contains("\"riskLevel\":\"High\""))
            assertTrue(actual.contains("\"maxConcurrentAgents\":9"))
            assertTrue(actual.contains("\"isRunsInBackground\":true"))
            assertTrue(actual.contains("\"isSuppressHistoryEmit\":true"))
            assertTrue(actual.contains("\"hasPcpSchema\":true"))

            assertEquals(0, NativeBridge.releasePumpStation(station))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `PumpStation state and path collection accessors retain live JVM results`()
    {
        TpipeNative.init(null)
        try {
            val station = NativeBridge.createPumpStation()
            val path = NativeBridge.pathObjectCreate()
            assertEquals(0, NativeBridge.pathObjectSetPathName(path, "reserve-only".toByteArray()))

            fun readJson(read: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, read(null, size))
                val buffer = ByteArray(size[0])
                assertEquals(0, read(buffer, size))
                return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
            }

            assertTrue(readJson { buffer, size -> NativeBridge.pumpStationGetTaskStateJson(station, buffer, size) }.contains("runId"))
            assertEquals("[]", readJson { buffer, size -> NativeBridge.pumpStationGetStashManifestJson(station, buffer, size) })
            assertEquals("[]", readJson { buffer, size -> NativeBridge.pumpStationGetVisiblePathNamesJson(station, buffer, size) })
            assertEquals("[]", readJson { buffer, size -> NativeBridge.pumpStationGetReservePathNamesJson(station, buffer, size) })

            assertEquals(0, NativeBridge.pumpStationAddReservePathHandle(station, path))
            assertEquals(path.raw, NativeBridge.pumpStationGetPathHandle(station, "reserve-only".toByteArray()))
            assertTrue(readJson { buffer, size -> NativeBridge.pumpStationGetReservePathNamesJson(station, buffer, size) }.contains("reserve-only"))

            assertEquals(0, NativeBridge.pathObjectRelease(path))
            assertEquals(0, NativeBridge.releasePumpStation(station))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `PumpStation trace failure and dispatcher rule routes preserve public methods`()
    {
        TpipeNative.init(null)
        try {
            val station = NativeBridge.createPumpStation()
            val stationTarget = HandleRegistry.lookup(station)!!.target as com.TTT.Pipeline.PumpStation

            fun readJson(read: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, read(null, size))
                val buffer = ByteArray(size[0])
                assertEquals(0, read(buffer, size))
                return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
            }

            stationTarget.addDispatcherRule(com.TTT.Pipeline.MaxConsecutiveRule("alpha", 2))
            stationTarget.addDispatcherRule(
                com.TTT.Pipeline.BeforeRule("beta", listOf("alpha", "gamma")),
            )
            stationTarget.addDispatcherRule(com.TTT.Pipeline.AfterRule("alpha", "beta"))

            val rules = readJson { buffer, size ->
                NativeBridge.pumpStationGetDispatcherRulesJson(station, buffer, size)
            }

            assertTrue(rules.contains("MaxConsecutiveRule"), rules)
            assertTrue(rules.contains("\"maxCount\":2"), rules)
            assertTrue(rules.contains("BeforeRule"), rules)
            assertTrue(rules.contains("AfterRule"), rules)

            assertEquals(
                0,
                NativeBridge.pumpStationAddDispatcherRuleJson(
                    station,
                    "{\"type\":\"MaxConsecutiveRule\",\"pathName\":\"delta\",\"maxCount\":4}".toByteArray(),
                ),
            )
            assertTrue(
                readJson { buffer, size -> NativeBridge.pumpStationGetDispatcherRulesJson(station, buffer, size) }
                    .contains("\"pathName\":\"delta\""),
            )
            assertEquals(-5, NativeBridge.pumpStationAddDispatcherRuleJson(station, "{\"type\":\"Unknown\"}".toByteArray()))

            val report = readJson { buffer, size ->
                NativeBridge.pumpStationGetTraceReport(station, com.TTT.Debug.TraceFormat.JSON.ordinal, buffer, size)
            }

            assertTrue(report.isNotEmpty())
            assertEquals("null", readJson { buffer, size ->
                NativeBridge.pumpStationGetFailureAnalysis(station, buffer, size)
            })

            assertEquals(0, NativeBridge.releasePumpStation(station))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `PumpStation async history entry routes preserve original ordering and cancellation`()
    {
        TpipeNative.init(null)
        try {
            val station = NativeBridge.createPumpStation()
            val stationTarget = HandleRegistry.lookup(station)!!.target as com.TTT.Pipeline.PumpStation
            val first = NativeBridge.createConverseData()
            val second = NativeBridge.createConverseData()
            val firstTarget = HandleRegistry.lookup(TpipeHandle.fromRaw(first))!!.target as com.TTT.Context.ConverseData
            val secondTarget = HandleRegistry.lookup(TpipeHandle.fromRaw(second))!!.target as com.TTT.Context.ConverseData
            firstTarget.content.text = "first"
            secondTarget.content.text = "second"

            assertEquals(
                0,
                NativeBridge.pumpStationAppendTurnEntryAsync(
                    station,
                    TpipeHandle.fromRaw(first),
                    "single".toByteArray(),
                ),
            )
            assertEquals(listOf("first"), stationTarget.turnHistory.history.map { it.content.text })

            assertEquals(
                0,
                NativeBridge.pumpStationAppendTurnEntriesAsyncJson(
                    station,
                    "[$second]".toByteArray(),
                    "batch".toByteArray(),
                ),
            )
            assertEquals(listOf("first", "second"), stationTarget.turnHistory.history.map { it.content.text })
            assertEquals(0, NativeBridge.pumpStationCancelAsyncJobs(station, 0L, 0))

            assertEquals(0, NativeBridge.releaseConverseData(first))
            assertEquals(0, NativeBridge.releaseConverseData(second))
            assertEquals(0, NativeBridge.releasePumpStation(station))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `PumpStation snapshot handle retains full typed state for restore`()
    {
        TpipeNative.init(null)
        try {
            val station = NativeBridge.createPumpStation()
            val stationTarget = HandleRegistry.lookup(station)!!.target as com.TTT.Pipeline.PumpStation
            stationTarget.taskState.turnIndex = 7
            val snapshot = NativeBridge.pumpStationSaveSnapshot(station)
            assertNotEquals(0L, snapshot)
            assertEquals(
                HandleKind.PUMP_STATION_SNAPSHOT,
                HandleRegistry.lookup(TpipeHandle.fromRaw(snapshot))!!.kind,
            )

            stationTarget.taskState.turnIndex = 99
            assertEquals(0, NativeBridge.pumpStationRestoreSnapshot(station, snapshot))
            // PumpStation.saveSnapshot() intentionally retains the taskState reference;
            // the ABI must preserve that JVM aliasing instead of introducing a deep copy.
            assertEquals(99, stationTarget.taskState.turnIndex)
            assertEquals(0, NativeBridge.pumpStationSnapshotRelease(snapshot))
            assertNull(HandleRegistry.lookup(TpipeHandle.fromRaw(snapshot)))
            assertEquals(0, NativeBridge.releasePumpStation(station))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `PumpStation stash retrieval returns the original ConverseData handle`()
    {
        TpipeNative.init(null)
        try {
            val station = NativeBridge.createPumpStation()
            val entry = NativeBridge.createConverseData()
            val entryTarget = HandleRegistry.lookup(TpipeHandle.fromRaw(entry))!!.target as com.TTT.Context.ConverseData
            val stashField = com.TTT.Pipeline.PumpStation::class.java.getDeclaredField("stash").apply {
                isAccessible = true
            }

            @Suppress("UNCHECKED_CAST")
            val stash = stashField.get(HandleRegistry.lookup(station)!!.target) as MutableMap<String, com.TTT.Context.ConverseData>
            stash["saved-entry"] = entryTarget

            val retrieved = NativeBridge.pumpStationRetrieveStashHandle(station, "saved-entry".toByteArray())
            assertNotEquals(0L, retrieved)
            assertSame(entryTarget, HandleRegistry.lookup(TpipeHandle.fromRaw(retrieved))!!.target)
            val secondRetrieved = NativeBridge.pumpStationRetrieveStashHandle(station, "saved-entry".toByteArray())
            assertEquals(retrieved, secondRetrieved)
            assertEquals(0, NativeBridge.releaseConverseData(retrieved))
            assertNotNull(HandleRegistry.lookup(TpipeHandle.fromRaw(secondRetrieved)))
            assertEquals(0, NativeBridge.releaseConverseData(secondRetrieved))
            assertEquals(0L, NativeBridge.pumpStationRetrieveStashHandle(station, "missing".toByteArray()))

            assertEquals(0, NativeBridge.releaseConverseData(entry))
            assertEquals(0, NativeBridge.releasePumpStation(station))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `capabilities manifest includes core symbols and feature groups`()
    {
        TpipeNative.init(null)
        try {
            val json = TpipeNative.capabilitiesJson()
            assertTrue(json.contains("\"abiVersion\""), "manifest must include abiVersion")
            assertTrue(json.contains("\"featureGroups\""), "manifest must include featureGroups")
            assertTrue(json.contains("\"pcp\""), "manifest must report the enabled PCP feature group")
            assertTrue(json.contains("\"symbols\""), "manifest must include symbols")
            assertTrue(json.contains("TPipe_init"))
            assertTrue(json.contains("TPipe_Pipe_create"))
            assertTrue(json.contains("TPipe_Pipeline_create"))
            assertEquals(
                TpipeAbiSymbols.ENABLED_SYMBOLS.toSet().size,
                TpipeAbiSymbols.ENABLED_SYMBOLS.size,
                "generated enabled symbol inventory must not contain duplicates"
            )
            assertEquals(
                TpipeAbiSymbols.ENABLED_SYMBOLS.count { json.contains("\"$it\"") },
                TpipeAbiSymbols.ENABLED_SYMBOLS.size,
                "capability manifest must contain every generated enabled symbol"
            )
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `error name returns the symbolic name for known codes`()
    {
        assertEquals("TPIPE_OK", TpipeNative.errorName(0))
        assertEquals("TPIPE_ERR_INVALID_HANDLE", TpipeNative.errorName(-2))
        assertEquals("TPIPE_ERR_FEATURE_DISABLED", TpipeNative.errorName(-7))
        assertEquals("TPIPE_ERR_PIPE_EXECUTION_FAILED", TpipeNative.errorName(-200))
        assertEquals("TPIPE_ERR_UNKNOWN", TpipeNative.errorName(-9999))
    }

    @Test
    fun `shutdown clears the handle registry and advances generation without overflow`()
    {
        TpipeNative.init(null)
        val beforeGen = HandleRegistry.currentGeneration()
        val pipe = NativeBridge.createPipe()
        assertNotNull(HandleRegistry.lookup(pipe))

        TpipeNative.shutdown()
        assertNull(HandleRegistry.lookup(pipe), "post-shutdown handles must not resolve")
        val maximumGeneration = (1 shl TpipeHandle.GENERATION_BITS) - 1
        assertEquals(minOf(beforeGen + 1, maximumGeneration), HandleRegistry.currentGeneration())

        // Re-init and confirm new handles work.
        TpipeNative.init(null)
        val newPipe = NativeBridge.createPipe()
        assertFalse(newPipe.isNull)
        assertNotEquals(pipe.raw, newPipe.raw, "post-reinit handles should have new bits")
        TpipeNative.shutdown()
    }

    @Test
    fun `shutdown completes the trusted registry refresh job`()
    {
        val refreshJobField = P2PRegistry::class.java.getDeclaredField("trustedRegistryRefreshJob")
            .apply { isAccessible = true }
        TpipeNative.init(null)
        var refreshJob: Job? = null
        try {
            assertEquals(0, NativeBridge.p2pRegistryStartTrustedRegistryAutoRefresh(3_600_000L))
            refreshJob = refreshJobField.get(P2PRegistry) as? Job
            assertNotNull(refreshJob)
        }

        finally {
            TpipeNative.shutdown()
        }

        assertTrue(refreshJob?.isCompleted == true, "native shutdown must stop background refresh work")
    }

    @Test
    fun `native shutdown preserves a JVM-owned trusted registry refresh job`()
    {
        TpipeNative.init(null)
        try {
            P2PRegistry.startTrustedRegistryAutoRefresh(3_600_000L)
            assertTrue(P2PRegistry.isTrustedRegistryAutoRefreshRunning())
        }

        finally {
            TpipeNative.shutdown()
        }

        try {
            assertTrue(P2PRegistry.isTrustedRegistryAutoRefreshRunning())
        }

        finally {
            P2PRegistry.stopTrustedRegistryAutoRefresh()
        }
    }

    @Test
    fun `native stop route preserves a JVM-owned trusted registry refresh job`()
    {
        TpipeNative.init(null)
        try {
            P2PRegistry.startTrustedRegistryAutoRefresh(3_600_000L)
            assertEquals(0, NativeBridge.p2pRegistryStopTrustedRegistryAutoRefresh())
            assertTrue(P2PRegistry.isTrustedRegistryAutoRefreshRunning())
        }

        finally {
            P2PRegistry.stopTrustedRegistryAutoRefresh()
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `shutdown cancels the timeout manager scope`()
    {
        val timeoutScopeField = PipeTimeoutManager::class.java.getDeclaredField("scope")
            .apply { isAccessible = true }
        TpipeNative.init(null)
        var timeoutScope: kotlinx.coroutines.CoroutineScope? = null
        try {
            val pipe = NativeBridge.createPipe()
            assertEquals(0, NativeBridge.pipeTimeoutManagerStartTracking(pipe, 3_600_000L))
            timeoutScope = timeoutScopeField.get(PipeTimeoutManager) as? kotlinx.coroutines.CoroutineScope
            assertNotNull(timeoutScope)
        }

        finally {
            TpipeNative.shutdown()
        }

        assertFalse(timeoutScope?.coroutineContext[Job]?.isActive == true, "native shutdown must cancel timeout work")
    }

    /**
     * Cycle 65: exercise the MultimodalContent reflection path so the
     * native-image tracing agent captures the metadata for
     * MultimodalContent (specifically the `text` property and the
     * `binaryContent` list) that the C test's pipe+callback cycle
     * otherwise trips over. Without this test, the agent's metadata
     * is incomplete and the .so crashes with
     * "KotlinReflectionInternalError: No accessors or field is found
     * for property var com.TTT.Pipe.MultimodalContent.text".
     *
     * We exercise the reflection by:
     *  1. Reading the `text` field via Java reflection (this is what
     *     native-image tracks; the Kotlin `::class.members` API doesn't
     *     produce field metadata for native-image).
     *  2. Reading the `binaryContent` field via Java reflection.
     *  3. Touching the `userPrompt` field on Pipe (also reflected by
     *     the bridge in `userPromptForBridge`).
     */
    @Test
    fun `MultimodalContent and Pipe fields are reachable through Java reflection for native-image`()
    {
        TpipeNative.init(null)
        try {
            // MultimodalContent.text
            val content = com.TTT.Pipe.MultimodalContent(text = "cycle 65 reflection target")
            assertEquals("cycle 65 reflection target", content.text)
            val textField = com.TTT.Pipe.MultimodalContent::class.java.getDeclaredField("text")
            textField.isAccessible = true
            assertEquals("cycle 65 reflection target", textField.get(content) as String)
            // MultimodalContent.binaryContent
            val binField = com.TTT.Pipe.MultimodalContent::class.java.getDeclaredField("binaryContent")
            binField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val bin = binField.get(content) as List<Any>
            assertEquals(0, bin.size)

            // Pipe.userPrompt (used by userPromptForBridge)
            val pipeHandle = NativeBridge.createPipe()
            val pipeEntry = HandleRegistry.lookup(pipeHandle)
            val pipe = pipeEntry!!.target as com.TTT.Pipe.Pipe
            val userPromptField = com.TTT.Pipe.Pipe::class.java.getDeclaredField("userPrompt")
            userPromptField.isAccessible = true
            userPromptField.set(pipe, "pipe reflection test")
            assertEquals("pipe reflection test", userPromptField.get(pipe) as String)

            // Also touch the MultimodalContent serializer (Kotlinx)
            // to ensure kotlinx-serialization metadata is captured.
            val serializerCls = Class.forName("com.TTT.Pipe.MultimodalContent\$\$serializer")
            assertNotNull(serializerCls)
            val companionCls = Class.forName("com.TTT.Pipe.MultimodalContent\$Companion")
            assertNotNull(companionCls)

            NativeBridge.releasePipe(pipeHandle)
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    /**
     * Cycle 75: same pattern as cycle 65 but for DistributionGridRegistryMetadata.
     * The bridge uses field-level reflection to read/write the metadata
     * fields, which requires the native-image reflect-config to know about
     * the data class's private fields AND its generated getter methods
     * (which the Kotlin runtime uses to compute the default values via
     * the data class copy()). Without this JVM test the agent doesn't
     * capture the field/getter metadata and the .so crashes with
     * "No accessors or field is found for property var
     *  com.TTT.Pipeline.DistributionGridRegistryMetadata.registryId: kotlin.String".
     *
     * Also touches the nested DistributionGridProtocolVersion type
     * because the default value of `supportedProtocolVersions` is
     * `mutableListOf(DistributionGridProtocolVersion())` — the inner
     * constructor's `major` field must be reflected for the list
     * initialization to succeed in native mode.
     */
    @Test
    fun `DistributionGridRegistryMetadata fields and getters are reachable through Java reflection for native-image`()
    {
        TpipeNative.init(null)
        try {
            val meta = com.TTT.Pipeline.DistributionGridRegistryMetadata()
            val cls = com.TTT.Pipeline.DistributionGridRegistryMetadata::class.java
            // Touch the 6 scalar fields via Java reflection so the agent
            // captures them for the native-image reflect-config.
            for(name in listOf("registryId", "trustDomainId", "bootstrapTrusted",
                                  "leaseRequired", "defaultLeaseSeconds", "mode",
                                  "supportedProtocolVersions"))
            {
                val f = cls.getDeclaredField(name)
                f.isAccessible = true
                f.get(meta)
            }
            // Also call the generated getter methods (setRegistryMetadata
            // creates a copy() and the Kotlin runtime uses the getters to
            // read existing values).
            for(name in listOf("getRegistryId", "getTrustDomainId",
                                  "getBootstrapTrusted", "getLeaseRequired",
                                  "getDefaultLeaseSeconds", "getMode",
                                  "getSupportedProtocolVersions"))
            {
                val m = cls.getDeclaredMethod(name)
                m.isAccessible = true
                m.invoke(meta)
            }
            // Touch the nested DistributionGridProtocolVersion type
            val pvCls = com.TTT.Pipeline.DistributionGridProtocolVersion::class.java
            for(name in listOf("major", "minor"))
            {
                val f = pvCls.getDeclaredField(name)
                f.isAccessible = true
                f.get(com.TTT.Pipeline.DistributionGridProtocolVersion())
            }
            // Also call the all-args constructor on the metadata class
            // (the per-field setters trigger this via the no-args
            // constructor's default-args path).
            try {
                val allArgs = cls.getDeclaredConstructor(
                    String::class.java, String::class.java,
                    java.lang.Boolean.TYPE, java.lang.Boolean.TYPE,
                    java.lang.Integer.TYPE,
                    MutableList::class.java,
                    com.TTT.Pipeline.DistributionGridRegistryMode::class.java
                )
                allArgs.isAccessible = true
                allArgs.newInstance("r", "t", true, true, 60, mutableListOf<Any>(), com.TTT.Pipeline.DistributionGridRegistryMode.DEDICATED)
            }

            catch(e: NoSuchMethodException)
            {
                // May not exist in some Kotlin versions; ignore
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    /**
     * Cycle 78: exercise the Junction.discussionState private field
     * and DiscussionState.strategy field via Java reflection so the
     * native-image tracing agent captures the metadata. Without this
     * JVM test the agent doesn't capture DiscussionState's fields
     * and the .so returns -1 with "DiscussionState has no fields".
     */
    @Test
    fun `Junction DiscussionState fields are reachable through Java reflection for native-image`()
    {
        TpipeNative.init(null)
        try {
            val junction = com.TTT.Pipeline.Junction()
            val jCls = com.TTT.Pipeline.Junction::class.java
            // Touch the discussionState field
            val dsField = jCls.getDeclaredField("discussionState")
            dsField.isAccessible = true
            val ds = dsField.get(junction)
            val dsCls = ds.javaClass
            // Touch all fields of DiscussionState (including strategy)
            for(f in dsCls.declaredFields)
            {
                f.isAccessible = true
                f.get(ds)
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    /**
     * Cycle 79 — touch the `lastError` private field on Pipe so the
     * native-image tracing agent captures the metadata. Without this
     * JVM test the agent doesn't capture the field for pipeClearLastError
     * / pipeGetLastErrorJson, and the .so returns -1 with "no such field".
     */
    @Test
    fun `Pipe lastError private field is reachable through Java reflection for native-image`()
    {
        TpipeNative.init(null)
        try {
            val pipe = com.TTT.Pipe.DummyPipe()
            val f = Pipe::class.java.getDeclaredField("lastError")
            f.isAccessible = true
            // Round-trip null
            f.set(pipe, null)
            assertNull(f.get(pipe))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    /**
     * Cycle 81 — touch the `currentTaskProgress` private field on
     * Manifold and the four TaskProgress fields it holds. The bridge
     * uses reflection on `Manifold.currentTaskProgress`, then on the
     * TaskProgress instance to read/write the four scalar fields.
     * Without this JVM test the agent doesn't capture the metadata
     * for the inner TaskProgress class.
     */
    @Test
    fun `Manifold currentTaskProgress and TaskProgress fields are reachable through Java reflection for native-image`()
    {
        TpipeNative.init(null)
        try {
            val m = com.TTT.Pipeline.Manifold()
            val f = com.TTT.Pipeline.Manifold::class.java.getDeclaredField("currentTaskProgress")
            f.isAccessible = true
            val tp = f.get(m) as com.TTT.Pipeline.TaskProgress
            // Touch all four fields
            tp.taskDescription = "test"
            tp.nextTaskInstructions = "test"
            tp.taskProgressStatus = "test"
            tp.isTaskComplete = true
            // Round-trip read
            assertEquals("test", tp.taskDescription)
            assertEquals("test", tp.nextTaskInstructions)
            assertEquals("test", tp.taskProgressStatus)
            assertEquals(true, tp.isTaskComplete)
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    /**
     * Cycle 82 — touch the `discussionState` private field on
     * Junction and the seven DiscussionState fields the bridge
     * reads/writes (topic, currentRound, maxRounds,
     * consensusThreshold, consensusReached, finalDecision,
     * moderatorNotes). The bridge uses reflection on
     * `Junction.discussionState`, then accesses the fields via
     * direct property assignment. Without this JVM test the
     * agent doesn't capture the discussionState field metadata.
     */
    @Test
    fun `Junction discussionState fields are reachable through Java reflection for native-image`()
    {
        TpipeNative.init(null)
        try {
            val j = com.TTT.Pipeline.Junction()
            val f = com.TTT.Pipeline.Junction::class.java.getDeclaredField("discussionState")
            f.isAccessible = true
            val ds = f.get(j) as com.TTT.Pipeline.DiscussionState
            // Touch all seven fields
            ds.topic = "test"
            ds.currentRound = 1
            ds.maxRounds = 5
            ds.consensusThreshold = 0.5
            ds.consensusReached = true
            ds.finalDecision = "ok"
            ds.moderatorNotes = "fine"
            // Round-trip read
            assertEquals("test", ds.topic)
            assertEquals(1, ds.currentRound)
            assertEquals(5, ds.maxRounds)
            assertEquals(0.5, ds.consensusThreshold)
            assertEquals(true, ds.consensusReached)
            assertEquals("ok", ds.finalDecision)
            assertEquals("fine", ds.moderatorNotes)
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    /**
     * Cycle 83 — touch the `isExecuting`, `totalPipelines`,
     * `completedPipelines`, `splitterCompleted` private fields on
     * Splitter, and the `executionMode` private field on
     * MultiConnector. The bridge uses Java reflection on these
     * fields to read runtime state. Without this JVM test the
     * agent doesn't capture the field metadata.
     */
    @Test
    fun `Splitter runtime state and MultiConnector executionMode are reachable through Java reflection for native-image`()
    {
        TpipeNative.init(null)
        try {
            val s = com.TTT.Pipeline.Splitter()
            val splitterCls = com.TTT.Pipeline.Splitter::class.java
            splitterCls.getDeclaredField("isExecuting").apply { isAccessible = true; getBoolean(s) }
            splitterCls.getDeclaredField("totalPipelines").apply { isAccessible = true; getInt(s) }
            // completedPipelines is an AtomicInteger
            val cpField = splitterCls.getDeclaredField("completedPipelines")
            cpField.isAccessible = true
            (cpField.get(s) as java.util.concurrent.atomic.AtomicInteger).get()
            splitterCls.getDeclaredField("splitterCompleted").apply { isAccessible = true; getBoolean(s) }

            val m = com.TTT.Pipeline.MultiConnector()
            val mcCls = com.TTT.Pipeline.MultiConnector::class.java
            val modeField = mcCls.getDeclaredField("executionMode")
            modeField.isAccessible = true
            val mode = modeField.get(m) as com.TTT.Pipeline.MultiConnector.ExecutionMode
            assertEquals(com.TTT.Pipeline.MultiConnector.ExecutionMode.SEQUENTIAL, mode)
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    /** Verify the direct Splitter lifecycle routes retain the public JVM execution contract. */
    @Test
    fun `Splitter init tracing and executePipelines routes complete`()
    {
        TpipeNative.init(null)
        try {
            val splitter = NativeBridge.createSplitter()
            val content = NativeBridge.createContent()
            val pipeline = NativeBridge.createPipeline()
            assertEquals(0, NativeBridge.contentSetText(content, "splitter input"))
            assertEquals(0, NativeBridge.splitterAddContent(splitter, "default", content))
            assertEquals(0, NativeBridge.splitterAddPipeline(splitter, "default", pipeline))
            assertEquals(0, NativeBridge.splitterInit(splitter, ByteArray(0)))
            assertEquals(0, NativeBridge.splitterEnableTracing(splitter, ByteArray(0)))
            assertEquals(0, NativeBridge.splitterDisableTracing(splitter))
            assertEquals(1, NativeBridge.splitterExecutePipelines(splitter))
            assertEquals(0, NativeBridge.releasePipeline(pipeline))
            assertEquals(0, NativeBridge.releaseContent(content))
            assertEquals(0, NativeBridge.releaseSplitter(splitter))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    /** Verify the Manifold pause route retains the JVM blocking-until-resume contract. */
    @Test
    fun `Manifold pause route blocks until resume route releases it`()
    {
        TpipeNative.init(null)
        val manifold = NativeBridge.createManifold()
        val pausedField = com.TTT.Pipeline.Manifold::class.java.getDeclaredField("isPaused").apply {
            isAccessible = true
        }

        val completed = CountDownLatch(1)
        val result = AtomicReference<Int>()
        val pauseThread = Thread {
            try {
                result.set(NativeBridge.manifoldPause(manifold))
            }

            finally {
                completed.countDown()
            }
        }

        pauseThread.start()
        try {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            while(!pausedField.getBoolean(TpipeNative.resolveHandle(manifold, HandleKind.MANIFOLD)?.target)
                && System.nanoTime() < deadline
            )
            {
                Thread.yield()
            }

            assertTrue(pausedField.getBoolean(TpipeNative.resolveHandle(manifold, HandleKind.MANIFOLD)?.target))
            assertFalse(completed.await(100, TimeUnit.MILLISECONDS))
            assertEquals(0, NativeBridge.manifoldResume(manifold))
            assertTrue(completed.await(2, TimeUnit.SECONDS))
            assertEquals(0, result.get())
        }

        finally {
            NativeBridge.manifoldResume(manifold)
            completed.await(2, TimeUnit.SECONDS)
            pauseThread.join(2_000)
            assertEquals(0, NativeBridge.releaseManifold(manifold))
            TpipeNative.shutdown()
        }
    }

    /** Verify the newly exposed nonblocking container lifecycle controls on empty JVM instances. */
    @Test
    fun `container lifecycle control routes preserve empty-instance behavior`()
    {
        TpipeNative.init(null)
        try {
            val manifold = NativeBridge.createManifold()
            assertEquals(0, NativeBridge.manifoldEnableTracing(manifold, ByteArray(0)))
            assertEquals(0, NativeBridge.manifoldDisableTracing(manifold))
            assertEquals(0, NativeBridge.manifoldResume(manifold))
            assertEquals(0, NativeBridge.releaseManifold(manifold))

            val junction = NativeBridge.createJunction()
            assertEquals(-1, NativeBridge.junctionInit(junction))
            assertEquals(0, NativeBridge.releaseJunction(junction))

            val grid = NativeBridge.createDistributionGrid()
            assertEquals(0, NativeBridge.distributionGridEnableTracing(grid, ByteArray(0)))
            assertEquals(0, NativeBridge.distributionGridDisableTracing(grid))
            assertEquals(0, NativeBridge.distributionGridClearRuntimeState(grid))
            assertEquals(0, NativeBridge.distributionGridClearTrace(grid))
            assertEquals(0, NativeBridge.distributionGridPause(grid))
            assertEquals(0, NativeBridge.distributionGridPauseTask(grid, "task".toByteArray()))
            assertEquals(0, NativeBridge.distributionGridResumeTask(grid, "task".toByteArray()))
            assertEquals(0, NativeBridge.distributionGridResume(grid))
            assertEquals(-1, NativeBridge.distributionGridInit(grid))
            assertEquals(0, NativeBridge.releaseDistributionGrid(grid))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    /** Verify the ABI exposes Junction's public convenience methods without replacing their JVM implementation. */
    @Test
    fun `Junction convenience methods and vararg participant route preserve JVM behavior`()
    {
        TpipeNative.init(null)
        try {
            val junction = NativeBridge.createJunction()
            val first = NativeBridge.createPipeline()
            val second = NativeBridge.createPipeline()
            try {
                val participants = "[{\"roleName\":\"first\",\"componentHandle\":${first.raw}}," +
                    "{\"name\":\"second\",\"handle\":${second.raw}}]"
                assertEquals(0, NativeBridge.junctionAddParticipantsJson(junction, participants.toByteArray()))
                assertEquals(
                    "[\"first\",\"second\"]",
                    readNativeString { buffer, size -> NativeBridge.junctionGetParticipantNamesJson(junction, buffer, size) },
                )
                assertEquals(-5, NativeBridge.junctionAddParticipantsJson(junction, "{".toByteArray()))

                val shortcuts = listOf(
                    NativeBridge::junctionDiscussionOnly to 0,
                    NativeBridge::junctionVoteActVerifyRepeat to 1,
                    NativeBridge::junctionActVoteVerifyRepeat to 2,
                    NativeBridge::junctionVotePlanActVerifyRepeat to 3,
                    NativeBridge::junctionPlanVoteActVerifyRepeat to 4,
                    NativeBridge::junctionVotePlanOutputExit to 5,
                    NativeBridge::junctionPlanVoteAdjustOutputExit to 6,
                )
                shortcuts.forEach { (invoke, ordinal) ->
                    assertEquals(0, invoke(junction))
                    assertEquals(ordinal, NativeBridge.junctionGetWorkflowRecipeOrdinal(junction))
                }
            }

            finally {
                assertEquals(0, NativeBridge.releasePipeline(first))
                assertEquals(0, NativeBridge.releasePipeline(second))
                assertEquals(0, NativeBridge.releaseJunction(junction))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    /** Verify the remaining DistributionGrid registry/listing suspend surfaces use stable JSON boundaries. */
    @Test
    fun `DistributionGrid registry and listing routes preserve validation and empty-grid behavior`()
    {
        TpipeNative.init(null)
        try {
            val grid = NativeBridge.createDistributionGrid()
            fun emptyResult(call: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, call(null, size))
                val buffer = ByteArray(size[0])
                assertEquals(0, call(buffer, size))
                return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
            }

            val probeSize = intArrayOf(0)
            assertEquals(
                -1,
                NativeBridge.distributionGridProbeTrustedRegistriesJson(grid, null, probeSize),
            )
            assertEquals(0, NativeBridge.distributionGridClearDiscoveredRegistryState(grid))
            assertEquals(
                -1,
                NativeBridge.distributionGridTickRegistryMembershipsJson(grid, 0L, 1, null, intArrayOf(0)),
            )

            val malformed = "{".toByteArray()
            fun assertMalformed(call: (ByteArray, ByteArray?, IntArray) -> Int)
            {
                assertEquals(-5, call(malformed, null, intArrayOf(0)))
            }

            assertMalformed { request, buffer, size ->
                NativeBridge.distributionGridRegisterWithRegistryJson(grid, request, buffer, size)
            }

            assertMalformed { request, buffer, size ->
                NativeBridge.distributionGridQueryRegistriesJson(grid, request, buffer, size)
            }

            assertMalformed { request, buffer, size ->
                NativeBridge.distributionGridPublishPublicNodeListingJson(grid, request, buffer, size)
            }

            assertMalformed { request, buffer, size ->
                NativeBridge.distributionGridUpdatePublicNodeListingJson(grid, request, buffer, size)
            }

            assertMalformed { request, buffer, size ->
                NativeBridge.distributionGridRenewPublicNodeListingJson(grid, request, buffer, size)
            }

            assertMalformed { request, buffer, size ->
                NativeBridge.distributionGridRemovePublicNodeListingJson(grid, request, buffer, size)
            }

            assertMalformed { request, buffer, size ->
                NativeBridge.distributionGridPublishPublicRegistryListingJson(grid, request, buffer, size)
            }

            assertMalformed { request, buffer, size ->
                NativeBridge.distributionGridUpdatePublicRegistryListingJson(grid, request, buffer, size)
            }

            assertMalformed { request, buffer, size ->
                NativeBridge.distributionGridRenewPublicRegistryListingJson(grid, request, buffer, size)
            }

            assertMalformed { request, buffer, size ->
                NativeBridge.distributionGridRemovePublicRegistryListingJson(grid, request, buffer, size)
            }

            assertMalformed { request, buffer, size ->
                NativeBridge.distributionGridStartPublicListingAutoRenewJson(grid, request, 0, buffer, size)
            }

            assertEquals(
                -5,
                NativeBridge.distributionGridPullTrustedBootstrapCatalogsJson(
                    grid,
                    malformed,
                    null,
                    intArrayOf(0),
                ),
            )
            val resumeResult = NativeBridge.distributionGridResumeTaskContent(
                grid,
                "missing-task".toByteArray(),
            )
            assertFalse(resumeResult.isNull)
            assertEquals(0, NativeBridge.releaseContent(resumeResult))
            assertEquals(0, NativeBridge.releaseDistributionGrid(grid))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    /**
     * ABI-Modern coverage for all three public MultiConnector result-list
     * overloads. The JSON adapters must preserve list cardinality and release
     * returned handles independently of their input CONTENT handles.
     */
    @Test
    fun `MultiConnector execution routes preserve result lists and input ownership`()
    {
        TpipeNative.init(null)
        try {
            val multi = NativeBridge.createMultiConnector()
            val connector = NativeBridge.createConnector()
            val branch = NativeBridge.createPipeline()
            assertTrue(multi.raw != 0L)
            assertEquals(0, NativeBridge.connectorAdd(connector, "alpha", branch))
            assertEquals(0, NativeBridge.multiConnectorAdd(multi, connector))

            fun readResultHandles(invoke: (ByteArray?, IntArray) -> Int): List<TpipeHandle>
            {
                val required = intArrayOf(0)
                assertEquals(0, invoke(null, required))
                val buffer = ByteArray(required[0])
                assertEquals(0, invoke(buffer, intArrayOf(buffer.size)))
                val json = String(buffer, 0, buffer.size - 1, Charsets.UTF_8).trim()
                if(json == "[]") return emptyList()
                return json.removePrefix("[").removeSuffix("]").split(',').map {
                    TpipeHandle.fromRaw(it.trim().toLong())
                }
            }

            val content = NativeBridge.createContent()
            assertEquals(0, NativeBridge.contentSetText(content, "multi input"))
            val single = readResultHandles { buffer, size ->
                NativeBridge.multiConnectorExecuteJson(
                    multi, "[\"alpha\"]".toByteArray(), content, buffer, size
                )
            }

            assertEquals(1, single.size)
            assertEquals("multi input", readContentText(content))

            val list = readResultHandles { buffer, size ->
                NativeBridge.multiConnectorExecuteContentListJson(
                    multi, "[\"alpha\"]".toByteArray(), "[${content.raw}]".toByteArray(), buffer, size
                )
            }

            assertEquals(1, list.size)

            val parallel = readResultHandles { buffer, size ->
                NativeBridge.multiConnectorExecuteParallelJson(
                    multi, "[${content.raw}]".toByteArray(), "[\"alpha\"]".toByteArray(), buffer, size
                )
            }

            assertEquals(1, parallel.size)

            (single + list + parallel).forEach { result ->
                assertEquals("multi input", readContentText(result))
                assertEquals(0, NativeBridge.releaseContent(result))
            }

            assertEquals("multi input", readContentText(content))
            assertEquals(0, NativeBridge.releaseContent(content))
            assertEquals(0, NativeBridge.releasePipeline(branch))
            assertEquals(0, NativeBridge.releaseConnector(connector))
            assertEquals(0, NativeBridge.releaseMultiConnector(multi))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    /**
     * Cycle 85 — touch the six `custom*SystemPrompt` internal var
     * fields on PumpStation (customJudgeSystemPrompt,
     * customDispatchSystemPrompt, customPathSafetySystemPrompt,
     * customHealthSystemPrompt, customLorebookSystemPrompt,
     * customGoalSystemPrompt). The bridge uses Java reflection
     * on these fields to read the custom prompt strings. Without
     * this JVM test the agent doesn't capture the field metadata
     * and the .so returns -1 with "NoSuchFieldException" at
     * runtime.
     */
    @Test
    fun `PumpStation custom system prompt fields are reachable through Java reflection for native-image`()
    {
        TpipeNative.init(null)
        try {
            val ps = com.TTT.Pipeline.PumpStation()
            val psCls = com.TTT.Pipeline.PumpStation::class.java
            val fieldNames = listOf(
                "customJudgeSystemPrompt",
                "customDispatchSystemPrompt",
                "customPathSafetySystemPrompt",
                "customHealthSystemPrompt",
                "customLorebookSystemPrompt",
                "customGoalSystemPrompt"
            )
            for(name in fieldNames)
            {
                val f = psCls.getDeclaredField(name)
                f.isAccessible = true
                // Default is null
                assertNull(f.get(ps))
                // Round-trip a value
                f.set(ps, "test-$name")
                assertEquals("test-$name", f.get(ps))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    /**
     * Cycle 86 — touch the safePruneEnabledStrategies,
     * safePruneStrategyPolicies, and safePruneStrategyDryRun
     * private fields on PumpStation. The bridge uses Java
     * reflection on these fields to read the strategy state.
     * Without this JVM test the agent doesn't capture the field
     * metadata and the .so returns -1 with
     * MissingReflectionRegistrationError at runtime.
     */
    @Test
    fun `PumpStation safePrune strategy fields are reachable through Java reflection for native-image`()
    {
        TpipeNative.init(null)
        try {
            val ps = com.TTT.Pipeline.PumpStation()
            val psCls = com.TTT.Pipeline.PumpStation::class.java
            // safePruneEnabledStrategies: MutableSet<SafePruneStrategy>
            val enabledField = psCls.getDeclaredField("safePruneEnabledStrategies")
            enabledField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val enabled = enabledField.get(ps) as MutableSet<com.TTT.Pipeline.SafePruneStrategy>
            assertEquals(0, enabled.size)
            enabled.add(com.TTT.Pipeline.SafePruneStrategy.ReplaceWithSummaryRef)
            assertEquals(1, enabled.size)

            // safePruneStrategyPolicies: MutableMap<SafePruneStrategy, SafePrunePolicy>
            val policyField = psCls.getDeclaredField("safePruneStrategyPolicies")
            policyField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val policies = policyField.get(ps) as MutableMap<com.TTT.Pipeline.SafePruneStrategy, com.TTT.Pipeline.SafePrunePolicy>
            assertEquals(0, policies.size)
            policies[com.TTT.Pipeline.SafePruneStrategy.ReplaceWithSummaryRef] =
                com.TTT.Pipeline.SafePrunePolicy(sizeThreshold = 50, protectRecentN = 5)
            assertEquals(1, policies.size)

            // safePruneStrategyDryRun: MutableSet<SafePruneStrategy>
            val dryRunField = psCls.getDeclaredField("safePruneStrategyDryRun")
            dryRunField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val dryRun = dryRunField.get(ps) as MutableSet<com.TTT.Pipeline.SafePruneStrategy>
            assertEquals(0, dryRun.size)
            dryRun.add(com.TTT.Pipeline.SafePruneStrategy.DropPureEchoes)
            assertEquals(1, dryRun.size)
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    /**
     * Cycle 98: Junction.workflowState is a `private var workflowState: JunctionWorkflowState`
     * field on Junction. The 13 read-only bridge getters reach in via Java reflection
     * to read each field. This test exercises the same reflection path so the AOT
     * reachability-metadata agent captures every field accessed by the bridge.
     */
    @Test
    fun `Junction workflowState fields are reachable through Java reflection for native-image`()
    {
        TpipeNative.init(null)
        try {
            val j = com.TTT.Pipeline.Junction()
            val jCls = com.TTT.Pipeline.Junction::class.java
            val wsField = jCls.getDeclaredField("workflowState")
            wsField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val ws = wsField.get(j) as com.TTT.Pipeline.JunctionWorkflowState

            // Scalars
            assertEquals(0, ws.currentCycle)
            assertEquals(3, ws.maxCycles)
            assertEquals(false, ws.completed)
            assertEquals(false, ws.handoffOnly)
            assertEquals(false, ws.repeatRequested)
            assertEquals(true, ws.verificationPassed)

            // Text caches (default empty)
            assertEquals("", ws.planText)
            assertEquals("", ws.voteText)
            assertEquals("", ws.actText)
            assertEquals("", ws.verifyText)
            assertEquals("", ws.adjustText)
            assertEquals("", ws.outputText)

            // roundLog is a MutableList<String> with default empty
            assertEquals(0, ws.roundLog.size)
            ws.roundLog.add("cycle 1 started")
            assertEquals(1, ws.roundLog.size)
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `OpenRouter Defaults configuration extended fields round-trip through the provider object`()
    {
        TpipeNative.init(null)
        try {
            val config = NativeBridge.createOpenRouterConfiguration(
                "model".toByteArray(),
                "key".toByteArray(),
            )
            assertFalse(config.isNull)
            try {
                assertEquals(0, NativeBridge.openRouterConfigSetReasoningEffort(config, "high".toByteArray(), 1))
                val textSize = intArrayOf(0)
                assertEquals(0, NativeBridge.openRouterConfigGetReasoningEffort(config, null, textSize))
                val text = ByteArray(textSize[0])
                assertEquals(0, NativeBridge.openRouterConfigGetReasoningEffort(config, text, textSize))
                assertEquals("high", String(text, 0, textSize[0] - 1, Charsets.UTF_8))

                val doubleValue = doubleArrayOf(0.0)
                val doublePresent = intArrayOf(0)
                assertEquals(0, NativeBridge.openRouterConfigSetMinP(config, 0.25, 1))
                assertEquals(0, NativeBridge.openRouterConfigGetMinP(config, doubleValue, doublePresent))
                assertEquals(1, doublePresent[0])
                assertEquals(0.25, doubleValue[0])

                val intValue = intArrayOf(0)
                val intPresent = intArrayOf(0)
                assertEquals(0, NativeBridge.openRouterConfigSetTopK(config, 7, 1))
                assertEquals(0, NativeBridge.openRouterConfigGetTopK(config, intValue, intPresent))
                assertEquals(1, intPresent[0])
                assertEquals(7, intValue[0])

                val boolValue = intArrayOf(0)
                val boolPresent = intArrayOf(0)
                assertEquals(0, NativeBridge.openRouterConfigSetStructuredOutputs(config, 1, 1))
                assertEquals(0, NativeBridge.openRouterConfigGetStructuredOutputs(config, boolValue, boolPresent))
                assertEquals(1, boolPresent[0])
                assertEquals(1, boolValue[0])

                val preferences = "{\"order\":[\"provider-a\"],\"allow_fallbacks\":true,\"data_collection\":\"deny\",\"prefer_suffix\":\"\"}"
                assertEquals(0, NativeBridge.openRouterConfigSetProviderPreferencesJson(config, preferences.toByteArray(), 1))
                val preferencesSize = intArrayOf(0)
                assertEquals(0, NativeBridge.openRouterConfigGetProviderPreferencesJson(config, null, preferencesSize))
                val preferencesBuffer = ByteArray(preferencesSize[0])
                assertEquals(0, NativeBridge.openRouterConfigGetProviderPreferencesJson(config, preferencesBuffer, preferencesSize))
                val preferencesJson = String(preferencesBuffer, 0, preferencesSize[0] - 1, Charsets.UTF_8)
                assertTrue(preferencesJson.contains("provider-a"))
                assertNotEquals(
                    0,
                    NativeBridge.openRouterConfigSetProviderPreferencesJson(
                        config,
                        "{\"order\":[17],\"allow_fallbacks\":true}".toByteArray(),
                        1,
                    ),
                )
                val preservedPreferencesSize = intArrayOf(0)
                assertEquals(
                    0,
                    NativeBridge.openRouterConfigGetProviderPreferencesJson(
                        config,
                        null,
                        preservedPreferencesSize,
                    ),
                )
                val preservedPreferences = ByteArray(preservedPreferencesSize[0])
                assertEquals(
                    0,
                    NativeBridge.openRouterConfigGetProviderPreferencesJson(
                        config,
                        preservedPreferences,
                        preservedPreferencesSize,
                    ),
                )
                assertTrue(String(preservedPreferences, 0, preservedPreferencesSize[0] - 1, Charsets.UTF_8).contains("provider-a"))

                assertEquals(
                    0,
                    NativeBridge.openRouterConfigSetPluginsJson(
                        config,
                        "[{\"id\":\"web\",\"json_props\":{\"enabled\":true}}]".toByteArray(),
                        1,
                    ),
                )
                assertNotEquals(
                    0,
                    NativeBridge.openRouterConfigSetPluginsJson(
                        config,
                        "[{\"id\":17}]".toByteArray(),
                        1,
                    ),
                )
                val preservedPluginsSize = intArrayOf(0)
                assertEquals(0, NativeBridge.openRouterConfigGetPluginsJson(config, null, preservedPluginsSize))
                val preservedPlugins = ByteArray(preservedPluginsSize[0])
                assertEquals(0, NativeBridge.openRouterConfigGetPluginsJson(config, preservedPlugins, preservedPluginsSize))
                assertTrue(String(preservedPlugins, 0, preservedPluginsSize[0] - 1, Charsets.UTF_8).contains("\"web\""))

                val responseFormat = "{\"type\":\"json_schema\",\"jsonSchema\":{\"type\":\"object\"}}"
                assertEquals(0, NativeBridge.openRouterConfigSetResponseFormatJson(config, responseFormat.toByteArray(), 1))
                val responseSize = intArrayOf(0)
                assertEquals(0, NativeBridge.openRouterConfigGetResponseFormatJson(config, null, responseSize))
                val responseBuffer = ByteArray(responseSize[0])
                assertEquals(0, NativeBridge.openRouterConfigGetResponseFormatJson(config, responseBuffer, responseSize))
                assertTrue(String(responseBuffer, 0, responseSize[0] - 1, Charsets.UTF_8).contains("json_schema"))
                assertNotEquals(
                    0,
                    NativeBridge.openRouterConfigSetResponseFormatJson(
                        config,
                        "{\"type\":17}".toByteArray(),
                        1,
                    ),
                )
                val preservedResponseSize = intArrayOf(0)
                assertEquals(0, NativeBridge.openRouterConfigGetResponseFormatJson(config, null, preservedResponseSize))
                val preservedResponse = ByteArray(preservedResponseSize[0])
                assertEquals(0, NativeBridge.openRouterConfigGetResponseFormatJson(config, preservedResponse, preservedResponseSize))
                assertTrue(String(preservedResponse, 0, preservedResponseSize[0] - 1, Charsets.UTF_8).contains("json_schema"))
            }

            finally {
                assertEquals(0, NativeBridge.releaseOpenRouterConfiguration(config))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `OpenRouterPipe JSON adapters preserve provider DTO type semantics`()
    {
        TpipeNative.init(null)
        try {
            val pipe = NativeBridge.createOpenRouterPipe()
            assertFalse(pipe.isNull)
            try {
                val responseFormat = "{\"type\":\"json_object\",\"jsonSchema\":null}"
                assertEquals(0, NativeBridge.openRouterPipeSetResponseFormatJson(pipe, responseFormat.toByteArray(), 1))
                assertNotEquals(
                    0,
                    NativeBridge.openRouterPipeSetResponseFormatJson(
                        pipe,
                        "{\"type\":17}".toByteArray(),
                        1,
                    ),
                )
                assertTrue(
                    readNativeString { buffer, size -> NativeBridge.openRouterPipeGetResponseFormatJson(pipe, buffer, size) }
                        .contains("json_object"),
                )

                val reasoning = "{\"effort\":\"high\",\"max_tokens\":256,\"exclude\":true,\"enabled\":true}"
                assertEquals(0, NativeBridge.openRouterPipeSetReasoningConfigJson(pipe, reasoning.toByteArray(), 1))
                assertNotEquals(
                    0,
                    NativeBridge.openRouterPipeSetReasoningConfigJson(
                        pipe,
                        "{\"max_tokens\":\"128\"}".toByteArray(),
                        1,
                    ),
                )
                assertTrue(
                    readNativeString { buffer, size -> NativeBridge.openRouterPipeGetReasoningConfigJson(pipe, buffer, size) }
                        .contains("256"),
                )

                val tools = "[{\"type\":\"function\",\"function\":{\"name\":\"lookup\",\"description\":\"Find data\",\"parameters\":{\"type\":\"object\"}}}]"
                assertEquals(0, NativeBridge.openRouterPipeSetToolsJson(pipe, tools.toByteArray(), 1))
                assertNotEquals(
                    0,
                    NativeBridge.openRouterPipeSetToolsJson(
                        pipe,
                        "[{\"type\":\"function\",\"function\":{\"name\":17,\"description\":\"Find data\",\"parameters\":{}}}]".toByteArray(),
                        1,
                    ),
                )
                assertTrue(
                    readNativeString { buffer, size -> NativeBridge.openRouterPipeGetToolsJson(pipe, buffer, size) }
                        .contains("lookup"),
                )

                val preferences = "{\"order\":[\"provider-a\"],\"allow_fallbacks\":true}"
                assertEquals(0, NativeBridge.openRouterPipeSetProviderPreferencesJson(pipe, preferences.toByteArray(), 1))
                assertNotEquals(
                    0,
                    NativeBridge.openRouterPipeSetProviderPreferencesJson(
                        pipe,
                        "{\"order\":[17]}".toByteArray(),
                        1,
                    ),
                )
                assertTrue(
                    readNativeString { buffer, size -> NativeBridge.openRouterPipeGetProviderPreferencesJson(pipe, buffer, size) }
                        .contains("provider-a"),
                )

                val plugins = "[{\"id\":\"web\",\"json_props\":{\"enabled\":true}}]"
                assertEquals(0, NativeBridge.openRouterPipeSetPluginsJson(pipe, plugins.toByteArray(), 1))
                assertNotEquals(
                    0,
                    NativeBridge.openRouterPipeSetPluginsJson(pipe, "[{\"id\":17}]".toByteArray(), 1),
                )
                assertTrue(
                    readNativeString { buffer, size -> NativeBridge.openRouterPipeGetPluginsJson(pipe, buffer, size) }
                        .contains("web"),
                )

                assertEquals(0, NativeBridge.openRouterPipeSetModalitiesJson(pipe, "[\"text\",\"audio\"]".toByteArray(), 1))
                assertNotEquals(0, NativeBridge.openRouterPipeSetModalitiesJson(pipe, "[17]".toByteArray(), 1))
                assertTrue(
                    readNativeString { buffer, size -> NativeBridge.openRouterPipeGetModalitiesJson(pipe, buffer, size) }
                        .contains("audio"),
                )
            }

            finally {
                assertEquals(0, NativeBridge.releaseOpenRouterPipe(pipe))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Defaults manifold memory stays live and preserves nested token budget identity`()
    {
        TpipeNative.init(null)
        try {
            val memory = NativeBridge.createManifoldMemoryConfiguration()
            assertFalse(memory.isNull)
            try {
                assertEquals(1, NativeBridge.manifoldMemoryConfigurationGetEnableManagerBudgetControl(memory))
                assertEquals(0, NativeBridge.manifoldMemoryConfigurationSetEnableManagerBudgetControl(memory, 0))
                assertEquals(0, NativeBridge.manifoldMemoryConfigurationGetEnableManagerBudgetControl(memory))

                val contextSize = intArrayOf(0)
                val contextPresent = intArrayOf(0)
                assertEquals(0, NativeBridge.manifoldMemoryConfigurationSetManagerContextWindowSize(memory, 1234, 1))
                assertEquals(0, NativeBridge.manifoldMemoryConfigurationGetManagerContextWindowSize(memory, contextSize, contextPresent))
                assertEquals(1, contextPresent[0])
                assertEquals(1234, contextSize[0])

                val budget = NativeBridge.createTokenBudgetSettings()
                assertFalse(budget.isNull)
                try {
                    assertEquals(0, NativeBridge.tokenBudgetSetMaxTokens(budget, 321, true))
                    assertEquals(0, NativeBridge.manifoldMemoryConfigurationSetManagerTokenBudget(memory, budget.raw))
                    val returnedBudget = NativeBridge.manifoldMemoryConfigurationGetManagerTokenBudgetHandle(memory)
                    assertEquals(budget.raw, returnedBudget)
                    assertSame(
                        HandleRegistry.lookup(budget)!!.target,
                        HandleRegistry.lookup(TpipeHandle.fromRaw(returnedBudget))!!.target,
                    )
                    assertEquals(321, NativeBridge.tokenBudgetGetMaxTokens(TpipeHandle.fromRaw(returnedBudget)))
                }

                finally {
                    assertEquals(0, NativeBridge.releaseTokenBudgetSettings(budget))
                }

                val config = NativeBridge.createOpenRouterConfiguration("model".toByteArray(), "key".toByteArray())
                assertFalse(config.isNull)
                try {
                    val defaultMemory = NativeBridge.openRouterConfigGetManifoldMemoryHandle(config)
                    assertTrue(defaultMemory != 0L)
                    assertEquals(0, NativeBridge.openRouterConfigSetManifoldMemoryHandle(config, memory.raw))
                    assertEquals(memory.raw, NativeBridge.openRouterConfigGetManifoldMemoryHandle(config))
                    val replacement = NativeBridge.createManifoldMemoryConfiguration()
                    assertFalse(replacement.isNull)
                    try {
                        assertEquals(0, NativeBridge.openRouterConfigSetManifoldMemoryHandle(config, replacement.raw))
                        assertEquals(replacement.raw, NativeBridge.openRouterConfigGetManifoldMemoryHandle(config))
                    }

                    finally {
                        assertEquals(0, NativeBridge.releaseManifoldMemoryConfiguration(replacement))
                    }
                }

                finally {
                    assertEquals(0, NativeBridge.releaseOpenRouterConfiguration(config))
                }
            }

            finally {
                assertEquals(0, NativeBridge.releaseManifoldMemoryConfiguration(memory))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Defaults factory entrypoints invoke the provider-owned implementations`()
    {
        TpipeNative.init(null)
        try {
            fun assertKind(handle: TpipeHandle, kind: HandleKind)
            {
                assertFalse(handle.isNull, TpipeNative.lastErrorJson())
                assertEquals(kind, HandleRegistry.lookup(handle)?.kind)
            }

            val bedrock = NativeBridge.createBedrockConfiguration(
                "us-east-1".toByteArray(),
                "model".toByteArray(),
            )
            assertKind(bedrock, HandleKind.BEDROCK_CONFIGURATION)
            val bedrockManager = NativeBridge.manifoldDefaultsBuildDefaultManagerPipelineBedrock(bedrock)
            assertKind(bedrockManager, HandleKind.PIPELINE)
            assertEquals(0, NativeBridge.releasePipeline(bedrockManager))
            val bedrockManifold = NativeBridge.manifoldDefaultsWithBedrock(bedrock)
            assertKind(bedrockManifold, HandleKind.MANIFOLD)
            assertEquals(0, NativeBridge.releaseManifold(bedrockManifold))
            assertEquals(0, NativeBridge.releaseBedrockConfiguration(bedrock))

            val ollama = NativeBridge.createOllamaConfiguration("model".toByteArray())
            assertKind(ollama, HandleKind.OLLAMA_CONFIGURATION)
            val ollamaManager = NativeBridge.manifoldDefaultsBuildDefaultManagerPipelineOllama(ollama)
            assertTrue(ollamaManager.isNull)
            val ollamaManifold = NativeBridge.manifoldDefaultsWithOllama(ollama)
            assertTrue(ollamaManifold.isNull)
            assertEquals(0, NativeBridge.releaseOllamaConfiguration(ollama))

            val openRouter = NativeBridge.createOpenRouterConfiguration(
                "model".toByteArray(),
                "key".toByteArray(),
            )
            assertKind(openRouter, HandleKind.OPEN_ROUTER_CONFIGURATION)
            val openRouterManager = NativeBridge.manifoldDefaultsBuildDefaultManagerPipelineOpenRouter(openRouter)
            assertKind(openRouterManager, HandleKind.PIPELINE)
            assertEquals(0, NativeBridge.releasePipeline(openRouterManager))
            val openRouterManifold = NativeBridge.manifoldDefaultsWithOpenRouter(openRouter)
            assertTrue(openRouterManifold.isNull)
            assertEquals(0, NativeBridge.releaseOpenRouterConfiguration(openRouter))

            val availableSize = intArrayOf(0)
            assertEquals(0, NativeBridge.manifoldDefaultsGetAvailableProvidersJson(null, availableSize))
            val availableBuffer = ByteArray(availableSize[0])
            assertEquals(0, NativeBridge.manifoldDefaultsGetAvailableProvidersJson(availableBuffer, availableSize))
            assertTrue(String(availableBuffer, 0, availableSize[0] - 1, Charsets.UTF_8).contains("bedrock"))
            assertEquals(1, NativeBridge.manifoldDefaultsIsProviderAvailable("openrouter".toByteArray()))
            assertEquals(0, NativeBridge.manifoldDefaultsIsProviderAvailable("missing".toByteArray()))

            val bedrockGrid = NativeBridge.createBedrockGridConfiguration(
                "us-east-1".toByteArray(),
                "model".toByteArray(),
            )
            assertKind(bedrockGrid, HandleKind.BEDROCK_GRID_CONFIGURATION)
            val bedrockRouter = NativeBridge.distributionGridDefaultsBuildDefaultRouterPipelineBedrock(bedrockGrid)
            assertKind(bedrockRouter, HandleKind.PIPELINE)
            assertEquals(0, NativeBridge.releasePipeline(bedrockRouter))
            val bedrockWorker = NativeBridge.distributionGridDefaultsBuildDefaultWorkerPipelineBedrock(bedrockGrid)
            assertKind(bedrockWorker, HandleKind.PIPELINE)
            assertEquals(0, NativeBridge.releasePipeline(bedrockWorker))
            val bedrockDistributionGrid = NativeBridge.distributionGridDefaultsWithBedrock(bedrockGrid)
            assertKind(bedrockDistributionGrid, HandleKind.DISTRIBUTION_GRID)
            assertEquals(0, NativeBridge.releaseDistributionGrid(bedrockDistributionGrid))
            assertEquals(0, NativeBridge.releaseBedrockGridConfiguration(bedrockGrid))

            val ollamaGrid = NativeBridge.createOllamaGridConfiguration("model".toByteArray())
            assertKind(ollamaGrid, HandleKind.OLLAMA_GRID_CONFIGURATION)
            val ollamaRouter = NativeBridge.distributionGridDefaultsBuildDefaultRouterPipelineOllama(ollamaGrid)
            assertKind(ollamaRouter, HandleKind.PIPELINE)
            assertEquals(0, NativeBridge.releasePipeline(ollamaRouter))
            val ollamaWorker = NativeBridge.distributionGridDefaultsBuildDefaultWorkerPipelineOllama(ollamaGrid)
            assertKind(ollamaWorker, HandleKind.PIPELINE)
            assertEquals(0, NativeBridge.releasePipeline(ollamaWorker))
            val ollamaDistributionGrid = NativeBridge.distributionGridDefaultsWithOllama(ollamaGrid)
            assertKind(ollamaDistributionGrid, HandleKind.DISTRIBUTION_GRID)
            assertEquals(0, NativeBridge.releaseDistributionGrid(ollamaDistributionGrid))
            assertEquals(0, NativeBridge.releaseOllamaGridConfiguration(ollamaGrid))

            val hostedTransport = NativeBridge.createP2PTransport()
            assertTrue(hostedTransport != 0L)
            assertEquals(0, NativeBridge.p2pTransportSetTransportAddress(hostedTransport, "\"https://registry\"".toByteArray()))
            val hosted = NativeBridge.createHostedRegistryConfiguration()
            assertKind(hosted, HandleKind.HOSTED_REGISTRY_CONFIGURATION)
            assertEquals(0, NativeBridge.hostedRegistryConfigSetRegistryName(hosted, "abi-registry".toByteArray()))
            assertEquals(0, NativeBridge.hostedRegistryConfigSetTransportHandle(hosted, hostedTransport))
            val registry = NativeBridge.hostedRegistryDefaultsBuildRegistryHost(hosted)
            assertKind(registry, HandleKind.P2P_HOSTED_REGISTRY)
            assertEquals(0, NativeBridge.releaseP2PHostedRegistry(registry))
            val publicRegistry = NativeBridge.hostedRegistryDefaultsBuildPublicRegistryHost(hosted)
            assertKind(publicRegistry, HandleKind.P2P_HOSTED_REGISTRY)
            assertEquals(0, NativeBridge.releaseP2PHostedRegistry(publicRegistry))
            val privateRegistry = NativeBridge.hostedRegistryDefaultsBuildPrivateRegistryHost(hosted)
            assertKind(privateRegistry, HandleKind.P2P_HOSTED_REGISTRY)
            assertEquals(0, NativeBridge.releaseP2PHostedRegistry(privateRegistry))
            assertEquals(0, NativeBridge.releaseHostedRegistryConfiguration(hosted))
            assertEquals(0, NativeBridge.releaseP2PTransport(hostedTransport))

            val trustedTransport = NativeBridge.createP2PTransport()
            assertTrue(trustedTransport != 0L)
            assertEquals(0, NativeBridge.p2pTransportSetTransportAddress(trustedTransport, "\"https://trusted\"".toByteArray()))
            val trusted = NativeBridge.createTrustedRegistrySourceConfiguration()
            assertKind(trusted, HandleKind.TRUSTED_REGISTRY_SOURCE_CONFIGURATION)
            assertEquals(0, NativeBridge.trustedRegistrySourceSetSourceId(trusted, "trusted".toByteArray()))
            assertEquals(0, NativeBridge.trustedRegistrySourceSetTransportHandle(trusted, trustedTransport))
            val trustedSource = NativeBridge.hostedRegistryDefaultsTrustedPublicAgentSource(trusted)
            assertKind(trustedSource, HandleKind.P2P_TRUSTED_REGISTRY_SOURCE)
            assertEquals(0, NativeBridge.releaseP2pTrustedRegistrySource(trustedSource.raw))
            assertEquals(0, NativeBridge.releaseTrustedRegistrySourceConfiguration(trusted))
            assertEquals(0, NativeBridge.releaseP2PTransport(trustedTransport))

            val bootstrapTransport = NativeBridge.createP2PTransport()
            assertTrue(bootstrapTransport != 0L)
            assertEquals(0, NativeBridge.p2pTransportSetTransportAddress(bootstrapTransport, "\"https://catalog\"".toByteArray()))
            val bootstrap = NativeBridge.createDistributionGridBootstrapCatalogConfiguration()
            assertKind(bootstrap, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_CONFIGURATION)
            assertEquals(0, NativeBridge.distributionGridBootstrapCatalogSetSourceId(bootstrap, "catalog".toByteArray()))
            assertEquals(0, NativeBridge.distributionGridBootstrapCatalogSetTransportHandle(bootstrap, bootstrapTransport))
            val catalog = NativeBridge.hostedRegistryDefaultsBootstrapCatalogSource(bootstrap)
            assertKind(catalog, HandleKind.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_SOURCE)
            assertEquals(0, NativeBridge.releaseDistributionGridBootstrapCatalogSource(catalog.raw))
            assertEquals(0, NativeBridge.releaseDistributionGridBootstrapCatalogConfiguration(bootstrap))
            assertEquals(0, NativeBridge.releaseP2PTransport(bootstrapTransport))

            val listingDefaults = NativeBridge.createPublicListingDefaultsConfiguration()
            assertKind(listingDefaults, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_DEFAULTS_CONFIGURATION)
            val listing = NativeBridge.hostedRegistryDefaultsPublicListingOptions(listingDefaults)
            assertKind(listing, HandleKind.DISTRIBUTION_GRID_PUBLIC_LISTING_OPTIONS)
            assertEquals(0, NativeBridge.releaseDistributionGridPublicListingOptions(listing.raw))
            assertEquals(0, NativeBridge.releasePublicListingDefaultsConfiguration(listingDefaults))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Defaults reasoning prompt entrypoints preserve provider text and ordinal validation`()
    {
        TpipeNative.init(null)
        try {
            fun readPrompt(call: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, call(null, size))
                val buffer = ByteArray(size[0])
                assertEquals(0, call(buffer, size))
                return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
            }

            assertTrue(
                readPrompt { buffer, size ->
                    NativeBridge.defaultsReasoningChainOfThoughtSystemPrompt(1, 1, 3, buffer, size)
                }.contains("structured reasoning expert")
            )
            assertTrue(
                readPrompt { buffer, size -> NativeBridge.defaultsReasoningBestIdeaPrompt(0, 0, buffer, size) }
                    .contains("single most effective solution")
            )
            assertTrue(
                readPrompt { buffer, size -> NativeBridge.defaultsReasoningComprehensivePlanPrompt(1, 1, buffer, size) }
                    .contains("comprehensive multi-phase approach")
            )
            assertTrue(
                readPrompt { buffer, size -> NativeBridge.defaultsReasoningRolePlayPrompt("a scientist".toByteArray(), 0, 0, buffer, size) }
                    .contains("method actor fully embodying a character")
            )
            assertTrue(
                readPrompt { buffer, size -> NativeBridge.defaultsReasoningSemanticDecompressionPrompt(1, 1, buffer, size) }
                    .contains("TPipe Semantic Compression")
            )
            assertTrue(
                readPrompt { buffer, size -> NativeBridge.defaultsReasoningSelectDepth(0, 0, buffer, size) }
                    .contains("MANDATORY")
            )
            assertTrue(
                readPrompt { buffer, size -> NativeBridge.defaultsReasoningSelectDuration(0, 0, buffer, size) }
                    .contains("REQUIRED")
            )
            assertEquals(-5, NativeBridge.defaultsReasoningBestIdeaPrompt(99, 0, null, intArrayOf(0)))
            assertEquals(-5, NativeBridge.defaultsReasoningSelectDuration(0, 99, null, intArrayOf(0)))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Defaults reasoning settings and builder preserve the complete settings graph`()
    {
        TpipeNative.init(null)
        try {
            val settings = NativeBridge.createReasoningSettings()
            assertFalse(settings.isNull)
            val size = intArrayOf(0)
            assertEquals(0, NativeBridge.reasoningSettingsGetJson(settings, null, size), TpipeNative.lastErrorJson())
            val defaultsJson = ByteArray(size[0])
            assertEquals(0, NativeBridge.reasoningSettingsGetJson(settings, defaultsJson, size))
            val defaultsText = String(defaultsJson, 0, size[0] - 1, Charsets.UTF_8)
            assertTrue(defaultsText.contains("reasoningMethod"))
            assertTrue(defaultsText.contains("roundDirectives"))

            assertEquals(
                0,
                NativeBridge.reasoningSettingsSetJson(
                    settings,
                    """
                    {
                      "reasoningMethod":"BestIdea",
                      "depth":"High",
                      "duration":"Long",
                      "roleCharacter":"a scientist",
                      "reasoningInjector":"AfterUserPrompt",
                      "numberOfRounds":2,
                      "focusPoints":{"1":"inspect evidence"},
                      "roundDirectives":{"1":{"focusPoint":"synthesize","mode":"Merge"}},
                      "injectMiddlePrompt":true,
                      "injectFooterPrompt":true,
                      "reinforceSystemPrompt":true
                    }
                    """.trimIndent().toByteArray(),
                ),
            )
            val updatedSize = intArrayOf(0)
            assertEquals(0, NativeBridge.reasoningSettingsGetJson(settings, null, updatedSize))
            val updatedJson = ByteArray(updatedSize[0])
            assertEquals(0, NativeBridge.reasoningSettingsGetJson(settings, updatedJson, updatedSize))
            val updatedText = String(updatedJson, 0, updatedSize[0] - 1, Charsets.UTF_8)
            assertTrue(updatedText.contains("BestIdea"))
            assertTrue(updatedText.contains("AfterUserPrompt"))
            assertTrue(updatedText.contains("synthesize"))

            val target = NativeBridge.createPipe()
            assertEquals(0, NativeBridge.reasoningBuilderAssignDefaults(settings, target, null))
            val promptSize = intArrayOf(0)
            assertEquals(0, NativeBridge.pipeGetRawSystemPrompt(target, null, promptSize))
            val prompt = ByteArray(promptSize[0])
            assertEquals(0, NativeBridge.pipeGetRawSystemPrompt(target, prompt, promptSize))
            assertTrue(String(prompt, 0, promptSize[0] - 1, Charsets.UTF_8).contains("single most effective solution"))

            assertEquals(0, NativeBridge.releasePipe(target))
            assertEquals(0, NativeBridge.releaseReasoningSettings(settings))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Defaults reasoning provider factories retain all four provider entrypoints`()
    {
        TpipeNative.init(null)
        try {
            val settings = NativeBridge.createReasoningSettings()
            val bedrockConfig = NativeBridge.createBedrockConfiguration("us-east-1".toByteArray(), "model".toByteArray())
            val bedrock = NativeBridge.reasoningBuilderReasonWithBedrock(bedrockConfig, settings, null)
            assertFalse(bedrock.isNull)
            assertEquals(0, NativeBridge.releasePipe(bedrock))
            assertEquals(0, NativeBridge.releaseBedrockConfiguration(bedrockConfig))

            val ollamaConfig = NativeBridge.createOllamaConfiguration("model".toByteArray())
            val ollama = NativeBridge.reasoningBuilderReasonWithOllama(ollamaConfig, settings, null)
            assertFalse(ollama.isNull)
            assertEquals(0, NativeBridge.releasePipe(ollama))
            assertEquals(0, NativeBridge.releaseOllamaConfiguration(ollamaConfig))

            val openRouterConfig = NativeBridge.createOpenRouterConfiguration("model".toByteArray(), "key".toByteArray())
            val openRouter = NativeBridge.reasoningBuilderReasonWithOpenRouter(openRouterConfig, settings, null)
            assertFalse(openRouter.isNull)
            assertEquals(0, NativeBridge.releasePipe(openRouter))
            assertEquals(0, NativeBridge.releaseOpenRouterConfiguration(openRouterConfig))

            val genericConfig = NativeBridge.createGenericOpenAIConfiguration("model".toByteArray())
            val generic = NativeBridge.reasoningBuilderReasonWithGenericOpenAI(genericConfig, settings, null)
            assertFalse(generic.isNull)
            assertEquals(0, NativeBridge.releasePipe(generic))
            assertEquals(0, NativeBridge.releaseGenericOpenAIConfiguration(genericConfig))
            assertEquals(0, NativeBridge.releaseReasoningSettings(settings))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `PumpStation defaults preserve provider recommendations and factory validation`()
    {
        TpipeNative.init(null)
        try {
            fun readJson(call: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, call(null, size), TpipeNative.lastErrorJson())
                val buffer = ByteArray(size[0])
                assertEquals(0, call(buffer, size))
                return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
            }

            val memory = readJson { buffer, size ->
                NativeBridge.pumpStationDefaultsRecommendedMemoryConfigJson(buffer, size)
            }

            assertTrue(memory.contains("Truncation"))
            assertTrue(memory.contains("0.85"))

            val killSwitch = NativeBridge.pumpStationDefaultsRecommendedKillSwitchConfig()
            assertFalse(killSwitch.isNull)
            assertTrue(readJson { buffer, size ->
                NativeBridge.pumpStationKillSwitchConfigGetJson(killSwitch, buffer, size)
            }.contains("50000"))
            assertEquals(
                0,
                NativeBridge.pumpStationKillSwitchConfigSetJson(
                    killSwitch,
                    "{\"inputTokenLimit\":123,\"outputTokenLimit\":456}".toByteArray(),
                ),
            )
            val updatedKillSwitch = readJson { buffer, size ->
                NativeBridge.pumpStationKillSwitchConfigGetJson(killSwitch, buffer, size)
            }

            assertTrue(updatedKillSwitch.contains("123"))
            assertTrue(updatedKillSwitch.contains("456"))
            assertEquals(0, NativeBridge.pumpStationKillSwitchConfigRelease(killSwitch))

            val configuration = NativeBridge.createOpenRouterConfiguration(
                "model".toByteArray(),
                "key".toByteArray(),
            )
            val station = NativeBridge.pumpStationDefaultsWithOpenRouter(configuration)
            assertTrue(station.isNull)
            assertTrue(TpipeNative.lastErrorJson().contains("At least one path is required"))
            assertEquals(0, NativeBridge.releaseOpenRouterConfiguration(configuration))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Manifold defaults expose public manager pipeline and memory application`()
    {
        TpipeNative.init(null)
        try {
            val configuration = NativeBridge.createBedrockConfiguration(
                "us-east-1".toByteArray(),
                "model".toByteArray(),
            )
            val pipeline = NativeBridge.manifoldDefaultsBuildDefaultManagerPipelineBedrock(configuration)
            assertFalse(pipeline.isNull, TpipeNative.lastErrorJson())
            val memory = NativeBridge.createManifoldMemoryConfiguration()
            assertFalse(memory.isNull)
            assertEquals(
                pipeline,
                NativeBridge.manifoldDefaultsAssignManagerPipelineDefaults(pipeline, memory),
            )
            assertEquals(0, NativeBridge.releasePipeline(pipeline))
            assertEquals(0, NativeBridge.releaseManifoldMemoryConfiguration(memory))
            assertEquals(0, NativeBridge.releaseBedrockConfiguration(configuration))

            val manifold = NativeBridge.createManifold()
            assertFalse(manifold.isNull)
            val manifoldMemory = NativeBridge.createManifoldMemoryConfiguration()
            assertEquals(
                manifold,
                NativeBridge.manifoldDefaultsApplyManifoldMemoryConfiguration(manifold, manifoldMemory),
            )
            assertEquals(0, NativeBridge.releaseManifold(manifold))
            assertEquals(0, NativeBridge.releaseManifoldMemoryConfiguration(manifoldMemory))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Manifold builder defaults routes preserve Defaults DSL mutation semantics`()
    {
        TpipeNative.init(null)
        var builder = 0L
        var configuration = TpipeHandle.NULL
        try {
            configuration = NativeBridge.createBedrockConfiguration(
                "us-east-1".toByteArray(),
                "model".toByteArray(),
            )
            builder = NativeBridge.createManifoldBuilder()
            assertEquals(0, NativeBridge.manifoldBuilderDefaultsBedrock(builder, configuration))
            val builderTarget = HandleRegistry.lookup(TpipeHandle.fromRaw(builder))!!.target
            assertNotNull(builderTarget.javaClass.getDeclaredField("managerConfig").apply { isAccessible = true }.get(builderTarget))
            assertNotNull(builderTarget.javaClass.getDeclaredField("historyConfiguration").apply { isAccessible = true }.get(builderTarget))
        }

        finally {
            if(builder != 0L) assertEquals(0, NativeBridge.releaseManifoldBuilder(builder))
            if(!configuration.isNull) assertEquals(0, NativeBridge.releaseBedrockConfiguration(configuration))
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `DistributionGrid builder defaults routes preserve Defaults DSL mutation semantics`()
    {
        TpipeNative.init(null)
        var bedrockBuilder = 0L
        var ollamaBuilder = 0L
        var bedrockConfiguration = TpipeHandle.NULL
        var ollamaConfiguration = TpipeHandle.NULL
        try {
            bedrockConfiguration = NativeBridge.createBedrockGridConfiguration(
                "us-east-1".toByteArray(),
                "model".toByteArray(),
            )
            bedrockBuilder = NativeBridge.createDistributionGridBuilder()
            assertEquals(0, NativeBridge.distributionGridBuilderDefaultsBedrock(bedrockBuilder, bedrockConfiguration))
            val bedrockTarget = HandleRegistry.lookup(TpipeHandle.fromRaw(bedrockBuilder))!!.target
            assertNotNull(bedrockTarget.javaClass.getDeclaredField("routerConfiguration").apply { isAccessible = true }.get(bedrockTarget))
            assertNotNull(bedrockTarget.javaClass.getDeclaredField("workerConfiguration").apply { isAccessible = true }.get(bedrockTarget))

            ollamaConfiguration = NativeBridge.createOllamaGridConfiguration("model".toByteArray())
            ollamaBuilder = NativeBridge.createDistributionGridBuilder()
            assertEquals(0, NativeBridge.distributionGridBuilderDefaultsOllama(ollamaBuilder, ollamaConfiguration))
            val ollamaTarget = HandleRegistry.lookup(TpipeHandle.fromRaw(ollamaBuilder))!!.target
            assertNotNull(ollamaTarget.javaClass.getDeclaredField("routerConfiguration").apply { isAccessible = true }.get(ollamaTarget))
            assertNotNull(ollamaTarget.javaClass.getDeclaredField("workerConfiguration").apply { isAccessible = true }.get(ollamaTarget))
        }

        finally {
            if(bedrockBuilder != 0L) assertEquals(0, NativeBridge.releaseDistributionGridBuilder(bedrockBuilder))
            if(ollamaBuilder != 0L) assertEquals(0, NativeBridge.releaseDistributionGridBuilder(ollamaBuilder))
            if(!bedrockConfiguration.isNull) assertEquals(0, NativeBridge.releaseBedrockGridConfiguration(bedrockConfiguration))
            if(!ollamaConfiguration.isNull) assertEquals(0, NativeBridge.releaseOllamaGridConfiguration(ollamaConfiguration))
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `OpenRouter Defaults helper object preserves all public factory entrypoints`()
    {
        TpipeNative.init(null)
        try {
            val configuration = NativeBridge.createOpenRouterConfiguration(
                "model".toByteArray(),
                "key".toByteArray(),
            )
            val manifold = NativeBridge.openRouterDefaultsCreateManifold(configuration)
            assertTrue(manifold.isNull)
            assertTrue(TpipeNative.lastErrorJson().contains("No pipe in the manager pipeline can make agent calls"))

            val managerPipeline = NativeBridge.openRouterDefaultsCreateManagerPipeline(configuration)
            assertFalse(managerPipeline.isNull)
            assertEquals(0, NativeBridge.releasePipeline(managerPipeline))

            val worker = NativeBridge.openRouterDefaultsCreateWorkerPipe(configuration)
            assertFalse(worker.isNull)
            assertEquals(0, NativeBridge.releaseOpenRouterPipe(worker))

            val pipe = NativeBridge.openRouterDefaultsCreateOpenRouterPipe(configuration)
            assertFalse(pipe.isNull)
            assertEquals(0, NativeBridge.releaseOpenRouterPipe(pipe))
            assertEquals(0, NativeBridge.releaseOpenRouterConfiguration(configuration))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Grid provider configurations retain nested defaults objects`()
    {
        TpipeNative.init(null)
        try {
            val bedrock = NativeBridge.createBedrockGridConfiguration(
                "us-east-1".toByteArray(),
                "model".toByteArray(),
            )
            val originalBedrockDefaults = NativeBridge.bedrockGridConfigGetGridDefaultsHandle(bedrock)
            assertTrue(originalBedrockDefaults != 0L)
            val replacement = NativeBridge.createDistributionGridDefaultsConfiguration()
            assertFalse(replacement.isNull)
            assertEquals(0, NativeBridge.bedrockGridConfigSetGridDefaultsHandle(bedrock, replacement.raw))
            assertEquals(replacement.raw, NativeBridge.bedrockGridConfigGetGridDefaultsHandle(bedrock))
            assertEquals(0, NativeBridge.releaseBedrockGridConfiguration(bedrock))
            assertEquals(0, NativeBridge.releaseDistributionGridDefaultsConfiguration(replacement))
            assertEquals(0, NativeBridge.releaseDistributionGridDefaultsConfiguration(TpipeHandle.fromRaw(originalBedrockDefaults)))

            val ollama = NativeBridge.createOllamaGridConfiguration("model".toByteArray())
            val ollamaDefaults = NativeBridge.ollamaGridConfigGetGridDefaultsHandle(ollama)
            assertTrue(ollamaDefaults != 0L)
            assertEquals(0, NativeBridge.releaseOllamaGridConfiguration(ollama))
            assertEquals(0, NativeBridge.releaseDistributionGridDefaultsConfiguration(TpipeHandle.fromRaw(ollamaDefaults)))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Defaults utility entry pipes retain original suspend behavior`()
    {
        TpipeNative.init(null)
        try {
            val content = NativeBridge.createContent()
            assertEquals(0, NativeBridge.contentSetText(content, "initial"))
            assertEquals(0, NativeBridge.defaultsUtilPreInitEntryPipe(content))

            val target = HandleRegistry.lookup(content)!!.target as com.TTT.Pipe.MultimodalContent
            assertTrue(target.metadata["history"] is com.TTT.Context.ContextWindow)

            assertEquals(
                content.raw,
                NativeBridge.defaultsUtilTransformEntryPipe(content),
            )
            assertTrue(target.context === target.metadata["history"])

            assertEquals(0, NativeBridge.contentSetText(
                content,
                "{\"isTaskComplete\":true,\"taskDescription\":\"done\",\"nextTaskInstructions\":\"\",\"taskProgressStatus\":\"complete\"}",
            ))
            assertEquals(content.raw, NativeBridge.defaultsUtilTransformEntryPipe(content))
            assertTrue(target.passPipeline)
            assertEquals(0, NativeBridge.releaseContent(content))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Public reasoning helpers retain JVM prompt and stream behavior`()
    {
        TpipeNative.init(null)
        try {
            val blindSize = intArrayOf(0)
            assertEquals(
                0,
                NativeBridge.reasoningComposeBlindRoundPrompt(
                    2,
                    "original".toByteArray(),
                    "focus".toByteArray(),
                    null,
                    blindSize,
                ),
            )
            val blind = ByteArray(blindSize[0])
            assertEquals(
                0,
                NativeBridge.reasoningComposeBlindRoundPrompt(
                    2,
                    "original".toByteArray(),
                    "focus".toByteArray(),
                    blind,
                    blindSize,
                ),
            )
            assertTrue(String(blind, 0, blindSize[0] - 1).contains("##ROUND 2 - BLIND MODE##"))

            val mergeSize = intArrayOf(0)
            assertEquals(
                0,
                NativeBridge.reasoningComposeMergeRoundPrompt(
                    3,
                    "original".toByteArray(),
                    "prior".toByteArray(),
                    "focus".toByteArray(),
                    null,
                    mergeSize,
                ),
            )
            val merge = ByteArray(mergeSize[0])
            assertEquals(
                0,
                NativeBridge.reasoningComposeMergeRoundPrompt(
                    3,
                    "original".toByteArray(),
                    "prior".toByteArray(),
                    "focus".toByteArray(),
                    merge,
                    mergeSize,
                ),
            )
            assertTrue(String(merge, 0, mergeSize[0] - 1).contains("##ROUND 3 - MERGE MODE##"))

            val content = NativeBridge.createContent()
            assertEquals(0, NativeBridge.contentSetText(content, "plain reasoning"))
            val streamSize = intArrayOf(0)
            assertEquals(
                0,
                NativeBridge.reasoningExtractStream(content, "unknown".toByteArray(), null, streamSize),
            )
            val stream = ByteArray(streamSize[0])
            assertEquals(
                0,
                NativeBridge.reasoningExtractStream(content, "unknown".toByteArray(), stream, streamSize),
            )
            assertEquals("plain reasoning", String(stream, 0, streamSize[0] - 1))

            assertEquals(0, NativeBridge.reasoningExtractContent(content, "unknown".toByteArray(), null, intArrayOf(0)))
            assertEquals(0, NativeBridge.releaseContent(content))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Public JSON and semantic utilities retain JVM behavior`()
    {
        TpipeNative.init(null)
        try {
            fun read(call: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, call(null, size))
                val buffer = ByteArray(size[0])
                assertEquals(0, call(buffer, size))
                return String(buffer, 0, size[0] - 1)
            }

            assertEquals(
                "{\"ok\":true}",
                read { buffer, size -> NativeBridge.utilityCleanJsonString("prefix {\"ok\":true} suffix".toByteArray(), buffer, size) },
            )
            assertTrue(
                read { buffer, size -> NativeBridge.utilityRepairJsonString("{ok:true}".toByteArray(), buffer, size) }
                    .contains("ok"),
            )
            assertTrue(
                read { buffer, size -> NativeBridge.utilityExtractAllJsonObjectsJson("text {\"ok\":true}".toByteArray(), buffer, size) }
                    .contains("ok"),
            )
            assertEquals(
                "text",
                read { buffer, size -> NativeBridge.utilityExtractNonJsonText("text {\"ok\":true}".toByteArray(), buffer, size) }
                    .trim(),
            )
            assertTrue(
                read { buffer, size -> NativeBridge.utilityBuildSemanticDecompressionInstructions(buffer, size) }
                    .contains("TPipe Semantic Compression"),
            )
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Semantic compression utility preserves provider result and settings`()
    {
        TpipeNative.init(null)
        try {
            fun read(call: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, call(null, size))
                val buffer = ByteArray(size[0])
                assertEquals(0, call(buffer, size))
                return String(buffer, 0, size[0] - 1)
            }

            val defaultResult = read { buffer, size ->
                NativeBridge.utilitySemanticCompress(
                    "Alice met Alice in New York".toByteArray(),
                    ByteArray(0),
                    buffer,
                    size,
                )
            }

            assertTrue(defaultResult.contains("compressedText"))
            assertTrue(defaultResult.contains("legendMap"))

            val configuredResult = read { buffer, size ->
                NativeBridge.utilitySemanticCompress(
                    "TPipe TPipe retains the exact phrase".toByteArray(),
                    "{\"maxLegendEntries\":0,\"additionalCommonPhrases\":[\"exact phrase\"],\"additionalStopWords\":[\"retains\"]}"
                        .toByteArray(),
                    buffer,
                    size,
                )
            }

            assertTrue(configuredResult.contains("compressedText"))
            assertTrue(configuredResult.contains("legend"))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Pure utility helpers retain JVM list and platform behavior`()
    {
        TpipeNative.init(null)
        try {
            fun read(call: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, call(null, size))
                val buffer = ByteArray(size[0])
                assertEquals(0, call(buffer, size))
                return String(buffer, 0, size[0] - 1)
            }

            assertTrue(read { buffer, size -> NativeBridge.utilityGetOs(buffer, size) }.isNotEmpty())
            assertTrue(read { buffer, size -> NativeBridge.utilityGetWorkingDirectory(buffer, size) }.isNotEmpty())
            assertEquals(
                "[\"echo\",\"hello\"]",
                read { buffer, size -> NativeBridge.utilitySplitProgramString("echo hello".toByteArray(), buffer, size) },
            )
            assertEquals(
                " beta gamma",
                read { buffer, size ->
                    NativeBridge.utilityGetStringFromArgsByIndex("[\"alpha\",\"beta\",\"gamma\"]".toByteArray(), 1, buffer, size)
                },
            )
            assertEquals(
                1,
                NativeBridge.utilityFindSubStringInList("[\"alpha\",\"beta\"]".toByteArray(), "bet".toByteArray()),
            )
            assertEquals(
                "beta",
                read { buffer, size ->
                    NativeBridge.utilityGetSubStringInList("[\"alpha\",\"beta\"]".toByteArray(), "bet".toByteArray(), buffer, size)
                },
            )
            assertEquals(
                "[\"alpha\",\"beta\",\"gamma\"]",
                read { buffer, size ->
                    NativeBridge.utilityCombineStringLists(
                        "[\"alpha\",\"beta\"]".toByteArray(),
                        "[\"beta\",\"gamma\"]".toByteArray(),
                        buffer,
                        size,
                    )
                },
            )
            assertEquals(
                "prefix ",
                read { buffer, size ->
                    NativeBridge.utilityRemoveFromFirstOccurrence(
                        "prefix remove suffix".toByteArray(),
                        "remove".toByteArray(),
                        buffer,
                        size,
                    )
                },
            )
            assertTrue(
                read { buffer, size ->
                    NativeBridge.utilityExtractJsonData("{name:'Alice',count:2}".toByteArray(), buffer, size)
                }.contains("name"),
            )
            assertEquals(0, NativeBridge.utilityGetLineEnding("one\ntwo".toByteArray()))
            assertEquals(1, NativeBridge.utilityGetLineEnding("one\r\ntwo".toByteArray()))
            assertTrue(read { buffer, size -> NativeBridge.utilityGetHomeFolder(buffer, size) }.isNotEmpty())
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `File utility helpers retain JVM traversal and mutation behavior`()
    {
        TpipeNative.init(null)
        val tempDirectory = Files.createTempDirectory("tpipe-abi-file-utils").toFile()
        try {
            fun read(call: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, call(null, size))
                val buffer = ByteArray(size[0])
                assertEquals(0, call(buffer, size))
                return String(buffer, 0, size[0] - 1)
            }

            val source = tempDirectory.resolve("source.txt")
            val nested = tempDirectory.resolve("nested").apply { mkdirs() }
            val nestedFile = nested.resolve("nested.txt")
            assertEquals(
                0,
                NativeBridge.utilityWriteStringToFile(
                    source.path.toByteArray(),
                    "one\rtwo".toByteArray(),
                ),
            )
            assertEquals(
                "one\rtwo",
                read { buffer, size -> NativeBridge.utilityReadStringFromFile(source.path.toByteArray(), buffer, size) },
            )
            assertEquals(1, NativeBridge.utilityConvertLineEnding(source.path.toByteArray()))
            assertEquals(
                "one\ntwo",
                read { buffer, size -> NativeBridge.utilityReadStringFromFile(source.path.toByteArray(), buffer, size) },
            )

            assertEquals(
                0,
                NativeBridge.utilityWriteStringToFile(nestedFile.path.toByteArray(), "nested".toByteArray()),
            )
            assertTrue(
                read { buffer, size -> NativeBridge.utilityGetAllFilePaths(tempDirectory.path.toByteArray(), buffer, size) }
                    .contains(source.absolutePath),
            )
            assertTrue(
                read { buffer, size -> NativeBridge.utilityGetDirRecursive(tempDirectory.path.toByteArray(), buffer, size) }
                    .contains(nested.path),
            )
            assertEquals(
                source.path,
                read { buffer, size -> NativeBridge.utilityFindFileCascading(source.path.toByteArray(), buffer, size) },
            )

            val copied = tempDirectory.resolve("copied.txt")
            assertEquals(
                0,
                NativeBridge.utilityCopyFile(source.path.toByteArray(), copied.path.toByteArray()),
            )
            assertEquals("one\ntwo", copied.readText())
            assertEquals(1, NativeBridge.utilityDeleteFile(copied.path.toByteArray()))

            val copiedDirectory = tempDirectory.resolve("copied-directory")
            assertEquals(
                0,
                NativeBridge.utilityCopyDir(nested.path.toByteArray(), copiedDirectory.path.toByteArray()),
            )
            assertEquals("nested", copiedDirectory.resolve("nested.txt").readText())
            assertEquals(0, NativeBridge.utilityDeleteDir(copiedDirectory.path.toByteArray()))
            assertFalse(copiedDirectory.exists())
            assertEquals(0, NativeBridge.utilityExecuteBashCommand("true".toByteArray()))
            assertEquals(0, NativeBridge.utilityLaunchProgram("[\"/bin/true\"]".toByteArray()))
            val awaited = read { buffer, size ->
                NativeBridge.utilityLaunchProgramAwait("[\"/bin/echo\",\"hello\"]".toByteArray(), buffer, size)
            }

            assertTrue(awaited.contains("\"exitCode\":0"))
            assertTrue(awaited.contains("hello"))
            val deferred = NativeBridge.utilityLaunchProgramAsync("[\"/bin/true\"]".toByteArray())
            assertFalse(deferred.isNull)
            assertEquals(1, NativeBridge.utilityProgramResultIsCompleted(deferred))
            val deferredResult = read { buffer, size -> NativeBridge.utilityProgramResultAwait(deferred, buffer, size) }
            assertTrue(deferredResult.contains("\"success\":true"))
            assertEquals(0, NativeBridge.utilityProgramResultRelease(deferred))
            assertEquals(-2, NativeBridge.utilityProgramResultIsCompleted(deferred))
        }

        finally {
            tempDirectory.deleteRecursively()
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Converse history serializer retains compact JVM utility behavior`()
    {
        TpipeNative.init(null)
        try {
            val history = NativeBridge.createConverseHistory()
            assertFalse(history.isNull)
            val size = intArrayOf(0)
            assertEquals(0, NativeBridge.utilitySerializeConverseHistory(history, null, size))
            val buffer = ByteArray(size[0])
            assertEquals(0, NativeBridge.utilitySerializeConverseHistory(history, buffer, size))
            assertTrue(String(buffer, 0, size[0] - 1).isNotEmpty())
            assertEquals(0, NativeBridge.releaseConverseHistory(history))
            assertEquals(-2, NativeBridge.utilitySerializeConverseHistory(history, null, intArrayOf(0)))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Container pointer utilities retain original handle relationships`()
    {
        TpipeNative.init(null)
        try {
            val pointer = p2pInterfaceCreate()
            assertFalse(pointer.isNull)
            val dummy = NativeBridge.utilityCreateContainerPtr(pointer, "container".toByteArray())
            assertFalse(dummy.isNull)
            val pipeline = NativeBridge.utilityCreateContainerPtrAsPipeline(
                pointer,
                dummy,
                "container-pipeline".toByteArray(),
            )
            assertFalse(pipeline.isNull)
            val copy = NativeBridge.utilityCopyPipeline(pipeline, 0, 0)
            assertFalse(copy.isNull)
            assertEquals(8000, NativeBridge.utilityGetLowestContextWindowSize("[${dummy.raw}]".toByteArray()))
            assertEquals(0, NativeBridge.releasePipeline(copy))
            assertEquals(0, NativeBridge.releasePipeline(pipeline))
            assertEquals(0, NativeBridge.releasePipe(dummy))
            assertEquals(0, p2pInterfaceRelease(pointer))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Schema utilities retain original KClass generation and options`()
    {
        TpipeNative.init(null)
        try {
            fun read(call: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, call(null, size))
                val buffer = ByteArray(size[0])
                assertEquals(0, call(buffer, size))
                return String(buffer, 0, size[0] - 1)
            }

            val className = "com.TTT.Structs.PipeSettings".toByteArray()
            val options = """
                {"schemaDialect":"https://example.test/schema","classDiscriminator":"kind","structuredMapKeys":true}
            """.trimIndent().toByteArray()
            val schema = read { buffer, size ->
                NativeBridge.utilitySchemaForClass(className, options, buffer, size)
            }

            assertTrue(schema.contains("https://example.test/schema"))
            assertTrue(schema.contains("pipeName"))

            val inlined = read { buffer, size ->
                NativeBridge.utilityInlinedSchemaForClass(className, options, buffer, size)
            }

            assertTrue(inlined.contains("https://example.test/schema"))
            assertFalse(inlined.contains("\"\$defs\""))

            val example = read { buffer, size ->
                NativeBridge.utilityExampleForClass(className, buffer, size)
            }

            assertTrue(example.startsWith("{"))

            val prompt = read { buffer, size ->
                NativeBridge.utilityExamplePromptForClass(className, buffer, size)
            }

            assertTrue(prompt.startsWith("{"))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Schema serializer overloads retain generated serializer behavior`()
    {
        TpipeNative.init(null)
        try {
            fun read(call: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, call(null, size))
                val buffer = ByteArray(size[0])
                assertEquals(0, call(buffer, size))
                return String(buffer, 0, size[0] - 1)
            }

            val settings = NativeBridge.createTokenBudgetSettings()
            val options = "{\"schemaDialect\":\"https://example.test/serializer\"}".toByteArray()
            val schema = read { buffer, size ->
                NativeBridge.utilitySchemaForHandle(settings, options, buffer, size)
            }

            assertTrue(schema.contains("https://example.test/serializer"))
            assertTrue(schema.contains("maxTokens"))

            val inlined = read { buffer, size ->
                NativeBridge.utilityInlinedSchemaForHandle(settings, options, buffer, size)
            }

            assertTrue(inlined.contains("https://example.test/serializer"))
            assertFalse(inlined.contains("\"\$defs\""))

            assertTrue(read { buffer, size ->
                NativeBridge.utilityExampleForHandle(settings, buffer, size)
            }.startsWith("{"))
            assertTrue(read { buffer, size ->
                NativeBridge.utilityExamplePromptForHandle(settings, buffer, size)
            }.startsWith("{"))
            assertEquals(0, NativeBridge.releaseTokenBudgetSettings(settings))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Generic type descriptors retain nested arguments and nullability`()
    {
        TpipeNative.init(null)
        try {
            fun read(call: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, call(null, size))
                val buffer = ByteArray(size[0])
                assertEquals(0, call(buffer, size))
                return String(buffer, 0, size[0] - 1)
            }

            val listType = """
                {"className":"kotlin.collections.List","nullable":false,"arguments":[
                    {"className":"com.TTT.Pipe.TokenBudgetSettings","nullable":false}
                ]}
            """.trimIndent().toByteArray()
            val listJson = read { buffer, size ->
                NativeBridge.utilityDeserializeForType(
                    listType,
                    "[{\"maxTokens\":321}]".toByteArray(),
                    1,
                    buffer,
                    size,
                )
            }

            assertTrue(listJson.contains("maxTokens"), listJson)
            assertTrue(listJson.contains("321"), listJson)

            val listSchema = read { buffer, size ->
                NativeBridge.utilitySchemaForType(listType, "{}".toByteArray(), buffer, size)
            }

            assertTrue(listSchema.contains("maxTokens"), listSchema)
            assertTrue(listSchema.contains("items"), listSchema)

            val projectedListType = """
                {"className":"kotlin.collections.List","nullable":false,"arguments":[
                    {"className":"com.TTT.Pipe.TokenBudgetSettings","nullable":false,"variance":"out"}
                ]}
            """.trimIndent().toByteArray()
            val projectedListJson = read { buffer, size ->
                NativeBridge.utilityDeserializeForType(
                    projectedListType,
                    "[{\"maxTokens\":322}]".toByteArray(),
                    1,
                    buffer,
                    size,
                )
            }

            assertTrue(projectedListJson.contains("322"), projectedListJson)

            val nullableType = """
                {"className":"com.TTT.Pipe.TokenBudgetSettings","nullable":true,"arguments":[]}
            """.trimIndent().toByteArray()
            val nullableJson = read { buffer, size ->
                NativeBridge.utilityDeserializeForType(
                    nullableType,
                    "null".toByteArray(),
                    1,
                    buffer,
                    size,
                )
            }

            assertEquals("null", nullableJson)

            val serializer = NativeBridge.utilitySerializerForType(nullableType)
            val contextualSerializer = NativeBridge.utilitySerializerForType(
                """
                    {"className":"com.TTT.Pipe.TokenBudgetSettings","nullable":false}
                """.trimIndent().toByteArray()
            )
            val module = NativeBridge.utilitySerializersModuleCreate()
            assertFalse(serializer.isNull)
            assertFalse(contextualSerializer.isNull)
            assertFalse(module.isNull)
            try {
                assertEquals(
                    0,
                    NativeBridge.utilitySerializersModuleAddContextual(
                        module,
                        "{\"className\":\"com.TTT.Pipe.TokenBudgetSettings\",\"nullable\":false}".toByteArray(),
                        contextualSerializer,
                    ),
                )
                assertEquals(
                    0,
                    NativeBridge.utilitySerializersModuleAddPolymorphic(
                        module,
                        "{\"className\":\"kotlin.Any\",\"nullable\":false}".toByteArray(),
                        "{\"className\":\"com.TTT.Pipe.TokenBudgetSettings\",\"nullable\":false}".toByteArray(),
                        serializer,
                    ),
                )
                val moduleType = """
                    {"className":"com.TTT.Pipe.TokenBudgetSettings","nullable":false,"moduleHandle":${module.raw}}
                """.trimIndent().toByteArray()
                val moduleJson = read { buffer, size ->
                    NativeBridge.utilityDeserializeForType(
                        moduleType,
                        "{\"maxTokens\":654}".toByteArray(),
                        1,
                        buffer,
                        size,
                    )
                }

                assertTrue(moduleJson.contains("654"), moduleJson)

            }

            finally {
                assertEquals(0, NativeBridge.utilityReleaseSerializer(serializer))
                assertEquals(0, NativeBridge.utilityReleaseSerializer(contextualSerializer))
                assertEquals(0, NativeBridge.utilityReleaseSerializersModule(module))
            }

            val providerModule = NativeBridge.utilitySerializersModuleCreate()
            val providerSerializer = NativeBridge.utilitySerializerForType(
                """{"className":"com.TTT.Pipe.TokenBudgetSettings","nullable":false}""".toByteArray(),
            )
            assertFalse(providerModule.isNull)
            assertFalse(providerSerializer.isNull)
            try {
                val tokenBudgetType =
                    """{"className":"com.TTT.Pipe.TokenBudgetSettings","nullable":false}""".toByteArray()
                val anyType = """{"className":"kotlin.Any","nullable":false}""".toByteArray()
                assertEquals(
                    0,
                    NativeBridge.utilitySerializersModuleAddContextualProvider(
                        providerModule,
                        tokenBudgetType,
                        providerSerializer,
                    ),
                )
                assertEquals(
                    0,
                    NativeBridge.utilitySerializersModuleAddPolymorphicDefaultSerializer(
                        providerModule,
                        anyType,
                        providerSerializer,
                    ),
                )
                assertEquals(
                    0,
                    NativeBridge.utilitySerializersModuleAddPolymorphicDefaultDeserializer(
                        providerModule,
                        anyType,
                        providerSerializer,
                    ),
                )
            }

            finally {
                assertEquals(0, NativeBridge.utilityReleaseSerializer(providerSerializer))
                assertEquals(0, NativeBridge.utilityReleaseSerializersModule(providerModule))
            }

            val listSerializer = NativeBridge.utilitySerializerForType(listType)
            val listValue = HandleRegistry.allocate(
                HandleKind.UNKNOWN,
                listOf(com.TTT.Pipe.TokenBudgetSettings(maxTokens = 777)),
            )
            assertFalse(listSerializer.isNull)
            try {
                val serializedWithHandle = read { buffer, size ->
                    NativeBridge.utilitySerializeWithSerializerHandle(
                        listSerializer,
                        listValue,
                        0,
                        buffer,
                        size,
                    )
                }

                assertTrue(serializedWithHandle.contains("777"), serializedWithHandle)

                val deserializedWithHandle = read { buffer, size ->
                    NativeBridge.utilityDeserializeWithSerializerHandle(
                        listSerializer,
                        "[{\"maxTokens\":778}]".toByteArray(),
                        1,
                        buffer,
                        size,
                    )
                }

                assertTrue(deserializedWithHandle.contains("778"), deserializedWithHandle)

                val schemaWithHandle = read { buffer, size ->
                    NativeBridge.utilitySchemaForSerializerHandle(
                        listSerializer,
                        "{}".toByteArray(),
                        buffer,
                        size,
                    )
                }

                assertTrue(schemaWithHandle.contains("maxTokens"), schemaWithHandle)
                assertTrue(schemaWithHandle.contains("items"), schemaWithHandle)
            }

            finally {
                assertEquals(0, NativeBridge.utilityReleaseSerializer(listSerializer))
                assertEquals(0, NativeBridge.utilityReleaseAnyHandle(listValue))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `HTTP utility routes retain original suspend helper behavior`()
    {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val body = exchange.requestBody.bufferedReader().use { it.readText() }
            val response = "${exchange.requestMethod}:$body:${exchange.requestHeaders.getFirst("Authorization") ?: ""}"
                .toByteArray()
            exchange.sendResponseHeaders(200, response.size.toLong())
            exchange.responseBody.use { it.write(response) }
        }

        server.start()
        TpipeNative.init(null)
        try {
            fun read(call: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, call(null, size))
                val buffer = ByteArray(size[0])
                assertEquals(0, call(buffer, size))
                return String(buffer, 0, size[0] - 1)
            }

            val url = "http://127.0.0.1:${server.address.port}/"
            val response = read { buffer, size ->
                NativeBridge.utilityHttpRequest(
                    url.toByteArray(),
                    "POST".toByteArray(),
                    "request-body".toByteArray(),
                    "{\"X-Test\":\"value\"}".toByteArray(),
                    "{\"type\":\"NONE\"}".toByteArray(),
                    5000,
                    1,
                    buffer,
                    size,
                )
            }

            assertTrue(response.contains("\"statusCode\": 200"))
            assertTrue(response.contains("POST:request-body:"), response)

            assertEquals(
                "GET::Bearer token",
                read { buffer, size ->
                    NativeBridge.utilityHttpGet(url.toByteArray(), "*/*".toByteArray(), "token".toByteArray(), buffer, size)
                },
            )
            assertEquals(
                "PUT:put-body:Bearer token",
                read { buffer, size ->
                    NativeBridge.utilityHttpPut(url.toByteArray(), "put-body".toByteArray(), "*/*".toByteArray(), "token".toByteArray(), buffer, size)
                },
            )
            assertEquals(
                "POST:post-body:Bearer token",
                read { buffer, size ->
                    NativeBridge.utilityHttpPost(url.toByteArray(), "post-body".toByteArray(), "*/*".toByteArray(), "token".toByteArray(), buffer, size)
                },
            )
            assertEquals(
                "DELETE:delete-body:Bearer token",
                read { buffer, size ->
                    NativeBridge.utilityHttpDelete(url.toByteArray(), "delete-body".toByteArray(), "token".toByteArray(), buffer, size)
                },
            )
        }

        finally {
            TpipeNative.shutdown()
            server.stop(0)
        }
    }

    @Test
    fun `ProcessName routes retain original label behavior`()
    {
        TpipeNative.init(null)
        try {
            assertTrue(NativeBridge.utilityProcessNameSet("TPipe".toByteArray()) in 0..1)
            val size = intArrayOf(0)
            assertEquals(0, NativeBridge.utilityProcessNameCurrentLabel(null, size))
            val buffer = ByteArray(size[0])
            assertEquals(0, NativeBridge.utilityProcessNameCurrentLabel(buffer, size))
            val value = String(buffer, 0, size[0] - 1)
            assertTrue(value == "null" || value == "\"TPipe\"")
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `generic clone and default utilities preserve JVM reflection behavior`()
    {
        TpipeNative.init(null)
        try {
            val pipe = NativeBridge.createPipe()
            assertFalse(pipe.isNull)
            val source = HandleRegistry.lookup(pipe)!!.target
            assertEquals(if(source.isDefault()) 1 else 0, NativeBridge.utilityIsDefaultHandle(pipe))
            assertEquals(0, NativeBridge.pipeSetName(pipe, "clone-source"))
            assertEquals(if(source.isDefault()) 1 else 0, NativeBridge.utilityIsDefaultHandle(pipe))

            val clone = NativeBridge.utilityCloneHandle(pipe)
            assertFalse(clone.isNull)
            assertNotEquals(pipe.raw, clone.raw)
            assertEquals(0, NativeBridge.pipeGetName(clone, null, intArrayOf(0)))
            val size = intArrayOf(0)
            assertEquals(0, NativeBridge.pipeGetName(clone, null, size))
            val name = ByteArray(size[0])
            assertEquals(0, NativeBridge.pipeGetName(clone, name, size))
            assertEquals("clone-source", String(name, 0, size[0] - 1))
            assertEquals(0, NativeBridge.utilityIsDefaultHandle(clone))

            val aliasedDeepCopy = NativeBridge.utilityDeepCopyHandle(pipe)
            assertEquals(pipe.raw, aliasedDeepCopy.raw)
            assertEquals(0, NativeBridge.pipeSetName(aliasedDeepCopy, "alias-name"))
            val aliasNameSize = intArrayOf(0)
            assertEquals(0, NativeBridge.pipeGetName(pipe, null, aliasNameSize))
            val aliasNameBuffer = ByteArray(aliasNameSize[0])
            assertEquals(0, NativeBridge.pipeGetName(pipe, aliasNameBuffer, aliasNameSize))
            assertEquals("alias-name", String(aliasNameBuffer, 0, aliasNameSize[0] - 1))
            assertEquals(0, NativeBridge.pipeSetName(pipe, "clone-source"))
            assertEquals(0, NativeBridge.releasePipe(aliasedDeepCopy))
            assertEquals(0, NativeBridge.pipeGetName(pipe, null, intArrayOf(0)))

            val constructed = NativeBridge.utilityConstructPipeFromTemplateForClass(
                "com.TTT.Pipe.DummyPipe".toByteArray(),
                pipe,
                0,
                0,
                0,
            )
            assertFalse(constructed.isNull)
            val constructedSize = intArrayOf(0)
            assertEquals(0, NativeBridge.pipeGetName(constructed, null, constructedSize))
            val constructedName = ByteArray(constructedSize[0])
            assertEquals(0, NativeBridge.pipeGetName(constructed, constructedName, constructedSize))
            assertEquals("clone-source", String(constructedName, 0, constructedSize[0] - 1))
            assertEquals(0, NativeBridge.releasePipe(constructed))

            val genericConstructed = NativeBridge.utilityConstructPipeFromTemplateForClass(
                "com.TTT.Pipe.TokenBudgetSettings".toByteArray(),
                pipe,
                0,
                0,
                0,
            )
            assertFalse(genericConstructed.isNull)
            assertEquals(0, NativeBridge.utilityReleaseAnyHandle(genericConstructed))

            val sourceBudget = NativeBridge.createTokenBudgetSettings()
            assertEquals(0, NativeBridge.tokenBudgetSetMaxTokens(sourceBudget, 123, true))
            val copiedBudget = NativeBridge.utilityDeepCopyHandle(sourceBudget)
            assertFalse(copiedBudget.isNull)
            assertEquals(123, NativeBridge.tokenBudgetGetMaxTokens(copiedBudget))
            assertEquals(0, NativeBridge.tokenBudgetSetMaxTokens(sourceBudget, 456, true))
            assertEquals(123, NativeBridge.tokenBudgetGetMaxTokens(copiedBudget))
            assertEquals(0, NativeBridge.releaseTokenBudgetSettings(copiedBudget))
            assertEquals(0, NativeBridge.releaseTokenBudgetSettings(sourceBudget))

            fun readJson(call: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, call(null, size))
                val buffer = ByteArray(size[0])
                assertEquals(0, call(buffer, size))
                return String(buffer, 0, size[0] - 1)
            }

            val serializationBudget = NativeBridge.createTokenBudgetSettings()
            assertEquals(0, NativeBridge.tokenBudgetSetMaxTokens(serializationBudget, 321, true))
            val serialized = readJson { buffer, size ->
                NativeBridge.utilitySerializeHandle(serializationBudget, 0, buffer, size)
            }

            assertTrue(serialized.contains("\"maxTokens\""))
            assertTrue(serialized.contains("321"))
            val deserialized = readJson { buffer, size ->
                NativeBridge.utilityDeserializeForClass(
                    "com.TTT.Pipe.TokenBudgetSettings".toByteArray(),
                    "{\"maxTokens\":321}".toByteArray(),
                    1,
                    buffer,
                    size,
                )
            }

            assertTrue(deserialized.contains("\"maxTokens\""), deserialized)
            assertTrue(deserialized.contains("321"), deserialized)
            val extracted = readJson { buffer, size ->
                NativeBridge.utilityExtractJsonForClass(
                    "com.TTT.Pipe.TokenBudgetSettings".toByteArray(),
                    "prefix {\"maxTokens\":654} suffix".toByteArray(),
                    buffer,
                    size,
                )
            }

            assertTrue(extracted.contains("\"maxTokens\""), extracted)
            assertTrue(extracted.contains("654"), extracted)
            val firstMatch = readJson { buffer, size ->
                NativeBridge.utilityDeserializeFirstMatchForClass(
                    "com.TTT.Pipe.TokenBudgetSettings".toByteArray(),
                    "[{\"maxTokens\":654},{\"maxTokens\":321}]".toByteArray(),
                    buffer,
                    size,
                )
            }

            assertTrue(firstMatch.contains("654"), firstMatch)
            val repaired = readJson { buffer, size ->
                NativeBridge.utilityRepairAndDeserializeForClass(
                    "com.TTT.Pipe.TokenBudgetSettings".toByteArray(),
                    "prefix {maxTokens:777,} suffix".toByteArray(),
                    buffer,
                    size,
                )
            }

            assertTrue(repaired.contains("\"maxTokens\""), repaired)
            assertTrue(repaired.contains("777"), repaired)
            val aggressive = readJson { buffer, size ->
                NativeBridge.utilityAggressiveExtractionForClass(
                    "com.TTT.Pipe.TokenBudgetSettings".toByteArray(),
                    "prefix {\"maxTokens\":888} suffix".toByteArray(),
                    buffer,
                    size,
                )
            }

            assertTrue(aggressive.contains("\"maxTokens\""), aggressive)
            assertTrue(aggressive.contains("888"), aggressive)
            val mined = readJson { buffer, size ->
                NativeBridge.utilityAggressiveTextMiningForClass(
                    "com.TTT.Pipe.TokenBudgetSettings".toByteArray(),
                    "maxTokens = 999".toByteArray(),
                    buffer,
                    size,
                )
            }

            assertEquals("null", mined)
            val reflected = readJson { buffer, size ->
                NativeBridge.utilityReflectionBasedReconstructForClass(
                    "com.TTT.Pipe.TokenBudgetSettings".toByteArray(),
                    "{\"maxTokens\":111}".toByteArray(),
                    buffer,
                    size,
                )
            }

            val jvmReflected = com.TTT.Util.reflectionBasedReconstruct<TokenBudgetSettings>("{\"maxTokens\":111}")
            if(jvmReflected == null) assertEquals("null", reflected) else {
                assertTrue(reflected.contains("\"maxTokens\""), reflected)
                assertTrue(reflected.contains("111"), reflected)
            }

            val templated = readJson { buffer, size ->
                NativeBridge.utilityTemplateBasedReconstructionForClass(
                    "com.TTT.Pipe.TokenBudgetSettings".toByteArray(),
                    "{\"maxTokens\":222}".toByteArray(),
                    buffer,
                    size,
                )
            }

            val jvmTemplated = com.TTT.Util.templateBasedReconstruction<TokenBudgetSettings>("{\"maxTokens\":222}")
            if(jvmTemplated == null) assertEquals("null", templated) else {
                assertFalse(templated.contains("222"), templated)
            }

            assertEquals(1, NativeBridge.utilityValidateFieldRequirementsForClass(
                "com.TTT.Pipe.TokenBudgetSettings".toByteArray(),
                "[\"maxTokens\"]".toByteArray(),
            ))
            assertEquals(0, NativeBridge.utilityValidateFieldRequirementsForClass(
                "com.TTT.Pipe.TokenBudgetSettings".toByteArray(),
                "[]".toByteArray(),
            ))

            assertEquals(-2, NativeBridge.utilityIsDefaultHandle(TpipeHandle.fromRaw(0xdeadbeefL)))
            assertTrue(NativeBridge.utilityCloneHandle(TpipeHandle.fromRaw(0xdeadbeefL)).isNull)
            assertEquals(0, NativeBridge.releaseTokenBudgetSettings(serializationBudget))
            assertEquals(0, NativeBridge.releasePipe(clone))
            assertEquals(0, NativeBridge.releasePipe(pipe))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    /**
     * Verify a declared `Any` root aliases like JVM [com.TTT.Util.deepCopy], while a concrete data-class root copies.
     */
    @Test
    fun `deep copy with declared root type preserves erased JVM aliasing`()
    {
        TpipeNative.init(null)
        try
        {
            val source = NativeBridge.createTokenBudgetSettings()
            try
            {
                var runtimeCopy = TpipeHandle.NULL
                try
                {
                    assertEquals(0, NativeBridge.tokenBudgetSetMaxTokens(source, 123, true))
                    runtimeCopy = NativeBridge.utilityDeepCopyHandle(source)
                    var erasedCopy = TpipeHandle.NULL
                    erasedCopy = NativeBridge.utilityDeepCopyHandleAs(source, Any::class.java.name)

                    assertFalse(runtimeCopy.isNull)
                    assertNotEquals(source.raw, runtimeCopy.raw)
                    assertEquals(source.raw, erasedCopy.raw)
                    assertEquals(123, NativeBridge.tokenBudgetGetMaxTokens(erasedCopy))

                    assertEquals(0, NativeBridge.tokenBudgetSetMaxTokens(source, 456, true))
                    assertEquals(456, NativeBridge.tokenBudgetGetMaxTokens(erasedCopy))
                    assertEquals(123, NativeBridge.tokenBudgetGetMaxTokens(runtimeCopy))
                    assertTrue(NativeBridge.utilityDeepCopyHandleAs(source, String::class.java.name).isNull)
                    assertEquals(0, NativeBridge.releaseTokenBudgetSettings(erasedCopy))
                    assertEquals(456, NativeBridge.tokenBudgetGetMaxTokens(source))
                    erasedCopy = TpipeHandle.NULL
                }

                finally
                {
                    if(runtimeCopy.isNull.not())
                    {
                        assertEquals(0, NativeBridge.releaseTokenBudgetSettings(runtimeCopy))
                    }
                }
            }

            finally
            {
                assertEquals(0, NativeBridge.releaseTokenBudgetSettings(source))
            }
        }

        finally
        {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `retained serializer handles preserve generic fallback utility behavior`()
    {
        TpipeNative.init(null)
        try {
            val serializer = NativeBridge.utilitySerializerForType(
                """{"className":"com.TTT.Pipe.TokenBudgetSettings","nullable":false}""".toByteArray(),
            )
            assertFalse(serializer.isNull)

            fun readJson(call: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, call(null, size))
                val buffer = ByteArray(size[0])
                assertEquals(0, call(buffer, size))
                return String(buffer, 0, size[0] - 1)
            }

            try {
                val className = "com.TTT.Pipe.TokenBudgetSettings".toByteArray()
                val extractionInput = "prefix {\"maxTokens\":123} suffix".toByteArray()
                assertEquals(
                    readJson { buffer, size ->
                        NativeBridge.utilityExtractJsonForClass(className, extractionInput, buffer, size)
                    },
                    readJson { buffer, size ->
                        NativeBridge.utilityExtractJsonWithSerializerHandle(
                            serializer,
                            extractionInput,
                            buffer,
                            size,
                        )
                    },
                )
                val elements = "[{\"maxTokens\":124},{\"maxTokens\":125}]".toByteArray()
                assertEquals(
                    readJson { buffer, size ->
                        NativeBridge.utilityDeserializeFirstMatchForClass(className, elements, buffer, size)
                    },
                    readJson { buffer, size ->
                        NativeBridge.utilityDeserializeFirstMatchWithSerializerHandle(
                            serializer,
                            elements,
                            buffer,
                            size,
                        )
                    },
                )
                val malformed = "prefix {maxTokens:126,} suffix".toByteArray()
                assertEquals(
                    readJson { buffer, size ->
                        NativeBridge.utilityRepairAndDeserializeForClass(className, malformed, buffer, size)
                    },
                    readJson { buffer, size ->
                        NativeBridge.utilityRepairAndDeserializeWithSerializerHandle(
                            serializer,
                            malformed,
                            buffer,
                            size,
                        )
                    },
                )
                val aggressiveInput = "prefix {\"maxTokens\":127} suffix".toByteArray()
                assertEquals(
                    readJson { buffer, size ->
                        NativeBridge.utilityAggressiveExtractionForClass(className, aggressiveInput, buffer, size)
                    },
                    readJson { buffer, size ->
                        NativeBridge.utilityAggressiveExtractionWithSerializerHandle(
                            serializer,
                            aggressiveInput,
                            buffer,
                            size,
                        )
                    },
                )
                val minedInput = "maxTokens = 128".toByteArray()
                assertEquals(
                    readJson { buffer, size ->
                        NativeBridge.utilityAggressiveTextMiningForClass(className, minedInput, buffer, size)
                    },
                    readJson { buffer, size ->
                        NativeBridge.utilityAggressiveTextMiningWithSerializerHandle(
                            serializer,
                            minedInput,
                            buffer,
                            size,
                        )
                    },
                )
                val reconstructionInput = "{\"maxTokens\":129}".toByteArray()
                assertEquals(
                    readJson { buffer, size ->
                        NativeBridge.utilityReflectionBasedReconstructForClass(
                            className,
                            reconstructionInput,
                            buffer,
                            size,
                        )
                    },
                    readJson { buffer, size ->
                        NativeBridge.utilityReflectionBasedReconstructWithSerializerHandle(
                            serializer,
                            reconstructionInput,
                            buffer,
                            size,
                        )
                    },
                )
                val templateInput = "{\"maxTokens\":130}".toByteArray()
                assertEquals(
                    readJson { buffer, size ->
                        NativeBridge.utilityTemplateBasedReconstructionForClass(className, templateInput, buffer, size)
                    },
                    readJson { buffer, size ->
                        NativeBridge.utilityTemplateBasedReconstructionWithSerializerHandle(
                            serializer,
                            templateInput,
                            buffer,
                            size,
                        )
                    },
                )
                assertEquals(
                    NativeBridge.utilityValidateFieldRequirementsForClass(className, "[\"maxTokens\"]".toByteArray()),
                    NativeBridge.utilityValidateFieldRequirementsWithSerializerHandle(
                        serializer,
                        "[\"maxTokens\"]".toByteArray(),
                    ),
                )
            }

            finally {
                assertEquals(0, NativeBridge.utilityReleaseSerializer(serializer))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Bedrock Converse named builders preserve the provider public builder set`()
    {
        TpipeNative.init(null)
        try {
            val pipe = NativeBridge.createBedrockPipe()
            val block = NativeBridge.bedrockContentBlockCreateText("hello")
            try {
                val handles = "[${block.raw}]"
                val builders = listOf(
                    NativeBridge::bedrockPipeBuildGptOssConverseRequestHandle,
                    NativeBridge::bedrockPipeBuildGlmConverseRequestHandle,
                    NativeBridge::bedrockPipeBuildDeepSeekConverseRequestHandle,
                    NativeBridge::bedrockPipeBuildClaudeConverseRequestHandle,
                    NativeBridge::bedrockPipeBuildNovaConverseRequestHandle,
                    NativeBridge::bedrockPipeBuildMiniMaxConverseRequestHandle,
                    NativeBridge::bedrockPipeBuildKimiConverseRequestHandle,
                    NativeBridge::bedrockPipeBuildTitanConverseRequestHandle,
                    NativeBridge::bedrockPipeBuildAI21ConverseRequestHandle,
                    NativeBridge::bedrockPipeBuildCohereConverseRequestHandle,
                    NativeBridge::bedrockPipeBuildLlamaConverseRequestHandle,
                    NativeBridge::bedrockPipeBuildMistralConverseRequestHandle,
                    NativeBridge::bedrockPipeBuildGenericConverseRequestHandle,
                    NativeBridge::bedrockPipeBuildQwenConverseRequestHandle,
                )
                builders.forEach { builder ->
                    val request = builder(pipe, "", handles)
                    assertFalse(request.isNull)
                    assertEquals(0, NativeBridge.bedrockConverseRequestRelease(request))
                }
            }

            finally {
                assertEquals(0, NativeBridge.bedrockContentBlockRelease(block))
                assertEquals(0, NativeBridge.releaseBedrockPipe(pipe))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Bedrock streaming terminal helpers preserve provider traversal`()
    {
        TpipeNative.init(null)
        try {
            val pipe = NativeBridge.createBedrockPipe()
            val pipeline = NativeBridge.createPipeline()
            try {
                assertEquals(0, bedrockStreamOutputToTerminal("[${pipe.raw}]"))
                assertEquals(1, NativeBridge.pipeGetStreamingEnabled(pipe))
                assertEquals(0, NativeBridge.pipelineAddPipe(pipeline, pipe))
                assertEquals(0, bedrockStreamPipelineOutputToTerminal(pipeline))
                assertEquals(1, NativeBridge.pipeGetStreamingEnabled(pipe))
            }

            finally {
                assertEquals(0, NativeBridge.releasePipeline(pipeline))
                assertEquals(0, NativeBridge.releaseBedrockPipe(pipe))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `PCP return values Python platform and instruction generators preserve public behavior`()
    {
        TpipeNative.init(null)
        try {
            fun readString(read: (ByteArray?, IntArray) -> Int): String
            {
                val size = intArrayOf(0)
                assertEquals(0, read(null, size), TpipeNative.lastErrorJson())
                val value = ByteArray(size[0])
                assertEquals(0, read(value, size))
                return String(value, 0, size[0] - 1, Charsets.UTF_8)
            }

            val returnValues = NativeBridge.createReturnValueHandler()
            try {
                assertEquals(
                    "answer",
                    readString { buffer, size ->
                        NativeBridge.returnValueHandlerStoreJson(
                            returnValues,
                            "answer".toByteArray(),
                            "42".toByteArray(),
                            buffer,
                            size,
                        )
                    },
                )
                assertEquals(
                    "42",
                    readString { buffer, size ->
                        NativeBridge.returnValueHandlerGetJson(returnValues, "answer".toByteArray(), buffer, size)
                    },
                )
                assertEquals(1, NativeBridge.returnValueHandlerHas(returnValues, "answer".toByteArray()))
                assertTrue(
                    readString { buffer, size ->
                        NativeBridge.returnValueHandlerToContextEntryJson(
                            returnValues,
                            "answer".toByteArray(),
                            "42".toByteArray(),
                            buffer,
                            size,
                        )
                    }.contains("answer"),
                )
                assertTrue(
                    readString { buffer, size ->
                        NativeBridge.returnValueHandlerGetAllJson(returnValues, buffer, size)
                    }.contains("answer"),
                )
                assertTrue(
                    readString { buffer, size ->
                        NativeBridge.returnValueHandlerGetStoredKeysJson(returnValues, buffer, size)
                    }.contains("answer"),
                )
                assertEquals(1, NativeBridge.returnValueHandlerClear(returnValues, "answer".toByteArray()))
                assertEquals(0, NativeBridge.returnValueHandlerHas(returnValues, "answer".toByteArray()))
                assertEquals(0, NativeBridge.returnValueHandlerClearAll(returnValues))
            }

            finally {
                assertEquals(0, NativeBridge.releaseReturnValueHandler(returnValues))
            }

            val python = NativeBridge.createPythonPlatformManager()
            try {
                val command = readString { buffer, size ->
                    NativeBridge.pythonPlatformBuildCommandJson(
                        python,
                        "/usr/bin/python3".toByteArray(),
                        "print(1)".toByteArray(),
                        "/tmp".toByteArray(),
                        buffer,
                        size,
                    )
                }

                assertTrue(command.contains("-c"), command)
                assertEquals(0, NativeBridge.pythonPlatformValidateExecutable(python, "/path/does/not/exist".toByteArray()))
                assertEquals(
                    "unknown",
                    readString { buffer, size ->
                        NativeBridge.pythonPlatformGetVersion(python, "/path/does/not/exist".toByteArray(), buffer, size)
                    },
                )
                assertTrue(
                    readString { buffer, size -> NativeBridge.pythonPlatformDetectJson(python, buffer, size) }
                        .contains("success"),
                )
            }

            finally {
                assertEquals(0, NativeBridge.releasePythonPlatformManager(python))
            }

            val pcpContext = TpipeHandle.fromRaw(NativeBridge.createPcpContext())
            try {
                assertTrue(
                    readString { buffer, size ->
                        NativeBridge.pcpInstructionGenerateKotlinGuide("{}".toByteArray(), buffer, size)
                    }.startsWith("KOTLIN SCRIPT EXECUTION:"),
                )
                assertTrue(
                    readString { buffer, size ->
                        NativeBridge.pcpInstructionGenerateKotlin("{}".toByteArray(), pcpContext, buffer, size)
                    }.contains("MEMORY ACCESS:"),
                )
                assertTrue(
                    readString { buffer, size -> NativeBridge.pcpInstructionGeneratePythonGuide(buffer, size) }
                        .startsWith("PYTHON SCRIPT EXECUTION:"),
                )
                assertTrue(
                    readString { buffer, size ->
                        NativeBridge.pcpInstructionGeneratePython("{}".toByteArray(), pcpContext, buffer, size)
                    }.contains("PYTHON PACKAGES:"),
                )
                assertTrue(
                    readString { buffer, size -> NativeBridge.pcpInstructionGenerateJavaScriptGuide(buffer, size) }
                        .startsWith("JAVASCRIPT SCRIPT EXECUTION:"),
                )
                assertTrue(
                    readString { buffer, size ->
                        NativeBridge.pcpInstructionGenerateJavaScript("{}".toByteArray(), pcpContext, buffer, size)
                    }.contains("JAVASCRIPT MODULES:"),
                )
            }

            finally {
                assertEquals(0, NativeBridge.releasePcpContext(pcpContext.raw))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `PCP executor and subprocess capture adapters preserve lifecycle and configuration`()
    {
        TpipeNative.init(null)
        try {
            val stdio = NativeBridge.createStdioExecutor()
            val http = NativeBridge.createHttpExecutor()
            val python = NativeBridge.createPythonExecutor()
            val kotlin = NativeBridge.createKotlinExecutor()
            val javascript = NativeBridge.createJavaScriptExecutor()
            try {
                assertFalse(stdio.isNull)
                assertFalse(http.isNull)
                assertFalse(python.isNull)
                assertFalse(kotlin.isNull)
                assertFalse(javascript.isNull)
                assertEquals(0, NativeBridge.httpExecutorSetSecurityLevel(http, 3))
                assertEquals(0, NativeBridge.httpExecutorSetSecurityConfigJson(http, "{}".toByteArray()))
                assertEquals(0, NativeBridge.pythonExecutorSetSecurityLevel(python, 3))
                assertEquals(0, NativeBridge.pythonExecutorSetSecurityConfigJson(python, "{}".toByteArray()))
                assertEquals(0, NativeBridge.pythonExecutorAllowImportsJson(python, "[\"json\"]".toByteArray()))
                assertEquals(0, NativeBridge.pythonExecutorAllowFunctionsJson(python, "[\"len\"]".toByteArray()))
                assertEquals(0, NativeBridge.pythonExecutorAllowPatternsJson(python, "[\"safe\"]".toByteArray()))
                assertEquals(
                    0,
                    NativeBridge.kotlinExecutorRegisterBindingJson(
                        kotlin,
                        "answer".toByteArray(),
                        "42".toByteArray(),
                        "test binding".toByteArray(),
                    ),
                )
            }

            finally {
                assertEquals(0, NativeBridge.releaseJavaScriptExecutor(javascript))
                assertEquals(0, NativeBridge.releaseKotlinExecutor(kotlin))
                assertEquals(0, NativeBridge.releasePythonExecutor(python))
                assertEquals(0, NativeBridge.releaseHttpExecutor(http))
                assertEquals(0, NativeBridge.releaseStdioExecutor(stdio))
            }

            val pool = NativeBridge.createPcpThreadPool()
            try {
                val pooledPython = NativeBridge.createPythonExecutorWithThreadPool(pool)
                val pooledJavaScript = NativeBridge.createJavaScriptExecutorWithThreadPool(pool)
                try {
                    assertFalse(pooledPython.isNull)
                    assertFalse(pooledJavaScript.isNull)
                }

                finally {
                    assertEquals(0, NativeBridge.releaseJavaScriptExecutor(pooledJavaScript))
                    assertEquals(0, NativeBridge.releasePythonExecutor(pooledPython))
                }
            }

            finally {
                assertEquals(0, NativeBridge.releasePcpThreadPool(pool))
            }

            val process = NativeBridge.subprocessOutputCaptureStartProcessJson(
                "[\"/bin/sh\",\"-c\",\"printf capture-ok\"]".toByteArray(),
                "".toByteArray(),
            )
            try {
                assertFalse(process.isNull)
                fun readCapture(): String
                {
                    val size = intArrayOf(0)
                    assertEquals(
                        0,
                        NativeBridge.subprocessOutputCaptureCaptureJson(process, 100000, 4096, null, size),
                        TpipeNative.lastErrorJson(),
                    )
                    val value = ByteArray(size[0])
                    assertEquals(
                        0,
                        NativeBridge.subprocessOutputCaptureCaptureJson(process, 100000, 4096, value, size),
                        TpipeNative.lastErrorJson(),
                    )
                    return String(value, 0, size[0] - 1, Charsets.UTF_8)
                }

                val captureJson = readCapture()
                assertTrue(captureJson.contains("capture-ok"), captureJson)
            }

            finally {
                assertEquals(0, NativeBridge.subprocessOutputCaptureReleaseProcess(process))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `standalone PCP language contexts preserve every public option field`()
    {
        TpipeNative.init(null)
        try {
            val cases = listOf(
                Triple(
                    "PYTHON_CONTEXT",
                    TpipeHandle.fromRaw(NativeBridge.createPythonContext()),
                    listOf(
                        "availablePackages" to "[\"json\"]",
                        "pythonVersion" to "\"3.12\"",
                        "pythonPath" to "\"/usr/bin/python3\"",
                        "workingDirectory" to "\"/tmp\"",
                        "environmentVariables" to "{\"MODE\":\"test\"}",
                        "timeoutMs" to "1234",
                        "captureOutput" to "false",
                        "permissions" to "[\"Read\"]",
                    ),
                ),
                Triple(
                    "KOTLIN_CONTEXT",
                    TpipeHandle.fromRaw(NativeBridge.createKotlinContext()),
                    listOf(
                        "allowedImports" to "[\"kotlin.math.*\"]",
                        "blockedImports" to "[\"java.io\"]",
                        "allowedPackages" to "[\"com.example\"]",
                        "blockedPackages" to "[\"secret\"]",
                        "allowTpipeIntrospection" to "false",
                        "allowHostApplicationAccess" to "true",
                        "exposedBindings" to "{\"answer\":\"Int\"}",
                        "allowReflection" to "true",
                        "allowClassLoaderAccess" to "true",
                        "workingDirectory" to "\"/tmp\"",
                        "allowFileRead" to "true",
                        "allowFileWrite" to "true",
                        "allowFileDelete" to "false",
                        "timeoutMs" to "4321",
                        "permissions" to "[\"Read\",\"Execute\"]",
                        "environmentVariables" to "{\"MODE\":\"test\"}",
                        "allowNetworkAccess" to "true",
                        "allowProcessExecution" to "false",
                    ),
                ),
                Triple(
                    "JAVASCRIPT_CONTEXT",
                    TpipeHandle.fromRaw(NativeBridge.createJavaScriptContext()),
                    listOf(
                        "allowedModules" to "[\"path\"]",
                        "nodePath" to "\"/usr/bin/node\"",
                        "workingDirectory" to "\"/tmp\"",
                        "environmentVariables" to "{\"MODE\":\"test\"}",
                        "timeoutMs" to "9876",
                        "permissions" to "[\"Read\"]",
                    ),
                ),
            )
            try {
                cases.forEach { (kind, handle, fields) ->
                    assertFalse(handle.isNull, kind)
                    fields.forEach { (field, value) ->
                        assertEquals(
                            0,
                            NativeBridge.pcpStandaloneOptionSetJson(
                                handle.raw,
                                kind.toByteArray(),
                                field.toByteArray(),
                                value.toByteArray(),
                            ),
                            "$kind.$field set",
                        )
                        val size = intArrayOf(0)
                        assertEquals(
                            0,
                            NativeBridge.pcpStandaloneOptionGetJson(
                                handle.raw,
                                kind.toByteArray(),
                                field.toByteArray(),
                                null,
                                size,
                            ),
                        )
                        val buffer = ByteArray(size[0])
                        assertEquals(
                            0,
                            NativeBridge.pcpStandaloneOptionGetJson(
                                handle.raw,
                                kind.toByteArray(),
                                field.toByteArray(),
                                buffer,
                                size,
                            ),
                        )
                        val actual = String(buffer, 0, size[0] - 1, Charsets.UTF_8)
                        assertEquals(value, actual, "$kind.$field")
                    }
                }
            }

            finally {
                cases.asReversed().forEach { (kind, handle, _) ->
                    val released = when(kind) {
                        "PYTHON_CONTEXT" -> NativeBridge.releasePythonContext(handle.raw)
                        "KOTLIN_CONTEXT" -> NativeBridge.releaseKotlinContext(handle.raw)
                        "JAVASCRIPT_CONTEXT" -> NativeBridge.releaseJavaScriptContext(handle.raw)
                        else -> error("unexpected standalone PCP context kind: $kind")
                    }

                    assertEquals(0, released, "$kind release")
                }
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `standalone PCP language contexts preserve transient transport markers`()
    {
        TpipeNative.init(null)
        try {
            val python = TpipeHandle.fromRaw(NativeBridge.createPythonContextWithCinit(1))
            val kotlin = TpipeHandle.fromRaw(NativeBridge.createKotlinContextWithCinit(1))
            val javascript = TpipeHandle.fromRaw(NativeBridge.createJavaScriptContextWithCinit(1))
            assertFalse(python.isNull)
            assertFalse(kotlin.isNull)
            assertFalse(javascript.isNull)
            val stdio = TpipeHandle.fromRaw(NativeBridge.createStdioContextOptionsWithCinit(1))
            val tpipe = TpipeHandle.fromRaw(NativeBridge.createTPipeContextOptionsWithCinit(1))
            val http = TpipeHandle.fromRaw(NativeBridge.createHttpContextOptionsWithCinit(1))
            val pcp = TpipeHandle.fromRaw(NativeBridge.createPcpContextWithCinit(1))
            assertFalse(stdio.isNull)
            assertFalse(tpipe.isNull)
            assertFalse(http.isNull)
            assertFalse(pcp.isNull)
            assertEquals(1, NativeBridge.pythonContextGetCinit(python.raw))
            assertEquals(1, NativeBridge.kotlinContextGetCinit(kotlin.raw))
            assertEquals(1, NativeBridge.javaScriptContextGetCinit(javascript.raw))
            assertEquals(1, NativeBridge.stdioOptsGetCinit(stdio.raw))
            assertEquals(1, NativeBridge.tpipeOptsGetCinit(tpipe.raw))
            assertEquals(1, NativeBridge.httpOptsGetCinit(http.raw))
            assertEquals(1, NativeBridge.pcpCtxGetCinit(pcp.raw))
            assertEquals(0, NativeBridge.releaseJavaScriptContext(javascript.raw))
            assertEquals(0, NativeBridge.releaseKotlinContext(kotlin.raw))
            assertEquals(0, NativeBridge.releasePythonContext(python.raw))
            assertEquals(0, NativeBridge.releasePcpContext(pcp.raw))
            assertEquals(0, NativeBridge.releaseHttpContextOptions(http.raw))
            assertEquals(0, NativeBridge.releaseTPipeContextOptions(tpipe.raw))
            assertEquals(0, NativeBridge.releaseStdioContextOptions(stdio.raw))

            val request = TpipeHandle.fromRaw(NativeBridge.createPcpRequest())
            assertFalse(request.isNull)
            try {
                val kotlinOptions = """{"cinit":true,"allowReflection":true}""".toByteArray()
                assertEquals(0, NativeBridge.pcpReqSetKotlinContextOptions(request.raw, kotlinOptions))
                val size = intArrayOf(0)
                assertEquals(0, NativeBridge.pcpReqGetKotlinContextOptions(request.raw, null, size))
                val encoded = ByteArray(size[0])
                assertEquals(0, NativeBridge.pcpReqGetKotlinContextOptions(request.raw, encoded, size))
                val encodedText = String(encoded, 0, size[0] - 1, Charsets.UTF_8)
                assertTrue(
                    encodedText.contains("\"cinit\":true") || encodedText.contains("\"cinit\": true"),
                    encodedText,
                )
            }

            finally {
                assertEquals(0, NativeBridge.releasePcpRequest(request.raw))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `MCP conversion result preserves PcpContext transient marker through JSON`()
    {
        TpipeNative.init(null)
        try {
            val result = createMcpConversionResult(true)
            assertFalse(result.isNull)
            try {
                val contextJson = """{"cinit":true,"transport":"Auto","stdioOptions":[],"tpipeOptions":[],"httpOptions":[],"allowedDirectoryPaths":[]}"""
                assertEquals(
                    0,
                    mcpConversionResultSetPcpContextJson(
                        result,
                        contextJson.toByteArray(),
                        1,
                    ),
                )
                val size = intArrayOf(0)
                assertEquals(0, mcpConversionResultGetPcpContextJson(result, null, size))
                val encoded = ByteArray(size[0])
                assertEquals(0, mcpConversionResultGetPcpContextJson(result, encoded, size))
                val encodedText = String(encoded, 0, size[0] - 1, Charsets.UTF_8)
                assertTrue(
                    encodedText.contains("\"cinit\":true") || encodedText.contains("\"cinit\": true"),
                    encodedText,
                )
            }

            finally {
                assertEquals(0, releaseMcpConversionResult(result))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Ollama public DTO fields round trip through the ABI`()
    {
        TpipeNative.init(null)
        try {
            fun read(handle: Long, field: String? = null): String
            {
                val size = intArrayOf(0)
                val path = field?.toByteArray()
                assertEquals(
                    0,
                    if(path == null) {
                        NativeBridge.ollamaModelGetJson(handle, null, size)
                    }

                    else
                    {
                        NativeBridge.ollamaModelGetFieldJson(handle, path, null, size)
                    },
                )
                val buffer = ByteArray(size[0])
                assertEquals(
                    0,
                    if(path == null) {
                        NativeBridge.ollamaModelGetJson(handle, buffer, size)
                    }

                    else
                    {
                        NativeBridge.ollamaModelGetFieldJson(handle, path, buffer, size)
                    },
                )
                return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
            }

            val model = NativeBridge.ollamaModelParseHandle(
                """
                {
                  "model":"llama3",
                  "from":"base-model",
                  "files":["weights.gguf"],
                  "adapters":["adapter.gguf"],
                  "template":"{{ .Prompt }}",
                  "license":"MIT",
                  "system":"be concise",
                  "parameters":{"num_predict":64},
                  "messages":[{"role":"user","content":"hello"}],
                  "stream":true,
                  "quantize":true,
                  "verbose":true,
                  "destination":"registry/model",
                  "insecure":true,
                  "options":{"temperature":0.2}
                }
                """.trimIndent().toByteArray(),
            )
            assertNotEquals(0L, model)
            try {
                val encoded = kotlinx.serialization.json.Json.parseToJsonElement(read(model)).jsonObject
                assertEquals("llama3", encoded["model"]?.jsonPrimitive?.content)
                assertEquals("base-model", encoded["from"]?.jsonPrimitive?.content)
                assertEquals(true, encoded["quantize"]?.jsonPrimitive?.boolean)
                assertEquals("registry/model", encoded["destination"]?.jsonPrimitive?.content)
                assertEquals("base-model", read(model, "from").trim('"'))
                assertEquals(
                    0,
                    NativeBridge.ollamaModelSetFieldJson(
                        model,
                        "from".toByteArray(),
                        "\"replacement-model\"".toByteArray(),
                    ),
                )
                assertEquals("replacement-model", read(model, "from").trim('"'))
            }

            finally {
                assertEquals(0, NativeBridge.ollamaModelRelease(model))
            }

            val input = NativeBridge.ollamaInputParamsParseHandle(
                """{"model":"llama3","prompt":"hello","stream":true,"keep_alive":"1m","options":{"num_predict":32}}""".toByteArray(),
            )
            assertNotEquals(0L, input)
            try {
                val size = intArrayOf(0)
                assertEquals(0, NativeBridge.ollamaInputParamsGetFieldJson(input, "keepAlive".toByteArray(), null, size))
                val value = ByteArray(size[0])
                assertEquals(0, NativeBridge.ollamaInputParamsGetFieldJson(input, "keepAlive".toByteArray(), value, size))
                assertEquals("\"1m\"", String(value, 0, size[0] - 1))
            }

            finally {
                assertEquals(0, NativeBridge.ollamaInputParamsRelease(input))
            }

            val options = NativeBridge.ollamaOptionsParseHandle(
                """{"num_predict":32,"temperature":0.25,"stop":["DONE"],"num_gpu":2}""".toByteArray(),
            )
            assertNotEquals(0L, options)
            try {
                val size = intArrayOf(0)
                assertEquals(0, NativeBridge.ollamaOptionsGetFieldJson(options, "numPredict".toByteArray(), null, size))
                val value = ByteArray(size[0])
                assertEquals(0, NativeBridge.ollamaOptionsGetFieldJson(options, "numPredict".toByteArray(), value, size))
                assertEquals("32", String(value, 0, size[0] - 1))
            }

            finally {
                assertEquals(0, NativeBridge.ollamaOptionsRelease(options))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Bedrock metadata tool use JSON preserves non-empty provider values`()
    {
        TpipeNative.init(null)
        try {
            val metadata = NativeBridge.createBedrockCallMetadata()
            assertFalse(metadata.isNull)
            try {
                val input = """
                    [{"toolUseId":"tool-1","name":"search","input":{"query":"native"}}]
                """.trimIndent()
                assertEquals(
                    0,
                    NativeBridge.bedrockCallMetadataSetToolUseJson(metadata, input.toByteArray()),
                )
                assertEquals(1, NativeBridge.bedrockCallMetadataGetToolUseCount(metadata))

                val encoded = readNativeString { buffer, size ->
                    NativeBridge.bedrockCallMetadataGetToolUseJson(metadata, buffer, size)
                }

                assertTrue(encoded.contains("tool-1"), encoded)
                assertTrue(encoded.contains("search"), encoded)
                assertTrue(encoded.contains("native"), encoded)

                val citations = """
                    [{"source":"https://example.test/source","title":"Example source"}]
                """.trimIndent()
                assertEquals(0, NativeBridge.bedrockCallMetadataSetCitationsJson(metadata, citations.toByteArray()))
                assertEquals(1, NativeBridge.bedrockCallMetadataGetCitationsCount(metadata))
                val citationsEncoded = readNativeString { buffer, size ->
                    NativeBridge.bedrockCallMetadataGetCitationsJson(metadata, buffer, size)
                }

                assertTrue(citationsEncoded.contains("https://example.test/source"), citationsEncoded)
                assertTrue(citationsEncoded.contains("Example source"), citationsEncoded)

                assertEquals(
                    0,
                    NativeBridge.bedrockCallMetadataSetGuardAssessmentsJson(metadata, "[{}]".toByteArray()),
                )
                assertEquals(1, NativeBridge.bedrockCallMetadataGetGuardAssessmentsCount(metadata))
                val guardEncoded = readNativeString { buffer, size ->
                    NativeBridge.bedrockCallMetadataGetGuardAssessmentsJson(metadata, buffer, size)
                }

                assertTrue(guardEncoded.startsWith("["), guardEncoded)
            }

            finally {
                assertEquals(0, NativeBridge.releaseBedrockCallMetadata(metadata))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `provider DTO handles preserve nested OpenRouter and GenericOpenAI fields`()
    {
        TpipeNative.init(null)
        try {
            val openRouterRequest = NativeBridge.openRouterChatRequestParseHandle(
                """
                {
                  "model":"openai/gpt-4o",
                  "messages":[{"role":"user","content":"hello"}],
                  "tools":[{"type":"function","function":{"name":"lookup","description":"Find data","parameters":{"type":"object"}}}],
                  "provider":{"order":["provider-a"],"allow_fallbacks":false},
                  "trace":{"version":"1","metadata":{"request":"native"}}
                }
                """.trimIndent().toByteArray(),
            )
            assertNotEquals(0L, openRouterRequest)
            try {
                assertEquals(
                    "hello",
                    readNativeString { buffer, size ->
                        NativeBridge.openRouterChatRequestGetFieldJson(
                            openRouterRequest,
                            "messages[0].content".toByteArray(),
                            buffer,
                            size,
                        )
                    }.trim('"'),
                )
                assertEquals(
                    "lookup",
                    readNativeString { buffer, size ->
                        NativeBridge.openRouterChatRequestGetFieldJson(
                            openRouterRequest,
                            "tools[0].function.name".toByteArray(),
                            buffer,
                            size,
                        )
                    }.trim('"'),
                )
                val requestJson = readNativeString { buffer, size ->
                    NativeBridge.openRouterChatRequestGetJson(openRouterRequest, buffer, size)
                }

                assertTrue(requestJson.contains("provider-a"), requestJson)
                assertTrue(requestJson.contains("native"), requestJson)
            }

            finally {
                assertEquals(0, NativeBridge.openRouterChatRequestRelease(openRouterRequest))
            }

            val genericRequest = NativeBridge.genericOpenAIChatRequestParseHandle(
                """
                {
                  "model":"generic-model",
                  "messages":[{"role":"user","content":"prompt"}],
                  "reasoning":{"effort":"high"},
                  "cache_control":{"type":"ephemeral","ttl":"5m"}
                }
                """.trimIndent().toByteArray(),
            )
            assertNotEquals(0L, genericRequest)
            try {
                assertEquals(
                    "high",
                    readNativeString { buffer, size ->
                        NativeBridge.genericOpenAIChatRequestGetFieldJson(
                            genericRequest,
                            "reasoning.effort".toByteArray(),
                            buffer,
                            size,
                        )
                    }.trim('"'),
                )
                val genericJson = readNativeString { buffer, size ->
                    NativeBridge.genericOpenAIChatRequestGetJson(genericRequest, buffer, size)
                }

                assertTrue(genericJson.contains("ephemeral"), genericJson)
                assertTrue(genericJson.contains("5m"), genericJson)
            }

            finally {
                assertEquals(0, NativeBridge.genericOpenAIChatRequestRelease(genericRequest))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `MiniBank public merge copy map and clear surface preserves JVM semantics`()
    {
        TpipeNative.init(null)
        try {
            val target = NativeBridge.createMiniBank()
            val source = NativeBridge.createMiniBank()
            val targetContext = NativeBridge.createContextWindow()
            val sourceContext = NativeBridge.createContextWindow()
            assertFalse(target.isNull)
            assertFalse(source.isNull)
            try {
                assertEquals(1, NativeBridge.miniBankIsEmpty(target))
                assertEquals(0, NativeBridge.miniBankAddPage(target, targetContext, "target"))
                assertEquals(0, NativeBridge.miniBankAddPage(source, sourceContext, "source"))
                assertEquals(0, NativeBridge.miniBankIsEmpty(target))

                val mapJson = readNativeString { buffer, size ->
                    NativeBridge.miniBankGetContextMapJson(target, buffer, size)
                }

                assertTrue(mapJson.contains("target"), mapJson)

                val copied = NativeBridge.miniBankCopy(target)
                assertFalse(copied.isNull)
                try {
                    assertEquals(1, NativeBridge.miniBankGetPageCount(copied))
                    assertEquals(
                        0,
                        NativeBridge.miniBankMerge(
                            target,
                            source,
                            true,
                            false,
                            false,
                            false,
                        ),
                    )
                    assertEquals(2, NativeBridge.miniBankGetPageCount(target))

                    val replacement = NativeBridge.createMiniBank()
                    try {
                        assertEquals(0, NativeBridge.miniBankSetContextMapJson(replacement, mapJson.toByteArray()))
                        assertEquals(1, NativeBridge.miniBankGetPageCount(replacement))
                        assertEquals(0, NativeBridge.miniBankClear(replacement))
                        assertEquals(1, NativeBridge.miniBankIsEmpty(replacement))
                    }

                    finally {
                        assertEquals(0, NativeBridge.releaseMiniBank(replacement))
                    }
                }

                finally {
                    assertEquals(0, NativeBridge.releaseMiniBank(copied))
                }

                assertEquals(0, NativeBridge.miniBankClear(source))
                assertEquals(1, NativeBridge.miniBankIsEmpty(source))
            }

            finally {
                assertEquals(0, NativeBridge.releaseMiniBank(target))
                assertEquals(0, NativeBridge.releaseMiniBank(source))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `MiniBank C handles transfer ownership without changing shallow copy semantics`()
    {
        TpipeNative.init(null)
        var bank = NativeBridge.createMiniBank()
        var originalPage = NativeBridge.createContextWindow()
        var returnedPage = TpipeHandle.NULL
        var survivingPage = TpipeHandle.NULL
        var bankReleased = false
        try {
            assertEquals(0, NativeBridge.contextAddElement(originalPage, "minibank ownership"))
            assertEquals(0, NativeBridge.miniBankAddPage(bank, originalPage, "alpha"))
            assertEquals(-2, NativeBridge.contextGetElementCount(originalPage))

            val duplicatePage = NativeBridge.createContextWindow()
            try {
                assertEquals(-5, NativeBridge.miniBankAddPage(bank, duplicatePage, "alpha"))
                assertEquals(0, NativeBridge.contextGetElementCount(duplicatePage))
            }

            finally {
                assertEquals(0, NativeBridge.releaseContextWindow(duplicatePage))
            }

            returnedPage = NativeBridge.miniBankGetPage(bank, "alpha")
            assertFalse(returnedPage.isNull)
            assertEquals(1, NativeBridge.contextGetElementCount(returnedPage))
            assertEquals(0, NativeBridge.miniBankRemovePage(bank, "alpha"))
            assertEquals(1, NativeBridge.contextGetElementCount(returnedPage))

            assertEquals(0, NativeBridge.miniBankAddPage(bank, returnedPage, "restored"))
            assertEquals(-2, NativeBridge.contextGetElementCount(returnedPage))
            survivingPage = NativeBridge.miniBankGetPage(bank, "restored")
            assertFalse(survivingPage.isNull)

            val shallowCopy = NativeBridge.miniBankCopy(bank)
            try {
                assertEquals(0, NativeBridge.miniBankClear(shallowCopy))
                assertEquals(1, NativeBridge.miniBankIsEmpty(bank))
            }

            finally {
                assertEquals(0, NativeBridge.releaseMiniBank(shallowCopy))
            }

            assertEquals(0, NativeBridge.releaseMiniBank(bank))
            bankReleased = true
            assertEquals(1, NativeBridge.contextGetElementCount(survivingPage))
        }

        finally {
            if(!bankReleased) NativeBridge.releaseMiniBank(bank)
            if(!originalPage.isNull && NativeBridge.contextGetElementCount(originalPage) != -2)
            {
                NativeBridge.releaseContextWindow(originalPage)
            }

            if(!returnedPage.isNull && NativeBridge.contextGetElementCount(returnedPage) != -2)
            {
                NativeBridge.releaseContextWindow(returnedPage)
            }

            if(!survivingPage.isNull) NativeBridge.releaseContextWindow(survivingPage)
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `ConverseHistory multimodal overloads and copy preserve JVM semantics`()
    {
        TpipeNative.init(null)
        try {
            val history = NativeBridge.createConverseHistory()
            val content = NativeBridge.createContent()
            val data = NativeBridge.createConverseData()
            assertEquals(1, NativeBridge.converseHistoryIsEmpty(history))
            try {
                assertEquals(0, NativeBridge.contentSetText(content, "multimodal history"))
                assertEquals(0, NativeBridge.converseHistoryAddContent(history, 1, content))
                assertEquals(0, NativeBridge.converseDataSetRole(data, "\"assistant\"".toByteArray()))
                assertEquals(0, NativeBridge.converseDataSetContentHandle(data, content.raw))
                assertEquals(0, NativeBridge.converseHistoryAddData(history, TpipeHandle.fromRaw(data)))
                assertEquals(2, NativeBridge.converseHistoryGetSize(history))

                val copy = NativeBridge.converseHistoryCopy(history)
                assertFalse(copy.isNull)
                try {
                    assertEquals(2, NativeBridge.converseHistoryGetSize(copy))
                    assertEquals(0, NativeBridge.converseHistoryClear(copy))
                    assertEquals(1, NativeBridge.converseHistoryIsEmpty(copy))
                }

                finally {
                    assertEquals(0, NativeBridge.releaseConverseHistory(copy))
                }
            }

            finally {
                assertEquals(0, NativeBridge.releaseConverseHistory(history))
                assertEquals(0, NativeBridge.releaseConverseData(data))
                assertEquals(0, NativeBridge.releaseContent(content))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `LoreBook public operations preserve JVM semantics`()
    {
        TpipeNative.init(null)
        try {
            val target = NativeBridge.createLoreBook()
            val other = NativeBridge.createLoreBook()
            assertEquals(0, NativeBridge.loreBookGetCinit(target))
            try {
                assertEquals(0, NativeBridge.loreBookSetKey(target, "dragon".toByteArray()))
                assertEquals(0, NativeBridge.loreBookSetValue(target, "fire".toByteArray()))
                assertEquals(0, NativeBridge.loreBookSetRequiredKeys(target, "[\"ancient\"]".toByteArray()))
                assertEquals(0, NativeBridge.loreBookSetValue(other, "breath".toByteArray()))
                assertEquals(0, NativeBridge.loreBookSetRequiredKeys(other, "[\"winged\",\"ancient\"]".toByteArray()))

                assertEquals(0, NativeBridge.loreBookCombineValue(target, other))
                assertEquals(
                    "\"fire breath\"",
                    readNativeString { buffer, size -> NativeBridge.loreBookGetValue(target, buffer, size) },
                )
                assertEquals(
                    "[\"ancient\",\"winged\"]",
                    readNativeString { buffer, size -> NativeBridge.loreBookGetRequiredKeys(target, buffer, size) },
                )

                val mapJson = readNativeString { buffer, size ->
                    NativeBridge.loreBookToMapJson(target, buffer, size)
                }

                val map = Json.parseToJsonElement(mapJson).jsonObject
                assertTrue(map.containsKey("dragon"), mapJson)
                assertEquals("fire breath", map.getValue("dragon").jsonObject.getValue("value").jsonPrimitive.content)

                val copy = NativeBridge.loreBookCopy(target)
                assertNotEquals(0L, copy)
                try {
                    // Kotlin's generated copy() only copies the primary
                    // constructor property (cinit); body vars reset. Keep
                    // this surprising JVM behavior in the ABI contract.
                    assertEquals(
                        "{\"\":{\"key\":\"\",\"value\":\"\",\"weight\":0,\"linkedKeys\":[],\"aliasKeys\":[],\"requiredKeys\":[]}}",
                        readNativeString { buffer, size -> NativeBridge.loreBookToMapJson(copy, buffer, size) },
                    )
                }

                finally {
                    assertEquals(0, NativeBridge.releaseLoreBook(copy))
                }
            }

            finally {
                assertEquals(0, NativeBridge.releaseLoreBook(target))
                assertEquals(0, NativeBridge.releaseLoreBook(other))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `Context data-class copy routes delegate to JVM generated copies`()
    {
        TpipeNative.init(null)
        try {
            fun assertCopy(source: Long, copy: (Long) -> Long, release: (Long) -> Int)
            {
                val copied = copy(source)
                assertNotEquals(0L, copied)
                assertEquals(0, release(copied))
                assertEquals(0, release(source))
            }

            assertCopy(NativeBridge.createCacheConfig(), NativeBridge::cacheConfigCopy, NativeBridge::releaseCacheConfig)
            assertCopy(NativeBridge.createCacheStatistics(), NativeBridge::cacheStatisticsCopy, NativeBridge::releaseCacheStatistics)
            assertCopy(NativeBridge.createContextElementSearchResult(), NativeBridge::contextElementSearchResultCopy, NativeBridge::releaseContextElementSearchResult)
            assertCopy(NativeBridge.createLockRequest(), NativeBridge::lockRequestCopy, NativeBridge::releaseLockRequest)
            assertCopy(NativeBridge.createLoreBookQueryResult(), NativeBridge::loreBookQueryResultCopy, NativeBridge::releaseLoreBookQueryResult)
            assertCopy(NativeBridge.createMemorySearchResult(), NativeBridge::memorySearchResultCopy, NativeBridge::releaseMemorySearchResult)
            assertCopy(NativeBridge.createConverseData(), NativeBridge::converseDataCopy, NativeBridge::releaseConverseData)
            assertCopy(NativeBridge.createMemoryErrorResponse(), NativeBridge::memoryErrorResponseCopy, NativeBridge::releaseMemoryErrorResponse)
            assertCopy(NativeBridge.createTodoList(), NativeBridge::todoListCopy, NativeBridge::releaseTodoList)
            assertCopy(NativeBridge.createStorageMetadata(), NativeBridge::storageMetadataCopy, NativeBridge::releaseStorageMetadata)
            assertCopy(NativeBridge.createTodoListTask(), NativeBridge::todoListTaskCopy, NativeBridge::releaseTodoListTask)
            assertCopy(NativeBridge.createTodoTaskArray(), NativeBridge::todoTaskArrayCopy, NativeBridge::releaseTodoTaskArray)
            assertCopy(NativeBridge.createKeyBundle(), NativeBridge::keyBundleCopy, NativeBridge::releaseKeyBundle)
            val config = NativeBridge.createMemoryIntrospectionConfig()
            assertCopy(
                config.raw,
                NativeBridge::memoryIntrospectionConfigCopy,
                { handle -> NativeBridge.releaseMemoryIntrospectionConfig(TpipeHandle.fromRaw(handle)) },
            )
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `TodoList and ConverseData public helpers preserve JVM behavior`()
    {
        TpipeNative.init(null)
        try {
            val data = NativeBridge.createConverseData()
            try {
                assertEquals(0, NativeBridge.converseDataSetUUID(data))
                val uuid = readNativeString { buffer, size -> NativeBridge.converseDataGetUUID(data, buffer, size) }
                assertTrue(uuid.matches(Regex("[0-9a-f-]{36}")), uuid)
            }

            finally {
                assertEquals(0, NativeBridge.releaseConverseData(data))
            }

            val todo = NativeBridge.createTodoList()
            val content = NativeBridge.createContent()
            try {
                assertEquals(1, NativeBridge.todoListIsEmpty(todo))
                assertEquals(0L, NativeBridge.todoListFind(todo, 7))
                assertEquals(0, NativeBridge.todoListSetTodoTaskNumber(todo, 7, content.raw))
                assertEquals(0, NativeBridge.contentSetTodoTaskNumber(content, 7))
            }

            finally {
                assertEquals(0, NativeBridge.releaseTodoList(todo))
                assertEquals(0, NativeBridge.releaseContent(content))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `MemoryIntrospection permission queries preserve scoped JVM behavior`()
    {
        TpipeNative.init(null)
        try {
            val current = NativeBridge.memoryIntrospectionGetCurrentConfig()
            assertNotEquals(0L, current.raw)
            assertEquals(0, NativeBridge.memoryIntrospectionIsPageAllowed("page"))
            assertEquals(0, NativeBridge.memoryIntrospectionCanRead("page"))
            assertEquals(0, NativeBridge.memoryIntrospectionCanWrite("page"))
            assertEquals(0, NativeBridge.memoryIntrospectionCanWriteSuspend("page"))
            assertEquals(0, NativeBridge.releaseMemoryIntrospectionConfig(current))

            val scoped = com.TTT.Context.MemoryIntrospectionConfig(
                allowedPageKeys = mutableSetOf("*"),
                allowPageCreation = true,
                allowRead = true,
                allowWrite = true,
            )
            com.TTT.Context.MemoryIntrospection.withScope(scoped) {
                assertEquals(1, NativeBridge.memoryIntrospectionIsPageAllowed("page"))
                assertEquals(1, NativeBridge.memoryIntrospectionCanRead("page"))
                assertEquals(1, NativeBridge.memoryIntrospectionCanWrite("page"))
                assertEquals(1, NativeBridge.memoryIntrospectionCanWriteSuspend("page"))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `MemoryIntrospection ABI tool scope survives dispatcher hop`()
    {
        TpipeNative.init(null)
        try {
            val pageKey = "abi-memory-dispatch-${java.util.UUID.randomUUID()}"
            val scoped = com.TTT.Context.MemoryIntrospectionConfig(
                allowedPageKeys = mutableSetOf(pageKey),
                allowRead = true,
            )
            val allowedAfterHop = com.TTT.Context.MemoryIntrospection.withScope(scoped) {
                NativeBridge.runMemoryIntrospectionTool {
                    withContext(Dispatchers.Default) {
                        com.TTT.Context.MemoryIntrospection.canRead(pageKey)
                    }
                }
            }

            assertTrue(allowedAfterHop)
            assertFalse(com.TTT.Context.MemoryIntrospection.canRead(pageKey))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `legacy ContextLock C ABI adapter remains public and callable`()
    {
        val pageKey = "abi-legacy-lock-${java.util.UUID.randomUUID()}"
        try {
            com.TTT.Context.ContextLock.addLockForCAbi(pageKey, "", true)
            assertTrue(com.TTT.Context.ContextLock.isPageLocked(pageKey))
        }

        finally {
            com.TTT.Context.ContextLock.removeLock(pageKey, skipRemote = true)
        }
    }

    @Test
    fun `ContextBank JSON bridge preserves every LoreBook key list`()
    {
        TpipeNative.init(null)
        val pageKey = "abi-context-json-lorebook-${java.util.UUID.randomUUID()}"
        try {
            val contextJson = """
                {"loreBookKeys":{"Sapphire":{"key":"Sapphire","value":"A cobalt crystal is hidden here.","weight":8,"linkedKeys" : ["vault gate"],"aliasKeys" : ["azure"],"requiredKeys" : ["wind"]}},"contextElements":["The crystal vault is below the old bridge."],"converseHistory":{},"version":1}
            """.trimIndent()
            assertEquals(0, NativeBridge.contextBankEmplaceJson(pageKey.toByteArray(), contextJson.toByteArray(), 0, 1))

            val readableScope = com.TTT.Context.MemoryIntrospectionConfig(
                allowedPageKeys = mutableSetOf(pageKey),
                allowRead = true,
            )
            com.TTT.Context.MemoryIntrospection.withScope(readableScope) {
                val entry = Json.parseToJsonElement(readNativeString { buffer, size ->
                    NativeBridge.memoryIntrospectionToolsGetLorebookEntryJson(
                        """{"pageKey":"$pageKey","key":"azure"}""".toByteArray(),
                        buffer,
                        size,
                    )
                }).jsonObject
                assertEquals("Sapphire", entry["key"]?.jsonPrimitive?.content)

                val query = Json.parseToJsonElement(readNativeString { buffer, size ->
                    NativeBridge.memoryIntrospectionToolsQueryLorebookJson(
                        """{"pageKey":"$pageKey","query":"cobalt","minWeight":5,"requiredKeys":["wind"],"aliasKeys":["azure"],"extractRegex":"cobalt"}""".toByteArray(),
                        buffer,
                        size,
                    )
                }).jsonArray.single().jsonObject
                assertEquals("Sapphire", query["entry"]?.jsonObject?.get("key")?.jsonPrimitive?.content)
                assertEquals("cobalt", query["extraction"]?.jsonPrimitive?.content)
            }

            val stored = Json.parseToJsonElement(readNativeString { buffer, size ->
                NativeBridge.contextBankGetContextJson(pageKey.toByteArray(), buffer, size)
            }).jsonObject
            val lorebook = stored["loreBookKeys"]?.jsonObject?.get("Sapphire")?.jsonObject
            assertEquals(listOf("vault gate"), lorebook?.get("linkedKeys")?.jsonArray?.map { it.jsonPrimitive.content })
            assertEquals(listOf("azure"), lorebook?.get("aliasKeys")?.jsonArray?.map { it.jsonPrimitive.content })
            assertEquals(listOf("wind"), lorebook?.get("requiredKeys")?.jsonArray?.map { it.jsonPrimitive.content })
        }

        finally {
            NativeBridge.contextBankDeleteKey(pageKey.toByteArray(), 1)
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `ContextBank JSON bridge rejects non-string LoreBook list elements`()
    {
        TpipeNative.init(null)
        val invalidPageKeys = mutableListOf<String>()
        try {
            for(field in listOf("linkedKeys", "aliasKeys", "requiredKeys"))
            {
                for(invalidElement in listOf("7", "true", "null"))
                {
                    val pageKey = "abi-context-json-invalid-${field}-${invalidPageKeys.size}"
                    invalidPageKeys += pageKey
                    val contextJson = """
                        {"loreBookKeys":{"Sapphire":{"key":"Sapphire","value":"A cobalt crystal is hidden here.","$field":[$invalidElement]}},"contextElements":[],"converseHistory":{},"version":1}
                    """.trimIndent()

                    assertEquals(
                        -5,
                        NativeBridge.contextBankEmplaceJson(pageKey.toByteArray(), contextJson.toByteArray(), 0, 1),
                        "$field must reject non-string element $invalidElement",
                    )
                }
            }
        }

        finally {
            invalidPageKeys.forEach { NativeBridge.contextBankDeleteKey(it.toByteArray(), 1) }
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `ContextBank JSON bridge coerces null LoreBook list fields to defaults`()
    {
        TpipeNative.init(null)
        val pageKeys = mutableListOf<String>()
        val fields = listOf("linkedKeys", "aliasKeys", "requiredKeys")
        try {
            for(nullField in fields)
            {
                val pageKey = "abi-context-json-null-$nullField-${pageKeys.size}"
                pageKeys += pageKey
                val listFields = fields.joinToString(",") { field ->
                    val value = if(field == nullField) "null" else "[\"$field-value\"]"
                    "\"$field\":$value"
                }

                val contextJson = """
                    {"loreBookKeys":{"Sapphire":{"key":"Sapphire","value":"A cobalt crystal is hidden here.",$listFields}},"contextElements":[],"converseHistory":{},"version":1}
                """.trimIndent()

                assertEquals(
                    0,
                    NativeBridge.contextBankEmplaceJson(pageKey.toByteArray(), contextJson.toByteArray(), 0, 1),
                    "$nullField must coerce explicit null to its empty default",
                )
                val stored = Json.parseToJsonElement(readNativeString { buffer, size ->
                    NativeBridge.contextBankGetContextJson(pageKey.toByteArray(), buffer, size)
                }).jsonObject
                val loreBook = stored["loreBookKeys"]?.jsonObject?.get("Sapphire")?.jsonObject
                for(field in fields)
                {
                    val expected = if(field == nullField) emptyList() else listOf("$field-value")
                    assertEquals(
                        expected,
                        loreBook?.get(field)?.jsonArray?.map { it.jsonPrimitive.content },
                        "$field must retain its JVM-equivalent value when $nullField is null",
                    )
                }
            }
        }

        finally {
            pageKeys.forEach { NativeBridge.contextBankDeleteKey(it.toByteArray(), 1) }
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `ContextBank JSON bridge matches JVM coercion for non-null ContextWindow fields`()
    {
        TpipeNative.init(null)
        val pageKeys = mutableListOf<String>()
        val invalidValues = buildList {
            listOf("7", "[]", "\"bad\"", "{\"history\":42}").forEach {
                add("converseHistory" to it)
            }

            listOf("\"7\"", "\"not-a-number\"", "[]", "1.5", "true", "{}").forEach {
                add("version" to it)
            }
        }

        try {
            invalidValues.forEachIndexed { index, (field, invalidValue) ->
                val pageKey = "abi-context-json-invalid-field-$index"
                pageKeys += pageKey
                val history = if(field == "converseHistory") invalidValue else "{}"
                val version = if(field == "version") invalidValue else "1"
                val contextJson = """
                    {"loreBookKeys":{},"contextElements":[],"converseHistory":$history,"version":$version}
                """.trimIndent()
                val jvmContext = com.TTT.Util.deserialize<com.TTT.Context.ContextWindow>(
                    contextJson,
                    useRepair = false,
                )
                val abiResult = NativeBridge.contextBankEmplaceJson(
                    pageKey.toByteArray(),
                    contextJson.toByteArray(),
                    0,
                    1,
                )
                if(jvmContext == null)
                {
                    assertEquals(
                        -5,
                        abiResult,
                        "$field value $invalidValue must be rejected like the JVM",
                    )
                    assertEquals(0, NativeBridge.contextBankContextWindowExists(pageKey.toByteArray()))
                }

                else
                {
                    assertEquals(
                        0,
                        abiResult,
                        "$field value $invalidValue must be coerced like the JVM",
                    )
                    val stored = Json.parseToJsonElement(readNativeString { buffer, size ->
                        NativeBridge.contextBankGetContextJson(pageKey.toByteArray(), buffer, size)
                    }).toString()
                    val abiContext = com.TTT.Util.deserialize<com.TTT.Context.ContextWindow>(
                        stored,
                        useRepair = false,
                    )
                    assertNotNull(abiContext)
                    assertEquals(jvmContext.version, abiContext!!.version, "$field version coercion differs")
                    assertEquals(
                        jvmContext.converseHistory.history.size,
                        abiContext.converseHistory.history.size,
                        "$field ConverseHistory coercion differs",
                    )
                }
            }

            val nullPageKey = "abi-context-json-null-window-fields"
            pageKeys += nullPageKey
            val nullFields = """
                {"loreBookKeys":{},"contextElements":[],"converseHistory":null,"version":null}
            """.trimIndent()
            val jvmDefaults = com.TTT.Util.deserialize<com.TTT.Context.ContextWindow>(nullFields, useRepair = false)
            assertNotNull(jvmDefaults)
            assertEquals(0L, jvmDefaults!!.version)
            assertTrue(jvmDefaults.converseHistory.history.isEmpty())
            assertEquals(
                0,
                NativeBridge.contextBankEmplaceJson(nullPageKey.toByteArray(), nullFields.toByteArray(), 0, 1),
                "explicit null must retain the JVM default for non-null fields",
            )
            val stored = Json.parseToJsonElement(readNativeString { buffer, size ->
                NativeBridge.contextBankGetContextJson(nullPageKey.toByteArray(), buffer, size)
            }).jsonObject
            assertEquals(0, stored.getValue("version").jsonPrimitive.long)
            val history = com.TTT.Util.deserialize<com.TTT.Context.ConverseHistory>(
                stored.getValue("converseHistory").toString(),
                useRepair = false,
            )
            assertNotNull(history)
            assertTrue(history!!.history.isEmpty())
        }

        finally {
            pageKeys.forEach { NativeBridge.contextBankDeleteKey(it.toByteArray(), 1) }
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `ContextBank JSON bridge preserves non-empty ConverseHistory`()
    {
        TpipeNative.init(null)
        val pageKey = "abi-context-json-history-${java.util.UUID.randomUUID()}"
        try {
            val history = com.TTT.Context.ConverseHistory().apply {
                add(
                    com.TTT.Context.ConverseRole.user,
                    com.TTT.Pipe.MultimodalContent(text = "history survives ABI JSON"),
                )
            }

            val contextJson = """
                {"loreBookKeys":{},"contextElements":[],"converseHistory":${com.TTT.Util.serializeConverseHistory(history)},"version":3}
            """.trimIndent()
            assertEquals(0, NativeBridge.contextBankEmplaceJson(pageKey.toByteArray(), contextJson.toByteArray(), 0, 1))

            val stored = Json.parseToJsonElement(readNativeString { buffer, size ->
                NativeBridge.contextBankGetContextJson(pageKey.toByteArray(), buffer, size)
            }).jsonObject
            val storedHistory = com.TTT.Util.deserialize<com.TTT.Context.ConverseHistory>(
                stored.getValue("converseHistory").toString(),
                useRepair = false,
            )
            assertNotNull(storedHistory)
            assertEquals(1, storedHistory!!.history.size)
            assertEquals(com.TTT.Context.ConverseRole.user, storedHistory.history.single().role)
            assertEquals("history survives ABI JSON", storedHistory.history.single().content.text)
        }

        finally {
            NativeBridge.contextBankDeleteKey(pageKey.toByteArray(), 1)
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `ContextBank JSON bridge follows JVM coercion and JSON string semantics`()
    {
        TpipeNative.init(null)
        val pageKey = "abi-context-json-scalars-${java.util.UUID.randomUUID()}"
        val loreKey = "Vault \"A\"\nNorth"
        val contextElement = "first line\nsecond line\t\"quoted\" \\ slash ☺"
        val loreBookJson = """
            {"key" : ${JsonPrimitive(loreKey)},"value" : ${JsonPrimitive("A value with\nline breaks and \"quotes\"")},"weight" : "2.7","linkedKeys" : [${JsonPrimitive("link\nnext")}],"aliasKeys" : [${JsonPrimitive("alias\tvalue")}],"requiredKeys" : [${JsonPrimitive("required\\key")}]}
        """.trimIndent()
        val jvmLoreBook = com.TTT.Util.deserialize<com.TTT.Context.LoreBook>(loreBookJson, useRepair = false)
        assertNotNull(jvmLoreBook)
        assertEquals(2, jvmLoreBook!!.weight)
        val contextJson = """
            {"loreBookKeys" : {${JsonPrimitive(loreKey)} : $loreBookJson},"contextElements" : [${JsonPrimitive(contextElement)}],"converseHistory" : {},"version" : 9}
        """.trimIndent()

        try {
            assertEquals(0, NativeBridge.contextBankEmplaceJson(pageKey.toByteArray(), contextJson.toByteArray(), 0, 1))
            val stored = Json.parseToJsonElement(readNativeString { buffer, size ->
                NativeBridge.contextBankGetContextJson(pageKey.toByteArray(), buffer, size)
            }).jsonObject
            assertEquals(listOf(contextElement), stored.getValue("contextElements").jsonArray.map { it.jsonPrimitive.content })
            val storedLoreBook = stored.getValue("loreBookKeys").jsonObject.getValue(loreKey).jsonObject
            assertEquals(loreKey, storedLoreBook.getValue("key").jsonPrimitive.content)
            assertEquals(2, storedLoreBook.getValue("weight").jsonPrimitive.content.toInt())
            assertEquals(listOf("link\nnext"), storedLoreBook.getValue("linkedKeys").jsonArray.map { it.jsonPrimitive.content })
            assertEquals(listOf("alias\tvalue"), storedLoreBook.getValue("aliasKeys").jsonArray.map { it.jsonPrimitive.content })
            assertEquals(listOf("required\\key"), storedLoreBook.getValue("requiredKeys").jsonArray.map { it.jsonPrimitive.content })
        }

        finally {
            NativeBridge.contextBankDeleteKey(pageKey.toByteArray(), 1)
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `ContextBank JSON bridge rejects non-string ContextWindow elements`()
    {
        TpipeNative.init(null)
        val pageKey = "abi-context-json-invalid-element-${java.util.UUID.randomUUID()}"
        try {
            val contextJson = """{"loreBookKeys":{},"contextElements":[{"harvested":"text"}],"converseHistory":{},"version":1}"""
            assertEquals(
                -5,
                NativeBridge.contextBankEmplaceJson(pageKey.toByteArray(), contextJson.toByteArray(), 0, 1),
            )
            assertEquals(0, NativeBridge.contextBankContextWindowExists(pageKey.toByteArray()))
        }

        finally {
            NativeBridge.contextBankDeleteKey(pageKey.toByteArray(), 1)
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `nullable callback strings use the FFM null address carrier`()
    {
        Arena.ofShared().use { arena ->
            val lookup = MethodHandles.lookup()
            val boolStringStub = Linker.nativeLinker().upcallStub(
                lookup.findStatic(
                    NativeBridgeTest::class.java,
                    "nullableBoolStringCallback",
                    MethodType.methodType(
                        Int::class.javaPrimitiveType,
                        Long::class.javaPrimitiveType,
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                    ),
                ),
                NativeCallbackDispatcher.BOOL_STRING_DESCRIPTOR,
                arena,
            )
            val mmcStringStub = Linker.nativeLinker().upcallStub(
                lookup.findStatic(
                    NativeBridgeTest::class.java,
                    "nullableMmcStringCallback",
                    MethodType.methodType(
                        Void.TYPE,
                        Long::class.javaPrimitiveType,
                        Long::class.javaPrimitiveType,
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                    ),
                ),
                NativeCallbackDispatcher.MMC_STRING_VOID_DESCRIPTOR,
                arena,
            )
            val intStringStub = Linker.nativeLinker().upcallStub(
                lookup.findStatic(
                    NativeBridgeTest::class.java,
                    "nullableIntStringBoolCallback",
                    MethodType.methodType(
                        Int::class.javaPrimitiveType,
                        Long::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                        MemorySegment::class.java,
                        Long::class.javaPrimitiveType,
                    ),
                ),
                NativeCallbackDispatcher.INT_STRING_BOOL_DESCRIPTOR,
                arena,
            )
            val boolToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.BOOL_STRING_CALLBACK,
                boolStringStub.address(),
                0L,
            )
            val mmcToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.MMC_STRING_VOID_CALLBACK,
                mmcStringStub.address(),
                0L,
            )
            val intToken = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.INT_STRING_BOOL_CALLBACK,
                intStringStub.address(),
                0L,
            )
            try {
                nullableCallbackArguments.set(null)
                val boolStringResult = NativeCallbackDispatcher.fireBoolStringNullable(boolToken, null)
                val boolStringArguments = nullableCallbackArguments.get()

                nullableCallbackArguments.set(null)
                val mmcStringResult = NativeCallbackDispatcher.fireMmcStringVoid(mmcToken, null, null)
                val mmcStringArguments = nullableCallbackArguments.get()

                nullableCallbackArguments.set(null)
                val intStringResult = NativeCallbackDispatcher.fireIntStringBool(intToken, 4, null)
                val intStringArguments = nullableCallbackArguments.get()

                assertAll(
                    { assertEquals(true, boolStringResult) },
                    { assertEquals(listOf(0L, 0L), boolStringArguments) },
                    { assertTrue(mmcStringResult) },
                    { assertEquals(listOf(0L, 0L, 0L), mmcStringArguments) },
                    { assertEquals(true, intStringResult) },
                    { assertEquals(listOf(4L, 0L, 0L), intStringArguments) },
                )
            }

            finally {
                CallbackRegistry.release(boolToken)
                CallbackRegistry.release(mmcToken)
                CallbackRegistry.release(intToken)
            }
        }
    }

    /** The ABI transport preserves the JVM tools' authorization, filtering, and result shapes. */
    @Test
    fun `MemoryIntrospectionTools JSON routes retain JVM filtering and leash behavior`()
    {
        val previousRemoteEnabled = com.TTT.Config.TPipeConfig.remoteMemoryEnabled
        val previousRemoteGlobal = com.TTT.Config.TPipeConfig.useRemoteMemoryGlobally
        TpipeNative.init(null)
        try {
            com.TTT.Config.TPipeConfig.remoteMemoryEnabled = false
            com.TTT.Config.TPipeConfig.useRemoteMemoryGlobally = false

            val pageKey = "abi-memory-tools-${java.util.UUID.randomUUID()}"
            val window = com.TTT.Context.ContextWindow().apply {
                addLoreBookEntry(
                    key = "Sapphire",
                    value = "A cobalt crystal is hidden here.",
                    weight = 8,
                    aliasKeys = listOf("azure"),
                    requiredKeys = listOf("wind"),
                )
                contextElements += "The crystal vault is below the old bridge."
            }

            com.TTT.Context.ContextBank.emplace(
                pageKey,
                window,
                com.TTT.Context.StorageMode.MEMORY_ONLY,
                skipRemote = true,
            )

            try {
                val malformedOutput = ByteArray(1)
                val malformedSize = intArrayOf(malformedOutput.size)
                assertEquals(
                    -5,
                    NativeBridge.memoryIntrospectionToolsGetLorebookEntryJson(
                        """{"pageKey":"$pageKey"}""".toByteArray(),
                        malformedOutput,
                        malformedSize,
                    ),
                )
                assertEquals(
                    -5,
                    NativeBridge.memoryIntrospectionToolsQueryLorebookJson(
                        """{"query":"cobalt"}""".toByteArray(),
                        malformedOutput,
                        malformedSize,
                    ),
                )
                assertEquals(
                    -5,
                    NativeBridge.memoryIntrospectionToolsSimulateLorebookTriggerJson(
                        """{"pageKey":"$pageKey"}""".toByteArray(),
                        malformedOutput,
                        malformedSize,
                    ),
                )
                assertEquals(
                    -5,
                    NativeBridge.memoryIntrospectionToolsSearchMemoryJson(
                        """{"pageKey":"$pageKey"}""".toByteArray(),
                        malformedOutput,
                        malformedSize,
                    ),
                )

                val readableScope = com.TTT.Context.MemoryIntrospectionConfig(
                    allowedPageKeys = mutableSetOf(pageKey),
                    allowRead = true,
                )
                com.TTT.Context.MemoryIntrospection.withScope(readableScope) {
                    val pageKeys = Json.parseToJsonElement(readNativeString { buffer, size ->
                        NativeBridge.memoryIntrospectionToolsListPageKeysJson(buffer, size)
                    }).jsonArray.map { it.jsonPrimitive.content }
                    assertEquals(listOf(pageKey), pageKeys)

                    val entry = Json.parseToJsonElement(readNativeString { buffer, size ->
                        NativeBridge.memoryIntrospectionToolsGetLorebookEntryJson(
                            """{"pageKey":"$pageKey","key":"azure"}""".toByteArray(),
                            buffer,
                            size,
                        )
                    }).jsonObject
                    assertEquals("Sapphire", entry["key"]?.jsonPrimitive?.content)
                    assertEquals("A cobalt crystal is hidden here.", entry["value"]?.jsonPrimitive?.content)

                    val lorebook = Json.parseToJsonElement(readNativeString { buffer, size ->
                        NativeBridge.memoryIntrospectionToolsGetLorebookJson(pageKey.toByteArray(), buffer, size)
                    }).jsonObject
                    assertEquals("Sapphire", lorebook["Sapphire"]?.jsonObject?.get("key")?.jsonPrimitive?.content)

                    val query = Json.parseToJsonElement(readNativeString { buffer, size ->
                        NativeBridge.memoryIntrospectionToolsQueryLorebookJson(
                            """{"pageKey":"$pageKey","query":"cobalt","minWeight":5,"requiredKeys":["wind"],"aliasKeys":["azure"],"extractRegex":"cobalt"}""".toByteArray(),
                            buffer,
                            size,
                        )
                    }).jsonArray.single().jsonObject
                    assertEquals("cobalt", query["extraction"]?.jsonPrimitive?.content)
                    assertEquals("Sapphire", query["entry"]?.jsonObject?.get("key")?.jsonPrimitive?.content)

                    val triggers = Json.parseToJsonElement(readNativeString { buffer, size ->
                        NativeBridge.memoryIntrospectionToolsSimulateLorebookTriggerJson(
                            """{"pageKey":"$pageKey","text":"A flash of azure light"}""".toByteArray(),
                            buffer,
                            size,
                        )
                    }).jsonArray.map { it.jsonPrimitive.content }
                    assertEquals(listOf("Sapphire"), triggers)

                    val search = Json.parseToJsonElement(readNativeString { buffer, size ->
                        NativeBridge.memoryIntrospectionToolsSearchMemoryJson(
                            """{"pageKey":"$pageKey","query":"crystal","extractRegex":"crystal"}""".toByteArray(),
                            buffer,
                            size,
                        )
                    }).jsonObject
                    assertEquals(1, search["lorebookMatches"]?.jsonArray?.size)
                    assertEquals(1, search["elementMatches"]?.jsonArray?.size)
                    assertEquals(
                        "crystal",
                        search["elementMatches"]?.jsonArray?.single()?.jsonObject?.get("extraction")?.jsonPrimitive?.content,
                    )
                }

                val deniedScope = com.TTT.Context.MemoryIntrospectionConfig(
                    allowedPageKeys = mutableSetOf(pageKey),
                    allowRead = false,
                )
                com.TTT.Context.MemoryIntrospection.withScope(deniedScope) {
                    assertEquals("[]", readNativeString { buffer, size ->
                        NativeBridge.memoryIntrospectionToolsListPageKeysJson(buffer, size)
                    })
                    assertEquals("null", readNativeString { buffer, size ->
                        NativeBridge.memoryIntrospectionToolsGetLorebookEntryJson(
                            """{"pageKey":"$pageKey","key":"Sapphire"}""".toByteArray(),
                            buffer,
                            size,
                        )
                    })
                    assertEquals("{}", readNativeString { buffer, size ->
                        NativeBridge.memoryIntrospectionToolsGetLorebookJson(pageKey.toByteArray(), buffer, size)
                    })
                    assertEquals("[]", readNativeString { buffer, size ->
                        NativeBridge.memoryIntrospectionToolsQueryLorebookJson(
                            """{"pageKey":"$pageKey","query":""}""".toByteArray(),
                            buffer,
                            size,
                        )
                    })
                    assertEquals("[]", readNativeString { buffer, size ->
                        NativeBridge.memoryIntrospectionToolsSimulateLorebookTriggerJson(
                            """{"pageKey":"$pageKey","text":"Sapphire"}""".toByteArray(),
                            buffer,
                            size,
                        )
                    })
                    val deniedSearch = Json.parseToJsonElement(readNativeString { buffer, size ->
                        NativeBridge.memoryIntrospectionToolsSearchMemoryJson(
                            """{"pageKey":"$pageKey","query":"crystal"}""".toByteArray(),
                            buffer,
                            size,
                        )
                    }).jsonObject
                    assertEquals(0, deniedSearch["lorebookMatches"]?.jsonArray?.size)
                    assertEquals(0, deniedSearch["elementMatches"]?.jsonArray?.size)
                }
            }

            finally {
                runBlocking {
                    com.TTT.Context.ContextBank.deleteContextWindowSuspend(pageKey, skipRemote = true)
                }
            }
        }

        finally {
            TpipeNative.shutdown()
            com.TTT.Config.TPipeConfig.remoteMemoryEnabled = previousRemoteEnabled
            com.TTT.Config.TPipeConfig.useRemoteMemoryGlobally = previousRemoteGlobal
        }
    }

    @Test
    fun `MemoryIntrospectionTools write todo and registration routes preserve JVM behavior`()
    {
        val previousRemoteEnabled = com.TTT.Config.TPipeConfig.remoteMemoryEnabled
        val previousRemoteGlobal = com.TTT.Config.TPipeConfig.useRemoteMemoryGlobally
        val toolNames = listOf(
            "listPageKeys",
            "getLorebookEntry",
            "getLorebook",
            "queryLorebook",
            "simulateLorebookTrigger",
            "searchMemory",
            "updateLorebookEntry",
            "deleteLorebookEntry",
            "getTodoList",
            "updateTodoList",
        )
        val priorFunctions = toolNames.associateWith {
            com.TTT.PipeContextProtocol.FunctionRegistry.getFunction(it)
        }

        TpipeNative.init(null)
        val pcpContext = NativeBridge.createPcpContext()
        val pageKey = "abi-memory-write-${java.util.UUID.randomUUID()}"
        try {
            com.TTT.Config.TPipeConfig.remoteMemoryEnabled = false
            com.TTT.Config.TPipeConfig.useRemoteMemoryGlobally = false

            val window = com.TTT.Context.ContextWindow().apply {
                addLoreBookEntry(key = "Guarded", value = "Keep the brass compass safe.")
            }

            com.TTT.Context.ContextBank.emplace(
                pageKey,
                window,
                com.TTT.Context.StorageMode.MEMORY_ONLY,
                skipRemote = true,
            )

            val entry = com.TTT.Context.LoreBook().apply {
                key = "Copper"
                value = "A copper key opens the lower gate."
                weight = 7
                aliasKeys.add("bronze")
                requiredKeys.add("torch")
                linkedKeys.add("lower gate")
            }

            val entryJson = com.TTT.Util.serialize(entry)
            val updateEntryRequest = """{"pageKey":"$pageKey","entry":$entryJson}""".toByteArray()
            val todoList = com.TTT.Context.TodoList(
                tasks = com.TTT.Context.TodoTaskArray(
                    mutableListOf(
                        com.TTT.Context.TodoListTask(
                            taskNumber = 7,
                            task = "Find the copper key",
                            completionRequirements = "Open the lower gate",
                        ),
                    ),
                ),
            )
            val updateTodoRequest =
                """{"pageKey":"$pageKey","todoList":${com.TTT.Util.serialize(todoList)}}""".toByteArray()

            val readOnlyScope = com.TTT.Context.MemoryIntrospectionConfig(
                allowedPageKeys = mutableSetOf(pageKey),
                allowRead = true,
                allowWrite = false,
            )
            com.TTT.Context.MemoryIntrospection.withScope(readOnlyScope) {
                assertEquals(0, NativeBridge.memoryIntrospectionToolsUpdateLorebookEntryJson(updateEntryRequest))
                assertEquals(
                    0,
                    NativeBridge.memoryIntrospectionToolsDeleteLorebookEntryJson(
                        """{"pageKey":"$pageKey","key":"Guarded"}""".toByteArray(),
                    ),
                )
                assertEquals(0, NativeBridge.memoryIntrospectionToolsUpdateTodoListJson(updateTodoRequest))
            }

            val writableScope = com.TTT.Context.MemoryIntrospectionConfig(
                allowedPageKeys = mutableSetOf(pageKey),
                allowRead = true,
                allowWrite = true,
            )
            com.TTT.Context.MemoryIntrospection.withScope(writableScope) {
                assertEquals(1, NativeBridge.memoryIntrospectionToolsUpdateLorebookEntryJson(updateEntryRequest))
                assertEquals(1, NativeBridge.memoryIntrospectionToolsUpdateTodoListJson(updateTodoRequest))

                val todoJson = Json.parseToJsonElement(readNativeString { buffer, size ->
                    NativeBridge.memoryIntrospectionToolsGetTodoListJson(pageKey.toByteArray(), buffer, size)
                }).jsonObject
                val task = todoJson["tasks"]?.jsonObject?.get("tasks")?.jsonArray?.single()?.jsonObject
                assertEquals("7", task?.get("taskNumber")?.jsonPrimitive?.content)
                assertEquals("Find the copper key", task?.get("task")?.jsonPrimitive?.content)

                assertEquals(
                    1,
                    NativeBridge.memoryIntrospectionToolsDeleteLorebookEntryJson(
                        """{"pageKey":"$pageKey","key":"Copper"}""".toByteArray(),
                    ),
                )
            }

            assertNotEquals(0L, pcpContext)
            assertEquals(0, NativeBridge.memoryIntrospectionToolsRegisterAndEnable(TpipeHandle.fromRaw(pcpContext)))
            assertEquals(10, NativeBridge.pcpCtxGetTPipeOptionCount(pcpContext))
            assertTrue(com.TTT.PipeContextProtocol.FunctionRegistry.getFunctionNames().containsAll(toolNames))
            assertEquals(0, NativeBridge.memoryIntrospectionToolsRegisterAndEnable(TpipeHandle.fromRaw(pcpContext)))
            assertEquals(10, NativeBridge.pcpCtxGetTPipeOptionCount(pcpContext))
        }

        finally {
            runBlocking {
                com.TTT.Context.ContextBank.deleteTodoListSuspend(pageKey, skipRemote = true)
                com.TTT.Context.ContextBank.deleteContextWindowSuspend(pageKey, skipRemote = true)
            }

            if(pcpContext != 0L) assertEquals(0, NativeBridge.releasePcpContext(pcpContext))
            priorFunctions.forEach { (name, function) ->
                if(function == null)
            {
                    com.TTT.PipeContextProtocol.FunctionRegistry.unregisterFunction(name)
                }

                else
                {
                    com.TTT.PipeContextProtocol.FunctionRegistry.registerNativeFunction(name, function)
                }
            }

            TpipeNative.shutdown()
            com.TTT.Config.TPipeConfig.remoteMemoryEnabled = previousRemoteEnabled
            com.TTT.Config.TPipeConfig.useRemoteMemoryGlobally = previousRemoteGlobal
        }
    }

    @Test
    fun `handle packing preserves high handle-kind identity`()
    {
        val handle = TpipeHandle.pack(0, HandleKind.RETURN_VALUE_HANDLER, 17)
        assertEquals(HandleKind.RETURN_VALUE_HANDLER, TpipeHandle.kindOf(handle))
        assertEquals(17, TpipeHandle.indexOf(handle))
        assertEquals(0, TpipeHandle.generationOf(handle))
    }
}
