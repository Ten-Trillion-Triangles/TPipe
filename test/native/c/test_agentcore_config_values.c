#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*
 * Exercises TPipe_AgentCore_ConfigValues_normalize, which drives AgentCore's
 * config value types (runtime client, shell reconnect, browser/code-interpreter
 * tools, OTEL sink, session context) so the C side reproduces the JVM's
 * exact default filling, enum coercion, and init validation.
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
    int status = TPipe_AgentCore_ConfigValues_normalize(thread, doc, NULL, &required);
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
        TPipe_AgentCore_ConfigValues_normalize(thread, doc, result, &capacity);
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

    /* runtimeClientConfig: defaults plus a full document. */
    char* out =
        read_norm(thread,
                  "{\"op\":\"runtimeClientConfig\",\"endpoint\":\"https://x.aws\"}",
                  "query runtimeClientConfig defaults size");
    if (out != NULL) {
        check(strstr(out, "\"endpoint\":\"https://x.aws\"") != NULL, "client endpoint round-trips");
        check(strstr(out, "\"invocationPath\":\"/invocations\"") != NULL, "client default invocationPath");
        check(strstr(out, "\"requestHeaders\":{}") != NULL, "client default empty request headers");
        check(strstr(out, "\"sessionHeader\":\"x-amzn-bedrock-agentcore-runtime-session-id\"") != NULL,
              "client default session header");
        check(strstr(out, "\"runtimeArn\":null") != NULL, "client default runtimeArn null");
        check(strstr(out, "\"websocketPath\":\"/ws\"") != NULL, "client default websocketPath");
        free(out);
    }
    out =
        read_norm(thread,
                  "{\"op\":\"runtimeClientConfig\",\"endpoint\":\"https://x.aws\",\"invocationPath\":\"/in\","
                  "\"requestHeaders\":{\"a\":\"1\"},\"runtimeArn\":\"arn-1\",\"qualifier\":\"q1\"}",
                  "query runtimeClientConfig full size");
    if (out != NULL) {
        check(strstr(out, "\"invocationPath\":\"/in\"") != NULL, "the supplied invocationPath wins");
        check(strstr(out, "\"requestHeaders\":{\"a\":\"1\"}") != NULL, "the supplied request headers win");
        check(strstr(out, "\"runtimeArn\":\"arn-1\"") != NULL, "the supplied runtimeArn wins");
        check(strstr(out, "\"qualifier\":\"q1\"") != NULL, "the supplied qualifier wins");
        free(out);
    }

    /* shellReconnect: defaults, overrides, and the init range check. */
    out = read_norm(thread, "{\"op\":\"shellReconnect\"}",
                    "query shellReconnect defaults size");
    if (out != NULL) {
        check(strstr(out, "\"maxAttempts\":3") != NULL, "shell default maxAttempts is 3");
        check(strstr(out, "\"initialDelayMillis\":100") != NULL, "shell default initial delay is 100");
        check(strstr(out, "\"maxDelayMillis\":2000") != NULL, "shell default max delay is 2000");
        free(out);
    }
    out =
        read_norm(thread,
                  "{\"op\":\"shellReconnect\",\"maxAttempts\":5,\"initialDelayMillis\":500,"
                  "\"maxDelayMillis\":8000}",
                  "query shellReconnect custom size");
    if (out != NULL) {
        check(strstr(out, "\"maxAttempts\":5") != NULL, "the supplied maxAttempts wins");
        check(strstr(out, "\"initialDelayMillis\":500") != NULL, "the supplied initial delay wins");
        check(strstr(out, "\"maxDelayMillis\":8000") != NULL, "the supplied max delay wins");
        free(out);
    }
    int size = 0;
    int rc = TPipe_AgentCore_ConfigValues_normalize(
        thread, "{\"op\":\"shellReconnect\",\"maxAttempts\":99}", NULL, &size);
    check(rc == -1, "an out-of-range maxAttempts rejects via the init check");

    /* browserTools + codeInterpreterTools: namespace defaults and action sets. */
    out =
        read_norm(thread,
                  "{\"op\":\"browserTools\",\"namespace\":\"ns__\",\"enabledActions\":[\"Run\",\"Close\"]}",
                  "query browserTools size");
    if (out != NULL) {
        check(strstr(out, "\"namespace\":\"ns__\"") != NULL, "browser supplied namespace wins");
        check(strstr(out, "\"enabledActions\"") != NULL && strstr(out, "\"Run\"") != NULL
              && strstr(out, "\"Close\"") != NULL, "browser enabled actions round-trip");
        free(out);
    }
    out = read_norm(thread, "{\"op\":\"codeInterpreterTools\"}",
                    "query codeInterpreterTools defaults size");
    if (out != NULL) {
        check(strstr(out, "\"namespace\":\"agentcore_code_interpreter__\"") != NULL, "code-interpreter default namespace");
        check(strstr(out, "\"enabledActions\":[]") != NULL, "code-interpreter default empty actions");
        free(out);
    }

    /* otelSink: defaults and drop-policy override. */
    out = read_norm(thread, "{\"op\":\"otelSink\"}",
                    "query otelSink defaults size");
    if (out != NULL) {
        check(strstr(out, "\"sinkName\":\"agentcore-otel\"") != NULL, "otel default sinkName");
        check(strstr(out, "\"queueCapacity\":1024") != NULL, "otel default queue capacity");
        check(strstr(out, "\"maximumSerializedSize\":16384") != NULL, "otel default max serialized size");
        check(strstr(out, "\"dropPolicy\":\"DROP_NEWEST\"") != NULL, "otel default drop policy");
        free(out);
    }
    out =
        read_norm(thread,
                  "{\"op\":\"otelSink\",\"dropPolicy\":\"DROP_OLDEST\",\"queueCapacity\":64,"
                  "\"includeContent\":true}",
                  "query otelSink overrides size");
    if (out != NULL) {
        check(strstr(out, "\"dropPolicy\":\"DROP_OLDEST\"") != NULL, "the supplied drop policy wins");
        check(strstr(out, "\"queueCapacity\":64") != NULL, "the supplied queue capacity wins");
        check(strstr(out, "\"includeContent\":true") != NULL, "the supplied include flag wins");
        free(out);
    }

    /* sessionContext: a full document and an unknown protocol reject. */
    out =
        read_norm(thread,
                  "{\"op\":\"sessionContext\",\"sessionId\":\"s-1\",\"protocol\":\"AGUI\","
                  "\"createdAt\":12345,\"requestCorrelationId\":\"rc-1\","
                  "\"approvedRequestHeaders\":{\"h\":\"v\"},\"threadId\":\"t-1\",\"runId\":\"r-1\"}",
                  "query sessionContext size");
    if (out != NULL) {
        check(strstr(out, "\"sessionId\":\"s-1\"") != NULL, "session id round-trips");
        check(strstr(out, "\"protocol\":\"AGUI\"") != NULL, "protocol round-trips");
        check(strstr(out, "\"createdAt\":12345") != NULL, "createdAt round-trips");
        check(strstr(out, "\"requestCorrelationId\":\"rc-1\"") != NULL, "the supplied correlation id wins");
        check(strstr(out, "\"approvedRequestHeaders\":{\"h\":\"v\"}") != NULL, "approved headers round-trip");
        check(strstr(out, "\"threadId\":\"t-1\"") != NULL, "threadId round-trips");
        check(strstr(out, "\"runId\":\"r-1\"") != NULL, "runId round-trips");
        free(out);
    }
    rc = TPipe_AgentCore_ConfigValues_normalize(
        thread,
        "{\"op\":\"sessionContext\",\"sessionId\":\"s-1\",\"protocol\":\"Bogus\",\"createdAt\":1}",
        NULL,
        &size);
    check(rc == -1, "an unknown protocol rejects via the route error");

    /* unknown op and null document reject. */
    rc = TPipe_AgentCore_ConfigValues_normalize(thread, "{\"op\":\"nope\"}", NULL, &size);
    check(rc == -1, "an unknown op rejects with the route error");
    rc = TPipe_AgentCore_ConfigValues_normalize(thread, NULL, NULL, &size);
    check(rc == TPIPE_ERR_NULL_ARGUMENT, "a null document rejects with NULL_ARGUMENT");

    int shutdown_rc = TPipe_shutdown(thread);
    int finalize_rc = TPipe_finalize(thread);
    check(shutdown_rc == TPIPE_OK, "shutdown TPipe");
    check(finalize_rc == TPIPE_OK, "finalize TPipe");
    graal_tear_down_isolate(thread);

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
