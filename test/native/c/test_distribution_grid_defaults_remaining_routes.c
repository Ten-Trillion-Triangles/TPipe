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

    tpipe_handle_t defaults = TPipe_DistributionGridDefaults_create(thread);
    check(defaults != 0, "create DistributionGrid defaults");
    if (defaults != 0) {
        tpipe_handle_t router_seed = TPipe_DistributionGridDefaults_getRouterSeedHandle(thread, defaults);
        tpipe_handle_t worker_seed = TPipe_DistributionGridDefaults_getWorkerSeedHandle(thread, defaults);
        check(router_seed != 0 && worker_seed != 0 &&
                  TPipe_DistributionGridDefaults_setRouterSeedHandle(thread, defaults, router_seed) == TPIPE_OK &&
        TPipe_DistributionGridDefaults_getRouterSeedHandle(thread, defaults) == router_seed,
              "round-trip router seed handle");
        check(TPipe_DistributionGridDefaults_setWorkerSeedHandle(thread, defaults, worker_seed) == TPIPE_OK &&
        TPipe_DistributionGridDefaults_getWorkerSeedHandle(thread, defaults) == worker_seed,
              "round-trip worker seed handle");
        check(TPipe_DistributionGridDefaults_setRoutingPolicyHandle(thread, defaults, 0) == TPIPE_OK &&
                  TPipe_DistributionGridDefaults_getRoutingPolicyHandle(thread, defaults) == 0,
              "clear nullable routing policy handle");
        check(TPipe_DistributionGridDefaults_setMemoryPolicyHandle(thread, defaults, 0) == TPIPE_OK &&
                  TPipe_DistributionGridDefaults_getMemoryPolicyHandle(thread, defaults) == 0,
              "clear nullable memory policy handle");
        check(TPipe_DistributionGridDefaults_setTraceConfigHandle(thread, defaults, 0) == TPIPE_OK &&
                  TPipe_DistributionGridDefaults_getTraceConfigHandle(thread, defaults) == 0,
              "clear nullable trace config handle");
        check(TPipe_DistributionGridDefaults_release(thread, defaults) == TPIPE_OK,
              "release DistributionGrid defaults");
    }

    int runtime_status = finish_runtime(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 && runtime_status ? 0 : 1;
}
