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
    int successful = 1;
    int shutdown_status = TPipe_shutdown(thread);
    check(shutdown_status == TPIPE_OK, "shutdown TPipe");
    if (shutdown_status != TPIPE_OK) {
        successful = 0;
    }

    if (shutdown_status == TPIPE_OK) {
        int finalize_status = TPipe_finalize(thread);
        check(finalize_status == TPIPE_OK, "finalize TPipe");
        if (finalize_status != TPIPE_OK) {
            successful = 0;
        }
    } else {
        check(0, "finalize TPipe only after successful shutdown");
    }

    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");
    if (teardown_status != 0) {
        successful = 0;
    }
    return successful;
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
        int teardown_status = graal_tear_down_isolate(thread);
        check(teardown_status == 0, "tear down isolate after TPipe_init failure");
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    tpipe_handle_t source = TPipe_TokenBudgetSettings_create(thread);
    check(source != 0, "create TokenBudgetSettings source");
    if (source == 0) {
        finish_runtime(thread);
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    check(TPipe_TokenBudgetSettings_setMaxTokens(thread, source, 123, 1) == TPIPE_OK,
          "set source maxTokens");
    check(TPipe_TokenBudgetSettings_getLoreBookTokenAccounting(thread, source) == 0,
          "TokenBudgetSettings deepCopy source keeps ValueOnly default");
    check(TPipe_TokenBudgetSettings_setLoreBookTokenAccounting(thread, source, 2) == TPIPE_OK,
          "set source LoreBook accounting before deepCopy");

    tpipe_handle_t erased_alias = TPipe_Util_deepCopyHandleAs(thread, source, "java.lang.Object");
    check(erased_alias == source,
          "declared java.lang.Object deepCopy preserves the original JVM alias");

    tpipe_handle_t concrete_copy = TPipe_Util_deepCopyHandleAs(
        thread, source, "com.TTT.Pipe.TokenBudgetSettings");
    check(concrete_copy != 0 && concrete_copy != source,
          "declared TokenBudgetSettings deepCopy creates a distinct handle");
    if (concrete_copy != 0 && concrete_copy != source) {
        check(TPipe_TokenBudgetSettings_getMaxTokens(thread, concrete_copy) == 123,
              "concrete copy starts with the source value");
        check(TPipe_TokenBudgetSettings_getLoreBookTokenAccounting(thread, concrete_copy) == 2,
              "concrete copy preserves FullContextSerialized accounting");
    }

    check(TPipe_TokenBudgetSettings_setMaxTokens(thread, source, 456, 1) == TPIPE_OK,
          "mutate source after deep-copy calls");
    check(TPipe_TokenBudgetSettings_getMaxTokens(thread, source) == 456,
          "source retains its new value");
    check(TPipe_TokenBudgetSettings_setLoreBookTokenAccounting(thread, source, 1) == TPIPE_OK,
          "mutate source LoreBook accounting after deepCopy calls");
    check(erased_alias == source &&
              TPipe_TokenBudgetSettings_getMaxTokens(thread, erased_alias) == 456,
          "erased-root result aliases source mutations");
    check(erased_alias == source &&
              TPipe_TokenBudgetSettings_getLoreBookTokenAccounting(thread, erased_alias) == 1,
          "erased-root result aliases LoreBook accounting mutations");
    check(concrete_copy != 0 && concrete_copy != source &&
              TPipe_TokenBudgetSettings_getMaxTokens(thread, concrete_copy) == 123,
          "concrete-root copy remains detached from source mutations");
    check(concrete_copy != 0 && concrete_copy != source &&
              TPipe_TokenBudgetSettings_getLoreBookTokenAccounting(thread, concrete_copy) == 2,
          "concrete-root copy retains its detached LoreBook accounting policy");

    check(TPipe_Util_deepCopyHandleAs(thread, source, NULL) == 0,
          "null declared root fails without manufacturing a copy");
    check(TPipe_Util_deepCopyHandleAs(thread, source, "java.lang.String") == 0,
          "incompatible declared root fails without manufacturing a copy");
    check(TPipe_Util_deepCopyHandleAs(thread, source, "abi.missing.DeepCopyRoot") == 0,
          "unavailable declared root fails without manufacturing a copy");

    if (concrete_copy != 0 && concrete_copy != source) {
        check(TPipe_TokenBudgetSettings_release(thread, concrete_copy) == TPIPE_OK,
              "release detached concrete copy once");
    }
    check(TPipe_TokenBudgetSettings_release(thread, erased_alias) == TPIPE_OK,
          "release retained erased-root alias reference");
    check(TPipe_TokenBudgetSettings_getMaxTokens(thread, source) == 456,
          "source remains live after releasing erased-root alias");
    check(TPipe_TokenBudgetSettings_release(thread, source) == TPIPE_OK,
          "release original source reference");
    check(TPipe_TokenBudgetSettings_getMaxTokens(thread, erased_alias) == TPIPE_ERR_INVALID_HANDLE,
          "erased-root alias becomes stale with its source handle");

    int runtime_status = finish_runtime(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 && runtime_status ? 0 : 1;
}
