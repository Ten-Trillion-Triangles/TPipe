package com.TTT.Pipeline

import com.TTT.Pipe.MultimodalContent
import com.TTT.P2P.KillSwitch
import com.TTT.P2P.P2PInterface
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class AbortTrackingAgent : P2PInterface
{
    override var killSwitch: KillSwitch? = null
    var abortCount = 0

    override suspend fun abortRecursive()
    {
        abortCount++
    }
}

class PumpStationControlRoutingParityTest
{
    @Test
    fun activeControlRouteReportsTheDeepestForegroundPath()
    {
        val root = PumpStation()
        val child = PumpStation()
        val grandchild = PumpStation()
        root.setRunIdForTest("root")
        child.setRunIdForTest("child")
        grandchild.setRunIdForTest("grandchild")

        root.activateForegroundChild("research", child)
        child.activateForegroundChild("browser", grandchild)

        assertEquals(
            PumpStationControlRoute("grandchild", 2, listOf("research", "browser")),
            root.getActiveControlRoute()
        )

        child.clearForegroundChild("browser", grandchild)
        assertEquals(
            PumpStationControlRoute("child", 1, listOf("research")),
            root.getActiveControlRoute()
        )
        root.clearForegroundChild("research", child)
        assertEquals(PumpStationControlRoute("root", 0, emptyList()), root.getActiveControlRoute())
    }

    @Test
    fun phaseControlsFollowDeepestRouteAndCanBeKeptLocal()
    {
        runBlocking {
            val root = PumpStation()
            val child = PumpStation()
            root.activateForegroundChild("nested", child)

            assertEquals(PumpStationControlTargetMode.DeepestActive, root.getSteeringTargetMode())
            assertEquals(PumpStationControlTargetMode.DeepestActive, root.getInterruptTargetMode())

            root.steer(PumpStationPausePhase.BeforeJudge, "child steering")
            root.interrupt(PumpStationPausePhase.BeforeExit, "child interrupt")
            assertEquals(
                "child steering",
                child.steeringService.drainForPhase(PumpStationPausePhase.BeforeJudge).single().text
            )
            assertEquals(
                "child interrupt",
                child.interruptService.drainAllForPhase(PumpStationPausePhase.BeforeExit).single().text
            )

            assertTrue(root.setSteeringTargetMode(PumpStationControlTargetMode.Local) === root)
            assertTrue(root.setInterruptTargetMode(PumpStationControlTargetMode.Local) === root)
            root.steer(PumpStationPausePhase.BeforeJudge, "root steering")
            root.interrupt(PumpStationPausePhase.BeforeExit, "root interrupt")
            assertEquals(
                "root steering",
                root.steeringService.drainForPhase(PumpStationPausePhase.BeforeJudge).single().text
            )
            assertEquals(
                "root interrupt",
                root.interruptService.drainAllForPhase(PumpStationPausePhase.BeforeExit).single().text
            )
            assertTrue(child.steeringService.drainForPhase(PumpStationPausePhase.BeforeJudge).isEmpty())
            assertTrue(child.interruptService.drainAllForPhase(PumpStationPausePhase.BeforeExit).isEmpty())
            assertEquals(PumpStationControlTargetMode.Local, root.getSteeringTargetMode())
            assertEquals(PumpStationControlTargetMode.Local, root.getInterruptTargetMode())
        }
    }

    @Test
    fun executingNestedPumpStationRegistersAndClearsItsInteractiveRoute()
    {
        runBlocking {
            val entered = CompletableDeferred<Unit>()
            val child = PumpStation()
                .setDispatchAgent(Pipeline())
                .setPreInitFunction { content, _ ->
                    entered.complete(Unit)
                    CompletableDeferred<Unit>().await()
                    content
                }

            val root = PumpStation()
            root.setRunIdForTest("root")
            val path = PathObject().apply {
                pathName = "nested"
                setInternalAgent(child)
            }

            val execution = async {
                path.execute(MultimodalContent(text = "input"), root, null, "")
            }

            entered.await()
            assertEquals(child.taskState.runId, root.getActiveControlRoute().targetRunId)
            assertEquals(listOf("nested"), root.getActiveControlRoute().pathChain)

            root.steer(PumpStationPausePhase.BeforeJudge, "routed steering")
            assertEquals(
                "routed steering",
                child.steeringService.drainForPhase(PumpStationPausePhase.BeforeJudge).single().text
            )

            execution.cancel()
            execution.join()
            assertEquals(PumpStationControlRoute("root", 0, emptyList()), root.getActiveControlRoute())
        }
    }

    @Test
    fun backgroundNestedPumpStationDoesNotStealInteractiveControlRoute()
    {
        runBlocking {
            val entered = CompletableDeferred<Unit>()
            val child = PumpStation()
                .setDispatchAgent(Pipeline())
                .setPreInitFunction { content, _ ->
                    entered.complete(Unit)
                    CompletableDeferred<Unit>().await()
                    content
                }

            val root = PumpStation()
            root.setRunIdForTest("background-root")
            val path = PathObject().apply {
                pathName = "background"
                setInternalAgent(child)
            }

            val execution = async {
                root.invokePathInternal(
                    path,
                    MultimodalContent(text = "input"),
                    registerAsInteractiveControlPath = false
                )
            }

            entered.await()
            assertEquals(
                PumpStationControlRoute("background-root", 0, emptyList()),
                root.getActiveControlRoute()
            )

            execution.cancel()
            execution.join()
        }
    }

    @Test
    fun cycleDetectionStopsRouteTraversal()
    {
        val root = PumpStation()
        val child = PumpStation()
        root.setRunIdForTest("cycle-root")
        child.setRunIdForTest("cycle-child")
        root.activateForegroundChild("child", child)
        child.activateForegroundChild("cycle", root)

        assertTrue(root.getActiveControlRoute().cycleDetected)
        assertEquals(PumpStationControlRoute("cycle-child", 1, listOf("child"), true), root.getActiveControlRoute())
    }

    @Test
    fun abortRecursiveTraversesPathOwnedAgents()
    {
        val agent = AbortTrackingAgent()
        val root = PumpStation()
        root.addPath(PathObject().apply {
            pathName = "abortable"
            setInternalAgent(agent)
        })

        runBlocking { root.abortRecursive() }

        assertEquals(1, agent.abortCount)
    }

    @Test
    fun abortRecursiveTraversesActiveForegroundChild()
    {
        val agent = AbortTrackingAgent()
        val root = PumpStation()
        val child = PumpStation()
        child.addPath(PathObject().apply {
            pathName = "child-owned"
            setInternalAgent(agent)
        })
        root.activateForegroundChild("active-child", child)

        runBlocking { root.abortRecursive() }

        assertEquals(1, agent.abortCount)
    }

    @Test
    fun abortRecursiveCancelsTheActiveExecutionJob()
    {
        runBlocking {
            val entered = CompletableDeferred<Unit>()
            val root = PumpStation()
                .setDispatchAgent(Pipeline())
                .setPreInitFunction { content, _ ->
                    entered.complete(Unit)
                    CompletableDeferred<Unit>().await()
                    content
                }

            val execution = async { root.executeLocal(MultimodalContent(text = "input")) }
            entered.await()

            root.abortRecursive()

            val cancelled = withTimeoutOrNull(1_000) {
                execution.join()
                execution.isCancelled
            } ?: false
            assertTrue(cancelled, "recursive abort must cancel the active root execution")
        }
    }
}
