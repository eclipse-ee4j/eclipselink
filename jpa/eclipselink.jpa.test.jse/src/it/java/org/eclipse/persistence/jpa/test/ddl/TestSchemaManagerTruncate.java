/*
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
// Generated with the assistance of Claude Code (Anthropic)
package org.eclipse.persistence.jpa.test.ddl;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import org.eclipse.persistence.jpa.test.ddl.model.PopulateRecord;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.PUPropertiesProvider;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.eclipse.persistence.config.PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION;
import static org.eclipse.persistence.config.PersistenceUnitProperties.SCHEMA_GENERATION_DROP_AND_CREATE_ACTION;
import static org.eclipse.persistence.config.PersistenceUnitProperties.SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE;

/**
 * {@link jakarta.persistence.SchemaManager#truncate()}: "After truncating the tables, the persistence
 * provider must import data using any SQL load script specified by jakarta.persistence.sql-load-script-source."
 * (eclipse-ee4j/eclipselink#2816)
 */
@RunWith(EmfRunner.class)
public class TestSchemaManagerTruncate implements PUPropertiesProvider {
    private static final String RESOURCE = "META-INF/schema-populate.sql";
    private static final long SENTINEL_ID = 702000L;
    private static final long SCRIPT_ID = 701001L;
    private static Path scriptFile;

    @Emf(name = "TruncateResource", classes = {PopulateRecord.class})
    private EntityManagerFactory resource;

    @Emf(name = "TruncateUrl", classes = {PopulateRecord.class})
    private EntityManagerFactory url;

    @Emf(name = "TruncateNoSource", classes = {PopulateRecord.class})
    private EntityManagerFactory noSource;

    // Jakarta schema generation instead of eclipselink.ddl-generation, so that startup imports
    // (and closes) the Reader before the test calls truncate().
    @Emf(name = "TruncateReader", classes = {PopulateRecord.class}, createTables = DDLGen.NONE)
    private EntityManagerFactory reader;

    @Override
    public Map<String, Object> getAdditionalPersistenceProperties(String puName) {
        Map<String, Object> properties = new HashMap<>();
        properties.put("eclipselink.cache.shared.default", "false");
        switch (puName) {
            case "TruncateResource" -> properties.put(SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE, RESOURCE);
            case "TruncateUrl" -> properties.put(SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE, scriptUrl());
            case "TruncateReader" -> {
                properties.put(SCHEMA_GENERATION_DATABASE_ACTION, SCHEMA_GENERATION_DROP_AND_CREATE_ACTION);
                properties.put(SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE, new StringReader(scriptText()));
            }
            default -> { }
        }
        return properties;
    }

    @Before
    public void prepareRows() {
        for (EntityManagerFactory factory : new EntityManagerFactory[] {resource, url, noSource, reader}) {
            Assert.assertNotNull("The factory must be injected", factory);
            Assert.assertTrue("The factory must be open", factory.isOpen());
        }
        removeRows();
        try (EntityManager em = resource.createEntityManager()) {
            try {
                em.getTransaction().begin();
                em.persist(new PopulateRecord(SENTINEL_ID, "sentinel"));
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
        assertRows(resource, 1);
        assertValue(resource, SENTINEL_ID, "sentinel");
    }

    @After
    public void cleanRows() {
        removeRows();
    }

    @AfterClass
    public static void deleteScriptFile() throws IOException {
        if (scriptFile != null) {
            Files.deleteIfExists(scriptFile);
            scriptFile = null;
        }
    }

    @Test
    public void resourceTruncateReimportsLoadScript() {
        resource.getSchemaManager().truncate();
        assertOnlyScriptRow(resource);
    }

    @Test
    public void fileUrlTruncateReimportsLoadScript() {
        url.getSchemaManager().truncate();
        assertOnlyScriptRow(url);
    }

    @Test
    public void noSourceTruncateLeavesTablesEmpty() {
        noSource.getSchemaManager().truncate();
        assertRows(noSource, 0);
    }

    @Test
    public void repeatedTruncateReimportsEachTime() {
        resource.getSchemaManager().truncate();
        assertOnlyScriptRow(resource);
        // A second truncate empties the reloaded row again before re-importing, so no duplicate key.
        resource.getSchemaManager().truncate();
        assertOnlyScriptRow(resource);
    }

    @Test
    public void readerTruncateReimportsLoadScriptAfterStartupImport() {
        reader.getSchemaManager().truncate();
        assertOnlyScriptRow(reader);
    }

    @Test
    public void readerRepeatedTruncateReimportsEachTime() {
        reader.getSchemaManager().truncate();
        assertOnlyScriptRow(reader);
        reader.getSchemaManager().truncate();
        assertOnlyScriptRow(reader);
    }

    private static String scriptText() {
        try (InputStream input = TestSchemaManagerTruncate.class.getClassLoader().getResourceAsStream(RESOURCE)) {
            Assert.assertNotNull("Packaged populate script must exist", input);
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot prepare truncate Reader fixture", failure);
        }
    }

    private static synchronized String scriptUrl() {
        if (scriptFile == null) {
            try (InputStream input = TestSchemaManagerTruncate.class.getClassLoader().getResourceAsStream(RESOURCE)) {
                Assert.assertNotNull("Packaged populate script must exist", input);
                scriptFile = Files.createTempFile("schema-truncate-jse-", ".sql");
                Files.write(scriptFile, input.readAllBytes());
            } catch (IOException failure) {
                throw new IllegalStateException("Cannot prepare truncate URL fixture", failure);
            }
        }
        return scriptFile.toUri().toString();
    }

    private void removeRows() {
        try (EntityManager em = resource.createEntityManager()) {
            try {
                em.getTransaction().begin();
                em.createQuery("DELETE FROM PopulateRecord").executeUpdate();
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    private static void assertOnlyScriptRow(EntityManagerFactory factory) {
        assertRows(factory, 1);
        assertValue(factory, SCRIPT_ID, "from-script");
        try (EntityManager em = factory.createEntityManager()) {
            Assert.assertNull("Truncate must remove the sentinel row", em.find(PopulateRecord.class, SENTINEL_ID));
        }
    }

    private static void assertRows(EntityManagerFactory factory, long expected) {
        try (EntityManager em = factory.createEntityManager()) {
            Assert.assertEquals(Long.valueOf(expected),
                    em.createQuery("SELECT COUNT(r) FROM PopulateRecord r", Long.class).getSingleResult());
        }
    }

    private static void assertValue(EntityManagerFactory factory, long id, String expected) {
        try (EntityManager em = factory.createEntityManager()) {
            Assert.assertEquals(expected, em.createQuery(
                    "SELECT r.value FROM PopulateRecord r WHERE r.id = :id", String.class)
                    .setParameter("id", id).getSingleResult());
        }
    }
}
