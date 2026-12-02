package com.TTT.Native

import java.nio.file.Files
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.int
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class LocalContextPersistenceAbiTest
{
    @Test
    fun exposesPinnedRootInventoryAndRevisionCheckedMutations()
    {
        val root = Files.createTempDirectory("tpipe-native-saved-pages")
        val page = root.resolve("nested/page.bank")
        Files.createDirectories(page.parent)
        val originalJson = "{\"contextElements\":[\"before\"]}"
        Files.writeString(page, originalJson)
        Files.writeString(root.resolve("nested/page.bank.lck"), "")
        Files.writeString(root.resolve("notes.json"), "{}")
        val handle = NativeBridge.localContextPersistenceCreate(root.toString().toByteArray(Charsets.UTF_8))
        assertTrue(handle != 0L)

        try
        {
            val namespaceRoot = output { buffer, size ->
                NativeBridge.localContextPersistenceGetNamespaceRoot(handle, buffer, size)
            }

            assertEquals(root.toRealPath().toString(), namespaceRoot)

            val inventory = Json.parseToJsonElement(output { buffer, size ->
                NativeBridge.localContextPersistenceListSavedPagesJson(handle, buffer, size)
            }).jsonArray
            assertEquals(1, inventory.size)
            assertEquals("nested/page.bank", inventory.single().jsonObject.getValue("relativePath").jsonPrimitive.content)

            val metadata = Json.parseToJsonElement(output { buffer, size ->
                NativeBridge.localContextPersistenceMetadataForSavedPageJson(
                    handle,
                    "nested/page.bank".toByteArray(Charsets.UTF_8),
                    buffer,
                    size,
                )
            }).jsonObject
            val revision = metadata.getValue("revision").jsonPrimitive.content
            assertTrue(revision.isNotBlank())

            val read = Json.parseToJsonElement(output { buffer, size ->
                NativeBridge.localContextPersistenceReadSavedPageJson(
                    handle,
                    "nested/page.bank".toByteArray(Charsets.UTF_8),
                    buffer,
                    size,
                )
            }).jsonObject
            assertEquals("success", read.getValue("status").jsonPrimitive.content)
            val readDocument = read.getValue("document").jsonObject
            assertEquals(originalJson, readDocument.getValue("rawJson").jsonPrimitive.content)
            assertEquals(revision, readDocument.getValue("revision").jsonPrimitive.content)
            assertEquals(
                revision,
                Json.parseToJsonElement(output { buffer, size ->
                    NativeBridge.localContextPersistenceRevisionForSavedPageJson(
                        handle,
                        "nested/page.bank".toByteArray(Charsets.UTF_8),
                        buffer,
                        size,
                    )
                }).jsonPrimitive.content,
            )
            val updatedJson = "{\"contextElements\":[\"after\"]}"
            assertEquals(
                -4,
                NativeBridge.localContextPersistenceReplaceSavedPage(
                    handle,
                    "nested/page.bank".toByteArray(Charsets.UTF_8),
                    revision.toByteArray(Charsets.UTF_8),
                    updatedJson.toByteArray(Charsets.UTF_8),
                    ByteArray(64),
                ),
            )
            assertEquals(originalJson, Files.readString(page))

            val newRevision = ByteArray(65)
            assertEquals(
                0,
                NativeBridge.localContextPersistenceReplaceSavedPage(
                    handle,
                    "nested/page.bank".toByteArray(Charsets.UTF_8),
                    revision.toByteArray(Charsets.UTF_8),
                    updatedJson.toByteArray(Charsets.UTF_8),
                    newRevision,
                ),
            )
            val updatedRevision = String(newRevision, 0, 64, Charsets.US_ASCII)
            assertTrue(updatedRevision.isNotBlank())
            assertEquals(0.toByte(), newRevision[64])
            assertEquals(updatedJson, Files.readString(page))

            assertEquals(
                3,
                NativeBridge.localContextPersistenceReplaceSavedPage(
                    handle,
                    "nested/page.bank".toByteArray(Charsets.UTF_8),
                    revision.toByteArray(Charsets.UTF_8),
                    "{\"contextElements\":[\"stale\"]}".toByteArray(Charsets.UTF_8),
                    ByteArray(65),
                ),
            )
            assertEquals(updatedJson, Files.readString(page))

            assertEquals(
                4,
                NativeBridge.localContextPersistenceReplaceSavedPage(
                    handle,
                    "nested/page.bank".toByteArray(Charsets.UTF_8),
                    updatedRevision.toByteArray(Charsets.UTF_8),
                    "{broken".toByteArray(Charsets.UTF_8),
                    ByteArray(65),
                ),
            )
            assertEquals(updatedJson, Files.readString(page))

            val traversal = Json.parseToJsonElement(output { buffer, size ->
                NativeBridge.localContextPersistenceReadSavedPageJson(
                    handle,
                    "../outside.bank".toByteArray(Charsets.UTF_8),
                    buffer,
                    size,
                )
            }).jsonObject
            assertEquals("invalid", traversal.getValue("status").jsonPrimitive.content)

            val currentRevision = Json.parseToJsonElement(output { buffer, size ->
                NativeBridge.localContextPersistenceRevisionForSavedPageJson(
                    handle,
                    "nested/page.bank".toByteArray(Charsets.UTF_8),
                    buffer,
                    size,
                )
            }).jsonPrimitive.content
            assertEquals(
                0,
                NativeBridge.localContextPersistenceDeleteSavedPage(
                    handle,
                    "nested/page.bank".toByteArray(Charsets.UTF_8),
                    currentRevision.toByteArray(Charsets.UTF_8),
                ),
            )
            assertFalse(Files.exists(page))
            assertEquals(
                1,
                NativeBridge.localContextPersistenceDeleteSavedPage(
                    handle,
                    "nested/page.bank".toByteArray(Charsets.UTF_8),
                    currentRevision.toByteArray(Charsets.UTF_8),
                ),
            )
        }

        finally
        {
            assertEquals(0, NativeBridge.localContextPersistenceRelease(handle))
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun pagedInventoryPreservesSelectedMainFilteringAndContinuation()
    {
        val root = Files.createTempDirectory("tpipe-native-saved-pages-page")
        Files.writeString(root.resolve("alpha.bank"), "{}")
        Files.writeString(root.resolve("beta.bank"), "{}")
        val handle = NativeBridge.localContextPersistenceCreate(root.toString().toByteArray(Charsets.UTF_8))
        assertTrue(handle != 0L)

        try
        {
            val first = Json.parseToJsonElement(output { buffer, size ->
                NativeBridge.localContextPersistenceListSavedPagesPageJson(handle, null, 0, 1, buffer, size)
            }).jsonObject
            assertEquals(2, first.getValue("total").jsonPrimitive.int)
            assertEquals(1, first.getValue("nextPage").jsonPrimitive.int)
            assertEquals("alpha.bank", first.getValue("pages").jsonArray.single().jsonObject.getValue("relativePath").jsonPrimitive.content)

            val second = Json.parseToJsonElement(output { buffer, size ->
                NativeBridge.localContextPersistenceListSavedPagesPageJson(handle, null, 1, 1, buffer, size)
            }).jsonObject
            assertEquals("beta.bank", second.getValue("pages").jsonArray.single().jsonObject.getValue("relativePath").jsonPrimitive.content)
            assertEquals("null", second.getValue("nextPage").toString())
        }

        finally
        {
            assertEquals(0, NativeBridge.localContextPersistenceRelease(handle))
            root.toFile().deleteRecursively()
        }
    }

    private fun output(call: (ByteArray?, IntArray) -> Int): String
    {
        val size = intArrayOf(0)
        assertEquals(0, call(null, size))
        val buffer = ByteArray(size.single())
        assertEquals(0, call(buffer, size))
        return String(buffer, 0, size.single() - 1, Charsets.UTF_8)
    }
}
