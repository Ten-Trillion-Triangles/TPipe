#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*
 * Exercises TPipe_Codex_Values_normalize, which drives Codex's pure value
 * types (CodexJwtClaims.parse, CodexAccountInfo, CodexModelCatalog) through
 * their real constructors and companion parsers, and the GenericOpenAI
 * ChatResponse parse-handle quartet, so the C side reproduces the JVM's
 * exact construction, defaults, and JSON round-trip.
 */

static int checks;
static int failures;

static void check(int condition, const char* description) {
    ++checks;
    if (condition) {
        printf("PASS: %s\n", description);
    } else {
        printf("FAIL: %s\n", description);
        ++failures;
    }
}

static char* read_norm(graal_isolatethread_t* thread, const char* doc, const char* description) {
    int required = 0;
    int status = TPipe_Codex_Values_normalize(thread, doc, NULL, &required);
    check(status == TPIPE_OK && required > 0, description);
    if (status != TPIPE_OK || required <= 0) {
        return NULL;
    }

    char* result = (char*) calloc((size_t) required, 1);
    check(result != NULL, "allocate normalize output buffer");
    if (result == NULL) {
        return NULL;
    }

    int capacity = required;
    status =
        TPipe_Codex_Values_normalize(thread, doc, result, &capacity);
    check(status == TPIPE_OK && capacity == required,
          "read normalize output through sized C output buffer");
    if (status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) {
        return 1;
    }

    int init_status = TPipe_init(thread, NULL);
    check(init_status == TPIPE_OK, "initialize TPipe");
    if (init_status != TPIPE_OK) {
        graal_tear_down_isolate(thread);
        return 1;
    }

    /* JWT claims: base64url payload, parsed through the companion parser. */
    char* out = read_norm(
        thread,
        "{\"op\":\"jwtClaims\",\"token\":\"h.eyJlbWFpbCI6ImFAYi5jIiwiZXhwIjoxMjM0NTY3ODkwfQ.sig\"}",
        "query jwt claims size");
    if (out != NULL) {
        check(strstr(out, "\"parsed\":true") != NULL, "the claims parse through the companion parser");
        check(strstr(out, "\"email\":\"a@b.c\"") != NULL, "the claim email round-trips");
        check(strstr(out, "\"expirationEpochSeconds\":1234567890") != NULL, "the exp claim round-trips");
        free(out);
    }

    out = read_norm(
        thread,
        "{\"op\":\"jwtClaims\",\"token\":\"garbage\"}",
        "query malformed jwt size");
    if (out != NULL) {
        check(strstr(out, "\"parsed\":false") != NULL, "a malformed token reports parsed=false");
        free(out);
    }

    /* Account info: nullable slots + boolean default. */
    out = read_norm(
        thread,
        "{\"op\":\"accountInfo\",\"accountId\":\"acc-1\",\"planType\":\"pro\",\"isFedramp\":true,\"workspaceId\":\"ws-1\"}",
        "query account info size");
    if (out != NULL) {
        check(strstr(out, "\"accountId\":\"acc-1\"") != NULL, "the account id round-trips");
        check(strstr(out, "\"planType\":\"pro\"") != NULL, "the plan type round-trips");
        check(strstr(out, "\"isFedramp\":true") != NULL, "the supplied fedramp flag round-trips");
        check(strstr(out, "\"workspaceId\":\"ws-1\"") != NULL, "the workspace id round-trips");
        check(strstr(out, "\"chatgptUserId\":null") != NULL, "an omitted chatgpt user stays null");
        free(out);
    }

    out = read_norm(
        thread,
        "{\"op\":\"accountInfo\",\"accountId\":\"acc-2\"}",
        "query minimal account info size");
    if (out != NULL) {
        check(strstr(out, "\"isFedramp\":false") != NULL, "the default fedramp flag is false");
        check(strstr(out, "\"planType\":null") != NULL, "an omitted plan type stays null");
        free(out);
    }

    /* Model catalog: nested tiers, per-model defaults, the derived etag. */
    out = read_norm(
        thread,
        "{\"op\":\"modelCatalog\",\"fetchedAtMillis\":1700000000000,\"etag\":\"e-1\",\"models\":["
        "{\"slug\":\"gpt-x\",\"displayName\":\"GPT X\",\"priority\":1,"
        "\"supportedReasoningLevels\":[\"low\",\"high\"],\"contextWindow\":128000,"
        "\"maxContextWindow\":200000,\"effectiveContextWindowPercent\":0.75,"
        "\"inputModalities\":[\"text\",\"image\"],\"supportsVerbosity\":true,"
        "\"serviceTiers\":[{\"id\":\"fast\",\"name\":\"Fast\"},{\"id\":\"batch\"}],"
        "\"defaultServiceTier\":\"fast\"},"
        "{\"slug\":\"gpt-y\"}]} ",
        "query model catalog size");
    if (out != NULL) {
        check(strstr(out, "\"slug\":\"gpt-x\"") != NULL, "the rich model round-trips");
        check(strstr(out, "\"priority\":1") != NULL, "the model priority round-trips");
        check(strstr(out, "\"contextWindow\":128000") != NULL, "the context window round-trips");
        check(strstr(out, "\"id\":\"fast\"") != NULL, "the nested service tier round-trips");
        check(strstr(out, "\"defaultServiceTier\":\"fast\"") != NULL, "the default service tier round-trips");
        check(strstr(out, "\"slug\":\"gpt-y\"") != NULL, "the minimal model round-trips");
        check(strstr(out, "\"supportedReasoningLevels\":[]") != NULL, "omitted list defaults stay empty");
        check(strstr(out, "\"etag\":\"e-1\"") != NULL, "the catalog etag round-trips");
        check(strstr(out, "\"fetchedAtMillis\":1700000000000") != NULL, "the fetch timestamp round-trips");
        free(out);
    }

    /* Codex transport-contract constants: the full const surface is enumerated. */
    out = read_norm(thread, "{\"op\":\"codexConstants\"}", "query codex constants size");
    if (out != NULL) {
        check(strstr(out, "\"AUTH_BASE_URL\":\"https://auth.openai.com\"") != NULL,
            "the auth issuer constant round-trips");
        check(strstr(out, "\"CODEX_BASE_URL\":\"https://chatgpt.com/backend-api/codex\"") != NULL,
            "the codex base url constant round-trips");
        check(strstr(out, "\"DEFAULT_CLIENT_ID\":\"app_EMoamEEZ73f0CkXaXp7hrann\"") != NULL,
            "the default client id constant round-trips");
        check(strstr(out, "\"DEVICE_LOGIN_TIMEOUT_MILLIS\":900000") != NULL,
            "the device login timeout constant round-trips");
        check(strstr(out, "\"CLIENT_VERSION\":\"tpipe-1.0.0\"") != NULL,
            "the client version constant round-trips");
        free(out);
    }

    /* Codex credential path resolution: explicit overrides win over the home fallbacks. */
    out = read_norm(
        thread,
        "{\"op\":\"codexPaths\",\"userHome\":\"/home/u\","
        "\"environment\":{\"TPIPE_CODEX_AUTH_FILE\":\"/opt/tpipe/auth.json\",\"CODEX_HOME\":\"/opt/codex\"}}",
        "query codex paths (overrides) size");
    if (out != NULL) {
        check(strstr(out, "\"tpipeAuthFile\":\"/opt/tpipe/auth.json\"") != NULL,
            "the explicit auth-file override wins");
        check(strstr(out, "\"codexCliAuthFile\":\"/opt/codex/auth.json\"") != NULL,
            "the CODEX_HOME override resolves to auth.json");
        free(out);
    }
    out = read_norm(
        thread,
        "{\"op\":\"codexPaths\",\"userHome\":\"/home/u\"}",
        "query codex paths (defaults) size");
    if (out != NULL) {
        check(strstr(out, "\"tpipeAuthFile\":\"/home/u/.tpipe/codex/auth.json\"") != NULL,
            "the default tpipe path falls back to the user home");
        check(strstr(out, "\"codexCliAuthFile\":\"/home/u/.codex/auth.json\"") != NULL,
            "the default cli path falls back to the user home");
        free(out);
    }

    /* An unknown op rejects with the route error. */
    int size = 0;
    int rc = TPipe_Codex_Values_normalize(thread, "{\"op\":\"nope\"}", NULL, &size);
    check(rc == -1, "an unknown op rejects with the route error");

    /* A null document rejects with NULL_ARGUMENT. */
    rc = TPipe_Codex_Values_normalize(thread, NULL, NULL, &size);
    check(rc == TPIPE_ERR_NULL_ARGUMENT, "a null document rejects with NULL_ARGUMENT");

    /* GenericOpenAI ChatResponse parse-handle quartet. */
    tpipe_handle_t chat = TPipe_GenericOpenAI_ChatResponse_parseHandle(
        thread,
        "{\"id\":\"chatcmpl-1\",\"created\":1700000000,\"model\":\"gpt-x\","
        "\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\"hi\"},\"finish_reason\":\"stop\"}],"
        "\"usage\":{\"prompt_tokens\":5,\"completion_tokens\":2,\"total_tokens\":7},"
        "\"system_fingerprint\":\"fp\"}");
    check(chat != 0, "the chat response parses into a retained handle");
    if (chat != 0) {
        int jsonSize = 0;
        int status = TPipe_GenericOpenAI_ChatResponse_getJson(thread, chat, NULL, &jsonSize);
        check(status == TPIPE_OK && jsonSize > 0, "query chat response json size");
        char* jsonBuf = (char*) calloc((size_t) jsonSize, 1);
        check(jsonBuf != NULL, "allocate chat response json buffer");
        if (jsonBuf != NULL) {
            status = TPipe_GenericOpenAI_ChatResponse_getJson(thread, chat, jsonBuf, &jsonSize);
            check(status == TPIPE_OK, "read chat response json");
            check(strstr(jsonBuf, "\"id\":\"chatcmpl-1\"") != NULL, "the response id round-trips");
            check(strstr(jsonBuf, "\"model\":\"gpt-x\"") != NULL, "the model round-trips");
            check(strstr(jsonBuf, "\"promptTokens\":5") != NULL, "the snake_case wire usage maps to camel fields");
            check(strstr(jsonBuf, "\"finishReason\":\"stop\"") != NULL, "the finish reason round-trips");

            int fieldSize = 0;
            status = TPipe_GenericOpenAI_ChatResponse_getFieldJson(thread, chat, "usage", NULL, &fieldSize);
            check(status == TPIPE_OK && fieldSize > 0, "query chat response field size");
            char* fieldBuf = (char*) calloc((size_t) fieldSize, 1);
            check(fieldBuf != NULL, "allocate chat response field buffer");
            if (fieldBuf != NULL) {
                status = TPipe_GenericOpenAI_ChatResponse_getFieldJson(thread, chat, "usage", fieldBuf, &fieldSize);
                check(status == TPIPE_OK, "read chat response field");
                check(strstr(fieldBuf, "\"totalTokens\":7") != NULL, "the nested usage field round-trips");
                free(fieldBuf);
            }
            free(jsonBuf);
        }
        check(TPipe_GenericOpenAI_ChatResponse_release(thread, chat) == TPIPE_OK, "release the chat response");
    }

    int shutdown_rc = TPipe_shutdown(thread);
    int finalize_rc = TPipe_finalize(thread);
    check(shutdown_rc == TPIPE_OK, "shutdown TPipe");
    check(finalize_rc == TPIPE_OK, "finalize TPipe");
    graal_tear_down_isolate(thread);

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
