package dev.ghostmap.core.join.rules;

import dev.ghostmap.core.join.JoinContext;
import dev.ghostmap.core.join.JoinRule;
import dev.ghostmap.core.layer.SymbolId;
import dev.ghostmap.core.layer.bytecode.BytecodeCallFact;
import dev.ghostmap.core.layer.bytecode.BytecodeHierarchyFact;
import dev.ghostmap.core.layer.wiring.WiringBindFact;
import dev.ghostmap.model.CanonicalId;
import dev.ghostmap.model.CanonicalId.BeanId;
import dev.ghostmap.model.CanonicalId.EntryId;
import dev.ghostmap.model.CanonicalId.ExternalId;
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
import dev.ghostmap.model.JsonValue.NumberValue;
import dev.ghostmap.model.JsonValue.ObjectValue;
import dev.ghostmap.model.JsonValue.StringValue;
import dev.ghostmap.model.LayerId;
import dev.ghostmap.model.Node;
import dev.ghostmap.model.NodeKind;
import dev.ghostmap.model.SourceLocation;

import java.math.BigDecimal;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** R10: classify node roles, detect entry points, and attach architectural aspects. */
public final class R10RolesAndAspects implements JoinRule {
    public static final String ID = "R10";

    private static final int ACC_PUBLIC = 0x0001;
    private static final int ACC_STATIC = 0x0008;

    private static final Set<String> CONTROLLER_ANNOTATIONS = Set.of(
            "org.springframework.stereotype.Controller",
            "org.springframework.web.bind.annotation.RestController",
            "jakarta.ws.rs.Path",
            "javax.ws.rs.Path",
            "Controller",
            "RestController",
            "Path");
    private static final Set<String> SERVICE_ANNOTATIONS = Set.of(
            "org.springframework.stereotype.Service",
            "Service");
    private static final Set<String> DAO_ANNOTATIONS = Set.of(
            "org.springframework.stereotype.Repository",
            "org.springframework.data.repository.RepositoryDefinition",
            "Repository",
            "RepositoryDefinition");
    private static final Set<String> CONFIG_ANNOTATIONS = Set.of(
            "org.springframework.context.annotation.Configuration",
            "org.springframework.boot.autoconfigure.SpringBootApplication",
            "org.springframework.boot.autoconfigure.EnableAutoConfiguration",
            "org.springframework.boot.context.properties.ConfigurationProperties",
            "Configuration",
            "SpringBootApplication",
            "ConfigurationProperties");
    private static final Set<String> TRANSACTION_ANNOTATIONS = Set.of(
            "org.springframework.transaction.annotation.Transactional",
            "jakarta.transaction.Transactional",
            "javax.transaction.Transactional",
            "Transactional");
    private static final Set<String> SECURITY_ANNOTATIONS = Set.of(
            "org.springframework.security.access.prepost.PreAuthorize",
            "org.springframework.security.access.prepost.PostAuthorize",
            "org.springframework.security.access.annotation.Secured",
            "jakarta.annotation.security.RolesAllowed",
            "javax.annotation.security.RolesAllowed",
            "jakarta.annotation.security.PermitAll",
            "javax.annotation.security.PermitAll",
            "jakarta.annotation.security.DenyAll",
            "javax.annotation.security.DenyAll",
            "PreAuthorize",
            "PostAuthorize",
            "Secured",
            "RolesAllowed",
            "PermitAll",
            "DenyAll");
    private static final Set<String> ASYNC_ANNOTATIONS = Set.of(
            "org.springframework.scheduling.annotation.Async",
            "jakarta.ejb.Asynchronous",
            "javax.ejb.Asynchronous",
            "Async",
            "Asynchronous");
    private static final Set<String> SCHEDULED_ANNOTATIONS = Set.of(
            "org.springframework.scheduling.annotation.Scheduled",
            "Scheduled");
    private static final Set<String> VALUE_ANNOTATIONS = Set.of(
            "org.springframework.beans.factory.annotation.Value",
            "Value");
    private static final Map<String, String> HTTP_SHORTCUT_ANNOTATIONS = Map.ofEntries(
            Map.entry("org.springframework.web.bind.annotation.GetMapping", "GET"),
            Map.entry("org.springframework.web.bind.annotation.PostMapping", "POST"),
            Map.entry("org.springframework.web.bind.annotation.PutMapping", "PUT"),
            Map.entry("org.springframework.web.bind.annotation.DeleteMapping", "DELETE"),
            Map.entry("org.springframework.web.bind.annotation.PatchMapping", "PATCH"),
            Map.entry("GetMapping", "GET"),
            Map.entry("PostMapping", "POST"),
            Map.entry("PutMapping", "PUT"),
            Map.entry("DeleteMapping", "DELETE"),
            Map.entry("PatchMapping", "PATCH"),
            Map.entry("jakarta.ws.rs.GET", "GET"),
            Map.entry("jakarta.ws.rs.POST", "POST"),
            Map.entry("jakarta.ws.rs.PUT", "PUT"),
            Map.entry("jakarta.ws.rs.DELETE", "DELETE"),
            Map.entry("jakarta.ws.rs.PATCH", "PATCH"),
            Map.entry("javax.ws.rs.GET", "GET"),
            Map.entry("javax.ws.rs.POST", "POST"),
            Map.entry("javax.ws.rs.PUT", "PUT"),
            Map.entry("javax.ws.rs.DELETE", "DELETE"),
            Map.entry("javax.ws.rs.PATCH", "PATCH"));
    private static final Set<String> REQUEST_MAPPING_ANNOTATIONS = Set.of(
            "org.springframework.web.bind.annotation.RequestMapping",
            "RequestMapping");
    private static final Set<String> LISTENER_ANNOTATIONS = Set.of(
            "org.springframework.kafka.annotation.KafkaListener",
            "org.springframework.jms.annotation.JmsListener",
            "org.springframework.amqp.rabbit.annotation.RabbitListener",
            "io.awspring.cloud.sqs.annotation.SqsListener",
            "org.springframework.context.event.EventListener",
            "KafkaListener",
            "JmsListener",
            "RabbitListener",
            "SqsListener",
            "EventListener");
    private static final Set<String> SPRING_DATA_REPOSITORIES = Set.of(
            "org.springframework.data.repository.Repository",
            "org.springframework.data.repository.CrudRepository",
            "org.springframework.data.repository.ListCrudRepository",
            "org.springframework.data.repository.PagingAndSortingRepository",
            "org.springframework.data.repository.ListPagingAndSortingRepository",
            "org.springframework.data.jpa.repository.JpaRepository",
            "org.springframework.data.repository.reactive.ReactiveCrudRepository",
            "org.springframework.data.repository.reactive.ReactiveSortingRepository");
    private static final Pattern SQL_TABLE_PATTERN = Pattern.compile(
            "(?i)\\b(?:from|into|update|table(?:\\s+if\\s+exists)?)\\s+([a-zA-Z_][a-zA-Z0-9_.$]*)");
    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("\\$\\{([^:}]+)(?::[^}]*)?}");

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void apply(JoinContext context) {
        if (context.nodes().isEmpty() && context.edges().isEmpty() && context.structuralEdges().isEmpty()) {
            return;
        }
        Map<String, Node> nodesById = new LinkedHashMap<>();
        context.nodes().forEach(node -> nodesById.put(node.id().value(), node));

        Map<String, Set<String>> hierarchy = buildHierarchy(context);
        Map<BeanId, TypeId> beanTypes = beanTypes(context);
        Map<String, List<BeanId>> beansByName = indexBeansByName(context.nodes());
        Set<String> proxyRepositoryTypes = proxyRepositoryTypes(context.nodes(), beanTypes);

        Map<String, List<BytecodeCallFact>> callsByMethod = collectBytecodeCallsByMethod(context);
        Set<String> xmlMappedControllerBeans = new LinkedHashSet<>();
        Set<String> xmlMappedControllerTypes = new LinkedHashSet<>();
        collectXmlMappedControllers(context.nodes(), beanTypes, beansByName, xmlMappedControllerBeans,
                xmlMappedControllerTypes);

        Map<String, String> typeRoles = classifyTypes(context.nodes(), hierarchy, proxyRepositoryTypes,
                xmlMappedControllerTypes, callsByMethod);

        Map<String, List<AspectRecord>> aspectsByNode = new LinkedHashMap<>();
        Map<String, Node> addedNodes = new LinkedHashMap<>();
        Map<EdgeId, Edge> addedEdges = new LinkedHashMap<>();
        Set<String> entryHandlerMethods = new LinkedHashSet<>();

        detectMethodEntries(context.nodes(), nodesById, addedNodes, addedEdges, entryHandlerMethods);
        detectXmlEntries(context.nodes(), nodesById, beanTypes, beansByName, addedNodes, addedEdges,
                entryHandlerMethods);
        attachAnnotationAspects(context.nodes(), nodesById, aspectsByNode, addedNodes, addedEdges);
        attachCallAndBranchAspects(context.nodes(), nodesById, callsByMethod, proxyRepositoryTypes,
                aspectsByNode, addedNodes, addedEdges);

        List<Node> updatedNodes = new ArrayList<>(context.nodes().size() + addedNodes.size());
        for (Node node : context.nodes()) {
            Optional<String> role = resolveRole(node, typeRoles, beanTypes, xmlMappedControllerBeans,
                    entryHandlerMethods);
            List<AspectRecord> aspects = aspectsByNode.getOrDefault(node.id().value(), List.of());
            boolean isEntryHandler = entryHandlerMethods.contains(node.id().value());
            if (role.isEmpty() && aspects.isEmpty() && !isEntryHandler) {
                updatedNodes.add(node);
                continue;
            }
            Map<String, JsonValue> attrs = new LinkedHashMap<>(node.attrs());
            role.ifPresent(value -> attrs.put("role", new StringValue(value)));
            if (isEntryHandler) {
                attrs.put("entryPoint", new BooleanValue(true));
            }
            if (!aspects.isEmpty()) {
                attrs.put("aspects", aspectsToJson(aspects));
            }
            Set<String> rules = new LinkedHashSet<>(strings(node.attrs().get("joinRules")));
            rules.add(ID);
            attrs.put("joinRules", stringArray(rules));
            updatedNodes.add(new Node(node.id(), node.kind(), node.name(), node.owner(), attrs, node.location()));
        }
        addedNodes.values().stream()
                .filter(node -> !nodesById.containsKey(node.id().value()))
                .sorted(Comparator.comparing(node -> node.id().value()))
                .forEach(updatedNodes::add);

        context.setNodes(updatedNodes);
        if (!addedEdges.isEmpty()) {
            List<Edge> sortedEdges = addedEdges.values().stream()
                    .sorted(Comparator.comparing(edge -> edge.id().value()))
                    .toList();
            context.addStructuralEdges(sortedEdges);
        }
    }

    private static Map<String, Set<String>> buildHierarchy(JoinContext context) {
        Map<String, Set<String>> parents = new HashMap<>();
        context.edgeFacts().stream()
                .filter(entry -> entry.fact() instanceof BytecodeHierarchyFact)
                .map(entry -> (BytecodeHierarchyFact) entry.fact())
                .forEach(fact -> {
                    if (fact.from() instanceof SymbolId.Canonical from && from.id() instanceof TypeId child
                            && fact.target() instanceof SymbolId.Canonical to && to.id() instanceof TypeId parent) {
                        parents.computeIfAbsent(child.binaryName(), ignored -> new LinkedHashSet<>())
                                .add(parent.binaryName());
                    }
                });
        for (Node node : context.nodes()) {
            if (node.id() instanceof TypeId type) {
                String superName = stringAttr(node, "superName").orElse("");
                if (!superName.isBlank()) {
                    parents.computeIfAbsent(type.binaryName(), ignored -> new LinkedHashSet<>()).add(superName);
                }
                for (String iface : strings(node.attrs().get("interfaces"))) {
                    parents.computeIfAbsent(type.binaryName(), ignored -> new LinkedHashSet<>()).add(iface);
                }
            }
        }
        return parents;
    }

    private static Map<BeanId, TypeId> beanTypes(JoinContext context) {
        Map<BeanId, TypeId> result = new LinkedHashMap<>();
        context.edgeFacts().stream()
                .filter(entry -> entry.fact() instanceof WiringBindFact)
                .map(entry -> (WiringBindFact) entry.fact())
                .forEach(bind -> {
                    BeanId bean = (BeanId) ((SymbolId.Canonical) bind.from()).id();
                    TypeId type = (TypeId) ((SymbolId.Canonical) bind.target()).id();
                    result.put(bean, type);
                });
        return result;
    }

    private static Map<String, List<BeanId>> indexBeansByName(List<Node> nodes) {
        Map<String, List<BeanId>> index = new HashMap<>();
        for (Node node : nodes) {
            if (node.kind() != NodeKind.BEAN || !(node.id() instanceof BeanId beanId)) {
                continue;
            }
            index.computeIfAbsent(beanId.beanId(), ignored -> new ArrayList<>()).add(beanId);
            for (String alias : strings(node.attrs().get("aliases"))) {
                index.computeIfAbsent(alias, ignored -> new ArrayList<>()).add(beanId);
            }
        }
        index.replaceAll((ignored, list) -> list.stream().distinct()
                .sorted(Comparator.comparing(BeanId::value)).toList());
        return index;
    }

    private static Set<String> proxyRepositoryTypes(List<Node> nodes, Map<BeanId, TypeId> beanTypes) {
        Set<String> types = new LinkedHashSet<>();
        for (Node node : nodes) {
            if (node.kind() == NodeKind.BEAN && node.id() instanceof BeanId beanId
                    && boolAttr(node, "proxyGenerated")) {
                TypeId bound = beanTypes.get(beanId);
                if (bound != null) {
                    types.add(bound.binaryName());
                } else {
                    stringAttr(node, "class").ifPresent(types::add);
                }
            }
        }
        return types;
    }

    private static Map<String, List<BytecodeCallFact>> collectBytecodeCallsByMethod(JoinContext context) {
        Map<String, List<BytecodeCallFact>> calls = new LinkedHashMap<>();
        context.edgeFacts().stream()
                .filter(entry -> entry.fact() instanceof BytecodeCallFact)
                .map(entry -> (BytecodeCallFact) entry.fact())
                .sorted(Comparator.comparing((BytecodeCallFact call) -> call.site().value()))
                .forEach(call -> calls.computeIfAbsent(call.from().value(), ignored -> new ArrayList<>()).add(call));
        return calls;
    }

    private static void collectXmlMappedControllers(List<Node> nodes, Map<BeanId, TypeId> beanTypes,
                                                    Map<String, List<BeanId>> beansByName,
                                                    Set<String> controllerBeans, Set<String> controllerTypes) {
        for (Node node : nodes) {
            if (node.kind() != NodeKind.BEAN || !(node.id() instanceof BeanId beanId)) {
                continue;
            }
            if (boolAttr(node, "xmlViewController")) {
                controllerBeans.add(beanId.value());
                continue;
            }
            if (beanId.beanId().startsWith("/") || strings(node.attrs().get("aliases")).stream()
                    .anyMatch(alias -> alias.startsWith("/"))) {
                controllerBeans.add(beanId.value());
                Optional.ofNullable(beanTypes.get(beanId)).map(TypeId::binaryName).ifPresent(controllerTypes::add);
            }
            for (String mapping : strings(node.attrs().get("urlMappings"))) {
                int arrow = mapping.indexOf("->");
                if (arrow <= 0 || arrow + 2 >= mapping.length()) {
                    continue;
                }
                String targetName = mapping.substring(arrow + 2).strip();
                List<BeanId> targets = beansByName.getOrDefault(targetName, List.of());
                if (targets.size() == 1) {
                    BeanId target = targets.getFirst();
                    controllerBeans.add(target.value());
                    Optional.ofNullable(beanTypes.get(target)).map(TypeId::binaryName).ifPresent(controllerTypes::add);
                }
            }
        }
    }

    private static Map<String, String> classifyTypes(List<Node> nodes, Map<String, Set<String>> hierarchy,
                                                     Set<String> proxyRepositoryTypes,
                                                     Set<String> xmlMappedControllerTypes,
                                                     Map<String, List<BytecodeCallFact>> callsByMethod) {
        Set<String> typesTouchingDb = new HashSet<>();
        for (Node node : nodes) {
            if (node.kind() == NodeKind.FIELD && node.owner().isPresent()) {
                String descriptor = stringAttr(node, "descriptor").orElse("");
                if (isDbFrameworkDescriptor(descriptor)) {
                    typesTouchingDb.add(node.owner().orElseThrow().binaryName());
                }
            } else if (node.kind() == NodeKind.METHOD && node.owner().isPresent()) {
                for (BytecodeCallFact call : callsByMethod.getOrDefault(node.id().value(), List.of())) {
                    if (isDbFrameworkOwner(call.owner())) {
                        typesTouchingDb.add(node.owner().orElseThrow().binaryName());
                    }
                }
            }
        }

        Map<String, String> roles = new HashMap<>();
        for (Node node : nodes) {
            if (node.kind() != NodeKind.TYPE || !(node.id() instanceof TypeId typeId)) {
                continue;
            }
            String binary = typeId.binaryName();
            Set<String> annotations = new HashSet<>(strings(node.attrs().get("annotations")));
            if (isExternalFrameworkType(binary)) {
                roles.put(binary, "EXTERNAL");
            } else if (hasAny(annotations, CONTROLLER_ANNOTATIONS)
                    || xmlMappedControllerTypes.contains(binary)
                    || isSubtype(binary, "org.springframework.web.servlet.mvc.Controller", hierarchy)) {
                roles.put(binary, "CONTROLLER");
            } else if (hasAny(annotations, CONFIG_ANNOTATIONS) || isConfigFrameworkType(binary)) {
                roles.put(binary, "CONFIG");
            } else if (hasAny(annotations, DAO_ANNOTATIONS)
                    || proxyRepositoryTypes.contains(binary)
                    || isSpringDataRepository(binary, hierarchy)) {
                roles.put(binary, "DAO");
            } else if (hasAny(annotations, SERVICE_ANNOTATIONS)) {
                roles.put(binary, "SERVICE");
            } else if (typesTouchingDb.contains(binary)) {
                roles.put(binary, "DAO");
            } else if (hasAny(annotations, TRANSACTION_ANNOTATIONS)) {
                roles.put(binary, "SERVICE");
            }
        }
        return roles;
    }

    private static Optional<String> resolveRole(Node node, Map<String, String> typeRoles,
                                                Map<BeanId, TypeId> beanTypes,
                                                Set<String> xmlMappedControllerBeans,
                                                Set<String> entryHandlerMethods) {
        return switch (node.kind()) {
            case ENTRY -> Optional.of("ENTRY");
            case EXTERNAL -> Optional.of("EXTERNAL");
            case TYPE -> node.id() instanceof TypeId type
                    ? Optional.ofNullable(typeRoles.get(type.binaryName())) : Optional.empty();
            case METHOD -> {
                Optional<String> ownerRole = node.owner().map(TypeId::binaryName).map(typeRoles::get);
                if (ownerRole.isPresent()) {
                    yield ownerRole;
                }
                yield entryHandlerMethods.contains(node.id().value()) ? Optional.of("ENTRY") : Optional.empty();
            }
            case BEAN -> {
                if (xmlMappedControllerBeans.contains(node.id().value())) {
                    yield Optional.of("CONTROLLER");
                }
                if (node.id() instanceof BeanId beanId) {
                    TypeId bound = beanTypes.get(beanId);
                    if (bound != null && typeRoles.containsKey(bound.binaryName())) {
                        yield Optional.of(typeRoles.get(bound.binaryName()));
                    }
                }
                yield Optional.empty();
            }
            case FIELD, SITE -> Optional.empty();
        };
    }

    private static void detectMethodEntries(List<Node> nodes, Map<String, Node> nodesById,
                                            Map<String, Node> addedNodes, Map<EdgeId, Edge> addedEdges,
                                            Set<String> entryHandlerMethods) {
        for (Node node : nodes) {
            if (node.kind() != NodeKind.METHOD || !(node.id() instanceof MethodId methodId)) {
                continue;
            }
            Node ownerNode = node.owner().map(CanonicalId::value).map(nodesById::get).orElse(null);
            Set<String> annotations = new LinkedHashSet<>(strings(node.attrs().get("annotations")));

            // 1. HTTP handler mappings
            List<String> httpTriggers = httpTriggers(node, ownerNode, annotations);
            for (String trigger : httpTriggers) {
                registerMethodEntry(new EntryId("http", trigger), "HTTP", trigger, node, methodId,
                        addedNodes, addedEdges, entryHandlerMethods);
            }

            // 2. main entry point
            if (isMainMethod(node, methodId)) {
                String trigger = methodId.binaryOwner() + "#main";
                registerMethodEntry(new EntryId("main", trigger), "MAIN", trigger, node, methodId,
                        addedNodes, addedEdges, entryHandlerMethods);
            }

            // 3. @Scheduled entry point
            if (hasAny(annotations, SCHEDULED_ANNOTATIONS)) {
                String trigger = scheduledTrigger(node, methodId);
                registerMethodEntry(new EntryId("scheduled", trigger), "SCHEDULED", trigger, node, methodId,
                        addedNodes, addedEdges, entryHandlerMethods);
            }

            // 4. Message/event listeners
            for (String trigger : listenerTriggers(node, methodId, annotations)) {
                registerMethodEntry(new EntryId("listener", trigger), "LISTENER", trigger, node, methodId,
                        addedNodes, addedEdges, entryHandlerMethods);
            }
        }
    }

    private static void detectXmlEntries(List<Node> nodes, Map<String, Node> nodesById,
                                         Map<BeanId, TypeId> beanTypes, Map<String, List<BeanId>> beansByName,
                                         Map<String, Node> addedNodes, Map<EdgeId, Edge> addedEdges,
                                         Set<String> entryHandlerMethods) {
        for (Node node : nodes) {
            if (node.kind() != NodeKind.BEAN || !(node.id() instanceof BeanId beanId)) {
                continue;
            }
            if (boolAttr(node, "xmlViewController")) {
                String path = stringAttr(node, "path").orElse("");
                if (!path.isBlank()) {
                    Map<String, JsonValue> extras = new LinkedHashMap<>();
                    stringAttr(node, "viewName").ifPresent(view -> extras.put("viewName", new StringValue(view)));
                    registerXmlEntry(new EntryId("xml", path), path, node, beanId, beanId, extras,
                            addedNodes, addedEdges);
                }
                continue;
            }
            List<String> urlNames = new ArrayList<>();
            if (beanId.beanId().startsWith("/")) {
                urlNames.add(beanId.beanId());
            }
            strings(node.attrs().get("aliases")).stream()
                    .filter(alias -> alias.startsWith("/"))
                    .forEach(urlNames::add);
            for (String path : urlNames.stream().distinct().sorted().toList()) {
                CanonicalId target = resolveXmlControllerTarget(beanId, beanTypes, nodesById, entryHandlerMethods);
                registerXmlEntry(new EntryId("xml", path), path, node, beanId, target, Map.of(),
                        addedNodes, addedEdges);
            }
            for (String mapping : strings(node.attrs().get("urlMappings"))) {
                int arrow = mapping.indexOf("->");
                if (arrow <= 0 || arrow + 2 >= mapping.length()) {
                    continue;
                }
                String path = mapping.substring(0, arrow).strip();
                String targetName = mapping.substring(arrow + 2).strip();
                if (path.isBlank()) {
                    continue;
                }
                List<BeanId> targets = beansByName.getOrDefault(targetName, List.of());
                CanonicalId target = targets.size() == 1
                        ? resolveXmlControllerTarget(targets.getFirst(), beanTypes, nodesById, entryHandlerMethods)
                        : beanId;
                registerXmlEntry(new EntryId("xml", path), path, node, beanId, target, Map.of(),
                        addedNodes, addedEdges);
            }
        }
    }

    private static CanonicalId resolveXmlControllerTarget(BeanId controllerBean, Map<BeanId, TypeId> beanTypes,
                                                          Map<String, Node> nodesById,
                                                          Set<String> entryHandlerMethods) {
        TypeId boundType = beanTypes.get(controllerBean);
        if (boundType == null) {
            return controllerBean;
        }
        Optional<MethodId> handleRequest = nodesById.values().stream()
                .filter(candidate -> candidate.kind() == NodeKind.METHOD && candidate.id() instanceof MethodId)
                .map(candidate -> (MethodId) candidate.id())
                .filter(method -> method.binaryOwner().equals(boundType.binaryName()))
                .filter(method -> "handleRequest".equals(method.name()) || "handleRequestInternal".equals(method.name()))
                .sorted(Comparator.comparing(MethodId::value))
                .findFirst();
        if (handleRequest.isPresent()) {
            entryHandlerMethods.add(handleRequest.orElseThrow().value());
            return handleRequest.orElseThrow();
        }
        return controllerBean;
    }

    private static void registerMethodEntry(EntryId entryId, String entryKind, String trigger, Node methodNode,
                                            MethodId methodId, Map<String, Node> addedNodes,
                                            Map<EdgeId, Edge> addedEdges, Set<String> entryHandlerMethods) {
        entryHandlerMethods.add(methodId.value());
        List<Evidence> evidence = methodEntryEvidence(methodNode, methodId, trigger);
        if (evidence.isEmpty()) {
            return;
        }
        Set<LayerId> provenance = new LinkedHashSet<>();
        evidence.forEach(item -> provenance.add(item.layer()));
        double confidence = provenance.contains(LayerId.BYTECODE)
                ? R02CallMatch.BYTECODE_EXACT_WEIGHT : R02CallMatch.AST_RECEIVER_RESOLVED_WEIGHT;

        Map<String, JsonValue> attrs = new LinkedHashMap<>();
        attrs.put("annotations", new ArrayValue(List.of()));
        attrs.put("entryKind", new StringValue(entryKind));
        attrs.put("generated", new BooleanValue(false));
        attrs.put("handler", new StringValue(methodId.value()));
        attrs.put("joinRules", stringArray(Set.of(ID)));
        attrs.put("provenance", stringArray(provenance.stream().map(Enum::name)
                .collect(java.util.stream.Collectors.toSet())));
        attrs.put("role", new StringValue("ENTRY"));
        attrs.put("trigger", new StringValue(trigger));
        addedNodes.putIfAbsent(entryId.value(), new Node(entryId, NodeKind.ENTRY, trigger, Optional.empty(), attrs,
                methodNode.location()));

        EdgeId edgeId = EdgeIds.canonical(EdgeKind.CALLS, entryId, Optional.of(methodId), Optional.empty());
        addedEdges.putIfAbsent(edgeId, new Edge.Resolved(edgeId, EdgeKind.CALLS, entryId, methodId, Optional.empty(),
                provenance, confidence, List.of(ID), evidence, DispatchKind.STATIC, List.of(), EdgeStatus.PREDICTED));
    }

    private static void registerXmlEntry(EntryId entryId, String path, Node sourceBeanNode, BeanId sourceBean,
                                         CanonicalId target, Map<String, JsonValue> extras,
                                         Map<String, Node> addedNodes, Map<EdgeId, Edge> addedEdges) {
        String file = sourceBeanNode.location().map(SourceLocation::file).orElse(sourceBean.context());
        int line = sourceBeanNode.location().map(SourceLocation::line).orElse(1);
        Evidence.Wiring wiringEvidence = new Evidence.Wiring(file, line, sourceBean);

        Map<String, JsonValue> attrs = new LinkedHashMap<>();
        attrs.put("annotations", new ArrayValue(List.of()));
        attrs.put("entryKind", new StringValue("XML_MAPPING"));
        attrs.put("generated", new BooleanValue(false));
        attrs.put("handler", new StringValue(target.value()));
        attrs.put("joinRules", stringArray(Set.of(ID)));
        attrs.put("provenance", stringArray(Set.of(LayerId.WIRING.name())));
        attrs.put("role", new StringValue("ENTRY"));
        attrs.put("trigger", new StringValue(path));
        attrs.putAll(extras);
        addedNodes.putIfAbsent(entryId.value(), new Node(entryId, NodeKind.ENTRY, path, Optional.empty(), attrs,
                sourceBeanNode.location()));

        EdgeId edgeId = EdgeIds.canonical(EdgeKind.CALLS, entryId, Optional.of(target), Optional.empty());
        addedEdges.putIfAbsent(edgeId, new Edge.Resolved(edgeId, EdgeKind.CALLS, entryId, target, Optional.empty(),
                Set.of(LayerId.WIRING), R05WiringNarrowing.WIRING_WEIGHT, List.of(ID), List.of(wiringEvidence),
                DispatchKind.STATIC, List.of(), EdgeStatus.PREDICTED));
    }

    private static void attachAnnotationAspects(List<Node> nodes, Map<String, Node> nodesById,
                                                Map<String, List<AspectRecord>> aspectsByNode,
                                                Map<String, Node> addedNodes, Map<EdgeId, Edge> addedEdges) {
        for (Node node : nodes) {
            if (node.kind() != NodeKind.METHOD && node.kind() != NodeKind.TYPE && node.kind() != NodeKind.FIELD) {
                continue;
            }
            Node owner = node.owner().map(CanonicalId::value).map(nodesById::get).orElse(null);
            Set<String> ownAnnotations = new LinkedHashSet<>(strings(node.attrs().get("annotations")));
            Set<String> ownerAnnotations = owner == null ? Set.of()
                    : new LinkedHashSet<>(strings(owner.attrs().get("annotations")));

            // TRANSACTION
            if (hasAny(ownAnnotations, TRANSACTION_ANNOTATIONS)) {
                addAspect(aspectsByNode, node.id().value(),
                        new AspectRecord("TRANSACTION", transactionDetail(node), node.location()));
            } else if (node.kind() == NodeKind.METHOD && hasAny(ownerAnnotations, TRANSACTION_ANNOTATIONS)) {
                addAspect(aspectsByNode, node.id().value(),
                        new AspectRecord("TRANSACTION", transactionDetail(owner), owner.location()));
            }

            // SECURITY
            Optional<String> ownSecurity = firstMatching(ownAnnotations, SECURITY_ANNOTATIONS);
            if (ownSecurity.isPresent()) {
                addAspect(aspectsByNode, node.id().value(),
                        new AspectRecord("SECURITY", securityDetail(node, ownSecurity.orElseThrow()), node.location()));
            } else if (node.kind() == NodeKind.METHOD) {
                firstMatching(ownerAnnotations, SECURITY_ANNOTATIONS).ifPresent(annotation ->
                        addAspect(aspectsByNode, node.id().value(),
                                new AspectRecord("SECURITY", securityDetail(owner, annotation), owner.location())));
            }

            // ASYNC
            if (hasAny(ownAnnotations, ASYNC_ANNOTATIONS)) {
                addAspect(aspectsByNode, node.id().value(),
                        new AspectRecord("ASYNC", "@Async", node.location()));
            } else if (node.kind() == NodeKind.METHOD && hasAny(ownerAnnotations, ASYNC_ANNOTATIONS)) {
                addAspect(aspectsByNode, node.id().value(),
                        new AspectRecord("ASYNC", "@Async (class)", owner.location()));
            }

            // CONFIG (@Value, @ConfigurationProperties)
            if (hasAny(ownAnnotations, VALUE_ANNOTATIONS)) {
                String raw = firstAnnotationString(node, VALUE_ANNOTATIONS, "value").orElse("@Value");
                String key = extractConfigKey(raw);
                addAspect(aspectsByNode, node.id().value(), new AspectRecord("CONFIG", key, node.location()));
                if (!key.equals("@Value")) {
                    emitConfigEdge(node, key, addedNodes, addedEdges);
                }
            }
            if (ownAnnotations.contains("org.springframework.boot.context.properties.ConfigurationProperties")
                    || ownAnnotations.contains("ConfigurationProperties")) {
                String prefix = firstAnnotationString(node,
                        Set.of("org.springframework.boot.context.properties.ConfigurationProperties",
                                "ConfigurationProperties"), "prefix", "value").orElse("@ConfigurationProperties");
                addAspect(aspectsByNode, node.id().value(), new AspectRecord("CONFIG", prefix, node.location()));
                if (!prefix.equals("@ConfigurationProperties")) {
                    emitConfigEdge(node, prefix, addedNodes, addedEdges);
                }
            }
        }
    }

    private static void attachCallAndBranchAspects(List<Node> nodes, Map<String, Node> nodesById,
                                                   Map<String, List<BytecodeCallFact>> callsByMethod,
                                                   Set<String> proxyRepositoryTypes,
                                                   Map<String, List<AspectRecord>> aspectsByNode,
                                                   Map<String, Node> addedNodes, Map<EdgeId, Edge> addedEdges) {
        for (Node node : nodes) {
            if (node.kind() != NodeKind.METHOD || !(node.id() instanceof MethodId methodId)) {
                continue;
            }
            int branchCount = intAttr(node, "branchCount");
            if (branchCount > 0) {
                addAspect(aspectsByNode, node.id().value(),
                        new AspectRecord("BRANCH", "branches=" + branchCount, node.location()));
            }

            for (BytecodeCallFact call : callsByMethod.getOrDefault(node.id().value(), List.of())) {
                String ownerBinary = call.owner().replace('/', '.');
                Optional<SourceLocation> callLoc = callLocation(node, call);
                if (isDbFrameworkOwner(call.owner()) || proxyRepositoryTypes.contains(ownerBinary)) {
                    Optional<String> table = call.constantStringArgument().flatMap(R10RolesAndAspects::extractSqlTable);
                    if (table.isPresent()) {
                        String tableName = table.orElseThrow();
                        ExternalId externalId = new ExternalId("jdbc", tableName);
                        registerExternalNode(externalId, "jdbc", tableName, addedNodes);
                        emitAccessEdge(EdgeKind.ACCESSES, methodId, externalId, call, addedEdges);
                        addAspect(aspectsByNode, methodId.value(), new AspectRecord("DB_ACCESS",
                                "jdbc:" + tableName + " (" + simpleTypeName(ownerBinary) + '.' + call.methodName() + ')',
                                callLoc));
                    } else {
                        addAspect(aspectsByNode, methodId.value(), new AspectRecord("DB_ACCESS",
                                simpleTypeName(ownerBinary) + '.' + call.methodName(), callLoc));
                    }
                } else if (isExternalCallOwner(call.owner())) {
                    String externalKind = isMessagingOwner(call.owner()) ? "messaging" : "http";
                    Optional<String> target = call.constantStringArgument()
                            .map(literal -> normalizeExternalTarget(externalKind, literal))
                            .filter(value -> !value.isBlank());
                    if (target.isPresent()) {
                        ExternalId externalId = new ExternalId(externalKind, target.orElseThrow());
                        registerExternalNode(externalId, externalKind, target.orElseThrow(), addedNodes);
                        emitAccessEdge(EdgeKind.ACCESSES, methodId, externalId, call, addedEdges);
                        addAspect(aspectsByNode, methodId.value(), new AspectRecord("EXTERNAL_CALL",
                                externalKind + ':' + target.orElseThrow() + " (" + simpleTypeName(ownerBinary) + '.'
                                        + call.methodName() + ')', callLoc));
                    } else {
                        addAspect(aspectsByNode, methodId.value(), new AspectRecord("EXTERNAL_CALL",
                                simpleTypeName(ownerBinary) + '.' + call.methodName(), callLoc));
                    }
                } else if (isConfigCall(call.owner(), call.methodName())) {
                    Optional<String> key = call.constantStringArgument().map(R10RolesAndAspects::extractConfigKey)
                            .filter(value -> !value.isBlank());
                    String detail = key.orElseGet(() -> simpleTypeName(ownerBinary) + '.' + call.methodName());
                    addAspect(aspectsByNode, methodId.value(), new AspectRecord("CONFIG", detail, callLoc));
                    if (key.isPresent()) {
                        ExternalId configId = new ExternalId("config", key.orElseThrow());
                        registerExternalNode(configId, "config", key.orElseThrow(), addedNodes);
                        emitAccessEdge(EdgeKind.READS_CONFIG, methodId, configId, call, addedEdges);
                    }
                } else if (isAsyncCall(call.owner(), call.methodName())) {
                    addAspect(aspectsByNode, methodId.value(), new AspectRecord("ASYNC",
                            simpleTypeName(ownerBinary) + '.' + call.methodName(), callLoc));
                }
            }
        }
    }

    private static List<String> httpTriggers(Node methodNode, Node ownerNode, Set<String> methodAnnotations) {
        List<String> basePaths = ownerNode == null ? List.of("") : mappingPaths(ownerNode,
                Set.of("org.springframework.web.bind.annotation.RequestMapping", "RequestMapping",
                        "jakarta.ws.rs.Path", "javax.ws.rs.Path", "Path"));
        if (basePaths.isEmpty()) {
            basePaths = List.of("");
        }
        Set<String> triggers = new LinkedHashSet<>();
        for (String annotation : methodAnnotations) {
            String shortcutVerb = HTTP_SHORTCUT_ANNOTATIONS.get(annotation);
            if (shortcutVerb != null) {
                List<String> methodPaths = mappingPaths(methodNode, Set.of(annotation,
                        "jakarta.ws.rs.Path", "javax.ws.rs.Path", "Path"));
                if (methodPaths.isEmpty()) {
                    methodPaths = List.of("");
                }
                for (String base : basePaths) {
                    for (String path : methodPaths) {
                        triggers.add(shortcutVerb + ' ' + joinHttpPaths(base, path));
                    }
                }
            }
        }
        if (hasAny(methodAnnotations, REQUEST_MAPPING_ANNOTATIONS)) {
            List<String> verbs = annotationStrings(methodNode, REQUEST_MAPPING_ANNOTATIONS, "method");
            if (verbs.isEmpty()) {
                verbs = List.of("ANY");
            }
            List<String> methodPaths = mappingPaths(methodNode, REQUEST_MAPPING_ANNOTATIONS);
            if (methodPaths.isEmpty()) {
                methodPaths = List.of("");
            }
            for (String verb : verbs) {
                for (String base : basePaths) {
                    for (String path : methodPaths) {
                        triggers.add(verb.toUpperCase(Locale.ROOT) + ' ' + joinHttpPaths(base, path));
                    }
                }
            }
        }
        return triggers.stream().sorted().toList();
    }

    private static List<String> mappingPaths(Node node, Set<String> annotationNames) {
        List<String> paths = new ArrayList<>();
        paths.addAll(annotationStrings(node, annotationNames, "value", "path"));
        return paths.stream().distinct().toList();
    }

    private static String joinHttpPaths(String base, String methodPath) {
        String left = base == null ? "" : base.strip();
        String right = methodPath == null ? "" : methodPath.strip();
        if (left.isEmpty() && right.isEmpty()) {
            return "/";
        }
        String combined;
        if (left.isEmpty()) {
            combined = right;
        } else if (right.isEmpty()) {
            combined = left;
        } else if (left.endsWith("/") && right.startsWith("/")) {
            combined = left + right.substring(1);
        } else if (!left.endsWith("/") && !right.startsWith("/")) {
            combined = left + '/' + right;
        } else {
            combined = left + right;
        }
        return combined.startsWith("/") ? combined : '/' + combined;
    }

    private static boolean isMainMethod(Node node, MethodId methodId) {
        if (!"main".equals(methodId.name()) || !"([Ljava/lang/String;)V".equals(methodId.descriptor())) {
            return false;
        }
        JsonValue access = node.attrs().get("access");
        if (access instanceof NumberValue number) {
            int flags = number.value().intValue();
            return (flags & (ACC_PUBLIC | ACC_STATIC)) == (ACC_PUBLIC | ACC_STATIC);
        }
        return true;
    }

    private static String scheduledTrigger(Node node, MethodId methodId) {
        Optional<String> cron = firstAnnotationString(node, SCHEDULED_ANNOTATIONS, "cron")
                .filter(value -> !value.isBlank());
        if (cron.isPresent()) {
            return "cron=" + cron.orElseThrow();
        }
        Optional<String> fixedRate = firstAnnotationScalar(node, SCHEDULED_ANNOTATIONS,
                "fixedRate", "fixedRateString");
        if (fixedRate.isPresent()) {
            return "fixedRate=" + fixedRate.orElseThrow();
        }
        Optional<String> fixedDelay = firstAnnotationScalar(node, SCHEDULED_ANNOTATIONS,
                "fixedDelay", "fixedDelayString");
        if (fixedDelay.isPresent()) {
            return "fixedDelay=" + fixedDelay.orElseThrow();
        }
        return simpleTypeName(methodId.binaryOwner()) + '#' + methodId.name();
    }

    private static List<String> listenerTriggers(Node node, MethodId methodId, Set<String> annotations) {
        Set<String> triggers = new LinkedHashSet<>();
        for (String annotation : annotations) {
            if (!LISTENER_ANNOTATIONS.contains(annotation)) {
                continue;
            }
            String simple = simpleTypeName(annotation);
            String prefix = switch (simple) {
                case "KafkaListener" -> "kafka:";
                case "JmsListener" -> "jms:";
                case "RabbitListener" -> "rabbit:";
                case "SqsListener" -> "sqs:";
                case "EventListener" -> "event:";
                default -> "listener:";
            };
            List<String> destinations = annotationStrings(node, Set.of(annotation),
                    "topics", "destination", "queues", "value", "classes");
            if (destinations.isEmpty()) {
                triggers.add(prefix + simpleTypeName(methodId.binaryOwner()) + '#' + methodId.name());
            } else {
                destinations.stream().filter(value -> !value.isBlank())
                        .forEach(destination -> triggers.add(prefix + destination));
            }
        }
        return triggers.stream().sorted().toList();
    }

    private static List<Evidence> methodEntryEvidence(Node node, MethodId methodId, String trigger) {
        Optional<String> classFile = stringAttr(node, "classFile");
        if (classFile.isPresent()) {
            return List.of(new Evidence.Bytecode(classFile.orElseThrow(), 0, "entry",
                    methodId.binaryOwner().replace('.', '/'), methodId.name(), methodId.descriptor()));
        }
        return node.location()
                .map(loc -> (Evidence) new Evidence.Ast(loc.file(), loc.line(), trigger))
                .map(List::of)
                .orElse(List.of());
    }

    private static void emitConfigEdge(Node node, String key, Map<String, Node> addedNodes,
                                       Map<EdgeId, Edge> addedEdges) {
        ExternalId configId = new ExternalId("config", key);
        registerExternalNode(configId, "config", key, addedNodes);
        Optional<String> classFile = stringAttr(node, "classFile");
        Evidence evidence;
        double confidence;
        if (classFile.isPresent()) {
            String owner = node.owner().map(TypeId::binaryName)
                    .orElseGet(() -> node.id() instanceof TypeId type ? type.binaryName() : node.name());
            evidence = new Evidence.Bytecode(classFile.orElseThrow(), 0, "annotation",
                    owner.replace('.', '/'), node.name(), "()V");
            confidence = R02CallMatch.BYTECODE_EXACT_WEIGHT;
        } else if (node.location().isPresent()) {
            SourceLocation loc = node.location().orElseThrow();
            evidence = new Evidence.Ast(loc.file(), loc.line(), key);
            confidence = R02CallMatch.AST_RECEIVER_RESOLVED_WEIGHT;
        } else {
            return;
        }
        EdgeId edgeId = EdgeIds.canonical(EdgeKind.READS_CONFIG, node.id(), Optional.of(configId), Optional.empty());
        addedEdges.putIfAbsent(edgeId, new Edge.Resolved(edgeId, EdgeKind.READS_CONFIG, node.id(), configId,
                Optional.empty(), Set.of(evidence.layer()), confidence, List.of(ID), List.of(evidence),
                DispatchKind.STATIC, List.of(), EdgeStatus.PREDICTED));
    }

    private static void registerExternalNode(ExternalId id, String externalKind, String target,
                                             Map<String, Node> addedNodes) {
        Map<String, JsonValue> attrs = new LinkedHashMap<>();
        attrs.put("annotations", new ArrayValue(List.of()));
        attrs.put("externalKind", new StringValue(externalKind));
        attrs.put("generated", new BooleanValue(false));
        attrs.put("joinRules", stringArray(Set.of(ID)));
        attrs.put("provenance", stringArray(Set.of(LayerId.BYTECODE.name())));
        attrs.put("role", new StringValue("EXTERNAL"));
        addedNodes.putIfAbsent(id.value(), new Node(id, NodeKind.EXTERNAL, target, Optional.empty(), attrs,
                Optional.empty()));
    }

    private static void emitAccessEdge(EdgeKind kind, MethodId from, ExternalId to, BytecodeCallFact call,
                                       Map<EdgeId, Edge> addedEdges) {
        SiteId site = call.site();
        EdgeId edgeId = EdgeIds.canonical(kind, from, Optional.of(to), Optional.of(site));
        addedEdges.putIfAbsent(edgeId, new Edge.Resolved(edgeId, kind, from, to, Optional.of(site),
                Set.of(LayerId.BYTECODE), R02CallMatch.BYTECODE_EXACT_WEIGHT, List.of(ID), List.of(call.evidence()),
                DispatchKind.STATIC, List.of(), EdgeStatus.PREDICTED));
    }

    private static String transactionDetail(Node node) {
        Optional<ObjectValue> attrs = annotationObject(node, TRANSACTION_ANNOTATIONS);
        if (attrs.isEmpty()) {
            return "@Transactional";
        }
        List<String> parts = new ArrayList<>();
        if (attrs.orElseThrow().values().get("readOnly") instanceof BooleanValue readOnly && readOnly.value()) {
            parts.add("readOnly=true");
        }
        if (attrs.orElseThrow().values().get("propagation") instanceof StringValue prop && !prop.value().isBlank()) {
            parts.add("propagation=" + prop.value());
        }
        return parts.isEmpty() ? "@Transactional" : "@Transactional(" + String.join(", ", parts) + ')';
    }

    private static String securityDetail(Node node, String annotationName) {
        String simple = '@' + simpleTypeName(annotationName);
        return firstAnnotationString(node, Set.of(annotationName), "value")
                .filter(value -> !value.isBlank())
                .map(expr -> simple + '(' + expr + ')')
                .orElse(simple);
    }

    private static Optional<String> extractSqlTable(String sql) {
        Matcher matcher = SQL_TABLE_PATTERN.matcher(sql);
        if (!matcher.find()) {
            return Optional.empty();
        }
        String table = matcher.group(1).strip().toLowerCase(Locale.ROOT);
        return table.isEmpty() ? Optional.empty() : Optional.of(table);
    }

    private static String extractConfigKey(String raw) {
        Matcher matcher = PLACEHOLDER_PATTERN.matcher(raw);
        if (matcher.find()) {
            return matcher.group(1).strip();
        }
        return raw.strip();
    }

    private static String normalizeExternalTarget(String kind, String literal) {
        String trimmed = literal.strip();
        if ("http".equals(kind) && (trimmed.startsWith("http://") || trimmed.startsWith("https://"))) {
            try {
                URI uri = URI.create(trimmed);
                if (uri.getHost() != null && !uri.getHost().isBlank()) {
                    return uri.getPort() > 0 ? uri.getHost() + ':' + uri.getPort() : uri.getHost();
                }
            } catch (IllegalArgumentException ignored) {
                // Keep literal fallback if URI contains template placeholders such as {id}.
            }
        }
        return trimmed;
    }

    private static Optional<SourceLocation> callLocation(Node methodNode, BytecodeCallFact call) {
        if (call.sourceLine().isEmpty()) {
            return methodNode.location();
        }
        int line = call.sourceLine().orElseThrow();
        String file = methodNode.location().map(SourceLocation::file)
                .or(() -> call.sourceFile())
                .orElse(call.evidence().classFile());
        return Optional.of(new SourceLocation(file, line, line));
    }

    private static boolean isDbFrameworkOwner(String owner) {
        return owner.startsWith("org/springframework/jdbc/core/")
                || owner.startsWith("jakarta/persistence/EntityManager")
                || owner.startsWith("javax/persistence/EntityManager")
                || owner.startsWith("java/sql/Connection")
                || owner.startsWith("java/sql/PreparedStatement")
                || owner.startsWith("java/sql/Statement")
                || owner.startsWith("org/apache/ibatis/session/SqlSession");
    }

    private static boolean isDbFrameworkDescriptor(String descriptor) {
        return descriptor.contains("org/springframework/jdbc/core/")
                || descriptor.contains("EntityManager;")
                || descriptor.contains("javax/sql/DataSource;")
                || descriptor.contains("org/apache/ibatis/session/SqlSession;");
    }

    private static boolean isExternalCallOwner(String owner) {
        return owner.startsWith("org/springframework/web/client/")
                || owner.startsWith("org/springframework/web/reactive/function/client/")
                || owner.startsWith("java/net/http/HttpClient")
                || owner.startsWith("java/net/http/HttpRequest")
                || owner.equals("java/net/HttpURLConnection")
                || isMessagingOwner(owner);
    }

    private static boolean isMessagingOwner(String owner) {
        return owner.startsWith("org/springframework/kafka/core/KafkaTemplate")
                || owner.startsWith("org/springframework/jms/core/JmsTemplate")
                || owner.startsWith("org/springframework/amqp/rabbit/core/RabbitTemplate");
    }

    private static boolean isConfigCall(String owner, String methodName) {
        if (owner.startsWith("org/springframework/core/env/")) {
            return methodName.contains("Property");
        }
        return "java/lang/System".equals(owner)
                && ("getProperty".equals(methodName) || "getenv".equals(methodName));
    }

    private static boolean isAsyncCall(String owner, String methodName) {
        return ("java/util/concurrent/CompletableFuture".equals(owner)
                && ("supplyAsync".equals(methodName) || "runAsync".equals(methodName)))
                || ("java/util/concurrent/ExecutorService".equals(owner) && "submit".equals(methodName));
    }

    private static boolean isExternalFrameworkType(String binaryName) {
        String internal = binaryName.replace('.', '/');
        return isDbFrameworkOwner(internal) || isExternalCallOwner(internal)
                || "javax.sql.DataSource".equals(binaryName);
    }

    private static boolean isConfigFrameworkType(String binaryName) {
        return binaryName.startsWith("org.springframework.core.env.");
    }

    private static boolean isSpringDataRepository(String binaryName, Map<String, Set<String>> hierarchy) {
        for (String target : SPRING_DATA_REPOSITORIES) {
            if (isSubtype(binaryName, target, hierarchy)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isSubtype(String candidate, String target, Map<String, Set<String>> parents) {
        if (candidate.equals(target)) {
            return true;
        }
        Set<String> visited = new HashSet<>();
        List<String> pending = new ArrayList<>();
        pending.add(candidate);
        while (!pending.isEmpty()) {
            String current = pending.remove(pending.size() - 1);
            if (!visited.add(current)) {
                continue;
            }
            for (String parent : parents.getOrDefault(current, Set.of())) {
                if (parent.equals(target)) {
                    return true;
                }
                pending.add(parent);
            }
        }
        return false;
    }

    private static void addAspect(Map<String, List<AspectRecord>> aspectsByNode, String nodeId, AspectRecord aspect) {
        aspectsByNode.computeIfAbsent(nodeId, ignored -> new ArrayList<>()).add(aspect);
    }

    private static ArrayValue aspectsToJson(List<AspectRecord> aspects) {
        List<JsonValue> values = aspects.stream()
                .distinct()
                .sorted(Comparator.comparing(AspectRecord::kind)
                        .thenComparing(AspectRecord::detail)
                        .thenComparing(aspect -> aspect.location().map(SourceLocation::file).orElse(""))
                        .thenComparingInt(aspect -> aspect.location().map(SourceLocation::line).orElse(0)))
                .map(aspect -> {
                    Map<String, JsonValue> object = new LinkedHashMap<>();
                    object.put("detail", new StringValue(aspect.detail()));
                    object.put("kind", new StringValue(aspect.kind()));
                    aspect.location().ifPresent(loc -> object.put("loc", new ObjectValue(Map.of(
                            "file", new StringValue(loc.file()),
                            "line", new NumberValue(BigDecimal.valueOf(loc.line()))))));
                    return (JsonValue) new ObjectValue(object);
                })
                .toList();
        return new ArrayValue(values);
    }

    private static Optional<ObjectValue> annotationObject(Node node, Set<String> annotationNames) {
        if (!(node.attrs().get("annotationValues") instanceof ObjectValue all)) {
            return Optional.empty();
        }
        for (String name : annotationNames) {
            if (all.values().get(name) instanceof ObjectValue object) {
                return Optional.of(object);
            }
        }
        return Optional.empty();
    }

    private static Optional<String> firstAnnotationString(Node node, Set<String> annotationNames, String... keys) {
        return annotationStrings(node, annotationNames, keys).stream().findFirst();
    }

    private static Optional<String> firstAnnotationScalar(Node node, Set<String> annotationNames, String... keys) {
        Optional<ObjectValue> object = annotationObject(node, annotationNames);
        if (object.isEmpty()) {
            return Optional.empty();
        }
        for (String key : keys) {
            JsonValue value = object.orElseThrow().values().get(key);
            if (value instanceof StringValue string && !string.value().isBlank()) {
                return Optional.of(string.value());
            }
            if (value instanceof NumberValue number) {
                return Optional.of(number.value().toPlainString());
            }
        }
        return Optional.empty();
    }

    private static List<String> annotationStrings(Node node, Set<String> annotationNames, String... keys) {
        if (!(node.attrs().get("annotationValues") instanceof ObjectValue all)) {
            return List.of();
        }
        List<String> results = new ArrayList<>();
        for (String annotation : annotationNames) {
            if (!(all.values().get(annotation) instanceof ObjectValue attrs)) {
                continue;
            }
            for (String key : keys) {
                JsonValue value = attrs.values().get(key);
                if (value instanceof StringValue string) {
                    results.add(string.value());
                } else if (value instanceof ArrayValue array) {
                    array.values().stream().filter(StringValue.class::isInstance).map(StringValue.class::cast)
                            .map(StringValue::value).forEach(results::add);
                }
            }
        }
        return results;
    }

    private static boolean hasAny(Set<String> present, Set<String> candidates) {
        for (String candidate : candidates) {
            if (present.contains(candidate)) {
                return true;
            }
        }
        return false;
    }

    private static Optional<String> firstMatching(Set<String> present, Set<String> candidates) {
        return present.stream().filter(candidates::contains).sorted().findFirst();
    }

    private static Optional<String> stringAttr(Node node, String key) {
        return node.attrs().get(key) instanceof StringValue value ? Optional.of(value.value()) : Optional.empty();
    }

    private static boolean boolAttr(Node node, String key) {
        return node.attrs().get(key) instanceof BooleanValue value && value.value();
    }

    private static int intAttr(Node node, String key) {
        return node.attrs().get(key) instanceof NumberValue value ? value.value().intValue() : 0;
    }

    private static List<String> strings(JsonValue value) {
        if (!(value instanceof ArrayValue array)) {
            return List.of();
        }
        return array.values().stream().filter(StringValue.class::isInstance).map(StringValue.class::cast)
                .map(StringValue::value).toList();
    }

    private static ArrayValue stringArray(Set<String> values) {
        return new ArrayValue(values.stream().sorted().map(value -> (JsonValue) new StringValue(value)).toList());
    }

    private static String simpleTypeName(String binaryName) {
        int separator = Math.max(binaryName.lastIndexOf('.'), binaryName.lastIndexOf('$'));
        return separator >= 0 ? binaryName.substring(separator + 1) : binaryName;
    }

    private record AspectRecord(String kind, String detail, Optional<SourceLocation> location) {
    }
}
