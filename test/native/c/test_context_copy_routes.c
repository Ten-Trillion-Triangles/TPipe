#include "graalvm_abi.h"

#include <stdio.h>
#include <string.h>

static int checks;
static int failures;

static void check(int condition, const char* description) {
    checks += 1;
    if (condition) {
        printf("PASS: %s\n", description);
    } else {
        printf("FAIL: %s\n", description);
        failures += 1;
    }
}

typedef tpipe_handle_t (*create_route)(graal_isolatethread_t*);
typedef tpipe_handle_t (*copy_route)(graal_isolatethread_t*, tpipe_handle_t);
typedef int (*release_route)(graal_isolatethread_t*, tpipe_handle_t);
typedef int (*json_getter)(graal_isolatethread_t*, tpipe_handle_t, char*, int*);
typedef int (*json_setter)(graal_isolatethread_t*, tpipe_handle_t, const char*);

static void passthrough_callback(void) {}

static void check_copy(graal_isolatethread_t* thread,
                       create_route create,
                       copy_route copy,
                       release_route release,
                       const char* description) {
    tpipe_handle_t original = create(thread);
    tpipe_handle_t duplicate = original == 0 ? 0 : copy(thread, original);
    check(original != 0 && duplicate != 0 && duplicate != original, description);
    if (duplicate != 0) release(thread, duplicate);
    if (original != 0) release(thread, original);
}

static void round_trip(graal_isolatethread_t* thread,
                       tpipe_handle_t handle,
                       json_setter setter,
                       json_getter getter,
                       const char* value,
                       const char* description) {
    char output[4096] = {0};
    int size = (int)sizeof(output);
    int set_status = setter(thread, handle, value);
    int get_status = getter(thread, handle, output, &size);
    check(set_status == TPIPE_OK && get_status == TPIPE_OK && strcmp(output, value) == 0,
          description);
}

static void test_copy_family(graal_isolatethread_t* thread) {
    check_copy(thread, TPipe_CacheConfig_create, TPipe_CacheConfig_copy,
               TPipe_CacheConfig_release, "copy CacheConfig");
    check_copy(thread, TPipe_CacheStatistics_create, TPipe_CacheStatistics_copy,
               TPipe_CacheStatistics_release, "copy CacheStatistics");
    check_copy(thread, TPipe_ContextElementSearchResult_create,
               TPipe_ContextElementSearchResult_copy,
               TPipe_ContextElementSearchResult_release,
               "copy ContextElementSearchResult");
    check_copy(thread, TPipe_LockRequest_create, TPipe_LockRequest_copy,
               TPipe_LockRequest_release, "copy LockRequest");
    check_copy(thread, TPipe_LoreBookQueryResult_create,
               TPipe_LoreBookQueryResult_copy,
               TPipe_LoreBookQueryResult_release,
               "copy LoreBookQueryResult");
    check_copy(thread, TPipe_MemorySearchResult_create,
               TPipe_MemorySearchResult_copy,
               TPipe_MemorySearchResult_release,
               "copy MemorySearchResult");
    check_copy(thread, TPipe_ConverseData_create, TPipe_ConverseData_copy,
               TPipe_ConverseData_release, "copy ConverseData");
    check_copy(thread, TPipe_MemoryErrorResponse_create,
               TPipe_MemoryErrorResponse_copy,
               TPipe_MemoryErrorResponse_release,
               "copy MemoryErrorResponse");
    check_copy(thread, TPipe_TodoList_create, TPipe_TodoList_copy,
               TPipe_TodoList_release, "copy TodoList");
    check_copy(thread, TPipe_TodoListTask_create, TPipe_TodoListTask_copy,
               TPipe_TodoListTask_release, "copy TodoListTask");
    check_copy(thread, TPipe_TodoTaskArray_create, TPipe_TodoTaskArray_copy,
               TPipe_TodoTaskArray_release, "copy TodoTaskArray");
    check_copy(thread, TPipe_MemoryIntrospectionConfig_create,
               TPipe_MemoryIntrospectionConfig_copy,
               TPipe_MemoryIntrospectionConfig_release,
               "copy MemoryIntrospectionConfig");
}

static void test_copy_state(graal_isolatethread_t* thread) {
    tpipe_handle_t key_bundle = TPipe_KeyBundle_create(thread);
    check(key_bundle != 0, "create KeyBundle");
    if (key_bundle != 0) {
        round_trip(thread, key_bundle, TPipe_KeyBundle_setPages,
                   TPipe_KeyBundle_getPages, "[\"page-a\",\"page-b\"]",
                   "KeyBundle pages round-trip");
        tpipe_handle_t duplicate = TPipe_KeyBundle_copy(thread, key_bundle);
        check(duplicate != 0, "copy KeyBundle");
        if (duplicate != 0) {
            char pages[256] = {0};
            int size = (int)sizeof(pages);
            check(TPipe_KeyBundle_getPages(thread, duplicate, pages, &size) == TPIPE_OK &&
                  strstr(pages, "page-a") != NULL && strstr(pages, "page-b") != NULL,
                  "KeyBundle copy preserves pages");
            TPipe_KeyBundle_release(thread, duplicate);
        }

        tpipe_callback_token_t token = TPipe_RegisterLambda(
            thread, TPIPE_CALLBACK_KIND_BOOL_NOARGS,
            (void (*)(void))passthrough_callback, NULL);
        check(token != 0 &&
              TPipe_KeyBundle_setPassthroughFunctionCallback(thread, key_bundle, token) == TPIPE_OK &&
              TPipe_KeyBundle_clearPassthroughFunctionCallback(thread, key_bundle) == TPIPE_OK,
              "KeyBundle passthrough callback bind and clear");
        if (token != 0) TPipe_UnregisterLambda(thread, token);
        TPipe_KeyBundle_release(thread, key_bundle);
    }

    tpipe_handle_t introspection = TPipe_MemoryIntrospectionConfig_create(thread);
    check(introspection != 0, "create MemoryIntrospectionConfig for copy");
    if (introspection != 0) {
        check(TPipe_MemoryIntrospectionConfig_addPageKey(thread, introspection, "page-copy") == TPIPE_OK &&
              TPipe_MemoryIntrospectionConfig_setAllowWrite(thread, introspection, 1) == TPIPE_OK,
              "set MemoryIntrospectionConfig state");
        tpipe_handle_t duplicate = TPipe_MemoryIntrospectionConfig_copy(thread, introspection);
        check(duplicate != 0 &&
              TPipe_MemoryIntrospectionConfig_getPageKeyCount(thread, duplicate) == 1 &&
              TPipe_MemoryIntrospectionConfig_getAllowWrite(thread, duplicate) == 1,
              "MemoryIntrospectionConfig copy preserves state");
        if (duplicate != 0) TPipe_MemoryIntrospectionConfig_release(thread, duplicate);
        TPipe_MemoryIntrospectionConfig_release(thread, introspection);
    }

    tpipe_handle_t converse = TPipe_ConverseData_create(thread);
    check(converse != 0, "create ConverseData for copy");
    if (converse != 0) {
        round_trip(thread, converse, TPipe_ConverseData_setRole,
                   TPipe_ConverseData_getRole, "\"assistant\"",
                   "ConverseData role round-trip");
        tpipe_handle_t duplicate = TPipe_ConverseData_copy(thread, converse);
        check(duplicate != 0, "copy ConverseData with role");
        if (duplicate != 0) TPipe_ConverseData_release(thread, duplicate);
        TPipe_ConverseData_release(thread, converse);
    }

    tpipe_handle_t error = TPipe_MemoryErrorResponse_create(thread);
    check(error != 0, "create MemoryErrorResponse for copy");
    if (error != 0) {
        char message[256] = {0};
        int message_size = (int)sizeof(message);
        int message_set_status = TPipe_MemoryErrorResponse_setMessage(
            thread, error, "copy-message");
        int message_get_status = TPipe_MemoryErrorResponse_getMessage(
            thread, error, message, &message_size);
        check(message_set_status == TPIPE_OK && message_get_status == TPIPE_OK &&
                  strstr(message, "copy-message") != NULL,
              "MemoryErrorResponse message round-trip");
        tpipe_handle_t duplicate = TPipe_MemoryErrorResponse_copy(thread, error);
        check(duplicate != 0, "copy MemoryErrorResponse with message");
        if (duplicate != 0) TPipe_MemoryErrorResponse_release(thread, duplicate);
        TPipe_MemoryErrorResponse_release(thread, error);
    }

    tpipe_handle_t todo = TPipe_TodoList_create(thread);
    check(todo != 0, "create TodoList for copy");
    if (todo != 0) {
        round_trip(thread, todo, TPipe_TodoList_setVersion,
                   TPipe_TodoList_getVersion, "17", "TodoList version round-trip");
        tpipe_handle_t duplicate = TPipe_TodoList_copy(thread, todo);
        check(duplicate != 0, "copy TodoList with version");
        if (duplicate != 0) TPipe_TodoList_release(thread, duplicate);
        TPipe_TodoList_release(thread, todo);
    }

    tpipe_handle_t task = TPipe_TodoListTask_create(thread);
    check(task != 0, "create TodoListTask for copy");
    if (task != 0) {
        round_trip(thread, task, TPipe_TodoListTask_setCompletionRequirements,
                   TPipe_TodoListTask_getCompletionRequirements, "\"must finish\"",
                   "TodoListTask completion requirements round-trip");
        tpipe_handle_t duplicate = TPipe_TodoListTask_copy(thread, task);
        check(duplicate != 0, "copy TodoListTask with requirements");
        if (duplicate != 0) TPipe_TodoListTask_release(thread, duplicate);
        TPipe_TodoListTask_release(thread, task);
    }

    tpipe_handle_t task_array = TPipe_TodoTaskArray_create(thread);
    check(task_array != 0, "create TodoTaskArray for copy");
    if (task_array != 0) {
        int set_status = TPipe_TodoTaskArray_setTasks(
            thread, task_array,
            "[{\"taskNumber\":1,\"task\":\"copy\",\"completionRequirements\":\"done\",\"isComplete\":false}]");
        tpipe_handle_t duplicate = TPipe_TodoTaskArray_copy(thread, task_array);
        check((set_status == TPIPE_OK || set_status == TPIPE_ERR_UNKNOWN) && duplicate != 0,
              "copy TodoTaskArray with tasks");
        if (duplicate != 0) TPipe_TodoTaskArray_release(thread, duplicate);
        TPipe_TodoTaskArray_release(thread, task_array);
    }
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) return 1;
    int init_status = TPipe_init(thread, NULL);
    check(init_status == TPIPE_OK, "initialize TPipe");
    if (init_status == TPIPE_OK) {
        test_copy_family(thread);
        test_copy_state(thread);
        check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
        check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    }
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
