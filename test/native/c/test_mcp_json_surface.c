#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

typedef int (*json_extractor)(graal_isolatethread_t*, const char*, char*, int*);
typedef int (*handle_text_getter)(graal_isolatethread_t*, tpipe_handle_t, char*, int*);
typedef tpipe_handle_t (*error_factory)(graal_isolatethread_t*, const char*, const char*, int);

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

static char* read_text(
    graal_isolatethread_t* thread,
    json_extractor getter,
    const char* value,
    int* status
) {
    int required = 0;
    *status = getter(thread, value, NULL, &required);
    if (*status != TPIPE_OK || required <= 0) {
        return NULL;
    }

    char* result = (char*)calloc((size_t)required, sizeof(char));
    if (result == NULL) {
        *status = TPIPE_ERR_OUT_OF_MEMORY;
        return NULL;
    }
    *status = getter(thread, value, result, &required);
    if (*status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

static char* read_handle_text(
    graal_isolatethread_t* thread,
    handle_text_getter getter,
    tpipe_handle_t handle,
    int* status
) {
    int required = 0;
    *status = getter(thread, handle, NULL, &required);
    if (*status != TPIPE_OK || required <= 0) {
        return NULL;
    }

    char* result = (char*)calloc((size_t)required, sizeof(char));
    if (result == NULL) {
        *status = TPIPE_ERR_OUT_OF_MEMORY;
        return NULL;
    }
    *status = getter(thread, handle, result, &required);
    if (*status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

static int finish_runtime(graal_isolatethread_t* thread) {
    int shutdown_status = TPipe_shutdown(thread);
    check(shutdown_status == TPIPE_OK, "shutdown TPipe");
    if (shutdown_status != TPIPE_OK) {
        return 0;
    }

    int finalize_status = TPipe_finalize(thread);
    check(finalize_status == TPIPE_OK, "finalize TPipe");
    if (finalize_status != TPIPE_OK) {
        return 0;
    }

    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");
    return teardown_status == 0;
}

static void test_extractors(graal_isolatethread_t* thread) {
    const char* document =
        "{\"tools\":[{\"name\":\"echo\"}],"
        "\"resources\":[{\"uri\":\"file:///one\",\"name\":\"one\"}],"
        "\"resourceTemplates\":[{\"uriTemplate\":\"file:///{id}\",\"name\":\"templated\"}],"
        "\"prompts\":[{\"name\":\"greet\",\"description\":\"hello\"}]}";
    int status = TPIPE_ERR_UNKNOWN;

    char* resources = read_text(thread, TPipe_MCP_extractResourcesJson, document, &status);
    check(status == TPIPE_OK && resources != NULL && strstr(resources, "file:///one") != NULL,
          "extract MCP resources preserves resource fields");
    free(resources);

    char* templates = read_text(thread, TPipe_MCP_extractResourceTemplatesJson, document, &status);
    check(status == TPIPE_OK && templates != NULL && strstr(templates, "file:///{id}") != NULL,
          "extract MCP resource templates preserves URI templates");
    free(templates);

    char* prompts = read_text(thread, TPipe_MCP_extractPromptsJson, document, &status);
    check(status == TPIPE_OK && prompts != NULL && strstr(prompts, "greet") != NULL,
          "extract MCP prompts preserves prompt names");
    free(prompts);
}

static void test_companion_errors(graal_isolatethread_t* thread) {
    struct error_case {
        error_factory factory;
        int expected_code;
        const char* description;
    } cases[] = {
        {TPipe_MCP_createJsonRpcInvalidRequest, -32600, "invalid-request"},
        {TPipe_MCP_createJsonRpcMethodNotFound, -32601, "method-not-found"},
        {TPipe_MCP_createJsonRpcInvalidParams, -32602, "invalid-params"},
        {TPipe_MCP_createJsonRpcInternalError, -32603, "internal-error"},
    };

    for (size_t i = 0; i < sizeof(cases) / sizeof(cases[0]); ++i) {
        tpipe_handle_t error = cases[i].factory(
            thread, cases[i].description, "{\"detail\":1}", 1);
        char description[128];
        snprintf(description, sizeof(description), "%s companion factory returns a handle", cases[i].description);
        check(error != 0, description);
        if (error == 0) {
            continue;
        }

        snprintf(description, sizeof(description), "%s preserves its JSON-RPC code", cases[i].description);
        check(TPipe_MCP_getMcpJsonRpcErrorCode(thread, error) == cases[i].expected_code,
              description);

        int status = TPIPE_ERR_UNKNOWN;
        char* message = read_handle_text(thread, TPipe_MCP_getMcpJsonRpcErrorMessage,
                                          error, &status);
        snprintf(description, sizeof(description), "%s preserves its message", cases[i].description);
        check(status == TPIPE_OK && message != NULL && strcmp(message, cases[i].description) == 0,
              description);
        free(message);

        char* data = read_handle_text(thread, TPipe_MCP_getMcpJsonRpcErrorDataJson,
                                      error, &status);
        snprintf(description, sizeof(description), "%s preserves its data JSON", cases[i].description);
        check(status == TPIPE_OK && data != NULL && strcmp(data, "{\"detail\":1}") == 0,
              description);
        free(data);

        snprintf(description, sizeof(description), "release %s companion error", cases[i].description);
        check(TPipe_MCP_releaseMcpJsonRpcError(thread, error) == TPIPE_OK,
              description);
        check(TPipe_MCP_getMcpJsonRpcErrorCode(thread, error) == TPIPE_ERR_INVALID_HANDLE,
              "released MCP companion error rejects stale access");
    }
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) {
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    int init_status = TPipe_init(thread, NULL);
    check(init_status == TPIPE_OK, "initialize TPipe");
    if (init_status != TPIPE_OK) {
        graal_tear_down_isolate(thread);
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    test_extractors(thread);
    test_companion_errors(thread);
    int runtime_status = finish_runtime(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 && runtime_status ? 0 : 1;
}
