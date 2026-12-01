#define _XOPEN_SOURCE 700
#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

static int checks;
static int failures;

static void check(int condition, const char* label) {
    checks += 1;
    if (condition) {
        printf("PASS: %s\n", label);
    } else {
        printf("FAIL: %s\n", label);
        failures += 1;
    }
    fflush(stdout);
}

static void check_string(
    graal_isolatethread_t* thread,
    int (*getter)(graal_isolatethread_t*, tpipe_handle_t, char*, int*),
    tpipe_handle_t handle,
    const char* expected,
    const char* label
) {
    char value[256] = {0};
    int size = (int)sizeof(value);
    int status = getter(thread, handle, value, &size);
    check(status == TPIPE_OK && strcmp(value, expected) == 0, label);
}

static void test_codex_credential_store(graal_isolatethread_t* thread) {
    char directory_template[] = "/tmp/tpipe-codex-abi-XXXXXX";
    char* directory = mkdtemp(directory_template);
    check(directory != NULL, "create isolated temporary Codex credential directory");
    if (directory == NULL) return;

    char path[512] = {0};
    int written = snprintf(path, sizeof(path), "%s/credentials.json", directory);
    check(written > 0 && (size_t)written < sizeof(path), "format temporary Codex credential path");
    if (written <= 0 || (size_t)written >= sizeof(path)) {
        rmdir(directory);
        return;
    }

    check(TPipe_CodexCredentialStore_createForPath(thread, NULL) == 0,
          "reject null explicit Codex credential-store path");
    tpipe_handle_t store = TPipe_CodexCredentialStore_createForPath(thread, path);
    check(store != 0, "create typed Codex credential-store handle for explicit path");
    if (store == 0) {
        rmdir(directory);
        return;
    }

    int path_size = 0;
    int path_status = TPipe_CodexCredentialStore_getPath(thread, store, NULL, &path_size);
    char returned_path[512] = {0};
    int returned_path_size = (int)sizeof(returned_path);
    path_status = path_status == TPIPE_OK
        ? TPipe_CodexCredentialStore_getPath(thread, store, returned_path, &returned_path_size)
        : path_status;
    check(path_status == TPIPE_OK && strcmp(returned_path, path) == 0,
          "Codex credential store reports its exact configured path");
    check(TPipe_CodexCredentialStore_load(thread, store) == 0,
          "empty Codex credential store loads as a null handle");

    const char* credentials_json =
        "{\"id_token\":\"offline-id-token\",\"access_token\":\"offline-access-token\","
        "\"refresh_token\":\"offline-refresh-token\",\"account_id\":\"offline-account\","
        "\"is_fedramp\":true}";
    tpipe_handle_t credentials = TPipe_CodexOAuthCredentials_createFromJson(thread, credentials_json);
    check(credentials != 0, "create typed Codex credential handle without live auth");
    if (credentials != 0) {
        check(TPipe_CodexCredentialStore_save(thread, store, credentials) == TPIPE_OK,
              "persist Codex OAuth credentials through the JVM credential store");
        struct stat credential_stat;
        int stat_status = stat(path, &credential_stat);
        check(stat_status == 0 && (credential_stat.st_mode & 0777) == 0600,
              "Codex credential file is owner-readable and owner-writable only");

        tpipe_handle_t loaded = TPipe_CodexCredentialStore_load(thread, store);
        check(loaded != 0, "load persisted Codex credentials as a typed serializer handle");
        if (loaded != 0) {
            char serialized[1024] = {0};
            int serialized_size = (int)sizeof(serialized);
            int serialize_status = TPipe_CodexOAuthCredentials_getJson(
                thread, loaded, 0, serialized, &serialized_size);
            check(serialize_status == TPIPE_OK &&
                      strstr(serialized, "offline-access-token") != NULL &&
                      strstr(serialized, "offline-refresh-token") != NULL,
                  "loaded Codex credentials retain the original declared serializer");
            check(TPipe_CodexCredentialStore_release(thread, loaded) == TPIPE_ERR_INVALID_HANDLE,
                  "credential-store release rejects a credentials handle without consuming it");
            check(TPipe_CodexOAuthCredentials_release(thread, loaded) == TPIPE_OK,
                  "release loaded typed Codex credential handle");
        }

        check(TPipe_CodexCredentialStore_delete(thread, store) == 1,
              "delete the explicit Codex credential profile");
        check(TPipe_CodexCredentialStore_load(thread, store) == 0,
              "deleted Codex profile loads as a null handle");
        check(TPipe_CodexCredentialStore_delete(thread, store) == 0,
              "deleting an absent Codex profile reports no file removed");
        check(TPipe_CodexCredentialStore_release(thread, credentials) == TPIPE_ERR_INVALID_HANDLE,
              "credential-store release rejects a credentials handle");
        check(TPipe_CodexOAuthCredentials_release(thread, credentials) == TPIPE_OK,
              "release input typed Codex credential handle");
    }

    check(TPipe_CodexCredentialStore_release(thread, store) == TPIPE_OK,
          "release typed Codex credential-store handle");
    unlink(path);
    check(rmdir(directory) == 0, "remove isolated temporary Codex credential directory");
}

static void test_codex_auth_manager(graal_isolatethread_t* thread) {
    char directory_template[] = "/tmp/tpipe-codex-manager-XXXXXX";
    char* directory = mkdtemp(directory_template);
    check(directory != NULL, "create isolated temporary Codex auth-manager directory");
    if (directory == NULL) return;

    char path[512] = {0};
    char cli_path[512] = {0};
    int path_written = snprintf(path, sizeof(path), "%s/tpipe-auth.json", directory);
    int cli_written = snprintf(cli_path, sizeof(cli_path), "%s/codex-cli-auth.json", directory);
    check(path_written > 0 && (size_t)path_written < sizeof(path), "format explicit TPipe auth path");
    check(cli_written > 0 && (size_t)cli_written < sizeof(cli_path), "format isolated CLI auth path");
    if (path_written <= 0 || (size_t)path_written >= sizeof(path) ||
        cli_written <= 0 || (size_t)cli_written >= sizeof(cli_path)) {
        rmdir(directory);
        return;
    }

    tpipe_handle_t configuration = TPipe_CodexConfig_create(thread, "gpt-5-codex");
    check(configuration != 0, "create Codex auth-manager configuration");
    if (configuration == 0) {
        rmdir(directory);
        return;
    }
    int path_config_status = TPipe_CodexConfig_setCredentialStorePath(thread, configuration, path, 1);
    int import_config_status = TPipe_CodexConfig_setImportCodexCliCredentialsIfMissing(thread, configuration, 0);
    int cli_config_status = TPipe_CodexConfig_setCliAuthFile(thread, configuration, cli_path, 1);
    check(path_config_status == TPIPE_OK,
          "pin Codex manager to an explicit TPipe credential path");
    check(import_config_status == TPIPE_OK,
          "disable implicit CLI credential import for isolated ABI test");
    check(cli_config_status == TPIPE_OK,
          "configure a separate fake CLI credential path");
    if (path_config_status != TPIPE_OK || import_config_status != TPIPE_OK || cli_config_status != TPIPE_OK) {
        TPipe_CodexConfig_release(thread, configuration);
        rmdir(directory);
        return;
    }

    tpipe_handle_t store = TPipe_CodexCredentialStore_createForPath(thread, path);
    check(store != 0, "create source file store for Codex auth-manager fixture");
    const char* credentials_json =
        "{\"id_token\":\"offline-id\",\"access_token\":\"offline-access-token\","
        "\"refresh_token\":\"offline-refresh\",\"account_id\":\"offline-account\","
        "\"is_fedramp\":true,\"last_refresh\":4102444800000}";
    tpipe_handle_t credentials = TPipe_CodexOAuthCredentials_createFromJson(thread, credentials_json);
    check(credentials != 0, "create fake future-dated OAuth profile without live credentials");
    int save_status = store != 0 && credentials != 0
        ? TPipe_CodexCredentialStore_save(thread, store, credentials)
        : TPIPE_ERR_INVALID_HANDLE;
    check(save_status == TPIPE_OK, "seed only the explicitly configured TPipe profile");
    if (save_status != TPIPE_OK) {
        check(0, "seed explicit fake Codex credentials before creating auth manager");
        if (credentials != 0) TPipe_CodexOAuthCredentials_release(thread, credentials);
        if (store != 0) TPipe_CodexCredentialStore_release(thread, store);
        TPipe_CodexConfig_release(thread, configuration);
        unlink(path);
        unlink(cli_path);
        rmdir(directory);
        return;
    }

    tpipe_handle_t manager = TPipe_CodexAuthManager_createFromConfig(thread, configuration);
    check(manager != 0, "construct Codex auth manager through provider-owned Defaults factory");
    if (manager != 0) {
        if (store != 0 && credentials != 0) {
            char account_json[512] = {0};
            int account_size = (int)sizeof(account_json);
            int account_status = TPipe_CodexAuthManager_getCurrentAccountJson(
                thread, manager, account_json, &account_size);
            check(account_status == TPIPE_OK &&
                      strstr(account_json, "\"accountId\":\"offline-account\"") != NULL &&
                      strstr(account_json, "\"isFedramp\":true") != NULL,
                  "auth manager returns the selected JVM account metadata");

            char headers_json[512] = {0};
            int headers_size = (int)sizeof(headers_json);
            int headers_status = TPipe_CodexAuthManager_getAuthorizationHeadersJson(
                thread, manager, headers_json, &headers_size);
            check(headers_status == TPIPE_OK &&
                      strstr(headers_json, "Bearer offline-access-token") != NULL &&
                      strstr(headers_json, "ChatGPT-Account-ID") != NULL &&
                      strstr(headers_json, "X-OpenAI-Fedramp") != NULL,
                  "auth headers preserve the JVM bearer/account/FedRAMP contract");
            check(TPipe_CodexAuthManager_refreshIfNeeded(thread, manager, 0) == 0,
                  "fresh fake credentials do not trigger a network refresh");

            tpipe_handle_t manager_store = TPipe_CodexAuthManager_getCredentialStore(thread, manager);
            check(manager_store != 0, "retrieve typed handle to the manager's configured credential store");
            if (manager_store != 0) {
                check_string(thread, TPipe_CodexCredentialStore_getPath, manager_store, path,
                             "manager exposes its exact configured TPipe credential store");
                check(TPipe_CodexCredentialStore_release(thread, manager_store) == TPIPE_OK,
                      "release separate manager credential-store handle");
            }

            check(TPipe_CodexAuthManager_logout(thread, manager) == 1,
                  "auth manager logout reports deletion of its saved profile");
            check(access(path, F_OK) != 0, "logout deletes only the configured TPipe profile");
            check_string(thread, TPipe_CodexAuthManager_getCurrentAccountJson, manager, "null",
                         "account lookup after logout returns JSON null");
            check(access(cli_path, F_OK) != 0, "disabled CLI import does not access or create its profile");
        }
        check(TPipe_CodexAuthManager_release(thread, manager) == TPIPE_OK,
              "release Codex auth-manager handle");
    }

    if (credentials != 0) TPipe_CodexOAuthCredentials_release(thread, credentials);
    if (store != 0) TPipe_CodexCredentialStore_release(thread, store);
    check(TPipe_CodexConfig_release(thread, configuration) == TPIPE_OK,
          "release Codex auth-manager configuration");
    unlink(path);
    unlink(cli_path);
    check(rmdir(directory) == 0, "remove isolated temporary Codex auth-manager directory");
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) return 1;

    int init_status = TPipe_init(thread, NULL);
    check(init_status == TPIPE_OK, "initialize TPipe");
    if (init_status != TPIPE_OK) {
        graal_tear_down_isolate(thread);
        return 1;
    }

    tpipe_handle_t config = TPipe_CodexConfig_create(thread, "gpt-5-codex");
    check(config != 0, "create Codex defaults configuration");
    if (config != 0) {
        check_string(thread, TPipe_CodexConfig_getModel, config, "gpt-5-codex", "Codex model round-trip");
        check(TPipe_CodexConfig_setModel(thread, config, "gpt-5.1-codex") == TPIPE_OK,
              "set explicit Codex model");
        check_string(thread, TPipe_CodexConfig_getModel, config, "gpt-5.1-codex",
                     "read back changed Codex model");
        check(TPipe_CodexConfig_validate(thread, config) == 1, "changed Codex model still validates");
        check(TPipe_CodexConfig_setModel(thread, config, "") == TPIPE_OK,
              "blank Codex model setter accepts blank value");
        check(TPipe_CodexConfig_validate(thread, config) == 0,
              "blank Codex model is rejected by original validate contract");
        check(TPipe_CodexConfig_setModel(thread, config, "gpt-5-codex") == TPIPE_OK,
              "restore original Codex model");
        check_string(thread, TPipe_CodexConfig_getModel, config, "gpt-5-codex",
                     "restored Codex model round-trip");
        check(TPipe_CodexConfig_getPipeCount(thread, config) == 2, "selected-main pipeCount default");
        check(TPipe_CodexConfig_getImportCodexCliCredentialsIfMissing(thread, config) == 1,
              "selected-main CLI credential import default");
        check_string(thread, TPipe_CodexConfig_getCredentialStorePath, config, "null",
                     "nullable credential path starts null");
        check_string(thread, TPipe_CodexConfig_getCliAuthFile, config, "null",
                     "nullable CLI auth path starts null");
        check(TPipe_CodexConfig_validate(thread, config) == 1, "valid Codex configuration validates");

        check(TPipe_CodexConfig_setPipeCount(thread, config, 0) == TPIPE_OK,
              "mutate Codex pipeCount");
        check(TPipe_CodexConfig_validate(thread, config) == 0,
              "invalid Codex pipeCount is rejected by original validate contract");
        check(TPipe_CodexConfig_setPipeCount(thread, config, 2) == TPIPE_OK,
              "restore Codex pipeCount");
        check(TPipe_CodexConfig_setImportCodexCliCredentialsIfMissing(thread, config, 0) == TPIPE_OK,
              "disable CLI credential import");
        check(TPipe_CodexConfig_getImportCodexCliCredentialsIfMissing(thread, config) == 0,
              "read changed CLI credential import setting");
        check(TPipe_CodexConfig_setCredentialStorePath(thread, config, "/tmp/tpipe-codex-abi-unused.json", 1) == TPIPE_OK,
              "set explicit TPipe credential store path");
        check_string(thread, TPipe_CodexConfig_getCredentialStorePath, config,
                     "/tmp/tpipe-codex-abi-unused.json", "read explicit credential store path");
        check(TPipe_CodexConfig_setCredentialStorePath(thread, config, NULL, 0) == TPIPE_OK,
              "restore nullable credential store path");

        tpipe_handle_t memory = TPipe_ManifoldMemoryConfiguration_create(thread);
        check(memory != 0, "create nested manifold memory configuration");
        if (memory != 0) {
            check(TPipe_CodexConfig_setManifoldMemoryHandle(thread, config, memory) == TPIPE_OK,
                  "attach live manifold memory configuration");
            check(TPipe_CodexConfig_getManifoldMemoryHandle(thread, config) == memory,
                  "Codex configuration preserves nested memory handle identity");
            TPipe_ManifoldMemoryConfiguration_release(thread, memory);
        }

        tpipe_handle_t pipeline = TPipe_ManifoldDefaults_buildDefaultManagerPipelineCodex(thread, config);
        check(pipeline != 0, "build Codex manager pipeline through public Defaults API");
        if (pipeline != 0) TPipe_Pipeline_release(thread, pipeline);

        tpipe_handle_t manifold = TPipe_ManifoldDefaults_withCodex(thread, config);
        check(manifold != 0, "build Codex Manifold through public Defaults API");
        if (manifold != 0) TPipe_Manifold_release(thread, manifold);

        tpipe_handle_t stationWithoutPath = TPipe_PumpStationDefaults_withCodex(thread, config);
        check(stationWithoutPath == 0,
              "Codex PumpStation no-op configure preserves the JVM required-path failure");

        tpipe_handle_t station = TPipe_PumpStationDefaults_withCodexAndPathJson(
            thread, config, "{\"pathName\":\"done\",\"pathDescription\":\"Finish task\"}");
        check(station != 0, "build Codex PumpStation with a C-configured path descriptor");
        if (station != 0) {
            check(TPipe_PumpStation_getPathCount(thread, station) == 1,
                  "C-configured Codex PumpStation retains the requested path");
            check(TPipe_PumpStation_hasPath(thread, station, "done") == 1,
                  "C-configured Codex PumpStation path is addressable");
            TPipe_PumpStation_release(thread, station);
        }

        check(TPipe_CodexConfig_release(thread, config) == TPIPE_OK, "release Codex defaults configuration");
    }

    test_codex_credential_store(thread);
    test_codex_auth_manager(thread);

    int shutdown_status = TPipe_shutdown(thread);
    check(shutdown_status == TPIPE_OK, "shutdown TPipe");
    int finalize_status = TPipe_finalize(thread);
    check(finalize_status == TPIPE_OK, "finalize TPipe dispatchers before isolate teardown");
    graal_detach_all_threads_and_tear_down_isolate(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
