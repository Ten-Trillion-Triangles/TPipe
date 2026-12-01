# Cycle 23 — Enum ordinals as #defines

## Scope

The C ABI exchanges enums as `int` ordinals. Until cycle 23, hosts
had to read the ordinal mapping from inline comments scattered
throughout `graalvm_abi.h`. Cycle 23 promotes the most-commonly-used
enum ordinals to a top-of-file `#define` block so hosts can use
symbolic names instead of magic numbers.

## What changed

- **No new symbols** — this is a documentation cycle. The exported
  `TPipe_*` symbol count is unchanged at 643/643 tests passing.
- **New `#define` block** at the top of `graalvm_abi.h` documenting
  the ordinals for the 13 most-commonly-referenced enums.

## Enums with #defines (13)

| Enum                                       | Ordinals exposed                                       |
|--------------------------------------------|--------------------------------------------------------|
| `Transport` (PCP)                          | 7 values: Auto, Stdio, Tpipe, Http, Python, Kotlin, JavaScript, Unknown |
| `TraceFormat`                              | 4: JSON, HTML, MARKDOWN, CONSOLE                       |
| `TraceDetailLevel`                         | 4: MINIMAL, NORMAL, VERBOSE, DEBUG                    |
| `StreamingExecutionMode`                  | 2: SEQUENTIAL, CONCURRENT                             |
| `P2PConcurrencyMode`                       | 2: SHARED, ISOLATED                                    |
| `PumpStationPausePhase`                   | 11: BeforeJudge, AfterJudge, ..., BeforeExit         |
| `StdioExecutionMode`                       | 4: ONE_SHOT, INTERACTIVE, CONNECT, BUFFER_REPLAY      |
| `ContextWindowSettings`                    | 3: DEFAULT, COMPACTION, TRUNCATION                    |
| `MultiPageBudgetStrategy` (in `TruncationSettings`) | 5: EQUAL_SPLIT, WEIGHTED_SPLIT, PRIORITY_FILL, DYNAMIC_FILL, DYNAMIC_SIZE_FILL |
| `PumpStationConcurrencyMode`              | 2: ASYNC, BLOCKING                                    |
| `PumpStationMemoryManagementMode`          | 3: COMPACTION, TRUNCATION, HYBRID                     |
| `PumpStationCompactionStrategy`            | 3: WHOLE, CHUNKED, HYBRID                             |
| `PumpStationJudgeRunMode`                 | 2: ALWAYS, FLAG_TRIGGERED                             |
| `PathExecutionShape`                      | 2: SINGLE_PATH, MULTI_PATH                            |
| `P2PError`                                 | 6: JSON, TRANSPORT, PROMPT, AUTH, VALIDATION, TIMEOUT |
| `P2PHostedListingKind`                     | 3: AGENT, GRID_NODE, GRID_REGISTRY                    |

## #define naming convention

- `TPIPE_<ENUM_NAME>_<VALUE>` (uppercase, underscores)
- For example: `TPIPE_TRANSPORT_HTTP`, `TPIPE_TRACE_FORMAT_JSON`,
  `TPIPE_PAUSE_PHASE_BEFORE_JUDGE`.

## Stability contract

These ordinals match the declaration order in the corresponding
Kotlin source files. **If a new ordinal is added in the middle of an
enum, the C ABI breaks.** Always append, never insert. The
auto-exporter (cycle 24) generates a `// AUTO-GENERATED` comment
block to make this contract enforceable by tooling.

## Source modifications

- `test/native/c/graalvm_abi.h` — added the `#define` block at the
  top of the file (between the callback kinds and the version
  section).

## Test results

643/643 PASS. No test changes — the existing C tests still work
with the raw integer ordinals. The new `#define`s are an additive
ergonomics improvement for hosts.

## Deferred to cycle 24

- **Per-function ordinal comments** — the existing `/* ordinals: 0=...`
  comments scattered through `graalvm_abi.h` are now redundant
  with the top-of-file `#define`s. Cycle 24 can either remove them
  or leave them as inline documentation. The auto-exporter in
  cycle 24 will rewrite this header in a single pass.
- **Per-enum ordinal verification** — the auto-exporter should
  parse each Kotlin `enum class` declaration and emit the matching
  `#define` block automatically. This guards against accidental
  declaration-order changes.
- **Kotlin-source reflection in tests** — the C tests should
  optionally also pull ordinals from a generated JSON file so the
  test asserts and the `#define` block stay in sync.
