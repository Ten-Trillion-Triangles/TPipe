/*
 * ContextBank failure diagnostics — regression coverage for ABI-001.
 *
 * The bridge helper that maps a ContextBank failure onto its legacy return code
 * used to skip refreshing the thread-local last error on the generic path, so a C
 * host that read TPipe_getLastError() after a failing ContextBank call was handed
 * the previous call's diagnostic — in the observed suite run, a stale handle
 * value (0x22070000002c) that named no real cause and made the failure
 * undiagnosable from C.
 *
 * This fixture drives that route deterministically, without disk, network, or
 * host configuration:
 *
 *   - a page marked StorageMode.REMOTE (ordinal 4) makes
 *     ContextBank.deleteContextWindowSuspend() resolve the remote persistence
 *     backend *before* any local I/O, and with no backend configured and remote
 *     memory disabled it throws IllegalStateException;
 *   - the legacy unscoped ContextAccess policy lets the call reach that check
 *     without an installed scope, so no enrollment or metadata plane is needed.
 *
 * The return codes are asserted unchanged (-1 for the generic failure, -105 for
 * the access denial) while the recorded last error must now name the real cause.
 */

#define _POSIX_C_SOURCE 200809L
#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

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

/*
 * TPipe_getLastError() hands back runtime-owned storage that the next ABI call
 * may replace, so every read is copied before anything else runs.
 */
static void copy_last_error(graal_isolatethread_t* thread, char* buffer, size_t buffer_size) {
    const char* last_error = TPipe_getLastError(thread);
    if (buffer_size == 0) return;
    buffer[0] = '\0';
    if (last_error == NULL) return;
    strncpy(buffer, last_error, buffer_size - 1);
    buffer[buffer_size - 1] = '\0';
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    check(graal_create_isolate(NULL, NULL, &thread) == 0 && thread != NULL, "create isolate");
    if (thread == NULL) return 1;
    check(TPipe_init(thread, NULL) == TPIPE_OK, "initialize TPipe");

    const char* page_key = "abi-contextbank-error-diagnostic";
    const char* page_context =
        "{\"loreBookKeys\":{},\"contextElements\":[\"diagnostic-element\"],\"converseHistory\":{},\"version\":1}";

    check(TPipe_ContextBank_emplaceJson(thread, page_key, page_context, 0, 1) == TPIPE_OK,
          "emplace memory-only ContextBank page");
    check(TPipe_ContextBank_contextWindowExists(thread, page_key) == 1,
          "ContextBank page exists before the failing delete");
    check(TPipe_ContextBank_setStorageMode(thread, page_key, 4) == TPIPE_OK,
          "select remote storage for the page");
    check(TPipe_ContextBank_getStorageMode(thread, page_key) == 4,
          "read back the remote storage selection");
    check(TPipe_ContextBank_hasRemoteStorageMode(thread) == 1,
          "bank reports a remote storage mode");

    char before[2048];
    char after[2048];

    /* Generic failure: remote storage is selected but no backend is configured. */
    copy_last_error(thread, before, sizeof(before));
    int delete_status = TPipe_ContextBank_deleteKey(thread, page_key, 0);
    check(delete_status == TPIPE_ERR_UNKNOWN,
          "remote delete without a backend keeps the legacy TPIPE_ERR_UNKNOWN code");
    copy_last_error(thread, after, sizeof(after));
    check(strcmp(before, after) != 0,
          "ContextBank generic failure refreshed the thread-local last error");
    check(strstr(after, "IllegalStateException") != NULL,
          "last error names the throwing type");
    check(strstr(after, "ContextPersistenceBackend") != NULL,
          "last error names the missing persistence backend");

    /* Access denial: the dedicated -105 code must survive ahead of the generic path. */
    check(TPipe_ContextAccess_setUnscopedPolicy(thread, 1) == TPIPE_OK,
          "deny unscoped ContextBank access");
    check(TPipe_ContextAccess_getUnscopedPolicy(thread) == 1,
          "read back the unscoped deny policy");
    copy_last_error(thread, before, sizeof(before));
    delete_status = TPipe_ContextBank_deleteKey(thread, page_key, 0);
    check(delete_status == TPIPE_ERR_ACCESS_DENIED,
          "denied delete keeps the dedicated TPIPE_ERR_ACCESS_DENIED code");
    copy_last_error(thread, after, sizeof(after));
    check(strcmp(before, after) != 0,
          "ContextBank access denial refreshed the thread-local last error");
    check(strstr(after, "Context access denied") != NULL,
          "last error names the denied operation");
    check(TPipe_ContextAccess_setUnscopedPolicy(thread, 0) == TPIPE_OK,
          "restore the legacy unscoped policy");

    /* Neither failed delete may have destroyed the page or its contents. */
    check(TPipe_ContextBank_setStorageMode(thread, page_key, 0) == TPIPE_OK,
          "return the page to memory-only storage");
    check(TPipe_ContextBank_getStorageMode(thread, page_key) == 0,
          "read back the memory-only storage selection");
    check(TPipe_ContextBank_contextWindowExists(thread, page_key) == 1,
          "failed deletes left the page in memory");
    int page_json_size = 0;
    check(TPipe_ContextBank_getContextJson(thread, page_key, NULL, &page_json_size) == TPIPE_OK &&
              page_json_size > 0,
          "query ContextBank page JSON size");
    char* page_json = (char*)calloc((size_t)(page_json_size > 0 ? page_json_size : 1), sizeof(char));
    int page_json_status = TPIPE_ERR_OUT_OF_MEMORY;
    if (page_json != NULL) {
        page_json_status = TPipe_ContextBank_getContextJson(thread, page_key, page_json, &page_json_size);
    }
    check(page_json_status == TPIPE_OK && page_json != NULL &&
              strstr(page_json, "diagnostic-element") != NULL,
          "failed deletes left the page contents readable");
    free(page_json);

    /* Adjacent ContextBank routes that share the same failure mapper. */
    check(TPipe_ContextBank_evictFromMemory(thread, "abi-contextbank-error-absent") == TPIPE_ERR_INVALID_HANDLE,
          "evicting an absent page still reports the not-found sentinel");
    check(TPipe_ContextBank_clearCache(thread) == TPIPE_OK,
          "clearing the ContextBank cache still succeeds");
    check(TPipe_ContextBank_evictFromMemory(thread, page_key) == TPIPE_OK,
          "evicting the page from memory still succeeds");

    check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
    check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    check(graal_tear_down_isolate(thread) == 0, "tear down isolate");

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
