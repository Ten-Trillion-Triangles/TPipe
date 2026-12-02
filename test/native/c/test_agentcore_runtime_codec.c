#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*
 * The AgentCore runtime wire-JSON codec routes are pure (no AWS credentials or live
 * clients), so this fixture exercises them fully offline against the selected image.
 * Each route must preserve the JVM codec's exact field spelling, legacy-input
 * handling, and error-discriminator behavior.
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

typedef int (*codec_route)(graal_isolatethread_t*, const char*, char*, int*);
typedef int (*codec_route_response)(graal_isolatethread_t*, const char*, int, char*, int*);

/* Two-phase sized read: query the required size with a null buffer, then read. */
static char* read_string(graal_isolatethread_t* thread, const char* input, codec_route route,
                         const char* description) {
    int required = 0;
    int status = route(thread, input, NULL, &required);
    check(status == TPIPE_OK && required > 0, description);
    if (status != TPIPE_OK || required <= 0) return NULL;

    char* result = (char*) calloc((size_t) required, 1);
    check(result != NULL, "allocate codec output buffer");
    if (result == NULL) return NULL;

    int capacity = required;
    status = route(thread, input, result, &capacity);
    check(status == TPIPE_OK && capacity == required,
          "read codec output through sized C output buffer");
    if (status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

static void test_decode_request(graal_isolatethread_t* thread) {
    char* out = read_string(
        thread,
        "{\"prompt\":\"say hi\",\"sessionId\":\"s-1\",\"stream\":true}",
        TPipe_AgentCore_RuntimeJson_decodeRequest,
        "query decodeRequest size");
    check(
        out != NULL &&
            strstr(out, "\"prompt\":\"say hi\"") != NULL &&
            strstr(out, "\"sessionId\":\"s-1\"") != NULL &&
            strstr(out, "\"stream\":true") != NULL,
        "decodeRequest preserves prompt, session, and stream");
    free(out);

    out = read_string(
        thread,
        "{\"input\":\"legacy\"}",
        TPipe_AgentCore_RuntimeJson_decodeRequest,
        "query legacy-input decodeRequest size");
    check(out != NULL && strstr(out, "\"input\":\"legacy\"") != NULL,
          "decodeRequest retains the legacy input field");
    free(out);
}

static void test_encode_request(graal_isolatethread_t* thread) {
    char* out = read_string(
        thread,
        "{\"prompt\":\"say hi\",\"stream\":true}",
        TPipe_AgentCore_RuntimeJson_encodeRequest,
        "query encodeRequest size");
    check(out != NULL && strstr(out, "\"prompt\":\"say hi\"") != NULL &&
              strstr(out, "\"stream\":true") != NULL,
          "encodeRequest emits the canonical prompt and stream fields");
    free(out);

    out = read_string(
        thread,
        "{\"input\":\"legacy\",\"stream\":false}",
        TPipe_AgentCore_RuntimeJson_encodeRequest,
        "query legacy-input encodeRequest size");
    check(out != NULL && strstr(out, "\"prompt\":\"legacy\"") != NULL,
          "encodeRequest promotes legacy input to the canonical prompt field");
    free(out);
}

static void test_decode_response(graal_isolatethread_t* thread) {
    char* out = read_string(
        thread,
        "{\"output\":\"done\",\"sessionId\":\"s-9\",\"streamed\":true}",
        TPipe_AgentCore_RuntimeJson_decodeResponse,
        "query decodeResponse size");
    check(out != NULL && strstr(out, "\"output\":\"done\"") != NULL &&
              strstr(out, "\"sessionId\":\"s-9\"") != NULL &&
              strstr(out, "\"streamed\":true") != NULL,
          "decodeResponse preserves output, session, and stream flag");
    free(out);
}

static void test_decode_ping(graal_isolatethread_t* thread) {
    char* out = read_string(
        thread,
        "{\"status\":\"Healthy\",\"time_of_last_update\":1234567890}",
        TPipe_AgentCore_RuntimeJson_decodePing,
        "query decodePing size");
    check(out != NULL && strstr(out, "\"status\":\"Healthy\"") != NULL &&
              strstr(out, "\"timeOfLastUpdate\":1234567890") != NULL,
          "decodePing maps the wire time_of_last_update to timeOfLastUpdate");
    free(out);
}

static void test_decode_stream_event(graal_isolatethread_t* thread) {
    char* out = read_string(
        thread,
        "{\"type\":\"chunk\",\"text\":\"part\",\"sessionId\":\"s-2\"}",
        TPipe_AgentCore_RuntimeJson_decodeStreamEvent,
        "query decodeStreamEvent size");
    check(out != NULL && strstr(out, "\"text\":\"part\"") != NULL &&
              strstr(out, "\"sessionId\":\"s-2\"") != NULL,
          "decodeStreamEvent preserves text and session");
    free(out);

    out = read_string(
        thread,
        "{\"type\":\"final\",\"text\":\"done\",\"done\":true}",
        TPipe_AgentCore_RuntimeJson_decodeStreamEvent,
        "query final-event decodeStreamEvent size");
    check(out != NULL && strstr(out, "\"done\":true") != NULL,
          "decodeStreamEvent reflects a final event");
    free(out);
}

static void test_error_discriminator(graal_isolatethread_t* thread) {
    int required = 0;
    check(TPipe_AgentCore_RuntimeJson_decodeRequest(thread, "{}", NULL, &required) ==
              TPIPE_ERR_UNKNOWN,
          "reject an empty AgentCore request document");
    check(TPipe_AgentCore_RuntimeJson_decodeResponse(thread, "not-json", NULL, &required) ==
              TPIPE_ERR_UNKNOWN,
          "reject a malformed AgentCore response document");
    check(TPipe_AgentCore_RuntimeJson_decodePing(thread, NULL, NULL, &required) ==
              TPIPE_ERR_NULL_ARGUMENT,
          "report a null AgentCore ping input as a null argument");
}

static void test_encode_response(graal_isolatethread_t* thread) {
    int required = 0;
    int status = TPipe_AgentCore_RuntimeJson_encodeResponse(thread,
                                                             "{\"output\":\"done\",\"sessionId\":\"s-1\"}",
                                                             1, NULL, &required);
    check(status == TPIPE_OK && required > 0, "query encodeResponse size");
    if (status != TPIPE_OK || required <= 0) return;
    char* result = (char*) calloc((size_t) required, 1);
    check(result != NULL, "allocate encodeResponse output buffer");
    if (result == NULL) return;
    int capacity = required;
    status = TPipe_AgentCore_RuntimeJson_encodeResponse(thread,
                                                        "{\"output\":\"done\",\"sessionId\":\"s-1\"}",
                                                        1, result, &capacity);
    check(status == TPIPE_OK && capacity == required,
          "read encodeResponse output through sized C output buffer");
    if (status == TPIPE_OK) {
        check(strstr(result, "\"output\":{") != NULL &&
                  strstr(result, "\"sessionId\":\"s-1\"") != NULL,
              "encodeResponse emits canonical Core-serialized content with the session");
    }
    free(result);
}

static void test_encode_error(graal_isolatethread_t* thread) {
    char* out = read_string(
        thread,
        "{\"error\":\"boom\",\"retryable\":true}",
        TPipe_AgentCore_RuntimeJson_encodeError,
        "query encodeError size");
    check(
        out != NULL &&
            strstr(out, "\"type\":\"error\"") != NULL &&
            strstr(out, "\"message\":\"boom\"") != NULL &&
            strstr(out, "\"retryable\":true") != NULL,
        "encodeError emits the wire error document");
    free(out);
}

static void test_encode_ping(graal_isolatethread_t* thread) {
    char* out = read_string(
        thread,
        "{\"status\":\"Healthy\",\"timeOfLastUpdate\":1234567890}",
        TPipe_AgentCore_RuntimeJson_encodePing,
        "query encodePing size");
    check(
        out != NULL &&
            strstr(out, "\"status\":\"Healthy\"") != NULL &&
            strstr(out, "\"time_of_last_update\":1234567890") != NULL,
        "encodePing maps timeOfLastUpdate to the wire time_of_last_update field");
    free(out);
}

static void test_encode_stream_event(graal_isolatethread_t* thread) {
    char* out = read_string(
        thread,
        "{\"text\":\"part\",\"sessionId\":\"s-2\"}",
        TPipe_AgentCore_RuntimeJson_encodeStreamEvent,
        "query chunk encodeStreamEvent size");
    check(out != NULL && strstr(out, "\"type\":\"chunk\"") != NULL,
          "encodeStreamEvent labels a non-terminal event as a chunk");
    free(out);

    out = read_string(
        thread,
        "{\"text\":\"done\",\"done\":true}",
        TPipe_AgentCore_RuntimeJson_encodeStreamEvent,
        "query final encodeStreamEvent size");
    check(out != NULL && strstr(out, "\"type\":\"final\"") != NULL,
          "encodeStreamEvent labels a done event as the final event");
    free(out);
}

static void test_shell_frame_decode(graal_isolatethread_t* thread) {
    char* out = read_string(
        thread,
        "014869",
        TPipe_AgentCore_ShellFrame_decode,
        "query shell frame decode size");
    check(
        out != NULL &&
            strstr(out, "\"channelCode\":1") != NULL &&
            strstr(out, "\"payloadHex\":\"4869\"") != NULL,
        "shell frame decode splits the channel byte from the payload");
    free(out);
}

static void test_shell_status_decode(graal_isolatethread_t* thread) {
    char* out = read_string(
        thread,
        "{\"status\":\"exit\",\"exitCode\":2}",
        TPipe_AgentCore_ShellStatus_decode,
        "query shell status decode size");
    check(
        out != NULL &&
            strstr(out, "\"status\":\"exit\"") != NULL &&
            strstr(out, "\"exitCode\":2") != NULL,
        "shell status decode parses the JSON status payload");
    free(out);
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

    test_decode_request(thread);
    test_encode_request(thread);
    test_decode_response(thread);
    test_decode_ping(thread);
    test_decode_stream_event(thread);
    test_error_discriminator(thread);
    test_encode_response(thread);
    test_encode_error(thread);
    test_encode_ping(thread);
    test_encode_stream_event(thread);
    test_shell_frame_decode(thread);
    test_shell_status_decode(thread);

    check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
    check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
