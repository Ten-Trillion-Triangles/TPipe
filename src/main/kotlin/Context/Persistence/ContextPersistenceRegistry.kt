package com.TTT.Context.Persistence

/**
 * Process-local registry for the optional ContextBank persistence backend.
 * The registry contains behavior only; it never stores provider credentials.
 */
object ContextPersistenceRegistry {
    @Volatile
    private var backend: ContextPersistenceBackend? = null

    /** Install [newBackend] as the process-wide remote persistence backend.
     *
     * @param newBackend Backend to install.
     */
    @Synchronized
    fun set(newBackend: ContextPersistenceBackend)
    {
        backend = newBackend
    }

    /** Return the configured backend, if any. */
    @Synchronized
    fun get(): ContextPersistenceBackend? = backend

    /** Remove the configured backend. */
    @Synchronized
    fun clear()
    {
        backend = null
    }

    /** Clear [expectedBackend] only when it is still the installed instance. */
    @Synchronized
    internal fun clearIf(expectedBackend: ContextPersistenceBackend): Boolean
    {
        if(backend !== expectedBackend) return false
        backend = null
        return true
    }
}
