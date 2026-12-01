#include "graalvm_abi.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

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

typedef int (*string_route)(graal_isolatethread_t*, const char*, char*, int*);
typedef int (*namespace_route)(graal_isolatethread_t*, const char*, const char*, const char*, char*, int*);

static char* read_string(
    graal_isolatethread_t* thread,
    const char* input,
    string_route route,
    const char* description) {
    int required = 0;
    int status = route(thread, input, NULL, &required);
    check(status == TPIPE_OK && required > 0, description);
    if (status != TPIPE_OK || required <= 0) return NULL;

    char* result = (char*) calloc((size_t) required, 1);
    check(result != NULL, "allocate string output buffer");
    if (result == NULL) return NULL;

    int capacity = required;
    status = route(thread, input, result, &capacity);
    check(status == TPIPE_OK && capacity == required, "read string through sized C output buffer");
    if (status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

static char* read_namespace_string(
    graal_isolatethread_t* thread,
    const char* first,
    const char* second,
    const char* third,
    namespace_route route,
    const char* description) {
    int required = 0;
    int status = route(thread, first, second, third, NULL, &required);
    check(status == TPIPE_OK && required > 0, description);
    if (status != TPIPE_OK || required <= 0) return NULL;

    char* result = (char*) calloc((size_t) required, 1);
    check(result != NULL, "allocate namespace output buffer");
    if (result == NULL) return NULL;

    int capacity = required;
    status = route(thread, first, second, third, result, &capacity);
    check(status == TPIPE_OK && capacity == required, "read namespace through sized C output buffer");
    if (status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

static void test_codec_round_trip(graal_isolatethread_t* thread) {
    const char* serialized = "{\"message\":\"TPipe ABI — naïve\",\"line\":\"first\\nsecond\"}";
    char* encoded = read_string(
        thread, serialized, TPipe_AgentCore_MemoryCodec_encode,
        "query encoded payload size from JVM codec");
    check(encoded != NULL && encoded[0] != '\0', "encode UTF-8 serialized payload");
    if (encoded == NULL) return;

    char* decoded = read_string(
        thread, encoded, TPipe_AgentCore_MemoryCodec_decode,
        "query decoded payload size from JVM codec");
    check(decoded != NULL && strcmp(decoded, serialized) == 0,
          "round-trip exact serialized UTF-8 content through C ABI");
    free(decoded);
    free(encoded);
}

static void test_checksum_and_buffer_errors(graal_isolatethread_t* thread) {
    char* checksum = read_string(
        thread, "abc", TPipe_AgentCore_MemoryCodec_checksum,
        "query SHA-256 checksum size");
    check(checksum != NULL && strcmp(
              checksum,
              "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad") == 0,
          "preserve JVM lowercase SHA-256 checksum");
    free(checksum);

    char tiny[1] = {0};
    int required = (int) sizeof(tiny);
    int status = TPipe_AgentCore_MemoryCodec_checksum(thread, "abc", tiny, &required);
    check(status == TPIPE_ERR_BUFFER_TOO_SMALL && required == 65,
          "report required NUL-terminated size for undersized output buffer");
}

static void test_chunk_boundaries(graal_isolatethread_t* thread) {
    const size_t encoded_length = 24005;
    char* encoded = (char*) malloc(encoded_length + 1);
    check(encoded != NULL, "allocate chunk-boundary payload");
    if (encoded == NULL) return;
    memset(encoded, 'x', encoded_length);
    encoded[encoded_length] = '\0';

    check(TPipe_AgentCore_MemoryCodec_chunkCount(thread, encoded) == 3,
          "split encoded payload using JVM chunk-count behavior");
    const int expected_lengths[] = {12000, 12000, 5};
    for (int index = 0; index < 3; ++index) {
        int required = 0;
        int status = TPipe_AgentCore_MemoryCodec_chunkAt(thread, encoded, index, NULL, &required);
        check(status == TPIPE_OK && required == expected_lengths[index] + 1,
              "query JVM chunk size including C terminator");
        if (status != TPIPE_OK || required != expected_lengths[index] + 1) continue;

        char* chunk = (char*) calloc((size_t) required, 1);
        check(chunk != NULL, "allocate chunk output buffer");
        if (chunk == NULL) continue;
        int capacity = required;
        status = TPipe_AgentCore_MemoryCodec_chunkAt(thread, encoded, index, chunk, &capacity);
        check(status == TPIPE_OK && (int) strlen(chunk) == expected_lengths[index],
              "read complete JVM chunk at requested index");
        free(chunk);
    }

    check(TPipe_AgentCore_MemoryCodec_chunkAt(thread, encoded, 3, NULL, &(int){0}) ==
              TPIPE_ERR_INVALID_ARGUMENT,
          "reject chunk index equal to chunk count");
    check(TPipe_AgentCore_MemoryCodec_chunkAt(thread, encoded, -1, NULL, &(int){0}) ==
              TPIPE_ERR_INVALID_ARGUMENT,
          "reject negative chunk index");
    free(encoded);
}

static void test_namespace_expansion(graal_isolatethread_t* thread) {
    const char* variables = "{\"tenant\":\"acme\",\"actor\":\"default\"}";
    const char* overrides = "{\"actor\":\"guest\"}";
    char* expanded = read_namespace_string(
        thread,
        "/tenant/{tenant}/actor/{actor}",
        variables,
        overrides,
        TPipe_AgentCore_MemoryNamespaceTemplate_expand,
        "query AgentCore namespace template expansion size");
    check(expanded != NULL && strcmp(expanded, "/tenant/acme/actor/guest") == 0,
          "preserve JVM template expansion and per-call override precedence");
    free(expanded);

    const char* strategies =
        "{\"facts\":{\"template\":\"users/{tenant}/actor-{actor}/facts/\","
        "\"variables\":{\"tenant\":\"acme\",\"actor\":\"default\"}}}";
    expanded = read_namespace_string(
        thread,
        strategies,
        "facts",
        "{\"actor\":\"7\"}",
        TPipe_AgentCore_MemoryNamespaceConfiguration_expand,
        "query AgentCore namespace strategy expansion size");
    check(expanded != NULL && strcmp(expanded, "users/acme/actor-7/facts/") == 0,
          "expand configured strategy through the public JVM configuration type");
    free(expanded);
}

static void test_namespace_validation(graal_isolatethread_t* thread) {
    int required = 0;
    check(TPipe_AgentCore_MemoryNamespaceTemplate_expand(
              thread, "users/{tenant}", "{}", "{}", NULL, &required) == TPIPE_ERR_UNKNOWN,
          "preserve JVM rejection of missing namespace variables");
    check(TPipe_AgentCore_MemoryNamespaceTemplate_expand(
              thread, "users/{tenant}", "{\"tenant\":42}", "{}", NULL, &required) == TPIPE_ERR_UNKNOWN,
          "reject non-string namespace variable values without coercion");
    check(TPipe_AgentCore_MemoryNamespaceConfiguration_expand(
              thread, "{}", "missing", "{}", NULL, &required) == TPIPE_ERR_UNKNOWN,
          "preserve JVM rejection of an unknown namespace strategy");

    char tiny[1] = {0};
    required = (int) sizeof(tiny);
    int status = TPipe_AgentCore_MemoryNamespaceTemplate_expand(
        thread, "users/{tenant}", "{\"tenant\":\"acme\"}", "{}", tiny, &required);
    check(status == TPIPE_ERR_BUFFER_TOO_SMALL && required == (int) strlen("users/acme") + 1,
          "report required NUL-terminated namespace output size");
}

static void test_memory_config_and_manifest(graal_isolatethread_t* thread) {
    char* resolved = read_string(
        thread,
        "{\"memoryId\":\"memory-42\"}",
        TPipe_AgentCore_MemoryConfig_resolve,
        "query AgentCore memory configuration size");
    check(resolved != NULL && strcmp(
              resolved,
              "{\"memoryId\":\"memory-42\",\"instanceId\":\"memory-42\","
              "\"contextNamespace\":\"/tpipe/memory-42/context\","
              "\"todoNamespace\":\"/tpipe/memory-42/todo\","
              "\"contextIndexNamespace\":\"/tpipe/memory-42/index/context\","
              "\"todoIndexNamespace\":\"/tpipe/memory-42/index/todo\"}") == 0,
          "resolve AgentCore memory configuration using the JVM constructor defaults");
    free(resolved);

    resolved = read_string(
        thread,
        "{\"memoryId\":\"memory-42\",\"instanceId\":\"tenant-7\","
        "\"contextNamespace\":\"/custom/context\"}",
        TPipe_AgentCore_MemoryConfig_resolve,
        "query overridden AgentCore memory configuration size");
    check(resolved != NULL && strstr(resolved, "\"todoNamespace\":\"/tpipe/tenant-7/todo\"") != NULL,
          "derive remaining AgentCore namespaces from the overridden instance id");
    check(resolved != NULL && strstr(resolved, "\"contextNamespace\":\"/custom/context\"") != NULL,
          "preserve explicitly configured AgentCore namespaces");
    free(resolved);

    check(TPipe_AgentCore_MemoryConfig_resolve(thread, "{}", NULL, &(int){0}) == TPIPE_ERR_UNKNOWN,
          "reject AgentCore memory configuration without its required memory id");
    check(TPipe_AgentCore_MemoryConfig_resolve(
              thread, "{\"memoryId\":42}", NULL, &(int){0}) == TPIPE_ERR_UNKNOWN,
          "reject non-string AgentCore memory configuration values");

    resolved = read_string(
        thread,
        "{\"key\":\"ctx/a\",\"kind\":\"CONTEXT\",\"revision\":3,"
        "\"generation\":5,\"chunkCount\":2,\"checksum\":\"abc\","
        "\"createdAt\":\"2026-09-25T00:00:00Z\"}",
        TPipe_AgentCore_MemoryManifest_resolve,
        "query AgentCore memory manifest size");
    check(resolved != NULL && strcmp(
              resolved,
              "{\"schemaVersion\":1,\"key\":\"ctx/a\",\"kind\":\"CONTEXT\","
              "\"revision\":3,\"generation\":5,\"chunkCount\":2,\"checksum\":\"abc\","
              "\"codec\":\"gzip+base64+sha256-serialized\",\"createdAt\":\"2026-09-25T00:00:00Z\"}") == 0,
          "resolve manifest schema and codec through AgentCore's JVM constructor defaults");
    free(resolved);

    check(TPipe_AgentCore_MemoryManifest_resolve(
              thread,
              "{\"key\":\"ctx/a\",\"kind\":\"CONTEXT\",\"revision\":\"3\","
              "\"generation\":5,\"chunkCount\":2,\"checksum\":\"abc\",\"createdAt\":\"now\"}",
              NULL,
              &(int){0}) == TPIPE_ERR_UNKNOWN,
          "reject string-encoded numeric manifest fields rather than coercing them");
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create native isolate");
    if (isolate_status != 0 || thread == NULL) {
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    check(TPipe_init(thread, NULL) == TPIPE_OK, "initialize TPipe ABI");
    check(TPipe_AgentCore_MemoryCodec_getMaxPayloadChars(thread) == 12000,
          "read selected-main maximum payload constant");
    test_codec_round_trip(thread);
    test_checksum_and_buffer_errors(thread);
    test_chunk_boundaries(thread);
    test_namespace_expansion(thread);
    test_namespace_validation(thread);
    test_memory_config_and_manifest(thread);

    check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe ABI");
    check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe ABI");
    graal_tear_down_isolate(thread);

    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
