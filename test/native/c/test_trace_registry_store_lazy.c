#define _XOPEN_SOURCE 700

#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

/*
 * Cycle 370 shipped the registry handle block in graalvm_abi.h. Deferred
 * registry store resolution is a later addition, so those two entrypoints are
 * not declared there yet. They are declared locally, with the exact signatures
 * the shared library exports, so this fixture compiles against the tracked
 * header without editing it. The header still needs these declarations.
 */
tpipe_handle_t TPipe_TraceServerRegistry_initializeStoreFromDirectory(
    graal_isolatethread_t* thread, const char* directory);
int TPipe_TraceServerRegistry_getStoreInitializationFailure(
    graal_isolatethread_t* thread, char* buffer, int* buffer_size);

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

/* Reads the registry's recorded store-initialization failure through the ABI's
 * two-call size protocol. Returns owned text, or NULL when the route failed. */
static char* read_recorded_failure(graal_isolatethread_t* thread) {
    int required = 0;
    int status = TPipe_TraceServerRegistry_getStoreInitializationFailure(thread, NULL, &required);
    check(status == TPIPE_OK && required >= 1, "query recorded store-initialization failure size");
    if (status != TPIPE_OK || required < 1) return NULL;

    char* recorded = (char*) calloc((size_t) required, 1);
    check(recorded != NULL, "allocate recorded failure output buffer");
    if (recorded == NULL) return NULL;

    int capacity = required;
    status = TPipe_TraceServerRegistry_getStoreInitializationFailure(thread, recorded, &capacity);
    check(status == TPIPE_OK && capacity == required, "read recorded failure through sized output buffer");
    if (status != TPIPE_OK) {
        free(recorded);
        return NULL;
    }
    return recorded;
}

/* Reads the active store's directory through the file-backed store route. */
static char* read_store_directory(graal_isolatethread_t* thread, tpipe_handle_t store) {
    int required = 0;
    int status = TPipe_FileBackedTraceStore_directoryPath(thread, store, NULL, &required);
    check(status == TPIPE_OK && required >= 1, "query file-backed store directory size");
    if (status != TPIPE_OK || required < 1) return NULL;

    char* directory = (char*) calloc((size_t) required, 1);
    check(directory != NULL, "allocate store directory output buffer");
    if (directory == NULL) return NULL;

    int capacity = required;
    status = TPipe_FileBackedTraceStore_directoryPath(thread, store, directory, &capacity);
    check(status == TPIPE_OK, "read file-backed store directory through sized output buffer");
    if (status != TPIPE_OK) {
        free(directory);
        return NULL;
    }
    return directory;
}

static void remove_store_files(const char* directory) {
    char path[600];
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
    char directory_template[] = "/tmp/tpipe-abi-modern-trace-registry-XXXXXX";
    char* workspace = mkdtemp(directory_template);
    check(workspace != NULL, "create exact temporary registry workspace directory");
    if (workspace == NULL) return 1;

    /* A regular file where the store directory needs a parent makes
     * Files.createDirectories throw FileAlreadyExistsException for every uid,
     * which is the deterministic store-initialization failure this fixture
     * needs. The default store under the real user home is never touched. */
    char blocker_path[600];
    if (snprintf(blocker_path, sizeof(blocker_path), "%s/blocker", workspace) <= 0) {
        remove_store_files(workspace);
        return 1;
    }
    FILE* blocker = fopen(blocker_path, "w");
    check(blocker != NULL, "create regular file blocking the store directory parent");
    if (blocker != NULL) fclose(blocker);

    char blocked_directory[600];
    if (snprintf(blocked_directory, sizeof(blocked_directory), "%s/blocker/store", workspace) <= 0) {
        (void)unlink(blocker_path);
        remove_store_files(workspace);
        return 1;
    }

    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) {
        (void)unlink(blocker_path);
        remove_store_files(workspace);
        return 1;
    }

    int init_status = TPipe_init(thread, NULL);
    check(init_status == TPIPE_OK, "initialize TPipe");
    if (init_status == TPIPE_OK) {
        tpipe_handle_t degraded = TPipe_TraceServerRegistry_initializeStoreFromDirectory(
            thread, blocked_directory);
        check(degraded != 0, "degrade to an in-memory store instead of failing store initialization");

        char* recorded = read_recorded_failure(thread);
        check(recorded != NULL && strstr(recorded, "FileAlreadyExistsException") != NULL,
              "record the real store-initialization cause instead of an opaque linkage failure");
        check(recorded != NULL && strstr(recorded, blocked_directory) != NULL,
              "record the rejected store directory in the failure text");
        free(recorded);

        const char* last_error = TPipe_getLastError(thread);
        check(last_error != NULL && last_error[0] != '\0',
              "publish a store-initialization failure on the thread-local error channel");
        check(last_error != NULL && strstr(last_error, "FileAlreadyExistsException") != NULL,
              "publish the real cause through TPipe_getLastError, not only a code");

        tpipe_handle_t store = TPipe_TraceServerRegistry_getStore(thread);
        check(store != 0, "keep every registry entrypoint working after a store-initialization failure");

        /* Only the file-backed provider exposes directoryPath, so a refused
         * directory probe is the ABI-level proof that the registry installed
         * the in-memory store. Asserted on the raw route, because the sized
         * helper above assumes a file-backed target. */
        int degraded_required = 0;
        check(TPipe_FileBackedTraceStore_directoryPath(thread, store, NULL, &degraded_required) != TPIPE_OK,
              "confirm the degraded store is the provider in-memory store, not a file-backed one");

        tpipe_handle_t payload = TPipe_TracePayload_create(
            thread, "lazy-store-pipeline", "<p>trace</p>", "lazy-store", "OK");
        check(payload != 0, "create a trace payload through the public ABI route");
        check(TPipe_TraceStore_put(thread, store, payload, NULL) == TPIPE_OK,
              "write to the degraded store through the normal store route");
        check(TPipe_TraceStore_count(thread, store, NULL) == 1,
              "count the write the degraded store accepted");
        if (payload != 0) {
            check(TPipe_TracePayload_release(thread, payload) == TPIPE_OK, "release trace payload");
        }

        tpipe_handle_t file_backed = TPipe_TraceServerRegistry_initializeStoreFromDirectory(
            thread, workspace);
        check(file_backed != 0, "install a file-backed store when the directory is usable");
        char* installed_directory = read_store_directory(thread, file_backed);
        check(installed_directory != NULL && strcmp(installed_directory, workspace) == 0,
              "install the exact requested file-backed store directory");
        free(installed_directory);

        char* cleared = read_recorded_failure(thread);
        check(cleared != NULL && cleared[0] == '\0',
              "clear the recorded failure after a successful store installation");
        free(cleared);

        check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
        check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    }

    check(graal_tear_down_isolate(thread) == 0, "tear down isolate");
    (void)unlink(blocker_path);
    remove_store_files(workspace);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
