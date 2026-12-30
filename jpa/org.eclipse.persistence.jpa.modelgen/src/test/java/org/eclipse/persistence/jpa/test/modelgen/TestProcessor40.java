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
package org.eclipse.persistence.jpa.test.modelgen;

import org.eclipse.jdt.internal.compiler.tool.EclipseCompiler;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.internal.jpa.metadata.MetadataLogger;
import org.eclipse.persistence.internal.jpa.modelgen.MetadataMirrorFactory;
import org.eclipse.persistence.internal.jpa.modelgen.objects.PersistenceUnit;
import org.eclipse.persistence.internal.jpa.modelgen.objects.PersistenceUnitReader;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.junit.Assert;
import org.junit.Test;

import javax.annotation.processing.ProcessingEnvironment;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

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
        Result result = runProject("basicAttributeTypes", options, List.of(types, address, base, entity), PXML32, OXML32);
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
        Result result = runProject("basicAttributeTypesOfProperties", options, List.of(type, annotation, entity), PXML32, OXML32);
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
        Result result = runProject("basicAttributeTypesFromXML", options, List.of(entity), PXML32, mappings);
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
        Result result = runProject("collectionsOfUnknownType", getFullJavacOptions(), List.of(entity, property), PXML32, OXML32);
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
        Result result = runProject("binaryNamesOfArrays", getFullJavacOptions(), List.of(entity), PXML32, oxml);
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
        Result result = runProject("eclipseCompiler", options, sources, PXML32, oxml);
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
            Result result = runProject("invalidNamesOfArrays" + name.length(), getFullJavacOptions(), List.of(entity), PXML32, oxml);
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
        Result result = runProject("namedStatements", getFullJavacOptions(), List.of(item), PXML32, OXML32);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(List.of("EntityType<Item> class_", "EntityType<Nested> class_",
                "NumericAttribute<Item, Integer> id", "NumericAttribute<Nested, Integer> id", "NumericAttribute<Nested, Integer> queryNested",
                "ResultSetMapping<? extends Object> _hidden", "ResultSetMapping<Date> _date_column", "ResultSetMapping<Item> _entity",
                "ResultSetMapping<Long> _number", "ResultSetMapping<Nested> _nestedEntity", "ResultSetMapping<Object> _untyped",
                "ResultSetMapping<Object[]> _several", "ResultSetMapping<Row> _row", "ResultSetMapping<byte[]> _bytes",
                "StatementReference _delete_all_", "StatementReference _nativeDelete_", "StatementReference _nested_",
                "TypedQueryReference<Integer> _count_", "TypedQueryReference<Item> _typed_",
                "TypedQueryReference<String[]> _names_", "TypedQueryReference<byte[]> _data_"),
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
        Result result = runProject("namedStatementsFromXML", getFullJavacOptions(), List.of(entity, other), PXML32, oxml);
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
        Result result = runProject("namedDeclarationsClassNames", getFullJavacOptions(), List.of(entity, reference), PXML32, OXML32);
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
        Result result = runProject("namedStatementAndQueryWithoutResultClass", getFullJavacOptions(), List.of(entity), PXML32, OXML32);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Map<String, String> types = getFieldTypes(result, "org.named.Item_");
        Assert.assertEquals("jakarta.persistence.StatementReference", types.get("_item_delete_"));
        Assert.assertEquals("java.lang.String", types.get("QUERY_ITEM_DELETE"));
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
        Result result = runProject("namedDeclarationsClash", getFullJavacOptions(), List.of(entity), PXML32, OXML32);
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

}
