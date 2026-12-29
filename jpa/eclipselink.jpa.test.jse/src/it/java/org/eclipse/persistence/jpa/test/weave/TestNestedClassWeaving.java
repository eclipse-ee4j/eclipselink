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

package org.eclipse.persistence.jpa.test.weave;

import java.util.function.Consumer;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.jpa.test.weave.model.NestedAccessEntity;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Changes made by classes nested in a woven entity are written, and they can read lazy attributes.
 */
@RunWith(EmfRunner.class)
public class TestNestedClassWeaving {

    @Emf(createTables = DDLGen.DROP_CREATE, classes = { NestedAccessEntity.class },
            properties = { @Property(name = "eclipselink.cache.shared.default", value = "false") })
    private EntityManagerFactory emf;

    @Before
    public void createEntities() {
        inTransaction(em -> {
            em.createQuery("UPDATE NestedAccessEntity e SET e.parent = NULL").executeUpdate();
            em.createQuery("DELETE FROM NestedAccessEntity").executeUpdate();
            NestedAccessEntity parent = new NestedAccessEntity.Builder(1, "parent").build();
            em.persist(parent);
            em.persist(new NestedAccessEntity.Builder(2, "child").parent(parent).build());
        });
    }

    @Test
    public void testStaticNestedClass() {
        assertRenamed(entity -> new NestedAccessEntity.Editor(entity).name("changed"));
    }

    @Test
    public void testAnonymousClass() {
        assertRenamed(entity -> entity.renameLater("changed").run());
    }

    @Test
    public void testRecord() {
        assertRenamed(entity -> new NestedAccessEntity.Rename(entity, "changed").apply());
    }

    @Test
    public void testLazyReference() {
        inTransaction(em -> {
            NestedAccessEntity parent = new NestedAccessEntity.Editor(em.find(NestedAccessEntity.class, 2L)).parent();
            Assert.assertNotNull(parent);
            Assert.assertEquals("parent", parent.getName());
        });
    }

    @Test
    public void testLazyBasic() {
        inTransaction(em -> Assert.assertEquals("note of child",
                new NestedAccessEntity.Editor(em.find(NestedAccessEntity.class, 2L)).note()));
    }

    private void assertRenamed(Consumer<NestedAccessEntity> change) {
        inTransaction(em -> change.accept(em.find(NestedAccessEntity.class, 2L)));
        inTransaction(em -> Assert.assertEquals("changed", em.find(NestedAccessEntity.class, 2L).getName()));
    }

    private void inTransaction(Consumer<EntityManager> work) {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            work.accept(em);
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }
}
