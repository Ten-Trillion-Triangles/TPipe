#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/*
 * Exercises TPipe_DefaultsReasoning_Enums_normalize, which enumerates the
 * four Defaults reasoning enums (ReasoningMethod / ReasoningInjector /
 * ReasoningDepth / ReasoningDuration) through reflection so the C side can
 * list each enum's names and resolve a supplied name to its ordinal.
 */

static int checks;
static int failures;

static void check(int condition, const char* description) {
    ++checks;
    if (condition) {
        printf("PASS: %s\n", description);
    } else {
        printf("FAIL: %s\n", description);
        ++failures;
    }
}

static char* read_norm(graal_isolatethread_t* thread, const char* doc, const char* description) {
    int required = 0;
    int status = TPipe_DefaultsReasoning_Enums_normalize(thread, doc, NULL, &required);
    check(status == TPIPE_OK && required > 0, description);
    if (status != TPIPE_OK || required <= 0) {
        return NULL;
    }

    char* result = (char*) calloc((size_t) required, 1);
    check(result != NULL, "allocate normalize output buffer");
    if (result == NULL) {
        return NULL;
    }

    int capacity = required;
    status =
        TPipe_DefaultsReasoning_Enums_normalize(thread, doc, result, &capacity);
    check(status == TPIPE_OK && capacity == required,
          "read normalize output through sized C output buffer");
    if (status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) {
        return 1;
    }

    int init_status = TPipe_init(thread, NULL);
    check(init_status == TPIPE_OK, "initialize TPipe");
    if (init_status != TPIPE_OK) {
        graal_tear_down_isolate(thread);
        return 1;
    }

    /* Empty document: every enum enumerated, nothing resolved. */
    char* out = read_norm(thread, "{}", "query empty size");
    if (out != NULL) {
        check(strstr(out, "\"BestIdea\"") != NULL, "the first ReasoningMethod variant is enumerated");
        check(strstr(out, "\"SemanticDecompression\"") != NULL, "the last ReasoningMethod variant is enumerated");
        check(strstr(out, "\"AsContext\"") != NULL, "the last ReasoningInjector variant is enumerated");
        check(strstr(out, "\"High\"") != NULL, "the last ReasoningDepth variant is enumerated");
        check(strstr(out, "\"Long\"") != NULL, "the last ReasoningDuration variant is enumerated");
        check(strstr(out, "\"count\":8") != NULL, "ReasoningMethod reports its 8 variants");
        check(strstr(out, "\"resolvedOrdinal\":null") != NULL, "an omitted name yields a null ordinal");
        free(out);
    }

    /* Resolve each enum's name to its ordinal. */
    out = read_norm(
        thread,
        "{\"method\":\"ChainOfDraft\",\"depth\":\"High\",\"duration\":\"Long\",\"injector\":\"AsContext\"}",
        "query resolve size");
    if (out != NULL) {
        check(strstr(out, "\"resolvedName\":\"ChainOfDraft\"") != NULL, "the method name resolves to its ordinal");
        check(strstr(out, "\"resolvedName\":\"AsContext\"") != NULL, "the injector name resolves to its ordinal");
        /* The High depth ordinal (2) is asserted in its own block. */
        char* depthBlock = strstr(out, "\"depth\":{");
        check(depthBlock != NULL, "the depth block is present");
        if (depthBlock != NULL) {
            char* depthEnd = strstr(depthBlock, "\"duration\":{");
            check(depthEnd != NULL, "the depth block terminates before duration");
            if (depthEnd != NULL) {
                *depthEnd = '\0';
                check(strstr(depthBlock, "\"resolvedOrdinal\":2") != NULL, "High is the depth ordinal 2");
            }
        }
        free(out);
    }

    /* An unknown name does not resolve. */
    out = read_norm(thread, "{\"method\":\"Nope\"}", "query unknown-name size");
    if (out != NULL) {
        char* methodBlock = strstr(out, "\"method\":{");
        check(methodBlock != NULL, "the method block is present for an unknown name");
        if (methodBlock != NULL) {
            char* methodEnd = strstr(methodBlock, "\"injector\":{");
            check(methodEnd != NULL, "the method block terminates before injector");
            if (methodEnd != NULL) {
                *methodEnd = '\0';
                check(strstr(methodBlock, "\"resolvedOrdinal\":null") != NULL,
                      "an unknown name yields a null ordinal");
                check(strstr(methodBlock, "\"resolvedName\":null") != NULL,
                      "an unknown name yields a null name");
            }
        }
        free(out);
    }

    /* A null document rejects with NULL_ARGUMENT. */
    int size = 0;
    int rc = TPipe_DefaultsReasoning_Enums_normalize(thread, NULL, NULL, &size);
    check(rc == TPIPE_ERR_NULL_ARGUMENT, "a null document rejects with NULL_ARGUMENT");

    int shutdown_rc = TPipe_shutdown(thread);
    int finalize_rc = TPipe_finalize(thread);
    check(shutdown_rc == TPIPE_OK, "shutdown TPipe");
    check(finalize_rc == TPIPE_OK, "finalize TPipe");
    graal_tear_down_isolate(thread);

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
