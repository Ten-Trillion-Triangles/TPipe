#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*
 * Exercises TPipe_AgentCore_PolicyToolSession_normalize, which drives
 * AgentCore's own policy config / binding normalization and tool-session
 * value descriptors so the C side reproduces the JVM's exact enum
 * coercion, default filling, and session-didn't-construct behavior.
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
    int status = TPipe_AgentCore_PolicyToolSession_normalize(thread, doc, NULL, &required);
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
        TPipe_AgentCore_PolicyToolSession_normalize(thread, doc, result, &capacity);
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

    char* defaults =
        read_norm(thread, "{\"op\":\"policyConfig\"}",
                  "query policy config (defaults) size");
    if (defaults != NULL) {
        check(strstr(defaults, "\"mode\":\"LOG_ONLY\"") != NULL,
              "an empty config normalizes to the LOG_ONLY default mode");
        check(strstr(defaults, "\"pollIntervalMillis\":500") != NULL,
              "the poll interval default is 500");
        check(strstr(defaults, "\"timeoutMillis\":30000") != NULL,
              "the timeout default is 30000");
    }
    free(defaults);

    char* enforce =
        read_norm(thread,
                  "{\"op\":\"policyConfig\",\"mode\":\"ENFORCE\",\"pollIntervalMillis\":120,\"timeoutMillis\":5000}",
                  "query policy config (enforce) size");
    if (enforce != NULL) {
        check(strstr(enforce, "\"mode\":\"ENFORCE\"") != NULL,
              "the ENFORCE mode is preserved");
        check(strstr(enforce, "\"pollIntervalMillis\":120") != NULL,
              "the overridden poll interval is preserved");
        check(strstr(enforce, "\"timeoutMillis\":5000") != NULL,
              "the overridden timeout is preserved");
    }
    free(enforce);

    char* binding =
        read_norm(thread,
                  "{\"op\":\"policyBinding\",\"gatewayIdentifier\":\"gw-1\",\"policyEngineIdentifier\":\"pe-1\",\"mode\":\"ENFORCE\"}",
                  "query policy binding size");
    if (binding != NULL) {
        check(strstr(binding, "\"gatewayIdentifier\":\"gw-1\"") != NULL,
              "the gateway identifier round-trips");
        check(strstr(binding, "\"policyEngineIdentifier\":\"pe-1\"") != NULL,
              "the policy engine identifier round-trips");
        check(strstr(binding, "\"mode\":\"ENFORCE\"") != NULL,
              "the binding mode is preserved");
    }
    free(binding);

    char* browser =
        read_norm(thread,
                  "{\"op\":\"toolSession\",\"kind\":\"browser\",\"sessionId\":\"bs-1\",\"ownerSessionId\":\"own-1\",\"browserIdentifier\":\"br-9\"}",
                  "query browser tool-session size");
    if (browser != NULL) {
        check(strstr(browser, "\"kind\":\"browser\"") != NULL,
              "the browser session kind round-trips");
        check(strstr(browser, "\"browserIdentifier\":\"br-9\"") != NULL,
              "the browser identifier round-trips");
    }
    free(browser);

    char* ci =
        read_norm(thread,
                  "{\"op\":\"toolSession\",\"kind\":\"codeInterpreter\",\"sessionId\":\"ci-1\",\"ownerSessionId\":\"own-2\",\"codeInterpreterIdentifier\":\"ci-7\"}",
                  "query code-interpreter tool-session size");
    if (ci != NULL) {
        check(strstr(ci, "\"kind\":\"codeInterpreter\"") != NULL,
              "the code-interpreter session kind round-trips");
        check(strstr(ci, "\"codeInterpreterIdentifier\":\"ci-7\"") != NULL,
              "the code-interpreter identifier round-trips");
    }
    free(ci);

    int required = 0;
    int status =
        TPipe_AgentCore_PolicyToolSession_normalize(thread,
                                                    "{\"op\":\"toolSession\",\"kind\":\"nope\"}",
                                                    NULL, &required);
    check(status != TPIPE_OK, "an invalid tool-session kind rejects");

    status = TPipe_AgentCore_PolicyToolSession_normalize(thread, NULL, NULL, &required);
    check(status == TPIPE_ERR_NULL_ARGUMENT, "the normalize route rejects a null document");

    check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
    check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
