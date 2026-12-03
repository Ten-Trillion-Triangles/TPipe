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
    fflush(stdout);
}

static int finish_runtime(graal_isolatethread_t* thread) {
    int shutdown_status = TPipe_shutdown(thread);
    check(shutdown_status == TPIPE_OK, "shutdown TPipe");
    if (shutdown_status != TPIPE_OK) return 0;

    int finalize_status = TPipe_finalize(thread);
    check(finalize_status == TPIPE_OK, "finalize TPipe");
    if (finalize_status != TPIPE_OK) return 0;

    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");
    return teardown_status == 0;
}

int main(void) {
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

    check(TPipe_ContextLock_enableRemoteLocking(thread, 0) == TPIPE_OK,
          "disable remote locking before local fixture");
    check(TPipe_ContextLock_clearAllLocks(thread) == TPIPE_OK,
          "start with an empty ContextLock registry");
    check(TPipe_ContextLock_getLockKeyCount(thread) == 0,
          "read initial ContextLock key count");

    /* The second add is the exact state transition implicated by the old
     * disabled monolithic test; keep this process isolated from other tests. */
    check(TPipe_ContextLock_addLock(thread, "alpha-key", "", 0) == TPIPE_OK,
          "add first global lock through the public C ABI");
    check(TPipe_ContextLock_getLockKeyCount(thread) == 1,
          "read key count after first add");
    check(TPipe_ContextLock_isKeyLocked(thread, "alpha-key") == 1,
          "observe first lock through JVM-backed query");
    check(TPipe_ContextLock_isPageLocked(thread, "any-page") == 0,
          "global lorebook lock is not reported as a page-key bundle");
    check(TPipe_ContextLock_addLock(thread, "page-key", "any-page", 1) == TPIPE_OK &&
              TPipe_ContextLock_isPageLocked(thread, "page-key") == 1,
          "observe an explicitly registered page-key bundle");
    check(TPipe_ContextLock_removeLock(thread, "page-key") == TPIPE_OK,
          "remove explicit page-key bundle before second-add regression");

    char first_key[128] = {0};
    int first_key_size = (int)sizeof(first_key);
    int first_key_status = TPipe_ContextLock_getLockKeyAt(
        thread, 0, first_key, &first_key_size);
    check(first_key_status == TPIPE_OK && strcmp(first_key, "alpha-key") == 0,
          "enumerate first lock key");

    check(TPipe_ContextLock_addLock(thread, "beta-key", "page-a,page-b", 0) == TPIPE_OK,
          "add second page-scoped lock through the public C ABI");
    check(TPipe_ContextLock_getLockKeyCount(thread) == 2,
          "read key count after second add");

    char key_zero[128] = {0};
    char key_one[128] = {0};
    int key_zero_size = (int)sizeof(key_zero);
    int key_one_size = (int)sizeof(key_one);
    int key_zero_status = TPipe_ContextLock_getLockKeyAt(
        thread, 0, key_zero, &key_zero_size);
    int key_one_status = TPipe_ContextLock_getLockKeyAt(
        thread, 1, key_one, &key_one_size);
    check(key_zero_status == TPIPE_OK && key_one_status == TPIPE_OK &&
              ((strcmp(key_zero, "alpha-key") == 0 && strcmp(key_one, "beta-key") == 0) ||
               (strcmp(key_zero, "beta-key") == 0 && strcmp(key_one, "alpha-key") == 0)),
          "enumerate both lock keys without assuming map order");

    check(TPipe_ContextLock_enableRemoteLocking(thread, 1) == TPIPE_OK &&
              TPipe_ContextLock_isRemoteLockingEnabled(thread) == 1,
          "enable and observe remote-locking flag");
    check(TPipe_ContextLock_enableRemoteLocking(thread, 0) == TPIPE_OK &&
              TPipe_ContextLock_isRemoteLockingEnabled(thread) == 0,
          "disable and observe remote-locking flag");

    check(TPipe_ContextLock_removeLock(thread, "alpha-key") == TPIPE_OK,
          "remove first lock through the public C ABI");
    check(TPipe_ContextLock_clearAllLocks(thread) == TPIPE_OK &&
              TPipe_ContextLock_getLockKeyCount(thread) == 0,
          "clear remaining ContextLock state");

    tpipe_handle_t trusted_source = TPipe_TrustedRegistrySource_create(thread);
    tpipe_handle_t admission_policy = TPipe_P2PTrustedRegistryAdmissionPolicy_create(thread);
    check(trusted_source != 0 && admission_policy != 0,
          "create trusted-registry and admission-policy handles");
    if (trusted_source != 0 && admission_policy != 0) {
        int set_status = TPipe_TrustedRegistrySource_setAdmissionPolicyHandle(
            thread, trusted_source, admission_policy);
        check(set_status == TPIPE_OK &&
                  (tpipe_handle_t)TPipe_TrustedRegistrySource_getAdmissionPolicyHandle(
                      thread, trusted_source) == admission_policy,
              "round-trip trusted-registry admission-policy handle");
    }
    if (admission_policy != 0) {
        check(TPipe_P2PTrustedRegistryAdmissionPolicy_release(thread, admission_policy) == TPIPE_OK,
              "release admission-policy handle");
    }
    if (trusted_source != 0) {
        check(TPipe_TrustedRegistrySource_release(thread, trusted_source) == TPIPE_OK,
              "release trusted-registry handle");
    }

    finish_runtime(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
