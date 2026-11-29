package dev.ghostmap.cli;

import dev.ghostmap.core.join.JoinPolicy;
import dev.ghostmap.core.join.JoinedGraph;
import dev.ghostmap.core.layer.Diagnostic;
import dev.ghostmap.core.layer.DiagnosticCode;
import dev.ghostmap.model.BlindSpotReport;
import dev.ghostmap.model.CanonicalId;
import dev.ghostmap.model.CanonicalId.MethodId;
import dev.ghostmap.model.CanonicalId.SiteId;
import dev.ghostmap.model.CanonicalId.TypeId;
import dev.ghostmap.model.CodeVersion;
import dev.ghostmap.model.Edge;
import dev.ghostmap.model.Evidence;
import dev.ghostmap.model.ExercisedCoverage;
import dev.ghostmap.model.JsonValue;
import dev.ghostmap.model.JsonValue.ArrayValue;
import dev.ghostmap.model.JsonValue.BooleanValue;
import dev.ghostmap.model.JsonValue.StringValue;
import dev.ghostmap.model.LayerId;
import dev.ghostmap.model.Node;
import dev.ghostmap.model.NodeKind;
import dev.ghostmap.model.Snapshot;
import dev.ghostmap.model.SnapshotJson;
import dev.ghostmap.model.SourceLocation;
import dev.ghostmap.model.RuntimeRun;
import dev.ghostmap.model.StaticRecall;
import dev.ghostmap.model.ToolInfo;
import dev.ghostmap.model.UnresolvedSiteKind;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.HashSet;

final class SnapshotAssembler {
    private static final String ZERO_HASH = "sha256:" + "0".repeat(64);

    Snapshot assemble(JoinedGraph graph, CodeVersion codeVersion, Set<LayerId> layersRun) {
        return assemble(graph, codeVersion, layersRun, List.of());
    }

    Snapshot assemble(JoinedGraph graph, CodeVersion codeVersion, Set<LayerId> layersRun,
                      List<RuntimeRun> runtimeRuns) {
        return assemble(graph, codeVersion, layersRun, runtimeRuns, Set.of(), Optional.empty(), Optional.empty(),
                List.of());
    }

    Snapshot assemble(JoinedGraph graph, CodeVersion codeVersion, Set<LayerId> layersRun,
                      List<RuntimeRun> runtimeRuns, Set<String> springProfiles,
                      Optional<Path> gitRoot, Optional<Path> sourceRoot, List<Path> resourceRoots) {
        List<Edge> rawEdges = distinctEdges(graph.modelEdges());
        List<Edge> edges = normalizeEdges(rawEdges, gitRoot, sourceRoot, resourceRoots);
        List<Node> nodes = normalizeNodes(closeNodeSet(graph.nodes(), edges), gitRoot, sourceRoot, resourceRoots);
        int materializedCalls = (int) graph.edges().stream().filter(edge -> edge.modelEdge().isPresent()).count();
        int unmaterialized = graph.edges().size() - materializedCalls;
        BlindSpotReport report = report(nodes, edges, unmaterialized, springProfiles, graph.diagnostics());
        Snapshot placeholder = new Snapshot(Snapshot.SCHEMA, ZERO_HASH, codeVersion,
                new ToolInfo("ghostmap", "0.1.0", JoinPolicy.VERSION), layersRun, runtimeRuns, nodes, edges, report);
        String snapshotId = hash(SnapshotJson.toJson(placeholder));
        return new Snapshot(Snapshot.SCHEMA, snapshotId, codeVersion, placeholder.tool(), layersRun,
                runtimeRuns, nodes, edges, report);
    }

    private static List<Edge> distinctEdges(List<Edge> edges) {
        Map<String, Edge> distinct = new LinkedHashMap<>();
        edges.stream().sorted(Comparator.comparing(edge -> edge.id().value()))
                .forEach(edge -> distinct.putIfAbsent(edge.id().value(), edge));
        return List.copyOf(distinct.values());
    }

    private static List<Node> closeNodeSet(List<Node> joinedNodes, List<Edge> edges) {
        Map<String, Node> nodes = new LinkedHashMap<>();
        joinedNodes.forEach(node -> nodes.put(node.id().value(), node));
        for (Edge edge : edges) {
            addInferredNode(nodes, edge.from());
            edge.target().ifPresent(target -> addInferredNode(nodes, target));
            edge.candidates().forEach(candidate -> addInferredNode(nodes, candidate));
        }
        return nodes.values().stream().sorted(Comparator.comparing(node -> node.id().value())).toList();
    }

    private static void addInferredNode(Map<String, Node> nodes, CanonicalId id) {
        if (nodes.containsKey(id.value())) {
            return;
        }
        Optional<TypeId> owner = id instanceof MethodId method
                ? Optional.of(new TypeId(method.binaryOwner())) : Optional.empty();
        String name = id instanceof MethodId method ? method.name() : id.value();
        Map<String, JsonValue> attrs = Map.of(
                "annotations", new ArrayValue(List.of()),
                "generated", new BooleanValue(false),
                "inferredFromCall", new BooleanValue(true),
                "provenance", new ArrayValue(List.of(new StringValue("BYTECODE"))));
        nodes.put(id.value(), new Node(id, id.kind(), name, owner, attrs, Optional.empty()));
        owner.ifPresent(type -> nodes.putIfAbsent(type.value(), new Node(type, NodeKind.TYPE,
                simpleName(type), Optional.empty(), attrs, Optional.empty())));
    }

    private static String simpleName(TypeId type) {
        int separator = Math.max(type.binaryName().lastIndexOf('.'), type.binaryName().lastIndexOf('$'));
        return type.binaryName().substring(separator + 1);
    }

    private static BlindSpotReport report(List<Node> nodes, List<Edge> edges, int unmaterialized,
                                          Set<String> springProfiles, List<Diagnostic> diagnostics) {
        Map<String, Long> byProvenance = new LinkedHashMap<>();
        for (Edge edge : edges) {
            String key = edge.provenance().stream().sorted(Comparator.comparingInt(Enum::ordinal))
                    .map(Enum::name).reduce((left, right) -> left + '+' + right).orElse("NONE");
            byProvenance.merge(key, 1L, Long::sum);
        }
        Map<String, Node> nodesById = new LinkedHashMap<>();
        nodes.forEach(node -> nodesById.put(node.id().value(), node));
        Map<UnresolvedSiteKind, Long> unresolved = new EnumMap<>(UnresolvedSiteKind.class);
        for (UnresolvedSiteKind kind : UnresolvedSiteKind.values()) {
            unresolved.put(kind, 0L);
        }
        edges.stream().filter(Edge.Unresolved.class::isInstance).map(Edge.Unresolved.class::cast)
                .forEach(edge -> unresolved.merge(unresolvedKind(edge, nodesById), 1L, Long::sum));

        List<Edge> runtimeEdges = edges.stream().filter(edge -> edge.provenance().contains(LayerId.RUNTIME)).toList();
        long phantomEdges = edges.stream().filter(edge -> edge.kind() == dev.ghostmap.model.EdgeKind.PHANTOM).count();
        Set<CanonicalId> exercisedMethods = new HashSet<>();
        for (Edge edge : runtimeEdges) {
            if (edge.from() instanceof MethodId method) {
                exercisedMethods.add(method);
            } else if (edge.from() instanceof SiteId site) {
                exercisedMethods.add(site.method());
            }
            edge.target().filter(MethodId.class::isInstance).map(MethodId.class::cast)
                    .ifPresent(exercisedMethods::add);
        }
        long methodsInScope = nodes.stream().filter(node -> node.kind() == NodeKind.METHOD).count();
        StaticRecall recall;
        String caveat;
        if (runtimeEdges.isEmpty()) {
            recall = new StaticRecall(OptionalDouble.empty(), OptionalDouble.empty());
            caveat = "No runtime facts were joined; static recall is unavailable. Recall is measured only over "
                    + "code exercised by recorded workloads and is never extrapolated to un-exercised code. ";
        } else {
            long astPredicted = runtimeEdges.stream()
                    .filter(edge -> edge.kind() != dev.ghostmap.model.EdgeKind.PHANTOM)
                    .filter(edge -> edge.provenance().contains(LayerId.AST)).count();
            long ghostMapPredicted = runtimeEdges.stream()
                    .filter(edge -> edge.kind() != dev.ghostmap.model.EdgeKind.PHANTOM).count();
            double denominator = runtimeEdges.size();
            recall = new StaticRecall(OptionalDouble.of(astPredicted / denominator),
                    OptionalDouble.of(ghostMapPredicted / denominator));
            caveat = "Recall is measured only over code exercised by the recorded workloads and must not be "
                    + "extrapolated to un-exercised code. ";
        }
        caveat += unmaterialized + " source call fact(s) lacked canonical endpoints and remain outside snapshot edges.";
        if (!springProfiles.isEmpty()) {
            caveat += " Active Spring profile(s): " + springProfiles.stream().sorted().toList() + ".";
        } else {
            Optional<String> skipped = diagnostics.stream()
                    .filter(diagnostic -> diagnostic.code() == DiagnosticCode.XML_PROFILE_SKIPPED)
                    .map(Diagnostic::message)
                    .findFirst();
            if (skipped.isPresent()) {
                caveat += " " + skipped.orElseThrow() + ".";
            }
        }
        return new BlindSpotReport(byProvenance, unresolved, phantomEdges,
                new ExercisedCoverage(exercisedMethods.size(), methodsInScope), recall, caveat);
    }

    private static List<Node> normalizeNodes(List<Node> nodes, Optional<Path> gitRoot,
                                             Optional<Path> sourceRoot, List<Path> resourceRoots) {
        if (gitRoot.isEmpty()) {
            return nodes;
        }
        Path repoRoot = gitRoot.orElseThrow().toAbsolutePath().normalize();
        return nodes.stream().map(node -> {
            if (node.location().isEmpty()) {
                return node;
            }
            SourceLocation current = node.location().orElseThrow();
            String normalized = normalizeNodeFile(node, current.file(), repoRoot, sourceRoot, resourceRoots);
            if (normalized.equals(current.file())) {
                return node;
            }
            return new Node(node.id(), node.kind(), node.name(), node.owner(), node.attrs(),
                    Optional.of(new SourceLocation(normalized, current.line(), current.endLine())));
        }).toList();
    }

    private static List<Edge> normalizeEdges(List<Edge> edges, Optional<Path> gitRoot,
                                             Optional<Path> sourceRoot, List<Path> resourceRoots) {
        if (gitRoot.isEmpty()) {
            return edges;
        }
        Path repoRoot = gitRoot.orElseThrow().toAbsolutePath().normalize();
        return edges.stream().map(edge -> normalizeEdge(edge, repoRoot, sourceRoot, resourceRoots)).toList();
    }

    private static Edge normalizeEdge(Edge edge, Path repoRoot, Optional<Path> sourceRoot, List<Path> resourceRoots) {
        boolean changed = false;
        List<Evidence> updated = new ArrayList<>(edge.evidence().size());
        for (Evidence item : edge.evidence()) {
            Evidence normalized = switch (item) {
                case Evidence.Ast ast -> {
                    String file = resolveSourceFile(ast.file(), Optional.empty(), repoRoot, sourceRoot)
                            .orElse(ast.file());
                    yield file.equals(ast.file()) ? ast : new Evidence.Ast(file, ast.line(), ast.text());
                }
                case Evidence.Wiring wiring -> {
                    String file = resolveResourceFile(wiring.file(), repoRoot, resourceRoots).orElse(wiring.file());
                    yield file.equals(wiring.file()) ? wiring
                            : new Evidence.Wiring(file, wiring.line(), wiring.bean());
                }
                case Evidence.Bytecode bytecode -> bytecode;
                case Evidence.Runtime runtime -> runtime;
            };
            if (normalized != item) {
                changed = true;
            }
            updated.add(normalized);
        }
        if (!changed) {
            return edge;
        }
        return switch (edge) {
            case Edge.Resolved resolved -> new Edge.Resolved(resolved.id(), resolved.kind(), resolved.from(),
                    resolved.to(), resolved.site(), resolved.provenance(), resolved.confidence(), resolved.rules(),
                    updated, resolved.dispatch(), resolved.candidates(), resolved.status());
            case Edge.Unresolved unresolved -> new Edge.Unresolved(unresolved.id(), unresolved.from(),
                    unresolved.unresolvedSite(), unresolved.provenance(), unresolved.confidence(), unresolved.rules(),
                    updated, unresolved.dispatch(), unresolved.candidates(), unresolved.partialKey());
        };
    }

    private static String normalizeNodeFile(Node node, String rawFile, Path repoRoot,
                                            Optional<Path> sourceRoot, List<Path> resourceRoots) {
        String file = rawFile.replace('\\', '/');
        if (node.kind() == NodeKind.BEAN) {
            return resolveResourceFile(file, repoRoot, resourceRoots).orElse(file);
        }
        Optional<String> ownerBinary = ownerBinaryName(node);
        return resolveSourceFile(file, ownerBinary, repoRoot, sourceRoot)
                .or(() -> resolveResourceFile(file, repoRoot, resourceRoots))
                .orElse(file);
    }

    private static Optional<String> ownerBinaryName(Node node) {
        if (node.owner().isPresent()) {
            return Optional.of(node.owner().orElseThrow().binaryName());
        }
        if (node.id() instanceof TypeId type) {
            return Optional.of(type.binaryName());
        }
        if (node.id() instanceof MethodId method) {
            return Optional.of(method.binaryOwner());
        }
        if (node.id() instanceof SiteId site) {
            return Optional.of(site.method().binaryOwner());
        }
        return Optional.empty();
    }

    private static Optional<String> resolveSourceFile(String file, Optional<String> ownerBinary,
                                                      Path repoRoot, Optional<Path> sourceRoot) {
        if (sourceRoot.isEmpty()) {
            return Optional.empty();
        }
        Path root = sourceRoot.orElseThrow().toAbsolutePath().normalize();
        Optional<String> direct = repoRelativeIfExists(root.resolve(file).normalize(), repoRoot);
        if (direct.isPresent()) {
            return direct;
        }
        if (!file.contains("/") && ownerBinary.isPresent()) {
            String binary = ownerBinary.orElseThrow();
            int dot = binary.lastIndexOf('.');
            String packagePrefix = dot > 0 ? binary.substring(0, dot).replace('.', '/') + '/' : "";
            return repoRelativeIfExists(root.resolve(packagePrefix + file).normalize(), repoRoot);
        }
        return Optional.empty();
    }

    private static Optional<String> resolveResourceFile(String file, Path repoRoot, List<Path> resourceRoots) {
        for (Path resourceRoot : resourceRoots) {
            Optional<String> resolved = repoRelativeIfExists(
                    resourceRoot.toAbsolutePath().normalize().resolve(file).normalize(), repoRoot);
            if (resolved.isPresent()) {
                return resolved;
            }
        }
        return Optional.empty();
    }

    private static Optional<String> repoRelativeIfExists(Path candidate, Path repoRoot) {
        if (!Files.isRegularFile(candidate)) {
            return Optional.empty();
        }
        Path normalized = candidate.toAbsolutePath().normalize();
        if (!normalized.startsWith(repoRoot)) {
            return Optional.empty();
        }
        return Optional.of(repoRoot.relativize(normalized).toString().replace('\\', '/'));
    }

    private static UnresolvedSiteKind unresolvedKind(Edge.Unresolved edge, Map<String, Node> nodesById) {
        return switch (edge.dispatch()) {
            case REFLECTION -> UnresolvedSiteKind.REFLECTION;
            case REGISTRY -> UnresolvedSiteKind.REGISTRY;
            case PROXY -> UnresolvedSiteKind.PROXY;
            case DYNAMIC -> {
                Node site = nodesById.get(edge.unresolvedSite().value());
                String dynamicKind = site == null ? "" : Optional.ofNullable(site.attrs().get("dynamicKind"))
                        .filter(StringValue.class::isInstance).map(StringValue.class::cast)
                        .map(StringValue::value).orElse("");
                yield "GET_BEAN".equals(dynamicKind) ? UnresolvedSiteKind.GETBEAN
                        : "REGISTRY".equals(dynamicKind) ? UnresolvedSiteKind.REGISTRY
                        : UnresolvedSiteKind.OTHER;
            }
            default -> UnresolvedSiteKind.OTHER;
        };
    }

    private static String hash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return "sha256:" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("JDK does not provide SHA-256", exception);
        }
    }
}
