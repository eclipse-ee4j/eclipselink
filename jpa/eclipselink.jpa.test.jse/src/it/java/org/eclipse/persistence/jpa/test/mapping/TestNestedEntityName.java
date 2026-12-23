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
package org.eclipse.persistence.jpa.test.mapping;

import java.util.List;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceConfiguration;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.mapping.model.NestedNameModels;
import org.eclipse.persistence.jpa.test.mapping.model.NestedNameModels.NestedNameLine;
import org.eclipse.persistence.jpa.test.mapping.model.NestedNameModels.NestedNameOrder;
import org.eclipse.persistence.jpa.test.mapping.model.NestedNameModels.NestedNameSubLine;
import org.eclipse.persistence.mappings.DirectCollectionMapping;
import org.eclipse.persistence.mappings.ManyToManyMapping;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** The default name of a nested entity is its unqualified class name, without the enclosing classes. */
@RunWith(EmfRunner.class)
public class TestNestedEntityName {

    @Emf(name = "nestedEntityName", createTables = DDLGen.DROP_CREATE,
            classes = {NestedNameOrder.class, NestedNameLine.class, NestedNameSubLine.class,
                    NestedNameModels.Level.NestedNameDeep.class, NestedNameModels.Nested$NameDollar.class},
            mappingFiles = "META-INF/nested-entity-name-orm.xml")
    private EntityManagerFactory emf;

    @Test
    public void testEntityAndTableNames() {
        assertNames(NestedNameOrder.class, "NestedNameOrder", "NESTEDNAMEORDER");
        assertNames(NestedNameLine.class, "NestedNameLine", "NESTEDNAMELINE");
        assertNames(NestedNameModels.Level.NestedNameDeep.class, "NestedNameDeep", "NESTEDNAMEDEEP");
        assertNames(NestedNameModels.XmlNamed.class, "XmlNamed", "XMLNAMED");
    }

    @Test
    public void testDollarInSimpleName() {
        assertNames(NestedNameModels.Nested$NameDollar.class, "Nested$NameDollar", "NESTED_NAME_DOLLAR");
    }

    @Test
    public void testDerivedNames() {
        ClassDescriptor order = descriptor(NestedNameOrder.class);
        DirectCollectionMapping tags = (DirectCollectionMapping) order.getMappingForAttributeName("tags");
        assertEquals("NESTEDNAMEORDER_TAGS", tags.getReferenceTable().getName().toUpperCase());
        assertEquals("NESTEDNAMEORDER_ID", tags.getReferenceKeyFields().get(0).getName().toUpperCase());
        ManyToManyMapping lines = (ManyToManyMapping) order.getMappingForAttributeName("lines");
        assertEquals("NESTEDNAMEORDER_NESTEDNAMELINE", lines.getRelationTable().getName().toUpperCase());
        assertEquals("NestedNameSubLine", descriptor(NestedNameSubLine.class).getInheritancePolicy()
                .getClassIndicatorMapping().get(NestedNameSubLine.class));
    }

    @Test
    public void testPersistAndQuery() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            NestedNameSubLine line = new NestedNameSubLine();
            line.id = 1;
            NestedNameOrder order = new NestedNameOrder();
            order.id = 1;
            order.tags.add("new");
            order.lines.add(line);
            em.persist(line);
            em.persist(order);
            em.flush();
            em.clear();

            NestedNameOrder found = em.createQuery("SELECT o FROM NestedNameOrder o", NestedNameOrder.class).getSingleResult();
            assertEquals(List.of("new"), List.copyOf(found.tags));
            assertEquals(NestedNameSubLine.class, found.lines.get(0).getClass());
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    /** Two nested entities with the same simple name need an explicit name. */
    @Test
    public void testSameSimpleName() {
        PersistenceConfiguration configuration = new PersistenceConfiguration("nestedEntitySameName")
                .provider(PersistenceProvider.class.getName())
                .mappingFile("META-INF/nested-entity-same-name-orm.xml");
        RuntimeException exception = assertThrows(RuntimeException.class, () -> {
            try (EntityManagerFactory factory = configuration.createEntityManagerFactory()) {
                factory.unwrap(JpaEntityManagerFactory.class).getServerSession();
            }
        });
        Throwable cause = exception;
        while (cause != null && !(cause instanceof ValidationException)) {
            cause = cause.getCause();
        }
        assertTrue(String.valueOf(exception), cause != null
                && ((ValidationException) cause).getErrorCode() == ValidationException.NON_UNIQUE_ENTITY_NAME);
    }

    private void assertNames(Class<?> entity, String name, String table) {
        assertEquals(name, emf.getMetamodel().entity(entity).getName());
        assertEquals(table, descriptor(entity).getTableName().toUpperCase());
    }

    private ClassDescriptor descriptor(Class<?> entity) {
        return emf.unwrap(JpaEntityManagerFactory.class).getServerSession().getDescriptor(entity);
    }
}
