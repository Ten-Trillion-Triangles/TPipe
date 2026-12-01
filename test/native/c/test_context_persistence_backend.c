#define _POSIX_C_SOURCE 200809L
#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static int checks;
static int failures;
static int fail_next;
static int operation_hits[8];
static int optional_operation_hits[12];
static int saw_context_value;
static int saw_todo_value;

typedef struct {
    graal_isolatethread_t* thread;
    char query_output[2048];
    char trigger_output[2048];
    int query_status;
    int trigger_status;
} introspection_scope_state_t;

static const char* operation_names[] = {
    "getContextWindow",
    "putContextWindow",
    "deleteContextWindow",
    "listContextWindowKeys",
    "getTodoList",
    "putTodoList",
    "deleteTodoList",
    "listTodoListKeys",
};

static const char* optional_operation_names[] = {
    "getResourceMetadata",
    "putResourceMetadata",
    "deleteResourceMetadata",
    "resourceExists",
    "queryLorebook",
    "simulateLorebookTrigger",
    "getLockKeys",
    "isKeyLocked",
    "isPageLocked",
    "addLock",
    "removeLock",
    "updateLockState",
};

static void check(int condition, const char* description) {
    checks += 1;
    if (condition) printf("PASS: %s\n", description);
    else {
        printf("FAIL: %s\n", description);
        failures += 1;
    }
}

static char* copy_response(const char* response) {
    size_t size = strlen(response) + 1;
    char* result = (char*)malloc(size);
    if (result != NULL) memcpy(result, response, size);
    return result;
}

static int32_t wrong_kind_callback(uint64_t user_data, const char* request, size_t request_length) {
    (void)user_data;
    (void)request;
    (void)request_length;
    return 1;
}

static int request_has_operation(const char* request, const char* operation) {
    char marker[96];
    int size = snprintf(marker, sizeof(marker), "\"operation\":\"%s\"", operation);
    return size > 0 && (size_t)size < sizeof(marker) && strstr(request, marker) != NULL;
}

static char* persistence_callback(uint64_t user_data, const char* request, size_t request_length) {
    (void)user_data;
    (void)request_length;
    if (request == NULL) return NULL;
    if (fail_next) {
        fail_next = 0;
        return copy_response("{\"ok\":false,\"error\":\"host storage unavailable\"}");
    }

    for (int i = 0; i < 8; ++i) {
        if (!request_has_operation(request, operation_names[i])) continue;
        operation_hits[i] += 1;
        if (i == 1) saw_context_value = strstr(request, "from-caller") != NULL;
        if (i == 5) saw_todo_value = strstr(request, "C-owned todo") != NULL;
        switch (i) {
            case 0:
                return copy_response("{\"ok\":true,\"result\":{\"contextElements\":[\"from-c\"],\"version\":23}}");
            case 1:
            case 5:
                return copy_response("{\"ok\":true,\"result\":null}");
            case 2:
            case 6:
                return copy_response("{\"ok\":true,\"result\":true}");
            case 3:
                return copy_response("{\"ok\":true,\"result\":[\"remote-window-key\"]}");
            case 4:
                return copy_response("{\"ok\":true,\"result\":{\"tasks\":{\"tasks\":[{\"taskNumber\":7,\"task\":\"from-c\",\"completionRequirements\":\"\",\"isComplete\":false}]},\"version\":5}}");
            case 7:
                return copy_response("{\"ok\":true,\"result\":[\"remote-todo-key\"]}");
            default:
                break;
        }
    }
    for (int i = 0; i < 12; ++i) {
        if (!request_has_operation(request, optional_operation_names[i])) continue;
        optional_operation_hits[i] += 1;
        switch (i) {
            case 0:
                if (strstr(request, "\"key\":\"abi-remote-create\"") != NULL) {
                    return copy_response("{\"ok\":true,\"result\":null}");
                }
                if (strstr(request, "\"kind\":\"CONTEXT_WINDOW\"") != NULL) {
                    return copy_response("{\"ok\":true,\"result\":{\"resourceKind\":\"CONTEXT_WINDOW\",\"resourceId\":\"metadata-from-c\",\"boundaryId\":null,\"schemaVersion\":1}}");
                }
                return copy_response("{\"ok\":true,\"result\":{\"resourceKind\":\"TODO_LIST\",\"resourceId\":\"metadata-from-c\",\"boundaryId\":null,\"schemaVersion\":1}}");
            case 1:
            case 9:
                return copy_response("{\"ok\":true,\"result\":null}");
            case 2:
            case 7:
                return copy_response("{\"ok\":true,\"result\":true}");
            case 3:
            case 8:
            case 10:
                return copy_response("{\"ok\":true,\"result\":false}");
            case 4:
                return copy_response("{\"ok\":true,\"result\":[]}");
            case 5:
                return copy_response("{\"ok\":true,\"result\":[\"simulated-key\"]}");
            case 6:
                return copy_response("{\"ok\":true,\"result\":[\"remote-lock\"]}");
            case 11:
                return copy_response("{\"ok\":true,\"result\":true}");
            default:
                break;
        }
    }
    return copy_response("{\"ok\":false,\"error\":\"unknown persistence operation\"}");
}

static char* backend_id(graal_isolatethread_t* thread, char* output, int capacity) {
    int size = 0;
    if (TPipe_ContextPersistenceRegistry_getBackendIdJson(thread, NULL, &size) != TPIPE_OK ||
        size <= 0 || size > capacity) return NULL;
    size = capacity;
    if (TPipe_ContextPersistenceRegistry_getBackendIdJson(thread, output, &size) != TPIPE_OK ||
        size <= 0 || size > capacity) return NULL;
    output[size - 1] = '\0';
    return output;
}

static void query_optional_backend_inside_scope(uint64_t user_data) {
    introspection_scope_state_t* state = (introspection_scope_state_t*)(uintptr_t)user_data;
    const char* query_json =
        "{\"pageKey\":\"abi-context-window\",\"query\":\"none\",\"minWeight\":2,\"requiredKeys\":[],\"aliasKeys\":[],\"extractRegex\":\"\"}";
    const char* trigger_json = "{\"pageKey\":\"abi-context-window\",\"text\":\"trigger\"}";
    int query_size = (int)sizeof(state->query_output);
    int trigger_size = (int)sizeof(state->trigger_output);
    state->query_status = TPipe_MemoryIntrospectionTools_queryLorebookJson(
        state->thread, query_json, state->query_output, &query_size);
    state->trigger_status = TPipe_MemoryIntrospectionTools_simulateLorebookTriggerJson(
        state->thread, trigger_json, state->trigger_output, &trigger_size);
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) return 1;

    check(TPipe_init(thread, NULL) == TPIPE_OK, "initialize TPipe");
    char id_output[128] = {0};
    check(backend_id(thread, id_output, (int)sizeof(id_output)) != NULL &&
              strcmp(id_output, "null") == 0,
          "unset backend id is JSON null");

    check(TPipe_ContextPersistenceRegistry_setBackendCallback(thread, UINT64_C(999999), "invalid") == -5,
          "reject an unregistered callback token");
    tpipe_callback_token_t wrong_kind_token = TPipe_RegisterLambda(
        thread, TPIPE_CALLBACK_KIND_BOOL_STRING, (void (*)(void))wrong_kind_callback, NULL);
    check(wrong_kind_token != 0 &&
              TPipe_ContextPersistenceRegistry_setBackendCallback(thread, wrong_kind_token, "wrong-kind") == -5,
          "reject a callback token with a non-string result kind");
    check(TPipe_UnregisterLambda(thread, wrong_kind_token) == TPIPE_OK,
          "release a rejected callback registration");
    tpipe_callback_token_t token = TPipe_RegisterLambda(
        thread, TPIPE_CALLBACK_KIND_STRING_STRING, (void (*)(void))persistence_callback, NULL);
    check(token != 0, "register the host persistence callback");
    check(TPipe_ContextPersistenceRegistry_setBackendCallback(thread, token, "c-memory") == TPIPE_OK,
          "install C-backed process persistence");
    int id_required = 0;
    check(TPipe_ContextPersistenceRegistry_getBackendIdJson(thread, NULL, &id_required) == TPIPE_OK &&
              id_required == (int)strlen("\"c-memory\"") + 1,
          "backend id size query reports UTF-8 bytes including the terminator");
    char short_id[4] = {0};
    int short_id_capacity = (int)sizeof(short_id);
    check(TPipe_ContextPersistenceRegistry_getBackendIdJson(thread, short_id, &short_id_capacity) ==
              TPIPE_ERR_BUFFER_TOO_SMALL && short_id_capacity == id_required,
          "backend id output reports required capacity without truncation");
    memset(id_output, 0, sizeof(id_output));
    check(backend_id(thread, id_output, (int)sizeof(id_output)) != NULL &&
              strcmp(id_output, "\"c-memory\"") == 0,
          "read the active backend id as JSON");

    const char* context_key = "abi-context-window";
    check(TPipe_ContextBank_setStorageMode(thread, context_key, 4) == TPIPE_OK,
          "select remote storage for a ContextWindow");
    char output[2048] = {0};
    const char* query_json = "{\"pageKey\":\"abi-context-window\",\"query\":\"none\"}";
    int output_size = (int)sizeof(output);
    int status = TPipe_MemoryIntrospectionTools_queryLorebookJson(
        thread, query_json, output, &output_size);
    check(status == TPIPE_OK && strcmp(output, "[]") == 0 && optional_operation_hits[4] == 0,
          "base-only C persistence registration does not advertise optional query support");

    memset(output, 0, sizeof(output));
    output_size = (int)sizeof(output);
    status = TPipe_ContextBank_getContextFromBankSuspendJson(
        thread, context_key, 0, 0, output, &output_size);
    check(status == TPIPE_OK && strstr(output, "from-c") != NULL,
          "ContextBank reads ContextWindow data through the C backend");

    check(TPipe_ContextBank_emplaceSuspendModeJson(
              thread, "abi-context-write", "{\"contextElements\":[\"from-caller\"]}", 4, 0, 0) == TPIPE_OK &&
              operation_hits[1] > 0 && saw_context_value,
          "ContextBank writes serialized ContextWindow data through the C backend");
    check(TPipe_ContextBank_setStorageMode(thread, "abi-context-delete", 4) == TPIPE_OK,
          "select remote storage for ContextWindow deletion");
    check(TPipe_ContextBank_deletePersistingBankKeySuspend(thread, "abi-context-delete", 0) == 1 &&
              operation_hits[2] > 0,
          "ContextBank preserves remote ContextWindow delete results");

    output_size = (int)sizeof(output);
    status = TPipe_ContextBank_getPageKeysJsonWithSkipRemote(thread, 0, output, &output_size);
    check(status == TPIPE_OK && strstr(output, "remote-window-key") != NULL && operation_hits[3] > 0,
          "ContextBank enumerates backend ContextWindow keys");

    const char* todo_key = "abi-todo-list";
    check(TPipe_ContextBank_setStorageMode(thread, todo_key, 4) == TPIPE_OK,
          "select remote storage for a TodoList");
    memset(output, 0, sizeof(output));
    output_size = (int)sizeof(output);
    status = TPipe_ContextBank_getPagedTodoListSuspendJson(thread, todo_key, 0, 0, output, &output_size);
    check(status == TPIPE_OK && strstr(output, "from-c") != NULL && operation_hits[4] > 0,
          "ContextBank reads TodoList data through the C backend");

    check(TPipe_ContextBank_emplaceTodoListSuspendJson(
              thread, todo_key,
              "{\"tasks\":{\"tasks\":[{\"taskNumber\":8,\"task\":\"C-owned todo\",\"completionRequirements\":\"\",\"isComplete\":false}]}}",
              4, 0, 0, 0) == TPIPE_OK && operation_hits[5] > 0 && saw_todo_value,
          "ContextBank writes serialized TodoList data through the C backend");
    check(TPipe_ContextBank_deleteTodoList(thread, todo_key, 0) == 1 && operation_hits[6] > 0,
          "ContextBank preserves remote TodoList delete results");
    output_size = (int)sizeof(output);
    status = TPipe_ContextBank_getTodoListKeysJsonWithSkipRemote(thread, 0, output, &output_size);
    check(status == TPIPE_OK && strstr(output, "remote-todo-key") != NULL && operation_hits[7] > 0,
          "ContextBank enumerates backend TodoList keys");

    check(TPipe_ContextBank_setStorageMode(thread, "abi-context-failure", 4) == TPIPE_OK,
          "select remote storage for backend error propagation");
    fail_next = 1;
    output_size = (int)sizeof(output);
    status = TPipe_ContextBank_getContextFromBankSuspendJson(
        thread, "abi-context-failure", 0, 0, output, &output_size);
    const char* last_error = TPipe_getLastError(thread);
    check(status != TPIPE_OK && last_error != NULL && strstr(last_error, "host storage unavailable") != NULL,
          "backend failures throw through TPipe instead of becoming missing data");

    check(TPipe_ContextPersistenceRegistry_clearBackend(thread) == TPIPE_OK,
          "clear the base-only process persistence backend");
    check(TPipe_ContextPersistenceRegistry_setBackendCallbackWithCapabilities(
              thread, token, "c-memory-optional", 8) == -3,
          "reject unknown optional persistence capability bits");
    check(TPipe_ContextPersistenceRegistry_setBackendCallbackWithCapabilities(
              thread, token, "c-memory-optional", TPIPE_CONTEXT_PERSISTENCE_CAPABILITY_ALL) == TPIPE_OK,
          "register selected optional persistence capabilities");

    const char* remote_create_key = "abi-remote-create";
    check(TPipe_ContextBank_setStorageMode(thread, remote_create_key, 4) == TPIPE_OK,
          "select remote storage for scoped metadata capability checks");
    const char* create_rights =
        "{\"creatableResources\":[{\"resource\":\"remote-create-resource\"}],\"delegable\":true}";
    tpipe_handle_t create_scope = TPipe_ContextAccess_issueRootScopeJson(thread, "native-host", create_rights, 1);
    const char* create_metadata =
        "{\"resourceKind\":\"CONTEXT_WINDOW\",\"resourceId\":\"remote-create-resource\",\"schemaVersion\":1}";
    check(create_scope != 0 && TPipe_ContextBank_createContextWindowScopedJson(
              thread, create_scope, remote_create_key, create_metadata, "{}", 4, 0) == TPIPE_OK &&
              optional_operation_hits[0] > 0 && optional_operation_hits[1] > 0 &&
              optional_operation_hits[3] > 0 && operation_hits[1] > 0,
          "scoped C creation uses metadata lookup, tri-state existence, metadata write, and base storage callbacks");
    if (create_scope != 0) TPipe_ContextAccess_releaseScope(thread, create_scope);

    check(TPipe_ContextBank_setStorageMode(thread, "abi-meta-read", 4) == TPIPE_OK,
          "select remote storage for metadata query callbacks");
    memset(output, 0, sizeof(output));
    output_size = (int)sizeof(output);
    status = TPipe_ContextBank_getResourceMetadataJson(thread, "abi-meta-read", 1, output, &output_size);
    check(status == TPIPE_OK && strstr(output, "metadata-from-c") != NULL && optional_operation_hits[0] > 1,
          "ContextBank reads typed resource metadata through the optional C capability");
    check(TPipe_ContextBank_deleteResourceMetadata(thread, "abi-meta-read", 1) == 1 &&
              optional_operation_hits[2] > 0,
          "ContextBank preserves metadata deletion results from the optional C capability");

    const char* optional_query_json =
        "{\"pageKey\":\"abi-context-window\",\"query\":\"none\",\"minWeight\":2,\"requiredKeys\":[],\"aliasKeys\":[],\"extractRegex\":\"\"}";
    memset(output, 0, sizeof(output));
    output_size = (int)sizeof(output);
    status = TPipe_MemoryIntrospectionTools_queryLorebookJson(
        thread, optional_query_json, output, &output_size);
    check(status == TPIPE_OK && strcmp(output, "[]") == 0 && optional_operation_hits[4] == 0,
          "memory-introspection query preserves its default deny-without-leash behavior");
    const char* trigger_json = "{\"pageKey\":\"abi-context-window\",\"text\":\"trigger\"}";
    memset(output, 0, sizeof(output));
    output_size = (int)sizeof(output);
    status = TPipe_MemoryIntrospectionTools_simulateLorebookTriggerJson(
        thread, trigger_json, output, &output_size);
    check(status == TPIPE_OK && strcmp(output, "[]") == 0 && optional_operation_hits[5] == 0,
          "memory-introspection trigger preserves its default deny-without-leash behavior");

    tpipe_handle_t introspection_config = TPipe_MemoryIntrospectionConfig_create(thread);
    check(introspection_config != 0 &&
              TPipe_MemoryIntrospectionConfig_addPageKey(thread, introspection_config, "abi-context-window") == TPIPE_OK &&
              TPipe_MemoryIntrospectionConfig_setAllowRead(thread, introspection_config, 1) == TPIPE_OK,
          "configure a narrow memory-introspection read leash for optional query callbacks");
    introspection_scope_state_t introspection_scope = {0};
    introspection_scope.thread = thread;
    tpipe_callback_token_t introspection_token = TPipe_RegisterLambda(
        thread, TPIPE_CALLBACK_KIND_STREAMING_COMPLETE,
        (void (*)(void))query_optional_backend_inside_scope, &introspection_scope);
    check(introspection_token != 0 && TPipe_MemoryIntrospection_withCoroutineScope(
              thread, introspection_config, introspection_token) == TPIPE_OK &&
              introspection_scope.query_status == TPIPE_OK && strcmp(introspection_scope.query_output, "[]") == 0 &&
              optional_operation_hits[4] > 0,
          "Lorebook query routes through the opt-in C query capability inside its coroutine leash");
    check(introspection_scope.trigger_status == TPIPE_OK &&
              strstr(introspection_scope.trigger_output, "simulated-key") != NULL && optional_operation_hits[5] > 0,
          "Lorebook trigger simulation routes through the opt-in C query capability");
    check(TPipe_UnregisterLambda(thread, introspection_token) == TPIPE_OK &&
              TPipe_MemoryIntrospectionConfig_release(thread, introspection_config) == TPIPE_OK,
          "release the temporary memory-introspection callback and config");

    check(TPipe_ContextLock_enableRemoteLocking(thread, 1) == TPIPE_OK,
          "enable remote lock routing for the optional C capability");
    check(TPipe_ContextBank_setStorageMode(thread, "remote-key", 4) == TPIPE_OK,
          "mark the key-lock query as remotely stored");
    check(TPipe_TPipeConfig_setUseRemoteMemoryGlobally(thread, 1) == TPIPE_OK &&
              TPipe_ContextLock_isKeyLockedSuspend(thread, "remote-key", 0) == 1 && optional_operation_hits[7] > 0,
          "remote key-lock state is returned without local coercion");
    check(TPipe_TPipeConfig_setUseRemoteMemoryGlobally(thread, 0) == TPIPE_OK,
          "restore the process remote-memory routing default after the key-lock test");
    check(TPipe_ContextLock_isPageLockedSuspend(thread, "abi-context-window", 0) == 0 && optional_operation_hits[8] > 0,
          "remote page-lock state is returned without local coercion");
    check(TPipe_ContextLock_addLockSuspend(thread, "abi-context-window", "abi-context-window", 1, 1, 0, 0) == TPIPE_OK &&
              optional_operation_hits[9] > 0,
          "remote lock creation sends the original LockRequest fields");
    check(TPipe_ContextLock_setKeyBundleStateSuspend(thread, "abi-context-window", 0, 0) == TPIPE_OK &&
              optional_operation_hits[11] > 0,
          "remote lock-state updates preserve the backend result");
    check(TPipe_ContextLock_removeLockSuspend(thread, "abi-context-window", 0) == TPIPE_OK &&
              optional_operation_hits[10] > 0,
          "remote lock removal preserves the backend result");
    memset(output, 0, sizeof(output));
    output_size = (int)sizeof(output);
    status = TPipe_ContextLock_getLockKeysSuspendJson(thread, 0, output, &output_size);
    check(status == TPIPE_OK && strstr(output, "remote-lock") != NULL && optional_operation_hits[6] > 0,
          "remote lock-key enumeration returns the host set");

    check(TPipe_ContextPersistenceRegistry_clearBackend(thread) == TPIPE_OK,
          "clear the optional-capability process persistence backend");
    memset(id_output, 0, sizeof(id_output));
    check(backend_id(thread, id_output, (int)sizeof(id_output)) != NULL && strcmp(id_output, "null") == 0,
          "cleared backend is reported as JSON null");
    check(TPipe_UnregisterLambda(thread, token) == TPIPE_OK,
          "C host can release its callback after clearing the backend");

    token = TPipe_RegisterLambda(
        thread, TPIPE_CALLBACK_KIND_STRING_STRING, (void (*)(void))persistence_callback, NULL);
    check(token != 0 &&
              TPipe_ContextPersistenceRegistry_setBackendCallback(thread, token, "shutdown-owned") == TPIPE_OK,
          "install a backend for shutdown cleanup verification");
    check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
    memset(id_output, 0, sizeof(id_output));
    check(backend_id(thread, id_output, (int)sizeof(id_output)) != NULL && strcmp(id_output, "null") == 0,
          "shutdown clears only the native callback backend before callback tokens");
    check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    check(graal_tear_down_isolate(thread) == 0, "tear down isolate");

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
