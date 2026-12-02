package com.TTT.Native

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * Verifies the Codex value normalize C route reproduces the JVM's exact
 * [codexPipe.auth.CodexJwtClaims] parse, [codexPipe.auth.CodexAccountInfo]
 * defaults, and [codexPipe.model.CodexModelCatalog] construction.
 */
class CodexValuesAbiTest
{
    private fun readJson(doc: String): String
    {
        val size = intArrayOf(0)
        val bytes = doc.toByteArray(Charsets.UTF_8)
        val queryStatus = NativeBridge.codexValuesNormalize(bytes, null, size)
        assertEquals(0, queryStatus, "normalize size query failed for: $doc")
        val buffer = ByteArray(size[0])
        assertEquals(0, NativeBridge.codexValuesNormalize(bytes, buffer, size), "normalize read failed for: $doc")
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    private fun reject(doc: String, expected: Int)
    {
        val size = intArrayOf(0)
        assertEquals(expected, NativeBridge.codexValuesNormalize(doc.toByteArray(Charsets.UTF_8), null, size), "expected $expected for: $doc")
    }

    @Test
    fun jwtClaimsParseThroughTheCompanionParser()
    {
        assumeTrue(TpipeAbiFeature.CODEX, "Codex feature group is disabled")
        val payload = """{"email":"a@b.c","https://api.openai.com/auth.chatgpt_plan_type":"pro","exp":1234567890}"""
        val b64 = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(payload.toByteArray())
        val out = readJson("""{"op":"jwtClaims","token":"h.$b64.sig"}""")
        assertTrue(out.contains("\"parsed\":true"), "a well-formed token must parse: $out")
        assertTrue(out.contains("\"email\":\"a@b.c\""), "the email claim must round-trip: $out")
        assertTrue(out.contains("\"chatgptPlanType\":\"pro\""), "the namespaced plan claim must round-trip: $out")
        assertTrue(out.contains("\"expirationEpochSeconds\":1234567890"), "the exp claim must round-trip: $out")

        val malformed = readJson("""{"op":"jwtClaims","token":"garbage"}""")
        assertTrue(malformed.contains("\"parsed\":false"), "a malformed token must report parsed=false: $malformed")
    }

    @Test
    fun accountInfoFillsNullablesAndDefaults()
    {
        assumeTrue(TpipeAbiFeature.CODEX, "Codex feature group is disabled")
        val full = readJson("""{"op":"accountInfo","accountId":"acc-1","planType":"pro","isFedramp":true,"workspaceId":"ws-1"}""")
        assertTrue(full.contains("\"accountId\":\"acc-1\""), "the account id must round-trip: $full")
        assertTrue(full.contains("\"isFedramp\":true"), "the supplied fedramp flag must round-trip: $full")
        assertTrue(full.contains("\"chatgptUserId\":null"), "an omitted chatgpt user must stay null: $full")

        val minimal = readJson("""{"op":"accountInfo","accountId":"acc-2"}""")
        assertTrue(minimal.contains("\"isFedramp\":false"), "the default fedramp flag must be false: $minimal")
        assertTrue(minimal.contains("\"planType\":null"), "an omitted plan type must stay null: $minimal")
    }

    @Test
    fun modelCatalogRoundTripsNestedTiersAndDefaults()
    {
        assumeTrue(TpipeAbiFeature.CODEX, "Codex feature group is disabled")
        val out = readJson(
            """{"op":"modelCatalog","fetchedAtMillis":1700000000000,"etag":"e-1","models":[
               {"slug":"gpt-x","displayName":"GPT X","priority":1,
                "supportedReasoningLevels":["low","high"],"contextWindow":128000,
                "maxContextWindow":200000,"effectiveContextWindowPercent":0.75,
                "inputModalities":["text","image"],"supportsVerbosity":true,
                "serviceTiers":[{"id":"fast","name":"Fast"},{"id":"batch"}],
                "defaultServiceTier":"fast"},
               {"slug":"gpt-y"}]}""",
        )
        assertTrue(out.contains("\"slug\":\"gpt-x\""), "the rich model must round-trip: $out")
        assertTrue(out.contains("\"priority\":1"), "the model priority must round-trip: $out")
        assertTrue(out.contains("\"contextWindow\":128000"), "the context window must round-trip: $out")
        assertTrue(out.contains("\"id\":\"fast\""), "the nested service tier must round-trip: $out")
        assertTrue(out.contains("\"defaultServiceTier\":\"fast\""), "the default service tier must round-trip: $out")
        assertTrue(out.contains("\"slug\":\"gpt-y\""), "the minimal model must round-trip: $out")
        assertTrue(out.contains("\"supportedReasoningLevels\":[]"), "omitted lists must default to empty: $out")
        assertTrue(out.contains("\"etag\":\"e-1\""), "the catalog etag must round-trip: $out")
        assertTrue(out.contains("\"fetchedAtMillis\":1700000000000"), "the fetch timestamp must round-trip: $out")
    }

    @Test
    fun chatResponseQuartetRoundTripsThroughTheGeneratedSerializer()
    {
        assumeTrue(TpipeAbiFeature.PIPE, "Pipe feature group is disabled")
        val chatJson =
            """{"id":"chatcmpl-1","created":1700000000,"model":"gpt-x",
               "choices":[{"index":0,"message":{"role":"assistant","content":"hi"},"finish_reason":"stop"}],
               "usage":{"prompt_tokens":5,"completion_tokens":2,"total_tokens":7},"system_fingerprint":"fp"}"""
        val handle = NativeBridge.genericOpenAIChatResponseParseHandle(chatJson.toByteArray(Charsets.UTF_8))
        assertTrue(handle != 0L, "the chat response must parse into a retained handle")
        val size = intArrayOf(0)
        assertEquals(0, NativeBridge.genericOpenAIChatResponseGetJson(handle, null, size))
        val buffer = ByteArray(size[0])
        assertEquals(0, NativeBridge.genericOpenAIChatResponseGetJson(handle, buffer, size))
        val json = String(buffer, 0, size[0] - 1, Charsets.UTF_8)
        assertTrue(json.contains("\"id\":\"chatcmpl-1\""), "the response id must round-trip: $json")
        assertTrue(json.contains("\"model\":\"gpt-x\""), "the model must round-trip: $json")
        assertTrue(json.contains("\"promptTokens\":5"), "the snake_case wire usage must map to camel fields: $json")
        assertTrue(json.contains("\"finishReason\":\"stop\""), "the finish reason must round-trip: $json")

        val fieldSize = intArrayOf(0)
        assertEquals(0, NativeBridge.genericOpenAIChatResponseGetFieldJson(handle, "usage".toByteArray(), null, fieldSize))
        val fieldBuffer = ByteArray(fieldSize[0])
        assertEquals(0, NativeBridge.genericOpenAIChatResponseGetFieldJson(handle, "usage".toByteArray(), fieldBuffer, fieldSize))
        val field = String(fieldBuffer, 0, fieldSize[0] - 1, Charsets.UTF_8)
        assertTrue(field.contains("\"totalTokens\":7"), "the nested usage field must round-trip: $field")
        assertEquals(0, NativeBridge.genericOpenAIChatResponseRelease(handle))
    }

    @Test
    fun codexConstantsEnumeratesTheTransportContract()
    {
        assumeTrue(TpipeAbiFeature.CODEX, "Codex feature group is disabled")
        val out = readJson("""{"op":"codexConstants"}""")
        assertTrue(out.contains("\"AUTH_BASE_URL\":\"https://auth.openai.com\""), "the auth issuer must round-trip: $out")
        assertTrue(out.contains("\"CODEX_BASE_URL\":\"https://chatgpt.com/backend-api/codex\""), "the codex base url must round-trip: $out")
        assertTrue(out.contains("\"DEFAULT_CLIENT_ID\":\"app_EMoamEEZ73f0CkXaXp7hrann\""), "the client id must round-trip: $out")
        assertTrue(out.contains("\"DEVICE_LOGIN_TIMEOUT_MILLIS\":900000"), "the device-login timeout millis must round-trip: $out")
        assertTrue(out.contains("\"CLIENT_VERSION\":\"tpipe-1.0.0\""), "the client version must round-trip: $out")
    }

    @Test
    fun codexPathsResolveOverrideAndDefaultLocations()
    {
        assumeTrue(TpipeAbiFeature.CODEX, "Codex feature group is disabled")
        val overridden = readJson("""{"op":"codexPaths","userHome":"/home/u","environment":{"TPIPE_CODEX_AUTH_FILE":"/opt/tpipe/auth.json","CODEX_HOME":"/opt/codex"}}""")
        assertTrue(overridden.contains("\"tpipeAuthFile\":\"/opt/tpipe/auth.json\""), "the explicit auth-file override must win: $overridden")
        assertTrue(overridden.contains("\"codexCliAuthFile\":\"/opt/codex/auth.json\""), "the CODEX_HOME override must resolve to auth.json: $overridden")

        val defaults = readJson("""{"op":"codexPaths","userHome":"/home/u"}""")
        assertTrue(defaults.contains("\"tpipeAuthFile\":\"/home/u/.tpipe/codex/auth.json\""), "the default tpipe path must fall back to the user home: $defaults")
        assertTrue(defaults.contains("\"codexCliAuthFile\":\"/home/u/.codex/auth.json\""), "the default cli path must fall back to the user home: $defaults")
    }

    @Test
    fun rejectsUnknownOpsAndNullDocs()
    {
        assumeTrue(TpipeAbiFeature.CODEX, "Codex feature group is disabled")
        reject("""{"op":"nope"}""", -1)
        val size = intArrayOf(0)
        assertEquals(-3, NativeBridge.codexValuesNormalize(null, null, size), "a null document must reject with NULL_ARGUMENT")
    }
}
