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

static int finish_runtime(graal_isolatethread_t* thread) {
    int shutdown_status = TPipe_shutdown(thread);
    check(shutdown_status == TPIPE_OK, "shutdown TPipe");
    if (shutdown_status != TPIPE_OK) return 0;
    int finalize_status = TPipe_finalize(thread);
    check(finalize_status == TPIPE_OK, "finalize TPipe");
    if (finalize_status != TPIPE_OK) return 0;
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");
    return teardown_status == 0;
}

static int string_route(
    int (*route)(graal_isolatethread_t*, tpipe_handle_t, char*, int*),
    graal_isolatethread_t* thread,
    tpipe_handle_t pipe,
    char* output,
    int capacity) {
    int size = capacity;
    return route(thread, pipe, output, &size);
}

static int process_response(
    graal_isolatethread_t* thread,
    tpipe_handle_t pipe,
    const char* response,
    char* output,
    int capacity) {
    int size = capacity;
    return TPipe_Pipe_processPcpResponse(thread, pipe, response, output, &size);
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
        graal_tear_down_isolate(thread);
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    tpipe_handle_t pipe = TPipe_Pipe_create(thread);
    tpipe_handle_t p2p = TPipe_P2PInterface_create(thread);
    tpipe_handle_t content = TPipe_Content_create(thread);
    tpipe_handle_t budget = TPipe_TokenBudgetSettings_create(thread);
    check(pipe != 0, "create Pipe for remaining routes");
    check(p2p != 0, "create P2PInterface for container pointer route");
    check(content != 0, "create content for token-budget simulation");
    check(budget != 0, "create custom token budget for simulation");
    if (pipe == 0 || p2p == 0 || content == 0 || budget == 0) {
        if (budget != 0) TPipe_TokenBudgetSettings_release(thread, budget);
        if (content != 0) TPipe_Content_release(thread, content);
        if (p2p != 0) TPipe_P2PInterface_release(thread, p2p);
        if (pipe != 0) TPipe_Pipe_release(thread, pipe);
        finish_runtime(thread);
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    check(TPipe_Content_setText(thread, content, "structured prompt content") == TPIPE_OK,
          "seed content for token-budget simulation");
    check(TPipe_TokenBudgetSettings_setMaxTokens(thread, budget, 8, 1) == TPIPE_OK,
          "configure custom token budget");

    check(TPipe_Pipe_clearError(thread, pipe) == TPIPE_OK, "clear Pipe error state");
    char error_message[256] = {0};
    check(string_route(TPipe_Pipe_getErrorMessage, thread, pipe,
                       error_message, (int)sizeof(error_message)) == TPIPE_OK &&
              strcmp(error_message, "") == 0,
          "read empty Pipe error message");
    check(TPipe_Pipe_getPipeId(thread, pipe, error_message, &(int){(int)sizeof(error_message)}) == TPIPE_OK &&
              strlen(error_message) > 0,
          "read generated Pipe ID");
    check(TPipe_Pipe_getStreamingEnabled(thread, pipe) >= 0,
          "read streaming-enabled flag");
    check(TPipe_Pipe_getAllowUserPromptTruncation(thread, pipe) == TPIPE_ERR_INVALID_ARGUMENT,
          "preserve nullable user-prompt truncation state before budget creation");
    check(TPipe_Pipe_getCompressUserPrompt(thread, pipe) == TPIPE_ERR_INVALID_ARGUMENT,
          "preserve nullable prompt-compression state before budget creation");
    check(TPipe_Pipe_getTruncateContextWindowAsString(thread, pipe) == TPIPE_ERR_INVALID_ARGUMENT,
          "preserve nullable string-truncation state before budget creation");
    check(TPipe_Pipe_getPreserveTextMatches(thread, pipe) == TPIPE_ERR_INVALID_ARGUMENT,
          "preserve nullable text-match state before budget creation");

    check(TPipe_Pipe_enableDynamicSizeFill(thread, pipe) == TPIPE_OK,
          "enable dynamic-size fill");
    check(TPipe_Pipe_enableDynamicFill(thread, pipe) == TPIPE_OK,
          "enable dynamic fill");
    check(TPipe_Pipe_getAllowUserPromptTruncation(thread, pipe) >= 0,
          "read user-prompt truncation flag after budget creation");
    check(TPipe_Pipe_getCompressUserPrompt(thread, pipe) >= 0,
          "read prompt-compression flag after budget creation");
    check(TPipe_Pipe_getTruncateContextWindowAsString(thread, pipe) >= 0,
          "read string-truncation flag after budget creation");
    check(TPipe_Pipe_getPreserveTextMatches(thread, pipe) >= 0,
          "read text-match flag after budget creation");
    check(TPipe_Pipe_enableTextMatchingPreservation(thread, pipe) == TPIPE_OK,
          "enable text-matching preservation");
    check(TPipe_Pipe_disableTextMatchingPreservation(thread, pipe) == TPIPE_OK,
          "disable text-matching preservation");
    check(TPipe_Pipe_pullGlobalContext(thread, pipe) == TPIPE_OK,
          "enable global-context pull");
    check(TPipe_Pipe_pullBankedContext(thread, pipe) == TPIPE_OK,
          "enable banked-context pull");
    check(TPipe_Pipe_pullPipelineContext(thread, pipe) == TPIPE_OK,
          "enable pipeline-context pull");
    check(TPipe_Pipe_pullParentPipeContext(thread, pipe) == TPIPE_OK,
          "enable parent-pipe context pull");
    check(TPipe_Pipe_pullPumpStationContext(thread, pipe) == TPIPE_OK,
          "enable PumpStation-context pull");

    check(TPipe_Pipe_requireJsonPromptInjection(thread, pipe, 1) == TPIPE_OK,
          "require JSON prompt injection with external-text stripping");
    check(TPipe_Pipe_enableHarnessMode(thread, pipe) == TPIPE_OK,
          "enable Pipe harness mode");
    check(TPipe_Pipe_enableImmutableLoreBook(thread, pipe) == TPIPE_OK,
          "enable immutable lorebook scheme");
    check(TPipe_Pipe_enableAppendLoreBookScheme(thread, pipe) == TPIPE_OK,
          "enable append lorebook scheme");
    char scheme[256] = {0};
    check(string_route(TPipe_Pipe_getLorebookSchemeJson, thread, pipe,
                       scheme, (int)sizeof(scheme)) == TPIPE_OK &&
              strstr(scheme, "\"appendLoreBook\":true") != NULL &&
              strstr(scheme, "\"emplaceLorebook\":false") != NULL,
          "read named lorebook scheme state");
    check(TPipe_Pipe_enableLoreBookFillMode(thread, pipe) == TPIPE_OK,
          "enable lorebook fill mode");
    check(TPipe_Pipe_enableLoreBookFillAndSplitMode(thread, pipe) == TPIPE_OK,
          "enable lorebook fill-and-split mode");
    check(TPipe_Pipe_disableDeterministicGeneration(thread, pipe) == TPIPE_OK,
          "disable deterministic generation");

    check(TPipe_Pipe_setLogitBiasJson(thread, pipe, "{\"5\":1.25,\"7\":-2.0}") == TPIPE_OK,
          "set logit bias through JSON");
    check(TPipe_Pipe_clearLogitBias(thread, pipe) == TPIPE_OK,
          "clear logit bias");
    check(TPipe_Pipe_setP2pAgentDescriptorsJson(
              thread, pipe,
              "[{\"agentName\":\"abi-agent\",\"description\":\"test agent\","
              "\"skills\":{\"skillName\":\"test\",\"skillDescription\":\"testing\"},"
              "\"inputMethod\":\"plainText\",\"inputSchema\":\"\",\"tools\":null}]") == TPIPE_OK,
          "set P2P agent descriptors through JSON");
    check(TPipe_Pipe_setContainerPtrHandle(thread, pipe, p2p) == TPIPE_OK,
          "set P2P container pointer through handle");

    check(TPipe_Pipe_shouldBypassSemanticCompression(thread, pipe, "{\"json\":true}") == 1,
          "bypass semantic compression for JSON prompt");
    check(TPipe_Pipe_shouldBypassSemanticCompression(thread, pipe, "ordinary prose") == 0,
          "retain semantic compression for prose prompt");

    char response[4096] = {0};
    check(process_response(thread, pipe, "not a PCP response", response, (int)sizeof(response)) == TPIPE_OK &&
              strstr(response, "success") != NULL,
          "process malformed PCP response into serialized result");

    tpipe_handle_t preview = TPipe_Pipe_simulateTokenBudgetTruncation(thread, pipe, content, budget);
    check(preview != 0, "simulate token-budget truncation returns preview handle");
    if (preview != 0) {
        check(TPipe_TruncationPreview_release(thread, preview) == TPIPE_OK,
              "release simulated truncation preview");
    }

    check(TPipe_Pipe_propagateStreamingCallback(thread, pipe, 0, 1, 1) == TPIPE_ERR_INVALID_ARGUMENT,
          "reject unknown streaming callback token");
    check(TPipe_Pipe_setStallCallbackCallback(thread, pipe, 0) == TPIPE_OK,
          "clear unset stall callback through callback route");

    check(TPipe_TokenBudgetSettings_release(thread, budget) == TPIPE_OK,
          "release custom token budget");
    check(TPipe_Content_release(thread, content) == TPIPE_OK,
          "release simulation content");
    check(TPipe_P2PInterface_release(thread, p2p) == TPIPE_OK,
          "release P2P container pointer");
    check(TPipe_Pipe_release(thread, pipe) == TPIPE_OK,
          "release remaining-route Pipe");
    int runtime_status = finish_runtime(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 && runtime_status ? 0 : 1;
}
