package com.TTT.Pipeline

import com.TTT.Context.ConverseRole
import com.TTT.Pipe.MultimodalContent
import com.TTT.Util.serialize
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Assert
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests for [SuperPath] — the bundle-of-paths container that exposes N contained
 * [PathObject]s behind a single dispatchable path. Covers:
 *  - envelope ops (list / describe / invoke) and the unknown-target correction reply
 *  - schema sniffing (unique match, disambiguation, no-match listing fallback)
 *  - customRouter precedence
 *  - flag propagation and routedVia metadata on routed inner results
 *  - station menu isolation (contained paths are never individually registered)
 *  - SuperPathRouted events on every resolution branch
 *  - recursion depth guard
 *  - DSL build-time validation (contained path with no mechanism)
 */
class PumpStationSuperPathTest
{
    //=====================================Helpers=====================================

    /**
     * Builds a contained [PathObject] with an execution function that records calls,
     * plus an optional sniffable required-key schema.
     */
    private fun innerPath(
        name: String,
        schema: String = "",
        callCount: IntArray? = null,
        returnText: String = "inner result: $name",
        passPipeline: Boolean = false
    ): PathObject
    {
        val p = PathObject()
        p.pathName = name
        p.pathDescription = "Inner path: $name"
        p.pathSchema = schema
        p.setExecutionFunction { _, _, _, _ ->
            callCount?.set(0, callCount[0] + 1)
            MultimodalContent(text = returnText).apply { this.passPipeline = passPipeline }
        }
        return p
    }

    private fun superPathWithTwo(station: PumpStation): SuperPath
    {
        val a = innerPath("webSearch", schema = """{"required":["query"]}""")
        val b = innerPath("factCheck", schema = """{"required":["claim"]}""")
        val sp = SuperPath()
        sp.pathName = "researchTools"
        sp.pathDescription = "Bundles research tools."
        sp.addPath(a)
        sp.addPath(b)
        return sp
    }

    //=====================================Envelope: list=====================================

    @Test
    fun listOpReturnsNamesOfContainedPaths()
    {
        val station = buildTestStation()
        val sp = superPathWithTwo(station)
        val events = mutableListOf<PumpStationEvent>()
        station.setEventObserver { events.add(it) }

        val result = runBlocking {
            sp.execute(MultimodalContent(text = """{"op":"list"}"""), station, null, "")
        }
        assertTrue(result.text.contains("webSearch"), "listing should name webSearch; got: ${result.text}")
        assertTrue(result.text.contains("factCheck"), "listing should name factCheck; got: ${result.text}")

        val routed = events.filterIsInstance<SuperPathRouted>().single()
        assertEquals("list", routed.op)
        assertNull(routed.targetPathName)
        assertTrue(routed.success)
        assertEquals("researchTools", routed.superPathName)
    }

    //=====================================Envelope: describe=====================================

    @Test
    fun describeOpSurfacesContainedPathSchema()
    {
        val station = buildTestStation()
        val a = innerPath("webSearch", schema = """{"required":["query"]}""")
        val b = innerPath("factCheck")
        val sp = SuperPath()
        sp.pathName = "researchTools"
        sp.addPath(a)
        sp.addPath(b)

        val result = runBlocking {
            sp.execute(MultimodalContent(text = """{"op":"describe","pathName":"webSearch"}"""), station, null, "")
        }
        // The describe reply carries the PathDescriptionData of the target, including its
        // schema (escaped inside the serialized inputSchema string).
        assertTrue(result.text.contains("query"), "describe reply should surface the target schema; got: ${result.text}")
        assertTrue(result.text.contains("webSearch"))
        assertTrue(result.text.contains("invoke"), "describe reply should hint the follow-up invoke op")
    }

    //=====================================Envelope: invoke=====================================

    @Test
    fun invokeOpRoutesIntoInnerPathAndPropagatesFlags()
    {
        val station = buildTestStation()
        val counts = IntArray(1)
        val target = innerPath("webSearch", callCount = counts, passPipeline = true)
        val sp = SuperPath()
        sp.pathName = "researchTools"
        sp.addPath(target)

        val result = runBlocking {
            sp.execute(MultimodalContent(text = """{"op":"invoke","pathName":"webSearch","args":{"query":"tpipe"}}"""), station, null, "")
        }
        assertEquals(1, counts[0], "the invoke op must call the inner path exactly once")
        assertEquals("inner result: webSearch", result.text, "the routed result should be the inner path's output")
        assertTrue(result.passPipeline, "inner passPipeline flag must be carried on the routed result")
        assertEquals("researchTools/webSearch", result.metadata["routedVia"])
        assertEquals(SuperPath.OP_INVOKE, result.metadata["superPathOp"])
    }

    @Test
    fun invokeUnknownTargetTeachesValidNames()
    {
        val station = buildTestStation()
        val sp = superPathWithTwo(station)

        val result = runBlocking {
            sp.execute(MultimodalContent(text = """{"op":"invoke","pathName":"nope"}"""), station, null, "")
        }
        assertTrue(result.text.contains("nope"), "correction reply should echo the attempted name")
        assertTrue(result.text.contains("webSearch"), "correction reply should list valid names")
        assertTrue(result.text.contains("factCheck"))
    }

    //=====================================Schema sniffing=====================================

    @Test
    fun sniffRoutesUniqueMatch()
    {
        val station = buildTestStation()
        val counts = IntArray(1)
        val a = innerPath("webSearch", schema = """{"required":["query"]}""", callCount = counts)
        val b = innerPath("factCheck", schema = """{"required":["claim"]}""", callCount = counts)
        val sp = SuperPath()
        sp.pathName = "researchTools"
        sp.addPath(a)
        sp.addPath(b)

        val result = runBlocking {
            // Envelope-free input that uniquely matches webSearch's required key.
            sp.execute(MultimodalContent(text = """{"query":"hello world"}"""), station, null, "")
        }
        assertEquals(1, counts[0], "sniffed unique match should invoke the inner path once")
        assertTrue(result.text.contains("webSearch"), "routed result should be the inner path's output; got: ${result.text}")
    }

    @Test
    fun sniffAmbiguousProducesDisambiguation()
    {
        val station = buildTestStation()
        val a = innerPath("webSearch", schema = """{"required":["query"]}""")
        val b = innerPath("factCheck", schema = """{"required":["query"]}""")
        val sp = SuperPath()
        sp.pathName = "researchTools"
        sp.addPath(a)
        sp.addPath(b)

        val result = runBlocking {
            sp.execute(MultimodalContent(text = """{"query":"shared key"}"""), station, null, "")
        }
        assertTrue(result.text.contains("webSearch"), "disambiguation should name both candidates")
        assertTrue(result.text.contains("factCheck"))
        assertTrue(result.text.contains("multiple"), "disambiguation should explain the ambiguity; got: ${result.text}")
    }

    @Test
    fun sniffNoMatchFallsBackToListing()
    {
        val station = buildTestStation()
        val sp = superPathWithTwo(station)

        val result = runBlocking {
            sp.execute(MultimodalContent(text = """{"unrelatedKey":1}"""), station, null, "")
        }
        assertTrue(result.text.contains("webSearch"), "no-match reply should fall back to the listing; got: ${result.text}")
        assertFalse(result.passPipeline)
    }

    //=====================================Custom router=====================================

    @Test
    fun customRouterWinsOverEnvelope()
    {
        val station = buildTestStation()
        val a = innerPath("webSearch", callCount = IntArray(1))
        val b = innerPath("factCheck", callCount = IntArray(1))
        val sp = SuperPath()
        sp.pathName = "researchTools"
        sp.addPath(a)
        sp.addPath(b)
        sp.customRouter = { _, _, _, _ -> b }

        val events = mutableListOf<PumpStationEvent>()
        station.setEventObserver { events.add(it) }

        // op=list would normally return the listing, but the custom router wins.
        val result = runBlocking {
            sp.execute(MultimodalContent(text = """{"op":"list"}"""), station, null, "")
        }
        assertTrue(result.text.contains("factCheck"), "custom router should route to factCheck even over op=list")
        assertEquals("customRouter", events.filterIsInstance<SuperPathRouted>().single().op)
    }

    //=====================================Station menu isolation=====================================

    @Test
    fun containedPathsAreNotRegisteredOnTheStation()
    {
        val station = buildTestStation()
        val a = innerPath("webSearch")
        val b = innerPath("factCheck")
        val sp = SuperPath()
        sp.pathName = "researchTools"
        sp.addPath(a)
        sp.addPath(b)
        station.addPath(sp)

        assertNotNull(station.getPath("researchTools"), "the SuperPath itself must be registered")
        assertNull(station.getPath("webSearch"), "contained paths must NOT be individually registered")
        assertNull(station.getPath("factCheck"))

        val menu = station.getVisiblePathDescriptorsForDispatch()
        val names = menu.paths.map { it.name }
        assertTrue("researchTools" in names)
        assertFalse("webSearch" in names, "webSearch must not appear in the dispatch menu")
        assertFalse("factCheck" in names)
    }

    //=====================================Recursion=====================================

    @Test
    fun nestedSuperPathWithinDepthLimitInitializes()
    {
        runBlocking {
            val inner = innerPath("webSearch", callCount = IntArray(1))
            val mid = SuperPath()
            mid.pathName = "midBundle"
            mid.addPath(inner)

            val outer = SuperPath()
            outer.pathName = "outerBundle"
            outer.addPath(mid)

            // Depth 2 is within MAX_RECURSION_DEPTH=4.
            val desc = outer.init()
            assertEquals("outerBundle", desc.name)
        }
    }

    @Test
    fun recursionBeyondDepthLimitThrows()
    {
        runBlocking {
            // Build a depth-5 chain: s1 > s2 > s3 > s4 > s5 > leaf (5 SuperPath levels).
            val leaf = innerPath("leaf")
            val s5 = SuperPath().apply { pathName = "s5"; addPath(leaf) }
            val s4 = SuperPath().apply { pathName = "s4"; addPath(s5) }
            val s3 = SuperPath().apply { pathName = "s3"; addPath(s4) }
            val s2 = SuperPath().apply { pathName = "s2"; addPath(s3) }
            val s1 = SuperPath().apply { pathName = "s1"; addPath(s2) }

            val ex = Assert.assertThrows(IllegalArgumentException::class.java)
            {
                runBlocking { s1.init() }
            }
            assertTrue(ex.message!!.contains("depth"), "depth error should mention the depth limit; got: ${ex.message}")
        }
    }

    //=====================================DSL build-time validation=====================================

    @Test
    fun dslBuildRequiresContainedPathMechanism()
    {
        val ex = Assert.assertThrows(IllegalArgumentException::class.java)
        {
            pumpStation("super-dsl-invalid")
            {
                judgeAgent = Pipeline()
                dispatchAgent = Pipeline()
                superPath("researchTools")
                {
                    description = "Bundles research tools."
                    path("webSearch")
                    {
                        description = "Searches the web."
                        // No mechanism — build-time error expected.
                    }
                }
            }
        }
        assertTrue(ex.message!!.contains("no execution mechanism"), "build error should cite the missing mechanism; got: ${ex.message}")
    }

    @Test
    fun dslBuildStoresSuperPathInMenu()
    {
        val station = pumpStation("super-dsl-valid")
        {
            judgeAgent = Pipeline()
            dispatchAgent = Pipeline()
            superPath("researchTools")
            {
                description = "Bundles research tools."
                listingMessage = "Available: webSearch, factCheck — query me to use them."
                path("webSearch")
                {
                    description = "Searches the web."
                    setInternalAgent(SgTestAgent(agentTag = "ws"))
                }
                path("factCheck")
                {
                    description = "Verifies a claim."
                    setExecutionFunction { _, _, _, _ -> MultimodalContent(text = "verified") }
                }
            }
        }

        val sp = station.getPath("researchTools")
        assertNotNull(sp, "the SuperPath should be registered on the station")
        val spSuper = sp as? SuperPath
        assertNotNull(spSuper, "the registered path should be a SuperPath")
        assertEquals(2, spSuper!!.containedPaths.size)
        assertNotNull(spSuper.defaultListingMessage, "listingMessage should round-trip through the DSL")
        // The auto-generated protocol schema is the cache-stable menu line.
        assertTrue(spSuper.pathSchema.contains("describe"), "protocol schema should document the query ops; got: ${spSuper.pathSchema}")
    }

    //=====================================Cycle 1: Dynamic visibility (imperative, stealth, sniff, customRouter, predicates, schema)=====================================

    @Test
    fun imperativeHideAndShowIsReversibleAndEnforced()
    {
        val station = buildTestStation()
        val writeCount = IntArray(1)
        val readPath = innerPath("readFile", schema = """{"required":["path"]}""")
        val writePath = innerPath("writeFile", schema = """{"required":["path","content"]}""", callCount = writeCount)
        val sp = SuperPath().apply {
            pathName = "fileTools"
            pathDescription = "File tools"
            defaultListingMessage = "Static listing: readFile, writeFile"
            addPath(readPath)
            addPath(writePath)
        }
        val events = mutableListOf<PumpStationEvent>()
        station.setEventObserver { events.add(it) }

        assertTrue(sp.hidePath("writeFile", reason = "Plan mode active"))
        assertFalse(sp.hidePath("nonexistent"))
        assertFalse(sp.isPathVisible("writeFile", station))
        assertTrue(sp.isPathVisible("readFile", station))
        assertEquals(listOf("readFile"), sp.getVisiblePaths(station).map { it.pathName })
        assertEquals(listOf("writeFile"), sp.getHiddenPaths(station).map { it.pathName })

        runBlocking {
            // list omits writeFile and overrides defaultListingMessage so hidden path is not advertised
            val listRes = sp.execute(MultimodalContent(text = """{"op":"list"}"""), station, null, "")
            assertTrue(listRes.text.contains("readFile"))
            assertFalse(listRes.text.contains("writeFile"), "hidden path must not appear in list; got: ${listRes.text}")

            // describe is explicitly denied
            val descRes = sp.execute(MultimodalContent(text = """{"op":"describe","pathName":"writeFile"}"""), station, null, "")
            assertTrue(descRes.text.contains("writeFile"))
            assertTrue(descRes.text.contains("Plan mode active"))
            assertTrue(descRes.text.contains("readFile"))

            // invoke is explicitly denied and never executes writePath
            val invRes = sp.execute(MultimodalContent(text = """{"op":"invoke","pathName":"writeFile","args":{"path":"a.txt","content":"x"}}"""), station, null, "")
            assertEquals(0, writeCount[0], "hidden path must not execute")
            assertTrue(invRes.text.contains("writeFile"))
            assertTrue(invRes.text.contains("Plan mode active"))
            assertTrue(invRes.text.contains("readFile"))
        }

        val deniedEvents = events.filterIsInstance<SuperPathRouted>().filter { it.op == SuperPath.RES_DENIED }
        assertEquals(2, deniedEvents.size)
        assertTrue(deniedEvents.all { it.targetPathName == "writeFile" && !it.success })

        // showPath restores access
        assertTrue(sp.showPath("writeFile"))
        assertTrue(sp.isPathVisible("writeFile", station))
        runBlocking {
            val listRes = sp.execute(MultimodalContent(text = """{"op":"list"}"""), station, null, "")
            assertTrue(listRes.text.contains("writeFile"))

            val invRes = sp.execute(MultimodalContent(text = """{"op":"invoke","pathName":"writeFile","args":{"path":"a.txt","content":"x"}}"""), station, null, "")
            assertEquals(1, writeCount[0], "shown path should execute")
            assertTrue(invRes.text.contains("writeFile"))
        }

        // Reversible: hiding again denies it again
        assertTrue(sp.hidePath("writeFile", reason = "Back to plan mode"))
        runBlocking {
            sp.execute(MultimodalContent(text = """{"op":"invoke","pathName":"writeFile","args":{"path":"a.txt","content":"x"}}"""), station, null, "")
            assertEquals(1, writeCount[0], "re-hidden path must not execute")
        }

        // setVisiblePaths hides everything else and shows specified names
        sp.setVisiblePaths(listOf("readFile"), hiddenReason = "Read-only mode")
        assertEquals(listOf("readFile"), sp.getVisiblePaths(station).map { it.pathName })
        assertEquals(listOf("writeFile"), sp.getHiddenPaths(station).map { it.pathName })
    }

    @Test
    fun zeroVisiblePathsProducesCleanUnavailableMessages()
    {
        val station = buildTestStation()
        val sp = superPathWithTwo(station)
        sp.setVisiblePaths(emptyList(), hiddenReason = "All locked")

        runBlocking {
            val listRes = sp.execute(MultimodalContent(text = """{"op":"list"}"""), station, null, "")
            assertTrue(listRes.text.contains("No paths in 'researchTools' are currently available"), "got: ${listRes.text}")

            val invRes = sp.execute(MultimodalContent(text = """{"op":"invoke","pathName":"webSearch","args":{}}"""), station, null, "")
            assertTrue(invRes.text.contains("No paths in 'researchTools' are currently available"), "got: ${invRes.text}")
            assertTrue(invRes.text.contains("All locked"), "got: ${invRes.text}")
        }
    }

    @Test
    fun stealthModeTreatsHiddenPathsAsUnknownInRepliesWhileEmittingDeniedEvent()
    {
        val station = buildTestStation()
        val writeCount = IntArray(1)
        val sp = SuperPath().apply {
            pathName = "fileTools"
            stealthHiddenPaths = true
            addPath(innerPath("readFile"))
            addPath(innerPath("writeFile", callCount = writeCount))
            hidePath("writeFile", reason = "Secret internal reason")
        }
        val events = mutableListOf<PumpStationEvent>()
        station.setEventObserver { events.add(it) }

        runBlocking {
            val descRes = sp.execute(MultimodalContent(text = """{"op":"describe","pathName":"writeFile"}"""), station, null, "")
            assertFalse(descRes.text.contains("Secret internal reason"), "stealth mode must not leak hidden reason; got: ${descRes.text}")
            assertTrue(descRes.text.contains("isn't in 'fileTools'"), "stealth mode should match unknownTargetReply; got: ${descRes.text}")
            assertTrue(descRes.text.contains("readFile"))

            val invRes = sp.execute(MultimodalContent(text = """{"op":"invoke","pathName":"writeFile","args":{}}"""), station, null, "")
            assertEquals(0, writeCount[0])
            assertFalse(invRes.text.contains("Secret internal reason"))
            assertTrue(invRes.text.contains("isn't in 'fileTools'"))
        }

        val denied = events.filterIsInstance<SuperPathRouted>().filter { it.op == SuperPath.RES_DENIED }
        assertEquals(2, denied.size)
        assertTrue(denied.all { it.targetPathName == "writeFile" && !it.success })
    }

    @Test
    fun sniffRespectsHiddenPathsInExplicitAndStealthModes()
    {
        val station = buildTestStation()
        val writeCount = IntArray(1)
        val readCount = IntArray(1)
        val sp = SuperPath().apply {
            pathName = "fileTools"
            addPath(innerPath("readFile", schema = """{"required":["path"]}""", callCount = readCount))
            addPath(innerPath("writeFile", schema = """{"required":["path"]}""", callCount = writeCount))
            hidePath("writeFile", reason = "Plan mode")
        }
        val events = mutableListOf<PumpStationEvent>()
        station.setEventObserver { events.add(it) }

        // Both share key "path", but writeFile is hidden -> uniquely routes to readFile without disambiguation
        runBlocking {
            val res = sp.execute(MultimodalContent(text = """{"path":"foo.txt"}"""), station, null, "")
            assertEquals(1, readCount[0])
            assertEquals(0, writeCount[0])
            assertTrue(res.text.contains("readFile"))
        }

        // Now hide readFile as well and test unique hidden match with distinct schema
        val sp2 = SuperPath().apply {
            pathName = "fileTools2"
            addPath(innerPath("readFile", schema = """{"required":["readPath"]}"""))
            addPath(innerPath("writeFile", schema = """{"required":["writePath"]}""", callCount = writeCount))
            hidePath("writeFile", reason = "Plan mode")
        }
        events.clear()
        runBlocking {
            val resExplicit = sp2.execute(MultimodalContent(text = """{"writePath":"a.txt"}"""), station, null, "")
            assertEquals(0, writeCount[0])
            assertTrue(resExplicit.text.contains("Plan mode"), "got: ${resExplicit.text}")
            val denied = events.filterIsInstance<SuperPathRouted>().single()
            assertEquals(SuperPath.RES_DENIED, denied.op)
            assertEquals("writeFile", denied.targetPathName)
            assertFalse(denied.success)

            // Stealth mode falls back to listing with RES_UNKNOWN
            sp2.stealthHiddenPaths = true
            events.clear()
            val resStealth = sp2.execute(MultimodalContent(text = """{"writePath":"a.txt"}"""), station, null, "")
            assertEquals(0, writeCount[0])
            assertFalse(resStealth.text.contains("Plan mode"))
            assertTrue(resStealth.text.contains("readFile"))
            assertEquals(SuperPath.RES_UNKNOWN, events.filterIsInstance<SuperPathRouted>().single().op)
        }
    }

    @Test
    fun customRouterCannotBypassHiddenPath()
    {
        val station = buildTestStation()
        val writeCount = IntArray(1)
        val readPath = innerPath("readFile")
        val writePath = innerPath("writeFile", callCount = writeCount)
        val sp = SuperPath().apply {
            pathName = "fileTools"
            addPath(readPath)
            addPath(writePath)
            hidePath("writeFile", reason = "Denied by policy")
            customRouter = { _, _, _, _ -> writePath }
        }
        val events = mutableListOf<PumpStationEvent>()
        station.setEventObserver { events.add(it) }

        runBlocking {
            val res = sp.execute(MultimodalContent(text = """{"op":"list"}"""), station, null, "")
            assertEquals(0, writeCount[0], "customRouter must not execute a hidden path")
            assertTrue(res.text.contains("Denied by policy"))
        }
        val routed = events.filterIsInstance<SuperPathRouted>().single()
        assertEquals(SuperPath.RES_DENIED, routed.op)
        assertEquals("writeFile", routed.targetPathName)
        assertFalse(routed.success)
    }

    @Test
    fun dynamicPredicatesAndAndCompositionToggleWithExternalContext()
    {
        var planMode = true
        val station = buildTestStation()
        station.externalContextProvider = { mutableMapOf("planMode" to planMode) }
        val writeCount = IntArray(1)
        val sp = SuperPath().apply {
            pathName = "fileTools"
            addPath(innerPath("readFile"))
            addPath(innerPath("writeFile", callCount = writeCount))
            setPathAvailability("writeFile", reasonWhenHidden = "Plan mode active") { _, ctx ->
                ctx["planMode"] != true
            }
        }

        runBlocking {
            // Plan mode ON -> denied
            val r1 = sp.execute(MultimodalContent(text = """{"op":"invoke","pathName":"writeFile","args":{}}"""), station, null, "")
            assertEquals(0, writeCount[0])
            assertTrue(r1.text.contains("Plan mode active"))

            // Plan mode OFF -> allowed
            planMode = false
            val r2 = sp.execute(MultimodalContent(text = """{"op":"invoke","pathName":"writeFile","args":{}}"""), station, null, "")
            assertEquals(1, writeCount[0])
            assertTrue(r2.text.contains("writeFile"))

            // Plan mode ON again -> denied
            planMode = true
            sp.execute(MultimodalContent(text = """{"op":"invoke","pathName":"writeFile","args":{}}"""), station, null, "")
            assertEquals(1, writeCount[0])

            // AND composition: planMode OFF, but imperative hidePath still blocks
            planMode = false
            sp.hidePath("writeFile", reason = "Imperative lock")
            val r4 = sp.execute(MultimodalContent(text = """{"op":"invoke","pathName":"writeFile","args":{}}"""), station, null, "")
            assertEquals(1, writeCount[0])
            assertTrue(r4.text.contains("Imperative lock"))

            // Removing imperative hidePath while bundle visibilityFilter denies still blocks
            sp.showPath("writeFile")
            sp.setVisibilityFilter(reasonWhenHidden = "Bundle filter blocked") { p, _, _ -> p.pathName != "writeFile" }
            val r5 = sp.execute(MultimodalContent(text = """{"op":"invoke","pathName":"writeFile","args":{}}"""), station, null, "")
            assertEquals(1, writeCount[0])
            assertTrue(r5.text.contains("Bundle filter blocked"))
        }
    }

    @Test
    fun protocolSchemaAndDispatchMenuRemainPrefixCacheStable()
    {
        val station = buildTestStation()
        val staticSp = superPathWithTwo(station)
        assertTrue(staticSp.resolveProtocolSchema().contains("One of: webSearch | factCheck"))

        val dynamicSp = SuperPath().apply {
            pathName = "fileTools"
            pathDescription = "File tools"
            addPath(innerPath("readFile"))
            addPath(innerPath("writeFile"))
            omitPathNamesFromSchema = true
        }
        val schema = dynamicSp.resolveProtocolSchema()
        assertFalse(schema.contains("One of:"), "dynamic schema must omit static path list; got: $schema")
        assertTrue(schema.contains("Use op=list"), "dynamic schema should direct LLM to op=list; got: $schema")

        station.setDispatchAgent(Pipeline())
        station.addPath(dynamicSp)
        runBlocking { station.P2PInit() }

        val menuBefore = serialize(station.getVisiblePathDescriptorsForDispatch(), false)
        dynamicSp.hidePath("writeFile", reason = "Plan mode")
        val menuWhileHidden = serialize(station.getVisiblePathDescriptorsForDispatch(), false)
        dynamicSp.showPath("writeFile")
        val menuAfterShow = serialize(station.getVisiblePathDescriptorsForDispatch(), false)

        assertEquals(menuBefore, menuWhileHidden, "dispatch menu must remain byte-identical when hiding inner path")
        assertEquals(menuBefore, menuAfterShow, "dispatch menu must remain byte-identical when showing inner path")
        assertNotNull(station.getSuperPath("fileTools"))
    }

    //=====================================Cycle 2: Proactive Notices & DSL=====================================

    @Test
    fun notifyOnVisibilityChangeIsOptInAndAppendsTailHarnessNoticesOnlyOnDiff()
    {
        // Default: notifyOnVisibilityChange = false -> no notices or events
        val silentStation = buildTestStation().apply { setDispatchAgent(Pipeline()) }
        val silentSp = SuperPath().apply {
            pathName = "fileTools"
            addPath(innerPath("readFile"))
            addPath(innerPath("writeFile"))
        }
        silentStation.addPath(silentSp)
        val silentEvents = mutableListOf<PumpStationEvent>()
        silentStation.setEventObserver { silentEvents.add(it) }

        runBlocking { silentStation.P2PInit() }
        silentSp.hidePath("writeFile")
        silentStation.syncSuperPathVisibilityNotices()
        assertEquals(0, silentStation.turnHistory.history.size)
        assertTrue(silentEvents.none { it is SuperPathVisibilityChanged })

        // Opt-in: notifyOnVisibilityChange = true
        val station = buildTestStation().apply { setDispatchAgent(Pipeline()) }
        val sp = SuperPath().apply {
            pathName = "fileTools"
            notifyOnVisibilityChange = true
            addPath(innerPath("readFile"))
            addPath(innerPath("writeFile"))
        }
        station.addPath(sp)
        val events = mutableListOf<PumpStationEvent>()
        station.setEventObserver { events.add(it) }

        runBlocking { station.P2PInit() }

        // Turn 0 with no diff -> no spurious notice
        station.syncSuperPathVisibilityNotices()
        assertEquals(0, station.turnHistory.history.size)
        assertTrue(events.none { it is SuperPathVisibilityChanged })

        // Hide writeFile -> emits event + appends 1 harness notice
        sp.hidePath("writeFile")
        station.syncSuperPathVisibilityNotices()
        assertEquals(1, station.turnHistory.history.size)
        val notice1 = station.turnHistory.history.last()
        assertEquals(ConverseRole.harness, notice1.role)
        assertTrue(notice1.content.text.contains("fileTools"))
        assertTrue(notice1.content.text.contains("readFile"))
        assertTrue(notice1.content.text.contains("writeFile"))

        val visEvents1 = events.filterIsInstance<SuperPathVisibilityChanged>()
        assertEquals(1, visEvents1.size)
        assertEquals("fileTools", visEvents1[0].superPathName)
        assertEquals(listOf("readFile"), visEvents1[0].visiblePathNames)
        assertEquals(listOf("writeFile"), visEvents1[0].hiddenPathNames)
        assertEquals(listOf("writeFile"), visEvents1[0].newlyHidden)
        assertEquals(emptyList<String>(), visEvents1[0].newlyShown)

        // Repeated call with no change -> no duplicate notice or event
        station.syncSuperPathVisibilityNotices()
        assertEquals(1, station.turnHistory.history.size)
        assertEquals(1, events.filterIsInstance<SuperPathVisibilityChanged>().size)

        // Show writeFile -> emits second event + appends second notice
        sp.showPath("writeFile")
        station.syncSuperPathVisibilityNotices()
        assertEquals(2, station.turnHistory.history.size)
        val visEvents2 = events.filterIsInstance<SuperPathVisibilityChanged>()
        assertEquals(2, visEvents2.size)
        assertEquals(listOf("writeFile"), visEvents2[1].newlyShown)
        assertEquals(emptyList<String>(), visEvents2[1].newlyHidden)
    }

    @Test
    fun dslConfiguresDynamicSuperPathVisibilityAndStaticSchema()
    {
        var planMode = true
        val writeCount = IntArray(1)
        val station = pumpStation("super-dsl-dynamic") {
            judgeAgent = Pipeline()
            dispatchAgent = Pipeline()
            externalContextProvider = { mutableMapOf("planMode" to planMode) }
            superPath("fileTools") {
                description = "File tools"
                stealthHiddenPaths = false
                notifyOnVisibilityChange = true
                omitPathNamesFromSchema = true
                path("readFile") {
                    description = "Reads a file."
                    setExecutionFunction { _, _, _, _ -> MultimodalContent(text = "read ok") }
                }
                path("writeFile") {
                    description = "Writes a file."
                    availableWhen(reasonWhenHidden = "Plan mode active") { _, ctx ->
                        ctx["planMode"] != true
                    }
                    setExecutionFunction { _, _, _, _ ->
                        writeCount[0]++
                        MultimodalContent(text = "write ok")
                    }
                }
                path("adminDelete") {
                    description = "Deletes a file."
                    initiallyHidden = true
                    hiddenReason = "Locked by default"
                    setExecutionFunction { _, _, _, _ -> MultimodalContent(text = "deleted") }
                }
            }
        }

        val sp = station.getSuperPath("fileTools")!!
        assertTrue(sp.notifyOnVisibilityChange)
        assertTrue(sp.omitPathNamesFromSchema)
        assertFalse(sp.pathSchema.contains("One of:"), "DSL build must omit static path list when dynamic visibility is used")

        runBlocking {
            val invWriteDenied = sp.execute(MultimodalContent(text = """{"op":"invoke","pathName":"writeFile","args":{}}"""), station, null, "")
            assertEquals(0, writeCount[0])
            assertTrue(invWriteDenied.text.contains("Plan mode active"))

            val invAdminDenied = sp.execute(MultimodalContent(text = """{"op":"invoke","pathName":"adminDelete","args":{}}"""), station, null, "")
            assertTrue(invAdminDenied.text.contains("Locked by default"))

            planMode = false
            val invWriteAllowed = sp.execute(MultimodalContent(text = """{"op":"invoke","pathName":"writeFile","args":{}}"""), station, null, "")
            assertEquals(1, writeCount[0])
            assertEquals("write ok", invWriteAllowed.text)
        }
    }

    @Test
    fun stealthModeOmitsNewlyHiddenNamesFromProactiveHarnessNotice()
    {
        val station = buildTestStation().apply { setDispatchAgent(Pipeline()) }
        val sp = SuperPath().apply {
            pathName = "fileTools"
            stealthHiddenPaths = true
            notifyOnVisibilityChange = true
            addPath(innerPath("readFile"))
            addPath(innerPath("writeFile"))
        }
        station.addPath(sp)
        val events = mutableListOf<PumpStationEvent>()
        station.setEventObserver { events.add(it) }

        runBlocking { station.P2PInit() }
        sp.hidePath("writeFile")
        station.syncSuperPathVisibilityNotices()

        val notice = station.turnHistory.history.single()
        assertFalse(notice.content.text.contains("writeFile"), "stealth notice must not leak newly hidden path name; got: ${notice.content.text}")
        assertTrue(notice.content.text.contains("readFile"))

        val event = events.filterIsInstance<SuperPathVisibilityChanged>().single()
        assertEquals(listOf("writeFile"), event.newlyHidden)
    }

    @Test
    fun registeredAliasesResolveDescribeInvokeAndVisibilityWithoutPollutingSchemaOrList()
    {
        val station = buildTestStation().apply { setDispatchAgent(Pipeline()) }
        val writeCount = IntArray(1)
        val configuredStation = pumpStation("super-alias-test") {
            judgeAgent = Pipeline()
            dispatchAgent = Pipeline()
            superPath("skillTools") {
                description = "Skill tools"
                omitPathNamesFromSchema = false
                path("skill.load") {
                    description = "Load a skill"
                    schema = """{"type":"object","required":["name"],"properties":{"name":{"type":"string"}}}"""
                    aliases("pcp.tool.apex_skill_tool_load_1_0_0_abcdef", "apex.skill.load", "skill_load")
                    setExecutionFunction { content, _, _, _ ->
                        MultimodalContent(text = "LOADED:${content.text}")
                    }
                }
                path("skill.write") {
                    description = "Write a skill"
                    aliases("pcp.tool.apex_skill_tool_write_1_0_0_123456", "apex.skill.write")
                    setExecutionFunction { content, _, _, _ ->
                        writeCount[0]++
                        MultimodalContent(text = "WROTE:${content.text}")
                    }
                }
            }
        }

        val sp = configuredStation.getSuperPath("skillTools")!!
        val schema = sp.resolveProtocolSchema()
        assertTrue(schema.contains("One of: skill.load | skill.write"), "Expected clean canonical names in schema: $schema")
        assertFalse(schema.contains("pcp.tool."), "Aliases must not appear in protocol schema: $schema")
        assertFalse(schema.contains("apex.skill."), "Aliases must not appear in protocol schema: $schema")

        // Attempting to register an alias that shadows an existing canonical path is ignored
        sp.registerAlias("skill.write", "skill.load")

        runBlocking {
            val listRes = sp.execute(MultimodalContent(text = """{"op":"list"}"""), configuredStation, null, "")
            assertTrue(listRes.text.contains("skill.load") && listRes.text.contains("skill.write"))
            assertFalse(listRes.text.contains("pcp.tool."), "Aliases must not appear in op=list: ${listRes.text}")

            val descByAlias = sp.execute(
                MultimodalContent(text = """{"op":"describe","pathName":"apex.skill.load"}"""),
                configuredStation,
                null,
                ""
            )
            assertTrue(descByAlias.text.contains("skill.load"), "describe via alias must resolve canonical path: ${descByAlias.text}")

            val invByHashedAlias = sp.execute(
                MultimodalContent(
                    text = """{"op":"invoke","pathName":"pcp.tool.apex_skill_tool_load_1_0_0_abcdef","args":{"name":"tpipe"}}"""
                ),
                configuredStation,
                null,
                ""
            )
            assertEquals("""LOADED:{"name":"tpipe"}""", invByHashedAlias.text)

            // Non-shadowing guarantee: canonical "skill.write" still routes to skill.write
            val invWrite = sp.execute(
                MultimodalContent(text = """{"op":"invoke","pathName":"skill.write","args":{"name":"x"}}"""),
                configuredStation,
                null,
                ""
            )
            assertEquals(1, writeCount[0])
            assertTrue(invWrite.text.startsWith("WROTE:"))

            // Visibility controls accept aliases (hidePath via hashed alias hides canonical skill.write too)
            assertTrue(sp.hidePath("pcp.tool.apex_skill_tool_write_1_0_0_123456", reason = "Plan mode"))
            assertFalse(sp.isPathVisible("skill.write", configuredStation))
            assertFalse(sp.isPathVisible("apex.skill.write", configuredStation))

            val deniedViaAlias = sp.execute(
                MultimodalContent(text = """{"op":"invoke","pathName":"apex.skill.write","args":{"name":"x"}}"""),
                configuredStation,
                null,
                ""
            )
            assertEquals(1, writeCount[0], "Hidden path must be denied when invoked via alias")
            assertTrue(deniedViaAlias.text.contains("Plan mode"), "Expected denial reason, got: ${deniedViaAlias.text}")

            assertTrue(sp.showPath("apex.skill.write"))
            assertTrue(sp.isPathVisible("skill.write", configuredStation))

            // setVisiblePaths also resolves aliases
            sp.setVisiblePaths(listOf("skill_load"), hiddenReason = "Only load allowed")
            assertTrue(sp.isPathVisible("skill.load", configuredStation))
            assertFalse(sp.isPathVisible("skill.write", configuredStation))
            sp.showPath("skill.write")

            // Strict envelope parsing remains unchanged: omitted op still falls through to sniff
            val omittedOp = sp.execute(
                MultimodalContent(text = """{"pathName":"skill.load","args":{"name":"tpipe"}}"""),
                configuredStation,
                null,
                ""
            )
            assertTrue(omittedOp.text.contains("Available paths in 'skillTools'"), "Omitted op must still fall through to sniff/list: ${omittedOp.text}")
        }
        assertNotNull(station)
    }
}
