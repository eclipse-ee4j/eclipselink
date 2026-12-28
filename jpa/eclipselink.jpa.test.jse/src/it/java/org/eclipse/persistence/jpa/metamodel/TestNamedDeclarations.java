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

import java.lang.reflect.Field;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityGraph;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.PessimisticLockScope;
import jakarta.persistence.QueryFlushMode;
import jakarta.persistence.Reference;
import jakarta.persistence.StatementReference;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.TypedQueryReference;
import jakarta.persistence.ValidationMode;
import jakarta.persistence.metamodel.Attribute;
import jakarta.persistence.metamodel.MapAttribute;
import jakarta.persistence.metamodel.PluralAttribute;
import jakarta.persistence.metamodel.SingularAttribute;
import jakarta.persistence.sql.ResultSetMapping;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.internal.jpa.EntityManagerFactoryDelegate;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.jpa.metamodel.model.NamedDeclarationModels.Base;
import org.eclipse.persistence.jpa.metamodel.model.NamedDeclarationModels.Base_;
import org.eclipse.persistence.jpa.metamodel.model.NamedDeclarationModels.Item;
import org.eclipse.persistence.jpa.metamodel.model.NamedDeclarationModels.Item_;
import org.eclipse.persistence.jpa.metamodel.model.NamedDeclarationModels.Other;
import org.eclipse.persistence.jpa.metamodel.model.NamedDeclarationModels.Other_;
import org.eclipse.persistence.jpa.metamodel.model.NamedDeclarationModels.Row;
import org.eclipse.persistence.jpa.metamodel.model.NamedDeclarationModels.Size;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** The fields for named queries, statements, entity graphs and result set mappings in canonical metamodel classes. */
public class TestNamedDeclarations {

    private EntityManagerFactory factory;

    @Before
    public void setUp() throws Exception {
        clearFields();
        factory = open("named-declarations");
    }

    private static void clearFields() throws IllegalAccessException {
        for (Class<?> metamodelClass : List.of(Base_.class, Item_.class, Other_.class)) {
            for (Field field : metamodelClass.getDeclaredFields()) {
                field.set(null, null);
            }
        }
    }

    private static void assertAllFieldsAreSet() throws IllegalAccessException {
        for (Class<?> metamodelClass : List.of(Base_.class, Item_.class, Other_.class)) {
            for (Field field : metamodelClass.getDeclaredFields()) {
                assertNotNull(field.toString(), field.get(null));
            }
        }
    }

    @After
    public void tearDown() {
        if (factory.isOpen()) {
            factory.close();
        }
    }

    @Test
    public void allFieldsAreSetByDeployment() throws Exception {
        factory.createEntityManager().close();
        assertAllFieldsAreSet();
        assertEquals("nd.typed", Item_._nd_typed_.getName());
        assertEquals("nd_typed", Other_._nd_typed_.getName());
        assertEquals("nd.parent", Item_._nd_parent.getName());
        assertEquals("nd_parent", Other_._nd_parent.getName());
        assertEquals("NdItem", Item_._NdItem.getName());
    }

    @Test
    public void referencesDescribeTheirAnnotations() {
        factory.createEntityManager().close();
        assertEquals(Item.class, Item_._nd_typed_.getResultType());
        assertEquals("5000", String.valueOf(Item_._nd_typed_.getHints().get("jakarta.persistence.query.timeout")));
        assertEquals(Object[].class, Item_._nd_pairs_.getResultType());
        assertEquals(Integer.class, Item_._nd_count_.getResultType());
        assertEquals(Row.class, Item_._nd_nativeRow_.getResultType());
        assertNull(Item_._nd_nativeAny_.getResultType());
        assertNull(Item_._nd_nativeSingle_.getResultType());
        assertTrue(Item_._nd_rename_.getOptions().isEmpty());
        assertEquals("6000", String.valueOf(Item_._nd_rename_.getHints().get("jakarta.persistence.query.timeout")));
        for (Reference reference : List.of(Item_._nd_typed_, Item_._nd_rename_)) {
            assertNull(reference.getArguments());
            assertNull(reference.getParameterNames());
            assertNull(reference.getParameterTypes());
        }
    }

    @Test
    public void fieldsCanBeReadBeforeDeployment() {
        TypedQueryReference<Item> query = Item_._nd_typed_;
        TypedQueryReference<Item> inherited = Base_._nd_inherited_;
        StatementReference statement = Item_._nd_rename_;
        EntityGraph<Item> graph = Item_._nd_parent;
        assertEquals("nd.typed", query.getName());
        assertEquals("nd.rename", statement.getName());
        assertEquals("nd.parent", graph.getName());
        assertFalse("The name must not deploy the persistence unit", isDeployed());
        inTransaction(manager -> {
            assertEquals(1, manager.createStatement(statement).setParameter("name", "renamed").setParameter("id", 1).execute());
            assertEquals(1, manager.createQuery(query).setParameter("name", "renamed").getSingleResult().id);
            assertEquals(2, manager.createQuery(inherited).getResultList().size());
            assertEquals("renamed", manager.find(graph, 2).parent.name);
        });
        assertEquals(Item.class, query.getResultType());
        assertEquals(1, graph.getAttributeNodes().size());
    }

    @Test
    public void detailsOfQueryDeployThePersistenceUnit() {
        TypedQueryReference<Item> query = Item_._nd_typed_;
        assertFalse(isDeployed());
        assertEquals(Item.class, query.getResultType());
        assertTrue(isDeployed());
        assertEquals("5000", String.valueOf(query.getHints().get("jakarta.persistence.query.timeout")));
        assertTrue(query.getOptions().isEmpty());
    }

    @Test
    public void detailsOfStatementDeployThePersistenceUnit() {
        StatementReference statement = Item_._nd_rename_;
        assertFalse(isDeployed());
        assertEquals("6000", String.valueOf(statement.getHints().get("jakarta.persistence.query.timeout")));
        assertTrue(isDeployed());
        assertTrue(statement.getOptions().isEmpty());
    }

    @Test
    public void detailsOfGraphDeployThePersistenceUnit() {
        EntityGraph<Item> graph = Item_._nd_parent;
        assertFalse(isDeployed());
        assertTrue(graph.hasAttributeNode("parent"));
        assertTrue(isDeployed());
        assertEquals(Item.class, graph.getGraphedType().getJavaType());
        assertEquals("parent", graph.getAttributeNode("parent").getAttributeName());
        assertTrue(graph.hasAttributeNode(factory.getMetamodel().entity(Item.class).getAttribute("parent")));
        assertFalse(graph.hasAttributeNode(factory.getMetamodel().entity(Item.class).getAttribute("name")));
    }

    @Test
    public void referencesHaveOptionsOfTheirAnnotations() {
        TypedQueryReference<Item> options = Item_._nd_options_;
        TypedQueryReference<Item> hints = Item_._nd_hints_;
        TypedQueryReference<String> nativeOptions = Item_._nd_nativeOptions_;
        assertFalse(isDeployed());
        verifyOptions(options, hints, nativeOptions);
        assertTrue(isDeployed());
        verifyOptions(Item_._nd_options_, Item_._nd_hints_, Item_._nd_nativeOptions_);
    }

    private static void verifyOptions(TypedQueryReference<Item> options, TypedQueryReference<Item> hints, TypedQueryReference<String> nativeOptions) {
        assertEquals("nd.parent", options.getEntityGraphName());
        assertEquals(Set.of(LockModeType.PESSIMISTIC_READ, PessimisticLockScope.EXTENDED, QueryFlushMode.NO_FLUSH), options.getOptions());
        assertEquals(Map.of(), options.getHints());
        assertEquals("NdItem", hints.getEntityGraphName());
        assertEquals(Map.of("jakarta.persistence.fetchgraph", "nd.parent", "eclipselink.flush", "false"), hints.getHints());
        assertEquals(Set.of(QueryFlushMode.FLUSH), hints.getOptions());
        assertEquals(Map.of(), nativeOptions.getHints());
        assertNull(nativeOptions.getEntityGraphName());
        assertEquals(Set.of(QueryFlushMode.NO_FLUSH), nativeOptions.getOptions());
        // These have the defaults.
        assertNull(Item_._nd_typed_.getEntityGraphName());
        assertEquals(Set.of(), Item_._nd_typed_.getOptions());
    }

    /** A hint overrides the entity graph and the flush mode of the annotation, also if the query is created with the reference. */
    @Test
    public void referenceCreatesTheNamedQuery() {
        for (TypedQueryReference<Item> reference : List.of(Item_._nd_hints_, Item_._nd_options_)) {
            try (EntityManager manager = factory.createEntityManager(); EntityAgent agent = factory.createEntityAgent()) {
                verifySameQuery(manager.createNamedQuery(reference.getName(), Item.class), manager.createQuery(reference));
                verifySameQuery(agent.createNamedQuery(reference.getName(), Item.class), agent.createQuery(reference));
                verifySameQuery(manager.createNamedQuery(reference.getName(), Item.class), manager.createQuery(reference));
                TypedQueryReference<Item> augmented = factory.getCriteriaBuilder().augment(reference, criteria -> { });
                verifySameQuery(manager.createNamedQuery(reference.getName(), Item.class), manager.createQuery(augmented));
                verifySameQuery(agent.createNamedQuery(reference.getName(), Item.class), agent.createQuery(augmented));
            }
        }
    }

    /** The entity graph of the query does not belong to the other result type. */
    @Test
    public void augmentedReferenceWithOtherResultType() {
        TypedQueryReference<String> names = factory.getCriteriaBuilder().augment(Item_._nd_graph_, String.class,
                criteria -> criteria.select(criteria.getRoots().iterator().next().get("name")));
        inTransaction(manager -> assertEquals(List.of("first", "second"), manager.createQuery(names).getResultList()));
        try (EntityAgent agent = factory.createEntityAgent()) {
            // The rows are not committed.
            assertEquals(List.of(), agent.createQuery(names).getResultList());
        }
    }

    private static void verifySameQuery(TypedQuery<Item> expected, TypedQuery<Item> actual) {
        assertEquals(expected.getHints().toString(), actual.getHints().toString());
        assertEquals(expected.getLockMode(), actual.getLockMode());
        assertEquals(expected.getLockScope(), actual.getLockScope());
        assertEquals(expected.getQueryFlushMode(), actual.getQueryFlushMode());
        assertEquals(expected.getOptions(), actual.getOptions());
    }

    /** The query without a result class has no field, but its name leads to the one of the statement. */
    @Test
    public void statementIsNotReplacedByQuery() {
        for (StatementReference statement : List.of(Item_._nd_delete_, Item_._nd_remove_)) {
            inTransaction(manager -> {
                assertEquals(1, manager.createStatement(statement).execute());
                assertEquals(List.of("first"), manager.createQuery(Item_._nd_nativeSingle_).getResultList());
            });
        }
        assertEquals("nd-delete", Item_._nd_delete_.getName());
        assertEquals("nd-remove", Item_._nd_remove_.getName());
        inTransaction(manager -> assertEquals(1, manager.createStatement(Item_._nd_delete_).execute()));
        inTransaction(manager -> assertEquals(1, manager.createStatement(Item_._nd_remove_).execute()));
    }

    @Test
    public void queriesAndStatementsAreExecuted() {
        inTransaction(manager -> {
            assertEquals("second", manager.createQuery(Item_._nd_typed_).setParameter("name", "second").getSingleResult().name);
            assertEquals(1, ((Item) manager.createQuery(Item_._nd_untyped_).getResultList().get(0)).id);
            assertArrayEquals(new Object[] {1, "first"}, manager.createQuery(Item_._nd_pairs_).getResultList().get(0));
            assertEquals(List.of(1, 2), manager.createQuery(Item_._nd_count_).getResultList());
            assertEquals(List.of(new Row(1, "first"), new Row(2, "second")), manager.createQuery(Item_._nd_nativeRow_).getResultList());
            assertEquals(List.of("first", "second"), manager.createQuery(Item_._nd_nativeSingle_).getResultList());
            assertArrayEquals(new Object[] {1, "first"}, (Object[]) manager.createQuery(Item_._nd_nativeAny_).getResultList().get(0));
            assertEquals(1, manager.createStatement(Item_._nd_rename_).setParameter("name", "renamed").setParameter("id", 1).execute());
            assertEquals(1, manager.createStatement(Item_._nd_nativeRename_).setParameter(1, 2).execute());
            assertEquals(List.of("renamed", "native"), manager.createQuery(Item_._nd_nativeSingle_).getResultList());
        });
    }

    @Test
    public void queriesWithoutResultTypeAreExecutedByAgent() {
        try (EntityAgent agent = factory.createEntityAgent()) {
            assertTrue(agent.createQuery(Item_._nd_untyped_).getResultList().isEmpty());
            assertTrue(agent.createQuery(Item_._nd_nativeAny_).getResultList().isEmpty());
        }
    }

    @Test
    public void resultSetMappingsReadTheResults() {
        inTransaction(manager -> {
            String sql = "SELECT ID, NAME, PARENT_ID FROM JPA_ND_ITEM ORDER BY ID";
            assertEquals(new Row(1, "first"), manager.createNativeQuery(sql, Item_._nd_row).getResultList().get(0));
            assertEquals("second", manager.createNativeQuery(sql, Item_._nd_entity).getResultList().get(1).name);
            assertEquals(List.of("first", "second"), manager.createNativeQuery(sql, Item_._nd_name).getResultList());
            Object[] several = manager.createNativeQuery(sql, Item_._nd_several).getResultList().get(0);
            assertEquals(1, ((Item) several[0]).id);
            assertEquals("first", several[1]);
        });
    }

    @Test
    public void allFieldsAreSetByCreationOfFactory() throws Exception {
        assertAllFieldsAreSet();
        assertFalse(isDeployed());
    }

    @Test
    public void resultSetMappingsAreUsableBeforeDeployment() {
        List<ResultSetMapping<?>> before = mappings();
        ResultSetMapping<Item> fields = Item_._nd_fields;
        assertFalse(isDeployed());
        inTransaction(manager -> {
            String sql = "SELECT ID AS I, NAME AS N, PARENT_ID AS P, WIDTH AS W FROM JPA_ND_ITEM ORDER BY ID";
            List<Item> items = manager.createNativeQuery(sql, fields).getResultList();
            assertEquals("second", items.get(1).name);
            assertEquals(20, items.get(1).size.getWidth());
        });
        // The types of the members come from the classes before the deployment.
        assertEquals(describe(mappings()), describe(before));
    }

    private static List<ResultSetMapping<?>> mappings() {
        return List.of(Item_._nd_row, Item_._nd_entity, Item_._nd_fields, Item_._nd_name, Item_._nd_several);
    }

    private static String describe(Object value) {
        if (value instanceof Collection<?> values) {
            return values.stream().map(TestNamedDeclarations::describe).toList().toString();
        } else if (value instanceof Object[] values) {
            return describe(List.of(values));
        } else if (!(value instanceof Record)) {
            return String.valueOf(value);
        }
        StringBuilder description = new StringBuilder(value.getClass().getSimpleName());
        for (RecordComponent component : value.getClass().getRecordComponents()) {
            try {
                description.append(' ').append(component.getName()).append('=').append(describe(component.getAccessor().invoke(value)));
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        }
        return description.toString();
    }

    /** A factory which was closed does not matter as long as there is another one. */
    @Test
    public void placeholderUsesOpenFactory() {
        TypedQueryReference<Item> query = Item_._nd_typed_;
        try (EntityManagerFactory second = open("named-declarations-second")) {
            factory.close();
            assertEquals(Item.class, query.getResultType());
        }
    }

    /** The exception says that the closed factory can't be deployed, like the one of an attribute. */
    @Test
    public void placeholderOfClosedFactory() {
        TypedQueryReference<Item> query = Item_._nd_typed_;
        factory.close();
        PersistenceException exception = assertThrows(PersistenceException.class, query::getResultType);
        assertTrue(exception.getMessage(), exception.getMessage().contains("EclipseLink-28013"));
    }

    /** The persistence unit knows the mapped superclass only from its entity. */
    @Test
    public void mappedSuperclassIsNotListed() throws Exception {
        factory.close();
        clearFields();
        factory = configure("named-declarations-unlisted").managedClass(Item.class).managedClass(Other.class)
                .managedClass(Size.class).createEntityManagerFactory();
        assertAllFieldsAreSet();
        factory.createEntityManager().close();
        assertAllFieldsAreSet();
        assertEquals(Item.class, Base_._nd_inherited_.getResultType());
    }

    /** Only a validation of the mapping file would report the query. */
    @Test
    public void queryWithoutNameInXml() throws Exception {
        factory.close();
        clearFields();
        factory = configure("named-declarations-unnamed").managedClass(Base.class).managedClass(Item.class).managedClass(Other.class)
                .managedClass(Size.class).mappingFile("META-INF/named-declarations-unnamed-query-orm.xml").createEntityManagerFactory();
        assertAllFieldsAreSet();
        factory.createEntityManager().close();
        assertAllFieldsAreSet();
    }

    @Test
    public void graphCanNotBeModified() {
        EntityGraph<Item> placeholder = Item_._nd_parent;
        verifyImmutable(placeholder);
        assertFalse(isDeployed());
        factory.createEntityManager().close();
        verifyImmutable(placeholder);
        verifyImmutable(Item_._nd_parent);
        assertEquals(1, Item_._nd_parent.getAttributeNodes().size());
    }

    private static void verifyImmutable(EntityGraph<Item> graph) {
        // The exception does not depend on the attribute, which a placeholder can't check.
        for (SingularAttribute<Item, Item> parent : Arrays.asList(Item_.parent, null)) {
            assertThrows(IllegalStateException.class, () -> graph.addAttributeNode(parent));
            assertThrows(IllegalStateException.class, () -> graph.addAttributeNodes(parent));
            assertThrows(IllegalStateException.class, () -> graph.addSubgraph(parent));
            assertThrows(IllegalStateException.class, () -> graph.addTreatedSubgraph(parent, Item.class));
            assertThrows(IllegalStateException.class, () -> graph.removeAttributeNode(parent));
        }
        for (String name : List.of("parent", "unknown")) {
            assertThrows(IllegalStateException.class, () -> graph.addAttributeNode(name));
            assertThrows(IllegalStateException.class, () -> graph.addAttributeNodes(name));
            assertThrows(IllegalStateException.class, () -> graph.addSubgraph(name));
            assertThrows(IllegalStateException.class, () -> graph.addSubgraph(name, Item.class));
            assertThrows(IllegalStateException.class, () -> graph.addKeySubgraph(name));
            assertThrows(IllegalStateException.class, () -> graph.addKeySubgraph(name, Item.class));
            assertThrows(IllegalStateException.class, () -> graph.addElementSubgraph(name));
            assertThrows(IllegalStateException.class, () -> graph.addElementSubgraph(name, Item.class));
            assertThrows(IllegalStateException.class, () -> graph.removeAttributeNode(name));
        }
        PluralAttribute<Item, List<Item>, Item> list = null;
        MapAttribute<Item, Item, Item> map = null;
        assertThrows(IllegalStateException.class, () -> graph.addElementSubgraph(list));
        assertThrows(IllegalStateException.class, () -> graph.addTreatedElementSubgraph(list, Item.class));
        assertThrows(IllegalStateException.class, () -> graph.addMapKeySubgraph(map));
        assertThrows(IllegalStateException.class, () -> graph.addTreatedMapKeySubgraph(map, Item.class));
        assertThrows(IllegalStateException.class, () -> graph.addTreatedSubgraph(Item.class));
        assertThrows(IllegalStateException.class, () -> graph.removeAttributeNodes(Attribute.PersistentAttributeType.BASIC));
    }

    /** The metamodel classes belong to all the factories of the entities. */
    @Test
    public void fieldsAreUsableWithEveryFactory() {
        inTransaction(manager -> { });
        TypedQueryReference<Item> query = Item_._nd_typed_;
        StatementReference statement = Item_._nd_rename_;
        EntityGraph<Item> graph = Item_._nd_parent;
        ResultSetMapping<Row> mapping = Item_._nd_row;
        EntityManagerFactory first = factory;
        try (EntityManagerFactory second = open("named-declarations-second")) {
            second.createEntityManager().close();
            verifyUsable(second, query, statement, graph, mapping);
            verifyUsable(first, Item_._nd_typed_, Item_._nd_rename_, Item_._nd_parent, Item_._nd_row);
        }
        verifyUsable(first, Item_._nd_typed_, Item_._nd_rename_, Item_._nd_parent, Item_._nd_row);
    }

    private static void verifyUsable(EntityManagerFactory factory, TypedQueryReference<Item> query, StatementReference statement,
            EntityGraph<Item> graph, ResultSetMapping<Row> mapping) {
        try (EntityManager manager = factory.createEntityManager()) {
            manager.getTransaction().begin();
            try {
                insert(manager);
                assertEquals(1, manager.createQuery(query).setParameter("name", "first").getSingleResult().id);
                assertEquals("first", manager.find(graph, 2).parent.name);
                assertEquals(2, manager.createNativeQuery("SELECT ID, NAME FROM JPA_ND_ITEM", mapping).getResultList().size());
                assertEquals(1, manager.createStatement(statement).setParameter("name", "x").setParameter("id", 1).execute());
            } finally {
                manager.getTransaction().rollback();
            }
        }
    }

    private void inTransaction(Consumer<EntityManager> work) {
        try (EntityManager manager = factory.createEntityManager()) {
            manager.getTransaction().begin();
            try {
                insert(manager);
                work.accept(manager);
            } finally {
                manager.getTransaction().rollback();
            }
        }
    }

    private static void insert(EntityManager manager) {
        Item first = new Item(1, "first", null);
        manager.persist(first);
        Item second = new Item(2, "second", first);
        second.size.setWidth(20);
        manager.persist(second);
        manager.flush();
        manager.clear();
    }

    private boolean isDeployed() {
        return factory.unwrap(EntityManagerFactoryDelegate.class).getSetupImpl().isDeployed();
    }

    private static Map<String, Object> properties() {
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.WEAVING, "false");
        properties.put(PersistenceUnitProperties.DDL_GENERATION, PersistenceUnitProperties.DROP_AND_CREATE);
        properties.put(PersistenceUnitProperties.CACHE_SHARED_DEFAULT, "false");
        for (String property : List.of(PersistenceUnitProperties.JDBC_DRIVER, PersistenceUnitProperties.JDBC_URL,
                PersistenceUnitProperties.JDBC_USER, PersistenceUnitProperties.JDBC_PASSWORD, PersistenceUnitProperties.TARGET_DATABASE)) {
            String value = System.getProperty(property);
            if (value != null) {
                properties.put(property, value);
            }
        }
        return properties;
    }

    private static EntityManagerFactory open(String name) {
        return configure(name).managedClass(Base.class).managedClass(Item.class).managedClass(Other.class)
                .managedClass(Size.class).createEntityManagerFactory();
    }

    private static PersistenceConfiguration configure(String name) {
        return new PersistenceConfiguration(name).provider(PersistenceProvider.class.getName())
                .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL).validationMode(ValidationMode.NONE)
                .properties(properties());
    }
}
