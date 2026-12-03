package com.TTT.Native

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * JVM-side coverage for the 17 C entrypoints added by the sweep-gap closure.
 *
 * Each test exercises the same [com.TTT.Native.NativeBridge] route that its
 * `TPipe_*` entrypoint delegates to, so a green suite proves the C surface is
 * wired to a real JVM implementation rather than a stub.
 *
 * The 17 routes are:
 *  - P2P recursive streaming-callback removal trio (3)
 *  - Util semantic-compression corpus audit (1)
 *  - Secure scope-aware memory-introspection tool family (11)
 *  - ContextAccess denial-reason enumeration (2)
 */
class SweepGapClosureAbiTest
{
    /** Read a bridge string-out route with the two-pass size-then-copy idiom. */
    private fun readNativeString(reader: (ByteArray?, IntArray) -> Int): String
    {
        val size = intArrayOf(0)
        assertEquals(0, reader(null, size))
        val buffer = ByteArray(size[0])
        assertEquals(0, reader(buffer, size))
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    /**
     * The recursive streaming-callback trio: a concrete Pipe reports that it
     * supports callback-specific removal (returns 1) while a bare
     * P2PInterface does not (returns 0). set/remove/clear no-op on the bare
     * impl but still report success; zero or unregistered tokens are
     * rejected with -5 before touching the JVM. (The genuine install→detach
     * round-trip is covered by the pipeline round-trip test, because `Pipe`
     * itself does not override the recursive `set` propagation.)
     */
    @Test
    fun `P2P streaming-callback trio supports removal on concrete pipes`()
    {
        assumeTrue(TpipeAbiFeature.P2P && TpipeAbiFeature.CALLBACKS, "the P2P/callback feature groups are disabled")
        TpipeNative.init(null)
        try {
            val bare = p2pInterfaceCreate()
            assertNotEquals(0L, bare.raw, "a created P2PInterface handle must be non-null")
            assertEquals(0, p2pInterfaceSupportsStreamingCallbackRemoval(bare))

            val pipe = NativeBridge.createPipe()
            assertNotEquals(0L, pipe.raw, "a created Pipe handle must be non-null")
            assertEquals(1, p2pInterfaceSupportsStreamingCallbackRemoval(pipe))

            val token = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.STREAMING_TEXT,
                0x2000L,
                0L,
            )
            try {
                // No-op on the bare P2P impl but must still report success.
                assertEquals(0, p2pInterfaceSetStreamingCallbackRecursive(bare, token))
                assertEquals(0, p2pInterfaceRemoveStreamingCallbackRecursive(bare, token))
                assertEquals(0, p2pInterfaceClearStreamingCallbacksRecursive(bare))

                // Standalone Pipe: set is not overridden (interface default
                // no-op), so nothing is installed/detached — the route still
                // reports OK. The genuine install->detach proof is the
                // pipeline round-trip test below.
                assertEquals(0, p2pInterfaceSetStreamingCallbackRecursive(pipe, token))
                assertEquals(0, p2pInterfaceRemoveStreamingCallbackRecursive(pipe, token))
                assertEquals(0, p2pInterfaceClearStreamingCallbacksRecursive(pipe))

                // A zero token is rejected before any JVM work.
                assertEquals(-5, p2pInterfaceRemoveStreamingCallbackRecursive(pipe, 0L))
                assertEquals(-5, p2pInterfaceSetStreamingCallbackRecursive(bare, 0L))
            }

            finally {
                assertTrue(CallbackRegistry.release(token))
            }
            // An unregistered token is rejected with -5.
            assertEquals(-5, p2pInterfaceRemoveStreamingCallbackRecursive(pipe, 0xdeadbeefL))

            assertEquals(0, p2pInterfaceRelease(bare))
            assertEquals(0, NativeBridge.releasePipe(pipe))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    /**
     * The semantic-compression corpus audit reports token savings and residual
     * phrase/token candidates. Malformed inputs JSON is a validation error (-5);
     * an empty corpus yields a zero-count report.
     */
    @Test
    fun `semantic-compression corpus audit reports token savings`()
    {
        assumeTrue(TpipeAbiFeature.PIPE, "the pipe feature group is disabled")
        TpipeNative.init(null)
        try {
            val inputs = """["the quick brown fox jumps over the lazy dog", "the quick brown fox"]"""
            val reportJson = readNativeString { buffer, size ->
                NativeBridge.utilityAuditSemanticCompressionCorpus(
                    inputs.toByteArray(Charsets.UTF_8),
                    ByteArray(0),
                    2, 5, 10,
                    buffer, size,
                )
            }

            val report = Json.parseToJsonElement(reportJson).jsonObject
            assertEquals(2, report["inputCount"]?.jsonPrimitive?.content?.toInt())
            assertTrue(report.containsKey("rawTokenCount"))
            assertTrue(report.containsKey("compressedTokenCount"))
            assertTrue(report.containsKey("tokenSavings"))
            assertTrue(report.containsKey("residualPhrases"))
            assertTrue(report.containsKey("residualTokens"))

            // Malformed inputs JSON is a validation error, not a crash.
            val malformed = intArrayOf(0)
            assertEquals(
                -5,
                NativeBridge.utilityAuditSemanticCompressionCorpus(
                    "not-a-json-array".toByteArray(Charsets.UTF_8),
                    ByteArray(0),
                    2, 5, 10,
                    null, malformed,
                ),
            )

            // An empty corpus is a valid zero-count report.
            val empty = Json.parseToJsonElement(readNativeString { buffer, size ->
                NativeBridge.utilityAuditSemanticCompressionCorpus(
                    "[]".toByteArray(Charsets.UTF_8),
                    ByteArray(0),
                    2, 5, 10,
                    buffer, size,
                )
            }).jsonObject
            assertEquals(0, empty["inputCount"]?.jsonPrimitive?.content?.toInt())
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    /**
     * The secure scope-aware memory-introspection tools honor the JVM access
     * leash: under a deny-all scope every read returns empty/null and every
     * write is denied (0). [registerAndEnable] binds the secure_* PCP options
     * onto a retained context so C can invoke them through the dispatcher.
     */
    @Test
    fun `secure memory tools surface typed scope behavior and register PCP options`()
    {
        assumeTrue(TpipeAbiFeature.MEMORY, "the memory feature group is disabled")
        val previousRemoteEnabled = com.TTT.Config.TPipeConfig.remoteMemoryEnabled
        val previousRemoteGlobal = com.TTT.Config.TPipeConfig.useRemoteMemoryGlobally
        TpipeNative.init(null)
        try {
            com.TTT.Config.TPipeConfig.remoteMemoryEnabled = false
            com.TTT.Config.TPipeConfig.useRemoteMemoryGlobally = false

            val pageKey = "abi-secure-tools-${java.util.UUID.randomUUID()}"
            val window = com.TTT.Context.ContextWindow().apply {
                addLoreBookEntry(
                    key = "Sapphire",
                    value = "A cobalt crystal is hidden here.",
                    weight = 8,
                )
                contextElements += "The crystal vault is below the old bridge."
            }

            com.TTT.Context.ContextBank.emplace(pageKey, window, com.TTT.Context.StorageMode.MEMORY_ONLY, skipRemote = true)

            try {
                val denyAll = com.TTT.Context.MemoryIntrospectionConfig(
                    allowedPageKeys = mutableSetOf(),
                    allowPageCreation = false,
                    allowRead = false,
                    allowWrite = false,
                )
                com.TTT.Context.MemoryIntrospection.withScope(denyAll) {
                    assertEquals(
                        "[]",
                        readNativeString { b, s -> NativeBridge.secureMemoryIntrospectionToolsListPageKeysJson(b, s) },
                    )
                    assertEquals(
                        "null",
                        readNativeString { b, s -> NativeBridge.secureMemoryIntrospectionToolsGetLorebookEntryJson(
                            """{"pageKey":"$pageKey","key":"Sapphire"}""".toByteArray(Charsets.UTF_8), b, s) },
                    )
                    assertEquals(
                        "{}",
                        readNativeString { b, s -> NativeBridge.secureMemoryIntrospectionToolsGetLorebookJson(
                            pageKey.toByteArray(Charsets.UTF_8), b, s) },
                    )
                    assertEquals(
                        "[]",
                        readNativeString { b, s -> NativeBridge.secureMemoryIntrospectionToolsQueryLorebookJson(
                            """{"pageKey":"$pageKey","query":"cobalt"}""".toByteArray(Charsets.UTF_8), b, s) },
                    )
                    assertEquals(
                        "[]",
                        readNativeString { b, s -> NativeBridge.secureMemoryIntrospectionToolsSimulateLorebookTriggerJson(
                            """{"pageKey":"$pageKey","text":"A flash of azure light"}""".toByteArray(Charsets.UTF_8), b, s) },
                    )
                    val search = Json.parseToJsonElement(readNativeString { b, s ->
                        NativeBridge.secureMemoryIntrospectionToolsSearchMemoryJson(
                            """{"pageKey":"$pageKey","query":"crystal"}""".toByteArray(Charsets.UTF_8), b, s)
                    }).jsonObject
                    assertEquals(0, search["lorebookMatches"]?.jsonArray?.size)
                    assertEquals(0, search["elementMatches"]?.jsonArray?.size)
                    assertEquals(
                        "null",
                        readNativeString { b, s -> NativeBridge.secureMemoryIntrospectionToolsGetTodoListJson(
                            pageKey.toByteArray(Charsets.UTF_8), b, s) },
                    )
                    // Writes are denied by the leash, so they report 0 without touching the bank.
                    assertEquals(
                        0,
                        NativeBridge.secureMemoryIntrospectionToolsUpdateLorebookEntryJson(
                            """{"pageKey":"$pageKey","entry":{"key":"Sapphire","value":"x"}}""".toByteArray(Charsets.UTF_8),
                        ),
                    )
                    assertEquals(
                        0,
                        NativeBridge.secureMemoryIntrospectionToolsDeleteLorebookEntryJson(
                            """{"pageKey":"$pageKey","key":"Sapphire"}""".toByteArray(Charsets.UTF_8),
                        ),
                    )
                    assertEquals(
                        0,
                        NativeBridge.secureMemoryIntrospectionToolsUpdateTodoListJson(
                            """{"pageKey":"$pageKey","todoList":{"tasks":{"tasks":[]}}}""".toByteArray(Charsets.UTF_8),
                        ),
                    )
                }

                // registerAndEnable binds the secure_* PCP options onto a retained context.
                val pcp = NativeBridge.createPcpContext()
                try {
                    assertEquals(0, NativeBridge.secureMemoryIntrospectionToolsRegisterAndEnable(TpipeHandle.fromRaw(pcp)))
                    val options = readNativeString { b, s -> NativeBridge.pcpCtxGetTPipeOptionsAllJson(pcp, b, s) }
                    assertTrue(options.contains("secure_"), "the secure_* tool options must be registered: $options")
                    assertTrue(options.contains("secure_listPageKeys"))
                    assertTrue(options.contains("secure_updateTodoList"))
                }

                finally {
                    assertEquals(0, NativeBridge.releasePcpContext(pcp))
                }
            }

            finally {
                runBlocking {
                    com.TTT.Context.ContextBank.deleteContextWindowSuspend(pageKey, skipRemote = true)
                }
            }
        }

        finally {
            TpipeNative.shutdown()
            com.TTT.Config.TPipeConfig.remoteMemoryEnabled = previousRemoteEnabled
            com.TTT.Config.TPipeConfig.useRemoteMemoryGlobally = previousRemoteGlobal
        }
    }

    /**
     * The genuine install→detach round-trip: `Pipe` does not override
     * [com.TTT.P2P.P2PInterface.setStreamingCallbackRecursive] (that
     * propagation belongs to the containers), so the proof goes through a
     * `Pipeline` whose child Pipe receives the stable per-token lambda in its
     * StreamingCallbackManager. Removing the *same* token detaches exactly the
     * installed lambda; removing a *different* token leaves it in place.
     */
    @Test
    fun `P2P install-detach round-trip on a pipeline with child pipes`()
    {
        assumeTrue(TpipeAbiFeature.P2P && TpipeAbiFeature.PIPELINE && TpipeAbiFeature.CALLBACKS, "the P2P/pipeline/callback feature groups are disabled")
        TpipeNative.init(null)
        try {
            val pipeline = NativeBridge.createPipeline()
            assertNotEquals(0L, pipeline.raw, "a created Pipeline handle must be non-null")
            val child = NativeBridge.createPipe()
            assertNotEquals(0L, child.raw, "a created Pipe handle must be non-null")
            assertEquals(0, NativeBridge.pipelineAddPipe(pipeline, child))

            assertEquals(1, p2pInterfaceSupportsStreamingCallbackRemoval(pipeline))

            val tokenA = CallbackRegistry.register(
                CallbackRegistry.CallbackKind.STREAMING_TEXT,
                0x3000L,
                0L,
            )
            try {
                assertEquals(0, p2pInterfaceSetStreamingCallbackRecursive(pipeline, tokenA))
                // The manager is materialized on the child by the propagation above.
                val mgrRaw = NativeBridge.pipeGetStreamingCallbackManagerHandle(child)
                assertNotEquals(-2L, mgrRaw, "the child pipe must expose its streaming callback manager after set")
                val mgr = TpipeHandle.fromRaw(mgrRaw)
                assertEquals(1, NativeBridge.streamingCallbackManagerCallbackCount(mgr),
                    "set must install exactly one callback on the child pipe")

                assertEquals(0, p2pInterfaceRemoveStreamingCallbackRecursive(pipeline, tokenA))
                assertEquals(0, NativeBridge.streamingCallbackManagerCallbackCount(mgr),
                    "removing the same token must detach the installed lambda by reference")

                val tokenB = CallbackRegistry.register(CallbackRegistry.CallbackKind.STREAMING_TEXT, 0x3001L, 0L)
                val tokenC = CallbackRegistry.register(CallbackRegistry.CallbackKind.STREAMING_TEXT, 0x3002L, 0L)
                try {
                    assertEquals(0, p2pInterfaceSetStreamingCallbackRecursive(pipeline, tokenB))
                    assertEquals(1, NativeBridge.streamingCallbackManagerCallbackCount(mgr),
                        "a second token installs its distinct lambda")
                    assertEquals(0, p2pInterfaceSetStreamingCallbackRecursive(pipeline, tokenC))
                    assertEquals(2, NativeBridge.streamingCallbackManagerCallbackCount(mgr),
                        "two distinct tokens carry two coexisting callbacks")
                    assertEquals(0, p2pInterfaceRemoveStreamingCallbackRecursive(pipeline, tokenB))
                    assertEquals(1, NativeBridge.streamingCallbackManagerCallbackCount(mgr),
                        "removing one token detaches only its own lambda; the other stays")
                    assertEquals(0, p2pInterfaceRemoveStreamingCallbackRecursive(pipeline, tokenC))
                    assertEquals(0, NativeBridge.streamingCallbackManagerCallbackCount(mgr))
                }

                finally {
                    assertTrue(CallbackRegistry.release(tokenB))
                    assertTrue(CallbackRegistry.release(tokenC))
                }
            }

            finally {
                assertTrue(CallbackRegistry.release(tokenA))
            }

            assertEquals(0, p2pInterfaceClearStreamingCallbacksRecursive(pipeline))
            assertEquals(0, NativeBridge.releasePipeline(pipeline))
            assertEquals(0, NativeBridge.releasePipe(child))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    /**
     * With no scope installed the default memory leash is read-only, so the
     * secure write routes deny the operation and report zero (the original
     * tools return `false`), never an error. Malformed (non-JSON) request
     * payloads are a generic bridge error (-1, lastError set); a valid object
     * missing a required field is a validation error (-5). This pins the
     * exact return-code contract the C fixture asserts.
     */
    @Test
    fun `secure write routes deny under the default read-only leash without scope`()
    {
        assumeTrue(TpipeAbiFeature.MEMORY, "the memory feature group is disabled")
        val previousRemoteEnabled = com.TTT.Config.TPipeConfig.remoteMemoryEnabled
        val previousRemoteGlobal = com.TTT.Config.TPipeConfig.useRemoteMemoryGlobally
        TpipeNative.init(null)
        try {
            com.TTT.Config.TPipeConfig.remoteMemoryEnabled = false
            com.TTT.Config.TPipeConfig.useRemoteMemoryGlobally = false

            // No MemoryIntrospection scope is installed: the default leash is read-only.
            assertEquals(
                0,
                NativeBridge.secureMemoryIntrospectionToolsUpdateLorebookEntryJson(
                    """{"pageKey":"abi-secure-default","entry":{"key":"k1","value":"v1"}}""".toByteArray(Charsets.UTF_8),
                ),
                "a no-scope lorebook update is denied by the default read-only leash")
            assertEquals(
                0,
                NativeBridge.secureMemoryIntrospectionToolsDeleteLorebookEntryJson(
                    """{"pageKey":"abi-secure-default","key":"k1"}""".toByteArray(Charsets.UTF_8),
                ),
                "a no-scope lorebook delete is denied by the default read-only leash")
            assertEquals(
                0,
                NativeBridge.secureMemoryIntrospectionToolsUpdateTodoListJson(
                    """{"pageKey":"abi-secure-default","todoList":{"tasks":{"tasks":[]}}}""".toByteArray(Charsets.UTF_8),
                ),
                "a no-scope todo update is denied by the default read-only leash")

            // Malformed (non-JSON) request payloads are a generic bridge error.
            val buffer = ByteArray(4096)
            val size = intArrayOf(buffer.size)
            assertEquals(
                -1,
                NativeBridge.secureMemoryIntrospectionToolsQueryLorebookJson(
                    "not-an-object".toByteArray(Charsets.UTF_8), buffer, size),
                "a non-JSON payload is a generic bridge error")
            // A valid object missing a required field is a validation error.
            assertEquals(
                -5,
                NativeBridge.secureMemoryIntrospectionToolsQueryLorebookJson(
                    """{"query":"x"}""".toByteArray(Charsets.UTF_8), buffer, size),
                "a request missing pageKey is a validation error")
        }

        finally {
            TpipeNative.shutdown()
            com.TTT.Config.TPipeConfig.remoteMemoryEnabled = previousRemoteEnabled
            com.TTT.Config.TPipeConfig.useRemoteMemoryGlobally = previousRemoteGlobal
        }
    }

    /**
     * The ContextAccess denial-reason enumeration resolves each of the five
     * [com.TTT.Context.ContextAccessDenialReason] values by name and ordinal,
     * and rejects out-of-range inputs with -5.
     */
    @Test
    fun `ContextAccess denial-reason enum resolves by name and ordinal`()
    {
        assumeTrue(TpipeAbiFeature.MEMORY, "the memory feature group is disabled")
        TpipeNative.init(null)
        try {
            // Name -> ordinal for every value.
            assertEquals(0, NativeBridge.contextAccessDenialReasonOrdinal("MISSING_PERMISSION".toByteArray(Charsets.UTF_8)))
            assertEquals(1, NativeBridge.contextAccessDenialReasonOrdinal("METADATA_UNAVAILABLE".toByteArray(Charsets.UTF_8)))
            assertEquals(2, NativeBridge.contextAccessDenialReasonOrdinal("INVALID_METADATA".toByteArray(Charsets.UTF_8)))
            assertEquals(3, NativeBridge.contextAccessDenialReasonOrdinal("UNSAFE_REFERENCE".toByteArray(Charsets.UTF_8)))
            assertEquals(4, NativeBridge.contextAccessDenialReasonOrdinal("UNSCOPED_EXECUTION".toByteArray(Charsets.UTF_8)))
            // Unknown names are rejected.
            assertEquals(-5, NativeBridge.contextAccessDenialReasonOrdinal("NOT_A_REAL_REASON".toByteArray(Charsets.UTF_8)))

            // Ordinal -> name round-trips.
            assertEquals("MISSING_PERMISSION", readNativeString { b, s -> NativeBridge.contextAccessDenialReasonName(0, b, s) })
            assertEquals("UNSCOPED_EXECUTION", readNativeString { b, s -> NativeBridge.contextAccessDenialReasonName(4, b, s) })
            // Out-of-range ordinals are rejected with -5.
            assertEquals(-5, NativeBridge.contextAccessDenialReasonName(99, ByteArray(64), intArrayOf(64)))
            assertEquals(-5, NativeBridge.contextAccessDenialReasonName(-1, ByteArray(64), intArrayOf(64)))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    /**
     * Under the DENY unscoped policy a no-scope ContextBank read surfaces the
     * typed denial code (-105) with a thread-local error that names the
     * denial-reason, so a C host can distinguish the cause instead of reading
     * a stale value.
     */
    @Test
    fun `ContextAccess DENY unscoped read names the typed denial reason in lastError`()
    {
        assumeTrue(TpipeAbiFeature.MEMORY, "the memory feature group is disabled")
        TpipeNative.init(null)
        try {
            assertEquals(0, NativeBridge.contextAccessSetUnscopedPolicy(1), "set the DENY unscoped policy")
            try {
                val rc = NativeBridge.contextBankGetContextJson(
                    "denied-page".toByteArray(Charsets.UTF_8),
                    ByteArray(4096),
                    intArrayOf(4096),
                )
                assertEquals(-105, rc, "a no-scope read under DENY must surface the typed denial code")
                val lastError = TpipeNative.lastErrorJson()
                assertTrue(
                    lastError.contains("denial-reason=UNSCOPED_EXECUTION"),
                    "the thread-local error must carry the typed denial reason: $lastError",
                )
            }

            finally {
                assertEquals(0, NativeBridge.contextAccessSetUnscopedPolicy(0), "restore the LEGACY_ALLOWED unscoped policy")
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }
}
