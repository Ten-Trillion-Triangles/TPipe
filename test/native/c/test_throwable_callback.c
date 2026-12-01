#include "graalvm_abi.h"

#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static int checks;
static int failures;
static int callback_calls;
static int callback_failures;
static int callback_saw_cause;
static int callback_cause_absent;
static int callback_saw_mmc;
static int trace_sink_calls;
static int trace_sink_error_calls;
static int trace_sink_failures;
static int trace_sink_saw_error_event;
static graal_isolatethread_t* callback_thread;
static tpipe_handle_t exception_probe_pipe;
static tpipe_handle_t exception_probe_content;
static tpipe_handle_t snapshot_probe_content;

static void release_cause_handle(tpipe_handle_t handle) {
    if (handle != 0 && TPipe_Throwable_release(callback_thread, handle) != TPIPE_OK) {
        callback_failures += 1;
    }
}

static void check(int condition, const char* description) {
    checks += 1;
    if (condition) {
        printf("PASS: %s\n", description);
    } else {
        printf("FAIL: %s\n", description);
        failures += 1;
    }
}

typedef int (*throwable_string_getter)(
    graal_isolatethread_t*, tpipe_handle_t, char*, int*);

static char* read_throwable_string(
    tpipe_handle_t handle,
    throwable_string_getter getter,
    int* status
) {
    int required = 0;
    *status = getter(callback_thread, handle, NULL, &required);
    if (*status != TPIPE_OK || required <= 0) return NULL;

    char* value = (char*)calloc((size_t)required, sizeof(char));
    if (value == NULL) {
        *status = TPIPE_ERR_OUT_OF_MEMORY;
        return NULL;
    }

    int capacity = required;
    *status = getter(callback_thread, handle, value, &capacity);
    if (*status != TPIPE_OK || capacity <= 0 || value[capacity - 1] != '\0') {
        free(value);
        return NULL;
    }
    return value;
}

static char* read_content_text(tpipe_handle_t handle, int* status) {
    int required = 0;
    *status = TPipe_Content_getText(callback_thread, handle, NULL, &required);
    if (*status != TPIPE_OK || required <= 0) return NULL;

    char* value = (char*)calloc((size_t)required, sizeof(char));
    if (value == NULL) {
        *status = TPIPE_ERR_OUT_OF_MEMORY;
        return NULL;
    }

    int capacity = required;
    *status = TPipe_Content_getText(callback_thread, handle, value, &capacity);
    if (*status != TPIPE_OK || capacity <= 0 || value[capacity - 1] != '\0') {
        free(value);
        return NULL;
    }
    return value;
}

static void trace_sink_callback(
    uint64_t user_data,
    tpipe_handle_t throwable_handle,
    const char* payload,
    size_t payload_len
) {
    trace_sink_calls += 1;
    if (user_data != UINT64_C(0x715) || payload == NULL || payload_len > 1000000) {
        trace_sink_failures += 1;
        return;
    }

    char* json = (char*)malloc(payload_len + 1);
    if (json == NULL) {
        trace_sink_failures += 1;
        return;
    }
    memcpy(json, payload, payload_len);
    json[payload_len] = '\0';
    if (strstr(json, "\"traceId\"") == NULL || strstr(json, "\"event\"") == NULL) {
        trace_sink_failures += 1;
    }

    if (throwable_handle != 0) {
        int class_status = 0;
        int message_status = 0;
        char* class_name = read_throwable_string(
            throwable_handle, TPipe_Throwable_getClassName, &class_status);
        char* message = read_throwable_string(
            throwable_handle, TPipe_Throwable_getMessage, &message_status);
        trace_sink_error_calls += 1;
        if (class_status != TPIPE_OK || class_name == NULL || class_name[0] == '\0' ||
            message_status != TPIPE_OK || message == NULL) {
            trace_sink_failures += 1;
        }
        if (strstr(json, "PIPE_FAILURE") != NULL || strstr(json, "API_CALL_FAILURE") != NULL) {
            trace_sink_saw_error_event = 1;
        }
        free(class_name);
        free(message);
    }
    free(json);
}

static void throwable_callback(
    uint64_t token,
    tpipe_handle_t mmc_handle,
    tpipe_handle_t throwable_handle
) {
    (void)token;
    callback_calls += 1;

    if (throwable_handle == 0) {
        callback_failures += 1;
        return;
    }

    if (mmc_handle == 0) {
        callback_failures += 1;
    } else {
        int size = 0;
        int status = TPipe_Content_getText(
            callback_thread, mmc_handle, NULL, &size);
        if (status != TPIPE_OK || size <= 0) {
            callback_failures += 1;
        } else {
            char* text = (char*)calloc((size_t)size, sizeof(char));
            if (text == NULL) {
                callback_failures += 1;
            } else {
                int capacity = size;
                status = TPipe_Content_getText(
                    callback_thread, mmc_handle, text, &capacity);
                if (status != TPIPE_OK || strstr(text, "native throwable fixture") == NULL) {
                    callback_failures += 1;
                } else {
                    callback_saw_mmc = 1;
                }
                free(text);
            }
        }
    }

    if (exception_probe_pipe == 0 || exception_probe_content == 0) {
        callback_failures += 1;
    } else {
        tpipe_handle_t retry_result = TPipe_PipeTimeoutManager_handleExceptionSignal(
            callback_thread,
            exception_probe_pipe,
            exception_probe_content,
            throwable_handle);
        int retry_count = TPipe_PipeTimeoutManager_getRetryCount(
            callback_thread, exception_probe_pipe);
        int terminated = retry_result == exception_probe_content
            ? TPipe_Content_shouldTerminate(callback_thread, retry_result)
            : TPIPE_ERR_INVALID_HANDLE;
        if (retry_result != exception_probe_content || retry_count != 1 || terminated != 1) {
            callback_failures += 1;
        } else {
            /* The no-snapshot retry path returns the original content alias.
             * Its returned handle must own an additional releasable ref. */
            if (TPipe_Content_release(callback_thread, retry_result) != TPIPE_OK ||
                TPipe_Content_shouldTerminate(callback_thread, exception_probe_content) != 1) {
                callback_failures += 1;
            }
        }

        if (snapshot_probe_content == 0 ||
            TPipe_PipeTimeoutManager_clearRetryCount(callback_thread, exception_probe_pipe) != TPIPE_OK) {
            callback_failures += 1;
        } else {
            tpipe_handle_t snapshot_result = TPipe_PipeTimeoutManager_handleExceptionSignal(
                callback_thread,
                exception_probe_pipe,
                snapshot_probe_content,
                throwable_handle);
            int snapshot_retry_count = TPipe_PipeTimeoutManager_getRetryCount(
                callback_thread, exception_probe_pipe);
            int repeats = TPipe_Content_IsRepeatPipe(callback_thread, snapshot_result);
            int snapshot_terminated = TPipe_Content_shouldTerminate(callback_thread, snapshot_result);
            int snapshot_text_status = 0;
            char* snapshot_text = snapshot_result == 0
                ? NULL
                : read_content_text(snapshot_result, &snapshot_text_status);
            if (snapshot_result == 0 || snapshot_result == snapshot_probe_content ||
                snapshot_retry_count != 1 || repeats != 1 || snapshot_terminated != 0 ||
                snapshot_text_status != TPIPE_OK || snapshot_text == NULL ||
                strcmp(snapshot_text, "saved snapshot") != 0) {
                callback_failures += 1;
            } else if (TPipe_Content_release(callback_thread, snapshot_result) != TPIPE_OK ||
                       TPipe_Content_IsRepeatPipe(callback_thread, snapshot_probe_content) != 0) {
                callback_failures += 1;
            }
            free(snapshot_text);
        }
    }

    int class_status = 0;
    int message_status = 0;
    int stack_status = 0;
    char* class_name = read_throwable_string(
        throwable_handle,
        TPipe_Throwable_getClassName,
        &class_status);
    char* message = read_throwable_string(
        throwable_handle,
        TPipe_Throwable_getMessage,
        &message_status);
    char* stack_json = read_throwable_string(
        throwable_handle,
        TPipe_Throwable_getStackTraceJson,
        &stack_status);

    if (class_status != TPIPE_OK || class_name == NULL || class_name[0] == '\0') {
        fprintf(stderr, "Throwable callback class mismatch: status=%d value=%s\n",
                class_status, class_name == NULL ? "<null>" : class_name);
        callback_failures += 1;
    }
    if (message_status != TPIPE_OK || message == NULL || message[0] == '\0') {
        fprintf(stderr, "Throwable callback message mismatch: status=%d value=%s\n",
                message_status, message == NULL ? "<null>" : message);
        callback_failures += 1;
    }
    if (stack_status != TPIPE_OK || stack_json == NULL || stack_json[0] != '[') {
        fprintf(stderr, "Throwable callback stack mismatch: status=%d value=%s\n",
                stack_status, stack_json == NULL ? "<null>" : stack_json);
        callback_failures += 1;
    }

    tpipe_handle_t cause = TPipe_Throwable_getCauseHandle(
        callback_thread, throwable_handle);
    tpipe_handle_t second_cause = TPipe_Throwable_getCauseHandle(
        callback_thread, throwable_handle);
    if (cause == 0 && second_cause == 0) {
        /* A Throwable is allowed to have no cause. */
        callback_cause_absent = 1;
    } else if (cause == 0 || second_cause == 0 || cause != second_cause) {
        callback_failures += 1;
        /* Every nonzero getter result owns one retained reference, including
         * a result obtained when the repeated getter contract is violated. */
        release_cause_handle(cause);
        if (second_cause != cause) release_cause_handle(second_cause);
    } else {
        int cause_status = 0;
        char* cause_class = read_throwable_string(
            cause, TPipe_Throwable_getClassName, &cause_status);
        if (cause_status != TPIPE_OK || cause_class == NULL || cause_class[0] == '\0') {
            callback_failures += 1;
        } else {
            callback_saw_cause = 1;
        }
        free(cause_class);

        /* findOrAllocateRetained returns the same raw handle with a second
         * ownership reference; both callback-side aliases must be released. */
        release_cause_handle(cause);
        release_cause_handle(second_cause);
    }

    free(class_name);
    free(message);
    free(stack_json);
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) return 1;
    callback_thread = thread;

    check(TPipe_init(thread, NULL) == TPIPE_OK, "initialize TPipe");
    check(TPipe_PipeTracer_enable(thread) == TPIPE_OK, "enable tracing for Throwable parity test");
    check(TPipe_PipeTracer_startTrace(thread, "throwable-native-trace") == TPIPE_OK,
          "start native trace history");

    exception_probe_pipe = TPipe_Pipe_create(thread);
    exception_probe_content = TPipe_Content_create(thread);
    snapshot_probe_content = TPipe_Content_create(thread);
    check(exception_probe_pipe != 0, "create exception-retry probe pipe");
    check(exception_probe_content != 0, "create exception-retry probe content");
    check(snapshot_probe_content != 0, "create snapshot exception-retry probe content");
    if (exception_probe_pipe != 0) {
        check(TPipe_Pipe_setTimeoutStrategyOrdinal(thread, exception_probe_pipe, 1) == TPIPE_OK,
              "configure exception probe to retry transport errors");
        check(TPipe_Pipe_setMaxRetryAttempts(thread, exception_probe_pipe, 1) == TPIPE_OK,
              "bound exception probe retries");
    }
    if (snapshot_probe_content != 0) {
        check(TPipe_Content_setText(thread, snapshot_probe_content, "saved snapshot") == TPIPE_OK,
              "set exception probe snapshot source");
        check(TPipe_Content_saveSnapshot(thread, snapshot_probe_content) == TPIPE_OK,
              "save exception probe content snapshot");
        check(TPipe_Content_setText(thread, snapshot_probe_content, "mutated after snapshot") == TPIPE_OK,
              "mutate exception probe content after snapshot");
    }

    tpipe_callback_token_t trace_sink_token = TPipe_RegisterLambda(
        thread,
        TPIPE_CALLBACK_KIND_THROWABLE_STRING_VOID,
        (void (*)(void))trace_sink_callback,
        (void*)(uintptr_t)0x715);
    check(trace_sink_token != 0, "register TraceSink Throwable-aware callback");
    if (trace_sink_token != 0) {
        check(TPipe_PipeTracer_registerSink(thread, "throwable-native-trace-sink", trace_sink_token) == TPIPE_OK,
              "register native TraceSink observer");
    }

    tpipe_handle_t pipe = TPipe_OpenRouterPipe_create(thread);
    check(pipe != 0, "create OpenRouterPipe");
    if (pipe != 0) {
        check(TPipe_OpenRouterPipe_setAPIKey(thread, pipe, "abi-test-key") == TPIPE_OK,
              "set provider API key");
        check(TPipe_OpenRouterPipe_setBaseUrl(thread, pipe, "http://127.0.0.1:0") == TPIPE_OK,
              "set deterministic port-zero failure endpoint");
        check(TPipe_Pipe_setModel(thread, pipe, "abi-test-model") == TPIPE_OK,
              "set provider model");
        check(TPipe_Pipe_setUserPrompt(thread, pipe, "native throwable fixture") == TPIPE_OK,
              "set non-empty provider prompt");
        check(TPipe_Pipe_enableTracing(thread, pipe, NULL) == TPIPE_OK,
              "enable tracing on failing provider pipe");
        check(TPipe_Pipe_addTraceId(thread, pipe, "throwable-native-trace") == TPIPE_OK,
              "route pipe events to the native trace sink");

        tpipe_callback_token_t token = TPipe_RegisterLambda(
            thread,
            TPIPE_CALLBACK_KIND_THROWABLE_MMC_VOID,
            (void (*)(void))throwable_callback,
            NULL);
        check(token != 0, "register Throwable/MMC callback");
        if (token != 0) {
            check(TPipe_Pipe_setExceptionFunctionThrowableCallback(thread, pipe, token) == TPIPE_OK,
                  "bind Throwable/MMC callback");
        }

        check(TPipe_Pipe_init(thread, pipe) == TPIPE_OK,
              "initialize OpenRouterPipe through base Pipe entrypoint");
        int execute_status = TPipe_OpenRouterPipe_execute(thread, pipe);
        check(execute_status == TPIPE_OK,
              "handled provider failure returns through Pipe execution normally");
        check(callback_calls == 1, "Throwable callback fired exactly once");
        check(callback_failures == 0, "Throwable callback handles preserve behavior");
        check(callback_saw_mmc == 1, "callback received readable temporary MMC handle");
        check(callback_saw_cause == 1 || callback_cause_absent == 1,
              "callback preserves optional retained cause behavior");
        check(trace_sink_calls > 0, "native TraceSink receives pipe events");
        check(trace_sink_error_calls > 0,
              "native TraceSink receives the event Throwable as a temporary handle");
        check(trace_sink_failures == 0 && trace_sink_saw_error_event == 1,
              "native TraceSink preserves and exposes the failing event");

        if (token != 0) {
            check(TPipe_Pipe_clearExceptionFunctionThrowableCallback(thread, pipe) == TPIPE_OK,
                  "clear Throwable/MMC callback");
            check(TPipe_ReleaseLambda(thread, token) == 1,
                  "release Throwable/MMC callback token");
        }
        check(TPipe_Pipe_abort(thread, pipe) == TPIPE_OK,
              "abort provider and close its active HTTP client");
        check(TPipe_Pipe_removeTraceId(thread, pipe, "throwable-native-trace") == TPIPE_OK,
              "remove native trace route");
        check(TPipe_OpenRouterPipe_release(thread, pipe) == TPIPE_OK,
              "release OpenRouterPipe");
    }

    if (trace_sink_token != 0) {
        check(TPipe_PipeTracer_removeSink(thread, "throwable-native-trace-sink") == TPIPE_OK,
              "remove native TraceSink before callback unregister");
        check(TPipe_UnregisterLambda(thread, trace_sink_token) == TPIPE_OK,
              "unregister native TraceSink callback");
    }

    if (exception_probe_pipe != 0) {
        check(TPipe_PipeTimeoutManager_clearRetryCount(thread, exception_probe_pipe) == TPIPE_OK,
              "clear exception-probe retry state");
        check(TPipe_Pipe_release(thread, exception_probe_pipe) == TPIPE_OK,
              "release exception-retry probe pipe");
    }
    if (exception_probe_content != 0) {
        check(TPipe_Content_release(thread, exception_probe_content) == TPIPE_OK,
              "release exception-retry probe content");
    }
    if (snapshot_probe_content != 0) {
        check(TPipe_Content_release(thread, snapshot_probe_content) == TPIPE_OK,
              "release snapshot exception-retry probe content");
    }

    check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
    check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    graal_tear_down_isolate(thread);

    printf("Throwable callback checks: %d passed, %d failed\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
