package com.TTT.Util

import com.TTT.Pipeline.PathRequestList
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Red-green verification tests proving TPipe's string-aware JSON structural repair,
 * stack-aware truncation completion, `repairAndDeserialize` return handling, and
 * extra-brace recovery in [extractAllJsonObjects] / [extractAllJsonObjectsInOrder].
 */
class JsonRepairAuditProofTest
{
    private val strictJson = Json { ignoreUnknownKeys = false }
    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
        explicitNulls = false
        coerceInputValues = true
        allowTrailingComma = true
        allowComments = true
        decodeEnumsCaseInsensitive = true
    }

    @Test
    fun `Claim 1a - repairJsonString preserves escaped newlines, double-escaped backslash-n, and HTML entities inside strings`()
    {
        // Part 1: valid escaped \n / \t / \r stay escaped (strict RFC-8259 compliant).
        val validWithControlEscapes = """{"path":"notes.md","content":"line 1\nline 2\tindented\r\nline 3"}"""
        val repairedControls = repairJsonString(validWithControlEscapes)
        assertTrue(repairedControls.contains("\\n"), "Expected escaped \\n to be preserved")
        assertTrue(repairedControls.contains("\\t"), "Expected escaped \\t to be preserved")
        assertFalse(repairedControls.contains("\n"), "Expected no raw U+000A control char in repaired JSON")
        assertEquals(
            "line 1\nline 2\tindented\r\nline 3",
            strictJson.parseToJsonElement(repairedControls).jsonObject["content"]?.jsonPrimitive?.content
        )

        // Part 2: double-escaped \\n inside code/Windows paths stays intact and parses cleanly.
        val validCodeWithLiteralBackslashN = """{"code":"print(\"a\\nb\")","winPath":"C:\\new\\test"}"""
        val repairedCode = repairJsonString(validCodeWithLiteralBackslashN)
        val parsedCode = strictJson.parseToJsonElement(repairedCode).jsonObject
        assertEquals("print(\"a\\nb\")", parsedCode["code"]?.jsonPrimitive?.content)
        assertEquals("C:\\new\\test", parsedCode["winPath"]?.jsonPrimitive?.content)

        // Part 3: HTML entities inside normal JSON string literals are NOT decoded into raw quotes.
        val validHtmlInString = """{"content":"Use &quot;hello&quot; in HTML"}"""
        val repairedHtml = repairJsonString(validHtmlInString)
        assertEquals(
            "Use &quot;hello&quot; in HTML",
            strictJson.parseToJsonElement(repairedHtml).jsonObject["content"]?.jsonPrimitive?.content
        )
    }

    @Test
    fun `Claim 1b - repairJsonString leaves markdown and code inside string literals untouched on malformed JSON`()
    {
        // Missing outer closing '}' forces extractAllJsonObjects into repairJsonString.
        val brokenWithMarkdownString = """{"path":"doc.md","content":"Header, status: ok, note,, keep: this""""

        val repaired = repairJsonString(brokenWithMarkdownString)
        assertTrue(repaired.contains(",,"), "Double comma inside string literal must be preserved")
        val parsed = strictJson.parseToJsonElement(repaired).jsonObject
        assertEquals("Header, status: ok, note,, keep: this", parsed["content"]?.jsonPrimitive?.content)

        val extracted = extractAllJsonObjects(brokenWithMarkdownString)
        val recoveredCleanly = extracted.any { el ->
            (el as? JsonObject)?.get("content")?.jsonPrimitive?.content == "Header, status: ok, note,, keep: this"
        }
        assertTrue(recoveredCleanly, "Expected extractAllJsonObjects to preserve exact markdown content; got $extracted")
    }

    @Test
    fun `Claim 2a - completeStructureStackAware ignores brackets and escaped quotes inside strings`()
    {
        // Missing outer ']}' forces repairJsonString -> completeStructureStackAware.
        val missingOuterCloseWithCodeInString = """{"paths":[{"pathName":"fs_write","inputData":{"code":"if(x) { return arr[0"}}"""

        val repaired = repairJsonString(missingOuterCloseWithCodeInString)
        assertTrue(repaired.endsWith("}]}"), "Expected exact LIFO closing '}]}}'; got: $repaired")
        val parsed = strictJson.parseToJsonElement(repaired).jsonObject
        val paths = parsed["paths"] as? JsonArray
        assertNotNull(paths)
        assertEquals(1, paths.size)
        assertEquals(
            "if(x) { return arr[0",
            paths[0].jsonObject["inputData"]?.jsonObject?.get("code")?.jsonPrimitive?.content
        )

        val extracted = extractAllJsonObjects(missingOuterCloseWithCodeInString)
        assertTrue(
            extracted.any { el -> ((el as? JsonObject)?.get("paths") as? JsonArray)?.isNotEmpty() == true },
            "Expected extractAllJsonObjects to recover nested paths; got $extracted"
        )

        // Escaped quote inside string is ignored by string-aware quote scanner (no stray extra quote).
        val singleEscapedQuote = """{"msg":"say \"hi""""
        val repairedEscapedQuote = repairJsonString(singleEscapedQuote)
        assertEquals(
            """say "hi""",
            strictJson.parseToJsonElement(repairedEscapedQuote).jsonObject["msg"]?.jsonPrimitive?.content
        )
    }

    @Test
    fun `Claim 2b and 2c - completeStructureStackAware closes dangling string before containers in exact LIFO order`()
    {
        val truncated = """{"paths":[{"pathName":"fs_write","content":"hello"""

        val repaired = repairJsonString(truncated)
        assertTrue(repaired.endsWith("\"hello\"}]}"), "Expected quote closed BEFORE '}]}}'; got: $repaired")
        val parsed = lenientJson.parseToJsonElement(repaired).jsonObject
        assertEquals(1, (parsed["paths"] as JsonArray).size)
        assertEquals("hello", (parsed["paths"] as JsonArray)[0].jsonObject["content"]?.jsonPrimitive?.content)

        val extracted = extractAllJsonObjects(truncated)
        assertTrue(
            extracted.any { el -> ((el as? JsonObject)?.get("paths") as? JsonArray)?.isNotEmpty() == true },
            "Expected extractAllJsonObjects to recover truncated nested paths; got $extracted"
        )
    }

    @Test
    fun `Claim 3 - repairAndDeserialize and repairAndDeserializeWithSerializer return valid repaired PathRequestList`()
    {
        val htmlEscapedJson = """{&quot;paths&quot;:[{&quot;pathName&quot;:&quot;fs_write&quot;,&quot;inputData&quot;:{&quot;path&quot;:&quot;a.md&quot;,&quot;content&quot;:&quot;hello&quot;}}],&quot;batchRationale&quot;:&quot;single&quot;}"""

        val actualJvm = repairAndDeserialize<PathRequestList>(htmlEscapedJson)
        val actualAbi = repairAndDeserializeWithSerializer(
            PathRequestList.serializer(),
            PathRequestList::class,
            htmlEscapedJson
        )

        assertNotNull(actualJvm)
        assertEquals(1, actualJvm.paths.size)
        assertEquals("fs_write", actualJvm.paths[0].pathName)
        assertEquals("a.md", actualJvm.paths[0].inputData["path"]?.jsonPrimitive?.content)
        assertEquals("single", actualJvm.batchRationale)

        assertEquals(actualJvm, actualAbi)
    }

    @Test
    fun `Claim 4a - extractAllJsonObjects recovers PathRequestList when extra brace closes paths item early`()
    {
        val singleExtraBrace =
            """{"paths":[{"pathName":"fs_write","inputData":{"path":"research/plan.md","content":"Line 1\nLine 2"}},"pathSelectionRationale":"Write plan."}],"batchRationale":"Single write."}"""

        val multiExtraBrace =
            """{"paths":[{"pathName":"delegation_user_mcp","inputData":{"op":"invoke","pathName":"agent.spawn","args":{"agentName":"a1","prompt":"p1"}}},"pathSelectionRationale":"r1"},{"pathName":"delegation_user_mcp","inputData":{"op":"invoke","pathName":"agent.spawn","args":{"agentName":"a2","prompt":"p2"}}},"pathSelectionRationale":"r2"},{"pathName":"message_user","inputData":{"message":"started"}},"pathSelectionRationale":"r3"}],"batchRationale":"fanout"}"""

        val singleParsed = extractJson<PathRequestList>(singleExtraBrace)
        assertNotNull(singleParsed)
        assertEquals(1, singleParsed.paths.size)
        assertEquals("fs_write", singleParsed.paths[0].pathName)
        assertEquals("Write plan.", singleParsed.paths[0].pathSelectionRationale)
        assertEquals("Single write.", singleParsed.batchRationale)

        val multiParsed = extractJson<PathRequestList>(multiExtraBrace)
        assertNotNull(multiParsed)
        assertEquals(3, multiParsed.paths.size)
        assertEquals("r1", multiParsed.paths[0].pathSelectionRationale)
        assertEquals("r2", multiParsed.paths[1].pathSelectionRationale)
        assertEquals("r3", multiParsed.paths[2].pathSelectionRationale)
        assertEquals("fanout", multiParsed.batchRationale)
    }
}
