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

// Contributors:
//     EclipseLink contributors - initial API and implementation
package example.columnfilter;

import java.io.InvalidClassException;
import java.io.Serializable;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.Basic;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Lob;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.RollbackException;
import jakarta.persistence.Table;
import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Real JPA metadata for a serialized column. Hand-built attribute classifications
 * do not show the Blob classification {@code @Lob} puts on an element collection.
 */
public class TestSerializedColumnFilter {
    public static class Payload implements Serializable {
        private static final long serialVersionUID = 1L;
        public byte[] bytes;

        public Payload() {
        }

        Payload(int size) {
            bytes = new byte[size];
            bytes[0] = 42;
        }
    }

    public static class Detail implements Serializable {
        private static final long serialVersionUID = 1L;
        public String code = "A";
    }

    public static class Envelope implements Serializable {
        private static final long serialVersionUID = 1L;
        public Detail detail = new Detail();
    }

    @Entity
    @Table(name = "DOCS")
    public static class LobCollection {
        @Id
        public int id = 1;
        @ElementCollection
        @Lob
        @CollectionTable(name = "PARTS", joinColumns = @JoinColumn(name = "DOC_ID"))
        @Column(name = "PART")
        public List<Payload> parts = new ArrayList<>();
    }

    @Entity
    @Table(name = "DOCS")
    public static class NestedDocument {
        @Id
        public int id = 1;
        @Basic
        public Envelope item = new Envelope();
    }

    @Entity
    @Table(name = "DOCS")
    public static class RawDocument {
        @Id
        public int id = 1;
        @Lob
        public byte[] item;
    }

    @Entity
    @Table(name = "DOCS")
    public static class Document {
        @Id
        public int id = 1;
        @Lob
        public Payload item;
    }

    private static final class Database implements AutoCloseable {
        private final String name = "colfilter" + UUID.randomUUID().toString().replace("-", "");
        private final String user = "sa";
        private final String password = "colfilter";
        private final String previousUser = System.getProperty("jakarta.persistence.jdbc.user");
        private final String previousPassword = System.getProperty("jakarta.persistence.jdbc.password");
        private final String url = "jdbc:h2:mem:" + name;
        private final java.sql.Connection keeper;
        private final EntityManagerFactory factory;

        Database(Class<?> entity) throws Exception {
            // A failsafe run may publish different jdbc credentials. This database
            // is private, so both connections use the same user and password.
            System.setProperty("jakarta.persistence.jdbc.user", user);
            System.setProperty("jakarta.persistence.jdbc.password", password);
            keeper = DriverManager.getConnection(url, user, password);
            try (var sql = keeper.createStatement()) {
                sql.execute("CREATE TABLE DOCS (ID INT PRIMARY KEY, ITEM BLOB)");
                sql.execute("CREATE TABLE PARTS (DOC_ID INT, PART BLOB)");
            }
            factory = new PersistenceConfiguration(name)
                    .provider("org.eclipse.persistence.jpa.PersistenceProvider")
                    .managedClass(entity)
                    .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                    .property(PersistenceConfiguration.JDBC_URL, url)
                    .property(PersistenceConfiguration.JDBC_DRIVER, "org.h2.Driver")
                    .property(PersistenceConfiguration.JDBC_USER, user)
                    .property(PersistenceConfiguration.JDBC_PASSWORD, password)
                    .property("eclipselink.weaving", "false")
                    .property("eclipselink.logging.level", "OFF")
                    .createEntityManagerFactory();
        }

        void persist(Object entity) throws Exception {
            try (EntityManager em = factory.createEntityManager()) {
                em.getTransaction().begin();
                em.persist(entity);
                em.getTransaction().commit();
            } catch (RollbackException failure) {
                try (var other = DriverManager.getConnection(url, user, password);
                     var sql = other.createStatement();
                     var rows = sql.executeQuery("SELECT COUNT(*) FROM DOCS WHERE ID = 1")) {
                    assertTrue(rows.next());
                    if (rows.getInt(1) != 0) {
                        throw new AssertionError("RollbackException but a new JDBC connection sees ID 1", failure);
                    }
                }
                throw failure;
            }
        }

        void read(java.util.function.Consumer<EntityManager> check) {
            factory.getCache().evictAll();
            try (EntityManager em = factory.createEntityManager()) {
                check.accept(em);
            }
        }

        @Override
        public void close() throws Exception {
            try {
                factory.close();
            } finally {
                keeper.close();
                restore("jakarta.persistence.jdbc.user", previousUser);
                restore("jakarta.persistence.jdbc.password", previousPassword);
            }
        }

        private static void restore(String key, String value) {
            if (value == null) {
                System.clearProperty(key);
            } else {
                System.setProperty(key, value);
            }
        }
    }

    @Test
    public void lobElementCollectionReadsAfterEvict() throws Exception {
        try (Database db = new Database(LobCollection.class)) {
            LobCollection doc = new LobCollection();
            doc.parts.add(new Payload(5));
            db.persist(doc);
            db.read(em -> assertArrayEquals(doc.parts.get(0).bytes,
                    em.find(LobCollection.class, 1).parts.get(0).bytes));
        }
    }

    @Test
    public void nestedUnregisteredFieldRollsBack() throws Exception {
        try (Database db = new Database(NestedDocument.class)) {
            try {
                db.persist(new NestedDocument());
                fail("unregistered nested field must be rejected");
            } catch (RollbackException rejected) {
                assertTrue(hasFilterRejection(rejected));
            }
        }
    }

    @Test
    public void serializedArrayPastRemoteLimitReads() throws Exception {
        try (Database db = new Database(Document.class)) {
            Document doc = new Document();
            doc.item = new Payload(1_000_001);
            db.persist(doc);
            db.read(em -> assertArrayEquals(doc.item.bytes, em.find(Document.class, 1).item.bytes));
        }
    }

    @Test
    public void rawBinaryPastRemoteLimitReads() throws Exception {
        try (Database db = new Database(RawDocument.class)) {
            RawDocument doc = new RawDocument();
            doc.item = new byte[1_000_001];
            doc.item[0] = 3;
            db.persist(doc);
            db.read(em -> {
                byte[] read = em.find(RawDocument.class, 1).item;
                assertEquals(1_000_001, read.length);
                assertEquals(3, read[0]);
            });
        }
    }

    private static boolean hasFilterRejection(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof InvalidClassException && cause.getMessage() != null
                    && cause.getMessage().contains("REJECTED")) {
                return true;
            }
        }
        return false;
    }
}
