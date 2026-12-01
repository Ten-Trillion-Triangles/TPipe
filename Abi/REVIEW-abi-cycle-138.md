# Cycle 138 — DistributionGrid Envelope

## Scope

1 new HandleKind exposed via 44 new TPipe_* exports:

| Type | Fields | Breakdown |
|------|--------|-----------|
| `DistributionGridEnvelope` | 21 | 7 simple strings + 1 Boolean + 3 nested P2PTransport + 1 nested MultimodalContent + 3 nested policy HandleKinds + 1 List<String> executionNotes + 1 List<DistributionGridHopRecord> hopHistory + 3 NESTED NULLABLE + 1 Map<String, String> attributes + 1 simple String durableStateKey |

### Symbol count breakdown

- Lifecycle: 2
- Simple (8): taskId, originNodeId, senderNodeId, currentNodeId, taskIntent, currentObjective, durableStateKey, completed = 16
- Nested non-nullable HandleKinds (7): originTransport, senderTransport, currentTransport, content, routingPolicy, tracePolicy, credentialPolicy = 14
- NESTED NULLABLE HandleKinds (3): latestOutcome, latestFailure, sessionRef = 6
- List<String> executionNotes = 2
- List<HopRecord> hopHistory = 2 (hand-built in get path)
- Map<String, String> attributes = 2
- **Total: 2 + 16 + 14 + 6 + 2 + 2 + 2 = 44** ✓

### Nested HandleKinds reused

- `P2PTransport` × 3 (originTransport, senderTransport, currentTransport)
- `CONTENT` (MultimodalContent — uses `TPipe_Content_create`/`_release`)
- `DISTRIBUTION_GRID_ROUTING_POLICY`
- `DISTRIBUTION_GRID_TRACE_POLICY`
- `DISTRIBUTION_GRID_CREDENTIAL_POLICY`
- `DISTRIBUTION_GRID_OUTCOME` (NESTED NULLABLE)
- `DISTRIBUTION_GRID_FAILURE` (NESTED NULLABLE)
- `DISTRIBUTION_GRID_SESSION_REF` (NESTED NULLABLE)

### List<HopRecord> hand-build (cycle 138 AOT extension)

Following the cycle 122/123/124/125/127/129/133/137 pattern, the `hopHistory: MutableList<DistributionGridHopRecord>` field on `DistributionGridEnvelope` is exposed via:
- **get path**: hand-builds JSON for each `HopRecord` (7 simple strings + 2 enums + 2 Longs)
- **set path**: inline static call site `Util.deserialize<MutableList<DistributionGridHopRecord>>(text)` keeps the `$$serializer` reachable

### Map<String, String> attributes

`attributes: MutableMap<String, String>` field uses:
- **get path**: existing `Map<*, *>` branch with simple String value encoding (no Pair)
- **set path**: existing `paramType == java.util.Map::class.java` else branch `Util.deserialize<MutableMap<String, String>>(text)`

## Files touched

- `src/main/kotlin/com/TTT/Native/HandleTypes.kt` — 1 new enum entry (DISTRIBUTION_GRID_ENVELOPE)
- `src/main/kotlin/com/TTT/Native/NativeBridge.kt` — 44 new bridge functions + hand-build for `HopRecord` in `optionFieldGetJson` List branch + set case in `optionFieldSetJsonList` for "hopHistory" on Envelope
- `src/main/java/com/TTT/Native/TPipeBootstrap.java` — 44 new @CEntryPoint wrappers (generated via `/tmp/gen_cycle138.py`)
- `src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json` — 1 new reflection entry
- `test/native/c/graalvm_abi.h` — 44 new C function declarations
- `test/native/c/test_tpipe_abi.c` — new `test_distribution_grid_envelope_cycle138_lifecycle` function

## Tests

- Build: `BUILD SUCCESSFUL in 3m 23s` (one-shot, no earlyoom kill)
- C tests: cycle 138 ran 82 PASS / 0 FAIL
- Cumulative: 5139 PASS / 0 FAIL (was 5057 at cycle 137; +82 new)
- Test crashed after cycle 75 in the known cycle 34 teardown segfault — no regression

## Test coverage for cycle 138

- All 8 simple fields of `DistributionGridEnvelope` (defaults + round-trips)
- executionNotes, hopHistory, attributes (defaults + round-trips; hopHistory uses hand-built JSON for set + get with structural verification)
- 7 nested non-nullable handle pairs: defaults non-zero, set+get+identity for `content` (one of the 7)
- 3 NESTED NULLABLE handle pairs: defaults 0L, set+get+identity for `latestOutcome`, set to 0L clears
- Error paths: 3 invalid-handle + 1 null-argument cases

## Deferred / out-of-scope (unchanged)

- `DistributionGridMemoryPolicy.summarizer` lambda (cycle 127)
- `PumpStation.summaryAgent` P2PInterface (cycle 127)
- `P2PAgentListing.container` interface + `.factory` lambda (cycle 131)
- `P2PTrustedRegistrySource.admissionFilter` lambda (cycle 131)
- `val`-only field setters (~30 lines of infrastructure) — see cycle 137 review
- ~30 other function-typed setters — all need lambda FFI / interface FFI work

## Remaining DistributionGrid value types (1 of 9 left after this cycle)

| Type | Fields | Notes |
|------|--------|-------|
| `DistributionGridDurableState` | 8 | Wraps Envelope + 1 NESTED NULLABLE SessionRef |

## Cumulative

- Symbols exported: 2129 + 44 = 2173
- Tests: 5139 PASS / 0 FAIL
- HandleKinds: 61 (was 60)
