package com.TTT.Context

import com.TTT.Config.TPipeConfig
import com.TTT.module
import com.TTT.Context.Persistence.ContextPersistenceBackend
import com.TTT.Context.Persistence.ContextPersistenceRegistry
import com.TTT.Context.Persistence.ContextResourceMetadataBackend
import com.TTT.Context.Persistence.TPipeRemotePersistenceBackend
import com.TTT.Util.deepCopy
import com.TTT.Util.deserialize
import com.TTT.Util.serialize
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Type definition for a retrieval function that can be bound to a context bank key.
 * This allows for custom logic to fetch context from external sources like databases or APIs.
 *
 * @param key The context bank key being requested.
 * @return A [ContextWindow] if retrieval was successful, or null if it failed.
 */
typealias RetrievalFunction = suspend (String) -> ContextWindow?

/**
 * Type definition for a write back function that can be bound to a context bank key.
 * This allows for custom logic to save context to external sources like databases or APIs.
 *
 * @param key The context bank key being written.
 * @param window The context window to write.
 * @return true if the write back was successful, false otherwise.
 */
typealias WriteBackFunction = suspend (String, ContextWindow) -> Boolean

/**
 * Singleton that holds TPipe's global context window system. Each pipe has its own context window object which
 * allows the pipe to control and manipulate the context the llm sees when injecting data into a prompt. Pipes can then
 * write to this global context bank to update the global state of whatever job the pipeline is doing. The pipelines
 * themselves, can also write to this ContextBank to allow multiple pipelines to share context in parallel.
 *
 * @see ContextWindow
 * @see LoreBook
 * @see Dictionary
 * @see Pipe
 * @see com.TTT.Pipeline.Pipeline
 *
 */
object ContextBank
{
    /** Servers explicitly started by the ordinary JVM API. They are not owned by an ABI shutdown. */
    private val remoteMemoryServers = CopyOnWriteArrayList<EmbeddedServer<*, *>>()
    /** Conservative ownership marker for ordinary JVM remote-memory configuration. */
    @Volatile
    private var ordinaryRemoteMemoryOwner = false

    /** ABI-owned servers, guarded together with startup to close the registration race. */
    private val nativeAbiRemoteMemoryLock = Any()
    private val nativeAbiRemoteMemoryServers = LinkedHashSet<EmbeddedServer<*, *>>()
    private var nativeAbiRemoteMemoryPreviousEnabled: Boolean? = null
    /** Prevent a concurrent ABI start from publishing a server after shutdown has captured its owners. */
    private var nativeAbiRemoteMemoryShutdownInProgress = false

    /**
     * Currently loaded context window from the bank. This is intended to make it easy for the coder to
     * address and manipulate current context without having to fiddle with the map keys.
     */
    @Volatile
    private var bankedContextWindow = ContextWindow()

    /**
     * Banked context windows to allow for TPipe to manage multiple separate and distinct context windows at once.
     */
    private val bank = ConcurrentHashMap<String, ContextWindow>()

    /**
     * Stores todo lists as page keys to active todo lists. Allows for multiple agents to access this and
     * update, or view the todo lists as sandboxed, or global tasks.
     */
    private val todoList = ConcurrentHashMap<String, TodoList>()

    /**
     * Mutex object for managing swapping the banked context window.
     */
    val swapMutex = Mutex()

    /**
     * Mutex used for locking access to the bank so that multiple coroutines can safely update the bank.
     */
    val bankMutex = Mutex()

    /**
     * Mutex for accessing the todo list system in this context bank.
     */
    val todoMutex = Mutex()

    /**
     * Mutex used for coordinating cache policy and eviction decisions across all page keys.
     */
    private val cacheMutex = Mutex()

    /**
     * Per-page locks that allow unrelated page keys to be read and mutated concurrently.
     */
    private val pageMutexes = ConcurrentHashMap<String, Mutex>()

    /** Client-side create serialization that never blocks the server's local page mutex. */
    private val remoteCreateMutexes = ConcurrentHashMap<String, Mutex>()

    /** Client-side todo create serialization that never blocks the server's local todo mutex. */
    private val remoteTodoCreateMutexes = ConcurrentHashMap<String, Mutex>()

    /**
     * Per-todo locks that allow unrelated todo keys to be read and mutated concurrently.
     */
    private val todoMutexes = ConcurrentHashMap<String, Mutex>()

    /**
     * Storage metadata for tracking storage modes and access patterns.
     * Maps keys to their storage configuration and statistics.
     */
    private val storageMetadata = ConcurrentHashMap<String, StorageMetadata>()

    /**
     * Cache configuration controlling eviction policies and memory limits.
     */
    @Volatile
    private var cacheConfig = CacheConfig()

    /**
     * Map of retrieval functions bound to specific context bank keys.
     * When a key with a bound function is requested, the function is executed to fetch the data.
     * Uses ConcurrentHashMap for thread-safe access.
     */
    private val retrievalFunctions = ConcurrentHashMap<String, RetrievalFunction>()

    /**
     * Map of write back functions bound to specific context bank keys.
     * When a key with a bound function is written, the function is executed to save the data.
     * Uses ConcurrentHashMap for thread-safe access.
     */
    private val writeBackFunctions = ConcurrentHashMap<String, WriteBackFunction>()

    /**
     * Resolve the configured backend while retaining compatibility with callers
     * that still configure the legacy remote-memory flags directly.
     */
    private fun remotePersistenceBackendOrNull(): ContextPersistenceBackend?
    {
        return ContextPersistenceRegistry.get()
            ?: if(TPipeConfig.remoteMemoryEnabled || TPipeConfig.useRemoteMemoryGlobally)
            {
                TPipeRemotePersistenceBackend()
            }
            else
            {
                null
            }
    }

    /**
     * Resolve the active backend or fail with an actionable configuration error.
     */
    private fun requireRemotePersistenceBackend(): ContextPersistenceBackend
    {
        return remotePersistenceBackendOrNull()
            ?: throw IllegalStateException(
                "Remote ContextBank storage requires a configured ContextPersistenceBackend or remote memory configuration."
            )
    }

    /**
     * Return whether a call should use the configured remote persistence backend.
     */
    private fun shouldUseRemotePersistence(mode: StorageMode, skipRemote: Boolean): Boolean
    {
        return !skipRemote && (mode == StorageMode.REMOTE || TPipeConfig.useRemoteMemoryGlobally)
    }

    /**
     * Resolve authorization metadata for a resource without touching its
     * value. Unscoped callers deliberately skip this lookup to preserve the
     * historical ContextBank path and its performance characteristics.
     *
     * @param kind [ContextResourceKind] whose metadata is requested.
     * @param key ContextBank key for the resource.
     * @param mode [StorageMode] used to locate the resource.
     * @param skipRemote Whether to bypass configured remote persistence.
     * @param operation [ContextAccessOperation] that will consume the metadata.
     * @return Valid resource metadata, or `null` when no sidecar is enrolled.
     */
    private suspend fun resourceMetadataOrNull(
        kind: ContextResourceKind,
        key: String,
        mode: StorageMode,
        skipRemote: Boolean,
        operation: ContextAccessOperation = ContextAccessOperation.READ
    ): ContextResourceMetadata?
    {
        try
        {
            val metadata = if(!shouldUseRemotePersistence(mode, skipRemote))
            {
                LocalContextResourceMetadataStore.getResourceMetadata(kind, key)
            }
            else
            {
                val backend = remotePersistenceBackendOrNull()
                if(backend !is ContextResourceMetadataBackend)
                {
                    throw ContextAccessDeniedException(
                        operation,
                        kind,
                        key,
                        ContextAccessDenialReason.METADATA_UNAVAILABLE
                    )
                }
                backend.getResourceMetadata(kind, key)
            }

            if(metadata != null &&
                (metadata.schemaVersion != ContextResourceMetadata.CURRENT_SCHEMA_VERSION ||
                    metadata.resourceKind != kind))
            {
                throw ContextAccessDeniedException(
                    operation,
                    kind,
                    key,
                    ContextAccessDenialReason.INVALID_METADATA
                )
            }
            return metadata
        }
        catch(e: ContextAccessDeniedException)
        {
            if(e.operation == operation)
            {
                throw e
            }
            throw ContextAccessDeniedException(operation, kind, key, e.reason)
        }
    }

    /**
     * Enforce the active scope before a value, callback, or backend is read.
     *
     * @param kind Kind of resource being accessed.
     * @param key ContextBank key for the resource.
     * @param operation [ContextAccessOperation] being authorized.
     * @param mode [StorageMode] used to locate the resource.
     * @param skipRemote Whether to bypass configured remote persistence.
     */
    private suspend fun authorize(
        kind: ContextResourceKind,
        key: String,
        operation: ContextAccessOperation,
        mode: StorageMode,
        skipRemote: Boolean
    )
    {
        val scope = ContextAccess.requireScopeOrNull(
            operation,
            kind,
            key
        ) ?: return
        val metadata = resourceMetadataOrNull(kind, key, mode, skipRemote, operation)
        if(metadata == null)
        {
            if(scope.enforcementMode == ContextAccessEnforcementMode.REQUIRE_ENROLLMENT)
            {
                throw ContextAccessDeniedException(
                    operation,
                    kind,
                    key,
                    ContextAccessDenialReason.METADATA_UNAVAILABLE
                )
            }
            return
        }
        if(!scope.allows(operation, metadata))
        {
            throw ContextAccessDeniedException(operation, kind, key)
        }
        if(!shouldUseRemotePersistence(mode, skipRemote) && !resourceExistsLocally(kind, key))
        {
            throw ContextAccessDeniedException(
                operation,
                kind,
                key,
                ContextAccessDenialReason.INVALID_METADATA
            )
        }
        if(shouldUseRemotePersistence(mode, skipRemote))
        {
            requireRemoteResourceExists(kind, key, operation)
        }
    }

    /**
     * Confirm remote resource presence on the metadata plane before allowing a
     * protected value operation. A missing presence capability fails closed so
     * an orphaned remote sidecar cannot authorize an operation.
     *
     * @param kind [ContextResourceKind] being checked.
     * @param key ContextBank key for the resource.
     * @param operation [ContextAccessOperation] being authorized.
     */
    private suspend fun requireRemoteResourceExists(
        kind: ContextResourceKind,
        key: String,
        operation: ContextAccessOperation
    )
    {
        val backend = remotePersistenceBackendOrNull() as? ContextResourceMetadataBackend
            ?: throw ContextAccessDeniedException(
                operation,
                kind,
                key,
                ContextAccessDenialReason.METADATA_UNAVAILABLE
            )
        val exists = try
        {
            backend.resourceExists(kind, key)
        }

        catch(e: ContextAccessDeniedException)
        {
            throw ContextAccessDeniedException(operation, kind, key, e.reason)
        }

        when(exists)
        {
            true -> Unit
            false -> throw ContextAccessDeniedException(
                operation,
                kind,
                key,
                ContextAccessDenialReason.INVALID_METADATA
            )
            null -> throw ContextAccessDeniedException(
                operation,
                kind,
                key,
                ContextAccessDenialReason.METADATA_UNAVAILABLE
            )
        }
    }

    /**
     * Check that local authorization metadata is attached to a live resource.
     *
     * @param kind [ContextResourceKind] being checked.
     * @param key ContextBank key for the resource.
     * @return `true` when a payload, file, or retrieval binding exists.
     */
    private fun resourceExistsLocally(kind: ContextResourceKind, key: String): Boolean
    {
        return when(kind)
        {
            ContextResourceKind.CONTEXT_WINDOW -> bank.containsKey(key) ||
                retrievalFunctions.containsKey(key) ||
                File("${TPipeConfig.getLorebookDir()}/$key.bank").exists()
            ContextResourceKind.TODO_LIST -> todoList.containsKey(key) ||
                File("${TPipeConfig.getTodoListDir()}/$key.todo").exists()
            ContextResourceKind.BANKED_CONTEXT -> true
        }
    }

    /**
     * Enforce write access for a page mutation. A newly-created local page may
     * use CREATE, while updates require WRITE. Legacy pages remain shared.
     *
     * @param key ContextBank key being mutated.
     * @param mode [StorageMode] used to locate the resource.
     * @param skipRemote Whether to bypass configured remote persistence.
     */
    private suspend fun authorizeContextMutation(
        key: String,
        mode: StorageMode,
        skipRemote: Boolean
    )
    {
        val scope = ContextAccess.requireScopeOrNull(
            ContextAccessOperation.WRITE,
            ContextResourceKind.CONTEXT_WINDOW,
            key
        ) ?: return
        val metadata = resourceMetadataOrNull(
            ContextResourceKind.CONTEXT_WINDOW,
            key,
            mode,
            skipRemote,
            ContextAccessOperation.WRITE
        )
        if(metadata == null)
        {
            if(scope.enforcementMode == ContextAccessEnforcementMode.LEGACY_COMPATIBLE)
            {
                return
            }

            val exists = resourceExistsForAuthorization(
                ContextResourceKind.CONTEXT_WINDOW,
                key,
                mode,
                skipRemote
            )

            throw ContextAccessDeniedException(
                if(exists == false) ContextAccessOperation.CREATE else ContextAccessOperation.WRITE,
                ContextResourceKind.CONTEXT_WINDOW,
                key,
                ContextAccessDenialReason.METADATA_UNAVAILABLE
            )
        }

        // Refuse before consulting the value backend when the caller has no
        // possible mutation right. The presence check itself is metadata-plane
        // state and never returns the protected ContextWindow.
        if(!scope.allows(ContextAccessOperation.CREATE, metadata) &&
            !scope.allows(ContextAccessOperation.WRITE, metadata))
        {
            throw ContextAccessDeniedException(ContextAccessOperation.WRITE, ContextResourceKind.CONTEXT_WINDOW, key)
        }

        val resourceExists = if(shouldUseRemotePersistence(mode, skipRemote))
        {
            val metadataBackend = remotePersistenceBackendOrNull() as? ContextResourceMetadataBackend
                ?: throw ContextAccessDeniedException(
                    ContextAccessOperation.WRITE,
                    ContextResourceKind.CONTEXT_WINDOW,
                    key,
                    ContextAccessDenialReason.METADATA_UNAVAILABLE
                )

            try
            {
                metadataBackend.resourceExists(ContextResourceKind.CONTEXT_WINDOW, key)
                    ?: throw ContextAccessDeniedException(
                        mutationFailureOperation(scope, metadata),
                        ContextResourceKind.CONTEXT_WINDOW,
                        key,
                        ContextAccessDenialReason.METADATA_UNAVAILABLE
                    )
            }

            catch(e: ContextAccessDeniedException)
            {
                throw ContextAccessDeniedException(
                    mutationFailureOperation(scope, metadata),
                    ContextResourceKind.CONTEXT_WINDOW,
                    key,
                    e.reason
                )
            }
        }

        else
        {
            bank.containsKey(key) || retrievalFunctions.containsKey(key) ||
                File("${TPipeConfig.getLorebookDir()}/$key.bank").exists()
        }

        val operation = if(!resourceExists)
        {
            ContextAccessOperation.CREATE
        }

        else
        {
            ContextAccessOperation.WRITE
        }

        if(!scope.allows(operation, metadata))
        {
            throw ContextAccessDeniedException(operation, ContextResourceKind.CONTEXT_WINDOW, key)
        }
    }

    /**
     * Enforce write access for a todo-list mutation. Todo creation is treated
     * as CREATE when no local todo value or file exists.
     *
     * @param key ContextBank key being mutated.
     * @param mode [StorageMode] used to locate the resource.
     * @param skipRemote Whether to bypass configured remote persistence.
     */
    private suspend fun authorizeTodoMutation(
        key: String,
        mode: StorageMode,
        skipRemote: Boolean
    )
    {
        val scope = ContextAccess.requireScopeOrNull(
            ContextAccessOperation.WRITE,
            ContextResourceKind.TODO_LIST,
            key
        ) ?: return
        val metadata = resourceMetadataOrNull(
            ContextResourceKind.TODO_LIST,
            key,
            mode,
            skipRemote,
            ContextAccessOperation.WRITE
        )
        if(metadata == null)
        {
            if(scope.enforcementMode == ContextAccessEnforcementMode.LEGACY_COMPATIBLE)
            {
                return
            }
            val exists = resourceExistsForAuthorization(
                ContextResourceKind.TODO_LIST,
                key,
                mode,
                skipRemote
            )
            throw ContextAccessDeniedException(
                if(exists == false) ContextAccessOperation.CREATE else ContextAccessOperation.WRITE,
                ContextResourceKind.TODO_LIST,
                key,
                ContextAccessDenialReason.METADATA_UNAVAILABLE
            )
        }

        if(!scope.allows(ContextAccessOperation.CREATE, metadata) &&
            !scope.allows(ContextAccessOperation.WRITE, metadata))
        {
            throw ContextAccessDeniedException(ContextAccessOperation.WRITE, ContextResourceKind.TODO_LIST, key)
        }

        val resourceExists = if(shouldUseRemotePersistence(mode, skipRemote))
        {
            val metadataBackend = remotePersistenceBackendOrNull() as? ContextResourceMetadataBackend
                ?: throw ContextAccessDeniedException(
                    ContextAccessOperation.WRITE,
                    ContextResourceKind.TODO_LIST,
                    key,
                    ContextAccessDenialReason.METADATA_UNAVAILABLE
                )
            try
            {
                metadataBackend.resourceExists(ContextResourceKind.TODO_LIST, key)
                    ?: throw ContextAccessDeniedException(
                        mutationFailureOperation(scope, metadata),
                        ContextResourceKind.TODO_LIST,
                        key,
                        ContextAccessDenialReason.METADATA_UNAVAILABLE
                    )
            }
            catch(e: ContextAccessDeniedException)
            {
                throw ContextAccessDeniedException(
                    mutationFailureOperation(scope, metadata),
                    ContextResourceKind.TODO_LIST,
                    key,
                    e.reason
                )
            }
        }
        else
        {
            todoList.containsKey(key) || File("${TPipeConfig.getTodoListDir()}/$key.todo").exists()
        }
        val operation = if(!resourceExists)
        {
            ContextAccessOperation.CREATE
        }
        else
        {
            ContextAccessOperation.WRITE
        }
        if(!scope.allows(operation, metadata))
        {
            throw ContextAccessDeniedException(operation, ContextResourceKind.TODO_LIST, key)
        }
    }

    /**
     * Authorize a typed create operation against proposed resource metadata.
     *
     * @param kind Kind of resource being created.
     * @param key ContextBank key for the new resource.
     * @param metadata Proposed authorization metadata.
     * @param mode [StorageMode] used to store the resource.
     * @param skipRemote Whether to bypass configured remote persistence.
     */
    private fun authorizeCreate(
        kind: ContextResourceKind,
        key: String,
        metadata: ContextResourceMetadata,
        mode: StorageMode,
        skipRemote: Boolean
    )
    {
        val scope = ContextAccess.requireScopeOrNull(
            ContextAccessOperation.CREATE,
            kind,
            key
        )
        validateCreationMetadata(kind, key, metadata)
        if(scope == null) return
        if(!scope.allows(ContextAccessOperation.CREATE, metadata))
        {
            throw ContextAccessDeniedException(
                ContextAccessOperation.CREATE,
                kind,
                key
            )
        }
        if(shouldUseRemotePersistence(mode, skipRemote) &&
            remotePersistenceBackendOrNull() !is ContextResourceMetadataBackend)
        {
            throw ContextAccessDeniedException(
                ContextAccessOperation.CREATE,
                kind,
                key,
                ContextAccessDenialReason.METADATA_UNAVAILABLE
            )
        }
    }

    /**
     * Reject metadata that this TPipe build cannot safely interpret.
     *
     * @param kind Kind of resource being created.
     * @param key ContextBank key for the new resource.
     * @param metadata Proposed metadata to validate.
     */
    private fun validateCreationMetadata(
        kind: ContextResourceKind,
        key: String,
        metadata: ContextResourceMetadata
    )
    {
        if(metadata.schemaVersion != ContextResourceMetadata.CURRENT_SCHEMA_VERSION)
        {
            throw ContextAccessDeniedException(
                ContextAccessOperation.CREATE,
                kind,
                key,
                ContextAccessDenialReason.INVALID_METADATA
            )
        }
    }

    /**
     * Reject creation when either a payload or an enrollment sidecar exists.
     *
     * @param kind Kind of resource being created.
     * @param key ContextBank key for the new resource.
     * @param mode [StorageMode] used to check for an existing payload.
     * @param skipRemote Whether to bypass configured remote persistence.
     */
    private suspend fun ensureResourceDoesNotExist(
        kind: ContextResourceKind,
        key: String,
        mode: StorageMode,
        skipRemote: Boolean
    )
    {
        val existingMetadata = try
        {
            if(shouldUseRemotePersistence(mode, skipRemote))
            {
                requireMetadataBackendForCreation(kind, key).getResourceMetadata(kind, key)
            }
            else
            {
                LocalContextResourceMetadataStore.getResourceMetadata(kind, key)
            }
        }
        catch(exception: ContextAccessDeniedException)
        {
            throw ContextAccessDeniedException(
                ContextAccessOperation.CREATE,
                kind,
                key,
                exception.reason
            )
        }

        if(existingMetadata != null &&
            (existingMetadata.schemaVersion != ContextResourceMetadata.CURRENT_SCHEMA_VERSION ||
                existingMetadata.resourceKind != kind))
        {
            throw ContextAccessDeniedException(
                ContextAccessOperation.CREATE,
                kind,
                key,
                ContextAccessDenialReason.INVALID_METADATA
            )
        }

        val resourceExists = resourceExistsForAuthorization(kind, key, mode, skipRemote)
        if(existingMetadata != null || resourceExists == true)
        {
            throw IllegalStateException(
                "Context resource '$key' already exists and cannot be created again."
            )
        }
        if(shouldUseRemotePersistence(mode, skipRemote) && resourceExists == null)
        {
            throw ContextAccessDeniedException(
                ContextAccessOperation.CREATE,
                kind,
                key,
                ContextAccessDenialReason.METADATA_UNAVAILABLE
            )
        }
    }

    /**
     * Resolve a remote metadata capability required for enrolled creation.
     *
     * @param kind Kind of resource being created.
     * @param key ContextBank key for the new resource.
     * @return The configured metadata-capable persistence backend.
     */
    private fun requireMetadataBackendForCreation(
        kind: ContextResourceKind,
        key: String
    ): ContextResourceMetadataBackend
    {
        return remotePersistenceBackendOrNull() as? ContextResourceMetadataBackend
            ?: throw ContextAccessDeniedException(
                ContextAccessOperation.CREATE,
                kind,
                key,
                ContextAccessDenialReason.METADATA_UNAVAILABLE
            )
    }

    /**
     * Select the only possible mutation operation when presence cannot be classified.
     *
     * @param scope Scope whose mutation rights are being inspected.
     * @param metadata Resource metadata used to compare CREATE and WRITE rights.
     * @return CREATE when only creation is possible; otherwise WRITE.
     */
    private fun mutationFailureOperation(
        scope: ContextAccessScope,
        metadata: ContextResourceMetadata
    ): ContextAccessOperation
    {
        return if(scope.allows(ContextAccessOperation.CREATE, metadata) &&
            !scope.allows(ContextAccessOperation.WRITE, metadata))
        {
            ContextAccessOperation.CREATE
        }
        else
        {
            ContextAccessOperation.WRITE
        }
    }

    /**
     * Resolve resource presence without retrieving a protected value.
     *
     * @param kind Kind of resource being checked.
     * @param key ContextBank key for the resource.
     * @param mode [StorageMode] used to locate the resource.
     * @param skipRemote Whether to bypass configured remote persistence.
     * @return `true` or `false` when presence is known, otherwise `null`.
     */
    private suspend fun resourceExistsForAuthorization(
        kind: ContextResourceKind,
        key: String,
        mode: StorageMode,
        skipRemote: Boolean
    ): Boolean?
    {
        if(shouldUseRemotePersistence(mode, skipRemote))
        {
            return (remotePersistenceBackendOrNull() as? ContextResourceMetadataBackend)
                ?.resourceExists(kind, key)
        }
        return resourceExistsLocally(kind, key)
    }

    /**
     * Reject APIs that would let a secured caller retain a mutable reference.
     *
     * @param kind Resource kind whose reference was requested.
     * @param key ContextBank storage key.
     * @throws ContextAccessDeniedException When a scope is active.
     */
    private fun rejectUnsafeReference(
        kind: ContextResourceKind,
        key: String
    )
    {
        val scope = ContextAccess.requireScopeOrNull(
            ContextAccessOperation.READ,
            kind,
            key
        )
        if(scope != null)
        {
            throw ContextAccessDeniedException(
                ContextAccessOperation.READ,
                kind,
                key,
                ContextAccessDenialReason.UNSAFE_REFERENCE
            )
        }
    }

    /**
     * Reject a secured remote enumeration before the remote key listing is
     * requested when the backend cannot expose authorization metadata.
     *
     * @param kind [ContextResourceKind] being enumerated.
     */
    private fun requireRemoteMetadataCapabilityForEnumeration(
        kind: ContextResourceKind
    )
    {
        val scope = ContextAccess.requireScopeOrNull(
            ContextAccessOperation.ENUMERATE,
            kind,
            "<enumeration>"
        ) ?: return
        if(!scope.hasEnumerationAuthority())
        {
            throw ContextAccessDeniedException(
                ContextAccessOperation.ENUMERATE,
                kind,
                "<enumeration>",
                ContextAccessDenialReason.MISSING_PERMISSION
            )
        }
        val backend = remotePersistenceBackendOrNull()
        if(backend !is ContextResourceMetadataBackend)
        {
            throw ContextAccessDeniedException(
                ContextAccessOperation.ENUMERATE,
                kind,
                "<remote>",
                ContextAccessDenialReason.METADATA_UNAVAILABLE
            )
        }
    }

    /**
     * Filter keys without exposing protected resources that the current scope
     * cannot enumerate. Legacy keys with no sidecar remain visible.
     *
     * @param keys Candidate keys returned by local or remote storage.
     * @param kind [ContextResourceKind] represented by [keys].
     * @param skipRemote Whether to bypass configured remote persistence.
     * @param forceRemote Whether every key should use remote storage metadata.
     * @return Keys visible to the active scope.
     */
    private suspend fun filterVisibleKeys(
        keys: List<String>,
        kind: ContextResourceKind,
        skipRemote: Boolean,
        forceRemote: Boolean = false
    ): List<String>
    {
        val scope = ContextAccess.requireScopeOrNull(
            ContextAccessOperation.ENUMERATE,
            kind,
            "<enumeration>"
        ) ?: return keys
        return keys.distinct().filter { key ->
            val mode = if(forceRemote) StorageMode.REMOTE else getStorageMode(key)
            val metadata = resourceMetadataOrNull(
                kind,
                key,
                mode,
                skipRemote,
                ContextAccessOperation.ENUMERATE
            )
            if(metadata == null)
            {
                scope.enforcementMode == ContextAccessEnforcementMode.LEGACY_COMPATIBLE
            }
            else
            {
                resourceExistsForAuthorization(kind, key, mode, skipRemote) == true &&
                    scope.allows(ContextAccessOperation.ENUMERATE, metadata)
            }
        }
    }

    /**
     * Resolve the mutex for a specific context page key.
     *
     * @param key The page key that needs coordinated access.
     * @return The mutex dedicated to that page key.
     */
    private fun getPageMutex(key: String): Mutex
    {
        return pageMutexes.computeIfAbsent(key) { Mutex() }
    }

    /** Resolve a client-only lock for remote create operations. */
    private fun getRemoteCreateMutex(key: String): Mutex
    {
        return remoteCreateMutexes.computeIfAbsent(key) { Mutex() }
    }

    /** Resolve a client-only lock for remote todo-list creation. */
    private fun getRemoteTodoCreateMutex(key: String): Mutex
    {
        return remoteTodoCreateMutexes.computeIfAbsent(key) { Mutex() }
    }

    /**
     * Resolve the mutex for a specific todo list key.
     *
     * @param key The todo list key that needs coordinated access.
     * @return The mutex dedicated to that todo key.
     */
    private fun getTodoMutex(key: String): Mutex
    {
        return todoMutexes.computeIfAbsent(key) { Mutex() }
    }

    /**
     * Create the snapshot that should be exposed to a caller for a context window.
     *
     * @param context Context window currently stored in the bank.
     * @param copy When true, return a deep copy instead of the shared reference.
     * @return Caller-facing context window value.
     */
    private fun snapshotContextWindow(context: ContextWindow, copy: Boolean): ContextWindow
    {
        return if(copy) context.deepCopy() else context
    }

    /**
     * Create the snapshot that should be exposed to a caller for a todo list.
     *
     * @param list Todo list currently stored in the bank.
     * @param copy When true, return a deep copy instead of the shared reference.
     * @return Caller-facing todo list value.
     */
    private fun snapshotTodoList(list: TodoList, copy: Boolean): TodoList
    {
        return if(copy) list.deepCopy() else list
    }

    /**
     * Load a context window for [key] while the caller already holds that page key's mutex.
     *
     * @param key The page key being loaded.
     * @param mode The storage mode for the page.
     * @return The loaded or cached context window.
     */
    private suspend fun loadContextWindowForKeyLocked(key: String, mode: StorageMode): ContextWindow
    {
        bank[key]?.let { return it }

        val diskPath = "${TPipeConfig.getLorebookDir()}/${key}.bank"
        if(!File(diskPath).exists())
        {
            return ContextWindow()
        }

        val context = deserialize<ContextWindow>(MemoryPersistence.readMemoryFile(diskPath)) ?: ContextWindow()

        when(mode)
        {
            StorageMode.DISK_ONLY ->
            {
                return context
            }

            StorageMode.DISK_WITH_CACHE, StorageMode.MEMORY_AND_DISK, StorageMode.MEMORY_ONLY ->
            {
                bank.putIfAbsent(key, context)
            }

            StorageMode.REMOTE -> { /* Handled by caller. */ }
        }

        return bank[key] ?: context
    }

    /**
     * Load a todo list for [key] while the caller already holds that todo key's mutex.
     *
     * @param key The todo-list key being loaded.
     * @param mode The storage mode for the todo list.
     * @return The loaded or cached todo list.
     */
    private suspend fun loadTodoListForKeyLocked(key: String, mode: StorageMode): TodoList
    {
        todoList[key]?.let { return it }

        val fileContents = MemoryPersistence.readMemoryFile("${TPipeConfig.getTodoListDir()}/${key}.todo")
        if(fileContents.isEmpty())
        {
            return TodoList()
        }

        val result = deserialize<TodoList>(fileContents) ?: TodoList()

        when(mode)
        {
            StorageMode.DISK_ONLY ->
            {
                return result
            }

            StorageMode.DISK_WITH_CACHE, StorageMode.MEMORY_AND_DISK, StorageMode.MEMORY_ONLY ->
            {
                todoList.putIfAbsent(key, result)
            }

            StorageMode.REMOTE -> { /* Handled by caller. */ }
        }

        return todoList[key] ?: result
    }

    /**
     * Update or create storage metadata for a key.
     *
     * @param key The context bank key
     * @param mode The storage mode for this key
     */
    private fun updateMetadata(key: String, mode: StorageMode)
    {
        storageMetadata.compute(key) { _, existing ->
            StorageMetadata(
                key = key,
                storageMode = mode,
                lastAccessed = System.currentTimeMillis(),
                accessCount = (existing?.accessCount ?: 0) + 1,
                sizeBytes = existing?.sizeBytes ?: 0L,
                version = existing?.version ?: 0L
            )
        }
    }

    /**
     * Track access to a key for cache statistics and eviction policy.
     *
     * @param key The context bank key being accessed
     */
    private fun trackAccess(key: String)
    {
        storageMetadata.computeIfPresent(key) { _, existing ->
            existing.copy(
                lastAccessed = System.currentTimeMillis(),
                accessCount = existing.accessCount + 1
            )
        }
    }

    /**
     * Resolve the page keys that a scoped caller may remove from the cache.
     *
     * Cache maintenance is a side effect of otherwise unrelated reads and
     * writes, so it must not inherit unrestricted process-wide authority. The
     * metadata checks happen before taking [cacheMutex]; this keeps sidecar I/O
     * out of the global cache critical section.
     *
     * @return Authorized cached page keys, or `null` when no scope is active.
     */
    private suspend fun authorizedContextEvictionKeys(): Set<String>?
    {
        val scope = ContextAccess.requireScopeOrNull(
            ContextAccessOperation.DELETE,
            ContextResourceKind.CONTEXT_WINDOW,
            "<eviction>"
        ) ?: return null

        val candidates = storageMetadata.values
            .filter { it.storageMode == StorageMode.DISK_WITH_CACHE && bank.containsKey(it.key) }
        val authorized = mutableSetOf<String>()

        for(candidate in candidates)
        {
            try
            {
                authorize(
                    ContextResourceKind.CONTEXT_WINDOW,
                    candidate.key,
                    ContextAccessOperation.DELETE,
                    candidate.storageMode,
                    skipRemote = false
                )
                authorized += candidate.key
            }

            catch(e: CancellationException)
            {
                throw e
            }

            catch(_: Exception)
            {
                // A protected or unavailable resource must remain cached.
            }
        }

        return authorized
    }

    /**
     * Resolve the todo keys that a scoped caller may remove from the cache.
     *
     * @return Authorized cached todo keys, or `null` when no scope is active.
     */
    private suspend fun authorizedTodoEvictionKeys(): Set<String>?
    {
        val scope = ContextAccess.requireScopeOrNull(
            ContextAccessOperation.DELETE,
            ContextResourceKind.TODO_LIST,
            "<eviction>"
        ) ?: return null

        val candidates = storageMetadata.values
            .filter { it.storageMode == StorageMode.DISK_WITH_CACHE && todoList.containsKey(it.key) }
        val authorized = mutableSetOf<String>()
        for(candidate in candidates)
        {
            try
            {
                authorize(
                    ContextResourceKind.TODO_LIST,
                    candidate.key,
                    ContextAccessOperation.DELETE,
                    candidate.storageMode,
                    skipRemote = false
                )
                authorized += candidate.key
            }
            catch(e: CancellationException)
            {
                throw e
            }
            catch(_: Exception)
            {
                // A protected or unavailable resource must remain cached.
            }
        }
        return authorized
    }

    /**
     * Enforce cache eviction policy based on configured limits.
     * Removes entries from memory when maxEntries or maxMemoryBytes limits are exceeded.
     */
    private suspend fun enforceEvictionPolicy()
    {
        val authorizedKeys = authorizedContextEvictionKeys()
        cacheMutex.withLock {
            enforceEvictionPolicyLocked(authorizedKeys)
        }
    }

    /**
     * Enforce cache eviction policy while holding [cacheMutex].
     *
     * @param authorizedKeys Optional keys that the active scope may evict.
     */
    private fun enforceEvictionPolicyLocked(authorizedKeys: Set<String>? = null)
    {
        if(cacheConfig.evictionPolicy == EvictionPolicy.MANUAL)
        {
            return
        }

        while(bank.size > cacheConfig.maxEntries)
        {
            if(evictLeastValuableLocked(authorizedKeys) == 0L)
            {
                break
            }
        }

        var totalBytes = bank.values.sumOf { estimateSize(it) }

        while(totalBytes > cacheConfig.maxMemoryBytes && bank.isNotEmpty())
        {
            val evictedSize = evictLeastValuableLocked(authorizedKeys)
            if(evictedSize == 0L)
            {
                break
            }
            totalBytes -= evictedSize
        }
    }

    /**
     * Evict the least valuable entry from memory based on configured eviction policy.
     * Only evicts entries with DISK_WITH_CACHE storage mode.
     *
     * @param authorizedKeys Optional keys that the active scope may evict.
     * @return Size in bytes of the evicted entry, or 0 if nothing was evicted.
     */
    private fun evictLeastValuableLocked(authorizedKeys: Set<String>? = null): Long
    {
        val candidates = storageMetadata.values
            .filter { bank.containsKey(it.key) }
            .filter { it.storageMode == StorageMode.DISK_WITH_CACHE }
            .filter { authorizedKeys == null || it.key in authorizedKeys }

        if(candidates.isEmpty())
        {
            return 0L
        }

        val toEvict = when(cacheConfig.evictionPolicy)
        {
            EvictionPolicy.LRU -> candidates.minByOrNull { it.lastAccessed }
            EvictionPolicy.LFU -> candidates.minByOrNull { it.accessCount }
            EvictionPolicy.FIFO -> candidates.minByOrNull { it.key }
            else -> null
        }

        if(toEvict != null)
        {
            val size = estimateSize(bank[toEvict.key])
            bank.remove(toEvict.key)
            return size
        }

        return 0L
    }

    /**
     * Estimate the size in bytes of a context window.
     * Uses serialization length as approximation.
     *
     * @param window The context window to measure
     * @return Approximate size in bytes
     */
    private fun estimateSize(window: ContextWindow?): Long
    {
        if(window == null) return 0L
        return serialize(window).length.toLong()
    }


    /**
     * Retrieve the existing banked context window reference.
     * This is a blocking compatibility wrapper and should not be used from coroutine-heavy internal code.
     * Use [getBankedContextWindowSuspend] internally instead.
     *
     * @return The current banked context window reference.
     */
    fun getBankedContextWindow() : ContextWindow
    {
        return ContextAccess.runBlockingWithCurrentScope {
            getBankedContextWindowSuspend()
        }
    }

    /**
     * Get a copy of the existing banked context window.
     *
     * @return A copy of the banked context window.
     */
    fun copyBankedContextWindow() : ContextWindow?
    {
        return getBankedContextWindow()
    }

    /**
     * Retrieve the existing banked context window using the suspend-safe code path.
     *
     * @param copy When true, return a deep copy instead of the stored reference.
     * @return The caller-facing banked context window snapshot.
     */
    suspend fun getBankedContextWindowSuspend(copy: Boolean = true): ContextWindow
    {
        authorize(
            ContextResourceKind.BANKED_CONTEXT,
            "<banked-context>",
            ContextAccessOperation.READ,
            StorageMode.MEMORY_ONLY,
            skipRemote = true
        )
        if(!copy)
        {
            rejectUnsafeReference(ContextResourceKind.BANKED_CONTEXT, "<banked-context>")
        }
        swapMutex.withLock {
            return snapshotContextWindow(bankedContextWindow, copy)
        }
    }

    /**
     * Retrieve the raw shared banked context window reference.
     * This is unsafe unless the caller guarantees exclusive access.
     *
     * @return The shared banked context window reference.
     * @throws ContextAccessDeniedException When called from a secured scope.
     */
    fun getBankedContextWindowReference() : ContextWindow
    {
        rejectUnsafeReference(ContextResourceKind.BANKED_CONTEXT, "<banked-context>")
        return bankedContextWindow
    }

    /**
     * replace or add a context window to the bank.
     *
     * Warning: Do not call this inside a coroutine without locking the mutex or using the withMutex version of this
     * function instead.
     *
     * @param key map key to replace
     * @param window Context window to replace the map key with.
     * @param mode Storage mode controlling memory and disk persistence behavior
     * @param skipRemote If true, skip remote delegation even if configured.
     */
    fun emplace(key: String, window: ContextWindow, mode: StorageMode, skipRemote: Boolean = false)
    {
        if(ContextAccess.currentScope() != null ||
            ContextAccess.currentUnscopedPolicy() == ContextAccessUnscopedPolicy.DENY)
        {
            ContextAccess.runBlockingWithCurrentScope {
                emplaceSuspend(key, window, mode, skipRemote, useWriteBack = false)
            }
            return
        }
        if(shouldUseRemotePersistence(mode, skipRemote))
        {
            ContextAccess.runBlockingWithCurrentScope {
                emplaceSuspend(key, window, mode, skipRemote, useWriteBack = false)
            }
            return
        }

        val bankDir = "${TPipeConfig.getLorebookDir()}/${key}.bank"

        when(mode)
        {
            StorageMode.MEMORY_ONLY ->
            {
                bank[key] = window
            }

            StorageMode.MEMORY_AND_DISK ->
            {
                bank[key] = window
                runBlocking {
                    MemoryPersistence.writeMemoryFile(bankDir, serialize(window))
                }
            }

            StorageMode.DISK_ONLY ->
            {
                runBlocking {
                    MemoryPersistence.writeMemoryFile(bankDir, serialize(window))
                }
            }

            StorageMode.DISK_WITH_CACHE ->
            {
                runBlocking {
                    MemoryPersistence.writeMemoryFile(bankDir, serialize(window))
                }
                bank[key] = window
                runBlocking {
                    enforceEvictionPolicy()
                }
            }

            StorageMode.REMOTE -> { /* Handled above */ }
        }

        updateMetadata(key, mode)
    }

    /**
     * Backward compatible emplace overload using persistToDisk boolean.
     * Maps to storage modes: persistToDisk=true -> MEMORY_AND_DISK, persistToDisk=false -> MEMORY_ONLY
     *
     * @param key map key to replace
     * @param window Context window to replace the map key with.
     * @param persistToDisk If true, stores to both memory and disk
     * @param skipRemote If true, skip remote delegation even if configured.
     */
    fun emplace(key: String, window: ContextWindow, persistToDisk: Boolean = false, skipRemote: Boolean = false)
    {
        val mode = if(persistToDisk) StorageMode.MEMORY_AND_DISK else StorageMode.MEMORY_ONLY
        emplace(key, window, mode, skipRemote)
    }

    /**
     * Suspend-safe emplace path for internal coroutine code.
     *
     * @param key Map key to replace.
     * @param window Context window to store.
     * @param mode Storage mode controlling memory and disk persistence behavior.
     * @param skipRemote If true, skip remote delegation even if configured.
     * @param useWriteBack If true, invoke a writeback callback registered for the key.
     */
    suspend fun emplaceSuspend(
        key: String,
        window: ContextWindow,
        mode: StorageMode,
        skipRemote: Boolean = false,
        useWriteBack: Boolean = true
    )
    {
        val activeScope = ContextAccess.requireScopeOrNull(
            ContextAccessOperation.WRITE,
            ContextResourceKind.CONTEXT_WINDOW,
            key
        )
        val storedWindow = if(activeScope == null) window else window.deepCopy()
        val writeBackFunction = if(useWriteBack) writeBackFunctions[key] else null
        if(writeBackFunction != null)
        {
            getPageMutex(key).withLock {
                authorizeContextMutation(key, mode, skipRemote)
                writeBackFunction(key, storedWindow)
            }
            return
        }

        if(shouldUseRemotePersistence(mode, skipRemote))
        {
            getRemoteCreateMutex(key).withLock {
                authorizeContextMutation(key, mode, skipRemote)
                requireRemotePersistenceBackend().putContextWindow(key, storedWindow)
                updateMetadata(key, mode)
            }
            return
        }

        val bankDir = "${TPipeConfig.getLorebookDir()}/${key}.bank"

        getPageMutex(key).withLock {
            authorizeContextMutation(key, mode, skipRemote)
            when(mode)
            {
                StorageMode.MEMORY_ONLY ->
                {
                    bank[key] = storedWindow
                }

                StorageMode.MEMORY_AND_DISK ->
                {
                    bank[key] = storedWindow
                    MemoryPersistence.writeMemoryFile(bankDir, serialize(storedWindow))
                }

                StorageMode.DISK_ONLY ->
                {
                    MemoryPersistence.writeMemoryFile(bankDir, serialize(storedWindow))
                }

                StorageMode.DISK_WITH_CACHE ->
                {
                    MemoryPersistence.writeMemoryFile(bankDir, serialize(storedWindow))
                    bank[key] = storedWindow
                }

                StorageMode.REMOTE -> { /* Handled above */ }
            }
        }

        updateMetadata(key, mode)

        if(mode == StorageMode.DISK_WITH_CACHE)
        {
            enforceEvictionPolicy()
        }
    }

    /**
     * Create a new ContextWindow and enroll it with authorization metadata.
     *
     * This is the preferred creation path for secured callers. Existing
     * [emplace] APIs remain available for legacy-compatible updates.
     *
     * @param key Storage key for the new [ContextWindow].
     * @param metadata [ContextResourceMetadata] to enroll with the resource.
     * @param window Initial [ContextWindow] payload.
     * @param mode [StorageMode] controlling memory, disk, or remote storage.
     * @param skipRemote Whether to bypass configured remote persistence.
     */
    fun createContextWindow(
        key: String,
        metadata: ContextResourceMetadata,
        window: ContextWindow,
        mode: StorageMode = StorageMode.MEMORY_ONLY,
        skipRemote: Boolean = false
    )
    {
        ContextAccess.runBlockingWithCurrentScope {
            createContextWindowSuspend(key, metadata, window, mode, skipRemote)
        }
    }

    /**
     * Suspend-safe creation of an enrolled [ContextWindow].
     *
     * @param key Storage key for the new [ContextWindow].
     * @param metadata [ContextResourceMetadata] to enroll with the resource.
     * @param window Initial [ContextWindow] payload.
     * @param mode [StorageMode] controlling memory, disk, or remote storage.
     * @param skipRemote Whether to bypass configured remote persistence.
     */
    suspend fun createContextWindowSuspend(
        key: String,
        metadata: ContextResourceMetadata,
        window: ContextWindow,
        mode: StorageMode = StorageMode.MEMORY_ONLY,
        skipRemote: Boolean = false
    )
    {
        require(metadata.resourceKind == ContextResourceKind.CONTEXT_WINDOW)
        require(key.isNotBlank()) { "Context resource key must not be blank." }
        validateCreationMetadata(ContextResourceKind.CONTEXT_WINDOW, key, metadata)
        val activeScope = ContextAccess.requireScopeOrNull(
            ContextAccessOperation.CREATE,
            ContextResourceKind.CONTEXT_WINDOW,
            key
        )
        val storedWindow = if(activeScope == null) window else window.deepCopy()

        if(shouldUseRemotePersistence(mode, skipRemote))
        {
            getRemoteCreateMutex(key).withLock {
                authorizeCreate(
                    ContextResourceKind.CONTEXT_WINDOW,
                    key,
                    metadata,
                    mode,
                    skipRemote
                )
                ensureResourceDoesNotExist(
                    ContextResourceKind.CONTEXT_WINDOW,
                    key,
                    mode,
                    skipRemote
                )
                val backend = requireRemotePersistenceBackend()
                val metadataBackend = requireMetadataBackendForCreation(
                    ContextResourceKind.CONTEXT_WINDOW,
                    key
                )
                metadataBackend.putResourceMetadata(ContextResourceKind.CONTEXT_WINDOW, key, metadata)
                try
                {
                    backend.putContextWindow(key, storedWindow)
                }
                catch(exception: Throwable)
                {
                    runCatching {
                        metadataBackend.deleteResourceMetadata(ContextResourceKind.CONTEXT_WINDOW, key)
                    }
                    throw exception
                }
                updateMetadata(key, mode)
            }
            return
        }

        getPageMutex(key).withLock {
            authorizeCreate(
                ContextResourceKind.CONTEXT_WINDOW,
                key,
                metadata,
                mode,
                skipRemote
            )
            ensureResourceDoesNotExist(
                ContextResourceKind.CONTEXT_WINDOW,
                key,
                mode,
                skipRemote
            )

            val bankPath = "${TPipeConfig.getLorebookDir()}/${key}.bank"
            try
            {
                when(mode)
                {
                    StorageMode.MEMORY_ONLY -> bank[key] = storedWindow
                    StorageMode.MEMORY_AND_DISK ->
                    {
                        MemoryPersistence.writeMemoryFile(bankPath, serialize(storedWindow))
                        bank[key] = storedWindow
                    }
                    StorageMode.DISK_ONLY ->
                        MemoryPersistence.writeMemoryFile(bankPath, serialize(storedWindow))
                    StorageMode.DISK_WITH_CACHE ->
                    {
                        MemoryPersistence.writeMemoryFile(bankPath, serialize(storedWindow))
                        bank[key] = storedWindow
                    }
                    StorageMode.REMOTE -> Unit
                }
                LocalContextResourceMetadataStore.putResourceMetadata(
                    ContextResourceKind.CONTEXT_WINDOW,
                    key,
                    metadata
                )
            }
            catch(exception: Throwable)
            {
                bank.remove(key)
                if(mode != StorageMode.MEMORY_ONLY)
                {
                    MemoryPersistence.deleteMemoryFile(bankPath)
                }
                runCatching {
                    LocalContextResourceMetadataStore.deleteResourceMetadata(
                        ContextResourceKind.CONTEXT_WINDOW,
                        key
                    )
                }
                throw exception
            }
            updateMetadata(key, mode)
        }

        if(mode == StorageMode.DISK_WITH_CACHE)
        {
            enforceEvictionPolicy()
        }
    }


    /**
     * Safely emplace a context window back using the mutex. This is the recommended way to emplace when possible.
     * This should always be used over the regular emplace if you are updating the context inside a pipe or pipeline.
     *
     * @param key map key to replace
     * @param window Context window to replace the map key with.
     * @param mode Storage mode controlling memory and disk persistence behavior
     * @param skipRemote If true, skip remote delegation even if configured.
     */
    suspend fun emplaceWithMutex(key: String, window: ContextWindow, mode: StorageMode, skipRemote: Boolean = false)
    {
        bankMutex.withLock {
            emplaceSuspend(key, window, mode, skipRemote, useWriteBack = true)
        }
    }

    /**
     * Backward compatible emplaceWithMutex overload using persistToDisk boolean.
     *
     * @param key map key to replace
     * @param window Context window to replace the map key with.
     * @param persistToDisk If true, stores to both memory and disk
     * @param skipRemote If true, skip remote delegation even if configured.
     */
    suspend fun emplaceWithMutex(key: String, window: ContextWindow, persistToDisk: Boolean = false, skipRemote: Boolean = false)
    {
        bankMutex.withLock {
            val mode = if(persistToDisk) StorageMode.MEMORY_AND_DISK else StorageMode.MEMORY_ONLY
            emplaceSuspend(key, window, mode, skipRemote, useWriteBack = true)
        }
    }

    /**
     * Delete the key file that is holding a persisting context bank key.
     * @param key The key to delete.
     * @param skipRemote If true, skip remote delegation even if configured.
     */
    fun deletePersistingBankKey(key: String, skipRemote: Boolean = false) : Boolean
    {
        return ContextAccess.runBlockingWithCurrentScope {
            deletePersistingBankKeySuspend(key, skipRemote)
        }
    }

    /**
     * Suspend-safe delete path for persisted context-bank files.
     *
     * @param key The key to delete.
     * @param skipRemote If true, skip remote delegation even if configured.
     * @return True if the delete succeeded.
     */
    suspend fun deletePersistingBankKeySuspend(key: String, skipRemote: Boolean = false) : Boolean
    {
        authorize(
            ContextResourceKind.CONTEXT_WINDOW,
            key,
            ContextAccessOperation.DELETE,
            getStorageMode(key),
            skipRemote
        )
        if(shouldUseRemotePersistence(getStorageMode(key), skipRemote))
        {
            return getRemoteCreateMutex(key).withLock {
                requireRemotePersistenceBackend().deleteContextWindow(key)
            }
        }

        val bankDir = "${TPipeConfig.getLorebookDir()}/${key}.bank"
        return getPageMutex(key).withLock {
            MemoryPersistence.deleteMemoryFile(bankDir)
        }
    }

    /**
     * Delete the key file that is holding a persisting context bank key, and lock with the bank mutex for thread
     * safety.
     * @param key The key to delete.
     * @param skipRemote If true, skip remote delegation even if configured.
     */
    suspend fun deletePersistingBankKeyWithMutex(key: String, skipRemote: Boolean = false) : Boolean
    {
        bankMutex.withLock {
            return deletePersistingBankKeySuspend(key, skipRemote)
        }
    }

    /**
     * Check whether a context page currently exists in memory, as a retrieval binding, or on disk.
     *
     * @param key Page key to inspect.
     * @return True when the page exists in the active local or remote store.
     */
    suspend fun contextWindowExistsSuspend(key: String): Boolean
    {
        authorize(
            ContextResourceKind.CONTEXT_WINDOW,
            key,
            ContextAccessOperation.READ,
            getStorageMode(key),
            skipRemote = false
        )
        if(shouldUseRemotePersistence(getStorageMode(key), skipRemote = false))
        {
            return getRemoteCreateMutex(key).withLock {
                requireRemotePersistenceBackend().getContextWindow(key) != null
            }
        }
        return contextWindowExistsLocallySuspend(key)
    }

    /**
     * Check whether a context page exists in this process without consulting a remote backend.
     *
     * @param key Page key to inspect.
     * @return True when the page exists in local memory, retrieval bindings, or on disk.
     */
    internal suspend fun contextWindowExistsLocallySuspend(key: String): Boolean
    {
        return getPageMutex(key).withLock {
            if(bank.containsKey(key) || retrievalFunctions.containsKey(key))
            {
                return@withLock true
            }

            File("${TPipeConfig.getLorebookDir()}/${key}.bank").exists()
        }
    }

    /**
     * Check page existence for the legacy write leash without enumerating the
     * bank. A caller that already named a write target must not need
     * ENUMERATE authority just to distinguish update from creation.
     *
     * @param key Page key to inspect.
     * @return `true` when the page exists in the active local or remote store.
     */
    internal suspend fun contextWindowExistsForWriteLeashSuspend(key: String): Boolean
    {
        val activeScope = ContextAccess.requireScopeOrNull(
            ContextAccessOperation.WRITE,
            ContextResourceKind.CONTEXT_WINDOW,
            key
        )
        val mode = getStorageMode(key)
        if(shouldUseRemotePersistence(mode, skipRemote = false))
        {
            return getRemoteCreateMutex(key).withLock {
                val backend = remotePersistenceBackendOrNull()
                if(activeScope != null)
                {
                    try
                    {
                        (backend as? ContextResourceMetadataBackend)
                            ?.resourceExists(ContextResourceKind.CONTEXT_WINDOW, key) == true
                    }

                    catch(e: ContextAccessDeniedException)
                    {
                        throw ContextAccessDeniedException(
                            ContextAccessOperation.WRITE,
                            ContextResourceKind.CONTEXT_WINDOW,
                            key,
                            e.reason
                        )
                    }
                }

                else
                {
                    backend?.getContextWindow(key) != null
                }
            }
        }
        return contextWindowExistsLocallySuspend(key)
    }

    /**
     * Blocking compatibility wrapper for [contextWindowExistsForWriteLeashSuspend].
     *
     * @param key Page key to inspect.
     * @return `true` when the page exists in the active local or remote store.
     */
    internal fun contextWindowExistsForWriteLeash(key: String): Boolean
    {
        return ContextAccess.runBlockingWithCurrentScope {
            contextWindowExistsForWriteLeashSuspend(key)
        }
    }

    /**
     * Check whether a todo list currently exists in memory or on disk.
     *
     * @param key Todo key to inspect.
     * @return True when the todo list exists in the active local or remote store.
     */
    suspend fun todoListExistsSuspend(key: String): Boolean
    {
        authorize(
            ContextResourceKind.TODO_LIST,
            key,
            ContextAccessOperation.READ,
            getStorageMode(key),
            skipRemote = false
        )
        if(shouldUseRemotePersistence(getStorageMode(key), skipRemote = false))
        {
            return getRemoteTodoCreateMutex(key).withLock {
                requireRemotePersistenceBackend().getTodoList(key) != null
            }
        }
        return todoListExistsLocallySuspend(key)
    }

    /**
     * Check whether a todo list exists in this process without consulting a remote backend.
     *
     * @param key Todo key to inspect.
     * @return True when the todo list exists in local memory or on disk.
     */
    internal suspend fun todoListExistsLocallySuspend(key: String): Boolean
    {
        return getTodoMutex(key).withLock {
            if(todoList.containsKey(key))
            {
                return@withLock true
            }

            File("${TPipeConfig.getTodoListDir()}/${key}.todo").exists()
        }
    }

    /**
     * Fully remove a context window from remote or local storage.
     * This clears persisted state, in-memory cache, and storage metadata together.
     *
     * @param key Page key to remove.
     * @param skipRemote If true, skip remote delegation even if configured.
     * @return True when the page existed and was removed, false otherwise.
     */
    suspend fun deleteContextWindowSuspend(key: String, skipRemote: Boolean = false): Boolean
    {
        authorize(
            ContextResourceKind.CONTEXT_WINDOW,
            key,
            ContextAccessOperation.DELETE,
            getStorageMode(key),
            skipRemote
        )
        if(shouldUseRemotePersistence(getStorageMode(key), skipRemote))
        {
            return getRemoteCreateMutex(key).withLock {
                val existedRemotely = requireRemotePersistenceBackend().deleteContextWindow(key)
                val metadataBackend = remotePersistenceBackendOrNull() as? ContextResourceMetadataBackend
                val metadataExisted = metadataBackend?.deleteResourceMetadata(ContextResourceKind.CONTEXT_WINDOW, key) == true
                val localExisted = getPageMutex(key).withLock {
                    val filePath = "${TPipeConfig.getLorebookDir()}/${key}.bank"
                    val existedInMemory = bank.remove(key) != null
                    val existedOnDisk = MemoryPersistence.deleteMemoryFile(filePath)
                    val existedAsRetrievalBinding = retrievalFunctions.remove(key) != null
                    writeBackFunctions.remove(key)
                    storageMetadata.remove(key)
                    existedInMemory || existedOnDisk || existedAsRetrievalBinding
                }

                existedRemotely || metadataExisted || localExisted
            }
        }

        return getPageMutex(key).withLock {
            val filePath = "${TPipeConfig.getLorebookDir()}/${key}.bank"
            val existedInMemory = bank.remove(key) != null
            val existedOnDisk = MemoryPersistence.deleteMemoryFile(filePath)
            val existedAsRetrievalBinding = retrievalFunctions.remove(key) != null
            writeBackFunctions.remove(key)
            storageMetadata.remove(key)
            LocalContextResourceMetadataStore.deleteResourceMetadata(ContextResourceKind.CONTEXT_WINDOW, key)
            existedInMemory || existedOnDisk || existedAsRetrievalBinding
        }
    }

    /**
     * Fully remove a todo list from remote or local storage.
     * This clears persisted state, in-memory cache, and storage metadata together.
     *
     * @param key Todo key to remove.
     * @param skipRemote If true, skip remote delegation even if configured.
     * @return True when the todo list existed and was removed, false otherwise.
     */
    suspend fun deleteTodoListSuspend(key: String, skipRemote: Boolean = false): Boolean
    {
        authorize(
            ContextResourceKind.TODO_LIST,
            key,
            ContextAccessOperation.DELETE,
            getStorageMode(key),
            skipRemote
        )
        if(shouldUseRemotePersistence(getStorageMode(key), skipRemote))
        {
            return getRemoteTodoCreateMutex(key).withLock {
                val existedRemotely = requireRemotePersistenceBackend().deleteTodoList(key)
                val metadataBackend = remotePersistenceBackendOrNull() as? ContextResourceMetadataBackend
                val metadataExisted = metadataBackend?.deleteResourceMetadata(ContextResourceKind.TODO_LIST, key) == true
                val localExisted = getTodoMutex(key).withLock {
                    val filePath = "${TPipeConfig.getTodoListDir()}/${key}.todo"
                    val existedInMemory = todoList.remove(key) != null
                    val existedOnDisk = MemoryPersistence.deleteMemoryFile(filePath)
                    storageMetadata.remove(key)
                    existedInMemory || existedOnDisk
                }

                existedRemotely || metadataExisted || localExisted
            }
        }

        return getTodoMutex(key).withLock {
            val filePath = "${TPipeConfig.getTodoListDir()}/${key}.todo"
            val existedInMemory = todoList.remove(key) != null
            val existedOnDisk = MemoryPersistence.deleteMemoryFile(filePath)
            storageMetadata.remove(key)
            LocalContextResourceMetadataStore.deleteResourceMetadata(ContextResourceKind.TODO_LIST, key)
            existedInMemory || existedOnDisk
        }
    }

    /**
     * Remove a context window from memory without deleting the disk file.
     * Useful for freeing memory while keeping data persisted.
     *
     * @param key The context bank key to evict from memory
     * @return true if the key was in memory and was removed, false otherwise
     */
    fun evictFromMemory(key: String): Boolean
    {
        val activeScope = ContextAccess.requireScopeOrNull(
            ContextAccessOperation.DELETE,
            ContextResourceKind.CONTEXT_WINDOW,
            key
        )
        if(activeScope != null)
        {
            ContextAccess.runBlockingWithCurrentScope {
                authorize(
                    ContextResourceKind.CONTEXT_WINDOW,
                    key,
                    ContextAccessOperation.DELETE,
                    getStorageMode(key),
                    skipRemote = false
                )
            }
        }
        return bank.remove(key) != null
    }

    /**
     * Thread-safe version of evictFromMemory().
     * Remove a context window from memory without deleting the disk file.
     *
     * @param key The context bank key to evict from memory
     * @return true if the key was in memory and was removed, false otherwise
     */
    suspend fun evictFromMemoryWithMutex(key: String): Boolean
    {
        bankMutex.withLock {
            return evictFromMemory(key)
            }
    }

    /**
     * Remove all context windows from memory without deleting disk files.
     * Useful for clearing memory while keeping all data persisted.
     */
    fun evictAllFromMemory()
    {
        val activeScope = ContextAccess.requireScopeOrNull(
            ContextAccessOperation.DELETE,
            ContextResourceKind.CONTEXT_WINDOW,
            "<eviction>"
        )
        if(activeScope != null)
        {
            ContextAccess.runBlockingWithCurrentScope {
                bank.keys.forEach { key ->
                    authorize(
                        ContextResourceKind.CONTEXT_WINDOW,
                        key,
                        ContextAccessOperation.DELETE,
                        getStorageMode(key),
                        skipRemote = false
                    )
                }
            }
        }
        bank.clear()
    }

    /**
     * Thread-safe version of evictAllFromMemory().
     * Remove all context windows from memory without deleting disk files.
     */
    suspend fun evictAllFromMemoryWithMutex()
    {
        bankMutex.withLock {
            evictAllFromMemory()
            }
    }

    /**
     * Configure cache policy for DISK_WITH_CACHE storage mode.
     * Controls memory limits and eviction behavior.
     *
     * @param config Cache configuration with memory limits and eviction policy
     */
    fun configureCachePolicy(config: CacheConfig)
    {
        ContextAccess.runBlockingWithCurrentScope {
            configureCachePolicySuspend(config)
        }
    }

    /**
     * Suspend-safe cache configuration path.
     *
     * @param config Cache configuration with memory limits and eviction policy.
     */
    suspend fun configureCachePolicySuspend(config: CacheConfig)
    {
        cacheMutex.withLock {
            cacheConfig = config
        }
        enforceEvictionPolicy()
        enforceTodoListEvictionPolicy()
    }

    /**
     * Get current cache statistics including memory usage and hit rates.
     *
     * @return Cache statistics snapshot
     */
    fun getCacheStatistics(): CacheStatistics
    {
        val memoryEntries = bank.size
        val diskOnlyEntries = storageMetadata.values.count { it.storageMode == StorageMode.DISK_ONLY }
        val totalBytes = bank.values.sumOf { estimateSize(it) }

        val totalAccesses = storageMetadata.values.sumOf { it.accessCount }
        val cacheHitRate = if(totalAccesses == 0) 0.0 else
            {
            val hits = storageMetadata.values
                .filter { bank.containsKey(it.key) }
                .sumOf { it.accessCount }
            hits.toDouble() / totalAccesses.toDouble()
            }

        return CacheStatistics(
            memoryEntries = memoryEntries,
            diskOnlyEntries = diskOnlyEntries,
            totalMemoryBytes = totalBytes,
            cacheHitRate = cacheHitRate
        )
    }

    /**
     * Clear all cached entries (DISK_WITH_CACHE mode only).
     * Does not affect MEMORY_ONLY or MEMORY_AND_DISK entries.
     */
    fun clearCache()
    {
        ContextAccess.runBlockingWithCurrentScope {
            clearCacheSuspend()
        }
    }

    /**
     * Suspend-safe cache clear path.
     */
    suspend fun clearCacheSuspend()
    {
        val authorizedKeys = authorizedContextEvictionKeys()
        cacheMutex.withLock {
            val diskWithCacheKeys = storageMetadata.values
                .filter { it.storageMode == StorageMode.DISK_WITH_CACHE }
                .filter { authorizedKeys == null || it.key in authorizedKeys }
                .map { it.key }

            for(key in diskWithCacheKeys)
            {
                bank.remove(key)
            }
        }
    }

    /**
     * Set the storage mode for a specific key.
     * This controls how the key is stored and cached.
     *
     * @param key The context bank key
     * @param mode The storage mode to apply
     */
    fun setStorageMode(key: String, mode: StorageMode)
    {
        updateMetadata(key, mode)
    }

    /**
     * Get the storage mode for a specific key.
     * Returns MEMORY_AND_DISK if no mode has been set (default for backward compatibility).
     *
     * @param key The context bank key
     * @return The storage mode for this key
     */
    fun getStorageMode(key: String): StorageMode
    {
        return storageMetadata[key]?.storageMode ?: StorageMode.MEMORY_AND_DISK
    }

    /**
     * Return whether any known page is explicitly configured for remote storage.
     *
     * This is used by page-agnostic compatibility APIs, such as lock listings,
     * that cannot receive a page key from their caller.
     *
     * @return True when at least one page has [StorageMode.REMOTE] metadata.
     */
    fun hasRemoteStorageMode(): Boolean
    {
        return storageMetadata.values.any { it.storageMode == StorageMode.REMOTE }
    }

    /**
     * Thread-safe version of setStorageMode().
     *
     * @param key The context bank key
     * @param mode The storage mode to apply
     */
    suspend fun setStorageModeWithMutex(key: String, mode: StorageMode)
    {
        bankMutex.withLock {
            setStorageMode(key, mode)
            }
    }


    /**
     * Update the banked context window with a new context.
     *
     * @param newContext New banked context window to store.
     */
    fun updateBankedContext(newContext: ContextWindow)
    {
        ContextAccess.runBlockingWithCurrentScope {
            updateBankedContextSuspend(newContext)
        }
    }

    /**
     * Safely update the banked context window using mutex.
     *
     * @param newContext New banked context window to store.
     */
    suspend fun updateBankedContextWithMutex(newContext: ContextWindow)
    {
        updateBankedContextSuspend(newContext)
    }

    /**
     * Suspend-safe banked context update used by internal coroutine code.
     *
     * @param newContext New banked context snapshot to store.
     */
    suspend fun updateBankedContextSuspend(newContext: ContextWindow)
    {
        authorize(
            ContextResourceKind.BANKED_CONTEXT,
            "<banked-context>",
            ContextAccessOperation.WRITE,
            StorageMode.MEMORY_ONLY,
            skipRemote = true
        )
        swapMutex.withLock {
            bankedContextWindow = newContext.deepCopy()
        }
    }


    /**
     * Bank swap the context window for one that is on another page.
     * Warning: Do not call this inside a coroutine or outside the main thread. Use the WithMutex version instead.
     *
     * @param key page key for the banked context window we want to pull into visibility.
     *
     * @see swapBankWithMutex
     */
    fun swapBank(key: String, copy: Boolean = true)
    {
        ContextAccess.runBlockingWithCurrentScope {
            swapBankSuspend(key, copy)
        }
    }

    /**
     * Function to safely bank swap inside a coroutine or multithreaded environment.
     *
     * @param key Page key to load into the banked context window.
     * @param copy Whether to store a defensive copy.
     * @see swapBank
     */
    suspend fun swapBankWithMutex(key: String, copy: Boolean = true)
    {
        bankMutex.withLock {
            swapBankSuspend(key, copy)
        }
    }

    /**
     * Suspend-safe bank swap used by internal coroutine code.
     *
     * @param key Page key for the banked context window we want to pull into visibility.
     * @param copy When true, store a snapshot instead of the shared reference.
     */
    suspend fun swapBankSuspend(key: String, copy: Boolean = true)
    {
        authorize(
            ContextResourceKind.BANKED_CONTEXT,
            "<banked-context>",
            ContextAccessOperation.WRITE,
            StorageMode.MEMORY_ONLY,
            skipRemote = true
        )
        val context = getContextFromBankSuspend(key, copy)
        swapMutex.withLock {
            bankedContextWindow = context
        }
    }

    /**
     * Safely retrieve a context window from the bank using mutex.
     *
     * @param key Page key to retrieve.
     * @param copy Whether to return a defensive copy.
     * @param skipRemote Whether to bypass configured remote persistence.
     * @return The requested context window.
     */
    suspend fun getContextFromBankWithMutex(key: String, copy: Boolean = true, skipRemote: Boolean = false) : ContextWindow
    {
        bankMutex.withLock {
            return getContextFromBankSuspend(key, copy, skipRemote)
        }
    }

    /**
     * Safely retrieve a todo list from the bank using mutex.
     *
     * @param key Todo-list key to retrieve.
     * @param copy Whether to return a defensive copy.
     * @param skipRemote Whether to bypass configured remote persistence.
     * @return The requested todo list.
     */
    suspend fun getPagedTodoListWithMutex(key: String, copy: Boolean = true, skipRemote: Boolean = false) : TodoList
    {
        todoMutex.withLock {
            return getPagedTodoListSuspend(key, copy, skipRemote)
        }
    }


    /**
     * Retrieve a banked context window directly. By default, this returns a copy for safety but can also return
     * a direct reference.
     *
     * @param key The page key for the bank
     * @param copy If true, a deep copy will be made using serialization. Otherwise, return the reference directly.
     * Defaults to true.
     * @param skipRemote If true, skip remote delegation even if configured.
     * @return The requested context window.
     */
    fun getContextFromBank(key: String, copy: Boolean = true, skipRemote: Boolean = false) : ContextWindow
    {
        return ContextAccess.runBlockingWithCurrentScope {
            getContextFromBankSuspend(key, copy, skipRemote)
        }
    }

    /**
     * Suspend-safe page retrieval path used by internal coroutine code.
     *
     * @param key The page key for the bank.
     * @param copy If true, return a deep copy instead of the shared reference.
     * @param skipRemote If true, skip remote delegation even if configured.
     * @return The requested context window or an empty [ContextWindow].
     */
    suspend fun getContextFromBankSuspend(key: String, copy: Boolean = true, skipRemote: Boolean = false) : ContextWindow
    {
        authorize(
            ContextResourceKind.CONTEXT_WINDOW,
            key,
            ContextAccessOperation.READ,
            getStorageMode(key),
            skipRemote
        )
        if(!copy)
        {
            rejectUnsafeReference(ContextResourceKind.CONTEXT_WINDOW, key)
        }
        retrievalFunctions[key]?.let { function ->
            val context = function(key)
                ?: throw IllegalStateException("Retrieval function for key '$key' failed to return a context window.")

            return snapshotContextWindow(context, copy)
        }

        val mode = getStorageMode(key)
        if(shouldUseRemotePersistence(mode, skipRemote))
        {
            return getRemoteCreateMutex(key).withLock {
                if(ContextLock.isPageLockedSuspend(key, skipRemote))
                {
                    return@withLock ContextWindow()
                }

                snapshotContextWindow(
                    requireRemotePersistenceBackend().getContextWindow(key) ?: ContextWindow(),
                    copy
                )
            }
        }

        if(ContextLock.isPageLockedSuspend(key, skipRemote))
        {
            return ContextWindow()
        }

        trackAccess(key)

        return getPageMutex(key).withLock {
            snapshotContextWindow(loadContextWindowForKeyLocked(key, mode), copy)
        }.also {
            if(mode == StorageMode.DISK_WITH_CACHE)
            {
                enforceEvictionPolicy()
            }
        }
    }

    /**
     * Mutate the shared in-memory context reference for a page while holding that page's mutex.
     * This is intended for metadata-only mutations that should not immediately persist to disk.
     *
     * @param key The page key to mutate.
     * @param skipRemote If true, skip remote delegation even if configured.
     * @param block Mutation to apply while the page lock is held.
     * @return The mutated shared context reference.
     */
    suspend fun withContextWindowReferenceSuspend(
        key: String,
        skipRemote: Boolean = false,
        block: (ContextWindow) -> Unit
    ): ContextWindow
    {
        authorize(
            ContextResourceKind.CONTEXT_WINDOW,
            key,
            ContextAccessOperation.WRITE,
            getStorageMode(key),
            skipRemote
        )
        rejectUnsafeReference(ContextResourceKind.CONTEXT_WINDOW, key)
        return withContextWindowReferenceForContextLock(key, skipRemote, block)
    }

    /**
     * Internal lock-maintenance path that preserves ContextLock's independent
     * metadata semantics without exposing a retained reference to callers.
     *
     * @param key Page key whose reference is being accessed.
     * @param skipRemote Whether to bypass configured remote persistence.
     * @param block Mutation or lock-maintenance operation to apply.
     * @return The context window used by the lock-maintenance operation.
     */
    internal suspend fun withContextWindowReferenceForContextLock(
        key: String,
        skipRemote: Boolean = false,
        block: (ContextWindow) -> Unit
    ): ContextWindow
    {
        val mode = getStorageMode(key)
        if(shouldUseRemotePersistence(mode, skipRemote))
        {
            return getRemoteCreateMutex(key).withLock {
                if(!skipRemote && ContextLock.isPageLockedSuspend(key, skipRemote))
                {
                    return@withLock ContextWindow()
                }

                val context = requireRemotePersistenceBackend().getContextWindow(key) ?: ContextWindow()
                block(context)
                context
            }
        }

        return getPageMutex(key).withLock {
            val context = loadContextWindowForKeyLocked(key, mode)
            block(context)
            context
        }
    }

    /**
     * Perform an atomic read-modify-write on a context window while holding the page's mutex.
     *
     * @param key The page key to mutate.
     * @param mode Storage mode controlling persistence after the mutation.
     * @param skipRemote If true, skip remote delegation even if configured.
     * @param block Mutation to apply to the working snapshot before it is stored.
     * @return The stored context window snapshot after mutation.
     */
    suspend fun mutateContextWindowSuspend(
        key: String,
        mode: StorageMode = getStorageMode(key),
        skipRemote: Boolean = false,
        block: (ContextWindow) -> Unit
    ): ContextWindow
    {
        authorize(
            ContextResourceKind.CONTEXT_WINDOW,
            key,
            ContextAccessOperation.WRITE,
            mode,
            skipRemote
        )
        if(shouldUseRemotePersistence(mode, skipRemote))
        {
            return getRemoteCreateMutex(key).withLock {
                if(ContextLock.isPageLockedSuspend(key, skipRemote))
                {
                    return@withLock ContextWindow()
                }

                val remoteContext = requireRemotePersistenceBackend().getContextWindow(key) ?: ContextWindow()
                block(remoteContext)
                requireRemotePersistenceBackend().putContextWindow(key, remoteContext)
                remoteContext.deepCopy()
            }
        }

        return getPageMutex(key).withLock {
            val existingContext = loadContextWindowForKeyLocked(key, mode)

            val workingContext = existingContext.deepCopy()
            block(workingContext)

            when(mode)
            {
                StorageMode.MEMORY_ONLY ->
                {
                    bank[key] = workingContext
                }

                StorageMode.MEMORY_AND_DISK ->
                {
                    bank[key] = workingContext
                    MemoryPersistence.writeMemoryFile("${TPipeConfig.getLorebookDir()}/${key}.bank", serialize(workingContext))
                }

                StorageMode.DISK_ONLY ->
                {
                    MemoryPersistence.writeMemoryFile("${TPipeConfig.getLorebookDir()}/${key}.bank", serialize(workingContext))
                }

                StorageMode.DISK_WITH_CACHE ->
                {
                    MemoryPersistence.writeMemoryFile("${TPipeConfig.getLorebookDir()}/${key}.bank", serialize(workingContext))
                    bank[key] = workingContext
                }

                StorageMode.REMOTE -> { /* Handled above */ }
            }

            updateMetadata(key, mode)
            workingContext.deepCopy()
        }.also {
            if(mode == StorageMode.DISK_WITH_CACHE)
            {
                enforceEvictionPolicy()
            }
        }
    }

    /**
     * Access function to get all the pages that are stored inside the context bank.
     *
     * @param skipRemote If true, skip remote keys even if configured.
     * @return All visible page keys.
     */
    fun getPageKeys(skipRemote: Boolean = false) : List<String>
    {
        return ContextAccess.runBlockingWithCurrentScope {
            getPageKeysSuspend(skipRemote)
        }
    }

    /**
     * Suspend-safe retrieval of page keys for internal coroutine code.
     *
     * @param skipRemote If true, skip remote keys even if configured.
     * @return All visible page keys.
     */
    suspend fun getPageKeysSuspend(skipRemote: Boolean = false) : List<String>
    {
        ContextAccess.requireScopeOrNull(
            ContextAccessOperation.ENUMERATE,
            ContextResourceKind.CONTEXT_WINDOW,
            "<enumeration>"
        )
        val localKeys = (bank.keys + retrievalFunctions.keys).distinct()
        if(!skipRemote &&
            (TPipeConfig.useRemoteMemoryGlobally ||
                storageMetadata.values.any { it.storageMode == StorageMode.REMOTE }))
        {
            requireRemoteMetadataCapabilityForEnumeration(ContextResourceKind.CONTEXT_WINDOW)
            val remoteKeys = requireRemotePersistenceBackend().listContextWindowKeys()
            return (filterVisibleKeys(localKeys, ContextResourceKind.CONTEXT_WINDOW, skipRemote) +
                filterVisibleKeys(remoteKeys, ContextResourceKind.CONTEXT_WINDOW, skipRemote, forceRemote = true)).distinct()
        }
        return filterVisibleKeys(localKeys, ContextResourceKind.CONTEXT_WINDOW, skipRemote)
    }

    /**
     * Return local page keys to [ContextLock] without applying agent authority.
     *
     * @return Local page keys known to this process.
     */
    internal fun getPageKeysForContextLockSuspend(): List<String>
    {
        return (bank.keys + retrievalFunctions.keys).distinct()
    }

    /**
     * Require explicit enumeration authority for strict access-aware tools.
     * Legacy enumeration remains filtering-based for compatibility.
     *
     * @param kind Resource kind being enumerated.
     */
    internal fun requireEnumerationAccess(kind: ContextResourceKind)
    {
        val scope = ContextAccess.requireScopeOrNull(
            ContextAccessOperation.ENUMERATE,
            kind,
            "<enumeration>"
        ) ?: return
        if(!scope.hasEnumerationAuthority())
        {
            throw ContextAccessDeniedException(
                ContextAccessOperation.ENUMERATE,
                kind,
                "<enumeration>",
                ContextAccessDenialReason.MISSING_PERMISSION
            )
        }
    }

    /**
     * Access function to get all the todo list keys that are stored inside the context bank.
     *
     * @param skipRemote If true, skip remote keys even if configured.
     * @return All visible todo-list keys.
     */
    fun getTodoListKeys(skipRemote: Boolean = false) : List<String>
    {
        return ContextAccess.runBlockingWithCurrentScope {
            getTodoListKeysSuspend(skipRemote)
        }
    }

    /**
     * Suspend-safe retrieval of todo-list keys for internal coroutine code.
     *
     * @param skipRemote If true, skip remote keys even if configured.
     * @return All visible todo-list keys.
     */
    suspend fun getTodoListKeysSuspend(skipRemote: Boolean = false) : List<String>
    {
        ContextAccess.requireScopeOrNull(
            ContextAccessOperation.ENUMERATE,
            ContextResourceKind.TODO_LIST,
            "<enumeration>"
        )
        val localKeys = todoList.keys.toList()
        if(!skipRemote &&
            (TPipeConfig.useRemoteMemoryGlobally ||
                storageMetadata.values.any { it.storageMode == StorageMode.REMOTE }))
        {
            requireRemoteMetadataCapabilityForEnumeration(ContextResourceKind.TODO_LIST)
            val remoteKeys = requireRemotePersistenceBackend().listTodoListKeys()
            return (filterVisibleKeys(localKeys, ContextResourceKind.TODO_LIST, skipRemote) +
                filterVisibleKeys(remoteKeys, ContextResourceKind.TODO_LIST, skipRemote, forceRemote = true)).distinct()
        }
        return filterVisibleKeys(localKeys, ContextResourceKind.TODO_LIST, skipRemote)
    }

    /**
     * Clear all banked context. Useful when some code is checking if this contains data or not and applies logic
     * if it does.
     */
    fun clearBankedContext()
    {
        ContextAccess.runBlockingWithCurrentScope {
            updateBankedContextSuspend(ContextWindow())
        }
    }

    /**
     * Register the opaque authorization metadata for a ContextBank resource.
     *
     * Registration is a trusted-host operation. It does not alter the stored
     * ContextWindow or TodoList payload and is the explicit action that turns a
     * legacy-shared resource into a protected resource.
     *
     * @param key ContextBank page or todo key.
     * @param metadata Versioned metadata describing the resource.
     */
    fun registerResourceMetadata(key: String, metadata: ContextResourceMetadata)
    {
        ContextAccess.runBlockingWithCurrentScope {
            registerResourceMetadataSuspend(key, metadata)
        }
    }

    /**
     * Suspend-safe registration of authorization metadata.
     *
     * @param key ContextBank page or todo key.
     * @param metadata Versioned metadata describing the resource.
     */
    suspend fun registerResourceMetadataSuspend(key: String, metadata: ContextResourceMetadata)
    {
        requireTrustedMetadataAdministration()
        require(key.isNotBlank()) { "Context resource key must not be blank." }
        val mode = getStorageMode(key)
        if(shouldUseRemotePersistence(mode, skipRemote = false))
        {
            val backend = remotePersistenceBackendOrNull()
            if(backend !is ContextResourceMetadataBackend)
            {
                throw IllegalStateException(
                    "Remote resource metadata requires a ContextResourceMetadataBackend capability."
                )
            }
            backend.putResourceMetadata(metadata.resourceKind, key, metadata)
            return
        }
        LocalContextResourceMetadataStore.putResourceMetadata(metadata.resourceKind, key, metadata)
    }

    /**
     * Remove authorization metadata. Removing a sidecar returns the resource
     * to legacy-shared behavior; callers should use this only as a trusted
     * administrative operation.
     *
     * @param key ContextBank page or todo key.
     * @param kind Resource kind whose metadata is being removed.
     * @return `true` when a sidecar was deleted.
     */
    fun deleteResourceMetadata(key: String, kind: ContextResourceKind): Boolean
    {
        return ContextAccess.runBlockingWithCurrentScope {
            deleteResourceMetadataSuspend(key, kind)
        }
    }

    /**
     * Suspend-safe removal of resource authorization metadata.
     *
     * @param key ContextBank page or todo key.
     * @param kind Resource kind whose metadata is being removed.
     * @return `true` when a sidecar was deleted.
     */
    suspend fun deleteResourceMetadataSuspend(key: String, kind: ContextResourceKind): Boolean
    {
        requireTrustedMetadataAdministration()
        val mode = getStorageMode(key)
        if(shouldUseRemotePersistence(mode, skipRemote = false))
        {
            val backend = remotePersistenceBackendOrNull()
            if(backend !is ContextResourceMetadataBackend)
            {
                throw IllegalStateException(
                    "Remote resource metadata requires a ContextResourceMetadataBackend capability."
                )
            }
            return backend.deleteResourceMetadata(kind, key)
        }
        return LocalContextResourceMetadataStore.deleteResourceMetadata(kind, key)
    }

    /**
     * Resolve resource metadata for trusted administration and diagnostics.
     * This method does not expose stored values.
     *
     * @param key ContextBank page or todo key.
     * @param kind Resource kind whose metadata is requested.
     * @return Resource metadata, or `null` when no sidecar exists.
     */
    suspend fun getResourceMetadataSuspend(
        key: String,
        kind: ContextResourceKind
    ): ContextResourceMetadata?
    {
        requireTrustedMetadataAdministration()
        return resourceMetadataOrNull(kind, key, getStorageMode(key), skipRemote = false)
    }

    /**
     * Read metadata from this process's local sidecar store without consulting remote persistence.
     * This is used by [MemoryServer], whose metadata routes describe the server's local resources.
     *
     * @param key ContextBank page or todo key.
     * @param kind Resource kind whose metadata is requested.
     * @return Resource metadata, or `null` when no sidecar exists.
     */
    internal suspend fun getLocalResourceMetadataSuspend(
        key: String,
        kind: ContextResourceKind
    ): ContextResourceMetadata?
    {
        requireTrustedMetadataAdministration()
        return LocalContextResourceMetadataStore.getResourceMetadata(kind, key)
    }

    /**
     * Register metadata in this process's local sidecar store without consulting remote persistence.
     *
     * @param key ContextBank page or todo key.
     * @param metadata Versioned metadata describing the resource.
     */
    internal suspend fun registerLocalResourceMetadataSuspend(
        key: String,
        metadata: ContextResourceMetadata
    )
    {
        requireTrustedMetadataAdministration()
        require(key.isNotBlank()) { "Context resource key must not be blank." }
        LocalContextResourceMetadataStore.putResourceMetadata(metadata.resourceKind, key, metadata)
    }

    /**
     * Delete metadata from this process's local sidecar store without consulting remote persistence.
     *
     * @param key ContextBank page or todo key.
     * @param kind Resource kind whose metadata is being removed.
     * @return `true` when a sidecar was deleted.
     */
    internal suspend fun deleteLocalResourceMetadataSuspend(
        key: String,
        kind: ContextResourceKind
    ): Boolean
    {
        requireTrustedMetadataAdministration()
        return LocalContextResourceMetadataStore.deleteResourceMetadata(kind, key)
    }

    /** Metadata administration is a host operation, never an agent capability. */
    private fun requireTrustedMetadataAdministration()
    {
        check(ContextAccess.currentScope() == null)
        {
            "Context resource metadata administration must run outside an execution scope."
        }
    }

    /**
     * Require access to a resource without loading its value.
     *
     * This is the common authorization hook for higher-level TPipe facilities
     * such as secure PCP tools. It is a no-op when no opt-in scope is active.
     *
     * @param key ContextBank page or todo key.
     * @param kind Resource kind being accessed.
     * @param operation Operation to authorize.
     * @param skipRemote Whether remote storage should be bypassed.
     */
    suspend fun requireAccessSuspend(
        key: String,
        kind: ContextResourceKind,
        operation: ContextAccessOperation,
        skipRemote: Boolean = false
    )
    {
        authorize(kind, key, operation, getStorageMode(key), skipRemote)
    }

    /**
     * Get a todo list by it's page key.
     *
     * @param key Page key for the todo list.
     * @param copy If true, return a deep copy instead of the shared reference.
     * @param skipRemote If true, skip remote delegation even if configured.
     * @return The requested todo list or an empty [TodoList].
     */
    fun getPagedTodoList(key: String, copy: Boolean = true, skipRemote: Boolean = false) : TodoList
    {
        return ContextAccess.runBlockingWithCurrentScope {
            getPagedTodoListSuspend(key, copy, skipRemote)
        }
    }

    /**
     * Suspend-safe todo-list retrieval path used by internal coroutine code.
     *
     * @param key Page key for the todo list.
     * @param copy If true, return a deep copy instead of the shared reference.
     * @param skipRemote If true, skip remote delegation even if configured.
     * @return The requested todo list or an empty [TodoList].
     */
    suspend fun getPagedTodoListSuspend(key: String, copy: Boolean = true, skipRemote: Boolean = false) : TodoList
    {
        authorize(
            ContextResourceKind.TODO_LIST,
            key,
            ContextAccessOperation.READ,
            getStorageMode(key),
            skipRemote
        )
        if(!copy)
        {
            rejectUnsafeReference(ContextResourceKind.TODO_LIST, key)
        }
        if(shouldUseRemotePersistence(getStorageMode(key), skipRemote))
        {
            return getRemoteTodoCreateMutex(key).withLock {
                if(ContextLock.isPageLockedSuspend(key, skipRemote))
                {
                    return@withLock TodoList()
                }

                snapshotTodoList(
                    requireRemotePersistenceBackend().getTodoList(key) ?: TodoList(),
                    copy
                )
            }
        }

        trackAccess(key)
        val mode = getStorageMode(key)

        return getTodoMutex(key).withLock {
            snapshotTodoList(loadTodoListForKeyLocked(key, mode), copy)
        }.also {
            if(mode == StorageMode.DISK_WITH_CACHE)
            {
                enforceTodoListEvictionPolicy()
            }
        }
    }

    /**
     * Emplace a new todo list into the context bank. Adding if it does not exist, or overwriting it if it does.
     * @param key Bank key to write into.
     * @param todoList [TodoList] to write into the page.
     * @param allowUpdatesOnly If true, only existing tasks on the list can be modified, no new tasks can be added.
     * Does not apply if the page is empty or does not exist yet.
     * @param allowCompletionsOnly If true, any existing tasks can only allow the isCompleted checkbox to be marked
     * true or false. No other changes to the task are allowed. Does not affect tasks that do not exist yet in the
     * task list.
     * @param persistToDisk If true, this task will be written directly to disk as well as memory.
     * @param skipRemote If true, skip remote delegation even if configured.
     */
    fun emplaceTodoList(
        key: String,
        todoList: TodoList,
        allowUpdatesOnly: Boolean = true,
        allowCompletionsOnly: Boolean = false,
        persistToDisk: Boolean = false,
        skipRemote: Boolean = false
    )
    {
        val mode = if(persistToDisk) StorageMode.MEMORY_AND_DISK else StorageMode.MEMORY_ONLY
        ContextAccess.runBlockingWithCurrentScope {
            emplaceTodoListSuspend(key, todoList, mode, allowUpdatesOnly, allowCompletionsOnly, skipRemote)
        }
    }

    /**
     * Thread-safe emplace call to emplace a todo list. Calls [emplaceTodoList]
     * under the hood while invoking a mutex lock for safety.
     *
     * @param key Bank key to write into.
     * @param todoList [TodoList] to write into the page.
     * @param allowUpdatesOnly Whether only existing tasks may be modified.
     * @param allowCompletionsOnly Whether only completion state may be changed.
     * @param persistToDisk Whether to persist the list to disk.
     * @param skipRemote Whether to bypass configured remote persistence.
     */
    suspend fun emplaceWithMutex(
        key: String,
        todoList: TodoList,
        allowUpdatesOnly: Boolean = true,
        allowCompletionsOnly: Boolean = false,
        persistToDisk: Boolean = false,
        skipRemote: Boolean = false
    )
    {
        todoMutex.withLock {
            val mode = if(persistToDisk) StorageMode.MEMORY_AND_DISK else StorageMode.MEMORY_ONLY
            emplaceTodoListSuspend(key, todoList, mode, allowUpdatesOnly, allowCompletionsOnly, skipRemote)
        }
    }

    /**
     * Emplace a TodoList with explicit storage mode control.
     *
     * @param key Bank key to write into
     * @param todoList TodoList to write into the page
     * @param mode Storage mode controlling memory and disk persistence behavior
     * @param allowUpdatesOnly If true, only existing tasks can be modified
     * @param allowCompletionsOnly If true, only isCompleted can be changed
     * @param skipRemote If true, skip remote delegation even if configured.
     */
    fun emplaceTodoList(
        key: String,
        todoList: TodoList,
        mode: StorageMode,
        allowUpdatesOnly: Boolean = true,
        allowCompletionsOnly: Boolean = false,
        skipRemote: Boolean = false
    )
    {
        ContextAccess.runBlockingWithCurrentScope {
            emplaceTodoListSuspend(key, todoList, mode, allowUpdatesOnly, allowCompletionsOnly, skipRemote)
        }
    }

    /**
     * Suspend-safe todo-list emplace path used by internal coroutine code.
     *
     * @param key Bank key to write into.
     * @param todoList TodoList to write into the page.
     * @param mode Storage mode controlling memory and disk persistence behavior.
     * @param allowUpdatesOnly If true, only existing tasks can be modified.
     * @param allowCompletionsOnly If true, only isCompleted can be changed.
     * @param skipRemote If true, skip remote delegation even if configured.
     */
    suspend fun emplaceTodoListSuspend(
        key: String,
        todoList: TodoList,
        mode: StorageMode,
        allowUpdatesOnly: Boolean = true,
        allowCompletionsOnly: Boolean = false,
        skipRemote: Boolean = false
    )
    {
        writeTodoListInternal(
            key = key,
            todoList = todoList,
            mode = mode,
            allowUpdatesOnly = allowUpdatesOnly,
            allowCompletionsOnly = allowCompletionsOnly,
            replaceSnapshot = false,
            skipRemote = skipRemote
        )
    }

    /**
     * Replace an existing [TodoList] snapshot atomically without merging stale entries.
     *
     * @param key Page key for the todo list.
     * @param todoList Authoritative replacement [TodoList] snapshot.
     * @param mode [StorageMode] controlling memory, disk, or remote storage.
     * @param skipRemote Whether to bypass configured remote persistence.
     */
    suspend fun replaceTodoListSuspend(
        key: String,
        todoList: TodoList,
        mode: StorageMode = StorageMode.MEMORY_AND_DISK,
        skipRemote: Boolean = false
    )
    {
        writeTodoListInternal(
            key = key,
            todoList = todoList,
            mode = mode,
            allowUpdatesOnly = false,
            allowCompletionsOnly = false,
            replaceSnapshot = true,
            skipRemote = skipRemote
        )
    }

    private suspend fun writeTodoListInternal(
        key: String,
        todoList: TodoList,
        mode: StorageMode,
        allowUpdatesOnly: Boolean,
        allowCompletionsOnly: Boolean,
        replaceSnapshot: Boolean,
        skipRemote: Boolean
    )
    {
        val activeScope = ContextAccess.requireScopeOrNull(
            ContextAccessOperation.WRITE,
            ContextResourceKind.TODO_LIST,
            key
        )
        var todoListToEmplace = if(activeScope == null) todoList else todoList.deepCopy()
        if(shouldUseRemotePersistence(mode, skipRemote))
        {
            getRemoteTodoCreateMutex(key).withLock {
                authorizeTodoMutation(key, mode, skipRemote)
                requireRemotePersistenceBackend().putTodoList(key, todoListToEmplace)
                updateMetadata(key, mode)
            }

            return
        }

        val todoPath = TPipeConfig.getTodoListDir()
        val fullFilePath = "${todoPath}/${key}.todo"

        getTodoMutex(key).withLock {
            authorizeTodoMutation(key, mode, skipRemote)
            val bankedTasks = ContextBank.todoList[key]
            if(!replaceSnapshot && bankedTasks != null)
            {
                todoListToEmplace = applyTodoListWriteProtection(todoListToEmplace, bankedTasks.deepCopy(), allowUpdatesOnly, allowCompletionsOnly)
            }

            when(mode)
            {
                StorageMode.MEMORY_ONLY ->
                {
                    ContextBank.todoList[key] = todoListToEmplace

                    // Maintain backward compatibility: persist if file already exists.
                    if(File(fullFilePath).exists())
                    {
                        MemoryPersistence.writeMemoryFile(fullFilePath, serialize(todoListToEmplace))
                    }
                }

                StorageMode.MEMORY_AND_DISK ->
                {
                    ContextBank.todoList[key] = todoListToEmplace
                    MemoryPersistence.writeMemoryFile(fullFilePath, serialize(todoListToEmplace))
                }

                StorageMode.DISK_ONLY ->
                {
                    MemoryPersistence.writeMemoryFile(fullFilePath, serialize(todoListToEmplace))
                }

                StorageMode.DISK_WITH_CACHE ->
                {
                    MemoryPersistence.writeMemoryFile(fullFilePath, serialize(todoListToEmplace))
                    ContextBank.todoList[key] = todoListToEmplace
                }

                StorageMode.REMOTE -> { /* Handled above */ }
            }
        }

        updateMetadata(key, mode)

        if(mode == StorageMode.DISK_WITH_CACHE)
        {
            enforceTodoListEvictionPolicy()
        }
    }

    /**
     * Create a new [TodoList] and enroll it with authorization metadata.
     *
     * @param key Storage key for the new [TodoList].
     * @param metadata [ContextResourceMetadata] to enroll with the resource.
     * @param todoList Initial [TodoList] payload.
     * @param mode [StorageMode] controlling memory, disk, or remote storage.
     * @param skipRemote Whether to bypass configured remote persistence.
     */
    fun createTodoList(
        key: String,
        metadata: ContextResourceMetadata,
        todoList: TodoList,
        mode: StorageMode = StorageMode.MEMORY_ONLY,
        skipRemote: Boolean = false
    )
    {
        ContextAccess.runBlockingWithCurrentScope {
            createTodoListSuspend(key, metadata, todoList, mode, skipRemote)
        }
    }

    /**
     * Suspend-safe creation of an enrolled [TodoList].
     *
     * @param key Storage key for the new [TodoList].
     * @param metadata [ContextResourceMetadata] to enroll with the resource.
     * @param todoList Initial [TodoList] payload.
     * @param mode [StorageMode] controlling memory, disk, or remote storage.
     * @param skipRemote Whether to bypass configured remote persistence.
     */
    suspend fun createTodoListSuspend(
        key: String,
        metadata: ContextResourceMetadata,
        todoList: TodoList,
        mode: StorageMode = StorageMode.MEMORY_ONLY,
        skipRemote: Boolean = false
    )
    {
        require(metadata.resourceKind == ContextResourceKind.TODO_LIST)
        require(key.isNotBlank()) { "Context resource key must not be blank." }
        validateCreationMetadata(ContextResourceKind.TODO_LIST, key, metadata)
        val activeScope = ContextAccess.requireScopeOrNull(
            ContextAccessOperation.CREATE,
            ContextResourceKind.TODO_LIST,
            key
        )
        val storedTodoList = if(activeScope == null) todoList else todoList.deepCopy()

        if(shouldUseRemotePersistence(mode, skipRemote))
        {
            getRemoteTodoCreateMutex(key).withLock {
                authorizeCreate(ContextResourceKind.TODO_LIST, key, metadata, mode, skipRemote)
                ensureResourceDoesNotExist(ContextResourceKind.TODO_LIST, key, mode, skipRemote)

                val backend = requireRemotePersistenceBackend()
                val metadataBackend = requireMetadataBackendForCreation(ContextResourceKind.TODO_LIST, key)
                metadataBackend.putResourceMetadata(ContextResourceKind.TODO_LIST, key, metadata)
                try
                {
                    backend.putTodoList(key, storedTodoList)
                }
                catch(exception: Throwable)
                {
                    runCatching {
                        metadataBackend.deleteResourceMetadata(ContextResourceKind.TODO_LIST, key)
                    }
                    throw exception
                }
                updateMetadata(key, mode)
            }
            return
        }

        getTodoMutex(key).withLock {
            authorizeCreate(ContextResourceKind.TODO_LIST, key, metadata, mode, skipRemote)
            ensureResourceDoesNotExist(ContextResourceKind.TODO_LIST, key, mode, skipRemote)

            val todoPath = "${TPipeConfig.getTodoListDir()}/${key}.todo"
            try
            {
                when(mode)
                {
                    StorageMode.MEMORY_ONLY -> ContextBank.todoList[key] = storedTodoList
                    StorageMode.MEMORY_AND_DISK ->
                    {
                        MemoryPersistence.writeMemoryFile(todoPath, serialize(storedTodoList))
                        ContextBank.todoList[key] = storedTodoList
                    }
                    StorageMode.DISK_ONLY ->
                        MemoryPersistence.writeMemoryFile(todoPath, serialize(storedTodoList))
                    StorageMode.DISK_WITH_CACHE ->
                    {
                        MemoryPersistence.writeMemoryFile(todoPath, serialize(storedTodoList))
                        ContextBank.todoList[key] = storedTodoList
                    }
                    StorageMode.REMOTE -> Unit
                }
                LocalContextResourceMetadataStore.putResourceMetadata(
                    ContextResourceKind.TODO_LIST,
                    key,
                    metadata
                )
            }
            catch(exception: Throwable)
            {
                ContextBank.todoList.remove(key)
                if(mode != StorageMode.MEMORY_ONLY)
                {
                    MemoryPersistence.deleteMemoryFile(todoPath)
                }
                runCatching {
                    LocalContextResourceMetadataStore.deleteResourceMetadata(
                        ContextResourceKind.TODO_LIST,
                        key
                    )
                }
                throw exception
            }
            updateMetadata(key, mode)
        }

        if(mode == StorageMode.DISK_WITH_CACHE)
        {
            enforceTodoListEvictionPolicy()
        }
    }

    /**
     * Apply write protection rules to TodoList updates.
     */
    private fun applyTodoListWriteProtection(
        todoList: TodoList,
        bankedTasks: TodoList,
        allowUpdatesOnly: Boolean,
        allowCompletionsOnly: Boolean
    ): TodoList
    {
        val validTaskNumbers = mutableListOf<Int>()

        if(allowUpdatesOnly)
            {
            for(task in todoList.tasks.tasks)
            {
                if(bankedTasks.find(task.taskNumber) != null)
                {
                    validTaskNumbers.add(task.taskNumber)
                }
            }
            }

        var todoListToEmplace = TodoList()

        if(validTaskNumbers.isNotEmpty())
            {
            for(number in validTaskNumbers)
            {
                val task = todoList.find(number)
                if(task != null) todoListToEmplace.tasks.tasks.add(task)
            }
            }
        else
            {
            todoListToEmplace = todoList
            }

        if(allowCompletionsOnly)
            {
            for(task in todoListToEmplace.tasks.tasks)
            {
                bankedTasks.find(task.taskNumber)?.isComplete = task.isComplete
            }
            return bankedTasks
            }
        else
            {
            for(task in todoListToEmplace.tasks.tasks)
            {
                if(bankedTasks.tasks.tasks.contains(task))
                {
                    bankedTasks.tasks.tasks[bankedTasks.tasks.tasks.indexOf(task)] = task
                }
                else
                {
                    bankedTasks.tasks.tasks.add(task)
                }
            }
            return bankedTasks
            }
    }

    /**
     * Enforce eviction policy for TodoList cache.
     */
    private suspend fun enforceTodoListEvictionPolicy()
    {
        val authorizedKeys = authorizedTodoEvictionKeys()
        cacheMutex.withLock {
            if(cacheConfig.evictionPolicy == EvictionPolicy.MANUAL)
            {
                return@withLock
            }

            while(todoList.size > cacheConfig.maxEntries)
            {
                if(!evictLeastValuableTodoListLocked(authorizedKeys)) break
            }
        }
    }

    /**
     * Evict least valuable TodoList based on eviction policy.
     *
     * @param authorizedKeys Optional keys that the active scope may evict.
     * @return `true` when a todo list was evicted.
     */
    private fun evictLeastValuableTodoListLocked(authorizedKeys: Set<String>? = null): Boolean
    {
        val candidates = storageMetadata.values
            .filter { todoList.containsKey(it.key) }
            .filter { it.storageMode == StorageMode.DISK_WITH_CACHE }
            .filter { authorizedKeys == null || it.key in authorizedKeys }

        if(candidates.isEmpty()) return false

        val toEvict = when(cacheConfig.evictionPolicy)
            {
            EvictionPolicy.LRU -> candidates.minByOrNull { it.lastAccessed }
            EvictionPolicy.LFU -> candidates.minByOrNull { it.accessCount }
            EvictionPolicy.FIFO -> candidates.minByOrNull { it.key }
            else -> null
            }

        return toEvict?.let {
            todoList.remove(it.key)
            true
        } ?: false
    }

    /**
     * Remove a TodoList from memory without deleting the disk file.
     * Useful for freeing memory while keeping data persisted.
     *
     * @param key The TodoList key to evict from memory
     * @return true if the key was in memory and was removed, false otherwise
     */
    fun evictTodoListFromMemory(key: String): Boolean
    {
        val activeScope = ContextAccess.requireScopeOrNull(
            ContextAccessOperation.DELETE,
            ContextResourceKind.TODO_LIST,
            key
        )
        if(activeScope != null)
        {
            ContextAccess.runBlockingWithCurrentScope {
                authorize(
                    ContextResourceKind.TODO_LIST,
                    key,
                    ContextAccessOperation.DELETE,
                    getStorageMode(key),
                    skipRemote = false
                )
            }
        }
        return todoList.remove(key) != null
    }

    /**
     * Thread-safe version of evictTodoListFromMemory().
     * Remove a TodoList from memory without deleting the disk file.
     *
     * @param key The TodoList key to evict from memory
     * @return true if the key was in memory and was removed, false otherwise
     */
    suspend fun evictTodoListFromMemoryWithMutex(key: String): Boolean
    {
        todoMutex.withLock {
            return evictTodoListFromMemory(key)
            }
    }

    /**
     * Remove all TodoLists from memory without deleting disk files.
     * Useful for clearing memory while keeping all data persisted.
     */
    fun evictAllTodoListsFromMemory()
    {
        val activeScope = ContextAccess.requireScopeOrNull(
            ContextAccessOperation.DELETE,
            ContextResourceKind.TODO_LIST,
            "<eviction>"
        )
        if(activeScope != null)
        {
            ContextAccess.runBlockingWithCurrentScope {
                todoList.keys.forEach { key ->
                    authorize(
                        ContextResourceKind.TODO_LIST,
                        key,
                        ContextAccessOperation.DELETE,
                        getStorageMode(key),
                        skipRemote = false
                    )
                }
            }
        }
        todoList.clear()
    }

    /**
     * Thread-safe version of evictAllTodoListsFromMemory().
     * Remove all TodoLists from memory without deleting disk files.
     */
    suspend fun evictAllTodoListsFromMemoryWithMutex()
    {
        todoMutex.withLock {
            evictAllTodoListsFromMemory()
            }
    }

    /**
     * Enable remote hosting for this TPipe instance's memory.
     * This starts a Netty server on the specified port if it's not already running.
     * @param port The port to host the memory server on.
     */
    /**
     * Enable remote hosting for this TPipe instance's memory.
     * This starts a Netty server on the specified port if it's not already running.
     * @param port The port to host the memory server on.
     */
    fun enableRemoteHosting(port: Int = 8080)
    {
        synchronized(nativeAbiRemoteMemoryLock) {
            val previousRemoteMemoryEnabled = TPipeConfig.remoteMemoryEnabled
            val previousOrdinaryOwner = ordinaryRemoteMemoryOwner
            var server: EmbeddedServer<*, *>? = null
            try {
                TPipeConfig.remoteMemoryEnabled = true
                // In a library context, we usually assume the caller will start the Ktor engine,
                // but we provide a helper for standard Netty hosting.
                server = embeddedServer(Netty, port = port) {
                    module()
                }.start(wait = false)
                remoteMemoryServers += server
                ordinaryRemoteMemoryOwner = true
            }

            catch(t: Throwable)
            {
                runCatching { server?.stop(1000, 2000) }
                TPipeConfig.remoteMemoryEnabled = previousRemoteMemoryEnabled
                ordinaryRemoteMemoryOwner = previousOrdinaryOwner
                throw t
            }
        }
    }

    /** Start a memory server owned by the current native ABI lifecycle. */
    internal fun enableRemoteHostingForNativeAbi(port: Int = 8080)
    {
        synchronized(nativeAbiRemoteMemoryLock) {
            check(!nativeAbiRemoteMemoryShutdownInProgress) {
                "Native ABI remote hosting is shutting down"
            }

            val previousRemoteMemoryEnabled = TPipeConfig.remoteMemoryEnabled
            try {
                if(nativeAbiRemoteMemoryPreviousEnabled == null)
                {
                    nativeAbiRemoteMemoryPreviousEnabled = previousRemoteMemoryEnabled
                }

                TPipeConfig.remoteMemoryEnabled = true
                val server = embeddedServer(Netty, port = port) {
                    module()
                }.start(wait = false)
                nativeAbiRemoteMemoryServers += server
            }

            catch(t: Throwable)
            {
                TPipeConfig.remoteMemoryEnabled = previousRemoteMemoryEnabled
                if(nativeAbiRemoteMemoryServers.isEmpty())
                {
                    nativeAbiRemoteMemoryPreviousEnabled = null
                }

                throw t
            }
        }
    }

    /** Reopen ABI-owned remote-hosting registration for a fresh init/shutdown lifecycle. */
    internal fun resetNativeAbiRemoteHostingLifecycle()
    {
        synchronized(nativeAbiRemoteMemoryLock) {
            nativeAbiRemoteMemoryShutdownInProgress = false
        }
    }

    /**
     * Stop every embedded memory server started through [enableRemoteHosting]. This is an internal lifecycle hook for
     * the native ABI; ordinary JVM callers retain the historical asynchronous hosting API and do not need to call it.
     */
    internal fun stopNativeAbiRemoteHosting(): Boolean?
    {
        val (previousRemoteMemoryEnabled, servers) = synchronized(nativeAbiRemoteMemoryLock) {
            nativeAbiRemoteMemoryShutdownInProgress = true
            val previous = nativeAbiRemoteMemoryPreviousEnabled
            nativeAbiRemoteMemoryPreviousEnabled = null
            previous to nativeAbiRemoteMemoryServers.toList().also {
                nativeAbiRemoteMemoryServers.clear()
            }
        }

        servers.forEach { server ->
            runCatching { server.stop(1000, 2000) }
        }

        return previousRemoteMemoryEnabled
    }

    /** True when ordinary JVM code has claimed remote-memory configuration or a JVM server. */
    internal fun hasOrdinaryRemoteMemoryOwner(): Boolean = synchronized(nativeAbiRemoteMemoryLock) {
        ordinaryRemoteMemoryOwner || remoteMemoryServers.isNotEmpty()
    }

    /**
     * Restore the remote-memory flag captured by an ABI lifecycle only when no ordinary JVM owner arrived during
     * shutdown. The ownership check and restoration share the same lock as the ordinary JVM APIs, so a concurrent
     * JVM connection cannot be published between the check and the write.
     */
    internal fun restoreNativeAbiRemoteMemory(
        nativeLifecyclePreviousEnabled: Boolean?,
        nativeContextPreviousEnabled: Boolean?
    )
    {
        synchronized(nativeAbiRemoteMemoryLock) {
            if(ordinaryRemoteMemoryOwner || remoteMemoryServers.isNotEmpty()) return
            val previousEnabled = nativeLifecyclePreviousEnabled ?: nativeContextPreviousEnabled ?: return
            TPipeConfig.remoteMemoryEnabled = previousEnabled
        }
    }

    /**
     * Connect to a remote TPipe memory server.
     * @param url The base URL of the remote memory server.
     * @param token Optional authentication token.
     * @param useGlobally If true, all memory operations will delegate to the remote server regardless of StorageMode.
     */
    fun connectToRemoteMemory(url: String, token: String = "", useGlobally: Boolean = false)
    {
        synchronized(nativeAbiRemoteMemoryLock) {
            ordinaryRemoteMemoryOwner = true
            TPipeConfig.remoteMemoryEnabled = true
            TPipeConfig.remoteMemoryUrl = url
            TPipeConfig.remoteMemoryAuthToken = token
            TPipeConfig.useRemoteMemoryGlobally = useGlobally
            ContextPersistenceRegistry.set(TPipeRemotePersistenceBackend())
        }
    }

    /** Install a provider-neutral backend for remote ContextBank operations. */
    fun setRemotePersistenceBackend(backend: ContextPersistenceBackend)
    {
        ContextPersistenceRegistry.set(backend)
    }

    /** Return the currently configured remote ContextBank backend. */
    fun getRemotePersistenceBackend(): ContextPersistenceBackend? = ContextPersistenceRegistry.get()

    /** Clear the custom remote ContextBank backend. */
    fun clearRemotePersistenceBackend()
    {
        ContextPersistenceRegistry.clear()
    }

    /**
     * Register a retrieval function for a specific context bank key.
     * When this key is requested, the retrieval function will be executed to fetch the context window.
     * retrieval function always wins and overrides local and disk data.
     *
     * @param key The context bank key to bind the function to.
     * @param function The [RetrievalFunction] to execute for this key.
     */
    fun registerRetrievalFunction(key: String, function: RetrievalFunction)
    {
        retrievalFunctions[key] = function
    }

    /**
     * Return the currently registered retrieval function for an ABI adapter.
     * This is intentionally internal: public callers continue to use the
     * registration/removal API, while adapters can preserve an existing JVM
     * callback when they temporarily own a key.
     */
    internal fun retrievalFunctionForKey(key: String): RetrievalFunction? = retrievalFunctions[key]

    /**
     * Remove a registered retrieval function for a specific key.
     *
     * @param key The context bank key to remove the retrieval function from.
     */
    fun removeRetrievalFunction(key: String)
    {
        retrievalFunctions.remove(key)
    }

    /**
     * Clear all registered retrieval functions.
     */
    fun clearRetrievalFunctions()
    {
        retrievalFunctions.clear()
    }


    /**
     * Register a write back function for a specific context bank key.
     * When this key is written via emplaceWithMutex, the write back function will be executed to save the context window.
     * write back function always wins and overrides local and disk data.
     *
     * @param key The context bank key to bind the function to.
     * @param function The [WriteBackFunction] to execute for this key.
     */
    fun registerWriteBackFunction(key: String, function: WriteBackFunction)
    {
        writeBackFunctions[key] = function
    }

    /**
     * Return the currently registered write-back function for an ABI adapter.
     * See [retrievalFunctionForKey] for the ownership rationale.
     */
    internal fun writeBackFunctionForKey(key: String): WriteBackFunction? = writeBackFunctions[key]

    /**
     * Remove a registered write back function for a specific key.
     *
     * @param key The context bank key to remove the write back function from.
     */
    fun removeWriteBackFunction(key: String)
    {
        writeBackFunctions.remove(key)
    }

    /**
     * Clear all registered write back functions.
     */
    fun clearWriteBackFunctions()
    {
        writeBackFunctions.clear()
    }
    /**
     * Perform a fetch-merge-save operation on a remote context window.
     * This helps resolve versioning conflicts by pulling the latest remote state and merging it locally before pushing back.
     *
     * @param key The context window key
     * @param localWindow The local window to merge into the remote state
     * @return True if the operation was successful
     */
    suspend fun fetchMergeSaveRemoteContext(key: String, localWindow: ContextWindow): Boolean
    {
        authorize(
            ContextResourceKind.CONTEXT_WINDOW,
            key,
            ContextAccessOperation.WRITE,
            StorageMode.REMOTE,
            skipRemote = false
        )
        val backend = requireRemotePersistenceBackend()
        val remoteWindow = backend.getContextWindow(key)
        if(remoteWindow == null)
        {
            return try
            {
                backend.putContextWindow(key, localWindow)
                true
            }
            catch(e: CancellationException)
            {
                throw e
            }
            catch(_: Exception)
            {
                false
            }
        }

        // Merge the remote window into the local window (or vice-versa, depending on strategy)
        // Here we merge remote into local to preserve local changes but gain remote updates
        localWindow.merge(remoteWindow)
        localWindow.version = maxOf(localWindow.version, remoteWindow.version) + 1

        return try
        {
            backend.putContextWindow(key, localWindow)
            true
        }
        catch(e: CancellationException)
        {
            throw e
        }
        catch(_: Exception)
        {
            false
        }
    }
}
