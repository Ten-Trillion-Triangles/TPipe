#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*
 * Exercises TPipe_AgentCore_ParsePaymentChallenge, which parses an
 * AgentCore payment challenge through the JVM's own parser so the C side
 * reproduces the exact field-extraction behavior (scheme, network,
 * amount, currency).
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

static char* read_parsed(graal_isolatethread_t* thread, const char* challenge,
                         const char* description) {
    int required = 0;
    int status = TPipe_AgentCore_ParsePaymentChallenge(thread, challenge, NULL, &required);
    check(status == TPIPE_OK && required > 0, description);
    if (status != TPIPE_OK || required <= 0) {
        return NULL;
    }

    char* result = (char*) calloc((size_t) required, 1);
    check(result != NULL, "allocate payment-challenge output buffer");
    if (result == NULL) {
        return NULL;
    }

    int capacity = required;
    status =
        TPipe_AgentCore_ParsePaymentChallenge(thread, challenge, result, &capacity);
    check(status == TPIPE_OK && capacity == required,
          "read payment-challenge output through sized C output buffer");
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

    char* full =
        read_parsed(thread, "scheme=exact, network=mpp, amount=42, currency=USD",
                    "query full payment-challenge size");
    if (full != NULL) {
        check(strstr(full, "\"scheme\":\"exact\"") != NULL,
              "the scheme field is extracted");
        check(strstr(full, "\"network\":\"mpp\"") != NULL,
              "the network field is extracted");
        check(strstr(full, "\"amount\":\"42\"") != NULL,
              "the amount field is extracted");
        check(strstr(full, "\"currency\":\"USD\"") != NULL,
              "the currency field is extracted");
    }
    free(full);

    char* type =
        read_parsed(thread, "type=x402, amount=9",
                    "query type-alias payment-challenge size");
    if (type != NULL) {
        check(strstr(type, "\"scheme\":\"x402\"") != NULL,
              "the type alias maps onto the scheme field");
        check(strstr(type, "\"network\":null") != NULL,
              "an absent network stays null");
        check(strstr(type, "\"amount\":\"9\"") != NULL,
              "the amount field is extracted");
    }
    free(type);

    char* nonsense =
        read_parsed(thread, "nonsense",
                    "query unparseable payment-challenge size");
    if (nonsense != NULL) {
        check(strstr(nonsense, "\"scheme\":\"unknown\"") != NULL,
              "an unparseable challenge reports the unknown scheme");
        check(strstr(nonsense, "\"network\":null") != NULL,
              "an unparseable challenge leaves the network null");
    }
    free(nonsense);

    int required = 0;
    int status =
        TPipe_AgentCore_ParsePaymentChallenge(thread, NULL, NULL, &required);
    check(status == TPIPE_ERR_NULL_ARGUMENT,
          "the payment-challenge parser rejects a null input");

    check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
    check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
