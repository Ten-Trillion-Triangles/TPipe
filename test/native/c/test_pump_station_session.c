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

static int finish_runtime(graal_isolatethread_t* thread) {
    int status = TPipe_shutdown(thread);
    check(status == TPIPE_OK, "shutdown TPipe");
    if (status != TPIPE_OK) return 0;
    status = TPipe_finalize(thread);
    check(status == TPIPE_OK, "finalize TPipe");
    if (status != TPIPE_OK) return 0;
    status = graal_tear_down_isolate(thread);
    check(status == 0, "tear down isolate");
    return status == 0;
}

static char* read_text(
    graal_isolatethread_t* thread,
    tpipe_handle_t handle,
    int (*getter)(graal_isolatethread_t*, tpipe_handle_t, char*, int*),
    int* status_out) {
    int size = 0;
    int status = getter(thread, handle, NULL, &size);
    if (status != TPIPE_OK || size <= 0) {
        *status_out = status;
        return NULL;
    }
    char* value = (char*)calloc((size_t)size, 1);
    if (value == NULL) {
        *status_out = TPIPE_ERR_OUT_OF_MEMORY;
        return NULL;
    }
    status = getter(thread, handle, value, &size);
    if (status != TPIPE_OK) {
        free(value);
        value = NULL;
    }
    *status_out = status;
    return value;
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

    tpipe_handle_t station = TPipe_PumpStation_create(thread);
    tpipe_handle_t dispatcher = TPipe_Pipeline_create(thread);
    tpipe_handle_t input = TPipe_Content_create(thread);
    check(station != 0 && dispatcher != 0 && input != 0, "create station, dispatcher, and content");
    if (station == 0 || dispatcher == 0 || input == 0) {
        finish_runtime(thread);
        return 1;
    }
    check(TPipe_PumpStation_setDispatchAgentHandle(thread, station, dispatcher) == TPIPE_OK,
          "configure required Pipeline dispatcher");
    check(TPipe_Content_setText(thread, input, "session input") == TPIPE_OK,
          "set session execution input");

    tpipe_handle_t session = TPipe_PumpStationSession_open(thread, station, "session-c-1");
    check(session != 0, "open PumpStation session");
    if (session == 0) {
        finish_runtime(thread);
        return 1;
    }

    int id_size = 0;
    check(TPipe_PumpStationSession_getId(thread, session, NULL, &id_size) == TPIPE_OK && id_size > 1,
          "query retained session ID size");
    char session_id[64] = {0};
    int id_capacity = (int)sizeof(session_id);
    check(TPipe_PumpStationSession_getId(thread, session, session_id, &id_capacity) == TPIPE_OK &&
              strcmp(session_id, "session-c-1") == 0,
          "read retained session ID");

    int empty_size = 7;
    check(TPipe_PumpStationSession_pollUpdateJson(thread, session, NULL, &empty_size) ==
              TPIPE_PUMP_STATION_SESSION_POLL_EMPTY && empty_size == 0,
          "empty update poll returns the documented no-update status");

    tpipe_handle_t execution_result = TPipe_PumpStationSession_executeContent(thread, session, input);
    check(execution_result != 0,
          "session executes through PumpStation and returns owned content");
    if (execution_result != 0) {
        check(TPipe_Content_release(thread, execution_result) == TPIPE_OK,
              "release session execution result");
    }

    int update_size = 0;
    int poll_status = TPipe_PumpStationSession_pollUpdateJson(thread, session, NULL, &update_size);
    check(poll_status == TPIPE_PUMP_STATION_SESSION_POLL_HAS_UPDATE && update_size > 1,
          "session exposes execution lifecycle update");
    if (poll_status == TPIPE_PUMP_STATION_SESSION_POLL_HAS_UPDATE && update_size > 1) {
        char* undersized = (char*)calloc((size_t)(update_size - 1), 1);
        int short_capacity = update_size - 1;
        check(undersized != NULL &&
                  TPipe_PumpStationSession_pollUpdateJson(thread, session, undersized, &short_capacity) ==
                      TPIPE_ERR_BUFFER_TOO_SMALL && short_capacity == update_size,
              "undersized poll buffer reports size without consuming update");
        free(undersized);

        char* update = (char*)calloc((size_t)update_size, 1);
        int update_capacity = update_size;
        int read_status = update == NULL ? TPIPE_ERR_OUT_OF_MEMORY :
            TPipe_PumpStationSession_pollUpdateJson(thread, session, update, &update_capacity);
        check(read_status == TPIPE_OK && strstr(update == NULL ? "" : update, "session-c-1") != NULL &&
                  strstr(update == NULL ? "" : update, "\"source\"") != NULL,
              "read attributed session update after buffer retry");
        free(update);
    }

    int route_status = TPIPE_OK;
    char* route = read_text(thread, session,
                            TPipe_PumpStationSession_getCurrentControlRouteJson, &route_status);
    check(route_status == TPIPE_OK && route != NULL && strstr(route, "targetRunId") != NULL,
          "read current session control route JSON");
    free(route);

    tpipe_handle_t steering = TPipe_PumpStation_getSteeringServiceHandle(thread, station);
    tpipe_handle_t interrupts = TPipe_PumpStation_getInterruptServiceHandle(thread, station);
    check(steering != 0 && interrupts != 0, "get session control service handles");
    check(TPipe_PumpStationSession_steer(thread, session, TPIPE_PAUSE_PHASE_BEFORE_PATH_EXECUTION, input) == TPIPE_OK,
          "route content steering through session");
    check(TPipe_PumpStationSession_steerText(thread, session, TPIPE_PAUSE_PHASE_BEFORE_PATH_EXECUTION,
                                             "phase steer") == TPIPE_OK,
          "route text steering through session");
    char steering_json[512] = {0};
    int steering_capacity = (int)sizeof(steering_json);
    int steering_status = TPipe_PumpStationSteeringService_drainForPhaseHandlesJson(
        thread, steering, TPIPE_PAUSE_PHASE_BEFORE_PATH_EXECUTION, steering_json, &steering_capacity);
    check(steering_status == TPIPE_OK && strchr(steering_json, ',') != NULL,
          "session phase steering reaches the configured JVM service in FIFO queue");
    check(TPipe_PumpStationSession_steerNow(thread, session, input) == TPIPE_OK,
          "route next-boundary content steering through session");
    check(TPipe_PumpStationSession_steerNowText(thread, session, "next steer") == TPIPE_OK,
          "route next-boundary text steering through session");

    check(TPipe_PumpStationSession_interrupt(thread, session, TPIPE_PAUSE_PHASE_BEFORE_PATH_EXECUTION, input) ==
              TPIPE_OK,
          "route content interrupt through session");
    check(TPipe_PumpStationSession_interruptText(thread, session, TPIPE_PAUSE_PHASE_BEFORE_PATH_EXECUTION,
                                                 "phase interrupt") == TPIPE_OK,
          "route text interrupt through session");
    check(TPipe_PumpStationInterruptService_queueDepth(
              thread, interrupts, TPIPE_PAUSE_PHASE_BEFORE_PATH_EXECUTION) == 2,
          "session phase interrupts reach the configured JVM service");
    check(TPipe_PumpStationSession_interruptNow(thread, session, input) == TPIPE_OK,
          "route next-boundary content interrupt through session");
    check(TPipe_PumpStationSession_interruptNowText(thread, session, "next interrupt") == TPIPE_OK,
          "route next-boundary text interrupt through session");

    check(TPipe_PumpStationSession_abort(thread, session) == TPIPE_OK,
          "abort session topology without taking execution mutex");
    check(TPipe_PumpStationSession_close(thread, session) == TPIPE_OK,
          "close session callbacks and observers");
    check(TPipe_PumpStationSession_getId(thread, session, session_id, &id_capacity) == TPIPE_OK,
          "closed session handle remains valid until release");
    check(TPipe_PumpStationSession_release(thread, session) == TPIPE_OK,
          "release PumpStation session");
    check(TPipe_PumpStationSession_getId(thread, session, session_id, &id_capacity) == TPIPE_ERR_INVALID_HANDLE,
          "released session handle is rejected");

    tpipe_handle_t empty_id_session = TPipe_PumpStationSession_open(thread, station, "");
    int empty_id_size = 0;
    check(empty_id_session != 0 &&
              TPipe_PumpStationSession_getId(thread, empty_id_session, NULL, &empty_id_size) == TPIPE_OK &&
              empty_id_size == 1,
          "explicit empty session ID is retained instead of replaced with a UUID");
    char empty_id[1] = {1};
    int empty_id_capacity = (int)sizeof(empty_id);
    check(empty_id_session != 0 &&
              TPipe_PumpStationSession_getId(thread, empty_id_session, empty_id, &empty_id_capacity) == TPIPE_OK &&
              empty_id[0] == '\0',
          "read explicit empty session ID");
    if (empty_id_session != 0) {
        check(TPipe_PumpStationSession_release(thread, empty_id_session) == TPIPE_OK,
              "release empty-ID session");
    }

    tpipe_handle_t close_probe = TPipe_PumpStationSession_open(thread, station, NULL);
    int close_probe_size = 0;
    check(close_probe != 0 &&
              TPipe_PumpStationSession_pollUpdateJson(thread, close_probe, NULL, &close_probe_size) ==
                  TPIPE_PUMP_STATION_SESSION_POLL_EMPTY,
          "open session poll reports empty rather than closed");
    check(close_probe != 0 && TPipe_PumpStationSession_close(thread, close_probe) == TPIPE_OK,
          "close empty session update channel");
    check(close_probe != 0 &&
              TPipe_PumpStationSession_pollUpdateJson(thread, close_probe, NULL, &close_probe_size) ==
                  TPIPE_PUMP_STATION_SESSION_POLL_CLOSED,
          "closed and drained session poll has a distinct status");
    if (close_probe != 0) {
        check(TPipe_PumpStationSession_release(thread, close_probe) == TPIPE_OK,
              "release closed session");
    }

    check(TPipe_Content_release(thread, input) == TPIPE_OK, "release session input content");
    check(TPipe_PumpStation_release(thread, station) == TPIPE_OK, "release session station");
    check(TPipe_Pipeline_release(thread, dispatcher) == TPIPE_OK, "release session dispatcher");
    int runtime_status = finish_runtime(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 && runtime_status ? 0 : 1;
}
