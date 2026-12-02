#include "graalvm_abi.h"

#include <stdio.h>
#include <string.h>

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

    tpipe_handle_t pipeline = TPipe_Pipeline_create(thread);
    check(pipeline != 0, "create empty Pipeline");
    if (pipeline == 0) {
        finish_runtime(thread);
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    check(TPipe_Pipeline_setName(thread, pipeline, "abi-pipeline") == TPIPE_OK,
          "set Pipeline name");
    char name[64] = {0};
    int name_size = (int)sizeof(name);
    check(TPipe_Pipeline_getName(thread, pipeline, name, &name_size) == TPIPE_OK &&
              strcmp(name, "abi-pipeline") == 0,
          "get Pipeline name");
    check(TPipe_Pipeline_canPause(thread, pipeline) == 0,
          "empty Pipeline cannot pause before pause points");

    check(TPipe_Pipeline_addAllJson(thread, pipeline, "[]") == TPIPE_OK,
          "addAllJson accepts an empty pipe list");
    check(TPipe_Pipeline_enablePipeTimeout(thread, pipeline, 1, 1234, 0, 2, 0) == TPIPE_OK,
          "enable Pipeline pipe timeout without callback");
    check(TPipe_Pipeline_enableStallDetector(thread, pipeline, "{}", 0) == TPIPE_OK,
          "enable Pipeline stall detector without callback");
    check(TPipe_Pipeline_init(thread, pipeline, 0) == TPIPE_OK,
          "initialize Pipeline without child pipes");
    check(TPipe_Pipeline_pause(thread, pipeline) == TPIPE_OK,
          "pause is a no-op when Pipeline pausing is disabled");

    char usage[512] = {0};
    int usage_size = (int)sizeof(usage);
    check(TPipe_Pipeline_getTokenUsageJson(thread, pipeline, usage, &usage_size) == TPIPE_OK &&
              usage[0] == '{',
          "get Pipeline token usage JSON");
    check(TPipe_Pipeline_getTotalInputTokens(thread, pipeline) == 0,
          "get Pipeline total input tokens before execution");
    check(TPipe_Pipeline_getTotalOutputTokens(thread, pipeline) == 0,
          "get Pipeline total output tokens before execution");

    check(TPipe_Pipeline_execute(thread, pipeline) == TPIPE_OK,
          "execute empty Pipeline preserves the no-provider path");
    char result_text[64] = {0};
    int result_size = (int)sizeof(result_text);
    check(TPipe_Pipeline_getResultText(thread, pipeline, result_text, &result_size) == TPIPE_OK &&
              strcmp(result_text, "") == 0,
          "read empty Pipeline execution result");

    result_size = (int)sizeof(result_text);
    int execute_text_status = TPipe_Pipeline_executeText(
        thread, pipeline, "text-input", result_text, &result_size);
    printf("INFO: executeText rc=%d size=%d text='%s'\n",
           execute_text_status, result_size, result_text);
    check(execute_text_status == TPIPE_OK && strcmp(result_text, "text-input") == 0,
          "executeText preserves text through an empty Pipeline");

    tpipe_handle_t content = TPipe_Content_create(thread);
    check(content != 0, "create Pipeline execution content");
    check(TPipe_Content_setText(thread, content, "multimodal-input") == TPIPE_OK,
          "set Pipeline execution content text");
    tpipe_handle_t output = TPipe_Pipeline_executeContent(thread, pipeline, content);
    check(output != 0, "executeContent returns an owned content handle");
    if (output != 0) {
        char output_text[64] = {0};
        int output_size = (int)sizeof(output_text);
        check(TPipe_Content_getText(thread, output, output_text, &output_size) == TPIPE_OK &&
                  strcmp(output_text, "multimodal-input") == 0,
              "executeContent preserves multimodal text through an empty Pipeline");
        check(TPipe_Content_release(thread, output) == TPIPE_OK,
              "release owned Pipeline execution result");
    }
    if (content != 0) {
        check(TPipe_Content_release(thread, content) == TPIPE_OK,
              "release Pipeline execution input");
    }

    check(TPipe_Pipeline_release(thread, pipeline) == TPIPE_OK,
          "release remaining-route Pipeline");
    int runtime_status = finish_runtime(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 && runtime_status ? 0 : 1;
}
