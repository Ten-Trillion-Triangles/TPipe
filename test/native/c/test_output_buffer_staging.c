#include "graalvm_abi.h"

#include <limits.h>
#include <stdint.h>
#include <stdio.h>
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

#define CHECK_NULL_SIZE(description, expression) \
    check((expression) == TPIPE_ERR_NULL_ARGUMENT, (description))

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) {
        return 1;
    }

    int status = TPipe_init(thread, "{\"maxStringLength\":8}");
    check(status == TPIPE_OK, "initialize with eight-byte string limit");
    if (status != TPIPE_OK) {
        graal_tear_down_isolate(thread);
        return 1;
    }

    char no_size_output[16];
    CHECK_NULL_SIZE("Content_getBinaryBytes rejects null size pointer",
                    TPipe_Content_getBinaryBytes(thread, 0, 0, no_size_output, NULL));
    CHECK_NULL_SIZE("Content_getBinaryMime rejects null size pointer",
                    TPipe_Content_getBinaryMime(thread, 0, 0, no_size_output, NULL));
    CHECK_NULL_SIZE("Content_getBinaryFilename rejects null size pointer",
                    TPipe_Content_getBinaryFilename(thread, 0, 0, no_size_output, NULL));
    CHECK_NULL_SIZE("Context_getLoreBookValue rejects null size pointer",
                    TPipe_Context_getLoreBookValue(thread, 0, NULL, no_size_output, NULL));
    CHECK_NULL_SIZE("Context_getLoreBookKeyAt rejects null size pointer",
                    TPipe_Context_getLoreBookKeyAt(thread, 0, 0, no_size_output, NULL));
    CHECK_NULL_SIZE("Context_loreBookGetLinkedKeysJson rejects null size pointer",
                    TPipe_Context_loreBookGetLinkedKeysJson(thread, 0, NULL, no_size_output, NULL));
    CHECK_NULL_SIZE("Context_loreBookGetAliasKeysJson rejects null size pointer",
                    TPipe_Context_loreBookGetAliasKeysJson(thread, 0, NULL, no_size_output, NULL));
    CHECK_NULL_SIZE("Context_loreBookGetRequiredKeysJson rejects null size pointer",
                    TPipe_Context_loreBookGetRequiredKeysJson(thread, 0, NULL, no_size_output, NULL));
    CHECK_NULL_SIZE("MiniBank_getPageKeyAt rejects null size pointer",
                    TPipe_MiniBank_getPageKeyAt(thread, 0, 0, no_size_output, NULL));
    CHECK_NULL_SIZE("PumpStation_getPathJson rejects null size pointer",
                    TPipe_PumpStation_getPathJson(thread, 0, NULL, no_size_output, NULL));
    CHECK_NULL_SIZE("PumpStation_getPathDescription rejects null size pointer",
                    TPipe_PumpStation_getPathDescription(thread, 0, NULL, no_size_output, NULL));
    CHECK_NULL_SIZE("PumpStation_getPathSchema rejects null size pointer",
                    TPipe_PumpStation_getPathSchema(thread, 0, NULL, no_size_output, NULL));
    CHECK_NULL_SIZE("PumpStation_getPathDispatchHint rejects null size pointer",
                    TPipe_PumpStation_getPathDispatchHint(thread, 0, NULL, no_size_output, NULL));
    CHECK_NULL_SIZE("AuthRegistry_getToken rejects null size pointer",
                    TPipe_AuthRegistry_getToken(thread, NULL, no_size_output, NULL));
    CHECK_NULL_SIZE("PcpRegistry_getStdioOptionJson rejects null size pointer",
                    TPipe_PcpRegistry_getStdioOptionJson(thread, 0, no_size_output, NULL));
    CHECK_NULL_SIZE("PcpRegistry_getTPipeOptionJson rejects null size pointer",
                    TPipe_PcpRegistry_getTPipeOptionJson(thread, 0, no_size_output, NULL));
    CHECK_NULL_SIZE("PcpRegistry_getHttpOptionJson rejects null size pointer",
                    TPipe_PcpRegistry_getHttpOptionJson(thread, 0, no_size_output, NULL));
    CHECK_NULL_SIZE("SigV4 HMAC rejects null size pointer",
                    TPipe_GenericOpenAI_SigV4_hmacSha256(thread, "key", 3, "data", 4,
                                                         no_size_output, NULL));
    CHECK_NULL_SIZE("password decode rejects null size pointer",
                    TPipe_HashedPassword_decode(thread, "AA==", (unsigned char*)no_size_output, NULL));

    tpipe_handle_t pipe = TPipe_Pipe_create(thread);
    const char expected_name[] = "12345678";
    check(pipe != 0, "create Pipe");
    if (pipe != 0) {
        check(TPipe_Pipe_setName(thread, pipe, expected_name) == TPIPE_OK,
              "set an exactly-at-limit UTF-8 string");

        int required = 0;
        status = TPipe_Pipe_getName(thread, pipe, NULL, &required);
        check(status == TPIPE_OK && required == (int)sizeof(expected_name),
              "query exact-at-limit string size including terminator");

        struct {
            unsigned char before[8];
            char output[32];
            unsigned char after[8];
        } guarded;
        memset(&guarded, 0xa5, sizeof(guarded));
        int declared_capacity = INT_MAX;
        status = TPipe_Pipe_getName(thread, pipe, guarded.output, &declared_capacity);
        check(status == TPIPE_OK && declared_capacity == required &&
                  memcmp(guarded.output, expected_name, sizeof(expected_name)) == 0,
              "large declared C capacity returns exact bounded string");
        int guards_intact = 1;
        for (size_t i = 0; i < sizeof(guarded.before); ++i) {
            guards_intact &= guarded.before[i] == 0xa5;
            guards_intact &= guarded.after[i] == 0xa5;
        }
        check(guards_intact, "large declared capacity does not overwrite C guard bytes");

        const char expected_model[] = "model123";
        check(TPipe_Pipe_setModel(thread, pipe, expected_model) == TPIPE_OK,
              "set an exactly-at-limit string through the field bridge");
        struct {
            unsigned char before[8];
            char output[32];
            unsigned char after[8];
        } guarded_model;
        memset(&guarded_model, 0xa5, sizeof(guarded_model));
        int model_capacity = INT_MAX;
        status = TPipe_Pipe_getModel(thread, pipe, guarded_model.output, &model_capacity);
        check(status == TPIPE_OK && model_capacity == (int)sizeof(expected_model) &&
                  memcmp(guarded_model.output, expected_model, sizeof(expected_model)) == 0,
              "pointer-based string staging accepts a large declared capacity");
        guards_intact = 1;
        for (size_t i = 0; i < sizeof(guarded_model.before); ++i) {
            guards_intact &= guarded_model.before[i] == 0xa5;
            guards_intact &= guarded_model.after[i] == 0xa5;
        }
        check(guards_intact, "pointer-based staging preserves C guard bytes");

        check(TPipe_Pipe_release(thread, pipe) == TPIPE_OK, "release Pipe");
    }

    tpipe_handle_t content = TPipe_Content_create(thread);
    check(content != 0, "create Content");
    if (content != 0) {
        char no_size_output[16];
        check(TPipe_Content_getBinaryBytes(thread, content, 0, no_size_output, NULL) ==
                  TPIPE_ERR_NULL_ARGUMENT,
              "binary content getter rejects a null size pointer");
        check(TPipe_Content_getBinaryMime(thread, content, 0, no_size_output, NULL) ==
                  TPIPE_ERR_NULL_ARGUMENT,
              "binary MIME getter rejects a null size pointer");

        unsigned char payload[96];
        for (size_t i = 0; i < sizeof(payload); ++i) payload[i] = (unsigned char)i;
        check(TPipe_Content_addBinary(thread, content, payload, (int)sizeof(payload),
                                      "application/octet-stream", "payload.bin") == TPIPE_OK,
              "add raw payload larger than the string limit");

        int required = 0;
        status = TPipe_Content_getBinaryBytes(thread, content, 0, NULL, &required);
        check(status == TPIPE_OK && required == (int)sizeof(payload) + 1,
              "query raw payload size without applying string limit");

        struct {
            unsigned char before[8];
            unsigned char copied[128];
            unsigned char after[8];
        } guarded_payload;
        memset(&guarded_payload, 0xa5, sizeof(guarded_payload));
        int capacity = INT_MAX;
        status = TPipe_Content_getBinaryBytes(thread, content, 0,
                                              (char*)guarded_payload.copied, &capacity);
        check(status == TPIPE_OK && capacity == required &&
                  memcmp(guarded_payload.copied, payload, sizeof(payload)) == 0 &&
                  guarded_payload.copied[sizeof(payload)] == 0,
              "raw payload round-trips beyond the configured string limit");
        int guards_intact = 1;
        for (size_t i = 0; i < sizeof(guarded_payload.before); ++i) {
            guards_intact &= guarded_payload.before[i] == 0xa5;
            guards_intact &= guarded_payload.after[i] == 0xa5;
        }
        check(guards_intact, "raw payload copy respects actual result size, not declared capacity");

        unsigned char undersized_payload[8];
        memset(undersized_payload, 0xa5, sizeof(undersized_payload));
        int undersized_capacity = (int)sizeof(undersized_payload);
        status = TPipe_Content_getBinaryBytes(thread, content, 0,
                                              (char*)undersized_payload, &undersized_capacity);
        check(status == TPIPE_ERR_BUFFER_TOO_SMALL && undersized_capacity == required,
              "undersized raw payload reports required size and buffer-too-small status");
        int undersized_unchanged = 1;
        for (size_t i = 0; i < sizeof(undersized_payload); ++i) {
            undersized_unchanged &= undersized_payload[i] == 0xa5;
        }
        check(undersized_unchanged, "undersized raw payload leaves caller buffer unchanged");

        unsigned char negative_payload[16];
        memset(negative_payload, 0xa5, sizeof(negative_payload));
        int negative_capacity = -1;
        status = TPipe_Content_getBinaryBytes(thread, content, 0,
                                              (char*)negative_payload, &negative_capacity);
        check(status == TPIPE_ERR_UNKNOWN && negative_capacity == -1,
              "negative raw payload capacity preserves UNKNOWN status and size");
        int negative_payload_unchanged = 1;
        for (size_t i = 0; i < sizeof(negative_payload); ++i) {
            negative_payload_unchanged &= negative_payload[i] == 0xa5;
        }
        check(negative_payload_unchanged, "negative raw payload capacity leaves caller buffer unchanged");
        check(TPipe_Content_release(thread, content) == TPIPE_OK, "release Content");
    }

    const unsigned char key[] = {'k', 'e', 'y'};
    const char data[] = "The quick brown fox jumps over the lazy dog";
    const unsigned char expected_hmac[32] = {
        0xf7, 0xbc, 0x83, 0xf4, 0x30, 0x53, 0x84, 0x24,
        0xb1, 0x32, 0x98, 0xe6, 0xaa, 0x6f, 0xb1, 0x43,
        0xef, 0x4d, 0x59, 0xa1, 0x49, 0x46, 0x17, 0x59,
        0x97, 0x47, 0x9d, 0xbc, 0x2d, 0x1a, 0x3c, 0xd8
    };
    unsigned char hmac_no_size[sizeof(expected_hmac)] = {0};
    check(TPipe_GenericOpenAI_SigV4_hmacSha256(
              thread, (const char*)key, (int)sizeof(key), data, (int)strlen(data),
              (char*)hmac_no_size, NULL) == TPIPE_ERR_NULL_ARGUMENT,
          "raw HMAC getter rejects a null size pointer");
    struct {
        unsigned char before[8];
        unsigned char bytes[sizeof(expected_hmac)];
        unsigned char after[8];
    } guarded_hmac;
    memset(&guarded_hmac, 0xa5, sizeof(guarded_hmac));
    int hmac_size = INT_MAX;
    status = TPipe_GenericOpenAI_SigV4_hmacSha256(
        thread, (const char*)key, (int)sizeof(key), data, (int)strlen(data),
        (char*)guarded_hmac.bytes, &hmac_size);
    check(status == TPIPE_OK && hmac_size == (int)sizeof(expected_hmac) &&
              memcmp(guarded_hmac.bytes, expected_hmac, sizeof(expected_hmac)) == 0,
          "raw HMAC remains available above the string limit and ignores excess capacity");
    int hmac_guards_intact = 1;
    for (size_t i = 0; i < sizeof(guarded_hmac.before); ++i) {
        hmac_guards_intact &= guarded_hmac.before[i] == 0xa5;
        hmac_guards_intact &= guarded_hmac.after[i] == 0xa5;
    }
    check(hmac_guards_intact, "raw HMAC copy respects its fixed 32-byte result");

    unsigned char undersized_hmac[8];
    memset(undersized_hmac, 0xa5, sizeof(undersized_hmac));
    int undersized_hmac_size = (int)sizeof(undersized_hmac);
    status = TPipe_GenericOpenAI_SigV4_hmacSha256(
        thread, (const char*)key, (int)sizeof(key), data, (int)strlen(data),
        (char*)undersized_hmac, &undersized_hmac_size);
    check(status == TPIPE_ERR_BUFFER_TOO_SMALL &&
              undersized_hmac_size == (int)sizeof(expected_hmac),
          "undersized raw HMAC reports required size and buffer-too-small status");
    int undersized_hmac_unchanged = 1;
    for (size_t i = 0; i < sizeof(undersized_hmac); ++i) {
        undersized_hmac_unchanged &= undersized_hmac[i] == 0xa5;
    }
    check(undersized_hmac_unchanged, "undersized raw HMAC leaves caller buffer unchanged");

    unsigned char negative_hmac[32];
    memset(negative_hmac, 0xa5, sizeof(negative_hmac));
    int negative_hmac_size = -1;
    status = TPipe_GenericOpenAI_SigV4_hmacSha256(
        thread, (const char*)key, (int)sizeof(key), data, (int)strlen(data),
        (char*)negative_hmac, &negative_hmac_size);
    check(status == TPIPE_ERR_UNKNOWN && negative_hmac_size == -1,
          "negative raw HMAC capacity preserves UNKNOWN status and size");
    int negative_hmac_unchanged = 1;
    for (size_t i = 0; i < sizeof(negative_hmac); ++i) {
        negative_hmac_unchanged &= negative_hmac[i] == 0xa5;
    }
    check(negative_hmac_unchanged, "negative raw HMAC capacity leaves caller buffer unchanged");

    const char encoded[] = "AAECAwQFBgcICQoLDA0ODw==";
    const unsigned char expected_decoded[16] = {
        0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15
    };
    unsigned char decoded_no_size[32] = {0};
    check(TPipe_HashedPassword_decode(thread, encoded, decoded_no_size, NULL) ==
              TPIPE_ERR_NULL_ARGUMENT,
          "password decode rejects a null size pointer");
    struct {
        unsigned char before[8];
        unsigned char bytes[32];
        unsigned char after[8];
    } guarded_decoded;
    memset(&guarded_decoded, 0xa5, sizeof(guarded_decoded));
    int decoded_size = INT_MAX;
    status = TPipe_HashedPassword_decode(thread, encoded, guarded_decoded.bytes, &decoded_size);
    check(status == TPIPE_OK && decoded_size == (int)sizeof(expected_decoded) &&
              memcmp(guarded_decoded.bytes, expected_decoded, sizeof(expected_decoded)) == 0,
          "decoded binary remains available above the string limit with excess capacity");
    int decode_guards_intact = 1;
    for (size_t i = 0; i < sizeof(guarded_decoded.before); ++i) {
        decode_guards_intact &= guarded_decoded.before[i] == 0xa5;
        decode_guards_intact &= guarded_decoded.after[i] == 0xa5;
    }
    check(decode_guards_intact, "decoded binary copy respects its actual result size");

    unsigned char undersized_decoded[8];
    memset(undersized_decoded, 0xa5, sizeof(undersized_decoded));
    int undersized_decoded_size = (int)sizeof(undersized_decoded);
    status = TPipe_HashedPassword_decode(thread, encoded, undersized_decoded,
                                         &undersized_decoded_size);
    check(status == TPIPE_ERR_BUFFER_TOO_SMALL &&
              undersized_decoded_size == (int)sizeof(expected_decoded),
          "undersized decode reports required size and buffer-too-small status");
    int undersized_decoded_unchanged = 1;
    for (size_t i = 0; i < sizeof(undersized_decoded); ++i) {
        undersized_decoded_unchanged &= undersized_decoded[i] == 0xa5;
    }
    check(undersized_decoded_unchanged, "undersized decode leaves caller buffer unchanged");

    unsigned char negative_decoded[32];
    memset(negative_decoded, 0xa5, sizeof(negative_decoded));
    int negative_decoded_size = -1;
    status = TPipe_HashedPassword_decode(thread, encoded, negative_decoded,
                                         &negative_decoded_size);
    check(status == TPIPE_ERR_UNKNOWN && negative_decoded_size == -1,
          "negative decode capacity preserves UNKNOWN status and size");
    int negative_decoded_unchanged = 1;
    for (size_t i = 0; i < sizeof(negative_decoded); ++i) {
        negative_decoded_unchanged &= negative_decoded[i] == 0xa5;
    }
    check(negative_decoded_unchanged, "negative decode capacity leaves caller buffer unchanged");

    check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
    check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    graal_tear_down_isolate(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
