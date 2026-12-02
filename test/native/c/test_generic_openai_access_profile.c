#define _POSIX_C_SOURCE 200809L

#include "graalvm_abi.h"

#include <arpa/inet.h>
#include <errno.h>
#include <poll.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <unistd.h>

enum { REQUEST_COUNT = 4, REQUEST_BUFFER_SIZE = 16384 };

static const uint64_t callback_user_data = UINT64_C(0x545049504543414c);
static atomic_int header_callback_count;
static atomic_int recovery_callback_count;
static atomic_int callback_input_valid;
static int check_count;

typedef struct {
    int listener;
    int failed;
    char authorization[REQUEST_COUNT][256];
} mock_server_t;

static int check(int condition, const char* description)
{
    ++check_count;
    if (condition) {
        printf("PASS: %s\n", description);
        return 0;
    }
    printf("FAIL: %s\n", description);
    return 1;
}

static char* copy_bytes(const char* value, size_t length)
{
    char* result = (char*) malloc(length + 1);
    if (result == NULL) return NULL;
    memcpy(result, value, length);
    result[length] = '\0';
    return result;
}

static const char* c_headers_callback(uint64_t user_data, const char* input, size_t input_length)
{
    atomic_fetch_add(&header_callback_count, 1);
    char* request = copy_bytes(input, input_length);
    if (request == NULL) return NULL;
    if (user_data == callback_user_data &&
        strstr(request, "\"method\":\"POST\"") != NULL &&
        strstr(request, "\"url\":\"http://127.0.0.1:") != NULL &&
        strstr(request, "\"body\":") != NULL) {
        atomic_store(&callback_input_valid, 1);
    }
    free(request);
    const char* headers = "{\"Authorization\":\"Bearer c-callback\",\"X-TPipe-Profile\":\"native\"}";
    return copy_bytes(headers, strlen(headers));
}

static int32_t c_recovery_callback(uint64_t user_data, const char* input, size_t input_length)
{
    atomic_fetch_add(&recovery_callback_count, 1);
    char* headers = copy_bytes(input, input_length);
    if (headers == NULL) return 0;
    const int valid = user_data == callback_user_data &&
        strstr(headers, "\"Authorization\":\"Bearer c-callback\"") != NULL;
    free(headers);
    if (!valid) return 0;
    return 1;
}

static int send_all(int socket_fd, const char* bytes, size_t length)
{
    size_t sent = 0;
    while (sent < length) {
        const ssize_t count = send(socket_fd, bytes + sent, length - sent, 0);
        if (count < 0 && errno == EINTR) continue;
        if (count <= 0) return -1;
        sent += (size_t) count;
    }
    return 0;
}

static int receive_request(int socket_fd, char* buffer, size_t capacity)
{
    size_t used = 0;
    size_t body_end = 0;
    size_t content_length = 0;
    while (used + 1 < capacity) {
        const ssize_t count = recv(socket_fd, buffer + used, capacity - used - 1, 0);
        if (count < 0 && errno == EINTR) continue;
        if (count <= 0) return -1;
        used += (size_t) count;
        buffer[used] = '\0';
        char* marker = strstr(buffer, "\r\n\r\n");
        if (marker != NULL && body_end == 0) {
            body_end = (size_t) (marker - buffer) + 4;
            const char* header = strstr(buffer, "Content-Length:");
            if (header != NULL && header < marker) content_length = (size_t) strtoul(header + 15, NULL, 10);
        }
        if (body_end != 0 && used >= body_end + content_length) return (int) used;
    }
    return -1;
}

static char* find_ascii_case_insensitive(char* value, const char* needle)
{
    const size_t needle_length = strlen(needle);
    for (char* cursor = value; *cursor != '\0'; ++cursor) {
        size_t index = 0;
        while (index < needle_length && cursor[index] != '\0') {
            char actual = cursor[index];
            char expected = needle[index];
            if (actual >= 'A' && actual <= 'Z') actual = (char) (actual - 'A' + 'a');
            if (expected >= 'A' && expected <= 'Z') expected = (char) (expected - 'A' + 'a');
            if (actual != expected) break;
            ++index;
        }
        if (index == needle_length) return cursor;
    }
    return NULL;
}

static void record_authorization(char* request, char* destination, size_t capacity)
{
    char* line = find_ascii_case_insensitive(request, "Authorization:");
    if (line == NULL) return;
    line += strlen("Authorization:");
    while (*line == ' ' || *line == '\t') ++line;
    char* end = strstr(line, "\r\n");
    if (end == NULL) return;
    size_t length = (size_t) (end - line);
    if (length >= capacity) length = capacity - 1;
    memcpy(destination, line, length);
    destination[length] = '\0';
}

static void* serve_requests(void* state_pointer)
{
    mock_server_t* state = (mock_server_t*) state_pointer;
    static const char unauthorized_body[] =
        "{\"error\":{\"message\":\"expired\",\"type\":\"invalid_request_error\",\"code\":\"invalid_api_key\"}}";
    static const char success_body[] =
        "{\"id\":\"native-profile-test\",\"object\":\"chat.completion\",\"created\":0,\"model\":\"test\",\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\"ok\"},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}";

    for (int index = 0; index < REQUEST_COUNT; ++index) {
        struct pollfd ready = { .fd = state->listener, .events = POLLIN, .revents = 0 };
        if (poll(&ready, 1, 15000) <= 0) {
            state->failed = 1;
            return NULL;
        }
        int client = accept(state->listener, NULL, NULL);
        if (client < 0) {
            state->failed = 1;
            return NULL;
        }
        struct timeval receive_timeout = { .tv_sec = 2, .tv_usec = 0 };
        setsockopt(client, SOL_SOCKET, SO_RCVTIMEO, &receive_timeout, sizeof(receive_timeout));
        char request[REQUEST_BUFFER_SIZE];
        if (receive_request(client, request, sizeof(request)) < 0) {
            state->failed = 1;
            close(client);
            return NULL;
        }
        record_authorization(request, state->authorization[index], sizeof(state->authorization[index]));

        const int unauthorized = index == 0;
        const char* body = unauthorized ? unauthorized_body : success_body;
        const char* reason = unauthorized ? "Unauthorized" : "OK";
        char response_header[256];
        const int header_length = snprintf(
            response_header,
            sizeof(response_header),
            "HTTP/1.1 %d %s\r\nContent-Type: application/json\r\nConnection: close\r\nContent-Length: %zu\r\n\r\n",
            unauthorized ? 401 : 200,
            reason,
            strlen(body));
        if (header_length < 0 || (size_t) header_length >= sizeof(response_header) ||
            send_all(client, response_header, (size_t) header_length) != 0 ||
            send_all(client, body, strlen(body)) != 0) {
            state->failed = 1;
        }
        close(client);
        if (state->failed) return NULL;
    }
    return NULL;
}

static int make_server(mock_server_t* state, int* port_out)
{
    state->listener = socket(AF_INET, SOCK_STREAM, 0);
    if (state->listener < 0) return -1;
    int reuse = 1;
    setsockopt(state->listener, SOL_SOCKET, SO_REUSEADDR, &reuse, sizeof(reuse));

    struct sockaddr_in address;
    memset(&address, 0, sizeof(address));
    address.sin_family = AF_INET;
    address.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    address.sin_port = 0;
    if (bind(state->listener, (struct sockaddr*) &address, sizeof(address)) != 0 ||
        listen(state->listener, REQUEST_COUNT) != 0) {
        close(state->listener);
        state->listener = -1;
        return -1;
    }
    socklen_t address_length = sizeof(address);
    if (getsockname(state->listener, (struct sockaddr*) &address, &address_length) != 0) {
        close(state->listener);
        state->listener = -1;
        return -1;
    }
    *port_out = ntohs(address.sin_port);
    return 0;
}

static int run_pipe(graal_isolatethread_t* thread, const char* base_url, const char* profile_json, int retain_alias)
{
    tpipe_handle_t pipe = TPipe_GenericOpenAIPipe_create(thread);
    if (pipe == 0) return -1;
    int status = TPipe_GenericOpenAIPipe_setBaseUrlDirect(thread, pipe, base_url);
    if (status == TPIPE_OK) status = TPipe_GenericOpenAIPipe_setStreamingTimeouts(thread, pipe, 30000, 120000);
    if (status == TPIPE_OK && TPipe_GenericOpenAIPipe_setStreamingTimeouts(thread, pipe, 0, 120000) != -5) {
        status = -201;
    }
    if (status == TPIPE_OK) status = TPipe_Pipe_setUserPrompt(thread, pipe, "native profile callback probe");
    if (status == TPIPE_OK) status = TPipe_GenericOpenAIPipe_setAccessProfileJson(thread, pipe, profile_json, 1);
    if (status == TPIPE_OK && TPipe_GenericOpenAIPipe_setAccessProfileJson(thread, pipe, "{", 1) != -5) {
        status = -202;
    }
    if (status == TPIPE_OK) status = TPipe_Pipe_init(thread, pipe);
    if (status == TPIPE_OK && retain_alias) {
        tpipe_handle_t alias = TPipe_Util_deepCopyHandle(thread, pipe);
        if (alias == 0 || alias != pipe) {
            status = -203;
        } else {
            /* `deepCopy()` returns the same non-data Pipe object. Releasing the
             * original ownership must not close resources while the alias lives. */
            status = TPipe_GenericOpenAIPipe_release(thread, pipe);
            if (status == TPIPE_OK) pipe = alias;
        }
    }
    if (status == TPIPE_OK) status = TPipe_GenericOpenAIPipe_execute(thread, pipe);
    if (status == TPIPE_OK && TPipe_Pipe_hasError(thread, pipe) != 0) {
        char error_message[1024] = {0};
        int error_message_size = (int) sizeof(error_message);
        if (TPipe_Pipe_getErrorMessage(thread, pipe, error_message, &error_message_size) == TPIPE_OK) {
            fprintf(stderr, "GenericOpenAI Pipe recorded execution error: %s\n", error_message);
        } else {
            fprintf(stderr, "GenericOpenAI Pipe recorded execution error (message unavailable)\n");
        }
        status = -200;
    }
    if (status == TPIPE_OK && retain_alias) {
        status = TPipe_GenericOpenAIPipe_execute(thread, pipe);
        if (status == TPIPE_OK && TPipe_Pipe_hasError(thread, pipe) != 0) status = -204;
    }
    char api_key[64] = {0};
    int api_key_size = sizeof(api_key);
    if (status == TPIPE_OK) {
        status = TPipe_GenericOpenAIPipe_getAPIKey(thread, pipe, api_key, &api_key_size);
        if (status == TPIPE_OK && api_key[0] != '\0') status = -1;
    }
    if (status != TPIPE_OK) {
        printf("pipe status=%d lastError=%s\n", status, TPipe_getLastError(thread));
    }
    int release_status = TPipe_GenericOpenAIPipe_release(thread, pipe);
    if (status != TPIPE_OK) return status;
    return release_status;
}

int main(void)
{
    int failures = 0;
    graal_isolatethread_t* thread = NULL;
    tpipe_handle_t shutdown_pipe = 0;
    mock_server_t server;
    memset(&server, 0, sizeof(server));
    server.listener = -1;
    int port = 0;

    failures += check(graal_create_isolate(NULL, NULL, &thread) == 0 && thread != NULL, "create Graal isolate");
    if (thread == NULL) return 1;
    const int initialized = TPipe_init(thread, NULL) == TPIPE_OK;
    failures += check(initialized, "initialize TPipe");
    if (!initialized) goto cleanup;
    const int server_ready = make_server(&server, &port) == 0;
    failures += check(server_ready, "start loopback HTTP server");
    if (!server_ready) goto cleanup;

    pthread_t server_thread;
    if (pthread_create(&server_thread, NULL, serve_requests, &server) != 0) {
        failures += check(0, "start mock server thread");
        goto cleanup;
    }

    const tpipe_callback_token_t headers_token = TPipe_RegisterLambda(
        thread, 11, (void (*)(void)) c_headers_callback, (void*) (uintptr_t) callback_user_data);
    const tpipe_callback_token_t recovery_token = TPipe_RegisterLambda(
        thread, 8, (void (*)(void)) c_recovery_callback, (void*) (uintptr_t) callback_user_data);
    failures += check(headers_token != 0 && recovery_token != 0, "register C access-profile callbacks");

    char base_url[128];
    snprintf(base_url, sizeof(base_url), "http://127.0.0.1:%d", port);
    char callback_profile[256];
    snprintf(callback_profile, sizeof(callback_profile),
             "{\"headersCallbackToken\":%llu,\"recoveryCallbackToken\":%llu}",
             (unsigned long long) headers_token, (unsigned long long) recovery_token);
    failures += check(run_pipe(thread, base_url, callback_profile, 1) == TPIPE_OK,
                      "C callbacks and repeated execution survive releasing a deepCopy alias owner");
    failures += check(atomic_load(&header_callback_count) == 3, "header callback fires once per HTTP attempt");
    failures += check(atomic_load(&recovery_callback_count) == 1, "unauthorized recovery callback fires once");
    failures += check(atomic_load(&callback_input_valid) == 1, "C header callback receives method, URL, and body JSON");

    failures += check(TPipe_GenericOpenAIEnv_setApiKey(thread, "c-environment") == TPIPE_OK,
                      "configure GenericOpenAI environment key through C ABI");
    failures += check(run_pipe(thread, base_url, "{}", 0) == TPIPE_OK,
                      "C profile falls back to GenericOpenAI environment key");
    failures += check(TPipe_GenericOpenAIEnv_setApiKey(thread, "") == TPIPE_OK,
                      "clear GenericOpenAI environment key through C ABI");

    pthread_join(server_thread, NULL);
    failures += check(!server.failed, "mock server receives all four requests");
    failures += check(strcmp(server.authorization[0], "Bearer c-callback") == 0 &&
                      strcmp(server.authorization[1], "Bearer c-callback") == 0 &&
                      strcmp(server.authorization[2], "Bearer c-callback") == 0,
                      "retry and retained-alias requests use C-provided Authorization header");
    failures += check(strcmp(server.authorization[3], "Bearer c-environment") == 0,
                      "profile-only pipe uses the configured environment key without mutating its explicit key");

    if (headers_token != 0) {
        failures += check(TPipe_ReleaseLambda(thread, headers_token) == 1, "release C header callback");
    }
    if (recovery_token != 0) {
        failures += check(TPipe_ReleaseLambda(thread, recovery_token) == 1, "release C recovery callback");
    }

    shutdown_pipe = TPipe_GenericOpenAIPipe_create(thread);
    int shutdown_pipe_status = shutdown_pipe == 0 ? -1 :
        TPipe_GenericOpenAIPipe_setBaseUrlDirect(thread, shutdown_pipe, base_url);
    if (shutdown_pipe_status == TPIPE_OK) {
        shutdown_pipe_status = TPipe_GenericOpenAIPipe_setApiKeyDirect(thread, shutdown_pipe, "shutdown-owned-key");
    }
    if (shutdown_pipe_status == TPIPE_OK) {
        shutdown_pipe_status = TPipe_Pipe_init(thread, shutdown_pipe);
    }
    failures += check(shutdown_pipe_status == TPIPE_OK,
                      "initialize an unreleased GenericOpenAI pipe for shutdown cleanup");

cleanup:
    if (server.listener >= 0) close(server.listener);
    if (TPipe_isInitialized(thread)) {
        failures += check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
        if (shutdown_pipe != 0) {
            failures += check(TPipe_GenericOpenAIPipe_release(thread, shutdown_pipe) == -2,
                              "shutdown invalidates the unreleased provider handle");
        }
    }
    failures += check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    const int teardown_status = graal_detach_all_threads_and_tear_down_isolate(thread);
    failures += check(teardown_status == 0, "detach native worker threads and tear down isolate");
    printf("Pass: %d Fail: %d\n", check_count - failures, failures);
    return failures == 0 ? 0 : 1;
}
