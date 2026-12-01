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
    if (shutdown_status != TPIPE_OK) {
        puts("Skipping finalization and isolate teardown because TPipe_shutdown failed.");
        return 0;
    }

    int finalize_status = TPipe_finalize(thread);
    check(finalize_status == TPIPE_OK, "finalize TPipe");
    if (finalize_status != TPIPE_OK) {
        puts("Skipping isolate teardown because TPipe_finalize failed.");
        return 0;
    }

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
        int teardown_status = graal_tear_down_isolate(thread);
        check(teardown_status == 0, "tear down isolate after TPipe_init failure");
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    tpipe_handle_t pipe = TPipe_OllamaPipe_create(thread);
    check(pipe != 0, "create OllamaPipe");
    if (pipe == 0) {
        finish_runtime(thread);
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    float value = -1.0f;
    int has_value = -1;
    int status = TPipe_OllamaPipe_getTypicalP(thread, pipe, &value, &has_value);
    check(status == TPIPE_OK, "read default nullable typicalP");
    check(status == TPIPE_OK && has_value == 0 && value == 0.0f,
          "default typicalP is null at the C boundary");

    status = TPipe_OllamaPipe_setTypicalP(thread, pipe, 0.75f, 1);
    check(status == TPIPE_OK, "set typicalP through the direct field ABI route");
    value = -1.0f;
    has_value = -1;
    status = TPipe_OllamaPipe_getTypicalP(thread, pipe, &value, &has_value);
    check(status == TPIPE_OK, "read directly set typicalP");
    check(status == TPIPE_OK && has_value == 1 && value == 0.75f,
          "direct typicalP setter preserves the non-null value");

    status = TPipe_OllamaPipe_setTypicalP(thread, pipe, 0.0f, 0);
    check(status == TPIPE_OK, "clear typicalP through the direct field ABI route");
    value = -1.0f;
    has_value = -1;
    status = TPipe_OllamaPipe_getTypicalP(thread, pipe, &value, &has_value);
    check(status == TPIPE_OK, "read cleared typicalP");
    check(status == TPIPE_OK && has_value == 0 && value == 0.0f,
          "clearing typicalP restores the JVM null state");

    status = TPipe_OllamaPipe_setTypicalP(thread, pipe, 0.5f, 1);
    check(status == TPIPE_OK, "set typicalP before invalid-handle check");
    status = TPipe_OllamaPipe_setTypicalP(thread, (tpipe_handle_t)-1, 0.5f, 1);
    check(status == TPIPE_ERR_INVALID_HANDLE, "reject invalid handle without changing ABI state");
    status = TPipe_OllamaPipe_getTypicalP(thread, pipe, &value, &has_value);
    check(status == TPIPE_OK && has_value == 1 && value == 0.5f,
          "invalid-handle setter leaves the valid pipe unchanged");

    status = TPipe_OllamaPipe_release(thread, pipe);
    check(status == TPIPE_OK, "release OllamaPipe");
    status = TPipe_OllamaPipe_getTypicalP(thread, pipe, &value, &has_value);
    check(status == TPIPE_ERR_INVALID_HANDLE, "reject stale handle after release");

    int runtime_status = finish_runtime(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 && runtime_status ? 0 : 1;
}
