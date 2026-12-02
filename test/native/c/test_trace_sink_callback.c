#include "graalvm_abi.h"

#include <inttypes.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static int checks;
static int failures;
static int callback_calls;
static int callback_failures;
static uint64_t callback_user_data;
static uint64_t callback_throwable_handle;
static char callback_json[4096];

static void check(int condition, const char* description) {
    checks += 1;
    if (condition) {
        printf("PASS: %s\n", description);
    } else {
        printf("FAIL: %s\n", description);
        failures += 1;
    }
}

static void trace_sink_callback(
    uint64_t user_data,
    tpipe_handle_t throwable_handle,
    const char* payload,
    size_t payload_len
) {
    callback_calls += 1;
    callback_user_data = user_data;
    callback_throwable_handle = throwable_handle;
    if (payload == NULL || payload_len >= sizeof(callback_json)) {
        callback_failures += 1;
        callback_json[0] = '\0';
        return;
    }
    memcpy(callback_json, payload, payload_len);
    callback_json[payload_len] = '\0';
}

static void add_event(graal_isolatethread_t* thread, const char* event_type, int64_t timestamp) {
    char event_json[512];
    snprintf(
        event_json,
        sizeof(event_json),
        "{\"timestamp\":%" PRId64 ",\"pipeId\":\"trace-sink-c-pipe\","
        "\"pipeName\":\"C trace sink\",\"eventType\":\"%s\","
        "\"phase\":\"EXECUTION\",\"content\":null,\"contextSnapshot\":null}",
        timestamp,
        event_type);
    check(TPipe_PipeTracer_addEventJson(thread, "trace-sink-c-pipe", event_json) == TPIPE_OK,
          "append trace event through C ABI");
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) return 1;

    check(TPipe_init(thread, NULL) == TPIPE_OK, "initialize TPipe");
    check(TPipe_PipeTracer_enable(thread) == TPIPE_OK, "enable tracing");

    tpipe_callback_token_t first_token = TPipe_RegisterLambda(
        thread,
        TPIPE_CALLBACK_KIND_THROWABLE_STRING_VOID,
        (void (*)(void))trace_sink_callback,
        (void*)(uintptr_t)0xA11);
    tpipe_callback_token_t replacement_token = TPipe_RegisterLambda(
        thread,
        TPIPE_CALLBACK_KIND_THROWABLE_STRING_VOID,
        (void (*)(void))trace_sink_callback,
        (void*)(uintptr_t)0xB22);
    tpipe_callback_token_t wrong_kind_token = TPipe_RegisterLambda(
        thread,
        TPIPE_CALLBACK_KIND_VOID_STRING,
        (void (*)(void))trace_sink_callback,
        (void*)(uintptr_t)0xC33);

    check(first_token != 0 && replacement_token != 0 && wrong_kind_token != 0,
          "register callback tokens");
    check(TPipe_PipeTracer_registerSink(thread, "  ", first_token) == TPIPE_ERR_INVALID_ARGUMENT,
          "reject blank sink names");
    check(TPipe_PipeTracer_registerSink(thread, "wrong-kind", wrong_kind_token) == TPIPE_ERR_INVALID_ARGUMENT,
          "reject callback kind without a Throwable handle");
    check(TPipe_PipeTracer_registerSink(thread, "missing-token", UINT64_C(0xDEAD)) == TPIPE_ERR_INVALID_ARGUMENT,
          "reject unknown callback token");

    check(TPipe_PipeTracer_registerSink(thread, "observer", first_token) == TPIPE_OK,
          "register named C trace sink");
    add_event(thread, "PIPE_START", 100);
    check(callback_calls == 1, "registered sink receives the next event exactly once");
    check(callback_failures == 0 && callback_user_data == UINT64_C(0xA11),
          "callback receives user data and a readable JSON span");
    check(callback_throwable_handle == 0,
          "event without an error uses a null temporary Throwable handle");
    check(strstr(callback_json, "\"traceId\":\"trace-sink-c-pipe\"") != NULL &&
          strstr(callback_json, "\"eventType\":\"PIPE_START\"") != NULL,
          "callback JSON envelope carries trace ID and complete event");
    check(TPipe_PipeTracer_getTraceEventCount(thread, "trace-sink-c-pipe") == 1,
          "observer delivery preserves trace history");

    check(TPipe_PipeTracer_registerSink(thread, "observer", replacement_token) == TPIPE_OK,
          "same sink name replaces its callback");
    add_event(thread, "PIPE_END", 101);
    check(callback_calls == 2 && callback_user_data == UINT64_C(0xB22),
          "replacement callback receives events instead of the prior callback");

    check(TPipe_PipeTracer_removeSink(thread, "observer") == TPIPE_OK,
          "remove named sink");
    add_event(thread, "PIPE_FAILURE", 102);
    check(callback_calls == 2, "removed sink receives no later events");
    check(TPipe_PipeTracer_getTraceEventCount(thread, "trace-sink-c-pipe") == 3,
          "sink removal does not alter trace history");

    check(TPipe_PipeTracer_registerSink(thread, "observer", first_token) == TPIPE_OK,
          "re-register sink before clear");
    check(TPipe_PipeTracer_clearSinks(thread) == TPIPE_OK, "clear all named sinks");
    add_event(thread, "PIPE_END", 103);
    check(callback_calls == 2, "cleared sink receives no later events");

    check(TPipe_UnregisterLambda(thread, first_token) == TPIPE_OK, "unregister first callback token");
    check(TPipe_UnregisterLambda(thread, replacement_token) == TPIPE_OK,
          "unregister replacement callback token");
    check(TPipe_UnregisterLambda(thread, wrong_kind_token) == TPIPE_OK,
          "unregister rejected callback token");
    check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
    check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");

    printf("TraceSink callback checks: %d passed, %d failed\n", checks - failures, failures);
    return failures == 0 && teardown_status == 0 ? 0 : 1;
}
