import { useState } from "react";
import { buildGitHubLineUrl, evidenceLocation, formatLocationLabel } from "../model/githubLinks";
import type {
  CodeVersion,
  MissingCause,
  Snapshot,
  SnapshotEdge,
  SnapshotNode,
  SourceLocation,
  TransactionCard,
} from "../model/types";
import { shortId, shortNodeLabel, type ModeDiffSummary } from "../model/viewModel";

export type DetailTab = "CARD" | "EVIDENCE" | "MISSED";

interface EvidencePanelProps {
  snapshot: Snapshot;
  selectedCard: TransactionCard | null;
  selectedEntryId: string | null;
  selectedNode: SnapshotNode | null;
  selectedEdge: SnapshotEdge | null;
  modeDiff: ModeDiffSummary;
  activeTab: DetailTab;
  onChangeTab: (tab: DetailTab) => void;
  onFocusNode: (nodeId: string) => void;
  onFocusEdge: (edgeId: string) => void;
  onCollapse: () => void;
}

const CAUSE_LABELS: Record<MissingCause, string> = {
  AST_VISIBLE: "Visible to AST",
  LOMBOK_GENERATED: "Lombok / generated",
  SPRING_WIRING: "Spring XML / DI wiring",
  UNRESOLVED_SITE: "Unresolved dynamic site",
  RUNTIME_PHANTOM: "Runtime-only phantom",
  BYTECODE_ONLY: "Bytecode / virtual dispatch",
};

export function EvidencePanel({
  snapshot,
  selectedCard,
  selectedEntryId,
  selectedNode,
  selectedEdge,
  modeDiff,
  activeTab,
  onChangeTab,
  onFocusNode,
  onFocusEdge,
  onCollapse,
}: EvidencePanelProps) {
  const nodesById = new Map(snapshot.nodes.map((node) => [node.id, node]));

  return (
    <aside className="pane detail-pane" aria-label="Transaction card and evidence inspector">
      <div className="pane-top-bar">
        <div className="pane-tabs" role="tablist" aria-label="Inspector views">
          <button
            type="button"
            role="tab"
            aria-selected={activeTab === "CARD"}
            className={`tab-btn${activeTab === "CARD" ? " is-active" : ""}`}
            onClick={() => onChangeTab("CARD")}
          >
            Card
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={activeTab === "EVIDENCE"}
            className={`tab-btn${activeTab === "EVIDENCE" ? " is-active" : ""}`}
            onClick={() => onChangeTab("EVIDENCE")}
          >
            Evidence
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={activeTab === "MISSED"}
            className={`tab-btn${activeTab === "MISSED" ? " is-active" : ""}`}
            onClick={() => onChangeTab("MISSED")}
          >
            AST Missed <span className="tab-count">{modeDiff.missedByAstCount}</span>
          </button>
        </div>
        <button
          type="button"
          className="icon-btn"
          title="Collapse Inspector panel (shortcut: ])"
          aria-label="Collapse right panel"
          onClick={onCollapse}
        >
          »
        </button>
      </div>

      <div className="detail-body">
        {activeTab === "CARD" && (
          <CardView
            snapshot={snapshot}
            card={selectedCard}
            selectedEntryId={selectedEntryId}
            nodesById={nodesById}
            onFocusNode={onFocusNode}
            onFocusEdge={onFocusEdge}
          />
        )}

        {activeTab === "EVIDENCE" && (
          <SelectedEvidenceView
            snapshot={snapshot}
            selectedNode={selectedNode}
            selectedEdge={selectedEdge}
            nodesById={nodesById}
            onFocusNode={onFocusNode}
            onFocusEdge={onFocusEdge}
          />
        )}

        {activeTab === "MISSED" && (
          <AstMissedView
            modeDiff={modeDiff}
            onFocusEdge={onFocusEdge}
          />
        )}
      </div>
    </aside>
  );
}

function CardView({
  snapshot,
  card,
  selectedEntryId,
  nodesById,
  onFocusNode,
  onFocusEdge,
}: {
  snapshot: Snapshot;
  card: TransactionCard | null;
  selectedEntryId: string | null;
  nodesById: ReadonlyMap<string, SnapshotNode>;
  onFocusNode: (nodeId: string) => void;
  onFocusEdge: (edgeId: string) => void;
}) {
  if (!card) {
    const node = selectedEntryId ? nodesById.get(selectedEntryId) : undefined;
    const outgoing = selectedEntryId
      ? snapshot.edges.filter((edge) => edge.from === selectedEntryId)
      : [];
    return (
      <div className="card-section">
        <h3 className="card-title">{node ? shortNodeLabel(node, node.id) : "No entry selected"}</h3>
        <p className="panel-hint">
          No pre-built transaction card was bundled for this entry. Inspect its outgoing edges
          below or click any edge in the graph for layer evidence.
        </p>
        {node?.loc && (
          <GitHubLink codeVersion={snapshot.codeVersion} loc={node.loc} />
        )}
        <ul className="compact-edge-list">
          {outgoing.map((edge) => (
            <li key={edge.id}>
              <button
                type="button"
                className="link-row-btn"
                onClick={() => onFocusEdge(edge.id)}
              >
                <span className={`badge badge-status-${edge.status.toLowerCase()}`}>
                  {edge.status}
                </span>
                <span className="truncate-text">
                  {edge.to ? shortId(edge.to) : "? UNRESOLVED"}
                </span>
                <span className="muted">{Math.round(edge.confidence * 100)}%</span>
              </button>
            </li>
          ))}
        </ul>
      </div>
    );
  }

  return (
    <div className="card-section">
      <div className="card-head">
        <div className="card-head-top">
          <span className={`badge badge-kind-${card.entry.kind.toLowerCase()}`}>
            {card.entry.kind === "XML_MAPPING" ? "XML" : card.entry.kind}
          </span>
          <div className="version-strip">
            <code title={`Git commit ${card.codeVersion.commit}`}>
              {card.codeVersion.commit.slice(0, 7)}
            </code>
            {card.codeVersion.dirty && <span className="badge badge-gap">dirty</span>}
            <code title={card.snapshotId}>snap {card.snapshotId.slice(7, 13)}</code>
          </div>
        </div>
        <h3 className="card-title" title={card.entry.trigger}>
          {card.entry.trigger.includes(".")
            ? card.entry.trigger.split(".").slice(-1)[0]
            : card.entry.trigger}
        </h3>
      </div>

      <div className="card-summary-bar">
        <div className="card-metric">
          <strong>{card.summary.hopCount}</strong>
          <span>hops</span>
        </div>
        <div className="card-metric">
          <strong>{Math.round(card.summary.minConfidence * 100)}%</strong>
          <span>min conf</span>
        </div>
        <div className="card-metric">
          <strong className={card.gaps.length > 0 ? "text-gap" : undefined}>
            {card.gaps.length}
          </strong>
          <span>gap{card.gaps.length === 1 ? "" : "s"}</span>
        </div>
      </div>

      {card.summary.touches.length > 0 && (
        <div className="touches-box">
          <span className="section-kicker">Data / External Touches</span>
          <div className="chip-row">
            {card.summary.touches.map((touch) => (
              <span key={touch} className="pill pill-ecto">
                {touch}
              </span>
            ))}
          </div>
        </div>
      )}

      {card.gaps.length > 0 && (
        <div className="gaps-box" aria-label="Unresolved gaps">
          <div className="section-kicker text-gap">Explicit UNRESOLVED Gaps</div>
          {card.gaps.map((gap) => (
            <div key={gap.siteId} className="gap-card">
              <div className="gap-top">
                <span className="badge badge-gap">{gap.dispatch}</span>
                <button
                  type="button"
                  className="text-btn"
                  onClick={() => onFocusNode(`ghost:${gap.siteId}`)}
                >
                  Locate on graph
                </button>
              </div>
              <div className="gap-site">
                From <code>{shortId(gap.fromNodeId)}</code>
                {gap.partialKey ? ` · key: ${gap.partialKey}` : ""}
              </div>
              <GitHubLink codeVersion={card.codeVersion} loc={gap.loc} />
              {gap.phantomsObserved && gap.phantomsObserved.length > 0 && (
                <div className="gap-phantoms">
                  <span className="text-ecto">Observed at runtime:</span>
                  {gap.phantomsObserved.map((targetId) => (
                    <button
                      key={targetId}
                      type="button"
                      className="text-btn text-ecto"
                      onClick={() => onFocusNode(targetId)}
                    >
                      {shortId(targetId)}
                    </button>
                  ))}
                </div>
              )}
            </div>
          ))}
        </div>
      )}

      <div className="hops-box">
        <div className="hops-header">
          <span className="section-kicker">Execution Hops</span>
          <span className="muted hops-hint">Click a hop to locate it</span>
        </div>
        <ol className="hop-list">
          {card.hops.map((hop, index) => (
            <li
              key={`${hop.seq}-${hop.nodeId}`}
              className="hop-card"
              style={{ marginLeft: `${Math.min(hop.depth, 3) * 8}px` }}
            >
              <div className="hop-top">
                <span className="hop-step">{index + 1}</span>
                <button
                  type="button"
                  className="hop-node-btn"
                  title={hop.nodeId}
                  onClick={() => onFocusNode(hop.nodeId)}
                >
                  {shortNodeLabel(nodesById.get(hop.nodeId), hop.nodeId)}
                </button>
                <span className="hop-conf">{Math.round(hop.confidence * 100)}%</span>
              </div>

              <div className="hop-meta">
                <div className="chip-row">
                  <span className={`badge badge-role-${hop.role.toLowerCase()}`}>
                    {hop.role}
                  </span>
                  {hop.provenance.map((layer) => (
                    <span key={layer} className={`layer-chip layer-${layer.toLowerCase()}`}>
                      {layer}
                    </span>
                  ))}
                </div>
                {hop.viaEdge && (
                  <button
                    type="button"
                    className="text-btn"
                    onClick={() => onFocusEdge(hop.viaEdge!)}
                  >
                    Evidence
                  </button>
                )}
              </div>

              <GitHubLink codeVersion={card.codeVersion} loc={hop.loc} />

              {hop.aspects && hop.aspects.length > 0 && (
                <div className="aspect-row">
                  {hop.aspects.map((aspect, idx) => (
                    <span key={`${aspect.kind}-${idx}`} className="aspect-pill">
                      <strong>{aspect.kind}</strong>: {aspect.detail}
                    </span>
                  ))}
                </div>
              )}
            </li>
          ))}
        </ol>
      </div>
    </div>
  );
}

function SelectedEvidenceView({
  snapshot,
  selectedNode,
  selectedEdge,
  nodesById,
  onFocusNode,
  onFocusEdge,
}: {
  snapshot: Snapshot;
  selectedNode: SnapshotNode | null;
  selectedEdge: SnapshotEdge | null;
  nodesById: ReadonlyMap<string, SnapshotNode>;
  onFocusNode: (nodeId: string) => void;
  onFocusEdge: (edgeId: string) => void;
}) {
  if (selectedEdge) {
    return (
      <div className="evidence-section">
        <div className="evidence-head">
          <span className={`badge badge-status-${selectedEdge.status.toLowerCase()}`}>
            {selectedEdge.status}
          </span>
          <span className="pill">{selectedEdge.kind}</span>
          <span className="pill">{selectedEdge.dispatch}</span>
          <span className="pill">
            {Math.round(selectedEdge.confidence * 100)}% conf
          </span>
        </div>

        <div className="edge-endpoints">
          <button
            type="button"
            className="text-btn"
            onClick={() => onFocusNode(selectedEdge.from)}
          >
            {shortNodeLabel(nodesById.get(selectedEdge.from), selectedEdge.from)}
          </button>
          <span className="arrow">→</span>
          {selectedEdge.to ? (
            <button
              type="button"
              className="text-btn"
              onClick={() => onFocusNode(selectedEdge.to!)}
            >
              {shortNodeLabel(nodesById.get(selectedEdge.to), selectedEdge.to)}
            </button>
          ) : (
            <span className="text-gap">
              ? UNRESOLVED{selectedEdge.partialKey ? ` (${selectedEdge.partialKey})` : ""}
            </span>
          )}
        </div>

        <div className="kv-row">
          <span className="section-kicker">Observed By Layers</span>
          <div className="chip-row">
            {selectedEdge.provenance.map((layer) => (
              <span key={layer} className={`layer-chip layer-${layer.toLowerCase()}`}>
                {layer}
              </span>
            ))}
          </div>
        </div>

        <div className="kv-row">
          <span className="section-kicker">Join Policy Rules</span>
          <div className="chip-row">
            {selectedEdge.rules.map((rule) => (
              <code key={rule} className="pill">
                {rule}
              </code>
            ))}
          </div>
        </div>

        <div className="section-kicker">Per-Layer Evidence ({selectedEdge.evidence.length})</div>
        <ul className="evidence-list">
          {selectedEdge.evidence.map((item, idx) => {
            const loc = evidenceLocation(item);
            return (
              <li key={`${item.layer}-${idx}`} className="evidence-card">
                <div className="evidence-card-top">
                  <span className={`layer-chip layer-${item.layer.toLowerCase()}`}>
                    {item.layer}
                  </span>
                  {item.hits !== undefined && (
                    <span className="text-ecto">{item.hits} runtime hits</span>
                  )}
                  {item.insn && <code>{item.insn}</code>}
                </div>
                {item.text && <pre className="code-snippet">{item.text}</pre>}
                {item.bean && (
                  <div className="muted">
                    Bean: <code>{item.bean}</code>
                  </div>
                )}
                {item.class && (
                  <div className="muted">
                    <code>
                      {item.class}@{item.offset ?? 0}
                    </code>
                  </div>
                )}
                {item.runId && (
                  <div className="muted">
                    Run: <code>{item.runId}</code>
                  </div>
                )}
                {loc && <GitHubLink codeVersion={snapshot.codeVersion} loc={loc} />}
              </li>
            );
          })}
        </ul>
      </div>
    );
  }

  if (selectedNode) {
    const outgoing = snapshot.edges.filter((edge) => edge.from === selectedNode.id);
    const incoming = snapshot.edges.filter((edge) => edge.to === selectedNode.id);
    const role = typeof selectedNode.attrs?.role === "string" ? selectedNode.attrs.role : undefined;
    const generated = selectedNode.attrs?.generated === true;

    return (
      <div className="evidence-section">
        <div className="evidence-head">
          <span className="pill">{selectedNode.kind}</span>
          {role && <span className="badge badge-role-service">{role}</span>}
          {generated && <span className="badge badge-gap">generated=true</span>}
        </div>
        <h3 className="card-title">{shortNodeLabel(selectedNode, selectedNode.id)}</h3>
        <code className="id-block">{selectedNode.id}</code>
        {selectedNode.loc && (
          <GitHubLink codeVersion={snapshot.codeVersion} loc={selectedNode.loc} />
        )}

        <div className="section-kicker">Outgoing Edges ({outgoing.length})</div>
        {outgoing.length > 0 ? (
          <ul className="compact-edge-list">
            {outgoing.slice(0, 20).map((edge) => (
              <li key={edge.id}>
                <button
                  type="button"
                  className="link-row-btn"
                  onClick={() => onFocusEdge(edge.id)}
                >
                  <span className={`badge badge-status-${edge.status.toLowerCase()}`}>
                    {edge.status}
                  </span>
                  <span className="truncate-text">
                    {edge.to ? shortId(edge.to) : "? UNRESOLVED"}
                  </span>
                  <span className="muted">{Math.round(edge.confidence * 100)}%</span>
                </button>
              </li>
            ))}
          </ul>
        ) : (
          <p className="muted">No outgoing edges from this node.</p>
        )}

        <div className="section-kicker">Incoming Edges ({incoming.length})</div>
        {incoming.length > 0 ? (
          <ul className="compact-edge-list">
            {incoming.slice(0, 20).map((edge) => (
              <li key={edge.id}>
                <button
                  type="button"
                  className="link-row-btn"
                  onClick={() => onFocusEdge(edge.id)}
                >
                  <span className={`badge badge-status-${edge.status.toLowerCase()}`}>
                    {edge.status}
                  </span>
                  <span className="truncate-text">{shortId(edge.from)}</span>
                  <span className="muted">{Math.round(edge.confidence * 100)}%</span>
                </button>
              </li>
            ))}
          </ul>
        ) : (
          <p className="muted">No incoming edges to this node.</p>
        )}
      </div>
    );
  }

  return (
    <div className="empty-state-box">
      <strong>Inspect any node or edge</strong>
      <p className="muted">
        Click a node or edge directly in the graph—or click <em>Evidence</em> on a hop in the
        Card tab—to inspect its provenance layers, join rules, and source snippets.
      </p>
    </div>
  );
}

function AstMissedView({
  modeDiff,
  onFocusEdge,
}: {
  modeDiff: ModeDiffSummary;
  onFocusEdge: (edgeId: string) => void;
}) {
  const [selectedCause, setSelectedCause] = useState<MissingCause | "ALL">("ALL");

  const causes: MissingCause[] = [
    "LOMBOK_GENERATED",
    "SPRING_WIRING",
    "UNRESOLVED_SITE",
    "RUNTIME_PHANTOM",
    "BYTECODE_ONLY",
  ];

  const activeCause =
    selectedCause !== "ALL" && (modeDiff.byMissingCause[selectedCause] ?? 0) === 0
      ? "ALL"
      : selectedCause;

  const visibleMissed =
    activeCause === "ALL"
      ? modeDiff.missedEdges
      : modeDiff.missedEdges.filter((item) => item.cause === activeCause);

  return (
    <div className="missed-section">
      <p className="panel-hint">
        Source-only AST saw <strong>{modeDiff.astEdges}</strong> of{" "}
        <strong>{modeDiff.totalEdges}</strong> eligible edges, missing{" "}
        <strong className="text-gap">{modeDiff.missedByAstCount}</strong> edges recovered by
        Ghost Map&apos;s bytecode, wiring, and runtime layers. Click any row to locate it.
      </p>

      <div className="chip-row" role="group" aria-label="Filter missed edges by cause">
        <button
          type="button"
          className={`filter-chip${activeCause === "ALL" ? " is-active" : ""}`}
          onClick={() => setSelectedCause("ALL")}
        >
          All ({modeDiff.missedByAstCount})
        </button>
        {causes.map((cause) => {
          const count = modeDiff.byMissingCause[cause] ?? 0;
          if (count === 0) return null;
          return (
            <button
              key={cause}
              type="button"
              className={`filter-chip${activeCause === cause ? " is-active" : ""}`}
              onClick={() => setSelectedCause(activeCause === cause ? "ALL" : cause)}
            >
              {CAUSE_LABELS[cause]} ({count})
            </button>
          );
        })}
      </div>

      <ul className="missed-list">
        {visibleMissed.slice(0, 80).map(({ edge, cause, fromLabel, toLabel }) => (
          <li key={edge.id}>
            <button
              type="button"
              className="missed-row"
              onClick={() => onFocusEdge(edge.id)}
            >
              <div className="missed-row-top">
                <span className={`badge badge-status-${edge.status.toLowerCase()}`}>
                  {edge.status}
                </span>
                <span className="muted">{CAUSE_LABELS[cause]}</span>
              </div>
              <div className="missed-row-path">
                <code>{fromLabel}</code> → <code>{toLabel}</code>
              </div>
            </button>
          </li>
        ))}
      </ul>
      {visibleMissed.length > 80 && (
        <p className="muted">Showing first 80 of {visibleMissed.length} missed edges.</p>
      )}
    </div>
  );
}

function GitHubLink({
  codeVersion,
  loc,
}: {
  codeVersion: CodeVersion;
  loc: SourceLocation;
}) {
  const url = buildGitHubLineUrl(codeVersion, loc);
  const label = formatLocationLabel(loc);
  if (!url) {
    return <span className="loc-plain">{label}</span>;
  }
  return (
    <a
      className="github-link"
      href={url}
      target="_blank"
      rel="noreferrer noopener"
      title={`Open ${loc.file}:${loc.line} on GitHub`}
    >
      {label} ↗
    </a>
  );
}
