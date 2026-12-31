package com.TTT.Pipeline

import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.Pipe
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PumpStationHealthPromptTest
{
    private class StubPromptPipe : Pipe()
    {
        override fun truncateModuleContext(): Pipe = this
        override suspend fun generateText(promptInjector: String): String = promptInjector
        override suspend fun generateContent(content: MultimodalContent): MultimodalContent = content
    }

    @Test
    fun `DEFAULT_HEALTH_PROMPT documents HealthReport fields and valid HealthStatus values`()
    {
        assertTrue(DEFAULT_HEALTH_PROMPT.contains("Healthy"))
        assertTrue(DEFAULT_HEALTH_PROMPT.contains("Degraded"))
        assertTrue(DEFAULT_HEALTH_PROMPT.contains("Critical"))
        assertTrue(DEFAULT_HEALTH_PROMPT.contains("Unknown"))
        assertTrue(DEFAULT_HEALTH_PROMPT.contains("warnings"))
        assertTrue(DEFAULT_HEALTH_PROMPT.contains("suggestions"))
        assertTrue(DEFAULT_HEALTH_PROMPT.contains("terminateHarness"))
    }

    @Test
    fun `refreshPipelinesPrompts applies health and lorebook prompts`()
    {
        val healthPipe = StubPromptPipe()
        val lorebookPipe = StubPromptPipe()
        val station = buildTestStation().apply {
            setHealthAgent(Pipeline().apply { add(healthPipe) })
            setLorebookAgent(Pipeline().apply { add(lorebookPipe) })
        }

        station.refreshPipelinesPrompts()

        val healthPrompt = healthPipe.toPipeSettings().systemPrompt.orEmpty()
        val lorebookPrompt = lorebookPipe.toPipeSettings().systemPrompt.orEmpty()
        assertTrue(healthPrompt.contains("HealthReport"), "Expected health prompt, got: $healthPrompt")
        assertTrue(lorebookPrompt.contains("LorebookAgentOutput"), "Expected lorebook prompt, got: $lorebookPrompt")
    }

    @Test
    fun `parseHealthReport handles markdown code fences and lowercase status`()
    {
        val station = PumpStation()
        val fenced = MultimodalContent(
            text = """
                ```json
                {
                  "status": "healthy",
                  "warnings": ["minor lag"],
                  "suggestions": ["keep going"],
                  "terminateHarness": false
                }
                ```
            """.trimIndent()
        )

        val report = station.parseHealthReport(fenced)
        assertEquals(HealthStatus.Healthy, report.status)
        assertEquals(listOf("minor lag"), report.warnings)
        assertEquals(listOf("keep going"), report.suggestions)
    }
}
