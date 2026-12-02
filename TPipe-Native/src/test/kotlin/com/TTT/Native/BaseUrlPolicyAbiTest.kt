package com.TTT.Native

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * Verifies the BaseUrlPolicy C route drives the real
 * [genericOpenAIPipe.BaseUrlPolicy] surface: `validateAndNormalize` (HTTPS
 * required, loopback HTTP auto-allowed, trailing-slash trim) and
 * `isLoopbackUrl`, with faithful rejection reasons.
 */
class BaseUrlPolicyAbiTest
{
    private fun readJson(doc: String): Pair<Int, String>
    {
        val bytes = doc.toByteArray(Charsets.UTF_8)
        val size = intArrayOf(0)
        val queryStatus = NativeBridge.genericOpenAIBaseUrlPolicyNormalize(bytes, null, size)
        if(queryStatus < 0 && size[0] == 0) return queryStatus to ""
        val buffer = ByteArray(size[0])
        val readStatus = NativeBridge.genericOpenAIBaseUrlPolicyNormalize(bytes, buffer, size)
        return readStatus to String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    @Test
    fun validateAcceptsHttpsAndTrimsTrailingSlash()
    {
        assumeTrue(TpipeAbiFeature.PIPE, "Pipe feature group is disabled")
        val (status, out) = readJson("""{"op":"validate","url":"https://api.example.com/v1/"}""")
        assertEquals(0, status)
        assertTrue(out.contains("\"ok\":true"), "https must validate: $out")
        assertTrue(out.contains("https://api.example.com/v1"), "trailing slash must be trimmed: $out")
    }

    @Test
    fun validateRejectsPlainHttpForNonLoopback()
    {
        assumeTrue(TpipeAbiFeature.PIPE, "Pipe feature group is disabled")
        val (status, out) = readJson("""{"op":"validate","url":"http://api.example.com"}""")
        assertEquals(-5, status, "plain HTTP for a non-loopback host must be rejected")
        assertTrue(out.contains("\"ok\":false"), "the rejection must be emitted faithfully: $out")
        assertTrue(out.contains("reason"), "the rejection reason must be included: $out")
    }

    @Test
    fun validateAllowsLoopbackHttpAutomatically()
    {
        assumeTrue(TpipeAbiFeature.PIPE, "Pipe feature group is disabled")
        val (status, out) = readJson("""{"op":"validate","url":"http://127.0.0.1:8080"}""")
        assertEquals(0, status, "loopback HTTP is auto-allowed: $out")
        assertTrue(out.contains("\"ok\":true"), "loopback HTTP must validate: $out")
    }

    @Test
    fun validateAllowsInsecureHttpWhenFlagged()
    {
        assumeTrue(TpipeAbiFeature.PIPE, "Pipe feature group is disabled")
        val (status, out) = readJson("""{"op":"validate","url":"http://api.example.com","allowInsecure":true}""")
        assertEquals(0, status, "allowInsecure must permit non-loopback HTTP: $out")
        assertTrue(out.contains("\"ok\":true"), "the insecure flag must be honored: $out")
    }

    @Test
    fun loopbackClassification()
    {
        assumeTrue(TpipeAbiFeature.PIPE, "Pipe feature group is disabled")
        val (okStatus, okOut) = readJson("""{"op":"loopback","url":"http://localhost:9000"}""")
        assertEquals(0, okStatus)
        assertTrue(okOut.contains("\"loopback\":true"), "localhost must classify as loopback: $okOut")

        val (noStatus, noOut) = readJson("""{"op":"loopback","url":"https://api.example.com"}""")
        assertEquals(0, noStatus)
        assertTrue(noOut.contains("\"loopback\":false"), "a public host must classify as non-loopback: $noOut")

        val (bad, _) = readJson("""{"op":"bogus","url":"https://x"}""")
        assertEquals(-1, bad, "an unknown op must reject through the lastError channel")
    }
}
