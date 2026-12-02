#include "graalvm_abi.h"

#include <stdio.h>
#include <string.h>

static int failures = 0;
static int checks = 0;

static void check(int condition, const char* description) {
    checks += 1;
    if (condition) {
        printf("PASS: %s\n", description);
    } else {
        printf("FAIL: %s\n", description);
        failures += 1;
    }
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) {
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    check(TPipe_init(thread, NULL) == 0, "initialize TPipe");

    /* Pipeline is itself a P2PInterface and exposes its original Pipeline object. */
    tpipe_handle_t pipeline = TPipe_Pipeline_create(thread);
    check(pipeline != 0, "create Pipeline implementing P2PInterface");
    if (pipeline != 0) {
        tpipe_handle_t parent = TPipe_Pipeline_create(thread);
        check(parent != 0, "create concrete P2P parent Pipeline");
        check(TPipe_P2PInterface_setParentInterfaceHandle(thread, pipeline, parent) == 0,
              "assign Pipeline parent through generic P2P contract");
        check(TPipe_P2PInterface_getParentP2PInterfaceHandle(thread, pipeline) == parent,
              "parent getter preserves the matching concrete Pipeline handle");
        check(TPipe_Pipeline_release(thread, parent) == 0,
              "release original parent handle while child retains object");
        tpipe_handle_t rematerialized_parent =
            TPipe_P2PInterface_getParentP2PInterfaceHandle(thread, pipeline);
        check(rematerialized_parent != 0 && rematerialized_parent != parent,
              "parent getter rematerializes released target with a live handle");
        check(TPipe_Pipeline_setName(thread, rematerialized_parent, "rematerialized-parent") == 0,
              "rematerialized parent handle remains usable as a Pipeline");
        check(TPipe_Pipeline_release(thread, rematerialized_parent) == 0,
              "release rematerialized parent handle");

        check(TPipe_Pipeline_setName(thread, pipeline, "abi-pipeline-handle") == 0,
              "set original Pipeline name");
        check(TPipe_P2PInterface_getPipelineCount(thread, pipeline) == 1,
              "count pipelines through generic P2PInterface");

        tpipe_handle_t listed = TPipe_P2PInterface_getPipelineHandleAt(thread, pipeline, 0);
        check(listed == pipeline,
              "indexed listing returns the existing handle to the original Pipeline");
        check(TPipe_P2PInterface_getPipelineHandleAt(thread, pipeline, -1) == 0,
              "negative pipeline index returns null handle");
        check(TPipe_P2PInterface_getPipelineHandleAt(thread, pipeline, 1) == 0,
              "out-of-range pipeline index returns null handle");

        char names[256] = {0};
        int names_size = (int)sizeof(names);
        int names_status = TPipe_P2PInterface_getPipelinesFromInterfaceJson(
            thread, pipeline, names, &names_size);
        check(names_status == 0 && strstr(names, "abi-pipeline-handle") != NULL,
              "JSON convenience route observes mutation through the returned handle");

        check(TPipe_Pipeline_release(thread, pipeline) == 0,
              "release the single shared Pipeline handle once");
    }

    check(TPipe_shutdown(thread) == 0, "shutdown TPipe");
    check(TPipe_finalize(thread) == 0, "finalize TPipe");
    graal_tear_down_isolate(thread);

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
