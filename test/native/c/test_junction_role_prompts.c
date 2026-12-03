#include "graalvm_abi.h"

#include <stdio.h>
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

static tpipe_handle_t make_pipeline(
    graal_isolatethread_t* thread,
    tpipe_handle_t* pipe_out,
    const char* initial_prompt) {
    static int next_agent_id = 1;
    tpipe_handle_t pipe = TPipe_Pipe_create(thread);
    tpipe_handle_t pipeline = TPipe_Pipeline_create(thread);
    if (pipe == 0 || pipeline == 0) return 0;
    if (initial_prompt != NULL && TPipe_Pipe_setSystemPrompt(thread, pipe, initial_prompt) != TPIPE_OK) return 0;
    if (TPipe_Pipeline_add(thread, pipeline, pipe) != TPIPE_OK) return 0;
    char descriptor_json[768];
    snprintf(descriptor_json, sizeof(descriptor_json),
        "{\"agentName\":\"abi-junction-role-%d\",\"agentDescription\":\"Junction role prompt test\","
        "\"transport\":{\"transportMethod\":\"Tpipe\",\"transportAddress\":\"role-test\"},"
        "\"requiresAuth\":false,\"usesConverse\":false,\"allowsAgentDuplication\":false,"
        "\"allowsCustomContext\":false,\"allowsCustomAgentJson\":false,\"recordsInteractionContext\":false,"
        "\"recordsPromptContent\":false,\"allowsExternalContext\":false,\"contextProtocol\":\"none\"}",
        next_agent_id++);
    if (TPipe_Pipeline_setP2pDescriptionJson(thread, pipeline, descriptor_json) != TPIPE_OK) return 0;
    *pipe_out = pipe;
    return pipeline;
}

static int bind_role(
    graal_isolatethread_t* thread,
    tpipe_handle_t junction,
    int role,
    tpipe_handle_t pipeline) {
    switch (role) {
        case TPIPE_JUNCTION_PROMPT_MODERATOR:
            return TPipe_Junction_setModeratorHandle(thread, junction, pipeline, NULL, NULL);
        case TPIPE_JUNCTION_PROMPT_PARTICIPANT:
            return TPipe_Junction_addParticipantHandle(thread, junction, "participant", pipeline, 1.0, NULL, NULL);
        case TPIPE_JUNCTION_PROMPT_PLANNER:
            return TPipe_Junction_setPlannerHandle(thread, junction, pipeline, NULL, NULL);
        case TPIPE_JUNCTION_PROMPT_ACTOR:
            return TPipe_Junction_setActorHandle(thread, junction, pipeline, NULL, NULL);
        case TPIPE_JUNCTION_PROMPT_VERIFIER:
            return TPipe_Junction_setVerifierHandle(thread, junction, pipeline, NULL, NULL);
        case TPIPE_JUNCTION_PROMPT_ADJUSTER:
            return TPipe_Junction_setAdjusterHandle(thread, junction, pipeline, NULL, NULL);
        case TPIPE_JUNCTION_PROMPT_OUTPUT:
            return TPipe_Junction_setOutputHandlerHandle(thread, junction, pipeline, NULL, NULL);
        default:
            return TPIPE_ERR_INVALID_ARGUMENT;
    }
}

static int read_pipe_prompt(
    graal_isolatethread_t* thread,
    tpipe_handle_t pipe,
    char* output,
    int capacity) {
    int size = capacity;
    int rc = TPipe_Pipe_getSystemPrompt(thread, pipe, output, &size);
    if (rc == TPIPE_OK && size > 0 && size <= capacity) output[size - 1] = '\0';
    return rc;
}

static int finish_runtime(graal_isolatethread_t* thread) {
    int rc = TPipe_shutdown(thread);
    check(rc == TPIPE_OK, "shutdown TPipe");
    if (rc != TPIPE_OK) return 0;
    rc = TPipe_finalize(thread);
    check(rc == TPIPE_OK, "finalize TPipe");
    if (rc != TPIPE_OK) return 0;
    rc = graal_tear_down_isolate(thread);
    check(rc == 0, "tear down isolate");
    return rc == 0;
}

int main(void) {
    static const char* role_names[] = {
        "moderator", "participant", "planner", "actor", "verifier", "adjuster", "output"
    };
    const int role_count = (int)(sizeof(role_names) / sizeof(role_names[0]));
    graal_isolatethread_t* thread = NULL;
    int rc = graal_create_isolate(NULL, NULL, &thread);
    check(rc == 0 && thread != NULL, "create isolate");
    if (rc != 0 || thread == NULL) return 1;
    rc = TPipe_init(thread, NULL);
    check(rc == TPIPE_OK, "initialize TPipe");
    if (rc != TPIPE_OK) {
        graal_tear_down_isolate(thread);
        return 1;
    }

    char defaults[7][4096];
    tpipe_handle_t default_pipes[7] = {0};
    tpipe_handle_t default_pipelines[7] = {0};
    tpipe_handle_t custom_pipes[7] = {0};
    tpipe_handle_t custom_pipelines[7] = {0};
    tpipe_handle_t default_junction = TPipe_Junction_create(thread);
    tpipe_handle_t custom_junction = TPipe_Junction_create(thread);
    check(default_junction != 0 && custom_junction != 0, "create default and custom Junctions");

    for (int role = 0; role < role_count; ++role) {
        defaults[role][0] = '\0';
        int size = (int)sizeof(defaults[role]);
        rc = TPipe_Junction_getDefaultRolePrompt(thread, role, defaults[role], &size);
        check(rc == TPIPE_OK && size > 1 && size <= (int)sizeof(defaults[role]), "read built-in role prompt");
        if (rc == TPIPE_OK && size > 0 && size <= (int)sizeof(defaults[role])) defaults[role][size - 1] = '\0';

        default_pipelines[role] = make_pipeline(thread, &default_pipes[role], NULL);
        check(default_pipelines[role] != 0, "create role pipeline without preset prompt");
        if (default_pipelines[role] != 0) {
            rc = bind_role(thread, default_junction, role, default_pipelines[role]);
            check(rc == TPIPE_OK, "bind role and inject default prompt");
        }

        custom_pipelines[role] = make_pipeline(thread, &custom_pipes[role], NULL);
        check(custom_pipelines[role] != 0, "create custom role pipeline");
        if (custom_pipelines[role] != 0) {
            char custom_prompt[64];
            if (role == TPIPE_JUNCTION_PROMPT_PARTICIPANT) {
                snprintf(custom_prompt, sizeof(custom_prompt), "C ABI custom %s prompt \xE2\x98\x95", role_names[role]);
            } else {
                snprintf(custom_prompt, sizeof(custom_prompt), "C ABI custom %s prompt", role_names[role]);
            }
            const char* prompt_value = role == TPIPE_JUNCTION_PROMPT_OUTPUT ? "" : custom_prompt;
            rc = TPipe_Junction_setRoleSystemPrompt(thread, custom_junction, role, prompt_value, 0);
            check(rc == TPIPE_OK, "set custom role prompt through C ABI");
            rc = bind_role(thread, custom_junction, role, custom_pipelines[role]);
            check(rc == TPIPE_OK, "bind role with custom prompt");
        }
    }

    for (int role = 0; role < role_count; ++role) {
        char actual[4096];
        rc = read_pipe_prompt(thread, default_pipes[role], actual, (int)sizeof(actual));
        check(rc == TPIPE_OK && strcmp(actual, defaults[role]) == 0, "Junction binding installs matching default prompt");

        rc = read_pipe_prompt(thread, custom_pipes[role], actual, (int)sizeof(actual));
        char expected[64];
        if (role == TPIPE_JUNCTION_PROMPT_PARTICIPANT) {
            snprintf(expected, sizeof(expected), "C ABI custom %s prompt \xE2\x98\x95", role_names[role]);
        } else {
            snprintf(expected, sizeof(expected), "C ABI custom %s prompt", role_names[role]);
        }
        const char* expected_prompt = role == TPIPE_JUNCTION_PROMPT_OUTPUT ? "" : expected;
        check(rc == TPIPE_OK && strcmp(actual, expected_prompt) == 0,
              role == TPIPE_JUNCTION_PROMPT_OUTPUT
                  ? "an empty custom prompt remains distinct from the built-in default"
                  : "custom prompt is preserved on bound role");
    }

    tpipe_handle_t reset_pipe = 0;
    tpipe_handle_t reset_pipeline = make_pipeline(thread, &reset_pipe, NULL);
    tpipe_handle_t reset_junction = TPipe_Junction_create(thread);
    check(reset_junction != 0 && reset_pipeline != 0, "create reset-to-default fixture");
    rc = TPipe_Junction_setRoleSystemPrompt(
        thread, reset_junction, TPIPE_JUNCTION_PROMPT_PARTICIPANT, "temporary participant prompt", 0);
    check(rc == TPIPE_OK, "set temporary participant prompt before reset");
    rc = TPipe_Junction_setRoleSystemPrompt(thread, reset_junction, TPIPE_JUNCTION_PROMPT_PARTICIPANT, NULL, 1);
    check(rc == TPIPE_OK, "reset participant prompt override to default");
    rc = bind_role(thread, reset_junction, TPIPE_JUNCTION_PROMPT_PARTICIPANT, reset_pipeline);
    check(rc == TPIPE_OK, "bind participant after prompt reset");
    char actual[4096];
    rc = read_pipe_prompt(thread, reset_pipe, actual, (int)sizeof(actual));
    check(rc == TPIPE_OK && strcmp(actual, defaults[TPIPE_JUNCTION_PROMPT_PARTICIPANT]) == 0,
          "reset restores the participant default prompt");

    tpipe_handle_t preset_pipe = 0;
    tpipe_handle_t preset_pipeline = make_pipeline(thread, &preset_pipe, "developer-owned prompt");
    tpipe_handle_t preset_junction = TPipe_Junction_create(thread);
    check(preset_pipeline != 0 && preset_junction != 0, "create developer-prompt fixture");
    if (preset_pipeline != 0 && preset_junction != 0) {
        rc = bind_role(thread, preset_junction, TPIPE_JUNCTION_PROMPT_PARTICIPANT, preset_pipeline);
        check(rc == TPIPE_OK, "bind role with developer prompt already configured");
        rc = read_pipe_prompt(thread, preset_pipe, actual, (int)sizeof(actual));
        check(rc == TPIPE_OK && strcmp(actual, "developer-owned prompt") == 0,
              "Junction does not overwrite a developer-owned prompt");
    }

    int required_size = 0;
    rc = TPipe_Junction_getDefaultRolePrompt(thread, TPIPE_JUNCTION_PROMPT_MODERATOR, NULL, &required_size);
    check(rc == TPIPE_OK && required_size > 1, "default prompt supports C size query");
    char too_small[1] = {0};
    int small_size = (int)sizeof(too_small);
    rc = TPipe_Junction_getDefaultRolePrompt(thread, TPIPE_JUNCTION_PROMPT_MODERATOR, too_small, &small_size);
    check(rc == TPIPE_ERR_BUFFER_TOO_SMALL && small_size == required_size,
          "default prompt reports required size for undersized C buffer");
    rc = TPipe_Junction_getDefaultRolePrompt(thread, role_count, actual, (int[]){(int)sizeof(actual)});
    check(rc == TPIPE_ERR_INVALID_ARGUMENT, "reject an unknown Junction role selector");
    rc = TPipe_Junction_setRoleSystemPrompt(thread, custom_junction, TPIPE_JUNCTION_PROMPT_PARTICIPANT, NULL, 0);
    check(rc == TPIPE_ERR_NULL_ARGUMENT, "reject null custom prompt unless resetting to default");
    rc = TPipe_Junction_setRoleSystemPrompt(thread, 0, TPIPE_JUNCTION_PROMPT_PARTICIPANT, "invalid handle", 0);
    check(rc == TPIPE_ERR_INVALID_HANDLE, "reject an invalid Junction handle");
    rc = TPipe_Junction_setRoleSystemPrompt(thread, custom_junction, role_count, "invalid role", 0);
    check(rc == TPIPE_ERR_INVALID_ARGUMENT, "reject an unknown role selector when setting a prompt");
    rc = TPipe_Junction_getDefaultRolePrompt(thread, TPIPE_JUNCTION_PROMPT_MODERATOR, actual, NULL);
    check(rc == TPIPE_ERR_NULL_ARGUMENT, "reject a null output-size pointer");

    if (reset_junction != 0) TPipe_Junction_release(thread, reset_junction);
    if (reset_pipeline != 0) TPipe_Pipeline_release(thread, reset_pipeline);
    if (reset_pipe != 0) TPipe_Pipe_release(thread, reset_pipe);
    if (preset_junction != 0) TPipe_Junction_release(thread, preset_junction);
    if (preset_pipeline != 0) TPipe_Pipeline_release(thread, preset_pipeline);
    if (preset_pipe != 0) TPipe_Pipe_release(thread, preset_pipe);
    if (default_junction != 0) TPipe_Junction_release(thread, default_junction);
    if (custom_junction != 0) TPipe_Junction_release(thread, custom_junction);
    for (int role = 0; role < role_count; ++role) {
        if (default_pipelines[role] != 0) TPipe_Pipeline_release(thread, default_pipelines[role]);
        if (default_pipes[role] != 0) TPipe_Pipe_release(thread, default_pipes[role]);
        if (custom_pipelines[role] != 0) TPipe_Pipeline_release(thread, custom_pipelines[role]);
        if (custom_pipes[role] != 0) TPipe_Pipe_release(thread, custom_pipes[role]);
    }

    if (!finish_runtime(thread)) failures += 1;
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
