#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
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
    if (shutdown_status != TPIPE_OK) {
        return 0;
    }
    int finalize_status = TPipe_finalize(thread);
    check(finalize_status == TPIPE_OK, "finalize TPipe");
    if (finalize_status != TPIPE_OK) {
        return 0;
    }
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");
    return teardown_status == 0;
}

static int json_route(
    int (*route)(graal_isolatethread_t*, tpipe_handle_t, const char*, char*, int*),
    graal_isolatethread_t* thread,
    tpipe_handle_t context,
    const char* request,
    char* output,
    int capacity) {
    int size = capacity;
    return route(thread, context, request, output, &size);
}

static void check_json_route(
    int (*route)(graal_isolatethread_t*, tpipe_handle_t, const char*, char*, int*),
    graal_isolatethread_t* thread,
    tpipe_handle_t context,
    const char* request,
    const char* expected,
    const char* description) {
    char output[4096] = {0};
    int status = json_route(route, thread, context, request, output, (int)sizeof(output));
    check(status == TPIPE_OK && (expected == NULL || strstr(output, expected) != NULL), description);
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

    const char* remote_mode_probe_key = "abi-remote-mode-presence-probe";
    check(TPipe_ContextBank_hasRemoteStorageMode(thread) == 0,
          "no keys are explicitly remote at startup");
    check(TPipe_ContextBank_setStorageMode(thread, remote_mode_probe_key, 4) == TPIPE_OK,
          "set an explicit remote storage mode");
    check(TPipe_ContextBank_hasRemoteStorageMode(thread) == 1,
          "report remote storage mode when any key is remote");
    check(TPipe_ContextBank_setStorageMode(thread, remote_mode_probe_key, 1) == TPIPE_OK &&
              TPipe_ContextBank_hasRemoteStorageMode(thread) == 0,
          "stop reporting remote storage after the key leaves remote mode");

    tpipe_handle_t context = TPipe_Context_create(thread);
    tpipe_handle_t settings = TPipe_TruncationSettings_create(thread);
    tpipe_handle_t budget = TPipe_TokenBudgetSettings_create(thread);
    check(context != 0, "create ContextWindow for remaining routes");
    check(settings != 0, "create TruncationSettings for remaining routes");
    check(budget != 0, "create TokenBudgetSettings for LoreBook accounting");
    if (context == 0 || settings == 0 || budget == 0) {
        if (budget != 0) TPipe_TokenBudgetSettings_release(thread, budget);
        if (settings != 0) TPipe_TruncationSettings_release(thread, settings);
        if (context != 0) TPipe_Context_release(thread, context);
        finish_runtime(thread);
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    check(TPipe_Context_addElement(thread, context, "dragon context element") == TPIPE_OK,
          "seed ContextWindow element");
    check(TPipe_Context_addLoreBook(thread, context, "dragon", "dragon lore value", 10) == TPIPE_OK,
          "seed ContextWindow lorebook");

    char request[512];
    snprintf(request, sizeof(request),
             "{\"settingsHandle\":%llu,\"text\":\"dragon\",\"maxTokens\":64}",
             (unsigned long long)settings);
    check_json_route(TPipe_Context_selectLoreBookContextWithSettingsJson, thread, context,
                     request, "dragon", "select lorebook context with settings");
    check_json_route(TPipe_Context_selectLoreBookContextWithSettingsSuspendJson, thread, context,
                     request, "dragon", "select lorebook context with settings suspend");

    check(TPipe_TruncationSettings_getLoreBookTokenAccounting(thread, settings) == 0,
          "default LoreBook accounting is ValueOnly");
    check(TPipe_TruncationSettings_setLoreBookTokenAccounting(thread, settings, -1) == -5,
          "reject negative LoreBook accounting ordinal");
    check(TPipe_TruncationSettings_setLoreBookTokenAccounting(thread, settings, 3) == -5,
          "reject out-of-range LoreBook accounting ordinal");
    check(TPipe_TokenBudgetSettings_getLoreBookTokenAccounting(thread, budget) == 0,
          "default token-budget LoreBook accounting is ValueOnly");
    check(TPipe_TokenBudgetSettings_setLoreBookTokenAccounting(thread, budget, 1) == TPIPE_OK &&
              TPipe_TokenBudgetSettings_getLoreBookTokenAccounting(thread, budget) == 1,
          "round-trip SerializedEntry policy through TokenBudgetSettings handle");
    check(TPipe_TokenBudgetSettings_setLoreBookTokenAccounting(thread, budget, 2) == TPIPE_OK &&
              TPipe_TokenBudgetSettings_getLoreBookTokenAccounting(thread, budget) == 2,
          "round-trip FullContextSerialized policy through TokenBudgetSettings handle");
    check(TPipe_TokenBudgetSettings_setLoreBookTokenAccounting(thread, budget, 3) == -5 &&
              TPipe_TokenBudgetSettings_getLoreBookTokenAccounting(thread, budget) == 2,
          "reject invalid token-budget LoreBook accounting ordinal without mutation");

    const char* metadataKey = "serialized-entry-key-with-intentionally-long-metadata";
    check(TPipe_Context_addLoreBookEntryJson(
              thread, context,
              "{\"key\":\"serialized-entry-key-with-intentionally-long-metadata\","
              "\"value\":\"lore\",\"weight\":10,\"aliasKeys\":[\"long-alias-one\",\"long-alias-two\"]}") == TPIPE_OK,
          "seed LoreBook entry with metadata overhead");
    const int value_tokens = TPipe_Dictionary_countTokens(thread, "lore", settings);
    check(value_tokens > 0, "count LoreBook value tokens through Dictionary ABI");
    snprintf(request, sizeof(request),
             "{\"settingsHandle\":%llu,\"text\":\"%s\",\"maxTokens\":%d}",
             (unsigned long long)settings, metadataKey, value_tokens);
    check_json_route(TPipe_Context_selectLoreBookContextWithSettingsJson, thread, context,
                     request, metadataKey, "ValueOnly keeps entry that fits by value cost");
    check(TPipe_TruncationSettings_setLoreBookTokenAccounting(thread, settings, 1) == TPIPE_OK,
          "select SerializedEntry accounting policy");
    check_json_route(TPipe_Context_selectLoreBookContextWithSettingsJson, thread, context,
                     request, "[]", "SerializedEntry rejects metadata cost above budget");
    check_json_route(TPipe_Context_selectLoreBookContextWithSettingsSuspendJson, thread, context,
                     request, "[]", "suspend SerializedEntry route rejects metadata overflow");
    check(TPipe_TruncationSettings_setLoreBookTokenAccounting(thread, settings, 2) == TPIPE_OK,
          "select FullContextSerialized accounting policy");
    check_json_route(TPipe_Context_selectLoreBookContextWithSettingsJson, thread, context,
                     request, "[]", "FullContextSerialized rejects JSON framing above budget");
    check(TPipe_TruncationSettings_setLoreBookTokenAccounting(thread, settings, 0) == TPIPE_OK,
          "restore ValueOnly policy for remaining route checks");

    check_json_route(TPipe_Context_findLoreBookEntryJson, thread, context,
                     "{\"key\":\"dragon\"}", "dragon lore value",
                     "find lorebook entry JSON");

    check(TPipe_Context_isContextLocked(thread, context) == 0,
          "report unlocked ContextWindow state");
    check_json_route(TPipe_Context_getLockedKeysJson, thread, context,
                     "{}", "[]", "get empty locked-key set JSON");
    check(TPipe_Context_canSelectLoreBookKeySuspend(thread, context, "dragon") == 1,
          "suspend lorebook key selection accepts unlocked key");

    check(TPipe_Context_cleanLorebookJson(
              thread, context, "{\"bannedChars\":\"#\",\"replaceBannedCharWith\":\"_\"}") == TPIPE_OK,
          "clean lorebook with explicit replacement policy");

    check(TPipe_Context_truncateContextElementsJson(
              thread, context,
              "{\"maxTokens\":64,\"multiplyWindowSizeBy\":1,\"truncateSettings\":0}") == TPIPE_OK,
          "truncate context elements JSON route");

    snprintf(request, sizeof(request),
             "{\"settingsHandle\":%llu,\"text\":\"dragon\",\"totalTokenBudget\":64,"
             "\"truncateSettings\":0,\"fillMode\":false,\"fillAndSplitMode\":false}",
             (unsigned long long)settings);
    check(TPipe_Context_selectAndTruncateContextJson(thread, context, request) == TPIPE_OK,
          "select and truncate context with settings");
    check(TPipe_Context_selectAndTruncateContextSuspendJson(thread, context, request) == TPIPE_OK,
          "select and truncate context with settings suspend");

    check_json_route(TPipe_Context_combineAndTruncateAsStringJson, thread, context,
                     "{\"text\":\"dragon\",\"totalTokenBudget\":64,\"multiplyWindowSizeBy\":1,\"truncateSettings\":0}",
                     "dragon", "combine and truncate context as string");

    snprintf(request, sizeof(request),
             "{\"settingsHandle\":%llu,\"text\":\"dragon\",\"tokenBudget\":64,"
             "\"truncateMethod\":0,\"multiplyBy\":1,\"fillMode\":false}",
             (unsigned long long)settings);
    check_json_route(TPipe_Context_combineAndTruncateAsStringWithSettingsJson, thread, context,
                     request, "dragon", "combine and truncate with settings");
    check_json_route(TPipe_Context_combineAndTruncateAsStringWithSettingsSuspendJson, thread, context,
                     request, "dragon", "combine and truncate with settings suspend");

    snprintf(request, sizeof(request),
             "{\"settingsHandle\":%llu,\"text\":\"dragon\",\"maxTokens\":64}",
             (unsigned long long)settings);
    check_json_route(TPipe_Context_selectAndFillLoreBookContextWithSettingsJson, thread, context,
                     request, "[", "select and fill lorebook with settings");
    check_json_route(TPipe_Context_selectAndFillLoreBookContextWithSettingsSuspendJson, thread, context,
                     request, "[", "select and fill lorebook with settings suspend");
    check_json_route(TPipe_Context_selectConverseHistoryLoreBookContextJson, thread, context,
                     "{\"maxTokens\":64}", "[", "select converse-history lorebook context");

    snprintf(request, sizeof(request),
             "{\"settingsHandle\":%llu,\"tokenBudget\":64,\"truncateMethod\":0,\"multiplyBy\":1}",
             (unsigned long long)settings);
    check(TPipe_Context_truncateConverseHistoryWithObjectJson(thread, context, request) == TPIPE_OK,
          "truncate converse history with settings object");
    check(TPipe_Context_truncateConverseHistoryJson(
              thread, context,
              "{\"maxTokens\":64,\"multiplyWindowSizeBy\":1,\"truncateSettings\":0}") == TPIPE_OK,
          "truncate converse history with raw settings");

    check(TPipe_Context_addLoreBookEntryWithObjectJson(
              thread, context,
              "{\"loreBook\":{\"key\":\"object-key\",\"value\":\"object-value\",\"weight\":9,"
              "\"linkedKeys\":[],\"aliasKeys\":[],\"requiredKeys\":[]}}") == TPIPE_OK,
          "add lorebook entry through object JSON overload");
    check_json_route(TPipe_Context_findLoreBookEntryJson, thread, context,
                     "{\"key\":\"object-key\"}", "object-value",
                     "find object-overload lorebook entry");

    check(TPipe_Context_isEmpty(thread, context) == 0,
          "report nonempty ContextWindow before clear");
    check(TPipe_Context_clear(thread, context) == TPIPE_OK,
          "clear ContextWindow through original method");
    check(TPipe_Context_isEmpty(thread, context) == 1,
          "report empty ContextWindow after clear");

    check(TPipe_TokenBudgetSettings_release(thread, budget) == TPIPE_OK,
          "release LoreBook accounting TokenBudgetSettings");
    check(TPipe_TruncationSettings_release(thread, settings) == TPIPE_OK,
          "release ContextWindow truncation settings");
    check(TPipe_Context_release(thread, context) == TPIPE_OK,
          "release remaining-route ContextWindow");
    int runtime_status = finish_runtime(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 && runtime_status ? 0 : 1;
}
