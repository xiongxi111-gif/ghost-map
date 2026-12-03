import { useEffect, useRef, useState } from "react";
import cytoscape, {
  type Core,
  type EdgeSingular,
  type NodeSingular,
  type StylesheetStyle,
} from "cytoscape";
import type { CytoscapeElements } from "../model/viewModel";
import type { GraphScope, ViewMode } from "../model/types";
import {
  resolveGraphLayout,
  type LayoutPreference,
  type ResolvedLayout,
} from "../model/workspaceState";

interface SeanceGraphProps {
  elements: CytoscapeElements;
  mode: ViewMode;
  scope: GraphScope;
  hasEntries: boolean;
  selectedEntryId: string | null;
  selectedId: string | null;
  focusRequest: { id: string; nonce: number } | null;
  fitNonce: number;
  reducedMotion: boolean;
  leftOpen: boolean;
  rightOpen: boolean;
  canvasExpanded: boolean;
  onChangeScope: (scope: GraphScope) => void;
  onToggleLeft: () => void;
  onToggleRight: () => void;
  onToggleExpand: () => void;
  onSelectNode: (nodeId: string) => void;
  onSelectEdge: (edgeId: string) => void;
  onClearSelection: () => void;
}

interface HoverInfo {
  kind: "node" | "edge";
  badge: string;
  title: string;
  meta: string;
}

const GRAPH_STYLES: StylesheetStyle[] = [
  {
    selector: "node",
    style: {
      label: "data(label)",
      "font-size": 11,
      "min-zoomed-font-size": 7,
      "font-family": "ui-monospace, SFMono-Regular, Menlo, Consolas, monospace",
      color: "#eef2f7",
      "text-valign": "bottom",
      "text-margin-y": 6,
      "text-max-width": "150px",
      "text-wrap": "ellipsis",
      "text-background-color": "#0a0e17",
      "text-background-opacity": 0.88,
      "text-background-padding": "3px",
      "text-background-shape": "roundrectangle",
      "background-color": "#1e293b",
      "border-color": "#64748b",
      "border-width": 1.5,
      width: 28,
      height: 28,
    },
  },
  {
    selector: "node.node-entry",
    style: {
      shape: "round-rectangle",
      "background-color": "#451a03",
      "border-color": "#f59e0b",
      "border-width": 2.5,
      "min-zoomed-font-size": 0,
      "font-weight": "bold",
      width: 38,
      height: 30,
      color: "#fef3c7",
    },
  },
  {
    selector: "node.role-service",
    style: {
      "background-color": "#1e293b",
      "border-color": "#38bdf8",
    },
  },
  {
    selector: "node.role-dao",
    style: {
      "background-color": "#172554",
      "border-color": "#60a5fa",
    },
  },
  {
    selector: "node.node-external, node.role-db",
    style: {
      shape: "barrel",
      "background-color": "#064e3b",
      "border-color": "#34d399",
      "border-width": 2,
      width: 36,
      height: 30,
      color: "#d1fae5",
    },
  },
  {
    selector: "node.node-bean",
    style: {
      shape: "round-tag",
      "background-color": "#2e1065",
      "border-color": "#a78bfa",
      width: 30,
      height: 24,
    },
  },
  {
    selector: "node.node-generated",
    style: {
      "border-style": "dashed",
      "border-color": "#fbbf24",
    },
  },
  {
    selector: "node.node-ghost",
    style: {
      shape: "diamond",
      "background-color": "#3b0764",
      "background-opacity": 0.52,
      "border-color": "#fb7185",
      "border-style": "dashed",
      "border-width": 2,
      "min-zoomed-font-size": 0,
      color: "#fecdd3",
      width: 34,
      height: 34,
    },
  },
  {
    selector: "node.node-in-card",
    style: {
      "underlay-color": "#f59e0b",
      "underlay-opacity": 0.16,
      "underlay-padding": 5,
    },
  },
  {
    selector: "node.is-hovered",
    style: {
      "min-zoomed-font-size": 0,
      "border-color": "#fde68a",
      "border-width": 2.5,
      "z-index": 20,
    },
  },
  {
    selector: "node:selected",
    style: {
      "min-zoomed-font-size": 0,
      "border-color": "#fde68a",
      "border-width": 3,
      "underlay-color": "#f59e0b",
      "underlay-opacity": 0.35,
      "underlay-padding": 7,
      "z-index": 30,
    },
  },
  {
    selector: "edge",
    style: {
      width: 2,
      "curve-style": "bezier",
      "target-arrow-shape": "triangle",
      "arrow-scale": 0.9,
      opacity: (ele: EdgeSingular) => Number(ele.data("opacity") ?? 0.8),
      "line-color": "#94a3b8",
      "target-arrow-color": "#94a3b8",
    },
  },
  {
    selector: "edge.edge-confirmed",
    style: {
      "line-style": "solid",
      width: 2.5,
      "line-color": "#34d399",
      "target-arrow-color": "#34d399",
    },
  },
  {
    selector: "edge.edge-predicted",
    style: {
      "line-style": "dashed",
      "line-dash-pattern": [8, 4],
      "line-color": "#fbbf24",
      "target-arrow-color": "#fbbf24",
    },
  },
  {
    selector: "edge.edge-predicted.edge-wiring",
    style: {
      "line-color": "#a78bfa",
      "target-arrow-color": "#a78bfa",
    },
  },
  {
    selector: "edge.edge-candidate",
    style: {
      "line-style": "dotted",
      "line-color": "#cbd5e1",
      "target-arrow-color": "#cbd5e1",
    },
  },
  {
    selector: "edge.edge-phantom",
    style: {
      "line-style": "solid",
      width: 2.5,
      "line-color": "#4ade80",
      "target-arrow-color": "#4ade80",
      "underlay-color": "#22c55e",
      "underlay-opacity": 0.32,
      "underlay-padding": 4,
    },
  },
  {
    selector: "edge.edge-unresolved",
    style: {
      "line-style": "dashed",
      "line-dash-pattern": [4, 7],
      width: 2.5,
      "line-color": "#fb7185",
      "target-arrow-color": "#fb7185",
      "target-arrow-shape": "tee",
    },
  },
  {
    selector: "edge.edge-revealed",
    style: {
      width: 3.5,
      "underlay-color": "#34d399",
      "underlay-opacity": 0.42,
      "underlay-padding": 5,
    },
  },
  {
    selector: "edge.is-hovered",
    style: {
      width: 3.5,
      opacity: 1,
      "z-index": 20,
    },
  },
  {
    selector: "edge:selected",
    style: {
      width: 4,
      "line-color": "#fef08a",
      "target-arrow-color": "#fef08a",
      opacity: 1,
      "z-index": 30,
    },
  },
];

export function SeanceGraph({
  elements,
  mode,
  scope,
  hasEntries,
  selectedEntryId,
  selectedId,
  focusRequest,
  fitNonce,
  reducedMotion,
  leftOpen,
  rightOpen,
  canvasExpanded,
  onChangeScope,
  onToggleLeft,
  onToggleRight,
  onToggleExpand,
  onSelectNode,
  onSelectEdge,
  onClearSelection,
}: SeanceGraphProps) {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const cyRef = useRef<Core | null>(null);
  const prevModeRef = useRef<ViewMode>(mode);
  const pendingFocusRef = useRef<string | null>(null);
  const [layoutPref, setLayoutPref] = useState<LayoutPreference>("auto");
  const [legendOpen, setLegendOpen] = useState(true);
  const [hoverInfo, setHoverInfo] = useState<HoverInfo | null>(null);

  const resolvedLayout: ResolvedLayout = resolveGraphLayout(
    layoutPref,
    scope,
    elements.nodes.length,
  );

  const callbacksRef = useRef({ onSelectNode, onSelectEdge, onClearSelection });
  callbacksRef.current = { onSelectNode, onSelectEdge, onClearSelection };

  function focusElement(cy: Core, targetId: string, instant: boolean) {
    const target = cy.getElementById(targetId);
    if (target.length === 0) return;
    cy.elements().unselect();
    target.select();
    const minReadableZoom = Math.max(cy.zoom(), 0.9);
    if (instant) {
      if (cy.zoom() < 0.85) {
        const bb = target.boundingBox();
        cy.zoom({
          level: minReadableZoom,
          position: { x: (bb.x1 + bb.x2) / 2, y: (bb.y1 + bb.y2) / 2 },
        });
      }
      cy.center(target);
    } else {
      cy.animate({
        center: { eles: target },
        zoom: cy.zoom() < 0.85 ? minReadableZoom : cy.zoom(),
        duration: 240,
      });
    }
  }

  useEffect(() => {
    const container = containerRef.current;
    if (!container) return;

    const cy = cytoscape({
      container,
      elements: [],
      style: GRAPH_STYLES,
      wheelSensitivity: 0.25,
      minZoom: 0.15,
      maxZoom: 3.0,
    });

    cy.on("tap", "node", (event) => {
      callbacksRef.current.onSelectNode(event.target.id());
    });
    cy.on("tap", "edge", (event) => {
      callbacksRef.current.onSelectEdge(event.target.id());
    });
    cy.on("tap", (event) => {
      if (event.target === cy) {
        callbacksRef.current.onClearSelection();
      }
    });

    cy.on("mouseover", "node", (event) => {
      const node = event.target as NodeSingular;
      node.addClass("is-hovered");
      setHoverInfo({
        kind: "node",
        badge: String(node.data("role") || node.data("kind") || "NODE"),
        title: String(node.data("label") || node.id()),
        meta: node.data("isGhost")
          ? "Unresolved dynamic site · click for details"
          : "Click to inspect edges & evidence",
      });
    });
    cy.on("mouseout", "node", (event) => {
      (event.target as NodeSingular).removeClass("is-hovered");
      setHoverInfo(null);
    });

    cy.on("mouseover", "edge", (event) => {
      const edge = event.target as EdgeSingular;
      edge.addClass("is-hovered");
      const srcLabel = String(edge.source().data("label") || edge.source().id());
      const tgtLabel = String(edge.target().data("label") || edge.target().id());
      const confPct = Math.round(Number(edge.data("confidence") ?? 0) * 100);
      setHoverInfo({
        kind: "edge",
        badge: String(edge.data("status") || "EDGE"),
        title: `${srcLabel} → ${tgtLabel}`,
        meta: `${edge.data("provenanceLabel")} · ${confPct}% conf · click for evidence`,
      });
    });
    cy.on("mouseout", "edge", (event) => {
      (event.target as EdgeSingular).removeClass("is-hovered");
      setHoverInfo(null);
    });

    cyRef.current = cy;

    let rafId = 0;
    const resizeObserver =
      typeof ResizeObserver !== "undefined"
        ? new ResizeObserver(() => {
            cancelAnimationFrame(rafId);
            rafId = requestAnimationFrame(() => {
              if (!cyRef.current) return;
              cyRef.current.resize();
            });
          })
        : null;
    resizeObserver?.observe(container);

    return () => {
      cancelAnimationFrame(rafId);
      resizeObserver?.disconnect();
      cy.destroy();
      cyRef.current = null;
    };
  }, []);

  // Re-fit smoothly whenever panels collapse or expand so the graph fills the new canvas size.
  useEffect(() => {
    const cy = cyRef.current;
    if (!cy || cy.elements().length === 0) return;
    const timer = window.setTimeout(() => {
      if (!cyRef.current) return;
      cyRef.current.resize();
      cyRef.current.fit(undefined, 40);
    }, 180);
    return () => window.clearTimeout(timer);
  }, [leftOpen, rightOpen]);

  useEffect(() => {
    const cy = cyRef.current;
    if (!cy) return;

    const revealedFromAst = prevModeRef.current === "AST_ONLY" && mode === "GHOST_MAP";
    prevModeRef.current = mode;

    cy.batch(() => {
      cy.elements().remove();
      cy.add([...elements.nodes, ...elements.edges]);
    });

    const hasRootNode =
      selectedEntryId !== null && cy.getElementById(selectedEntryId).length > 0;

    let layoutOptions: cytoscape.LayoutOptions;
    if (resolvedLayout === "flow") {
      layoutOptions = {
        name: "breadthfirst",
        directed: true,
        roots: hasRootNode && scope === "ENTRY" ? [selectedEntryId!] : undefined,
        avoidOverlap: true,
        padding: 48,
        spacingFactor: elements.nodes.length <= 15 ? 1.45 : 1.2,
        animate: !reducedMotion,
        animationDuration: reducedMotion ? 0 : 240,
      };
    } else if (resolvedLayout === "grid") {
      layoutOptions = {
        name: "breadthfirst",
        directed: true,
        grid: true,
        avoidOverlap: true,
        padding: 44,
        spacingFactor: 1.2,
        animate: !reducedMotion,
        animationDuration: reducedMotion ? 0 : 240,
      };
    } else {
      layoutOptions = {
        name: "cose",
        padding: 44,
        fit: true,
        animate: !reducedMotion,
        animationDuration: reducedMotion ? 0 : 320,
        nodeRepulsion: () => 9500,
        idealEdgeLength: () => 92,
        gravity: 0.35,
        componentSpacing: 72,
      };
    }

    const layout = cy.layout(layoutOptions);
    layout.one("layoutstop", () => {
      if (!cyRef.current) return;
      if (pendingFocusRef.current) {
        const pendingId = pendingFocusRef.current;
        pendingFocusRef.current = null;
        focusElement(cyRef.current, pendingId, reducedMotion);
      } else {
        cyRef.current.fit(undefined, 44);
      }
    });
    layout.run();

    if (revealedFromAst) {
      const missed = cy.edges(".edge-missed-by-ast");
      missed.addClass("edge-revealed");
      if (!reducedMotion) {
        missed.style("opacity", 0.05);
        missed.forEach((edge) => {
          const targetOpacity = Number(edge.data("opacity")) || 0.85;
          edge.animate(
            { style: { opacity: targetOpacity } },
            { duration: 550, easing: "ease-out-cubic" },
          );
        });
      }
      const timer = window.setTimeout(() => {
        if (cyRef.current) {
          cyRef.current.edges(".edge-revealed").removeClass("edge-revealed");
        }
      }, reducedMotion ? 1600 : 1800);
      return () => window.clearTimeout(timer);
    }
  }, [elements, resolvedLayout, mode, scope, selectedEntryId, reducedMotion]);

  useEffect(() => {
    const cy = cyRef.current;
    if (!cy) return;
    cy.elements().unselect();
    if (selectedId) {
      const target = cy.getElementById(selectedId);
      if (target.length > 0) {
        target.select();
      }
    }
  }, [selectedId, elements]);

  useEffect(() => {
    const cy = cyRef.current;
    if (!cy || !focusRequest) return;
    const target = cy.getElementById(focusRequest.id);
    if (target.length === 0) {
      pendingFocusRef.current = focusRequest.id;
      return;
    }
    pendingFocusRef.current = null;
    focusElement(cy, focusRequest.id, reducedMotion);
  }, [focusRequest, reducedMotion]);

  useEffect(() => {
    if (fitNonce === 0) return;
    cyRef.current?.fit(undefined, 44);
  }, [fitNonce]);

  const handleFit = () => {
    cyRef.current?.fit(undefined, 44);
  };

  const handleZoom = (factor: number) => {
    const cy = cyRef.current;
    if (!cy) return;
    cy.zoom({
      level: cy.zoom() * factor,
      renderedPosition: { x: cy.width() / 2, y: cy.height() / 2 },
    });
  };

  const autoLabel =
    resolvedLayout === "flow" ? "Auto (Flow)" : "Auto (Cluster)";

  return (
    <section className="pane graph-pane" aria-label="Call and wiring graph">
      <div className="graph-toolbar">
        <div className="graph-toolbar-left">
          {!leftOpen && (
            <button
              type="button"
              className="btn-panel-toggle"
              onClick={onToggleLeft}
              title="Show Entries & Report panel (shortcut: [)"
            >
              ☰ Entries
            </button>
          )}

          {hasEntries && (
            <div
              className="scope-toggle"
              role="group"
              aria-label="Graph scope"
            >
              <button
                type="button"
                aria-pressed={scope === "ENTRY"}
                className={`scope-btn${scope === "ENTRY" ? " is-active" : ""}`}
                onClick={() => onChangeScope("ENTRY")}
                title="Focus the canvas on the selected entry point's call flow"
              >
                Selected entry
              </button>
              <button
                type="button"
                aria-pressed={scope === "ALL"}
                className={`scope-btn${scope === "ALL" ? " is-active" : ""}`}
                onClick={() => onChangeScope("ALL")}
                title="Show the entire repository call and wiring graph"
              >
                Full graph
              </button>
            </div>
          )}

          <div className="graph-counts" role="status" aria-live="polite">
            <span className="count-summary">
              <strong>{elements.stats.visibleNodes}</strong> nodes ·{" "}
              <strong>{elements.stats.visibleEdges}</strong> edges
            </span>
            {mode === "AST_ONLY" ? (
              <span className="pill pill-alert">
                {elements.stats.missedByAstEdges} hidden in AST-only
              </span>
            ) : (
              <span className="pill pill-ecto">
                +{elements.stats.missedByAstEdges} beyond AST
              </span>
            )}
          </div>
        </div>

        <div className="graph-actions">
          <label className="sr-only" htmlFor="layout-select">
            Graph layout
          </label>
          <select
            id="layout-select"
            className="control-select control-select-compact"
            value={layoutPref}
            onChange={(event) => setLayoutPref(event.target.value as LayoutPreference)}
            title="Choose graph layout algorithm"
          >
            <option value="auto">{autoLabel}</option>
            <option value="flow">Flow (top-down)</option>
            <option value="cluster">Force cluster</option>
            <option value="grid">Layered grid</option>
          </select>

          <div className="zoom-group" role="group" aria-label="Canvas zoom controls">
            <button
              type="button"
              className="btn-icon-text"
              onClick={handleFit}
              title="Fit graph to view (shortcut: 0)"
            >
              Fit
            </button>
            <button
              type="button"
              className="btn-icon-only"
              aria-label="Zoom in"
              title="Zoom in"
              onClick={() => handleZoom(1.22)}
            >
              +
            </button>
            <button
              type="button"
              className="btn-icon-only"
              aria-label="Zoom out"
              title="Zoom out"
              onClick={() => handleZoom(0.82)}
            >
              −
            </button>
          </div>

          <button
            type="button"
            className={`btn-ghost btn-expand${canvasExpanded ? " is-active-btn" : ""}`}
            aria-pressed={canvasExpanded}
            onClick={onToggleExpand}
            title={
              canvasExpanded
                ? "Restore side panels (shortcut: F)"
                : "Expand graph full-width by collapsing both side panels (shortcut: F)"
            }
          >
            {canvasExpanded ? "⤡ Exit expand" : "⤢ Expand"}
          </button>

          {!rightOpen && (
            <button
              type="button"
              className="btn-panel-toggle"
              onClick={onToggleRight}
              title="Show Inspector panel (shortcut: ])"
            >
              Inspector ☰
            </button>
          )}
        </div>
      </div>

      <div className="graph-canvas-wrap">
        <div ref={containerRef} className="graph-canvas" />

        {elements.stats.visibleEdges === 0 && (
          <div className="graph-empty-banner">
            {mode === "AST_ONLY" ? (
              <>
                <strong>AST-only (L1) saw 0 edges in this view.</strong>
                <p>
                  Switch to <strong>Ghost Map (4 layers)</strong> in the top bar to reveal
                  bytecode, Spring wiring, and runtime edges.
                </p>
              </>
            ) : (
              <>
                <strong>No edges match the current view.</strong>
                <p>
                  Try switching to <strong>Full graph</strong> or lowering minimum confidence in{" "}
                  <strong>Filters</strong>.
                </p>
              </>
            )}
          </div>
        )}

        <div className="canvas-overlay-bottom">
          <div className="legend-overlay" aria-label="Edge style legend">
            <button
              type="button"
              className="legend-toggle-btn"
              aria-expanded={legendOpen}
              onClick={() => setLegendOpen((open) => !open)}
              title="Toggle edge style legend"
            >
              Legend {legendOpen ? "▾" : "▸"}
            </button>
            {legendOpen && (
              <div className="legend-items">
                <span className="legend-item">
                  <span className="swatch swatch-confirmed" /> Confirmed
                </span>
                <span className="legend-item">
                  <span className="swatch swatch-predicted" /> Predicted / Wiring
                </span>
                <span className="legend-item">
                  <span className="swatch swatch-candidate" /> Candidate
                </span>
                <span className="legend-item">
                  <span className="swatch swatch-phantom" /> Phantom
                </span>
                <span className="legend-item">
                  <span className="swatch swatch-unresolved" /> Unresolved
                </span>
                <span className="legend-sep" aria-hidden="true">
                  ·
                </span>
                <span className="legend-note">Opacity = confidence</span>
              </div>
            )}
          </div>

          {hoverInfo && (
            <div className="hover-pill" aria-live="polite">
              <span className="hover-badge">{hoverInfo.badge}</span>
              <span className="hover-title">{hoverInfo.title}</span>
              <span className="hover-meta">{hoverInfo.meta}</span>
            </div>
          )}
        </div>
      </div>
    </section>
  );
}
