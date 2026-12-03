#include "graalvm_abi.h"

#include <stdio.h>
#include <string.h>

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

    tpipe_handle_t pipe = TPipe_Pipe_create(thread);
    check(pipe != 0, "create Pipe for builder routes");
    if (pipe == 0) {
        finish_runtime(thread);
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    /* ProviderName.Gpt is ordinal 3 in the enum. */
    check(TPipe_Pipe_setProviderOrdinal(thread, pipe, 3) == TPIPE_OK,
          "set provider ordinal Gpt");
    check(TPipe_Pipe_getProvider(thread, pipe) == 3,
          "provider getter reports Gpt");
    check(TPipe_Pipe_setProviderOrdinal(thread, pipe, 99999) == TPIPE_ERR_INVALID_ARGUMENT,
          "out-of-range provider ordinal rejected");

    check(TPipe_Pipe_setReasoning(thread, pipe) == TPIPE_OK,
          "no-arg reasoning builder");
    check(TPipe_Pipe_setReasoningTokens(thread, pipe, 1234) == TPIPE_OK,
          "token reasoning builder");
    check(TPipe_Pipe_setReasoningCustomJson(thread, pipe, "think hard about it") == TPIPE_OK,
          "custom reasoning builder");

    /* ConverseRole.user is ordinal 2. */
    check(TPipe_Pipe_wrapContentWithConverseOrdinal(thread, pipe, 2) == TPIPE_OK,
          "wrap content with converse role user");
    check(TPipe_Pipe_wrapContentWithConverseOrdinal(thread, pipe, 99999) == TPIPE_OK,
          "unknown converse role falls back to agent");

    check(TPipe_Pipe_autoInjectContextJson(thread, pipe, "always remember project context") == TPIPE_OK,
          "auto-inject context builder");
    check(TPipe_Pipe_autoTruncateContext(thread, pipe, 1, 0) == TPIPE_OK,
          "auto-truncate fill mode");
    check(TPipe_Pipe_autoTruncateContext(thread, pipe, 0, 1) == TPIPE_OK,
          "auto-truncate fill-and-split mode");
    check(TPipe_Pipe_autoTruncateContext(thread, pipe, 0, 0) == TPIPE_OK,
          "auto-truncate plain mode");

    check(TPipe_Pipe_release(thread, pipe) == TPIPE_OK, "release Pipe");

    int ok = finish_runtime(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return (failures == 0 && ok) ? 0 : 1;
}
