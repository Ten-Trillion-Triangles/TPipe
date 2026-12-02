#define _POSIX_C_SOURCE 200809L
#include "graalvm_abi.h"

#include <dirent.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

static int checks;
static int failures;

typedef struct {
    int calls;
    int invalid_arguments;
} resolver_state_t;

typedef struct {
    graal_isolatethread_t* thread;
    tpipe_callback_token_t token;
    int calls;
    int unregister_result;
} reentrant_unregister_state_t;

typedef struct {
    int calls;
    int invalid_arguments;
    size_t result_size;
} pipeline_text_callback_state_t;

typedef struct {
    int calls;
    int invalid_arguments;
    tpipe_handle_t expected_pipeline;
} pipeline_completion_callback_state_t;

static int bytes_equal(const char* value, size_t value_size, const char* expected) {
    size_t expected_size = strlen(expected);
    return value_size == expected_size && memcmp(value, expected, expected_size) == 0;
}

static int resolve_resource_boundary(
    uint64_t user_data,
    const char* resource_id,
    size_t resource_id_size,
    const char* boundary_id,
    size_t boundary_id_size
) {
    resolver_state_t* state = (resolver_state_t*)(uintptr_t)user_data;
    state->calls += 1;
    if (!bytes_equal(boundary_id, boundary_id_size, "team-alpha")) {
        state->invalid_arguments += 1;
        return 0;
    }
    return bytes_equal(resource_id, resource_id_size, "resource-inside");
}

static int attempt_reentrant_unregister(
    uint64_t user_data,
    const char* resource_id,
    size_t resource_id_size,
    const char* boundary_id,
    size_t boundary_id_size
) {
    (void)resource_id;
    (void)resource_id_size;
    (void)boundary_id;
    (void)boundary_id_size;
    reentrant_unregister_state_t* state = (reentrant_unregister_state_t*)(uintptr_t)user_data;
    state->calls += 1;
    state->unregister_result = TPipe_UnregisterLambda(state->thread, state->token);
    return 1;
}

static void record_pipeline_text_completion(uint64_t user_data, const char* text, size_t text_size) {
    pipeline_text_callback_state_t* state = (pipeline_text_callback_state_t*)(uintptr_t)user_data;
    state->calls += 1;
    state->result_size = text_size;
    if (text == NULL && text_size != 0) state->invalid_arguments += 1;
}

static void record_pipeline_content_completion(
    uint64_t user_data,
    tpipe_handle_t pipeline_handle,
    tpipe_handle_t content_handle
) {
    pipeline_completion_callback_state_t* state = (pipeline_completion_callback_state_t*)(uintptr_t)user_data;
    state->calls += 1;
    if (pipeline_handle != state->expected_pipeline || content_handle == 0) {
        state->invalid_arguments += 1;
    }
}

static void check(int condition, const char* description) {
    checks += 1;
    if (condition) {
        printf("PASS: %s\n", description);
    } else {
        printf("FAIL: %s\n", description);
        failures += 1;
    }
}

static void remove_tree(const char* path) {
    DIR* directory = opendir(path);
    if (directory == NULL) {
        (void)unlink(path);
        return;
    }
    struct dirent* entry;
    while ((entry = readdir(directory)) != NULL) {
        if (strcmp(entry->d_name, ".") == 0 || strcmp(entry->d_name, "..") == 0) continue;
        char child[4096];
        int written = snprintf(child, sizeof(child), "%s/%s", path, entry->d_name);
        if (written <= 0 || (size_t)written >= sizeof(child)) continue;
        struct stat info;
        if (lstat(child, &info) == 0 && S_ISDIR(info.st_mode)) remove_tree(child);
        else (void)unlink(child);
    }
    (void)closedir(directory);
    (void)rmdir(path);
}

static int finish(graal_isolatethread_t* thread) {
    check(TPipe_ContextAccess_setUnscopedPolicy(thread, 0) == TPIPE_OK, "restore legacy unscoped policy");
    check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
    check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    int rc = graal_tear_down_isolate(thread);
    check(rc == 0, "tear down isolate");
    return rc == 0;
}

int main(void) {
    char temp_root[] = "/tmp/tpipe-context-access-c-XXXXXX";
    if (mkdtemp(temp_root) == NULL) {
        perror("mkdtemp");
        return 2;
    }

    graal_isolatethread_t* thread = NULL;
    int rc = graal_create_isolate(NULL, NULL, &thread);
    check(rc == 0 && thread != NULL, "create Graal isolate");
    if (rc != 0 || thread == NULL) {
        remove_tree(temp_root);
        return 2;
    }
    check(TPipe_init(thread, NULL) == TPIPE_OK, "initialize TPipe");
    check(TPipe_TPipeConfig_setConfigDir(thread, temp_root) == TPIPE_OK, "confine persistence to temporary test directory");
    check(TPipe_TPipeConfig_setInstanceID(thread, "context-access-c") == TPIPE_OK, "set isolated test instance id");

    const char* rights =
        "{\"creatableResources\":[{\"resource\":\"abi-context-resource-allowed\"}],"
        "\"writableResources\":[{\"resource\":\"abi-context-resource-allowed\"}],"
        "\"readableResources\":[{\"resource\":\"abi-context-resource-allowed\"}],"
        "\"enumerableResources\":[{\"resource\":\"abi-context-resource-allowed\"}],"
        "\"deletableResources\":[{\"resource\":\"abi-context-resource-allowed\"}],\"delegable\":true}";
    tpipe_handle_t scope = TPipe_ContextAccess_issueRootScopeJson(thread, "host-\xC3\xA9", rights, 1);
    check(scope != 0, "issue immutable strict ContextAccess scope via UTF-8 C strings");

    char scope_json[2048] = {0};
    int scope_size = (int)sizeof(scope_json);
    rc = TPipe_ContextAccess_getScopeJson(thread, scope, scope_json, &scope_size);
    if (rc == TPIPE_OK && scope_size > 0 && scope_size <= (int)sizeof(scope_json)) scope_json[scope_size - 1] = '\0';
    check(rc == TPIPE_OK && strstr(scope_json, "host-\xC3\xA9") != NULL, "round-trip UTF-8 principal in scope JSON");
    check(rc == TPIPE_OK && strstr(scope_json, "REQUIRE_ENROLLMENT") != NULL, "scope preserves strict enrollment mode");

    tpipe_handle_t scoped_pipeline = TPipe_Pipeline_create(thread);
    check(scoped_pipeline != 0, "create empty Pipeline for scoped execution routes");
    check(TPipe_Pipeline_executeScoped(thread, scoped_pipeline, scope) == TPIPE_OK,
          "execute Pipeline under the supplied ContextAccess scope");
    char scoped_pipeline_text[64] = {0};
    int scoped_pipeline_size = (int)sizeof(scoped_pipeline_text);
    rc = TPipe_Pipeline_executeTextScoped(
        thread, scoped_pipeline, scope, "scoped-text", scoped_pipeline_text, &scoped_pipeline_size);
    check(rc == TPIPE_OK && strcmp(scoped_pipeline_text, "scoped-text") == 0,
          "execute Pipeline text overload under the supplied scope");
    tpipe_handle_t scoped_pipeline_input = TPipe_Content_create(thread);
    check(scoped_pipeline_input != 0 &&
              TPipe_Content_setText(thread, scoped_pipeline_input, "scoped-content") == TPIPE_OK,
          "prepare content for scoped Pipeline execution");
    tpipe_handle_t scoped_pipeline_output = TPipe_Pipeline_executeContentScoped(
        thread, scoped_pipeline, scope, scoped_pipeline_input);
    check(scoped_pipeline_output != 0, "execute Pipeline multimodal overload under the supplied scope");
    if (scoped_pipeline_output != 0) TPipe_Content_release(thread, scoped_pipeline_output);
    if (scoped_pipeline_input != 0) TPipe_Content_release(thread, scoped_pipeline_input);
    check(TPipe_Pipeline_executeWithCompletionCallbackScoped(thread, scoped_pipeline, scope) == TPIPE_OK,
          "execute Pipeline with its string completion callback under the supplied scope");
    check(TPipe_Pipeline_executeWithPipelineCompletionCallbackScoped(
              thread, scoped_pipeline, scope) == TPIPE_OK,
          "preserve the no-callback pipeline-completion behavior on the scoped route");

    pipeline_text_callback_state_t text_callback_state = {0, 0, 0};
    tpipe_callback_token_t text_callback_token = TPipe_RegisterLambda(
        thread,
        TPIPE_CALLBACK_KIND_STREAMING_TEXT,
        (void (*)(void))record_pipeline_text_completion,
        &text_callback_state);
    check(text_callback_token != 0 && TPipe_Pipeline_setCompletionCallbackToken(
              thread, scoped_pipeline, text_callback_token) == TPIPE_OK,
          "register the C string-completion callback on the scoped Pipeline");
    check(TPipe_Pipeline_executeWithCompletionCallbackScoped(thread, scoped_pipeline, scope) == TPIPE_OK,
          "execute the scoped Pipeline and dispatch its C string-completion callback");
    check(text_callback_state.calls == 1 && text_callback_state.invalid_arguments == 0 &&
              text_callback_state.result_size == 0,
          "scoped Pipeline string callback receives the empty pipeline result exactly once");
    check(TPipe_Pipeline_setCompletionCallbackToken(thread, scoped_pipeline, 0) == TPIPE_OK,
          "clear the scoped Pipeline string-completion callback");
    check(TPipe_UnregisterLambda(thread, text_callback_token) == TPIPE_OK,
          "unregister the scoped Pipeline string-completion callback");

    pipeline_completion_callback_state_t content_callback_state = {0, 0, scoped_pipeline};
    tpipe_callback_token_t content_callback_token = TPipe_RegisterLambda(
        thread,
        TPIPE_CALLBACK_KIND_PIPELINE_COMPLETION,
        (void (*)(void))record_pipeline_content_completion,
        &content_callback_state);
    check(content_callback_token != 0 && TPipe_Pipeline_setPipelineCompletionCallbackToken(
              thread, scoped_pipeline, content_callback_token) == TPIPE_OK,
          "register the C content-completion callback on the scoped Pipeline");
    check(TPipe_Pipeline_executeWithPipelineCompletionCallbackScoped(
              thread, scoped_pipeline, scope) == TPIPE_OK,
          "execute the scoped Pipeline and dispatch its C content-completion callback");
    check(content_callback_state.calls == 1 && content_callback_state.invalid_arguments == 0,
          "scoped Pipeline content callback receives its pipeline and live content handles exactly once");
    check(TPipe_Pipeline_setPipelineCompletionCallbackToken(thread, scoped_pipeline, 0) == TPIPE_OK,
          "clear the scoped Pipeline content-completion callback");
    check(TPipe_UnregisterLambda(thread, content_callback_token) == TPIPE_OK,
          "unregister the scoped Pipeline content-completion callback");
    check(TPipe_Pipeline_release(thread, scoped_pipeline) == TPIPE_OK,
          "release scoped-execution Pipeline");

    resolver_state_t resolver_state = {0, 0};
    tpipe_callback_token_t resolver_token = TPipe_RegisterLambda(
        thread,
        TPIPE_CALLBACK_KIND_TWO_STRING_BOOL,
        (void (*)(void))resolve_resource_boundary,
        &resolver_state);
    const char* boundary_rights =
        "{\"readableResources\":[{\"boundary\":\"team-alpha\"}],\"delegable\":true}";
    tpipe_handle_t boundary_scope = TPipe_ContextAccess_issueRootScopeJson(
        thread, "boundary-host", boundary_rights, 1);
    const char* resource_rights =
        "{\"readableResources\":[{\"resource\":\"resource-inside\"},"
        "{\"resource\":\"resource-outside\"}]}";
    tpipe_handle_t resource_scope = TPipe_ContextAccess_attenuateScopeForResourcesJson(
        thread, boundary_scope, resource_rights, resolver_token);
    check(resolver_token != 0 && boundary_scope != 0 && resource_scope != 0,
          "attenuate a boundary-scoped capability through the registered host callback");
    check(resolver_state.calls == 2 && resolver_state.invalid_arguments == 0,
          "resolver receives both opaque UTF-8 resource and boundary identifiers");
    memset(scope_json, 0, sizeof(scope_json));
    scope_size = (int)sizeof(scope_json);
    rc = TPipe_ContextAccess_getScopeJson(thread, resource_scope, scope_json, &scope_size);
    if (rc == TPIPE_OK && scope_size > 0 && scope_size <= (int)sizeof(scope_json)) scope_json[scope_size - 1] = '\0';
    check(rc == TPIPE_OK && strstr(scope_json, "resource-inside") != NULL &&
          strstr(scope_json, "resource-outside") == NULL,
          "resource attenuation retains only resolver-confirmed containment");

    tpipe_callback_token_t wrong_kind_token = TPipe_RegisterLambda(
        thread,
        TPIPE_CALLBACK_KIND_BOOL_STRING,
        (void (*)(void))resolve_resource_boundary,
        &resolver_state);
    check(TPipe_ContextAccess_attenuateScopeForResourcesJson(
              thread, boundary_scope, resource_rights, wrong_kind_token) == 0,
          "reject a resolver callback registered with the wrong signature");
    check(TPipe_UnregisterLambda(thread, wrong_kind_token) == TPIPE_OK,
          "release rejected wrong-signature resolver callback");

    reentrant_unregister_state_t reentrant_state = {thread, 0, 0, 0};
    reentrant_state.token = TPipe_RegisterLambda(
        thread,
        TPIPE_CALLBACK_KIND_TWO_STRING_BOOL,
        (void (*)(void))attempt_reentrant_unregister,
        &reentrant_state);
    tpipe_handle_t reentrant_scope = TPipe_ContextAccess_attenuateScopeForResourcesJson(
        thread, boundary_scope, resource_rights, reentrant_state.token);
    check(reentrant_scope != 0 && reentrant_state.calls == 2 && reentrant_state.unregister_result == -2,
          "reject C callback self-unregister with -2 while preserving the live registration");
    check(TPipe_UnregisterLambda(thread, reentrant_state.token) == TPIPE_OK,
          "allow the host to unregister after the C callback returns");
    if (reentrant_scope != 0) {
        check(TPipe_ContextAccess_releaseScope(thread, reentrant_scope) == TPIPE_OK,
              "release scope produced by the reentrant-unregister callback");
    }

    check(TPipe_UnregisterLambda(thread, resolver_token) == TPIPE_OK,
          "release the one-shot resource resolver callback after attenuation");
    check(TPipe_ContextAccess_releaseScope(thread, resource_scope) == TPIPE_OK,
          "release resource-attenuated child scope");
    check(TPipe_ContextAccess_releaseScope(thread, boundary_scope) == TPIPE_OK,
          "release boundary parent scope");

    const char* narrowed_rights = "{\"readableResources\":[{\"resource\":\"not-granted\"}]}";
    tpipe_handle_t narrowed = TPipe_ContextAccess_attenuateScopeJson(thread, scope, narrowed_rights);
    check(narrowed != 0, "attenuate a scope without mutating its parent");

    const char* metadata =
        "{\"resourceKind\":\"CONTEXT_WINDOW\",\"resourceId\":\"abi-context-resource-allowed\",\"schemaVersion\":1}";
    const char* context_json = "{}";
    rc = TPipe_ContextBank_createContextWindowScopedJson(
        thread, scope, "abi-context-allowed", metadata, context_json, 0, 1);
    check(rc == TPIPE_OK, "create and enroll a ContextWindow through the scoped JVM API");
    rc = TPipe_ContextBank_emplaceSuspendModeScopedJson(
        thread, scope, "abi-context-allowed", context_json, 0, 1, 1);
    check(rc == TPIPE_OK, "update an enrolled ContextWindow through scoped WRITE authority");

    int output_size = 0;
    rc = TPipe_ContextBank_getContextFromBankScopedJson(
        thread, scope, "abi-context-allowed", 1, 1, NULL, &output_size);
    check(rc == TPIPE_OK && output_size > 1, "size-query an authorized scoped ContextWindow read");
    char context_out[2048] = {0};
    output_size = (int)sizeof(context_out);
    rc = TPipe_ContextBank_getContextFromBankScopedJson(
        thread, scope, "abi-context-allowed", 1, 1, context_out, &output_size);
    check(rc == TPIPE_OK && output_size > 1, "read an authorized ContextWindow via C ABI");

    const char* denied_rights = "{\"readableResources\":[]}";
    tpipe_handle_t denied_scope = TPipe_ContextAccess_issueRootScopeJson(thread, "denied", denied_rights, 1);
    output_size = (int)sizeof(context_out);
    rc = TPipe_ContextBank_getContextFromBankScopedJson(
        thread, denied_scope, "abi-context-allowed", 1, 1, context_out, &output_size);
    check(rc == TPIPE_ERR_ACCESS_DENIED, "deny a scoped read with a stable access-denied error code");
    check(strcmp(TPipe_errorString(thread, rc), "TPIPE_ERR_ACCESS_DENIED") == 0, "name the access-denied error code");

    char keys[1024] = {0};
    int keys_size = (int)sizeof(keys);
    rc = TPipe_ContextBank_getPageKeysScopedJson(thread, scope, 1, keys, &keys_size);
    if (rc == TPIPE_OK && keys_size > 0 && keys_size <= (int)sizeof(keys)) keys[keys_size - 1] = '\0';
    check(rc == TPIPE_OK && strstr(keys, "abi-context-allowed") != NULL, "enumerate an authorized page key");

    const char* metadata_only =
        "{\"resourceKind\":\"BANKED_CONTEXT\",\"resourceId\":\"abi-metadata-only\",\"schemaVersion\":1}";
    check(TPipe_ContextBank_registerResourceMetadataJson(thread, "metadata-only", metadata_only) == TPIPE_OK,
          "register trusted resource metadata through C ABI");
    char metadata_out[512] = {0};
    int metadata_size = (int)sizeof(metadata_out);
    rc = TPipe_ContextBank_getResourceMetadataJson(thread, "metadata-only", 2, metadata_out, &metadata_size);
    if (rc == TPIPE_OK && metadata_size > 0 && metadata_size <= (int)sizeof(metadata_out)) metadata_out[metadata_size - 1] = '\0';
    check(rc == TPIPE_OK && strstr(metadata_out, "abi-metadata-only") != NULL,
          "read trusted metadata without reading a protected payload");
    check(TPipe_ContextBank_deleteResourceMetadata(thread, "metadata-only", 2) == 1,
          "delete trusted resource metadata through C ABI");

    check(TPipe_ContextAccess_setUnscopedPolicy(thread, 1) == TPIPE_OK, "enable deny policy for unscoped ContextBank calls");
    check(TPipe_ContextAccess_getUnscopedPolicy(thread) == 1, "read back the process unscoped deny policy");
    output_size = (int)sizeof(context_out);
    rc = TPipe_ContextBank_getContextFromBankSuspendJson(
        thread, "abi-context-allowed", 1, 1, context_out, &output_size);
    check(rc == TPIPE_ERR_ACCESS_DENIED, "existing unscoped C entrypoint honors ContextAccess deny policy");
    output_size = 0;
    rc = TPipe_ContextBank_getBankedContextWindowJson(thread, NULL, &output_size);
    check(rc == TPIPE_ERR_ACCESS_DENIED, "legacy banked-context C read preserves the typed access-denied status");
    output_size = (int)sizeof(context_out);
    rc = TPipe_ContextBank_getContextFromBankJson(
        thread, "abi-context-allowed", 1, 1, context_out, &output_size);
    check(rc == TPIPE_ERR_ACCESS_DENIED, "legacy direct page read preserves the typed access-denied status");
    check(TPipe_ContextBank_swapBankSuspend(thread, "abi-context-allowed", 1) == TPIPE_ERR_ACCESS_DENIED,
          "legacy suspend-safe bank swap preserves the typed access-denied status");
    output_size = (int)sizeof(context_out);
    check(TPipe_ContextBank_getPagedTodoListSuspendJson(
              thread, "abi-context-allowed", 1, 1, context_out, &output_size) == TPIPE_ERR_ACCESS_DENIED,
          "legacy suspend-safe TodoList read preserves the typed access-denied status");
    output_size = (int)sizeof(context_out);
    check(TPipe_ContextBank_getPageKeysJsonWithSkipRemote(
              thread, 1, context_out, &output_size) == TPIPE_ERR_ACCESS_DENIED,
          "legacy explicit skipRemote enumeration preserves the typed access-denied status");
    output_size = 0;
    check(TPipe_ContextBank_getBankedContextWindowJsonWithCopy(
              thread, 1, NULL, &output_size) == TPIPE_ERR_ACCESS_DENIED,
          "legacy copy-selecting banked read preserves the typed access-denied status");
    check(TPipe_ContextBank_evictFromMemory(thread, "abi-context-allowed") == TPIPE_ERR_ACCESS_DENIED,
          "legacy page eviction preserves the typed access-denied status");
    check(TPipe_ContextBank_evictAllFromMemory(thread) == TPIPE_ERR_ACCESS_DENIED,
          "legacy bulk eviction preserves the typed access-denied status");
    check(TPipe_ContextBank_clearCache(thread) == TPIPE_ERR_ACCESS_DENIED,
          "legacy cache clearing preserves the typed access-denied status");

    const char* banked_metadata =
        "{\"resourceKind\":\"BANKED_CONTEXT\",\"resourceId\":\"abi-banked-resource\",\"schemaVersion\":1}";
    const char* banked_page_metadata =
        "{\"resourceKind\":\"CONTEXT_WINDOW\",\"resourceId\":\"abi-banked-page\",\"schemaVersion\":1}";
    check(TPipe_ContextBank_registerResourceMetadataJson(
              thread, "<banked-context>", banked_metadata) == TPIPE_OK,
          "enroll the banked ContextWindow resource through trusted metadata administration");
    const char* banked_rights =
        "{\"readableResources\":[{\"resource\":\"abi-banked-resource\"},"
        "{\"resource\":\"abi-banked-page\"}],"
        "\"writableResources\":[{\"resource\":\"abi-banked-resource\"}],"
        "\"creatableResources\":[{\"resource\":\"abi-banked-page\"}],"
        "\"deletableResources\":[{\"resource\":\"abi-banked-page\"}]}";
    tpipe_handle_t banked_scope = TPipe_ContextAccess_issueRootScopeJson(
        thread, "banked-host", banked_rights, 1);
    check(banked_scope != 0, "issue a scope with explicit BANKED_CONTEXT and page rights");
    check(TPipe_ContextBank_createContextWindowScopedJson(
              thread, banked_scope, "abi-banked-page", banked_page_metadata, "{}", 0, 1) == TPIPE_OK,
          "create a page used by the scoped bank-swap route");
    output_size = 0;
    rc = TPipe_ContextBank_getBankedContextScopedJson(thread, banked_scope, 1, NULL, &output_size);
    check(rc == TPIPE_OK && output_size > 1, "size-query the banked ContextWindow under READ authority");
    output_size = (int)sizeof(context_out);
    rc = TPipe_ContextBank_getBankedContextScopedJson(thread, banked_scope, 1, context_out, &output_size);
    check(rc == TPIPE_OK && output_size > 1, "read the banked ContextWindow under its scope");
    check(TPipe_ContextBank_getBankedContextScopedJson(thread, banked_scope, 0, NULL, &output_size) ==
              TPIPE_ERR_ACCESS_DENIED,
          "preserve the JVM's unsafe-reference denial for scoped bank reads");
    check(TPipe_ContextBank_updateBankedContextScopedJson(thread, banked_scope, "{}") == TPIPE_OK,
          "update the banked ContextWindow through the JVM suspend API and WRITE authority");
    check(TPipe_ContextBank_swapBankScoped(thread, banked_scope, "abi-banked-page", 1) == TPIPE_OK,
          "swap to an enrolled page through the scoped JVM suspend API");
    const char* no_banked_rights = "{}";
    tpipe_handle_t denied_banked_scope = TPipe_ContextAccess_issueRootScopeJson(
        thread, "denied-banked-host", no_banked_rights, 1);
    output_size = 0;
    check(TPipe_ContextBank_getBankedContextScopedJson(
              thread, denied_banked_scope, 1, NULL, &output_size) == TPIPE_ERR_ACCESS_DENIED,
          "deny a banked-context scoped read without READ authority");
    check(TPipe_ContextBank_updateBankedContextScopedJson(
              thread, denied_banked_scope, "{}") == TPIPE_ERR_ACCESS_DENIED,
          "deny a banked-context scoped update without WRITE authority");
    check(TPipe_ContextBank_swapBankScoped(
              thread, denied_banked_scope, "abi-banked-page", 1) == TPIPE_ERR_ACCESS_DENIED,
          "deny a bank swap without BANKED_CONTEXT WRITE authority");
    check(TPipe_ContextBank_deleteContextWindowScoped(
              thread, banked_scope, "abi-banked-page", 1) == 1,
          "delete the scoped bank-swap page");
    check(TPipe_ContextBank_deleteResourceMetadata(
              thread, "abi-banked-page", 0) == 0,
          "confirm page deletion already removed its metadata sidecar");
    check(TPipe_ContextBank_deleteResourceMetadata(
              thread, "<banked-context>", 2) == 1,
          "remove trusted banked-context metadata");
    check(TPipe_ContextAccess_releaseScope(thread, denied_banked_scope) == TPIPE_OK,
          "release denied banked-context scope");
    check(TPipe_ContextAccess_releaseScope(thread, banked_scope) == TPIPE_OK,
          "release banked-context scope");

    const char* todo_metadata =
        "{\"resourceKind\":\"TODO_LIST\",\"resourceId\":\"abi-todo-resource\",\"schemaVersion\":1}";
    const char* todo_rights =
        "{\"creatableResources\":[{\"resource\":\"abi-todo-resource\"}],"
        "\"writableResources\":[{\"resource\":\"abi-todo-resource\"}],"
        "\"readableResources\":[{\"resource\":\"abi-todo-resource\"}],"
        "\"enumerableResources\":[{\"resource\":\"abi-todo-resource\"}],"
        "\"deletableResources\":[{\"resource\":\"abi-todo-resource\"}]}";
    check(TPipe_ContextAccess_setUnscopedPolicy(thread, 0) == TPIPE_OK, "restore legacy policy before typed TodoList creation");
    tpipe_handle_t todo_scope = TPipe_ContextAccess_issueRootScopeJson(thread, "todo-host", todo_rights, 1);
    rc = TPipe_ContextBank_createTodoListScopedJson(thread, todo_scope, "abi-todo", todo_metadata, "{}", 0, 1);
    check(rc == TPIPE_OK, "create and enroll a TodoList through the scoped JVM API");
    rc = TPipe_ContextBank_emplaceTodoListSuspendScopedJson(
        thread, todo_scope, "abi-todo", "{}", 0, 1, 0, 1);
    check(rc == TPIPE_OK, "update an enrolled TodoList through scoped WRITE authority");
    output_size = (int)sizeof(context_out);
    rc = TPipe_ContextBank_getPagedTodoListScopedJson(thread, todo_scope, "abi-todo", 1, 1, context_out, &output_size);
    check(rc == TPIPE_OK, "read a TodoList through its scoped C entrypoint");
    keys_size = (int)sizeof(keys);
    rc = TPipe_ContextBank_getTodoListKeysScopedJson(thread, todo_scope, 1, keys, &keys_size);
    if (rc == TPIPE_OK && keys_size > 0 && keys_size <= (int)sizeof(keys)) keys[keys_size - 1] = '\0';
    check(rc == TPIPE_OK && strstr(keys, "abi-todo") != NULL, "enumerate an authorized TodoList key");
    check(TPipe_ContextBank_deleteTodoListScoped(thread, todo_scope, "abi-todo", 1) == 1, "delete TodoList with scoped DELETE authority");

    check(TPipe_ContextBank_deleteContextWindowScoped(thread, scope, "abi-context-allowed", 1) == 1,
          "delete ContextWindow with scoped DELETE authority");
    check(TPipe_ContextAccess_releaseScope(thread, todo_scope) == TPIPE_OK, "release TodoList scope handle");
    check(TPipe_ContextAccess_releaseScope(thread, denied_scope) == TPIPE_OK, "release denied scope handle");
    check(TPipe_ContextAccess_releaseScope(thread, narrowed) == TPIPE_OK, "release attenuated scope handle");
    check(TPipe_ContextAccess_releaseScope(thread, scope) == TPIPE_OK, "release root scope handle");

    finish(thread);
    remove_tree(temp_root);
    printf("ContextAccess C ABI checks: %d passed, %d failed\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
