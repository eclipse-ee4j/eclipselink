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

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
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
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.ReturnInsert;
import org.eclipse.persistence.internal.jpa.EntityManagerFactoryImpl;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.platform.database.DatabasePlatform;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;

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

    @Emf(name = "generatedKeyOff", classes = {IntegerId.class}, properties = {
            @Property(name = "eclipselink.target-database-properties", value = "supportsReturnGeneratedKeys=false")})
    private EntityManagerFactory generatedKeyOffEmf;

    @Emf(name = "generatedKeyPostgres", createTables = DDLGen.NONE, classes = {Schema.class, Returning.class})
    private EntityManagerFactory postgresEmf;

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

    /** With the property, PostgreSQL reads the id with lastval() again and the INSERT has no RETURNING clause. */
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
}
