#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*
 * The AgentCore policy / observability / gateway-credential routes are pure
 * (no AWS control clients, no Ktor server, no filesystem), so this fixture
 * exercises them fully offline against the selected image. Each route must
 * preserve the JVM's exact decision, filter, key-set, header, and credential
 * normalization behavior.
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

typedef int (*codec_route)(graal_isolatethread_t*, const char*, char*, int*);

/* Two-phase sized read for the session-header route (sessionId input, buffer out). */
static char* read_session_header(graal_isolatethread_t* thread, const char* sessionId,
                                 const char* description) {
    int required = 0;
    int status = TPipe_AgentCore_PolicySession_header(thread, sessionId, NULL, &required);
    check(status == TPIPE_OK && required > 0, description);
    if (status != TPIPE_OK || required <= 0) return NULL;

    char* result = (char*) calloc((size_t) required, 1);
    check(result != NULL, "allocate session-header output buffer");
    if (result == NULL) return NULL;

    int capacity = required;
    status = TPipe_AgentCore_PolicySession_header(thread, sessionId, result, &capacity);
    check(status == TPIPE_OK && capacity == required,
          "read session-header output through sized C output buffer");
    if (status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

/* Two-phase sized read: query the required size with a null buffer, then read. */
static char* read_string(graal_isolatethread_t* thread, const char* input, codec_route route,
                         const char* description) {
    int required = 0;
    int status = route(thread, input, NULL, &required);
    check(status == TPIPE_OK && required > 0, description);
    if (status != TPIPE_OK || required <= 0) return NULL;

    char* result = (char*) calloc((size_t) required, 1);
    check(result != NULL, "allocate codec output buffer");
    if (result == NULL) return NULL;

    int capacity = required;
    status = route(thread, input, result, &capacity);
    check(status == TPIPE_OK && capacity == required,
          "read codec output through sized C output buffer");
    if (status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

/* Two-phase sized read for routes that carry no input document. */
static char* read_no_input(graal_isolatethread_t* thread,
                           int (*route)(graal_isolatethread_t*, char*, int*),
                           const char* description) {
    int required = 0;
    int status = route(thread, NULL, &required);
    check(status == TPIPE_OK && required > 0, description);
    if (status != TPIPE_OK || required <= 0) return NULL;

    char* result = (char*) calloc((size_t) required, 1);
    check(result != NULL, "allocate no-input output buffer");
    if (result == NULL) return NULL;

    int capacity = required;
    status = route(thread, result, &capacity);
    check(status == TPIPE_OK && capacity == required,
          "read no-input output through sized C output buffer");
    if (status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

static void test_trace_attr(graal_isolatethread_t* thread) {
    int sensitive = TPipe_AgentCore_TraceAttr_isSensitive(thread, "prompt");
    check(sensitive == 1, "isSensitive flags the prompt fragment");
    int model = TPipe_AgentCore_TraceAttr_isSensitive(thread, "model");
    check(model == 0, "isSensitive leaves the model key untouched");
    int jwt = TPipe_AgentCore_TraceAttr_isSensitive(thread, "x-jwt-assertion");
    check(jwt == 1, "isSensitive flags the jwt fragment case-insensitively");

    int status = TPipe_AgentCore_TraceAttr_isSensitive(thread, NULL);
    check(status == 0, "isSensitive treats a null key as non-sensitive");

    char* filtered = read_string(
        thread,
        "{\"prompt\":\"secret\",\"model\":\"gpt\",\"api_key\":\"k\"}",
        (codec_route) TPipe_AgentCore_TraceAttr_filterMetadata,
        "query filterMetadata size");
    check(
        filtered != NULL &&
            strstr(filtered, "\"model\":\"gpt\"") != NULL &&
            strstr(filtered, "prompt") == NULL &&
            strstr(filtered, "api_key") == NULL,
        "filterMetadata removes the sensitive keys and keeps the rest");
    free(filtered);

    int required = 0;
    status = TPipe_AgentCore_TraceAttr_filterMetadata(thread, NULL, NULL, &required);
    check(status == TPIPE_ERR_NULL_ARGUMENT, "filterMetadata rejects a null document");

    char* keys = read_no_input(
        thread,
        (int (*)(graal_isolatethread_t*, char*, int*)) TPipe_AgentCore_TraceAttr_keys,
        "query TraceAttr keys size");
    check(
        keys != NULL &&
            strstr(keys, "\"provider\":\"tpipe.provider\"") != NULL &&
            strstr(keys, "agentcore.runtime.arn") != NULL &&
            strstr(keys, "agentcore.policy.engine_id") != NULL &&
            strstr(keys, "agentcore.payments.instrument_id") != NULL,
        "TraceAttr keys report the provider key and the stable OTEL constants");
    free(keys);
}

static void test_policy(graal_isolatethread_t* thread) {
    int allowed = TPipe_AgentCore_Policy_evaluate(thread, "action-x", "{}");
    check(allowed == 1, "the default log-only policy evaluator allows the action");

    allowed = TPipe_AgentCore_Policy_evaluate(thread, NULL, NULL);
    check(allowed == 1, "the log-only evaluator allows a blank action with no arguments");

    char* header = read_session_header(thread, "sess-1", "query PolicySession header size");
    check(
        header != NULL &&
            strstr(header, "\"x-amzn-bedrock-agentcore-policy-session-id\":\"sess-1\"") != NULL,
        "the temporal policy session carries its request header");
    free(header);

    int required = 0;
    int status = TPipe_AgentCore_PolicySession_header(thread, "  ", NULL, &required);
    check(status == TPIPE_ERR_NULL_ARGUMENT, "the session helper rejects a blank session id");
}

static void test_gateway_credentials(graal_isolatethread_t* thread) {
    char* out = read_string(
        thread,
        "{\"accessKeyId\":\"AKIA\",\"secretAccessKey\":\"secret\",\"sessionToken\":\"tok\"}",
        (codec_route) TPipe_AgentCore_GatewayCreds_normalize,
        "query GatewayCreds normalize size");
    check(
        out != NULL &&
            strstr(out, "\"accessKeyId\":\"AKIA\"") != NULL &&
            strstr(out, "\"secretAccessKey\":\"secret\"") != NULL &&
            strstr(out, "\"sessionToken\":\"tok\"") != NULL,
        "gateway credentials round-trip with the session token");
    free(out);

    out = read_string(
        thread,
        "{\"accessKeyId\":\"AKIA\",\"secretAccessKey\":\"secret\"}",
        (codec_route) TPipe_AgentCore_GatewayCreds_normalize,
        "query GatewayCreds normalize (no token) size");
    check(
        out != NULL &&
            strstr(out, "\"sessionToken\":null") != NULL,
        "gateway credentials without a session token surface JSON null");
    free(out);

    int required = 0;
    int status = TPipe_AgentCore_GatewayCreds_normalize(thread, NULL, NULL, &required);
    check(status == TPIPE_ERR_NULL_ARGUMENT, "GatewayCreds normalize rejects a null document");
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) return 1;

    int init_status = TPipe_init(thread, NULL);
    check(init_status == TPIPE_OK, "initialize TPipe");
    if (init_status != TPIPE_OK) {
        graal_tear_down_isolate(thread);
        return 1;
    }

    test_trace_attr(thread);
    test_policy(thread);
    test_gateway_credentials(thread);

    check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
    check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
