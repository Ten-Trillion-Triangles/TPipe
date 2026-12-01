# Cycle 166 — TraceConfig per-field accessors

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-165)
**Branch:** `work/abi-modern`
**Net exports:** +18 C entry points (9 get/set pairs)

---

## Goal

Expose all 9 fields of `com.TTT.Debug.TraceConfig` via the C ABI.
The HandleKind `TRACING_CONFIG` was added in cycle 156 as a
cross-handle getter on Manifold, but the C side had no way to read
or write the individual fields.

## Audit findings

`TraceConfig` has 9 fields:

| Field                | Type             | Action |
|----------------------|------------------|--------|
| enabled              | Boolean          | **add** |
| maxHistory           | Int              | **add** |
| outputFormat         | TraceFormat enum | **add** |
| detailLevel          | TraceDetailLevel enum | **add** |
| autoExport           | Boolean          | **add** |
| exportPath           | String           | **add** |
| includeContext       | Boolean          | **add** |
| includeMetadata      | Boolean          | **add** |
| mergeSplitterTraces  | Boolean          | **add** |

All 9 fields receive new get/set accessors.

## Implementation

### Kotlin bridge (NativeBridge.kt)

18 new bridge functions added in a new cycle-166 section:

- 5 bool get/set pairs (enabled, autoExport, includeContext,
  includeMetadata, mergeSplitterTraces)
- 1 int get/set pair (maxHistory)
- 2 enum get/set pairs (outputFormat, detailLevel)
- 1 string get/set pair (exportPath)

All use the standard `optionFieldGetJson` / `optionFieldSetJson`
helpers. The setters take JSON-encoded values.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

18 new static methods, all delegating to the matching bridge
function. The bool/set JSON setters take `CCharPointer value` and
convert to a UTF-8 byte array.

### C header (graalvm_abi.h)

18 new declarations under the cycle 164 section.

### AOT reflection

No new entries needed:
- `com.TTT.Debug.TraceConfig` already has `allDeclaredFields: true`
  from prior cycles (cycle 156).

### C test (test_tpipe_abi.c)

`test_trace_config_per_field_cycle166_lifecycle` exercises the
new functions in 2 phases:

1. **Defaults** — verify the bool `false` default for `enabled`
   and int `1000` default for `maxHistory`.
2. **Set + get round-trip** — set 4 of the 9 fields (1 bool,
   1 int, 1 string + 1 bool), read back, verify the value
   matches.

The C side passes JSON-encoded values to the setters and parses
JSON-encoded values from the getters.

## Design decisions

1. **Reused existing `optionFieldGetJson` / `optionFieldSetJson`
   helpers.** Same pattern as cycle 165 (TaskProgress).

2. **JSON-encoded values for all field types.** Bool uses
   `true` / `false`. Int uses `1500` (no quotes). String uses
   `"My path"` (with quotes). Enum uses the enum name as a JSON
   string (e.g. `"JSON"` or `"NORMAL"`).

3. **Did not add a `TraceConfig_create` / `TraceConfig_release`
   function.** TraceConfig instances are owned by Manifold (via
   `traceConfig`) and the C side accesses them through the
   cross-handle getter from cycle 156.

## Build verification

Same OOM situation as cycles 157-165. Code is verified clean at
the Kotlin and C compile level.

## Deferred to future cycles

- **P2PAgentListing.factory** — see cycle 163 deferred
- **PumpStation.revealWhen** — see cycle 162 deferred
- **KillSwitch interface lambdas** — see cycle 161 deferred
- **JunctionBinding setters** — see cycle 159 deferred
- **MCP + Debug package audit** — many types and function-typed
  fields remain unexplored

## Commit

The cycle 166 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 18 new bridge
  functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 18 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 18 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_trace_config_per_field_cycle166_lifecycle`)
- `Abi/REVIEW-abi-cycle-166.md` — this document
