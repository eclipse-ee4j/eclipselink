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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.jpa.JpaEntityManager;
import org.eclipse.persistence.jpa.tenant.model.TenantAsset;
import org.eclipse.persistence.jpa.tenant.model.TenantCard;
import org.eclipse.persistence.jpa.tenant.model.TenantFolder;
import org.eclipse.persistence.jpa.tenant.model.TenantOffice;
import org.eclipse.persistence.jpa.tenant.model.TenantPage;
import org.eclipse.persistence.jpa.tenant.model.TenantPhoto;
import org.eclipse.persistence.jpa.tenant.model.TenantTeam;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.platform.database.DatabasePlatform;
import org.eclipse.persistence.sessions.DatabaseSession;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.eclipse.persistence.jpa.tenant.TenantTables.open;
import static org.eclipse.persistence.jpa.tenant.TenantTables.select;
import static org.junit.Assert.assertEquals;
import static org.junit.Assume.assumeTrue;

/**
 * Each entity manager initializes its own copies of the descriptors of table per tenant entities.
 * Doing so must not change the copies of another tenant.
 */
@RunWith(EmfRunner.class)
public class TestTablePerTenant {
    private static final String[] FOLDER = {"FOLDER", "TAG", "LABEL"};
    private static final String[] PAGE = {"PAGE", "PAGE_TEXT"};
    private static final String[] CARD = {"CARD"};
    private static final String[] ASSET = {"ASSET", "OWNER", "LENS"};
    private static final String[] TEAM = {"TEAM", "PARTNER", "RIVAL"};
    private static final String[] OFFICE = {"OFFICE", "PHONE", "BRANCH"};

    @Emf(name = "table-per-tenant-folder", createTables = DDLGen.NONE, classes = TenantFolder.class,
            properties = @Property(name = "jakarta.persistence.validation.mode", value = "NONE"))
    private EntityManagerFactory folders;

    @Emf(name = "table-per-tenant-page", createTables = DDLGen.NONE, classes = TenantPage.class,
            properties = @Property(name = "jakarta.persistence.validation.mode", value = "NONE"))
    private EntityManagerFactory pages;

    @Emf(name = "table-per-tenant-card", createTables = DDLGen.NONE, classes = TenantCard.class,
            properties = @Property(name = "jakarta.persistence.validation.mode", value = "NONE"))
    private EntityManagerFactory cards;

    @Emf(name = "table-per-tenant-asset", createTables = DDLGen.NONE, classes = {TenantAsset.class, TenantPhoto.class},
            properties = @Property(name = "jakarta.persistence.validation.mode", value = "NONE"))
    private EntityManagerFactory assets;

    @Emf(name = "table-per-tenant-team", createTables = DDLGen.NONE, classes = TenantTeam.class,
            properties = @Property(name = "jakarta.persistence.validation.mode", value = "NONE"))
    private EntityManagerFactory teams;

    @Emf(name = "table-per-tenant-office", createTables = DDLGen.NONE, classes = TenantOffice.class,
            properties = @Property(name = "jakarta.persistence.validation.mode", value = "NONE"))
    private EntityManagerFactory offices;

    @Before
    public void setUp() {
        TenantTables.create(folders, FOLDER);
        TenantTables.create(pages, PAGE);
        TenantTables.create(cards, CARD);
        TenantTables.create(assets, ASSET);
        TenantTables.create(teams, TEAM);
    }

    @After
    public void tearDown() {
        TenantTables.drop(folders, FOLDER);
        TenantTables.drop(pages, PAGE);
        TenantTables.drop(cards, CARD);
        TenantTables.drop(assets, ASSET);
        TenantTables.drop(teams, TEAM);
    }

    @Test
    public void elementCollection() {
        try (EntityManager first = open(folders, "A"); EntityManager second = open(folders, "B")) {
            persist(first, new TenantFolder(1, null));
            persist(second, new TenantFolder(2, null));
            assertEquals(List.of(1), ids(select(folders, "SELECT TenantFolder_ID FROM JPA_TPT_TAG_A")));
            assertEquals(List.of(2), ids(select(folders, "SELECT TenantFolder_ID FROM JPA_TPT_TAG_B")));
        }
    }

    @Test
    public void batchReading() {
        for (String type : List.of("JOIN", "EXISTS", "IN")) {
            tearDown();
            setUp();
            try (EntityManager first = open(folders, "A"); EntityManager second = open(folders, "B")) {
                persist(first, new TenantFolder(1, null), new TenantFolder(2, null));
                persist(second, new TenantFolder(3, null), new TenantFolder(4, null));
                assertEquals(type, List.of("tag 1", "tag 2"), tagsInBatch(first, type));
                assertEquals(type, List.of("tag 3", "tag 4"), tagsInBatch(second, type));
            }
        }
    }

    /** The foreign keys are read as another type than the id. */
    @Test
    public void batchReadingOfJoinTables() {
        try (EntityManager first = open(teams, "A"); EntityManager second = open(teams, "B")) {
            persist(first, new TenantTeam(1, "first"), new TenantTeam(2, "first"));
            persist(second, new TenantTeam(1, "second"), new TenantTeam(2, "second"));
            for (String type : List.of("JOIN", "EXISTS", "IN")) {
                assertTeams(first, type, "first");
                assertTeams(second, type, "second");
            }
        }
    }

    @Test
    public void schemas() {
        DatabasePlatform platform = offices.unwrap(DatabaseSession.class).getPlatform();
        assumeTrue("Creates schemas", platform.isDerby() || platform.isH2() || platform.isPostgreSQL());
        TenantTables.createSchemas(offices, OFFICE);
        try (EntityManager first = open(offices, "JPA_TPT_A"); EntityManager second = open(offices, "JPA_TPT_B")) {
            persist(first, new TenantOffice(1, "first"));
            persist(second, new TenantOffice(1, "second"));
            for (EntityManager manager : List.of(first, second)) {
                manager.clear();
                String name = manager == first ? "first" : "second";
                TenantOffice office = manager.find(TenantOffice.class, 1);
                assertEquals(List.of(name), new ArrayList<>(office.getPhones()));
                assertEquals(List.of(name), office.getBranches().stream().map(TenantOffice::getName).toList());
            }
        } finally {
            TenantTables.dropSchemas(offices, OFFICE);
        }
    }

    /** The queries are cached in the descriptors. */
    @Test
    public void expressionQueries() {
        try (EntityManager first = open(assets, "A"); EntityManager second = open(assets, "B")) {
            persist(first, new TenantAsset(1, "first"));
            persist(second, new TenantAsset(1, "second"));
            assertEquals(List.of("first"), namesByExpression(first));
            assertEquals(List.of("second"), namesByExpression(second));
        }
    }

    /** Also a composite id, a cache index and a transformation. */
    @Test
    public void versionAndSecondaryTable() {
        try (EntityManager first = open(pages, "A"); EntityManager second = open(pages, "B")) {
            persist(first, new TenantPage(1, 1));
            persist(second, new TenantPage(1, 2));
            assertEquals(1, first.createQuery("SELECT p.version FROM TenantPage p").getSingleResult());
        }
        for (int number = 1; number <= 2; number++) {
            String tenant = TenantTables.TENANTS.get(number - 1);
            assertEquals(List.of("text " + number), select(pages, "SELECT T.CONTENT FROM JPA_TPT_PAGE_" + tenant
                    + " P JOIN JPA_TPT_PAGE_TEXT_" + tenant + " T ON T.BOOK = P.BOOK AND T.PAGE_NO = P.PAGE_NO"
                    + " WHERE P.TITLE = 'title " + number + "' AND P.CODE = 'code " + number + "'"));
        }
    }

    @Test
    public void lockingWithSelectedColumns() {
        try (EntityManager first = open(cards, "A"); EntityManager second = open(cards, "B")) {
            for (EntityManager manager : List.of(first, second)) {
                TenantCard card = new TenantCard(1, "old");
                persist(manager, card);
                manager.getTransaction().begin();
                card.setName(manager == first ? "first" : "second");
                manager.getTransaction().commit();
            }
        }
        assertEquals(List.of("first"), select(cards, "SELECT NAME FROM JPA_TPT_CARD_A"));
        assertEquals(List.of("second"), select(cards, "SELECT NAME FROM JPA_TPT_CARD_B"));
    }

    @Test
    public void inheritance() {
        try (EntityManager first = open(assets, "A"); EntityManager second = open(assets, "B")) {
            assertPhoto(first, 1, "first");
            assertPhoto(second, 1, "second");
            assertPhoto(first, 2, "third");
        }
    }

    /** Issue 2406 */
    @Test
    public void entityManagersInParallel() throws Exception {
        int threads = 8;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> results = new ArrayList<>();
            for (int thread = 0; thread < threads; thread++) {
                String tenant = TenantTables.TENANTS.get(thread % 2);
                int id = thread * 100;
                results.add(executor.submit(() -> {
                    start.await();
                    for (int count = 0; count < 25; count++) {
                        try (EntityManager manager = open(assets, tenant)) {
                            assertPhoto(manager, id + count, tenant + id);
                        }
                        try (EntityManager manager = open(folders, tenant)) {
                            persist(manager, new TenantFolder(id + count, null));
                        }
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> result : results) {
                result.get(60, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }
        for (String tenant : TenantTables.TENANTS) {
            assertEquals(100, select(folders, "SELECT F.ID FROM JPA_TPT_FOLDER_" + tenant + " F JOIN JPA_TPT_TAG_"
                    + tenant + " T ON T.TenantFolder_ID = F.ID").size());
        }
    }

    private static void assertPhoto(EntityManager manager, int id, String name) {
        persist(manager, new TenantPhoto(id, name));
        manager.clear();
        TenantPhoto photo = (TenantPhoto) manager.find(TenantAsset.class, id);
        assertEquals(name, photo.getName());
        assertEquals(List.of(name), new ArrayList<>(photo.getOwners()));
        assertEquals(List.of(name), new ArrayList<>(photo.getLenses()));
    }

    private static List<String> tagsInBatch(EntityManager manager, String type) {
        manager.clear();
        return manager.createQuery("SELECT f FROM TenantFolder f ORDER BY f.id", TenantFolder.class)
                .setHint(QueryHints.BATCH, "f.tags").setHint(QueryHints.BATCH_TYPE, type)
                .getResultStream().flatMap(folder -> folder.getTags().stream()).toList();
    }

    private static void assertTeams(EntityManager manager, String type, String name) {
        manager.clear();
        List<TenantTeam> found = manager.createQuery("SELECT t FROM TenantTeam t ORDER BY t.id", TenantTeam.class)
                .setHint(QueryHints.BATCH, "t.partners").setHint(QueryHints.BATCH, "t.rivals")
                .setHint(QueryHints.BATCH_TYPE, type).getResultList();
        assertEquals(2, found.size());
        for (TenantTeam team : found) {
            assertEquals(type, List.of(name), team.getPartners().stream().map(TenantTeam::getName).toList());
            assertEquals(type, List.of(name), new ArrayList<>(team.getRivals().keySet()));
            assertEquals(type, List.of(name), team.getRivals().values().stream().map(TenantTeam::getName).toList());
        }
    }

    /** Some databases return another number type for a foreign key. */
    private static List<Integer> ids(List<?> numbers) {
        return numbers.stream().map(number -> ((Number) number).intValue()).toList();
    }

    private static List<String> namesByExpression(EntityManager manager) {
        manager.clear();
        List<?> found = manager.unwrap(JpaEntityManager.class).getActiveSession()
                .readAllObjects(TenantAsset.class, new ExpressionBuilder().get("id").equal(1));
        return found.stream().map(asset -> ((TenantAsset) asset).getName()).toList();
    }

    private static void persist(EntityManager manager, Object... entities) {
        manager.getTransaction().begin();
        Stream.of(entities).forEach(manager::persist);
        manager.getTransaction().commit();
    }
}
