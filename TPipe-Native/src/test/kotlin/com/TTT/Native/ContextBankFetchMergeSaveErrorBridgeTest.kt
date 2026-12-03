package com.TTT.Native

import com.TTT.Context.ContextWindow
import com.TTT.Context.Persistence.ContextPersistenceBackend
import com.TTT.Context.Persistence.ContextPersistenceRegistry
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * Verifies the triage defect [C] contract: a merge-save that the remote
 * backend reports as unsaved must surface as a provider error (-100) with a
 * descriptive thread-local error, never as TPIPE_OK with an untouched buffer.
 */
class ContextBankFetchMergeSaveErrorBridgeTest
{
    @AfterEach
    fun clearBackend()
    {
        ContextPersistenceRegistry.clear()
    }

    /** A failed remote save must return -100, not the OK/empty-buffer conflation. */
    @Test
    fun notSavedRemoteMergeSaveSurfacesProviderError()
    {
        assumeTrue(TpipeAbiFeatures.MEMORY, "the memory feature group is disabled")
        ContextPersistenceRegistry.set(FailingPutBackend())
        val localJson = "{\"contextElements\":[\"abi-merge\"],\"version\":0}".toByteArray()
        val buffer = ByteArray(4096)
        val bufferSize = intArrayOf(buffer.size)

        val status = NativeBridge.contextBankFetchMergeSaveRemoteContextJson(
            "abi-merge-key".toByteArray(),
            localJson,
            buffer,
            bufferSize,
        )

        assertEquals(-100, status, "a not-saved merge save must surface as a provider error")
        val lastError = TpipeNative.lastErrorJson()
        val lastErrorCode = lastError.substringAfter("\"code\":").substringBefore(",").trim().toInt()
        assertEquals(-100, lastErrorCode, "the thread-local error code must carry the provider error")
        assertEquals(true, lastError.contains("did not save the merged context"))
        assertEquals(true, lastError.contains("abi-merge-key"))
    }

    /** A successful remote merge save must copy the merged window and stay TPIPE_OK. */
    @Test
    fun successfulRemoteMergeSaveCopiesMergedWindow()
    {
        assumeTrue(TpipeAbiFeatures.MEMORY, "the memory feature group is disabled")
        val remoteWindow = ContextWindow().apply {
            contextElements.add("remote-part")
            version = 5L
        }

        ContextPersistenceRegistry.set(SuccessfulPutBackend(remoteWindow))
        val localJson = "{\"contextElements\":[\"local-part\"],\"version\":0}".toByteArray()
        val buffer = ByteArray(4096)
        val bufferSize = intArrayOf(buffer.size)

        val status = NativeBridge.contextBankFetchMergeSaveRemoteContextJson(
            "abi-merge-key".toByteArray(),
            localJson,
            buffer,
            bufferSize,
        )

        assertEquals(0, status, "a saved merge must remain TPIPE_OK")
        val output = buffer.toString(Charsets.UTF_8).trimEnd('\u0000')
        assertEquals(true, output.contains("\"local-part\""), "merged output must carry the local part: $output")
        assertEquals(true, output.contains("\"remote-part\""), "merged output must carry the remote part: $output")
    }

    /** A remote backend whose put fails, modeling the not-saved path. */
    private class FailingPutBackend : ContextPersistenceBackend
    {
        override val id: String = "abi-failing-put"

        override suspend fun getContextWindow(key: String): ContextWindow? = null

        override suspend fun putContextWindow(key: String, window: ContextWindow)
        {
            throw IllegalStateException("remote storage unavailable in test")
        }

        override suspend fun deleteContextWindow(key: String): Boolean = false

        override suspend fun listContextWindowKeys(): List<String> = emptyList()

        override suspend fun getTodoList(key: String): com.TTT.Context.TodoList? = null

        override suspend fun putTodoList(key: String, todoList: com.TTT.Context.TodoList) = Unit

        override suspend fun deleteTodoList(key: String): Boolean = false

        override suspend fun listTodoListKeys(): List<String> = emptyList()
    }

    /** A remote backend that returns a stored window and accepts puts. */
    private class SuccessfulPutBackend(private val stored: ContextWindow) : ContextPersistenceBackend
    {
        override val id: String = "abi-successful-put"

        override suspend fun getContextWindow(key: String): ContextWindow? = stored

        override suspend fun putContextWindow(key: String, window: ContextWindow) = Unit

        override suspend fun deleteContextWindow(key: String): Boolean = false

        override suspend fun listContextWindowKeys(): List<String> = listOf("abi-merge-key")

        override suspend fun getTodoList(key: String): com.TTT.Context.TodoList? = null

        override suspend fun putTodoList(key: String, todoList: com.TTT.Context.TodoList) = Unit

        override suspend fun deleteTodoList(key: String): Boolean = false

        override suspend fun listTodoListKeys(): List<String> = emptyList()
    }
}
