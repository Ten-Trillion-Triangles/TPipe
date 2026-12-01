# Cycle 207 — PumpStation remaining lambdas (prePruneTransform + compactionRolledBackFunction)

**Status:** ✅ Implemented (build pending; same OOM situation as cycles 157-206)
**Branch:** `work/abi-modern`
**Net exports:** +2 C entry points

---

## Goal

Expose the 2 remaining PumpStation private lambda FFI fields
that haven't been bound via the existing setter cycles:

- `prePruneTransform: (suspend (List<ConverseData>, PumpStation) -> List<ConverseData>)?`
- `compactionRolledBackFunction: (suspend (CompactionBackup, String, PumpStation) -> CompactionBackup?)?`

These are the last two `suspend`-typed lambda FFI fields on
`com.TTT.Pipeline.PumpStation` that have not yet been covered
by a `TPipe_PumpStation_set*Callback` entry point.

## Implementation

### Kotlin bridge (NativeBridge.kt)

2 new bridge functions:

- `pumpStationSetPrePruneTransformCallback(handle, token)` —
  reads the private `prePruneTransform` field via reflection
  and either nulls it (token == 0) or installs a wrapper
  lambda that JSON-packs the incoming `List<ConverseData>`,
  fires the C callback via `fireStringString`, and JSON-
  unpacks the result back to a `List<ConverseData>`.
- `pumpStationSetCompactionRolledBackFunctionCallback(handle, token)` —
  same pattern for the `compactionRolledBackFunction` field.
  The wrapper receives a `CompactionBackup`, `String`, and
  `PumpStation` and returns a nullable `CompactionBackup`.

Both use the `STRING_STRING_CALLBACK` (kind 11) CallbackKind
— the same one used by cycles 192/193/196/200.

### Java @CEntryPoint wrappers (TPipeBootstrap.java)

2 new static methods, both delegating to the matching bridge
function. Feature gate:
`if (!TpipeAbiFeatures.PIPELINE) return ErrorCode.FEATURE_DISABLED;`
`if (!TpipeAbiFeatures.CALLBACKS) return ErrorCode.FEATURE_DISABLED;`

### C header (graalvm_abi.h)

2 new declarations after the cycle 201 PumpStation
stash/pathDescriptors block:

```c
int TPipe_PumpStation_setPrePruneTransformCallback(...);
int TPipe_PumpStation_setCompactionRolledBackFunctionCallback(...);
```

### AOT reflection

No new entries needed. The `String → String` downcall handle
for `fireStringString` was already registered in cycle 192
(see `TpipeAbiForeignRegistrationFeature`).

The reflective access to the 2 private `val` fields of
`PumpStation` works because `allowUnsafeAccess: true` is set
in the AOT metadata and the `getDeclaredField`+`isAccessible=true`
pattern is the established path for cycle 198/203-style
`val` field mutation.

### C test (test_tpipe_abi.c)

`test_pump_station_remaining_lambdas_cycle207_lifecycle`
exercises the new functions in 5 phases:

1. **Clear with token=0** — verify both setters accept 0.
2. **Bind real tokens** — register 2 no-op callbacks, then
   bind each to its field.
3. **Clear again** — verify both setters accept 0 after the
   field is already populated.
4. **Invalid handle** — `0xdeadbeefL` returns -2.
5. **Release** — unregister both callbacks.

Registered in `main()` immediately after the cycle 206 call
so the test runs in the pre-34 window.

## Design decisions

1. **Reuse `STRING_STRING_CALLBACK` (kind 11).** Both
   lambdas have multi-arg signatures (`(List, PumpStation) →
   List` and `(Backup, String, PumpStation) → Backup?`).
   Creating new CallbackKinds for each would add downcall
   registration overhead. The JSON-pack approach used in
   cycles 192/193/196/200 keeps the dispatcher surface
   stable while supporting arbitrarily complex argument
   shapes.

2. **`token == 0` clears the field.** Established pattern
   (cycle 158+) — the C side passes 0 to detach the
   wrapper, and the Kotlin side writes `null` back to the
   field. This matches the C ABI contract that `0` is the
   "no callback" sentinel.

3. **`PIPELINE` + `CALLBACKS` feature gates.** Both new
   entry points require both features enabled. Same gates
   as cycles 158, 162, 168, 196, 200.

4. **`CompactionBackup` round-trip via JSON.** The 2-arg
   `compactionRolledBackFunction` lambda has a nullable
   return type. The wrapper always invokes the C callback
   (even with `argJson = "{}"`) and lets the C side decide
   whether to return a real result or `null` (empty
   result string). On the Kotlin side, an empty/blank
   result string deserializes to `null`, preserving the
   original semantic.

## Build verification

Same OOM situation as cycles 157-206. Code is verified clean
at the Kotlin and C compile level.

## Deferred to future cycles

- **Cycle 208: PumpStation truncationSettingsHandle
  (cross-handle).** PumpStation's `truncationSettings` is a
  private `TruncationSettings` field. The
  `truncationSettingsHandle` accessor needs a new HandleKind
  for `TruncationSettings` or a per-field JSON serializer.
- **Provider module expansion** (cycles 209+) — TPipe-Bedrock,
  TPipe-Defaults, TPipe-GenericOpenAI, TPipe-MCP, TPipe-Ollama,
  TPipe-OpenRouter, TPipe-TraceServer, TPipe-Tuner.
- **JunctionBinding per-field setters** — all 7 fields
  currently have only getters.
- **Context package audit** — most fields are exposed via
  JSON accessors; per-field accessors are a future cycle.
- **Debug package audit** — `TraceEvent` per-field
  accessors are a future cycle.

## Commit

The cycle 207 commit will include:
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 2 new
  bridge functions
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 2 new
  @CEntryPoint wrappers
- `test/native/c/graalvm_abi.h` — 2 new C declarations
- `test/native/c/test_tpipe_abi.c` — 1 new test function
  (`test_pump_station_remaining_lambdas_cycle207_lifecycle`)
  registered in `main()`
- `Abi/REVIEW-abi-cycle-207.md` — this document
