#define _POSIX_C_SOURCE 200809L

#include "graalvm_abi.h"

#include <stdio.h>
#include <string.h>
#include <time.h>

static int checks;
static int failures;

static void check(int condition, const char* description) {
    checks += 1;
    if (condition) printf("PASS: %s\n", description);
    else {
        printf("FAIL: %s\n", description);
        failures += 1;
    }
}

static void wait_for_server(void) {
    struct timespec delay = {.tv_sec = 0, .tv_nsec = 250000000L};
    nanosleep(&delay, NULL);
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) return 1;

    int init_status = TPipe_init(thread, NULL);
    check(init_status == TPIPE_OK, "initialize TPipe");
    if (init_status != TPIPE_OK) {
        graal_tear_down_isolate(thread);
        return 1;
    }

    const int port = 19377;
    check(TPipe_ContextBank_enableRemoteHosting(thread, port) == TPIPE_OK,
          "start ContextBank remote hosting");
    check(TPipe_ContextBank_connectToRemoteMemory(
              thread, "http://127.0.0.1:19377", "", 1) == TPIPE_OK,
          "connect ContextBank to hosted remote memory");
    wait_for_server();

    char output[8192] = {0};
    int output_size = (int)sizeof(output);
    check(TPipe_ContextBank_fetchMergeSaveRemoteContextJson(
              thread, "abi-remote-context", "{\"contextElements\":[\"first\"],\"version\":0}",
              output, &output_size) == TPIPE_OK &&
              strstr(output, "first") != NULL,
          "fetchMergeSave creates a missing remote ContextWindow");

    memset(output, 0, sizeof(output));
    output_size = (int)sizeof(output);
    check(TPipe_ContextBank_fetchMergeSaveRemoteContextJson(
              thread, "abi-remote-context", "{\"contextElements\":[\"second\"],\"version\":0}",
              output, &output_size) == TPIPE_OK &&
              strstr(output, "first") != NULL && strstr(output, "second") != NULL,
          "fetchMergeSave merges local and remote ContextWindow state");

    check(TPipe_shutdown(thread) == TPIPE_OK,
          "shutdown stops ContextBank-owned remote hosting");
    check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
