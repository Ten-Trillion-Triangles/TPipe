#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*
 * Exercises TPipe_TraceAutoExporter_* — the per-path trace write-lock
 * coordinator. The exportWithCallback route demonstrates the
 * C-side function-binding pattern: the write closure is held on the C
 * side as a registered VOID_STRING lambda and routed back into the
 * bridge, invoked inside the per-path lock.
 */

static int checks;
static int failures;
static int lambda_invocations;
static char lambda_last_payload[512];

static void check(int condition, const char* description) {
    ++checks;
    if (condition) {
        printf("PASS: %s\n", description);
    } else {
        printf("FAIL: %s\n", description);
        ++failures;
    }
}

/* The C-side write closure: fires when the exporter invokes the
 * registered lambda inside the per-path lock. */
static void write_action_callback(uint64_t user_data, const char* payload, size_t payload_len) {
    (void) user_data;
    ++lambda_invocations;
    if (payload != NULL && payload_len > 0 && payload_len < sizeof(lambda_last_payload)) {
        memcpy(lambda_last_payload, payload, payload_len);
        lambda_last_payload[payload_len] = '\0';
    }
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

    /* Handle lifecycle: create + default both return live handles. */
    int64_t custom = TPipe_TraceAutoExporter_create(thread);
    check(custom != 0, "a created exporter handle is non-null");
    int64_t dflt = TPipe_TraceAutoExporter_default(thread);
    check(dflt != 0, "the default exporter handle is non-null");

    /* The default-write overload serializes per target path. */
    const char* target = "/tmp/tpipe_abi_trace_auto_exporter.json";
    check(
        TPipe_TraceAutoExporter_export(
            thread, custom, target, "{\"pipeline\":\"p1\"}") == TPIPE_OK,
        "export via the default write strategy succeeds");

    /* The callback overload holds the closure on the C side. */
    tpipe_callback_token_t token = TPipe_RegisterLambda(
        thread, TPIPE_CALLBACK_KIND_VOID_STRING,
        (void (*)(void)) write_action_callback, NULL);
    check(token != 0, "register the C-side write closure");
    int rc = TPipe_TraceAutoExporter_exportWithCallback(
        thread, custom, target, "{\"pipeline\":\"p2\"}", token);
    check(rc == TPIPE_OK, "export with the C-bound write closure succeeds");
    check(lambda_invocations >= 1, "the C-side lambda was invoked by the exporter");
    check(strstr(lambda_last_payload, "p2") != NULL, "the closure received the report payload");
    check(TPipe_UnregisterLambda(thread, token) == TPIPE_OK, "release the C-side closure");

    /* A zero callback token rejects cleanly. */
    check(
        TPipe_TraceAutoExporter_exportWithCallback(
            thread, custom, target, "{}", 0) == -3,
        "a missing callback token rejects");

    check(TPipe_TraceAutoExporter_release(thread, custom) == TPIPE_OK, "release the created exporter");
    check(TPipe_TraceAutoExporter_release(thread, custom) == -2, "a released handle rejects re-release");
    check(TPipe_TraceAutoExporter_release(thread, dflt) == TPIPE_OK, "release the default exporter");

    int shutdown_rc = TPipe_shutdown(thread);
    int finalize_rc = TPipe_finalize(thread);
    check(shutdown_rc == TPIPE_OK, "shutdown TPipe");
    check(finalize_rc == TPIPE_OK, "finalize TPipe");
    graal_tear_down_isolate(thread);

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
