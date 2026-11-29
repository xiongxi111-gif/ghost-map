package dev.ghostmap.core.cards;

import dev.ghostmap.model.CanonicalId;
import dev.ghostmap.model.CanonicalId.BeanId;
import dev.ghostmap.model.CanonicalId.EntryId;
import dev.ghostmap.model.CanonicalId.ExternalId;
import dev.ghostmap.model.CanonicalId.MethodId;
import dev.ghostmap.model.CanonicalId.SiteId;
import dev.ghostmap.model.CanonicalId.TypeId;
import dev.ghostmap.model.CardJson;
import dev.ghostmap.model.CodeVersion;
import dev.ghostmap.model.Edge;
import dev.ghostmap.model.EdgeKind;
import dev.ghostmap.model.Evidence;
import dev.ghostmap.model.JsonValue;
import dev.ghostmap.model.JsonValue.ArrayValue;
import dev.ghostmap.model.JsonValue.NumberValue;
import dev.ghostmap.model.JsonValue.ObjectValue;
import dev.ghostmap.model.JsonValue.StringValue;
import dev.ghostmap.model.LayerId;
import dev.ghostmap.model.Node;
import dev.ghostmap.model.NodeKind;
import dev.ghostmap.model.Snapshot;
import dev.ghostmap.model.SourceLocation;
import dev.ghostmap.model.TransactionCard;
import dev.ghostmap.model.TransactionCard.AspectKind;
import dev.ghostmap.model.TransactionCard.CardAspect;
import dev.ghostmap.model.TransactionCard.CardCodeVersion;
import dev.ghostmap.model.TransactionCard.CardEntry;
import dev.ghostmap.model.TransactionCard.CardGap;
import dev.ghostmap.model.TransactionCard.CardHop;
import dev.ghostmap.model.TransactionCard.CardLocation;
import dev.ghostmap.model.TransactionCard.CardRole;
import dev.ghostmap.model.TransactionCard.CardSummary;
import dev.ghostmap.model.TransactionCard.EntryKind;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Builds deterministic, schema-validated transaction cards from read-only snapshots. */
public final class CardBuilder {
    private static final String ZERO_HASH = "sha256:" + "0".repeat(64);
    private static final List<String> FRAMEWORK_PREFIXES = List.of(
            "java.",
            "javax.",
            "jakarta.",
            "sun.",
            "jdk.",
            "com.sun.",
            "org.slf4j.",
            "org.apache.logging.",
            "ch.qos.logback.",
            "org.springframework.",
            "org.hibernate.",
            "org.aspectj.",
            "net.bytebuddy.");

    public TransactionCard build(Snapshot snapshot, String entryQuery) {
        return build(snapshot, entryQuery, CardOptions.DEFAULT);
    }

    public TransactionCard build(Snapshot snapshot, String entryQuery, CardOptions options) {
        if (snapshot == null || entryQuery == null || options == null) {
            throw new NullPointerException("snapshot, entryQuery, and options must not be null");
        }
        String query = entryQuery.strip();
        if (query.isEmpty()) {
            throw new IllegalArgumentException("entryQuery must not be blank");
        }
        Node entryNode = resolveEntryNode(snapshot, query);
        return buildFromNode(snapshot, entryNode.id(), options);
    }

    public List<TransactionCard> buildAll(Snapshot snapshot) {
        return buildAll(snapshot, CardOptions.DEFAULT);
    }

    public List<TransactionCard> buildAll(Snapshot snapshot, CardOptions options) {
        if (snapshot == null || options == null) {
            throw new NullPointerException("snapshot and options must not be null");
        }
        return snapshot.nodes().stream()
                .filter(node -> node.kind() == NodeKind.ENTRY)
                .sorted(Comparator.comparing(node -> node.id().value()))
                .map(node -> buildFromNode(snapshot, node.id(), options))
                .toList();
    }

    public TransactionCard buildFromNode(Snapshot snapshot, CanonicalId startNodeId, CardOptions options) {
        if (snapshot == null || startNodeId == null || options == null) {
            throw new NullPointerException("snapshot, startNodeId, and options must not be null");
        }
        Map<String, Node> nodesById = new LinkedHashMap<>();
        snapshot.nodes().forEach(node -> nodesById.put(node.id().value(), node));
        Node startNode = nodesById.get(startNodeId.value());
        if (startNode == null) {
            throw new IllegalArgumentException("start node not found in snapshot: " + startNodeId.value());
        }

        Map<String, List<Edge.Resolved>> outgoing = indexOutgoing(snapshot, options.minConfidence());
        Map<String, List<Edge.Unresolved>> unresolvedByOwner = indexUnresolved(snapshot, nodesById);
        Map<String, List<String>> phantomsBySite = indexPhantomsBySite(snapshot);

        List<CardHop> hops = new ArrayList<>();
        Map<String, CardGap> gapsBySite = new LinkedHashMap<>();
        Set<String> touches = new LinkedHashSet<>();
        Set<String> visited = new LinkedHashSet<>();
        Deque<QueueItem> queue = new ArrayDeque<>();

        visited.add(startNodeId.value());
        queue.add(new QueueItem(startNodeId, 0, Optional.empty()));

        while (!queue.isEmpty()) {
            QueueItem current = queue.removeFirst();
            Node node = nodesById.get(current.nodeId().value());
            CardRole role = mapRole(node, current.nodeId(), current.depth());
            CardLocation location = resolveLocation(node, current.viaEdge(), snapshot.codeVersion());
            Set<LayerId> provenance = resolveProvenance(node, current.viaEdge(), snapshot.layersRun());
            double confidence = current.viaEdge().map(Edge::confidence).orElse(1.0);
            List<CardAspect> aspects = extractAspects(node, snapshot.codeVersion());

            hops.add(new CardHop(hops.size(), current.depth(), current.nodeId().value(), role, location,
                    current.viaEdge().map(edge -> edge.id().value()), provenance, confidence, aspects));

            collectTouches(current.nodeId(), aspects, touches);
            collectGaps(current.nodeId(), node, unresolvedByOwner, nodesById, phantomsBySite,
                    snapshot.codeVersion(), gapsBySite);

            if (role == CardRole.DB || role == CardRole.EXTERNAL || current.depth() >= options.maxDepth()) {
                continue;
            }
            for (Edge.Resolved edge : outgoing.getOrDefault(current.nodeId().value(), List.of())) {
                CanonicalId target = edge.to();
                if (isFrameworkInternal(target, nodesById.get(target.value()))) {
                    continue;
                }
                if (visited.add(target.value())) {
                    queue.addLast(new QueueItem(target, current.depth() + 1, Optional.of(edge)));
                }
            }
        }

        double minConfidence = hops.stream()
                .filter(hop -> hop.viaEdge().isPresent())
                .mapToDouble(CardHop::confidence)
                .min()
                .orElse(1.0);
        List<String> sortedTouches = touches.stream().sorted().toList();
        CardSummary summary = new CardSummary(hops.size(), minConfidence, sortedTouches);
        CardEntry entry = buildCardEntry(startNode);
        CardCodeVersion version = CardCodeVersion.from(snapshot.codeVersion());
        List<CardGap> gaps = List.copyOf(gapsBySite.values());

        TransactionCard placeholder = new TransactionCard(TransactionCard.SCHEMA, ZERO_HASH,
                snapshot.snapshotId(), version, entry, hops, gaps, summary);
        String cardId = sha256(CardJson.toJson(placeholder));
        return new TransactionCard(TransactionCard.SCHEMA, cardId, snapshot.snapshotId(), version,
                entry, hops, gaps, summary);
    }

    private static Node resolveEntryNode(Snapshot snapshot, String query) {
        List<Node> byId = snapshot.nodes().stream()
                .filter(node -> node.id().value().equals(query))
                .toList();
        if (byId.size() == 1) {
            return byId.getFirst();
        }
        List<Node> byTrigger = snapshot.nodes().stream()
                .filter(node -> node.kind() == NodeKind.ENTRY)
                .filter(node -> stringAttr(node, "trigger").filter(query::equals).isPresent()
                        || node.name().equals(query))
                .sorted(Comparator.comparing(node -> node.id().value()))
                .toList();
        if (byTrigger.size() == 1) {
            return byTrigger.getFirst();
        }
        if (byTrigger.size() > 1) {
            throw new IllegalArgumentException("ambiguous entry '" + query + "': "
                    + byTrigger.stream().map(node -> node.id().value()).toList());
        }
        throw new IllegalArgumentException("entry not found: " + query);
    }

    private static Map<String, List<Edge.Resolved>> indexOutgoing(Snapshot snapshot, double minConfidence) {
        Map<String, List<Edge.Resolved>> outgoing = new LinkedHashMap<>();
        for (Edge edge : snapshot.edges()) {
            if (!(edge instanceof Edge.Resolved resolved)) {
                continue;
            }
            if (!isTraversable(resolved.kind()) || resolved.confidence() < minConfidence) {
                continue;
            }
            outgoing.computeIfAbsent(resolved.from().value(), ignored -> new ArrayList<>()).add(resolved);
            if (resolved.from() instanceof SiteId site) {
                outgoing.computeIfAbsent(site.method().value(), ignored -> new ArrayList<>()).add(resolved);
            }
        }
        Comparator<Edge.Resolved> order = Comparator.comparingDouble(Edge.Resolved::confidence).reversed()
                .thenComparing(edge -> edge.to().value())
                .thenComparing(edge -> edge.id().value());
        outgoing.replaceAll((ignored, list) -> list.stream().distinct().sorted(order).toList());
        return outgoing;
    }

    private static Map<String, List<Edge.Unresolved>> indexUnresolved(Snapshot snapshot, Map<String, Node> nodesById) {
        Map<String, List<Edge.Unresolved>> indexed = new LinkedHashMap<>();
        for (Edge edge : snapshot.edges()) {
            if (!(edge instanceof Edge.Unresolved unresolved)) {
                continue;
            }
            SiteId site = unresolved.unresolvedSite();
            indexed.computeIfAbsent(site.method().value(), ignored -> new ArrayList<>()).add(unresolved);
            Node siteNode = nodesById.get(site.value());
            if (siteNode != null) {
                stringAttr(siteNode, "ownerBean").ifPresent(ownerBean ->
                        indexed.computeIfAbsent(ownerBean, ignored -> new ArrayList<>()).add(unresolved));
            }
        }
        Comparator<Edge.Unresolved> order = Comparator
                .comparingInt((Edge.Unresolved edge) -> edge.unresolvedSite().bytecodeOffset())
                .thenComparing(edge -> edge.id().value());
        indexed.replaceAll((ignored, list) -> list.stream().distinct().sorted(order).toList());
        return indexed;
    }

    private static Map<String, List<String>> indexPhantomsBySite(Snapshot snapshot) {
        Map<String, Set<String>> phantoms = new LinkedHashMap<>();
        for (Edge edge : snapshot.edges()) {
            if (edge instanceof Edge.Resolved resolved && resolved.kind() == EdgeKind.PHANTOM
                    && resolved.site().isPresent()) {
                phantoms.computeIfAbsent(resolved.site().orElseThrow().value(), ignored -> new LinkedHashSet<>())
                        .add(resolved.to().value());
            }
        }
        Map<String, List<String>> sorted = new LinkedHashMap<>();
        phantoms.forEach((site, targets) -> sorted.put(site, targets.stream().sorted().toList()));
        return sorted;
    }

    private static boolean isTraversable(EdgeKind kind) {
        return kind == EdgeKind.CALLS
                || kind == EdgeKind.BINDS
                || kind == EdgeKind.ACCESSES
                || kind == EdgeKind.READS_CONFIG;
    }

    private static boolean isFrameworkInternal(CanonicalId target, Node targetNode) {
        if (target instanceof ExternalId || target instanceof EntryId) {
            return false;
        }
        if (targetNode != null && targetNode.kind() == NodeKind.EXTERNAL) {
            return false;
        }
        String binaryName = switch (target) {
            case MethodId method -> method.binaryOwner();
            case TypeId type -> type.binaryName();
            case BeanId ignored -> "";
            default -> "";
        };
        if (binaryName.isEmpty() || binaryName.startsWith("org.springframework.samples.")) {
            return false;
        }
        for (String prefix : FRAMEWORK_PREFIXES) {
            if (binaryName.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static CardEntry buildCardEntry(Node startNode) {
        if (startNode.kind() == NodeKind.ENTRY) {
            EntryKind kind = parseEntryKind(stringAttr(startNode, "entryKind").orElse(""), startNode.id());
            String trigger = stringAttr(startNode, "trigger").orElse(startNode.name());
            return new CardEntry(startNode.id().value(), kind, trigger);
        }
        String trigger = startNode.id() instanceof MethodId method
                ? method.binaryOwner() + '#' + method.name()
                : startNode.name();
        return new CardEntry(startNode.id().value(), EntryKind.MAIN, trigger);
    }

    private static EntryKind parseEntryKind(String raw, CanonicalId id) {
        if (!raw.isBlank()) {
            try {
                return EntryKind.valueOf(raw.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                // Fall back to EntryId kind prefix.
            }
        }
        if (id instanceof EntryId entryId) {
            return switch (entryId.entryKind().toLowerCase(Locale.ROOT)) {
                case "http" -> EntryKind.HTTP;
                case "xml", "xml_mapping" -> EntryKind.XML_MAPPING;
                case "scheduled" -> EntryKind.SCHEDULED;
                case "listener" -> EntryKind.LISTENER;
                default -> EntryKind.MAIN;
            };
        }
        return EntryKind.MAIN;
    }

    private static CardRole mapRole(Node node, CanonicalId id, int depth) {
        if (id instanceof ExternalId external) {
            return "jdbc".equalsIgnoreCase(external.externalKind()) ? CardRole.DB : CardRole.EXTERNAL;
        }
        if (id instanceof EntryId) {
            return CardRole.ENTRY;
        }
        if (node != null) {
            Optional<String> externalKind = stringAttr(node, "externalKind");
            if (externalKind.filter("jdbc"::equalsIgnoreCase).isPresent()) {
                return CardRole.DB;
            }
            Optional<String> role = stringAttr(node, "role");
            if (role.isPresent()) {
                return switch (role.orElseThrow().toUpperCase(Locale.ROOT)) {
                    case "ENTRY" -> CardRole.ENTRY;
                    case "CONTROLLER" -> CardRole.CONTROLLER;
                    case "SERVICE" -> CardRole.SERVICE;
                    case "DAO" -> CardRole.DAO;
                    case "DB" -> CardRole.DB;
                    case "EXTERNAL" -> CardRole.EXTERNAL;
                    default -> CardRole.OTHER;
                };
            }
        }
        return depth == 0 ? CardRole.ENTRY : CardRole.OTHER;
    }

    private static CardLocation resolveLocation(Node node, Optional<Edge.Resolved> viaEdge, CodeVersion version) {
        if (node != null && node.location().isPresent()) {
            SourceLocation loc = node.location().orElseThrow();
            return toCardLocation(loc.file(), loc.line(), version);
        }
        if (viaEdge.isPresent()) {
            Optional<CardLocation> fromEvidence = locationFromEvidence(viaEdge.orElseThrow().evidence(), version);
            if (fromEvidence.isPresent()) {
                return fromEvidence.orElseThrow();
            }
        }
        if (node != null) {
            Optional<String> classFile = stringAttr(node, "classFile");
            if (classFile.isPresent()) {
                return toCardLocation(classFile.orElseThrow(), 1, version);
            }
            return new CardLocation(node.id().value(), 1);
        }
        return new CardLocation("unknown", 1);
    }

    private static CardLocation resolveUnresolvedLocation(Edge.Unresolved unresolved, Node siteNode,
                                                          Node ownerNode, CodeVersion version) {
        if (siteNode != null && siteNode.location().isPresent()) {
            SourceLocation loc = siteNode.location().orElseThrow();
            return toCardLocation(loc.file(), loc.line(), version);
        }
        Optional<CardLocation> fromEvidence = locationFromEvidence(unresolved.evidence(), version);
        if (fromEvidence.isPresent()) {
            return fromEvidence.orElseThrow();
        }
        if (ownerNode != null && ownerNode.location().isPresent()) {
            SourceLocation loc = ownerNode.location().orElseThrow();
            return toCardLocation(loc.file(), loc.line(), version);
        }
        return new CardLocation(unresolved.unresolvedSite().value(), 1);
    }

    private static Optional<CardLocation> locationFromEvidence(List<Evidence> evidence, CodeVersion version) {
        for (Evidence item : evidence) {
            if (item instanceof Evidence.Ast ast) {
                return Optional.of(toCardLocation(ast.file(), ast.line(), version));
            }
        }
        for (Evidence item : evidence) {
            if (item instanceof Evidence.Wiring wiring) {
                return Optional.of(toCardLocation(wiring.file(), wiring.line(), version));
            }
        }
        for (Evidence item : evidence) {
            if (item instanceof Evidence.Bytecode bytecode) {
                return Optional.of(toCardLocation(bytecode.classFile(), Math.max(1, bytecode.offset()), version));
            }
        }
        return Optional.empty();
    }

    private static CardLocation toCardLocation(String file, int line, CodeVersion version) {
        String normalized = file.replace('\\', '/');
        int safeLine = Math.max(1, line);
        return new CardLocation(normalized, safeLine, githubUrl(version, normalized, safeLine));
    }

    private static Optional<String> githubUrl(CodeVersion version, String file, int line) {
        if (version == null || file == null || file.isBlank()) {
            return Optional.empty();
        }
        String repo = version.repo();
        String commit = version.commit();
        if (repo == null || commit == null || commit.isBlank()
                || "UNVERSIONED".equals(commit) || "UNKNOWN".equals(commit)) {
            return Optional.empty();
        }
        if (!repo.startsWith("https://github.com/") && !repo.startsWith("http://github.com/")) {
            return Optional.empty();
        }
        if (file.startsWith("/") || file.contains("..") || file.contains(" ") || file.contains("!/")
                || file.endsWith(".class") || !file.contains("/")) {
            return Optional.empty();
        }
        String base = repo.endsWith(".git") ? repo.substring(0, repo.length() - 4) : repo;
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return Optional.of(base + "/blob/" + commit + '/' + file + "#L" + line);
    }

    private static Set<LayerId> resolveProvenance(Node node, Optional<Edge.Resolved> viaEdge,
                                                  Set<LayerId> fallbackLayers) {
        if (viaEdge.isPresent()) {
            return viaEdge.orElseThrow().provenance();
        }
        Set<LayerId> parsed = EnumSet.noneOf(LayerId.class);
        if (node != null && node.attrs().get("provenance") instanceof ArrayValue array) {
            for (JsonValue value : array.values()) {
                if (value instanceof StringValue string) {
                    try {
                        parsed.add(LayerId.valueOf(string.value()));
                    } catch (IllegalArgumentException ignored) {
                        // Ignore non-layer entries.
                    }
                }
            }
        }
        if (!parsed.isEmpty()) {
            return Set.copyOf(parsed);
        }
        return fallbackLayers.isEmpty() ? Set.of(LayerId.AST) : fallbackLayers;
    }

    private static List<CardAspect> extractAspects(Node node, CodeVersion version) {
        if (node == null || !(node.attrs().get("aspects") instanceof ArrayValue array)) {
            return List.of();
        }
        List<CardAspect> aspects = new ArrayList<>();
        for (JsonValue item : array.values()) {
            if (!(item instanceof ObjectValue object)) {
                continue;
            }
            if (!(object.values().get("kind") instanceof StringValue kindValue)
                    || !(object.values().get("detail") instanceof StringValue detailValue)) {
                continue;
            }
            AspectKind kind;
            try {
                kind = AspectKind.valueOf(kindValue.value());
            } catch (IllegalArgumentException exception) {
                continue;
            }
            Optional<CardLocation> loc = Optional.empty();
            if (object.values().get("loc") instanceof ObjectValue locObj
                    && locObj.values().get("file") instanceof StringValue fileValue
                    && locObj.values().get("line") instanceof NumberValue lineValue) {
                loc = Optional.of(toCardLocation(fileValue.value(), lineValue.value().intValue(), version));
            }
            aspects.add(new CardAspect(kind, detailValue.value(), loc));
        }
        return List.copyOf(aspects);
    }

    private static void collectTouches(CanonicalId nodeId, List<CardAspect> aspects, Set<String> touches) {
        if (nodeId instanceof ExternalId external) {
            touches.add(external.value());
        }
        for (CardAspect aspect : aspects) {
            if (aspect.kind() == AspectKind.CONFIG) {
                touches.add("config:" + aspect.detail());
            } else if (aspect.kind() == AspectKind.DB_ACCESS || aspect.kind() == AspectKind.EXTERNAL_CALL) {
                touches.add(aspect.detail());
            }
        }
    }

    private static void collectGaps(CanonicalId hopNodeId, Node hopNode,
                                    Map<String, List<Edge.Unresolved>> unresolvedByOwner,
                                    Map<String, Node> nodesById,
                                    Map<String, List<String>> phantomsBySite,
                                    CodeVersion version,
                                    Map<String, CardGap> gapsBySite) {
        for (Edge.Unresolved unresolved : unresolvedByOwner.getOrDefault(hopNodeId.value(), List.of())) {
            String siteId = unresolved.unresolvedSite().value();
            if (gapsBySite.containsKey(siteId)) {
                continue;
            }
            CardLocation loc = resolveUnresolvedLocation(unresolved, nodesById.get(siteId), hopNode, version);
            List<String> phantoms = phantomsBySite.getOrDefault(siteId, List.of());
            gapsBySite.put(siteId, new CardGap(siteId, unresolved.dispatch().name(), hopNodeId.value(),
                    loc, unresolved.partialKey(), phantoms));
        }
    }

    private static Optional<String> stringAttr(Node node, String key) {
        return node.attrs().get(key) instanceof StringValue value ? Optional.of(value.value()) : Optional.empty();
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return "sha256:" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("JDK does not provide SHA-256", exception);
        }
    }

    private record QueueItem(CanonicalId nodeId, int depth, Optional<Edge.Resolved> viaEdge) {
    }
}
