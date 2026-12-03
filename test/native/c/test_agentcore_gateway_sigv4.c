#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*
 * The Gateway SigV4 signing route is pure (HMAC + canonicalization, no
 * network), driven with a fixed UTC clock so the signature is
 * deterministic. This fixture verifies the JVM's exact header set and
 * signature against the known reference value, and confirms a session
 * token surfaces as the x-amz-security-token header.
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

/* Two-phase sized read for the sign route (doc + raw body in, headers out). */
static char* read_signed(graal_isolatethread_t* thread, const char* doc, const char* body,
                         const char* description) {
    int body_length = (int) strlen(body);
    int required = 0;
    int status = TPipe_AgentCore_GatewaySigV4_sign(thread, doc, body, body_length, NULL, &required);
    check(status == TPIPE_OK && required > 0, description);
    if (status != TPIPE_OK || required <= 0) {
        return NULL;
    }

    char* result = (char*) calloc((size_t) required, 1);
    check(result != NULL, "allocate sign output buffer");
    if (result == NULL) {
        return NULL;
    }

    int capacity = required;
    status =
        TPipe_AgentCore_GatewaySigV4_sign(thread, doc, body, body_length, result, &capacity);
    check(status == TPIPE_OK && capacity == required,
          "read sign output through sized C output buffer");
    if (status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

static const char* DOC =
    "{"
    "\"region\":\"us-east-1\","
    "\"accessKeyId\":\"AKIDEXAMPLE\","
    "\"secretAccessKey\":\"wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY\","
    "\"timestamp\":\"2025-01-01T00:00:00Z\","
    "\"url\":\"https://gateway.aws.us-east-1.amazonaws.com/mcp/agent-core\","
    "\"method\":\"POST\","
    "\"headers\":{\"Content-Type\":\"application/json\"}"
    "}";
static const char* BODY = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}";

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

    char* signed_headers =
        read_signed(thread, DOC, BODY, "query GatewaySigV4 sign size");
    int ok = signed_headers != NULL;
    if (ok) {
        check(strstr(signed_headers, "\"Host\":\"gateway.aws.us-east-1.amazonaws.com\"") != NULL,
              "the signed headers carry the host");
        check(strstr(signed_headers, "\"x-amz-date\":\"20250101T000000Z\"") != NULL,
              "the signed headers carry the fixed UTC amz-date");
        check(strstr(signed_headers,
                     "AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20250101/us-east-1/bedrock-agentcore/aws4_request")
                        != NULL,
              "the authorization carries the credential scope");
        check(strstr(signed_headers,
                     "SignedHeaders=content-type;host;x-amz-content-sha256;x-amz-date") != NULL,
              "the signed header list is complete and sorted");
        check(strstr(signed_headers,
                     "ffd8ccac7e715ca08def2247a7e657eb3c5f95c2c2c4ab5aecac1cdcbe035a16") != NULL,
              "the signature matches the deterministic reference value");
        check(strstr(signed_headers, "x-amz-security-token") == NULL,
              "no security-token header is emitted without a session token");
    }
    free(signed_headers);

    /* A session token must surface as the x-amz-security-token header. */
    char* token_doc =
        (char*) malloc(strlen(DOC) + 64);
    if (token_doc != NULL) {
        /* Insert the session token just before the final closing brace. */
        size_t doc_len = strlen(DOC);
        memcpy(token_doc, DOC, doc_len - 1);
        const char* insertion = ",\"sessionToken\":\"temp-token\"";
        size_t insertion_len = strlen(insertion);
        memcpy(token_doc + doc_len - 1, insertion, insertion_len);
        token_doc[doc_len - 1 + insertion_len] = '}';
        token_doc[doc_len + insertion_len] = '\0';

        char* with_token = read_signed(thread, token_doc, BODY, "query GatewaySigV4 sign (token)");
        if (with_token != NULL) {
            check(strstr(with_token, "\"x-amz-security-token\":\"temp-token\"") != NULL,
                  "a session token surfaces as the security-token header");
        }
        free(with_token);
        free(token_doc);
    }

    int required = 0;
    int status =
        TPipe_AgentCore_GatewaySigV4_sign(thread, NULL, BODY, (int) strlen(BODY), NULL, &required);
    check(status == TPIPE_ERR_NULL_ARGUMENT, "sign rejects a null document");

    check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
    check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
