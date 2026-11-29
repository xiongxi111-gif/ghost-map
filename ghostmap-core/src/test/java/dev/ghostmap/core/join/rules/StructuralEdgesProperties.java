package dev.ghostmap.core.join.rules;

import dev.ghostmap.core.join.JoinPolicy;
import dev.ghostmap.core.join.JoinedGraph;
import dev.ghostmap.core.layer.EdgeFact;
import dev.ghostmap.core.layer.FactNode;
import dev.ghostmap.core.layer.LayerFacts;
import dev.ghostmap.core.layer.bytecode.BytecodeHierarchyFact;
import dev.ghostmap.core.layer.bytecode.JvmInvocationKind;
import dev.ghostmap.core.layer.wiring.InjectionKind;
import dev.ghostmap.core.layer.wiring.UnresolvedWiringFact;
import dev.ghostmap.core.layer.wiring.WiringInjectionPoint;
import dev.ghostmap.model.CanonicalId.BeanId;
import dev.ghostmap.model.CanonicalId.MethodId;
import dev.ghostmap.model.CanonicalId.TypeId;
import dev.ghostmap.model.Confidence;
import dev.ghostmap.model.Edge;
import dev.ghostmap.model.EdgeKind;
import dev.ghostmap.model.EdgeStatus;
import dev.ghostmap.model.LayerId;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.GenerationMode;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StructuralEdgesProperties {
    @Property(tries = 200, generation = GenerationMode.RANDOMIZED)
    void structuralHierarchyAndWiringEdgesAreOrderIndependentAndDeterministic(
            @ForAll("beanNames") String ownerBeanName,
            @ForAll("beanNames") String depBeanName,
            @ForAll @IntRange(min = 1, max = 5) int implCount,
            @ForAll @IntRange(min = 1, max = 300) int line,
            @ForAll long seed) {
        String depName = ownerBeanName.equals(depBeanName) ? depBeanName + "Dep" : depBeanName;
        TypeId baseType = new TypeId("sample.Base" + Math.floorMod((int) seed, 40));
        TypeId contractType = new TypeId("sample.Contract" + Math.floorMod((int) (seed >>> 8), 40));
        TypeId ownerType = new TypeId("sample.Owner" + Math.floorMod((int) (seed >>> 16), 40));
        BeanId ownerBean = new BeanId("context.xml", ownerBeanName);
        BeanId depBean = new BeanId("annotations", depName);

        List<FactNode> bytecodeNodes = new ArrayList<>();
        List<EdgeFact> bytecodeEdges = new ArrayList<>();
        bytecodeNodes.add(JoinTestSupport.typeNode(LayerId.BYTECODE, baseType, false));
        bytecodeNodes.add(JoinTestSupport.typeNode(LayerId.BYTECODE, contractType, true));
        bytecodeNodes.add(JoinTestSupport.typeNode(LayerId.BYTECODE, ownerType, false));
        bytecodeEdges.add(new BytecodeHierarchyFact(EdgeKind.EXTENDS, JoinTestSupport.canonical(ownerType),
                JoinTestSupport.canonical(baseType), "Owner.class"));

        List<TypeId> implTypes = new ArrayList<>();
        for (int index = 0; index < implCount; index++) {
            TypeId impl = new TypeId("sample.Impl" + index + "_" + Math.floorMod((int) seed, 40));
            implTypes.add(impl);
            bytecodeNodes.add(JoinTestSupport.typeNode(LayerId.BYTECODE, impl, false));
            bytecodeEdges.add(JoinTestSupport.implementsEdge(impl, contractType));
        }
        TypeId depType = implTypes.get(0);

        List<EdgeFact> wiringEdges = new ArrayList<>();
        wiringEdges.add(JoinTestSupport.wiringBind(ownerBean, ownerType));
        wiringEdges.add(JoinTestSupport.wiringBind(depBean, depType));
        wiringEdges.add(JoinTestSupport.wiringInjection(ownerBean, depBean, "dep"));
        wiringEdges.add(new UnresolvedWiringFact(JoinTestSupport.canonical(ownerBean),
                new WiringInjectionPoint(InjectionKind.PROPERTY, Optional.of("missing"), OptionalInt.empty()),
                "t:sample.Missing", Optional.of("missingBean"), List.of(depBean), "Owner.class", line));

        LayerFacts bytesA = JoinTestSupport.facts(LayerId.BYTECODE, bytecodeNodes, bytecodeEdges);
        LayerFacts wiringA = JoinTestSupport.facts(LayerId.WIRING, List.of(), wiringEdges);

        LayerFacts bytesB = JoinTestSupport.facts(LayerId.BYTECODE,
                JoinTestSupport.shuffled(bytecodeNodes, seed),
                JoinTestSupport.shuffled(bytecodeEdges, ~seed));
        LayerFacts wiringB = JoinTestSupport.facts(LayerId.WIRING, List.of(),
                JoinTestSupport.shuffled(wiringEdges, seed ^ 0x55aaL));

        JoinedGraph first = new JoinPolicy().join(bytesA, wiringA);
        JoinedGraph reversed = new JoinPolicy().join(wiringB, bytesB);

        assertEquals(first, reversed);
        assertTrue(first.modelEdges().stream().anyMatch(edge -> edge.kind() == EdgeKind.EXTENDS
                && edge.from().equals(ownerType) && edge.target().filter(baseType::equals).isPresent()));
        assertEquals(implCount, first.modelEdges().stream().filter(edge -> edge.kind() == EdgeKind.IMPLEMENTS).count());
        assertEquals(2, first.modelEdges().stream().filter(edge -> edge.kind() == EdgeKind.BINDS).count());
        assertEquals(1, first.modelEdges().stream().filter(edge -> edge.kind() == EdgeKind.INJECTS
                && edge.from().equals(ownerBean) && edge.target().filter(depBean::equals).isPresent()).count());
        assertEquals(1, first.modelEdges().stream().filter(edge -> edge instanceof Edge.Unresolved
                && edge.provenance().equals(Set.of(LayerId.WIRING))).count());
        assertTrue(first.structuralEdges().stream().allMatch(edge -> edge.confidence() >= 0.0
                && edge.confidence() < 1.0));
    }

    @Property(tries = 150, generation = GenerationMode.RANDOMIZED)
    void duplicateStructuralFactsAreIdempotent(
            @ForAll("beanNames") String beanName,
            @ForAll @IntRange(min = 1, max = 200) int line,
            @ForAll long seed) {
        TypeId contract = new TypeId("sample.Contract" + Math.floorMod((int) seed, 40));
        TypeId impl = new TypeId("sample.Impl" + Math.floorMod((int) seed, 40));
        BeanId owner = new BeanId("context.xml", beanName);
        BeanId target = new BeanId("annotations", beanName + "Target");

        EdgeFact hierarchy = JoinTestSupport.implementsEdge(impl, contract);
        EdgeFact bindOwner = JoinTestSupport.wiringBind(owner, impl);
        EdgeFact bindTarget = JoinTestSupport.wiringBind(target, contract);
        EdgeFact inject = JoinTestSupport.wiringInjection(owner, target, "contract");
        EdgeFact unresolved = new UnresolvedWiringFact(JoinTestSupport.canonical(owner),
                new WiringInjectionPoint(InjectionKind.CONSTRUCTOR_ARGUMENT, Optional.empty(), OptionalInt.of(0)),
                "t:sample.Unknown", Optional.empty(), List.of(), "context.xml", line);

        JoinedGraph single = new JoinPolicy().join(
                JoinTestSupport.facts(LayerId.BYTECODE, List.of(), List.of(hierarchy)),
                JoinTestSupport.facts(LayerId.WIRING, List.of(), List.of(bindOwner, bindTarget, inject, unresolved)));
        JoinedGraph duplicated = new JoinPolicy().join(
                JoinTestSupport.facts(LayerId.BYTECODE, List.of(), List.of(hierarchy, hierarchy)),
                JoinTestSupport.facts(LayerId.WIRING, List.of(),
                        List.of(bindOwner, bindOwner, bindTarget, inject, inject, unresolved, unresolved)));

        assertEquals(single.structuralEdges(), duplicated.structuralEdges());
        assertEquals(single.modelEdges(), duplicated.modelEdges());
    }

    @Property(tries = 150, generation = GenerationMode.RANDOMIZED)
    void r05TypeFallbackNarrowsUnnamedConstructorInjectionDeterministically(
            @ForAll @IntRange(min = 2, max = 6) int implCount,
            @ForAll @IntRange(min = 0, max = 50) int selectedIndex,
            @ForAll long seed) {
        TypeId contract = new TypeId("sample.Contract" + Math.floorMod((int) seed, 40));
        MethodId contractMethod = new MethodId(contract.binaryName(), "work", "()V");
        TypeId callerType = new TypeId("sample.Caller" + Math.floorMod((int) (seed >>> 8), 40));
        MethodId caller = new MethodId(callerType.binaryName(), "run", "()V");
        BeanId callerBean = new BeanId("context.xml", "caller");

        List<FactNode> nodes = new ArrayList<>();
        nodes.add(JoinTestSupport.typeNode(LayerId.BYTECODE, contract, true));
        nodes.add(JoinTestSupport.methodNode(LayerId.BYTECODE, contractMethod, 1, 1, true, false));
        nodes.add(JoinTestSupport.typeNode(LayerId.BYTECODE, callerType, false));
        nodes.add(JoinTestSupport.methodNode(LayerId.BYTECODE, caller, 5, 10, false, false));

        List<EdgeFact> bytecodeEdges = new ArrayList<>();
        bytecodeEdges.add(JoinTestSupport.bytecodeCall(caller, contractMethod, 4, OptionalInt.of(7),
                JvmInvocationKind.INVOKEINTERFACE));
        List<TypeId> impls = new ArrayList<>();
        for (int index = 0; index < implCount; index++) {
            TypeId impl = new TypeId("sample.Impl" + index + "_" + Math.floorMod((int) seed, 40));
            impls.add(impl);
            nodes.add(JoinTestSupport.typeNode(LayerId.BYTECODE, impl, false));
            nodes.add(JoinTestSupport.methodNode(LayerId.BYTECODE,
                    new MethodId(impl.binaryName(), "work", "()V"), 20 + index, 20 + index, false, false));
            bytecodeEdges.add(JoinTestSupport.implementsEdge(impl, contract));
        }

        TypeId chosen = impls.get(Math.floorMod(selectedIndex, implCount));
        BeanId chosenBean = new BeanId("context.xml", "chosen");
        var unnamedCtorInjection = new dev.ghostmap.core.layer.wiring.WiringInjectionFact(
                JoinTestSupport.canonical(callerBean), JoinTestSupport.canonical(chosenBean),
                new WiringInjectionPoint(InjectionKind.CONSTRUCTOR_ARGUMENT, Optional.empty(), OptionalInt.of(0)),
                new dev.ghostmap.model.Evidence.Wiring("context.xml", 12, chosenBean), List.of());

        JoinedGraph graph = new JoinPolicy().join(
                JoinTestSupport.facts(LayerId.BYTECODE, JoinTestSupport.shuffled(nodes, seed),
                        JoinTestSupport.shuffled(bytecodeEdges, ~seed)),
                JoinTestSupport.facts(LayerId.WIRING, List.of(), List.of(
                        JoinTestSupport.wiringBind(callerBean, callerType),
                        JoinTestSupport.wiringBind(chosenBean, chosen),
                        unnamedCtorInjection)));

        assertEquals(1, graph.edges().size());
        var callEdge = graph.edges().getFirst();
        assertEquals(EdgeStatus.PREDICTED, callEdge.status());
        assertEquals("m:" + chosen.binaryName() + "#work()V", callEdge.target().orElseThrow().value());
        assertEquals(Confidence.noisyOr(0.85 / implCount, R05WiringNarrowing.WIRING_WEIGHT), callEdge.confidence());
        assertTrue(callEdge.rules().contains(R05WiringNarrowing.ID));
    }

    @Provide
    Arbitrary<String> beanNames() {
        return Arbitraries.strings().withCharRange('a', 'z').ofMinLength(2).ofMaxLength(10);
    }
}
