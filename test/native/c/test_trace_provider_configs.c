#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

typedef int (*text_getter)(graal_isolatethread_t*, int64_t, char*, int*);
typedef int (*typed_text_getter)(graal_isolatethread_t*, tpipe_handle_t, char*, int*);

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

static char* read_text(graal_isolatethread_t* thread, text_getter getter, int64_t handle, int* status) {
    int required = 0;
    *status = getter(thread, handle, NULL, &required);
    if (*status != TPIPE_OK || required <= 0) {
        return NULL;
    }
    char* result = (char*)calloc((size_t)required, sizeof(char));
    if (result == NULL) {
        *status = TPIPE_ERR_OUT_OF_MEMORY;
        return NULL;
    }
    *status = getter(thread, handle, result, &required);
    if (*status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

static char* read_typed_text(graal_isolatethread_t* thread, typed_text_getter getter, tpipe_handle_t handle, int* status) {
    int required = 0;
    *status = getter(thread, handle, NULL, &required);
    if (*status != TPIPE_OK || required <= 0) {
        return NULL;
    }
    char* result = (char*)calloc((size_t)required, sizeof(char));
    if (result == NULL) {
        *status = TPIPE_ERR_OUT_OF_MEMORY;
        return NULL;
    }
    *status = getter(thread, handle, result, &required);
    if (*status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

static void check_text(
    graal_isolatethread_t* thread,
    text_getter getter,
    int64_t handle,
    const char* expected,
    const char* description
) {
    int status = TPIPE_ERR_UNKNOWN;
    char* value = read_text(thread, getter, handle, &status);
    check(status == TPIPE_OK && value != NULL && strcmp(value, expected) == 0, description);
    free(value);
}

static void check_typed_text(
    graal_isolatethread_t* thread,
    typed_text_getter getter,
    tpipe_handle_t handle,
    const char* expected,
    const char* description
) {
    int status = TPIPE_ERR_UNKNOWN;
    char* value = read_typed_text(thread, getter, handle, &status);
    check(status == TPIPE_OK && value != NULL && strcmp(value, expected) == 0, description);
    free(value);
}

static void test_tls(graal_isolatethread_t* thread) {
    const char* json =
        "{\"enabled\":true,\"keyStorePath\":\"/tmp/server.p12\","
        "\"keyStorePassword\":\"store-pass\",\"keyAlias\":\"server\","
        "\"keyPassword\":\"key-pass\",\"trustStorePath\":\"/tmp/client.p12\","
        "\"trustStorePassword\":\"trust-pass\",\"mutualTls\":true,"
        "\"protocols\":[\"TLSv1.2\"]}";
    tpipe_handle_t handle = tpipe_i64_as_u64(TPipe_TlsConfig_createJson(thread, json));
    check(handle != 0, "create TLS provider config");
    if (handle == 0) {
        return;
    }
    check(TPipe_TlsConfig_getEnabled(thread, tpipe_u64_as_i64(handle)) == 1, "TLS enabled field");
    check_text(thread, TPipe_TlsConfig_getKeyStorePath, tpipe_u64_as_i64(handle), "/tmp/server.p12", "TLS key-store path field");
    check_text(thread, TPipe_TlsConfig_getKeyStorePassword, tpipe_u64_as_i64(handle), "store-pass", "TLS key-store password field");
    check_text(thread, TPipe_TlsConfig_getKeyAlias, tpipe_u64_as_i64(handle), "server", "TLS key alias field");
    check_text(thread, TPipe_TlsConfig_getKeyPassword, tpipe_u64_as_i64(handle), "key-pass", "TLS key password field");
    check_text(thread, TPipe_TlsConfig_getTrustStorePath, tpipe_u64_as_i64(handle), "/tmp/client.p12", "TLS trust-store path field");
    check_text(thread, TPipe_TlsConfig_getTrustStorePassword, tpipe_u64_as_i64(handle), "trust-pass", "TLS trust-store password field");
    check(TPipe_TlsConfig_getMutualTls(thread, tpipe_u64_as_i64(handle)) == 1, "TLS mutual-authentication field");
    check(TPipe_TlsConfig_isValid(thread, tpipe_u64_as_i64(handle)) == 1, "TLS validity predicate");
    check_text(thread, TPipe_TlsConfig_getProtocolsJson, tpipe_u64_as_i64(handle), "[\"TLSv1.2\"]", "TLS protocol list field");
    check(TPipe_TlsConfig_release(thread, tpipe_u64_as_i64(handle)) == TPIPE_OK, "release TLS provider config");
}

static void test_store(graal_isolatethread_t* thread) {
    const char* json =
        "{\"type\":\"IN_MEMORY\",\"directory\":\"/tmp/abi-modern-store\","
        "\"maxTraces\":42,\"ttl\":12345,\"perTenantQuota\":17}";
    tpipe_handle_t handle = tpipe_i64_as_u64(TPipe_StoreConfig_createJson(thread, json));
    check(handle != 0, "create store provider config");
    if (handle == 0) {
        return;
    }
    check_text(thread, TPipe_StoreConfig_getType, tpipe_u64_as_i64(handle), "IN_MEMORY", "store type field");
    check_text(thread, TPipe_StoreConfig_getDirectory, tpipe_u64_as_i64(handle), "/tmp/abi-modern-store", "store directory field");
    check(TPipe_StoreConfig_getMaxTraces(thread, tpipe_u64_as_i64(handle)) == 42, "store max-traces field");
    int64_t ttl = 0;
    int has_ttl = 0;
    check(TPipe_StoreConfig_getTtlMillis(thread, tpipe_u64_as_i64(handle), &ttl, &has_ttl) == TPIPE_OK && has_ttl == 1 && ttl == 12345,
          "store TTL field preserves milliseconds");
    int quota = 0;
    int has_quota = 0;
    check(TPipe_StoreConfig_getPerTenantQuota(thread, tpipe_u64_as_i64(handle), &quota, &has_quota) == TPIPE_OK && has_quota == 1 && quota == 17,
          "store tenant quota field");
    tpipe_handle_t store = tpipe_i64_as_u64(TPipe_StoreConfig_resolveStore(thread, tpipe_u64_as_i64(handle)));
    check(store != 0, "store provider resolves an in-memory store");
    if (store != 0) {
        check(TPipe_TraceStore_release(thread, store) == TPIPE_OK, "release resolved trace store");
    }
    check(TPipe_StoreConfig_release(thread, tpipe_u64_as_i64(handle)) == TPIPE_OK, "release store provider config");
}

static void test_rate_limit(graal_isolatethread_t* thread) {
    tpipe_handle_t handle = tpipe_i64_as_u64(TPipe_RateLimitConfig_createJson(
        thread, "{\"enabled\":false,\"perIpWrites\":7,\"perTenantWrites\":11,\"windowMillis\":1234}"));
    check(handle != 0, "create rate-limit provider config");
    if (handle == 0) {
        return;
    }
    check(TPipe_RateLimitConfig_getEnabled(thread, tpipe_u64_as_i64(handle)) == 0, "rate-limit enabled field");
    check(TPipe_RateLimitConfig_getPerIpWrites(thread, tpipe_u64_as_i64(handle)) == 7, "rate-limit per-IP capacity");
    check(TPipe_RateLimitConfig_getPerTenantWrites(thread, tpipe_u64_as_i64(handle)) == 11, "rate-limit per-tenant capacity");
    check(TPipe_RateLimitConfig_getWindowMillis(thread, tpipe_u64_as_i64(handle)) == 1234, "rate-limit window field");
    check(TPipe_RateLimitConfig_release(thread, tpipe_u64_as_i64(handle)) == TPIPE_OK, "release rate-limit provider config");
}

static void test_metrics(graal_isolatethread_t* thread) {
    tpipe_handle_t handle = tpipe_i64_as_u64(TPipe_MetricsConfig_createJson(thread, "{\"enabled\":false,\"path\":\"/abi-metrics\"}"));
    check(handle != 0, "create metrics provider config");
    if (handle == 0) {
        return;
    }
    check(TPipe_MetricsConfig_getEnabled(thread, tpipe_u64_as_i64(handle)) == 0, "metrics enabled field");
    check_text(thread, TPipe_MetricsConfig_getPath, tpipe_u64_as_i64(handle), "/abi-metrics", "metrics path field");
    check(TPipe_MetricsConfig_release(thread, tpipe_u64_as_i64(handle)) == TPIPE_OK, "release metrics provider config");
}

static void test_trace_config(graal_isolatethread_t* thread) {
    tpipe_handle_t manifold = TPipe_Manifold_create(thread);
    check(manifold != 0, "create manifold for TraceConfig route coverage");
    if (manifold == 0) {
        return;
    }
    tpipe_handle_t config = TPipe_Manifold_getTraceConfigHandle(thread, manifold);
    check(config != 0, "obtain TraceConfig handle from manifold");
    if (config != 0) {
        check(TPipe_TraceConfig_setIncludeContext(thread, config, "true") == TPIPE_OK,
              "set TraceConfig include-context");
        check_typed_text(thread, TPipe_TraceConfig_getIncludeContext, config, "true", "get TraceConfig include-context");
        check(TPipe_TraceConfig_setIncludeMetadata(thread, config, "true") == TPIPE_OK,
              "set TraceConfig include-metadata");
        check_typed_text(thread, TPipe_TraceConfig_getIncludeMetadata, config, "true", "get TraceConfig include-metadata");
        check(TPipe_TraceConfig_setMergeSplitterTraces(thread, config, "true") == TPIPE_OK,
              "set TraceConfig merge-splitter-traces");
        check_typed_text(thread, TPipe_TraceConfig_getMergeSplitterTraces, config, "true", "get TraceConfig merge-splitter-traces");
        check(TPipe_TraceConfig_setOutputFormat(thread, config, "\"HTML\"") == TPIPE_OK,
              "set TraceConfig output format");
        check_typed_text(thread, TPipe_TraceConfig_getOutputFormat, config, "\"HTML\"", "get TraceConfig output format");
        check(TPipe_TraceConfig_setDetailLevel(thread, config, "\"VERBOSE\"") == TPIPE_OK,
              "set TraceConfig detail level");
        check_typed_text(thread, TPipe_TraceConfig_getDetailLevel, config, "\"VERBOSE\"", "get TraceConfig detail level");
    }
    check(TPipe_Manifold_release(thread, manifold) == TPIPE_OK, "release TraceConfig manifold");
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

    test_tls(thread);
    test_store(thread);
    test_rate_limit(thread);
    test_metrics(thread);
    test_trace_config(thread);
    int runtime_status = finish_runtime(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 && runtime_status ? 0 : 1;
}
