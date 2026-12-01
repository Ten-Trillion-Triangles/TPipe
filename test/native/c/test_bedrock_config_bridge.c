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

static int read_string(
    graal_isolatethread_t* thread,
    int (*getter)(graal_isolatethread_t*, tpipe_handle_t, char*, int*),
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

static int is_handle_error(tpipe_handle_t handle) {
    return handle == 0 ||
           handle == (tpipe_handle_t)(int64_t)TPIPE_ERR_UNKNOWN ||
           handle == (tpipe_handle_t)(int64_t)TPIPE_ERR_INVALID_HANDLE ||
           handle == (tpipe_handle_t)(int64_t)TPIPE_ERR_INVALID_ARGUMENT ||
           handle == (tpipe_handle_t)(int64_t)TPIPE_ERR_OUT_OF_MEMORY ||
           handle == (tpipe_handle_t)(int64_t)TPIPE_ERR_FEATURE_DISABLED;
}

static int finish_runtime(graal_isolatethread_t* thread) {
    int shutdown_status = TPipe_shutdown(thread);
    check(shutdown_status == TPIPE_OK, "shutdown TPipe");
    if (shutdown_status != TPIPE_OK) {
        printf("Skipping isolate teardown because TPipe_shutdown failed.\n");
        return 0;
    }

    int finalize_status = TPipe_finalize(thread);
    check(finalize_status == TPIPE_OK, "finalize TPipe");
    if (finalize_status != TPIPE_OK) {
        printf("Skipping isolate teardown because TPipe_finalize failed.\n");
        return 0;
    }

    graal_tear_down_isolate(thread);
    return 1;
}

static void test_provider_configuration_validation(graal_isolatethread_t* thread) {
    tpipe_handle_t ollama = TPipe_OllamaConfig_create(thread, "abi-ollama-test-model");
    check(!is_handle_error(ollama), "create OllamaConfiguration");
    if (!is_handle_error(ollama)) {
        check(TPipe_OllamaConfig_validate(thread, ollama) == 1,
              "valid OllamaConfiguration passes validation");
        check(TPipe_OllamaConfig_validate(thread, 0) == TPIPE_ERR_INVALID_HANDLE,
              "OllamaConfig validation rejects null handle");
        check(TPipe_OllamaConfig_validate(thread, UINT64_C(0xdeadbeef)) == TPIPE_ERR_INVALID_HANDLE,
              "OllamaConfig validation rejects invalid handle");

        tpipe_handle_t wrong_kind = TPipe_BedrockConfig_create(thread, "us-east-1", "abi-bedrock-wrong-kind");
        check(!is_handle_error(wrong_kind), "create wrong-kind provider configuration for Ollama validation");
        if (!is_handle_error(wrong_kind)) {
            check(TPipe_OllamaConfig_validate(thread, wrong_kind) == TPIPE_ERR_INVALID_HANDLE,
                  "OllamaConfig validation rejects wrong handle kind");
            check(TPipe_BedrockConfig_release(thread, wrong_kind) == TPIPE_OK,
                  "release wrong-kind provider configuration");
        }

        check(TPipe_OllamaConfig_setModel(thread, ollama, "   ") == TPIPE_OK,
              "set whitespace-only Ollama model");
        check(TPipe_OllamaConfig_validate(thread, ollama) == 0,
              "whitespace-only Ollama model fails validation");
        check(TPipe_OllamaConfig_setModel(thread, ollama, "abi-ollama-test-model") == TPIPE_OK,
              "restore Ollama model after validation boundary");

        check(TPipe_OllamaConfig_setHost(thread, ollama, "   ") == TPIPE_OK,
              "set whitespace-only Ollama host");
        check(TPipe_OllamaConfig_validate(thread, ollama) == 0,
              "whitespace-only Ollama host fails validation");
        check(TPipe_OllamaConfig_setHost(thread, ollama, "localhost") == TPIPE_OK,
              "restore Ollama host after validation boundary");

        check(TPipe_OllamaConfig_setPort(thread, ollama, 0) == TPIPE_OK,
              "set zero Ollama port");
        check(TPipe_OllamaConfig_validate(thread, ollama) == 0,
              "zero Ollama port fails validation");
        check(TPipe_OllamaConfig_setPort(thread, ollama, -1) == TPIPE_OK,
              "set negative Ollama port");
        check(TPipe_OllamaConfig_validate(thread, ollama) == 0,
              "negative Ollama port fails validation");
        check(TPipe_OllamaConfig_setPort(thread, ollama, 11434) == TPIPE_OK,
              "restore Ollama port after validation boundaries");

        check(TPipe_OllamaConfig_setPipeCount(thread, ollama, 0) == TPIPE_OK,
              "set zero Ollama pipe count");
        check(TPipe_OllamaConfig_validate(thread, ollama) == 0,
              "zero Ollama pipe count fails validation");
        check(TPipe_OllamaConfig_setPipeCount(thread, ollama, -1) == TPIPE_OK,
              "set negative Ollama pipe count");
        check(TPipe_OllamaConfig_validate(thread, ollama) == 0,
              "negative Ollama pipe count fails validation");
        check(TPipe_OllamaConfig_setPipeCount(thread, ollama, 2) == TPIPE_OK,
              "restore Ollama pipe count after validation boundaries");

        check(TPipe_OllamaConfig_getManifoldMemoryHandle(thread, 0) ==
                  (tpipe_handle_t)(int64_t)TPIPE_ERR_INVALID_HANDLE,
              "Ollama nested getter rejects null parent handle");
        tpipe_handle_t ollama_memory =
            TPipe_OllamaConfig_getManifoldMemoryHandle(thread, ollama);
        check(!is_handle_error(ollama_memory),
              "Ollama nested getter returns a live manifold-memory handle");
        if (!is_handle_error(ollama_memory)) {
            check(TPipe_ManifoldMemoryConfiguration_getEnableManagerBudgetControl(
                      thread, ollama_memory) == 1,
                  "Ollama nested manifold-memory defaults remain enabled");
            check(TPipe_ManifoldMemoryConfiguration_setEnableManagerBudgetControl(
                      thread, ollama_memory, 0) == TPIPE_OK,
                  "mutate Ollama nested manifold-memory through typed handle");
            check(TPipe_ManifoldMemoryConfiguration_getEnableManagerBudgetControl(
                      thread, ollama_memory) == 0,
                  "Ollama nested manifold-memory mutation remains live");
            check(TPipe_ManifoldMemoryConfiguration_setEnableManagerBudgetControl(
                      thread, ollama_memory, 1) == TPIPE_OK,
                  "restore Ollama nested manifold-memory default");
            check(TPipe_ManifoldMemoryConfiguration_release(thread, ollama_memory) ==
                      TPIPE_OK,
                  "release Ollama nested manifold-memory handle");
        }

        check(TPipe_OllamaConfig_validate(thread, ollama) == 1,
              "restored OllamaConfiguration passes validation");
        check(TPipe_OllamaConfig_release(thread, ollama) == TPIPE_OK,
              "release OllamaConfiguration");
        check(TPipe_OllamaConfig_validate(thread, ollama) == TPIPE_ERR_INVALID_HANDLE,
              "OllamaConfig validation rejects stale handle");
    }

    tpipe_handle_t open_router = TPipe_OpenRouterConfig_create(thread, "abi-openrouter-test-model", "test-api-key");
    check(!is_handle_error(open_router), "create OpenRouterConfiguration");
    if (!is_handle_error(open_router)) {
        check(TPipe_OpenRouterConfig_validate(thread, open_router) == 1,
              "valid OpenRouterConfiguration passes validation");

        check(TPipe_OpenRouterConfig_validate(thread, 0) == TPIPE_ERR_INVALID_HANDLE,
              "OpenRouterConfig validation rejects null handle");
        check(TPipe_OpenRouterConfig_validate(thread, UINT64_C(0xdeadbeef)) == TPIPE_ERR_INVALID_HANDLE,
              "OpenRouterConfig validation rejects invalid handle");
        tpipe_handle_t wrong_kind_open_router = TPipe_OllamaConfig_create(thread, "abi-ollama-wrong-openrouter-kind");
        check(!is_handle_error(wrong_kind_open_router), "create wrong-kind provider configuration for OpenRouter");
        if (!is_handle_error(wrong_kind_open_router)) {
            check(TPipe_OpenRouterConfig_validate(thread, wrong_kind_open_router) == TPIPE_ERR_INVALID_HANDLE,
                  "OpenRouterConfig validation rejects wrong handle kind");
            check(TPipe_OllamaConfig_release(thread, wrong_kind_open_router) == TPIPE_OK,
                  "release wrong-kind provider configuration for OpenRouter");
        }

        check(TPipe_OpenRouterConfig_setModel(thread, open_router, "   ") == TPIPE_OK,
              "set whitespace-only OpenRouter model");
        check(TPipe_OpenRouterConfig_validate(thread, open_router) == 0,
              "whitespace-only OpenRouter model fails validation");
        check(TPipe_OpenRouterConfig_setModel(thread, open_router, "abi-openrouter-test-model") == TPIPE_OK,
              "restore OpenRouter model after validation boundary");

        check(TPipe_OpenRouterConfig_setApiKey(thread, open_router, "   ") == TPIPE_OK,
              "set whitespace-only OpenRouter API key");
        check(TPipe_OpenRouterConfig_validate(thread, open_router) == 0,
              "whitespace-only OpenRouter API key fails validation");
        check(TPipe_OpenRouterConfig_setApiKey(thread, open_router, "test-api-key") == TPIPE_OK,
              "restore OpenRouter API key after validation boundary");

        check(TPipe_OpenRouterConfig_setPipeCount(thread, open_router, 0) == TPIPE_OK,
              "set zero OpenRouter pipe count");
        check(TPipe_OpenRouterConfig_validate(thread, open_router) == 0,
              "zero OpenRouter pipe count fails validation");
        check(TPipe_OpenRouterConfig_setPipeCount(thread, open_router, -1) == TPIPE_OK,
              "set negative OpenRouter pipe count");
        check(TPipe_OpenRouterConfig_validate(thread, open_router) == 0,
              "negative OpenRouter pipe count fails validation");
        check(TPipe_OpenRouterConfig_setPipeCount(thread, open_router, 2) == TPIPE_OK,
              "restore OpenRouter pipe count after validation boundaries");

        check(TPipe_OpenRouterConfig_setApiKey(thread, open_router, "") == TPIPE_OK,
              "clear OpenRouter API key");
        check(TPipe_OpenRouterConfig_validate(thread, open_router) == 0,
              "missing OpenRouter API key fails validation");
        check(TPipe_OpenRouterConfig_setApiKey(thread, open_router, "test-api-key") == TPIPE_OK,
              "restore OpenRouter API key after blank-value validation");
        check(TPipe_OpenRouterConfig_validate(thread, open_router) == 1,
              "restored OpenRouterConfiguration passes validation");
        check(TPipe_OpenRouterConfig_release(thread, open_router) == TPIPE_OK,
              "release OpenRouterConfiguration");
        check(TPipe_OpenRouterConfig_validate(thread, open_router) == TPIPE_ERR_INVALID_HANDLE,
              "OpenRouterConfig validation rejects stale handle");
    }

    tpipe_handle_t generic_openai = TPipe_GenericOpenAIConfig_create(thread, "abi-generic-openai-test-model");
    check(!is_handle_error(generic_openai), "create GenericOpenAIConfiguration");
    if (!is_handle_error(generic_openai)) {
        char generic_model[256] = {0};
        check(read_string(thread, TPipe_GenericOpenAIConfig_getModel, generic_openai,
                          generic_model, sizeof(generic_model)) == TPIPE_OK &&
                  strcmp(generic_model, "abi-generic-openai-test-model") == 0,
              "GenericOpenAIConfig getModel returns the constructor value");
        check(TPipe_GenericOpenAIConfig_setModel(thread, generic_openai,
                                                 "abi-generic-openai-updated-model") == TPIPE_OK,
              "GenericOpenAIConfig setModel accepts a new model");
        check(read_string(thread, TPipe_GenericOpenAIConfig_getModel, generic_openai,
                          generic_model, sizeof(generic_model)) == TPIPE_OK &&
                  strcmp(generic_model, "abi-generic-openai-updated-model") == 0,
              "GenericOpenAIConfig getModel observes the updated model");
        check(TPipe_GenericOpenAIConfig_setModel(thread, generic_openai,
                                                 "abi-generic-openai-test-model") == TPIPE_OK,
              "restore GenericOpenAI model before nested-handle checks");

        check(TPipe_GenericOpenAIConfig_validate(thread, generic_openai) == 1,
              "GenericOpenAI validation permits Defaults-supplied credentials");

        check(TPipe_GenericOpenAIConfig_validate(thread, 0) == TPIPE_ERR_INVALID_HANDLE,
              "GenericOpenAIConfig validation rejects null handle");
        check(TPipe_GenericOpenAIConfig_validate(thread, UINT64_C(0xdeadbeef)) == TPIPE_ERR_INVALID_HANDLE,
              "GenericOpenAIConfig validation rejects invalid handle");
        tpipe_handle_t wrong_kind_generic = TPipe_OpenRouterConfig_create(
            thread, "abi-openrouter-wrong-generic-kind", "test-api-key");
        check(!is_handle_error(wrong_kind_generic), "create wrong-kind provider configuration for GenericOpenAI");
        if (!is_handle_error(wrong_kind_generic)) {
            check(TPipe_GenericOpenAIConfig_validate(thread, wrong_kind_generic) == TPIPE_ERR_INVALID_HANDLE,
                  "GenericOpenAIConfig validation rejects wrong handle kind");
            check(TPipe_OpenRouterConfig_release(thread, wrong_kind_generic) == TPIPE_OK,
                  "release wrong-kind provider configuration for GenericOpenAI");
        }

        check(TPipe_GenericOpenAIConfig_setModel(thread, generic_openai, "   ") == TPIPE_OK,
              "set whitespace-only GenericOpenAI model");
        check(TPipe_GenericOpenAIConfig_validate(thread, generic_openai) == 0,
              "whitespace-only GenericOpenAI model fails validation");
        check(TPipe_GenericOpenAIConfig_setModel(thread, generic_openai, "abi-generic-openai-test-model") == TPIPE_OK,
              "restore GenericOpenAI model after validation boundary");

        check(TPipe_GenericOpenAIConfig_setModel(thread, generic_openai, "") == TPIPE_OK,
              "clear GenericOpenAI model");
        check(TPipe_GenericOpenAIConfig_validate(thread, generic_openai) == 0,
              "blank GenericOpenAI model fails validation");
        check(TPipe_GenericOpenAIConfig_setModel(thread, generic_openai, "abi-generic-openai-test-model") == TPIPE_OK,
              "restore GenericOpenAI model after blank-value validation");

        check(TPipe_GenericOpenAIConfig_setPipeCount(thread, generic_openai, 0) == TPIPE_OK,
              "set zero GenericOpenAI pipe count");
        check(TPipe_GenericOpenAIConfig_validate(thread, generic_openai) == 0,
              "zero GenericOpenAI pipe count fails validation");
        check(TPipe_GenericOpenAIConfig_setPipeCount(thread, generic_openai, -1) == TPIPE_OK,
              "set negative GenericOpenAI pipe count");
        check(TPipe_GenericOpenAIConfig_validate(thread, generic_openai) == 0,
              "negative GenericOpenAI pipe count fails validation");
        check(TPipe_GenericOpenAIConfig_setPipeCount(thread, generic_openai, 1) == TPIPE_OK,
              "restore GenericOpenAI pipe count after validation boundaries");

        check(TPipe_GenericOpenAIConfig_getManifoldMemoryHandle(thread, 0) ==
                  (tpipe_handle_t)(int64_t)TPIPE_ERR_INVALID_HANDLE,
              "GenericOpenAI nested getter rejects null parent handle");
        check(TPipe_GenericOpenAIConfig_setManifoldMemoryHandle(thread, 0, 0) ==
                  TPIPE_ERR_INVALID_HANDLE,
              "GenericOpenAI nested setter rejects null parent handle");
        tpipe_handle_t initial_generic_memory =
            TPipe_GenericOpenAIConfig_getManifoldMemoryHandle(thread, generic_openai);
        check(!is_handle_error(initial_generic_memory),
              "GenericOpenAI nested getter returns a live manifold-memory handle");
        if (!is_handle_error(initial_generic_memory)) {
            check(TPipe_ManifoldMemoryConfiguration_getEnableManagerBudgetControl(
                      thread, initial_generic_memory) == 1,
                  "GenericOpenAI nested manifold-memory defaults remain enabled");
        }

        tpipe_handle_t replacement_generic_memory =
            TPipe_ManifoldMemoryConfiguration_create(thread);
        check(!is_handle_error(replacement_generic_memory),
              "create GenericOpenAI replacement manifold-memory configuration");
        if (!is_handle_error(replacement_generic_memory)) {
            check(TPipe_GenericOpenAIConfig_setManifoldMemoryHandle(
                      thread, generic_openai, replacement_generic_memory) == TPIPE_OK,
                  "GenericOpenAI nested setter accepts a valid child handle");
            check(TPipe_GenericOpenAIConfig_getManifoldMemoryHandle(
                      thread, generic_openai) == replacement_generic_memory,
                  "GenericOpenAI nested getter returns the replacement identity");

            tpipe_handle_t wrong_generic_child = TPipe_P2PDescriptor_create(thread);
            check(!is_handle_error(wrong_generic_child),
                  "create wrong-kind GenericOpenAI nested child");
            if (!is_handle_error(wrong_generic_child)) {
                check(TPipe_GenericOpenAIConfig_setManifoldMemoryHandle(
                          thread, generic_openai, wrong_generic_child) ==
                          TPIPE_ERR_INVALID_HANDLE,
                      "GenericOpenAI nested setter rejects wrong child kind");
                check(TPipe_GenericOpenAIConfig_getManifoldMemoryHandle(
                          thread, generic_openai) == replacement_generic_memory,
                      "wrong GenericOpenAI child leaves the nested value unchanged");
                check(TPipe_P2PDescriptor_release(thread, wrong_generic_child) == TPIPE_OK,
                      "release wrong-kind GenericOpenAI nested child");
            }

            check(TPipe_GenericOpenAIConfig_setManifoldMemoryHandle(
                      thread, generic_openai, 0) == TPIPE_ERR_INVALID_ARGUMENT,
                  "GenericOpenAI nested setter rejects clearing required memory");
            check(TPipe_GenericOpenAIConfig_getManifoldMemoryHandle(
                      thread, generic_openai) == replacement_generic_memory,
                  "null GenericOpenAI child leaves the nested value unchanged");
            check(TPipe_ManifoldMemoryConfiguration_release(
                      thread, replacement_generic_memory) == TPIPE_OK,
                  "release GenericOpenAI replacement manifold-memory handle");
        }
        if (!is_handle_error(initial_generic_memory) &&
            initial_generic_memory != replacement_generic_memory) {
            check(TPipe_ManifoldMemoryConfiguration_release(thread, initial_generic_memory) ==
                      TPIPE_OK,
                  "release original GenericOpenAI manifold-memory handle");
        }

        check(TPipe_GenericOpenAIConfig_validate(thread, generic_openai) == 1,
              "restored GenericOpenAIConfiguration passes validation");
        check(TPipe_GenericOpenAIConfig_release(thread, generic_openai) == TPIPE_OK,
              "release GenericOpenAIConfiguration");
        check(TPipe_GenericOpenAIConfig_validate(thread, generic_openai) == TPIPE_ERR_INVALID_HANDLE,
              "GenericOpenAIConfig validation rejects stale handle");
    }

    tpipe_handle_t bedrock_grid = TPipe_BedrockGridConfig_create(thread, "us-east-1", "abi-bedrock-grid-test-model");
    check(!is_handle_error(bedrock_grid), "create BedrockGridConfiguration");
    if (!is_handle_error(bedrock_grid)) {
        check(TPipe_BedrockGridConfig_validate(thread, bedrock_grid) == 1,
              "valid BedrockGridConfiguration passes validation");
        check(TPipe_BedrockGridConfig_validate(thread, 0) == TPIPE_ERR_INVALID_HANDLE,
              "BedrockGridConfig validation rejects null handle");
        check(TPipe_BedrockGridConfig_validate(thread, UINT64_C(0xdeadbeef)) == TPIPE_ERR_INVALID_HANDLE,
              "BedrockGridConfig validation rejects invalid handle");

        tpipe_handle_t wrong_kind = TPipe_BedrockConfig_create(thread, "us-east-1", "abi-bedrock-test-model");
        check(!is_handle_error(wrong_kind), "create wrong-kind Bedrock provider configuration");
        if (!is_handle_error(wrong_kind)) {
            check(TPipe_BedrockGridConfig_validate(thread, wrong_kind) == TPIPE_ERR_INVALID_HANDLE,
                  "BedrockGridConfig validation rejects wrong handle kind");
            check(TPipe_BedrockConfig_release(thread, wrong_kind) == TPIPE_OK,
                  "release wrong-kind Bedrock provider configuration");
        }

        check(TPipe_BedrockGridConfig_setModel(thread, bedrock_grid, "   ") == TPIPE_OK,
              "set whitespace-only Bedrock grid model");
        check(TPipe_BedrockGridConfig_validate(thread, bedrock_grid) == 0,
              "whitespace-only Bedrock grid model fails validation");
        check(TPipe_BedrockGridConfig_setModel(thread, bedrock_grid, "abi-bedrock-grid-test-model") == TPIPE_OK,
              "restore Bedrock grid model after validation boundary");
        check(TPipe_BedrockGridConfig_validate(thread, bedrock_grid) == 1,
              "restored BedrockGridConfiguration passes validation");

        int original_bedrock_grid_pipe_count = TPipe_BedrockGridConfig_getPipeCount(thread, bedrock_grid);
        check(original_bedrock_grid_pipe_count > 0,
              "read positive Bedrock grid pipe count before validation boundaries");
        check(TPipe_BedrockGridConfig_setPipeCount(thread, bedrock_grid, 0) == TPIPE_OK,
              "set zero Bedrock grid pipe count");
        check(TPipe_BedrockGridConfig_validate(thread, bedrock_grid) == 1,
              "Bedrock grid validation intentionally ignores zero pipe count");
        check(TPipe_BedrockGridConfig_setPipeCount(thread, bedrock_grid, -1) == TPIPE_OK,
              "set negative Bedrock grid pipe count");
        check(TPipe_BedrockGridConfig_validate(thread, bedrock_grid) == 1,
              "Bedrock grid validation intentionally ignores negative pipe count");
        check(TPipe_BedrockGridConfig_setPipeCount(thread, bedrock_grid, original_bedrock_grid_pipe_count) == TPIPE_OK,
              "restore Bedrock grid pipe count after validation boundaries");
        check(TPipe_BedrockGridConfig_validate(thread, bedrock_grid) == 1,
              "restored BedrockGridConfiguration passes validation");

        check(TPipe_BedrockGridConfig_setRegion(thread, bedrock_grid, "") == TPIPE_OK,
              "clear Bedrock grid region");
        check(TPipe_BedrockGridConfig_validate(thread, bedrock_grid) == 0,
              "blank Bedrock grid region fails validation");
        check(TPipe_BedrockGridConfig_release(thread, bedrock_grid) == TPIPE_OK,
              "release BedrockGridConfiguration");
        check(TPipe_BedrockGridConfig_validate(thread, bedrock_grid) == TPIPE_ERR_INVALID_HANDLE,
              "BedrockGridConfig validation rejects stale handle");
    }

    tpipe_handle_t ollama_grid = TPipe_OllamaGridConfig_create(thread, "abi-ollama-grid-test-model");
    check(!is_handle_error(ollama_grid), "create OllamaGridConfiguration");
    if (!is_handle_error(ollama_grid)) {
        check(TPipe_OllamaGridConfig_validate(thread, ollama_grid) == 1,
              "valid OllamaGridConfiguration passes validation");

        check(TPipe_OllamaGridConfig_validate(thread, 0) == TPIPE_ERR_INVALID_HANDLE,
              "OllamaGridConfig validation rejects null handle");
        check(TPipe_OllamaGridConfig_validate(thread, UINT64_C(0xdeadbeef)) == TPIPE_ERR_INVALID_HANDLE,
              "OllamaGridConfig validation rejects invalid handle");
        tpipe_handle_t wrong_kind_grid = TPipe_OllamaConfig_create(thread, "abi-ollama-wrong-grid-kind");
        check(!is_handle_error(wrong_kind_grid), "create wrong-kind Ollama provider configuration");
        if (!is_handle_error(wrong_kind_grid)) {
            check(TPipe_OllamaGridConfig_validate(thread, wrong_kind_grid) == TPIPE_ERR_INVALID_HANDLE,
                  "OllamaGridConfig validation rejects wrong handle kind");
            check(TPipe_OllamaConfig_release(thread, wrong_kind_grid) == TPIPE_OK,
                  "release wrong-kind Ollama provider configuration");
        }

        check(TPipe_OllamaGridConfig_setModel(thread, ollama_grid, "   ") == TPIPE_OK,
              "set whitespace-only Ollama grid model");
        check(TPipe_OllamaGridConfig_validate(thread, ollama_grid) == 0,
              "whitespace-only Ollama grid model fails validation");
        check(TPipe_OllamaGridConfig_setModel(thread, ollama_grid, "abi-ollama-grid-test-model") == TPIPE_OK,
              "restore Ollama grid model after validation boundary");

        check(TPipe_OllamaGridConfig_setHost(thread, ollama_grid, "   ") == TPIPE_OK,
              "set whitespace-only Ollama grid host");
        check(TPipe_OllamaGridConfig_validate(thread, ollama_grid) == 0,
              "whitespace-only Ollama grid host fails validation");
        check(TPipe_OllamaGridConfig_setHost(thread, ollama_grid, "localhost") == TPIPE_OK,
              "restore Ollama grid host after validation boundary");

        check(TPipe_OllamaGridConfig_setPort(thread, ollama_grid, 0) == TPIPE_OK,
              "set zero Ollama grid port");
        check(TPipe_OllamaGridConfig_validate(thread, ollama_grid) == 0,
              "zero Ollama grid port fails validation");
        check(TPipe_OllamaGridConfig_setPort(thread, ollama_grid, -1) == TPIPE_OK,
              "set negative Ollama grid port");
        check(TPipe_OllamaGridConfig_validate(thread, ollama_grid) == 0,
              "negative Ollama grid port fails validation");
        check(TPipe_OllamaGridConfig_setPort(thread, ollama_grid, 11434) == TPIPE_OK,
              "restore Ollama grid port after validation boundaries");

        check(TPipe_OllamaGridConfig_setPipeCount(thread, ollama_grid, 0) == TPIPE_OK,
              "set zero Ollama grid pipe count");
        check(TPipe_OllamaGridConfig_validate(thread, ollama_grid) == 1,
              "Ollama grid validation intentionally ignores zero pipe count");
        check(TPipe_OllamaGridConfig_setPipeCount(thread, ollama_grid, -1) == TPIPE_OK,
              "set negative Ollama grid pipe count");
        check(TPipe_OllamaGridConfig_validate(thread, ollama_grid) == 1,
              "Ollama grid validation intentionally ignores negative pipe count");
        check(TPipe_OllamaGridConfig_setPipeCount(thread, ollama_grid, 1) == TPIPE_OK,
              "restore Ollama grid pipe count after validation boundaries");

        check(TPipe_OllamaGridConfig_validate(thread, ollama_grid) == 1,
              "restored OllamaGridConfiguration passes validation");
        check(TPipe_OllamaGridConfig_release(thread, ollama_grid) == TPIPE_OK,
              "release OllamaGridConfiguration");
        check(TPipe_OllamaGridConfig_validate(thread, ollama_grid) == TPIPE_ERR_INVALID_HANDLE,
              "OllamaGridConfig validation rejects stale handle");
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

    int init_status = TPipe_init(thread, NULL);
    check(init_status == TPIPE_OK, "initialize TPipe");
    if (init_status != TPIPE_OK) {
        printf("Skipping isolate teardown because TPipe_init failed.\n");
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    tpipe_handle_t config = TPipe_BedrockConfig_create(thread, "us-east-1", "anthropic.claude-test");
    check(!is_handle_error(config), "create BedrockConfiguration");
    if (is_handle_error(config)) {
        finish_runtime(thread);
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    char value[512] = {0};
    check(TPipe_BedrockConfig_validate(thread, config) == 1,
          "BedrockConfiguration passes validation without credential requirements");
    check(TPipe_BedrockConfig_setRegion(thread, config, "   ") == TPIPE_OK,
          "set whitespace-only Bedrock region");
    check(TPipe_BedrockConfig_validate(thread, config) == 0,
          "whitespace-only Bedrock region fails provider validation");
    check(TPipe_BedrockConfig_setRegion(thread, config, "us-east-1") == TPIPE_OK,
          "restore Bedrock region after whitespace boundary");

    check(TPipe_BedrockConfig_setRegion(thread, config, "") == TPIPE_OK,
          "set blank region for validation boundary");
    check(TPipe_BedrockConfig_validate(thread, config) == 0,
          "blank region fails provider validation");
    check(TPipe_BedrockConfig_setRegion(thread, config, "us-east-1") == TPIPE_OK,
          "restore Bedrock region after blank validation boundary");

    check(TPipe_BedrockConfig_setModel(thread, config, "   ") == TPIPE_OK,
          "set whitespace-only Bedrock model");
    check(TPipe_BedrockConfig_validate(thread, config) == 0,
          "whitespace-only Bedrock model fails provider validation");
    check(TPipe_BedrockConfig_setModel(thread, config, "anthropic.claude-test") == TPIPE_OK,
          "restore Bedrock model after validation boundary");
    check(TPipe_BedrockConfig_setModel(thread, config, "") == TPIPE_OK,
          "clear Bedrock model");
    check(TPipe_BedrockConfig_validate(thread, config) == 0,
          "blank Bedrock model fails provider validation");
    check(TPipe_BedrockConfig_setModel(thread, config, "anthropic.claude-test") == TPIPE_OK,
          "restore Bedrock model before pipe-count boundaries");
    check(TPipe_BedrockConfig_validate(thread, config) == 1,
          "restored Bedrock fields pass provider validation");

    int original_bedrock_pipe_count = TPipe_BedrockConfig_getPipeCount(thread, config);
    check(original_bedrock_pipe_count > 0,
          "read positive Bedrock pipe count before validation boundaries");
    check(TPipe_BedrockConfig_setPipeCount(thread, config, 0) == TPIPE_OK,
          "set zero Bedrock pipe count");
    check(TPipe_BedrockConfig_validate(thread, config) == 0,
          "zero Bedrock pipe count fails provider validation");
    check(TPipe_BedrockConfig_setPipeCount(thread, config, -1) == TPIPE_OK,
          "set negative Bedrock pipe count");
    check(TPipe_BedrockConfig_validate(thread, config) == 0,
          "negative Bedrock pipe count fails provider validation");
    check(TPipe_BedrockConfig_setPipeCount(thread, config, original_bedrock_pipe_count) == TPIPE_OK,
          "restore Bedrock pipe count");
    check(TPipe_BedrockConfig_validate(thread, config) == 1,
          "restored BedrockConfiguration passes provider validation");

    const char* region = "eu-west-1";
    const char* model = "abi-modern-unmapped-bedrock-model";
    check(TPipe_BedrockConfig_make(thread, config, region, model) == TPIPE_OK,
          "make applies region and model using Defaults contract");
    check(read_string(thread, TPipe_BedrockConfig_getRegion, config, value, sizeof(value)) == TPIPE_OK &&
              strcmp(value, region) == 0,
          "make updates region");
    check(read_string(thread, TPipe_BedrockConfig_getModel, config, value, sizeof(value)) == TPIPE_OK &&
              strcmp(value, model) == 0,
          "make updates model");
    check(TPipe_BedrockConfig_validate(thread, config) == 1,
          "made BedrockConfiguration passes provider validation");

    check(TPipe_BedrockConfig_validate(thread, UINT64_C(0xdeadbeef)) == TPIPE_ERR_INVALID_HANDLE,
          "validate rejects invalid handle");
    check(TPipe_BedrockConfig_make(thread, UINT64_C(0xdeadbeef), region, model) == TPIPE_ERR_INVALID_HANDLE,
          "make rejects invalid handle");
    check(TPipe_BedrockConfig_validate(thread, 0) == TPIPE_ERR_INVALID_HANDLE,
          "validate rejects null parent handle");
    check(TPipe_BedrockConfig_make(thread, 0, region, model) == TPIPE_ERR_INVALID_HANDLE,
          "make rejects null parent handle");
    check(TPipe_BedrockConfig_getManifoldMemoryHandle(thread, 0) ==
              (tpipe_handle_t)(int64_t)TPIPE_ERR_INVALID_HANDLE,
          "nested getter rejects null parent handle");

    tpipe_handle_t wrong_kind = TPipe_P2PDescriptor_create(thread);
    check(!is_handle_error(wrong_kind), "create wrong-kind control handle");
    if (!is_handle_error(wrong_kind)) {
        check(TPipe_BedrockConfig_validate(thread, wrong_kind) == TPIPE_ERR_INVALID_HANDLE,
              "validate rejects wrong handle kind");
        check(TPipe_BedrockConfig_make(thread, wrong_kind, region, model) == TPIPE_ERR_INVALID_HANDLE,
              "make rejects wrong handle kind");
    }

    tpipe_handle_t initial_memory = TPipe_BedrockConfig_getManifoldMemoryHandle(thread, config);
    check(!is_handle_error(initial_memory), "get live manifold-memory handle");
    if (!is_handle_error(initial_memory)) {
        check(TPipe_BedrockConfig_setManifoldMemoryHandle(thread, 0, initial_memory) ==
                  TPIPE_ERR_INVALID_HANDLE,
              "nested setter rejects null parent handle");
        check(TPipe_BedrockConfig_getManifoldMemoryHandle(thread, config) == initial_memory,
              "null parent handle leaves nested value unchanged");
        check(TPipe_ManifoldMemoryConfiguration_getEnableManagerBudgetControl(thread, initial_memory) == 1,
              "nested manifold-memory defaults remain enabled");
        check(TPipe_ManifoldMemoryConfiguration_setEnableManagerBudgetControl(thread, initial_memory, 0) == TPIPE_OK,
              "mutate nested manifold-memory through typed handle");
        check(TPipe_ManifoldMemoryConfiguration_getEnableManagerBudgetControl(thread, initial_memory) == 0,
              "nested handle retains live object identity");
    }

    tpipe_handle_t replacement = TPipe_ManifoldMemoryConfiguration_create(thread);
    check(!is_handle_error(replacement), "create replacement manifold-memory configuration");
    if (!is_handle_error(replacement)) {
        check(TPipe_BedrockConfig_setManifoldMemoryHandle(thread, config, replacement) == TPIPE_OK,
              "replace nested manifold-memory configuration");
        tpipe_handle_t observed = TPipe_BedrockConfig_getManifoldMemoryHandle(thread, config);
        check(observed == replacement, "nested getter returns the replacement's typed identity");
        check(TPipe_ManifoldMemoryConfiguration_getEnableManagerBudgetControl(thread, observed) == 1,
              "replacement nested value is visible through parent");

        if (!is_handle_error(wrong_kind)) {
            check(TPipe_BedrockConfig_setManifoldMemoryHandle(thread, config, wrong_kind) ==
                      TPIPE_ERR_INVALID_HANDLE,
                  "nested setter rejects wrong child handle kind");
            check(TPipe_BedrockConfig_getManifoldMemoryHandle(thread, config) == replacement,
                  "wrong child handle leaves nested value unchanged");
        }
        check(TPipe_BedrockConfig_setManifoldMemoryHandle(thread, config, 0) == TPIPE_ERR_INVALID_ARGUMENT,
              "nested setter rejects clearing required manifold-memory configuration");
        check(TPipe_BedrockConfig_getManifoldMemoryHandle(thread, config) == replacement,
              "null child handle leaves nested value unchanged");
    }

    if (!is_handle_error(wrong_kind)) {
        check(TPipe_P2PDescriptor_release(thread, wrong_kind) == TPIPE_OK,
              "release wrong-kind control handle");
    }
    if (!is_handle_error(replacement)) {
        check(TPipe_ManifoldMemoryConfiguration_release(thread, replacement) == TPIPE_OK,
              "release replacement manifold-memory handle");
    }
    if (!is_handle_error(initial_memory) && initial_memory != replacement) {
        check(TPipe_ManifoldMemoryConfiguration_release(thread, initial_memory) == TPIPE_OK,
              "release original manifold-memory handle");
    }

    check(TPipe_BedrockConfig_release(thread, config) == TPIPE_OK,
          "release BedrockConfiguration");
    check(TPipe_BedrockConfig_validate(thread, config) == TPIPE_ERR_INVALID_HANDLE,
          "released BedrockConfiguration handle is stale");
    check(TPipe_BedrockConfig_make(thread, config, region, model) == TPIPE_ERR_INVALID_HANDLE,
          "make rejects released BedrockConfiguration handle");

    test_provider_configuration_validation(thread);

    finish_runtime(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
