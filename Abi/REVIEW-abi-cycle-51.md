# Cycle 51 — KillSwitch on 8 containers

## Goal

Ship the missing KillSwitch accessors on the 8 P2PInterface containers
that the cycle 24 + cycle 39 audits identified as missing. Pipe
already had its 3 KillSwitch symbols (getKillSwitchJson,
setKillSwitchJson, clearKillSwitch) from cycle 24. P2PRegistry and
P2PHostedRegistry also have killSwitch but are service objects, not
containers, and are deferred to a follow-up cycle.

## New symbols (24)

| Container | get | set | clear |
|-----------|-----|-----|-------|
| Pipeline | `TPipe_Pipeline_getKillSwitchJson` | `TPipe_Pipeline_setKillSwitchJson` | `TPipe_Pipeline_clearKillSwitch` |
| Manifold | `TPipe_Manifold_getKillSwitchJson` | `TPipe_Manifold_setKillSwitchJson` | `TPipe_Manifold_clearKillSwitch` |
| Junction | `TPipe_Junction_getKillSwitchJson` | `TPipe_Junction_setKillSwitchJson` | `TPipe_Junction_clearKillSwitch` |
| Connector | `TPipe_Connector_getKillSwitchJson` | `TPipe_Connector_setKillSwitchJson` | `TPipe_Connector_clearKillSwitch` |
| MultiConnector | `TPipe_MultiConnector_getKillSwitchJson` | `TPipe_MultiConnector_setKillSwitchJson` | `TPipe_MultiConnector_clearKillSwitch` |
| Splitter | `TPipe_Splitter_getKillSwitchJson` | `TPipe_Splitter_setKillSwitchJson` | `TPipe_Splitter_clearKillSwitch` |
| PumpStation | `TPipe_PumpStation_getKillSwitchJson` | `TPipe_PumpStation_setKillSwitchJson` | `TPipe_PumpStation_clearKillSwitch` |
| DistributionGrid | `TPipe_DistributionGrid_getKillSwitchJson` | `TPipe_DistributionGrid_setKillSwitchJson` | `TPipe_DistributionGrid_clearKillSwitch` |

All 24 follow the same pattern as the existing `TPipe_Pipe_*KillSwitch`
symbols: JSON-encoded `KillSwitch` value via `Util.serialize` /
`Util.deserialize`, with `null` JSON literal as the "no kill switch"
sentinel.

## Source mods

None on the TPipe side. All 8 containers already override
`var killSwitch: KillSwitch?` from `P2PInterface`. The bridge uses
a private helper `p2pFromHandle` that resolves any P2PInterface
handle and casts to the interface type; the per-container
`killSwitchGetJsonForKind`, `killSwitchSetJsonForKind`, and
`killSwitchClearForKind` helpers take a `HandleKind` argument and
share the same code path.

`KillSwitch` is `@Serializable` with `@Transient onTripped` callback
(see KillSwitch KDoc on lines 25-26 of `P2P/KillSwitch.kt`). The
`@Transient` marker means `Util.serialize` skips the callback, so
the JSON wire format only contains `inputTokenLimit` and
`outputTokenLimit`. The bridge doesn't need any special handling.

## Findings during implementation

1. **`Util.serialize` produces pretty-printed JSON for KillSwitch.**
   The first cycle 51 build had 8 round-trip test failures because
   the C test was looking for the compact format
   `"inputTokenLimit":4096` (no space) but the actual output is
   `"inputTokenLimit": 4096` (with space, multi-line). Updated the
   test to use a 4 KB buffer and check for the field name
   substring plus the value `4096` separately, which catches both
   formats.

2. **All 8 containers share one bridge implementation.** The
   `p2pFromHandle` helper does `entry.target as? P2PInterface` and
   the 24 public `pipelineGetKillSwitchJson` /
   `manifoldGetKillSwitchJson` / etc. methods are one-liners that
   delegate to the shared helpers. The 24 Java entry points are
   also one-liners following the existing pattern.

3. **Default `killSwitch` is `null` on a fresh container.** The
   `TPipe_<X>_getKillSwitchJson` round-trip test verifies the
   fresh container returns the JSON literal `"null"` (4 bytes +
   NUL = 5), then the setter writes a real KillSwitch, then the
   getter returns the JSON, then `clear` resets to `"null"`.

## Test results

```
[kill switch cycle 51]
  PASS  Pipeline KillSwitch                              default 'null'
  PASS  Pipeline KillSwitch                              round-trip
  PASS  Pipeline KillSwitch                              cleared back to 'null'
  PASS  TPipe_Pipeline_setKillSwitchJson                 malformed -> -5
  (same 4 checks for Manifold, Junction, Connector, MultiConnector,
   Splitter, PumpStation, DistributionGrid; 8 × 4 = 32 PASSes for
   round-trip pattern)
  PASS  TPipe_Pipeline_setKillSwitchJson(invalid)        rc=-2
  PASS  TPipe_Pipeline_getKillSwitchJson(invalid)        rc=-3 (NULL_ARGUMENT)
  PASS  TPipe_Pipeline_clearKillSwitch(invalid)          rc=-2
```

**Full suite:** 1629 PASS / 0 FAIL. Same pre-existing teardown
segfault at the end of cycle 34 (ContextBank CRUD) still occurs
but does not affect the cycle 51 result.

## ABI symbol count

Before cycle 51: 700 TPipe_* function symbols + 284 TPIPE_* defines.
After cycle 51:  724 TPipe_* function symbols (700 + 24 new) + 284
TPIPE_* defines (unchanged).
