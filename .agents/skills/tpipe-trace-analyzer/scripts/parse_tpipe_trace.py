#!/usr/bin/env python3
"""Zero-dependency TPipe trace parser and trajectory analyzer.

Supports all TPipe container classes (Pipe/Pipeline, Connector, MultiConnector,
Splitter, Manifold, Junction, DistributionGrid, PumpStation) and all trace file
formats (HTML, JSON, Markdown, Console, Timeline, Flowchart, and TPipe-TraceServer
traces.jsonl / trace_index.json / events/*.jsonl).
"""

from __future__ import annotations

import argparse
import dataclasses
import html
import json
import re
import sys
from collections import Counter
from dataclasses import dataclass, field
from html.parser import HTMLParser
from pathlib import Path
from typing import Any


VOID_ELEMENTS = frozenset({
    "area", "base", "br", "col", "embed", "hr", "img", "input",
    "link", "meta", "param", "source", "track", "wbr",
})

FAILURE_TYPE_TOKENS = (
    "FAILURE",
    "RETRY",
    "TIMEOUT",
    "TRIPPED",
    "BLOWOUT",
    "LOOP_LIMIT",
    "LOOP_GUARD",
    "INVALID",
    "INFLATED",
    "ROLLED_BACK",
    "OVERFLOW_DROPPED",
    "HARNESS_WARNING",
)


# ---------------------------------------------------------------------------
# Lightweight DOM Tree
# ---------------------------------------------------------------------------

@dataclass
class DomNode:
    tag: str
    attrs: dict[str, str] = field(default_factory=dict)
    children: list["DomNode | str"] = field(default_factory=list)

    def classes(self) -> set[str]:
        raw = self.attrs.get("class", "")
        return {c for c in raw.split() if c}

    def has_class(self, name: str) -> bool:
        return name in self.classes()

    def text(self, preserve_whitespace: bool = False) -> str:
        parts: list[str] = []
        for ch in self.children:
            if isinstance(ch, str):
                parts.append(ch)
            else:
                if ch.tag in ("script", "style"):
                    continue
                if ch.tag == "br":
                    parts.append("\n")
                else:
                    parts.append(ch.text(preserve_whitespace or ch.tag in ("pre", "code")))
        joined = "".join(parts)
        if preserve_whitespace or self.tag in ("pre", "code"):
            return joined.strip("\n")
        return re.sub(r"\s+", " ", joined).strip()

    def iter_elements(self) -> list["DomNode"]:
        out: list[DomNode] = []
        for ch in self.children:
            if isinstance(ch, DomNode):
                out.append(ch)
                out.extend(ch.iter_elements())
        return out

    def find_all(
        self,
        tag: str | None = None,
        class_name: str | None = None,
        elem_id: str | None = None,
    ) -> list["DomNode"]:
        matches: list[DomNode] = []
        for el in self.iter_elements():
            if tag and el.tag != tag:
                continue
            if class_name and not el.has_class(class_name):
                continue
            if elem_id and el.attrs.get("id") != elem_id:
                continue
            matches.append(el)
        return matches

    def find_first(
        self,
        tag: str | None = None,
        class_name: str | None = None,
        elem_id: str | None = None,
    ) -> "DomNode | None":
        res = self.find_all(tag=tag, class_name=class_name, elem_id=elem_id)
        return res[0] if res else None


class _TreeBuilder(HTMLParser):
    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.root = DomNode("document")
        self.stack: list[DomNode] = [self.root]
        self._skip_depth = 0

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        t = tag.lower()
        if self._skip_depth > 0:
            if t in ("script", "style"):
                self._skip_depth += 1
            return
        if t in ("script", "style"):
            self._skip_depth = 1
            return
        attr_map = {k.lower(): (v if v is not None else "") for k, v in attrs}
        node = DomNode(tag=t, attrs=attr_map)
        self.stack[-1].children.append(node)
        if t not in VOID_ELEMENTS:
            self.stack.append(node)

    def handle_startendtag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        t = tag.lower()
        if self._skip_depth > 0 or t in ("script", "style"):
            return
        attr_map = {k.lower(): (v if v is not None else "") for k, v in attrs}
        self.stack[-1].children.append(DomNode(tag=t, attrs=attr_map))

    def handle_endtag(self, tag: str) -> None:
        t = tag.lower()
        if self._skip_depth > 0:
            if t in ("script", "style"):
                self._skip_depth -= 1
            return
        for idx in range(len(self.stack) - 1, 0, -1):
            if self.stack[idx].tag == t:
                del self.stack[idx:]
                break

    def handle_data(self, data: str) -> None:
        if self._skip_depth > 0:
            return
        if data:
            self.stack[-1].children.append(data)


def parse_html_dom(raw_html: str) -> DomNode:
    builder = _TreeBuilder()
    builder.feed(raw_html)
    builder.close()
    return builder.root


# ---------------------------------------------------------------------------
# Normalized Data Model
# ---------------------------------------------------------------------------

@dataclass
class NormalizedEvent:
    index: int
    id: str = ""
    elapsed_ms: int | None = None
    timestamp: int | None = None
    turn_index: int | None = None
    pipe_id: str = ""
    node: str = ""
    event_type: str = ""
    phase: str = ""
    status: str = "INFO"
    metadata: dict[str, Any] = field(default_factory=dict)
    sections: dict[str, str] = field(default_factory=dict)
    content: str | None = None
    reasoning: str | None = None
    context_snapshot: str | None = None
    error: str | None = None
    safe_prune: dict[str, Any] | None = None
    tokens: dict[str, int] = field(default_factory=dict)


@dataclass
class ParsedTrace:
    source_path: str
    file_format: str
    container_type: str
    title: str = ""
    run_id: str = ""
    status: str = "UNKNOWN"
    duration_ms: int | None = None
    token_card: dict[str, Any] | None = None
    summary_cards: list[dict[str, str]] = field(default_factory=list)
    state_cards: list[dict[str, str]] = field(default_factory=list)
    mermaid_edges: list[str] = field(default_factory=list)
    interaction_rows: list[dict[str, str]] = field(default_factory=list)
    pump_station_meta: dict[str, Any] = field(default_factory=dict)
    server_meta: dict[str, Any] = field(default_factory=dict)
    events: list[NormalizedEvent] = field(default_factory=list)
    notes: list[str] = field(default_factory=list)


# ---------------------------------------------------------------------------
# Format Detection
# ---------------------------------------------------------------------------

def detect_format(raw: str, path: Path) -> str:
    stripped = raw.lstrip()
    if not stripped:
        return "empty"

    # JSON array or object
    if stripped.startswith("[") or stripped.startswith("{"):
        try:
            parsed = json.loads(stripped)
            if isinstance(parsed, list):
                return "json_trace"
            if isinstance(parsed, dict) and isinstance(parsed.get("entries"), list):
                return "trace_index_json"
        except json.JSONDecodeError:
            pass

        # Check JSONL formats
        lines = [ln.strip() for ln in raw.splitlines() if ln.strip()]
        if lines:
            try:
                first = json.loads(lines[0])
                if isinstance(first, dict):
                    if first.get("type") in ("put", "delete") and "pipelineId" in first:
                        return "traces_jsonl"
                    if "eventId" in first and "ts" in first and "pipelineId" in first:
                        return "server_events_jsonl"
                    if "eventType" in first:
                        return "json_trace"
            except json.JSONDecodeError:
                pass

    lower_head = stripped[:2000].lower()
    if (
        "<!doctype html" in lower_head
        or "<html" in lower_head
        or 'id="trace-details-table"' in raw
        or 'class="ps-container"' in raw
        or 'class="event-feed"' in raw
    ):
        return "html_trace"

    if re.search(r"^#\s+TPipe\b", stripped, re.MULTILINE) and "| Timestamp |" in raw:
        return "markdown_trace"

    if re.search(r"^===\s+TPipe\b.*Trace\s*===", stripped, re.MULTILINE) or re.search(
        r"^\[(SUCCESS|FAILURE|INFO)\]\s+.+?\s+-\s+[A-Z0-9_]+", stripped, re.MULTILINE
    ):
        return "console_trace"

    if re.search(r"^===\s+.*\bTimeline\s*===", stripped, re.MULTILINE) or re.search(
        r"^\[\d+ms\]\s+.+?:\s+[A-Z0-9_]+", stripped, re.MULTILINE
    ):
        return "timeline_trace"

    if re.search(r"^===\s+.*(Flow|Flow Chart)\s*===", stripped, re.MULTILINE):
        return "flowchart_trace"

    if path.suffix.lower() in (".html", ".htm"):
        return "html_trace"
    if path.suffix.lower() == ".json":
        return "json_trace"
    if path.suffix.lower() == ".md":
        return "markdown_trace"

    return "unknown"


# ---------------------------------------------------------------------------
# Helpers
# ---------------------------------------------------------------------------

def _parse_int(val: Any) -> int | None:
    if isinstance(val, bool) or val is None:
        return None
    if isinstance(val, int):
        return val
    if isinstance(val, float):
        return int(val)
    s = str(val).replace(",", "").strip()
    m = re.search(r"-?\d+", s)
    return int(m.group(0)) if m else None


def _parse_elapsed_ms(text: str) -> int | None:
    m = re.search(r"\+?(\d+)\s*ms", text)
    return int(m.group(1)) if m else None


def _normalize_event_type_from_badge(text: str) -> str:
    cleaned = re.sub(r"^[^A-Za-z0-9]+", "", text).strip()
    return re.sub(r"\s+", "_", cleaned).upper()


def _infer_status(event_type: str, raw_status: str = "", error: str | None = None) -> str:
    upper = (raw_status or "").upper()
    if "FAIL" in upper or "ERROR" in upper:
        return "FAILURE"
    if "SUCCESS" in upper or "PASS" in upper:
        return "SUCCESS"
    if "WARN" in upper:
        return "WARNING"
    if error:
        return "FAILURE"
    et = event_type.upper()
    if any(tok in et for tok in FAILURE_TYPE_TOKENS):
        return "FAILURE"
    if "SUCCESS" in et or et.endswith("_COMPLETED") or et == "PUMP_STATION_POST_GOAL_COMPLETED":
        return "SUCCESS"
    return "INFO"


def _extract_tokens_from_meta(meta: dict[str, Any], event_type: str) -> dict[str, int]:
    if event_type.upper() == "KILLSWITCH_CHECK":
        return {}
    tokens: dict[str, int] = {}
    for src_key, dst_key in (
        ("inputTokens", "input"),
        ("outputTokens", "output"),
        ("totalTokens", "total"),
        ("responseTokens", "output"),
        ("tokenCount", "total"),
    ):
        if src_key in meta:
            parsed = _parse_int(meta[src_key])
            if parsed is not None and dst_key not in tokens:
                tokens[dst_key] = parsed
    if "total" not in tokens and ("input" in tokens or "output" in tokens):
        tokens["total"] = tokens.get("input", 0) + tokens.get("output", 0)
    return tokens


def _classify_container_from_events(events: list[NormalizedEvent], fallback: str = "pipeline") -> str:
    types = [e.event_type.upper() for e in events]
    if any(t.startswith("PUMP_STATION_") for t in types):
        return "pump_station"
    if any(t.startswith("DISTRIBUTION_GRID_") for t in types):
        return "distribution_grid"
    if any(t.startswith("JUNCTION_") for t in types):
        return "junction"
    if any(t.startswith("SPLITTER_") for t in types):
        return "splitter"
    if any(t.startswith("MANIFOLD_") for t in types):
        return "manifold"
    return fallback


def _parse_mermaid_edges(mermaid_text: str) -> list[str]:
    labels: dict[str, str] = {}
    edges: list[str] = []
    for raw_line in mermaid_text.splitlines():
        line = raw_line.strip()
        if not line or line.startswith(("graph ", "classDef ", "click ")):
            continue
        # Node declaration: node-123["Label"] or node-123{{"Label"}}
        m_decl = re.match(r'^([A-Za-z0-9_-]+)(?:\{\{"|\["|\(")(.+?)(?:"\}\}|"\]|"\))$', line)
        if m_decl:
            nid, lbl = m_decl.group(1), m_decl.group(2).replace("<br/>", " / ").replace("<br>", " / ")
            labels[nid] = lbl
            continue
        # Edge: A --> B or A -->|label| B
        m_edge = re.match(r'^([A-Za-z0-9_-]+)\s*--[->]+(?:\|([^|]+)\|)?\s*([A-Za-z0-9_-]+)$', line)
        if m_edge:
            src, edge_lbl, dst = m_edge.group(1), m_edge.group(2), m_edge.group(3)
            src_name = labels.get(src, src)
            dst_name = labels.get(dst, dst)
            if edge_lbl:
                edges.append(f"{src_name} --[{edge_lbl.strip()}]--> {dst_name}")
            else:
                edges.append(f"{src_name} --> {dst_name}")
    return edges


def _extract_token_card(dom: DomNode) -> dict[str, Any] | None:
    card = dom.find_first(class_name="trace-token-card")
    if not card:
        return None
    result: dict[str, Any] = {}
    in_el = card.find_first(class_name="trace-token-input")
    out_el = card.find_first(class_name="trace-token-output")
    sum_el = card.find_first(class_name="trace-token-sum")
    ev_el = card.find_first(class_name="trace-token-events")
    if in_el:
        result["input"] = _parse_int(in_el.text())
    if out_el:
        result["output"] = _parse_int(out_el.text())
    if sum_el:
        result["total"] = _parse_int(sum_el.text())
    if ev_el:
        result["events_summary"] = ev_el.text().replace("Events w/ tokens:", "").strip()
    return result or None


# ---------------------------------------------------------------------------
# HTML Parsers (6 Container Layouts)
# ---------------------------------------------------------------------------

def _parse_details_sections(container: DomNode) -> tuple[dict[str, str], str | None, str | None]:
    """Extract <details><summary>...</summary><pre>...</pre></details> blocks."""
    sections: dict[str, str] = {}
    reasoning: str | None = None
    primary_content: str | None = None
    for det in container.find_all(tag="details"):
        summ = det.find_first(tag="summary")
        pre = det.find_first(tag="pre")
        if not summ or not pre:
            continue
        label = summ.text()
        body = pre.text(preserve_whitespace=True)
        # Strip leading emoji/icon & trailing char-count hint if present
        clean_label = re.sub(r"^[^\w]+", "", label).strip()
        sections[clean_label] = body
        lower_lbl = clean_label.lower()
        if "reasoning" in lower_lbl:
            reasoning = body
        elif primary_content is None and any(k in lower_lbl for k in ("output", "input", "generated", "content", "view content")):
            primary_content = body
    return sections, primary_content, reasoning


def _parse_standard_or_splitter_html(dom: DomNode, source_path: str, container_type: str) -> ParsedTrace:
    title = (dom.find_first(tag="h1") or dom.find_first(tag="title"))
    title_text = title.text() if title else ""
    table = dom.find_first(tag="table", elem_id="trace-details-table")
    rows = table.find_all(tag="tr") if table else dom.find_all(tag="tr", class_name="trace-item")

    events: list[NormalizedEvent] = []
    for tr in rows:
        tds = [ch for ch in tr.children if isinstance(ch, DomNode) and ch.tag == "td"]
        if not tds:
            continue
        ev_id = tr.attrs.get("id", f"row-{len(events)}")
        data_pipe = tr.attrs.get("data-pipe", "")
        elapsed = _parse_elapsed_ms(tds[0].text())

        if len(tds) >= 6:
            pipe_name = tds[1].text()
            event_type = tds[2].text()
            phase = tds[3].text()
            raw_status = tds[4].text()
            meta_td = tds[5]
        elif len(tds) == 4:
            # Legacy generateBasicDetailsTable
            pipe_name = tds[1].text()
            event_type = tds[2].text()
            phase = ""
            raw_status = tds[3].text()
            meta_td = None
        else:
            continue

        metadata: dict[str, Any] = {}
        sections: dict[str, str] = {}
        content: str | None = None
        reasoning: str | None = None
        error: str | None = None

        if meta_td is not None:
            sections, content, reasoning = _parse_details_sections(meta_td)
            # Extract inline <strong>key:</strong> value outside <details>
            inline_parts: list[str] = []
            for ch in meta_td.children:
                if isinstance(ch, str):
                    inline_parts.append(ch)
                elif isinstance(ch, DomNode) and ch.tag != "details":
                    if ch.tag == "br":
                        inline_parts.append("\n")
                    elif ch.tag == "strong":
                        inline_parts.append(f"<<KEY>>{ch.text()}<<VAL>>")
                    else:
                        inline_parts.append(ch.text())
            inline_blob = "".join(inline_parts)
            for seg in inline_blob.split("<<KEY>>"):
                if "<<VAL>>" not in seg:
                    continue
                k_raw, v_raw = seg.split("<<VAL>>", 1)
                k = k_raw.rstrip(":").strip()
                v = re.sub(r"\s+", " ", v_raw).strip()
                if not k:
                    continue
                if k.lower() == "error":
                    error = v
                else:
                    metadata[k] = v

        status = _infer_status(event_type, raw_status, error)
        tokens = _extract_tokens_from_meta(metadata, event_type)
        events.append(NormalizedEvent(
            index=len(events),
            id=ev_id,
            elapsed_ms=elapsed,
            pipe_id=data_pipe,
            node=pipe_name or data_pipe,
            event_type=event_type,
            phase=phase,
            status=status,
            metadata=metadata,
            sections=sections,
            content=content,
            reasoning=reasoning,
            error=error,
            tokens=tokens,
        ))

    container_type = _classify_container_from_events(events, fallback=container_type)
    mermaid_el = dom.find_first(class_name="mermaid")
    mermaid_edges = _parse_mermaid_edges(mermaid_el.text(preserve_whitespace=True)) if mermaid_el else []
    token_card = _extract_token_card(dom)

    overall_status = "FAILURE" if any(e.status == "FAILURE" for e in events) else ("SUCCESS" if events else "UNKNOWN")
    duration = max((e.elapsed_ms for e in events if e.elapsed_ms is not None), default=None)

    return ParsedTrace(
        source_path=source_path,
        file_format="html_trace",
        container_type=container_type,
        title=title_text,
        status=overall_status,
        duration_ms=duration,
        token_card=token_card,
        mermaid_edges=mermaid_edges,
        events=events,
    )


def _parse_event_feed_html(dom: DomNode, source_path: str, container_type: str) -> ParsedTrace:
    """Parse Manifold, Junction, and DistributionGrid HTML reports."""
    title_el = dom.find_first(tag="h1") or dom.find_first(tag="title")
    title_text = title_el.text() if title_el else ""

    summary_cards: list[dict[str, str]] = []
    for card in dom.find_all(class_name="summary-card"):
        h3 = card.find_first(tag="h3")
        val = card.find_first(class_name="value")
        sub = card.find_first(class_name="subtext")
        summary_cards.append({
            "title": h3.text() if h3 else "",
            "value": val.text() if val else "",
            "subtext": sub.text() if sub else "",
        })

    state_cards: list[dict[str, str]] = []
    for card in dom.find_all(class_name="state-card"):
        h3 = card.find_first(tag="h3")
        val = card.find_first(class_name="value")
        sub = card.find_first(class_name="subtext")
        state_cards.append({
            "title": h3.text() if h3 else "",
            "value": val.text() if val else "",
            "subtext": sub.text() if sub else "",
        })

    feed = dom.find_first(class_name="event-feed")
    cards = feed.find_all(tag="article", class_name="event-card") if feed else dom.find_all(tag="article", class_name="event-card")

    events: list[NormalizedEvent] = []
    for art in cards:
        ev_id = art.attrs.get("id", f"event-{len(events)}")
        data_pipe = art.attrs.get("data-pipe", "")
        time_el = art.find_first(class_name="event-time")
        elapsed = _parse_elapsed_ms(time_el.text()) if time_el else None

        badge_el = art.find_first(class_name="event-badge") or art.find_first(class_name="event-type-badge")
        event_type = _normalize_event_type_from_badge(badge_el.text()) if badge_el else ""
        badge_classes = badge_el.classes() if badge_el else set()
        raw_status = next((c for c in ("failure", "success", "warning", "info") if c in badge_classes or c in art.classes()), "info")

        phase_el = art.find_first(class_name="phase-pill")
        phase = phase_el.text().upper().replace(" ", "_") if phase_el else ""

        node_el = art.find_first(class_name="node-tag")
        node = node_el.text().removeprefix("Node:").strip() if node_el else data_pipe

        metadata: dict[str, Any] = {}
        for item in art.find_all(class_name="metadata-item"):
            k_el = item.find_first(tag="strong")
            v_el = item.find_first(tag="span")
            if k_el and v_el:
                metadata[k_el.text()] = v_el.text()

        sections, content, reasoning = _parse_details_sections(art)
        ctx_el = art.find_first(class_name="context-chip")
        ctx_snap = ctx_el.text().removeprefix("Context:").strip() if ctx_el else None

        err_el = art.find_first(class_name="error-block")
        error = err_el.text() if err_el else None

        safe_prune: dict[str, Any] | None = None
        sp_el = art.find_first(class_name="safe-prune-popup")
        if sp_el:
            dts = [d.text() for d in sp_el.find_all(tag="dt")]
            dds = [d.text() for d in sp_el.find_all(tag="dd")]
            safe_prune = dict(zip(dts, dds))
            if art.attrs.get("data-safe-prune") == "dry-run":
                safe_prune["mode"] = "dry-run"

        status = _infer_status(event_type, raw_status, error)
        tokens = _extract_tokens_from_meta(metadata, event_type)
        events.append(NormalizedEvent(
            index=len(events),
            id=ev_id,
            elapsed_ms=elapsed,
            pipe_id=data_pipe,
            node=node,
            event_type=event_type,
            phase=phase,
            status=status,
            metadata=metadata,
            sections=sections,
            content=content,
            reasoning=reasoning,
            context_snapshot=ctx_snap,
            error=error,
            safe_prune=safe_prune,
            tokens=tokens,
        ))

    # Extract interaction/activity summary tables (outside event-feed)
    interaction_rows: list[dict[str, str]] = []
    for tbl in dom.find_all(tag="table"):
        if tbl.attrs.get("id") == "trace-details-table":
            continue
        trs = tbl.find_all(tag="tr")
        if not trs:
            continue
        headers = [th.text() for th in trs[0].find_all(tag="th")]
        if not headers:
            continue
        for tr in trs[1:]:
            cells = [td.text() for td in tr.find_all(tag="td")]
            if cells and len(cells) == len(headers):
                interaction_rows.append(dict(zip(headers, cells)))

    container_type = _classify_container_from_events(events, fallback=container_type)
    mermaid_el = dom.find_first(class_name="mermaid")
    mermaid_edges = _parse_mermaid_edges(mermaid_el.text(preserve_whitespace=True)) if mermaid_el else []
    token_card = _extract_token_card(dom)

    overall_status = "FAILURE" if any(e.status == "FAILURE" for e in events) else ("SUCCESS" if events else "UNKNOWN")
    duration = max((e.elapsed_ms for e in events if e.elapsed_ms is not None), default=None)

    return ParsedTrace(
        source_path=source_path,
        file_format="html_trace",
        container_type=container_type,
        title=title_text,
        status=overall_status,
        duration_ms=duration,
        token_card=token_card,
        summary_cards=summary_cards,
        state_cards=state_cards,
        mermaid_edges=mermaid_edges,
        interaction_rows=interaction_rows,
        events=events,
    )


def _parse_pump_station_html(dom: DomNode, source_path: str) -> ParsedTrace:
    title_el = dom.find_first(tag="title") or dom.find_first(class_name="ps-title")
    title_text = title_el.text() if title_el else "PumpStation Trace"

    status_el = dom.find_first(class_name="ps-status")
    run_id_el = dom.find_first(class_name="ps-run-id")
    dur_el = dom.find_first(class_name="ps-duration")

    overall_status = status_el.text().upper() if status_el else "UNKNOWN"
    run_id = run_id_el.text() if run_id_el else ""
    duration_ms = _parse_elapsed_ms(dur_el.text()) if dur_el else None
    token_card = _extract_token_card(dom)

    # Ribbon KPIs
    state_cards: list[dict[str, str]] = []
    for card in dom.find_all(class_name="ps-ribbon-card"):
        h3 = card.find_first(tag="h3")
        heading = h3.text() if h3 else ""
        full_txt = card.text()
        val_txt = full_txt[len(heading):].strip() if heading and full_txt.startswith(heading) else full_txt
        state_cards.append({"title": heading, "value": val_txt, "subtext": ""})

    # Sparkline memory pressure
    sparkline: dict[int, str] = {}
    spark_el = dom.find_first(class_name="ps-sparkline")
    if spark_el:
        for rect in spark_el.find_all(tag="rect"):
            t_el = rect.find_first(tag="title")
            if t_el:
                m = re.search(r"Turn\s+(\d+):\s*(\d+%)", t_el.text())
                if m:
                    sparkline[int(m.group(1))] = m.group(2)

    # Paths & Reserve Reveals
    active_paths: list[dict[str, Any]] = []
    for pcard in dom.find_all(class_name="ps-path-card"):
        pname = pcard.find_first(class_name="ps-path-name")
        calls_el = pcard.find_first(class_name="ps-call-count")
        badges = [b.text() for b in pcard.find_all(class_name="ps-badge")]
        active_paths.append({
            "name": pname.text() if pname else "",
            "calls": _parse_int(calls_el.text()) if calls_el else None,
            "badges": badges,
            "hidden": pcard.has_class("ps-path-hidden"),
        })

    reserve_el = dom.find_first(class_name="ps-reserve-list")
    reserve_reveals: list[str] = []
    if reserve_el and "none revealed" not in reserve_el.text().lower():
        for line in reserve_el.text(preserve_whitespace=True).splitlines():
            cleaned = line.replace("✓", "").strip()
            if cleaned:
                reserve_reveals.append(cleaned)

    # Turn cards & events
    events: list[NormalizedEvent] = []
    turns_summary: list[dict[str, Any]] = []
    for tcard in dom.find_all(tag="details", class_name="ps-turn-card"):
        tnum_el = tcard.find_first(class_name="ps-turn-num")
        turn_idx = _parse_int(tnum_el.text()) if tnum_el else None
        phase_pills = [p.text() for p in tcard.find_all(class_name="ps-phase-pill")]
        facts = [f.text() for f in tcard.find_all(class_name="ps-fact")]
        bg_pills = [b.text() for b in tcard.find_all(class_name="ps-bg-pill")]
        nested_p2p = [n.text() for n in tcard.find_all(class_name="ps-nested-p2p-label")]

        turns_summary.append({
            "turn": turn_idx,
            "memory_pressure": sparkline.get(turn_idx) if turn_idx is not None else None,
            "phases": phase_pills,
            "facts": facts,
            "background": bg_pills,
            "nested_p2p": nested_p2p,
        })

        for row in tcard.find_all(class_name="ps-detail-row"):
            dtype_el = row.find_first(class_name="ps-detail-type")
            dlabel_el = row.find_first(class_name="ps-detail-label")
            event_type = ""
            if dtype_el:
                event_type = dtype_el.text().strip("() ")
            elif dlabel_el:
                event_type = dlabel_el.text()

            metadata: dict[str, Any] = {}
            for mrow in row.find_all(class_name="ps-meta-row"):
                k_el = mrow.find_first(class_name="ps-meta-key")
                v_el = mrow.find_first(class_name="ps-meta-val")
                if k_el and v_el:
                    k = k_el.text().replace("\xa0", "").rstrip(":").strip()
                    metadata[k] = v_el.text()

            res_el = row.find_first(class_name="ps-result-text")
            result_text = res_el.text() if res_el else None

            sections: dict[str, str] = {}
            content: str | None = result_text
            reasoning: str | None = None
            tokens: dict[str, int] = {}

            extras = row.find_first(class_name="ps-event-extras")
            if extras:
                for cls_name, t_key in (
                    ("ps-token-chip-in", "input"),
                    ("ps-token-chip-out", "output"),
                    ("ps-token-chip-total", "total"),
                ):
                    chip = extras.find_first(class_name=cls_name)
                    if chip:
                        val = _parse_int(chip.text())
                        if val is not None:
                            tokens[t_key] = val
                sections, extra_content, reasoning = _parse_details_sections(extras)
                # Direct <pre> inside ps-event-extras-body (not inside nested <details>)
                body_el = extras.find_first(class_name="ps-event-extras-body")
                if body_el:
                    for ch in body_el.children:
                        if isinstance(ch, DomNode) and ch.tag == "pre":
                            txt = ch.text(preserve_whitespace=True)
                            sections["content"] = txt
                            content = txt
                        elif isinstance(ch, DomNode) and ch.tag == "details":
                            pre = ch.find_first(tag="pre")
                            if pre:
                                r_txt = pre.text(preserve_whitespace=True)
                                sections["reasoning"] = r_txt
                                reasoning = r_txt
                if not content and extra_content:
                    content = extra_content

            if not tokens:
                tokens = _extract_tokens_from_meta(metadata, event_type)

            error = metadata.get("errorMessage") or metadata.get("error")
            if error in ("", "None", "—"):
                error = None
            status = _infer_status(event_type, "", error)

            events.append(NormalizedEvent(
                index=len(events),
                id=f"ps-turn{turn_idx}-{len(events)}",
                turn_index=turn_idx,
                pipe_id=run_id,
                node=metadata.get("pathName") or metadata.get("agentName") or "PumpStation",
                event_type=event_type,
                phase=metadata.get("phase", ""),
                status=status,
                metadata=metadata,
                sections=sections,
                content=content,
                reasoning=reasoning,
                error=error,
                tokens=tokens,
            ))

    # Outcome panel
    outcome: dict[str, str] = {}
    outcome_el = dom.find_first(class_name="ps-outcome-grid")
    if outcome_el:
        for div in [c for c in outcome_el.children if isinstance(c, DomNode) and c.tag == "div"]:
            lbl = div.find_first(class_name="ps-outcome-label")
            if lbl:
                k = lbl.text().rstrip(":").strip()
                full = div.text()
                v = full[len(lbl.text()):].strip() if full.startswith(lbl.text()) else full
                outcome[k] = v

    return ParsedTrace(
        source_path=source_path,
        file_format="html_trace",
        container_type="pump_station",
        title=title_text,
        run_id=run_id,
        status=overall_status,
        duration_ms=duration_ms,
        token_card=token_card,
        state_cards=state_cards,
        pump_station_meta={
            "sparkline": sparkline,
            "active_paths": active_paths,
            "reserve_reveals": reserve_reveals,
            "turns": turns_summary,
            "outcome": outcome,
        },
        events=events,
    )


def parse_html_trace(raw_html: str, source_path: str) -> ParsedTrace:
    dom = parse_html_dom(raw_html)
    if dom.find_first(class_name="ps-container") or "PumpStation Trace" in raw_html[:1500]:
        return _parse_pump_station_html(dom, source_path)

    has_event_feed = dom.find_first(class_name="event-feed") is not None
    if has_event_feed:
        if "DistributionGrid" in raw_html[:2000]:
            return _parse_event_feed_html(dom, source_path, "distribution_grid")
        if "Junction" in raw_html[:2000]:
            return _parse_event_feed_html(dom, source_path, "junction")
        return _parse_event_feed_html(dom, source_path, "manifold")

    if "TPipe Splitter" in raw_html[:2000]:
        return _parse_standard_or_splitter_html(dom, source_path, "splitter")
    return _parse_standard_or_splitter_html(dom, source_path, "pipeline")


# ---------------------------------------------------------------------------
# JSON / Markdown / Text / TraceServer Parsers
# ---------------------------------------------------------------------------

def parse_json_trace(raw: str, source_path: str) -> ParsedTrace:
    data = json.loads(raw)
    if isinstance(data, dict):
        data = [data]
    events: list[NormalizedEvent] = []
    start_ts: int | None = None
    for item in data:
        if not isinstance(item, dict):
            continue
        ts = _parse_int(item.get("timestamp"))
        if start_ts is None and ts is not None:
            start_ts = ts
        elapsed = (ts - start_ts) if (ts is not None and start_ts is not None) else None
        event_type = str(item.get("eventType", ""))
        meta = item.get("metadata") if isinstance(item.get("metadata"), dict) else {}
        content_obj = item.get("content")
        content_text: str | None = None
        reasoning: str | None = None
        if isinstance(content_obj, dict):
            content_text = content_obj.get("text")
            mr = content_obj.get("modelReasoning")
            if mr:
                reasoning = str(mr)
        elif isinstance(content_obj, str):
            content_text = content_obj
        if not reasoning and "reasoningContent" in meta:
            reasoning = str(meta["reasoningContent"])

        ctx_snap = item.get("contextSnapshot")
        ctx_str = json.dumps(ctx_snap) if isinstance(ctx_snap, (dict, list)) else (str(ctx_snap) if ctx_snap else None)
        err = meta.get("errorMessage") or meta.get("error")
        err_str = str(err) if err else None
        turn_idx = _parse_int(meta.get("turnIndex"))
        tokens = _extract_tokens_from_meta(meta, event_type)

        events.append(NormalizedEvent(
            index=len(events),
            id=str(item.get("id", f"json-{len(events)}")),
            elapsed_ms=elapsed,
            timestamp=ts,
            turn_index=turn_idx,
            pipe_id=str(item.get("pipeId", "")),
            node=str(item.get("pipeName") or item.get("pipeId") or ""),
            event_type=event_type,
            phase=str(item.get("phase", "")),
            status=_infer_status(event_type, "", err_str),
            metadata=meta,
            content=content_text,
            reasoning=reasoning,
            context_snapshot=ctx_str,
            error=err_str,
            tokens=tokens,
        ))

    ctype = _classify_container_from_events(events, fallback="pipeline")
    overall = "FAILURE" if any(e.status == "FAILURE" for e in events) else ("SUCCESS" if events else "UNKNOWN")
    duration = max((e.elapsed_ms for e in events if e.elapsed_ms is not None), default=None)
    return ParsedTrace(
        source_path=source_path,
        file_format="json_trace",
        container_type=ctype,
        status=overall,
        duration_ms=duration,
        events=events,
    )


def parse_markdown_trace(raw: str, source_path: str) -> ParsedTrace:
    events: list[NormalizedEvent] = []
    title = ""
    start_ts: int | None = None
    for line in raw.splitlines():
        s = line.strip()
        if s.startswith("# ") and not title:
            title = s[2:].strip()
            continue
        if not s.startswith("|") or s.startswith("|---") or "| Timestamp |" in s:
            continue
        cells = [c.strip() for c in s.strip("|").split("|")]
        if len(cells) < 5:
            continue
        ts = _parse_int(cells[0])
        if start_ts is None and ts is not None:
            start_ts = ts
        elapsed = (ts - start_ts) if (ts is not None and start_ts is not None) else None
        node, event_type, phase, raw_status = cells[1], cells[2], cells[3], cells[4]
        events.append(NormalizedEvent(
            index=len(events),
            id=f"md-{len(events)}",
            elapsed_ms=elapsed,
            timestamp=ts,
            node=node,
            event_type=event_type,
            phase=phase,
            status=_infer_status(event_type, raw_status),
        ))
    ctype = _classify_container_from_events(events, fallback="pipeline")
    overall = "FAILURE" if any(e.status == "FAILURE" for e in events) else ("SUCCESS" if events else "UNKNOWN")
    duration = max((e.elapsed_ms for e in events if e.elapsed_ms is not None), default=None)
    return ParsedTrace(
        source_path=source_path,
        file_format="markdown_trace",
        container_type=ctype,
        title=title,
        status=overall,
        duration_ms=duration,
        events=events,
    )


def _parse_kotlin_map_literal(text: str) -> dict[str, Any]:
    """Best-effort parser for Kotlin Map.toString() like '{a=1, b=foo}'."""
    inner = text.strip()
    if inner.startswith("{") and inner.endswith("}"):
        inner = inner[1:-1].strip()
    if not inner:
        return {}
    out: dict[str, Any] = {}
    for part in re.split(r",\s*(?=[A-Za-z0-9_.-]+=)", inner):
        if "=" in part:
            k, v = part.split("=", 1)
            out[k.strip()] = v.strip()
    return out


def parse_console_trace(raw: str, source_path: str) -> ParsedTrace:
    events: list[NormalizedEvent] = []
    title = ""
    pat = re.compile(r"^\[(SUCCESS|FAILURE|INFO)\]\s+(.+?)\s+-\s+([A-Z0-9_]+)\s+\(([^)]+)\)\s*$")
    for line in raw.splitlines():
        s = line.strip()
        if s.startswith("===") and s.endswith("===") and not title:
            title = s.strip("= ")
            continue
        m = pat.match(s)
        if m:
            raw_status, node, event_type, phase = m.groups()
            events.append(NormalizedEvent(
                index=len(events),
                id=f"console-{len(events)}",
                node=node,
                event_type=event_type,
                phase=phase,
                status=_infer_status(event_type, raw_status),
            ))
        elif events and s.startswith("Error:"):
            err = s.removeprefix("Error:").strip()
            events[-1].error = err
            events[-1].status = "FAILURE"
        elif events and s.startswith("Metadata:"):
            meta = _parse_kotlin_map_literal(s.removeprefix("Metadata:").strip())
            events[-1].metadata.update(meta)
            events[-1].tokens = _extract_tokens_from_meta(events[-1].metadata, events[-1].event_type)
            if "turnIndex" in meta:
                events[-1].turn_index = _parse_int(meta["turnIndex"])
    ctype = _classify_container_from_events(events, fallback="pipeline")
    overall = "FAILURE" if any(e.status == "FAILURE" for e in events) else ("SUCCESS" if events else "UNKNOWN")
    return ParsedTrace(
        source_path=source_path,
        file_format="console_trace",
        container_type=ctype,
        title=title,
        status=overall,
        events=events,
    )


def parse_timeline_trace(raw: str, source_path: str) -> ParsedTrace:
    events: list[NormalizedEvent] = []
    title = ""
    pat = re.compile(r"^\[(\d+)ms\]\s+(.+?):\s+([A-Z0-9_]+)\s+\(([^)]+)\)\s*$")
    for line in raw.splitlines():
        s = line.strip()
        if s.startswith("===") and s.endswith("===") and not title:
            title = s.strip("= ")
            continue
        m = pat.match(s)
        if m:
            elapsed_s, node, event_type, phase = m.groups()
            events.append(NormalizedEvent(
                index=len(events),
                id=f"timeline-{len(events)}",
                elapsed_ms=int(elapsed_s),
                node=node,
                event_type=event_type,
                phase=phase,
                status=_infer_status(event_type),
            ))
        elif events and s.startswith("ERROR:"):
            err = s.removeprefix("ERROR:").strip()
            events[-1].error = err
            events[-1].status = "FAILURE"
    ctype = _classify_container_from_events(events, fallback="pipeline")
    overall = "FAILURE" if any(e.status == "FAILURE" for e in events) else ("SUCCESS" if events else "UNKNOWN")
    duration = max((e.elapsed_ms for e in events if e.elapsed_ms is not None), default=None)
    return ParsedTrace(
        source_path=source_path,
        file_format="timeline_trace",
        container_type=ctype,
        title=title,
        status=overall,
        duration_ms=duration,
        events=events,
    )


def parse_flowchart_trace(raw: str, source_path: str) -> ParsedTrace:
    events: list[NormalizedEvent] = []
    title = ""
    for line in raw.splitlines():
        s = line.strip()
        if not s:
            continue
        if s.startswith("===") and s.endswith("===") and not title:
            title = s.strip("= ")
            continue
        m = re.search(r"\b([A-Z][A-Z0-9_]{2,})\b", s)
        if m:
            et = m.group(1)
            events.append(NormalizedEvent(
                index=len(events),
                id=f"flow-{len(events)}",
                node=s,
                event_type=et,
                status=_infer_status(et),
            ))
    ctype = _classify_container_from_events(events, fallback="pipeline")
    overall = "FAILURE" if any(e.status == "FAILURE" for e in events) else ("SUCCESS" if events else "UNKNOWN")
    return ParsedTrace(
        source_path=source_path,
        file_format="flowchart_trace",
        container_type=ctype,
        title=title,
        status=overall,
        events=events,
    )


def load_traceserver_store(raw: str, fmt: str) -> list[dict[str, Any]]:
    """Replay traces.jsonl or load trace_index.json into active trace entries."""
    if fmt == "trace_index_json":
        obj = json.loads(raw)
        entries = obj.get("entries", [])
        out: list[dict[str, Any]] = []
        for e in entries:
            payload = e.get("payload") or {}
            out.append({
                "tenant": e.get("tenant", "default"),
                "pipelineId": e.get("id") or payload.get("pipelineId", ""),
                "insertedAt": e.get("insertedAt"),
                "payload": payload,
            })
        return out

    # traces_jsonl replay
    active: dict[tuple[str, str], dict[str, Any]] = {}
    for line in raw.splitlines():
        s = line.strip()
        if not s:
            continue
        rec = json.loads(s)
        tenant = rec.get("tenant", "default")
        pid = rec.get("pipelineId", "")
        rtype = rec.get("type")
        if rtype == "put":
            active[(tenant, pid)] = {
                "tenant": tenant,
                "pipelineId": pid,
                "insertedAt": rec.get("insertedAt"),
                "payload": rec.get("payload") or {},
            }
        elif rtype == "delete":
            active.pop((tenant, pid), None)
    return sorted(active.values(), key=lambda x: x.get("insertedAt") or 0, reverse=True)


def parse_server_events_jsonl(raw: str, source_path: str) -> ParsedTrace:
    events: list[NormalizedEvent] = []
    start_ts: int | None = None
    run_id = ""
    tenant = ""
    for line in raw.splitlines():
        s = line.strip()
        if not s:
            continue
        rec = json.loads(s)
        run_id = run_id or str(rec.get("pipelineId", ""))
        tenant = tenant or str(rec.get("tenant", ""))
        ts = _parse_int(rec.get("ts"))
        if start_ts is None and ts is not None:
            start_ts = ts
        elapsed = (ts - start_ts) if (ts is not None and start_ts is not None) else None
        ev_type = str(rec.get("type", ""))
        payload = rec.get("payload")
        meta = payload if isinstance(payload, dict) else {"payload": payload}
        err = meta.get("errorMessage") or meta.get("error")
        err_str = str(err) if err else None
        events.append(NormalizedEvent(
            index=len(events),
            id=str(rec.get("eventId", f"ev-{len(events)}")),
            elapsed_ms=elapsed,
            timestamp=ts,
            turn_index=_parse_int(meta.get("turnIndex")),
            pipe_id=run_id,
            node=str(meta.get("pipeName") or meta.get("pathName") or meta.get("agentName") or run_id),
            event_type=ev_type,
            phase=str(meta.get("phase", "")),
            status=_infer_status(ev_type, "", err_str),
            metadata=meta,
            error=err_str,
            tokens=_extract_tokens_from_meta(meta, ev_type),
        ))
    ctype = _classify_container_from_events(events, fallback="pipeline")
    overall = "FAILURE" if any(e.status == "FAILURE" for e in events) else ("SUCCESS" if events else "UNKNOWN")
    duration = max((e.elapsed_ms for e in events if e.elapsed_ms is not None), default=None)
    return ParsedTrace(
        source_path=source_path,
        file_format="server_events_jsonl",
        container_type=ctype,
        run_id=run_id,
        status=overall,
        duration_ms=duration,
        server_meta={"tenant": tenant, "pipelineId": run_id},
        events=events,
    )


# ---------------------------------------------------------------------------
# Analysis & Reporting
# ---------------------------------------------------------------------------

def compute_token_summary(trace: ParsedTrace) -> dict[str, Any]:
    total_in = 0
    total_out = 0
    total_sum = 0
    events_with_tokens = 0
    by_turn: dict[int, dict[str, int]] = {}

    for ev in trace.events:
        if ev.event_type.upper() == "KILLSWITCH_CHECK":
            continue
        if not ev.tokens:
            continue
        events_with_tokens += 1
        inp = ev.tokens.get("input", 0)
        out = ev.tokens.get("output", 0)
        tot = ev.tokens.get("total", inp + out)
        total_in += inp
        total_out += out
        total_sum += tot
        if ev.turn_index is not None:
            bucket = by_turn.setdefault(ev.turn_index, {"input": 0, "output": 0, "total": 0})
            bucket["input"] += inp
            bucket["output"] += out
            bucket["total"] += tot

    return {
        "header_token_card": trace.token_card,
        "computed": {
            "input": total_in,
            "output": total_out,
            "total": total_sum,
            "events_with_tokens": events_with_tokens,
            "total_events": len(trace.events),
            "note": "KILLSWITCH_CHECK events excluded to avoid double-counting cumulative checks.",
        },
        "by_turn": {str(k): v for k, v in sorted(by_turn.items())},
    }


def extract_failures(trace: ParsedTrace) -> list[dict[str, Any]]:
    failures: list[dict[str, Any]] = []
    for i, ev in enumerate(trace.events):
        et = ev.event_type.upper()
        is_fail = (
            ev.status == "FAILURE"
            or ev.error is not None
            or any(tok in et for tok in FAILURE_TYPE_TOKENS)
        )
        if not is_fail:
            continue
        preceding = [
            {
                "index": p.index,
                "elapsed_ms": p.elapsed_ms,
                "node": p.node,
                "event_type": p.event_type,
                "phase": p.phase,
            }
            for p in trace.events[max(0, i - 2):i]
        ]
        failures.append({
            "index": ev.index,
            "id": ev.id,
            "elapsed_ms": ev.elapsed_ms,
            "turn_index": ev.turn_index,
            "node": ev.node,
            "event_type": ev.event_type,
            "phase": ev.phase,
            "error": ev.error,
            "metadata": ev.metadata,
            "preceding_events": preceding,
        })
    return failures


def build_trajectory(trace: ParsedTrace) -> dict[str, Any]:
    ctype = trace.container_type
    if ctype == "pump_station":
        turns = trace.pump_station_meta.get("turns", [])
        return {
            "container_type": ctype,
            "active_paths": trace.pump_station_meta.get("active_paths", []),
            "reserve_reveals": trace.pump_station_meta.get("reserve_reveals", []),
            "turns": turns,
            "outcome": trace.pump_station_meta.get("outcome", {}),
        }

    steps: list[dict[str, Any]] = []
    for ev in trace.events:
        step: dict[str, Any] = {
            "index": ev.index,
            "elapsed_ms": ev.elapsed_ms,
            "node": ev.node,
            "event_type": ev.event_type,
            "phase": ev.phase,
            "status": ev.status,
        }
        highlights: dict[str, Any] = {}
        for k in ("model", "provider", "agentName", "participant", "pathName", "selectedPathName", "targetNodeId", "peerKey", "round", "iteration", "latency"):
            if k in ev.metadata:
                highlights[k] = ev.metadata[k]
        if highlights:
            step["highlights"] = highlights
        if ev.tokens:
            step["tokens"] = ev.tokens
        if ev.error:
            step["error"] = ev.error
        steps.append(step)

    return {
        "container_type": ctype,
        "mermaid_edges": trace.mermaid_edges,
        "interaction_rows": trace.interaction_rows,
        "steps": steps,
    }


def format_summary_text(trace: ParsedTrace) -> str:
    lines = [
        f"Source: {trace.source_path}",
        f"Format: {trace.file_format} | Container: {trace.container_type} | Status: {trace.status}",
    ]
    if trace.title:
        lines.append(f"Title: {trace.title}")
    if trace.run_id:
        lines.append(f"Run ID: {trace.run_id}")
    if trace.server_meta:
        lines.append(f"Server Meta: tenant={trace.server_meta.get('tenant')} name={trace.server_meta.get('name')} kind={trace.server_meta.get('kind')} tags={trace.server_meta.get('tags')}")
    if trace.duration_ms is not None:
        lines.append(f"Duration: {trace.duration_ms}ms")
    lines.append(f"Total Events: {len(trace.events)}")

    if trace.summary_cards:
        lines.append("Summary Cards:")
        for c in trace.summary_cards:
            lines.append(f"  - {c['title']}: {c['value']} ({c['subtext']})")
    if trace.state_cards:
        lines.append("State Ribbon:")
        for c in trace.state_cards:
            sub = f" ({c['subtext']})" if c.get("subtext") else ""
            lines.append(f"  - {c['title']}: {c['value']}{sub}")

    tok = compute_token_summary(trace)
    if tok["header_token_card"]:
        hc = tok["header_token_card"]
        lines.append(f"Header Token Card: in={hc.get('input')} out={hc.get('output')} total={hc.get('total')} ({hc.get('events_summary', '')})")
    comp = tok["computed"]
    lines.append(f"Computed Tokens: in={comp['input']} out={comp['output']} total={comp['total']} across {comp['events_with_tokens']}/{comp['total_events']} events")

    fails = extract_failures(trace)
    lines.append(f"Failure/Retry/Guard Signals: {len(fails)}")
    for f in fails[:5]:
        lines.append(f"  ! [{f['index']}] {f['node']} :: {f['event_type']} ({f['error'] or 'see metadata'})")
    if len(fails) > 5:
        lines.append(f"  ... and {len(fails) - 5} more (run --failures)")

    counts = Counter(e.event_type for e in trace.events)
    if counts:
        top = ", ".join(f"{k}={v}" for k, v in counts.most_common(8))
        lines.append(f"Top Event Types: {top}")
    return "\n".join(lines)


def format_trajectory_text(trace: ParsedTrace) -> str:
    traj = build_trajectory(trace)
    lines = [f"=== Trajectory ({trace.container_type} | {trace.status}) ==="]
    if trace.container_type == "pump_station":
        if traj["active_paths"]:
            lines.append("Active Paths:")
            for p in traj["active_paths"]:
                hid = " [HIDDEN]" if p["hidden"] else ""
                lines.append(f"  - {p['name']} (calls={p['calls']}, badges={p['badges']}){hid}")
        if traj["reserve_reveals"]:
            lines.append(f"Reserve Reveals: {', '.join(traj['reserve_reveals'])}")
        for t in traj["turns"]:
            mem = f" mem={t['memory_pressure']}" if t.get("memory_pressure") else ""
            lines.append(f"\nTurn {t['turn']}{mem}: {' -> '.join(t['phases'])}")
            for f in t["facts"]:
                lines.append(f"  fact: {f}")
            if t["background"]:
                lines.append(f"  background: {', '.join(t['background'])}")
            if t["nested_p2p"]:
                lines.append(f"  nested_p2p: {', '.join(t['nested_p2p'])}")
        if traj["outcome"]:
            lines.append("\nOutcome: " + ", ".join(f"{k}={v}" for k, v in traj["outcome"].items()))
        return "\n".join(lines)

    if traj["mermaid_edges"]:
        lines.append("Flow Graph Edges:")
        for e in traj["mermaid_edges"]:
            lines.append(f"  {e}")
    if traj["interaction_rows"]:
        lines.append("Interaction Summary:")
        for r in traj["interaction_rows"]:
            lines.append("  " + " | ".join(f"{k}={v}" for k, v in r.items()))
    lines.append("Steps:")
    for st in traj["steps"]:
        t_s = f"+{st['elapsed_ms']}ms" if st["elapsed_ms"] is not None else "   -"
        extra = ""
        if st.get("highlights"):
            extra += " " + json.dumps(st["highlights"])
        if st.get("tokens"):
            extra += f" tokens={st['tokens']}"
        if st.get("error"):
            extra += f" ERROR={st['error']}"
        lines.append(f"  [{st['index']:03d}] {t_s:>7} [{st['status']:<7}] {st['node']} :: {st['event_type']} ({st['phase']}){extra}")
    return "\n".join(lines)


def format_failures_text(trace: ParsedTrace) -> str:
    fails = extract_failures(trace)
    if not fails:
        return f"No failure, retry, timeout, or guard-trip signals found in {trace.source_path}."
    lines = [f"=== Failure & Guard Diagnostics ({len(fails)} signal(s)) ==="]
    for f in fails:
        t_s = f"+{f['elapsed_ms']}ms" if f["elapsed_ms"] is not None else "-"
        turn_s = f" turn={f['turn_index']}" if f["turn_index"] is not None else ""
        lines.append(f"\n[{f['index']}] {t_s}{turn_s} | {f['node']} :: {f['event_type']} ({f['phase']})")
        if f["error"]:
            lines.append(f"  Error: {f['error']}")
        if f["metadata"]:
            lines.append(f"  Metadata: {json.dumps(f['metadata'], ensure_ascii=False)}")
        if f["preceding_events"]:
            lines.append("  Preceding context:")
            for p in f["preceding_events"]:
                lines.append(f"    <- [{p['index']}] +{p['elapsed_ms']}ms {p['node']} :: {p['event_type']} ({p['phase']})")
    return "\n".join(lines)


def format_tokens_text(trace: ParsedTrace) -> str:
    tok = compute_token_summary(trace)
    lines = [f"=== Token Usage ({trace.container_type}) ==="]
    if tok["header_token_card"]:
        hc = tok["header_token_card"]
        lines.append(f"Header Card: input={hc.get('input')} output={hc.get('output')} total={hc.get('total')} ({hc.get('events_summary', '')})")
    c = tok["computed"]
    lines.append(f"Computed Sum: input={c['input']} output={c['output']} total={c['total']} (events_with_tokens={c['events_with_tokens']}/{c['total_events']})")
    lines.append(f"Note: {c['note']}")
    if tok["by_turn"]:
        lines.append("By Turn:")
        for turn, vals in tok["by_turn"].items():
            lines.append(f"  Turn {turn}: in={vals['input']} out={vals['output']} total={vals['total']}")
    return "\n".join(lines)


def filter_events(
    trace: ParsedTrace,
    filter_type: str | None,
    filter_node: str | None,
    turn: int | None,
    offset: int,
    limit: int,
) -> list[NormalizedEvent]:
    re_type = re.compile(filter_type, re.IGNORECASE) if filter_type else None
    re_node = re.compile(filter_node, re.IGNORECASE) if filter_node else None
    matched: list[NormalizedEvent] = []
    for ev in trace.events:
        if re_type and not re_type.search(ev.event_type):
            continue
        if re_node and not re_node.search(ev.node):
            continue
        if turn is not None and ev.turn_index != turn:
            continue
        matched.append(ev)
    return matched[offset: offset + limit]


# ---------------------------------------------------------------------------
# CLI Entrypoint
# ---------------------------------------------------------------------------

def main() -> int:
    parser = argparse.ArgumentParser(description="Parse and analyze TPipe trace files.")
    parser.add_argument("path", help="Path to trace file (HTML, JSON, MD, TXT, JSONL, trace_index.json)")
    parser.add_argument("--list", action="store_true", help="List traces in TraceServer traces.jsonl / trace_index.json")
    parser.add_argument("--trace-id", help="Target pipelineId inside TraceServer store")
    parser.add_argument("--tenant", help="Target tenant inside TraceServer store")

    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--summary", action="store_true", help="High-level summary (default)")
    mode.add_argument("--trajectory", action="store_true", help="Container-aware execution trajectory")
    mode.add_argument("--failures", action="store_true", help="Failure, retry, and guard-trip diagnostics")
    mode.add_argument("--tokens", action="store_true", help="Token accounting summary")
    mode.add_argument("--events", action="store_true", help="List/filter normalized events")

    parser.add_argument("--filter-type", help="Regex filter on eventType (for --events)")
    parser.add_argument("--filter-node", help="Regex filter on node/pipeName (for --events)")
    parser.add_argument("--turn", type=int, help="Filter by turnIndex (for --events)")
    parser.add_argument("--include-content", action="store_true", help="Include content/reasoning/sections in --events")
    parser.add_argument("--max-content-chars", type=int, default=1000, help="Max chars per content field (default 1000)")
    parser.add_argument("--limit", type=int, default=50, help="Max events to return in --events (default 50)")
    parser.add_argument("--offset", type=int, default=0, help="Offset for --events (default 0)")
    parser.add_argument("--json", action="store_true", help="Emit JSON output")
    args = parser.parse_args()

    path = Path(args.path)
    if not path.is_file():
        print(f"Error: file not found: {path}", file=sys.stderr)
        return 2

    raw = path.read_text(encoding="utf-8", errors="replace")
    fmt = detect_format(raw, path)

    if fmt in ("traces_jsonl", "trace_index_json"):
        entries = load_traceserver_store(raw, fmt)
        if args.tenant:
            entries = [e for e in entries if e["tenant"] == args.tenant]

        if args.list or (not args.trace_id and len(entries) != 1):
            listing = [
                {
                    "tenant": e["tenant"],
                    "pipelineId": e["pipelineId"],
                    "name": e["payload"].get("name", ""),
                    "status": e["payload"].get("status", ""),
                    "kind": e["payload"].get("kind"),
                    "tags": e["payload"].get("tags", {}),
                    "insertedAt": e.get("insertedAt"),
                    "htmlBytes": len(e["payload"].get("htmlContent", "")),
                }
                for e in entries
            ]
            if args.json:
                print(json.dumps({"format": fmt, "count": len(listing), "traces": listing}, indent=2))
            else:
                print(f"Store: {path} ({fmt}, {len(listing)} active trace(s))")
                for item in listing:
                    print(f"  - [{item['tenant']}] {item['pipelineId']} | name={item['name']} status={item['status']} kind={item['kind']} ({item['htmlBytes']} bytes)")
                if not args.list and len(listing) > 1:
                    print("\nMultiple traces found. Re-run with --trace-id <pipelineId>.")
            return 0

        target = None
        if args.trace_id:
            target = next((e for e in entries if e["pipelineId"] == args.trace_id), None)
            if not target:
                print(f"Error: trace-id '{args.trace_id}' not found in {path}", file=sys.stderr)
                return 3
        elif len(entries) == 1:
            target = entries[0]

        if not target:
            print(f"No traces found in {path}", file=sys.stderr)
            return 3

        html_body = target["payload"].get("htmlContent", "")
        trace = parse_html_trace(html_body, f"{path}#{target['pipelineId']}")
        trace.file_format = f"{fmt}->html_trace"
        trace.server_meta = {
            "tenant": target["tenant"],
            "pipelineId": target["pipelineId"],
            "name": target["payload"].get("name", ""),
            "status": target["payload"].get("status", ""),
            "kind": target["payload"].get("kind"),
            "tags": target["payload"].get("tags", {}),
            "insertedAt": target.get("insertedAt"),
        }
    elif fmt == "html_trace":
        trace = parse_html_trace(raw, str(path))
    elif fmt == "json_trace":
        trace = parse_json_trace(raw, str(path))
    elif fmt == "markdown_trace":
        trace = parse_markdown_trace(raw, str(path))
    elif fmt == "console_trace":
        trace = parse_console_trace(raw, str(path))
    elif fmt == "timeline_trace":
        trace = parse_timeline_trace(raw, str(path))
    elif fmt == "flowchart_trace":
        trace = parse_flowchart_trace(raw, str(path))
    elif fmt == "server_events_jsonl":
        trace = parse_server_events_jsonl(raw, str(path))
    else:
        print(f"Error: unrecognized trace format for {path} (detected={fmt})", file=sys.stderr)
        return 4

    # Dispatch selected output mode
    if args.trajectory:
        if args.json:
            print(json.dumps(build_trajectory(trace), indent=2, ensure_ascii=False))
        else:
            print(format_trajectory_text(trace))
    elif args.failures:
        fails = extract_failures(trace)
        if args.json:
            print(json.dumps({"failures": fails}, indent=2, ensure_ascii=False))
        else:
            print(format_failures_text(trace))
    elif args.tokens:
        tok = compute_token_summary(trace)
        if args.json:
            print(json.dumps(tok, indent=2, ensure_ascii=False))
        else:
            print(format_tokens_text(trace))
    elif args.events:
        matched = filter_events(trace, args.filter_type, args.filter_node, args.turn, args.offset, args.limit)
        if args.json:
            serialized = []
            for ev in matched:
                d = dataclasses.asdict(ev)
                if not args.include_content:
                    d.pop("sections", None)
                    d.pop("content", None)
                    d.pop("reasoning", None)
                    d.pop("context_snapshot", None)
                else:
                    lim = args.max_content_chars
                    if d.get("content"):
                        d["content"] = d["content"][:lim]
                    if d.get("reasoning"):
                        d["reasoning"] = d["reasoning"][:lim]
                    if d.get("sections"):
                        d["sections"] = {k: v[:lim] for k, v in d["sections"].items()}
                serialized.append(d)
            print(json.dumps({"count": len(serialized), "events": serialized}, indent=2, ensure_ascii=False))
        else:
            print(f"Events ({len(matched)} shown):")
            for ev in matched:
                t_s = f"+{ev.elapsed_ms}ms" if ev.elapsed_ms is not None else "-"
                turn_s = f" turn={ev.turn_index}" if ev.turn_index is not None else ""
                print(f"  [{ev.index:03d}] {t_s}{turn_s} [{ev.status}] {ev.node} :: {ev.event_type} ({ev.phase})")
                if ev.metadata:
                    print(f"        meta={json.dumps(ev.metadata, ensure_ascii=False)}")
                if ev.error:
                    print(f"        error={ev.error}")
                if args.include_content:
                    lim = args.max_content_chars
                    if ev.content:
                        print(f"        content={ev.content[:lim]}")
                    if ev.reasoning:
                        print(f"        reasoning={ev.reasoning[:lim]}")
                    for sk, sv in ev.sections.items():
                        print(f"        section[{sk}]={sv[:lim]}")
    else:
        # Default: --summary
        if args.json:
            summary_obj = {
                "source_path": trace.source_path,
                "file_format": trace.file_format,
                "container_type": trace.container_type,
                "title": trace.title,
                "run_id": trace.run_id,
                "status": trace.status,
                "duration_ms": trace.duration_ms,
                "total_events": len(trace.events),
                "server_meta": trace.server_meta,
                "summary_cards": trace.summary_cards,
                "state_cards": trace.state_cards,
                "tokens": compute_token_summary(trace),
                "failure_count": len(extract_failures(trace)),
                "event_type_counts": dict(Counter(e.event_type for e in trace.events)),
            }
            print(json.dumps(summary_obj, indent=2, ensure_ascii=False))
        else:
            print(format_summary_text(trace))

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
