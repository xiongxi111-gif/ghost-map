import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";
import hauntedHouseCardsRaw from "../../public/data/haunted-house.cards.json";
import hauntedHouseSnapshotRaw from "../../public/data/haunted-house.ghostmap.json";
import springPetclinicCardsRaw from "../../public/data/spring-petclinic.cards.json";
import springPetclinicSnapshotRaw from "../../public/data/spring-petclinic.ghostmap.json";
import type { Snapshot, TransactionCard } from "../model/types";
import { computeModeDiff, extractEntryList } from "../model/viewModel";
import { DEFAULT_FILTER_VALUES } from "../model/workspaceState";
import { EntrySidebar } from "./EntrySidebar";
import { EvidencePanel } from "./EvidencePanel";
import { FiltersPopover } from "./FiltersPopover";
import { HelpModal } from "./HelpModal";

const noop = () => {};

describe("redesigned Séance Room UI component rendering", () => {
  const hhSnapshot = hauntedHouseSnapshotRaw as unknown as Snapshot;
  const hhCards = hauntedHouseCardsRaw as unknown as TransactionCard[];
  const petclinicSnapshot = springPetclinicSnapshotRaw as unknown as Snapshot;
  const petclinicCards = springPetclinicCardsRaw as unknown as TransactionCard[];

  it("renders EntrySidebar Entries and Report tabs cleanly with collapse button", () => {
    const entries = extractEntryList(petclinicSnapshot, petclinicCards);
    const diff = computeModeDiff(petclinicSnapshot, DEFAULT_FILTER_VALUES);

    const entriesHtml = renderToStaticMarkup(
      createElement(EntrySidebar, {
        entries,
        selectedEntryId: entries[0]?.id ?? null,
        report: petclinicSnapshot.report,
        modeDiff: diff,
        activeTab: "ENTRIES",
        onChangeTab: noop,
        onSelectEntry: noop,
        onCollapse: noop,
      }),
    );

    expect(entriesHtml).toContain("Collapse left panel");
    expect(entriesHtml).toContain("GET /owners/{ownerId}");
    expect(entriesHtml).toContain("Blind-Spot Report:");

    const reportHtml = renderToStaticMarkup(
      createElement(EntrySidebar, {
        entries,
        selectedEntryId: entries[0]?.id ?? null,
        report: petclinicSnapshot.report,
        modeDiff: diff,
        activeTab: "REPORT",
        onChangeTab: noop,
        onSelectEntry: noop,
        onCollapse: noop,
      }),
    );

    expect(reportHtml).toContain("Exercised Static Recall");
    expect(reportHtml).toContain("Runtime phantoms");
    expect(reportHtml).toContain("Edges by provenance");
  });

  it("renders EvidencePanel Card, Evidence, and AST Missed tabs on real haunted-house data", () => {
    const diff = computeModeDiff(hhSnapshot, DEFAULT_FILTER_VALUES);
    const gapCard = hhCards.find((c) => c.gaps.length > 0)!;
    const sampleEdge = diff.missedEdges[0].edge;

    const cardHtml = renderToStaticMarkup(
      createElement(EvidencePanel, {
        snapshot: hhSnapshot,
        selectedCard: gapCard,
        selectedEntryId: gapCard.entry.nodeId,
        selectedNode: null,
        selectedEdge: null,
        modeDiff: diff,
        activeTab: "CARD",
        onChangeTab: noop,
        onFocusNode: noop,
        onFocusEdge: noop,
        onCollapse: noop,
      }),
    );

    expect(cardHtml).toContain("Collapse right panel");
    expect(cardHtml).toContain("Explicit UNRESOLVED Gaps");
    expect(cardHtml).toContain("Execution Hops");
    expect(cardHtml).toContain("Locate on graph");

    const evidenceHtml = renderToStaticMarkup(
      createElement(EvidencePanel, {
        snapshot: hhSnapshot,
        selectedCard: gapCard,
        selectedEntryId: gapCard.entry.nodeId,
        selectedNode: null,
        selectedEdge: sampleEdge,
        modeDiff: diff,
        activeTab: "EVIDENCE",
        onChangeTab: noop,
        onFocusNode: noop,
        onFocusEdge: noop,
        onCollapse: noop,
      }),
    );

    expect(evidenceHtml).toContain("Observed By Layers");
    expect(evidenceHtml).toContain("Join Policy Rules");
    expect(evidenceHtml).toContain("Per-Layer Evidence");

    const missedHtml = renderToStaticMarkup(
      createElement(EvidencePanel, {
        snapshot: hhSnapshot,
        selectedCard: gapCard,
        selectedEntryId: gapCard.entry.nodeId,
        selectedNode: null,
        selectedEdge: null,
        modeDiff: diff,
        activeTab: "MISSED",
        onChangeTab: noop,
        onFocusNode: noop,
        onFocusEdge: noop,
        onCollapse: noop,
      }),
    );

    expect(missedHtml).toContain("Filter missed edges by cause");
    expect(missedHtml).toContain("Spring XML / DI wiring");
  });

  it("renders FiltersPopover with all graph filters and snapshot metadata", () => {
    const html = renderToStaticMarkup(
      createElement(FiltersPopover, {
        open: true,
        snapshot: hhSnapshot,
        targetDescription: "4-layer ground-truth fixture",
        filters: { includeTests: true, includeStructural: false, minConfidence: 0.5 },
        onToggleOpen: noop,
        onClose: noop,
        onChangeFilters: noop,
        onRequestFileUpload: noop,
      }),
    );

    expect(html).toContain("Hide test code");
    expect(html).toContain("Show class hierarchy");
    expect(html).toContain("Minimum confidence");
    expect(html).toContain("50%");
    expect(html).toContain("Load local snapshot");
    expect(html).toContain("Reset defaults");
  });

  it("renders HelpModal with 3-step walkthrough, legend, and keyboard shortcuts", () => {
    const html = renderToStaticMarkup(
      createElement(HelpModal, { open: true, onClose: noop }),
    );

    expect(html).toContain("How to Use the Séance Room");
    expect(html).toContain("3-Step Walkthrough");
    expect(html).toContain("Reading the Graph");
    expect(html).toContain("Expand graph full-width");
  });
});
