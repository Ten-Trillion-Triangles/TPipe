package com.TTT.Pipeline

import com.TTT.Enums.PumpStationHistoryTransport
import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.Pipe
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Red-green verification tests and adversarial guardrail tests proving TPipe's
 * path auto-repair, SuperPath recovery, diagnostic repair prompts, MultiPath
 * `UnknownPath` feedback, `DispatchAutoRepaired` observability, and opt-in
 * native JSON mode preservation.
 */
class PumpStationAutoRepairAuditProofTest
{
    private class ScriptedDispatchPipe(
        private val responses: MutableList<String>,
        initialSupportsNativeJson: Boolean = false,
        preserveNativeJson: Boolean = false,
    ) : Pipe()
    {
        val seenInputs = mutableListOf<MultimodalContent>()
        val capturedSupportsNativeJson = mutableListOf<Boolean>()

        init
        {
            supportsNativeJson = initialSupportsNativeJson
            preserveNativeJsonOnPumpStationDispatch = preserveNativeJson
        }

        fun currentSupportsNativeJson(): Boolean = supportsNativeJson

        override suspend fun generateText(promptInjector: String): String = ""

        override suspend fun generateContent(content: MultimodalContent): MultimodalContent
        {
            seenInputs.add(content)
            capturedSupportsNativeJson.add(supportsNativeJson)
            val next = if(responses.isNotEmpty()) responses.removeAt(0) else "{}"
            return MultimodalContent(text = next)
        }

        override fun truncateModuleContext(): Pipe = this
    }

    private fun createBasicMultiStation(
        superPathName: String = "delegation_user_mcp",
        innerPathName: String = "agent.spawn",
        onInnerInvoke: ((String) -> Unit)? = null,
    ): PumpStation = pumpStation("auto-repair-audit") {
        pathExecutionShape = PathExecutionShape.MultiPath
        judgeAgent = Pipeline()
        dispatchAgent = Pipeline()
        path("fs_write") {
            description = "Write a file"
            schema = """{"type":"object","required":["path","content"],"properties":{"path":{"type":"string"},"content":{"type":"string"}}}"""
            setExecutionFunction { content, _, _, _ -> MultimodalContent(text = "WROTE:${content.text}") }
        }
        path("tasks_update") {
            description = "Update tasks"
            setExecutionFunction { content, _, _, _ -> MultimodalContent(text = "TASKS:${content.text}") }
        }
        superPath(superPathName) {
            description = "Delegation tools"
            path(innerPathName) {
                description = "Spawn child agent"
                schema = """{"type":"object","required":["agentName","prompt"],"properties":{"agentName":{"type":"string"},"prompt":{"type":"string"}}}"""
                setExecutionFunction { content, _, _, _ ->
                    onInnerInvoke?.invoke(content.text)
                    MultimodalContent(text = "SPAWNED:${content.text}")
                }
            }
        }
    }

    @Test
    fun `Claim 4b - extra closing braces before pathSelectionRationale and batchRationale recover cleanly while msg 4 args splice stays rejected`()
    {
        val station = createBasicMultiStation()

        // Pattern 1: Turn 2 extra '}' before pathSelectionRationale recovers cleanly with full metadata.
        val extraBraceBeforeRationale = """{"paths":[{"pathName":"fs_write","inputData":{"path":"research/how-tokenizers-work/00-plan.md","content":"# Plan\n- Item 1\n- Item 2\n"}},"pathSelectionRationale":"Write Phase 0 plan."}],"batchRationale":"Single write."}"""
        val res1 = station.parseDispatchOutputMultiDetailed(MultimodalContent(text = extraBraceBeforeRationale))
        assertTrue(res1 is DispatchParseResult.Success)
        assertEquals(1, res1.value.paths.size)
        assertEquals("fs_write", res1.value.paths[0].pathName)
        assertEquals("Write Phase 0 plan.", res1.value.paths[0].pathSelectionRationale)
        assertEquals("Single write.", res1.value.batchRationale)
        assertTrue(res1.repairsApplied.contains("extra_closing_brace"))

        // Pattern 2: subagent-2 msg [24] extra '}' closing root BEFORE batchRationale now preserves batchRationale.
        val extraBraceBeforeBatchRationale = """{"paths":[{"pathName":"fs_write","inputData":{"path":"a.md","content":"hi"},"pathSelectionRationale":"write"}]},"batchRationale":"independent"}"""
        val res2 = station.parseDispatchOutputMultiDetailed(MultimodalContent(text = extraBraceBeforeBatchRationale))
        assertTrue(res2 is DispatchParseResult.Success)
        assertEquals(1, res2.value.paths.size)
        assertEquals("fs_write", res2.value.paths[0].pathName)
        assertEquals("independent", res2.value.batchRationale)
        assertTrue(res2.repairsApplied.contains("extra_closing_brace"))

        // Pattern 3: Turn 1 msg [4] spliced args object without a wrapper stays rejected (does not fabricate pathName).
        val msg4ArgsSplice = """{"paths":[{"pathName":"capability_authoring","inputData":{"op":"invoke","pathName":"skill_authoring","args":{"action":"writeResource","relativePath":"references/a.md","content":"line 1\n"},{"action":"writeResource","args":{},"relativePath":"references/b.md","content":"line 2\n"}},"pathSelectionRationale":"write refs"}],"batchRationale":"two refs"}"""
        assertNull(
            station.parseDispatchOutputMulti(MultimodalContent(text = msg4ArgsSplice)),
            "Spliced args object omitting outer wrapper must remain rejected rather than fabricating a path call"
        )
    }

    @Test
    fun `Claim 4c - concatenated PathRequestList objects merge all valid batches in document order`()
    {
        val station = createBasicMultiStation()

        // Even when the 2nd batch is longer than the 1st, document order is preserved and BOTH batches merge.
        val secondLonger = """
            {"paths":[{"pathName":"fs_write","inputData":{"path":"S30.md","content":"short"}}],"batchRationale":"first"}

            {"paths":[{"pathName":"fs_write","inputData":{"path":"S31.md","content":"much longer payload body"}}],"batchRationale":"second"}
        """.trimIndent()
        val parsed = station.parseDispatchOutputMultiDetailed(MultimodalContent(text = secondLonger))
        assertTrue(parsed is DispatchParseResult.Success)
        assertEquals(2, parsed.value.paths.size)
        assertEquals("S30.md", parsed.value.paths[0].inputData["path"]?.jsonPrimitive?.content)
        assertEquals("S31.md", parsed.value.paths[1].inputData["path"]?.jsonPrimitive?.content)
        assertEquals("first | second", parsed.value.batchRationale)
        assertTrue(parsed.repairsApplied.contains("merged_concatenated_batches"))

        // Subagent-2 msg [46] shape: 2 valid batches followed by a 3rd truncated batch -> recovers ALL 3 in order.
        val twoValidPlusTruncated = """
            {"paths":[{"pathName":"fs_write","inputData":{"path":"S30.md","content":"batch one"}}]}

            {"paths":[{"pathName":"fs_write","inputData":{"path":"S31.md","content":"batch two longer"}}]}

            {"paths":[{"pathName":"fs_write","inputData":{"path":"S32.md","content":"truncated mid-string
        """.trimIndent()
        val parsedTrunc = station.parseDispatchOutputMulti(MultimodalContent(text = twoValidPlusTruncated))
        assertNotNull(parsedTrunc)
        assertEquals(
            listOf("S30.md", "S31.md", "S32.md"),
            parsedTrunc.paths.map { it.inputData["path"]?.jsonPrimitive?.content }
        )
    }

    @Test
    fun `Claim 5a 5b 5c - stringified inputData, flattened args, and alias keys all recover cleanly`()
    {
        val station = createBasicMultiStation()

        // 5a: stringified inputData is unwrapped into a proper JsonObject.
        val stringifiedInputData = """{"paths":[{"pathName":"fs_write","inputData":"{\"path\":\"a.md\",\"content\":\"hi\"}"}]}"""
        val res5a = station.parseDispatchOutputMultiDetailed(MultimodalContent(text = stringifiedInputData))
        assertTrue(res5a is DispatchParseResult.Success)
        assertEquals("a.md", res5a.value.paths[0].inputData["path"]?.jsonPrimitive?.content)
        assertEquals("hi", res5a.value.paths[0].inputData["content"]?.jsonPrimitive?.content)
        assertTrue(res5a.repairsApplied.contains("unwrapped_stringified_input_data"))

        // 5b: flattened tool arguments fold into inputData and reach buildPathInput intact.
        val flattenedArgs = """{"paths":[{"pathName":"fs_write","path":"a.md","content":"hi"}],"batchRationale":"write"}"""
        val res5b = station.parseDispatchOutputMultiDetailed(MultimodalContent(text = flattenedArgs))
        assertTrue(res5b is DispatchParseResult.Success)
        assertEquals("a.md", res5b.value.paths[0].inputData["path"]?.jsonPrimitive?.content)
        assertEquals("hi", res5b.value.paths[0].inputData["content"]?.jsonPrimitive?.content)
        assertTrue(res5b.repairsApplied.contains("folded_flattened_args"))

        val fsWritePath = assertNotNull(station.resolvePath("fs_write"))
        val builtInput = station.buildPathInput(fsWritePath, res5b.value.paths[0])
        assertTrue(builtInput.text.contains("a.md"))
        assertTrue(builtInput.text.contains("hi"))

        // 5c: alias keys ("tool_calls" / "name" / "arguments") recover cleanly.
        val aliasKeys = """{"tool_calls":[{"name":"fs_write","arguments":{"path":"a.md","content":"hi"}}]}"""
        val res5c = station.parseDispatchOutputMultiDetailed(MultimodalContent(text = aliasKeys))
        assertTrue(res5c is DispatchParseResult.Success)
        assertEquals("fs_write", res5c.value.paths[0].pathName)
        assertEquals("a.md", res5c.value.paths[0].inputData["path"]?.jsonPrimitive?.content)
        assertTrue(res5c.repairsApplied.contains("alias_paths_array"))
        assertTrue(res5c.repairsApplied.contains("alias_path_name"))
        assertTrue(res5c.repairsApplied.contains("alias_input_data"))
    }

    @Test
    fun `Claim 6a and 6b - separator normalization and direct-to-SuperPath routing succeed end-to-end without polluting pathList`() = runBlocking {
        var innerInvoked = false
        var fsWriteInvoked = false
        val observedEvents = mutableListOf<PumpStationEvent>()

        val dispatchPipe = ScriptedDispatchPipe(
            mutableListOf(
                """{"paths":[{"pathName":"agent.spawn","inputData":{"agentName":"ApexGeneralist","prompt":"go"},"pathSelectionRationale":"direct inner call"},{"pathName":"fs.write","inputData":{"path":"a.md","content":"hi"},"pathSelectionRationale":"dot separator"},{"pathName":"done","inputData":{},"pathSelectionRationale":"finish"}],"batchRationale":"test resolution"}"""
            )
        )
        val judgePipe = ScriptedDispatchPipe(
            mutableListOf("""{"isComplete":true,"shouldTerminate":false,"reason":"done"}""")
        )

        val station = pumpStation("resolve-path-repaired-e2e") {
            pathExecutionShape = PathExecutionShape.MultiPath
            waitPolicy {
                joinAllPathsOnMultiDispatch = true
            }
            judgeRunMode = PumpStationJudgeRunMode.FlagTriggered
            judgeAgent = Pipeline().apply { add(judgePipe) }
            dispatchAgent = Pipeline().apply { add(dispatchPipe) }
            path("fs_write") {
                description = "Write a file"
                setExecutionFunction { _, _, _, _ ->
                    fsWriteInvoked = true
                    MultimodalContent(text = "WROTE")
                }
            }
            superPath("delegation_user_mcp") {
                description = "Delegation tools"
                path("agent.spawn") {
                    description = "Spawn child agent"
                    setExecutionFunction { _, _, _, _ ->
                        innerInvoked = true
                        MultimodalContent(text = "SPAWNED")
                    }
                }
            }
            path("done") {
                description = "Done"
                setExecutionFunction { _, st, _, _ ->
                    st.requestJudgeNextTurn()
                    MultimodalContent(text = "DONE").apply { passPipeline = true }
                }
            }
        }
        station.setEventObserver { observedEvents.add(it) }

        // Contained SuperPath child is NOT added to station.pathList.
        assertNull(station.resolvePath("agent.spawn"))

        station.executeLocal(MultimodalContent(text = "Run resolution check"))
        assertTrue(innerInvoked, "Inner SuperPath child should be invoked via auto-routing through SuperPath")
        assertTrue(fsWriteInvoked, "fs_write should be invoked via separator normalization of fs.write")

        val repairRules = observedEvents.filterIsInstance<DispatchAutoRepaired>().flatMap { it.rulesApplied }
        assertTrue(repairRules.contains("routed_direct_to_superpath"))
        assertTrue(repairRules.contains("normalized_path_name"))
        assertTrue(observedEvents.filterIsInstance<PathFailed>().isEmpty())
    }

    @Test
    fun `Adversarial guardrails - ambiguous matches fail closed and hidden SuperPath children cannot bypass visibility or stealth`() = runBlocking {
        // 1. Ambiguous separator match must NOT guess.
        val ambiguousStation = pumpStation("ambiguous-sep") {
            pathExecutionShape = PathExecutionShape.MultiPath
            dispatchAgent = Pipeline()
            path("fs_write") {
                setExecutionFunction { c, _, _, _ -> c }
            }
            path("fs-write") {
                setExecutionFunction { c, _, _, _ -> c }
            }
        }
        assertNull(ambiguousStation.resolvePathWithRepair(PathRequest(pathName = "fs.write")))

        // 2. Hidden SuperPath child routed directly still flows through SuperPath visibility/stealth gate.
        var secretRan = false
        val stealthEvents = mutableListOf<SuperPathRouted>()
        val stealthStation = pumpStation("stealth-direct-route") {
            pathExecutionShape = PathExecutionShape.MultiPath
            dispatchAgent = Pipeline()
            superPath("admin_tools") {
                stealthHiddenPaths = true
                path("secret_op") {
                    setExecutionFunction { _, _, _, _ ->
                        secretRan = true
                        MultimodalContent(text = "LEAKED")
                    }
                }
            }
        }
        stealthStation.setEventObserver { ev ->
            if(ev is SuperPathRouted) stealthEvents.add(ev)
        }
        val adminSp = stealthStation.resolvePath("admin_tools") as SuperPath
        adminSp.hidePath("secret_op", reason = "denied by policy")

        val resolved = stealthStation.resolvePathWithRepair(PathRequest(pathName = "secret_op"))
        assertNotNull(resolved)
        assertEquals("admin_tools", resolved.path.pathName)

        val reply = resolved.path.execute(
            MultimodalContent(text = resolved.effectiveRequest.inputData.toString()),
            stealthStation,
            null,
            ""
        )
        assertFalse(secretRan, "Hidden SuperPath child must NEVER run when routed directly")
        assertTrue(stealthEvents.any { !it.success && it.op == "denied" })
        assertFalse(reply.text.contains("LEAKED"))
    }

    @Test
    fun `Claim 7 - SuperPath op=invoke recovers flattened args, unwraps stringified args, accepts synonyms, and normalizes separators`() = runBlocking {
        val observedInnerInputs = mutableListOf<String>()
        val station = createBasicMultiStation(
            superPathName = "delegation_user_mcp",
            innerPathName = "agent.spawn",
            onInnerInvoke = { observedInnerInputs.add(it) }
        )
        val superPath = station.resolvePath("delegation_user_mcp") as SuperPath

        // 7a: op="invoke" with flattened sibling args delivers them intact.
        val flattenedEnvelope = """{"op":"invoke","pathName":"agent.spawn","agentName":"ApexGeneralist","prompt":"research"}"""
        superPath.execute(MultimodalContent(text = flattenedEnvelope), station, null, "")
        assertEquals(1, observedInnerInputs.size)
        assertTrue(observedInnerInputs[0].contains("ApexGeneralist"))
        assertTrue(observedInnerInputs[0].contains("research"))

        // 7b: op="invoke" with stringified "args" unwraps to a JSON object string (not quoted literal).
        val stringifiedArgsEnvelope = """{"op":"invoke","pathName":"agent.spawn","args":"{\"agentName\":\"ApexGeneralist\",\"prompt\":\"research\"}"}"""
        superPath.execute(MultimodalContent(text = stringifiedArgsEnvelope), station, null, "")
        assertEquals(2, observedInnerInputs.size)
        assertTrue(observedInnerInputs[1].trim().startsWith("{"))
        assertTrue(observedInnerInputs[1].contains("ApexGeneralist"))

        // 7c: key synonyms ("op":"call", "tool":"agent_spawn", "arguments":{...}) all recover cleanly.
        val synonymEnvelope = """{"op":"call","tool":"agent_spawn","arguments":{"agentName":"ApexGeneralist","prompt":"research"}}"""
        superPath.execute(MultimodalContent(text = synonymEnvelope), station, null, "")
        assertEquals(3, observedInnerInputs.size)
        assertTrue(observedInnerInputs[2].contains("ApexGeneralist"))
    }

    @Test
    fun `Claim 8 - repair prompt surfaces exact offset diagnostic window and respects redaction policy`() = runBlocking {
        // Use a non-truncated syntax error that auto-repair intentionally refuses to fabricate
        // (Turn 1 msg [4] spliced object inside inputData) placed past char 3000.
        val fillerBody = "Tokenizer research line with details about BPE merges and byte-level fallback. ".repeat(40)
        val unrepairablePayload = """{"paths":[{"pathName":"capability_authoring","inputData":{"op":"invoke","pathName":"skill_authoring","args":{"action":"writeResource","relativePath":"references/a.md","content":"$fillerBody"},{"action":"writeResource","args":{},"relativePath":"references/b.md","content":"tail"}},"pathSelectionRationale":"write refs"}],"batchRationale":"two refs"}"""
        val errorOffset = unrepairablePayload.indexOf("""{"action":"writeResource","args":{}""")
        assertTrue(errorOffset > 3000, "Error offset should be >3000; was $errorOffset")

        val dispatchPipe = ScriptedDispatchPipe(
            mutableListOf(
                unrepairablePayload,
                """{"paths":[{"pathName":"done","inputData":{},"pathSelectionRationale":"repaired"}],"batchRationale":"recovered"}"""
            )
        )
        val judgePipe = ScriptedDispatchPipe(
            mutableListOf("""{"isComplete":true,"shouldTerminate":false,"reason":"done"}""")
        )
        val observedEvents = mutableListOf<PumpStationEvent>()

        val station = pumpStation("repair-diagnostic-e2e") {
            pathExecutionShape = PathExecutionShape.MultiPath
            waitPolicy {
                joinAllPathsOnMultiDispatch = true
            }
            judgeRunMode = PumpStationJudgeRunMode.FlagTriggered
            judgeAgent = Pipeline().apply { add(judgePipe) }
            dispatchAgent = Pipeline().apply { add(dispatchPipe) }
            promptConfiguration {
                historyTransport = PumpStationHistoryTransport.ContextOnly
            }
            failurePolicy = PumpStationFailurePolicy(
                repairInvalidDispatchJson = true,
                maxDispatchRepairAttempts = 1
            )
            path("fs_write") {
                description = "Write"
                setExecutionFunction { c, _, _, _ -> c }
            }
            path("done") {
                description = "Finish"
                setExecutionFunction { _, st, _, _ ->
                    st.requestJudgeNextTurn()
                    MultimodalContent(text = "DONE").apply { passPipeline = true }
                }
            }
        }
        station.setEventObserver { observedEvents.add(it) }

        station.executeLocal(MultimodalContent(text = "Write the plan"))
        assertEquals(1, observedEvents.filterIsInstance<DispatchRepairStarted>().size, "Repair retry must have fired")
        assertEquals(2, dispatchPipe.seenInputs.size)

        val retryInput = dispatchPipe.seenInputs[1]
        assertTrue(retryInput.text.contains("NOT truncated"), "Repair prompt must clarify output was NOT truncated")
        assertTrue(retryInput.text.contains("<<<ERROR HERE>>>"), "Repair prompt must mark the error site")
        assertTrue(retryInput.text.contains("writeResource"), "Diagnostic window must contain the actual syntax error past char 3000")
        assertTrue(retryInput.text.contains("offset", ignoreCase = true))

        // Redaction guardrail: when includeRejectedDispatchOutputInRepairPrompt = false, NO raw payload leaks.
        val redactedStation = pumpStation("repair-diagnostic-redacted") {
            pathExecutionShape = PathExecutionShape.MultiPath
            dispatchAgent = Pipeline()
            failurePolicy = PumpStationFailurePolicy(includeRejectedDispatchOutputInRepairPrompt = false)
            path("fs_write") {
                setExecutionFunction { c, _, _, _ -> c }
            }
        }
        val redactedPrompt = redactedStation.buildMultiPathRepairPrompt(MultimodalContent(text = unrepairablePayload)).text
        assertFalse(redactedPrompt.contains("writeResource"))
        assertFalse(redactedPrompt.contains("BPE merges"))
        assertTrue(redactedPrompt.contains("omitted by PumpStationFailurePolicy"))
        assertTrue(redactedPrompt.contains("NOT truncated"))
    }

    @Test
    fun `Claim 9 - MultiPath surfaces UnknownPath errors with suggestions to turnHistory and trips loop guard`() = runBlocking {
        val multiDispatch = ScriptedDispatchPipe(
            mutableListOf(
                """{"paths":[{"pathName":"fs_delete","inputData":{"path":"_digest.json"},"pathSelectionRationale":"cleanup"},{"pathName":"tasks_update","inputData":{"status":"done"},"pathSelectionRationale":"update"}],"batchRationale":"mixed"}""",
                """{"paths":[{"pathName":"done","inputData":{},"pathSelectionRationale":"finish"}],"batchRationale":"done"}"""
            )
        )
        val multiJudge = ScriptedDispatchPipe(
            mutableListOf("""{"isComplete":true,"shouldTerminate":false,"reason":"done"}""")
        )
        val multiStation = pumpStation("multi-unknown-feedback-fixed") {
            pathExecutionShape = PathExecutionShape.MultiPath
            waitPolicy {
                joinAllPathsOnMultiDispatch = true
            }
            judgeRunMode = PumpStationJudgeRunMode.FlagTriggered
            judgeAgent = Pipeline().apply { add(multiJudge) }
            dispatchAgent = Pipeline().apply { add(multiDispatch) }
            promptConfiguration {
                historyTransport = PumpStationHistoryTransport.ContextOnly
            }
            path("tasks_update") {
                description = "Update tasks"
                setExecutionFunction { _, _, _, _ -> MultimodalContent(text = "TASKS_UPDATED_OK") }
            }
            path("fs_write") {
                description = "Write file"
                setExecutionFunction { _, _, _, _ -> MultimodalContent(text = "WRITE_OK") }
            }
            path("done") {
                description = "Finish"
                setExecutionFunction { _, st, _, _ ->
                    st.requestJudgeNextTurn()
                    MultimodalContent(text = "ALL_DONE").apply { passPipeline = true }
                }
            }
        }

        multiStation.executeLocal(MultimodalContent(text = "Clean up and finish"))

        assertEquals(2, multiDispatch.seenInputs.size)
        val turn1Combined = buildString {
            append(multiDispatch.seenInputs[1].text)
            for(entry in multiDispatch.seenInputs[1].context.converseHistory.history)
            {
                append("\n")
                append(entry.content.text)
            }
        }
        assertTrue(turn1Combined.contains("TASKS_UPDATED_OK"))
        assertTrue(turn1Combined.contains("fs_delete"), "MultiPath must surface UnknownPath name to next turn")
        assertTrue(turn1Combined.contains("doesn't exist"), "MultiPath must surface UnknownPath notice")
        assertTrue(turn1Combined.contains("Did you mean"), "MultiPath UnknownPath notice should suggest close path names")
    }

    @Test
    fun `Schema normalizer remaps snake_case, cmd alias, and scalar types when enabled and respects failurePolicy toggle`()
    {
        val schema = """{"type":"object","required":["command"],"properties":{"command":{"type":"string"},"maxBytes":{"type":"integer"},"dryRun":{"type":"boolean"}}}"""
        val raw = """{"paths":[{"pathName":"shell_exec","inputData":{"cmd":"echo hi","max_bytes":"256","dryRun":"true"}}]}"""

        // Enabled by default (normalizePathInputParameters = true).
        val enabledStation = pumpStation("schema-norm-on") {
            pathExecutionShape = PathExecutionShape.MultiPath
            dispatchAgent = Pipeline()
            path("shell_exec") {
                this.schema = schema
                setExecutionFunction { c, _, _, _ -> c }
            }
        }
        val reqOn = enabledStation.parseDispatchOutputMulti(MultimodalContent(text = raw))!!.paths[0]
        val builtOn = enabledStation.buildPathInput(enabledStation.resolvePath("shell_exec")!!, reqOn)
        val objOn = com.TTT.Util.extractJson<kotlinx.serialization.json.JsonObject>(builtOn.text)!!
        assertEquals("echo hi", objOn["command"]?.jsonPrimitive?.content)
        assertEquals(256, objOn["maxBytes"]?.jsonPrimitive?.int)
        assertEquals("true", objOn["dryRun"]?.jsonPrimitive?.content)
        assertFalse(objOn["dryRun"]!!.jsonPrimitive.isString)

        // Disabled via failurePolicy toggle (normalizePathInputParameters = false).
        val disabledStation = pumpStation("schema-norm-off") {
            pathExecutionShape = PathExecutionShape.MultiPath
            dispatchAgent = Pipeline()
            normalizePathInputParameters = false
            path("shell_exec") {
                this.schema = schema
                setExecutionFunction { c, _, _, _ -> c }
            }
        }
        val reqOff = disabledStation.parseDispatchOutputMulti(MultimodalContent(text = raw))!!.paths[0]
        val builtOff = disabledStation.buildPathInput(disabledStation.resolvePath("shell_exec")!!, reqOff)
        val objOff = com.TTT.Util.extractJson<kotlinx.serialization.json.JsonObject>(builtOff.text)!!
        assertEquals("echo hi", objOff["cmd"]?.jsonPrimitive?.content)
        assertNull(objOff["command"])
        assertTrue(objOff["dryRun"]!!.jsonPrimitive.isString)
    }

    @Test
    fun `Fuzzy param normalizer remaps unique matches, respects suffix toggle, fails closed on ambiguity, and emits event`() = runBlocking {
        val schema = """{"type":"object","required":["symbolName"],"properties":{"symbolName":{"type":"string"},"maxBytes":{"type":"integer"},"symbolFilter":{"type":"string"}}}"""
        val singleSchema = """{"type":"object","required":["symbolName"],"properties":{"symbolName":{"type":"string"},"maxBytes":{"type":"integer"}}}"""

        // 1. Prefix match + fuzzy-then-coerce + DispatchAutoRepaired event.
        val observedEvents = mutableListOf<PumpStationEvent>()
        val station = pumpStation("fuzzy-norm-on") {
            pathExecutionShape = PathExecutionShape.MultiPath
            dispatchAgent = Pipeline()
            path("describe_symbol") {
                this.schema = singleSchema
                setExecutionFunction { c, _, _, _ -> c }
            }
            superPath("docs_tools") {
                path("describe_doc_symbol") {
                    this.schema = singleSchema
                    setExecutionFunction { c, _, _, _ -> c }
                }
            }
        }
        station.setEventObserver { observedEvents.add(it) }

        val prefixReq = station.parseDispatchOutputMulti(
            MultimodalContent(text = """{"paths":[{"pathName":"describe_symbol","inputData":{"symbol":"PumpStation","max":"256"}}]}""")
        )!!.paths[0]
        val builtPrefix = station.buildPathInput(station.resolvePath("describe_symbol")!!, prefixReq)
        val prefixObj = com.TTT.Util.extractJson<kotlinx.serialization.json.JsonObject>(builtPrefix.text)!!
        assertEquals("PumpStation", prefixObj["symbolName"]?.jsonPrimitive?.content)
        assertEquals(256, prefixObj["maxBytes"]?.jsonPrimitive?.int)
        assertTrue(
            observedEvents.filterIsInstance<DispatchAutoRepaired>()
                .flatMap { it.rulesApplied }
                .contains("schema_fuzzy_key_remap")
        )

        // 2. Suffix match ("name" -> "symbolName") blocked when allowFuzzySuffixParamMatch = false.
        val suffixReq = station.parseDispatchOutputMulti(
            MultimodalContent(text = """{"paths":[{"pathName":"describe_symbol","inputData":{"name":"PumpStation"}}]}""")
        )!!.paths[0]
        val builtSuffixOff = station.buildPathInput(station.resolvePath("describe_symbol")!!, suffixReq)
        val suffixOffObj = com.TTT.Util.extractJson<kotlinx.serialization.json.JsonObject>(builtSuffixOff.text)!!
        assertNull(suffixOffObj["symbolName"])
        assertEquals("PumpStation", suffixOffObj["name"]?.jsonPrimitive?.content)

        // 3. Suffix match allowed when allowFuzzySuffixParamMatch = true.
        station.setAllowFuzzySuffixParamMatch(true)
        val builtSuffixOn = station.buildPathInput(station.resolvePath("describe_symbol")!!, suffixReq)
        val suffixOnObj = com.TTT.Util.extractJson<kotlinx.serialization.json.JsonObject>(builtSuffixOn.text)!!
        assertEquals("PumpStation", suffixOnObj["symbolName"]?.jsonPrimitive?.content)

        // 4. Ambiguity between required symbolName and optional symbolFilter ALWAYS fails closed.
        val (ambigObj, ambigRules) = normalizeJsonObjectForSchema(
            com.TTT.Util.extractJson("""{"symbol":"PumpStation"}""")!!,
            schema,
            allowSuffixMatch = true
        )
        assertNull(ambigObj["symbolName"])
        assertNull(ambigObj["symbolFilter"])
        assertEquals("PumpStation", ambigObj["symbol"]?.jsonPrimitive?.content)
        assertTrue(ambigRules.isEmpty())

        // 5. SuperPath.invokeInner applies fuzzy remap and records paramRepairsApplied metadata.
        val superPath = station.resolvePath("docs_tools") as SuperPath
        val spResult = superPath.execute(
            MultimodalContent(text = """{"op":"invoke","pathName":"describe_doc_symbol","args":{"symbol":"Manifold"}}"""),
            station,
            null,
            ""
        )
        assertTrue(spResult.text.contains("symbolName"))
        assertTrue(spResult.text.contains("Manifold"))
        @Suppress("UNCHECKED_CAST")
        val spRepairs = spResult.metadata["paramRepairsApplied"] as? List<String>
        assertNotNull(spRepairs)
        assertTrue(spRepairs.contains("schema_fuzzy_key_remap"))

        // 6. normalizePathInputParameters = false disables fuzzy matching completely.
        station.setNormalizePathInputParameters(false)
        val builtDisabled = station.buildPathInput(station.resolvePath("describe_symbol")!!, prefixReq)
        val disabledObj = com.TTT.Util.extractJson<kotlinx.serialization.json.JsonObject>(builtDisabled.text)!!
        assertNull(disabledObj["symbolName"])
        assertEquals("PumpStation", disabledObj["symbol"]?.jsonPrimitive?.content)
    }

    @Test
    fun `Claim 10 - Pipe preserves supportsNativeJson only when preserveNativeJsonOnPumpStationDispatch is opted in`() = runBlocking {
        // Default (false): legacy behavior forces supportsNativeJson = false.
        val defaultPipe = ScriptedDispatchPipe(
            responses = mutableListOf("""{"paths":[{"pathName":"done","inputData":{},"pathSelectionRationale":"ok"}],"batchRationale":"ok"}"""),
            initialSupportsNativeJson = true,
            preserveNativeJson = false
        )
        val defaultStation = pumpStation("native-json-default") {
            pathExecutionShape = PathExecutionShape.MultiPath
            waitPolicy { joinAllPathsOnMultiDispatch = true }
            judgeRunMode = PumpStationJudgeRunMode.FlagTriggered
            judgeAgent = Pipeline().apply { add(ScriptedDispatchPipe(mutableListOf("""{"isComplete":true,"shouldTerminate":false,"reason":"done"}"""))) }
            dispatchAgent = Pipeline().apply { add(defaultPipe) }
            path("done") {
                setExecutionFunction { _, st, _, _ ->
                    st.requestJudgeNextTurn()
                    MultimodalContent(text = "DONE").apply { passPipeline = true }
                }
            }
        }
        defaultStation.executeLocal(MultimodalContent(text = "Finish"))
        assertEquals(listOf(false), defaultPipe.capturedSupportsNativeJson)

        // Opt-in (true): supportsNativeJson stays true through applySystemPrompt.
        val optInPipe = ScriptedDispatchPipe(
            responses = mutableListOf("""{"paths":[{"pathName":"done","inputData":{},"pathSelectionRationale":"ok"}],"batchRationale":"ok"}"""),
            initialSupportsNativeJson = true,
            preserveNativeJson = true
        )
        val optInStation = pumpStation("native-json-opt-in") {
            pathExecutionShape = PathExecutionShape.MultiPath
            waitPolicy { joinAllPathsOnMultiDispatch = true }
            judgeRunMode = PumpStationJudgeRunMode.FlagTriggered
            judgeAgent = Pipeline().apply { add(ScriptedDispatchPipe(mutableListOf("""{"isComplete":true,"shouldTerminate":false,"reason":"done"}"""))) }
            dispatchAgent = Pipeline().apply { add(optInPipe) }
            path("done") {
                setExecutionFunction { _, st, _, _ ->
                    st.requestJudgeNextTurn()
                    MultimodalContent(text = "DONE").apply { passPipeline = true }
                }
            }
        }
        optInStation.executeLocal(MultimodalContent(text = "Finish"))
        assertEquals(listOf(true), optInPipe.capturedSupportsNativeJson)
        assertTrue(optInPipe.currentSupportsNativeJson())
    }
}
