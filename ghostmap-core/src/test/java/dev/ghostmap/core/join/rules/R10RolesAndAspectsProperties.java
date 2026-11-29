package dev.ghostmap.core.join.rules;

import dev.ghostmap.core.join.JoinPolicy;
import dev.ghostmap.core.join.JoinedGraph;
import dev.ghostmap.core.layer.EdgeFact;
import dev.ghostmap.core.layer.FactNode;
import dev.ghostmap.core.layer.LayerFacts;
import dev.ghostmap.core.layer.bytecode.BytecodeCallFact;
import dev.ghostmap.core.layer.bytecode.BytecodeDynamicKind;
import dev.ghostmap.core.layer.bytecode.JvmInvocationKind;
import dev.ghostmap.model.CanonicalId.EntryId;
import dev.ghostmap.model.CanonicalId.ExternalId;
import dev.ghostmap.model.CanonicalId.MethodId;
import dev.ghostmap.model.CanonicalId.SiteId;
import dev.ghostmap.model.CanonicalId.TypeId;
import dev.ghostmap.model.DispatchKind;
import dev.ghostmap.model.EdgeKind;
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
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.GenerationMode;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class R10RolesAndAspectsProperties {
    @Property(tries = 150, generation = GenerationMode.RANDOMIZED)
    void rolesEntriesAndAspectsAreOrderIndependentAndDeterministic(
            @ForAll("segments") String baseSegment,
            @ForAll("segments") String pathSegment,
            @ForAll("segments") String tableName,
            @ForAll @IntRange(min = 1, max = 12) int branchCount,
            @ForAll long seed) {
        TypeId controllerType = new TypeId("sample.OwnerController" + Math.floorMod((int) seed, 50));
        MethodId handler = new MethodId(controllerType.binaryName(), "show", "(I)Ljava/lang/String;");
        TypeId daoType = new TypeId("sample.OwnerDao" + Math.floorMod((int) seed, 50));
        MethodId query = new MethodId(daoType.binaryName(), "find", "(I)V");

        FactNode controllerNode = new FactNode(JoinTestSupport.canonical(controllerType), NodeKind.TYPE,
                controllerType.binaryName(), Optional.empty(), Map.of(
                "annotations", new ArrayValue(List.of(
                        new StringValue("org.springframework.stereotype.Controller"),
                        new StringValue("org.springframework.web.bind.annotation.RequestMapping"))),
                "annotationValues", new ObjectValue(Map.of(
                        "org.springframework.web.bind.annotation.RequestMapping", new ObjectValue(Map.of(
                                "value", new ArrayValue(List.of(new StringValue('/' + baseSegment))))))),
                "classFile", new StringValue("Controller.class"),
                "generated", new BooleanValue(false)), Optional.empty());

        FactNode handlerNode = new FactNode(JoinTestSupport.canonical(handler), NodeKind.METHOD,
                "show", Optional.of(controllerType), Map.of(
                "annotations", new ArrayValue(List.of(
                        new StringValue("org.springframework.web.bind.annotation.GetMapping"),
                        new StringValue("org.springframework.transaction.annotation.Transactional"))),
                "annotationValues", new ObjectValue(Map.of(
                        "org.springframework.web.bind.annotation.GetMapping", new ObjectValue(Map.of(
                                "value", new ArrayValue(List.of(new StringValue('/' + pathSegment))))))),
                "branchCount", new NumberValue(BigDecimal.valueOf(branchCount)),
                "classFile", new StringValue("Controller.class"),
                "generated", new BooleanValue(false)),
                Optional.of(new SourceLocation("Controller.java", 10, 20)));

        FactNode daoNode = new FactNode(JoinTestSupport.canonical(daoType), NodeKind.TYPE,
                daoType.binaryName(), Optional.empty(), Map.of(
                "annotations", new ArrayValue(List.of(new StringValue("org.springframework.stereotype.Repository"))),
                "classFile", new StringValue("Dao.class"),
                "generated", new BooleanValue(false)), Optional.empty());

        FactNode queryNode = new FactNode(JoinTestSupport.canonical(query), NodeKind.METHOD,
                "find", Optional.of(daoType), Map.of(
                "annotations", new ArrayValue(List.of()),
                "classFile", new StringValue("Dao.class"),
                "generated", new BooleanValue(false)),
                Optional.of(new SourceLocation("Dao.java", 15, 25)));

        MethodId jdbcQuery = new MethodId("org.springframework.jdbc.core.JdbcTemplate", "query",
                "(Ljava/lang/String;)Ljava/util/List;");
        BytecodeCallFact dbCall = new BytecodeCallFact(JoinTestSupport.canonical(query),
                Optional.of(JoinTestSupport.canonical(jdbcQuery)), new SiteId(query, 9),
                JvmInvocationKind.INVOKEVIRTUAL, "org/springframework/jdbc/core/JdbcTemplate", "query",
                "(Ljava/lang/String;)Ljava/util/List;",
                new Evidence.Bytecode("Dao.class", 9, "invokevirtual",
                        "org/springframework/jdbc/core/JdbcTemplate", "query",
                        "(Ljava/lang/String;)Ljava/util/List;"),
                OptionalInt.of(18), Optional.of("Dao.java"), BytecodeDynamicKind.NONE, DispatchKind.VIRTUAL,
                Optional.empty(), Optional.of("select * from " + tableName + " where id = ?"));

        List<FactNode> nodes = List.of(controllerNode, handlerNode, daoNode, queryNode);
        List<EdgeFact> edges = List.of(dbCall);

        LayerFacts forward = JoinTestSupport.facts(LayerId.BYTECODE, nodes, edges);
        LayerFacts shuffled = JoinTestSupport.facts(LayerId.BYTECODE,
                JoinTestSupport.shuffled(nodes, seed), JoinTestSupport.shuffled(edges, ~seed));

        JoinedGraph first = new JoinPolicy().join(forward);
        JoinedGraph second = new JoinPolicy().join(shuffled);

        assertEquals(first, second);
        String expectedRoute = "GET /" + baseSegment + '/' + pathSegment;
        EntryId expectedEntry = new EntryId("http", expectedRoute);
        ExternalId expectedTable = new ExternalId("jdbc", tableName);

        Node entryNode = first.nodes().stream().filter(node -> node.id().equals(expectedEntry)).findFirst()
                .orElseThrow();
        assertEquals("ENTRY", ((StringValue) entryNode.attrs().get("role")).value());
        assertEquals("HTTP", ((StringValue) entryNode.attrs().get("entryKind")).value());
        assertEquals(expectedRoute, ((StringValue) entryNode.attrs().get("trigger")).value());

        assertTrue(first.modelEdges().stream().anyMatch(edge -> edge.kind() == EdgeKind.CALLS
                && edge.from().equals(expectedEntry) && edge.target().filter(handler::equals).isPresent()
                && edge.rules().contains(R10RolesAndAspects.ID)));
        assertTrue(first.nodes().stream().anyMatch(node -> node.id().equals(expectedTable)
                && "EXTERNAL".equals(((StringValue) node.attrs().get("role")).value())));
        assertTrue(first.modelEdges().stream().anyMatch(edge -> edge.kind() == EdgeKind.ACCESSES
                && edge.from().equals(query) && edge.target().filter(expectedTable::equals).isPresent()));

        Node updatedHandler = first.nodes().stream().filter(node -> node.id().equals(handler)).findFirst()
                .orElseThrow();
        assertEquals("CONTROLLER", ((StringValue) updatedHandler.attrs().get("role")).value());
        List<String> handlerAspectKinds = aspectKinds(updatedHandler);
        assertTrue(handlerAspectKinds.contains("TRANSACTION"));
        assertTrue(handlerAspectKinds.contains("BRANCH"));
    }

    @Provide
    Arbitrary<String> segments() {
        return Arbitraries.strings().withCharRange('a', 'z').ofMinLength(2).ofMaxLength(10);
    }

    private static List<String> aspectKinds(Node node) {
        JsonValue raw = node.attrs().get("aspects");
        if (!(raw instanceof ArrayValue array)) {
            return List.of();
        }
        return array.values().stream()
                .filter(ObjectValue.class::isInstance).map(ObjectValue.class::cast)
                .map(object -> ((StringValue) object.values().get("kind")).value())
                .toList();
    }
}
