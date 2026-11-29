import type {
  CardEntryKind,
  EdgeStatus,
  GraphScope,
  LayerId,
  MissingCause,
  NodeKind,
  Snapshot,
  SnapshotEdge,
  SnapshotNode,
  SourceLocation,
  TransactionCard,
  ViewMode,
} from "./types";

export interface EntryListItem {
  id: string;
  trigger: string;
  kind: CardEntryKind;
  card?: TransactionCard;
  hopCount?: number;
  gapCount?: number;
  touches: string[];
  loc?: SourceLocation | null;
}

export type VisualEdgeStyle =
  | "confirmed"
  | "predicted"
  | "candidate"
  | "phantom"
  | "unresolved";

export interface EdgeVisualSpec {
  style: VisualEdgeStyle;
  opacity: number;
  missedByAst: boolean;
  hasRuntime: boolean;
  hasWiring: boolean;
}

export interface CytoscapeNodeData {
  id: string;
  label: string;
  kind: NodeKind | "GHOST";
  role: string;
  generated: boolean;
  isGhost: boolean;
  inSelectedCard: boolean;
  isEntry: boolean;
}

export interface CytoscapeEdgeData {
  id: string;
  source: string;
  target: string;
  kind: SnapshotEdge["kind"];
  status: EdgeStatus;
  style: VisualEdgeStyle;
  opacity: number;
  confidence: number;
  missedByAst: boolean;
  hasRuntime: boolean;
  hasWiring: boolean;
  provenanceLabel: string;
  dispatch: SnapshotEdge["dispatch"];
  partialKey?: string;
}

export interface CytoscapeElements {
  nodes: Array<{ data: CytoscapeNodeData; classes: string }>;
  edges: Array<{ data: CytoscapeEdgeData; classes: string }>;
  stats: {
    visibleNodes: number;
    visibleEdges: number;
    totalEligibleEdges: number;
    astEdges: number;
    missedByAstEdges: number;
  };
}

export interface GraphFilterOptions {
  mode: ViewMode;
  scope: GraphScope;
  selectedEntryId?: string | null;
  selectedCard?: TransactionCard | null;
  includeTests: boolean;
  includeStructural: boolean;
  minConfidence: number;
}

export interface ModeDiffSummary {
  totalEdges: number;
  astEdges: number;
  missedByAstCount: number;
  byStatus: Record<EdgeStatus, number>;
  byMissingCause: Record<MissingCause, number>;
  missedEdges: Array<{
    edge: SnapshotEdge;
    cause: MissingCause;
    fromLabel: string;
    toLabel: string;
  }>;
}

const STRUCTURAL_EDGE_KINDS = new Set<SnapshotEdge["kind"]>([
  "EXTENDS",
  "IMPLEMENTS",
  "OVERRIDES",
]);

export function isAstEdge(edge: SnapshotEdge): boolean {
  return edge.provenance.includes("AST");
}

/**
 * Map confidence in [0, 1] monotonically to Cytoscape edge opacity in [0.25, 1.0].
 * Unresolved edges (confidence 0) remain visibly legible at 0.55 ghost opacity when rendered,
 * while confidence-scaled opacity stays strictly monotone for any resolved confidence value.
 */
export function edgeOpacity(confidence: number): number {
  const clamped = Number.isFinite(confidence)
    ? Math.min(1, Math.max(0, confidence))
    : 0;
  return Number((0.25 + clamped * 0.75).toFixed(4));
}

export function classifyEdgeStyle(edge: SnapshotEdge): EdgeVisualSpec {
  const missedByAst = !isAstEdge(edge);
  const hasRuntime = edge.provenance.includes("RUNTIME");
  const hasWiring = edge.provenance.includes("WIRING");

  let style: VisualEdgeStyle;
  switch (edge.status) {
    case "CONFIRMED":
      style = "confirmed";
      break;
    case "PREDICTED":
      style = "predicted";
      break;
    case "CANDIDATE":
      style = "candidate";
      break;
    case "PHANTOM":
      style = "phantom";
      break;
    case "UNRESOLVED":
      style = "unresolved";
      break;
  }

  return {
    style,
    opacity: edge.status === "UNRESOLVED" ? 0.8 : edgeOpacity(edge.confidence),
    missedByAst,
    hasRuntime,
    hasWiring,
  };
}

export function classifyMissingCause(
  edge: SnapshotEdge,
  nodesById: ReadonlyMap<string, SnapshotNode>,
): MissingCause {
  if (isAstEdge(edge)) {
    return "AST_VISIBLE";
  }
  if (edge.status === "UNRESOLVED" || edge.kind === "UNRESOLVED") {
    return "UNRESOLVED_SITE";
  }
  if (edge.status === "PHANTOM" || edge.kind === "PHANTOM") {
    return "RUNTIME_PHANTOM";
  }
  if (
    edge.kind === "INJECTS" ||
    edge.kind === "BINDS" ||
    (edge.provenance.includes("WIRING") && !edge.provenance.includes("BYTECODE"))
  ) {
    return "SPRING_WIRING";
  }
  const fromNode = nodesById.get(edge.from);
  const toNode = edge.to ? nodesById.get(edge.to) : undefined;
  if (isGeneratedNode(fromNode) || isGeneratedNode(toNode)) {
    return "LOMBOK_GENERATED";
  }
  return "BYTECODE_ONLY";
}

export function isGeneratedNode(node: SnapshotNode | undefined): boolean {
  return Boolean(node?.attrs && node.attrs.generated === true);
}

export function isTestNode(node: SnapshotNode | undefined, nodeId: string): boolean {
  const id = node?.id ?? nodeId;
  const locFile = node?.loc?.file ?? "";
  if (locFile.includes("/src/test/") || locFile.includes("\\src\\test\\")) {
    return true;
  }
  // Common JUnit test class naming pattern (e.g. *Test#..., *IT#...)
  const ownerPart = id.replace(/^[a-z]:/, "").split("#")[0];
  const simpleOwner = ownerPart.split(".").pop() ?? ownerPart;
  return simpleOwner.endsWith("Test") || simpleOwner.endsWith("Tests") || simpleOwner.endsWith("IT");
}

export function shortNodeLabel(node: SnapshotNode | undefined, fallbackId: string): string {
  if (!node) {
    return shortId(fallbackId);
  }
  if (node.kind === "ENTRY") {
    const trigger = typeof node.attrs?.trigger === "string" ? node.attrs.trigger : node.name;
    return trigger;
  }
  if (node.kind === "EXTERNAL") {
    return node.id.replace(/^x:/, "");
  }
  if (node.kind === "BEAN") {
    return `bean:${node.name}`;
  }
  if (node.kind === "SITE") {
    return `${node.name}`;
  }
  if (node.kind === "METHOD" || node.kind === "FIELD") {
    const owner = node.owner ? simpleTypeName(node.owner) : "";
    return owner ? `${owner}#${node.name}` : node.name;
  }
  return simpleTypeName(node.id) || node.name;
}

export function shortId(id: string): string {
  if (id.startsWith("ghost:")) {
    return "? UNRESOLVED";
  }
  const stripped = id.replace(/^[a-z]:/, "");
  const hashIdx = stripped.indexOf("#");
  if (hashIdx >= 0) {
    const owner = stripped.slice(0, hashIdx).split(".").pop() ?? "";
    const member = stripped.slice(hashIdx + 1).replace(/\(.*\)$/, "").replace(/:.*$/, "");
    return owner ? `${owner}#${member}` : member;
  }
  return stripped.split(".").pop() ?? stripped;
}

function simpleTypeName(id: string): string {
  const stripped = id.replace(/^t:/, "");
  return stripped.split(".").pop() ?? stripped;
}

function parseEntryKind(node: SnapshotNode): CardEntryKind {
  const raw = typeof node.attrs?.entryKind === "string" ? node.attrs.entryKind.toUpperCase() : "";
  if (
    raw === "HTTP" ||
    raw === "XML_MAPPING" ||
    raw === "MAIN" ||
    raw === "SCHEDULED" ||
    raw === "LISTENER"
  ) {
    return raw;
  }
  if (node.id.startsWith("e:http:")) return "HTTP";
  if (node.id.startsWith("e:xml:")) return "XML_MAPPING";
  if (node.id.startsWith("e:scheduled:")) return "SCHEDULED";
  if (node.id.startsWith("e:listener:")) return "LISTENER";
  return "MAIN";
}

export function extractEntryList(
  snapshot: Snapshot,
  cards: readonly TransactionCard[],
): EntryListItem[] {
  const cardsByEntryId = new Map<string, TransactionCard>();
  for (const card of cards) {
    cardsByEntryId.set(card.entry.nodeId, card);
  }
  const nodesById = new Map<string, SnapshotNode>();
  for (const node of snapshot.nodes) {
    nodesById.set(node.id, node);
  }

  const itemsById = new Map<string, EntryListItem>();

  // 1. Explicit ENTRY nodes from snapshot (R10)
  for (const node of snapshot.nodes) {
    if (node.kind !== "ENTRY") continue;
    const card = cardsByEntryId.get(node.id);
    const trigger =
      card?.entry.trigger ??
      (typeof node.attrs?.trigger === "string" ? node.attrs.trigger : node.name);
    itemsById.set(node.id, {
      id: node.id,
      trigger,
      kind: card?.entry.kind ?? parseEntryKind(node),
      card,
      hopCount: card?.summary.hopCount,
      gapCount: card?.gaps.length,
      touches: card?.summary.touches ?? [],
      loc: node.loc ?? card?.hops[0]?.loc ?? null,
    });
  }

  // 2. Pre-built TransactionCard entries (covers snapshots like haunted-house without HTTP annotations)
  for (const card of cards) {
    if (itemsById.has(card.entry.nodeId)) continue;
    const node = nodesById.get(card.entry.nodeId);
    itemsById.set(card.entry.nodeId, {
      id: card.entry.nodeId,
      trigger: card.entry.trigger,
      kind: card.entry.kind,
      card,
      hopCount: card.summary.hopCount,
      gapCount: card.gaps.length,
      touches: card.summary.touches,
      loc: node?.loc ?? card.hops[0]?.loc ?? null,
    });
  }

  // 3. Fallback when loading an arbitrary snapshot with no ENTRY nodes and no pre-built cards:
  // surface non-test methods that have outgoing edges so the entry pane is still actionable.
  if (itemsById.size === 0) {
    const outgoingCount = new Map<string, number>();
    for (const edge of snapshot.edges) {
      if (edge.kind === "CALLS" || edge.kind === "UNRESOLVED") {
        outgoingCount.set(edge.from, (outgoingCount.get(edge.from) ?? 0) + 1);
      }
    }
    const candidates = snapshot.nodes
      .filter(
        (node) =>
          node.kind === "METHOD" &&
          !isTestNode(node, node.id) &&
          !isGeneratedNode(node) &&
          (outgoingCount.get(node.id) ?? 0) > 0,
      )
      .sort((a, b) => a.id.localeCompare(b.id))
      .slice(0, 20);
    for (const node of candidates) {
      itemsById.set(node.id, {
        id: node.id,
        trigger: shortNodeLabel(node, node.id),
        kind: "MAIN",
        touches: [],
        loc: node.loc ?? null,
      });
    }
  }

  return [...itemsById.values()].sort((a, b) => {
    const kindCmp = a.kind.localeCompare(b.kind);
    if (kindCmp !== 0) return kindCmp;
    const triggerCmp = a.trigger.localeCompare(b.trigger);
    if (triggerCmp !== 0) return triggerCmp;
    return a.id.localeCompare(b.id);
  });
}

function edgePassesBaseFilter(
  edge: SnapshotEdge,
  nodesById: ReadonlyMap<string, SnapshotNode>,
  options: Pick<GraphFilterOptions, "includeTests" | "includeStructural" | "minConfidence">,
): boolean {
  if (!options.includeStructural && STRUCTURAL_EDGE_KINDS.has(edge.kind)) {
    return false;
  }
  if (edge.status !== "UNRESOLVED" && edge.confidence < options.minConfidence) {
    return false;
  }
  if (!options.includeTests) {
    if (isTestNode(nodesById.get(edge.from), edge.from)) {
      return false;
    }
    if (edge.to && isTestNode(nodesById.get(edge.to), edge.to)) {
      return false;
    }
  }
  return true;
}

function collectSelectedEntrySubgraph(
  snapshot: Snapshot,
  selectedEntryId: string | null | undefined,
  selectedCard: TransactionCard | null | undefined,
): Set<string> {
  const focusNodes = new Set<string>();
  if (selectedCard) {
    for (const hop of selectedCard.hops) {
      focusNodes.add(hop.nodeId);
    }
    for (const gap of selectedCard.gaps) {
      focusNodes.add(gap.fromNodeId);
      focusNodes.add(gap.siteId);
      for (const phantom of gap.phantomsObserved ?? []) {
        focusNodes.add(phantom);
      }
    }
  }
  if (selectedEntryId) {
    focusNodes.add(selectedEntryId);
  }
  if (focusNodes.size === 0) {
    return focusNodes;
  }

  // Include site nodes owned by focused methods and beans bound to focused owners so wiring/gaps stay connected.
  const ownerTypes = new Set<string>();
  for (const node of snapshot.nodes) {
    if (focusNodes.has(node.id) && node.owner) {
      ownerTypes.add(node.owner);
    }
  }
  for (const edge of snapshot.edges) {
    if (edge.site && focusNodes.has(edge.from)) {
      focusNodes.add(edge.site);
    }
    if (edge.kind === "UNRESOLVED" && edge.site) {
      const ownerMethod = siteOwnerMethod(edge.site);
      if (ownerMethod && focusNodes.has(ownerMethod)) {
        focusNodes.add(edge.site);
      }
    }
    if (edge.kind === "PHANTOM" && focusNodes.has(edge.from) && edge.to) {
      focusNodes.add(edge.to);
    }
    if (edge.kind === "BINDS" && edge.to && ownerTypes.has(edge.to)) {
      focusNodes.add(edge.from);
      focusNodes.add(edge.to);
    }
  }
  return focusNodes;
}

function siteOwnerMethod(siteId: string): string | undefined {
  if (!siteId.startsWith("s:")) return undefined;
  const at = siteId.lastIndexOf("@");
  return at > 2 ? siteId.slice(2, at) : undefined;
}

export function computeModeDiff(
  snapshot: Snapshot,
  options: Pick<GraphFilterOptions, "includeTests" | "includeStructural" | "minConfidence">,
): ModeDiffSummary {
  const nodesById = new Map<string, SnapshotNode>();
  for (const node of snapshot.nodes) {
    nodesById.set(node.id, node);
  }

  const byStatus: Record<EdgeStatus, number> = {
    CONFIRMED: 0,
    PREDICTED: 0,
    CANDIDATE: 0,
    UNRESOLVED: 0,
    PHANTOM: 0,
  };
  const byMissingCause: Record<MissingCause, number> = {
    AST_VISIBLE: 0,
    LOMBOK_GENERATED: 0,
    SPRING_WIRING: 0,
    UNRESOLVED_SITE: 0,
    RUNTIME_PHANTOM: 0,
    BYTECODE_ONLY: 0,
  };

  const eligibleEdges = snapshot.edges
    .filter((edge) => edgePassesBaseFilter(edge, nodesById, options))
    .sort((a, b) => a.id.localeCompare(b.id));

  let astEdges = 0;
  const missedEdges: ModeDiffSummary["missedEdges"] = [];

  for (const edge of eligibleEdges) {
    byStatus[edge.status] = (byStatus[edge.status] ?? 0) + 1;
    const cause = classifyMissingCause(edge, nodesById);
    byMissingCause[cause] = (byMissingCause[cause] ?? 0) + 1;
    if (isAstEdge(edge)) {
      astEdges++;
    } else {
      missedEdges.push({
        edge,
        cause,
        fromLabel: shortNodeLabel(nodesById.get(edge.from), edge.from),
        toLabel: edge.to
          ? shortNodeLabel(nodesById.get(edge.to), edge.to)
          : edge.partialKey
            ? `? ${edge.partialKey}`
            : `? UNRESOLVED (${edge.dispatch})`,
      });
    }
  }

  return {
    totalEdges: eligibleEdges.length,
    astEdges,
    missedByAstCount: eligibleEdges.length - astEdges,
    byStatus,
    byMissingCause,
    missedEdges,
  };
}

export function toCytoscapeElements(
  snapshot: Snapshot,
  options: GraphFilterOptions,
): CytoscapeElements {
  const nodesById = new Map<string, SnapshotNode>();
  for (const node of snapshot.nodes) {
    nodesById.set(node.id, node);
  }

  const cardNodeIds = collectSelectedEntrySubgraph(
    snapshot,
    options.selectedEntryId,
    options.selectedCard,
  );
  const useEntryScope = options.scope === "ENTRY" && cardNodeIds.size > 0;

  // 1. Collect base-eligible edges (independent of AST-only mode for exact diff counts)
  const eligibleEdges = snapshot.edges
    .filter((edge) => edgePassesBaseFilter(edge, nodesById, options))
    .filter((edge) => {
      if (!useEntryScope) return true;
      const fromOwner = siteOwnerMethod(edge.from);
      const fromMatch = cardNodeIds.has(edge.from) || (fromOwner ? cardNodeIds.has(fromOwner) : false);
      const toMatch = edge.to ? cardNodeIds.has(edge.to) : true;
      return fromMatch && toMatch;
    })
    .sort((a, b) => a.id.localeCompare(b.id));

  let astEdges = 0;
  for (const edge of eligibleEdges) {
    if (isAstEdge(edge)) astEdges++;
  }
  const missedByAstEdges = eligibleEdges.length - astEdges;

  // 2. Apply ViewMode: AST_ONLY renders strictly L1 edges; GHOST_MAP renders all eligible edges
  const activeEdges =
    options.mode === "AST_ONLY"
      ? eligibleEdges.filter((edge) => isAstEdge(edge))
      : eligibleEdges;

  const emittedNodeIds = new Set<string>();
  const ghostNodes = new Map<string, CytoscapeNodeData>();
  const emittedEdges: Array<{ data: CytoscapeEdgeData; classes: string }> = [];

  // In ENTRY scope, seed selected card nodes so an entry with 0 edges still renders visibly.
  if (useEntryScope) {
    for (const id of cardNodeIds) {
      if (nodesById.has(id)) {
        emittedNodeIds.add(id);
      }
    }
  }

  for (const edge of activeEdges) {
    const visual = classifyEdgeStyle(edge);
    let sourceId = edge.from;
    let targetId = edge.to;

    // For UNRESOLVED edges (to === null), emit an explicit translucent ghost target node
    // and anchor source at the owning method if the site node is attached to a method.
    if (!targetId) {
      const siteKey = edge.site ?? edge.from;
      targetId = `ghost:${siteKey}`;
      if (!ghostNodes.has(targetId)) {
        ghostNodes.set(targetId, {
          id: targetId,
          label: edge.partialKey ? `? ${edge.partialKey}` : `? ${edge.dispatch}`,
          kind: "GHOST",
          role: "GHOST",
          generated: false,
          isGhost: true,
          inSelectedCard: cardNodeIds.has(edge.from) || cardNodeIds.has(siteKey),
          isEntry: false,
        });
      }
      const ownerMethod = siteOwnerMethod(edge.from);
      if (ownerMethod && nodesById.has(ownerMethod)) {
        sourceId = ownerMethod;
      }
    }

    emittedNodeIds.add(sourceId);
    if (!targetId.startsWith("ghost:")) {
      emittedNodeIds.add(targetId);
    }

    const classes = [
      `edge-${visual.style}`,
      visual.missedByAst ? "edge-missed-by-ast" : "edge-ast",
      visual.hasRuntime ? "edge-runtime" : "",
      visual.hasWiring ? "edge-wiring" : "",
    ]
      .filter(Boolean)
      .join(" ");

    const sortedLayers = [...edge.provenance].sort(layerOrder);
    emittedEdges.push({
      data: {
        id: edge.id,
        source: sourceId,
        target: targetId,
        kind: edge.kind,
        status: edge.status,
        style: visual.style,
        opacity: visual.opacity,
        confidence: edge.confidence,
        missedByAst: visual.missedByAst,
        hasRuntime: visual.hasRuntime,
        hasWiring: visual.hasWiring,
        provenanceLabel: sortedLayers.join("+"),
        dispatch: edge.dispatch,
        partialKey: edge.partialKey ?? undefined,
      },
      classes,
    });
  }

  const emittedNodes: Array<{ data: CytoscapeNodeData; classes: string }> = [];
  const sortedNodeIds = [...emittedNodeIds].sort((a, b) => a.localeCompare(b));

  for (const id of sortedNodeIds) {
    const node = nodesById.get(id);
    const kind: NodeKind = node?.kind ?? inferKindFromId(id);
    const role = typeof node?.attrs?.role === "string" ? node.attrs.role : kind;
    const generated = isGeneratedNode(node);
    const isEntry = kind === "ENTRY" || id === options.selectedEntryId;
    const inSelectedCard = cardNodeIds.has(id);

    const classes = [
      `node-${kind.toLowerCase()}`,
      `role-${role.toLowerCase()}`,
      generated ? "node-generated" : "",
      inSelectedCard ? "node-in-card" : "",
      isEntry ? "node-entry" : "",
    ]
      .filter(Boolean)
      .join(" ");

    emittedNodes.push({
      data: {
        id,
        label: shortNodeLabel(node, id),
        kind,
        role,
        generated,
        isGhost: false,
        inSelectedCard,
        isEntry,
      },
      classes,
    });
  }

  const sortedGhostIds = [...ghostNodes.keys()].sort((a, b) => a.localeCompare(b));
  for (const ghostId of sortedGhostIds) {
    const data = ghostNodes.get(ghostId)!;
    emittedNodes.push({
      data,
      classes: `node-ghost${data.inSelectedCard ? " node-in-card" : ""}`,
    });
  }

  return {
    nodes: emittedNodes,
    edges: emittedEdges,
    stats: {
      visibleNodes: emittedNodes.length,
      visibleEdges: emittedEdges.length,
      totalEligibleEdges: eligibleEdges.length,
      astEdges,
      missedByAstEdges,
    },
  };
}

function inferKindFromId(id: string): NodeKind {
  if (id.startsWith("t:")) return "TYPE";
  if (id.startsWith("m:")) return "METHOD";
  if (id.startsWith("f:")) return "FIELD";
  if (id.startsWith("b:")) return "BEAN";
  if (id.startsWith("e:")) return "ENTRY";
  if (id.startsWith("x:")) return "EXTERNAL";
  if (id.startsWith("s:")) return "SITE";
  return "METHOD";
}

const LAYER_RANK: Record<LayerId, number> = {
  AST: 0,
  BYTECODE: 1,
  WIRING: 2,
  RUNTIME: 3,
};

function layerOrder(a: LayerId, b: LayerId): number {
  return (LAYER_RANK[a] ?? 99) - (LAYER_RANK[b] ?? 99);
}
