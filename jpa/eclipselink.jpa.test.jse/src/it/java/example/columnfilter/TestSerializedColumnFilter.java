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

import java.io.ByteArrayOutputStream;
import java.io.InvalidClassException;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.Basic;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Lob;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.Table;
import org.eclipse.persistence.annotations.Mutable;
import org.eclipse.persistence.sessions.serializers.JavaSerializer;
import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Real JPA metadata for a serialized column. Hand-built attribute classifications
 * do not show the Blob classification {@code @Lob} puts on an element collection.
 * A value the column filter rejects must fail before the database transaction
 * commits, including aggregate collections, maps, immutable attributes, and
 * EntityAgent writes.
 */
public class TestSerializedColumnFilter {
    public static class Payload implements Serializable {
        private static final long serialVersionUID = 1L;
        public byte[] bytes;
        public String label = "ok";
        public Detail detail;

        public Payload() {
        }

        Payload(int size) {
            bytes = new byte[size];
            bytes[0] = 42;
        }

        Payload(boolean nested) {
            detail = nested ? new Detail() : null;
        }
    }

    public static class Detail implements Serializable {
        private static final long serialVersionUID = 1L;
        public String code = "abc";
    }

    public static class Envelope implements Serializable {
        private static final long serialVersionUID = 1L;
        public Detail detail = new Detail();
    }

    @Embeddable
    public static class Part {
        @Lob
        @Column(name = "ITEM")
        public Payload item;
    }

    @Entity
    @Table(name = "DOCS")
    public static class PartsDocument {
        @Id
        public int id = 1;
        @ElementCollection
        @CollectionTable(name = "PARTS", joinColumns = @JoinColumn(name = "DOC_ID"))
        public List<Part> parts = new ArrayList<>();
    }

    @Entity
    @Table(name = "DOCS")
    public static class MapDocument {
        @Id
        public int id = 1;
        @ElementCollection
        @Lob
        @MapKeyColumn(name = "PART_KEY")
        @CollectionTable(name = "PARTS", joinColumns = @JoinColumn(name = "DOC_ID"))
        @Column(name = "ITEM")
        public Map<String, Payload> parts = new HashMap<>();
    }

    @Entity
    @Table(name = "DOCS")
    public static class ListDocument {
        @Id
        public int id = 1;
        @ElementCollection
        @Lob
        @CollectionTable(name = "PARTS", joinColumns = @JoinColumn(name = "DOC_ID"))
        @Column(name = "ITEM")
        public List<Payload> parts = new ArrayList<>();
    }

    public static class Registered implements Serializable {
        private static final long serialVersionUID = 1L;
        public byte[] bytes = new byte[1_048_576];
    }

    @Entity
    @Table(name = "DOCS")
    public static class RegisteredDocument {
        @Id
        public int id = 1;
        @Lob
        public Registered item;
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

    @Entity
    @Table(name = "DOCS")
    public static class ImmutableDocument {
        @Id
        public int id = 1;
        @Lob
        @Mutable(false)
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
        private final boolean hasPartsTable;

        Database(Class<?> entity, Class<?>... extras) throws Exception {
            // A failsafe run may publish different jdbc credentials. This database
            // is private, so both connections use the same user and password.
            System.setProperty("jakarta.persistence.jdbc.user", user);
            System.setProperty("jakarta.persistence.jdbc.password", password);
            keeper = DriverManager.getConnection(url, user, password);
            hasPartsTable = entity == LobCollection.class
                    || entity == PartsDocument.class
                    || entity == MapDocument.class
                    || entity == ListDocument.class;
            try (var sql = keeper.createStatement()) {
                sql.execute("CREATE TABLE DOCS (ID INT PRIMARY KEY, ITEM BLOB)");
                if (hasPartsTable) {
                    sql.execute("CREATE TABLE PARTS (DOC_ID INT, PART_KEY VARCHAR(80), PART BLOB, ITEM BLOB)");
                }
            }
            PersistenceConfiguration config = new PersistenceConfiguration(name)
                    .provider("org.eclipse.persistence.jpa.PersistenceProvider")
                    .managedClass(entity)
                    .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                    .property(PersistenceConfiguration.JDBC_URL, url)
                    .property(PersistenceConfiguration.JDBC_DRIVER, "org.h2.Driver")
                    .property(PersistenceConfiguration.JDBC_USER, user)
                    .property(PersistenceConfiguration.JDBC_PASSWORD, password)
                    .property("eclipselink.weaving", "false")
                    .property("eclipselink.logging.level", "OFF");
            for (Class<?> extra : extras) {
                config.managedClass(extra);
            }
            factory = config.createEntityManagerFactory();
        }

        void persist(Object entity) throws Exception {
            write(entity, false);
        }

        void insertWithAgent(Object entity) throws Exception {
            write(entity, true);
        }

        private void write(Object entity, boolean agent) throws Exception {
            RuntimeException failure = null;
            try {
                if (agent) {
                    try (EntityAgent a = factory.createEntityAgent()) {
                        a.getTransaction().begin();
                        a.insert(entity);
                        a.getTransaction().commit();
                    }
                } else {
                    try (EntityManager em = factory.createEntityManager()) {
                        em.getTransaction().begin();
                        em.persist(entity);
                        em.getTransaction().commit();
                    }
                }
            } catch (RuntimeException ex) {
                failure = ex;
            }
            int docs;
            int parts = 0;
            try (var other = DriverManager.getConnection(url, user, password);
                 var sql = other.createStatement()) {
                try (var rows = sql.executeQuery("SELECT COUNT(*) FROM DOCS")) {
                    assertTrue(rows.next());
                    docs = rows.getInt(1);
                }
                if (hasPartsTable) {
                    try (var rows = sql.executeQuery("SELECT COUNT(*) FROM PARTS")) {
                        assertTrue(rows.next());
                        parts = rows.getInt(1);
                    }
                }
            }
            if (failure != null) {
                if (docs != 0 || parts != 0) {
                    throw new AssertionError(
                            "write failed after rows were committed: DOCS=" + docs + ", PARTS=" + parts,
                            failure);
                }
                throw failure;
            }
            assertEquals(1, docs);
        }

        void insertExisting(Serializable value) throws Exception {
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            try (ObjectOutputStream out = new ObjectOutputStream(data)) {
                out.writeObject(value);
            }
            try (java.sql.PreparedStatement stmt = keeper.prepareStatement(
                    "INSERT INTO DOCS (ID, ITEM) VALUES (1, ?)")) {
                stmt.setBytes(1, data.toByteArray());
                assertEquals(1, stmt.executeUpdate());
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
            } catch (RuntimeException rejected) {
                assertTrue(hasFilterRejection(rejected));
            }
        }
    }

    @Test
    public void embeddedCollectionControlCommits() throws Exception {
        try (Database db = new Database(PartsDocument.class, Part.class)) {
            PartsDocument doc = new PartsDocument();
            Part part = new Part();
            part.item = new Payload(false);
            doc.parts.add(part);
            db.persist(doc);
            db.read(em -> {
                Payload read = em.find(PartsDocument.class, 1).parts.get(0).item;
                assertEquals("ok", read.label);
                assertNull(read.detail);
            });
        }
    }

    @Test
    public void embeddedCollectionNestedRollsBack() throws Exception {
        try (Database db = new Database(PartsDocument.class, Part.class)) {
            PartsDocument doc = new PartsDocument();
            Part part = new Part();
            part.item = new Payload(true);
            doc.parts.add(part);
            try {
                db.persist(doc);
                fail("nested field in embeddable collection must be rejected before commit");
            } catch (RuntimeException rejected) {
                assertTrue(hasFilterRejection(rejected));
            }
        }
    }

    @Test
    public void serializedMapControlCommits() throws Exception {
        try (Database db = new Database(MapDocument.class)) {
            MapDocument doc = new MapDocument();
            doc.parts.put("front", new Payload(false));
            db.persist(doc);
            db.read(em -> {
                Payload read = em.find(MapDocument.class, 1).parts.get("front");
                assertEquals("ok", read.label);
                assertNull(read.detail);
            });
        }
    }

    @Test
    public void serializedMapNestedRollsBack() throws Exception {
        try (Database db = new Database(MapDocument.class)) {
            MapDocument doc = new MapDocument();
            doc.parts.put("front", new Payload(true));
            try {
                db.persist(doc);
                fail("nested field in serialized map value must be rejected before commit");
            } catch (RuntimeException rejected) {
                assertTrue(hasFilterRejection(rejected));
            }
        }
    }

    @Test
    public void immutableControlCommits() throws Exception {
        try (Database db = new Database(ImmutableDocument.class)) {
            ImmutableDocument doc = new ImmutableDocument();
            doc.item = new Payload(false);
            db.persist(doc);
            db.read(em -> {
                Payload read = em.find(ImmutableDocument.class, 1).item;
                assertEquals("ok", read.label);
                assertNull(read.detail);
            });
        }
    }

    @Test
    public void immutableNestedRollsBack() throws Exception {
        try (Database db = new Database(ImmutableDocument.class)) {
            ImmutableDocument doc = new ImmutableDocument();
            doc.item = new Payload(true);
            try {
                db.persist(doc);
                fail("nested field on immutable serialized attribute must be rejected before commit");
            } catch (RuntimeException rejected) {
                assertTrue(hasFilterRejection(rejected));
            }
        }
    }

    @Test
    public void agentControlCommits() throws Exception {
        try (Database db = new Database(Document.class)) {
            Document doc = new Document();
            doc.item = new Payload(false);
            db.insertWithAgent(doc);
            db.read(em -> {
                Payload read = em.find(Document.class, 1).item;
                assertEquals("ok", read.label);
                assertNull(read.detail);
            });
        }
    }

    @Test
    public void agentNestedRollsBack() throws Exception {
        try (Database db = new Database(Document.class)) {
            Document doc = new Document();
            doc.item = new Payload(true);
            try {
                db.insertWithAgent(doc);
                fail("EntityAgent insert of nested field must be rejected before commit");
            } catch (RuntimeException rejected) {
                assertTrue(hasFilterRejection(rejected));
            }
        }
    }

    @Test
    public void serializedListControl() throws Exception {
        try (Database db = new Database(ListDocument.class)) {
            ListDocument doc = new ListDocument();
            doc.parts.add(new Payload(false));
            db.persist(doc);
            db.read(em -> {
                Payload read = em.find(ListDocument.class, 1).parts.get(0);
                assertEquals("ok", read.label);
                assertNull(read.detail);
            });
        }
    }

    @Test
    public void serializedListNested() throws Exception {
        try (Database db = new Database(ListDocument.class)) {
            ListDocument doc = new ListDocument();
            doc.parts.add(new Payload(true));
            try {
                db.persist(doc);
                fail("nested field in serialized list value must be rejected before commit");
            } catch (RuntimeException rejected) {
                assertTrue(hasFilterRejection(rejected));
            }
        }
    }

    @Test
    public void directControl() throws Exception {
        try (Database db = new Database(Document.class)) {
            Document doc = new Document();
            doc.item = new Payload(false);
            db.persist(doc);
            db.read(em -> {
                Payload read = em.find(Document.class, 1).item;
                assertEquals("ok", read.label);
                assertNull(read.detail);
            });
        }
    }

    @Test
    public void previousSerializedLob() throws Exception {
        try (Database db = new Database(Document.class)) {
            Payload item = new Payload(1_048_576);
            db.insertExisting(item);
            db.read(em -> assertArrayEquals(item.bytes, em.find(Document.class, 1).item.bytes));
        }
    }

    @Test
    public void previousRegisteredLob() throws Exception {
        JavaSerializer.registerRemoteDataClass(Registered.class);
        try (Database db = new Database(RegisteredDocument.class)) {
            Registered item = new Registered();
            item.bytes[0] = 7;
            db.insertExisting(item);
            db.read(em -> assertArrayEquals(item.bytes, em.find(RegisteredDocument.class, 1).item.bytes));
        } finally {
            JavaSerializer.unregisterRemoteDataClass(Registered.class);
        }
    }

    @Test
    public void directNestedRollsBack() throws Exception {
        try (Database db = new Database(Document.class)) {
            Document doc = new Document();
            doc.item = new Payload(true);
            try {
                db.persist(doc);
                fail("nested field on direct serialized attribute must be rejected before commit");
            } catch (RuntimeException rejected) {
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

