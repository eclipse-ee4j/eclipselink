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
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.function.Function;

import jakarta.persistence.CacheRetrieveMode;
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
import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.descriptors.partitioning.HashPartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.PartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.PinnedPartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.RangePartition;
import org.eclipse.persistence.descriptors.partitioning.RangePartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.ReplicationPartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.RoundRobinPartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.ValuePartitioningPolicy;
import org.eclipse.persistence.history.HistoryPolicy;
import org.eclipse.persistence.internal.databaseaccess.DatabaseCall;
import org.eclipse.persistence.internal.expressions.SQLInsertStatement;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.internal.jpa.EntityManagerFactoryImpl;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.platform.database.DatabasePlatform;
import org.eclipse.persistence.queries.InsertObjectQuery;
import org.eclipse.persistence.sequencing.NativeSequence;
import org.eclipse.persistence.sessions.Connector;
import org.eclipse.persistence.sessions.DatabaseSession;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatasourceLogin;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.SessionCustomizer;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.eclipse.persistence.sessions.UnitOfWork;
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

    @Emf(name = "generatedKeyExisting", createTables = DDLGen.NONE, classes = {Existing.class, NonAscii.class, Backticks.class, QuoteInName.class, DoubledBacktick.class, Star.class})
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
            classes = {History.class, StatementInsert.class, Owner.class, Detail.class, OtherCase.class,
                    AltKeyFirst.class, AltKeyPrimary.class}, properties = {
            @Property(name = "eclipselink.jdbc.cache-statements", value = "true"),
            @Property(name = "eclipselink.jdbc.exclusive-connection.mode", value = "Always")})
    private EntityManagerFactory mappedEmf;

    @Emf(name = "generatedKeyReplicated", createTables = DDLGen.NONE, classes = {Replicated.class, ReplicatedReversed.class, Placed.class}, properties = {
            @Property(name = "eclipselink.jdbc.cache-statements", value = "true"),
            @Property(name = "eclipselink.session.customizer", value = "org.eclipse.persistence.jpa.test.sequence.TestIdentityGeneratedKey$SecondPool")})
    private EntityManagerFactory replicatedEmf;

    @Emf(name = "generatedKeyConfiguredPool", createTables = DDLGen.NONE, classes = {Replicated.class, ReplicatedReversed.class}, properties = {
            @Property(name = "eclipselink.jdbc.cache-statements", value = "true"),
            @Property(name = "eclipselink.cache.shared.default", value = "false"),
            @Property(name = "eclipselink.session.customizer", value = "org.eclipse.persistence.jpa.test.sequence.TestIdentityGeneratedKey$SecondPoolAsDefault")})
    private EntityManagerFactory configuredPoolEmf;

    @Emf(name = "generatedKeyStarCached", createTables = DDLGen.NONE, classes = {Star.class}, properties = {
            @Property(name = "eclipselink.jdbc.cache-statements", value = "true"),
            @Property(name = "eclipselink.connection-pool.default.min", value = "1"),
            @Property(name = "eclipselink.connection-pool.default.max", value = "1")})
    private EntityManagerFactory starCachedEmf;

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

    @Emf(name = "generatedKeyH2Lower", createTables = DDLGen.NONE, classes = {OtherCase.class, Backticks.class, DoubledBacktick.class}, properties = {
            @Property(name = "jakarta.persistence.jdbc.driver", value = "org.h2.Driver"),
            @Property(name = "jakarta.persistence.jdbc.url", value = "jdbc:h2:mem:keylower;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"),
            @Property(name = "jakarta.persistence.jdbc.user", value = "sa"),
            @Property(name = "jakarta.persistence.jdbc.password", value = "")})
    private EntityManagerFactory h2LowerEmf;

    @Emf(name = "generatedKeyH2AsWritten", createTables = DDLGen.NONE, classes = {OtherCase.class, Backticks.class, DoubledBacktick.class}, properties = {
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

    @Emf(name = "generatedKeyH2SqlServerMode", createTables = DDLGen.NONE, classes = {Brackets.class}, properties = {
            @Property(name = "jakarta.persistence.jdbc.driver", value = "org.h2.Driver"),
            @Property(name = "jakarta.persistence.jdbc.url", value = "jdbc:h2:mem:keymssql;MODE=MSSQLServer;DB_CLOSE_DELAY=-1"),
            @Property(name = "jakarta.persistence.jdbc.user", value = "sa"),
            @Property(name = "jakarta.persistence.jdbc.password", value = "")})
    private EntityManagerFactory h2SqlServerModeEmf;

    @Emf(name = "generatedKeyHistory", createTables = DDLGen.NONE, classes = {History.class, HistoryRoot.class, HistoryLeaf.class, HistoryBothRoot.class, HistoryBothLeaf.class, HistorySecondary.class}, properties = {
            @Property(name = "eclipselink.jdbc.cache-statements", value = "true")})
    private EntityManagerFactory historyEmf;

    @Emf(name = "generatedKeyHistoryUncached", createTables = DDLGen.NONE, classes = {History.class, HistoryRoot.class, HistoryLeaf.class, HistoryBothRoot.class, HistoryBothLeaf.class, HistorySecondary.class}, properties = {
            @Property(name = "eclipselink.jdbc.cache-statements", value = "false")})
    private EntityManagerFactory historyUncachedEmf;

    @Emf(name = "generatedKeyHistoryUnbound", createTables = DDLGen.NONE, classes = {History.class, HistoryRoot.class, HistoryLeaf.class, HistoryBothRoot.class, HistoryBothLeaf.class, HistorySecondary.class}, properties = {
            @Property(name = "eclipselink.jdbc.bind-parameters", value = "false")})
    private EntityManagerFactory historyUnboundEmf;

    @Emf(name = "generatedKeyHistoryBatch", createTables = DDLGen.NONE, classes = {History.class, HistoryRoot.class, HistoryLeaf.class, HistoryBothRoot.class, HistoryBothLeaf.class, HistorySecondary.class}, properties = {
            @Property(name = "eclipselink.jdbc.batch-writing", value = "JDBC"),
            @Property(name = "eclipselink.jdbc.cache-statements", value = "true")})
    private EntityManagerFactory historyBatchEmf;

    private static final List<PreparedStatement> INSERTS = new CopyOnWriteArrayList<>();
    private static final List<ResultSet> KEYS = new CopyOnWriteArrayList<>();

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
        createSentinel("KEY_SCHEMA");
        inTransaction(postgresEmf, em -> {
            em.createNativeQuery("DROP TABLE IF EXISTS KEY_SCHEMA.KEY_IN_SCHEMA").executeUpdate();
            em.createNativeQuery("CREATE TABLE KEY_SCHEMA.KEY_IN_SCHEMA (NAME VARCHAR(255), "
                    + "ID BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY)").executeUpdate();
        });
        try {
            createTrigger(postgresEmf, "KEY_SCHEMA.KEY_IN_SCHEMA");
            persistAndFind(postgresEmf, Schema.class, Schema::new, e -> e.id, e -> e.name);
        } finally {
            inTransaction(postgresEmf, em -> em.createNativeQuery("DROP TABLE KEY_SCHEMA.KEY_IN_SCHEMA").executeUpdate());
        }
        assertSentinelKept("KEY_SCHEMA");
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
        String timestamp = platform.isMySQL() || platform.isMariaDB() ? "DATETIME(6)" : platform.isSQLServer() ? "DATETIME2" : "TIMESTAMP";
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
        dropTables("KEY_REPLICATED");
        createSentinel("key_second");
        execute("DROP TABLE IF EXISTS key_second.KEY_REPLICATED");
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
        execute("DROP TABLE key_second.KEY_REPLICATED");
        dropTables("KEY_REPLICATED");
        assertSentinelKept("key_second");
    }

    /**
     * The default pool is second in the policy. The entity has the id of its row in the default pool, which is
     * where a read goes. That pool has an unrelated row with the id of the row in the other pool.
     */
    @Test
    public void testReplicationWithDefaultPoolSecond() {
        assumePostgreSQL();
        dropTables("KEY_REPLICATED_2");
        createSentinel("key_second");
        execute("DROP TABLE IF EXISTS key_second.KEY_REPLICATED_2");
        execute("CREATE TABLE KEY_REPLICATED_2 (NAME VARCHAR(255), " + idColumn(1) + ")");
        execute("CREATE TABLE key_second.KEY_REPLICATED_2 (NAME VARCHAR(255), " + idColumn(1000) + ")");
        execute("INSERT INTO KEY_REPLICATED_2 (ID, NAME) VALUES (1000, 'unrelated'), (1001, 'unrelated')");
        for (int i = 0; i < 2; i++) {
            ReplicatedReversed entity = new ReplicatedReversed();
            entity.name = "row" + i;
            inTransaction(replicatedEmf, em -> em.persist(entity));
            assertEquals(List.of(1L + i), nativeList("SELECT ID FROM KEY_REPLICATED_2 WHERE NAME = '" + entity.name + "'"));
            assertEquals(List.of(1000L + i), nativeList("SELECT ID FROM key_second.KEY_REPLICATED_2 WHERE NAME = '"
                    + entity.name + "'"));
            assertEquals(Long.valueOf(1L + i), entity.id);
            try (EntityManager em = replicatedEmf.createEntityManager()) {
                ReplicatedReversed found = em.find(ReplicatedReversed.class, entity.id,
                        Map.of("jakarta.persistence.cache.retrieveMode", CacheRetrieveMode.BYPASS));
                assertEquals(entity.name, found.name);
            }
        }
        execute("DROP TABLE key_second.KEY_REPLICATED_2");
        dropTables("KEY_REPLICATED_2");
        assertSentinelKept("key_second");
    }

    /**
     * A descriptor built in code gives the id column with its quotes, so the field is not marked as delimited.
     * The driver gets the name without the quotes, in its case. A column with the name in upper case has a default.
     */
    @Test
    public void testQuotedNameInCodedDescriptor() {
        DatabasePlatform platform = platform(emf);
        Assume.assumeTrue("Tests H2 and PostgreSQL", platform.isH2() || platform.isPostgreSQL());
        for (boolean cached : new boolean[] {false, true}) {
            for (String column : new String[] {"\"My_Id\"", "\"My\"\"Id\""}) {
                dropTables("KEY_CODED");
                execute("CREATE TABLE KEY_CODED (MY_ID BIGINT DEFAULT 7, NAME VARCHAR(255), " + column
                        + " BIGINT GENERATED BY DEFAULT AS IDENTITY (START WITH 500) NOT NULL PRIMARY KEY)");
                DatabaseSession session = codedSession(column, cached);
                try {
                    for (int i = 0; i < 2; i++) {
                        Coded entity = new Coded("name" + i);
                        UnitOfWork uow = session.acquireUnitOfWork();
                        uow.registerNewObject(entity);
                        uow.commit();
                        assertEquals(column + ", cached " + cached, Long.valueOf(500L + i), entity.id);
                        assertEquals(List.of(entity.name), nativeList("SELECT NAME FROM KEY_CODED WHERE " + column + " = " + entity.id));
                    }
                } finally {
                    session.logout();
                }
            }
        }
        dropTables("KEY_CODED");
    }

    /**
     * A listener fails after the INSERT. The transaction rolls back, and the statement and its generated keys are
     * closed: the query never got to read them. Without the failure they are closed once, by the query.
     */
    @Test
    public void testListenerFailsAfterInsert() throws Exception {
        DatabasePlatform platform = platform(emf);
        Assume.assumeFalse("Oracle uses a sequence object", platform.isOracle());
        dropTables("KEY_CODED");
        execute("CREATE TABLE KEY_CODED (NAME VARCHAR(255), " + idColumn(500) + ")");
        for (boolean cached : new boolean[] {false, true}) {
            Throwable[] fail = {null};
            SessionEventAdapter listener = new SessionEventAdapter() {
                @Override
                public void postExecuteCall(SessionEvent event) {
                    if (fail[0] != null && event.getCall() instanceof DatabaseCall call && call.getSQLString().startsWith("INSERT")) {
                        if (fail[0] instanceof Error error) {
                            throw error;
                        }
                        throw (RuntimeException) fail[0];
                    }
                }
            };
            DatabaseSession session = codedSession("ID", cached);
            session.getEventManager().addListener(listener);
            try {
                // a good insert after each failure
                Throwable[] steps = {null, new IllegalStateException("listener failed"), null,
                        new AssertionError("listener failed"), null};
                for (int step = 0; step < steps.length; step++) {
                    boolean failing = steps[step] != null;
                    INSERTS.clear();
                    KEYS.clear();
                    fail[0] = steps[step];
                    Coded entity = new Coded("listener" + step + cached);
                    UnitOfWork uow = session.acquireUnitOfWork();
                    uow.registerNewObject(entity);
                    Throwable failure = null;
                    try {
                        uow.commit();
                    } catch (RuntimeException | Error e) {
                        failure = e;
                    }
                    // the unit of work rolls back only after an exception, not after an Error
                    while (session.isInTransaction()) {
                        session.rollbackTransaction();
                    }
                    String label = "step " + step + " " + steps[step] + ", cached " + cached;
                    if (failing) {
                        assertNotNull(label, failure);
                        Throwable cause = failure;
                        while (cause != null && cause != steps[step]) {
                            cause = cause.getCause();
                        }
                        assertNotNull(label + ": " + failure, cause);
                        assertEquals(label, 0L, number("SELECT COUNT(*) FROM KEY_CODED WHERE NAME = '" + entity.name + "'"));
                    } else {
                        if (failure != null) {
                            throw new AssertionError(label, failure);
                        }
                        assertEquals(label, 1L, number("SELECT COUNT(*) FROM KEY_CODED WHERE NAME = '" + entity.name + "'"));
                    }
                    if (!cached) {
                        assertFalse(label, INSERTS.isEmpty());
                        for (PreparedStatement insert : INSERTS) {
                            assertTrue(label + ": an INSERT statement was left open", insert.isClosed());
                        }
                    }
                    if (platform.supportsReturnGeneratedKeys()) {
                        assertFalse(label, KEYS.isEmpty());
                    }
                    for (ResultSet keys : KEYS) {
                        assertTrue(label + ": generated keys were left open", keys.isClosed());
                    }
                }
            } finally {
                session.logout();
            }
        }
        dropTables("KEY_CODED");
    }

    /**
     * The PostgreSQL driver takes a requested name that starts with * for RETURNING *, and returns the whole row.
     * The first column has a default.
     */
    @Test
    public void testIdColumnStartingWithStar() {
        DatabasePlatform platform = platform(emf);
        Assume.assumeTrue("Tests H2 and PostgreSQL", platform.isH2() || platform.isPostgreSQL());
        dropTables("KEY_STAR");
        execute("CREATE TABLE KEY_STAR (CODE BIGINT DEFAULT 7, NAME VARCHAR(255), "
                + "\"*Id\" BIGINT GENERATED BY DEFAULT AS IDENTITY (START WITH 500) NOT NULL PRIMARY KEY)");
        Star entity = new Star("first");
        inTransaction(existingEmf, em -> em.persist(entity));
        assertEquals(Long.valueOf(500), entity.id);
        persistAndFind(existingEmf, Star.class, Star::new, e -> e.id, e -> e.name);
        dropTables("KEY_STAR");
    }

    /**
     * The default connection policy and the read pool use the second pool. The entity has the id of its row there,
     * in both orders of the replication. That pool has unrelated rows with the ids of the default pool.
     */
    @Test
    public void testReplicationWithConfiguredPool() {
        assumePostgreSQL();
        createSentinel("key_second");
        for (String table : new String[] {"KEY_REPLICATED", "KEY_REPLICATED_2"}) {
            dropTables(table);
            execute("DROP TABLE IF EXISTS key_second." + table);
            execute("CREATE TABLE " + table + " (NAME VARCHAR(255), " + idColumn(1) + ")");
            execute("CREATE TABLE key_second." + table + " (NAME VARCHAR(255), " + idColumn(1000) + ")");
            execute("INSERT INTO key_second." + table + " (ID, NAME) VALUES (1, 'unrelated'), (2, 'unrelated')");
        }
        for (int i = 0; i < 2; i++) {
            Replicated first = new Replicated();
            first.name = "default first " + i;
            ReplicatedReversed second = new ReplicatedReversed();
            second.name = "second first " + i;
            inTransaction(configuredPoolEmf, em -> {
                em.persist(first);
                em.persist(second);
            });
            assertEquals(List.of(1L + i), nativeList("SELECT ID FROM KEY_REPLICATED WHERE NAME = '" + first.name + "'"));
            assertEquals(List.of(1000L + i), nativeList("SELECT ID FROM key_second.KEY_REPLICATED WHERE NAME = '" + first.name + "'"));
            assertEquals(List.of(1L + i), nativeList("SELECT ID FROM KEY_REPLICATED_2 WHERE NAME = '" + second.name + "'"));
            assertEquals(List.of(1000L + i), nativeList("SELECT ID FROM key_second.KEY_REPLICATED_2 WHERE NAME = '" + second.name + "'"));
            assertEquals(Long.valueOf(1000L + i), first.id);
            assertEquals(Long.valueOf(1000L + i), second.id);
            try (EntityManager em = configuredPoolEmf.createEntityManager()) {
                assertEquals(first.name, em.find(Replicated.class, first.id).name);
                assertEquals(second.name, em.find(ReplicatedReversed.class, second.id).name);
            }
        }
        for (String table : new String[] {"KEY_REPLICATED", "KEY_REPLICATED_2"}) {
            execute("DROP TABLE key_second." + table);
            dropTables(table);
        }
        assertSentinelKept("key_second");
    }

    /**
     * The second insert reuses the cached statement of the first one, on the one connection of the pool. The driver
     * returns the whole row, so the call must know the requested column also when the statement comes from the cache.
     * Two inserts in one transaction, with a flush between them, and then one in each of two transactions.
     */
    @Test
    public void testIdColumnStartingWithStarCached() {
        DatabasePlatform platform = platform(emf);
        Assume.assumeTrue("Tests H2 and PostgreSQL", platform.isH2() || platform.isPostgreSQL());
        dropTables("KEY_STAR");
        execute("CREATE TABLE KEY_STAR (CODE BIGINT DEFAULT 7, NAME VARCHAR(255), "
                + "\"*Id\" BIGINT GENERATED BY DEFAULT AS IDENTITY (START WITH 500) NOT NULL PRIMARY KEY)");
        List<Star> stars = new ArrayList<>();
        inTransaction(starCachedEmf, em -> {
            for (int i = 0; i < 2; i++) {
                Star star = new Star("flushed" + i);
                stars.add(star);
                em.persist(star);
                em.flush();
            }
        });
        for (int i = 0; i < 2; i++) {
            Star star = new Star("committed" + i);
            stars.add(star);
            inTransaction(starCachedEmf, em -> em.persist(star));
        }
        for (int i = 0; i < stars.size(); i++) {
            Star star = stars.get(i);
            assertEquals(star.name, Long.valueOf(500L + i), star.id);
            assertEquals(List.of(star.name), nativeList("SELECT NAME FROM KEY_STAR WHERE \"*Id\" = " + star.id));
        }
        dropTables("KEY_STAR");
    }

    /** A session with one descriptor built in code, for KEY_CODED, with an IDENTITY id in the given column. */
    private DatabaseSession codedSession(String idColumn, boolean cached) {
        DatabaseLogin login = (DatabaseLogin) emf.unwrap(EntityManagerFactoryImpl.class).getDatabaseSession().getLogin().clone();
        login.setConnector(RecordInserts.record(Connector.class, (Connector) login.getConnector().clone()));
        login.setShouldCacheAllStatements(cached);
        login.addSequence(new NativeSequence("KEY_CODED_SEQ", 1, true));
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(Coded.class);
        descriptor.setTableName("KEY_CODED");
        descriptor.addPrimaryKeyFieldName(idColumn);
        descriptor.addDirectMapping("id", idColumn);
        descriptor.addDirectMapping("name", "NAME");
        descriptor.setSequenceNumberFieldName(idColumn);
        descriptor.setSequenceNumberName("KEY_CODED_SEQ");
        Project project = new Project(login);
        project.addDescriptor(descriptor);
        DatabaseSession session = project.createDatabaseSession();
        session.setLogLevel(SessionLog.WARNING);
        session.login();
        return session;
    }

    /** The tests use fixed schema names. A table that something else keeps there, and its row, must survive them. */
    private void createSentinel(String schema) {
        execute("CREATE SCHEMA IF NOT EXISTS " + schema);
        execute("DROP TABLE IF EXISTS " + schema + ".KEY_SENTINEL");
        execute("CREATE TABLE " + schema + ".KEY_SENTINEL (NAME VARCHAR(20))");
        execute("INSERT INTO " + schema + ".KEY_SENTINEL (NAME) VALUES ('kept')");
    }

    private void assertSentinelKept(String schema) {
        try (EntityManager em = existingEmf.createEntityManager()) {
            assertEquals(List.of("kept"), em.createNativeQuery("SELECT NAME FROM " + schema + ".KEY_SENTINEL").getResultList());
        }
        execute("DROP TABLE " + schema + ".KEY_SENTINEL");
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

    /**
     * HistoryPolicy inserts the history rows with the same query, through another mechanism. A key that the database
     * generates for a history table must not become the id of the object, and a history table needs no column with the
     * name of the id. Each shape runs with cached, uncached, unbound and batched statements, and is then updated.
     * A row with id 700 must keep its name: a history key of 700 would make the entity, and its child rows, use it.
     */
    @Test
    public void testHistoryTablesWithTheirOwnKeys() {
        DatabasePlatform platform = platform(emf);
        Assume.assumeFalse("Oracle uses a sequence object", platform.isOracle());
        List<String> failures = new ArrayList<>();
        for (EntityManagerFactory factory : List.of(historyEmf, historyUncachedEmf, historyUnboundEmf, historyBatchEmf)) {
            String unit = factory.unwrap(EntityManagerFactoryImpl.class).getDatabaseSession().getName();
            unit = unit.substring(unit.lastIndexOf('_') + 1);
            for (boolean ownKeys : new boolean[] {false, true}) {
                String label = unit + (ownKeys ? " with" : " without") + " history keys";
                createHistoryTables(ownKeys);
                List<Runnable> shapes = List.of(
                        () -> checkHistory(factory, label, "KEY_HISTORY", History::new, e -> e.id, History::rename, History.class,
                                new String[][] {{"KEY_HISTORY_H", "ID", "NAME"}}, null),
                        () -> checkHistory(factory, label, "KEY_HROOT", HistoryLeaf::new, e -> e.id, HistoryLeaf::rename,
                                HistoryLeaf.class, new String[][] {{"KEY_HLEAF_H", "PARENT_ID", "DETAIL"}},
                                new String[] {"KEY_HLEAF", "PARENT_ID", "DETAIL"}),
                        () -> checkHistory(factory, label, "KEY_HBROOT", HistoryBothLeaf::new, e -> e.id, HistoryBothLeaf::rename,
                                HistoryBothLeaf.class, new String[][] {{"KEY_HBROOT_H", "ID", "NAME"}, {"KEY_HBLEAF_H", "PARENT_ID", "DETAIL"}},
                                new String[] {"KEY_HBLEAF", "PARENT_ID", "DETAIL"}),
                        () -> checkHistory(factory, label, "KEY_HSEC", HistorySecondary::new, e -> e.id, HistorySecondary::rename,
                                HistorySecondary.class, new String[][] {{"KEY_HSEC_H", "ID", "NAME"}, {"KEY_HSEC_D_H", "ID", "DETAIL"}},
                                new String[] {"KEY_HSEC_D", "ID", "DETAIL"}));
                for (Runnable shape : shapes) {
                    try {
                        shape.run();
                    } catch (RuntimeException | AssertionError failed) {
                        failures.add(failed.getMessage());
                    }
                }
            }
        }
        dropHistoryTables();
        assertTrue(String.join("\n", failures), failures.isEmpty());
    }

    /**
     * Persist three entities, check every row that has the id, then update each one. Tables: the root table, then
     * for each history table its name, id column and a column that has the name; then the other table of the entity.
     */
    private <T> void checkHistory(EntityManagerFactory factory, String label, String rootTable, Function<String, T> create,
            Function<T, Long> id, java.util.function.BiConsumer<T, String> rename, Class<T> type, String[][] histories,
            String[] other) {
        try {
            checkHistoryRows(factory, label, rootTable, create, id, rename, type, histories, other);
        } catch (RuntimeException failed) {
            Throwable cause = failed;
            while (cause.getCause() != null && cause.getCause() != cause) {
                cause = cause.getCause();
            }
            throw new AssertionError(label + ", " + rootTable + ": " + cause, failed);
        } catch (AssertionError failed) {
            throw new AssertionError(label + ", " + rootTable + ": " + failed.getMessage(), failed);
        }
    }

    private <T> void checkHistoryRows(EntityManagerFactory factory, String label, String rootTable, Function<String, T> create,
            Function<T, Long> id, java.util.function.BiConsumer<T, String> rename, Class<T> type, String[][] histories,
            String[] other) {
        List<T> entities = new ArrayList<>();
        List<String> names = new ArrayList<>();
        inTransaction(factory, em -> {
            for (int i = 0; i < 3; i++) {
                String name = rootTable + "_" + names.size();
                T entity = create.apply(name);
                names.add(name);
                entities.add(entity);
                em.persist(entity);
            }
        });
        for (int i = 0; i < entities.size(); i++) {
            long rowId = number("SELECT ID FROM " + rootTable + " WHERE NAME = '" + names.get(i) + "'");
            assertEquals(label + ": id of " + rootTable, rowId, id.apply(entities.get(i)).longValue());
            if (other != null) {
                assertEquals(label + ": id in " + other[0], rowId,
                        number("SELECT " + other[1] + " FROM " + other[0] + " WHERE " + other[2] + " = '" + names.get(i) + "'"));
            }
            for (String[] history : histories) {
                assertEquals(label + ": id in " + history[0], rowId,
                        number("SELECT " + history[1] + " FROM " + history[0] + " WHERE " + history[2] + " = '" + names.get(i) + "'"));
            }
        }
        factory.getCache().evictAll();
        inTransaction(factory, em -> {
            for (int i = 0; i < entities.size(); i++) {
                rename.accept(em.find(type, id.apply(entities.get(i))), names.get(i) + "u");
            }
        });
        for (int i = 0; i < entities.size(); i++) {
            long rowId = id.apply(entities.get(i));
            assertEquals(label + ": updated row of " + rootTable, rowId,
                    number("SELECT ID FROM " + rootTable + " WHERE NAME = '" + names.get(i) + "u'"));
            for (String[] history : histories) {
                assertEquals(label + ": versions in " + history[0], 2,
                        number("SELECT COUNT(*) FROM " + history[0] + " WHERE " + history[1] + " = " + rowId));
            }
        }
        assertEquals(label + ": row 700 of " + rootTable, List.of("sentinel"),
                nativeList("SELECT NAME FROM " + rootTable + " WHERE ID = 700"));
    }

    private void createHistoryTables(boolean ownKeys) {
        DatabasePlatform platform = platform(emf);
        String timestamp = platform.isMySQL() || platform.isMariaDB() ? "DATETIME(6)" : platform.isSQLServer() ? "DATETIME2" : "TIMESTAMP";
        String period = ", ROW_START " + timestamp + ", ROW_END " + timestamp;
        // a history table with its own IDENTITY starts at 700, the id of a row that must keep its name
        String key = ownKeys ? ", " + idColumn(700).replaceFirst("ID ", "AUDIT_ID ") : "";
        String options = ownKeys && (platform.isMySQL() || platform.isMariaDB()) ? " AUTO_INCREMENT = 700" : "";
        dropHistoryTables();
        execute("CREATE TABLE KEY_HISTORY (CODE BIGINT, NAME VARCHAR(255), " + idColumn(500) + ")");
        execute("CREATE TABLE KEY_HISTORY_H (CODE BIGINT, NAME VARCHAR(255), ID BIGINT" + period + key + ")" + options);
        execute("CREATE TABLE KEY_HROOT (NAME VARCHAR(255), DTYPE VARCHAR(31), " + idColumn(500) + ")");
        execute("CREATE TABLE KEY_HLEAF (PARENT_ID BIGINT NOT NULL PRIMARY KEY REFERENCES KEY_HROOT (ID), DETAIL VARCHAR(255))");
        // as in the review: the history table of the child has an IDENTITY with the name of the id, and no PARENT_ID key
        execute("CREATE TABLE KEY_HLEAF_H (PARENT_ID BIGINT, DETAIL VARCHAR(255)" + period
                + (ownKeys ? ", " + idColumn(700) : "") + ")" + options);
        execute("CREATE TABLE KEY_HBROOT (NAME VARCHAR(255), DTYPE VARCHAR(31), " + idColumn(500) + ")");
        execute("CREATE TABLE KEY_HBLEAF (PARENT_ID BIGINT NOT NULL PRIMARY KEY REFERENCES KEY_HBROOT (ID), DETAIL VARCHAR(255))");
        execute("CREATE TABLE KEY_HBROOT_H (NAME VARCHAR(255), DTYPE VARCHAR(31), ID BIGINT" + period + key + ")" + options);
        execute("CREATE TABLE KEY_HBLEAF_H (PARENT_ID BIGINT, DETAIL VARCHAR(255)" + period + key + ")" + options);
        execute("CREATE TABLE KEY_HSEC (NAME VARCHAR(255), " + idColumn(500) + ")");
        execute("CREATE TABLE KEY_HSEC_D (ID BIGINT NOT NULL PRIMARY KEY REFERENCES KEY_HSEC (ID), DETAIL VARCHAR(255))");
        execute("CREATE TABLE KEY_HSEC_H (NAME VARCHAR(255), ID BIGINT" + period + key + ")" + options);
        execute("CREATE TABLE KEY_HSEC_D_H (ID BIGINT, DETAIL VARCHAR(255)" + period + key + ")" + options);
        insertWithId("KEY_HISTORY", "INSERT INTO KEY_HISTORY (ID, NAME) VALUES (700, 'sentinel')");
        insertWithId("KEY_HROOT", "INSERT INTO KEY_HROOT (ID, NAME, DTYPE) VALUES (700, 'sentinel', 'KeyHistoryRoot')");
        insertWithId("KEY_HBROOT", "INSERT INTO KEY_HBROOT (ID, NAME, DTYPE) VALUES (700, 'sentinel', 'KeyHistoryBothRoot')");
        insertWithId("KEY_HSEC", "INSERT INTO KEY_HSEC (ID, NAME) VALUES (700, 'sentinel')");
    }

    private void dropHistoryTables() {
        dropTables("KEY_HISTORY", "KEY_HISTORY_H", "KEY_HLEAF", "KEY_HROOT", "KEY_HLEAF_H", "KEY_HBLEAF", "KEY_HBROOT",
                "KEY_HBROOT_H", "KEY_HBLEAF_H", "KEY_HSEC_D", "KEY_HSEC", "KEY_HSEC_H", "KEY_HSEC_D_H");
    }

    private void insertWithId(String table, String insert) {
        execute(platform(emf).isSQLServer() ? "SET IDENTITY_INSERT " + table + " ON; " + insert + "; SET IDENTITY_INSERT "
                + table + " OFF" : insert);
    }

    /**
     * Two descriptors map one table with the same INSERT, but have another id column. With cached statements, the
     * second must not get the statement that asks the database for the column of the first.
     */
    @Test
    public void testSameSqlWithOtherKeyColumn() {
        DatabasePlatform platform = platform(emf);
        Assume.assumeFalse("Oracle uses a sequence object", platform.isOracle());
        // only H2 and PostgreSQL ask for the column by name, so only there the other column can be the key
        boolean byName = platform.isH2() || platform.isPostgreSQL();
        dropTables("KEY_ALT");
        try {
            execute("DROP SEQUENCE KEY_ALT_SEQ");
        } catch (RuntimeException notThere) {
            // nothing to drop
        }
        String alternate = "0";
        if (byName || platform.isSQLServer()) {
            execute("CREATE SEQUENCE KEY_ALT_SEQ START WITH 10001");
            alternate = platform.isPostgreSQL() ? "nextval('key_alt_seq')" : "(NEXT VALUE FOR KEY_ALT_SEQ)";
        }
        execute("CREATE TABLE KEY_ALT (NAME VARCHAR(255), " + idColumn(1) + ", ALT_ID BIGINT DEFAULT " + alternate + ")");
        List<AltKeyFirst> firsts = new ArrayList<>();
        List<AltKeyPrimary> primaries = new ArrayList<>();
        for (boolean firstBeforePrimary : new boolean[] {true, false}) {
            inTransaction(mappedEmf, em -> {
                for (int i = 0; i < 2; i++) {
                    AltKeyFirst first = new AltKeyFirst("first" + firsts.size());
                    AltKeyPrimary primary = new AltKeyPrimary("primary" + primaries.size());
                    firsts.add(first);
                    primaries.add(primary);
                    em.persist(firstBeforePrimary ? first : primary);
                    em.flush();
                    em.persist(firstBeforePrimary ? primary : first);
                    em.flush();
                }
            });
        }
        for (AltKeyPrimary primary : primaries) {
            assertEquals(primary.name, number("SELECT ID FROM KEY_ALT WHERE NAME = '" + primary.name + "'"), primary.id.longValue());
        }
        if (byName) {
            for (AltKeyFirst first : firsts) {
                assertEquals(first.name, number("SELECT ALT_ID FROM KEY_ALT WHERE NAME = '" + first.name + "'"), first.id.longValue());
            }
        }
        dropTables("KEY_ALT");
        if (byName || platform.isSQLServer()) {
            execute("DROP SEQUENCE KEY_ALT_SEQ");
        }
    }

    /** In the SQL Server mode H2 keeps the case of a name in brackets. Another column has the name in upper case. */
    @Test
    public void testH2Brackets() {
        Assume.assumeTrue("Tests H2", platform(emf).isH2());
        inTransaction(h2SqlServerModeEmf, em -> em.createNativeQuery("CREATE TABLE KEY_BRACKETS (NAME VARCHAR(255), "
                + "[My_Id] BIGINT GENERATED BY DEFAULT AS IDENTITY (START WITH 500) PRIMARY KEY, MY_ID BIGINT DEFAULT 7)").executeUpdate());
        persistAndFind(h2SqlServerModeEmf, Brackets.class, Brackets::new, e -> e.id, e -> e.name);
    }

    /** A doubled backtick in a name in backticks is one backtick. */
    @Test
    public void testDoubledBacktick() {
        DatabasePlatform platform = platform(emf);
        Assume.assumeTrue("Tests H2 and MySQL", platform.isH2() || platform.isMySQL() || platform.isMariaDB());
        String create = "CREATE TABLE KEY_TICKS (NAME VARCHAR(255), " + idColumn(500).replaceFirst("ID ", "`My``Id` ") + ")";
        dropTables("KEY_TICKS");
        execute(create);
        persistAndFind(existingEmf, DoubledBacktick.class, DoubledBacktick::new, e -> e.id, e -> e.name);
        dropTables("KEY_TICKS");
        if (platform.isH2()) {
            for (EntityManagerFactory factory : List.of(h2LowerEmf, h2AsWrittenEmf)) {
                inTransaction(factory, em -> em.createNativeQuery(create).executeUpdate());
                persistAndFind(factory, DoubledBacktick.class, DoubledBacktick::new, e -> e.id, e -> e.name);
            }
        }
    }

    /**
     * Each H2 mode and name setting, with each way to write the id column. Columns that differ from it only in case,
     * or in a quote character, have a default. The name must be the one that H2 stored, and give the IDENTITY value.
     */
    @Test
    public void testH2NameMatrix() throws Exception {
        Assume.assumeTrue("Tests H2", platform(emf).isH2());
        String[] modes = {"", ";MODE=LEGACY", ";MODE=MSSQLServer", ";MODE=MySQL", ";MODE=MariaDB", ";MODE=PostgreSQL",
                ";MODE=Oracle", ";MODE=DB2", ";MODE=Derby", ";MODE=HSQLDB", ";MODE=STRICT"};
        String[] settings = {"", ";DATABASE_TO_LOWER=TRUE", ";DATABASE_TO_UPPER=FALSE", ";CASE_INSENSITIVE_IDENTIFIERS=TRUE"};
        String[] spellings = {"My_Id", "`My_Id`", "`My``Id`", "[My_Id]", "[My\"Id]", "`My\"Id`", "\"My_Id\"", "\"My\"\"Id\"",
                "\u00dcBER_id", "`\u00fcber_Id`", "[\u00dcber_Id]", "[my_id]", "[MY_ID]", "`MY_ID`"};
        String[] namesakes = {"\"MY_ID\"", "\"my_id\"", "\"My_Id\"", "\"MY`ID\"", "\"my`id\"", "\"My`Id\"", "\"MY\"\"ID\"",
                "\"my\"\"id\"", "\"My\"\"Id\"", "\"\u00dcBER_ID\"", "\"\u00fcber_id\"", "\"\u00dcber_Id\"", "\"\u00fcber_Id\""};
        org.eclipse.persistence.platform.database.H2Platform platform = new org.eclipse.persistence.platform.database.H2Platform();
        List<String> failures = new ArrayList<>();
        int cases = 0;
        int database = 0;
        for (String mode : modes) {
            for (String setting : settings) {
                for (String spelling : spellings) {
                    String url = "jdbc:h2:mem:keynames" + database++ + mode + setting;
                    try (Connection connection = java.sql.DriverManager.getConnection(url, "sa", "");
                         java.sql.Statement statement = connection.createStatement()) {
                        try {
                            statement.execute("CREATE TABLE T (" + spelling
                                    + " BIGINT GENERATED BY DEFAULT AS IDENTITY (START WITH 500) PRIMARY KEY, NAME VARCHAR(10))");
                        } catch (java.sql.SQLException invalid) {
                            continue; // the mode doesn't accept this name
                        }
                        String stored;
                        try (java.sql.ResultSet rows = statement.executeQuery("SELECT COLUMN_NAME FROM INFORMATION_SCHEMA.COLUMNS "
                                + "WHERE TABLE_NAME IN ('T', 't') AND IS_IDENTITY = 'YES'")) {
                            assertTrue(rows.next());
                            stored = rows.getString(1);
                        }
                        for (String namesake : namesakes) {
                            try {
                                statement.execute("ALTER TABLE T ADD COLUMN " + namesake + " BIGINT DEFAULT 7");
                            } catch (java.sql.SQLException sameName) {
                                // the id column, or a name that the setting makes the same
                            }
                        }
                        org.eclipse.persistence.internal.helper.DatabaseField field = spelling.startsWith("\"")
                                ? new org.eclipse.persistence.internal.helper.DatabaseField(spelling, "\"", "\"")
                                : new org.eclipse.persistence.internal.helper.DatabaseField(spelling);
                        String name = platform.getGeneratedKeyColumnName(field, connection);
                        String key;
                        try (PreparedStatement insert = connection.prepareStatement("INSERT INTO T (NAME) VALUES ('x')", new String[] {name})) {
                            insert.executeUpdate();
                            try (java.sql.ResultSet keys = insert.getGeneratedKeys()) {
                                key = keys.next() ? keys.getString(1) : "no key";
                            }
                        } catch (java.sql.SQLException failed) {
                            key = "error " + failed.getErrorCode();
                        }
                        cases++;
                        if (!stored.equals(name) || !"500".equals(key)) {
                            failures.add(mode + setting + " " + spelling + ": stored " + stored + ", asked for " + name + ", got " + key);
                        }
                    }
                }
            }
        }
        assertTrue("Only " + cases + " cases", cases > 400);
        assertTrue(String.join("\n", failures), failures.isEmpty());
    }

    private long number(String sql) {
        List<?> rows = nativeList(sql);
        assertEquals(sql, 1, rows.size());
        return ((Number) rows.get(0)).longValue();
    }

    private List<?> nativeList(String sql) {
        try (EntityManager em = existingEmf.createEntityManager()) {
            return em.createNativeQuery(sql).getResultList();
        }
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

        void rename(String name) {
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

    @Entity(name = "KeyReplicatedReversed")
    @Table(name = "KEY_REPLICATED_2")
    @Customizer(TestIdentityGeneratedKey.SecondPoolFirst.class)
    public static class ReplicatedReversed {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        Long id;

        String name;

        public ReplicatedReversed() {
        }
    }

    @Entity(name = "KeyStar")
    @Table(name = "KEY_STAR")
    public static class Star {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        @Column(name = "\"*Id\"")
        Long id;

        String name;

        public Star() {
        }

        Star(String name) {
            this.name = name;
        }
    }

    /** Replicates to the second pool first, and then to the default pool. */
    public static class SecondPoolFirst implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            descriptor.setPartitioningPolicy(new ReplicationPartitioningPolicy("second", "default"));
        }
    }

    /** Mapped in code, see codedSession. */
    public static class Coded {
        Long id;

        String name;

        public Coded() {
        }

        Coded(String name) {
            this.name = name;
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

    @Entity(name = "KeyHistoryRoot")
    @Table(name = "KEY_HROOT")
    @Inheritance(strategy = InheritanceType.JOINED)
    public static class HistoryRoot {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        Long id;

        String name;

        void rename(String name) {
            this.name = name;
        }
    }

    @Entity(name = "KeyHistoryLeaf")
    @Table(name = "KEY_HLEAF")
    @PrimaryKeyJoinColumn(name = "PARENT_ID")
    @Customizer(HistoryLeafCustomizer.class)
    public static class HistoryLeaf extends HistoryRoot {
        String detail;

        public HistoryLeaf() {
        }

        HistoryLeaf(String name) {
            this.name = name;
            this.detail = name;
        }

        @Override
        void rename(String name) {
            super.rename(name);
            this.detail = name;
        }
    }

    @Entity(name = "KeyHistoryBothRoot")
    @Table(name = "KEY_HBROOT")
    @Inheritance(strategy = InheritanceType.JOINED)
    @Customizer(HistoryBothCustomizer.class)
    public static class HistoryBothRoot {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        Long id;

        String name;

        void rename(String name) {
            this.name = name;
        }
    }

    @Entity(name = "KeyHistoryBothLeaf")
    @Table(name = "KEY_HBLEAF")
    @PrimaryKeyJoinColumn(name = "PARENT_ID")
    @Customizer(HistoryBothCustomizer.class)
    public static class HistoryBothLeaf extends HistoryBothRoot {
        String detail;

        public HistoryBothLeaf() {
        }

        HistoryBothLeaf(String name) {
            this.name = name;
            this.detail = name;
        }

        @Override
        void rename(String name) {
            super.rename(name);
            this.detail = name;
        }
    }

    @Entity(name = "KeyHistorySecondary")
    @Table(name = "KEY_HSEC")
    @SecondaryTable(name = "KEY_HSEC_D")
    @Customizer(HistorySecondaryCustomizer.class)
    public static class HistorySecondary {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        Long id;

        String name;

        @Column(table = "KEY_HSEC_D")
        String detail;

        public HistorySecondary() {
        }

        HistorySecondary(String name) {
            this.name = name;
            this.detail = name;
        }

        void rename(String name) {
            this.name = name;
            this.detail = name;
        }
    }

    @Entity(name = "KeyAltFirst")
    @Table(name = "KEY_ALT")
    public static class AltKeyFirst {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        @Column(name = "ALT_ID")
        Long id;

        String name;

        public AltKeyFirst() {
        }

        AltKeyFirst(String name) {
            this.name = name;
        }
    }

    @Entity(name = "KeyAltPrimary")
    @Table(name = "KEY_ALT")
    public static class AltKeyPrimary {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        @Column(name = "ID")
        Long id;

        String name;

        public AltKeyPrimary() {
        }

        AltKeyPrimary(String name) {
            this.name = name;
        }
    }

    @Entity(name = "KeyBrackets")
    @Table(name = "KEY_BRACKETS")
    public static class Brackets {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        @Column(name = "[My_Id]")
        Long id;

        String name;

        public Brackets() {
        }

        Brackets(String name) {
            this.name = name;
        }
    }

    @Entity(name = "KeyDoubledBacktick")
    @Table(name = "KEY_TICKS")
    public static class DoubledBacktick {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        @Column(name = "`My``Id`")
        Long id;

        String name;

        public DoubledBacktick() {
        }

        DoubledBacktick(String name) {
            this.name = name;
        }
    }

    /** History for the table of the child only. */
    public static class HistoryLeafCustomizer implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            HistoryPolicy policy = new HistoryPolicy();
            policy.addHistoryTableName("KEY_HLEAF", "KEY_HLEAF_H");
            policy.addStartFieldName("ROW_START");
            policy.addEndFieldName("ROW_END");
            descriptor.setHistoryPolicy(policy);
        }
    }

    /** History for each table of the root, and of the child. */
    public static class HistoryBothCustomizer implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            HistoryPolicy policy = new HistoryPolicy();
            policy.addHistoryTableName("KEY_HBROOT", "KEY_HBROOT_H");
            if (HistoryBothLeaf.class.equals(descriptor.getJavaClass())) {
                policy.addHistoryTableName("KEY_HBLEAF", "KEY_HBLEAF_H");
            }
            policy.addStartFieldName("ROW_START");
            policy.addEndFieldName("ROW_END");
            descriptor.setHistoryPolicy(policy);
        }
    }

    public static class HistorySecondaryCustomizer implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            HistoryPolicy policy = new HistoryPolicy();
            policy.addHistoryTableName("KEY_HSEC", "KEY_HSEC_H");
            policy.addHistoryTableName("KEY_HSEC_D", "KEY_HSEC_D_H");
            policy.addStartFieldName("ROW_START");
            policy.addEndFieldName("ROW_END");
            descriptor.setHistoryPolicy(policy);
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
    /** The second pool, used for the default connection policy and for reads. */
    public static class SecondPoolAsDefault extends SecondPool {
        @Override
        public void customize(Session session) {
            super.customize(session);
            ServerSession server = (ServerSession) session;
            if (server.getConnectionPool("second") != null) {
                server.getDefaultConnectionPolicy().setPoolName("second");
                server.setReadConnectionPool(server.getConnectionPool("second"));
            }
        }
    }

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
                    PreparedStatement insert = recordKeys((PreparedStatement) result);
                    INSERTS.add(insert);
                    return insert;
                }
                return result instanceof Connection connection && method.getName().equals("connect")
                        ? record(Connection.class, connection) : result;
            }));
        }

        private static PreparedStatement recordKeys(PreparedStatement target) {
            return (PreparedStatement) Proxy.newProxyInstance(PreparedStatement.class.getClassLoader(),
                    new Class<?>[] {PreparedStatement.class}, (proxy, method, args) -> {
                Object result = invoke(method, target, args);
                if (method.getName().equals("getGeneratedKeys")) {
                    KEYS.add((ResultSet) result);
                }
                return result;
            });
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
