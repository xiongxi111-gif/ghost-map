import fc from "fast-check";
import { describe, expect, it } from "vitest";
import {
  DEFAULT_FILTER_VALUES,
  countActiveFilters,
  createInitialPanelsState,
  isCanvasExpanded,
  openLeftTab,
  openRightPanel,
  resolveDefaultScope,
  resolveGraphLayout,
  toggleExpandCanvas,
  toggleLeftPanel,
  toggleRightPanel,
} from "./workspaceState";

describe("workspaceState panel and layout logic", () => {
  it("opens both panels on wide screens and collapses right panel on narrow screens", () => {
    const wide = createInitialPanelsState(1440);
    expect(wide.leftOpen).toBe(true);
    expect(wide.rightOpen).toBe(true);
    expect(isCanvasExpanded(wide)).toBe(false);

    const narrow = createInitialPanelsState(1024);
    expect(narrow.leftOpen).toBe(true);
    expect(narrow.rightOpen).toBe(false);
    expect(isCanvasExpanded(narrow)).toBe(false);
  });

  it("collapses both panels on expand and restores the prior panel layout on exit", () => {
    let state = createInitialPanelsState(1440);
    state = toggleLeftPanel(state); // left closed, right open
    expect(state.leftOpen).toBe(false);
    expect(state.rightOpen).toBe(true);

    const expanded = toggleExpandCanvas(state);
    expect(isCanvasExpanded(expanded)).toBe(true);
    expect(expanded.leftOpen).toBe(false);
    expect(expanded.rightOpen).toBe(false);

    const restored = toggleExpandCanvas(expanded);
    expect(isCanvasExpanded(restored)).toBe(false);
    expect(restored.leftOpen).toBe(false);
    expect(restored.rightOpen).toBe(true);
  });

  it("restores both panels when exiting expand if panels were manually closed individually", () => {
    let state = createInitialPanelsState(1440);
    state = toggleLeftPanel(state);
    state = toggleRightPanel(state);
    expect(isCanvasExpanded(state)).toBe(true);

    const restored = toggleExpandCanvas(state);
    expect(restored.leftOpen).toBe(true);
    expect(restored.rightOpen).toBe(true);
  });

  it("re-opens right panel on inspect and opens left panel when switching to Report tab", () => {
    let state = toggleExpandCanvas(createInitialPanelsState(1440));
    expect(state.rightOpen).toBe(false);

    state = openRightPanel(state);
    expect(state.rightOpen).toBe(true);
    expect(state.leftOpen).toBe(false);

    state = openLeftTab(state, "REPORT");
    expect(state.leftOpen).toBe(true);
    expect(state.leftTab).toBe("REPORT");
  });

  it("defaults to ENTRY scope whenever entry points exist and ALL otherwise", () => {
    expect(resolveDefaultScope(20)).toBe("ENTRY");
    expect(resolveDefaultScope(1)).toBe("ENTRY");
    expect(resolveDefaultScope(0)).toBe("ALL");
  });

  it("chooses top-down flow for single entries and force cluster for large full graphs", () => {
    expect(resolveGraphLayout("auto", "ENTRY", 65)).toBe("flow");
    expect(resolveGraphLayout("auto", "ALL", 30)).toBe("flow");
    expect(resolveGraphLayout("auto", "ALL", 281)).toBe("cluster");
    expect(resolveGraphLayout("grid", "ALL", 281)).toBe("grid");
    expect(resolveGraphLayout("flow", "ALL", 281)).toBe("flow");
  });

  it("counts active non-default filters accurately across arbitrary filter states", () => {
    expect(countActiveFilters(DEFAULT_FILTER_VALUES)).toBe(0);

    fc.assert(
      fc.property(
        fc.boolean(),
        fc.boolean(),
        fc.double({ min: 0, max: 0.95, noNaN: true, noDefaultInfinity: true }),
        (includeTests, includeStructural, minConfidence) => {
          const expected =
            (includeTests ? 1 : 0) +
            (includeStructural ? 1 : 0) +
            (minConfidence > 0 ? 1 : 0);
          expect(
            countActiveFilters({ includeTests, includeStructural, minConfidence }),
          ).toBe(expected);
        },
      ),
      { numRuns: 100 },
    );
  });
});
