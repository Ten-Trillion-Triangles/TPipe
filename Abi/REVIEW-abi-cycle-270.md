# Cycle 270: PathObject factory + per-field + cross-handle add/remove

## Goal
Add a standalone `PATH_OBJECT` HandleKind so the C side can fully
configure a `PathObject` before adding it to a `PumpStation`.
Previously, the only way to create a `PathObject` from the C ABI
was `pumpStationAddPathJson` (cycle ~125), which parses a small
subset of fields from a JSON string. Cycle 270 adds a direct factory
+ per-field accessors + cross-handle add/remove.

## Exports added (20 total)
- **PATH_OBJECT** factory (no-arg) + release
- 4 string get/set pairs: `pathName`, `pathDescription`, `pathSchema`, `dispatchHint`
- 1 ordinal get/set pair: `riskLevel` (PathRiskLevel enum)
- 1 int get/set pair: `maxConcurrentAgents`
- 2 bool get/set pairs: `runsInBackground` (via public setter `setRunsInBackground`), `suppressHistoryEmit` (via public setter `setSuppressHistoryEmit`)
- 2 bool read-only getters: `isInternalAgentSet`, `isExecutionFunctionSet`
- 1 cross-handle: `pathObject_addToPumpStation(path, ps)` — attaches the PathObject to a PumpStation's pathList
- 1 cross-handle: `pathObject_removeFromPumpStation(ps, name)` — removes a path by name (returns -5 if not found)

## Why the indirection
- `setRunsInBackground` / `setSuppressHistoryEmit` are public setters
  on `PathObject`; the underlying `_runsInBackground` /
  `_suppressHistoryEmit` fields are private. The setters use the
  public setters via `Method.invoke` to keep the property in sync.
- `addToPumpStation` calls `ps.addPath(path)` which adds to the
  PumpStation's `pathList` map.
- `removeFromPumpStation` calls `ps.removePath(name)` which returns
  the removed PathObject (or null if not found); the bridge returns
  -5 when removePath returns null.

## Test
`test_path_object_factory_cycle270_lifecycle` exercises factory,
all per-field setters/getters, cross-handle add/remove, the not-found
removal, and invalid handle rejection.

## Verification
- C source compiles cleanly.
- Pre-existing linker error unchanged.
- Pre-existing warnings unchanged.
