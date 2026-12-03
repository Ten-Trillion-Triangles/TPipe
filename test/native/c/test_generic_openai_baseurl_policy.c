#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*
 * Exercises TPipe_GenericOpenAI_BaseUrlPolicy_normalize, which drives the
 * pure GenericOpenAI base-URL security boundary (BaseUrlPolicy) through
 * the real validateAndNormalize / isLoopbackUrl functions, so the C side
 * reproduces the JVM's exact HTTPS-required / loopback-auto-allowed
 * rules and rejection reasons.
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

/* Read the two-phase JSON output. Returns the string, or NULL on error. */
static char* read_norm(graal_isolatethread_t* thread, const char* doc, const char* description) {
    int required = 0;
    int status = TPipe_GenericOpenAI_BaseUrlPolicy_normalize(thread, doc, NULL, &required);
    check(status == TPIPE_OK && required > 0, description);
    if (status != TPIPE_OK || required <= 0) {
        return NULL;
    }

    char* result = (char*) calloc((size_t) required, 1);
    check(result != NULL, "allocate base-url output buffer");
    if (result == NULL) {
        return NULL;
    }

    int capacity = required;
    status =
        TPipe_GenericOpenAI_BaseUrlPolicy_normalize(thread, doc, result, &capacity);
    check(status == TPIPE_OK && capacity == required,
          "read base-url output through sized C output buffer");
    if (status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

/* Expect a -5 policy rejection, but with the rejection JSON still readable. */
static void reject_with_output(graal_isolatethread_t* thread, const char* doc, const char* description) {
    int required = 0;
    int status = TPipe_GenericOpenAI_BaseUrlPolicy_normalize(thread, doc, NULL, &required);
    check(status == -5 && required > 0, description);
    if (status != -5 || required <= 0) {
        return;
    }
    char* result = (char*) calloc((size_t) required, 1);
    check(result != NULL, "allocate rejection output buffer");
    if (result == NULL) {
        return;
    }
    int capacity = required;
    status =
        TPipe_GenericOpenAI_BaseUrlPolicy_normalize(thread, doc, result, &capacity);
    check(status == -5 && capacity == required,
          "read the rejection JSON through the sized C output buffer");
    check(strstr(result, "\"ok\":false") != NULL, "the rejection JSON reports ok=false");
    check(strstr(result, "reason") != NULL, "the rejection JSON carries the reason");
    free(result);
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

    /* HTTPS validates and the trailing slash is trimmed. */
    char* out = read_norm(
        thread,
        "{\"op\":\"validate\",\"url\":\"https://api.example.com/v1/\"}",
        "query https validation size");
    if (out != NULL) {
        check(strstr(out, "\"ok\":true") != NULL, "https validates");
        check(strstr(out, "https://api.example.com/v1") != NULL, "trailing slash is trimmed");
        free(out);
    }

    /* Plain HTTP for a non-loopback host is rejected (with a faithful reason). */
    reject_with_output(
        thread,
        "{\"op\":\"validate\",\"url\":\"http://api.example.com\"}",
        "plain http for a non-loopback host is rejected");

    /* Loopback HTTP is auto-allowed. */
    out = read_norm(
        thread,
        "{\"op\":\"validate\",\"url\":\"http://127.0.0.1:8080\"}",
        "query loopback http validation size");
    if (out != NULL) {
        check(strstr(out, "\"ok\":true") != NULL, "loopback http is auto-allowed");
        free(out);
    }

    /* The allowInsecure flag permits non-loopback HTTP. */
    out = read_norm(
        thread,
        "{\"op\":\"validate\",\"url\":\"http://api.example.com\",\"allowInsecure\":true}",
        "query insecure-flag http validation size");
    if (out != NULL) {
        check(strstr(out, "\"ok\":true") != NULL, "the allowInsecure flag is honored");
        free(out);
    }

    /* Loopback classification. */
    out = read_norm(
        thread,
        "{\"op\":\"loopback\",\"url\":\"http://localhost:9000\"}",
        "query loopback classification size");
    if (out != NULL) {
        check(strstr(out, "\"loopback\":true") != NULL, "localhost classifies as loopback");
        free(out);
    }

    out = read_norm(
        thread,
        "{\"op\":\"loopback\",\"url\":\"https://api.example.com\"}",
        "query non-loopback classification size");
    if (out != NULL) {
        check(strstr(out, "\"loopback\":false") != NULL, "a public host classifies as non-loopback");
        free(out);
    }

    /* An unknown op rejects through the lastError channel. */
    {
        int required = 0;
        int status =
            TPipe_GenericOpenAI_BaseUrlPolicy_normalize(
                thread, "{\"op\":\"bogus\",\"url\":\"https://x\"}", NULL, &required);
        check(status == -1, "an unknown op rejects through the lastError channel");
    }

    int shutdown_rc = TPipe_shutdown(thread);
    int finalize_rc = TPipe_finalize(thread);
    check(shutdown_rc == TPIPE_OK, "shutdown TPipe");
    check(finalize_rc == TPIPE_OK, "finalize TPipe");
    graal_tear_down_isolate(thread);

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
