/*
 * Copyright (c) 2027 Contributors to the Eclipse Foundation. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.jpa.test.query;

import java.util.List;

import jakarta.persistence.EntityManagerFactory;

import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

/**
 * A named native query in a mapping file can declare how to read its result, as the annotation can.
 */
@RunWith(EmfRunner.class)
public class TestNamedNativeQueryResultsInMappingFile {

    @Emf(name = "NamedNativeQueryResults", createTables = DDLGen.DROP_CREATE, mappingFiles = "META-INF/named-native-query-results.xml",
            classes = Item.class, properties = @Property(name = "eclipselink.orm.validate.schema", value = "true"))
    private EntityManagerFactory emf;

    @Emf(name = "EclipseLinkNamedNativeQueryResults", createTables = DDLGen.DROP_CREATE,
            mappingFiles = "META-INF/eclipselink-named-native-query-results.xml",
            classes = Item.class, properties = @Property(name = "eclipselink.orm.validate.schema", value = "true"))
    private EntityManagerFactory eclipseLinkEmf;

    @Before
    public void createItem() {
        for (EntityManagerFactory factory : List.of(emf, eclipseLinkEmf)) {
            factory.runInTransaction(em -> {
                if (em.find(Item.class, 1) == null) {
                    Item item = new Item();
                    item.id = 1;
                    item.name = "a";
                    em.persist(item);
                }
            });
        }
    }

    @Test
    public void entityResult() {
        for (EntityManagerFactory factory : List.of(emf, eclipseLinkEmf)) {
            factory.runInTransaction(em -> {
                Object item = em.createNamedQuery("Item.entity").getSingleResult();
                assertSame(em.find(Item.class, 1), item);
                assertEquals("a", ((Item) item).name);
            });
        }
    }

    @Test
    public void constructorResult() {
        for (EntityManagerFactory factory : List.of(emf, eclipseLinkEmf)) {
            assertEquals(new Summary("a", 1), factory.callInTransaction(em -> em.createNamedQuery("Item.constructor").getSingleResult()));
        }
    }

    @Test
    public void columnResult() {
        for (EntityManagerFactory factory : List.of(emf, eclipseLinkEmf)) {
            assertEquals("a", factory.callInTransaction(em -> em.createNamedQuery("Item.column").getSingleResult()));
        }
    }

    @Test
    public void severalResults() {
        for (EntityManagerFactory factory : List.of(emf, eclipseLinkEmf)) {
            factory.runInTransaction(em -> assertArrayEquals(new Object[] { em.find(Item.class, 1), new Summary("a", 1), "a" },
                    (Object[]) em.createNamedQuery("Item.all").getSingleResult()));
        }
    }

    public static class Item {
        private int id;
        private String name;
    }

    public record Summary(String name, int id) {
    }
}
