# Cycle 39 — Pipeline P2PInterface read+write

## Goal

Ship the `P2PInterface` read/write surface on `com.TTT.Pipeline.Pipeline`.
Cycles 22 and 25 shipped the same surface for `Pipe`, `Manifold`,
`Junction`, and `DistributionGrid`; `Pipeline` was missed because it
carries its own `setP2pDescription()` / `setP2pTransport()` /
`setP2pRequirements()` overrides on private fields.

Setting a Pipeline's `p2pDescriptor.agentName` before adding it to a
Junction or DistributionGrid is what enables multi-role bindings:
Junction's binding key is `p2pDescriptor.agentName`, not
`pipelineName`. Cycle 35's Junction test was forced to use one
Junction per role because Pipeline didn't have this surface. Cycle
39 unblocks multi-role same-Junction tests.

## New symbols (6)

| C symbol | Bridge method | Source |
|----------|---------------|--------|
| `TPipe_Pipeline_setP2pDescriptionJson` | `pipelineSetP2pDescriptionJson` | `Pipeline.setP2pDescription(desc)` |
| `TPipe_Pipeline_getP2pDescriptionJson` | `pipelineGetP2pDescriptionJson` | `Pipeline.getP2pDescription()` |
| `TPipe_Pipeline_setP2pTransportJson` | `pipelineSetP2pTransportJson` | `Pipeline.setP2pTransport(t)` |
| `TPipe_Pipeline_getP2pTransportJson` | `pipelineGetP2pTransportJson` | `Pipeline.getP2pTransport()` |
| `TPipe_Pipeline_setP2pRequirementsJson` | `pipelineSetP2pRequirementsJson` | `Pipeline.setP2pRequirements(r)` |
| `TPipe_Pipeline_getP2pRequirementsJson` | `pipelineGetP2pRequirementsJson` | `Pipeline.getP2pRequirements()` |

## Source mods

None. All access is via the public `P2PInterface` methods on
Pipeline — no reflection needed. `P2PDescriptor`, `P2PTransport`,
and `P2PRequirements` are all `@Serializable` so the bridge can
use `Util.deserialize<T>(json)` and `Util.serialize(obj)` for the
JSON hop.

## Findings during implementation

1. **Public method, not reflection.** Earlier P2P description setters
   on `Pipe` (cycle 22) used reflection on the `p2pDescriptor`
   field because the field was `protected`. `Pipeline` exposes
   public `setP2pDescription()` / `setP2pTransport()` /
   `setP2pRequirements()` overrides from `P2PInterface`, so cycle
   39 uses direct method calls — no `getDeclaredField` /
   `setAccessible` round-trip. Same pattern, cleaner code, same
   JSON hop on the C side.

2. **`Util.serialize` uses `prettyPrint = true`.** First test pass
   expected `"agentName":"cycle39-pipe"` (compact JSON) but the
   bridge returned `"agentName": "cycle39-pipe"` (with a space
   after the colon). The test was updated to do a lenient
   substring match — checks for the field name and value
   separately, not the exact punctuation. This matches how cycle
   25's `getAgentDescriptor` test handles the same JSON output.

3. **`getP2pTransport()` returns the `P2PTransport` value, not
   `null`.** Unlike the description (which is nullable in the data
   class), `P2PTransport` is a non-nullable value. After setting a
   transport, `getP2pTransportJson` returns the JSON
   representation. Before setting, it returns `"null"`.

4. **Cycle 35 work-around now unblocked.** Cycle 35's test comment
   said "Junction binding keys are p2pDescriptor.agentName (not
   pipelineName) — fresh pipelines all default to Pipeline, so the
   test uses one Junction per role." With cycle 39's symbols, a
   test can now set the pipeline's `agentName` to a unique value
   before adding it to a Junction, enabling multi-role
   same-Junction tests in a future cycle.

## Test results

```
[pipeline p2p interface cycle 39]
  PASS  TPipe_init                                         rc=0
  PASS  pl                                                 value=...
  PASS  TPipe_Pipeline_getP2pDescriptionJson               = 'null' (initial)
  PASS  TPipe_Pipeline_getP2pTransportJson                 = 'null' (initial)
  PASS  TPipe_Pipeline_getP2pRequirementsJson              = 'null' (initial)
  PASS  TPipe_Pipeline_set/getP2pDescriptionJson           round-trip
  PASS  TPipe_Pipeline_set/getP2pTransportJson             round-trip
  PASS  TPipe_Pipeline_setP2pDescriptionJson               rc=-5 (malformed)
  PASS  TPipe_Pipeline_setP2pTransportJson                 rc=-5 (malformed)
  PASS  TPipe_Pipeline_set/getP2pRequirementsJson          round-trip
  PASS  TPipe_Pipeline_setP2pDescriptionJson               rc=-2 (invalid handle)
  PASS  TPipe_Pipeline_release                             clean teardown
  PASS  TPipe_shutdown                                      clean shutdown
```

**Full suite:** 1026 PASS / 0 FAIL. Same pre-existing teardown
segfault at the end of cycle 34 (ContextBank CRUD) still occurs
but does not affect the cycle 39 result.

## ABI symbol count

Before cycle 39: 514 TPipe_* exports.
After cycle 39:  520 TPipe_* exports (514 + 6 new).
