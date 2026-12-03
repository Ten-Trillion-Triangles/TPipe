#define _POSIX_C_SOURCE 200809L

#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

typedef int (*string_getter)(graal_isolatethread_t*, tpipe_handle_t, char*, int*);

static int checks = 0;
static int failures = 0;

static void check(int condition, const char* label) {
    ++checks;
    if (!condition) {
        ++failures;
        fprintf(stderr, "FAIL: %s\n", label);
    }
}

static char* read_string(
    graal_isolatethread_t* thread,
    tpipe_handle_t handle,
    string_getter getter,
    const char* label) {
    int required_size = 0;
    int status = getter(thread, handle, NULL, &required_size);
    check(status == TPIPE_OK && required_size > 0, label);
    if (status != TPIPE_OK || required_size <= 0) return NULL;

    char* buffer = (char*)calloc((size_t)required_size, sizeof(char));
    check(buffer != NULL, "allocate queried Codex ABI output size");
    if (buffer == NULL) return NULL;

    int capacity = required_size;
    status = getter(thread, handle, buffer, &capacity);
    check(status == TPIPE_OK, "read Codex ABI string using queried capacity");
    if (status != TPIPE_OK) {
        free(buffer);
        return NULL;
    }
    return buffer;
}

static void test_auth_manager(graal_isolatethread_t* thread) {
    char directory_template[] = "/tmp/tpipe-codex-auth-manager-XXXXXX";
    char* directory = mkdtemp(directory_template);
    check(directory != NULL, "create isolated Codex auth-manager directory");
    if (directory == NULL) return;

    char credential_path[512] = {0};
    char cli_path[512] = {0};
    int credential_length = snprintf(
        credential_path, sizeof(credential_path), "%s/tpipe-auth.json", directory);
    int cli_length = snprintf(cli_path, sizeof(cli_path), "%s/codex-cli-auth.json", directory);
    check(credential_length > 0 && (size_t)credential_length < sizeof(credential_path),
          "format isolated TPipe credential path");
    check(cli_length > 0 && (size_t)cli_length < sizeof(cli_path),
          "format isolated Codex CLI path");
    if (credential_length <= 0 || (size_t)credential_length >= sizeof(credential_path) ||
        cli_length <= 0 || (size_t)cli_length >= sizeof(cli_path)) {
        rmdir(directory);
        return;
    }

    tpipe_handle_t configuration = TPipe_CodexConfig_create(thread, "gpt-5-codex");
    tpipe_handle_t store = 0;
    tpipe_handle_t credentials = 0;
    tpipe_handle_t manager = 0;
    tpipe_handle_t manager_store = 0;
    check(configuration != 0, "create Codex manager configuration");
    if (configuration == 0) goto cleanup;

    check(TPipe_CodexConfig_setCredentialStorePath(
              thread, configuration, credential_path, 1) == TPIPE_OK,
          "pin manager to an isolated explicit TPipe credential path");
    check(TPipe_CodexConfig_setImportCodexCliCredentialsIfMissing(
              thread, configuration, 0) == TPIPE_OK,
          "disable implicit Codex CLI credential import");
    check(TPipe_CodexConfig_setCliAuthFile(
              thread, configuration, cli_path, 1) == TPIPE_OK,
          "configure a separate fake Codex CLI path");

    store = TPipe_CodexCredentialStore_createForPath(thread, credential_path);
    credentials = TPipe_CodexOAuthCredentials_createFromJson(
        thread,
        "{\"id_token\":\"offline-id\",\"access_token\":\"offline-access\","
        "\"refresh_token\":\"offline-refresh\",\"account_id\":\"offline-account\","
        "\"is_fedramp\":true,\"last_refresh\":4102444800000}");
    check(store != 0 && credentials != 0,
          "create typed store and fake future-dated credentials without live auth");
    if (store == 0 || credentials == 0) goto cleanup;
    int seed_status = TPipe_CodexCredentialStore_save(thread, store, credentials);
    check(seed_status == TPIPE_OK,
          "seed only the explicitly configured TPipe profile");
    if (seed_status != TPIPE_OK) goto cleanup;

    manager = TPipe_CodexAuthManager_createFromConfig(thread, configuration);
    check(manager != 0, "construct manager through the selected JVM Defaults factory");
    if (manager == 0) goto cleanup;

    char* account_json = read_string(
        thread, manager, TPipe_CodexAuthManager_getCurrentAccountJson,
        "query Codex account JSON size");
    check(account_json != NULL &&
              strstr(account_json, "\"accountId\":\"offline-account\"") != NULL &&
              strstr(account_json, "\"isFedramp\":true") != NULL,
          "return selected JVM account metadata");
    free(account_json);

    char* headers_json = read_string(
        thread, manager, TPipe_CodexAuthManager_getAuthorizationHeadersJson,
        "query secret-bearing authorization headers size");
    check(headers_json != NULL &&
              strstr(headers_json, "Bearer offline-access") != NULL &&
              strstr(headers_json, "ChatGPT-Account-ID") != NULL &&
              strstr(headers_json, "X-OpenAI-Fedramp") != NULL,
          "preserve JVM bearer, account, and FedRAMP authorization headers");
    free(headers_json);

    check(TPipe_CodexAuthManager_refreshIfNeeded(thread, manager, 0) == 0,
          "fresh fake credentials do not trigger a network refresh");
    manager_store = TPipe_CodexAuthManager_getCredentialStore(thread, manager);
    check(manager_store != 0, "get a typed handle to the manager's configured store");
    if (manager_store != 0) {
        char* manager_store_path = read_string(
            thread, manager_store, TPipe_CodexCredentialStore_getPath,
            "query manager credential-store path size");
        check(manager_store_path != NULL && strcmp(manager_store_path, credential_path) == 0,
              "manager exposes the exact configured credential path");
        free(manager_store_path);
        check(TPipe_CodexCredentialStore_release(thread, manager_store) == TPIPE_OK,
              "release the distinct manager-store handle");
        manager_store = 0;
    }

    check(TPipe_CodexAuthManager_logout(thread, manager) == 1,
          "logout reports deletion of the saved TPipe profile");
    check(access(credential_path, F_OK) != 0,
          "logout deletes the configured TPipe profile");
    char* logged_out_json = read_string(
        thread, manager, TPipe_CodexAuthManager_getCurrentAccountJson,
        "query logged-out account JSON size");
    check(logged_out_json != NULL && strcmp(logged_out_json, "null") == 0,
          "account lookup after logout returns JSON null");
    free(logged_out_json);
    check(access(cli_path, F_OK) != 0,
          "disabled CLI import leaves the separate CLI profile untouched");

cleanup:
    if (manager_store != 0) TPipe_CodexCredentialStore_release(thread, manager_store);
    if (manager != 0) {
        check(TPipe_CodexAuthManager_release(thread, manager) == TPIPE_OK,
              "release Codex auth-manager handle");
    }
    if (credentials != 0) TPipe_CodexOAuthCredentials_release(thread, credentials);
    if (store != 0) TPipe_CodexCredentialStore_release(thread, store);
    if (configuration != 0) {
        check(TPipe_CodexConfig_release(thread, configuration) == TPIPE_OK,
              "release Codex configuration handle");
    }
    unlink(credential_path);
    unlink(cli_path);
    check(rmdir(directory) == 0, "remove isolated Codex auth-manager directory");
}

static void test_device_auth_invalid_handles(graal_isolatethread_t* thread) {
    int capacity = 1;
    char output[1] = {0};
    check(TPipe_CodexAuthManager_requestDeviceCode(thread, 0) == 0,
          "reject device-code request through a null auth-manager handle");
    check(TPipe_CodexDeviceCode_getDisplayJson(thread, 0, output, &capacity) == TPIPE_ERR_INVALID_HANDLE,
          "reject display lookup through a null device-code handle");
    check(TPipe_CodexAuthManager_completeDeviceLogin(thread, 0, 0, output, &capacity) ==
              TPIPE_ERR_INVALID_HANDLE,
          "reject device-login completion through null handles");
    check(TPipe_CodexDeviceCode_release(thread, 0) == TPIPE_ERR_NULL_ARGUMENT,
          "reject release through a null device-code handle");
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create GraalVM isolate");
    if (isolate_status != 0 || thread == NULL) return 1;

    check(TPipe_init(thread, NULL) == TPIPE_OK, "initialize TPipe ABI");
    test_device_auth_invalid_handles(thread);
    test_auth_manager(thread);
    check(TPipe_shutdown(thread) == TPIPE_OK,
          "shutdown closes released native-owned Codex HTTP clients");
    check(TPipe_finalize(thread) == TPIPE_OK,
          "finalize TPipe dispatchers before isolate teardown");
    graal_detach_all_threads_and_tear_down_isolate(thread);

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
