#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*
 * Exercises TPipe_AgentCore_ShellCodec, which drives AgentCore's own
 * interactive-shell binary codec. The C side reproduces the JVM's exact
 * frame encoding/decoding (channel prefix byte + payload) and status
 * parsing (JSON payload, or plain-text fallback).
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

static char* read_shell(graal_isolatethread_t* thread, const char* doc, const char* description) {
    int required = 0;
    int status = TPipe_AgentCore_ShellCodec(thread, doc, NULL, &required);
    check(status == TPIPE_OK && required > 0, description);
    if (status != TPIPE_OK || required <= 0) {
        return NULL;
    }

    char* result = (char*) calloc((size_t) required, 1);
    check(result != NULL, "allocate shell-codec output buffer");
    if (result == NULL) {
        return NULL;
    }

    int capacity = required;
    status = TPipe_AgentCore_ShellCodec(thread, doc, result, &capacity);
    check(status == TPIPE_OK && capacity == required,
          "read shell-codec output through sized C output buffer");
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

    /* "hi" in base64 is aGk= ; a stdout frame is 0x01 followed by the payload. */
    char* encoded = read_shell(
        thread,
        "{\"op\":\"encode\",\"channel\":1,\"payloadBase64\":\"aGk=\"}",
        "query shell encode size");
    if (encoded != NULL) {
        check(strstr(encoded, "\"channelCode\":1") != NULL,
              "an encoded stdout frame carries its channel code");
        check(strstr(encoded, "\"encodedBase64\":\"AWhp\"") != NULL,
              "the encoded bytes are the channel prefix plus payload");
        check(strstr(encoded, "\"encodedLength\":3") != NULL,
              "the encoded length counts the prefix byte");
    }
    free(encoded);

    /* 0xFF 0x7A in base64 is /3o= ; the close frame decodes to channel 255. */
    char* decoded = read_shell(
        thread,
        "{\"op\":\"decode\",\"bytesBase64\":\"/3o=\"}",
        "query shell decode size");
    if (decoded != NULL) {
        check(strstr(decoded, "\"channelCode\":255") != NULL,
              "a close frame decodes to channel 255");
        check(strstr(decoded, "\"payloadBase64\":\"eg==\"") != NULL,
              "the payload bytes survive the decode");
    }
    free(decoded);

    char* statusJson = read_shell(
        thread,
        "{\"op\":\"status\",\"payloadBase64\":\"eyJzdGF0dXMiOiJkb25lIiwiZXhpdENvZGUiOjAsIm1lc3NhZ2UiOiJvayJ9\"}",
        "query shell status size");
    if (statusJson != NULL) {
        check(strstr(statusJson, "\"status\":\"done\"") != NULL,
              "the JSON status payload parses the status field");
        check(strstr(statusJson, "\"exitCode\":0") != NULL,
              "the JSON status payload parses the exit code");
        check(strstr(statusJson, "\"message\":\"ok\"") != NULL,
              "the JSON status payload parses the message");
    }
    free(statusJson);

    char* statusPlain = read_shell(
        thread,
        "{\"op\":\"status\",\"payloadBase64\":\"cGxhaW4tdGV4dA==\"}",
        "query shell status (plain) size");
    if (statusPlain != NULL) {
        check(strstr(statusPlain, "\"status\":\"plain-text\"") != NULL,
              "a plain-text payload becomes the status value");
        check(strstr(statusPlain, "\"exitCode\":null") != NULL,
              "a plain-text payload leaves the exit code absent");
    }
    free(statusPlain);

    int required = 0;
    int status = TPipe_AgentCore_ShellCodec(thread, NULL, NULL, &required);
    check(status == TPIPE_ERR_NULL_ARGUMENT, "the shell codec rejects a null document");

    check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
    check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
