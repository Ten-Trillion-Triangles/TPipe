/*
 * MetadataBank feature-group coverage.
 *
 * TPipe_MetadataBank_* and TPipe_MetadataBankMutex_* are guarded by the MEMORY
 * feature flag in TPipeBootstrap.java. This fixture proves that the three
 * layers of that gate agree:
 *
 *   - the generated symbol table and the capability manifest, which must
 *     advertise each route exactly when the `memory` group is enabled;
 *   - the C primary guard, which answers TPIPE_ERR_FEATURE_DISABLED only when
 *     MEMORY is off;
 *   - the Kotlin bridge runtime gate in NativeBridge.kt, which must be MEMORY
 *     as well.
 *
 * Before the classification fix, symbolGroup() fell through to the `pipe`
 * fallback for these names (they do not begin with TPipe_Context), so
 * `exclude("memory")` kept the routes with their guard rewritten to PIPE and
 * the memory-only selection pruned them outright; the Kotlin bridge carried a
 * TpipeAbiFeature.PIPE gate, so a memory-only image would have exported the
 * routes and then answered TPIPE_ERR_FEATURE_DISABLED from all 30.
 *
 * Build this fixture against an image that retains the memory group. The
 * canonical discriminating run is a memory-only image:
 *
 *   make metadata-bank-memory-group \
 *     TPIPE_SO=../../../build/native-image-memory-only/libtpipe-abi-memory-only.so
 *
 * A memory-excluded image prunes these symbols, so the fixture then fails to
 * link — which is the intended proof that the exports left the image.
 */

#include "graalvm_abi.h"

#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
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

/* Every exported route the memory group owns through MetadataBank. */
static const char* const metadata_bank_symbols[] = {
    "TPipe_MetadataBank_setMetaJson",
    "TPipe_MetadataBank_setMetaSuspendJson",
    "TPipe_MetadataBank_getMetaJson",
    "TPipe_MetadataBank_getMetaSuspendJson",
    "TPipe_MetadataBank_emplaceJson",
    "TPipe_MetadataBank_emplaceSuspendJson",
    "TPipe_MetadataBank_delete",
    "TPipe_MetadataBank_deleteSuspend",
    "TPipe_MetadataBank_exists",
    "TPipe_MetadataBank_existsSuspend",
    "TPipe_MetadataBank_clear",
    "TPipe_MetadataBank_clearSuspend",
    "TPipe_MetadataBank_swapMeta",
    "TPipe_MetadataBank_swapMetaSuspend",
    "TPipe_MetadataBank_getActiveMetaJson",
    "TPipe_MetadataBank_getActiveMetaSuspendJson",
    "TPipe_MetadataBank_pullMetaPageKeysIntoJson",
    "TPipe_MetadataBank_pullMetaPageKeysIntoSuspendJson",
    "TPipe_MetadataBank_keysJson",
    "TPipe_MetadataBank_keysSuspendJson",
    "TPipe_MetadataBank_debugSnapshotJson",
    "TPipe_MetadataBank_debugSnapshotSuspendJson",
    "TPipe_MetadataBank_getSwapMutexHandle",
    "TPipe_MetadataBank_getBankMutexHandle",
    "TPipe_MetadataBankMutex_isLocked",
    "TPipe_MetadataBankMutex_tryLock",
    "TPipe_MetadataBankMutex_lock",
    "TPipe_MetadataBankMutex_unlock",
    "TPipe_MetadataBankMutex_holdsLock",
    "TPipe_MetadataBankMutex_release",
};

static const int metadata_bank_symbol_count =
    (int)(sizeof(metadata_bank_symbols) / sizeof(metadata_bank_symbols[0]));

/* Report whether the JSON array named by array_key contains needle. */
static int json_array_contains(const char* json, const char* array_key, const char* needle) {
    if (json == NULL) return 0;
    const char* array_start = strstr(json, array_key);
    if (array_start == NULL) return 0;
    array_start = strchr(array_start, '[');
    if (array_start == NULL) return 0;
    const char* array_end = strchr(array_start, ']');
    if (array_end == NULL) return 0;
    size_t needle_length = strlen(needle);
    for (const char* cursor = array_start; cursor + needle_length <= array_end; ++cursor) {
        if (strncmp(cursor, needle, needle_length) == 0) return 1;
    }
    return 0;
}

/* Two-call size-query read of a MetadataBank route that takes no request. */
static char* read_json_output(graal_isolatethread_t* thread,
                              int (*getter)(graal_isolatethread_t*, char*, int*),
                              int* status) {
    int required = 0;
    *status = getter(thread, NULL, &required);
    if (*status != TPIPE_OK || required <= 0) return NULL;
    char* json = (char*)calloc((size_t)required, sizeof(char));
    if (json == NULL) {
        *status = TPIPE_ERR_UNKNOWN;
        return NULL;
    }
    *status = getter(thread, json, &required);
    if (*status != TPIPE_OK) {
        free(json);
        return NULL;
    }
    return json;
}

/* Two-call size-query read of a MetadataBank route that takes a request. */
static char* read_request_json(graal_isolatethread_t* thread,
                               int (*getter)(graal_isolatethread_t*, const char*, char*, int*),
                               const char* request,
                               int* status) {
    int required = 0;
    *status = getter(thread, request, NULL, &required);
    if (*status != TPIPE_OK || required <= 0) return NULL;
    char* json = (char*)calloc((size_t)required, sizeof(char));
    if (json == NULL) {
        *status = TPIPE_ERR_UNKNOWN;
        return NULL;
    }
    *status = getter(thread, request, json, &required);
    if (*status != TPIPE_OK) {
        free(json);
        return NULL;
    }
    return json;
}

static void test_capability_alignment(graal_isolatethread_t* thread) {
    const char* capabilities = TPipe_getCapabilities(thread);
    check(capabilities != NULL && capabilities[0] != '\0', "read capability manifest");
    if (capabilities == NULL) return;
    int memory_enabled = json_array_contains(capabilities, "\"featureGroups\"", "\"memory\"");
    check(memory_enabled == 1, "capability manifest advertises the memory feature group");
    for (int index = 0; index < metadata_bank_symbol_count; ++index) {
        char quoted_symbol[128];
        char description[192];
        snprintf(quoted_symbol, sizeof(quoted_symbol), "\"%s\"", metadata_bank_symbols[index]);
        int advertised = json_array_contains(capabilities, "\"symbols\"", quoted_symbol);
        snprintf(description, sizeof(description),
                 "manifest advertises %s exactly when memory is enabled",
                 metadata_bank_symbols[index]);
        check(advertised == memory_enabled, description);
    }
}

static void test_blocking_page_routes(graal_isolatethread_t* thread) {
    const char* alpha_key = "abi-metadata-bank-alpha";
    const char* beta_key = "abi-metadata-bank-beta";
    const char* absent_key = "abi-metadata-bank-absent";
    int status = 0;

    check(TPipe_MetadataBank_clear(thread) == TPIPE_OK, "clear MetadataBank");
    check(TPipe_MetadataBank_exists(thread, alpha_key) == 0, "page absent before setMeta");
    check(TPipe_MetadataBank_setMetaJson(thread, alpha_key, "{\"alphaMarker\":\"alpha-value\",\"weight\":7}") == TPIPE_OK,
          "setMetaJson stores a page");
    check(TPipe_MetadataBank_exists(thread, alpha_key) == 1, "page exists after setMetaJson");

    char* page_json = read_request_json(thread, TPipe_MetadataBank_getMetaJson, alpha_key, &status);
    check(status == TPIPE_OK && page_json != NULL && strstr(page_json, "alpha") != NULL,
          "getMetaJson returns the stored page");
    free(page_json);
    char* missing_json = read_request_json(thread, TPipe_MetadataBank_getMetaJson, absent_key, &status);
    check(status == TPIPE_OK && missing_json != NULL && strstr(missing_json, "null") != NULL,
          "getMetaJson returns null for an unknown page");
    free(missing_json);

    check(TPipe_MetadataBank_emplaceJson(thread, alpha_key, "{\"extra\":\"merged\"}") == TPIPE_OK,
          "emplaceJson merges into a page");
    page_json = read_request_json(thread, TPipe_MetadataBank_getMetaJson, alpha_key, &status);
    check(status == TPIPE_OK && page_json != NULL && strstr(page_json, "merged") != NULL &&
              strstr(page_json, "alpha") != NULL,
          "emplaceJson kept the existing entries");
    free(page_json);

    check(TPipe_MetadataBank_setMetaJson(thread, beta_key, "{\"betaMarker\":\"beta-value\",\"weight\":3}") == TPIPE_OK,
          "setMetaJson stores a second page");
    char* keys_json = read_json_output(thread, TPipe_MetadataBank_keysJson, &status);
    check(status == TPIPE_OK && keys_json != NULL && strstr(keys_json, alpha_key) != NULL &&
              strstr(keys_json, beta_key) != NULL,
          "keysJson lists both pages");
    free(keys_json);

    char* snapshot_json = read_json_output(thread, TPipe_MetadataBank_debugSnapshotJson, &status);
    check(status == TPIPE_OK && snapshot_json != NULL && strstr(snapshot_json, alpha_key) != NULL,
          "debugSnapshotJson covers the pages");
    free(snapshot_json);

    check(TPipe_MetadataBank_swapMeta(thread, alpha_key) == TPIPE_OK, "swapMeta promotes a page");
    char* active_json = read_json_output(thread, TPipe_MetadataBank_getActiveMetaJson, &status);
    check(status == TPIPE_OK && active_json != NULL && strstr(active_json, "alpha") != NULL,
          "getActiveMetaJson returns the promoted page");
    free(active_json);

    const char* pull_request =
        "{\"target\":{\"seed\":\"target\"},"
        "\"pageKeysGlued\":\"abi-metadata-bank-alpha,abi-metadata-bank-beta\"}";
    char* merged_json =
        read_request_json(thread, TPipe_MetadataBank_pullMetaPageKeysIntoJson, pull_request, &status);
    check(status == TPIPE_OK && merged_json != NULL && strstr(merged_json, "seed") != NULL &&
              strstr(merged_json, "alpha") != NULL && strstr(merged_json, "beta") != NULL,
          "pullMetaPageKeysIntoJson merges the requested pages");
    free(merged_json);

    check(TPipe_MetadataBank_delete(thread, beta_key) == 1, "delete removes an existing page");
    check(TPipe_MetadataBank_delete(thread, beta_key) == 0, "delete is idempotent for a missing page");
    check(TPipe_MetadataBank_exists(thread, beta_key) == 0, "page gone after delete");

    check(TPipe_MetadataBank_clear(thread) == TPIPE_OK, "clear resets the bank");
    keys_json = read_json_output(thread, TPipe_MetadataBank_keysJson, &status);
    check(status == TPIPE_OK && keys_json != NULL && strstr(keys_json, alpha_key) == NULL,
          "keysJson is empty after clear");
    free(keys_json);
    active_json = read_json_output(thread, TPipe_MetadataBank_getActiveMetaJson, &status);
    check(status == TPIPE_OK && active_json != NULL && strstr(active_json, "null") != NULL,
          "clear resets the active page pointer");
    free(active_json);
}

static void test_suspend_page_routes(graal_isolatethread_t* thread) {
    const char* alpha_key = "abi-metadata-bank-suspend-alpha";
    const char* beta_key = "abi-metadata-bank-suspend-beta";
    const char* absent_key = "abi-metadata-bank-suspend-absent";
    int status = 0;

    check(TPipe_MetadataBank_clearSuspend(thread) == TPIPE_OK, "clearSuspend resets the bank");
    check(TPipe_MetadataBank_existsSuspend(thread, alpha_key) == 0, "page absent before setMetaSuspendJson");
    check(TPipe_MetadataBank_setMetaSuspendJson(thread, alpha_key,
                                                "{\"alphaMarker\":\"alpha-value\",\"weight\":7}") == TPIPE_OK,
          "setMetaSuspendJson stores a page");
    check(TPipe_MetadataBank_existsSuspend(thread, alpha_key) == 1, "page exists after setMetaSuspendJson");

    char* page_json = read_request_json(thread, TPipe_MetadataBank_getMetaSuspendJson, alpha_key, &status);
    check(status == TPIPE_OK && page_json != NULL && strstr(page_json, "alpha") != NULL,
          "getMetaSuspendJson returns the stored page");
    free(page_json);
    char* missing_json = read_request_json(thread, TPipe_MetadataBank_getMetaSuspendJson, absent_key, &status);
    check(status == TPIPE_OK && missing_json != NULL && strstr(missing_json, "null") != NULL,
          "getMetaSuspendJson returns null for an unknown page");
    free(missing_json);

    check(TPipe_MetadataBank_emplaceSuspendJson(thread, alpha_key, "{\"extra\":\"merged\"}") == TPIPE_OK,
          "emplaceSuspendJson merges into a page");
    page_json = read_request_json(thread, TPipe_MetadataBank_getMetaSuspendJson, alpha_key, &status);
    check(status == TPIPE_OK && page_json != NULL && strstr(page_json, "merged") != NULL &&
              strstr(page_json, "alpha") != NULL,
          "emplaceSuspendJson kept the existing entries");
    free(page_json);

    check(TPipe_MetadataBank_setMetaSuspendJson(thread, beta_key,
                                                "{\"betaMarker\":\"beta-value\",\"weight\":3}") == TPIPE_OK,
          "setMetaSuspendJson stores a second page");
    char* keys_json = read_json_output(thread, TPipe_MetadataBank_keysSuspendJson, &status);
    check(status == TPIPE_OK && keys_json != NULL && strstr(keys_json, alpha_key) != NULL &&
              strstr(keys_json, beta_key) != NULL,
          "keysSuspendJson lists both pages");
    free(keys_json);

    char* snapshot_json = read_json_output(thread, TPipe_MetadataBank_debugSnapshotSuspendJson, &status);
    check(status == TPIPE_OK && snapshot_json != NULL && strstr(snapshot_json, alpha_key) != NULL,
          "debugSnapshotSuspendJson covers the pages");
    free(snapshot_json);

    check(TPipe_MetadataBank_swapMetaSuspend(thread, alpha_key) == TPIPE_OK, "swapMetaSuspend promotes a page");
    char* active_json = read_json_output(thread, TPipe_MetadataBank_getActiveMetaSuspendJson, &status);
    check(status == TPIPE_OK && active_json != NULL && strstr(active_json, "alpha") != NULL,
          "getActiveMetaSuspendJson returns the promoted page");
    free(active_json);

    const char* pull_request =
        "{\"target\":{\"seed\":\"target\"},"
        "\"pageKeysGlued\":\"abi-metadata-bank-suspend-alpha,abi-metadata-bank-suspend-beta\"}";
    char* merged_json =
        read_request_json(thread, TPipe_MetadataBank_pullMetaPageKeysIntoSuspendJson, pull_request, &status);
    check(status == TPIPE_OK && merged_json != NULL && strstr(merged_json, "seed") != NULL &&
              strstr(merged_json, "alpha") != NULL && strstr(merged_json, "beta") != NULL,
          "pullMetaPageKeysIntoSuspendJson merges the requested pages");
    free(merged_json);

    check(TPipe_MetadataBank_deleteSuspend(thread, beta_key) == 1, "deleteSuspend removes an existing page");
    check(TPipe_MetadataBank_deleteSuspend(thread, beta_key) == 0, "deleteSuspend is idempotent for a missing page");
    check(TPipe_MetadataBank_existsSuspend(thread, beta_key) == 0, "page gone after deleteSuspend");
    check(TPipe_MetadataBank_clearSuspend(thread) == TPIPE_OK, "clearSuspend leaves the bank empty");
}

/* Exercise the six mutex routes against one singleton mutex handle. */
static void test_mutex_routes(graal_isolatethread_t* thread,
                              const char* description,
                              tpipe_handle_t mutex,
                              uint64_t owner) {
    char label[128];
    snprintf(label, sizeof(label), "get %s handle", description);
    check(mutex != 0, label);
    if (mutex == 0) return;
    snprintf(label, sizeof(label), "%s starts unlocked", description);
    check(TPipe_MetadataBankMutex_isLocked(thread, mutex) == 0, label);
    snprintf(label, sizeof(label), "%s tryLock succeeds", description);
    check(TPipe_MetadataBankMutex_tryLock(thread, mutex, owner) == 1, label);
    snprintf(label, sizeof(label), "%s is locked after tryLock", description);
    check(TPipe_MetadataBankMutex_isLocked(thread, mutex) == 1, label);
    snprintf(label, sizeof(label), "%s holdsLock after tryLock", description);
    check(TPipe_MetadataBankMutex_holdsLock(thread, mutex, owner) == 1, label);
    snprintf(label, sizeof(label), "%s holdsLock rejects the empty owner token", description);
    check(TPipe_MetadataBankMutex_holdsLock(thread, mutex, 0) == -3, label);
    snprintf(label, sizeof(label), "%s unlock after tryLock", description);
    check(TPipe_MetadataBankMutex_unlock(thread, mutex, owner) == TPIPE_OK, label);
    snprintf(label, sizeof(label), "%s lock blocks then succeeds", description);
    check(TPipe_MetadataBankMutex_lock(thread, mutex, owner) == TPIPE_OK, label);
    snprintf(label, sizeof(label), "%s holdsLock after lock", description);
    check(TPipe_MetadataBankMutex_holdsLock(thread, mutex, owner) == 1, label);
    snprintf(label, sizeof(label), "%s unlock after lock", description);
    check(TPipe_MetadataBankMutex_unlock(thread, mutex, owner) == TPIPE_OK, label);
    snprintf(label, sizeof(label), "%s unlocked after unlock", description);
    check(TPipe_MetadataBankMutex_isLocked(thread, mutex) == 0, label);
    snprintf(label, sizeof(label), "release %s handle", description);
    check(TPipe_MetadataBankMutex_release(thread, mutex) == TPIPE_OK, label);
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) {
        printf("SUMMARY: %d checks, %d failures\n", checks, failures);
        return 1;
    }
    check(TPipe_init(thread, NULL) == TPIPE_OK, "initialize TPipe");
    test_capability_alignment(thread);
    test_blocking_page_routes(thread);
    test_suspend_page_routes(thread);
    test_mutex_routes(thread, "swap mutex", TPipe_MetadataBank_getSwapMutexHandle(thread), UINT64_C(2401));
    test_mutex_routes(thread, "bank mutex", TPipe_MetadataBank_getBankMutexHandle(thread), UINT64_C(2402));
    check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
    check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    check(graal_tear_down_isolate(thread) == 0, "tear down isolate");
    printf("SUMMARY: %d checks, %d failures\n", checks, failures);
    return failures == 0 ? 0 : 1;
}
