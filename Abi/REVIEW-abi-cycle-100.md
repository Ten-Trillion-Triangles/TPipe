# Cycle 100 — P2PDescriptor.transport per-field accessors

## Goal

Expose per-field accessors for the embedded
`P2PDescriptor.transport: P2PTransport` data class.
The C side can now read and write the transport
sub-object (method, address, auth body) without
round-tripping through `setFromJson` / `getJson`.

## New symbols (6)

| symbol | returns |
|--------|---------|
| `TPipe_P2PDescriptor_getTransportMethod` | int (Transport enum ordinal) |
| `TPipe_P2PDescriptor_setTransportMethod` | int (0 or -5 on invalid ordinal) |
| `TPipe_P2PDescriptor_getTransportAddress` | string (size query + copy) |
| `TPipe_P2PDescriptor_setTransportAddress` | int (0 on success) |
| `TPipe_P2PDescriptor_getTransportAuthBody` | string (size query + copy) |
| `TPipe_P2PDescriptor_setTransportAuthBody` | int (0 on success) |

The setter for `transportMethod` validates the
ordinal against `com.TTT.PipeContextProtocol.Transport.entries`
(Auto, Stdio, Tpipe, Http, Python, Kotlin, JavaScript,
Unknown) and returns -5 (`INVALID_ARGUMENT`) for
out-of-range ordinals, matching the cycle 35 pattern
used for the sibling `setContextProtocol` setter.

## Source mods

### New bridge methods (Kotlin)

6 new methods in `NativeBridge.kt`, slotted right
after `p2pDescriptorSetContextProtocol`. No
reflection — `transport` is a public field of the
P2PDescriptor data class, so the bridge just calls
`d.transport.transportMethod.ordinal` /
`d.transport.transportMethod = arr[ordinal]` /
`d.transport.transportAddress = String(value, UTF_8)`.

### New C entry points (Java @CEntryPoint)

6 new `@CEntryPoint` declarations in
`TPipeBootstrap.java`. The 4 string accessors use
the standard `readOutBuf` + `writeOutResult` helper
pattern with explicit `bufferSize.isNull()` guard
(cycle 80/90 pattern). The 2 enum accessors
return int directly.

### C header

`graalvm_abi.h` gained 6 new function declarations
+ a doc comment block noting that
`transportMethod` is the
`com.TTT.PipeContextProtocol.Transport` enum
ordinal.

### C test

The existing P2PDescriptor lifecycle test was
extended with 13 new assertions covering:

* `getTransportMethod` default = TPIPE (ordinal 2)
* `getTransportAddress` size query = 1
* `getTransportAddress` default = ""
* `getTransportAuthBody` default = ""
* `setTransportMethod(ordinal=HTTP)` then
  `getTransportMethod() == HTTP` round-trip
* `setTransportAddress("tcp://localhost:8080")` then
  `getTransportAddress() == "tcp://localhost:8080"`
  round-trip
* `setTransportAuthBody("secret-credential")` then
  `getTransportAuthBody() == "secret-credential"`
  round-trip
* `setTransportMethod(ordinal=999)` returns -5

The size-query assertion confirms the new string
accessors correctly return the byte count needed
to hold the empty string (1 byte for the NUL
terminator) when called with a NULL buffer — the
same backport that cycle 90 applied to the rest
of the C ABI.

## AOT reachability metadata

The metadata agent was not re-run because cycle
100 introduces no new reflection patterns. All
six new bridge methods call public data class
field accessors that are already part of the
AOT metadata.

## Test results

2605 PASS / 0 FAIL in `test_tpipe_abi`. The exit
139 (SIGSEGV) is the pre-existing teardown segfault
from cycle 34, unchanged by this cycle.

The 21 JVM-side `NativeBridgeTest` tests all pass.

## Next step

Remaining work for 1:1 ABI coverage:

1. **Kotlin lambda FFI** — see cycle 78 review for
   the full list of function-typed setters that are
   still blocked.
2. **P2PDescriptor other embedded objects** —
   `contextProtocol: ContextProtocol` (already
   exposed), `pcpDescriptor: PcpContext`,
   `requestTemplate: P2PRequest`,
   `distributionGridMetadata: DistributionGridNodeMetadata`
   are the next natural targets. Cycle 75 added
   `get*Json` / `set*Json` for the analogous
   DistributionGridRegistryMetadata case.
3. **Junction phase-level data** —
   `phaseOrder: MutableList<JunctionWorkflowPhase>`,
   `phaseResults: MutableList<JunctionWorkflowPhaseResult>`,
   `discussionDecision: DiscussionDecision`.
4. **JunctionBinding data class fields** — `kind`,
   `roleName`, `weight`.
5. **Continue audit** — every cycle still turns up
   small sets of unused accessors.

## ABI symbol count

Before cycle 100: 991 TPipe_* function symbols.
After cycle 100:  997 TPipe_* function symbols
(991 + 6 new exports).
