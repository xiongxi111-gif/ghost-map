import type { GraphScope } from "./types";

export type LayoutPreference = "auto" | "flow" | "cluster" | "grid";
export type ResolvedLayout = "flow" | "cluster" | "grid";
export type LeftPanelTab = "ENTRIES" | "REPORT";

export interface WorkspacePanelsState {
  leftOpen: boolean;
  rightOpen: boolean;
  leftTab: LeftPanelTab;
  savedPanelsBeforeExpand: { leftOpen: boolean; rightOpen: boolean } | null;
}

export interface GraphFilterValues {
  includeTests: boolean;
  includeStructural: boolean;
  minConfidence: number;
}

export const DEFAULT_FILTER_VALUES: GraphFilterValues = {
  includeTests: false,
  includeStructural: false,
  minConfidence: 0,
};

export function createInitialPanelsState(viewportWidth?: number): WorkspacePanelsState {
  const narrow = typeof viewportWidth === "number" && viewportWidth < 1180;
  return {
    leftOpen: true,
    rightOpen: !narrow,
    leftTab: "ENTRIES",
    savedPanelsBeforeExpand: null,
  };
}

export function isCanvasExpanded(state: WorkspacePanelsState): boolean {
  return !state.leftOpen && !state.rightOpen;
}

export function toggleLeftPanel(state: WorkspacePanelsState): WorkspacePanelsState {
  return {
    ...state,
    leftOpen: !state.leftOpen,
    savedPanelsBeforeExpand: null,
  };
}

export function toggleRightPanel(state: WorkspacePanelsState): WorkspacePanelsState {
  return {
    ...state,
    rightOpen: !state.rightOpen,
    savedPanelsBeforeExpand: null,
  };
}

export function openRightPanel(state: WorkspacePanelsState): WorkspacePanelsState {
  if (state.rightOpen) return state;
  return {
    ...state,
    rightOpen: true,
    savedPanelsBeforeExpand: null,
  };
}

export function openLeftTab(
  state: WorkspacePanelsState,
  tab: LeftPanelTab,
): WorkspacePanelsState {
  return {
    ...state,
    leftOpen: true,
    leftTab: tab,
    savedPanelsBeforeExpand: null,
  };
}

export function toggleExpandCanvas(state: WorkspacePanelsState): WorkspacePanelsState {
  if (isCanvasExpanded(state)) {
    const restored = state.savedPanelsBeforeExpand ?? { leftOpen: true, rightOpen: true };
    const bothClosed = !restored.leftOpen && !restored.rightOpen;
    return {
      ...state,
      leftOpen: bothClosed ? true : restored.leftOpen,
      rightOpen: bothClosed ? true : restored.rightOpen,
      savedPanelsBeforeExpand: null,
    };
  }
  return {
    ...state,
    leftOpen: false,
    rightOpen: false,
    savedPanelsBeforeExpand: {
      leftOpen: state.leftOpen,
      rightOpen: state.rightOpen,
    },
  };
}

/**
 * Default to focused entry view whenever the snapshot has entry points so first-time users
 * immediately see a readable transaction flow rather than a 280+ node hairball.
 */
export function resolveDefaultScope(entryCount: number): GraphScope {
  return entryCount > 0 ? "ENTRY" : "ALL";
}

/**
 * Choose a legible Cytoscape layout automatically when preference is "auto":
 * - Single-entry traces and compact subgraphs (<= 45 nodes) use top-down directed flow.
 * - Full-repository graphs (> 45 nodes) use force-directed clustering to fill the 2D canvas
 *   instead of squashing dozens of roots into a thin horizontal strip.
 */
export function resolveGraphLayout(
  preference: LayoutPreference,
  scope: GraphScope,
  visibleNodeCount: number,
): ResolvedLayout {
  if (preference !== "auto") {
    return preference;
  }
  if (scope === "ENTRY" || visibleNodeCount <= 45) {
    return "flow";
  }
  return "cluster";
}

export function countActiveFilters(filters: GraphFilterValues): number {
  let count = 0;
  if (filters.includeTests !== DEFAULT_FILTER_VALUES.includeTests) count++;
  if (filters.includeStructural !== DEFAULT_FILTER_VALUES.includeStructural) count++;
  if (filters.minConfidence > DEFAULT_FILTER_VALUES.minConfidence) count++;
  return count;
}
