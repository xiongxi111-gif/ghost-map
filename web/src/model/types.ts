export type LayerId = "AST" | "BYTECODE" | "WIRING" | "RUNTIME";

export type NodeKind =
  | "TYPE"
  | "METHOD"
  | "FIELD"
  | "BEAN"
  | "ENTRY"
  | "EXTERNAL"
  | "SITE";

export type EdgeKind =
  | "CALLS"
  | "INJECTS"
  | "BINDS"
  | "EXTENDS"
  | "IMPLEMENTS"
  | "OVERRIDES"
  | "READS_CONFIG"
  | "ACCESSES"
  | "UNRESOLVED"
  | "PHANTOM";

export type EdgeStatus =
  | "CONFIRMED"
  | "PREDICTED"
  | "CANDIDATE"
  | "UNRESOLVED"
  | "PHANTOM";

export type DispatchKind =
  | "STATIC"
  | "VIRTUAL"
  | "INTERFACE"
  | "DYNAMIC"
  | "REFLECTION"
  | "PROXY"
  | "LAMBDA"
  | "REGISTRY";

export interface SourceLocation {
  file: string;
  line: number;
  endLine?: number;
  url?: string;
}

export interface CodeVersion {
  repo?: string | null;
  commit: string;
  dirty: boolean;
  classHash: string;
  analysedAt?: string;
}

export interface ToolInfo {
  name: string;
  version: string;
  joinPolicy: string;
}

export interface RuntimeRun {
  runId: string;
  workload: string;
  filter: string[];
}

export interface SnapshotNode {
  id: string;
  kind: NodeKind;
  name: string;
  owner?: string | null;
  attrs?: Record<string, unknown>;
  loc?: SourceLocation | null;
}

export interface EvidenceItem {
  layer: LayerId;
  file?: string;
  line?: number;
  text?: string;
  class?: string;
  offset?: number;
  insn?: string;
  owner?: string;
  name?: string;
  desc?: string;
  bean?: string;
  runId?: string;
  hits?: number;
}

export interface SnapshotEdge {
  id: string;
  kind: EdgeKind;
  from: string;
  to: string | null;
  site?: string | null;
  provenance: LayerId[];
  confidence: number;
  rules: string[];
  evidence: EvidenceItem[];
  dispatch: DispatchKind;
  candidates?: string[];
  status: EdgeStatus;
  partialKey?: string | null;
}

export interface BlindSpotReport {
  edgesByProvenance: Record<string, number>;
  unresolvedSites: Record<string, number>;
  phantomEdges: number;
  exercised: {
    methodsExercised: number;
    methodsInScope: number;
  };
  staticRecallOnExercised: {
    astOnly: number | null;
    ghostMap: number | null;
  };
  caveat: string;
}

export interface Snapshot {
  schema: string;
  snapshotId: string;
  codeVersion: CodeVersion;
  tool: ToolInfo;
  layersRun: LayerId[];
  runtimeRuns?: RuntimeRun[];
  nodes: SnapshotNode[];
  edges: SnapshotEdge[];
  report: BlindSpotReport;
}

export type CardEntryKind =
  | "HTTP"
  | "XML_MAPPING"
  | "MAIN"
  | "SCHEDULED"
  | "LISTENER";

export type CardRole =
  | "ENTRY"
  | "CONTROLLER"
  | "SERVICE"
  | "DAO"
  | "DB"
  | "EXTERNAL"
  | "OTHER";

export type AspectKind =
  | "EXTERNAL_CALL"
  | "DB_ACCESS"
  | "CONFIG"
  | "TRANSACTION"
  | "BRANCH"
  | "SECURITY"
  | "ASYNC";

export interface CardAspect {
  kind: AspectKind;
  detail: string;
  loc?: SourceLocation | null;
}

export interface CardHop {
  seq: number;
  depth: number;
  nodeId: string;
  role: CardRole;
  loc: SourceLocation;
  viaEdge?: string | null;
  provenance: LayerId[];
  confidence: number;
  aspects?: CardAspect[];
}

export interface CardGap {
  siteId: string;
  dispatch: string;
  fromNodeId: string;
  loc: SourceLocation;
  partialKey?: string | null;
  phantomsObserved?: string[];
}

export interface TransactionCard {
  schema: string;
  cardId: string;
  snapshotId: string;
  codeVersion: CodeVersion;
  entry: {
    nodeId: string;
    kind: CardEntryKind;
    trigger: string;
  };
  hops: CardHop[];
  gaps: CardGap[];
  summary: {
    hopCount: number;
    minConfidence: number;
    touches: string[];
  };
}

export type ViewMode = "GHOST_MAP" | "AST_ONLY";
export type GraphScope = "ALL" | "ENTRY";

export type MissingCause =
  | "AST_VISIBLE"
  | "LOMBOK_GENERATED"
  | "SPRING_WIRING"
  | "UNRESOLVED_SITE"
  | "RUNTIME_PHANTOM"
  | "BYTECODE_ONLY";
