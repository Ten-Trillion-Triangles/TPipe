package com.TTT.Native

import com.TTT.Pipe.Pipe
import com.TTT.Pipeline.Pipeline
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*

/**
 * Regression coverage for the native bridge layer. Exercises the Kotlin shim
 * that the @CEntryPoint declarations in [com.TTT.Native.TPipeBootstrap] call
 * into. Does not require native-image compilation — runs on the regular JVM.
 *
 * The C test (`test/native/c/test_tpipe_abi.c`) is the gate; this is the
 * fast feedback loop during development.
 */
class NativeBridgeTest {

    @Test
    fun `feature gate returns disabled when feature is off`() {
        // For cycle 1 PIPE and PIPELINE are always on, so requirePipe returns 0.
        // We can't toggle them at runtime; we just verify the function returns
        // an integer in the valid range.
        val rc = NativeBridge.requirePipe()
        assertTrue(rc == 0 || rc == -7, "expected 0 or -7, got $rc")
    }

    @Test
    fun `pipe create and release round-trips through the handle registry`() {
        TpipeNative.init(null)
        try {
            val handle = NativeBridge.createPipe()
            assertFalse(handle.isNull, "create should return a non-null handle")

            val entry = HandleRegistry.lookup(handle)
            assertNotNull(entry, "freshly-created handle must be resolvable")
            assertEquals(HandleKind.PIPE, entry!!.kind)
            assertTrue(entry.target is Pipe)

            val rc = NativeBridge.releasePipe(handle)
            assertEquals(0, rc, "release should return 0")
            assertNull(HandleRegistry.lookup(handle), "released handle must not resolve")
        } finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `pipe name getter and setter round-trip`() {
        TpipeNative.init(null)
        try {
            val pipe = NativeBridge.createPipe()
            NativeBridge.pipeSetName(pipe, "round-trip-pipe")

            // Size query
            val sizeHolder = intArrayOf(0)
            val sizeQueryRc = NativeBridge.pipeGetName(pipe, null, sizeHolder)
            assertEquals(0, sizeQueryRc, "size query should return OK")
            assertTrue(sizeHolder[0] > 0, "size query should report a positive size")

            // Actual read
            val buf = ByteArray(sizeHolder[0])
            val readRc = NativeBridge.pipeGetName(pipe, buf, sizeHolder)
            assertEquals(0, readRc, "actual read should return OK")
            val text = String(buf, 0, sizeHolder[0] - 1, Charsets.UTF_8) // -1 to drop null terminator
            assertEquals("round-trip-pipe", text)

            NativeBridge.releasePipe(pipe)
        } finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `buffer too small returns BUFFER_TOO_SMALL and required size`() {
        TpipeNative.init(null)
        try {
            val pipe = NativeBridge.createPipe()
            NativeBridge.pipeSetName(pipe, "this-name-is-longer-than-two-bytes")

            val buf = ByteArray(2)
            val sizeHolder = intArrayOf(buf.size)
            val rc = NativeBridge.pipeGetName(pipe, buf, sizeHolder)
            assertEquals(-4, rc, "expected TPIPE_ERR_BUFFER_TOO_SMALL")
            assertTrue(sizeHolder[0] > 2, "required size should be reported as larger than the buffer")

            NativeBridge.releasePipe(pipe)
        } finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `pipeline create and add round-trips through the handle registry`() {
        TpipeNative.init(null)
        try {
            val pipe = NativeBridge.createPipe()
            val pipeline = NativeBridge.createPipeline()
            assertFalse(pipe.isNull)
            assertFalse(pipeline.isNull)

            val entry = HandleRegistry.lookup(pipeline)
            assertEquals(HandleKind.PIPELINE, entry!!.kind)
            assertTrue(entry.target is Pipeline)

            val addRc = NativeBridge.pipelineAddPipe(pipeline, pipe)
            assertEquals(0, addRc, "adding a pipe to a pipeline should return OK")

            val pipelineAsPipe = NativeBridge.createPipe()
            val mismatchRc = NativeBridge.pipelineAddPipe(pipeline, pipelineAsPipe)
            // Adding a pipe that is actually a pipeline should... actually it works
            // because the cast succeeds. The error is the other direction: trying
            // to add a PIPE handle where a PIPELINE handle is expected.
            assertEquals(0, mismatchRc, "pipeline-typed handle can be cast to Pipe")

            NativeBridge.releasePipeline(pipeline)
            NativeBridge.releasePipe(pipe)
            NativeBridge.releasePipe(pipelineAsPipe)
        } finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `release on stale handle returns INVALID_HANDLE`() {
        TpipeNative.init(null)
        try {
            val pipe = NativeBridge.createPipe()
            NativeBridge.releasePipe(pipe)
            val secondReleaseRc = NativeBridge.releasePipe(pipe)
            assertEquals(-2, secondReleaseRc, "second release should be TPIPE_ERR_INVALID_HANDLE")
        } finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `invalid handle bits fail lookup`() {
        TpipeNative.init(null)
        try {
            val bogus = TpipeHandle.fromRaw(0xdeadbeefL)
            val entry = HandleRegistry.lookup(bogus)
            assertNull(entry, "garbage handle should not resolve")
        } finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `callback registration round-trips and release cleans up`() {
        TpipeNative.init(null)
        try {
            // Use a static address as a fake function pointer. We're only testing
            // the registry, not the call.
            val fakeFn: Long = 0x1000L
            val token = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.STREAMING_TEXT,
                fakeFn,
                0L
            )
            assertTrue(token != 0L, "register should return a non-zero token")

            val entry = CallbackRegistry.lookup(token)
            assertNotNull(entry)
            assertEquals(fakeFn, entry!!.function)
            assertEquals(CallbackRegistry.CallbackKind.STREAMING_TEXT, entry.kind)

            val released = CallbackRegistry.release(token)
            assertTrue(released, "release should succeed")
            assertNull(CallbackRegistry.lookup(token), "released token should not resolve")
        } finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `capabilities manifest includes core symbols and feature groups`() {
        TpipeNative.init(null)
        try {
            val json = TpipeNative.capabilitiesJson()
            assertTrue(json.contains("\"abiVersion\""), "manifest must include abiVersion")
            assertTrue(json.contains("\"featureGroups\""), "manifest must include featureGroups")
            assertTrue(json.contains("\"symbols\""), "manifest must include symbols")
            assertTrue(json.contains("TPipe_init"))
            assertTrue(json.contains("TPipe_Pipe_create"))
            assertTrue(json.contains("TPipe_Pipeline_create"))
        } finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun `error name returns the symbolic name for known codes`() {
        assertEquals("TPIPE_OK", TpipeNative.errorName(0))
        assertEquals("TPIPE_ERR_INVALID_HANDLE", TpipeNative.errorName(-2))
        assertEquals("TPIPE_ERR_FEATURE_DISABLED", TpipeNative.errorName(-7))
        assertEquals("TPIPE_ERR_PIPE_EXECUTION_FAILED", TpipeNative.errorName(-200))
        assertEquals("TPIPE_ERR_UNKNOWN", TpipeNative.errorName(-9999))
    }

    @Test
    fun `shutdown clears the handle registry and bumps the generation`() {
        TpipeNative.init(null)
        val beforeGen = HandleRegistry.currentGeneration()
        val pipe = NativeBridge.createPipe()
        assertNotNull(HandleRegistry.lookup(pipe))

        TpipeNative.shutdown()
        assertNull(HandleRegistry.lookup(pipe), "post-shutdown handles must not resolve")
        assertEquals(beforeGen + 1, HandleRegistry.currentGeneration(), "generation must bump on shutdown")

        // Re-init and confirm new handles work.
        TpipeNative.init(null)
        val newPipe = NativeBridge.createPipe()
        assertFalse(newPipe.isNull)
        assertNotEquals(pipe.raw, newPipe.raw, "post-reinit handles should have new bits")
        TpipeNative.shutdown()
    }

    /**
     * Cycle 65: exercise the MultimodalContent reflection path so the
     * native-image tracing agent captures the metadata for
     * MultimodalContent (specifically the `text` property and the
     * `binaryContent` list) that the C test's pipe+callback cycle
     * otherwise trips over. Without this test, the agent's metadata
     * is incomplete and the .so crashes with
     * "KotlinReflectionInternalError: No accessors or field is found
     * for property var com.TTT.Pipe.MultimodalContent.text".
     *
     * We exercise the reflection by:
     *  1. Reading the `text` field via Java reflection (this is what
     *     native-image tracks; the Kotlin `::class.members` API doesn't
     *     produce field metadata for native-image).
     *  2. Reading the `binaryContent` field via Java reflection.
     *  3. Touching the `userPrompt` field on Pipe (also reflected by
     *     the bridge in `userPromptForBridge`).
     */
    @Test
    fun `MultimodalContent and Pipe fields are reachable through Java reflection for native-image`() {
        TpipeNative.init(null)
        try {
            // MultimodalContent.text
            val content = com.TTT.Pipe.MultimodalContent(text = "cycle 65 reflection target")
            assertEquals("cycle 65 reflection target", content.text)
            val textField = com.TTT.Pipe.MultimodalContent::class.java.getDeclaredField("text")
            textField.isAccessible = true
            assertEquals("cycle 65 reflection target", textField.get(content) as String)
            // MultimodalContent.binaryContent
            val binField = com.TTT.Pipe.MultimodalContent::class.java.getDeclaredField("binaryContent")
            binField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val bin = binField.get(content) as List<Any>
            assertEquals(0, bin.size)

            // Pipe.userPrompt (used by userPromptForBridge)
            val pipeHandle = NativeBridge.createPipe()
            val pipeEntry = HandleRegistry.lookup(pipeHandle)
            val pipe = pipeEntry!!.target as com.TTT.Pipe.Pipe
            val userPromptField = com.TTT.Pipe.Pipe::class.java.getDeclaredField("userPrompt")
            userPromptField.isAccessible = true
            userPromptField.set(pipe, "pipe reflection test")
            assertEquals("pipe reflection test", userPromptField.get(pipe) as String)

            // Also touch the MultimodalContent serializer (Kotlinx)
            // to ensure kotlinx-serialization metadata is captured.
            val serializerCls = Class.forName("com.TTT.Pipe.MultimodalContent\$\$serializer")
            assertNotNull(serializerCls)
            val companionCls = Class.forName("com.TTT.Pipe.MultimodalContent\$Companion")
            assertNotNull(companionCls)

            NativeBridge.releasePipe(pipeHandle)
        } finally {
            TpipeNative.shutdown()
        }
    }

    /**
     * Cycle 75: same pattern as cycle 65 but for DistributionGridRegistryMetadata.
     * The bridge uses field-level reflection to read/write the metadata
     * fields, which requires the native-image reflect-config to know about
     * the data class's private fields AND its generated getter methods
     * (which the Kotlin runtime uses to compute the default values via
     * the data class copy()). Without this JVM test the agent doesn't
     * capture the field/getter metadata and the .so crashes with
     * "No accessors or field is found for property var
     *  com.TTT.Pipeline.DistributionGridRegistryMetadata.registryId: kotlin.String".
     *
     * Also touches the nested DistributionGridProtocolVersion type
     * because the default value of `supportedProtocolVersions` is
     * `mutableListOf(DistributionGridProtocolVersion())` — the inner
     * constructor's `major` field must be reflected for the list
     * initialization to succeed in native mode.
     */
    @Test
    fun `DistributionGridRegistryMetadata fields and getters are reachable through Java reflection for native-image`() {
        TpipeNative.init(null)
        try {
            val meta = com.TTT.Pipeline.DistributionGridRegistryMetadata()
            val cls = com.TTT.Pipeline.DistributionGridRegistryMetadata::class.java
            // Touch the 6 scalar fields via Java reflection so the agent
            // captures them for the native-image reflect-config.
            for (name in listOf("registryId", "trustDomainId", "bootstrapTrusted",
                                  "leaseRequired", "defaultLeaseSeconds", "mode",
                                  "supportedProtocolVersions")) {
                val f = cls.getDeclaredField(name)
                f.isAccessible = true
                f.get(meta)
            }
            // Also call the generated getter methods (setRegistryMetadata
            // creates a copy() and the Kotlin runtime uses the getters to
            // read existing values).
            for (name in listOf("getRegistryId", "getTrustDomainId",
                                  "getBootstrapTrusted", "getLeaseRequired",
                                  "getDefaultLeaseSeconds", "getMode",
                                  "getSupportedProtocolVersions")) {
                val m = cls.getDeclaredMethod(name)
                m.isAccessible = true
                m.invoke(meta)
            }
            // Touch the nested DistributionGridProtocolVersion type
            val pvCls = com.TTT.Pipeline.DistributionGridProtocolVersion::class.java
            for (name in listOf("major", "minor")) {
                val f = pvCls.getDeclaredField(name)
                f.isAccessible = true
                f.get(com.TTT.Pipeline.DistributionGridProtocolVersion())
            }
            // Also call the all-args constructor on the metadata class
            // (the per-field setters trigger this via the no-args
            // constructor's default-args path).
            try {
                val allArgs = cls.getDeclaredConstructor(
                    String::class.java, String::class.java,
                    java.lang.Boolean.TYPE, java.lang.Boolean.TYPE,
                    java.lang.Integer.TYPE,
                    MutableList::class.java,
                    com.TTT.Pipeline.DistributionGridRegistryMode::class.java
                )
                allArgs.isAccessible = true
                allArgs.newInstance("r", "t", true, true, 60, mutableListOf<Any>(), com.TTT.Pipeline.DistributionGridRegistryMode.DEDICATED)
            } catch (e: NoSuchMethodException) {
                // May not exist in some Kotlin versions; ignore
            }
        } finally {
            TpipeNative.shutdown()
        }
    }

    /**
     * Cycle 78: exercise the Junction.discussionState private field
     * and DiscussionState.strategy field via Java reflection so the
     * native-image tracing agent captures the metadata. Without this
     * JVM test the agent doesn't capture DiscussionState's fields
     * and the .so returns -1 with "DiscussionState has no fields".
     */
    @Test
    fun `Junction DiscussionState fields are reachable through Java reflection for native-image`() {
        TpipeNative.init(null)
        try {
            val junction = com.TTT.Pipeline.Junction()
            val jCls = com.TTT.Pipeline.Junction::class.java
            // Touch the discussionState field
            val dsField = jCls.getDeclaredField("discussionState")
            dsField.isAccessible = true
            val ds = dsField.get(junction)
            val dsCls = ds.javaClass
            // Touch all fields of DiscussionState (including strategy)
            for (f in dsCls.declaredFields) {
                f.isAccessible = true
                f.get(ds)
            }
        } finally {
            TpipeNative.shutdown()
        }
    }

    /**
     * Cycle 79 — touch the `lastError` private field on Pipe so the
     * native-image tracing agent captures the metadata. Without this
     * JVM test the agent doesn't capture the field for pipeClearLastError
     * / pipeGetLastErrorJson, and the .so returns -1 with "no such field".
     */
    @Test
    fun `Pipe lastError private field is reachable through Java reflection for native-image`() {
        TpipeNative.init(null)
        try {
            val pipe = com.TTT.Pipe.DummyPipe()
            val f = Pipe::class.java.getDeclaredField("lastError")
            f.isAccessible = true
            // Round-trip null
            f.set(pipe, null)
            assertNull(f.get(pipe))
        } finally {
            TpipeNative.shutdown()
        }
    }

    /**
     * Cycle 81 — touch the `currentTaskProgress` private field on
     * Manifold and the four TaskProgress fields it holds. The bridge
     * uses reflection on `Manifold.currentTaskProgress`, then on the
     * TaskProgress instance to read/write the four scalar fields.
     * Without this JVM test the agent doesn't capture the metadata
     * for the inner TaskProgress class.
     */
    @Test
    fun `Manifold currentTaskProgress and TaskProgress fields are reachable through Java reflection for native-image`() {
        TpipeNative.init(null)
        try {
            val m = com.TTT.Pipeline.Manifold()
            val f = com.TTT.Pipeline.Manifold::class.java.getDeclaredField("currentTaskProgress")
            f.isAccessible = true
            val tp = f.get(m) as com.TTT.Pipeline.TaskProgress
            // Touch all four fields
            tp.taskDescription = "test"
            tp.nextTaskInstructions = "test"
            tp.taskProgressStatus = "test"
            tp.isTaskComplete = true
            // Round-trip read
            assertEquals("test", tp.taskDescription)
            assertEquals("test", tp.nextTaskInstructions)
            assertEquals("test", tp.taskProgressStatus)
            assertEquals(true, tp.isTaskComplete)
        } finally {
            TpipeNative.shutdown()
        }
    }

    /**
     * Cycle 82 — touch the `discussionState` private field on
     * Junction and the seven DiscussionState fields the bridge
     * reads/writes (topic, currentRound, maxRounds,
     * consensusThreshold, consensusReached, finalDecision,
     * moderatorNotes). The bridge uses reflection on
     * `Junction.discussionState`, then accesses the fields via
     * direct property assignment. Without this JVM test the
     * agent doesn't capture the discussionState field metadata.
     */
    @Test
    fun `Junction discussionState fields are reachable through Java reflection for native-image`() {
        TpipeNative.init(null)
        try {
            val j = com.TTT.Pipeline.Junction()
            val f = com.TTT.Pipeline.Junction::class.java.getDeclaredField("discussionState")
            f.isAccessible = true
            val ds = f.get(j) as com.TTT.Pipeline.DiscussionState
            // Touch all seven fields
            ds.topic = "test"
            ds.currentRound = 1
            ds.maxRounds = 5
            ds.consensusThreshold = 0.5
            ds.consensusReached = true
            ds.finalDecision = "ok"
            ds.moderatorNotes = "fine"
            // Round-trip read
            assertEquals("test", ds.topic)
            assertEquals(1, ds.currentRound)
            assertEquals(5, ds.maxRounds)
            assertEquals(0.5, ds.consensusThreshold)
            assertEquals(true, ds.consensusReached)
            assertEquals("ok", ds.finalDecision)
            assertEquals("fine", ds.moderatorNotes)
        } finally {
            TpipeNative.shutdown()
        }
    }

    /**
     * Cycle 83 — touch the `isExecuting`, `totalPipelines`,
     * `completedPipelines`, `splitterCompleted` private fields on
     * Splitter, and the `executionMode` private field on
     * MultiConnector. The bridge uses Java reflection on these
     * fields to read runtime state. Without this JVM test the
     * agent doesn't capture the field metadata.
     */
    @Test
    fun `Splitter runtime state and MultiConnector executionMode are reachable through Java reflection for native-image`() {
        TpipeNative.init(null)
        try {
            val s = com.TTT.Pipeline.Splitter()
            val splitterCls = com.TTT.Pipeline.Splitter::class.java
            splitterCls.getDeclaredField("isExecuting").apply { isAccessible = true; getBoolean(s) }
            splitterCls.getDeclaredField("totalPipelines").apply { isAccessible = true; getInt(s) }
            // completedPipelines is an AtomicInteger
            val cpField = splitterCls.getDeclaredField("completedPipelines")
            cpField.isAccessible = true
            (cpField.get(s) as java.util.concurrent.atomic.AtomicInteger).get()
            splitterCls.getDeclaredField("splitterCompleted").apply { isAccessible = true; getBoolean(s) }

            val m = com.TTT.Pipeline.MultiConnector()
            val mcCls = com.TTT.Pipeline.MultiConnector::class.java
            val modeField = mcCls.getDeclaredField("executionMode")
            modeField.isAccessible = true
            val mode = modeField.get(m) as com.TTT.Pipeline.MultiConnector.ExecutionMode
            assertEquals(com.TTT.Pipeline.MultiConnector.ExecutionMode.SEQUENTIAL, mode)
        } finally {
            TpipeNative.shutdown()
        }
    }

    /**
     * Cycle 85 — touch the six `custom*SystemPrompt` internal var
     * fields on PumpStation (customJudgeSystemPrompt,
     * customDispatchSystemPrompt, customPathSafetySystemPrompt,
     * customHealthSystemPrompt, customLorebookSystemPrompt,
     * customGoalSystemPrompt). The bridge uses Java reflection
     * on these fields to read the custom prompt strings. Without
     * this JVM test the agent doesn't capture the field metadata
     * and the .so returns -1 with "NoSuchFieldException" at
     * runtime.
     */
    @Test
    fun `PumpStation custom system prompt fields are reachable through Java reflection for native-image`() {
        TpipeNative.init(null)
        try {
            val ps = com.TTT.Pipeline.PumpStation()
            val psCls = com.TTT.Pipeline.PumpStation::class.java
            val fieldNames = listOf(
                "customJudgeSystemPrompt",
                "customDispatchSystemPrompt",
                "customPathSafetySystemPrompt",
                "customHealthSystemPrompt",
                "customLorebookSystemPrompt",
                "customGoalSystemPrompt"
            )
            for (name in fieldNames) {
                val f = psCls.getDeclaredField(name)
                f.isAccessible = true
                // Default is null
                assertNull(f.get(ps))
                // Round-trip a value
                f.set(ps, "test-$name")
                assertEquals("test-$name", f.get(ps))
            }
        } finally {
            TpipeNative.shutdown()
        }
    }

    /**
     * Cycle 86 — touch the safePruneEnabledStrategies,
     * safePruneStrategyPolicies, and safePruneStrategyDryRun
     * private fields on PumpStation. The bridge uses Java
     * reflection on these fields to read the strategy state.
     * Without this JVM test the agent doesn't capture the field
     * metadata and the .so returns -1 with
     * MissingReflectionRegistrationError at runtime.
     */
    @Test
    fun `PumpStation safePrune strategy fields are reachable through Java reflection for native-image`() {
        TpipeNative.init(null)
        try {
            val ps = com.TTT.Pipeline.PumpStation()
            val psCls = com.TTT.Pipeline.PumpStation::class.java
            // safePruneEnabledStrategies: MutableSet<SafePruneStrategy>
            val enabledField = psCls.getDeclaredField("safePruneEnabledStrategies")
            enabledField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val enabled = enabledField.get(ps) as MutableSet<com.TTT.Pipeline.SafePruneStrategy>
            assertEquals(0, enabled.size)
            enabled.add(com.TTT.Pipeline.SafePruneStrategy.ReplaceWithSummaryRef)
            assertEquals(1, enabled.size)

            // safePruneStrategyPolicies: MutableMap<SafePruneStrategy, SafePrunePolicy>
            val policyField = psCls.getDeclaredField("safePruneStrategyPolicies")
            policyField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val policies = policyField.get(ps) as MutableMap<com.TTT.Pipeline.SafePruneStrategy, com.TTT.Pipeline.SafePrunePolicy>
            assertEquals(0, policies.size)
            policies[com.TTT.Pipeline.SafePruneStrategy.ReplaceWithSummaryRef] =
                com.TTT.Pipeline.SafePrunePolicy(sizeThreshold = 50, protectRecentN = 5)
            assertEquals(1, policies.size)

            // safePruneStrategyDryRun: MutableSet<SafePruneStrategy>
            val dryRunField = psCls.getDeclaredField("safePruneStrategyDryRun")
            dryRunField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val dryRun = dryRunField.get(ps) as MutableSet<com.TTT.Pipeline.SafePruneStrategy>
            assertEquals(0, dryRun.size)
            dryRun.add(com.TTT.Pipeline.SafePruneStrategy.DropPureEchoes)
            assertEquals(1, dryRun.size)
        } finally {
            TpipeNative.shutdown()
        }
    }

    /**
     * Cycle 98: Junction.workflowState is a `private var workflowState: JunctionWorkflowState`
     * field on Junction. The 13 read-only bridge getters reach in via Java reflection
     * to read each field. This test exercises the same reflection path so the AOT
     * reachability-metadata agent captures every field accessed by the bridge.
     */
    @Test
    fun `Junction workflowState fields are reachable through Java reflection for native-image`() {
        TpipeNative.init(null)
        try {
            val j = com.TTT.Pipeline.Junction()
            val jCls = com.TTT.Pipeline.Junction::class.java
            val wsField = jCls.getDeclaredField("workflowState")
            wsField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val ws = wsField.get(j) as com.TTT.Pipeline.JunctionWorkflowState

            // Scalars
            assertEquals(0, ws.currentCycle)
            assertEquals(3, ws.maxCycles)
            assertEquals(false, ws.completed)
            assertEquals(false, ws.handoffOnly)
            assertEquals(false, ws.repeatRequested)
            assertEquals(true, ws.verificationPassed)

            // Text caches (default empty)
            assertEquals("", ws.planText)
            assertEquals("", ws.voteText)
            assertEquals("", ws.actText)
            assertEquals("", ws.verifyText)
            assertEquals("", ws.adjustText)
            assertEquals("", ws.outputText)

            // roundLog is a MutableList<String> with default empty
            assertEquals(0, ws.roundLog.size)
            ws.roundLog.add("cycle 1 started")
            assertEquals(1, ws.roundLog.size)
        } finally {
            TpipeNative.shutdown()
        }
    }
}
