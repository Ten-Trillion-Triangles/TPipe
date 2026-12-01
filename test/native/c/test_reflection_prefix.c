#include "graalvm_abi.h"

#include <stdio.h>

extern int TPipeAbiTest_customReflectionDeepCopy(graal_isolatethread_t* thread);

static int finish_runtime(graal_isolatethread_t* thread) {
    int shutdown_status = TPipe_shutdown(thread);
    if (shutdown_status != TPIPE_OK) {
        fprintf(stderr, "FAIL: TPipe_shutdown returned %d; skipping finalize and isolate teardown\n",
                shutdown_status);
        return 0;
    }

    int finalize_status = TPipe_finalize(thread);
    if (finalize_status != TPIPE_OK) {
        fprintf(stderr, "FAIL: TPipe_finalize returned %d; skipping isolate teardown\n",
                finalize_status);
        return 0;
    }

    int teardown_status = graal_tear_down_isolate(thread);
    if (teardown_status != 0) {
        fprintf(stderr, "FAIL: graal_tear_down_isolate returned %d\n", teardown_status);
        return 0;
    }
    return 1;
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    if (isolate_status != 0 || thread == NULL) {
        fprintf(stderr, "FAIL: could not create the GraalVM isolate (status=%d)\n", isolate_status);
        return 1;
    }

    int init_status = TPipe_init(thread, NULL);
    if (init_status != TPIPE_OK) {
        fprintf(stderr, "FAIL: TPipe_init returned %d\n", init_status);
        graal_detach_all_threads_and_tear_down_isolate(thread);
        return 1;
    }

    int test_status = TPipeAbiTest_customReflectionDeepCopy(thread);
    int declared_root_status = 0;
    tpipe_handle_t budget = TPipe_TokenBudgetSettings_create(thread);
    if (budget == 0 || TPipe_TokenBudgetSettings_setMaxTokens(thread, budget, 123, 1) != TPIPE_OK) {
        fprintf(stderr, "FAIL: could not prepare TokenBudgetSettings for declared-root deep-copy probe\n");
        declared_root_status = 1;
    } else {
        tpipe_handle_t erased_alias = TPipe_Util_deepCopyHandleAs(thread, budget, "java.lang.Object");
        tpipe_handle_t declared_copy = TPipe_Util_deepCopyHandleAs(
            thread, budget, "com.TTT.Pipe.TokenBudgetSettings");
        if (erased_alias == budget) {
            puts("PASS: C deep-copy with java.lang.Object root returns the original handle");
        } else {
            fprintf(stderr, "FAIL: declared Any root returned handle %llu instead of alias %llu\n",
                    (unsigned long long)erased_alias, (unsigned long long)budget);
            declared_root_status = 1;
        }
        if (declared_copy == 0 || declared_copy == budget ||
            TPipe_TokenBudgetSettings_getMaxTokens(thread, declared_copy) != 123) {
            fprintf(stderr, "FAIL: concrete declared-root copy was not independent\n");
            declared_root_status = 1;
        }
        int source_update_status = TPipe_TokenBudgetSettings_setMaxTokens(thread, budget, 456, 1);
        int updated_source_value = TPipe_TokenBudgetSettings_getMaxTokens(thread, budget);
        int updated_alias_value = erased_alias == 0
            ? -1
            : TPipe_TokenBudgetSettings_getMaxTokens(thread, erased_alias);
        int updated_copy_value = declared_copy == 0
            ? -1
            : TPipe_TokenBudgetSettings_getMaxTokens(thread, declared_copy);
        if (source_update_status == TPIPE_OK && updated_source_value == 456) {
            puts("PASS: C deep-copy source mutation succeeds and reads back");
        } else {
            fprintf(stderr, "FAIL: source mutation status=%d value=%d\n",
                    source_update_status, updated_source_value);
            declared_root_status = 1;
        }
        if (erased_alias == budget && updated_alias_value == 456) {
            puts("PASS: C deep-copy with java.lang.Object root preserves JVM erased alias behavior");
        } else {
            fprintf(stderr, "FAIL: erased-root alias value=%d (expected 456)\n", updated_alias_value);
            declared_root_status = 1;
        }
        if (declared_copy != 0 && declared_copy != budget && updated_copy_value == 123) {
            puts("PASS: C deep-copy with concrete data-class root remains detached");
        } else {
            fprintf(stderr, "FAIL: declared-root copy value=%d after source mutation (expected 123)\n",
                    updated_copy_value);
            declared_root_status = 1;
        }
        if (declared_copy != 0 && declared_copy != budget) {
            if (TPipe_TokenBudgetSettings_release(thread, declared_copy) != TPIPE_OK) {
                fprintf(stderr, "FAIL: could not release declared-root copy\n");
                declared_root_status = 1;
            }
        }
        if (erased_alias != 0 && erased_alias != budget && erased_alias != declared_copy) {
            if (TPipe_TokenBudgetSettings_release(thread, erased_alias) != TPIPE_OK) {
                fprintf(stderr, "FAIL: could not release unexpected erased-root handle\n");
                declared_root_status = 1;
            }
        }
        if (erased_alias == budget) {
            if (TPipe_TokenBudgetSettings_release(thread, erased_alias) != TPIPE_OK ||
                TPipe_TokenBudgetSettings_getMaxTokens(thread, budget) != 456) {
                fprintf(stderr, "FAIL: releasing retained erased-root alias invalidated the source\n");
                declared_root_status = 1;
            } else {
                puts("PASS: retained erased-root alias release leaves the source live");
            }
        }
    }
    if (budget != 0) {
        if (TPipe_TokenBudgetSettings_release(thread, budget) != TPIPE_OK) {
            fprintf(stderr, "FAIL: could not release declared-root source\n");
            declared_root_status = 1;
        }
    }
    int runtime_status = finish_runtime(thread);
    if (test_status != 0 || declared_root_status != 0 || runtime_status == 0) {
        fprintf(stderr, "FAIL: reflection probe=%d, declared-root probe=%d, runtime cleanup=%d\n",
                test_status, declared_root_status, runtime_status);
        return 1;
    }

    puts("PASS: configured embedding-prefix reflection and declared-root C deep-copy");
    return 0;
}
