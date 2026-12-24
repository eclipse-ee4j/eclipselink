/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2018, 2026 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

// Contributors:
//     02/17/2018-2.7.2 Lukas Jungmann
//       - 531305: Canonical model generator fails to run on JDK9
package org.eclipse.persistence.jpa.test.modelgen;

import jakarta.annotation.Generated;
import jakarta.persistence.Entity;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.internal.jpa.modelgen.CanonicalModelProcessor;
import org.eclipse.persistence.internal.jpa.modelgen.CanonicalModelProperties;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.internal.jpa.metadata.MetadataLogger;
import org.eclipse.persistence.internal.jpa.modelgen.MetadataMirrorFactory;
import org.eclipse.persistence.internal.jpa.modelgen.objects.PersistenceUnit;
import org.eclipse.persistence.internal.jpa.modelgen.objects.PersistenceUnitReader;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.Test;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaCompiler.CompilationTask;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.AnnotationValueVisitor;
import javax.lang.model.element.TypeElement;
import javax.lang.model.util.Elements;
import java.io.ByteArrayInputStream;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class TestProcessor {

    public TestProcessor() {}

    @Test
    public void testPackageDescriptorsInPersistenceXml() {
        String descriptor = """
                        <persistence xmlns="https://jakarta.ee/xml/ns/persistence" version="4.0">
                            <persistence-unit name="packages">
                                <class>example.Entity</class>
                                <package-descriptor>example.metadata</package-descriptor>
                                <package-descriptor>example.metadata</package-descriptor>
                                <package-descriptor>example.other</package-descriptor>
                            </persistence-unit>
                        </persistence>
                        """;
        ProcessingEnvironment environment = (ProcessingEnvironment) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {ProcessingEnvironment.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("getOptions")) {
                        return Map.of();
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        MetadataLogger logger = new MetadataLogger(new DatabaseSessionImpl());
        AtomicReference<SEPersistenceUnitInfo> parsed = new AtomicReference<>();
        MetadataMirrorFactory factory = new MetadataMirrorFactory(logger, getClass().getClassLoader()) {
            @Override
            public ProcessingEnvironment getProcessingEnvironment() {
                return environment;
            }

            @Override
            public void addPersistenceUnit(SEPersistenceUnitInfo info, PersistenceUnit unit) {
                parsed.set(info);
            }
        };
        PersistenceUnitReader reader = new PersistenceUnitReader(logger, environment) {
            @Override
            protected InputStream getInputStream(String filename, boolean persistenceXml) {
                return persistenceXml ? new ByteArrayInputStream(descriptor.getBytes(StandardCharsets.UTF_8)) : null;
            }
        };
        reader.initPersistenceUnits(factory);
        SEPersistenceUnitInfo info = parsed.get();
        Assert.assertNotNull(info);
        Assert.assertEquals("4.0", info.getPersistenceXMLSchemaVersion());
        Assert.assertEquals(List.of("example.Entity"), info.getManagedClassNames());
        Assert.assertEquals(List.of("example.metadata", "example.other"), info.getManagedPackageDescriptors());
    }

    @BeforeClass
    public static void prepare() throws IOException {
        File testRoot = new File(System.getProperty("run.dir"));
        if (testRoot.exists() && testRoot.isDirectory()) {
            File[] files = testRoot.listFiles();
            if (files != null) {
                for (File testDir : files) {
                    delete(testDir);
                }
            }
        }
    }

    @Test
    public void testProc() throws Exception {
        testProc("testProc3030", PXML30, OXML30);
        testProc("testProc3031", PXML30, OXML31);
    }

    @Test
    public void testGenerateComment() throws Exception {
        testGenerateComment("testGenerateComment3030", PXML30, OXML30);
        testGenerateComment("testGenerateComment3031", PXML30, OXML31);
    }

    @Test
    public void testGenerate() throws Exception {
        testGenerate("testGenerate3030", PXML30, OXML30);
        testGenerate("testGenerate3031", PXML30, OXML31);
    }

    @Test
    public void testTypeUse() throws Exception {
        testTypeUse("testTypeUse3030", PXML30, OXML30);
        testTypeUse("testTypeUse3031", PXML30, OXML31);
    }

    @Test
    public void testAnnotationProcessing() throws Exception {
        String output = testEntity("org.foo.MyEnt", ENTITY, PXML32, OXML32);
        Assert.assertFalse(output.contains("import org.foo"));
        Assert.assertTrue(output.contains("public static volatile EntityType<MyEnt> class_;"));

        Assert.assertTrue(output.contains("public static final String QUERY_FIND_ALL = \"findAll\";"));
        Assert.assertTrue(output.contains("public static final String QUERY_NATIVE_DELETE_ALL = \"native.deleteAll\";"));
        Assert.assertTrue(output.contains("public static final String GRAPH_MY_ENT = \"MyEnt\";"));
        Assert.assertTrue(output.contains("public static final String MAPPING_M_CUSTOM_RESULT = \"m.customResult\";"));

        Assert.assertTrue(output.contains("public static volatile TypedQueryReference<ResultClassType> _findById_;"));

        Assert.assertTrue(output.contains("public static volatile EntityGraph<MyEnt> _MyEnt;"));

        Assert.assertTrue(output.contains("public static final String CUSTOM_ATTRIBUTE = \"customAttribute\";"));
    }

    @Test
    public void testDistributedNamedGraphsRetainOwnerTypedCanonicalFields() throws Exception {
        TestFO root = new TestFO("org.graphs.GraphRoot", """
                package org.graphs;
                import jakarta.persistence.*;
                @Entity(name = "GraphRootDefault")
                @NamedEntityGraph
                @NamedEntityGraph(name = "rootDistinct")
                @NamedEntityGraph(name = "shared")
                public class GraphRoot {
                    @Id int id;
                    @ManyToOne(fetch = FetchType.LAZY)
                    @Fetch(graph = "GraphRootDefault", subgraph = "childDistinct")
                    @Fetch(graph = "rootDistinct", subgraph = "childDistinct")
                    @Fetch(graph = "shared", subgraph = "shared")
                    GraphChild child;
                    static {
                        if (System.nanoTime() != Long.MIN_VALUE) {
                            throw new AssertionError("Model generation must not initialize the entity class");
                        }
                    }
                }
                """);
        TestFO child = new TestFO("org.graphs.GraphChild", """
                package org.graphs;
                import jakarta.persistence.*;
                @Entity
                @NamedEntityGraph(name = "childDistinct")
                @NamedEntityGraph(name = "shared")
                public class GraphChild {
                    @Id int id;
                    @Fetch(graph = "childDistinct")
                    @Fetch(graph = "shared")
                    String label;
                }
                """);
        List<String> options = getJavacOptions("-Aeclipselink.logging.level.processor=OFF");
        options.remove("-proc:only");
        options.add("-proc:full");
        Result result = runProject("distributedNamedGraphs", options, Arrays.asList(root, child), PXML32, OXML32);
        Assert.assertTrue("Source and generated canonical models must compile together", result.success);
        String rootModel = Files.readString(new File(result.srcOut, "org/graphs/GraphRoot_.java").toPath());
        String childModel = Files.readString(new File(result.srcOut, "org/graphs/GraphChild_.java").toPath());
        Assert.assertTrue(rootModel.contains("public static volatile EntityGraph<GraphRoot> _GraphRootDefault;"));
        Assert.assertTrue(rootModel.contains("public static final String GRAPH_GRAPH_ROOT_DEFAULT = \"GraphRootDefault\";"));
        Assert.assertTrue(rootModel.contains("public static volatile EntityGraph<GraphRoot> _rootDistinct;"));
        Assert.assertTrue(rootModel.contains("public static volatile EntityGraph<GraphRoot> _shared;"));
        Assert.assertTrue(childModel.contains("public static volatile EntityGraph<GraphChild> _childDistinct;"));
        // The shared name denotes a public root at runtime, but both declarations belong in their owner's metamodel.
        Assert.assertTrue(childModel.contains("public static volatile EntityGraph<GraphChild> _shared;"));
        Assert.assertTrue(childModel.contains("public static final String GRAPH_SHARED = \"shared\";"));
        Assert.assertFalse(childModel.contains("EntityGraph<GraphRoot>"));
        Assert.assertTrue(new File(result.binOut, "org/graphs/GraphRoot_.class").isFile());
        Assert.assertTrue(new File(result.binOut, "org/graphs/GraphChild_.class").isFile());
    }

    /**
     * The persistence unit is read again in each round, so an entity from XML must not conflict with itself.
     */
    @Test
    public void testEntitiesInOrmXml() throws Exception {
        String oxml = OXML32.replace("</entity-mappings>", """
                <package>org.xml</package>
                <entity class="Root">
                    <named-query name="rootQuery" result-class="Root"><query>select r from Root r</query></named-query>
                    <named-entity-graph name="rootGraph"><named-attribute-node name="id"/></named-entity-graph>
                    <attributes><id name="id"/></attributes>
                </entity>
                <entity class="Sub"/>
                </entity-mappings>""");
        TestFO root = new TestFO("org.xml.Root", "package org.xml; public class Root { int id; }");
        TestFO sub = new TestFO("org.xml.Sub", "package org.xml; @jakarta.persistence.Entity public class Sub extends Root { String name; }");

        Result result = runProject("testEntitiesInOrmXml", getFullJavacOptions(false), Arrays.asList(root, sub), PXML32, oxml);

        Assert.assertTrue("Compilation failed", result.success);
        String rootModel = Files.readString(new File(result.srcOut, "org/xml/Root_.java").toPath());
        Assert.assertTrue(rootModel, rootModel.contains("TypedQueryReference<Root> _rootQuery_;"));
        Assert.assertTrue(rootModel, rootModel.contains("EntityGraph<Root> _rootGraph;"));
        String subModel = Files.readString(new File(result.srcOut, "org/xml/Sub_.java").toPath());
        Assert.assertTrue(subModel, subModel.contains("class Sub_ extends Root_"));
    }

    /**
     * Annotated entity with a cache expiry from eclipselink-orm.xml.
     */
    @Test
    public void testEntityInEclipseLinkOrmXml() throws Exception {
        addMappingFile("testEntityInEclipseLinkOrmXml", "META-INF/eclipselink-orm.xml", ELORM.formatted("""
                <entity name="Address" class="org.elxml.Address" metadata-complete="false">
                    <cache><expiry>1000</expiry></cache>
                </entity>"""));
        String pxml = PXML32.replace("<exclude-unlisted-classes>",
                "<mapping-file>META-INF/eclipselink-orm.xml</mapping-file><exclude-unlisted-classes>");
        TestFO address = new TestFO("org.elxml.Address",
                "package org.elxml; @jakarta.persistence.Entity public class Address { @jakarta.persistence.Id int id; }");

        Result result = runProject("testEntityInEclipseLinkOrmXml", getFullJavacOptions(false), Arrays.asList(address), pxml, OXML32);

        Assert.assertTrue("Compilation failed", result.success);
        Assert.assertTrue("Model file not generated", new File(result.srcOut, "org/elxml/Address_.java").exists());
    }

    /**
     * Attributes from a mapping file for nested classes and for classes which are already compiled.
     */
    @Test
    public void testAttributesInMappingFile() throws Exception {
        String name = "testAttributesInMappingFile";
        addMappingFile(name, "META-INF/attributes.xml", ELORM.formatted("""
                <package>org.attrs</package>
                <entity class="Outer$Nested"><attributes><id name="id"/></attributes></entity>
                <entity class="Compiled"><attributes><id name="id"/></attributes></entity>
                <entity class="Compiled$Other" access="PROPERTY"><attributes><id name="id"/></attributes></entity>
                <embeddable class="Outer$Part"><attributes><basic name="part"/></attributes></embeddable>"""));
        String pxml = PXML32.replace("sample-pu", "attributes-pu")
                .replace("<exclude-unlisted-classes>", "<mapping-file>META-INF/attributes.xml</mapping-file><exclude-unlisted-classes>");

        TestFO compiled = new TestFO("org.attrs.Compiled",
                "package org.attrs; public class Compiled { int id;"
                + " public static class Other { public int getId() { return 0; } public void setId(int id) {} } }");
        compileWithoutProcessor(name, compiled);

        TestFO outer = new TestFO("org.attrs.Outer",
                "package org.attrs; public class Outer { public static class Nested { int id; } public static class Part { int part; } }");
        TestFO entity = new TestFO("org.attrs.User", """
                package org.attrs;
                import jakarta.persistence.*;
                @Entity public class User {
                    @Id int id;
                    @ManyToOne Compiled compiled;
                    @ManyToOne Outer.Nested nested;
                    @Embedded Outer.Part part;
                }""");

        Result result = runProject(name, getFullJavacOptions(false), Arrays.asList(outer, entity), pxml, OXML32);

        Assert.assertTrue("Compilation failed", result.success);
        String model = Files.readString(result.srcOut.toPath().resolve("org/attrs/User_.java"));
        Assert.assertTrue(model, model.contains("SingularAttribute<User, Compiled> compiled"));
        Assert.assertTrue(model, model.contains("SingularAttribute<User, Nested> nested"));
        Assert.assertTrue(model, model.contains("SingularAttribute<User, Part> part"));
    }

    /**
     * A metamodel class only extends the metamodel class of the parent if there is one.
     */
    @Test
    public void testParentWithoutMetamodelClass() throws Exception {
        String name = "testParentWithoutMetamodelClass";
        addMappingFile(name, "META-INF/parents.xml", ELORM.formatted("""
                <package>org.parents</package>
                <mapped-superclass class="Outer$Base"><attributes><id name="id"/></attributes></mapped-superclass>
                <mapped-superclass class="Compiled"><attributes><id name="id"/></attributes></mapped-superclass>
                <mapped-superclass class="Known"><attributes><id name="id"/></attributes></mapped-superclass>"""));
        String pxml = PXML32.replace("sample-pu", "parents-pu")
                .replace("<exclude-unlisted-classes>", "<mapping-file>META-INF/parents.xml</mapping-file><exclude-unlisted-classes>");
        compileWithoutProcessor(name,
                new TestFO("org.parents.Compiled", "package org.parents; public class Compiled { public int id; }"),
                new TestFO("org.parents.Known", "package org.parents; public class Known { public int id; }"),
                new TestFO("org.parents.Known_", "package org.parents; public class Known_ { }"));

        String entity = "package org.parents; import jakarta.persistence.*; @Entity public class %s extends %s { String title; }";
        TestFO outer = new TestFO("org.parents.Outer", """
                package org.parents;
                import jakarta.persistence.*;
                public class Outer {
                    public static class Base { public int id; }
                    @MappedSuperclass public static class Annotated { @Id public int id; }
                }""");
        TestFO parent = new TestFO("org.parents.Parent",
                "package org.parents; import jakarta.persistence.*; @MappedSuperclass public class Parent { @Id int id; }");

        Result result = runProject(name, getFullJavacOptions(false), Arrays.asList(outer, parent,
                new TestFO("org.parents.NestedChild", entity.formatted("NestedChild", "Outer.Base")),
                new TestFO("org.parents.SecondChild", entity.formatted("SecondChild", "Outer.Base")),
                new TestFO("org.parents.AnnotatedChild", entity.formatted("AnnotatedChild", "Outer.Annotated")),
                new TestFO("org.parents.CompiledChild", entity.formatted("CompiledChild", "Compiled")),
                new TestFO("org.parents.KnownChild", entity.formatted("KnownChild", "Known")),
                new TestFO("org.parents.Child", entity.formatted("Child", "Parent"))), pxml, OXML32);

        Assert.assertTrue("Compilation failed", result.success);
        Path models = result.srcOut.toPath().resolve("org/parents");
        for (String[] child : new String[][] {{"NestedChild", " extends org.parents.Outer_.Base_"},
                {"SecondChild", " extends org.parents.Outer_.Base_"}, {"AnnotatedChild", " extends org.parents.Outer_.Annotated_"}, {"CompiledChild", ""}}) {
            String model = Files.readString(models.resolve(child[0] + "_.java"));
            Assert.assertTrue(model, model.contains("class " + child[0] + "_" + child[1] + " {"));
            Assert.assertTrue(model, model.contains("SingularAttribute<" + child[0] + ", String> title"));
        }
        String known = Files.readString(models.resolve("KnownChild_.java"));
        Assert.assertTrue(known, known.contains("class KnownChild_ extends Known_ {"));
        String child = Files.readString(models.resolve("Child_.java"));
        Assert.assertTrue(child, child.contains("class Child_ extends Parent_ {"));
    }

    /**
     * The static factory must not use nested or compiled classes from a previous compilation.
     */
    @Test
    public void testChangedClassesWithStaticFactory() throws Exception {
        compileChangedClasses("testChangedClassesWithStaticFactory1", "id", "id");
        compileChangedClasses("testChangedClassesWithStaticFactory2", "code", "code");

        // The field is gone, but the mapping file still has it.
        RuntimeException e = Assert.assertThrows(RuntimeException.class,
                () -> compileChangedClasses("testChangedClassesWithStaticFactory3", "id", "code"));
        Assert.assertTrue(e.toString(), e.toString().contains("[code]"));
    }

    private void compileChangedClasses(String name, String attribute, String mapping) throws Exception {
        String property = Character.toUpperCase(attribute.charAt(0)) + attribute.substring(1);
        String fields = " { public int %1$s; }".formatted(attribute);
        String methods = " { public int get%1$s() { return 0; } public void set%1$s(int i) {} }".formatted(property);
        addMappingFile(name, "META-INF/changed.xml", ELORM.formatted("""
                <package>org.changed</package>
                <entity class="Outer$Nested"><attributes><id name="$ID"/></attributes></entity>
                <entity class="Outer$Property" access="PROPERTY"><attributes><id name="$ID"/></attributes></entity>
                <entity class="Compiled"><attributes><id name="$ID"/></attributes></entity>
                <entity class="CompiledProperty" access="PROPERTY"><attributes><id name="$ID"/></attributes></entity>""".replace("$ID", mapping)));
        compileWithoutProcessor(name,
                new TestFO("org.changed.Compiled", "package org.changed; public class Compiled" + fields),
                new TestFO("org.changed.CompiledProperty", "package org.changed; public class CompiledProperty" + methods));
        String pxml = PXML32.replace("sample-pu", "changed-pu")
                .replace("<exclude-unlisted-classes>", "<mapping-file>META-INF/changed.xml</mapping-file><exclude-unlisted-classes>");

        Result result = runProject(name, getFullJavacOptions(true), Arrays.asList(
                new TestFO("org.changed.Outer", "package org.changed; public class Outer { public static class Nested" + fields
                        + " public static class Property" + methods + " }"),
                new TestFO("org.changed.User",
                        "package org.changed; @jakarta.persistence.Entity public class User { @jakarta.persistence.Id int id; }")), pxml, OXML32);

        Assert.assertTrue("Compilation failed", result.success);
    }

    /**
     * Only classes which don't exist and don't use virtual access are reported, and each only once.
     */
    @Test
    public void testMissingClassesInMappingFile() throws Exception {
        String pxml = PXML32.replace("sample-pu", "missing-classes-pu")
                .replace("<exclude-unlisted-classes>", "<mapping-file>META-INF/missing.xml</mapping-file><exclude-unlisted-classes>");
        addMappingFile("testMissingClassesInMappingFile", "META-INF/missing.xml", ELORM.formatted("""
                <package>org.missing</package>
                <entity class="Addresss"><cache><expiry>1000</expiry></cache></entity>
                <entity class="Dynamic" access="VIRTUAL">
                    <attributes><id name="id" attribute-type="int"/></attributes>
                </entity>
                <entity class="Outer$Nested"/>
                <mapped-superclass class="NoBase"/>
                <embeddable class="NoPart"/>"""));
        TestFO address = new TestFO("org.missing.Address",
                "package org.missing; @jakarta.persistence.Entity public class Address { @jakarta.persistence.Id int id; }");
        TestFO outer = new TestFO("org.missing.Outer",
                "package org.missing; public class Outer { public static class Nested { int id; } }");

        Result result = runProject("testMissingClassesInMappingFile",
                List.of("-proc:full", "-Aeclipselink.logging.level.processor=WARNING"),
                Arrays.asList(address, outer), pxml, OXML32);

        Assert.assertTrue("Compilation failed", result.success);
        assertMissingClasses(result, "org.missing.Addresss", "org.missing.NoBase", "org.missing.NoPart");

        // The static factory still has the unit from above, but it isn't part of this compilation.
        result = runProject("testMissingClassesInMappingFile2",
                List.of("-proc:full", "-Aeclipselink.logging.level.processor=WARNING"),
                Arrays.asList(address), PXML32.replace("sample-pu", "no-missing-classes-pu"), OXML32);

        Assert.assertTrue("Compilation failed", result.success);
        assertMissingClasses(result);
    }

    private static void assertMissingClasses(Result result, String... expected) {
        List<String> missing = result.messages.stream()
                .filter(m -> m.contains("was not found"))
                .map(m -> m.replaceAll("(?s).*The class (\\S+) from the mapping file META-INF/missing.xml in persistence unit missing-classes-pu .*", "$1"))
                .sorted()
                .toList();
        Assert.assertEquals(List.of(expected), missing);
    }

    @Test
    public void testDuplicateEntityNameInOrmXml() throws Exception {
        String oxml = OXML32.replace("</entity-mappings>",
                "<entity class=\"org.dup.First\" name=\"Same\"/></entity-mappings>");
        TestFO first = new TestFO("org.dup.First", "package org.dup; public class First { int id; }");
        TestFO second = new TestFO("org.dup.Second",
                "package org.dup; @jakarta.persistence.Entity(name = \"Same\") public class Second { @jakarta.persistence.Id int id; }");

        RuntimeException e = Assert.assertThrows(RuntimeException.class, () -> runProject("testDuplicateEntityNameInOrmXml",
                getFullJavacOptions(false), Arrays.asList(first, second), PXML32, oxml));

        Throwable cause = e;
        while (cause != null && !(cause instanceof ValidationException)) {
            cause = cause.getCause();
        }
        Assert.assertNotNull("Unexpected exception: " + e, cause);
        Assert.assertEquals(ValidationException.NON_UNIQUE_ENTITY_NAME, ((ValidationException) cause).getErrorCode());
    }

    /**
     * With the static factory, which is the default, the metadata also outlives a compilation.
     */
    @Test
    public void testCompileAgainWithStaticFactory() throws Exception {
        // Own unit name, because the static factory keeps the unit for the other tests.
        String pxml = PXML32.replace("sample-pu", "compile-again-pu");
        String source = """
                package org.again;
                import jakarta.persistence.*;
                @Entity(name = "$NAME")
                @NamedQuery(name = "again", query = "$QUERY", resultClass = Again.class)
                @NamedEntityGraph(name = "againGraph")
                @SqlResultSetMapping(name = "againMapping")
                public class Again extends Base {
                }
                """;
        TestFO base = new TestFO("org.again.Base", """
                package org.again;
                import jakarta.persistence.*;
                @MappedSuperclass
                @NamedQuery(name = "base", query = "select a from Again a", resultClass = Again.class)
                public class Base { @Id int id; }
                """);
        for (int i = 0; i < 3; i++) {
            // The second compilation has no changes, the third one has a new entity name and query.
            TestFO again = new TestFO("org.again.Again", source
                    .replace("$NAME", i < 2 ? "First" : "Second")
                    .replace("$QUERY", i < 2 ? "select a from First a" : "select a from Second a"));

            Result result = runProject("testCompileAgainWithStaticFactory" + i, getFullJavacOptions(true),
                    Arrays.asList(base, again), pxml, OXML32);

            Assert.assertTrue("Compilation failed", result.success);
            String model = Files.readString(new File(result.srcOut, "org/again/Again_.java").toPath());
            Assert.assertTrue(model, model.contains("TypedQueryReference<Again> _again_;"));
            Assert.assertTrue(model, model.contains("EntityGraph<Again> _againGraph;"));
            Assert.assertTrue(model, model.contains("MAPPING_AGAIN_MAPPING"));
            String baseModel = Files.readString(new File(result.srcOut, "org/again/Base_.java").toPath());
            Assert.assertTrue(baseModel, baseModel.contains("TypedQueryReference<Again> _base_;"));
        }
    }

    @Test
    public void testArrayOfTypeVariable() throws Exception {
        TestFO fields = new TestFO("org.arrays.Fields", """
                package org.arrays;
                import jakarta.persistence.*;
                import java.io.Serializable;
                import java.util.List;
                @MappedSuperclass
                public class Fields<T, N extends Number, V extends N, C extends Comparable<C>, S extends Number & Serializable, L extends List<String>> {
                    T[] any; N[] number; V[] variable; C[] comparable; S[] several; L[] list; T[][] nested; String[] plain;
                }
                """);
        TestFO properties = new TestFO("org.arrays.Properties", """
                package org.arrays;
                import jakarta.persistence.*;
                import java.util.List;
                @MappedSuperclass
                @Access(AccessType.PROPERTY)
                public class Properties<T, N extends Number> {
                    @Transient private T[] any; @Transient private N[][] number; @Transient private List<String>[] lists;
                    public T[] getAny() { return any; }
                    public void setAny(T[] any) { this.any = any; }
                    public N[][] getNumber() { return number; }
                    public void setNumber(N[][] number) { this.number = number; }
                    public List<String>[] getLists() { return lists; }
                    public void setLists(List<String>[] lists) { this.lists = lists; }
                }
                """);
        Result result = runProject("arrayOfTypeVariable", getFullJavacOptions(), List.of(fields, properties), PXML32, OXML32);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        String prefix = "public static volatile SingularAttribute";
        Assert.assertEquals(List.of("<Fields, Comparable[]> comparable", "<Fields, List[]> list", "<Fields, Number[]> number",
                "<Fields, Number[]> several", "<Fields, Number[]> variable", "<Fields, Object[]> any", "<Fields, Object[][]> nested",
                "<Fields, String[]> plain"), getFields(result, "org/arrays/Fields", prefix));
        Assert.assertEquals(List.of("<Properties, List[]> lists", "<Properties, Number[][]> number", "<Properties, Object[]> any"),
                getFields(result, "org/arrays/Properties", prefix));
    }

    @Test
    public void testTypesWithSameSimpleName() throws Exception {
        TestFO integer = new TestFO("org.other.Integer", "package org.other; public class Integer implements java.io.Serializable {}");
        TestFO entity = new TestFO("org.types.Types", """
                package org.types;
                import jakarta.persistence.*;
                @Entity
                @NamedQuery(name = "times", query = "SELECT t.time FROM Types t", resultClass = java.sql.Time.class)
                public class Types {
                    @Id int id;
                    java.util.Date date;
                    java.sql.Date[] dates;
                    java.sql.Date[][] nested;
                    java.lang.ref.WeakReference reference;
                    java.lang.ref.SoftReference[] references;
                    Thread.State[] states;
                    Integer number;
                    org.other.Integer[] numbers;
                    org.other.Time[] time;
                }
                """);
        TestFO time = new TestFO("org.other.Time", "package org.other; public class Time implements java.io.Serializable {}");
        Result result = runProject("typesWithSameSimpleName", getFullJavacOptions(), List.of(entity, integer, time), PXML32, OXML32);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Map<String, String> types = getFieldTypes(result, "org.types.Types_");
        Map.of("date", "java.util.Date", "dates", "java.sql.Date[]", "nested", "java.sql.Date[][]",
                "reference", "java.lang.ref.WeakReference", "references", "java.lang.ref.SoftReference[]",
                "states", "java.lang.Thread$State[]", "number", "java.lang.Integer", "numbers", "org.other.Integer[]",
                "time", "org.other.Time[]").forEach((name, type) -> Assert.assertEquals(
                        "jakarta.persistence.metamodel.SingularAttribute<org.types.Types, " + type + ">", types.get(name)));
        Assert.assertEquals("jakarta.persistence.TypedQueryReference<java.sql.Time>", types.get("_times_"));
    }

    @Test
    public void testReferenceNames() throws Exception {
        TestFO entity = new TestFO("org.names.References", """
                package org.names;
                import jakarta.persistence.*;
                @Entity
                @NamedQuery(name = "1view", query = "SELECT r FROM References r", resultClass = References.class)
                @NamedQuery(name = "2view", query = "SELECT r.id FROM References r", resultClass = Integer.class)
                @NamedQuery(name = "-all.\uD842\uDFB7", query = "SELECT r FROM References r", resultClass = References.class)
                @NamedEntityGraph(name = "1view")
                @NamedEntityGraph(name = "2view")
                public class References { @Id int id; }
                """);
        Result result = runProject("referenceNames", getFullJavacOptions(), List.of(entity), PXML32, OXML32);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Map<String, String> types = getFieldTypes(result, "org.names.References_");
        String query = "jakarta.persistence.TypedQueryReference<";
        Assert.assertEquals(query + "org.names.References>", types.get("_1view_"));
        Assert.assertEquals(query + "java.lang.Integer>", types.get("_2view_"));
        Assert.assertEquals(query + "org.names.References>", types.get("__all_\uD842\uDFB7_"));
        Assert.assertEquals("jakarta.persistence.EntityGraph<org.names.References>", types.get("_1view"));
        Assert.assertEquals("jakarta.persistence.EntityGraph<org.names.References>", types.get("_2view"));
    }

    /**
     * The metamodel class of a nested class is nested in the same way.
     */
    @Test
    public void testNestedClasses() throws Exception {
        TestFO container = new TestFO("org.nested.Container", """
                package org.nested;
                import jakarta.persistence.*;
                public final class Container {
                    @MappedSuperclass public abstract static class Base { @Id int id; }
                    @Embeddable public record Key(int number, String code) { }
                    @Entity protected static class Customer extends Base {
                        String name; @Embedded Key key;
                        @Entity static class Key2 { @EmbeddedId Key key; @ManyToOne Customer customer; }
                    }
                    public static class NotManaged { }
                    @Entity private static class Hidden extends Base { @Embeddable static class Part { int part; } }
                }
                """);
        // The nested classes of both have the same name, and the superclass is nested.
        TestFO order = new TestFO("org.nested.Order", """
                package org.nested;
                import jakarta.persistence.*;
                import java.util.*;
                @Entity
                @NamedQuery(name = "all", query = "select o from Order o", resultClass = Order.class)
                public class Order extends Container.Base {
                    @ManyToOne Container.Customer customer; @Embedded Key key; @OneToMany List<Item> items;
                    @Embeddable public static class Key { String text; @Embedded Container.Key other; }
                    @Entity @NamedEntityGraph(name = "graph") public static class Item extends Container.Base { @ManyToOne Order order; }
                }
                """);
        TestFO model = new TestFO("org.nested.Model", """
                package org.nested;
                import jakarta.persistence.*;
                interface Model {
                    @Entity class InInterface { @Id int id; }
                    enum InEnum { A; @Entity static class Deep extends InInterface { boolean flag; } }
                }
                """);
        Result result = runProject("nestedClasses", getFullJavacOptions(), List.of(container, order, model), PXML32, OXML32);
        Assert.assertTrue("Compilation failed", result.success);

        Assert.assertEquals(List.of("abstract static class Base_ {", "class Container_ {", "static class Customer_ extends org.nested.Container_.Base_ {",
                "static class Key2_ {", "static final class Key_ {"), getClasses(result, "org/nested/Container"));
        Assert.assertEquals(List.of("EmbeddableType<Key> class_", "EntityType<Customer> class_", "EntityType<Key2> class_",
                "MappedSuperclassType<Base> class_", "SingularAttribute<Base, Integer> id",
                "SingularAttribute<Customer, Key> key", "SingularAttribute<Customer, String> name",
                "SingularAttribute<Key, Integer> number", "SingularAttribute<Key, String> code",
                "SingularAttribute<Key2, Customer> customer", "SingularAttribute<Key2, Key> key"),
                getFields(result, "org/nested/Container", "public static volatile "));
        Assert.assertEquals(List.of("class Order_ extends org.nested.Container_.Base_ {", "static class Item_ extends org.nested.Container_.Base_ {",
                "static class Key_ {"), getClasses(result, "org/nested/Order"));
        Assert.assertEquals(List.of("EmbeddableType<Key> class_", "EntityGraph<Item> _graph", "EntityType<Item> class_",
                "EntityType<Order> class_", "ListAttribute<Order, Item> items",
                "SingularAttribute<Item, Order> order", "SingularAttribute<Key, String> text",
                "SingularAttribute<Key, org.nested.Container.Key> other",
                "SingularAttribute<Order, Customer> customer", "SingularAttribute<Order, Key> key",
                "TypedQueryReference<Order> _all_"), getFields(result, "org/nested/Order", "public static volatile "));
        Assert.assertEquals(List.of("class Model_ {", "static class Deep_ extends org.nested.Model_.InInterface_ {", "static class InEnum_ {",
                "static class InInterface_ {"), getClasses(result, "org/nested/Model"));
    }

    /**
     * The persistence unit has the binary names of the classes.
     */
    @Test
    public void testNestedClassesOfUnit() throws Exception {
        String pxml = PXML32.replace("<exclude-unlisted-classes>false</exclude-unlisted-classes>", """
                <class>org.nested.Outer$Listed</class><class>org.nested.Outer</class>
                <exclude-unlisted-classes>true</exclude-unlisted-classes>
                <properties><property name="eclipselink.canonicalmodel.subpackage" value="meta"/>
                <property name="eclipselink.canonicalmodel.prefix" value="Q"/></properties>
                """);
        Assert.assertNotEquals(PXML32, pxml);
        TestFO outer = new TestFO("org.nested.Outer", """
                package org.nested;
                import jakarta.persistence.*;
                @Entity public class Outer {
                    @Id int id;
                    @Entity public static class Listed extends Outer { String name; }
                    @Entity public static class Unlisted { @Id int id; }
                }
                """);
        Result result = runProject("nestedClassesOfUnit", getFullJavacOptions(), List.of(outer), pxml, OXML32);
        Assert.assertTrue("Compilation failed", result.success);
        String model = Files.readString(result.srcOut.toPath().resolve("org/nested/meta/QOuter.java"));
        Assert.assertTrue(model, model.contains("public static class QListed extends org.nested.meta.QOuter {"));
        Assert.assertFalse(model, model.contains("Unlisted"));
    }

    @Test
    public void testNestedClassInUnnamedPackage() throws Exception {
        TestFO outer = new TestFO("Outer", """
                import jakarta.persistence.*;
                public class Outer { @Entity public static class Nested { @Id int id; @ManyToOne Nested other; } }
                """);
        Result result = runProject("nestedClassInUnnamedPackage", getFullJavacOptions(), List.of(outer), PXML32, OXML32);
        Assert.assertTrue("Compilation failed", result.success);
        Assert.assertEquals(List.of("EntityType<Outer.Nested> class_", "SingularAttribute<Outer.Nested, Integer> id",
                "SingularAttribute<Outer.Nested, Outer.Nested> other"), getFields(result, "Outer", "public static volatile "));
    }

    /**
     * The metamodel class can't refer to a private type. A $ may be a part of the name of a type.
     */
    @Test
    public void testAttributeTypes() throws Exception {
        String body = """
                    @Id int id;
                    private enum State { ON }
                    private State state; State[] states;
                    @ElementCollection List<State> list; @ElementCollection Map<State, String> map;
                    public enum My$State { ON }
                    My$State other; @Embedded My$Part part;
                    @Embeddable public static class My$Part { String text; }
                """;
        TestFO top = new TestFO("org.types.Top", """
                package org.types;
                import jakarta.persistence.*;
                import java.util.*;
                @Entity public class Top {
                %s}
                """.formatted(body));
        TestFO outer = new TestFO("org.types.Outer", """
                package org.types;
                import jakarta.persistence.*;
                import java.util.*;
                public class Outer { @Entity public static class Nested {
                %s} }
                """.formatted(body));
        Result result = runProject("attributeTypes", getFullJavacOptions(), List.of(top, outer), PXML32, OXML32);
        Assert.assertTrue("Compilation failed", result.success);
        for (String[] entity : new String[][] {{"org/types/Top", "Top"}, {"org/types/Outer", "Nested"}}) {
            Assert.assertEquals(Stream.of("EmbeddableType<My$Part> class_", "EntityType<%s> class_", "ListAttribute<%s, ? extends Object> list",
                    "MapAttribute<%s, ? extends Object, String> map", "SingularAttribute<My$Part, String> text",
                    "SingularAttribute<%s, ? extends Object> state", "SingularAttribute<%s, ? extends Object[]> states",
                    "SingularAttribute<%s, Integer> id", "SingularAttribute<%s, My$Part> part", "SingularAttribute<%s, My$State> other")
                    .map(field -> field.formatted(entity[1])).sorted().toList(), getFields(result, entity[0], "public static volatile "));
        }
    }

    /**
     * The compiler reports a class it can not find, the processor must not fail.
     */
    @Test
    public void testUnresolvedClasses() throws Exception {
        TestFO entity = getEntityWithMissingClasses();
        Result result = runProject("unresolvedClasses", getFullJavacOptions(), List.of(entity), PXML32, OXML32);
        Assert.assertFalse("The class is missing", result.success);
        // One error for each use, and none in the metamodel class.
        Assert.assertEquals(String.join("\n", result.messages), 7, result.messages.size());
        Assert.assertTrue(String.join("\n", result.messages), result.messages.stream()
                .allMatch(message -> message.contains("Missing") && !message.contains("Order_")));
        verifyMissingClasses(result);
    }

    /**
     * Another processor may generate the missing class, but the metamodel class is generated before that.
     */
    @Test
    public void testClassGeneratedInLaterRound() throws Exception {
        TestFO entity = getEntityWithMissingClasses();
        Result result = runProject("classGeneratedInLaterRound", getFullJavacOptions(), List.of(entity), PXML32, OXML32,
                new ClassGenerator("org.unresolved.Missing", """
                        package org.unresolved;
                        import jakarta.persistence.*;
                        @Entity public class Missing { @Id int id; }
                        """));
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        verifyMissingClasses(result);
        Assert.assertEquals(List.of("EntityType<Missing> class_", "SingularAttribute<Missing, Integer> id"),
                getFields(result, "org/unresolved/Missing", "public static volatile "));
    }

    private static TestFO getEntityWithMissingClasses() {
        return new TestFO("org.unresolved.Order", """
                package org.unresolved;
                import jakarta.persistence.*;
                import java.util.*;
                @Entity
                @EntityListeners({Missing.class})
                @NamedQuery(name = "one", query = "SELECT o FROM Order o", resultClass = Missing.class)
                @NamedNativeQuery(name = "two", query = "SELECT 1", resultClass = Missing[].class)
                public class Order {
                    @Id int id;
                    @OneToMany(targetEntity = Missing.class) List list;
                    @ManyToOne(targetEntity = Missing.class) Object object;
                    @ElementCollection(targetClass = String.class) @MapKeyClass(Missing.class) Map map;
                    @ManyToOne Missing missing;
                }
                """);
    }

    private static void verifyMissingClasses(Result result) throws IOException {
        Assert.assertEquals(List.of("EntityType<Order> class_", "ListAttribute<Order, ? extends Object> list",
                "MapAttribute<Order, ? extends Object, String> map", "SingularAttribute<Order, ? extends Object> missing",
                "SingularAttribute<Order, ? extends Object> object", "SingularAttribute<Order, Integer> id",
                "TypedQueryReference<? extends Object> _one_", "TypedQueryReference<? extends Object> _two_"),
                getFields(result, "org/unresolved/Order", "public static volatile "));
    }

    /**
     * The same as {@link #testUnresolvedClasses}, for a class which is not accessible and for constants.
     */
    @Test
    public void testUnresolvedAnnotationValues() throws Exception {
        TestFO entity = new TestFO("org.unresolved.Values", """
                package org.unresolved;
                import jakarta.persistence.*;
                @Entity
                @NamedQuery(name = "row", query = "SELECT v.id FROM Values v", resultClass = Values.Row.class)
                public class Values {
                    private static class Row { }
                    @Id int id;
                    @Basic(optional = Missing.OPTIONAL) @Column(name = Missing.NAME, length = Missing.LENGTH) String text;
                }
                """);
        Result result = runProject("unresolvedAnnotationValues", getFullJavacOptions(), List.of(entity), PXML32, OXML32);
        Assert.assertFalse("The values are missing", result.success);
        Assert.assertEquals(String.join("\n", result.messages), 4, result.messages.size());
        Assert.assertEquals(List.of("EntityType<Values> class_", "SingularAttribute<Values, Integer> id",
                "SingularAttribute<Values, String> text", "TypedQueryReference<? extends Object> _row_"),
                getFields(result, "org/unresolved/Values", "public static volatile "));
    }

    /**
     * The name of an unknown class with type arguments depends on the version of the compiler.
     */
    @Test
    public void testUnresolvedTypeArguments() throws Exception {
        TestFO entity = getEntityWithMissingTypeArguments();
        Result result = runProject("unresolvedTypeArguments", getFullJavacOptions(), List.of(entity), PXML32, OXML32);
        Assert.assertFalse("The class is missing", result.success);
        // One error for each use, then the ones for the two attributes with the class in the metamodel class.
        Assert.assertEquals(String.join("\n", result.messages), 12, result.messages.size());
        Assert.assertTrue(String.join("\n", result.messages), result.messages.stream().allMatch(message -> message.contains("Missing")));
        Assert.assertTrue(String.join("\n", result.messages), result.messages.stream().limit(10).noneMatch(message -> message.contains("Bounds_")));
        verifyMissingTypeArguments(result);

        result = runProject("typeArgumentsGeneratedInLaterRound", getFullJavacOptions(), List.of(entity), PXML32, OXML32,
                new ClassGenerator("org.unresolved.Missing", "package org.unresolved; public class Missing<T> { }"));
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        verifyMissingTypeArguments(result);
    }

    private static TestFO getEntityWithMissingTypeArguments() {
        return new TestFO("org.unresolved.Bounds", """
                package org.unresolved;
                import jakarta.persistence.*;
                import java.util.*;
                @Entity public class Bounds {
                    @Id int id;
                    @ElementCollection List<? extends Missing<String>> upper;
                    @ElementCollection List<? super Missing<String>> lower;
                    @ElementCollection List<? extends Missing> raw;
                    @ElementCollection List<? extends Missing<String>[]> arrays;
                    @ElementCollection List<Missing<String>> list;
                    @ElementCollection List<Missing<String>[]> listOfArrays;
                    @ElementCollection Map<? extends Missing<String>, String> map;
                    Missing<String>[] array;
                    Missing[] rawArray;
                    @ElementCollection List<Missing[]> listOfRawArrays;
                }
                """);
    }

    private static void verifyMissingTypeArguments(Result result) throws IOException {
        Assert.assertEquals(List.of("EntityType<Bounds> class_", "ListAttribute<Bounds, ? extends Object> list",
                "ListAttribute<Bounds, ? extends Object> lower", "ListAttribute<Bounds, ? extends Object> raw",
                "ListAttribute<Bounds, ? extends Object> upper", "ListAttribute<Bounds, ? extends Object[]> arrays",
                "ListAttribute<Bounds, Missing[]> listOfRawArrays", "ListAttribute<Bounds, Object[]> listOfArrays", "MapAttribute<Bounds, ? extends Object, String> map",
                "SingularAttribute<Bounds, Integer> id", "SingularAttribute<Bounds, Missing[]> rawArray", "SingularAttribute<Bounds, Object[]> array"),
                getFields(result, "org/unresolved/Bounds", "public static volatile "));
    }

    /**
     * The class is not known where the metamodel class is generated, but the compiler knows it at the end.
     */
    @Test
    public void testArrayOfClassGeneratedInOtherPackage() throws Exception {
        String fields = "Missing[] array; @ElementCollection List<Missing[]> list; @ElementCollection List<? extends Missing[]> wildcard;";
        List<String> expected = List.of("EntityType<Arrays> class_", "ListAttribute<Arrays, ? extends Missing[]> wildcard",
                "ListAttribute<Arrays, Missing[]> list", "SingularAttribute<Arrays, Integer> id", "SingularAttribute<Arrays, Missing[]> array");
        // The compiler ignores the imports in the comments.
        verifyArrays("arrayImport", "/* import org.other.Missing; */ // import org.other.Missing;\nimport org.generated . Missing;", fields,
                "org.generated.Missing", PXML32, expected);
        verifyArrays("arrayImportOnDemand", "import org.generated.*;", fields, "org.generated.Missing", PXML32, expected);
        verifyArrays("arrayQualified", "", fields.replace("Missing", "org.generated.Missing"), "org.generated.Missing", PXML32,
                expected.stream().map(field -> field.replace("Missing", "org.generated.Missing")).toList());
        verifyArrays("arrayNestedImport", "import org.generated.Missing;", fields.replace("Missing", "Missing.Inner"), "org.generated.Missing", PXML32,
                expected.stream().map(field -> field.replace("Missing", "Missing.Inner")).toList());
    }

    /**
     * The attributes keep the type which a caller of the criteria API uses.
     */
    @Test
    public void testArrayOfClassGeneratedInSamePackage() throws Exception {
        String fields = "Missing[] array; Missing[][] matrix; Missing.Inner[] nested; @ElementCollection List<Missing[]> list;";
        List<String> expected = List.of("EntityType<Arrays> class_", "ListAttribute<Arrays, Missing[]> list", "SingularAttribute<Arrays, Integer> id",
                "SingularAttribute<Arrays, Missing.Inner[]> nested", "SingularAttribute<Arrays, Missing[]> array", "SingularAttribute<Arrays, Missing[][]> matrix");
        verifyArrays("arraySamePackage", "", fields, "org.unresolved.Missing", PXML32, expected);
        // The class of the same package has precedence.
        verifyArrays("arraySamePackageOnDemand", "import java.lang.annotation.*;", fields, "org.unresolved.Missing", PXML32, expected);
    }

    /**
     * Two classes of the entity have the same simple name, only one of them can be imported.
     */
    @Test
    public void testArrayOfGeneratedClassWithNameClash() throws Exception {
        verifyArrays("arrayNameClash", "", "java.sql.Date a; Date[] b;", "org.unresolved.Date", PXML32,
                List.of("EntityType<Arrays> class_", "SingularAttribute<Arrays, Date> a", "SingularAttribute<Arrays, Integer> id", "SingularAttribute<Arrays, Object[]> b"));
        verifyArrays("arrayNameClash2", "", "Date[] a; java.sql.Date b;", "org.unresolved.Date", PXML32,
                List.of("EntityType<Arrays> class_", "SingularAttribute<Arrays, Date[]> a", "SingularAttribute<Arrays, Integer> id", "SingularAttribute<Arrays, java.sql.Date> b"));
    }

    /**
     * A class of the package of the entity may not be accessible from the package of the metamodel class.
     */
    @Test
    public void testArrayOfGeneratedClassWithOtherCanonicalPackage() throws Exception {
        String pxml = PXML32.replace("<properties>", "<properties><property name=\"eclipselink.canonicalmodel.subpackage\" value=\"sub\"/>");
        Assert.assertNotEquals(PXML32, pxml);
        verifyArrays("arraySubpackage", "", "Missing[] array;", "org.unresolved.Missing", pxml,
                List.of("EntityType<Arrays> class_", "SingularAttribute<Arrays, Integer> id", "SingularAttribute<Arrays, Object[]> array"));
        verifyArrays("arraySubpackageImport", "import org.generated.Missing;", "Missing[] array;", "org.generated.Missing", pxml,
                List.of("EntityType<Arrays> class_", "SingularAttribute<Arrays, Integer> id", "SingularAttribute<Arrays, Missing[]> array"));
    }

    private void verifyArrays(String name, String imports, String fields, String generatedClass, String pxml, List<String> expected) throws Exception {
        TestFO entity = new TestFO("org.unresolved.Arrays", """
                package org.unresolved;
                import jakarta.persistence.*;
                import java.util.List;
                %s
                @Entity public class Arrays { @Id int id; %s }
                """.formatted(imports, fields));
        int dot = generatedClass.lastIndexOf('.');
        String code = "package %s; public class %s implements java.io.Serializable { public static class Inner implements java.io.Serializable { } }"
                .formatted(generatedClass.substring(0, dot), generatedClass.substring(dot + 1));
        Result result = runProject(name, getFullJavacOptions(), List.of(entity), pxml, OXML32, new ClassGenerator(generatedClass, code));
        Assert.assertTrue(name + "\n" + String.join("\n", result.messages), result.success);
        String metamodel = pxml.equals(PXML32) ? "org/unresolved/Arrays" : "org/unresolved/sub/Arrays";
        Assert.assertEquals(name, expected, getFields(result, metamodel, "public static volatile "));
    }

    /**
     * An element collection needs a type.
     */
    @Test
    public void testUnboundedWildcard() {
        TestFO entity = new TestFO("org.wildcards.Unbounded", """
                package org.wildcards;
                import jakarta.persistence.*;
                import java.util.*;
                @Entity public class Unbounded { @Id int id; @ElementCollection List<?> list; }
                """);
        RuntimeException exception = Assert.assertThrows(RuntimeException.class,
                () -> runProject("unboundedWildcard", getFullJavacOptions(), List.of(entity), PXML32, OXML32));
        Assert.assertTrue(exception.toString(), exception.toString().contains("EclipseLink-7310"));
    }

    /**
     * The Eclipse compiler runs the processor also for unresolved enum constants, javac doesn't. It passes them as a
     * string, like any other unresolved value.
     */
    @Test
    public void testUnresolvedEnumConstantInArray() throws Exception {
        TestFO entity = new TestFO("org.unresolved.Node", """
                package org.unresolved;
                import jakarta.persistence.*;
                import java.util.*;
                @Entity public class Node {
                    @Id int id;
                    @OneToMany(cascade = {CascadeType.PERSIST, CascadeType.MERGE}) List<Node> nodes;
                }
                """);
        // The first cascade type is not resolved.
        AnnotationValue unresolved = proxy(AnnotationValue.class, (proxy, method, args) ->
                ((AnnotationValueVisitor<?, Object>) args[0]).visitString("MISSING", args[1]));
        CanonicalModelProcessor processor = new CanonicalModelProcessor() {
            @Override
            public synchronized void init(ProcessingEnvironment environment) {
                Elements elements = proxy(Elements.class, (proxy, method, args) -> {
                    Object result = method.invoke(environment.getElementUtils(), args);
                    if (method.getName().equals("getElementValuesWithDefaults")) {
                        Map<Object, Object> values = new LinkedHashMap<>((Map<?, ?>) result);
                        values.replaceAll((key, value) -> {
                            if (!key.toString().equals("cascade()")) {
                                return value;
                            }
                            List<AnnotationValue> constants = new ArrayList<>((List<AnnotationValue>) ((AnnotationValue) value).getValue());
                            constants.set(0, unresolved);
                            return proxy(AnnotationValue.class, (p, m, arguments) ->
                                    ((AnnotationValueVisitor<?, Object>) arguments[0]).visitArray(constants, arguments[1]));
                        });
                        return values;
                    }
                    return result;
                });
                super.init(proxy(ProcessingEnvironment.class, (proxy, method, args) ->
                        method.getName().equals("getElementUtils") ? elements : method.invoke(environment, args)));
            }
        };
        Result result = runProject("unresolvedEnumConstantInArray", getFullJavacOptions(), List.of(entity), PXML32, OXML32, processor);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(List.of("EntityType<Node> class_", "ListAttribute<Node, Node> nodes", "SingularAttribute<Node, Integer> id"),
                getFields(result, "org/unresolved/Node", "public static volatile "));
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(TestProcessor.class.getClassLoader(), new Class<?>[] {type}, handler));
    }

    /**
     * Annotations on a type are not a part of its name.
     */
    @Test
    public void testAnnotatedTypeArguments() throws Exception {
        TestFO entity = new TestFO("org.wildcards.Annotated", """
                package org.wildcards;
                import jakarta.persistence.*;
                import java.lang.annotation.*;
                import java.util.*;
                @Entity public class Annotated<T extends Number> {
                    @Target(ElementType.TYPE_USE) @interface Use { String value() default ""; }
                    @Id int id;
                    @ElementCollection List<? extends @Use("a b") Integer> upper;
                    @ElementCollection List<? super java.util.@Use Date> lower;
                    @ElementCollection List<@Use("a b") String @Use []> arrays;
                    @ElementCollection List<? extends T> variable;
                }
                """);
        Result result = runProject("annotatedTypeArguments", getFullJavacOptions(), List.of(entity), PXML32, OXML32);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(List.of("EntityType<Annotated> class_", "ListAttribute<Annotated, ? extends Integer> upper",
                "ListAttribute<Annotated, ? extends Number> variable", "ListAttribute<Annotated, ? super Date> lower",
                "ListAttribute<Annotated, String[]> arrays", "SingularAttribute<Annotated, Integer> id"),
                getFields(result, "org/wildcards/Annotated", "public static volatile "));
    }

    @Test
    public void testWildcardTypes() throws Exception {
        TestFO entity = new TestFO("org.wildcards.Item", """
                package org.wildcards;
                import jakarta.persistence.*;
                import java.math.BigDecimal;
                import java.util.*;
                @Entity public class Item {
                    @Id int id;
                    private enum State { ON }
                    @OneToMany List<? extends Item> items;
                    @ElementCollection List<? extends BigDecimal> upper;
                    @ElementCollection List<? super Integer> lower;
                    @ElementCollection List<? extends Comparable<String>> generic;
                    @ElementCollection Map<String, ? extends Map<String, List<BigDecimal>>> nested;
                    @ElementCollection Set<? extends Set<String>[]> arrays;
                    @ElementCollection List<Set<String>[]> genericArrays;
                    @ElementCollection List<? extends State> states;
                }
                """);
        Result result = runProject("wildcardTypes", getFullJavacOptions(), List.of(entity), PXML32, OXML32);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(List.of("EntityType<Item> class_", "ListAttribute<Item, ? extends BigDecimal> upper",
                "ListAttribute<Item, ? extends Comparable> generic", "ListAttribute<Item, ? extends Item> items",
                "ListAttribute<Item, ? extends Object> states", "ListAttribute<Item, ? super Integer> lower",
                "ListAttribute<Item, Set[]> genericArrays", "MapAttribute<Item, String, ? extends Map> nested",
                "SetAttribute<Item, ? extends Set[]> arrays", "SingularAttribute<Item, Integer> id"),
                getFields(result, "org/wildcards/Item", "public static volatile "));
    }

    /**
     * The metamodel classes in another package can refer to public classes only.
     */
    @Test
    public void testClassesNotAccessibleFromSubpackage() throws Exception {
        String pxml = PXML32.replace("</exclude-unlisted-classes>", """
                </exclude-unlisted-classes>
                <properties><property name="eclipselink.canonicalmodel.subpackage" value="meta"/></properties>
                """);
        Assert.assertNotEquals(PXML32, pxml);
        TestFO base = new TestFO("org.access.Base", """
                package org.access;
                import jakarta.persistence.*;
                @MappedSuperclass class Base { @Id int id; }
                """);
        TestFO outer = new TestFO("org.access.Outer", """
                package org.access;
                import jakarta.persistence.*;
                @Entity
                @NamedQuery(name = "all", query = "select o.id from Outer o", resultClass = Outer.Row.class)
                public class Outer extends Base {
                    enum State { ON }
                    State state; @ManyToOne Item item;
                    static class Row { }
                    @Entity static class Item { @Id int id; @Embeddable public static class Part { String text; } }
                    @Entity public static class Child extends Item { String name; }
                }
                """);
        Result result = runProject("classesNotAccessibleFromSubpackage", getFullJavacOptions(), List.of(base, outer), pxml, OXML32);
        Assert.assertTrue("Compilation failed", result.success);
        Assert.assertEquals(List.of("class Outer_ {", "static class Child_ {"), getClasses(result, "org/access/meta/Outer"));
        Assert.assertEquals(List.of("EntityType<Child> class_", "EntityType<Outer> class_", "SingularAttribute<Child, String> name",
                "SingularAttribute<Outer, ? extends Object> item", "SingularAttribute<Outer, ? extends Object> state",
                "TypedQueryReference<? extends Object> _all_"), getFields(result, "org/access/meta/Outer", "public static volatile "));
        Assert.assertFalse(new File(result.srcOut, "org/access/meta/Base_.java").exists());
        for (String cls : List.of("org.access.Base", "org.access.Outer.Item", "org.access.Outer.Item.Part")) {
            Assert.assertEquals(cls, 1, result.messages.stream().filter(message -> message.contains("The class [" + cls + "] has no metamodel class")).count());
        }
    }

    /**
     * A subclass in another package can inherit from a protected class, and from a public one in a class which isn't public.
     */
    @Test
    public void testNestedParentInOtherPackage() throws Exception {
        TestFO outer = new TestFO("org.parent.Outer", """
                package org.parent;
                import jakarta.persistence.*;
                public class Outer extends Hidden {
                    @MappedSuperclass protected static class Base { @Id protected int id; }
                }
                """);
        TestFO hidden = new TestFO("org.parent.Hidden", """
                package org.parent;
                import jakarta.persistence.*;
                class Hidden {
                    static class Inner { @MappedSuperclass public static class Deep { @Id protected int deepId; } }
                    @MappedSuperclass public static class PublicBase extends Inner.Deep { protected int number; }
                }
                """);
        TestFO other = new TestFO("org.child.Other", """
                package org.child;
                import jakarta.persistence.*;
                public class Other extends org.parent.Outer {
                    @Entity public static class Child extends Base { String name; }
                    @Entity public static class PublicChild extends PublicBase { String name; }
                }
                """);
        // The inherited attributes can be used.
        TestFO user = new TestFO("org.user.User", """
                package org.user;
                class User { Object[] attributes = { org.child.Other_.Child_.id, org.child.Other_.PublicChild_.number, org.child.Other_.PublicChild_.deepId }; }
                """);
        Result result = runProject("nestedParentInOtherPackage", getFullJavacOptions(), List.of(outer, hidden, other, user), PXML32, OXML32);
        Assert.assertTrue("Compilation failed", result.success);
        Assert.assertEquals(List.of("class Other_ {", "static class Child_ extends org.parent.Outer_.Base_ {",
                "static class PublicChild_ extends org.parent.Hidden_.PublicBase_ {"), getClasses(result, "org/child/Other"));
    }

    /**
     * The metamodel classes of an outer and a nested class are in different packages.
     */
    @Test
    public void testNestedClassOfOtherUnit() throws Exception {
        int start = PXML32.indexOf("<persistence-unit ");
        int end = PXML32.indexOf("</persistence>");
        String unit = PXML32.substring(start, end).replace("<exclude-unlisted-classes>false</exclude-unlisted-classes>", """
                <class>org.units.%s</class><exclude-unlisted-classes>true</exclude-unlisted-classes>
                """);
        String pxml = PXML32.substring(0, start)
                + unit.formatted("Outer").replace("sample-pu", "outer-pu").replace("<properties>", """
                        <properties><property name="eclipselink.canonicalmodel.subpackage" value="meta"/>""")
                + unit.formatted("Outer$Item").replace("sample-pu", "item-pu")
                + PXML32.substring(end);
        TestFO outer = new TestFO("org.units.Outer", """
                package org.units;
                import jakarta.persistence.*;
                @Entity public class Outer {
                    @Id int id;
                    @Entity static class Item { @Id int id; }
                }
                """);
        Result result = runProject("nestedClassOfOtherUnit", getFullJavacOptions(), List.of(outer), pxml, OXML32);
        Assert.assertTrue("Compilation failed", result.success);
        Assert.assertEquals(List.of("class Outer_ {"), getClasses(result, "org/units/meta/Outer"));
        Assert.assertEquals(List.of("EntityType<Outer> class_", "SingularAttribute<Outer, Integer> id"),
                getFields(result, "org/units/meta/Outer", "public static volatile "));
        Assert.assertEquals(List.of("class Outer_ {", "static class Item_ {"), getClasses(result, "org/units/Outer"));
        Assert.assertEquals(List.of("EntityType<Item> class_", "SingularAttribute<Item, Integer> id"),
                getFields(result, "org/units/Outer", "public static volatile "));
    }

    /**
     * The static factory is used again for another project, which has an entity with the same name.
     */
    @Test
    public void testOtherUnitWithStaticFactory() throws Exception {
        for (String name : List.of("First", "Second")) {
            String pxml = PXML32.replace("sample-pu", "static-" + name).replace("<exclude-unlisted-classes>false</exclude-unlisted-classes>",
                    "<class>org.other." + name + "$Nested</class><exclude-unlisted-classes>true</exclude-unlisted-classes>");
            TestFO entity = new TestFO("org.other." + name, """
                    package org.other;
                    import jakarta.persistence.*;
                    public class %s { @Entity public static class Nested { @Id int id; } }
                    """.formatted(name));
            Result result = runProject("otherUnitWithStaticFactory" + name, getFullJavacOptions(true), List.of(entity), pxml, OXML32);
            Assert.assertTrue("Compilation failed", result.success);
            Assert.assertEquals(List.of("class " + name + "_ {", "static class Nested_ {"), getClasses(result, "org/other/" + name));
        }
    }

    private static List<String> getClasses(Result result, String entity) throws IOException {
        try (Stream<String> lines = Files.lines(result.srcOut.toPath().resolve(entity + "_.java"))) {
            return lines.filter(line -> line.contains("class ") && line.endsWith("{"))
                    .map(line -> line.replaceAll("^ *(public |protected )?", "")).sorted().toList();
        }
    }

    @Test
    public void testProcessorLoggingOffFromCmdLine() throws Exception {
        verifyLogging("testProcessorLoggingOffFromCmdLine", PXML30, false,
                "-Aeclipselink.logging.level.processor=OFF");
    }

    @Test
    public void testGlobalLoggingOffFromCmdLine() throws Exception {
        verifyLogging("testGlobalLoggingOffFromCmdLine", PXML30, false,
                "-Aeclipselink.logging.level=OFF");
    }

    @Test
    public void testProcessorLoggingOffFromPU() throws Exception {
        final String pu = buildPU("testProcessorLoggingOffFromPU",
                new Property("eclipselink.logging.level.processor", "OFF"));
        // Turning logging off from PU can't remove messages logged before PU properties are processed.
        verifyLogging("testProcessorLoggingOffFromPU", pu, true);
    }

    @Test
    public void testGlobalLoggingOffFromPU() throws Exception {
        final String pu = buildPU("testGlobalLoggingOffFromPU",
                new Property("eclipselink.logging.level", "OFF"));
        // Turning logging off from PU can't remove messages logged before PU properties are processed.
        verifyLogging("testGlobalLoggingOffFromPU", pu, true);
    }

    @Test
    public void testProcessorLoggingFinestFromCmdLine() throws Exception {
        verifyLogging("testProcessorLoggingFinestFromCmdLine", PXML30, true,
                "-Aeclipselink.logging.level.processor=FINEST");
    }

    @Test
    public void testGlobalLoggingFinestFromCmdLine() throws Exception {
        verifyLogging("testGlobalLoggingFinestFromCmdLine", PXML30, true,
                "-Aeclipselink.logging.level=FINEST");
    }

    @Test
    public void testProcessorLoggingFinestFromPU() throws Exception {
        final String pu = buildPU("testProcessorLoggingFinestFromPU",
                new Property("eclipselink.logging.level.processor", "FINEST"));
        verifyLogging("testProcessorLoggingFinestFromPU", pu, true);
    }

    @Test
    public void testPropertyAccessOnField() {
        TestFO entity = new TestFO("org.access.Misplaced", """
                package org.access;
                import jakarta.persistence.*;
                @Entity public class Misplaced {
                    @Id int id;
                    @Access(AccessType.PROPERTY) String name;
                    public String getName() { return name; }
                    public void setName(String name) { this.name = name; }
                }
                """);
        RuntimeException exception = Assert.assertThrows(RuntimeException.class, () -> runProject("propertyAccessOnField",
                getJavacOptions("-Aeclipselink.logging.level.processor=OFF"), List.of(entity), PXML32, OXML32));
        Assert.assertTrue(exception.toString(), exception.getMessage().contains("EclipseLink-7306"));
    }

    @Test
    public void testPropertyAccessOnFieldTransientInXml() throws Exception {
        TestFO superclass = new TestFO("org.access.MisplacedBase", """
                package org.access;
                import jakarta.persistence.*;
                @MappedSuperclass public class MisplacedBase {
                    @Id int id;
                    @Access(AccessType.PROPERTY) String name;
                    public String getName() { return name; }
                    public void setName(String name) { this.name = name; }
                }
                """);
        String oxml = OXML32.replace("</entity-mappings>", """
                <mapped-superclass class="org.access.MisplacedBase">
                    <attributes>
                        <transient name="name"/>
                    </attributes>
                </mapped-superclass></entity-mappings>""");
        Result result = runProject("propertyAccessOnFieldTransientInXml",
                getJavacOptions("-Aeclipselink.logging.level.processor=OFF"), List.of(superclass), PXML32, oxml);
        Assert.assertTrue("Compilation failed", result.success);
        String model = Files.readString(result.srcOut.toPath().resolve("org/access/MisplacedBase_.java"));
        Assert.assertTrue(model, model.contains(" id;"));
        Assert.assertFalse(model, model.contains(" name;"));
    }

    @Test
    public void testNameConstants() throws Exception {
        TestFO entity = new TestFO("org.names.Names", """
                package org.names;
                import jakarta.persistence.*;
                @Entity
                @NamedQuery(name = "q", query = "SELECT e FROM Names e")
                @NamedQuery(name = "qq", query = "SELECT e FROM Names e")
                @NamedQuery(name = "Names.findAll!", query = "SELECT e FROM Names e")
                public class Names {
                    @Id int n;
                    int nn, id, orderId, customerID, homeURLPath, line2Item, URL, A1;
                }
                """);
        Result result = runProject("nameConstants", getJavacOptions("-Aeclipselink.logging.level.processor=OFF"), List.of(entity), PXML32, OXML32);
        Assert.assertTrue("Compilation failed", result.success);
        // There is no constant for URL and A1, because the field of the attribute has the same name.
        Assert.assertEquals(List.of("CUSTOMER_ID = \"customerID\"", "HOME_URLPATH = \"homeURLPath\"", "ID = \"id\"", "LINE2ITEM = \"line2Item\"",
                "N = \"n\"", "NN = \"nn\"", "ORDER_ID = \"orderId\"",
                "QUERY_NAMES_FIND_ALL_ = \"Names.findAll!\"", "QUERY_Q = \"q\"", "QUERY_QQ = \"qq\""),
                getFields(result, "org/names/Names", "public static final String "));
        for (String name : List.of("URL", "A1")) {
            String warning = "The attribute [" + name + "] in the class [org.names.Names] has no name constant";
            Assert.assertEquals(String.join("\n", result.messages), 1, result.messages.stream().filter(m -> m.contains(warning)).count());
        }
        Assert.assertEquals(2, result.messages.stream().filter(m -> m.contains("has no name constant")).count());
    }

    @Test
    public void testNameConstantsWithSupplementaryCharacters() throws Exception {
        // U+20BB7 has no case, U+10428 is the lower case letter of U+10400.
        TestFO entity = new TestFO("org.names.Supplementary", """
                package org.names;
                import jakarta.persistence.*;
                @Entity
                public class Supplementary { @Id int id; int \uD842\uDFB7Code, __Code, \uD801\uDC28Item, a\uD801\uDC00; }
                """);
        Result result = runProject("supplementaryCharacters", getFullJavacOptions(), List.of(entity), PXML32, OXML32);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(Stream.of("A_\uD801\uDC00 = \"a\uD801\uDC00\"", "ID = \"id\"", "__CODE = \"__Code\"",
                        "\uD801\uDC00_ITEM = \"\uD801\uDC28Item\"", "\uD842\uDFB7CODE = \"\uD842\uDFB7Code\"").sorted().toList(),
                getFields(result, "org/names/Supplementary", "public static final String "));
    }

    @Test
    public void testNameConstantsClash() throws Exception {
        TestFO entity = new TestFO("org.names.Clash", """
                package org.names;
                import jakarta.persistence.*;
                @Entity
                @NamedQuery(name = "byId", query = "SELECT e FROM Clash e")
                @NamedQuery(name = "byID", query = "SELECT e FROM Clash e")
                @NamedQuery(name = "all", query = "SELECT e FROM Clash e")
                public class Clash { @Id int userId; int userID; int x; int X; int queryAll; }
                """);
        Result result = runProject("nameConstantsClash", getJavacOptions("-Aeclipselink.logging.level.processor=OFF"), List.of(entity), PXML32, OXML32);
        Assert.assertFalse("Compilation must fail", result.success);
        String messages = String.join("\n", result.messages);
        for (String constant : List.of("USER_ID", "X", "QUERY_BY_ID", "QUERY_ALL")) {
            Assert.assertTrue(messages, messages.contains("have the same constant [" + constant + "]"));
        }
        Assert.assertTrue(messages, messages.contains("in the class [org.names.Clash]"));
        Assert.assertTrue(messages, messages.contains("[userId]") && messages.contains("[userID]"));
        Assert.assertFalse(messages, messages.contains("already defined"));
    }

    @Test
    public void testGlobalLoggingFinestFromPU() throws Exception {
        final String pu = buildPU("testGlobalLoggingFinestFromPU",
                new Property("eclipselink.logging.level", "FINEST"));
        verifyLogging("testGlobalLoggingFinestFromPU", pu, true);
    }

    private void testProc(String name, String pxml, String oxml) throws Exception {
        TestFO entity = new TestFO("org.Sample",
                "package org; import jakarta.persistence.Entity; @Entity public class Sample { public  Sample() {} public int getX() {return 1;} interface A {}}");
        TestFO nonSC = new TestFO("some.IF",
                "package some; public class IF { public IF() {}}");
        TestFO nonAnn = new TestFO("custom.Ann",
                "package custom; public @interface Ann { }");
        TestFO nonExt = new TestFO("external.Cls",
                "package external; public class Cls { public Cls(){}}");
        TestFO nonEntity = new TestFO("org.NotE",
                "package org; import jakarta.persistence.Entity; public class NotE extends some.IF { public  NotE() {} @custom.Ann public external.Cls getW() {return new Object();}}");
        TestFO generated8 = new TestFO("org.Gen8",
                "package org; import jakarta.annotation.Generated; @Generated(\"com.example.Generator\") public class Gen8 { public  Gen8() {} public int getY() {return 42;}}");
        TestFO generated9 = new TestFO("org.Gen9",
                "package org; @javax.annotation.processing.Generated(\"com.example.Generator\") public class Gen9 { public  Gen9() {} public int getZ() {return 9*42;}}");

        Result result = runProject(name,
                getJavacOptions("-Aeclipselink.logging.level.processor=OFF"),
                Arrays.asList(entity, nonSC, nonAnn, nonExt, nonEntity, generated8, generated9), pxml, oxml);

        File outputFile = new File(result.srcOut, "org/Sample_.java");
        Assert.assertTrue("Model file not generated", outputFile.exists());
        Assert.assertTrue(Files.lines(outputFile.toPath()).anyMatch(s -> s.contains("@StaticMetamodel(Sample.class)")));
    }

    private void testGenerateComment(String name, String pxml, String oxml) throws Exception {
        TestFO entity = new TestFO("org.Sample",
                "package org; import jakarta.persistence.Entity; @Entity public class Sample { public  Sample() {} public int getX() {return 1;} interface A {}}");

        Result result = runProject(name,
                getJavacOptions("-A" + CanonicalModelProperties.CANONICAL_MODEL_GENERATE_COMMENTS + "=false",
                        "-Aeclipselink.logging.level.processor=OFF"),
                Arrays.asList(entity), pxml, oxml);

        File outputFile = new File(result.srcOut, "org/Sample_.java");
        Assert.assertTrue("Model file not generated", outputFile.exists());
        Assert.assertTrue(Files.lines(outputFile.toPath()).noneMatch(s -> s.contains("comments=")));
        Assert.assertTrue("Compilation failed", result.success);
    }

    private void testGenerate(String name, String pxml, String oxml) throws Exception {
        TestFO entity = new TestFO("org.Sample",
                "package org; import jakarta.persistence.Entity; @Entity public class Sample { public  Sample() {} public int getX() {return 1;} interface A {}}");

        Result result = runProject(name,
                getJavacOptions("-A" + CanonicalModelProperties.CANONICAL_MODEL_GENERATE_GENERATED + "=false",
                        "-Aeclipselink.logging.level.processor=OFF"),
                Arrays.asList(entity), pxml, oxml);

        File outputFile = new File(result.srcOut, "org/Sample_.java");
        Assert.assertTrue("Model file not generated", outputFile.exists());
        Assert.assertTrue(Files.lines(outputFile.toPath()).noneMatch(s -> s.contains("Generated")));
        Assert.assertTrue("Compilation failed", result.success);
    }

    @Test
    public void testRecordFieldAccess() throws Exception {
        verifyRecords("recordFieldAccess", "@Embeddable", """
                @EmbeddedId public Key id;
                @Embedded public Value value;
                """);
    }

    @Test
    public void testRecordPropertyAccess() throws Exception {
        verifyRecords("recordPropertyAccess", "@Embeddable", """
                private Key id;
                private Value value;
                @EmbeddedId public Key getId() { return id; }
                public void setId(Key id) { this.id = id; }
                @Embedded public Value getValue() { return value; }
                public void setValue(Value value) { this.value = value; }
                """);
    }

    @Test
    public void testRecordExplicitPropertyAccess() throws Exception {
        verifyRecords("recordExplicitPropertyAccess", "@Embeddable @Access(AccessType.PROPERTY)", """
                @EmbeddedId public Key id;
                @Embedded public Value value;
                """);
    }

    @Test
    public void testRecordAsEntity() throws Exception {
        TestFO entity = new TestFO("org.records.EntityRecord",
                "package org.records; import jakarta.persistence.*; @Entity public record EntityRecord(@Id int id, String name) {}");
        TestFO mappedSuperclass = new TestFO("org.records.SuperRecord",
                "package org.records; import jakarta.persistence.*; @MappedSuperclass public record SuperRecord(int number) {}");
        TestFO entityClass = new TestFO("org.records.EntityClass",
                "package org.records; import jakarta.persistence.*; @Entity public class EntityClass { @Id int id; }");
        Result result = runProject("recordAsEntity", getJavacOptions(), List.of(entity, mappedSuperclass, entityClass), PXML32, OXML32);
        Assert.assertTrue("A warning must not fail the compilation", result.success);
        List<String> warnings = result.messages.stream().filter(message -> message.contains("The record [")).toList();
        Assert.assertEquals(warnings.toString(), 2, warnings.size());
        Assert.assertTrue(warnings.toString(), warnings.stream().anyMatch(message -> message.contains("[org.records.EntityRecord] is used as an entity.")));
        Assert.assertTrue(warnings.toString(), warnings.stream().anyMatch(message -> message.contains("[org.records.SuperRecord] is used as a mapped superclass")));
    }

    /**
     * The components, and nothing else, are the attributes of a record with any access type.
     */
    private void verifyRecords(String name, String annotations, String ownerBody) throws Exception {
        String header = "package org.records; import jakarta.persistence.*;\n";
        Result result = runProject(name, getJavacOptions("-Aeclipselink.logging.level.processor=OFF"), List.of(
                new TestFO("org.records.Owner", header + "@Entity public class Owner {" + ownerBody + "}"),
                new TestFO("org.records.Key", header + annotations + " public record Key(int number, String code) {}"),
                new TestFO("org.records.Value", header + annotations + """
                         public record Value(@Column(name = "XX") int x, @ManyToOne Owner parent, @Transient String skipped, String getName,
                                @ElementCollection java.util.List<String> tags,
                                @Access(AccessType.FIELD) long byField, @Access(AccessType.PROPERTY) long byProperty) {
                            public static int count;
                            public Value x(int x) { return this; }
                            public String skipped() { return skipped; }
                            public String getOther() { return ""; }
                            public boolean isEmpty() { return true; }
                        }
                        """)), PXML32, OXML32);
        Assert.assertTrue("Compilation failed", result.success);
        Assert.assertEquals(List.of("EmbeddableType<Key> class_", "SingularAttribute<Key, Integer> number", "SingularAttribute<Key, String> code"),
                getFields(result, "Key"));
        Assert.assertEquals(List.of("EmbeddableType<Value> class_", "ListAttribute<Value, String> tags", "SingularAttribute<Value, Integer> x",
                "SingularAttribute<Value, Long> byField", "SingularAttribute<Value, Long> byProperty", "SingularAttribute<Value, Owner> parent",
                "SingularAttribute<Value, String> getName"), getFields(result, "Value"));
    }

    private static List<String> getFields(Result result, String entity) throws IOException {
        String prefix = "public static volatile ";
        try (Stream<String> lines = Files.lines(result.srcOut.toPath().resolve("org/records/" + entity + "_.java"))) {
            return lines.map(String::trim).filter(line -> line.startsWith(prefix))
                    .map(line -> line.substring(prefix.length(), line.length() - 1)).sorted().toList();
        }
    }

    private String testEntity(String name, String template, String pxml, String oxml) throws Exception {
        TestFO entity = new TestFO(name,
                template.replace("$PKG", name.substring(0, name.lastIndexOf('.')))
                        .replace("$NAME", name.substring(name.lastIndexOf('.') + 1)));
        Result result = runProject(name.replace('.', '_'),
                getJavacOptions("-A" + CanonicalModelProperties.CANONICAL_MODEL_GENERATE_GENERATED + "=false",
                        "-Aeclipselink.logging.level.processor=OFF"),
                Arrays.asList(entity), pxml, oxml);

        File outputFile = new File(result.srcOut, name.replace('.', '/') + "_.java");
        Assert.assertTrue("Model file not generated", outputFile.exists());
        Assert.assertTrue(Files.lines(outputFile.toPath()).noneMatch(s -> s.contains("Generated")));
        Assert.assertTrue("Compilation failed", result.success);
        return Files.readString(outputFile.toPath());
    }

    public void testTypeUse(String name, String pxml, String oxml) throws Exception {
        TestFO entity = new TestFO("org.Ent",
                "package org; @jakarta.persistence.Entity public class Ent { @org.ann.NotNull private byte[] bytes;}");
        TestFO ann = new TestFO("org.ann.NotNull",
                "package org.ann; @java.lang.annotation.Target(java.lang.annotation.ElementType.TYPE_USE) public @interface NotNull {}");

        Result result = runProject(name,
                getJavacOptions("-Aeclipselink.logging.level.processor=OFF"),
                Arrays.asList(entity, ann), pxml, oxml);

        File outputFile = new File(result.srcOut, "org/Ent_.java");
        Assert.assertTrue("Model file not generated", outputFile.exists());
        Assert.assertTrue(Files.lines(outputFile.toPath()).noneMatch(s -> s.contains("NotNull")));
        Assert.assertTrue("Compilation failed", result.success);
    }

    private List<String> getFullJavacOptions(boolean useStaticFactory) {
        // The generated classes are only compiled, and seen in a further round, with -proc:full.
        return List.of("-proc:full", "-Aeclipselink.logging.level.processor=OFF",
                "-Aeclipselink.canonicalmodel.use_static_factory=" + useStaticFactory);
    }

    private List<String> getJavacOptions(String... opts) {
        List<String> result = new ArrayList<>();
        result.add("-proc:only");
        result.add("-Aeclipselink.canonicalmodel.use_static_factory=false");
        result.addAll(Arrays.asList(opts));
        System.out.println("OPTIONS: " + result);
        return result;
    }

    /**
     * Compile the generated classes too.
     */
    private List<String> getFullJavacOptions() {
        List<String> result = getJavacOptions("-Aeclipselink.logging.level.processor=OFF");
        result.set(result.indexOf("-proc:only"), "-proc:full");
        return result;
    }

    /**
     * Return the types of the fields of a compiled class by name.
     */
    private static Map<String, String> getFieldTypes(Result result, String className) throws Exception {
        try (URLClassLoader loader = new URLClassLoader(new URL[] {result.binOut.toURI().toURL()}, Entity.class.getClassLoader())) {
            return Stream.of(loader.loadClass(className).getDeclaredFields())
                    .collect(Collectors.toMap(Field::getName, field -> field.getGenericType().getTypeName()));
        }
    }

    private static List<String> getFields(Result result, String entity, String prefix) throws IOException {
        try (Stream<String> lines = Files.lines(result.srcOut.toPath().resolve(entity + "_.java"))) {
            return lines.map(String::trim).filter(line -> line.startsWith(prefix))
                    .map(line -> line.substring(prefix.length(), line.length() - 1)).sorted().toList();
        }
    }

    /**
     * Verify logging output suppression
     * @param testName name of the test
     * @param pu persistence unit {@code String}
     * @param haveMsgs there should be logging messages in the output or not
     * @param options compiler options
     */
    private void verifyLogging(final String testName, final String pu, final boolean haveMsgs, final String... options) throws Exception {
        File runDir = new File(System.getProperty("run.dir"), testName);
        File srcOut = new File(runDir, "src");
        srcOut.mkdirs();
        File cpDir = new File(runDir, "cp");
        cpDir.mkdirs();
        File pxml = new File(cpDir, "META-INF/persistence.xml");
        pxml.getParentFile().mkdirs();
        try (BufferedWriter writer = Files.newBufferedWriter(pxml.toPath(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            writer.write(pu, 0, pu.length());
        } catch (IOException x) {
            throw x;
        }
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();

        StandardJavaFileManager sfm = compiler.getStandardFileManager(diagnostics, null, null);
        URL apiUrl = Entity.class.getProtectionDomain().getCodeSource().getLocation();
        URL generatedUrl = Generated.class.getProtectionDomain().getCodeSource().getLocation();
        sfm.setLocation(StandardLocation.CLASS_PATH, Arrays.asList(new File(apiUrl.getFile()), new File(generatedUrl.getFile()), cpDir));
        sfm.setLocation(StandardLocation.SOURCE_OUTPUT, Collections.singleton(srcOut));
        sfm.setLocation(StandardLocation.CLASS_OUTPUT, Arrays.asList(cpDir));

        TestFO entity = new TestFO("org.Sample",
                "package org; import jakarta.persistence.Entity; @Entity public class Sample { public  Sample() {} public int getX() {return 1;}}");

        CompilationTask task = compiler.getTask(
                new PrintWriter(System.out), sfm, diagnostics, getJavacOptions(options), null,
                Arrays.asList(entity));
        CanonicalModelProcessor modelProcessor = new CanonicalModelProcessor();
        task.setProcessors(Collections.singleton(modelProcessor));
        task.call();

        for ( Diagnostic<? extends JavaFileObject> diagnostic : diagnostics.getDiagnostics()) {
            System.out.println(diagnostic);
        }
        if (haveMsgs) {
            Assert.assertFalse("Log messages should be generated", diagnostics.getDiagnostics().isEmpty());
        } else {
            Assert.assertTrue("No log message should be generated", diagnostics.getDiagnostics().isEmpty());
        }
    }

    private Result runProject(String name, List<String> options, List<JavaFileObject> sources, String pxmlStr, String oxmlStr,
            AbstractProcessor... otherProcessors) throws Exception {
                File runDir = new File(System.getProperty("run.dir"), name);
        File srcOut = new File(runDir, "src");
        srcOut.mkdirs();
        File cpDir = new File(runDir, "cp");
        cpDir.mkdirs();
        File pxml = new File(cpDir, "META-INF/persistence.xml");
        pxml.getParentFile().mkdirs();
        try (BufferedWriter writer = Files.newBufferedWriter(pxml.toPath(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            writer.write(pxmlStr, 0, pxmlStr.length());
        } catch (IOException x) {
            throw x;
        }
        File oxml = new File(cpDir, "META-INF/orm.xml");
        try (BufferedWriter writer = Files.newBufferedWriter(oxml.toPath(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            writer.write(oxmlStr, 0, oxmlStr.length());
        } catch (IOException x) {
            throw x;
        }
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();

        StandardJavaFileManager sfm = compiler.getStandardFileManager(diagnostics, null, null);
        URL apiUrl = Entity.class.getProtectionDomain().getCodeSource().getLocation();
        URL generatedUrl = Generated.class.getProtectionDomain().getCodeSource().getLocation();
        sfm.setLocation(StandardLocation.CLASS_PATH, Arrays.asList(new File(apiUrl.getFile()), new File(generatedUrl.getFile()), cpDir));
        sfm.setLocation(StandardLocation.SOURCE_OUTPUT, Collections.singleton(srcOut));
        sfm.setLocation(StandardLocation.CLASS_OUTPUT, Arrays.asList(cpDir));

        CompilationTask task = compiler.getTask(new PrintWriter(System.out), sfm, diagnostics,
                options, null, sources);
        // A test can bring its own model processor.
        Stream<AbstractProcessor> modelProcessor = Stream.of(otherProcessors).anyMatch(CanonicalModelProcessor.class::isInstance)
                ? Stream.empty() : Stream.of(new CanonicalModelProcessor());
        task.setProcessors(Stream.concat(modelProcessor, Stream.of(otherProcessors)).toList());
        boolean result = task.call();

        for (Diagnostic<? extends JavaFileObject> diagnostic : diagnostics.getDiagnostics()) {
            System.out.println(diagnostic);
            String msg = diagnostic.getMessage(null);
            Assert.assertFalse(msg,
                    msg.contains("The following options were not recognized by any processor:"));
        }
        return new Result(srcOut, cpDir, result,
                diagnostics.getDiagnostics().stream().map(d -> d.getMessage(null)).toList());
    }

    private static void compileWithoutProcessor(String testName, TestFO... sources) throws IOException {
        Path cpDir = Files.createDirectories(Path.of(System.getProperty("run.dir"), testName, "cp"));
        String apiPath = new File(Entity.class.getProtectionDomain().getCodeSource().getLocation().getFile()).getPath();
        Assert.assertTrue("Compilation failed", ToolProvider.getSystemJavaCompiler().getTask(null, null, null,
                List.of("-proc:none", "-cp", apiPath, "-d", cpDir.toString()), null, List.of(sources)).call());
    }

    private static void addMappingFile(String testName, String fileName, String content) throws IOException {
        Path file = Path.of(System.getProperty("run.dir"), testName, "cp", fileName);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    /**
     * Generates a class in the first round.
     */
    private static class ClassGenerator extends AbstractProcessor {
        private final String name;
        private final String code;
        private boolean generated;

        ClassGenerator(String name, String code) {
            this.name = name;
            this.code = code;
        }

        @Override
        public Set<String> getSupportedAnnotationTypes() {
            return Set.of("*");
        }

        @Override
        public SourceVersion getSupportedSourceVersion() {
            return SourceVersion.latest();
        }

        @Override
        public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
            if (!generated) {
                generated = true;
                try (Writer writer = processingEnv.getFiler().createSourceFile(name).openWriter()) {
                    writer.write(code);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
            return false;
        }
    }

    private static class TestFO extends SimpleJavaFileObject {
        private final String text;

        public TestFO(String name, String code) {
            super(URI.create("string:///" + name.replace('.','/') + Kind.SOURCE.extension),
                    Kind.SOURCE);
            this.text = code;
        }

        @Override
        public CharSequence getCharContent(boolean ignoreEncodingErrors) {
            return text;
        }
    }

    private static class Result {
        File srcOut, binOut;
        boolean success;
        List<String> messages;
        Result(File srcOut, File binOut, boolean success, List<String> messages) {
            this.srcOut = srcOut;
            this.binOut = binOut;
            this.success = success;
            this.messages = messages;
        }
    }

    private static final String PXML30 = """
            <persistence xmlns="https://jakarta.ee/xml/ns/persistence"
              xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
              xsi:schemaLocation="https://jakarta.ee/xml/ns/persistence
                https://jakarta.ee/xml/ns/persistence/persistence_3_0.xsd"
              version="3.0">
                 <persistence-unit name="sample-pu" transaction-type="RESOURCE_LOCAL">
                      <provider>org.eclipse.persistence.jpa.PersistenceProvider</provider>
                      <exclude-unlisted-classes>false</exclude-unlisted-classes>
                      <properties>
                      </properties>
                 </persistence-unit>
            </persistence>""";

    private static final String PXML32 = """
            <persistence xmlns="https://jakarta.ee/xml/ns/persistence"
              xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
              xsi:schemaLocation="https://jakarta.ee/xml/ns/persistence
                https://jakarta.ee/xml/ns/persistence/persistence_3_2.xsd"
              version="3.2">
                 <persistence-unit name="sample-pu" transaction-type="RESOURCE_LOCAL">
                      <provider>org.eclipse.persistence.jpa.PersistenceProvider</provider>
                      <exclude-unlisted-classes>false</exclude-unlisted-classes>
                      <properties>
                      </properties>
                 </persistence-unit>
            </persistence>""";

    private static final String OXML30 = """
            <entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm"
                         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                         xsi:schemaLocation="https://jakarta.ee/xml/ns/persistence/orm https://jakarta.ee/xml/ns/persistence/orm/orm_3_0.xsd"
                         version="3.0"></entity-mappings>""";

    private static final String OXML31 = """
            <entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm"
                         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                         xsi:schemaLocation="https://jakarta.ee/xml/ns/persistence/orm https://jakarta.ee/xml/ns/persistence/orm/orm_3_1.xsd"
                         version="3.1"></entity-mappings>""";

    private static final String OXML32 = """
            <entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm"
                         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                         xsi:schemaLocation="https://jakarta.ee/xml/ns/persistence/orm https://jakarta.ee/xml/ns/persistence/orm/orm_3_2.xsd"
                         version="3.2"></entity-mappings>""";

    private static final String ELORM = """
            <entity-mappings xmlns="http://www.eclipse.org/eclipselink/xsds/persistence/orm" version="2.1">%s</entity-mappings>""";

    private static final String PXML_LOG_BEG =
            """
                    <persistence xmlns="http://xmlns.jcp.org/xml/ns/persistence"
                      xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                      xsi:schemaLocation="http://xmlns.jcp.org/xml/ns/persistence
                        http://xmlns.jcp.org/xml/ns/persistence/persistence_2_2.xsd"
                      version="2.2">
                         <persistence-unit name=\"""";

    private static final String PXML_LOG_MID =
            """
                    " transaction-type="RESOURCE_LOCAL">
                              <provider>org.eclipse.persistence.jpa.PersistenceProvider</provider>
                              <exclude-unlisted-classes>false</exclude-unlisted-classes>
                              <properties>
                    """;

    private static final String PXML_LOG_END =
            """
                              </properties>
                         </persistence-unit>
                    </persistence>""";

    private static final String ENTITY =
            """
                package $PKG;
                import jakarta.persistence.Entity;
                import jakarta.persistence.Id;
                import jakarta.persistence.NamedEntityGraph;
                import jakarta.persistence.NamedNativeQuery;
                import jakarta.persistence.NamedQuery;
                import jakarta.persistence.SqlResultSetMapping;
                @Entity
                @NamedQuery(name = "findAll", query="select xy from $NAME xy")
                @NamedQuery(name = "findById", query="select xy from $NAME xy WHERE xy.id = :id", resultClass = ResultClassType.class)
                @NamedNativeQuery(name = "native.deleteAll", query = "DELETE FROM $NAME")
                @NamedNativeQuery(name = "native.deleteById", query = "DELETE FROM $NAME WHERE id = ?1", resultClass = ResultClassType.class)
                @NamedEntityGraph
                @SqlResultSetMapping(name = "m.customResult")
                public class $NAME {
                    @Id
                    public int id;
                    public int customAttribute;
                    public $NAME() {}
                    public int getCustomAttribute() { return customAttribute; }
                    public int setCustomAttribute(int customAttribute) { this.customAttribute = customAttribute; }
                    interface A {}
                };
                class ResultClassType {}
                """;

    /**
     * Simple property holding class.
     */
    private static final class Property {
        private final String name;
        private final String value;
        private Property(final String name, final String value) {
            this.name = name;
            this.value = value;
        }
    }

    /**
     * Builds persistence unit with properties.
     * @param name persistence unit name
     * @param properties properties to be added to persistence unit
     * @return persistence unit with specified properties
     */
    private static String buildPU(final String name, Property ... properties) {
        int len = PXML_LOG_BEG.length() + PXML_LOG_MID.length() + PXML_LOG_END.length() + name.length();
        for (Property property : properties) {
            len += property.name.length() + property.value.length() + 43;
        }
        final StringBuilder sb = new StringBuilder(len);
        sb.append(PXML_LOG_BEG);
        sb.append(name);
        sb.append(PXML_LOG_MID);
        for (Property property : properties) {
            sb.append("              <property name=\"");
            sb.append(property.name);
            sb.append("\" value=\"");
            sb.append(property.value);
            sb.append("\"/>\n");
        }
        sb.append(PXML_LOG_END);
        return sb.toString();
    }

    private static void delete(File dir) throws IOException {
        Files.walkFileTree(dir.toPath(), new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                Files.delete(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }

}
