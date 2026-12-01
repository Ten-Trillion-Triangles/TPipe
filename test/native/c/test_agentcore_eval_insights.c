#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*
 * Exercises TPipe_AgentCore_EvalInsights_build, which drives
 * AgentCore's built-in Insights builders (failureAnalysis / userIntent /
 * executionSummary) and constructs an arbitrary bedrockagentcore Insight
 * from its stable insightId through the AWS SDK builder, so the C side
 * reproduces the JVM's exact built-in insight identifiers.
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
    int status = TPipe_AgentCore_EvalInsights_build(thread, doc, NULL, &required);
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
    status = TPipe_AgentCore_EvalInsights_build(thread, doc, result, &capacity);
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

    char* out = read_norm(thread, "{\"op\":\"failureAnalysis\"}",
                          "query failure-analysis insight size");
    if (out != NULL) {
        check(strstr(out, "\"insightId\":\"Builtin.Insight.FailureAnalysis\"") != NULL,
              "the failure-analysis insight carries its stable id");
        free(out);
    }

    out = read_norm(thread, "{\"op\":\"userIntent\"}",
                    "query user-intent insight size");
    if (out != NULL) {
        check(strstr(out, "\"insightId\":\"Builtin.Insight.UserIntent\"") != NULL,
              "the user-intent insight carries its stable id");
        free(out);
    }

    out = read_norm(thread, "{\"op\":\"executionSummary\"}",
                    "query execution-summary insight size");
    if (out != NULL) {
        check(strstr(out, "\"insightId\":\"Builtin.Insight.ExecutionSummary\"") != NULL,
              "the execution-summary insight carries its stable id");
        free(out);
    }

    out = read_norm(thread, "{\"op\":\"fromId\",\"insightId\":\"My.Custom.Insight\"}",
                    "query custom insight size");
    if (out != NULL) {
        check(strstr(out, "\"insightId\":\"My.Custom.Insight\"") != NULL,
              "a custom insight id round-trips through the SDK builder");
        free(out);
    }

    int size = 0;
    int rc = TPipe_AgentCore_EvalInsights_build(
        thread, "{\"op\":\"fromId\"}", NULL, &size);
    check(rc == -1, "a missing insight id rejects with the route error");

    rc = TPipe_AgentCore_EvalInsights_build(thread, "{\"op\":\"nope\"}", NULL, &size);
    check(rc == -1, "an unknown op rejects with the route error");

    rc = TPipe_AgentCore_EvalInsights_build(thread, NULL, NULL, &size);
    check(rc == TPIPE_ERR_NULL_ARGUMENT, "a null document rejects with NULL_ARGUMENT");

    int shutdown_rc = TPipe_shutdown(thread);
    int finalize_rc = TPipe_finalize(thread);
    check(shutdown_rc == TPIPE_OK, "shutdown TPipe");
    check(finalize_rc == TPIPE_OK, "finalize TPipe");
    graal_tear_down_isolate(thread);

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
