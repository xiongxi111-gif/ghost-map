package dev.ghostmap.mcp;

import dev.ghostmap.model.BlindSpotReport;
import dev.ghostmap.model.CanonicalId;
import dev.ghostmap.model.CanonicalId.EntryId;
import dev.ghostmap.model.CanonicalId.ExternalId;
import dev.ghostmap.model.CanonicalId.MethodId;
import dev.ghostmap.model.CanonicalId.SiteId;
import dev.ghostmap.model.CanonicalId.TypeId;
import dev.ghostmap.model.CodeVersion;
import dev.ghostmap.model.DispatchKind;
import dev.ghostmap.model.Edge;
import dev.ghostmap.model.EdgeIds;
import dev.ghostmap.model.EdgeKind;
import dev.ghostmap.model.EdgeStatus;
import dev.ghostmap.model.Evidence;
import dev.ghostmap.model.ExercisedCoverage;
import dev.ghostmap.model.JsonValue.ArrayValue;
import dev.ghostmap.model.JsonValue.ObjectValue;
import dev.ghostmap.model.JsonValue.StringValue;
import dev.ghostmap.model.LayerId;
import dev.ghostmap.model.Node;
import dev.ghostmap.model.NodeKind;
import dev.ghostmap.model.RuntimeRun;
import dev.ghostmap.model.Snapshot;
import dev.ghostmap.model.SourceLocation;
import dev.ghostmap.model.StaticRecall;
import dev.ghostmap.model.ToolInfo;
import dev.ghostmap.model.UnresolvedSiteKind;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.server.McpServer;
import io.modelcontextprotocol.modern.server.McpSyncResponse;
import io.modelcontextprotocol.modern.server.feature.McpSyncTool;
import io.modelcontextprotocol.modern.server.transport.StdioMcpTransport;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GhostMapMcpToolsTest {
    private static final String SNAPSHOT_HASH = "sha256:" + "a".repeat(64);
    private static final String CLASS_HASH = "sha256:" + "b".repeat(64);

    private static final EntryId HTTP_ENTRY = new EntryId("http", "GET /owners/{ownerId}");
    private static final EntryId SCHEDULED_ENTRY = new EntryId("scheduled", "cron:0 0 * * *");
    private static final MethodId CONTROLLER = new MethodId("sample.OwnerController", "showOwner", "(I)V");
    private static final MethodId SERVICE = new MethodId("sample.OwnerService", "loadOwner", "(I)V");
    private static final MethodId FAST_DAO = new MethodId("sample.OwnerDao", "findById", "(I)V");
    private static final MethodId ALT_CACHE = new MethodId("sample.OwnerCache", "lookup", "(I)V");
    private static final MethodId ISOLATED = new MethodId("sample.Isolated", "ping", "()V");
    private static final MethodId PHANTOM_TARGET = new MethodId("sample.DynamicAudit", "record", "()V");
    private static final MethodId AMBIG_ONE = new MethodId("sample.Alpha", "duplicate", "()V");
    private static final MethodId AMBIG_TWO = new MethodId("sample.Beta", "duplicate", "()V");
    private static final ExternalId DB_OWNERS = new ExternalId("jdbc", "owners");
    private static final SiteId UNRESOLVED_SITE = new SiteId(SERVICE, 22);

    @Test
    void ghostmapStatusReportsMetadataAndDetectsStaleSnapshot() {
        GhostMapToolRepository repo = repository(McpSupport.DEFAULT_MAX_RESPONSE_BYTES);

        ToolOutcome ok = invoke(repo, "ghostmap_status", Map.of());
        assertFalse(ok.isError());
        assertEquals("OK", ok.structured().get("status"));
        assertEquals(SNAPSHOT_HASH, ok.structured().get("snapshotId"));
        assertEquals(List.of("AST", "BYTECODE", "WIRING", "RUNTIME"), ok.structured().get("layersRun"));
        assertEquals(2, ok.structured().get("entrypointCount"));

        ToolOutcome staleCommit = invoke(repo, "ghostmap_status", Map.of("expectedCommit", "0000000"));
        assertTrue(staleCommit.isError());
        assertEquals("STALE_SNAPSHOT", staleCommit.structured().get("status"));
        assertEquals("STALE_SNAPSHOT", assertInstanceOf(Map.class, staleCommit.structured().get("error")).get("code"));

        ToolOutcome staleSnapshot = invoke(repo, "ghostmap_status", Map.of("expectedSnapshotId", "sha256:other"));
        assertTrue(staleSnapshot.isError());
        assertEquals("STALE_SNAPSHOT", staleSnapshot.structured().get("status"));
    }

    @Test
    void findSymbolSupportsKindFilteringAmbiguityAndNotFound() {
        GhostMapToolRepository repo = repository(McpSupport.DEFAULT_MAX_RESPONSE_BYTES);

        ToolOutcome ambiguous = invoke(repo, "find_symbol", Map.of("query", "duplicate"));
        assertFalse(ambiguous.isError());
        assertEquals(Boolean.TRUE, ambiguous.structured().get("ambiguous"));
        assertEquals(2, assertInstanceOf(List.class, ambiguous.structured().get("matches")).size());

        ToolOutcome filtered = invoke(repo, "find_symbol", Map.of("query", "owners", "kind", "EXTERNAL"));
        assertFalse(filtered.isError());
        List<?> matches = assertInstanceOf(List.class, filtered.structured().get("matches"));
        assertEquals(1, matches.size());
        assertEquals(DB_OWNERS.value(), assertInstanceOf(Map.class, matches.getFirst()).get("id"));

        ToolOutcome missing = invoke(repo, "find_symbol", Map.of("query", "NonExistentSymbol"));
        assertTrue(missing.isError());
        assertEquals("NOT_FOUND", missing.structured().get("status"));

        ToolOutcome invalidKind = invoke(repo, "find_symbol", Map.of("query", "Owner", "kind", "NO_SUCH_KIND"));
        assertTrue(invalidKind.isError());
        assertEquals("INVALID_ARGUMENT", invalidKind.structured().get("status"));
    }

    @Test
    void getCalleesAndCallersHonorDepthConfidenceAndAmbiguity() {
        GhostMapToolRepository repo = repository(McpSupport.DEFAULT_MAX_RESPONSE_BYTES);

        ToolOutcome depth1 = invoke(repo, "get_callees", Map.of("nodeId", CONTROLLER.value(), "depth", 1));
        assertFalse(depth1.isError());
        assertEquals(1, assertInstanceOf(List.class, depth1.structured().get("edges")).size());

        ToolOutcome depth2HighConf = invoke(repo, "get_callees",
                Map.of("nodeId", CONTROLLER.value(), "depth", 2, "minConfidence", 0.90));
        assertFalse(depth2HighConf.isError());
        List<?> highEdges = assertInstanceOf(List.class, depth2HighConf.structured().get("edges"));
        assertTrue(highEdges.stream().map(Map.class::cast)
                .allMatch(edge -> ((Number) edge.get("confidence")).doubleValue() >= 0.90));
        assertTrue(highEdges.stream().map(Map.class::cast)
                .anyMatch(edge -> FAST_DAO.value().equals(edge.get("to"))));

        ToolOutcome callers = invoke(repo, "get_callers", Map.of("nodeId", DB_OWNERS.value(), "depth", 2));
        assertFalse(callers.isError());
        List<?> callerEdges = assertInstanceOf(List.class, callers.structured().get("edges"));
        assertTrue(callerEdges.stream().map(Map.class::cast)
                .anyMatch(edge -> FAST_DAO.value().equals(edge.get("from"))));
        assertTrue(callerEdges.stream().map(Map.class::cast)
                .anyMatch(edge -> SERVICE.value().equals(edge.get("from"))));

        ToolOutcome ambig = invoke(repo, "get_callees", Map.of("nodeId", "duplicate"));
        assertTrue(ambig.isError());
        assertEquals("AMBIGUOUS", ambig.structured().get("status"));
        assertEquals(2, assertInstanceOf(List.class, ambig.structured().get("candidates")).size());
    }

    @Test
    void getEdgeEvidenceReturnsLayerEvidenceAndRuleTrace() {
        Snapshot snap = richSnapshot();
        Edge target = snap.edges().stream()
                .filter(edge -> edge.from().equals(CONTROLLER) && edge instanceof Edge.Resolved r && r.to().equals(SERVICE))
                .findFirst()
                .orElseThrow();
        GhostMapToolRepository repo = new GhostMapToolRepository(new SnapshotIndex(snap));

        ToolOutcome ok = invoke(repo, "get_edge_evidence", Map.of("edgeId", target.id().value()));
        assertFalse(ok.isError());
        assertEquals(List.of("R02"), ok.structured().get("ruleIds"));
        List<?> evidence = assertInstanceOf(List.class, ok.structured().get("evidence"));
        assertEquals(2, evidence.size());

        ToolOutcome missing = invoke(repo, "get_edge_evidence", Map.of("edgeId", "sha256:missing"));
        assertTrue(missing.isError());
        assertEquals("NOT_FOUND", missing.structured().get("status"));
    }

    @Test
    void listEntrypointsFiltersByKindAndRouteSubstring() {
        GhostMapToolRepository repo = repository(McpSupport.DEFAULT_MAX_RESPONSE_BYTES);

        ToolOutcome all = invoke(repo, "list_entrypoints", Map.of());
        assertFalse(all.isError());
        assertEquals(2, assertInstanceOf(List.class, all.structured().get("entrypoints")).size());

        ToolOutcome httpOnly = invoke(repo, "list_entrypoints", Map.of("kind", "HTTP", "filter", "owners"));
        assertFalse(httpOnly.isError());
        List<?> entries = assertInstanceOf(List.class, httpOnly.structured().get("entrypoints"));
        assertEquals(1, entries.size());
        assertEquals(HTTP_ENTRY.value(), assertInstanceOf(Map.class, entries.getFirst()).get("id"));
    }

    @Test
    void getTransactionCardValidatesSchemaAndIncludesGapsAndCodeVersion() {
        GhostMapToolRepository repo = repository(McpSupport.DEFAULT_MAX_RESPONSE_BYTES);

        ToolOutcome outcome = invoke(repo, "get_transaction_card", Map.of("entry", "GET /owners/{ownerId}"));
        assertFalse(outcome.isError());
        Map<?, ?> card = assertInstanceOf(Map.class, outcome.structured().get("card"));
        assertEquals("ghostmap.card/v1", card.get("schema"));
        assertEquals(SNAPSHOT_HASH, card.get("snapshotId"));
        Map<?, ?> codeVersion = assertInstanceOf(Map.class, card.get("codeVersion"));
        assertEquals("deadbeef", codeVersion.get("commit"));
        List<?> hops = assertInstanceOf(List.class, card.get("hops"));
        assertTrue(hops.size() >= 4);
        List<?> gaps = assertInstanceOf(List.class, card.get("gaps"));
        assertEquals(1, gaps.size());
        Map<?, ?> gap = assertInstanceOf(Map.class, gaps.getFirst());
        assertEquals(UNRESOLVED_SITE.value(), gap.get("siteId"));
        assertEquals("DYNAMIC", gap.get("dispatch"));

        ToolOutcome missing = invoke(repo, "get_transaction_card", Map.of("entry", "GET /missing"));
        assertTrue(missing.isError());
        assertEquals("NOT_FOUND", missing.structured().get("status"));
    }

    @Test
    void listUnresolvedAndBlindSpotReportSurfaceExplicitUnknownsAndPhantoms() {
        GhostMapToolRepository repo = repository(McpSupport.DEFAULT_MAX_RESPONSE_BYTES);

        ToolOutcome unresolved = invoke(repo, "list_unresolved", Map.of("nodeId", SERVICE.value(), "dispatch", "DYNAMIC"));
        assertFalse(unresolved.isError());
        List<?> sites = assertInstanceOf(List.class, unresolved.structured().get("unresolved"));
        assertEquals(1, sites.size());
        Map<?, ?> site = assertInstanceOf(Map.class, sites.getFirst());
        assertEquals(UNRESOLVED_SITE.value(), site.get("siteId"));
        assertEquals("getBean(dynamicKey)", site.get("partialKey"));
        List<?> phantoms = assertInstanceOf(List.class, site.get("phantomsObserved"));
        assertEquals(List.of(PHANTOM_TARGET.value()), phantoms);

        ToolOutcome report = invoke(repo, "blind_spot_report", Map.of());
        assertFalse(report.isError());
        Map<?, ?> rep = assertInstanceOf(Map.class, report.structured().get("report"));
        assertEquals(1L, ((Number) rep.get("phantomEdges")).longValue());
        assertEquals(Map.of("GETBEAN", 1L), rep.get("unresolvedSites"));
    }

    @Test
    void explainPathPicksHighestConfidenceRouteAndAlternatePaths() {
        GhostMapToolRepository repo = repository(McpSupport.DEFAULT_MAX_RESPONSE_BYTES);

        ToolOutcome best = invoke(repo, "explain_path", Map.of(
                "from", CONTROLLER.value(),
                "to", DB_OWNERS.value(),
                "maxPaths", 2));
        assertFalse(best.isError());
        List<?> paths = assertInstanceOf(List.class, best.structured().get("paths"));
        assertEquals(2, paths.size());
        Map<?, ?> first = assertInstanceOf(Map.class, paths.get(0));
        Map<?, ?> second = assertInstanceOf(Map.class, paths.get(1));
        assertEquals(List.of(CONTROLLER.value(), SERVICE.value(), FAST_DAO.value(), DB_OWNERS.value()),
                first.get("nodes"));
        assertEquals(List.of(CONTROLLER.value(), SERVICE.value(), ALT_CACHE.value(), DB_OWNERS.value()),
                second.get("nodes"));
        assertTrue(((Number) first.get("combinedConfidence")).doubleValue()
                > ((Number) second.get("combinedConfidence")).doubleValue());

        ToolOutcome disconnected = invoke(repo, "explain_path", Map.of(
                "from", ISOLATED.value(),
                "to", DB_OWNERS.value()));
        assertTrue(disconnected.isError());
        assertEquals("NOT_FOUND", disconnected.structured().get("status"));
    }

    @Test
    void enforcesMaxResultsByteBudgetTruncationAndTooLargeErrors() {
        GhostMapToolRepository repo = repository(McpSupport.DEFAULT_MAX_RESPONSE_BYTES);
        ToolOutcome byCount = invoke(repo, "find_symbol", Map.of("query", "sample.", "maxResults", 2));
        assertFalse(byCount.isError());
        assertEquals(Boolean.TRUE, byCount.structured().get("truncated"));
        assertEquals(2, byCount.structured().get("returnedCount"));
        assertTrue(((Number) byCount.structured().get("totalCount")).intValue() > 2);
        assertTrue(byCount.structured().get("truncationReason").toString().contains("maxResults=2"));

        GhostMapToolRepository tightRepo = repository(900);
        ToolOutcome byBytes = invoke(tightRepo, "find_symbol", Map.of("query", "sample.", "maxResults", 50));
        assertFalse(byBytes.isError());
        assertEquals(Boolean.TRUE, byBytes.structured().get("truncated"));
        assertTrue(byBytes.structured().get("truncationReason").toString().contains("maxResponseBytes=900"));
        assertTrue(McpSupport.encodedBytes(byBytes.structured()) <= 900);

        GhostMapToolRepository tinyRepo = repository(256);
        ToolOutcome tooLarge = invoke(tinyRepo, "get_transaction_card", Map.of("entry", HTTP_ENTRY.value()));
        assertTrue(tooLarge.isError());
        assertEquals("TOO_LARGE", tooLarge.structured().get("status"));
        assertEquals("TOO_LARGE", assertInstanceOf(Map.class, tooLarge.structured().get("error")).get("code"));

        assertEquals(16_384, GhostMapMcpServer.parseArgs(
                new String[]{"--snapshot", "a.json", "--max-bytes", "16384"}).maxResponseBytes());
        assertThrows(IllegalArgumentException.class,
                () -> GhostMapMcpServer.parseArgs(new String[]{"--snapshot", "a.json", "--max-bytes", "10"}));
    }

    @Test
    void servesAllToolsAndTransactionCardOverRealStdioTransport() throws Exception {
        McpJsonMapper mapper = McpJsonDefaults.getMapper();
        McpServer server = GhostMapMcpServer.createServer(richSnapshot(), mapper);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (PipedInputStream serverInput = new PipedInputStream();
             PipedOutputStream clientOutput = new PipedOutputStream(serverInput)) {
            StdioMcpTransport transport = new StdioMcpTransport(server, mapper, serverInput, output);
            transport.start().subscribe();

            String callCard = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{"
                    + "\"name\":\"get_transaction_card\",\"arguments\":{\"entry\":\"GET /owners/{ownerId}\"},"
                    + "\"_meta\":{\"io.modelcontextprotocol/protocolVersion\":\"2026-07-28\","
                    + "\"io.modelcontextprotocol/clientCapabilities\":{}}}}\n";
            clientOutput.write(callCard.getBytes(StandardCharsets.UTF_8));
            clientOutput.flush();

            String response = awaitLine(output, 1, Duration.ofSeconds(5));
            Map<String, Object> json = mapper.readValue(response, new TypeRef<>() {
            });
            Map<?, ?> result = assertInstanceOf(Map.class, json.get("result"));
            Map<?, ?> structured = assertInstanceOf(Map.class, result.get("structuredContent"));
            assertEquals("OK", structured.get("status"));
            Map<?, ?> card = assertInstanceOf(Map.class, structured.get("card"));
            assertEquals("ghostmap.card/v1", card.get("schema"));

            transport.closeGracefully().block(Duration.ofSeconds(5));
            server.closeGracefully();
        }
    }

    private static String awaitLine(ByteArrayOutputStream output, int lineNumber, Duration timeout)
            throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            String value = output.toString(StandardCharsets.UTF_8);
            String[] lines = value.split("\\n", -1);
            if (lines.length > lineNumber) {
                return lines[lineNumber - 1];
            }
            Thread.sleep(10);
        }
        throw new AssertionError("stdio server did not respond before timeout");
    }

    private static ToolOutcome invoke(GhostMapToolRepository repository, String toolName, Map<String, Object> args) {
        McpSyncTool tool = repository.find(null, toolName);
        McpSyncResponse<McpSchema.CallToolOutcome> response = tool.handler().call(null,
                McpSchema.CallToolRequest.builder(toolName).arguments(args).build());
        McpSyncResponse.Result<?> synchronous = assertInstanceOf(McpSyncResponse.Result.class, response);
        McpSchema.CallToolResult result = assertInstanceOf(McpSchema.CallToolResult.class, synchronous.result());
        Map<?, ?> raw = assertInstanceOf(Map.class, result.structuredContent());
        Map<String, Object> structured = raw.entrySet().stream().collect(java.util.stream.Collectors.toUnmodifiableMap(
                entry -> entry.getKey().toString(), Map.Entry::getValue));
        return new ToolOutcome(Boolean.TRUE.equals(result.isError()), structured);
    }

    private static GhostMapToolRepository repository(int maxBytes) {
        return new GhostMapToolRepository(new SnapshotIndex(richSnapshot()), maxBytes);
    }

    private static Snapshot richSnapshot() {
        List<Node> nodes = List.of(
                new Node(HTTP_ENTRY, NodeKind.ENTRY, "GET /owners/{ownerId}", Optional.empty(), Map.of(
                        "entryKind", new StringValue("HTTP"),
                        "provenance", new ArrayValue(List.of(new StringValue("BYTECODE"))),
                        "role", new StringValue("ENTRY"),
                        "trigger", new StringValue("GET /owners/{ownerId}")),
                        Optional.of(new SourceLocation("src/main/java/sample/OwnerController.java", 14, 14))),
                new Node(SCHEDULED_ENTRY, NodeKind.ENTRY, "cron:0 0 * * *", Optional.empty(), Map.of(
                        "entryKind", new StringValue("SCHEDULED"),
                        "role", new StringValue("ENTRY"),
                        "trigger", new StringValue("cron:0 0 * * *")),
                        Optional.of(new SourceLocation("src/main/java/sample/Isolated.java", 8, 8))),
                new Node(CONTROLLER, NodeKind.METHOD, "showOwner", Optional.of(new TypeId("sample.OwnerController")),
                        Map.of("role", new StringValue("CONTROLLER")),
                        Optional.of(new SourceLocation("src/main/java/sample/OwnerController.java", 15, 22))),
                new Node(SERVICE, NodeKind.METHOD, "loadOwner", Optional.of(new TypeId("sample.OwnerService")),
                        Map.of("role", new StringValue("SERVICE"),
                                "aspects", new ArrayValue(List.of(new ObjectValue(Map.of(
                                        "kind", new StringValue("TRANSACTION"),
                                        "detail", new StringValue("@Transactional")))))),
                        Optional.of(new SourceLocation("src/main/java/sample/OwnerService.java", 20, 42))),
                new Node(FAST_DAO, NodeKind.METHOD, "findById", Optional.of(new TypeId("sample.OwnerDao")),
                        Map.of("role", new StringValue("DAO")),
                        Optional.of(new SourceLocation("src/main/java/sample/OwnerDao.java", 11, 19))),
                new Node(ALT_CACHE, NodeKind.METHOD, "lookup", Optional.of(new TypeId("sample.OwnerCache")),
                        Map.of("role", new StringValue("DAO")),
                        Optional.of(new SourceLocation("src/main/java/sample/OwnerCache.java", 9, 17))),
                new Node(ISOLATED, NodeKind.METHOD, "ping", Optional.of(new TypeId("sample.Isolated")),
                        Map.of(), Optional.of(new SourceLocation("src/main/java/sample/Isolated.java", 10, 14))),
                new Node(PHANTOM_TARGET, NodeKind.METHOD, "record", Optional.of(new TypeId("sample.DynamicAudit")),
                        Map.of(), Optional.of(new SourceLocation("src/main/java/sample/DynamicAudit.java", 7, 12))),
                new Node(AMBIG_ONE, NodeKind.METHOD, "duplicate", Optional.of(new TypeId("sample.Alpha")),
                        Map.of(), Optional.empty()),
                new Node(AMBIG_TWO, NodeKind.METHOD, "duplicate", Optional.of(new TypeId("sample.Beta")),
                        Map.of(), Optional.empty()),
                new Node(DB_OWNERS, NodeKind.EXTERNAL, "owners", Optional.empty(),
                        Map.of("externalKind", new StringValue("jdbc"), "role", new StringValue("EXTERNAL")),
                        Optional.empty()),
                new Node(UNRESOLVED_SITE, NodeKind.SITE, "getBean@22", Optional.of(new TypeId("sample.OwnerService")),
                        Map.of("dynamicKind", new StringValue("GET_BEAN")),
                        Optional.of(new SourceLocation("src/main/java/sample/OwnerService.java", 34, 34))));

        List<Edge> edges = List.of(
                resolved(EdgeKind.CALLS, HTTP_ENTRY, CONTROLLER, Optional.empty(), Set.of(LayerId.BYTECODE), 0.92,
                        List.of("R10"), List.of(new Evidence.Bytecode("OwnerController.class", 0, "entry",
                                "sample/OwnerController", "showOwner", "(I)V")), EdgeStatus.PREDICTED),
                resolved(EdgeKind.CALLS, CONTROLLER, SERVICE, Optional.empty(), Set.of(LayerId.AST, LayerId.BYTECODE), 0.96,
                        List.of("R02"), List.of(
                                new Evidence.Ast("src/main/java/sample/OwnerController.java", 18, "service.loadOwner(id)"),
                                new Evidence.Bytecode("OwnerController.class", 12, "invokevirtual",
                                        "sample/OwnerService", "loadOwner", "(I)V")), EdgeStatus.CONFIRMED),
                resolved(EdgeKind.CALLS, SERVICE, FAST_DAO, Optional.empty(), Set.of(LayerId.AST, LayerId.BYTECODE, LayerId.RUNTIME), 0.98,
                        List.of("R02", "R06"), List.of(
                                new Evidence.Ast("src/main/java/sample/OwnerService.java", 26, "dao.findById(id)"),
                                new Evidence.Bytecode("OwnerService.class", 14, "invokevirtual",
                                        "sample/OwnerDao", "findById", "(I)V"),
                                new Evidence.Runtime("run-1", 4L)), EdgeStatus.CONFIRMED),
                resolved(EdgeKind.CALLS, FAST_DAO, DB_OWNERS, Optional.empty(), Set.of(LayerId.BYTECODE), 0.95,
                        List.of("R10"), List.of(
                                new Evidence.Bytecode("OwnerDao.class", 18, "jdbc", "jdbc", "owners", "()V")), EdgeStatus.PREDICTED),
                resolved(EdgeKind.CALLS, SERVICE, ALT_CACHE, Optional.empty(), Set.of(LayerId.AST), 0.45,
                        List.of("R02"), List.of(
                                new Evidence.Ast("src/main/java/sample/OwnerService.java", 29, "cache.lookup(id)")), EdgeStatus.PREDICTED),
                resolved(EdgeKind.CALLS, ALT_CACHE, DB_OWNERS, Optional.empty(), Set.of(LayerId.AST), 0.50,
                        List.of("R02"), List.of(
                                new Evidence.Ast("src/main/java/sample/OwnerCache.java", 13, "jdbc.query(\"SELECT * FROM owners\")")), EdgeStatus.PREDICTED),
                new Edge.Unresolved(
                        EdgeIds.canonical(EdgeKind.UNRESOLVED, UNRESOLVED_SITE, Optional.empty(), Optional.of(UNRESOLVED_SITE)),
                        UNRESOLVED_SITE,
                        UNRESOLVED_SITE,
                        Set.of(LayerId.BYTECODE),
                        0.0,
                        List.of("R07"),
                        List.of(new Evidence.Bytecode("OwnerService.class", 22, "invokeinterface",
                                "org/springframework/context/ApplicationContext", "getBean", "(Ljava/lang/String;)Ljava/lang/Object;")),
                        DispatchKind.DYNAMIC,
                        List.of(),
                        Optional.of("getBean(dynamicKey)")),
                resolved(EdgeKind.PHANTOM, SERVICE, PHANTOM_TARGET, Optional.of(UNRESOLVED_SITE), Set.of(LayerId.RUNTIME), 0.90,
                        List.of("R08"), List.of(new Evidence.Runtime("run-1", 3L)), EdgeStatus.PHANTOM));

        return new Snapshot(
                Snapshot.SCHEMA,
                SNAPSHOT_HASH,
                new CodeVersion("https://github.com/example/sample", "deadbeef", false, CLASS_HASH,
                        Instant.parse("2026-11-29T00:00:00Z")),
                new ToolInfo("ghostmap", "0.1.0-SNAPSHOT", "jp/v1"),
                Set.of(LayerId.AST, LayerId.BYTECODE, LayerId.WIRING, LayerId.RUNTIME),
                List.of(new RuntimeRun("run-1", "unit-tests", List.of("sample.*"))),
                nodes,
                edges,
                new BlindSpotReport(
                        Map.of("AST+BYTECODE", 1L, "AST+BYTECODE+RUNTIME", 1L, "BYTECODE", 2L, "AST", 2L, "RUNTIME", 1L),
                        Map.of(UnresolvedSiteKind.GETBEAN, 1L),
                        1L,
                        new ExercisedCoverage(1L, 1L),
                        new StaticRecall(OptionalDouble.of(0.5), OptionalDouble.of(0.5)),
                        "Exercised test workload only."));
    }

    private static Edge.Resolved resolved(EdgeKind kind, CanonicalId from, CanonicalId to, Optional<SiteId> viaSite,
                                          Set<LayerId> provenance, double confidence, List<String> rules,
                                          List<Evidence> evidence, EdgeStatus status) {
        return new Edge.Resolved(
                EdgeIds.canonical(kind, from, Optional.of(to), viaSite),
                kind,
                from,
                to,
                viaSite,
                provenance,
                confidence,
                rules,
                evidence,
                DispatchKind.STATIC,
                List.of(),
                status);
    }

    private record ToolOutcome(boolean isError, Map<String, Object> structured) {
    }
}
