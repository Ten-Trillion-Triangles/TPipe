#include "graalvm_abi.h"

#include <stdio.h>
#include <string.h>

static int checks;
static int failures;

static void check(int condition, const char* description) {
    checks += 1;
    if (condition) {
        printf("PASS: %s\n", description);
    } else {
        printf("FAIL: %s\n", description);
        failures += 1;
    }
}

static int expect_rc(const char* operation, int actual, int expected) {
    if (actual == expected) {
        check(1, operation);
        return 1;
    }
    printf("FAIL: %s returned %d; expected %d\n", operation, actual, expected);
    failures += 1;
    checks += 1;
    return 0;
}

static int read_content_equals(
    graal_isolatethread_t* thread,
    tpipe_handle_t content,
    const char* expected) {
    char text[128] = {0};
    int size = (int)sizeof(text);
    return TPipe_Content_getText(thread, content, text, &size) == TPIPE_OK &&
           strcmp(text, expected) == 0;
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) return 1;

    int initialized = TPipe_init(thread, NULL) == TPIPE_OK;
    check(initialized, "initialize TPipe");
    if (!initialized) {
        graal_tear_down_isolate(thread);
        return 1;
    }

    tpipe_handle_t connector = TPipe_Connector_create(thread);
    tpipe_handle_t branch = TPipe_Pipeline_create(thread);
    tpipe_handle_t input = TPipe_Content_create(thread);
    tpipe_handle_t object_key = TPipe_Content_create(thread);
    tpipe_handle_t multi = TPipe_MultiConnector_create(thread);
    check(connector != 0, "create Connector");
    check(branch != 0, "create Connector branch Pipeline");
    check(input != 0, "create execution Content");
    check(object_key != 0, "create object-valued route key");
    check(multi != 0, "create MultiConnector");

    if (connector != 0 && branch != 0 && input != 0 && object_key != 0 && multi != 0) {
        expect_rc("set execution input text",
                  TPipe_Content_setText(thread, input, "connector input"), TPIPE_OK);
        expect_rc("set object-valued route key text",
                  TPipe_Content_setText(thread, object_key, "route object key"), TPIPE_OK);
        expect_rc("add string-keyed branch",
                  TPipe_Connector_add(thread, connector, "alpha", branch), TPIPE_OK);

        char id[128] = {0};
        int id_size = (int)sizeof(id);
        check(TPipe_Connector_getId(thread, connector, id, &id_size) == TPIPE_OK && id[0] != '\0',
              "read Connector id");
        check(TPipe_Connector_getBranchCount(thread, connector) == 1,
              "read string-keyed branch count");
        char keys[256] = {0};
        int keys_size = (int)sizeof(keys);
        check(TPipe_Connector_getBranchKeysJson(thread, connector, keys, &keys_size) == TPIPE_OK &&
                  strstr(keys, "alpha") != NULL,
              "read string-keyed branch names");
        int tracing = TPipe_Connector_getTracingEnabled(thread, connector);
        check(tracing == 0 || tracing == 1, "read Connector tracing state");

        expect_rc("select string default path",
                  TPipe_Connector_setDefaultPath(thread, connector, "alpha"), TPIPE_OK);
        tpipe_handle_t string_lookup = TPipe_Connector_get(thread, connector, "alpha");
        check(string_lookup != 0, "lookup string-valued route key");
        if (string_lookup != 0) {
            expect_rc("release looked-up string-key Pipeline handle",
                      TPipe_Pipeline_release(thread, string_lookup), TPIPE_OK);
        }
        tpipe_handle_t json_result = TPipe_Connector_executePathJson(
            thread, connector, "\"alpha\"", input);
        check(json_result != 0 && json_result != input,
              "execute Connector string-keyed path with an independently owned result");
        if (json_result != 0) {
            check(read_content_equals(thread, json_result, "connector input"),
                  "string-keyed execution returns copied branch content");
            expect_rc("release string-keyed result",
                      TPipe_Content_release(thread, json_result), TPIPE_OK);
        }
        check(read_content_equals(thread, input, "connector input"),
              "string-keyed execution preserves input ownership and value");

        expect_rc("add object-keyed branch",
                  TPipe_Connector_addPathHandle(thread, connector, object_key, branch), TPIPE_OK);
        check(TPipe_Connector_getBranchCount(thread, connector) == 2,
              "object-valued keys remain distinct Connector branches");
        expect_rc("select object-valued default path",
                  TPipe_Connector_setDefaultPathHandle(thread, connector, object_key), TPIPE_OK);
        tpipe_handle_t lookup = TPipe_Connector_getPathHandle(thread, connector, object_key);
        check(lookup != 0, "lookup object-valued route key");
        if (lookup != 0) {
            expect_rc("release looked-up Pipeline handle",
                      TPipe_Pipeline_release(thread, lookup), TPIPE_OK);
        }
        tpipe_handle_t handle_result = TPipe_Connector_executePathHandle(
            thread, connector, object_key, input);
        check(handle_result != 0 && handle_result != input,
              "execute Connector object-valued path with an independently owned result");
        if (handle_result != 0) {
            check(read_content_equals(thread, handle_result, "connector input"),
                  "object-keyed execution returns copied branch content");
            expect_rc("release object-keyed result",
                      TPipe_Content_release(thread, handle_result), TPIPE_OK);
        }
        check(read_content_equals(thread, input, "connector input"),
              "object-keyed execution preserves input ownership and value");

        expect_rc("add Connector to MultiConnector",
                  TPipe_MultiConnector_add(thread, multi, connector), TPIPE_OK);
        check(TPipe_MultiConnector_getConnectorCount(thread, multi) == 1,
              "read MultiConnector child count");
        for (int mode = 0; mode < 3; ++mode) {
            char description[64];
            (void)snprintf(description, sizeof(description), "round-trip MultiConnector mode %d", mode);
            expect_rc(description, TPipe_MultiConnector_setMode(thread, multi, mode), TPIPE_OK);
            check(TPipe_MultiConnector_getMode(thread, multi) == mode, description);
        }
        expect_rc("reject invalid MultiConnector mode",
                  TPipe_MultiConnector_setMode(thread, multi, 99), TPIPE_ERR_INVALID_ARGUMENT);
    }

    if (multi != 0) expect_rc("release MultiConnector", TPipe_MultiConnector_release(thread, multi), TPIPE_OK);
    if (object_key != 0) expect_rc("release object-valued key", TPipe_Content_release(thread, object_key), TPIPE_OK);
    if (input != 0) expect_rc("release execution input", TPipe_Content_release(thread, input), TPIPE_OK);
    if (branch != 0) expect_rc("release Connector branch", TPipe_Pipeline_release(thread, branch), TPIPE_OK);
    if (connector != 0) expect_rc("release Connector", TPipe_Connector_release(thread, connector), TPIPE_OK);

    expect_rc("shutdown TPipe", TPipe_shutdown(thread), TPIPE_OK);
    expect_rc("finalize TPipe", TPipe_finalize(thread), TPIPE_OK);
    check(graal_tear_down_isolate(thread) == 0, "tear down isolate");
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
