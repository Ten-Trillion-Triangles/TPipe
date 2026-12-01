# Cycle 271: PumpStationInterruptSnapshot factory + per-field

## Goal
Add a standalone `PUMP_STATION_INTERRUPT_SNAPSHOT` HandleKind so the
C side can construct, inspect, and modify the per-turn interruption
state of a PumpStation harness. Previously this class was only
reachable through the PumpStation's internal `interruptService`
field via reflection.

## Exports added (12 total)
- **PUMP_STATION_INTERRUPT_SNAPSHOT** factory (no-arg) + release
- 1 int get/set pair: `turnIndex`
- 1 nullable string get/set pair: `selectedPathName` (returns "null" sentinel)
- 3 nullable JSON getters: `latestContent`, `lastPathResult`, `originalInput` (return "null" sentinel for null content)
- 1 JSON list get/set pair: `turnHistoryCopy` (List<ConverseData>)

## Test
`test_pump_station_interrupt_snapshot_cycle271_lifecycle` exercises
factory, all per-field setters, key getters, nullable content
"null" sentinel, and invalid handle rejection.

## Verification
- C source compiles cleanly.
- Pre-existing linker error unchanged.
- Pre-existing warnings unchanged.
