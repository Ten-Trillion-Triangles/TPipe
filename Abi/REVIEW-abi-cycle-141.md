# Cycle 141 — Pipe quintet (audit follow-up)

## Scope

5 new HandleKinds from the audit, exposed via 38 new TPipe_* exports:

| Type | Fields | Breakdown |
|------|--------|-----------|
| `PagePreview` | 5 | 5 val-only (get only) |
| `PipeError` | 5 + 1 | 5 val + 1 @Transient var `exception: Throwable?` (not exposable; val-only) |
| `StallEvent` | 9 | 9 val-only (get only) |
| `StreamingStallConfig` | 5 | 5 val-only (get only) |
| `TimeoutBundle` | 2 | 2 var: `contentCopy: MultimodalContent`, `isPipeRunning: Boolean` (full get+set) |

### Symbol count breakdown

- `PagePreview`: 2 lifecycle + 5 gets (val) = 7
- `PipeError`: 2 lifecycle + 5 gets (val) = 7
- `StallEvent`: 2 lifecycle + 9 gets (val) = 11
- `StreamingStallConfig`: 2 lifecycle + 5 gets (val) = 7
- `TimeoutBundle`: 2 lifecycle + 2 × 2 (var get+set) = 6
- **Total: 7 + 7 + 11 + 7 + 6 = 38** ✓

## Infrastructure fix: `is`-prefix Kotlin boolean property

Cycle 141 surfaced a bug in the existing `optionFieldGetJson` and `optionFieldSetJson` helpers. For Kotlin boolean properties typed as `var isFoo: Boolean`, the JVM bytecode generates:
- Getter: `boolean isFoo()` (no `get` prefix because the name already starts with `is`)
- Setter: `void setFoo(boolean)` (the `is` is replaced with `set`; first letter of the rest stays uppercase)

The previous helpers only looked for `getXxx` getters and `setXxx` setters. Fixed both:
- `optionFieldGetJson` now also tries the `is`-prefix form when the field name starts with `is` followed by an uppercase letter.
- `optionFieldSetJson` now computes `setXxx` (with original case) when the field name starts with `is` followed by an uppercase letter.

This was triggered by `TimeoutBundle.isPipeRunning`. The bug would have hit any future `var isFoo: Boolean` field.

## Files touched

- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 5 new enum entries (PAGE_PREVIEW, PIPE_ERROR, STALL_EVENT, STREAMING_STALL_CONFIG, TIMEOUT_BUNDLE)
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 38 new bridge functions + is-prefix getter/setter fix in optionFieldGetJson/optionFieldSetJson
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 38 new @CEntryPoint wrappers (generated via `/tmp/gen_cycle141.py`)
- `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json` — 5 new reflection entries
- `test/native/c/graalvm_abi.h` — 38 new C function declarations
- `test/native/c/test_tpipe_abi.c` — new `test_pipe_quintet_cycle141_lifecycle` function

## Tests

- Build: `BUILD SUCCESSFUL in 2m 36s` (after one debug rebuild to fix the is-prefix bug)
- C tests: cycle 141 ran 75 PASS / 0 FAIL
- Cumulative: 5277 PASS / 0 FAIL (was 5202 at cycle 140; +75 new)
- Test crashed after cycle 75 in the known cycle 34 teardown segfault — no regression

## Test coverage for cycle 141

- All 5 fields of `PagePreview` (defaults verified)
- All 5 exposable fields of `PipeError` (defaults; eventType=PIPE_FAILURE, phase=EXECUTION)
- All 9 fields of `StallEvent` (defaults)
- All 5 fields of `StreamingStallConfig` (defaults; windowSize=50, stddevMultiplier=3.0, etc.)
- Both fields of `TimeoutBundle` (defaults + round-trip; isPipeRunning set/get works, contentCopy handle pair set/get works)
- Error paths: 5 null-handle release cases

## Remaining Context types (14 of 14 audit gaps still pending)

| Type | Fields | Notes |
|------|--------|-------|
| `CacheConfig` | 7 | val-only |
| `CacheStatistics` | 4 | val-only |
| `ContextElementSearchResult` | 4 | val-only |
| `ConverseData` | 4 | 2 var |
| `KeyBundle` | 7 | 6 var |
| `LockRequest` | 4 | val-only |
| `LoreBook` | 4 | 4 var |
| `LoreBookQueryResult` | 6 | val-only |
| `MemoryErrorResponse` | 5 | 2 var |
| `MemorySearchResult` | 2 | val-only |
| `StorageMetadata` | 13 | 1 var |
| `TodoList` | 3 | 3 var |
| `TodoListTask` | 8 | 8 var |
| `TodoTaskArray` | 4 | 4 var |

## Cumulative

- Symbols exported: 2196 + 38 = **2234**
- Tests: **5277 PASS / 0 FAIL**
- HandleKinds: 67 (was 62)
- is-prefix Kotlin boolean bug: **FIXED**
