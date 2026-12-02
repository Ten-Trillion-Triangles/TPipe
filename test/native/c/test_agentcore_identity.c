#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*
 * Exercises TPipe_AgentCore_Identity_value, which drives AgentCore's own
 * identity value types (token masking, scope cache-key, config validation)
 * so the C side reproduces the JVM's exact behavior for each `op`.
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

static char* read_identity(graal_isolatethread_t* thread, const char* op, const char* description) {
    int required = 0;
    int status = TPipe_AgentCore_Identity_value(thread, op, NULL, &required);
    check(status == TPIPE_OK && required > 0, description);
    if (status != TPIPE_OK || required <= 0) {
        return NULL;
    }

    char* result = (char*) calloc((size_t) required, 1);
    check(result != NULL, "allocate identity output buffer");
    if (result == NULL) {
        return NULL;
    }

    int capacity = required;
    status = TPipe_AgentCore_Identity_value(thread, op, result, &capacity);
    check(status == TPIPE_OK && capacity == required,
          "read identity output through sized C output buffer");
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

    char* token =
        read_identity(thread, "{\"op\":\"token\",\"value\":\"abc-123\"}",
                      "query identity token size");
    if (token != NULL) {
        check(strstr(token, "\"value\":\"abc-123\"") != NULL,
              "the token value round-trips");
        check(strstr(token, "\"authorizationHeader\":\"Bearer abc-123\"") != NULL,
              "the authorization header is Bearer-prefixed");
        check(strstr(token, "\"redacted\":\"[REDACTED]\"") != NULL,
              "the diagnostic representation stays redacted");
        check(strstr(token, "\"isBlank\":false") != NULL,
              "a non-blank value reports isBlank false");
    }
    free(token);

    char* scope =
        read_identity(thread,
                      "{\"op\":\"scope\",\"scope\":{\"principalKind\":\"WORKLOAD\",\"principalId\":\"p-1\",\"resourceId\":\"r-1\",\"scopes\":[\"s-a\",\"s-b\"]}}",
                      "query identity scope size");
    if (scope != NULL) {
        check(strstr(scope, "\"cacheKey\":\"8:WORKLOAD3:p-13:r-13:s-a3:s-b\"") != NULL,
              "the scope cache key is deterministic and non-secret");
        check(strstr(scope, "\"scopes\":[\"s-a\",\"s-b\"]") != NULL,
              "the scopes round-trip as an array");
    }
    free(scope);

    char* config =
        read_identity(thread, "{\"op\":\"config\",\"config\":{\"expirySkewMillis\":9000}}",
                      "query identity config size");
    if (config != NULL) {
        check(strstr(config, "\"expirySkewMillis\":9000") != NULL,
              "the config expiry skew round-trips");
    }
    free(config);

    /* A blank token value must reject (the JVM throws, which the route
       surfaces as the generic -1 error). */
    int required = 0;
    int status =
        TPipe_AgentCore_Identity_value(thread, "{\"op\":\"token\",\"value\":\"\"}", NULL, &required);
    check(status != TPIPE_OK,
          "a blank token value rejects");

    check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
    check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
