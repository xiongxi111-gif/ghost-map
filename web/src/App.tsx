import { useEffect, useMemo, useRef, useState, type ChangeEvent } from "react";
import { EntrySidebar } from "./components/EntrySidebar";
import { EvidencePanel, type DetailTab } from "./components/EvidencePanel";
import { FiltersPopover } from "./components/FiltersPopover";
import { HelpModal } from "./components/HelpModal";
import { SeanceGraph } from "./components/SeanceGraph";
import type { GraphScope, Snapshot, TransactionCard, ViewMode } from "./model/types";
import {
  computeModeDiff,
  extractEntryList,
  toCytoscapeElements,
} from "./model/viewModel";
import {
  DEFAULT_FILTER_VALUES,
  createInitialPanelsState,
  isCanvasExpanded,
  openLeftTab,
  openRightPanel,
  resolveDefaultScope,
  toggleExpandCanvas,
  toggleLeftPanel,
  toggleRightPanel,
  type GraphFilterValues,
  type WorkspacePanelsState,
} from "./model/workspaceState";

const DEFAULT_TARGETS_URL = "./data/targets.json";
const DEFAULT_SNAPSHOT_URL = "./data/haunted-house.ghostmap.json";
const DEFAULT_CARDS_URL = "./data/haunted-house.cards.json";
const QUICKSTART_STORAGE_KEY = "ghostmap.quickstart.dismissed.v1";

interface DemoTarget {
  id: string;
  label: string;
  description: string;
  snapshot: string;
  cards?: string;
  repo?: string;
  commit?: string;
}

interface TargetsManifest {
  defaultTarget: string;
  targets: DemoTarget[];
}

function readQuickStartDismissed(): boolean {
  try {
    return typeof window !== "undefined" &&
      window.localStorage?.getItem(QUICKSTART_STORAGE_KEY) === "1";
  } catch {
    return false;
  }
}

export function App() {
  const [targets, setTargets] = useState<DemoTarget[]>([]);
  const [activeTargetId, setActiveTargetId] = useState<string>("haunted-house");
  const [snapshot, setSnapshot] = useState<Snapshot | null>(null);
  const [cards, setCards] = useState<TransactionCard[]>([]);
  const [sourceLabel, setSourceLabel] = useState<string>("haunted-house (4-layer)");
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const [mode, setMode] = useState<ViewMode>("GHOST_MAP");
  const [scope, setScope] = useState<GraphScope>("ENTRY");
  const [filters, setFilters] = useState<GraphFilterValues>(DEFAULT_FILTER_VALUES);

  const [panels, setPanels] = useState<WorkspacePanelsState>(() =>
    createInitialPanelsState(
      typeof window !== "undefined" ? window.innerWidth : undefined,
    ),
  );
  const [filtersOpen, setFiltersOpen] = useState(false);
  const [helpOpen, setHelpOpen] = useState(false);
  const [quickStartDismissed, setQuickStartDismissed] = useState<boolean>(
    readQuickStartDismissed,
  );

  const [selectedEntryId, setSelectedEntryId] = useState<string | null>(null);
  const [selectedNodeId, setSelectedNodeId] = useState<string | null>(null);
  const [selectedEdgeId, setSelectedEdgeId] = useState<string | null>(null);
  const [activeTab, setActiveTab] = useState<DetailTab>("CARD");
  const [focusRequest, setFocusRequest] = useState<{ id: string; nonce: number } | null>(null);
  const [fitNonce, setFitNonce] = useState(0);

  const [reducedMotion, setReducedMotion] = useState<boolean>(() =>
    typeof window !== "undefined" &&
    typeof window.matchMedia === "function" &&
    window.matchMedia("(prefers-reduced-motion: reduce)").matches,
  );
  const fileInputRef = useRef<HTMLInputElement | null>(null);

  useEffect(() => {
    if (typeof window === "undefined" || typeof window.matchMedia !== "function") return;
    const media = window.matchMedia("(prefers-reduced-motion: reduce)");
    const listener = (event: MediaQueryListEvent) => setReducedMotion(event.matches);
    media.addEventListener("change", listener);
    return () => media.removeEventListener("change", listener);
  }, []);

  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.metaKey || event.ctrlKey || event.altKey) return;
      const target = event.target as HTMLElement | null;
      const tag = target?.tagName?.toLowerCase();
      if (tag === "input" || tag === "textarea" || tag === "select" || target?.isContentEditable) {
        return;
      }

      if (event.key === "[") {
        event.preventDefault();
        setPanels((prev) => toggleLeftPanel(prev));
      } else if (event.key === "]") {
        event.preventDefault();
        setPanels((prev) => toggleRightPanel(prev));
      } else if (event.key === "f" || event.key === "F") {
        event.preventDefault();
        setPanels((prev) => toggleExpandCanvas(prev));
      } else if (event.key === "0") {
        event.preventDefault();
        setFitNonce((n) => n + 1);
      } else if (event.key === "?") {
        event.preventDefault();
        setHelpOpen((open) => !open);
      } else if (event.key === "Escape") {
        if (helpOpen) {
          setHelpOpen(false);
        } else if (filtersOpen) {
          setFiltersOpen(false);
        } else {
          setSelectedNodeId(null);
          setSelectedEdgeId(null);
        }
      }
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [helpOpen, filtersOpen]);

  async function fetchTarget(
    snapUrl: string,
    cardsUrl: string | undefined,
    label: string,
    targetId: string,
    isCancelled?: () => boolean,
  ) {
    setLoading(true);
    setError(null);
    try {
      const snapResponse = await fetch(snapUrl);
      if (!snapResponse.ok) {
        throw new Error(`Failed to fetch snapshot (${snapResponse.status}): ${snapUrl}`);
      }
      const loadedSnapshot = (await snapResponse.json()) as Snapshot;

      let loadedCards: TransactionCard[] = [];
      if (cardsUrl) {
        const cardsResponse = await fetch(cardsUrl);
        if (cardsResponse.ok) {
          const parsed = await cardsResponse.json();
          if (Array.isArray(parsed)) {
            loadedCards = parsed as TransactionCard[];
          }
        }
      }
      if (isCancelled?.()) return;
      setActiveTargetId(targetId);
      applyLoadedData(loadedSnapshot, loadedCards, label);
    } catch (err) {
      if (!isCancelled?.()) {
        setError(err instanceof Error ? err.message : String(err));
      }
    } finally {
      if (!isCancelled?.()) {
        setLoading(false);
      }
    }
  }

  useEffect(() => {
    let cancelled = false;
    async function loadInitial() {
      const params = new URLSearchParams(window.location.search);
      const customSnap = params.get("snapshot");
      const customCards = params.get("cards") ?? undefined;
      const requestedTarget = params.get("target");

      let manifestTargets: DemoTarget[] = [];
      let defaultId = "haunted-house";
      try {
        const res = await fetch(DEFAULT_TARGETS_URL);
        if (res.ok) {
          const manifest = (await res.json()) as TargetsManifest;
          if (Array.isArray(manifest.targets) && manifest.targets.length > 0) {
            manifestTargets = manifest.targets;
            defaultId = manifest.defaultTarget || manifest.targets[0].id;
            if (!cancelled) {
              setTargets(manifestTargets);
            }
          }
        }
      } catch {
        // Fallback to single bundled haunted-house snapshot.
      }

      if (customSnap) {
        await fetchTarget(
          customSnap,
          customCards,
          customSnap.split("/").pop() ?? "custom snapshot",
          "custom",
          () => cancelled,
        );
        return;
      }

      const chosen =
        manifestTargets.find((item) => item.id === requestedTarget) ??
        manifestTargets.find((item) => item.id === defaultId) ??
        manifestTargets[0];

      if (chosen) {
        await fetchTarget(chosen.snapshot, chosen.cards, chosen.label, chosen.id, () => cancelled);
      } else {
        await fetchTarget(
          DEFAULT_SNAPSHOT_URL,
          DEFAULT_CARDS_URL,
          "haunted-house.ghostmap.json",
          "haunted-house",
          () => cancelled,
        );
      }
    }
    loadInitial();
    return () => {
      cancelled = true;
    };
  }, []);

  function handleSelectDemoTarget(targetId: string) {
    const target = targets.find((item) => item.id === targetId);
    if (!target) return;
    const nextUrl = new URL(window.location.href);
    nextUrl.searchParams.set("target", target.id);
    nextUrl.searchParams.delete("snapshot");
    nextUrl.searchParams.delete("cards");
    window.history.replaceState(null, "", nextUrl.toString());
    void fetchTarget(target.snapshot, target.cards, target.label, target.id);
  }

  function applyLoadedData(nextSnapshot: Snapshot, nextCards: TransactionCard[], label: string) {
    setSnapshot(nextSnapshot);
    setCards(nextCards);
    setSourceLabel(label);
    const list = extractEntryList(nextSnapshot, nextCards);
    const firstEntry = list[0]?.id ?? null;
    setSelectedEntryId(firstEntry);
    setScope(resolveDefaultScope(list.length));
    setSelectedNodeId(null);
    setSelectedEdgeId(null);
    setActiveTab("CARD");
  }

  const activeTarget = useMemo(
    () => targets.find((item) => item.id === activeTargetId) ?? null,
    [targets, activeTargetId],
  );

  const entries = useMemo(
    () => (snapshot ? extractEntryList(snapshot, cards) : []),
    [snapshot, cards],
  );

  const selectedCard = useMemo(
    () => cards.find((card) => card.entry.nodeId === selectedEntryId) ?? null,
    [cards, selectedEntryId],
  );

  const elements = useMemo(() => {
    if (!snapshot) return null;
    return toCytoscapeElements(snapshot, {
      mode,
      scope,
      selectedEntryId,
      selectedCard,
      includeTests: filters.includeTests,
      includeStructural: filters.includeStructural,
      minConfidence: filters.minConfidence,
    });
  }, [snapshot, mode, scope, selectedEntryId, selectedCard, filters]);

  const modeDiff = useMemo(() => {
    if (!snapshot) return null;
    return computeModeDiff(snapshot, {
      includeTests: filters.includeTests,
      includeStructural: filters.includeStructural,
      minConfidence: filters.minConfidence,
    });
  }, [snapshot, filters]);

  const selectedNode = useMemo(
    () => (snapshot && selectedNodeId ? snapshot.nodes.find((n) => n.id === selectedNodeId) ?? null : null),
    [snapshot, selectedNodeId],
  );

  const selectedEdge = useMemo(
    () => (snapshot && selectedEdgeId ? snapshot.edges.find((e) => e.id === selectedEdgeId) ?? null : null),
    [snapshot, selectedEdgeId],
  );

  const handleSelectEntry = (entryId: string) => {
    setSelectedEntryId(entryId);
    setSelectedNodeId(entryId);
    setSelectedEdgeId(null);
    setActiveTab("CARD");
    setFocusRequest({ id: entryId, nonce: Date.now() });
  };

  const handleSelectNode = (nodeId: string) => {
    setPanels((prev) => openRightPanel(prev));
    if (nodeId.startsWith("ghost:") && snapshot) {
      const siteId = nodeId.slice("ghost:".length);
      const unresolved = snapshot.edges.find(
        (edge) => edge.status === "UNRESOLVED" && (edge.site === siteId || edge.from === siteId),
      );
      if (unresolved) {
        setSelectedEdgeId(unresolved.id);
        setSelectedNodeId(null);
        setActiveTab("EVIDENCE");
        return;
      }
    }
    setSelectedNodeId(nodeId);
    setSelectedEdgeId(null);
    setActiveTab("EVIDENCE");
  };

  const handleSelectEdge = (edgeId: string) => {
    setPanels((prev) => openRightPanel(prev));
    setSelectedEdgeId(edgeId);
    setSelectedNodeId(null);
    setActiveTab("EVIDENCE");
  };

  const handleFocusNode = (nodeId: string) => {
    if (nodeId.startsWith("ghost:") && mode === "AST_ONLY") {
      setMode("GHOST_MAP");
    }
    if (elements && !elements.nodes.some((el) => el.data.id === nodeId) && scope === "ENTRY") {
      setScope("ALL");
    }
    setSelectedNodeId(nodeId);
    setSelectedEdgeId(null);
    setFocusRequest({ id: nodeId, nonce: Date.now() });
  };

  const handleFocusEdge = (edgeId: string) => {
    if (snapshot) {
      const edge = snapshot.edges.find((e) => e.id === edgeId);
      if (edge && !edge.provenance.includes("AST") && mode === "AST_ONLY") {
        setMode("GHOST_MAP");
      }
      if (elements && !elements.edges.some((el) => el.data.id === edgeId) && scope === "ENTRY") {
        setScope("ALL");
      }
    }
    setSelectedEdgeId(edgeId);
    setSelectedNodeId(null);
    setActiveTab("EVIDENCE");
    setFocusRequest({ id: edgeId, nonce: Date.now() });
  };

  const handleFileUpload = async (event: ChangeEvent<HTMLInputElement>) => {
    const file = event.target.files?.[0];
    if (!file) return;
    try {
      const text = await file.text();
      const parsed = JSON.parse(text) as Snapshot;
      if (!parsed || !Array.isArray(parsed.nodes) || !Array.isArray(parsed.edges)) {
        throw new Error("File is not a valid ghostmap.snapshot/v1 JSON document.");
      }
      setError(null);
      setActiveTargetId("custom");
      applyLoadedData(parsed, [], file.name);
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      event.target.value = "";
    }
  };

  const handleDismissQuickStart = () => {
    setQuickStartDismissed(true);
    try {
      window.localStorage?.setItem(QUICKSTART_STORAGE_KEY, "1");
    } catch {
      // Ignore storage failures in restricted browsing modes.
    }
  };

  if (loading) {
    return (
      <main className="status-screen">
        <h1>Ghost Map · Séance Room</h1>
        <p className="muted">Summoning snapshot and transaction cards…</p>
      </main>
    );
  }

  if (error || !snapshot || !elements || !modeDiff) {
    return (
      <main className="status-screen">
        <h1>Ghost Map · Séance Room</h1>
        <p className="text-gap">{error ?? "Snapshot could not be loaded."}</p>
      </main>
    );
  }

  const canvasExpanded = isCanvasExpanded(panels);
  const workspaceClass = [
    "seance-workspace",
    panels.leftOpen ? "has-left" : "left-collapsed",
    panels.rightOpen ? "has-right" : "right-collapsed",
  ].join(" ");

  return (
    <div className={`seance-shell${reducedMotion ? " reduced-motion" : ""}`}>
      <header className="top-bar">
        <div className="top-bar-left">
          <div className="brand-title">
            <span className="candle-dot" aria-hidden="true" />
            <h1>Ghost Map</h1>
            <span className="brand-subtitle">Séance Room</span>
          </div>

          <div className="target-picker">
            {targets.length > 0 ? (
              <>
                <label className="sr-only" htmlFor="demo-target-select">
                  Demo codebase target
                </label>
                <select
                  id="demo-target-select"
                  className="control-select target-select"
                  value={activeTargetId}
                  title={activeTarget?.description ?? sourceLabel}
                  onChange={(event) => handleSelectDemoTarget(event.target.value)}
                >
                  {targets.map((target) => (
                    <option key={target.id} value={target.id}>
                      {target.label}
                    </option>
                  ))}
                  {activeTargetId === "custom" && (
                    <option value="custom">{sourceLabel}</option>
                  )}
                </select>
              </>
            ) : (
              <span className="pill">{sourceLabel}</span>
            )}
          </div>
        </div>

        <div className="top-bar-center">
          <div
            className="segmented-toggle"
            role="group"
            aria-label="Analysis comparison mode"
          >
            <button
              type="button"
              aria-pressed={mode === "AST_ONLY"}
              className={`seg-btn${mode === "AST_ONLY" ? " is-active-ast" : ""}`}
              onClick={() => setMode("AST_ONLY")}
              title="Show only edges visible to L1 source-text AST parsing (baseline)"
            >
              AST-only (L1)
            </button>
            <button
              type="button"
              aria-pressed={mode === "GHOST_MAP"}
              className={`seg-btn${mode === "GHOST_MAP" ? " is-active-ghost" : ""}`}
              onClick={() => setMode("GHOST_MAP")}
              title="Show all edges recovered by AST + Bytecode + Spring Wiring + Runtime"
            >
              Ghost Map (4 layers)
              <span className="delta-badge">+{modeDiff.missedByAstCount}</span>
            </button>
          </div>
        </div>

        <div className="top-bar-right">
          <input
            ref={fileInputRef}
            type="file"
            accept=".json,application/json"
            className="sr-only"
            onChange={handleFileUpload}
          />

          <FiltersPopover
            open={filtersOpen}
            snapshot={snapshot}
            targetDescription={activeTarget?.description}
            filters={filters}
            onToggleOpen={() => setFiltersOpen((open) => !open)}
            onClose={() => setFiltersOpen(false)}
            onChangeFilters={setFilters}
            onRequestFileUpload={() => fileInputRef.current?.click()}
          />

          <button
            type="button"
            className={`btn-ghost btn-help${helpOpen ? " is-active-btn" : ""}`}
            onClick={() => setHelpOpen(true)}
            title="How to use the Séance Room (shortcut: ?)"
          >
            ? Guide
          </button>
        </div>
      </header>

      {!quickStartDismissed && !canvasExpanded && (
        <div className="quickstart-strip" role="note" aria-label="Quick start guide">
          <div className="quickstart-steps">
            <span className="quickstart-label">Quick start</span>
            <span>
              <strong>1.</strong> Pick a target &amp; entry point
            </span>
            <span className="quickstart-sep" aria-hidden="true">
              →
            </span>
            <span>
              <strong>2.</strong> Flip <em>AST-only</em> vs <em>Ghost Map</em> to reveal hidden
              calls
            </span>
            <span className="quickstart-sep" aria-hidden="true">
              →
            </span>
            <span>
              <strong>3.</strong> Click any edge or hop to inspect layer evidence
            </span>
          </div>
          <div className="quickstart-actions">
            <button
              type="button"
              className="text-btn"
              onClick={() => setHelpOpen(true)}
            >
              Full guide
            </button>
            <button
              type="button"
              className="icon-btn icon-btn-xs"
              aria-label="Dismiss quick start bar"
              title="Dismiss quick start bar"
              onClick={handleDismissQuickStart}
            >
              ✕
            </button>
          </div>
        </div>
      )}

      <main className={workspaceClass}>
        {panels.leftOpen && (
          <EntrySidebar
            entries={entries}
            selectedEntryId={selectedEntryId}
            report={snapshot.report}
            modeDiff={modeDiff}
            activeTab={panels.leftTab}
            onChangeTab={(tab) => setPanels((prev) => openLeftTab(prev, tab))}
            onSelectEntry={handleSelectEntry}
            onCollapse={() => setPanels((prev) => toggleLeftPanel(prev))}
          />
        )}

        <SeanceGraph
          elements={elements}
          mode={mode}
          scope={scope}
          hasEntries={entries.length > 0}
          selectedEntryId={selectedEntryId}
          selectedId={selectedEdgeId ?? selectedNodeId}
          focusRequest={focusRequest}
          fitNonce={fitNonce}
          reducedMotion={reducedMotion}
          leftOpen={panels.leftOpen}
          rightOpen={panels.rightOpen}
          canvasExpanded={canvasExpanded}
          onChangeScope={setScope}
          onToggleLeft={() => setPanels((prev) => toggleLeftPanel(prev))}
          onToggleRight={() => setPanels((prev) => toggleRightPanel(prev))}
          onToggleExpand={() => setPanels((prev) => toggleExpandCanvas(prev))}
          onSelectNode={handleSelectNode}
          onSelectEdge={handleSelectEdge}
          onClearSelection={() => {
            setSelectedNodeId(null);
            setSelectedEdgeId(null);
          }}
        />

        {panels.rightOpen && (
          <EvidencePanel
            snapshot={snapshot}
            selectedCard={selectedCard}
            selectedEntryId={selectedEntryId}
            selectedNode={selectedNode}
            selectedEdge={selectedEdge}
            modeDiff={modeDiff}
            activeTab={activeTab}
            onChangeTab={setActiveTab}
            onFocusNode={handleFocusNode}
            onFocusEdge={handleFocusEdge}
            onCollapse={() => setPanels((prev) => toggleRightPanel(prev))}
          />
        )}
      </main>

      <HelpModal open={helpOpen} onClose={() => setHelpOpen(false)} />
    </div>
  );
}
