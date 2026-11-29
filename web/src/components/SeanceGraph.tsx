import { useEffect, useRef, useState } from "react";
import cytoscape, { type Core, type EdgeSingular, type StylesheetStyle } from "cytoscape";
import type { CytoscapeElements } from "../model/viewModel";
import type { ViewMode } from "../model/types";

interface SeanceGraphProps {
  elements: CytoscapeElements;
  mode: ViewMode;
  selectedId: string | null;
  focusRequest: { id: string; nonce: number } | null;
  reducedMotion: boolean;
  onSelectNode: (nodeId: string) => void;
  onSelectEdge: (edgeId: string) => void;
  onClearSelection: () => void;
}

type LayoutKind = "breadthfirst" | "cose";

const GRAPH_STYLES: StylesheetStyle[] = [
  {
    selector: "node",
    style: {
      label: "data(label)",
      "font-size": 11,
      "font-family": "ui-monospace, SFMono-Regular, Menlo, Consolas, monospace",
      color: "#eef2f7",
      "text-valign": "bottom",
      "text-margin-y": 6,
      "text-background-color": "#0b0f17",
      "text-background-opacity": 0.85,
      "text-background-padding": "2px",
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
      width: 34,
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
      width: 34,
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
      "background-opacity": 0.45,
      "border-color": "#fb7185",
      "border-style": "dashed",
      "border-width": 2,
      color: "#fecdd3",
      width: 32,
      height: 32,
    },
  },
  {
    selector: "node.node-in-card",
    style: {
      "underlay-color": "#f59e0b",
      "underlay-opacity": 0.18,
      "underlay-padding": 5,
    },
  },
  {
    selector: "node:selected",
    style: {
      "border-color": "#fde68a",
      "border-width": 3,
      "underlay-color": "#f59e0b",
      "underlay-opacity": 0.35,
      "underlay-padding": 7,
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
    selector: "edge:selected",
    style: {
      width: 4,
      "line-color": "#fef08a",
      "target-arrow-color": "#fef08a",
      opacity: 1,
    },
  },
];

export function SeanceGraph({
  elements,
  mode,
  selectedId,
  focusRequest,
  reducedMotion,
  onSelectNode,
  onSelectEdge,
  onClearSelection,
}: SeanceGraphProps) {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const cyRef = useRef<Core | null>(null);
  const prevModeRef = useRef<ViewMode>(mode);
  const [layoutKind, setLayoutKind] = useState<LayoutKind>("breadthfirst");

  const callbacksRef = useRef({ onSelectNode, onSelectEdge, onClearSelection });
  callbacksRef.current = { onSelectNode, onSelectEdge, onClearSelection };

  useEffect(() => {
    if (!containerRef.current) return;
    const cy = cytoscape({
      container: containerRef.current,
      elements: [],
      style: GRAPH_STYLES,
      wheelSensitivity: 0.25,
      minZoom: 0.2,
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

    cyRef.current = cy;
    return () => {
      cy.destroy();
      cyRef.current = null;
    };
  }, []);

  useEffect(() => {
    const cy = cyRef.current;
    if (!cy) return;

    const revealedFromAst = prevModeRef.current === "AST_ONLY" && mode === "GHOST_MAP";
    prevModeRef.current = mode;

    cy.batch(() => {
      cy.elements().remove();
      cy.add([...elements.nodes, ...elements.edges]);
    });

    const layoutOptions =
      layoutKind === "breadthfirst"
        ? {
            name: "breadthfirst" as const,
            directed: true,
            padding: 36,
            spacingFactor: 1.25,
            animate: !reducedMotion,
            animationDuration: reducedMotion ? 0 : 260,
          }
        : {
            name: "cose" as const,
            padding: 36,
            animate: !reducedMotion,
            animationDuration: reducedMotion ? 0 : 320,
            nodeRepulsion: () => 6000,
          };

    const layout = cy.layout(layoutOptions);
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
  }, [elements, layoutKind, mode, reducedMotion]);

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
    if (target.length === 0) return;
    cy.elements().unselect();
    target.select();
    if (reducedMotion) {
      cy.center(target);
    } else {
      cy.animate({ center: { eles: target }, duration: 240 });
    }
  }, [focusRequest, reducedMotion]);

  const handleFit = () => {
    cyRef.current?.fit(undefined, 36);
  };

  const handleZoom = (factor: number) => {
    const cy = cyRef.current;
    if (!cy) return;
    cy.zoom({
      level: cy.zoom() * factor,
      renderedPosition: { x: cy.width() / 2, y: cy.height() / 2 },
    });
  };

  return (
    <section className="pane graph-pane" aria-label="Call and wiring graph">
      <div className="graph-toolbar">
        <div className="graph-counts" role="status" aria-live="polite">
          <span>
            <strong>{elements.stats.visibleNodes}</strong> nodes
          </span>
          <span>
            <strong>{elements.stats.visibleEdges}</strong> edges shown
          </span>
          {mode === "AST_ONLY" ? (
            <span className="pill pill-alert">
              {elements.stats.missedByAstEdges} edges hidden (AST blind spot)
            </span>
          ) : (
            <span className="pill pill-ecto">
              +{elements.stats.missedByAstEdges} edges beyond AST
            </span>
          )}
        </div>
        <div className="graph-actions">
          <label className="sr-only" htmlFor="layout-select">
            Graph layout
          </label>
          <select
            id="layout-select"
            className="control-select"
            value={layoutKind}
            onChange={(event) => setLayoutKind(event.target.value as LayoutKind)}
          >
            <option value="breadthfirst">Layered flow</option>
            <option value="cose">Force layout</option>
          </select>
          <button type="button" className="btn-ghost" onClick={handleFit}>
            Fit
          </button>
          <button
            type="button"
            className="btn-ghost"
            aria-label="Zoom in"
            onClick={() => handleZoom(1.2)}
          >
            +
          </button>
          <button
            type="button"
            className="btn-ghost"
            aria-label="Zoom out"
            onClick={() => handleZoom(0.84)}
          >
            −
          </button>
        </div>
      </div>

      <div className="graph-canvas-wrap">
        <div ref={containerRef} className="graph-canvas" />
        {elements.stats.visibleEdges === 0 && (
          <div className="graph-empty-banner">
            {mode === "AST_ONLY"
              ? "AST-only mode found zero L1 edges in this view. Switch to Ghost Map to reveal bytecode, wiring, and runtime edges."
              : "No edges match the current filters. Lower minimum confidence or switch scope to Full graph."}
          </div>
        )}
      </div>

      <footer className="graph-legend" aria-label="Edge style legend">
        <span className="legend-item">
          <span className="swatch swatch-confirmed" /> Confirmed (solid)
        </span>
        <span className="legend-item">
          <span className="swatch swatch-predicted" /> Predicted / Wiring (dashed)
        </span>
        <span className="legend-item">
          <span className="swatch swatch-candidate" /> Candidate (dotted)
        </span>
        <span className="legend-item">
          <span className="swatch swatch-phantom" /> Phantom (runtime glow)
        </span>
        <span className="legend-item">
          <span className="swatch swatch-unresolved" /> Unresolved (ghost stroke)
        </span>
        <span className="legend-note">Opacity = confidence</span>
      </footer>
    </section>
  );
}
