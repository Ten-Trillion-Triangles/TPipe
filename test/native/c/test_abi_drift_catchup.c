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

static int g_chunk_count = 0;
static int g_saw_stdout_chunk = 0;
static int g_saw_stderr_chunk = 0;
static int g_saw_py_chunk = 0;
static int g_proc_started_count = 0;

static void on_output_chunk_cb(uint64_t user_data, const char* stream, size_t stream_len, const char* chunk, size_t chunk_len) {
    (void)user_data;
    g_chunk_count++;
    if (stream_len == 6 && memcmp(stream, "stdout", 6) == 0) {
        g_saw_stdout_chunk = 1;
        if (chunk_len >= 13) {
            const char* needle = "pcp_stream_ok";
            for (size_t i = 0; i + 13 <= chunk_len; i++) {
                if (memcmp(chunk + i, needle, 13) == 0) {
                    g_saw_py_chunk = 1;
                    break;
                }
            }
        }
    }
    if (stream_len == 6 && memcmp(stream, "stderr", 6) == 0) {
        g_saw_stderr_chunk = 1;
    }
}

static void on_process_started_cb(uint64_t user_data, tpipe_handle_t proc_handle) {
    (void)user_data;
    if (proc_handle != 0) {
        g_proc_started_count++;
    }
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

    /* Main bdf5d6e8 catch-up: PumpStation flags */
    check(TPipe_PumpStation_isRecordMultiPathCallAttribution(thread, ps) == 0, "isRecordMultiPathCallAttribution default 0");
    check(TPipe_PumpStation_setRecordMultiPathCallAttribution(thread, ps, 1) == TPIPE_OK, "setRecordMultiPathCallAttribution 1");
    check(TPipe_PumpStation_isRecordMultiPathCallAttribution(thread, ps) == 1, "isRecordMultiPathCallAttribution 1");
    check(TPipe_PumpStation_setRecordMultiPathCallAttribution(thread, ps, 0) == TPIPE_OK, "setRecordMultiPathCallAttribution 0");

    check(TPipe_PumpStation_isStreamInternalControlAgents(thread, ps) == 1, "isStreamInternalControlAgents default 1");
    check(TPipe_PumpStation_setStreamInternalControlAgents(thread, ps, 0) == TPIPE_OK, "setStreamInternalControlAgents 0");
    check(TPipe_PumpStation_isStreamInternalControlAgents(thread, ps) == 0, "isStreamInternalControlAgents 0");
    check(TPipe_PumpStation_setStreamInternalControlAgents(thread, ps, 1) == TPIPE_OK, "setStreamInternalControlAgents 1");

    /* MCP supported protocol versions & stdio PCP binding surface */
    sz = (int)sizeof(buf);
    check(TPipe_MCP_protocolHandler_getSupportedProtocolVersionsJson(thread, buf, &sz) == TPIPE_OK &&
          buf[0] == '[' && strstr(buf, "202") != NULL, "MCP supported protocol versions JSON");
    tpipe_handle_t mcp_cfg = TPipe_MCP_stdioClientConfig_create(thread, "{\"command\":[\"echo\",\"ok\"],\"namespacePrefix\":\"local__\"}");
    check(mcp_cfg != 0, "MCP_stdioClientConfig_create namespacePrefix");
    sz = (int)sizeof(buf);
    check(TPipe_MCP_stdioClientConfig_toJson(thread, mcp_cfg, buf, &sz) == TPIPE_OK &&
          strstr(buf, "\"namespacePrefix\":\"local__\"") != NULL, "MCP_stdioClientConfig_toJson namespacePrefix");
    TPipe_MCP_stdioClientConfig_release(thread, mcp_cfg);

    tpipe_handle_t pcp_ctx = TPipe_PcpContext_create(thread);
    check(pcp_ctx != 0, "PcpContext_create");
    check(TPipe_MCP_stdioClient_bindToolsToPcp(thread, 0, pcp_ctx) == TPIPE_ERR_INVALID_HANDLE, "MCP_stdioClient_bindToolsToPcp invalid handle");
    check(TPipe_MCP_stdioClient_bindToolsToPcpNamespaced(thread, 0, pcp_ctx, "local__", 1) == TPIPE_ERR_INVALID_HANDLE, "MCP_stdioClient_bindToolsToPcpNamespaced invalid handle");
    check(TPipe_MCP_stdioClient_toPcpContext(thread, 0, "local__", 1) == (tpipe_handle_t)TPIPE_ERR_INVALID_HANDLE, "MCP_stdioClient_toPcpContext invalid handle");

    /* PCP streaming & KotlinScriptOutputReceiver */
    tpipe_callback_token_t chunk_tok = TPipe_RegisterLambda(
        thread, TPIPE_CALLBACK_KIND_VOID_TWO_STRING, (void (*)(void))on_output_chunk_cb, NULL);
    tpipe_callback_token_t proc_tok = TPipe_RegisterLambda(
        thread, TPIPE_CALLBACK_KIND_HANDLE_VOID, (void (*)(void))on_process_started_cb, NULL);
    check(chunk_tok != 0, "register VOID_TWO_STRING");
    check(proc_tok != 0, "register HANDLE_VOID");

    g_chunk_count = 0;
    g_saw_stdout_chunk = 0;
    g_saw_stderr_chunk = 0;
    g_saw_py_chunk = 0;
    g_proc_started_count = 0;

    tpipe_handle_t rec = TPipe_KotlinScriptOutputReceiver_create(thread, chunk_tok);
    check(rec != 0, "KotlinScriptOutputReceiver_create");
    check(TPipe_KotlinScriptOutputReceiver_print(thread, rec, "hi") == TPIPE_OK, "KotlinScriptOutputReceiver_print");
    check(TPipe_KotlinScriptOutputReceiver_println(thread, rec, "!", 1) == TPIPE_OK, "KotlinScriptOutputReceiver_println text");
    check(TPipe_KotlinScriptOutputReceiver_println(thread, rec, NULL, 0) == TPIPE_OK, "KotlinScriptOutputReceiver_println blank");
    sz = (int)sizeof(buf);
    check(TPipe_KotlinScriptOutputReceiver_capturedStdout(thread, rec, buf, &sz) == TPIPE_OK &&
          strcmp(buf, "hi!\n\n") == 0, "KotlinScriptOutputReceiver_capturedStdout");
    check(g_chunk_count >= 3 && g_saw_stdout_chunk == 1, "KotlinScriptOutputReceiver live chunk callbacks");
    check(TPipe_KotlinScriptOutputReceiver_release(thread, rec) == TPIPE_OK, "KotlinScriptOutputReceiver_release");

    /* SubprocessOutputCapture streaming */
    g_chunk_count = 0;
    g_saw_stdout_chunk = 0;
    g_saw_stderr_chunk = 0;
    tpipe_handle_t sh_proc = TPipe_SubprocessOutputCapture_startProcessJson(
        thread, "[\"/bin/sh\",\"-c\",\"printf out1; printf err1 >&2\"]", "");
    check(sh_proc != 0, "SubprocessOutputCapture_startProcessJson");
    sz = (int)sizeof(buf);
    check(TPipe_SubprocessOutputCapture_captureStreamingJson(thread, sh_proc, 5000, 4096, chunk_tok, buf, &sz) == TPIPE_OK &&
          (strstr(buf, "\"timedOut\": false") != NULL || strstr(buf, "\"timedOut\":false") != NULL) &&
          strstr(buf, "out1") != NULL &&
          strstr(buf, "err1") != NULL, "SubprocessOutputCapture_captureStreamingJson");
    check(g_saw_stdout_chunk == 1 && g_saw_stderr_chunk == 1, "SubprocessOutputCapture live stdout/stderr chunks");
    TPipe_SubprocessOutputCapture_releaseProcess(thread, sh_proc);

    /* PythonExecutor / JavaScriptExecutor / KotlinExecutor streaming surface */
    tpipe_handle_t py_exec = TPipe_PythonExecutor_create(thread);
    tpipe_handle_t js_exec = TPipe_JavaScriptExecutor_create(thread);
    tpipe_handle_t kt_exec = TPipe_KotlinExecutor_create(thread);
    check(py_exec != 0 && js_exec != 0 && kt_exec != 0, "PCP executors created");

    const char* py_req = "{\"transport\":\"Python\",\"argumentsOrFunctionParams\":[\"print('pcp_stream_ok')\"]}";
    g_saw_py_chunk = 0;
    g_proc_started_count = 0;
    sz = (int)sizeof(buf);
    check(TPipe_PythonExecutor_executeStreamingJson(thread, py_exec, py_req, pcp_ctx, chunk_tok, proc_tok, buf, &sz) == TPIPE_OK &&
          (strstr(buf, "\"success\": true") != NULL || strstr(buf, "\"success\":true") != NULL) &&
          strstr(buf, "pcp_stream_ok") != NULL,
          "PythonExecutor_executeStreamingJson");
    check(g_saw_py_chunk == 1 && g_proc_started_count == 1, "PythonExecutor live chunk & process-start callbacks");

    sz = (int)sizeof(buf);
    check(TPipe_JavaScriptExecutor_executeStreamingJson(thread, js_exec, py_req, pcp_ctx, 99998, 0, buf, &sz) == TPIPE_ERR_INVALID_ARGUMENT,
          "JavaScriptExecutor_executeStreamingJson rejects invalid callback token");
    sz = (int)sizeof(buf);
    check(TPipe_KotlinExecutor_executeStreamingJson(thread, kt_exec, py_req, pcp_ctx, 99998, NULL, buf, &sz) == TPIPE_ERR_INVALID_ARGUMENT,
          "KotlinExecutor_executeStreamingJson rejects invalid callback token");

    TPipe_KotlinExecutor_release(thread, kt_exec);
    TPipe_JavaScriptExecutor_release(thread, js_exec);
    TPipe_PythonExecutor_release(thread, py_exec);
    TPipe_UnregisterLambda(thread, proc_tok);
    TPipe_UnregisterLambda(thread, chunk_tok);
    TPipe_PcpContext_release(thread, pcp_ctx);

    TPipe_UnregisterLambda(thread, shs_tok);
    TPipe_UnregisterLambda(thread, ht_tok);
    TPipe_PumpStation_release(thread, ps);
    TPipe_shutdown(thread);
    TPipe_finalize(thread);
    graal_tear_down_isolate(thread);

    printf("ABI drift catch-up C fixture: %d checks, %d failures\n", checks, failures);
    return failures == 0 ? 0 : 1;
}
