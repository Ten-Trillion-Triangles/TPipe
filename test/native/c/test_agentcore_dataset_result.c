#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*
 * Exercises TPipe_AgentCore_DatasetResult_normalize, which drives
 * AgentCore's dataset evaluation result value models (
 * AgentCoreDatasetCaseResult / AgentCoreDatasetRunResult) and the
 * bedrockagentcore EvaluateResponse SDK model (EvaluationResultContent,
 * the Context sealed variants, TokenUsage) through the generated
 * AWS SDK builders, so the C side reproduces the JVM's exact
 * construction, required-field validation, and derived booleans.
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
    int status = TPipe_AgentCore_DatasetResult_normalize(thread, doc, NULL, &required);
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
        TPipe_AgentCore_DatasetResult_normalize(thread, doc, result, &capacity);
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

    /* Minimal case result: only the required index + scenario. */
    char* out = read_norm(
        thread,
        "{\"op\":\"caseResult\",\"index\":2,\"scenario\":{\"type\":\"checkmate\"}}",
        "query minimal case result size");
    if (out != NULL) {
        check(strstr(out, "\"index\":2") != NULL, "the case index round-trips");
        check(strstr(out, "\"type\":\"checkmate\"") != NULL, "the smithy Document scenario round-trips as JSON");
        check(strstr(out, "\"execution\":null") != NULL, "an omitted execution stays null");
        check(strstr(out, "\"evaluation\":null") != NULL, "an omitted evaluation stays null");
        check(strstr(out, "\"failure\":null") != NULL, "an omitted failure stays null");
        free(out);
    }

    /* Rich case result: execution + full evaluation + a throwable failure. */
    out = read_norm(
        thread,
        "{\"op\":\"caseResult\",\"index\":0,\"scenario\":{\"prompt\":\"hi\"},"
        "\"execution\":{\"traceId\":\"t-1\",\"sessionId\":\"s-1\",\"output\":{\"ok\":true}},"
        "\"evaluation\":{\"evaluationResults\":["
        "{\"context\":{\"variant\":\"spanContext\",\"sessionId\":\"sess\",\"spanId\":\"span\",\"traceId\":\"tr\"},"
        "\"value\":0.9,\"label\":\"pass\",\"explanation\":\"fine\","
        "\"tokenUsage\":{\"inputTokens\":10,\"outputTokens\":5,\"totalTokens\":15},"
        "\"ignoredReferenceInputFields\":[\"fieldA\"],"
        "\"errorCode\":\"E1\",\"errorMessage\":\"em\",\"evaluatorArn\":\"arn:1\",\"evaluatorId\":\"id1\",\"evaluatorName\":\"name1\"}]},"
        "\"failure\":{\"type\":\"java.io.IOException\",\"message\":\"boom\"}}",
        "query rich case result size");
    if (out != NULL) {
        check(strstr(out, "\"traceId\":\"t-1\"") != NULL, "the execution trace id round-trips");
        check(strstr(out, "\"output\":{\"ok\":true}") != NULL, "the execution output Document round-trips");
        check(strstr(out, "\"variant\":\"spanContext\"") != NULL, "the Context sealed variant round-trips by name");
        check(strstr(out, "\"sessionId\":\"sess\"") != NULL, "the SpanContext fields unwrap through the variant getter");
        check(strstr(out, "\"inputTokens\":\"10\"") != NULL, "the TokenUsage counts round-trip through the generated builder");
        check(strstr(out, "\"label\":\"pass\"") != NULL, "the result label round-trips");
        check(strstr(out, "\"value\":0.9") != NULL, "the result value round-trips");
        check(strstr(out, "\"fieldA\"") != NULL, "the ignored reference input fields round-trip");
        check(strstr(out, "\"java.io.IOException\"") != NULL, "the throwable failure round-trips as its class name");
        check(strstr(out, "\"message\":\"boom\"") != NULL, "the failure message round-trips");
        free(out);
    }

    /* Run result: mixed success + failure cases, with the derived succeeded flag. */
    out = read_norm(
        thread,
        "{\"op\":\"runResult\",\"cases\":["
        "{\"index\":0,\"scenario\":{\"a\":1},\"evaluation\":{\"evaluationResults\":["
        "{\"evaluatorArn\":\"arn\",\"evaluatorId\":\"id\",\"evaluatorName\":\"n\"}]}},"
         "{\"index\":1,\"scenario\":{\"b\":2},"
         "\"failure\":{\"type\":\"java.lang.IllegalStateException\",\"message\":\"nope\"}}]}",
        "query mixed run result size");
    if (out != NULL) {
        check(strstr(out, "\"succeeded\":false") != NULL, "a failed case keeps the derived succeeded flag false");
        check(strstr(out, "\"java.lang.IllegalStateException\"") != NULL, "the per-case failure round-trips");
        free(out);
    }

    out = read_norm(
        thread,
        "{\"op\":\"runResult\",\"cases\":["
        "{\"index\":0,\"scenario\":{\"a\":1},\"evaluation\":{\"evaluationResults\":["
        "{\"evaluatorArn\":\"arn\",\"evaluatorId\":\"id\",\"evaluatorName\":\"n\"}]}}]}",
        "query successful run result size");
    if (out != NULL) {
        check(strstr(out, "\"succeeded\":true") != NULL, "a fully-evaluated case set reports succeeded");
        free(out);
    }

    /* Standalone evaluate response: Context variants + required-field validation. */
    out = read_norm(
        thread,
        "{\"op\":\"evaluateResponse\",\"evaluationResults\":["
        "{\"context\":{\"variant\":\"sdkUnknown\"},"
        "\"evaluatorArn\":\"arn:eval\",\"evaluatorId\":\"id\",\"evaluatorName\":\"eval\",\"value\":1.0,\"label\":\"ok\"},"
        "{\"context\":{\"variant\":\"spanContext\",\"sessionId\":\"s\"},"
        "\"evaluatorArn\":\"arn:eval\",\"evaluatorId\":\"id2\",\"evaluatorName\":\"eval2\","
        "\"tokenUsage\":{\"inputTokens\":3,\"outputTokens\":4,\"totalTokens\":7}}]}",
        "query evaluate response size");
    if (out != NULL) {
        check(strstr(out, "\"variant\":\"sdkUnknown\"") != NULL, "the SdkUnknown Context variant round-trips");
        check(strstr(out, "\"variant\":\"spanContext\"") != NULL, "the SpanContext variant round-trips");
        check(strstr(out, "\"sessionId\":\"s\"") != NULL, "the SpanContext session unwraps");
        check(strstr(out, "\"totalTokens\":\"7\"") != NULL, "the nested TokenUsage round-trips");
        free(out);
    }

    /* A content missing required evaluator fields rejects with the route error. */
    int size = 0;
    int rc = TPipe_AgentCore_DatasetResult_normalize(
        thread,
        "{\"op\":\"evaluateResponse\",\"evaluationResults\":[{\"evaluatorArn\":\"arn\"}]}",
        NULL, &size);
    check(rc == -1, "an incomplete evaluation result rejects with the route error");

    /* An unknown op rejects with the route error. */
    rc = TPipe_AgentCore_DatasetResult_normalize(thread, "{\"op\":\"nope\"}", NULL, &size);
    check(rc == -1, "an unknown op rejects with the route error");

    /* A null document rejects with NULL_ARGUMENT. */
    rc = TPipe_AgentCore_DatasetResult_normalize(thread, NULL, NULL, &size);
    check(rc == TPIPE_ERR_NULL_ARGUMENT, "a null document rejects with NULL_ARGUMENT");

    int shutdown_rc = TPipe_shutdown(thread);
    int finalize_rc = TPipe_finalize(thread);
    check(shutdown_rc == TPIPE_OK, "shutdown TPipe");
    check(finalize_rc == TPIPE_OK, "finalize TPipe");
    graal_tear_down_isolate(thread);

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
