package dev.ghostmap.core.join.rules;

import dev.ghostmap.core.join.EvidenceContribution;
import dev.ghostmap.core.join.JoinContext;
import dev.ghostmap.core.join.JoinRule;
import dev.ghostmap.core.join.JoinedEdge;
import dev.ghostmap.core.layer.Diagnostic;
import dev.ghostmap.core.layer.DiagnosticCode;
import dev.ghostmap.core.layer.DiagnosticSeverity;
import dev.ghostmap.core.layer.SymbolId;
import dev.ghostmap.core.layer.bytecode.JvmInvocationKind;
import dev.ghostmap.core.layer.wiring.UnresolvedWiringFact;
import dev.ghostmap.core.layer.wiring.WiringBindFact;
import dev.ghostmap.core.layer.wiring.WiringInjectionFact;
import dev.ghostmap.model.CanonicalId;
import dev.ghostmap.model.CanonicalId.BeanId;
import dev.ghostmap.model.CanonicalId.MethodId;
import dev.ghostmap.model.CanonicalId.SiteId;
import dev.ghostmap.model.CanonicalId.TypeId;
import dev.ghostmap.model.DispatchKind;
import dev.ghostmap.model.Edge;
import dev.ghostmap.model.EdgeId;
import dev.ghostmap.model.EdgeIds;
import dev.ghostmap.model.EdgeKind;
import dev.ghostmap.model.EdgeStatus;
import dev.ghostmap.model.Evidence;
import dev.ghostmap.model.JsonValue;
import dev.ghostmap.model.JsonValue.ArrayValue;
import dev.ghostmap.model.JsonValue.BooleanValue;
import dev.ghostmap.model.JsonValue.StringValue;
import dev.ghostmap.model.LayerId;
import dev.ghostmap.model.Node;
import dev.ghostmap.model.NodeKind;
import dev.ghostmap.model.SourceLocation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** R05: narrow virtual candidates using resolved injection and emit L3 wiring edges. */
public final class R05WiringNarrowing implements JoinRule {
    public static final String ID = "R05";
    public static final double WIRING_WEIGHT = 0.80;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void apply(JoinContext context) {
        Map<BeanId, TypeId> beanTypes = beanTypes(context);
        List<WiringInjectionFact> injections = context.edgeFacts().stream()
                .filter(entry -> entry.fact() instanceof WiringInjectionFact)
                .map(entry -> (WiringInjectionFact) entry.fact())
                .sorted(Comparator.comparing(fact -> fact.from().value() + '|' + fact.point() + '|'
                        + fact.target().value()))
                .toList();
        List<JoinedEdge> narrowed = new ArrayList<>();
        for (JoinedEdge edge : context.edges()) {
            Optional<Selection> selection = selection(edge, beanTypes, injections, context);
            if (selection.isEmpty()) {
                narrowed.add(edge);
                continue;
            }
            Selection selected = selection.orElseThrow();
            boolean candidateExists = edge.candidates().stream().filter(MethodId.class::isInstance)
                    .map(MethodId.class::cast)
                    .anyMatch(method -> method.binaryOwner().equals(selected.type().binaryName()));
            if (!candidateExists) {
                narrowed.add(edge);
                continue;
            }
            if (edge.target().filter(MethodId.class::isInstance).map(MethodId.class::cast)
                    .filter(method -> method.binaryOwner().equals(selected.type().binaryName())).isPresent()) {
                List<EvidenceContribution> contributions = new ArrayList<>(edge.contributions());
                contributions.add(new EvidenceContribution(LayerId.WIRING, WIRING_WEIGHT,
                        "WIRING_SELECTS_IMPLEMENTATION"));
                JoinedEdge selectedEdge = edge.withSupplementaryEvidence(selected.injection().evidence(),
                                contributions, edge.target().orElseThrow(), EdgeStatus.PREDICTED)
                        .withRule(ID);
                narrowed.add(selectedEdge);
            }
        }
        context.setEdges(narrowed);
        materializeWiringEdges(context, beanTypes, injections);
    }

    private static Optional<Selection> selection(JoinedEdge edge, Map<BeanId, TypeId> beanTypes,
                                                 List<WiringInjectionFact> injections,
                                                 JoinContext context) {
        if (edge.invocationKind().filter(kind -> kind == JvmInvocationKind.INVOKEVIRTUAL
                || kind == JvmInvocationKind.INVOKEINTERFACE).isEmpty()
                || !(edge.from() instanceof SymbolId.Canonical caller)
                || !(caller.id() instanceof MethodId callerMethod)) {
            return Optional.empty();
        }
        List<BeanId> ownerBeans = beanTypes.entrySet().stream()
                .filter(entry -> entry.getValue().binaryName().equals(callerMethod.binaryOwner()))
                .map(Map.Entry::getKey).toList();
        if (ownerBeans.isEmpty()) {
            return Optional.empty();
        }
        List<WiringInjectionFact> ownerInjections = injections.stream()
                .filter(injection -> injection.from() instanceof SymbolId.Canonical source
                        && source.id() instanceof BeanId bean && ownerBeans.contains(bean))
                .filter(injection -> injection.target() instanceof SymbolId.Canonical target
                        && target.id() instanceof BeanId && beanTypes.containsKey((BeanId) target.id()))
                .toList();
        if (ownerInjections.isEmpty()) {
            return Optional.empty();
        }
        if (edge.sourceFact().isPresent()) {
            String receiver = edge.sourceFact().orElseThrow().textualReceiver();
            String pointName = receiver.startsWith("this.") ? receiver.substring("this.".length()) : receiver;
            List<Selection> byName = ownerInjections.stream()
                    .filter(injection -> injection.point().name().filter(pointName::equals).isPresent())
                    .map(injection -> toSelection(injection, beanTypes))
                    .toList();
            Set<TypeId> namedTypes = byName.stream().map(Selection::type)
                    .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
            if (namedTypes.size() == 1) {
                TypeId type = namedTypes.iterator().next();
                return byName.stream().filter(candidate -> candidate.type().equals(type)).findFirst();
            }
            if (namedTypes.size() > 1) {
                context.addDiagnostic(new Diagnostic(DiagnosticCode.WIRING_NARROWING_AMBIGUOUS,
                        DiagnosticSeverity.WARNING,
                        edge.sourceFact().orElseThrow().evidence().file(),
                        edge.sourceFact().orElseThrow().evidence().line(),
                        "multiple wiring targets remain for receiver " + receiver + ": " + namedTypes));
                return Optional.empty();
            }
        }
        Set<String> candidateOwners = edge.candidates().stream()
                .filter(MethodId.class::isInstance)
                .map(MethodId.class::cast)
                .map(MethodId::binaryOwner)
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        if (candidateOwners.isEmpty()) {
            return Optional.empty();
        }
        List<Selection> byCandidateType = ownerInjections.stream()
                .map(injection -> toSelection(injection, beanTypes))
                .filter(candidate -> candidateOwners.contains(candidate.type().binaryName()))
                .toList();
        Set<TypeId> matchedTypes = byCandidateType.stream().map(Selection::type)
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        if (matchedTypes.size() == 1) {
            TypeId type = matchedTypes.iterator().next();
            return byCandidateType.stream().filter(candidate -> candidate.type().equals(type)).findFirst();
        }
        return Optional.empty();
    }

    private static Selection toSelection(WiringInjectionFact injection, Map<BeanId, TypeId> beanTypes) {
        BeanId target = (BeanId) ((SymbolId.Canonical) injection.target()).id();
        return new Selection(beanTypes.get(target), injection);
    }

    private static void materializeWiringEdges(JoinContext context, Map<BeanId, TypeId> beanTypes,
                                               List<WiringInjectionFact> injections) {
        Map<EdgeId, ResolvedWiringAccumulator> resolved = new LinkedHashMap<>();
        context.edgeFacts().stream()
                .filter(entry -> entry.fact() instanceof WiringBindFact)
                .map(entry -> (WiringBindFact) entry.fact())
                .forEach(bind -> {
                    BeanId from = (BeanId) ((SymbolId.Canonical) bind.from()).id();
                    TypeId to = (TypeId) ((SymbolId.Canonical) bind.target()).id();
                    EdgeId id = EdgeIds.canonical(EdgeKind.BINDS, from, Optional.of(to), Optional.empty());
                    resolved.computeIfAbsent(id, ignored -> new ResolvedWiringAccumulator(id, EdgeKind.BINDS, from, to))
                            .evidence().add(bind.evidence());
                });
        for (WiringInjectionFact injection : injections) {
            BeanId from = (BeanId) ((SymbolId.Canonical) injection.from()).id();
            BeanId to = (BeanId) ((SymbolId.Canonical) injection.target()).id();
            EdgeId id = EdgeIds.canonical(EdgeKind.INJECTS, from, Optional.of(to), Optional.empty());
            resolved.computeIfAbsent(id, ignored -> new ResolvedWiringAccumulator(id, EdgeKind.INJECTS, from, to))
                    .evidence().add(injection.evidence());
        }

        List<Edge> structural = new ArrayList<>();
        resolved.values().stream()
                .sorted(Comparator.comparing(accumulator -> accumulator.id().value()))
                .map(accumulator -> (Edge) new Edge.Resolved(
                        accumulator.id(), accumulator.kind(), accumulator.from(), accumulator.to(),
                        Optional.empty(), Set.of(LayerId.WIRING), WIRING_WEIGHT, List.of(ID),
                        sortedWiringEvidence(accumulator.evidence()), DispatchKind.STATIC,
                        List.of(), EdgeStatus.PREDICTED))
                .forEach(structural::add);

        List<Node> nodes = new ArrayList<>(context.nodes());
        Set<String> existingNodes = new LinkedHashSet<>();
        nodes.forEach(node -> existingNodes.add(node.id().value()));
        Map<EdgeId, UnresolvedWiringAccumulator> unresolved = new LinkedHashMap<>();
        context.edgeFacts().stream()
                .filter(entry -> entry.fact() instanceof UnresolvedWiringFact)
                .map(entry -> (UnresolvedWiringFact) entry.fact())
                .forEach(fact -> {
                    if (!(fact.from() instanceof SymbolId.Canonical canonical)
                            || !(canonical.id() instanceof BeanId ownerBean)) {
                        return;
                    }
                    SiteId site = wiringSiteId(ownerBean, beanTypes.get(ownerBean), fact);
                    EdgeId id = EdgeIds.canonical(EdgeKind.UNRESOLVED, site, Optional.empty(), Optional.of(site));
                    UnresolvedWiringAccumulator accumulator = unresolved.computeIfAbsent(id,
                            ignored -> new UnresolvedWiringAccumulator(id, site, ownerBean, fact));
                    accumulator.evidence().add(new Evidence.Wiring(fact.classFile(), fact.line(), ownerBean));
                    accumulator.candidates().addAll(fact.candidates());
                    if (existingNodes.add(site.value())) {
                        nodes.add(wiringSiteNode(site, ownerBean, fact));
                    }
                });
        unresolved.values().stream()
                .sorted(Comparator.comparing(accumulator -> accumulator.id().value()))
                .map(accumulator -> {
                    List<CanonicalId> candidates = accumulator.candidates().stream()
                            .distinct()
                            .sorted(Comparator.comparing(BeanId::value))
                            .map(candidate -> (CanonicalId) candidate)
                            .toList();
                    Optional<String> partialKey = accumulator.fact().requestedName()
                            .or(() -> Optional.of(accumulator.fact().requiredType()));
                    return (Edge) new Edge.Unresolved(
                            accumulator.id(), accumulator.site(), accumulator.site(),
                            Set.of(LayerId.WIRING), WIRING_WEIGHT, List.of(ID),
                            sortedWiringEvidence(accumulator.evidence()), DispatchKind.DYNAMIC,
                            candidates, partialKey);
                })
                .forEach(structural::add);

        if (nodes.size() != context.nodes().size()) {
            context.setNodes(nodes);
        }
        context.addStructuralEdges(structural);
    }

    private static List<Evidence> sortedWiringEvidence(List<Evidence.Wiring> items) {
        return items.stream()
                .distinct()
                .sorted(Comparator.comparing(Evidence.Wiring::file)
                        .thenComparingInt(Evidence.Wiring::line)
                        .thenComparing(item -> item.bean().value()))
                .map(item -> (Evidence) item)
                .toList();
    }

    private static SiteId wiringSiteId(BeanId ownerBean, TypeId ownerType, UnresolvedWiringFact fact) {
        String binaryOwner = ownerType != null
                ? ownerType.binaryName()
                : "wiring." + sanitizeBinarySegment(ownerBean.context()) + '.'
                + sanitizeBinarySegment(ownerBean.beanId());
        String qualifier = fact.point().name()
                .orElseGet(() -> fact.point().index().isPresent()
                        ? Integer.toString(fact.point().index().orElseThrow()) : "ref");
        String memberName = "$inject$" + fact.point().kind().name().toLowerCase(Locale.ROOT)
                + '$' + sanitizeMemberSegment(qualifier);
        return new SiteId(new MethodId(binaryOwner, memberName, "()V"), Math.max(0, fact.line()));
    }

    private static Node wiringSiteNode(SiteId site, BeanId ownerBean, UnresolvedWiringFact fact) {
        Map<String, JsonValue> attrs = new LinkedHashMap<>();
        attrs.put("annotations", new ArrayValue(List.of()));
        attrs.put("dynamicKind", new StringValue("WIRING_INJECTION"));
        attrs.put("generated", new BooleanValue(false));
        attrs.put("ownerBean", new StringValue(ownerBean.value()));
        attrs.put("requiredType", new StringValue(fact.requiredType()));
        fact.requestedName().ifPresent(name -> attrs.put("partialKey", new StringValue(name)));
        SourceLocation location = new SourceLocation(fact.classFile(), fact.line(), fact.line());
        return new Node(site, NodeKind.SITE, site.method().name() + '@' + site.bytecodeOffset(),
                Optional.of(new TypeId(site.method().binaryOwner())), attrs, Optional.of(location));
    }

    private static String sanitizeBinarySegment(String value) {
        StringBuilder sanitized = new StringBuilder(value.length());
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character == '/' || character == '#' || character == ':' || character == ';'
                    || character == '[' || Character.isWhitespace(character)) {
                sanitized.append('_');
            } else {
                sanitized.append(character);
            }
        }
        return sanitized.isEmpty() ? "bean" : sanitized.toString();
    }

    private static String sanitizeMemberSegment(String value) {
        StringBuilder sanitized = new StringBuilder(value.length());
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character == '#' || character == ':' || character == '(' || Character.isWhitespace(character)) {
                sanitized.append('_');
            } else {
                sanitized.append(character);
            }
        }
        return sanitized.isEmpty() ? "point" : sanitized.toString();
    }

    private static Map<BeanId, TypeId> beanTypes(JoinContext context) {
        Map<BeanId, TypeId> types = new HashMap<>();
        context.edgeFacts().stream().filter(entry -> entry.fact() instanceof WiringBindFact)
                .map(entry -> (WiringBindFact) entry.fact()).forEach(bind -> {
                    BeanId bean = (BeanId) ((SymbolId.Canonical) bind.from()).id();
                    TypeId type = (TypeId) ((SymbolId.Canonical) bind.target()).id();
                    types.put(bean, type);
                });
        return Map.copyOf(types);
    }

    private record Selection(TypeId type, WiringInjectionFact injection) {
    }

    private record ResolvedWiringAccumulator(EdgeId id, EdgeKind kind, CanonicalId from, CanonicalId to,
                                             List<Evidence.Wiring> evidence) {
        private ResolvedWiringAccumulator(EdgeId id, EdgeKind kind, CanonicalId from, CanonicalId to) {
            this(id, kind, from, to, new ArrayList<>());
        }
    }

    private record UnresolvedWiringAccumulator(EdgeId id, SiteId site, BeanId ownerBean,
                                               UnresolvedWiringFact fact, List<Evidence.Wiring> evidence,
                                               List<BeanId> candidates) {
        private UnresolvedWiringAccumulator(EdgeId id, SiteId site, BeanId ownerBean, UnresolvedWiringFact fact) {
            this(id, site, ownerBean, fact, new ArrayList<>(), new ArrayList<>());
        }
    }
}
