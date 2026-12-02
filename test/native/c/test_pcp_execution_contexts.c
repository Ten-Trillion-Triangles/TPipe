#include "graalvm_abi.h"

#include <stdio.h>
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

typedef int (*string_getter)(graal_isolatethread_t*, tpipe_handle_t, char*, int*);
typedef int (*string_setter)(graal_isolatethread_t*, tpipe_handle_t, const char*);

static int read_string(
    graal_isolatethread_t* thread,
    string_getter getter,
    tpipe_handle_t handle,
    char* buffer,
    int capacity
) {
    int size = capacity;
    int status = getter(thread, handle, buffer, &size);
    if (status == TPIPE_OK && size >= 0 && size <= capacity) {
        return status;
    }
    buffer[0] = '\0';
    return status == TPIPE_OK ? TPIPE_ERR_BUFFER_TOO_SMALL : status;
}

static void check_field(
    graal_isolatethread_t* thread,
    tpipe_handle_t handle,
    string_getter getter,
    string_setter setter,
    const char* encoded_value,
    const char* expected,
    const char* name
) {
    char value[2048];
    check(setter(thread, handle, encoded_value) == TPIPE_OK, name);
    check(read_string(thread, getter, handle, value, sizeof(value)) == TPIPE_OK &&
              strcmp(value, expected) == 0,
          name);
}

static void check_invalid_preserves(
    graal_isolatethread_t* thread,
    tpipe_handle_t handle,
    string_getter getter,
    string_setter setter,
    const char* expected,
    const char* name
) {
    char value[2048];
    check(setter(thread, handle, "{not-json") != TPIPE_OK, name);
    check(read_string(thread, getter, handle, value, sizeof(value)) == TPIPE_OK &&
              strcmp(value, expected) == 0,
          name);
}

static void test_kotlin_context(graal_isolatethread_t* thread) {
    tpipe_handle_t context = TPipe_KotlinContext_createWithCinit(thread, 1);
    check(context != 0, "create KotlinContext with cinit");
    if (context == 0) {
        return;
    }

    check(TPipe_KotlinContext_getCinit(thread, context) == 1,
          "KotlinContext cinit is preserved");
    check_field(thread, context, TPipe_KotlinContext_getAllowedImports,
                TPipe_KotlinContext_setAllowedImports, "[\"kotlin.io\",\"java.time\"]",
                "[\"kotlin.io\",\"java.time\"]", "KotlinContext allowedImports");
    check_field(thread, context, TPipe_KotlinContext_getBlockedImports,
                TPipe_KotlinContext_setBlockedImports, "[\"java.lang.reflect\"]",
                "[\"java.lang.reflect\"]", "KotlinContext blockedImports");
    check_field(thread, context, TPipe_KotlinContext_getAllowedPackages,
                TPipe_KotlinContext_setAllowedPackages, "[\"com.example\"]",
                "[\"com.example\"]", "KotlinContext allowedPackages");
    check_field(thread, context, TPipe_KotlinContext_getBlockedPackages,
                TPipe_KotlinContext_setBlockedPackages, "[\"sun\"]",
                "[\"sun\"]", "KotlinContext blockedPackages");
    check_field(thread, context, TPipe_KotlinContext_getAllowTpipeIntrospection,
                TPipe_KotlinContext_setAllowTpipeIntrospection, "false", "false",
                "KotlinContext allowTpipeIntrospection");
    check_field(thread, context, TPipe_KotlinContext_getAllowHostApplicationAccess,
                TPipe_KotlinContext_setAllowHostApplicationAccess, "true", "true",
                "KotlinContext allowHostApplicationAccess");
    check_field(thread, context, TPipe_KotlinContext_getExposedBindings,
                TPipe_KotlinContext_setExposedBindings, "{\"answer\":\"42\"}",
                "{\"answer\":\"42\"}", "KotlinContext exposedBindings");
    check_field(thread, context, TPipe_KotlinContext_getAllowReflection,
                TPipe_KotlinContext_setAllowReflection, "true", "true",
                "KotlinContext allowReflection");
    check_field(thread, context, TPipe_KotlinContext_getAllowClassLoaderAccess,
                TPipe_KotlinContext_setAllowClassLoaderAccess, "true", "true",
                "KotlinContext allowClassLoaderAccess");
    check_field(thread, context, TPipe_KotlinContext_getWorkingDirectory,
                TPipe_KotlinContext_setWorkingDirectory, "\"/tmp/kotlin-context\"",
                "\"/tmp/kotlin-context\"", "KotlinContext workingDirectory");
    check_field(thread, context, TPipe_KotlinContext_getAllowFileRead,
                TPipe_KotlinContext_setAllowFileRead, "true", "true",
                "KotlinContext allowFileRead");
    check_field(thread, context, TPipe_KotlinContext_getAllowFileWrite,
                TPipe_KotlinContext_setAllowFileWrite, "true", "true",
                "KotlinContext allowFileWrite");
    check_field(thread, context, TPipe_KotlinContext_getAllowFileDelete,
                TPipe_KotlinContext_setAllowFileDelete, "true", "true",
                "KotlinContext allowFileDelete");
    check_field(thread, context, TPipe_KotlinContext_getTimeoutMs,
                TPipe_KotlinContext_setTimeoutMs, "1234", "1234", "KotlinContext timeoutMs");
    check_field(thread, context, TPipe_KotlinContext_getPermissions,
                TPipe_KotlinContext_setPermissions, "[\"Read\",\"Execute\"]",
                "[\"Read\",\"Execute\"]", "KotlinContext permissions");
    check_field(thread, context, TPipe_KotlinContext_getEnvironmentVariables,
                TPipe_KotlinContext_setEnvironmentVariables, "{\"MODE\":\"test\"}",
                "{\"MODE\":\"test\"}", "KotlinContext environmentVariables");
    check_field(thread, context, TPipe_KotlinContext_getAllowNetworkAccess,
                TPipe_KotlinContext_setAllowNetworkAccess, "true", "true",
                "KotlinContext allowNetworkAccess");
    check_field(thread, context, TPipe_KotlinContext_getAllowProcessExecution,
                TPipe_KotlinContext_setAllowProcessExecution, "true", "true",
                "KotlinContext allowProcessExecution");
    check_invalid_preserves(thread, context, TPipe_KotlinContext_getAllowedImports,
                            TPipe_KotlinContext_setAllowedImports,
                            "[\"kotlin.io\",\"java.time\"]",
                            "KotlinContext invalid JSON preserves allowedImports");

    check(TPipe_KotlinContext_release(thread, context) == TPIPE_OK,
          "release KotlinContext");
    check(TPipe_KotlinContext_getCinit(thread, context) == TPIPE_ERR_INVALID_HANDLE,
          "released KotlinContext is stale");
}

static void test_python_context(graal_isolatethread_t* thread) {
    tpipe_handle_t context = TPipe_PythonContext_createWithCinit(thread, 1);
    check(context != 0, "create PythonContext with cinit");
    if (context == 0) {
        return;
    }

    check(TPipe_PythonContext_getCinit(thread, context) == 1,
          "PythonContext cinit is preserved");
    check_field(thread, context, TPipe_PythonContext_getAvailablePackages,
                TPipe_PythonContext_setAvailablePackages, "[\"numpy\",\"pandas\"]",
                "[\"numpy\",\"pandas\"]", "PythonContext availablePackages");
    check_field(thread, context, TPipe_PythonContext_getPythonVersion,
                TPipe_PythonContext_setPythonVersion, "\"3.12.1\"", "\"3.12.1\"",
                "PythonContext pythonVersion");
    check_field(thread, context, TPipe_PythonContext_getPythonPath,
                TPipe_PythonContext_setPythonPath, "\"/usr/bin/python3\"", "\"/usr/bin/python3\"",
                "PythonContext pythonPath");
    check_field(thread, context, TPipe_PythonContext_getWorkingDirectory,
                TPipe_PythonContext_setWorkingDirectory, "\"/tmp/python-context\"",
                "\"/tmp/python-context\"", "PythonContext workingDirectory");
    check_field(thread, context, TPipe_PythonContext_getEnvironmentVariables,
                TPipe_PythonContext_setEnvironmentVariables, "{\"PYTHONUNBUFFERED\":\"1\"}",
                "{\"PYTHONUNBUFFERED\":\"1\"}", "PythonContext environmentVariables");
    check_field(thread, context, TPipe_PythonContext_getTimeoutMs,
                TPipe_PythonContext_setTimeoutMs, "4321", "4321", "PythonContext timeoutMs");
    check_field(thread, context, TPipe_PythonContext_getCaptureOutput,
                TPipe_PythonContext_setCaptureOutput, "false", "false", "PythonContext captureOutput");
    check_field(thread, context, TPipe_PythonContext_getPermissions,
                TPipe_PythonContext_setPermissions, "[\"Read\",\"Write\"]",
                "[\"Read\",\"Write\"]", "PythonContext permissions");
    check_invalid_preserves(thread, context, TPipe_PythonContext_getAvailablePackages,
                            TPipe_PythonContext_setAvailablePackages,
                            "[\"numpy\",\"pandas\"]",
                            "PythonContext invalid JSON preserves availablePackages");

    check(TPipe_PythonContext_release(thread, context) == TPIPE_OK,
          "release PythonContext");
    check(TPipe_PythonContext_getCinit(thread, context) == TPIPE_ERR_INVALID_HANDLE,
          "released PythonContext is stale");
}

static void test_javascript_context(graal_isolatethread_t* thread) {
    tpipe_handle_t context = TPipe_JavaScriptContext_createWithCinit(thread, 1);
    check(context != 0, "create JavaScriptContext with cinit");
    if (context == 0) {
        return;
    }

    check(TPipe_JavaScriptContext_getCinit(thread, context) == 1,
          "JavaScriptContext cinit is preserved");
    check_field(thread, context, TPipe_JavaScriptContext_getAllowedModules,
                TPipe_JavaScriptContext_setAllowedModules, "[\"path\",\"fs\"]",
                "[\"path\",\"fs\"]", "JavaScriptContext allowedModules");
    check_field(thread, context, TPipe_JavaScriptContext_getNodePath,
                TPipe_JavaScriptContext_setNodePath, "\"/usr/bin/node\"", "\"/usr/bin/node\"",
                "JavaScriptContext nodePath");
    check_field(thread, context, TPipe_JavaScriptContext_getWorkingDirectory,
                TPipe_JavaScriptContext_setWorkingDirectory, "\"/tmp/javascript-context\"",
                "\"/tmp/javascript-context\"", "JavaScriptContext workingDirectory");
    check_field(thread, context, TPipe_JavaScriptContext_getEnvironmentVariables,
                TPipe_JavaScriptContext_setEnvironmentVariables, "{\"NODE_ENV\":\"test\"}",
                "{\"NODE_ENV\":\"test\"}", "JavaScriptContext environmentVariables");
    check_field(thread, context, TPipe_JavaScriptContext_getTimeoutMs,
                TPipe_JavaScriptContext_setTimeoutMs, "9876", "9876", "JavaScriptContext timeoutMs");
    check_field(thread, context, TPipe_JavaScriptContext_getPermissions,
                TPipe_JavaScriptContext_setPermissions, "[\"Execute\"]", "[\"Execute\"]",
                "JavaScriptContext permissions");
    check_invalid_preserves(thread, context, TPipe_JavaScriptContext_getAllowedModules,
                            TPipe_JavaScriptContext_setAllowedModules,
                            "[\"path\",\"fs\"]",
                            "JavaScriptContext invalid JSON preserves allowedModules");

    check(TPipe_JavaScriptContext_release(thread, context) == TPIPE_OK,
          "release JavaScriptContext");
    check(TPipe_JavaScriptContext_getCinit(thread, context) == TPIPE_ERR_INVALID_HANDLE,
          "released JavaScriptContext is stale");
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

    graal_tear_down_isolate(thread);
    return 1;
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) {
        return 1;
    }

    check(TPipe_init(thread, NULL) == TPIPE_OK, "initialize TPipe");
    test_kotlin_context(thread);
    test_python_context(thread);
    test_javascript_context(thread);
    int finalized = finish_runtime(thread);
    printf("PCP execution-context checks: %d passed, %d failed\n", checks - failures, failures);
    return finalized && failures == 0 ? 0 : 1;
}
