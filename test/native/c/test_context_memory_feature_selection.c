#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static int checks;
static int failures;

static void check(int condition, const char* description) {
    checks += 1;
    if (condition) {
        printf("PASS: %s\n", description);
    } else {
        printf("FAIL: %s\n", description);
        failures += 1;
    }
}

static char* read_bank_json(graal_isolatethread_t* thread, int (*getter)(graal_isolatethread_t*, char*, int*), int* status) {
    int required = 0;
    *status = getter(thread, NULL, &required);
    if (*status != TPIPE_OK || required <= 0) return NULL;
    char* json = (char*)calloc((size_t)required, sizeof(char));
    if (json == NULL) {
        *status = TPIPE_ERR_UNKNOWN;
        return NULL;
    }
    *status = getter(thread, json, &required);
    if (*status != TPIPE_OK) {
        free(json);
        return NULL;
    }
    return json;
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    check(graal_create_isolate(NULL, NULL, &thread) == 0 && thread != NULL, "create isolate");
    if (thread == NULL) return 1;
    check(TPipe_init(thread, NULL) == TPIPE_OK, "initialize TPipe");

    tpipe_handle_t context = TPipe_Context_create(thread);
    check(context != 0, "create ContextWindow");
    check(TPipe_Context_addElement(thread, context, "original-element") == TPIPE_OK,
          "add ContextWindow element");
    check(TPipe_Context_addLoreBook(thread, context, "original-key", "original-value", 7) == TPIPE_OK,
          "add LoreBook entry");

    tpipe_handle_t copy = TPipe_Context_copyJson(thread, context, "{\"isInitialized\":false}");
    check(copy != 0, "invoke generated ContextWindow.copy through ABI");
    check(TPipe_Context_setLoreBookValue(thread, context, "original-key", "mutated-original") == TPIPE_OK,
          "mutate original after copy");
    if (copy != 0) {
        check(TPipe_Context_getLoreBookKeyCount(thread, copy) == 0 &&
              TPipe_Context_getElementCount(thread, copy) == 0,
              "generated ContextWindow.copy preserves JVM body-property semantics");
    }

    tpipe_handle_t minibank = TPipe_MiniBank_create(thread);
    tpipe_handle_t page = TPipe_Context_create(thread);
    check(minibank != 0 && page != 0, "create MiniBank and page");
    if (page != 0) {
        check(TPipe_Context_addElement(thread, page, "banked-element") == TPIPE_OK,
              "populate MiniBank page");
        check(TPipe_MiniBank_addPage(thread, minibank, "selected-page", page) == TPIPE_OK,
              "move page into MiniBank");
        check(TPipe_MiniBank_getPageCount(thread, minibank) == 1,
              "MiniBank page count");
        tpipe_handle_t retained = TPipe_MiniBank_getPage(thread, minibank, "selected-page");
        check(retained != 0 && TPipe_Context_getElementCount(thread, retained) == 1,
              "retrieve retained MiniBank page");
        if (retained != 0) check(TPipe_Context_release(thread, retained) == TPIPE_OK,
                                 "release retrieved MiniBank page");
    }

    const char* bank_key = "abi-context-memory-selection";
    const char* bank_context =
        "{\"loreBookKeys\":{\"Sapphire\":{\"key\":\"Sapphire\",\"value\":\"bank-value\",\"weight\":8}},"
        "\"contextElements\":[\"bank-element\"],\"converseHistory\":{},\"version\":1}";
    check(TPipe_ContextBank_emplaceJson(thread, bank_key, bank_context, 0, 1) == TPIPE_OK,
          "emplace ContextBank page");
    check(TPipe_ContextBank_contextWindowExists(thread, bank_key) == 1,
          "ContextBank page exists");
    int bank_status = 0;
    char* bank_json = NULL;
    int bank_json_size = 0;
    check(TPipe_ContextBank_getContextJson(thread, bank_key, NULL, &bank_json_size) == TPIPE_OK && bank_json_size > 0,
          "query ContextBank JSON size");
    if (bank_json_size > 0) {
        bank_json = (char*)calloc((size_t)bank_json_size, sizeof(char));
        bank_status = TPipe_ContextBank_getContextJson(thread, bank_key, bank_json, &bank_json_size);
    }
    check(bank_status == TPIPE_OK && bank_json != NULL && strstr(bank_json, "bank-element") != NULL,
          "read ContextBank page JSON");
    free(bank_json);
    char* page_keys = read_bank_json(thread, TPipe_ContextBank_getPageKeysJson, &bank_status);
    check(bank_status == TPIPE_OK && page_keys != NULL && strstr(page_keys, bank_key) != NULL,
          "list ContextBank page keys");
    free(page_keys);

    check(TPipe_ContextLock_addLock(thread, bank_key, "", 1) == TPIPE_OK,
          "lock ContextBank page");
    check(TPipe_ContextLock_isPageLocked(thread, bank_key) == 1,
          "observe ContextBank page lock");
    check(TPipe_ContextLock_removeLock(thread, bank_key) == TPIPE_OK,
          "remove ContextBank page lock");

    tpipe_handle_t introspection = TPipe_MemoryIntrospectionConfig_create(thread);
    check(introspection != 0, "create memory introspection config");
    if (introspection != 0) {
        check(TPipe_MemoryIntrospectionConfig_addPageKey(thread, introspection, bank_key) == TPIPE_OK,
              "scope memory introspection to ContextBank page");
        check(TPipe_MemoryIntrospectionConfig_setAllowRead(thread, introspection, 1) == TPIPE_OK,
              "enable scoped memory read");
        check(TPipe_MemoryIntrospection_canRead(thread, bank_key) == 0,
              "unscoped memory read remains denied");
        check(TPipe_MemoryIntrospectionConfig_release(thread, introspection) == TPIPE_OK,
              "release memory introspection config");
    }

    check(TPipe_ContextBank_deleteKey(thread, bank_key, 1) == TPIPE_OK,
          "delete ContextBank page");
    if (copy != 0) check(TPipe_Context_release(thread, copy) == TPIPE_OK, "release copied ContextWindow");
    if (context != 0) check(TPipe_Context_release(thread, context) == TPIPE_OK, "release original ContextWindow");
    if (minibank != 0) check(TPipe_MiniBank_release(thread, minibank) == TPIPE_OK, "release MiniBank");
    check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
    check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    check(graal_tear_down_isolate(thread) == 0, "tear down isolate");
    printf("SUMMARY: %d checks, %d failures\n", checks, failures);
    return failures == 0 ? 0 : 1;
}
