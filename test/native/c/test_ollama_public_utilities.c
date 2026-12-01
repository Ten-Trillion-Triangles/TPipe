#define _POSIX_C_SOURCE 200809L

#include "graalvm_abi.h"

#include <arpa/inet.h>
#include <errno.h>
#include <stdatomic.h>
#include <signal.h>
#include <stdio.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <sys/socket.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <unistd.h>

static int checks = 0;
static int failures = 0;
#define STREAM_COMPLETION_CALLBACK_CAPACITY 2
#define STREAM_CALLBACK_EVENT_CAPACITY 3
#define STREAM_CALLBACK_CHUNK_CAPACITY 128
#define PIPE_CALLBACK_EVENT_CAPACITY 3
#define PIPE_CALLBACK_TEXT_CAPACITY 256

typedef struct {
    uintptr_t user_data;
    size_t length;
    char chunk[STREAM_CALLBACK_CHUNK_CAPACITY];
} stream_callback_event;

typedef struct {
    size_t count;
    int overflow;
    size_t completion_count;
    uintptr_t completion_user_data[STREAM_COMPLETION_CALLBACK_CAPACITY];
    stream_callback_event events[STREAM_CALLBACK_EVENT_CAPACITY];
} stream_callback_snapshot;

typedef struct {
    size_t validator_count;
    uintptr_t validator_user_data[PIPE_CALLBACK_EVENT_CAPACITY];
    size_t validator_length[PIPE_CALLBACK_EVENT_CAPACITY];
    char validator_text[PIPE_CALLBACK_EVENT_CAPACITY][PIPE_CALLBACK_TEXT_CAPACITY];
    size_t transformation_count;
    uintptr_t transformation_user_data[PIPE_CALLBACK_EVENT_CAPACITY];
    size_t transformation_length[PIPE_CALLBACK_EVENT_CAPACITY];
    char transformation_text[PIPE_CALLBACK_EVENT_CAPACITY][PIPE_CALLBACK_TEXT_CAPACITY];
    size_t failure_count;
    uintptr_t failure_user_data[PIPE_CALLBACK_EVENT_CAPACITY];
    size_t failure_original_length[PIPE_CALLBACK_EVENT_CAPACITY];
    size_t failure_processed_length[PIPE_CALLBACK_EVENT_CAPACITY];
    char failure_original[PIPE_CALLBACK_EVENT_CAPACITY][PIPE_CALLBACK_TEXT_CAPACITY];
    char failure_processed[PIPE_CALLBACK_EVENT_CAPACITY][PIPE_CALLBACK_TEXT_CAPACITY];
    int overflow;
} pipe_callback_snapshot;

static atomic_flag stream_callback_lock = ATOMIC_FLAG_INIT;
static size_t stream_callback_count = 0;
static int stream_callback_overflow = 0;
static size_t stream_completion_callback_count = 0;
static uintptr_t stream_completion_callback_user_data[STREAM_COMPLETION_CALLBACK_CAPACITY] = {0};
static stream_callback_event stream_callback_events[STREAM_CALLBACK_EVENT_CAPACITY] = {0};
static pipe_callback_snapshot pipe_callback_state = {0};
#ifdef TPIPE_USE_CALLBACK_RESULT_DEALLOCATOR
static _Atomic size_t callback_result_deallocator_calls = 0;
static _Atomic int callback_result_deallocator_bad_user_data = 0;
#endif

static void lock_stream_callback_state(void) {
    while (atomic_flag_test_and_set_explicit(&stream_callback_lock, memory_order_acquire)) {
    }
}

static void unlock_stream_callback_state(void) {
    atomic_flag_clear_explicit(&stream_callback_lock, memory_order_release);
}

static void reset_stream_callback_state(void) {
    lock_stream_callback_state();
    stream_callback_count = 0;
    stream_callback_overflow = 0;
    stream_completion_callback_count = 0;
    memset(stream_completion_callback_user_data, 0, sizeof(stream_completion_callback_user_data));
    memset(stream_callback_events, 0, sizeof(stream_callback_events));
    unlock_stream_callback_state();
}

static stream_callback_snapshot take_stream_callback_snapshot(void) {
    stream_callback_snapshot snapshot;
    lock_stream_callback_state();
    snapshot.count = stream_callback_count;
    snapshot.overflow = stream_callback_overflow;
    snapshot.completion_count = stream_completion_callback_count;
    memcpy(snapshot.completion_user_data, stream_completion_callback_user_data,
           sizeof(snapshot.completion_user_data));
    memcpy(snapshot.events, stream_callback_events, sizeof(snapshot.events));
    unlock_stream_callback_state();
    return snapshot;
}

static void reset_pipe_callback_state(void) {
    lock_stream_callback_state();
    memset(&pipe_callback_state, 0, sizeof(pipe_callback_state));
    unlock_stream_callback_state();
}

static pipe_callback_snapshot take_pipe_callback_snapshot(void) {
    pipe_callback_snapshot snapshot;
    lock_stream_callback_state();
    snapshot = pipe_callback_state;
    unlock_stream_callback_state();
    return snapshot;
}

static void copy_callback_text(char* destination, size_t capacity, size_t* stored_length,
                               const char* source, size_t source_length) {
    if (source == NULL || source_length >= capacity) {
        pipe_callback_state.overflow = 1;
        if (capacity > 0) {
            destination[0] = '\0';
        }
        return;
    }
    memcpy(destination, source, source_length);
    destination[source_length] = '\0';
    *stored_length = source_length;
}

static int on_pipe_legacy_validator(uint64_t user_data, const char* text, size_t length) {
    lock_stream_callback_state();
    size_t index = pipe_callback_state.validator_count++;
    if (index < PIPE_CALLBACK_EVENT_CAPACITY) {
        pipe_callback_state.validator_user_data[index] = (uintptr_t)user_data;
        copy_callback_text(pipe_callback_state.validator_text[index], PIPE_CALLBACK_TEXT_CAPACITY,
                           &pipe_callback_state.validator_length[index], text, length);
    } else {
        pipe_callback_state.overflow = 1;
    }
    unlock_stream_callback_state();
    return user_data != 0;
}

static const char* on_pipe_legacy_transformation(uint64_t user_data, const char* text, size_t length) {
    lock_stream_callback_state();
    size_t index = pipe_callback_state.transformation_count++;
    if (index < PIPE_CALLBACK_EVENT_CAPACITY) {
        pipe_callback_state.transformation_user_data[index] = (uintptr_t)user_data;
        copy_callback_text(pipe_callback_state.transformation_text[index], PIPE_CALLBACK_TEXT_CAPACITY,
                           &pipe_callback_state.transformation_length[index], text, length);
    } else {
        pipe_callback_state.overflow = 1;
    }
    unlock_stream_callback_state();

    static const char prefix[] = "C transformed: ";
    if (text == NULL || length > SIZE_MAX - sizeof(prefix)) {
        return NULL;
    }
    char* transformed = malloc((sizeof(prefix) - 1) + length + 1);
    if (transformed == NULL) {
        return NULL;
    }
    memcpy(transformed, prefix, sizeof(prefix) - 1);
    memcpy(transformed + sizeof(prefix) - 1, text, length);
    transformed[(sizeof(prefix) - 1) + length] = '\0';
    return transformed;
}

#ifdef TPIPE_USE_CALLBACK_RESULT_DEALLOCATOR
static void on_callback_result_deallocator(void* result, void* user_data) {
    if ((uintptr_t)user_data != (uintptr_t)0x7A) {
        atomic_store_explicit(&callback_result_deallocator_bad_user_data, 1, memory_order_relaxed);
    }
    atomic_fetch_add_explicit(&callback_result_deallocator_calls, 1, memory_order_relaxed);
    free(result);
}
#endif

static int on_pipe_legacy_failure(uint64_t user_data, const char* original, size_t original_length,
                                  const char* processed, size_t processed_length) {
    lock_stream_callback_state();
    size_t index = pipe_callback_state.failure_count++;
    if (index < PIPE_CALLBACK_EVENT_CAPACITY) {
        pipe_callback_state.failure_user_data[index] = (uintptr_t)user_data;
        copy_callback_text(pipe_callback_state.failure_original[index], PIPE_CALLBACK_TEXT_CAPACITY,
                           &pipe_callback_state.failure_original_length[index], original, original_length);
        copy_callback_text(pipe_callback_state.failure_processed[index], PIPE_CALLBACK_TEXT_CAPACITY,
                           &pipe_callback_state.failure_processed_length[index], processed, processed_length);
    } else {
        pipe_callback_state.overflow = 1;
    }
    unlock_stream_callback_state();
    return user_data != 0;
}

static void on_ollama_streaming_text(uint64_t user_data, const char* chunk, size_t length) {
    lock_stream_callback_state();
    if (stream_callback_count >= STREAM_CALLBACK_EVENT_CAPACITY) {
        stream_callback_overflow = 1;
        stream_callback_count = STREAM_CALLBACK_EVENT_CAPACITY + 1;
        unlock_stream_callback_state();
        return;
    }
    stream_callback_event* event = &stream_callback_events[stream_callback_count++];
    event->user_data = (uintptr_t)user_data;
    event->length = length;
    if (length >= sizeof(event->chunk)) {
        stream_callback_overflow = 1;
    } else {
        memcpy(event->chunk, chunk, length);
        event->chunk[length] = '\0';
    }
    unlock_stream_callback_state();
}

static void on_ollama_streaming_complete(uint64_t user_data) {
    lock_stream_callback_state();
    if (stream_completion_callback_count < STREAM_COMPLETION_CALLBACK_CAPACITY) {
        stream_completion_callback_user_data[stream_completion_callback_count] = (uintptr_t)user_data;
    }
    stream_completion_callback_count += 1;
    unlock_stream_callback_state();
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

static int send_all(int descriptor, const char* data, size_t size) {
    size_t sent_total = 0;
    while (sent_total < size) {
        ssize_t sent = send(descriptor, data + sent_total, size - sent_total, 0);
        if (sent < 0 && errno == EINTR) {
            continue;
        }
        if (sent <= 0) {
            return 0;
        }
        sent_total += (size_t)sent;
    }
    return 1;
}

static int read_request_headers(
    int descriptor,
    char* line,
    size_t capacity,
    char* headers,
    size_t headers_capacity
) {
    size_t used = 0;
    size_t total = 0;
    char suffix[4] = {0};
    size_t suffix_used = 0;
    int line_complete = 0;
    while (total < 8192 && total + 1 < headers_capacity) {
        char byte = '\0';
        ssize_t received = recv(descriptor, &byte, 1, 0);
        if (received < 0 && errno == EINTR) {
            continue;
        }
        if (received <= 0) {
            break;
        }
        headers[total] = byte;
        total += 1;
        if (!line_complete) {
            if (used + 1 >= capacity) {
                return 0;
            }
            line[used++] = byte;
            if (byte == '\n') {
                line[used] = '\0';
                line_complete = 1;
            }
        }

        if (suffix_used < sizeof(suffix)) {
            suffix[suffix_used++] = byte;
        } else {
            memmove(suffix, suffix + 1, sizeof(suffix) - 1);
            suffix[sizeof(suffix) - 1] = byte;
        }
        if (line_complete && suffix_used == sizeof(suffix) &&
            memcmp(suffix, "\r\n\r\n", sizeof(suffix)) == 0) {
            headers[total] = '\0';
            return 1;
        }
    }
    line[used] = '\0';
    headers[total] = '\0';
    return 0;
}

static int request_body_contains_no_nul(const char* body, size_t body_size) {
    return body != NULL && memchr(body, '\0', body_size) == NULL;
}

static int read_request_body(int descriptor, const char* headers, char* body, size_t capacity) {
    const char* header = headers;
    size_t body_size = 0;
    int found_length = 0;
    while ((header = strchr(header, '\n')) != NULL) {
        header += 1;
        if (strncasecmp(header, "Content-Length:", 15) == 0) {
            char* end = NULL;
            errno = 0;
            int64_t parsed = strtoll(header + 15, &end, 10);
            if (errno != 0 || end == header + 15 || parsed < 0 || (size_t)parsed >= capacity) {
                return 0;
            }
            while (*end == ' ' || *end == '\t') {
                end += 1;
            }
            if (*end != '\r' && *end != '\n') {
                return 0;
            }
            body_size = (size_t)parsed;
            found_length = 1;
            break;
        }
    }
    if (!found_length) {
        return 0;
    }

    size_t received_total = 0;
    while (received_total < body_size) {
        ssize_t received = recv(descriptor, body + received_total, body_size - received_total, 0);
        if (received < 0 && errno == EINTR) {
            continue;
        }
        if (received <= 0) {
            return 0;
        }
        received_total += (size_t)received;
    }
    int has_no_embedded_nul = request_body_contains_no_nul(body, body_size);
    body[body_size] = '\0';
    return has_no_embedded_nul;
}

static int normalize_json_whitespace(const char* input, char* output, size_t capacity);

static const char* skip_json_whitespace(const char* cursor) {
    while (*cursor == ' ' || *cursor == '\t' || *cursor == '\n' || *cursor == '\r') {
        cursor += 1;
    }
    return cursor;
}

static int is_json_utf8_continuation(unsigned char byte) {
    return byte >= 0x80 && byte <= 0xBF;
}

static const char* skip_json_utf8_character(const char* cursor) {
    unsigned char first = (unsigned char)cursor[0];
    unsigned char second = (unsigned char)cursor[1];
    if (first >= 0xC2 && first <= 0xDF && is_json_utf8_continuation(second)) {
        return cursor + 2;
    }
    if (first == 0xE0 && second >= 0xA0 && second <= 0xBF &&
        is_json_utf8_continuation((unsigned char)cursor[2])) {
        return cursor + 3;
    }
    if (((first >= 0xE1 && first <= 0xEC) || (first >= 0xEE && first <= 0xEF)) &&
        is_json_utf8_continuation(second) &&
        is_json_utf8_continuation((unsigned char)cursor[2])) {
        return cursor + 3;
    }
    if (first == 0xED && second >= 0x80 && second <= 0x9F &&
        is_json_utf8_continuation((unsigned char)cursor[2])) {
        return cursor + 3;
    }
    if (first == 0xF0 && second >= 0x90 && second <= 0xBF &&
        is_json_utf8_continuation((unsigned char)cursor[2]) &&
        is_json_utf8_continuation((unsigned char)cursor[3])) {
        return cursor + 4;
    }
    if (first >= 0xF1 && first <= 0xF3 &&
        is_json_utf8_continuation(second) &&
        is_json_utf8_continuation((unsigned char)cursor[2]) &&
        is_json_utf8_continuation((unsigned char)cursor[3])) {
        return cursor + 4;
    }
    if (first == 0xF4 && second >= 0x80 && second <= 0x8F &&
        is_json_utf8_continuation((unsigned char)cursor[2]) &&
        is_json_utf8_continuation((unsigned char)cursor[3])) {
        return cursor + 4;
    }
    return NULL;
}

static const char* skip_json_string(const char* cursor) {
    if (*cursor != '"') {
        return NULL;
    }
    cursor += 1;
    while (*cursor != '\0') {
        unsigned char byte = (unsigned char)*cursor;
        if (byte < 0x20) {
            return NULL;
        }
        if (*cursor == '\\') {
            char escape = cursor[1];
            if (escape == '\0') {
                return NULL;
            }
            if (escape == 'u') {
                for (size_t i = 2; i < 6; ++i) {
                    char hex = cursor[i];
                    if (hex == '\0' ||
                        !((hex >= '0' && hex <= '9') || (hex >= 'a' && hex <= 'f') ||
                          (hex >= 'A' && hex <= 'F'))) {
                        return NULL;
                    }
                }
                cursor += 6;
            } else if (strchr("\"\\/bfnrt", escape) != NULL) {
                cursor += 2;
            } else {
                return NULL;
            }
        } else if (byte >= 0x80) {
            cursor = skip_json_utf8_character(cursor);
            if (cursor == NULL) {
                return NULL;
            }
        } else if (*cursor == '"') {
            return cursor + 1;
        } else {
            cursor += 1;
        }
    }
    return NULL;
}

static const char* parse_json_value(const char* cursor, size_t depth) {
    if (depth > 64) {
        return NULL;
    }
    cursor = skip_json_whitespace(cursor);
    if (*cursor == '"') {
        return skip_json_string(cursor);
    }
    if (*cursor == '{') {
        cursor = skip_json_whitespace(cursor + 1);
        if (*cursor == '}') {
            return cursor + 1;
        }
        while (*cursor != '\0') {
            cursor = skip_json_string(cursor);
            if (cursor == NULL) {
                return NULL;
            }
            cursor = skip_json_whitespace(cursor);
            if (*cursor != ':') {
                return NULL;
            }
            cursor = parse_json_value(cursor + 1, depth + 1);
            if (cursor == NULL) {
                return NULL;
            }
            cursor = skip_json_whitespace(cursor);
            if (*cursor == '}') {
                return cursor + 1;
            }
            if (*cursor != ',') {
                return NULL;
            }
            cursor = skip_json_whitespace(cursor + 1);
        }
        return NULL;
    }
    if (*cursor == '[') {
        cursor = skip_json_whitespace(cursor + 1);
        if (*cursor == ']') {
            return cursor + 1;
        }
        while (*cursor != '\0') {
            cursor = parse_json_value(cursor, depth + 1);
            if (cursor == NULL) {
                return NULL;
            }
            cursor = skip_json_whitespace(cursor);
            if (*cursor == ']') {
                return cursor + 1;
            }
            if (*cursor != ',') {
                return NULL;
            }
            cursor = skip_json_whitespace(cursor + 1);
        }
        return NULL;
    }
    if (strncmp(cursor, "true", 4) == 0) {
        return cursor + 4;
    }
    if (strncmp(cursor, "false", 5) == 0) {
        return cursor + 5;
    }
    if (strncmp(cursor, "null", 4) == 0) {
        return cursor + 4;
    }

    const char* number_start = cursor;
    if (*cursor == '-') {
        cursor += 1;
    }
    if (*cursor == '0') {
        cursor += 1;
    } else if (*cursor >= '1' && *cursor <= '9') {
        do {
            cursor += 1;
        } while (*cursor >= '0' && *cursor <= '9');
    } else {
        return NULL;
    }
    if (*cursor == '.') {
        cursor += 1;
        if (*cursor < '0' || *cursor > '9') {
            return NULL;
        }
        do {
            cursor += 1;
        } while (*cursor >= '0' && *cursor <= '9');
    }
    if (*cursor == 'e' || *cursor == 'E') {
        cursor += 1;
        if (*cursor == '+' || *cursor == '-') {
            cursor += 1;
        }
        if (*cursor < '0' || *cursor > '9') {
            return NULL;
        }
        do {
            cursor += 1;
        } while (*cursor >= '0' && *cursor <= '9');
    }
    return cursor == number_start ? NULL : cursor;
}

static int json_document_is_valid(const char* json) {
    const char* cursor = parse_json_value(skip_json_whitespace(json), 0);
    return cursor != NULL && *skip_json_whitespace(cursor) == '\0';
}

static int json_key_equals(const char* key_start, const char* key_end, const char* expected) {
    size_t key_length = (size_t)(key_end - key_start - 2);
    size_t expected_length = strlen(expected);
    return key_length == expected_length &&
        memchr(key_start + 1, '\\', key_length) == NULL &&
        memcmp(key_start + 1, expected, expected_length) == 0;
}

static int json_string_equals(const char* string_start, const char* expected) {
    const char* string_end = skip_json_string(string_start);
    if (string_end == NULL) {
        return 0;
    }
    size_t content_length = (size_t)(string_end - string_start - 2);
    size_t expected_length = strlen(expected);
    return content_length == expected_length &&
        memchr(string_start + 1, '\\', content_length) == NULL &&
        memcmp(string_start + 1, expected, expected_length) == 0;
}

static int json_string_contains(const char* string_start, const char* expected) {
    const char* string_end = skip_json_string(string_start);
    if (string_end == NULL) {
        return 0;
    }
    size_t content_length = (size_t)(string_end - string_start - 2);
    size_t expected_length = strlen(expected);
    if (expected_length > content_length) {
        return 0;
    }
    for (size_t i = 0; i + expected_length <= content_length; ++i) {
        if (memcmp(string_start + 1 + i, expected, expected_length) == 0) {
            return 1;
        }
    }
    return 0;
}

static int json_message_is_user_prompt(const char* message_start) {
    const char* cursor = skip_json_whitespace(message_start);
    if (*cursor != '{') {
        return 0;
    }
    cursor = skip_json_whitespace(cursor + 1);
    int role_count = 0;
    int content_count = 0;
    int is_user = 0;
    int has_prompt = 0;
    while (*cursor != '\0' && *cursor != '}') {
        const char* key_start = cursor;
        const char* key_end = skip_json_string(key_start);
        if (key_end == NULL) {
            return 0;
        }
        if (memchr(key_start + 1, '\\', (size_t)(key_end - key_start - 2)) != NULL) {
            return 0;
        }
        int is_role = json_key_equals(key_start, key_end, "role");
        int is_content = json_key_equals(key_start, key_end, "content");
        cursor = skip_json_whitespace(key_end);
        if (*cursor != ':') {
            return 0;
        }
        const char* value_start = skip_json_whitespace(cursor + 1);
        const char* value_end = parse_json_value(value_start, 0);
        if (value_end == NULL) {
            return 0;
        }
        if (is_role) {
            role_count += 1;
            is_user = *value_start == '"' && json_string_equals(value_start, "user");
        }
        if (is_content) {
            content_count += 1;
            has_prompt = *value_start == '"' && json_string_contains(value_start, "callback prompt");
        }
        cursor = skip_json_whitespace(value_end);
        if (*cursor == ',') {
            cursor = skip_json_whitespace(cursor + 1);
        } else if (*cursor != '}') {
            return 0;
        }
    }
    return *cursor == '}' && role_count == 1 && content_count == 1 && is_user && has_prompt;
}

static int json_messages_include_user_prompt(const char* json) {
    if (!json_document_is_valid(json)) {
        return 0;
    }
    const char* cursor = skip_json_whitespace(json);
    if (*cursor != '{') {
        return 0;
    }
    cursor = skip_json_whitespace(cursor + 1);
    int messages_count = 0;
    int includes_prompt = 0;
    while (*cursor != '\0' && *cursor != '}') {
        const char* key_start = cursor;
        const char* key_end = skip_json_string(key_start);
        if (key_end == NULL) {
            return 0;
        }
        if (memchr(key_start + 1, '\\', (size_t)(key_end - key_start - 2)) != NULL) {
            return 0;
        }
        int is_messages = json_key_equals(key_start, key_end, "messages");
        cursor = skip_json_whitespace(key_end);
        if (*cursor != ':') {
            return 0;
        }
        const char* value_start = skip_json_whitespace(cursor + 1);
        const char* value_end = parse_json_value(value_start, 0);
        if (value_end == NULL) {
            return 0;
        }
        if (is_messages) {
            messages_count += 1;
            const char* message_cursor = skip_json_whitespace(value_start);
            if (*message_cursor == '[') {
                message_cursor = skip_json_whitespace(message_cursor + 1);
                while (*message_cursor != '\0' && *message_cursor != ']') {
                    includes_prompt |= json_message_is_user_prompt(message_cursor);
                    message_cursor = parse_json_value(message_cursor, 0);
                    if (message_cursor == NULL) {
                        return 0;
                    }
                    message_cursor = skip_json_whitespace(message_cursor);
                    if (*message_cursor == ',') {
                        message_cursor = skip_json_whitespace(message_cursor + 1);
                    } else if (*message_cursor != ']') {
                        return 0;
                    }
                }
            }
        }
        cursor = skip_json_whitespace(value_end);
        if (*cursor == ',') {
            cursor = skip_json_whitespace(cursor + 1);
        } else if (*cursor != '}') {
            return 0;
        }
    }
    return *cursor == '}' && messages_count == 1 && includes_prompt;
}

static int json_object_has_top_level_stream_value(const char* json, int expected_value) {
    if (!json_document_is_valid(json)) {
        return 0;
    }
    const char* cursor = skip_json_whitespace(json);
    if (*cursor != '{') {
        return 0;
    }
    cursor = skip_json_whitespace(cursor + 1);
    int stream_count = 0;
    int stream_matches_expected = 0;
    while (*cursor != '\0' && *cursor != '}') {
        const char* key_start = cursor;
        const char* key_end = skip_json_string(key_start);
        if (key_end == NULL) {
            return 0;
        }
        if (memchr(key_start + 1, '\\', (size_t)(key_end - key_start - 2)) != NULL) {
            return 0;
        }
        int is_stream = json_key_equals(key_start, key_end, "stream");
        cursor = skip_json_whitespace(key_end);
        if (*cursor != ':') {
            return 0;
        }
        const char* value_start = skip_json_whitespace(cursor + 1);
        const char* value_end = parse_json_value(value_start, 0);
        if (value_end == NULL) {
            return 0;
        }
        if (is_stream) {
            stream_count += 1;
            const char* expected = expected_value ? "true" : "false";
            size_t expected_length = strlen(expected);
            stream_matches_expected =
                (size_t)(value_end - value_start) == expected_length &&
                memcmp(value_start, expected, expected_length) == 0;
        }
        cursor = skip_json_whitespace(value_end);
        if (*cursor == ',') {
            cursor = skip_json_whitespace(cursor + 1);
        } else if (*cursor != '}') {
            return 0;
        }
    }
    return *cursor == '}' && *skip_json_whitespace(cursor + 1) == '\0' &&
        stream_count == 1 && stream_matches_expected;
}

static int json_object_has_top_level_stream_true(const char* json) {
    return json_object_has_top_level_stream_value(json, 1);
}

static int serve_ollama_queries_and_stream(int listener) {
    static const char* expected_paths[] = {
        "/api/version",
        "/api/ps",
        "/api/tags",
        "/api/chat",
        "/api/chat",
        "/api/chat",
        "/api/chat",
        "/api/chat"
    };
    static const char* version_body = "{\"version\":\"abi-test-0.1\"}";
    static const char* running_body =
        "{\"models\":[{\"name\":\"abi-running-model\",\"model\":\"abi-running-model\"}]}";
    static const char* installed_body =
        "{\"models\":[{\"name\":\"abi-installed-model\",\"model\":\"abi-installed-model\"}]}";
    static const char* stream_body =
        "{\"model\":\"abi-model\",\"created_at\":\"2026-09-13T00:00:00Z\","
        "\"message\":{\"role\":\"assistant\",\"content\":\"Hello \"},\"done\":false}\n"
        "{\"model\":\"abi-model\",\"created_at\":\"2026-09-13T00:00:00Z\","
        "\"message\":{\"role\":\"assistant\",\"content\":\"from ABI\"},\"done\":false}\n"
        "{\"model\":\"abi-model\",\"created_at\":\"2026-09-13T00:00:00Z\","
        "\"message\":{\"role\":\"assistant\",\"content\":\" stream\"},\"done\":true}\n";
    static const char* non_stream_body =
        "{\"model\":\"abi-model\",\"created_at\":\"2026-09-13T00:00:00Z\","
        "\"message\":{\"role\":\"assistant\",\"content\":\"callback source\"},\"done\":true}";

    int successful = 1;
    (void)signal(SIGPIPE, SIG_IGN);
    alarm(30);

    for (size_t i = 0; i < sizeof(expected_paths) / sizeof(expected_paths[0]); ++i) {
        int client = accept(listener, NULL, NULL);
        if (client < 0) {
            successful = 0;
            break;
        }

        char request_line[512] = {0};
        char request_headers[8192];
        char method[16] = {0};
        char path[128] = {0};
        char protocol[32] = {0};
        if (!read_request_headers(client, request_line, sizeof(request_line),
                                  request_headers, sizeof(request_headers)) ||
            sscanf(request_line, "%15s %127s %31s", method, path, protocol) != 3 ||
            strcmp(method, i < 3 ? "GET" : "POST") != 0 || strcmp(protocol, "HTTP/1.1") != 0) {
            successful = 0;
        }

        const char* body = "{}";
        const char* reason = "Not Found";
        int status_code = 404;
        if (strcmp(path, "/api/version") == 0) {
            body = version_body;
            reason = "OK";
            status_code = 200;
        } else if (strcmp(path, "/api/ps") == 0) {
            body = running_body;
            reason = "OK";
            status_code = 200;
        } else if (strcmp(path, "/api/tags") == 0) {
            body = installed_body;
            reason = "OK";
            status_code = 200;
        } else if (strcmp(path, "/api/chat") == 0 && i >= 3) {
            char request_body[8192] = {0};
            char normalized_request_body[8192] = {0};
            int normalized_request_valid =
                read_request_body(client, request_headers, request_body, sizeof(request_body)) &&
                normalize_json_whitespace(request_body, normalized_request_body,
                                          sizeof(normalized_request_body)) &&
                json_messages_include_user_prompt(request_body);
            if (!normalized_request_valid) {
                successful = 0;
            }
            if (i == 3) {
                if (normalized_request_valid &&
                    !json_object_has_top_level_stream_true(normalized_request_body)) {
                    successful = 0;
                }
                body = stream_body;
            } else {
                if (normalized_request_valid &&
                    json_object_has_top_level_stream_true(normalized_request_body)) {
                    successful = 0;
                }
                body = non_stream_body;
            }
            reason = "OK";
            status_code = 200;
        } else {
            successful = 0;
        }
        if (strcmp(path, expected_paths[i]) != 0) {
            successful = 0;
        }

        const char* response_content_type = i == 3 ? "application/x-ndjson" : "application/json";
        char response_headers[256];
        int header_size = snprintf(
            response_headers,
            sizeof(response_headers),
            "HTTP/1.1 %d %s\r\nContent-Type: %s\r\nContent-Length: %zu\r\nConnection: close\r\n\r\n",
            status_code,
            reason,
            response_content_type,
            strlen(body));
        if (header_size < 0 || (size_t)header_size >= sizeof(response_headers) ||
            !send_all(client, response_headers, (size_t)header_size) ||
            !send_all(client, body, strlen(body))) {
            successful = 0;
        }
        close(client);
    }

    alarm(0);
    close(listener);
    return successful;
}

static int start_loopback_stub(pid_t* process, int* port) {
    int listener = socket(AF_INET, SOCK_STREAM, 0);
    if (listener < 0) {
        return 0;
    }

    struct sockaddr_in address;
    memset(&address, 0, sizeof(address));
    address.sin_family = AF_INET;
    address.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    address.sin_port = 0;
    if (bind(listener, (struct sockaddr*)&address, sizeof(address)) != 0 ||
        listen(listener, 4) != 0) {
        close(listener);
        return 0;
    }

    socklen_t address_size = sizeof(address);
    if (getsockname(listener, (struct sockaddr*)&address, &address_size) != 0) {
        close(listener);
        return 0;
    }
    int assigned_port = (int)ntohs(address.sin_port);
    if (assigned_port <= 0) {
        close(listener);
        return 0;
    }

    pid_t child = fork();
    if (child < 0) {
        close(listener);
        return 0;
    }
    if (child == 0) {
        int result = serve_ollama_queries_and_stream(listener);
        _exit(result ? 0 : 1);
    }

    close(listener);
    *process = child;
    *port = assigned_port;
    return 1;
}

static void stop_stub(pid_t process) {
    if (process <= 0) {
        return;
    }
    (void)kill(process, SIGTERM);
    int status = 0;
    while (waitpid(process, &status, 0) < 0 && errno == EINTR) {
    }
}

static int wait_for_stub(pid_t process) {
    int status = 0;
    pid_t result;
    do {
        result = waitpid(process, &status, 0);
    } while (result < 0 && errno == EINTR);
    return result == process && WIFEXITED(status) && WEXITSTATUS(status) == 0;
}

static int finish_runtime(graal_isolatethread_t* thread) {
    int shutdown_status = TPipe_shutdown(thread);
    check(shutdown_status == TPIPE_OK, "shutdown TPipe");
    if (shutdown_status != TPIPE_OK) {
        puts("Skipping finalization and isolate teardown because TPipe_shutdown failed.");
        return 0;
    }

    int finalize_status = TPipe_finalize(thread);
    check(finalize_status == TPIPE_OK, "finalize TPipe");
    if (finalize_status != TPIPE_OK) {
        puts("Skipping isolate teardown because TPipe_finalize failed.");
        return 0;
    }

    int teardown_status = graal_tear_down_isolate(thread);
    check(teardown_status == 0, "tear down isolate");
    return teardown_status == 0;
}

typedef int (*ollama_json_query)(graal_isolatethread_t*, tpipe_handle_t, char*, int*);

static int normalize_json_whitespace(const char* input, char* output, size_t capacity) {
    size_t used = 0;
    int in_string = 0;
    int escaped = 0;
    for (const unsigned char* cursor = (const unsigned char*)input; *cursor != '\0'; ++cursor) {
        unsigned char byte = *cursor;
        if (!in_string && (byte == ' ' || byte == '\t' || byte == '\n' || byte == '\r')) {
            continue;
        }
        if (byte < 0x20) {
            return 0;
        }
        if (used + 1 >= capacity) {
            return 0;
        }
        output[used++] = (char)byte;
        if (in_string) {
            if (escaped) {
                escaped = 0;
            } else if (byte == '\\') {
                escaped = 1;
            } else if (byte == '"') {
                in_string = 0;
            }
        } else if (byte == '"') {
            in_string = 1;
        }
    }
    output[used] = '\0';
    return !in_string && !escaped;
}

static void test_json_normalizer_rejects_non_json_whitespace(void) {
    char normalized[32];
    check(!normalize_json_whitespace("{\"x\":\v1}", normalized, sizeof(normalized)),
          "reject vertical-tab outside JSON strings");
    check(!normalize_json_whitespace("{\"x\":\f1}", normalized, sizeof(normalized)),
          "reject form-feed outside JSON strings");
}

static void test_json_rejects_embedded_nul_and_invalid_utf8(void) {
    static const char valid_body[] = "{\"stream\":true}";
    static const char embedded_nul_body[] = "{\"stream\":true}\0trailing";
    check(request_body_contains_no_nul(valid_body, sizeof(valid_body) - 1),
          "accept a request body with no embedded NUL bytes");
    check(!request_body_contains_no_nul(embedded_nul_body, sizeof(embedded_nul_body) - 1),
          "reject an embedded NUL before parsing the Content-Length body");

    check(json_document_is_valid("{\"value\":\"\xC3\xA9\"}"),
          "accept a valid two-byte UTF-8 sequence in a JSON string");
    check(json_document_is_valid("{\"value\":\"\xE2\x82\xAC\"}"),
          "accept a valid three-byte UTF-8 sequence in a JSON string");
    check(json_document_is_valid("{\"value\":\"\xF0\x9F\x8C\x8D\"}"),
          "accept a valid four-byte UTF-8 sequence in a JSON string");
    check(!json_document_is_valid("{\"value\":\"\xC0\xAF\"}"),
          "reject an overlong UTF-8 sequence in a JSON string");
    check(!json_document_is_valid("{\"value\":\"\xED\xA0\x80\"}"),
          "reject a UTF-8 encoding of a surrogate in a JSON string");
    check(!json_document_is_valid("{\"value\":\"\xF4\x90\x80\x80\"}"),
          "reject a UTF-8 code point above U+10FFFF in a JSON string");
    check(!json_document_is_valid("{\"value\":\"\xE2\x82\"}"),
          "reject a truncated UTF-8 sequence in a JSON string");
}

static void test_json_stream_flag_is_top_level(void) {
    check(json_object_has_top_level_stream_true(
              "{\"model\":\"\",\"messages\":[],\"stream\":true}"),
          "accept true top-level stream field");
    check(!json_object_has_top_level_stream_true(
              "{\"model\":\"\\\"stream\\\":true\",\"messages\":[],\"stream\":false}"),
          "do not mistake a stream-like string for a top-level field");
    check(!json_object_has_top_level_stream_true(
              "{\"messages\":[{\"stream\":true}]}"),
          "do not mistake a nested stream field for the top-level option");
    check(!json_object_has_top_level_stream_true("{\"stream\":true,"),
          "reject a truncated request after stream=true");
    check(!json_object_has_top_level_stream_true(
              "{\"stream\":true,\"stream\":false}"),
          "reject duplicate top-level stream members");
    check(!json_object_has_top_level_stream_true("{\"stream\":true} trailing"),
          "reject non-JSON trailing request data");
}

static void test_prompt_must_be_in_user_message_content(void) {
    check(json_messages_include_user_prompt(
              "{\"messages\":[{\"role\":\"user\",\"content\":\"callback prompt\"}]}"),
          "accept prompt in a user message content field");
    check(!json_messages_include_user_prompt(
              "{\"model\":\"callback prompt\",\"messages\":[{\"role\":\"assistant\",\"content\":\"other\"}]}"),
          "do not mistake unrelated JSON strings for user prompt content");
    check(!json_messages_include_user_prompt(
              "{\"messages\":[{\"role\":\"user\",\"content\":\"other\",\"prompt\":\"callback prompt\"}]}"),
          "do not mistake another user-message field for content");
}

static void check_query(
    graal_isolatethread_t* thread,
    tpipe_handle_t pipe,
    const char* label,
    ollama_json_query query,
    const char* expected_json
) {
    char buffer[512];
    memset(buffer, 0xA5, sizeof(buffer));
    int buffer_size = (int)sizeof(buffer);
    int status = query(thread, pipe, buffer, &buffer_size);
    check(status == TPIPE_OK, label);
    if (status != TPIPE_OK) {
        return;
    }

    char* terminator = memchr(buffer, '\0', sizeof(buffer));
    int has_terminator = terminator != NULL;
    check(has_terminator, "C ABI response has a bounded NUL terminator");
    int valid_size = buffer_size > 0 && buffer_size <= (int)sizeof(buffer);
    check(valid_size,
          "C ABI reports a valid response size");
    printf("  ABI JSON: %.*s\n", (int)sizeof(buffer), buffer);
    int size_matches_terminator = valid_size && has_terminator &&
        terminator == buffer + buffer_size - 1 && buffer[buffer_size - 1] == '\0';
    check(size_matches_terminator,
          "reported response size ends exactly at its NUL terminator");
    if (!size_matches_terminator) {
        return;
    }

    char normalized[512];
    int normalized_ok = normalize_json_whitespace(buffer, normalized, sizeof(normalized));
    check(normalized_ok && strcmp(normalized, expected_json) == 0,
          "C ABI preserves the complete provider JSON shape and fields");
}

static int pipe_result_text_equals(graal_isolatethread_t* thread, tpipe_handle_t pipe,
                                   const char* expected) {
    char buffer[512];
    memset(buffer, 0xA5, sizeof(buffer));
    int buffer_size = (int)sizeof(buffer);
    int status = TPipe_Pipe_getResultText(thread, pipe, buffer, &buffer_size);
    char* terminator = memchr(buffer, '\0', sizeof(buffer));
    return status == TPIPE_OK && terminator != NULL &&
        buffer_size == (int)strlen(expected) + 1 &&
        terminator == buffer + buffer_size - 1 && strcmp(buffer, expected) == 0;
}

static int content_text_equals(graal_isolatethread_t* thread, tpipe_handle_t content,
                               const char* expected) {
    char buffer[512];
    memset(buffer, 0xA5, sizeof(buffer));
    int buffer_size = (int)sizeof(buffer);
    int status = TPipe_Content_getText(thread, content, buffer, &buffer_size);
    char* terminator = memchr(buffer, '\0', sizeof(buffer));
    return status == TPIPE_OK && terminator != NULL &&
        buffer_size == (int)strlen(expected) + 1 &&
        terminator == buffer + buffer_size - 1 && strcmp(buffer, expected) == 0;
}

int main(void) {
    test_json_normalizer_rejects_non_json_whitespace();
    test_json_rejects_embedded_nul_and_invalid_utf8();
    test_json_stream_flag_is_top_level();
    test_prompt_must_be_in_user_message_content();

    pid_t stub_process = -1;
    int stub_port = 0;
    int stub_started = start_loopback_stub(&stub_process, &stub_port);
    check(stub_started, "start isolated loopback Ollama HTTP stub");
    if (!stub_started) {
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) {
        stop_stub(stub_process);
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    int init_status = TPipe_init(thread, NULL);
    check(init_status == TPIPE_OK, "initialize TPipe");
    if (init_status != TPIPE_OK) {
        stop_stub(stub_process);
        int teardown_status = graal_tear_down_isolate(thread);
        check(teardown_status == 0, "tear down isolate after TPipe_init failure");
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    tpipe_handle_t pipe = TPipe_OllamaPipe_create(thread);
    check(pipe != 0, "create OllamaPipe");
    if (pipe == 0) {
        stop_stub(stub_process);
        finish_runtime(thread);
        printf("Pass: %d Fail: %d\n", checks - failures, failures);
        return 1;
    }

    int stream_started = 0;
    size_t chat_execute_attempts = 0;
    int ip_status = TPipe_OllamaPipe_setIP(thread, pipe, "127.0.0.1");
    check(ip_status == TPIPE_OK, "point OllamaPipe at loopback");
    int port_status = ip_status == TPIPE_OK
        ? TPipe_OllamaPipe_setPort(thread, pipe, stub_port)
        : TPIPE_ERR_UNKNOWN;
    check(ip_status == TPIPE_OK && port_status == TPIPE_OK,
          "point OllamaPipe at the ephemeral stub port");
    if (ip_status == TPIPE_OK && port_status == TPIPE_OK) {
        check_query(thread, pipe, "getVersionJson returns provider success",
                    TPipe_OllamaPipe_getVersionJson,
                    "{\"version\":\"abi-test-0.1\"}");
        check_query(thread, pipe, "getRunningModelsJson returns provider success",
                    TPipe_OllamaPipe_getRunningModelsJson,
                    "{\"models\":[{\"name\":\"abi-running-model\",\"model\":\"abi-running-model\"}]}");
        check_query(thread, pipe, "listModelsJson returns provider success",
                    TPipe_OllamaPipe_listModelsJson,
                    "{\"models\":[{\"name\":\"abi-installed-model\",\"model\":\"abi-installed-model\"}]}");
        reset_stream_callback_state();
        const uintptr_t callback_data = (uintptr_t)0xA11A;
        const uintptr_t completion_callback_data = (uintptr_t)0xC0FFEE;
        const uintptr_t distinct_completion_callback_data = (uintptr_t)0xBEEF;
        tpipe_callback_token_t callback_token = TPipe_RegisterLambda(
            thread,
            TPIPE_CALLBACK_KIND_STREAMING_TEXT,
            (void (*)(void))on_ollama_streaming_text,
            (void*)callback_data);
        check(callback_token != 0, "register Ollama streaming C callback");
        tpipe_callback_token_t completion_callback_token = TPipe_RegisterLambda(
            thread,
            TPIPE_CALLBACK_KIND_STREAMING_COMPLETE,
            (void (*)(void))on_ollama_streaming_complete,
            (void*)completion_callback_data);
        check(completion_callback_token != 0, "register Ollama stream-completion C callback");
        tpipe_callback_token_t distinct_completion_callback_token = TPipe_RegisterLambda(
            thread,
            TPIPE_CALLBACK_KIND_STREAMING_COMPLETE,
            (void (*)(void))on_ollama_streaming_complete,
            (void*)distinct_completion_callback_data);
        check(distinct_completion_callback_token != 0,
              "register a distinct Ollama stream-completion C callback token");

        int callback_bound = callback_token != 0 &&
            TPipe_OllamaPipe_setStreamingCallbackToken(thread, pipe, callback_token) == TPIPE_OK;
        check(callback_bound, "bind C callback to OllamaPipe streaming manager");
        tpipe_handle_t callback_manager = callback_bound
            ? TPipe_Pipe_obtainStreamingCallbackManager(thread, pipe)
            : 0;
        check(callback_manager != 0, "obtain the Ollama streaming callback manager");
        int completion_callback_added = callback_manager != 0 && completion_callback_token != 0 &&
            TPipe_StreamingCallbackManager_addCompleteCallbackToken(
                thread, callback_manager, completion_callback_token) == TPIPE_OK;
        check(completion_callback_added, "add stream-completion token to Ollama callback manager");
        int distinct_completion_callback_added = callback_manager != 0 &&
            distinct_completion_callback_token != 0 &&
            TPipe_StreamingCallbackManager_addCompleteCallbackToken(
                thread, callback_manager, distinct_completion_callback_token) == TPIPE_OK;
        check(distinct_completion_callback_added,
              "add the distinct completion token without coalescing its callback");
        int distinct_completion_count = callback_manager != 0
            ? TPipe_StreamingCallbackManager_completeCallbackCount(thread, callback_manager)
            : -1;
        check(distinct_completion_count == 2,
              "different C tokens remain separate completion callbacks");
        int duplicate_completion_add_status = completion_callback_added
            ? TPipe_StreamingCallbackManager_addCompleteCallbackToken(
                thread, callback_manager, completion_callback_token)
            : TPIPE_ERR_UNKNOWN;
        check(duplicate_completion_add_status == TPIPE_OK,
              "re-add the same completion token without an ABI error");
        int completion_count = callback_manager != 0
            ? TPipe_StreamingCallbackManager_completeCallbackCount(thread, callback_manager)
            : -1;
        check(completion_count == 2,
              "re-adding one token does not duplicate or coalesce distinct callbacks");
        int prompt_set = callback_bound &&
            TPipe_Pipe_setUserPrompt(thread, pipe, "callback prompt") == TPIPE_OK;
        check(prompt_set, "set streaming callback test prompt");
        int streaming_enabled = prompt_set &&
            TPipe_OllamaPipe_enableStreaming(thread, pipe, 0, 1) == TPIPE_OK;
        check(streaming_enabled, "enable Ollama streaming through the C ABI");
        if (streaming_enabled) {
            stream_started = 1;
            chat_execute_attempts += 1;
            int execute_status = TPipe_OllamaPipe_execute(thread, pipe);
            stream_callback_snapshot snapshot = take_stream_callback_snapshot();
            check(execute_status == TPIPE_OK,
                  "Ollama streaming execute returns provider success");
            check(!snapshot.overflow && snapshot.count == STREAM_CALLBACK_EVENT_CAPACITY,
                  "C streaming callback fires once for every streamed chunk");
            check(snapshot.completion_count == STREAM_COMPLETION_CALLBACK_CAPACITY,
                  "each distinct completion callback fires once after the final chunk");
            check(snapshot.completion_user_data[0] == completion_callback_data &&
                  snapshot.completion_user_data[1] == distinct_completion_callback_data,
                  "distinct completion callbacks retain their own registered user data");
            static const char* expected_chunks[STREAM_CALLBACK_EVENT_CAPACITY] = {
                "Hello ", "from ABI", " stream"
            };
            static const char* callback_data_labels[STREAM_CALLBACK_EVENT_CAPACITY] = {
                "first callback receives its registered user data",
                "second callback receives its registered user data",
                "third callback receives its registered user data"
            };
            static const char* callback_chunk_labels[STREAM_CALLBACK_EVENT_CAPACITY] = {
                "first streamed chunk retains its exact boundary and text",
                "second streamed chunk retains its exact boundary and text",
                "third streamed chunk retains its exact boundary and text"
            };
            for (size_t i = 0; i < STREAM_CALLBACK_EVENT_CAPACITY; ++i) {
                size_t expected_length = strlen(expected_chunks[i]);
                check(snapshot.events[i].user_data == callback_data,
                      callback_data_labels[i]);
                check(snapshot.events[i].length == expected_length &&
                      memcmp(snapshot.events[i].chunk, expected_chunks[i], expected_length) == 0 &&
                      snapshot.events[i].chunk[expected_length] == '\0',
                      callback_chunk_labels[i]);
            }

            if (execute_status == TPIPE_OK) {
                char result_text[256];
                memset(result_text, 0xA5, sizeof(result_text));
                int result_size = (int)sizeof(result_text);
                int result_status = TPipe_Pipe_getResultText(thread, pipe, result_text, &result_size);
                char* result_terminator = memchr(result_text, '\0', sizeof(result_text));
                int result_size_matches = result_size > 0 && result_size <= (int)sizeof(result_text) &&
                    result_terminator == result_text + result_size - 1;
                check(result_status == TPIPE_OK && result_size_matches &&
                      result_size == (int)strlen("Hello from ABI stream") + 1 &&
                      strcmp(result_text, "Hello from ABI stream") == 0,
                      "Ollama execute result preserves the complete streamed text");
            }
            check(TPipe_OllamaPipe_disableStreaming(thread, pipe) == TPIPE_OK,
                  "disable Ollama streaming after callback delivery");
        }
        if (callback_token != 0) {
            check(TPipe_ReleaseLambda(thread, callback_token) == 1,
                  "release Ollama streaming C callback");
        }
        if (callback_manager != 0) {
            check(TPipe_StreamingCallbackManager_clearCompleteCallbacks(thread, callback_manager) == TPIPE_OK,
                  "clear Ollama completion callbacks before releasing their token");
            check(TPipe_StreamingCallbackManager_release(thread, callback_manager) == TPIPE_OK,
                  "release Ollama callback-manager handle");
        }
        if (completion_callback_token != 0) {
            check(TPipe_ReleaseLambda(thread, completion_callback_token) == 1,
                  "release Ollama stream-completion C callback");
        }
        if (distinct_completion_callback_token != 0) {
            check(TPipe_ReleaseLambda(thread, distinct_completion_callback_token) == 1,
                  "release distinct Ollama stream-completion C callback");
        }

        tpipe_callback_token_t validator_accept_token = TPipe_RegisterLambda(
            thread, TPIPE_CALLBACK_KIND_BOOL_STRING,
            (void (*)(void))on_pipe_legacy_validator, (void*)(uintptr_t)0x51);
        tpipe_callback_token_t validator_reject_token = TPipe_RegisterLambda(
            thread, TPIPE_CALLBACK_KIND_BOOL_STRING,
            (void (*)(void))on_pipe_legacy_validator, NULL);
        tpipe_callback_token_t transformation_token;
#ifdef TPIPE_USE_CALLBACK_RESULT_DEALLOCATOR
        transformation_token = TPipe_RegisterLambdaWithResultDeallocator(
            thread, TPIPE_CALLBACK_KIND_STRING_STRING,
            (void (*)(void))on_pipe_legacy_transformation, (void*)(uintptr_t)0x7A,
            on_callback_result_deallocator);
#else
        transformation_token = TPipe_RegisterLambda(
            thread, TPIPE_CALLBACK_KIND_STRING_STRING,
            (void (*)(void))on_pipe_legacy_transformation, (void*)(uintptr_t)0x7A);
#endif
        tpipe_callback_token_t failure_accept_token = TPipe_RegisterLambda(
            thread, TPIPE_CALLBACK_KIND_TWO_STRING_BOOL,
            (void (*)(void))on_pipe_legacy_failure, (void*)(uintptr_t)0xF00D);
        tpipe_callback_token_t failure_reject_token = TPipe_RegisterLambda(
            thread, TPIPE_CALLBACK_KIND_TWO_STRING_BOOL,
            (void (*)(void))on_pipe_legacy_failure, NULL);
        check(validator_accept_token != 0 && validator_reject_token != 0 &&
              transformation_token != 0 && failure_accept_token != 0 &&
              failure_reject_token != 0,
              "register the legacy Pipe callback kinds through the C ABI");

        int legacy_callbacks_bound = validator_accept_token != 0 &&
            transformation_token != 0 &&
            TPipe_Pipe_setStringValidatorFunctionCallback(
                thread, pipe, validator_accept_token) == TPIPE_OK &&
            TPipe_Pipe_setStringTransformationFunctionCallback(
                thread, pipe, transformation_token) == TPIPE_OK;
        check(legacy_callbacks_bound,
              "bind legacy validator and transformation callbacks through Pipe's JVM adapters");

        if (legacy_callbacks_bound) {
            reset_pipe_callback_state();
            int prompt_set = TPipe_Pipe_setUserPrompt(
                thread, pipe, "callback prompt acceptance") == TPIPE_OK;
            check(prompt_set, "set prompt for accepted legacy callback path");
            chat_execute_attempts += 1;
            int execute_status = TPipe_OllamaPipe_execute(thread, pipe);
            pipe_callback_snapshot snapshot = take_pipe_callback_snapshot();
            check(execute_status == TPIPE_OK,
                  "accepted legacy callback path completes Ollama execution");
            check(!snapshot.overflow && snapshot.validator_count == 1 &&
                  snapshot.validator_user_data[0] == (uintptr_t)0x51 &&
                  snapshot.validator_length[0] == strlen("callback source") &&
                  strcmp(snapshot.validator_text[0], "callback source") == 0,
                  "legacy validator receives exact UTF-8 text and registered user data");
            check(!snapshot.overflow && snapshot.transformation_count == 1 &&
                  snapshot.transformation_user_data[0] == (uintptr_t)0x7A &&
                  snapshot.transformation_length[0] == strlen("callback source") &&
                  strcmp(snapshot.transformation_text[0], "callback source") == 0,
                  "legacy transformation receives the validated text and registered user data");
            check(pipe_result_text_equals(thread, pipe, "C transformed: callback source"),
                  "malloc-owned C transformation result becomes the exact Pipe result");
#ifdef TPIPE_USE_CALLBACK_RESULT_DEALLOCATOR
            check(atomic_load_explicit(&callback_result_deallocator_calls, memory_order_relaxed) == 1,
                  "host result deallocator releases the accepted transformation in its allocator domain");
            check(atomic_load_explicit(&callback_result_deallocator_bad_user_data, memory_order_relaxed) == 0,
                  "host result deallocator receives the unchanged callback user data");
#endif
        }

        int failure_callbacks_bound = legacy_callbacks_bound && validator_reject_token != 0 &&
            failure_accept_token != 0 &&
            TPipe_Pipe_setStringValidatorFunctionCallback(
                thread, pipe, validator_reject_token) == TPIPE_OK &&
            TPipe_Pipe_setStringOnFailureCallback(
                thread, pipe, failure_accept_token) == TPIPE_OK;
        check(failure_callbacks_bound,
              "bind legacy failure recovery after replacing the validator token");
        if (failure_callbacks_bound) {
            reset_pipe_callback_state();
            int prompt_set = TPipe_Pipe_setUserPrompt(
                thread, pipe, "callback prompt recovery") == TPIPE_OK;
            check(prompt_set, "set prompt for legacy failure recovery path");
            chat_execute_attempts += 1;
            int execute_status = TPipe_OllamaPipe_execute(thread, pipe);
            pipe_callback_snapshot snapshot = take_pipe_callback_snapshot();
            check(execute_status == TPIPE_OK,
                  "legacy onFailure callback permits recovery when it returns true");
            check(!snapshot.overflow && snapshot.validator_count == 1 &&
                  snapshot.validator_user_data[0] == 0 &&
                  strcmp(snapshot.validator_text[0], "callback source") == 0,
                  "rejected validation reaches the original failure path");
            check(!snapshot.overflow && snapshot.failure_count == 1 &&
                  snapshot.failure_user_data[0] == (uintptr_t)0xF00D &&
                  strstr(snapshot.failure_original[0], "callback prompt recovery") != NULL &&
                  snapshot.failure_processed_length[0] == strlen("callback source") &&
                  strcmp(snapshot.failure_processed[0], "callback source") == 0,
                  "failure callback receives original prompt and generated text in order");
            check(snapshot.transformation_count == 1 &&
                  strcmp(snapshot.transformation_text[0], "callback source") == 0 &&
                  pipe_result_text_equals(thread, pipe, "C transformed: callback source"),
                  "accepted failure recovery continues through the legacy transformation");
#ifdef TPIPE_USE_CALLBACK_RESULT_DEALLOCATOR
            check(atomic_load_explicit(&callback_result_deallocator_calls, memory_order_relaxed) == 2,
                  "host result deallocator releases the recovered transformation in its allocator domain");
            check(atomic_load_explicit(&callback_result_deallocator_bad_user_data, memory_order_relaxed) == 0,
                  "host result deallocator retains callback user data across repeated fires");
#endif
        }

        int failure_termination_bound = failure_callbacks_bound && failure_reject_token != 0 &&
            TPipe_Pipe_setStringOnFailureCallback(
                thread, pipe, failure_reject_token) == TPIPE_OK;
        check(failure_termination_bound,
              "replace the failure callback with a terminating C decision");
        if (failure_termination_bound) {
            reset_pipe_callback_state();
            int prompt_set = TPipe_Pipe_setUserPrompt(
                thread, pipe, "callback prompt termination") == TPIPE_OK;
            check(prompt_set, "set prompt for legacy failure termination path");
            chat_execute_attempts += 1;
            int execute_status = TPipe_OllamaPipe_execute(thread, pipe);
            pipe_callback_snapshot snapshot = take_pipe_callback_snapshot();
            check(execute_status == TPIPE_OK && snapshot.failure_count == 1 &&
                  snapshot.failure_user_data[0] == 0,
                  "false legacy failure decision reaches the original termination adapter");
            check(snapshot.transformation_count == 0 &&
                  pipe_result_text_equals(thread, pipe, ""),
                  "terminating failure does not transform or leak generated output");
        }

        check(TPipe_Pipe_setStringValidatorFunctionCallback(thread, pipe, 0) == TPIPE_OK,
              "clear ABI-owned legacy validator binding");
        check(TPipe_Pipe_setStringTransformationFunctionCallback(thread, pipe, 0) == TPIPE_OK,
              "clear ABI-owned legacy transformation binding");
        check(TPipe_Pipe_setStringOnFailureCallback(thread, pipe, 0) == TPIPE_OK,
              "clear ABI-owned legacy failure binding");
        if (validator_accept_token != 0) {
            check(TPipe_ReleaseLambda(thread, validator_accept_token) == 1,
                  "release accepting legacy validator token after clear");
        }
        if (validator_reject_token != 0) {
            check(TPipe_ReleaseLambda(thread, validator_reject_token) == 1,
                  "release rejecting legacy validator token after clear");
        }
        if (transformation_token != 0) {
            check(TPipe_ReleaseLambda(thread, transformation_token) == 1,
                  "release legacy transformation token after clear");
        }
        if (failure_accept_token != 0) {
            check(TPipe_ReleaseLambda(thread, failure_accept_token) == 1,
                  "release accepting legacy failure token after clear");
        }
        if (failure_reject_token != 0) {
            check(TPipe_ReleaseLambda(thread, failure_reject_token) == 1,
                  "release rejecting legacy failure token after clear");
        }

        if (failure_termination_bound) {
            reset_pipe_callback_state();
            int prompt_set = TPipe_Pipe_setUserPrompt(
                thread, pipe, "callback prompt after clear") == TPIPE_OK;
            check(prompt_set, "set prompt after releasing cleared legacy callback tokens");
            chat_execute_attempts += 1;
            int execute_status = TPipe_OllamaPipe_execute(thread, pipe);
            pipe_callback_snapshot snapshot = take_pipe_callback_snapshot();
            check(execute_status == TPIPE_OK &&
                  pipe_result_text_equals(thread, pipe, "callback source"),
                  "clearing released legacy tokens restores the original no-callback execution");
            check(!snapshot.overflow && snapshot.validator_count == 0 &&
                  snapshot.transformation_count == 0 && snapshot.failure_count == 0,
                  "released callback tokens are not invoked after their bindings are cleared");
        }
    }

    tpipe_handle_t snapshot_content = TPipe_Content_create(thread);
    check(snapshot_content != 0, "create content for successful C snapshot coverage");
    if (snapshot_content != 0) {
        check(TPipe_Content_getSnapshotHandle(thread, snapshot_content) == 0,
              "new C content has no snapshot before save");
        check(TPipe_Content_setText(thread, snapshot_content, "snapshot before mutation") == TPIPE_OK,
              "set C content before snapshot");
        check(TPipe_Content_saveSnapshot(thread, snapshot_content) == TPIPE_OK,
              "save snapshot through the C ABI");
        tpipe_handle_t snapshot_handle = TPipe_Content_getSnapshotHandle(thread, snapshot_content);
        check(snapshot_handle != 0, "read a C handle to the saved snapshot");
        if (snapshot_handle != 0) {
            check(content_text_equals(thread, snapshot_handle, "snapshot before mutation"),
                  "saved C snapshot retains the original content text");
            check(TPipe_Content_setText(thread, snapshot_content, "snapshot after mutation") == TPIPE_OK,
                  "mutate source C content after snapshot");
            check(content_text_equals(thread, snapshot_handle, "snapshot before mutation"),
                  "saved C snapshot remains detached after source mutation");
            check(TPipe_Content_release(thread, snapshot_handle) == TPIPE_OK,
                  "release saved snapshot content handle");
        }
        check(TPipe_Content_deleteSnapshot(thread, snapshot_content) == TPIPE_OK,
              "delete saved snapshot through the C ABI");
        check(TPipe_Content_release(thread, snapshot_content) == TPIPE_OK,
              "release snapshot source content handle");
    }

    if (stream_started && chat_execute_attempts == 5) {
        check(wait_for_stub(stub_process),
              "stub receives three utility GETs, one stream, and four non-stream chats");
    } else {
        stop_stub(stub_process);
    }

    check(TPipe_OllamaPipe_release(thread, pipe) == TPIPE_OK, "release OllamaPipe");
    int runtime_status = finish_runtime(thread);
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 && runtime_status ? 0 : 1;
}
