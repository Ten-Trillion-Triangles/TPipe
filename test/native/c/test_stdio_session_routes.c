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

static char* read_json(int (*route)(graal_isolatethread_t*, char*, int*),
                       graal_isolatethread_t* thread,
                       int* status_out) {
    int size = 0;
    int status = route(thread, NULL, &size);
    if (status != TPIPE_OK || size <= 0) {
        *status_out = status;
        return NULL;
    }
    char* value = (char*)calloc((size_t)size, sizeof(char));
    if (value == NULL) {
        *status_out = TPIPE_ERR_OUT_OF_MEMORY;
        return NULL;
    }
    status = route(thread, value, &size);
    if (status != TPIPE_OK) {
        free(value);
        value = NULL;
    }
    *status_out = status;
    return value;
}

static char* read_session_json(graal_isolatethread_t* thread, const char* session_id, int* status_out) {
    int size = 0;
    int status = TPipe_StdioSessionManager_getJson(thread, session_id, NULL, &size);
    if (status != TPIPE_OK || size <= 0) {
        *status_out = status;
        return NULL;
    }
    char* value = (char*)calloc((size_t)size, sizeof(char));
    if (value == NULL) {
        *status_out = TPIPE_ERR_OUT_OF_MEMORY;
        return NULL;
    }
    status = TPipe_StdioSessionManager_getJson(thread, session_id, value, &size);
    if (status != TPIPE_OK) {
        free(value);
        value = NULL;
    }
    *status_out = status;
    return value;
}

static int extract_session_id(const char* json, char* session_id, size_t capacity) {
    const char* key = strstr(json, "\"sessionId\"");
    if (key == NULL) {
        return 0;
    }
    const char* colon = strchr(key, ':');
    if (colon == NULL) {
        return 0;
    }
    const char* start = colon + 1;
    while (*start == ' ' || *start == '\t' || *start == '\r' || *start == '\n') {
        start += 1;
    }
    if (*start != '\"') {
        return 0;
    }
    start += 1;
    const char* end = strchr(start, '\"');
    if (end == NULL || end == start || (size_t)(end - start) + 1 > capacity) {
        return 0;
    }
    memcpy(session_id, start, (size_t)(end - start));
    session_id[end - start] = '\0';
    return 1;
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

    /* Creation is stateful; a null-buffer size query would create a second process. */
    char created_json[4096] = {0};
    int create_size = (int)sizeof(created_json);
    int status = TPipe_StdioSessionManager_createJson(
        thread, "cat", "[]", "abi-modern", "", created_json, &create_size);
    char session_id[128] = {0};
    check(status == TPIPE_OK, "create persistent stdio session");
    check(status == TPIPE_OK &&
              extract_session_id(created_json, session_id, sizeof(session_id)),
          "create persistent stdio session and decode session ID");

    if (session_id[0] != '\0') {
        int get_status = TPIPE_OK;
        char* session_json = read_session_json(thread, session_id, &get_status);
        check(get_status == TPIPE_OK && session_json != NULL &&
                  strstr(session_json, session_id) != NULL,
              "get active stdio session as JSON");
        free(session_json);

        int active_status = TPIPE_OK;
        char* active_json = read_json(
            TPipe_StdioSessionManager_listActiveJson, thread, &active_status);
        check(active_status == TPIPE_OK && active_json != NULL &&
                  strstr(active_json, session_id) != NULL,
              "list active stdio sessions as JSON");
        free(active_json);

        int active_ids_status = TPIPE_OK;
        char* active_ids_json = read_json(
            TPipe_StdioSessionManager_listActiveIdsJson, thread, &active_ids_status);
        check(active_ids_status == TPIPE_OK && active_ids_json != NULL &&
                  strstr(active_ids_json, session_id) != NULL,
              "list active stdio session IDs as JSON");
        free(active_ids_json);

        char response_json[4096] = {0};
        int response_size = (int)sizeof(response_json);
        int response_status = TPipe_StdioSessionManager_sendInputJson(
            thread, session_id, "abi-session-input", response_json, &response_size);
        check(response_status == TPIPE_OK &&
                  strstr(response_json, "abi-session-input") != NULL,
              "send input and receive persistent stdio response");

        char output[4096] = {0};
        int output_size = (int)sizeof(output);
        int output_status = TPipe_StdioSessionManager_readOutput(
            thread, session_id, 50L, output, &output_size);
        check(output_status == TPIPE_OK,
              "read persistent stdio output after response");

        check(TPipe_StdioSessionManager_close(thread, session_id) == 1,
              "close persistent stdio session");

        int closed_status = TPIPE_OK;
        char* closed_json = read_session_json(thread, session_id, &closed_status);
        check(closed_status == TPIPE_OK && closed_json != NULL &&
                  strcmp(closed_json, "null") == 0,
              "get closed stdio session as JSON null");
        free(closed_json);

        int closed_ids_status = TPIPE_OK;
        char* closed_ids_json = read_json(
            TPipe_StdioSessionManager_listActiveIdsJson, thread, &closed_ids_status);
        check(closed_ids_status == TPIPE_OK && closed_ids_json != NULL &&
                  strstr(closed_ids_json, session_id) == NULL,
              "closed stdio session is removed from active IDs");
        free(closed_ids_json);
    }

    int runtime_status = finish_runtime(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 && runtime_status ? 0 : 1;
}
