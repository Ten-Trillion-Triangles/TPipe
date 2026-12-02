#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*
 * The AgentCore AG-UI wire-codec routes are pure (no AWS credentials, no Ktor
 * server, no filesystem), so this fixture exercises them fully offline against
 * the selected image. Each route must preserve the JVM's exact wire spelling:
 *
 *   - encodeEvent: SSE / WebSocket / JSON frames from AgentCore's own encoder.
 *   - mapEvents:   milestone event sequences (started/content/finished/failed).
 *   - decodeInput: run-input envelope decoding through the input mapper.
 *   - mapToP2P:    run-input -> P2P request with session correlation.
 *   - legacyAgUi:  compact legacy event -> one SSE frame.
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

typedef int (*agui_route)(graal_isolatethread_t*, const char*, char*, int*);
typedef int (*agui_format_route)(graal_isolatethread_t*, const char*, const char*, char*, int*);
typedef int (*agui_phase_route)(graal_isolatethread_t*, const char*, const char*, const char*, char*, int*);

/* Two-phase sized read for plain codec routes. */
static char* read_string(graal_isolatethread_t* thread, const char* input, agui_route route,
                         const char* description) {
    int required = 0;
    int status = route(thread, input, NULL, &required);
    check(status == TPIPE_OK && required > 0, description);
    if (status != TPIPE_OK || required <= 0) return NULL;

    char* result = (char*) calloc((size_t) required, 1);
    check(result != NULL, "allocate AG-UI output buffer");
    if (result == NULL) return NULL;

    int capacity = required;
    status = route(thread, input, result, &capacity);
    check(status == TPIPE_OK && capacity == required,
          "read AG-UI output through sized C output buffer");
    if (status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

static void test_encode_event(graal_isolatethread_t* thread) {
    const char* event = "{\"type\":\"TEXT_MESSAGE_CONTENT\",\"threadId\":\"t-1\",\"runId\":\"r-1\","
                        "\"messageId\":\"m-1\",\"delta\":\"hi\"}";

    int required = 0;
    char* out = NULL;
    int status = TPipe_AgentCore_AgUi_encodeEvent(thread, event, "sse", NULL, &required);
    check(status == TPIPE_OK && required > 0, "query AG-UI encodeEvent sse size");
    out = (char*) calloc((size_t) required, 1);
    int capacity = required;
    status = TPipe_AgentCore_AgUi_encodeEvent(thread, event, "sse", out, &capacity);
    check(status == TPIPE_OK && out != NULL &&
            strstr(out, "data: ") != NULL &&
            strstr(out, "\"type\":\"TEXT_MESSAGE_CONTENT\"") != NULL &&
            strstr(out, "\"messageId\":\"m-1\"") != NULL &&
            strstr(out, "\"delta\":\"hi\"") != NULL,
        "encodeEvent sse frame preserves the SSE wrapper and exact JSON");
    free(out);

    /* WebSocket format: raw JSON, no SSE wrapper. */
    int ws_required = 0;
    status = TPipe_AgentCore_AgUi_encodeEvent(thread, event, "websocket", NULL, &ws_required);
    check(status == TPIPE_OK && ws_required > 0, "query AG-UI encodeEvent websocket size");
    char* ws = (char*) calloc((size_t) ws_required, 1);
    capacity = ws_required;
    status = TPipe_AgentCore_AgUi_encodeEvent(thread, event, "websocket", ws, &capacity);
    check(status == TPIPE_OK && ws != NULL &&
            strstr(ws, "\"type\":\"TEXT_MESSAGE_CONTENT\"") != NULL &&
            strstr(ws, "data: ") == NULL,
        "encodeEvent websocket frame is bare JSON without the SSE wrapper");
    free(ws);

    /* JSON format: same bare payload as websocket. */
    int json_required = 0;
    status = TPipe_AgentCore_AgUi_encodeEvent(thread, event, "json", NULL, &json_required);
    check(status == TPIPE_OK && json_required > 0, "query AG-UI encodeEvent json size");
    char* js = (char*) calloc((size_t) json_required, 1);
    capacity = json_required;
    status = TPipe_AgentCore_AgUi_encodeEvent(thread, event, "json", js, &capacity);
    check(status == TPIPE_OK && js != NULL &&
            strstr(js, "\"delta\":\"hi\"") != NULL,
        "encodeEvent json frame preserves the delta field");
    free(js);

    /* Null-input contract. */
    int null_required = 0;
    status = TPipe_AgentCore_AgUi_encodeEvent(thread, NULL, "sse", NULL, &null_required);
    check(status == TPIPE_ERR_NULL_ARGUMENT, "encodeEvent rejects a null document");
    (void) null_required;
}

static void test_map_events(graal_isolatethread_t* thread) {
    const char* input = "{\"threadId\":\"t-1\",\"runId\":\"r-1\","
                        "\"messages\":[{\"role\":\"user\",\"content\":\"hello\"}]}";

    int required = 0;
    char* out = NULL;
    int capacity = 0;

    /* started: RUN_STARTED + TEXT_MESSAGE_START with the assistant correlation. */
    int status = TPipe_AgentCore_AgUi_mapEvents(thread, input, "started", "", NULL, &required);
    check(status == TPIPE_OK && required > 0, "query AG-UI mapEvents started size");
    out = (char*) calloc((size_t) required, 1);
    capacity = required;
    status = TPipe_AgentCore_AgUi_mapEvents(thread, input, "started", "", out, &capacity);
    check(status == TPIPE_OK && out != NULL &&
            strstr(out, "\"type\":\"RUN_STARTED\"") != NULL &&
            strstr(out, "\"type\":\"TEXT_MESSAGE_START\"") != NULL &&
            strstr(out, "\"messageId\":\"r-1:assistant\"") != NULL &&
            strstr(out, "\"role\":\"assistant\"") != NULL,
        "mapEvents started emits the milestone sequence with assistant correlation");
    free(out);

    /* content: a single TEXT_MESSAGE_CONTENT event with the chunk payload. */
    required = 0;
    status = TPipe_AgentCore_AgUi_mapEvents(thread, input, "content", "chunk", NULL, &required);
    check(status == TPIPE_OK && required > 0, "query AG-UI mapEvents content size");
    out = (char*) calloc((size_t) required, 1);
    capacity = required;
    status = TPipe_AgentCore_AgUi_mapEvents(thread, input, "content", "chunk", out, &capacity);
    check(status == TPIPE_OK && out != NULL &&
            strstr(out, "\"type\":\"TEXT_MESSAGE_CONTENT\"") != NULL &&
            strstr(out, "\"delta\":\"chunk\"") != NULL,
        "mapEvents content emits one delta event with the chunk payload");
    free(out);

    /* failed: RUN_ERROR carrying the failure message. */
    required = 0;
    status = TPipe_AgentCore_AgUi_mapEvents(thread, input, "failed", "boom", NULL, &required);
    check(status == TPIPE_OK && required > 0, "query AG-UI mapEvents failed size");
    out = (char*) calloc((size_t) required, 1);
    capacity = required;
    status = TPipe_AgentCore_AgUi_mapEvents(thread, input, "failed", "boom", out, &capacity);
    check(status == TPIPE_OK && out != NULL &&
            strstr(out, "\"type\":\"RUN_ERROR\"") != NULL &&
            strstr(out, "\"message\":\"boom\"") != NULL,
        "mapEvents failed emits RUN_ERROR with the failure message");
    free(out);

    /* finished: TEXT_MESSAGE_END + RUN_FINISHED. */
    required = 0;
    status = TPipe_AgentCore_AgUi_mapEvents(thread, input, "finished", "", NULL, &required);
    check(status == TPIPE_OK && required > 0, "query AG-UI mapEvents finished size");
    out = (char*) calloc((size_t) required, 1);
    capacity = required;
    status = TPipe_AgentCore_AgUi_mapEvents(thread, input, "finished", "", out, &capacity);
    check(status == TPIPE_OK && out != NULL &&
            strstr(out, "\"type\":\"TEXT_MESSAGE_END\"") != NULL &&
            strstr(out, "\"type\":\"RUN_FINISHED\"") != NULL,
        "mapEvents finished emits the closing milestone sequence");
    free(out);

    /* Invalid phase rejects with a provider-style error. */
    required = 0;
    status = TPipe_AgentCore_AgUi_mapEvents(thread, input, "bogus", "", NULL, &required);
    check(status != TPIPE_OK, "mapEvents rejects an unknown phase");

    /* Null-input contract. */
    status = TPipe_AgentCore_AgUi_mapEvents(thread, NULL, "started", "", NULL, &required);
    check(status == TPIPE_ERR_NULL_ARGUMENT, "mapEvents rejects a null document");
}

static void test_decode_input(graal_isolatethread_t* thread) {
    char* out = read_string(
        thread,
        "{\"threadId\":\"t-1\",\"runId\":\"r-1\",\"sessionId\":\"s-1\","
        "\"messages\":[{\"role\":\"user\",\"content\":\"hello\"}],\"tools\":[\"tool-a\"]}",
        TPipe_AgentCore_AgUi_decodeInput,
        "query AG-UI decodeInput size");
    check(
        out != NULL &&
            strstr(out, "\"threadId\":\"t-1\"") != NULL &&
            strstr(out, "\"runId\":\"r-1\"") != NULL &&
            strstr(out, "\"sessionId\":\"s-1\"") != NULL &&
            strstr(out, "\"role\":\"user\"") != NULL &&
            strstr(out, "\"content\":\"hello\"") != NULL &&
            strstr(out, "\"tools\":[\"\\\"tool-a\\\"\"]") != NULL,
        "decodeInput round-trips the full run-input envelope");

    int required = 0;
    int status = TPipe_AgentCore_AgUi_decodeInput(thread, NULL, NULL, &required);
    check(status == TPIPE_ERR_NULL_ARGUMENT, "decodeInput rejects a null document");
}

static void test_map_to_p2p(graal_isolatethread_t* thread) {
    char* out = read_string(
        thread,
        "{\"threadId\":\"t-1\",\"runId\":\"r-1\",\"sessionId\":\"s-1\","
        "\"messages\":[{\"role\":\"assistant\",\"content\":\"hi\"},"
        "{\"role\":\"user\",\"content\":\"how are you?\"}]}",
        TPipe_AgentCore_AgUi_mapToP2P,
        "query AG-UI mapToP2P size");
    check(
        out != NULL &&
            strstr(out, "\"sessionId\":\"s-1\"") != NULL &&
            strstr(out, "\"threadId\":\"t-1\"") != NULL &&
            strstr(out, "\"runId\":\"r-1\"") != NULL &&
            strstr(out, "\"prompt\":{") != NULL &&
            strstr(out, "\"text\":\"how are you?\"") != NULL &&
            strstr(out, "\"hasContext\":true") != NULL,
        "mapToP2P correlates the session and carries the latest user prompt");
    free(out);

    int required = 0;
    int status = TPipe_AgentCore_AgUi_mapToP2P(thread, NULL, NULL, &required);
    check(status == TPIPE_ERR_NULL_ARGUMENT, "mapToP2P rejects a null document");
}

static void test_legacy_agui(graal_isolatethread_t* thread) {
    char* out = read_string(
        thread,
        "{\"type\":\"TEXT\",\"messageId\":\"m-9\",\"delta\":\"x\",\"done\":true}",
        TPipe_AgentCore_LegacyAgUi_encodeSse,
        "query legacy AG-UI encodeSse size");
    check(
        out != NULL &&
            strstr(out, "data: ") != NULL &&
            strstr(out, "\"type\":\"TEXT\"") != NULL &&
            strstr(out, "\"messageId\":\"m-9\"") != NULL &&
            strstr(out, "\"done\":true") != NULL,
        "legacy AG-UI encoder emits one SSE frame with the exact legacy fields");
    free(out);

    int required = 0;
    int status = TPipe_AgentCore_LegacyAgUi_encodeSse(thread, NULL, NULL, &required);
    check(status == TPIPE_ERR_NULL_ARGUMENT, "legacy AG-UI encoder rejects a null document");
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

    test_encode_event(thread);
    test_map_events(thread);
    test_decode_input(thread);
    test_map_to_p2p(thread);
    test_legacy_agui(thread);

    check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
    check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
