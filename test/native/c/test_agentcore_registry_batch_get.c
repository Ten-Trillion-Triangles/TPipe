#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*
 * Exercises TPipe_AgentCore_RegistryBatchGet_normalize, which drives
 * AgentCore's AgentRegistryBatchGetResult value model so the C side
 * reproduces the JVM's exact AWS registry SDK builder construction,
 * sealed-enum wire spellings, smithy Instant round-trip, and the three
 * derived failure booleans.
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
    int status = TPipe_AgentCore_RegistryBatchGet_normalize(thread, doc, NULL, &required);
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
        TPipe_AgentCore_RegistryBatchGet_normalize(thread, doc, result, &capacity);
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

    /* Empty document: no items, all derived booleans false. */
    char* out = read_norm(thread, "{}", "query empty size");
    if (out != NULL) {
        check(strstr(out, "\"records\":[]") != NULL, "omitted records stay empty");
        check(strstr(out, "\"errors\":[]") != NULL, "omitted errors stay empty");
        check(strstr(out, "\"isPartialFailure\":false") != NULL, "no items: partialFailure stays false");
        check(strstr(out, "\"hasFailures\":false") != NULL, "no errors: hasFailures stays false");
        check(strstr(out, "\"isCompleteFailure\":false") != NULL, "no items: completeFailure stays false");
        free(out);
    }

    /* Rich records + errors: sealed enums, Instants, nested Descriptors. */
    out = read_norm(
        thread,
        "{\"records\":["
        "{\"recordId\":\"rec-1\",\"name\":\"alpha\",\"recordType\":\"Agent\",\"status\":\"Approved\","
        "\"recordArn\":\"arn:rec-1\",\"registryArn\":\"arn:reg-1\",\"recordVersion\":\"v1\","
        "\"createdAt\":\"2024-05-01T10:00:00Z\",\"updatedAt\":\"2024-05-02T11:00:00Z\","
        "\"descriptors\":{\"mcpServer\":{\"data\":\"mcp-data\","
        "\"source\":{\"fromUrl\":{\"url\":\"https://x\"}}},"
        "\"custom\":{\"data\":\"c-data\"}}},"
        "{\"recordId\":\"rec-2\",\"recordType\":\"Mcp\",\"status\":\"Draft\","
        "\"recordArn\":\"arn:rec-2\",\"registryArn\":\"arn:reg-1\",\"name\":\"beta\","
        "\"recordVersion\":\"v1\",\"createdAt\":\"2024-06-01T00:00:00Z\",\"updatedAt\":\"2024-06-01T00:00:00Z\"}"
        "],\"errors\":["
        "{\"recordId\":\"rec-3\",\"registryId\":\"reg-1\",\"errorCode\":\"ResourceNotFound\",\"message\":\"not found\"},"
        "{\"recordId\":\"rec-4\",\"registryId\":\"reg-1\",\"errorCode\":\"weird-unknown-code\"}"
        "]}",
        "query rich size");
    if (out != NULL) {
        check(strstr(out, "\"recordId\":\"rec-1\"") != NULL, "the record id round-trips");
        check(strstr(out, "\"recordType\":\"AGENT\"") != NULL, "the RecordType singleton emits its uppercase wire spelling");
        check(strstr(out, "\"status\":\"APPROVED\"") != NULL, "the RegistryRecordStatus singleton emits its uppercase wire spelling");
        check(strstr(out, "\"createdAt\":\"2024-05-01T10:00:00Z\"") != NULL, "the smithy Instant round-trips as its ISO string");
        check(strstr(out, "\"mcpServer\"") != NULL && strstr(out, "\"data\":\"mcp-data\"") != NULL, "the nested Descriptors round-trip through the generated builders");
        check(strstr(out, "\"custom\"") != NULL && strstr(out, "\"data\":\"c-data\"") != NULL, "the custom descriptor round-trips");
        check(strstr(out, "\"ResourceNotFound\"") != NULL, "the known error-code singleton emits its mixed-case wire spelling");
        check(strstr(out, "\"weird-unknown-code\"") != NULL, "unknown codes fall back to SdkUnknown keeping the raw value");
        check(strstr(out, "\"isPartialFailure\":true") != NULL, "records and errors together: partialFailure");
        check(strstr(out, "\"hasFailures\":true") != NULL, "any error: hasFailures");
        check(strstr(out, "\"isCompleteFailure\":false") != NULL, "records present: completeFailure stays false");
        free(out);
    }

    /* Errors-only: completeFailure true, partialFailure false. */
    out = read_norm(
        thread,
        "{\"records\":[],\"errors\":[{\"recordId\":\"r9\",\"registryId\":\"reg-1\",\"errorCode\":\"AccessDenied\"}]}",
        "query errors-only size");
    if (out != NULL) {
        check(strstr(out, "\"isCompleteFailure\":true") != NULL, "no records with errors: completeFailure");
        check(strstr(out, "\"isPartialFailure\":false") != NULL, "no records: partialFailure stays false");
        check(strstr(out, "\"hasFailures\":true") != NULL, "errors present: hasFailures");
        free(out);
    }

    /* A record missing the required createdAt rejects with the route error. */
    int size = 0;
    int rc = TPipe_AgentCore_RegistryBatchGet_normalize(
        thread,
        "{\"records\":[{\"recordId\":\"r1\",\"createdAt\":123}]}",
        NULL, &size);
    check(rc == -1, "a malformed record rejects with the route error");

    /* A null document rejects with NULL_ARGUMENT. */
    rc = TPipe_AgentCore_RegistryBatchGet_normalize(thread, NULL, NULL, &size);
    check(rc == TPIPE_ERR_NULL_ARGUMENT, "a null document rejects with NULL_ARGUMENT");

    int shutdown_rc = TPipe_shutdown(thread);
    int finalize_rc = TPipe_finalize(thread);
    check(shutdown_rc == TPIPE_OK, "shutdown TPipe");
    check(finalize_rc == TPIPE_OK, "finalize TPipe");
    graal_tear_down_isolate(thread);

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
