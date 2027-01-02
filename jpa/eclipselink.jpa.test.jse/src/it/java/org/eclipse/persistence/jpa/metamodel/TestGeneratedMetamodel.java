/*
 * Copyright (c) 2026, 2027 Contributors to the Eclipse Foundation. All rights reserved.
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
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.annotation.processing.Processor;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;

import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityGraph;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Persistence;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.PessimisticLockScope;
import jakarta.persistence.Query;
import jakarta.persistence.QueryFlushMode;
import jakarta.persistence.Reference;
import jakarta.persistence.StatementReference;
import jakarta.persistence.TransactionRequiredException;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.TypedQueryReference;
import jakarta.persistence.ValidationMode;
import jakarta.persistence.metamodel.EntityType;
import jakarta.persistence.metamodel.SingularAttribute;
import jakarta.persistence.sql.ColumnMapping;
import jakarta.persistence.sql.ConstructorMapping;
import jakarta.persistence.sql.EmbeddedMapping;
import jakarta.persistence.sql.EntityMapping;
import jakarta.persistence.sql.FieldMapping;
import jakarta.persistence.sql.MemberMapping;

import org.eclipse.persistence.annotations.Multitenant;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.internal.expressions.QueryKeyExpression;
import org.eclipse.persistence.internal.jpa.modelgen.CanonicalModelProcessor;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.queries.ColumnResult;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.ObjectLevelReadQuery;
import org.eclipse.persistence.queries.SQLResultSetMapping;
import org.eclipse.persistence.sessions.SessionCustomizer;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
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

    private static final String ITEM = """
            package sample;
            import jakarta.persistence.*;
            @Entity @Table(name = "JPA_GM_ITEM")
            %s
            public class Item { @Id public int id; @ManyToOne public Item parent; }
            """;
    private static final String QUERY_WITH_OPTIONS = """
            @NamedEntityGraph(name = "detail", attributeNodes = @NamedAttributeNode("parent"))
            @NamedQuery(name = "find", query = "SELECT i FROM Item i", resultClass = Item.class, entityGraph = "detail",
                    flush = QueryFlushMode.NO_FLUSH, lockMode = LockModeType.PESSIMISTIC_READ, lockScope = PessimisticLockScope.EXTENDED)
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

    /** Both classes have invalid mappings, so one of them is not the first which the deployment sets. */
    @Test
    public void invalidMappingDoesNotAffectOtherClasses() throws Exception {
        String source = """
                package sample;
                import jakarta.persistence.*;
                @Entity
                @NamedQuery(name = "%1$s", query = "SELECT e FROM %1$s e", resultClass = %1$s.class)
                @SqlResultSetMapping(name = "invalid%1$s", entities = @EntityResult(entityClass = %1$s.class,
                        fields = @FieldResult(name = "unknown", column = "A")))
                @SqlResultSetMapping(name = "unmanaged%1$s", entities = @EntityResult(entityClass = Converters.class,
                        fields = @FieldResult(name = "id", column = "A")))
                public class %1$s { @Id int id; }
                """;
        open("""
                <entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm" version="4.0">
                    <entity class="sample.Second"/>
                </entity-mappings>
                """, Map.of("sample.Item", source.formatted("Item"), "sample.Second", source.formatted("Second")), (factory, metamodelClass) -> {
            factory.createEntityManager().close();
            for (String name : List.of("Item", "Second")) {
                Class<?> metamodel = metamodelClass.getClassLoader().loadClass("sample." + name + "_");
                assertEquals(Map.of("class_", "EntityType", "id", "NumericAttribute", "_" + name + "_", "TypedQueryReference",
                        "_invalid" + name, "null", "_unmanaged" + name, "null"), describeFields(metamodel));
            }
            return null;
        });
    }

    /** The persistence unit does not have the queries of these entities, each entity manager has its own ones. */
    @Test
    public void queriesOfTablePerTenantEntity() throws Exception {
        open(null, Map.of("sample.Item", """
                package sample;
                import jakarta.persistence.*;
                import org.eclipse.persistence.annotations.*;
                @Entity @Multitenant(MultitenantType.TABLE_PER_TENANT) @TenantTableDiscriminator(type = TenantTableDiscriminatorType.SUFFIX)
                @NamedQuery(name = "all", query = "SELECT i FROM Item i", resultClass = Item.class, flush = QueryFlushMode.NO_FLUSH)
                @NamedNativeQuery(name = "count", query = "SELECT COUNT(*) FROM ITEM_A", resultClass = int.class)
                @NamedStatement(name = "delete", statement = "DELETE FROM Item i")
                @SqlResultSetMapping(name = "mapping", entities = @EntityResult(entityClass = Item.class, fields = {
                        @FieldResult(name = "id", column = "ID"), @FieldResult(name = "name", column = "N")}))
                public class Item { @Id int id; String name; }
                """), (factory, metamodelClass) -> {
            assertEquals("id int\nname java.lang.String\n", describeMembers(metamodelClass, "_mapping"));
            Map<String, String> before = describeFields(metamodelClass);
            TypedQueryReference<?> saved = (TypedQueryReference<?>) metamodelClass.getDeclaredField("_all_").get(null);
            assertEquals("sample.Item", saved.getResultType().getName());
            before.put("class_", "EntityType");
            assertEquals(before, describeFields(metamodelClass));
            TypedQueryReference<?> query = (TypedQueryReference<?>) metamodelClass.getDeclaredField("_all_").get(null);
            assertEquals("sample.Item", query.getResultType().getName());
            assertEquals(Set.of(QueryFlushMode.NO_FLUSH), query.getOptions());
            assertEquals("delete", ((StatementReference) metamodelClass.getDeclaredField("_delete_").get(null)).getName());
            assertEquals("id int\nname java.lang.String\n", describeMembers(metamodelClass, "_mapping"));
            return null;
        });
    }

    /** A query can have a hint several times, for example to fetch several relationships. */
    @Test
    public void repeatedHints() throws Exception {
        open(null, Map.of("sample.Item", ITEM.formatted("""
                @NamedQuery(name = "fetch", query = "SELECT i FROM Item i", resultClass = Item.class, hints = {
                        @QueryHint(name = "eclipselink.left-join-fetch", value = "i.parent"),
                        @QueryHint(name = "eclipselink.left-join-fetch", value = "i.parent.parent")})
                @NamedStatement(name = "delete", statement = "DELETE FROM Item", hints = {
                        @QueryHint(name = "eclipselink.sql.hint", value = "/* a */"), @QueryHint(name = "eclipselink.sql.hint", value = "/* b */")})
                """)), (factory, metamodelClass) -> {
            TypedQueryReference<?> before = (TypedQueryReference<?>) metamodelClass.getDeclaredField("_fetch_").get(null);
            try (EntityManager manager = factory.createEntityManager(); EntityAgent agent = factory.createEntityAgent()) {
                String expected = getJoinedAttributes(manager.createNamedQuery("fetch"));
                assertTrue(expected, expected.contains("parent.parent"));
                TypedQueryReference<?> deployed = (TypedQueryReference<?>) metamodelClass.getDeclaredField("_fetch_").get(null);
                for (TypedQueryReference<?> reference : List.of(before, deployed)) {
                    assertEquals(expected, getJoinedAttributes(manager.createQuery(reference)));
                    assertEquals(expected, getJoinedAttributes(agent.createQuery(reference)));
                }
                StatementReference statement = (StatementReference) metamodelClass.getDeclaredField("_delete_").get(null);
                assertEquals(manager.createNamedStatement("delete").unwrap(DatabaseQuery.class).getHintString(),
                        manager.createStatement(statement).unwrap(DatabaseQuery.class).getHintString());
            }
            return null;
        });
    }

    private static String getJoinedAttributes(Query query) {
        return ((ObjectLevelReadQuery) query.unwrap(DatabaseQuery.class)).getJoinedAttributeManager().getJoinedAttributeExpressions().stream()
                .map(TestGeneratedMetamodel::getPath).toList().toString();
    }

    private static String getPath(Expression expression) {
        return expression instanceof QueryKeyExpression key ? getPath(key.getBaseExpression()) + "." + key.getName() : "";
    }

    /** The procedures of EclipseLink's own annotation don't return rows unless they say so, so they get no reference. */
    @Test
    public void procedureOfEclipseLinkAnnotation() throws Exception {
        open("""
                <entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm" version="4.0"/>
                """, Map.of("sample.Item", """
                package sample;
                import jakarta.persistence.*;
                @Entity
                @org.eclipse.persistence.annotations.NamedStoredProcedureQuery(name = "own", procedureName = "P")
                @NamedStoredProcedureQuery(name = "standard", procedureName = "P")
                public class Item { @Id int id; }
                """), (factory, metamodelClass) -> {
            assertEquals("own", metamodelClass.getDeclaredField("QUERY_OWN").get(null));
            assertThrows(NoSuchFieldException.class, () -> metamodelClass.getDeclaredField("_own_"));
            assertEquals("standard", ((TypedQueryReference<?>) metamodelClass.getDeclaredField("_standard_").get(null)).getName());
            return null;
        });
    }

    /** Only the statements have fields, a query which deletes can't have a reference. */
    @Test
    public void statementsNextToQueriesInXml() throws Exception {
        open("""
                <entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm" version="4.0">
                    <entity class="sample.Item">
                        <named-query name="a.b"><query>DELETE FROM Item i</query></named-query>
                        <named-statement name="a-b"><statement>DELETE FROM Item i</statement></named-statement>
                        <named-native-statement name="a-c"><statement>DELETE FROM ITEM</statement></named-native-statement>
                    </entity>
                </entity-mappings>
                """, Map.of("sample.Item", """
                package sample;
                import jakarta.persistence.*;
                @Entity public class Item { @Id int id; }
                """), (factory, metamodelClass) -> {
            for (String deployed : List.of("no", "yes")) {
                assertEquals(deployed, "a-b", ((StatementReference) metamodelClass.getDeclaredField("_a_b_").get(null)).getName());
                assertEquals(deployed, "a-c", ((StatementReference) metamodelClass.getDeclaredField("_a_c_").get(null)).getName());
                factory.createEntityManager().close();
            }
            return null;
        });
    }

    @Test
    public void statementBeforeDeployment() throws Exception {
        verifyStatement("item.delete", "item-delete", true, false);
    }

    @Test
    public void statementAfterDeployment() throws Exception {
        verifyStatement("item-delete", "item.delete", false, false);
    }

    @Test
    public void statementWithOtherFieldThanQuery() throws Exception {
        verifyStatement("item-delete", "item.remove", false, false);
    }

    @Test
    public void nativeStatementAfterDeployment() throws Exception {
        verifyStatement("item-delete", "item.delete", false, true);
    }

    /** The query deletes all rows and has no field. The statement deletes one row, also if both names lead to the same field. */
    private void verifyStatement(String statement, String query, boolean beforeDeployment, boolean isNative) throws Exception {
        String declarations = """
                @NamedQuery(name = "%s", query = "DELETE FROM Item")
                """.formatted(query) + (isNative
                ? "@NamedNativeStatement(name = \"%s\", statement = \"DELETE FROM JPA_GM_ITEM WHERE ID = 1\")"
                : "@NamedStatement(name = \"%s\", statement = \"DELETE FROM Item i WHERE i.id = 1\")").formatted(statement);
        Map<String, Object> properties = Map.of(PersistenceUnitProperties.DDL_GENERATION, PersistenceUnitProperties.DROP_AND_CREATE);
        open(null, Map.of("sample.Item", ITEM.formatted(declarations)), properties, (factory, metamodelClass) -> {
            Field field = metamodelClass.getDeclaredField("_item_delete_");
            StatementReference before = (StatementReference) field.get(null);
            try (EntityManager manager = factory.createEntityManager()) {
                StatementReference reference = beforeDeployment ? before : (StatementReference) field.get(null);
                manager.getTransaction().begin();
                try {
                    persistItems(manager, metamodelClass);
                    assertEquals(1, manager.createStatement(reference).execute());
                    assertEquals(List.of(2), manager.createQuery("SELECT i.id FROM Item i", Integer.class).getResultList());
                    assertEquals(statement, reference.getName());
                } finally {
                    manager.getTransaction().rollback();
                }
            }
            return null;
        });
    }

    /** Persist two items with the ids 1 and 2. */
    private static void persistItems(EntityManager manager, Class<?> metamodelClass) throws Exception {
        Class<?> itemClass = metamodelClass.getClassLoader().loadClass("sample.Item");
        for (int id = 1; id <= 2; id++) {
            Object item = itemClass.getConstructor().newInstance();
            itemClass.getField("id").setInt(item, id);
            manager.persist(item);
        }
        manager.flush();
        manager.clear();
    }

    /** A query reference returns what the type of its field says. */
    @Test
    public void inferredResultTypes() throws Exception {
        String item = """
                package sample;
                import jakarta.persistence.*;
                @Entity @Table(name = "JPA_GM_TYPED") @Inheritance
                @NamedQuery(name = "entity", query = "SELECT i FROM Item i")
                @NamedQuery(name = "id", query = "SELECT i.id FROM Item i")
                @NamedQuery(name = "name", query = "SELECT i.name FROM Item i")
                @NamedQuery(name = "bytes", query = "SELECT i.data FROM Item i")
                @NamedQuery(name = "flag", query = "SELECT i.active FROM Item i")
                @NamedQuery(name = "embedded", query = "SELECT i.size FROM Item i")
                @NamedQuery(name = "nested", query = "SELECT i.size.width FROM Item i")
                @NamedQuery(name = "toOne", query = "SELECT i.parent FROM Item i")
                @NamedQuery(name = "join", query = "SELECT p FROM Item i JOIN i.children p")
                @NamedQuery(name = "element", query = "SELECT t FROM Item i JOIN i.tags t")
                @NamedQuery(name = "mapValue", query = "SELECT VALUE(a) FROM Item i JOIN i.attributes a")
                @NamedQuery(name = "mapKey", query = "SELECT KEY(a) FROM Item i JOIN i.attributes a")
                @NamedQuery(name = "count", query = "SELECT COUNT(i) FROM Item i")
                @NamedQuery(name = "countName", query = "SELECT COUNT(DISTINCT i.name) FROM Item i")
                @NamedQuery(name = "sum", query = "SELECT SUM(i.id) FROM Item i")
                @NamedQuery(name = "sumShort", query = "SELECT SUM(i.small) FROM Item i")
                @NamedQuery(name = "sumLong", query = "SELECT SUM(i.size.width) FROM Item i")
                @NamedQuery(name = "sumFloat", query = "SELECT SUM(i.ratio) FROM Item i")
                @NamedQuery(name = "sumDecimal", query = "SELECT SUM(i.price) FROM Item i")
                @NamedQuery(name = "average", query = "SELECT AVG(i.id) FROM Item i")
                @NamedQuery(name = "max", query = "SELECT MAX(i.size.width) FROM Item i")
                @NamedQuery(name = "min", query = "SELECT MIN(i.name) FROM Item i")
                @NamedQuery(name = "add", query = "SELECT i.id + 1 FROM Item i")
                @NamedQuery(name = "addLong", query = "SELECT i.size.width + i.id FROM Item i")
                @NamedQuery(name = "divide", query = "SELECT i.id / 2 FROM Item i")
                @NamedQuery(name = "multiply", query = "SELECT i.price * 2 FROM Item i")
                @NamedQuery(name = "addShort", query = "SELECT i.small + i.small FROM Item i")
                @NamedQuery(name = "mixed", query = "SELECT i.ratio + i.id FROM Item i")
                @NamedQuery(name = "abs", query = "SELECT ABS(i.price) FROM Item i")
                @NamedQuery(name = "sqrt", query = "SELECT SQRT(i.id) FROM Item i")
                @NamedQuery(name = "mod", query = "SELECT MOD(i.id, 2) FROM Item i")
                @NamedQuery(name = "length", query = "SELECT LENGTH(i.name) FROM Item i")
                @NamedQuery(name = "locate", query = "SELECT LOCATE('i', i.name) FROM Item i")
                @NamedQuery(name = "concat", query = "SELECT CONCAT(i.name, 'x') FROM Item i")
                @NamedQuery(name = "upper", query = "SELECT UPPER(i.name) FROM Item i")
                @NamedQuery(name = "substring", query = "SELECT SUBSTRING(i.name, 1) FROM Item i")
                @NamedQuery(name = "literal", query = "SELECT 'x' FROM Item i")
                @NamedQuery(name = "number", query = "SELECT 1 FROM Item i")
                @NamedQuery(name = "longNumber", query = "SELECT 1L FROM Item i")
                @NamedQuery(name = "decimalNumber", query = "SELECT 1.5 FROM Item i")
                @NamedQuery(name = "truth", query = "SELECT TRUE FROM Item i")
                @NamedQuery(name = "coalesce", query = "SELECT COALESCE(i.name, 'x') FROM Item i")
                @NamedQuery(name = "coalesceNumbers", query = "SELECT COALESCE(i.size.width, i.id) FROM Item i")
                @NamedQuery(name = "nullif", query = "SELECT NULLIF(i.name, 'x') FROM Item i")
                @NamedQuery(name = "choose", query = "SELECT CASE WHEN i.id > 0 THEN i.name ELSE 'x' END FROM Item i")
                @NamedQuery(name = "chooseNumbers", query = "SELECT CASE WHEN i.id > 0 THEN i.id ELSE i.size.width END FROM Item i")
                @NamedQuery(name = "date", query = "SELECT CURRENT_DATE FROM Item i")
                @NamedQuery(name = "time", query = "SELECT CURRENT_TIMESTAMP FROM Item i")
                @NamedQuery(name = "year", query = "SELECT EXTRACT(YEAR FROM i.day) FROM Item i")
                @NamedQuery(name = "subquery", query = "SELECT (SELECT COUNT(c) FROM Item c) FROM Item i")
                @NamedQuery(name = "cast", query = "SELECT CAST(i.id AS STRING) FROM Item i")
                @NamedQuery(name = "left", query = "SELECT LEFT(i.name, 1) FROM Item i")
                @NamedQuery(name = "ceiling", query = "SELECT CEILING(i.price) FROM Item i")
                @NamedQuery(name = "exp", query = "SELECT EXP(i.id) FROM Item i")
                @NamedQuery(name = "sql", query = "SELECT SQL('1') FROM Item i")
                @NamedQuery(name = "func", query = "SELECT FUNCTION('ABS', i.id) FROM Item i")
                @NamedQuery(name = "caseMixed", query = "SELECT CASE WHEN i.id > 0 THEN i.small ELSE i.size.width END FROM Item i")
                @NamedQuery(name = "coalesceShort", query = "SELECT COALESCE(i.small, i.small) FROM Item i")
                @NamedQuery(name = "nullifNumber", query = "SELECT NULLIF(i.size.width, i.id) FROM Item i")
                @NamedQuery(name = "absShort", query = "SELECT ABS(i.small) FROM Item i")
                @NamedQuery(name = "roundDecimal", query = "SELECT ROUND(i.price, 1) FROM Item i")
                @NamedQuery(name = "floor", query = "SELECT FLOOR(i.ratio) FROM Item i")
                @NamedQuery(name = "maxShort", query = "SELECT MAX(i.small) FROM Item i")
                @NamedQuery(name = "sumArithmetic", query = "SELECT SUM(i.small * 2) FROM Item i")
                @NamedQuery(name = "power", query = "SELECT POWER(i.id, 2) FROM Item i")
                @NamedQuery(name = "ln", query = "SELECT LN(i.id) FROM Item i")
                @NamedQuery(name = "sign", query = "SELECT SIGN(i.price) FROM Item i")
                @NamedQuery(name = "right", query = "SELECT RIGHT(i.name, 1) FROM Item i")
                @NamedQuery(name = "pipes", query = "SELECT i.name || 'x' FROM Item i")
                @NamedQuery(name = "trim", query = "SELECT TRIM(i.name) FROM Item i")
                @NamedQuery(name = "month", query = "SELECT EXTRACT(MONTH FROM i.day) FROM Item i")
                @NamedQuery(name = "second", query = "SELECT EXTRACT(SECOND FROM CURRENT_TIMESTAMP) FROM Item i")
                @NamedQuery(name = "currentTime", query = "SELECT CURRENT_TIME FROM Item i")
                @NamedQuery(name = "castString", query = "SELECT CAST(i.price AS STRING) FROM Item i")
                @NamedQuery(name = "castDouble", query = "SELECT CAST(i.id AS DOUBLE) FROM Item i")
                @NamedQuery(name = "noSelect", query = "FROM Item")
                @NamedQuery(name = "several", query = "SELECT i.id, i.name FROM Item i")
                @NamedQuery(name = "literalSum", query = "SELECT i.size.width + 1.5 FROM Item i")
                @NamedQuery(name = "cPath", query = "SELECT i.money FROM Item i")
                @NamedQuery(name = "cAuto", query = "SELECT i.auto FROM Item i")
                @NamedQuery(name = "cElement", query = "SELECT m FROM Item i JOIN i.monies m")
                @NamedQuery(name = "cMax", query = "SELECT MAX(i.money) FROM Item i")
                @NamedQuery(name = "cMin", query = "SELECT MIN(i.money) FROM Item i")
                @NamedQuery(name = "cSum", query = "SELECT SUM(i.money) FROM Item i")
                @NamedQuery(name = "cAvg", query = "SELECT AVG(i.money) FROM Item i")
                @NamedQuery(name = "cCount", query = "SELECT COUNT(i.money) FROM Item i")
                @NamedQuery(name = "cUpper", query = "SELECT UPPER(i.auto) FROM Item i")
                @NamedQuery(name = "cEnum", query = "SELECT i.color FROM Item i")
                @NamedQuery(name = "cEnumMax", query = "SELECT MAX(i.color) FROM Item i")
                @NamedQuery(name = "cObjectType", query = "SELECT i.sex FROM Item i")
                @NamedQuery(name = "cObjectTypeMax", query = "SELECT MAX(i.sex) FROM Item i")
                @NamedQuery(name = "cBool", query = "SELECT i.yes FROM Item i")
                @NamedQuery(name = "cBoolMax", query = "SELECT MAX(i.yes) FROM Item i")
                @NamedQuery(name = "cNullif", query = "SELECT NULLIF(i.auto, i.auto) FROM Item i")
                @NamedQuery(name = "coalesceTruth", query = "SELECT COALESCE(i.active, TRUE) FROM Item i")
                @NamedQuery(name = "coalesceDate", query = "SELECT COALESCE(i.day, i.day) FROM Item i")
                @NamedQuery(name = "coalesceUuid", query = "SELECT COALESCE(i.uuid, i.uuid) FROM Item i")
                @NamedQuery(name = "coalesceInstant", query = "SELECT COALESCE(i.instant, i.instant) FROM Item i")
                @NamedQuery(name = "coalesceLetter", query = "SELECT COALESCE(i.letter, i.letter) FROM Item i")
                @NamedQuery(name = "nullifShort", query = "SELECT NULLIF(i.small, 5) FROM Item i")
                @NamedQuery(name = "parentheses", query = "SELECT (i.name) FROM Item i")
                @NamedQuery(name = "idOf", query = "SELECT ID(i) FROM Item i")
                @NamedQuery(name = "versionOf", query = "SELECT VERSION(i) FROM Item i")
                @NamedQuery(name = "typeOf", query = "SELECT TYPE(i) FROM Item i")
                @NamedQuery(name = "union", query = "SELECT i.name FROM Item i UNION SELECT j.name FROM Item j")
                @NamedQuery(name = "joinEntity", query = "SELECT j.name FROM Item i JOIN Item j ON j.id = i.id")
                public class Item {
                    @Id public int id;
                    @Convert(converter = MoneyConverter.class) public Money money;
                    @Convert(converter = CodeConverter.class) public Code auto;
                    @ElementCollection @Convert(converter = MoneyConverter.class) public java.util.Set<Money> monies;
                    @Enumerated(EnumType.STRING) public java.time.DayOfWeek color;
                    @org.eclipse.persistence.annotations.ObjectTypeConverter(name = "sex", objectType = String.class, dataType = String.class,
                            conversionValues = @org.eclipse.persistence.annotations.ConversionValue(objectValue = "female", dataValue = "F"))
                    @org.eclipse.persistence.annotations.Convert("sex") public String sex;
                    @Convert(converter = YesNoConverter.class) public Boolean yes;
                    @Version public long version;
                    public java.util.UUID uuid;
                    public java.time.Instant instant;
                    public char letter;
                    public String name;
                    public byte[] data;
                    public boolean active;
                    public short small;
                    public float ratio;
                    public java.math.BigDecimal price;
                    @Column(name = "C_DAY") public java.time.LocalDate day;
                    @Embedded public Size size;
                    @ManyToOne public Item parent;
                    @OneToMany(mappedBy = "parent") public java.util.List<Item> children;
                    @ElementCollection public java.util.Set<String> tags;
                    @ElementCollection public java.util.Map<String, Integer> attributes;
                }
                """;
        String size = """
                package sample;
                @jakarta.persistence.Embeddable
                public class Size { public long width; }
                """;
        String money = """
                package sample;
                public class Money implements Comparable<Money> {
                    public final long amount;
                    public Money(long amount) { this.amount = amount; }
                    public int compareTo(Money other) { return Long.compare(amount, other.amount); }
                }
                """;
        String toLong = """
                package sample;
                @jakarta.persistence.Converter
                public class MoneyConverter implements jakarta.persistence.AttributeConverter<Money, Long> {
                    public Long convertToDatabaseColumn(Money value) { return value == null ? null : value.amount; }
                    public Money convertToEntityAttribute(Long value) { return value == null ? null : new Money(value); }
                }
                """;
        String toCode = """
                package sample;
                @jakarta.persistence.Converter
                public class CodeConverter implements jakarta.persistence.AttributeConverter<Code, String> {
                    public String convertToDatabaseColumn(Code value) { return value == null ? null : value.text; }
                    public Code convertToEntityAttribute(String value) { return value == null ? null : new Code(value); }
                }
                """;
        String yesNo = """
                package sample;
                @jakarta.persistence.Converter
                public class YesNoConverter implements jakarta.persistence.AttributeConverter<Boolean, String> {
                    public String convertToDatabaseColumn(Boolean value) { return value == null ? null : value ? "Y" : "N"; }
                    public Boolean convertToEntityAttribute(String value) { return value == null ? null : "Y".equals(value); }
                }
                """;
        String code = """
                package sample;
                public class Code { public final String text; public Code(String text) { this.text = text; } }
                """;
        open(null, Map.of("sample.Item", item, "sample.Size", size, "sample.Money", money, "sample.Code", code,
                "sample.MoneyConverter", toLong, "sample.CodeConverter", toCode, "sample.YesNoConverter", yesNo),
                Map.of(PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, "drop-and-create"), (factory, metamodelClass) -> {
            Class<?> itemClass = metamodelClass.getClassLoader().loadClass("sample.Item");
            Class<?> sizeClass = metamodelClass.getClassLoader().loadClass("sample.Size");
            List<String> wrong = new ArrayList<>();
            List<String> unknown = new ArrayList<>();
            try (EntityManager manager = factory.createEntityManager()) {
                manager.getTransaction().begin();
                Object first = newItem(itemClass, sizeClass, 1, null);
                manager.persist(first);
                manager.persist(newItem(itemClass, sizeClass, 2, first));
                manager.flush();
                for (Field field : metamodelClass.getDeclaredFields()) {
                    if (field.getType() != TypedQueryReference.class) {
                        continue;
                    }
                    Type type = ((ParameterizedType) field.getGenericType()).getActualTypeArguments()[0];
                    Class<?> expected = type instanceof ParameterizedType generic ? (Class<?>) generic.getRawType() : (Class<?>) type;
                    if (expected == Object.class) {
                        unknown.add(field.getName());
                    }
                    try {
                        List<?> results = manager.createQuery((TypedQueryReference<?>) field.get(null)).getResultList();
                        // The runtime declares a type too, unless the database determines it.
                        Class<?> declared = ((TypedQueryReference<?>) field.get(null)).getResultType();
                        if (expected != Object.class && declared != null && declared != Object.class && declared != expected) {
                            wrong.add(field.getName() + " " + expected.getSimpleName() + " declared " + declared.getSimpleName());
                        }
                        for (Object result : results) {
                            if (result != null && !expected.isInstance(result)) {
                                wrong.add(field.getName() + " " + expected.getSimpleName() + " but " + result.getClass().getSimpleName());
                            }
                        }
                    } catch (RuntimeException e) {
                        wrong.add(field.getName() + " " + expected.getSimpleName() + " fails " + e.getMessage().lines().limit(3).toList());
                    }
                }
                manager.getTransaction().rollback();
            }
            assertEquals("", String.join("\n", wrong));
            // The type of the other ones depends on the database, or there is none for the sum of an attribute which is no number.
            Collections.sort(unknown);
            assertEquals(List.of("_cSum_", "_decimalNumber_", "_func_", "_longNumber_", "_number_", "_sql_", "_subquery_", "_truth_"), unknown);
            return null;
        });
    }

    private static Object newItem(Class<?> itemClass, Class<?> sizeClass, int id, Object parent) throws Exception {
        Object item = itemClass.getConstructor().newInstance();
        itemClass.getField("id").setInt(item, id);
        Object money = itemClass.getField("money").getType().getConstructor(long.class).newInstance(id);
        itemClass.getField("money").set(item, money);
        itemClass.getField("monies").set(item, new java.util.HashSet<>(List.of(money)));
        itemClass.getField("auto").set(item, itemClass.getField("auto").getType().getConstructor(String.class).newInstance("c" + id));
        itemClass.getField("color").set(item, java.time.DayOfWeek.MONDAY);
        itemClass.getField("sex").set(item, "female");
        itemClass.getField("yes").set(item, true);
        itemClass.getField("uuid").set(item, new java.util.UUID(1, id));
        itemClass.getField("instant").set(item, java.time.Instant.parse("2027-01-01T12:00:00Z"));
        itemClass.getField("letter").setChar(item, 'x');
        itemClass.getField("name").set(item, "item" + id);
        itemClass.getField("data").set(item, new byte[] {1});
        itemClass.getField("small").setShort(item, (short) id);
        itemClass.getField("ratio").setFloat(item, 1.5f);
        itemClass.getField("price").set(item, new java.math.BigDecimal("2"));
        itemClass.getField("day").set(item, java.time.LocalDate.of(2027, 1, 1));
        Object size = sizeClass.getConstructor().newInstance();
        sizeClass.getField("width").setLong(size, id);
        itemClass.getField("size").set(item, size);
        itemClass.getField("parent").set(item, parent);
        itemClass.getField("tags").set(item, new java.util.HashSet<>(List.of("tag")));
        itemClass.getField("attributes").set(item, new HashMap<>(Map.of("key", id)));
        return item;
    }

    /** The queries and statements of the added mapping file read and delete other rows. */
    @Test
    public void executeReferencesAfterMappingFileIsAdded() throws Exception {
        Map<String, Object> properties = Map.of(PersistenceUnitProperties.DDL_GENERATION, PersistenceUnitProperties.DROP_AND_CREATE);
        open(null, ADDED_MAPPINGS.formatted("false"), Map.of("sample.Item", ITEM.formatted("""
                @NamedQuery(name = "item.find", query = "SELECT i FROM Item i WHERE i.id = 1", resultClass = Item.class)
                @NamedNativeQuery(name = "item.native", query = "SELECT * FROM JPA_GM_ITEM WHERE ID = 1", resultClass = Item.class)
                @NamedStatement(name = "item.delete", statement = "DELETE FROM Item i WHERE i.id = 1")
                @NamedNativeStatement(name = "item.remove", statement = "DELETE FROM JPA_GM_ITEM WHERE ID = 1")
                """)), properties, (factory, metamodelClass) -> {
            List<Reference> references = new ArrayList<>();
            for (String deployed : List.of("no", "yes")) {
                for (String field : List.of("_item_find_", "_item_native_", "_item_delete_", "_item_remove_")) {
                    references.add((Reference) metamodelClass.getDeclaredField(field).get(null));
                }
                factory.createEntityManager().close();
            }
            Field id = metamodelClass.getClassLoader().loadClass("sample.Item").getField("id");
            for (Reference reference : references) {
                try (EntityManager manager = factory.createEntityManager()) {
                    manager.getTransaction().begin();
                    try {
                        persistItems(manager, metamodelClass);
                        if (reference instanceof StatementReference statement) {
                            assertEquals(reference.getName(), 1, manager.createStatement(statement).execute());
                            assertEquals(List.of(2), manager.createQuery("SELECT i.id FROM Item i", Integer.class).getResultList());
                        } else {
                            assertEquals(reference.getName(), 1, id.get(manager.createQuery((TypedQueryReference<?>) reference).getSingleResult()));
                        }
                    } finally {
                        manager.getTransaction().rollback();
                    }
                }
            }
            return null;
        });
    }

    /** The mapping file is added after the generator has run, its names lead to the same fields as the ones of the class. */
    @Test
    public void fieldsAfterMappingFileIsAdded() throws Exception {
        Map<String, String> names = Map.of("_item_find_", "item.find", "_item_native_", "item.native", "_item_delete_", "item.delete",
                "_item_remove_", "item.remove", "_item_graph", "item.graph", "_item_mapping", "item.mapping");
        for (String metadataComplete : List.of("false", "true")) {
            openWithAddedMappings(ADDED_MAPPINGS.formatted(metadataComplete), Map.of("sample.Item", ITEM.formatted("""
                    @NamedQuery(name = "item.find", query = "SELECT i FROM Item i", resultClass = Item.class)
                    @NamedNativeQuery(name = "item.native", query = "SELECT * FROM JPA_GM_ITEM", resultClass = Item.class)
                    @NamedStatement(name = "item.delete", statement = "DELETE FROM Item i WHERE i.id = 1")
                    @NamedStatement(name = "item.other", statement = "DELETE FROM Item i WHERE i.id = 3")
                    @NamedNativeStatement(name = "item.remove", statement = "DELETE FROM JPA_GM_ITEM WHERE ID = 1")
                    @NamedEntityGraph(name = "item.graph")
                    @SqlResultSetMapping(name = "item.mapping", entities = @EntityResult(entityClass = Item.class, discriminatorColumn = "item.mapping"))
                    """)), (factory, metamodelClass) -> {
                for (String deployed : List.of("no", "yes")) {
                    for (Map.Entry<String, String> name : names.entrySet()) {
                        Object value = metamodelClass.getDeclaredField(name.getKey()).get(null);
                        // The annotations are ignored if the mapping file is complete, and the graph of a mapping file replaces
                        // the ones of the class. There is nothing the field can stand for then.
                        boolean isReplaced = "true".equals(metadataComplete) || "_item_graph".equals(name.getKey());
                        assertEquals(name.getKey() + " deployed: " + deployed, isReplaced ? null : name.getValue(), getName(value));
                    }
                    factory.createEntityManager().close();
                }
                return null;
            });
        }
    }

    private static final String ADDED_MAPPINGS = """
            <entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm" version="4.0">
                <entity class="sample.Item" metadata-complete="%s">
                    <named-query name="item-find" result-class="sample.Item"><query>SELECT i FROM Item i WHERE i.id = 2</query></named-query>
                    <named-native-query name="item-native" result-class="sample.Item"><query>SELECT * FROM JPA_GM_ITEM WHERE ID = 2</query></named-native-query>
                    <named-statement name="item-delete"><statement>DELETE FROM Item i</statement></named-statement>
                    <named-native-statement name="item-remove"><statement>DELETE FROM JPA_GM_ITEM</statement></named-native-statement>
                    <sql-result-set-mapping name="item-mapping"><entity-result entity-class="sample.Item" discriminator-column="item-mapping"/></sql-result-set-mapping>
                    <named-entity-graph name="item-graph"/>
                    <attributes><id name="id"/><many-to-one name="parent"/></attributes>
                </entity>
            </entity-mappings>
            """;

    private static String getName(Object value) {
        return switch (value) {
            case null -> null;
            case Reference reference -> reference.getName();
            case EntityGraph<?> graph -> graph.getName();
            // Another part of the declaration, a mapping has no name.
            default -> ((EntityMapping<?>) value).discriminatorColumn();
        };
    }

    /** The generator does not know any of the names here, and neither the class nor a constant has them. */
    @Test
    public void statementsWithSameFieldInAddedMappingFile() throws Exception {
        String statement = "<named-statement name=\"%s\"><statement>DELETE FROM Item</statement></named-statement>";
        String mappings = """
                <entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm" version="4.0">
                    <entity class="sample.Item">%s</entity>
                </entity-mappings>
                """;
        open(mappings.formatted(statement.formatted("a.b")), mappings.formatted(statement.formatted("a.b") + statement.formatted("a-b")),
                Map.of("sample.Item", ITEM.formatted("")), Map.of(), (factory, metamodelClass) -> {
            factory.createEntityManager().close();
            assertNull(metamodelClass.getDeclaredField("_a_b_").get(null));
            return null;
        });
    }

    /** The second factory does not know the entity of the mapping. */
    @Test
    public void resultSetMappingWithEntityOfOneFactory() throws Exception {
        open("""
                <entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm" version="4.0">
                    <entity class="sample.Second"/>
                </entity-mappings>
                """, Map.of("sample.Item", ITEM.formatted("""
                @SqlResultSetMapping(name = "second", entities = @EntityResult(entityClass = Second.class, fields = @FieldResult(name = "id", column = "ID")))
                """), "sample.Second", """
                package sample;
                import jakarta.persistence.*;
                @Entity public class Second { @Id public int id; }
                """), (factory, metamodelClass) -> {
            factory.createEntityManager().close();
            Object mapping = metamodelClass.getDeclaredField("_second").get(null);
            assertNotNull(mapping);
            ClassLoader loader = metamodelClass.getClassLoader();
            try (EntityManagerFactory second = configure("only-item", loader, Map.of()).managedClass(loader.loadClass("sample.Item"))
                    .createEntityManagerFactory()) {
                second.createEntityManager().close();
            }
            assertSame(mapping, metamodelClass.getDeclaredField("_second").get(null));
            return null;
        });
    }

    @Test
    public void declaredResultClasses() throws Exception {
        String declarations = """
                @NamedQuery(name = "object", query = "SELECT i FROM Item i", resultClass = Object.class)
                @NamedQuery(name = "array", query = "SELECT i.id, i.id FROM Item i", resultClass = Object[].class)
                @NamedNativeQuery(name = "column", query = "SELECT ID AS N FROM JPA_GM_ITEM", resultClass = Integer.class,
                        columns = @ColumnResult(name = "N"))
                """;
        String tenant = """
                @org.eclipse.persistence.annotations.Multitenant(org.eclipse.persistence.annotations.MultitenantType.TABLE_PER_TENANT)
                @org.eclipse.persistence.annotations.TenantTableDiscriminator(
                        type = org.eclipse.persistence.annotations.TenantTableDiscriminatorType.SUFFIX)
                """;
        Map<String, Class<?>> types = Map.of("_object_", Object.class, "_array_", Object[].class, "_column_", Integer.class);
        for (String entity : List.of(declarations, declarations + tenant)) {
            open(null, Map.of("sample.Item", ITEM.formatted(entity)), (factory, metamodelClass) -> {
                for (String deployed : List.of("no", "yes")) {
                    for (Map.Entry<String, Class<?>> type : types.entrySet()) {
                        TypedQueryReference<?> reference = (TypedQueryReference<?>) metamodelClass.getDeclaredField(type.getKey()).get(null);
                        assertNotNull(type.getKey() + " deployed: " + deployed, reference);
                        assertEquals(type.getKey() + " deployed: " + deployed, type.getValue(), reference.getResultType());
                    }
                }
                return null;
            });
        }
    }

    @Test
    public void entityGraphOfQuery() throws Exception {
        for (TypedQueryReference<?> reference : queryBeforeAndAfterDeployment("_find_", QUERY_WITH_OPTIONS)) {
            assertEquals("detail", reference.getEntityGraphName());
        }
    }

    @Test
    public void optionsOfQuery() throws Exception {
        for (TypedQueryReference<?> reference : queryBeforeAndAfterDeployment("_find_", QUERY_WITH_OPTIONS)) {
            assertEquals(Set.of(QueryFlushMode.NO_FLUSH, LockModeType.PESSIMISTIC_READ, PessimisticLockScope.EXTENDED), reference.getOptions());
        }
    }

    /** The reference which was read before the deployment, and another entity or attribute than the one of the query. */
    @Test
    public void optionsOfAugmentedQuery() throws Exception {
        open(null, Map.of("sample.Item", ITEM.formatted(QUERY_WITH_OPTIONS)), (factory, metamodelClass) -> {
            Field field = metamodelClass.getDeclaredField("_find_");
            TypedQueryReference<?> before = (TypedQueryReference<?>) field.get(null);
            try (EntityManager manager = factory.createEntityManager(); EntityAgent agent = factory.createEntityAgent()) {
                for (TypedQueryReference<?> reference : List.of(before, (TypedQueryReference<?>) field.get(null))) {
                    for (TypedQueryReference<?> augmented : List.of(
                            factory.getCriteriaBuilder().augment(reference, reference.getResultType(),
                                    criteria -> criteria.select(criteria.getRoots().iterator().next().get("parent"))),
                            factory.getCriteriaBuilder().augment(reference, Integer.class,
                                    criteria -> criteria.select(criteria.getRoots().iterator().next().get("id"))))) {
                        assertEquals(reference.getOptions(), augmented.getOptions());
                        for (TypedQuery<?> query : List.of(manager.createQuery(augmented), agent.createQuery(augmented))) {
                            assertEquals(LockModeType.PESSIMISTIC_READ, query.getLockMode());
                            assertEquals(PessimisticLockScope.EXTENDED, query.getLockScope());
                            assertEquals(QueryFlushMode.NO_FLUSH, query.getQueryFlushMode());
                            assertThrows(TransactionRequiredException.class, query::getResultList);
                        }
                    }
                }
            }
            return null;
        });
    }

    /** This lock needs no lock in the database, so a count can have it. */
    @Test
    public void optimisticLockOfCount() throws Exception {
        open(null, Map.of("sample.Item", """
                package sample;
                import jakarta.persistence.*;
                @Entity @NamedQuery(name = "find", query = "SELECT i FROM Item i", resultClass = Item.class, lockMode = LockModeType.OPTIMISTIC)
                public class Item { @Id public int id; @Version public int version; }
                """), (factory, metamodelClass) -> {
            TypedQueryReference<?> reference = (TypedQueryReference<?>) metamodelClass.getDeclaredField("_find_").get(null);
            TypedQueryReference<Long> count = factory.getCriteriaBuilder().augment(reference, Long.class,
                    criteria -> criteria.select(factory.getCriteriaBuilder().count(criteria.getRoots().iterator().next())));
            try (EntityManager manager = factory.createEntityManager()) {
                assertEquals(LockModeType.OPTIMISTIC, manager.createQuery(count).getLockMode());
            }
            return null;
        });
    }

    @Test
    public void optionsOfNativeQuery() throws Exception {
        for (TypedQueryReference<?> reference : queryBeforeAndAfterDeployment("_nativeFind_", """
                @NamedNativeQuery(name = "nativeFind", query = "SELECT * FROM JPA_GM_ITEM", resultClass = Item.class,
                        flush = QueryFlushMode.NO_FLUSH)
                """)) {
            assertEquals(Set.of(QueryFlushMode.NO_FLUSH), reference.getOptions());
        }
    }

    private List<TypedQueryReference<?>> queryBeforeAndAfterDeployment(String name, String declarations) throws Exception {
        return open(null, Map.of("sample.Item", ITEM.formatted(declarations)), (factory, metamodelClass) -> {
            Field field = metamodelClass.getDeclaredField(name);
            TypedQueryReference<?> before = (TypedQueryReference<?>) field.get(null);
            factory.createEntityManager().close();
            return List.of(before, (TypedQueryReference<?>) field.get(null));
        });
    }

    /** The field of the property has another type. */
    @Test
    public void embeddedPropertyOfResultSetMapping() throws Exception {
        open(null, Map.of("sample.Item", """
                package sample;
                import jakarta.persistence.*;
                @Entity @Access(AccessType.PROPERTY)
                @SqlResultSetMapping(name = "detail", entities = @EntityResult(entityClass = Item.class, fields = {
                        @FieldResult(name = "id", column = "ID"), @FieldResult(name = "size.width", column = "W")}))
                public class Item {
                    @Embeddable @Access(AccessType.FIELD) public static class Size { public int width; }
                    private int id; private Object size = new Size();
                    @Id public int getId() { return id; }
                    public void setId(int id) { this.id = id; }
                    @Embedded public Size getSize() { return (Size) size; }
                    public void setSize(Size size) { this.size = size; }
                }
                """), (factory, metamodelClass) -> {
            String before = describeMembers(metamodelClass, "_detail");
            assertEquals("id int\nsize sample.Item$Size\nsize.width int\n", before);
            factory.createEntityManager().close();
            assertEquals(before, describeMembers(metamodelClass, "_detail"));
            return null;
        });
    }

    /** The graph which was read before the deployment fails with the same exception as the one of the field. */
    @Test
    public void graphBeforeDeploymentCanNotBeModified() throws Exception {
        open(null, Map.of("sample.Item", ITEM.formatted(QUERY_WITH_OPTIONS)), (factory, metamodelClass) -> {
            Field field = metamodelClass.getDeclaredField("_detail");
            EntityGraph<?> before = (EntityGraph<?>) field.get(null);
            factory.createEntityManager().close();
            EntityGraph<?> deployed = (EntityGraph<?>) field.get(null);
            SingularAttribute<?, ?> parent = ((EntityType<?>) deployed.getGraphedType()).getSingularAttribute("parent");
            verifyImmutable(deployed, parent);
            verifyImmutable(before, parent);
            return null;
        });
    }

    @SuppressWarnings("unchecked")
    private static <T> void verifyImmutable(EntityGraph<T> graph, SingularAttribute<?, ?> attribute) {
        assertThrows(IllegalStateException.class, () -> graph.addSubgraph((SingularAttribute<T, ?>) attribute));
    }

    @Test
    public void resultSetMappingsChangedBySessionCustomizer() throws Exception {
        SessionCustomizer customizer = session -> {
            session.getProject().getDescriptorForAlias("Item").addDirectMapping("extra", "EXTRA");
            SQLResultSetMapping replaced = new SQLResultSetMapping("replaced");
            replaced.addResult(new ColumnResult("NEW"));
            session.getProject().addSQLResultSetMapping(replaced);
        };
        open(null, Map.of("sample.Item", """
                package sample;
                import jakarta.persistence.*;
                @Entity
                @SqlResultSetMapping(name = "added", entities = @EntityResult(entityClass = Item.class,
                        fields = @FieldResult(name = "extra", column = "E")))
                @SqlResultSetMapping(name = "replaced", columns = @ColumnResult(name = "OLD"))
                public class Item { @Id int id; @Transient Long extra; }
                """), Map.of(PersistenceUnitProperties.SESSION_CUSTOMIZER, customizer), (factory, metamodelClass) -> {
            factory.createEntityManager().close();
            assertEquals("extra java.lang.Long\n", describeMembers(metamodelClass, "_added"));
            assertEquals("NEW", ((ColumnMapping<?>) metamodelClass.getDeclaredField("_replaced").get(null)).columnName());
            return null;
        });
    }

    /** The types come from the mapped fields or properties, which the class can have both with different types. */
    @Test
    public void typesOfResultSetMappingBeforeDeployment() throws Exception {
        String mappings = """
                <entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm" version="4.0">
                    <entity class="sample.Parent"/>
                    <entity class="sample.Owner"/>
                </entity-mappings>
                """;
        String names = "active code day data field id kind level name owner.key.code owner.key.number part part.label part.owner.key.code part.width"
                + " parent text";
        String fields = Stream.of(names.split(" ")).map(name -> "@FieldResult(name = \"" + name + "\", column = \"C\")").collect(Collectors.joining(", "));
        assertEquals("""
                active boolean
                code java.lang.String
                data [B
                day java.time.LocalDate
                field java.lang.Integer
                id int
                kind sample.Item$Kind
                level int
                name java.lang.String
                owner sample.Owner
                owner.key sample.Owner$Key
                owner.key.code java.lang.String
                owner.key.number int
                parent sample.Parent
                part sample.Item$Part
                part.label java.lang.String
                part.owner sample.Owner
                part.owner.key sample.Owner$Key
                part.owner.key.code java.lang.String
                part.width long
                text java.lang.Object
                """, open(mappings, Map.of("sample.Item", """
                package sample;
                import jakarta.persistence.*;
                @Entity @Access(AccessType.PROPERTY)
                @SqlResultSetMapping(name = "entity", entities = @EntityResult(entityClass = Item.class, fields = {%1$s}))
                @SqlResultSetMapping(name = "holder", classes = @ConstructorResult(targetClass = Item.Holder.class,
                        entities = @EntityResult(entityClass = Item.class, fields = {%1$s})))
                public class Item extends Parent {
                    public enum Kind { A }
                    public record Holder(Item item) { }
                    @JoinColumn(name = "OWNER_CODE", referencedColumnName = "CODE")
                    @JoinColumn(name = "OWNER_NUMBER", referencedColumnName = "NUMBER")
                    @ManyToOne public Owner getOwner() { return null; }
                    public void setOwner(Owner owner) { }
                    private String kind; private Object part; private Object parent; private Object data; private Object active;
                    @Access(AccessType.FIELD) private Integer field;
                    public Kind getKind() { return Kind.valueOf(kind); }
                    public void setKind(Kind kind) { this.kind = kind.name(); }
                    @Embedded public Part getPart() { return (Part) part; }
                    public void setPart(Part part) { this.part = part; }
                    @ManyToOne public Parent getParent() { return (Parent) parent; }
                    public void setParent(Parent parent) { this.parent = parent; }
                    public byte[] getData() { return (byte[]) data; }
                    public void setData(byte[] data) { this.data = data; }
                    public boolean isActive() { return true; }
                    public void setActive(boolean active) { this.active = active; }
                    @Transient public String getField() { return null; }
                    @Convert(converter = Converters.ToString.class) public Object getText() { return null; }
                    public void setText(Object text) { }
                    @Embeddable public static class Part extends Base {
                        private String width;
                        @JoinColumn(name = "PART_CODE", referencedColumnName = "CODE")
                        @JoinColumn(name = "PART_NUMBER", referencedColumnName = "NUMBER")
                        @OneToOne public Owner getOwner() { return null; }
                        public void setOwner(Owner owner) { }
                        public long getWidth() { return Long.parseLong(width); }
                        public void setWidth(long width) { this.width = String.valueOf(width); }
                    }
                    @MappedSuperclass public static class Base {
                        private Object label;
                        public String getLabel() { return (String) label; }
                        public void setLabel(String label) { this.label = label; }
                    }
                }
                """.formatted(fields), "sample.Owner", """
                package sample;
                import jakarta.persistence.*;
                @Entity
                @SqlResultSetMapping(name = "owner", classes = @ConstructorResult(targetClass = Owner.Holder.class,
                        entities = @EntityResult(entityClass = Owner.class, fields = @FieldResult(name = "name", column = "C"))))
                public class Owner {
                    @EmbeddedId Key key; String name;
                    @Embeddable public record Key(String code, int number) { }
                    public record Holder(Owner owner) { }
                }
                """, "sample.Parent", """
                package sample;
                import jakarta.persistence.*;
                @Entity
                public class Parent extends Coded<String> {
                    private String id; private Object name;
                    @Id public int getId() { return Integer.parseInt(id); }
                    public void setId(int id) { this.id = String.valueOf(id); }
                    public String getName() { return (String) name; }
                    public void setName(String name) { this.name = name; }
                }
                """, "sample.Coded", """
                package sample;
                import jakarta.persistence.*;
                @MappedSuperclass
                public abstract class Coded<T extends Comparable<T>> {
                    private Object code; private String level; private String day;
                    @Convert(converter = Converters.ToString.class) public T getCode() { return null; }
                    public void setCode(T code) { this.code = code; }
                    public int getLevel() { return 1; }
                    public void setLevel(int level) { }
                    public java.time.LocalDate getDay() { return null; }
                    public void setDay(java.time.LocalDate day) { }
                }
                """), (factory, metamodelClass) -> {
            String before = describeMembers(metamodelClass, "_entity");
            assertEquals(before, describeMembers(metamodelClass, "_holder"));
            Class<?> ownerClass = metamodelClass.getClassLoader().loadClass("sample.Owner_");
            assertEquals("name java.lang.String\n", describeMembers(ownerClass, "_owner"));
            factory.createEntityManager().close();
            assertEquals("name java.lang.String\n", describeMembers(ownerClass, "_owner"));
            assertEquals(before, describeMembers(metamodelClass, "_entity"));
            assertEquals(before, describeMembers(metamodelClass, "_holder"));
            return before;
        }));
    }

    private static String describeMembers(Class<?> metamodelClass, String field) throws ReflectiveOperationException {
        Object mapping = metamodelClass.getDeclaredField(field).get(null);
        assertNotNull(field, mapping);
        if (mapping instanceof ConstructorMapping<?> constructor) {
            mapping = constructor.arguments()[0];
        }
        return describeMembers("", ((EntityMapping<?>) mapping).fields()).sorted().distinct().collect(Collectors.joining());
    }

    private static Stream<String> describeMembers(String path, MemberMapping<?>[] members) {
        return Stream.of(members).flatMap(member -> member instanceof EmbeddedMapping<?, ?> embedded
                ? Stream.concat(Stream.of(path + embedded.name() + " " + embedded.embeddableClass().getName() + "\n"),
                        describeMembers(path + embedded.name() + ".", embedded.fields()))
                : Stream.of(path + ((FieldMapping<?, ?>) member).name() + " " + ((FieldMapping<?, ?>) member).type().getName() + "\n"));
    }

    /** The subgraph of another entity has the same name. It is not a graph of its own. */
    @Test
    public void graphWithSubgraphOfOtherEntity() throws Exception {
        open("""
                <entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm" version="4.0">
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
            ClassLoader loader = metamodelClass.getClassLoader();
            Field field = loader.loadClass("sample.Second_").getDeclaredField("_same");
            assertNull(field.get(null));
            // The entity is the root of its graph in a persistence unit without the other one.
            try (EntityManagerFactory second = configure("graph-of-second", loader, Map.of()).managedClass(loader.loadClass("sample.Second"))
                    .createEntityManagerFactory()) {
                second.createEntityManager().close();
                EntityGraph<?> secondGraph = (EntityGraph<?>) field.get(null);
                assertEquals("sample.Second", secondGraph.getGraphedType().getJavaType().getName());
                try (EntityManagerFactory third = configure("graph-of-item", loader, Map.of()).managedClass(loader.loadClass("sample.Second"))
                        .managedClass(loader.loadClass("sample.Item")).createEntityManagerFactory()) {
                    assertSame(secondGraph, field.get(null));
                    third.createEntityManager().close();
                    assertSame(secondGraph, field.get(null));
                }
            }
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
        return open(mappings, sources, Map.of(), reader);
    }

    private <R> R open(String mappings, Map<String, String> sources, Map<String, Object> properties, MetamodelReader<R> reader) throws Exception {
        return open(mappings, mappings, sources, properties, reader);
    }

    private <R> R openWithAddedMappings(String mappings, Map<String, String> sources, MetamodelReader<R> reader) throws Exception {
        return open(null, mappings, sources, Map.of(), reader);
    }

    /**
     * @param mappings the mapping file for the generator
     * @param deployedMappings the mapping file for the factory
     */
    private <R> R open(String mappings, String deployedMappings, Map<String, String> sources, Map<String, Object> properties,
            MetamodelReader<R> reader) throws Exception {
        Path root = folder.newFolder().toPath();
        Path output = Files.createDirectories(root.resolve("classes"));
        Path metaInf = Files.createDirectories(output.resolve("META-INF"));
        // Only the generator reads it.
        Files.writeString(metaInf.resolve("persistence.xml"), """
                <persistence xmlns="https://jakarta.ee/xml/ns/persistence" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                    xsi:schemaLocation="https://jakarta.ee/xml/ns/persistence https://jakarta.ee/xml/ns/persistence/persistence_4_0.xsd" version="4.0">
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
        if (deployedMappings != null) {
            Files.writeString(metaInf.resolve("orm.xml"), deployedMappings);
        }

        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        try (URLClassLoader loader = new URLClassLoader(new URL[] {output.toUri().toURL()}, previous)) {
            Thread.currentThread().setContextClassLoader(loader);
            PersistenceConfiguration configuration = configure("generated-metamodel-" + root.getFileName(), loader, properties);
            for (Class<?> managed : List.of(loader.loadClass("sample.Item"), loader.loadClass("sample.Converters$ToString"))) {
                configuration.managedClass(managed);
            }
            for (String source : sources.keySet()) {
                if (source.endsWith("Converter")) {
                    configuration.managedClass(loader.loadClass(source));
                }
            }
            if (deployedMappings != null) {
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

    private static PersistenceConfiguration configure(String name, ClassLoader loader, Map<String, Object> properties) {
        PersistenceConfiguration configuration = new PersistenceConfiguration(name)
                .provider(PersistenceProvider.class.getName()).transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                .validationMode(ValidationMode.NONE)
                .property(PersistenceUnitProperties.CLASSLOADER, loader).property(PersistenceUnitProperties.WEAVING, "false");
        properties.forEach(configuration::property);
        for (String property : List.of(PersistenceUnitProperties.JDBC_DRIVER, PersistenceUnitProperties.JDBC_URL,
                PersistenceUnitProperties.JDBC_USER, PersistenceUnitProperties.JDBC_PASSWORD, PersistenceUnitProperties.TARGET_DATABASE)) {
            if (System.getProperty(property) != null) {
                configuration.property(property, System.getProperty(property));
            }
        }
        return configuration;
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
        for (Class<?> type : List.of(Persistence.class, CanonicalModelProcessor.class, Multitenant.class)) {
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
