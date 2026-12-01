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

typedef int (*string_getter)(graal_isolatethread_t*, tpipe_handle_t, char*, int*);

static int read_string(
    graal_isolatethread_t* thread,
    string_getter getter,
    tpipe_handle_t handle,
    char* buffer,
    int capacity
) {
    int size = capacity;
    int status = getter(thread, handle, buffer, &size);
    if (status == TPIPE_OK && size >= 0 && size <= capacity) {
        return status;
    }
    buffer[0] = '\0';
    return status == TPIPE_OK ? TPIPE_ERR_BUFFER_TOO_SMALL : status;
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

    graal_tear_down_isolate(thread);
    return 1;
}

static void test_extended_fields(graal_isolatethread_t* thread, tpipe_handle_t config) {
    char value[1024];
    int int_value = -1;
    int has_value = -1;
    double double_value = -1.0;

    check(read_string(thread, TPipe_OpenRouterConfig_getReasoningEffort,
                      config, value, sizeof(value)) == TPIPE_OK &&
              strcmp(value, "null") == 0,
          "nullable reasoningEffort starts absent");
    check(TPipe_OpenRouterConfig_setReasoningEffort(thread, config, "high", 1) == TPIPE_OK,
          "set reasoningEffort");
    check(read_string(thread, TPipe_OpenRouterConfig_getReasoningEffort,
                      config, value, sizeof(value)) == TPIPE_OK &&
              strcmp(value, "high") == 0,
          "get reasoningEffort");
    check(TPipe_OpenRouterConfig_setReasoningEffort(thread, config, NULL, 0) == TPIPE_OK,
          "clear reasoningEffort");
    check(read_string(thread, TPipe_OpenRouterConfig_getReasoningEffort,
                      config, value, sizeof(value)) == TPIPE_OK &&
              strcmp(value, "null") == 0,
          "cleared reasoningEffort remains absent");

    check(TPipe_OpenRouterConfig_setCacheControl(thread, config, "ephemeral", 1) == TPIPE_OK,
          "set cacheControl");
    check(read_string(thread, TPipe_OpenRouterConfig_getCacheControl,
                      config, value, sizeof(value)) == TPIPE_OK &&
              strcmp(value, "ephemeral") == 0,
          "get cacheControl");
    check(TPipe_OpenRouterConfig_setServiceTier(thread, config, "priority", 1) == TPIPE_OK,
          "set serviceTier");
    check(read_string(thread, TPipe_OpenRouterConfig_getServiceTier,
                      config, value, sizeof(value)) == TPIPE_OK &&
              strcmp(value, "priority") == 0,
          "get serviceTier");
    check(TPipe_OpenRouterConfig_setSessionId(thread, config, "session-7", 1) == TPIPE_OK,
          "set sessionId");
    check(read_string(thread, TPipe_OpenRouterConfig_getSessionId,
                      config, value, sizeof(value)) == TPIPE_OK &&
              strcmp(value, "session-7") == 0,
          "get sessionId");
    check(TPipe_OpenRouterConfig_setVerbosity(thread, config, "verbose", 1) == TPIPE_OK,
          "set verbosity");
    check(read_string(thread, TPipe_OpenRouterConfig_getVerbosity,
                      config, value, sizeof(value)) == TPIPE_OK &&
              strcmp(value, "verbose") == 0,
          "get verbosity");
    check(TPipe_OpenRouterConfig_setUser(thread, config, "abi-user", 1) == TPIPE_OK,
          "set user");
    check(read_string(thread, TPipe_OpenRouterConfig_getUser,
                      config, value, sizeof(value)) == TPIPE_OK &&
              strcmp(value, "abi-user") == 0,
          "get user");

    check(TPipe_OpenRouterConfig_setLogprobs(thread, config, 1, 1) == TPIPE_OK,
          "set logprobs present");
    check(TPipe_OpenRouterConfig_getLogprobs(thread, config, &int_value, &has_value) == TPIPE_OK &&
              has_value == 1 && int_value == 1,
          "get present logprobs");
    check(TPipe_OpenRouterConfig_setLogprobs(thread, config, 0, 0) == TPIPE_OK,
          "clear logprobs");
    check(TPipe_OpenRouterConfig_getLogprobs(thread, config, &int_value, &has_value) == TPIPE_OK &&
              has_value == 0,
          "cleared logprobs reports absent");

    check(TPipe_OpenRouterConfig_setParallelToolCalls(thread, config, 0, 1) == TPIPE_OK,
          "set parallelToolCalls false");
    check(TPipe_OpenRouterConfig_getParallelToolCalls(thread, config, &int_value, &has_value) == TPIPE_OK &&
              has_value == 1 && int_value == 0,
          "get present false parallelToolCalls");
    check(TPipe_OpenRouterConfig_setStructuredOutputs(thread, config, 1, 1) == TPIPE_OK,
          "set structuredOutputs true");
    check(TPipe_OpenRouterConfig_getStructuredOutputs(thread, config, &int_value, &has_value) == TPIPE_OK &&
              has_value == 1 && int_value == 1,
          "get present structuredOutputs");

    check(TPipe_OpenRouterConfig_setTopLogprobs(thread, config, 9, 1) == TPIPE_OK,
          "set topLogprobs");
    check(TPipe_OpenRouterConfig_getTopLogprobs(thread, config, &int_value, &has_value) == TPIPE_OK &&
              has_value == 1 && int_value == 9,
          "get topLogprobs");
    check(TPipe_OpenRouterConfig_setTopK(thread, config, 17, 1) == TPIPE_OK,
          "set topK");
    check(TPipe_OpenRouterConfig_getTopK(thread, config, &int_value, &has_value) == TPIPE_OK &&
              has_value == 1 && int_value == 17,
          "get topK");
    check(TPipe_OpenRouterConfig_setMinP(thread, config, 0.15, 1) == TPIPE_OK,
          "set minP");
    check(TPipe_OpenRouterConfig_getMinP(thread, config, &double_value, &has_value) == TPIPE_OK &&
              has_value == 1 && double_value == 0.15,
          "get minP");
    check(TPipe_OpenRouterConfig_setTopA(thread, config, 0.25, 1) == TPIPE_OK,
          "set topA");
    check(TPipe_OpenRouterConfig_getTopA(thread, config, &double_value, &has_value) == TPIPE_OK &&
              has_value == 1 && double_value == 0.25,
          "get topA");
    check(TPipe_OpenRouterConfig_setRepetitionPenalty(thread, config, 1.35, 1) == TPIPE_OK,
          "set repetitionPenalty");
    check(TPipe_OpenRouterConfig_getRepetitionPenalty(thread, config, &double_value, &has_value) == TPIPE_OK &&
              has_value == 1 && double_value == 1.35,
          "get repetitionPenalty");

    check(TPipe_OpenRouterConfig_setProviderPreferencesJson(
              thread, config,
              "{\"order\":[\"anthropic\"],\"allow_fallbacks\":true,\"data_collection\":\"deny\",\"zdr\":true}",
              1) == TPIPE_OK,
          "set providerPreferences JSON");
    check(read_string(thread, TPipe_OpenRouterConfig_getProviderPreferencesJson,
                      config, value, sizeof(value)) == TPIPE_OK &&
              strstr(value, "\"anthropic\"") != NULL &&
              strstr(value, "\"allow_fallbacks\":true") != NULL &&
              strstr(value, "\"data_collection\":\"deny\"") != NULL &&
              strstr(value, "\"zdr\":true") != NULL,
          "get providerPreferences JSON round trip");
    check(TPipe_OpenRouterConfig_setProviderPreferencesJson(thread, config, "{bad", 1) != TPIPE_OK,
          "reject invalid providerPreferences JSON");
    check(read_string(thread, TPipe_OpenRouterConfig_getProviderPreferencesJson,
                      config, value, sizeof(value)) == TPIPE_OK &&
              strstr(value, "\"anthropic\"") != NULL,
          "invalid providerPreferences leaves prior value intact");
    check(TPipe_OpenRouterConfig_setProviderPreferencesJson(
              thread, config,
              "{\"order\":[17],\"allow_fallbacks\":true}",
              1) != TPIPE_OK,
          "reject providerPreferences wrong list element type");
    check(read_string(thread, TPipe_OpenRouterConfig_getProviderPreferencesJson,
                      config, value, sizeof(value)) == TPIPE_OK &&
              strstr(value, "\"anthropic\"") != NULL,
          "wrong providerPreferences type leaves prior value intact");

    check(TPipe_OpenRouterConfig_setPluginsJson(
              thread, config, "[{\"id\":\"web\",\"json_props\":{\"enabled\":true}}]", 1) == TPIPE_OK,
          "set plugins JSON");
    check(read_string(thread, TPipe_OpenRouterConfig_getPluginsJson,
                      config, value, sizeof(value)) == TPIPE_OK &&
              strstr(value, "\"id\":\"web\"") != NULL &&
              strstr(value, "\"enabled\":true") != NULL,
          "get plugins JSON round trip");
    check(TPipe_OpenRouterConfig_setPluginsJson(
              thread, config, "[{\"id\":17}]", 1) != TPIPE_OK,
          "reject plugins wrong id type");
    check(read_string(thread, TPipe_OpenRouterConfig_getPluginsJson,
                      config, value, sizeof(value)) == TPIPE_OK &&
              strstr(value, "\"id\":\"web\"") != NULL,
          "wrong plugins type leaves prior value intact");
    check(TPipe_OpenRouterConfig_setPluginsJson(thread, config, NULL, 0) == TPIPE_OK,
          "clear plugins JSON");
    check(read_string(thread, TPipe_OpenRouterConfig_getPluginsJson,
                      config, value, sizeof(value)) == TPIPE_OK &&
              strcmp(value, "null") == 0,
          "cleared plugins reports null");

    check(TPipe_OpenRouterConfig_setResponseFormatJson(
              thread, config, "{\"type\":\"json_schema\",\"jsonSchema\":{\"type\":\"object\"}}", 1) == TPIPE_OK,
          "set responseFormat JSON");
    check(read_string(thread, TPipe_OpenRouterConfig_getResponseFormatJson,
                      config, value, sizeof(value)) == TPIPE_OK &&
              strstr(value, "\"type\":\"json_schema\"") != NULL &&
              strstr(value, "\"jsonSchema\":{\"type\":\"object\"}") != NULL,
          "get responseFormat JSON round trip");
    check(TPipe_OpenRouterConfig_setResponseFormatJson(
              thread, config, "{\"type\":17}", 1) != TPIPE_OK,
          "reject responseFormat wrong type");
    check(read_string(thread, TPipe_OpenRouterConfig_getResponseFormatJson,
                      config, value, sizeof(value)) == TPIPE_OK &&
              strstr(value, "\"type\":\"json_schema\"") != NULL,
          "wrong responseFormat type leaves prior value intact");
    check(TPipe_OpenRouterConfig_setResponseFormatJson(thread, config, NULL, 0) == TPIPE_OK,
          "clear responseFormat JSON");
    check(read_string(thread, TPipe_OpenRouterConfig_getResponseFormatJson,
                      config, value, sizeof(value)) == TPIPE_OK &&
              strcmp(value, "null") == 0,
          "cleared responseFormat reports null");
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) {
        return 1;
    }

    check(TPipe_init(thread, NULL) == TPIPE_OK, "initialize TPipe");
    tpipe_handle_t config = TPipe_OpenRouterConfig_create(thread, "abi-openrouter-model", "abi-openrouter-key");
    check(config != 0, "create OpenRouter configuration");
    if (config != 0) {
        char value[1024];
        check(TPipe_OpenRouterConfig_getPipeCount(thread, config) == 2,
              "OpenRouter configuration default pipeCount");
        check(TPipe_OpenRouterConfig_setModel(thread, config, "abi-openrouter-updated") == TPIPE_OK,
              "set OpenRouter model before extended audit");
        check(read_string(thread, TPipe_OpenRouterConfig_getModel,
                          config, value, sizeof(value)) == TPIPE_OK &&
                  strcmp(value, "abi-openrouter-updated") == 0,
              "get updated OpenRouter model");
        test_extended_fields(thread, config);
        check(TPipe_OpenRouterConfig_setModel(thread, config, "   ") == TPIPE_OK,
              "set whitespace OpenRouter model");
        check(TPipe_OpenRouterConfig_validate(thread, config) == 0,
              "whitespace OpenRouter model fails validation");
        check(TPipe_OpenRouterConfig_setModel(thread, config, "abi-openrouter-updated") == TPIPE_OK,
              "restore OpenRouter model");
        check(TPipe_OpenRouterConfig_validate(thread, config) == 1,
              "restored OpenRouter configuration validates");
        check(TPipe_OpenRouterConfig_release(thread, config) == TPIPE_OK,
              "release OpenRouter configuration");
        check(TPipe_OpenRouterConfig_getPipeCount(thread, config) == TPIPE_ERR_INVALID_HANDLE,
              "released OpenRouter handle is stale");
    }

    return finish_runtime(thread) && failures == 0 ? 0 : 1;
}
