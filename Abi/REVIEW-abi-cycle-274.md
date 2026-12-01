# Cycle 274: Remove cycle 181 duplicate code section

## Goal
Remove the cycle 181 code section in NativeBridge.kt that contained
multiple duplicate function definitions. The cycle 181 commit
intended to add 5 new Manifold private field accessors, but instead
introduced duplicates of functions that were already in the file
from cycles 153, 156, 158, etc. (e.g. `manifoldGetAutoTruncateContext`,
`manifoldSetAutoTruncateContext`, `manifoldGetTruncationMethod`,
`manifoldSetTruncationMethod`, `manifoldGetManagerContextWindowOverride`,
`manifoldSetManagerContextWindowOverride`,
`manifoldGetManagerTokenBudgetHandle`).

## What was removed
The 143-line "Manifold additional private fields (Cycle 181)" section
spanning lines 3332-3474 in the current file. The original
implementations of these functions (added in earlier cycles) remain
in the file at their original locations and are the canonical versions.

## What was preserved
- The original `manifoldGetAutoTruncateContext` (line 1637, cycle 156)
- The original `manifoldSetAutoTruncateContext` (line 1650, cycle 156)
- The original `manifoldGetTruncationMethod` (line 4900, cycle 158)
- The original `manifoldSetTruncationMethod` (line 4889, cycle 158)
- The original `manifoldGetManagerContextWindowOverride` (line 1607, cycle 154)
- The original `manifoldSetManagerContextWindowOverride` (line 1620, cycle 154)
- The original `manifoldGetManagerTokenBudgetHandle` (line 1551, cycle 153)

## Impact on the build
- 23 conflicting overload errors were removed (216 → 193)
- The remaining 193 errors are from other cycles (179, 250, 260, 261, etc.)
  that also introduced duplicates

## Note
Cycle 181 was meant to add 5 new exports, but the actual exports
were already present from earlier cycles. The cycle 181 commit
message overstated the new exports. Removing the cycle 181
duplicate code does not reduce the actual ABI surface — all 5
intended exports remain in the file via the earlier cycle
implementations.
