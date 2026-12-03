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

typedef int (*executor_fn)(graal_isolatethread_t*, tpipe_handle_t, const char*,
                           tpipe_handle_t, char*, int*);

static void execute_and_check(graal_isolatethread_t* thread,
                              tpipe_handle_t executor,
                              tpipe_handle_t context,
                              executor_fn execute,
                              const char* request,
                              const char* description) {
    char output[16384] = {0};
    int output_size = (int)sizeof(output);
    int status = execute(thread, executor, request, context, output, &output_size);
    check(status == TPIPE_OK && strstr(output, "\"success\"") != NULL,
          description);
    if (status != TPIPE_OK) {
        printf("  observed executor status=%d output='%s'\n", status, output);
    }
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) return 1;

    int init_status = TPipe_init(thread, NULL);
    check(init_status == TPIPE_OK, "initialize TPipe");
    if (init_status == TPIPE_OK) {
        tpipe_handle_t context = TPipe_PcpContext_create(thread);
        tpipe_handle_t stdio = TPipe_StdioExecutor_create(thread);
        tpipe_handle_t http = TPipe_HttpExecutor_create(thread);
        tpipe_handle_t python = TPipe_PythonExecutor_create(thread);
        tpipe_handle_t kotlin = TPipe_KotlinExecutor_create(thread);
        tpipe_handle_t javascript = TPipe_JavaScriptExecutor_create(thread);
        check(context != 0 && stdio != 0 && http != 0 && python != 0 &&
                  kotlin != 0 && javascript != 0,
              "create PCP execution handles");
        if (context != 0) {
            if (stdio != 0) {
                execute_and_check(
                    thread, stdio, context, TPipe_StdioExecutor_executeJson,
                    "{\"stdioContextOptions\":{\"command\":\"/bin/echo\",\"args\":[\"abi-stdio\"],\"executionMode\":\"ONE_SHOT\",\"permissions\":[\"Execute\"]}}",
                    "execute stdio request through ABI JSON bridge");
            }
            if (http != 0) {
                execute_and_check(
                    thread, http, context, TPipe_HttpExecutor_executeJson,
                    "{\"httpContextOptions\":{}}",
                    "return deterministic HTTP executor result without a base URL");
            }
            if (python != 0) {
                execute_and_check(
                    thread, python, context, TPipe_PythonExecutor_executeJson,
                    "{\"argumentsOrFunctionParams\":[\"\"]}",
                    "return deterministic Python executor result for empty script");
            }
            if (kotlin != 0) {
                execute_and_check(
                    thread, kotlin, context, TPipe_KotlinExecutor_executeJson,
                    "{\"argumentsOrFunctionParams\":[\"throw RuntimeException()\"]}",
                    "return deterministic Kotlin executor result through ABI JSON bridge");
            }
            if (javascript != 0) {
                execute_and_check(
                    thread, javascript, context, TPipe_JavaScriptExecutor_executeJson,
                    "{\"argumentsOrFunctionParams\":[\"process.exit(1)\"]}",
                    "return deterministic JavaScript executor result through ABI JSON bridge");
            }
        }

        tpipe_handle_t security = TPipe_PythonSecurityManager_create(thread);
        check(security != 0, "create Python security manager");
        if (security != 0) {
            char validation[8192] = {0};
            int validation_size = (int)sizeof(validation);
            int validation_status = TPipe_PythonSecurityManager_validateRequestJson(
                thread, security, "import subprocess", "{}", validation, &validation_size);
            check(validation_status == TPIPE_OK && strstr(validation, "isValid") != NULL,
                  "validate Python request through ABI JSON bridge");
            check(TPipe_PythonSecurityManager_release(thread, security) == TPIPE_OK,
                  "release Python security manager");
        }

        char tuner_output[8192] = {0};
        int tuner_size = (int)sizeof(tuner_output);
        check(TPipe_Tuner_runJson(thread, "", 0, tuner_output, &tuner_size) ==
                  TPIPE_ERR_INVALID_ARGUMENT,
              "reject non-positive Tuner target through ABI contract");

        if (javascript != 0) TPipe_JavaScriptExecutor_release(thread, javascript);
        if (kotlin != 0) TPipe_KotlinExecutor_release(thread, kotlin);
        if (python != 0) TPipe_PythonExecutor_release(thread, python);
        if (http != 0) TPipe_HttpExecutor_release(thread, http);
        if (stdio != 0) TPipe_StdioExecutor_release(thread, stdio);
        if (context != 0) TPipe_PcpContext_release(thread, context);
        check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
        check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    }

    check(graal_tear_down_isolate(thread) == 0, "tear down isolate");
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
