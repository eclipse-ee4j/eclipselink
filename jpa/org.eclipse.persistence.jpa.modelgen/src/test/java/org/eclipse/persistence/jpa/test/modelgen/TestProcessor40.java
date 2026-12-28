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

}
