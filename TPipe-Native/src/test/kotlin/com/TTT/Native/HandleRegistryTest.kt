package com.TTT.Native

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger

class HandleRegistryTest
{
    private data class EqualTarget(val value: Int)

    @BeforeEach
    fun prepareRegistry()
    {
        HandleRegistry.reset()
        HandleRegistry.configure(65536L)
    }

    @AfterEach
    fun restoreRegistry()
    {
        HandleRegistry.reset()
        HandleRegistry.configure(65536L)
    }

    @Test
    fun `released indices are reusable without cumulative exhaustion`()
    {
        HandleRegistry.configure(2)
        val first = HandleRegistry.allocate(HandleKind.CONTENT, Any())
        val second = HandleRegistry.allocate(HandleKind.CONTENT, Any())
        assertFalse(first.isNull)
        assertFalse(second.isNull)
        val exhausted = HandleRegistry.allocate(HandleKind.CONTENT, Any())
        assertTrue(exhausted.isNull)

        assertNotNull(HandleRegistry.release(first))
        val reused = HandleRegistry.allocate(HandleKind.CONTENT, Any())
        assertFalse(reused.isNull)
        assertNull(HandleRegistry.lookup(first))
    }

    @Test
    fun `reused slot retires instead of wrapping its generation`()
    {
        HandleRegistry.configure(1)
        val stale = HandleRegistry.allocate(HandleKind.CONTENT, Any())
        assertFalse(stale.isNull)

        var current = stale
        val remainingGenerations = (1 shl TpipeHandle.GENERATION_BITS) - TpipeHandle.generationOf(stale)
        repeat(remainingGenerations) {
            assertNotNull(HandleRegistry.release(current))
            current = HandleRegistry.allocate(HandleKind.CONTENT, Any())
            assertFalse(current.isNull)
        }

        assertNotEquals(stale.raw, current.raw)
        assertNull(HandleRegistry.lookup(stale))
        assertNotNull(HandleRegistry.lookup(current))
    }

    @Test
    fun `reset never reuses an index or overflows the packed generation`()
    {
        val generationField = HandleRegistry::class.java.getDeclaredField("generation").apply {
            isAccessible = true
        }

        val generation = generationField.get(HandleRegistry) as AtomicInteger
        val originalGeneration = generation.get()

        try {
            val stale = HandleRegistry.allocate(HandleKind.CONTENT, Any())
            assertFalse(stale.isNull)

            repeat(1 shl TpipeHandle.GENERATION_BITS) {
                HandleRegistry.reset()
            }

            val live = HandleRegistry.allocate(HandleKind.CONTENT, Any())
            assertFalse(live.isNull)
            assertNotEquals(stale.raw, live.raw)
            assertNull(HandleRegistry.lookup(stale))
            assertNotNull(HandleRegistry.lookup(live))
        }

        finally {
            HandleRegistry.reset()
            generation.set(originalGeneration)
        }
    }

    @Test
    fun `batch lookup uses identity rather than target equality`()
    {
        val first = EqualTarget(7)
        val equalButDistinct = EqualTarget(7)
        val result = HandleRegistry.findOrAllocateAll(
            listOf(
                HandleKind.CONTENT to first,
                HandleKind.CONTENT to equalButDistinct,
                HandleKind.CONTENT to first,
            ),
        ) { true }

        val handles = (result as HandleRegistry.BatchAllocationResult.Success).handles
        assertEquals(handles[0], handles[2])
        assertNotEquals(handles[0], handles[1])
        assertSame(first, HandleRegistry.lookup(handles[0])?.target)
        assertSame(equalButDistinct, HandleRegistry.lookup(handles[1])?.target)
    }

    @Test
    fun `find or allocate never reuses a same-target handle of the wrong kind`()
    {
        val target = Any()
        val generic = HandleRegistry.allocate(HandleKind.GENERIC_SERIALIZABLE, target)

        val pipeline = HandleRegistry.findOrAllocate(HandleKind.PIPELINE, target)

        assertFalse(generic.isNull)
        assertFalse(pipeline.isNull)
        assertNotEquals(generic, pipeline)
        assertEquals(HandleKind.GENERIC_SERIALIZABLE, HandleRegistry.lookup(generic)?.kind)
        assertEquals(HandleKind.PIPELINE, HandleRegistry.lookup(pipeline)?.kind)
        assertEquals(pipeline, HandleRegistry.findOrAllocate(HandleKind.PIPELINE, target))
    }

    @Test
    fun `replace target rejects a stale handle after index reuse`()
    {
        val stale = HandleRegistry.allocate(HandleKind.CONTENT, Any())
        assertNotNull(HandleRegistry.release(stale))

        val live = HandleRegistry.allocate(HandleKind.PIPELINE, Any())
        val originalTarget = HandleRegistry.lookup(live)?.target
        assertFalse(live.isNull)
        assertFalse(HandleRegistry.replaceTarget(stale, Any()))
        assertSame(originalTarget, HandleRegistry.lookup(live)?.target)
    }

    @Test
    fun `provider context survives target replacement and remains on released entry snapshots`()
    {
        val context = Any()
        val handle = HandleRegistry.allocate(HandleKind.GENERIC_SERIALIZABLE, EqualTarget(1), context)
        val entrySnapshot = HandleRegistry.lookup(handle)!!

        assertSame(context, entrySnapshot.context)
        assertTrue(HandleRegistry.replaceTarget(handle, EqualTarget(2)))
        assertSame(context, HandleRegistry.lookup(handle)?.context)

        val finalEntry = HandleRegistry.release(handle)!!
        assertSame(context, finalEntry.context)
        assertSame(context, entrySnapshot.context)
        assertNull(HandleRegistry.lookup(handle))
    }

    @Test
    fun `final release callback waits for all retained references and may reenter registry`()
    {
        val handle = HandleRegistry.allocate(HandleKind.CONTENT, Any())
        assertTrue(HandleRegistry.retain(handle))
        var callbackCount = 0
        var callbackEntry: HandleRegistry.Entry? = null

        val retainedRelease = HandleRegistry.release(handle) {
            callbackCount += 1
        }

        assertNotNull(retainedRelease)
        assertEquals(0, callbackCount, "cleanup must not run while a retained alias is live")
        assertNotNull(HandleRegistry.lookup(handle))

        val finalRelease = HandleRegistry.release(handle) {
            callbackCount += 1
            callbackEntry = it
            val reentrant = HandleRegistry.allocate(HandleKind.CONTENT, Any())
            assertFalse(reentrant.isNull)
            assertNotNull(HandleRegistry.release(reentrant))
        }

        assertNotNull(finalRelease)
        assertEquals(1, callbackCount)
        assertSame(finalRelease, callbackEntry)
        assertNull(HandleRegistry.lookup(handle))
    }
}
