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
package org.eclipse.persistence.jpa.entityagent;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.persistence.CacheRetrieveMode;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.SharedCacheMode;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.ValuePartition;
import org.eclipse.persistence.annotations.ValuePartitioning;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.internal.databaseaccess.DatabaseCall;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.queries.ReadObjectQuery;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class TestMultipleIdRouting {
    @Entity
    @Table(name = "R_ROUTE_ITEMS")
    @ValuePartitioning(name = "byId", partitionColumn = @Column(name = "ID"), partitionValueType = Integer.class,
            partitions = @ValuePartition(value = "1", connectionPool = "east"))
    public static class RoutingItem {
        @Id
        public int id;
        public String label;
    }

    @Embeddable
    public static class RoutingKey implements java.io.Serializable {
        public int region;
        public String code;

        public RoutingKey() {
        }

        public RoutingKey(int region, String code) {
            this.region = region;
            this.code = code;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof RoutingKey key && region == key.region && code.equalsIgnoreCase(key.code);
        }

        @Override
        public int hashCode() {
            return Objects.hash(region, code.toLowerCase(Locale.ROOT));
        }
    }

    @Entity
    @Table(name = "R_ROUTE_COMBO")
    public static class RoutingProduct {
        @EmbeddedId
        public RoutingKey id;
        public String label;
    }

    @Entity
    @Table(name = "R_ROUTE_PAD")
    public static class RoutingFixed {
        @Id
        public String code;
    }

    @Entity
    @Table(name = "R_ROUTE_TEXT")
    public static class RoutingText {
        @Id
        public String code;
    }

    private final String name = "probe" + UUID.randomUUID();
    private final String url = "jdbc:h2:mem:" + name;
    private Connection main;
    private Connection east;
    private EntityManagerFactory factory;

    @Before
    public void before() throws Exception {
        main = DriverManager.getConnection(url, "sa", "");
        east = DriverManager.getConnection(url + "east", "sa", "");
        for (Connection connection : List.of(main, east)) {
            try (Statement sql = connection.createStatement()) {
                sql.execute("CREATE TABLE R_ROUTE_ITEMS (ID int PRIMARY KEY, LABEL varchar(20))");
                String label = connection == main ? "main" : "east";
                sql.execute("INSERT INTO R_ROUTE_ITEMS VALUES (1, '" + label + "'), (2, 'second')");
                sql.execute("CREATE TABLE R_ROUTE_COMBO (REGION int, CODE varchar_ignorecase(20), LABEL varchar(20), "
                        + "PRIMARY KEY (REGION, CODE))");
                sql.execute("INSERT INTO R_ROUTE_COMBO VALUES (1, 'abc', 'one')");
                sql.execute("CREATE TABLE R_ROUTE_PAD (CODE CHAR(3) PRIMARY KEY)");
                sql.execute("INSERT INTO R_ROUTE_PAD VALUES ('abc')");
            }
        }
    }

    @After
    public void close() throws Exception {
        try {
            if (factory != null) {
                factory.close();
            }
        } finally {
            main.close();
            east.close();
        }
    }

    @Test
    public void unmodifiedControl() {
        try (var agent = start(false).createEntityAgent()) {
            AtomicInteger calls = new AtomicInteger();
            factory.unwrap(ServerSession.class).getEventManager().addListener(new SessionEventAdapter() {
                @Override
                public void preExecuteCall(SessionEvent event) {
                    calls.incrementAndGet();
                }
            });
            var rows = agent.findMultiple(RoutingItem.class, List.of(1, 2, 99));
            assertEquals("main", rows.get(0).label);
            assertEquals("second", rows.get(1).label);
            assertNull(rows.get(2));
            assertEquals(1, calls.get());
        }
    }

    @Test
    public void unitPolicyAgent() {
        try (var agent = start(true).createEntityAgent()) {
            assertEquals("east", agent.find(RoutingItem.class, 1).label);
            assertEquals("east", agent.getMultiple(RoutingItem.class, List.of(1, 2)).get(0).label);
        }
    }

    @Test
    public void unitPolicyManager() {
        start(true);
        try (EntityManager manager = factory.createEntityManager()) {
            assertEquals("east", manager.find(RoutingItem.class, 1).label);
        }
        try (EntityManager manager = factory.createEntityManager()) {
            assertEquals("east", manager.findMultiple(RoutingItem.class, List.of(1, 2)).get(0).label);
        }
    }

    @Test
    public void descriptorTimeout() {
        checkTimeout(0, 6);
    }

    @Test
    public void disabledReadTimeoutOverridesDescriptor() {
        checkTimeout(6, 0);
    }

    private void checkTimeout(int defaultTimeout, int readTimeout) {
        start(false);
        ServerSession session = factory.unwrap(ServerSession.class);
        var descriptor = session.getDescriptor(RoutingItem.class);
        descriptor.getQueryManager().setQueryTimeout(defaultTimeout);
        descriptor.getQueryManager().setQueryTimeoutUnit(TimeUnit.SECONDS);
        ReadObjectQuery query = new ReadObjectQuery(RoutingItem.class);
        query.setSelectionCriteria(descriptor.getObjectBuilder().getPrimaryKeyExpression());
        query.setQueryTimeout(readTimeout);
        query.setQueryTimeoutUnit(TimeUnit.SECONDS);
        descriptor.getQueryManager().setReadObjectQuery(query);
        List<Integer> timeouts = new ArrayList<>();
        session.getEventManager().addListener(new SessionEventAdapter() {
            @Override
            public void postExecuteCall(SessionEvent event) {
                timeouts.add(((DatabaseCall) event.getCall()).getQueryTimeout());
            }
        });
        try (var agent = factory.createEntityAgent()) {
            agent.setCacheRetrieveMode(CacheRetrieveMode.BYPASS);
            assertNotNull(agent.find(RoutingItem.class, 1));
            assertEquals(List.of(readTimeout), timeouts);
            timeouts.clear();
            assertEquals(2, agent.findMultiple(RoutingItem.class, List.of(1, 2)).size());
            assertFalse(timeouts.isEmpty());
            for (int timeout : timeouts) {
                assertEquals(readTimeout, timeout);
            }
        }
    }

    @Test
    public void agentMaxRows() {
        try (var agent = start(false).createEntityAgent()) {
            agent.setProperty(QueryHints.JDBC_MAX_ROWS, "1");
            assertNotNull(agent.find(RoutingItem.class, 1));
            assertNotNull(agent.find(RoutingItem.class, 2));
            var rows = agent.findMultiple(RoutingItem.class, List.of(1, 2));
            assertNotNull(rows.get(0));
            assertNotNull(rows.get(1));
        }
    }

    @Test
    public void foldedCompositeManager() {
        start(false);
        try (EntityManager manager = factory.createEntityManager()) {
            assertNotNull(manager.find(RoutingProduct.class, new RoutingKey(1, "ABC")));
        }
        try (EntityManager manager = factory.createEntityManager()) {
            var values = manager.findMultiple(RoutingProduct.class,
                    List.of(new RoutingKey(1, "abc"), new RoutingKey(1, "ABC"), new RoutingKey(2, "abc")));
            assertEquals("one", values.get(0).label);
            assertNotNull(values.get(1));
            assertEquals("one", values.get(1).label);
            assertNull(values.get(2));
        }
    }

    @Test
    public void foldedCompositeAgent() {
        try (var agent = start(false).createEntityAgent()) {
            assertNotNull(agent.find(RoutingProduct.class, new RoutingKey(1, "ABC")));
            var rows = agent.getMultiple(RoutingProduct.class, List.of(new RoutingKey(1, "ABC"), new RoutingKey(1, "abc")));
            assertEquals("one", rows.get(0).label);
            assertEquals("one", rows.get(1).label);
        }
    }

    @Test
    public void paddedKey() {
        try (var agent = start(false).createEntityAgent()) {
            assertNotNull(agent.find(RoutingFixed.class, "abc "));
            var rows = agent.findMultiple(RoutingFixed.class, List.of("abc", "abc ", "zzz"));
            assertNotNull(rows.get(0));
            assertNotNull(rows.get(1));
            assertNull(rows.get(2));
        }
    }

    @Test
    public void accentInsensitive() throws Exception {
        checkText(true);
    }

    @Test
    public void caseSensitive() throws Exception {
        checkText(false);
    }

    @Test
    public void differentSpellingsOfOneTextId() throws Exception {
        String textName = "text" + UUID.randomUUID();
        String textUrl = "jdbc:h2:mem:" + textName;
        String stored = "\u304b\u306a";
        String alternate = "\u30ab\u30ca";
        try (Connection connection = DriverManager.getConnection(textUrl, "sa", "");
                Statement statement = connection.createStatement()) {
            statement.execute("SET COLLATION JAPANESE STRENGTH PRIMARY");
            statement.execute("CREATE TABLE R_ROUTE_TEXT (CODE VARCHAR(25) PRIMARY KEY)");
            statement.execute("INSERT INTO R_ROUTE_TEXT VALUES ('" + stored + "')");
            try (EntityManagerFactory factory = textFactory(textName, textUrl)) {
                try (var agent = factory.createEntityAgent()) {
                    assertEquals(stored, agent.find(RoutingText.class, alternate).code);
                    var result = agent.findMultiple(RoutingText.class, List.of(stored, alternate, "absent"));
                    assertEquals(stored, result.get(0).code);
                    assertNotNull(result.get(1));
                    assertEquals(stored, result.get(1).code);
                    assertNull(result.get(2));
                    assertEquals(stored, agent.getMultiple(RoutingText.class, List.of(alternate, stored)).get(0).code);
                }
                try (var em = factory.createEntityManager()) {
                    var result = em.findMultiple(RoutingText.class, List.of(alternate, stored, "absent"));
                    assertNotNull(result.get(0));
                    assertEquals(stored, result.get(0).code);
                    assertEquals(stored, result.get(1).code);
                    assertNull(result.get(2));
                }
                try (var em = factory.createEntityManager()) {
                    assertEquals(stored, em.getMultiple(RoutingText.class, List.of(stored, alternate)).get(1).code);
                }
            }
        }
    }

    private void checkText(boolean insensitive) throws Exception {
        String textName = "text" + UUID.randomUUID();
        String textUrl = "jdbc:h2:mem:" + textName;
        try (Connection connection = DriverManager.getConnection(textUrl, "sa", "");
                Statement statement = connection.createStatement()) {
            if (insensitive) {
                statement.execute("SET COLLATION ENGLISH STRENGTH PRIMARY");
            }
            statement.execute("CREATE TABLE R_ROUTE_TEXT (CODE VARCHAR(25) PRIMARY KEY)");
            statement.execute("INSERT INTO R_ROUTE_TEXT VALUES ('cafe')");
            String other = insensitive ? "caf\u00e9" : "CAFE";
            try (EntityManagerFactory textFactory = textFactory(textName, textUrl);
                    var agent = textFactory.createEntityAgent()) {
                assertEquals(insensitive, agent.find(RoutingText.class, other) != null);
                var result = agent.findMultiple(RoutingText.class, List.of("cafe", other, "coffee"));
                assertEquals(3, result.size());
                assertNotNull(result.get(0));
                assertEquals(insensitive, result.get(1) != null);
                assertNull(result.get(2));
            }
        }
    }

    private EntityManagerFactory start(boolean unitRouting) {
        PersistenceConfiguration configuration = base(name, url)
                .managedClass(RoutingItem.class)
                .managedClass(RoutingProduct.class)
                .managedClass(RoutingKey.class)
                .managedClass(RoutingFixed.class)
                .property(PersistenceUnitProperties.CONNECTION_POOL + "east." + PersistenceUnitProperties.CONNECTION_POOL_URL,
                        url + "east");
        if (unitRouting) {
            configuration.property(PersistenceUnitProperties.PARTITIONING, "byId");
        }
        factory = configuration.createEntityManagerFactory();
        return factory;
    }

    private static EntityManagerFactory textFactory(String textName, String textUrl) {
        return base(textName, textUrl).managedClass(RoutingText.class).createEntityManagerFactory();
    }

    private static PersistenceConfiguration base(String unitName, String jdbcUrl) {
        return new PersistenceConfiguration(unitName)
                .provider(PersistenceProvider.class.getName())
                .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                .property(PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver")
                .property(PersistenceUnitProperties.JDBC_URL, jdbcUrl)
                .property(PersistenceUnitProperties.JDBC_USER, "sa")
                .property(PersistenceUnitProperties.JDBC_PASSWORD, "")
                .property(PersistenceUnitProperties.WEAVING, "false")
                .property(PersistenceUnitProperties.LOGGING_LEVEL, "OFF")
                .sharedCacheMode(SharedCacheMode.NONE);
    }
}
