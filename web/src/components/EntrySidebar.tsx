import { useMemo, useState } from "react";
import type { BlindSpotReport } from "../model/types";
import type { EntryListItem, ModeDiffSummary } from "../model/viewModel";
import type { LeftPanelTab } from "../model/workspaceState";

interface EntrySidebarProps {
  entries: EntryListItem[];
  selectedEntryId: string | null;
  report: BlindSpotReport;
  modeDiff: ModeDiffSummary;
  activeTab: LeftPanelTab;
  onChangeTab: (tab: LeftPanelTab) => void;
  onSelectEntry: (entryId: string) => void;
  onCollapse: () => void;
}

export function EntrySidebar({
  entries,
  selectedEntryId,
  report,
  modeDiff,
  activeTab,
  onChangeTab,
  onSelectEntry,
  onCollapse,
}: EntrySidebarProps) {
  const [filterText, setFilterText] = useState("");

  const filtered = useMemo(() => {
    const q = filterText.trim().toLowerCase();
    if (!q) return entries;
    return entries.filter(
      (entry) =>
        entry.trigger.toLowerCase().includes(q) ||
        entry.kind.toLowerCase().includes(q) ||
        entry.id.toLowerCase().includes(q),
    );
  }, [entries, filterText]);

  const provenanceEntries = Object.entries(report.edgesByProvenance).sort((a, b) =>
    a[0].localeCompare(b[0]),
  );
  const unresolvedEntries = Object.entries(report.unresolvedSites).sort((a, b) =>
    a[0].localeCompare(b[0]),
  );

  return (
    <aside className="pane sidebar-pane" aria-label="Entry points and blind-spot report">
      <div className="pane-top-bar">
        <div className="pane-tabs" role="tablist" aria-label="Left panel views">
          <button
            type="button"
            role="tab"
            aria-selected={activeTab === "ENTRIES"}
            className={`tab-btn${activeTab === "ENTRIES" ? " is-active" : ""}`}
            onClick={() => onChangeTab("ENTRIES")}
          >
            Entries <span className="tab-count">{entries.length}</span>
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={activeTab === "REPORT"}
            className={`tab-btn${activeTab === "REPORT" ? " is-active" : ""}`}
            onClick={() => onChangeTab("REPORT")}
          >
            Report
          </button>
        </div>
        <button
          type="button"
          className="icon-btn"
          title="Collapse Entries panel (shortcut: [)"
          aria-label="Collapse left panel"
          onClick={onCollapse}
        >
          «
        </button>
      </div>

      {activeTab === "ENTRIES" ? (
        <>
          <div className="sidebar-search">
            <label htmlFor="entry-filter" className="sr-only">
              Filter entry points
            </label>
            <input
              id="entry-filter"
              type="search"
              className="text-input"
              placeholder="Filter routes or entry methods…"
              value={filterText}
              onChange={(event) => setFilterText(event.target.value)}
            />
          </div>

          <ul className="entry-list" role="listbox" aria-label="Detected entry points">
            {filtered.map((entry) => {
              const isSelected = entry.id === selectedEntryId;
              const shortTrigger = entry.trigger.includes(".")
                ? entry.trigger.split(".").slice(-1)[0]
                : entry.trigger;
              return (
                <li key={entry.id}>
                  <button
                    type="button"
                    role="option"
                    aria-selected={isSelected}
                    className={`entry-item${isSelected ? " is-selected" : ""}`}
                    onClick={() => onSelectEntry(entry.id)}
                  >
                    <div className="entry-item-row">
                      <span className={`badge badge-kind-${entry.kind.toLowerCase()}`}>
                        {entry.kind === "XML_MAPPING" ? "XML" : entry.kind}
                      </span>
                      <span className="entry-trigger" title={entry.trigger}>
                        {shortTrigger}
                      </span>
                    </div>
                    <div className="entry-meta">
                      {typeof entry.hopCount === "number" && (
                        <span>
                          {entry.hopCount} hop{entry.hopCount === 1 ? "" : "s"}
                        </span>
                      )}
                      {typeof entry.gapCount === "number" && entry.gapCount > 0 && (
                        <span className="meta-gap">
                          {entry.gapCount} gap{entry.gapCount === 1 ? "" : "s"}
                        </span>
                      )}
                      {entry.touches.length > 0 && (
                        <span className="entry-touch" title={entry.touches.join(", ")}>
                          {entry.touches[0]}
                        </span>
                      )}
                    </div>
                  </button>
                </li>
              );
            })}
            {filtered.length === 0 && (
              <li className="empty-state">No entry points match "{filterText}".</li>
            )}
          </ul>

          <button
            type="button"
            className="sidebar-report-teaser"
            onClick={() => onChangeTab("REPORT")}
            title="Open the full Blind-Spot Report"
          >
            <span>
              Blind-Spot Report:{" "}
              <strong className="text-ecto">+{modeDiff.missedByAstCount}</strong> beyond AST
            </span>
            <span className="teaser-arrow" aria-hidden="true">
              →
            </span>
          </button>
        </>
      ) : (
        <section className="report-body" aria-label="Blind-spot report">
          <p className="panel-hint">
            Measures what source-only AST missed versus Ghost Map&apos;s 4 layers, plus
            unresolved dynamic sites and runtime phantoms.
          </p>

          <div className="stat-grid">
            <div className="stat-card">
              <span className="stat-label">AST edges</span>
              <strong className="stat-value">{modeDiff.astEdges}</strong>
            </div>
            <div className="stat-card stat-card-alert">
              <span className="stat-label">AST missed</span>
              <strong className="stat-value">{modeDiff.missedByAstCount}</strong>
            </div>
            <div className="stat-card stat-card-ecto">
              <span className="stat-label">Runtime phantoms</span>
              <strong className="stat-value">{report.phantomEdges}</strong>
            </div>
            <div className="stat-card">
              <span className="stat-label">Methods exercised</span>
              <strong className="stat-value">
                {report.exercised.methodsExercised}/{report.exercised.methodsInScope}
              </strong>
            </div>
          </div>

          {(report.staticRecallOnExercised.astOnly !== null ||
            report.staticRecallOnExercised.ghostMap !== null) && (
            <div className="recall-card">
              <span className="section-kicker">Exercised Static Recall</span>
              <div className="recall-values">
                <span>
                  AST-only{" "}
                  <strong>{formatPercent(report.staticRecallOnExercised.astOnly)}</strong>
                </span>
                <span className="arrow">→</span>
                <span>
                  Ghost Map{" "}
                  <strong className="text-ecto">
                    {formatPercent(report.staticRecallOnExercised.ghostMap)}
                  </strong>
                </span>
              </div>
            </div>
          )}

          {unresolvedEntries.length > 0 && (
            <div className="report-block">
              <div className="section-kicker">Unresolved Dynamic Sites</div>
              <div className="chip-row">
                {unresolvedEntries.map(([kind, count]) => (
                  <span
                    key={kind}
                    className={`pill${count > 0 ? " pill-gap" : ""}`}
                  >
                    {kind}: {count}
                  </span>
                ))}
              </div>
            </div>
          )}

          {provenanceEntries.length > 0 && (
            <details className="prov-details" open>
              <summary>Edges by provenance ({provenanceEntries.length} combinations)</summary>
              <ul className="prov-list">
                {provenanceEntries.map(([combo, count]) => (
                  <li key={combo}>
                    <code>{combo}</code>
                    <strong>{count}</strong>
                  </li>
                ))}
              </ul>
            </details>
          )}

          <p className="caveat-note">{report.caveat}</p>
        </section>
      )}
    </aside>
  );
}

function formatPercent(value: number | null): string {
  if (value === null || !Number.isFinite(value)) return "n/a";
  return `${(value * 100).toFixed(1)}%`;
}
