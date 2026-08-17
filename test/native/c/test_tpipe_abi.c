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
            printf("  FAIL  %-50s rc=%d (expected %d)  err=%s\n",                     \
                   #call, _rc, (expected_rc), TPipe_getLastError());                  \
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
            printf("  FAIL  %-50s value=0  err=%s\n", #call, TPipe_getLastError());   \
        }                                                                             \
    } while (0)

#define EXPECT_STR_EQ(call, expected)                                                 \
    do {                                                                              \
        char _buf[256];                                                               \
        int _sz = (int)sizeof(_buf);                                                  \
        int _rc = (call)(_buf, &_sz);                                                 \
        if (_rc == TPIPE_OK && strcmp(_buf, (expected)) == 0) {                        \
            g_pass++;                                                                 \
            printf("  PASS  %-50s = \"%s\"\n", #call, _buf);                          \
        } else {                                                                      \
            g_fail++;                                                                 \
            printf("  FAIL  %-50s rc=%d str=\"%s\" (expected \"%s\")  err=%s\n",     \
                   #call, _rc, _buf, (expected), TPipe_getLastError());               \
        }                                                                             \
    } while (0)

/*============================================= Tests ===============================================*/

static void test_lifecycle(void) {
    printf("\n[lifecycle]\n");
    EXPECT_RC(TPipe_init(NULL), TPIPE_OK);
    EXPECT_RC(TPipe_isInitialized(), 1);
    const char* v = TPipe_getVersion();
    printf("  info  version: %s\n", v ? v : "(null)");
    const char* caps = TPipe_getCapabilities();
    printf("  info  capabilities: %.120s%s\n",
           caps ? caps : "(null)",
           (caps && strlen(caps) > 120) ? "..." : "");
    EXPECT_RC(TPipe_init(NULL), TPIPE_ERR_ALREADY_INITIALIZED);
    EXPECT_RC(TPipe_shutdown(), TPIPE_OK);
    EXPECT_RC(TPipe_isInitialized(), 0);
}

static void test_callback_bridge(void) {
    printf("\n[callback bridge]\n");
    EXPECT_RC(TPipe_init(NULL), TPIPE_OK);

    /* Try to register a function pointer. The function signature is irrelevant
     * here; we're just verifying the registration round-trips. */
    static int dummy_target = 0;
    void (*fn)(void) = (void (*)(void))&dummy_target;
    tpipe_callback_token_t token = TPipe_RegisterLambda(
        TPIPE_CALLBACK_KIND_STREAMING_TEXT, fn, NULL);
    EXPECT_NONZERO(token);

    int rc = TPipe_ReleaseLambda(token);
    if (rc == 1) {
        g_pass++;
        printf("  PASS  %-50s rc=1\n", "TPipe_ReleaseLambda(token)");
    } else {
        g_fail++;
        printf("  FAIL  %-50s rc=%d\n", "TPipe_ReleaseLambda(token)", rc);
    }

    /* Re-releasing a released token should return 0 (not found). */
    rc = TPipe_ReleaseLambda(token);
    if (rc == 0) {
        g_pass++;
        printf("  PASS  %-50s rc=0\n", "TPipe_ReleaseLambda(re-releasing released)");
    } else {
        g_fail++;
        printf("  FAIL  %-50s rc=%d\n", "TPipe_ReleaseLambda(re-releasing released)", rc);
    }

    EXPECT_RC(TPipe_shutdown(), TPIPE_OK);
}

static void test_pipe_lifecycle(void) {
    printf("\n[pipe]\n");
    EXPECT_RC(TPipe_init(NULL), TPIPE_OK);

    tpipe_handle_t pipe = TPipe_Pipe_create();
    EXPECT_NONZERO(pipe);

    EXPECT_RC(TPipe_Pipe_setName(pipe, "test-pipe"), TPIPE_OK);
    {
        char buf[64];
        int sz = (int)sizeof(buf);
        int rc = TPipe_Pipe_getName(pipe, buf, &sz);
        if (rc == TPIPE_OK && strcmp(buf, "test-pipe") == 0) {
            g_pass++;
            printf("  PASS  %-50s = \"%s\"\n", "TPipe_Pipe_getName(pipe)", buf);
        } else {
            g_fail++;
            printf("  FAIL  %-50s rc=%d str=\"%s\"\n", "TPipe_Pipe_getName(pipe)", rc, buf);
        }
    }

    /* Size-query protocol: pass NULL, get required size back. */
    {
        int sz = 0;
        int rc = TPipe_Pipe_getName(pipe, NULL, &sz);
        if (rc == TPIPE_OK && sz > 0) {
            g_pass++;
            printf("  PASS  %-50s size=%d\n", "TPipe_Pipe_getName(NULL)", sz);
        } else {
            g_fail++;
            printf("  FAIL  %-50s rc=%d size=%d\n", "TPipe_Pipe_getName(NULL)", rc, sz);
        }
    }

    /* Buffer-too-small protocol: pass a too-small buffer, get BUFFER_TOO_SMALL. */
    {
        char tiny[2];
        int sz = (int)sizeof(tiny);
        int rc = TPipe_Pipe_getName(pipe, tiny, &sz);
        if (rc == TPIPE_ERR_BUFFER_TOO_SMALL && sz > 0) {
            g_pass++;
            printf("  PASS  %-50s rc=%d required=%d\n", "TPipe_Pipe_getName(tiny)", rc, sz);
        } else {
            g_fail++;
            printf("  FAIL  %-50s rc=%d size=%d\n", "TPipe_Pipe_getName(tiny)", rc, sz);
        }
    }

    EXPECT_RC(TPipe_Pipe_setSystemPrompt(pipe, "You are a helpful assistant."), TPIPE_OK);
    EXPECT_RC(TPipe_Pipe_setUserPrompt(pipe, "Hello, world."), TPIPE_OK);

    /* Note: pipe execute() will return a non-OK code at cycle 1 because the pipe
     * has no provider configured. We just verify the call doesn't crash. */
    int rc = TPipe_Pipe_execute(pipe);
    printf("  info  TPipe_Pipe_execute returned %d (expected non-OK, no provider)\n", rc);

    EXPECT_RC(TPipe_Pipe_release(pipe), TPIPE_OK);

    /* Releasing a released handle should return INVALID_HANDLE. */
    EXPECT_RC(TPipe_Pipe_release(pipe), TPIPE_ERR_INVALID_HANDLE);

    EXPECT_RC(TPipe_shutdown(), TPIPE_OK);
}

static void test_pipeline_lifecycle(void) {
    printf("\n[pipeline]\n");
    EXPECT_RC(TPipe_init(NULL), TPIPE_OK);

    tpipe_handle_t p1 = TPipe_Pipe_create();
    tpipe_handle_t p2 = TPipe_Pipe_create();
    EXPECT_NONZERO(p1);
    EXPECT_NONZERO(p2);

    tpipe_handle_t pipe = TPipe_Pipeline_create();
    EXPECT_NONZERO(pipe);

    EXPECT_RC(TPipe_Pipeline_setName(pipe, "two-step"), TPIPE_OK);
    EXPECT_RC(TPipe_Pipeline_add(pipe, p1), TPIPE_OK);
    EXPECT_RC(TPipe_Pipeline_add(pipe, p2), TPIPE_OK);

    /* Adding an invalid pipe handle should return INVALID_HANDLE. */
    EXPECT_RC(TPipe_Pipeline_add(pipe, 0xdeadbeefL), TPIPE_ERR_INVALID_HANDLE);

    EXPECT_RC(TPipe_Pipeline_release(pipe), TPIPE_OK);
    EXPECT_RC(TPipe_Pipe_release(p1), TPIPE_OK);
    EXPECT_RC(TPipe_Pipe_release(p2), TPIPE_OK);

    EXPECT_RC(TPipe_shutdown(), TPIPE_OK);
}

/*============================================= Main ================================================*/

int main(void) {
    printf("TPipe GraalVM Native ABI — cycle 1 smoke test\n");
    printf("ABI version: %s\n", TPIPE_ABI_VERSION);

    test_lifecycle();
    test_callback_bridge();
    test_pipe_lifecycle();
    test_pipeline_lifecycle();

    printf("\n========================================\n");
    printf("Pass: %d   Fail: %d\n", g_pass, g_fail);
    printf("========================================\n");

    return g_fail == 0 ? 0 : 1;
}
