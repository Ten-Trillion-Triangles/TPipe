#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static int checks = 0;
static int failures = 0;

static void check(int condition, const char* description) {
    checks += 1;
    if (condition) {
        printf("PASS: %s\n", description);
    } else {
        printf("FAIL: %s\n", description);
        failures += 1;
    }
}

static char* callback_copy(uint64_t user_data, const char* argument, size_t length) {
    (void)user_data;
    const char prefix[] = "path:";
    char* result = (char*)malloc(sizeof(prefix) - 1 + length + 1);
    if (result == NULL) return NULL;
    memcpy(result, prefix, sizeof(prefix) - 1);
    if (argument != NULL && length > 0) memcpy(result + sizeof(prefix) - 1, argument, length);
    result[sizeof(prefix) - 1 + length] = '\0';
    return result;
}

typedef int (*set_string_route)(graal_isolatethread_t*, tpipe_handle_t, const char*);
typedef int (*get_string_route)(graal_isolatethread_t*, tpipe_handle_t, char*, int*);

static void round_trip(
    graal_isolatethread_t* thread,
    tpipe_handle_t path,
    set_string_route setter,
    get_string_route getter,
    const char* value,
    const char* description) {
    char output[512] = {0};
    int output_size = (int)sizeof(output);
    int set_status = setter(thread, path, value);
    int get_status = getter(thread, path, output, &output_size);
    check(set_status == TPIPE_OK && get_status == TPIPE_OK && strcmp(output, value) == 0,
          description);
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

    tpipe_handle_t path = TPipe_PathObject_create(thread);
    check(path != 0, "create PathObject");
    if (path != 0) {
        round_trip(thread, path, TPipe_PathObject_setPathName,
                   TPipe_PathObject_getPathName, "native-path", "pathName round-trip");
        round_trip(thread, path, TPipe_PathObject_setPathDescription,
                   TPipe_PathObject_getPathDescription, "native description",
                   "pathDescription round-trip");
        round_trip(thread, path, TPipe_PathObject_setPathSchema,
                   TPipe_PathObject_getPathSchema, "{\"type\":\"object\"}",
                   "pathSchema round-trip");
        round_trip(thread, path, TPipe_PathObject_setDispatchHint,
                   TPipe_PathObject_getDispatchHint, "prefer-native",
                   "dispatchHint round-trip");

        const char* signature_json =
            "{\"name\":\"ignored-by-abi-name\",\"parameters\":["
            "{\"name\":\"count\",\"type\":\"Int\",\"kotlinType\":\"kotlin.Int\","
            "\"isOptional\":false,\"defaultValue\":null,\"enumValues\":[],"
            "\"description\":\"The count to echo.\"}],"
            "\"returnType\":{\"type\":\"String\",\"kotlinType\":\"kotlin.String\","
            "\"isNullable\":false,\"description\":\"\"},"
            "\"description\":\"Path callback echo.\"}";
        tpipe_callback_token_t token = TPipe_RegisterLambda(
            thread, TPIPE_CALLBACK_KIND_STRING_STRING, (void*)callback_copy, 0);
        check(token != 0, "register PathObject PCP callback");
        if (token != 0) {
            check(TPipe_PathObject_bindCallbackFunction(
                      thread, path, "pathNativeEcho", signature_json, token) == TPIPE_OK,
                  "bind PathObject PCP callback");

            tpipe_handle_t schema = TPipe_PathObject_getPcpSchemaHandle(thread, path);
            check(schema != 0, "PathObject callback creates PCP schema");
            if (schema != 0) {
                check(TPipe_PcpContext_getTPipeOptionCount(thread, schema) == 1,
                      "PathObject PCP schema retains callback option");
            }

            char result[512] = {0};
            int result_size = (int)sizeof(result);
            int invoke_status = TPipe_FunctionRegistry_invokeJson(
                thread, "pathNativeEcho", "{\"count\":\"7\"}", result, &result_size);
            check(invoke_status == TPIPE_OK &&
                      strcmp(result, "path:{\"count\":7}") == 0,
                  "invoke PathObject PCP callback through registry");

            check(TPipe_PathObject_unbindCallbackFunction(
                      thread, path, "pathNativeEcho") == TPIPE_OK,
                  "unbind PathObject PCP callback");
            if (schema != 0) {
                check(TPipe_PcpContext_getTPipeOptionCount(thread, schema) == 0,
                      "PathObject PCP schema removes callback option");
            }
            check(TPipe_FunctionRegistry_invokeJson(
                      thread, "pathNativeEcho", "{\"count\":\"8\"}", result, &result_size) != TPIPE_OK,
                  "unbound PathObject callback is no longer invokable");
            check(TPipe_ReleaseLambda(thread, token) == 1,
                  "release PathObject PCP callback token");
        }

        check(TPipe_PathObject_bindCallbackFunction(
                  thread, path, "", "{}", 0) == TPIPE_ERR_INVALID_ARGUMENT,
              "reject blank PathObject callback name");
        check(TPipe_PathObject_bindCallbackFunction(
                  thread, path, "badToken", "{}", 0xdeadbeefL) == TPIPE_ERR_INVALID_ARGUMENT,
              "reject invalid PathObject callback token");
        check(TPipe_PathObject_unbindCallbackFunction(
                  thread, path, "missing") == TPIPE_ERR_INVALID_ARGUMENT,
              "reject missing PathObject callback binding");

        check(TPipe_PathObject_release(thread, path) == TPIPE_OK,
              "release PathObject");
    }

    int shutdown_status = TPipe_shutdown(thread);
    check(shutdown_status == TPIPE_OK, "shutdown TPipe");
    int finalize_status = TPipe_finalize(thread);
    check(finalize_status == TPIPE_OK, "finalize TPipe");
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 && teardown_status == 0 ? 0 : 1;
}
