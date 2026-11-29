package dev.ghostmap.mcp;

import dev.ghostmap.core.cards.CardBuilder;
import dev.ghostmap.core.cards.CardOptions;
import dev.ghostmap.model.CardJson;
import dev.ghostmap.model.Edge;
import dev.ghostmap.model.Node;
import dev.ghostmap.model.NodeKind;
import dev.ghostmap.model.Snapshot;
import dev.ghostmap.model.TransactionCard;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.server.McpSyncResponse;
import io.modelcontextprotocol.modern.server.feature.McpSyncTool;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Read-only MCP tool definitions covering every tool specified in {@code design.md}. */
final class GhostMapTools {
    private final SnapshotIndex index;
    private final CardBuilder cardBuilder = new CardBuilder();
    private final int maxResponseBytes;

    GhostMapTools(SnapshotIndex index, int maxResponseBytes) {
        this.index = index;
        this.maxResponseBytes = maxResponseBytes;
    }

    List<McpSyncTool> allTools() {
        return List.of(
                ghostmapStatus(),
                findSymbol(),
                getCallees(),
                getCallers(),
                getEdgeEvidence(),
                listEntrypoints(),
                getTransactionCard(),
                listUnresolved(),
                blindSpotReport(),
                explainPath(),
                new WhoInjectsTool(index).specification());
    }

    private McpSyncTool ghostmapStatus() {
        Map<String, Object> input = McpSupport.objectSchema(Map.of(
                "expectedCommit", Map.of("type", "string",
                        "description", "Optional git commit hash to verify snapshot freshness"),
                "expectedSnapshotId", Map.of("type", "string",
                        "description", "Optional snapshot id to verify snapshot freshness")),
                List.of());
        McpSchema.Tool def = McpSchema.Tool.builder("ghostmap_status", input)
                .description("Report the loaded snapshot id, code version, layers run, and blind-spot summary.")
                .build();
        return McpSyncTool.of(def, (ctx, req) -> safeCall(req.arguments(), args -> {
            Snapshot snapshot = index.snapshot();
            String expectedCommit = McpSupport.optionalString(args, "expectedCommit");
            String expectedSnapshotId = McpSupport.optionalString(args, "expectedSnapshotId");
            if (expectedCommit != null && !expectedCommit.equals(snapshot.codeVersion().commit())) {
                return McpSupport.error(snapshot, "STALE_SNAPSHOT",
                        "Loaded snapshot commit '" + snapshot.codeVersion().commit()
                                + "' does not match expected commit '" + expectedCommit + "'");
            }
            if (expectedSnapshotId != null && !expectedSnapshotId.equals(snapshot.snapshotId())) {
                return McpSupport.error(snapshot, "STALE_SNAPSHOT",
                        "Loaded snapshotId '" + snapshot.snapshotId()
                                + "' does not match expected '" + expectedSnapshotId + "'");
            }
            Map<String, Object> payload = McpSupport.base(snapshot, "OK");
            payload.put("schema", snapshot.schema());
            payload.put("tool", Map.of(
                    "name", snapshot.tool().name(),
                    "version", snapshot.tool().version(),
                    "joinPolicy", snapshot.tool().joinPolicy()));
            payload.put("layersRun", snapshot.layersRun().stream().sorted(Comparator.comparingInt(Enum::ordinal))
                    .map(Enum::name).toList());
            payload.put("runtimeRuns", snapshot.runtimeRuns().stream()
                    .map(run -> Map.of("runId", run.runId(), "workload", run.workload(), "filter", run.filter()))
                    .toList());
            payload.put("nodeCount", snapshot.nodes().size());
            payload.put("edgeCount", snapshot.edges().size());
            payload.put("entrypointCount", index.entrypoints(Optional.empty(), Optional.empty()).size());
            payload.put("report", SnapshotIndex.reportValue(snapshot.report()));
            return McpSupport.ok("Loaded snapshot " + snapshot.snapshotId(), payload, maxResponseBytes);
        }));
    }

    private McpSyncTool findSymbol() {
        Map<String, Object> input = McpSupport.objectSchema(Map.of(
                "query", Map.of("type", "string", "minLength", 1,
                        "description", "Symbol name, canonical id, or substring to search"),
                "kind", Map.of("type", "string",
                        "enum", List.of("TYPE", "METHOD", "FIELD", "BEAN", "ENTRY", "EXTERNAL", "SITE"),
                        "description", "Optional node kind filter"),
                "maxResults", Map.of("type", "integer", "minimum", 1, "maximum", McpSupport.MAX_ALLOWED_RESULTS)),
                List.of("query"));
        McpSchema.Tool def = McpSchema.Tool.builder("find_symbol", input)
                .description("Find matching nodes in the loaded snapshot; returns candidates on ambiguity.")
                .build();
        return McpSyncTool.of(def, (ctx, req) -> safeCall(req.arguments(), args -> {
            String query = McpSupport.requiredString(args, "query");
            String rawKind = McpSupport.optionalString(args, "kind");
            Optional<NodeKind> kind = Optional.empty();
            if (rawKind != null) {
                try {
                    kind = Optional.of(NodeKind.valueOf(rawKind.toUpperCase(Locale.ROOT)));
                } catch (IllegalArgumentException exception) {
                    throw new McpSupport.InvalidArgumentException("unknown node kind: " + rawKind);
                }
            }
            int maxResults = McpSupport.optionalInt(args, "maxResults", McpSupport.DEFAULT_MAX_RESULTS,
                    1, McpSupport.MAX_ALLOWED_RESULTS);
            List<Node> matches = index.findSymbols(query, kind);
            if (matches.isEmpty()) {
                return McpSupport.error(index.snapshot(), "NOT_FOUND", "No symbol matched '" + query + "'");
            }
            List<Map<String, Object>> summaries = matches.stream().map(SnapshotIndex::nodeSummary).toList();
            Map<String, Object> extra = new LinkedHashMap<>();
            extra.put("query", query);
            extra.put("ambiguous", matches.size() > 1);
            kind.ifPresent(k -> extra.put("kind", k.name()));
            return McpSupport.truncatedListResponse(index.snapshot(), "matches", summaries, extra,
                    maxResults, maxResponseBytes, "Symbols matching '" + query + "'");
        }));
    }

    private McpSyncTool getCallees() {
        return neighborTool("get_callees", true,
                "List outgoing edges from a node with provenance, confidence, rule ids, and evidence.");
    }

    private McpSyncTool getCallers() {
        return neighborTool("get_callers", false,
                "List incoming edges to a node with provenance, confidence, rule ids, and evidence.");
    }

    private McpSyncTool neighborTool(String name, boolean outgoing, String description) {
        Map<String, Object> input = McpSupport.objectSchema(Map.of(
                "nodeId", Map.of("type", "string", "minLength", 1,
                        "description", "Canonical node id or unique symbol name"),
                "minConfidence", Map.of("type", "number", "minimum", 0, "maximum", 1),
                "depth", Map.of("type", "integer", "minimum", 1, "maximum", 6),
                "maxResults", Map.of("type", "integer", "minimum", 1, "maximum", McpSupport.MAX_ALLOWED_RESULTS)),
                List.of("nodeId"));
        McpSchema.Tool def = McpSchema.Tool.builder(name, input).description(description).build();
        return McpSyncTool.of(def, (ctx, req) -> safeCall(req.arguments(), args -> {
            String query = McpSupport.requiredString(args, "nodeId");
            double minConfidence = McpSupport.optionalDouble(args, "minConfidence", 0.0, 0.0, 1.0);
            int depth = McpSupport.optionalInt(args, "depth", 1, 1, 6);
            int maxResults = McpSupport.optionalInt(args, "maxResults", McpSupport.DEFAULT_MAX_RESULTS,
                    1, McpSupport.MAX_ALLOWED_RESULTS);
            return switch (index.resolveAny(query)) {
                case SnapshotIndex.Resolution.NotFound missing -> McpSupport.error(index.snapshot(),
                        "NOT_FOUND", "No node matched '" + missing.query() + "'");
                case SnapshotIndex.Resolution.Ambiguous ambiguous -> McpSupport.ambiguous(index.snapshot(),
                        ambiguous.query(), ambiguous.candidates().stream().map(SnapshotIndex::nodeSummary).toList());
                case SnapshotIndex.Resolution.Found found -> {
                    List<Edge> edges = outgoing
                            ? index.callees(found.node().id(), minConfidence, depth)
                            : index.callers(found.node().id(), minConfidence, depth);
                    List<Map<String, Object>> values = edges.stream().map(SnapshotIndex::edgeValue).toList();
                    Map<String, Object> extra = Map.of(
                            "node", SnapshotIndex.nodeSummary(found.node()),
                            "minConfidence", minConfidence,
                            "depth", depth);
                    yield McpSupport.truncatedListResponse(index.snapshot(), "edges", values, extra,
                            maxResults, maxResponseBytes,
                            (outgoing ? "Callees" : "Callers") + " of " + found.node().id().value());
                }
            };
        }));
    }

    private McpSyncTool getEdgeEvidence() {
        Map<String, Object> input = McpSupport.objectSchema(Map.of(
                "edgeId", Map.of("type", "string", "minLength", 1,
                        "description", "Canonical sha256:... edge identifier")),
                List.of("edgeId"));
        McpSchema.Tool def = McpSchema.Tool.builder("get_edge_evidence", input)
                .description("Return per-layer evidence and join rule trace for one edge.")
                .build();
        return McpSyncTool.of(def, (ctx, req) -> safeCall(req.arguments(), args -> {
            String edgeId = McpSupport.requiredString(args, "edgeId");
            Optional<Edge> found = index.edgeById(edgeId);
            if (found.isEmpty()) {
                return McpSupport.error(index.snapshot(), "NOT_FOUND", "Edge not found: '" + edgeId + "'");
            }
            Edge edge = found.orElseThrow();
            Map<String, Object> payload = McpSupport.base(index.snapshot(), "OK");
            payload.put("edge", SnapshotIndex.edgeValue(edge));
            payload.put("ruleIds", edge.rules());
            payload.put("evidence", SnapshotIndex.edgeValue(edge).get("evidence"));
            return McpSupport.ok("Evidence for edge " + edgeId, payload, maxResponseBytes);
        }));
    }

    private McpSyncTool listEntrypoints() {
        Map<String, Object> input = McpSupport.objectSchema(Map.of(
                "kind", Map.of("type", "string",
                        "enum", List.of("HTTP", "XML_MAPPING", "MAIN", "SCHEDULED", "LISTENER"),
                        "description", "Optional entry-point kind filter"),
                "filter", Map.of("type", "string",
                        "description", "Optional case-insensitive route or trigger substring filter"),
                "maxResults", Map.of("type", "integer", "minimum", 1, "maximum", McpSupport.MAX_ALLOWED_RESULTS)),
                List.of());
        McpSchema.Tool def = McpSchema.Tool.builder("list_entrypoints", input)
                .description("List detected entry points (HTTP, XML mappings, main, scheduled, listeners).")
                .build();
        return McpSyncTool.of(def, (ctx, req) -> safeCall(req.arguments(), args -> {
            String kind = McpSupport.optionalString(args, "kind");
            String filter = McpSupport.optionalString(args, "filter");
            int maxResults = McpSupport.optionalInt(args, "maxResults", McpSupport.DEFAULT_MAX_RESULTS,
                    1, McpSupport.MAX_ALLOWED_RESULTS);
            List<Map<String, Object>> entries = index.entrypoints(Optional.ofNullable(kind),
                    Optional.ofNullable(filter)).stream().map(SnapshotIndex::nodeSummary).toList();
            Map<String, Object> extra = new LinkedHashMap<>();
            if (kind != null) {
                extra.put("kind", kind.toUpperCase(Locale.ROOT));
            }
            if (filter != null) {
                extra.put("filter", filter);
            }
            return McpSupport.truncatedListResponse(index.snapshot(), "entrypoints", entries, extra,
                    maxResults, maxResponseBytes, "Entry points");
        }));
    }

    private McpSyncTool getTransactionCard() {
        Map<String, Object> input = McpSupport.objectSchema(Map.of(
                "entry", Map.of("type", "string", "minLength", 1,
                        "description", "Entry node id, route/trigger (e.g. GET /owners/{ownerId}), or method id"),
                "minConfidence", Map.of("type", "number", "minimum", 0, "maximum", 1),
                "maxDepth", Map.of("type", "integer", "minimum", 0, "maximum", 16)),
                List.of("entry"));
        McpSchema.Tool def = McpSchema.Tool.builder("get_transaction_card", input)
                .description("Build a schema-validated transaction card (hops, aspects, UNRESOLVED gaps) for an entry point.")
                .build();
        return McpSyncTool.of(def, (ctx, req) -> safeCall(req.arguments(), args -> {
            String entryQuery = McpSupport.requiredString(args, "entry");
            double minConfidence = McpSupport.optionalDouble(args, "minConfidence",
                    CardOptions.DEFAULT_MIN_CONFIDENCE, 0.0, 1.0);
            int maxDepth = McpSupport.optionalInt(args, "maxDepth", CardOptions.DEFAULT_MAX_DEPTH, 0, 16);
            return switch (resolveEntryOrNode(entryQuery)) {
                case SnapshotIndex.Resolution.NotFound missing -> McpSupport.error(index.snapshot(),
                        "NOT_FOUND", "Entry point not found: '" + missing.query() + "'");
                case SnapshotIndex.Resolution.Ambiguous ambiguous -> McpSupport.ambiguous(index.snapshot(),
                        ambiguous.query(), ambiguous.candidates().stream().map(SnapshotIndex::nodeSummary).toList());
                case SnapshotIndex.Resolution.Found found -> {
                    TransactionCard card = cardBuilder.buildFromNode(index.snapshot(), found.node().id(),
                            new CardOptions(minConfidence, maxDepth));
                    // Enforce Requirement 7.6 schema validation before returning.
                    CardJson.toJson(card);
                    Map<String, Object> payload = McpSupport.base(index.snapshot(), "OK");
                    payload.put("card", SnapshotIndex.cardValue(card));
                    yield McpSupport.ok("Transaction card for " + card.entry().trigger()
                            + " (" + card.hops().size() + " hops, " + card.gaps().size() + " gaps)",
                            payload, maxResponseBytes);
                }
            };
        }));
    }

    private McpSyncTool listUnresolved() {
        Map<String, Object> input = McpSupport.objectSchema(Map.of(
                "nodeId", Map.of("type", "string",
                        "description", "Optional method, type, bean, or site id to filter unresolved sites"),
                "dispatch", Map.of("type", "string",
                        "description", "Optional dispatch kind filter (e.g. DYNAMIC, REFLECTION, REGISTRY, PROXY)"),
                "maxResults", Map.of("type", "integer", "minimum", 1, "maximum", McpSupport.MAX_ALLOWED_RESULTS)),
                List.of());
        McpSchema.Tool def = McpSchema.Tool.builder("list_unresolved", input)
                .description("List explicit UNRESOLVED dynamic-dispatch sites with partial keys and linked phantoms.")
                .build();
        return McpSyncTool.of(def, (ctx, req) -> safeCall(req.arguments(), args -> {
            String rawNode = McpSupport.optionalString(args, "nodeId");
            String dispatch = McpSupport.optionalString(args, "dispatch");
            int maxResults = McpSupport.optionalInt(args, "maxResults", McpSupport.DEFAULT_MAX_RESULTS,
                    1, McpSupport.MAX_ALLOWED_RESULTS);
            Optional<dev.ghostmap.model.CanonicalId> ownerFilter = Optional.empty();
            if (rawNode != null) {
                switch (index.resolveAny(rawNode)) {
                    case SnapshotIndex.Resolution.NotFound missing -> {
                        return McpSupport.error(index.snapshot(), "NOT_FOUND",
                                "No node matched '" + missing.query() + "'");
                    }
                    case SnapshotIndex.Resolution.Ambiguous ambiguous -> {
                        return McpSupport.ambiguous(index.snapshot(), ambiguous.query(),
                                ambiguous.candidates().stream().map(SnapshotIndex::nodeSummary).toList());
                    }
                    case SnapshotIndex.Resolution.Found found -> ownerFilter = Optional.of(found.node().id());
                }
            }
            List<Map<String, Object>> sites = index.unresolvedSites(ownerFilter, Optional.ofNullable(dispatch));
            Map<String, Object> extra = new LinkedHashMap<>();
            ownerFilter.ifPresent(id -> extra.put("nodeId", id.value()));
            if (dispatch != null) {
                extra.put("dispatch", dispatch.toUpperCase(Locale.ROOT));
            }
            return McpSupport.truncatedListResponse(index.snapshot(), "unresolved", sites, extra,
                    maxResults, maxResponseBytes, "Unresolved sites");
        }));
    }

    private McpSyncTool blindSpotReport() {
        Map<String, Object> input = McpSupport.objectSchema(Map.of(), List.of());
        McpSchema.Tool def = McpSchema.Tool.builder("blind_spot_report", input)
                .description("Return the snapshot's blind-spot report (provenance counts, unresolved sites, phantoms, exercised recall).")
                .build();
        return McpSyncTool.of(def, (ctx, req) -> safeCall(req.arguments(), args -> {
            Snapshot snapshot = index.snapshot();
            Map<String, Object> payload = McpSupport.base(snapshot, "OK");
            payload.put("report", SnapshotIndex.reportValue(snapshot.report()));
            return McpSupport.ok("Blind-spot report for " + snapshot.snapshotId(), payload, maxResponseBytes);
        }));
    }

    private McpSyncTool explainPath() {
        Map<String, Object> input = McpSupport.objectSchema(Map.of(
                "from", Map.of("type", "string", "minLength", 1,
                        "description", "Source node id or unique symbol name"),
                "to", Map.of("type", "string", "minLength", 1,
                        "description", "Target node id or unique symbol name"),
                "minConfidence", Map.of("type", "number", "minimum", 0, "maximum", 1),
                "maxDepth", Map.of("type", "integer", "minimum", 1, "maximum", 12),
                "maxPaths", Map.of("type", "integer", "minimum", 1, "maximum", 3)),
                List.of("from", "to"));
        McpSchema.Tool def = McpSchema.Tool.builder("explain_path", input)
                .description("Find the highest-confidence path(s) between two nodes with per-edge evidence.")
                .build();
        return McpSyncTool.of(def, (ctx, req) -> safeCall(req.arguments(), args -> {
            String fromQuery = McpSupport.requiredString(args, "from");
            String toQuery = McpSupport.requiredString(args, "to");
            double minConfidence = McpSupport.optionalDouble(args, "minConfidence", 0.0, 0.0, 1.0);
            int maxDepth = McpSupport.optionalInt(args, "maxDepth", 8, 1, 12);
            int maxPaths = McpSupport.optionalInt(args, "maxPaths", 1, 1, 3);

            SnapshotIndex.Resolution fromRes = index.resolveAny(fromQuery);
            if (fromRes instanceof SnapshotIndex.Resolution.NotFound missing) {
                return McpSupport.error(index.snapshot(), "NOT_FOUND", "Source node not found: '" + missing.query() + "'");
            }
            if (fromRes instanceof SnapshotIndex.Resolution.Ambiguous ambiguous) {
                return McpSupport.ambiguous(index.snapshot(), ambiguous.query(),
                        ambiguous.candidates().stream().map(SnapshotIndex::nodeSummary).toList());
            }
            SnapshotIndex.Resolution toRes = index.resolveAny(toQuery);
            if (toRes instanceof SnapshotIndex.Resolution.NotFound missing) {
                return McpSupport.error(index.snapshot(), "NOT_FOUND", "Target node not found: '" + missing.query() + "'");
            }
            if (toRes instanceof SnapshotIndex.Resolution.Ambiguous ambiguous) {
                return McpSupport.ambiguous(index.snapshot(), ambiguous.query(),
                        ambiguous.candidates().stream().map(SnapshotIndex::nodeSummary).toList());
            }

            Node fromNode = ((SnapshotIndex.Resolution.Found) fromRes).node();
            Node toNode = ((SnapshotIndex.Resolution.Found) toRes).node();
            List<SnapshotIndex.PathResult> paths = index.explainPath(fromNode.id(), toNode.id(),
                    minConfidence, maxDepth, maxPaths);
            if (paths.isEmpty()) {
                return McpSupport.error(index.snapshot(), "NOT_FOUND",
                        "No path found from '" + fromNode.id().value() + "' to '" + toNode.id().value()
                                + "' with minConfidence=" + minConfidence + " and maxDepth=" + maxDepth);
            }
            List<Map<String, Object>> pathValues = paths.stream().map(path -> Map.<String, Object>of(
                    "nodes", path.nodes(),
                    "combinedConfidence", path.combinedConfidence(),
                    "hopCount", path.edges().size(),
                    "edges", path.edges().stream().map(SnapshotIndex::edgeValue).toList())).toList();
            Map<String, Object> extra = Map.of(
                    "from", SnapshotIndex.nodeSummary(fromNode),
                    "to", SnapshotIndex.nodeSummary(toNode),
                    "minConfidence", minConfidence);
            return McpSupport.truncatedListResponse(index.snapshot(), "paths", pathValues, extra,
                    maxPaths, maxResponseBytes,
                    "Paths from " + fromNode.id().value() + " to " + toNode.id().value());
        }));
    }

    private SnapshotIndex.Resolution resolveEntryOrNode(String query) {
        Optional<Node> exact = index.nodeById(query);
        if (exact.isPresent()) {
            return new SnapshotIndex.Resolution.Found(query, exact.orElseThrow());
        }
        List<Node> matchingEntries = index.entrypoints(Optional.empty(), Optional.empty()).stream()
                .filter(node -> node.name().equals(query)
                        || (node.attrs().get("trigger") instanceof dev.ghostmap.model.JsonValue.StringValue trigger
                        && trigger.value().equals(query)))
                .toList();
        if (matchingEntries.size() == 1) {
            return new SnapshotIndex.Resolution.Found(query, matchingEntries.getFirst());
        }
        if (matchingEntries.size() > 1) {
            return new SnapshotIndex.Resolution.Ambiguous(query, matchingEntries);
        }
        return index.resolveAny(query);
    }

    private McpSyncResponse<McpSchema.CallToolOutcome> safeCall(Map<String, Object> args,
                                                                ToolAction action) {
        try {
            return action.execute(args == null ? Map.of() : args);
        } catch (McpSupport.InvalidArgumentException exception) {
            return McpSupport.error(index.snapshot(), "INVALID_ARGUMENT", exception.getMessage());
        }
    }

    @FunctionalInterface
    private interface ToolAction {
        McpSyncResponse<McpSchema.CallToolOutcome> execute(Map<String, Object> args);
    }
}
