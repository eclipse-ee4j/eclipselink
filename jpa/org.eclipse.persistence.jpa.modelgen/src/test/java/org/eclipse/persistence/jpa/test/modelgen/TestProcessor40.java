/*
 * Copyright (c) 2026, 2027 Contributors to the Eclipse Foundation. All rights reserved.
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
package org.eclipse.persistence.jpa.test.modelgen;

import org.eclipse.jdt.internal.compiler.tool.EclipseCompiler;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.internal.jpa.metadata.MetadataLogger;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataClass;
import org.eclipse.persistence.internal.jpa.modelgen.CanonicalModelProcessor;
import org.eclipse.persistence.internal.jpa.modelgen.MetadataMirrorFactory;
import org.eclipse.persistence.internal.jpa.modelgen.objects.PersistenceUnit;
import org.eclipse.persistence.internal.jpa.modelgen.objects.PersistenceUnitReader;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.JPAQueryBuilder;
import org.eclipse.persistence.queries.JPQLTypeModel;
import org.junit.Assert;
import org.junit.Test;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.Processor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.TypeElement;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler.CompilationTask;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.persistence.Entity;
import jakarta.persistence.metamodel.StaticMetamodel;

/**
 * Tests for the additions of Jakarta Persistence 4.0.
 */
public class TestProcessor40 extends ProcessorTestBase {

    @Test
    public void testPackageAndModuleDescriptorsInPersistenceXml() {
        String descriptor = """
                        <persistence xmlns="https://jakarta.ee/xml/ns/persistence" version="4.0">
                            <persistence-unit name="packages">
                                <class>example.Entity</class>
                                <package-descriptor>example.metadata</package-descriptor>
                                <package-descriptor>example.metadata</package-descriptor>
                                <package-descriptor>example.other</package-descriptor>
                                <module-descriptor>example.module</module-descriptor>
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
        Assert.assertEquals(List.of("example.module"), info.getManagedModuleDescriptors());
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
        Result result = runProject("distributedNamedGraphs", options, Arrays.asList(root, child), PXML40, OXML40);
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

    @Test
    public void testBasicAttributeTypes() throws Exception {
        TestFO types = new TestFO("org.basic.Types", """
                package org.basic;
                import java.io.Serializable;
                import jakarta.persistence.*;
                public class Types {
                    public enum Color { RED }
                    public static class Money extends Number implements Comparable<Money> {
                        public int intValue() { return 0; }
                        public long longValue() { return 0; }
                        public float floatValue() { return 0; }
                        public double doubleValue() { return 0; }
                        public int compareTo(Money other) { return 0; }
                    }
                    public static class Euro extends Money { }
                    public static class Code<T> implements Comparable<Code<T>>, Serializable {
                        public int compareTo(Code<T> other) { return 0; }
                    }
                    public static class Wrong implements Comparable<String>, Serializable {
                        public int compareTo(String other) { return 0; }
                    }
                    public static class Outer<T> {
                        public class Inner implements Comparable<Outer<T>.Inner>, Serializable {
                            public int compareTo(Outer<T>.Inner other) { return 0; }
                        }
                    }
                    @Converter
                    public static class ToString implements AttributeConverter<Object, String> {
                        public String convertToDatabaseColumn(Object value) { return ""; }
                        public Object convertToEntityAttribute(String value) { return null; }
                    }
                }
                """);
        // Neither an embedded attribute nor a relationship gets a special type, even if its type is comparable.
        TestFO address = new TestFO("org.basic.Address", """
                package org.basic;
                import jakarta.persistence.*;
                @Embeddable
                public class Address implements Comparable<Address> {
                    String city;
                    public int compareTo(Address other) { return 0; }
                }
                """);
        TestFO base = new TestFO("org.basic.Base", """
                package org.basic;
                import jakarta.persistence.*;
                import java.time.Instant;
                @MappedSuperclass
                public class Base<K extends Comparable<K>> {
                    @Id int id; @Version Instant version; K key; Types.Code<K> code;
                }
                """);
        TestFO entity = new TestFO("org.basic.Basics", """
                package org.basic;
                import java.math.BigDecimal;
                import java.time.*;
                import java.util.*;
                import java.util.concurrent.atomic.AtomicInteger;
                import jakarta.persistence.*;
                import org.basic.Types.*;
                @Entity
                public class Basics extends Base<String> implements Comparable<Basics> {
                    public int compareTo(Basics other) { return 0; }
                    boolean flag; Boolean boxedFlag; String text; char letter;
                    long number; BigDecimal amount; Money money; Euro euro; AtomicInteger counter; Number any;
                    LocalDate day; Year year; Duration duration; ZoneId zone; Date date;
                    Color color; @Enumerated(EnumType.STRING) DayOfWeek weekday; Thread.State state; UUID uuid; byte[] bytes;
                    @Convert(converter = ToString.class) Map<String, List<? extends Number>> map;
                    Code<String> code2; Code<?> unknown; @SuppressWarnings("rawtypes") Code raw; Wrong wrong; Class<?> type;
                    Outer<String>.Inner inner;
                    @Embedded Address address; @ManyToOne Basics parent;
                }
                """);
        List<String> options = getJavacOptions("-Aeclipselink.logging.level.processor=OFF");
        options.remove("-proc:only");
        options.add("-proc:full");
        Result result = runProject("basicAttributeTypes", options, List.of(types, address, base, entity), PXML40, OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(List.of(
                "BooleanAttribute<Basics> boxedFlag", "BooleanAttribute<Basics> flag",
                "ComparableAttribute<Basics, Character> letter", "ComparableAttribute<Basics, Code<String>> code2",
                "ComparableAttribute<Basics, Color> color", "ComparableAttribute<Basics, Date> date",
                "ComparableAttribute<Basics, DayOfWeek> weekday", "ComparableAttribute<Basics, Duration> duration",
                // Comparable<Money>, so it does not meet the bound of NumericAttribute
                "ComparableAttribute<Basics, Euro> euro",
                "ComparableAttribute<Basics, Outer<String>.Inner> inner", "ComparableAttribute<Basics, State> state",
                "ComparableAttribute<Basics, UUID> uuid",
                "EntityType<Basics> class_",
                "NumericAttribute<Basics, BigDecimal> amount", "NumericAttribute<Basics, Long> number", "NumericAttribute<Basics, Money> money",
                "SingularAttribute<Basics, Address> address", "SingularAttribute<Basics, AtomicInteger> counter",
                "SingularAttribute<Basics, Basics> parent", "SingularAttribute<Basics, Class<?>> type",
                "SingularAttribute<Basics, Code<?>> unknown", "SingularAttribute<Basics, Code> raw",
                "SingularAttribute<Basics, Map<String, List<? extends Number>>> map",
                "SingularAttribute<Basics, Number> any",
                "SingularAttribute<Basics, Wrong> wrong", "SingularAttribute<Basics, ZoneId> zone", "SingularAttribute<Basics, byte[]> bytes",
                "TemporalAttribute<Basics, LocalDate> day", "TemporalAttribute<Basics, Year> year",
                "TextAttribute<Basics> text"), getFields(result, "org/basic/Basics", "public static volatile "));
        // The type of a type variable is not known here.
        Assert.assertEquals(List.of("MappedSuperclassType<Base> class_", "NumericAttribute<Base, Integer> id",
                "SingularAttribute<Base, ? extends Object> key", "SingularAttribute<Base, Code> code", "TemporalAttribute<Base, Instant> version"),
                getFields(result, "org/basic/Base", "public static volatile "));
    }

    @Test
    public void testBasicAttributeTypesOfProperties() throws Exception {
        // An enum with the name of a metamodel type, and an annotation on the type itself.
        TestFO type = new TestFO("org.basic.TextAttribute", "package org.basic; public enum TextAttribute { A }");
        TestFO annotation = new TestFO("org.basic.NotNull", """
                package org.basic;
                import java.lang.annotation.*;
                @Target(ElementType.TYPE_USE) public @interface NotNull { }
                """);
        TestFO entity = new TestFO("org.basic.Properties", """
                package org.basic;
                import java.time.LocalDate;
                import jakarta.persistence.*;
                @Entity
                public class Properties {
                    private int id; private Object number;
                    @Id public int getId() { return id; }
                    public void setId(int id) { this.id = id; }
                    public @NotNull Integer getNumber() { return 1; }
                    public Integer getNumber(int other) { return other; }
                    public void setNumber(@NotNull Integer number) { this.number = number; }
                    public boolean isActive() { return true; }
                    public void setActive(boolean active) { }
                    public @NotNull String getText() { return ""; }
                    public void setText(@NotNull String text) { }
                    public TextAttribute getKind() { return null; }
                    public void setKind(TextAttribute kind) { }
                    public LocalDate getDay() { return null; }
                    public void setDay(LocalDate day) { }
                    public @NotNull byte @NotNull [] getData() { return null; }
                    public void setData(@NotNull byte @NotNull [] data) { }
                }
                """);
        List<String> options = getJavacOptions("-Aeclipselink.logging.level.processor=OFF");
        options.remove("-proc:only");
        options.add("-proc:full");
        Result result = runProject("basicAttributeTypesOfProperties", options, List.of(type, annotation, entity), PXML40, OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(List.of("BooleanAttribute<Properties> active", "ComparableAttribute<Properties, TextAttribute> kind",
                "EntityType<Properties> class_", "NumericAttribute<Properties, Integer> id", "NumericAttribute<Properties, Integer> number",
                "SingularAttribute<Properties, byte[]> data", "TemporalAttribute<Properties, LocalDate> day",
                "jakarta.persistence.metamodel.TextAttribute<Properties> text"),
                getFields(result, "org/basic/Properties", "public static volatile "));
    }

    @Test
    public void testBasicAttributeTypesFromXML() throws Exception {
        TestFO entity = new TestFO("org.basic.Virtual", """
                package org.basic;
                import jakarta.persistence.*;
                @Embeddable
                public class Virtual {
                    String transformed;
                    public <T> T get(String name) { return null; }
                    public Object set(String name, Object value) { return null; }
                }
                """);
        String mappings = """
                <entity-mappings xmlns="http://www.eclipse.org/eclipselink/xsds/persistence/orm" version="3.0">
                    <package>org.basic</package>
                    <embeddable class="Virtual" access="VIRTUAL">
                        <attributes>
                            <basic name="key" attribute-type="Long"/>
                            <basic name="count" attribute-type="int"/>
                            <basic name="name" attribute-type="String"/>
                            <basic name="day" attribute-type="java.time.LocalDate"/>
                            <basic name="list" attribute-type="java.util.ArrayList"/>
                            <transformation name="transformed" access="FIELD">
                                <read-transformer method="read"/>
                                <write-transformer method="write"><column name="T"/></write-transformer>
                            </transformation>
                        </attributes>
                    </embeddable>
                </entity-mappings>
                """;
        List<String> options = getJavacOptions("-Aeclipselink.logging.level.processor=OFF");
        options.remove("-proc:only");
        options.add("-proc:full");
        Result result = runProject("basicAttributeTypesFromXML", options, List.of(entity), PXML40, mappings);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        // The runtime has no special type for a virtual attribute, nor for a transformation.
        Assert.assertEquals(List.of("EmbeddableType<Virtual> class_", "SingularAttribute<Virtual, ArrayList> list",
                "SingularAttribute<Virtual, Integer> count", "SingularAttribute<Virtual, LocalDate> day",
                "SingularAttribute<Virtual, Long> key", "SingularAttribute<Virtual, String> name",
                "SingularAttribute<Virtual, String> transformed"),
                getFields(result, "org/basic/Virtual", "public static volatile "));
    }

    /** The type of the elements is unknown, so the attribute is no relationship. */
    @Test
    public void testCollectionsOfUnknownType() throws Exception {
        TestFO entity = new TestFO("org.basic.Wildcards", """
                package org.basic;
                import java.util.*;
                import jakarta.persistence.*;
                @Entity
                public class Wildcards {
                    @Id int id; List<?> list; Set<?> set; Collection<?> collection; Map<?, ?> map; Map<String, ?> values;
                    Map<?, String> keys; Map<String, List<?>> nested; List<Wildcards> entities;
                    @ElementCollection(targetClass = String.class) List<?> elements;
                }
                """);
        TestFO property = new TestFO("org.basic.WildcardProperty", """
                package org.basic;
                import java.util.List;
                import jakarta.persistence.*;
                @Entity
                public class WildcardProperty {
                    @Id public int getId() { return 0; }
                    public void setId(int id) { }
                    public List<?> getList() { return null; }
                    public void setList(List<?> list) { }
                }
                """);
        Result result = runProject("collectionsOfUnknownType", getFullJavacOptions(), List.of(entity, property), PXML40, OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(List.of("EntityType<Wildcards> class_", "ListAttribute<Wildcards, String> elements",
                "ListAttribute<Wildcards, Wildcards> entities", "NumericAttribute<Wildcards, Integer> id",
                "SingularAttribute<Wildcards, Collection<?>> collection", "SingularAttribute<Wildcards, List<?>> list",
                "SingularAttribute<Wildcards, Map<?, ?>> map", "SingularAttribute<Wildcards, Map<?, String>> keys",
                "SingularAttribute<Wildcards, Map<String, ?>> values", "SingularAttribute<Wildcards, Map<String, List<?>>> nested",
                "SingularAttribute<Wildcards, Set<?>> set"),
                getFields(result, "org/basic/Wildcards", "public static volatile "));
        Assert.assertEquals(List.of("EntityType<WildcardProperty> class_", "NumericAttribute<WildcardProperty, Integer> id",
                "SingularAttribute<WildcardProperty, List<?>> list"),
                getFields(result, "org/basic/WildcardProperty", "public static volatile "));
    }

    /** A mapping file can use the binary name of an array, and the metadata has it for an array of a primitive type. */
    @Test
    public void testBinaryNamesOfArrays() throws Exception {
        String oxml = """
                <entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm" version="4.0">
                    <entity class="org.named.Arrays">
                        <named-query name="objects" result-class="[Ljava.lang.Object;"><query>SELECT a.id, a.id FROM Arrays a</query></named-query>
                        <named-native-query name="strings" result-class="[[Ljava.lang.String;"><query>SELECT 1</query></named-native-query>
                        <named-native-query name="nested" result-class="[Lorg.named.Arrays$Nested;"><query>SELECT 1</query></named-native-query>
                        <named-native-query name="longs" result-class="[[J"><query>SELECT 1</query></named-native-query>
                        <sql-result-set-mapping name="column"><column-result name="C" class="[Ljava.lang.Integer;"/></sql-result-set-mapping>
                        <attributes>
                            <id name="id"/>
                            <element-collection name="names" target-class="[Ljava.lang.String;"/>
                        </attributes>
                    </entity>
                </entity-mappings>
                """;
        TestFO entity = new TestFO("org.named.Arrays", """
                package org.named;
                import java.util.List;
                import jakarta.persistence.*;
                @Entity
                public class Arrays {
                    @Id int id; List names; @ElementCollection(targetClass = byte[].class) List data;
                    public static class Nested { }
                }
                """);
        Result result = runProject("binaryNamesOfArrays", getFullJavacOptions(), List.of(entity), PXML40, oxml);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(List.of("EntityType<Arrays> class_", "ListAttribute<Arrays, String[]> names", "ListAttribute<Arrays, byte[]> data",
                "NumericAttribute<Arrays, Integer> id", "ResultSetMapping<Integer[]> _column",
                "TypedQueryReference<Nested[]> _nested_", "TypedQueryReference<Object[]> _objects_",
                "TypedQueryReference<String[][]> _strings_", "TypedQueryReference<long[][]> _longs_"),
                getFields(result, "org/named/Arrays", "public static volatile "));
    }

    /** The Eclipse compiler also finds a nested class by its binary name, but it can't be used in the metamodel class. */
    @Test
    public void testBinaryNamesOfNestedClassesWithEclipseCompiler() throws Exception {
        String oxml = """
                <entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm" version="4.0">
                    <entity class="org.named.Item">
                        <named-native-query name="array" result-class="[Lorg.named.Item$Nested;"><query>SELECT 1</query></named-native-query>
                        <named-native-query name="nested" result-class="org.named.Item$Nested"><query>SELECT 1</query></named-native-query>
                    </entity>
                </entity-mappings>
                """;
        // This compiler only reads files.
        var sources = getSources(Files.writeString(workDir.toPath().resolve("Item.java"), """
                package org.named;
                import jakarta.persistence.*;
                @Entity
                public class Item {
                    @Id int id;
                    public static class Nested { }
                }
                """));
        compiler = new EclipseCompiler();
        List<String> options = List.of("--release", "21",
                "-Aeclipselink.canonicalmodel.use_static_factory=false", "-Aeclipselink.logging.level.processor=OFF");
        Result result = runProject("eclipseCompiler", options, sources, PXML40, oxml);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(List.of("EntityType<Item> class_", "NumericAttribute<Item, Integer> id",
                "TypedQueryReference<Nested> _nested_", "TypedQueryReference<Nested[]> _array_"),
                getFields(result, "org/named/Item", "public static volatile "));
    }

    @Test
    public void testInvalidNamesOfArrays() throws Exception {
        TestFO entity = new TestFO("org.named.Item", "package org.named; import jakarta.persistence.*; @Entity public class Item { @Id int id; }");
        for (String name : List.of("[", "[X", "[Ljava.lang.Object", "[L;")) {
            String oxml = """
                    <entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm" version="4.0">
                        <entity class="org.named.Item">
                            <named-native-query name="q" result-class="%s"><query>SELECT 1</query></named-native-query>
                        </entity>
                    </entity-mappings>
                    """.formatted(name);
            Result result = runProject("invalidNamesOfArrays" + name.length(), getFullJavacOptions(), List.of(entity), PXML40, oxml);
            Assert.assertFalse(name, result.success);
            Assert.assertEquals(List.of("The mappings of the class [org.named.Item] use the type \"" + name + "\", which is not a valid class name."),
                    result.messages);
        }
    }

    @Test
    public void testNamedStatementsAndResultSetMappings() throws Exception {
        TestFO item = new TestFO("org.named.Item", """
                package org.named;
                import jakarta.persistence.*;
                @Entity
                @NamedQuery(name = "all", query = "SELECT i FROM Item i")
                @NamedQuery(name = "typed", query = "SELECT i FROM Item i", resultClass = Item.class)
                @NamedQuery(name = "count", query = "SELECT i.id FROM Item i", resultClass = int.class)
                @NamedQuery(name = "data", query = "SELECT i.data FROM Item i", resultClass = byte[].class)
                @NamedQuery(name = "names", query = "SELECT i.names FROM Item i", resultClass = String[].class)
                @NamedStatement(name = "delete.all", statement = "DELETE FROM Item")
                @NamedNativeStatement(name = "nativeDelete", statement = "DELETE FROM ITEM")
                @SqlResultSetMapping(name = "row", classes = @ConstructorResult(targetClass = Item.Row.class, columns = @ColumnResult(name = "ID")))
                @SqlResultSetMapping(name = "entity", entities = @EntityResult(entityClass = Item.class))
                @SqlResultSetMapping(name = "date-column", columns = @ColumnResult(name = "D", type = java.util.Date.class))
                @SqlResultSetMapping(name = "number", columns = @ColumnResult(name = "N", type = long.class))
                @SqlResultSetMapping(name = "bytes", columns = @ColumnResult(name = "B", type = byte[].class))
                @SqlResultSetMapping(name = "untyped", columns = @ColumnResult(name = "D"))
                @SqlResultSetMapping(name = "several", entities = @EntityResult(entityClass = Item.class), columns = @ColumnResult(name = "D"))
                public class Item {
                    @Id int id;
                    public static class Row { public Row(Object id) { } }
                    private static class Hidden { public Hidden(Object id) { } }
                    // The same names as in the outer class.
                    @Entity
                    @NamedStatement(name = "nested", statement = "DELETE FROM Nested")
                    @SqlResultSetMapping(name = "hidden", classes = @ConstructorResult(targetClass = Item.Hidden.class, columns = @ColumnResult(name = "ID")))
                    @SqlResultSetMapping(name = "nestedEntity", entities = @EntityResult(entityClass = Nested.class))
                    public static class Nested { @Id int id; int queryNested; }
                }
                """);
        Result result = runProject("namedStatements", getFullJavacOptions(), List.of(item), PXML40, OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(List.of("EntityType<Item> class_", "EntityType<Nested> class_",
                "NumericAttribute<Item, Integer> id", "NumericAttribute<Nested, Integer> id", "NumericAttribute<Nested, Integer> queryNested",
                "ResultSetMapping<? extends Object> _hidden", "ResultSetMapping<Date> _date_column", "ResultSetMapping<Item> _entity",
                "ResultSetMapping<Long> _number", "ResultSetMapping<Nested> _nestedEntity", "ResultSetMapping<Object> _untyped",
                "ResultSetMapping<Object[]> _several", "ResultSetMapping<Row> _row", "ResultSetMapping<byte[]> _bytes",
                "StatementReference _delete_all_", "StatementReference _nativeDelete_", "StatementReference _nested_",
                "TypedQueryReference<Integer> _count_", "TypedQueryReference<Item> _all_",
                "TypedQueryReference<Item> _typed_", "TypedQueryReference<String[]> _names_", "TypedQueryReference<byte[]> _data_"),
                getFields(result, "org/named/Item", "public static volatile "));
        // The specification defines no constant for a statement.
        Assert.assertEquals(List.of("ID", "ID", "MAPPING_BYTES", "MAPPING_DATE_COLUMN", "MAPPING_ENTITY", "MAPPING_HIDDEN", "MAPPING_NESTED_ENTITY",
                "MAPPING_NUMBER", "MAPPING_ROW", "MAPPING_SEVERAL", "MAPPING_UNTYPED", "QUERY_ALL", "QUERY_COUNT",
                "QUERY_DATA", "QUERY_NAMES", "QUERY_NESTED", "QUERY_TYPED"),
                getFields(result, "org/named/Item", "public static final String ").stream().map(field -> field.substring(0, field.indexOf(' '))).toList());
    }

    @Test
    public void testNamedStatementsAndResultSetMappingsFromXML() throws Exception {
        String oxml = """
                <entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm" version="4.0">
                    <package>org.named</package>
                    <entity class="FromXML">
                        <named-statement name="xml.delete"><statement>DELETE FROM FromXML</statement></named-statement>
                        <named-native-statement name="xmlNative"><statement>DELETE FROM FROMXML</statement></named-native-statement>
                        <sql-result-set-mapping name="xmlDate"><column-result name="D" class="java.sql.Date"/></sql-result-set-mapping>
                        <sql-result-set-mapping name="xmlUntyped"><column-result name="D"/></sql-result-set-mapping>
                        <sql-result-set-mapping name="xmlEntity"><entity-result entity-class="FromXML"/></sql-result-set-mapping>
                        <attributes><id name="id"/></attributes>
                    </entity>
                </entity-mappings>
                """;
        TestFO entity = new TestFO("org.named.FromXML", "package org.named; public class FromXML { int id; }");
        // The processor runs only if there is an annotation.
        TestFO other = new TestFO("org.named.Other", "package org.named; import jakarta.persistence.*; @Entity public class Other { @Id int id; }");
        Result result = runProject("namedStatementsFromXML", getFullJavacOptions(), List.of(entity, other), PXML40, oxml);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(List.of("EntityType<FromXML> class_", "NumericAttribute<FromXML, Integer> id", "ResultSetMapping<Date> _xmlDate",
                "ResultSetMapping<FromXML> _xmlEntity", "ResultSetMapping<Object> _xmlUntyped",
                "StatementReference _xmlNative_", "StatementReference _xml_delete_"),
                getFields(result, "org/named/FromXML", "public static volatile "));
    }

    /**
     * Classes with the same simple name can not all be imported.
     */
    @Test
    public void testNamedDeclarationsWithEqualClassNames() throws Exception {
        TestFO entity = new TestFO("org.named.Date", """
                package org.named;
                import jakarta.persistence.*;
                @Entity
                @NamedQuery(name = "own", query = "SELECT d FROM Date d", resultClass = Date.class)
                @NamedStatement(name = "delete", statement = "DELETE FROM Date")
                @SqlResultSetMapping(name = "sql", columns = @ColumnResult(name = "D", type = java.sql.Date.class))
                @SqlResultSetMapping(name = "statement", entities = @EntityResult(entityClass = StatementReference.class))
                public class Date { @Id int id; }
                """);
        TestFO reference = new TestFO("org.named.StatementReference", """
                package org.named;
                import jakarta.persistence.*;
                @Entity
                @NamedStatement(name = "deleteReference", statement = "DELETE FROM StatementReference")
                public class StatementReference { @Id int id; }
                """);
        Result result = runProject("namedDeclarationsClassNames", getFullJavacOptions(), List.of(entity, reference), PXML40, OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        String sql = "jakarta.persistence.sql.ResultSetMapping<";
        Map<String, String> types = getFieldTypes(result, "org.named.Date_");
        Assert.assertEquals("jakarta.persistence.TypedQueryReference<org.named.Date>", types.get("_own_"));
        Assert.assertEquals("jakarta.persistence.StatementReference", types.get("_delete_"));
        Assert.assertEquals(sql + "java.sql.Date>", types.get("_sql"));
        Assert.assertEquals(sql + "org.named.StatementReference>", types.get("_statement"));
        Assert.assertEquals("jakarta.persistence.StatementReference", getFieldTypes(result, "org.named.StatementReference_").get("_deleteReference_"));
    }

    /** Only the statement has a field, the query has no result class. */
    @Test
    public void testNamedStatementAndQueryWithoutResultClass() throws Exception {
        TestFO entity = new TestFO("org.named.Item", """
                package org.named;
                import jakarta.persistence.*;
                @Entity
                @NamedQuery(name = "item.delete", query = "DELETE FROM Item")
                @NamedStatement(name = "item-delete", statement = "DELETE FROM Item i WHERE i.id = 1")
                public class Item { @Id int id; }
                """);
        Result result = runProject("namedStatementAndQueryWithoutResultClass", getFullJavacOptions(), List.of(entity), PXML40, OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Map<String, String> types = getFieldTypes(result, "org.named.Item_");
        Assert.assertEquals("jakarta.persistence.StatementReference", types.get("_item_delete_"));
        Assert.assertEquals("java.lang.String", types.get("QUERY_ITEM_DELETE"));
    }

    @Test
    public void testNamedDeclarationsOfEmbeddable() throws Exception {
        TestFO item = new TestFO("org.named.Item", """
                package org.named;
                import jakarta.persistence.*;
                @Entity public class Item { @Id int id; Size size; Money money; Box box; }
                """);
        TestFO box = new TestFO("org.named.Box", """
                package org.named;
                import jakarta.persistence.*;
                @Embeddable public class Box { Inner inner; }
                """);
        TestFO inner = new TestFO("org.named.Inner", """
                package org.named;
                import jakarta.persistence.*;
                @Embeddable
                @NamedStatement(name = "nested", statement = "DELETE FROM Item")
                public class Inner { int depth; }
                """);
        TestFO unused = new TestFO("org.named.Unused", """
                package org.named;
                import jakarta.persistence.*;
                @Embeddable
                @NamedStatement(name = "unused", statement = "DELETE FROM Item")
                public class Unused { int value; }
                """);
        TestFO size = new TestFO("org.named.Size", """
                package org.named;
                import jakarta.persistence.*;
                @Embeddable
                @NamedQuery(name = "sized", query = "SELECT i FROM Item i", resultClass = Item.class)
                @NamedStatement(name = "shrink", statement = "DELETE FROM Item")
                @SqlResultSetMapping(name = "width", columns = @ColumnResult(name = "W", type = int.class))
                public class Size { int width; }
                """);
        TestFO money = new TestFO("org.named.Money", """
                package org.named;
                import jakarta.persistence.*;
                @Embeddable
                @NamedNativeQuery(name = "amounts", query = "SELECT A FROM ITEM", resultClass = Long.class)
                @NamedNativeStatement(name = "reset", statement = "DELETE FROM ITEM")
                public record Money(long amount) { }
                """);
        Result result = runProject("embeddableDeclarations", getFullJavacOptions(), List.of(item, size, money, box, inner, unused), PXML40, OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertTrue(getFields(result, "org/named/Inner", "public static volatile ").contains("StatementReference _nested_"));
        Assert.assertTrue(getFields(result, "org/named/Unused", "public static volatile ").contains("StatementReference _unused_"));
        Assert.assertEquals(List.of("EmbeddableType<Size> class_", "NumericAttribute<Size, Integer> width", "ResultSetMapping<Integer> _width",
                "StatementReference _shrink_", "TypedQueryReference<Item> _sized_"),
                getFields(result, "org/named/Size", "public static volatile "));
        Assert.assertEquals(List.of("EmbeddableType<Money> class_", "NumericAttribute<Money, Long> amount", "StatementReference _reset_",
                "TypedQueryReference<Long> _amounts_"),
                getFields(result, "org/named/Money", "public static volatile "));
        Assert.assertEquals(Set.of("QUERY_SIZED", "MAPPING_WIDTH", "WIDTH"), getFieldTypes(result, "org.named.Size_").keySet().stream()
                .filter(name -> name.equals(name.toUpperCase())).filter(name -> !name.startsWith("_")).collect(java.util.stream.Collectors.toSet()));
    }

    /** A mapping file which is metadata complete replaces the annotations of an embeddable, as when it is deployed. */
    @Test
    public void testNamedDeclarationsOfMetadataCompleteEmbeddable() throws Exception {
        TestFO item = new TestFO("org.named.Item", """
                package org.named;
                import jakarta.persistence.*;
                @Entity public class Item { @Id int id; Size size; }
                """);
        TestFO size = new TestFO("org.named.Size", """
                package org.named;
                import jakarta.persistence.*;
                @Embeddable
                @NamedQuery(name = "sized", query = "SELECT i FROM Item i", resultClass = Item.class)
                @NamedStatement(name = "shrink", statement = "DELETE FROM Item")
                @SqlResultSetMapping(name = "width", columns = @ColumnResult(name = "W", type = int.class))
                public class Size { int width; }
                """);
        String oxml = """
                <entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm" version="4.0">
                    <embeddable class="org.named.Size" metadata-complete="true"/>
                </entity-mappings>
                """;
        Result result = runProject("metadataCompleteEmbeddable", getFullJavacOptions(), List.of(item, size), PXML40, oxml);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(List.of("EmbeddableType<Size> class_", "NumericAttribute<Size, Integer> width"),
                getFields(result, "org/named/Size", "public static volatile "));
        Assert.assertEquals(Set.of("class_", "width", "WIDTH"), getFieldTypes(result, "org.named.Size_").keySet());
    }

    /** An embeddable which is only reached through an entity does not belong to a unit which excludes unlisted classes. */
    @Test
    public void testNamedDeclarationsOfUnlistedEmbeddable() throws Exception {
        TestFO item = new TestFO("org.named.Item", """
                package org.named;
                import jakarta.persistence.*;
                @Entity public class Item { @Id int id; Size size; }
                """);
        TestFO size = new TestFO("org.named.Size", """
                package org.named;
                @jakarta.persistence.Embeddable
                @jakarta.persistence.NamedStatement(name = "shrink", statement = "DELETE FROM Item")
                public class Size { int width; }
                """);
        String unlisted = PXML40.replace("<exclude-unlisted-classes>false",
                "<class>org.named.Item</class><exclude-unlisted-classes>true");
        Result result = runProject("unlistedEmbeddable", getFullJavacOptions(), List.of(item, size), unlisted, OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(Set.of("class_", "width", "WIDTH"), getFieldTypes(result, "org.named.Size_").keySet());

        // A mapping file is a source of the classes of a unit too.
        String oxml = OXML40.replace("</entity-mappings>", "<embeddable class=\"org.named.Size\"/></entity-mappings>");
        result = runProject("embeddableInMappingFile", getFullJavacOptions(), List.of(item, size), unlisted, oxml);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertTrue(getFieldTypes(result, "org.named.Size_").containsKey("_shrink_"));

        // Another unit which the class belongs to is enough, the order does not matter.
        int start = unlisted.indexOf("<persistence-unit ");
        int end = unlisted.indexOf("</persistence>");
        String first = unlisted.substring(start, end);
        String second = first.replace("sample-pu", "listed").replace("<class>", "<class>org.named.Size</class><class>");
        for (String units : List.of(first + second, second + first)) {
            result = runProject("embeddableOfOtherUnit" + units.indexOf("sample-pu"), getFullJavacOptions(), List.of(item, size),
                    unlisted.substring(0, start) + units + unlisted.substring(end), OXML40);
            Assert.assertTrue(String.join("\n", result.messages), result.success);
            Assert.assertTrue(getFieldTypes(result, "org.named.Size_").containsKey("_shrink_"));
        }
    }

    /**
     * The static factory keeps the accessors and settings of the last compilation, which must not decide about the
     * next one. Each step compiles with the factory again, after a change of the mapping file.
     */
    @Test
    public void testNamedDeclarationsAfterMappingFileChange() throws Exception {
        TestFO item = new TestFO("org.named.Item", """
                package org.named;
                import jakarta.persistence.*;
                @Entity public class Item { @Id int id; @Embedded Size size; }
                """);
        TestFO size = new TestFO("org.named.Size", """
                package org.named;
                @jakarta.persistence.Embeddable
                @jakarta.persistence.NamedStatement(name = "shrink", statement = "DELETE FROM Item")
                public class Size { int width; }
                """);
        String onlyItem = "<class>org.named.Item</class><exclude-unlisted-classes>true";
        String both = "<class>org.named.Size</class>" + onlyItem;
        String listed = "<embeddable class=\"org.named.Size\"/>";
        String complete = "<embeddable class=\"org.named.Size\" metadata-complete=\"true\"/>";
        String unitComplete = "<persistence-unit-metadata><xml-mapping-metadata-complete/></persistence-unit-metadata>"
                + "<entity class=\"org.named.Item\"><attributes><id name=\"id\"/><embedded name=\"size\"/></attributes></entity>";

        // unit, classes, mapping file, has the field
        List<List<Object>> steps = List.of(
                List.of("xml-only", onlyItem, listed, true),
                List.of("xml-only", onlyItem, "", false),
                List.of("listed", both, complete, false),
                List.of("listed", both, "", true),
                List.of("listed", both, unitComplete + listed, false),
                List.of("listed", both, unitComplete, false),
                List.of("listed", both, "", true));
        for (int i = 0; i < steps.size(); i++) {
            List<Object> step = steps.get(i);
            String pxml = PXML40.replace("sample-pu", (String) step.get(0))
                    .replace("<exclude-unlisted-classes>false", (String) step.get(1));
            String oxml = OXML40.replace("</entity-mappings>", step.get(2) + "</entity-mappings>");
            Result result = runProject("change" + i, getFullJavacOptions(true), List.of(item, size), pxml, oxml);
            Assert.assertTrue(String.join("\n", result.messages), result.success);
            Assert.assertEquals("step " + i, step.get(3), getFieldTypes(result, "org.named.Size_").containsKey("_shrink_"));
        }
    }

    /** A unit which only lists the class counts, although another one maps it as a metadata complete embeddable. */
    @Test
    public void testNamedDeclarationsOfHolderInAnotherUnit() throws Exception {
        TestFO item = new TestFO("org.named.Item", """
                package org.named;
                import jakarta.persistence.*;
                @Entity public class Item { @Id int id; }
                """);
        TestFO size = new TestFO("org.named.Size", """
                package org.named;
                @jakarta.persistence.NamedStatement(name = "shrink", statement = "DELETE FROM Item")
                public class Size { int width; }
                """);
        String mapped = PXML40.replace("sample-pu", "mapped").replace("<exclude-unlisted-classes>false",
                "<mapping-file>META-INF/mapped.xml</mapping-file><exclude-unlisted-classes>true");
        String holder = PXML40.replace("sample-pu", "holder").replace("<exclude-unlisted-classes>false",
                "<class>org.named.Item</class><class>org.named.Size</class><exclude-unlisted-classes>true");
        String pxml = mapped.substring(0, mapped.indexOf("</persistence>")) + holder.substring(holder.indexOf("<persistence-unit "));
        Path mapping = workDir.toPath().resolve("holder/cp/META-INF/mapped.xml");
        Files.createDirectories(mapping.getParent());
        Files.writeString(mapping, OXML40.replace("</entity-mappings>",
                "<embeddable class=\"org.named.Size\" metadata-complete=\"true\"/></entity-mappings>"));
        Result result = runProject("holder", getFullJavacOptions(), List.of(item, size), pxml, OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertTrue(getFieldTypes(result, "org.named.Size_").containsKey("_shrink_"));
    }

    @Test
    public void testResultTypesOfQueryParser() throws Exception {
        List<JavaFileObject> sources = List.of(new TestFO("org.typed.Base", """
                package org.typed;
                import jakarta.persistence.*;
                @MappedSuperclass
                public class Base<T> { java.util.Date created; T payload; }
                """), new TestFO("org.typed.Size", """
                package org.typed;
                @jakarta.persistence.Embeddable
                public class Size { long width; }
                """), new TestFO("org.typed.Part", """
                package org.typed;
                @jakarta.persistence.Entity
                public class Part { @jakarta.persistence.Id int id; String label; }
                """), new TestFO("org.typed.Row", """
                package org.typed;
                public record Row(int id) {}
                """), new TestFO("org.typed.Item", """
                package org.typed;
                import jakarta.persistence.*;
                @Entity
                @NamedQuery(name = "entity", query = "SELECT i FROM Item i")
                @NamedQuery(name = "id", query = "SELECT i.id FROM Item i")
                @NamedQuery(name = "inherited", query = "SELECT i.created FROM Item i")
                @NamedQuery(name = "bytes", query = "SELECT i.data FROM Item i")
                @NamedQuery(name = "embedded", query = "SELECT i.size FROM Item i")
                @NamedQuery(name = "nested", query = "SELECT i.size.width FROM Item i")
                @NamedQuery(name = "toOne", query = "SELECT i.parent FROM Item i")
                @NamedQuery(name = "toOnePath", query = "SELECT i.parent.name FROM Item i")
                @NamedQuery(name = "join", query = "SELECT p FROM Item i JOIN i.parts p")
                @NamedQuery(name = "joinPath", query = "SELECT p.label FROM Item i JOIN i.parts p")
                @NamedQuery(name = "element", query = "SELECT t FROM Item i JOIN i.tags t")
                @NamedQuery(name = "mapValue", query = "SELECT VALUE(a) FROM Item i JOIN i.attributes a")
                @NamedQuery(name = "mapKey", query = "SELECT KEY(a) FROM Item i JOIN i.attributes a")
                @NamedQuery(name = "count", query = "SELECT COUNT(i) FROM Item i")
                @NamedQuery(name = "sum", query = "SELECT SUM(i.id) FROM Item i")
                @NamedQuery(name = "average", query = "SELECT AVG(i.id) FROM Item i")
                @NamedQuery(name = "max", query = "SELECT MAX(i.size.width) FROM Item i")
                @NamedQuery(name = "arithmetic", query = "SELECT i.size.width + 1 FROM Item i")
                @NamedQuery(name = "record", query = "SELECT NEW org.typed.Row(i.id) FROM Item i")
                @NamedQuery(name = "constructorOfMissing", query = "SELECT NEW org.typed.Missing(i.id) FROM Item i")
                @NamedQuery(name = "unknownAttribute", query = "SELECT i.nothing FROM Item i")
                @NamedQuery(name = "unknownEntity", query = "SELECT n FROM Nothing n")
                @NamedQuery(name = "generic", query = "SELECT i.payload FROM Item i")
                @NamedQuery(name = "literal", query = "SELECT 'x' FROM Item i")
                @NamedQuery(name = "broken", query = "SELECT FROM (")
                @NamedQuery(name = "subquery", query = "SELECT (SELECT COUNT(p) FROM Part p) FROM Item i")
                @NamedQuery(name = "any", query = "SELECT CASE WHEN i.id > 0 THEN i.name ELSE 1 END FROM Item i")
                @NamedQuery(name = "coalesce", query = "SELECT COALESCE(i.name, 'x') FROM Item i")
                @NamedQuery(name = "treat", query = "SELECT TREAT(i.parent AS Item) FROM Item i")
                @NamedQuery(name = "implicit", query = "SELECT name FROM Item")
                @NamedQuery(name = "thisPath", query = "SELECT this.parent.name FROM Item")
                @NamedQuery(name = "object", query = "SELECT OBJECT(i) FROM Item i")
                @NamedQuery(name = "in", query = "SELECT p.label FROM Item i, IN(i.parts) p")
                @NamedQuery(name = "resultVariable", query = "SELECT i.name AS n FROM Item i")
                @NamedQuery(name = "second", query = "SELECT p FROM Item i, Part p")
                @NamedQuery(name = "upperCase", query = "select I.name from Item i")
                @NamedQuery(name = "chain", query = "SELECT q.label FROM Item i JOIN i.parent p JOIN p.parts q")
                @NamedQuery(name = "length", query = "SELECT LENGTH(i.name) FROM Item i")
                @NamedQuery(name = "parentheses", query = "SELECT (i.name) FROM Item i")
                @NamedQuery(name = "idOf", query = "SELECT ID(i) FROM Item i")
                @NamedQuery(name = "versionOf", query = "SELECT VERSION(i) FROM Item i")
                @NamedQuery(name = "typeOf", query = "SELECT TYPE(i) FROM Item i")
                @NamedQuery(name = "truth", query = "SELECT COALESCE(i.flag, TRUE) FROM Item i")
                @NamedQuery(name = "huge", query = "SELECT i.id + 99999999999999999999 FROM Item i")
                @NamedQuery(name = "joinEntity", query = "SELECT p.label FROM Item i JOIN Part p ON p.id = i.id")
                @NamedQuery(name = "union", query = "SELECT i.name FROM Item i UNION SELECT p.label FROM Part p")
                @NamedQuery(name = "unionOfDifferent", query = "SELECT i.name FROM Item i UNION SELECT p.id FROM Part p")
                @NamedQuery(name = "joinWithoutSelect", query = "FROM Item i JOIN i.parts p")
                @NamedQuery(name = "notPersistent", query = "SELECT i.temporary FROM Item i")
                @NamedQuery(name = "jdbcDate", query = "SELECT {d '2027-01-01'} FROM Item i")
                @NamedQuery(name = "converted", query = "SELECT COALESCE(i.day, i.day) FROM Item i")
                @NamedQuery(name = "convertedCase", query = "SELECT CASE WHEN i.id > 0 THEN i.day ELSE i.day END FROM Item i")
                @NamedQuery(name = "convertedNullif", query = "SELECT NULLIF(i.day, i.day) FROM Item i")
                @NamedQuery(name = "convertedMax", query = "SELECT MAX(i.day) FROM Item i")
                public class Item extends Base<String> {
                    @Id int id;
                    String name;
                    byte[] data;
                    Size size;
                    @ManyToOne Item parent;
                    @OneToMany java.util.List<Part> parts;
                    @ElementCollection java.util.Set<String> tags;
                    @ElementCollection java.util.Map<String, Integer> attributes;
                    @Version long version;
                    Boolean flag;
                    java.time.DayOfWeek day;
                    @Transient String temporary;
                }
                """));
        Result result = runProject("resultTypesOfQueryParser", getFullJavacOptions(), sources, PXML40, OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(Stream.of(
                "TypedQueryReference<Date> _inherited_",
                "TypedQueryReference<Double> _average_",
                "TypedQueryReference<Integer> _id_",
                "TypedQueryReference<Integer> _length_",
                "TypedQueryReference<Integer> _mapValue_",
                "TypedQueryReference<Item> _entity_",
                "TypedQueryReference<Item> _object_",
                "TypedQueryReference<Item> _toOne_",
                "TypedQueryReference<Item> _treat_",
                "TypedQueryReference<Long> _arithmetic_",
                "TypedQueryReference<Long> _count_",
                "TypedQueryReference<Long> _max_",
                "TypedQueryReference<Long> _nested_",
                "TypedQueryReference<Long> _sum_",
                "TypedQueryReference<Object> _any_",
                "TypedQueryReference<Object> _broken_",
                "TypedQueryReference<Object> _constructorOfMissing_",
                "TypedQueryReference<Boolean> _truth_",
                "TypedQueryReference<Class> _typeOf_",
                "TypedQueryReference<DayOfWeek> _convertedMax_",
                "TypedQueryReference<Integer> _idOf_",
                "TypedQueryReference<Long> _versionOf_",
                "TypedQueryReference<DayOfWeek> _convertedCase_",
                "TypedQueryReference<DayOfWeek> _convertedNullif_",
                "TypedQueryReference<DayOfWeek> _converted_",
                "TypedQueryReference<Object> _huge_",
                "TypedQueryReference<Object> _jdbcDate_",
                "TypedQueryReference<Object> _joinWithoutSelect_",
                "TypedQueryReference<Object> _notPersistent_",
                "TypedQueryReference<Object> _unionOfDifferent_",
                "TypedQueryReference<String> _generic_",
                "TypedQueryReference<String> _joinEntity_",
                "TypedQueryReference<String> _parentheses_",
                "TypedQueryReference<String> _union_",
                "TypedQueryReference<Object> _subquery_",
                "TypedQueryReference<Object> _unknownAttribute_",
                "TypedQueryReference<Object> _unknownEntity_",
                "TypedQueryReference<Part> _join_",
                "TypedQueryReference<Part> _second_",
                "TypedQueryReference<Row> _record_",
                "TypedQueryReference<Size> _embedded_",
                "TypedQueryReference<String> _chain_",
                "TypedQueryReference<String> _coalesce_",
                "TypedQueryReference<String> _element_",
                "TypedQueryReference<String> _implicit_",
                "TypedQueryReference<String> _in_",
                "TypedQueryReference<String> _joinPath_",
                "TypedQueryReference<String> _literal_",
                "TypedQueryReference<String> _mapKey_",
                "TypedQueryReference<String> _resultVariable_",
                "TypedQueryReference<String> _thisPath_",
                "TypedQueryReference<String> _toOnePath_",
                "TypedQueryReference<String> _upperCase_",
                "TypedQueryReference<byte[]> _bytes_").sorted().toList(),
                getFields(result, "org/typed/Item", "public static volatile ").stream()
                        .filter(field -> field.startsWith("TypedQueryReference")).sorted().toList());
    }

    @Test
    public void testResultTypesOfConfiguredParser() throws Exception {
        TestFO item = new TestFO("org.typed.Item", """
                package org.typed;
                import jakarta.persistence.*;
                @Entity
                @NamedQuery(name = "own", query = "SELECT i FROM Item i")
                @NamedQuery(name = "unknown", query = "SELECT i.id FROM Item i")
                @NamedQuery(name = "two", query = "SELECT i.id, i.id FROM Item i")
                @NamedQuery(name = "delete", query = "DELETE FROM Item i")
                public class Item { @Id int id; }
                """);
        // The processor option replaces the property of the persistence unit.
        for (String parser : List.of(OwnParser.class.getName(), "org.typed.NoParser")) {
            List<String> options = new ArrayList<>(getFullJavacOptions());
            options.add("-Aeclipselink.jpql.parser=" + parser);
            options.removeIf(option -> option.startsWith("-Aeclipselink.logging.level.processor="));
            Result result = runProject("configuredParser" + parser, options, List.of(item), PXML40, OXML40);
            Assert.assertTrue(String.join("\n", result.messages), result.success);
            // Only a parser which can not be used is reported, and only once for all queries.
            Assert.assertEquals(String.join("\n", result.messages), parser.startsWith("org.typed") ? 1 : 0,
                    result.messages.stream().filter(message -> message.contains("query parser " + parser + " can not be used")).count());
            List<String> fields = getFields(result, "org/typed/Item", "public static volatile ");
            Assert.assertTrue(fields.toString(), fields.contains("TypedQueryReference<" + (parser.startsWith("org.typed") ? "Object" : "String") + "> _own_"));
            Assert.assertTrue(fields.toString(), fields.contains("TypedQueryReference<Object> _unknown_"));
            // What the parser does not answer, or no parser can be loaded for.
            Assert.assertTrue(fields.toString(), fields.contains("TypedQueryReference<Object[]> _two_"));
            Assert.assertFalse(fields.toString(), fields.stream().anyMatch(field -> field.endsWith(" _delete_")));
        }
    }

    /** A parser which knows one query. */
    public static final class OwnParser implements JPAQueryBuilder {
        @Override
        public String getResultTypeName(CharSequence jpqlQuery, JPQLTypeModel model) {
            return jpqlQuery.toString().startsWith("SELECT i FROM") && model.getEntityClassName("Item") != null ? String.class.getName() : null;
        }

        @Override
        public void setValidationLevel(String level) {
        }

        @Override
        public DatabaseQuery buildQuery(CharSequence jpqlQuery, AbstractSession session) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Expression buildSelectionCriteria(String entityName, String selectionCriteria, AbstractSession session) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void populateQuery(CharSequence jpqlQuery, DatabaseQuery query, AbstractSession session) {
            throw new UnsupportedOperationException();
        }
    }

    /**
     * The property of the persistence unit names the parser if there is no processor option.
     */
    @Test
    public void testParserOfPersistenceUnit() throws Exception {
        TestFO item = new TestFO("org.typed.Item", """
                package org.typed;
                import jakarta.persistence.*;
                @Entity
                @NamedQuery(name = "own", query = "SELECT i FROM Item i")
                public class Item { @Id int id; }
                """);
        String pxml = PXML40.replace("<properties>",
                "<properties><property name=\"eclipselink.jpql.parser\" value=\"" + OwnParser.class.getName() + "\"/>");
        Result result = runProject("parserOfPersistenceUnit", getFullJavacOptions(), List.of(item), pxml, OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        List<String> fields = getFields(result, "org/typed/Item", "public static volatile ");
        Assert.assertTrue(fields.toString(), fields.contains("TypedQueryReference<String> _own_"));
    }

    /**
     * A build which fails on warnings still works without the parser.
     */
    @Test
    public void testMissingParserIsNoWarning() throws Exception {
        TestFO item = new TestFO("org.typed.Item", """
                package org.typed;
                import jakarta.persistence.*;
                @Entity
                @NamedQuery(name = "one", query = "SELECT i FROM Item i")
                public class Item { @Id int id; }
                """);
        List<String> options = List.of("-proc:full", "-Werror", "-Aeclipselink.canonicalmodel.use_static_factory=false",
                "-Aeclipselink.jpql.parser=org.typed.NoParser");
        Result result = runProject("missingParser", options, List.of(item), PXML40, OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertTrue(String.join("\n", result.messages),
                result.messages.stream().anyMatch(message -> message.contains("org.typed.NoParser")));
    }

    /**
     * An incremental build compiles only some classes of the persistence unit, the other ones are class files.
     */
    @Test
    public void testResultTypesOfCompiledClasses() throws Exception {
        List<JavaFileObject> compiled = List.of(new TestFO("org.inc.Base", """
                package org.inc;
                import jakarta.persistence.*;
                @MappedSuperclass
                public class Base<T> { @Id long id; T payload; }
                """), new TestFO("org.inc.Size", """
                package org.inc;
                @jakarta.persistence.Embeddable
                public class Size { int width; }
                """), new TestFO("org.inc.Part", """
                package org.inc;
                import jakarta.persistence.*;
                @Entity
                public class Part extends Base<String> { String label; @Embedded Size size; }
                """), new TestFO("org.inc.Named", """
                package org.inc;
                import jakarta.persistence.*;
                @Entity(name = "Other")
                public class Named { @Id int id; }
                """), new TestFO("org.inc.other.Far", """
                package org.inc.other;
                import jakarta.persistence.*;
                @Entity
                public class Far { @Id int id; }
                """));
        TestFO item = new TestFO("org.inc.Item", """
                package org.inc;
                import jakarta.persistence.*;
                @Entity
                @NamedQuery(name = "entity", query = "SELECT p FROM Part p")
                @NamedQuery(name = "label", query = "SELECT p.label FROM Part p")
                @NamedQuery(name = "inherited", query = "SELECT p.id FROM Part p")
                @NamedQuery(name = "generic", query = "SELECT p.payload FROM Part p")
                @NamedQuery(name = "nested", query = "SELECT p.size.width FROM Part p")
                @NamedQuery(name = "toOne", query = "SELECT i.part.label FROM Item i")
                @NamedQuery(name = "own", query = "SELECT i.payload FROM Item i")
                @NamedQuery(name = "named", query = "SELECT o FROM Other o")
                @NamedQuery(name = "far", query = "SELECT f FROM Far f")
                public class Item extends Base<Integer> { @ManyToOne Part part; @ManyToOne org.inc.other.Far far; }
                """);
        Result first = runProject("compiled", getFullJavacOptions(), compiled, PXML40, OXML40);
        Assert.assertTrue(String.join("\n", first.messages), first.success);
        compiledClasses.add(first.binOut);
        Result result = runProject("incremental", getFullJavacOptions(), List.of(item), PXML40, OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(List.of("TypedQueryReference<Far> _far_", "TypedQueryReference<Integer> _nested_",
                "TypedQueryReference<Integer> _own_", "TypedQueryReference<Long> _inherited_", "TypedQueryReference<Named> _named_",
                "TypedQueryReference<Part> _entity_", "TypedQueryReference<String> _generic_", "TypedQueryReference<String> _label_",
                "TypedQueryReference<String> _toOne_"),
                getFields(result, "org/inc/Item", "public static volatile ").stream()
                        .filter(field -> field.startsWith("TypedQueryReference")).toList());
        // The classes which are not compiled now get no new metamodel classes.
        Assert.assertFalse(new File(result.srcOut, "org/inc/Part_.java").exists());

        // A unit which excludes other classes does not know the ones it does not list.
        String listed = PXML40.replace("<exclude-unlisted-classes>false", """
                <class>org.inc.Item</class><class>org.inc.Base</class><class>org.inc.other.Far</class>
                <exclude-unlisted-classes>true""");
        result = runProject("listed", getFullJavacOptions(), List.of(item), listed, OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        List<String> fields = getFields(result, "org/inc/Item", "public static volatile ");
        Assert.assertTrue(fields.toString(), fields.contains("TypedQueryReference<Far> _far_"));
        Assert.assertTrue(fields.toString(), fields.contains("TypedQueryReference<Object> _entity_"));
    }

    @Test
    public void testReferencesWithoutResultClass() throws Exception {
        TestFO item = new TestFO("org.named.Item", """
                package org.named;
                import jakarta.persistence.*;
                @Entity
                @NamedQuery(name = "one", query = "SELECT i FROM Item i")
                @NamedQuery(name = "noSelect", query = "FROM Item")
                @NamedQuery(name = "constructor", query = "SELECT NEW java.lang.String(i.name) FROM Item i")
                @NamedQuery(name = "two", query = "SELECT i.id, i.name FROM Item i")
                @NamedQuery(name = "union", query = "SELECT i.id, i.name FROM Item i UNION SELECT i.id, i.name FROM Item i")
                @NamedQuery(name = "update", query = "UPDATE Item i SET i.name = 'x'")
                @NamedQuery(name = "function", query = "SELECT CONCAT(i.name, ', ', 'it''s') FROM Item i ORDER BY i.id, i.name")
                @NamedQuery(name = "distinct", query = "select distinct i.id,i.name from Item i")
                @NamedQuery(name = "path", query = "SELECT i.order, i.id FROM Item i")
                @NamedQuery(name = "noFrom", query = "WHERE id IN (1, 2) ORDER BY name, id")
                @NamedQuery(name = "parentheses", query = "(SELECT i.id, i.name FROM Item i) UNION (SELECT i.id, i.name FROM Item i)")
                @NamedQuery(name = "delete", query = "DELETE FROM Item i")
                @NamedNativeQuery(name = "nativeAny", query = "SELECT * FROM ITEM")
                @NamedNativeQuery(name = "nativeMapping", query = "SELECT * FROM ITEM", resultSetMapping = "name")
                @NamedNativeQuery(name = "nativeColumn", query = "SELECT ID FROM ITEM", columns = @ColumnResult(name = "ID", type = long.class))
                @NamedNativeQuery(name = "nativeEntity", query = "SELECT * FROM ITEM", entities = @EntityResult(entityClass = Item.class))
                @NamedNativeQuery(name = "nativeSeveral", query = "SELECT ID, NAME FROM ITEM",
                        columns = {@ColumnResult(name = "ID"), @ColumnResult(name = "NAME")})
                @NamedStoredProcedureQuery(name = "rows", procedureName = "P", resultClasses = Item.class)
                @NamedStoredProcedureQuery(name = "mapped", procedureName = "P", resultSetMappings = "name")
                @NamedStoredProcedureQuery(name = "any", procedureName = "P",
                        parameters = @StoredProcedureParameter(name = "p", type = int.class, mode = ParameterMode.OUT))
                @NamedStoredProcedureQuery(name = "twoClasses", procedureName = "P", resultClasses = {Item.class, Item.class})
                @NamedStoredProcedureQuery(name = "twoMappings", procedureName = "P", resultSetMappings = {"name", "name"})
                @SqlResultSetMapping(name = "name", columns = @ColumnResult(name = "NAME", type = String.class))
                public class Item { @Id int id; String name; }
                """);
        Result result = runProject("referencesWithoutResultClass", getFullJavacOptions(), List.of(item), PXML40, OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(List.of(
                "TypedQueryReference<Item> _nativeEntity_", "TypedQueryReference<Item> _noSelect_",
                "TypedQueryReference<Item> _one_", "TypedQueryReference<Item> _rows_", "TypedQueryReference<Long> _nativeColumn_",
                "TypedQueryReference<Object> _nativeAny_", "TypedQueryReference<Object> _noFrom_", "TypedQueryReference<Object[]> _any_",
                "TypedQueryReference<Object[]> _distinct_", "TypedQueryReference<Object[]> _nativeSeveral_", "TypedQueryReference<Object[]> _parentheses_",
                "TypedQueryReference<Object[]> _path_", "TypedQueryReference<Object[]> _two_",
                "TypedQueryReference<Object[]> _union_", "TypedQueryReference<String> _constructor_",
                "TypedQueryReference<String> _function_", "TypedQueryReference<String> _mapped_",
                "TypedQueryReference<String> _nativeMapping_"),
                getFields(result, "org/named/Item", "public static volatile ").stream()
                        .filter(field -> field.startsWith("TypedQueryReference")).toList());
    }

    /** The mapping of a native query may be declared by another class, and it may change between compilations. */
    @Test
    public void testReferenceTypeOfMappingOfAnotherClass() throws Exception {
        TestFO size = new TestFO("org.named.Size", """
                package org.named;
                @jakarta.persistence.Embeddable
                @jakarta.persistence.NamedNativeQuery(name = "sizes", query = "SELECT W FROM ITEM", resultSetMapping = "width")
                public class Size { int width; }
                """);
        TestFO holder = new TestFO("org.named.Holder", """
                package org.named;
                @jakarta.persistence.NamedNativeQuery(name = "held", query = "SELECT W FROM ITEM", resultSetMapping = "width")
                public class Holder { }
                """);
        for (String type : List.of("Integer", "String", "Long")) {
            TestFO item = new TestFO("org.named.Item", """
                    package org.named;
                    import jakarta.persistence.*;
                    @Entity
                    @SqlResultSetMapping(name = "width", columns = @ColumnResult(name = "W", type = %s.class))
                    public class Item { @Id int id; Size size; }
                    """.formatted(type));
            Result result = runProject("mappingOfAnotherClass" + type, getFullJavacOptions(true), List.of(item, size, holder), PXML40, OXML40);
            Assert.assertTrue(String.join("\n", result.messages), result.success);
            String reference = "TypedQueryReference<" + type + ">";
            Assert.assertTrue(getFields(result, "org/named/Size", "public static volatile ").contains(reference + " _sizes_"));
            Assert.assertTrue(getFields(result, "org/named/Holder", "public static volatile ").contains(reference + " _held_"));
        }
    }

    @Test
    public void testNamedDeclarationsClash() throws Exception {
        TestFO entity = new TestFO("org.named.Clash", """
                package org.named;
                import jakarta.persistence.*;
                @Entity
                @NamedEntityGraph(name = "same")
                @SqlResultSetMapping(name = "same", entities = @EntityResult(entityClass = Clash.class))
                @SqlResultSetMapping(name = "attribute", entities = @EntityResult(entityClass = Clash.class))
                @NamedStatement(name = "delete.all", statement = "DELETE FROM Clash")
                @NamedStatement(name = "delete-all", statement = "DELETE FROM Clash")
                @SqlResultSetMapping(name = "CONSTANT", entities = @EntityResult(entityClass = Clash.class))
                @NamedStatement(name = "OTHER", statement = "DELETE FROM Clash")
                @NamedQuery(name = "find.all", query = "SELECT c FROM Clash c", resultClass = Clash.class)
                @NamedNativeStatement(name = "find-all", statement = "DELETE FROM CLASH")
                public class Clash { @Id int id; int _attribute; int _constant; int _other_; }
                """);
        Result result = runProject("namedDeclarationsClash", getFullJavacOptions(), List.of(entity), PXML40, OXML40);
        Assert.assertFalse("Compilation must fail", result.success);
        String messages = String.join("\n", result.messages);
        for (String message : List.of(
                "The result set mapping [CONSTANT] and the name constant of the attribute [_constant] in the class [org.named.Clash]"
                        + " have the same field [_CONSTANT]",
                "The named statement [OTHER] and the name constant of the attribute [_other_] in the class [org.named.Clash]"
                        + " have the same field [_OTHER_]",
                "The named entity graph [same] and the result set mapping [same] in the class [org.named.Clash] have the same field [_same]",
                "The result set mapping [attribute] and the attribute [_attribute] in the class [org.named.Clash] have the same field [_attribute]",
                "The named statement [find-all] and the named query [find.all] in the class [org.named.Clash] have the same field [_find_all_]",
                "The named statement [delete-all] and the named statement [delete.all] in the class [org.named.Clash] have the same field [_delete_all_]")) {
            Assert.assertTrue(messages, messages.contains(message));
        }
        Assert.assertFalse(messages, messages.contains("already defined"));
    }

    private static final TestFO REPOSITORY = new TestFO("jakarta.data.repository.Repository", """
            package jakarta.data.repository;
            public @interface Repository { }
            """);

    private static final TestFO DISCOVERED = new TestFO("org.eligible.Discovered", """
            package org.eligible;
            @jakarta.persistence.spi.Discoverable
            @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.CLASS)
            public @interface Discovered { }
            """);

    /** Return the names and the modifiers of the generated classes, for example "Outer_.Inner_". */
    private static Map<String, String> getGeneratedClasses(Result result) throws Exception {
        Map<String, String> classes = new TreeMap<>();
        try (URLClassLoader loader = new URLClassLoader(new URL[] {result.binOut.toURI().toURL()}, getTestClassLoader());
                Stream<Path> files = Files.walk(result.srcOut.toPath())) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                String name = result.srcOut.toPath().relativize(file).toString().replace(File.separatorChar, '.');
                addClass(classes, loader.loadClass(name.substring(0, name.length() - ".java".length())));
            }
        }
        return classes;
    }

    private static ClassLoader getTestClassLoader() {
        return TestProcessor40.class.getClassLoader();
    }

    private static void addClass(Map<String, String> classes, Class<?> type) {
        Assert.assertFalse(type.getName(), type.isInterface() || type.isEnum() || type.isRecord());
        classes.put(type.getCanonicalName(), Modifier.toString(type.getModifiers()));
        for (Class<?> nested : type.getDeclaredClasses()) {
            addClass(classes, nested);
        }
    }

    /**
     * A class with a discoverable annotation has a metamodel class, although it is not managed.
     */
    @Test
    public void testEligibleTypes() throws Exception {
        TestFO types = new TestFO("org.eligible.Types", """
                package org.eligible;
                import jakarta.persistence.*;
                import jakarta.persistence.query.*;
                public interface Types {
                    @Converter class Conv implements AttributeConverter<String, String> {
                        public String convertToDatabaseColumn(String value) { return value; }
                        public String convertToEntityAttribute(String value) { return value; }
                    }
                    @EntityListener class Listener { @PrePersist void persist(Object entity) { } }
                    @SequenceGenerator(name = "seq") class Sequence { }
                    @TableGenerator(name = "tab") enum Table { ONE }
                    @Discovered record Custom(int id) { }
                    @NamedStatement(name = "s", statement = "DELETE FROM Item") @interface Annotation { }
                    @NamedQuery(name = "g", query = "SELECT i FROM Item i", resultClass = Item.class)
                    abstract sealed class Generic<T extends Number> permits Sub { protected static class Plain { } }
                    final class Sub extends Generic<Integer> { @JakartaQuery("SELECT i FROM Item i") static Object find() { return null; } }
                    interface NativeQueries { @NativeQuery("SELECT 1") Object one(); }
                    interface Statements { @JakartaStatement("DELETE FROM Item") int delete(); }
                    interface NativeStatements { @NativeStatement("DELETE FROM ITEM") int delete(); }
                    class Plain { @PrePersist void persist() { } }
                    class Private { @Converter private static class Hidden { } }
                }
                """);
        TestFO repository = new TestFO("org.eligible.Library", """
                package org.eligible;
                @jakarta.data.repository.Repository interface Library { }
                """);
        TestFO item = new TestFO("org.eligible.Item", """
                package org.eligible;
                import jakarta.persistence.*;
                @Entity public class Item { @Id int id; }
                """);
        Result result = runProject("eligibleTypes", getFullJavacOptions(), List.of(REPOSITORY, DISCOVERED, types, repository, item), PXML40, OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Map<String, String> classes = getGeneratedClasses(result);
        List<String> nested = List.of("Annotation", "Conv", "Custom", "Generic", "Listener", "NativeQueries", "NativeStatements",
                "Sequence", "Statements", "Sub", "Table");
        Assert.assertEquals(Stream.concat(Stream.of("org.eligible.Item_", "org.eligible.Library_", "org.eligible.Types_"),
                nested.stream().map(name -> "org.eligible.Types_." + name + "_")).collect(Collectors.toCollection(TreeSet::new)), classes.keySet());
        Assert.assertEquals("abstract", classes.get("org.eligible.Library_"));
        for (String name : nested) {
            Map<String, String> fields = getFieldTypes(result, "org.eligible.Types_$" + name + "_");
            Assert.assertEquals(name, switch (name) {
                case "Annotation" -> Map.of("_s_", "jakarta.persistence.StatementReference");
                case "Generic" -> Map.of("QUERY_G", "java.lang.String", "_g_", "jakarta.persistence.TypedQueryReference<org.eligible.Item>");
                default -> Map.of();
            }, fields);
        }
        try (URLClassLoader loader = new URLClassLoader(new URL[] {result.binOut.toURI().toURL()}, getTestClassLoader())) {
            Assert.assertEquals(loader.loadClass("org.eligible.Types$Generic"),
                    loader.loadClass("org.eligible.Types_$Generic_").getAnnotation(StaticMetamodel.class).value());
            Assert.assertEquals(Object.class, loader.loadClass("org.eligible.Types_$Sub_").getSuperclass());
        }
    }

    /**
     * All the elements which are declared by the annotations of a class have a constant or a field.
     */
    @Test
    public void testNamedDeclarationsOfUnmanagedClass() throws Exception {
        TestFO queries = new TestFO("org.eligible.Queries", """
                package org.eligible;
                import jakarta.persistence.*;
                import jakarta.persistence.query.*;
                @NamedQueries({@NamedQuery(name = "all", query = "SELECT i FROM Item i", resultClass = Item.class),
                        @NamedQuery(name = "untyped", query = "SELECT i FROM Item i")})
                @NamedNativeQuery(name = "nat", query = "SELECT NAME FROM ITEM", resultClass = String.class)
                @NamedStatement(name = "one", statement = "DELETE FROM Item")
                @NamedStatement(name = "two", statement = "DELETE FROM Item")
                @NamedNativeStatement(name = "three", statement = "DELETE FROM ITEM")
                @SqlResultSetMapping(name = "item", entities = @EntityResult(entityClass = Item.class))
                @SqlResultSetMapping(name = "name", columns = @ColumnResult(name = "N", type = String.class))
                @NamedEntityGraph(name = "graph")
                public class Queries { @JakartaQuery("SELECT i FROM Item i") static Object find() { return null; } }
                """);
        TestFO procedures = new TestFO("org.eligible.Procedures", """
                package org.eligible;
                import jakarta.persistence.*;
                @NamedStoredProcedureQuery(name = "first", procedureName = "P", resultClasses = Item.class)
                @NamedStoredProcedureQuery(name = "second", procedureName = "Q")
                public interface Procedures { }
                """);
        TestFO item = new TestFO("org.eligible.Item", """
                package org.eligible;
                import jakarta.persistence.*;
                @Entity public class Item { @Id int id; }
                """);
        TestFO descriptor = new TestFO("org.eligible.package-info", """
                @jakarta.persistence.NamedStatement(name = "package", statement = "DELETE FROM Item")
                package org.eligible;
                """);
        Result result = runProject("unmanagedClass", getFullJavacOptions(), List.of(queries, procedures, item, descriptor), PXML40, OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(Set.of("org.eligible.Item_", "org.eligible.Procedures_", "org.eligible.Queries_"), getGeneratedClasses(result).keySet());
        String string = "java.lang.String";
        String statement = "jakarta.persistence.StatementReference";
        String query = "jakarta.persistence.TypedQueryReference<";
        String mapping = "jakarta.persistence.sql.ResultSetMapping<";
        Assert.assertEquals(new TreeMap<>(Map.ofEntries(Map.entry("QUERY_ALL", string), Map.entry("QUERY_NAT", string),
                Map.entry("QUERY_UNTYPED", string), Map.entry("MAPPING_ITEM", string), Map.entry("MAPPING_NAME", string),
                Map.entry("_all_", query + "org.eligible.Item>"), Map.entry("_nat_", query + string + ">"),
                Map.entry("_untyped_", query + "org.eligible.Item>"),
                Map.entry("_one_", statement), Map.entry("_two_", statement), Map.entry("_three_", statement),
                Map.entry("_item", mapping + "org.eligible.Item>"), Map.entry("_name", mapping + string + ">"))),
                new TreeMap<>(getFieldTypes(result, "org.eligible.Queries_")));
        Assert.assertEquals(Map.of("QUERY_FIRST", string, "QUERY_SECOND", string, "_first_", query + "org.eligible.Item>",
                "_second_", query + "java.lang.Object[]>"), getFieldTypes(result, "org.eligible.Procedures_"));
    }

    @Test
    public void testNamedDeclarationsClashOfUnmanagedClass() throws Exception {
        TestFO queries = new TestFO("org.eligible.Clash", """
                package org.eligible;
                import jakarta.persistence.*;
                @NamedStatement(name = "delete.all", statement = "DELETE FROM Item")
                @NamedNativeStatement(name = "delete-all", statement = "DELETE FROM ITEM")
                public interface Clash { }
                """);
        Result result = runProject("unmanagedClash", getFullJavacOptions(), List.of(queries), PXML40, OXML40);
        Assert.assertFalse("Compilation must fail", result.success);
        String messages = String.join("\n", result.messages);
        Assert.assertTrue(messages, messages.contains("in the class [org.eligible.Clash] have the same field [_delete_all_]"));
    }

    /**
     * An unlisted class does not belong to the persistence unit if the unlisted classes are excluded.
     */
    @Test
    public void testEligibleTypesOfUnits() throws Exception {
        int start = PXML40.indexOf("<persistence-unit ");
        int end = PXML40.indexOf("</persistence>");
        String unit = PXML40.substring(start, end);
        String listed = unit.replace("<exclude-unlisted-classes>false</exclude-unlisted-classes>",
                "<class>org.eligible.Listed</class><exclude-unlisted-classes>true</exclude-unlisted-classes>");
        TestFO first = new TestFO("org.eligible.Listed", """
                package org.eligible;
                @jakarta.persistence.NamedStatement(name = "s", statement = "DELETE FROM Item") public class Listed { }
                """);
        TestFO second = new TestFO("org.eligible.Unlisted", """
                package org.eligible;
                @jakarta.persistence.NamedStatement(name = "u", statement = "DELETE FROM Item") public class Unlisted { }
                """);
        Result result = runProject("listed", getFullJavacOptions(), List.of(first, second),
                PXML40.substring(0, start) + listed + PXML40.substring(end), OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(Set.of("org.eligible.Listed_"), getGeneratedClasses(result).keySet());

        result = runProject("both", getFullJavacOptions(), List.of(first, second), PXML40.substring(0, start) + listed
                + unit.replace("sample-pu", "other-pu") + PXML40.substring(end), OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(Set.of("org.eligible.Listed_", "org.eligible.Unlisted_"), getGeneratedClasses(result).keySet());
    }

    /**
     * A repository may already have a metamodel class, for example the one of another processor.
     */
    @Test
    public void testExistingMetamodelClass() throws Exception {
        TestFO repository = new TestFO("org.eligible.Library", """
                package org.eligible;
                @jakarta.data.repository.Repository public interface Library { }
                """);
        TestFO existing = new TestFO("org.eligible.Library_", """
                package org.eligible;
                @jakarta.persistence.metamodel.StaticMetamodel(Library.class) public class Library_ { }
                """);
        Result result = runProject("existing", getWarningOptions(), List.of(REPOSITORY, repository, existing), PXML40, OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertFalse(String.join("\n", result.messages), result.messages.stream().anyMatch(message -> message.contains("Library")));
        Assert.assertEquals(Set.of(), getGeneratedClasses(result).keySet());
    }

    /**
     * The static factory still knows the class of the last compilation.
     */
    @Test
    public void testChangedClassWithStaticFactory() throws Exception {
        String statement = "@NamedStatement(name = \"%s\", statement = \"DELETE FROM Item\")";
        changeClass("first", statement.formatted("first"), Set.of("_first_"));
        changeClass("second", statement.formatted("second"), Set.of("_second_"));
        changeClass("entity", "@Entity " + statement.formatted("second"), Set.of("class_", "ID", "id", "_second_"));
        changeClass("noEntity", statement.formatted("second"), Set.of("_second_"));
        changeClass("nothing", "", Set.of());
        changeClass("statement", statement.formatted("first"), Set.of("_first_"));
    }

    private void changeClass(String name, String annotations, Set<String> fields) throws Exception {
        TestFO type = new TestFO("org.eligible.Changed", """
                package org.eligible;
                import jakarta.persistence.*;
                %s public class Changed { @Id int id; }
                """.formatted(annotations));
        Result result = runProject(name, getFullJavacOptions(true), List.of(type), PXML40.replace("sample-pu", "changed-class-pu"), OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        if (fields.isEmpty()) {
            Assert.assertEquals(Set.of(), getGeneratedClasses(result).keySet());
        } else {
            Assert.assertEquals(annotations, fields, getFieldTypes(result, "org.eligible.Changed_").keySet());
        }
    }

    /**
     * The processor gets all the classes, but it must not even look for a persistence unit without a relevant annotation.
     */
    @Test
    public void testNoRelevantAnnotation() throws Exception {
        TestFO type = new TestFO("org.eligible.Plain", """
                package org.eligible;
                @Deprecated public class Plain { @Override public String toString() { return ""; } }
                """);
        Result result = runProject("noRelevantAnnotation", getJavacOptions("-Aeclipselink.logging.level.processor=FINE"), List.of(type), PXML40, OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(Set.of(), getGeneratedClasses(result).keySet());
        Assert.assertFalse(String.join("\n", result.messages), result.messages.stream().anyMatch(message -> message.contains("Creating")));
    }

    /**
     * A project without the Persistence API can have the processor on its path, as a part of eclipselink.jar for example.
     */
    @Test
    public void testNoPersistenceApi() throws Exception {
        TestFO plain = new TestFO("org.eligible.Plain", "package org.eligible; public class Plain { }");
        TestFO annotated = new TestFO("org.eligible.Annotated", """
                package org.eligible;
                @Deprecated public class Annotated { @Override public String toString() { return ""; } }
                """);
        TestFO repository = new TestFO("org.eligible.Library", """
                package org.eligible;
                @jakarta.data.repository.Repository public interface Library { }
                """);
        // The processor, the metadata and the core of EclipseLink, but no API.
        URL[] urls = Stream.of(CanonicalModelProcessor.class, MetadataClass.class, SessionLog.class)
                .map(type -> type.getProtectionDomain().getCodeSource().getLocation()).toArray(URL[]::new);
        for (List<TestFO> sources : List.of(List.of(plain), List.of(annotated), List.of(REPOSITORY, repository))) {
            try (URLClassLoader loader = new NoPersistenceApiLoader(urls)) {
                Processor processor = (Processor) loader.loadClass(CanonicalModelProcessor.class.getName()).getConstructor().newInstance();
                DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
                CompilationTask task = ToolProvider.getSystemJavaCompiler().getTask(null, null, diagnostics,
                        List.of("-proc:full", "-classpath", workDir.getPath(), "-d", workDir.getPath()), null, sources);
                task.setProcessors(List.of(processor));
                Assert.assertTrue(diagnostics.getDiagnostics().toString(), task.call());
            }
        }
        Assert.assertFalse(new File(workDir, "org/eligible/Library_.class").exists());
    }

    private static final class NoPersistenceApiLoader extends URLClassLoader {
        private NoPersistenceApiLoader(URL[] urls) {
            super(urls, ClassLoader.getPlatformClassLoader());
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            // The platform class loader finds the classes of all modules, if the tests run as a module.
            if (name.startsWith("jakarta.")) {
                throw new ClassNotFoundException(name);
            }
            if (!name.startsWith("org.eclipse.persistence.")) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                return loaded == null ? findClass(name) : loaded;
            }
        }
    }

    /** Each module must be able to read the types referenced by its generated sources. */
    @Test
    public void testRepositoriesInDifferentModules() throws Exception {
        Path root = workDir.toPath();
        Path src = root.resolve("src");
        Path out = Files.createDirectories(root.resolve("out"));
        Path generated = Files.createDirectories(root.resolve("generated"));
        Path xml = Files.writeString(root.resolve("persistence.xml"), PXML40);
        Path data = Files.createDirectories(src.resolve("data/jakarta/data/repository"));
        Files.writeString(src.resolve("data/module-info.java"), "module data { exports jakarta.data.repository; }");
        Files.writeString(data.resolve("Repository.java"), REPOSITORY.getCharContent(true));
        for (String name : List.of("books", "authors")) {
            Path pkg = Files.createDirectories(src.resolve(name).resolve(name));
            String requires = name.equals("books") ? "requires jakarta.persistence;" : "";
            Files.writeString(pkg.getParent().resolve("module-info.java"), "module " + name + " { requires data; " + requires + " }");
            Files.writeString(pkg.resolve("Library.java"), "package " + name + "; @jakarta.data.repository.Repository public interface Library { }");
        }

        var compiler = ToolProvider.getSystemJavaCompiler();
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        String api = Path.of(Entity.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        try (var manager = compiler.getStandardFileManager(diagnostics, null, null); var paths = Files.walk(src)) {
            var sources = manager.getJavaFileObjectsFromPaths(paths.filter(p -> p.toString().endsWith(".java")).toList());
            List<String> options = getFullJavacOptions();
            options.addAll(List.of("--module-path", api, "--module-source-path", src.toString(),
                    "-d", out.toString(), "-s", generated.toString(), "-Aeclipselink.persistencexml=" + xml));
            var task = compiler.getTask(null, manager, diagnostics, options, null, sources);
            task.setProcessors(List.of(new CanonicalModelProcessor()));
            boolean success = task.call();
            Assert.assertTrue(diagnostics.getDiagnostics().toString(), success);
        }
        Assert.assertTrue(Files.exists(out.resolve("books/books/Library_.class")));
        Assert.assertFalse(Files.exists(generated.resolve("authors/authors/Library_.java")));
    }

    /** An XML-listed converter belongs to the unit even when unlisted classes are excluded. */
    @Test
    public void testConverterListedInMappingFile() throws Exception {
        String code = """
                package org.eligible;
                @jakarta.persistence.Converter
                public class CodeConverter implements jakarta.persistence.AttributeConverter<Integer, String> {
                    public String convertToDatabaseColumn(Integer value) { return value.toString(); }
                    public Integer convertToEntityAttribute(String value) { return Integer.valueOf(value); }
                }
                """;
        String xml = OXML40.replace("</entity-mappings>", """
                <converter class="org.eligible.CodeConverter"/>
                </entity-mappings>""");
        Result result = runProject("converter", getFullJavacOptions(), List.of(
                new TestFO("org.eligible.CodeConverter", code),
                new TestFO("org.eligible.Unlisted", code.replace("CodeConverter", "Unlisted"))),
                PXML40.replace(">false</exclude-unlisted-classes>", ">true</exclude-unlisted-classes>"), xml);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(Set.of("org.eligible.CodeConverter_"), getGeneratedClasses(result).keySet());
    }

    /**
     * The module of a repository may not read the Persistence API, or the module of the Generated annotation.
     */
    @Test
    public void testEligibleTypeInModule() throws Exception {
        TestFO repository = new TestFO("org.eligible.Library", """
                package org.eligible;
                @jakarta.data.repository.Repository public interface Library { }
                """);
        String api = Path.of(Entity.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        List<String> options = Stream.concat(getFullJavacOptions().stream(),
                Stream.of("--module-path", api, "--add-modules", "jakarta.persistence")).toList();
        Map<String, Set<String>> expected = Map.of("", Set.of(), "requires jakarta.persistence;", Set.of("org.eligible.Library_"));
        for (Map.Entry<String, Set<String>> module : expected.entrySet()) {
            TestFO info = new TestFO("module-info", "module eligible { " + module.getKey() + " }");
            Result result = runProject("module" + module.getValue().size(), options, List.of(info, REPOSITORY, repository), PXML40, OXML40);
            Assert.assertTrue(String.join("\n", result.messages), result.success);
            Assert.assertEquals(module.getValue(), getGeneratedClasses(result).keySet());
        }
    }

    /**
     * There are no modules in Java 8.
     */
    @Test
    public void testEligibleTypeWithJava8() throws Exception {
        TestFO repository = new TestFO("org.eligible.Library", """
                package org.eligible;
                @jakarta.data.repository.Repository public interface Library { }
                """);
        List<String> options = Stream.concat(getJavacOptions("-Aeclipselink.logging.level.processor=OFF").stream(), Stream.of("--release", "8")).toList();
        Result result = runProject("java8", options, List.of(REPOSITORY, repository), PXML40, OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        String generated = Files.readString(result.srcOut.toPath().resolve("org/eligible/Library_.java"));
        Assert.assertTrue(generated, generated.contains("import jakarta.annotation.Generated;"));
    }

    /**
     * The containers of some discoverable annotations are not discoverable.
     */
    @Test
    public void testRepeatedDiscoverableAnnotations() throws Exception {
        TestFO marker = new TestFO("org.eligible.Marker", """
                package org.eligible;
                import java.lang.annotation.Repeatable;
                @jakarta.persistence.spi.Discoverable @Repeatable(Marker.Markers.class)
                public @interface Marker {
                    @interface Markers { Marker[] value(); }
                    @interface NoContainer { Marker[] value(); }
                }
                """);
        TestFO types = new TestFO("org.eligible.Types", """
                package org.eligible;
                import jakarta.persistence.*;
                @TableGenerator(name = "a") @TableGenerator(name = "b") public @interface Types {
                    @SequenceGenerator(name = "c") @SequenceGenerator(name = "d") class Sequences { }
                    @Marker @Marker class Marked { }
                    @Marker.NoContainer({}) class NotMarked { }
                }
                """);
        Result result = runProject("repeated", getFullJavacOptions(), List.of(marker, types), PXML40, OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(Set.of("org.eligible.Types_", "org.eligible.Types_.Marked_", "org.eligible.Types_.Sequences_"),
                getGeneratedClasses(result).keySet());
    }

    /**
     * Only a class using Jakarta Persistence needs a persistence.xml.
     */
    @Test
    public void testMissingPersistenceXml() throws Exception {
        for (String annotation : List.of("jakarta.data.repository.Repository", "jakarta.persistence.Converter")) {
            TestFO type = new TestFO("org.eligible.Type", "package org.eligible; @" + annotation + " public class Type { }");
            List<String> options = getJavacOptions("-Aeclipselink.logging.level.processor=WARNING", "-Aeclipselink.persistencexml=missing.xml");
            Result result = runProject(annotation, options, List.of(REPOSITORY, type), PXML40, OXML40);
            Assert.assertTrue(result.success);
            Assert.assertEquals(annotation + result.messages, annotation.startsWith("jakarta.persistence"),
                    result.messages.stream().anyMatch(message -> message.contains("NO GENERATION")));
        }
    }

    /**
     * The static factory still has the persistence unit of another project.
     */
    @Test
    public void testMissingPersistenceXmlWithStaticFactory() throws Exception {
        TestFO repository = new TestFO("org.eligible.Library", """
                package org.eligible;
                @jakarta.data.repository.Repository public interface Library { }
                """);
        List<String> options = getFullJavacOptions(true);
        Result result = runProject("first", options, List.of(REPOSITORY, repository), PXML40, OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(Set.of("org.eligible.Library_"), getGeneratedClasses(result).keySet());

        options = Stream.concat(options.stream(), Stream.of("-Aeclipselink.persistencexml=missing.xml")).toList();
        result = runProject("second", options, List.of(REPOSITORY, repository), PXML40, OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(Set.of(), getGeneratedClasses(result).keySet());
    }

    private List<String> getWarningOptions() {
        return getFullJavacOptions().stream().map(option -> option.replace("processor=OFF", "processor=WARNING")).toList();
    }

    /**
     * Another processor generates the metamodel class of a repository in the same round.
     */
    @Test
    public void testMetamodelClassOfOtherProcessor() throws Exception {
        TestFO repository = new TestFO("org.eligible.Library", """
                package org.eligible;
                @jakarta.data.repository.Repository public interface Library { }
                """);
        AbstractProcessor other = new AbstractProcessor() {
            private boolean done;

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
                if (!done) {
                    done = true;
                    try (Writer writer = processingEnv.getFiler().createSourceFile("org.eligible.Library_").openWriter()) {
                        writer.write("package org.eligible; public class Library_ { public static int other; }");
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }
                return false;
            }
        };
        Result result = runProject("other", getWarningOptions(), List.of(REPOSITORY, repository), PXML40, OXML40, other, new CanonicalModelProcessor());
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(Set.of("other"), getFieldTypes(result, "org.eligible.Library_").keySet());
        Assert.assertFalse(String.join("\n", result.messages), result.messages.stream().anyMatch(message -> message.contains("Library")));
    }

    /**
     * A class with the name of the metamodel class is an error for an entity only.
     */
    @Test
    public void testUnrelatedClassWithNameOfMetamodelClass() throws Exception {
        TestFO unrelated = new TestFO("org.eligible.Type_", "package org.eligible; public class Type_ { }");
        TestFO converter = new TestFO("org.eligible.Type", "package org.eligible; @jakarta.persistence.Converter public class Type { }");
        Result result = runProject("converter", getJavacOptions("-Aeclipselink.logging.level.processor=WARNING"), List.of(unrelated, converter), PXML40, OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertTrue(String.join("\n", result.messages),
                result.messages.stream().anyMatch(message -> message.contains("The class [org.eligible.Type] has no generated metamodel class")));

        TestFO entity = new TestFO("org.eligible.Type", """
                package org.eligible;
                import jakarta.persistence.*;
                @Entity public class Type { @Id int id; }
                """);
        Assert.assertThrows(RuntimeException.class,
                () -> runProject("entity", getFullJavacOptions(), List.of(unrelated, entity), PXML40, OXML40));
    }

    /**
     * The class is managed in one persistence unit only, and unlisted in the other ones.
     */
    @Test
    public void testManagedInOneOfTheUnits() throws Exception {
        TestFO type = new TestFO("org.eligible.Type", """
                package org.eligible;
                @jakarta.persistence.NamedStatement(name = "s", statement = "DELETE FROM Type") public class Type { int id; }
                """);
        int start = PXML40.indexOf("<persistence-unit ");
        int end = PXML40.indexOf("</persistence>");
        String unit = PXML40.substring(start, end);
        String managed = unit.replace("sample-pu", "managed").replace("<exclude-unlisted-classes>", "<mapping-file>META-INF/type.xml</mapping-file><exclude-unlisted-classes>");
        // The order of the units does not matter.
        String pxml = PXML40.substring(0, start) + unit.replace("sample-pu", "a") + managed + unit.replace("sample-pu", "z") + PXML40.substring(end);
        Path mapping = workDir.toPath().resolve("units/cp/META-INF/type.xml");
        Files.createDirectories(mapping.getParent());
        Files.writeString(mapping, OXML40.replace("</entity-mappings>", """
                <entity class="org.eligible.Type" access="FIELD"><attributes><id name="id"/></attributes></entity></entity-mappings>"""));
        Result result = runProject("units", getFullJavacOptions(), List.of(type), pxml, OXML40);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(Set.of("class_", "ID", "id", "_s_"), getFieldTypes(result, "org.eligible.Type_").keySet());
    }
}
