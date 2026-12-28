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
package org.eclipse.persistence.jpa.metamodel;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.lang.reflect.Field;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import javax.annotation.processing.Processor;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;

import jakarta.persistence.EntityGraph;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.ValidationMode;
import jakarta.persistence.metamodel.SingularAttribute;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.internal.jpa.modelgen.CanonicalModelProcessor;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Compiles entities with the metamodel generator and lets the runtime initialize the generated classes. A field which
 * is more specific than the attribute of the runtime compiles, but it can not be used.
 */
public class TestGeneratedMetamodel {

    private static final String CONVERTERS = """
            package sample;
            import jakarta.persistence.*;
            public class Converters {
                @Converter
                public static class ToString implements AttributeConverter<java.lang.Object, java.lang.String> {
                    public java.lang.String convertToDatabaseColumn(java.lang.Object value) { return ""; }
                    public java.lang.Object convertToEntityAttribute(java.lang.String value) { return null; }
                }
            }
            """;
    private static final String CODE = """
            public static class Code<T> implements Comparable<Code<T>>, java.io.Serializable {
                public int compareTo(Code<T> other) { return 0; }
            }
            """;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void basicTypes() throws Exception {
        assertEquals("""
                active BooleanAttribute<sample.Item>
                amount NumericAttribute<sample.Item, java.math.BigDecimal>
                day TemporalAttribute<sample.Item, java.time.LocalDate>
                id NumericAttribute<sample.Item, java.lang.Integer>
                kind ComparableAttribute<sample.Item, sample.Item$Kind>
                name TextAttribute<sample.Item>
                """, attributes(null, Map.of("sample.Item", """
                package sample;
                import jakarta.persistence.*;
                @Entity public class Item {
                    public enum Kind { A }
                    @Id int id; String name; boolean active; java.math.BigDecimal amount; java.time.LocalDate day; Kind kind;
                }
                """)));
    }

    /** The bound of the attribute type does not allow every wildcard. */
    @Test
    public void inaccessibleTypeArgument() throws Exception {
        assertEquals("""
                amount NumericAttribute<sample.Item, ? extends sample.Item$Amount<?>>
                bounded ComparableAttribute<sample.Item, ? extends sample.Item$Any<?>>
                code ComparableAttribute<sample.Item, ? extends sample.Item$Code<?>>
                id NumericAttribute<sample.Item, java.lang.Integer>
                list ComparableAttribute<sample.Item, ? extends sample.Item$Code<?>>
                nested ComparableAttribute<sample.Item, ? extends java.lang.Comparable<?>>
                state ComparableAttribute<sample.Item, ?>
                states SingularAttribute<sample.Item, ? extends java.util.ArrayList<?>>
                """, attributes(null, Map.of("sample.Item", """
                package sample;
                import java.util.*;
                import jakarta.persistence.*;
                @Entity public class Item {
                    private enum State { A }
                    public static class Amount<T> extends Number implements Comparable<Amount<T>> {
                        public int intValue() { return 0; }
                        public long longValue() { return 0; }
                        public float floatValue() { return 0; }
                        public double doubleValue() { return 0; }
                        public int compareTo(Amount<T> other) { return 0; }
                    }
                    public static class Any<T> implements Comparable<Any<? extends State>>, java.io.Serializable {
                        public int compareTo(Any<? extends State> other) { return 0; }
                    }
                    @Convert(converter = Converters.ToString.class) Amount<State> amount;
                    @Convert(converter = Converters.ToString.class) Any<? extends State> bounded;
                    @Id int id; State state;
                    @Convert(converter = Converters.ToString.class) Code<State> code;
                    @Convert(converter = Converters.ToString.class) Code<List<State>> list;
                    @Convert(converter = Converters.ToString.class) Comparable<Comparable<? super Code<State>>> nested;
                    @Convert(converter = Converters.ToString.class) ArrayList<State> states;
                    %s
                }
                """.formatted(CODE))));
    }

    @Test
    public void rawTypeArguments() throws Exception {
        assertEquals("""
                array SingularAttribute<sample.Item, sample.Item$Code<java.util.List[]>>
                code SingularAttribute<sample.Item, sample.Item$Code<java.util.List>>
                id NumericAttribute<sample.Item, java.lang.Integer>
                inner ComparableAttribute<sample.Item, sample.Item$Code<sample.Item$Outer$Inner>>
                nested SingularAttribute<sample.Item, sample.Item$Code<java.util.List<java.util.List>>>
                raw SingularAttribute<sample.Item, sample.Item$Code>
                wildcard SingularAttribute<sample.Item, sample.Item$Code<? extends java.util.List>>
                """, attributes(null, Map.of("sample.Item", """
                package sample;
                import java.util.List;
                import jakarta.persistence.*;
                @SuppressWarnings("rawtypes")
                @Entity public class Item {
                    public static class Outer<T> { public class Inner { } }
                    @Id int id;
                    @Convert(converter = Converters.ToString.class) Code raw;
                    @Convert(converter = Converters.ToString.class) Code<List> code;
                    @Convert(converter = Converters.ToString.class) Code<List[]> array;
                    @Convert(converter = Converters.ToString.class) Code<List<List>> nested;
                    @Convert(converter = Converters.ToString.class) Code<? extends List> wildcard;
                    @Convert(converter = Converters.ToString.class) Code<Outer.Inner> inner;
                    %s
                }
                """.formatted(CODE))));
    }

    /** A class which implements the raw type does not meet the bound of the special attribute types. */
    @Test
    public void rawComparable() throws Exception {
        assertEquals("""
                date SingularAttribute<sample.Item, sample.Item$Date>
                direct SingularAttribute<sample.Item, sample.Item$Direct>
                generic SingularAttribute<sample.Item, sample.Item$Generic<java.lang.String>>
                id NumericAttribute<sample.Item, java.lang.Integer>
                inherited SingularAttribute<sample.Item, sample.Item$Inherited>
                number SingularAttribute<sample.Item, sample.Item$Amount>
                object ComparableAttribute<sample.Item, sample.Item$Any>
                superclass SingularAttribute<sample.Item, sample.Item$RawSuperclass>
                wildcard SingularAttribute<sample.Item, sample.Item$Generic<?>>
                """, attributes(null, Map.of("sample.Item", """
                package sample;
                import java.io.Serializable;
                import jakarta.persistence.*;
                @SuppressWarnings("rawtypes")
                @Entity public class Item {
                    public static class Direct implements Comparable, Serializable {
                        public int compareTo(Object other) { return 0; }
                    }
                    public static class Inherited extends Direct { }
                    public static class Generic<T> extends Direct { }
                    public static class RawSuperclass extends Code { }
                    public static class Any implements Comparable<Object>, Serializable {
                        public int compareTo(Object other) { return 0; }
                    }
                    public static class Amount extends Number implements Comparable {
                        public int intValue() { return 0; }
                        public long longValue() { return 0; }
                        public float floatValue() { return 0; }
                        public double doubleValue() { return 0; }
                        public int compareTo(Object other) { return 0; }
                    }
                    public abstract static class Date implements java.time.temporal.Temporal, Comparable { }
                    @Id int id;
                    @Convert(converter = Converters.ToString.class) Direct direct;
                    @Convert(converter = Converters.ToString.class) Inherited inherited;
                    @Convert(converter = Converters.ToString.class) Generic<String> generic;
                    @Convert(converter = Converters.ToString.class) Generic<?> wildcard;
                    @Convert(converter = Converters.ToString.class) RawSuperclass superclass;
                    @Convert(converter = Converters.ToString.class) Any object;
                    @Convert(converter = Converters.ToString.class) Amount number;
                    @Convert(converter = Converters.ToString.class) Date date;
                    %s
                }
                """.formatted(CODE))));
    }

    /** A wildcard is an unknown type with the bounds of the type parameter. It is not the same type as another wildcard. */
    @Test
    public void wildcards() throws Exception {
        assertEquals("""
                array ComparableAttribute<sample.Item, sample.Item$Array<?>>
                bounded ComparableAttribute<sample.Item, sample.Item$Bounded<? extends java.lang.Number>>
                code ComparableAttribute<sample.Item, sample.Item$Bounded<?>>
                id NumericAttribute<sample.Item, java.lang.Integer>
                inherited ComparableAttribute<sample.Item, sample.Item$Child<?>>
                integer ComparableAttribute<sample.Item, sample.Item$Bounded<java.lang.Integer>>
                lower ComparableAttribute<sample.Item, sample.Item$Code<? super java.lang.Object>>
                number NumericAttribute<sample.Item, sample.Item$Amount<?>>
                object NumericAttribute<sample.Item, sample.Item$Lower<java.lang.Object>>
                range SingularAttribute<sample.Item, sample.Item$Code<?>>
                unbounded SingularAttribute<sample.Item, sample.Item$Base<?>>
                """, attributes(null, Map.of("sample.Item", """
                package sample;
                import java.io.Serializable;
                import jakarta.persistence.*;
                @Entity public class Item {
                    public static class Bounded<T extends Number> implements Comparable<Bounded<? extends Number>>, Serializable {
                        public int compareTo(Bounded<? extends Number> other) { return 0; }
                    }
                    public static class Base<T> implements Comparable<Base<? extends Number>>, Serializable {
                        public int compareTo(Base<? extends Number> other) { return 0; }
                    }
                    public static class Amount<T extends Number> extends Number implements Comparable<Amount<? extends Number>> {
                        public int intValue() { return 0; }
                        public long longValue() { return 0; }
                        public float floatValue() { return 0; }
                        public double doubleValue() { return 0; }
                        public int compareTo(Amount<? extends Number> other) { return 0; }
                    }
                    public static class Lower<T> extends Number implements Comparable<Lower<? super T>> {
                        public int intValue() { return 0; }
                        public long longValue() { return 0; }
                        public float floatValue() { return 0; }
                        public double doubleValue() { return 0; }
                        public int compareTo(Lower<? super T> other) { return 0; }
                    }
                    public static class Child<T extends Number> extends Base<T> { }
                    public static class Value<T> implements Comparable<Value<?>>, Serializable {
                        public int compareTo(Value<?> other) { return 0; }
                    }
                    public static class Array<T> extends Value<T[]> { }
                    @Id int id;
                    @Convert(converter = Converters.ToString.class) Bounded<?> code;
                    @Convert(converter = Converters.ToString.class) Bounded<? extends Number> bounded;
                    @Convert(converter = Converters.ToString.class) Bounded<Integer> integer;
                    @Convert(converter = Converters.ToString.class) Child<?> inherited;
                    @Convert(converter = Converters.ToString.class) Amount<?> number;
                    @Convert(converter = Converters.ToString.class) Lower<Object> object;
                    @Convert(converter = Converters.ToString.class) Base<?> unbounded;
                    @Convert(converter = Converters.ToString.class) Array<?> array;
                    @Convert(converter = Converters.ToString.class) Code<?> range;
                    @Convert(converter = Converters.ToString.class) Code<? super Object> lower;
                    %s
                }
                """.formatted(CODE))));
    }

    @Test
    public void classesNestedInGenericClass() throws Exception {
        assertEquals("""
                code ComparableAttribute<sample.Item, sample.Node$Code<java.lang.String>>
                color ComparableAttribute<sample.Item, sample.Node$Color>
                entry SingularAttribute<sample.Item, java.util.Map$Entry<java.lang.String, java.lang.Integer>>
                id NumericAttribute<sample.Item, java.lang.Integer>
                inner SingularAttribute<sample.Item, ? extends sample.Node<?>$Inner<?>>
                """, attributes(null, Map.of("sample.Item", """
                package sample;
                import java.util.Map;
                import jakarta.persistence.*;
                @Entity public class Item {
                    private enum State { A }
                    @Id int id; Node.Color color;
                    @Convert(converter = Converters.ToString.class) Node.Code<String> code;
                    @Convert(converter = Converters.ToString.class) Map.Entry<String, Integer> entry;
                    @Convert(converter = Converters.ToString.class) Node<State>.Inner<String> inner;
                }
                """,
                "sample.Node", """
                package sample;
                public class Node<N> {
                    public enum Color { RED }
                    public class Inner<T> implements java.io.Serializable { }
                    %s
                }
                """.formatted(CODE))));
    }

    /** The runtime only knows the type of the method which returns all the virtual attributes. */
    @Test
    public void virtualAttributes() throws Exception {
        String mappings = """
                <entity-mappings xmlns="http://www.eclipse.org/eclipselink/xsds/persistence/orm" version="3.0">
                    <package>sample</package>
                    <entity class="Item" access="VIRTUAL">
                        <attributes>
                            <id name="id" attribute-type="int"/>
                            <basic name="name" attribute-type="String"/>
                            <basic name="day" attribute-type="java.time.LocalDate"/>
                            <basic name="text" access="FIELD"/>
                        </attributes>
                    </entity>
                </entity-mappings>
                """;
        for (String getter : List.of("<T> T get(String name)", "Object get(String name)", "String get(String name)")) {
            assertEquals("""
                    day SingularAttribute<sample.Item, java.time.LocalDate>
                    id SingularAttribute<sample.Item, java.lang.Integer>
                    name SingularAttribute<sample.Item, java.lang.String>
                    text TextAttribute<sample.Item>
                    """, attributes(mappings, Map.of("sample.Item", """
                    package sample;
                    import jakarta.persistence.*;
                    @Entity public class Item {
                        String text;
                        public Integer get() { return 1; }
                        public %s { return null; }
                        public Object set(String name, Object value) { return null; }
                    }
                    """.formatted(getter))));
        }
    }

    @Test
    public void virtualAttributeOfEntityWithFieldAccess() throws Exception {
        String mappings = """
                <entity-mappings xmlns="http://www.eclipse.org/eclipselink/xsds/persistence/orm" version="3.0">
                    <package>sample</package>
                    <entity class="Item" access="FIELD">
                        <attributes>
                            <basic name="name" access="VIRTUAL" attribute-type="java.lang.String">
                                <access-methods get-method="read" set-method="write"/>
                            </basic>
                        </attributes>
                    </entity>
                </entity-mappings>
                """;
        assertEquals("""
                id NumericAttribute<sample.Item, java.lang.Integer>
                name SingularAttribute<sample.Item, java.lang.String>
                text TextAttribute<sample.Item>
                """, attributes(mappings, Map.of("sample.Item", """
                package sample;
                import jakarta.persistence.*;
                @Entity public class Item {
                    @Id int id; String text;
                    public Integer read() { return 1; }
                    public Object read(String name) { return null; }
                    public Object write(String name, Object value) { return null; }
                }
                """)));
    }

    /** Classes of the package hide the ones of java.lang. */
    @Test
    public void classesNamedLikeJavaLang() throws Exception {
        assertEquals("""
                id NumericAttribute<sample.Item, java.lang.Long>
                name TextAttribute<sample.Item>
                number ComparableAttribute<sample.Item, sample.Long>
                own ComparableAttribute<sample.Item, sample.String>
                """, attributes(null, Map.of("sample.Item", """
                package sample;
                import jakarta.persistence.*;
                @Entity public class Item { @Id long id; java.lang.String name; Long number; String own; }
                """,
                "sample.Long", "package sample; public enum Long { A }",
                "sample.String", "package sample; public enum String { A }",
                "sample.Object", "package sample; public class Object { }",
                "sample.SuppressWarnings", "package sample; public class SuppressWarnings { }")));
    }

    @Test
    public void nestedClassNamedString() throws Exception {
        assertEquals("""
                code ComparableAttribute<sample.Item, sample.Item$Code<sample.Item$String>>
                id NumericAttribute<sample.Item, java.lang.Integer>
                """, attributes(null, Map.of("sample.Item", """
                package sample;
                import jakarta.persistence.*;
                @Entity public class Item {
                    public static class String { }
                    @Id int id;
                    @Convert(converter = Converters.ToString.class) Code<Item.String> code;
                    %s
                }
                """.formatted(CODE))));
    }

    @Test
    public void nameWithVoid() throws Exception {
        assertEquals("""
                id NumericAttribute<sample.Item, java.lang.Integer>
                reason SingularAttribute<sample.Item, sample.voiding.Reason<java.lang.Integer>>
                """, attributes(null, Map.of("sample.Item", """
                package sample;
                import jakarta.persistence.*;
                @Entity public class Item {
                    @Id int id;
                    @Convert(converter = Converters.ToString.class) sample.voiding.Reason<Integer> reason;
                }
                """,
                "sample.voiding.Reason", "package sample.voiding; public class Reason<T> implements java.io.Serializable { }")));
    }

    /** The class loader of the entities is not known to EclipseLink before the deployment. */
    @Test
    public void fieldsAreSetByCreationOfFactory() throws Exception {
        Map<String, String> fields = open(null, Map.of("sample.Item", """
                package sample;
                import jakarta.persistence.*;
                @Entity
                @NamedQuery(name = "query.\uD83D\uDE00", query = "SELECT i FROM Item i", resultClass = Item.class)
                @NamedStatement(name = "statement.\uD835\uDC00", statement = "DELETE FROM Item")
                @NamedEntityGraph(name = "graph \uD83D\uDE00", attributeNodes = @NamedAttributeNode("name"))
                @SqlResultSetMapping(name = "mapping.\uD83D\uDE00", entities = @EntityResult(entityClass = Item.class))
                @SqlResultSetMapping(name = "invalid", entities = @EntityResult(entityClass = Item.class,
                        fields = @FieldResult(name = "", column = "A")))
                public class Item { @Id int id; String name; }
                """), (factory, metamodelClass) -> {
            Map<String, String> before = describeFields(metamodelClass);
            factory.createEntityManager().close();
            // The deployment sets class_. The invalid mapping does not prevent the use of the other fields.
            Map<String, String> after = describeFields(metamodelClass);
            assertEquals("EntityType", after.put("class_", "null"));
            assertEquals(before, after);
            return before;
        });
        assertEquals(new TreeMap<>(Map.of("_query___", "TypedQueryReference", "_statement_\uD835\uDC00_", "StatementReference",
                "_graph__", "EntityGraph", "_mapping__", "ResultSetMapping", "_invalid", "null",
                "class_", "null", "id", "NumericAttribute", "name", "TextAttribute")), fields);
    }

    /** Both classes have an invalid mapping, so one of them is not the first which the deployment sets. */
    @Test
    public void invalidMappingDoesNotAffectOtherClasses() throws Exception {
        String source = """
                package sample;
                import jakarta.persistence.*;
                @Entity
                @NamedQuery(name = "%1$s", query = "SELECT e FROM %1$s e", resultClass = %1$s.class)
                @SqlResultSetMapping(name = "invalid%1$s", entities = @EntityResult(entityClass = %1$s.class,
                        fields = @FieldResult(name = "unknown", column = "A")))
                public class %1$s { @Id int id; }
                """;
        open("""
                <entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm" version="3.2">
                    <entity class="sample.Second"/>
                </entity-mappings>
                """, Map.of("sample.Item", source.formatted("Item"), "sample.Second", source.formatted("Second")), (factory, metamodelClass) -> {
            factory.createEntityManager().close();
            for (String name : List.of("Item", "Second")) {
                Class<?> metamodel = metamodelClass.getClassLoader().loadClass("sample." + name + "_");
                assertEquals(Map.of("class_", "EntityType", "id", "NumericAttribute", "_" + name + "_", "TypedQueryReference",
                        "_invalid" + name, "null"), describeFields(metamodel));
            }
            return null;
        });
    }

    /** The subgraph of another entity has the same name. It is not a graph of its own. */
    @Test
    public void graphWithSubgraphOfOtherEntity() throws Exception {
        open("""
                <entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm" version="3.2">
                    <entity class="sample.Second"/>
                </entity-mappings>
                """, Map.of("sample.Item", """
                package sample;
                import jakarta.persistence.*;
                @Entity
                @NamedEntityGraph(name = "same")
                public class Item { @Id int id; @ManyToOne @Fetch(graph = "same", subgraph = "same") Second second; }
                """, "sample.Second", """
                package sample;
                import jakarta.persistence.*;
                @Entity @NamedEntityGraph(name = "same") public class Second { @Id int id; }
                """), (factory, metamodelClass) -> {
            factory.createEntityManager().close();
            EntityGraph<?> graph = (EntityGraph<?>) metamodelClass.getDeclaredField("_same").get(null);
            assertEquals("sample.Item", graph.getGraphedType().getJavaType().getName());
            assertNull(metamodelClass.getClassLoader().loadClass("sample.Second_").getDeclaredField("_same").get(null));
            return null;
        });
    }

    private static Map<String, String> describeFields(Class<?> metamodelClass) throws IllegalAccessException {
        Map<String, String> values = new TreeMap<>();
        for (Field field : metamodelClass.getDeclaredFields()) {
            if (field.getType() != String.class) {
                values.put(field.getName(), field.get(null) == null ? "null" : field.getType().getSimpleName());
            }
        }
        return values;
    }

    /**
     * Compile the classes, create an entity manager and return the types of the fields for the attributes of sample.Item.
     */
    private String attributes(String mappings, Map<String, String> sources) throws Exception {
        return open(mappings, sources, (factory, metamodelClass) -> {
            factory.createEntityManager().close();
            StringBuilder result = new StringBuilder();
            for (Map.Entry<String, SingularAttribute<?, ?>> attribute : read(metamodelClass).entrySet()) {
                String name = attribute.getKey();
                assertEquals(name, attribute.getValue().getName());
                String type = metamodelClass.getDeclaredField(name).getGenericType().getTypeName();
                result.append(name).append(' ').append(type.replace("jakarta.persistence.metamodel.", "")).append('\n');
            }
            return result.toString();
        });
    }

    private interface MetamodelReader<R> {
        R read(EntityManagerFactory factory, Class<?> metamodelClass) throws Exception;
    }

    /**
     * Compile the classes, create a factory in their class loader and read the metamodel class of sample.Item.
     */
    private <R> R open(String mappings, Map<String, String> sources, MetamodelReader<R> reader) throws Exception {
        Path root = folder.newFolder().toPath();
        Path output = Files.createDirectories(root.resolve("classes"));
        Path metaInf = Files.createDirectories(output.resolve("META-INF"));
        // Only the generator reads it.
        Files.writeString(metaInf.resolve("persistence.xml"), """
                <persistence xmlns="https://jakarta.ee/xml/ns/persistence" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                    xsi:schemaLocation="https://jakarta.ee/xml/ns/persistence https://jakarta.ee/xml/ns/persistence/persistence_3_2.xsd" version="3.2">
                    <persistence-unit name="generator"><exclude-unlisted-classes>false</exclude-unlisted-classes></persistence-unit>
                </persistence>
                """);
        if (mappings != null) {
            Files.writeString(metaInf.resolve("orm.xml"), mappings);
        }
        List<Path> files = new ArrayList<>();
        sources = new HashMap<>(sources);
        sources.put("sample.Converters", CONVERTERS);
        for (Map.Entry<String, String> source : sources.entrySet()) {
            Path file = root.resolve("src").resolve(source.getKey().replace('.', '/') + ".java");
            Files.createDirectories(file.getParent());
            files.add(Files.writeString(file, source.getValue()));
        }
        compile(files, output);

        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        try (URLClassLoader loader = new URLClassLoader(new URL[] {output.toUri().toURL()}, previous)) {
            Thread.currentThread().setContextClassLoader(loader);
            PersistenceConfiguration configuration = new PersistenceConfiguration("generated-metamodel-" + root.getFileName())
                    .provider(PersistenceProvider.class.getName()).transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                    .validationMode(ValidationMode.NONE)
                    .property(PersistenceUnitProperties.CLASSLOADER, loader).property(PersistenceUnitProperties.WEAVING, "false");
            for (String property : List.of(PersistenceUnitProperties.JDBC_DRIVER, PersistenceUnitProperties.JDBC_URL,
                    PersistenceUnitProperties.JDBC_USER, PersistenceUnitProperties.JDBC_PASSWORD, PersistenceUnitProperties.TARGET_DATABASE)) {
                if (System.getProperty(property) != null) {
                    configuration.property(property, System.getProperty(property));
                }
            }
            for (Class<?> managed : List.of(loader.loadClass("sample.Item"), loader.loadClass("sample.Converters$ToString"))) {
                configuration.managedClass(managed);
            }
            if (mappings != null) {
                configuration.mappingFile("META-INF/orm.xml");
            }
            Class<?> metamodelClass = loader.loadClass("sample.Item_");
            try (EntityManagerFactory factory = configuration.createEntityManagerFactory()) {
                return reader.read(factory, metamodelClass);
            }
        } finally {
            Thread.currentThread().setContextClassLoader(previous);
        }
    }

    private static Map<String, SingularAttribute<?, ?>> read(Class<?> metamodelClass) throws IllegalAccessException {
        Map<String, SingularAttribute<?, ?>> attributes = new TreeMap<>();
        for (Field field : metamodelClass.getDeclaredFields()) {
            if (SingularAttribute.class.isAssignableFrom(field.getType())) {
                SingularAttribute<?, ?> attribute = (SingularAttribute<?, ?>) field.get(null);
                assertNotNull(field.toString(), attribute);
                attributes.put(field.getName(), attribute);
            } else if (field.getName().equals(field.getName().toUpperCase())) {
                assertEquals(field.toString(), String.class, field.getType());
            }
        }
        return attributes;
    }

    private static void compile(List<Path> sources, Path output) throws Exception {
        List<Path> classPath = new ArrayList<>(List.of(output));
        for (Class<?> type : List.of(Persistence.class, CanonicalModelProcessor.class)) {
            classPath.add(Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()));
        }
        ByteArrayOutputStream messages = new ByteArrayOutputStream();
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        try (StandardJavaFileManager files = compiler.getStandardFileManager(null, null, null);
                PrintStream writer = new PrintStream(messages)) {
            files.setLocationFromPaths(StandardLocation.CLASS_PATH, classPath);
            files.setLocationFromPaths(StandardLocation.CLASS_OUTPUT, List.of(output));
            Iterable<? extends JavaFileObject> units = files.getJavaFileObjectsFromPaths(sources);
            JavaCompiler.CompilationTask task = compiler.getTask(new PrintWriter(writer, true), files, null,
                    List.of("-proc:full", "-Aeclipselink.logging.level.processor=OFF", "-Aeclipselink.canonicalmodel.use_static_factory=false"),
                    null, units);
            task.setProcessors(List.<Processor>of(new CanonicalModelProcessor()));
            boolean success = task.call();
            assertTrue(messages.toString(), success);
        }
    }
}
