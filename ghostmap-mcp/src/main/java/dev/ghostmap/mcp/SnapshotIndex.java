package dev.ghostmap.mcp;

import dev.ghostmap.model.BlindSpotReport;
import dev.ghostmap.model.CanonicalId;
import dev.ghostmap.model.CanonicalId.BeanId;
import dev.ghostmap.model.CanonicalId.MethodId;
import dev.ghostmap.model.CanonicalId.SiteId;
import dev.ghostmap.model.CanonicalId.TypeId;
import dev.ghostmap.model.CodeVersion;
import dev.ghostmap.model.Edge;
import dev.ghostmap.model.EdgeKind;
import dev.ghostmap.model.Evidence;
import dev.ghostmap.model.JsonValue;
import dev.ghostmap.model.JsonValue.BooleanValue;
import dev.ghostmap.model.JsonValue.StringValue;
import dev.ghostmap.model.Node;
import dev.ghostmap.model.NodeKind;
import dev.ghostmap.model.Snapshot;
import dev.ghostmap.model.SourceLocation;
import dev.ghostmap.model.TransactionCard;
import dev.ghostmap.model.TransactionCard.CardAspect;
import dev.ghostmap.model.TransactionCard.CardGap;
import dev.ghostmap.model.TransactionCard.CardHop;
import dev.ghostmap.model.TransactionCard.CardLocation;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeMap;

/** Read-only indexes and response projections for one loaded snapshot. */
final class SnapshotIndex {
    private final Snapshot snapshot;
    private final Map<String, Node> nodesById;
    private final Map<String, Edge> edgesById;
    private final Map<CanonicalId, List<Edge.Resolved>> outgoingWiringEdges;
    private final Map<CanonicalId, List<Edge.Resolved>> incomingInjectionEdges;
    private final Map<String, List<Edge>> outgoingEdgesByNode;
    private final Map<String, List<Edge.Resolved>> incomingEdgesByNode;
    private final Map<String, List<String>> phantomsBySite;

    SnapshotIndex(Snapshot snapshot) {
        if (snapshot == null) {
            throw new NullPointerException("snapshot");
        }
        this.snapshot = snapshot;
        Map<String, Node> indexedNodes = new LinkedHashMap<>();
        for (Node node : snapshot.nodes()) {
            indexedNodes.put(node.id().value(), node);
        }
        this.nodesById = Map.copyOf(indexedNodes);

        Map<String, Edge> indexedEdges = new LinkedHashMap<>();
        for (Edge edge : snapshot.edges()) {
            indexedEdges.put(edge.id().value(), edge);
        }
        this.edgesById = Map.copyOf(indexedEdges);
        this.outgoingWiringEdges = indexWiringEdges(snapshot.edges(), false);
        this.incomingInjectionEdges = indexWiringEdges(snapshot.edges(), true);
        this.outgoingEdgesByNode = indexOutgoingEdges(snapshot.edges());
        this.incomingEdgesByNode = indexIncomingEdges(snapshot.edges());
        this.phantomsBySite = indexPhantomsBySite(snapshot.edges());
    }

    Snapshot snapshot() {
        return snapshot;
    }

    Optional<Node> nodeById(String id) {
        return Optional.ofNullable(nodesById.get(id));
    }

    Optional<Edge> edgeById(String edgeId) {
        return Optional.ofNullable(edgesById.get(edgeId));
    }

    /** Bean/Type symbol resolution used by {@code who_injects}. */
    Resolution resolve(String query) {
        if (query == null || query.isBlank()) {
            return new Resolution.NotFound(query == null ? "" : query);
        }
        String normalized = query.strip();
        List<Node> matches;
        if (normalized.startsWith("b:") || normalized.startsWith("t:")) {
            Node exact = nodesById.get(normalized);
            matches = exact != null && (exact.kind() == NodeKind.BEAN || exact.kind() == NodeKind.TYPE)
                    ? List.of(exact) : List.of();
        } else {
            matches = snapshot.nodes().stream()
                    .filter(node -> node.kind() == NodeKind.BEAN || node.kind() == NodeKind.TYPE)
                    .filter(node -> names(node).contains(normalized))
                    .sorted(Comparator.comparing(node -> node.id().value()))
                    .toList();
        }
        if (matches.isEmpty()) {
            return new Resolution.NotFound(normalized);
        }
        if (matches.size() > 1) {
            return new Resolution.Ambiguous(normalized, matches);
        }
        return new Resolution.Found(normalized, matches.get(0));
    }

    /** General symbol resolution across all node kinds; returns candidates on ambiguity instead of guessing. */
    Resolution resolveAny(String query) {
        if (query == null || query.isBlank()) {
            return new Resolution.NotFound(query == null ? "" : query);
        }
        String normalized = query.strip();
        Node exact = nodesById.get(normalized);
        if (exact != null) {
            return new Resolution.Found(normalized, exact);
        }
        List<Node> matches = snapshot.nodes().stream()
                .filter(node -> anyNames(node).contains(normalized))
                .sorted(Comparator.comparing(node -> node.id().value()))
                .toList();
        if (matches.isEmpty()) {
            return new Resolution.NotFound(normalized);
        }
        if (matches.size() > 1) {
            return new Resolution.Ambiguous(normalized, matches);
        }
        return new Resolution.Found(normalized, matches.getFirst());
    }

    /** Case-insensitive search across all symbols, ranked with exact matches first. */
    List<Node> findSymbols(String query, Optional<NodeKind> kind) {
        String normalized = query == null ? "" : query.strip();
        if (normalized.isEmpty()) {
            return List.of();
        }
        String lower = normalized.toLowerCase(Locale.ROOT);
        List<Node> matched = snapshot.nodes().stream()
                .filter(node -> kind.isEmpty() || node.kind() == kind.orElseThrow())
                .filter(node -> matchesQuery(node, lower))
                .sorted(Comparator
                        .comparing((Node node) -> !isExactQueryMatch(node, normalized))
                        .thenComparing(node -> node.id().value()))
                .toList();
        return List.copyOf(matched);
    }

    List<Edge> callees(CanonicalId start, double minConfidence, int maxDepth) {
        Set<String> visitedNodes = new LinkedHashSet<>();
        Map<String, Edge> collected = new LinkedHashMap<>();
        Deque<TraversalStep> queue = new ArrayDeque<>();
        visitedNodes.add(start.value());
        queue.add(new TraversalStep(start.value(), 0));

        while (!queue.isEmpty()) {
            TraversalStep step = queue.removeFirst();
            if (step.depth() >= maxDepth) {
                continue;
            }
            for (Edge edge : outgoingEdgesByNode.getOrDefault(step.nodeId(), List.of())) {
                if (edge.confidence() < minConfidence) {
                    continue;
                }
                collected.putIfAbsent(edge.id().value(), edge);
                if (edge instanceof Edge.Resolved resolved && visitedNodes.add(resolved.to().value())) {
                    queue.addLast(new TraversalStep(resolved.to().value(), step.depth() + 1));
                }
            }
        }
        return collected.values().stream()
                .sorted(Comparator.comparingDouble(Edge::confidence).reversed()
                        .thenComparing(edge -> edge.id().value()))
                .toList();
    }

    List<Edge> callers(CanonicalId start, double minConfidence, int maxDepth) {
        Set<String> visitedNodes = new LinkedHashSet<>();
        Map<String, Edge> collected = new LinkedHashMap<>();
        Deque<TraversalStep> queue = new ArrayDeque<>();
        visitedNodes.add(start.value());
        queue.add(new TraversalStep(start.value(), 0));

        while (!queue.isEmpty()) {
            TraversalStep step = queue.removeFirst();
            if (step.depth() >= maxDepth) {
                continue;
            }
            for (Edge.Resolved edge : incomingEdgesByNode.getOrDefault(step.nodeId(), List.of())) {
                if (edge.confidence() < minConfidence) {
                    continue;
                }
                collected.putIfAbsent(edge.id().value(), edge);
                String callerId = edge.from() instanceof SiteId site
                        ? site.method().value() : edge.from().value();
                if (visitedNodes.add(callerId)) {
                    queue.addLast(new TraversalStep(callerId, step.depth() + 1));
                }
            }
        }
        return collected.values().stream()
                .sorted(Comparator.comparingDouble(Edge::confidence).reversed()
                        .thenComparing(edge -> edge.id().value()))
                .toList();
    }

    List<Node> entrypoints(Optional<String> kindFilter, Optional<String> textFilter) {
        String expectedKind = kindFilter.map(value -> value.strip().toUpperCase(Locale.ROOT)).orElse("");
        String lowerFilter = textFilter.map(value -> value.strip().toLowerCase(Locale.ROOT)).orElse("");
        return snapshot.nodes().stream()
                .filter(node -> node.kind() == NodeKind.ENTRY)
                .filter(node -> expectedKind.isEmpty()
                        || stringAttr(node, "entryKind").map(k -> k.equalsIgnoreCase(expectedKind)).orElse(false))
                .filter(node -> lowerFilter.isEmpty()
                        || node.id().value().toLowerCase(Locale.ROOT).contains(lowerFilter)
                        || node.name().toLowerCase(Locale.ROOT).contains(lowerFilter)
                        || stringAttr(node, "trigger").map(t -> t.toLowerCase(Locale.ROOT).contains(lowerFilter))
                                .orElse(false))
                .sorted(Comparator.comparing(node -> node.id().value()))
                .toList();
    }

    List<Map<String, Object>> unresolvedSites(Optional<CanonicalId> ownerFilter, Optional<String> dispatchFilter) {
        String expectedDispatch = dispatchFilter.map(value -> value.strip().toUpperCase(Locale.ROOT)).orElse("");
        return snapshot.edges().stream()
                .filter(Edge.Unresolved.class::isInstance)
                .map(Edge.Unresolved.class::cast)
                .filter(edge -> expectedDispatch.isEmpty()
                        || edge.dispatch().name().equalsIgnoreCase(expectedDispatch))
                .filter(edge -> ownerFilter.isEmpty() || matchesUnresolvedOwner(edge, ownerFilter.orElseThrow()))
                .sorted(Comparator.comparing((Edge.Unresolved edge) -> edge.unresolvedSite().value())
                        .thenComparing(edge -> edge.id().value()))
                .map(this::unresolvedEntry)
                .toList();
    }

    List<PathResult> explainPath(CanonicalId from, CanonicalId to, double minConfidence, int maxDepth, int maxPaths) {
        if (from.equals(to)) {
            return List.of(new PathResult(List.of(from.value()), List.of(), 1.0));
        }
        List<PathResult> results = new ArrayList<>();
        Set<String> excludedEdges = new HashSet<>();
        for (int attempt = 0; attempt < maxPaths; attempt++) {
            Optional<PathResult> found = shortestHighConfidencePath(from.value(), to.value(),
                    minConfidence, maxDepth, excludedEdges);
            if (found.isEmpty()) {
                break;
            }
            PathResult path = found.orElseThrow();
            results.add(path);
            if (path.edges().isEmpty()) {
                break;
            }
            // Exclude the lowest-confidence edge (tie-break by id) to search for a distinct alternative path.
            Edge.Resolved bottleneck = path.edges().stream()
                    .min(Comparator.comparingDouble(Edge::confidence).thenComparing(edge -> edge.id().value()))
                    .orElseThrow();
            excludedEdges.add(bottleneck.id().value());
        }
        return List.copyOf(results);
    }

    private Optional<PathResult> shortestHighConfidencePath(String start, String goal, double minConfidence,
                                                            int maxDepth, Set<String> excludedEdgeIds) {
        record State(String nodeId, int depth, double cost, List<String> nodes, List<Edge.Resolved> edges,
                     double combinedConfidence) {
        }
        PriorityQueue<State> queue = new PriorityQueue<>(
                Comparator.comparingDouble(State::cost)
                        .thenComparingInt(State::depth)
                        .thenComparing(State::nodeId));
        Map<String, Double> bestCost = new HashMap<>();
        bestCost.put(start, 0.0);
        queue.add(new State(start, 0, 0.0, List.of(start), List.of(), 1.0));

        while (!queue.isEmpty()) {
            State current = queue.poll();
            if (current.nodeId().equals(goal)) {
                return Optional.of(new PathResult(current.nodes(), current.edges(), current.combinedConfidence()));
            }
            if (current.depth() >= maxDepth) {
                continue;
            }
            if (current.cost() > bestCost.getOrDefault(current.nodeId(), Double.POSITIVE_INFINITY) + 1e-12) {
                continue;
            }
            for (Edge edge : outgoingEdgesByNode.getOrDefault(current.nodeId(), List.of())) {
                if (!(edge instanceof Edge.Resolved resolved)
                        || excludedEdgeIds.contains(resolved.id().value())
                        || resolved.confidence() < minConfidence) {
                    continue;
                }
                String next = resolved.to().value();
                if (current.nodes().contains(next)) {
                    continue;
                }
                double stepCost = -Math.log(Math.max(resolved.confidence(), 1e-9));
                double nextCost = current.cost() + stepCost;
                if (nextCost + 1e-12 < bestCost.getOrDefault(next, Double.POSITIVE_INFINITY)) {
                    bestCost.put(next, nextCost);
                    List<String> nextNodes = new ArrayList<>(current.nodes().size() + 1);
                    nextNodes.addAll(current.nodes());
                    nextNodes.add(next);
                    List<Edge.Resolved> nextEdges = new ArrayList<>(current.edges().size() + 1);
                    nextEdges.addAll(current.edges());
                    nextEdges.add(resolved);
                    queue.add(new State(next, current.depth() + 1, nextCost, List.copyOf(nextNodes),
                            List.copyOf(nextEdges), current.combinedConfidence() * resolved.confidence()));
                }
            }
        }
        return Optional.empty();
    }

    List<Map<String, Object>> injectionChains(Node resolved) {
        List<Node> injectedBeans = switch (resolved.id()) {
            case BeanId ignored -> List.of(resolved);
            case TypeId type -> beansBoundTo(type);
            default -> List.of();
        };
        List<Map<String, Object>> chains = new ArrayList<>();
        for (Node injectedBean : injectedBeans) {
            for (Edge.Resolved injection : incomingInjectionEdges.getOrDefault(injectedBean.id(), List.of())) {
                Node injector = nodesById.get(injection.from().value());
                if (injector == null || injector.kind() != NodeKind.BEAN) {
                    continue;
                }
                Map<String, Object> chain = new LinkedHashMap<>();
                chain.put("injector", nodeReference(injector));
                chain.put("injected", nodeReference(injectedBean));
                chain.put("xmlParentInheritance", parentChain(injector).stream()
                        .map(SnapshotIndex::nodeReference).toList());
                chain.put("injectionEdge", edgeValue(injection));
                chain.put("injectorBindings", bindingValues(injector.id()));
                chain.put("injectedBindings", bindingValues(injectedBean.id()));
                chains.add(Map.copyOf(chain));
            }
        }
        chains.sort(Comparator.comparing(chain -> ((Map<?, ?>) chain.get("injectionEdge")).get("id").toString()));
        return List.copyOf(chains);
    }

    static Map<String, Object> nodeReference(Node node) {
        return Map.of(
                "id", node.id().value(),
                "kind", node.kind().name(),
                "name", node.name());
    }

    static Map<String, Object> nodeSummary(Node node) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", node.id().value());
        value.put("kind", node.kind().name());
        value.put("name", node.name());
        node.owner().ifPresent(owner -> value.put("owner", owner.value()));
        stringAttr(node, "role").ifPresent(role -> value.put("role", role));
        stringAttr(node, "entryKind").ifPresent(kind -> value.put("entryKind", kind));
        stringAttr(node, "trigger").ifPresent(trigger -> value.put("trigger", trigger));
        stringAttr(node, "handler").ifPresent(handler -> value.put("handler", handler));
        if (node.attrs().get("generated") instanceof BooleanValue generated) {
            value.put("generated", generated.value());
        }
        node.location().ifPresent(loc -> value.put("loc", locationValue(loc)));
        return Map.copyOf(value);
    }

    static Map<String, Object> edgeValue(Edge.Resolved edge) {
        return edgeValue((Edge) edge);
    }

    static Map<String, Object> edgeValue(Edge edge) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", edge.id().value());
        value.put("kind", edge.kind().name());
        value.put("from", edge.from().value());
        edge.target().ifPresent(target -> value.put("to", target.value()));
        edge.site().ifPresent(site -> value.put("site", site.value()));
        value.put("provenance", edge.provenance().stream().sorted(Comparator.comparingInt(Enum::ordinal))
                .map(Enum::name).toList());
        value.put("confidence", edge.confidence());
        value.put("ruleIds", edge.rules());
        value.put("evidence", edge.evidence().stream().map(SnapshotIndex::evidenceValue).toList());
        value.put("dispatch", edge.dispatch().name());
        value.put("candidates", edge.candidates().stream().map(CanonicalId::value).toList());
        value.put("status", edge.status().name());
        if (edge instanceof Edge.Unresolved unresolved) {
            unresolved.partialKey().ifPresent(key -> value.put("partialKey", key));
        }
        return Map.copyOf(value);
    }

    static Map<String, Object> codeVersionValue(CodeVersion version) {
        return Map.of(
                "repo", version.repo(),
                "commit", version.commit(),
                "dirty", version.dirty(),
                "classHash", version.classHash(),
                "analysedAt", version.analysedAt().toString());
    }

    static Map<String, Object> reportValue(BlindSpotReport report) {
        Map<String, Long> unresolved = new TreeMap<>();
        report.unresolvedSites().forEach((kind, count) -> unresolved.put(kind.name(), count));
        Map<String, Object> recall = new LinkedHashMap<>();
        report.staticRecallOnExercised().astOnly().ifPresent(v -> recall.put("astOnly", v));
        report.staticRecallOnExercised().ghostMap().ifPresent(v -> recall.put("ghostMap", v));
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("edgesByProvenance", new TreeMap<>(report.edgesByProvenance()));
        value.put("unresolvedSites", unresolved);
        value.put("phantomEdges", report.phantomEdges());
        value.put("exercised", Map.of(
                "methodsExercised", report.exercised().methodsExercised(),
                "methodsInScope", report.exercised().methodsInScope()));
        value.put("staticRecallOnExercised", Map.copyOf(recall));
        value.put("caveat", report.caveat());
        return Map.copyOf(value);
    }

    static Map<String, Object> cardValue(TransactionCard card) {
        Map<String, Object> version = new LinkedHashMap<>();
        card.codeVersion().repo().ifPresent(repo -> version.put("repo", repo));
        version.put("commit", card.codeVersion().commit());
        version.put("dirty", card.codeVersion().dirty());
        version.put("classHash", card.codeVersion().classHash());

        Map<String, Object> entry = Map.of(
                "nodeId", card.entry().nodeId(),
                "kind", card.entry().kind().name(),
                "trigger", card.entry().trigger());

        List<Map<String, Object>> hops = card.hops().stream().map(SnapshotIndex::hopValue).toList();
        List<Map<String, Object>> gaps = card.gaps().stream().map(SnapshotIndex::gapValue).toList();
        Map<String, Object> summary = Map.of(
                "hopCount", card.summary().hopCount(),
                "minConfidence", card.summary().minConfidence(),
                "touches", card.summary().touches());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("schema", card.schema());
        result.put("cardId", card.cardId());
        result.put("snapshotId", card.snapshotId());
        result.put("codeVersion", Map.copyOf(version));
        result.put("entry", entry);
        result.put("hops", hops);
        result.put("gaps", gaps);
        result.put("summary", summary);
        return Map.copyOf(result);
    }

    private static Map<String, Object> hopValue(CardHop hop) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("seq", hop.seq());
        value.put("depth", hop.depth());
        value.put("nodeId", hop.nodeId());
        value.put("role", hop.role().name());
        value.put("loc", cardLocationValue(hop.loc()));
        hop.viaEdge().ifPresent(edge -> value.put("viaEdge", edge));
        value.put("provenance", hop.provenance().stream().sorted(Comparator.comparingInt(Enum::ordinal))
                .map(Enum::name).toList());
        value.put("confidence", hop.confidence());
        if (!hop.aspects().isEmpty()) {
            value.put("aspects", hop.aspects().stream().map(SnapshotIndex::aspectValue).toList());
        }
        return Map.copyOf(value);
    }

    private static Map<String, Object> aspectValue(CardAspect aspect) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("kind", aspect.kind().name());
        value.put("detail", aspect.detail());
        aspect.loc().ifPresent(loc -> value.put("loc", cardLocationValue(loc)));
        return Map.copyOf(value);
    }

    private static Map<String, Object> gapValue(CardGap gap) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("siteId", gap.siteId());
        value.put("dispatch", gap.dispatch());
        value.put("fromNodeId", gap.fromNodeId());
        value.put("loc", cardLocationValue(gap.loc()));
        gap.partialKey().ifPresent(key -> value.put("partialKey", key));
        value.put("phantomsObserved", gap.phantomsObserved());
        return Map.copyOf(value);
    }

    private static Map<String, Object> cardLocationValue(CardLocation loc) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("file", loc.file());
        value.put("line", loc.line());
        loc.url().ifPresent(url -> value.put("url", url));
        return Map.copyOf(value);
    }

    private static Map<String, Object> locationValue(SourceLocation loc) {
        return Map.of("file", loc.file(), "line", loc.line(), "endLine", loc.endLine());
    }

    private Map<String, Object> unresolvedEntry(Edge.Unresolved edge) {
        SiteId site = edge.unresolvedSite();
        Node siteNode = nodesById.get(site.value());
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("edgeId", edge.id().value());
        value.put("siteId", site.value());
        value.put("fromNodeId", site.method().value());
        value.put("dispatch", edge.dispatch().name());
        edge.partialKey().ifPresent(key -> value.put("partialKey", key));
        value.put("candidates", edge.candidates().stream().map(CanonicalId::value).toList());
        value.put("provenance", edge.provenance().stream().sorted(Comparator.comparingInt(Enum::ordinal))
                .map(Enum::name).toList());
        value.put("confidence", edge.confidence());
        value.put("ruleIds", edge.rules());
        value.put("evidence", edge.evidence().stream().map(SnapshotIndex::evidenceValue).toList());
        if (siteNode != null && siteNode.location().isPresent()) {
            value.put("loc", locationValue(siteNode.location().orElseThrow()));
        }
        value.put("phantomsObserved", phantomsBySite.getOrDefault(site.value(), List.of()));
        return Map.copyOf(value);
    }

    private boolean matchesUnresolvedOwner(Edge.Unresolved edge, CanonicalId ownerFilter) {
        SiteId site = edge.unresolvedSite();
        if (site.equals(ownerFilter) || site.method().equals(ownerFilter)) {
            return true;
        }
        if (ownerFilter instanceof TypeId type && site.method().binaryOwner().equals(type.binaryName())) {
            return true;
        }
        Node siteNode = nodesById.get(site.value());
        return siteNode != null && stringAttr(siteNode, "ownerBean")
                .filter(ownerFilter.value()::equals).isPresent();
    }

    private List<Map<String, Object>> bindingValues(CanonicalId bean) {
        return outgoingWiringEdges.getOrDefault(bean, List.of()).stream()
                .filter(edge -> edge.kind() == EdgeKind.BINDS)
                .map(SnapshotIndex::edgeValue)
                .toList();
    }

    private List<Node> beansBoundTo(TypeId type) {
        return snapshot.edges().stream()
                .filter(Edge.Resolved.class::isInstance)
                .map(Edge.Resolved.class::cast)
                .filter(edge -> edge.kind() == EdgeKind.BINDS && edge.to().equals(type))
                .map(edge -> nodesById.get(edge.from().value()))
                .filter(node -> node != null && node.kind() == NodeKind.BEAN)
                .distinct()
                .sorted(Comparator.comparing(node -> node.id().value()))
                .toList();
    }

    private List<Node> parentChain(Node bean) {
        List<Node> chain = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        Node current = bean;
        while (current != null && seen.add(current.id().value())) {
            chain.add(current);
            current = parent(current).map(nodesById::get).orElse(null);
        }
        return List.copyOf(chain);
    }

    private static Optional<String> parent(Node bean) {
        JsonValue parent = bean.attrs().get("parent");
        if (!(parent instanceof StringValue string) || string.value().isBlank()
                || !(bean.id() instanceof BeanId beanId)) {
            return Optional.empty();
        }
        String value = string.value();
        if (value.startsWith("b:")) {
            return Optional.of(value);
        }
        return Optional.of(new BeanId(beanId.context(), value).value());
    }

    private static Set<String> names(Node node) {
        Set<String> names = new LinkedHashSet<>();
        names.add(node.name());
        switch (node.id()) {
            case BeanId bean -> names.add(bean.beanId());
            case TypeId type -> {
                names.add(type.binaryName());
                names.add(simpleName(type.binaryName()));
            }
            default -> {
                // Only bean and type nodes reach this method.
            }
        }
        return Set.copyOf(names);
    }

    private static Set<String> anyNames(Node node) {
        Set<String> result = new LinkedHashSet<>();
        result.add(node.id().value());
        result.add(node.name());
        stringAttr(node, "trigger").ifPresent(result::add);
        switch (node.id()) {
            case BeanId bean -> result.add(bean.beanId());
            case TypeId type -> {
                result.add(type.binaryName());
                result.add(simpleName(type.binaryName()));
            }
            case MethodId method -> {
                result.add(method.binaryOwner() + '#' + method.name());
                result.add(simpleName(method.binaryOwner()) + '#' + method.name());
                result.add(method.binaryOwner() + '#' + method.name() + method.descriptor());
            }
            default -> {
                // Other kinds match by canonical id or name.
            }
        }
        return Set.copyOf(result);
    }

    private static boolean matchesQuery(Node node, String lowerQuery) {
        if (node.id().value().toLowerCase(Locale.ROOT).contains(lowerQuery)
                || node.name().toLowerCase(Locale.ROOT).contains(lowerQuery)) {
            return true;
        }
        return stringAttr(node, "trigger")
                .map(trigger -> trigger.toLowerCase(Locale.ROOT).contains(lowerQuery))
                .orElse(false);
    }

    private static boolean isExactQueryMatch(Node node, String query) {
        return anyNames(node).stream().anyMatch(candidate -> candidate.equalsIgnoreCase(query));
    }

    private static String simpleName(String binaryName) {
        int packageSeparator = Math.max(binaryName.lastIndexOf('.'), binaryName.lastIndexOf('$'));
        return binaryName.substring(packageSeparator + 1);
    }

    private static Optional<String> stringAttr(Node node, String key) {
        return node.attrs().get(key) instanceof StringValue value ? Optional.of(value.value()) : Optional.empty();
    }

    private static Map<CanonicalId, List<Edge.Resolved>> indexWiringEdges(List<Edge> edges, boolean incomingInjections) {
        Map<CanonicalId, List<Edge.Resolved>> indexed = new LinkedHashMap<>();
        edges.stream()
                .filter(Edge.Resolved.class::isInstance)
                .map(Edge.Resolved.class::cast)
                .filter(edge -> edge.kind() == EdgeKind.BINDS || edge.kind() == EdgeKind.INJECTS)
                .filter(edge -> !incomingInjections || edge.kind() == EdgeKind.INJECTS)
                .sorted(Comparator.comparing(edge -> edge.id().value()))
                .forEach(edge -> {
                    CanonicalId key = incomingInjections ? edge.to() : edge.from();
                    indexed.computeIfAbsent(key, ignored -> new ArrayList<>()).add(edge);
                });
        indexed.replaceAll((ignored, values) -> List.copyOf(values));
        return Map.copyOf(indexed);
    }

    private static Map<String, List<Edge>> indexOutgoingEdges(List<Edge> edges) {
        Map<String, List<Edge>> indexed = new LinkedHashMap<>();
        for (Edge edge : edges) {
            indexed.computeIfAbsent(edge.from().value(), ignored -> new ArrayList<>()).add(edge);
            if (edge.from() instanceof SiteId site) {
                indexed.computeIfAbsent(site.method().value(), ignored -> new ArrayList<>()).add(edge);
            }
        }
        Comparator<Edge> order = Comparator.comparingDouble(Edge::confidence).reversed()
                .thenComparing(edge -> edge.id().value());
        indexed.replaceAll((ignored, values) -> values.stream().distinct().sorted(order).toList());
        return Map.copyOf(indexed);
    }

    private static Map<String, List<Edge.Resolved>> indexIncomingEdges(List<Edge> edges) {
        Map<String, List<Edge.Resolved>> indexed = new LinkedHashMap<>();
        for (Edge edge : edges) {
            if (edge instanceof Edge.Resolved resolved) {
                indexed.computeIfAbsent(resolved.to().value(), ignored -> new ArrayList<>()).add(resolved);
            }
        }
        Comparator<Edge.Resolved> order = Comparator.comparingDouble(Edge.Resolved::confidence).reversed()
                .thenComparing(edge -> edge.id().value());
        indexed.replaceAll((ignored, values) -> values.stream().distinct().sorted(order).toList());
        return Map.copyOf(indexed);
    }

    private static Map<String, List<String>> indexPhantomsBySite(List<Edge> edges) {
        Map<String, Set<String>> phantoms = new LinkedHashMap<>();
        for (Edge edge : edges) {
            if (edge instanceof Edge.Resolved resolved && resolved.kind() == EdgeKind.PHANTOM
                    && resolved.site().isPresent()) {
                phantoms.computeIfAbsent(resolved.site().orElseThrow().value(), ignored -> new LinkedHashSet<>())
                        .add(resolved.to().value());
            }
        }
        Map<String, List<String>> sorted = new LinkedHashMap<>();
        phantoms.forEach((site, targets) -> sorted.put(site, targets.stream().sorted().toList()));
        return Map.copyOf(sorted);
    }

    private static Map<String, Object> evidenceValue(Evidence evidence) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("layer", evidence.layer().name());
        switch (evidence) {
            case Evidence.Ast ast -> {
                value.put("file", ast.file());
                value.put("line", ast.line());
                value.put("text", ast.text());
            }
            case Evidence.Bytecode bytecode -> {
                value.put("class", bytecode.classFile());
                value.put("offset", bytecode.offset());
                value.put("instruction", bytecode.instruction());
                value.put("owner", bytecode.owner());
                value.put("name", bytecode.name());
                value.put("descriptor", bytecode.descriptor());
            }
            case Evidence.Wiring wiring -> {
                value.put("file", wiring.file());
                value.put("line", wiring.line());
                value.put("bean", wiring.bean().value());
            }
            case Evidence.Runtime runtime -> {
                value.put("runId", runtime.runId());
                value.put("hits", runtime.hits());
            }
        }
        return Map.copyOf(value);
    }

    private record TraversalStep(String nodeId, int depth) {
    }

    record PathResult(List<String> nodes, List<Edge.Resolved> edges, double combinedConfidence) {
        PathResult {
            nodes = List.copyOf(nodes);
            edges = List.copyOf(edges);
        }
    }

    sealed interface Resolution {
        String query();

        record Found(String query, Node node) implements Resolution {
        }

        record NotFound(String query) implements Resolution {
        }

        record Ambiguous(String query, List<Node> candidates) implements Resolution {
            public Ambiguous {
                candidates = List.copyOf(candidates);
            }
        }
    }
}
