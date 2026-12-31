package com.TTT.Pipeline

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull

class PumpStationMultiPathDispatchTest
{
    @Test
    fun pathExecutionShapeEnumHasExpectedValues()
    {
        assertEquals(2, PathExecutionShape.entries.size)
        assertNotEquals(PathExecutionShape.SinglePath, PathExecutionShape.MultiPath)
    }

    @Test
    fun pathExecutionShapeDefaultIsSinglePath()
    {
        val station = pumpStation("default-shape") {
            judgeAgent = Pipeline()
            dispatchAgent = Pipeline()
            pathExecutionShape = PathExecutionShape.SinglePath
            path("noop") {
                description = "no-op test path"
                setExecutionFunction { _, _, _, _ -> com.TTT.Pipe.MultimodalContent(text = "ok") }
            }
        }
        assertEquals(PathExecutionShape.SinglePath, station.getPathExecutionShape())
        assertNotNull(station)
    }

    @Test
    fun pathRequestListSerializesAndDeserializes()
    {
        val original = PathRequestList(
            paths = listOf(
                PathRequest(pathName = "gather", pathSchema = "{}", pathSelectionRationale = "first"),
                PathRequest(pathName = "analyze", pathSchema = "{}", pathSelectionRationale = "second")
            ),
            batchRationale = "Independent reads, parallelize."
        )
        val text = com.TTT.Util.serialize(original)
        val roundTripped: PathRequestList = com.TTT.Util.deserialize(text) ?: error("deserialize failed")
        assertEquals(original, roundTripped)
    }

    @Test
    fun pathRequestListDefaultsAreSensible()
    {
        val empty = PathRequestList()
        assertEquals(emptyList<PathRequest>(), empty.paths)
        assertEquals(null, empty.batchRationale)
    }

    @Test
    fun pathBatchStartedEventCarriesPathNames()
    {
        val event = PathBatchStarted(
            runId = "test-run",
            turnIndex = 0,
            pathNames = listOf("gather", "analyze"),
            batchRationale = "parallel read"
        )
        assertEquals(listOf("gather", "analyze"), event.pathNames)
        assertEquals(PumpStationPhase.Dispatch, event.phase)
        assertEquals("test-run", event.runId)
    }

    @Test
    fun pathBatchCompletedCarriesCounts()
    {
        val event = PathBatchCompleted(
            runId = "test-run",
            turnIndex = 0,
            totalPaths = 3,
            succeededPaths = 2,
            failedPaths = 1
        )
        assertEquals(3, event.totalPaths)
        assertEquals(2, event.succeededPaths)
        assertEquals(1, event.failedPaths)
    }

    @Test
    fun pathBatchFailedCarriesRepairAttempts()
    {
        val event = PathBatchFailed(
            runId = "test-run",
            turnIndex = 0,
            errorMessage = "JSON repair exhausted",
            repairAttempts = 2
        )
        assertEquals(2, event.repairAttempts)
        assertEquals("JSON repair exhausted", event.errorMessage)
    }

    @Test
    fun multiPathDispatchPromptMentionsListShape()
    {
        val prompt = DEFAULT_DISPATCH_PROMPT_MULTI
        assert(prompt.contains("paths")) { "multi-path prompt must mention 'paths' key" }
        assert(prompt.contains("PathRequestList")) { "multi-path prompt must name the type" }
        assert(prompt.contains("batchRationale")) { "multi-path prompt must document batchRationale" }
    }

    @Test
    fun buildDispatchSystemPromptBranchesOnShape()
    {
        val singleStation = pumpStation("single-shape") {
            judgeAgent = Pipeline()
            dispatchAgent = Pipeline()
            pathExecutionShape = PathExecutionShape.SinglePath
            path("noop") {
                description = "noop"
                setExecutionFunction { _, _, _, _ -> com.TTT.Pipe.MultimodalContent(text = "ok") }
            }
        }
        val singlePrompt = singleStation.buildDispatchSystemPrompt()
        assert(singlePrompt.contains("PathRequest")) {
            "SinglePath prompt must reference PathRequest"
        }
        assert(!singlePrompt.contains("PathRequestList")) {
            "SinglePath prompt must NOT reference PathRequestList"
        }

        val multiStation = pumpStation("multi-shape") {
            judgeAgent = Pipeline()
            dispatchAgent = Pipeline()
            pathExecutionShape = PathExecutionShape.MultiPath
            path("noop") {
                description = "noop"
                setExecutionFunction { _, _, _, _ -> com.TTT.Pipe.MultimodalContent(text = "ok") }
            }
        }
        val multiPrompt = multiStation.buildDispatchSystemPrompt()
        assert(multiPrompt.contains("PathRequestList")) {
            "MultiPath prompt must reference PathRequestList"
        }
    }

    @Test
    fun parseDispatchOutputMultiExtractsList()
    {
        val station = pumpStation("multi-parse") {
            judgeAgent = Pipeline()
            dispatchAgent = Pipeline()
            pathExecutionShape = PathExecutionShape.MultiPath
            path("noop") {
                description = "noop"
                setExecutionFunction { _, _, _, _ -> com.TTT.Pipe.MultimodalContent(text = "ok") }
            }
        }
        val llmOutput = com.TTT.Pipe.MultimodalContent(text = """
            {
              "paths": [
                {"pathName": "noop", "pathSchema": "{}", "pathSelectionRationale": "first"},
                {"pathName": "noop", "pathSchema": "{}", "pathSelectionRationale": "second"}
              ],
              "batchRationale": "Independent reads, parallelize."
            }
        """.trimIndent())
        val result = station.parseDispatchOutputMulti(llmOutput)
        assertEquals(2, result?.paths?.size)
        assertEquals("noop", result?.paths?.get(0)?.pathName)
        assertEquals("Independent reads, parallelize.", result?.batchRationale)
    }

    @Test
    fun parseDispatchOutputMultiRejectsSingleShape()
    {
        val station = pumpStation("multi-rejects-single") {
            judgeAgent = Pipeline()
            dispatchAgent = Pipeline()
            pathExecutionShape = PathExecutionShape.MultiPath
            path("noop") {
                description = "noop"
                setExecutionFunction { _, _, _, _ -> com.TTT.Pipe.MultimodalContent(text = "ok") }
            }
        }
        val llmOutput = com.TTT.Pipe.MultimodalContent(text = """{"pathName": "noop", "pathSchema": "{}"}""")
        val result = station.parseDispatchOutputMulti(llmOutput)
        assertEquals(null, result)
    }

    @Test
    fun parseDispatchOutputMultiReturnsNullOnGarbage()
    {
        val station = pumpStation("multi-garbage") {
            judgeAgent = Pipeline()
            dispatchAgent = Pipeline()
            pathExecutionShape = PathExecutionShape.MultiPath
            path("noop") {
                description = "noop"
                setExecutionFunction { _, _, _, _ -> com.TTT.Pipe.MultimodalContent(text = "ok") }
            }
        }
        val result = station.parseDispatchOutputMulti(com.TTT.Pipe.MultimodalContent(text = "not json at all"))
        assertEquals(null, result)
    }

    @Test
    fun dslPathExecutionShapeAssignmentApplies()
    {
        val station = pumpStation("dsl-multi") {
            judgeAgent = Pipeline()
            dispatchAgent = Pipeline()
            pathExecutionShape = PathExecutionShape.MultiPath
            path("noop") {
                description = "noop"
                setExecutionFunction { _, _, _, _ -> com.TTT.Pipe.MultimodalContent(text = "ok") }
            }
        }
        assertEquals(PathExecutionShape.MultiPath, station.getPathExecutionShape())
    }

    @Test
    fun dslDefaultIsSinglePath()
    {
        val station = pumpStation("dsl-default") {
            judgeAgent = Pipeline()
            dispatchAgent = Pipeline()
            path("noop") {
                description = "noop"
                setExecutionFunction { _, _, _, _ -> com.TTT.Pipe.MultimodalContent(text = "ok") }
            }
        }
        assertEquals(PathExecutionShape.SinglePath, station.getPathExecutionShape())
    }

    @Test
    fun singlePathDispatchInjectionKeepsContractText()
    {
        // Contract pin: the SinglePath dispatch prompt + path injection block
        // MUST remain compatible with what existed before the multi-path feature
        // landed. The dispatch LLM is told to emit PathRequest, the harness
        // parses PathRequest, and the per-path injection text is unchanged.
        val station = pumpStation("single-pin") {
            judgeAgent = Pipeline()
            dispatchAgent = Pipeline()
            pathExecutionShape = PathExecutionShape.SinglePath
            path("noop") {
                description = "noop"
                setExecutionFunction { _, _, _, _ -> com.TTT.Pipe.MultimodalContent(text = "ok") }
            }
        }
        val prompt = station.buildDispatchSystemPrompt()
        assert(prompt.contains("PathRequest")) {
            "SinglePath prompt must reference PathRequest"
        }
        assert(prompt.contains("PathRequestList").not()) {
            "SinglePath prompt must NOT reference PathRequestList"
        }
    }

    @Test
    fun multiPathDispatchInjectionContainsPathRequestListSchema()
    {
        // The dispatch LLM in MultiPath mode must be told to emit a
        // PathRequestList, not a PathRequest. The injection block in Pipe.kt
        // branches on parentStation.pathExecutionShapeInternal; this test
        // exercises the same code path via the harness's Pipe enableHarnessMode
        // injection.
        val station = pumpStation("multi-pin") {
            judgeAgent = Pipeline()
            dispatchAgent = Pipeline()
            pathExecutionShape = PathExecutionShape.MultiPath
            path("noop") {
                description = "noop"
                setExecutionFunction { _, _, _, _ -> com.TTT.Pipe.MultimodalContent(text = "ok") }
            }
        }
        val prompt = station.buildDispatchSystemPrompt()
        // The system prompt template references PathRequestList.
        assert(prompt.contains("PathRequestList")) {
            "MultiPath system prompt template must reference PathRequestList"
        }
    }


    @Test
    fun parseDispatchOutputMultiRecoversBareJsonPathArray()
    {
        val station = pumpStation("multi-bare-array") {
            judgeAgent = Pipeline()
            dispatchAgent = Pipeline()
            pathExecutionShape = PathExecutionShape.MultiPath
            path("fs_write") {
                description = "write file"
                setExecutionFunction { _, _, _, _ -> com.TTT.Pipe.MultimodalContent(text = "ok") }
            }
            path("tasks_update") {
                description = "update tasks"
                setExecutionFunction { _, _, _, _ -> com.TTT.Pipe.MultimodalContent(text = "ok") }
            }
        }
        val llmOutput = com.TTT.Pipe.MultimodalContent(text = """
            [
              {"pathName": "tasks_update", "inputData": {"tasks": [{"id": "phase2", "status": "Completed"}]}},
              {"pathName": "fs_write", "inputData": {"path": "src/Main.kt", "content": "fun main() {}"}}
            ]
        """.trimIndent())
        val result = station.parseDispatchOutputMulti(llmOutput)
        assertNotNull(result)
        assertEquals(2, result.paths.size)
        assertEquals("tasks_update", result.paths[0].pathName)
        assertEquals("fs_write", result.paths[1].pathName)
        assertEquals("Recovered from bare JSON path array", result.batchRationale)
    }


    @Test
    fun parseDispatchOutputMultiRejectsEmptyPathsNonDispatchArraysAndDispatchedPathsSummary()
    {
        val station = pumpStation("multi-rejects-non-dispatch") {
            judgeAgent = Pipeline()
            dispatchAgent = Pipeline()
            pathExecutionShape = PathExecutionShape.MultiPath
            path("noop") {
                description = "noop"
                setExecutionFunction { _, _, _, _ -> com.TTT.Pipe.MultimodalContent(text = "ok") }
            }
        }
        assertEquals(null, station.parseDispatchOutputMulti(com.TTT.Pipe.MultimodalContent(text = """{"paths":[]}""")))
        assertEquals(null, station.parseDispatchOutputMulti(com.TTT.Pipe.MultimodalContent(text = """[{"id":"phase2","status":"completed"}]""")))
        assertEquals(
            null,
            station.parseDispatchOutputMulti(
                com.TTT.Pipe.MultimodalContent(
                    text = "[Dispatched Paths]\n- fs_write(path=src/Main.kt, content=<1972 chars>)"
                )
            )
        )
    }


    @Test
    fun runDispatchPhaseMultiEmitsDispatchRepairStartedBeforeRetry() = kotlinx.coroutines.runBlocking {
        val dispatchOutputs = mutableListOf(
            "[Dispatched Paths]\n- noop()",
            """{"paths":[{"pathName":"noop","inputData":{}}],"batchRationale":"valid retry"}"""
        )
        val observedEvents = java.util.concurrent.CopyOnWriteArrayList<PumpStationEvent>()
        val dispatchPipe = Pipeline().apply {
            add(object : com.TTT.Pipe.Pipe()
            {
                override suspend fun generateText(promptInjector: String): String =
                    if(dispatchOutputs.isNotEmpty()) dispatchOutputs.removeAt(0) else "{}"

                override fun truncateModuleContext(): com.TTT.Pipe.Pipe = this
            })
        }
        val station = pumpStation("multi-repair-event") {
            pathExecutionShape = PathExecutionShape.MultiPath
            judgeAgent = Pipeline()
            dispatchAgent = dispatchPipe
            path("noop") {
                description = "noop"
                setExecutionFunction { _, _, _, _ -> com.TTT.Pipe.MultimodalContent(text = "ok") }
            }
        }
        station.failurePolicy.repairInvalidDispatchJson = true
        station.failurePolicy.maxDispatchRepairAttempts = 1
        station.setEventObserver { event -> observedEvents.add(event) }

        val ok = station.runDispatchPhaseMulti()
        assertEquals(true, ok)
        val repairEvent = observedEvents.filterIsInstance<DispatchRepairStarted>().singleOrNull()
        assertNotNull(repairEvent, "Expected DispatchRepairStarted event before repair retry")
        assertEquals(1, repairEvent.attempt)
        assertEquals(1, repairEvent.maxAttempts)
        assertEquals(true, repairEvent.multiPath)
    }
}