package com.TTT.Native

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.IdentityHashMap
import java.util.TreeSet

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
 *  - Cleared wholesale at [com.TTT.Native.TpipeNative.shutdown] time. All entries are
 *    removed, the default generation advances, and indices remain monotonic across resets.
 *
 * Concurrency: registration, lookup, and release are thread-safe (the backing map
 * is a `ConcurrentHashMap`). The C side is responsible for not using the same handle
 * from two threads simultaneously — the registry does not serialize per-handle
 * access because TPipe's underlying objects are not generally safe for concurrent
 * access either.
 */
object HandleRegistry
{
    private const val MAX_GENERATION = (1 shl TpipeHandle.GENERATION_BITS) - 1
    private const val INDEX_CAPACITY = 1L shl TpipeHandle.INDEX_BITS

    private val entries = ConcurrentHashMap<Long, Entry>()
    private val nextIndex = AtomicLong(0)
    /** Indices released in the current generation and available for reuse. */
    private val freeIndices = TreeSet<Long>()
    /** Seed for newly-used slots; reused slots advance their own generation. */
    private val generation = AtomicInteger(0)
    private val slotGenerations = HashMap<Long, Int>()
    private val allocationLock = Any()

    /** Maximum number of simultaneously live handles. Default 65536; configurable via [TpipeInitOptions]. */
    @Volatile private var maxHandles: Long = 65536L
    @Volatile private var shuttingDown: Boolean = false

    /**
     * Retained ownership counts for handles whose JVM operation returns the same opaque handle.
     * This is keyed by raw handle rather than target identity because a target can legitimately
     * be exposed through more than one typed handle.
     */
    private val retainedReferences = HashMap<Long, Int>()

    /** One entry in the registry. The `target` is whatever Kotlin object the handle points to. */
    data class Entry(
        val handle: TpipeHandle,
        val kind: HandleKind,
        val target: Any,
    )
    {
        /** Optional provider-owned context needed to operate on an opaque target without losing static type state. */
        var context: Any? = null
            private set

        constructor(handle: TpipeHandle, kind: HandleKind, target: Any, context: Any?) : this(handle, kind, target)
        {
            this.context = context
        }
    }

    /** Outcome of validating and committing a batch of stable object handles. */
    sealed interface BatchAllocationResult
    {
        data class Success(val handles: List<TpipeHandle>) : BatchAllocationResult
        data object CapacityExceeded : BatchAllocationResult
        data object RejectedBeforeCommit : BatchAllocationResult
    }

    private data class PlannedAllocation(
        val kind: HandleKind,
        val target: Any,
        val handle: TpipeHandle,
    )

    /**
     * Allocate a new handle of the given kind wrapping the given target.
     * Returns [TpipeHandle.NULL] if the registry is full.
     */
    @JvmOverloads
    fun allocate(kind: HandleKind, target: Any, context: Any? = null): TpipeHandle
    {
        return synchronized(allocationLock) {
            allocateLocked(kind, target, context)
        }
    }

    /** Allocate a handle while the caller already owns [allocationLock]. */
    private fun allocateLocked(kind: HandleKind, target: Any, context: Any?): TpipeHandle
    {
        if(shuttingDown || entries.size.toLong() >= maxHandles) return TpipeHandle.NULL
        val idx = if(freeIndices.isNotEmpty())
        {
            freeIndices.pollFirst()
        }

        else
        {
            val next = nextIndex.get()
            if(next >= INDEX_CAPACITY) return TpipeHandle.NULL
            nextIndex.incrementAndGet()
            next
        }

        var nextGeneration = slotGenerations[idx]?.let {
            check(it < MAX_GENERATION) { "A retired handle index cannot be reused" }
            it + 1
        } ?: generation.get()
        if(nextGeneration == 0 && kind == HandleKind.UNKNOWN && idx == 0L)
        {
            nextGeneration = 1
        }

        slotGenerations[idx] = nextGeneration
        val handle = TpipeHandle.pack(nextGeneration, kind, idx)
        entries[idx] = Entry(handle, kind, target, context)
        retainedReferences[handle.raw] = 1
        return handle
    }

    /**
     * Look up the entry for a handle. Returns null if the handle is null, the
     * generation doesn't match, or the index was never allocated (or was released).
     */
    fun lookup(handle: TpipeHandle): Entry?
    {
        if(handle.isNull) return null
        val idx = TpipeHandle.indexOf(handle)
        return entries[idx]?.takeIf { it.handle.raw == handle.raw }
    }

    /**
     * Release a handle. Returns the removed entry, or null if the handle was
     * already released or invalid. The caller is responsible for invoking any
     * `close()`/`dispose()` on the target before the entry goes out of scope.
     */
    fun release(handle: TpipeHandle): Entry? = release(handle) { }

    /**
     * Retain an additional ownership reference to an existing handle.
     *
     * The returned handle value is intentionally unchanged. This is needed for JVM operations
     * such as erased `deepCopy` whose original contract returns the same object. Each successful
     * retain must be paired with a release, while the final release removes the registry entry.
     */
    fun retain(handle: TpipeHandle): Boolean
    {
        if(handle.isNull) return false
        return synchronized(allocationLock) {
            val current = entries[TpipeHandle.indexOf(handle)]
            if(current == null || current.handle.raw != handle.raw)
            {
                false
            }

            else
            {
                val currentRefs = retainedReferences[handle.raw] ?: 1
                if(currentRefs == Int.MAX_VALUE)
                {
                    TpipeNative.setLastError(-6, "Handle retain reference count overflow")
                    false
                }

                else
                {
                    retainedReferences[handle.raw] = currentRefs + 1
                    true
                }
            }
        }
    }

    /**
     * Release one ownership reference and optionally run cleanup only when it is the final one.
     * Registry mutation completes before the callback runs, so arbitrary cleanup code cannot
     * re-enter the registry while the global allocation lock is held. Callbacks receive the
     * removed entry directly and must not depend on a subsequent registry lookup.
     */
    fun release(handle: TpipeHandle, onFinalRelease: (Entry) -> Unit): Entry?
    {
        if(handle.isNull) return null
        val idx = TpipeHandle.indexOf(handle)
        var finalRelease = false
        val removed = synchronized(allocationLock) {
            val current = entries[idx]
            if(current == null || current.handle.raw != handle.raw) return@synchronized null

            val references = retainedReferences[handle.raw] ?: 1
            if(references > 1)
            {
                retainedReferences[handle.raw] = references - 1
                return@synchronized current
            }

            finalRelease = true
            val removed = entries.remove(idx)
            if(removed != null)
            {
                retainedReferences.remove(handle.raw)
                if((slotGenerations[idx] ?: MAX_GENERATION) < MAX_GENERATION)
                {
                    freeIndices.add(idx)
                }

                else
                {
                    slotGenerations.remove(idx)
                }
            }

            removed
        }

        if(finalRelease && removed != null) onFinalRelease(removed)
        return removed
    }

    /**
     * Release a handle by raw long. Used by callers that received the handle
     * as a `Long` from the dispatcher (e.g. MMC handles passed across the
     * FFM boundary). No-op for the null sentinel.
     */
    fun releaseByRaw(raw: Long)
    {
        if(raw == 0L) return
        release(TpipeHandle.fromRaw(raw))
    }

    /**
     * Iterate all live entries. Used by [com.TTT.Native.TpipeNative.shutdown] to
     * release everything. The callback may freely call [release] on each entry
     * (the iteration is a snapshot of the keys at the time of the call).
     */
    fun forEachLive(action: (Entry) -> Unit)
    {
        val snapshot = synchronized(allocationLock) { entries.values.toList() }
        snapshot.forEach(action)
    }

    /**
     * Find the live entry whose [Entry.target] is the given object (by
     * reference equality), or null if no such entry exists. Used by
     * MiniBank release logic to find the registry handle for a wrapped
     * ContextWindow so it can be released when the minibank is destroyed.
     */
    fun findByTarget(target: Any): Entry? = entries.values.firstOrNull { it.target === target }

    /**
     * Replace the opaque target behind an existing handle while preserving
     * its identity and kind. This is required for ABI setters that expose
     * immutable Kotlin data-class properties: the C caller still owns the
     * same handle even though the JVM model is replaced with its updated
     * copy.
     */
    fun replaceTarget(handle: TpipeHandle, target: Any): Boolean
    {
        return synchronized(allocationLock) {
            val current = entries[TpipeHandle.indexOf(handle)]
                ?.takeIf { it.handle.raw == handle.raw }
                ?: return@synchronized false
            entries[TpipeHandle.indexOf(handle)] = Entry(current.handle, current.kind, target, current.context)
            true
        }
    }

    /**
     * Replace every live handle referencing [oldTarget] (by reference
     * equality) with [newTarget] while preserving handle identities, kinds,
     * and contexts. Used when immutable data-class instances aliased by
     * multiple handles are replaced via `copy(...)`.
     */
    internal fun replaceAllTargets(oldTarget: Any, newTarget: Any): Int
    {
        return synchronized(allocationLock) {
            var replaced = 0
            entries.entries.forEach { mapEntry ->
                val current = mapEntry.value
                if(current.target === oldTarget)
                {
                    mapEntry.setValue(Entry(current.handle, current.kind, newTarget, current.context))
                    replaced++
                }
            }

            replaced
        }
    }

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
    fun findOrAllocate(kind: HandleKind, target: Any): TpipeHandle
    {
        return synchronized(allocationLock) {
            entries.values.firstOrNull {
                it.kind == kind && it.target === target
            }?.handle ?: allocateLocked(kind, target, null)
        }
    }

    /**
     * Find or allocate a handle using both target and context identity.
     *
     * The comparison and allocation are one critical section so concurrent callers cannot expose two
     * handles for the same context-bound object. This is required for SDK objects such as MCP sessions,
     * which may be returned by more than one ABI enumeration call while retaining one lifetime owner.
     */
    fun findOrAllocate(kind: HandleKind, target: Any, context: Any?): TpipeHandle = synchronized(allocationLock) {
        entries.values.firstOrNull {
            it.kind == kind && it.target === target && it.context === context
        }?.handle ?: allocateLocked(kind, target, context)
    }

    /**
     * Find or allocate a handle and retain one ownership reference for this
     * successful return. Use this for getters whose ABI contract returns a
     * releasable handle on every call while preserving object identity across
     * repeated calls.
     */
    fun findOrAllocateRetained(kind: HandleKind, target: Any, context: Any? = null): TpipeHandle =
        synchronized(allocationLock) {
            if(shuttingDown) return@synchronized TpipeHandle.NULL
            val existing = entries.values.firstOrNull {
                it.kind == kind && it.target === target && it.context === context
            }

            if(existing != null)
            {
                val currentRefs = retainedReferences[existing.handle.raw] ?: 1
                if(currentRefs == Int.MAX_VALUE)
                {
                    TpipeNative.setLastError(-6, "Handle retain reference count overflow")
                    TpipeHandle.NULL
                }

                else
                {
                    retainedReferences[existing.handle.raw] = currentRefs + 1
                    existing.handle
                }
            }

            else
            {
                allocateLocked(kind, target, context)
            }
        }

    /**
     * Find or allocate several typed aliases as one validated operation. Candidate handles are planned under
     * [allocationLock], then [validateBeforeCommit] runs before any new registry entries are published. If capacity
     * is insufficient or validation rejects the candidates, the registry remains unchanged. Validation must be
     * side-effect-free and must not call back into this registry.
     */
    fun findOrAllocateAll(
        requests: List<Pair<HandleKind, Any>>,
        context: Any? = null,
        validateBeforeCommit: (List<TpipeHandle>) -> Boolean,
    ): BatchAllocationResult = synchronized(allocationLock) {
        if(shuttingDown) return@synchronized BatchAllocationResult.RejectedBeforeCommit
        val plannedAllocations = mutableListOf<PlannedAllocation>()
        val plannedHandles = MutableList(requests.size) { TpipeHandle.NULL }
        val simulatedFreeIndices = TreeSet(freeIndices)
        val simulatedSlotGenerations = HashMap(slotGenerations)
        var simulatedNextIndex = nextIndex.get()

        // Index current entries once; repeatedly scanning entries.values for every request makes a
        // large batch quadratic while this global allocation lock is held.
        val existingByKind = mutableMapOf<HandleKind, IdentityHashMap<Any, Entry>>()
        for(entry in entries.values)
        {
            if(entry.context !== context) continue
            existingByKind.getOrPut(entry.kind) { IdentityHashMap() }
                .putIfAbsent(entry.target, entry)
        }

        val plannedByKind = mutableMapOf<HandleKind, IdentityHashMap<Any, PlannedAllocation>>()

        for((requestIndex, request) in requests.withIndex())
        {
            val (kind, target) = request
            val existing = existingByKind[kind]?.get(target)
            if(existing != null)
            {
                plannedHandles[requestIndex] = existing.handle
                continue
            }

            val plannedForKind = plannedByKind.getOrPut(kind) { IdentityHashMap() }
            val duplicatePlan = plannedForKind[target]
            if(duplicatePlan != null)
            {
                plannedHandles[requestIndex] = duplicatePlan.handle
                continue
            }

            if(entries.size.toLong() + plannedAllocations.size >= maxHandles)
            {
                return@synchronized BatchAllocationResult.CapacityExceeded
            }

            val index = if(simulatedFreeIndices.isNotEmpty())
            {
                simulatedFreeIndices.pollFirst()
            }

            else
            {
                if(simulatedNextIndex >= INDEX_CAPACITY) return@synchronized BatchAllocationResult.CapacityExceeded
                simulatedNextIndex++
            }

            var plannedGeneration = simulatedSlotGenerations[index]?.let {
                check(it < MAX_GENERATION) { "A retired handle index cannot be reused" }
                it + 1
            } ?: generation.get()
            if(plannedGeneration == 0 && kind == HandleKind.UNKNOWN && index == 0L)
            {
                plannedGeneration = 1
            }

            simulatedSlotGenerations[index] = plannedGeneration
            val planned = PlannedAllocation(kind, target, TpipeHandle.pack(plannedGeneration, kind, index))
            plannedAllocations += planned
            plannedForKind[target] = planned
            plannedHandles[requestIndex] = planned.handle
        }

        if(!validateBeforeCommit(plannedHandles.toList()))
        {
            return@synchronized BatchAllocationResult.RejectedBeforeCommit
        }

        for(planned in plannedAllocations)
        {
            val allocated = allocateLocked(planned.kind, planned.target, context)
            check(allocated.raw == planned.handle.raw) {
                "Handle registry allocation diverged from its validated batch plan"
            }
        }

        BatchAllocationResult.Success(plannedHandles.toList())
    }

    /** Gate new handle allocations while [TpipeNative.shutdown] is tearing down live handles. */
    internal fun beginShutdown()
    {
        synchronized(allocationLock) {
            shuttingDown = true
        }
    }

    /** Re-open handle allocations after [TpipeNative.shutdown] finishes. */
    internal fun finishShutdown()
    {
        synchronized(allocationLock) {
            shuttingDown = false
        }
    }

    /**
     * Reset the registry and advance the default generation without allowing it to wrap.
     * Called from [TpipeNative.shutdown]. Indices remain monotonic across resets, so stale
     * raw handles can never alias new entries even after the packed generation saturates.
     */
    fun reset()
    {
        synchronized(allocationLock) {
            entries.clear()
            retainedReferences.clear()
            freeIndices.clear()
            slotGenerations.clear()
            generation.updateAndGet { current -> minOf(current + 1, MAX_GENERATION) }
        }
    }

    /** Number of currently live handles. */
    fun size(): Int = entries.size

    /** Set the maximum handle count. Called from init. */
    fun configure(maxHandles: Long)
    {
        require(maxHandles in 1..(1L shl TpipeHandle.INDEX_BITS)) {
            "maxHandles out of range: $maxHandles"
        }

        synchronized(allocationLock) {
            this.maxHandles = maxHandles
        }
    }

    /** Configured per-generation capacity, distinct from the current live count. */
    fun configuredMaxHandles(): Long = maxHandles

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
