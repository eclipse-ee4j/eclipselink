/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.jpa.packagedescriptors;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringWriter;
import java.lang.module.ModuleFinder;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import javax.tools.ToolProvider;

import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityHandler;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.StoredProcedureQuery;
import jakarta.persistence.spi.PersistenceUnitInfo;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.internal.jpa.deployment.PersistenceUnitProcessor;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.internal.jpa.metadata.MetadataProcessor;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.jpa.packagedescriptors.model.PackageModels.Record;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.logging.DefaultSessionLog;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

/** Annotations of module descriptors, for modules on the module path and on the class path. */
@RunWith(EmfRunner.class)
public class TestModuleDescriptors {
    private static final String MODULE = "descriptor.module";
    private static final List<String> MODULE_EVENTS = List.of("module-first", "module-second", "declared");
    private static final List<String> ENTITY_EVENTS = List.of("declared");
    private static final List<String> QUERIES = List.of("moduleFind", "moduleSecondFind", "moduleNativeFind");

    @Emf(name = "module-descriptor-fixture", createTables = DDLGen.DROP_CREATE, classes = Record.class, properties = {
            @Property(name = "jakarta.persistence.validation.mode", value = "NONE"),
            @Property(name = "eclipselink.weaving", value = "false")})
    private EntityManagerFactory fixture;

    private Path directory;
    private Path classes;
    private final List<AutoCloseable> resources = new ArrayList<>();

    @Before
    public void createModule() throws Exception {
        directory = Files.createTempDirectory("module-descriptor-");
        classes = Files.createDirectories(directory.resolve("classes"));
        Map<String, String> sources = Map.of(
                "module-info.java", """
                        @EntityListeners({ModuleFirst.class, ModuleSecond.class})
                        @NamedQuery(name="moduleFind", query="select r from ModuleEntity r where r.id = 41", resultClass=ModuleEntity.class,
                            hints=@QueryHint(name="eclipselink.jdbc.timeout", value="5"))
                        @NamedQuery(name="moduleSecondFind", query="select r from ModuleEntity r where r.id = 41")
                        @NamedNativeQuery(name="moduleNativeFind", query="select ROW_ID, ROW_VALUE from JPA_PD_RECORD where ROW_ID = 41",
                            resultClass=ModuleEntity.class)
                        @NamedStoredProcedureQuery(name="moduleProcedure", procedureName="MODULE_PROCEDURE",
                            parameters=@StoredProcedureParameter(name="ID", mode=ParameterMode.IN, type=Integer.class))
                        @NamedStatement(name="moduleRename", statement="update ModuleEntity r set r.value = 'changed' where r.id = 41")
                        @NamedNativeStatement(name="moduleNativeRename", statement="update JPA_PD_RECORD set ROW_VALUE = 'changed' where ROW_ID = 41")
                        open module descriptor.module { exports descriptor.module; }
                        """,
                "ModuleEntity.java", """
                        package descriptor.module;
                        @Entity(name="ModuleEntity") @Table(name="JPA_PD_RECORD") @EntityListeners(Declared.class)
                        public class ModuleEntity extends Events {
                            @Id @Column(name="ROW_ID") public int id = 41;
                            @Column(name="ROW_VALUE") public String value;
                        }
                        """,
                "ExcludedEntity.java", """
                        package descriptor.module;
                        @Entity(name="ExcludedEntity") @Table(name="JPA_PD_RECORD") @EntityListeners(Declared.class) @ExcludeDefaultListeners
                        public class ExcludedEntity extends Events {
                            @Id @Column(name="ROW_ID") public int id = 41;
                        }
                        """,
                "Events.java", """
                        package descriptor.module;
                        public class Events {
                            @Transient public java.util.List<String> events = new java.util.ArrayList<>();
                        }
                        """,
                "ModuleFirst.java", listener("ModuleFirst", "module-first"),
                "ModuleSecond.java", listener("ModuleSecond", "module-second"),
                "Declared.java", listener("Declared", "declared"));
        List<String> arguments = new ArrayList<>(List.of("--class-path", apiPath()));
        for (Map.Entry<String, String> source : sources.entrySet()) {
            Path file = directory.resolve(source.getKey());
            String text = source.getValue();
            if (source.getKey().equals("module-info.java")) {
                text = "import jakarta.persistence.*;\nimport descriptor.module.*;\n" + text;
            } else {
                text = text.replace("package descriptor.module;", "package descriptor.module;\nimport jakarta.persistence.*;");
            }
            Files.writeString(file, text);
            arguments.add(file.toString());
        }
        compile(arguments);
        clearRows();
        fixture.runInTransaction(manager -> manager.persist(new Record(41)));
    }

    private static String apiPath() throws Exception {
        return Path.of(Persistence.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
    }

    private void compile(List<String> arguments) {
        List<String> options = new ArrayList<>(List.of("-proc:none", "-encoding", "UTF-8",
                "--add-reads", MODULE + "=ALL-UNNAMED", "-d", classes.toString()));
        options.addAll(arguments);
        ByteArrayOutputStream diagnostics = new ByteArrayOutputStream();
        int status = ToolProvider.getSystemJavaCompiler().run(null, diagnostics, diagnostics, options.toArray(String[]::new));
        assertEquals(diagnostics.toString(), 0, status);
    }

    private static String listener(String name, String event) {
        return """
                package descriptor.module;
                public class %s {
                    @PrePersist public void persist(Events entity) { entity.events.add("%s"); }
                }
                """.formatted(name, event);
    }

    @After
    public void deleteModule() throws Exception {
        for (AutoCloseable resource : resources.reversed()) {
            resource.close();
        }
        clearRows();
        try (var paths = Files.walk(directory)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }

    private void clearRows() {
        fixture.runInTransaction(manager -> manager.createStatement("delete from PackageDescriptorRecord").execute());
    }

    @Test
    public void registeredModuleOnTheModulePath() throws Exception {
        verifyRegistered(moduleLoader());
    }

    @Test
    public void registeredModuleOnTheClassPath() throws Exception {
        verifyRegistered(classPathLoader(classes.toUri().toURL()));
        verifyRegistered(classPathLoader(jar(false)));
    }

    @Test
    public void registeredModuleInAMultiReleaseJar() throws Exception {
        verifyRegistered(classPathLoader(jar(true)));
    }

    private void verifyRegistered(ClassLoader loader) {
        SEPersistenceUnitInfo unit = unit(loader);
        unit.addManagedModuleDescriptor(MODULE);
        EntityManagerFactory factory = create(unit);
        verifyQueries(factory);
        verifyEvents(factory, loader, "ModuleEntity", MODULE_EVENTS);
        verifyEvents(factory, loader, "ExcludedEntity", ENTITY_EVENTS);
        assertEquals(2, factory.getMetamodel().getEntities().size());
    }

    /** A module in another jar doesn't contain the entity, so only its queries apply. */
    @Test
    public void listenersApplyOnlyToTheEntitiesOfTheModule() throws Exception {
        Path other = Files.createDirectories(directory.resolve("other"));
        Files.move(classes.resolve("module-info.class"), other.resolve("module-info.class"));
        ClassLoader loader = classPathLoader(classes.toUri().toURL(), other.toUri().toURL());
        SEPersistenceUnitInfo unit = unit(loader);
        unit.addManagedModuleDescriptor(MODULE);
        EntityManagerFactory factory = create(unit);
        verifyQueries(factory);
        verifyEvents(factory, loader, "ModuleEntity", ENTITY_EVENTS);
    }

    @Test
    public void listingAnEntityDoesNotRegisterItsModule() throws Exception {
        ClassLoader loader = moduleLoader();
        SEPersistenceUnitInfo unit = unit(loader);
        assertTrue(unit.getAllModuleDescriptors().isEmpty());
        EntityManagerFactory factory = create(unit);
        verifyEvents(factory, loader, "ModuleEntity", ENTITY_EVENTS);
        try (EntityAgent agent = factory.createEntityAgent()) {
            assertThrows(IllegalArgumentException.class, () -> agent.createNamedQuery("moduleFind"));
            assertThrows(IllegalArgumentException.class, () -> agent.createNamedStatement("moduleRename"));
        }
    }

    /** The URL of such a class is encoded. */
    @Test
    public void listenersApplyToAnEntityWithANameThatIsNotAscii() throws Exception {
        assumeTrue(Charset.forName(System.getProperty("sun.jnu.encoding", "UTF-8")).newEncoder().canEncode("\u00f6"));
        Path source = directory.resolve("Gr\u00f6sse.java");
        Files.writeString(source, """
                package descriptor.module;
                import jakarta.persistence.*;
                @Entity(name="Encoded") @Table(name="JPA_PD_RECORD") @EntityListeners(Declared.class)
                public class Gr\u00f6sse extends Events {
                    @Id @Column(name="ROW_ID") public int id = 41;
                }
                """);
        // The compiler finds the module and its classes in the output directory.
        compile(List.of("--class-path", apiPath(), source.toString()));
        for (URL root : List.of(classes.toUri().toURL(), jar(false))) {
            ClassLoader loader = classPathLoader(root);
            SEPersistenceUnitInfo unit = unit(loader);
            unit.setManagedClassNames(List.of(MODULE + ".ModuleEntity", MODULE + ".Gr\u00f6sse"));
            unit.addManagedModuleDescriptor(MODULE);
            verifyEvents(create(unit), loader, "Gr\u00f6sse", MODULE_EVENTS);
        }
    }

    @Test
    public void metadataCompleteEntityRetainsListenersOfItsModule() throws Exception {
        Files.writeString(classes.resolve("module-complete.xml"), """
                <entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm" version="4.0">
                    <entity class="descriptor.module.ModuleEntity" name="ModuleEntity" metadata-complete="true">
                        <table name="JPA_PD_RECORD"/>
                        <attributes>
                            <id name="id"><column name="ROW_ID"/></id>
                            <basic name="value"><column name="ROW_VALUE"/></basic>
                        </attributes>
                    </entity>
                </entity-mappings>
                """);
        ClassLoader loader = classPathLoader(classes.toUri().toURL());
        SEPersistenceUnitInfo unit = unit(loader);
        unit.setMappingFileNames(List.of("module-complete.xml"));
        unit.addManagedModuleDescriptor(MODULE);
        EntityManagerFactory factory = create(unit);
        verifyQueries(factory);
        // The annotation on the entity is ignored, those of the module are not.
        verifyEvents(factory, loader, "ModuleEntity", List.of("module-first", "module-second"));
    }

    /** Before 4.0, only the listeners and statements of a module count without a registration. */
    @Test
    public void legacyUnitRetainsTheModuleOfItsEntities() throws Exception {
        ClassLoader loader = moduleLoader();
        SEPersistenceUnitInfo unit = unit(loader);
        unit.setPersistenceXMLSchemaVersion("3.2");
        EntityManagerFactory factory = create(unit);
        try (EntityAgent agent = factory.createEntityAgent()) {
            verifyStatements(agent);
            assertThrows(IllegalArgumentException.class, () -> agent.createNamedQuery("moduleFind"));
        }
        verifyEvents(factory, loader, "ModuleEntity", MODULE_EVENTS);
        verifyEvents(factory, loader, "ExcludedEntity", ENTITY_EVENTS);
    }

    @Test
    public void scanningUsesTheModuleDescriptorOfTheHighestVersion() throws Exception {
        byte[] descriptor = Files.readAllBytes(classes.resolve("module-info.class"));
        byte[] unreadable = {0, 1, 2, 3};
        String future = "META-INF/versions/" + (Runtime.version().feature() + 1) + "/module-info.class";
        LinkedHashMap<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(future, unreadable);
        entries.put("META-INF/versions/9/module-info.class", unreadable);
        entries.put("META-INF/versions/11/module-info.class", descriptor);
        entries.put("module-info.class", unreadable);
        for (Map<String, byte[]> ordered : List.of(entries, entries.reversed())) {
            Path jar = Files.createTempFile(directory, "versions-", ".jar");
            try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar), manifest(true))) {
                for (Map.Entry<String, byte[]> entry : ordered.entrySet()) {
                    output.putNextEntry(new JarEntry(entry.getKey()));
                    output.write(entry.getValue());
                    output.closeEntry();
                }
            }
            SEPersistenceUnitInfo unit = unit(getClass().getClassLoader());
            unit.setJarFileUrls(List.of(jar.toUri().toURL()));
            assertEquals(List.of(MODULE), unit.getAllModuleDescriptors());
        }
    }

    @Test
    public void scanningDiscoversTheModuleOfTheRootAndOfReferencedJars() throws Exception {
        for (boolean multiRelease : List.of(false, true)) {
            URL jar = jar(multiRelease);
            ClassLoader loader = classPathLoader(jar);
            SEPersistenceUnitInfo excluded = unit(loader);
            excluded.setPersistenceUnitRootUrl(jar);
            assertTrue(excluded.getAllModuleDescriptors().isEmpty());

            SEPersistenceUnitInfo root = unit(loader);
            root.setPersistenceUnitRootUrl(jar);
            root.setExcludeUnlistedClasses(false);
            SEPersistenceUnitInfo referenced = unit(loader);
            referenced.setJarFileUrls(List.of(jar));
            for (SEPersistenceUnitInfo unit : List.of(root, referenced)) {
                assertTrue(unit.getManagedModuleDescriptors().isEmpty());
                assertEquals(List.of(MODULE), unit.getAllModuleDescriptors());
                EntityManagerFactory factory = create(unit);
                verifyQueries(factory);
                verifyEvents(factory, loader, "ModuleEntity", MODULE_EVENTS);
            }
        }
    }

    @Test
    public void containerSuppliesTheCompleteModuleList() throws Exception {
        ClassLoader loader = moduleLoader();
        SEPersistenceUnitInfo unit = unit(loader);
        PersistenceUnitInfo supplied = (PersistenceUnitInfo) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {PersistenceUnitInfo.class}, (proxy, method, arguments) -> {
                    switch (method.getName()) {
                        case "getManagedModuleDescriptors":
                            return null;
                        case "getAllModuleDescriptors":
                            return List.of(MODULE);
                        default:
                            try {
                                return method.invoke(unit, arguments);
                            } catch (InvocationTargetException failure) {
                                throw failure.getCause();
                            }
                    }
                });
        EntityManagerFactory factory = new PersistenceProvider().createContainerEntityManagerFactory(supplied, properties());
        resources.add(factory);
        verifyQueries(factory);
        verifyEvents(factory, loader, "ModuleEntity", MODULE_EVENTS);
    }

    @Test
    public void programmaticModuleDeclaration() throws Exception {
        ClassLoader loader = moduleLoader();
        PersistenceConfiguration configuration = new PersistenceConfiguration("module-descriptors-" + UUID.randomUUID())
                .provider(PersistenceProvider.class.getName())
                .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                .managedClass(loader.loadClass(MODULE + ".ModuleEntity"))
                .managedModuleDescriptor(MODULE)
                .properties(properties())
                .property(PersistenceUnitProperties.CLASSLOADER, loader);
        EntityManagerFactory factory = configuration.createEntityManagerFactory();
        resources.add(factory);
        verifyQueries(factory);
        verifyEvents(factory, loader, "ModuleEntity", MODULE_EVENTS);
        assertEquals(1, factory.getMetamodel().getEntities().size());
    }

    /** Classes that are loaded before the class transformer is registered can't be woven. */
    @Test
    public void readingAModuleDoesNotLoadItsClasses() throws Exception {
        List<String> loaded = new ArrayList<>();
        URLClassLoader loader = new URLClassLoader(new URL[] {classes.toUri().toURL()}, getClass().getClassLoader()) {
            @Override
            protected Class<?> findClass(String name) throws ClassNotFoundException {
                loaded.add(name);
                return super.findClass(name);
            }
        };
        resources.add(loader);
        SEPersistenceUnitInfo unit = unit(loader);
        unit.addManagedModuleDescriptor(MODULE);
        MetadataProcessor processor = new MetadataProcessor(unit, new ServerSession(new Project(new DatabaseLogin())), loader,
                true, false, false, false, false, Map.of(), null);
        processor.processEntityMappings(PersistenceUnitProcessor.Mode.ALL);
        assertEquals(List.of(), loaded);
    }

    @Test
    public void missingDescriptorsOfTheUnitAreReported() throws Exception {
        ClassLoader loader = classPathLoader(classes.toUri().toURL());
        SEPersistenceUnitInfo unit = unit(loader);
        unit.addManagedModuleDescriptor(MODULE);
        unit.addManagedModuleDescriptor("missing.module");
        unit.addManagedPackageDescriptor("missing.pkg");
        ServerSession session = new ServerSession(new Project(new DatabaseLogin()));
        StringWriter log = new StringWriter();
        session.setSessionLog(new DefaultSessionLog(log));
        new MetadataProcessor(unit, session, loader, true, false, false, false, false, Map.of(), null)
                .processEntityMappings(PersistenceUnitProcessor.Mode.ALL);
        String messages = log.toString();
        assertTrue(messages, messages.contains("The module descriptor [missing.module]"));
        assertTrue(messages, messages.contains("The package descriptor [missing.pkg]"));
        assertFalse(messages, messages.contains("[" + MODULE + "]"));
    }

    private static void verifyQueries(EntityManagerFactory factory) {
        for (boolean useAgent : List.of(false, true)) {
            try (EntityHandler handler = useAgent ? factory.createEntityAgent() : factory.createEntityManager()) {
                for (String name : QUERIES) {
                    assertEquals(name, "ModuleEntity", handler.createNamedQuery(name).getSingleResult().getClass().getSimpleName());
                }
                assertEquals("5", String.valueOf(handler.createNamedQuery("moduleFind").getHints().get("eclipselink.jdbc.timeout")));
                StoredProcedureQuery procedure = handler.createNamedStoredProcedureQuery("moduleProcedure");
                assertEquals(Integer.class, procedure.getParameter("ID").getParameterType());
                verifyStatements(handler);
            }
        }
    }

    private static void verifyStatements(EntityHandler handler) {
        for (String name : List.of("moduleRename", "moduleNativeRename")) {
            handler.getTransaction().begin();
            try {
                assertEquals(name, 1, handler.createNamedStatement(name).execute());
            } finally {
                handler.getTransaction().rollback();
            }
        }
    }

    private void verifyEvents(EntityManagerFactory factory, ClassLoader loader, String entity, List<String> expected) {
        clearRows();
        try (var manager = factory.createEntityManager()) {
            Object instance = loader.loadClass(MODULE + "." + entity).getConstructor().newInstance();
            manager.getTransaction().begin();
            try {
                manager.persist(instance);
                assertEquals(expected, instance.getClass().getField("events").get(instance));
            } finally {
                manager.getTransaction().rollback();
            }
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError(exception);
        }
        fixture.runInTransaction(owner -> owner.persist(new Record(41)));
    }

    private ClassLoader moduleLoader() {
        var configuration = ModuleLayer.boot().configuration().resolve(ModuleFinder.of(classes), ModuleFinder.of(), Set.of(MODULE));
        var controller = ModuleLayer.defineModulesWithOneLoader(configuration, List.of(ModuleLayer.boot()), getClass().getClassLoader());
        controller.addReads(controller.layer().findModule(MODULE).orElseThrow(), Persistence.class.getModule());
        return controller.layer().findLoader(MODULE);
    }

    private ClassLoader classPathLoader(URL... urls) {
        URLClassLoader loader = new URLClassLoader(urls, getClass().getClassLoader());
        resources.add(loader);
        return loader;
    }

    private URL jar(boolean multiRelease) throws IOException {
        Path jar = directory.resolve(multiRelease ? "multi-release.jar" : "module.jar");
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar), manifest(multiRelease)); var files = Files.walk(classes)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String name = classes.relativize(file).toString().replace('\\', '/');
                output.putNextEntry(new JarEntry(multiRelease && name.equals("module-info.class") ? "META-INF/versions/9/" + name : name));
                Files.copy(file, output);
                output.closeEntry();
            }
        }
        return jar.toUri().toURL();
    }

    private static Manifest manifest(boolean multiRelease) {
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().putValue("Manifest-Version", "1.0");
        manifest.getMainAttributes().putValue("Multi-Release", String.valueOf(multiRelease));
        return manifest;
    }

    private static SEPersistenceUnitInfo unit(ClassLoader loader) {
        SEPersistenceUnitInfo unit = new SEPersistenceUnitInfo();
        unit.setPersistenceUnitName("module-descriptors-" + UUID.randomUUID());
        unit.setPersistenceProviderClassName(PersistenceProvider.class.getName());
        unit.setPersistenceXMLSchemaVersion("4.0");
        unit.setTransactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL);
        unit.setClassLoader(loader);
        unit.setNewTempClassLoader(loader);
        unit.setPersistenceUnitRootUrl(TestModuleDescriptors.class.getProtectionDomain().getCodeSource().getLocation());
        unit.setManagedClassNames(List.of(MODULE + ".ModuleEntity", MODULE + ".ExcludedEntity"));
        unit.setExcludeUnlistedClasses(true);
        unit.setProperties(new Properties());
        return unit;
    }

    private EntityManagerFactory create(SEPersistenceUnitInfo unit) {
        Map<String, Object> properties = properties();
        properties.put(PersistenceUnitProperties.ECLIPSELINK_SE_PUINFO, unit);
        EntityManagerFactory factory = Persistence.createEntityManagerFactory(unit.getPersistenceUnitName(), properties);
        resources.add(factory);
        return factory;
    }

    private static Map<String, Object> properties() {
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.WEAVING, "false");
        properties.put(PersistenceUnitProperties.DDL_GENERATION, "none");
        properties.put(PersistenceUnitProperties.CACHE_SHARED_DEFAULT, "false");
        properties.put(PersistenceUnitProperties.VALIDATION_MODE, "NONE");
        properties.put(PersistenceUnitProperties.LOGGING_LEVEL, "WARNING");
        for (String name : List.of(PersistenceUnitProperties.JDBC_DRIVER, PersistenceUnitProperties.JDBC_URL,
                PersistenceUnitProperties.JDBC_USER, PersistenceUnitProperties.JDBC_PASSWORD,
                PersistenceUnitProperties.TARGET_DATABASE)) {
            String value = System.getProperty(name);
            if (value != null) {
                properties.put(name, value);
            }
        }
        return properties;
    }

    @Test
    public void nestedModuleJar() throws Exception {
        for (boolean multiRelease : List.of(false, true)) {
            URL jar = jar(multiRelease);
            Path war = Files.createTempFile(directory, "app-", ".war");
            try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(war))) {
                out.putNextEntry(new JarEntry("WEB-INF/lib/pu.jar"));
                Files.copy(Path.of(jar.toURI()), out);
                out.closeEntry();
            }
            ClassLoader loader = classPathLoader(jar);
            SEPersistenceUnitInfo info = unit(loader);
            info.setJarFileUrls(List.of(java.net.URI.create("jar:" + war.toUri() + "!/WEB-INF/lib/pu.jar").toURL()));
            assertEquals("Multi-Release=" + multiRelease, List.of(MODULE), info.getAllModuleDescriptors());
        }
    }

    @Test
    public void subclassInheritsDefaultListenerExclusion() throws Exception {
        Path source = directory.resolve("ExcludedChild.java");
        Files.writeString(source, """
                package descriptor.module;
                @jakarta.persistence.Entity(name="ExcludedChild")
                public class ExcludedChild extends ExcludedEntity {
                }
                """);
        compile(List.of("--class-path", apiPath(), source.toString()));
        ClassLoader loader = classPathLoader(classes.toUri().toURL());
        SEPersistenceUnitInfo unit = unit(loader);
        unit.setManagedClassNames(List.of(MODULE + ".ModuleEntity", MODULE + ".ExcludedEntity", MODULE + ".ExcludedChild"));
        unit.addManagedModuleDescriptor(MODULE);
        verifyEvents(create(unit), loader, "ExcludedChild", ENTITY_EVENTS);
    }

    @Test
    public void moduleThenPackageThenEntity() throws Exception {
        Path source = directory.resolve("package-info.java");
        Path listener = directory.resolve("PackageListener.java");
        Files.writeString(source, """
                @jakarta.persistence.EntityListeners(PackageListener.class)
                package descriptor.module;
                """);
        Files.writeString(listener, listener("PackageListener", "package")
                .replace("package descriptor.module;", "package descriptor.module; import jakarta.persistence.*;"));
        compile(List.of("--class-path", apiPath(), source.toString(), listener.toString()));
        ClassLoader loader = classPathLoader(classes.toUri().toURL());
        SEPersistenceUnitInfo unit = unit(loader);
        unit.addManagedModuleDescriptor(MODULE);
        unit.addManagedPackageDescriptor(MODULE);
        verifyEvents(create(unit), loader, "ModuleEntity", List.of("module-first", "module-second", "package", "declared"));
    }

    @Test
    public void metadataCompletePackageWithAbsentListener() throws Exception {
        Path source = directory.resolve("package-info.java");
        Path listener = directory.resolve("OptionalListener.java");
        Files.writeString(source, """
                @jakarta.persistence.EntityListeners(OptionalListener.class)
                package descriptor.module;
                """);
        Files.writeString(listener, listener("OptionalListener", "optional")
                .replace("package descriptor.module;", "package descriptor.module; import jakarta.persistence.*;"));
        compile(List.of("--class-path", apiPath(), source.toString(), listener.toString()));
        Files.delete(classes.resolve("descriptor/module/OptionalListener.class"));
        Files.writeString(classes.resolve("complete-with-package.xml"), """
                <entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm" version="4.0">
                    <entity class="descriptor.module.ModuleEntity" name="ModuleEntity" metadata-complete="true">
                        <table name="JPA_PD_RECORD"/>
                        <exclude-default-listeners/>
                        <attributes>
                            <id name="id"><column name="ROW_ID"/></id>
                            <basic name="value"><column name="ROW_VALUE"/></basic>
                        </attributes>
                    </entity>
                </entity-mappings>
                """);
        ClassLoader loader = classPathLoader(classes.toUri().toURL());
        SEPersistenceUnitInfo unit = unit(loader);
        unit.setManagedClassNames(List.of(MODULE + ".ModuleEntity"));
        unit.setMappingFileNames(List.of("complete-with-package.xml"));
        unit.addManagedPackageDescriptor(MODULE);
        verifyEvents(create(unit), loader, "ModuleEntity", List.of());
    }

    @Test
    public void moduleViaPersistenceXml() throws Exception {
        Path meta = Files.createDirectories(classes.resolve("META-INF"));
        Files.writeString(meta.resolve("persistence.xml"), """
                <persistence xmlns="https://jakarta.ee/xml/ns/persistence" version="4.0"
                   xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                   xsi:schemaLocation="https://jakarta.ee/xml/ns/persistence https://jakarta.ee/xml/ns/persistence/persistence_4_0.xsd">
                  <persistence-unit name="pu-xml-module" transaction-type="RESOURCE_LOCAL">
                    <class>descriptor.module.ModuleEntity</class>
                    <module-descriptor>descriptor.module</module-descriptor>
                    <exclude-unlisted-classes>true</exclude-unlisted-classes>
                  </persistence-unit>
                </persistence>
                """);
        ClassLoader loader = classPathLoader(classes.toUri().toURL());
        var props = properties();
        props.put(PersistenceUnitProperties.CLASSLOADER, loader);
        try (EntityManagerFactory factory = Persistence.createEntityManagerFactory("pu-xml-module", props)) {
            verifyQueries(factory);
            verifyEvents(factory, loader, "ModuleEntity", MODULE_EVENTS);
        }
    }

    @Test
    public void xmlExclusionAndGlobalCompleteSuppressModuleListeners() throws Exception {
        ClassLoader loader = classPathLoader(classes.toUri().toURL());
        for (int testCase : List.of(1, 2)) {
            String mapping = "module-complete-" + testCase + ".xml";
            Files.writeString(classes.resolve(mapping), """
                <entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm" version="4.0">
                    %s
                    <entity class="descriptor.module.ModuleEntity" name="ModuleEntity" metadata-complete="true">
                        <table name="JPA_PD_RECORD"/>
                        %s
                        <attributes>
                            <id name="id"><column name="ROW_ID"/></id>
                            <basic name="value"><column name="ROW_VALUE"/></basic>
                        </attributes>
                    </entity>
                </entity-mappings>
                """.formatted(testCase == 2 ? "<persistence-unit-metadata><xml-mapping-metadata-complete/></persistence-unit-metadata>" : "",
                    testCase == 1 ? "<exclude-default-listeners/>" : ""));
            SEPersistenceUnitInfo unit = unit(loader);
            unit.setManagedClassNames(List.of(MODULE + ".ModuleEntity"));
            unit.setMappingFileNames(List.of(mapping));
            unit.addManagedModuleDescriptor(MODULE);
            EntityManagerFactory factory = create(unit);
            verifyEvents(factory, loader, "ModuleEntity", List.of());
        }
    }
}
