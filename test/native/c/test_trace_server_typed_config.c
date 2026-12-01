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

typedef int (*json_getter)(graal_isolatethread_t*, int64_t, char*, int*);
typedef int (*typed_json_getter)(graal_isolatethread_t*, tpipe_handle_t, char*, int*);

static char* read_json(graal_isolatethread_t* thread, int64_t handle, json_getter getter, int* status) {
    int required = 0;
    *status = getter(thread, handle, NULL, &required);
    if (*status != TPIPE_OK || required <= 0) return NULL;
    char* result = (char*)calloc((size_t)required, sizeof(char));
    if (result == NULL) {
        *status = TPIPE_ERR_UNKNOWN;
        return NULL;
    }
    *status = getter(thread, handle, result, &required);
    if (*status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

static char* read_typed_json(graal_isolatethread_t* thread, tpipe_handle_t handle, typed_json_getter getter, int* status) {
    int required = 0;
    *status = getter(thread, handle, NULL, &required);
    if (*status != TPIPE_OK || required <= 0) return NULL;
    char* result = (char*)calloc((size_t)required, sizeof(char));
    if (result == NULL) {
        *status = TPIPE_ERR_UNKNOWN;
        return NULL;
    }
    *status = getter(thread, handle, result, &required);
    if (*status != TPIPE_OK) {
        free(result);
        return NULL;
    }
    return result;
}

int main(void) {
    graal_isolatethread_t* thread = NULL;
    int isolate_status = graal_create_isolate(NULL, NULL, &thread);
    check(isolate_status == 0 && thread != NULL, "create isolate");
    if (isolate_status != 0 || thread == NULL) return 1;

    int status = TPipe_init(thread, NULL);
    check(status == TPIPE_OK, "initialize TPipe");
    if (status != TPIPE_OK) {
        graal_tear_down_isolate(thread);
        return 1;
    }

    tpipe_handle_t auth_request_json = TPipe_TraceAuthRequest_createJson(
        thread, "{\"key\":\"key-1\",\"username\":\"alice\",\"password\":\"secret\"}");
    tpipe_handle_t auth_response_json = TPipe_TraceAuthResponse_createJson(
        thread, "{\"token\":\"access-1\",\"refreshToken\":\"refresh-1\",\"expiresInMs\":60000}");
    tpipe_handle_t refresh_request_json = TPipe_TraceRefreshRequest_createJson(
        thread, "{\"refreshToken\":\"refresh-1\"}");
    tpipe_handle_t summary_json = TPipe_TraceSummary_createJson(
        thread, "{\"id\":\"trace-1\",\"timestamp\":1234,\"name\":\"demo\",\"status\":\"SUCCESS\",\"kind\":\"pumpstation\"}");
    tpipe_handle_t payload_json = TPipe_TracePayload_createJson(
        thread, "{\"pipelineId\":\"pipe-1\",\"htmlContent\":\"<p>ok</p>\",\"name\":\"demo\",\"status\":\"SUCCESS\",\"tags\":{\"env\":\"test\",\"owner\":\"abi\"},\"kind\":\"pumpstation\"}");
    tpipe_handle_t list_envelope_json = TPipe_TraceListEnvelope_createJson(
        thread, "{\"items\":[{\"id\":\"trace-1\",\"timestamp\":1234,\"name\":\"demo\",\"status\":\"SUCCESS\"}],\"total\":9,\"limit\":7,\"offset\":2}");
    check(auth_request_json != 0 && auth_response_json != 0 && refresh_request_json != 0 &&
          summary_json != 0 && payload_json != 0 && list_envelope_json != 0,
          "create complete TraceServer DTOs from JSON");
    if (auth_request_json != 0) {
        int dto_size = 0;
        char* key = read_typed_json(thread, (tpipe_handle_t)auth_request_json, TPipe_TraceAuthRequest_getKey, &dto_size);
        check(key != NULL && strcmp(key, "key-1") == 0, "read JSON AuthRequest.key");
        free(key);
        char* username = read_typed_json(thread, (tpipe_handle_t)auth_request_json, TPipe_TraceAuthRequest_getUsername, &dto_size);
        check(username != NULL && strcmp(username, "alice") == 0, "read JSON AuthRequest.username");
        free(username);
    }
    if (auth_response_json != 0) {
        int dto_size = 0;
        char* refresh = read_typed_json(thread, (tpipe_handle_t)auth_response_json, TPipe_TraceAuthResponse_getRefreshToken, &dto_size);
        check(refresh != NULL && strcmp(refresh, "refresh-1") == 0, "read JSON AuthResponse.refreshToken");
        free(refresh);
        int64_t expires = 0;
        int has_expires = 0;
        check(TPipe_TraceAuthResponse_getExpiresInMs(thread, auth_response_json, &expires, &has_expires) == TPIPE_OK &&
              expires == 60000L && has_expires == 1, "read JSON AuthResponse.expiresInMs");
    }
    if (refresh_request_json != 0) {
        int dto_size = 0;
        char* refresh = read_typed_json(thread, (tpipe_handle_t)refresh_request_json, TPipe_TraceRefreshRequest_getRefreshToken, &dto_size);
        check(refresh != NULL && strcmp(refresh, "refresh-1") == 0, "read JSON RefreshRequest.refreshToken");
        free(refresh);
    }
    if (summary_json != 0) {
        int dto_size = 0;
        char* kind = read_typed_json(thread, (tpipe_handle_t)summary_json, TPipe_TraceSummary_getKind, &dto_size);
        check(kind != NULL && strcmp(kind, "pumpstation") == 0, "read JSON TraceSummary.kind");
        free(kind);
    }
    if (payload_json != 0) {
        int dto_size = 0;
        char* tags = read_typed_json(thread, (tpipe_handle_t)payload_json, TPipe_TracePayload_getTagsJson, &dto_size);
        check(tags != NULL && strstr(tags, "\"env\":\"test\"") != NULL &&
              strstr(tags, "\"owner\":\"abi\"") != NULL, "read JSON TracePayload.tags");
        free(tags);
    }
    if (list_envelope_json != 0) {
        int dto_size = 0;
        char* items = read_typed_json(thread, (tpipe_handle_t)list_envelope_json, TPipe_TraceListEnvelope_getItemsJson, &dto_size);
        check(items != NULL && strstr(items, "trace-1") != NULL &&
              strstr(items, "\"kind\"") == NULL, "read JSON TraceListEnvelope.items with omitted nullable kind");
        free(items);
        check(TPipe_TraceListEnvelope_getTotal(thread, list_envelope_json) == 9 &&
              TPipe_TraceListEnvelope_getLimit(thread, list_envelope_json) == 7 &&
              TPipe_TraceListEnvelope_getOffset(thread, list_envelope_json) == 2,
              "read JSON TraceListEnvelope pagination");
    }

    tpipe_handle_t compression = tpipe_i64_as_u64(TPipe_CompressionConfig_createJson(
        thread, "{\"enabled\":false,\"minSize\":4096,\"gzip\":false,\"deflate\":true}"));
    check(compression != 0, "create typed CompressionConfig");
    if (compression != 0) {
        check(TPipe_CompressionConfig_getEnabled(thread, tpipe_u64_as_i64(compression)) == 0,
              "read CompressionConfig.enabled");
        check(TPipe_CompressionConfig_getMinSize(thread, tpipe_u64_as_i64(compression)) == 4096L,
              "read CompressionConfig.minSize");
        check(TPipe_CompressionConfig_getGzip(thread, tpipe_u64_as_i64(compression)) == 0,
              "read CompressionConfig.gzip");
        check(TPipe_CompressionConfig_getDeflate(thread, tpipe_u64_as_i64(compression)) == 1,
              "read CompressionConfig.deflate");
    }

    tpipe_handle_t tls = tpipe_i64_as_u64(TPipe_TlsConfig_createJson(
        thread, "{\"enabled\":true,\"keyStorePath\":\"/tmp/server.p12\",\"keyAlias\":\"server\",\"protocols\":[\"TLSv1.2\"]}"));
    check(tls != 0, "create typed TlsConfig");
    if (tls != 0) {
        check(TPipe_TlsConfig_getEnabled(thread, tpipe_u64_as_i64(tls)) == 1, "read TlsConfig.enabled");
        check(TPipe_TlsConfig_isValid(thread, tpipe_u64_as_i64(tls)) == 1, "invoke TlsConfig.isValid");
        int tls_size = 0;
        char* protocols = read_json(thread, tpipe_u64_as_i64(tls), TPipe_TlsConfig_getProtocolsJson, &tls_size);
        check(protocols != NULL && strcmp(protocols, "[\"TLSv1.2\"]") == 0,
              "read TlsConfig.protocols JSON");
        free(protocols);
        check(TPipe_TlsConfig_getMutualTls(thread, tpipe_u64_as_i64(tls)) == 0,
              "read TlsConfig.mutualTls default");
    }

    tpipe_handle_t config = tpipe_i64_as_u64(TPipe_TraceServerConfig_createJson(
        thread, "{\"port\":9090,\"host\":\"127.0.0.1\",\"authMode\":\"BOTH\",\"compression\":{\"minSize\":2048}}"));
    check(config != 0, "create TraceServerConfig");
    tpipe_handle_t nested_compression = 0;
    if (config != 0) {
        check(TPipe_TraceServerConfig_getPort(thread, tpipe_u64_as_i64(config)) == 9090,
              "read TraceServerConfig.port");
        nested_compression = tpipe_i64_as_u64(TPipe_TraceServerConfig_getCompressionHandle(thread, tpipe_u64_as_i64(config)));
        check(nested_compression != 0 && nested_compression != config,
              "get distinct nested CompressionConfig handle");
        if (nested_compression != 0) {
            check(TPipe_CompressionConfig_getMinSize(thread, tpipe_u64_as_i64(nested_compression)) == 2048L,
                  "read nested CompressionConfig.minSize");
            int config_size = 0;
            char* aggregate = read_json(thread, tpipe_u64_as_i64(config), TPipe_TraceServerConfig_getJson, &config_size);
            check(aggregate != NULL && strstr(aggregate, "\"minSize\":2048") != NULL,
                  "observe nested CompressionConfig field in aggregate config JSON");
            free(aggregate);
        }
        check(TPipe_TraceServerConfig_getPort(thread, tpipe_u64_as_i64(config)) == 9090,
              "observe TraceServerConfig.port field");

        int config_field_size = 0;
        char* host = read_json(thread, tpipe_u64_as_i64(config), TPipe_TraceServerConfig_getHost, &config_field_size);
        check(host != NULL && strcmp(host, "127.0.0.1") == 0,
              "read TraceServerConfig.host field");
        free(host);
        check(TPipe_TraceServerConfig_getTlsPort(thread, tpipe_u64_as_i64(config)) == 8443,
              "read TraceServerConfig.tlsPort field");
        char* auth_mode = read_json(thread, tpipe_u64_as_i64(config), TPipe_TraceServerConfig_getAuthMode,
                                    &config_field_size);
        check(auth_mode != NULL && strcmp(auth_mode, "BOTH") == 0,
              "read TraceServerConfig.authMode field");
        free(auth_mode);
        check(TPipe_TraceServerConfig_getMaxPayloadBytes(thread, tpipe_u64_as_i64(config)) == 5L * 1024L * 1024L,
              "read TraceServerConfig.maxPayloadBytes field");
        char* version = read_json(thread, tpipe_u64_as_i64(config), TPipe_TraceServerConfig_getVersion,
                                  &config_field_size);
        check(version != NULL && strcmp(version, "1.0.0") == 0,
              "read TraceServerConfig.version field");
        free(version);
        char* default_tenant = read_json(thread, tpipe_u64_as_i64(config),
                                         TPipe_TraceServerConfig_getDefaultTenant,
                                         &config_field_size);
        check(default_tenant != NULL && strcmp(default_tenant, "default") == 0,
              "read TraceServerConfig.defaultTenant field");
        free(default_tenant);

        tpipe_handle_t nested_tls = tpipe_i64_as_u64(TPipe_TraceServerConfig_getTlsHandle(thread, tpipe_u64_as_i64(config)));
        check(nested_tls != 0 && TPipe_TlsConfig_getEnabled(thread, tpipe_u64_as_i64(nested_tls)) == 0,
              "get nested TraceServerConfig.tls handle");
        tpipe_handle_t nested_cors = tpipe_i64_as_u64(TPipe_TraceServerConfig_getCorsHandle(thread, tpipe_u64_as_i64(config)));
        check(nested_cors != 0 && TPipe_CorsConfig_getAllowCredentials(thread, tpipe_u64_as_i64(nested_cors)) == 0,
              "get nested TraceServerConfig.cors handle");
        tpipe_handle_t nested_store = tpipe_i64_as_u64(TPipe_TraceServerConfig_getStoreHandle(thread, tpipe_u64_as_i64(config)));
        check(nested_store != 0 && TPipe_StoreConfig_getMaxTraces(thread, tpipe_u64_as_i64(nested_store)) == 10000,
              "get nested TraceServerConfig.store handle");
        tpipe_handle_t nested_auth = tpipe_i64_as_u64(TPipe_TraceServerConfig_getAuthHandle(thread, tpipe_u64_as_i64(config)));
        check(nested_auth != 0 && TPipe_AuthConfig_getPasswordHasherEnabled(thread, tpipe_u64_as_i64(nested_auth)) == 1,
              "get nested TraceServerConfig.auth handle");
        tpipe_handle_t nested_rate_limit = tpipe_i64_as_u64(TPipe_TraceServerConfig_getRateLimitHandle(thread, tpipe_u64_as_i64(config)));
        check(nested_rate_limit != 0 && TPipe_RateLimitConfig_getEnabled(thread, tpipe_u64_as_i64(nested_rate_limit)) == 1,
              "get nested TraceServerConfig.rateLimit handle");
        tpipe_handle_t nested_metrics = tpipe_i64_as_u64(TPipe_TraceServerConfig_getMetricsHandle(thread, tpipe_u64_as_i64(config)));
        check(nested_metrics != 0 && TPipe_MetricsConfig_getEnabled(thread, tpipe_u64_as_i64(nested_metrics)) == 1,
              "get nested TraceServerConfig.metrics handle");
        if (nested_tls != 0) check(TPipe_TlsConfig_release(thread, tpipe_u64_as_i64(nested_tls)) == TPIPE_OK,
                                   "release nested TraceServerConfig.tls handle");
        if (nested_cors != 0) check(TPipe_CorsConfig_release(thread, tpipe_u64_as_i64(nested_cors)) == TPIPE_OK,
                                    "release nested TraceServerConfig.cors handle");
        if (nested_store != 0) check(TPipe_StoreConfig_release(thread, tpipe_u64_as_i64(nested_store)) == TPIPE_OK,
                                     "release nested TraceServerConfig.store handle");
        if (nested_auth != 0) check(TPipe_AuthConfig_release(thread, tpipe_u64_as_i64(nested_auth)) == TPIPE_OK,
                                    "release nested TraceServerConfig.auth handle");
        if (nested_rate_limit != 0) check(TPipe_RateLimitConfig_release(thread, tpipe_u64_as_i64(nested_rate_limit)) == TPIPE_OK,
                                          "release nested TraceServerConfig.rateLimit handle");
        if (nested_metrics != 0) check(TPipe_MetricsConfig_release(thread, tpipe_u64_as_i64(nested_metrics)) == TPIPE_OK,
                                       "release nested TraceServerConfig.metrics handle");
    }

    check(TPipe_CompressionConfig_getMinSize(thread, 0) == TPIPE_ERR_INVALID_HANDLE,
          "typed config rejects null handle");

    int field_size = 0;
    tpipe_handle_t filter = TPipe_TraceFilter_createJson(
        thread, "{\"tenant\":\"tenant-a\",\"status\":\"SUCCESS\",\"query\":\"demo\",\"tag\":\"env:test\",\"since\":1234,\"limit\":7,\"offset\":2,\"tagsById\":{\"trace-1\":{\"env\":\"test\"}}}");
    check(filter != 0, "create typed TraceFilter");
    if (filter != 0) {
        char* tenant = read_json(thread, tpipe_u64_as_i64(filter), TPipe_TraceFilter_getTenant, &field_size);
        check(tenant != NULL && strcmp(tenant, "tenant-a") == 0, "read TraceFilter.tenant");
        free(tenant);
        char* status = read_json(thread, tpipe_u64_as_i64(filter), TPipe_TraceFilter_getStatus, &field_size);
        check(status != NULL && strcmp(status, "SUCCESS") == 0, "read TraceFilter.status");
        free(status);
        char* tags = read_json(thread, tpipe_u64_as_i64(filter), TPipe_TraceFilter_getTagsByIdJson, &field_size);
        check(tags != NULL && strstr(tags, "trace-1") != NULL && strstr(tags, "test") != NULL,
              "read TraceFilter.tagsById JSON");
        free(tags);
        int64_t since = 0; int has_since = 0;
        check(TPipe_TraceFilter_getSinceMs(thread, tpipe_u64_as_i64(filter), &since, &has_since) == TPIPE_OK &&
              since == 1234L && has_since == 1, "read TraceFilter.since presence");
        check(TPipe_TraceFilter_getLimit(thread, tpipe_u64_as_i64(filter)) == 7, "read TraceFilter.limit");
        check(TPipe_TraceFilter_getOffset(thread, tpipe_u64_as_i64(filter)) == 2, "read TraceFilter.offset");
    }

    tpipe_handle_t result = TPipe_TraceListResult_createJson(
        thread, "{\"items\":[{\"id\":\"trace-1\",\"timestamp\":1234,\"name\":\"demo\",\"status\":\"SUCCESS\",\"kind\":\"pumpstation\"}],\"total\":9,\"limit\":7,\"offset\":2}");
    check(result != 0, "create typed TraceListResult");
    tpipe_handle_t result_without_kind = TPipe_TraceListResult_createJson(
        thread, "{\"items\":[{\"id\":\"trace-2\",\"timestamp\":1235,\"name\":\"demo-2\",\"status\":\"RUNNING\"}],\"total\":1,\"limit\":1,\"offset\":0}");
    check(result_without_kind != 0, "create TraceListResult with omitted nullable kind");
    tpipe_handle_t item = 0;
    tpipe_handle_t second_item = 0;
    if (result != 0) {
        check(TPipe_TraceListResult_getItemsCount(thread, tpipe_u64_as_i64(result)) == 1,
              "read TraceListResult.items count");
        check(TPipe_TraceListResult_getTotal(thread, tpipe_u64_as_i64(result)) == 9,
              "read TraceListResult.total");
        check(TPipe_TraceListResult_getLimit(thread, tpipe_u64_as_i64(result)) == 7,
              "read TraceListResult.limit");
        check(TPipe_TraceListResult_getOffset(thread, tpipe_u64_as_i64(result)) == 2,
              "read TraceListResult.offset");
        int items_size = 0;
        char* items = read_json(thread, tpipe_u64_as_i64(result), TPipe_TraceListResult_getItemsJson, &items_size);
        check(items != NULL && strstr(items, "trace-1") != NULL, "read TraceListResult.items JSON");
        free(items);
        item = TPipe_TraceListResult_getItemHandleAt(thread, tpipe_u64_as_i64(result), 0);
        check(item != 0, "get TraceListResult item handle");
        if (item != 0) {
            char* item_id = read_typed_json(thread, (tpipe_handle_t)item, TPipe_TraceSummary_getId, &field_size);
            check(item_id != NULL && strcmp(item_id, "trace-1") == 0,
                  "TraceListResult item retains TraceSummary identity");
            free(item_id);
            second_item = TPipe_TraceListResult_getItemHandleAt(thread, tpipe_u64_as_i64(result), 0);
            check(second_item == item, "repeated TraceListResult item getter preserves identity");
            check(TPipe_TraceSummary_release(thread, item) == TPIPE_OK,
                  "release first retained TraceListResult item handle");
            item = 0;
            char* second_item_id = read_typed_json(thread, (tpipe_handle_t)second_item,
                                                   TPipe_TraceSummary_getId, &field_size);
            check(second_item_id != NULL && strcmp(second_item_id, "trace-1") == 0,
                  "second retained TraceListResult item remains valid after first release");
            free(second_item_id);
            check(TPipe_TraceSummary_release(thread, second_item) == TPIPE_OK,
                  "release second retained TraceListResult item handle");
            second_item = 0;
            check(TPipe_TraceListResult_getItemHandleAt(thread, tpipe_u64_as_i64(result), 1) == 0,
                  "TraceListResult rejects out-of-range item");
        }
    }
    if (result_without_kind != 0) {
        int items_without_kind_size = 0;
        char* items_without_kind = read_json(thread, tpipe_u64_as_i64(result_without_kind),
                                              TPipe_TraceListResult_getItemsJson,
                                              &items_without_kind_size);
        check(items_without_kind != NULL && strstr(items_without_kind, "trace-2") != NULL &&
              strstr(items_without_kind, "\"kind\"") == NULL,
              "TraceListResult.items omits nullable kind through provider serializer");
        free(items_without_kind);
    }
    tpipe_handle_t lenient_result = TPipe_TraceListResult_createJson(
        thread, "{items:[{id:trace-3,timestamp:1236,name:demo-3,status:RUNNING}],total:1,limit:1,offset:0,ignored:true}");
    check(lenient_result != 0, "create lenient TraceListResult with unknown key");
    tpipe_handle_t lenient_item = 0;
    if (lenient_result != 0) {
        check(TPipe_TraceListResult_getItemsCount(thread, tpipe_u64_as_i64(lenient_result)) == 1,
              "read lenient TraceListResult.items count");
        lenient_item = TPipe_TraceListResult_getItemHandleAt(thread, tpipe_u64_as_i64(lenient_result), 0);
        check(lenient_item != 0, "get lenient TraceListResult item handle");
        if (lenient_item != 0) {
            int lenient_item_size = 0;
            char* lenient_item_id = read_typed_json(thread, (tpipe_handle_t)lenient_item,
                                                     TPipe_TraceSummary_getId,
                                                     &lenient_item_size);
            check(lenient_item_id != NULL && strcmp(lenient_item_id, "trace-3") == 0,
                  "lenient TraceListResult preserves item identity");
            free(lenient_item_id);
        }
    }

    tpipe_handle_t ws_summary = tpipe_i64_as_u64(TPipe_TraceServerWebSocketEnvelope_createJson(
        thread, "{\"op\":\"summary\",\"pipelineId\":\"pipe-1\",\"timestamp\":7,\"name\":\"demo\",\"status\":\"RUNNING\"}"));
    tpipe_handle_t ws_event = tpipe_i64_as_u64(TPipe_TraceServerWebSocketEnvelope_createJson(
        thread, "{\"op\":\"event\",\"pipelineId\":\"pipe-1\",\"eventId\":\"evt-1\",\"ts\":8,\"type\":\"update\",\"payload\":{\"x\":1}}"));
    check(ws_summary != 0 && ws_event != 0, "create typed WebSocket envelope variants");
    if (ws_summary != 0) {
        int op_size = 0;
        char* op = read_json(thread, tpipe_u64_as_i64(ws_summary), TPipe_TraceServerWebSocketEnvelope_getOp, &op_size);
        check(op != NULL && strcmp(op, "summary") == 0, "read summary WebSocket discriminator");
        free(op);
        char* pipeline = read_json(thread, tpipe_u64_as_i64(ws_summary), TPipe_TraceServerWebSocketEnvelope_getPipelineId, &op_size);
        check(pipeline != NULL && strcmp(pipeline, "pipe-1") == 0, "read summary WebSocket pipelineId");
        free(pipeline);
        check(TPipe_TraceServerWebSocketEnvelope_getTimestamp(thread, tpipe_u64_as_i64(ws_summary)) == 7L,
              "read summary WebSocket timestamp");
    }
    if (ws_event != 0) {
        int op_size = 0;
        char* event_id = read_json(thread, tpipe_u64_as_i64(ws_event), TPipe_TraceServerWebSocketEnvelope_getEventId, &op_size);
        check(event_id != NULL && strcmp(event_id, "evt-1") == 0, "read event WebSocket eventId");
        free(event_id);
        char* payload = read_json(thread, tpipe_u64_as_i64(ws_event), TPipe_TraceServerWebSocketEnvelope_getPayloadJson, &op_size);
        check(payload != NULL && strstr(payload, "\"x\":1") != NULL, "read event WebSocket payload JSON");
        free(payload);
        check(TPipe_TraceServerWebSocketEnvelope_getTs(thread, tpipe_u64_as_i64(ws_event)) == 8L,
              "read event WebSocket timestamp");
    }

    tpipe_handle_t client_session = TPipe_TraceClientSession_createJson(
        thread, "{\"tenant\":\"tenant-a\",\"expiresAt\":9876,\"kind\":\"REFRESH\",\"parentToken\":\"access-1\"}");
    check(client_session != 0, "create typed ClientSession");
    if (client_session != 0) {
        int session_size = 0;
        char* session_tenant = read_typed_json(thread, (tpipe_handle_t)client_session,
                                               TPipe_TraceClientSession_getTenant, &session_size);
        check(session_tenant != NULL && strcmp(session_tenant, "tenant-a") == 0,
              "read ClientSession.tenant");
        free(session_tenant);
        char* session_kind = read_typed_json(thread, (tpipe_handle_t)client_session,
                                             TPipe_TraceClientSession_getKind, &session_size);
        check(session_kind != NULL && strcmp(session_kind, "REFRESH") == 0,
              "read ClientSession.kind");
        free(session_kind);
        char* parent_token = read_typed_json(thread, (tpipe_handle_t)client_session,
                                             TPipe_TraceClientSession_getParentToken, &session_size);
        check(parent_token != NULL && strcmp(parent_token, "access-1") == 0,
              "read ClientSession.parentToken");
        free(parent_token);
        check(TPipe_TraceClientSession_getExpiresAt(thread, client_session) == 9876L,
              "read ClientSession.expiresAt");
    }

    tpipe_handle_t session_map = TPipe_TraceServerRegistry_sessionsFor(thread, "tenant-a");
    check(session_map != 0, "get tenant ClientSession map");
    tpipe_handle_t mapped_session = 0;
    if (session_map != 0) {
        check(TPipe_TraceServerSessionMap_clear(thread, (tpipe_handle_t)session_map) == TPIPE_OK,
              "clear tenant ClientSession map before typed insert");
        check(TPipe_TraceServerSessionMap_putJson(
                  thread, (tpipe_handle_t)session_map, "refresh-1",
                  "{\"tenant\":\"tenant-a\",\"expiresAt\":9876,\"kind\":\"REFRESH\",\"parentToken\":\"access-1\"}") == TPIPE_OK,
              "insert provider ClientSession through map JSON");
        mapped_session = TPipe_TraceServerSessionMap_getHandle(
            thread, (tpipe_handle_t)session_map, "refresh-1");
        check(mapped_session != 0, "get typed ClientSession map handle");
        check(mapped_session == (tpipe_handle_t)TPipe_TraceServerSessionMap_getHandle(
                  thread, (tpipe_handle_t)session_map, "refresh-1"),
              "map ClientSession handle preserves identity");
        if (mapped_session != 0) {
            int session_size = 0;
            char* mapped_tenant = read_typed_json(thread, (tpipe_handle_t)mapped_session,
                                                  TPipe_TraceClientSession_getTenant, &session_size);
            check(mapped_tenant != NULL && strcmp(mapped_tenant, "tenant-a") == 0,
                  "read mapped ClientSession.tenant");
            free(mapped_tenant);
            check(TPipe_TraceClientSession_getExpiresAt(thread, mapped_session) == 9876L,
                  "read mapped ClientSession.expiresAt");
        }
        check(TPipe_TraceServerSessionMap_getHandle(
                  thread, (tpipe_handle_t)session_map, "missing") == 0,
              "missing ClientSession map entry returns null handle");
        check(TPipe_TraceServerSessionMap_remove(thread, (tpipe_handle_t)session_map, "refresh-1") == 1,
              "remove mapped ClientSession entry");
        if (mapped_session != 0) {
            int session_size = 0;
            char* retained_tenant = read_typed_json(thread, (tpipe_handle_t)mapped_session,
                                                    TPipe_TraceClientSession_getTenant, &session_size);
            check(retained_tenant != NULL && strcmp(retained_tenant, "tenant-a") == 0,
                  "mapped ClientSession remains valid after map removal");
            free(retained_tenant);
        }
    }

    tpipe_handle_t default_sessions = TPipe_TraceServerRegistry_clientSessions(thread);
    check(default_sessions != 0, "get legacy client-session map");
    tpipe_handle_t typed_default_sessions = TPipe_TraceServerRegistry_defaultSessions(thread);
    check(typed_default_sessions != 0, "get typed default client-session map");
    tpipe_handle_t typed_legacy_session = 0;
    if (default_sessions != 0) {
        check(TPipe_TraceServerClientSessions_put(thread, (tpipe_handle_t)default_sessions,
                                                  "legacy", 17L) == TPIPE_OK,
              "insert legacy scalar client-session entry");
        check(TPipe_TraceServerClientSessions_getHandle(
                  thread, (tpipe_handle_t)default_sessions, "legacy") == 0,
              "legacy scalar entry does not fabricate typed ClientSession");
        if (typed_default_sessions != 0) {
            typed_legacy_session = TPipe_TraceServerSessionMap_getHandle(
                thread, (tpipe_handle_t)typed_default_sessions, "legacy");
            check(typed_legacy_session != 0,
                  "typed default map resolves the legacy entry's provider session");
            check(typed_legacy_session == (tpipe_handle_t)TPipe_TraceServerSessionMap_getHandle(
                      thread, (tpipe_handle_t)typed_default_sessions, "legacy"),
                  "typed default ClientSession handle preserves identity");
            if (typed_legacy_session != 0) {
                int typed_size = 0;
                char* typed_tenant = read_typed_json(
                    thread, (tpipe_handle_t)typed_legacy_session,
                    TPipe_TraceClientSession_getTenant, &typed_size);
                check(typed_tenant != NULL && strcmp(typed_tenant, "default") == 0,
                      "read typed default ClientSession.tenant");
                free(typed_tenant);
                check(TPipe_TraceClientSession_getExpiresAt(thread, typed_legacy_session) == 17L,
                      "read typed default ClientSession.expiresAt");
            }
        }
        check(TPipe_TraceServerClientSessions_remove(thread, (tpipe_handle_t)default_sessions,
                                                     "legacy") == 1,
              "remove legacy scalar client-session entry");
    }

    if (item != 0) check(TPipe_TraceSummary_release(thread, item) == TPIPE_OK, "release TraceListResult item handle");
    if (second_item != 0) check(TPipe_TraceSummary_release(thread, second_item) == TPIPE_OK,
                                "release second TraceListResult item handle");
    if (lenient_item != 0) check(TPipe_TraceSummary_release(thread, lenient_item) == TPIPE_OK,
                                 "release lenient TraceListResult item handle");
    if (result != 0) check(TPipe_TraceListResult_release(thread, tpipe_u64_as_i64(result)) == TPIPE_OK, "release TraceListResult handle");
    if (result_without_kind != 0) check(TPipe_TraceListResult_release(thread, tpipe_u64_as_i64(result_without_kind)) == TPIPE_OK,
                                        "release nullable-kind TraceListResult handle");
    if (lenient_result != 0) check(TPipe_TraceListResult_release(thread, tpipe_u64_as_i64(lenient_result)) == TPIPE_OK,
                                   "release lenient TraceListResult handle");
    if (filter != 0) check(TPipe_TraceFilter_release(thread, tpipe_u64_as_i64(filter)) == TPIPE_OK, "release TraceFilter handle");
    if (ws_event != 0) check(TPipe_TraceServerWebSocketEnvelope_release(thread, tpipe_u64_as_i64(ws_event)) == TPIPE_OK, "release event WebSocket handle");
    if (ws_summary != 0) check(TPipe_TraceServerWebSocketEnvelope_release(thread, tpipe_u64_as_i64(ws_summary)) == TPIPE_OK, "release summary WebSocket handle");
    if (mapped_session != 0) check(TPipe_TraceClientSession_release(thread, (tpipe_handle_t)mapped_session) == TPIPE_OK,
                                   "release mapped ClientSession handle");
    if (typed_legacy_session != 0) check(TPipe_TraceClientSession_release(thread, (tpipe_handle_t)typed_legacy_session) == TPIPE_OK,
                                         "release typed default ClientSession handle");
    if (session_map != 0) check(TPipe_TraceServerSessionMap_release(thread, (tpipe_handle_t)session_map) == TPIPE_OK,
                                "release tenant ClientSession map");
    if (typed_default_sessions != 0) check(TPipe_TraceServerSessionMap_release(thread, (tpipe_handle_t)typed_default_sessions) == TPIPE_OK,
                                           "release typed default ClientSession map");
    if (default_sessions != 0) check(TPipe_TraceServerClientSessions_release(thread, (tpipe_handle_t)default_sessions) == TPIPE_OK,
                                     "release legacy client-session map");
    if (client_session != 0) check(TPipe_TraceClientSession_release(thread, (tpipe_handle_t)client_session) == TPIPE_OK,
                                   "release ClientSession handle");

    if (nested_compression != 0) {
        check(TPipe_CompressionConfig_release(thread, tpipe_u64_as_i64(nested_compression)) == TPIPE_OK,
              "release nested CompressionConfig handle");
    }
    if (config != 0) {
        check(TPipe_TraceServerConfig_release(thread, tpipe_u64_as_i64(config)) == TPIPE_OK,
              "release TraceServerConfig handle");
    }
    if (tls != 0) check(TPipe_TlsConfig_release(thread, tpipe_u64_as_i64(tls)) == TPIPE_OK, "release TlsConfig handle");
    if (compression != 0) check(TPipe_CompressionConfig_release(thread, tpipe_u64_as_i64(compression)) == TPIPE_OK, "release CompressionConfig handle");

    if (list_envelope_json != 0) check(TPipe_TraceListEnvelope_release(thread, list_envelope_json) == TPIPE_OK, "release JSON TraceListEnvelope handle");
    if (payload_json != 0) check(TPipe_TracePayload_release(thread, payload_json) == TPIPE_OK, "release JSON TracePayload handle");
    if (summary_json != 0) check(TPipe_TraceSummary_release(thread, summary_json) == TPIPE_OK, "release JSON TraceSummary handle");
    if (refresh_request_json != 0) check(TPipe_TraceRefreshRequest_release(thread, refresh_request_json) == TPIPE_OK, "release JSON RefreshRequest handle");
    if (auth_response_json != 0) check(TPipe_TraceAuthResponse_release(thread, auth_response_json) == TPIPE_OK, "release JSON AuthResponse handle");
    if (auth_request_json != 0) check(TPipe_TraceAuthRequest_release(thread, auth_request_json) == TPIPE_OK, "release JSON AuthRequest handle");

    check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
    check(graal_tear_down_isolate(thread) == 0, "tear down isolate");
    printf("SUMMARY: %d checks, %d failures\n", checks, failures);
    return failures == 0 ? 0 : 1;
}
