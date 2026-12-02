package com.TTT.Native

import com.TTT.Pipe.MultimodalContent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.foreign.Arena
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

private object CallbackRegistryLifetimeTestSupport
{
    @JvmField
    var callbackEntered = CountDownLatch(1)

    @JvmField
    var allowCallbackReturn = CountDownLatch(1)

    @JvmField
    var selfReleaseToken = AtomicLong()

    @JvmField
    var selfReleaseResult = AtomicInteger(0)

    @JvmField
    var otherReleaseToken = AtomicLong()

    @JvmField
    var otherReleaseResult = AtomicBoolean(false)

    @JvmField
    var shutdownCallbackSawHandle = AtomicBoolean(false)

    @JvmField
    var borrowedStringToken = AtomicLong()

    @JvmField
    var borrowedStringAddress = AtomicLong()

    @JvmStatic
    fun blockingResolver(
        userData: Long,
        resource: MemorySegment,
        resourceSize: Long,
        boundary: MemorySegment,
        boundarySize: Long,
    ): Int
    {
        callbackEntered.countDown()
        return if(allowCallbackReturn.await(5, TimeUnit.SECONDS)) 1 else 0
    }

    @JvmStatic
    fun selfUnregisteringResolver(
        userData: Long,
        resource: MemorySegment,
        resourceSize: Long,
        boundary: MemorySegment,
        boundarySize: Long,
    ): Int
    {
        selfReleaseResult.set(TPipeBootstrap.TPipe_UnregisterLambda(null, selfReleaseToken.get()))
        return 1
    }

    @JvmStatic
    fun releasingOtherResolver(
        userData: Long,
        resource: MemorySegment,
        resourceSize: Long,
        boundary: MemorySegment,
        boundarySize: Long,
    ): Int
    {
        otherReleaseResult.set(CallbackRegistry.release(otherReleaseToken.get()))
        return 1
    }

    @JvmStatic
    fun blockingHandleObserver(
        userData: Long,
        resource: MemorySegment,
        resourceSize: Long,
        boundary: MemorySegment,
        boundarySize: Long,
    ): Int
    {
        callbackEntered.countDown()
        val mayReturn = allowCallbackReturn.await(5, TimeUnit.SECONDS)
        shutdownCallbackSawHandle.set(
            HandleRegistry.lookup(TpipeHandle.fromRaw(userData)) != null,
        )
        return if(mayReturn) 1 else 0
    }

    private fun returnBorrowedStringAfterUnregister(): MemorySegment
    {
        callbackEntered.countDown()
        val token = borrowedStringToken.get()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while(CallbackRegistry.lookup(token) != null && System.nanoTime() < deadline) Thread.yield()
        check(CallbackRegistry.lookup(token) == null) { "unregister did not begin before callback return" }
        return MemorySegment.ofAddress(borrowedStringAddress.get())
    }

    @JvmStatic
    fun gatedNoArgsString(userData: Long): MemorySegment = returnBorrowedStringAfterUnregister()

    @JvmStatic
    fun gatedHandleHandleString(userData: Long, firstHandle: Long, secondHandle: Long): MemorySegment =
        returnBorrowedStringAfterUnregister()
}

class CallbackRegistryLifetimeTest
{
    @Test
    fun `unregister waits for an in-flight resolver downcall`()
    {
        CallbackRegistryLifetimeTestSupport.callbackEntered = CountDownLatch(1)
        CallbackRegistryLifetimeTestSupport.allowCallbackReturn = CountDownLatch(1)
        val arena = Arena.ofShared()
        val callbackHandle = MethodHandles.lookup().findStatic(
            CallbackRegistryLifetimeTestSupport::class.java,
            "blockingResolver",
            MethodType.methodType(
                Int::class.javaPrimitiveType,
                Long::class.javaPrimitiveType,
                MemorySegment::class.java,
                Long::class.javaPrimitiveType,
                MemorySegment::class.java,
                Long::class.javaPrimitiveType,
            ),
        )
        val callbackStub = Linker.nativeLinker().upcallStub(
            callbackHandle,
            NativeCallbackDispatcher.TWO_STRING_BOOL_DESCRIPTOR,
            arena,
        )
        val token = CallbackRegistry.register(
            CallbackRegistry.CallbackKind.TWO_STRING_BOOL_CALLBACK,
            callbackStub.address(),
            0L,
        )
        val callbackResult = AtomicBoolean()
        val releaseResult = AtomicBoolean()
        val releaseStarted = CountDownLatch(1)
        val releaseFinished = CountDownLatch(1)
        val callbackThread = Thread {
            callbackResult.set(
                NativeCallbackDispatcher.fireTwoStringBool(token, "resource", "boundary") == true,
            )
        }

        val releaseThread = Thread {
            releaseStarted.countDown()
            releaseResult.set(CallbackRegistry.release(token))
            releaseFinished.countDown()
        }

        try {
            callbackThread.start()
            assertTrue(
                CallbackRegistryLifetimeTestSupport.callbackEntered.await(5, TimeUnit.SECONDS),
                "the resolver callback must enter before unregistration starts",
            )
            releaseThread.start()
            assertTrue(releaseStarted.await(5, TimeUnit.SECONDS), "unregister worker must start")
            assertFalse(
                releaseFinished.await(100, TimeUnit.MILLISECONDS),
                "unregister must not return while the C function pointer is executing",
            )
            CallbackRegistryLifetimeTestSupport.allowCallbackReturn.countDown()
            assertTrue(releaseFinished.await(5, TimeUnit.SECONDS), "unregister must finish after the callback drains")
            callbackThread.join(5_000)
            releaseThread.join(5_000)

            assertFalse(callbackThread.isAlive, "resolver invocation must terminate")
            assertFalse(releaseThread.isAlive, "unregister must terminate")
            assertTrue(callbackResult.get(), "the in-flight resolver must finish normally")
            assertTrue(releaseResult.get(), "unregister reports success after the callback is quiescent")
            assertEquals(null, CallbackRegistry.lookup(token), "released callbacks are no longer discoverable")
        }

        finally {
            CallbackRegistryLifetimeTestSupport.allowCallbackReturn.countDown()
            callbackThread.join(5_000)
            releaseThread.join(5_000)
            CallbackRegistry.release(token)
            arena.close()
        }
    }

    @Test
    fun `reentrant unregister refuses until the callback has returned`()
    {
        CallbackRegistryLifetimeTestSupport.selfReleaseToken.set(0L)
        CallbackRegistryLifetimeTestSupport.selfReleaseResult.set(0)
        val arena = Arena.ofShared()
        val callbackHandle = MethodHandles.lookup().findStatic(
            CallbackRegistryLifetimeTestSupport::class.java,
            "selfUnregisteringResolver",
            MethodType.methodType(
                Int::class.javaPrimitiveType,
                Long::class.javaPrimitiveType,
                MemorySegment::class.java,
                Long::class.javaPrimitiveType,
                MemorySegment::class.java,
                Long::class.javaPrimitiveType,
            ),
        )
        val callbackStub = Linker.nativeLinker().upcallStub(
            callbackHandle,
            NativeCallbackDispatcher.TWO_STRING_BOOL_DESCRIPTOR,
            arena,
        )
        val token = CallbackRegistry.register(
            CallbackRegistry.CallbackKind.TWO_STRING_BOOL_CALLBACK,
            callbackStub.address(),
            0L,
        )
        CallbackRegistryLifetimeTestSupport.selfReleaseToken.set(token)

        try {
            assertEquals(true, NativeCallbackDispatcher.fireTwoStringBool(token, "resource", "boundary"))
            assertEquals(
                -2,
                CallbackRegistryLifetimeTestSupport.selfReleaseResult.get(),
                "the ABI unregister route rejects reentrant release without removing the registration",
            )
            assertEquals(token, CallbackRegistry.lookup(token)?.token, "reentrant refusal keeps the registration live")
        }

        finally {
            assertTrue(CallbackRegistry.release(token), "the host can release after the callback returns")
            arena.close()
        }
    }

    @Test
    fun `callback can unregister a different inactive callback reentrantly`()
    {
        CallbackRegistryLifetimeTestSupport.otherReleaseToken.set(0L)
        CallbackRegistryLifetimeTestSupport.otherReleaseResult.set(false)
        val arena = Arena.ofShared()
        val callbackHandle = MethodHandles.lookup().findStatic(
            CallbackRegistryLifetimeTestSupport::class.java,
            "releasingOtherResolver",
            MethodType.methodType(
                Int::class.javaPrimitiveType,
                Long::class.javaPrimitiveType,
                MemorySegment::class.java,
                Long::class.javaPrimitiveType,
                MemorySegment::class.java,
                Long::class.javaPrimitiveType,
            ),
        )
        val callbackStub = Linker.nativeLinker().upcallStub(
            callbackHandle,
            NativeCallbackDispatcher.TWO_STRING_BOOL_DESCRIPTOR,
            arena,
        )
        val activeToken = CallbackRegistry.register(
            CallbackRegistry.CallbackKind.TWO_STRING_BOOL_CALLBACK,
            callbackStub.address(),
            0L,
        )
        val unrelatedToken = CallbackRegistry.register(
            CallbackRegistry.CallbackKind.TWO_STRING_BOOL_CALLBACK,
            callbackStub.address(),
            0L,
        )
        CallbackRegistryLifetimeTestSupport.otherReleaseToken.set(unrelatedToken)

        try {
            assertEquals(true, NativeCallbackDispatcher.fireTwoStringBool(activeToken, "resource", "boundary"))
            assertTrue(CallbackRegistryLifetimeTestSupport.otherReleaseResult.get())
            assertEquals(null, CallbackRegistry.lookup(unrelatedToken))
            assertEquals(activeToken, CallbackRegistry.lookup(activeToken)?.token)
        }

        finally {
            CallbackRegistry.release(activeToken)
            CallbackRegistry.release(unrelatedToken)
            arena.close()
        }
    }

    @Test
    fun `unregister waits for the exact token when callback pointers are shared`()
    {
        CallbackRegistryLifetimeTestSupport.callbackEntered = CountDownLatch(1)
        CallbackRegistryLifetimeTestSupport.allowCallbackReturn = CountDownLatch(1)
        val arena = Arena.ofShared()
        val callbackHandle = MethodHandles.lookup().findStatic(
            CallbackRegistryLifetimeTestSupport::class.java,
            "blockingResolver",
            MethodType.methodType(
                Int::class.javaPrimitiveType,
                Long::class.javaPrimitiveType,
                MemorySegment::class.java,
                Long::class.javaPrimitiveType,
                MemorySegment::class.java,
                Long::class.javaPrimitiveType,
            ),
        )
        val callbackStub = Linker.nativeLinker().upcallStub(
            callbackHandle,
            NativeCallbackDispatcher.TWO_STRING_BOOL_DESCRIPTOR,
            arena,
        )
        val functionPointer = callbackStub.address()
        val earlierToken = CallbackRegistry.register(
            CallbackRegistry.CallbackKind.TWO_STRING_BOOL_CALLBACK,
            functionPointer,
            200L,
        )
        val activeToken = CallbackRegistry.register(
            CallbackRegistry.CallbackKind.TWO_STRING_BOOL_CALLBACK,
            functionPointer,
            100L,
        )
        val callbackThread = Thread {
            NativeCallbackDispatcher.fireTwoStringBool(activeToken, "resource", "boundary")
        }

        val releaseStarted = CountDownLatch(1)
        val releaseFinished = CountDownLatch(1)
        val releaseResult = AtomicBoolean()
        val releaseThread = Thread {
            releaseStarted.countDown()
            releaseResult.set(CallbackRegistry.release(activeToken))
            releaseFinished.countDown()
        }

        try {
            callbackThread.start()
            assertTrue(
                CallbackRegistryLifetimeTestSupport.callbackEntered.await(5, TimeUnit.SECONDS),
                "the token-specific callback must enter before unregistration starts",
            )
            releaseThread.start()
            assertTrue(releaseStarted.await(5, TimeUnit.SECONDS), "unregister worker must start")
            assertFalse(
                releaseFinished.await(100, TimeUnit.MILLISECONDS),
                "unregister must wait for the requested token even when another token shares its function pointer",
            )
            CallbackRegistryLifetimeTestSupport.allowCallbackReturn.countDown()
            assertTrue(releaseFinished.await(5, TimeUnit.SECONDS), "the token-specific callback must drain")
            callbackThread.join(5_000)
            releaseThread.join(5_000)

            assertFalse(callbackThread.isAlive, "shared-pointer callback invocation must terminate")
            assertFalse(releaseThread.isAlive, "shared-pointer unregister must terminate")
            assertTrue(releaseResult.get(), "unregister succeeds only after its own invocation quiesces")
        }

        finally {
            CallbackRegistryLifetimeTestSupport.allowCallbackReturn.countDown()
            callbackThread.join(5_000)
            releaseThread.join(5_000)
            CallbackRegistry.release(activeToken)
            CallbackRegistry.release(earlierToken)
            arena.close()
        }
    }

    @Test
    fun `no-argument string callback retains its registration through result copying`()
    {
        val callbackMethod = MethodHandles.lookup().findStatic(
            CallbackRegistryLifetimeTestSupport::class.java,
            "gatedNoArgsString",
            MethodType.methodType(MemorySegment::class.java, Long::class.javaPrimitiveType),
        )
        assertBorrowedStringResultCopiedUnderLease(
            CallbackRegistry.CallbackKind.STRING_NOARGS_CALLBACK,
            NativeCallbackDispatcher.STRING_NOARGS_DESCRIPTOR,
            callbackMethod,
        ) { token, copyResult -> NativeCallbackDispatcher.fireStringNoArgs(token, copyResult) }
    }

    @Test
    fun `two-handle string callback retains its registration through result copying`()
    {
        val callbackMethod = MethodHandles.lookup().findStatic(
            CallbackRegistryLifetimeTestSupport::class.java,
            "gatedHandleHandleString",
            MethodType.methodType(
                MemorySegment::class.java,
                Long::class.javaPrimitiveType,
                Long::class.javaPrimitiveType,
                Long::class.javaPrimitiveType,
            ),
        )
        assertBorrowedStringResultCopiedUnderLease(
            CallbackRegistry.CallbackKind.HANDLE_HANDLE_STRING_CALLBACK,
            NativeCallbackDispatcher.HANDLE_HANDLE_STRING_DESCRIPTOR,
            callbackMethod,
        ) { token, copyResult -> NativeCallbackDispatcher.fireHandleHandleString(token, 11L, 22L, copyResult) }
    }

    private fun assertBorrowedStringResultCopiedUnderLease(
        kind: CallbackRegistry.CallbackKind,
        descriptor: java.lang.foreign.FunctionDescriptor,
        callbackMethod: java.lang.invoke.MethodHandle,
        fire: (Long, (Long) -> String?) -> String?,
    )
    {
        val expectedResult = "borrowed result remains live until copied"
        val resultBytes = (expectedResult + "\u0000").toByteArray(Charsets.UTF_8)
        val resultArena = Arena.ofShared()
        val resultSegment = resultArena.allocate(resultBytes.size.toLong(), 1)
        resultBytes.forEachIndexed { index, byte -> resultSegment.set(java.lang.foreign.ValueLayout.JAVA_BYTE, index.toLong(), byte) }
        val callbackArena = Arena.ofShared()
        val callbackStub = Linker.nativeLinker().upcallStub(callbackMethod, descriptor, callbackArena)
        val token = CallbackRegistry.register(kind, callbackStub.address(), 0L)
        CallbackRegistryLifetimeTestSupport.callbackEntered = CountDownLatch(1)
        CallbackRegistryLifetimeTestSupport.borrowedStringToken.set(token)
        CallbackRegistryLifetimeTestSupport.borrowedStringAddress.set(resultSegment.address())
        val copyStarted = CountDownLatch(1)
        val allowCopyToFinish = CountDownLatch(1)
        val copyFinished = CountDownLatch(1)
        val releaseStarted = CountDownLatch(1)
        val releaseFinished = CountDownLatch(1)
        val releaseResult = AtomicBoolean(false)
        val copiedResult = AtomicReference<String?>()
        val copyThread = Thread {
            try {
                copiedResult.set(fire(token) { pointer ->
                    copyStarted.countDown()
                    check(allowCopyToFinish.await(5, TimeUnit.SECONDS)) { "test must release the borrowed-result copy" }
                    MemorySegment.ofAddress(pointer).reinterpret(resultBytes.size.toLong()).getString(0L)
                })
            }

            finally {
                copyFinished.countDown()
            }
        }

        val releaseThread = Thread {
            releaseStarted.countDown()
            releaseResult.set(CallbackRegistry.release(token))
            releaseFinished.countDown()
        }

        try {
            copyThread.start()
            assertTrue(
                CallbackRegistryLifetimeTestSupport.callbackEntered.await(5, TimeUnit.SECONDS),
                "the host callback must be active before unregister starts",
            )
            releaseThread.start()
            assertTrue(releaseStarted.await(5, TimeUnit.SECONDS), "unregister worker must start")
            val removalDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while(CallbackRegistry.lookup(token) != null && System.nanoTime() < removalDeadline) Thread.yield()
            assertEquals(null, CallbackRegistry.lookup(token), "unregister removes discovery before waiting for active calls")
            assertFalse(
                releaseFinished.await(100, TimeUnit.MILLISECONDS),
                "unregister must wait for the active foreign callback",
            )
            assertTrue(copyStarted.await(5, TimeUnit.SECONDS), "dispatcher must enter result copying after callback return")
            assertFalse(
                releaseFinished.await(100, TimeUnit.MILLISECONDS),
                "unregister must not invalidate the callback while its borrowed result is being copied",
            )
            allowCopyToFinish.countDown()
            assertTrue(copyFinished.await(5, TimeUnit.SECONDS), "borrowed-result copying must finish through the dispatcher")
            assertTrue(releaseFinished.await(5, TimeUnit.SECONDS), "unregister completes after result copying")
            copyThread.join(5_000)
            releaseThread.join(5_000)

            assertFalse(copyThread.isAlive)
            assertFalse(releaseThread.isAlive)
            assertEquals(expectedResult, copiedResult.get(), "dispatcher returns the complete copied string")
            assertTrue(releaseResult.get())
        }

        finally {
            allowCopyToFinish.countDown()
            copyThread.join(5_000)
            releaseThread.join(5_000)
            CallbackRegistry.release(token)
            callbackArena.close()
            resultArena.close()
        }
    }

    @Test
    fun `shutdown drains callbacks before invalidating their borrowed handles`()
    {
        assertTrue(TpipeNative.init(TpipeInitOptions()))
        CallbackRegistryLifetimeTestSupport.callbackEntered = CountDownLatch(1)
        CallbackRegistryLifetimeTestSupport.allowCallbackReturn = CountDownLatch(1)
        CallbackRegistryLifetimeTestSupport.shutdownCallbackSawHandle.set(false)

        val borrowedHandle = HandleRegistry.allocate(HandleKind.CONTENT, MultimodalContent())
        val arena = Arena.ofShared()
        val callbackHandle = MethodHandles.lookup().findStatic(
            CallbackRegistryLifetimeTestSupport::class.java,
            "blockingHandleObserver",
            MethodType.methodType(
                Int::class.javaPrimitiveType,
                Long::class.javaPrimitiveType,
                MemorySegment::class.java,
                Long::class.javaPrimitiveType,
                MemorySegment::class.java,
                Long::class.javaPrimitiveType,
            ),
        )
        val callbackStub = Linker.nativeLinker().upcallStub(
            callbackHandle,
            NativeCallbackDispatcher.TWO_STRING_BOOL_DESCRIPTOR,
            arena,
        )
        val token = CallbackRegistry.register(
            CallbackRegistry.CallbackKind.TWO_STRING_BOOL_CALLBACK,
            callbackStub.address(),
            borrowedHandle.raw,
        )
        val callbackResult = AtomicBoolean(false)
        val shutdownResult = AtomicBoolean(false)
        val shutdownStarted = CountDownLatch(1)
        val shutdownFinished = CountDownLatch(1)
        val callbackThread = Thread {
            callbackResult.set(NativeCallbackDispatcher.fireTwoStringBool(token, "resource", "boundary") == true)
        }

        val shutdownThread = Thread {
            shutdownStarted.countDown()
            shutdownResult.set(TpipeNative.shutdown())
            shutdownFinished.countDown()
        }

        try {
            assertFalse(borrowedHandle.isNull)
            callbackThread.start()
            assertTrue(
                CallbackRegistryLifetimeTestSupport.callbackEntered.await(5, TimeUnit.SECONDS),
                "the callback must borrow its handle before shutdown starts",
            )
            shutdownThread.start()
            assertTrue(shutdownStarted.await(5, TimeUnit.SECONDS), "shutdown worker must start")
            assertTrue(awaitCallbackShutdownGate(), "shutdown must close callback registration before draining")
            assertFalse(
                shutdownFinished.await(100, TimeUnit.MILLISECONDS),
                "shutdown must wait while an ABI callback is borrowing a handle",
            )
            assertTrue(HandleRegistry.lookup(borrowedHandle) != null, "borrowed handle remains live during callback drain")
            assertEquals(
                0L,
                CallbackRegistry.register(CallbackRegistry.CallbackKind.TWO_STRING_BOOL_CALLBACK, 1L, 0L),
                "new callbacks cannot register while shutdown is draining and tearing down state",
            )

            CallbackRegistryLifetimeTestSupport.allowCallbackReturn.countDown()
            assertTrue(shutdownFinished.await(5, TimeUnit.SECONDS), "shutdown completes after the callback returns")
            callbackThread.join(5_000)
            shutdownThread.join(5_000)

            assertFalse(callbackThread.isAlive, "borrowed-handle callback must terminate")
            assertFalse(shutdownThread.isAlive, "shutdown must terminate")
            assertTrue(callbackResult.get(), "the callback completes normally")
            assertTrue(CallbackRegistryLifetimeTestSupport.shutdownCallbackSawHandle.get(), "the borrowed handle stays valid through callback return")
            assertTrue(shutdownResult.get(), "native shutdown completes after callback drain")
            assertEquals(null, HandleRegistry.lookup(borrowedHandle), "shutdown releases the handle after callbacks drain")
            assertFalse(CallbackRegistry.isShutdownInProgress(), "callback registration gate reopens after teardown")
        }

        finally {
            CallbackRegistryLifetimeTestSupport.allowCallbackReturn.countDown()
            callbackThread.join(5_000)
            shutdownThread.join(5_000)
            if(TpipeNative.isInitialized()) TpipeNative.shutdown()
            arena.close()
        }
    }

    private fun awaitCallbackShutdownGate(): Boolean
    {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while(System.nanoTime() < deadline)
        {
            if(CallbackRegistry.isShutdownInProgress()) return true
            Thread.yield()
        }

        return CallbackRegistry.isShutdownInProgress()
    }
}
