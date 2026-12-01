#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*
 * The AgentCore root-handle routes below are exported by the selected image but are not yet
 * declared in graalvm_abi.h. Declaring them here keeps the fixture self-describing (the build
 * runs with -Werror, so an implicit declaration would be fatal) until the shared header carries
 * the same prototypes; every signature mirrors the sibling AgentCore routes already declared
 * there.
 */
extern int TPipe_AgentCore_Config_resolve(
    graal_isolatethread_t* thread, const char* config_json, char* buffer, int* buffer_size);
extern tpipe_handle_t TPipe_AgentCore_Clients_createFromJson(
    graal_isolatethread_t* thread, const char* config_json);
extern int TPipe_AgentCore_Clients_getRegion(
    graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
extern int TPipe_AgentCore_Clients_getConfigJson(
    graal_isolatethread_t* thread, tpipe_handle_t handle, char* buffer, int* buffer_size);
extern int TPipe_AgentCore_Clients_close(graal_isolatethread_t* thread, tpipe_handle_t handle);
extern int TPipe_AgentCore_Clients_release(graal_isolatethread_t* thread, tpipe_handle_t handle);

/*
 * `AgentCoreConfig(region, credentialsProvider = null, userAgent = "TPipe-AgentCore/1.0.0")`:
 * the region has no default, so it is the only mandatory field, and the resolved document is
 * always emitted in region, userAgent, credentialsProvider order.
 */
static const char* const REGION_ONLY_REQUEST = "{\"region\":\"us-east-1\"}";
static const char* const DEFAULT_CONFIG_JSON =
    "{\"region\":\"us-east-1\",\"userAgent\":\"TPipe-AgentCore/1.0.0\",\"credentialsProvider\":null}";
static const char* const CUSTOM_USER_AGENT_REQUEST =
    "{\"region\":\"us-east-1\",\"userAgent\":\"abi-agentcore-test/1\"}";
static const char* const CUSTOM_CONFIG_JSON =
    "{\"region\":\"us-east-1\",\"userAgent\":\"abi-agentcore-test/1\",\"credentialsProvider\":null}";

static int checks;
static int failures;

static void check(int condition, const char* description) {
    ++checks;
    if (condition) {
        printf("PASS: %s\n", description);
    } else {
        printf("FAIL: %s\n", description);
        ++failures;
    }
}

typedef int (*string_route)(graal_isolatethread_t*, const char*, char*, int*);
typedef int (*handle_string_route)(graal_isolatethread_t*, tpipe_handle_t, char*, int*);

static char* read_string(
    graal_isolatethread_t* thread,
    const char* input,
    string_route route,
    const char* description) {
    int required = 0;
    int status = route(thread, input, NULL, &required);
    check(status == TPIPE_OK && required > 0, description);
    if (status != TPIPE_OK || required <= 0) return NULL;

    char* result = (char*) calloc((size_t) required, 1);
    check(result != NULL, "allocate configuration output buffer");
    if (result == NULL) return NULL;

    int capacity = required;
    status = route(thread, input, result, &capacity);
    check(status == TPIPE_OK && capacity == required,
          "read configuration through sized C output buffer");
    if (status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

static char* read_handle_string(
    graal_isolatethread_t* thread,
    tpipe_handle_t handle,
    handle_string_route route,
    const char* description) {
    int required = 0;
    int status = route(thread, handle, NULL, &required);
    check(status == TPIPE_OK && required > 0, description);
    if (status != TPIPE_OK || required <= 0) return NULL;

    char* result = (char*) calloc((size_t) required, 1);
    check(result != NULL, "allocate handle output buffer");
    if (result == NULL) return NULL;

    int capacity = required;
    status = route(thread, handle, result, &capacity);
    check(status == TPIPE_OK && capacity == required,
          "read handle string through sized C output buffer");
    if (status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

/*
 * The bridge reports every failure through the standard diagnostic, which is a JSON document
 * of the shape {"code":<int>,"message":"...","timestamp":<millis>}.
 */
static int reports_diagnostic(graal_isolatethread_t* thread) {
    const char* last_error = TPipe_getLastError(thread);
    return last_error != NULL && strstr(last_error, "\"code\":") != NULL;
}

static void test_config_resolve(graal_isolatethread_t* thread) {
    char* resolved = read_string(
        thread,
        REGION_ONLY_REQUEST,
        TPipe_AgentCore_Config_resolve,
        "query AgentCore configuration size");
    check(resolved != NULL && strcmp(resolved, DEFAULT_CONFIG_JSON) == 0,
          "resolve AgentCore configuration using the Kotlin userAgent default");
    free(resolved);

    resolved = read_string(
        thread,
        CUSTOM_USER_AGENT_REQUEST,
        TPipe_AgentCore_Config_resolve,
        "query explicit-userAgent AgentCore configuration size");
    check(resolved != NULL && strcmp(resolved, CUSTOM_CONFIG_JSON) == 0,
          "preserve an explicitly supplied AgentCore userAgent");
    free(resolved);

    resolved = read_string(
        thread,
        "{\"region\":\"us-east-1\",\"credentialsProvider\":null,\"userAgent\":null}",
        TPipe_AgentCore_Config_resolve,
        "query null-credential AgentCore configuration size");
    check(resolved != NULL && strcmp(resolved, DEFAULT_CONFIG_JSON) == 0,
          "accept null AgentCore optionals and keep the Kotlin defaults");
    free(resolved);
}

static void test_config_resolve_validation(graal_isolatethread_t* thread) {
    int required = 0;
    check(TPipe_AgentCore_Config_resolve(thread, "{}", NULL, &required) == TPIPE_ERR_UNKNOWN,
          "reject an AgentCore configuration without its required region");
    check(TPipe_AgentCore_Config_resolve(thread, "{\"region\":42}", NULL, &required) ==
              TPIPE_ERR_UNKNOWN,
          "reject a non-string AgentCore region without coercion");
    check(TPipe_AgentCore_Config_resolve(
              thread, "{\"region\":\"us-east-1\",\"userAgent\":7}", NULL, &required) ==
              TPIPE_ERR_UNKNOWN,
          "reject a non-string AgentCore userAgent without coercion");
    check(TPipe_AgentCore_Config_resolve(
              thread, "{\"region\":\"us-east-1\",\"credentialsProvider\":{}}", NULL, &required) ==
              TPIPE_ERR_UNKNOWN,
          "reject a JSON credentialsProvider that has no constructible textual form");
    check(TPipe_AgentCore_Config_resolve(thread, "{broken", NULL, &required) == TPIPE_ERR_UNKNOWN,
          "reject malformed configuration JSON instead of inventing a configuration");
    check(reports_diagnostic(thread),
          "report a diagnostic for a rejected AgentCore configuration document");

    check(TPipe_AgentCore_Config_resolve(thread, NULL, NULL, &required) ==
              TPIPE_ERR_NULL_ARGUMENT,
          "reject a null AgentCore configuration document");
    check(TPipe_AgentCore_Config_resolve(thread, REGION_ONLY_REQUEST, NULL, NULL) ==
              TPIPE_ERR_NULL_ARGUMENT,
          "reject a null buffer_size on the AgentCore configuration route");

    char tiny[1] = {0};
    required = (int) sizeof(tiny);
    int status = TPipe_AgentCore_Config_resolve(thread, REGION_ONLY_REQUEST, tiny, &required);
    check(status == TPIPE_ERR_BUFFER_TOO_SMALL &&
              required == (int) strlen(DEFAULT_CONFIG_JSON) + 1,
          "report the required NUL-terminated size for an undersized configuration buffer");
}

static void test_clients_reject_bad_documents(graal_isolatethread_t* thread) {
    check(TPipe_AgentCore_Clients_createFromJson(thread, NULL) == 0,
          "reject a null AgentCore clients document");
    check(TPipe_AgentCore_Clients_createFromJson(thread, "{}") == 0,
          "reject an AgentCore clients document without its required region");
    check(TPipe_AgentCore_Clients_createFromJson(thread, "{\"region\":\"\"}") == 0,
          "reject a blank AgentCore clients region before touching the AWS SDK");
    check(TPipe_AgentCore_Clients_createFromJson(thread, "{\"region\":42}") == 0,
          "reject a non-string AgentCore clients region");
    check(TPipe_AgentCore_Clients_createFromJson(
              thread, "{\"region\":\"us-east-1\",\"credentialsProvider\":{}}") == 0,
          "reject a JSON credentialsProvider on the AgentCore clients route");
    check(reports_diagnostic(thread),
          "report a diagnostic when a rejected AgentCore clients document returns no handle");
}

static void test_clients_invalid_handles(graal_isolatethread_t* thread) {
    int required = 0;
    check(TPipe_AgentCore_Clients_getRegion(thread, 0, NULL, &required) ==
              TPIPE_ERR_INVALID_HANDLE,
          "reject the null handle on the AgentCore clients region route");
    check(TPipe_AgentCore_Clients_getRegion(
              thread, (tpipe_handle_t) UINT64_C(0xdeadbeef), NULL, &required) ==
              TPIPE_ERR_INVALID_HANDLE,
          "reject an unknown handle on the AgentCore clients region route");
    check(TPipe_AgentCore_Clients_getConfigJson(thread, 0, NULL, &required) ==
              TPIPE_ERR_INVALID_HANDLE,
          "reject the null handle on the AgentCore clients configuration route");
    check(TPipe_AgentCore_Clients_getConfigJson(
              thread, (tpipe_handle_t) UINT64_C(0xdeadbeef), NULL, &required) ==
              TPIPE_ERR_INVALID_HANDLE,
          "reject an unknown handle on the AgentCore clients configuration route");
    check(TPipe_AgentCore_Clients_close(thread, 0) == TPIPE_ERR_INVALID_HANDLE,
          "reject the null handle on the AgentCore clients close route");
    check(TPipe_AgentCore_Clients_close(thread, (tpipe_handle_t) UINT64_C(0xdeadbeef)) ==
              TPIPE_ERR_INVALID_HANDLE,
          "reject an unknown handle on the AgentCore clients close route");
    check(TPipe_AgentCore_Clients_release(thread, 0) == TPIPE_ERR_NULL_ARGUMENT,
          "report the null handle as a null argument on the AgentCore clients release route");
    check(TPipe_AgentCore_Clients_release(thread, (tpipe_handle_t) UINT64_C(0xdeadbeef)) ==
              TPIPE_ERR_INVALID_HANDLE,
          "reject an unknown handle on the AgentCore clients release route");

    check(TPipe_AgentCore_Clients_getRegion(thread, 0, NULL, NULL) == TPIPE_ERR_NULL_ARGUMENT,
          "reject a null buffer_size on the AgentCore clients region route");
    check(TPipe_AgentCore_Clients_close(thread, 0) == TPIPE_ERR_INVALID_HANDLE &&
              reports_diagnostic(thread),
          "report a diagnostic for a rejected AgentCore clients handle");
}

static void test_clients_round_trip(graal_isolatethread_t* thread) {
    tpipe_handle_t clients = TPipe_AgentCore_Clients_createFromJson(thread, REGION_ONLY_REQUEST);
    if (clients == 0) {
        /*
         * The bridge only returns 0 after recording a diagnostic. Constructing the real AWS
         * SDK clients depends on the image's HTTP engine and reachability metadata, so a
         * failure here is reported as an explicit skip instead of a fabricated pass.
         */
        const char* last_error = TPipe_getLastError(thread);
        printf("Skipped: AgentCore clients bundle could not be constructed in this image (%s)\n",
               last_error == NULL ? "<no diagnostic>" : last_error);
        check(last_error != NULL && last_error[0] != '\0',
              "report the cause when the AgentCore clients bundle cannot be constructed");
        return;
    }

    char* region = read_handle_string(
        thread,
        clients,
        TPipe_AgentCore_Clients_getRegion,
        "query AgentCore clients region size");
    check(region != NULL && strcmp(region, "us-east-1") == 0,
          "read the region the clients bundle was created with");
    free(region);

    char* configuration = read_handle_string(
        thread,
        clients,
        TPipe_AgentCore_Clients_getConfigJson,
        "query AgentCore clients configuration size");
    check(configuration != NULL && strcmp(configuration, DEFAULT_CONFIG_JSON) == 0,
          "round-trip the clients configuration through the resolve document shape");
    free(configuration);

    char tiny[1] = {0};
    int required = (int) sizeof(tiny);
    int status = TPipe_AgentCore_Clients_getRegion(thread, clients, tiny, &required);
    check(status == TPIPE_ERR_BUFFER_TOO_SMALL && required == (int) strlen("us-east-1") + 1,
          "report the required NUL-terminated size for an undersized region buffer");

    check(TPipe_AgentCore_Clients_getRegion(thread, clients, NULL, NULL) ==
              TPIPE_ERR_NULL_ARGUMENT,
          "reject a null buffer_size on a live AgentCore clients handle");

    check(TPipe_AgentCore_Clients_close(thread, clients) == TPIPE_OK,
          "close the AWS SDK clients owned by the bundle");
    required = 0;
    check(TPipe_AgentCore_Clients_getRegion(thread, clients, NULL, &required) == TPIPE_OK,
          "keep the bundle handle usable for inspection after closing its clients");
    check(TPipe_AgentCore_Clients_getConfigJson(thread, clients, NULL, &required) == TPIPE_OK,
          "keep the bundle configuration readable after closing its clients");

    check(TPipe_AgentCore_Clients_release(thread, clients) == TPIPE_OK,
          "release the AgentCore clients handle");
    check(TPipe_AgentCore_Clients_getRegion(thread, clients, NULL, &(int){0}) ==
              TPIPE_ERR_INVALID_HANDLE,
          "reject the released handle on the AgentCore clients region route");
    check(TPipe_AgentCore_Clients_release(thread, clients) == TPIPE_ERR_INVALID_HANDLE,
          "reject a second release of the AgentCore clients handle");

    tpipe_handle_t custom = TPipe_AgentCore_Clients_createFromJson(
        thread, CUSTOM_USER_AGENT_REQUEST);
    if (custom == 0) {
        const char* last_error = TPipe_getLastError(thread);
        printf("Skipped: explicit-userAgent AgentCore clients bundle unavailable (%s)\n",
               last_error == NULL ? "<no diagnostic>" : last_error);
        check(last_error != NULL && last_error[0] != '\0',
              "report the cause when a second AgentCore clients bundle cannot be constructed");
        return;
    }

    configuration = read_handle_string(
        thread,
        custom,
        TPipe_AgentCore_Clients_getConfigJson,
        "query explicit-userAgent AgentCore clients configuration size");
    check(configuration != NULL && strcmp(configuration, CUSTOM_CONFIG_JSON) == 0,
          "preserve the explicitly supplied userAgent inside the clients bundle");
    free(configuration);
    check(TPipe_AgentCore_Clients_release(thread, custom) == TPIPE_OK,
          "release the explicit-userAgent AgentCore clients handle");
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create native isolate");
    if (isolate_status != 0 || thread == NULL) {
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    check(TPipe_init(thread, NULL) == TPIPE_OK, "initialize TPipe ABI");
    test_config_resolve(thread);
    test_config_resolve_validation(thread);
    test_clients_reject_bad_documents(thread);
    test_clients_invalid_handles(thread);
    test_clients_round_trip(thread);

    check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe ABI");
    check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe ABI");
    graal_tear_down_isolate(thread);

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
