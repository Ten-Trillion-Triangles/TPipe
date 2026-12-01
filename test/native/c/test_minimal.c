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
    printf("isolate ok\n");

    /* Cycle 80: pipeline lifecycle */
    if (TPipe_init(g_thread, NULL) != 0) { fprintf(stderr, "init1 failed\n"); return 1; }
    printf("init1 ok\n");
    tpipe_handle_t pipeline = TPipe_Pipeline_create(g_thread);
    printf("pipeline=%" PRIu64 "\n", pipeline);
    TPipe_Pipeline_setUpdateGlobalContext(g_thread, pipeline, 1);
    TPipe_Pipeline_setPipelineContainer(g_thread, pipeline, "marker");
    TPipe_Pipeline_clearPipeMetadata(g_thread, pipeline);
    if (TPipe_Pipeline_release(g_thread, pipeline) != 0) { fprintf(stderr, "release failed\n"); return 1; }
    printf("release ok\n");
    if (TPipe_shutdown(g_thread) != 0) { fprintf(stderr, "shutdown failed\n"); return 1; }
    printf("shutdown ok\n");

    /* Cycle 81: manifold lifecycle */
    if (TPipe_init(g_thread, NULL) != 0) { fprintf(stderr, "init2 failed\n"); return 1; }
    printf("init2 ok\n");
    tpipe_handle_t m = TPipe_Manifold_create(g_thread);
    printf("manifold=%" PRIu64 "\n", m);
    TPipe_Manifold_release(g_thread, m);
    printf("manifold release ok\n");
    TPipe_shutdown(g_thread);
    printf("shutdown2 ok\n");

    graal_tear_down_isolate(g_thread);
    printf("done\n");
    return 0;
}
