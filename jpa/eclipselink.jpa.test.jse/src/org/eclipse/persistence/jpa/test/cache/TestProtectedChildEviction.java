/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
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
//     10/10/2022 - Hans Pikkemaat
//       - 1728: Original reproducer, https://github.com/thehpi/eclipselink-cache-evict-bug
//     12/01/2026 - Jonathan S. Fisher
//       - 1728: Evicted child is not refreshed when read through a protected parent
package org.eclipse.persistence.jpa.test.cache;

import javax.persistence.EntityManager;
import javax.persistence.EntityManagerFactory;

import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;

@RunWith(EmfRunner.class)
public class TestProtectedChildEviction {
    @Emf(name = "protected-child-eviction", createTables = DDLGen.DROP_CREATE,
            classes = {EvictionParent.class, EvictionChild.class, IsolatedChild.class},
            properties = @Property(name = "javax.persistence.sharedCache.mode", value = "DISABLE_SELECTIVE"))
    private EntityManagerFactory emf;

    @Test
    public void testEvictedChildThroughCachedParent() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            EvictionParent parent = new EvictionParent();
            parent.id = 1;
            EvictionChild child = new EvictionChild();
            child.id = 2;
            child.label = "original";
            child.parent = parent;
            parent.children.add(child);
            em.persist(parent);
            em.persist(child);
            em.getTransaction().commit();

            em.getTransaction().begin();
            assertEquals(1, em.createNativeQuery(
                    "UPDATE EVICTIONCHILD SET LABEL = 'updated' WHERE ID = 2").executeUpdate());
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }

        assertEquals("original", readChildThroughParent());
        emf.getCache().evict(EvictionChild.class, 2);
        assertEquals("updated", readChildThroughParent());
    }

    private String readChildThroughParent() {
        EntityManager em = emf.createEntityManager();
        try {
            return em.find(EvictionParent.class, 1).children.get(0).label;
        } finally {
            em.close();
        }
    }
}
