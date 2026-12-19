#include "graalvm_abi.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static int checks = 0;
static int failures = 0;

static void check(int cond, const char* label) {
    checks++;
    if (!cond) {
        failures++;
        fprintf(stderr, "FAIL: %s\n", label);
    }
}

static char* handle_string_trigger_cb(uint64_t user_data, tpipe_handle_t target_handle) {
    (void)user_data;
    (void)target_handle;
    const char* msg = "c-health-trigger";
    char* out = (char*)malloc(strlen(msg) + 1);
    if (out != NULL) {
        strcpy(out, msg);
    }
    return out;
}

static char* echo_string_handle_string_cb(uint64_t user_data, const char* msg, size_t msg_len, tpipe_handle_t target_handle) {
    (void)user_data;
    (void)target_handle;
    char* out = (char*)malloc(msg_len + 1);
    if (out != NULL) {
        memcpy(out, msg, msg_len);
        out[msg_len] = '\0';
    }
    return out;
}

static void free_cb_result(void* ptr, void* user_data) {
    (void)user_data;
    free(ptr);
}

int main(void) {
    graal_isolate_t* isolate = NULL;
    graal_isolatethread_t* thread = NULL;
    if (graal_create_isolate(NULL, &isolate, &thread) != 0) {
        fprintf(stderr, "Failed to create GraalVM isolate\n");
        return 1;
    }

    check(TPipe_init(thread, NULL) == TPIPE_OK, "TPipe_init");

    /* Verify fixed PumpStationGatewaySetting ordinals */
    check(TPIPE_GATEWAY_SETTING_FOREGROUND_TURN_INTERVAL == 0, "gateway setting 0");
    check(TPIPE_GATEWAY_SETTING_BACKGROUND_TURN_INTERVAL == 1, "gateway setting 1");
    check(TPIPE_GATEWAY_SETTING_LOREBOOK_TURN_INTERVAL == 2, "gateway setting 2");
    check(TPIPE_GATEWAY_SETTING_SUMMARY_TURN_INTERVAL == 3, "gateway setting 3");
    check(TPIPE_GATEWAY_SETTING_MAX_CONCURRENT_FOREGROUND_AGENTS == 4, "gateway setting 4");
    check(TPIPE_GATEWAY_SETTING_MAX_CONCURRENT_BACKGROUND_AGENTS == 5, "gateway setting 5");
    check(TPIPE_GATEWAY_SETTING_COMPACTION_THRESHOLD == 6, "gateway setting 6");
    check(TPIPE_GATEWAY_SETTING_MAX_TURN_HISTORY_SIZE == 7, "gateway setting 7");
    check(TPIPE_GATEWAY_SETTING_MAX_TURNS == 8, "gateway setting 8");

    char buf[4096];
    int sz = 0;

    /* PumpStation intervals & dispatch failure guard */
    tpipe_handle_t ps = TPipe_PumpStation_create(thread);
    check(ps != 0, "PumpStation_create");
    int val = 0, has_val = 0;

    check(TPipe_PumpStation_getLorebookTurnInterval(thread, ps, NULL, &has_val) == TPIPE_ERR_NULL_ARGUMENT, "getLorebookTurnInterval null arg");
    check(TPipe_PumpStation_getLorebookTurnInterval(thread, ps, &val, &has_val) == TPIPE_OK && has_val == 0, "getLorebookTurnInterval default null");
    check(TPipe_PumpStation_setLorebookTurnInterval(thread, ps, 5, 1) == TPIPE_OK, "setLorebookTurnInterval 5");
    check(TPipe_PumpStation_getLorebookTurnInterval(thread, ps, &val, &has_val) == TPIPE_OK && has_val == 1 && val == 5, "getLorebookTurnInterval 5");
    check(TPipe_PumpStation_setLorebookTurnInterval(thread, ps, 0, 0) == TPIPE_OK, "clear LorebookTurnInterval");

    check(TPipe_PumpStation_getSummaryTurnInterval(thread, ps, &val, &has_val) == TPIPE_OK && has_val == 0, "getSummaryTurnInterval default null");
    check(TPipe_PumpStation_setSummaryTurnInterval(thread, ps, 8, 1) == TPIPE_OK, "setSummaryTurnInterval 8");
    check(TPipe_PumpStation_getSummaryTurnInterval(thread, ps, &val, &has_val) == TPIPE_OK && has_val == 1 && val == 8, "getSummaryTurnInterval 8");
    check(TPipe_PumpStation_setSummaryTurnInterval(thread, ps, 0, 0) == TPIPE_OK, "clear SummaryTurnInterval");

    check(TPipe_PumpStation_getMaxConsecutiveDispatchFailures(thread, ps, &val, &has_val) == TPIPE_OK && has_val == 0, "getMaxConsecutiveDispatchFailures default null");
    check(TPipe_PumpStation_setMaxConsecutiveDispatchFailures(thread, ps, 3, 1) == TPIPE_OK, "setMaxConsecutiveDispatchFailures 3");
    check(TPipe_PumpStation_getMaxConsecutiveDispatchFailures(thread, ps, &val, &has_val) == TPIPE_OK && has_val == 1 && val == 3, "getMaxConsecutiveDispatchFailures 3");
    check(TPipe_PumpStation_setMaxConsecutiveDispatchFailures(thread, ps, 0, 0) == TPIPE_OK, "clear MaxConsecutiveDispatchFailures");

    /* Health DITL hooks */
    tpipe_callback_token_t ht_tok = TPipe_RegisterLambdaWithResultDeallocator(
        thread, TPIPE_CALLBACK_KIND_HANDLE_STRING, (void (*)(void))handle_string_trigger_cb, NULL, free_cb_result);
    tpipe_callback_token_t shs_tok = TPipe_RegisterLambdaWithResultDeallocator(
        thread, TPIPE_CALLBACK_KIND_STRING_HANDLE_STRING, (void (*)(void))echo_string_handle_string_cb, NULL, free_cb_result);
    check(ht_tok != 0, "register HANDLE_STRING");
    check(shs_tok != 0, "register STRING_HANDLE_STRING");

    check(TPipe_PumpStation_setHealthTriggerFunctionCallback(thread, ps, ht_tok) == TPIPE_OK, "setHealthTriggerFunctionCallback");
    check(TPipe_PumpStation_hasHealthTriggerFunction(thread, ps) == 1, "hasHealthTriggerFunction 1");
    check(TPipe_PumpStation_clearHealthTriggerFunctionCallback(thread, ps) == TPIPE_OK, "clearHealthTriggerFunctionCallback");
    check(TPipe_PumpStation_hasHealthTriggerFunction(thread, ps) == 0, "hasHealthTriggerFunction 0");

    check(TPipe_PumpStation_setPreHealthContextFunctionCallback(thread, ps, shs_tok) == TPIPE_OK, "setPreHealthContextFunctionCallback");
    check(TPipe_PumpStation_hasPreHealthContextFunction(thread, ps) == 1, "hasPreHealthContextFunction 1");
    check(TPipe_PumpStation_clearPreHealthContextFunctionCallback(thread, ps) == TPIPE_OK, "clearPreHealthContextFunctionCallback");
    check(TPipe_PumpStation_hasPreHealthContextFunction(thread, ps) == 0, "hasPreHealthContextFunction 0");

    check(TPipe_PumpStation_setPostHealthCheckFunctionCallback(thread, ps, shs_tok) == TPIPE_OK, "setPostHealthCheckFunctionCallback");
    check(TPipe_PumpStation_hasPostHealthCheckFunction(thread, ps) == 1, "hasPostHealthCheckFunction 1");
    check(TPipe_PumpStation_clearPostHealthCheckFunctionCallback(thread, ps) == TPIPE_OK, "clearPostHealthCheckFunctionCallback");
    check(TPipe_PumpStation_hasPostHealthCheckFunction(thread, ps) == 0, "hasPostHealthCheckFunction 0");

    /* GatewayConfig createEx + summary llmRequestable (true and false) */
    tpipe_handle_t gw_cfg = TPipe_PumpStationGatewayConfig_createEx(
        thread, "c-gate-ex", 0, 0, "sys", "usr",
        TPIPE_GATEWAY_PROMPT_PLACEMENT_BEFORE_HISTORY, TPIPE_GATEWAY_HISTORY_SOURCE_FULL, NULL, 0, 0, 1);
    check(gw_cfg != 0, "GatewayConfig_createEx true");
    sz = (int)sizeof(buf);
    check(TPipe_PumpStationGatewayConfig_getSummaryJson(thread, gw_cfg, buf, &sz) == TPIPE_OK &&
          strstr(buf, "\"llmRequestable\":true") != NULL, "GatewayConfig_getSummaryJson llmRequestable=true");
    TPipe_PumpStationGatewayConfig_release(thread, gw_cfg);

    tpipe_handle_t gw_cfg_off = TPipe_PumpStationGatewayConfig_createEx(
        thread, "c-gate-off", 0, 0, NULL, NULL,
        TPIPE_GATEWAY_PROMPT_PLACEMENT_BEFORE_HISTORY, TPIPE_GATEWAY_HISTORY_SOURCE_FULL, NULL, 2, 1, 0);
    check(gw_cfg_off != 0, "GatewayConfig_createEx false");
    sz = (int)sizeof(buf);
    check(TPipe_PumpStationGatewayConfig_getSummaryJson(thread, gw_cfg_off, buf, &sz) == TPIPE_OK &&
          strstr(buf, "\"llmRequestable\":false") != NULL &&
          strstr(buf, "\"todoTaskNumber\":2") != NULL, "GatewayConfig_getSummaryJson llmRequestable=false");
    TPipe_PumpStationGatewayConfig_release(thread, gw_cfg_off);

    /* SuperPath aliases + invalid JSON error */
    tpipe_handle_t sp = TPipe_SuperPath_create(thread);
    check(sp != 0, "SuperPath_create");
    check(TPipe_SuperPath_registerAlias(thread, sp, "alt1", "target") == TPIPE_OK, "SuperPath_registerAlias");
    check(TPipe_SuperPath_registerAliasesJson(thread, sp, "target", "[\"alt2\",\"alt3\"]") == TPIPE_OK, "SuperPath_registerAliasesJson");
    check(TPipe_SuperPath_registerAliasesJson(thread, sp, "target", "{bad") != TPIPE_OK, "SuperPath_registerAliasesJson invalid");
    sz = (int)sizeof(buf);
    check(TPipe_SuperPath_getAliasesForJson(thread, sp, "target", buf, &sz) == TPIPE_OK &&
          strcmp(buf, "[\"alt1\",\"alt2\",\"alt3\"]") == 0, "SuperPath_getAliasesForJson");
    TPipe_SuperPath_release(thread, sp);

    /* PathExecutionStructuredException / PathStructuredError + invalid JSON error */
    const char* err_json = "{\"code\":\"BAD_ARG\",\"message\":\"missing id\",\"pathName\":\"search\",\"retryable\":false,\"details\":{\"field\":\"id\"}}";
    tpipe_handle_t ex_h = TPipe_PathExecutionStructuredException_createFromJson(thread, err_json);
    check(ex_h != 0, "PathExecutionStructuredException_createFromJson");
    sz = (int)sizeof(buf);
    check(TPipe_PathExecutionStructuredException_getErrorJson(thread, ex_h, buf, &sz) == TPIPE_OK &&
          strstr(buf, "\"code\":\"BAD_ARG\"") != NULL && strstr(buf, "\"retryable\":false") != NULL,
          "PathExecutionStructuredException_getErrorJson");
    TPipe_Throwable_release(thread, ex_h);
    check(TPipe_PathExecutionStructuredException_createFromJson(thread, "{invalid") == 0, "PathExecutionStructuredException invalid JSON");

    /* TokenUsage cache fields */
    tpipe_handle_t tu = TPipe_TokenUsage_create(thread);
    check(tu != 0, "TokenUsage_create");
    check(TPipe_TokenUsage_setCacheReadInputTokens(thread, tu, "12") == TPIPE_OK, "setCacheReadInputTokens");
    check(TPipe_TokenUsage_setCacheCreationInputTokens(thread, tu, "34") == TPIPE_OK, "setCacheCreationInputTokens");
    check(TPipe_TokenUsage_setTotalCacheReadInputTokens(thread, tu, "56") == TPIPE_OK, "setTotalCacheReadInputTokens");
    check(TPipe_TokenUsage_setTotalCacheCreationInputTokens(thread, tu, "78") == TPIPE_OK, "setTotalCacheCreationInputTokens");
    sz = (int)sizeof(buf);
    check(TPipe_TokenUsage_getCacheReadInputTokens(thread, tu, buf, &sz) == TPIPE_OK && strcmp(buf, "12") == 0, "getCacheReadInputTokens");
    sz = (int)sizeof(buf);
    check(TPipe_TokenUsage_getCacheCreationInputTokens(thread, tu, buf, &sz) == TPIPE_OK && strcmp(buf, "34") == 0, "getCacheCreationInputTokens");
    sz = (int)sizeof(buf);
    check(TPipe_TokenUsage_getTotalCacheReadInputTokens(thread, tu, buf, &sz) == TPIPE_OK && strcmp(buf, "56") == 0, "getTotalCacheReadInputTokens");
    sz = (int)sizeof(buf);
    check(TPipe_TokenUsage_getTotalCacheCreationInputTokens(thread, tu, buf, &sz) == TPIPE_OK && strcmp(buf, "78") == 0, "getTotalCacheCreationInputTokens");
    TPipe_TokenUsage_release(thread, tu);

    /* Pipe cache accessors + addChildUsageWithCache */
    tpipe_handle_t pipe = TPipe_Pipe_create(thread);
    check(pipe != 0, "Pipe_create");
    check(TPipe_Pipe_addChildUsageWithCache(thread, pipe, "child-c", 10, 20, 30, 40) == TPIPE_OK, "addChildUsageWithCache");
    check(TPipe_Pipe_getCacheReadInputTokens(thread, pipe) == 0, "Pipe_getCacheReadInputTokens");
    check(TPipe_Pipe_getCacheCreationInputTokens(thread, pipe) == 0, "Pipe_getCacheCreationInputTokens");
    check(TPipe_Pipe_getTotalCacheReadInputTokens(thread, pipe) == 30, "Pipe_getTotalCacheReadInputTokens");
    check(TPipe_Pipe_getTotalCacheCreationInputTokens(thread, pipe) == 40, "Pipe_getTotalCacheCreationInputTokens");
    sz = (int)sizeof(buf);
    check(TPipe_Pipe_getChildPipeTokensJson(thread, pipe, buf, &sz) == TPIPE_OK &&
          strstr(buf, "\"cacheReadInputTokens\":30") != NULL &&
          strstr(buf, "\"cacheCreationInputTokens\":40") != NULL &&
          strstr(buf, "\"totalCacheReadInputTokens\":30") != NULL &&
          strstr(buf, "\"totalCacheCreationInputTokens\":40") != NULL,
          "Pipe_getChildPipeTokensJson cache fields");
    TPipe_Pipe_release(thread, pipe);

    /* ConverseHistoryMessageBuilder with exact ConverseRole ordinals */
    sz = (int)sizeof(buf);
    check(TPipe_ConverseHistoryMessageBuilder_mapRoleToWire(thread, TPIPE_CONVERSE_ROLE_ASSISTANT, buf, &sz) == TPIPE_OK &&
          strcmp(buf, "assistant") == 0, "mapRoleToWire assistant");
    sz = (int)sizeof(buf);
    check(TPipe_ConverseHistoryMessageBuilder_mapRoleToWire(thread, TPIPE_CONVERSE_ROLE_AGENT, buf, &sz) == TPIPE_OK &&
          strcmp(buf, "assistant") == 0, "mapRoleToWire agent");
    sz = (int)sizeof(buf);
    check(TPipe_ConverseHistoryMessageBuilder_mapRoleToWire(thread, TPIPE_CONVERSE_ROLE_USER, buf, &sz) == TPIPE_OK &&
          strcmp(buf, "user") == 0, "mapRoleToWire user");

    tpipe_handle_t content = TPipe_Content_create(thread);
    check(content != 0, "Content_create");
    check(TPipe_Content_setText(thread, content, "hello") == TPIPE_OK, "Content_setText");
    check(TPipe_ConverseHistoryMessageBuilder_hasStructuredHistory(thread, content) == 0, "hasStructuredHistory 0");

    tpipe_handle_t hist = TPipe_ConverseHistory_create(thread);
    check(hist != 0, "ConverseHistory_create");
    check(TPipe_ConverseHistory_add(thread, hist, TPIPE_CONVERSE_ROLE_USER, "hello") == TPIPE_OK, "ConverseHistory_add user");
    check(TPipe_ConverseHistory_add(thread, hist, TPIPE_CONVERSE_ROLE_ASSISTANT, "hi there") == TPIPE_OK, "ConverseHistory_add assistant");
    sz = (int)sizeof(buf);
    check(TPipe_ConverseHistoryMessageBuilder_buildMultiTurnMessagesJson(thread, hist, "next", 1, buf, &sz) == TPIPE_OK &&
          strcmp(buf, "[{\"role\":\"user\",\"text\":\"hello\"},{\"role\":\"assistant\",\"text\":\"hi there\"},{\"role\":\"user\",\"text\":\"next\"}]") == 0,
          "buildMultiTurnMessagesJson exact alternating sequence");

    TPipe_ConverseHistory_release(thread, hist);
    TPipe_Content_release(thread, content);

    TPipe_UnregisterLambda(thread, shs_tok);
    TPipe_UnregisterLambda(thread, ht_tok);
    TPipe_PumpStation_release(thread, ps);
    TPipe_shutdown(thread);
    graal_tear_down_isolate(thread);

    printf("ABI drift catch-up C fixture: %d checks, %d failures\n", checks, failures);
    return failures == 0 ? 0 : 1;
}
