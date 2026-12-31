package com.TTT.Pipeline

import com.TTT.Pipe.MultimodalContent
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PumpStationFailurePolicyParityTest
{
    @Test
    fun serializationDescriptorIncludesRejectedOutputPolicies()
    {
        val descriptor = PumpStationFailurePolicy.serializer().descriptor

        assertEquals(
            listOf(
                "repairInvalidDispatchJson",
                "maxDispatchRepairAttempts",
                "stashOversizedOutputs",
                "callInterventionOnPathFailure",
                "stopHarnessOnInvalidPathRequest",
                "requirePathSelectionRationale",
                "retainRejectedDispatchOutputInTurnHistory",
                "includeRejectedDispatchOutputInRepairPrompt",
                "normalizePathInputParameters",
                "allowFuzzySuffixParamMatch"
            ),
            (0 until descriptor.elementsCount).map(descriptor::getElementName)
        )
    }

    @Test
    fun serializationRoundTripsControlsAndDefaultsLegacyPayloads()
    {
        val policy = PumpStationFailurePolicy(
            retainRejectedDispatchOutputInTurnHistory = false,
            includeRejectedDispatchOutputInRepairPrompt = false
        )
        val encoded = Json.encodeToString(PumpStationFailurePolicy.serializer(), policy)
        val decoded = Json.decodeFromString(PumpStationFailurePolicy.serializer(), encoded)
        assertFalse(decoded.retainRejectedDispatchOutputInTurnHistory)
        assertFalse(decoded.includeRejectedDispatchOutputInRepairPrompt)

        val legacy = Json.decodeFromString(
            PumpStationFailurePolicy.serializer(),
            """{"repairInvalidDispatchJson":false}"""
        )
        assertFalse(legacy.repairInvalidDispatchJson)
        assertTrue(legacy.retainRejectedDispatchOutputInTurnHistory)
        assertTrue(legacy.includeRejectedDispatchOutputInRepairPrompt)
        assertTrue(legacy.normalizePathInputParameters)
        assertFalse(legacy.allowFuzzySuffixParamMatch)
    }

    @Test
    fun originalJvmConstructorAndDataClassCopyDescriptorsRemainCallable()
    {
        val type = PumpStationFailurePolicy::class.java
        val oldArgumentTypes = arrayOf(
            java.lang.Boolean.TYPE,
            Integer.TYPE,
            java.lang.Boolean.TYPE,
            java.lang.Boolean.TYPE,
            java.lang.Boolean.TYPE,
            java.lang.Boolean.TYPE
        )

        val legacyConstructor = type.getDeclaredConstructor(*oldArgumentTypes)
        val legacyPolicy = legacyConstructor.newInstance(true, 3, true, true, false, false)
            as PumpStationFailurePolicy
        assertTrue(legacyPolicy.retainRejectedDispatchOutputInTurnHistory)
        assertTrue(legacyPolicy.includeRejectedDispatchOutputInRepairPrompt)

        val constructorWithDefaults = type.declaredConstructors.single {
            it.parameterCount == oldArgumentTypes.size + 2 &&
                it.parameterTypes.last().name == "kotlin.jvm.internal.DefaultConstructorMarker"
        }

        val constructorArguments = arrayOfNulls<Any?>(constructorWithDefaults.parameterCount)
        constructorArguments[0] = false
        constructorArguments[1] = 0
        constructorArguments[2] = false
        constructorArguments[3] = false
        constructorArguments[4] = false
        constructorArguments[5] = false
        constructorArguments[oldArgumentTypes.size] = (1 shl oldArgumentTypes.size) - 1
        val defaultConstructed = constructorWithDefaults.newInstance(*constructorArguments)
            as PumpStationFailurePolicy
        assertTrue(defaultConstructed.retainRejectedDispatchOutputInTurnHistory)
        assertTrue(defaultConstructed.includeRejectedDispatchOutputInRepairPrompt)

        val source = PumpStationFailurePolicy(
            maxDispatchRepairAttempts = 7,
            retainRejectedDispatchOutputInTurnHistory = false,
            includeRejectedDispatchOutputInRepairPrompt = false
        )
        val legacyCopy = type.declaredMethods.single {
            it.name == "copy" && it.parameterCount == oldArgumentTypes.size
        }

        val copied = legacyCopy.invoke(source, true, 4, true, true, false, false)
            as PumpStationFailurePolicy
        assertEquals(4, copied.maxDispatchRepairAttempts)
        assertFalse(copied.retainRejectedDispatchOutputInTurnHistory)
        assertFalse(copied.includeRejectedDispatchOutputInRepairPrompt)

        val legacyCopyDefault = type.declaredMethods.single {
            it.name == "copy\$default" && it.parameterCount == oldArgumentTypes.size + 3
        }

        val copyArguments = arrayOfNulls<Any?>(legacyCopyDefault.parameterCount)
        copyArguments[0] = source
        copyArguments[1] = false
        copyArguments[2] = 4
        copyArguments[3] = false
        copyArguments[4] = false
        copyArguments[5] = false
        copyArguments[6] = false
        copyArguments[7] = ((1 shl oldArgumentTypes.size) - 1) xor (1 shl 1)
        val defaultCopied = legacyCopyDefault.invoke(null, *copyArguments) as PumpStationFailurePolicy
        assertEquals(4, defaultCopied.maxDispatchRepairAttempts)
        assertFalse(defaultCopied.retainRejectedDispatchOutputInTurnHistory)
        assertFalse(defaultCopied.includeRejectedDispatchOutputInRepairPrompt)
    }

    @Test
    fun defaultsSettersPolicyCopyAndDslExposeBothVisibilityControls()
    {
        val station = PumpStation()
        assertTrue(station.failurePolicy.retainRejectedDispatchOutputInTurnHistory)
        assertTrue(station.failurePolicy.includeRejectedDispatchOutputInRepairPrompt)

        station
            .setRetainRejectedDispatchOutputInTurnHistory(false)
            .setIncludeRejectedDispatchOutputInRepairPrompt(false)
        assertFalse(station.getRetainRejectedDispatchOutputInTurnHistory())
        assertFalse(station.getIncludeRejectedDispatchOutputInRepairPrompt())

        station.setFailurePolicy(
            PumpStationFailurePolicy(
                retainRejectedDispatchOutputInTurnHistory = true,
                includeRejectedDispatchOutputInRepairPrompt = false
            )
        )
        assertTrue(station.getRetainRejectedDispatchOutputInTurnHistory())
        assertFalse(station.getIncludeRejectedDispatchOutputInRepairPrompt())

        val dslStation = pumpStation("rejected-output-dsl") {
            dispatchAgent = Pipeline()
            retainRejectedDispatchOutputInTurnHistory = false
            includeRejectedDispatchOutputInRepairPrompt = false
            path("noop") {
                setExecutionFunction { _, _, _, _ -> MultimodalContent(text = "ok") }
            }
        }

        assertFalse(dslStation.getRetainRejectedDispatchOutputInTurnHistory())
        assertFalse(dslStation.getIncludeRejectedDispatchOutputInRepairPrompt())
    }

    @Test
    fun fuzzySuffixToggleDefaultsFalseAndIsConfigurableViaSetterPolicyAndDsl()
    {
        val station = PumpStation()
        assertFalse(station.failurePolicy.allowFuzzySuffixParamMatch)
        assertFalse(station.getAllowFuzzySuffixParamMatch())

        station.setAllowFuzzySuffixParamMatch(true)
        assertTrue(station.getAllowFuzzySuffixParamMatch())

        station.setFailurePolicy(PumpStationFailurePolicy(allowFuzzySuffixParamMatch = false))
        assertFalse(station.getAllowFuzzySuffixParamMatch())

        val dslStation = pumpStation("fuzzy-suffix-dsl") {
            dispatchAgent = Pipeline()
            allowFuzzySuffixParamMatch = true
            path("noop") {
                setExecutionFunction { _, _, _, _ -> MultimodalContent(text = "ok") }
            }
        }
        assertTrue(dslStation.getAllowFuzzySuffixParamMatch())

        // Verify 9-argument JVM compatibility bridge still works and defaults allowFuzzySuffixParamMatch = false.
        val ctor9 = PumpStationFailurePolicy::class.java.getDeclaredConstructor(
            java.lang.Boolean.TYPE,
            Integer.TYPE,
            java.lang.Boolean.TYPE,
            java.lang.Boolean.TYPE,
            java.lang.Boolean.TYPE,
            java.lang.Boolean.TYPE,
            java.lang.Boolean.TYPE,
            java.lang.Boolean.TYPE,
            java.lang.Boolean.TYPE
        )
        val bridged = ctor9.newInstance(true, 1, true, true, false, true, true, true, true)
            as PumpStationFailurePolicy
        assertTrue(bridged.normalizePathInputParameters)
        assertFalse(bridged.allowFuzzySuffixParamMatch)
    }

    @Test
    fun repairPromptVisibilityIsIndependentAndKeepsCorrectionInstructions()
    {
        val secret = "MALFORMED_DISPATCH_SECRET"
        val station = PumpStation()
        val badOutput = MultimodalContent(text = secret)
        assertTrue(station.buildRepairPrompt(badOutput).text.contains(secret))
        assertTrue(station.buildMultiPathRepairPrompt(badOutput).text.contains(secret))

        station.setIncludeRejectedDispatchOutputInRepairPrompt(false)
        val singlePrompt = station.buildRepairPrompt(badOutput).text
        val multiPrompt = station.buildMultiPathRepairPrompt(badOutput).text
        assertFalse(singlePrompt.contains(secret))
        assertFalse(multiPrompt.contains(secret))
        assertTrue(singlePrompt.contains("Previous output omitted by PumpStationFailurePolicy."))
        assertTrue(multiPrompt.contains("Previous output omitted by PumpStationFailurePolicy."))
        assertTrue(singlePrompt.contains("PathRequest JSON"))
        assertTrue(multiPrompt.contains("PathRequestList JSON"))
        assertTrue(singlePrompt.contains("pathName"))
        assertTrue(multiPrompt.contains("paths"))
    }

    @Test
    fun rejectedOutputPolicyDoesNotRemoveRawDispatchResultFromEvents()
    {
        val secret = "MALFORMED_DISPATCH_SECRET"
        val station = buildTestStation().setRetainRejectedDispatchOutputInTurnHistory(false)
        val dispatchPipe = ScriptedTestPipe(response = secret)
        station.setDispatchAgent(Pipeline().apply { add(dispatchPipe) })
        station.addPath(testPath("foo"))
        station.failurePolicy.repairInvalidDispatchJson = false

        var completed: DispatchCompleted? = null
        station.setEventObserver { event -> if(event is DispatchCompleted) completed = event }
        runBlocking { assertEquals(null, station.runDispatchPhase()) }

        assertFalse(station.turnHistory.history.any { it.content.text.contains(secret) })
        assertNotNull(completed)
        assertEquals(secret, completed!!.result!!.text)
    }

    @Test
    fun rejectedRawOutputIsOmittedFromAgentFacingRecoveryNotices()
    {
        val secret = "MALFORMED_DISPATCH_SECRET"
        val station = PumpStation().setRetainRejectedDispatchOutputInTurnHistory(false)
        val invalidRequest = station.buildInvalidPathRequestMessage(
            mapOf("output" to secret, "availablePaths" to listOf("foo"))
        )
        val invalidSchema = station.buildPathSchemaFallbackMessage(
            mapOf("pathName" to "foo", "output" to secret)
        )

        assertFalse(invalidRequest.contains(secret))
        assertFalse(invalidSchema.contains(secret))
        assertTrue(invalidRequest.contains("omitted from this agent-facing notice"))
        assertTrue(invalidSchema.contains("omitted from this agent-facing notice"))
    }
}
