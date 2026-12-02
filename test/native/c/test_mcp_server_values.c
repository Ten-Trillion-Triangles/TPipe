#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*
 * Exercises TPipe_McpServer_Values_normalize, which drives the MCP
 * server-side value types (McpHttpHostConfig, ResourceSubscription,
 * Subscription) through their own Kotlin constructors and the
 * build-with-defaults / faithful-render helpers, so the C side
 * reproduces the JVM's exact defaults, required-field validation,
 * and JSON round-trip.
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
    int status = TPipe_McpServer_Values_normalize(thread, doc, NULL, &required);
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
        TPipe_McpServer_Values_normalize(thread, doc, result, &capacity);
    check(status == TPIPE_OK && capacity == required,
          "read normalize output through sized C output buffer");
    if (status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

static void reject(graal_isolatethread_t* thread, const char* doc, int expected, const char* description) {
    int required = 0;
    int status = TPipe_McpServer_Values_normalize(thread, doc, NULL, &required);
    check(status == expected, description);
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

    /* HTTP host config: every field has a Kotlin default. */
    char* out = read_norm(
        thread,
        "{\"op\":\"httpHost\"}",
        "query http host config size with defaults");
    if (out != NULL) {
        check(strstr(out, "\"port\":8080") != NULL, "the default port round-trips");
        check(strstr(out, "\"authKey\":null") != NULL, "an omitted auth key stays null");
        check(strstr(out, "\"bindAddress\":\"127.0.0.1\"") != NULL, "the default bind address round-trips");
        check(strstr(out, "\"path\":\"/mcp/bridge\"") != NULL, "the default path round-trips");
        free(out);
    }

    out = read_norm(
        thread,
        "{\"op\":\"httpHost\",\"port\":9100,\"authKey\":\"k\",\"bindAddress\":\"0.0.0.0\",\"path\":\"/bridge\"}",
        "query http host config size with overrides");
    if (out != NULL) {
        check(strstr(out, "\"port\":9100") != NULL, "the supplied port round-trips");
        check(strstr(out, "\"authKey\":\"k\"") != NULL, "the supplied auth key round-trips");
        check(strstr(out, "\"bindAddress\":\"0.0.0.0\"") != NULL, "the supplied bind address round-trips");
        check(strstr(out, "\"path\":\"/bridge\"") != NULL, "the supplied path round-trips");
        free(out);
    }

    /* Resource subscription: watch service fields stay null when omitted. */
    out = read_norm(
        thread,
        "{\"op\":\"resourceSubscription\",\"subscriptionId\":\"sub-1\",\"uri\":\"file:///a\"}",
        "query resource subscription size");
    if (out != NULL) {
        check(strstr(out, "\"subscriptionId\":\"sub-1\"") != NULL, "the subscription id round-trips");
        check(strstr(out, "\"uri\":\"file:///a\"") != NULL, "the uri round-trips");
        check(strstr(out, "\"watchService\":null") != NULL, "an omitted watch service stays null");
        check(strstr(out, "\"parentPath\":null") != NULL, "an omitted parent path stays null");
        free(out);
    }

    /* Plain subscription. */
    out = read_norm(
        thread,
        "{\"op\":\"subscription\",\"subscriptionId\":\"sub-1\",\"uri\":\"file:///a\",\"subscribedAt\":42}",
        "query plain subscription size");
    if (out != NULL) {
        check(strstr(out, "\"subscriptionId\":\"sub-1\"") != NULL, "the subscription id round-trips");
        check(strstr(out, "\"subscribedAt\":42") != NULL, "the subscribedAt timestamp round-trips");
        free(out);
    }

    /* Rejections. */
    reject(thread, "{\"op\":\"nope\"}", -1, "an unknown op rejects with the route error");
    reject(thread, "{\"op\":\"resourceSubscription\",\"uri\":\"file:///a\"}", -1,
           "a resource subscription missing subscriptionId rejects");
    reject(thread, "garbage", -1, "a malformed document rejects");
    reject(thread, NULL, -3, "a null document rejects with NULL_ARGUMENT");

    check(TPipe_McpServer_Values_normalize(thread, NULL, NULL, NULL) == TPIPE_ERR_NULL_ARGUMENT,
          "a fully null call rejects with NULL_ARGUMENT");

    check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
    check(graal_tear_down_isolate(thread) == 0, "finalize TPipe");

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
