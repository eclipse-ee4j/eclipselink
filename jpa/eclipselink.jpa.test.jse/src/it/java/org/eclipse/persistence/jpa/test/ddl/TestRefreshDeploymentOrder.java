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
package org.eclipse.persistence.jpa.test.ddl;

import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Persistence;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.Table;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.internal.jpa.EntityManagerFactoryImpl;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** A metadata source belongs to the refreshing factory even if a sibling deploys first. */
public class TestRefreshDeploymentOrder {
    private static final String ACTION = PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION;

    private final String name = "refresh-deployment-order-" + UUID.randomUUID();
    private final String url = "jdbc:h2:mem:" + name;
    private final SEPersistenceUnitInfo unit = new SEPersistenceUnitInfo();
    private Connection connection;

    @Before
    public void createUnit() throws SQLException {
        connection = DriverManager.getConnection(url, "sa", "");
        unit.setPersistenceUnitName(name);
        unit.setPersistenceProviderClassName(PersistenceProvider.class.getName());
        unit.setTransactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL);
        unit.setClassLoader(Row.class.getClassLoader());
        unit.setNewTempClassLoader(Row.class.getClassLoader());
        unit.setPersistenceUnitRootUrl(Row.class.getProtectionDomain().getCodeSource().getLocation());
        unit.setManagedClassNames(List.of(Row.class.getName()));
        unit.setExcludeUnlistedClasses(true);
        Properties properties = new Properties();
        properties.putAll(Map.of(
                PersistenceUnitProperties.SESSION_NAME, name,
                PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver",
                PersistenceUnitProperties.JDBC_URL, url,
                PersistenceUnitProperties.JDBC_USER, "sa",
                PersistenceUnitProperties.JDBC_PASSWORD, "",
                PersistenceUnitProperties.WEAVING, "false"));
        unit.setProperties(properties);
    }

    @After
    public void closeConnection() throws SQLException {
        connection.close();
    }

    private EntityManagerFactoryImpl factory(Map<String, Object> overrides) {
        var properties = new HashMap<>(overrides);
        properties.put(PersistenceUnitProperties.DEPLOY_ON_STARTUP, "false");
        properties.put(PersistenceUnitProperties.ECLIPSELINK_SE_PUINFO, unit);
        return (EntityManagerFactoryImpl) Persistence.createEntityManagerFactory(name, properties);
    }

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void ownerFirstThenReplaceSource() throws Exception {
        checkDeploymentOrder(false, false);
    }

    @Test
    public void siblingFirstThenReplaceSource() throws Exception {
        checkDeploymentOrder(true, false);
    }

    @Test
    public void ownerFirstThenRefreshAgain() throws Exception {
        checkDeploymentOrder(false, true);
    }

    @Test
    public void siblingFirstThenRefreshAgain() throws Exception {
        checkDeploymentOrder(true, true);
    }

    private static Map<String, Object> source(Map<String, Object> overrides) {
        return Map.of(PersistenceUnitProperties.METADATA_SOURCE, new org.eclipse.persistence.jpa.metadata.MetadataSourceAdapter() {
            @Override
            public Map<String, Object> getPropertyOverrides(Map<String, Object> properties, ClassLoader loader,
                    org.eclipse.persistence.logging.SessionLog log) {
                return overrides;
            }
        });
    }

    private void checkDeploymentOrder(boolean siblingFirst, boolean repeatRefresh) throws Exception {
        // A file URL allows the same script to be executed on multiple deployments.
        var script = folder.newFile("drop.sql").toPath();
        Files.writeString(script, "DELETE FROM REFRESH_ORDER_ROW WHERE ID = 99\n");
        try (var a = factory(Map.of(ACTION, "drop-and-create"));
             var b = factory(Map.of());
             var sql = connection.createStatement()) {
            a.createEntityManager().close();
            b.createEntityManager().close();
            a.refreshMetadata(source(Map.of(PersistenceUnitProperties.SCHEMA_GENERATION_DROP_SCRIPT_SOURCE,
                    script.toUri().toString())));
            useBoth(a, b, siblingFirst);
            // Autocommit on the independent connection. The script should delete only 99.
            assertEquals(2, sql.executeUpdate("INSERT INTO REFRESH_ORDER_ROW VALUES (1), (99)"));
            if (repeatRefresh) {
                a.refreshMetadata(null);
                useBoth(a, b, siblingFirst);
            } else {
                a.refreshMetadata(source(Map.of()));
                a.createEntityManager().close();
            }
            try (var rows = sql.executeQuery("SELECT ID FROM REFRESH_ORDER_ROW ORDER BY ID")) {
                assertTrue("The committed row with ID 1 was lost", rows.next());
                assertEquals(1, rows.getInt(1));
                assertFalse("The drop script should remove ID 99", rows.next());
            }
        }
    }

    private static void useBoth(EntityManagerFactoryImpl a, EntityManagerFactoryImpl b, boolean siblingFirst) {
        (siblingFirst ? b : a).createEntityManager().close();
        (siblingFirst ? a : b).createEntityManager().close();
    }

    @Entity(name = "RefreshDeploymentOrderProbe")
    @Table(name = "REFRESH_ORDER_ROW")
    public static class Row {
        @Id
        public int id;
    }
}
