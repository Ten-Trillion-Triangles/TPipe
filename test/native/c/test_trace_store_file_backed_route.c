#define _XOPEN_SOURCE 700

#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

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

static void remove_store_files(const char* directory) {
    char path[512];
    const char* files[] = {"traces.jsonl", "trace_index.json"};
    for (size_t i = 0; i < sizeof(files) / sizeof(files[0]); ++i) {
        int written = snprintf(path, sizeof(path), "%s/%s", directory, files[i]);
        if (written > 0 && (size_t)written < sizeof(path)) {
            (void)unlink(path);
        }
    }
    if (snprintf(path, sizeof(path), "%s/events", directory) > 0) {
        (void)rmdir(path);
    }
    (void)rmdir(directory);
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    char directory_template[] = "/tmp/tpipe-abi-modern-trace-store-XXXXXX";
    char* directory = mkdtemp(directory_template);
    check(directory != NULL, "create exact temporary TraceStore directory");
    if (directory == NULL) return 1;

    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) {
        remove_store_files(directory);
        return 1;
    }

    int init_status = TPipe_init(thread, NULL);
    check(init_status == TPIPE_OK, "initialize TPipe");
    if (init_status == TPIPE_OK) {
        tpipe_handle_t store = TPipe_TraceStore_createFileBacked(
            thread, directory, 17, 1234L, 1, 3, 1);
        check(store != 0, "create file-backed TraceStore through public constructor");
        if (store != 0) {
            check(TPipe_TraceStore_close(thread, store) == TPIPE_OK,
                  "close file-backed TraceStore created by public constructor");
            check(TPipe_TraceStore_release(thread, store) == TPIPE_OK,
                  "release file-backed TraceStore created by public constructor");
        }
        check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
        check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    }

    check(graal_tear_down_isolate(thread) == 0, "tear down isolate");
    remove_store_files(directory);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
