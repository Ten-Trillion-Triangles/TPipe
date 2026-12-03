#include "graalvm_abi.h"
#include <inttypes.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static graal_isolatethread_t* g_thread = NULL;

int main(void) {
    if (graal_create_isolate(NULL, NULL, &g_thread) != 0) {
        fprintf(stderr, "isolate failed\n");
        return 1;
    }

    if (TPipe_init(g_thread, NULL) != 0) { fprintf(stderr, "init failed\n"); return 1; }
    tpipe_handle_t m = TPipe_MultiConnector_create(g_thread);
    printf("m = %" PRIu64 "\n", m);
    tpipe_handle_t h = TPipe_MultiConnector_getP2pDescriptorHandle(g_thread, m);
    printf("getP2pDescriptorHandle = %" PRIu64 "\n", h);
    const char* err = TPipe_getLastError(g_thread);
    printf("last error: %s\n", err ? err : "(null)");

    TPipe_MultiConnector_release(g_thread, m);
    TPipe_shutdown(g_thread);
    graal_tear_down_isolate(g_thread);
    return 0;
}
