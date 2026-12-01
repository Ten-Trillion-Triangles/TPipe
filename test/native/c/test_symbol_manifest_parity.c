#define _GNU_SOURCE

#include "graalvm_abi.h"

#include <dlfcn.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>

/*
 * Capability-manifest and exported-symbol parity (ABI-005).
 *
 * TPipe_getCapabilities advertises exactly TpipeAbiSymbols.ENABLED_SYMBOLS, and
 * generateTpipeAbiBootstrap built that list from symbolRequirements(symbol) while
 * its physical pruning filtered on symbolGroup(symbol). For the six entrypoints
 * that require two feature groups the two predicates disagreed:
 *
 *   TPipe_PumpStationDefaults_withCodex               requires codex + pipeline
 *   TPipe_PumpStationDefaults_withCodexAndPathJson    requires codex + pipeline
 *   TPipe_CodexConfig_getManifoldMemoryHandle         requires codex + manifold
 *   TPipe_CodexConfig_setManifoldMemoryHandle         requires codex + manifold
 *   TPipe_ManifoldDefaults_withCodex                  requires codex + manifold
 *   TPipe_ManifoldDefaults_buildDefaultManagerPipelineCodex  requires codex + manifold
 *
 * Each is owned by one of its two groups, so with the other group excluded the
 * shared library kept the body (its owning group was still enabled) and dropped
 * the name from the manifest: a C host could resolve the symbol with dlsym yet
 * TPipe_getCapabilities denied it existed. The surviving bodies were just as
 * misleading: they answered 0L, the null handle, which is indistinguishable from
 * a legitimate "nothing to return" result, instead of answering
 * TPIPE_ERR_FEATURE_DISABLED the way every other compile-time-gated route does.
 *
 * This fixture pins the three layers together in whatever configuration it is
 * built against:
 *
 *   - the manifest, whose featureGroups and symbols arrays are parsed here;
 *   - the image's dynamic symbol table, probed with dlsym(RTLD_DEFAULT, ...),
 *     which is the same view a C host or a dynamic loader has;
 *   - the runtime answers of the six bodies, reached through function pointers
 *     so the fixture still links against an image that pruned them.
 *
 * The load-bearing assertion is the parity one: every advertised symbol must
 * resolve, and each of the six must be advertised exactly when every group it
 * requires is enabled. An all-feature image satisfies this on the old generator
 * as well; the discriminating run is a codex-excluded image, where the old build
 * advertised five thousand seven hundred and eighty of five thousand seven
 * hundred and eighty-six exported names and left the six undiscoverable. Build
 * it with:
 *
 *   make symbol-manifest-parity \
 *     TPIPE_SO=../../../build/native-image-no-codex/libtpipe-abi-no-codex.so
 *
 * A codex-excluded image also prunes the codex setup routes, so no part of this
 * fixture may call them by name; every entrypoint below is resolved first.
 */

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
    fflush(stdout);
}

#define SYMBOL_NAME_CAPACITY 160
#define VIOLATION_CAPACITY 256
#define DESCRIPTION_CAPACITY 512

/* An entrypoint whose body is gated on more than the feature group that owns it. */
typedef struct {
    const char* symbol;
    const char* const* required_groups;
    int required_group_count;
} gated_entrypoint_t;

static const char* const codex_with_manifold_groups[] = {"codex", "manifold"};
static const char* const codex_with_pipeline_groups[] = {"codex", "pipeline"};

/* The six multi-requirement entrypoints, in the order they appear in the header. */
static const gated_entrypoint_t gated_entrypoints[] = {
    {"TPipe_ManifoldDefaults_withCodex", codex_with_manifold_groups, 2},
    {"TPipe_ManifoldDefaults_buildDefaultManagerPipelineCodex", codex_with_manifold_groups, 2},
    {"TPipe_PumpStationDefaults_withCodex", codex_with_pipeline_groups, 2},
    {"TPipe_PumpStationDefaults_withCodexAndPathJson", codex_with_pipeline_groups, 2},
    {"TPipe_CodexConfig_getManifoldMemoryHandle", codex_with_manifold_groups, 2},
    {"TPipe_CodexConfig_setManifoldMemoryHandle", codex_with_manifold_groups, 2},
};

static const int gated_entrypoint_count =
    (int)(sizeof(gated_entrypoints) / sizeof(gated_entrypoints[0]));

/* A feature group and the symbol name prefixes its entrypoints carry. */
typedef struct {
    const char* group;
    const char* const* prefixes;
    int prefix_count;
} group_prefix_rule_t;

static const char* const codex_prefixes[] = {"TPipe_Codex"};
static const char* const manifold_prefixes[] = {"TPipe_Manifold"};
static const char* const pipeline_prefixes[] = {"TPipe_Pipeline", "TPipe_PumpStation", "TPipe_Path"};

static const group_prefix_rule_t group_prefix_rules[] = {
    {"codex", codex_prefixes, 1},
    {"manifold", manifold_prefixes, 1},
    {"pipeline", pipeline_prefixes, 3},
};

static const int group_prefix_rule_count =
    (int)(sizeof(group_prefix_rules) / sizeof(group_prefix_rules[0]));

/* Report whether the JSON array named by array_key contains needle. The
 * capability manifest is single-line and neither array nests a ']', so the first
 * ']' after the key closes the array. */
static int json_array_contains(const char* json, const char* array_key, const char* needle) {
    if (json == NULL) return 0;
    const char* array_start = strstr(json, array_key);
    if (array_start == NULL) return 0;
    array_start = strchr(array_start, '[');
    if (array_start == NULL) return 0;
    const char* array_end = strchr(array_start, ']');
    if (array_end == NULL) return 0;
    size_t needle_length = strlen(needle);
    for (const char* cursor = array_start; cursor + needle_length <= array_end; ++cursor) {
        if (strncmp(cursor, needle, needle_length) == 0) return 1;
    }
    return 0;
}

/* Report whether the featureGroups array advertises a group. */
static int group_enabled(const char* capabilities, const char* group) {
    char quoted_group[64];
    snprintf(quoted_group, sizeof(quoted_group), "\"%s\"", group);
    return json_array_contains(capabilities, "\"featureGroups\"", quoted_group);
}

/* Called once per quoted entry of a JSON array. Returning 0 stops the walk. */
typedef int (*json_entry_visitor)(const char* entry, size_t entry_length, void* context);

/* Walk the quoted entries of the JSON array named by array_key. Returns the
 * number of entries visited. Entry text is handed over unescaped and bounded. */
static int visit_json_array(const char* json, const char* array_key,
                            json_entry_visitor visitor, void* context) {
    if (json == NULL) return 0;
    const char* array_start = strstr(json, array_key);
    if (array_start == NULL) return 0;
    array_start = strchr(array_start, '[');
    if (array_start == NULL) return 0;
    const char* cursor = array_start + 1;
    int visited = 0;
    while (*cursor != '\0' && *cursor != ']') {
        if (*cursor != '"') {
            cursor += 1;
            continue;
        }
        const char* entry_start = cursor + 1;
        const char* entry_end = entry_start;
        while (*entry_end != '\0' && *entry_end != '"') {
            if (*entry_end == '\\' && entry_end[1] != '\0') entry_end += 1;
            entry_end += 1;
        }
        if (*entry_end != '"') return visited;
        if (visitor(entry_start, (size_t)(entry_end - entry_start), context) == 0) return visited;
        visited += 1;
        cursor = entry_end + 1;
    }
    return visited;
}

/* Resolve an exported entrypoint through the dynamic loader, the same view a C
 * host has of the shared library. The address is moved with memcpy so no object
 * to function pointer cast is needed. */
static int resolve_entrypoint(const char* symbol, void* target, size_t target_size) {
    void* address = dlsym(RTLD_DEFAULT, symbol);
    if (address == NULL) return 0;
    if (target_size != sizeof(address)) return 0;
    memcpy(target, &address, target_size);
    return 1;
}

/* The answer a compile-time-gated handle route gives when its feature group is
 * off. A handle-returning entrypoint reports the sentinel through its handle. */
static int is_feature_disabled_handle(tpipe_handle_t handle) {
    return handle == (tpipe_handle_t)(int64_t)TPIPE_ERR_FEATURE_DISABLED;
}

/* True when every group the entrypoint requires is advertised by the manifest. */
static int entrypoint_gate_open(const char* capabilities, const gated_entrypoint_t* entrypoint) {
    for (int index = 0; index < entrypoint->required_group_count; ++index) {
        if (!group_enabled(capabilities, entrypoint->required_groups[index])) return 0;
    }
    return 1;
}

/* The manifest must not name an entrypoint the image pruned, and must not omit
 * one it exported. For the six multi-requirement entrypoints that parity is
 * stated per group: advertised, resolvable and gate-open all agree. */
static void test_gated_entrypoint_parity(const char* capabilities) {
    for (int index = 0; index < gated_entrypoint_count; ++index) {
        const gated_entrypoint_t* entrypoint = &gated_entrypoints[index];
        int gate_open = entrypoint_gate_open(capabilities, entrypoint);
        char quoted_symbol[SYMBOL_NAME_CAPACITY];
        char description[DESCRIPTION_CAPACITY];
        snprintf(quoted_symbol, sizeof(quoted_symbol), "\"%s\"", entrypoint->symbol);
        int advertised = json_array_contains(capabilities, "\"symbols\"", quoted_symbol);
        int resolvable = dlsym(RTLD_DEFAULT, entrypoint->symbol) != NULL;
        snprintf(description, sizeof(description),
                 "manifest advertises %s exactly when its required groups are enabled "
                 "(advertised=%d gateOpen=%d)",
                 entrypoint->symbol, advertised, gate_open);
        check(advertised == gate_open, description);
        snprintf(description, sizeof(description),
                 "image exports %s exactly when its required groups are enabled "
                 "(resolvable=%d gateOpen=%d)",
                 entrypoint->symbol, resolvable, gate_open);
        check(resolvable == gate_open, description);
        snprintf(description, sizeof(description),
                 "manifest and dynamic symbol table agree for %s (advertised=%d resolvable=%d)",
                 entrypoint->symbol, advertised, resolvable);
        check(advertised == resolvable, description);
    }
}

/* Sweep state for the every-advertised-symbol-resolves walk. */
typedef struct {
    int advertised;
    int unresolved;
    char first_unresolved[SYMBOL_NAME_CAPACITY];
} manifest_sweep_t;

static int visit_advertised_symbol(const char* entry, size_t entry_length, void* context) {
    manifest_sweep_t* sweep = (manifest_sweep_t*)context;
    if (entry_length == 0 || entry_length >= SYMBOL_NAME_CAPACITY) return 1;
    char symbol[SYMBOL_NAME_CAPACITY];
    memcpy(symbol, entry, entry_length);
    symbol[entry_length] = '\0';
    sweep->advertised += 1;
    if (dlsym(RTLD_DEFAULT, symbol) == NULL) {
        sweep->unresolved += 1;
        if (sweep->first_unresolved[0] == '\0') {
            memcpy(sweep->first_unresolved, symbol, sizeof(sweep->first_unresolved));
        }
    }
    return 1;
}

/* Every name the manifest advertises must be present in the shared library: a
 * host that trusts TPipe_getCapabilities must never get a null dlsym. */
static void test_every_advertised_symbol_resolves(const char* capabilities) {
    manifest_sweep_t sweep;
    memset(&sweep, 0, sizeof(sweep));
    int visited = visit_json_array(capabilities, "\"symbols\"", visit_advertised_symbol, &sweep);
    char description[DESCRIPTION_CAPACITY];
    snprintf(description, sizeof(description),
             "walk the manifest's symbols array (visited=%d, advertised=%d)",
             visited, sweep.advertised);
    check(visited > 0 && visited == sweep.advertised, description);
    snprintf(description, sizeof(description),
             "every advertised symbol resolves in the loaded image (unresolved=%d, first=%s)",
             sweep.unresolved,
             sweep.first_unresolved[0] == '\0' ? "none" : sweep.first_unresolved);
    check(sweep.unresolved == 0, description);
}

/* Sweep state for the disabled-group prefix audit. */
typedef struct {
    const char* capabilities;
    int violations;
    char first_violation[VIOLATION_CAPACITY];
} prefix_audit_t;

static int visit_group_prefix(const char* entry, size_t entry_length, void* context) {
    prefix_audit_t* audit = (prefix_audit_t*)context;
    if (entry_length == 0 || entry_length >= SYMBOL_NAME_CAPACITY) return 1;
    char symbol[SYMBOL_NAME_CAPACITY];
    memcpy(symbol, entry, entry_length);
    symbol[entry_length] = '\0';
    for (int rule_index = 0; rule_index < group_prefix_rule_count; ++rule_index) {
        const group_prefix_rule_t* rule = &group_prefix_rules[rule_index];
        if (group_enabled(audit->capabilities, rule->group)) continue;
        for (int prefix_index = 0; prefix_index < rule->prefix_count; ++prefix_index) {
            const char* prefix = rule->prefixes[prefix_index];
            if (strncmp(symbol, prefix, strlen(prefix)) != 0) continue;
            audit->violations += 1;
            if (audit->first_violation[0] == '\0') {
                snprintf(audit->first_violation, sizeof(audit->first_violation),
                         "%s (owned by the disabled %s group)", symbol, rule->group);
            }
            return 1;
        }
    }
    return 1;
}

/* The manifest must not discover an entrypoint that belongs to an excluded
 * group; such a name could only have survived the pruning by mistake. */
static void test_disabled_group_prefixes_absent(const char* capabilities) {
    prefix_audit_t audit;
    memset(&audit, 0, sizeof(audit));
    audit.capabilities = capabilities;
    visit_json_array(capabilities, "\"symbols\"", visit_group_prefix, &audit);
    char description[DESCRIPTION_CAPACITY];
    snprintf(description, sizeof(description),
             "no advertised symbol belongs to a disabled group (violations=%d, first=%s)",
             audit.violations,
             audit.first_violation[0] == '\0' ? "none" : audit.first_violation);
    check(audit.violations == 0, description);
}

/* Resolve an entrypoint the body test needs, returning its name when absent. */
static const char* resolve_required(const char* symbol, void* target, size_t target_size) {
    return resolve_entrypoint(symbol, target, target_size) ? NULL : symbol;
}

/* Exercise the six multi-requirement bodies. This runs only when codex, manifold
 * and pipeline are all enabled, because the setup routes it needs are themselves
 * gated on codex and the fixture must stay loadable in every configuration. */
static void test_gated_entrypoint_bodies(graal_isolatethread_t* thread, const char* capabilities) {
    if (!group_enabled(capabilities, "codex") || !group_enabled(capabilities, "manifold") ||
        !group_enabled(capabilities, "pipeline")) {
        printf("NOTE: codex, manifold and pipeline are not all enabled in this image; the six "
               "multi-requirement bodies are absent and their parity was asserted above\n");
        return;
    }

    tpipe_handle_t (*codex_config_create)(graal_isolatethread_t*, const char*) = NULL;
    int (*codex_config_release)(graal_isolatethread_t*, tpipe_handle_t) = NULL;
    tpipe_handle_t (*memory_configuration_create)(graal_isolatethread_t*) = NULL;
    int (*memory_configuration_release)(graal_isolatethread_t*, tpipe_handle_t) = NULL;
    int (*pipeline_release)(graal_isolatethread_t*, tpipe_handle_t) = NULL;
    int (*manifold_release)(graal_isolatethread_t*, tpipe_handle_t) = NULL;
    int (*pump_station_release)(graal_isolatethread_t*, tpipe_handle_t) = NULL;
    tpipe_handle_t (*get_manifold_memory)(graal_isolatethread_t*, tpipe_handle_t) = NULL;
    int (*set_manifold_memory)(graal_isolatethread_t*, tpipe_handle_t, tpipe_handle_t) = NULL;
    tpipe_handle_t (*manifold_with_codex)(graal_isolatethread_t*, tpipe_handle_t) = NULL;
    tpipe_handle_t (*manager_pipeline_with_codex)(graal_isolatethread_t*, tpipe_handle_t) = NULL;
    tpipe_handle_t (*station_with_codex)(graal_isolatethread_t*, tpipe_handle_t) = NULL;
    tpipe_handle_t (*station_with_codex_and_path_json)(graal_isolatethread_t*, tpipe_handle_t,
                                                       const char*) = NULL;
    int (*station_get_path_count)(graal_isolatethread_t*, tpipe_handle_t) = NULL;
    int (*station_has_path)(graal_isolatethread_t*, tpipe_handle_t, const char*) = NULL;

    const char* unresolved_symbol =
        resolve_required("TPipe_CodexConfig_create", &codex_config_create, sizeof(codex_config_create));
    if (unresolved_symbol == NULL) {
        unresolved_symbol = resolve_required("TPipe_CodexConfig_release", &codex_config_release,
                                             sizeof(codex_config_release));
    }
    if (unresolved_symbol == NULL) {
        unresolved_symbol = resolve_required("TPipe_ManifoldMemoryConfiguration_create",
                                             &memory_configuration_create,
                                             sizeof(memory_configuration_create));
    }
    if (unresolved_symbol == NULL) {
        unresolved_symbol = resolve_required("TPipe_ManifoldMemoryConfiguration_release",
                                             &memory_configuration_release,
                                             sizeof(memory_configuration_release));
    }
    if (unresolved_symbol == NULL) {
        unresolved_symbol = resolve_required("TPipe_Pipeline_release", &pipeline_release,
                                             sizeof(pipeline_release));
    }
    if (unresolved_symbol == NULL) {
        unresolved_symbol = resolve_required("TPipe_Manifold_release", &manifold_release,
                                             sizeof(manifold_release));
    }
    if (unresolved_symbol == NULL) {
        unresolved_symbol = resolve_required("TPipe_PumpStation_release", &pump_station_release,
                                             sizeof(pump_station_release));
    }
    if (unresolved_symbol == NULL) {
        unresolved_symbol = resolve_required("TPipe_CodexConfig_getManifoldMemoryHandle",
                                             &get_manifold_memory, sizeof(get_manifold_memory));
    }
    if (unresolved_symbol == NULL) {
        unresolved_symbol = resolve_required("TPipe_CodexConfig_setManifoldMemoryHandle",
                                             &set_manifold_memory, sizeof(set_manifold_memory));
    }
    if (unresolved_symbol == NULL) {
        unresolved_symbol = resolve_required("TPipe_ManifoldDefaults_withCodex", &manifold_with_codex,
                                             sizeof(manifold_with_codex));
    }
    if (unresolved_symbol == NULL) {
        unresolved_symbol = resolve_required("TPipe_ManifoldDefaults_buildDefaultManagerPipelineCodex",
                                             &manager_pipeline_with_codex,
                                             sizeof(manager_pipeline_with_codex));
    }
    if (unresolved_symbol == NULL) {
        unresolved_symbol = resolve_required("TPipe_PumpStationDefaults_withCodex", &station_with_codex,
                                             sizeof(station_with_codex));
    }
    if (unresolved_symbol == NULL) {
        unresolved_symbol = resolve_required("TPipe_PumpStationDefaults_withCodexAndPathJson",
                                             &station_with_codex_and_path_json,
                                             sizeof(station_with_codex_and_path_json));
    }
    if (unresolved_symbol == NULL) {
        unresolved_symbol = resolve_required("TPipe_PumpStation_getPathCount", &station_get_path_count,
                                             sizeof(station_get_path_count));
    }
    if (unresolved_symbol == NULL) {
        unresolved_symbol = resolve_required("TPipe_PumpStation_hasPath", &station_has_path,
                                             sizeof(station_has_path));
    }

    char description[DESCRIPTION_CAPACITY];
    snprintf(description, sizeof(description),
             "resolve every entrypoint the body test needs (first missing: %s)",
             unresolved_symbol == NULL ? "none" : unresolved_symbol);
    check(unresolved_symbol == NULL, description);
    if (unresolved_symbol != NULL) return;

    tpipe_handle_t configuration = codex_config_create(thread, "gpt-5-codex");
    snprintf(description, sizeof(description),
             "TPipe_CodexConfig_create returns a live configuration handle (handle=%llu)",
             (unsigned long long)configuration);
    check(configuration != 0 && !is_feature_disabled_handle(configuration), description);
    if (configuration == 0) return;

    tpipe_handle_t memory = memory_configuration_create(thread);
    check(memory != 0 && !is_feature_disabled_handle(memory),
          "TPipe_ManifoldMemoryConfiguration_create returns a live memory handle");
    if (memory != 0) {
        check(set_manifold_memory(thread, configuration, memory) == TPIPE_OK,
              "TPipe_CodexConfig_setManifoldMemoryHandle stores the memory handle");
        tpipe_handle_t stored = get_manifold_memory(thread, configuration);
        check(stored == memory,
              "TPipe_CodexConfig_getManifoldMemoryHandle returns the stored handle");
        check(!is_feature_disabled_handle(stored),
              "TPipe_CodexConfig_getManifoldMemoryHandle never answers "
              "TPIPE_ERR_FEATURE_DISABLED while codex and manifold are enabled");
        check(memory_configuration_release(thread, memory) == TPIPE_OK,
              "release the nested manifold memory configuration");
    }

    tpipe_handle_t pipeline = manager_pipeline_with_codex(thread, configuration);
    check(pipeline != 0 && !is_feature_disabled_handle(pipeline),
          "TPipe_ManifoldDefaults_buildDefaultManagerPipelineCodex returns a live pipeline handle");
    if (pipeline != 0) {
        check(pipeline_release(thread, pipeline) == TPIPE_OK,
              "release the Codex manager pipeline");
    }

    tpipe_handle_t manifold = manifold_with_codex(thread, configuration);
    check(manifold != 0 && !is_feature_disabled_handle(manifold),
          "TPipe_ManifoldDefaults_withCodex returns a live manifold handle");
    if (manifold != 0) {
        check(manifold_release(thread, manifold) == TPIPE_OK, "release the Codex manifold");
    }

    /* The no-path Codex station is the shape that hid the ABI-005 divergence: it
     * legitimately answers the null handle because the JVM rejects a station
     * without a required path, which is exactly why the gated body's 0L was
     * indistinguishable from a real result. The body must still be the live one,
     * never the compile-time sentinel. */
    tpipe_handle_t station_without_path = station_with_codex(thread, configuration);
    check(!is_feature_disabled_handle(station_without_path),
          "TPipe_PumpStationDefaults_withCodex reaches the JVM body instead of answering "
          "TPIPE_ERR_FEATURE_DISABLED while codex and pipeline are enabled");
    check(station_without_path == 0,
          "TPipe_PumpStationDefaults_withCodex preserves the JVM required-path failure as the "
          "null handle");

    tpipe_handle_t station = station_with_codex_and_path_json(
        thread, configuration, "{\"pathName\":\"done\",\"pathDescription\":\"Finish task\"}");
    check(station != 0 && !is_feature_disabled_handle(station),
          "TPipe_PumpStationDefaults_withCodexAndPathJson returns a live station handle");
    if (station != 0) {
        check(station_get_path_count(thread, station) == 1,
              "C-configured Codex PumpStation retains the requested path");
        check(station_has_path(thread, station, "done") == 1,
              "C-configured Codex PumpStation path is addressable");
        check(pump_station_release(thread, station) == TPIPE_OK,
              "release the C-configured Codex PumpStation");
    }

    check(codex_config_release(thread, configuration) == TPIPE_OK,
          "release the Codex configuration");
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

    const char* capabilities = TPipe_getCapabilities(thread);
    int manifest_readable = capabilities != NULL && capabilities[0] != '\0';
    check(manifest_readable, "read capability manifest");
    if (manifest_readable) {
        check(strstr(capabilities, "\"abiVersion\":\"") != NULL && group_enabled(capabilities, "core"),
              "capability manifest carries an abiVersion and advertises the core feature group");
        test_gated_entrypoint_parity(capabilities);
        test_every_advertised_symbol_resolves(capabilities);
        test_disabled_group_prefixes_absent(capabilities);
        test_gated_entrypoint_bodies(thread, capabilities);
    }

    check(TPipe_shutdown(thread) == TPIPE_OK, "shutdown TPipe");
    check(TPipe_finalize(thread) == TPIPE_OK, "finalize TPipe");
    check(graal_tear_down_isolate(thread) == 0, "tear down isolate");
    printf("Pass: %d Fail: %d\n", checks - failures, failures);
    return failures == 0 ? 0 : 1;
}
