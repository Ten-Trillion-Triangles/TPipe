package Pipe

import com.TTT.Pipe.Pipe
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class PipeReasoningExtensionTest
{
    @Test
    fun reasoningHelpersRemainOverridableForJvmExtensions()
    {
        val pipe = ReasoningOverridePipe()

        assertSame(pipe, pipe.setReasoning())
        assertSame(pipe, pipe.setReasoning(128))
        assertSame(pipe, pipe.setReasoning("high"))
        assertSame(pipe, pipe.disableReasoning())
        assertEquals(4, pipe.overrideCalls)
    }
}

private class ReasoningOverridePipe : Pipe()
{
    var overrideCalls = 0
        private set

    override fun setReasoning(): Pipe
    {
        overrideCalls += 1
        return super.setReasoning()
    }

    override fun setReasoning(tokens: Int): Pipe
    {
        overrideCalls += 1
        return super.setReasoning(tokens)
    }

    override fun setReasoning(custom: String): Pipe
    {
        overrideCalls += 1
        return super.setReasoning(custom)
    }

    override fun disableReasoning(): Pipe
    {
        overrideCalls += 1
        return super.disableReasoning()
    }

    override fun truncateModuleContext(): Pipe = this

    override suspend fun generateText(promptInjector: String): String = ""
}
