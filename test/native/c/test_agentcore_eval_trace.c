#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*
 * The AgentCore evaluation trace adapter route is pure (redaction codec,
 * no AWS control clients, no server, no filesystem), so this fixture
 * exercises it fully offline against the selected image. The adapter
 * must reproduce the JVM's exact redaction: sensitive metadata keys
 * dropped, optional content gated by the flag.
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

static char* read_eval_records(graal_isolatethread_t* thread, const char* events,
                               int include_content, const char* description) {
    int required = 0;
    int status =
        TPipe_AgentCore_EvalTrace_toRecords(thread, events, include_content, NULL, &required);
    check(status == TPIPE_OK && required > 0, description);
    if (status != TPIPE_OK || required <= 0) {
        return NULL;
    }

    char* result = (char*) calloc((size_t) required, 1);
    check(result != NULL, "allocate eval-record output buffer");
    if (result == NULL) {
        return NULL;
    }

    int capacity = required;
    status =
        TPipe_AgentCore_EvalTrace_toRecords(thread, events, include_content, result, &capacity);
    check(status == TPIPE_OK && capacity == required,
          "read eval-record output through sized C output buffer");
    if (status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

static const char* EVENTS =
    "["
    "{\"timestamp\":1,\"pipeId\":\"p-1\",\"pipeName\":\"pl-1\",\"eventType\":\"PIPE_SUCCESS\","
    "\"phase\":\"EXECUTION\",\"content\":\"hello\","
    "\"metadata\":{\"prompt\":\"secret\",\"model\":\"gpt\",\"n\":5,\"flag\":true}},"
    "{\"timestamp\":2,\"pipeId\":\"p-2\",\"pipeName\":\"pl-2\",\"eventType\":\"PIPE_FAILURE\","
    "\"phase\":\"ERROR\"}"
    "]";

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

    /* includeContent=false: content key must be absent on every record. */
    char* without_content =
        read_eval_records(thread, EVENTS, 0, "query toRecords size (no content)");
    int first_ok = without_content != NULL;
    if (first_ok) {
        int has_record = strstr(without_content, "\"traceId\":\"p-1\"") != NULL;
        int has_type = strstr(without_content, "\"eventType\":\"PIPE_SUCCESS\"") != NULL;
        int has_phase = strstr(without_content, "\"phase\":\"EXECUTION\"") != NULL;
        int has_model = strstr(without_content, "\"model\":\"gpt\"") != NULL;
        int no_prompt = strstr(without_content, "secret") == NULL &&
                        strstr(without_content, "\"prompt\"") == NULL;
        int no_content = strstr(without_content, "\"content\"") == NULL;
        int second_record = strstr(without_content, "\"pipeName\":\"pl-2\"") != NULL &&
                            strstr(without_content, "\"traceId\":\"p-2\"") != NULL;
        check(has_record, "the redacted record carries its trace id");
        check(has_type && has_phase, "the record carries its event type and phase");
        check(has_model, "non-sensitive metadata survives the redaction");
        check(no_prompt, "the sensitive prompt metadata is dropped");
        check(no_content, "content is omitted when the flag is off");
        check(second_record, "the second event is also redacted");
    }
    free(without_content);

    /* includeContent=true: the first record must carry its content text. */
    char* with_content =
        read_eval_records(thread, EVENTS, 1, "query toRecords size (with content)");
    int second_ok = with_content != NULL;
    if (second_ok) {
        check(
            strstr(with_content, "\"content\":\"hello\"") != NULL,
            "content is emitted when the flag is on");
        check(strstr(with_content, "\"traceId\":\"p-1\"") != NULL,
              "the record still carries its trace id");
    }
    free(with_content);

    /* null events document must reject. */
    int required = 0;
    int status =
        TPipe_AgentCore_EvalTrace_toRecords(thread, NULL, 0, NULL, &required);
    check(status == TPIPE_ERR_NULL_ARGUMENT, "toRecords rejects a null document");

    check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
    check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
