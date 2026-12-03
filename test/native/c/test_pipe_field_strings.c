#include "graalvm_abi.h"

#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

typedef int (*pipe_string_getter_t)(graal_isolatethread_t*, tpipe_handle_t, char*, int*);
typedef int (*pipe_string_setter_t)(graal_isolatethread_t*, tpipe_handle_t, const char*);

typedef struct {
    const char* name;
    pipe_string_getter_t get;
    pipe_string_setter_t set;
    const char* value;
} pipe_string_field_t;

static const pipe_string_field_t fields[] = {
    {"model", TPipe_Pipe_getModel, TPipe_Pipe_setModel, "abi-model-λ"},
    {"user", TPipe_Pipe_getUser, TPipe_Pipe_setUser, "abi-user"},
    {"rawSystemPrompt", TPipe_Pipe_getRawSystemPrompt, TPipe_Pipe_setRawSystemPrompt, "raw-system"},
    {"contextInstructions", TPipe_Pipe_getContextInstructions, TPipe_Pipe_setContextInstructions, "context instructions"},
    {"middlePromptInstructions", TPipe_Pipe_getMiddlePromptInstructions, TPipe_Pipe_setMiddlePromptInstructions, "middle prompt"},
    {"jsonInputInstructions", TPipe_Pipe_getJsonInputInstructions, TPipe_Pipe_setJsonInputInstructions, "input schema"},
    {"jsonOutputInstructions", TPipe_Pipe_getJsonOutputInstructions, TPipe_Pipe_setJsonOutputInstructions, "output schema"},
    {"mergedPcpJsonInstructions", TPipe_Pipe_getMergedPcpJsonInstructions, TPipe_Pipe_setMergedPcpJsonInstructions, "merged instructions"},
    {"metaPageKeys", TPipe_Pipe_getMetaPageKeys, TPipe_Pipe_setMetaPageKeys, "page-a,page-b"},
    {"p2pAgentRequestsDescription", TPipe_Pipe_getP2pAgentRequestsDescription, TPipe_Pipe_setP2pDescription, "available peers"},
    {"pcpDescription", TPipe_Pipe_getPcpDescription, TPipe_Pipe_setPcpDescription, "available tools"},
};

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

static void expect_string(
    graal_isolatethread_t* thread,
    tpipe_handle_t pipe,
    const pipe_string_field_t* field,
    const char* expected
) {
    int required = 0;
    int status = field->get(thread, pipe, NULL, &required);
    char description[160];
    snprintf(description, sizeof(description), "%s getter size query", field->name);
    check(status == TPIPE_OK && required == (int)strlen(expected) + 1, description);
    if (status != TPIPE_OK || required <= 0 || required > 512) {
        return;
    }

    char too_small[512] = {0};
    int too_small_capacity = required - 1;
    status = field->get(thread, pipe, too_small, &too_small_capacity);
    snprintf(description, sizeof(description), "%s getter reports required capacity", field->name);
    check(status == TPIPE_ERR_BUFFER_TOO_SMALL && too_small_capacity == required, description);

    char value[512] = {0};
    int capacity = (int)sizeof(value);
    status = field->get(thread, pipe, value, &capacity);
    snprintf(description, sizeof(description), "%s getter returns exact UTF-8 value", field->name);
    check(status == TPIPE_OK && capacity == required && strcmp(value, expected) == 0, description);
}

static void expect_string_contains(
    graal_isolatethread_t* thread,
    tpipe_handle_t pipe,
    pipe_string_getter_t getter,
    const char* expected,
    const char* description
) {
    int required = 0;
    int status = getter(thread, pipe, NULL, &required);
    char query_description[192];
    char value_description[192];
    snprintf(query_description, sizeof(query_description), "%s size query", description);
    snprintf(value_description, sizeof(value_description), "%s value", description);
    const int max_test_string_bytes = 16 * 1024 * 1024 + 1;
    if (status != TPIPE_OK || required <= 0 || required > max_test_string_bytes) {
        fprintf(stderr, "DETAIL: %s query status=%d required=%d\n", description, status, required);
    }
    check(status == TPIPE_OK && required > 0 && required <= max_test_string_bytes, query_description);
    if (status != TPIPE_OK || required <= 0 || required > max_test_string_bytes) {
        return;
    }

    char* value = calloc((size_t)required, sizeof(char));
    if (value == NULL) {
        check(0, value_description);
        return;
    }
    int capacity = required;
    status = getter(thread, pipe, value, &capacity);
    check(status == TPIPE_OK && capacity == required && strstr(value, expected) != NULL, value_description);
    free(value);
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) {
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    int status = TPipe_init(thread, NULL);
    check(status == TPIPE_OK, "initialize TPipe");
    if (status != TPIPE_OK) {
        printf("Skipping isolate teardown because TPipe_init failed.\n");
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    tpipe_handle_t pipe = TPipe_Pipe_create(thread);
    check(pipe != 0, "create Pipe");
    if (pipe == 0) {
        goto shutdown;
    }

    check(TPipe_Pipe_getModel(thread, pipe, NULL, NULL) == TPIPE_ERR_NULL_ARGUMENT,
          "Pipe string getter rejects null size pointer");

    for (size_t i = 0; i < sizeof(fields) / sizeof(fields[0]); ++i) {
        expect_string(thread, pipe, &fields[i], "");
        char description[160];
        snprintf(description, sizeof(description), "%s setter succeeds", fields[i].name);
        check(fields[i].set(thread, pipe, fields[i].value) == TPIPE_OK, description);
        expect_string(thread, pipe, &fields[i], fields[i].value);
        snprintf(description, sizeof(description), "%s getter rejects invalid handle", fields[i].name);
        check(fields[i].get(thread, UINT64_C(0xdeadbeef), NULL, &(int){0}) == TPIPE_ERR_INVALID_HANDLE,
              description);
    }

    check(TPipe_Pipe_setModel(thread, pipe, NULL) == TPIPE_OK,
          "null Pipe string setter maps to an empty string");
    expect_string(thread, pipe, &fields[0], "");

    check(TPipe_Pipe_setSystemPrompt(thread, pipe, "abi-system-base") == TPIPE_OK,
          "set system prompt before appending context");
    check(TPipe_Pipe_appendContextInstructions(thread, pipe, "abi-context-appended") == TPIPE_OK,
          "append context instructions");
    expect_string(thread, pipe, &fields[3], "context instructionsabi-context-appended");
    expect_string_contains(thread, pipe, TPipe_Pipe_getSystemPrompt, "abi-system-base",
                           "public system-prompt getter preserves the previous prompt");
    expect_string_contains(thread, pipe, TPipe_Pipe_getSystemPrompt, "abi-context-appended",
                           "public system-prompt getter returns injected context");
    expect_string_contains(thread, pipe, TPipe_Pipe_getSystemPromptForTest, "abi-system-base",
                           "appending context preserves the system prompt");
    expect_string_contains(thread, pipe, TPipe_Pipe_getSystemPromptForTest, "abi-context-appended",
                           "appending context injects it into the system prompt");
    check(TPipe_Pipe_appendContextInstructions(thread, UINT64_C(0xdeadbeef), "invalid") == TPIPE_ERR_INVALID_HANDLE,
          "context appender rejects invalid handle");

    check(TPipe_Pipe_release(thread, pipe) == TPIPE_OK, "release Pipe");
    pipe = 0;

shutdown:
    status = TPipe_shutdown(thread);
    check(status == TPIPE_OK, "shutdown TPipe");
    if (status != TPIPE_OK) {
        printf("Skipping isolate teardown because TPipe_shutdown failed.\n");
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }
    status = TPipe_finalize(thread);
    check(status == TPIPE_OK, "finalize TPipe");
    if (status != TPIPE_OK) {
        printf("Skipping isolate teardown because TPipe_finalize failed.\n");
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }
    graal_tear_down_isolate(thread);

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
