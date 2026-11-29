import { useMemo, useState } from "react";
import type { BlindSpotReport } from "../model/types";
import type { EntryListItem, ModeDiffSummary } from "../model/viewModel";

interface EntrySidebarProps {
  entries: EntryListItem[];
  selectedEntryId: string | null;
  report: BlindSpotReport;
  modeDiff: ModeDiffSummary;
  onSelectEntry: (entryId: string) => void;
}

export function EntrySidebar({
  entries,
  selectedEntryId,
  report,
  modeDiff,
  onSelectEntry,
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
    <aside className="pane sidebar-pane" aria-label="Entry points and blind-spot summary">
      <div className="pane-header">
        <h2>Entry Points</h2>
        <span className="pill">{entries.length}</span>
      </div>

      <div className="sidebar-search">
        <label htmlFor="entry-filter" className="sr-only">
          Filter entry points
        </label>
        <input
          id="entry-filter"
          type="search"
          className="text-input"
          placeholder="Filter routes, triggers, methods..."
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
                <div className="entry-item-top">
                  <span className={`badge badge-kind-${entry.kind.toLowerCase()}`}>
                    {entry.kind}
                  </span>
                  {typeof entry.gapCount === "number" && entry.gapCount > 0 && (
                    <span className="badge badge-gap">
                      {entry.gapCount} gap{entry.gapCount === 1 ? "" : "s"}
                    </span>
                  )}
                </div>
                <div className="entry-trigger" title={entry.trigger}>
                  {shortTrigger}
                </div>
                <div className="entry-meta">
                  {typeof entry.hopCount === "number" && (
                    <span>{entry.hopCount} hops</span>
                  )}
                  {entry.touches.length > 0 && (
                    <span className="entry-touch">{entry.touches[0]}</span>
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

      <section className="blind-spot-box" aria-label="Blind-spot report">
        <h3>Blind-Spot Report</h3>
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
            <span className="stat-label">Phantoms</span>
            <strong className="stat-value">{report.phantomEdges}</strong>
          </div>
          <div className="stat-card">
            <span className="stat-label">Exercised</span>
            <strong className="stat-value">
              {report.exercised.methodsExercised}/{report.exercised.methodsInScope}
            </strong>
          </div>
        </div>

        {(report.staticRecallOnExercised.astOnly !== null ||
          report.staticRecallOnExercised.ghostMap !== null) && (
          <div className="recall-row">
            <span>Exercised recall:</span>
            <span>
              AST{" "}
              <strong>
                {formatPercent(report.staticRecallOnExercised.astOnly)}
              </strong>{" "}
              → Ghost Map{" "}
              <strong className="text-ecto">
                {formatPercent(report.staticRecallOnExercised.ghostMap)}
              </strong>
            </span>
          </div>
        )}

        {unresolvedEntries.length > 0 && (
          <div className="mini-list">
            <div className="mini-list-title">Unresolved dynamic sites</div>
            <div className="chip-row">
              {unresolvedEntries.map(([kind, count]) => (
                <span key={kind} className="pill pill-gap">
                  {kind}: {count}
                </span>
              ))}
            </div>
          </div>
        )}

        {provenanceEntries.length > 0 && (
          <details className="prov-details">
            <summary>Edges by provenance ({provenanceEntries.length} combos)</summary>
            <ul className="prov-list">
              {provenanceEntries.map(([combo, count]) => (
                <li key={combo}>
                  <code>{combo}</code>
                  <span>{count}</span>
                </li>
              ))}
            </ul>
          </details>
        )}

        <p className="caveat-note">{report.caveat}</p>
      </section>
    </aside>
  );
}

function formatPercent(value: number | null): string {
  if (value === null || !Number.isFinite(value)) return "n/a";
  return `${(value * 100).toFixed(1)}%`;
}
