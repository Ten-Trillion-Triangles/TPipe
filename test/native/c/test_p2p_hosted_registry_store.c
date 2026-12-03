#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*
 * Exercises the P2PHostedRegistry store + policy advanced surface:
 *   TPipe_P2PHostedRegistryStore_create (memory / file)
 *   TPipe_P2PHostedRegistryStore_describeKind
 *   TPipe_P2PHostedRegistryPolicy_create (wraps a settings handle)
 *   TPipe_P2PHostedRegistry_createAdvanced (the 4-arg ctor wiring a file
 *       store into the registry, so C can reach file-backed persistence).
 */

static int checks;
static int failures;

static void check(int condition, const char* description) {
    ++checks;
    if (condition) {
        printf("PASS: %s\n", description);
    } else {
        printf("FAIL: %s\n", description);
        ++failures;
    }
}

/* Two-phase string read for the store kind. */
static char* read_kind(graal_isolatethread_t* thread, tpipe_handle_t store, const char* description) {
    int required = 0;
    int status = TPipe_P2PHostedRegistryStore_describeKind(thread, store, NULL, &required);
    check(status == TPIPE_OK && required > 0, description);
    if (status != TPIPE_OK || required <= 0) {
        return NULL;
    }
    char* result = (char*) calloc((size_t) required, 1);
    check(result != NULL, "allocate kind output buffer");
    if (result == NULL) {
        return NULL;
    }
    int capacity = required;
    status = TPipe_P2PHostedRegistryStore_describeKind(thread, store, result, &capacity);
    check(status == TPIPE_OK && capacity == required, "read kind through sized C buffer");
    if (status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) {
        return 1;
    }

    int init_status = TPipe_init(thread, NULL);
    check(init_status == TPIPE_OK, "initialize TPipe");
    if (init_status != TPIPE_OK) {
        graal_tear_down_isolate(thread);
        return 1;
    }

    /* The in-memory store reports its own kind. */
    int64_t memStore = TPipe_P2PHostedRegistryStore_create(thread, "memory", "");
    check(memStore != 0, "the memory store handle is non-null");
    char* kind = read_kind(thread, memStore, "query memory store kind size");
    if (kind != NULL) {
        check(strcmp(kind, "memory") == 0, "the memory store describes itself as memory");
        free(kind);
    }
    check(TPipe_P2PHostedRegistryStore_release(thread, memStore) == TPIPE_OK, "release the memory store");

    /* The file-backed store reports file-json. */
    const char* tmpPath = "/tmp/tpipe_abi_p2p_store_test.json";
    int64_t fileStore = TPipe_P2PHostedRegistryStore_create(thread, "file", tmpPath);
    check(fileStore != 0, "the file store handle is non-null");
    kind = read_kind(thread, fileStore, "query file store kind size");
    if (kind != NULL) {
        check(strcmp(kind, "file-json") == 0, "the file store describes itself as file-json");
        free(kind);
    }

    /* The policy wraps a settings handle. */
    int64_t settings = TPipe_P2PHostedRegistryPolicySettings_create(thread);
    check(settings != 0, "the settings handle is non-null");
    int64_t policy = TPipe_P2PHostedRegistryPolicy_create(thread, settings);
    check(policy != 0, "the policy handle wraps the settings object");

    /* The advanced registry wires the file store + the custom policy. */
    int64_t registry = TPipe_P2PHostedRegistry_createAdvanced(
        thread, "adv-registry", "127.0.0.1:8080", fileStore, policy);
    check(registry != 0, "the advanced registry is constructed with the file store");
    check(TPipe_P2PHostedRegistry_release(thread, registry) == TPIPE_OK, "release the advanced registry");
    check(TPipe_P2PHostedRegistryPolicy_release(thread, policy) == TPIPE_OK, "release the policy");
    check(TPipe_P2PHostedRegistryPolicySettings_release(thread, settings) == TPIPE_OK, "release the settings");
    check(TPipe_P2PHostedRegistryStore_release(thread, fileStore) == TPIPE_OK, "release the file store");

    /* An unknown store kind is rejected. */
    check(TPipe_P2PHostedRegistryStore_create(thread, "bogus", "") == 0, "an unknown store kind is rejected");

    int shutdown_rc = TPipe_shutdown(thread);
    int finalize_rc = TPipe_finalize(thread);
    check(shutdown_rc == TPIPE_OK, "shutdown TPipe");
    check(finalize_rc == TPIPE_OK, "finalize TPipe");
    graal_tear_down_isolate(thread);

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
