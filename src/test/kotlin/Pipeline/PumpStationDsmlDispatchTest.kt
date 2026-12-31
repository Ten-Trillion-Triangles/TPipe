package com.TTT.Pipeline

import com.TTT.Pipe.MultimodalContent
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PumpStationDsmlDispatchTest
{
    private fun createMultiStation(): PumpStation = pumpStation("dsml-multi-test") {
        judgeAgent = Pipeline()
        dispatchAgent = Pipeline()
        pathExecutionShape = PathExecutionShape.MultiPath
        path("fs_read_range") {
            description = "Read range"
            setExecutionFunction { _, _, _, _ -> MultimodalContent(text = "ok") }
        }
        path("workspace_files") {
            description = "Workspace files"
            setExecutionFunction { _, _, _, _ -> MultimodalContent(text = "ok") }
        }
    }

    private fun createSingleStation(): PumpStation = pumpStation("dsml-single-test") {
        judgeAgent = Pipeline()
        dispatchAgent = Pipeline()
        pathExecutionShape = PathExecutionShape.SinglePath
        path("fs_read_range") {
            description = "Read range"
            setExecutionFunction { _, _, _, _ -> MultimodalContent(text = "ok") }
        }
    }

    @Test
    fun `parseDispatchOutputMulti recovers multiple DSML invoke blocks with typed parameters`()
    {
        val station = createMultiStation()
        val raw = """
            Let me inspect the file and write the output.
            <｜DSML｜ calls>
            <｜DSML｜ invoke name="fs_read_range">
            <｜DSML｜ parameter name="path" string="true">src/Main.kt</｜DSML｜ parameter>
            <｜DSML｜ parameter name="startLine" string="false">1</｜DSML｜ parameter>
            <｜DSML｜ parameter name="endLine" string="false">120</｜DSML｜ parameter>
            </｜DSML｜ invoke>
            <｜DSML｜ invoke name="workspace_files">
            <｜DSML｜ parameter name="op" string="true">invoke</｜DSML｜ parameter>
            <｜DSML｜ parameter name="pathName" string="true">fs.write</｜DSML｜ parameter>
            <｜DSML｜ parameter name="args" string="false">{"path":"out.txt","content":"hello"}</｜DSML｜ parameter>
            </｜DSML｜ invoke>
            </｜DSML｜ calls>
        """.trimIndent()

        val parsed = station.parseDispatchOutputMulti(MultimodalContent(text = raw))
        assertNotNull(parsed)
        assertEquals(2, parsed.paths.size)

        val first = parsed.paths[0]
        assertEquals("fs_read_range", first.pathName)
        assertEquals("src/Main.kt", first.inputData["path"]?.jsonPrimitive?.content)
        assertEquals(1, first.inputData["startLine"]?.jsonPrimitive?.int)
        assertEquals(120, first.inputData["endLine"]?.jsonPrimitive?.int)

        val second = parsed.paths[1]
        assertEquals("workspace_files", second.pathName)
        assertEquals("invoke", second.inputData["op"]?.jsonPrimitive?.content)
        assertEquals("fs.write", second.inputData["pathName"]?.jsonPrimitive?.content)
        val argsObj = second.inputData["args"]?.jsonObject
        assertNotNull(argsObj)
        assertEquals("out.txt", argsObj["path"]?.jsonPrimitive?.content)
        assertEquals("hello", argsObj["content"]?.jsonPrimitive?.content)
    }

    @Test
    fun `parseDispatchOutputMulti recovers function_calls without space after bar and ASCII pipe tags`()
    {
        val station = createMultiStation()
        val raw = """
            <｜DSML｜function_calls>
            <｜DSML｜invoke name="fs_read_range">
            <｜DSML｜parameter name="path" string="true">README.md</｜DSML｜parameter>
            </｜DSML｜invoke>
            </｜DSML｜function_calls>
            <|DSML| invoke name="fs_read_range">
            <|DSML| parameter name="path" string="true">build.gradle.kts</|DSML| parameter>
            </|DSML| invoke>
        """.trimIndent()

        val parsed = station.parseDispatchOutputMulti(MultimodalContent(text = raw))
        assertNotNull(parsed)
        assertEquals(2, parsed.paths.size)
        assertEquals("README.md", parsed.paths[0].inputData["path"]?.jsonPrimitive?.content)
        assertEquals("build.gradle.kts", parsed.paths[1].inputData["path"]?.jsonPrimitive?.content)
    }

    @Test
    fun `parseDispatchOutputMulti recovers wrapper invoke with paths array`()
    {
        val station = createMultiStation()
        val raw = """
            <｜DSML｜ invoke name="dispatch">
            <｜DSML｜ parameter name="paths" string="false">[
              {"pathName":"fs_read_range","inputData":{"path":"A.kt"},"pathSelectionRationale":"read A"},
              {"pathName":"fs_read_range","inputData":{"path":"B.kt"},"pathSelectionRationale":"read B"}
            ]</｜DSML｜ parameter>
            </｜DSML｜ invoke>
        """.trimIndent()

        val parsed = station.parseDispatchOutputMulti(MultimodalContent(text = raw))
        assertNotNull(parsed)
        assertEquals(2, parsed.paths.size)
        assertEquals("A.kt", parsed.paths[0].inputData["path"]?.jsonPrimitive?.content)
        assertEquals("B.kt", parsed.paths[1].inputData["path"]?.jsonPrimitive?.content)
    }

    @Test
    fun `parseDispatchOutputMulti recovers structured args even when tagged string true`()
    {
        val station = createMultiStation()
        val raw = """
            <｜DSML｜ invoke name="workspace_files">
            <｜DSML｜ parameter name="op" string="true">invoke</｜DSML｜ parameter>
            <｜DSML｜ parameter name="pathName" string="true">fs.stat</｜DSML｜ parameter>
            <｜DSML｜ parameter name="args" string="true">{"path":"src/App.kt"}</｜DSML｜ parameter>
            </｜DSML｜ invoke>
        """.trimIndent()

        val parsed = station.parseDispatchOutputMulti(MultimodalContent(text = raw))
        assertNotNull(parsed)
        assertEquals(1, parsed.paths.size)
        val argsObj = parsed.paths[0].inputData["args"]?.jsonObject
        assertNotNull(argsObj)
        assertEquals("src/App.kt", argsObj["path"]?.jsonPrimitive?.content)
    }

    @Test
    fun `parseDispatchOutput recovers single DSML invoke block`()
    {
        val station = createSingleStation()
        val raw = """
            <｜DSML｜ calls>
            <｜DSML｜ invoke name="fs_read_range">
            <｜DSML｜ parameter name="path" string="true">AGENTS.md</｜DSML｜ parameter>
            <｜DSML｜ parameter name="startLine" string="false">10</｜DSML｜ parameter>
            </｜DSML｜ invoke>
            </｜DSML｜ calls>
        """.trimIndent()

        val parsed = station.parseDispatchOutput(MultimodalContent(text = raw))
        assertNotNull(parsed)
        assertEquals("fs_read_range", parsed.pathName)
        assertEquals("AGENTS.md", parsed.inputData["path"]?.jsonPrimitive?.content)
        assertEquals(10, parsed.inputData["startLine"]?.jsonPrimitive?.int)
    }

    @Test
    fun `parseDispatchOutputMulti still rejects plain single-shape PathRequest JSON`()
    {
        val station = createMultiStation()
        val raw = """{"pathName":"fs_read_range","inputData":{"path":"AGENTS.md"}}"""
        assertNull(station.parseDispatchOutputMulti(MultimodalContent(text = raw)))
    }

    @Test
    fun `parseDispatchOutputMulti unwraps DSML invoke name paths with pathName and inputData`()
    {
        val station = createMultiStation()
        val raw = """
            <｜DSML｜ calls>
            <｜DSML｜ invoke name="paths">
            <｜DSML｜ parameter name="inputData" string="false">{"path": "tests/e2e/fixtures.ts"}</｜DSML｜ parameter>
            <｜DSML｜ parameter name="pathName" string="true">fs_read_range</｜DSML｜ parameter>
            <｜DSML｜ parameter name="pathSelectionRationale" string="true">Read shared selectors</｜DSML｜ parameter>
            </｜DSML｜ invoke>
            <｜DSML｜ invoke name="paths">
            <｜DSML｜ parameter name="inputData" string="false">{"op": "invoke", "pathName": "fs.stat", "args": {"path": "README.md"}}</｜DSML｜ parameter>
            <｜DSML｜ parameter name="pathName" string="true">workspace_files</｜DSML｜ parameter>
            <｜DSML｜ parameter name="pathSelectionRationale" string="true">Stat readme</｜DSML｜ parameter>
            </｜DSML｜ invoke>
            </｜DSML｜ calls>
        """.trimIndent()

        val parsed = station.parseDispatchOutputMulti(MultimodalContent(text = raw))
        assertNotNull(parsed)
        assertEquals(2, parsed.paths.size)

        val first = parsed.paths[0]
        assertEquals("fs_read_range", first.pathName)
        assertEquals("tests/e2e/fixtures.ts", first.inputData["path"]?.jsonPrimitive?.content)
        assertEquals("Read shared selectors", first.pathSelectionRationale)

        val second = parsed.paths[1]
        assertEquals("workspace_files", second.pathName)
        assertEquals("invoke", second.inputData["op"]?.jsonPrimitive?.content)
        assertEquals("fs.stat", second.inputData["pathName"]?.jsonPrimitive?.content)
        assertEquals("Stat readme", second.pathSelectionRationale)
    }

    @Test
    fun `parseDispatchOutputMulti unwraps DSML invoke name paths or path with inline params`()
    {
        val station = createMultiStation()
        val raw = """
            <｜DSML｜ calls>
            <｜DSML｜ invoke name="path">
            <｜DSML｜ parameter name="pathName" string="true">fs_read_range</｜DSML｜ parameter>
            <｜DSML｜ parameter name="path" string="true">src/App.kt</｜DSML｜ parameter>
            <｜DSML｜ parameter name="startLine" string="false">1</｜DSML｜ parameter>
            <｜DSML｜ parameter name="pathSelectionRationale" string="true">Inspect app</｜DSML｜ parameter>
            <｜DSML｜ parameter name="gatewayRequest" string="true">gw-1</｜DSML｜ parameter>
            </｜DSML｜ invoke>
            </｜DSML｜ calls>
        """.trimIndent()

        val parsed = station.parseDispatchOutputMulti(MultimodalContent(text = raw))
        assertNotNull(parsed)
        assertEquals(1, parsed.paths.size)

        val req = parsed.paths[0]
        assertEquals("fs_read_range", req.pathName)
        assertEquals("Inspect app", req.pathSelectionRationale)
        assertEquals("gw-1", req.gatewayRequest)
        assertEquals("src/App.kt", req.inputData["path"]?.jsonPrimitive?.content)
        assertEquals(1, req.inputData["startLine"]?.jsonPrimitive?.int)
        assertNull(req.inputData["pathName"])
        assertNull(req.inputData["pathSelectionRationale"])
        assertNull(req.inputData["gatewayRequest"])
    }

    @Test
    fun `parseDispatchOutputMulti unwraps args arguments parameters and input wrappers on direct DSML invokes`()
    {
        val station = createMultiStation()
        val raw = """
            <｜DSML｜ calls>
            <｜DSML｜ invoke name="shell_exec">
            <｜DSML｜ parameter name="args" string="false">{"command":"node --test"}</｜DSML｜ parameter>
            </｜DSML｜ invoke>
            <｜DSML｜ invoke name="shell_exec">
            <｜DSML｜ parameter name="arguments" string="true">{"command":"git status"}</｜DSML｜ parameter>
            </｜DSML｜ invoke>
            <｜DSML｜ invoke name="shell_exec">
            <｜DSML｜ parameter name="parameters" string="true">{"command":"ls -la"}</｜DSML｜ parameter>
            </｜DSML｜ invoke>
            <｜DSML｜ invoke name="shell_exec">
            <｜DSML｜ parameter name="input" string="false">{"command":"pwd"}</｜DSML｜ parameter>
            </｜DSML｜ invoke>
            </｜DSML｜ calls>
        """.trimIndent()

        val parsed = station.parseDispatchOutputMulti(MultimodalContent(text = raw))
        assertNotNull(parsed)
        assertEquals(4, parsed.paths.size)
        assertEquals("node --test", parsed.paths[0].inputData["command"]?.jsonPrimitive?.content)
        assertNull(parsed.paths[0].inputData["args"])
        assertEquals("git status", parsed.paths[1].inputData["command"]?.jsonPrimitive?.content)
        assertNull(parsed.paths[1].inputData["arguments"])
        assertEquals("ls -la", parsed.paths[2].inputData["command"]?.jsonPrimitive?.content)
        assertNull(parsed.paths[2].inputData["parameters"])
        assertEquals("pwd", parsed.paths[3].inputData["command"]?.jsonPrimitive?.content)
        assertNull(parsed.paths[3].inputData["input"])
    }

    @Test
    fun `parseDispatchOutputMulti normalizes alias keys inside DSML paths array wrapper`()
    {
        val station = createMultiStation()
        val raw = """
            <｜DSML｜ invoke name="dispatch">
            <｜DSML｜ parameter name="paths" string="false">[
              {"name":"shell_exec","args":{"command":"echo hi"}},
              {"tool":"fs_read_range","arguments":"{\"path\":\"README.md\"}"}
            ]</｜DSML｜ parameter>
            </｜DSML｜ invoke>
        """.trimIndent()

        val parsed = station.parseDispatchOutputMulti(MultimodalContent(text = raw))
        assertNotNull(parsed)
        assertEquals(2, parsed.paths.size)
        assertEquals("shell_exec", parsed.paths[0].pathName)
        assertEquals("echo hi", parsed.paths[0].inputData["command"]?.jsonPrimitive?.content)
        assertEquals("fs_read_range", parsed.paths[1].pathName)
        assertEquals("README.md", parsed.paths[1].inputData["path"]?.jsonPrimitive?.content)
    }
}
