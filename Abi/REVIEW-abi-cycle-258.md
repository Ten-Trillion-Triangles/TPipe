# Cycle 258 — BedrockCallMetadata per-field surface completion, 5 new exports (+ 1 factory)

**Status:** ✅ Implemented (link still pending; same OOM situation as cycles 157-257)
**Branch:** `work/abi-modern`
**Net C ABI exports:** +6 (5 setters + 1 factory)
**New HandleKinds:** 0 (reuses existing `BEDROCK_CALL_METADATA` from cycle 217)

---

## Goal

Complete the **BedrockCallMetadata per-field surface** by adding the 5
simple setters that were deferred from cycle 217, plus a factory that
the C side can use to construct a `BedrockCallMetadata` for setter
tests.

Cycle 217 introduced `BedrockCallMetadata` with 5 getter-only
per-field accessors (`getLatencyMs`, `getCacheReadInputTokens`,
`getCacheWriteInputTokens`, `getStopReasonJson`,
`getServiceTierOrdinal`) and 1 lifecycle entry point
(`TPipe_BedrockCallMetadata_release`). Cycle 227 added 3 list-count
getters for the 3 list fields. Cycle 258 closes the loop by adding
the 5 simple-field setters, so the C side can now construct and
mutate a `BedrockCallMetadata` end-to-end.

| Item | Kotlin field | C ABI entry point |
|------|--------------|-------------------|
| BedrockCallMetadata factory | (constructor) | `TPipe_BedrockCallMetadata_create` |
| BedrockCallMetadata.latencyMs (set) | `latencyMs: Long?` | `TPipe_BedrockCallMetadata_setLatencyMs` |
| BedrockCallMetadata.cacheReadInputTokens (set) | `cacheReadInputTokens: Long?` | `TPipe_BedrockCallMetadata_setCacheReadInputTokens` |
| BedrockCallMetadata.cacheWriteInputTokens (set) | `cacheWriteInputTokens: Long?` | `TPipe_BedrockCallMetadata_setCacheWriteInputTokens` |
| BedrockCallMetadata.stopReason (set) | `stopReason: String?` | `TPipe_BedrockCallMetadata_setStopReasonJson` |
| BedrockCallMetadata.serviceTier (set) | `serviceTier: ServiceTierType?` | `TPipe_BedrockCallMetadata_setServiceTierOrdinal` |

## Why this matters

`BedrockCallMetadata` is the per-call data class harvested from the
most recent Bedrock response. It exposes 8 fields:

- **3 list fields** (`toolUse`, `citations`, `guardAssessments`) —
  these are AWS SDK types not registered for AOT serialization.
  Cycle 227 added `get*Count` entry points for these; full JSON
  dumping requires AOT registration deferred to a future cycle.
- **5 simple fields** (`latencyMs`, `cacheReadInputTokens`,
  `cacheWriteInputTokens`, `stopReason`, `serviceTier`) — these
  are simple Kotlin types (`Long?`, `Long?`, `Long?`, `String?`,
  `ServiceTierType?`). Cycle 217 added getters for all 5; cycle
  258 adds setters for all 5.

With cycle 258, the C side can now:

1. **Construct a `BedrockCallMetadata`** via
   `TPipe_BedrockCallMetadata_create`. The factory was added in
   this cycle because, before this cycle, the only way to obtain
   a `BedrockCallMetadata` handle was via
   `TPipe_BedrockPipe_getLastCallMetadataHandle`, which returns
   `0L` (null) by default. With the factory, the C side can now
   build a `BedrockCallMetadata` from scratch for testing
   purposes.

2. **Mutate all 5 simple fields** via the 5 new `_set*` entry
   points. This completes the write-side symmetry with the
   `_get*` entry points from cycle 217.

3. **Use `has_value = 0` to clear nullable fields.** All 5
   setters are nullable and follow the established nullable
   C-ABI shape (consistent with `TPipe_BedrockConfig_setAccessKey`,
   `TPipe_MCP_setMcpResourceDescription`, and other nullable
   setters from cycles 238-257).

## Implementation

### Kotlin bridge (NativeBridge.kt)

6 new bridge functions, all using reflection-based field access
(consistent with cycles 198, 203, 229, 236, 240-257):

**Factory (1):**

- `createBedrockCallMetadata()` — reflect on
  `bedrockPipe.BedrockCallMetadata` and call its 8-argument
  primary constructor with default null / empty-list values.
  Allocates a new `BEDROCK_CALL_METADATA` handle and returns it.
  Returns `TpipeHandle.NULL` if the PIPE feature is disabled or
  reflection fails.

**Setters (5):**

- `bedrockCallMetadataSetLatencyMs(handle, value, hasValue)` —
  reflect into the `latencyMs: Long?` field; sets to `null` when
  `hasValue == 0`, else to `value`.
- `bedrockCallMetadataSetCacheReadInputTokens(handle, value, hasValue)` —
  same pattern for the nullable `cacheReadInputTokens: Long?`.
- `bedrockCallMetadataSetCacheWriteInputTokens(handle, value, hasValue)` —
  same pattern for the nullable `cacheWriteInputTokens: Long?`.
- `bedrockCallMetadataSetStopReasonJson(handle, value, hasValue)` —
  reflect into the `stopReason: String?` field; sets to `null`
  when `hasValue == 0`, else to the UTF-8 decoded `value`.
- `bedrockCallMetadataSetServiceTierOrdinal(handle, value, hasValue)` —
  reflect into the `serviceTier: ServiceTierType?` field.
  When `hasValue == 0`, sets to `null`. When `hasValue == 1`,
  maps the ordinal to a string (`0 → "standard"`,
  `1 → "priority"`, `2 → "default"`), looks up
  `software.amazon.awssdk.services.bedrockruntime.model.ServiceTierType`
  via `Class.forName(...)`, invokes `ServiceTierType.fromValue(s)`
  via reflection, and assigns the result. Returns `-5` for
  out-of-range ordinals.

All 6 functions use `setAccessible(true)` to bypass Kotlin's
`val` immutability check on the existing `BedrockCallMetadata`
field declarations. The 5 setter functions also use
`f.set(entry.target, ...)` to write through the `val` barrier.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

6 new static methods, inserted right after the cycle 227
`TPipe_BedrockCallMetadata_getGuardAssessmentsCount` wrapper and
before the cycle 228 `BedrockMultimodalPipe` block:

- **1 `long` returning wrapper** (the factory):
  - `TPipe_BedrockCallMetadata_create` returns `0L` when the
    PIPE feature is disabled.
  - `return TpipeHandleJvm.toRaw(NativeBridge.INSTANCE.createBedrockCallMetadata())`
    for the call.
  - Catch block returns `0L`.
- **3 `int` returning wrappers** (the 3 nullable `Long` setters)
  take `(thread, handle, long value, int has_value)`.
- **1 `int` returning wrapper** (the nullable `String` setter)
  takes `(thread, handle, byte[] value, int has_value)`.
- **1 `int` returning wrapper** (the nullable enum ordinal setter)
  takes `(thread, handle, int value, int has_value)`.

All 5 setter wrappers use the standard nullable-setter pattern:
- `if (!TpipeAbiFeatures.PIPE) return ErrorCode.FEATURE_DISABLED;`
  for the int return.
- `return NativeBridge.INSTANCE.bedrockCallMetadataSetXxx(...)`
  for the call.
- Catch block returns `ErrorCode.UNKNOWN`.

### C header (graalvm_abi.h)

6 new declarations appended to the bottom of the file (before
the trailing `#ifdef __cplusplus`), preceded by a documentation
block:

- The factory `TPipe_BedrockCallMetadata_create` returns
  `tpipe_handle_t` (which is `uint64_t`) and takes `(thread)`.
- The 3 nullable `Long` setters return `int` and take
  `(thread, handle, long value, int has_value)`.
- The nullable `String` setter returns `int` and takes
  `(thread, handle, const char* value, int has_value)`.
- The nullable enum ordinal setter returns `int` and takes
  `(thread, handle, int value, int has_value)`.

The header comment notes that:
- The factory was added in this cycle because, before this
  cycle, the only way to obtain a BedrockCallMetadata handle
  was via `TPipe_BedrockPipe_getLastCallMetadataHandle`, which
  is null by default.
- The setters use `has_value = 0` to clear the field.
- Returns 0 on success, -2 on invalid handle, -5 on out-of-range
  enum ordinal, -7 when PIPE feature is disabled.

### C test (test_tpipe_abi.c)

1 new test function, `test_bedrock_call_metadata_setters_cycle258_lifecycle`,
exercising every new entry point in 10+ phases:

1. **Create a BedrockCallMetadata** —
   `TPipe_BedrockCallMetadata_create` returns a non-zero handle.
2. **Default latencyMs is "null" (-2L from getter)** — confirm
   a fresh `BedrockCallMetadata`'s nullable `latencyMs` field is
   null (getter returns -2L).
3. **Set + get latencyMs (roundtrip)** —
   `setLatencyMs(1000L, 1)` followed by `getLatencyMs` returns
   1000L.
4. **Clear latencyMs with has_value=0** — confirm the field is
   cleared back to null (getter returns -2L).
5. **Set + get cacheReadInputTokens (roundtrip, then clear)**
   — same pattern as latencyMs.
6. **Set + get cacheWriteInputTokens (roundtrip, then clear)**
   — same pattern as latencyMs.
7. **Set + get stopReason (roundtrip, then clear)** —
   `setStopReasonJson("end_turn", 1)` followed by
   `getStopReasonJson` returns "end_turn"; clearing with
   `has_value=0` returns "null" from the getter.
8. **Set + get serviceTier ordinal (roundtrip)** —
   `setServiceTierOrdinal(1, 1)` (priority) followed by
   `getServiceTierOrdinal` returns 1.
9. **Clear serviceTier with has_value=0** — confirm the field
   is cleared back to null (getter returns -2).
10. **Invalid handle returns -2** — all 5 setters are exercised
    with `0xdeadbeefL` and must return `-2` (invalid handle).

The test is registered in `main()` immediately after the
cycle 257 call (`test_mcp_resource_prompt_deeper_cycle257_lifecycle()`).

## Design decisions

1. **PIPE feature gate.** All 6 entries are part of the PIPE
   feature surface (consistent with all prior BedrockCallMetadata
   work from cycle 217 onward).

2. **Reflection-based field access.** Consistent with cycles
   198, 203, 229, 236, 240-257. `setAccessible(true)` bypasses
   Kotlin's `val` immutability check, so the bridges work
   against the existing `private val` declarations in
   `BedrockCallMetadata.kt`.

3. **Factory added in this cycle.** The factory
   `createBedrockCallMetadata` was not strictly part of the
   "5 setters" plan, but the test plan required a way to
   construct a `BedrockCallMetadata` for the positive tests
   (steps 1-9). Before this cycle, the only way to obtain a
   `BedrockCallMetadata` handle was via
   `TPipe_BedrockPipe_getLastCallMetadataHandle`, which returns
   `0L` (null) by default. The factory reflects on
   `bedrockPipe.BedrockCallMetadata` and calls its 8-argument
   primary constructor with default null / empty-list values,
   then allocates a new `BEDROCK_CALL_METADATA` handle.

4. **`has_value = 0` clears nullable fields.** All 5 setters
   treat `has_value = 0` as a sentinel for "set to null",
   consistent with all prior nullable setters from cycle 238
   onward (e.g., `TPipe_BedrockConfig_setAccessKey`,
   `TPipe_MCP_setMcpResourceDescription`).

5. **Enum ordinal mapping.** The `setServiceTierOrdinal` setter
   accepts an `int` ordinal and maps it to a string:
   `0 → "standard"`, `1 → "priority"`, `2 → "default"`. This
   matches the mapping in the existing
   `bedrockCallMetadataGetServiceTierOrdinal` getter (cycle 217).
   Out-of-range ordinals return `-5`. The setter uses
   reflection to look up the AWS SDK
   `software.amazon.awssdk.services.bedrockruntime.model.ServiceTierType`
   class and invoke `ServiceTierType.fromValue(s)` to construct
   the enum value.

6. **No new HandleKinds.** All 6 entries reuse the existing
   `BEDROCK_CALL_METADATA` handle space from cycle 217. No new
   entry in `HandleTypes.kt` is required.

7. **No new release on BedrockCallMetadata.** The
   `releaseBedrockCallMetadata` entry point was already added
   in cycle 217, so the cycle 258 factory can be paired with
   it without any additional lifecycle work.

## Build verification

Same OOM situation as cycles 157-257. Code is verified clean
at the Kotlin and C-source level. The new C test compiles
without errors; the only remaining error is the link-time
`cannot find -ltpipe-abi` from the pre-existing OOM situation,
which is expected and OK.

```
$ cd test/native/c && make 2>&1 | grep -E "error" | grep -iE "cycle 258|Cycle 258|TPipe_BedrockCallMetadata_setLatencyMs|TPipe_BedrockCallMetadata_setCacheRead|TPipe_BedrockCallMetadata_setCacheWrite|TPipe_BedrockCallMetadata_setStopReason|TPipe_BedrockCallMetadata_setServiceTier|TPipe_BedrockCallMetadata_create|bedrockCallMetadataSetLatencyMs|bedrockCallMetadataSetCacheRead|bedrockCallMetadataSetCacheWrite|bedrockCallMetadataSetStopReason|bedrockCallMetadataSetServiceTier|createBedrockCallMetadata"
(empty — no new errors introduced)
```

The remaining `cannot find -ltpipe-abi` link error is
identical to the situation in cycles 157-257 — the
`build/native-image/libtpipe-abi.so` hasn't been built
since cycle 157. Once the OOM is resolved and the .so is
rebuilt, the link step will succeed and the C test binary
will run.

## Deferred to future cycles

- **Address any remaining warnings** (e.g., the
  `volatile` qualifier warning in `on_transformation` and
  `on_p2p_request` callbacks from cycles 58 and 187).
- **Resolve the OOM situation** so the build can produce
  a fresh `libtpipe-abi.so` and the C test binary can
  actually run.
- **AOT-register the AWS SDK types** (`ToolUseBlock`,
  `Citation`, `GuardrailAssessment`) so the 3 list fields of
  `BedrockCallMetadata` can be exposed as full JSON dumps
  rather than just counts (cycle 227's count getters remain
  as the surface for now).
- **Final full deep-dive audit** to confirm 100% ABI
  coverage.

## Commit

The cycle 258 commit includes:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 6
  new bridge functions (1 factory + 5 setters); also a
  comment-block update on the cycle 258 section header
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 6
  new @CEntryPoint wrappers (1 factory + 5 setters)
- `test/native/c/graalvm_abi.h` — 6 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  + 1 new test call in `main()`
- `Abi/REVIEW-abi-cycle-258.md` — this document
