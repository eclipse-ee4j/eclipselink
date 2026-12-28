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
package org.eclipse.persistence.jpa.test.basic;

import java.util.HashMap;
import java.util.Map;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.query.model.SimpleQueryEntity;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * A find translates the old names of the properties it is given. Without properties there is nothing to translate.
 */
@RunWith(EmfRunner.class)
public class TestFindOldProperties {

    private static final String OLD_RETRIEVE_MODE = "jakarta.persistence.cacheRetrieveMode";

    @Emf(createTables = DDLGen.DROP_CREATE, classes = {SimpleQueryEntity.class})
    private EntityManagerFactory emf;

    @Before
    public void createEntity() {
        emf.runInTransaction(em -> {
            if (em.find(SimpleQueryEntity.class, 1L) == null) {
                em.persist(new SimpleQueryEntity(1L, 1, "one"));
            }
        });
    }

    /** An old name set as a system property made a find without properties fail with a NullPointerException. */
    @Test
    public void findWithoutPropertiesIgnoresSystemProperty() {
        String previous = System.getProperty(OLD_RETRIEVE_MODE);
        System.setProperty(OLD_RETRIEVE_MODE, "USE");
        try (EntityManager em = emf.createEntityManager()) {
            Assert.assertNotNull(em.find(SimpleQueryEntity.class, 1L));
        } finally {
            if (previous == null) {
                System.clearProperty(OLD_RETRIEVE_MODE);
            } else {
                System.setProperty(OLD_RETRIEVE_MODE, previous);
            }
        }
    }

    @Test
    public void findTranslatesOldNameInProperties() {
        Map<String, Object> properties = new HashMap<>();
        properties.put(OLD_RETRIEVE_MODE, "BYPASS");
        try (EntityManager em = emf.createEntityManager()) {
            Assert.assertNotNull(em.find(SimpleQueryEntity.class, 1L, properties));
        }
        Assert.assertEquals("BYPASS", properties.get(QueryHints.CACHE_RETRIEVE_MODE));
    }
}
