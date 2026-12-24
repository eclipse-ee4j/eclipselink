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

package org.eclipse.persistence.jpa.test.sequence;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.function.Function;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.Customizer;
import org.eclipse.persistence.annotations.Partitioned;
import org.eclipse.persistence.annotations.ReplicationPartitioning;
import org.eclipse.persistence.annotations.ReturnInsert;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.DescriptorCustomizer;
import org.eclipse.persistence.descriptors.partitioning.HashPartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.PartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.PinnedPartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.RangePartition;
import org.eclipse.persistence.descriptors.partitioning.RangePartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.RoundRobinPartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.ValuePartitioningPolicy;
import org.eclipse.persistence.history.HistoryPolicy;
import org.eclipse.persistence.internal.expressions.SQLInsertStatement;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.internal.jpa.EntityManagerFactoryImpl;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.platform.database.DatabasePlatform;
import org.eclipse.persistence.queries.InsertObjectQuery;
import org.eclipse.persistence.sessions.Connector;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatasourceLogin;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.SessionCustomizer;
import org.eclipse.persistence.sessions.server.ConnectionPool;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * The id that an entity gets from an IDENTITY column is the id of its own row, for each way to map and insert it.
 * On PostgreSQL, each table also gets a trigger that uses another sequence, so {@code lastval()} is wrong there.
 */
@RunWith(EmfRunner.class)
public class TestIdentityGeneratedKey {

    @Emf(createTables = DDLGen.DROP_CREATE, classes = {Delimited.class, IntegerId.class, JoinedRoot.class, JoinedLeaf.class})
    private EntityManagerFactory emf;

    @Emf(name = "generatedKeyUnbound", classes = {Delimited.class, IntegerId.class, JoinedRoot.class, JoinedLeaf.class},
            properties = {@Property(name = "eclipselink.jdbc.bind-parameters", value = "false")})
    private EntityManagerFactory unboundEmf;

    @Emf(name = "generatedKeyBatch", classes = {Delimited.class, IntegerId.class, JoinedRoot.class, JoinedLeaf.class},
            properties = {@Property(name = "eclipselink.jdbc.batch-writing", value = "JDBC"),
                    @Property(name = "eclipselink.jdbc.cache-statements", value = "true")})
    private EntityManagerFactory batchEmf;

    @Emf(name = "generatedKeyOff", classes = {IntegerId.class, Existing.class}, properties = {
            @Property(name = "eclipselink.target-database-properties", value = "supportsReturnGeneratedKeys=false")})
    private EntityManagerFactory generatedKeyOffEmf;

    @Emf(name = "generatedKeyPostgres", createTables = DDLGen.NONE, classes = {Schema.class, Returning.class})
    private EntityManagerFactory postgresEmf;

    @Emf(name = "generatedKeyExisting", createTables = DDLGen.NONE, classes = {Existing.class, NonAscii.class, Backticks.class, QuoteInName.class})
    private EntityManagerFactory existingEmf;

    @Emf(name = "generatedKeyExistingUnbound", createTables = DDLGen.NONE, classes = {Existing.class},
            properties = {@Property(name = "eclipselink.jdbc.bind-parameters", value = "false")})
    private EntityManagerFactory existingUnboundEmf;

    @Emf(name = "generatedKeyStatements", createTables = DDLGen.DROP_CREATE, classes = {TwoTables.class}, properties = {
            @Property(name = "eclipselink.jdbc.cache-statements", value = "false"),
            @Property(name = "eclipselink.session.customizer",
                    value = "org.eclipse.persistence.jpa.test.sequence.TestIdentityGeneratedKey$RecordInserts")})
    private EntityManagerFactory statementsEmf;

    @Emf(name = "generatedKeyMapped", createTables = DDLGen.NONE,
            classes = {History.class, StatementInsert.class, Owner.class, Detail.class, OtherCase.class}, properties = {
            @Property(name = "eclipselink.jdbc.cache-statements", value = "true"),
            @Property(name = "eclipselink.jdbc.exclusive-connection.mode", value = "Always")})
    private EntityManagerFactory mappedEmf;

    @Emf(name = "generatedKeyReplicated", createTables = DDLGen.NONE, classes = {Replicated.class, Placed.class}, properties = {
            @Property(name = "eclipselink.jdbc.cache-statements", value = "true"),
            @Property(name = "eclipselink.session.customizer", value = "org.eclipse.persistence.jpa.test.sequence.TestIdentityGeneratedKey$SecondPool")})
    private EntityManagerFactory replicatedEmf;

    @Emf(name = "generatedKeyPlacedUncached", createTables = DDLGen.NONE, classes = {Placed.class}, properties = {
            @Property(name = "eclipselink.jdbc.cache-statements", value = "false"),
            @Property(name = "eclipselink.session.customizer", value = "org.eclipse.persistence.jpa.test.sequence.TestIdentityGeneratedKey$SecondPool")})
    private EntityManagerFactory placedUncachedEmf;

    @Emf(name = "generatedKeyPlacedUnbound", createTables = DDLGen.NONE, classes = {Placed.class}, properties = {
            @Property(name = "eclipselink.jdbc.bind-parameters", value = "false"),
            @Property(name = "eclipselink.session.customizer", value = "org.eclipse.persistence.jpa.test.sequence.TestIdentityGeneratedKey$SecondPool")})
    private EntityManagerFactory placedUnboundEmf;

    @Emf(name = "generatedKeyH2Legacy", createTables = DDLGen.NONE, classes = {Existing.class}, properties = {
            @Property(name = "jakarta.persistence.jdbc.driver", value = "org.h2.Driver"),
            @Property(name = "jakarta.persistence.jdbc.url", value = "jdbc:h2:mem:keylegacy;MODE=LEGACY;DB_CLOSE_DELAY=-1"),
            @Property(name = "jakarta.persistence.jdbc.user", value = "sa"),
            @Property(name = "jakarta.persistence.jdbc.password", value = "")})
    private EntityManagerFactory h2LegacyEmf;

    @Emf(name = "generatedKeyH2Lower", createTables = DDLGen.NONE, classes = {OtherCase.class, Backticks.class}, properties = {
            @Property(name = "jakarta.persistence.jdbc.driver", value = "org.h2.Driver"),
            @Property(name = "jakarta.persistence.jdbc.url", value = "jdbc:h2:mem:keylower;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"),
            @Property(name = "jakarta.persistence.jdbc.user", value = "sa"),
            @Property(name = "jakarta.persistence.jdbc.password", value = "")})
    private EntityManagerFactory h2LowerEmf;

    @Emf(name = "generatedKeyH2AsWritten", createTables = DDLGen.NONE, classes = {OtherCase.class, Backticks.class}, properties = {
            @Property(name = "jakarta.persistence.jdbc.driver", value = "org.h2.Driver"),
            @Property(name = "jakarta.persistence.jdbc.url", value = "jdbc:h2:mem:keywritten;DATABASE_TO_UPPER=FALSE;DB_CLOSE_DELAY=-1"),
            @Property(name = "jakarta.persistence.jdbc.user", value = "sa"),
            @Property(name = "jakarta.persistence.jdbc.password", value = "")})
    private EntityManagerFactory h2AsWrittenEmf;

    @Emf(name = "generatedKeyH2PostgresMode", createTables = DDLGen.NONE, classes = {Existing.class}, properties = {
            @Property(name = "eclipselink.target-database", value = "PostgreSQL"),
            @Property(name = "jakarta.persistence.jdbc.driver", value = "org.h2.Driver"),
            @Property(name = "jakarta.persistence.jdbc.url",
                    value = "jdbc:h2:mem:keypostgres;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"),
            @Property(name = "jakarta.persistence.jdbc.user", value = "sa"),
            @Property(name = "jakarta.persistence.jdbc.password", value = "")})
    private EntityManagerFactory h2PostgresModeEmf;

    private static final List<PreparedStatement> INSERTS = new CopyOnWriteArrayList<>();

    @Test
    public void testDelimitedMixedCaseNames() {
        assumeDelimitedKeys();
        forEachFactory(factory -> persistAndFind(factory, Delimited.class, Delimited::new, e -> e.id, e -> e.name));
    }

    @Test
    public void testIntegerId() {
        forEachFactory(factory -> persistAndFind(factory, IntegerId.class, IntegerId::new, e -> e.id, e -> e.name));
    }

    @Test
    public void testJoinedInheritance() {
        forEachFactory(factory -> persistAndFind(factory, JoinedLeaf.class, JoinedLeaf::new, e -> e.id, e -> e.leafName));
    }

    @Test
    public void testEntityAgentInsert() {
        assumeDelimitedKeys();
        createTriggers();
        try (EntityAgent agent = emf.createEntityAgent()) {
            agent.getTransaction().begin();
            Delimited first = new Delimited("first");
            Delimited second = new Delimited("second");
            agent.insert(first);
            agent.insert(second);
            agent.getTransaction().commit();
            assertEquals("first", agent.find(Delimited.class, first.id).name);
            assertEquals("second", agent.find(Delimited.class, second.id).name);
        }
    }

    /** Concurrent inserts share the prepared insert call, but not its generated keys. */
    @Test
    public void testConcurrentInserts() throws Exception {
        assumeDelimitedKeys();
        createTriggers();
        ExecutorService executor = Executors.newFixedThreadPool(8);
        try {
            List<Callable<List<Delimited>>> tasks = new ArrayList<>();
            for (int t = 0; t < 8; t++) {
                int thread = t;
                tasks.add(() -> {
                    List<Delimited> inserted = new ArrayList<>();
                    for (int i = 0; i < 25; i++) {
                        Delimited entity = new Delimited("t" + thread + "-" + i);
                        inTransaction(emf, em -> em.persist(entity));
                        inserted.add(entity);
                    }
                    return inserted;
                });
            }
            Set<Long> ids = new HashSet<>();
            emf.getCache().evictAll();
            for (Future<List<Delimited>> future : executor.invokeAll(tasks)) {
                emf.getCache().evictAll();
                try (EntityManager em = emf.createEntityManager()) {
                    for (Delimited entity : future.get()) {
                        ids.add(entity.id);
                        assertEquals(entity.name, em.find(Delimited.class, entity.id).name);
                    }
                }
            }
            assertEquals(200, ids.size());
        } finally {
            executor.shutdownNow();
        }
    }

    /** With the property, PostgreSQL reads the id with lastval() again. */
    @Test
    public void testGeneratedKeysTurnedOff() {
        assumePostgreSQL();
        inTransaction(emf, em -> em.createNativeQuery("DROP TRIGGER IF EXISTS key_other_trigger ON KEY_INTEGER").executeUpdate());
        assertFalse(platform(generatedKeyOffEmf).supportsReturnGeneratedKeys());
        persistAndFind(generatedKeyOffEmf, IntegerId.class, IntegerId::new, e -> e.id, e -> e.name);
    }

    @Test
    public void testSchemaQualifiedTable() {
        assumePostgreSQL();
        inTransaction(postgresEmf, em -> {
            em.createNativeQuery("DROP SCHEMA IF EXISTS KEY_SCHEMA CASCADE").executeUpdate();
            em.createNativeQuery("CREATE SCHEMA KEY_SCHEMA").executeUpdate();
            em.createNativeQuery("CREATE TABLE KEY_SCHEMA.KEY_IN_SCHEMA (NAME VARCHAR(255), "
                    + "ID BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY)").executeUpdate();
        });
        try {
            createTrigger(postgresEmf, "KEY_SCHEMA.KEY_IN_SCHEMA");
            persistAndFind(postgresEmf, Schema.class, Schema::new, e -> e.id, e -> e.name);
        } finally {
            inTransaction(postgresEmf, em -> em.createNativeQuery("DROP SCHEMA KEY_SCHEMA CASCADE").executeUpdate());
        }
    }

    /** With a ReturningPolicy the INSERT already has a RETURNING clause, and must not get another. */
    @Test
    public void testReturnInsert() {
        assumePostgreSQL();
        inTransaction(postgresEmf, em -> {
            em.createNativeQuery("DROP TABLE IF EXISTS KEY_RETURNING").executeUpdate();
            em.createNativeQuery("CREATE TABLE KEY_RETURNING (ID BIGSERIAL PRIMARY KEY, NAME VARCHAR(255), "
                    + "STATUS VARCHAR(20) DEFAULT 'new')").executeUpdate();
        });
        try {
            persistAndFind(postgresEmf, Returning.class, Returning::new, e -> e.id, e -> e.name);
            Returning entity = new Returning("returned");
            inTransaction(postgresEmf, em -> em.persist(entity));
            assertEquals("new", entity.status);
        } finally {
            inTransaction(postgresEmf, em -> em.createNativeQuery("DROP TABLE KEY_RETURNING").executeUpdate());
        }
    }

    /** Columns with a default, before and after the id, are generated too, but are not the id. */
    @Test
    public void testDefaultedColumns() {
        DatabasePlatform platform = platform(emf);
        Assume.assumeFalse("Oracle uses a sequence object", platform.isOracle());
        for (boolean idFirst : new boolean[] {false, true}) {
            dropExisting();
            String sequenceDefault = "900";
            if (platform.isPostgreSQL() || platform.isH2() || platform.isSQLServer()) {
                execute("CREATE SEQUENCE KEY_AUDIT_SEQ START WITH 900");
                sequenceDefault = platform.isPostgreSQL() ? "nextval('key_audit_seq')" : "(NEXT VALUE FOR KEY_AUDIT_SEQ)";
            }
            String id = platform.isSQLServer() ? "ID BIGINT IDENTITY NOT NULL PRIMARY KEY"
                    : platform.isMySQL() || platform.isMariaDB() ? "ID BIGINT AUTO_INCREMENT PRIMARY KEY"
                    : "ID BIGINT GENERATED BY DEFAULT AS IDENTITY NOT NULL PRIMARY KEY";
            String defaults = "AUDIT_NO BIGINT DEFAULT " + sequenceDefault + ", CREATED_AT "
                    + (platform.isSQLServer() ? "DATETIME2" : "TIMESTAMP") + " DEFAULT CURRENT_TIMESTAMP";
            execute("CREATE TABLE KEY_EXISTING (" + (idFirst ? id + ", " + defaults : defaults + ", " + id) + ", NAME VARCHAR(255))");
            persistAndFindExisting();
        }
        dropExisting();
    }

    @Test
    public void testPartitionedTable() {
        assumePostgreSQL();
        dropExisting();
        execute("CREATE TABLE KEY_EXISTING (NAME VARCHAR(255), ID BIGSERIAL PRIMARY KEY) PARTITION BY RANGE (ID)");
        execute("CREATE TABLE KEY_EXISTING_1 PARTITION OF KEY_EXISTING FOR VALUES FROM (0) TO (4)");
        execute("CREATE TABLE KEY_EXISTING_2 PARTITION OF KEY_EXISTING FOR VALUES FROM (4) TO (1000)");
        persistAndFindExisting();
        dropExisting();
    }

    /** The trigger inserts the row into a child table, so the INSERT itself returns no row. The id comes from lastval(). */
    @Test
    public void testTriggerRoutesRowToChildTable() {
        assumePostgreSQL();
        dropExisting();
        execute("CREATE TABLE KEY_EXISTING (NAME VARCHAR(255), ID BIGSERIAL PRIMARY KEY)");
        execute("CREATE TABLE KEY_EXISTING_1 () INHERITS (KEY_EXISTING)");
        execute("CREATE OR REPLACE FUNCTION key_route() RETURNS trigger LANGUAGE plpgsql AS "
                + "'BEGIN INSERT INTO KEY_EXISTING_1 VALUES (NEW.*); RETURN NULL; END'");
        execute("CREATE TRIGGER key_route_trigger BEFORE INSERT ON KEY_EXISTING FOR EACH ROW EXECUTE PROCEDURE key_route()");
        persistAndFindExisting();
        dropExisting();
    }

    @Test
    public void testViews() {
        assumePostgreSQL();
        dropExisting();
        execute("CREATE TABLE KEY_EXISTING_1 (ID BIGSERIAL PRIMARY KEY, NAME VARCHAR(255))");
        execute("CREATE VIEW KEY_EXISTING AS SELECT NAME, ID FROM KEY_EXISTING_1");
        persistAndFindExisting();
        execute("CREATE OR REPLACE FUNCTION key_view() RETURNS trigger LANGUAGE plpgsql AS "
                + "'BEGIN INSERT INTO KEY_EXISTING_1 (NAME) VALUES (NEW.NAME) RETURNING ID INTO NEW.ID; RETURN NEW; END'");
        execute("CREATE TRIGGER key_view_trigger INSTEAD OF INSERT ON KEY_EXISTING FOR EACH ROW EXECUTE PROCEDURE key_view()");
        persistAndFindExisting();
        dropExisting();
    }

    /** PostgreSQL rejects RETURNING if a rule replaces the INSERT, so such a table needs the property. */
    @Test
    public void testRuleWithGeneratedKeysTurnedOff() {
        assumePostgreSQL();
        dropExisting();
        execute("CREATE TABLE KEY_EXISTING_1 (ID BIGSERIAL PRIMARY KEY, NAME VARCHAR(255))");
        execute("CREATE VIEW KEY_EXISTING AS SELECT ID, NAME FROM KEY_EXISTING_1");
        execute("CREATE RULE key_rule AS ON INSERT TO KEY_EXISTING DO INSTEAD INSERT INTO KEY_EXISTING_1 (NAME) VALUES (NEW.NAME)");
        persistAndFind(generatedKeyOffEmf, Existing.class, Existing::new, e -> e.id, e -> e.name);
        dropExisting();
    }

    /** Only the first INSERT of an entity with two tables is asked for the key, and each statement is closed. */
    @Test
    public void testInsertStatementsAreClosed() throws Exception {
        INSERTS.clear();
        persistAndFind(statementsEmf, TwoTables.class, TwoTables::new, e -> e.id, e -> e.detail);
        assertEquals("One INSERT for each table of each entity", 6, INSERTS.size());
        for (PreparedStatement insert : INSERTS) {
            assertTrue("An INSERT statement was left open", insert.isClosed());
        }
    }

    /** The row in the history table is inserted by the same query. It has the id too, but not as the first column. */
    @Test
    public void testHistoryPolicy() {
        DatabasePlatform platform = platform(emf);
        Assume.assumeFalse("Oracle uses a sequence object", platform.isOracle());
        Assume.assumeFalse("The history INSERT reads the key again with @@IDENTITY", platform.isSQLServer());
        String timestamp = platform.isMySQL() || platform.isMariaDB() ? "DATETIME(6)" : "TIMESTAMP";
        dropTables("KEY_HISTORY", "KEY_HISTORY_H");
        execute("CREATE TABLE KEY_HISTORY (CODE BIGINT, NAME VARCHAR(255), " + idColumn(500) + ")");
        execute("CREATE TABLE KEY_HISTORY_H (CODE BIGINT, NAME VARCHAR(255), ID BIGINT, ROW_START " + timestamp
                + ", ROW_END " + timestamp + ")");
        persistAndFind(mappedEmf, History.class, History::new, e -> e.id, e -> e.name);
        try (EntityManager em = mappedEmf.createEntityManager()) {
            assertEquals(3, ((Number) em.createNativeQuery("SELECT COUNT(*) FROM KEY_HISTORY H JOIN KEY_HISTORY_H X "
                    + "ON X.ID = H.ID AND X.NAME = H.NAME").getSingleResult()).intValue());
        }
        dropTables("KEY_HISTORY", "KEY_HISTORY_H");
    }

    @Test
    public void testInsertQueryWithStatement() {
        Assume.assumeFalse("Oracle uses a sequence object", platform(emf).isOracle());
        dropTables("KEY_STATEMENT");
        execute("CREATE TABLE KEY_STATEMENT (CODE BIGINT, NAME VARCHAR(255), " + idColumn(500) + ")");
        persistAndFind(mappedEmf, StatementInsert.class, StatementInsert::new, e -> e.id, e -> e.name);
        dropTables("KEY_STATEMENT");
    }

    /** The INSERT for the secondary table of one entity has the same SQL as the INSERT for another entity. */
    @Test
    public void testSameSqlWithAndWithoutGeneratedKey() {
        Assume.assumeFalse("Oracle uses a sequence object", platform(emf).isOracle());
        dropTables("KEY_OWNER", "KEY_DETAIL");
        execute("CREATE TABLE KEY_OWNER (NAME VARCHAR(255), " + idColumn(100) + ")");
        execute("CREATE TABLE KEY_DETAIL (DETAIL VARCHAR(255), OWNER_ID BIGINT, " + idColumn(500) + ")");
        for (int i = 0; i < 2; i++) {
            persistAndFind(mappedEmf, Owner.class, Owner::new, e -> e.id, e -> e.detail);
            persistAndFind(mappedEmf, Detail.class, Detail::new, e -> e.id, e -> e.detail);
        }
        dropTables("KEY_OWNER", "KEY_DETAIL");
    }

    /** Each connection pool gets the row. The entity has the id of the row in the first pool. */
    @Test
    public void testReplication() {
        assumePostgreSQL();
        execute("DROP SCHEMA IF EXISTS key_second CASCADE");
        dropTables("KEY_REPLICATED");
        execute("CREATE SCHEMA key_second");
        execute("CREATE TABLE KEY_REPLICATED (NAME VARCHAR(255), " + idColumn(1) + ")");
        execute("CREATE TABLE key_second.KEY_REPLICATED (NAME VARCHAR(255), " + idColumn(1000) + ")");
        for (int i = 0; i < 4; i++) {
            Replicated entity = new Replicated();
            entity.name = "row" + i;
            inTransaction(replicatedEmf, em -> em.persist(entity));
            try (EntityManager em = existingEmf.createEntityManager()) {
                assertEquals(List.of(entity.id), em.createNativeQuery("SELECT ID FROM KEY_REPLICATED WHERE NAME = '"
                        + entity.name + "'").getResultList());
                assertEquals(List.of(1000L + i), em.createNativeQuery("SELECT ID FROM key_second.KEY_REPLICATED WHERE NAME = '"
                        + entity.name + "'").getResultList());
            }
        }
        execute("DROP SCHEMA key_second CASCADE");
        dropTables("KEY_REPLICATED");
    }

    /** Each row goes to the pool that the policy chooses, and the entity has the id of that row. */
    @Test
    public void testPartitioning() {
        Assume.assumeTrue("Has a second pool", replicatedEmf.unwrap(ServerSession.class).getConnectionPools().containsKey("second"));
        DatabasePlatform platform = platform(emf);
        if (platform.isPostgreSQL()) {
            execute("CREATE SCHEMA IF NOT EXISTS key_second");
        } else if (platform.isDB2() && !platform.isDerby()) {
            createDb2Schema();
        }
        ValuePartitioningPolicy value = new ValuePartitioningPolicy("REGION");
        value.addPartition(0, "default");
        value.addPartition(1, "second");
        HashPartitioningPolicy hash = new HashPartitioningPolicy("REGION");
        hash.setConnectionPools(List.of("default", "second"));
        RangePartitioningPolicy range = new RangePartitioningPolicy("REGION",
                new RangePartition("default", 0, 0), new RangePartition("second", 1, 1));
        for (EntityManagerFactory factory : List.of(replicatedEmf, placedUncachedEmf, placedUnboundEmf)) {
            assertPlaced(factory, hash, entity -> entity.region);
            assertPlaced(factory, value, entity -> entity.region);
            assertPlaced(factory, range, entity -> entity.region);
            assertPlaced(factory, new PinnedPartitioningPolicy("second"), entity -> 1);
            // each insert goes to the next pool
            assertPlaced(factory, new RoundRobinPartitioningPolicy("default", "second"), null);
        }
    }

    private void assertPlaced(EntityManagerFactory factory, PartitioningPolicy policy, Function<Placed, Integer> pool) {
        for (boolean defaultFirst : new boolean[] {false, true}) {
            for (int first : new int[] {0, 1}) {
                assertPlaced(factory, policy, pool, first, defaultFirst);
            }
        }
    }

    private void assertPlaced(EntityManagerFactory factory, PartitioningPolicy policy, Function<Placed, Integer> pool, int first,
            boolean defaultFirst) {
        String second = platform(emf).isMariaDB() || platform(emf).isMySQL() ? "`key_second`.KEY_PLACED" : "key_second.KEY_PLACED";
        dropTables("KEY_PLACED", second);
        execute("CREATE TABLE KEY_PLACED (NAME VARCHAR(255), REGION INTEGER, " + idColumn(1) + ")");
        execute("CREATE TABLE " + second + " (NAME VARCHAR(255), REGION INTEGER, " + idColumn(1000) + ")");
        if (platform(emf).isMariaDB() || platform(emf).isMySQL()) {
            execute("ALTER TABLE " + second + " AUTO_INCREMENT = 1000");
        }
        ServerSession session = factory.unwrap(ServerSession.class);
        policy.initialize(session);
        session.getDescriptor(Placed.class).setPartitioningPolicy(policy);
        // new connections, without cached statements
        for (ConnectionPool connections : session.getConnectionPools().values()) {
            connections.shutDown();
            connections.startUp();
        }
        List<Placed> entities = new ArrayList<>();
        // the statement of an insert is cached for the next one, in the same transaction and in the next ones
        for (int[] regions : new int[][] {{0, 1, 0, 1}, {1, 0}, {0}, {1, 1, 0, 0}}) {
            inTransaction(factory, em -> {
                if (defaultFirst) {
                    // the transaction already has the default connection, which has no cached INSERT yet
                    em.createNativeQuery("UPDATE KEY_PLACED SET NAME = NAME").executeUpdate();
                }
                for (int region : regions) {
                    Placed entity = new Placed("row" + entities.size(), region == first ? 0 : 1);
                    entities.add(entity);
                    em.persist(entity);
                    em.flush();
                }
            });
        }
        String message = policy.getClass().getSimpleName() + ", first " + first + ", default first " + defaultFirst + ", " + session.getName();
        List<Object> rows = new ArrayList<>();
        try (EntityManager em = existingEmf.createEntityManager()) {
            for (String table : new String[] {"KEY_PLACED", second}) {
                for (Object row : em.createNativeQuery("SELECT NAME, ID FROM " + table).getResultList()) {
                    rows.add(((Object[]) row)[0] + " " + ((Object[]) row)[1] + (table.equals(second) ? " second" : " default"));
                }
            }
        }
        assertEquals(message, entities.size(), rows.size());
        for (Placed entity : entities) {
            boolean inSecond = pool == null ? entity.id >= 1000 : pool.apply(entity) == 1;
            String row = entity.name + " " + entity.id + (inSecond ? " second" : " default");
            assertTrue(message + ": no " + row + " in " + rows, rows.contains(row));
        }
        dropTables("KEY_PLACED", second);
    }

    private void createDb2Schema() {
        try {
            execute("CREATE SCHEMA KEY_SECOND");
        } catch (RuntimeException exists) {
            // left by an earlier run
        }
    }

    /** PostgreSQL lowers only the letters A to Z of a name without quotes, H2 changes every letter. */
    @Test
    public void testNonAsciiColumn() {
        Assume.assumeTrue("Tests PostgreSQL and H2", platform(emf).isPostgreSQL() || platform(emf).isH2());
        dropTables("KEY_NON_ASCII");
        execute("CREATE TABLE KEY_NON_ASCII (NAME VARCHAR(255), "
                + idColumn(500).replaceFirst("ID ", "\u00dcBER_ID ") + ")");
        persistAndFind(existingEmf, NonAscii.class, NonAscii::new, e -> e.id, e -> e.name);
        dropTables("KEY_NON_ASCII");
    }

    /** H2 and MySQL accept a name in backticks. */
    @Test
    public void testBackticks() {
        DatabasePlatform platform = platform(emf);
        Assume.assumeTrue("Tests H2 and MySQL", platform.isH2() || platform.isMySQL() || platform.isMariaDB());
        String create = "CREATE TABLE KEY_BACKTICKS (NAME VARCHAR(255), " + idColumn(500).replaceFirst("ID ", "`My_Id` ") + ")";
        dropTables("KEY_BACKTICKS");
        execute(create);
        persistAndFind(existingEmf, Backticks.class, Backticks::new, e -> e.id, e -> e.name);
        dropTables("KEY_BACKTICKS");
        if (platform.isH2()) {
            for (EntityManagerFactory factory : List.of(h2LowerEmf, h2AsWrittenEmf)) {
                inTransaction(factory, em -> em.createNativeQuery(create).executeUpdate());
                persistAndFind(factory, Backticks.class, Backticks::new, e -> e.id, e -> e.name);
            }
        }
    }

    @Test
    public void testQuoteInName() {
        Assume.assumeTrue("Tests PostgreSQL and H2", platform(emf).isPostgreSQL() || platform(emf).isH2());
        dropTables("KEY_QUOTE");
        execute("CREATE TABLE KEY_QUOTE (NAME VARCHAR(255), " + idColumn(500).replaceFirst("ID ", "\"Id\"\"No\" ") + ")");
        persistAndFind(existingEmf, QuoteInName.class, QuoteInName::new, e -> e.id, e -> e.name);
        dropTables("KEY_QUOTE");
    }

    /** The database stores names in lower case, or as written, and another column differs only in case. */
    @Test
    public void testH2NameSettings() {
        Assume.assumeTrue("Tests H2", platform(emf).isH2());
        for (EntityManagerFactory factory : List.of(h2LowerEmf, h2AsWrittenEmf)) {
            inTransaction(factory, em -> em.createNativeQuery("CREATE TABLE KEY_CASE (NAME VARCHAR(255), "
                    + "id BIGINT GENERATED BY DEFAULT AS IDENTITY (START WITH 500) PRIMARY KEY, \"ID\" BIGINT DEFAULT 7)").executeUpdate());
            persistAndFind(factory, OtherCase.class, OtherCase::new, e -> e.id, e -> e.name);
        }
    }

    @Test
    public void testH2ColumnThatDiffersInCase() {
        Assume.assumeTrue("Tests H2", platform(emf).isH2());
        dropTables("KEY_CASE");
        execute("CREATE TABLE KEY_CASE (NAME VARCHAR(255), " + idColumn(500) + ", \"id\" BIGINT DEFAULT 7)");
        persistAndFind(mappedEmf, OtherCase.class, OtherCase::new, e -> e.id, e -> e.name);
        dropTables("KEY_CASE");
    }

    @Test
    public void testH2InLegacyMode() {
        Assume.assumeTrue("Tests H2", platform(emf).isH2());
        inTransaction(h2LegacyEmf, em -> em.createNativeQuery("CREATE TABLE KEY_EXISTING (AUDIT_NO BIGINT DEFAULT 900, "
                + "CREATED_AT TIMESTAMP DEFAULT CURRENT_TIMESTAMP, ID BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY, "
                + "NAME VARCHAR(255))").executeUpdate());
        persistAndFind(h2LegacyEmf, Existing.class, Existing::new, e -> e.id, e -> e.name);
    }

    @Test
    public void testH2InPostgreSQLMode() {
        Assume.assumeTrue("Tests H2", platform(emf).isH2());
        inTransaction(h2PostgresModeEmf, em -> em.createNativeQuery(
                "CREATE TABLE KEY_EXISTING (NAME VARCHAR(255), ID BIGSERIAL PRIMARY KEY)").executeUpdate());
        persistAndFind(h2PostgresModeEmf, Existing.class, Existing::new, e -> e.id, e -> e.name);
    }

    private String idColumn(int start) {
        DatabasePlatform platform = platform(emf);
        return platform.isSQLServer() ? "ID BIGINT IDENTITY(" + start + ", 1) NOT NULL PRIMARY KEY"
                : platform.isMySQL() || platform.isMariaDB() ? "ID BIGINT AUTO_INCREMENT PRIMARY KEY"
                : "ID BIGINT GENERATED BY DEFAULT AS IDENTITY (START WITH " + start + ") NOT NULL PRIMARY KEY";
    }

    private void dropTables(String... tables) {
        for (String table : tables) {
            try {
                execute("DROP TABLE " + table);
            } catch (RuntimeException notThere) {
                // nothing to drop
            }
        }
    }

    private void persistAndFindExisting() {
        persistAndFind(existingEmf, Existing.class, Existing::new, e -> e.id, e -> e.name);
        persistAndFind(existingUnboundEmf, Existing.class, Existing::new, e -> e.id, e -> e.name);
    }

    private void execute(String sql) {
        inTransaction(existingEmf, em -> em.createNativeQuery(sql).executeUpdate());
    }

    private void dropExisting() {
        boolean postgres = platform(emf).isPostgreSQL();
        for (String sql : postgres
                ? new String[] {"DROP VIEW KEY_EXISTING", "DROP TABLE KEY_EXISTING CASCADE", "DROP TABLE KEY_EXISTING_1 CASCADE", "DROP SEQUENCE KEY_AUDIT_SEQ"}
                : new String[] {"DROP TABLE KEY_EXISTING", "DROP SEQUENCE KEY_AUDIT_SEQ"}) {
            try {
                execute(sql);
            } catch (RuntimeException notThere) {
                // nothing to drop
            }
        }
    }

    private void forEachFactory(Consumer<EntityManagerFactory> test) {
        createTriggers();
        test.accept(emf);
        test.accept(unboundEmf);
        test.accept(batchEmf);
    }

    private <T> void persistAndFind(EntityManagerFactory factory, Class<T> type, Function<String, T> create,
            Function<T, Object> id, Function<T, String> name) {
        List<T> entities = new ArrayList<>();
        inTransaction(factory, em -> {
            for (int i = 0; i < 3; i++) {
                T entity = create.apply("name" + i);
                entities.add(entity);
                em.persist(entity);
            }
        });
        factory.getCache().evictAll();
        try (EntityManager em = factory.createEntityManager()) {
            for (T entity : entities) {
                T found = em.find(type, id.apply(entity));
                assertNotNull("No row with id " + id.apply(entity), found);
                assertEquals(name.apply(entity), name.apply(found));
            }
        }
    }

    private void createTriggers() {
        if (platform(emf).isPostgreSQL()) {
            for (String table : new String[] {"\"Key Delimited\"", "KEY_INTEGER", "KEY_ROOT", "KEY_LEAF"}) {
                createTrigger(emf, table);
            }
        }
    }

    // Each row inserted into the table also takes a value from KEY_OTHER_SEQ
    private static void createTrigger(EntityManagerFactory factory, String table) {
        inTransaction(factory, em -> {
            em.createNativeQuery("CREATE SEQUENCE IF NOT EXISTS KEY_OTHER_SEQ START WITH 1000000").executeUpdate();
            em.createNativeQuery("CREATE OR REPLACE FUNCTION key_other() RETURNS trigger LANGUAGE plpgsql AS "
                    + "'BEGIN PERFORM nextval(''key_other_seq''); RETURN NEW; END'").executeUpdate();
            em.createNativeQuery("DROP TRIGGER IF EXISTS key_other_trigger ON " + table).executeUpdate();
            em.createNativeQuery("CREATE TRIGGER key_other_trigger AFTER INSERT ON " + table
                    + " FOR EACH ROW EXECUTE PROCEDURE key_other()").executeUpdate();
        });
    }

    private void assumeDelimitedKeys() {
        DatabasePlatform platform = platform(emf);
        Assume.assumeFalse("The Db2 driver doesn't quote the key column", platform.isDB2() && !platform.isDerby());
    }

    private void assumePostgreSQL() {
        Assume.assumeTrue("Uses PostgreSQL DDL", platform(emf).isPostgreSQL());
    }

    private static DatabasePlatform platform(EntityManagerFactory factory) {
        return factory.unwrap(EntityManagerFactoryImpl.class).getDatabaseSession().getPlatform();
    }

    private static void inTransaction(EntityManagerFactory factory, Consumer<EntityManager> work) {
        try (EntityManager em = factory.createEntityManager()) {
            em.getTransaction().begin();
            try {
                work.accept(em);
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    @Entity(name = "KeyDelimited")
    @Table(name = "\"Key Delimited\"")
    public static class Delimited {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        @Column(name = "\"Order Id\"")
        Long id;

        @Column(name = "\"Name\"")
        String name;

        public Delimited() {
        }

        Delimited(String name) {
            this.name = name;
        }
    }

    @Entity(name = "KeyInteger")
    @Table(name = "KEY_INTEGER")
    public static class IntegerId {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        Integer id;

        String name;

        public IntegerId() {
        }

        IntegerId(String name) {
            this.name = name;
        }
    }

    @Entity(name = "KeyRoot")
    @Table(name = "KEY_ROOT")
    @Inheritance(strategy = InheritanceType.JOINED)
    public static class JoinedRoot {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        Long id;
    }

    @Entity(name = "KeyLeaf")
    @Table(name = "KEY_LEAF")
    public static class JoinedLeaf extends JoinedRoot {
        String leafName;

        public JoinedLeaf() {
        }

        JoinedLeaf(String leafName) {
            this.leafName = leafName;
        }
    }

    @Entity(name = "KeySchema")
    @Table(name = "KEY_IN_SCHEMA", schema = "KEY_SCHEMA")
    public static class Schema {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        Long id;

        String name;

        public Schema() {
        }

        Schema(String name) {
            this.name = name;
        }
    }

    @Entity(name = "KeyReturning")
    @Table(name = "KEY_RETURNING")
    public static class Returning {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        Long id;

        String name;

        @ReturnInsert(returnOnly = true)
        String status;

        public Returning() {
        }

        Returning(String name) {
            this.name = name;
        }
    }

    @Entity(name = "KeyExisting")
    @Table(name = "KEY_EXISTING")
    public static class Existing {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        Long id;

        String name;

        public Existing() {
        }

        Existing(String name) {
            this.name = name;
        }
    }

    @Entity(name = "KeyTwoTables")
    @Table(name = "KEY_TWO_TABLES")
    @SecondaryTable(name = "KEY_TWO_TABLES_DETAIL")
    public static class TwoTables {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        Long id;

        String name;

        @Column(table = "KEY_TWO_TABLES_DETAIL")
        String detail;

        public TwoTables() {
        }

        TwoTables(String name) {
            this.name = name;
            this.detail = name;
        }
    }

    @Entity(name = "KeyHistory")
    @Table(name = "KEY_HISTORY")
    @Customizer(HistoryCustomizer.class)
    public static class History {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        Long id;

        String name;

        Long code = 42L;

        public History() {
        }

        History(String name) {
            this.name = name;
        }
    }

    @Entity(name = "KeyStatementInsert")
    @Table(name = "KEY_STATEMENT")
    @Customizer(StatementCustomizer.class)
    public static class StatementInsert {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        Long id;

        String name;

        Long code = 42L;

        public StatementInsert() {
        }

        StatementInsert(String name) {
            this.name = name;
        }
    }

    @Entity(name = "KeyOtherCase")
    @Table(name = "KEY_CASE")
    public static class OtherCase {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        @Column(name = "id")
        Long id;

        String name;

        public OtherCase() {
        }

        OtherCase(String name) {
            this.name = name;
        }
    }

    @Entity(name = "KeyReplicated")
    @Table(name = "KEY_REPLICATED")
    @ReplicationPartitioning(name = "keyReplication", connectionPools = {"default", "second"})
    @Partitioned("keyReplication")
    public static class Replicated {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        Long id;

        String name;

        public Replicated() {
        }
    }

    @Entity(name = "KeyPlaced")
    @Table(name = "KEY_PLACED")
    public static class Placed {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        Long id;

        String name;

        Integer region;

        public Placed() {
        }

        Placed(String name, int region) {
            this.name = name;
            this.region = region;
        }
    }

    @Entity(name = "KeyBackticks")
    @Table(name = "KEY_BACKTICKS")
    public static class Backticks {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        @Column(name = "`My_Id`")
        Long id;

        String name;

        public Backticks() {
        }

        Backticks(String name) {
            this.name = name;
        }
    }

    @Entity(name = "KeyQuoteInName")
    @Table(name = "KEY_QUOTE")
    public static class QuoteInName {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        @Column(name = "\"Id\"\"No\"")
        Long id;

        String name;

        public QuoteInName() {
        }

        QuoteInName(String name) {
            this.name = name;
        }
    }

    @Entity(name = "KeyNonAscii")
    @Table(name = "KEY_NON_ASCII")
    public static class NonAscii {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        @Column(name = "\u00dcBER_ID")
        Long id;

        String name;

        public NonAscii() {
        }

        NonAscii(String name) {
            this.name = name;
        }
    }

    @Entity(name = "KeyOwner")
    @Table(name = "KEY_OWNER")
    @SecondaryTable(name = "KEY_DETAIL", pkJoinColumns = @PrimaryKeyJoinColumn(name = "OWNER_ID"))
    public static class Owner {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        Long id;

        String name;

        @Column(table = "KEY_DETAIL")
        String detail;

        public Owner() {
        }

        Owner(String name) {
            this.name = name;
            this.detail = name;
        }
    }

    @Entity(name = "KeyDetail")
    @Table(name = "KEY_DETAIL")
    public static class Detail {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        Long id;

        String detail;

        @Column(name = "OWNER_ID")
        Long ownerId = 1L;

        public Detail() {
        }

        Detail(String detail) {
            this.detail = detail;
        }
    }

    public static class HistoryCustomizer implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            HistoryPolicy policy = new HistoryPolicy();
            policy.addHistoryTableName("KEY_HISTORY", "KEY_HISTORY_H");
            policy.addStartFieldName("ROW_START");
            policy.addEndFieldName("ROW_END");
            descriptor.setHistoryPolicy(policy);
        }
    }

    public static class StatementCustomizer implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            SQLInsertStatement statement = new SQLInsertStatement();
            statement.setTable(new DatabaseTable("KEY_STATEMENT"));
            InsertObjectQuery query = new InsertObjectQuery();
            query.setSQLStatement(statement);
            descriptor.getQueryManager().setInsertQuery(query);
        }
    }

    /** Adds a pool that uses another schema of the PostgreSQL database. */
    public static class SecondPool implements SessionCustomizer {
        @Override
        public void customize(Session session) {
            // the platform isn't detected yet
            String url = ((DatabaseLogin) session.getLogin()).getConnectionString();
            String second = null;
            if (url.startsWith("jdbc:postgresql:")) {
                second = url + (url.contains("?") ? "&" : "?") + "currentSchema=key_second";
            } else if (url.startsWith("jdbc:h2:")) {
                second = url + ";INIT=CREATE SCHEMA IF NOT EXISTS key_second\\;SET SCHEMA key_second";
            } else if (url.startsWith("jdbc:db2:")) {
                second = url + (url.indexOf(':', url.lastIndexOf('/')) < 0 ? ":" : "") + "currentSchema=KEY_SECOND;";
            } else if (url.startsWith("jdbc:mysql:") || url.startsWith("jdbc:mariadb:")) {
                int name = url.lastIndexOf('/') + 1;
                int options = url.indexOf('?', name);
                second = url.substring(0, name) + "key_second?createDatabaseIfNotExist=true"
                        + (options < 0 ? "" : "&" + url.substring(options + 1));
            }
            if (second != null) {
                DatabaseLogin login = (DatabaseLogin) session.getLogin().clone();
                login.setConnectionString(second);
                ((ServerSession) session).addConnectionPool("second", login, 1, 1);
            }
        }
    }

    /** Records each INSERT that EclipseLink prepares. */
    public static class RecordInserts implements SessionCustomizer {
        @Override
        public void customize(Session session) {
            DatasourceLogin login = (DatasourceLogin) session.getLogin();
            login.setConnector(record(Connector.class, login.getConnector()));
        }

        private static <T> T record(Class<T> type, T target) {
            return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) -> {
                Object result = invoke(method, target, args);
                if (method.getName().equals("prepareStatement") && ((String) args[0]).startsWith("INSERT")) {
                    INSERTS.add((PreparedStatement) result);
                }
                return result instanceof Connection connection && method.getName().equals("connect")
                        ? record(Connection.class, connection) : result;
            }));
        }

        private static Object invoke(Method method, Object target, Object[] args) throws Throwable {
            try {
                return method.invoke(target, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }
    }
}
