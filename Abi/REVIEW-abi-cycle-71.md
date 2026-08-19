# Cycle 71 — PathObject internalAgent binding

## Goal

Expose PathObject's `internalAgent` field on the C ABI.
Both Pipe and Pipeline implement P2PInterface, so the C
side can bind either as the path's internal agent. When
set, the agent builder function is skipped at execution
time.

## New symbols (3)

| symbol | purpose |
|--------|---------|
| `TPipe_PumpStation_setPathInternalAgent` | bind a Pipe/Pipeline as the path's internal agent |
| `TPipe_PumpStation_clearPathInternalAgent` | unbind the internal agent |
| `TPipe_PumpStation_hasPathInternalAgent` | check if an internal agent is bound (1/0) |

## Source mods

### New bridge methods (Kotlin)

3 new methods in `NativeBridge.kt`.

`pumpStationSetPathInternalAgent` looks up the
PumpStation, finds the path by name, then resolves the
agent handle as either a PIPE or PIPELINE (tries both).
The resolved object is cast to `P2PInterface` and passed
to `path.setInternalAgent(...)`.

`pumpStationClearPathInternalAgent` uses reflection on
the private `internalAgent` field (PathObject doesn't
expose a public clear method).

`pumpStationHasPathInternalAgent` returns 1 if
`path.isInternalAgentSet` is true (the computed property
that checks `internalAgent != null`).

### New C entry points (Java @CEntryPoint)

3 new `@CEntryPoint` declarations in `TPipeBootstrap.java`.

### C header

`graalvm_abi.h` gained 3 new function declarations + a
doc comment block.

### C test

`test_tpipe_abi.c` gained
`test_pump_station_internal_agent_cycle71_lifecycle` covering:

- Path with no agent: hasPathInternalAgent = 0
- Bind a Pipe: hasPathInternalAgent = 1
- Clear: hasPathInternalAgent = 0
- Bind a Pipeline (different handle kind): hasPathInternalAgent = 1
- Bind an invalid handle: returns -2
- All operations on a non-existent path: return -5
- Invalid PumpStation handle: returns -2

## Test results

```
[pump station internal agent cycle 71]
  PASS  hasPathInternalAgent                                = 0 (no agent)
  PASS  setPathInternalAgent (pipe)                         rc=0
  PASS  hasPathInternalAgent                                = 1 (bound)
  PASS  clearPathInternalAgent                              rc=0
  PASS  hasPathInternalAgent                                = 0 (cleared)
  PASS  setPathInternalAgent (pipeline)                     rc=0
  PASS  hasPathInternalAgent                                = 1 (pipeline bound)
  PASS  setPathInternalAgent (invalid handle)               rc=-2
  PASS  setPathInternalAgent (nonexistent path)             rc=-5
  PASS  clearPathInternalAgent (nonexistent path)           rc=-5
  PASS  hasPathInternalAgent (nonexistent path)             rc=-5
  PASS  setPathInternalAgent (invalid PumpStation handle)   rc=-2
```

**Full suite:** 2062 PASS / 0 FAIL (up from 2040 in cycle 70
= +22 new assertions).

## Findings during implementation

1. **No public clear method on PathObject.** The class
   exposes `setInternalAgent(agent: P2PInterface)` but
   not a clear/reset. The bridge uses reflection on the
   private `internalAgent` field to set it to null, which
   is the same pattern used elsewhere in the bridge for
   private-field access.

2. **Pipe and Pipeline both implement P2PInterface.** The
   bridge's `resolveHandle(agentHandle, PIPE) ?:
   resolveHandle(agentHandle, PIPELINE)` pattern lets the
   C side pass either handle kind. The cast
   `agentEntry.target as? P2PInterface` succeeds for both.

3. **Resolution order matters.** The bridge tries PIPE
   first, then PIPELINE. Since each HandleKind is unique,
   this is unambiguous — the registry won't have the same
   handle registered as both kinds.

## Next step

Remaining work for 1:1 ABI coverage:

1. **globalAuthMechanism setter from C** — currently only
   clear; setting requires Kotlin lambda FFI which is a
   bigger architectural change.
2. **Other deep-dive findings** — continue auditing
   uncovered areas.

The C ABI now covers all the main public features of
PathObject (name, description, schema, dispatchHint,
riskLevel, runsInBackground, internalAgent binding) and
the main public features of PcpContext (full
get/setGlobalContextJson, per-list add/count/get/clear
for stdioOptions, tpipeOptions, httpOptions). The
remaining gaps are smaller, more obscure, or require FFI
for Kotlin lambdas (which is a bigger architectural
change).

## ABI symbol count

Before cycle 71: 821 TPipe_* function symbols.
After cycle 71:  824 TPipe_* function symbols (821 + 3 new
exports).
