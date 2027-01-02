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

package org.eclipse.persistence.jpa.test.cache;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.jpa.test.cache.model.IsolatedDepartment;
import org.eclipse.persistence.jpa.test.cache.model.ProtectedRelatedItem;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.PUPropertiesProvider;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Fresh EntityManager reads after a bulk department change. Robert's
 * PR-3561-cache-checks {@code TestBulkKeyChange}.
 */
@RunWith(EmfRunner.class)
public class TestBulkKeyChange implements PUPropertiesProvider {

    @Emf(name = "bulk-key-change", createTables = DDLGen.DROP_CREATE,
            classes = {ProtectedRelatedItem.class, IsolatedDepartment.class})
    private EntityManagerFactory factory;

    @Override
    public Map<String, Object> getAdditionalPersistenceProperties(String puName) {
        if (!"bulk-key-change".equals(puName)) {
            return null;
        }
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.DESCRIPTOR_CUSTOMIZER_ + ProtectedRelatedItem.class.getName(),
                ProtectedRelatedItemDeptFkCustomizer.class.getName());
        return properties;
    }

    @Before
    public void seed() {
        factory.runInTransaction(em -> {
            em.createQuery("DELETE FROM ProtectedRelatedItem").executeUpdate();
            em.createQuery("DELETE FROM IsolatedDepartment").executeUpdate();
            for (long id = 1; id <= 3; id++) {
                IsolatedDepartment department = new IsolatedDepartment();
                department.setId(10 + id);
                em.persist(department);
                if (id == 3) {
                    break;
                }
                ProtectedRelatedItem item = new ProtectedRelatedItem();
                item.setId(id);
                item.setLabel("before");
                item.setDepartment(department);
                em.persist(item);
            }
        });
        factory.getCache().evictAll();
        Assert.assertEquals("before", read(1));
        Assert.assertEquals("before", read(2));
    }

    private String read(long id) {
        try (EntityManager em = factory.createEntityManager()) {
            return em.find(ProtectedRelatedItem.class, id).getLabel();
        }
    }

    private void verify() {
        String cached = read(1);
        String other = read(2);
        factory.getCache().evictAll();
        Assert.assertEquals("database", "after", read(1));
        Assert.assertEquals("other row", "before", read(2));
        Assert.assertEquals("cached other row", "before", other);
        Assert.assertEquals("fresh EM before eviction", "after", cached);
    }

    private void change(String predicate, boolean move, boolean refresh) {
        change(predicate, move, refresh, false);
    }

    private void change(String predicate, boolean move, boolean refresh, boolean findOnly) {
        if (refresh) {
            factory.runInTransaction(em -> Assert.assertEquals(1, em.createQuery(
                    "UPDATE ProtectedRelatedItem r SET r.department = :d WHERE r.id = 1")
                    .setParameter("d", em.find(IsolatedDepartment.class, 13L))
                    .executeUpdate()));
            factory.runInTransaction(em -> {
                ProtectedRelatedItem item = em.find(ProtectedRelatedItem.class, 1L);
                if (!findOnly) {
                    em.refresh(item);
                    Assert.assertEquals(13L, item.getDepartment().getId());
                }
            });
        }
        factory.runInTransaction(em -> {
            ProtectedRelatedItem item = move ? em.find(ProtectedRelatedItem.class, 1L) : null;
            long departmentId = refresh ? 13L : 11L;
            Object value = predicate.contains(" IN ")
                    ? List.of(em.find(IsolatedDepartment.class, departmentId))
                    : departmentId;
            Assert.assertEquals("affected", 1, em.createQuery(
                    "UPDATE ProtectedRelatedItem r SET r.label = 'after' WHERE " + predicate)
                    .setParameter("v", value)
                    .executeUpdate());
            if (move) {
                item.setDepartment(em.find(IsolatedDepartment.class, 13L));
            }
        });
        verify();
    }

    @Test
    public void byId() {
        change("r.department.id = :v", false, false);
    }

    @Test
    public void byIn() {
        change("r.department IN :v", false, false);
    }

    @Test
    public void byAlias() {
        change("r.deptFk = :v", false, false);
    }

    @Test
    public void moveId() {
        change("r.department.id = :v", true, false);
    }

    @Test
    public void moveIn() {
        change("r.department IN :v", true, false);
    }

    @Test
    public void moveAlias() {
        change("r.deptFk = :v", true, false);
    }

    @Test
    public void refreshId() {
        change("r.department.id = :v", false, true);
    }

    @Test
    public void refreshIn() {
        change("r.department IN :v", false, true);
    }

    @Test
    public void refreshAlias() {
        change("r.deptFk = :v", false, true);
    }

    @Test
    public void refilledId() {
        change("r.department.id = :v", false, true, true);
    }

    @Test
    public void refilledIn() {
        change("r.department IN :v", false, true, true);
    }

    @Test
    public void refilledAlias() {
        change("r.deptFk = :v", false, true, true);
    }
}
