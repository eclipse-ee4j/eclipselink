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
package org.eclipse.persistence.jpa.entityagent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.sql.DataSource;

import jakarta.persistence.CacheStoreMode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityExistsException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Persistence;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.Multitenant;
import org.eclipse.persistence.annotations.MultitenantType;
import org.eclipse.persistence.annotations.Partitioned;
import org.eclipse.persistence.annotations.PinnedPartitioning;
import org.eclipse.persistence.annotations.RoundRobinPartitioning;
import org.eclipse.persistence.annotations.TenantTableDiscriminator;
import org.eclipse.persistence.config.EntityManagerProperties;
import org.eclipse.persistence.config.ExclusiveConnectionMode;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.sessions.broker.SessionBroker;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.server.ConnectionPolicy;
import org.eclipse.persistence.sessions.server.ConnectionPool;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Connection properties passed to {@link EntityManagerFactory#createEntityAgent(Map)} have the same effect as
 * those passed to {@link EntityManagerFactory#createEntityManager(Map)}. The two databases use different ids,
 * because they share the cache of the persistence unit.
 */
public class TestEntityAgentConnectionProperties {
    private static final String DEFAULT_POOL = PersistenceUnitProperties.CONNECTION_POOL + "default.";

    private final String unitName = "agent-connection-" + UUID.randomUUID();
    private final String otherName = "agent-connection-other-" + UUID.randomUUID();
    private Connection unitDatabase;
    private Connection otherDatabase;
    private EntityManagerFactory emf;

    @Before
    public void createUnit() throws Exception {
        unitDatabase = createDatabase(unitName, 1);
        otherDatabase = createDatabase(otherName, 2);
        emf = createFactory(unitName, Shelf.class, Book.class);
    }

    private EntityManagerFactory createFactory(String name, Class<?>... entities) {
        return createFactory(name, Map.of(), entities);
    }

    private EntityManagerFactory createFactory(String name, Map<String, ?> properties, Class<?>... entities) {
        PersistenceConfiguration configuration = new PersistenceConfiguration(name)
                .provider(PersistenceProvider.class.getName())
                .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                .property(PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver")
                .property(PersistenceUnitProperties.JDBC_URL, url(unitName))
                .property(PersistenceUnitProperties.JDBC_USER, "sa")
                .property(PersistenceUnitProperties.JDBC_PASSWORD, "")
                .property(DEFAULT_POOL + PersistenceUnitProperties.CONNECTION_POOL_INITIAL, "1")
                .property(DEFAULT_POOL + PersistenceUnitProperties.CONNECTION_POOL_MIN, "1")
                .property(DEFAULT_POOL + PersistenceUnitProperties.CONNECTION_POOL_MAX, "1")
                .property(PersistenceUnitProperties.WEAVING, "false")
                .property(PersistenceUnitProperties.LOGGING_LEVEL, "OFF");
        for (Class<?> entity : entities) {
            configuration.managedClass(entity);
        }
        properties.forEach(configuration::property);
        return configuration.createEntityManagerFactory();
    }

    /** Both members use the database of the persistence unit, each with a pool of one connection. */
    private EntityManagerFactory createCompositeFactory(Path jar, String first, String second) throws Exception {
        SEPersistenceUnitInfo info = TestEntityAgentCompositeUnit.compositeUnit(jar, PersistenceUnitTransactionType.RESOURCE_LOCAL);
        Map<String, Object> member = Map.of(PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver",
                PersistenceUnitProperties.JDBC_URL, url(unitName),
                PersistenceUnitProperties.JDBC_USER, "sa",
                PersistenceUnitProperties.JDBC_PASSWORD, "",
                DEFAULT_POOL + PersistenceUnitProperties.CONNECTION_POOL_INITIAL, "1",
                DEFAULT_POOL + PersistenceUnitProperties.CONNECTION_POOL_MIN, "1",
                DEFAULT_POOL + PersistenceUnitProperties.CONNECTION_POOL_MAX, "1");
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.ECLIPSELINK_SE_PUINFO, info);
        properties.put(PersistenceUnitProperties.COMPOSITE_UNIT, "true");
        properties.put(PersistenceUnitProperties.WEAVING, "false");
        properties.put(PersistenceUnitProperties.LOGGING_LEVEL, "OFF");
        properties.put(PersistenceUnitProperties.COMPOSITE_UNIT_PROPERTIES, Map.of(first, member, second, member));
        return Persistence.createEntityManagerFactory(info.getPersistenceUnitName(), properties);
    }

    @After
    public void closeUnit() throws Exception {
        try {
            if (emf != null) {
                emf.close();
            }
        } finally {
            unitDatabase.close();
            otherDatabase.close();
        }
    }

    private static Connection createDatabase(String name, int id) throws SQLException {
        Connection database = DriverManager.getConnection(url(name), "sa", "");
        try (var statement = database.createStatement()) {
            statement.execute("create table EA_CP_SHELF (ID integer primary key, NAME varchar(255))");
            statement.execute("create table EA_CP_BOOK (ID integer primary key, SHELF_ID integer)");
            statement.execute("create table EA_CP_NOTE (ID integer primary key, TENANT_ID varchar(31))");
            statement.execute("insert into EA_CP_SHELF values (" + id + ", 'shelf')");
            statement.execute("insert into EA_CP_BOOK values (" + id + ", " + id + ")");
            statement.execute("create user READER password 'secret'");
            statement.execute("grant all on EA_CP_SHELF to READER");
        }
        return database;
    }

    private static String url(String name) {
        return "jdbc:h2:mem:" + name + ";LOCK_TIMEOUT=200";
    }

    private static List<Integer> ids(Connection database, String table) throws SQLException {
        try (var statement = database.createStatement(); var rows = statement.executeQuery("select ID from " + table + " order by ID")) {
            List<Integer> ids = new ArrayList<>();
            while (rows.next()) {
                ids.add(rows.getInt(1));
            }
            return ids;
        }
    }

    private Map<String, Object> otherUrl(String mode) {
        return Map.of(EntityManagerProperties.JDBC_URL, url(otherName), EntityManagerProperties.EXCLUSIVE_CONNECTION_MODE, mode);
    }

    private static String currentUser(EntityAgent agent) {
        agent.getTransaction().begin();
        try {
            return String.valueOf(agent.createNativeQuery("select current_user()", String.class).getSingleResult());
        } finally {
            agent.getTransaction().rollback();
        }
    }

    private void assertConnectionsReleased() {
        assertAllConnectionsAvailable(emf.unwrap(ServerSession.class));
    }

    private static void assertAllConnectionsAvailable(ServerSession server) {
        assertEquals(0, server.getNumberOfNonPooledConnectionsUsed());
        for (ConnectionPool pool : server.getConnectionPools().values()) {
            assertEquals(pool.getName(), pool.getTotalNumberOfConnections(), pool.getConnectionsAvailable().size());
        }
    }

    /** In this mode the agent uses the other database for everything, also outside a transaction. */
    @Test(timeout = 20000)
    public void otherUrlWithExclusiveConnection() throws Exception {
        try (EntityAgent agent = emf.createEntityAgent(otherUrl(ExclusiveConnectionMode.Always))) {
            assertNull(agent.find(Shelf.class, 1));
            Shelf shelf = agent.find(Shelf.class, 2);
            assertEquals(2, ((Book) agent.fetch(shelf.books).get(0)).id);
            assertEquals(List.of(2), agent.createQuery("select s.id from AgentShelf s", Integer.class).getResultList());
            agent.insert(new Shelf(3, "immediate"));
            agent.getTransaction().begin();
            agent.insert(new Shelf(4, "committed"));
            agent.getTransaction().commit();
            agent.getTransaction().begin();
            agent.insert(new Shelf(5, "rolled back"));
            agent.getTransaction().rollback();
            assertThrows(EntityExistsException.class, () -> agent.insert(new Shelf(2, "duplicate")));
            assertEquals(4, agent.find(Shelf.class, 4).id);
        }
        assertEquals(List.of(2, 3, 4), ids(otherDatabase, "EA_CP_SHELF"));
        assertEquals(List.of(1), ids(unitDatabase, "EA_CP_SHELF"));
        assertConnectionsReleased();
        try (EntityAgent agent = emf.createEntityAgent()) {
            assertEquals(1, agent.find(Shelf.class, 1).id);
        }
    }

    /** In the default mode only a transaction uses the other database, as with an entity manager. */
    @Test(timeout = 20000)
    public void otherUrlWithTransactionalConnection() throws Exception {
        Map<String, Object> properties = Map.of(EntityManagerProperties.JDBC_URL, url(otherName));
        String query = "select s.id from AgentShelf s";
        try (EntityAgent agent = emf.createEntityAgent(properties); EntityManager em = emf.createEntityManager(properties)) {
            assertEquals(em.createQuery(query, Integer.class).getResultList(),
                    agent.createQuery(query, Integer.class).getResultList());
            agent.insert(new Shelf(3, "immediate"));
            agent.getTransaction().begin();
            assertEquals(List.of(2, 3), agent.createQuery(query, Integer.class).getResultList());
            agent.getTransaction().commit();
            agent.<Connection>runWithConnection(connection -> assertEquals(List.of(2, 3), ids(connection, "EA_CP_SHELF")));
        }
        assertEquals(List.of(1), ids(unitDatabase, "EA_CP_SHELF"));
        assertConnectionsReleased();
    }

    @Test(timeout = 20000)
    public void otherUser() {
        try (EntityAgent agent = emf.createEntityAgent(Map.of(EntityManagerProperties.JDBC_USER, "READER",
                EntityManagerProperties.JDBC_PASSWORD, "secret")); EntityAgent plain = emf.createEntityAgent()) {
            assertEquals("READER", currentUser(agent));
            assertEquals("SA", currentUser(plain));
        }
        assertConnectionsReleased();
    }

    @Test(timeout = 20000)
    public void olderPropertyNames() {
        try (EntityAgent agent = emf.createEntityAgent(Map.of("eclipselink.jdbc.user", "READER",
                "eclipselink.jdbc.password", "secret"))) {
            assertEquals("READER", currentUser(agent));
            assertEquals("READER", agent.getProperties().get(EntityManagerProperties.JDBC_USER));
        }
    }

    @Test(timeout = 20000)
    public void otherDataSource() throws Exception {
        Class<?> type = Class.forName("org.h2.jdbcx.JdbcDataSource");
        DataSource dataSource = (DataSource) type.getConstructor().newInstance();
        type.getMethod("setURL", String.class).invoke(dataSource, url(otherName));
        try (EntityAgent agent = emf.createEntityAgent(Map.of(EntityManagerProperties.NON_JTA_DATASOURCE, dataSource,
                EntityManagerProperties.EXCLUSIVE_CONNECTION_MODE, ExclusiveConnectionMode.Always))) {
            assertNotNull(agent.find(Shelf.class, 2));
            agent.insert(new Shelf(3, "data source"));
        }
        assertEquals(List.of(2, 3), ids(otherDatabase, "EA_CP_SHELF"));
        assertConnectionsReleased();
    }

    /** The user is the same as in the persistence unit, but has another password. */
    @Test(timeout = 20000)
    public void otherDataSourceWithPassword() throws Exception {
        try (var statement = otherDatabase.createStatement()) {
            statement.execute("alter user SA set password 'other'");
        }
        Class<?> type = Class.forName("org.h2.jdbcx.JdbcDataSource");
        DataSource dataSource = (DataSource) type.getConstructor().newInstance();
        type.getMethod("setURL", String.class).invoke(dataSource, url(otherName));
        try (EntityAgent agent = emf.createEntityAgent(Map.of(EntityManagerProperties.NON_JTA_DATASOURCE, dataSource,
                EntityManagerProperties.JDBC_USER, "sa", EntityManagerProperties.JDBC_PASSWORD, "other",
                EntityManagerProperties.EXCLUSIVE_CONNECTION_MODE, ExclusiveConnectionMode.Always))) {
            assertNotNull(agent.find(Shelf.class, 2));
        }
        assertConnectionsReleased();
    }

    @Test
    public void connectionPolicy() {
        ConnectionPolicy policy = (ConnectionPolicy) emf.unwrap(ServerSession.class).getDefaultConnectionPolicy().clone();
        try (EntityAgent agent = emf.createEntityAgent(Map.of(EntityManagerProperties.CONNECTION_POLICY, policy))) {
            assertSame(policy, agent.unwrap(ClientSession.class).getConnectionPolicy());
            assertSame(policy, agent.getProperties().get(EntityManagerProperties.CONNECTION_POLICY));
        }
    }

    /** The only connection of the pool is held until the agent is closed. */
    @Test(timeout = 20000)
    public void exclusiveConnectionIsReleasedOnClose() throws Exception {
        EntityAgent agent = emf.createEntityAgent(Map.of(EntityManagerProperties.EXCLUSIVE_CONNECTION_MODE,
                ExclusiveConnectionMode.Always, EntityManagerProperties.EXCLUSIVE_CONNECTION_IS_LAZY, "false"));
        ServerSession server = emf.unwrap(ServerSession.class);
        assertEquals(1, server.getDefaultConnectionPool().getMaxNumberOfConnections());
        try {
            assertEquals(0, server.getDefaultConnectionPool().getConnectionsAvailable().size());
            agent.insert(new Shelf(3, "exclusive"));
            assertEquals(0, server.getDefaultConnectionPool().getConnectionsAvailable().size());
        } finally {
            agent.close();
        }
        assertConnectionsReleased();
        assertEquals(List.of(1, 3), ids(unitDatabase, "EA_CP_SHELF"));
    }

    /** The agent holds the only connection of the pool, so the refresh must not need another one. */
    @Test(timeout = 20000)
    public void refreshWithExclusiveConnection() throws Exception {
        assertEquals("shelf", unitShelfName(1));
        try (EntityAgent agent = emf.createEntityAgent(Map.of(EntityManagerProperties.EXCLUSIVE_CONNECTION_MODE,
                ExclusiveConnectionMode.Always))) {
            rename(unitDatabase, 1, "first");
            assertEquals("first", agent.get(Shelf.class, 1, CacheStoreMode.REFRESH).name);
            assertEquals("first", cachedShelf(emf, 1).name);
            rename(unitDatabase, 1, "second");
            agent.getTransaction().begin();
            assertEquals("second", agent.get(Shelf.class, 1, CacheStoreMode.REFRESH).name);
            agent.getTransaction().commit();
            assertEquals("second", cachedShelf(emf, 1).name);
        }
        assertConnectionsReleased();
    }

    /** An agent with a connection that is not lazy keeps it after the transaction, also in the default mode. */
    @Test(timeout = 20000)
    public void refreshWithEagerConnection() throws Exception {
        assertEquals("shelf", unitShelfName(1));
        try (EntityAgent agent = emf.createEntityAgent(Map.of(EntityManagerProperties.EXCLUSIVE_CONNECTION_IS_LAZY, "false"))) {
            rename(unitDatabase, 1, "first");
            agent.getTransaction().begin();
            assertEquals("first", agent.get(Shelf.class, 1, CacheStoreMode.REFRESH).name);
            agent.getTransaction().commit();
            assertEquals("first", cachedShelf(emf, 1).name);
        }
        assertConnectionsReleased();
    }

    /** The persistence unit itself sets the properties, and the agent gets none. */
    @Test(timeout = 20000)
    public void refreshWithConnectionPropertiesOfUnit() throws Exception {
        List<Map<String, String>> units = List.of(
                Map.of(PersistenceUnitProperties.EXCLUSIVE_CONNECTION_MODE, ExclusiveConnectionMode.Always),
                Map.of(PersistenceUnitProperties.EXCLUSIVE_CONNECTION_IS_LAZY, "false"),
                Map.of(PersistenceUnitProperties.EXCLUSIVE_CONNECTION_MODE, ExclusiveConnectionMode.Always,
                        PersistenceUnitProperties.EXCLUSIVE_CONNECTION_IS_LAZY, "false"));
        int number = 0;
        for (Map<String, String> properties : units) {
            try (EntityManagerFactory unit = createFactory(unitName + "-" + number++, properties, Cover.class, Shelf.class, Book.class)) {
                rename(unitDatabase, 1, "shelf");
                // An entity manager that holds the only connection cannot read outside a transaction, so fill the cache without one.
                assertEquals("shelf", ((Cover) unit.unwrap(ServerSession.class).readObject(Cover.class)).shelf.name);
                try (EntityAgent agent = unit.createEntityAgent()) {
                    agent.setCacheStoreMode(CacheStoreMode.REFRESH);
                    rename(unitDatabase, 1, "transaction");
                    agent.getTransaction().begin();
                    assertEquals("transaction", agent.get(Cover.class, 1).shelf.name);
                    assertEquals("transaction", agent.get(Shelf.class, 1).name);
                    agent.getTransaction().commit();
                    assertTrue(unit.getCache().contains(Cover.class, 1));
                    assertEquals("transaction", cachedShelf(unit, 1).name);
                    if (properties.containsKey(PersistenceUnitProperties.EXCLUSIVE_CONNECTION_MODE)) {
                        // In the other mode the persistence unit reads outside a transaction, and it has no second connection.
                        rename(unitDatabase, 1, "no transaction");
                        assertEquals("no transaction", agent.get(Shelf.class, 1).name);
                        assertEquals("no transaction", cachedShelf(unit, 1).name);
                    }
                }
                assertAllConnectionsAvailable(unit.unwrap(ServerSession.class));
            }
        }
    }

    /** Without the mode Always the persistence unit reads outside a transaction, also if the agent keeps an eager connection. */
    @Test(timeout = 20000)
    public void refreshWithTwoConnections() throws Exception {
        int number = 0;
        for (String lazy : List.of("true", "false")) {
            Map<String, String> properties = Map.of(DEFAULT_POOL + PersistenceUnitProperties.CONNECTION_POOL_MAX, "2",
                    PersistenceUnitProperties.EXCLUSIVE_CONNECTION_IS_LAZY, lazy);
            try (EntityManagerFactory unit = createFactory(unitName + "-two-" + number++, properties, Shelf.class, Book.class)) {
                rename(unitDatabase, 1, "shelf");
                assertEquals("shelf", ((Shelf) unit.unwrap(ServerSession.class).readObject(Shelf.class)).name);
                try (EntityAgent agent = unit.createEntityAgent()) {
                    agent.setCacheStoreMode(CacheStoreMode.REFRESH);
                    rename(unitDatabase, 1, "no transaction");
                    assertEquals("no transaction", agent.get(Shelf.class, 1).name);
                    assertEquals("no transaction", cachedShelf(unit, 1).name);
                    rename(unitDatabase, 1, "transaction");
                    agent.getTransaction().begin();
                    assertEquals("transaction", agent.get(Shelf.class, 1).name);
                    agent.getTransaction().commit();
                    assertEquals("transaction", cachedShelf(unit, 1).name);
                }
                assertAllConnectionsAvailable(unit.unwrap(ServerSession.class));
            }
        }
    }

    /** The other database is that of the pool to which the shelf is pinned, and the agent also keeps a connection of the default pool. */
    @Test(timeout = 20000)
    public void refreshOfPinnedEntity() throws Exception {
        insertOtherShelf();
        for (Map<String, String> mode : List.of(
                Map.of(PersistenceUnitProperties.EXCLUSIVE_CONNECTION_IS_LAZY, "false"),
                Map.of(PersistenceUnitProperties.EXCLUSIVE_CONNECTION_IS_LAZY, "true"))) {
            try (EntityManagerFactory unit = createFactory(unitName + "-pinned-" + mode.hashCode(), withPool("node2", mode),
                    PinnedShelf.class, PinnedCover.class)) {
                try (EntityAgent agent = unit.createEntityAgent()) {
                    agent.setCacheStoreMode(CacheStoreMode.REFRESH);
                    rename(otherDatabase, 1, "no transaction");
                    assertEquals("no transaction", agent.get(PinnedShelf.class, 1).name);
                    assertEquals("no transaction", cached(unit, PinnedShelf.class, 1).name);
                    rename(otherDatabase, 1, "transaction");
                    agent.getTransaction().begin();
                    assertEquals("transaction", agent.get(PinnedShelf.class, 1).name);
                    agent.getTransaction().commit();
                    assertEquals("transaction", cached(unit, PinnedShelf.class, 1).name);
                    // The refresh of an entity in the default pool also reads its eager relation, if that is not in the cache.
                    unit.getCache().evictAll();
                    rename(otherDatabase, 1, "relation");
                    agent.getTransaction().begin();
                    assertEquals("relation", agent.get(PinnedCover.class, 1).shelf.name);
                    agent.getTransaction().commit();
                    assertTrue(unit.getCache().contains(PinnedCover.class, 1));
                    assertEquals("relation", cached(unit, PinnedShelf.class, 1).name);
                }
                assertAllConnectionsAvailable(unit.unwrap(ServerSession.class));
            }
        }
    }

    /** With this mode the agent reads everything with its first connection, but the cache gets the row of the pinned pool. */
    @Test(timeout = 20000)
    public void refreshOfPinnedEntityWithExclusiveConnection() throws Exception {
        insertOtherShelf();
        try (EntityManagerFactory unit = createFactory(unitName + "-pinned", withPool("node2",
                Map.of(PersistenceUnitProperties.EXCLUSIVE_CONNECTION_MODE, ExclusiveConnectionMode.Always)), PinnedShelf.class, PinnedCover.class);
                EntityAgent agent = unit.createEntityAgent()) {
            assertEquals("shelf", agent.get(PinnedCover.class, 1, CacheStoreMode.REFRESH).shelf.name);
            assertEquals("other", cached(unit, PinnedShelf.class, 1).name);
        }
    }

    /** The persistence unit fills its cache from the read pool, here with the other database. */
    @Test(timeout = 20000)
    public void refreshWithReadPool() throws Exception {
        insertOtherShelf();
        for (String lazy : List.of("false", "true")) {
            try (EntityManagerFactory unit = createFactory(unitName + "-read-" + lazy, withPool("read",
                    Map.of(PersistenceUnitProperties.EXCLUSIVE_CONNECTION_IS_LAZY, lazy)), Shelf.class, Book.class)) {
                try (EntityAgent agent = unit.createEntityAgent()) {
                    rename(otherDatabase, 1, "no transaction");
                    assertEquals("no transaction", agent.get(Shelf.class, 1, CacheStoreMode.REFRESH).name);
                    assertEquals("no transaction", cachedShelf(unit, 1).name);
                    rename(otherDatabase, 1, "transaction");
                    agent.getTransaction().begin();
                    assertEquals("shelf", agent.get(Shelf.class, 1, CacheStoreMode.REFRESH).name);
                    agent.getTransaction().commit();
                    assertEquals("transaction", cachedShelf(unit, 1).name);
                }
                assertAllConnectionsAvailable(unit.unwrap(ServerSession.class));
            }
        }
    }

    /** Otherwise the refresh throws an exception, after a transaction from commit(). */
    @Test(timeout = 20000)
    public void refreshOfTableInSelectedPoolOnly() throws Exception {
        insertOtherShelf();
        try (var statement = unitDatabase.createStatement()) {
            statement.execute("drop table EA_CP_SHELF");
        }
        Map<String, String> eager = Map.of(PersistenceUnitProperties.EXCLUSIVE_CONNECTION_IS_LAZY, "false");
        try (EntityManagerFactory unit = createFactory(unitName + "-pinned", withPool("node2", eager), PinnedShelf.class);
                EntityAgent agent = unit.createEntityAgent()) {
            assertEquals("other", agent.get(PinnedShelf.class, 1, CacheStoreMode.REFRESH).name);
            assertEquals("other", cached(unit, PinnedShelf.class, 1).name);
            rename(otherDatabase, 1, "transaction");
            agent.getTransaction().begin();
            assertEquals("transaction", agent.get(PinnedShelf.class, 1, CacheStoreMode.REFRESH).name);
            agent.getTransaction().commit();
            assertEquals("transaction", cached(unit, PinnedShelf.class, 1).name);
        }
        try (EntityManagerFactory unit = createFactory(unitName + "-read", withPool("read", eager), Shelf.class, Book.class);
                EntityAgent agent = unit.createEntityAgent()) {
            assertEquals("transaction", agent.get(Shelf.class, 1, CacheStoreMode.REFRESH).name);
            assertEquals("transaction", cachedShelf(unit, 1).name);
        }
    }

    /** The refresh does not wait for a connection of the next pool, if that is the pool whose only connection the agent keeps. */
    @Test(timeout = 20000)
    public void refreshWithRoundRobin() throws Exception {
        try (EntityManagerFactory unit = createFactory(unitName + "-robin", withPool("node2",
                Map.of(PersistenceUnitProperties.EXCLUSIVE_CONNECTION_IS_LAZY, "false",
                        PersistenceUnitProperties.CONNECTION_POOL + "node2." + PersistenceUnitProperties.CONNECTION_POOL_URL, url(unitName))), RobinShelf.class)) {
            try (EntityAgent agent = unit.createEntityAgent()) {
                for (String name : List.of("first", "second", "third")) {
                    rename(unitDatabase, 1, name);
                    agent.getTransaction().begin();
                    assertEquals(name, agent.get(RobinShelf.class, 1, CacheStoreMode.REFRESH).name);
                    agent.getTransaction().commit();
                    assertEquals(name, cached(unit, RobinShelf.class, 1).name);
                }
            }
            assertAllConnectionsAvailable(unit.unwrap(ServerSession.class));
        }
    }

    private void insertOtherShelf() throws SQLException {
        try (var statement = otherDatabase.createStatement()) {
            statement.execute("insert into EA_CP_SHELF values (1, 'other')");
        }
    }

    /** The properties with another pool of one connection to the other database. */
    private Map<String, String> withPool(String pool, Map<String, String> properties) {
        String prefix = PersistenceUnitProperties.CONNECTION_POOL + pool + ".";
        Map<String, String> all = new HashMap<>(Map.of(prefix + PersistenceUnitProperties.CONNECTION_POOL_URL, url(otherName),
                prefix + PersistenceUnitProperties.CONNECTION_POOL_USER, "sa",
                prefix + PersistenceUnitProperties.CONNECTION_POOL_PASSWORD, "",
                prefix + PersistenceUnitProperties.CONNECTION_POOL_INITIAL, "1",
                prefix + PersistenceUnitProperties.CONNECTION_POOL_MIN, "1",
                prefix + PersistenceUnitProperties.CONNECTION_POOL_MAX, "1"));
        all.putAll(properties);
        return all;
    }

    /** The lazy books of the cached shelf are read by the persistence unit and not in the next transaction of the agent. */
    @Test(timeout = 20000)
    public void refreshedShelfDoesNotUseAgent() throws Exception {
        Map<String, String> twoConnections = Map.of(DEFAULT_POOL + PersistenceUnitProperties.CONNECTION_POOL_MAX, "2",
                PersistenceUnitProperties.EXCLUSIVE_CONNECTION_MODE, ExclusiveConnectionMode.Always);
        try (EntityManagerFactory unit = createFactory(unitName + "-lazy", twoConnections, Shelf.class, Book.class);
                EntityAgent agent = unit.createEntityAgent()) {
            assertEquals("shelf", agent.get(Shelf.class, 1, CacheStoreMode.REFRESH).name);
            agent.getTransaction().begin();
            agent.createNativeStatement("insert into EA_CP_BOOK values (2, 1)").execute();
            assertEquals(1, cachedShelf(unit, 1).books.size());
            agent.getTransaction().rollback();
        }
    }

    /** The refresh of a cover also loads the shelf, and the agent holds the only connection of the shelf's member. */
    @Test(timeout = 20000)
    public void refreshWithExclusiveConnectionOfOtherMember() throws Exception {
        String covers = "agent-covers-" + UUID.randomUUID();
        String shelves = "agent-shelves-" + UUID.randomUUID();
        Path jar = TestEntityAgentCompositeUnit.memberJar(
                TestEntityAgentCompositeUnit.member(covers, "RESOURCE_LOCAL", Cover.class)
                + TestEntityAgentCompositeUnit.member(shelves, "RESOURCE_LOCAL", Shelf.class, Book.class));
        try (EntityManagerFactory composite = createCompositeFactory(jar, covers, shelves)) {
            Map<String, Object> override = Map.of(EntityManagerProperties.COMPOSITE_UNIT_PROPERTIES, Map.of(shelves,
                    Map.of(EntityManagerProperties.EXCLUSIVE_CONNECTION_MODE, ExclusiveConnectionMode.Always)));
            try (EntityAgent agent = composite.createEntityAgent(override)) {
                agent.getTransaction().begin();
                assertEquals("shelf", agent.get(Cover.class, 1, CacheStoreMode.REFRESH).shelf.name);
                agent.getTransaction().commit();
                assertTrue(composite.getCache().contains(Cover.class, 1));
                assertEquals("shelf", cachedShelf(composite, 1).name);
            }
            TestEntityAgentCompositeUnit.assertConnectionsReleased(composite);
        } finally {
            Files.deleteIfExists(jar);
        }
    }

    /** In this mode the agent keeps its connection after it has read an isolated entity, here a multitenant one. */
    @Test(timeout = 20000)
    public void refreshWithConnectionOfIsolatedEntity() throws Exception {
        try (EntityManagerFactory isolated = createFactory(unitName + "-isolated", Shelf.class, Book.class, Note.class);
                EntityAgent agent = isolated.createEntityAgent(Map.of(EntityManagerProperties.MULTITENANT_PROPERTY_DEFAULT, "first",
                        EntityManagerProperties.EXCLUSIVE_CONNECTION_MODE, ExclusiveConnectionMode.Isolated))) {
            agent.getTransaction().begin();
            assertNull(agent.find(Note.class, 1));
            assertEquals("shelf", agent.get(Shelf.class, 1, CacheStoreMode.REFRESH).name);
            agent.getTransaction().commit();
            assertEquals("shelf", cachedShelf(isolated, 1).name);
            assertEquals(0, isolated.unwrap(ServerSession.class).getDefaultConnectionPool().getConnectionsAvailable().size());
        }
    }

    /** The rows of the other database do not get into the cache of the persistence unit. */
    @Test(timeout = 20000)
    public void refreshWithOtherUrl() throws Exception {
        try (var statement = otherDatabase.createStatement()) {
            statement.execute("insert into EA_CP_SHELF values (1, 'other')");
        }
        dropUnitBooks();
        for (String mode : new String[] {ExclusiveConnectionMode.Always, ExclusiveConnectionMode.Transactional}) {
            assertEquals("shelf", unitShelfName(1));
            try (EntityAgent agent = emf.createEntityAgent(otherUrl(mode))) {
                agent.getTransaction().begin();
                assertEquals("other", agent.get(Shelf.class, 1, CacheStoreMode.REFRESH).name);
                assertEquals(2, agent.get(Shelf.class, 2, CacheStoreMode.REFRESH).id);
                assertEquals(2, agent.get(Book.class, 2, CacheStoreMode.REFRESH).id);
                agent.getTransaction().commit();
                if (mode.equals(ExclusiveConnectionMode.Always)) {
                    assertEquals("other", agent.get(Shelf.class, 1, CacheStoreMode.REFRESH).name);
                    assertEquals(2, agent.get(Book.class, 2, CacheStoreMode.REFRESH).id);
                }
            }
            assertFalse(emf.getCache().contains(Shelf.class, 2));
            assertEquals("shelf", unitShelfName(1));
        }
        assertConnectionsReleased();
    }

    /** A query for a book fails in the database of the persistence unit from now on. */
    private void dropUnitBooks() throws SQLException {
        try (var statement = unitDatabase.createStatement()) {
            statement.execute("drop table EA_CP_BOOK");
        }
    }

    /** The shelf in the cache itself, because a find reads the row if the shelf is not there. */
    private static Shelf cachedShelf(EntityManagerFactory factory, int id) {
        return cached(factory, Shelf.class, id);
    }

    private static <T> T cached(EntityManagerFactory factory, Class<T> type, int id) {
        assertTrue(factory.getCache().contains(type, id));
        return type.cast(factory.unwrap(AbstractSession.class).getIdentityMapAccessor().getFromIdentityMap(id, type));
    }

    private String unitShelfName(int id) {
        try (EntityManager em = emf.createEntityManager()) {
            return em.find(Shelf.class, id).name;
        }
    }

    private static void rename(Connection database, int id, String name) throws SQLException {
        try (var statement = database.createStatement()) {
            statement.execute("update EA_CP_SHELF set NAME = '" + name + "' where ID = " + id);
        }
    }

    @Test
    public void conflictingPropertiesAreRefused() {
        Map<String, Object> properties = Map.of(EntityManagerProperties.JDBC_URL, url(otherName),
                EntityManagerProperties.NON_JTA_DATASOURCE, "jdbc/other");
        assertThrows(IllegalArgumentException.class, () -> emf.createEntityAgent(properties));
        assertConnectionsReleased();
    }

    /** Properties that only the session evaluates, such as those of a proxy connection, reach it. */
    @Test
    public void sessionProperties() {
        try (EntityAgent agent = emf.createEntityAgent(Map.of(EntityManagerProperties.ORACLE_PROXY_TYPE, 1, "unknown.property", "ignored"))) {
            assertEquals(1, agent.unwrap(ClientSession.class).getProperty(EntityManagerProperties.ORACLE_PROXY_TYPE));
            assertEquals(1, agent.getProperties().get(EntityManagerProperties.ORACLE_PROXY_TYPE));
            assertFalse(agent.getProperties().containsKey("unknown.property"));
        }
    }

    /** The tenants have an own unit, because a multitenant entity gives all agents of the unit isolated sessions. */
    @Test
    public void tenant() throws Exception {
        try (EntityManagerFactory tenants = createFactory(unitName + "-tenants", Note.class)) {
            try (EntityAgent agent = tenants.createEntityAgent(Map.of(EntityManagerProperties.MULTITENANT_PROPERTY_DEFAULT, "first"))) {
                assertEquals("first", agent.getProperties().get(EntityManagerProperties.MULTITENANT_PROPERTY_DEFAULT));
                agent.insert(new Note(1));
                assertNotNull(agent.find(Note.class, 1));
            }
            try (EntityAgent agent = tenants.createEntityAgent(Map.of(EntityManagerProperties.MULTITENANT_PROPERTY_DEFAULT, "second"))) {
                assertNull(agent.find(Note.class, 1));
            }
        }
        try (var statement = unitDatabase.createStatement(); var rows = statement.executeQuery("select TENANT_ID from EA_CP_NOTE")) {
            assertTrue(rows.next());
            assertEquals("first", rows.getString(1));
        }
    }

    /** Each tenant has its own table, and the first agent of the persistence unit already lists its tenant id. */
    @Test
    public void tenantWithOwnTable() throws Exception {
        try (var statement = unitDatabase.createStatement()) {
            statement.execute("create table EA_CP_LABEL_FIRST (ID integer primary key)");
            statement.execute("create table EA_CP_LABEL_SECOND (ID integer primary key)");
            statement.execute("insert into EA_CP_LABEL_FIRST values (1)");
        }
        try (EntityManagerFactory tenants = createFactory(unitName + "-tenant-tables", Label.class)) {
            try (EntityAgent agent = tenants.createEntityAgent(Map.of("label.tenant", "FIRST"))) {
                assertEquals("FIRST", agent.getProperties().get("label.tenant"));
                assertNotNull(agent.find(Label.class, 1));
            }
            try (EntityAgent agent = tenants.createEntityAgent(Map.of("label.tenant", "SECOND"))) {
                assertEquals("SECOND", agent.getProperties().get("label.tenant"));
                assertNull(agent.find(Label.class, 1));
            }
        }
    }

    /** The agent replaces the database of one member, the other member keeps its own. */
    @Test(timeout = 20000)
    public void otherUrlForMemberOfCompositeUnit() throws Exception {
        String shelves = "agent-shelves-" + UUID.randomUUID();
        String notes = "agent-notes-" + UUID.randomUUID();
        Path jar = TestEntityAgentCompositeUnit.memberJar(
                TestEntityAgentCompositeUnit.member(shelves, "RESOURCE_LOCAL", Shelf.class, Book.class)
                + TestEntityAgentCompositeUnit.member(notes, "RESOURCE_LOCAL", PlainNote.class));
        try {
            try (EntityManagerFactory composite = createCompositeFactory(jar, shelves, notes)) {
                Map<String, Object> override = Map.of(EntityManagerProperties.COMPOSITE_UNIT_PROPERTIES,
                        Map.of(shelves, otherUrl(ExclusiveConnectionMode.Always)));
                try (EntityAgent agent = composite.createEntityAgent(override)) {
                    SessionBroker session = agent.unwrap(SessionBroker.class);
                    assertTrue(((ClientSession) session.getSessionForName(shelves)).getConnectionPolicy().isExclusiveAlways());
                    assertFalse(((ClientSession) session.getSessionForName(notes)).getConnectionPolicy().isExclusiveAlways());
                    assertNull(agent.find(Shelf.class, 1));
                    assertEquals(2, ((Book) agent.fetch(agent.find(Shelf.class, 2).books).get(0)).id);
                    dropUnitBooks();
                    assertEquals(2, agent.get(Book.class, 2, CacheStoreMode.REFRESH).id);
                    agent.getTransaction().begin();
                    agent.insert(new Shelf(3, "member"));
                    agent.insert(new PlainNote(3));
                    agent.getTransaction().commit();
                }
                for (AbstractSession session : ((SessionBroker) composite.unwrap(AbstractSession.class)).getSessionsByName().values()) {
                    assertEquals(0, ((ServerSession) session).getNumberOfNonPooledConnectionsUsed());
                }
                TestEntityAgentCompositeUnit.assertConnectionsReleased(composite);
            }
            assertEquals(List.of(2, 3), ids(otherDatabase, "EA_CP_SHELF"));
            assertEquals(List.of(), ids(otherDatabase, "EA_CP_NOTE"));
            assertEquals(List.of(1), ids(unitDatabase, "EA_CP_SHELF"));
            assertEquals(List.of(3), ids(unitDatabase, "EA_CP_NOTE"));
        } finally {
            Files.deleteIfExists(jar);
        }
    }

    @Entity(name = "AgentShelf")
    @Table(name = "EA_CP_SHELF")
    public static class Shelf {
        @Id
        public int id;
        public String name;
        @OneToMany
        @JoinColumn(name = "SHELF_ID")
        public List<Book> books;

        public Shelf() {
        }

        Shelf(int id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    @Entity(name = "AgentBook")
    @Table(name = "EA_CP_BOOK")
    public static class Book {
        @Id
        public int id;
    }

    /** In a composite unit, the shelf can belong to another member. */
    @Entity(name = "AgentCover")
    @Table(name = "EA_CP_BOOK")
    public static class Cover {
        @Id
        public int id;
        @OneToOne
        @JoinColumn(name = "SHELF_ID")
        public Shelf shelf;
    }

    @Entity(name = "AgentPinnedShelf")
    @Table(name = "EA_CP_SHELF")
    @PinnedPartitioning(name = "AgentNode2", connectionPool = "node2")
    @Partitioned("AgentNode2")
    public static class PinnedShelf {
        @Id
        public int id;
        public String name;
    }

    @Entity(name = "AgentPinnedCover")
    @Table(name = "EA_CP_BOOK")
    public static class PinnedCover {
        @Id
        public int id;
        @OneToOne
        @JoinColumn(name = "SHELF_ID")
        public PinnedShelf shelf;
    }

    @Entity(name = "AgentRobinShelf")
    @Table(name = "EA_CP_SHELF")
    @RoundRobinPartitioning(name = "AgentRobin", connectionPools = {"default", "node2"})
    @Partitioned("AgentRobin")
    public static class RobinShelf {
        @Id
        public int id;
        public String name;
    }

    @Entity(name = "AgentNote")
    @Table(name = "EA_CP_NOTE")
    @Multitenant
    public static class Note {
        @Id
        public int id;

        public Note() {
        }

        Note(int id) {
            this.id = id;
        }
    }

    @Entity(name = "AgentLabel")
    @Table(name = "EA_CP_LABEL")
    @Multitenant(MultitenantType.TABLE_PER_TENANT)
    @TenantTableDiscriminator(contextProperty = "label.tenant")
    public static class Label {
        @Id
        public int id;
    }

    @Entity(name = "AgentPlainNote")
    @Table(name = "EA_CP_NOTE")
    public static class PlainNote {
        @Id
        public int id;
        @Column(name = "TENANT_ID")
        public String tenant;

        public PlainNote() {
        }

        PlainNote(int id) {
            this.id = id;
        }
    }
}
