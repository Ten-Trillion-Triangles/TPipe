#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*
 * Exercises TPipe_AgentCore_EvalMemoryValues_normalize, which drives
 * AgentCore's evaluation / memory value types so the C side reproduces the
 * JVM's exact smithy Document round-trip, nullable-field filling, and
 * required-field validation.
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
    int status = TPipe_AgentCore_EvalMemoryValues_normalize(thread, doc, NULL, &required);
    check(status == TPIPE_OK && required > 0, description);
    if (status != TPIPE_OK || required <= 0) {
        return NULL;
    }

    char* result = (char*) calloc((size_t) required, 1);
    check(result != NULL, "allocate normalize output buffer");
    if (result == NULL) {
        return NULL;
    }

    int capacity = required;
    status =
        TPipe_AgentCore_EvalMemoryValues_normalize(thread, doc, result, &capacity);
    check(status == TPIPE_OK && capacity == required,
          "read normalize output through sized C output buffer");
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

    /* simulationTurn: nested-JSON Document input round-trips losslessly. */
    char* out =
        read_norm(thread,
                  "{\"op\":\"simulationTurn\",\"input\":{\"a\":1,\"b\":\"x\","
                  "\"nested\":{\"c\":[1,2]}},\"stop\":true,\"metadata\":{\"k\":\"v\"}}",
                  "query simulationTurn size");
    if (out != NULL) {
        check(strstr(out, "\"input\":{\"a\":1,\"b\":\"x\",\"nested\":{\"c\":[1,2]}}") != NULL,
              "the nested Document input round-trips as JSON");
        check(strstr(out, "\"stop\":true") != NULL, "the supplied stop flag wins");
        check(strstr(out, "\"metadata\":{\"k\":\"v\"}") != NULL, "the metadata map round-trips");
        free(out);
    }
    /* A scalar Document input round-trips as a JSON scalar. */
    out = read_norm(thread, "{\"op\":\"simulationTurn\",\"input\":\"plain\"}",
                    "query simulationTurn scalar size");
    if (out != NULL) {
        check(strstr(out, "\"input\":\"plain\"") != NULL, "a scalar Document input round-trips");
        check(strstr(out, "\"stop\":false") != NULL, "the default stop flag is false");
        check(strstr(out, "\"metadata\":{}") != NULL, "the default metadata map is empty");
        free(out);
    }

    /* simulationContext: scenario Document + prior-turns array round-trip. */
    out =
        read_norm(thread,
                  "{\"op\":\"simulationContext\",\"scenario\":{\"s\":true},"
                  "\"turnIndex\":2,\"priorTurns\":[{\"t\":1},[]]}",
                  "query simulationContext size");
    if (out != NULL) {
        check(strstr(out, "\"scenario\":{\"s\":true}") != NULL, "the scenario Document round-trips");
        check(strstr(out, "\"turnIndex\":2") != NULL, "the turn index round-trips");
        check(strstr(out, "\"priorTurns\":[{\"t\":1},[]]") != NULL, "the prior-turns Document array round-trips");
        free(out);
    }

    /* simulationResult: per-turn Documents + defaults for omitted stop/metadata. */
    out =
        read_norm(thread,
                  "{\"op\":\"simulationResult\",\"scenario\":{\"goal\":\"win\"},"
                  "\"turns\":[{\"input\":{\"u\":1}},{\"input\":\"two\",\"stop\":true,"
                  "\"metadata\":{\"m\":\"n\"}}],\"stoppedBy\":\"exhausted\"}",
                  "query simulationResult size");
    if (out != NULL) {
        check(strstr(out, "\"stoppedBy\":\"exhausted\"") != NULL, "the stop reason round-trips");
        check(strstr(out, "\"input\":{\"u\":1}") != NULL, "turn-0 Document input round-trips");
        check(strstr(out, "\"input\":\"two\"") != NULL, "turn-1 Document input round-trips");
        check(strstr(out, "\"metadata\":{\"m\":\"n\"}") != NULL, "turn-1 metadata round-trips");
        free(out);
    }

    /* datasetExecution: nullable ids + optional Document output. */
    out =
        read_norm(thread,
                  "{\"op\":\"datasetExecution\",\"traceId\":\"t-1\",\"sessionId\":\"s-1\","
                  "\"output\":{\"rows\":[1,2,3]}}",
                  "query datasetExecution size");
    if (out != NULL) {
        check(strstr(out, "\"traceId\":\"t-1\"") != NULL, "the trace id round-trips");
        check(strstr(out, "\"sessionId\":\"s-1\"") != NULL, "the session id round-trips");
        check(strstr(out, "\"output\":{\"rows\":[1,2,3]}") != NULL, "the Document output round-trips");
        free(out);
    }
    out = read_norm(thread, "{\"op\":\"datasetExecution\"}",
                    "query datasetExecution empty size");
    if (out != NULL) {
        check(strstr(out, "\"traceId\":null") != NULL, "an omitted trace id stays null");
        check(strstr(out, "\"sessionId\":null") != NULL, "an omitted session id stays null");
        check(strstr(out, "\"output\":null") != NULL, "an omitted output stays null");
        free(out);
    }

    /* memoryRecordFailure: nullable record fields. */
    out =
        read_norm(thread,
                  "{\"op\":\"memoryRecordFailure\",\"recordId\":\"rec-1\","
                  "\"status\":\"FAILED\",\"message\":\"boom\"}",
                  "query memoryRecordFailure size");
    if (out != NULL) {
        check(strstr(out, "\"recordId\":\"rec-1\"") != NULL, "the record id round-trips");
        check(strstr(out, "\"status\":\"FAILED\"") != NULL, "the status round-trips");
        check(strstr(out, "\"message\":\"boom\"") != NULL, "the message round-trips");
        free(out);
    }
    out = read_norm(thread, "{\"op\":\"memoryRecordFailure\",\"recordId\":\"rec-2\"}",
                    "query memoryRecordFailure partial size");
    if (out != NULL) {
        check(strstr(out, "\"recordId\":\"rec-2\"") != NULL, "the supplied record id wins");
        check(strstr(out, "\"status\":null") != NULL, "the omitted status stays null");
        check(strstr(out, "\"message\":null") != NULL, "the omitted message stays null");
        free(out);
    }

    /* unknown op and null document reject. */
    int size = 0;
    int rc = TPipe_AgentCore_EvalMemoryValues_normalize(thread, "{\"op\":\"nope\"}", NULL, &size);
    check(rc == -1, "an unknown op rejects with the route error");
    rc = TPipe_AgentCore_EvalMemoryValues_normalize(thread, NULL, NULL, &size);
    check(rc == TPIPE_ERR_NULL_ARGUMENT, "a null document rejects with NULL_ARGUMENT");

    int shutdown_rc = TPipe_shutdown(thread);
    int finalize_rc = TPipe_finalize(thread);
    check(shutdown_rc == TPIPE_OK, "shutdown TPipe");
    check(finalize_rc == TPIPE_OK, "finalize TPipe");
    graal_tear_down_isolate(thread);

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
