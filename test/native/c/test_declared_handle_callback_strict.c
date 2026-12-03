#include "graalvm_abi.h"

#include <stdio.h>
#include <string.h>

static int failures = 0;

static void check(int condition, const char* label) {
    if (condition) {
        printf("PASS: %s\n", label);
    } else {
        printf("FAIL: %s\n", label);
        failures++;
    }
}

static void callback_stub(void) {
}

static void result_deallocator(void* result, void* user_data) {
    (void)result;
    (void)user_data;
}

static int finish_runtime(graal_isolatethread_t* thread) {
    int status = TPipe_shutdown(thread);
    check(status == TPIPE_OK, "strict probe shutdown");
    status = TPipe_finalize(thread);
    check(status == TPIPE_OK, "strict probe finalize");
    status = graal_tear_down_isolate(thread);
    check(status == 0, "strict probe isolate teardown");
    return failures == 0;
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int status = graal_create_isolate(NULL, NULL, &thread);
    if (status != 0 || thread == NULL) {
        fprintf(stderr, "FAIL: create isolate status=%d\n", status);
        return 1;
    }

    status = TPipe_init(thread, NULL);
    if (status != TPIPE_OK) {
        fprintf(stderr, "FAIL: init status=%d\n", status);
        graal_detach_all_threads_and_tear_down_isolate(thread);
        return 1;
    }

    tpipe_handle_t settings = TPipe_Util_deserializeHandleForClass(
        thread,
        "com.TTT.Pipe.TokenBudgetSettings",
        "{\"maxTokens\":321}",
        0);
    check(settings != 0, "declared-class deserialize returns a retained handle");

    char field[128] = {0};
    int field_size = (int)sizeof(field);
    status = settings == 0 ? TPIPE_ERR_INVALID_HANDLE
                            : TPipe_Util_getDeclaredHandleFieldJson(
                                  thread, settings, "maxTokens", field, &field_size);
    check(status == TPIPE_OK && strstr(field, "321") != NULL,
          "declared-class field getter preserves serializer context");

    status = settings == 0 ? TPIPE_ERR_INVALID_HANDLE
                            : TPipe_Util_setDeclaredHandleFieldJson(
                                  thread, settings, "maxTokens", "654");
    check(status == TPIPE_OK, "declared-class mutable field setter succeeds");

    char serialized[1024] = {0};
    int serialized_size = (int)sizeof(serialized);
    status = settings == 0 ? TPIPE_ERR_INVALID_HANDLE
                            : TPipe_Util_serializeDeclaredHandle(
                                  thread, settings, 1, serialized, &serialized_size);
    check(status == TPIPE_OK && strstr(serialized, "654") != NULL,
          "declared-class serializer observes the ABI-side mutation");

    if (settings != 0) {
        status = TPipe_Util_releaseAnyHandle(thread, settings);
        check(status == TPIPE_OK, "declared-class handle release");
    }

    tpipe_callback_token_t unknown = TPipe_RegisterLambda(
        thread, 12345, (void (*)(void))callback_stub, NULL);
    check(unknown == 0, "unknown callback discriminator is rejected");
    const char* error = TPipe_getLastError(thread);
    check(error != NULL && strstr(error, "-5") != NULL,
          "unknown callback discriminator sets INVALID_ARGUMENT");

    tpipe_callback_token_t wrong_deallocator = TPipe_RegisterLambdaWithResultDeallocator(
        thread,
        TPIPE_CALLBACK_KIND_STREAMING_TEXT,
        (void (*)(void))callback_stub,
        NULL,
        result_deallocator);
    check(wrong_deallocator == 0,
          "custom result deallocator is rejected for non-string callbacks");

    tpipe_callback_token_t valid_deallocator = TPipe_RegisterLambdaWithResultDeallocator(
        thread,
        TPIPE_CALLBACK_KIND_STRING_STRING,
        (void (*)(void))callback_stub,
        NULL,
        result_deallocator);
    check(valid_deallocator != 0,
          "custom result deallocator registers for string callbacks");
    if (valid_deallocator != 0) {
        check(TPipe_ReleaseLambda(thread, valid_deallocator) == 1,
              "custom-deallocator callback release");
    }

    return finish_runtime(thread) ? 0 : 1;
}
