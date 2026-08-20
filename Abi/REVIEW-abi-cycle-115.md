# Cycle 115 — P2PTransport + 3 more P2PDescriptor nested handle pairs

## Scope

14 new TPipe_* exports, continuing the cycle 114 handle-aliasing
pattern across more of the P2P surface:

| Group | Symbols |
|---|---|
| `P2PTransport` (3 fields + 2 lifecycle: enum + 2 String) | 8 |
| `P2PDescriptor.getPcpDescriptorHandle` / `setPcpDescriptorHandle` | 2 |
| `P2PDescriptor.getRequestTemplateHandle` / `setRequestTemplateHandle` | 2 |
| `P2PDescriptor.getTransportHandle` / `setTransportHandle` | 2 |
| **Total** | **14** |

## The nested handle pattern, now applied to P2PDescriptor

Cycle 114 introduced the pattern with 3 nested fields. Cycle 115
applies it to P2PDescriptor's three nested data class fields:

1. `pcpDescriptor: PcpContext` — already exposed as `PCP_CONTEXT`
   HandleKind (cycle 107)
2. `requestTemplate: P2PRequest?` — already exposed as `PCP_REQUEST`
   HandleKind (cycle 109)
3. `transport: P2PTransport` — new HandleKind this cycle (3 simple
   fields: `Transport` enum, `transportAddress: String`,
   `transportAuthBody: String`)

The C side can now:
- Call `TPipe_P2PDescriptor_getPcpDescriptorHandle(desc)` to get a
  handle aliasing the `pcpDescriptor` object, then use the existing
  `TPipe_PcpContext_*` symbols to mutate it directly.
- Set a new `requestTemplate` by creating a `P2PRequest` and calling
  `TPipe_P2PDescriptor_setRequestTemplateHandle(desc, newReq)`.
- Similarly for the transport.

## AOT reflection entries added

The handle-aliasing pattern uses `Class.getDeclaredField()` which
requires AOT reflection config. Cycles 110–114 added their target
types to `reachability-metadata.json`. Cycle 115 needed entries for
**four** more types that previous cycles had accessed only via
`Method.invoke` (per-field getter/setter) and not via field
reflection:

- `com.TTT.P2P.P2PDescriptor` (the parent whose fields we now access)
- `com.TTT.PipeContextProtocol.PcpContext` (nested type)
- `com.TTT.P2P.P2PRequest` (nested type)
- `com.TTT.P2P.P2PTransport` (nested type, also has its own per-field
  accessors so it needs the methods too)

This is the first cycle to surface this. Future cycles that apply
the handle-aliasing pattern to a new parent type will need to
remember to add the parent to AOT reflection config — the per-field
getter pattern doesn't need it because the methods are statically
reachable.

## Test discipline

The cycle 115 C test initially referenced `TPipe_PcpContext_setThreadPoolId`
and `TPipe_P2PRequest_setFunctionName` (functions that don't exist in
the ABI). The first compile failed. Caught at compile time, fixed to
use functions that do exist (`setCurrentUserId`, `setAuthBody`).

This is a different failure mode from the runtime issues caught in
previous cycles. Future cycles that call into the existing PcpContext
or P2PRequest accessors should check `graalvm_abi.h` first to see
which accessors are actually exposed.

## Cumulative stats

- **Cumulative symbols:** 1368 → 1382 (+14)
- **Cumulative PASS:** 3467 → 3513 (+46 new assertions)
- **Cumulative FAIL:** 0
- **AOT reflection entries:** added 4 types (P2PDescriptor, PcpContext,
  P2PRequest, P2PTransport) with `allDeclaredFields: true` and
  `allDeclaredMethods: true`

## What this unlocks

The pattern generalizes cleanly. Every parent class with a nested
data class field of an already-exposed HandleKind can now opt in.
The list of "ready to apply" nested fields grows as we add more
HandleKinds.

Cumulative nested handle pairs added so far (cycles 114 + 115):
- `P2PHostedRegistryStatus.stats` → `P2PHostedRegistryListingStats`
- `P2PHostedRegistryInfo.protocolVersion` → `DistributionGridProtocolVersion`
- `P2PHostedRegistryMutationResult.lease` → `P2PHostedListingLease`
- `P2PDescriptor.pcpDescriptor` → `PcpContext`
- `P2PDescriptor.requestTemplate` → `P2PRequest`
- `P2PDescriptor.transport` → `P2PTransport`

## Next candidates

- Cycle 116: P2P hosted registry request/response envelopes
  (`P2PHostedRegistryPublishRequest`, etc.). 6 classes, ~30-50
  symbols. Mostly String/Long/enum, ready for the per-field pattern.
- Cycle 117: Audit data classes (`P2PHostedRegistryAuditRecord`,
  `P2PHostedRegistryAuditQuery`, `P2PHostedRegistryAuditQueryResult`).
  ~20-30 symbols.
- Cycle 118: Expose `P2PHostedRegistryListing` (9 fields + 4 nested)
  so cycle 114's deferred `listing` field can be handled. Then add
  the `getListingHandle`/`setListingHandle` pair on
  `P2PHostedRegistryMutationResult`.
