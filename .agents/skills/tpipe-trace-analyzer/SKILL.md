---
name: tpipe-trace-analyzer
description: >-
  Parse, read, and examine the execution trajectory, token usage, and failure root
  causes of TPipe trace files across all container classes (Pipe/Pipeline, Connector,
  MultiConnector, Splitter, Manifold, Junction, DistributionGrid, PumpStation) and
  all trace file formats (HTML, JSON, Markdown, Console/Timeline/Flowchart text, and
  TPipe-TraceServer traces.jsonl / trace_index.json / events/*.jsonl). Use when the
  user asks to inspect, debug, summarize, compare, or trace a TPipe run from exported
  or server-stored trace files.
---

# TPipe Trace Analyzer

Use this skill to inspect TPipe execution traces without loading large HTML/JSON
files raw into context. Always start with the bundled zero-dependency Python parser
[parse_tpipe_trace.py](./scripts/parse_tpipe_trace.py) to extract structured summaries,
trajectories, failures, and targeted event payloads.

## Quick Workflow

1. **Locate the trace file(s)**
   - Explicit path provided by the user, or check:
     - Active project auto-export dir (`TPipeConfig.getTraceDir()`, filenames `trace-<id8>.{html,json,md,txt}`)
     - Repo root sample traces (`*.html`)
     - TraceServer persistence dir (`~/.TPipe-Debug/trace-server/{traces.jsonl,trace_index.json,events/*.jsonl}`)

2. **Get high-level summary & auto-detect format/container**
   ```bash
   python3 .agents/skills/tpipe-trace-analyzer/scripts/parse_tpipe_trace.py <path> --summary
   ```
   - For TraceServer stores (`traces.jsonl` / `trace_index.json`), list stored runs first, then target one run by ID:
     ```bash
     python3 .agents/skills/tpipe-trace-analyzer/scripts/parse_tpipe_trace.py <store-file> --list
     python3 .agents/skills/tpipe-trace-analyzer/scripts/parse_tpipe_trace.py <store-file> --trace-id <pipelineId> --summary
     ```

3. **Examine the execution trajectory**
   ```bash
   python3 .agents/skills/tpipe-trace-analyzer/scripts/parse_tpipe_trace.py <path> --trajectory
   ```
   - Automatically formats the trajectory by container semantics (turns for `PumpStation`, rounds/phases for `Junction`, manager loops/agents for `Manifold`, parallel branches for `Splitter`, local/peer/registry hops for `DistributionGrid`, pipe stages for `Pipeline`/`Connector`).

4. **Diagnose failures, retries, and guard trips**
   ```bash
   python3 .agents/skills/tpipe-trace-analyzer/scripts/parse_tpipe_trace.py <path> --failures
   ```
   - Captures `*_FAILURE`, `PIPE_RETRY`, `PIPE_TIMEOUT`, `KILLSWITCH_TRIPPED`, `MANIFOLD_LOOP_LIMIT_EXCEEDED`, `DISTRIBUTION_GRID_LOOP_GUARD`, `PUMP_STATION_LOOP_GUARD_TRIPPED`, `PUMP_STATION_CONTEXT_BLOWOUT_DETECTED`, `PUMP_STATION_COMPACTION_INFLATED`/`ROLLED_BACK`, `PUMP_STATION_INTERRUPT_OVERFLOW_DROPPED`, and `PUMP_STATION_HARNESS_WARNING`, along with preceding events for causal context.

5. **Inspect token usage and specific events/content**
   ```bash
   python3 .agents/skills/tpipe-trace-analyzer/scripts/parse_tpipe_trace.py <path> --tokens
   python3 .agents/skills/tpipe-trace-analyzer/scripts/parse_tpipe_trace.py <path> --events --filter-type "DISPATCH|PATH|FAILURE" --include-content
   python3 .agents/skills/tpipe-trace-analyzer/scripts/parse_tpipe_trace.py <path> --events --turn 2 --include-content
   ```
   - Pass `--json` to any mode for structured JSON output.

## Important Analysis Invariants

- **Never double-count `KILLSWITCH_CHECK` tokens**: `KILLSWITCH_CHECK` reports cumulative spend at check time, not incremental spend (matching `TraceVisualizer.buildContainerTokenCard`). The parser automatically excludes it from totals.
- **Retries count as failure signals**: `PIPE_RETRY` indicates at least one failed attempt even if the pipe later succeeded.
- **Account for `TraceDetailLevel` and `maxHistory` truncation**: `MINIMAL`/`NORMAL` omit `content` and `MINIMAL` omits `contextSnapshot` (see `Pipe.kt`), and `PipeTracer.maxTraceHistory` defaults to `1000` events per trace.
- **TraceServer `traces.jsonl` is append-only**: Later `put` or `delete` records for the same `(tenant, pipelineId)` supersede earlier ones. The parser replays log state accurately.
- **PumpStation HTML quirks**: `contentPreview` metadata may carry a `text=` prefix (stripped during rendering), events are grouped by `turnIndex`, and older HTML exports may render a literal `null` in the header when `buildContainerTokenCard()` returns `null`.

## Deep-Dive References

Load only when needed:
- File format detection rules, HTML DOM structures, and JSON/JSONL schemas: [formats-and-schemas.md](./references/formats-and-schemas.md)
- Container-specific trajectory anatomy, event families, and failure heuristics: [container-trajectories.md](./references/container-trajectories.md)
