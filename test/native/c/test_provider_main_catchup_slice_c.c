#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static int checks = 0;
static int failures = 0;

static void check(int condition, const char* description) {
    ++checks;
    if (condition) {
        printf("PASS: %s\n", description);
    } else {
        printf("FAIL: %s\n", description);
        ++failures;
    }
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    if (graal_create_isolate(NULL, NULL, &thread) != 0 || thread == NULL) {
        return 1;
    }
    if (TPipe_init(thread, NULL) != TPIPE_OK) {
        graal_tear_down_isolate(thread);
        return 1;
    }

    char buf[4096];
    int sz = 0;
    int has = 0;
    int val = 0;

    /* C1: GenericOpenAI MantleServiceTier */
    sz = (int) sizeof(buf);
    check(TPipe_GenericOpenAI_mantleServiceTierToWireValue(thread, TPIPE_MANTLE_SERVICE_TIER_FLEX, buf, &sz) == TPIPE_OK
          && strcmp(buf, "flex") == 0, "MantleServiceTier Flex wire value");
    tpipe_handle_t goai = TPipe_GenericOpenAIPipe_create(thread);
    check(goai != 0, "GenericOpenAIPipe created");
    check(TPipe_GenericOpenAIPipe_setBedrockMantleServiceTier(thread, goai, TPIPE_MANTLE_SERVICE_TIER_PRIORITY, 1) == TPIPE_OK,
          "setBedrockMantleServiceTier");
    check(TPipe_GenericOpenAIPipe_getBedrockMantleServiceTier(thread, goai, &val, &has) == TPIPE_OK
          && has == 1 && val == TPIPE_MANTLE_SERVICE_TIER_PRIORITY, "getBedrockMantleServiceTier");
    check(TPipe_GenericOpenAIPipe_setLastResponseServiceTier(thread, goai, "default", 1) == TPIPE_OK, "setLastResponseServiceTier");
    sz = (int) sizeof(buf);
    check(TPipe_GenericOpenAIPipe_getLastResponseServiceTier(thread, goai, buf, &sz, &has) == TPIPE_OK
          && has == 1 && strcmp(buf, "default") == 0, "getLastResponseServiceTier");
    TPipe_GenericOpenAIPipe_release(thread, goai);

    /* C2: Ollama OLL-A..I */
    tpipe_handle_t ollama = TPipe_OllamaPipe_create(thread);
    check(ollama != 0, "OllamaPipe created");
    check(TPipe_OllamaPipe_setThinkLevel(thread, ollama, "medium") == TPIPE_OK, "setThinkLevel");
    sz = (int) sizeof(buf);
    check(TPipe_OllamaPipe_getThinkLevel(thread, ollama, buf, &sz, &has) == TPIPE_OK
          && has == 1 && strcmp(buf, "medium") == 0, "getThinkLevel");
    check(TPipe_OllamaPipe_disableThink(thread, ollama) == TPIPE_OK, "disableThink");
    check(TPipe_OllamaPipe_setDraftNumPredict(thread, ollama, 32) == TPIPE_OK, "setDraftNumPredict");
    check(TPipe_OllamaPipe_getDraftNumPredict(thread, ollama, &val, &has) == TPIPE_OK && has == 1 && val == 32, "getDraftNumPredict");
    check(TPipe_OllamaPipe_setLogprobs(thread, ollama, 1) == TPIPE_OK, "setLogprobs");
    check(TPipe_OllamaPipe_getLogprobs(thread, ollama, &val, &has) == TPIPE_OK && has == 1 && val == 1, "getLogprobs");
    check(TPipe_OllamaPipe_setTopLogprobs(thread, ollama, 4) == TPIPE_OK, "setTopLogprobs");
    check(TPipe_OllamaPipe_getTopLogprobs(thread, ollama, &val, &has) == TPIPE_OK && has == 1 && val == 4, "getTopLogprobs");
    sz = (int) sizeof(buf);
    check(TPipe_OllamaEndpoints_getEmbedEndpoint(thread, buf, &sz) == TPIPE_OK && strstr(buf, "/api/embed") != NULL, "getEmbedEndpoint");
    sz = (int) sizeof(buf);
    check(TPipe_OllamaEmbedRequest_normalizeJson(thread, "{\"model\":\"m\",\"input\":\"hi\",\"dimensions\":128}", buf, &sz) == TPIPE_OK
          && strstr(buf, "128") != NULL, "EmbedRequest normalizeJson");
    sz = (int) sizeof(buf);
    check(TPipe_OllamaEmbedResponse_normalizeJson(thread, "{\"model\":\"m\",\"embeddings\":[[0.5]]}", buf, &sz) == TPIPE_OK
          && strstr(buf, "0.5") != NULL, "EmbedResponse normalizeJson");
    sz = (int) sizeof(buf);
    check(TPipe_OllamaChatRequest_normalizeJson(thread, "{\"model\":\"m\",\"messages\":[],\"think\":true,\"logprobs\":true,\"top_logprobs\":2}", buf, &sz) == TPIPE_OK
          && strstr(buf, "top_logprobs") != NULL, "ChatRequest normalizeJson");
    TPipe_OllamaPipe_release(thread, ollama);

    /* C3: OpenRouter OR-A..L */
    tpipe_handle_t orp = TPipe_OpenRouterPipe_create(thread);
    check(orp != 0, "OpenRouterPipe created");
    check(TPipe_OpenRouterPipe_setFlatReasoningEffort(thread, orp, "high") == TPIPE_OK, "setFlatReasoningEffort");
    sz = (int) sizeof(buf);
    check(TPipe_OpenRouterPipe_getFlatReasoningEffort(thread, orp, buf, &sz, &has) == TPIPE_OK && has == 1 && strcmp(buf, "high") == 0, "getFlatReasoningEffort");
    check(TPipe_OpenRouterPipe_setStreamOptions(thread, orp, 1) == TPIPE_OK, "setStreamOptions");
    sz = (int) sizeof(buf);
    check(TPipe_OpenRouterPipe_getStreamOptionsJson(thread, orp, buf, &sz, &has) == TPIPE_OK && has == 1, "getStreamOptionsJson");
    check(TPipe_OpenRouterPipe_setImageConfigJson(thread, orp, "{\"aspect_ratio\":\"1:1\"}") == TPIPE_OK, "setImageConfigJson");
    sz = (int) sizeof(buf);
    check(TPipe_OpenRouterPipe_getImageConfigJson(thread, orp, buf, &sz, &has) == TPIPE_OK && has == 1, "getImageConfigJson");
    check(TPipe_OpenRouterPipe_setPredictionJson(thread, orp, "{\"type\":\"content\",\"content\":\"x\"}") == TPIPE_OK, "setPredictionJson");
    sz = (int) sizeof(buf);
    check(TPipe_OpenRouterPipe_getPredictionJson(thread, orp, buf, &sz, &has) == TPIPE_OK && has == 1, "getPredictionJson");
    check(TPipe_OpenRouterPipe_setPromptCacheKey(thread, orp, "pk") == TPIPE_OK, "setPromptCacheKey");
    sz = (int) sizeof(buf);
    check(TPipe_OpenRouterPipe_getPromptCacheKey(thread, orp, buf, &sz, &has) == TPIPE_OK && has == 1 && strcmp(buf, "pk") == 0, "getPromptCacheKey");
    check(TPipe_OpenRouterPipe_setPromptCacheOptionsJson(thread, orp, "{\"ttl\":\"5m\"}") == TPIPE_OK, "setPromptCacheOptionsJson");
    sz = (int) sizeof(buf);
    check(TPipe_OpenRouterPipe_getPromptCacheOptionsJson(thread, orp, buf, &sz, &has) == TPIPE_OK && has == 1, "getPromptCacheOptionsJson");
    check(TPipe_OpenRouterPipe_setMetadataJson(thread, orp, "{\"k\":\"v\"}") == TPIPE_OK, "setMetadataJson");
    sz = (int) sizeof(buf);
    check(TPipe_OpenRouterPipe_getMetadataJson(thread, orp, buf, &sz, &has) == TPIPE_OK && has == 1, "getMetadataJson");
    check(TPipe_OpenRouterPipe_setFallbackModelsJson(thread, orp, "[\"m1\",\"m2\"]") == TPIPE_OK, "setFallbackModelsJson");
    sz = (int) sizeof(buf);
    check(TPipe_OpenRouterPipe_getFallbackModelsJson(thread, orp, buf, &sz, &has) == TPIPE_OK && has == 1, "getFallbackModelsJson");
    check(TPipe_OpenRouterPipe_setStopServerToolsWhenJson(thread, orp, "{\"max\":1}") == TPIPE_OK, "setStopServerToolsWhenJson");
    sz = (int) sizeof(buf);
    check(TPipe_OpenRouterPipe_getStopServerToolsWhenJson(thread, orp, buf, &sz, &has) == TPIPE_OK && has == 1, "getStopServerToolsWhenJson");
    check(TPipe_OpenRouterPipe_setResponsesMode(thread, orp, 1) == TPIPE_OK && TPipe_OpenRouterPipe_getResponsesMode(thread, orp) == 1, "responsesMode");
    check(TPipe_OpenRouterPipe_setContextLengthFromCatalog(thread, orp, 64000) == TPIPE_OK, "setContextLengthFromCatalog");
    TPipe_OpenRouterPipe_release(thread, orp);

    tpipe_handle_t acc = TPipe_OpenRouterToolCallAccumulator_create(thread);
    check(acc != 0, "ToolCallAccumulator created");
    check(TPipe_OpenRouterToolCallAccumulator_addDeltaJson(thread, acc, "{\"index\":0,\"id\":\"c1\",\"type\":\"function\",\"function\":{\"name\":\"fn\",\"arguments\":\"{}\"}}") == TPIPE_OK, "addDeltaJson");
    sz = (int) sizeof(buf);
    check(TPipe_OpenRouterToolCallAccumulator_getResultJson(thread, acc, buf, &sz) == TPIPE_OK && strstr(buf, "fn") != NULL, "getResultJson");
    TPipe_OpenRouterToolCallAccumulator_release(thread, acc);

    sz = (int) sizeof(buf);
    check(TPipe_OpenRouterResponses_serializeChatRequestJson(thread, "{\"model\":\"openai/gpt-4o\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}", 0, buf, &sz) == TPIPE_OK
          && strstr(buf, "gpt-4o") != NULL, "Responses serializeChatRequestJson");
    sz = (int) sizeof(buf);
    check(TPipe_OpenRouterResponses_parseAndFlattenJson(thread, "{\"id\":\"r1\",\"object\":\"response\",\"model\":\"openai/gpt-4o\",\"status\":\"completed\",\"output\":[{\"type\":\"message\",\"role\":\"assistant\",\"content\":[{\"type\":\"output_text\",\"text\":\"ok\"}]}]}", buf, &sz) == TPIPE_OK
          && strstr(buf, "ok") != NULL, "Responses parseAndFlattenJson");

    /* Offline error-path coverage for network-backed endpoints */
    int has_resp = -1;
    sz = (int) sizeof(buf);
    check(TPipe_OllamaPipe_embeddingsJson(thread, 0xdeadbeefULL, "hello", 1, 0, 0, buf, &sz, &has_resp) == TPIPE_ERR_INVALID_HANDLE,
          "OllamaPipe_embeddingsJson invalid handle");
    sz = (int) sizeof(buf);
    check(TPipe_OpenRouterPipe_fetchModelCatalogJson(thread, 0xdeadbeefULL, buf, &sz, &has_resp) == TPIPE_ERR_INVALID_HANDLE,
          "OpenRouterPipe_fetchModelCatalogJson invalid handle");
    sz = (int) sizeof(buf);
    check(TPipe_OpenRouterPipe_fetchModelInfoJson(thread, 0xdeadbeefULL, "openai/gpt-4o", buf, &sz, &has_resp) == TPIPE_ERR_INVALID_HANDLE,
          "OpenRouterPipe_fetchModelInfoJson invalid handle");

    TPipe_shutdown(thread);
    graal_tear_down_isolate(thread);

    printf("Slice C C fixture: %d checks, %d failures\n", checks, failures);
    return failures == 0 ? 0 : 1;
}
