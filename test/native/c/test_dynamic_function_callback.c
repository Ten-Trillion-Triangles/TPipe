#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static int checks = 0;
static int failures = 0;
static int callback_hits = 0;
static int saw_string_argument_json = 0;
static int saw_dynamic_integer_as_string = 0;
static int saw_typed_integer_as_number = 0;

static tpipe_handle_t content_callback(uint64_t user_data, const char* arguments_json, size_t length) {
    (void)arguments_json;
    (void)length;
    return (tpipe_handle_t)user_data;
}

static tpipe_handle_t null_content_callback(uint64_t user_data, const char* arguments_json, size_t length) {
    (void)user_data;
    (void)arguments_json;
    (void)length;
    return 0;
}

static void check(int condition, const char* description) {
    checks += 1;
    if (condition) {
        printf("PASS: %s\n", description);
    } else {
        printf("FAIL: %s\n", description);
        failures += 1;
    }
}

static char* dynamic_callback(uint64_t user_data, const char* arguments_json, size_t length) {
    (void)user_data;
    callback_hits += 1;
    const char expected[] = "{\"mode\":\"fast\"}";
    saw_string_argument_json = arguments_json != NULL && length == sizeof(expected) - 1 &&
                               memcmp(arguments_json, expected, sizeof(expected) - 1) == 0;
    const char result[] = "dynamic-ok";
    char* copy = (char*)malloc(sizeof(result));
    if (copy != NULL) memcpy(copy, result, sizeof(result));
    return copy;
}

static char* dynamic_list_callback(uint64_t user_data, const char* arguments_json, size_t length) {
    (void)user_data;
    (void)arguments_json;
    (void)length;
    callback_hits += 1;
    const char result[] = "[\"first\",\"second\"]";
    char* copy = (char*)malloc(sizeof(result));
    if (copy != NULL) memcpy(copy, result, sizeof(result));
    return copy;
}

static char* dynamic_integer_callback(uint64_t user_data, const char* arguments_json, size_t length) {
    (void)user_data;
    callback_hits += 1;
    const char expected[] = "{\"count\":\"007\"}";
    saw_dynamic_integer_as_string = arguments_json != NULL && length == sizeof(expected) - 1 &&
                                   memcmp(arguments_json, expected, sizeof(expected) - 1) == 0;
    const char result[] = "count:007";
    char* copy = (char*)malloc(sizeof(result));
    if (copy != NULL) memcpy(copy, result, sizeof(result));
    return copy;
}

static char* typed_integer_callback(uint64_t user_data, const char* arguments_json, size_t length) {
    (void)user_data;
    callback_hits += 1;
    const char expected[] = "{\"count\":7}";
    saw_typed_integer_as_number = arguments_json != NULL && length == sizeof(expected) - 1 &&
                                  memcmp(arguments_json, expected, sizeof(expected) - 1) == 0;
    const char result[] = "typed:7";
    char* copy = (char*)malloc(sizeof(result));
    if (copy != NULL) memcpy(copy, result, sizeof(result));
    return copy;
}

static const char* signature_json(const char* name) {
    static char signature[512];
    snprintf(signature, sizeof(signature),
             "{\"name\":\"%s\",\"parameters\":["
             "{\"name\":\"mode\",\"type\":\"Enum\",\"kotlinType\":\"kotlin.String\","
             "\"isOptional\":false,\"defaultValue\":null,\"enumValues\":[\"safe\",\"fast\"],"
             "\"description\":\"Execution mode\"}],"
             "\"returnType\":{\"type\":\"String\",\"kotlinType\":\"kotlin.String\","
             "\"isNullable\":false,\"description\":\"\"},"
             "\"description\":\"Dynamic callback fixture\"}", name);
    return signature;
}

static const char* list_signature_json(void) {
    return "{\"name\":\"context_dynamic_list\",\"parameters\":["
           "{\"name\":\"mode\",\"type\":\"String\",\"kotlinType\":\"kotlin.String\","
           "\"isOptional\":false,\"defaultValue\":null,\"enumValues\":[],"
           "\"description\":\"Mode\"}],"
           "\"returnType\":{\"type\":\"List\","
           "\"kotlinType\":\"kotlin.collections.List<kotlin.String>\","
           "\"isNullable\":false,\"description\":\"\"},"
           "\"description\":\"Dynamic list callback fixture\"}";
}

static const char* integer_signature_json(const char* name) {
    static char signature[512];
    snprintf(signature, sizeof(signature),
             "{\"name\":\"%s\",\"parameters\":["
             "{\"name\":\"count\",\"type\":\"Int\",\"kotlinType\":\"kotlin.Int\","
             "\"isOptional\":false,\"defaultValue\":null,\"enumValues\":[],"
             "\"description\":\"Count\"}],"
             "\"returnType\":{\"type\":\"String\",\"kotlinType\":\"kotlin.String\","
             "\"isNullable\":false,\"description\":\"\"},"
             "\"description\":\"Integer callback fixture\"}", name);
    return signature;
}

static const char* content_signature_json(const char* name) {
    static char signature[512];
    snprintf(signature, sizeof(signature),
             "{\"name\":\"%s\",\"parameters\":[],"
             "\"returnType\":{\"type\":\"Object\","
             "\"kotlinType\":\"com.TTT.Pipe.MultimodalContent\","
             "\"isNullable\":false,\"description\":\"\"},"
             "\"description\":\"Structured content callback fixture\"}", name);
    return signature;
}

static const char* nullable_content_signature_json(const char* name) {
    static char signature[512];
    snprintf(signature, sizeof(signature),
             "{\"name\":\"%s\",\"parameters\":[],"
             "\"returnType\":{\"type\":\"Object\","
             "\"kotlinType\":\"com.TTT.Pipe.MultimodalContent?\","
             "\"isNullable\":true,\"description\":\"\"},"
             "\"description\":\"Nullable structured content callback fixture\"}", name);
    return signature;
}

static int invoke(graal_isolatethread_t* thread, const char* name, const char* arguments,
                  char* result, int* result_size) {
    return TPipe_FunctionRegistry_invokeJson(thread, name, arguments, result, result_size);
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) return 1;

    check(TPipe_init(thread, NULL) == TPIPE_OK, "initialize TPipe");
    tpipe_handle_t context = TPipe_PcpContext_create(thread);
    check(context != 0, "create PCP context");

    tpipe_callback_token_t context_token = TPipe_RegisterLambda(
        thread, TPIPE_CALLBACK_KIND_STRING_STRING, (void*)dynamic_callback, 0);
    check(context_token != 0, "register context dynamic callback");
    check(TPipe_PcpContext_bindDynamicCallbackFunction(
              thread, context, "context_dynamic", signature_json("context_dynamic"), context_token) == TPIPE_OK,
          "bind DynamicFunction-compatible C callback");
    check(TPipe_PcpContext_getTPipeOptionCount(thread, context) == 1,
          "dynamic binding adds PCP option metadata");

    char output[256] = {0};
    int output_size = (int)sizeof(output);
    int status = invoke(thread, "context_dynamic", "{\"mode\":\"fast\"}", output, &output_size);
    check(status == TPIPE_OK && strcmp(output, "dynamic-ok") == 0,
          "invoke dynamic handler and preserve formatted result");
    check(callback_hits == 1 && saw_string_argument_json,
          "dynamic handler receives validated original string arguments");

    tpipe_callback_token_t list_token = TPipe_RegisterLambda(
        thread, TPIPE_CALLBACK_KIND_STRING_STRING, (void*)dynamic_list_callback, 0);
    check(list_token != 0, "register dynamic collection callback");
    check(TPipe_PcpContext_bindDynamicCallbackFunction(
              thread, context, "context_dynamic_list", list_signature_json(), list_token) == TPIPE_OK,
          "bind dynamic collection callback");
    output_size = (int)sizeof(output);
    status = invoke(thread, "context_dynamic_list", "{\"mode\":\"fast\"}", output, &output_size);
    check(status == TPIPE_OK && strcmp(output, "[\"first\",\"second\"]") == 0 && callback_hits == 2,
          "dynamic collection result is not encoded a second time");

    output_size = (int)sizeof(output);
    status = invoke(thread, "context_dynamic", "{\"mode\":\"unsafe\"}", output, &output_size);
    check(status != TPIPE_OK && callback_hits == 2,
          "enum validation rejects invalid input before C handler runs");

    check(TPipe_PcpContext_unbindCallbackFunction(thread, context, "context_dynamic") == TPIPE_OK,
          "unbind dynamic callback and restore prior registry value");
    check(TPipe_PcpContext_getTPipeOptionCount(thread, context) == 1,
          "unbind removes only the matching dynamic PCP option metadata");
    output_size = (int)sizeof(output);
    check(invoke(thread, "context_dynamic", "{\"mode\":\"fast\"}", output, &output_size) != TPIPE_OK,
          "unbound dynamic callback is no longer invokable");
    check(TPipe_ReleaseLambda(thread, context_token) == 1,
          "release context dynamic callback token after unbind");

    tpipe_callback_token_t registry_token = TPipe_RegisterLambda(
        thread, TPIPE_CALLBACK_KIND_STRING_STRING, (void*)dynamic_callback, 0);
    check(registry_token != 0, "register process-wide dynamic callback");
    check(TPipe_FunctionRegistry_registerDynamicCallbackJson(
              thread, "registry_dynamic", signature_json("registry_dynamic"), registry_token) == TPIPE_OK,
          "register process-wide DynamicFunction-compatible callback");
    output_size = (int)sizeof(output);
    status = invoke(thread, "registry_dynamic", "{\"mode\":\"fast\"}", output, &output_size);
    check(status == TPIPE_OK && strcmp(output, "dynamic-ok") == 0 && callback_hits == 3,
          "invoke process-wide dynamic callback");
    check(TPipe_FunctionRegistry_unregisterCallback(thread, "registry_dynamic") == TPIPE_OK,
          "unregister process-wide dynamic callback");
    check(TPipe_ReleaseLambda(thread, registry_token) == 1,
          "release process-wide callback token after unregister");

    tpipe_callback_token_t dynamic_integer_token = TPipe_RegisterLambda(
        thread, TPIPE_CALLBACK_KIND_STRING_STRING, (void*)dynamic_integer_callback, 0);
    check(dynamic_integer_token != 0, "register dynamic integer callback");
    check(TPipe_PcpContext_bindDynamicCallbackFunction(
              thread, context, "context_dynamic_integer",
              integer_signature_json("context_dynamic_integer"), dynamic_integer_token) == TPIPE_OK,
          "bind dynamic integer callback");
    output_size = (int)sizeof(output);
    status = invoke(thread, "context_dynamic_integer", "{\"count\":\"007\"}", output, &output_size);
    check(status == TPIPE_OK && strcmp(output, "count:007") == 0 &&
              callback_hits == 4 && saw_dynamic_integer_as_string,
          "dynamic callback preserves the original string for an Int parameter");
    check(TPipe_PcpContext_unbindCallbackFunction(
              thread, context, "context_dynamic_integer") == TPIPE_OK,
          "unbind dynamic integer callback");
    check(TPipe_ReleaseLambda(thread, dynamic_integer_token) == 1,
          "release dynamic integer callback token after unbind");

    tpipe_callback_token_t typed_integer_token = TPipe_RegisterLambda(
        thread, TPIPE_CALLBACK_KIND_STRING_STRING, (void*)typed_integer_callback, 0);
    check(typed_integer_token != 0, "register typed integer callback");
    check(TPipe_PcpContext_bindCallbackFunction(
              thread, context, "context_typed_integer",
              integer_signature_json("context_typed_integer"), typed_integer_token) == TPIPE_OK,
          "bind existing typed callback route");
    output_size = (int)sizeof(output);
    status = invoke(thread, "context_typed_integer", "{\"count\":\"007\"}", output, &output_size);
    check(status == TPIPE_OK && strcmp(output, "typed:7") == 0 &&
              callback_hits == 5 && saw_typed_integer_as_number,
          "existing typed callback still receives converted Int arguments");
    check(TPipe_PcpContext_unbindCallbackFunction(
              thread, context, "context_typed_integer") == TPIPE_OK,
          "unbind typed integer callback");
    check(TPipe_ReleaseLambda(thread, typed_integer_token) == 1,
          "release typed integer callback token after unbind");

    tpipe_handle_t content = TPipe_Content_create(thread);
    check(content != 0, "create structured callback result content");
    check(TPipe_Content_setText(thread, content, "from C content callback") == TPIPE_OK,
          "set structured callback result text");
    tpipe_callback_token_t content_token = TPipe_RegisterLambda(
        thread, TPIPE_CALLBACK_KIND_STRING_CONTENT,
        (void*)content_callback, (void*)(uintptr_t)content);
    check(content_token != 0, "register structured PCP callback");
    check(TPipe_PcpContext_bindCallbackFunction(
              thread, context, "content_kind_mismatch",
              signature_json("content_kind_mismatch"), content_token) == -5,
          "reject structured callback for a textual return signature");
    check(TPipe_PcpContext_bindCallbackFunction(
              thread, context, "context_typed_content",
              content_signature_json("context_typed_content"), content_token) == TPIPE_OK,
          "bind structured content-returning PCP callback");
    char content_output[1024] = {0};
    int content_output_size = (int)sizeof(content_output);
    status = invoke(thread, "context_typed_content", "{}", content_output, &content_output_size);
    check(status == TPIPE_OK && strstr(content_output, "from C content callback") != NULL,
          "invoke callback and preserve its MultimodalContent return object");
    int consumed_content_size = 0;
    check(TPipe_Content_getText(thread, content, NULL, &consumed_content_size) == -2,
          "consume the callback-returned content handle after retaining its object");
    check(TPipe_PcpContext_unbindCallbackFunction(
              thread, context, "context_typed_content") == TPIPE_OK,
          "unbind structured content callback");
    check(TPipe_ReleaseLambda(thread, content_token) == 1,
          "release structured content callback token after unbind");

    tpipe_callback_token_t null_content_token = TPipe_RegisterLambda(
        thread, TPIPE_CALLBACK_KIND_STRING_CONTENT,
        (void*)null_content_callback, NULL);
    check(null_content_token != 0, "register nullable structured PCP callback");
    check(TPipe_PcpContext_bindCallbackFunction(
              thread, context, "context_nullable_content",
              nullable_content_signature_json("context_nullable_content"), null_content_token) == TPIPE_OK,
          "bind nullable structured content callback");
    char null_content_output[32] = {0};
    int null_content_output_size = (int)sizeof(null_content_output);
    status = invoke(thread, "context_nullable_content", "{}",
                    null_content_output, &null_content_output_size);
    check(status == TPIPE_OK && null_content_output[0] == '\0',
          "allow a null callback result only for a nullable return signature");
    check(TPipe_PcpContext_unbindCallbackFunction(
              thread, context, "context_nullable_content") == TPIPE_OK,
          "unbind nullable structured content callback");
    check(TPipe_ReleaseLambda(thread, null_content_token) == 1,
          "release nullable structured callback token after unbind");

    tpipe_handle_t path = TPipe_PathObject_create(thread);
    tpipe_handle_t path_output = TPipe_Content_create(thread);
    check(path != 0 && path_output != 0, "create PathObject structured-result fixture");
    check(TPipe_PathObject_setPathName(thread, path, "structured-callback-path") == TPIPE_OK,
          "name PathObject structured-result fixture");
    check(TPipe_Content_setText(thread, path_output, "from C PathObject callback") == TPIPE_OK,
          "set PathObject callback result text");
    const unsigned char path_binary[] = {0x00, 0x01, 0x7f, 0xff};
    check(TPipe_Content_addBinary(thread, path_output, path_binary, (int)sizeof(path_binary),
                                  "application/octet-stream", "path-result.bin") == TPIPE_OK,
          "attach binary payload to PathObject callback result");
    check(TPipe_Content_setMetadataJson(thread, path_output, "{\"origin\":\"native callback\"}") == TPIPE_OK,
          "attach metadata to PathObject callback result");
    check(TPipe_Content_SetTerminatePipeline(thread, path_output, 1) == TPIPE_OK &&
              TPipe_Content_SetInteruptPipeline(thread, path_output, 1) == TPIPE_OK &&
              TPipe_Content_SetRepeatPipe(thread, path_output, 1) == TPIPE_OK &&
              TPipe_Content_SetPassPipeline(thread, path_output, 1) == TPIPE_OK,
          "set PathObject callback result control flags");
    tpipe_callback_token_t path_content_token = TPipe_RegisterLambda(
        thread, TPIPE_CALLBACK_KIND_STRING_CONTENT,
        (void*)content_callback, (void*)(uintptr_t)path_output);
    check(path_content_token != 0, "register PathObject structured-content callback");
    check(TPipe_PathObject_bindCallbackFunction(
              thread, path, "path_structured_content",
              content_signature_json("path_structured_content"), path_content_token) == TPIPE_OK,
          "bind structured C callback to PathObject PCP schema");
    tpipe_handle_t path_input = TPipe_Content_create(thread);
    check(path_input != 0, "create PathObject PCP request content");
    check(TPipe_Content_setText(
              thread, path_input,
              "{\"tPipeContextOptions\":{\"functionName\":\"path_structured_content\"}}") == TPIPE_OK,
          "encode text-based PCP request for standalone PathObject execution");
    tpipe_handle_t path_result = TPipe_P2PInterface_executeLocal(thread, path, path_input);
    check(path_result != 0 && (int64_t)path_result > 0,
          "execute PathObject PCP callback through the generic P2P local entrypoint");
    if (path_result != 0 && (int64_t)path_result > 0) {
        char path_result_text[128] = {0};
        int path_result_text_size = (int)sizeof(path_result_text);
        check(TPipe_Content_getText(thread, path_result, path_result_text, &path_result_text_size) == TPIPE_OK &&
                  strcmp(path_result_text, "from C PathObject callback") == 0,
              "PathObject returns the structured callback content text");
        check(TPipe_Content_getBinaryCount(thread, path_result) == 1 &&
                  TPipe_Content_getBinaryVariant(thread, path_result, 0) == TPIPE_CONTENT_VARIANT_BYTES,
              "PathObject preserves the callback binary-content variant");
        unsigned char returned_binary[sizeof(path_binary) + 1] = {0};
        int returned_binary_size = (int)sizeof(returned_binary);
        int returned_binary_status = TPipe_Content_getBinaryBytes(
            thread, path_result, 0, (char*)returned_binary, &returned_binary_size);
        check(returned_binary_status == TPIPE_OK &&
                  returned_binary_size == (int)sizeof(path_binary) + 1 &&
                  memcmp(returned_binary, path_binary, sizeof(path_binary)) == 0,
              "PathObject preserves callback binary bytes and C terminator size");
        int path_metadata_size = 0;
        int path_metadata_status = TPipe_Content_getMetadataJson(
            thread, path_result, NULL, &path_metadata_size);
        char* path_metadata = path_metadata_size > 0
                                  ? (char*)calloc((size_t)path_metadata_size, 1)
                                  : NULL;
        if (path_metadata_status == TPIPE_OK && path_metadata != NULL) {
            path_metadata_status = TPipe_Content_getMetadataJson(
                thread, path_result, path_metadata, &path_metadata_size);
        }
        check(path_metadata_status == TPIPE_OK && path_metadata != NULL &&
                  strstr(path_metadata, "native callback") != NULL &&
                  strstr(path_metadata, "pcpOutput") != NULL,
              "PathObject preserves callback metadata and appends PCP output metadata");
        free(path_metadata);
        check(TPipe_Content_IsTerminatePipeline(thread, path_result) == 1 &&
                  TPipe_Content_IsInteruptPipeline(thread, path_result) == 1 &&
                  TPipe_Content_IsRepeatPipe(thread, path_result) == 1 &&
                  TPipe_Content_IsPassPipeline(thread, path_result) == 1,
              "PathObject preserves callback pipeline-control flags");
        check(TPipe_Content_release(thread, path_result) == TPIPE_OK,
              "release standalone PathObject structured result handle");
    }
    check(TPipe_PathObject_unbindCallbackFunction(
              thread, path, "path_structured_content") == TPIPE_OK,
          "unbind PathObject structured callback after execution");
    check(TPipe_ReleaseLambda(thread, path_content_token) == 1,
          "release PathObject structured callback token after unbind");
    tpipe_callback_token_t failing_path_content_token = TPipe_RegisterLambda(
        thread, TPIPE_CALLBACK_KIND_STRING_CONTENT,
        (void*)null_content_callback, NULL);
    check(failing_path_content_token != 0,
          "register null structured callback for a non-null PathObject result");
    check(TPipe_PathObject_bindCallbackFunction(
              thread, path, "path_null_content",
              content_signature_json("path_null_content"), failing_path_content_token) == TPIPE_OK,
          "bind non-null structured callback failure case to PathObject");
    check(TPipe_Content_setText(
              thread, path_input,
              "{\"tPipeContextOptions\":{\"functionName\":\"path_null_content\"}}") == TPIPE_OK,
          "encode PCP request for failing PathObject callback");
    tpipe_handle_t failed_path_result = TPipe_P2PInterface_executeLocal(thread, path, path_input);
    check((int64_t)failed_path_result == -1,
          "surface configured PCP callback failure instead of passing the request through");
    check(TPipe_PathObject_unbindCallbackFunction(
              thread, path, "path_null_content") == TPIPE_OK,
          "unbind failing PathObject structured callback");
    check(TPipe_ReleaseLambda(thread, failing_path_content_token) == 1,
          "release failing PathObject callback token after unbind");
    check(TPipe_Content_release(thread, path_input) == TPIPE_OK,
          "release PathObject PCP request content");
    check(TPipe_PathObject_release(thread, path) == TPIPE_OK,
          "release PathObject structured-result fixture");

    const char* context_owner_name = "ownership_context_first";
    tpipe_callback_token_t context_owner_token = TPipe_RegisterLambda(
        thread, TPIPE_CALLBACK_KIND_STRING_STRING, (void*)dynamic_callback, 0);
    tpipe_callback_token_t rejected_registry_token = TPipe_RegisterLambda(
        thread, TPIPE_CALLBACK_KIND_STRING_STRING, (void*)dynamic_callback, 0);
    check(context_owner_token != 0 && rejected_registry_token != 0,
          "register callback tokens for context-first ownership collision");
    check(TPipe_PcpContext_bindDynamicCallbackFunction(
              thread, context, context_owner_name,
              signature_json(context_owner_name), context_owner_token) == TPIPE_OK,
          "bind context-first ownership callback");
    check(TPipe_FunctionRegistry_registerDynamicCallbackJson(
              thread, context_owner_name, signature_json(context_owner_name), rejected_registry_token) == -5,
          "reject process-wide callback while context owns the same name");
    output_size = (int)sizeof(output);
    status = invoke(thread, context_owner_name, "{\"mode\":\"fast\"}", output, &output_size);
    check(status == TPIPE_OK && strcmp(output, "dynamic-ok") == 0 && callback_hits == 6,
          "context callback remains installed after ownership collision");
    check(TPipe_PcpContext_unbindCallbackFunction(thread, context, context_owner_name) == TPIPE_OK,
          "release context-first callback ownership");
    check(TPipe_ReleaseLambda(thread, context_owner_token) == 1,
          "release context-first callback token after unbind");
    check(TPipe_FunctionRegistry_registerDynamicCallbackJson(
              thread, context_owner_name, signature_json(context_owner_name), rejected_registry_token) == TPIPE_OK,
          "process-wide callback can claim the name after context unbind");
    check(TPipe_FunctionRegistry_unregisterCallback(thread, context_owner_name) == TPIPE_OK,
          "unregister process-wide callback after context-first collision");
    check(TPipe_ReleaseLambda(thread, rejected_registry_token) == 1,
          "release process-wide callback token after unregister");

    const char* registry_owner_name = "ownership_registry_first";
    tpipe_callback_token_t registry_owner_token = TPipe_RegisterLambda(
        thread, TPIPE_CALLBACK_KIND_STRING_STRING, (void*)dynamic_callback, 0);
    tpipe_callback_token_t rejected_context_token = TPipe_RegisterLambda(
        thread, TPIPE_CALLBACK_KIND_STRING_STRING, (void*)dynamic_callback, 0);
    check(registry_owner_token != 0 && rejected_context_token != 0,
          "register callback tokens for registry-first ownership collision");
    check(TPipe_FunctionRegistry_registerDynamicCallbackJson(
              thread, registry_owner_name, signature_json(registry_owner_name), registry_owner_token) == TPIPE_OK,
          "bind registry-first ownership callback");
    check(TPipe_PcpContext_bindDynamicCallbackFunction(
              thread, context, registry_owner_name,
              signature_json(registry_owner_name), rejected_context_token) == -5,
          "reject context callback while process-wide registry owns the same name");
    output_size = (int)sizeof(output);
    status = invoke(thread, registry_owner_name, "{\"mode\":\"fast\"}", output, &output_size);
    check(status == TPIPE_OK && strcmp(output, "dynamic-ok") == 0 && callback_hits == 7,
          "process-wide callback remains installed after ownership collision");
    check(TPipe_FunctionRegistry_unregisterCallback(thread, registry_owner_name) == TPIPE_OK,
          "release registry-first callback ownership");
    check(TPipe_ReleaseLambda(thread, registry_owner_token) == 1,
          "release registry-first callback token after unregister");
    check(TPipe_PcpContext_bindDynamicCallbackFunction(
              thread, context, registry_owner_name,
              signature_json(registry_owner_name), rejected_context_token) == TPIPE_OK,
          "context callback can claim the name after registry unbind");
    output_size = (int)sizeof(output);
    status = invoke(thread, registry_owner_name, "{\"mode\":\"fast\"}", output, &output_size);
    check(status == TPIPE_OK && strcmp(output, "dynamic-ok") == 0 && callback_hits == 8,
          "context callback runs after reverse-order ownership handoff");
    check(TPipe_PcpContext_unbindCallbackFunction(thread, context, registry_owner_name) == TPIPE_OK,
          "unbind context callback after reverse-order ownership handoff");
    check(TPipe_ReleaseLambda(thread, rejected_context_token) == 1,
          "release context callback token after reverse-order handoff");

    const char* replacement_name = "ownership_same_scope_rebind";
    tpipe_callback_token_t replaced_token = TPipe_RegisterLambda(
        thread, TPIPE_CALLBACK_KIND_STRING_STRING, (void*)dynamic_callback, 0);
    tpipe_callback_token_t replacement_token = TPipe_RegisterLambda(
        thread, TPIPE_CALLBACK_KIND_STRING_STRING, (void*)dynamic_callback, 0);
    check(replaced_token != 0 && replacement_token != 0,
          "register callback tokens for same-scope replacement");
    check(TPipe_PcpContext_bindDynamicCallbackFunction(
              thread, context, replacement_name,
              signature_json(replacement_name), replaced_token) == TPIPE_OK,
          "bind initial same-scope callback");
    check(TPipe_PcpContext_bindDynamicCallbackFunction(
              thread, context, replacement_name,
              signature_json(replacement_name), replacement_token) == TPIPE_OK,
          "replace a callback within the same scope");
    check(TPipe_ReleaseLambda(thread, replaced_token) == 1,
          "release replaced callback token after same-scope rebind");
    check(TPipe_PcpContext_unbindCallbackFunction(thread, context, replacement_name) == TPIPE_OK,
          "unbind replacement without restoring the replaced callback");
    check(TPipe_ReleaseLambda(thread, replacement_token) == 1,
          "release current callback token after unbind");
    int names_size = 0;
    check(TPipe_FunctionRegistry_getFunctionNamesJson(thread, NULL, &names_size) == TPIPE_OK && names_size > 0,
          "query registry names after same-scope replacement cleanup");
    char* names_json = names_size > 0 ? (char*)calloc((size_t)names_size, 1) : NULL;
    check(names_json != NULL &&
              TPipe_FunctionRegistry_getFunctionNamesJson(thread, names_json, &names_size) == TPIPE_OK &&
              strstr(names_json, replacement_name) == NULL,
          "unbound replacement does not resurrect a released callback");
    free(names_json);

    check(TPipe_PcpContext_release(thread, context) == TPIPE_OK, "release PCP context");
    check(TPipe_ReleaseLambda(thread, list_token) == 1,
          "release context collection callback token after context cleanup");
    check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
    check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 && teardown_status == 0 ? 0 : 1;
}
