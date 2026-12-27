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
package org.eclipse.persistence.jpa.tenant;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import jakarta.persistence.PersistenceUnitUtil;

import org.eclipse.persistence.internal.jpa.EntityManagerFactoryImpl;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.JpaEntityManager;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.tenant.model.TenantAsset;
import org.eclipse.persistence.jpa.tenant.model.TenantFolder;
import org.eclipse.persistence.jpa.tenant.model.TenantPage;
import org.eclipse.persistence.jpa.tenant.model.TenantPhoto;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.jpa.test.mapping.model.ChildMultitenant;
import org.eclipse.persistence.jpa.test.mapping.model.ParentMultitenant;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The descriptors of table per tenant entities are initialized for each entity manager. The utilities
 * of the factory have to work with such entities too, without knowing their tenant.
 */
@RunWith(EmfRunner.class)
public class TestTenantPersistenceUnitUtil {
    private static final String[] FOLDER = {"FOLDER", "TAG", "LABEL"};
    private static final String[] PAGE = {"PAGE", "PAGE_TEXT"};
    private static final String[] ASSET = {"ASSET", "OWNER", "LENS"};
    private static final List<String> LAZY = List.of("notes", "tags", "parent", "children");

    @Emf(name = "tenant-persistence-unit-util", createTables = DDLGen.NONE,
            classes = TenantFolder.class,
            properties = {@Property(name = "jakarta.persistence.validation.mode", value = "NONE"),
                    @Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory emf;

    @Emf(name = "tenant-persistence-unit-util-version", createTables = DDLGen.NONE, classes = TenantPage.class,
            properties = @Property(name = "jakarta.persistence.validation.mode", value = "NONE"))
    private EntityManagerFactory versionEmf;

    @Emf(name = "tenant-persistence-unit-util-inheritance", createTables = DDLGen.NONE,
            classes = {TenantAsset.class, TenantPhoto.class},
            properties = @Property(name = "jakarta.persistence.validation.mode", value = "NONE"))
    private EntityManagerFactory inheritanceEmf;

    @Emf(name = "tenant-persistence-unit-util-schema", createTables = DDLGen.NONE,
            classes = {ParentMultitenant.class, ChildMultitenant.class},
            properties = @Property(name = "jakarta.persistence.validation.mode", value = "NONE"))
    private EntityManagerFactory schemaEmf;

    @Before
    public void setUp() {
        TenantTables.create(emf, FOLDER);
        TenantTables.create(versionEmf, PAGE);
        TenantTables.create(inheritanceEmf, ASSET);
    }

    @After
    public void tearDown() {
        TenantTables.drop(emf, FOLDER);
        TenantTables.drop(versionEmf, PAGE);
        TenantTables.drop(inheritanceEmf, ASSET);
    }

    /** No entity manager of a tenant was created yet. */
    @Test
    public void newEntities() {
        PersistenceUnitUtil util = emf.getPersistenceUnitUtil();
        TenantFolder folder = new TenantFolder(1, null);
        TenantFolder child = new TenantFolder(2, folder);
        for (String attribute : LAZY) {
            assertLoaded(child, attribute, true);
        }
        assertLoaded(child, true);
        util.load(child, "tags");
        util.load(child);
        assertEquals(1, util.getIdentifier(folder));
        assertEquals(2, util.getIdentifier(child));
        assertEquals(TenantFolder.class, util.getClass(child));
        assertTrue(util.isInstance(child, TenantFolder.class));
    }

    @Test
    public void compositeIdAndVersion() {
        // Connects the unit without an entity manager.
        versionEmf.getMetamodel();
        PersistenceUnitUtil util = versionEmf.getPersistenceUnitUtil();
        TenantPage page = new TenantPage(3, 4);
        assertEquals(new TenantPage.PageId(3, 4), util.getIdentifier(page));
        assertEquals((Integer) 0, util.getVersion(page));
        assertVersionOfTenant("A");
    }

    /** The first tenant has initialized its descriptors before the factory needs its own. */
    @Test
    public void versionAfterTheFirstTenant() {
        assertVersionOfTenant("A");
        assertVersionOfTenant("B");
    }

    /** The descriptors of the factory are initialized before the ones of the tenant. */
    @Test
    public void inheritanceBeforeTheFirstTenant() {
        inheritanceEmf.getMetamodel();
        assertTrue(inheritanceEmf.getPersistenceUnitUtil().isLoaded(new TenantPhoto(1, "new"), "lenses"));
        try (EntityManager manager = TenantTables.open(inheritanceEmf, "A")) {
            assertPhoto(manager, 1);
        }
    }

    @Test
    public void inheritanceWithAnOpenEntityManager() {
        try (EntityManager manager = TenantTables.open(inheritanceEmf, "A")) {
            assertPhoto(manager, 1);
            assertPhoto(manager, 2);
        }
    }

    @Test
    public void schemaPerTenant() {
        schemaEmf.getMetamodel();
        PersistenceUnitUtil util = schemaEmf.getPersistenceUnitUtil();
        ChildMultitenant child = new ChildMultitenant();
        child.setId(5L);
        child.setParent(new ParentMultitenant());
        assertTrue(util.isLoaded(child, "parent"));
        assertTrue(util.isLoaded(child.getParent(), "children"));
        assertEquals(5L, util.getIdentifier(child));
    }

    @Test
    public void entitiesOfTwoTenants() {
        TenantTables.TENANTS.forEach(this::persist);
        PersistenceUnitUtil util = emf.getPersistenceUnitUtil();
        try (EntityManager first = TenantTables.open(emf, "A");
             EntityManager second = TenantTables.open(emf, "B")) {
            for (EntityManager manager : List.of(first, second)) {
                TenantFolder child = manager.find(TenantFolder.class, 2);
                assertLoaded(child, true);
                assertLoaded(child, "name", true);
                assertLoaded(child, "labels", true);
                assertEquals(2, util.getIdentifier(child));
                for (String attribute : LAZY) {
                    assertLoaded(child, attribute, false);
                }
                for (String attribute : LAZY) {
                    util.load(child, attribute);
                    assertLoaded(child, attribute, true);
                }
            }
        }
    }

    /** The descriptors of an open entity manager must not change when the factory needs its own. */
    @Test
    public void openEntityManagerKeepsItsTables() {
        try (EntityManager manager = TenantTables.open(emf, "A")) {
            assertTrue(emf.getPersistenceUnitUtil().isLoaded(new TenantFolder(1, null), "tags"));
            manager.getTransaction().begin();
            manager.persist(new TenantFolder(1, null));
            manager.getTransaction().commit();
            assertEquals(List.of("tag 1"), TenantTables.select(emf, "SELECT TAGS FROM JPA_TPT_TAG_A"));
        }
    }

    @Test
    public void metamodelAttributes() {
        persist("A");
        PersistenceUnitUtil util = emf.getPersistenceUnitUtil();
        try (EntityManager manager = TenantTables.open(emf, "A")) {
            TenantFolder folder = manager.find(TenantFolder.class, 1);
            var tags = emf.getMetamodel().entity(TenantFolder.class).getAttribute("tags");
            assertFalse(util.isLoaded(folder, tags));
            util.load(folder, tags);
            assertTrue(util.isLoaded(folder, tags));
        }
    }

    @Test
    public void references() {
        persist("A");
        PersistenceUnitUtil util = emf.getPersistenceUnitUtil();
        try (EntityManager manager = TenantTables.open(emf, "A")) {
            TenantFolder folder = manager.getReference(TenantFolder.class, 1);
            assertEquals(1, util.getIdentifier(folder));
            util.load(folder);
            assertLoaded(folder, true);
            assertLoaded(folder, "tags", false);
        }
    }

    /** The session of an entity manager without a tenant has no initialized descriptors either. */
    @Test
    public void entityManagerWithoutTenant() {
        try (EntityManager manager = emf.createEntityManager()) {
            AbstractSession session = (AbstractSession) manager.unwrap(JpaEntityManager.class).getUnitOfWork();
            assertTrue(EntityManagerFactoryImpl.isLoaded(new TenantFolder(1, null), "tags", session));
        }
    }

    /** The utilities must not look like another client of the session. */
    @Test
    public void noClientSessionIsAcquired() {
        AtomicInteger acquired = new AtomicInteger();
        ServerSession server = emf.unwrap(JpaEntityManagerFactory.class).getServerSession();
        SessionEventAdapter listener = new SessionEventAdapter() {
            @Override
            public void postAcquireClientSession(SessionEvent event) {
                acquired.incrementAndGet();
            }
        };
        server.getEventManager().addListener(listener);
        try {
            assertTrue(emf.getPersistenceUnitUtil().isLoaded(new TenantFolder(1, null), "tags"));
            assertEquals(0, acquired.get());
        } finally {
            server.getEventManager().removeListener(listener);
        }
    }

    private void assertVersionOfTenant(String tenant) {
        try (EntityManager manager = TenantTables.open(versionEmf, tenant)) {
            TenantPage page = new TenantPage(3, 4);
            manager.getTransaction().begin();
            manager.persist(page);
            manager.getTransaction().commit();
            assertEquals((Integer) 1, versionEmf.getPersistenceUnitUtil().getVersion(page));
        }
    }

    private void assertPhoto(EntityManager manager, int id) {
        manager.getTransaction().begin();
        manager.persist(new TenantPhoto(id, "photo"));
        manager.getTransaction().commit();
        manager.clear();
        TenantPhoto photo = (TenantPhoto) manager.find(TenantAsset.class, id);
        PersistenceUnitUtil util = inheritanceEmf.getPersistenceUnitUtil();
        for (String attribute : List.of("owners", "lenses")) {
            assertFalse(attribute, util.isLoaded(photo, attribute));
            util.load(photo, attribute);
            assertTrue(attribute, util.isLoaded(photo, attribute));
        }
        assertEquals(List.of("photo"), new ArrayList<>(photo.getOwners()));
        assertEquals(List.of("photo"), new ArrayList<>(photo.getLenses()));
    }

    private void assertLoaded(Object entity, boolean expected) {
        assertEquals(expected, emf.getPersistenceUnitUtil().isLoaded(entity));
        assertEquals(expected, Persistence.getPersistenceUtil().isLoaded(entity));
    }

    private void assertLoaded(Object entity, String attribute, boolean expected) {
        assertEquals(attribute, expected, emf.getPersistenceUnitUtil().isLoaded(entity, attribute));
        assertEquals(attribute, expected, Persistence.getPersistenceUtil().isLoaded(entity, attribute));
    }

    private void persist(String tenant) {
        try (EntityManager manager = TenantTables.open(emf, tenant)) {
            manager.getTransaction().begin();
            TenantFolder folder = new TenantFolder(1, null);
            manager.persist(folder);
            manager.persist(new TenantFolder(2, folder));
            manager.getTransaction().commit();
        }
    }
}
