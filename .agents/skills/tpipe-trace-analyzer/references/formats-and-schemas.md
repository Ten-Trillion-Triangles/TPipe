# TPipe Trace File Formats & Schemas

## Auto-Export Locations & Naming

- **Local container auto-export** (`TraceConfig.autoExport = true`):
  - Default directory: `TPipeConfig.getTraceDir()` (`<TPipeConfigDir>/debug/trace`)
  - Filename pattern: `trace-<containerId.take(8)>.<ext>` where `<ext>` is `html` (`TraceFormat.HTML`), `json` (`TraceFormat.JSON`), `md` (`TraceFormat.MARKDOWN`), or `txt` (`TraceFormat.CONSOLE`).
  - Coordinated by `TraceAutoExporter` (per-path `ReentrantLock`).
- **TPipe-TraceServer persistence** (`FileBackedTraceStore`):
  - Default directory: `~/.TPipe-Debug/trace-server/`
  - Files: `traces.jsonl` (append-only `put`/`delete` log), `trace_index.json` (snapshot written on `close()`), `events/<pipelineId>.jsonl` (v2 live-streamed events).

---

## 1. HTML Reports (`TraceVisualizer.generateHtmlReport`)

`TraceVisualizer` inspects `TraceEventType` prefixes and routes to one of **6 HTML layouts**:

### A. Standard Pipeline & Connector (`generateStandardHtmlReport`)
Also covers `Connector` and `MultiConnector` (and merged `TraceStreamMerger.bubbleMerge` traces).
- **Title**: `<title>TPipe Pipeline Flow Visualization</title>`
- **Flow graph**: `.mermaid` containing `graph TD` Mermaid flowchart.
- **Event table**: `<table id="trace-details-table">` with `<tr id="trace-event-N" class="trace-item" data-pipe="<nodeKey>">`:
  - **6-column (`generateDetailsTable`)**: `[Time (+Nms), Pipe, Event, Phase, Status, Metadata]`.
    - Inside `<td class="metadata">`: inline `<strong>key:</strong> value` pairs (plus `<strong>Error:</strong> ...`) and expandable `<details><summary>...</summary><pre>...</pre></details>` blocks for:
      - `Input Content`, `Output Content`, `Request Object`, `Generated Content`, `Full Prompt`, `Content Text`, `Page Key`, `Context Window`, `Mini Bank`, `reasoningContent`.
  - **Legacy 4-column (`generateBasicDetailsTable`)**: `[Time (+Nms), Pipe, Event, Status]`.

### B. Splitter (`generateSplitterHtmlReport`)
- **Title**: `<title>TPipe Splitter Execution Flow</title>`
- **Header token pill**: `<span class="trace-token-card">` (with `.trace-token-input`, `.trace-token-output`, `.trace-token-sum`, `.trace-token-events`). Note: may render literal `null` in older exports if no event has token metadata.
- **Flow graph & table**: `.mermaid` + `<table id="trace-details-table">` (same row schema as Standard Pipeline, interleaving `SPLITTER_*` events with child pipeline `PIPE_*` events when `mergeSplitterTraces = true`).

### C. Manifold (`generateManifoldHtmlReport`)
- **Title**: `<title>TPipe Manifold Execution Flow</title>`
- **Summary**: `.summary-grid > .summary-card` (`h3`, `.value`, `.subtext`).
- **Orchestration timeline**: `.event-feed > article.trace-item.event-card.<severity>` (`data-pipe="<nodeName>"`):
  - `.event-header`: `.event-time` (`+Nms`), `.event-type-badge.<severity>`, `.phase-pill`, `.node-tag` (`Node: ...`).
  - `.event-body`: `.metadata-grid > .metadata-item` (`<strong>key</strong><span>value</span>`), `details.event-details` (nested `<details>` + `.context-chip`), `.error-block`.
  - Optional SafePrune hover popover (`data-safe-prune="true|dry-run"`): `.safe-prune-popup` `<dt>/<dd>` pairs.
- **Agent Interactions table**: `<table>` with `tr.trace-item.agent-row` (`Agent`, `Dispatches`, `Responses`, `Success Rate`).

### D. Junction (`generateJunctionHtmlReport`)
- **Title**: `<title>TPipe Junction Execution Analysis</title>`
- **Summary & State**: `.summary-grid`, `.state-ribbon > .state-grid > .state-card`.
- **Orchestration timeline**: `.event-feed > article.trace-item.event-card` (uses `.event-badge` or `.event-type-badge`).
- **Participant Interactions table**: `<table>` with `tr.trace-item.agent-row` (`Participant`, `Dispatches`, `Responses`, `Latest Dispatch`, `Latest Response`, `Success Rate`).

### E. DistributionGrid (`generateDistributionGridHtmlReport`)
- **Title**: `<title>TPipe DistributionGrid Execution Analysis</title>`
- **Summary & State**: `.summary-grid`, `.state-ribbon > .state-grid > .state-card`.
- **Orchestration timeline**: `.event-feed > article.trace-item.event-card` (uses `.event-badge`).
- **Activity table**: `<table>` summarizing `Bootstrap Catalog Pulls`, `Registry Discovery & Membership`, `Public Listing Lifecycle`, and `Memory / Policy / Durability`.

### F. PumpStation (`generatePumpStationHtmlReport`)
- **Container**: `<div class="ps-container">`
- **Header**: `.ps-header` with `.ps-status` (`COMPLETED|FAILED|SUSPENDED|RUNNING`), `.ps-run-id`, `.ps-duration` (`⏱ Nms`), and `.trace-token-card`.
- **State ribbon**: `.ps-ribbon > .ps-ribbon-card` (`Turn`, `Goal`, `Memory`, `Paths`, `Errors`, `Goal Evals`).
- **Memory sparkline**: `.ps-sparkline rect > title` (`Turn N: X%`).
- **Path inventory**: `.ps-paths-section` with `.ps-path-card` (`.ps-path-name`, `.ps-badge`, `.ps-call-count`, `.ps-path-hidden`) and `.ps-reserve-list`.
- **Turn timeline**: `.ps-turns-section > details.ps-turn-card`:
  - `summary`: `.ps-turn-num` (`Turn N`) and `.ps-turn-phases > .ps-phase-pill` (plus `.ps-safe-prune-popup`).
  - Body: `.ps-turn-facts > .ps-fact`, `.ps-token-summary`, `.ps-bg-strip > .ps-bg-pill`, `.ps-nested-p2p > ol > li.ps-nested-p2p-item`, and `.ps-details-table > .ps-detail-row`:
    - `.ps-detail-label` + `.ps-detail-type` (`(PUMP_STATION_...)`)
    - `.ps-result-line > .ps-result-text` (Note: upstream `contentPreview` has `text=` stripped)
    - `.ps-detail-meta > .ps-meta-row` (`.ps-meta-key`, `.ps-meta-val`; envelope maps expand as `envelopeKey.subKey`)
    - `details.ps-event-extras` (`.ps-token-chip-in`, `.ps-token-chip-out`, `.ps-token-chip-total`, `<pre>`, nested reasoning `<details>`, `.ps-binary-note`).
- **Outcome panel**: `.ps-outcome > .ps-outcome-grid` (`Status`, `Last turn`, `Total events`, `Exit reason`, `Error type`, `Last error`, `Last successful path`).

---

## 2. JSON Trace (`TraceFormat.JSON`)

Serialized `List<TraceEvent>`:
```json
[
  {
    "id": "trace-event-1",
    "timestamp": 1733000000000,
    "pipeId": "pipe-001",
    "pipeName": "BedrockPipe-Claude",
    "eventType": "API_CALL_SUCCESS",
    "phase": "EXECUTION",
    "content": { "text": "...", "modelReasoning": "..." },
    "contextSnapshot": { ... },
    "metadata": { "inputTokens": 120, "outputTokens": 45 }
  }
]
```
Note: `error: Throwable?` is `@Transient` in `TraceEvent` and is not serialized directly; error details appear in `metadata["error"]`, `metadata["errorType"]`, `metadata["errorMessage"]`, or `metadata["stackTrace"]` depending on `TraceDetailLevel`.

---

## 3. Markdown, Console, Timeline, and Flowchart Text

- **Markdown (`TraceFormat.MARKDOWN`)**: Heading `# TPipe [Container] Trace Report` followed by a 5-column table:
  `| Timestamp | Node | Event | Phase | Status |`
- **Console (`TraceFormat.CONSOLE`)**: Heading `=== TPipe [Container] Trace ===` followed by lines:
  `[SUCCESS|FAILURE|INFO] <nodeLabel> - <EVENT_TYPE> (<PHASE>)`
  with optional indented `  Error: <msg>` and `  Metadata: <Kotlin Map.toString()>`.
- **Timeline (`TraceVisualizer.generateTimeline`)**: Heading `=== [Container] Timeline ===` followed by:
  `[<elapsed>ms] <nodeLabel>: <EVENT_TYPE> (<PHASE>)`
  with optional indented `    ERROR: <msg>`.
- **Flowchart (`TraceVisualizer.generateFlowChart`)**: Heading `=== [Container] Flow ===` or `=== Pipeline Flow Chart ===` with emoji-prefixed step lines.

---

## 4. TPipe-TraceServer Persistence Files (`FileBackedTraceStore`)

- **`traces.jsonl`**: Append-only JSONL of `Record`:
  `{"type":"put"|"delete","tenant":"default","insertedAt":1733000000000,"pipelineId":"...","payload":{"pipelineId":"...","htmlContent":"...","name":"...","status":"...","tags":{},"kind":"pumpstation"}}`
  Replay in order per `(tenant, pipelineId)`: later `put` overwrites earlier `put`; `delete` removes it.
- **`trace_index.json`**: `{"entries":[{"tenant":"default","id":"...","insertedAt":...,"payload":{...}}]}`.
- **`events/<pipelineId>.jsonl`**: Live-streamed `EventRecord` lines:
  `{"pipelineId":"...","tenant":"default","eventId":"...","ts":1733000000000,"type":"...","payload":{...}}`.
