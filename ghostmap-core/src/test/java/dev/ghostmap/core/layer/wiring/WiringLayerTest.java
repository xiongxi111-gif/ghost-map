package dev.ghostmap.core.layer.wiring;

import dev.ghostmap.core.layer.DiagnosticCode;
import dev.ghostmap.core.layer.FactNode;
import dev.ghostmap.core.layer.LayerFacts;
import dev.ghostmap.core.layer.LayerInput;
import dev.ghostmap.model.JsonValue.ArrayValue;
import dev.ghostmap.model.JsonValue.BooleanValue;
import dev.ghostmap.model.JsonValue.StringValue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WiringLayerTest {
    @TempDir
    private Path temporaryDirectory;

    @Test
    void resolvesImportsAliasesInnerBeansInjectionPointsAndParentInheritance() throws Exception {
        Files.writeString(temporaryDirectory.resolve("imported.xml"), """
                <beans>
                  <bean id="repository" name="repositoryAlias" class="sample.Repository"/>
                  <bean id="collaborator" class="sample.Collaborator"/>
                  <bean id="handler" class="sample.Handler"/>
                </beans>
                """);
        Files.writeString(temporaryDirectory.resolve("main.xml"), """
                <beans>
                  <import resource="imported.xml"/>
                  <alias name="repository" alias="repoAlias"/>
                  <bean id="service" class="sample.Service" scope="prototype">
                    <property name="repository" ref="repoAlias"/>
                    <constructor-arg name="helper" index="0"><ref bean="collaborator"/></constructor-arg>
                    <property name="inner"><bean class="sample.Inner"/></property>
                  </bean>
                  <bean id="baseEcho" class="sample.Echo" scope="prototype" abstract="true">
                    <property name="prefix" value="echo:"/>
                    <property name="announcer" ref="handler"/>
                  </bean>
                  <bean id="childEcho" parent="baseEcho"/>
                </beans>
                """);

        LayerFacts facts = new WiringLayer().analyse(LayerInput.forResourceRoots(temporaryDirectory));

        assertTrue(facts.diagnostics().isEmpty(), () -> "unexpected diagnostics: " + facts.diagnostics());
        FactNode repository = bean(facts, "b:imported.xml#repository");
        assertTrue(repository.location().line() > 0);
        assertTrue(repository.location().file().equals("imported.xml"));
        assertTrue(strings(repository, "aliases").containsAll(List.of("repositoryAlias", "repoAlias")));
        FactNode child = bean(facts, "b:main.xml#childEcho");
        assertEquals("sample.Echo", string(child, "class"));
        assertEquals("prototype", string(child, "scope"));
        assertEquals(List.of("b:main.xml#baseEcho"), strings(child, "inheritanceChain"));
        assertTrue(strings(child, "references").contains("PROPERTY:announcer->handler"));
        assertTrue(strings(child, "properties").contains("PROPERTY:prefix=echo:"));

        FactNode inner = facts.nodes().stream().filter(node -> bool(node, "inner")).findFirst().orElseThrow();
        assertTrue(inner.id().value().startsWith("b:main.xml#service$inner$"));
        assertTrue(facts.edges().stream().filter(WiringInjectionFact.class::isInstance)
                .map(WiringInjectionFact.class::cast)
                .anyMatch(edge -> edge.from().value().equals("b:main.xml#service")
                        && edge.target().value().equals(inner.id().value())
                        && edge.point().kind() == InjectionKind.PROPERTY));
        assertTrue(injection(facts, "b:main.xml#service", "b:imported.xml#repository",
                InjectionKind.PROPERTY).point().name().filter("repository"::equals).isPresent());
        WiringInjectionFact constructor = injection(facts, "b:main.xml#service",
                "b:imported.xml#collaborator", InjectionKind.CONSTRUCTOR_ARGUMENT);
        assertEquals("helper", constructor.point().name().orElseThrow());
        assertEquals(0, constructor.point().index().orElseThrow());

        WiringInjectionFact inherited = injection(facts, "b:main.xml#childEcho",
                "b:imported.xml#handler", InjectionKind.PROPERTY);
        assertEquals(List.of("b:main.xml#baseEcho"), inherited.inheritanceChain().stream()
                .map(Object::toString).toList());
        WiringBindFact childBind = facts.edges().stream().filter(WiringBindFact.class::isInstance)
                .map(WiringBindFact.class::cast)
                .filter(edge -> edge.from().value().equals("b:main.xml#childEcho"))
                .findFirst().orElseThrow();
        assertEquals("t:sample.Echo", childBind.target().value());
        assertEquals(List.of("b:main.xml#baseEcho"), childBind.inheritanceChain().stream()
                .map(Object::toString).toList());
        assertFalse(facts.edges().stream().filter(WiringBindFact.class::isInstance)
                .anyMatch(edge -> edge.from().value().equals("b:main.xml#baseEcho")));
        assertTrue(facts.edges().stream().allMatch(edge -> edge instanceof WiringBindFact bind
                ? bind.evidence().line() > 0 : ((WiringInjectionFact) edge).evidence().line() > 0));
    }

    @Test
    void filtersSpringXmlProfilesWithoutDroppingProfiledBeansAsDuplicates() throws Exception {
        Path resources = Files.createDirectory(temporaryDirectory.resolve("profiles"));
        Files.writeString(resources.resolve("business-config.xml"), """
                <beans>
                  <bean id="clinicService" class="sample.ClinicServiceImpl">
                    <property name="ownerRepository" ref="ownerRepository"/>
                  </bean>
                  <beans profile="jdbc">
                    <bean id="ownerRepository" class="sample.JdbcOwnerRepository"/>
                    <beans profile="hsql">
                      <bean id="dataSource" class="sample.HsqlDataSource"/>
                    </beans>
                  </beans>
                  <beans profile="jpa">
                    <bean id="ownerRepository" class="sample.JpaOwnerRepository"/>
                  </beans>
                  <beans profile="!prod">
                    <bean id="devHelper" class="sample.DevHelper"/>
                  </beans>
                </beans>
                """);

        LayerFacts defaultFacts = new WiringLayer().analyse(LayerInput.forResourceRoots(resources));
        assertFalse(defaultFacts.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.code() == DiagnosticCode.XML_DUPLICATE_BEAN));
        assertTrue(defaultFacts.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.code() == DiagnosticCode.XML_PROFILE_SKIPPED));
        assertTrue(defaultFacts.nodes().stream()
                .anyMatch(node -> node.id().value().equals("b:business-config.xml#clinicService")));
        assertTrue(defaultFacts.nodes().stream()
                .anyMatch(node -> node.id().value().equals("b:business-config.xml#devHelper")));
        assertFalse(defaultFacts.nodes().stream()
                .anyMatch(node -> node.id().value().equals("b:business-config.xml#ownerRepository")));

        LayerFacts jdbcFacts = new WiringLayer().analyse(new LayerInput(Optional.empty(), List.of(),
                List.of(resources), List.of(), Set.of("jdbc")));
        assertFalse(jdbcFacts.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.code() == DiagnosticCode.XML_DUPLICATE_BEAN));
        assertTrue(jdbcFacts.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.code() == DiagnosticCode.SPRING_PROFILE_ACTIVE));
        assertEquals("sample.JdbcOwnerRepository",
                string(bean(jdbcFacts, "b:business-config.xml#ownerRepository"), "class"));
        assertFalse(jdbcFacts.nodes().stream()
                .anyMatch(node -> node.id().value().equals("b:business-config.xml#dataSource")));
        assertTrue(jdbcFacts.edges().stream().filter(WiringInjectionFact.class::isInstance)
                .map(WiringInjectionFact.class::cast)
                .anyMatch(edge -> edge.from().value().equals("b:business-config.xml#clinicService")
                        && edge.target().value().equals("b:business-config.xml#ownerRepository")));

        LayerFacts jpaFacts = new WiringLayer().analyse(new LayerInput(Optional.empty(), List.of(),
                List.of(resources), List.of(), Set.of("jpa", "prod")));
        assertEquals("sample.JpaOwnerRepository",
                string(bean(jpaFacts, "b:business-config.xml#ownerRepository"), "class"));
        assertFalse(jpaFacts.nodes().stream()
                .anyMatch(node -> node.id().value().equals("b:business-config.xml#devHelper")));
    }

    @Test
    void recognizesSpringDataRepositoryInterfacesAsProxyGeneratedBeans() throws Exception {
        Path classes = Files.createDirectory(temporaryDirectory.resolve("classes"));
        writeClass(classes, "sample/BaseRepo", classBytes(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT,
                "sample/BaseRepo", "java/lang/Object",
                new String[]{"org/springframework/data/repository/Repository"},
                List.of("Lorg/springframework/data/repository/NoRepositoryBean;"), null));
        writeClass(classes, "sample/OwnerRepository", classBytes(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT,
                "sample/OwnerRepository", "java/lang/Object",
                new String[]{"org/springframework/data/jpa/repository/JpaRepository"},
                List.of(), null));
        writeClass(classes, "sample/PetRepository", classBytes(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT,
                "sample/PetRepository", "java/lang/Object",
                new String[]{"sample/BaseRepo"},
                List.of(), null));
        writeClass(classes, "sample/OwnerController", classBytes(
                Opcodes.ACC_PUBLIC,
                "sample/OwnerController", "java/lang/Object",
                new String[0],
                List.of("Lorg/springframework/stereotype/Controller;"),
                "(Lsample/OwnerRepository;Lsample/PetRepository;)V"));

        LayerFacts facts = new WiringLayer().analyse(LayerInput.forClassRoots(classes));

        assertTrue(facts.diagnostics().isEmpty(), () -> "unexpected diagnostics: " + facts.diagnostics());
        FactNode ownerRepo = bean(facts, "b:annotations#ownerRepository");
        FactNode petRepo = bean(facts, "b:annotations#petRepository");
        assertTrue(bool(ownerRepo, "proxyGenerated"));
        assertTrue(bool(petRepo, "proxyGenerated"));
        assertFalse(facts.nodes().stream().anyMatch(node -> node.id().value().equals("b:annotations#baseRepo")));
        assertTrue(facts.edges().stream().filter(WiringInjectionFact.class::isInstance)
                .map(WiringInjectionFact.class::cast)
                .anyMatch(edge -> edge.from().value().equals("b:annotations#ownerController")
                        && edge.target().value().equals("b:annotations#ownerRepository")));
        assertTrue(facts.edges().stream().filter(WiringInjectionFact.class::isInstance)
                .map(WiringInjectionFact.class::cast)
                .anyMatch(edge -> edge.from().value().equals("b:annotations#ownerController")
                        && edge.target().value().equals("b:annotations#petRepository")));
        assertFalse(facts.edges().stream().anyMatch(UnresolvedWiringFact.class::isInstance));
    }

    private static void writeClass(Path root, String internalName, byte[] bytes) throws Exception {
        Path file = root.resolve(internalName + ".class");
        Files.createDirectories(file.getParent());
        Files.write(file, bytes);
    }

    private static byte[] classBytes(int access, String internalName, String superName, String[] interfaces,
                                     List<String> annotations, String constructorDescriptor) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, access, internalName, null, superName, interfaces);
        for (String annotation : annotations) {
            writer.visitAnnotation(annotation, true).visitEnd();
        }
        if (constructorDescriptor != null) {
            MethodVisitor ctor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", constructorDescriptor, null, null);
            ctor.visitCode();
            ctor.visitVarInsn(Opcodes.ALOAD, 0);
            ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, superName, "<init>", "()V", false);
            ctor.visitInsn(Opcodes.RETURN);
            ctor.visitMaxs(1, 3);
            ctor.visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static FactNode bean(LayerFacts facts, String id) {
        return facts.nodes().stream().filter(node -> node.id().value().equals(id)).findFirst().orElseThrow();
    }

    private static WiringInjectionFact injection(LayerFacts facts, String from, String target,
                                                  InjectionKind kind) {
        return facts.edges().stream().filter(WiringInjectionFact.class::isInstance)
                .map(WiringInjectionFact.class::cast)
                .filter(edge -> edge.from().value().equals(from) && edge.target().value().equals(target)
                        && edge.point().kind() == kind)
                .findFirst().orElseThrow();
    }

    private static List<String> strings(FactNode node, String name) {
        ArrayValue array = (ArrayValue) node.attrs().get(name);
        return array.values().stream().map(value -> ((StringValue) value).value()).toList();
    }

    private static String string(FactNode node, String name) {
        return ((StringValue) node.attrs().get(name)).value();
    }

    private static boolean bool(FactNode node, String name) {
        return node.attrs().get(name) instanceof BooleanValue value && value.value();
    }
}
