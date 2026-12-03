package com.TTT.Native

import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MemorySafetyRemediationTest
{
    @AfterTest
    fun tearDown()
    {
        if(TpipeNative.isInitialized())
        {
            TpipeNative.shutdown()
        }

        else
        {
            HandleRegistry.finishShutdown()
            HandleRegistry.reset()
            CallbackRegistry.clear()
        }
    }

    @Test
    fun `fireStringHandleString invokes custom resultDeallocator with callbackEntry`()
    {
        assertTrue(TpipeNative.init(TpipeInitOptions()))
        val linker = Linker.nativeLinker()
        val arena = Arena.ofConfined()
        try {
            var deallocated = false
            var seenMsgNulTerminated = false

            val cbHandle = MethodHandles.lookup().bind(
                object {
                    @Suppress("unused")
                    fun call(userData: Long, msg: MemorySegment, msgLen: Long, targetHandle: Long): MemorySegment
                    {
                        val seg = msg.reinterpret(msgLen + 1L)
                        seenMsgNulTerminated = seg.get(ValueLayout.JAVA_BYTE, msgLen) == 0.toByte()
                        val out = arena.allocate(6L, 1L)
                        out.setString(0L, "ok!")
                        return out
                    }
                },
                "call",
                MethodType.methodType(
                    MemorySegment::class.java,
                    Long::class.javaPrimitiveType,
                    MemorySegment::class.java,
                    Long::class.javaPrimitiveType,
                    Long::class.javaPrimitiveType,
                ),
            )
            val deallocHandle = MethodHandles.lookup().bind(
                object {
                    @Suppress("unused")
                    fun freeResult(ptr: MemorySegment, userData: MemorySegment)
                    {
                        if(ptr.address() != 0L && userData.address() == 0xCAFEBABEL)
                        {
                            deallocated = true
                        }
                    }
                },
                "freeResult",
                MethodType.methodType(
                    Void.TYPE,
                    MemorySegment::class.java,
                    MemorySegment::class.java,
                ),
            )

            val cbStub = linker.upcallStub(cbHandle, NativeCallbackDispatcher.STRING_HANDLE_STRING_DESCRIPTOR, arena)
            val deallocStub = linker.upcallStub(deallocHandle, NativeCallbackDispatcher.RESULT_DEALLOCATOR_DESCRIPTOR, arena)

            val token = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.STRING_HANDLE_STRING_CALLBACK,
                cbStub.address(),
                0xCAFEBABEL,
                deallocStub.address(),
            )
            assertTrue(token != 0L)

            val result = NativeCallbackDispatcher.fireStringHandleString(token, "hello", 42L)
            assertEquals("ok!", result)
            assertTrue(seenMsgNulTerminated)
            assertTrue(deallocated)
        }

        finally {
            arena.close()
        }
    }

    @Test
    fun `readNullTerminatedString handles Long MAX_VALUE maxStringLength without overflow`()
    {
        assertTrue(TpipeNative.init(TpipeInitOptions(maxStringLength = Long.MAX_VALUE)))
        val linker = Linker.nativeLinker()
        val arena = Arena.ofConfined()
        try {
            var freed = false
            val cbHandle = MethodHandles.lookup().bind(
                object {
                    @Suppress("unused")
                    fun call(userData: Long, arg: MemorySegment, argLen: Long): MemorySegment
                    {
                        val out = arena.allocate(8L, 1L)
                        out.setString(0L, "max-ok")
                        return out
                    }
                },
                "call",
                MethodType.methodType(
                    MemorySegment::class.java,
                    Long::class.javaPrimitiveType,
                    MemorySegment::class.java,
                    Long::class.javaPrimitiveType,
                ),
            )
            val deallocHandle = MethodHandles.lookup().bind(
                object {
                    @Suppress("unused")
                    fun freeResult(ptr: MemorySegment, userData: MemorySegment)
                    {
                        freed = true
                    }
                },
                "freeResult",
                MethodType.methodType(
                    Void.TYPE,
                    MemorySegment::class.java,
                    MemorySegment::class.java,
                ),
            )

            val cbStub = linker.upcallStub(cbHandle, NativeCallbackDispatcher.STRING_STRING_DESCRIPTOR, arena)
            val deallocStub = linker.upcallStub(deallocHandle, NativeCallbackDispatcher.RESULT_DEALLOCATOR_DESCRIPTOR, arena)
            val token = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.STRING_STRING_CALLBACK,
                cbStub.address(),
                0x1L,
                deallocStub.address(),
            )
            val out = NativeCallbackDispatcher.fireStringString(token, "")
            assertEquals("max-ok", out)
            assertTrue(freed)
        }

        finally {
            arena.close()
        }
    }

    @Test
    fun `HandleRegistry avoids NULL collision on UNKNOWN and blocks allocation during shutdown`()
    {
        HandleRegistry.reset()
        val first = HandleRegistry.allocate(HandleKind.UNKNOWN, Any())
        assertNotEquals(0L, first.raw)
        assertNotNull(HandleRegistry.lookup(first))

        HandleRegistry.beginShutdown()
        val blocked = HandleRegistry.allocate(HandleKind.PIPE, Any())
        assertEquals(TpipeHandle.NULL, blocked)
        HandleRegistry.finishShutdown()

        var snapshotCount = 0
        HandleRegistry.forEachLive { entry ->
            snapshotCount++
            HandleRegistry.release(entry.handle)
        }
        assertTrue(snapshotCount >= 1)
    }

    @Test
    fun `TpipeNative lastError ThreadLocal cleans up on shutdown`()
    {
        assertTrue(TpipeNative.init(TpipeInitOptions()))
        TpipeNative.setLastError(-5, "sample error")
        assertTrue(TpipeNative.lastErrorJson().contains("sample error"))
        assertTrue(TpipeNative.shutdown())
        assertEquals("", TpipeNative.lastErrorJson())
    }

    @Test
    fun `copyStringOut returns exact required size and NUL terminator`()
    {
        val sz = intArrayOf(0)
        val out = ByteArray(16)
        assertEquals(0, copyStringOut("abc", out, sz))
        assertEquals(4, sz[0])
        assertEquals(0.toByte(), out[3])
    }

    @Test
    fun `CallbackRegistry isInvokingOnCurrentThread does not attach empty ThreadLocal`()
    {
        assertFalse(CallbackRegistry.isInvokingOnCurrentThread())
        val field = CallbackRegistry::class.java.getDeclaredField("invocationsOnCurrentThread").apply {
            isAccessible = true
        }

        @Suppress("UNCHECKED_CAST")
        val tl = field.get(CallbackRegistry) as ThreadLocal<*>
        assertNull(tl.get())
    }
}
