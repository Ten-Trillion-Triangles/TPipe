package com.TTT.Native

import com.TTT.Context.ContextWindow
import com.TTT.Context.ConverseData
import com.TTT.Context.ConverseRole
import com.TTT.Context.LoreBook
import com.TTT.Pipe.BinaryContent
import com.TTT.Pipe.MultimodalContent
import com.TTT.P2P.P2PTransport
import com.TTT.Pipeline.DistributionGridDirective
import com.TTT.PipeContextProtocol.ContextOptionParameter
import com.TTT.PipeContextProtocol.ParamType
import com.TTT.PipeContextProtocol.PcPRequest
import com.TTT.PipeContextProtocol.TPipeContextOptions
import com.TTT.PipeContextProtocol.Transport
import com.TTT.Pipeline.DistributionGridDirectiveKind
import com.TTT.Util.DeepCopyObservation
import com.TTT.Util.withDeepCopyObservation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import kotlin.reflect.KClass
import java.lang.reflect.InvocationTargetException
import java.util.AbstractMap
import java.util.AbstractSet
import java.util.concurrent.atomic.AtomicInteger
import org.graalvm.nativeimage.MissingReflectionRegistrationError

data class ManualFallbackNestedMetadata(val values: MutableList<String>)
{
    var label: String = "original"
}

data class ManualFallbackObservedMetadata(val value: String)
{
    init {
        constructorAttempts.incrementAndGet()
    }

    companion object {
        val constructorAttempts = AtomicInteger()
    }
}

data class ManualFallbackBodyFailureMetadata(val value: String)
{
    init {
        constructorAttempts.incrementAndGet()
    }

    var body: MutableMap<Any, Any> = linkedMapOf()

    companion object {
        val constructorAttempts = AtomicInteger()
    }
}

data class ManualFallbackConstructorArgumentFailureMetadata(
    val child: ManualFallbackObservedMetadata,
    val body: MutableMap<Any, Any>,
)
{
    init {
        constructorAttempts.incrementAndGet()
    }

    companion object {
        val constructorAttempts = AtomicInteger()
    }
}

interface ManualFallbackSharedView
{
    val value: String
}

data class ManualFallbackSharedValue(override val value: String) : ManualFallbackSharedView
{
    init {
        constructorAttempts.incrementAndGet()
    }

    companion object {
        val constructorAttempts = AtomicInteger()
    }
}

data class ManualFallbackMixedDeclaredTypeMetadata(
    val viaInterface: ManualFallbackSharedView,
    val viaConcrete: ManualFallbackSharedValue,
    val body: MutableMap<Any, Any>,
)

data class ManualFallbackGetterObservationMetadata(val marker: String)
{
    val bodyGetterCalls = AtomicInteger()

    var body: MutableMap<Any, Any> = linkedMapOf()
        get() {
            bodyGetterCalls.incrementAndGet()
            return field
        }
}

data class ManualFallbackPersistentReflectionFailureMetadata(val marker: String)
{
    init {
        constructorAttempts.incrementAndGet()
    }

    val bodyGetterCalls = AtomicInteger()

    var body: MutableMap<Any, Any> = linkedMapOf()
        get() {
            bodyGetterCalls.incrementAndGet()
            throw reflectionFailure ?: MissingReflectionRegistrationError(
                "intentional persistent missing reflection registration",
                java.lang.reflect.Method::class.java,
                ManualFallbackPersistentReflectionFailureMetadata::class.java,
                "body",
                emptyArray<Class<*>>(),
            )
        }

    companion object {
        val constructorAttempts = AtomicInteger()

        @Volatile
        var reflectionFailure: MissingReflectionRegistrationError? = null
    }
}

data class ManualFallbackCustomParent(val child: ManualFallbackPersistentReflectionFailureMetadata)

data class ManualFallbackRepeatedOccurrenceChild(val marker: String)
{
    init {
        constructorAttempts.incrementAndGet()
    }

    var bodyValue: String = "body-value"
        get() {
            if(bodyGetterCalls.incrementAndGet() == 2)
            {
                throw reflectionFailure ?: MissingReflectionRegistrationError(
                    "intentional repeated-occurrence missing reflection registration",
                    java.lang.reflect.Method::class.java,
                    ManualFallbackRepeatedOccurrenceChild::class.java,
                    "bodyValue",
                    emptyArray<Class<*>>(),
                )
            }

            return field
        }

    companion object {
        val constructorAttempts = AtomicInteger()
        val bodyGetterCalls = AtomicInteger()

        @Volatile
        var reflectionFailure: MissingReflectionRegistrationError? = null
    }
}

data class ManualFallbackRepeatedOccurrenceParent(
    val constructorChild: ManualFallbackRepeatedOccurrenceChild,
)
{
    var bodyChild: ManualFallbackRepeatedOccurrenceChild? = null
}

data class ManualFallbackFailingMetadata(val values: MutableList<String>)
{
    init {
        constructorAttempts.incrementAndGet()
        failure?.let { throw it }
    }

    companion object {
        val constructorAttempts = AtomicInteger()

        @Volatile
        var failure: Throwable? = null
    }
}

/**
 * Metadata map that reports one direct AOT reflection failure after exposing its first entry once.
 * The compatibility copier must be able to traverse the map on the second pass without retrying the
 * constructor side effects from the first pass.
 */
private class MissingReflectionOnceMetadataMap(
    entries: Map<Any, Any>,
) : AbstractMap<Any, Any>()
{
    private val delegate = LinkedHashMap(entries)
    private val failNextIteration = AtomicInteger(1)

    override val entries: MutableSet<MutableMap.MutableEntry<Any, Any>>
        get() {
            val delegateEntries = delegate.entries
            if(failNextIteration.get() == 0) return delegateEntries
            return object : AbstractSet<MutableMap.MutableEntry<Any, Any>>() {
                override val size: Int = delegateEntries.size

                override fun iterator(): MutableIterator<MutableMap.MutableEntry<Any, Any>>
                {
                    val iterator = delegateEntries.iterator()
                    var firstEntryRead = false
                    return object : MutableIterator<MutableMap.MutableEntry<Any, Any>> {
                        override fun hasNext(): Boolean = iterator.hasNext()

                        override fun next(): MutableMap.MutableEntry<Any, Any>
                        {
                            if(!firstEntryRead)
                            {
                                firstEntryRead = true
                                return iterator.next()
                            }

                            failNextIteration.set(0)
                            throw MissingReflectionRegistrationError(
                                "intentional unregistered metadata traversal",
                                java.lang.reflect.Method::class.java,
                                MissingReflectionOnceMetadataMap::class.java,
                                "iterator",
                                emptyArray<Class<*>>(),
                            )
                        }

                        override fun remove(): Unit = iterator.remove()
                    }
                }
        }
    }

    override fun put(key: Any, value: Any): Any? = delegate.put(key, value)

    override fun remove(key: Any): Any? = delegate.remove(key)

}

class ManualMultimodalCopyFallbackTest
{
    @Test
    fun `observed empty collection nodes do not inspect Kotlin data-class reflection`()
    {
        val observation = DeepCopyObservation()
        val collectionType = Proxy.newProxyInstance(
            KClass::class.java.classLoader,
            arrayOf(KClass::class.java),
        ) { proxy, method, arguments ->
            when(method.name) {
                "isData" -> throw AssertionError("collection observation must not query KClass.isData")
                "equals" -> proxy === arguments?.firstOrNull()
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "uninspectable collection KClass"
                else -> throw AssertionError("unexpected KClass method: ${method.name}")
            }
        } as KClass<*>

        val collections = arrayOf<Any>(
            emptyList<Any>(),
            emptySet<Any>(),
            emptyMap<Any, Any>(),
        )
        collections.forEach { collection ->
            val copied = withDeepCopyObservation(observation, recording = true) {
                com.TTT.Util.deepCopyInternal(collection, collectionType)
            }

            assertNotSame(collection, copied)
            assertEquals(collection, copied)
        }
    }

    @Test
    fun `manual ABI fallback matches JVM byte array aliasing`()
    {
        val sourceBytes = byteArrayOf(1, 2, 3)
        val source = MultimodalContent(
            binaryContent = mutableListOf(BinaryContent.Bytes(sourceBytes, "application/octet-stream")),
        ).apply {
            metadata["payload"] = sourceBytes
        }

        val jvmCopy = source.copyMultimodal()!!
        val fallbackMethod = NativeBridge::class.java.getDeclaredMethod(
            "manualContentCopyFallback",
            MultimodalContent::class.java,
        ).apply { isAccessible = true }
        val fallbackCopy = fallbackMethod.invoke(NativeBridge, source) as MultimodalContent

        assertNotSame(source, fallbackCopy)
        assertNotSame(source.binaryContent, fallbackCopy.binaryContent)
        assertNotSame(source.metadata, fallbackCopy.metadata)
        assertSame(
            (jvmCopy.binaryContent.single() as BinaryContent.Bytes).data,
            (fallbackCopy.binaryContent.single() as BinaryContent.Bytes).data,
        )
        assertSame(jvmCopy.metadata["payload"], fallbackCopy.metadata["payload"])
        assertSame(sourceBytes, (fallbackCopy.binaryContent.single() as BinaryContent.Bytes).data)
        assertSame(sourceBytes, fallbackCopy.metadata["payload"])
    }

    @Test
    fun `manual ABI fallback matches JVM nested data-class metadata copying`()
    {
        val nested = ManualFallbackNestedMetadata(mutableListOf("source-value"))
        val source = MultimodalContent().apply {
            metadata["nested"] = nested
        }

        val jvmCopy = source.copyMultimodal()!!
        val fallbackMethod = NativeBridge::class.java.getDeclaredMethod(
            "manualContentCopyFallback",
            MultimodalContent::class.java,
        ).apply { isAccessible = true }
        val fallbackCopy = fallbackMethod.invoke(NativeBridge, source) as MultimodalContent
        val jvmNested = jvmCopy.metadata["nested"] as ManualFallbackNestedMetadata
        val fallbackNested = fallbackCopy.metadata["nested"] as ManualFallbackNestedMetadata

        assertNotSame(nested, jvmNested)
        assertNotSame(nested, fallbackNested)
        assertNotSame(nested.values, jvmNested.values)
        assertNotSame(nested.values, fallbackNested.values)
        assertEquals(jvmNested, fallbackNested)

        fallbackNested.values += "fallback-only"
        fallbackNested.label = "fallback-copy"
        assertEquals(listOf("source-value"), nested.values)
        assertEquals("original", nested.label)
    }

    @Test
    fun `manual ABI fallback keeps PCP enum value lists mutable like JVM deep copy`()
    {
        val emptyValues = emptyList<String>()
        val singletonValues = listOf("only-value")
        val sourceOptions = TPipeContextOptions().apply {
            params["empty"] = ContextOptionParameter(ParamType.String, "empty", emptyValues)
            params["singleton"] = ContextOptionParameter(ParamType.Enum, "singleton", singletonValues)
        }

        val source = MultimodalContent(tools = PcPRequest(tPipeContextOptions = sourceOptions))

        val jvmCopy = source.copyMultimodal()!!
        val fallbackMethod = NativeBridge::class.java.getDeclaredMethod(
            "manualContentCopyFallback",
            MultimodalContent::class.java,
        ).apply { isAccessible = true }
        val fallbackCopy = fallbackMethod.invoke(NativeBridge, source) as MultimodalContent

        for(name in listOf("empty", "singleton"))
        {
            val sourceValues = source.tools.tPipeContextOptions.params.getValue(name).enumValues
            val jvmValues = jvmCopy.tools.tPipeContextOptions.params.getValue(name).enumValues
            val fallbackValues = fallbackCopy.tools.tPipeContextOptions.params.getValue(name).enumValues

            assertNotSame(sourceValues, jvmValues)
            assertNotSame(sourceValues, fallbackValues)
            assertTrue(jvmValues is MutableList<*>, "JVM deepCopy should make '$name' enumValues mutable")
            assertTrue(fallbackValues is MutableList<*>, "ABI fallback should make '$name' enumValues mutable")
            assertEquals(jvmValues, fallbackValues)

            @Suppress("UNCHECKED_CAST")
            (jvmValues as MutableList<String>).add("jvm-copy-only")
            assertFalse(sourceValues.contains("jvm-copy-only"))
            assertFalse(fallbackValues.contains("jvm-copy-only"))

            @Suppress("UNCHECKED_CAST")
            (fallbackValues as MutableList<String>).add("fallback-only")
            assertFalse(sourceValues.contains("fallback-only"))
            assertFalse(jvmValues.contains("fallback-only"))
        }
    }

    @Test
    fun `manual ABI fallback copies distribution directive and transport after reflection failure`()
    {
        val transport = P2PTransport(
            transportMethod = Transport.Http,
            transportAddress = "https://peer.example.test",
            transportAuthBody = "source-auth",
        )
        val directive = DistributionGridDirective(
            kind = DistributionGridDirectiveKind.TRY_ALTERNATE_PEER,
            targetNodeId = "node-a",
            targetPeerId = "peer-a",
            targetTransport = transport,
            notes = "route-note",
            alternatePeerIds = mutableListOf("peer-b"),
            rejectReason = "none",
        )
        val valueCopyMethod = NativeBridge::class.java.getDeclaredMethod(
            "manualContentCopyValue",
            Any::class.java,
        ).apply { isAccessible = true }

        fun copyAfterReflectionFailure(value: Any): Any
        {
            val observation = DeepCopyObservation()
            val failedNode = observation.enter(value, value::class)
            observation.noteFailure(
                failedNode,
                MissingReflectionRegistrationError(
                    "intentional TPipe metadata reflection gap",
                    java.lang.reflect.Method::class.java,
                    value.javaClass,
                    "constructor",
                    emptyArray<Class<*>>(),
                ),
            )
            observation.leave(failedNode)

            return withDeepCopyObservation(observation, recording = false) {
                valueCopyMethod.invoke(NativeBridge, value)
                    ?: error("manual ABI metadata copier returned null")
            }
        }

        val directiveCopy = copyAfterReflectionFailure(directive) as DistributionGridDirective
        assertNotSame(directive, directiveCopy)
        assertEquals(directive.kind, directiveCopy.kind)
        assertEquals(directive.targetNodeId, directiveCopy.targetNodeId)
        assertEquals(directive.targetPeerId, directiveCopy.targetPeerId)
        assertEquals(directive.notes, directiveCopy.notes)
        assertEquals(directive.rejectReason, directiveCopy.rejectReason)
        assertNotSame(directive.alternatePeerIds, directiveCopy.alternatePeerIds)
        assertEquals(directive.alternatePeerIds, directiveCopy.alternatePeerIds)
        assertNotSame(transport, directiveCopy.targetTransport)
        assertEquals(transport.transportMethod, directiveCopy.targetTransport?.transportMethod)
        assertEquals(transport.transportAddress, directiveCopy.targetTransport?.transportAddress)
        assertEquals(transport.transportAuthBody, directiveCopy.targetTransport?.transportAuthBody)

        directiveCopy.alternatePeerIds += "copy-only-peer"
        directiveCopy.targetTransport!!.transportAuthBody = "copy-only-auth"
        assertEquals(listOf("peer-b"), directive.alternatePeerIds)
        assertEquals("source-auth", transport.transportAuthBody)

        val directTransportCopy = copyAfterReflectionFailure(transport) as P2PTransport
        assertNotSame(transport, directTransportCopy)
        assertEquals(transport.transportMethod, directTransportCopy.transportMethod)
        assertEquals(transport.transportAddress, directTransportCopy.transportAddress)
        assertEquals(transport.transportAuthBody, directTransportCopy.transportAuthBody)
    }

    @Test
    fun `manual ABI fallback preserves transient context and conversation state`()
    {
        val conversationContent = MultimodalContent(text = "conversation").apply {
            modelReasoning = "hidden-reasoning"
            repeatPipe = true
            metadata["conversation-meta"] = mutableListOf("kept")
            jumpToPipe("conversation-next")
        }

        val context = ContextWindow(isInitialized = true).apply {
            loreBookKeys["topic"] = LoreBook(cinit = true).also {
                it.key = "topic"
                it.value = "context-value"
                it.linkedKeys += "linked"
            }

            contextElements += "context-element"
            metaData["context-meta"] = mutableListOf("context-kept")
            converseHistory.history += ConverseData(
                role = ConverseRole.user,
                content = conversationContent,
            ).also { it.setUUID() }
        }

        val source = MultimodalContent(text = "source", context = context).apply {
            metadata["source-meta"] = mutableListOf("source-kept")
        }

        val jvmCopy = source.copyMultimodal()!!
        val fallbackMethod = NativeBridge::class.java.getDeclaredMethod(
            "manualContentCopyFallback",
            MultimodalContent::class.java,
        ).apply { isAccessible = true }
        val fallbackCopy = fallbackMethod.invoke(NativeBridge, source) as MultimodalContent

        val jvmContext = jvmCopy.context
        val fallbackContext = fallbackCopy.context
        assertEquals(jvmContext.isInitialized, fallbackContext.isInitialized)
        assertEquals(jvmContext.contextElements, fallbackContext.contextElements)
        assertEquals(jvmContext.version, fallbackContext.version)
        assertEquals(jvmContext.loreBookKeys["topic"]?.key, fallbackContext.loreBookKeys["topic"]?.key)
        assertEquals(jvmContext.loreBookKeys["topic"]?.cinit, fallbackContext.loreBookKeys["topic"]?.cinit)
        assertEquals(jvmContext.metaData, fallbackContext.metaData)
        assertEquals(jvmContext.converseHistory.history.single().getUUID(), fallbackContext.converseHistory.history.single().getUUID())

        val fallbackConversation = fallbackContext.converseHistory.history.single().content
        assertEquals("hidden-reasoning", fallbackConversation.modelReasoning)
        assertTrue(fallbackConversation.repeatPipe)
        assertEquals("conversation-next", fallbackConversation.getJumpToPipe())
        assertEquals(conversationContent.metadata, fallbackConversation.metadata)
        assertNotSame(source.context, fallbackContext)
        assertNotSame(context.loreBookKeys, fallbackContext.loreBookKeys)
        assertNotSame(context.converseHistory.history, fallbackContext.converseHistory.history)
        assertNotSame(conversationContent, fallbackConversation)

        fallbackContext.contextElements += "fallback-only"
        fallbackConversation.metadata["fallback-only"] = true
        assertEquals(listOf("context-element"), context.contextElements)
        assertFalse(conversationContent.metadata.containsKey("fallback-only"))
    }

    @Test
    fun `AOT fallback detaches remaining metadata without repeating completed constructor effects`()
    {
        val observed = ManualFallbackObservedMetadata("copied-before-error")
        val remaining = ManualFallbackNestedMetadata(mutableListOf("source-value")).apply {
            label = "source-label"
        }

        val source = MultimodalContent().apply {
            metadata = MissingReflectionOnceMetadataMap(
                linkedMapOf(
                    "observed" to observed,
                    "remaining" to remaining,
                ),
            )
        }

        ManualFallbackObservedMetadata.constructorAttempts.set(0)

        try {
            val manualCopyMethod = NativeBridge::class.java.getDeclaredMethod(
                "manualContentCopy",
                MultimodalContent::class.java,
            ).apply { isAccessible = true }

            val copy = manualCopyMethod.invoke(NativeBridge, source) as MultimodalContent
            val observedCopy = copy.metadata["observed"] as ManualFallbackObservedMetadata
            val remainingCopy = copy.metadata["remaining"] as ManualFallbackNestedMetadata

            assertEquals(1, ManualFallbackObservedMetadata.constructorAttempts.get())
            assertNotSame(observed, observedCopy)
            assertNotSame(remaining, remainingCopy)
            assertNotSame(remaining.values, remainingCopy.values)
            assertEquals(observed.value, observedCopy.value)
            assertEquals(remaining.label, remainingCopy.label)

            remainingCopy.values += "copy-only"
            remainingCopy.label = "copy-label"
            assertEquals(listOf("source-value"), remaining.values)
            assertEquals("source-label", remaining.label)
        }

        finally {
            ManualFallbackObservedMetadata.constructorAttempts.set(0)
        }
    }

    @Test
    fun `AOT fallback resumes a constructed data class after body property traversal fails`()
    {
        val nestedValues = mutableListOf("body-source")
        val body = MissingReflectionOnceMetadataMap(
            linkedMapOf(
                "first" to nestedValues,
                "second" to mutableListOf("second-source"),
            ),
        )
        val metadata = ManualFallbackBodyFailureMetadata("constructor-value").apply {
            this.body = body
        }

        val source = MultimodalContent().apply {
            this.metadata["custom"] = metadata
        }

        ManualFallbackBodyFailureMetadata.constructorAttempts.set(0)

        try {
            val manualCopyMethod = NativeBridge::class.java.getDeclaredMethod(
                "manualContentCopy",
                MultimodalContent::class.java,
            ).apply { isAccessible = true }

            val copy = manualCopyMethod.invoke(NativeBridge, source) as MultimodalContent
            val metadataCopy = copy.metadata["custom"] as ManualFallbackBodyFailureMetadata
            val copiedValues = metadataCopy.body["first"] as MutableList<String>

            assertEquals(1, ManualFallbackBodyFailureMetadata.constructorAttempts.get())
            assertNotSame(metadata, metadataCopy)
            assertNotSame(body, metadataCopy.body)
            assertNotSame(nestedValues, copiedValues)
            assertEquals("constructor-value", metadataCopy.value)
            assertEquals(listOf("body-source"), copiedValues)

            copiedValues += "copy-only"
            assertEquals(listOf("body-source"), nestedValues)
        }

        finally {
            ManualFallbackBodyFailureMetadata.constructorAttempts.set(0)
        }
    }

    @Test
    fun `AOT replay reuses completed constructor argument copies before an incomplete parent`()
    {
        val child = ManualFallbackObservedMetadata("child-value")
        val nestedValues = mutableListOf("body-source")
        val body = MissingReflectionOnceMetadataMap(
            linkedMapOf(
                "first" to nestedValues,
                "second" to mutableListOf("second-source"),
            ),
        )
        val metadata = ManualFallbackConstructorArgumentFailureMetadata(child, body)
        val source = MultimodalContent().apply {
            this.metadata["custom"] = metadata
        }

        ManualFallbackObservedMetadata.constructorAttempts.set(0)
        ManualFallbackConstructorArgumentFailureMetadata.constructorAttempts.set(0)

        try {
            val manualCopyMethod = NativeBridge::class.java.getDeclaredMethod(
                "manualContentCopy",
                MultimodalContent::class.java,
            ).apply { isAccessible = true }

            val copy = manualCopyMethod.invoke(NativeBridge, source) as MultimodalContent
            val metadataCopy = copy.metadata["custom"] as ManualFallbackConstructorArgumentFailureMetadata
            val childCopy = metadataCopy.child
            val copiedValues = metadataCopy.body["first"] as MutableList<String>

            assertEquals(1, ManualFallbackObservedMetadata.constructorAttempts.get())
            assertEquals(1, ManualFallbackConstructorArgumentFailureMetadata.constructorAttempts.get())
            assertNotSame(metadata, metadataCopy)
            assertNotSame(child, childCopy)
            assertNotSame(body, metadataCopy.body)
            assertNotSame(nestedValues, copiedValues)
            assertEquals(child.value, childCopy.value)

            copiedValues += "copy-only"
            assertEquals(listOf("body-source"), nestedValues)
        }

        finally {
            ManualFallbackObservedMetadata.constructorAttempts.set(0)
            ManualFallbackConstructorArgumentFailureMetadata.constructorAttempts.set(0)
        }
    }

    @Test
    fun `AOT replay respects declared type when the same value is interface and concrete typed`()
    {
        val shared = ManualFallbackSharedValue("shared-value")
        val body = MissingReflectionOnceMetadataMap(
            linkedMapOf(
                "first" to mutableListOf("body-first"),
                "second" to mutableListOf("body-second"),
            ),
        )
        val metadata = ManualFallbackMixedDeclaredTypeMetadata(shared, shared, body)
        val source = MultimodalContent().apply {
            this.metadata["custom"] = metadata
        }

        ManualFallbackSharedValue.constructorAttempts.set(0)

        try {
            val manualCopyMethod = NativeBridge::class.java.getDeclaredMethod(
                "manualContentCopy",
                MultimodalContent::class.java,
            ).apply { isAccessible = true }

            val copy = manualCopyMethod.invoke(NativeBridge, source) as MultimodalContent
            val metadataCopy = copy.metadata["custom"] as ManualFallbackMixedDeclaredTypeMetadata

            assertEquals(1, ManualFallbackSharedValue.constructorAttempts.get())
            assertSame(shared, metadataCopy.viaInterface)
            assertNotSame(shared, metadataCopy.viaConcrete)
            assertEquals(shared.value, metadataCopy.viaConcrete.value)
        }

        finally {
            ManualFallbackSharedValue.constructorAttempts.set(0)
        }
    }

    @Test
    fun `AOT fallback does not reread a body property after its recursive copy fails`()
    {
        val body = MissingReflectionOnceMetadataMap(
            linkedMapOf(
                "first" to mutableListOf("body-first"),
                "second" to mutableListOf("body-second"),
            ),
        )
        val metadata = ManualFallbackGetterObservationMetadata("getter-value").apply {
            this.body = body
        }

        val source = MultimodalContent().apply {
            this.metadata["custom"] = metadata
        }

        val manualCopyMethod = NativeBridge::class.java.getDeclaredMethod(
            "manualContentCopy",
            MultimodalContent::class.java,
        ).apply { isAccessible = true }

        val copy = manualCopyMethod.invoke(NativeBridge, source) as MultimodalContent
        val metadataCopy = copy.metadata["custom"] as ManualFallbackGetterObservationMetadata

        assertEquals(1, metadata.bodyGetterCalls.get())
        assertNotSame(metadata, metadataCopy)
        assertNotSame(body, metadataCopy.body)
        assertEquals("getter-value", metadataCopy.marker)
    }

    @Test
    fun `AOT fallback preserves a persistent reflection failure without invoking it twice`()
    {
        val failure = MissingReflectionRegistrationError(
            "intentional persistent missing reflection registration",
            java.lang.reflect.Method::class.java,
            ManualFallbackPersistentReflectionFailureMetadata::class.java,
            "body",
            emptyArray<Class<*>>(),
        )
        val metadata = ManualFallbackPersistentReflectionFailureMetadata("reflection-gap")
        val source = MultimodalContent().apply {
            this.metadata["custom"] = metadata
        }

        ManualFallbackPersistentReflectionFailureMetadata.constructorAttempts.set(0)
        ManualFallbackPersistentReflectionFailureMetadata.reflectionFailure = failure

        try {
            val manualCopyMethod = NativeBridge::class.java.getDeclaredMethod(
                "manualContentCopy",
                MultimodalContent::class.java,
            ).apply { isAccessible = true }

            val thrown = assertThrows(InvocationTargetException::class.java) {
                manualCopyMethod.invoke(NativeBridge, source)
            }

            assertSame(failure, thrown.cause)
            assertEquals(1, ManualFallbackPersistentReflectionFailureMetadata.constructorAttempts.get())
            assertEquals(1, metadata.bodyGetterCalls.get())
            assertSame(metadata, source.metadata["custom"])
        }

        finally {
            ManualFallbackPersistentReflectionFailureMetadata.reflectionFailure = null
            ManualFallbackPersistentReflectionFailureMetadata.constructorAttempts.set(0)
        }
    }

    @Test
    fun `AOT replay does not reuse a constructor clone for a later same-type body occurrence`()
    {
        val failure = MissingReflectionRegistrationError(
            "intentional repeated-occurrence missing reflection registration",
            java.lang.reflect.Method::class.java,
            ManualFallbackRepeatedOccurrenceChild::class.java,
            "bodyValue",
            emptyArray<Class<*>>(),
        )
        val child = ManualFallbackRepeatedOccurrenceChild("same-source")
        val parent = ManualFallbackRepeatedOccurrenceParent(child).apply {
            bodyChild = child
        }

        val source = MultimodalContent().apply {
            metadata["custom"] = parent
        }

        ManualFallbackRepeatedOccurrenceChild.constructorAttempts.set(0)
        ManualFallbackRepeatedOccurrenceChild.bodyGetterCalls.set(0)
        ManualFallbackRepeatedOccurrenceChild.reflectionFailure = failure

        try {
            val manualCopyMethod = NativeBridge::class.java.getDeclaredMethod(
                "manualContentCopy",
                MultimodalContent::class.java,
            ).apply { isAccessible = true }

            val thrown = assertThrows(InvocationTargetException::class.java) {
                manualCopyMethod.invoke(NativeBridge, source)
            }

            assertSame(failure, thrown.cause)
            assertEquals(2, ManualFallbackRepeatedOccurrenceChild.constructorAttempts.get())
            assertEquals(2, ManualFallbackRepeatedOccurrenceChild.bodyGetterCalls.get())
            assertSame(child, parent.constructorChild)
            assertSame(child, parent.bodyChild)
        }

        finally {
            ManualFallbackRepeatedOccurrenceChild.reflectionFailure = null
            ManualFallbackRepeatedOccurrenceChild.constructorAttempts.set(0)
            ManualFallbackRepeatedOccurrenceChild.bodyGetterCalls.set(0)
        }
    }

    @Test
    fun `ordinary JVM deep copy preserves wrapped reflection invocation failures`()
    {
        val failure = MissingReflectionRegistrationError(
            "intentional persistent missing reflection registration",
            java.lang.reflect.Method::class.java,
            ManualFallbackPersistentReflectionFailureMetadata::class.java,
            "body",
            emptyArray<Class<*>>(),
        )
        val metadata = ManualFallbackPersistentReflectionFailureMetadata("jvm-path")
        ManualFallbackPersistentReflectionFailureMetadata.constructorAttempts.set(0)
        ManualFallbackPersistentReflectionFailureMetadata.reflectionFailure = failure

        try {
            val thrown = assertThrows(InvocationTargetException::class.java) {
                com.TTT.Util.deepCopyInternal(metadata, metadata::class)
            }

            assertSame(failure, thrown.targetException)
            assertEquals(1, ManualFallbackPersistentReflectionFailureMetadata.constructorAttempts.get())
            assertEquals(1, metadata.bodyGetterCalls.get())
        }

        finally {
            ManualFallbackPersistentReflectionFailureMetadata.reflectionFailure = null
            ManualFallbackPersistentReflectionFailureMetadata.constructorAttempts.set(0)
        }
    }

    @Test
    fun `ordinary metadata constructor failure is not retried by ABI compatibility path`()
    {
        val nested = ManualFallbackFailingMetadata(mutableListOf("source-value"))
        val source = MultimodalContent().apply {
            metadata["nested"] = nested
        }

        ManualFallbackFailingMetadata.constructorAttempts.set(0)
        ManualFallbackFailingMetadata.failure = IllegalStateException("intentional metadata constructor failure")

        try {
            val manualCopyMethod = NativeBridge::class.java.getDeclaredMethod(
                "manualContentCopy",
                MultimodalContent::class.java,
            ).apply { isAccessible = true }

            assertThrows(InvocationTargetException::class.java) {
                manualCopyMethod.invoke(NativeBridge, source)
            }

            assertEquals(1, ManualFallbackFailingMetadata.constructorAttempts.get())
            assertSame(nested, source.metadata["nested"])
            assertEquals(listOf("source-value"), nested.values)
        }

        finally {
            ManualFallbackFailingMetadata.failure = null
            ManualFallbackFailingMetadata.constructorAttempts.set(0)
        }
    }

    @Test
    fun `missing-reflection error falls back without retrying earlier constructor side effects`()
    {
        val observed = ManualFallbackObservedMetadata("copied-before-error")
        val failing = ManualFallbackFailingMetadata(mutableListOf("source-value"))
        val nested = MultimodalContent(text = "nested").apply {
            metadata["nested-list"] = mutableListOf("source")
        }

        val source = MultimodalContent().apply {
            metadata = MissingReflectionOnceMetadataMap(
                linkedMapOf(
                    "observed" to observed,
                    "failing" to failing,
                    "nested" to nested,
                ),
            )
        }

        ManualFallbackObservedMetadata.constructorAttempts.set(0)
        ManualFallbackFailingMetadata.constructorAttempts.set(0)

        try {
            val manualCopyMethod = NativeBridge::class.java.getDeclaredMethod(
                "manualContentCopy",
                MultimodalContent::class.java,
            ).apply { isAccessible = true }

            val copy = manualCopyMethod.invoke(NativeBridge, source) as MultimodalContent
            assertEquals(1, ManualFallbackObservedMetadata.constructorAttempts.get())
            assertEquals(1, ManualFallbackFailingMetadata.constructorAttempts.get())
            assertSame(observed, source.metadata["observed"])
            assertSame(failing, source.metadata["failing"])
            assertNotSame(observed, copy.metadata["observed"])
            assertNotSame(failing, copy.metadata["failing"])
            assertEquals(observed.value, (copy.metadata["observed"] as ManualFallbackObservedMetadata).value)
            assertEquals(failing.values, (copy.metadata["failing"] as ManualFallbackFailingMetadata).values)
            val nestedCopy = copy.metadata["nested"] as MultimodalContent
            assertNotSame(nested, nestedCopy)
            assertNotSame(nested.metadata, nestedCopy.metadata)
            (nestedCopy.metadata["nested-list"] as MutableList<String>) += "copied"
            assertEquals(listOf("source"), nested.metadata["nested-list"])
        }

        finally {
            ManualFallbackFailingMetadata.failure = null
            ManualFallbackObservedMetadata.constructorAttempts.set(0)
            ManualFallbackFailingMetadata.constructorAttempts.set(0)
        }
    }

    @Test
    fun `snapshot ABI uses fallback without retrying observable constructors`()
    {
        assertTrue(TpipeNative.init(null))
        val content = NativeBridge.createContent()
        try {
            val source = HandleRegistry.lookup(content)!!.target as MultimodalContent
            val observed = ManualFallbackObservedMetadata("copied-before-error")
            val failing = ManualFallbackFailingMetadata(mutableListOf("source-value"))
            val existingSnapshot = MultimodalContent()
            source.metadata = MissingReflectionOnceMetadataMap(
                linkedMapOf(
                    "observed" to observed,
                    "failing" to failing,
                    "snapshot" to existingSnapshot,
                ),
            )
            ManualFallbackObservedMetadata.constructorAttempts.set(0)
            ManualFallbackFailingMetadata.constructorAttempts.set(0)

            assertEquals(0, NativeBridge.contentSaveSnapshot(content))
            assertEquals(1, ManualFallbackObservedMetadata.constructorAttempts.get())
            assertEquals(1, ManualFallbackFailingMetadata.constructorAttempts.get())
            assertTrue(source.getSnapshot() !== null)
            assertTrue(source.getSnapshot() !== existingSnapshot)
            assertSame(observed, source.metadata["observed"])
            assertSame(failing, source.metadata["failing"])
            assertNotSame(observed, source.getSnapshot()!!.metadata["observed"])
            assertNotSame(failing, source.getSnapshot()!!.metadata["failing"])
        }

        finally {
            ManualFallbackFailingMetadata.failure = null
            ManualFallbackObservedMetadata.constructorAttempts.set(0)
            ManualFallbackFailingMetadata.constructorAttempts.set(0)
            assertEquals(0, NativeBridge.releaseContent(content))
            assertTrue(TpipeNative.shutdown())
        }
    }

    @Test
    fun `public ABI content copy uses reflection-free fallback after AOT registration failure`()
    {
        assertTrue(TpipeNative.init(null))
        val content = NativeBridge.createContent()
        var copiedHandle = TpipeHandle.NULL
        val observed = ManualFallbackObservedMetadata("copied-before-error")
        val failing = ManualFallbackFailingMetadata(mutableListOf("source-value"))
        val nested = MultimodalContent(text = "nested").apply {
            metadata["nested-list"] = mutableListOf("source")
        }

        try {
            val source = HandleRegistry.lookup(content)!!.target as MultimodalContent
            source.metadata = MissingReflectionOnceMetadataMap(
                linkedMapOf("observed" to observed, "failing" to failing, "nested" to nested),
            )
            ManualFallbackObservedMetadata.constructorAttempts.set(0)
            ManualFallbackFailingMetadata.constructorAttempts.set(0)

            copiedHandle = TpipeHandle.fromRaw(NativeBridge.contentCopyMultimodal(content))
            assertFalse(copiedHandle.isNull)
            val copied = HandleRegistry.lookup(copiedHandle)!!.target as MultimodalContent
            assertEquals(1, ManualFallbackObservedMetadata.constructorAttempts.get())
            assertEquals(1, ManualFallbackFailingMetadata.constructorAttempts.get())
            assertNotSame(observed, copied.metadata["observed"])
            assertNotSame(failing, copied.metadata["failing"])
            assertEquals(observed.value, (copied.metadata["observed"] as ManualFallbackObservedMetadata).value)
            assertEquals(failing.values, (copied.metadata["failing"] as ManualFallbackFailingMetadata).values)
            val nestedCopy = copied.metadata["nested"] as MultimodalContent
            assertNotSame(nested, nestedCopy)
            assertNotSame(nested.metadata, nestedCopy.metadata)
            (nestedCopy.metadata["nested-list"] as MutableList<String>) += "copied"
            assertEquals(listOf("source"), nested.metadata["nested-list"])
        }

        finally {
            ManualFallbackFailingMetadata.failure = null
            ManualFallbackObservedMetadata.constructorAttempts.set(0)
            ManualFallbackFailingMetadata.constructorAttempts.set(0)
            if(!copiedHandle.isNull) assertEquals(0, NativeBridge.releaseContent(copiedHandle))
            assertEquals(0, NativeBridge.releaseContent(content))
            assertTrue(TpipeNative.shutdown())
        }
    }

    @Test
    fun `known TPipe child registration failure bypasses its resumable ABI parent`()
    {
        val loreBook = LoreBook(cinit = true).apply {
            key = "topic"
            value = "source-value"
            linkedKeys += "linked"
        }

        val source = ContextWindow(isInitialized = true).apply {
            loreBookKeys["topic"] = loreBook
            contextElements += "source-context"
            metaData["mutable"] = mutableListOf("source-value")
        }

        val observation = DeepCopyObservation()
        var parentResumeAttempts = 0
        val failure = MissingReflectionRegistrationError(
            "intentional TPipe child reflection gap",
            java.lang.reflect.Method::class.java,
            LoreBook::class.java,
            "getDeclaredMethods",
            emptyArray<Class<*>>(),
        )
        val parentNode = observation.enter(source, ContextWindow::class)
        observation.construct(parentNode, ContextWindow(isInitialized = false)) {
            parentResumeAttempts += 1
            throw failure
        }

        val failedNode = observation.enter(loreBook, LoreBook::class)
        observation.noteFailure(failedNode, failure)
        observation.leave(failedNode)
        observation.leave(parentNode)
        val valueCopyMethod = NativeBridge::class.java.getDeclaredMethod(
            "manualContentCopyValue",
            Any::class.java,
        ).apply { isAccessible = true }

        val copy = withDeepCopyObservation(observation, recording = false) {
            valueCopyMethod.invoke(NativeBridge, source) as ContextWindow
        }

        assertNotSame(source, copy)
        assertEquals(0, parentResumeAttempts)
        assertEquals(source.loreBookKeys["topic"]?.value, copy.loreBookKeys["topic"]?.value)
        assertNotSame(source.loreBookKeys["topic"], copy.loreBookKeys["topic"])
        assertEquals(source.contextElements, copy.contextElements)
        assertNotSame(source.contextElements, copy.contextElements)
        assertEquals(source.metaData, copy.metaData)
        assertNotSame(source.metaData, copy.metaData)
        (copy.metaData["mutable"] as MutableList<String>) += "copy-only"
        assertEquals(listOf("source-value"), source.metaData["mutable"])
    }

    @Test
    fun `unhandled custom parent propagates nested failure without resuming`()
    {
        val child = ManualFallbackPersistentReflectionFailureMetadata("source-child")
        val source = ManualFallbackCustomParent(child)
        val observation = DeepCopyObservation()
        var parentResumeAttempts = 0
        val failure = MissingReflectionRegistrationError(
            "intentional nested custom reflection gap",
            java.lang.reflect.Method::class.java,
            ManualFallbackPersistentReflectionFailureMetadata::class.java,
            "body",
            emptyArray<Class<*>>(),
        )
        val parentNode = observation.enter(source, ManualFallbackCustomParent::class)
        observation.construct(parentNode, source) {
            parentResumeAttempts += 1
            throw failure
        }

        val failedNode = observation.enter(child, ManualFallbackPersistentReflectionFailureMetadata::class)
        observation.noteFailure(failedNode, failure)
        observation.leave(failedNode)
        observation.leave(parentNode)
        val valueCopyMethod = NativeBridge::class.java.getDeclaredMethod(
            "manualContentCopyValue",
            Any::class.java,
        ).apply { isAccessible = true }

        val wrapper = assertThrows(InvocationTargetException::class.java) {
            withDeepCopyObservation(observation, recording = false) {
                valueCopyMethod.invoke(NativeBridge, source)
            }
        }

        assertSame(failure, wrapper.targetException)
        assertEquals(0, parentResumeAttempts)
    }
}
