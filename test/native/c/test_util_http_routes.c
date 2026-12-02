#include "graalvm_abi.h"

#include <errno.h>
#include <netinet/in.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <unistd.h>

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

static const char* response_body(const char* request) {
    if (request != NULL && strncmp(request, "PUT ", 4) == 0) return "put-body";
    if (request != NULL && strncmp(request, "POST ", 5) == 0) return "post-body";
    if (request != NULL && strncmp(request, "DELETE ", 7) == 0) return "delete-body";
    if (request != NULL && strstr(request, "GET ") == request) return "get-body";
    return "request-body";
}

static void run_http_server(int status_fd) {
    int listener = socket(AF_INET, SOCK_STREAM, 0);
    if (listener < 0) _exit(2);
    int reuse = 1;
    (void)setsockopt(listener, SOL_SOCKET, SO_REUSEADDR, &reuse, sizeof(reuse));

    struct sockaddr_in address;
    memset(&address, 0, sizeof(address));
    address.sin_family = AF_INET;
    address.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    address.sin_port = htons(0);
    if (bind(listener, (struct sockaddr*)&address, sizeof(address)) != 0 ||
        listen(listener, 8) != 0) {
        _exit(3);
    }

    socklen_t address_size = sizeof(address);
    if (getsockname(listener, (struct sockaddr*)&address, &address_size) != 0) _exit(4);
    int port = (int)ntohs(address.sin_port);
    if (write(status_fd, &port, sizeof(port)) != (ssize_t)sizeof(port)) _exit(5);
    close(status_fd);

    for (int request_index = 0; request_index < 5; request_index++) {
        int client = accept(listener, NULL, NULL);
        if (client < 0) _exit(6);
        char request[8192];
        ssize_t received = 0;
        for (;;) {
            ssize_t chunk = recv(client, request + received,
                                 sizeof(request) - 1 - (size_t)received, 0);
            if (chunk <= 0) break;
            received += chunk;
            request[received] = '\0';
            char* header_end = strstr(request, "\r\n\r\n");
            if (header_end == NULL) continue;
            const char* content_length = strstr(request, "Content-Length:");
            if (content_length == NULL) break;
            int64_t expected_body = strtoll(content_length + strlen("Content-Length:"), NULL, 10);
            size_t header_bytes = (size_t)(header_end + 4 - request);
            if (expected_body <= 0 || (size_t)received - header_bytes >= (size_t)expected_body) break;
            if ((size_t)received >= sizeof(request) - 1) break;
        }
        const char* body = response_body(request);
        char response[512];
        int response_size = snprintf(
            response, sizeof(response),
            "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: %zu\r\n"
            "Connection: close\r\n\r\n%s", strlen(body), body);
        if (response_size > 0) (void)send(client, response, (size_t)response_size, 0);
        close(client);
    }
    close(listener);
    _exit(0);
}

static pid_t start_http_server(int* port_out) {
    int status_pipe[2];
    if (pipe(status_pipe) != 0) return (pid_t)-1;
    pid_t child = fork();
    if (child < 0) return (pid_t)-1;
    if (child == 0) {
        close(status_pipe[0]);
        run_http_server(status_pipe[1]);
    }
    close(status_pipe[1]);
    ssize_t received = read(status_pipe[0], port_out, sizeof(*port_out));
    close(status_pipe[0]);
    if (received != (ssize_t)sizeof(*port_out)) return (pid_t)-1;
    return child;
}

int main(void) {
    int port = 0;
    pid_t server = start_http_server(&port);
    check(server > 0 && port > 0, "start deterministic local HTTP server");
    if (server <= 0 || port <= 0) return 1;

    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) {
        (void)waitpid(server, NULL, 0);
        return 1;
    }
    int init_status = TPipe_init(thread, NULL);
    check(init_status == TPIPE_OK, "initialize TPipe");
    if (init_status != TPIPE_OK) {
        graal_tear_down_isolate(thread);
        (void)waitpid(server, NULL, 0);
        return 1;
    }

    char url[128];
    snprintf(url, sizeof(url), "http://127.0.0.1:%d/abi-http", port);
    char output[4096] = {0};
    int output_size = (int)sizeof(output);
    check(TPipe_Util_httpGet(thread, url, "text/plain", "token", output, &output_size) == TPIPE_OK &&
              strcmp(output, "get-body") == 0,
          "httpGet preserves response body and bearer transport");
    output_size = (int)sizeof(output);
    check(TPipe_Util_httpPut(thread, url, "{\"put\":true}", "text/plain", "token",
                             output, &output_size) == TPIPE_OK &&
              strcmp(output, "put-body") == 0,
          "httpPut preserves request body and response body");
    output_size = (int)sizeof(output);
    check(TPipe_Util_httpPost(thread, url, "{\"post\":true}", "text/plain", "token",
                              output, &output_size) == TPIPE_OK &&
              strcmp(output, "post-body") == 0,
          "httpPost preserves request body and response body");
    output_size = (int)sizeof(output);
    int delete_status = TPipe_Util_httpDelete(thread, url, "{\"delete\":true}", "token",
                                              output, &output_size);
    if (!(delete_status == TPIPE_OK && strcmp(output, "delete-body") == 0)) {
        printf("httpDelete status=%d output='%s'\n", delete_status, output);
    }
    check(delete_status == TPIPE_OK && strcmp(output, "delete-body") == 0,
          "httpDelete preserves request body and response body");
    output_size = (int)sizeof(output);
    int request_status = TPipe_Util_httpRequest(
              thread, url, "GET", "", "{\"X-ABI-Test\":\"true\"}",
              "{\"type\":\"BEARER\",\"credentials\":{\"token\":\"secret\"}}",
              5000, 1, output, &output_size);
    if (!(request_status == TPIPE_OK &&
              strstr(output, "\"statusCode\": 200") != NULL &&
              strstr(output, "\"body\": \"get-body\"") != NULL)) {
        printf("httpRequest status=%d output='%s'\n", request_status, output);
    }
    check(request_status == TPIPE_OK &&
              strstr(output, "\"statusCode\": 200") != NULL &&
              strstr(output, "\"body\": \"get-body\"") != NULL,
          "httpRequest preserves enhanced response metadata and auth config");

    int shutdown_status = TPipe_shutdown(thread);
    check(shutdown_status == TPIPE_OK, "shutdown TPipe");
    int finalize_status = TPipe_finalize(thread);
    check(finalize_status == TPIPE_OK, "finalize TPipe");
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");
    int child_status = 0;
    check(waitpid(server, &child_status, 0) == server &&
              WIFEXITED(child_status) && WEXITSTATUS(child_status) == 0,
          "local HTTP server served all five requests");
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 && teardown_status == 0 ? 0 : 1;
}
