/*
 * TPipe GraalVM Native ABI — cycle 1 smoke test
 *
 * Drives every TPipe_* symbol exported in cycle 1 from a C host, asserts the
 * expected return values, and prints a pass/fail line per check. The exit code
 * is 0 iff every check passes.
 *
 * Linking: see Makefile in this directory.
 */

#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*============================================= Isolate + thread =====================================*/

/* GraalVM native-image shared libraries require a per-thread IsolateThread
 * context for every @CEntryPoint call. We create one at startup and pass
 * it to every TPipe_* invocation. The thread outlives all of the test
 * functions; the isolate is torn down at exit. */
static graal_isolatethread_t* g_thread = NULL;

static int create_isolate(void) {
    if (graal_create_isolate(NULL, NULL, &g_thread) != 0) {
        fprintf(stderr, "  FAIL  graal_create_isolate returned non-zero\n");
        return 0;
    }
    if (g_thread == NULL) {
        fprintf(stderr, "  FAIL  graal_create_isolate returned null thread\n");
        return 0;
    }
    return 1;
}

static void teardown_isolate(void) {
    if (g_thread != NULL) {
        graal_tear_down_isolate(g_thread);
        g_thread = NULL;
    }
}

/*============================================= Tiny test harness ==================================*/

static int g_pass = 0;
static int g_fail = 0;

#define EXPECT_RC(call, expected_rc)                                                  \
    do {                                                                              \
        int _rc = (call);                                                             \
        if (_rc == (expected_rc)) {                                                   \
            g_pass++;                                                                 \
            printf("  PASS  %-50s rc=%d\n", #call, _rc);                              \
        } else {                                                                      \
            g_fail++;                                                                 \
            const char* _err = TPipe_getLastError(g_thread);                          \
            printf("  FAIL  %-50s rc=%d (expected %d)  err=%s\n",                     \
                   #call, _rc, (expected_rc), _err ? _err : "(null)");                \
        }                                                                             \
    } while (0)

#define EXPECT_NONZERO(call)                                                          \
    do {                                                                              \
        long long _v = (long long)(call);                                             \
        if (_v != 0) {                                                                \
            g_pass++;                                                                 \
            printf("  PASS  %-50s value=%lld\n", #call, _v);                          \
        } else {                                                                      \
            g_fail++;                                                                 \
            const char* _err = TPipe_getLastError(g_thread);                          \
            printf("  FAIL  %-50s value=0  err=%s\n", #call, _err ? _err : "(null)"); \
        }                                                                             \
    } while (0)

/*============================================= Tests ===============================================*/

static void test_lifecycle(void) {
    printf("\n[lifecycle]\n");
    EXPECT_RC(TPipe_init(g_thread, NULL), TPIPE_OK);
    EXPECT_RC(TPipe_isInitialized(g_thread), 1);
    const char* v = TPipe_getVersion(g_thread);
    printf("  info  version: %s\n", v ? v : "(null)");
    const char* caps = TPipe_getCapabilities(g_thread);
    if (caps) {
        printf("  info  capabilities: %.120s%s\n", caps, strlen(caps) > 120 ? "..." : "");
    } else {
        printf("  info  capabilities: (null)\n");
    }
    EXPECT_RC(TPipe_init(g_thread, NULL), TPIPE_ERR_ALREADY_INITIALIZED);
    EXPECT_RC(TPipe_shutdown(g_thread), TPIPE_OK);
    EXPECT_RC(TPipe_isInitialized(g_thread), 0);
}

static void test_callback_bridge(void) {
    printf("\n[callback bridge]\n");
    EXPECT_RC(TPipe_init(g_thread, NULL), TPIPE_OK);

    static int dummy_target = 0;
    void (*fn)(void) = (void (*)(void))&dummy_target;
    tpipe_callback_token_t token = TPipe_RegisterLambda(
        g_thread, TPIPE_CALLBACK_KIND_STREAMING_TEXT, fn, NULL);
    EXPECT_NONZERO(token);

    int rc = TPipe_ReleaseLambda(g_thread, token);
    if (rc == 1) {
        g_pass++;
        printf("  PASS  %-50s rc=1\n", "TPipe_ReleaseLambda(token)");
    } else {
        g_fail++;
        printf("  FAIL  %-50s rc=%d\n", "TPipe_ReleaseLambda(token)", rc);
    }

    rc = TPipe_ReleaseLambda(g_thread, token);
    if (rc == 0) {
        g_pass++;
        printf("  PASS  %-50s rc=0\n", "TPipe_ReleaseLambda(re-release)");
    } else {
        g_fail++;
        printf("  FAIL  %-50s rc=%d\n", "TPipe_ReleaseLambda(re-release)", rc);
    }

    EXPECT_RC(TPipe_shutdown(g_thread), TPIPE_OK);
}

static void test_pipe_lifecycle(void) {
    printf("\n[pipe]\n");
    EXPECT_RC(TPipe_init(g_thread, NULL), TPIPE_OK);

    tpipe_handle_t pipe = TPipe_Pipe_create(g_thread);
    EXPECT_NONZERO(pipe);

    EXPECT_RC(TPipe_Pipe_setName(g_thread, pipe, "test-pipe"), TPIPE_OK);
    {
        char buf[64];
        int sz = (int)sizeof(buf);
        int rc = TPipe_Pipe_getName(g_thread, pipe, buf, &sz);
        if (rc == TPIPE_OK && strcmp(buf, "test-pipe") == 0) {
            g_pass++;
            printf("  PASS  %-50s = \"%s\"\n", "TPipe_Pipe_getName(pipe)", buf);
        } else {
            g_fail++;
            printf("  FAIL  %-50s rc=%d str=\"%s\"\n", "TPipe_Pipe_getName(pipe)", rc, buf);
        }
    }

    /* Size-query protocol */
    {
        int sz = 0;
        int rc = TPipe_Pipe_getName(g_thread, pipe, NULL, &sz);
        if (rc == TPIPE_OK && sz > 0) {
            g_pass++;
            printf("  PASS  %-50s size=%d\n", "TPipe_Pipe_getName(NULL)", sz);
        } else {
            g_fail++;
            printf("  FAIL  %-50s rc=%d size=%d\n", "TPipe_Pipe_getName(NULL)", rc, sz);
        }
    }

    /* Buffer-too-small protocol */
    {
        char tiny[2];
        int sz = (int)sizeof(tiny);
        int rc = TPipe_Pipe_getName(g_thread, pipe, tiny, &sz);
        if (rc == TPIPE_ERR_BUFFER_TOO_SMALL && sz > 0) {
            g_pass++;
            printf("  PASS  %-50s rc=%d required=%d\n", "TPipe_Pipe_getName(tiny)", rc, sz);
        } else {
            g_fail++;
            printf("  FAIL  %-50s rc=%d size=%d\n", "TPipe_Pipe_getName(tiny)", rc, sz);
        }
    }

    EXPECT_RC(TPipe_Pipe_setSystemPrompt(g_thread, pipe, "You are a helpful assistant."), TPIPE_OK);
    EXPECT_RC(TPipe_Pipe_setUserPrompt(g_thread, pipe, "Hello, world."), TPIPE_OK);

    /* Note: cycle 1 returns PIPE_EXECUTION_FAILED because no provider is configured. */
    int rc = TPipe_Pipe_execute(g_thread, pipe);
    printf("  info  TPipe_Pipe_execute returned %d (cycle 1: no provider, expected non-OK)\n", rc);

    EXPECT_RC(TPipe_Pipe_release(g_thread, pipe), TPIPE_OK);
    EXPECT_RC(TPipe_Pipe_release(g_thread, pipe), TPIPE_ERR_INVALID_HANDLE);

    EXPECT_RC(TPipe_shutdown(g_thread), TPIPE_OK);
}

static void test_pipeline_lifecycle(void) {
    printf("\n[pipeline]\n");
    EXPECT_RC(TPipe_init(g_thread, NULL), TPIPE_OK);

    tpipe_handle_t p1 = TPipe_Pipe_create(g_thread);
    tpipe_handle_t p2 = TPipe_Pipe_create(g_thread);
    EXPECT_NONZERO(p1);
    EXPECT_NONZERO(p2);

    tpipe_handle_t pl = TPipe_Pipeline_create(g_thread);
    EXPECT_NONZERO(pl);

    EXPECT_RC(TPipe_Pipeline_setName(g_thread, pl, "two-step"), TPIPE_OK);
    EXPECT_RC(TPipe_Pipeline_add(g_thread, pl, p1), TPIPE_OK);
    EXPECT_RC(TPipe_Pipeline_add(g_thread, pl, p2), TPIPE_OK);

    EXPECT_RC(TPipe_Pipeline_add(g_thread, pl, 0xdeadbeefL), TPIPE_ERR_INVALID_HANDLE);

    EXPECT_RC(TPipe_Pipeline_release(g_thread, pl), TPIPE_OK);
    EXPECT_RC(TPipe_Pipe_release(g_thread, p1), TPIPE_OK);
    EXPECT_RC(TPipe_Pipe_release(g_thread, p2), TPIPE_OK);

    EXPECT_RC(TPipe_shutdown(g_thread), TPIPE_OK);
}

static void test_content_lifecycle(void) {
    printf("\n[content]\n");
    EXPECT_RC(TPipe_init(g_thread, NULL), TPIPE_OK);

    tpipe_handle_t content = TPipe_Content_create(g_thread);
    EXPECT_NONZERO(content);

    /* Round-trip text via size-query + buffer protocols */
    EXPECT_RC(TPipe_Content_setText(g_thread, content, "Hello from the C ABI"), TPIPE_OK);
    {
        int sz = 0;
        int rc = TPipe_Content_getText(g_thread, content, NULL, &sz);
        if (rc == TPIPE_OK && sz > 0) {
            g_pass++;
            printf("  PASS  %-50s size=%d\n", "TPipe_Content_getText(NULL)", sz);
        } else {
            g_fail++;
            printf("  FAIL  %-50s rc=%d size=%d\n", "TPipe_Content_getText(NULL)", rc, sz);
        }
        char buf[64];
        int bufSz = (int)sizeof(buf);
        rc = TPipe_Content_getText(g_thread, content, buf, &bufSz);
        if (rc == TPIPE_OK && strcmp(buf, "Hello from the C ABI") == 0) {
            g_pass++;
            printf("  PASS  %-50s = \"%s\"\n", "TPipe_Content_getText(buf)", buf);
        } else {
            g_fail++;
            printf("  FAIL  %-50s rc=%d str=\"%s\"\n", "TPipe_Content_getText(buf)", rc, buf);
        }
    }

    /* Add binary content (e.g. a fake PNG header) */
    static const unsigned char fake_png[] = {0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
    EXPECT_RC(TPipe_Content_addBinary(
        g_thread, content, fake_png, (int)sizeof(fake_png),
        "image/png", "test.png"), TPIPE_OK);

    int bc = TPipe_Content_getBinaryCount(g_thread, content);
    if (bc == 1) {
        g_pass++;
        printf("  PASS  %-50s = 1\n", "TPipe_Content_getBinaryCount");
    } else {
        g_fail++;
        printf("  FAIL  %-50s = %d (expected 1)\n", "TPipe_Content_getBinaryCount", bc);
    }

    EXPECT_RC(TPipe_Content_release(g_thread, content), TPIPE_OK);
    EXPECT_RC(TPipe_Content_release(g_thread, content), TPIPE_ERR_INVALID_HANDLE);

    EXPECT_RC(TPipe_shutdown(g_thread), TPIPE_OK);
}

static void test_context_lifecycle(void) {
    printf("\n[context]\n");
    EXPECT_RC(TPipe_init(g_thread, NULL), TPIPE_OK);

    tpipe_handle_t ctx = TPipe_Context_create(g_thread);
    EXPECT_NONZERO(ctx);

    int before = TPipe_Context_getElementCount(g_thread, ctx);
    if (before == 0) {
        g_pass++;
        printf("  PASS  %-50s = 0\n", "TPipe_Context_getElementCount (empty)");
    } else {
        g_fail++;
        printf("  FAIL  %-50s = %d (expected 0)\n", "TPipe_Context_getElementCount (empty)", before);
    }

    EXPECT_RC(TPipe_Context_addElement(g_thread, ctx, "first"), TPIPE_OK);
    EXPECT_RC(TPipe_Context_addElement(g_thread, ctx, "second"), TPIPE_OK);
    EXPECT_RC(TPipe_Context_addElement(g_thread, ctx, "third"), TPIPE_OK);

    int after = TPipe_Context_getElementCount(g_thread, ctx);
    if (after == 3) {
        g_pass++;
        printf("  PASS  %-50s = 3\n", "TPipe_Context_getElementCount (after 3 adds)");
    } else {
        g_fail++;
        printf("  FAIL  %-50s = %d (expected 3)\n", "TPipe_Context_getElementCount (after 3 adds)", after);
    }

    EXPECT_RC(TPipe_Context_release(g_thread, ctx), TPIPE_OK);
    EXPECT_RC(TPipe_Context_release(g_thread, ctx), TPIPE_ERR_INVALID_HANDLE);

    EXPECT_RC(TPipe_shutdown(g_thread), TPIPE_OK);
}

static void test_converse_history_lifecycle(void) {
    printf("\n[converse history]\n");
    EXPECT_RC(TPipe_init(g_thread, NULL), TPIPE_OK);

    tpipe_handle_t h = TPipe_ConverseHistory_create(g_thread);
    EXPECT_NONZERO(h);

    /* role: 0 = system, 1 = user, 2 = assistant */
    EXPECT_RC(TPipe_ConverseHistory_add(g_thread, h, 0, "You are a helpful assistant."), TPIPE_OK);
    EXPECT_RC(TPipe_ConverseHistory_add(g_thread, h, 1, "Hello, world."), TPIPE_OK);
    EXPECT_RC(TPipe_ConverseHistory_add(g_thread, h, 2, "Hi! How can I help?"), TPIPE_OK);

    /* Invalid role ordinal */
    EXPECT_RC(TPipe_ConverseHistory_add(g_thread, h, 99, "bad role"), TPIPE_ERR_INVALID_ARGUMENT);

    EXPECT_RC(TPipe_ConverseHistory_release(g_thread, h), TPIPE_OK);
    EXPECT_RC(TPipe_ConverseHistory_release(g_thread, h), TPIPE_ERR_INVALID_HANDLE);

    EXPECT_RC(TPipe_shutdown(g_thread), TPIPE_OK);
}

/*============================================= Main ================================================*/

int main(void) {
    printf("TPipe GraalVM Native ABI — cycle 1 smoke test\n");
    printf("ABI version: %s\n", TPIPE_ABI_VERSION);

    if (!create_isolate()) {
        fprintf(stderr, "FATAL: could not create isolate, aborting\n");
        return 1;
    }

    test_lifecycle();
    test_callback_bridge();
    test_pipe_lifecycle();
    test_pipeline_lifecycle();
    test_content_lifecycle();
    test_context_lifecycle();
    test_converse_history_lifecycle();

    printf("\n========================================\n");
    printf("Pass: %d   Fail: %d\n", g_pass, g_fail);
    printf("========================================\n");

    teardown_isolate();
    return g_fail == 0 ? 0 : 1;
}
