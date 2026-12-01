#include "graalvm_abi.h"

#include <stdio.h>
#include <string.h>

static int checks = 0;
static int failures = 0;
static int observer_calls = 0;

static void check(int cond, const char* msg) {
    checks++;
    if (cond) {
        printf("PASS: %s\n", msg);
    } else {
        failures++;
        printf("FAIL: %s\n", msg);
    }
}

static void on_pumpstation_event(uint64_t user_data, const char* event_json, size_t event_json_len) {
    (void) user_data;
    (void) event_json;
    (void) event_json_len;
    observer_calls++;
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    if (graal_create_isolate(NULL, NULL, &thread) != 0 || thread == NULL) {
        fprintf(stderr, "Failed to create isolate\n");
        return 1;
    }
    if (TPipe_init(thread, NULL) != TPIPE_OK) {
        fprintf(stderr, "Failed to init TPipe\n");
        graal_tear_down_isolate(thread);
        return 1;
    }

    char buf[16384];
    int sz = 0;
    int has_val = 0;

    /* 1. MultimodalContent forceTargets & gatewayRequests */
    tpipe_handle_t mc = TPipe_Content_create(thread);
    check(mc != 0, "Content created");
    check(TPipe_MultimodalContent_force(thread, mc, TPIPE_PUMP_STATION_FORCE_TARGET_JUDGE) == TPIPE_OK, "MultimodalContent_force");
    sz = (int) sizeof(buf);
    check(TPipe_MultimodalContent_getForceTargetsJson(thread, mc, buf, &sz) == TPIPE_OK && strstr(buf, "Judge") != NULL, "getForceTargetsJson");
    check(TPipe_MultimodalContent_setForceTargetsJson(thread, mc, "[\"Summary\"]", 1) == TPIPE_OK, "setForceTargetsJson");
    check(TPipe_MultimodalContent_setForceTargetsJson(thread, mc, NULL, 0) == TPIPE_OK, "clearForceTargets");
    check(TPipe_MultimodalContent_requestGateway(thread, mc, "gate-alpha") == TPIPE_OK, "requestGateway");
    sz = (int) sizeof(buf);
    check(TPipe_MultimodalContent_getGatewayRequestsJson(thread, mc, buf, &sz) == TPIPE_OK && strstr(buf, "gate-alpha") != NULL, "getGatewayRequestsJson");
    check(TPipe_MultimodalContent_setGatewayRequestsJson(thread, mc, "[\"gate-beta\"]", 1) == TPIPE_OK, "setGatewayRequestsJson");
    TPipe_Content_release(thread, mc);

    /* 2. PathRequest gatewayRequest & inputData */
    tpipe_handle_t pr = TPipe_PathRequest_create(thread);
    check(pr != 0, "PathRequest created");
    sz = (int) sizeof(buf);
    has_val = -1;
    check(TPipe_PathRequest_getGatewayRequest(thread, pr, buf, &sz, &has_val) == TPIPE_OK && has_val == 0, "getGatewayRequest initially null");
    check(TPipe_PathRequest_setGatewayRequest(thread, pr, "gate-x", 1) == TPIPE_OK, "setGatewayRequest");
    sz = (int) sizeof(buf);
    check(TPipe_PathRequest_getGatewayRequest(thread, pr, buf, &sz, &has_val) == TPIPE_OK && has_val == 1 && strcmp(buf, "gate-x") == 0, "getGatewayRequest updated");
    check(TPipe_PathRequest_setInputDataJson(thread, pr, "{\"arg\":123}") == TPIPE_OK, "setInputDataJson");
    sz = (int) sizeof(buf);
    check(TPipe_PathRequest_getInputDataJson(thread, pr, buf, &sz) == TPIPE_OK && strstr(buf, "123") != NULL, "getInputDataJson");
    TPipe_PathRequest_release(thread, pr);

    /* 3. PumpStation Slice E routes */
    tpipe_handle_t ps = TPipe_PumpStation_create(thread);
    check(ps != 0, "PumpStation created");
    check(TPipe_PumpStation_setIncludeRejectedDispatchOutputInRepairPrompt(thread, ps, 1) == TPIPE_OK, "setIncludeRejectedDispatchOutputInRepairPrompt");
    check(TPipe_PumpStation_getIncludeRejectedDispatchOutputInRepairPrompt(thread, ps) == 1, "getIncludeRejectedDispatchOutputInRepairPrompt");
    check(TPipe_PumpStation_setRetainRejectedDispatchOutputInTurnHistory(thread, ps, 0) == TPIPE_OK, "setRetainRejectedDispatchOutputInTurnHistory");
    check(TPipe_PumpStation_getRetainRejectedDispatchOutputInTurnHistory(thread, ps) == 0, "getRetainRejectedDispatchOutputInTurnHistory");

    tpipe_handle_t wcfg = TPipe_PumpStationWaitConfiguration_create(thread);
    check(wcfg != 0 && TPipe_PumpStationWaitConfiguration_getDefaultPollIntervalMs(thread, wcfg) == 50, "WaitConfig defaultPollIntervalMs");
    check(TPipe_PumpStationWaitConfiguration_setDefaultPollIntervalMs(thread, wcfg, 100) == TPIPE_OK, "setDefaultPollIntervalMs");
    check(TPipe_PumpStationWaitConfiguration_getDefaultPollIntervalMs(thread, wcfg) == 100, "getDefaultPollIntervalMs updated");
    TPipe_PumpStationWaitConfiguration_release(thread, wcfg);

    check(TPipe_PumpStation_cancelAllWaits(thread, ps) == TPIPE_OK, "cancelAllWaits");
    sz = (int) sizeof(buf);
    check(TPipe_PumpStation_waitUntilAllPathsSettledJson(thread, ps, "wait-e", NULL, 0, 50, 1, buf, &sz) == TPIPE_OK
          && strstr(buf, "Resolved") != NULL, "waitUntilAllPathsSettledJson");

    tpipe_callback_token_t obs_tok = TPipe_RegisterLambda(
        thread, TPIPE_CALLBACK_KIND_VOID_STRING, (void (*)(void)) on_pumpstation_event, NULL);
    tpipe_handle_t sub = TPipe_PumpStation_addEventObserverCallback(thread, ps, obs_tok);
    check(sub != 0, "addEventObserverCallback");
    check(TPipe_PumpStation_removeEventObserverSubscription(thread, sub) == TPIPE_OK, "removeEventObserverSubscription");
    TPipe_UnregisterLambda(thread, obs_tok);

    tpipe_handle_t isvc = TPipe_PumpStation_getInterruptServiceHandle(thread, ps);
    tpipe_handle_t ssvc = TPipe_PumpStation_getSteeringServiceHandle(thread, ps);
    tpipe_handle_t c_int = TPipe_Content_create(thread);
    check(TPipe_PumpStationInterruptService_enqueueNextBoundary(thread, isvc, c_int) == TPIPE_OK, "InterruptService_enqueueNextBoundary");
    check(TPipe_PumpStationInterruptService_enqueueNextBoundaryText(thread, isvc, "next-text") == TPIPE_OK, "InterruptService_enqueueNextBoundaryText");
    check(TPipe_PumpStationSteeringService_enqueueNextBoundary(thread, ssvc, c_int) == TPIPE_OK, "SteeringService_enqueueNextBoundary");
    TPipe_Content_release(thread, c_int);

    sz = (int) sizeof(buf);
    check(TPipe_PumpStation_getDefaultGatewayPrompt(thread, buf, &sz) == TPIPE_OK && strlen(buf) > 20, "getDefaultGatewayPrompt");

    /* 4. SuperPath bulk & protocol routes */
    tpipe_handle_t sp = TPipe_SuperPath_create(thread);
    tpipe_handle_t p1 = TPipe_PathObject_create(thread);
    tpipe_handle_t p2 = TPipe_PathObject_create(thread);
    TPipe_PathObject_setPathName(thread, p1, "alpha");
    TPipe_PathObject_setPathName(thread, p2, "beta");
    char handles_json[128];
    snprintf(handles_json, sizeof(handles_json), "[%llu,%llu]", (unsigned long long) p1, (unsigned long long) p2);
    check(TPipe_SuperPath_addPathsJson(thread, sp, handles_json) == TPIPE_OK, "SuperPath_addPathsJson");
    sz = (int) sizeof(buf);
    check(TPipe_SuperPath_getContainedPathHandlesJson(thread, sp, buf, &sz) == TPIPE_OK && buf[0] == '[', "getContainedPathHandlesJson");
    snprintf(handles_json, sizeof(handles_json), "[%llu]", (unsigned long long) p1);
    check(TPipe_SuperPath_setContainedPathsJson(thread, sp, handles_json) == TPIPE_OK, "setContainedPathsJson");
    check(TPipe_SuperPath_hidePathsJson(thread, sp, "[\"alpha\"]", "maint", 1) == TPIPE_OK, "hidePathsJson");
    check(TPipe_SuperPath_isPathVisible(thread, sp, "alpha", ps) == 0, "alpha hidden");
    check(TPipe_SuperPath_showPathsJson(thread, sp, "[\"alpha\"]") == TPIPE_OK, "showPathsJson");
    check(TPipe_SuperPath_isPathVisible(thread, sp, "alpha", ps) == 1, "alpha shown");
    sz = (int) sizeof(buf);
    check(TPipe_SuperPath_resolveProtocolSchema(thread, sp, buf, &sz) == TPIPE_OK && strstr(buf, TPIPE_SUPER_PATH_SUPER_PATH_NAME) != NULL, "resolveProtocolSchema");
    sz = (int) sizeof(buf);
    check(TPipe_SuperPath_getProtocolConstantsJson(thread, buf, &sz) == TPIPE_OK && strstr(buf, "maxRecursionDepth") != NULL, "getProtocolConstantsJson");
    TPipe_PathObject_release(thread, p1);
    TPipe_PathObject_release(thread, p2);
    TPipe_SuperPath_release(thread, sp);
    TPipe_PumpStation_release(thread, ps);

    /* 5. TodoListTask id/status/effectiveStatus */
    tpipe_handle_t task = TPipe_TodoListTask_create(thread);
    check(TPipe_TodoListTask_setId(thread, task, "t-9") == TPIPE_OK, "TodoListTask_setId");
    sz = (int) sizeof(buf);
    check(TPipe_TodoListTask_getId(thread, task, buf, &sz) == TPIPE_OK && strcmp(buf, "t-9") == 0, "TodoListTask_getId");
    check(TPipe_TodoListTask_setStatus(thread, task, "in_progress") == TPIPE_OK, "TodoListTask_setStatus");
    sz = (int) sizeof(buf);
    check(TPipe_TodoListTask_getStatus(thread, task, buf, &sz) == TPIPE_OK && strcmp(buf, "in_progress") == 0, "TodoListTask_getStatus");
    sz = (int) sizeof(buf);
    check(TPipe_TodoListTask_effectiveStatus(thread, task, buf, &sz) == TPIPE_OK && strcmp(buf, "InProgress") == 0, "TodoListTask_effectiveStatus");
    TPipe_TodoListTask_release(thread, task);

    /* 6. Pipe.isStallAbortInFlight & GenericOpenAIPipe.enableStreamingWithOptions */
    tpipe_handle_t pipe = TPipe_Pipe_create(thread);
    check(TPipe_Pipe_isStallAbortInFlight(thread, pipe) == 0, "Pipe_isStallAbortInFlight");
    TPipe_Pipe_release(thread, pipe);

    tpipe_handle_t goai = TPipe_GenericOpenAIPipe_create(thread);
    check(TPipe_GenericOpenAIPipe_enableStreamingWithOptions(thread, goai, 0, 1, 0) == TPIPE_OK, "GenericOpenAIPipe_enableStreamingWithOptions");
    TPipe_GenericOpenAIPipe_release(thread, goai);

    /* 7. ContextBank.requireAccessSuspend & Scoped */
    TPipe_TPipeConfig_setConfigDir(thread, "/tmp/tpipe_slice_e_test");
    TPipe_TPipeConfig_setInstanceID(thread, "slice-e-c");
    const char* key = "c_slice_e_access_key";
    tpipe_handle_t cw = TPipe_Context_create(thread);
    check(TPipe_ContextBank_emplaceSuspendModeJson(thread, key, "{\"contextElements\":[]}", 0, 1, 0) == TPIPE_OK, "seed context");
    int reg_rc = TPipe_ContextBank_registerResourceMetadataJson(
        thread, key, "{\"resourceKind\":\"CONTEXT_WINDOW\",\"resourceId\":\"c_slice_e_access_key\",\"schemaVersion\":1}");
    if (reg_rc != TPIPE_OK) {
        fprintf(stderr, "registerResourceMetadataJson rc=%d err=%s\n", reg_rc, TPipe_getLastError(thread));
    }
    check(reg_rc == TPIPE_OK, "register resource metadata");
    check(TPipe_ContextBank_requireAccessSuspend(thread, key, 0, 0, 1) == TPIPE_OK, "unscoped requireAccessSuspend");
    tpipe_handle_t ro_scope = TPipe_ContextAccess_issueRootScopeJson(
        thread, "c-reader", "{\"readableResources\":[{\"resource\":\"c_slice_e_access_key\"}]}", 1);
    check(ro_scope != 0, "issue read-only scope");
    check(TPipe_ContextBank_requireAccessSuspendScoped(thread, ro_scope, key, 0, 0, 1) == TPIPE_OK, "scoped READ allowed");
    check(TPipe_ContextBank_requireAccessSuspendScoped(thread, ro_scope, key, 0, 1, 1) == TPIPE_ERR_ACCESS_DENIED, "scoped WRITE denied");
    TPipe_ContextAccess_releaseScope(thread, ro_scope);
    TPipe_ContextBank_deleteResourceMetadata(thread, key, 0);
    TPipe_ContextBank_deleteKey(thread, key, 1);
    TPipe_Context_release(thread, cw);

    TPipe_shutdown(thread);
    TPipe_finalize(thread);
    graal_tear_down_isolate(thread);

    printf("Slice E C fixture: %d checks, %d failures\n", checks, failures);
    return failures == 0 ? 0 : 1;
}
