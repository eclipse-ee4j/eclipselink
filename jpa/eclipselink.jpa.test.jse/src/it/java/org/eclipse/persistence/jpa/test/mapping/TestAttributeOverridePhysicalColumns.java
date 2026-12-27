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

// Contributors:
//     12/19/2026: Doug Clarke
//       - #3184: an attribute override of an element collection does not apply to the columns of its collection table
//         (with Claude Code (Anthropic) AI assistance)
package org.eclipse.persistence.jpa.test.mapping;

import java.util.List;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.jpa.JpaHelper;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.mapping.model.OverrideDelimitedMixedEntity;
import org.eclipse.persistence.jpa.test.mapping.model.OverrideMixedEmbeddable;
import org.eclipse.persistence.jpa.test.mapping.model.OverrideMixedEntity;
import org.eclipse.persistence.jpa.test.mapping.model.OverridePhysicalEmbeddable;
import org.eclipse.persistence.jpa.test.mapping.model.OverridePhysicalEntity;
import org.eclipse.persistence.jpa.test.mapping.model.OverrideQuotedEmbeddable;
import org.eclipse.persistence.jpa.test.mapping.model.OverrideQuotedEntity;
import org.eclipse.persistence.mappings.AggregateCollectionMapping;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * An attribute override of an element collection applies to that attribute only: not to a join, order or map key column
 * of the collection table with the same name, and not to an attribute whose column name only differs in the delimiters.
 */
@RunWith(EmfRunner.class)
public class TestAttributeOverridePhysicalColumns {

    @Emf(name = "override-physical", createTables = DDLGen.DROP_CREATE,
            classes = { OverridePhysicalEntity.class, OverridePhysicalEmbeddable.class })
    private EntityManagerFactory physicalEmf;

    @Emf(name = "override-mixed", createTables = DDLGen.NONE,
            classes = { OverrideMixedEntity.class, OverrideMixedEmbeddable.class })
    private EntityManagerFactory mixedEmf;

    @Emf(name = "override-delimited-mixed", createTables = DDLGen.NONE,
            classes = { OverrideDelimitedMixedEntity.class, OverrideMixedEmbeddable.class })
    private EntityManagerFactory delimitedMixedEmf;

    @Emf(name = "override-quoted", createTables = DDLGen.NONE,
            classes = { OverrideQuotedEntity.class, OverrideQuotedEmbeddable.class })
    private EntityManagerFactory quotedEmf;

    @Test
    public void testJoinColumn() {
        OverridePhysicalEntity entity = new OverridePhysicalEntity(1);
        entity.getJoined().add(new OverridePhysicalEmbeddable(42));
        OverridePhysicalEntity read = writeAndRead(entity, 1, "ITEM_VALUE", "CT_OVERRIDE_JOIN");
        Assert.assertEquals(1, read.getJoined().size());
        Assert.assertEquals(42, read.getJoined().get(0).getValue());
    }

    @Test
    public void testOrderColumn() {
        OverridePhysicalEntity entity = new OverridePhysicalEntity(2);
        entity.getOrdered().add(new OverridePhysicalEmbeddable(42));
        entity.getOrdered().add(new OverridePhysicalEmbeddable(7));
        OverridePhysicalEntity read = writeAndRead(entity, 2, "ITEM_VALUE", "CT_OVERRIDE_ORDER");
        Assert.assertEquals(List.of(42, 7), read.getOrdered().stream().map(OverridePhysicalEmbeddable::getValue).toList());
    }

    @Test
    public void testMapKeyColumn() {
        OverridePhysicalEntity entity = new OverridePhysicalEntity(3);
        entity.getKeyed().put(5, new OverridePhysicalEmbeddable(42));
        OverridePhysicalEntity read = writeAndRead(entity, 3, "ITEM_VALUE", "CT_OVERRIDE_KEY");
        Assert.assertEquals(42, read.getKeyed().get(5).getValue());
    }

    /** Not every database can hold two columns whose names only differ in case, so this only checks the mappings. */
    @Test
    public void testPlainColumnOverridden() {
        assertColumns(mixedEmf, OverrideMixedEntity.class, "plain", "partValue", "PLAIN_OVERRIDE");
    }

    /** The result does not depend on the order in which the attributes are processed. */
    @Test
    public void testPlainColumnOverriddenInOppositeOrder() {
        assertColumn(quotedEmf, OverrideQuotedEntity.class, "parts", "quoted", "partValue", true);
        assertColumn(quotedEmf, OverrideQuotedEntity.class, "parts", "unquoted", "OTHER_OVERRIDE", false);
    }

    @Test
    public void testDelimitedColumnOverridden() {
        assertColumns(delimitedMixedEmf, OverrideDelimitedMixedEntity.class, "delimited", "DELIM_OVERRIDE", "partValue");
    }

    @Test
    public void testBothColumnsOverridden() {
        assertColumns(delimitedMixedEmf, OverrideDelimitedMixedEntity.class, "both", "DELIM_OVERRIDE", "PLAIN_OVERRIDE");
    }

    private OverridePhysicalEntity writeAndRead(OverridePhysicalEntity entity, int id, String column, String table) {
        EntityManager em = physicalEmf.createEntityManager();
        try {
            em.getTransaction().begin();
            em.persist(entity);
            em.getTransaction().commit();
            physicalEmf.getCache().evictAll();
            em.clear();
            Object value = em.createNativeQuery("SELECT MAX(" + column + ") FROM " + table).getSingleResult();
            Assert.assertEquals(42, ((Number) value).intValue());
            OverridePhysicalEntity read = em.find(OverridePhysicalEntity.class, id);
            read.getJoined().size();
            read.getOrdered().size();
            read.getKeyed().size();
            return read;
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    private static void assertColumns(EntityManagerFactory emf, Class<?> entity, String collection, String delimitedColumn,
            String plainColumn) {
        assertColumn(emf, entity, collection, "delimited", delimitedColumn, "partValue".equals(delimitedColumn));
        assertColumn(emf, entity, collection, "plain", plainColumn, false);
    }

    private static void assertColumn(EntityManagerFactory emf, Class<?> entity, String collection, String attribute,
            String column, boolean delimited) {
        AggregateCollectionMapping mapping = (AggregateCollectionMapping) JpaHelper.getServerSession(emf)
                .getDescriptor(entity).getMappingForAttributeName(collection);
        DatabaseField field = mapping.getReferenceDescriptor().getMappingForAttributeName(attribute).getField();
        Assert.assertEquals(column, field.getName());
        Assert.assertEquals(delimited, field.shouldUseDelimiters());
    }
}
