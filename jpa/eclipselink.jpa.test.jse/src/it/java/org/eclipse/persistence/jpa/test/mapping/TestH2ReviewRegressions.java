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
// Generated with the assistance of Claude Code (Anthropic)
package org.eclipse.persistence.jpa.test.mapping;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.logging.Logger;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.Customizer;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.DescriptorCustomizer;
import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.mappings.AggregateCollectionMapping;
import org.eclipse.persistence.platform.database.H2Platform;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatabaseRecord;
import org.junit.Assert;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * H2 regressions found in the review of eclipse-ee4j/eclipselink#3238 (Robert Patrick): the identity value read
 * back from H2 when another column has a default or the same name in another case, statements left open by a multi-table insert, an unqualified
 * aggregate collection join column, and a translation that replaces a
 * delimited column, and a time compared in a query that does not use binding. Each test has its own
 * in-memory H2 database, in both the LEGACY and the default (REGULAR) compatibility mode.
 */
@RunWith(EmfRunner.class)
public class TestH2ReviewRegressions {

    private static final String LEGACY = ";MODE=LEGACY";
    private static final String REGULAR = "";

    // Only to find out which database the run is for.
    @Emf(name = "H2ReviewPlatform", classes = {Named.class, Document.class}, createTables = DDLGen.NONE)
    private EntityManagerFactory emf;

    @Entity
    @Table(name = "DOCUMENTS")
    public static class Document extends Named {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        public Long id;

        @Override
        Long id() {
            return id;
        }
    }

    @Entity
    @Table(name = "DOCUMENTS")
    @SecondaryTable(name = "DETAILS")
    public static class DetailedDocument {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        public Long id;
        public String name;
        @Column(table = "DETAILS")
        public String note;
    }

    @Entity
    @Table(name = "OWNERS")
    @Customizer(QuotedColumnTranslation.class)
    public static class Owner {
        @Id
        public int id;
        @ElementCollection
        @CollectionTable(name = "OWNER_PART", joinColumns = @JoinColumn(name = "OWNER_ID"))
        public List<Part> parts = new ArrayList<>();
    }

    @Entity
    @Table(name = "OWNERS")
    @Customizer(QuotedColumnTranslations.class)
    public static class BulkOwner {
        @Id
        public int id;
        @ElementCollection
        @CollectionTable(name = "OWNER_PART", joinColumns = @JoinColumn(name = "OWNER_ID"))
        public List<Part> parts = new ArrayList<>();
    }

    @MappedSuperclass
    public abstract static class Named {
        public String name;

        abstract Long id();

        void name(String value) {
            name = value;
        }
    }

    @Entity
    @Table(name = "DOCUMENTS")
    public static class LowerCaseDocument extends Named {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        @Column(name = "id")
        public Long id;

        @Override
        Long id() {
            return id;
        }
    }

    @Entity
    @Table(name = "DOCUMENTS")
    public static class DelimitedDocument extends Named {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        @Column(name = "\"id\"")
        public Long id;

        @Override
        Long id() {
            return id;
        }
    }

    @Entity(name = "Appointment")
    @Table(name = "APPOINTMENT")
    public static class Appointment {
        @Id
        public int id;
        public LocalDateTime startTime;
        public LocalTime alarm;
    }

    @Embeddable
    public static class Part {
        @Column(name = "\"PART_VALUE\"")
        public int value;
    }

    /** Maps the delimited "PART_VALUE" of the embeddable to OWNER_PART.NEW_VALUE, naming it without quotes. */
    public static class QuotedColumnTranslation implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            ((AggregateCollectionMapping) descriptor.getMappingForAttributeName("parts"))
                    .addFieldNameTranslation("OWNER_PART.NEW_VALUE", "PART_VALUE");
        }
    }

    /** The same translation, added with a map. */
    public static class QuotedColumnTranslations implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            ((AggregateCollectionMapping) descriptor.getMappingForAttributeName("parts"))
                    .addFieldTranslations(Map.of("PART_VALUE", new DatabaseField("OWNER_PART.NEW_VALUE")));
        }
    }

    // Plain classes for the native-API aggregate collection test.
    public static class NativeOwner {
        public int id;
        public List<NativePart> parts = new ArrayList<>();
    }

    public static class NativePart {
        public int value;
    }

    @Before
    public void onlyOnH2() {
        Assume.assumeTrue("Each test uses an in-memory H2 database",
                ((JpaEntityManagerFactory) emf).getDatabaseSession().getPlatform().isH2());
    }

    @Test
    public void identityAloneLegacy() throws Exception {
        assertIdentityReadBack(LEGACY, "");
    }

    @Test
    public void identityAlone() throws Exception {
        assertIdentityReadBack(REGULAR, "");
    }

    @Test
    public void identityAfterSequenceDefaultLegacy() throws Exception {
        assertIdentityReadBack(LEGACY, "AUDIT_NO BIGINT DEFAULT NEXT VALUE FOR AUDIT_SEQ, ");
    }

    @Test
    public void identityAfterSequenceDefault() throws Exception {
        assertIdentityReadBack(REGULAR, "AUDIT_NO BIGINT DEFAULT NEXT VALUE FOR AUDIT_SEQ, ");
    }

    @Test
    public void identityAfterTimestampDefaultLegacy() throws Exception {
        assertIdentityReadBack(LEGACY, "CREATED_AT TIMESTAMP DEFAULT CURRENT_TIMESTAMP, ");
    }

    @Test
    public void identityAfterTimestampDefault() throws Exception {
        assertIdentityReadBack(REGULAR, "CREATED_AT TIMESTAMP DEFAULT CURRENT_TIMESTAMP, ");
    }

    // A defaulted column after the identity column must not change the value read back either.
    @Test
    public void identityBeforeSequenceDefault() throws Exception {
        String url = url(REGULAR);
        try (Connection db = DriverManager.getConnection(url, "sa", ""); Statement sql = db.createStatement()) {
            sql.execute("CREATE SEQUENCE AUDIT_SEQ START WITH 900");
            sql.execute("CREATE TABLE DOCUMENTS (ID BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY, NAME VARCHAR(32), "
                    + "AUDIT_NO BIGINT DEFAULT NEXT VALUE FOR AUDIT_SEQ)");
            assertPersistedIdentities(url, sql);
        }
    }

    // The value read back for the primary table insert, and only that one; every INSERT statement is closed.
    @Test
    public void secondaryTableInsertsAreClosedLegacy() throws Exception {
        assertSecondaryTableInserts(LEGACY);
    }

    @Test
    public void secondaryTableInsertsAreClosed() throws Exception {
        assertSecondaryTableInserts(REGULAR);
    }

    @Test
    public void qualifiedAggregateJoinColumn() throws Exception {
        assertJoinedAggregateRead("OWNER_PART.ID");
    }

    @Test
    public void unqualifiedAggregateJoinColumn() throws Exception {
        assertJoinedAggregateRead("ID");
    }

    @Test
    public void translationReplacesDelimitedColumn() throws Exception {
        String url = url(REGULAR);
        try (Connection db = DriverManager.getConnection(url, "sa", ""); Statement sql = db.createStatement()) {
            sql.execute("CREATE TABLE OWNERS (ID INTEGER PRIMARY KEY)");
            sql.execute("CREATE TABLE OWNER_PART (OWNER_ID INTEGER REFERENCES OWNERS(ID), NEW_VALUE INTEGER)");
            try (EntityManagerFactory factory = factory(url, Owner.class, Part.class)) {
                EntityManager em = factory.createEntityManager();
                try {
                    Owner owner = new Owner();
                    owner.id = 7;
                    Part part = new Part();
                    part.value = 42;
                    owner.parts.add(part);
                    em.getTransaction().begin();
                    em.persist(owner);
                    em.getTransaction().commit();
                    em.clear();
                    Assert.assertEquals(42, single(sql, "SELECT NEW_VALUE FROM OWNER_PART WHERE OWNER_ID = 7"));
                    Assert.assertEquals(42, em.find(Owner.class, 7).parts.get(0).value);
                } finally {
                    em.close();
                }
            }
        }
    }

    @Test
    public void translationsAddedAtOnceReplaceDelimitedColumn() throws Exception {
        assertTranslationsAddedAtOnce("OWNER_ID INTEGER REFERENCES OWNERS(ID), NEW_VALUE INTEGER");
    }

    // If the delimited column exists as well, a lost translation would write to the wrong column without an error.
    @Test
    public void translationsAddedAtOnceReplaceExistingDelimitedColumn() throws Exception {
        assertTranslationsAddedAtOnce("OWNER_ID INTEGER REFERENCES OWNERS(ID), NEW_VALUE INTEGER, PART_VALUE INTEGER");
    }

    private void assertTranslationsAddedAtOnce(String columns) throws Exception {
        String url = url(REGULAR);
        try (Connection db = DriverManager.getConnection(url, "sa", ""); Statement sql = db.createStatement()) {
            sql.execute("CREATE TABLE OWNERS (ID INTEGER PRIMARY KEY)");
            sql.execute("CREATE TABLE OWNER_PART (" + columns + ")");
            try (EntityManagerFactory factory = factory(url, BulkOwner.class, Part.class)) {
                EntityManager em = factory.createEntityManager();
                try {
                    BulkOwner owner = new BulkOwner();
                    owner.id = 7;
                    Part part = new Part();
                    part.value = 42;
                    owner.parts.add(part);
                    em.getTransaction().begin();
                    em.persist(owner);
                    em.getTransaction().commit();
                    em.clear();
                    factory.getCache().evictAll();
                    Assert.assertEquals(42, single(sql, "SELECT NEW_VALUE FROM OWNER_PART WHERE OWNER_ID = 7"));
                    Assert.assertEquals(42, em.find(BulkOwner.class, 7).parts.get(0).value);
                } finally {
                    em.close();
                }
            }
        }
    }

    // H2 returns the column with exactly the given name first, which may be a delimited column other than the identity.
    @Test
    public void identityIsNotTheDelimitedNamesake() throws Exception {
        String identity = " BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY, NAME VARCHAR(32), ";
        for (String mode : new String[] {REGULAR, LEGACY, ";MODE=PostgreSQL"}) {
            assertIdentity(mode, LowerCaseDocument.class, "id" + identity + "\"id\" BIGINT DEFAULT 900", "\"ID\"");
            assertIdentity(mode, LowerCaseDocument.class, "id" + identity + "\"Id\" BIGINT DEFAULT 900", "\"ID\"");
            assertIdentity(mode, DelimitedDocument.class, "\"id\"" + identity + "ID BIGINT DEFAULT 900", "\"id\"");
            assertIdentity(mode, Document.class, "ID" + identity + "\"id\" BIGINT DEFAULT 900", "\"ID\"");
        }
    }

    @Test
    public void identityIsNotTheDelimitedNamesakeWithOtherIdentifierCase() throws Exception {
        String identity = " BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY, NAME VARCHAR(32), ";
        assertIdentity(";DATABASE_TO_LOWER=TRUE", Document.class, "ID" + identity + "\"ID\" BIGINT DEFAULT 900", "\"id\"");
        assertIdentity(";DATABASE_TO_LOWER=TRUE", DelimitedDocument.class,
                "\"id\"" + identity + "\"ID\" BIGINT DEFAULT 900", "\"id\"");
        assertIdentity(";DATABASE_TO_UPPER=FALSE", LowerCaseDocument.class,
                "id" + identity + "ID BIGINT DEFAULT 900", "\"id\"");
        assertIdentity(";DATABASE_TO_UPPER=FALSE", LowerCaseDocument.class, "id" + identity + "N INT", "\"id\"");
        assertIdentity(";DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE", Document.class,
                "id" + identity + "N INT", "\"id\"");
    }

    private void assertIdentity(String mode, Class<? extends Named> type, String columns, String idColumn) throws Exception {
        String url = url(mode);
        try (Connection db = DriverManager.getConnection(url, "sa", ""); Statement sql = db.createStatement()) {
            sql.execute("CREATE TABLE DOCUMENTS (" + columns + ")");
            try (EntityManagerFactory factory = factory(url, type); EntityManager em = factory.createEntityManager()) {
                for (int i = 0; i < 2; i++) {
                    Named document = type.getConstructor().newInstance();
                    document.name("doc" + i);
                    em.getTransaction().begin();
                    em.persist(document);
                    em.getTransaction().commit();
                    Assert.assertEquals(mode + " " + columns,
                            single(sql, "SELECT " + idColumn + " FROM DOCUMENTS WHERE NAME = 'doc" + i + "'"),
                            document.id().longValue());
                }
            }
        }
    }

    // COALESCE of values turns off binding for the whole query, which must not change another comparison in it.
    @Test
    public void functionOfValuesKeepsTimeComparison() throws Exception {
        for (String mode : new String[] {REGULAR, LEGACY}) {
            for (String bindLiterals : new String[] {"true", "false"}) {
                String url = url(mode);
                try (Connection db = DriverManager.getConnection(url, "sa", ""); Statement sql = db.createStatement()) {
                    sql.execute("CREATE TABLE APPOINTMENT (ID INTEGER PRIMARY KEY, STARTTIME TIMESTAMP, ALARM TIME)");
                    sql.execute("INSERT INTO APPOINTMENT VALUES (1, TIMESTAMP '2026-03-01 14:30:25', TIME '14:15:00')");
                    sql.execute("INSERT INTO APPOINTMENT VALUES (2, TIMESTAMP '2026-03-01 00:00:00', TIME '00:00:00')");
                    try (EntityManagerFactory factory = factory(url,
                            Map.of("eclipselink.target-database-properties", "shouldBindLiterals=" + bindLiterals), Appointment.class);
                            EntityManager em = factory.createEntityManager()) {
                        assertAppointment(em, 1, "EXTRACT(TIME FROM a.startTime) = :t", LocalTime.of(14, 30, 25));
                        assertAppointment(em, 2, "EXTRACT(TIME FROM a.startTime) = :t", LocalTime.MIDNIGHT);
                        assertAppointment(em, 1, "a.alarm = :t", LocalTime.of(14, 15));
                        assertAppointment(em, 1, "a.alarm > :t", LocalTime.of(14, 14, 59));
                        assertAppointment(em, 1, "a.startTime = :t", LocalDateTime.of(2026, 3, 1, 14, 30, 25));
                    }
                }
            }
        }
    }

    // CASE always printed its values. A time assigned through it keeps its fraction, and its date in a TIMESTAMP column.
    @Test
    public void caseOfValuesKeepsTimeWritten() throws Exception {
        String url = url(REGULAR);
        try (Connection db = DriverManager.getConnection(url, "sa", ""); Statement sql = db.createStatement()) {
            sql.execute("CREATE TABLE APPOINTMENT (ID INTEGER PRIMARY KEY, STARTTIME TIMESTAMP, ALARM TIME(6))");
            sql.execute("INSERT INTO APPOINTMENT VALUES (1, NULL, NULL)");
            try (EntityManagerFactory factory = factory(url, Appointment.class)) {
                factory.runInTransaction(em -> em.createQuery(
                        "UPDATE Appointment a SET a.alarm = CASE WHEN a.id = 1 THEN :t ELSE :other END")
                        .setParameter("t", LocalTime.of(10, 11, 12, 345_678_000)).setParameter("other", LocalTime.NOON).executeUpdate());
                Assert.assertEquals(1, single(sql, "SELECT COUNT(*) FROM APPOINTMENT WHERE ALARM = TIME '10:11:12.345678'"));
                sql.execute("ALTER TABLE APPOINTMENT ALTER COLUMN ALARM TIMESTAMP");
                factory.runInTransaction(em -> em.createQuery(
                        "UPDATE Appointment a SET a.alarm = CASE WHEN a.id = 1 THEN :t ELSE :other END")
                        .setParameter("t", LocalTime.of(10, 11, 12)).setParameter("other", LocalTime.NOON).executeUpdate());
                Assert.assertEquals(1, single(sql, "SELECT COUNT(*) FROM APPOINTMENT WHERE ALARM = TIMESTAMP '1970-01-01 10:11:12'"));
            }
        }
    }

    // Each condition finds the row with the ID on its own, and with a COALESCE that has only values.
    private static void assertAppointment(EntityManager em, int id, String condition, Object value) {
        String jpql = "SELECT a.id FROM Appointment a WHERE " + condition;
        Assert.assertEquals(condition, List.of(id), em.createQuery(jpql + " AND a.id = :id", Integer.class)
                .setParameter("t", value).setParameter("id", id).getResultList());
        Assert.assertEquals(condition, List.of(id), em.createQuery(jpql + " AND a.id = COALESCE(:id, 9)", Integer.class)
                .setParameter("t", value).setParameter("id", id).getResultList());
    }

    private void assertIdentityReadBack(String mode, String columnsBeforeId) throws Exception {
        String url = url(mode);
        try (Connection db = DriverManager.getConnection(url, "sa", ""); Statement sql = db.createStatement()) {
            sql.execute("CREATE SEQUENCE AUDIT_SEQ START WITH 900");
            sql.execute("CREATE TABLE DOCUMENTS (" + columnsBeforeId
                    + "ID BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY, NAME VARCHAR(32))");
            assertPersistedIdentities(url, sql);
        }
    }

    // Two inserts in one transaction and one more in another: each entity gets the ID of its own row.
    private void assertPersistedIdentities(String url, Statement sql) throws Exception {
        try (EntityManagerFactory factory = factory(url, Document.class)) {
            EntityManager em = factory.createEntityManager();
            try {
                List<Document> documents = new ArrayList<>();
                em.getTransaction().begin();
                for (String name : new String[] {"first", "second"}) {
                    Document document = new Document();
                    document.name = name;
                    em.persist(document);
                    documents.add(document);
                }
                em.getTransaction().commit();
                em.getTransaction().begin();
                Document third = new Document();
                third.name = "third";
                em.persist(third);
                em.getTransaction().commit();
                documents.add(third);
                for (Document document : documents) {
                    Assert.assertEquals("the ID of " + document.name + " must be the one of its row",
                            single(sql, "SELECT ID FROM DOCUMENTS WHERE NAME = '" + document.name + "'"),
                            document.id.longValue());
                }
            } finally {
                em.close();
            }
        }
    }

    private void assertSecondaryTableInserts(String mode) throws Exception {
        RecordingDriver driver = new RecordingDriver();
        DriverManager.registerDriver(driver);
        String url = url(mode);
        try (Connection db = DriverManager.getConnection(url, "sa", ""); Statement sql = db.createStatement()) {
            sql.execute("CREATE TABLE DOCUMENTS (ID BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY, NAME VARCHAR(32))");
            sql.execute("CREATE TABLE DETAILS (ID BIGINT PRIMARY KEY, NOTE VARCHAR(32))");
            try (EntityManagerFactory factory = new PersistenceConfiguration("secondary" + System.nanoTime())
                    .provider("org.eclipse.persistence.jpa.PersistenceProvider")
                    .managedClass(DetailedDocument.class)
                    .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                    .property(PersistenceConfiguration.JDBC_URL, url.replace("jdbc:", RecordingDriver.PREFIX))
                    .property(PersistenceConfiguration.JDBC_USER, "sa")
                    .property(PersistenceConfiguration.JDBC_PASSWORD, "")
                    .property(PersistenceConfiguration.JDBC_DRIVER, RecordingDriver.class.getName())
                    .property("eclipselink.target-database", H2Platform.class.getName())
                    .property("eclipselink.jdbc.cache-statements", "false")
                    .property("eclipselink.weaving", "false")
                    .property("eclipselink.logging.level", "OFF")
                    .createEntityManagerFactory()) {
                EntityManager em = factory.createEntityManager();
                List<DetailedDocument> documents = new ArrayList<>();
                try {
                    for (int i = 0; i < 3; i++) {
                        DetailedDocument document = new DetailedDocument();
                        document.name = "doc" + i;
                        document.note = "note" + i;
                        em.getTransaction().begin();
                        em.persist(document);
                        em.getTransaction().commit();
                        documents.add(document);
                    }
                } finally {
                    em.close();
                }
                Assert.assertEquals("one INSERT for each table of each entity", 6, driver.inserts.size());
                for (PreparedStatement insert : driver.inserts) {
                    Assert.assertTrue("an INSERT statement was left open", insert.isClosed());
                }
                for (DetailedDocument document : documents) {
                    Assert.assertEquals(single(sql, "SELECT ID FROM DOCUMENTS WHERE NAME = '" + document.name + "'"),
                            document.id.longValue());
                    Assert.assertEquals(document.id.longValue(),
                            single(sql, "SELECT ID FROM DETAILS WHERE NOTE = '" + document.note + "'"));
                }
            }
        } finally {
            DriverManager.deregisterDriver(driver);
        }
    }

    private void assertJoinedAggregateRead(String joinColumn) throws Exception {
        DatabaseSessionImpl session = new DatabaseSessionImpl(new DatabaseLogin(new H2Platform()));
        RelationalDescriptor owner = new RelationalDescriptor();
        owner.setJavaClass(NativeOwner.class);
        owner.addTableName("OWNERS");
        owner.addPrimaryKeyFieldName("OWNERS.ID");
        owner.addDirectMapping("id", "OWNERS.ID");

        AggregateCollectionMapping parts = new AggregateCollectionMapping();
        parts.setAttributeName("parts");
        parts.setReferenceClass(NativePart.class);
        parts.dontUseIndirection();
        parts.addTargetForeignKeyFieldName(joinColumn, "OWNERS.ID");
        parts.addFieldNameTranslation("OWNER_PART.PART_COLUMN", "PART_VALUE");
        owner.addMapping(parts);
        session.addDescriptor(owner);

        RelationalDescriptor part = new RelationalDescriptor();
        part.setJavaClass(NativePart.class);
        part.descriptorIsAggregate();
        part.addDirectMapping("value", "PART_VALUE");
        session.addDescriptor(part);
        session.initializeDescriptors();

        ReadAllQuery query = new ReadAllQuery(NativeOwner.class);
        query.addJoinedAttribute(query.getExpressionBuilder().anyOf("parts"));
        query.prepareCall(session, new DatabaseRecord());
        try (Connection db = DriverManager.getConnection(url(REGULAR), "sa", ""); Statement sql = db.createStatement()) {
            sql.execute("CREATE TABLE OWNERS (ID INT PRIMARY KEY)");
            sql.execute("CREATE TABLE OWNER_PART (ID INT REFERENCES OWNERS(ID), PART_COLUMN INT)");
            sql.execute("INSERT INTO OWNERS VALUES (1)");
            sql.execute("INSERT INTO OWNER_PART VALUES (1, 42)");
            try (ResultSet rows = sql.executeQuery(query.getSQLString())) {
                Assert.assertTrue(rows.next());
                Assert.assertEquals(1, rows.getInt(1));
                Assert.assertEquals(42, rows.getInt(2));
                Assert.assertFalse(rows.next());
            }
        }
    }

    private static String url(String mode) {
        return "jdbc:h2:mem:review" + System.nanoTime() + mode;
    }

    private static EntityManagerFactory factory(String url, Class<?>... classes) {
        return factory(url, Map.of(), classes);
    }

    private static EntityManagerFactory factory(String url, Map<String, String> properties, Class<?>... classes) {
        PersistenceConfiguration configuration = new PersistenceConfiguration("review" + System.nanoTime())
                .provider("org.eclipse.persistence.jpa.PersistenceProvider")
                .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                .property(PersistenceConfiguration.JDBC_URL, url)
                .property(PersistenceConfiguration.JDBC_USER, "sa")
                .property(PersistenceConfiguration.JDBC_PASSWORD, "")
                .property(PersistenceConfiguration.JDBC_DRIVER, "org.h2.Driver")
                .property("eclipselink.weaving", "false")
                .property("eclipselink.logging.level", "OFF");
        properties.forEach(configuration::property);
        for (Class<?> type : classes) {
            if (Named.class.isAssignableFrom(type)) {
                configuration.managedClass(Named.class);
            }
            configuration.managedClass(type);
        }
        return configuration.createEntityManagerFactory();
    }

    private static long single(Statement sql, String query) throws SQLException {
        try (ResultSet rows = sql.executeQuery(query)) {
            Assert.assertTrue(rows.next());
            long value = rows.getLong(1);
            Assert.assertFalse(rows.next());
            return value;
        }
    }

    /** Passes every call to H2 and keeps each INSERT statement it prepares, to check that it is closed. */
    public static final class RecordingDriver implements Driver {
        static final String PREFIX = "jdbc:recording:";
        final List<PreparedStatement> inserts = new ArrayList<>();

        @Override
        public boolean acceptsURL(String url) {
            return url.startsWith(PREFIX);
        }

        @Override
        public Connection connect(String url, Properties properties) throws SQLException {
            if (!acceptsURL(url)) {
                return null;
            }
            Connection db = DriverManager.getConnection(url.replace(PREFIX, "jdbc:"), properties);
            return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {Connection.class},
                    (self, method, args) -> {
                        try {
                            Object result = method.invoke(db, args);
                            if (result instanceof PreparedStatement && args[0].toString().startsWith("INSERT INTO")) {
                                inserts.add((PreparedStatement) result);
                            }
                            return result;
                        } catch (InvocationTargetException failure) {
                            throw failure.getCause();
                        }
                    });
        }

        @Override
        public boolean jdbcCompliant() {
            return false;
        }

        @Override
        public int getMajorVersion() {
            return 1;
        }

        @Override
        public int getMinorVersion() {
            return 0;
        }

        @Override
        public Logger getParentLogger() {
            return Logger.getGlobal();
        }

        @Override
        public DriverPropertyInfo[] getPropertyInfo(String url, Properties properties) {
            return new DriverPropertyInfo[0];
        }
    }
}
