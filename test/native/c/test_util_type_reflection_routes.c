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

static char* identity_json_callback(uint64_t user_data, const char* argument, size_t length) {
    (void)user_data;
    char* result = (char*)malloc(length + 1);
    if (result == NULL) return NULL;
    if (argument != NULL && length > 0) memcpy(result, argument, length);
    result[length] = '\0';
    return result;
}

typedef int (*output_route)(graal_isolatethread_t*, const char*, const char*, char*, int*);

static void compare_type_route(
    graal_isolatethread_t* thread,
    const char* class_name,
    const char* type_descriptor,
    const char* input,
    output_route class_route,
    output_route type_route,
    const char* description) {
    char expected[8192] = {0};
    char actual[8192] = {0};
    int expected_size = (int)sizeof(expected);
    int actual_size = (int)sizeof(actual);
    int class_status = class_route(thread, class_name, input, expected, &expected_size);
    int type_status = type_route(thread, type_descriptor, input, actual, &actual_size);
    check(class_status == TPIPE_OK && type_status == TPIPE_OK && strcmp(expected, actual) == 0,
          description);
}

/* Codex's credential DTO is secret-bearing, but remains host-usable through
 * the existing declared-serializer ABI without duplicating Kotlin encoding. */
static void test_codex_oauth_credentials_handle(graal_isolatethread_t* thread) {
    const char* class_name = "codexPipe.auth.CodexOAuthCredentials";
    const char* input =
        "{\"id_token\":\"offline-id-token\",\"access_token\":\"offline-access-token\","
        "\"refresh_token\":\"offline-refresh-token\",\"account_id\":\"offline-account\","
        "\"is_fedramp\":true}";
    tpipe_handle_t credentials = TPipe_Util_deserializeHandleForClass(
        thread, class_name, input, 0);
    check(credentials != 0, "deserialize Codex OAuth credentials through declared serializer");
    if (credentials == 0) return;

    char field[256] = {0};
    int field_size = (int)sizeof(field);
    int rc = TPipe_Util_getDeclaredHandleFieldJson(
        thread, credentials, "accessToken", field, &field_size);
    check(rc == TPIPE_OK && strcmp(field, "\"offline-access-token\"") == 0,
          "read Codex access token only through its explicitly named field route");

    memset(field, 0, sizeof(field));
    field_size = (int)sizeof(field);
    rc = TPipe_Util_getDeclaredHandleFieldJson(
        thread, credentials, "isFedramp", field, &field_size);
    check(rc == TPIPE_OK && strcmp(field, "true") == 0,
          "read Codex credential metadata with its Kotlin JSON representation");

    char serialized[1024] = {0};
    int serialized_size = (int)sizeof(serialized);
    rc = TPipe_Util_serializeDeclaredHandle(
        thread, credentials, 0, serialized, &serialized_size);
    check(rc == TPIPE_OK && strstr(serialized, "offline-id-token") != NULL &&
              strstr(serialized, "offline-access-token") != NULL &&
              strstr(serialized, "offline-refresh-token") != NULL &&
              strstr(serialized, "offline-account") != NULL,
          "round-trip Codex credential fields with the original serializer");

    check(TPipe_Util_releaseAnyHandle(thread, credentials) == TPIPE_OK,
          "release Codex OAuth credential handle");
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

    test_codex_oauth_credentials_handle(thread);

    const char* class_name = "com.TTT.Pipe.TokenBudgetSettings";
    const char* type_descriptor =
        "{\"className\":\"com.TTT.Pipe.TokenBudgetSettings\",\"nullable\":false,\"arguments\":[]}";
    const char* options = "{}";
    tpipe_handle_t budget = TPipe_TokenBudgetSettings_create(thread);
    check(budget != 0 && TPipe_TokenBudgetSettings_setMaxTokens(thread, budget, 421, 1) == TPIPE_OK,
          "create typed reflection value");
    if (budget != 0) {
        char expected[8192] = {0};
        char actual[8192] = {0};
        int expected_size = (int)sizeof(expected);
        int actual_size = (int)sizeof(actual);
        int class_status = TPipe_Util_serializeHandle(
            thread, budget, 0, expected, &expected_size);
        int type_status = TPipe_Util_serializeForType(
            thread, budget, type_descriptor, 0, actual, &actual_size);
        check(class_status == TPIPE_OK && type_status == TPIPE_OK &&
                  strstr(actual, "maxTokens") != NULL && strstr(actual, "421") != NULL,
              "serializeForType preserves typed value fields");

        compare_type_route(thread, class_name, type_descriptor,
                           "prefix {\"maxTokens\":422} suffix",
                           TPipe_Util_extractJsonForClass, TPipe_Util_extractJsonForType,
                           "extractJsonForType matches class reflection route");
        compare_type_route(thread, class_name, type_descriptor,
                           "[{\"maxTokens\":423},{\"maxTokens\":424}]",
                           TPipe_Util_deserializeFirstMatchForClass,
                           TPipe_Util_deserializeFirstMatchForType,
                           "deserializeFirstMatchForType matches class route");
        compare_type_route(thread, class_name, type_descriptor,
                           "prefix {maxTokens:425,} suffix",
                           TPipe_Util_repairAndDeserializeForClass,
                           TPipe_Util_repairAndDeserializeForType,
                           "repairAndDeserializeForType matches class route");
        compare_type_route(thread, class_name, type_descriptor,
                           "prefix {\"maxTokens\":426} suffix",
                           TPipe_Util_aggressiveExtractionForClass,
                           TPipe_Util_aggressiveExtractionForType,
                           "aggressiveExtractionForType matches class route");
        compare_type_route(thread, class_name, type_descriptor, "maxTokens = 427",
                           TPipe_Util_aggressiveTextMiningForClass,
                           TPipe_Util_aggressiveTextMiningForType,
                           "aggressiveTextMiningForType matches class route");
        compare_type_route(thread, class_name, type_descriptor, "{\"maxTokens\":428}",
                           TPipe_Util_reflectionBasedReconstructForClass,
                           TPipe_Util_reflectionBasedReconstructForType,
                           "reflectionBasedReconstructForType matches class route");
        compare_type_route(thread, class_name, type_descriptor, "{\"maxTokens\":429}",
                           TPipe_Util_templateBasedReconstructionForClass,
                           TPipe_Util_templateBasedReconstructionForType,
                           "templateBasedReconstructionForType matches class route");

        int class_valid = TPipe_Util_validateFieldRequirementsForClass(
            thread, class_name, "[\"maxTokens\"]");
        int type_valid = TPipe_Util_validateFieldRequirementsForType(
            thread, type_descriptor, "[\"maxTokens\"]");
        check(class_valid == 1 && type_valid == class_valid,
              "validateFieldRequirementsForType preserves required-field result");
        check(TPipe_Util_validateFieldRequirementsForType(
                  thread, type_descriptor, "[]") ==
                  TPipe_Util_validateFieldRequirementsForClass(thread, class_name, "[]"),
              "validateFieldRequirementsForType preserves missing-field result");

        compare_type_route(thread, class_name, type_descriptor, options,
                           TPipe_Util_schemaForClass, TPipe_Util_schemaForType,
                           "schemaForType matches class route");
        compare_type_route(thread, class_name, type_descriptor, options,
                           TPipe_Util_inlinedSchemaForClass, TPipe_Util_inlinedSchemaForType,
                           "inlinedSchemaForType matches class route");
        {
            int class_size = (int)sizeof(expected);
            int type_size = (int)sizeof(actual);
            int class_status = TPipe_Util_exampleForClass(thread, class_name, expected, &class_size);
            int type_status = TPipe_Util_exampleForType(thread, type_descriptor, actual, &type_size);
            check(class_status == TPIPE_OK && type_status == TPIPE_OK &&
                      strcmp(expected, actual) == 0,
                  "exampleForType matches class route");
            class_size = (int)sizeof(expected);
            type_size = (int)sizeof(actual);
            class_status = TPipe_Util_examplePromptForClass(thread, class_name, expected, &class_size);
            type_status = TPipe_Util_examplePromptForType(thread, type_descriptor, actual, &type_size);
            check(class_status == TPIPE_OK && type_status == TPIPE_OK &&
                      strcmp(expected, actual) == 0,
                  "examplePromptForType matches class route");
        }

        tpipe_callback_token_t callback = TPipe_RegisterLambda(
            thread, TPIPE_CALLBACK_KIND_STRING_STRING, (void*)identity_json_callback, 0);
        tpipe_handle_t transformed = TPipe_Util_serializerForTypeWithCallbacks(
            thread, type_descriptor, callback, callback);
        check(callback != 0 && transformed != 0,
              "serializerForTypeWithCallbacks retains typed serializer");
        if (transformed != 0) {
            char encoded[8192] = {0};
            int encoded_size = (int)sizeof(encoded);
            check(TPipe_Util_serializeWithSerializerHandle(
                      thread, transformed, budget, 0, encoded, &encoded_size) == TPIPE_OK &&
                      strstr(encoded, "421") != NULL,
                  "typed serializer callback preserves encoded JSON");
            check(TPipe_Util_serializerRelease(thread, transformed) == TPIPE_OK,
                  "release callback-backed typed serializer");
        }
        if (callback != 0) check(TPipe_ReleaseLambda(thread, callback) == 1,
                                 "release typed serializer callback");

        char handle_schema[8192] = {0};
        char type_schema[8192] = {0};
        int handle_schema_size = (int)sizeof(handle_schema);
        int type_schema_size = (int)sizeof(type_schema);
        check(TPipe_Util_schemaForHandle(thread, budget, options,
                                         handle_schema, &handle_schema_size) == TPIPE_OK &&
                  TPipe_Util_schemaForType(thread, type_descriptor, options,
                                           type_schema, &type_schema_size) == TPIPE_OK &&
                  strcmp(handle_schema, type_schema) == 0,
              "schemaForHandle preserves serializer type context");
        handle_schema_size = (int)sizeof(handle_schema);
        type_schema_size = (int)sizeof(type_schema);
        check(TPipe_Util_inlinedSchemaForHandle(thread, budget, options,
                                                handle_schema, &handle_schema_size) == TPIPE_OK &&
                  TPipe_Util_inlinedSchemaForType(thread, type_descriptor, options,
                                                  type_schema, &type_schema_size) == TPIPE_OK &&
                  strcmp(handle_schema, type_schema) == 0,
              "inlinedSchemaForHandle preserves serializer type context");
        handle_schema_size = (int)sizeof(handle_schema);
        type_schema_size = (int)sizeof(type_schema);
        check(TPipe_Util_exampleForHandle(thread, budget, handle_schema,
                                          &handle_schema_size) == TPIPE_OK &&
                  TPipe_Util_exampleForType(thread, type_descriptor, type_schema,
                                             &type_schema_size) == TPIPE_OK &&
                  strcmp(handle_schema, type_schema) == 0,
              "exampleForHandle preserves serializer type context");
        handle_schema_size = (int)sizeof(handle_schema);
        type_schema_size = (int)sizeof(type_schema);
        check(TPipe_Util_examplePromptForHandle(thread, budget, handle_schema,
                                                &handle_schema_size) == TPIPE_OK &&
                  TPipe_Util_examplePromptForType(thread, type_descriptor, type_schema,
                                                  &type_schema_size) == TPIPE_OK &&
                  strcmp(handle_schema, type_schema) == 0,
              "examplePromptForHandle preserves serializer type context");

        tpipe_handle_t module = TPipe_Util_serializersModuleCreate(thread);
        tpipe_handle_t module_serializer = TPipe_Util_serializerForType(thread, type_descriptor);
        const char* descriptor = "{\"className\":\"com.TTT.Pipe.TokenBudgetSettings\",\"nullable\":false}";
        const char* any_descriptor = "{\"className\":\"kotlin.Any\",\"nullable\":false}";
        check(module != 0 && module_serializer != 0,
              "create fixed serializer-module registration handles");
        if (module != 0 && module_serializer != 0) {
            check(TPipe_Util_serializersModuleAddContextual(
                      thread, module, descriptor, module_serializer) == TPIPE_OK,
                  "register contextual serializer");
            tpipe_handle_t provider_module = TPipe_Util_serializersModuleCreate(thread);
            check(provider_module != 0 &&
                      TPipe_Util_serializersModuleAddContextualProvider(
                          thread, provider_module, descriptor, module_serializer) == TPIPE_OK,
                  "register fixed contextual provider");
            if (provider_module != 0) check(TPipe_Util_serializersModuleRelease(
                thread, provider_module) == TPIPE_OK, "release provider module");
            check(TPipe_Util_serializersModuleAddPolymorphic(
                      thread, module, any_descriptor, descriptor, module_serializer) == TPIPE_OK,
                  "register polymorphic serializer");
            check(TPipe_Util_serializersModuleAddPolymorphicDefaultSerializer(
                      thread, module, any_descriptor, module_serializer) == TPIPE_OK,
                  "register polymorphic default serializer");
            check(TPipe_Util_serializersModuleAddPolymorphicDefaultDeserializer(
                      thread, module, any_descriptor, module_serializer) == TPIPE_OK,
                  "register polymorphic default deserializer");
        }
        if (module_serializer != 0) check(TPipe_Util_serializerRelease(
            thread, module_serializer) == TPIPE_OK, "release module serializer");
        if (module != 0) check(TPipe_Util_serializersModuleRelease(
            thread, module) == TPIPE_OK, "release serializer module");
        check(TPipe_TokenBudgetSettings_release(thread, budget) == TPIPE_OK,
              "release typed reflection value");
    }

    tpipe_handle_t pointer = TPipe_P2PInterface_create(thread);
    tpipe_handle_t dummy = TPipe_Util_createContainerPtr(thread, pointer, "native-container");
    tpipe_handle_t pipeline = TPipe_Util_createContainerPtrAsPipeline(
        thread, pointer, dummy, "native-pipeline");
    tpipe_handle_t copy = TPipe_Util_copyPipeline(thread, pipeline, 0, 0);
    check(pointer != 0 && dummy != 0 && pipeline != 0 && copy != 0,
          "container-pointer and pipeline copy utilities preserve handles");
    if (dummy != 0) {
        check(TPipe_Util_getLowestContextWindowSize(
                  thread, "[0]") == TPIPE_ERR_INVALID_HANDLE,
              "lowest-context utility rejects stale pipe list");
        char handles[64];
        snprintf(handles, sizeof(handles), "[%llu]", (unsigned long long)dummy);
        check(TPipe_Util_getLowestContextWindowSize(thread, handles) == 8000,
              "lowest-context utility preserves DummyPipe context size");
    }
    if (copy != 0) check(TPipe_Pipeline_release(thread, copy) == TPIPE_OK,
                          "release copied pipeline");
    if (pipeline != 0) check(TPipe_Pipeline_release(thread, pipeline) == TPIPE_OK,
                             "release container pipeline");
    if (dummy != 0) check(TPipe_Pipe_release(thread, dummy) == TPIPE_OK,
                          "release container pipe");
    if (pointer != 0) check(TPipe_P2PInterface_release(thread, pointer) == TPIPE_OK,
                            "release container pointer source");

    tpipe_handle_t program = TPipe_Util_launchProgramAsync(thread, "[\"/bin/true\"]");
    check(program != 0 && TPipe_Util_programResultIsCancelled(thread, program) == 0,
          "program result cancellation state preserves active result");
    if (program != 0) check(TPipe_Util_programResultRelease(thread, program) == TPIPE_OK,
                            "release program result");

    char repaired[512] = {0};
    int repaired_size = (int)sizeof(repaired);
    check(TPipe_Util_repairJsonString(thread, "{maxTokens:430,}", repaired, &repaired_size) == TPIPE_OK &&
              strstr(repaired, "maxTokens") != NULL,
          "repairJsonString preserves malformed-JSON repair");

    int shutdown_status = TPipe_shutdown(thread);
    check(shutdown_status == TPIPE_OK, "shutdown TPipe");
    int finalize_status = TPipe_finalize(thread);
    check(finalize_status == TPIPE_OK, "finalize TPipe");
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 && teardown_status == 0 ? 0 : 1;
}
