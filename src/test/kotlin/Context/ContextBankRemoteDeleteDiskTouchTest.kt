package com.TTT.Context

import com.TTT.Config.TPipeConfig
import com.TTT.Context.Persistence.ContextPersistenceBackend
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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

    @BeforeEach
    fun redirectConfigDir()
    {
        TPipeConfig.configDir = sandbox.absolutePath
        TPipeConfig.instanceID = "remote-delete-disk-test"
        TPipeConfig.remoteMemoryEnabled = false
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

    /** Recording fake backend for delete-path tests. */
    private class RecordingRemoteBackend : ContextPersistenceBackend
    {
        override val id: String = "remote-delete-disk-fake"
        val contextWindows = mutableMapOf<String, ContextWindow>()
        val todoLists = mutableMapOf<String, TodoList>()

        override suspend fun getContextWindow(key: String): ContextWindow? = contextWindows[key]

        override suspend fun putContextWindow(key: String, window: ContextWindow)
        {
            contextWindows[key] = window
        }

        override suspend fun deleteContextWindow(key: String): Boolean = contextWindows.remove(key) != null

        override suspend fun listContextWindowKeys(): List<String> = contextWindows.keys.toList()

        override suspend fun getTodoList(key: String): TodoList? = todoLists[key]

        override suspend fun putTodoList(key: String, todoList: TodoList)
        {
            todoLists[key] = todoList
        }

        override suspend fun deleteTodoList(key: String): Boolean = todoLists.remove(key) != null

        override suspend fun listTodoListKeys(): List<String> = todoLists.keys.toList()
    }
}
