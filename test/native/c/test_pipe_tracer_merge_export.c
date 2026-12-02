#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <inttypes.h>

/*
 * Exercises the two remaining PipeTracer public methods that had no
 * dedicated C route:
 *   - TPipe_PipeTracer_mergeTraceJson (PipeTracer.mergeTrace)
 *   - TPipe_PipeTracer_exportTrace    (PipeTracer.exportTrace, the
 *     TraceVisualizer format dispatcher: JSON/HTML/MARKDOWN/CONSOLE)
 *
 * Conventions mirror test_tpipe_abi.c: enable + startTrace +
 * addEventJson seed the stream, then merge appends and export renders.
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

static int has_str(const char* haystack, const char* needle) {
    return haystack != NULL && strstr(haystack, needle) != NULL;
}

static const char* EVENT_A =
    "{\"id\":\"a1\",\"timestamp\":1,\"pipeId\":\"tp\",\"pipeName\":\"TracePipe\","
    "\"eventType\":\"PIPE_START\",\"phase\":\"INITIALIZATION\"}";
static const char* EVENT_B_ARRAY = "["
    "{\"id\":\"b1\",\"timestamp\":2,\"pipeId\":\"tp\",\"pipeName\":\"TracePipe\","
    "\"eventType\":\"PIPE_SUCCESS\",\"phase\":\"POST_PROCESSING\"}]";

/* Two-phase string read: query the required size, then read the payload. */
static char* read_export(graal_isolatethread_t* thread, const char* pipe_id, int format_ordinal, const char* description) {
    int required = 0;
    int status = TPipe_PipeTracer_exportTrace(thread, pipe_id, format_ordinal, NULL, &required);
    check(status == TPIPE_OK && required > 0, description);
    if (status != TPIPE_OK || required <= 0) {
        return NULL;
    }
    char* result = (char*) calloc((size_t) required, 1);
    check(result != NULL, "allocate export output buffer");
    if (result == NULL) {
        return NULL;
    }
    int capacity = required;
    status = TPipe_PipeTracer_exportTrace(thread, pipe_id, format_ordinal, result, &capacity);
    check(status == TPIPE_OK && capacity == required, "read export output through sized C output buffer");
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

    const char* pipe_id = "abi-trace-merge-export";

    check(TPipe_PipeTracer_enable(thread) == TPIPE_OK, "enable PipeTracer");
    check(TPipe_PipeTracer_startTrace(thread, pipe_id) == TPIPE_OK, "start trace for the pipeline");
    check(TPipe_PipeTracer_addEventJson(thread, pipe_id, EVENT_A) == TPIPE_OK, "add first event");

    int count = TPipe_PipeTracer_getTraceEventCount(thread, pipe_id);
    check(count == 1, "one event after addEvent");

    check(TPipe_PipeTracer_mergeTraceJson(thread, pipe_id, EVENT_B_ARRAY) == TPIPE_OK,
          "mergeTrace appends the new event array");
    count = TPipe_PipeTracer_getTraceEventCount(thread, pipe_id);
    check(count == 2, "two events after mergeTrace");

    /* TraceFormat ordinals: JSON=0, HTML=1, MARKDOWN=2, CONSOLE=3 */
    char* jsonOut = read_export(thread, pipe_id, 0, "exportTrace JSON size query");
    check(has_str(jsonOut, "PIPE_START"), "JSON export contains the first event type");
    check(has_str(jsonOut, "PIPE_SUCCESS"), "JSON export contains the merged event type");
    free(jsonOut);

    char* htmlOut = read_export(thread, pipe_id, 1, "exportTrace HTML size query");
    check(has_str(htmlOut, "TracePipe"), "HTML export names the pipe");
    free(htmlOut);

    char* mdOut = read_export(thread, pipe_id, 2, "exportTrace MARKDOWN size query");
    check(has_str(mdOut, "PIPE_START"), "markdown export contains the event type");
    free(mdOut);

    char* consoleOut = read_export(thread, pipe_id, 3, "exportTrace CONSOLE size query");
    check(has_str(consoleOut, "TracePipe"), "console export names the pipe");
    free(consoleOut);

    int required = 0;
    int status = TPipe_PipeTracer_exportTrace(thread, pipe_id, 99, NULL, &required);
    check(status == TPIPE_ERR_INVALID_ARGUMENT, "unknown format ordinal is rejected");

    status = TPipe_PipeTracer_mergeTraceJson(thread, pipe_id, "not-json");
    check(status == TPIPE_ERR_INVALID_ARGUMENT, "invalid events array is rejected");

    /* --- getFailureAnalysis drives the established FailureAnalysis accessors --- */
    tpipe_handle_t analysis = TPipe_PipeTracer_getFailureAnalysis(thread, pipe_id);
    check(analysis != 0, "getFailureAnalysis returns a handle");
    if (analysis != 0) {
        int reasonSize = 0;
        status = TPipe_FailureAnalysis_getFailureReason(thread, analysis, NULL, &reasonSize);
        check(status == TPIPE_OK && reasonSize > 0, "failure reason size query");
        if (status == TPIPE_OK && reasonSize > 0) {
            char* reasonBuf = (char*) calloc((size_t) reasonSize, 1);
            check(reasonBuf != NULL, "allocate failure reason buffer");
            if (reasonBuf != NULL) {
                int cap = reasonSize;
                status = TPipe_FailureAnalysis_getFailureReason(thread, analysis, reasonBuf, &cap);
                check(status == TPIPE_OK, "read the failure reason");
                /* No PIPE_FAILURE event seeded -> the real implementation's
                 * fallback reason. */
                check(has_str(reasonBuf, "Unknown failure"), "failure reason falls back to 'Unknown failure'");
                free(reasonBuf);
            }
        }
        check(TPipe_FailureAnalysis_release(thread, analysis) == TPIPE_OK, "release the failure analysis handle");
    }

    /* --- bubbleMerge accepts a container handle array (real no-op branch) --- */
    tpipe_handle_t parent = TPipe_Pipeline_create(thread);
    tpipe_handle_t child = TPipe_Pipeline_create(thread);
    check(parent != 0 && child != 0, "create two pipelines for bubbleMerge");
    if (parent != 0 && child != 0) {
        char handlesJson[80];
        int handlesLen = snprintf(handlesJson, sizeof(handlesJson),
                                  "[%" PRIu64 ",%" PRIu64 "]", parent, child);
        check(handlesLen > 0, "format the handles array");
        status = TPipe_TraceStream_bubbleMerge(thread, handlesJson);
        check(status == TPIPE_OK, "bubbleMerge runs the vararg merge without throwing");
        status = TPipe_TraceStream_bubbleMerge(thread, "[]");
        check(status == TPIPE_OK, "bubbleMerge empty array takes the no-op branch");
        status = TPipe_TraceStream_bubbleMerge(thread, "not-json");
        check(status == TPIPE_ERR_INVALID_ARGUMENT, "bubbleMerge rejects non-JSON input");
        check(TPipe_Pipeline_release(thread, parent) == TPIPE_OK, "release parent pipeline");
        check(TPipe_Pipeline_release(thread, child) == TPIPE_OK, "release child pipeline");
    }

    check(TPipe_PipeTracer_clearTrace(thread, pipe_id) == TPIPE_OK, "clear the trace");
    check(TPipe_PipeTracer_disable(thread) == TPIPE_OK, "disable PipeTracer");

    int shutdown_status = TPipe_shutdown(thread);
    check(shutdown_status == TPIPE_OK, "shutdown TPipe");
    int ok = shutdown_status == TPIPE_OK;
    if (ok) {
        int finalize_status = TPipe_finalize(thread);
        check(finalize_status == TPIPE_OK, "finalize TPipe");
        ok = finalize_status == TPIPE_OK;
    }
    if (ok) {
        int teardown_status = graal_tear_down_isolate(thread);
        check(teardown_status == 0, "tear down isolate");
        ok = teardown_status == 0;
    }

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return (failures == 0 && ok) ? 0 : 1;
}
