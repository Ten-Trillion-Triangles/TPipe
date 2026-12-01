#include "graalvm_abi.h"

#include <stdio.h>
#include <string.h>

typedef int (*endpoint_getter)(graal_isolatethread_t*, char*, int*);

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

static void check_endpoint(
    graal_isolatethread_t* thread,
    endpoint_getter getter,
    const char* expected,
    const char* description
) {
    int required = 0;
    int query_status = getter(thread, NULL, &required);
    check(query_status == TPIPE_OK && required == (int)strlen(expected) + 1,
          "endpoint size query reports the complete UTF-8 string");

    char buffer[256] = {0};
    int capacity = (int)sizeof(buffer);
    int read_status = getter(thread, buffer, &capacity);
    check(read_status == TPIPE_OK && strcmp(buffer, expected) == 0,
          description);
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

    check(TPipe_OllamaEndpoints_init(thread, "10.24.3.7", 11555) == TPIPE_OK,
          "initialize Ollama endpoint singleton");

    check_endpoint(thread, TPipe_OllamaEndpoints_getGenerate,
                   "http://10.24.3.7:11555/api/generate",
                   "generate endpoint preserves the configured host and port");
    check_endpoint(thread, TPipe_OllamaEndpoints_getChat,
                   "http://10.24.3.7:11555/api/chat",
                   "chat endpoint preserves the configured host and port");
    check_endpoint(thread, TPipe_OllamaEndpoints_getPull,
                   "http://10.24.3.7:11555/api/pull",
                   "pull endpoint preserves the configured host and port");
    check_endpoint(thread, TPipe_OllamaEndpoints_getPush,
                   "http://10.24.3.7:11555/api/push",
                   "push endpoint preserves the configured host and port");
    check_endpoint(thread, TPipe_OllamaEndpoints_getCreate,
                   "http://10.24.3.7:11555/api/create",
                   "create endpoint preserves the configured host and port");
    check_endpoint(thread, TPipe_OllamaEndpoints_getDelete,
                   "http://10.24.3.7:11555/api/delete",
                   "delete endpoint preserves the configured host and port");
    check_endpoint(thread, TPipe_OllamaEndpoints_getCopy,
                   "http://10.24.3.7:11555/api/copy",
                   "copy endpoint preserves the configured host and port");
    check_endpoint(thread, TPipe_OllamaEndpoints_getList,
                   "http://10.24.3.7:11555/api/tags",
                   "list endpoint preserves the Ollama tags route");
    check_endpoint(thread, TPipe_OllamaEndpoints_getRunning,
                   "http://10.24.3.7:11555/api/ps",
                   "running endpoint preserves the Ollama process route");
    check_endpoint(thread, TPipe_OllamaEndpoints_getShow,
                   "http://10.24.3.7:11555/api/show",
                   "show endpoint preserves the configured host and port");
    check_endpoint(thread, TPipe_OllamaEndpoints_getEmbeddings,
                   "http://10.24.3.7:11555/api/embeddings",
                   "embeddings endpoint preserves the configured host and port");
    check_endpoint(thread, TPipe_OllamaEndpoints_getVersion,
                   "http://10.24.3.7:11555/api/version",
                   "version endpoint preserves the configured host and port");

    int runtime_status = finish_runtime(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 && runtime_status ? 0 : 1;
}
