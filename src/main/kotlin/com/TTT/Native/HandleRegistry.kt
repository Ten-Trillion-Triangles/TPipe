package com.TTT.Native

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * The handle registry. The C side sees opaque [TpipeHandle] values; this class is the
 * one and only place that knows what they point to.
 *
 * Lifetime model:
 *  - Created at [com.TTT.Native.TpipeNative.init] time. Empty.
 *  - Populated by `TPipe_<T>_create` calls, which allocate a new index, build the
 *    underlying TPipe object, and store it.
 *  - Drained by `TPipe_<T>_release` calls, which remove the entry and (if the
 *    underlying object has a `close`/`dispose` method) call it.
 *  - Cleared wholesale at [com.TTT.Native.TpipeNative.shutdown] time. All entries
 *    removed. Generation bumped.
 *
 * Concurrency: registration, lookup, and release are thread-safe (the backing map
 * is a `ConcurrentHashMap`). The C side is responsible for not using the same handle
 * from two threads simultaneously — the registry does not serialize per-handle
 * access because TPipe's underlying objects are not generally safe for concurrent
 * access either.
 */
object HandleRegistry {
    private val entries = ConcurrentHashMap<Long, Entry>()
    private val nextIndex = AtomicLong(0)
    private val generation = AtomicInteger(0)

    /** Maximum number of live handles per generation. Default 65536; configurable via [TpipeInitOptions]. */
    @Volatile private var maxHandles: Long = 65536L

    /** One entry in the registry. The `target` is whatever Kotlin object the handle points to. */
    data class Entry(
        val handle: TpipeHandle,
        val kind: HandleKind,
        val target: Any
    )

    /**
     * Allocate a new handle of the given kind wrapping the given target.
     * Returns [TpipeHandle.NULL] if the registry is full.
     */
    fun allocate(kind: HandleKind, target: Any): TpipeHandle {
        val idx = nextIndex.getAndIncrement()
        if (idx >= maxHandles) {
            // Roll back; the C side sees NULL and returns TPIPE_ERR_OUT_OF_MEMORY or
            // a more specific error.
            nextIndex.decrementAndGet()
            return TpipeHandle.NULL
        }
        val handle = TpipeHandle.pack(generation.get(), kind, idx)
        entries[idx] = Entry(handle, kind, target)
        return handle
    }

    /**
     * Look up the entry for a handle. Returns null if the handle is null, the
     * generation doesn't match, or the index was never allocated (or was released).
     */
    fun lookup(handle: TpipeHandle): Entry? {
        if (handle.isNull) return null
        if (TpipeHandle.generationOf(handle) != generation.get()) return null
        val idx = TpipeHandle.indexOf(handle)
        return entries[idx]
    }

    /**
     * Release a handle. Returns the removed entry, or null if the handle was
     * already released or invalid. The caller is responsible for invoking any
     * `close()`/`dispose()` on the target before the entry goes out of scope.
     */
    fun release(handle: TpipeHandle): Entry? {
        if (handle.isNull) return null
        if (TpipeHandle.generationOf(handle) != generation.get()) return null
        val idx = TpipeHandle.indexOf(handle)
        return entries.remove(idx)
    }

    /**
     * Release a handle by raw long. Used by callers that received the handle
     * as a `Long` from the dispatcher (e.g. MMC handles passed across the
     * FFM boundary). No-op for the null sentinel.
     */
    fun releaseByRaw(raw: Long) {
        if (raw == 0L) return
        release(TpipeHandle.fromRaw(raw))
    }

    /**
     * Iterate all live entries. Used by [com.TTT.Native.TpipeNative.shutdown] to
     * release everything. The callback may freely call [release] on each entry
     * (the iteration is a snapshot of the keys at the time of the call).
     */
    fun forEachLive(action: (Entry) -> Unit) {
        entries.values.forEach(action)
    }

    /**
     * Find the live entry whose [Entry.target] is the given object (by
     * reference equality), or null if no such entry exists. Used by
     * MiniBank release logic to find the registry handle for a wrapped
     * ContextWindow so it can be released when the minibank is destroyed.
     */
    fun findByTarget(target: Any): Entry? = entries.values.firstOrNull { it.target === target }

    /**
     * Find or allocate a handle wrapping [target]. If [target] is already
     * wrapped by a live handle, return that handle. Otherwise allocate a
     * new handle of [kind] wrapping [target].
     *
     * Used by the cycle 114+ nested-data-class accessors to expose a
     * parent's nested field as a stable handle the C side can mutate
     * via the existing per-field setter symbols. The first get aliases
     * the nested object; subsequent gets return the same handle so the
     * C side can detect the same object across calls.
     *
     * Returns [TpipeHandle.NULL] if the registry is full and a new
     * allocation is required.
     */
    fun findOrAllocate(kind: HandleKind, target: Any): TpipeHandle {
        val existing = findByTarget(target)
        if (existing != null) return existing.handle
        return allocate(kind, target)
    }

    /**
     * Reset the registry: clear all entries, reset the index, bump the generation.
     * Called from [TpipeNative.shutdown]. The generation bump means every previously
     * issued handle is now stale; the C side will get null lookups and can detect the
     * error via the capability manifest's `abiVersion` (or simply by re-initing).
     */
    fun reset() {
        entries.clear()
        nextIndex.set(0)
        generation.incrementAndGet()
    }

    /** Number of currently live handles. */
    fun size(): Int = entries.size

    /** Set the maximum handle count. Called from init. */
    fun configure(maxHandles: Long) {
        require(maxHandles in 1..(1L shl TpipeHandle.INDEX_BITS)) {
            "maxHandles out of range: $maxHandles"
        }
        this.maxHandles = maxHandles
    }

    /** Current generation. Exposed for tests and diagnostics. */
    fun currentGeneration(): Int = generation.get()

    /**
     * Find the live entry whose handle has the given raw (packed) value,
     * or null if no such entry exists. Used by the C-callback factory path
     * to resolve a `tpipe_handle_t` returned from native code into the
     * registry entry it wraps. Note: this walks the entries table once
     * per call; it is intended for low-frequency callback invocations.
     */
    fun findByRaw(rawHandle: Long): Entry? = entries.values.firstOrNull { it.handle.raw == rawHandle }
}
