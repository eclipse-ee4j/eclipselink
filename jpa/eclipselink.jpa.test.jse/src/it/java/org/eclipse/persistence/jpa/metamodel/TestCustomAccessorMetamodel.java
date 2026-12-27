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

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Convert;
import jakarta.persistence.Converter;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityGraph;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.SchemaManagementAction;
import jakarta.persistence.Transient;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.metamodel.Attribute;
import jakarta.persistence.metamodel.CollectionAttribute;
import jakarta.persistence.metamodel.ComparableAttribute;
import jakarta.persistence.metamodel.ListAttribute;
import jakarta.persistence.metamodel.ManagedType;
import jakarta.persistence.metamodel.MapAttribute;
import jakarta.persistence.metamodel.Metamodel;
import jakarta.persistence.metamodel.NumericAttribute;
import jakarta.persistence.metamodel.SetAttribute;
import jakarta.persistence.metamodel.SingularAttribute;
import jakarta.persistence.metamodel.StaticMetamodel;
import jakarta.persistence.metamodel.TextAttribute;

import org.eclipse.persistence.annotations.Customizer;
import org.eclipse.persistence.annotations.Multitenant;
import org.eclipse.persistence.annotations.TenantDiscriminatorColumn;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.DescriptorCustomizer;
import org.eclipse.persistence.dynamic.DynamicClassLoader;
import org.eclipse.persistence.internal.descriptors.PersistenceObject;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.mappings.AttributeAccessor;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.sessions.DatabaseSession;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * The metamodel of classes whose {@link DescriptorCustomizer} sets an own {@link AttributeAccessor} on every attribute.
 * Weaving replaces such an accessor. The build weaves every class it finds by its annotations, so the mapping file
 * declares the entities, mapped superclasses and embeddables of this test.
 */
public class TestCustomAccessorMetamodel {

    private static EntityManagerFactory factory;

    @Access(AccessType.FIELD)
    public static class Base {
        @Id
        long id;
        String inherited;
        @ElementCollection
        List<String> inheritedList = new ArrayList<>();
        @ElementCollection
        Collection<String> inheritedCollection = new ArrayList<>();
    }

    @Access(AccessType.FIELD)
    @Customizer(AllAttributes.class)
    public static class Fields extends Base {
        String text;
        @Convert(converter = CodeConverter.class)
        Code<String> code;
        @ElementCollection
        List<String> list = new ArrayList<>();
        @ElementCollection
        Collection<String> collection = new ArrayList<>();
        @ElementCollection
        Set<String> set = new HashSet<>();
        @ElementCollection
        Map<String, String> map = new HashMap<>();
        @OneToMany
        List<Properties> entities = new ArrayList<>();
        @ManyToOne
        Properties entity;
        @Embedded
        Part part = new Part();

        /** Not the attribute, which uses field access. */
        String getText() {
            return text;
        }
    }

    public record Code<T extends Comparable<T>>(T value) implements Comparable<Code<T>> {
        @Override
        public int compareTo(Code<T> other) {
            return value.compareTo(other.value);
        }
    }

    @Converter
    public static class CodeConverter implements AttributeConverter<Code<String>, String> {
        @Override
        public String convertToDatabaseColumn(Code<String> code) {
            return code == null ? null : code.value();
        }

        @Override
        public Code<String> convertToEntityAttribute(String value) {
            return value == null ? null : new Code<>(value);
        }
    }

    @StaticMetamodel(Fields.class)
    public static class Fields_ {
        public static volatile TextAttribute<Fields> text;
        public static volatile ComparableAttribute<Fields, Code<String>> code;
        public static volatile ListAttribute<Fields, String> list;
    }

    @Access(AccessType.FIELD)
    @Customizer(AllAttributes.class)
    public static class Part {
        String partText;
        @ElementCollection
        Collection<String> partCollection = new ArrayList<>();
    }

    @Access(AccessType.PROPERTY)
    public static class PropertyBase {
        private Collection<String> stored = new ArrayList<>();

        @ElementCollection
        public Collection<String> getInheritedProperty() {
            return stored;
        }

        public void setInheritedProperty(Collection<String> stored) {
            this.stored = stored;
        }
    }

    @Access(AccessType.PROPERTY)
    @Customizer(AllAttributes.class)
    public static class Properties extends PropertyBase {
        private long key;
        private String text;
        private boolean on;
        private Collection<String> values = new ArrayList<>();
        @Access(AccessType.FIELD)
        private String field;

        @Id
        public long getId() {
            return key;
        }

        public void setId(long id) {
            this.key = id;
        }

        /** There is a field of the same name. */
        public String getText() {
            return text;
        }

        public void setText(String text) {
            this.text = text;
        }

        public boolean isActive() {
            return on;
        }

        public void setActive(boolean active) {
            this.on = active;
        }

        @ElementCollection
        public Collection<String> getCollection() {
            return values;
        }

        public void setCollection(Collection<String> collection) {
            this.values = collection;
        }
    }

    @Access(AccessType.FIELD)
    @Customizer(AllAttributes.class)
    public static class Parent {
        @Id
        long id;
        Integer hidden;
        @ElementCollection
        Collection<String> hiddenCollection = new ArrayList<>();
        @Transient
        private Number stored;

        @Access(AccessType.PROPERTY)
        public Number getNumber() {
            return stored;
        }

        public void setNumber(Number number) {
            this.stored = number;
        }
    }

    /** Declares fields and a method with the names of inherited attributes. */
    @Access(AccessType.FIELD)
    public static class Child extends Parent {
        @Transient
        String hidden;
        @Transient
        List<Integer> hiddenCollection = new ArrayList<>();

        @Override
        @Transient
        public Integer getNumber() {
            return 1;
        }
    }

    /** The accessor of the attribute returns a String. */
    @Access(AccessType.FIELD)
    @Customizer(ConvertedAttribute.class)
    public static class Converted {
        @Id
        long id;
        Locale locale;
    }

    public record Text(String text) {
    }

    /** The mapping of the tenant discriminator has neither a field nor a method. */
    @Access(AccessType.FIELD)
    @Multitenant
    @TenantDiscriminatorColumn(name = "TENANT", contextProperty = "custom-accessor.tenant", primaryKey = true)
    public static class Tenant {
        @Id
        long id;
    }

    /** Woven by the build, unlike the other classes of this test. */
    @Entity(name = "CustomAccessorWoven")
    @Access(AccessType.FIELD)
    public static class Woven {
        @Id
        long id;
        @Embedded
        WovenPart part;
    }

    @Embeddable
    @Access(AccessType.FIELD)
    @Customizer(AllAttributes.class)
    public static class WovenPart {
        String partText;
    }

    /** Has an attribute without a field or a method. */
    @Access(AccessType.FIELD)
    @Customizer(VirtualAttribute.class)
    public static class Virtual {
        @Id
        long id;
    }

    /** Sets an own accessor on each attribute, which delegates to the one of EclipseLink. */
    public static class AllAttributes implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            for (DatabaseMapping mapping : descriptor.getMappings()) {
                mapping.setAttributeAccessor(new DelegatingAccessor(mapping.getAttributeAccessor(),
                        "id".equals(mapping.getAttributeName()) ? long.class : "active".equals(mapping.getAttributeName()) ? boolean.class : null));
            }
        }
    }

    public static class ConvertedAttribute implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            descriptor.getMappingForAttributeName("locale").setAttributeAccessor(new AttributeAccessor() {
                {
                    setAttributeName("locale");
                }

                @Override
                public Class<?> getAttributeClass() {
                    return String.class;
                }

                @Override
                public Object getAttributeValueFromObject(Object object) {
                    Locale locale = ((Converted) object).locale;
                    return locale == null ? null : locale.toLanguageTag();
                }

                @Override
                public void setAttributeValueInObject(Object object, Object value) {
                    ((Converted) object).locale = value == null ? null : Locale.forLanguageTag((String) value);
                }
            });
        }
    }

    public static class VirtualAttribute implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            descriptor.addDirectMapping("virtual", "VIRTUAL_VALUE").setAttributeAccessor(new AttributeAccessor() {
                {
                    setAttributeName("virtual");
                }

                @Override
                public Object getAttributeValueFromObject(Object object) {
                    return "v";
                }

                @Override
                public void setAttributeValueInObject(Object object, Object value) {
                }
            });
        }
    }

    public static class DelegatingAccessor extends AttributeAccessor {
        private final AttributeAccessor delegate;
        private final Class<?> type;

        DelegatingAccessor(AttributeAccessor delegate, Class<?> type) {
            this.delegate = delegate;
            this.type = type;
            setAttributeName(delegate.getAttributeName());
        }

        @Override
        public Class<?> getAttributeClass() {
            return type == null ? super.getAttributeClass() : type;
        }

        @Override
        public void initializeAttributes(Class<?> descriptorClass) {
            delegate.initializeAttributes(descriptorClass);
        }

        @Override
        public Object getAttributeValueFromObject(Object object) {
            return delegate.getAttributeValueFromObject(object);
        }

        @Override
        public void setAttributeValueInObject(Object object, Object value) {
            delegate.setAttributeValueInObject(object, value);
        }
    }

    @BeforeClass
    public static void open() {
        factory = configuration("custom-accessor-metamodel")
                .mappingFile("META-INF/custom-accessor-metamodel-orm.xml")
                .managedClass(CodeConverter.class)
                .createEntityManagerFactory();
        assertFalse("woven", PersistenceObject.class.isAssignableFrom(Fields.class));
    }

    @AfterClass
    public static void close() {
        if (factory != null) {
            factory.close();
        }
    }

    @Test
    public void testFieldAccess() throws Exception {
        ManagedType<Fields> type = factory.getMetamodel().managedType(Fields.class);
        for (String name : List.of("text", "code", "list", "collection", "set", "map", "entities", "entity", "part")) {
            assertEquals(Fields.class.getDeclaredField(name), type.getAttribute(name).getJavaMember());
        }
        for (String name : List.of("id", "inherited", "inheritedList", "inheritedCollection")) {
            assertEquals(Base.class.getDeclaredField(name), type.getAttribute(name).getJavaMember());
        }
    }

    @Test
    public void testPropertyAccess() throws Exception {
        ManagedType<Properties> type = factory.getMetamodel().managedType(Properties.class);
        assertEquals(Properties.class.getDeclaredMethod("getId"), type.getAttribute("id").getJavaMember());
        assertEquals(Properties.class.getDeclaredMethod("getText"), type.getAttribute("text").getJavaMember());
        assertEquals(Properties.class.getDeclaredMethod("isActive"), type.getAttribute("active").getJavaMember());
        assertEquals(Properties.class.getDeclaredMethod("getCollection"), type.getAttribute("collection").getJavaMember());
        assertEquals(PropertyBase.class.getDeclaredMethod("getInheritedProperty"), type.getAttribute("inheritedProperty").getJavaMember());
        assertEquals(Properties.class.getDeclaredField("field"), type.getAttribute("field").getJavaMember());
    }

    @Test
    public void testMappedSuperclass() throws Exception {
        ManagedType<Base> fields = factory.getMetamodel().managedType(Base.class);
        for (String name : List.of("id", "inherited", "inheritedList", "inheritedCollection")) {
            assertEquals(Base.class.getDeclaredField(name), fields.getAttribute(name).getJavaMember());
        }
        assertType(ListAttribute.class, List.class, fields, "inheritedList");
        assertType(CollectionAttribute.class, Collection.class, fields, "inheritedCollection");
        ManagedType<PropertyBase> properties = factory.getMetamodel().managedType(PropertyBase.class);
        assertEquals(PropertyBase.class.getDeclaredMethod("getInheritedProperty"), properties.getAttribute("inheritedProperty").getJavaMember());
        assertType(CollectionAttribute.class, Collection.class, properties, "inheritedProperty");
    }

    @Test
    public void testEmbeddable() throws Exception {
        ManagedType<Part> type = factory.getMetamodel().managedType(Part.class);
        for (String name : List.of("partText", "partCollection")) {
            assertEquals(Part.class.getDeclaredField(name), type.getAttribute(name).getJavaMember());
        }
        assertType(CollectionAttribute.class, Collection.class, type, "partCollection");
        assertType(TextAttribute.class, String.class, type, "partText");
    }

    @Test
    public void testAttributeTypes() {
        Metamodel metamodel = factory.getMetamodel();
        ManagedType<?> fields = metamodel.managedType(Fields.class);
        assertType(TextAttribute.class, String.class, fields, "text");
        assertType(TextAttribute.class, String.class, fields, "inherited");
        assertType(ComparableAttribute.class, Code.class, fields, "code");
        assertType(ListAttribute.class, List.class, fields, "list");
        assertType(ListAttribute.class, List.class, fields, "inheritedList");
        assertType(ListAttribute.class, List.class, fields, "entities");
        assertType(CollectionAttribute.class, Collection.class, fields, "collection");
        assertType(CollectionAttribute.class, Collection.class, fields, "inheritedCollection");
        assertType(SetAttribute.class, Set.class, fields, "set");
        assertType(MapAttribute.class, Map.class, fields, "map");
        assertType(SingularAttribute.class, Properties.class, fields, "entity");
        assertType(SingularAttribute.class, Part.class, fields, "part");
        ManagedType<?> properties = metamodel.managedType(Properties.class);
        assertType(TextAttribute.class, String.class, properties, "text");
        assertType(CollectionAttribute.class, Collection.class, properties, "collection");
        assertType(CollectionAttribute.class, Collection.class, properties, "inheritedProperty");
    }

    @Test
    public void testStaticMetamodel() {
        ManagedType<Fields> type = factory.getMetamodel().managedType(Fields.class);
        assertSame(type.getAttribute("text"), Fields_.text);
        assertSame(type.getAttribute("code"), Fields_.code);
        assertSame(type.getAttribute("list"), Fields_.list);
    }

    @Test
    public void testEntityGraph() {
        try (EntityManager em = factory.createEntityManager()) {
            EntityGraph<Fields> graph = em.createEntityGraph(Fields.class);
            graph.addAttributeNodes("list");
            assertEquals(1, graph.getAttributeNodes().size());
        }
    }

    /** The attributes of the child are those of the parent. */
    @Test
    public void testHiddenMembers() throws Exception {
        for (Class<? extends Parent> javaClass : List.of(Parent.class, Child.class)) {
            ManagedType<? extends Parent> type = factory.getMetamodel().managedType(javaClass);
            assertEquals(Parent.class.getDeclaredField("hidden"), type.getAttribute("hidden").getJavaMember());
            assertEquals(Parent.class.getDeclaredField("hiddenCollection"), type.getAttribute("hiddenCollection").getJavaMember());
            assertEquals(Parent.class.getDeclaredMethod("getNumber"), type.getAttribute("number").getJavaMember());
            assertType(NumericAttribute.class, Integer.class, type, "hidden");
            assertType(CollectionAttribute.class, Collection.class, type, "hiddenCollection");
            assertType(SingularAttribute.class, Number.class, type, "number");
            assertEquals("hidden", type.getSingularAttribute("hidden", Integer.class).getName());
            assertEquals("hiddenCollection", type.getCollection("hiddenCollection", String.class).getName());
        }
    }

    /** Queries return the type the accessor states, not the one of the field. */
    @Test
    public void testTypeOfAccessor() throws Exception {
        ManagedType<Converted> type = factory.getMetamodel().managedType(Converted.class);
        assertType(TextAttribute.class, String.class, type, "locale");
        assertEquals(Converted.class.getDeclaredField("locale"), type.getAttribute("locale").getJavaMember());
    }

    @Test
    public void testQueryWithTypeOfAccessor() {
        try (EntityManagerFactory converted = configuration("custom-accessor-query")
                .mappingFile("META-INF/custom-accessor-query-orm.xml")
                .schemaManagementDatabaseAction(SchemaManagementAction.DROP_AND_CREATE)
                .createEntityManagerFactory()) {
            converted.runInTransaction(em -> {
                Converted entity = new Converted();
                entity.id = 1;
                entity.locale = Locale.GERMANY;
                em.persist(entity);
            });
            try (EntityManager em = converted.createEntityManager()) {
                CriteriaBuilder builder = em.getCriteriaBuilder();
                CriteriaQuery<Text> query = builder.createQuery(Text.class);
                query.select(builder.construct(Text.class, query.from(Converted.class).get("locale")));
                assertEquals(new Text("de-DE"), em.createQuery(query).getSingleResult());
            } finally {
                converted.getSchemaManager().drop(false);
            }
        }
    }

    @Test
    public void testTenantDiscriminator() throws Exception {
        ManagedType<Tenant> type = factory.getMetamodel().managedType(Tenant.class);
        assertEquals(Tenant.class.getDeclaredField("id"), type.getAttribute("id").getJavaMember());
        assertNull(type.getAttribute("custom-accessor.tenant").getJavaMember());
    }

    /** Weaving doesn't replace the accessors of an embeddable. */
    @Test
    public void testWovenEmbeddable() throws Exception {
        assertTrue("not woven", PersistenceObject.class.isAssignableFrom(Woven.class));
        try (EntityManagerFactory woven = configuration("custom-accessor-woven")
                .managedClass(Woven.class)
                .managedClass(WovenPart.class)
                .createEntityManagerFactory()) {
            ManagedType<WovenPart> type = woven.getMetamodel().managedType(WovenPart.class);
            assertEquals(WovenPart.class.getDeclaredField("partText"), type.getAttribute("partText").getJavaMember());
            assertType(TextAttribute.class, String.class, type, "partText");
        }
    }

    /** Customizers replace the accessors after the project was read from the cache. */
    @Test
    public void testProjectCache() throws Exception {
        Path file = Files.createTempFile("custom-accessor", ".cache");
        Files.delete(file);
        try {
            for (boolean cached : new boolean[] {false, true}) {
                assertEquals(cached, Files.exists(file));
                try (EntityManagerFactory emf = configuration("custom-accessor-cache")
                        .mappingFile("META-INF/custom-accessor-metamodel-orm.xml")
                        .managedClass(CodeConverter.class)
                        .property(PersistenceUnitProperties.PROJECT_CACHE, "java-serialization")
                        .property(PersistenceUnitProperties.PROJECT_CACHE_FILE, file.toString())
                        .createEntityManagerFactory()) {
                    ManagedType<Properties> type = emf.getMetamodel().managedType(Properties.class);
                    assertEquals(Properties.class.getDeclaredMethod("getText"), type.getAttribute("text").getJavaMember());
                    assertEquals(Properties.class.getDeclaredMethod("getCollection"), type.getAttribute("collection").getJavaMember());
                    assertType(CollectionAttribute.class, Collection.class, type, "collection");
                }
            }
        } finally {
            Files.deleteIfExists(file);
        }
    }

    /** The name of the get method is internal, the properties of a mapping belong to the application. */
    @Test
    public void testMappingProperties() {
        ClassDescriptor descriptor = factory.unwrap(DatabaseSession.class).getDescriptor(Properties.class);
        for (DatabaseMapping mapping : descriptor.getMappings()) {
            assertTrue(mapping.getAttributeName(), mapping.getProperties().isEmpty());
        }
    }

    /** There is nothing the metamodel could return. */
    @Test
    public void testAttributeWithoutMember() {
        Attribute<?, ?> attribute = factory.getMetamodel().managedType(Virtual.class).getAttribute("virtual");
        assertNull(attribute.getJavaMember());
    }

    /** A dynamic entity has no members either. */
    @Test
    public void testDynamicEntity() {
        try (EntityManagerFactory dynamic = configuration("dynamic-metamodel")
                .mappingFile("META-INF/dynamic-metamodel-orm.xml")
                .property(PersistenceUnitProperties.CLASSLOADER, new DynamicClassLoader(getClass().getClassLoader()))
                .createEntityManagerFactory()) {
            Set<? extends Attribute<?, ?>> attributes = dynamic.getMetamodel().getEntities().iterator().next().getAttributes();
            assertEquals(3, attributes.size());
            attributes.forEach(attribute -> assertNull(attribute.getJavaMember()));
        }
    }

    private static PersistenceConfiguration configuration(String name) {
        PersistenceConfiguration configuration = new PersistenceConfiguration(name)
                .provider(PersistenceProvider.class.getName())
                .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL);
        for (String property : List.of(PersistenceUnitProperties.JDBC_DRIVER, PersistenceUnitProperties.JDBC_URL,
                PersistenceUnitProperties.JDBC_USER, PersistenceUnitProperties.JDBC_PASSWORD, PersistenceUnitProperties.TARGET_DATABASE)) {
            String value = System.getProperty(property);
            if (value != null) {
                configuration.property(property, value);
            }
        }
        return configuration;
    }

    private static void assertType(Class<?> attributeType, Class<?> javaType, ManagedType<?> type, String name) {
        Attribute<?, ?> attribute = type.getAttribute(name);
        assertTrue(attribute.toString(), attributeType.isInstance(attribute));
        assertSame(attribute.toString(), javaType, attribute.getJavaType());
    }
}
