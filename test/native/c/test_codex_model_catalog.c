#define _POSIX_C_SOURCE 200809L

#include "graalvm_abi.h"

#include <arpa/inet.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

#define CATALOG_REQUESTS 2

typedef int (*catalog_json_getter)(graal_isolatethread_t*, tpipe_handle_t, char*, int*);

typedef struct {
    int listener;
    int failed;
    int requests;
} mock_server_t;

static int checks;
static int failures;

static const char catalog_body[] =
    "{\"models\":["
    "{\"slug\":\"zeta\",\"display_name\":\"Zeta\",\"priority\":5,"
    "\"default_reasoning_effort\":\"high\",\"supported_reasoning_efforts\":[\"high\",\"low\"],"
    "\"context_window\":1000,\"max_context_window\":2000,"
    "\"effective_context_window_percent\":85.5,\"input_modalities\":[\"text\",\"image\"],"
    "\"supports_verbosity\":true,\"service_tiers\":[{\"id\":\"plus\",\"name\":\"Plus\","
    "\"description\":\"Premium\"}],\"default_service_tier\":\"plus\"},"
    "{\"slug\":\"alpha\",\"display_name\":\"Alpha\",\"visibility\":\"list\",\"priority\":1,"
    "\"default_reasoning_level\":\"medium\",\"supported_reasoning_levels\":[{\"effort\":\"low\"},"
    "{\"level\":\"high\"}],\"context_window\":200000,\"supports_verbosity\":false,"
    "\"service_tiers\":[{\"name\":\"basic\"}]}]}";

static void check(int condition, const char* label) {
    ++checks;
    if (!condition) {
        ++failures;
        fprintf(stderr, "FAIL: %s\n", label);
    }
}

static int send_all(int socket_fd, const char* bytes, size_t length) {
    size_t sent = 0;
    while (sent < length) {
        ssize_t result = send(socket_fd, bytes + sent, length - sent, 0);
        if (result <= 0) return -1;
        sent += (size_t) result;
    }
    return 0;
}

static void* serve_catalog(void* raw_state) {
    mock_server_t* state = (mock_server_t*) raw_state;
    for (int request_index = 0; request_index < CATALOG_REQUESTS; ++request_index) {
        int client = accept(state->listener, NULL, NULL);
        if (client < 0) {
            state->failed = 1;
            return NULL;
        }
        char request[4096] = {0};
        size_t used = 0;
        while (used + 1 < sizeof(request) && strstr(request, "\r\n\r\n") == NULL) {
            ssize_t count = recv(client, request + used, sizeof(request) - used - 1, 0);
            if (count <= 0) break;
            used += (size_t) count;
            request[used] = '\0';
        }
        if (strstr(request, "GET /models?client_version=c-abi-test HTTP/") == NULL ||
            strstr(request, "Authorization: Bearer offline-access") == NULL ||
            strstr(request, "ChatGPT-Account-ID: offline-account") == NULL ||
            strstr(request, "X-OpenAI-Fedramp: true") == NULL) {
            state->failed = 1;
        }
        char headers[512];
        int header_length = snprintf(
            headers, sizeof(headers),
            "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nETag: \"catalog-c-1\"\r\n"
            "Connection: close\r\nContent-Length: %zu\r\n\r\n",
            strlen(catalog_body));
        if (header_length < 0 || (size_t) header_length >= sizeof(headers) ||
            send_all(client, headers, (size_t) header_length) != 0 ||
            send_all(client, catalog_body, strlen(catalog_body)) != 0) {
            state->failed = 1;
        }
        close(client);
        if (state->failed) return NULL;
        ++state->requests;
    }
    return NULL;
}

static int start_server(mock_server_t* state, int* port_out) {
    state->listener = socket(AF_INET, SOCK_STREAM, 0);
    if (state->listener < 0) return -1;
    int reuse = 1;
    (void) setsockopt(state->listener, SOL_SOCKET, SO_REUSEADDR, &reuse, sizeof(reuse));
    struct sockaddr_in address;
    memset(&address, 0, sizeof(address));
    address.sin_family = AF_INET;
    address.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    address.sin_port = 0;
    if (bind(state->listener, (struct sockaddr*) &address, sizeof(address)) != 0 ||
        listen(state->listener, CATALOG_REQUESTS) != 0) {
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

static char* read_catalog_json(
    graal_isolatethread_t* thread,
    tpipe_handle_t handle,
    catalog_json_getter getter,
    const char* label) {
    int size = 0;
    int status = getter(thread, handle, NULL, &size);
    check(status == TPIPE_OK && size > 0, label);
    if (status != TPIPE_OK || size <= 0) return NULL;
    char* result = (char*) calloc((size_t) size, 1);
    check(result != NULL, "allocate Codex catalog JSON buffer");
    if (result == NULL) return NULL;
    int capacity = size;
    status = getter(thread, handle, result, &capacity);
    check(status == TPIPE_OK, "read Codex catalog JSON after size query");
    if (status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

static void test_catalog(graal_isolatethread_t* thread) {
    char directory_template[] = "/tmp/tpipe-codex-model-catalog-XXXXXX";
    char* directory = mkdtemp(directory_template);
    check(directory != NULL, "create isolated Codex catalog directory");
    if (directory == NULL) return;

    char credential_path[512] = {0};
    char cli_path[512] = {0};
    (void) snprintf(credential_path, sizeof(credential_path), "%s/tpipe-auth.json", directory);
    (void) snprintf(cli_path, sizeof(cli_path), "%s/cli-auth.json", directory);

    tpipe_handle_t config = TPipe_CodexConfig_create(thread, "gpt-5-codex");
    tpipe_handle_t store = 0;
    tpipe_handle_t credentials = 0;
    tpipe_handle_t manager = 0;
    tpipe_handle_t default_catalog = 0;
    tpipe_handle_t catalog = 0;
    mock_server_t server = {.listener = -1};
    pthread_t server_thread;
    int server_started = 0;
    if (config == 0) {
        check(0, "create Codex model catalog configuration");
        goto cleanup;
    }
    check(TPipe_CodexConfig_setCredentialStorePath(thread, config, credential_path, 1) == TPIPE_OK,
          "select an isolated TPipe credential file");
    check(TPipe_CodexConfig_setImportCodexCliCredentialsIfMissing(thread, config, 0) == TPIPE_OK,
          "disable ambient Codex CLI credential import");
    check(TPipe_CodexConfig_setCliAuthFile(thread, config, cli_path, 1) == TPIPE_OK,
          "isolate the unused CLI credential path");

    store = TPipe_CodexCredentialStore_createForPath(thread, credential_path);
    credentials = TPipe_CodexOAuthCredentials_createFromJson(
        thread,
        "{\"id_token\":\"offline-id\",\"access_token\":\"offline-access\","
        "\"refresh_token\":\"offline-refresh\",\"account_id\":\"offline-account\","
        "\"is_fedramp\":true,\"last_refresh\":4102444800000}");
    check(store != 0 && credentials != 0, "create explicit-path store and fake future-dated credentials");
    if (store == 0 || credentials == 0) goto cleanup;
    check(TPipe_CodexCredentialStore_save(thread, store, credentials) == TPIPE_OK,
          "seed only the fake local credential profile");
    manager = TPipe_CodexAuthManager_createFromConfig(thread, config);
    check(manager != 0, "create auth manager through selected JVM defaults");
    if (manager == 0) goto cleanup;
    default_catalog = TPipe_CodexModelCatalog_createFromAuthManager(thread, manager, NULL, NULL);
    check(default_catalog != 0, "null URL overrides select the JVM model-catalog defaults");
    if (default_catalog != 0) {
        check(TPipe_CodexModelCatalog_release(thread, default_catalog) == TPIPE_OK,
              "release catalog created with JVM default endpoint settings");
        default_catalog = 0;
    }

    int port = 0;
    check(start_server(&server, &port) == 0, "start offline loopback Codex catalog server");
    if (port == 0) goto cleanup;
    int thread_status = pthread_create(&server_thread, NULL, serve_catalog, &server);
    check(thread_status == 0, "start local catalog response worker");
    if (thread_status != 0) goto cleanup;
    server_started = 1;

    char base_url[128];
    (void) snprintf(base_url, sizeof(base_url), "http://127.0.0.1:%d", port);
    catalog = TPipe_CodexModelCatalog_createFromAuthManager(thread, manager, base_url, "c-abi-test");
    check(catalog != 0, "create model catalog sharing its auth manager lifecycle");
    if (catalog == 0) goto cleanup;
    char* initial_models = read_catalog_json(
        thread, catalog, TPipe_CodexModelCatalog_getModelsJson,
        "query model-list JSON size before first refresh");
    check(initial_models != NULL && strcmp(initial_models, "null") == 0,
          "model-list snapshot is JSON null before successful refresh");
    free(initial_models);

    check(TPipe_CodexModelCatalog_refreshModels(thread, catalog, 0) == TPIPE_OK,
          "fetch the Codex catalog once using JVM authentication");
    check(TPipe_CodexModelCatalog_refreshModels(thread, catalog, 0) == TPIPE_OK,
          "reuse the successful five-minute catalog cache");
    check(TPipe_CodexModelCatalog_refreshModels(thread, catalog, 1) == TPIPE_OK,
          "force a catalog refresh through the JVM implementation");

    char* models_json = read_catalog_json(
        thread, catalog, TPipe_CodexModelCatalog_getModelsJson,
        "query complete model-list JSON size");
    const char* alpha = models_json == NULL ? NULL : strstr(models_json, "\"slug\":\"alpha\"");
    const char* zeta = models_json == NULL ? NULL : strstr(models_json, "\"slug\":\"zeta\"");
    check(alpha != NULL && zeta != NULL && alpha < zeta,
          "preserve JVM priority ordering in normalized model JSON");
    check(models_json != NULL && strstr(models_json, "\"effectiveContextWindowPercent\":85.5") != NULL &&
              strstr(models_json, "\"serviceTiers\"") != NULL &&
              strstr(models_json, "\"inputModalities\"") != NULL &&
              strstr(models_json, "\"text\"") != NULL && strstr(models_json, "\"image\"") != NULL,
          "serialize all normalized model fields and nested service tiers");
    static const char* normalized_fields[] = {
        "slug", "displayName", "description", "visibility", "priority",
        "defaultReasoningLevel", "supportedReasoningLevels", "contextWindow",
        "maxContextWindow", "effectiveContextWindowPercent", "inputModalities",
        "supportsVerbosity", "serviceTiers", "defaultServiceTier",
    };
    for (size_t index = 0; index < sizeof(normalized_fields) / sizeof(normalized_fields[0]); ++index) {
        char label[128];
        (void) snprintf(label, sizeof(label), "include normalized model property %s", normalized_fields[index]);
        check(models_json != NULL && strstr(models_json, normalized_fields[index]) != NULL, label);
    }
    check(models_json != NULL && strstr(models_json, "\"defaultServiceTier\":null") != NULL &&
              strstr(models_json, "\"description\":null") != NULL,
          "preserve nullable model fields instead of dropping them from C JSON");
    check(models_json != NULL && strstr(models_json, "\"description\":\"Premium\"") != NULL &&
              strstr(models_json, "\"id\":\"plus\"") != NULL,
          "preserve every nested service-tier field");
    free(models_json);

    char* catalog_json = read_catalog_json(
        thread, catalog, TPipe_CodexModelCatalog_getLastCatalogJson,
        "query complete cached-catalog metadata size");
    check(catalog_json != NULL && strstr(catalog_json, "\"etag\":\"\\\"catalog-c-1\\\"\"") != NULL &&
              strstr(catalog_json, "\"fetchedAtMillis\"") != NULL &&
              strstr(catalog_json, "\"models\"") != NULL,
          "preserve ETag, fetch timestamp, and model list in catalog snapshot JSON");
    free(catalog_json);

    if (server_started) {
        check(pthread_join(server_thread, NULL) == 0, "join local catalog response worker");
        server_started = 0;
        check(!server.failed && server.requests == CATALOG_REQUESTS,
              "cached request is suppressed and forced refresh reaches local server exactly twice");
    }

cleanup:
    if (server_started) {
        shutdown(server.listener, SHUT_RDWR);
        close(server.listener);
        (void) pthread_join(server_thread, NULL);
        server_started = 0;
    } else if (server.listener >= 0) {
        close(server.listener);
    }
    if (catalog != 0) check(TPipe_CodexModelCatalog_release(thread, catalog) == TPIPE_OK,
                            "release model-catalog handle independently");
    if (default_catalog != 0) (void) TPipe_CodexModelCatalog_release(thread, default_catalog);
    if (manager != 0) check(TPipe_CodexAuthManager_release(thread, manager) == TPIPE_OK,
                            "release catalog auth-manager handle");
    if (credentials != 0) (void) TPipe_CodexOAuthCredentials_release(thread, credentials);
    if (store != 0) (void) TPipe_CodexCredentialStore_release(thread, store);
    if (config != 0) (void) TPipe_CodexConfig_release(thread, config);
    (void) unlink(credential_path);
    (void) unlink(cli_path);
    check(rmdir(directory) == 0, "remove isolated catalog credential directory");
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    check(graal_create_isolate(NULL, NULL, &thread) == 0 && thread != NULL,
          "create GraalVM isolate");
    if (thread == NULL) return 1;
    check(TPipe_init(thread, NULL) == TPIPE_OK, "initialize TPipe ABI");
    test_catalog(thread);
    check(TPipe_shutdown(thread) == TPIPE_OK, "close native-owned Codex HTTP clients at shutdown");
    check(TPipe_finalize(thread) == TPIPE_OK, "finalize dispatchers before isolate teardown");
    graal_detach_all_threads_and_tear_down_isolate(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
