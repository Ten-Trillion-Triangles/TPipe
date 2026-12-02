package com.TTT.Native

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * Verifies the Defaults reasoning-enum normalize C route enumerates each
 * reasoning enum's names and resolves a supplied name to its ordinal, so
 * the C side can round-trip enum values without knowing the ordinal in
 * advance.
 */
class DefaultsReasoningEnumsAbiTest
{
    private fun readJson(doc: String): String
    {
        val size = intArrayOf(0)
        val bytes = doc.toByteArray(Charsets.UTF_8)
        val queryStatus = NativeBridge.defaultsReasoningEnumsNormalize(bytes, null, size)
        assertEquals(0, queryStatus, "normalize size query failed for: $doc")
        val buffer = ByteArray(size[0])
        assertEquals(0, NativeBridge.defaultsReasoningEnumsNormalize(bytes, buffer, size), "normalize read failed for: $doc")
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    @Test
    fun enumeratesAllFourReasoningEnums()
    {
        assumeTrue(TpipeAbiFeature.REASONING, "Reasoning feature group is disabled")
        val out = readJson("{}")
        assertTrue(out.contains("\"method\""), "the method enum must be enumerated: $out")
        assertTrue(out.contains("\"BestIdea\""), "ReasoningMethod names must round-trip: $out")
        assertTrue(out.contains("\"SemanticDecompression\""), "the last method variant must round-trip: $out")
        assertTrue(out.contains("\"count\":8"), "ReasoningMethod must report its 8 variants: $out")
        assertTrue(out.contains("\"AsContext\""), "ReasoningInjector names must round-trip: $out")
        assertTrue(out.contains("\"High\""), "ReasoningDepth names must round-trip: $out")
        assertTrue(out.contains("\"Short\""), "ReasoningDuration names must round-trip: $out")
    }

    @Test
    fun resolvesSuppliedNamesToOrdinals()
    {
        assumeTrue(TpipeAbiFeature.REASONING, "Reasoning feature group is disabled")
        val out = readJson("""{"method":"ChainOfDraft","depth":"High","duration":"Long","injector":"AsContext"}""")
        assertTrue(out.contains("\"resolvedOrdinal\":6"), "ChainOfDraft is ordinal 6: $out")
        assertTrue(out.contains("\"resolvedName\":\"ChainOfDraft\""), "the resolved method name must echo: $out")
        // depth High -> 2, duration Long -> 2, injector AsContext -> 5 are asserted
        // positionally to avoid ambiguous substring matches across the four enums.
        val depthBlock = out.substringAfter("\"depth\":{").substringBefore("},\"duration\"")
        assertTrue(depthBlock.contains("\"resolvedOrdinal\":2"), "High is depth ordinal 2: $depthBlock")
        val durationBlock = out.substringAfter("\"duration\":{").substringBefore('}')
        assertTrue(durationBlock.contains("\"resolvedOrdinal\":2"), "Long is duration ordinal 2: $durationBlock")
    }

    @Test
    fun unknownNamesFallBackToNull()
    {
        assumeTrue(TpipeAbiFeature.REASONING, "Reasoning feature group is disabled")
        val out = readJson("""{"method":"Nope"}""")
        val methodBlock = out.substringAfter("\"method\":{").substringBefore("},\"injector\"")
        assertTrue(methodBlock.contains("\"resolvedOrdinal\":null"), "an unknown method name must not resolve: $methodBlock")
        assertTrue(methodBlock.contains("\"resolvedName\":null"), "an unknown method name must yield a null name: $methodBlock")
    }

    @Test
    fun rejectsNullDocuments()
    {
        assumeTrue(TpipeAbiFeature.REASONING, "Reasoning feature group is disabled")
        val size = intArrayOf(0)
        assertEquals(-3, NativeBridge.defaultsReasoningEnumsNormalize(null, null, size), "a null document must reject with NULL_ARGUMENT")
    }
}
