# Cycle 68 — PumpStation per-path add/remove/check/JSON

## Goal

Expose `PumpStation.addPath()`, `removePath()`, `getPath()`,
and the path count on the C ABI. Before this cycle the C
side could configure a PumpStation's settings but had no
way to add or remove paths — the only access was via the
JSON manifest. This is a real coverage gap because the C
side cannot build a usable PumpStation without paths.

## New symbols (5)

| symbol | purpose |
|--------|---------|
| `TPipe_PumpStation_addPathJson` | add a path from a JSON descriptor |
| `TPipe_PumpStation_removePath` | remove a path by name |
| `TPipe_PumpStation_hasPath` | check if a path exists (1/0) |
| `TPipe_PumpStation_getPathJson` | read a path's full config as JSON |
| `TPipe_PumpStation_getPathCount` | count registered paths |

## Source mods

### New bridge methods (Kotlin)

5 new methods in `NativeBridge.kt`. The `addPathJson`
method takes a JSON descriptor, parses a small fixed set of
fields, and calls `ps.addPath(path)`. The `getPathJson`
method reads the path back as JSON via a hand-rolled
encoder (PathObject is not @Serializable, so we use the
same parser/encoder pattern as LoreBook).

### New C entry points (Java @CEntryPoint)

5 new `@CEntryPoint` declarations in `TPipeBootstrap.java`.

### C header

`graalvm_abi.h` gained 5 new function declarations + a
doc comment block.

### C test

`test_tpipe_abi.c` gained `test_pump_station_paths_cycle68_lifecycle`
covering:

- Empty station: getPathCount = 0, hasPath = 0
- Add 2 paths via JSON
- hasPath = 1 after add
- getPathCount = 2
- getPathJson round-trip (verifies pathName +
  pathDescription in the JSON)
- Remove path: hasPath = 0, getPathCount = 1
- Negative: remove non-existent, getPathJson for
  non-existent
- Negative: invalid JSON, missing pathName
- Negative: invalid handle

## Test results

```
[pump station paths cycle 68]
  PASS  getPathCount (empty)                                = 0
  PASS  hasPath(alpha)                                      = 0 (not present)
  PASS  TPipe_PumpStation_addPathJson                       rc=0
  PASS  hasPath(alpha)                                      = 1 (added)
  PASS  getPathCount (after 2 adds)                         = 2
  PASS  getPathJson                                         alpha JSON round-trip
  PASS  TPipe_PumpStation_removePath                        rc=0
  PASS  hasPath(alpha)                                      after remove
  PASS  getPathCount                                        = 1 after remove
  PASS  removePath (nonexistent)                            rc=-5
  PASS  addPathJson (invalid JSON)                          rc=-5
  PASS  addPathJson (missing pathName)                      rc=-5
  PASS  addPathJson (invalid handle)                        rc=-2
```

**Full suite:** 1986 PASS / 0 FAIL (up from 1964 in cycle 67
= +22 new assertions).

## Findings during implementation

1. **PathObject is not @Serializable.** The first attempt
   at the bridge used
   `com.TTT.Util.deserialize<PathObject>(json)`, but
   PathObject lacks the `@Serializable` annotation and has
   many non-trivial fields (killSwitch, pcpSchema,
   internalAgent, etc.) that don't round-trip through
   kotlinx.serialization. The fix was to write a hand-rolled
   JSON parser/encoder pair (see `parsePathObjectJson` and
   `pathObjectToJson` in NativeBridge.kt) that handles a
   small fixed set of fields: pathName, pathDescription,
   pathSchema, dispatchHint, isRunsInBackground, and
   isInternalAgentSet.

2. **`isInternalAgent` is a derived property, not a
   direct field.** PathObject's `isInternalAgentSet` is
   computed from `internalAgent != null`, and `internalAgent`
   is a private field with no public setter. The bridge
   reads `isInternalAgentSet` for the JSON output but
   cannot set it (binding an internalAgent from JSON would
   require the agent's full P2PInterface graph, which the C
   side can't provide). The C side therefore can only mark
   "no internal agent" via this path; binding an internal
   agent stays a Kotlin-only feature.

3. **`isRunsInBackground` requires a public setter.** The
   property is a derived val, but the underlying private
   `_runsInBackground` field has a public setter
   `setRunsInBackground(value: Boolean)`. The bridge uses
   this setter.

4. **PumpStation path key normalization.** PumpStation's
   `pathKey()` function normalizes path names
   (case-insensitive), so `addPath` + `removePath` with
   different cases of the same name still work.

## Next step

Remaining work for 1:1 ABI coverage:

1. **PcpContext as a handle** — currently serialized as
   JSON; a handle-based version would let the C side
   access fields directly.
2. **Other deep-dive findings** — continue auditing
   uncovered areas.

## ABI symbol count

Before cycle 68: 795 TPipe_* function symbols.
After cycle 68:  800 TPipe_* function symbols (795 + 5 new
exports).
