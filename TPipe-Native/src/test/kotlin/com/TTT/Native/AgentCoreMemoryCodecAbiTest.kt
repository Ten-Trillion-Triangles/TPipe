package com.TTT.Native

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

class AgentCoreMemoryCodecAbiTest
{
    private fun readString(reader: (ByteArray?, IntArray) -> Int): String
    {
        val size = intArrayOf(0)
        assertEquals(0, reader(null, size))
        val buffer = ByteArray(size[0])
        assertEquals(0, reader(buffer, size))
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    @Test
    fun codecRoutesPreservePayloadEncodingChunksAndChecksum()
    {
        assumeTrue(TpipeAbiFeature.AGENTCORE, "AgentCore feature group is disabled")

        val original = "{\"message\":\"TPipe π\",\"line\":\"one\\ntwo\"}"
        val encoded = readString { buffer, size ->
            NativeBridge.agentCoreMemoryCodecEncode(original.toByteArray(Charsets.UTF_8), buffer, size)
        }

        assertEquals(
            original,
            readString { buffer, size ->
                NativeBridge.agentCoreMemoryCodecDecode(encoded.toByteArray(Charsets.UTF_8), buffer, size)
            },
        )
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            readString { buffer, size ->
                NativeBridge.agentCoreMemoryCodecChecksum("abc".toByteArray(Charsets.UTF_8), buffer, size)
            },
        )

        val chunkInput = "x".repeat(24_005).toByteArray(Charsets.UTF_8)
        assertEquals(12_000, NativeBridge.agentCoreMemoryCodecMaxPayloadChars())
        assertEquals(3, NativeBridge.agentCoreMemoryCodecChunkCount(chunkInput))
        assertEquals(
            12_000,
            readString { buffer, size -> NativeBridge.agentCoreMemoryCodecChunkAt(chunkInput, 1, buffer, size) }.length,
        )
        assertEquals(
            "x".repeat(5),
            readString { buffer, size -> NativeBridge.agentCoreMemoryCodecChunkAt(chunkInput, 2, buffer, size) },
        )
        assertEquals(-5, NativeBridge.agentCoreMemoryCodecChunkAt(chunkInput, 3, null, intArrayOf(0)))
    }

    @Test
    fun nativeReachabilityMetadataKeepsCodecReflectionAvailableWithoutTheBroadRegistrationFeature()
    {
        val path = "META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json"
        val metadata = javaClass.classLoader.getResourceAsStream(path)
            ?.bufferedReader()
            ?.use { it.readText() }
        assertTrue(metadata != null, "TPipe Native Image reachability metadata is packaged")
        assertTrue(metadata!!.contains("\"type\": \"com.TTT.AgentCore.memory.AgentCoreMemoryCodec\""))
        assertTrue(metadata.contains("\"type\": \"com.TTT.AgentCore.memory.AgentCoreMemoryNamespaceTemplate\""))
        assertTrue(metadata.contains("\"type\": \"com.TTT.AgentCore.memory.AgentCoreMemoryNamespaceConfiguration\""))
        assertTrue(metadata.contains("\"type\": \"com.TTT.AgentCore.memory.AgentCoreMemoryConfig\""))
        assertTrue(metadata.contains("\"type\": \"com.TTT.AgentCore.memory.AgentCoreMemoryManifest\""))
        assertTrue(metadata.contains("\"allDeclaredMethods\": true"))
        assertTrue(metadata.contains("\"allDeclaredFields\": true"))
    }
}
