package Defaults

import com.TTT.Pipe.TokenBudgetSettings
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertEquals
import com.TTT.Pipeline.Pipeline
import bedrockPipe.BedrockMultimodalPipe
import genericOpenAIPipe.GenericOpenAIPipe

/**
 * Basic tests for ManifoldDefaults functionality
 */
class ManifoldDefaultsTest 
{
    @Test
    fun `getAvailableProviders returns list`() 
    {
        val providers = ManifoldDefaults.getAvailableProviders()
        assertTrue(providers is List<String>)
    }
    
    @Test
    fun `isProviderAvailable handles unknown provider`() 
    {
        val result = ManifoldDefaults.isProviderAvailable("unknown")
        assertFalse(result)
    }
    
    @Test
    fun `BedrockConfiguration validates correctly`() 
    {
        val validConfig = BedrockConfiguration(
            region = "us-east-1",
            model = "claude-3-sonnet"
        )
        assertTrue(validConfig.validate())
        
        val invalidConfig = BedrockConfiguration(
            region = "",
            model = "claude-3-sonnet"
        )
        assertFalse(invalidConfig.validate())
    }
    
    @Test
    fun `OllamaConfiguration validates correctly`() 
    {
        val validConfig = OllamaConfiguration(
            model = "llama3.1:8b"
        )
        assertTrue(validConfig.validate())
        
        val invalidConfig = OllamaConfiguration(
            model = ""
        )
        assertFalse(invalidConfig.validate())
    }

    @Test
    fun `Codex defaults validate and create GenericOpenAI Responses pipes`()
    {
        val configuration = CodexConfiguration(model = "gpt-5-codex", pipeCount = 2)
        assertTrue(configuration.validate())

        val manifold = ManifoldDefaults.withCodex(configuration)

        assertEquals(2, manifold.getManagerPipeline().getPipes().size)
        assertTrue(manifold.getManagerPipeline().getPipes().all { it is GenericOpenAIPipe })
        assertEquals(
            "entry pipe",
            ManifoldDefaults.buildDefaultManagerPipeline(configuration).getPipes()[0].pipeName
        )
    }

    @Test
    fun `assignManagerPipelineDefaults returns configured pipeline without replacing it`()
    {
        val pipeline = Pipeline().apply {
            add(BedrockMultimodalPipe())
            add(BedrockMultimodalPipe())
        }

        val configured = ManifoldDefaults.assignManagerPipelineDefaults(pipeline)

        // Should return the same instance we passed in and keep both pipes
        assertSame(pipeline, configured)
        assertEquals(2, configured.getPipes().size)
        assertEquals("entry pipe", configured.getPipes()[0].pipeName)
        assertEquals("Agent caller pipe", configured.getPipes()[1].pipeName)
    }

    @Test
    fun `assignManagerPipelineDefaults applies manager token budget when provided`()
    {
        val pipeline = Pipeline().apply {
            add(BedrockMultimodalPipe())
            add(BedrockMultimodalPipe())
        }
        val memoryConfiguration = ManifoldMemoryConfiguration(
            managerTokenBudget = TokenBudgetSettings(
                contextWindowSize = 8192,
                userPromptSize = 2048,
                maxTokens = 512
            )
        )

        val configured = ManifoldDefaults.assignManagerPipelineDefaults(pipeline, memoryConfiguration)

        assertEquals(8192, configured.getPipes()[0].copyTokenBudgetSettings()!!.contextWindowSize)
        assertEquals(8192, configured.getPipes()[1].copyTokenBudgetSettings()!!.contextWindowSize)
    }

    @Test
    fun `withBedrock applies manifold memory configuration to returned manifold`()
    {
        val configuration = BedrockConfiguration(
            region = "us-east-1",
            model = "claude-3-sonnet",
            manifoldMemory = ManifoldMemoryConfiguration(
                managerTokenBudget = TokenBudgetSettings(
                    contextWindowSize = 6144,
                    userPromptSize = 1536,
                    maxTokens = 256
                )
            )
        )

        val manifold = ManifoldDefaults.withBedrock(configuration)

        assertTrue(manifold.isManagerBudgetControlEnabled())
        assertEquals(6144, manifold.getManagerPipeline().getPipes()[0].copyTokenBudgetSettings()!!.contextWindowSize)
        assertEquals(1536, manifold.getManagerTokenBudget()!!.userPromptSize)
    }
}
