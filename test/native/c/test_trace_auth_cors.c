#include "graalvm_abi.h"

#include <inttypes.h>
#include <stdio.h>
#include <stdlib.h>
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

typedef int (*string_getter)(graal_isolatethread_t*, tpipe_handle_t, char*, int*);
typedef int (*long_string_getter)(graal_isolatethread_t*, int64_t, char*, int*);

static char* read_string(
    graal_isolatethread_t* thread,
    tpipe_handle_t handle,
    string_getter getter,
    int* status
) {
    int required = 0;
    *status = getter(thread, handle, NULL, &required);
    if (*status != TPIPE_OK || required <= 0) return NULL;
    char* result = (char*)calloc((size_t)required, sizeof(char));
    if (result == NULL) {
        *status = TPIPE_ERR_UNKNOWN;
        return NULL;
    }
    *status = getter(thread, handle, result, &required);
    if (*status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

static char* read_long_string(
    graal_isolatethread_t* thread,
    int64_t handle,
    long_string_getter getter,
    int* status
) {
    int required = 0;
    *status = getter(thread, handle, NULL, &required);
    if (*status != TPIPE_OK || required <= 0) return NULL;
    char* result = (char*)calloc((size_t)required, sizeof(char));
    if (result == NULL) {
        *status = TPIPE_ERR_UNKNOWN;
        return NULL;
    }
    *status = getter(thread, handle, result, &required);
    if (*status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) return 1;

    check(TPipe_init(thread, NULL) == TPIPE_OK, "initialize TPipe");

    int64_t cors_default = TPipe_CorsConfig_createJson(thread, "{}");
    check(cors_default != 0, "create default CorsConfig");
    if (cors_default != 0) {
        int status = 0;
        char* hosts = read_long_string(thread, cors_default, TPipe_CorsConfig_getAllowedHostsJson, &status);
        check(status == TPIPE_OK && hosts != NULL &&
              strcmp(hosts, "[\"localhost\",\"127.0.0.1\"]") == 0,
              "CorsConfig default allowedHosts");
        free(hosts);
        char* methods = read_long_string(thread, cors_default, TPipe_CorsConfig_getAllowedMethodsJson, &status);
        check(status == TPIPE_OK && methods != NULL &&
              strcmp(methods, "[\"GET\",\"POST\",\"DELETE\",\"OPTIONS\"]") == 0,
              "CorsConfig default allowedMethods");
        free(methods);
        char* headers = read_long_string(thread, cors_default, TPipe_CorsConfig_getAllowedHeadersJson, &status);
        check(status == TPIPE_OK && headers != NULL &&
              strcmp(headers, "[\"Authorization\",\"Content-Type\",\"X-Tenant\"]") == 0,
              "CorsConfig default allowedHeaders");
        free(headers);
        check(TPipe_CorsConfig_getAllowCredentials(thread, cors_default) == 0,
              "CorsConfig default allowCredentials");
        check(TPipe_CorsConfig_isWildcard(thread, cors_default) == 0,
              "CorsConfig default isWildcard");
    }

    int64_t cors_wildcard = TPipe_CorsConfig_createJson(
        thread,
        "{\"allowedHosts\":[\"*\"],\"allowedMethods\":[\"GET\"],\"allowedHeaders\":[\"X-Test\"],\"allowCredentials\":true}");
    check(cors_wildcard != 0, "create wildcard CorsConfig");
    if (cors_wildcard != 0) {
        int status = 0;
        char* hosts = read_long_string(thread, cors_wildcard, TPipe_CorsConfig_getAllowedHostsJson, &status);
        check(status == TPIPE_OK && hosts != NULL && strcmp(hosts, "[\"*\"]") == 0,
              "CorsConfig wildcard host round trip");
        free(hosts);
        char* methods = read_long_string(thread, cors_wildcard, TPipe_CorsConfig_getAllowedMethodsJson, &status);
        check(status == TPIPE_OK && methods != NULL && strcmp(methods, "[\"GET\"]") == 0,
              "CorsConfig custom methods round trip");
        free(methods);
        char* headers = read_long_string(thread, cors_wildcard, TPipe_CorsConfig_getAllowedHeadersJson, &status);
        check(status == TPIPE_OK && headers != NULL && strcmp(headers, "[\"X-Test\"]") == 0,
              "CorsConfig custom headers round trip");
        free(headers);
        check(TPipe_CorsConfig_getAllowCredentials(thread, cors_wildcard) == 1,
              "CorsConfig custom allowCredentials");
        check(TPipe_CorsConfig_isWildcard(thread, cors_wildcard) == 1,
              "CorsConfig wildcard predicate");
    }
    check(TPipe_CorsConfig_createJson(thread, "{not-json") == 0,
          "CorsConfig rejects malformed JSON");

    int64_t auth_default = TPipe_AuthConfig_createJson(thread, "{}");
    check(auth_default != 0, "create default AuthConfig");
    if (auth_default != 0) {
        int64_t default_access_ttl = TPipe_AuthConfig_getAccessTokenTtlMillis(thread, auth_default);
        int64_t default_refresh_ttl = TPipe_AuthConfig_getRefreshTokenTtlMillis(thread, auth_default);
        printf("AuthConfig default TTL observations: access=%" PRId64 " refresh=%" PRId64 "\n",
               default_access_ttl, default_refresh_ttl);
        check(TPipe_AuthConfig_getPasswordHasherEnabled(thread, auth_default) == 1,
              "AuthConfig default passwordHasherEnabled");
        check(default_access_ttl == 900000L,
              "AuthConfig default accessTokenTtl");
        check(default_refresh_ttl == 604800000L,
              "AuthConfig default refreshTokenTtl");
        check(TPipe_AuthConfig_getExpectedHashHandle(thread, auth_default) == 0,
              "AuthConfig default expectedHash is absent");
    }

    int64_t auth_custom = TPipe_AuthConfig_createJson(
        thread,
        "{\"passwordHasherEnabled\":false,\"accessTokenTtlMillis\":12345,\"refreshTokenTtlMillis\":67890,\"expectedHash\":{\"algorithm\":\"PBKDF2WithHmacSHA256\",\"salt\":\"salt-1\",\"iterations\":42,\"hash\":\"hash-1\"}}");
    check(auth_custom != 0, "create custom AuthConfig");
    int64_t expected_hash = 0;
    if (auth_custom != 0) {
        check(TPipe_AuthConfig_getPasswordHasherEnabled(thread, auth_custom) == 0,
              "AuthConfig custom passwordHasherEnabled");
        check(TPipe_AuthConfig_getAccessTokenTtlMillis(thread, auth_custom) == 12345L,
              "AuthConfig custom accessTokenTtl");
        check(TPipe_AuthConfig_getRefreshTokenTtlMillis(thread, auth_custom) == 67890L,
              "AuthConfig custom refreshTokenTtl");
        expected_hash = TPipe_AuthConfig_getExpectedHashHandle(thread, auth_custom);
        check(expected_hash != 0, "AuthConfig returns expectedHash handle");
        if (expected_hash != 0) {
            int status = 0;
            char* algorithm = read_string(thread, expected_hash, TPipe_HashedPassword_getAlgorithm, &status);
            check(status == TPIPE_OK && algorithm != NULL && strcmp(algorithm, "PBKDF2WithHmacSHA256") == 0,
                  "AuthConfig expectedHash algorithm");
            free(algorithm);
            char* salt = read_string(thread, expected_hash, TPipe_HashedPassword_getSalt, &status);
            check(status == TPIPE_OK && salt != NULL && strcmp(salt, "salt-1") == 0,
                  "AuthConfig expectedHash salt");
            free(salt);
            check(TPipe_HashedPassword_getIterations(thread, expected_hash) == 42,
                  "AuthConfig expectedHash iterations");
            char* hash = read_string(thread, expected_hash, TPipe_HashedPassword_getHash, &status);
            check(status == TPIPE_OK && hash != NULL && strcmp(hash, "hash-1") == 0,
                  "AuthConfig expectedHash hash");
            free(hash);
            check(TPipe_HashedPassword_setIterations(thread, expected_hash, 99) == TPIPE_OK,
                  "mutate retained expectedHash");
            check(TPipe_HashedPassword_getIterations(thread, expected_hash) == 99,
                  "retained expectedHash mutation is visible");
        }
    }

    tpipe_handle_t direct_hash = TPipe_HashedPassword_create(
        thread, "PBKDF2", "salt-2", 100, "hash-2");
    check(direct_hash != 0, "create direct HashedPassword");
    if (direct_hash != 0) {
        check(TPipe_HashedPassword_setAlgorithm(thread, direct_hash, "scrypt") == TPIPE_OK,
              "set HashedPassword.algorithm");
        check(TPipe_HashedPassword_setSalt(thread, direct_hash, "salt-3") == TPIPE_OK,
              "set HashedPassword.salt");
        check(TPipe_HashedPassword_setIterations(thread, direct_hash, 101) == TPIPE_OK,
              "set HashedPassword.iterations");
        check(TPipe_HashedPassword_setHash(thread, direct_hash, "hash-3") == TPIPE_OK,
              "set HashedPassword.hash");
        int status = 0;
        char* algorithm = read_string(thread, direct_hash, TPipe_HashedPassword_getAlgorithm, &status);
        check(status == TPIPE_OK && algorithm != NULL && strcmp(algorithm, "scrypt") == 0,
              "read HashedPassword.algorithm after set");
        free(algorithm);
        char* salt = read_string(thread, direct_hash, TPipe_HashedPassword_getSalt, &status);
        check(status == TPIPE_OK && salt != NULL && strcmp(salt, "salt-3") == 0,
              "read HashedPassword.salt after set");
        free(salt);
        check(TPipe_HashedPassword_getIterations(thread, direct_hash) == 101,
              "read HashedPassword.iterations after set");
        char* hash = read_string(thread, direct_hash, TPipe_HashedPassword_getHash, &status);
        check(status == TPIPE_OK && hash != NULL && strcmp(hash, "hash-3") == 0,
              "read HashedPassword.hash after set");
        free(hash);
    }

    check(TPipe_CorsConfig_isWildcard(thread, 0) == TPIPE_ERR_INVALID_HANDLE,
          "CorsConfig rejects null handle");
    check(TPipe_AuthConfig_getPasswordHasherEnabled(thread, 0) == TPIPE_ERR_INVALID_HANDLE,
          "AuthConfig rejects null handle");
    check(TPipe_HashedPassword_getIterations(thread, 0) == TPIPE_ERR_INVALID_HANDLE,
          "HashedPassword rejects null handle");

    if (expected_hash != 0) check(TPipe_HashedPassword_release(thread, expected_hash) == TPIPE_OK,
                                  "release expectedHash handle");
    if (direct_hash != 0) check(TPipe_HashedPassword_release(thread, direct_hash) == TPIPE_OK,
                                "release direct HashedPassword");
    if (auth_custom != 0) check(TPipe_AuthConfig_release(thread, auth_custom) == TPIPE_OK,
                                "release custom AuthConfig");
    if (auth_default != 0) check(TPipe_AuthConfig_release(thread, auth_default) == TPIPE_OK,
                                 "release default AuthConfig");
    if (cors_wildcard != 0) check(TPipe_CorsConfig_release(thread, cors_wildcard) == TPIPE_OK,
                                  "release wildcard CorsConfig");
    if (cors_default != 0) check(TPipe_CorsConfig_release(thread, cors_default) == TPIPE_OK,
                                 "release default CorsConfig");
    if (expected_hash != 0) check(TPipe_HashedPassword_getIterations(thread, expected_hash) == TPIPE_ERR_INVALID_HANDLE,
                                  "released expectedHash handle is stale");

    check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
    check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    graal_tear_down_isolate(thread);
    printf("Trace auth/CORS checks: %d passed, %d failed\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
