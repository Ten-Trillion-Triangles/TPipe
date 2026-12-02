#include "graalvm_abi.h"

#include <stdio.h>
#include <string.h>

static int failures = 0;
static int checks = 0;

static void check(int condition, const char* description) {
    checks += 1;
    if (condition) {
        printf("PASS: %s\n", description);
    } else {
        printf("FAIL: %s\n", description);
        failures += 1;
    }
}

static int read_string(
    graal_isolatethread_t* thread,
    int (*getter)(graal_isolatethread_t*, tpipe_handle_t, char*, int*),
    tpipe_handle_t handle,
    char* buffer,
    int capacity
) {
    int size = capacity;
    int status = getter(thread, handle, buffer, &size);
    if (status == TPIPE_OK && size >= 0 && size <= capacity) {
        return status;
    }
    buffer[0] = '\0';
    return status == TPIPE_OK ? TPIPE_ERR_BUFFER_TOO_SMALL : status;
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) {
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    int init_status = TPipe_init(thread, NULL);
    check(init_status == TPIPE_OK, "initialize TPipe");
    if (init_status != TPIPE_OK) {
        printf("Skipping isolate teardown because TPipe_init failed.\n");
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    tpipe_handle_t descriptor = TPipe_AgentDescriptor_create(thread);
    check(descriptor != 0, "create AgentDescriptor");
    if (descriptor == 0) {
        int shutdown_status = TPipe_shutdown(thread);
        check(shutdown_status == TPIPE_OK, "shutdown after AgentDescriptor creation failure");
        if (shutdown_status != TPIPE_OK) {
            printf("Skipping isolate teardown because TPipe_shutdown failed.\n");
            printf("Pass: %d Fail: %d\n", checks - failures, failures);
            return 1;
        }
        int finalize_status = TPipe_finalize(thread);
        check(finalize_status == TPIPE_OK,
              "finalize after AgentDescriptor creation failure");
        if (finalize_status != TPIPE_OK) {
            printf("Skipping isolate teardown because TPipe_finalize failed.\n");
            printf("Pass: %d Fail: %d\n", checks - failures, failures);
            return 1;
        }
        graal_tear_down_isolate(thread);
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    char value[2048] = {0};
    check(read_string(thread, TPipe_AgentDescriptor_getAgentName, descriptor, value, sizeof(value)) == TPIPE_OK &&
              value[0] == '\0',
          "default agentName is empty");
    check(read_string(thread, TPipe_AgentDescriptor_getDescription, descriptor, value, sizeof(value)) == TPIPE_OK &&
              value[0] == '\0',
          "default description is empty");
    check(TPipe_AgentDescriptor_getInputMethod(thread, descriptor) == 0,
          "default inputMethod is plainText");
    check(read_string(thread, TPipe_AgentDescriptor_getInputSchema, descriptor, value, sizeof(value)) == TPIPE_OK &&
              value[0] == '\0',
          "default inputSchema is empty");
    check(read_string(thread, TPipe_AgentDescriptor_getSkillsJson, descriptor, value, sizeof(value)) == TPIPE_OK &&
              strstr(value, "skillName") != NULL && strstr(value, "skillDescription") != NULL,
          "default skills retain both P2PSkills fields");
    check(read_string(thread, TPipe_AgentDescriptor_getToolsJson, descriptor, value, sizeof(value)) == TPIPE_OK &&
              strcmp(value, "null") == 0,
          "default tools is null");

    const char* agent_name = "agent \"alpha\" — café";
    const char* description = "Plan, then verify.";
    const char* schema = "{\"type\":\"object\",\"required\":[\"query\"]}";
    check(TPipe_AgentDescriptor_setAgentName(thread, descriptor, agent_name) == TPIPE_OK,
          "set agentName");
    check(read_string(thread, TPipe_AgentDescriptor_getAgentName, descriptor, value, sizeof(value)) == TPIPE_OK &&
              strcmp(value, agent_name) == 0,
          "agentName round-trips UTF-8 and quotes");
    check(TPipe_AgentDescriptor_setDescription(thread, descriptor, description) == TPIPE_OK,
          "set description");
    check(read_string(thread, TPipe_AgentDescriptor_getDescription, descriptor, value, sizeof(value)) == TPIPE_OK &&
              strcmp(value, description) == 0,
          "description round-trips");
    check(TPipe_AgentDescriptor_setInputMethod(thread, descriptor, 7) == TPIPE_OK &&
              TPipe_AgentDescriptor_getInputMethod(thread, descriptor) == 7,
          "inputMethod round-trips markdown ordinal");
    check(TPipe_AgentDescriptor_setInputMethod(thread, descriptor, -1) == TPIPE_ERR_INVALID_ARGUMENT &&
              TPipe_AgentDescriptor_getInputMethod(thread, descriptor) == 7,
          "invalid inputMethod ordinal is rejected without mutation");
    check(TPipe_AgentDescriptor_setInputSchema(thread, descriptor, schema) == TPIPE_OK,
          "set inputSchema");
    check(read_string(thread, TPipe_AgentDescriptor_getInputSchema, descriptor, value, sizeof(value)) == TPIPE_OK &&
              strcmp(value, schema) == 0,
          "inputSchema round-trips");

    const char* skills = "{\"skillName\":\"planning\",\"skillDescription\":\"Plan, then verify.\"}";
    check(TPipe_AgentDescriptor_setSkillsJson(thread, descriptor, skills) == TPIPE_OK,
          "set skills JSON");
    check(read_string(thread, TPipe_AgentDescriptor_getSkillsJson, descriptor, value, sizeof(value)) == TPIPE_OK &&
              strstr(value, "planning") != NULL && strstr(value, "Plan, then verify.") != NULL,
          "skills JSON round-trips semantic fields");
    check(TPipe_AgentDescriptor_setSkillsJson(thread, descriptor, "[]") == TPIPE_ERR_INVALID_ARGUMENT,
          "invalid skills JSON is rejected");
    check(read_string(thread, TPipe_AgentDescriptor_getSkillsJson, descriptor, value, sizeof(value)) == TPIPE_OK &&
              strstr(value, "planning") != NULL,
          "invalid skills JSON does not replace the prior value");

    const char* tools = "{\"transport\":\"Http\"}";
    check(TPipe_AgentDescriptor_setToolsJson(thread, descriptor, tools) == TPIPE_OK,
          "set tools JSON");
    check(read_string(thread, TPipe_AgentDescriptor_getToolsJson, descriptor, value, sizeof(value)) == TPIPE_OK &&
              strstr(value, "Http") != NULL,
          "tools JSON retains PcpContext transport");
    check(TPipe_AgentDescriptor_setToolsJson(thread, descriptor, "[]") == TPIPE_ERR_INVALID_ARGUMENT,
          "invalid tools JSON is rejected");
    check(read_string(thread, TPipe_AgentDescriptor_getToolsJson, descriptor, value, sizeof(value)) == TPIPE_OK &&
              strstr(value, "Http") != NULL,
          "invalid tools JSON does not replace the prior value");
    check(TPipe_AgentDescriptor_setToolsJson(thread, descriptor, "null") == TPIPE_OK &&
              read_string(thread, TPipe_AgentDescriptor_getToolsJson, descriptor, value, sizeof(value)) == TPIPE_OK &&
              strcmp(value, "null") == 0,
          "tools JSON null clears the optional PcpContext");

    tpipe_handle_t wrong_kind = TPipe_P2PDescriptor_create(thread);
    check(wrong_kind != 0 &&
              TPipe_AgentDescriptor_getAgentName(thread, wrong_kind, value, &(int){(int)sizeof(value)}) ==
                  TPIPE_ERR_INVALID_HANDLE,
          "AgentDescriptor getter rejects a different handle kind");
    if (wrong_kind != 0) {
        check(TPipe_P2PDescriptor_release(thread, wrong_kind) == TPIPE_OK,
              "release wrong-kind control handle");
    }
    check(TPipe_AgentDescriptor_getDescription(thread, UINT64_C(0xdeadbeef), value,
                                                &(int){(int)sizeof(value)}) == TPIPE_ERR_INVALID_HANDLE,
          "AgentDescriptor getter rejects an invalid handle");
    check(TPipe_AgentDescriptor_release(thread, descriptor) == TPIPE_OK,
          "release AgentDescriptor");
    check(TPipe_AgentDescriptor_getAgentName(thread, descriptor, value,
                                              &(int){(int)sizeof(value)}) == TPIPE_ERR_INVALID_HANDLE,
          "released AgentDescriptor handle is stale");

    int shutdown_status = TPipe_shutdown(thread);
    check(shutdown_status == TPIPE_OK, "shutdown TPipe");
    if (shutdown_status != TPIPE_OK) {
        printf("Skipping isolate teardown because TPipe_shutdown failed.\n");
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }
    int finalize_status = TPipe_finalize(thread);
    check(finalize_status == TPIPE_OK, "finalize TPipe");
    if (finalize_status != TPIPE_OK) {
        printf("Skipping isolate teardown because TPipe_finalize failed.\n");
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }
    graal_tear_down_isolate(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
