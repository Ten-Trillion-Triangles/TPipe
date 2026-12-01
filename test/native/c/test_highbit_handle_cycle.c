#include "graalvm_abi.h"

#include <inttypes.h>
#include <stdint.h>
#include <stdio.h>

/* The packed handle generation occupies the top 15 bits; generation 0x4000
 * is the first value that sets bit 63. Reach it through the public lifecycle. */
#define RESTARTS_TO_SIGN_BIT (UINT32_C(1) << 14)
#define HANDLE_SIGN_BIT (UINT64_C(1) << 63)
#define HANDLE_GENERATION_SHIFT 49U
#define HANDLE_GENERATION_MASK (UINT64_C(0x7fff) << HANDLE_GENERATION_SHIFT)

static int has_signbit_generation(uint64_t raw) {
    uint64_t generation = (raw & HANDLE_GENERATION_MASK) >> HANDLE_GENERATION_SHIFT;
    return (raw & HANDLE_SIGN_BIT) != 0 && generation >= UINT64_C(0x4000) &&
           generation < UINT64_C(0x7fff);
}

static graal_isolatethread_t* g_thread;
static int g_failures;

static int expect_rc(const char* operation, int actual, int expected) {
    if (actual == expected) return 1;
    fprintf(stderr, "FAIL: %s returned %d; expected %d\n", operation, actual, expected);
    g_failures++;
    return 0;
}

static int expect_highbit_handle(const char* operation, tpipe_handle_t handle) {
    if (handle != 0 && has_signbit_generation(handle)) return 1;
    fprintf(stderr, "FAIL: %s did not preserve a live sign-bit handle: 0x%016" PRIx64 "\n",
            operation, handle);
    g_failures++;
    return 0;
}

static int expect_highbit_signed_handle(const char* operation, int64_t handle) {
    uint64_t raw = tpipe_i64_as_u64(handle);
    if (handle < 0 && has_signbit_generation(raw)) return 1;
    fprintf(stderr, "FAIL: %s did not preserve a signed high-bit handle: 0x%016" PRIx64 "\n",
            operation, tpipe_i64_as_u64(handle));
    g_failures++;
    return 0;
}

int main(void) {
    int initialized = 0;
    int exit_code = 1;

    if (graal_create_isolate(NULL, NULL, &g_thread) != 0) {
        fprintf(stderr, "FAIL: could not create Graal isolate\n");
        return 1;
    }

    if (!expect_rc("initial TPipe_init", TPipe_init(g_thread, NULL), TPIPE_OK)) goto cleanup;
    initialized = 1;

    for (uint32_t restart = 0; restart < RESTARTS_TO_SIGN_BIT; ++restart) {
        if (!expect_rc("TPipe_shutdown while advancing generation",
                       TPipe_shutdown(g_thread), TPIPE_OK)) {
            goto cleanup;
        }
        initialized = 0;
        if (!expect_rc("TPipe_init while advancing generation",
                       TPipe_init(g_thread, NULL), TPIPE_OK)) goto cleanup;
        initialized = 1;
    }

    tpipe_handle_t context = TPipe_Context_create(g_thread);
    if (!expect_highbit_handle("TPipe_Context_create", context)) goto cleanup;

    if (!expect_rc("TPipe_Context_setVersion with high-bit handle",
                   TPipe_Context_setVersion(g_thread, context, INT64_MIN), TPIPE_OK)) {
        TPipe_Context_release(g_thread, context);
        goto cleanup;
    }
    int64_t version = TPipe_Context_getVersion(g_thread, context);
    if (version != INT64_MIN) {
        fprintf(stderr, "FAIL: fixed-width Long round trip returned %" PRId64 "\n", version);
        g_failures++;
        TPipe_Context_release(g_thread, context);
        goto cleanup;
    }

    tpipe_handle_t copy = TPipe_Context_copyJson(g_thread, context, "{\"isInitialized\":false}");
    if (!expect_highbit_handle("TPipe_Context_copyJson", copy)) {
        TPipe_Context_release(g_thread, context);
        goto cleanup;
    }
    if (!expect_rc("TPipe_Context_release(copy)", TPipe_Context_release(g_thread, copy), TPIPE_OK) ||
        !expect_rc("TPipe_Context_release(source)", TPipe_Context_release(g_thread, context), TPIPE_OK)) {
        goto cleanup;
    }

    int64_t trace_config = TPipe_TraceServerConfig_createJson(
        g_thread, "{\"port\":9090,\"host\":\"127.0.0.1\"}");
    if (!expect_highbit_signed_handle("TPipe_TraceServerConfig_createJson", trace_config)) goto cleanup;
    if (!expect_rc("TPipe_TraceServerConfig_getPort with signed high-bit handle",
                   TPipe_TraceServerConfig_getPort(g_thread, trace_config), 9090)) {
        TPipe_TraceServerConfig_release(g_thread, trace_config);
        goto cleanup;
    }
    int64_t cors_config = TPipe_TraceServerConfig_getCorsHandle(g_thread, trace_config);
    if (!expect_highbit_signed_handle("TPipe_TraceServerConfig_getCorsHandle", cors_config)) {
        TPipe_TraceServerConfig_release(g_thread, trace_config);
        goto cleanup;
    }
    if (!expect_rc("TPipe_CorsConfig_getAllowCredentials with signed high-bit handle",
                   TPipe_CorsConfig_getAllowCredentials(g_thread, cors_config), 0) ||
        !expect_rc("TPipe_CorsConfig_release", TPipe_CorsConfig_release(g_thread, cors_config), TPIPE_OK) ||
        !expect_rc("TPipe_TraceServerConfig_release", TPipe_TraceServerConfig_release(g_thread, trace_config), TPIPE_OK)) {
        goto cleanup;
    }

    tpipe_handle_t trace_filter = TPipe_TraceFilter_createJson(
        g_thread, "{\"limit\":7,\"offset\":2}");
    if (!expect_highbit_handle("TPipe_TraceFilter_createJson", trace_filter)) goto cleanup;
    int64_t signed_filter = tpipe_u64_as_i64(trace_filter);
    if (!expect_highbit_signed_handle("uint64_t-to-int64_t TraceFilter bridge", signed_filter) ||
        !expect_rc("TPipe_TraceFilter_getLimit through signed carrier",
                   TPipe_TraceFilter_getLimit(g_thread, signed_filter), 7) ||
        !expect_rc("TPipe_TraceFilter_release through signed carrier",
                   TPipe_TraceFilter_release(g_thread, signed_filter), TPIPE_OK)) {
        goto cleanup;
    }

    printf("PASS: %" PRIu32 " lifecycle restarts preserved unsigned and signed high-bit handles and int64_t values\n",
           RESTARTS_TO_SIGN_BIT);
    exit_code = 0;

cleanup:
    if (initialized && !expect_rc("final TPipe_shutdown", TPipe_shutdown(g_thread), TPIPE_OK)) {
        exit_code = 1;
    }
    if (exit_code == 0 && !expect_rc("TPipe_finalize", TPipe_finalize(g_thread), TPIPE_OK)) {
        exit_code = 1;
    }
    if (graal_tear_down_isolate(g_thread) != 0) {
        fprintf(stderr, "FAIL: could not tear down Graal isolate\n");
        g_failures++;
    }
    if (g_failures != 0) exit_code = 1;
    return exit_code;
}
