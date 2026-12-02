package com.TTT.Context

import com.TTT.Config.TPipeConfig
import com.TTT.Context.Persistence.ContextPersistenceBackend
import com.TTT.Context.Persistence.ContextResourceMetadataBackend
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Verifies the triage defect [B] contract: a remote-context delete must not
 * create local disk files (bank, todo, sidecar lock, or metadata sidecar) when
 * no local copy of the resource exists. A pre-existing local file is still
 * cleaned up, mirroring the local branch's delete semantics.
 */
class ContextBankRemoteDeleteDiskTouchTest
{
    private val contextKey = "remote-delete-disk-context-${System.nanoTime()}"
    private val todoKey = "remote-delete-disk-todo-${System.nanoTime()}"
    private val existingContextKey = "remote-delete-disk-existing-context-${System.nanoTime()}"
    private val sandbox = Files.createTempDirectory("tpipe-remote-delete-disk-").toFile()
    private val previousConfigDir = TPipeConfig.configDir
    private val previousInstanceId = TPipeConfig.instanceID
    private val previousRemoteMemoryEnabled = TPipeConfig.remoteMemoryEnabled
    private val previousUseRemoteMemoryGlobally = TPipeConfig.useRemoteMemoryGlobally

    @BeforeEach
    fun redirectConfigDir()
    {
        TPipeConfig.configDir = sandbox.absolutePath
        TPipeConfig.instanceID = "remote-delete-disk-test"
        TPipeConfig.remoteMemoryEnabled = false
        TPipeConfig.useRemoteMemoryGlobally = false
    }

    @AfterEach
    fun restoreState()
    {
        runBlocking {
            ContextBank.deleteContextWindowSuspend(contextKey, skipRemote = true)
            ContextBank.deleteTodoListSuspend(todoKey, skipRemote = true)
            ContextBank.deleteContextWindowSuspend(existingContextKey, skipRemote = true)
        }

        ContextBank.clearRemotePersistenceBackend()
        TPipeConfig.configDir = previousConfigDir
        TPipeConfig.instanceID = previousInstanceId
        TPipeConfig.remoteMemoryEnabled = previousRemoteMemoryEnabled
        TPipeConfig.useRemoteMemoryGlobally = previousUseRemoteMemoryGlobally
        sandbox.deleteRecursively()
    }

    private fun localLorebookDir(): File = File(TPipeConfig.getLorebookDir())

    private fun localTodoDir(): File = File(TPipeConfig.getTodoListDir())

    private fun localFilesCreated(): List<File>
    {
        val created = mutableListOf<File>()
        localLorebookDir().walkTopDown().forEach { if(it.isFile) created.add(it) }
        localTodoDir().walkTopDown().forEach { if(it.isFile) created.add(it) }
        return created
    }

    /** A remote delete of a key with no local copy must create no local files. */
    @Test
    fun remoteDeleteWithoutLocalCopyCreatesNoLocalFiles() = runBlocking {
        val backend = RecordingRemoteBackend()
        backend.contextWindows[contextKey] = ContextWindow()
        backend.todoLists[todoKey] = TodoList()
        ContextBank.setRemotePersistenceBackend(backend)
        ContextBank.setStorageMode(contextKey, StorageMode.REMOTE)
        ContextBank.setStorageMode(todoKey, StorageMode.REMOTE)

        assertTrue(ContextBank.deleteContextWindowSuspend(contextKey))
        assertTrue(ContextBank.deleteTodoListSuspend(todoKey))

        assertTrue(
            !backend.contextWindows.containsKey(contextKey),
            "remote backend must have deleted the context window"
        )
        assertTrue(
            !backend.todoLists.containsKey(todoKey),
            "remote backend must have deleted the todo list"
        )

        val created = localFilesCreated()
        assertTrue(
            created.isEmpty(),
            "remote delete without a local copy must not create local files, found: $created"
        )
    }

    /** A remote delete of a key with a pre-existing local file still cleans it up. */
    @Test
    fun remoteDeleteWithPreExistingLocalFileStillRemovesIt() = runBlocking {
        val backend = RecordingRemoteBackend()
        backend.contextWindows[existingContextKey] = ContextWindow()
        ContextBank.setRemotePersistenceBackend(backend)
        ContextBank.setStorageMode(existingContextKey, StorageMode.REMOTE)

        // Create the local file the way a prior local write would have.
        localLorebookDir().mkdirs()
        val localFile = File(localLorebookDir(), "$existingContextKey.bank")
        localFile.writeText("{\"contextElements\":[]}")

        assertTrue(ContextBank.deleteContextWindowSuspend(existingContextKey))

        assertFalse(localFile.exists(), "pre-existing local file must be removed on remote delete")
    }

    /** Failed remote delete must preserve local state, disk files, and REMOTE mode for retry. */
    @Test
    fun failedRemoteDeletePreservesLocalStateAndRemoteMetadataForRetry() = runBlocking {
        val backend = RecordingRemoteBackend()
        backend.contextWindows[existingContextKey] = ContextWindow()
        backend.todoLists[todoKey] = TodoList()
        backend.failNextContextDelete = true
        backend.failNextTodoDelete = true

        ContextBank.setRemotePersistenceBackend(backend)
        ContextBank.setStorageMode(existingContextKey, StorageMode.REMOTE)
        ContextBank.setStorageMode(todoKey, StorageMode.REMOTE)

        localLorebookDir().mkdirs()
        localTodoDir().mkdirs()
        val localBankFile = File(localLorebookDir(), "$existingContextKey.bank").apply { writeText("{\"contextElements\":[]}") }
        val localTodoFile = File(localTodoDir(), "$todoKey.todo").apply { writeText("{\"items\":[]}") }
        ContextBank.registerRetrievalFunction(existingContextKey) { ContextWindow() }

        assertFailsWith<IllegalStateException> {
            ContextBank.deleteContextWindowSuspend(existingContextKey)
        }

        assertFailsWith<IllegalStateException> {
            ContextBank.deleteTodoListSuspend(todoKey)
        }

        assertTrue(localBankFile.exists(), "local bank file must survive failed remote delete")
        assertTrue(localTodoFile.exists(), "local todo file must survive failed remote delete")
        assertEquals(StorageMode.REMOTE, ContextBank.getStorageMode(existingContextKey))
        assertEquals(StorageMode.REMOTE, ContextBank.getStorageMode(todoKey))
        assertNotNull(ContextBank.retrievalFunctionForKey(existingContextKey))

        // Retry now succeeds remotely and cleans local state.
        assertTrue(ContextBank.deleteContextWindowSuspend(existingContextKey))
        assertTrue(ContextBank.deleteTodoListSuspend(todoKey))
        assertFalse(localBankFile.exists())
        assertFalse(localTodoFile.exists())
        assertFalse(backend.contextWindows.containsKey(existingContextKey))
        assertFalse(backend.todoLists.containsKey(todoKey))
    }

    /** Remote reads/existence checks serialize with in-flight remote delete on the same key. */
    @Test
    fun remoteReadSerializesBehindInFlightRemoteDelete() = runBlocking {
        val deleteStarted = CompletableDeferred<Unit>()
        val releaseDelete = CompletableDeferred<Unit>()
        val readEnteredBackend = CompletableDeferred<Unit>()
        val backend = RecordingRemoteBackend(
            onDeleteContext = {
                deleteStarted.complete(Unit)
                releaseDelete.await()
            },
            onGetContext = {
                readEnteredBackend.complete(Unit)
            }
        )
        backend.contextWindows[contextKey] = ContextWindow()
        ContextBank.setRemotePersistenceBackend(backend)
        ContextBank.setStorageMode(contextKey, StorageMode.REMOTE)

        val deleteJob = launch(Dispatchers.Default) {
            ContextBank.deleteContextWindowSuspend(contextKey)
        }

        deleteStarted.await()

        val readJob = launch(Dispatchers.Default) {
            assertFalse(ContextBank.contextWindowExistsSuspend(contextKey))
        }

        kotlinx.coroutines.delay(50)
        assertFalse(readEnteredBackend.isCompleted, "remote existence check must wait for in-flight remote delete")

        releaseDelete.complete(Unit)
        withTimeout(5_000) {
            deleteJob.join()
            readJob.join()
        }

        assertTrue(readEnteredBackend.isCompleted)
    }

    /** Failed remote metadata delete must preserve REMOTE mode so retry cleans the remote sidecar. */
    @Test
    fun failedRemoteMetadataDeletePreservesStorageModeAndAllowsRetry() = runBlocking {
        TPipeConfig.useRemoteMemoryGlobally = false
        val backend = RecordingRemoteBackend()
        backend.contextWindows[contextKey] = ContextWindow()
        backend.todoLists[todoKey] = TodoList()
        backend.metadata[ContextResourceKind.CONTEXT_WINDOW to contextKey] = ContextResourceMetadata(
            resourceKind = ContextResourceKind.CONTEXT_WINDOW,
            resourceId = contextKey
        )
        backend.metadata[ContextResourceKind.TODO_LIST to todoKey] = ContextResourceMetadata(
            resourceKind = ContextResourceKind.TODO_LIST,
            resourceId = todoKey
        )
        backend.failNextContextMetadataDelete = true
        backend.failNextTodoMetadataDelete = true

        ContextBank.setRemotePersistenceBackend(backend)
        ContextBank.setStorageMode(contextKey, StorageMode.REMOTE)
        ContextBank.setStorageMode(todoKey, StorageMode.REMOTE)

        assertFailsWith<IllegalStateException> {
            ContextBank.deleteContextWindowSuspend(contextKey)
        }

        assertFailsWith<IllegalStateException> {
            ContextBank.deleteTodoListSuspend(todoKey)
        }

        assertEquals(StorageMode.REMOTE, ContextBank.getStorageMode(contextKey))
        assertEquals(StorageMode.REMOTE, ContextBank.getStorageMode(todoKey))
        assertTrue(backend.metadata.containsKey(ContextResourceKind.CONTEXT_WINDOW to contextKey))
        assertTrue(backend.metadata.containsKey(ContextResourceKind.TODO_LIST to todoKey))

        // Retrying delete now cleans the remote metadata sidecar and allows clean REMOTE re-creation.
        assertTrue(ContextBank.deleteContextWindowSuspend(contextKey))
        assertTrue(ContextBank.deleteTodoListSuspend(todoKey))
        assertFalse(backend.metadata.containsKey(ContextResourceKind.CONTEXT_WINDOW to contextKey))
        assertFalse(backend.metadata.containsKey(ContextResourceKind.TODO_LIST to todoKey))

        ContextBank.createContextWindowSuspend(
            contextKey,
            ContextResourceMetadata(resourceKind = ContextResourceKind.CONTEXT_WINDOW, resourceId = contextKey),
            ContextWindow(),
            mode = StorageMode.REMOTE
        )
        ContextBank.createTodoListSuspend(
            todoKey,
            ContextResourceMetadata(resourceKind = ContextResourceKind.TODO_LIST, resourceId = todoKey),
            TodoList(),
            mode = StorageMode.REMOTE
        )
        assertTrue(backend.contextWindows.containsKey(contextKey))
        assertTrue(backend.todoLists.containsKey(todoKey))
    }

    /** Recording fake backend for delete-path tests. */
    private class RecordingRemoteBackend(
        private val onDeleteContext: (suspend () -> Unit)? = null,
        private val onGetContext: (suspend () -> Unit)? = null
    ) : ContextPersistenceBackend, ContextResourceMetadataBackend
    {
        override val id: String = "remote-delete-disk-fake"
        val contextWindows = mutableMapOf<String, ContextWindow>()
        val todoLists = mutableMapOf<String, TodoList>()
        val metadata = mutableMapOf<Pair<ContextResourceKind, String>, ContextResourceMetadata>()
        var failNextContextDelete = false
        var failNextTodoDelete = false
        var failNextContextMetadataDelete = false
        var failNextTodoMetadataDelete = false

        override suspend fun getContextWindow(key: String): ContextWindow?
        {
            onGetContext?.invoke()
            return contextWindows[key]
        }

        override suspend fun putContextWindow(key: String, window: ContextWindow)
        {
            contextWindows[key] = window
        }

        override suspend fun deleteContextWindow(key: String): Boolean
        {
            onDeleteContext?.invoke()
            if(failNextContextDelete)
            {
                failNextContextDelete = false
                throw IllegalStateException("simulated context delete failure")
            }

            return contextWindows.remove(key) != null
        }

        override suspend fun listContextWindowKeys(): List<String> = contextWindows.keys.toList()

        override suspend fun getTodoList(key: String): TodoList? = todoLists[key]

        override suspend fun putTodoList(key: String, todoList: TodoList)
        {
            todoLists[key] = todoList
        }

        override suspend fun deleteTodoList(key: String): Boolean
        {
            if(failNextTodoDelete)
            {
                failNextTodoDelete = false
                throw IllegalStateException("simulated todo delete failure")
            }

            return todoLists.remove(key) != null
        }

        override suspend fun listTodoListKeys(): List<String> = todoLists.keys.toList()

        override suspend fun getResourceMetadata(kind: ContextResourceKind, key: String): ContextResourceMetadata?
        {
            return metadata[kind to key]
        }

        override suspend fun putResourceMetadata(kind: ContextResourceKind, key: String, metadata: ContextResourceMetadata)
        {
            this.metadata[kind to key] = metadata
        }

        override suspend fun deleteResourceMetadata(kind: ContextResourceKind, key: String): Boolean
        {
            if(kind == ContextResourceKind.CONTEXT_WINDOW && failNextContextMetadataDelete)
            {
                failNextContextMetadataDelete = false
                throw IllegalStateException("simulated context metadata delete failure")
            }

            if(kind == ContextResourceKind.TODO_LIST && failNextTodoMetadataDelete)
            {
                failNextTodoMetadataDelete = false
                throw IllegalStateException("simulated todo metadata delete failure")
            }

            return metadata.remove(kind to key) != null
        }

        override suspend fun resourceExists(kind: ContextResourceKind, key: String): Boolean
        {
            return when(kind)
            {
                ContextResourceKind.CONTEXT_WINDOW -> contextWindows.containsKey(key) || metadata.containsKey(kind to key)
                ContextResourceKind.TODO_LIST -> todoLists.containsKey(key) || metadata.containsKey(kind to key)
                else -> metadata.containsKey(kind to key)
            }
        }
    }
}
