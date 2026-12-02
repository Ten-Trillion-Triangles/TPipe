#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*
 * Exercises TPipe_TraceDebug_Values_normalize, which drives the
 * Debug/tracing-package value surfaces (the five trace enums,
 * EventPriorityMapper, TracingBuilder -> TraceConfig, and
 * TraceNodeMapper) so the C side reproduces the JVM's exact enum
 * spellings, priority mapping, builder defaults, and node grouping.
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
    int status = TPipe_TraceDebug_Values_normalize(thread, doc, NULL, &required);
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
        TPipe_TraceDebug_Values_normalize(thread, doc, result, &capacity);
    check(status == TPIPE_OK && capacity == required,
          "read normalize output through sized C output buffer");
    if (status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

static int has_str(const char* haystack, const char* needle) {
    return haystack != NULL && strstr(haystack, needle) != NULL;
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

    char* enums = read_norm(
        thread,
        "{\"op\":\"traceEnums\",\"detailLevel\":\"VERBOSE\",\"format\":\"HTML\","
        "\"phase\":\"EXECUTION\",\"eventPriority\":\"CRITICAL\",\"nodeStatus\":\"FAILURE\"}",
        "query size for traceEnums");
    check(has_str(enums, "\"names\":[\"MINIMAL\",\"NORMAL\",\"VERBOSE\",\"DEBUG\"]"),
          "detailLevel names are the enum constant spellings");
    check(has_str(enums, "\"requested\":\"VERBOSE\""), "requested detailLevel is echoed");
    check(has_str(enums, "\"resolvedOrdinal\":2"), "VERBOSE resolves to ordinal 2");
    check(has_str(enums, "\"format\""), "format section is present");
    check(has_str(enums, "\"HTML\""), "HTML is a TraceFormat constant");
    check(has_str(enums, "\"phase\""), "phase section is present");
    check(has_str(enums, "\"nodeStatus\""), "nodeStatus section is present");
    check(has_str(enums, "\"SUCCESS\",\"FAILURE\",\"INFO\",\"WARNING\""),
          "nodeStatus names are the NodeStatus spellings");
    free(enums);

    char* priority =
        read_norm(thread, "{\"op\":\"eventPriority\",\"eventTypeName\":\"PIPE_FAILURE\"}",
                  "query size for eventPriority PIPE_FAILURE");
    check(has_str(priority, "\"priority\":\"CRITICAL\""),
          "PIPE_FAILURE maps to CRITICAL priority");
    free(priority);

    char* priority2 =
        read_norm(thread, "{\"op\":\"eventPriority\",\"eventTypeName\":\"PIPE_START\"}",
                  "query size for eventPriority PIPE_START");
    check(has_str(priority2, "\"priority\":\"STANDARD\""),
          "PIPE_START maps to STANDARD priority");
    free(priority2);

    char* builder = read_norm(
        thread,
        "{\"op\":\"tracingBuilder\",\"enabled\":true,\"maxHistory\":42,"
        "\"outputFormat\":\"HTML\",\"detailLevel\":\"DEBUG\",\"autoExport\":true,"
        "\"exportPath\":\"/tmp/traces\",\"includeContext\":false,\"includeMetadata\":true}",
        "query size for tracingBuilder");
    check(has_str(builder, "\"enabled\":true"), "enabled flag is true");
    check(has_str(builder, "\"maxHistory\":42"), "maxHistory is 42");
    check(has_str(builder, "\"outputFormat\":\"HTML\""), "outputFormat is HTML");
    check(has_str(builder, "\"detailLevel\":\"DEBUG\""), "detailLevel is DEBUG");
    check(has_str(builder, "\"autoExport\":true"), "autoExport is true");
    check(has_str(builder, "\"exportPath\":\"/tmp/traces\""), "exportPath is echoed");
    check(has_str(builder, "\"includeContext\":false"), "includeContext is false");
    check(has_str(builder, "\"includeMetadata\":true"), "includeMetadata is true");
    check(has_str(builder, "\"mergeSplitterTraces\":true"),
          "mergeSplitterTraces keeps its TraceConfig default");
    free(builder);

    char* nodes = read_norm(
        thread,
        "{\"op\":\"mapEventsToNodes\",\"events\":["
        "{\"id\":\"e1\",\"timestamp\":1,\"pipeId\":\"p1\",\"pipeName\":\"MyPipe\","
        "\"eventType\":\"PIPE_START\",\"phase\":\"INITIALIZATION\"},"
        "{\"id\":\"e2\",\"timestamp\":2,\"pipeId\":\"p1\",\"pipeName\":\"MyPipe\","
        "\"eventType\":\"PIPE_SUCCESS\",\"phase\":\"POST_PROCESSING\"}]}",
        "query size for mapEventsToNodes");
    check(has_str(nodes, "\"nodeCount\":1"), "two events of one pipe group into one node");
    check(has_str(nodes, "\"pipeName\":\"MyPipe\""), "node pipeName is resolved");
    check(has_str(nodes, "\"status\":\"SUCCESS\""), "PIPE_SUCCESS yields a SUCCESS node");
    free(nodes);

    char* failNodes = read_norm(
        thread,
        "{\"op\":\"mapEventsToNodes\",\"events\":["
        "{\"id\":\"e1\",\"timestamp\":1,\"pipeId\":\"p1\",\"pipeName\":\"MyPipe\","
        "\"eventType\":\"PIPE_FAILURE\",\"phase\":\"POST_PROCESSING\"}]}",
        "query size for mapEventsToNodes failure event");
    check(has_str(failNodes, "\"status\":\"FAILURE\""), "PIPE_FAILURE yields a FAILURE node");
    free(failNodes);

    char* key = read_norm(
        thread,
        "{\"op\":\"resolveNodeKey\",\"event\":{\"id\":\"e1\",\"timestamp\":1,"
        "\"pipeId\":\"p1\",\"pipeName\":\"MyPipe\",\"eventType\":\"PIPE_START\","
        "\"phase\":\"INITIALIZATION\"}}",
        "query size for resolveNodeKey");
    check(has_str(key, "\"nodeKey\":"), "resolveNodeKey returns a stable key");
    free(key);

    char* visual = read_norm(
        thread,
        "{\"op\":\"renderVisual\",\"renderer\":\"console\",\"events\":["
        "{\"id\":\"e1\",\"timestamp\":1,\"pipeId\":\"p1\",\"pipeName\":\"MyPipe\","
        "\"eventType\":\"PIPE_START\",\"phase\":\"INITIALIZATION\"},"
        "{\"id\":\"e2\",\"timestamp\":2,\"pipeId\":\"p1\",\"pipeName\":\"MyPipe\","
        "\"eventType\":\"PIPE_SUCCESS\",\"phase\":\"POST_PROCESSING\"}]}",
        "query size for renderVisual console");
    check(has_str(visual, "\"renderer\":\"console\""), "console renderer is echoed");
    check(has_str(visual, "\"renderedLength\":"), "console render carries a length");
    check(has_str(visual, "TPipe Execution Trace"), "console renderer emits its trace heading");
    free(visual);

    char* visualHtml = read_norm(
        thread,
        "{\"op\":\"renderVisual\",\"renderer\":\"html\",\"events\":["
        "{\"id\":\"e1\",\"timestamp\":1,\"pipeId\":\"p1\",\"pipeName\":\"MyPipe\","
        "\"eventType\":\"PIPE_START\",\"phase\":\"INITIALIZATION\"}]}",
        "query size for renderVisual html");
    check(has_str(visualHtml, "\"renderer\":\"html\""), "html renderer is echoed");
    free(visualHtml);

    char* pump = read_norm(
        thread,
        "{\"op\":\"pumpStationEnums\",\"goalHistorySource\":\"Full\","
        "\"historyTransport\":\"TextAndContext\","
        "\"latestContentPosition\":\"BeforeHistory\"}",
        "query size for pumpStationEnums");
    check(has_str(pump, "\"goalHistorySource\""), "pumpStationEnums echoes goalHistorySource");
    check(has_str(pump, "[\"Curated\",\"Full\"]"), "goalHistorySource names are enumerated");
    check(has_str(pump, "\"resolvedName\":\"Full\""), "goalHistorySource name resolves");
    check(has_str(pump, "[\"TextOnly\",\"ContextOnly\",\"TextAndContext\"]"),
        "historyTransport names are enumerated");
    check(has_str(pump, "\"latestContentPosition\""), "pumpStationEnums echoes latestContentPosition");
    free(pump);

    char* js = read_norm(
        thread,
        "{\"op\":\"interactivityJavaScript\",\"nodes\":["
        "{\"nodeId\":\"p1\",\"pipeName\":\"MyPipe\",\"eventIds\":[\"e1\",\"e2\"],\"status\":\"SUCCESS\"},"
        "{\"nodeId\":\"p2\",\"pipeName\":\"OtherPipe\",\"eventIds\":[\"e3\"],\"status\":\"FAILURE\"}]}",
        "query size for interactivityJavaScript");
    check(has_str(js, "\"nodeCount\":2"), "interactivityJavaScript counts the nodes");
    check(has_str(js, "window.scrollToEvent"), "generated script defines the scroll hook");
    free(js);

    int required = 0;
    int status = TPipe_TraceDebug_Values_normalize(thread, "{\"op\":\"nope\"}", NULL, &required);
    check(status != TPIPE_OK, "unknown op is rejected");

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
