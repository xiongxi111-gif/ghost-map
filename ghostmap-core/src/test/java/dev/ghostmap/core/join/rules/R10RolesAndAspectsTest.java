package dev.ghostmap.core.join.rules;

import dev.ghostmap.core.join.JoinPolicy;
import dev.ghostmap.core.join.JoinedGraph;
import dev.ghostmap.core.layer.LayerInput;
import dev.ghostmap.core.layer.bytecode.BytecodeLayer;
import dev.ghostmap.core.layer.source.SourceLayer;
import dev.ghostmap.core.layer.wiring.WiringLayer;
import dev.ghostmap.model.EdgeKind;
import dev.ghostmap.model.JsonValue;
import dev.ghostmap.model.JsonValue.ArrayValue;
import dev.ghostmap.model.JsonValue.ObjectValue;
import dev.ghostmap.model.JsonValue.StringValue;
import dev.ghostmap.model.Node;
import dev.ghostmap.model.NodeKind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class R10RolesAndAspectsTest {
    @TempDir
    private Path temporaryDirectory;

    @Test
    void detectsAllFiveEntryKindsRolesAndSevenAspectKindsFromBytecodeAndXml() throws Exception {
        Path classes = Files.createDirectory(temporaryDirectory.resolve("classes"));
        Path resources = Files.createDirectory(temporaryDirectory.resolve("resources"));

        writeSampleController(classes);
        writeSampleServiceAndApp(classes);
        writeSampleConfig(classes);
        writeLegacyXmlController(classes);
        Files.writeString(resources.resolve("mvc.xml"), """
                <beans xmlns="http://www.springframework.org/schema/beans"
                       xmlns:mvc="http://www.springframework.org/schema/mvc">
                  <mvc:view-controller path="/welcome" view-name="welcome"/>
                  <bean id="legacyController" class="sample.LegacyController"/>
                  <bean name="/direct.htm" class="sample.LegacyController"/>
                  <bean id="urlMapping" class="org.springframework.web.servlet.handler.SimpleUrlHandlerMapping">
                    <property name="mappings">
                      <props>
                        <prop key="/legacy/owners">legacyController</prop>
                      </props>
                    </property>
                  </bean>
                </beans>
                """);

        var bytecode = new BytecodeLayer().analyse(LayerInput.forClassRoots(classes));
        var wiring = new WiringLayer().analyse(new LayerInput(Optional.empty(), List.of(classes), List.of(resources)));
        JoinedGraph graph = new JoinPolicy().join(bytecode, wiring);

        // 1. Entry points: HTTP, XML_MAPPING, MAIN, SCHEDULED, LISTENER
        assertEntry(graph, "e:http:GET /owners/{ownerId}", "HTTP", "GET /owners/{ownerId}");
        assertEntry(graph, "e:http:POST /owners/new", "HTTP", "POST /owners/new");
        assertEntry(graph, "e:xml:/welcome", "XML_MAPPING", "/welcome");
        assertEntry(graph, "e:xml:/direct.htm", "XML_MAPPING", "/direct.htm");
        assertEntry(graph, "e:xml:/legacy/owners", "XML_MAPPING", "/legacy/owners");
        assertEntry(graph, "e:main:sample.PetApp#main", "MAIN", "sample.PetApp#main");
        assertEntry(graph, "e:scheduled:cron=0 0 * * * *", "SCHEDULED", "cron=0 0 * * * *");
        assertEntry(graph, "e:listener:kafka:owner-events", "LISTENER", "kafka:owner-events");

        // 2. Roles: ENTRY, CONTROLLER, SERVICE, DAO, CONFIG, EXTERNAL
        assertEquals("CONTROLLER", role(graph, "t:sample.OwnerController"));
        assertEquals("CONTROLLER", role(graph, "t:sample.LegacyController"));
        assertEquals("SERVICE", role(graph, "t:sample.OwnerService"));
        assertEquals("CONFIG", role(graph, "t:sample.AppConfig"));
        assertEquals("EXTERNAL", role(graph, "x:jdbc:owners"));
        assertEquals("EXTERNAL", role(graph, "x:http:api.example.org"));
        assertEquals("EXTERNAL", role(graph, "x:config:app.endpoint"));

        // 3. All 7 aspect kinds: TRANSACTION, SECURITY, ASYNC, BRANCH, DB_ACCESS, EXTERNAL_CALL, CONFIG
        Node workMethod = node(graph, "m:sample.OwnerService#process(I)V");
        List<String> workKinds = aspectKinds(workMethod);
        assertTrue(workKinds.contains("TRANSACTION"));
        assertTrue(workKinds.contains("SECURITY"));
        assertTrue(workKinds.contains("ASYNC"));
        assertTrue(workKinds.contains("BRANCH"));
        assertTrue(workKinds.contains("DB_ACCESS"));
        assertTrue(workKinds.contains("EXTERNAL_CALL"));
        assertTrue(workKinds.contains("CONFIG"));

        Node configField = node(graph, "f:sample.AppConfig#endpoint:Ljava/lang/String;");
        assertTrue(aspectKinds(configField).contains("CONFIG"));
        assertTrue(graph.modelEdges().stream().anyMatch(edge -> edge.kind() == EdgeKind.ACCESSES
                && edge.from().value().equals("m:sample.OwnerService#process(I)V")
                && edge.target().filter(id -> id.value().equals("x:jdbc:owners")).isPresent()));
        assertTrue(graph.modelEdges().stream().anyMatch(edge -> edge.kind() == EdgeKind.ACCESSES
                && edge.from().value().equals("m:sample.OwnerService#process(I)V")
                && edge.target().filter(id -> id.value().equals("x:http:api.example.org")).isPresent()));
        assertTrue(graph.modelEdges().stream().anyMatch(edge -> edge.kind() == EdgeKind.READS_CONFIG
                && edge.from().value().equals("f:sample.AppConfig#endpoint:Ljava/lang/String;")
                && edge.target().filter(id -> id.value().equals("x:config:app.endpoint")).isPresent()));
    }

    @Test
    void hauntedHouseExposesRolesTransactionBranchAndJdbcSpiritsAccesses() {
        Path repoRoot = Files.isDirectory(Path.of("fixtures/haunted-house"))
                ? Path.of(".").toAbsolutePath().normalize()
                : Path.of("..").toAbsolutePath().normalize();
        Path fixtureSrc = repoRoot.resolve("fixtures/haunted-house/src/main/java");
        Path fixtureClasses = repoRoot.resolve("fixtures/haunted-house/target/classes");
        Path fixtureResources = repoRoot.resolve("fixtures/haunted-house/src/main/resources");
        if (!Files.isDirectory(fixtureClasses)) {
            return;
        }
        var source = new SourceLayer().analyse(new LayerInput(fixtureSrc));
        var bytecode = new BytecodeLayer().analyse(LayerInput.forClassRoots(fixtureClasses));
        var wiring = new WiringLayer().analyse(new LayerInput(Optional.empty(), List.of(fixtureClasses),
                List.of(fixtureResources)));

        JoinedGraph graph = new JoinPolicy().join(source, bytecode, wiring);

        assertEquals("CONFIG", role(graph, "t:dev.ghostmap.fixtures.hauntedhouse.HauntedHouseConfig"));
        assertEquals("SERVICE", role(graph, "t:dev.ghostmap.fixtures.hauntedhouse.HauntingService"));
        assertEquals("DAO", role(graph, "t:dev.ghostmap.fixtures.hauntedhouse.JdbcSpiritRepository"));
        assertEquals("EXTERNAL", role(graph, "x:jdbc:spirits"));

        Node recordSighting = node(graph,
                "m:dev.ghostmap.fixtures.hauntedhouse.HauntingService#recordSighting(Ljava/lang/String;)Ljava/lang/String;");
        assertTrue(aspectKinds(recordSighting).contains("TRANSACTION"));
        assertTrue(aspectKinds(recordSighting).contains("BRANCH"));

        Node saveSpirit = node(graph,
                "m:dev.ghostmap.fixtures.hauntedhouse.JdbcSpiritRepository#save(Ldev/ghostmap/fixtures/hauntedhouse/Spirit;)V");
        assertTrue(aspectKinds(saveSpirit).contains("DB_ACCESS"));
        assertTrue(graph.modelEdges().stream().anyMatch(edge -> edge.kind() == EdgeKind.ACCESSES
                && edge.from().equals(saveSpirit.id())
                && edge.target().filter(target -> target.value().equals("x:jdbc:spirits")).isPresent()));

        Node countSpirits = node(graph, "m:dev.ghostmap.fixtures.hauntedhouse.JdbcSpiritRepository#count()I");
        assertTrue(aspectKinds(countSpirits).contains("DB_ACCESS"));
        assertTrue(aspectKinds(countSpirits).contains("BRANCH"));
    }

    private static void writeSampleController(Path classes) throws Exception {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "sample/OwnerController", null, "java/lang/Object", null);
        writer.visitSource("OwnerController.java", null);
        writer.visitAnnotation("Lorg/springframework/stereotype/Controller;", true).visitEnd();
        AnnotationVisitor req = writer.visitAnnotation("Lorg/springframework/web/bind/annotation/RequestMapping;", true);
        AnnotationVisitor reqValues = req.visitArray("value");
        reqValues.visit(null, "/owners");
        reqValues.visitEnd();
        req.visitEnd();

        MethodVisitor show = writer.visitMethod(Opcodes.ACC_PUBLIC, "showOwner", "(I)Ljava/lang/String;", null, null);
        AnnotationVisitor get = show.visitAnnotation("Lorg/springframework/web/bind/annotation/GetMapping;", true);
        AnnotationVisitor getValues = get.visitArray("value");
        getValues.visit(null, "/{ownerId}");
        getValues.visitEnd();
        get.visitEnd();
        show.visitCode();
        Label line = new Label();
        show.visitLabel(line);
        show.visitLineNumber(12, line);
        show.visitLdcInsn("owners/ownerDetails");
        show.visitInsn(Opcodes.ARETURN);
        show.visitMaxs(1, 2);
        show.visitEnd();

        MethodVisitor create = writer.visitMethod(Opcodes.ACC_PUBLIC, "createOwner", "()Ljava/lang/String;", null, null);
        AnnotationVisitor post = create.visitAnnotation("Lorg/springframework/web/bind/annotation/RequestMapping;", true);
        AnnotationVisitor postValues = post.visitArray("value");
        postValues.visit(null, "/new");
        postValues.visitEnd();
        AnnotationVisitor postMethods = post.visitArray("method");
        postMethods.visitEnum(null, "Lorg/springframework/web/bind/annotation/RequestMethod;", "POST");
        postMethods.visitEnd();
        post.visitEnd();
        create.visitCode();
        create.visitLdcInsn("redirect:/owners");
        create.visitInsn(Opcodes.ARETURN);
        create.visitMaxs(1, 1);
        create.visitEnd();

        writer.visitEnd();
        writeClass(classes, "sample/OwnerController", writer.toByteArray());
    }

    private static void writeSampleServiceAndApp(Path classes) throws Exception {
        ClassWriter service = new ClassWriter(0);
        service.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "sample/OwnerService", null, "java/lang/Object", null);
        service.visitSource("OwnerService.java", null);
        service.visitAnnotation("Lorg/springframework/stereotype/Service;", true).visitEnd();

        MethodVisitor process = service.visitMethod(Opcodes.ACC_PUBLIC, "process", "(I)V", null, null);
        AnnotationVisitor tx = process.visitAnnotation("Lorg/springframework/transaction/annotation/Transactional;", true);
        tx.visit("readOnly", Boolean.TRUE);
        tx.visitEnd();
        AnnotationVisitor sec = process.visitAnnotation("Lorg/springframework/security/access/prepost/PreAuthorize;", true);
        sec.visit("value", "hasRole('ADMIN')");
        sec.visitEnd();
        process.visitAnnotation("Lorg/springframework/scheduling/annotation/Async;", true).visitEnd();
        process.visitCode();
        Label start = new Label();
        Label end = new Label();
        process.visitLabel(start);
        process.visitLineNumber(20, start);
        process.visitVarInsn(Opcodes.ILOAD, 1);
        process.visitJumpInsn(Opcodes.IFLE, end);
        process.visitInsn(Opcodes.ACONST_NULL);
        process.visitLdcInsn("select * from owners where id = ?");
        process.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "org/springframework/jdbc/core/JdbcTemplate",
                "execute", "(Ljava/lang/String;)V", false);
        process.visitInsn(Opcodes.ACONST_NULL);
        process.visitLdcInsn("https://api.example.org/owners");
        process.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "org/springframework/web/client/RestTemplate",
                "getForObject", "(Ljava/lang/String;)Ljava/lang/Object;", false);
        process.visitInsn(Opcodes.POP);
        process.visitLdcInsn("app.timeout");
        process.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/System",
                "getProperty", "(Ljava/lang/String;)Ljava/lang/String;", false);
        process.visitInsn(Opcodes.POP);
        process.visitLabel(end);
        process.visitInsn(Opcodes.RETURN);
        process.visitMaxs(3, 2);
        process.visitEnd();

        MethodVisitor scheduled = service.visitMethod(Opcodes.ACC_PUBLIC, "nightlyCleanup", "()V", null, null);
        AnnotationVisitor schedAnn = scheduled.visitAnnotation(
                "Lorg/springframework/scheduling/annotation/Scheduled;", true);
        schedAnn.visit("cron", "0 0 * * * *");
        schedAnn.visitEnd();
        scheduled.visitCode();
        scheduled.visitInsn(Opcodes.RETURN);
        scheduled.visitMaxs(0, 1);
        scheduled.visitEnd();

        MethodVisitor listener = service.visitMethod(Opcodes.ACC_PUBLIC, "onOwnerEvent", "(Ljava/lang/String;)V",
                null, null);
        AnnotationVisitor kafka = listener.visitAnnotation(
                "Lorg/springframework/kafka/annotation/KafkaListener;", true);
        AnnotationVisitor topics = kafka.visitArray("topics");
        topics.visit(null, "owner-events");
        topics.visitEnd();
        kafka.visitEnd();
        listener.visitCode();
        listener.visitInsn(Opcodes.RETURN);
        listener.visitMaxs(0, 2);
        listener.visitEnd();

        service.visitEnd();
        writeClass(classes, "sample/OwnerService", service.toByteArray());

        ClassWriter app = new ClassWriter(0);
        app.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "sample/PetApp", null, "java/lang/Object", null);
        app.visitSource("PetApp.java", null);
        MethodVisitor main = app.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "main",
                "([Ljava/lang/String;)V", null, null);
        main.visitCode();
        main.visitInsn(Opcodes.RETURN);
        main.visitMaxs(0, 1);
        main.visitEnd();
        app.visitEnd();
        writeClass(classes, "sample/PetApp", app.toByteArray());
    }

    private static void writeSampleConfig(Path classes) throws Exception {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "sample/AppConfig", null, "java/lang/Object", null);
        writer.visitSource("AppConfig.java", null);
        writer.visitAnnotation("Lorg/springframework/context/annotation/Configuration;", true).visitEnd();
        FieldVisitor field = writer.visitField(Opcodes.ACC_PRIVATE, "endpoint", "Ljava/lang/String;", null, null);
        AnnotationVisitor value = field.visitAnnotation("Lorg/springframework/beans/factory/annotation/Value;", true);
        value.visit("value", "${app.endpoint:https://default.example}");
        value.visitEnd();
        field.visitEnd();
        writer.visitEnd();
        writeClass(classes, "sample/AppConfig", writer.toByteArray());
    }

    private static void writeLegacyXmlController(Path classes) throws Exception {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "sample/LegacyController", null, "java/lang/Object",
                new String[]{"org/springframework/web/servlet/mvc/Controller"});
        writer.visitSource("LegacyController.java", null);
        MethodVisitor handle = writer.visitMethod(Opcodes.ACC_PUBLIC, "handleRequest", "()V", null, null);
        handle.visitCode();
        handle.visitInsn(Opcodes.RETURN);
        handle.visitMaxs(0, 1);
        handle.visitEnd();
        writer.visitEnd();
        writeClass(classes, "sample/LegacyController", writer.toByteArray());
    }

    private static void writeClass(Path root, String internalName, byte[] bytes) throws Exception {
        Path file = root.resolve(internalName + ".class");
        Files.createDirectories(file.getParent());
        Files.write(file, bytes);
    }

    private static void assertEntry(JoinedGraph graph, String entryId, String expectedKind, String expectedTrigger) {
        Node entry = node(graph, entryId);
        assertEquals(NodeKind.ENTRY, entry.kind());
        assertEquals("ENTRY", ((StringValue) entry.attrs().get("role")).value());
        assertEquals(expectedKind, ((StringValue) entry.attrs().get("entryKind")).value());
        assertEquals(expectedTrigger, ((StringValue) entry.attrs().get("trigger")).value());
        assertTrue(graph.modelEdges().stream().anyMatch(edge -> edge.kind() == EdgeKind.CALLS
                && edge.from().value().equals(entryId)));
    }

    private static Node node(JoinedGraph graph, String id) {
        return graph.nodes().stream().filter(candidate -> candidate.id().value().equals(id))
                .findFirst().orElseThrow(() -> new AssertionError("missing node: " + id));
    }

    private static String role(JoinedGraph graph, String id) {
        Node target = node(graph, id);
        return ((StringValue) target.attrs().get("role")).value();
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
