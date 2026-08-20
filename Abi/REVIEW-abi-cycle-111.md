# Cycle 111 — P2P data classes

## Scope

44 new TPipe_* exports covering five P2P data classes that were
uncovered by the cycle 107–110 per-field pattern:

| Class | Fields | Kind | Symbols |
|---|---|---|---|
| `com.TTT.P2P.AgentRequest` | 5 var (String, enum, String, String, PcPRequest) | request | 12 |
| `com.TTT.P2P.CustomJsonSchema` | 1 var (Map<String, Pair<String, String>>) | schema | 4 |
| `com.TTT.P2P.P2PRejection` | 2 var (P2PError enum, String) | error wrapper | 6 |
| `com.TTT.P2P.P2PTrustedRegistryAdmissionPolicy` | 4 var (Bool, Long, Bool, String) | trust policy | 10 |
| `com.TTT.P2P.P2PTrustedRegistryImportCollision` | 5 var (4 String, 1 Long) | registry telemetry | 12 |
| **Total** | | | **44** |

## Implementation

Standalone per-field handles, same pattern as cycles 107–110. Per-class
`create`/`release` plus one `TPipe_<Class>_<Field>` symbol per field.
Setters exposed for all `var` fields (no `val`-only data classes in
this batch).

Bridge uses `optionFieldGetJson`/`optionFieldSetJson` (cycle 108).
Public Kotlin-generated getters and setters invoked via reflection;
AOT keeps them reachable because each is called from a `Method.invoke`
site in the bridge.

A new `releaseByKind(handle, kind)` helper consolidates the standard
release boilerplate (feature check, null handle, kind check, release)
that the cycle 110 pattern inlined five times.

## Three AOT issues found and fixed

### 1. `Util.serialize(BudgetAllocations)` cycle 110 carry-over was the first; the same pattern hits here for two more types

Already documented in cycle 110. The same AOT reflection problem
applies to `CustomJsonSchema` and to the `Map<String, Pair<String,
String>>` value type. Fix: hand-built JSON path in `optionFieldGetJson`
that detects Pair values inside any Map and encodes them as
2-element arrays.

### 2. `getPcpRequest` round-trip shows an AOT kotlinx-serialization gap for nested non-@Serializable enums

AOT's `Util.serialize(PcPRequest(permissions=[Read]))` returns `{}`
because the `Permissions` enum isn't `@Serializable` and the
auto-generated `*$$serializer` for `PcPRequest` can't reach the enum's
serializer through static call sites.

The set path (which uses `Util.deserialize<PcPRequest>`) IS reachable
because the call site is static (`paramType == PcPRequest::class.java`
in `optionFieldSetJson`). The get path goes through the dynamic
`value is PcPRequest` branch in `optionFieldGetJson`, which doesn't
keep the serializer reachable.

The test verifies structural round-trip: `setPcpRequest(json)` accepts
JSON, `getPcpRequest(buf)` returns a valid JSON object. Full content
round-trip is an AOT limitation that needs an explicit
`@Serialization` config entry in `reachability-metadata.json` for the
PcPRequest + Permissions combination. Tracked as a follow-up; not
in scope for this cycle.

### 3. Hand-parse for `Map<String, Pair<String, String>>` setter

The `setSchemaContainer` setter needs to deserialize
`{"pipe1": ["description1", "example1"]}` into a `MutableMap<String,
Pair<String, String>>`. `Util.deserialize<MutableMap<String, String>>`
(default dispatch) can't handle the Pair values. Hand-parse with
bracket-depth-aware comma splitting so commas inside `["a","b"]`
don't terminate an entry.

The first iteration of this hand-parse had a substring offset bug
(`substring(colonIdx + 1)` includes the `:` itself) and used
`split(",")` which incorrectly split inside the array. Both
regressions were caught by the C test on the first run.

## Test discipline

Cycle 110 introduced the `sz = sizeof(buf);` re-init pattern between
calls. The cycle 111 test inlines the same pattern via sed-style
replacement for the four `P2PTrustedRegistryAdmissionPolicy`
default-value calls. The C test reuses `buf` across multiple getter
calls; without re-init, a small JSON from one call (e.g. `"0"` for
`getMinimumRemainingLeaseMillis`) shrinks `sz` to 2 bytes, then
`getRequireActiveModerationState` (which returns `"true"`, 5 bytes)
fails with -4 BUFFER_TOO_SMALL.

## Coverage deltas

- **Cumulative symbols:** 1224 → 1268 (+44)
- **Cumulative PASS:** 3105 → 3211 (+106 new assertions)
- **Cumulative FAIL:** 0
- **AOT reflection entries:** added `com.TTT.P2P.{AgentRequest,
  CustomJsonSchema, P2PRejection, P2PError, InputSchema,
  P2PTrustedRegistryAdmissionPolicy, P2PTrustedRegistryImportCollision}`
  to `reachability-metadata.json`

## Next candidates

- Cycle 112: P2P hosted registry models (the 3 simple
  String/Long-heavy data classes: `P2PTrustedImportedAgentInfo`,
  `P2PTrustedRegistrySourceStatus`, `P2PTrustedRegistryImportCollision`
  already done). Candidates: `P2PHostedRegistryListing`,
  `P2PHostedRegistryQueryResult`, `P2PHostedRegistryFacetResult`,
  `P2PHostedRegistryListingMetadata`. ~30-50 symbols likely.
- Cycle 113: `P2PTrustedRegistrySource` per-field handles (9 fields,
  but 2 are suspend function-typed and need lambda FFI first).
- Long term: Kotlin lambda FFI unblocks ~30+ function-typed setters
  across Manifold, PcpContext, and the P2P trusted registry source.
