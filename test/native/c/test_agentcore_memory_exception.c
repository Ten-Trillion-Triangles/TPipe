#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*
 * Exercises TPipe_AgentCore_MemoryException_normalize, which drives
 * AgentCore's AgentCoreMemoryRecordFailure value type and the
 * AgentCoreMemoryBackendException structured batch failure through
 * their real constructors, so the C side reproduces the JVM's exact
 * faithful buildString summary.
 */

static int checks;
static int failures;

static void check(int condition, const char* description) {
    ++checks;
    if (condition) {
        printf("PASS: %s\n", description);
    } else {
        printf("FAIL: %s\n", description);
        ++failures;
    }
}

static char* read_norm(graal_isolatethread_t* thread, const char* doc, const char* description) {
    int required = 0;
    int status = TPipe_AgentCore_MemoryException_normalize(thread, doc, NULL, &required);
    check(status == TPIPE_OK && required > 0, description);
    if (status != TPIPE_OK || required <= 0) {
        return NULL;
    }

    char* result = (char*) calloc((size_t) required, 1);
    check(result != NULL, "allocate output buffer");
    if (result == NULL) {
        return NULL;
    }

    int capacity = required;
    status = TPipe_AgentCore_MemoryException_normalize(thread, doc, result, &capacity);
    check(status == TPIPE_OK && capacity == required,
          "read output through sized C buffer");
    if (status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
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

    char* out = read_norm(
        thread,
        "{\"op\":\"recordFailure\",\"recordId\":\"r-1\",\"status\":\"NOT_FOUND\",\"message\":\"missing\"}",
        "query record failure size");
    if (out != NULL) {
        check(strstr(out, "\"recordId\":\"r-1\"") != NULL, "the record id round-trips");
        check(strstr(out, "\"status\":\"NOT_FOUND\"") != NULL, "the status round-trips");
        check(strstr(out, "\"message\":\"missing\"") != NULL, "the message round-trips");
        free(out);
    }

    out = read_norm(
        thread,
        "{\"op\":\"recordFailure\"}",
        "query empty record failure size");
    if (out != NULL) {
        check(strstr(out, "\"recordId\":null") != NULL, "an omitted record id stays null");
        check(strstr(out, "\"status\":null") != NULL, "an omitted status stays null");
        free(out);
    }

    out = read_norm(
        thread,
        "{\"op\":\"backendException\",\"operation\":\"deleteRecords\",\"failures\":["
        "{\"recordId\":\"r-1\",\"status\":\"CONFLICT\",\"message\":\"locked\"},"
        "{\"recordId\":\"r-2\"}]}",
        "query backend exception size");
    if (out != NULL) {
        check(strstr(out, "\"operation\":\"deleteRecords\"") != NULL, "the operation round-trips");
        check(strstr(out, "\"failureCount\":2") != NULL, "the failure count is emitted");
        check(strstr(out, "AgentCore Memory deleteRecords failed for 2 record(s):") != NULL,
              "the faithful buildString summary is reproduced");
        free(out);
    }

    int size = 0;
    int rc = TPipe_AgentCore_MemoryException_normalize(
        thread, "{\"op\":\"backendException\"}", NULL, &size);
    check(rc == -1, "an incomplete backend exception rejects with the route error");

    rc = TPipe_AgentCore_MemoryException_normalize(thread, "{\"op\":\"nope\"}", NULL, &size);
    check(rc == -1, "an unknown op rejects with the route error");

    rc = TPipe_AgentCore_MemoryException_normalize(thread, NULL, NULL, &size);
    check(rc == TPIPE_ERR_NULL_ARGUMENT, "a null document rejects with NULL_ARGUMENT");

    int shutdown_rc = TPipe_shutdown(thread);
    int finalize_rc = TPipe_finalize(thread);
    check(shutdown_rc == TPIPE_OK, "shutdown TPipe");
    check(finalize_rc == TPIPE_OK, "finalize TPipe");
    graal_tear_down_isolate(thread);

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
