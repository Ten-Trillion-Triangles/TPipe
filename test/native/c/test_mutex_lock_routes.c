#include "graalvm_abi.h"

#include <stdio.h>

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

static void test_context_bank_mutexes(graal_isolatethread_t* thread) {
    tpipe_handle_t handles[] = {
        TPipe_ContextBank_getSwapMutexHandle(thread),
        TPipe_ContextBank_getBankMutexHandle(thread),
        TPipe_ContextBank_getTodoMutexHandle(thread),
    };
    for (int index = 0; index < 3; ++index) {
        char description[128];
        snprintf(description, sizeof(description), "get ContextBank mutex %d", index);
        check(handles[index] != 0, description);
        if (handles[index] == 0) continue;
        int64_t owner = INT64_C(2001) + index;
        check(TPipe_ContextBankMutex_lock(thread, handles[index], owner) == TPIPE_OK,
              "ContextBankMutex lock");
        check(TPipe_ContextBankMutex_holdsLock(thread, handles[index], owner) == 1,
              "ContextBankMutex holds lock after lock");
        check(TPipe_ContextBankMutex_unlock(thread, handles[index], owner) == TPIPE_OK,
              "ContextBankMutex unlock after lock");
        check(TPipe_ContextBankMutex_release(thread, handles[index]) == TPIPE_OK,
              "release ContextBank mutex handle");
    }
}

static void test_context_lock_mutex(graal_isolatethread_t* thread) {
    tpipe_handle_t mutex = TPipe_ContextLock_getLockMutexHandle(thread);
    check(mutex != 0, "get ContextLock mutex");
    if (mutex == 0) return;
    check(TPipe_ContextLockMutex_lock(thread, mutex, 2101ULL) == TPIPE_OK,
          "ContextLockMutex lock");
    check(TPipe_ContextLockMutex_holdsLock(thread, mutex, 2101ULL) == 1,
          "ContextLockMutex holds lock after lock");
    check(TPipe_ContextLockMutex_unlock(thread, mutex, 2101ULL) == TPIPE_OK,
          "ContextLockMutex unlock after lock");
    check(TPipe_ContextLockMutex_release(thread, mutex) == TPIPE_OK,
          "release ContextLock mutex handle");
}

static void test_metadata_mutex(graal_isolatethread_t* thread) {
    tpipe_handle_t mutex = TPipe_MetadataBank_getBankMutexHandle(thread);
    check(mutex != 0, "get MetadataBank mutex");
    if (mutex == 0) return;
    check(TPipe_MetadataBankMutex_lock(thread, mutex, 2201ULL) == TPIPE_OK,
          "MetadataBankMutex lock");
    check(TPipe_MetadataBankMutex_holdsLock(thread, mutex, 2201ULL) == 1,
          "MetadataBankMutex holds lock after lock");
    check(TPipe_MetadataBankMutex_unlock(thread, mutex, 2201ULL) == TPIPE_OK,
          "MetadataBankMutex unlock after lock");
    check(TPipe_MetadataBankMutex_release(thread, mutex) == TPIPE_OK,
          "release MetadataBank mutex handle");
}

static void test_pump_station_mutex(graal_isolatethread_t* thread) {
    tpipe_handle_t station = TPipe_PumpStation_create(thread);
    check(station != 0, "create PumpStation for mutex lock");
    if (station == 0) return;
    tpipe_handle_t mutex = TPipe_PumpStation_getLorebookMutexHandle(thread, station);
    check(mutex != 0, "get PumpStation lorebook mutex");
    if (mutex != 0) {
        check(TPipe_PumpStationMutex_lock(thread, mutex, 2301ULL) == TPIPE_OK,
              "PumpStationMutex lock");
        check(TPipe_PumpStationMutex_holdsLock(thread, mutex, 2301ULL) == 1,
              "PumpStationMutex holds lock after lock");
        check(TPipe_PumpStationMutex_unlock(thread, mutex, 2301ULL) == TPIPE_OK,
              "PumpStationMutex unlock after lock");
    }
    check(TPipe_PumpStation_release(thread, station) == TPIPE_OK,
          "release PumpStation after mutex lock");
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) return 1;
    int init_status = TPipe_init(thread, NULL);
    check(init_status == TPIPE_OK, "initialize TPipe");
    if (init_status == TPIPE_OK) {
        test_context_bank_mutexes(thread);
        test_context_lock_mutex(thread);
        test_metadata_mutex(thread);
        test_pump_station_mutex(thread);
        check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
        check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    }
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
