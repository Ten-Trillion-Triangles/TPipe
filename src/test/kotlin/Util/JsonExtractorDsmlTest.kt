package com.TTT.Util

import com.TTT.Pipeline.PathRequest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class JsonExtractorDsmlTest
{
    @Test
    fun `extractJson recovers JSON wrapped inside DSML parameter tags`()
    {
        val input = """
            <｜DSML｜ calls>
            <｜DSML｜ invoke name="judge">
            <｜DSML｜ parameter name="verdict" string="false">{"pathName": "fs_read_range", "pathSelectionRationale": "all tasks done"}</｜DSML｜ parameter>
            </｜DSML｜ invoke>
            </｜DSML｜ calls>
        """.trimIndent()

        val parsed = extractJson<PathRequest>(input)
        assertNotNull(parsed)
        assertEquals("fs_read_range", parsed.pathName)
        assertEquals("all tasks done", parsed.pathSelectionRationale)
    }

    @Test
    fun `extractAllJsonObjects strips DSML tags when stray DSML markup breaks raw extraction`()
    {
        val input = """
            {"pathName": "fs_edit", </｜DSML｜ parameter> "pathSelectionRationale": "recovered"}
            </｜DSML｜ invoke>
        """.trimIndent()

        val parsed = extractJson<PathRequest>(input)
        assertNotNull(parsed)
        assertEquals("fs_edit", parsed.pathName)
        assertEquals("recovered", parsed.pathSelectionRationale)
    }

    @Test
    fun `extractAllJsonObjects preserves legitimate DSML text inside valid JSON strings`()
    {
        val input = """{"pathName": "respond", "pathSelectionRationale": "saw <｜DSML｜ calls> tag in log"}"""

        val elements = extractAllJsonObjects(input)
        assertEquals(1, elements.size)
        val obj = elements.first() as JsonObject
        assertEquals("saw <｜DSML｜ calls> tag in log", obj["pathSelectionRationale"]?.jsonPrimitive?.content)

        val parsed = extractJson<PathRequest>(input)
        assertNotNull(parsed)
        assertEquals("saw <｜DSML｜ calls> tag in log", parsed.pathSelectionRationale)
    }
}
