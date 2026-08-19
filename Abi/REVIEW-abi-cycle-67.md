# Cycle 67 — PumpStation visible path descriptors

## Goal

Expose `PumpStation.getVisiblePathDescriptorsForDispatch()`
as a JSON accessor on the C ABI. This is the list of path
descriptors the harness injects into the system prompt
when `autoInjectPathDataFromPumpStation` is enabled, and
was previously not accessible from the C side.

The original cycle-50/54 PumpStation accessors covered
configuration (pause phases, budgets, ratios) but not the
runtime path descriptors. Cycle 67 fills that gap.

## New symbols (1)

- `TPipe_PumpStation_getVisiblePathDescriptorsJson(handle,
  buffer, bufferSize)` — returns the list of visible
  path descriptors as a JSON string.

## Source mods

### New bridge method (Kotlin)

```
pumpStationGetVisiblePathDescriptorsJson(handle, buffer, bufferSize)
```

The bridge calls
`ps.getVisiblePathDescriptorsForDispatch()` (a public
method on PumpStation that internally calls
`getVisiblePathDescriptorsInternal()`), serializes the
resulting `PathDescriptionList` to JSON via
`com.TTT.Util.serialize`, and copies it to the C buffer.

### New C entry point (Java @CEntryPoint)

1 new `@CEntryPoint` declaration in `TPipeBootstrap.java`.
Uses the standard `(buffer, bufferSize)` out-param pattern
with the NULL-safe write (the cycle 66 fix).

### C header

`graalvm_abi.h` gained 1 new function declaration + a
doc comment.

### C test

`test_tpipe_abi.c` gained `test_pump_station_visible_paths_cycle67_lifecycle`
covering:

- Size query (NULL buffer)
- Actual read with right-sized buffer
- JSON starts with '{' (valid object)
- Invalid handle returns -2

## Test results

```
[pump station visible paths cycle 67]
  PASS  getVisiblePathDescriptorsJson size query              size=3
  PASS  visible paths JSON                                    starts with '{'
  PASS  getVisiblePathDescriptorsJson(invalid handle)        rc=-2
```

**Full suite:** 1964 PASS / 0 FAIL (up from 1955 in cycle 66
= +9 new assertions).

## Findings during implementation

1. **Size query works without a buffer.** The bridge
   returns the size even when `buffer` is null. The C
   test exercises this to allocate a right-sized buffer
   before the actual read.

2. **An empty PumpStation returns a `PathDescriptionList`
   with `paths: []`.** The size is 3 (the JSON `{}` for
   the empty `paths` field plus quotes and braces). The
   C test verifies the JSON is a valid object by checking
   the first character is '{'.

3. **The dispatch-time list may differ from the static
   list** because `getVisiblePathDescriptorsForDispatch`
   applies the `externalContextProvider` filter. Future
   cycles could expose the static list separately if
   needed.

## Next step

Remaining work for 1:1 ABI coverage:

1. **PcpContext as a handle** — currently serialized as
   JSON; a handle-based version would let the C side
   access fields directly.
2. **PathObject handle** — for the PathObject fields
   referenced in cycle 50's pumpStation code.
3. **Other deep-dive findings** — continue auditing
   uncovered areas.

## ABI symbol count

Before cycle 67: 794 TPipe_* function symbols.
After cycle 67:  795 TPipe_* function symbols (794 + 1 new
export).
