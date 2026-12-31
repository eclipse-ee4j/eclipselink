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

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.OrderColumn;

import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * removeAll of a list must remove all equal elements, also from the database and the shared cache.
 */
@RunWith(EmfRunner.class)
public class TestListRemoveAll {

    @Entity(name = "RemoveAllOwner")
    public static class Owner {
        @Id
        private int id;

        @ElementCollection
        private List<String> tags = new ArrayList<>();

        @ElementCollection
        @OrderColumn(name = "POS")
        private List<String> orderedTags = new ArrayList<>();
    }

    @Emf(name = "listRemoveAllEMF", createTables = DDLGen.DROP_CREATE, classes = { Owner.class })
    private EntityManagerFactory emf;

    @Test
    public void testRemoveAll() {
        check(1, owner -> owner.tags, true);
    }

    @Test
    public void testRemoveAllOfUnreadList() {
        check(2, owner -> owner.tags, false);
    }

    @Test
    public void testRemoveAllWithOrderColumn() {
        check(3, owner -> owner.orderedTags, true);
    }

    @Test
    public void testRemoveAllOfUnreadListWithOrderColumn() {
        check(4, owner -> owner.orderedTags, false);
    }

    private void check(int id, Function<Owner, List<String>> attribute, boolean read) {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            Owner owner = new Owner();
            owner.id = id;
            attribute.apply(owner).addAll(List.of("a", "b", "a", "c", "a"));
            em.persist(owner);
            em.getTransaction().commit();
        }
        emf.getCache().evictAll();

        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            List<String> list = attribute.apply(em.find(Owner.class, id));
            if (read) {
                assertEquals(5, list.size());
            }
            assertTrue(list.removeAll(List.of("a", "x")));
            assertEquals(List.of("b", "c"), sorted(list));
            em.getTransaction().commit();
        }
        assertEquals("shared cache", List.of("b", "c"), read(id, attribute));
        emf.getCache().evictAll();
        assertEquals("database", List.of("b", "c"), read(id, attribute));
    }

    private List<String> read(int id, Function<Owner, List<String>> attribute) {
        try (EntityManager em = emf.createEntityManager()) {
            return sorted(attribute.apply(em.find(Owner.class, id)));
        }
    }

    private static List<String> sorted(List<String> list) {
        return list.stream().sorted().toList();
    }
}
