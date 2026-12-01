#include "graalvm_abi.h"

#include <stdio.h>
#include <string.h>

static int checks;
static int failures;

static void check(int condition, const char* description) {
    checks += 1;
    if (condition) printf("PASS: %s\n", description);
    else {
        printf("FAIL: %s\n", description);
        failures += 1;
    }
}

static int finish_runtime(graal_isolatethread_t* thread) {
    int shutdown_status = TPipe_shutdown(thread);
    check(shutdown_status == TPIPE_OK, "shutdown TPipe");
    if (shutdown_status != TPIPE_OK) return 0;
    int finalize_status = TPipe_finalize(thread);
    check(finalize_status == TPIPE_OK, "finalize TPipe");
    if (finalize_status != TPIPE_OK) return 0;
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");
    return teardown_status == 0;
}

static void check_content_text(
    graal_isolatethread_t* thread,
    tpipe_handle_t content,
    const char* expected,
    const char* description) {
    char text[256] = {0};
    int size = (int)sizeof(text);
    check(content != 0 && TPipe_Content_getText(thread, content, text, &size) == TPIPE_OK &&
              strcmp(text, expected) == 0,
          description);
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) return 1;

    int init_status = TPipe_init(thread, NULL);
    check(init_status == TPIPE_OK, "initialize TPipe");
    if (init_status != TPIPE_OK) {
        graal_tear_down_isolate(thread);
        return 1;
    }

    tpipe_handle_t input = TPipe_Content_create(thread);
    check(input != 0 && TPipe_Content_setText(thread, input, "container-input") == TPIPE_OK,
          "create shared container input");
    if (input == 0) {
        finish_runtime(thread);
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    tpipe_handle_t manifold = TPipe_Manifold_create(thread);
    check(manifold != 0, "create empty Manifold");
    if (manifold != 0) {
        check(TPipe_Manifold_executeContent(thread, manifold, input) == 0,
              "Manifold executeContent preserves missing-manager failure boundary");
        check(TPipe_Manifold_release(thread, manifold) == TPIPE_OK,
              "release empty Manifold");
    }

    tpipe_handle_t junction = TPipe_Junction_create(thread);
    check(junction != 0, "create empty Junction");
    if (junction != 0) {
        check(TPipe_Junction_executeContent(thread, junction, input) == 0,
              "Junction executeContent preserves missing-binding failure boundary");
        check(TPipe_Junction_conductDiscussionContent(thread, junction, input) == 0,
              "Junction conductDiscussionContent preserves missing-binding failure boundary");
        check(TPipe_Junction_conductWorkflowContent(thread, junction, input) == 0,
              "Junction conductWorkflowContent preserves discussion-only failure boundary");
        check(TPipe_Junction_release(thread, junction) == TPIPE_OK,
              "release empty Junction");
    }

    tpipe_handle_t splitter = TPipe_Splitter_create(thread);
    check(splitter != 0, "create empty Splitter");
    if (splitter != 0) {
        tpipe_handle_t result = TPipe_Splitter_executeContent(thread, splitter, input);
        check(result != 0, "Splitter executeContent returns owned content");
        if (result != 0) {
            check_content_text(thread, result, "",
                               "Splitter executeContent preserves empty fan-out result");
            check(TPipe_Content_release(thread, result) == TPIPE_OK,
                  "release Splitter executeContent result");
        }
        check(TPipe_Splitter_release(thread, splitter) == TPIPE_OK,
              "release empty Splitter");
    }

    tpipe_handle_t grid = TPipe_DistributionGrid_create(thread);
    check(grid != 0, "create uninitialized DistributionGrid");
    if (grid != 0) {
        tpipe_handle_t result = TPipe_DistributionGrid_executeContent(thread, grid, input);
        check(result != 0, "DistributionGrid executeContent returns boundary content");
        if (result != 0) {
            check_content_text(thread, result, "container-input",
                               "DistributionGrid executeContent preserves boundary input");
            check(TPipe_Content_release(thread, result) == TPIPE_OK,
                  "release DistributionGrid executeContent result");
        }
        check(TPipe_DistributionGrid_release(thread, grid) == TPIPE_OK,
              "release uninitialized DistributionGrid");
    }

    tpipe_handle_t station = TPipe_PumpStation_create(thread);
    check(station != 0, "create empty PumpStation");
    if (station != 0) {
        check(TPipe_PumpStation_executeContent(thread, station, input) == 0,
              "PumpStation executeContent preserves missing-dispatcher failure boundary");
        check(TPipe_PumpStation_release(thread, station) == TPIPE_OK,
              "release empty PumpStation");
    }

    check(TPipe_Content_release(thread, input) == TPIPE_OK,
          "release shared container input");
    finish_runtime(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
