package com.TTT.Pipeline

import com.TTT.P2P.KillSwitch
import com.TTT.P2P.P2PInterface
import com.TTT.P2P.P2PRequest
import com.TTT.P2P.P2PResponse
import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.Pipe
import com.TTT.Pipe.TokenBudgetSettings
import com.TTT.Structs.PipeSettings
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Verifies that detached [PumpStation] async launches (`MultiPath`, `runsInBackground`, and async
 * background harness agents) preserve caller [CoroutineContext] elements across `asyncScope`.
 */
class PumpStationAsyncCoroutineContextTest
{
    private class TestScopeElement(val token: String) : AbstractCoroutineContextElement(Key)
    {
        companion object Key : CoroutineContext.Key<TestScopeElement>
    }

    private fun scriptedPipeline(responseText: String): Pipeline = Pipeline().apply {
        add(
            object : Pipe()
            {
                override fun truncateModuleContext(): Pipe = this

                override suspend fun generateText(promptInjector: String): String = responseText

                override suspend fun execute(content: MultimodalContent): MultimodalContent =
                    MultimodalContent(text = responseText)
            }
        )
    }

    private class ProbeBackgroundAgent(
        private val onExecute: (String?) -> Unit
    ) : P2PInterface
    {
        override var killSwitch: KillSwitch? = null

        override suspend fun P2PInit() = Unit

        override suspend fun executeP2PRequest(request: P2PRequest): P2PResponse? = null

        override fun setParentInterface(parent: P2PInterface) = Unit

        override fun getParentP2PInterface(): P2PInterface? = null

        override fun getPaths(): String = ""

        override fun setTokenBudgetRecursive(budget: TokenBudgetSettings) = Unit

        override fun getTokenBudgetSettings(): TokenBudgetSettings? = null

        override fun setPipeSettingsRecursively(settings: PipeSettings) = Unit

        override suspend fun executeLocal(content: MultimodalContent): MultimodalContent
        {
            onExecute(kotlin.coroutines.coroutineContext[TestScopeElement.Key]?.token)
            return MultimodalContent(text = "ok")
        }
    }

    @Test
    fun multiPathAsyncPathPreservesCallerCoroutineContextElement() = runBlocking {
        val observedToken = AtomicReference<String?>(null)
        val latch = CountDownLatch(1)

        val station = pumpStation("multipath-context-test") {
            pathExecutionShape = PathExecutionShape.MultiPath
            maxTurns = 1
            dispatchAgent = Pipeline().apply {
                add(
                    object : Pipe()
                    {
                        override fun truncateModuleContext(): Pipe = this

                        override suspend fun generateText(promptInjector: String): String =
                            """{"paths":[{"pathName":"probe","pathSchema":"{}","pathSelectionRationale":"verify context"}],"batchRationale":"probe"}"""

                        override suspend fun execute(content: MultimodalContent): MultimodalContent =
                            MultimodalContent(text = generateText(""))
                    }
                )
            }
            judgeAgent = Pipeline().apply {
                add(
                    object : Pipe()
                    {
                        override fun truncateModuleContext(): Pipe = this

                        override suspend fun generateText(promptInjector: String): String =
                            """{"sufficient":true,"reasoning":"done","terminationDecision":"STOP"}"""

                        override suspend fun execute(content: MultimodalContent): MultimodalContent =
                            MultimodalContent(text = generateText(""))
                    }
                )
            }
            path("probe") {
                description = "Reads TestScopeElement from the active coroutine context."
                setExecutionFunction { _, _, _, _ ->
                    observedToken.set(kotlin.coroutines.coroutineContext[TestScopeElement.Key]?.token)
                    latch.countDown()
                    MultimodalContent(text = "probed")
                }
            }
        }

        withContext(TestScopeElement("apex-multipath-token"))
        {
            station.executeLocal(MultimodalContent(text = "run probe"))
        }

        assertTrue(latch.await(5, TimeUnit.SECONDS), "MultiPath leg should execute")
        assertEquals("apex-multipath-token", observedToken.get())
    }

    @Test
    fun runsInBackgroundPathPreservesCallerCoroutineContextElement() = runBlocking {
        val observedToken = AtomicReference<String?>(null)
        val latch = CountDownLatch(1)

        val station = pumpStation("bg-path-context-test") {
            pathExecutionShape = PathExecutionShape.SinglePath
            maxTurns = 1
            dispatchAgent = scriptedPipeline(
                """{"pathName":"probeBg","pathSchema":"{}","pathSelectionRationale":"verify background context"}"""
            )
            judgeAgent = scriptedPipeline(
                """{"sufficient":true,"reasoning":"done","terminationDecision":"STOP"}"""
            )
            path("probeBg") {
                description = "Background path reading TestScopeElement."
                runsInBackground = true
                setExecutionFunction { _, _, _, _ ->
                    observedToken.set(kotlin.coroutines.coroutineContext[TestScopeElement.Key]?.token)
                    latch.countDown()
                    MultimodalContent(text = "probed-bg")
                }
            }
        }

        withContext(TestScopeElement("apex-bg-path-token"))
        {
            station.executeLocal(MultimodalContent(text = "run bg probe"))
        }

        assertTrue(latch.await(5, TimeUnit.SECONDS), "Background path should execute")
        assertEquals("apex-bg-path-token", observedToken.get())
    }

    @Test
    fun backgroundAgentsPhasePreservesCallerCoroutineContextElement() = runBlocking {
        val observedToken = AtomicReference<String?>(null)
        val latch = CountDownLatch(1)

        val station = pumpStation("bg-agent-context-test") {
            dispatchAgent = Pipeline()
            judgeAgent = Pipeline()
            backgroundTurnInterval = 1
            path("noop") {
                description = "No-op path."
                setExecutionFunction { _, _, _, _ -> MultimodalContent(text = "ok") }
            }
        }
        station.addHarnessAgent(
            ProbeBackgroundAgent { token ->
                observedToken.set(token)
                latch.countDown()
            },
            PumpStationConcurrencyMode.Async
        )
        station.P2PInit()
        station.taskState.turnIndex = 1

        withContext(TestScopeElement("apex-bg-agent-token"))
        {
            station.runBackgroundAgentsPhase()
            withTimeout(5_000)
            {
                latch.await(5, TimeUnit.SECONDS)
            }
        }

        assertEquals("apex-bg-agent-token", observedToken.get())
    }
}
