import fc from "fast-check";
import { describe, expect, it } from "vitest";
import hauntedHouseCardsRaw from "../../public/data/haunted-house.cards.json";
import hauntedHouseSnapshotRaw from "../../public/data/haunted-house.ghostmap.json";
import springFrameworkCardsRaw from "../../public/data/spring-framework-petclinic.cards.json";
import springFrameworkSnapshotRaw from "../../public/data/spring-framework-petclinic.ghostmap.json";
import springPetclinicCardsRaw from "../../public/data/spring-petclinic.cards.json";
import springPetclinicSnapshotRaw from "../../public/data/spring-petclinic.ghostmap.json";
import targetsManifestRaw from "../../public/data/targets.json";
import { buildGitHubLineUrl } from "./githubLinks";
import type {
  CodeVersion,
  DispatchKind,
  EdgeKind,
  EdgeStatus,
  LayerId,
  NodeKind,
  Snapshot,
  SnapshotEdge,
  SnapshotNode,
  TransactionCard,
  ViewMode,
} from "./types";
import {
  classifyEdgeStyle,
  computeModeDiff,
  edgeOpacity,
  extractEntryList,
  isAstEdge,
  toCytoscapeElements,
} from "./viewModel";

const ALL_LAYERS: LayerId[] = ["AST", "BYTECODE", "WIRING", "RUNTIME"];
const NODE_KINDS: NodeKind[] = ["TYPE", "METHOD", "FIELD", "BEAN", "ENTRY", "EXTERNAL", "SITE"];
const RESOLVED_EDGE_KINDS: EdgeKind[] = [
  "CALLS",
  "INJECTS",
  "BINDS",
  "EXTENDS",
  "IMPLEMENTS",
  "OVERRIDES",
  "READS_CONFIG",
  "ACCESSES",
  "PHANTOM",
];
const RESOLVED_STATUSES: EdgeStatus[] = ["CONFIRMED", "PREDICTED", "CANDIDATE", "PHANTOM"];
const DISPATCH_KINDS: DispatchKind[] = [
  "STATIC",
  "VIRTUAL",
  "INTERFACE",
  "DYNAMIC",
  "REFLECTION",
  "PROXY",
  "LAMBDA",
  "REGISTRY",
];

const arbNonEmptyLayers = fc
  .subarray(ALL_LAYERS, { minLength: 1 })
  .map((layers) => [...new Set(layers)]);

const arbSnapshot = fc
  .integer({ min: 2, max: 12 })
  .chain((nodeCount) => {
    const nodeArbs = Array.from({ length: nodeCount }, (_, idx) =>
      fc.record({
        kind: fc.constantFrom(...NODE_KINDS),
        generated: fc.boolean(),
        isEntry: fc.boolean(),
      }).map(({ kind, generated }): SnapshotNode => {
        const prefix =
          kind === "METHOD"
            ? "m:sample.App#fn"
            : kind === "BEAN"
              ? "b:app.xml#bean"
              : kind === "ENTRY"
                ? "e:http:GET /r"
                : kind === "EXTERNAL"
                  ? "x:jdbc:tbl"
                  : kind === "SITE"
                    ? "s:m:sample.App#fn0()V@"
                    : kind === "FIELD"
                      ? "f:sample.App#fld"
                      : "t:sample.Type";
        const suffix = kind === "METHOD" ? `${idx}()V` : `${idx}`;
        return {
          id: `${prefix}${suffix}`,
          kind,
          name: `node${idx}`,
          owner: kind === "METHOD" || kind === "FIELD" ? "t:sample.App" : null,
          attrs: {
            generated,
            ...(kind === "ENTRY" ? { entryKind: "HTTP", trigger: `GET /r${idx}` } : {}),
          },
          loc: { file: `src/main/java/sample/Node${idx}.java`, line: idx + 1 },
        };
      }),
    );

    return fc.tuple(...nodeArbs).chain((nodes) => {
      const nodeIds = nodes.map((n) => n.id);
      const edgeArb = fc
        .record({
          from: fc.constantFrom(...nodeIds),
          to: fc.constantFrom(...nodeIds),
          unresolved: fc.boolean(),
          kind: fc.constantFrom(...RESOLVED_EDGE_KINDS),
          status: fc.constantFrom(...RESOLVED_STATUSES),
          dispatch: fc.constantFrom(...DISPATCH_KINDS),
          provenance: arbNonEmptyLayers,
          confidence: fc.double({ min: 0, max: 1, noNaN: true, noDefaultInfinity: true }),
          partialKey: fc.option(fc.constantFrom("getBean(var)", "registry.get(key)"), { nil: null }),
        })
        .map((raw): SnapshotEdge => {
          if (raw.unresolved) {
            const nonAst = raw.provenance.filter((layer) => layer !== "AST");
            const siteId = "s:m:sample.App#fn0()V@1";
            return {
              id: "sha256:placeholder",
              kind: "UNRESOLVED",
              from: siteId,
              to: null,
              site: siteId,
              provenance: nonAst.length > 0 ? nonAst : ["BYTECODE"],
              confidence: 0,
              rules: ["R07"],
              evidence: [{ layer: "BYTECODE", class: "sample/App.class", offset: 1 }],
              dispatch: raw.dispatch,
              status: "UNRESOLVED",
              partialKey: raw.partialKey,
            };
          }
          const finalStatus: EdgeStatus = raw.kind === "PHANTOM" ? "PHANTOM" : raw.status;
          const finalProv: LayerId[] =
            finalStatus === "PHANTOM" ? ["RUNTIME"] : raw.provenance;
          return {
            id: "sha256:placeholder",
            kind: finalStatus === "PHANTOM" ? "PHANTOM" : raw.kind,
            from: raw.from,
            to: raw.to,
            site: null,
            provenance: finalProv,
            confidence: Number(raw.confidence.toFixed(4)),
            rules: ["R02"],
            evidence: finalProv.map((layer) => ({ layer })),
            dispatch: raw.dispatch,
            status: finalStatus,
          };
        });

      return fc.array(edgeArb, { minLength: 0, maxLength: 24 }).map((edges): Snapshot => {
        // Assign unique canonical ids and per-site offsets for unresolved edges
        const dedupedEdges = edges.map((edge, idx): SnapshotEdge => {
          const id = `sha256:${String(idx).padStart(4, "0")}`;
          if (edge.status === "UNRESOLVED") {
            const siteId = `s:m:sample.App#fn0()V@${idx + 1}`;
            return {
              ...edge,
              id,
              from: siteId,
              site: siteId,
              evidence: [{ layer: "BYTECODE", class: "sample/App.class", offset: idx + 1 }],
            };
          }
          return { ...edge, id };
        });
        return {
          schema: "ghostmap.snapshot/v1",
          snapshotId: "sha256:" + "a".repeat(64),
          codeVersion: {
            repo: "https://github.com/example/ghost-map.git",
            commit: "1234567890abcdef",
            dirty: false,
            classHash: "sha256:" + "b".repeat(64),
          },
          tool: { name: "ghostmap", version: "0.1.0", joinPolicy: "jp/v1" },
          layersRun: ALL_LAYERS,
          nodes,
          edges: dedupedEdges,
          report: {
            edgesByProvenance: {},
            unresolvedSites: {},
            phantomEdges: dedupedEdges.filter((e) => e.status === "PHANTOM").length,
            exercised: { methodsExercised: 0, methodsInScope: nodeCount },
            staticRecallOnExercised: { astOnly: null, ghostMap: null },
            caveat: "Recall is measured only over code exercised by the recorded workloads.",
          },
        };
      });
    });
  });

function shuffleWithOrder<T>(items: readonly T[], order: readonly number[]): T[] {
  return items
    .map((item, idx) => ({ item, key: order[idx % Math.max(1, order.length)] ?? idx }))
    .sort((a, b) => a.key - b.key)
    .map((entry) => entry.item);
}

describe("snapshot to view-model fast-check properties", () => {
  it("preserves referential integrity: every emitted edge endpoint exists in emitted nodes", () => {
    fc.assert(
      fc.property(
        arbSnapshot,
        fc.constantFrom<ViewMode>("GHOST_MAP", "AST_ONLY"),
        fc.boolean(),
        fc.boolean(),
        fc.double({ min: 0, max: 1, noNaN: true, noDefaultInfinity: true }),
        (snapshot, mode, includeTests, includeStructural, minConfidence) => {
          const result = toCytoscapeElements(snapshot, {
            mode,
            scope: "ALL",
            includeTests,
            includeStructural,
            minConfidence,
          });
          const nodeIds = new Set(result.nodes.map((n) => n.data.id));
          for (const edge of result.edges) {
            expect(nodeIds.has(edge.data.source)).toBe(true);
            expect(nodeIds.has(edge.data.target)).toBe(true);
          }
          expect(result.stats.visibleNodes).toBe(result.nodes.length);
          expect(result.stats.visibleEdges).toBe(result.edges.length);
        },
      ),
      { numRuns: 120 },
    );
  });

  it("enforces AST-only purity and exact edge partition conservation", () => {
    fc.assert(
      fc.property(
        arbSnapshot,
        fc.boolean(),
        fc.boolean(),
        fc.double({ min: 0, max: 1, noNaN: true, noDefaultInfinity: true }),
        (snapshot, includeTests, includeStructural, minConfidence) => {
          const edgesById = new Map(snapshot.edges.map((e) => [e.id, e]));
          const astResult = toCytoscapeElements(snapshot, {
            mode: "AST_ONLY",
            scope: "ALL",
            includeTests,
            includeStructural,
            minConfidence,
          });
          const fullResult = toCytoscapeElements(snapshot, {
            mode: "GHOST_MAP",
            scope: "ALL",
            includeTests,
            includeStructural,
            minConfidence,
          });
          const diff = computeModeDiff(snapshot, {
            includeTests,
            includeStructural,
            minConfidence,
          });

          for (const edge of astResult.edges) {
            const raw = edgesById.get(edge.data.id);
            expect(raw).toBeDefined();
            expect(isAstEdge(raw!)).toBe(true);
            expect(edge.data.missedByAst).toBe(false);
          }

          expect(astResult.stats.astEdges + astResult.stats.missedByAstEdges).toBe(
            astResult.stats.totalEligibleEdges,
          );
          expect(astResult.edges.length).toBe(diff.astEdges);
          expect(fullResult.edges.length).toBe(diff.totalEdges);
          expect(diff.astEdges + diff.missedByAstCount).toBe(diff.totalEdges);
          expect(diff.missedEdges.length).toBe(diff.missedByAstCount);
        },
      ),
      { numRuns: 120 },
    );
  });

  it("never silently drops UNRESOLVED edges in Ghost Map mode", () => {
    fc.assert(
      fc.property(arbSnapshot, (snapshot) => {
        const result = toCytoscapeElements(snapshot, {
          mode: "GHOST_MAP",
          scope: "ALL",
          includeTests: true,
          includeStructural: true,
          minConfidence: 0,
        });
        const emittedById = new Map(result.edges.map((e) => [e.data.id, e.data]));
        const ghostNodeIds = new Set(
          result.nodes.filter((n) => n.data.isGhost).map((n) => n.data.id),
        );

        for (const edge of snapshot.edges) {
          if (edge.status === "UNRESOLVED") {
            const emitted = emittedById.get(edge.id);
            expect(emitted).toBeDefined();
            expect(emitted?.style).toBe("unresolved");
            expect(emitted?.target.startsWith("ghost:")).toBe(true);
            expect(ghostNodeIds.has(emitted!.target)).toBe(true);
          }
        }
      }),
      { numRuns: 100 },
    );
  });

  it("is deterministic and order-independent under node and edge permutations", () => {
    fc.assert(
      fc.property(
        arbSnapshot,
        fc.array(fc.integer({ min: 0, max: 1000 }), { minLength: 1, maxLength: 32 }),
        fc.constantFrom<ViewMode>("GHOST_MAP", "AST_ONLY"),
        (snapshot, permutationKeys, mode) => {
          const permuted: Snapshot = {
            ...snapshot,
            nodes: shuffleWithOrder(snapshot.nodes, permutationKeys),
            edges: shuffleWithOrder(snapshot.edges, [...permutationKeys].reverse()),
          };

          const opts = {
            mode,
            scope: "ALL" as const,
            includeTests: true,
            includeStructural: true,
            minConfidence: 0,
          };

          expect(toCytoscapeElements(permuted, opts)).toEqual(
            toCytoscapeElements(snapshot, opts),
          );
          expect(extractEntryList(permuted, [])).toEqual(extractEntryList(snapshot, []));
          expect(
            computeModeDiff(permuted, {
              includeTests: true,
              includeStructural: true,
              minConfidence: 0,
            }),
          ).toEqual(
            computeModeDiff(snapshot, {
              includeTests: true,
              includeStructural: true,
              minConfidence: 0,
            }),
          );
        },
      ),
      { numRuns: 100 },
    );
  });

  it("maps confidence monotonically to edge opacity in [0.25, 1.0]", () => {
    fc.assert(
      fc.property(
        fc.double({ min: 0, max: 1, noNaN: true, noDefaultInfinity: true }),
        fc.double({ min: 0, max: 1, noNaN: true, noDefaultInfinity: true }),
        (a, b) => {
          const low = Math.min(a, b);
          const high = Math.max(a, b);
          const lowOp = edgeOpacity(low);
          const highOp = edgeOpacity(high);
          expect(lowOp).toBeGreaterThanOrEqual(0.25);
          expect(highOp).toBeLessThanOrEqual(1.0);
          expect(lowOp).toBeLessThanOrEqual(highOp);
        },
      ),
      { numRuns: 200 },
    );
  });

  it("builds safe GitHub line URLs only for clean repo-relative sources and pinned commits", () => {
    const version: CodeVersion = {
      repo: "https://github.com/xiongxi111-gif/ghost-map.git",
      commit: "84857ed4f3ed2e88cfda837c5ce708573c287a43",
      dirty: false,
      classHash: "sha256:" + "0".repeat(64),
    };

    fc.assert(
      fc.property(
        fc.constantFrom("src/main/java/Foo.java", "fixtures/haunted-house/Bar.java", "config/app.xml"),
        fc.integer({ min: 1, max: 10000 }),
        (file, line) => {
          const url = buildGitHubLineUrl(version, { file, line });
          expect(url).toBe(
            `https://github.com/xiongxi111-gif/ghost-map/blob/${version.commit}/${file}#L${line}`,
          );
        },
      ),
    );

    expect(buildGitHubLineUrl(version, { file: "classes/Foo.class", line: 10 })).toBeUndefined();
    expect(buildGitHubLineUrl(version, { file: "../secret.java", line: 10 })).toBeUndefined();
    expect(buildGitHubLineUrl(version, { file: "/abs/Foo.java", line: 10 })).toBeUndefined();
    expect(
      buildGitHubLineUrl({ ...version, commit: "UNVERSIONED" }, { file: "src/Foo.java", line: 5 }),
    ).toBeUndefined();
  });
});

describe("haunted-house four-layer snapshot and cards golden checks", () => {
  const snapshot = hauntedHouseSnapshotRaw as unknown as Snapshot;
  const cards = hauntedHouseCardsRaw as unknown as TransactionCard[];

  it("loads all four layers, 6 pre-built cards, and explicit UNRESOLVED gaps", () => {
    expect(snapshot.layersRun).toEqual(expect.arrayContaining(["AST", "BYTECODE", "WIRING", "RUNTIME"]));
    const entries = extractEntryList(snapshot, cards);
    expect(entries.length).toBe(6);
    const entriesWithGaps = entries.filter((entry) => (entry.gapCount ?? 0) > 0);
    expect(entriesWithGaps.length).toBe(3);

    const visitCard = cards.find((c) => c.entry.trigger.endsWith("HauntedHouseTour#visit"));
    expect(visitCard).toBeDefined();
    expect(visitCard!.hops.length).toBeGreaterThanOrEqual(5);
    expect(visitCard!.hops[0].loc.url).toMatch(
      /^https:\/\/github\.com\/xiongxi111-gif\/ghost-map\/blob\/[0-9a-f]+\/fixtures\/haunted-house\/.*#L\d+$/,
    );
  });

  it("demonstrates AST-only blind spots versus full four-layer Ghost Map", () => {
    const baseOpts = {
      scope: "ALL" as const,
      includeTests: false,
      includeStructural: false,
      minConfidence: 0,
    };
    const astView = toCytoscapeElements(snapshot, { ...baseOpts, mode: "AST_ONLY" });
    const fullView = toCytoscapeElements(snapshot, { ...baseOpts, mode: "GHOST_MAP" });
    const diff = computeModeDiff(snapshot, baseOpts);

    expect(astView.edges.length).toBeGreaterThan(0);
    expect(fullView.edges.length).toBeGreaterThan(astView.edges.length);
    expect(diff.missedByAstCount).toBeGreaterThan(0);
    expect(diff.byMissingCause.SPRING_WIRING).toBeGreaterThan(0);
    expect(diff.byMissingCause.UNRESOLVED_SITE).toBeGreaterThan(0);

    // Every edge style classifies cleanly
    for (const edge of snapshot.edges) {
      const spec = classifyEdgeStyle(edge);
      expect(spec.opacity).toBeGreaterThanOrEqual(0.25);
      expect(spec.opacity).toBeLessThanOrEqual(1.0);
    }
  });

  it("publishes valid four-layer snapshots and multi-hop HTTP cards for all three demo targets", () => {
    expect(targetsManifestRaw.defaultTarget).toBe("haunted-house");
    expect(targetsManifestRaw.targets.map((t) => t.id)).toEqual([
      "haunted-house",
      "spring-petclinic",
      "spring-framework-petclinic",
    ]);

    const petclinicSnap = springPetclinicSnapshotRaw as unknown as Snapshot;
    const petclinicCards = springPetclinicCardsRaw as unknown as TransactionCard[];
    expect(petclinicSnap.layersRun).toEqual(
      expect.arrayContaining(["AST", "BYTECODE", "WIRING", "RUNTIME"]),
    );
    expect(petclinicCards.length).toBeGreaterThanOrEqual(15);
    const showOwnerCard = petclinicCards.find((c) => c.entry.trigger === "GET /owners/{ownerId}");
    expect(showOwnerCard).toBeDefined();
    expect(showOwnerCard!.hops.length).toBeGreaterThan(2);
    expect(showOwnerCard!.hops[0].loc.url).toContain(
      "https://github.com/spring-projects/spring-petclinic/blob/500158f732419217507c7656904b8e6aa1bcc0d6/",
    );

    const sfpSnap = springFrameworkSnapshotRaw as unknown as Snapshot;
    const sfpCards = springFrameworkCardsRaw as unknown as TransactionCard[];
    expect(sfpSnap.layersRun).toEqual(
      expect.arrayContaining(["AST", "BYTECODE", "WIRING", "RUNTIME"]),
    );
    expect(sfpCards.length).toBeGreaterThanOrEqual(15);
    const sfpOwnerCard = sfpCards.find((c) => c.entry.trigger === "GET /owners/{ownerId}");
    expect(sfpOwnerCard).toBeDefined();
    expect(sfpOwnerCard!.hops.length).toBeGreaterThan(2);
    expect(sfpOwnerCard!.hops[0].loc.url).toContain(
      "https://github.com/spring-petclinic/spring-framework-petclinic/blob/d980667952cdfd9c69e87cce2efadc89938af6f0/",
    );
  });
});
