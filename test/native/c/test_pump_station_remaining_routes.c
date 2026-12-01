#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static int checks = 0;
static int failures = 0;

static void check(int condition, const char* description) {
    checks += 1;
    if (condition) {
        printf("PASS: %s\n", description);
    } else {
        printf("FAIL: %s\n", description);
        failures += 1;
    }
}

static char* callback_zero(uint64_t user_data, const char* argument, size_t length) {
    (void)user_data;
    (void)argument;
    (void)length;
    char* result = (char*)malloc(2);
    if (result != NULL) {
        result[0] = '0';
        result[1] = '\0';
    }
    return result;
}

typedef int (*json_getter)(graal_isolatethread_t*, tpipe_handle_t, char*, int*);

static char* read_json(
    graal_isolatethread_t* thread,
    tpipe_handle_t handle,
    json_getter getter,
    int* status_out) {
    int size = 0;
    int status = getter(thread, handle, NULL, &size);
    if (status != TPIPE_OK || size <= 0) {
        *status_out = status;
        return NULL;
    }
    char* json = (char*)calloc((size_t)size, 1);
    if (json == NULL) {
        *status_out = TPIPE_ERR_OUT_OF_MEMORY;
        return NULL;
    }
    int capacity = size;
    status = getter(thread, handle, json, &capacity);
    if (status != TPIPE_OK) {
        free(json);
        json = NULL;
    }
    *status_out = status;
    return json;
}

static int has_text(const char* json, const char* text) {
    return json != NULL && strstr(json, text) != NULL;
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) return 1;

    int init_status = TPipe_init(thread, NULL);
    check(init_status == TPIPE_OK, "initialize TPipe");
    if (init_status != TPIPE_OK) {
        graal_tear_down_isolate(thread);
        return 1;
    }

    tpipe_handle_t plan_builder = TPipe_PumpStationBuilder_create(thread, "plan-builder");
    check(plan_builder != 0, "create PumpStation builder for implementation-plan DSL route");
    if (plan_builder != 0) {
        check(TPipe_PipelineDsl_builderApplyNamedJson(
                  thread, plan_builder,
                  "[{\"method\":\"implementationPlan\",\"namedArgs\":{\"plan\":\"  builder guidance  \"}}]") == plan_builder,
              "configure PumpStation builder implementation plan through named reflection bridge");
        check(TPipe_PumpStationBuilder_release(thread, plan_builder) == TPIPE_OK,
              "release PumpStation implementation-plan builder");
    }

    tpipe_handle_t station = TPipe_PumpStation_create(thread);
    tpipe_handle_t path_child = TPipe_PumpStation_create(thread);
    tpipe_handle_t normal = TPipe_PathObject_create(thread);
    tpipe_handle_t reserve = TPipe_PathObject_create(thread);
    check(station != 0 && path_child != 0 && normal != 0 && reserve != 0,
          "create PumpStations and paths");
    if (station != 0 && path_child != 0 && normal != 0 && reserve != 0) {
        check(TPipe_PumpStation_setImplementationPlan(
                  thread, station, "  verify the result  ") == TPIPE_OK,
              "set PumpStation implementation plan");
        char implementation_plan[128] = {0};
        int implementation_plan_size = (int)sizeof(implementation_plan);
        check(TPipe_PumpStation_getImplementationPlan(
                  thread, station, implementation_plan, &implementation_plan_size) == TPIPE_OK &&
                  strcmp(implementation_plan, "verify the result") == 0,
              "get normalized PumpStation implementation plan");
        check(TPipe_PumpStation_setImplementationPlan(thread, station, NULL) == TPIPE_OK,
              "clear PumpStation implementation plan with NULL");
        implementation_plan_size = 0;
        check(TPipe_PumpStation_getImplementationPlan(
                  thread, station, NULL, &implementation_plan_size) == TPIPE_ERR_INVALID_ARGUMENT &&
                  implementation_plan_size == 0,
              "unset PumpStation implementation plan is reported distinctly");
        check(TPipe_PumpStation_getSteeringTargetMode(thread, station) ==
                  TPIPE_PUMP_STATION_CONTROL_TARGET_DEEPEST_ACTIVE,
              "steering target defaults to deepest active child");
        check(TPipe_PumpStation_getInterruptTargetMode(thread, station) ==
                  TPIPE_PUMP_STATION_CONTROL_TARGET_DEEPEST_ACTIVE,
              "interrupt target defaults to deepest active child");
        check(TPipe_PumpStation_setSteeringTargetMode(
                  thread, station, TPIPE_PUMP_STATION_CONTROL_TARGET_LOCAL) == TPIPE_OK &&
                  TPipe_PumpStation_getSteeringTargetMode(thread, station) ==
                      TPIPE_PUMP_STATION_CONTROL_TARGET_LOCAL,
              "set steering target to local");
        check(TPipe_PumpStation_setSteeringTargetMode(
                  thread, station, TPIPE_PUMP_STATION_CONTROL_TARGET_DEEPEST_ACTIVE) == TPIPE_OK,
              "restore deepest-active steering target");
        check(TPipe_PumpStation_setInterruptTargetMode(
                  thread, station, TPIPE_PUMP_STATION_CONTROL_TARGET_LOCAL) == TPIPE_OK &&
                  TPipe_PumpStation_getInterruptTargetMode(thread, station) ==
                      TPIPE_PUMP_STATION_CONTROL_TARGET_LOCAL,
              "set interrupt target to local");
        check(TPipe_PumpStation_setInterruptTargetMode(
                  thread, station, 42) == TPIPE_ERR_INVALID_ARGUMENT &&
                  TPipe_PumpStation_getInterruptTargetMode(thread, station) ==
                      TPIPE_PUMP_STATION_CONTROL_TARGET_LOCAL,
              "invalid interrupt target ordinal preserves state");
        check(TPipe_PumpStation_setInterruptTargetMode(
                  thread, station, TPIPE_PUMP_STATION_CONTROL_TARGET_DEEPEST_ACTIVE) == TPIPE_OK,
              "restore deepest-active interrupt target");
        int route_status = 0;
        char* route = read_json(thread, station,
                                TPipe_PumpStation_getActiveControlRouteJson, &route_status);
        check(route_status == TPIPE_OK && has_text(route, "\"depth\":0") &&
                  has_text(route, "\"pathChain\":[]") && has_text(route, "\"cycleDetected\":false"),
              "active control route is exposed as a value-only JSON snapshot");
        free(route);

        check(TPipe_PumpStation_getLatestContentInjectionEnabled(thread, station) == 1,
              "latest-output injection defaults enabled");
        check(TPipe_PumpStation_getLatestContentPosition(thread, station) ==
                  TPIPE_PUMP_STATION_LATEST_CONTENT_SUFFIX,
              "latest-output placement defaults to suffix");
        check(TPipe_PumpStation_getDeduplicateLatestContentAgainstHistory(thread, station) == 1,
              "exact history duplicate suppression defaults enabled");
        check(TPipe_PumpStation_setLatestContentInjectionEnabled(thread, station, 0) == TPIPE_OK &&
                  TPipe_PumpStation_getLatestContentInjectionEnabled(thread, station) == 0,
              "disable latest-output injection");
        check(TPipe_PumpStation_setLatestContentInjectionEnabled(thread, station, 2) == TPIPE_OK &&
                  TPipe_PumpStation_getLatestContentInjectionEnabled(thread, station) == 1,
              "nonzero latest-output injection value maps to true");
        check(TPipe_PumpStation_setDeduplicateLatestContentAgainstHistory(thread, station, 0) == TPIPE_OK &&
                  TPipe_PumpStation_getDeduplicateLatestContentAgainstHistory(thread, station) == 0,
              "disable exact duplicate suppression");
        check(TPipe_PumpStation_setDeduplicateLatestContentAgainstHistory(thread, station, 1) == TPIPE_OK &&
                  TPipe_PumpStation_getDeduplicateLatestContentAgainstHistory(thread, station) == 1,
              "enable exact duplicate suppression");
        int positions_ok = 1;
        for (int ordinal = TPIPE_PUMP_STATION_LATEST_CONTENT_PREFIX;
             ordinal <= TPIPE_PUMP_STATION_LATEST_CONTENT_SUFFIX;
             ordinal += 1) {
            if (TPipe_PumpStation_setLatestContentPosition(thread, station, ordinal) != TPIPE_OK ||
                TPipe_PumpStation_getLatestContentPosition(thread, station) != ordinal) {
                positions_ok = 0;
            }
        }
        check(positions_ok, "all four latest-output placements round-trip");
        check(TPipe_PumpStation_setLatestContentPosition(thread, station, -1) ==
                  TPIPE_ERR_INVALID_ARGUMENT &&
                  TPipe_PumpStation_getLatestContentPosition(thread, station) ==
                      TPIPE_PUMP_STATION_LATEST_CONTENT_SUFFIX,
              "reject invalid latest-output placement without changing configuration");

        check(TPipe_PumpStation_getHistoryTransport(thread, station) == TPIPE_PUMP_STATION_HISTORY_TEXT_ONLY,
              "history transport defaults to committed-main TextOnly");
        check(TPipe_PumpStation_getGoalHistorySource(thread, station) == TPIPE_PUMP_STATION_GOAL_HISTORY_CURATED,
              "goal history source defaults to committed-main Curated");
        int history_transport_ok = 1;
        for (int ordinal = TPIPE_PUMP_STATION_HISTORY_TEXT_ONLY;
             ordinal <= TPIPE_PUMP_STATION_HISTORY_TEXT_AND_CONTEXT;
             ordinal += 1) {
            if (TPipe_PumpStation_setHistoryTransport(thread, station, ordinal) != TPIPE_OK ||
                TPipe_PumpStation_getHistoryTransport(thread, station) != ordinal) {
                history_transport_ok = 0;
            }
        }
        check(history_transport_ok, "all history transport modes round-trip");
        check(TPipe_PumpStation_setHistoryTransport(thread, station, -1) == TPIPE_ERR_INVALID_ARGUMENT &&
                  TPipe_PumpStation_getHistoryTransport(thread, station) ==
                      TPIPE_PUMP_STATION_HISTORY_TEXT_AND_CONTEXT,
              "reject invalid history transport without changing configuration");
        int goal_history_source_ok = 1;
        for (int ordinal = TPIPE_PUMP_STATION_GOAL_HISTORY_CURATED;
             ordinal <= TPIPE_PUMP_STATION_GOAL_HISTORY_FULL;
             ordinal += 1) {
            if (TPipe_PumpStation_setGoalHistorySource(thread, station, ordinal) != TPIPE_OK ||
                TPipe_PumpStation_getGoalHistorySource(thread, station) != ordinal) {
                goal_history_source_ok = 0;
            }
        }
        check(goal_history_source_ok, "curated and full goal history sources round-trip");
        check(TPipe_PumpStation_setGoalHistorySource(thread, station, -1) == TPIPE_ERR_INVALID_ARGUMENT &&
                  TPipe_PumpStation_getGoalHistorySource(thread, station) == TPIPE_PUMP_STATION_GOAL_HISTORY_FULL,
              "reject invalid goal history source without changing configuration");

        int failure_policy_status = 0;
        char* failure_policy_json = read_json(
            thread, station, TPipe_PumpStation_getFailurePolicyJson, &failure_policy_status);
        check(failure_policy_status == TPIPE_OK &&
                  has_text(failure_policy_json, "\"retainRejectedDispatchOutputInTurnHistory\": true") &&
                  has_text(failure_policy_json, "\"includeRejectedDispatchOutputInRepairPrompt\": true"),
              "failure policy JSON exposes both legacy-visible defaults");
        free(failure_policy_json);

        check(TPipe_PumpStation_setFailurePolicyJson(
                  thread, station,
                  "{\"retainRejectedDispatchOutputInTurnHistory\":false}") == TPIPE_OK,
              "set turn-history rejected-output policy from partial JSON");
        failure_policy_json = read_json(
            thread, station, TPipe_PumpStation_getFailurePolicyJson, &failure_policy_status);
        check(failure_policy_status == TPIPE_OK &&
                  has_text(failure_policy_json, "\"retainRejectedDispatchOutputInTurnHistory\": false") &&
                  has_text(failure_policy_json, "\"includeRejectedDispatchOutputInRepairPrompt\": true"),
              "partial failure-policy JSON preserves independent repair-prompt default");
        free(failure_policy_json);

        check(TPipe_PumpStation_setFailurePolicyJson(
                  thread, station,
                  "{\"retainRejectedDispatchOutputInTurnHistory\":false,"
                  "\"includeRejectedDispatchOutputInRepairPrompt\":false}") == TPIPE_OK,
              "set independent rejected-output controls from JSON");
        failure_policy_json = read_json(
            thread, station, TPipe_PumpStation_getFailurePolicyJson, &failure_policy_status);
        check(failure_policy_status == TPIPE_OK &&
                  has_text(failure_policy_json, "\"retainRejectedDispatchOutputInTurnHistory\": false") &&
                  has_text(failure_policy_json, "\"includeRejectedDispatchOutputInRepairPrompt\": false"),
              "failure-policy JSON round-trips both independent rejected-output controls");
        free(failure_policy_json);

        check(TPipe_PathObject_setPathName(thread, normal, "normal") == TPIPE_OK,
              "name normal path");
        check(TPipe_PathObject_setPathName(thread, reserve, "reserve") == TPIPE_OK,
              "name reserve path");
        check(TPipe_PathObject_setInternalAgentHandle(thread, normal, path_child) == TPIPE_OK,
              "attach path-owned PumpStation for recursive abort");
        check(TPipe_PathObject_addToPumpStation(thread, normal, station) == TPIPE_OK,
              "add normal path");
        check(TPipe_PumpStation_addReservePathHandle(thread, station, reserve) == TPIPE_OK,
              "add reserve path through PumpStation handle route");
        check(TPipe_PumpStation_getPathHandle(thread, station, "normal") == normal,
              "get normal path handle preserves identity");
        check(TPipe_PumpStation_getPathHandle(thread, station, "reserve") == reserve,
              "get reserve path handle preserves identity");
        check(TPipe_PumpStation_getPathHandle(thread, station, "missing") == 0,
              "missing path handle is null");

        int status = 0;
        char* visible = read_json(thread, station,
                                  TPipe_PumpStation_getVisiblePathNamesJson, &status);
        check(status == TPIPE_OK && has_text(visible, "normal"),
              "visible path names JSON includes normal path");
        free(visible);
        char* reserves = read_json(thread, station,
                                   TPipe_PumpStation_getReservePathNamesJson, &status);
        check(status == TPIPE_OK && has_text(reserves, "reserve"),
              "reserve path names JSON includes reserve path");
        free(reserves);
        char* task_state = read_json(thread, station,
                                     TPipe_PumpStation_getTaskStateJson, &status);
        check(status == TPIPE_OK && task_state != NULL && task_state[0] == '{',
              "task state JSON is an object");
        free(task_state);
        char* stash_manifest = read_json(thread, station,
                                         TPipe_PumpStation_getStashManifestJson, &status);
        check(status == TPIPE_OK && stash_manifest != NULL &&
                  (stash_manifest[0] == '{' || stash_manifest[0] == '['),
              "stash manifest JSON is a JSON container");
        free(stash_manifest);

        tpipe_handle_t content = TPipe_Content_create(thread);
        check(content != 0 && TPipe_Content_setText(thread, content, "native steering") == TPIPE_OK,
              "create steering content");
        if (content != 0) {
            check(TPipe_PumpStation_steer(thread, station,
                                          TPIPE_PAUSE_PHASE_BEFORE_JUDGE, content) == TPIPE_OK,
                  "one-shot handle steering");
            check(TPipe_PumpStation_steerPersistent(thread, station,
                                                    TPIPE_PAUSE_PHASE_BEFORE_JUDGE, content) == TPIPE_OK,
                  "persistent handle steering");
            check(TPipe_PumpStation_interrupt(thread, station,
                                              TPIPE_PAUSE_PHASE_BEFORE_JUDGE, content) == TPIPE_OK,
                  "handle interrupt");
            check(TPipe_PumpStation_clearSteering(thread, station,
                                                  TPIPE_PAUSE_PHASE_BEFORE_JUDGE) == TPIPE_OK,
                  "clear persistent steering");
            check(TPipe_Content_release(thread, content) == TPIPE_OK,
                  "release steering input");
        }

        tpipe_handle_t steering_service = TPipe_PumpStation_getSteeringServiceHandle(
            thread, station);
        tpipe_handle_t interrupt_service = TPipe_PumpStation_getInterruptServiceHandle(
            thread, station);
        check(steering_service != 0 && interrupt_service != 0,
              "get live PumpStation steering and interrupt services");
        if (steering_service != 0 && interrupt_service != 0) {
            const int service_phase = TPIPE_PAUSE_PHASE_AFTER_JUDGE;
            tpipe_handle_t service_content = TPipe_Content_create(thread);
            check(service_content != 0 &&
                      TPipe_Content_setText(thread, service_content, "service-handle") == TPIPE_OK,
                  "create service handle content");
            if (service_content != 0) {
                check(TPipe_PumpStationSteeringService_enqueueOneShot(
                          thread, steering_service, service_phase,
                          service_content) == TPIPE_OK,
                      "enqueue one-shot steering through content handle");
                check(TPipe_PumpStationSteeringService_setPersistent(
                          thread, steering_service, service_phase,
                          service_content) == TPIPE_OK,
                      "set persistent steering through content handle");
                char service_handle_json[256] = {0};
                int service_handle_size = (int)sizeof(service_handle_json);
                int service_drain_status = TPipe_PumpStationSteeringService_drainForPhaseHandlesJson(
                    thread, steering_service, service_phase,
                    service_handle_json, &service_handle_size);
                unsigned long long first_raw = 0;
                unsigned long long second_raw = 0;
                char* first_end = NULL;
                char* second_end = NULL;
                if (service_drain_status == TPIPE_OK && service_handle_json[0] == '[') {
                    first_raw = strtoull(service_handle_json + 1, &first_end, 10);
                    if (first_end != NULL && *first_end == ',') {
                        second_raw = strtoull(first_end + 1, &second_end, 10);
                    }
                }
                int steering_handles_ok = service_drain_status == TPIPE_OK &&
                    first_raw == service_content && second_raw == service_content;
                check(steering_handles_ok,
                      "drain handle-backed steering without changing content ownership");
                if (!steering_handles_ok) {
                    printf("  observed steering handles status=%d json=%s first=%llu second=%llu\n",
                           service_drain_status, service_handle_json, first_raw, second_raw);
                }
                check(TPipe_PumpStationSteeringService_clearPersistent(
                          thread, steering_service, service_phase) == TPIPE_OK,
                      "clear handle-backed persistent steering");

                check(TPipe_PumpStationInterruptService_enqueue(
                          thread, interrupt_service, service_phase,
                          service_content) == TPIPE_OK,
                      "enqueue interrupt through content handle");
                tpipe_handle_t drained_interrupt = TPipe_PumpStationInterruptService_drainForPhaseHandle(
                    thread, interrupt_service, service_phase);
                check(drained_interrupt == service_content,
                      "drain handle-backed interrupt preserves content ownership");
                if (drained_interrupt != service_content) {
                    printf("  observed interrupt handle=%llu content=%llu\n",
                           (unsigned long long)drained_interrupt,
                           (unsigned long long)service_content);
                }
                check(TPipe_Content_release(thread, service_content) == TPIPE_OK,
                      "release service handle content once after drains");
            }
            check(TPipe_Util_releaseAnyHandle(thread, steering_service) == TPIPE_OK,
                  "release steering service view");
            check(TPipe_Util_releaseAnyHandle(thread, interrupt_service) == TPIPE_OK,
                  "release interrupt service view");
        }

        tpipe_handle_t snapshot = TPipe_PumpStationInterruptSnapshot_create(thread);
        check(snapshot != 0, "create interrupt snapshot for selected path route");
        if (snapshot != 0) {
            check(TPipe_PumpStationInterruptSnapshot_setSelectedPathName(
                      thread, snapshot, "selected-native-path") == TPIPE_OK,
                  "set interrupt snapshot selected path name");
            char selected_path[256] = {0};
            int selected_path_size = (int)sizeof(selected_path);
            check(TPipe_PumpStationInterruptSnapshot_getSelectedPathName(
                      thread, snapshot, selected_path, &selected_path_size) == TPIPE_OK &&
                      strcmp(selected_path, "selected-native-path") == 0,
                  "get interrupt snapshot selected path name");
            check(TPipe_PumpStationInterruptSnapshot_release(thread, snapshot) == TPIPE_OK,
                  "release interrupt snapshot");
        }

        tpipe_callback_token_t callback = TPipe_RegisterLambda(
            thread, TPIPE_CALLBACK_KIND_STRING_STRING, (void*)callback_zero, 0);
        check(callback != 0, "register named agent-builder callback");
        if (callback != 0) {
            check(TPipe_PumpStation_setDispatchAgentBuilderFunctionCallback(
                      thread, station, callback) == TPIPE_OK &&
                      TPipe_PumpStation_clearDispatchAgentBuilderFunctionCallback(
                          thread, station) == TPIPE_OK,
                  "dispatch agent-builder bind and clear");
            check(TPipe_PumpStation_setGoalAgentBuilderFunctionCallback(
                      thread, station, callback) == TPIPE_OK &&
                      TPipe_PumpStation_clearGoalAgentBuilderFunctionCallback(
                          thread, station) == TPIPE_OK,
                  "goal agent-builder bind and clear");
            check(TPipe_PumpStation_setJudgeAgentBuilderFunctionCallback(
                      thread, station, callback) == TPIPE_OK &&
                      TPipe_PumpStation_clearJudgeAgentBuilderFunctionCallback(
                          thread, station) == TPIPE_OK,
                  "judge agent-builder bind and clear");
            check(TPipe_PumpStation_setPostGoalAgentBuilderFunctionCallback(
                      thread, station, callback) == TPIPE_OK &&
                      TPipe_PumpStation_clearPostGoalAgentBuilderFunctionCallback(
                          thread, station) == TPIPE_OK,
                  "post-goal agent-builder bind and clear");
            check(TPipe_ReleaseLambda(thread, callback) == 1,
                  "release named agent-builder callback");
        }
        check(TPipe_PumpStation_setDispatchAgentBuilderFunctionCallback(
                  thread, station, 0xdeadbeefL) == TPIPE_ERR_INVALID_ARGUMENT,
              "reject invalid named agent-builder callback");

        check(TPipe_P2PInterface_abortRecursive(thread, station) == TPIPE_OK,
              "recursive abort traverses path-owned PumpStation handles");
    }

    if (reserve != 0) check(TPipe_PathObject_release(thread, reserve) == TPIPE_OK,
                            "release reserve path");
    if (normal != 0) check(TPipe_PathObject_release(thread, normal) == TPIPE_OK,
                           "release normal path");
    if (path_child != 0) check(TPipe_PumpStation_release(thread, path_child) == TPIPE_OK,
                               "release path-owned PumpStation handle");
    if (station != 0) check(TPipe_PumpStation_release(thread, station) == TPIPE_OK,
                            "release PumpStation");

    int shutdown_status = TPipe_shutdown(thread);
    check(shutdown_status == TPIPE_OK, "shutdown TPipe");
    int finalize_status = TPipe_finalize(thread);
    check(finalize_status == TPIPE_OK, "finalize TPipe");
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 && teardown_status == 0 ? 0 : 1;
}
