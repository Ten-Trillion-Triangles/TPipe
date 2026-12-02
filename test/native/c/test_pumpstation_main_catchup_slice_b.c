#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static int checks = 0;
static int failures = 0;

static void check(int condition, const char* description) {
    ++checks;
    if (condition) {
        printf("PASS: %s\n", description);
    } else {
        printf("FAIL: %s\n", description);
        ++failures;
    }
}

static int32_t bool_string_false_cb(uint64_t user_data, const char* s, size_t len) {
    (void) user_data;
    (void) s;
    (void) len;
    return 0;
}

static int32_t validation_false_cb(uint64_t user_data, tpipe_handle_t h) {
    (void) user_data;
    (void) h;
    return 0;
}

static const char* string_handle_allow_cb(uint64_t user_data, const char* msg, size_t len, tpipe_handle_t h) {
    (void) user_data;
    (void) msg;
    (void) len;
    (void) h;
    return NULL;
}

static void handle_void_noop_cb(uint64_t user_data, tpipe_handle_t h) {
    (void) user_data;
    (void) h;
}

static tpipe_handle_t handle_mmc_handle_null_cb(uint64_t user_data, tpipe_handle_t h, tpipe_handle_t mmc) {
    (void) user_data;
    (void) h;
    (void) mmc;
    return 0;
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    if (graal_create_isolate(NULL, NULL, &thread) != 0 || thread == NULL) {
        return 1;
    }
    if (TPipe_init(thread, NULL) != TPIPE_OK) {
        graal_tear_down_isolate(thread);
        return 1;
    }

    char buf[4096];
    int sz = 0;

    tpipe_handle_t ps = TPipe_PumpStation_create(thread);
    check(ps != 0, "PumpStation created");

    /* B1: Todo Configuration */
    check(TPipe_PumpStation_setTodoListPageKey(thread, ps, "c-ps-todo") == TPIPE_OK, "setTodoListPageKey");
    sz = (int) sizeof(buf);
    check(TPipe_PumpStation_getTodoListPageKey(thread, ps, buf, &sz) == TPIPE_OK && strcmp(buf, "c-ps-todo") == 0, "getTodoListPageKey");
    check(TPipe_PumpStation_setTodoInjectionPoint(thread, ps, TPIPE_TODO_INJECTION_AS_CONTEXT) == TPIPE_OK, "setTodoInjectionPoint");
    check(TPipe_PumpStation_getTodoInjectionPoint(thread, ps) == TPIPE_TODO_INJECTION_AS_CONTEXT, "getTodoInjectionPoint");
    check(TPipe_PumpStation_setTodoListInstructions(thread, ps, "i1") == TPIPE_OK, "setTodoListInstructions");
    check(TPipe_PumpStation_setJudgeTodoListInstructions(thread, ps, "i2") == TPIPE_OK, "setJudgeTodoListInstructions");
    check(TPipe_PumpStation_setGoalTodoListInstructions(thread, ps, "i3") == TPIPE_OK, "setGoalTodoListInstructions");
    check(TPipe_PumpStation_setSummaryTodoListInstructions(thread, ps, "i4") == TPIPE_OK, "setSummaryTodoListInstructions");

    /* B2: Pre-Memory-Write DITL Hook */
    tpipe_callback_token_t shs_tok = TPipe_RegisterLambda(thread, TPIPE_CALLBACK_KIND_STRING_HANDLE_STRING, (void (*)(void)) string_handle_allow_cb, NULL);
    check(TPipe_PumpStation_hasPreMemoryFunction(thread, ps) == 0, "hasPreMemoryFunction 0");
    check(TPipe_PumpStation_setPreMemoryFunctionCallback(thread, ps, shs_tok) == TPIPE_OK, "setPreMemoryFunctionCallback");
    check(TPipe_PumpStation_hasPreMemoryFunction(thread, ps) == 1, "hasPreMemoryFunction 1");
    check(TPipe_PumpStation_clearPreMemoryFunctionCallback(thread, ps) == TPIPE_OK, "clearPreMemoryFunctionCallback");
    check(TPipe_PumpStation_hasPreMemoryFunction(thread, ps) == 0, "hasPreMemoryFunction 0 after clear");

    /* B3: Force Trigger */
    check(TPipe_PumpStation_force(thread, ps, TPIPE_PUMP_STATION_FORCE_TARGET_JUDGE) == TPIPE_OK, "force Judge");
    check(TPipe_PumpStation_isForceArmed(thread, ps, TPIPE_PUMP_STATION_FORCE_TARGET_JUDGE) == 1, "isForceArmed 1");
    check(TPipe_PumpStation_consumeForce(thread, ps, TPIPE_PUMP_STATION_FORCE_TARGET_JUDGE) == 1, "consumeForce 1");
    check(TPipe_PumpStation_isForceArmed(thread, ps, TPIPE_PUMP_STATION_FORCE_TARGET_JUDGE) == 0, "isForceArmed 0");
    check(TPipe_PumpStation_force(thread, ps, TPIPE_PUMP_STATION_FORCE_TARGET_SUMMARY) == TPIPE_OK, "force Summary");
    check(TPipe_PumpStation_clearForces(thread, ps, 0, 0) == TPIPE_OK, "clearForces all");
    check(TPipe_PumpStation_isForceArmed(thread, ps, TPIPE_PUMP_STATION_FORCE_TARGET_SUMMARY) == 0, "Summary cleared");

    /* B4: Wait Policy */
    check(TPipe_PumpStation_setWaitAllPathsOnMultiDispatch(thread, ps, 1) == TPIPE_OK, "setWaitAllPathsOnMultiDispatch");
    check(TPipe_PumpStation_getWaitAllPathsOnMultiDispatch(thread, ps) == 1, "getWaitAllPathsOnMultiDispatch");
    check(TPipe_PumpStation_setWaitDefaultTimeoutMs(thread, ps, 3000, 1) == TPIPE_OK, "setWaitDefaultTimeoutMs");
    int64_t tmo = 0;
    int has_tmo = 0;
    check(TPipe_PumpStation_getWaitDefaultTimeoutMs(thread, ps, &tmo, &has_tmo) == TPIPE_OK && has_tmo == 1 && tmo == 3000, "getWaitDefaultTimeoutMs");

    tpipe_callback_token_t bs_tok = TPipe_RegisterLambda(thread, TPIPE_CALLBACK_KIND_BOOL_STRING, (void (*)(void)) bool_string_false_cb, NULL);
    tpipe_callback_token_t val_tok = TPipe_RegisterLambda(thread, TPIPE_CALLBACK_KIND_VALIDATION, (void (*)(void)) validation_false_cb, NULL);
    tpipe_handle_t wh1 = TPipe_PumpStation_requestWaitAllPathsSettled(thread, ps, "c-w1", "batch", 2000, 1);
    check(wh1 != 0, "requestWaitAllPathsSettled");
    check(TPipe_PumpStation_getActiveWaitCount(thread, ps) == 1, "activeWaitCount 1");
    sz = (int) sizeof(buf);
    check(TPipe_PumpStationWaitHandle_getWaitName(thread, wh1, buf, &sz) == TPIPE_OK && strcmp(buf, "c-w1") == 0, "getWaitName");
    sz = (int) sizeof(buf);
    check(TPipe_PumpStationWaitHandle_getSpecLabel(thread, wh1, buf, &sz) == TPIPE_OK && strcmp(buf, "AllPathsSettled") == 0, "getSpecLabel");
    int64_t req_ms = 0;
    check(TPipe_PumpStationWaitHandle_getRequestedAtMs(thread, wh1, &req_ms) == TPIPE_OK && req_ms > 0, "getRequestedAtMs");
    check(TPipe_PumpStationWaitHandle_signalRelease(thread, wh1) == TPIPE_OK, "signalRelease");
    sz = (int) sizeof(buf);
    check(TPipe_PumpStationWaitHandle_awaitResolutionJson(thread, wh1, 1000, 1, buf, &sz) == TPIPE_OK && strstr(buf, "Resolved") != NULL, "awaitResolutionJson");
    TPipe_PumpStationWaitHandle_release(thread, wh1);

    tpipe_handle_t wh2 = TPipe_PumpStation_requestWaitOnEvent(thread, ps, "c-w2", "wake", bs_tok, 1000, 1);
    check(wh2 != 0, "requestWaitOnEvent");
    check(TPipe_PumpStation_releaseWait(thread, ps, "c-w2") == TPIPE_OK, "releaseWait");
    TPipe_PumpStationWaitHandle_release(thread, wh2);

    tpipe_handle_t wh3 = TPipe_PumpStation_requestWaitOnCondition(thread, ps, "c-w3", val_tok, 25, 1000, 1);
    check(wh3 != 0, "requestWaitOnCondition");
    check(TPipe_PumpStation_cancelWait(thread, ps, "c-w3") == TPIPE_OK, "cancelWait");
    check(TPipe_PumpStationWaitHandle_cancel(thread, wh3) == TPIPE_OK, "waitHandle cancel");
    TPipe_PumpStationWaitHandle_release(thread, wh3);

    /* B5: SuperPath */
    tpipe_handle_t sp = TPipe_SuperPath_create(thread);
    tpipe_handle_t sp_as_po = TPipe_SuperPath_asPathObjectHandle(thread, sp);
    TPipe_PathObject_setPathName(thread, sp_as_po, "c-super");
    TPipe_PumpStation_addReservePathHandle(thread, ps, sp_as_po);
    tpipe_handle_t missing_sp = TPipe_PumpStation_getSuperPathHandle(thread, ps, "c-nonexistent");
    check(missing_sp == 0, "getSuperPathHandle returns 0 for missing");

    tpipe_handle_t p1 = TPipe_PathObject_create(thread);
    TPipe_PathObject_setPathName(thread, p1, "child-1");
    check(TPipe_SuperPath_addPath(thread, sp, p1) == TPIPE_OK, "SuperPath_addPath");
    check(TPipe_SuperPath_getContainedPathCount(thread, sp) == 1, "getContainedPathCount 1");
    sz = (int) sizeof(buf);
    check(TPipe_SuperPath_getContainedPathNamesJson(thread, sp, buf, &sz) == TPIPE_OK && strstr(buf, "child-1") != NULL, "getContainedPathNamesJson");
    check(TPipe_SuperPath_setDefaultListingMessage(thread, sp, "list msg", 1) == TPIPE_OK, "setDefaultListingMessage");
    int has_msg = 0;
    sz = (int) sizeof(buf);
    check(TPipe_SuperPath_getDefaultListingMessage(thread, sp, buf, &sz, &has_msg) == TPIPE_OK && has_msg == 1, "getDefaultListingMessage");
    check(TPipe_SuperPath_setStealthHiddenPaths(thread, sp, 1) == TPIPE_OK && TPipe_SuperPath_getStealthHiddenPaths(thread, sp) == 1, "stealthHiddenPaths");
    check(TPipe_SuperPath_setNotifyOnVisibilityChange(thread, sp, 1) == TPIPE_OK && TPipe_SuperPath_getNotifyOnVisibilityChange(thread, sp) == 1, "notifyOnVisibilityChange");
    check(TPipe_SuperPath_setOmitPathNamesFromSchema(thread, sp, 1) == TPIPE_OK && TPipe_SuperPath_getOmitPathNamesFromSchema(thread, sp) == 1, "omitPathNamesFromSchema");
    check(TPipe_SuperPath_hidePath(thread, sp, "child-1", "hidden", 1) == 1, "hidePath");
    check(TPipe_SuperPath_isPathVisible(thread, sp, "child-1", ps) == 0, "isPathVisible 0");
    sz = (int) sizeof(buf);
    check(TPipe_SuperPath_getHiddenPathNamesJson(thread, sp, ps, buf, &sz) == TPIPE_OK && strstr(buf, "child-1") != NULL, "getHiddenPathNamesJson");
    check(TPipe_SuperPath_showPath(thread, sp, "child-1") == 1, "showPath");
    sz = (int) sizeof(buf);
    check(TPipe_SuperPath_getVisiblePathNamesJson(thread, sp, ps, buf, &sz) == TPIPE_OK && strstr(buf, "child-1") != NULL, "getVisiblePathNamesJson");
    check(TPipe_SuperPath_setVisiblePathsJson(thread, sp, "[\"child-1\"]", "r", 1) == TPIPE_OK, "setVisiblePathsJson");
    check(TPipe_SuperPath_setPathHiddenReason(thread, sp, "child-1", "r2", 1) == TPIPE_OK, "setPathHiddenReason");

    tpipe_callback_token_t hmh_tok = TPipe_RegisterLambda(thread, TPIPE_CALLBACK_KIND_HANDLE_MMC_HANDLE, (void (*)(void)) handle_mmc_handle_null_cb, NULL);
    check(TPipe_SuperPath_setPathAvailabilityCallback(thread, sp, "child-1", "busy", 1, bs_tok) == TPIPE_OK, "setPathAvailabilityCallback");
    check(TPipe_SuperPath_hasDynamicVisibility(thread, sp) == 1, "hasDynamicVisibility 1");
    check(TPipe_SuperPath_setAccessPolicyCallback(thread, sp, shs_tok) == TPIPE_OK, "setAccessPolicyCallback");
    check(TPipe_SuperPath_setVisibilityFilterCallback(thread, sp, "flt", 1, bs_tok) == TPIPE_OK, "setVisibilityFilterCallback");
    check(TPipe_SuperPath_setCustomRouterCallback(thread, sp, hmh_tok) == TPIPE_OK, "setCustomRouterCallback");

    TPipe_PathObject_release(thread, p1);
    TPipe_PathObject_release(thread, sp_as_po);
    TPipe_SuperPath_release(thread, sp);

    /* B6: Gateway Support */
    tpipe_handle_t pipe_agent = TPipe_Pipeline_create(thread);
    tpipe_handle_t gw_cfg = TPipe_PumpStationGatewayConfig_create(
        thread, "c-gate", pipe_agent, 0, "sys", "usr",
        TPIPE_GATEWAY_PROMPT_PLACEMENT_AFTER_HISTORY, TPIPE_GATEWAY_HISTORY_SOURCE_FULL, "todo-p", 2, 1);
    check(gw_cfg != 0, "GatewayConfig_create");
    sz = (int) sizeof(buf);
    check(TPipe_PumpStationGatewayConfig_getSummaryJson(thread, gw_cfg, buf, &sz) == TPIPE_OK && strstr(buf, "c-gate") != NULL, "GatewayConfig_getSummaryJson");
    check(TPipe_PumpStation_setGateway(thread, ps, gw_cfg) == TPIPE_OK, "setGateway");
    sz = (int) sizeof(buf);
    check(TPipe_PumpStation_getGatewayNamesJson(thread, ps, buf, &sz) == TPIPE_OK && strstr(buf, "c-gate") != NULL, "getGatewayNamesJson");
    check(TPipe_PumpStation_signalGateway(thread, ps, "c-gate") == TPIPE_OK, "signalGateway");
    check(TPipe_PumpStation_isGatewayRequested(thread, ps, "c-gate") == 1, "isGatewayRequested");
    sz = (int) sizeof(buf);
    check(TPipe_PumpStation_drainGatewayRequestsJson(thread, ps, buf, &sz) == TPIPE_OK && strstr(buf, "c-gate") != NULL, "drainGatewayRequestsJson");
    check(TPipe_PumpStation_clearGatewayRequests(thread, ps) == TPIPE_OK, "clearGatewayRequests");

    tpipe_callback_token_t hv_tok = TPipe_RegisterLambda(thread, TPIPE_CALLBACK_KIND_HANDLE_VOID, (void (*)(void)) handle_void_noop_cb, NULL);
    tpipe_handle_t stage = TPipe_PumpStationGatewayStage_create(thread, "c-stage", "c-gate", 1);
    check(stage != 0, "GatewayStage_create");
    check(TPipe_PumpStationGatewayStage_addActionJson(thread, stage, "{\"type\":\"RevealPath\",\"pathName\":\"child-1\"}") == TPIPE_OK, "addActionJson");
    check(TPipe_PumpStationGatewayStage_addCustomActionCallback(thread, stage, hv_tok) == TPIPE_OK, "addCustomActionCallback");
    snprintf(buf, sizeof(buf), "[%llu]", (unsigned long long) stage);
    check(TPipe_PumpStation_setGatewayStages(thread, ps, buf) == TPIPE_OK, "setGatewayStages");
    sz = (int) sizeof(buf);
    check(TPipe_PumpStation_getGatewayStagesJson(thread, ps, buf, &sz) == TPIPE_OK && strstr(buf, "c-stage") != NULL, "getGatewayStagesJson");
    check(TPipe_PumpStation_getGatewayStageIndex(thread, ps) == 0, "getGatewayStageIndex");
    check(TPipe_PumpStation_removeGateway(thread, ps, "c-gate") == TPIPE_OK, "removeGateway");

    TPipe_PumpStationGatewayStage_release(thread, stage);
    TPipe_PumpStationGatewayConfig_release(thread, gw_cfg);
    TPipe_Pipeline_release(thread, pipe_agent);
    TPipe_UnregisterLambda(thread, hv_tok);
    TPipe_UnregisterLambda(thread, hmh_tok);
    TPipe_UnregisterLambda(thread, val_tok);
    TPipe_UnregisterLambda(thread, bs_tok);
    TPipe_UnregisterLambda(thread, shs_tok);
    TPipe_PumpStation_release(thread, ps);

    TPipe_shutdown(thread);
    graal_tear_down_isolate(thread);

    printf("Slice B C fixture: %d checks, %d failures\n", checks, failures);
    return failures == 0 ? 0 : 1;
}
