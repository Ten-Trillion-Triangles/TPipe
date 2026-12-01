package com.TTT

import com.TTT.Context.ContextWindow
import com.TTT.Context.ConverseData
import com.TTT.Context.ConverseHistory
import com.TTT.Context.ConverseRole
import com.TTT.Context.Dictionary
import com.TTT.Context.MiniBank
import com.TTT.Enums.ContextWindowSettings
import com.TTT.Enums.PipeRole
import com.TTT.Enums.PromptMode
import com.TTT.Enums.ProviderName
import com.TTT.Enums.SystemContextInjectionPoint
import com.TTT.Pipe.BinaryContent
import com.TTT.Enums.TodoInjectionPoint
import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.Pipe
import com.TTT.Pipe.TokenBudgetSettings
import com.TTT.Pipe.TruncationSettings
import com.TTT.PipeContextProtocol.PcpContext
import com.TTT.Pipeline.DistributionGridDirective
import com.TTT.Structs.PipeSettings
import com.TTT.Util.deepCopy
import com.TTT.Util.deepCopyForNativeAbi
import com.TTT.Util.deepCopyForNativeAbiAs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.reflect.full.primaryConstructor
import kotlin.reflect.jvm.jvmErasure

private class SnapshotPipe : Pipe()
{
    override fun truncateModuleContext(): Pipe = this

    override suspend fun generateText(promptInjector: String): String = "snapshot test"
}

data class MetadataDataClass(val name: String)
{
    var mutableBody = mutableListOf<String>()
}

interface NativeAbiMetadataMarker

data class NativeAbiNestedMetadata(val value: String) : NativeAbiMetadataMarker

data class NativeAbiDeclaredTypeMetadata(val nested: NativeAbiMetadataMarker)

private object NativeAbiInheritedSetterProbe
{
    var calls: Int = 0
}

open class NativeAbiSetterBase
{
    open var inheritedBody: MutableList<String> = mutableListOf()
}

open class NativeAbiSetterMiddle : NativeAbiSetterBase()
{
    override var inheritedBody: MutableList<String>
        get() = super.inheritedBody
        set(value)
        {
            NativeAbiInheritedSetterProbe.calls++
            super.inheritedBody = value
        }
}

data class NativeAbiInheritedSetterMetadata(val name: String) : NativeAbiSetterMiddle()

class NativeAbiDataClassShapeLookalike
{
    companion object
    {
        @JvmStatic
        fun component1(): String = "not-a-data-class"

        @JvmStatic
        fun copy(name: String): NativeAbiDataClassShapeLookalike
        {
            name.length // Keep the parameter behavior explicit without state or compiler warnings.
            return NativeAbiDataClassShapeLookalike()
        }
    }
}

class NativeAbiInstanceDataClassShapeLookalike
{
    fun component1(): String = "not-a-data-class"

    fun copy(name: String): NativeAbiInstanceDataClassShapeLookalike =
        NativeAbiInstanceDataClassShapeLookalike().also { name.length }
}

private object NativeAbiBeanMethodProbe
{
    var setterCalls: Int = 0
}

data class NativeAbiBeanMethodMetadata(val name: String)
{
    fun getSyntheticValue(): String = name

    fun setSyntheticValue(value: String)
    {
        NativeAbiBeanMethodProbe.setterCalls++
    }
}

class PipeSettingsSnapshotTest
{
    @Test
    fun pipeRoleAdditionRetainsLegacyPipeSettingsJvmConstructorAndCopyBridges()
    {
        val oldPropertyTypes = PipeSettings::class.primaryConstructor!!.parameters
            .filterNot { it.name == "pipeRole" }
            .map { it.type.jvmErasure.java }
            .toTypedArray()
        val masks = Array((oldPropertyTypes.size + 31) / 32) { Int::class.javaPrimitiveType!! }
        val marker = Class.forName("kotlin.jvm.internal.DefaultConstructorMarker")
        val copyBridgeTypes = mutableListOf<Class<*>>(PipeSettings::class.java).apply {
            addAll(oldPropertyTypes)
            addAll(masks)
            add(Any::class.java)
        }

        assertNotNull(PipeSettings::class.java.getDeclaredConstructor(*oldPropertyTypes))
        assertNotNull(
            PipeSettings::class.java.getDeclaredConstructor(*(oldPropertyTypes + masks + marker)),
        )
        assertNotNull(PipeSettings::class.java.getDeclaredMethod("copy", *oldPropertyTypes))
        val legacyCopyDefault = PipeSettings::class.java.getDeclaredMethod(
            "copy\$default",
            *copyBridgeTypes.toTypedArray(),
        )

        val source = PipeSettings(pipeName = "legacy-copy", pipeRole = PipeRole.Decision)
        val arguments = arrayOfNulls<Any>(copyBridgeTypes.size)
        arguments[0] = source
        masks.indices.forEach { index -> arguments[1 + oldPropertyTypes.size + index] = -1 }
        val copied = legacyCopyDefault.invoke(null, *arguments) as PipeSettings
        assertFalse(copied === source)
        assertEquals("legacy-copy", copied.pipeName)
        assertEquals(PipeRole.Decision, copied.pipeRole)
    }

    @Test
    fun nativeAbiDeepCopyRetainsDataClassConstructorAndBodyState() {
        val source = MetadataDataClass("native-abi").apply {
            mutableBody.add("body-one")
        }

        val copied = deepCopyForNativeAbi(source) as MetadataDataClass
        copied.mutableBody.add("body-two")

        assertFalse(copied === source)
        assertEquals("native-abi", copied.name)
        assertEquals(listOf("body-one", "body-two"), copied.mutableBody)
        assertEquals(listOf("body-one"), source.mutableBody)
    }

    @Test
    fun nativeAbiDeepCopyPreservesJvmAliasBehaviorForNonDataObjects() {
        val source = StringBuilder("alias-preserving")

        val copied = deepCopyForNativeAbi(source)

        assertTrue(copied === source)
    }

    @Test
    fun nativeAbiDeepCopyPreservesJvmDeclaredTypeAliasBehavior() {
        val source = NativeAbiDeclaredTypeMetadata(NativeAbiNestedMetadata("declared"))

        val jvmCopy = source.deepCopy()
        val nativeCopy = deepCopyForNativeAbi(source) as NativeAbiDeclaredTypeMetadata

        assertTrue(jvmCopy.nested === source.nested)
        assertTrue(nativeCopy.nested === source.nested)
    }

    @Test
    fun nativeAbiDeepCopyDocumentsRuntimeAndDeclaredRootTypeSemantics() {
        val source = MetadataDataClass("upcast-root").apply {
            mutableBody.add("source")
        }
        val upcast: Any = source

        val jvmErasedCopy = upcast.deepCopy()
        val abiRuntimeCopy = deepCopyForNativeAbi(upcast) as MetadataDataClass
        val abiDeclaredAnyCopy = deepCopyForNativeAbiAs(upcast, Any::class)
        val jvmConcreteCopy = source.deepCopy()
        val abiDeclaredConcreteCopy = deepCopyForNativeAbiAs(
            upcast,
            MetadataDataClass::class,
        ) as MetadataDataClass

        assertSame(source, jvmErasedCopy)
        assertSame(source, abiDeclaredAnyCopy)
        assertFalse(abiRuntimeCopy === source)
        assertFalse(jvmConcreteCopy === source)
        assertFalse(abiDeclaredConcreteCopy === source)
        assertEquals(jvmConcreteCopy, abiRuntimeCopy)
        assertEquals(jvmConcreteCopy, abiDeclaredConcreteCopy)
        assertEquals(listOf("source"), source.mutableBody)
    }

    @Test
    fun nativeAbiDeepCopyInvokesInheritedBodySetterOnceLikeJvm() {
        val source = NativeAbiInheritedSetterMetadata("inherited-setter").apply {
            inheritedBody.add("detached-body")
        }

        NativeAbiInheritedSetterProbe.calls = 0
        val jvmCopy = source.deepCopy()
        assertEquals(1, NativeAbiInheritedSetterProbe.calls)

        NativeAbiInheritedSetterProbe.calls = 0
        val nativeCopy = deepCopyForNativeAbi(source) as NativeAbiInheritedSetterMetadata

        assertEquals(1, NativeAbiInheritedSetterProbe.calls)
        assertFalse(nativeCopy === source)
        assertEquals(listOf("detached-body"), nativeCopy.inheritedBody)
        nativeCopy.inheritedBody.add("native-only")
        assertEquals(listOf("detached-body"), source.inheritedBody)
        assertEquals(listOf("detached-body"), jvmCopy.inheritedBody)
    }

    @Test
    fun nativeAbiDeepCopyDoesNotTreatStaticComponentAndCopyMethodsAsDataClass() {
        val source = NativeAbiDataClassShapeLookalike()
        val instanceLookalike = NativeAbiInstanceDataClassShapeLookalike()

        assertSame(source, source.deepCopy())
        assertSame(source, deepCopyForNativeAbi(source))
        assertSame(instanceLookalike, instanceLookalike.deepCopy())
        assertSame(instanceLookalike, deepCopyForNativeAbi(instanceLookalike))
    }

    @Test
    fun nativeAbiDeepCopyDoesNotInvokeBeanMethodsThatAreNotProperties() {
        val source = NativeAbiBeanMethodMetadata("bean-method")

        NativeAbiBeanMethodProbe.setterCalls = 0
        val jvmCopy = source.deepCopy()
        assertEquals(0, NativeAbiBeanMethodProbe.setterCalls)

        NativeAbiBeanMethodProbe.setterCalls = 0
        val nativeCopy = deepCopyForNativeAbi(source) as NativeAbiBeanMethodMetadata

        assertEquals(0, NativeAbiBeanMethodProbe.setterCalls)
        assertEquals(jvmCopy, nativeCopy)
        assertFalse(nativeCopy === source)
    }

    @Test
    fun toPipeSettingsReturnsDetachedCopiesOfMutableState()
    {
        val pipe = SnapshotPipe().apply {
            setPipeName("source")
            setProvider(ProviderName.Aws)
            setModel("model-a")
            setPromptMode(PromptMode.singlePrompt)
            setSystemPrompt("system")
            setUserPrompt("user")
            setMultimodalInput(MultimodalContent(text = "multimodal").apply {
                metadata["jvm-data-class"] = MetadataDataClass("to-settings").apply {
                    mutableBody.add("body-one")
                }
            })
            setJsonInput("{\"input\":true}")
            setJsonOutput("{\"output\":true}")
            setPcPContext(PcpContext().apply {
                allowedDirectoryPaths.add("/allowed")
            })
            setTemperature(0.25)
            setTopP(0.15)
            setTopK(3)
            setMaxTokens(256)
            setContextWindowSize(4096)
            setContextWindowSettings(ContextWindowSettings.TruncateBottom)
            setPageKey("alpha, beta")
            setStopSequences(listOf("stop-one", "stop-two"))
            setMultiplyWindowSizeBy(2)
            setCountSubWordsInFirstWord(false)
            setFavorWholeWords(false)
            setCountOnlyFirstWordFound(true)
            setSplitForNonWordChar(false)
            setAlwaysSplitIfWholeWordExists(true)
            setCountSubWordsIfSplit(true)
            setNonWordSplitCount(7)
            setSystemContextInjectionPoint(SystemContextInjectionPoint.Middle)
            setTokenBudget(
                TokenBudgetSettings(
                    contextWindowSize = 4096,
                    maxTokens = 256,
                    pageWeights = mutableMapOf("alpha" to 1.0)
                )
            )
        }

        pipe.getContextWindowObject().contextElements.add("pipe-context")
        pipe.getMiniContextBankObject().contextMap["page"] = ContextWindow().apply {
            contextElements.add("pipe-mini-bank")
        }

        val snapshot = pipe.toPipeSettings()

        snapshot.contextWindow!!.contextElements.add("snapshot-context")
        snapshot.miniContextBank!!.contextMap["page"] = ContextWindow().apply {
            contextElements.add("snapshot-mini-bank")
        }
        snapshot.multimodalInput!!.text = "snapshot multimodal"
        val snapshotJvmData = snapshot.multimodalInput!!.metadata["jvm-data-class"] as MetadataDataClass
        snapshotJvmData.mutableBody.add("body-two")
        snapshot.pcpContext!!.allowedDirectoryPaths.add("/snapshot")
        snapshot.pageKeyList!!.add("gamma")
        snapshot.stopSequences = snapshot.stopSequences!! + "stop-three"
        snapshot.tokenBudgetSettings!!.pageWeights = snapshot.tokenBudgetSettings!!.pageWeights.orEmpty() + ("beta" to 2.0)

        val fresh = pipe.toPipeSettings()

        assertFalse(fresh.contextWindow!!.contextElements.contains("snapshot-context"))
        assertFalse(fresh.miniContextBank!!.contextMap.containsKey("snapshot-mini-bank"))
        assertEquals("multimodal", fresh.multimodalInput!!.text)
        val freshJvmData = fresh.multimodalInput!!.metadata["jvm-data-class"] as MetadataDataClass
        assertFalse(freshJvmData === snapshotJvmData)
        assertEquals(listOf("body-one"), freshJvmData.mutableBody)
        assertFalse(fresh.pcpContext!!.allowedDirectoryPaths.contains("/snapshot"))
        assertEquals<List<String>?>(listOf("alpha", "beta"), fresh.pageKeyList)
        assertEquals(listOf("stop-one", "stop-two"), fresh.stopSequences)
        assertEquals(mapOf("alpha" to 1.0), fresh.tokenBudgetSettings!!.pageWeights)

        assertTrue(snapshot.contextWindow !== pipe.getContextWindowObject())
        assertTrue(snapshot.miniContextBank !== pipe.getMiniContextBankObject())
        assertTrue(snapshot.multimodalInput !== fresh.multimodalInput)
        assertTrue(snapshot.pcpContext !== fresh.pcpContext)
    }

    @Test
    fun applyPipeSettingsDeepCopiesTheIncomingSnapshot()
    {
        val source = PipeSettings(
            pipeName = "source",
            provider = ProviderName.Aws,
            model = "model-b",
            promptMode = PromptMode.singlePrompt,
            systemPrompt = "system",
            userPrompt = "user",
            multimodalInput = MultimodalContent(text = "source multimodal").apply {
                metadata["jvm-data-class"] = MetadataDataClass("jvm").apply {
                    mutableBody.add("body-one")
                }
            },
            jsonInput = "{\"input\":true}",
            jsonOutput = "{\"output\":true}",
            pcpContext = PcpContext().apply {
                allowedDirectoryPaths.add("/source")
            },
            supportsNativeJson = false,
            pipeRole = com.TTT.Enums.PipeRole.Decision,
            temperature = 0.4,
            topP = 0.2,
            topK = 5,
            maxTokens = 512,
            contextWindowSize = 8192,
            contextWindow = ContextWindow().apply {
                contextElements.add("source-context")
            },
            miniContextBank = MiniBank(mutableMapOf("page" to ContextWindow().apply {
                contextElements.add("source-mini-bank")
            })),
            readFromGlobalContext = true,
            readFromPipelineContext = true,
            updatePipelineContextOnExit = true,
            autoInjectContext = false,
            systemContextInjectionPoint = SystemContextInjectionPoint.Middle,
            todoInjectionPoint = TodoInjectionPoint.BeforeUserPromptWithConverse,
            autoTruncateContext = true,
            emplaceLorebook = false,
            appendLoreBook = true,
            loreBookFillMode = true,
            loreBookFillAndSplitMode = true,
            useEntireContextForLoreSelection = true,
            useModelReasoning = true,
            modelReasoningSettingsV2 = 6000,
            modelReasoningSettingsV3 = "reasoning",
            pageKey = "",
            pageKeyList = mutableListOf("alpha", "beta"),
            contextWindowTruncation = ContextWindowSettings.TruncateBottom,
            truncateContextAsString = true,
            repetitionPenalty = 0.5,
            stopSequences = listOf("stop-one", "stop-two"),
            multiplyWindowSizeBy = 2,
            countSubWordsInFirstWord = false,
            favorWholeWords = false,
            countOnlyFirstWordFound = true,
            splitForNonWordChar = false,
            alwaysSplitIfWholeWordExists = true,
            countSubWordsIfSplit = true,
            nonWordSplitCount = 6,
            tracingEnabled = true,
            pipeId = "pipe-1",
            currentPipelineId = "pipeline-1",
            tokenBudgetSettings = TokenBudgetSettings(
                contextWindowSize = 8192,
                maxTokens = 512,
                pageWeights = mutableMapOf("alpha" to 1.0)
            )
        )

        val target = SnapshotPipe()
        target.applyPipeSettings(source)

        source.contextWindow!!.contextElements.add("source-mutated")
        source.miniContextBank!!.contextMap["page"]!!.contextElements.add("source-mutated")
        source.multimodalInput!!.text = "source mutated"
        source.pcpContext!!.allowedDirectoryPaths.add("/mutated")
        source.pageKeyList!!.add("gamma")
        source.stopSequences = source.stopSequences!! + "stop-three"
        source.tokenBudgetSettings!!.pageWeights = source.tokenBudgetSettings!!.pageWeights.orEmpty() + ("beta" to 2.0)

        val applied = target.toPipeSettings()

        assertEquals("source", applied.pipeName)
        assertEquals(ProviderName.Aws, applied.provider)
        assertEquals("model-b", applied.model)
        assertEquals(com.TTT.Enums.PipeRole.Decision, applied.pipeRole)
        assertEquals(PromptMode.singlePrompt, applied.promptMode)
        assertTrue(applied.systemPrompt!!.contains("system"))
        assertEquals("user", applied.userPrompt)
        assertEquals("source multimodal", applied.multimodalInput!!.text)
        val appliedJvmData = applied.multimodalInput!!.metadata["jvm-data-class"] as MetadataDataClass
        val sourceJvmData = source.multimodalInput!!.metadata["jvm-data-class"] as MetadataDataClass
        assertFalse(appliedJvmData === sourceJvmData)
        assertEquals(listOf("body-one"), appliedJvmData.mutableBody)
        appliedJvmData.mutableBody.add("body-two")
        assertEquals(listOf("body-one"), sourceJvmData.mutableBody)
        assertEquals("{\"input\":true}", applied.jsonInput)
        assertEquals("{\"output\":true}", applied.jsonOutput)
        assertFalse(applied.pcpContext!!.allowedDirectoryPaths.contains("/mutated"))
        assertEquals(0.4, applied.temperature)
        assertEquals(0.2, applied.topP)
        assertEquals(5, applied.topK)
        assertEquals(512, applied.maxTokens)
        assertEquals(8192, applied.tokenBudgetSettings!!.contextWindowSize)
        assertEquals(listOf("source-context"), applied.contextWindow!!.contextElements)
        assertEquals(listOf("source-mini-bank"), applied.miniContextBank!!.contextMap["page"]!!.contextElements)
        assertTrue(applied.readFromGlobalContext!!)
        assertTrue(applied.readFromPipelineContext!!)
        assertTrue(applied.updatePipelineContextOnExit!!)
        assertFalse(applied.autoInjectContext!!)
        assertEquals(SystemContextInjectionPoint.Middle, applied.systemContextInjectionPoint)
        assertEquals(TodoInjectionPoint.BeforeUserPromptWithConverse, applied.todoInjectionPoint)
        assertTrue(applied.autoTruncateContext!!)
        assertFalse(applied.emplaceLorebook!!)
        assertTrue(applied.appendLoreBook!!)
        assertTrue(applied.loreBookFillMode!!)
        assertTrue(applied.loreBookFillAndSplitMode!!)
        assertTrue(applied.useEntireContextForLoreSelection!!)
        assertTrue(applied.useModelReasoning!!)
        assertEquals(6000, applied.modelReasoningSettingsV2)
        assertEquals("reasoning", applied.modelReasoningSettingsV3)
        assertEquals<List<String>?>(listOf("alpha", "beta"), applied.pageKeyList)
        assertEquals(ContextWindowSettings.TruncateBottom, applied.contextWindowTruncation)
        assertTrue(applied.truncateContextAsString!!)
        assertEquals(0.5, applied.repetitionPenalty)
        assertEquals(listOf("stop-one", "stop-two"), applied.stopSequences)
        assertEquals(2, applied.multiplyWindowSizeBy)
        assertFalse(applied.countSubWordsInFirstWord!!)
        assertFalse(applied.favorWholeWords!!)
        assertTrue(applied.countOnlyFirstWordFound!!)
        assertFalse(applied.splitForNonWordChar!!)
        assertTrue(applied.alwaysSplitIfWholeWordExists!!)
        assertTrue(applied.countSubWordsIfSplit!!)
        assertEquals(6, applied.nonWordSplitCount)
        assertTrue(applied.tracingEnabled!!)
        assertEquals("pipe-1", applied.pipeId)
        assertEquals("pipeline-1", applied.currentPipelineId)
        assertEquals(mapOf("alpha" to 1.0), applied.tokenBudgetSettings!!.pageWeights)
        assertEquals(SystemContextInjectionPoint.Middle, applied.systemContextInjectionPoint)
        assertFalse(applied.autoInjectContext == true)

        assertTrue(applied.contextWindow !== source.contextWindow)
        assertTrue(applied.miniContextBank !== source.miniContextBank)
        assertTrue(applied.multimodalInput !== source.multimodalInput)
        assertTrue(applied.pcpContext !== source.pcpContext)
        assertTrue(applied.tokenBudgetSettings !== source.tokenBudgetSettings)
    }

    @Test
    fun nativeAbiSettingsApplicationStillDetachesEachRecursiveTarget()
    {
        val source = PipeSettings(
            contextWindow = ContextWindow().apply {
                contextElements.add("shared-source")
            },
            miniContextBank = MiniBank(mutableMapOf("page" to ContextWindow().apply {
                contextElements.add("shared-page")
            })),
            tokenBudgetSettings = TokenBudgetSettings(
                contextWindowSize = 4096,
                pageWeights = mutableMapOf("page" to 1.0)
            )
        )
        val first = SnapshotPipe()
        val second = SnapshotPipe()

        com.TTT.Native.TpipeNative.withNativeAbiSettingsApplication {
            first.applyPipeSettings(source)
            second.applyPipeSettings(source)
        }

        first.getContextWindowObject().contextElements.add("first-only")
        first.getMiniContextBankObject().contextMap["page"]!!.contextElements.add("first-page-only")
        first.setTokenBudget(
            TokenBudgetSettings(
                contextWindowSize = 8192,
                pageWeights = mutableMapOf("first" to 2.0)
            )
        )

        assertFalse(second.getContextWindowObject().contextElements.contains("first-only"))
        assertFalse(second.getMiniContextBankObject().contextMap["page"]!!.contextElements.contains("first-page-only"))
        assertEquals(4096, second.toPipeSettings().tokenBudgetSettings!!.contextWindowSize)
        assertEquals(mapOf("page" to 1.0), second.toPipeSettings().tokenBudgetSettings!!.pageWeights)
    }

    @Test
    fun nativeAbiSettingsApplicationPreservesBinaryEncoderBehavior()
    {
        val encoder = object : Dictionary.BpeEncoder
        {
            override fun encode(text: String): IntArray = IntArray(text.length)
        }
        val source = PipeSettings(
            tokenBudgetSettings = TokenBudgetSettings(
                truncationSettings = TruncationSettings(
                    binaryEncoder = encoder,
                    binaryEncoderThresholdBytes = 1
                )
            )
        )
        val target = SnapshotPipe()

        com.TTT.Native.TpipeNative.withNativeAbiSettingsApplication {
            target.applyPipeSettings(source)
        }

        assertSame(encoder, target.getTruncationSettings().binaryEncoder)
        assertEquals(1, target.getTruncationSettings().binaryEncoderThresholdBytes)
    }

    @Test
    fun nativeAbiSettingsApplicationPreservesTransientAndBodyState()
    {
        val sourceBinary = byteArrayOf(1, 2, 3)
        val sourceContext = ContextWindow(isInitialized = true).apply {
            contextElements.add("context")
            metaData["marker"] = mutableListOf("one")
            converseHistory.add(
                ConverseData(
                    role = ConverseRole.user,
                    content = MultimodalContent(text = "history-content").apply {
                        modelReasoning = "history-reasoning"
                        skipReasoning()
                        metadata["history-marker"] = mutableListOf("history-one")
                    }
                ).apply { setUUID() }
            )
        }
        val sourceContent = MultimodalContent(text = "content").apply {
            addBinary(sourceBinary, "application/octet-stream")
            skipToNextPipe()
            skipReasoning()
            terminateAndPassPipeline()
            metadata["marker"] = mutableListOf("content-one")
            metadata["directive"] = DistributionGridDirective(
                targetNodeId = "node-a",
                alternatePeerIds = mutableListOf("peer-a"),
            )
            metadata["history-object"] = sourceContext.converseHistory
            metadata["data-class"] = MetadataDataClass("data-class").apply {
                mutableBody.add("body-one")
            }
            @Suppress("UNCHECKED_CAST")
            (metadata as MutableMap<Any, Any?>)["nullable-marker"] = null
        }
        val sourcePcp = PcpContext(cinit = true).apply {
            pythonOptions.pythonPath = "/python"
            javascriptOptions.nodePath = "/node"
            forbiddenDirectoryPaths.add("/forbidden")
            enableSessionAccessControl = true
        }
        val source = PipeSettings(
            contextWindow = sourceContext,
            multimodalInput = sourceContent,
            pcpContext = sourcePcp
        )
        val target = SnapshotPipe()

        com.TTT.Native.TpipeNative.withNativeAbiSettingsApplication {
            target.applyPipeSettings(source)
        }

        val applied = target.toPipeSettings()
        val appliedContext = applied.contextWindow!!
        val appliedContent = applied.multimodalInput!!
        val appliedPcp = applied.pcpContext!!

        assertTrue(appliedContext.isInitialized)
        assertEquals(listOf("one"), appliedContext.metaData["marker"])
        assertFalse(appliedContext.metaData === sourceContext.metaData)
        val appliedHistoryContent = appliedContext.converseHistory.history.single().content
        val sourceHistoryContent = sourceContext.converseHistory.history.single().content
        assertFalse(appliedHistoryContent === sourceHistoryContent)
        assertEquals("history-reasoning", appliedHistoryContent.modelReasoning)
        assertTrue(appliedHistoryContent.skipReasoningPipe)
        assertEquals(listOf("history-one"), appliedHistoryContent.metadata["history-marker"])
        assertFalse(appliedHistoryContent.metadata === sourceHistoryContent.metadata)
        (appliedHistoryContent.metadata["history-marker"] as MutableList<String>).add("history-two")
        assertEquals(listOf("history-one"), sourceHistoryContent.metadata["history-marker"])
        assertEquals("skip-to-next-pipe", appliedContent.getJumpToPipe())
        val appliedBinary = appliedContent.binaryContent.single() as BinaryContent.Bytes
        assertSame(sourceBinary, appliedBinary.data)
        assertTrue(appliedContent.skipReasoningPipe)
        assertTrue(appliedContent.passPipeline)
        assertEquals(listOf("content-one"), appliedContent.metadata["marker"])
        assertTrue(appliedContent.metadata.containsKey("nullable-marker"))
        assertEquals(null, appliedContent.metadata["nullable-marker"])
        assertFalse(appliedContent.metadata === sourceContent.metadata)
        val appliedHistory = appliedContent.metadata["history-object"] as ConverseHistory
        val sourceHistory = sourceContent.metadata["history-object"] as ConverseHistory
        assertFalse(appliedHistory === sourceHistory)
        assertFalse(appliedHistory.history.single().content === sourceHistory.history.single().content)
        assertEquals("history-reasoning", appliedHistory.history.single().content.modelReasoning)
        (appliedHistory.history.single().content.metadata["history-marker"] as MutableList<String>)
            .add("history-three")
        assertEquals(listOf("history-one"), sourceHistory.history.single().content.metadata["history-marker"])
        val appliedDataClass = appliedContent.metadata["data-class"] as MetadataDataClass
        val sourceDataClass = sourceContent.metadata["data-class"] as MetadataDataClass
        assertFalse(appliedDataClass === sourceDataClass)
        assertEquals(listOf("body-one"), appliedDataClass.mutableBody)
        appliedDataClass.mutableBody.add("body-two")
        assertEquals(listOf("body-one"), sourceDataClass.mutableBody)
        val appliedDirective = appliedContent.metadata["directive"] as DistributionGridDirective
        val sourceDirective = sourceContent.metadata["directive"] as DistributionGridDirective
        assertFalse(appliedDirective === sourceDirective)
        appliedDirective.alternatePeerIds.add("peer-b")
        assertEquals(listOf("peer-a"), sourceDirective.alternatePeerIds)
        assertEquals("/python", appliedPcp.pythonOptions.pythonPath)
        assertEquals("/node", appliedPcp.javascriptOptions.nodePath)
        assertEquals(listOf("/forbidden"), appliedPcp.forbiddenDirectoryPaths)
        assertTrue(appliedPcp.enableSessionAccessControl)
        assertTrue(appliedPcp.cinit)
    }

    @Test
    fun applyPartialPipeSettingsDoesNotOverwriteExistingValues()
    {
        val pipe = SnapshotPipe().apply {
            setPipeName("original-name")
            setTemperature(0.7)
            setMaxTokens(1000)
            enableTracing()
            setTokenBudget(TokenBudgetSettings(contextWindowSize = 4000))
        }

        // 1. Create a partial settings object with only temperature set
        val partialSettings = PipeSettings(
            temperature = 0.3
        )

        pipe.applyPipeSettings(partialSettings)

        // Assert updated value
        assertEquals(0.3, pipe.toPipeSettings().temperature)

        // Assert retained values
        val currentSettings = pipe.toPipeSettings()
        assertEquals("original-name", currentSettings.pipeName)
        assertEquals(1000, currentSettings.maxTokens)
        assertTrue(currentSettings.tracingEnabled!!)
        assertEquals(4000, currentSettings.tokenBudgetSettings!!.contextWindowSize)

        // 2. Verify special cases: tracingEnabled is null in settings
        val settingsWithNullTracing = PipeSettings(maxTokens = 2000) // tracingEnabled is null
        pipe.applyPipeSettings(settingsWithNullTracing)
        assertEquals(2000, pipe.toPipeSettings().maxTokens)
        assertTrue(pipe.toPipeSettings().tracingEnabled!!, "Tracing should remain enabled when settings.tracingEnabled is null")

        // 3. Verify special cases: tokenBudgetSettings is null in settings
        val settingsWithNullBudget = PipeSettings(pipeName = "new-name") // tokenBudgetSettings is null
        pipe.applyPipeSettings(settingsWithNullBudget)
        assertEquals("new-name", pipe.toPipeSettings().pipeName)
        assertEquals(4000, pipe.toPipeSettings().tokenBudgetSettings!!.contextWindowSize, "Token budget should be preserved when settings.tokenBudgetSettings is null")
    }
}
