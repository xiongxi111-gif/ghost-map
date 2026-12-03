import { useEffect, useRef } from "react";
import type { Snapshot } from "../model/types";
import {
  DEFAULT_FILTER_VALUES,
  countActiveFilters,
  type GraphFilterValues,
} from "../model/workspaceState";

interface FiltersPopoverProps {
  open: boolean;
  snapshot: Snapshot;
  targetDescription?: string;
  filters: GraphFilterValues;
  onToggleOpen: () => void;
  onClose: () => void;
  onChangeFilters: (next: GraphFilterValues) => void;
  onRequestFileUpload: () => void;
}

export function FiltersPopover({
  open,
  snapshot,
  targetDescription,
  filters,
  onToggleOpen,
  onClose,
  onChangeFilters,
  onRequestFileUpload,
}: FiltersPopoverProps) {
  const wrapRef = useRef<HTMLDivElement | null>(null);
  const activeCount = countActiveFilters(filters);

  useEffect(() => {
    if (!open) return;
    const onPointerDown = (event: MouseEvent) => {
      if (wrapRef.current && !wrapRef.current.contains(event.target as Node)) {
        onClose();
      }
    };
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === "Escape") {
        onClose();
      }
    };
    window.addEventListener("mousedown", onPointerDown);
    window.addEventListener("keydown", onKeyDown);
    return () => {
      window.removeEventListener("mousedown", onPointerDown);
      window.removeEventListener("keydown", onKeyDown);
    };
  }, [open, onClose]);

  return (
    <div ref={wrapRef} className="popover-anchor">
      <button
        type="button"
        className={`btn-ghost${open || activeCount > 0 ? " is-active-btn" : ""}`}
        aria-expanded={open}
        aria-haspopup="dialog"
        onClick={onToggleOpen}
        title="Graph filters, snapshot metadata, and local snapshot upload"
      >
        Filters
        {activeCount > 0 && <span className="count-dot">{activeCount}</span>}
      </button>

      {open && (
        <div
          className="filters-popover"
          role="dialog"
          aria-label="Graph filters and snapshot controls"
        >
          <div className="popover-section">
            <div className="popover-head-row">
              <span className="section-kicker">Graph Filters</span>
              {activeCount > 0 && (
                <button
                  type="button"
                  className="text-btn"
                  onClick={() => onChangeFilters(DEFAULT_FILTER_VALUES)}
                >
                  Reset defaults
                </button>
              )}
            </div>

            <label className="filter-option">
              <input
                type="checkbox"
                checked={!filters.includeTests}
                onChange={(event) =>
                  onChangeFilters({ ...filters, includeTests: !event.target.checked })
                }
              />
              <div>
                <div className="filter-option-title">Hide test code</div>
                <div className="filter-option-desc">
                  Exclude JUnit test classes and <code>src/test</code> edges
                </div>
              </div>
            </label>

            <label className="filter-option">
              <input
                type="checkbox"
                checked={filters.includeStructural}
                onChange={(event) =>
                  onChangeFilters({ ...filters, includeStructural: event.target.checked })
                }
              />
              <div>
                <div className="filter-option-title">Show class hierarchy</div>
                <div className="filter-option-desc">
                  Include <code>EXTENDS</code>, <code>IMPLEMENTS</code>, and{" "}
                  <code>OVERRIDES</code> edges
                </div>
              </div>
            </label>

            <label className="filter-slider-block">
              <div className="filter-slider-head">
                <span className="filter-option-title">Minimum confidence</span>
                <strong className="mono-val">{Math.round(filters.minConfidence * 100)}%</strong>
              </div>
              <input
                type="range"
                min={0}
                max={0.95}
                step={0.05}
                value={filters.minConfidence}
                onChange={(event) =>
                  onChangeFilters({
                    ...filters,
                    minConfidence: Number(event.target.value),
                  })
                }
              />
              <div className="filter-option-desc">
                Hide resolved edges below this confidence score (unresolved gaps stay visible)
              </div>
            </label>
          </div>

          <div className="popover-divider" />

          <div className="popover-section">
            <span className="section-kicker">Loaded Snapshot</span>
            {targetDescription && <p className="popover-desc">{targetDescription}</p>}
            <div className="popover-meta-row">
              <span className="muted">Commit</span>
              <code title={snapshot.codeVersion.commit}>
                {snapshot.codeVersion.commit.slice(0, 7)}
              </code>
            </div>
            <div className="popover-meta-row">
              <span className="muted">Layers run</span>
              <div className="chip-row" aria-label="Layers run">
                {snapshot.layersRun.map((layer) => (
                  <span key={layer} className={`layer-chip layer-${layer.toLowerCase()}`}>
                    {layer}
                  </span>
                ))}
              </div>
            </div>

            <button
              type="button"
              className="btn-ghost btn-full"
              onClick={() => {
                onClose();
                onRequestFileUpload();
              }}
            >
              Load local snapshot (.json)…
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
