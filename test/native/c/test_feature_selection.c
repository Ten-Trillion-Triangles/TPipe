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

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) {
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    check(TPipe_isInitialized(thread) == 0, "initially not initialized");
    check(TPipe_init(thread, NULL) == 0, "initialize TPipe");
    check(TPipe_isInitialized(thread) == 1, "initialized state");

    const char* capabilities = TPipe_getCapabilities(thread);
    check(capabilities != NULL && capabilities[0] != '\0', "read capability manifest");

    tpipe_handle_t pipe = TPipe_Pipe_create(thread);
    check(pipe != 0, "create pipe from enabled PIPE group");
    if (pipe != 0) {
        check(TPipe_Pipe_setName(thread, pipe, "feature-selection-smoke") == 0,
              "set pipe name");

        char name[128] = {0};
        int name_size = (int)sizeof(name);
        int name_status = TPipe_Pipe_getName(thread, pipe, name, &name_size);
        check(name_status == 0 && strcmp(name, "feature-selection-smoke") == 0,
              "read pipe name");
        check(TPipe_Pipe_release(thread, pipe) == 0, "release pipe");
    }

    check(TPipe_shutdown(thread) == 0, "shutdown TPipe");
    check(TPipe_isInitialized(thread) == 0, "shutdown state");
    check(TPipe_finalize(thread) == 0, "finalize TPipe");
    graal_tear_down_isolate(thread);

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
