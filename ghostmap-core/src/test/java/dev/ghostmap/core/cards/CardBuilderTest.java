package dev.ghostmap.core.cards;

import dev.ghostmap.core.join.JoinPolicy;
import dev.ghostmap.core.join.JoinedGraph;
import dev.ghostmap.core.layer.LayerInput;
import dev.ghostmap.core.layer.bytecode.BytecodeLayer;
import dev.ghostmap.core.layer.source.SourceLayer;
import dev.ghostmap.core.layer.wiring.WiringLayer;
import dev.ghostmap.model.BlindSpotReport;
import dev.ghostmap.model.CanonicalId.EntryId;
import dev.ghostmap.model.CanonicalId.ExternalId;
import dev.ghostmap.model.CanonicalId.MethodId;
import dev.ghostmap.model.CanonicalId.SiteId;
import dev.ghostmap.model.CanonicalId.TypeId;
import dev.ghostmap.model.CardJson;
import dev.ghostmap.model.CodeVersion;
import dev.ghostmap.model.DispatchKind;
import dev.ghostmap.model.Edge;
import dev.ghostmap.model.EdgeIds;
import dev.ghostmap.model.EdgeKind;
import dev.ghostmap.model.EdgeStatus;
import dev.ghostmap.model.Evidence;
import dev.ghostmap.model.ExercisedCoverage;
import dev.ghostmap.model.JsonValue.ArrayValue;
import dev.ghostmap.model.JsonValue.NumberValue;
import dev.ghostmap.model.JsonValue.ObjectValue;
import dev.ghostmap.model.JsonValue.StringValue;
import dev.ghostmap.model.LayerId;
import dev.ghostmap.model.Node;
import dev.ghostmap.model.NodeKind;
import dev.ghostmap.model.Snapshot;
import dev.ghostmap.model.SourceLocation;
import dev.ghostmap.model.StaticRecall;
import dev.ghostmap.model.ToolInfo;
import dev.ghostmap.model.TransactionCard;
import dev.ghostmap.model.TransactionCard.AspectKind;
import dev.ghostmap.model.TransactionCard.CardRole;
import dev.ghostmap.model.TransactionCard.EntryKind;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CardBuilderTest {
    private static final String SNAPSHOT_HASH = "sha256:" + "1".repeat(64);
    private static final String CLASS_HASH = "sha256:" + "2".repeat(64);

    @Test
    void buildsCardThroughControllerServiceDaoToDbWithGapsPhantomsAndGithubUrls() {
        EntryId entry = new EntryId("http", "GET /owners/{ownerId}");
        MethodId controller = new MethodId("sample.OwnerController", "showOwner", "(I)V");
        MethodId service = new MethodId("sample.OwnerService", "loadOwner", "(I)V");
        MethodId dao = new MethodId("sample.OwnerDao", "findById", "(I)V");
        MethodId jdkHelper = new MethodId("java.lang.StringBuilder", "append", "(Ljava/lang/String;)Ljava/lang/StringBuilder;");
        ExternalId db = new ExternalId("jdbc", "owners");
        SiteId gapSite = new SiteId(service, 19);
        MethodId phantomTarget = new MethodId("sample.DynamicAudit", "record", "()V");

        List<Node> nodes = List.of(
                new Node(entry, NodeKind.ENTRY, "GET /owners/{ownerId}", Optional.empty(), Map.of(
                        "entryKind", new StringValue("HTTP"),
                        "provenance", new ArrayValue(List.of(new StringValue("BYTECODE"))),
                        "role", new StringValue("ENTRY"),
                        "trigger", new StringValue("GET /owners/{ownerId}")),
                        Optional.of(new SourceLocation("src/main/java/sample/OwnerController.java", 14, 14))),
                new Node(controller, NodeKind.METHOD, "showOwner", Optional.of(new TypeId("sample.OwnerController")),
                        Map.of("role", new StringValue("CONTROLLER")),
                        Optional.of(new SourceLocation("src/main/java/sample/OwnerController.java", 15, 20))),
                new Node(service, NodeKind.METHOD, "loadOwner", Optional.of(new TypeId("sample.OwnerService")),
                        Map.of("role", new StringValue("SERVICE"),
                                "aspects", new ArrayValue(List.of(
                                        new ObjectValue(Map.of(
                                                "kind", new StringValue("TRANSACTION"),
                                                "detail", new StringValue("@Transactional"))),
                                        new ObjectValue(Map.of(
                                                "kind", new StringValue("BRANCH"),
                                                "detail", new StringValue("branches=2"),
                                                "loc", new ObjectValue(Map.of(
                                                        "file", new StringValue("src/main/java/sample/OwnerService.java"),
                                                        "line", new NumberValue(BigDecimal.valueOf(31))))))))),
                        Optional.of(new SourceLocation("src/main/java/sample/OwnerService.java", 28, 40))),
                new Node(dao, NodeKind.METHOD, "findById", Optional.of(new TypeId("sample.OwnerDao")),
                        Map.of("role", new StringValue("DAO"),
                                "aspects", new ArrayValue(List.of(new ObjectValue(Map.of(
                                        "kind", new StringValue("DB_ACCESS"),
                                        "detail", new StringValue("jdbc:owners (JdbcTemplate.query)")))))),
                        Optional.of(new SourceLocation("src/main/java/sample/OwnerDao.java", 12, 18))),
                new Node(jdkHelper, NodeKind.METHOD, "append", Optional.of(new TypeId("java.lang.StringBuilder")),
                        Map.of(), Optional.empty()),
                new Node(db, NodeKind.EXTERNAL, "owners", Optional.empty(),
                        Map.of("externalKind", new StringValue("jdbc"), "role", new StringValue("EXTERNAL")),
                        Optional.empty()),
                new Node(gapSite, NodeKind.SITE, "getBean@19", Optional.of(new TypeId("sample.OwnerService")),
                        Map.of("dynamicKind", new StringValue("GET_BEAN")),
                        Optional.of(new SourceLocation("src/main/java/sample/OwnerService.java", 35, 35))),
                new Node(phantomTarget, NodeKind.METHOD, "record", Optional.of(new TypeId("sample.DynamicAudit")),
                        Map.of(), Optional.empty()));

        List<Edge> edges = List.of(
                resolved(EdgeKind.CALLS, entry, controller, Optional.empty(), 0.90,
                        new Evidence.Bytecode("OwnerController.class", 0, "entry", "sample/OwnerController", "showOwner", "(I)V")),
                resolved(EdgeKind.CALLS, controller, service, Optional.empty(), 0.96,
                        new Evidence.Ast("src/main/java/sample/OwnerController.java", 18, "service.loadOwner(id)")),
                resolved(EdgeKind.CALLS, service, dao, Optional.empty(), 0.94,
                        new Evidence.Ast("src/main/java/sample/OwnerService.java", 33, "dao.findById(id)")),
                resolved(EdgeKind.CALLS, service, jdkHelper, Optional.empty(), 0.90,
                        new Evidence.Bytecode("OwnerService.class", 11, "invokevirtual", "java/lang/StringBuilder",
                                "append", "(Ljava/lang/String;)Ljava/lang/StringBuilder;")),
                resolved(EdgeKind.ACCESSES, dao, db, Optional.of(new SiteId(dao, 7)), 0.90,
                        new Evidence.Bytecode("OwnerDao.class", 7, "invokevirtual",
                                "org/springframework/jdbc/core/JdbcTemplate", "query", "(Ljava/lang/String;)Ljava/util/List;")),
                new Edge.Unresolved(EdgeIds.canonical(EdgeKind.UNRESOLVED, gapSite, Optional.empty(), Optional.of(gapSite)),
                        gapSite, gapSite, Set.of(LayerId.BYTECODE), 0.30, List.of("R07"),
                        List.of(new Evidence.Bytecode("OwnerService.class", 19, "invokeinterface",
                                "org/springframework/context/ApplicationContext", "getBean",
                                "(Ljava/lang/String;)Ljava/lang/Object;")),
                        DispatchKind.DYNAMIC, List.of(), Optional.of("audit.")),
                new Edge.Resolved(EdgeIds.canonical(EdgeKind.PHANTOM, service, Optional.of(phantomTarget), Optional.of(gapSite)),
                        EdgeKind.PHANTOM, service, phantomTarget, Optional.of(gapSite), Set.of(LayerId.RUNTIME),
                        0.99, List.of("R08"), List.of(new Evidence.Runtime("run-1", 4)),
                        DispatchKind.DYNAMIC, List.of(), EdgeStatus.PHANTOM));

        Snapshot snapshot = new Snapshot(Snapshot.SCHEMA, SNAPSHOT_HASH,
                new CodeVersion("https://github.com/example/petclinic.git", "abc123def", false, CLASS_HASH,
                        Instant.parse("2026-11-29T00:00:00Z")),
                new ToolInfo("ghostmap", "0.1.0", "jp/v1"),
                Set.of(LayerId.AST, LayerId.BYTECODE, LayerId.WIRING, LayerId.RUNTIME),
                List.of(), nodes, edges,
                new BlindSpotReport(Map.of("BYTECODE", 7L), Map.of(), 1,
                        new ExercisedCoverage(2, 5),
                        new StaticRecall(OptionalDouble.empty(), OptionalDouble.empty()),
                        "Test snapshot."));

        CardBuilder builder = new CardBuilder();
        TransactionCard card = builder.build(snapshot, "GET /owners/{ownerId}");

        assertEquals(TransactionCard.SCHEMA, card.schema());
        assertEquals(SNAPSHOT_HASH, card.snapshotId());
        assertEquals("abc123def", card.codeVersion().commit());
        assertFalse(card.codeVersion().dirty());
        assertEquals(CLASS_HASH, card.codeVersion().classHash());
        assertEquals(EntryKind.HTTP, card.entry().kind());
        assertEquals("GET /owners/{ownerId}", card.entry().trigger());

        // Framework java.lang.StringBuilder hop collapsed; 5 hops remain: ENTRY -> CONTROLLER -> SERVICE -> DAO -> DB
        assertEquals(5, card.hops().size());
        assertEquals(List.of(CardRole.ENTRY, CardRole.CONTROLLER, CardRole.SERVICE, CardRole.DAO, CardRole.DB),
                card.hops().stream().map(TransactionCard.CardHop::role).toList());
        assertEquals(
                "https://github.com/example/petclinic/blob/abc123def/src/main/java/sample/OwnerController.java#L15",
                card.hops().get(1).loc().url().orElseThrow());

        // Aspects on SERVICE hop
        assertEquals(List.of(AspectKind.TRANSACTION, AspectKind.BRANCH),
                card.hops().get(2).aspects().stream().map(TransactionCard.CardAspect::kind).toList());

        // Explicit UNRESOLVED gap with linked phantom target
        assertEquals(1, card.gaps().size());
        TransactionCard.CardGap gap = card.gaps().getFirst();
        assertEquals(gapSite.value(), gap.siteId());
        assertEquals(service.value(), gap.fromNodeId());
        assertEquals("DYNAMIC", gap.dispatch());
        assertEquals(Optional.of("audit."), gap.partialKey());
        assertEquals(List.of(phantomTarget.value()), gap.phantomsObserved());

        // Summary & schema validation
        assertEquals(5, card.summary().hopCount());
        assertEquals(0.90, card.summary().minConfidence());
        assertTrue(card.summary().touches().contains("x:jdbc:owners"));
        String json = CardJson.toJson(card);
        assertTrue(CardJson.validate(json).isEmpty());
        assertEquals(card, CardJson.fromJson(json));
        assertEquals(1, builder.buildAll(snapshot).size());
        assertThrows(IllegalArgumentException.class, () -> builder.build(snapshot, "GET /missing"));
    }

    @Test
    void hauntedHouseProducesValidatedCardsWithHopsAspectsAndGenuineUnresolvedGaps() {
        Path repoRoot = Files.isDirectory(Path.of("fixtures/haunted-house"))
                ? Path.of(".").toAbsolutePath().normalize()
                : Path.of("..").toAbsolutePath().normalize();
        Path fixtureSrc = repoRoot.resolve("fixtures/haunted-house/src/main/java");
        Path fixtureClasses = repoRoot.resolve("fixtures/haunted-house/target/classes");
        Path fixtureResources = repoRoot.resolve("fixtures/haunted-house/src/main/resources");
        if (!Files.isDirectory(fixtureClasses)) {
            return;
        }
        var source = new SourceLayer().analyse(new LayerInput(fixtureSrc));
        var bytecode = new BytecodeLayer().analyse(LayerInput.forClassRoots(fixtureClasses));
        var wiring = new WiringLayer().analyse(new LayerInput(Optional.empty(), List.of(fixtureClasses),
                List.of(fixtureResources)));
        JoinedGraph graph = new JoinPolicy().join(source, bytecode, wiring);

        Snapshot snapshot = new Snapshot(Snapshot.SCHEMA, SNAPSHOT_HASH,
                new CodeVersion("https://github.com/xiongxi111-gif/ghost-map", "30b1f3e", false, CLASS_HASH,
                        Instant.parse("2026-11-29T00:00:00Z")),
                new ToolInfo("ghostmap", "0.1.0", JoinPolicy.VERSION),
                Set.of(LayerId.AST, LayerId.BYTECODE, LayerId.WIRING),
                List.of(), graph.nodes(), graph.modelEdges(),
                new BlindSpotReport(Map.of("BYTECODE", (long) graph.modelEdges().size()), Map.of(), 0,
                        new ExercisedCoverage(0, graph.nodes().size()),
                        new StaticRecall(OptionalDouble.empty(), OptionalDouble.empty()),
                        "Haunted-house static snapshot for card test."));

        CardBuilder builder = new CardBuilder();

        // 1. Tour entry reaches HauntingService -> JdbcSpiritRepository -> x:jdbc:spirits (DB) + WhisperingAnnouncer
        MethodId visit = new MethodId("dev.ghostmap.fixtures.hauntedhouse.HauntedHouseTour",
                "visit", "(Ljava/lang/String;)Ljava/lang/String;");
        TransactionCard tourCard = builder.buildFromNode(snapshot, visit, CardOptions.DEFAULT);
        assertTrue(CardJson.validate(CardJson.toJson(tourCard)).isEmpty());
        assertTrue(tourCard.hops().stream().anyMatch(hop ->
                hop.nodeId().contains("HauntingService#recordSighting")
                        && hop.role() == CardRole.SERVICE
                        && hop.aspects().stream().anyMatch(aspect -> aspect.kind() == AspectKind.TRANSACTION)
                        && hop.aspects().stream().anyMatch(aspect -> aspect.kind() == AspectKind.BRANCH)));
        assertTrue(tourCard.hops().stream().anyMatch(hop ->
                hop.nodeId().contains("JdbcSpiritRepository#save") && hop.role() == CardRole.DAO));
        assertTrue(tourCard.hops().stream().anyMatch(hop ->
                hop.nodeId().equals("x:jdbc:spirits") && hop.role() == CardRole.DB));
        assertTrue(tourCard.hops().stream().anyMatch(hop ->
                hop.nodeId().contains("WhisperingAnnouncer#announce")));
        assertTrue(tourCard.summary().touches().contains("x:jdbc:spirits"));

        // 2. BeanSummoner#summonChosen exposes genuine variable getBean(beanName) UNRESOLVED site as a gap
        MethodId summonChosen = new MethodId("dev.ghostmap.fixtures.hauntedhouse.BeanSummoner",
                "summonChosen", "(Ljava/lang/String;Ldev/ghostmap/fixtures/hauntedhouse/Spirit;)Ljava/lang/String;");
        TransactionCard summonCard = builder.buildFromNode(snapshot, summonChosen, CardOptions.DEFAULT);
        assertTrue(CardJson.validate(CardJson.toJson(summonCard)).isEmpty());
        assertTrue(summonCard.gaps().stream().anyMatch(gap ->
                gap.fromNodeId().equals(summonChosen.value()) && "DYNAMIC".equals(gap.dispatch())));

        // 3. ReflectiveInvoker#invoke exposes genuine Method.invoke UNRESOLVED site as a gap
        MethodId reflectInvoke = new MethodId("dev.ghostmap.fixtures.hauntedhouse.ReflectiveInvoker",
                "invoke", "(Ldev/ghostmap/fixtures/hauntedhouse/Spirit;)Ljava/lang/String;");
        TransactionCard reflectCard = builder.buildFromNode(snapshot, reflectInvoke, CardOptions.DEFAULT);
        assertTrue(CardJson.validate(CardJson.toJson(reflectCard)).isEmpty());
        assertTrue(reflectCard.gaps().stream().anyMatch(gap ->
                gap.fromNodeId().equals(reflectInvoke.value()) && "REFLECTION".equals(gap.dispatch())));
    }

    @Test
    void doesNotCollapseSpringSamplesApplicationPackages() {
        EntryId entry = new EntryId("http", "GET /owners/{ownerId}");
        MethodId controller = new MethodId("org.springframework.samples.petclinic.owner.OwnerController",
                "showOwner", "(I)V");
        MethodId framework = new MethodId("org.springframework.web.servlet.ModelAndView", "addObject", "(Ljava/lang/Object;)V");
        List<Node> nodes = List.of(
                new Node(entry, NodeKind.ENTRY, "GET /owners/{ownerId}", Optional.empty(), Map.of(
                        "entryKind", new StringValue("HTTP"), "role", new StringValue("ENTRY"),
                        "trigger", new StringValue("GET /owners/{ownerId}")), Optional.empty()),
                new Node(controller, NodeKind.METHOD, "showOwner",
                        Optional.of(new TypeId("org.springframework.samples.petclinic.owner.OwnerController")),
                        Map.of("role", new StringValue("CONTROLLER")), Optional.empty()),
                new Node(framework, NodeKind.METHOD, "addObject",
                        Optional.of(new TypeId("org.springframework.web.servlet.ModelAndView")),
                        Map.of(), Optional.empty()));
        List<Edge> edges = List.of(
                resolved(EdgeKind.CALLS, entry, controller, Optional.empty(), 0.90,
                        new Evidence.Bytecode("OwnerController.class", 0, "entry", "OwnerController", "showOwner", "(I)V")),
                resolved(EdgeKind.CALLS, controller, framework, Optional.empty(), 0.90,
                        new Evidence.Bytecode("OwnerController.class", 10, "invokevirtual", "ModelAndView", "addObject", "(Ljava/lang/Object;)V")));
        Snapshot snapshot = new Snapshot(Snapshot.SCHEMA, SNAPSHOT_HASH,
                new CodeVersion("https://github.com/spring-projects/spring-petclinic", "500158f", false, CLASS_HASH,
                        Instant.parse("2026-11-29T00:00:00Z")),
                new ToolInfo("ghostmap", "0.1.0", "jp/v1"), Set.of(LayerId.BYTECODE), List.of(), nodes, edges,
                new BlindSpotReport(Map.of("BYTECODE", 2L), Map.of(), 0, new ExercisedCoverage(0, 2),
                        new StaticRecall(OptionalDouble.empty(), OptionalDouble.empty()), "test"));

        TransactionCard card = new CardBuilder().build(snapshot, "GET /owners/{ownerId}");
        assertEquals(2, card.hops().size());
        assertEquals(controller.value(), card.hops().get(1).nodeId());
    }

    private static Edge.Resolved resolved(EdgeKind kind, dev.ghostmap.model.CanonicalId from,
                                          dev.ghostmap.model.CanonicalId to, Optional<SiteId> site,
                                          double confidence, Evidence evidence) {
        return new Edge.Resolved(EdgeIds.canonical(kind, from, Optional.of(to), site), kind, from, to, site,
                Set.of(evidence.layer()), confidence, List.of("R02"), List.of(evidence),
                DispatchKind.VIRTUAL, List.of(), EdgeStatus.PREDICTED);
    }
}
