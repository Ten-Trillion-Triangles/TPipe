#include "graalvm_abi.h"

#include <stdio.h>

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
    if (shutdown_status != TPIPE_OK) {
        return 0;
    }
    int finalize_status = TPipe_finalize(thread);
    check(finalize_status == TPIPE_OK, "finalize TPipe");
    if (finalize_status != TPIPE_OK) {
        return 0;
    }
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");
    return teardown_status == 0;
}

int main(void) {
    const char* file_path = "/tmp/tpipe-abi-modern-stdio-buffer-20260920.json";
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

    tpipe_handle_t manager = TPipe_StdioBufferManager_create(thread);
    check(manager != 0, "create stdio buffer manager");
    if (manager != 0) {
        tpipe_handle_t created = TPipe_StdioBufferManager_createBuffer(thread, manager, "created-session");
        check(created != 0, "create buffer through stdio buffer manager");

        tpipe_handle_t ensured = TPipe_StdioBufferManager_ensureBuffer(
            thread, manager, "persisted-buffer", "persisted-session", -1);
        check(ensured != 0, "ensure buffer for persistence routes");
        if (ensured != 0) {
            check(TPipe_StdioBufferManager_appendToBufferLegacy(
                      thread, manager, "persisted-buffer", "native-buffer-data", "OUTPUT", "{}") == TPIPE_OK,
                  "append data before persistence");
            tpipe_handle_t found = TPipe_StdioBufferManager_getBuffer(
                thread, manager, "persisted-buffer", 0, "[]");
            check(found != 0, "get buffer through access-controlled route");
            check(TPipe_StdioBufferManager_saveBuffer(thread, manager, "persisted-buffer", file_path) == 1,
                  "save buffer to bounded temporary file");
            tpipe_handle_t loaded = TPipe_StdioBufferManager_loadBuffer(thread, manager, file_path);
            check(loaded != 0, "load buffer from bounded temporary file");
        }
        check(TPipe_StdioBufferManager_release(thread, manager) == TPIPE_OK,
              "release stdio buffer manager");
    }
    remove(file_path);
    int runtime_status = finish_runtime(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 && runtime_status ? 0 : 1;
}
