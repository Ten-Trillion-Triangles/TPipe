#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static int checks = 0;
static int failures = 0;
static int exclude_calls = 0;
static int pre_exec_calls = 0;
static int message_calls = 0;
static tpipe_handle_t last_message_target = 0;

static void check(int condition, const char* description) {
    ++checks;
    if (condition) {
        printf("PASS: %s\n", description);
    } else {
        printf("FAIL: %s\n", description);
        ++failures;
    }
}

static char* dup_cstr(const char* s) {
    size_t len = strlen(s);
    char* copy = (char*) malloc(len + 1);
    if (copy != NULL) {
        memcpy(copy, s, len + 1);
    }
    return copy;
}

static int32_t exclude_prop_callback(uint64_t user_data, const char* prop_name, size_t prop_len) {
    (void) user_data;
    ++exclude_calls;
    if (prop_name != NULL && prop_len == strlen("temperature") && strncmp(prop_name, "temperature", prop_len) == 0) {
        return 1;
    }
    return 0;
}

static void pre_execute_callback(uint64_t user_data, tpipe_handle_t pipe_h, tpipe_handle_t mmc_h) {
    (void) user_data;
    (void) pipe_h;
    (void) mmc_h;
    ++pre_exec_calls;
}

static const char* message_hook_callback(
    uint64_t user_data,
    const char* msg,
    size_t msg_len,
    tpipe_handle_t target_handle
) {
    (void) user_data;
    ++message_calls;
    last_message_target = target_handle;
    if (msg != NULL && msg_len == 4 && strncmp(msg, "null", 4) == 0) {
        return NULL;
    }
    return dup_cstr("ack-from-c");
}

static void test_message_surface_for_type(
    graal_isolatethread_t* thread,
    const char* label,
    tpipe_handle_t handle,
    tpipe_callback_token_t msg_token,
    int (*set_fn)(graal_isolatethread_t*, tpipe_handle_t, uint64_t),
    int (*clear_fn)(graal_isolatethread_t*, tpipe_handle_t),
    int (*has_fn)(graal_isolatethread_t*, tpipe_handle_t),
    int (*send_fn)(graal_isolatethread_t*, tpipe_handle_t, const char*, char*, int*, int*)
) {
    char msg_buf[128];
    int sz = (int) sizeof(msg_buf);
    int has_resp = -1;

    check(has_fn(thread, handle) == 0, label);
    check(set_fn(thread, handle, msg_token) == TPIPE_OK, label);
    check(has_fn(thread, handle) == 1, label);

    int before_calls = message_calls;
    check(send_fn(thread, handle, "ping", msg_buf, &sz, &has_resp) == TPIPE_OK, label);
    check(message_calls == before_calls + 1, label);
    check(has_resp == 1 && strcmp(msg_buf, "ack-from-c") == 0, label);
    check(last_message_target != 0, label);

    sz = (int) sizeof(msg_buf);
    has_resp = -1;
    check(send_fn(thread, handle, "null", msg_buf, &sz, &has_resp) == TPIPE_OK, label);
    check(has_resp == 0, label);

    check(clear_fn(thread, handle) == TPIPE_OK, label);
    check(has_fn(thread, handle) == 0, label);
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    if (graal_create_isolate(NULL, NULL, &thread) != 0 || thread == NULL) {
        fprintf(stderr, "Failed to create isolate\n");
        return 1;
    }
    if (TPipe_init(thread, NULL) != TPIPE_OK) {
        fprintf(stderr, "Failed to init TPipe\n");
        graal_tear_down_isolate(thread);
        return 1;
    }

    char buf[4096];
    int sz = 0;

    /* 1. TodoInjectionPoint */
    tpipe_handle_t pipe = TPipe_Pipe_create(thread);
    check(pipe != 0, "Pipe created");
    check(TPipe_Pipe_getTodoInjectionPoint(thread, pipe) == TPIPE_TODO_INJECTION_SYSTEM_PROMPT, "default TodoInjectionPoint");
    check(TPipe_Pipe_setTodoInjectionPoint(thread, pipe, TPIPE_TODO_INJECTION_AS_CONTEXT) == TPIPE_OK, "set TodoInjectionPoint");
    check(TPipe_Pipe_getTodoInjectionPoint(thread, pipe) == TPIPE_TODO_INJECTION_AS_CONTEXT, "get updated TodoInjectionPoint");
    check(TPipe_Pipe_setTodoInjectionPoint(thread, pipe, 999) == TPIPE_ERR_INVALID_ARGUMENT, "invalid TodoInjectionPoint rejected");

    /* 2. ContextBank.replaceTodoListSuspend */
    const char* todo_key = "c_slice_a_todo_key";
    const char* todo_json = "{\"tasks\":{\"tasks\":[{\"taskNumber\":1,\"task\":\"C Atomic Todo\",\"completionRequirements\":\"from C\",\"isComplete\":false}]}}";
    check(TPipe_ContextBank_replaceTodoListSuspendJson(thread, todo_key, todo_json, 0, 1) == TPIPE_OK, "replaceTodoListSuspendJson");
    tpipe_handle_t scope = TPipe_ContextAccess_issueRootScopeJson(
        thread, "c-reader", "{\"readableResources\":[{\"resource\":\"c_slice_a_todo_key\"}]}", 1);
    check(scope != 0, "issue read-only scope");
    check(TPipe_ContextBank_replaceTodoListSuspendScopedJson(thread, scope, todo_key, todo_json, 0, 1) == TPIPE_ERR_ACCESS_DENIED,
          "scoped replaceTodoListSuspendJson denies read-only scope");
    TPipe_ContextAccess_releaseScope(thread, scope);
    TPipe_ContextBank_deleteTodoList(thread, todo_key, 1);

    /* 3. StateHashOptions + StateHasher + Pipe_stateSnapshot (reflection in native!) */
    tpipe_handle_t opts = TPipe_StateHashOptions_create(thread);
    check(opts != 0, "StateHashOptions created");
    check(TPipe_StateHashOptions_getMaxDepth(thread, opts) == 64, "default maxDepth");
    check(TPipe_StateHashOptions_setMaxDepth(thread, opts, 32) == TPIPE_OK, "set maxDepth");
    check(TPipe_StateHashOptions_getMaxDepth(thread, opts) == 32, "get maxDepth");
    check(TPipe_StateHashOptions_getMaxObjects(thread, opts) == 10000, "default maxObjects");
    check(TPipe_StateHashOptions_setMaxObjects(thread, opts, 2000) == TPIPE_OK, "set maxObjects");
    check(TPipe_StateHashOptions_getMaxObjects(thread, opts) == 2000, "get maxObjects");
    check(TPipe_StateHashOptions_getEncodeFunctionIdentity(thread, opts) == 0, "default encodeFunctionIdentity");
    check(TPipe_StateHashOptions_setEncodeFunctionIdentity(thread, opts, 1) == TPIPE_OK, "set encodeFunctionIdentity");
    check(TPipe_StateHashOptions_getEncodeFunctionIdentity(thread, opts) == 1, "get encodeFunctionIdentity");

    char snap1[256];
    sz = (int) sizeof(snap1);
    check(TPipe_Pipe_stateSnapshot(thread, pipe, snap1, &sz) == TPIPE_OK, "Pipe_stateSnapshot");
    check(strlen(snap1) == 64, "SHA-256 snapshot length 64");
    check(TPipe_Pipe_isDirtySince(thread, pipe, snap1) == 0, "not dirty initially");

    tpipe_callback_token_t excl_tok = TPipe_RegisterLambda(
        thread, TPIPE_CALLBACK_KIND_BOOL_STRING, (void (*)(void)) exclude_prop_callback, NULL);
    check(excl_tok != 0, "register exclude callback");
    check(TPipe_StateHashOptions_setExcludeCallback(thread, opts, excl_tok) == TPIPE_OK, "setExcludeCallback");
    sz = (int) sizeof(buf);
    check(TPipe_Util_stateHash(thread, pipe, opts, buf, &sz) == TPIPE_OK, "Util_stateHash with custom exclude");
    check(exclude_calls > 0, "exclude callback invoked via Kotlin reflection in native");
    check(TPipe_Util_isDirty(thread, pipe, buf, opts) == 0, "Util_isDirty false on matching hash");
    check(TPipe_StateHashOptions_setExcludeCallback(thread, opts, 0) == TPIPE_OK, "reset exclude callback");
    TPipe_UnregisterLambda(thread, excl_tok);
    TPipe_StateHashOptions_release(thread, opts);

    /* 4. Pipe.preExecuteFunction */
    tpipe_callback_token_t pre_tok = TPipe_RegisterLambda(
        thread, TPIPE_CALLBACK_KIND_HANDLE_MMC_VOID, (void (*)(void)) pre_execute_callback, NULL);
    check(TPipe_Pipe_hasPreExecuteFunction(thread, pipe) == 0, "hasPreExecuteFunction initially 0");
    check(TPipe_Pipe_setPreExecuteFunctionCallback(thread, pipe, pre_tok) == TPIPE_OK, "setPreExecuteFunctionCallback");
    check(TPipe_Pipe_hasPreExecuteFunction(thread, pipe) == 1, "hasPreExecuteFunction 1");
    check(TPipe_Pipe_clearPreExecuteFunctionCallback(thread, pipe) == TPIPE_OK, "clearPreExecuteFunctionCallback");
    check(TPipe_Pipe_hasPreExecuteFunction(thread, pipe) == 0, "hasPreExecuteFunction 0 after clear");
    TPipe_UnregisterLambda(thread, pre_tok);

    /* 5. P2PInterface.sendMessage & all 10 DITL setMessageFunction hooks */
    tpipe_callback_token_t msg_tok = TPipe_RegisterLambda(
        thread, TPIPE_CALLBACK_KIND_STRING_HANDLE_STRING, (void (*)(void)) message_hook_callback, NULL);
    check(msg_tok != 0, "register STRING_HANDLE_STRING callback");

    tpipe_handle_t p2p = TPipe_P2PInterface_create(thread);
    int has_resp = -1;
    sz = (int) sizeof(buf);
    check(TPipe_P2PInterface_sendMessage(thread, p2p, "hi", buf, &sz, &has_resp) == TPIPE_OK && has_resp == 0,
          "P2PInterface default sendMessage returns no response");
    TPipe_P2PInterface_release(thread, p2p);

    test_message_surface_for_type(thread, "Pipe", pipe, msg_tok,
        TPipe_Pipe_setMessageFunctionCallback, TPipe_Pipe_clearMessageFunctionCallback,
        TPipe_Pipe_hasMessageFunction, TPipe_Pipe_sendMessage);

    /* Also exercise polymorphic P2PInterface_sendMessage on a bound Pipe */
    check(TPipe_Pipe_setMessageFunctionCallback(thread, pipe, msg_tok) == TPIPE_OK, "rebind pipe message hook");
    sz = (int) sizeof(buf);
    has_resp = -1;
    check(TPipe_P2PInterface_sendMessage(thread, pipe, "poly", buf, &sz, &has_resp) == TPIPE_OK && has_resp == 1 && strcmp(buf, "ack-from-c") == 0,
          "polymorphic P2PInterface_sendMessage invokes Pipe hook");
    TPipe_Pipe_clearMessageFunctionCallback(thread, pipe);

    tpipe_handle_t pipeline = TPipe_Pipeline_create(thread);
    test_message_surface_for_type(thread, "Pipeline", pipeline, msg_tok,
        TPipe_Pipeline_setMessageFunctionCallback, TPipe_Pipeline_clearMessageFunctionCallback,
        TPipe_Pipeline_hasMessageFunction, TPipe_Pipeline_sendMessage);
    TPipe_Pipeline_release(thread, pipeline);

    tpipe_handle_t conn = TPipe_Connector_create(thread);
    test_message_surface_for_type(thread, "Connector", conn, msg_tok,
        TPipe_Connector_setMessageFunctionCallback, TPipe_Connector_clearMessageFunctionCallback,
        TPipe_Connector_hasMessageFunction, TPipe_Connector_sendMessage);
    TPipe_Connector_release(thread, conn);

    tpipe_handle_t mconn = TPipe_MultiConnector_create(thread);
    test_message_surface_for_type(thread, "MultiConnector", mconn, msg_tok,
        TPipe_MultiConnector_setMessageFunctionCallback, TPipe_MultiConnector_clearMessageFunctionCallback,
        TPipe_MultiConnector_hasMessageFunction, TPipe_MultiConnector_sendMessage);
    TPipe_MultiConnector_release(thread, mconn);

    tpipe_handle_t splitter = TPipe_Splitter_create(thread);
    test_message_surface_for_type(thread, "Splitter", splitter, msg_tok,
        TPipe_Splitter_setMessageFunctionCallback, TPipe_Splitter_clearMessageFunctionCallback,
        TPipe_Splitter_hasMessageFunction, TPipe_Splitter_sendMessage);
    TPipe_Splitter_release(thread, splitter);

    tpipe_handle_t manifold = TPipe_Manifold_create(thread);
    test_message_surface_for_type(thread, "Manifold", manifold, msg_tok,
        TPipe_Manifold_setMessageFunctionCallback, TPipe_Manifold_clearMessageFunctionCallback,
        TPipe_Manifold_hasMessageFunction, TPipe_Manifold_sendMessage);
    TPipe_Manifold_release(thread, manifold);

    tpipe_handle_t junction = TPipe_Junction_create(thread);
    test_message_surface_for_type(thread, "Junction", junction, msg_tok,
        TPipe_Junction_setMessageFunctionCallback, TPipe_Junction_clearMessageFunctionCallback,
        TPipe_Junction_hasMessageFunction, TPipe_Junction_sendMessage);
    TPipe_Junction_release(thread, junction);

    tpipe_handle_t grid = TPipe_DistributionGrid_create(thread);
    test_message_surface_for_type(thread, "DistributionGrid", grid, msg_tok,
        TPipe_DistributionGrid_setMessageFunctionCallback, TPipe_DistributionGrid_clearMessageFunctionCallback,
        TPipe_DistributionGrid_hasMessageFunction, TPipe_DistributionGrid_sendMessage);
    TPipe_DistributionGrid_release(thread, grid);

    tpipe_handle_t ps = TPipe_PumpStation_create(thread);
    test_message_surface_for_type(thread, "PumpStation", ps, msg_tok,
        TPipe_PumpStation_setMessageFunctionCallback, TPipe_PumpStation_clearMessageFunctionCallback,
        TPipe_PumpStation_hasMessageFunction, TPipe_PumpStation_sendMessage);
    TPipe_PumpStation_release(thread, ps);

    tpipe_handle_t po = TPipe_PathObject_create(thread);
    test_message_surface_for_type(thread, "PathObject", po, msg_tok,
        TPipe_PathObject_setMessageFunctionCallback, TPipe_PathObject_clearMessageFunctionCallback,
        TPipe_PathObject_hasMessageFunction, TPipe_PathObject_sendMessage);
    TPipe_PathObject_release(thread, po);

    TPipe_UnregisterLambda(thread, msg_tok);
    TPipe_Pipe_release(thread, pipe);

    /* 6. FunctionRegistry.registerAlias / registerAliasAndRemoveSource */
    sz = (int) sizeof(buf);
    check(TPipe_FunctionRegistry_registerAlias(thread, "missing_alias", "does_not_exist", buf, &sz) == TPIPE_ERR_INVALID_ARGUMENT,
          "registerAlias missing source returns -5");
    sz = (int) sizeof(buf);
    check(TPipe_FunctionRegistry_registerAliasAndRemoveSource(thread, "missing_alias2", "does_not_exist", buf, &sz) == TPIPE_ERR_INVALID_ARGUMENT,
          "registerAliasAndRemoveSource missing source returns -5");

    /* 7. ReasoningStream */
    sz = (int) sizeof(buf);
    check(TPipe_ReasoningStream_getOpenTag(thread, buf, &sz) == TPIPE_OK && strcmp(buf, "<think>") == 0, "ReasoningStream open tag");
    sz = (int) sizeof(buf);
    check(TPipe_ReasoningStream_getCloseTag(thread, buf, &sz) == TPIPE_OK && strcmp(buf, "</think>") == 0, "ReasoningStream close tag");
    sz = (int) sizeof(buf);
    check(TPipe_ReasoningStream_splitJson(thread, "<think>step1</think>final", buf, &sz) == TPIPE_OK
          && strstr(buf, "step1") != NULL && strstr(buf, "final") != NULL, "ReasoningStream splitJson");

    /* 8. SerializedFrameEstimator */
    tpipe_handle_t cw = TPipe_Context_create(thread);
    tpipe_handle_t mb = TPipe_MiniBank_create(thread);
    tpipe_handle_t ts = TPipe_TruncationSettings_create(thread);
    check(TPipe_SerializedFrameEstimator_estimateTokens(thread, cw, ts) >= 0, "estimateTokens");
    check(TPipe_SerializedFrameEstimator_frameCost(thread, cw, ts) >= 0, "frameCost");
    check(TPipe_SerializedFrameEstimator_contentTokens(thread, cw, ts) >= 0, "contentTokens");
    check(TPipe_SerializedFrameEstimator_estimateMiniBankTokens(thread, mb, ts) >= 0, "estimateMiniBankTokens");
    check(TPipe_SerializedFrameEstimator_miniBankFrameCost(thread, mb, ts) >= 0, "miniBankFrameCost");
    check(TPipe_SerializedFrameEstimator_miniBankContentTokens(thread, mb, ts) >= 0, "miniBankContentTokens");
    TPipe_Context_release(thread, cw);
    TPipe_MiniBank_release(thread, mb);
    TPipe_TruncationSettings_release(thread, ts);

    TPipe_shutdown(thread);
    TPipe_finalize(thread);
    graal_tear_down_isolate(thread);

    printf("Slice A C fixture: %d checks, %d failures\n", checks, failures);
    return failures == 0 ? 0 : 1;
}
