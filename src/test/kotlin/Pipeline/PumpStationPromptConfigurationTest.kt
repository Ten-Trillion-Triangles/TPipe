package com.TTT.Pipeline

import com.TTT.Context.ConverseData
import com.TTT.Context.ConverseRole
import com.TTT.Enums.PumpStationGoalHistorySource
import com.TTT.Enums.PumpStationHistoryTransport
import com.TTT.Enums.PumpStationLatestContentPosition
import com.TTT.Pipe.MultimodalContent
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/** Regression coverage for the committed-main latest-output prompt contract. */
class PumpStationPromptConfigurationTest
{
    /** The selected-main enum and all three public setters remain accessible. */
    @Test
    fun selectedMainLatestContentConfigurationIsPublic()
    {
        val positionType = runCatching {
            Class.forName("com.TTT.Enums.PumpStationLatestContentPosition")
        }.getOrNull()

        assertNotNull(positionType, "latest-content position enum must be part of the public API")
        assertEquals(
            listOf("Prefix", "BeforeHistory", "AfterHistory", "Suffix"),
            positionType.enumConstants.map { it.toString() }
        )

        val positionSetter = PumpStation::class.java.methods.singleOrNull {
            it.name == "setLatestContentPosition" &&
                it.parameterTypes.contentEquals(arrayOf(positionType))
        }
        val injectionSetter = PumpStation::class.java.methods.singleOrNull {
            it.name == "setLatestContentInjectionEnabled" &&
                it.parameterTypes.contentEquals(arrayOf(Boolean::class.javaPrimitiveType))
        }
        val deduplicationSetter = PumpStation::class.java.methods.singleOrNull {
            it.name == "setDeduplicateLatestContentAgainstHistory" &&
                it.parameterTypes.contentEquals(arrayOf(Boolean::class.javaPrimitiveType))
        }

        assertNotNull(positionSetter, "latest-content placement setter must remain public")
        assertNotNull(injectionSetter, "latest-content injection setter must remain public")
        assertNotNull(deduplicationSetter, "latest-content deduplication setter must remain public")
    }

    /** Latest output is appended after history by default. */
    @Test
    fun latestContentDefaultsToSuffix()
    {
        val station = PumpStation()
        addHistory(station, "HistoryBoundary")
        station.taskState.latestContent = MultimodalContent(text = "LatestSuffixCanary")

        val content = station.buildDispatchContent()

        assertTrue(content.text.indexOf("HistoryBoundary") < content.text.indexOf("LatestSuffixCanary"))
        assertTrue(content.text.endsWith("[/LATEST PRIOR AGENT OUTPUT]"))
        assertEquals(PumpStationLatestContentPosition.Suffix, station.latestContentPositionInternal)
        assertTrue(station.deduplicateLatestContentAgainstHistoryInternal)
        assertTrue(station.latestContentInjectionEnabledInternal)
    }

    /** Every public placement option positions the block relative to history. */
    @Test
    fun latestContentSupportsAllConfiguredPositions()
    {
        for(position in PumpStationLatestContentPosition.entries)
        {
            val station = PumpStation().setLatestContentPosition(position)
            addHistory(station, "HISTORY_$position")
            station.taskState.latestContent = MultimodalContent(text = "LATEST_$position")

            val content = station.buildDispatchContent()
            val latestIndex = content.text.indexOf("[LATEST PRIOR AGENT OUTPUT]")
            val historyIndex = content.text.indexOf("[CONVERSATION HISTORY]")

            assertTrue(latestIndex >= 0, "latest block missing for $position")
            assertTrue(historyIndex >= 0, "history block missing for $position")
            when(position)
            {
                PumpStationLatestContentPosition.Prefix -> assertTrue(content.text.startsWith("[LATEST PRIOR AGENT OUTPUT]"))
                PumpStationLatestContentPosition.BeforeHistory -> assertTrue(latestIndex < historyIndex)
                PumpStationLatestContentPosition.AfterHistory ->
                {
                    val historyEndIndex = content.text.indexOf("[/CONVERSATION HISTORY]")
                    assertTrue(latestIndex > historyEndIndex)
                }
                PumpStationLatestContentPosition.Suffix ->
                    assertTrue(content.text.endsWith("[/LATEST PRIOR AGENT OUTPUT]"))
            }
        }
    }

    /** Exact duplicates are suppressed by default and retained when configured. */
    @Test
    fun exactHistoryDuplicatesAreSuppressedByDefaultAndCanBePreserved()
    {
        val defaultStation = PumpStation()
        addHistory(defaultStation, "DuplicateCanary")
        defaultStation.taskState.latestContent = MultimodalContent(text = "DuplicateCanary")

        val defaultText = defaultStation.buildDispatchContent().text
        assertEquals(1, defaultText.windowed("DuplicateCanary".length).count { it == "DuplicateCanary" })

        val configuredStation = PumpStation().setDeduplicateLatestContentAgainstHistory(false)
        addHistory(configuredStation, "DuplicateCanary")
        configuredStation.taskState.latestContent = MultimodalContent(text = "DuplicateCanary")

        val configuredText = configuredStation.buildDispatchContent().text
        assertEquals(2, configuredText.windowed("DuplicateCanary".length).count { it == "DuplicateCanary" })
    }

    /** Injection can be disabled, and blank output is never added. */
    @Test
    fun latestOutputInjectionCanBeDisabledAndBlankOutputIsSkipped()
    {
        val disabledStation = PumpStation().setLatestContentInjectionEnabled(false)
        disabledStation.taskState.latestContent = MultimodalContent(text = "DisabledLatestCanary")
        assertFalse(disabledStation.buildDispatchContent().text.contains("DisabledLatestCanary"))

        val blankStation = PumpStation()
        blankStation.taskState.latestContent = MultimodalContent(text = "  \n ")
        assertFalse(blankStation.buildDispatchContent().text.contains("[LATEST PRIOR AGENT OUTPUT]"))
    }

    /** The fluent setters return the same PumpStation instance. */
    @Test
    fun latestContentSettersRemainFluent()
    {
        val station = PumpStation()

        assertSame(station, station.setLatestContentInjectionEnabled(false))
        assertSame(station, station.setLatestContentPosition(PumpStationLatestContentPosition.Prefix))
        assertSame(station, station.setDeduplicateLatestContentAgainstHistory(false))
        assertSame(station, station.setHistoryTransport(PumpStationHistoryTransport.ContextOnly))
        assertSame(station, station.setGoalHistorySource(PumpStationGoalHistorySource.Full))
    }

    /** The public prompt DSL carries all configured values into its builder. */
    @Test
    fun promptConfigurationBlockExposesAndAppliesAllSettings()
    {
        val blockType = PromptConfigurationBlock::class.java
        val builder = PumpStationBuilder<PumpStationStage.Initial>("prompt-config-test")
        assertTrue(blockType.methods.any { it.name == "setHistoryTransport" })
        assertTrue(builder.javaClass.methods.any { it.name == "promptConfiguration" })

        builder.promptConfiguration {
            historyTransport = PumpStationHistoryTransport.ContextOnly
            goalHistorySource = PumpStationGoalHistorySource.Full
            latestContentInjectionEnabled = false
            latestContentPosition = PumpStationLatestContentPosition.BeforeHistory
            deduplicateLatestContentAgainstHistory = false
        }

        val configuredBuilder = builder.resolveActiveBuilder()
        assertEquals(PumpStationHistoryTransport.ContextOnly, configuredBuilder.historyTransport)
        assertEquals(PumpStationGoalHistorySource.Full, configuredBuilder.goalHistorySource)
        assertEquals(false, configuredBuilder.latestContentInjectionEnabled)
        assertEquals(PumpStationLatestContentPosition.BeforeHistory, configuredBuilder.latestContentPosition)
        assertEquals(false, configuredBuilder.deduplicateLatestContentAgainstHistory)
    }

    /** New policy defaults follow the selected committed-main contract. */
    @Test
    fun historyTransportAndGoalHistoryDefaultToTextOnlyAndCurated()
    {
        val station = PumpStation()
        addHistory(station, "DEFAULT_TRANSPORT_HISTORY")

        val content = station.buildTurnContent()

        assertEquals(PumpStationHistoryTransport.TextOnly, station.historyTransportInternal)
        assertEquals(PumpStationGoalHistorySource.Curated, station.getGoalHistorySource())
        assertTrue(content.text.contains("DEFAULT_TRANSPORT_HISTORY"))
        assertTrue(content.context.converseHistory.history.isEmpty())
    }

    /** Adding explicit history overloads retains the prior no-argument JVM helper descriptors. */
    @Test
    fun promptHelpersRetainNoArgumentJvmDescriptors()
    {
        val methods = Class.forName("com.TTT.Pipeline.PumpStationHelpersKt").methods
        for(name in listOf("buildTurnContent", "buildUserMessageForTurn", "buildGoalContent"))
        {
            assertTrue(methods.any { it.name == name && it.parameterCount == 1 }, "$name() JVM descriptor must remain")
            assertTrue(methods.any { it.name == name && it.parameterCount == 2 }, "$name(history) overload must be exported")
        }
    }

    /** TextOnly, ContextOnly, and TextAndContext independently control both history channels. */
    @Test
    fun historyTransportSelectsTextAndStructuredContextIndependently()
    {
        val cases = listOf(
            Triple(PumpStationHistoryTransport.TextOnly, true, false),
            Triple(PumpStationHistoryTransport.ContextOnly, false, true),
            Triple(PumpStationHistoryTransport.TextAndContext, true, true)
        )

        for((transport, inText, inContext) in cases)
        {
            val station = PumpStation()
            station.setHistoryTransport(transport)
            addHistory(station, "HISTORY_${transport.name}")

            val content = station.buildTurnContent()

            assertEquals(inText, content.text.contains("HISTORY_${transport.name}"), "$transport text history")
            assertEquals(
                if(inContext) listOf("HISTORY_${transport.name}") else emptyList(),
                content.context.converseHistory.history.map { it.content.text },
                "$transport structured history"
            )
        }
    }

    /** Goal validation can receive curated or full retained history, while explicit overrides survive. */
    @Test
    fun goalHistorySourceSelectsCuratedOrFullHistory()
    {
        val station = PumpStation()
        addHistory(station, "CURATED_GOAL_HISTORY")
        addHistory(station.rawTurnHistory, "RAW_GOAL_HISTORY")
        station.setHistoryTransport(PumpStationHistoryTransport.ContextOnly)

        station.setGoalHistorySource(PumpStationGoalHistorySource.Curated)
        assertEquals(listOf("CURATED_GOAL_HISTORY"), station.buildGoalContent().context.converseHistory.history.map { it.content.text })

        station.setGoalHistorySource(PumpStationGoalHistorySource.Full)
        assertEquals(listOf("RAW_GOAL_HISTORY"), station.buildGoalContent().context.converseHistory.history.map { it.content.text })

        station.setGoalHistorySource(PumpStationGoalHistorySource.Curated)
        assertEquals(
            listOf("RAW_GOAL_HISTORY"),
            station.buildGoalContent(station.rawTurnHistory).context.converseHistory.history.map { it.content.text }
        )
    }

    private fun addHistory(station: PumpStation, text: String)
    {
        addHistory(station.turnHistory, text)
    }

    private fun addHistory(history: com.TTT.Context.ConverseHistory, text: String)
    {
        history.add(
            ConverseData(
                role = ConverseRole.agent,
                content = MultimodalContent(text = text)
            )
        )
    }

}
