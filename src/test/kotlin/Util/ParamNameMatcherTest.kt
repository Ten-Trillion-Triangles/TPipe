package com.TTT.Util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ParamNameMatcherTest
{
    @Test
    fun `splitIdentifierTokens handles camelCase, acronyms, and separators`()
    {
        assertEquals(listOf("symbol", "name"), splitIdentifierTokens("symbolName"))
        assertEquals(listOf("symbol", "name"), splitIdentifierTokens("symbol_name"))
        assertEquals(listOf("xml", "parser"), splitIdentifierTokens("XMLParser"))
        assertEquals(listOf("get", "http", "response", "code"), splitIdentifierTokens("getHTTPResponseCode"))
        assertEquals(listOf("max", "bytes", "value"), splitIdentifierTokens("max-bytes.value"))
        assertEquals(emptyList(), splitIdentifierTokens("   "))
    }

    @Test
    fun `findUniqueFuzzyParamRemaps matches unique prefix token and tight typos`()
    {
        assertEquals(
            mapOf("symbol" to "symbolName"),
            findUniqueFuzzyParamRemaps(listOf("symbol"), listOf("symbolName", "includePrivate"))
        )
        assertEquals(
            mapOf("symblName" to "symbolName"),
            findUniqueFuzzyParamRemaps(listOf("symblName"), listOf("symbolName"))
        )
        assertEquals(
            mapOf("symbolNmae" to "symbolName"),
            findUniqueFuzzyParamRemaps(listOf("symbolNmae"), listOf("symbolName"))
        )
        assertEquals(
            mapOf("qurey" to "query"),
            findUniqueFuzzyParamRemaps(listOf("qurey"), listOf("query", "limit"))
        )
    }

    @Test
    fun `findUniqueFuzzyParamRemaps respects allowSuffixMatch toggle`()
    {
        assertEquals(
            emptyMap(),
            findUniqueFuzzyParamRemaps(
                listOf("name"),
                listOf("symbolName", "limit"),
                allowSuffixMatch = false
            )
        )
        assertEquals(
            mapOf("name" to "symbolName"),
            findUniqueFuzzyParamRemaps(
                listOf("name"),
                listOf("symbolName", "limit"),
                allowSuffixMatch = true
            )
        )
    }

    @Test
    fun `findUniqueFuzzyParamRemaps fails closed on ambiguity and reverse collision`()
    {
        // Forward ambiguity: symbol matches both symbolName and symbolType.
        assertEquals(
            emptyMap(),
            findUniqueFuzzyParamRemaps(listOf("symbol"), listOf("symbolName", "symbolType"))
        )

        // Reverse collision: two unknown keys both claim symbolName.
        assertEquals(
            emptyMap(),
            findUniqueFuzzyParamRemaps(listOf("symbol", "symblName"), listOf("symbolName"))
        )

        // Suffix ambiguity even when allowSuffixMatch = true.
        assertEquals(
            emptyMap(),
            findUniqueFuzzyParamRemaps(
                listOf("name"),
                listOf("symbolName", "fileName"),
                allowSuffixMatch = true
            )
        )
    }

    @Test
    fun `findUniqueFuzzyParamRemaps rejects short and unrelated keys`()
    {
        assertEquals(emptyMap(), findUniqueFuzzyParamRemaps(listOf("a"), listOf("b")))
        assertEquals(emptyMap(), findUniqueFuzzyParamRemaps(listOf("id"), listOf("idx")))
        assertEquals(emptyMap(), findUniqueFuzzyParamRemaps(listOf("path"), listOf("data")))
        assertEquals(emptyMap(), findUniqueFuzzyParamRemaps(listOf("limit"), listOf("timeout")))
        assertFalse(isFuzzyParamMatch("query", "symbolName"))
        assertTrue(isFuzzyParamMatch("symbol", "symbolName"))
    }

    @Test
    fun `suggestSimilarParamNames ranks closest candidates first`()
    {
        val suggestions = suggestSimilarParamNames("symbol", listOf("limit", "symbolName", "query"))
        assertTrue(suggestions.isNotEmpty())
        assertEquals("symbolName", suggestions.first())
    }
}
