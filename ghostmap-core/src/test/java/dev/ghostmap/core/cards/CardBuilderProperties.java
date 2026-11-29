package dev.ghostmap.core.cards;

import dev.ghostmap.model.BlindSpotReport;
import dev.ghostmap.model.CanonicalId;
import dev.ghostmap.model.CanonicalId.EntryId;
import dev.ghostmap.model.CanonicalId.ExternalId;
import dev.ghostmap.model.CanonicalId.MethodId;
import dev.ghostmap.model.CanonicalId.SiteId;
import dev.ghostmap.model.CanonicalId.TypeId;
import dev.ghostmap.model.CardJson;
import dev.ghostmap.model.CodeVersion;
import dev.ghostmap.model.DispatchKind;
import dev.ghostmap.model.Edge;
import dev.ghostmap.model.EdgeId;
import dev.ghostmap.model.EdgeIds;
import dev.ghostmap.model.EdgeKind;
import dev.ghostmap.model.EdgeStatus;
import dev.ghostmap.model.Evidence;
import dev.ghostmap.model.ExercisedCoverage;
import dev.ghostmap.model.JsonValue.ArrayValue;
import dev.ghostmap.model.JsonValue.StringValue;
import dev.ghostmap.model.LayerId;
import dev.ghostmap.model.Node;
import dev.ghostmap.model.NodeKind;
import dev.ghostmap.model.Snapshot;
import dev.ghostmap.model.SourceLocation;
import dev.ghostmap.model.StaticRecall;
import dev.ghostmap.model.ToolInfo;
import dev.ghostmap.model.TransactionCard;
import dev.ghostmap.model.TransactionCard.CardGap;
import dev.ghostmap.model.TransactionCard.CardHop;
import net.jqwik.api.ForAll;
import net.jqwik.api.GenerationMode;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CardBuilderProperties {
    private static final String SNAPSHOT_HASH = "sha256:" + "4".repeat(64);
    private static final String CLASS_HASH = "sha256:" + "5".repeat(64);

    @Property(tries = 150, generation = GenerationMode.RANDOMIZED)
    void cardSatisfiesViaEdgeExistenceValidOrderGapsInsideHopsAndDeterminism(
            @ForAll @IntRange(min = 2, max = 7) int chainLength,
            @ForAll @IntRange(min = 0, max = 3) int extraEdges,
            @ForAll boolean includeCycle,
            @ForAll boolean includeLowConfidenceEdge,
            @ForAll boolean includeUnreachableUnresolved,
            @ForAll long seed) {
        Random random = new Random(seed);
        List<Node> nodes = new ArrayList<>();
        List<Edge> edges = new ArrayList<>();

        EntryId entry = new EntryId("http", "GET /items/" + Math.floorMod((int) seed, 100));
        nodes.add(new Node(entry, NodeKind.ENTRY, "GET /items", Optional.empty(), Map.of(
                "entryKind", new StringValue("HTTP"),
                "provenance", new ArrayValue(List.of(new StringValue("BYTECODE"))),
                "role", new StringValue("ENTRY"),
                "trigger", new StringValue(entry.trigger())),
                Optional.of(new SourceLocation("src/main/java/sample/Controller.java", 10, 12))));

        List<MethodId> methods = new ArrayList<>();
        String[] roles = {"CONTROLLER", "SERVICE", "DAO", "SERVICE", "DAO", "OTHER", "OTHER"};
        for (int index = 0; index < chainLength; index++) {
            TypeId owner = new TypeId("sample.Comp" + index);
            MethodId method = new MethodId(owner.binaryName(), "step" + index, "()V");
            methods.add(method);
            nodes.add(new Node(method, NodeKind.METHOD, method.name(), Optional.of(owner), Map.of(
                    "provenance", new ArrayValue(List.of(new StringValue("AST"), new StringValue("BYTECODE"))),
                    "role", new StringValue(roles[index % roles.length])),
                    Optional.of(new SourceLocation("src/main/java/sample/Comp" + index + ".java", 20 + index, 30 + index))));
        }

        ExternalId db = new ExternalId("jdbc", "items_" + Math.floorMod((int) (seed >>> 8), 20));
        nodes.add(new Node(db, NodeKind.EXTERNAL, db.target(), Optional.empty(), Map.of(
                "externalKind", new StringValue("jdbc"),
                "role", new StringValue("EXTERNAL")), Optional.empty()));

        // Entry -> method[0]
        edges.add(callEdge(entry, methods.get(0), 0.90, "Comp0.class", 0));
        for (int index = 0; index < chainLength - 1; index++) {
            double conf = 0.6 + random.nextDouble() * 0.35;
            edges.add(callEdge(methods.get(index), methods.get(index + 1), conf, "Comp" + index + ".class", index + 1));
        }
        edges.add(accessEdge(methods.get(chainLength - 1), db, 0.90, "Comp" + (chainLength - 1) + ".class", 10));

        // Optional cycle back to method[0]
        if (includeCycle && chainLength >= 2) {
            edges.add(callEdge(methods.get(chainLength - 1), methods.get(0), 0.85, "Cycle.class", 55));
        }

        // Optional shortcut edges inside the DAG
        for (int extra = 0; extra < extraEdges && chainLength >= 3; extra++) {
            int fromIdx = random.nextInt(chainLength - 1);
            int toIdx = fromIdx + 1 + random.nextInt(chainLength - 1 - fromIdx);
            edges.add(callEdge(methods.get(fromIdx), methods.get(toIdx), 0.75, "Extra.class", 70 + extra));
        }

        // Optional low-confidence edge below default 0.5 threshold
        if (includeLowConfidenceEdge) {
            MethodId lowTarget = new MethodId("sample.Weak", "maybe", "()V");
            nodes.add(new Node(lowTarget, NodeKind.METHOD, "maybe", Optional.of(new TypeId("sample.Weak")),
                    Map.of("role", new StringValue("OTHER")),
                    Optional.of(new SourceLocation("src/main/java/sample/Weak.java", 5, 6))));
            edges.add(callEdge(methods.get(0), lowTarget, 0.20, "Weak.class", 88));
        }

        // Reachable UNRESOLVED site in one of the chain methods
        MethodId gapHost = methods.get(Math.floorMod((int) (seed >>> 16), chainLength));
        SiteId gapSite = new SiteId(gapHost, 42);
        nodes.add(new Node(gapSite, NodeKind.SITE, "getBean@42", Optional.of(new TypeId(gapHost.binaryOwner())),
                Map.of("dynamicKind", new StringValue("GET_BEAN")),
                Optional.of(new SourceLocation("src/main/java/sample/Gap.java", 42, 42))));
        edges.add(unresolvedEdge(gapSite, DispatchKind.DYNAMIC, Optional.of("dynKey")));

        // Optional UNRESOLVED site in an unreachable method (must NOT appear as a gap on this card)
        if (includeUnreachableUnresolved) {
            MethodId isolated = new MethodId("sample.Isolated", "unused", "()V");
            SiteId isolatedSite = new SiteId(isolated, 7);
            nodes.add(new Node(isolated, NodeKind.METHOD, "unused", Optional.of(new TypeId("sample.Isolated")),
                    Map.of(), Optional.of(new SourceLocation("src/main/java/sample/Isolated.java", 7, 8))));
            nodes.add(new Node(isolatedSite, NodeKind.SITE, "invoke@7", Optional.of(new TypeId("sample.Isolated")),
                    Map.of(), Optional.of(new SourceLocation("src/main/java/sample/Isolated.java", 7, 7))));
            edges.add(unresolvedEdge(isolatedSite, DispatchKind.REFLECTION, Optional.empty()));
        }

        Snapshot original = snapshot(nodes, edges);
        List<Node> shuffledNodes = new ArrayList<>(nodes);
        List<Edge> shuffledEdges = new ArrayList<>(edges);
        Collections.shuffle(shuffledNodes, new Random(~seed));
        Collections.shuffle(shuffledEdges, new Random(seed ^ 0x9e3779b97f4a7c15L));
        Snapshot shuffled = snapshot(shuffledNodes, shuffledEdges);

        CardBuilder builder = new CardBuilder();
        TransactionCard card = builder.build(original, entry.trigger(), CardOptions.DEFAULT);
        TransactionCard fromShuffled = builder.build(shuffled, entry.trigger(), CardOptions.DEFAULT);

        // 1. Determinism & order independence
        assertEquals(card, fromShuffled);

        // 2. Schema validation passes on serialized output
        String json = CardJson.toJson(card);
        assertTrue(CardJson.validate(json).isEmpty());
        assertEquals(card, CardJson.fromJson(json));

        // 3. Property: viaEdge exists in snapshot & valid topological/BFS order
        Map<String, Edge> edgesById = new HashMap<>();
        original.edges().forEach(edge -> edgesById.put(edge.id().value(), edge));
        Map<String, Integer> seqByNode = new HashMap<>();
        int previousDepth = 0;
        for (int index = 0; index < card.hops().size(); index++) {
            CardHop hop = card.hops().get(index);
            assertEquals(index, hop.seq());
            assertTrue(hop.depth() >= previousDepth, "BFS hop depths must be non-decreasing");
            previousDepth = hop.depth();
            seqByNode.put(hop.nodeId(), hop.seq());
            if (index == 0) {
                assertTrue(hop.viaEdge().isEmpty());
                assertEquals(0, hop.depth());
            } else {
                String viaId = hop.viaEdge().orElseThrow();
                Edge viaEdge = edgesById.get(viaId);
                assertTrue(viaEdge != null, () -> "viaEdge missing from snapshot: " + viaId);
                assertTrue(viaEdge.confidence() >= CardOptions.DEFAULT_MIN_CONFIDENCE);
                assertEquals(hop.nodeId(), viaEdge.target().orElseThrow().value());
                String parentId = viaEdge.from() instanceof SiteId site
                        ? site.method().value() : viaEdge.from().value();
                assertTrue(seqByNode.containsKey(parentId), "parent hop must precede child hop");
                assertTrue(seqByNode.get(parentId) < hop.seq(), "topological seq ordering violated");
            }
        }
        assertEquals(card.hops().size(), card.summary().hopCount());

        // 4. Property: every gap lies inside a visited hop's method, and reachable gaps are not dropped
        for (CardGap gap : card.gaps()) {
            assertTrue(seqByNode.containsKey(gap.fromNodeId()),
                    () -> "gap fromNodeId is not a hop in the card: " + gap.fromNodeId());
        }
        assertTrue(card.gaps().stream().anyMatch(gap -> gap.siteId().equals(gapSite.value())
                && gap.fromNodeId().equals(gapHost.value())));
        if (includeUnreachableUnresolved) {
            assertTrue(card.gaps().stream().noneMatch(gap -> gap.fromNodeId().contains("sample.Isolated")));
        }
    }

    private static Edge.Resolved callEdge(CanonicalId from, CanonicalId to, double confidence,
                                          String classFile, int offset) {
        EdgeId id = EdgeIds.canonical(EdgeKind.CALLS, from, Optional.of(to), Optional.empty());
        return new Edge.Resolved(id, EdgeKind.CALLS, from, to, Optional.empty(), Set.of(LayerId.BYTECODE),
                confidence, List.of("R02"),
                List.of(new Evidence.Bytecode(classFile, offset, "invokevirtual", "sample/Target", "run", "()V")),
                DispatchKind.VIRTUAL, List.of(), EdgeStatus.PREDICTED);
    }

    private static Edge.Resolved accessEdge(MethodId from, ExternalId to, double confidence,
                                            String classFile, int offset) {
        SiteId site = new SiteId(from, offset);
        EdgeId id = EdgeIds.canonical(EdgeKind.ACCESSES, from, Optional.of(to), Optional.of(site));
        return new Edge.Resolved(id, EdgeKind.ACCESSES, from, to, Optional.of(site), Set.of(LayerId.BYTECODE),
                confidence, List.of("R10"),
                List.of(new Evidence.Bytecode(classFile, offset, "invokevirtual",
                        "org/springframework/jdbc/core/JdbcTemplate", "query", "(Ljava/lang/String;)Ljava/util/List;")),
                DispatchKind.STATIC, List.of(), EdgeStatus.PREDICTED);
    }

    private static Edge.Unresolved unresolvedEdge(SiteId site, DispatchKind dispatch, Optional<String> key) {
        EdgeId id = EdgeIds.canonical(EdgeKind.UNRESOLVED, site, Optional.empty(), Optional.of(site));
        return new Edge.Unresolved(id, site, site, Set.of(LayerId.BYTECODE), 0.30, List.of("R07"),
                List.of(new Evidence.Bytecode("Dynamic.class", site.bytecodeOffset(), "invokeinterface",
                        "org/springframework/context/ApplicationContext", "getBean",
                        "(Ljava/lang/String;)Ljava/lang/Object;")),
                dispatch, List.of(), key);
    }

    private static Snapshot snapshot(List<Node> nodes, List<Edge> edges) {
        return new Snapshot(Snapshot.SCHEMA, SNAPSHOT_HASH,
                new CodeVersion("https://github.com/example/ghost-map", "abcdef1234", false, CLASS_HASH,
                        Instant.parse("2026-11-29T00:00:00Z")),
                new ToolInfo("ghostmap", "0.1.0", "jp/v1"),
                Set.of(LayerId.AST, LayerId.BYTECODE),
                List.of(),
                nodes,
                edges,
                new BlindSpotReport(Map.of("BYTECODE", (long) edges.size()), Map.of(), 0,
                        new ExercisedCoverage(0, nodes.size()),
                        new StaticRecall(OptionalDouble.empty(), OptionalDouble.empty()),
                        "Synthetic property test snapshot."));
    }
}
