#define _POSIX_C_SOURCE 200809L

#include "graalvm_abi.h"

#include <stdatomic.h>
#include <stdio.h>
#include <string.h>
#include <time.h>
#include <pthread.h>

static int checks;
static int failures;

typedef struct {
    graal_isolate_t* isolate;
    tpipe_handle_t manifold;
    atomic_int attached;
    int attach_status;
    int pause_status;
} pause_worker_args;

static void check(int condition, const char* description) {
    checks += 1;
    if (condition) {
        printf("PASS: %s\n", description);
    } else {
        printf("FAIL: %s\n", description);
        failures += 1;
    }
}

static void* pause_worker(void* raw) {
    pause_worker_args* args = (pause_worker_args*)raw;
    graal_isolatethread_t* thread = NULL;
    args->attach_status = graal_attach_thread(args->isolate, &thread);
    if (args->attach_status != 0 || thread == NULL) {
        atomic_store(&args->attached, -1);
        return NULL;
    }
    atomic_store(&args->attached, 1);
    args->pause_status = TPipe_Manifold_pause(thread, args->manifold);
    (void)graal_detach_thread(thread);
    return NULL;
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) return 1;

    int init_status = TPipe_init(thread, NULL);
    check(init_status == TPIPE_OK, "initialize TPipe");
    if (init_status == TPIPE_OK) {
        tpipe_handle_t manifold = TPipe_Manifold_create(thread);
        check(manifold != 0, "create Manifold for state routes");
        if (manifold != 0) {
            check(TPipe_Manifold_setImplementationPlan(
                      thread, manifold, "  delegate safely  ") == TPIPE_OK,
                  "set Manifold implementation plan");
            char plan[128] = {0};
            int plan_size = (int)sizeof(plan);
            check(TPipe_Manifold_getImplementationPlan(
                      thread, manifold, plan, &plan_size) == TPIPE_OK &&
                      strcmp(plan, "delegate safely") == 0,
                  "get normalized Manifold implementation plan");
            check(TPipe_Manifold_setImplementationPlan(thread, manifold, NULL) == TPIPE_OK,
                  "clear Manifold implementation plan with NULL");
            plan_size = 0;
            check(TPipe_Manifold_getImplementationPlan(
                      thread, manifold, NULL, &plan_size) == TPIPE_ERR_INVALID_ARGUMENT &&
                      plan_size == 0,
                  "unset Manifold implementation plan is reported distinctly");
            check(TPipe_Manifold_setAgentPipeNamesJson(
                      thread, manifold, "[\"agent-a\",\"agent-b\"]") == TPIPE_OK,
                  "set Manifold agent pipe names JSON");
            char names[256] = {0};
            int names_size = (int)sizeof(names);
            check(TPipe_Manifold_getAgentPipeNamesJson(
                      thread, manifold, names, &names_size) == TPIPE_OK &&
                      strcmp(names, "[\"agent-a\",\"agent-b\"]") == 0,
                  "get Manifold agent pipe names JSON");
            graal_isolate_t* isolate = graal_get_isolate(thread);
            pause_worker_args args = {
                .isolate = isolate,
                .manifold = manifold,
                .attached = ATOMIC_VAR_INIT(0),
                .attach_status = -1,
                .pause_status = -1,
            };
            pthread_t worker;
            int worker_create_status = pthread_create(&worker, NULL, pause_worker, &args);
            check(worker_create_status == 0, "start attached Manifold pause worker");
            if (worker_create_status == 0) {
                int paused = 0;
                for (int i = 0; i < 5000; ++i) {
                    int attached = atomic_load(&args.attached);
                    if (attached < 0) break;
                    if (attached == 1 && TPipe_Manifold_getIsPaused(thread, manifold) == 1) {
                        paused = 1;
                        break;
                    }
                    struct timespec delay = {.tv_sec = 0, .tv_nsec = 1000000L};
                    nanosleep(&delay, NULL);
                }
                check(paused, "observe Manifold paused state while suspend bridge waits");
                check(TPipe_Manifold_resume(thread, manifold) == TPIPE_OK,
                      "resume Manifold from a second attached thread");
                check(pthread_join(worker, NULL) == 0 &&
                          args.attach_status == 0 && args.pause_status == TPIPE_OK,
                      "complete blocking Manifold pause after resume");
                check(TPipe_Manifold_getIsPaused(thread, manifold) == 0,
                      "observe Manifold resumed state");
            }
            check(TPipe_Manifold_release(thread, manifold) == TPIPE_OK,
                  "release Manifold state-route handle");
        }

        tpipe_handle_t builder = TPipe_ManifoldBuilder_create(thread);
        check(builder != 0, "create initial Manifold builder");
        if (builder != 0) {
            check(TPipe_PipelineDsl_builderApplyNamedJson(
                      thread, builder,
                      "[{\"method\":\"implementationPlan\",\"namedArgs\":{\"plan\":\"  builder guidance  \"}}]") == builder,
                  "configure Manifold builder implementation plan through named reflection bridge");
            check(TPipe_ManifoldBuilder_buildSuspend(thread, builder) == 0,
                  "reject suspend build from incomplete Manifold builder");
            check(TPipe_ManifoldBuilder_release(thread, builder) == TPIPE_OK,
                  "release incomplete Manifold builder");
        }

        tpipe_handle_t junction_builder = TPipe_JunctionBuilder_create(thread);
        check(junction_builder != 0, "create initial Junction builder");
        if (junction_builder != 0) {
            check(TPipe_JunctionBuilder_build(thread, junction_builder) == 0,
                  "reject synchronous build from incomplete Junction builder");
            check(TPipe_JunctionBuilder_release(thread, junction_builder) == TPIPE_OK,
                  "release incomplete Junction builder");
        }

        tpipe_handle_t grid_builder = TPipe_DistributionGridBuilder_create(thread);
        check(grid_builder != 0, "create initial DistributionGrid builder");
        if (grid_builder != 0) {
            check(TPipe_DistributionGridBuilder_buildSuspend(thread, grid_builder) == 0,
                  "reject suspend build from incomplete DistributionGrid builder");
            check(TPipe_DistributionGridBuilder_release(thread, grid_builder) == TPIPE_OK,
                  "release incomplete DistributionGrid builder");
        }
        check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
        check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    }

    check(graal_tear_down_isolate(thread) == 0, "tear down isolate");
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
