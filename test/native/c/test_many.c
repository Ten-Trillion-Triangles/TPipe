#include "graalvm_abi.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static graal_isolatethread_t* g_thread = NULL;

static int g_pass = 0;
static int g_fail = 0;

int main(void) {
    if (graal_create_isolate(NULL, NULL, &g_thread) != 0) {
        fprintf(stderr, "isolate failed\n");
        return 1;
    }

    /* Simulate the first 81 cycles of test_tpipe_abi.c by doing
     * 80 init/shutdown pairs, then 1 more init. */
    for (int i = 0; i < 80; i++) {
        if (TPipe_init(g_thread, NULL) != 0) {
            fprintf(stderr, "init %d failed\n", i);
            return 1;
        }
        if (TPipe_shutdown(g_thread) != 0) {
            fprintf(stderr, "shutdown %d failed\n", i);
            return 1;
        }
    }
    printf("80 init/shutdown pairs completed\n");

    if (TPipe_init(g_thread, NULL) != 0) {
        fprintf(stderr, "init 81 failed\n");
        return 1;
    }
    printf("init 81 ok\n");

    if (TPipe_shutdown(g_thread) != 0) {
        fprintf(stderr, "shutdown 81 failed\n");
        return 1;
    }
    printf("shutdown 81 ok\n");

    graal_tear_down_isolate(g_thread);
    printf("done\n");
    (void)g_pass; (void)g_fail;
    return 0;
}
